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

  Catalog(Accounts accounts, JdbcTemplate db, Scope scope) {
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
      String poster) {}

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
    if (!Set.of("Movies", "Music", "Theatre", "Workshops", "Food", "Comedy").contains(cat))
      throw Problem.invalid("Invalid category.");
    if (!Set.of(
            "afterglow",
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
    return scope.internal(
        () -> {
          int id =
              db.queryForObject(
                  """
INSERT INTO shows(id,title,venue,kind,starts_at,category,description,language,minutes,poster,age,base_price)
VALUES(nextval('show_ids'),?,?,?,?,?,?,?,?,?,?,?) RETURNING id
""",
                  Integer.class,
                  field(e.title, 80),
                  field(e.venue, 90) + ", " + city,
                  cat.equals("Movies") ? "Cinema" : "Live",
                  java.sql.Timestamp.from(e.startsAt),
                  cat,
                  field(e.description, 1800),
                  field(e.language, 60),
                  e.minutes,
                  art,
                  field(e.age, 30),
                  e.price);
          db.update(
              """
              INSERT INTO seats(show_id,label,price)
              SELECT ?,chr(65+r)||n,?+CASE WHEN r<2 THEN 800 WHEN r<5 THEN 300 ELSE 0 END
              FROM generate_series(0,7) r CROSS JOIN generate_series(1,12) n
              """,
              id,
              e.price);
          return Map.of("id", id);
        });
  }

  @GetMapping("/admin/stats")
  Object stats(@CookieValue(defaultValue = "") String sightline) {
    accounts.admin(sightline);
    return scope.internal(
        () ->
            db.queryForList(
                """
                SELECT s.id,count(b.id) AS sold,coalesce(sum(b.price),0) AS face_value
                FROM shows s LEFT JOIN bookings b ON s.id=b.show_id AND b.cancelled_at IS NULL
                WHERE starts_at>now() GROUP BY s.id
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
