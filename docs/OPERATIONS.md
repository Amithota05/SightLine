# Local operations

From the project root, use the Windows launcher in the README. On an already configured stack, run `docker compose --profile monitor up --build -d`. The API publishes a separate internal Actuator port 9091, available to the Compose monitoring network. Scrapes happen every five seconds. Allow about a minute for rate panels after generating traffic.

| Tool | Local address | Purpose |
| --- | --- | --- |
| Sightline | http://localhost:8080 | Customer and admin screens |
| Mailpit | http://localhost:8025 | Private test inbox |
| Grafana | http://localhost:3100/d/sightline | Anonymous read-only local dashboard |
| Prometheus | http://localhost:9095/targets | Confirm the sightline target is up |

The dashboard monitors target health, API throughput, 5xx responses, outbox backlog, p95 latency, seat-map cache hits, active database connections and Java heap. The backlog gauge counts unpublished database records. Delivery to an inbox can take longer. Monitoring data is disposable. Keep the inbox and observability ports on loopback.

## Generate traffic

```powershell
docker compose --profile load run --rm k6
docker compose --profile load run --rm -e SHOW=14 -e CAPACITY=288 -e RATE=200 -e DURATION=20s k6
```

The first request targets the seeded 96-seat show. The second targets cricket. Use a future numbered event with the matching capacity. The load test checks reads only.

## Exercise recovery

Use a local Docker Desktop engine and Python 3.10 or later. This drill needs the test inbox port, so stop the ordinary stack first. The script starts the separate sightline-drill Compose project on 8188 with its own volumes, pauses Redis and Kafka one at a time, resumes each service and stops the drill containers. It intentionally creates synthetic users, one cancelled booking and notification history in the drill database. It preserves volumes. Avoid starting other projects under that name.

```powershell
docker compose --profile monitor down
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\recovery.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File .\start.ps1
```

Redis interruption should leave the seat under SQL protection. Email registration and reset require live Redis. During the Kafka interruption, confirmation should remain idempotent while the outbox retains the message. After resumption the drill checks one inbox entry, cancels the ticket and tests that the other buyer can hold the seat.

If interrupted, use `docker compose -p sightline-drill unpause redis kafka` followed by `docker compose -p sightline-drill down`. Check `docker compose --profile monitor ps` and `docker compose logs --tail 80 app` for startup failures. Keep .env private. Never use down -v on a database you need to keep.
