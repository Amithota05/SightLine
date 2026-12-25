package dev.sightline;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.*;

class PolicyTest {
  @Test
  void identity() {
    assertEquals("a_09", Accounts.validate("username", " A_09 "));
    assertEquals("x+y@dev.in", Accounts.validate("email", "X+y@Dev.IN"));
    for (String bad : new String[] {"", "a..b@example.org", "a@b", "@a.in", "x@-example.com"})
      assertThrows(Problem.class, () -> Accounts.validate("email", bad));
    assertThrows(Problem.class, () -> Accounts.validate("other", "alice"));
    assertThrows(Problem.class, () -> Accounts.validate("username", "A B"));
  }

  @Test
  void passwords() {
    String valid = "Morning!123";
    Accounts.validatePassword(valid, valid);
    assertThrows(Problem.class, () -> Accounts.validatePassword(valid, "different"));
    for (String p :
        new String[] {
          "Short1!",
          "noUpper1234",
          "missingUpper!a".toLowerCase() + "4",
          "MissingNumber!",
          "NONLOWER12!",
          "Evening!123" + "é".repeat(32)
        }) assertThrows(Problem.class, () -> Accounts.validatePassword(p, p));
  }

  @SuppressWarnings("unchecked")
  @Test
  void cachedReadBypassesDatabaseAndTimesOutSafely() {
    var redis = mock(StringRedisTemplate.class);
    ValueOperations<String, String> ops = mock(ValueOperations.class);
    when(redis.opsForValue()).thenReturn(ops);
    when(ops.get("test")).thenReturn("cached").thenThrow(new QueryTimeoutException("offline"));
    Supplier<String> load = mock(Supplier.class);
    when(load.get()).thenReturn("db");
    Cache cache = new Cache(redis);
    assertEquals("cached", cache.read("test", Duration.ofSeconds(1), load));
    verifyNoInteractions(load);
    assertEquals("db", cache.read("test", Duration.ofSeconds(1), load));
    verify(load).get();
  }
}
