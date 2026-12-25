package dev.sightline;

import static org.junit.jupiter.api.Assertions.*;

import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "management.server.port=0",
      "spring.data.redis.database=13",
      "TICKET_POLL_MS=86400000",
      "spring.flyway.schemas=sightline_stress",
      "spring.datasource.hikari.connection-init-sql=SET search_path TO sightline_stress",
      "logging.level.org.apache.kafka=WARN",
      "logging.level.kafka=WARN",
      "PAYMENT_MODE=DEMO"
    })
@EmbeddedKafka(partitions = 1, bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@EnabledIfEnvironmentVariable(named = "RUN_STRESS", matches = "true")
@DirtiesContext
class BookingStressTest {
  @Autowired JdbcTemplate db;
  @Autowired Scope scope;
  @Autowired BrowserPolicy policy;
  @Autowired tools.jackson.databind.ObjectMapper json;

  @Value("${local.server.port}")
  int port;

  URI api(String path) {
    return URI.create("http://127.0.0.1:" + port + "/api/" + path);
  }

  @Test
  void contention() throws Exception {
    // All clients share loopback. Increase the per-address quota only in this disposable server.
    policy.writeLimit = 10000;
    try (var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
      run(http, 1000, 1);
      run(http, 5000, 100);
    }
  }

  void run(HttpClient http, int n, int capacity) throws Exception {
    int event = ThreadLocalRandom.current().nextInt(100000, 2000000000);
    db.update(
        "INSERT INTO shows(id,title,venue,kind,starts_at,revision)"
            + " VALUES(?,'Contention','Hall','Live',now()+interval '1 day',1)",
        event);
    List<Object[]> seats = new ArrayList<>(),
        people = new ArrayList<>(),
        sessions = new ArrayList<>();
    String[] tokens = new String[n];
    for (int i = 0; i < capacity; i++)
      seats.add(new Object[] {event, "" + (char) ('A' + i / 12) + (i % 12 + 1)});
    db.batchUpdate("INSERT INTO seats(show_id,label,price) VALUES(?,?,699)", seats);
    for (int i = 0; i < n; i++) {
      UUID uid = UUID.randomUUID();
      tokens[i] = UUID.randomUUID().toString();
      people.add(
          new Object[] {
            uid, "s" + uid.toString().replace("-", "").substring(0, 16), uid + "@example.test"
          });
      sessions.add(new Object[] {Accounts.digest(tokens[i]), uid});
    }
    db.batchUpdate(
        "INSERT INTO accounts(id,username,email,password_hash) VALUES(?,?,?,'disabled')", people);
    db.batchUpdate("INSERT INTO sessions VALUES(?,?,now()+interval '15 minutes')", sessions);
    AtomicInteger next = new AtomicInteger(), wins = new AtomicInteger();
    int workers = 64;
    var start = new CyclicBarrier(workers);
    long began = System.nanoTime();
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<Void>> jobs = new ArrayList<>();
      for (int w = 0; w < workers; w++)
        jobs.add(
            pool.submit(
                () -> {
                  var csrf =
                      http.send(
                          HttpRequest.newBuilder(api("csrf"))
                              .timeout(Duration.ofSeconds(30))
                              .build(),
                          HttpResponse.BodyHandlers.ofString());
                  assertEquals(200, csrf.statusCode());
                  String session =
                      csrf.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
                  String proof = json.readTree(csrf.body()).path("token").asString();
                  start.await(45, TimeUnit.SECONDS);
                  for (int i; (i = next.getAndIncrement()) < n; ) {
                    var request =
                        HttpRequest.newBuilder()
                            .timeout(Duration.ofSeconds(30))
                            .header("Content-Type", "application/json")
                            .header("Cookie", session + "; sightline=" + tokens[i])
                            .header("X-CSRF-Token", proof);
                    var payload =
                        json.writeValueAsString(
                            Map.of(
                                "showId",
                                event,
                                "revision",
                                1,
                                "labels",
                                List.of(seats.get(i % capacity)[1])));
                    var held =
                        http.send(
                            request
                                .uri(api("holds"))
                                .POST(HttpRequest.BodyPublishers.ofString(payload))
                                .build(),
                            HttpResponse.BodyHandlers.ofString());
                    if (held.statusCode() == 409) continue;
                    assertEquals(200, held.statusCode());
                    String root = json.readTree(held.body()).path("id").asString();
                    var commit =
                        request
                            .uri(api("holds/" + root + "/confirm"))
                            .POST(HttpRequest.BodyPublishers.ofString("{}"))
                            .build();
                    for (int replay = 0; replay < 2; replay++)
                      assertEquals(
                          200,
                          http.send(commit, HttpResponse.BodyHandlers.discarding()).statusCode());
                    wins.incrementAndGet();
                  }
                  return null;
                }));
      for (var job : jobs) job.get(5, TimeUnit.MINUTES);
    }
    assertEquals(capacity, wins.get());
    scope.internal(
        () -> {
          var row =
              db.queryForMap(
                  "SELECT count(*) AS total,count(distinct b.label) AS places,count(distinct"
                      + " b.account_id) AS buyers FROM bookings b JOIN tickets t ON"
                      + " b.id=t.booking_id WHERE b.show_id=?",
                  event);
          for (Object value : row.values()) assertEquals(capacity, ((Number) value).intValue());
          assertEquals(
              0,
              db.queryForObject(
                  "SELECT count(*) FROM seats WHERE show_id=? AND holder IS NOT NULL",
                  Integer.class,
                  event));
          return true;
        });
    System.out.printf(
        "PASS %d customers, %d workers, %d unique bookings, %d conflicts, %d replays, %.2fs%n",
        n, workers, wins.get(), n - wins.get(), wins.get(), (System.nanoTime() - began) / 1e9);
  }
}
