package dev.sightline;

import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class Scope {
  final JdbcTemplate db;
  final TransactionTemplate tx;

  Scope(JdbcTemplate db, TransactionTemplate tx) {
    this.db = db;
    this.tx = tx;
  }

  static void set(JdbcTemplate db, String principal) {
    db.queryForObject("SELECT set_config('sightline.scope',?,true)", String.class, principal);
  }

  <T> T user(UUID id, Supplier<T> action) {
    return run(id.toString(), action);
  }

  <T> T internal(Supplier<T> action) {
    return run("service", action);
  }

  private <T> T run(String principal, Supplier<T> action) {
    return tx.execute(
        s -> {
          set(db, principal);
          return action.get();
        });
  }
}
