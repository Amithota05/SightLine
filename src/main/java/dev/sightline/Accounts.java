package dev.sightline;

import dev.sightline.EmailCodes.Purpose;
import jakarta.servlet.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class Accounts {
  private final JdbcTemplate db;
  private final Cache cache;
  private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(12);
  private final SecureRandom random = new SecureRandom();
  private final String dummy = passwords.encode(UUID.randomUUID().toString());

  @Value("${app.secure-cookie}")
  boolean secure;

  final Factors factors;
  final EmailCodes codes;
  final org.springframework.transaction.support.TransactionTemplate tx;

  Accounts(
      JdbcTemplate db,
      Cache cache,
      Factors factors,
      EmailCodes codes,
      org.springframework.transaction.support.TransactionTemplate tx) {
    this.db = db;
    this.cache = cache;
    this.factors = factors;
    this.codes = codes;
    this.tx = tx;
  }

  record Credentials(
      String username,
      String email,
      String password,
      String confirm,
      String otp,
      String emailCode) {}

  record Check(String field, String value) {}

  record User(
      UUID id,
      String username,
      String role,
      String email,
      String displayName,
      String city,
      boolean mfa) {}

  record Profile(String name, String city) {}

  record Change(
      String current,
      String password,
      String confirm,
      String otp,
      String email,
      String emailCode) {}

  record Login(User user, String hash, String secret, long last) {}

  private User user(java.sql.ResultSet r) throws java.sql.SQLException {
    return new User(
        r.getObject("id", UUID.class),
        r.getString("username"),
        r.getString("role"),
        r.getString("email"),
        r.getString("display_name"),
        r.getString("city"),
        r.getString("mfa_secret") != null);
  }

  private User get(UUID id) {
    return db.queryForObject("SELECT * FROM accounts WHERE id=?", (r, n) -> user(r), id);
  }

  @org.springframework.context.annotation.Bean
  org.springframework.boot.ApplicationRunner adminSetup(
      @Value("${ADMIN_EMAIL:}") String email,
      @Value("${ADMIN_PASSWORD:}") String password,
      @Value("${ADMIN_TOTP:}") String secret) {
    return args -> {
      if (Boolean.TRUE.equals(
          db.queryForObject(
              "SELECT rolsuper OR rolbypassrls FROM pg_roles WHERE rolname=current_user",
              Boolean.class)))
        throw new IllegalStateException(
            "Configure an application role without RLS bypass privileges.");
      if (email.isBlank() && password.isBlank() && secret.isBlank()) return;
      String address = validate("email", email);
      if (!secret.matches("[A-Z2-7]{32}"))
        throw new IllegalStateException("Provide a private 32-character Base32 ADMIN_TOTP.");
      validatePassword(password, password);
      UUID id = UUID.randomUUID();
      if (db.queryForObject(
          "SELECT EXISTS(SELECT FROM accounts WHERE role='ADMIN' AND email=?)",
          Boolean.class,
          address)) return;
      if (db.queryForObject(
          "SELECT EXISTS(SELECT FROM accounts WHERE email=?)", Boolean.class, address))
        throw new IllegalStateException("Admin address already belongs to a customer.");
      db.update(
          "INSERT INTO accounts(id,username,email,password_hash,role,mfa_secret) VALUES"
              + " (?,?,?,?,'ADMIN',?)",
          id,
          "host_" + id.toString().substring(0, 8),
          address,
          passwords.encode(password),
          factors.seal(id, secret));
    };
  }

  static String normalize(String text) {
    return Objects.toString(text, "").strip().toLowerCase(Locale.ROOT);
  }

  static String digest(String text) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  static String validate(String field, String input) {
    String v = normalize(input);
    if ("username".equals(field)) {
      if (!v.matches("[a-z0-9_]{3,24}"))
        throw Problem.invalid("Use 3–24 letters, numbers or underscores.");
    } else if ("email".equals(field)) {
      if (v.length() > 254
          || !v.matches("[a-z0-9_%+.-]{1,64}@[a-z0-9.-]+[.][a-z]{2,63}")
          || v.contains("..")
          || v.startsWith(".")
          || v.contains(".@")
          || v.contains("@.")
          || v.contains("@-")
          || v.contains("-.")
          || v.contains(".-")) throw Problem.invalid("Enter a valid email address.");
    } else throw Problem.invalid("Unknown field.");
    return v;
  }

  static void validatePassword(String p, String confirm) {
    if (p == null
        || p.length() < 10
        || p.getBytes(StandardCharsets.UTF_8).length > 72
        || !p.matches("(?s).*[a-z].*")
        || !p.matches("(?s).*[A-Z].*")
        || !p.matches("(?s).*[0-9].*")
        || !p.matches("(?s).*[^A-Za-z0-9\\s].*"))
      throw Problem.invalid(
          "Use at least 10 characters with uppercase, lowercase, number and symbol. Maximum 72"
              + " bytes.");
    if (!p.equals(confirm)) throw Problem.invalid("Passwords do not match.");
  }

  private String key(String field, String value) {
    return "taken:" + field + ":" + digest(value);
  }

  @PostMapping("/availability")
  Map<String, Boolean> check(@RequestBody Check body, HttpServletRequest req) {
    cache.limit("check:" + req.getRemoteAddr(), 90);
    String v = validate(body.field, body.value);
    String result =
        cache.read(
            key(body.field, v),
            Duration.ofSeconds(30),
            () -> {
              String sql =
                  "username".equals(body.field)
                      ? "SELECT EXISTS(SELECT FROM accounts WHERE username=?)"
                      : "SELECT EXISTS(SELECT FROM accounts WHERE email=?)";
              return db.queryForObject(sql, Boolean.class, v).toString();
            });
    return Map.of("taken", Boolean.parseBoolean(result));
  }

  record CodeRequest(String purpose, String email, String username) {}

  // Only new registrations bind to a username. Password changes and MFA enrollment
  // invalidate pending login and reset codes for an existing account.
  private String binding(Login login) {
    return login == null ? "missing" : login.user.id + "|" + login.hash + "|" + login.secret;
  }

  @PostMapping("/email-code")
  void sendCode(@RequestBody CodeRequest body, HttpServletRequest req) {
    cache.limit("mail-ip:" + req.getRemoteAddr(), 20);
    String email = validate("email", body.email);
    cache.limit("mail-to:" + digest(email), 5);
    Purpose purpose =
        switch (Objects.toString(body.purpose, "")) {
          case "register" -> Purpose.REGISTER;
          case "login" -> Purpose.LOGIN;
          case "reset" -> Purpose.RESET;
          default -> throw Problem.invalid("Unknown email request.");
        };
    Login l = byEmail(email);
    if (purpose == Purpose.REGISTER) {
      String name = validate("username", body.username);
      if (l != null
          || db.queryForObject(
              "SELECT EXISTS(SELECT FROM accounts WHERE username=?)", Boolean.class, name))
        throw Problem.conflict("Username or email already registered.");
      codes.issue(purpose, email, name, true);
    } else {
      codes.issue(
          purpose,
          email,
          binding(l),
          l != null && (purpose == Purpose.RESET || "CUSTOMER".equals(l.user.role)));
    }
  }

  private Login verifyEmail(Purpose purpose, String email, String code) {
    db.queryForList("SELECT id FROM accounts WHERE email=? FOR UPDATE", email);
    Login l = byEmail(email);
    if (l == null || (purpose == Purpose.LOGIN && !"CUSTOMER".equals(l.user.role)))
      throw Problem.invalid(
          "Invalid or expired email code. Check your latest email or request a new code.");
    codes.consume(purpose, email, binding(l), code);
    return l;
  }

  @PostMapping("/email-login")
  User emailLogin(@RequestBody Credentials body, HttpServletRequest req, HttpServletResponse res) {
    cache.limit("login:" + req.getRemoteAddr(), 25);
    String email = validate("email", body.email);
    cache.limit("account:" + digest(email), 10);
    return tx.execute(
        st -> {
          Login l = verifyEmail(Purpose.LOGIN, email, body.emailCode);
          factor(l, body.otp);
          return signIn(l.user, res);
        });
  }

  @PostMapping("/register")
  User register(@RequestBody Credentials body, HttpServletRequest req, HttpServletResponse res) {
    cache.limit("register:" + req.getRemoteAddr(), 12);
    String username = validate("username", body.username), email = validate("email", body.email);
    validatePassword(body.password, body.confirm);
    codes.consume(Purpose.REGISTER, email, username, body.emailCode);
    UUID id = UUID.randomUUID();
    try {
      db.update(
          "INSERT INTO accounts(id,username,email,password_hash) VALUES(?,?,?,?)",
          id,
          username,
          email,
          passwords.encode(body.password));
    } catch (DuplicateKeyException e) {
      throw Problem.conflict("Username or email already registered.");
    }
    cache.forget(key("username", username));
    cache.forget(key("email", email));
    return signIn(get(id), res);
  }

  private Login byEmail(String email) {
    var rows =
        db.query(
            "SELECT * FROM accounts WHERE email=?",
            (r, n) ->
                new Login(
                    user(r),
                    r.getString("password_hash"),
                    r.getString("mfa_secret"),
                    r.getLong("last_step")),
            email);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  private void password(Login login, String raw) {
    String p = Objects.toString(raw, "");
    if (p.getBytes(StandardCharsets.UTF_8).length > 72
        || !passwords.matches(p, login == null ? dummy : login.hash)
        || login == null) throw new Problem(401, "Incorrect email or password.");
  }

  private void factor(Login l, String code) {
    if (l.secret == null) return;
    long step = factors.check(l.user.id, l.secret, code, l.last);
    if (db.update(
            "UPDATE accounts SET last_step=? WHERE id=? AND last_step<? AND mfa_secret=?",
            step,
            l.user.id,
            step,
            l.secret)
        != 1) throw new Problem(401, "Use a fresh authenticator code.");
  }

  @PostMapping("/login")
  User login(@RequestBody Credentials body, HttpServletRequest req, HttpServletResponse res) {
    String email = validate("email", body.email);
    cache.limit("login:" + req.getRemoteAddr(), 25);
    cache.limit("account:" + digest(email), 10);
    Login l = byEmail(email);
    password(l, body.password);
    return tx.execute(
        st -> {
          int ok =
              db.queryForList(
                      "SELECT id FROM accounts WHERE id=? AND password_hash=? AND mfa_secret IS NOT"
                          + " DISTINCT FROM ? FOR UPDATE",
                      l.user.id,
                      l.hash,
                      l.secret)
                  .size();
          if (ok != 1) throw new Problem(401, "Credentials changed. Sign in again.");
          factor(l, body.otp);
          return signIn(l.user, res);
        });
  }

  User admin(String token) {
    User u = require(token);
    if (!"ADMIN".equals(u.role) || !u.mfa)
      throw new Problem(403, "Administrator sign-in required.");
    return u;
  }

  @PostMapping("/profile")
  User profile(@CookieValue(defaultValue = "") String sightline, @RequestBody Profile body) {
    UUID id = require(sightline).id;
    db.update(
        "UPDATE accounts SET display_name=?,city=? WHERE id=?",
        clean(body.name, 60),
        clean(body.city, 50),
        id);
    return get(id);
  }

  static String clean(String s, int max) {
    String v = Objects.toString(s, "").strip();
    if (v.length() > max || v.matches("(?s).*[<>\\p{Cntrl}].*"))
      throw Problem.invalid("Use plain text up to " + max + " characters.");
    return v;
  }

  @PostMapping("/mfa/start")
  Map<String, String> start(
      @CookieValue(defaultValue = "") String sightline, @RequestBody Change body) {
    User u = require(sightline);
    if (u.mfa) throw Problem.conflict("Authenticator already enabled.");
    cache.limit("settings:" + u.id, 8);
    password(byEmail(u.email), body.current);
    String seed = factors.secret();
    db.update(
        "UPDATE accounts SET pending_secret=? WHERE id=? AND mfa_secret IS NULL",
        factors.seal(u.id, seed),
        u.id);
    return Map.of("secret", seed);
  }

  @PostMapping("/mfa/enable")
  void enable(@CookieValue(defaultValue = "") String sightline, @RequestBody Change body) {
    User u = require(sightline);
    cache.limit("settings:" + u.id, 8);
    tx.executeWithoutResult(
        st -> {
          String pending =
              db.queryForObject(
                  "SELECT pending_secret FROM accounts WHERE id=? FOR UPDATE", String.class, u.id);
          if (pending == null || u.mfa) throw Problem.conflict("Restart authenticator setup.");
          long step = factors.check(u.id, pending, body.otp, -1);
          db.update(
              "UPDATE accounts SET mfa_secret=pending_secret,pending_secret=NULL,last_step=? WHERE"
                  + " id=?",
              step,
              u.id);
          db.update(
              "DELETE FROM sessions WHERE account_id=? AND digest<>?", u.id, digest(sightline));
        });
  }

  @PostMapping("/password")
  void change(
      @CookieValue(defaultValue = "") String sightline,
      @RequestBody Change body,
      HttpServletResponse res) {
    User u = require(sightline);
    cache.limit("settings:" + u.id, 8);
    validatePassword(body.password, body.confirm);
    Login l = byEmail(u.email);
    password(l, body.current);
    tx.executeWithoutResult(
        st -> {
          factor(l, body.otp);
          if (db.update(
                  "UPDATE accounts SET password_hash=?,pending_secret=NULL WHERE id=? AND"
                      + " password_hash=? AND mfa_secret IS NOT DISTINCT FROM ?",
                  passwords.encode(body.password),
                  u.id,
                  l.hash,
                  l.secret)
              != 1) throw Problem.conflict("Please sign in again.");
          invalidate(u.id);
        });
    cookie(res, "", 0);
  }

  void invalidate(UUID id) {
    db.update("DELETE FROM reset_codes WHERE account_id=?", id);
    db.update("DELETE FROM sessions WHERE account_id=?", id);
  }

  @PostMapping("/sessions/revoke")
  void revoke(@CookieValue(defaultValue = "") String sightline) {
    db.update(
        "DELETE FROM sessions WHERE account_id=? AND digest<>?",
        require(sightline).id,
        digest(sightline));
  }

  @PostMapping("/reset")
  void reset(@RequestBody Change body, HttpServletRequest req) {
    cache.limit("reset:" + req.getRemoteAddr(), 15);
    String email = validate("email", body.email);
    validatePassword(body.password, body.confirm);
    tx.executeWithoutResult(
        st -> {
          Login l = verifyEmail(Purpose.RESET, email, body.emailCode);
          factor(l, body.otp);
          db.update(
              "UPDATE accounts SET password_hash=?,pending_secret=NULL WHERE id=?",
              passwords.encode(body.password),
              l.user.id);
          invalidate(l.user.id);
        });
  }

  void rateUpload(UUID id) {
    cache.limit("uploads:" + id, 15);
  }

  private User signIn(User user, HttpServletResponse res) {
    String token = HexFormat.of().formatHex(random.generateSeed(32));
    db.update(
        "INSERT INTO sessions VALUES (?,?,now()+interval '24 hours')", digest(token), user.id);
    cookie(res, token, 86400);
    return user;
  }

  private void cookie(HttpServletResponse res, String token, int ttl) {
    res.addHeader(
        "Set-Cookie",
        ResponseCookie.from("sightline", token)
            .httpOnly(true)
            .secure(secure)
            .sameSite("Strict")
            .path("/")
            .maxAge(ttl)
            .build()
            .toString());
  }

  @GetMapping("/me")
  User require(@CookieValue(name = "sightline", defaultValue = "") String token) {
    if (!token.isBlank()) {
      var found =
          db.query(
              """
              SELECT accounts.* FROM accounts JOIN sessions ON account_id=id
              WHERE digest=? AND expires_at>now()
              """,
              (r, n) -> user(r),
              digest(token));
      if (!found.isEmpty()) return found.getFirst();
    }
    throw new Problem(401, "Please sign in to continue.");
  }

  @PostMapping("/logout")
  void logout(
      @CookieValue(name = "sightline", defaultValue = "") String token, HttpServletResponse res) {
    db.update("DELETE FROM sessions WHERE digest=?", digest(token));
    cookie(res, "", 0);
  }

  @Scheduled(fixedDelay = 3600000)
  void clean() {
    db.update("DELETE FROM sessions WHERE expires_at<=now()");
  }
}
