package dev.sightline;

import static dev.sightline.Reservations.*;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.annotation.DirtiesContext;

@SpringBootTest(
    properties = {
      "spring.data.redis.database=14",
      "spring.flyway.schemas=sightline_test",
      "spring.datasource.hikari.connection-init-sql=SET search_path TO sightline_test",
      "logging.level.org.apache.kafka=WARN",
      "logging.level.kafka=WARN",
      "app.hold-seconds=60"
    })
@EmbeddedKafka(partitions = 1, bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@DirtiesContext
@EnabledIfEnvironmentVariable(named = "RUN_INTEGRATION", matches = "true")
class BookingTest {
  @Autowired Reservations sales;
  @Autowired JdbcTemplate db;
  @Autowired Cache cache;
  @Autowired Delivery delivery;
  @Autowired StringRedisTemplate redis;
  @Autowired EmbeddedKafkaBroker broker;
  @Autowired KafkaTemplate<String, String> kafka;

  // Exercise the actual Redis scripts. Only SMTP delivery is mocked here.
  private record Challenge(EmailCodes service, String email, String code, String slot) {}

  private Challenge challenge() throws Exception {
    var mail = org.mockito.Mockito.mock(org.springframework.mail.javamail.JavaMailSender.class);
    var message =
        new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()));
    org.mockito.Mockito.when(mail.createMimeMessage()).thenReturn(message);
    var codes = new EmailCodes(redis, mail, "test@example.test", "ab".repeat(32));
    String email = UUID.randomUUID() + "@example.test";
    codes.issue(EmailCodes.Purpose.REGISTER, email, "account", true);
    org.mockito.Mockito.verify(mail, org.mockito.Mockito.timeout(4000)).send(message);
    String html = message.getSubject();
    assertTrue(html.contains("Verify"));
    var out = new java.io.ByteArrayOutputStream();
    message.writeTo(out);
    var m = java.util.regex.Pattern.compile("Your code is ([0-9]{6})").matcher(out.toString());
    assertTrue(m.find());
    return new Challenge(
        codes, email, m.group(1), EmailCodes.slot(EmailCodes.Purpose.REGISTER, email));
  }

  @Test
  void emailLimitsAndExpiry() throws Exception {
    var c = challenge();
    var purpose = EmailCodes.Purpose.REGISTER;
    assertEquals(
        429,
        assertThrows(Problem.class, () -> c.service.issue(purpose, c.email, "account", true))
            .status);
    assertTrue(redis.getExpire(c.slot) > 290 && redis.getExpire(c.slot) <= 300);
    assertTrue(redis.getExpire(c.slot + ":wait") > 20 && redis.getExpire(c.slot + ":wait") <= 30);
    assertThrows(
        Problem.class,
        () -> c.service.consume(EmailCodes.Purpose.RESET, c.email, "account", c.code));
    for (int i = 0; i < 5; i++) {
      assertTrue(redis.hasKey(c.slot));
      assertThrows(Problem.class, () -> c.service.consume(purpose, c.email, "other", c.code));
    }
    assertFalse(redis.hasKey(c.slot));
    assertThrows(Problem.class, () -> c.service.consume(purpose, c.email, "account", c.code));
    var expired = challenge();
    redis.expire(expired.slot, Duration.ofMillis(1));
    await().until(() -> !redis.hasKey(expired.slot));
    assertThrows(
        Problem.class,
        () -> expired.service.consume(purpose, expired.email, "account", expired.code));
  }

  @Test
  void oneEmailCodeHasOneWinner() throws Exception {
    var c = challenge();
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var start = new CountDownLatch(1);
      List<Future<Integer>> results = new ArrayList<>();
      for (int i = 0; i < 16; i++)
        results.add(
            pool.submit(
                () -> {
                  start.await();
                  try {
                    c.service.consume(EmailCodes.Purpose.REGISTER, c.email, "account", c.code);
                    return 1;
                  } catch (Problem denied) {
                    return 0;
                  }
                }));
      start.countDown();
      int winners = 0;
      for (var f : results) winners += f.get(5, TimeUnit.SECONDS);
      assertEquals(1, winners);
    }
  }

  @Test
  void generalAdmissionStopsAtCapacity() throws Exception {
    int event = show();
    db.update("UPDATE shows SET layout='Ground', capacity=2 WHERE id=?", event);
    assertThrows(Problem.class, () -> sales.hold(account(), new Choice(event, "A1", 1)));
    var start = new CountDownLatch(1);
    var winners = new ConcurrentHashMap<UUID, Lease>();
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var attempts = new ArrayList<Future<?>>();
      for (int i = 0; i < 24; i++) {
        UUID owner = account();
        attempts.add(
            pool.submit(
                () -> {
                  start.await();
                  try {
                    winners.put(owner, sales.hold(owner, new Choice(event, "GA", 1)));
                  } catch (Problem rejected) {
                    assertEquals(409, rejected.status);
                  }
                  return null;
                }));
      }
      start.countDown();
      for (var f : attempts) f.get(12, TimeUnit.SECONDS);
    }
    assertEquals(2, winners.size());
    winners.forEach(
        (owner, lease) -> {
          assertEquals("GA", lease.label());
          sales.finish(owner, lease.id(), true);
          assertEquals("GA", sales.history(owner).getFirst().get("label"));
        });
    assertFalse(sales.availability(event).contains("A1"));
    assertThrows(Problem.class, () -> sales.hold(account(), new Choice(event, "GA", 1)));
  }

  UUID account() {
    UUID id = UUID.randomUUID();
    db.update(
        "INSERT INTO accounts(id,username,email,password_hash) VALUES(?,?,?,?)",
        id,
        id.toString().substring(0, 20),
        id + "@example.com",
        "unused");
    return id;
  }

  int count(String sql, Object... args) {
    return new Scope(db, tx).internal(() -> db.queryForObject(sql, Integer.class, args));
  }

  int show() {
    int id = ThreadLocalRandom.current().nextInt(100, 2_000_000_000);
    db.update(
        "INSERT INTO shows(id,title,venue,kind,starts_at,revision)"
            + " VALUES(?,'Test','Hall','Live',now()+interval '4 days',1)",
        id);
    db.update("INSERT INTO seats(show_id,label,price) VALUES(?,'A1',699),(?,'A2',699)", id, id);
    return id;
  }

  @Test
  void contendersAndReplay() throws Exception {
    int show = show();
    Choice c = new Choice(show, "A1", 1);
    var gate = new CountDownLatch(1);
    var users = new ArrayList<UUID>();
    for (int i = 0; i < 64; i++) users.add(account());
    var winners = new ConcurrentHashMap<UUID, Lease>();
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var futures =
          users.stream()
              .map(
                  u ->
                      pool.submit(
                          () -> {
                            gate.await();
                            try {
                              winners.put(u, sales.hold(u, c));
                            } catch (Problem p) {
                              assertEquals(409, p.status);
                            }
                            return true;
                          }))
              .toList();
      gate.countDown();
      for (var f : futures) f.get(20, TimeUnit.SECONDS);
      assertEquals(1, winners.size());
      UUID user = winners.keys().nextElement(), id = winners.get(user).id();
      // Simulate losing the Redis lease before confirmation.
      redis.delete("lock:" + show + ":1:A1");
      assertThrows(Problem.class, () -> sales.hold(account(), c));
      assertThrows(Problem.class, () -> sales.finish(account(), id, true));
      var confirmations = new ArrayList<Future<Receipt>>();
      for (int i = 0; i < 16; i++)
        confirmations.add(pool.submit(() -> sales.finish(user, id, true)));
      for (var f : confirmations) assertEquals(id, f.get().id());
      assertEquals(1, count("SELECT count(*) FROM bookings WHERE show_id=?", show));
      assertEquals(1, count("SELECT count(*) FROM outbox WHERE booking_id=?", id));
      assertThrows(Problem.class, () -> sales.hold(account(), c));
      assertThrows(Problem.class, () -> sales.cancel(account(), id));
      sales.cancel(user, id);
      assertThrows(Problem.class, () -> sales.finish(user, id, true));
      assertThrows(Problem.class, () -> sales.cancel(user, id));
      assertNotNull(sales.hold(account(), c));
    }
  }

  @Test
  void expiryAndOldRelease() {
    UUID first = account(), second = account();
    int show = show();
    Choice c = new Choice(show, "A1", 1);
    Lease old = sales.hold(first, c);
    assertThrows(Problem.class, () -> sales.hold(first, new Choice(show, "A2", 1)));
    db.update("UPDATE seats SET hold_until=now()-interval '1 second' WHERE hold_id=?", old.id());
    assertThrows(Problem.class, () -> sales.finish(first, old.id(), true));
    String key = "lock:" + show + ":1:A1";
    redis.delete(key);
    Lease fresh = sales.hold(second, c);
    cache.release(key, old.id().toString());
    assertEquals(fresh.id().toString(), redis.opsForValue().get(key));
    assertThrows(Problem.class, () -> sales.finish(first, old.id(), false));
    sales.finish(second, fresh.id(), false);
    assertFalse(redis.hasKey(key));
  }

  @Test
  void reissueAndInbox() {
    int show = show();
    UUID a = account(), b = account();
    UUID booking = sales.hold(a, new Choice(show, "A1", 1)).id();
    sales.finish(a, booking, true);
    UUID other = sales.hold(b, new Choice(show, "A2", 1)).id();
    sales.finish(b, other, true);
    sales.cancel(b, other);
    Lease old = sales.hold(b, new Choice(show, "A2", 1));
    var change = new Change(Instant.now().plus(Duration.ofDays(5)), 1);
    assertEquals(1, sales.reschedule(show, change));
    assertThrows(Problem.class, () -> sales.reschedule(show, change));
    assertThrows(Problem.class, () -> sales.finish(b, old.id(), true));
    assertThrows(Problem.class, () -> sales.hold(b, new Choice(show, "A2", 1)));
    assertNotNull(sales.hold(b, new Choice(show, "A2", 2)));
    assertEquals(
        1,
        count(
            "SELECT count(*) FROM tickets WHERE booking_id=? AND revoked_at IS NOT NULL", booking));
    assertEquals(
        1,
        count(
            "SELECT count(*) FROM tickets WHERE booking_id=? AND revision=2 AND revoked_at IS NULL",
            booking));
    assertEquals(
        0, count("SELECT count(*) FROM tickets WHERE booking_id=? AND revoked_at IS NULL", other));
    await()
        .atMost(Duration.ofSeconds(40))
        .until(() -> count("SELECT count(*) FROM notifications WHERE account_id=?", a) == 2);
    String event =
        db.queryForObject(
            "SELECT id::text FROM outbox WHERE booking_id=? AND kind='RESCHEDULED'",
            String.class,
            booking);
    delivery.consume(event);
    assertEquals(2, count("SELECT count(*) FROM notifications WHERE account_id=?", a));
  }

  @Test
  void poisonMessageReachesDlt() throws Exception {
    var props = KafkaTestUtils.consumerProps(broker, "audit-" + UUID.randomUUID(), false);
    props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    try (var consumer =
        new KafkaConsumer<>(props, new StringDeserializer(), new StringDeserializer())) {
      consumer.subscribe(List.of(Delivery.TOPIC + "-dlt"));
      String missing = UUID.randomUUID().toString();
      kafka.send(Delivery.TOPIC, missing).get(10, TimeUnit.SECONDS);
      long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(40);
      while (System.nanoTime() < until) {
        for (var record : consumer.poll(Duration.ofMillis(500)))
          if (missing.equals(record.value())) return;
      }
      fail("Missing dead letter");
    }
  }

  @Autowired org.springframework.transaction.support.TransactionTemplate tx;

  @Test
  void databaseAloneProtectsSameSeat() throws Exception {
    int id = show();
    Choice choice = new Choice(id, "A2", 1);
    var noRedis = new Reservations(db, org.mockito.Mockito.mock(Cache.class), tx, 60, false);
    var users = new ArrayList<UUID>();
    for (int i = 0; i < 32; i++) users.add(account());
    CountDownLatch gate = new CountDownLatch(1);
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var attempts =
          users.stream()
              .map(
                  user ->
                      pool.submit(
                          () -> {
                            gate.await();
                            try {
                              Lease lease = noRedis.hold(user, choice);
                              noRedis.finish(user, lease.id(), true);
                              return 1;
                            } catch (Problem p) {
                              assertEquals(409, p.status);
                              return 0;
                            }
                          }))
              .toList();
      gate.countDown();
      int successes = 0;
      for (var attempt : attempts) successes += attempt.get(20, TimeUnit.SECONDS);
      assertEquals(1, successes);
      assertEquals(1, count("SELECT count(*) FROM bookings WHERE show_id=?", id));
    }
  }

  @Test
  void failedRescheduleLeavesOriginalTicketAndNoMessage() {
    int id = show();
    UUID a = account();
    UUID booking = sales.hold(a, new Choice(id, "A1", 1)).id();
    sales.finish(a, booking, true);
    var before = sales.history(a);
    tx.executeWithoutResult(
        status -> {
          assertEquals(
              1, sales.reschedule(id, new Change(Instant.now().plus(Duration.ofDays(1)), 1)));
          status.setRollbackOnly();
        });
    assertEquals(before, sales.history(a));
    assertEquals(1, count("SELECT count(*) FROM tickets WHERE booking_id=?", booking));
    assertEquals(
        0, count("SELECT count(*) FROM outbox WHERE booking_id=? AND kind='RESCHEDULED'", booking));
  }

  @Test
  void reschedulingAndConfirmationSerialize() throws Exception {
    for (int i = 0; i < 8; i++) {
      int id = show();
      UUID a = account(), token = sales.hold(a, new Choice(id, "A1", 1)).id();
      CountDownLatch gate = new CountDownLatch(1);
      try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
        var confirm =
            pool.submit(
                () -> {
                  gate.await();
                  try {
                    sales.finish(a, token, true);
                    return 1;
                  } catch (Problem p) {
                    assertTrue(p.status == 404 || p.status == 409);
                    return 0;
                  }
                });
        var move =
            pool.submit(
                () -> {
                  gate.await();
                  return sales.reschedule(
                      id, new Change(Instant.now().plus(Duration.ofDays(1)), 1));
                });
        gate.countDown();
        int won = confirm.get(10, TimeUnit.SECONDS);
        assertEquals(won, move.get(10, TimeUnit.SECONDS));
        assertEquals(
            won,
            count(
                "SELECT count(*) FROM tickets WHERE booking_id=? AND revision=2 AND revoked_at IS"
                    + " NULL",
                token));
        assertEquals(
            0,
            count(
                "SELECT count(*) FROM tickets WHERE booking_id=? AND revision=1 AND revoked_at IS"
                    + " NULL",
                token));
      }
    }
  }

  @Autowired Accounts accounts;
  @Autowired Scope scope;
  @Autowired tools.jackson.databind.ObjectMapper json;

  @Test
  void databaseIsolation() {
    UUID a = account(), b = account();
    int event = show();
    scope.user(a, () -> db.update("INSERT INTO saved VALUES(?,?)", a, event));
    assertEquals(
        1,
        (int)
            scope.user(
                a,
                () ->
                    db.queryForObject(
                        "SELECT count(*) FROM saved WHERE show_id=?", Integer.class, event)));
    assertEquals(
        0,
        (int)
            scope.user(
                b,
                () ->
                    db.queryForObject(
                        "SELECT count(*) FROM saved WHERE show_id=?", Integer.class, event)));
    assertEquals(
        0, db.queryForObject("SELECT count(*) FROM saved WHERE show_id=?", Integer.class, event));
    assertThrows(
        org.springframework.dao.DataAccessException.class,
        () -> scope.user(b, () -> db.update("INSERT INTO saved VALUES(?,?)", a, 1)));
  }

  static String sign(byte[] data, String secret) throws Exception {
    var h = javax.crypto.Mac.getInstance("HmacSHA256");
    h.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(), "HmacSHA256"));
    return HexFormat.of().formatHex(h.doFinal(data));
  }

  @Test
  void signedCaptureAndLatePayment() throws Exception {
    String secret = UUID.randomUUID().toString();
    Payments gateway =
        new Payments(
            accounts,
            sales,
            db,
            json,
            scope,
            "RAZORPAY",
            "rzp_test_fixture",
            "fixture",
            secret,
            "");
    for (boolean late : new boolean[] {false, true}) {
      UUID u = account();
      int event = show();
      Lease l = sales.hold(u, new Choice(event, "A1", 1));
      String order = "order_" + l.id().toString().replace("-", "");
      String payment = "pay_" + order.substring(6);
      scope.internal(
          () ->
              db.update(
                  "INSERT INTO"
                      + " payments(id,account_id,show_id,label,amount,expires_at,method,status,order_id)"
                      + " VALUES (?,?,?,'A1',69900,now()+interval '2"
                      + " minutes','RAZORPAY','PENDING',?)",
                  l.id(),
                  u,
                  event,
                  order));
      if (late) sales.finish(u, l.id(), false);
      String template =
          """
          {"event":"payment.captured","payload":{"payment":{"entity":{
            "id":"%s","captured":true,"status":"captured","amount":69900,
            "order_id":"%s","currency":"INR"}}}}
          """
              .formatted(payment, order);
      byte[] raw = template.getBytes();
      byte[] mismatch = template.replace("69900", "69901").getBytes();
      String validSignature = sign(raw, secret);
      assertThrows(Problem.class, () -> gateway.webhook(mismatch, validSignature));
      assertThrows(Problem.class, () -> gateway.webhook(mismatch, sign(mismatch, secret)));
      assertEquals(0, sales.history(u).size());
      gateway.webhook(raw, validSignature);
      gateway.webhook(raw, validSignature);
      assertEquals(late ? 0 : 1, sales.history(u).size());
      assertEquals(
          late ? "REFUND_DUE" : "PAID",
          scope.user(
              u,
              () ->
                  db.queryForObject(
                      "SELECT status FROM payments WHERE id=?", String.class, l.id())));
    }
  }

  @Test
  void manualReferenceNeedsIndependentReview() {
    int event = show();
    UUID u = account(), reviewer = account();
    Lease lease = sales.hold(u, new Choice(event, "A2", 1));
    Payments pay = new Payments(accounts, sales, db, json, scope, "DEMO", "", "", "", "");
    scope.internal(
        () ->
            db.update(
                "INSERT INTO"
                    + " payments(id,account_id,show_id,label,amount,expires_at,method,status,utr)"
                    + " VALUES (?,?,?,'A2',69900,now()+interval '2 minutes','UPI','REVIEW',?)",
                lease.id(),
                u,
                event,
                Long.toString(ThreadLocalRandom.current().nextLong(100000000000L, 999999999999L))));
    assertThrows(Problem.class, () -> pay.settle(lease.id(), null, u));
    assertTrue(sales.history(u).isEmpty());
    pay.settle(lease.id(), null, reviewer);
    assertEquals(1, sales.history(u).size());
    sales.cancel(u, lease.id());
    assertEquals(
        "REFUND_DUE",
        scope.user(
            u,
            () ->
                db.queryForObject(
                    "SELECT status FROM payments WHERE id=?", String.class, lease.id())));
  }
}
