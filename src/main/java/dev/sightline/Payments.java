package dev.sightline;

import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.SecretKeySpec;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.*;

@RestController
@RequestMapping("/api")
class Payments {
  private final Accounts auth;
  private final Reservations sales;
  private final JdbcTemplate db;
  private final ObjectMapper json;
  private final Scope scope;
  private final String mode, key, secret, webhook;
  private final byte[] qr;
  private final HttpClient client =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(3))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();

  Payments(
      Accounts auth,
      Reservations sales,
      JdbcTemplate db,
      ObjectMapper json,
      Scope scope,
      @Value("${PAYMENT_MODE:DEMO}") String mode,
      @Value("${RAZORPAY_KEY_ID:}") String key,
      @Value("${RAZORPAY_KEY_SECRET:}") String secret,
      @Value("${RAZORPAY_WEBHOOK_SECRET:}") String webhook,
      @Value("${UPI_QR_FILE:/private/upi.png}") String qrPath) {
    this.auth = auth;
    this.sales = sales;
    this.db = db;
    this.json = json;
    this.scope = scope;
    this.mode = mode;
    this.key = key;
    this.secret = secret;
    this.webhook = webhook;
    if (!Set.of("DEMO", "UPI", "RAZORPAY").contains(mode))
      throw new IllegalStateException("Invalid payment mode");
    if ("RAZORPAY".equals(mode)
        && (!key.matches("rzp_(test|live)_[a-zA-Z0-9]+")
            || secret.isBlank()
            || webhook.length() < 16
            || webhook.equals(secret)))
      throw new IllegalStateException("Configure the gateway and a separate webhook secret");
    qr = mode.equals("UPI") ? readQr(qrPath) : null;
  }

  // The operator supplies an image on the local filesystem. Serve only a fresh QR containing the
  // decoded UPI URI.
  static byte[] readQr(String file) {
    try {
      Path p = Path.of(file);
      if (Files.size(p) > 3000000) throw new IOException();
      java.awt.image.BufferedImage image;
      try (var in = ImageIO.createImageInputStream(p.toFile())) {
        var reader = ImageIO.getImageReaders(in).next();
        try {
          reader.setInput(in, true, true);
          if (!Set.of("png", "jpeg").contains(reader.getFormatName().toLowerCase(Locale.ROOT))
              || reader.getWidth(0) > 4096
              || reader.getHeight(0) > 4096) throw new IOException();
          image = reader.read(0);
        } finally {
          reader.dispose();
        }
      }
      int w = image.getWidth(), h = image.getHeight();
      if (w > 4096 || h > 4096) throw new IOException();
      var source = new RGBLuminanceSource(w, h, image.getRGB(0, 0, w, h, null, 0, w));
      String text =
          new com.google.zxing.qrcode.QRCodeReader()
              .decode(
                  new BinaryBitmap(new HybridBinarizer(source)),
                  Map.of(DecodeHintType.TRY_HARDER, true))
              .getText();
      var uri = URI.create(text);
      if (!"upi".equalsIgnoreCase(uri.getScheme())
          || !"pay".equalsIgnoreCase(uri.getAuthority())
          || uri.getFragment() != null
          || !uri.getPath().isEmpty()) throw new IOException();
      int pa = 0;
      for (String pair : uri.getRawQuery().split("&")) {
        String[] parts = pair.split("=", 2);
        String field = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
        if (field.equalsIgnoreCase("pa")
            && URLDecoder.decode(parts[1], StandardCharsets.UTF_8)
                .matches("[a-zA-Z0-9._-]+@[a-zA-Z0-9.-]+")) pa++;
        if (field.equalsIgnoreCase("am")) throw new IOException();
      }
      if (pa != 1) throw new IOException();
      var matrix =
          new com.google.zxing.qrcode.QRCodeWriter()
              .encode(
                  text,
                  BarcodeFormat.QR_CODE,
                  520,
                  520,
                  Map.of(EncodeHintType.CHARACTER_SET, "UTF-8"));
      var clean =
          new java.awt.image.BufferedImage(520, 520, java.awt.image.BufferedImage.TYPE_BYTE_BINARY);
      for (int y = 0; y < 520; y++)
        for (int x = 0; x < 520; x++) clean.setRGB(x, y, matrix.get(x, y) ? 0 : 0xffffff);
      var out = new ByteArrayOutputStream();
      ImageIO.write(clean, "png", out);
      return out.toByteArray();
    } catch (Exception e) {
      throw new IllegalStateException(
          "Provide a readable, variable-amount UPI QR in the private folder.");
    }
  }

  @GetMapping(value = "/upi.png", produces = "image/png")
  byte[] image(@CookieValue(defaultValue = "") String sightline) {
    auth.require(sightline);
    if (qr == null) throw new Problem(404, "UPI unavailable.");
    return qr;
  }

  private String order(UUID token, int amount) {
    try {
      String payload =
          json.writeValueAsString(
              Map.of(
                  "amount",
                  amount,
                  "currency",
                  "INR",
                  "receipt",
                  token.toString(),
                  "partial_payment",
                  false));
      var request =
          HttpRequest.newBuilder(URI.create("https://api.razorpay.com/v1/orders"))
              .header(
                  "Authorization",
                  "Basic "
                      + Base64.getEncoder()
                          .encodeToString((key + ":" + secret).getBytes(StandardCharsets.UTF_8)))
              .header("Content-Type", "application/json")
              .timeout(Duration.ofSeconds(6))
              .POST(HttpRequest.BodyPublishers.ofString(payload))
              .build();
      var result = client.send(request, HttpResponse.BodyHandlers.ofString());
      if (result.statusCode() / 100 != 2) throw new IOException();
      JsonNode data = json.readTree(result.body());
      if (!data.path("id").asString().matches("order_[a-zA-Z0-9]+")
          || data.path("amount").asInt() != amount
          || !"INR".equals(data.path("currency").asString())) throw new IOException();
      return data.path("id").asString();
    } catch (Exception ex) {
      if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
      throw new Problem(502, "Payment service unavailable. No ticket has been issued.");
    }
  }

  @PostMapping("/checkout/{id}")
  Object checkout(@CookieValue(defaultValue = "") String sightline, @PathVariable UUID id) {
    UUID uid = auth.require(sightline).id();
    if (mode.equals("DEMO")) throw Problem.invalid("Demo checkout only.");
    return scope.user(
        uid,
        () -> {
          var holds =
              db.queryForList(
                  """
SELECT show_id,label,price,hold_until FROM seats WHERE hold_id=? AND holder=? AND hold_until>clock_timestamp() FOR UPDATE
""",
                  id,
                  uid);
          if (holds.isEmpty()) throw Problem.conflict("Hold expired. Choose an available seat.");
          var h = holds.getFirst();
          int amount = (int) h.get("price") * 100;
          var prev = db.queryForList("SELECT order_id,status,method FROM payments WHERE id=?", id);
          String oid = "";
          if (prev.isEmpty()) {
            if (mode.equals("RAZORPAY")) oid = order(id, amount);
            db.update(
                "INSERT INTO"
                    + " payments(id,account_id,show_id,label,amount,expires_at,method,status,order_id)"
                    + " VALUES (?,?,?,?,?,?,?,'PENDING',?)",
                id,
                uid,
                h.get("show_id"),
                h.get("label"),
                amount,
                h.get("hold_until"),
                mode,
                oid.isEmpty() ? null : oid);
          } else {
            if (!mode.equals(prev.getFirst().get("method"))
                || !"PENDING".equals(prev.getFirst().get("status")))
              throw Problem.conflict("View this payment in your account.");
            oid = Objects.toString(prev.getFirst().get("order_id"), "");
          }
          if (!db.queryForObject(
              "SELECT hold_until>clock_timestamp() FROM seats WHERE hold_id=?", Boolean.class, id))
            throw Problem.conflict("Hold expired.");
          return Map.of(
              "key",
              mode.equals("RAZORPAY") ? key : "",
              "order",
              oid,
              "amount",
              amount,
              "method",
              mode);
        });
  }

  record Reference(String utr) {}

  @PostMapping("/payments/{id}/reference")
  void manual(
      @CookieValue(defaultValue = "") String sightline,
      @PathVariable UUID id,
      @RequestBody Reference ref) {
    UUID uid = auth.require(sightline).id();
    if (!mode.equals("UPI") || ref.utr == null || !ref.utr.matches("[0-9]{12}"))
      throw Problem.invalid("Enter your 12-digit bank reference.");
    int n =
        scope.user(
            uid,
            () ->
                db.update(
                    "UPDATE payments SET status='REVIEW',utr=? WHERE id=? AND account_id=? AND"
                        + " method='UPI' AND status='PENDING'",
                    ref.utr,
                    id,
                    uid));
    if (n == 0) throw Problem.conflict("Payment unavailable or already submitted.");
  }

  @GetMapping("/payments")
  Object list(@CookieValue(defaultValue = "") String sightline) {
    UUID u = auth.require(sightline).id();
    return scope.user(
        u,
        () ->
            db.queryForList(
                """
SELECT p.id,p.amount,p.status,p.method,p.label,p.expires_at,p.created_at,s.title FROM payments p JOIN shows s ON p.show_id=s.id
WHERE p.account_id=? ORDER BY p.created_at DESC LIMIT 100
""",
                u));
  }

  @GetMapping("/admin/payments")
  Object review(@CookieValue(defaultValue = "") String sightline) {
    auth.admin(sightline);
    return scope.internal(
        () ->
            db.queryForList(
                """
SELECT p.id,p.amount,p.status,p.method,p.label,p.expires_at,p.utr,p.provider_id,p.created_at,s.title,a.username
FROM payments p JOIN shows s ON s.id=p.show_id JOIN accounts a ON a.id=p.account_id
WHERE p.status IN ('REVIEW','REFUND_DUE') ORDER BY p.created_at
"""));
  }

  @PostMapping("/admin/payments/{id}/{action}")
  void decision(
      @CookieValue(defaultValue = "") String sightline,
      @PathVariable UUID id,
      @PathVariable String action) {
    UUID admin = auth.admin(sightline).id();
    if (mode.equals("DEMO")) throw new Problem(403, "Payment handling is disabled.");
    if (action.equals("approve")) {
      try {
        settle(id, null, admin);
      } catch (org.springframework.dao.DuplicateKeyException e) {
        throw Problem.conflict("This bank reference was already verified.");
      }
      return;
    }
    boolean refund = action.equals("refunded");
    if (!refund && !action.equals("reject")) throw Problem.invalid("Invalid action.");
    int rows =
        scope.internal(
            () ->
                db.update(
                    "UPDATE payments SET reviewer=?,status=? WHERE id=? AND account_id<>? AND"
                        + " status=?",
                    admin,
                    refund ? "REFUNDED" : "REJECTED",
                    id,
                    admin,
                    refund ? "REFUND_DUE" : "REVIEW"));
    if (rows != 1) throw Problem.conflict("Payment no longer eligible.");
  }

  // A verified late payment is recorded for refund. Never revive a released or rescheduled seat.
  void settle(UUID id, String providerId, UUID admin) {
    String expected = admin == null ? "PENDING" : "REVIEW";
    try {
      scope.internal(
          () -> {
            var rows = db.queryForList("SELECT * FROM payments WHERE id=? FOR UPDATE", id);
            if (rows.isEmpty()) throw new Problem(404, "Unknown order.");
            var p = rows.getFirst();
            if (!expected.equals(p.get("status"))) {
              if (admin == null && Objects.equals(providerId, p.get("provider_id"))) return false;
              throw Problem.conflict("Already processed.");
            }
            UUID uid = (UUID) p.get("account_id");
            if (uid.equals(admin) || !(admin == null ? "RAZORPAY" : "UPI").equals(p.get("method")))
              throw new Problem(403, "Payment cannot be self-approved.");
            sales.finish(uid, id, true);
            db.update(
                "UPDATE payments SET status='PAID',provider_id=?,reviewer=? WHERE id=?",
                providerId,
                admin,
                id);
            return true;
          });
    } catch (Problem ex) {
      if (ex.status != 409 && ex.status != 404) throw ex;
      int rows =
          scope.internal(
              () ->
                  db.update(
                      "UPDATE payments SET status='REFUND_DUE',provider_id=?,reviewer=? WHERE id=?"
                          + " AND status=? AND method=? AND account_id IS DISTINCT FROM ?",
                      providerId,
                      admin,
                      id,
                      expected,
                      admin == null ? "RAZORPAY" : "UPI",
                      admin));
      if (rows == 0) throw ex;
    }
  }

  static boolean signed(byte[] payload, String signature, String secret) {
    if (signature == null || !signature.matches("[a-fA-F0-9]{64}") || secret.isBlank())
      return false;
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return MessageDigest.isEqual(mac.doFinal(payload), HexFormat.of().parseHex(signature));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException();
    }
  }

  @PostMapping(value = "/hooks/razorpay", consumes = "application/json")
  void webhook(
      @RequestBody byte[] raw,
      @RequestHeader(name = "X-Razorpay-Signature", required = false) String signature) {
    if (!mode.equals("RAZORPAY") || !signed(raw, signature, webhook))
      throw new Problem(403, "Invalid webhook signature.");
    JsonNode root;
    try {
      root = json.readTree(raw);
    } catch (RuntimeException e) {
      throw Problem.invalid("Invalid event.");
    }
    if (!List.of("payment.captured", "order.paid").contains(root.path("event").asString())) return;
    var p = root.path("payload").path("payment").path("entity");
    String order = p.path("order_id").asString(), provider = p.path("id").asString();
    if (!p.path("captured").asBoolean()
        || !"captured".equals(p.path("status").asString())
        || !"INR".equals(p.path("currency").asString())
        || !provider.matches("pay_[a-zA-Z0-9]+")
        || !p.path("amount").isIntegralNumber()) throw Problem.invalid("Invalid payment.");
    var ids =
        scope.internal(
            () ->
                db.queryForList(
                    "SELECT id FROM payments WHERE order_id=? AND amount=? AND method='RAZORPAY'",
                    UUID.class,
                    order,
                    p.path("amount").asLong()));
    if (ids.isEmpty()) throw Problem.invalid("Payment does not match an order.");
    settle(ids.getFirst(), provider, null);
  }
}
