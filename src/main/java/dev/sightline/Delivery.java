package dev.sightline;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.*;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.retrytopic.TopicSuffixingStrategy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@EnableKafkaRetryTopic
class Delivery {
  static final String TOPIC = "sightline.events";
  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  private final KafkaTemplate<String, String> kafka;

  Delivery(JdbcTemplate db, TransactionTemplate tx, KafkaTemplate<String, String> kafka) {
    this.db = db;
    this.tx = tx;
    this.kafka = kafka;
  }

  // Only the opaque outbox ID crosses Kafka. No customer address or ticket secret.
  // One transaction per publish so a slow broker cannot lock a batch of rows.
  @Scheduled(fixedDelay = 400, initialDelay = 1000)
  void relay() {
    for (int i = 0; i < 100; i++) {
      Boolean more =
          tx.execute(
              status -> {
                var ids =
                    db.queryForList(
                        """
                        SELECT id FROM outbox WHERE sent_at IS NULL ORDER BY created_at
                        LIMIT 1 FOR UPDATE SKIP LOCKED
                        """,
                        UUID.class);
                if (ids.isEmpty()) return false;
                UUID id = ids.getFirst();
                try {
                  kafka.send(TOPIC, id.toString(), id.toString()).get(12, TimeUnit.SECONDS);
                } catch (Exception e) {
                  if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                  LoggerFactory.getLogger(Delivery.class)
                      .warn("Publish deferred for {} ({})", id, e.toString());
                  return false;
                }
                db.update("UPDATE outbox SET sent_at=clock_timestamp() WHERE id=?", id);
                return true;
              });
      if (!Boolean.TRUE.equals(more)) break;
    }
  }

  @RetryableTopic(
      attempts = "4",
      backOff = @BackOff(delay = 1000, multiplier = 2),
      topicSuffixingStrategy = TopicSuffixingStrategy.SUFFIX_WITH_INDEX_VALUE,
      replicationFactor = "1",
      numPartitions = "1",
      autoStartDltHandler = "false")
  @KafkaListener(topics = TOPIC, groupId = "sightline-inbox")
  void consume(String event) {
    tx.executeWithoutResult(
        st -> {
          Scope.set(db, "service");
          deliver(event);
        });
  }

  private void deliver(String event) {
    UUID id = UUID.fromString(event);
    // Upsert handles a crash after consumer commit and before offset commit.
    int count =
        db.update(
            """
            INSERT INTO notifications(event_id,account_id,message,occurred_at)
              SELECT o.id,b.account_id,o.message,o.created_at FROM outbox o
              JOIN bookings b ON b.id=o.booking_id WHERE o.id=?
            ON CONFLICT (event_id) DO NOTHING
            """,
            id);
    if (count == 0
        && !db.queryForObject(
            "SELECT EXISTS(SELECT FROM notifications WHERE event_id=?)", Boolean.class, id))
      throw new IllegalStateException("Unknown event " + id);
  }
}
