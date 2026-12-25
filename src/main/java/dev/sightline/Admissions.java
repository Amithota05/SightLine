package dev.sightline;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class Admissions {
  final JdbcTemplate db;
  final Scope scope;
  final Accounts accounts;
  final JavaMailSender mail;
  final String from;
  final Cache cache;
  final java.util.concurrent.Semaphore slots = new java.util.concurrent.Semaphore(4);
  static final DateTimeFormatter IST =
      DateTimeFormatter.ofPattern("EEE, dd MMM yyyy • h:mm a 'IST'", Locale.ENGLISH)
          .withZone(ZoneId.of("Asia/Kolkata"));

  Admissions(
      JdbcTemplate db,
      Scope scope,
      Accounts accounts,
      JavaMailSender mail,
      Cache cache,
      @Value("${MAIL_FROM:access@sightline.local}") String from) {
    this.db = db;
    this.scope = scope;
    this.accounts = accounts;
    this.mail = mail;
    this.from = from;
    this.cache = cache;
  }

  @GetMapping("/admin/ongoing")
  Object ongoing(@CookieValue(defaultValue = "") String sightline) {
    accounts.admin(sightline);
    return db.queryForList(
        """
        SELECT id,title,venue,starts_at FROM shows WHERE NOT archived AND starts_at<=now()
        AND starts_at + minutes*interval '1 minute'>now() ORDER BY starts_at
        """);
  }

  record Scan(int showId, UUID ticketId) {}

  @PostMapping("/admin/scan")
  Object scan(@CookieValue(defaultValue = "") String sightline, @RequestBody Scan request) {
    UUID operator = accounts.admin(sightline).id();
    cache.limit("gate:" + operator, 120);
    return admit(operator, request);
  }

  Object admit(UUID operator, Scan request) {
    return scope.internal(
        () -> {
          // Serialize against cancellation, rescheduling and other gate readers.
          var shows =
              db.queryForList(
                  """
                  SELECT title FROM shows WHERE id=? AND NOT archived AND
                    starts_at + minutes*interval '1 minute'>clock_timestamp() FOR SHARE
                  """,
                  String.class,
                  request.showId);
          if (shows.isEmpty()) throw Problem.conflict("Show unavailable or finished.");
          var result =
              db.queryForList(
                  """
UPDATE tickets t SET scanned_at=clock_timestamp(),scanned_by=?
FROM bookings b JOIN shows e ON e.id=b.show_id
WHERE t.booking_id=b.id AND t.ticket_id=? AND b.show_id=? AND t.revoked_at IS NULL
  AND b.cancelled_at IS NULL AND t.scanned_at IS NULL AND t.revision=e.revision
RETURNING CASE WHEN e.layout='Ground' THEN 'General admission' ELSE b.label END AS place
""",
                  String.class,
                  operator,
                  request.ticketId,
                  request.showId);
          if (result.isEmpty())
            throw Problem.conflict(
                "Entry denied. Wrong show, invalid, revoked or already checked in.");
          return Map.of("title", shows.getFirst(), "place", result.getFirst());
        });
  }

  record Pass(
      UUID id,
      String email,
      String title,
      String venue,
      String place,
      String date,
      int price,
      int revision) {}

  private Pass pass(UUID ticket, UUID owner) {
    var list =
        db.query(
            """
SELECT a.email,e.title,e.venue,CASE WHEN e.layout='Ground' THEN 'General admission' ELSE 'Seat '||b.label END,
  t.starts_at,b.price,t.revision FROM tickets t JOIN bookings b ON b.id=t.booking_id
  JOIN accounts a ON b.account_id=a.id JOIN shows e ON e.id=b.show_id
WHERE t.ticket_id=? AND t.revoked_at IS NULL AND b.cancelled_at IS NULL AND (?::uuid IS NULL OR b.account_id=?)
""",
            (r, n) ->
                new Pass(
                    ticket,
                    r.getString(1),
                    r.getString(2),
                    r.getString(3),
                    r.getString(4),
                    IST.format(r.getTimestamp(5).toInstant()),
                    r.getInt(6),
                    r.getInt(7)),
            ticket,
            owner,
            owner);
    if (list.isEmpty()) throw new Problem(404, "Ticket unavailable.");
    return list.getFirst();
  }

  @GetMapping(value = "/tickets/{booking}/pass", produces = "image/png")
  byte[] image(@CookieValue(defaultValue = "") String sightline, @PathVariable UUID booking) {
    UUID owner = accounts.require(sightline).id();
    Pass ticket =
        scope.user(
            owner,
            () -> {
              var ids =
                  db.queryForList(
                      "SELECT ticket_id FROM tickets WHERE booking_id=? AND revoked_at IS NULL",
                      UUID.class,
                      booking);
              if (ids.isEmpty()) throw new Problem(404, "Ticket unavailable.");
              return pass(ids.getFirst(), owner);
            });
    return render(ticket);
  }

  static byte[] render(Pass t) {
    try {
      var matrix = new QRCodeWriter().encode("SL1:" + t.id, BarcodeFormat.QR_CODE, 400, 400);
      var image = new BufferedImage(1080, 520, BufferedImage.TYPE_INT_RGB);
      var g = image.createGraphics();
      try {
        g.setRenderingHint(
            RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(30, 24, 55));
        g.fillRect(0, 0, 1080, 520);
        g.setColor(new Color(250, 109, 92));
        g.fillRoundRect(36, 33, 36, 36, 12, 12);
        g.setColor(Color.WHITE);
        g.setFont(new Font("SansSerif", Font.BOLD, 30));
        g.drawString("Sightline", 88, 62);
        g.setFont(new Font("SansSerif", Font.BOLD, 38));
        int y = 136;
        for (String line : new String[] {t.title, t.date, t.venue}) {
          int width = g.getFontMetrics().stringWidth(line);
          var transform = g.getTransform();
          g.translate(36, y);
          g.scale(Math.min(1, 570.0 / Math.max(1, width)), 1);
          g.drawString(line, 0, 0);
          g.setTransform(transform);
          y += 63;
          g.setFont(new Font("SansSerif", Font.PLAIN, 28));
        }
        g.setColor(new Color(148, 255, 217));
        g.setFont(new Font("SansSerif", Font.BOLD, 34));
        g.drawString(t.place + "   /   INR " + t.price, 36, 350);
        g.setColor(Color.WHITE);
        g.setFont(new Font("Monospaced", Font.PLAIN, 20));
        g.drawString("ADMIT ONE   /   VERSION " + t.revision, 36, 426);
        g.drawString(t.id.toString(), 36, 470);
        for (int j = 0; j < 400; j++)
          for (int i = 0; i < 400; i++)
            image.setRGB(640 + i, 60 + j, matrix.get(i, j) ? 0 : 0xffffff);
      } finally {
        g.dispose();
      }
      var buffer = new ByteArrayOutputStream();
      ImageIO.write(image, "png", buffer);
      return buffer.toByteArray();
    } catch (Exception ex) {
      throw new Problem(503, "Ticket rendering unavailable.");
    }
  }

  // A short claim transaction keeps SMTP outside the booking transaction.
  @Scheduled(fixedDelayString = "${TICKET_POLL_MS:1000}")
  void deliver() {
    if (slots.availablePermits() == 0) return;
    var ids =
        scope.internal(
            () ->
                db.queryForList(
                    """
UPDATE tickets SET mail_due=now()+interval '2 minutes',attempts=attempts+1
WHERE ticket_id IN (SELECT ticket_id FROM tickets WHERE mail_due<=now() AND emailed_at IS NULL
  AND revoked_at IS NULL AND attempts<6 AND starts_at>now() ORDER BY mail_due LIMIT ? FOR UPDATE SKIP LOCKED)
RETURNING ticket_id
""",
                    UUID.class,
                    slots.availablePermits()));
    for (var id : ids) {
      slots.acquireUninterruptibly();
      Thread.startVirtualThread(
          () -> {
            try {
              send(id);
            } finally {
              slots.release();
            }
          });
    }
  }

  void send(UUID id) {
    try {
      var t = scope.internal(() -> pass(id, null));
      var message = mail.createMimeMessage();
      var helper = new MimeMessageHelper(message, true, "UTF-8");
      helper.setFrom(from);
      helper.setTo(t.email);
      helper.setSubject("Sightline · Your ticket for " + t.title);
      helper.setText(
          "Your booking is confirmed. Show the attached QR ticket at entry. Keep it private.\n\n"
              + t.title
              + "\n"
              + t.date
              + "\n"
              + t.venue
              + "\n"
              + t.place
              + "\nINR "
              + t.price
              + "\nTicket version "
              + t.revision
              + ". Only the most recent active ticket is valid.");
      helper.addAttachment("Sightline-ticket.png", new ByteArrayResource(render(t)), "image/png");
      mail.send(message);
      scope.internal(
          () ->
              db.update("UPDATE tickets SET emailed_at=now(),mail_due=NULL WHERE ticket_id=?", id));
    } catch (Exception ex) {
      org.slf4j.LoggerFactory.getLogger(Admissions.class).warn("Ticket delivery deferred");
    }
  }
}
