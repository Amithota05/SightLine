# SightLine

![SightLine — See the view before you book the seat. Ticket for seat H7.](docs/media/sightline.jpg)

[![Verify Sightline](https://github.com/Amithota05/SightLine/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Amithota05/SightLine/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/tag/Amithota05/SightLine?color=da3427&label=tag)](https://github.com/Amithota05/SightLine/releases)
![Java 21](https://img.shields.io/badge/Java-21-25334a?logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-4.2.1-386641?logo=springboot&logoColor=white)

**What does the pitch look like from H7? What happens if two people try to book it at once?** SightLine answers the first question with an interactive 3D preview and the second with a reservation engine that keeps seat ownership in PostgreSQL.

[Product tour](#product-tour) · [Run locally](#run-locally) · [Booking design](#booking-design) · [Test results](#test-results) · [Engineering notes](#engineering-notes)

## Product tour

Follow two friends booking **H6 and H7** for a Bengaluru–Mumbai T20 match. They can hold the seats together, then enter separately with individual QR tickets.

[![Animated walkthrough of event discovery, stadium seating, the H7 view, confirmation and organizer check-in](docs/media/preview.gif)](docs/media/tour.mp4)

[Download the 24-second MP4](docs/media/tour.mp4?raw=true) · [Browse full-size screenshots](docs/media/)

*The tour uses Chromium captures of the v2.10.0 frontend with sample API responses. The events, sales figures and gate scan are illustrative. Checkout runs in DEMO mode.*

### From the pitch to the cinema

Select a numbered seat to reveal **View from my seat**. Drag to look around or zoom in. The camera follows the seat’s position around the stadium or its row and column in a cinema. Open grounds offer standing passes by quantity.

| Stadium · H7 | Cinema · H7 |
| :--- | :--- |
| [![Simulated view across the cricket field from H7](docs/media/pitch.jpg)](docs/media/pitch.jpg) | [![Simulated view of the movie screen from H7](docs/media/cinema.jpg)](docs/media/cinema.jpg) |

These are fictional venue models. A preview is free to explore and never reserves inventory.

<details>
<summary><strong>Explore all four desktop screens</strong></summary>

| Discover events | Select seats |
| :--- | :--- |
| [![Events dashboard with city, category and price filters](docs/media/discover.jpg)](docs/media/discover.jpg) | [![Circular stadium map with two selected seats](docs/media/stadium.jpg)](docs/media/stadium.jpg) |
| **Manage individual passes** | **Run the event** |
| [![Separate print, QR and cancellation actions on each ticket](docs/media/tickets.jpg)](docs/media/tickets.jpg) | [![Organizer sales, holds, occupancy and event controls](docs/media/admin.jpg)](docs/media/admin.jpg) |

</details>

![Mobile event discovery and individual tickets for a group reservation](docs/media/mobile.jpg)

## Run locally

Start Docker Desktop with Linux containers, then run the commands below from the repository root. Docker Compose builds the application. The Windows launcher generates private credentials on first use and waits for the API to start.

**Windows · PowerShell**

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\start.ps1
```

<details>
<summary><strong>macOS or Linux</strong></summary>

```bash
python3 scripts/setup.py
docker compose --profile monitor up --build -d
```

Wait for the events page to load before registering.

</details>

| Open | Try this |
| :--- | :--- |
| [SightLine](http://localhost:8080) | Create a customer account with a test address. |
| [Mailpit](http://localhost:8025) | Find the registration code. After booking, open the attached QR tickets. |
| [Grafana](http://localhost:3100/d/sightline) | Watch request rate, p95 latency, cache hits and pending notifications. |
| [Prometheus](http://localhost:9095/targets) | Check that the application metrics target is up. |

<details>
<summary><strong>Try the full booking flow, including admin check-in</strong></summary>


1. Choose a match, select two available seats and preview the second seat. Hold the pair, reload the page and confirm the restored reservation.
2. Open **My tickets**. Download one QR pass and keep the other ticket available for cancellation.
3. In a separate browser profile, sign in with `ADMIN_EMAIL` and `ADMIN_PASSWORD` from your local `.env`. Enroll `ADMIN_TOTP` as a time-based authenticator key and enter the six-digit code when prompted.
4. In **Admin → Scan entry**, choose the same show, load the downloaded ticket and confirm admission. Scan it again to see the duplicate rejected. The customer can still cancel the other ticket before showtime.

</details>

> [!IMPORTANT]
> Keep `.env` private. The defaults use Mailpit and `PAYMENT_MODE=DEMO`. No money moves. External SMTP is optional. Razorpay capture and refund handling were tested with simulated provider responses. Merchant sandbox and live transactions remain unverified.

Stop the stack with `docker compose --profile monitor down`. Keep the database volume and original `.env` when upgrading. Back up existing data before applying migrations.

## Booking design

A customer can hold **one to eight places** for up to ten minutes, shortened if the show starts sooner. If one seat is taken, the entire hold rolls back. PostgreSQL commits the bookings, ticket records and notification outbox entries in one transaction.

```mermaid
flowchart TD
    UI["Customer and organizer screens"] --> API["Spring Boot API"]
    API -->|Cache and expiring locks| R[("Redis")]
    API -->|Reservations and admission| DB[("PostgreSQL")]
    DB -->|Outbox| Relay["Event relay"]
    Relay --> K["Kafka"]
    K --> Inbox["Inbox consumer"]
    Inbox -->|Store once per event| DB
    Inbox -->|Delivery failure| Retry["Retry topics"]
    Retry --> Inbox
    Retry -->|Attempts exhausted| DLT["Dead-letter topic"]
    DB -->|Pending tickets| Worker["Ticket email worker"]
    Worker --> SMTP["Mailpit or SMTP provider"]
    style API fill:#292342,color:#fff,stroke:#292342
    style DB fill:#136f68,color:#fff,stroke:#136f68
    style R fill:#c53e32,color:#fff,stroke:#c53e32
```

### Two customers, one shared seat

Suppose one customer wants H6 and H7 while another wants H7 alone. Both may have seen H7 as available in a cached seat map.

| Stage | What protects the booking |
| :--- | :--- |
| **Hold** | Redis attempts a short-lived lock per seat. The service locks PostgreSQL rows in a consistent order and checks current ownership. If H7 is unavailable, the group request rolls back and H6 stays free. |
| **Confirm** | The server checks the owner, hold ID and database time. A partial unique index permits only one active booking per show and seat. Retrying a successful confirmation returns the existing booking. |
| **Deliver** | The Kafka relay retries unpublished events after broker recovery. A separate worker sends ticket attachments over SMTP. Neither network call holds up the booking transaction. |
| **Admit or cancel** | The gate accepts the current ticket revision once. Admission and cancellation serialize on the ticket row. A reschedule invalidates the old QR and issues a replacement. |

[Reservation code](src/main/java/dev/sightline/Reservations.java) · [Admission code](src/main/java/dev/sightline/Admissions.java) · [Database constraints](src/main/resources/db/migration/) · [HTTP endpoints](docs/ARCHITECTURE.md#http-interface)

## Test results

### What happens when 1,000 customers want the same seat?

**One customer booked it. The other 999 received HTTP 409.** The test retried the winning confirmation and checked the database for duplicate tickets.

| Synthetic customers | Available seats | Confirmed | Conflicts | Duplicate bookings |
| ---: | ---: | ---: | ---: | ---: |
| 1,000 | 1 | 1 | 999 | 0 |
| 5,000 | 100 | 100 | 4,900 | 0 |

The [HTTP contention test](src/test/java/dev/sightline/BookingStressTest.java) used **64 concurrent workers** with distinct customer sessions and a raised loopback request quota. The v2.10.0 Java run passed all 21 tests, including integration and stress checks.

### How much faster were cached seat maps?

In a local k6 comparison at roughly **550 availability reads per second**, p95 latency fell from **5.03 ms to 2.12 ms**. Both runs used the same indexes and the same 96-seat show.

![Seat map p95 fell from 5.034 milliseconds without caching to 2.120 with caching.](docs/media/latency.jpg)

<details>
<summary><strong>Compare the raw k6 results</strong></summary>

| Seat-map reads | [Cache off](docs/results/uncached.json) | [Cache on](docs/results/cached.json) |
| :--- | ---: | ---: |
| Requests | 16,501 | 16,501 |
| Mean latency | 1.753 ms | 0.874 ms |
| p95 latency | 5.034 ms | 2.120 ms |
| Failed checks / dropped iterations | 0 / 0 | 0 / 0 |

</details>

These measurements cover local read traffic. Purchase throughput and production latency require separate benchmarks.

<details>
<summary><strong>Reproduce the tests and review failure recovery</strong></summary>

Run from the project root after setup. The first command creates an isolated test stack. The second reads seat availability from the running application.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\stress.ps1
docker compose --profile load run --rm -e RATE=550 -e DURATION=60s k6
```

| Interruption | Observed recovery |
| :--- | :--- |
| Redis paused | PostgreSQL preserved exclusive ownership of the seat. |
| Application restarted | The customer signed in again and recovered the active hold. |
| Kafka paused | Confirmation succeeded. The queued notification arrived after Kafka resumed. |

See [reproduction details](docs/TESTING.md) for the warm-up and cache comparison. Follow the [isolated recovery drill](docs/OPERATIONS.md) before pausing services.

</details>

## Engineering notes

| Topic | Guide |
| :--- | :--- |
| Java 21, Spring Boot, PostgreSQL, Redis and Kafka | [Architecture and API](docs/ARCHITECTURE.md) |
| Email OTP, authenticator MFA, authorization and dependency scanning | [Security review](docs/SECURITY.md) |
| SMTP delivery, demo checkout, Razorpay verification and refunds | [Payment and email setup](docs/PAYMENTS.md) |
| Docker Compose, Grafana, Prometheus and recovery | [Local operations](docs/OPERATIONS.md) |
| Regression fixes, trade-offs and known limits | [Bug review](docs/BUGS.md) |
| Three.js, jsQR, fonts, icons and event photography | [Asset credits](docs/CREDITS.md) · [jsQR license](docs/jsQR-LICENSE.txt) |

**Deployment scope.** The local stack runs one PostgreSQL instance and one Kafka broker. Before accepting real payments, validate provider callbacks and reconciliation, test backups and restore, and review production access controls.

---

Built by [Amit Hota](https://github.com/Amithota05) · [Releases](https://github.com/Amithota05/SightLine/releases) · [Issues](https://github.com/Amithota05/SightLine/issues)
