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
      JsonNode data =
          provider(
              "orders",
              Map.of(
                  "amount",
                  amount,
                  "currency",
                  "INR",
                  "receipt",
                  token.toString(),
                  "partial_payment",
                  false));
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
    UUID uid = auth.buyer(sightline);
    if (mode.equals("DEMO")) throw Problem.invalid("Demo checkout only.");
    return scope.user(
        uid,
        () -> {
          var items = Reservations.items(db, uid, id);
          if (mode.equals("UPI") && items.size() > 1)
            throw Problem.invalid("Manual UPI supports single tickets only.");
          var holds =
              db.queryForList(
                  """
SELECT show_id,label,price,hold_until FROM seats WHERE holder=? AND hold_until>clock_timestamp()
AND (hold_id=? OR hold_id IN(SELECT token FROM order_items WHERE root=?)) ORDER BY label FOR UPDATE
""",
                  uid,
                  id,
                  id);
          if (holds.size() != items.size()) throw Problem.conflict("Your hold expired.");
          var h = holds.getFirst();
          int amount = holds.stream().mapToInt(x -> (int) x.get("price")).sum() * 100;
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
                "Ground"
                        .equals(
                            db.queryForObject(
                                "SELECT layout FROM shows WHERE id=?",
                                String.class,
                                h.get("show_id")))
                    ? holds.size() + " × General admission"
                    : String.join(
                        ", ", holds.stream().map(x -> x.get("label").toString()).toList()),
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
    UUID uid = auth.buyer(sightline);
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
SELECT p.id,p.amount,p.status,p.method,p.label,p.expires_at,p.created_at,s.title,
 (SELECT string_agg((r.amount/100)::text||' INR '||r.state,', ') FROM refunds r WHERE r.payment_id=p.id) AS refund FROM payments p JOIN shows s ON p.show_id=s.id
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
SELECT p.id,coalesce(r.amount,p.amount) AS amount,p.status,p.method,p.label,p.expires_at,p.utr,p.provider_id,p.created_at,s.title,a.username,r.id AS refund_id,r.state
FROM payments p JOIN shows s ON s.id=p.show_id JOIN accounts a ON a.id=p.account_id
LEFT JOIN refunds r ON r.payment_id=p.id AND r.state<>'PROCESSED'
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
    if (!mode.equals("UPI")) throw Problem.invalid("Use gateway refunds.");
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
                    "UPDATE payments SET reviewer=?,status=? WHERE id=? AND method='UPI' AND"
                        + " account_id<>? AND status=?",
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
            sales.finishGroup(uid, id, true);
            db.update(
                "UPDATE payments SET status='PAID',provider_id=?,reviewer=? WHERE id=?",
                providerId,
                admin,
                id);
            return true;
          });
    } catch (Problem ex) {
      if (ex.status != 409 && ex.status != 404) throw ex;
      scope.internal(
          () -> {
            int changed =
                db.update(
                    """
                    UPDATE payments SET status='REFUND_DUE',provider_id=?,reviewer=? WHERE id=?
                    AND status=? AND method=? AND account_id IS DISTINCT FROM ?
                    """,
                    providerId,
                    admin,
                    id,
                    expected,
                    admin == null ? "RAZORPAY" : "UPI",
                    admin);
            if (changed == 0) throw ex;
            if (admin == null)
              db.update(
                  "INSERT INTO refunds(id,payment_id,amount) SELECT id,id,amount FROM payments"
                      + " WHERE id=?",
                  id);
            return true;
          });
    }
  }

  record Verification(String payment, String signature) {}

  @PostMapping("/checkout/{id}/verify")
  void verifyCheckout(
      @CookieValue(defaultValue = "") String sightline,
      @PathVariable UUID id,
      @RequestBody Verification data) {
    UUID user = auth.buyer(sightline);
    if (!mode.equals("RAZORPAY")) throw Problem.invalid("Razorpay disabled.");
    var orders =
        scope.user(
            user,
            () ->
                db.queryForList(
                    "SELECT order_id FROM payments WHERE id=? AND account_id=? AND"
                        + " method='RAZORPAY'",
                    String.class,
                    id,
                    user));
    if (orders.isEmpty()
        || data.payment == null
        || !data.payment.matches("pay_[a-zA-Z0-9]+")
        || !signed(
            (orders.getFirst() + "|" + data.payment).getBytes(StandardCharsets.UTF_8),
            data.signature,
            secret)) throw new Problem(403, "Invalid checkout proof.");
    var dataFromProvider = provider("payments/" + data.payment, null);
    if (!data.payment.equals(dataFromProvider.path("id").asString())
        || !orders.getFirst().equals(dataFromProvider.path("order_id").asString()))
      throw Problem.conflict("Payment verification pending.");
    if (dataFromProvider.path("captured").asBoolean()) capture(dataFromProvider);
  }

  JsonNode provider(String path, Object body) {
    try {
      var request =
          HttpRequest.newBuilder(URI.create("https://api.razorpay.com/v1/" + path))
              .header(
                  "Authorization",
                  "Basic "
                      + Base64.getEncoder()
                          .encodeToString((key + ":" + secret).getBytes(StandardCharsets.UTF_8)))
              .header("Content-Type", "application/json")
              .timeout(Duration.ofSeconds(7));
      if (body != null)
        request.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
      var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() / 100 != 2) throw new IOException();
      return json.readTree(response.body());
    } catch (Exception ex) {
      if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
      throw new Problem(502, "Gateway response unavailable. Check status before retrying.");
    }
  }

  @PostMapping("/admin/refunds/{id}")
  void refund(@CookieValue(defaultValue = "") String sightline, @PathVariable UUID id) {
    auth.admin(sightline);
    submit(id);
  }

  // Claim once before the network call. Never retry a transfer with an ambiguous outcome.
  void submit(UUID id) {
    if (!mode.equals("RAZORPAY")) throw Problem.invalid("Gateway disabled.");
    var rows =
        scope.internal(
            () ->
                db.queryForList(
                    """
                    UPDATE refunds r SET state='SUBMITTING', updated_at=now()
                    FROM payments p WHERE r.id=? AND r.state='DUE' AND r.payment_id=p.id
                    AND p.method='RAZORPAY' AND p.provider_id IS NOT NULL
                    RETURNING p.provider_id,r.amount
                    """,
                    id));
    if (rows.isEmpty()) throw Problem.conflict("Refund already submitted or unavailable.");
    var row = rows.getFirst();
    try {
      String providerId = (String) row.get("provider_id");
      if (!providerId.matches("pay_[A-Za-z0-9]+")) throw Problem.invalid("Invalid payment.");
      var response =
          provider(
              "payments/" + providerId + "/refund",
              Map.of(
                  "amount",
                  row.get("amount"),
                  "receipt",
                  id.toString(),
                  "notes",
                  Map.of("request_id", id.toString())));
      recordRefund(response, id);
    } catch (RuntimeException ex) {
      scope.internal(
          () ->
              db.update(
                  "UPDATE refunds SET state='RECONCILE',updated_at=now() WHERE id=? AND"
                      + " state='SUBMITTING'",
                  id));
      throw ex;
    }
  }

  void recordRefund(JsonNode node, UUID expected) {
    String rid = node.path("id").asString(""), payment = node.path("payment_id").asString("");
    String reference = node.path("receipt").asString("");
    if (reference.isEmpty()) reference = node.path("notes").path("request_id").asString("");
    if (!rid.matches("rfnd_[a-zA-Z0-9]+")
        || !payment.matches("pay_[a-zA-Z0-9]+")
        || !"INR".equals(node.path("currency").asString(""))
        || !node.path("amount").isIntegralNumber())
      throw Problem.invalid("Invalid refund details.");
    if (expected != null && !reference.isEmpty() && !expected.toString().equals(reference))
      throw Problem.invalid("Refund reference mismatch.");
    String keyId = expected == null ? reference : expected.toString();
    String state =
        switch (node.path("status").asString("")) {
          case "processed" -> "PROCESSED";
          case "failed" -> "FAILED";
          case "pending", "created" -> "PENDING";
          default -> throw Problem.invalid("Unknown refund state.");
        };
    scope.internal(
        () -> {
          var rows =
              db.queryForList(
                  "SELECT id,amount FROM payments WHERE provider_id=? AND method='RAZORPAY' FOR"
                      + " UPDATE",
                  payment);
          if (rows.isEmpty()) throw Problem.invalid("Unknown payment.");
          UUID pid = (UUID) rows.getFirst().get("id");
          var matched =
              db.queryForList(
                  """
UPDATE refunds SET receipt=?, state=CASE WHEN state='PROCESSED' OR state='FAILED' AND ?='PENDING' THEN state ELSE ? END,updated_at=now()
WHERE payment_id=? AND amount=? AND (receipt=? OR (receipt IS NULL AND id::text=?))
AND state<>'DUE' RETURNING id
""",
                  UUID.class,
                  rid,
                  state,
                  state,
                  pid,
                  node.path("amount").asLong(),
                  rid,
                  keyId);
          if (matched.size() != 1 || expected != null && !expected.equals(matched.getFirst()))
            throw Problem.invalid("Refund mismatch.");
          db.update(
              """
UPDATE payments SET status=CASE WHEN amount=(SELECT sum(amount) FROM refunds WHERE payment_id=? AND state='PROCESSED') THEN 'REFUNDED'
WHEN EXISTS(SELECT FROM refunds WHERE payment_id=? AND state<>'PROCESSED') THEN 'REFUND_DUE' ELSE 'PAID' END WHERE id=?
""",
              pid,
              pid,
              pid);
          return true;
        });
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
    if (root == null || !root.isObject()) throw Problem.invalid("Invalid event.");
    if (root.path("event").asString("").startsWith("refund.")) {
      recordRefund(root.path("payload").path("refund").path("entity"), null);
      return;
    }
    if (!List.of("payment.captured", "order.paid").contains(root.path("event").asString("")))
      return;
    capture(root.path("payload").path("payment").path("entity"));
  }

  void capture(JsonNode p) {
    String order = p.path("order_id").asString(""), provider = p.path("id").asString("");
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
