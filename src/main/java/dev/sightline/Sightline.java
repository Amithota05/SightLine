package dev.sightline;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;

@SpringBootApplication
@EnableScheduling
public class Sightline {
  public static void main(String[] args) {
    SpringApplication.run(Sightline.class, args);
  }
}

class Problem extends RuntimeException {
  final int status;

  Problem(int status, String message) {
    super(message);
    this.status = status;
  }

  static Problem invalid(String message) {
    return new Problem(400, message);
  }

  static Problem conflict(String message) {
    return new Problem(409, message);
  }
}

@RestControllerAdvice
class Errors {
  @ExceptionHandler(Problem.class)
  ResponseEntity<?> problem(Problem e) {
    return ResponseEntity.status(e.status).body(Map.of("message", e.getMessage()));
  }

  @ExceptionHandler(org.springframework.dao.DataAccessException.class)
  ResponseEntity<?> storage() {
    org.slf4j.LoggerFactory.getLogger(Errors.class).error("Database operation failed");
    return problem(new Problem(503, "Request unavailable. Check your account before retrying."));
  }

  @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
  ResponseEntity<?> oversized() {
    return problem(new Problem(413, "Poster too large. Use an image under 3 MB."));
  }

  @ExceptionHandler(TransientDataAccessException.class)
  ResponseEntity<?> busy() {
    return problem(new Problem(503, "Service busy. Check My tickets and retry."));
  }
}

@RestController
class Csrf {
  @GetMapping("/api/csrf")
  Map<String, String> csrf(HttpServletRequest req) {
    var session = req.getSession(true);
    synchronized (session) {
      if (session.getAttribute("csrf") == null)
        session.setAttribute("csrf", java.util.UUID.randomUUID().toString());
      return Map.of("token", (String) session.getAttribute("csrf"));
    }
  }
}

@org.springframework.stereotype.Component
class BrowserPolicy extends OncePerRequestFilter {
  int writeLimit = 180;
  private final Cache cache;

  BrowserPolicy(Cache cache) {
    this.cache = cache;
  }

  @org.springframework.beans.factory.annotation.Value("${PUBLIC_URL:http://localhost:8080}")
  String origin;

  @Override
  protected void doFilterInternal(
      HttpServletRequest req, HttpServletResponse res, FilterChain chain)
      throws IOException, ServletException {
    String path = req.getRequestURI();
    String payment = path.equals("/checkout.html") ? " https://checkout.razorpay.com" : "";
    res.setHeader(
        "Content-Security-Policy",
        "default-src 'self'; script-src 'self'"
            + payment
            + "; style-src 'self'"
            + (payment.isEmpty() ? "" : " 'unsafe-inline'")
            + "; img-src 'self' data: blob: https://*.razorpay.com; connect-src 'self'"
            + " https://*.razorpay.com; frame-src https://*.razorpay.com; object-src 'none';"
            + " frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
    res.setHeader("X-Content-Type-Options", "nosniff");
    res.setHeader("Referrer-Policy", "no-referrer");
    res.setHeader("X-Frame-Options", "DENY");
    res.setHeader("Permissions-Policy", "geolocation=(), camera=(self), microphone=()");
    if (path.startsWith("/api/")) res.setHeader("Cache-Control", "no-store");
    if ("OPTIONS".equals(req.getMethod()) || path.endsWith(".map")) {
      res.sendError(403);
      return;
    }
    boolean write = !java.util.Set.of("GET", "HEAD").contains(req.getMethod());
    boolean hook = path.equals("/api/hooks/razorpay");
    if (write || path.equals("/api/csrf")) {
      try {
        cache.limit((hook ? "hook:" : "web:") + req.getRemoteAddr(), hook ? 600 : writeLimit);
      } catch (Problem p) {
        res.setStatus(429);
        res.setHeader("Retry-After", "60");
        return;
      }
    }
    if (write && !hook) {
      String from = req.getHeader("Origin");
      var session = req.getSession(false);
      String token = req.getHeader("X-CSRF-Token");
      if ((from != null
              && !from.equals(origin)
              && !from.equals(origin.replace("://localhost:", "://127.0.0.1:")))
          || "cross-site".equals(req.getHeader("Sec-Fetch-Site"))
          || session == null
          || token == null
          || !token.equals(session.getAttribute("csrf"))) {
        res.setStatus(403);
        res.setHeader("X-CSRF-Invalid", "1");
        return;
      }
    }
    if (write
        && !java.util.Objects.toString(req.getContentType(), "").startsWith("multipart/")
        && (req.getContentLengthLong() > 131072
            || req.getContentLengthLong() < 0 && !"DELETE".equals(req.getMethod()))) {
      res.setStatus(413);
      return;
    }
    chain.doFilter(req, res);
  }
}

@org.springframework.context.annotation.Configuration
class ProtectedRoutes
    implements org.springframework.web.servlet.config.annotation.WebMvcConfigurer {
  private final Accounts accounts;

  ProtectedRoutes(Accounts accounts) {
    this.accounts = accounts;
  }

  @Override
  public void addInterceptors(
      org.springframework.web.servlet.config.annotation.InterceptorRegistry routes) {
    routes
        .addInterceptor(
            new org.springframework.web.servlet.HandlerInterceptor() {
              @Override
              public boolean preHandle(
                  HttpServletRequest req, HttpServletResponse res, Object handler) {
                String token = "";
                if (req.getCookies() != null)
                  for (Cookie c : req.getCookies())
                    if (c.getName().equals("sightline")) token = c.getValue();
                if (req.getRequestURI().startsWith("/api/admin/")) accounts.admin(token);
                else if (token.isBlank()) throw new Problem(401, "Sign in first.");
                return true;
              }
            })
        .addPathPatterns("/api/admin/**", "/api/holds", "/api/holds/**");
  }
}
