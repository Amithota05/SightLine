package dev.sightline;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class Operations {
  private final JdbcTemplate db;
  private final AtomicLong pending;

  Operations(JdbcTemplate db, MeterRegistry metrics) {
    this.db = db;
    pending = metrics.gauge("sightline.outbox.pending", new AtomicLong());
  }

  @Scheduled(fixedDelay = 5000)
  void sample() {
    pending.set(db.queryForObject("SELECT count(*) FROM outbox WHERE sent_at IS NULL", Long.class));
  }
}
