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

  Cache(StringRedisTemplate redis) {
    this.redis = redis;
  }

  String read(String key, Duration ttl, Supplier<String> load) {
    try {
      String hit = redis.opsForValue().get(key);
      if (hit != null) return hit;
    } catch (DataAccessException e) {
      return load.get();
    }
    String value = load.get();
    try {
      redis.opsForValue().set(key, value, ttl);
    } catch (DataAccessException ignored) {
      /* Advisory only. */
    }
    return value;
  }

  void forget(String key) {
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
