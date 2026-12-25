# Sightline

**Discover events, preview a seat in 3D and manage tickets from one account.** The example catalog covers concerts, cinema, comedy, theatre, workshops and food events across five Indian cities. The fictional shows and their dates are seeded on the first database startup.

Java 21 · Spring Boot 4.2.1 · PostgreSQL 17 · Redis · Apache Kafka · Three.js · Docker Compose · JUnit Jupiter · Mockito · k6

[Architecture](docs/ARCHITECTURE.md) · [Payments](docs/PAYMENTS.md) · [Security controls](docs/SECURITY.md) · [Test results](docs/TESTING.md) · [Bug review](docs/BUGS.md) · [Image credits](docs/CREDITS.md)

## Version 2.10.0

- **Group bookings.** Choose one to eight seats or standing passes. A group is held and confirmed together. Each admission gets its own QR image, print button and cancellation record. Stadium maps use circles around the field or stage.
- **Entry and email.** Open **Admin → Scan entry** for the correct show. Read the QR with the camera, select a PNG or JPEG, or enter the printed code. Check the show and choose **Check in**. Admission is final. Gates are available for any upcoming show and remain available during the event. Use a disposable ticket to test.
- **Booking stress test.** Run `powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\stress.ps1` from the repository root after setup. This starts a separate Compose project with temporary test data. [Results and scope](docs/TESTING.md).
- **Security.** CI checks packaged Maven dependencies against OSV and runs npm audit. Dependabot checks for updates weekly.

- **Two-step sign-in.** Customers enter their username or email and password. Registration and password recovery use a six-digit email code. Only an enrolled customer or administrator sees an authenticator prompt after a successful password check.
- **Showtimes and inventory.** Three cinema titles offer multiple screenings. Each screening has its own inventory. Stadium demos include a cricket match, a football match and a concert. Open grounds offer standing passes. All dates, layouts and matches are fictional.
- **Organizer tools.** The separate Admin button opens sales totals, cancellations, live holds, ticket face value, occupancy by category, top shows, search and CSV export. Edit details per showtime, reschedule with ticket reissue or archive unused inventory.
- **Operations.** A monitoring profile provisions eight Grafana panels and Prometheus. A k6 test and an isolated recovery drill exercise the service. See [Operations](docs/OPERATIONS.md) and [test results](docs/TESTING.md).
- **Checkout.** DEMO is the default. Razorpay supports verified capture and organizer-approved refunds. [Configuration and limitations](docs/PAYMENTS.md).

## Start on Windows

Start Docker Desktop with Linux containers. Open PowerShell in the project root beside pom.xml. Run one command.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\start.ps1
```

This generates .env on first use, builds the app, starts monitoring and waits for the event API. Add `-NoMonitor` to skip Grafana and Prometheus. No local Java, Maven or Node installation is needed for Compose. On macOS or Linux run `python3 scripts/setup.py` followed by `docker compose --profile monitor up --build -d`.

Existing installations should use the same .env and Compose project name **sightline-v2**. Back up data before upgrading. Flyway applies V5 to v2.6 databases. Verify PAYMENT_MODE=DEMO before testing. Keep your original MFA_KEY, database passwords and admin credentials. Never commit .env. Avoid deleting volumes. Stop the stack using `docker compose --profile monitor down`.

Open [Sightline](http://localhost:8080) and [Mailpit](http://localhost:8025) in separate tabs. Verification codes expire after five minutes or five wrong attempts. Resend after 30 seconds. A replacement invalidates the previous code. The local inbox catches messages without sending external mail.

## Customer walkthrough

1. Select **Sign in → Create new account**. Use a fictitious email for local testing. Username and email hints appear after typing pauses. Enter the code from Mailpit to finish registration.
2. Customer login opens discovery. Try the featured events, search, city picker, category filters, starting price and date range. Tap a heart to save an event.
3. Open an event to see its date, venue, language, duration, age guidance and description. Choose **Choose seats**. No seat is selected initially.
4. Tap a seat to reveal **View from my seat**. Drag, use the arrow keys, zoom or reset. The interactive view loads only on demand. A simulated Canvas projection is available when WebGL fails.
5. Hold your selection for up to ten minutes. The server shortens that deadline if the event starts sooner. Only a hold you explicitly made is restored on reload. In DEMO mode, confirm without transferring money.
6. From your account, edit your display name or city, view saved events, cancel upcoming tickets, download or print an individual ticket, check payment status, review notifications, set up an authenticator, change your password or sign out other devices.

7. For optional MFA, select your profile and **Want to authenticate yourself?**. Confirm your current password, scan the QR in Google Authenticator and enter a fresh code. To disable MFA, use the same toggle with password and TOTP. For password recovery an enrolled account needs both the email code and a fresh authenticator code.

## Administrator walkthrough

Open the generated .env **privately**. The setup scripts generate a unique ADMIN_EMAIL, ADMIN_PASSWORD and ADMIN_TOTP. Use a password manager. Never publish these values.

1. In an authenticator app, add an account using a **time-based setup key**. Enter the ADMIN_TOTP value once. Use six digits, SHA-1 and 30-second intervals if asked.
2. Enter ADMIN_EMAIL and ADMIN_PASSWORD. On the second screen enter the current six-digit authenticator code. Codes are single-use. After a successful login, wait for the next code before signing in again.
3. The admin dashboard opens automatically. You can also open it using the Admin header button. Customers have no organizer key, role switch or administrative route access.
4. Use **Add event** to set the venue, city, time in IST, price, category, language, age, duration, artwork and description. Choose bundled artwork or upload a JPEG or PNG under 3 MB. Set capacity and optionally add up to seven extra showtimes. Use **Price** to change the base price once live holds end. Tier differences and confirmed ticket prices are preserved. Administrators cannot book.
5. **Reschedule** an event. Confirmed customers keep their seats, receive fresh ticket IDs and see an inbox update. Pending holds expire. Use separate browser profiles to try the customer and administrator views side by side.

Admin credentials are bootstrapped at first startup. Modifying the initial password in .env later does not change a stored password. The application never promotes an existing customer by matching email. Keep the MFA encryption key with your protected database backups. Changing it makes existing authenticator enrollments unreadable.

## Configure local services

| Setting | Behaviour |
| --- | --- |
| Password recovery | Use **Forgot password?** and open [Mailpit](http://localhost:8025) locally. The demo mail server catches the message. It does not send mail to a real inbox. |
| Support contacts | Set SUPPORT_PHONE and SUPPORT_EMAIL in .env to display clickable phone and email links. Both are public when set. |
| Payments | DEMO by default. See [payment boundaries](docs/PAYMENTS.md). |
| Ports | If you change APP_PORT, also adjust PUBLIC_URL. Use the same host consistently when testing cookies. |
| Apply settings | Run `docker compose up -d --force-recreate app`. Keep the original database passwords and MFA_KEY. |

The local inbox exposes all email codes. Do not expose it publicly. For external mail configure SMTP_HOST, SMTP_PORT, SMTP_AUTH, SMTP_TLS, SMTP_USER, SMTP_PASSWORD and MAIL_FROM. Use a verified sender and a trusted HTTPS PUBLIC_URL.

## Engineering notes

- A Redis TTL lock reduces competing writes. SQL row locks, lease ownership and a unique active-booking index enforce the reservation rules. A transaction writes the ticket and outbox together.
- Kafka transports opaque event IDs. Notification delivery uses retries, a dead-letter topic and idempotent database inserts.
- In the measured single-host run, k6 completed approximately 550 seat-map requests per second, with no dropped iterations. The comparison covers local read traffic only. See [methodology and raw results](docs/TESTING.md).
- Run `docker compose --profile load run --rm k6` after the app starts. GitHub Actions defines separate Java and Compose verification jobs.
- [Java services](src/main/java/dev/sightline) contain the reservation, identity, event, payment and notification code. [Database migrations](src/main/resources/db/migration) create the schema and access policies. [Browser modules](src/main/resources/static) are served by Spring Boot.
- [3D source](frontend/hall.js) uses Three.js. The bundle is included. To regenerate it, enter the frontend directory, run `npm ci`, then `npm run build`. Review and commit the updated bundle with the source.

This is a local portfolio project. It uses fictional venues, a single broker and one database. It requires operational review before accepting customer funds. The [limitations](docs/BUGS.md) cover deployment, refunds, seat geometry and recovery.
