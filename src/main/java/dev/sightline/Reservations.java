package dev.sightline;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class Reservations {
  private final JdbcTemplate db;
  private final Cache cache;

  private final Duration duration;
  private final Scope scope;
  private final boolean caching;
  private static final DateTimeFormatter IST =
      DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm 'IST'", Locale.ENGLISH)
          .withZone(ZoneId.of("Asia/Kolkata"));

  Reservations(
      JdbcTemplate db,
      Cache cache,
      TransactionTemplate tx,
      @Value("${app.hold-seconds}") int seconds,
      @Value("${app.cache}") boolean caching) {
    this.db = db;
    this.cache = cache;
    this.scope = new Scope(db, tx);
    if (seconds < 1 || seconds > 600)
      throw new IllegalArgumentException("Choose 1–600 hold seconds");
    duration = Duration.ofSeconds(seconds);
    this.caching = caching;
  }

  record Choice(int showId, String label, int revision) {}

  record Lease(
      UUID id, int showId, String label, int revision, Instant expiresAt, long remainingMs) {}

  record Show(String title, int revision, Instant date) {}

  record Seat(UUID holder, UUID token, int price, boolean active) {}

  record Receipt(UUID id) {}

  record Change(Instant startsAt, int revision) {}

  private String mapKey(int show) {
    return "map:" + show;
  }

  private String lock(Choice c) {
    return "lock:" + c.showId + ":" + c.revision + ":" + c.label;
  }

  private <T> T write(int show, java.util.function.Supplier<T> action) {
    T result = scope.internal(action);
    cache.forget(mapKey(show)); // after commit
    return result;
  }

  List<Map<String, Object>> events() {
    return db.queryForList(
        """
SELECT id,title,venue,kind,starts_at,revision,category,description,minutes,language,age,poster,base_price,layout,capacity,edition FROM shows
WHERE NOT archived AND starts_at>now() ORDER BY starts_at,id
""");
  }

  String availability(int show) {
    return caching
        ? cache.read(mapKey(show), Duration.ofSeconds(2), () -> snapshot(show))
        : snapshot(show);
  }

  private String snapshot(int show) {
    return scope.internal(() -> readMap(show));
  }

  private String readMap(int show) {
    var result =
        db.queryForList(
            """
SELECT json_build_object('revision',e.revision,'startsAt',e.starts_at,
  'seats',CASE WHEN e.layout='Ground' THEN
  json_build_array(json_build_object('available',count(*) FILTER(WHERE b.id IS NULL AND (s.hold_until IS NULL OR s.hold_until<=now()))))
  ELSE json_agg(json_build_object('label',s.label,'price',s.price,'state',
    CASE WHEN b.id IS NOT NULL THEN 'booked' WHEN s.hold_until>now() THEN 'held'
    ELSE 'open' END) ORDER BY left(s.label,1),substring(s.label,2)::int) END)::text
FROM shows e JOIN seats s ON s.show_id=e.id
LEFT JOIN bookings b ON b.show_id=s.show_id AND b.label=s.label AND b.cancelled_at IS NULL
WHERE e.id=? AND NOT e.archived AND e.starts_at>now() GROUP BY e.id
""",
            String.class,
            show);
    if (result.isEmpty()) throw new Problem(404, "Event unavailable.");
    return result.getFirst();
  }

  // Lock order for every mutation is show -> (account) -> seat -> booking.
  // Shared show locks allow unrelated seats to be sold in parallel.
  private Show event(int id, boolean exclusive) {
    var rows =
        db.query(
            "SELECT title,revision,starts_at FROM shows WHERE id=? AND NOT archived "
                + (exclusive ? "FOR UPDATE" : "FOR SHARE"),
            (r, n) -> new Show(r.getString(1), r.getInt(2), r.getTimestamp(3).toInstant()),
            id);
    if (rows.isEmpty()) throw new Problem(404, "Event unavailable.");
    return rows.getFirst();
  }

  private Instant now() {
    return db.queryForObject("SELECT clock_timestamp()", java.sql.Timestamp.class).toInstant();
  }

  private Seat seat(Choice c) {
    var rows =
        db.query(
            """
            SELECT holder, hold_id, price, hold_until>clock_timestamp()
            FROM seats WHERE show_id=? AND label=? FOR UPDATE
            """,
            (r, n) ->
                new Seat(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getInt(3),
                    r.getBoolean(4)),
            c.showId,
            c.label);
    if (rows.isEmpty()) throw new Problem(404, "Unknown seat.");
    return rows.getFirst();
  }

  private void clear(Choice c) {
    db.update(
        "UPDATE seats SET holder=NULL,hold_id=NULL,hold_until=NULL WHERE show_id=? AND label=?",
        c.showId,
        c.label);
  }

  List<Lease> current(UUID user) {
    return db.query(
        """
SELECT hold_id,show_id,CASE WHEN layout='Ground' THEN 'GA' ELSE label END,revision,hold_until,
  extract(epoch from (hold_until-clock_timestamp()))*1000
FROM seats JOIN shows ON shows.id=show_id WHERE holder=? AND hold_until>clock_timestamp()
""",
        (r, n) ->
            new Lease(
                r.getObject(1, UUID.class),
                r.getInt(2),
                r.getString(3),
                r.getInt(4),
                r.getTimestamp(5).toInstant(),
                Math.max(0, r.getLong(6))),
        user);
  }

  Lease hold(UUID user, Choice request) {
    if ("GA".equals(request.label)) {
      // Allocate an unnumbered pass under a database lock. Concurrent requests skip locked units.
      Lease pass =
          scope.internal(
              () -> {
                var e = event(request.showId, false);
                if (e.revision != request.revision)
                  throw Problem.conflict("Check the updated event.");
                db.queryForObject(
                    "SELECT id FROM accounts WHERE id=? FOR UPDATE", UUID.class, user);
                var ids =
                    db.queryForList(
                        """
SELECT s.label FROM seats s JOIN shows e ON e.id=s.show_id
WHERE s.show_id=? AND e.layout='Ground' AND (s.hold_until IS NULL OR s.hold_until<=clock_timestamp())
AND NOT EXISTS(SELECT FROM bookings b WHERE b.show_id=s.show_id AND b.label=s.label AND b.cancelled_at IS NULL)
LIMIT 1 FOR UPDATE OF s SKIP LOCKED
""",
                        String.class,
                        request.showId);
                if (ids.isEmpty()) throw Problem.conflict("No passes available.");
                return reserve(user, new Choice(request.showId, ids.getFirst(), request.revision));
              });
      cache.forget(mapKey(request.showId));
      return new Lease(pass.id, pass.showId, "GA", pass.revision, pass.expiresAt, pass.remainingMs);
    }
    if (Boolean.TRUE.equals(
        db.queryForObject(
            "SELECT EXISTS(SELECT FROM shows WHERE id=? AND layout='Ground')",
            Boolean.class,
            request.showId))) throw Problem.invalid("Choose general admission.");
    return reserve(user, request);
  }

  private Lease reserve(UUID user, Choice c) {
    if (c.label == null || !c.label.matches("[A-Z][1-9][0-9]{0,2}") || c.revision < 1)
      throw Problem.invalid("Invalid seat or event version.");
    UUID token = UUID.randomUUID();
    cache.acquire(lock(c), token.toString(), duration);
    try {
      return write(
          c.showId,
          () -> {
            Show e = event(c.showId, false);
            if (e.revision != c.revision)
              throw Problem.conflict("Event rescheduled. Review the new time.");
            db.queryForObject("SELECT id FROM accounts WHERE id=? FOR UPDATE", UUID.class, user);
            if (!current(user).isEmpty())
              throw Problem.conflict("Finish or release your existing hold.");
            Seat s = seat(c);
            if (s.active
                || db.queryForObject(
                    """
SELECT EXISTS(SELECT FROM bookings WHERE show_id=? AND label=? AND cancelled_at IS NULL)
""",
                    Boolean.class,
                    c.showId,
                    c.label)) throw Problem.conflict("Seat no longer available.");
            Instant start = now();
            if (!start.isBefore(e.date)) throw Problem.conflict("Event has started.");
            Instant expiry = start.plus(duration).isBefore(e.date) ? start.plus(duration) : e.date;
            db.update(
                "UPDATE seats SET holder=?,hold_id=?,hold_until=? WHERE show_id=? AND label=?",
                user,
                token,
                java.sql.Timestamp.from(expiry),
                c.showId,
                c.label);
            return new Lease(
                token,
                c.showId,
                c.label,
                c.revision,
                expiry,
                Duration.between(start, expiry).toMillis());
          });
    } catch (RuntimeException ex) {
      cache.release(lock(c), token.toString());
      throw ex;
    }
  }

  private String ticketLabel(Choice choice) {
    return Boolean.TRUE.equals(
            db.queryForObject(
                "SELECT layout='Ground' FROM shows WHERE id=?", Boolean.class, choice.showId))
        ? "General admission"
        : choice.label;
  }

  // Re-derive the seat from the token. A retry can arrive after the hold has become a booking.
  private Choice locate(UUID user, UUID token) {
    var rows =
        db.query(
            """
            SELECT show_id,label,revision FROM (
              SELECT show_id,label FROM seats WHERE holder=? AND hold_id=?
              UNION ALL SELECT show_id,label FROM bookings WHERE account_id=? AND id=?
            ) x JOIN shows ON id=show_id
            """,
            (r, n) -> new Choice(r.getInt(1), r.getString(2), r.getInt(3)),
            user,
            token,
            user,
            token);
    if (rows.isEmpty()) throw new Problem(404, "Hold or ticket no longer available.");
    return rows.getFirst();
  }

  Receipt finish(UUID user, UUID token, boolean confirm) {
    Choice c = scope.user(user, () -> locate(user, token));
    Receipt result =
        write(
            c.showId,
            () -> {
              Show e = event(c.showId, false);
              Seat s = seat(c);
              if (!token.equals(s.token) || !user.equals(s.holder)) {
                if (confirm
                    && db.queryForObject(
                        """
SELECT EXISTS(SELECT FROM bookings WHERE id=? AND account_id=? AND cancelled_at IS NULL)
""",
                        Boolean.class,
                        token,
                        user)) return new Receipt(token);
                throw Problem.conflict("This hold is no longer active.");
              }
              if (confirm) {
                if (!s.active
                    || !db.queryForObject(
                        "SELECT hold_until>clock_timestamp() FROM seats WHERE hold_id=?",
                        Boolean.class,
                        token)
                    || !now().isBefore(e.date))
                  throw Problem.conflict("Hold expired. Choose a seat again.");
                db.update(
                    "INSERT INTO bookings(id,account_id,show_id,label,price) VALUES(?,?,?,?,?)",
                    token,
                    user,
                    c.showId,
                    c.label,
                    s.price);
                issue(token, e);
                notify(
                    token,
                    "CONFIRMED",
                    e.title
                        + " · "
                        + ticketLabel(c)
                        + " confirmed for "
                        + IST.format(e.date)
                        + ".");
              }
              clear(c);
              return new Receipt(token);
            });
    cache.release(lock(c), token.toString());
    return result;
  }

  private void issue(UUID id, Show e) {
    db.update(
        "INSERT INTO tickets(booking_id,starts_at,revision) VALUES (?,?,?)",
        id,
        java.sql.Timestamp.from(e.date),
        e.revision);
  }

  private void revoke(UUID booking) {
    db.update(
        "UPDATE tickets SET revoked_at=clock_timestamp() WHERE booking_id=? AND revoked_at IS NULL",
        booking);
  }

  private void notify(UUID id, String kind, String message) {
    db.update("INSERT INTO outbox(booking_id,kind,message) VALUES (?,?,?)", id, kind, message);
  }

  void cancel(UUID user, UUID id) {
    Choice c = scope.user(user, () -> locate(user, id));
    write(
        c.showId,
        () -> {
          Show e = event(c.showId, false);
          seat(c);
          if (!now().isBefore(e.date)) throw Problem.conflict("Cancellation closed.");
          int changed =
              db.update(
                  """
                  UPDATE bookings SET cancelled_at=clock_timestamp()
                  WHERE id=? AND account_id=? AND cancelled_at IS NULL
                  """,
                  id,
                  user);
          if (changed == 0) throw Problem.conflict("No active booking.");
          revoke(id);
          db.update("UPDATE payments SET status='REFUND_DUE' WHERE id=? AND status='PAID'", id);
          notify(id, "CANCELLED", e.title + " · " + ticketLabel(c) + " cancelled.");
          return true;
        });
  }

  int reschedule(int showId, Change change) {
    if (change.startsAt == null) throw Problem.invalid("Select a date.");
    return write(
        showId,
        () -> {
          Show old = event(showId, true);
          Instant now = now();
          Instant date = change.startsAt.truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
          if (old.revision != change.revision)
            throw Problem.conflict("Date changed. Refresh before editing.");
          if (!old.date.isAfter(now)
              || !date.isAfter(now)
              || date.equals(old.date)
              || date.isAfter(now.plus(Duration.ofDays(3650))))
            throw Problem.invalid(
                "Choose a different future date within ten years for an upcoming event.");
          Catalog.checkTime(db, showId, date);
          Show next = new Show(old.title, old.revision + 1, date);
          db.update(
              "UPDATE shows SET starts_at=?,revision=? WHERE id=?",
              java.sql.Timestamp.from(date),
              next.revision,
              showId);
          // Old Redis keys contain the previous revision and expire on their own.
          db.update(
              "UPDATE seats SET holder=NULL,hold_id=NULL,hold_until=NULL WHERE show_id=? AND holder"
                  + " IS NOT NULL",
              showId);
          var active =
              db.queryForList(
                  "SELECT id FROM bookings WHERE show_id=? AND cancelled_at IS NULL",
                  UUID.class,
                  showId);
          for (UUID id : active) {
            revoke(id);
            issue(id, next);
            notify(
                id,
                "RESCHEDULED",
                old.title
                    + " rescheduled from "
                    + IST.format(old.date)
                    + " to "
                    + IST.format(date)
                    + ". Your replacement ticket is ready in My tickets.");
          }
          return active.size();
        });
  }

  List<Map<String, Object>> history(UUID user) {
    return scope.user(user, () -> findHistory(user));
  }

  private List<Map<String, Object>> findHistory(UUID user) {
    return db.queryForList(
        """
SELECT b.id,CASE WHEN e.layout='Ground' THEN 'GA' ELSE b.label END AS label,b.price,b.cancelled_at,b.show_id,e.layout,e.title,e.venue,e.poster,
       t.ticket_id,t.starts_at,t.revision,(t.starts_at>now()) AS upcoming
FROM bookings b JOIN shows e ON e.id=b.show_id
JOIN LATERAL (SELECT * FROM tickets WHERE booking_id=b.id ORDER BY revision DESC LIMIT 1) t ON true
WHERE b.account_id=? ORDER BY b.booked_at DESC
""",
        user);
  }
}
