package dev.sightline;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/methods")
class Wallet {
  final Accounts auth;
  final Scope scope;
  final JdbcTemplate db;

  Wallet(Accounts auth, Scope scope, JdbcTemplate db) {
    this.auth = auth;
    this.scope = scope;
    this.db = db;
  }

  UUID customer(String token) {
    var u = auth.require(token);
    if (!u.role().equals("CUSTOMER")) throw new Problem(403, "Customers only.");
    return u.id();
  }

  record Preference(String kind, String hint) {}

  @GetMapping
  Object list(@CookieValue(defaultValue = "") String sightline) {
    UUID u = customer(sightline);
    return scope.user(
        u,
        () ->
            db.queryForList(
                "SELECT id,kind,hint FROM preferences WHERE account_id=? ORDER BY kind,hint", u));
  }

  @PostMapping
  void save(@CookieValue(defaultValue = "") String sightline, @RequestBody Preference p) {
    UUID u = customer(sightline);
    String kind = Objects.toString(p.kind, ""), value = Accounts.normalize(p.hint);
    if (!(kind.equals("UPI")
        ? value.matches("[a-z0-9._-]{2,64}@[a-z0-9]{2,32}")
        : Set.of("Debit", "Credit").contains(kind) && value.matches("[0-9]{4}")))
      throw Problem.invalid("Enter a UPI ID or only the last four digits.");
    scope.user(
        u,
        () -> {
          db.queryForObject("SELECT id FROM accounts WHERE id=? FOR UPDATE", UUID.class, u);
          if (db.queryForObject(
                  "SELECT count(*) FROM preferences WHERE account_id=?", Integer.class, u)
              >= 8) throw Problem.conflict("Remove a method first. You can save up to eight.");
          if (db.update(
                  "INSERT INTO preferences(account_id,kind,hint) VALUES(?,?,?) ON CONFLICT DO"
                      + " NOTHING",
                  u,
                  kind,
                  value)
              == 0) throw Problem.conflict("Already saved.");
          return true;
        });
  }

  @DeleteMapping("/{id}")
  void remove(@CookieValue(defaultValue = "") String sightline, @PathVariable UUID id) {
    UUID u = customer(sightline);
    if (scope.user(u, () -> db.update("DELETE FROM preferences WHERE account_id=? AND id=?", u, id))
        == 0) throw new Problem(404, "No matching method.");
  }
}
