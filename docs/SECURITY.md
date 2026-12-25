# Security review

This is an implementation review with local functional checks. It is not a penetration-test certificate. The numbers correspond to the security checklist for this revision.

| # | Control | Implementation and verification |
| --- | --- | --- |
| 1 | SQL injection | Reviewed JDBC call sites. User input is bound to parameters. Dynamic lock clauses and field selectors use fixed server choices. Database constraints enforce uniqueness. |
| 2 | Cross-site scripting | Text nodes or HTML escaping for dynamic values, local scripts, restrictive CSP, sanitized poster output. Only the checkout document permits Razorpay scripts. |
| 3 | CSRF | Random session token checked on writes along with origin and fetch metadata. Automated requests without the token were rejected. The gateway webhook authenticates the raw body independently. |
| 4 | Uploads | Admin role, multipart size limit, allowed extensions, MIME versus decoder, pixel limit and fresh JPEG encoding. The application generates a UUID. Filenames never select disk paths. |
| 5 | Object ownership | Sessions supply account IDs. Customer operations match both owner and record ID. Cross-account confirm, cancel, inbox and checkout checks were exercised. |
| 6 | Rate limits | Redis fixed-window counters for writes, account availability, login, recovery, uploads and settings. Redis failure falls back to bounded local counters. Apply additional ingress limits to high-volume reads. |
| 7 | JWT secrets | The application uses revocable opaque sessions. No JWT signing secret is required. A separate random 256-bit key encrypts TOTP secrets using AES-GCM with the account ID as associated data. |
| 8 | Private keys | Razorpay API and webhook secrets, SMTP credentials, database credentials and the MFA key stay server-side. Razorpay Checkout needs the public key ID. No secret values ship in the ZIP. |
| 9 | Passwords | BCrypt cost 12, unique salt, password policy and 72-byte cap before hashing. Recovery uses a six-digit email code with a five-minute Redis TTL and five attempts. |
| 10 | MFA | TOTP mandatory for administrators, opt-in for customers. The server consumes each accepted time step atomically. Password reset also requires the enrolled authenticator. |
| 11 | CORS | Same-origin browser access. No wildcard credentials or CORS grants. Preflight requests are denied. PUBLIC_URL defines the trusted origin for writes. |
| 12 | Browser storage | HTTP-only SameSite Strict session cookies. No localStorage or sessionStorage credentials. Email codes stay out of URLs. Set SECURE_COOKIE=true behind HTTPS. |
| 13 | Permissions | The registration model cannot assign a role. Admin handlers check the database role and MFA enrollment. Approval of one's own deposit is blocked. |
| 14 | PostgreSQL RLS | ENABLE and FORCE RLS on bookings, tickets, saved, notifications, payment preferences, order items, refunds and payments. The app rejects a superuser or BYPASSRLS connection. A separate test checked ownership, no-context isolation and forbidden inserts. |
| 15 | Webhooks | HMAC-SHA256 over the unchanged body, constant-time comparison, order, INR, amount and capture checks, duplicate handling and refund review. Local tests used signed fixtures. |
| 16 | SSRF | No remote image import, client-controlled redirect or user-chosen outbound API host. The order client uses a fixed HTTPS endpoint with redirects disabled. SMTP and public URLs are deployment settings. |
| 17 | Source maps | Frontend bundle built without source maps. No map files ship. Map requests are rejected. |
| 18 | Credentials | Setup generates unique database passwords, a private MFA key, an admin password and an authenticator seed. Existing credentials are preserved. |
| 19 | Logs | No body, credential or signature logging in application handlers. Database failures return generic errors. Recovery delivery errors omit address and token. Do not turn on request, proxy body or mail debugging with real data. |
| 20 | Dependencies | Spring Boot 4.2.1, Kafka 4.4.0, lz4-java 1.11.4, snappy-java 1.1.10.9, Three.js 0.188.0. The project now runs JUnit Jupiter on the Boot-managed JUnit 6 platform. |

## What the dependency checks covered

The final OSV query matched no known advisories in the 98 Maven coordinates selected from the executable JAR. The npm audit of the frontend lockfile also returned zero matches during this run. These are snapshots. They exclude operating systems, Docker images, test-only Java dependencies, the hosted checkout script and future disclosures. The OSV script sends package names and versions only. It assumes a standard Maven repository path.

```powershell
mvn package dependency:build-classpath "-Dmdep.outputFile=target/cp.txt"
python scripts/advisories.py
cd frontend
npm ci
npm audit
```

## Deployment boundaries

The trusted service scope is needed for inventory, ticket issuance, reissue, payment reconciliation and inbox delivery. Customer queries explicitly scope their owner. A database principal able to execute arbitrary SQL could set a service scope. RLS here protects against accidental unscoped reads, not compromise of the backend. For production separate migration ownership from application grants and split privileged worker access. Accounts, sessions and reset tokens are managed by server-side checks and are outside the RLS policies.

The local database, broker and Redis run on the Compose network. Mailpit on localhost captures verification codes. It is a development inbox. Keep it inaccessible to customers. Add TLS, managed storage for secrets, retention policies, backups, monitoring, fraud controls, gateway reconciliation and an independent security review before exposing a payment deployment. The CSRF token session resides in one app process. Horizontal deployment needs sticky routing or a shared session store.

[OWASP CSRF guidance](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html) · [Upload guidance](https://cheatsheetseries.owasp.org/cheatsheets/File_Upload_Cheat_Sheet.html) · [PostgreSQL policies](https://www.postgresql.org/docs/current/ddl-rowsecurity.html)

## Email codes

Redis stores an HMAC of the code bound to the purpose, normalized address and either the requested username or the existing account credentials. A purpose-specific prefix separates the MAC input from existing MFA operations. Redis Lua scripts apply cooldowns, consume successful codes and count failed attempts atomically. Verification fails closed during Redis outages. A consumed code stays spent even if TOTP or a subsequent SQL operation fails. A reset revokes all sessions.

Mail dispatch runs asynchronously. A successful HTTP response acknowledges the request only. SMTP failures require a resend. Existing availability hints disclose registered addresses. Email codes are limited to registration and password recovery. Password login uses a session-bound challenge when MFA is enabled. Enable TOTP for additional protection. Before deploying with real email, audit legacy unverified addresses and ensure no development accounts remain. Keep Mailpit private and separate from any public installation.
