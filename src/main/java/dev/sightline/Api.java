package dev.sightline;

import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class Api {
  private final Accounts accounts;
  private final Reservations sales;
  private final JdbcTemplate db;

  @Value("${PAYMENT_MODE:DEMO}")
  String mode;

  @org.springframework.beans.factory.annotation.Autowired Scope scope;

  @Value("${SUPPORT_EMAIL:}")
  String email;

  @Value("${SUPPORT_PHONE:}")
  String phone;

  @GetMapping("/config")
  Object config() {
    return Map.of("payment", mode, "email", email, "phone", phone);
  }

  Api(Accounts accounts, Reservations sales, JdbcTemplate db) {
    this.accounts = accounts;
    this.sales = sales;
    this.db = db;
  }

  @GetMapping("/events")
  Object events() {
    return sales.events();
  }

  @GetMapping(value = "/events/{id}/seats", produces = "application/json")
  String seats(@PathVariable int id) {
    return sales.availability(id);
  }

  @GetMapping("/holds")
  Object holds(@CookieValue(defaultValue = "") String sightline) {
    return sales.groups(accounts.require(sightline).id());
  }

  @PostMapping("/holds")
  Object hold(
      @CookieValue(defaultValue = "") String sightline, @RequestBody Reservations.Basket choice) {
    return sales.holdGroup(accounts.buyer(sightline), choice);
  }

  @PostMapping("/holds/{id}/confirm")
  Object confirm(@CookieValue(defaultValue = "") String sightline, @PathVariable UUID id) {
    UUID u = accounts.buyer(sightline);
    if (!"DEMO".equals(mode)) throw new Problem(403, "Payment confirmation required.");
    return sales.finishGroup(u, id, true);
  }

  @DeleteMapping("/holds/{id}")
  void release(@CookieValue(defaultValue = "") String sightline, @PathVariable UUID id) {
    sales.finishGroup(accounts.require(sightline).id(), id, false);
  }

  @GetMapping("/bookings")
  Object history(@CookieValue(defaultValue = "") String sightline) {
    return sales.history(accounts.require(sightline).id());
  }

  @PostMapping("/bookings/{id}/cancel")
  void cancel(@CookieValue(defaultValue = "") String sightline, @PathVariable UUID id) {
    sales.cancel(accounts.require(sightline).id(), id);
  }

  @GetMapping("/notifications")
  Object inbox(@CookieValue(defaultValue = "") String sightline) {
    UUID u = accounts.require(sightline).id();
    return scope.user(
        u,
        () ->
            db.queryForList(
                "SELECT event_id,message,occurred_at,seen FROM notifications WHERE account_id=?"
                    + " ORDER BY occurred_at DESC LIMIT 50",
                u));
  }

  @PostMapping("/notifications/{id}/seen")
  void seen(@CookieValue(defaultValue = "") String sightline, @PathVariable UUID id) {
    UUID u = accounts.require(sightline).id();
    scope.user(
        u,
        () ->
            db.update(
                "UPDATE notifications SET seen=true WHERE event_id=? AND account_id=?", id, u));
  }

  @GetMapping("/saved")
  Object saved(@CookieValue(defaultValue = "") String sightline) {
    UUID u = accounts.require(sightline).id();
    return scope.user(
        u, () -> db.queryForList("SELECT show_id FROM saved WHERE account_id=?", Integer.class, u));
  }

  @PostMapping("/saved/{id}")
  void save(@CookieValue(defaultValue = "") String sightline, @PathVariable int id) {
    UUID u = accounts.require(sightline).id();
    scope.user(
        u,
        () ->
            db.update(
                "INSERT INTO saved SELECT ?,id FROM shows WHERE id=? AND NOT archived AND"
                    + " starts_at>now() ON CONFLICT DO NOTHING",
                u,
                id));
  }

  @DeleteMapping("/saved/{id}")
  void unsave(@CookieValue(defaultValue = "") String sightline, @PathVariable int id) {
    UUID u = accounts.require(sightline).id();
    scope.user(u, () -> db.update("DELETE FROM saved WHERE account_id=? AND show_id=?", u, id));
  }

  @PostMapping("/admin/events/{id}/reschedule")
  Object change(
      @CookieValue(defaultValue = "") String sightline,
      @PathVariable int id,
      @RequestBody Reservations.Change change) {
    accounts.admin(sightline);
    return Map.of("reissued", sales.reschedule(id, change));
  }
}
