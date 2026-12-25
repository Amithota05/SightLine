# Sightline

**Discover events, preview a seat in 3D and manage tickets from one account.** The example catalog covers concerts, cinema, comedy, theatre, workshops and food events across five Indian cities. The fictional shows and their dates are seeded on the first database startup.

Java 21 · Spring Boot 4.2.1 · PostgreSQL 17 · Redis · Apache Kafka · Three.js · Docker Compose · JUnit Jupiter · Mockito · k6

[Architecture](docs/ARCHITECTURE.md) · [Payments](docs/PAYMENTS.md) · [Security controls](docs/SECURITY.md) · [Test results](docs/TESTING.md) · [Bug review](docs/BUGS.md) · [Image credits](docs/CREDITS.md)

## Email verification in 2.1.0

New customers verify their address before account creation. Select **Sign in with email code** for passwordless customer login or **Forgot password?** for recovery. In the default development stack, open [Mailpit](http://localhost:8025) in a second tab and copy the six digits from the matching message. Use synthetic email addresses locally. Real email delivery requires SMTP configuration.

Each code works once for its requested action. It expires after five minutes or five incorrect submissions. After 30 seconds you can request a replacement. Only the latest code works. Enrolled customers also enter their authenticator code. If that step fails after a valid email code, request fresh codes. Administrators continue to use password and TOTP.

For an existing v2 installation, keep the same project directory, volumes and private .env. Run `docker compose up -d --build` and reload the page. Existing passwords keep working. Old reset links expire on upgrade. Redis and SMTP are required for email flows.

## Start on Windows

Open Docker Desktop using Linux containers, extract the archive and open a PowerShell terminal in the folder containing this README. The project uses a fresh Compose name, **sightline-v2**, to keep earlier databases separate. Stop any older app currently occupying port 8080. No host Java, npm or Maven installation is needed for the Compose build.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\setup.ps1
docker compose up --build -d
docker compose logs -f app
```

The execution policy applies only to that PowerShell process. Alternatively, with Python 3 installed, use `python scripts/setup.py` for the first command. On macOS or Linux use `python3 scripts/setup.py` followed by the Docker commands. Each setup script generates a new private .env only when one is missing.

Once you see `Started Sightline`, open [localhost:8080](http://localhost:8080). Ctrl+C exits the log viewer. Run `docker compose ps` to inspect services. Use `docker compose down` to stop while retaining database and broker volumes.

## Customer walkthrough

1. Select **Sign in → New here? Create account**. Use a fictitious email for local testing. Username and email hints appear after typing pauses. Password checks run in the form and on the server.
2. Customer login opens discovery. Try the featured events, search, city picker, category filters, starting price and date range. Tap a heart to save an event.
3. Open an event to see its date, venue, language, duration, age guidance and description. Choose **Choose seats**. No seat is selected initially.
4. Tap a seat to reveal **View from my seat**. Drag, use the arrow keys, zoom or reset. The interactive view loads only on demand. A simulated Canvas projection is available when WebGL fails.
5. Hold one seat for up to ten minutes. The server shortens that deadline if the event starts sooner. Only a hold you explicitly made is restored on reload. In DEMO mode, confirm without transferring money.
6. From your account, edit your display name or city, view saved events, cancel upcoming tickets, print ticket history, check payment status, review notifications, set up an authenticator, change your password or sign out other devices.

## Administrator walkthrough

Open the generated .env **privately**. The setup scripts generate a unique ADMIN_EMAIL, ADMIN_PASSWORD and ADMIN_TOTP. Use a password manager. Never publish these values.

1. In an authenticator app, add an account using a **time-based setup key**. Enter the ADMIN_TOTP value once. Use six digits, SHA-1 and 30-second intervals if asked.
2. Sign in using ADMIN_EMAIL, ADMIN_PASSWORD and the current six-digit code. Codes are single-use. After a successful login, wait for the next code before signing in again.
3. The admin dashboard opens automatically. You can also open it from the admin account menu. Customers have no organizer key, role switch or administrative route access.
4. Use **Add event** to set the venue, city, time in IST, price, category, language, age, duration, artwork and description. Choose bundled artwork or upload a JPEG or PNG under 3 MB. The application creates 96 seats in the same transaction.
5. **Reschedule** an event. Confirmed customers keep their seats, receive fresh ticket IDs and see an inbox update. Pending holds expire. Use separate browser profiles to try the customer and administrator views side by side.

Admin credentials are bootstrapped at first startup. Modifying the initial password in .env later does not change a stored password. The application never promotes an existing customer by matching email. Keep the MFA encryption key with your protected database backups. Changing it makes existing authenticator enrollments unreadable.

## Configure local services

| Setting | Behaviour |
| --- | --- |
| Password recovery | Use **Forgot password?** and open [Mailpit](http://localhost:8025) locally. The demo mail server catches the message. It does not send mail to a real inbox. |
| Support contacts | Set SUPPORT_PHONE and SUPPORT_EMAIL in .env to display clickable phone and email links. Both are public when set. |
| Payments | DEMO is the default. Personal UPI QR payments require independent bank review. Razorpay uses a server-created order and signed captured-payment notification. Read [the payment setup](docs/PAYMENTS.md) first. |
| Ports | If you change APP_PORT, also adjust PUBLIC_URL. Use the same host consistently when testing cookies. |
| Apply settings | Run `docker compose up -d --force-recreate app`. Keep the original database passwords and MFA_KEY. |

The local inbox exposes all email codes. Do not expose it publicly. For external mail configure SMTP_HOST, SMTP_PORT, SMTP_AUTH, SMTP_TLS, SMTP_USER, SMTP_PASSWORD and MAIL_FROM. Use a verified sender and a trusted HTTPS PUBLIC_URL.

## Engineering notes

- A Redis TTL lock reduces competing writes. SQL row locks, lease ownership and a unique active-booking index enforce the reservation rules. A transaction writes the ticket and outbox together.
- Kafka transports opaque event IDs. Notification delivery uses retries, a dead-letter topic and idempotent database inserts.
- In the measured single-host run, k6 completed approximately 550 seat-map requests per second, with no dropped iterations. Mean latency improved by 27.0% with caching. The cached p95 was higher. See [methodology and raw results](docs/TESTING.md).
- Run `docker compose --profile load run --rm k6` after the app starts. GitHub Actions defines separate Java and Compose verification jobs.
- [Java services](src/main/java/dev/sightline) contain the reservation, identity, event, payment and notification code. [Database migrations](src/main/resources/db/migration) create the schema and access policies. [Browser modules](src/main/resources/static) are served by Spring Boot.
- [3D source](frontend/hall.js) uses Three.js. The bundle is included. To regenerate it, enter the frontend directory, run `npm ci`, then `npm run build`. Review and commit the updated bundle with the source.

This is a local portfolio project. It uses fictional venues, a single broker and one database. It requires operational review before accepting customer funds. The [limitations](docs/BUGS.md) cover deployment, refunds, seat geometry and recovery.
