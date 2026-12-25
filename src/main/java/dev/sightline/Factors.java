package dev.sightline;

import java.nio.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.apache.commons.codec.binary.Base32;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class Factors {
  final SecureRandom random = new SecureRandom();
  private final SecretKeySpec master;

  Factors(@Value("${MFA_KEY}") String key) {
    if (!key.matches("[0-9a-fA-F]{64}"))
      throw new IllegalArgumentException("MFA_KEY must contain 32 random bytes in hex.");
    master = new SecretKeySpec(HexFormat.of().parseHex(key), "AES");
  }

  String secret() {
    return new Base32().encodeToString(random.generateSeed(20));
  }

  String seal(UUID id, String secret) {
    try {
      byte[] iv = random.generateSeed(12);
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(Cipher.ENCRYPT_MODE, master, new GCMParameterSpec(128, iv));
      c.updateAAD(id.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
      return Base64.getEncoder()
          .encodeToString(
              ByteBuffer.allocate(48).put(iv).put(c.doFinal(new Base32().decode(secret))).array());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("Authenticator configuration error");
    }
  }

  static String code(byte[] seed, long time) throws GeneralSecurityException {
    Mac mac = Mac.getInstance("HmacSHA1");
    mac.init(new SecretKeySpec(seed, "HmacSHA1"));
    byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(time).array());
    int offset = h[h.length - 1] & 15;
    return String.format(
        Locale.ROOT, "%06d", (ByteBuffer.wrap(h).getInt(offset) & 0x7fffffff) % 1000000);
  }

  long check(UUID id, String sealed, String otp, long previous) {
    if (otp == null || !otp.matches("[0-9]{6}"))
      throw new Problem(401, "Enter the six-digit code from your authenticator.");
    try {
      byte[] data = Base64.getDecoder().decode(sealed);
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(Cipher.DECRYPT_MODE, master, new GCMParameterSpec(128, data, 0, 12));
      c.updateAAD(id.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
      byte[] seed = c.doFinal(data, 12, data.length - 12);
      long now = Instant.now().getEpochSecond() / 30;
      for (long step = now - 1; step <= now + 1; step++)
        if (step > previous && MessageDigest.isEqual(code(seed, step).getBytes(), otp.getBytes()))
          return step;
    } catch (GeneralSecurityException e) {
      throw new Problem(503, "Authenticator unavailable.");
    }
    throw new Problem(401, "Code incorrect or already used. Wait for the next code.");
  }
}
