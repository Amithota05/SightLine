package dev.sightline;

import java.awt.image.BufferedImage;
import java.io.*;
import java.time.*;
import java.util.*;
import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api")
class Catalog {
  final Accounts accounts;
  final JdbcTemplate db;
  final Scope scope;
  final Cache cache;

  Catalog(Accounts accounts, JdbcTemplate db, Scope scope, Cache cache) {
    this.cache = cache;
    this.accounts = accounts;
    this.db = db;
    this.scope = scope;
  }

  record Event(
      String title,
      String category,
      String description,
      String venue,
      String city,
      String language,
      String age,
      int minutes,
      int price,
      Instant startsAt,
      String poster,
      String layout,
      int capacity,
      List<Instant> extra) {}

  private String field(String s, int length) {
    String v = Accounts.clean(s, length);
    if (v.isBlank()) throw Problem.invalid("Complete all event fields.");
    return v;
  }

  @PostMapping("/admin/events")
  Object add(@CookieValue(defaultValue = "") String sightline, @RequestBody Event e) {
    accounts.admin(sightline);
    if (e.startsAt == null
        || e.startsAt.isBefore(Instant.now().plusSeconds(300))
        || e.startsAt.isAfter(Instant.now().plus(Duration.ofDays(3650)))
        || e.price < 1
        || e.price > 99000
        || e.minutes < 10
        || e.minutes > 720)
      throw Problem.invalid("Check the price, duration and future start time.");
    String cat = field(e.category, 24), art = field(e.poster, 40);
    if (!Set.of("Movies", "Music", "Theatre", "Workshops", "Food", "Sports", "Comedy")
        .contains(cat)) throw Problem.invalid("Invalid category.");
    if (!Set.of(
            "afterglow",
            "football",
            "cricket",
            "stage",
            "comic",
            "road",
            "clay",
            "mix",
            "table",
            "lunar",
            "studio",
            "bloom",
            "laugh",
            "art",
            "ocean")
        .contains(art)) {
      if (!art.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
          || !db.queryForObject(
              "SELECT EXISTS(SELECT FROM artwork WHERE id=?)", Boolean.class, UUID.fromString(art)))
        throw Problem.invalid("Choose a poster.");
    }
    String city = field(e.city, 50);
    if (city.contains(",")) throw Problem.invalid("Use a single city.");
    String layout = field(e.layout, 12);
    if (!Set.of("Ground", "Hall", "Stadium", "Cinema").contains(layout)
        || cat.equals("Movies") != layout.equals("Cinema")
        || (cat.equals("Sports") && !layout.equals("Stadium")))
      throw Problem.invalid("Choose Cinema for movies or Stadium for sports.");
    boolean ground = layout.equals("Ground");
    if (e.capacity < 1 || e.capacity > (ground ? 999 : 312))
      throw Problem.invalid("Use 1–312 numbered seats or 1–999 general passes.");
    var times = new ArrayList<Instant>();
    times.add(e.startsAt);
    if (e.extra != null) times.addAll(e.extra);
    if (times.size() > 8) throw Problem.invalid("Use at most eight showtimes.");
    return scope.internal(
        () -> {
          int first = 0;
          for (var time : times) {
            if (time == null
                || time.isBefore(Instant.now().plusSeconds(300))
                || time.isAfter(Instant.now().plus(Duration.ofDays(3650))))
              throw Problem.invalid("Choose a future showtime.");
            int id =
                db.queryForObject(
                    """
INSERT INTO shows(id,title,venue,kind,starts_at,category,description,language,minutes,poster,age,base_price,layout,capacity)
VALUES(nextval('show_ids'),?,?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id
""",
                    Integer.class,
                    field(e.title, 80),
                    field(e.venue, 90) + ", " + city,
                    cat.equals("Movies") ? "Cinema" : "Live",
                    java.sql.Timestamp.from(time),
                    cat,
                    field(e.description, 1800),
                    field(e.language, 60),
                    e.minutes,
                    art,
                    field(e.age, 30),
                    e.price,
                    layout,
                    e.capacity);
            if (first == 0) first = id;
            checkTime(db, id, time);
            db.update(
                """
                INSERT INTO seats(show_id,label,price)
                SELECT ?,CASE WHEN ? THEN 'G'||i ELSE chr(65+(i-1)/12)||((i-1)%12+1) END,
                 ?+CASE WHEN ? THEN 0 WHEN i<=24 THEN 800 WHEN i<=60 THEN 300 ELSE 0 END
                FROM generate_series(1,?)i
                """,
                id, ground, e.price, ground || e.capacity <= 60, e.capacity);
          }
          return Map.of("id", first, "count", times.size());
        });
  }

  static void checkTime(JdbcTemplate db, int id, Instant start) {
    String venue = db.queryForObject("SELECT lower(venue) FROM shows WHERE id=?", String.class, id);
    db.queryForList("SELECT pg_advisory_xact_lock(hashtext(?))", venue);
    var t = java.sql.Timestamp.from(start);
    if (db.queryForObject(
        """
        SELECT EXISTS(SELECT FROM shows s JOIN shows target ON target.id=?
        WHERE s.id<>target.id AND NOT s.archived AND lower(s.venue)=? AND target.kind='Cinema'
        AND s.starts_at < ?::timestamptz + target.minutes * interval '1 minute'
        AND s.starts_at + s.minutes * interval '1 minute' > ?::timestamptz)
        """,
        Boolean.class,
        id,
        venue,
        t,
        t))
      throw Problem.conflict(
          "These showtimes overlap. Include the screen number in the venue for a different"
              + " screen.");
  }

  record Edit(String title, String description, String language, String age, int edition) {}

  @PostMapping("/admin/events/{id}/edit")
  void edit(
      @CookieValue(defaultValue = "") String sightline,
      @PathVariable int id,
      @RequestBody Edit changes) {
    accounts.admin(sightline);
    if (db.update(
            """
            UPDATE shows SET title=?,description=?,language=?,age=?,edition=edition+1
            WHERE id=? AND edition=? AND NOT archived AND starts_at>now()
            """,
            field(changes.title, 80),
            field(changes.description, 1800),
            field(changes.language, 60),
            field(changes.age, 30),
            id,
            changes.edition)
        != 1) throw Problem.conflict("Event changed or unavailable. Refresh before editing.");
  }

  @DeleteMapping("/admin/events/{id}")
  void delete(
      @CookieValue(defaultValue = "") String sightline,
      @PathVariable int id,
      @RequestParam int edition,
      @RequestParam int revision) {
    accounts.admin(sightline);
    scope.internal(
        () -> {
          if (db.queryForList(
                  "SELECT id FROM shows WHERE id=? AND edition=? AND revision=? AND NOT archived"
                      + " AND starts_at>now() FOR UPDATE",
                  id,
                  edition,
                  revision)
              .isEmpty()) throw Problem.conflict("Event changed. Refresh first.");
          if (db.queryForObject(
              """
SELECT EXISTS(SELECT FROM bookings WHERE show_id=? AND cancelled_at IS NULL)
OR EXISTS(SELECT FROM seats WHERE show_id=? AND hold_until>clock_timestamp())
OR EXISTS(SELECT FROM payments WHERE show_id=? AND status IN ('PENDING','REVIEW','REFUND_DUE'))
""",
              Boolean.class,
              id,
              id,
              id))
            throw Problem.conflict(
                "This event still has active tickets, holds or unresolved payments.");
          db.update("DELETE FROM saved WHERE show_id=?", id);
          return db.update("UPDATE shows SET archived=true WHERE id=?", id);
        });
    cache.forget("map:" + id);
  }

  record Price(int price, int edition) {}

  @PostMapping("/admin/events/{id}/price")
  void price(
      @CookieValue(defaultValue = "") String sightline,
      @PathVariable int id,
      @RequestBody Price input) {
    accounts.admin(sightline);
    if (input.price < 1 || input.price > 99000)
      throw Problem.invalid("Use a base price from 1 to 99000.");
    scope.internal(
        () -> {
          var event =
              db.queryForList(
                  "SELECT base_price FROM shows WHERE id=? AND edition=? AND NOT archived AND"
                      + " starts_at>now() FOR UPDATE",
                  Integer.class,
                  id,
                  input.edition);
          if (event.isEmpty()) throw Problem.conflict("Refresh the event first.");
          if (db.queryForObject(
              "SELECT EXISTS(SELECT FROM seats WHERE show_id=? AND hold_until>clock_timestamp())",
              Boolean.class,
              id)) throw Problem.conflict("Wait for active holds to finish before repricing.");
          db.update(
              "UPDATE seats SET price=price+? WHERE show_id=?", input.price - event.getFirst(), id);
          return db.update(
              "UPDATE shows SET base_price=?,edition=edition+1 WHERE id=?", input.price, id);
        });
    cache.forget("map:" + id);
  }

  @GetMapping("/admin/stats")
  Object stats(@CookieValue(defaultValue = "") String sightline) {
    accounts.admin(sightline);
    return scope.internal(
        () ->
            db.queryForList(
                """
SELECT s.id,count(b.id) FILTER (WHERE b.cancelled_at IS NULL) AS sold,
count(b.cancelled_at) AS cancelled,coalesce(sum(b.price) FILTER (WHERE b.cancelled_at IS NULL),0) AS face_value,
(SELECT count(*) FROM seats WHERE show_id=s.id AND hold_until>now()) AS held
FROM shows s LEFT JOIN bookings b ON s.id=b.show_id
WHERE NOT s.archived AND starts_at>now() GROUP BY s.id
"""));
  }

  @PostMapping(value = "/admin/posters", consumes = "multipart/form-data")
  Object upload(@CookieValue(defaultValue = "") String sightline, @RequestParam MultipartFile file)
      throws IOException {
    var user = accounts.admin(sightline);
    accounts.rateUpload(user.id());
    if (!Objects.toString(file.getOriginalFilename(), "")
            .toLowerCase(Locale.ROOT)
            .matches("[^/\\\\]+[.](png|jpe?g)")
        || file.isEmpty()
        || file.getSize() > 3000000) throw Problem.invalid("Choose a PNG or JPEG under 3 MB.");
    byte[] bytes;
    try (var in = new MemoryCacheImageInputStream(file.getInputStream());
        var out = new ByteArrayOutputStream()) {
      var readers = ImageIO.getImageReaders(in);
      if (!readers.hasNext()) throw Problem.invalid("Unreadable image.");
      ImageReader r = readers.next();
      try {
        String format = r.getFormatName().toLowerCase(Locale.ROOT);
        if (!List.of("png", "jpeg").contains(format)
            || !("image/" + format).equals(file.getContentType()))
          throw Problem.invalid("Use PNG or JPEG.");
        r.setInput(in, true, true);
        int w = r.getWidth(0), h = r.getHeight(0);
        if (w < 240 || h < 180 || w > 4096 || h > 4096 || (long) w * h > 9000000)
          throw Problem.invalid(
              "Use a poster from 240 × 180 up to 9 megapixels, max 4096 per side.");
        double scale = Math.min(1, 1600.0 / Math.max(w, h));
        BufferedImage rgb =
            new BufferedImage((int) (w * scale), (int) (h * scale), BufferedImage.TYPE_INT_RGB);
        var g = rgb.createGraphics();
        try {
          g.drawImage(r.read(0), 0, 0, rgb.getWidth(), rgb.getHeight(), null);
        } finally {
          g.dispose();
        }
        ImageIO.write(rgb, "jpeg", out);
        bytes = out.toByteArray();
      } finally {
        r.dispose();
      }
    } catch (IOException | IllegalArgumentException ex) {
      throw Problem.invalid("Invalid image.");
    }
    UUID id = UUID.randomUUID();
    db.update("INSERT INTO artwork VALUES(?,?)", id, bytes);
    return Map.of("poster", id);
  }

  @GetMapping(value = "/posters/{id}", produces = "image/jpeg")
  byte[] image(@PathVariable UUID id) {
    var images = db.queryForList("SELECT bytes FROM artwork WHERE id=?", byte[].class, id);
    if (images.isEmpty()) throw new Problem(404, "Poster unavailable.");
    return images.getFirst();
  }
}
