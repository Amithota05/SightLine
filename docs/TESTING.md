# Verification and performance

## 2.10 booking contention

Run `scripts/stress.ps1` using PowerShell after setup. It uses an isolated Compose project, a disposable database and Redis, an embedded Kafka broker and a random local HTTP port. Each synthetic customer gets a distinct authenticated session. The 64 workers reuse CSRF sessions and the test process raises its shared loopback write quota. Production quotas stay unchanged. Registration and external payment processing are outside the timed workload.

| Customers | Seats | Confirmed | HTTP 409 | Confirmation retries | Elapsed |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 1 | 1 | 999 | 1 | 3.42 s |
| 5,000 | 100 | 100 | 4,900 | 100 | 7.95 s |

The local Java 21 run passed all 21 tests with RUN_INTEGRATION and RUN_STRESS enabled. SQL assertions checked unique buyers, seats, issued tickets and cleared holds. These timings include CSRF setup. This test measures contention with 64 workers. The earlier k6 figures cover availability reads.

The local Redis pause, application restart and Kafka pause checks passed using service processes. A mobile Chromium check matched an SMTP attachment in Mailpit to a downloaded QR ticket, decoded that image and rejected repeated admission. The print test intercepts the browser print command. Hardware cameras, printers, external email delivery and live provider transactions were outside this run.

## Email OTP checks

The 2.6.0 integration suite checks the lifetime, cooldown, five-attempt cap, scope, expiry and single use under 16 simultaneous requests. HTTP and browser checks use a disposable Compose stack with the default local Mailpit ports. Leave real SMTP settings unset during these checks. The Compose workflow uses a fresh demo database. Verification here used processes on loopback.

## Environment and results

The application was built and run on a shared Linux host using Java 21, Spring Boot 4.2.1, PostgreSQL 17.12, Redis 8.0.2 and Kafka 4.4.0. The browser checks used Chromium and Playwright. The application tests used a standalone JVM hosting a KRaft test broker. The JUnit tests started a separate embedded broker. Compose pins Redis 7.4. Its configuration was parsed with the Compose CLI. The Docker daemon, native Windows PowerShell and hosted GitHub Actions runners were unavailable for execution.

| Check | Observed result |
| --- | --- |
| Maven verification | 16 passed, 0 failed and 0 skipped. Three unit and thirteen integration tests |
| Concurrent holds | 64 accounts competed for one seat. One hold succeeded. Sixteen confirmations yielded one booking |
| Without Redis locking | 32 customer attempts using a bypassed cache produced one booking |
| Rescheduling | Eight confirmation races left no active ticket on an obsolete date. A forced rollback preserved original tickets |
| Kafka | Retry routing, dead-letter delivery and inbox deduplication passed |
| RLS | An unrelated customer could not see the saved row. No active scope returned zero rows. A cross-account insert was denied |
| Gateway | Synthetic signed capture, altered bytes, amount mismatch, duplicate delivery and late payment state passed. No merchant endpoint was charged |
| Personal QR (historical v2.0 check) | Local non-payable test fixture. Direct confirmation blocked, reference reviewed by a separate admin, approved ticket cancelled and refund recorded |
| Customer browser | Discovery after login, saved events, mobile menu, interactive seat preview, restore after reload, cancellation, profile updates and footer links |
| Admin browser | Separate TOTP step, dashboard layout, sales CSV download, event creation, metadata editing and deletion |
| Password recovery | Mailpit received plain text and HTML codes. Browser reset, prior-session invalidation, replay denial and new login passed |
| Layout | Confirmed no document-width overflow on the dashboard at 320, 360, 390, 700, 768, 880, 1024 and 1280 CSS pixels. Checked additional pages at 390 pixels. No physical devices were used |
| Errors | Unknown server page returned the custom HTML 404. Anonymous and unauthorized route checks returned 401 and 403 |

## Additional 2.6.0 checks

- Twenty-four concurrent general-admission requests competed for two passes. Two succeeded. Further attempts failed after confirmation.
- Playwright exercised the MFA toggle, QR rendering, verification, username login, email login, second-step MFA and deactivation. The browser suite waits for fresh time steps. It also checked general admission, cinema slots, cricket, football and concert viewers and centered cancellation.
- A process-level drill paused Redis and Kafka separately. The second customer could not hold the first customer's seat. Confirmation was idempotent with Kafka paused. After resuming, a single notification appeared and cancellation released the seat. See [the Docker drill](OPERATIONS.md) for reproduction.
- Prometheus 3.5.0 reported up=1. Grafana 12.1.1 provisioned the dashboard and its HTTP API returned the dashboard by UID. PowerShell 7 on Linux parsed the Windows launchers.
- The signed payment fixtures are unit or integration checks of retained adapters. No money moved.

## Read benchmark

k6 1.5.0 requested GET /api/events/1/seats over loopback, checking status 200 and 96 seats. Each mode used a fresh app process, one priming request, ten seconds of warm-up and a 30-second measurement at 550 scheduled requests/s. k6 preallocated 150 virtual users with a maximum of 250. There were no concurrent inventory changes in this benchmark.

| Metric | [Uncached](results/uncached.json) | [Cached](results/cached.json) |
| --- | ---: | ---: |
| Requests | 16,501 | 16,501 |
| Requests/s | 549.97 | 550.00 |
| Mean | 1.753 ms | 0.874 ms |
| Median | 1.071 ms | 0.594 ms |
| p95 | 5.034 ms | 2.120 ms |
| Maximum | 45.365 ms | 32.235 ms |
| Failed checks | 0 | 0 |
| Dropped iterations | 0 | 0 |

Both modes used the same indexes. These timings are one local comparison and depend on host conditions. They do not measure purchase throughput, prove a service level, or demonstrate the original 60% target.

## Reproduction

After starting Compose, these PowerShell commands toggle the app's seat-map cache. The second load run per mode is the measured one. Container network timings will differ from loopback.

```powershell
foreach ($mode in @("false", "true")) {
    $env:CACHE_ENABLED = $mode
    docker compose up -d --no-deps --force-recreate app
    $ready = $false
    for ($i = 0; $i -lt 60; $i++) {
        try {
            $map = Invoke-RestMethod http://localhost:8080/api/events/1/seats
            if ($map.seats.Count -eq 96) { $ready = $true; break }
        } catch { Start-Sleep -Seconds 2 }
    }
    if (-not $ready) { throw "Check docker compose logs app" }
    docker compose --profile load run --rm -e DURATION=10s k6
    docker compose --profile load run --rm -e DURATION=30s k6
}
```

- Java 21 and Maven 3.9 can run `mvn test` for the three standalone unit tests. Integration tests require RUN_INTEGRATION=true, DB_PASSWORD and MFA_KEY. Use a disposable PostgreSQL database named sightline, role sightline with CREATE on the database and no superuser or bypass privileges, plus Redis on localhost. Run `mvn verify`. Tests leave rows in sightline_test and use logical Redis database 14. The CI workflow shows the exact setup.
- For a disposable running DEMO app, run `python scripts/smoke.py` with ADMIN_EMAIL, ADMIN_PASSWORD and ADMIN_TOTP in the process environment. It creates accounts and reschedules event 3. Do not check secrets into source control. An admin code already used in the current 30-second window cannot be used again.
- The optional browser check uses Python 3.11 or newer. Install Playwright with `python -m pip install playwright`, run `python -m playwright install chromium`, then `python scripts/browser.py`. This assumes the original sample catalog, an available D9 seat and DEMO mode. The script creates an account and cancels its test ticket.
- For a manual reset check, request a reset, copy the code from Mailpit, change the password, then try the code a second time. The previous session and reset code should both be invalid.
- To test competing buyers, use separate browser profiles. Select the same seat on both screens and request the hold simultaneously. Only one account should reach checkout. Inspect the booking table from a trusted operator connection if investigating unexpected results.

Test logs can include an intentional consumer error during the dead-letter test. Confirm the final Maven summary. Never run purchase tests against real inventory or live payment accounts.
