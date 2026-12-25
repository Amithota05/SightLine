package dev.sightline;

import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
class Cache {
  private final StringRedisTemplate redis;

  private final java.util.concurrent.ConcurrentHashMap<
          String, java.util.concurrent.CompletableFuture<String>>
      fills = new java.util.concurrent.ConcurrentHashMap<>();
  private final io.micrometer.core.instrument.Counter hits, misses;

  Cache(StringRedisTemplate redis) {
    this(redis, new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
  }

  @org.springframework.beans.factory.annotation.Autowired
  Cache(StringRedisTemplate redis, io.micrometer.core.instrument.MeterRegistry metrics) {
    hits = metrics.counter("sightline.availability", "result", "hit");
    misses = metrics.counter("sightline.availability", "result", "miss");
    this.redis = redis;
  }

  String read(String key, Duration ttl, Supplier<String> load) {
    boolean map = key.startsWith("map:");
    boolean connected = true;
    try {
      String hit = redis.opsForValue().get(key);
      if (hit != null) {
        if (map) hits.increment();
        return hit;
      }
    } catch (DataAccessException unavailable) {
      connected = false;
    }
    if (map) misses.increment();
    // Concurrent local misses share one snapshot. A failed fill never stays in the map.
    var fill = new java.util.concurrent.CompletableFuture<String>();
    var existing = fills.putIfAbsent(key, fill);
    if (existing != null) {
      try {
        return existing.join();
      } catch (java.util.concurrent.CompletionException e) {
        if (e.getCause() instanceof RuntimeException cause) throw cause;
        throw e;
      }
    }
    try {
      String value = load.get();
      if (connected && fills.get(key) == fill) {
        try {
          redis.opsForValue().set(key, value, ttl);
        } catch (DataAccessException ignored) {
        }
      }
      fill.complete(value);
      return value;
    } catch (RuntimeException | Error e) {
      fill.completeExceptionally(e);
      throw e;
    } finally {
      fills.remove(key, fill);
    }
  }

  void forget(String key) {
    fills.remove(key);
    try {
      redis.delete(key);
    } catch (DataAccessException ignored) {
    }
  }

  // PostgreSQL also persists the lease. Missing Redis state can never grant ownership.
  void acquire(String key, String token, Duration ttl) {
    try {
      if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, token, ttl)))
        throw Problem.conflict("Another customer is holding this seat.");
    } catch (DataAccessException ignored) {
      /* Fall back to the locked seat row. */
    }
  }

  void release(String key, String token) {
    try {
      redis.execute(
          new DefaultRedisScript<>(
              """
              if redis.call('get', KEYS[1]) == ARGV[1] then
                return redis.call('del', KEYS[1])
              end
              return 0
              """,
              Long.class),
          List.of(key),
          token);
    } catch (DataAccessException ignored) {
    }
  }

  private final java.util.Map<String, Integer> local = new java.util.HashMap<>();
  private long minute;

  private synchronized void fallback(String key, int max) {
    long m = System.currentTimeMillis() / 60000;
    if (m != minute) {
      minute = m;
      local.clear();
    }
    if (local.size() > 20000 || local.merge(key, 1, Integer::sum) > max)
      throw new Problem(429, "Too many attempts. Please wait.");
  }

  void limit(String bucket, int max) {
    try {
      Long n =
          redis.execute(
              new DefaultRedisScript<>(
                  """
                  local n=redis.call('incr',KEYS[1])
                  if n==1 then redis.call('expire',KEYS[1],60) end
                  return n
                  """,
                  Long.class),
              List.of("rate:" + bucket));
      if (n != null && n > max) throw new Problem(429, "Too many attempts. Try again in a minute.");
    } catch (DataAccessException ignored) {
      fallback(bucket, max);
    }
  }
}
