package dev.sightline;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.mail.javamail.*;
import org.springframework.stereotype.Service;

@Service
class EmailCodes {
  enum Purpose {
    REGISTER("Verify your email"),
    LOGIN("Sign in to Sightline"),
    RESET("Reset your password");
    final String title;

    Purpose(String title) {
      this.title = title;
    }
  }

  private final StringRedisTemplate redis;
  private final JavaMailSender mail;
  private final String from;
  private final SecretKeySpec key;
  private final SecureRandom random = new SecureRandom();

  EmailCodes(
      StringRedisTemplate redis,
      JavaMailSender mail,
      @Value("${MAIL_FROM:access@sightline.local}") String from,
      @Value("${MFA_KEY}") String master) {
    this.redis = redis;
    this.mail = mail;
    this.from = from;
    this.key = new SecretKeySpec(HexFormat.of().parseHex(master), "HmacSHA256");
  }

  // A resend replaces the old challenge and its attempt counter in one operation.
  private static final DefaultRedisScript<Long> ISSUE =
      new DefaultRedisScript<>(
          """
          if redis.call('exists',KEYS[2]) == 1 then return 0 end
          redis.call('set',KEYS[2],'1','EX',30)
          redis.call('hset',KEYS[1],'proof',ARGV[1],'remaining',5)
          redis.call('expire',KEYS[1],300)
          return 1
          """,
          Long.class);

  private static final DefaultRedisScript<Long> VERIFY =
      new DefaultRedisScript<>(
          """
          local proof = redis.call('hget',KEYS[1],'proof')
          if not proof then return 0 end
          if proof == ARGV[1] then return redis.call('del',KEYS[1]) end
          if redis.call('hincrby',KEYS[1],'remaining',-1) <= 0 then redis.call('del',KEYS[1]) end
          return 0
          """,
          Long.class);

  static String slot(Purpose purpose, String email) {
    return "email-code:{" + purpose + ":" + Accounts.digest(email) + "}";
  }

  private String proof(String slot, String binding, String code) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(key);
      return HexFormat.of()
          .formatHex(
              mac.doFinal((slot + "|" + binding + "|" + code).getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException ex) {
      throw new IllegalStateException(ex);
    }
  }

  void issue(Purpose purpose, String email, String binding, boolean eligible) {
    String slot = slot(purpose, email);
    String code = String.format(Locale.ROOT, "%06d", random.nextInt(1000000));
    if (!Long.valueOf(1)
        .equals(redis.execute(ISSUE, List.of(slot, slot + ":wait"), proof(slot, binding, code))))
      throw new Problem(
          429, "Wait 30 seconds between requests. You can still use the latest code.");
    if (eligible) Thread.startVirtualThread(() -> send(purpose, email, code));
  }

  void consume(Purpose purpose, String email, String binding, String code) {
    String slot = slot(purpose, email);
    String candidate = code != null && code.matches("[0-9]{6}") ? code : "";
    if (!Long.valueOf(1)
        .equals(redis.execute(VERIFY, List.of(slot), proof(slot, binding, candidate))))
      throw Problem.invalid(
          "Invalid or expired email code. Check your latest email or request a new code.");
  }

  private void send(Purpose purpose, String email, String code) {
    try {
      var message = mail.createMimeMessage();
      var helper = new MimeMessageHelper(message, true, "UTF-8");
      helper.setFrom(from);
      helper.setTo(email);
      helper.setSubject("Sightline · " + purpose.title);
      helper.setText(
          purpose.title + "\nYour code is " + code + ". Valid for 5 minutes. Never share it.",
          """
<div style="max-width:460px;margin:auto;padding:28px;font:16px Arial;color:#252039">
<strong style="color:#b33140">Sightline</strong>
<h2>%s</h2><p>Enter this code in the window where you requested it.</p>
<div style="background:#fff0eb;padding:20px;font:bold 30px monospace;letter-spacing:6px">%s</div>
<p>Expires in 5 minutes. Never share this code.</p>
<small>If you did not request this, you can ignore this email.</small></div>
"""
              .formatted(purpose.title, code));
      mail.send(message);
    } catch (Exception e) {
      org.slf4j.LoggerFactory.getLogger(EmailCodes.class).warn("Email code delivery failed");
    }
  }
}
