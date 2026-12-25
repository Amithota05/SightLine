# Architecture and API

Sightline keeps the booking transaction synchronous. A customer receives a successful response once PostgreSQL has committed the booking, ticket and outbox entry. Kafka delivers the confirmation to the customer's inbox asynchronously.

```mermaid
flowchart TD
    Client["Seat map and viewer"] --> API["Spring MVC"]
    API --> Redis["Redis locks and cache"]
    API --> DB["PostgreSQL"]
    DB --> Relay["Outbox relay"]
    Relay --> Events["Kafka events"]
    Events --> Consumer["Inbox consumer"]
    Consumer --> DB
    Consumer --> Retries["Retry topics"]
    Retries --> Consumer
    Retries --> DLT["Dead-letter topic"]
```

## Follow one seat

1. **Browse.** A cache miss queries one event and joins seats to active bookings. The two-second Redis entry stores only public availability. The browser polls every 6.5 seconds while visible. The projection runs locally and has no separate API call.
2. **Hold.** The browser submits the show, seat label and schedule revision. Redis attempts a single SET with NX and expiry. Its value is a random hold UUID. PostgreSQL takes a shared show lock, locks the customer's account, then locks the seat row for update. It checks the date, schedule revision, existing leases and active bookings. The database records the holder, UUID and deadline. The earlier of the configured TTL or show start wins.
3. **Confirm.** The server resolves the token for the signed-in account and locks the same show and seat. It checks the current owner, token and database time, copies the database price, inserts the booking, issues a ticket and writes one outbox row. It clears the hold in that transaction. The hold UUID becomes the booking ID. A retry returns the existing active booking. The ticket UUID is independent.
4. **Release or expire.** A Lua compare-and-delete protects another customer's newer Redis key. Past deadlines are treated as free on reads and overwritten on the next successful hold. The app does not need a periodic job to free seats.
5. **Cancel.** An owner can cancel before start. The booking gets a cancellation timestamp, its ticket is revoked, and a notification is enqueued atomically. Retaining the booking preserves history. A partial unique index on active bookings lets another customer buy the same seat.
6. **Reschedule.** An exclusive show lock serializes schedule changes against confirmation and cancellation. The organizer must submit the revision they saw. A successful change increments it, clears outstanding leases and replaces every active ticket. The old Redis keys include the previous revision. They expire without blocking the new schedule. Cancelled bookings retain their history.

PostgreSQL has separate constraints for one active booking per show and seat, one active ticket per booking and one ticket per booking revision. A database outage prevents new sales. The app never completes a booking using Redis alone.

## Message delivery

The scheduled relay claims one unsent outbox row at a time using `FOR UPDATE SKIP LOCKED`. It publishes the opaque event ID to `sightline.events` and records the send time after acknowledgement. Another relay can skip the claimed row. A crash between acknowledgement and commit can duplicate a message. The inbox uses the event ID as its primary key and inserts with `ON CONFLICT DO NOTHING`. The consumer loads the message text from PostgreSQL, so the database and event history must be retained together.

A failed publish stays in the outbox. A failed consumer gets three delayed attempts on retry topics numbered 0, 1 and 2, then the record goes to `sightline.events-dlt`. Operators can inspect that topic. There is no automatic dead-letter replay. Delivery may be out of order, so notifications sort by occurrence time and My tickets always reads current database state.

## HTTP interface

All paths below are relative to `/api`. First GET /api/csrf and keep the returned session cookie. Send its token in X-CSRF-Token on every browser write. Only the dedicated signed webhook uses a different authorization mechanism. Send JSON except for poster uploads. Completed registration and login set a 24-hour, HTTP-only, SameSite Strict session cookie. The database stores a digest of the session token. The API serves the UI on the same origin. There is no cross-origin allowance.

| Method and path | Request or result |
| --- | --- |
| GET /events | Future events with ID, start and revision |
| GET /events/{id}/seats | Public seat map with label, price, state and show revision |
| POST /availability | `{"field":"username","value":"alex"}` or field `email` |
| POST /email-code | email, purpose (register or reset), username for registration |
| POST /register | username, email, password, confirm and emailCode |
| POST /login | The email field accepts either username or email. Submit password too. Returns the user or a three-minute challenge |
| POST /login/verify | The same session submits nonce (the returned challenge) and otp. Only successful verification signs in an enrolled account |
| POST /mfa/disable | Current password and authenticator code. Customers only |
| GET or POST /methods · DELETE /methods/{id} | Customer references with an owner policy. Body contains kind and hint |
| POST /admin/events/{id}/edit | Update title, description, age and language with edition check |
| DELETE /admin/events/{id} | Archive one unused show. Pass revision and edition in the query string |
| GET /me · POST /logout | Read or revoke the current session |
| GET /holds | Restore the account's live lease and remaining milliseconds |
| POST /holds | `{"showId":1,"labels":["F6","F7"],"revision":1,"edition":1}` or use `"labels":["GA"],"quantity":2` for standing passes. The legacy label field still works. |
| GET /tickets/{booking}/pass | Owner-only ticket PNG |
| POST /admin/scan | Single check-in using showId and ticketId |
| GET /admin/ongoing | Shows in progress with active gates |
| POST /admin/events/{id}/price | Base price in INR and current edition |
| POST /checkout/{id}/verify | Verify a checkout payment and signature |
| POST /admin/refunds/{id} | Submit one queued Razorpay refund |
| DELETE /holds/{id} | Release the current user's hold |
| POST /holds/{id}/confirm | DEMO only. Confirm once or recover the active booking |
| GET /bookings | Account history and latest ticket for each booking |
| POST /bookings/{id}/cancel | Cancel an upcoming booking by booking ID |
| GET /notifications | Latest 50 messages for this account |
| POST /notifications/{id}/seen | Mark a single message seen |
| POST /admin/events/{id}/reschedule | Requires an admin session. Send `startsAt` as a future ISO-8601 instant and `revision` as an integer |

Expect 400 for invalid input, 401 for missing sessions, 403 for insufficient permissions or a missing CSRF token, 404 for unknown or inaccessible records, 409 for a booking conflict, 429 for excessive identity checks and 503 for transient database errors. If a confirmation response is lost, look up the booking or repeat the same confirmation. Avoid starting a second purchase until you know the outcome.

## Additional API routes

| Method and path | Purpose |
| --- | --- |
| GET /config · GET /csrf | Public payment mode and support contacts, or CSRF token |
| POST /reset | email, emailCode, password, confirm and otp if enrolled. Revokes every session |
| POST /profile · POST /password · POST /sessions/revoke | Edit name and city, update password, revoke other sessions |
| POST /mfa/start · POST /mfa/enable | Reauthenticate and verify the new authenticator code |
| GET /saved · POST or DELETE /saved/{show} | List and maintain the customer's saved events |
| POST /admin/events · GET /admin/stats | Publish shows with inventory and review active ticket counts |
| POST /admin/posters · GET /posters/{id} | Multipart file upload for admins, public retrieval as JPEG |
| POST /checkout/{hold} · GET /upi.png | Start a paid checkout or retrieve the configured payee code |
| POST /payments/{id}/reference · GET /payments | Submit a bank reference and list account payments |
| GET /admin/payments · POST /admin/payments/{id}/{action} | Review queue. Actions are approve, reject and refunded |
| POST /hooks/razorpay | Raw JSON authenticated with X-Razorpay-Signature |

## Seat viewer

The two aisles follow columns 3 and 9. Rows rise by 19 cm and advance 1.06 m. After a seat click, the optional viewer loads a Three.js auditorium. A perspective camera is positioned at the seat's eye height and aimed at the stage. Dragging changes camera yaw and pitch. Zoom changes the field of view. Cinema mode uses a wider screen, while concert mode adds lighting, trusses, speakers and a stage. Browser resources are released when the dialog closes.

If WebGL is unavailable, a Canvas pinhole projection uses the same row and aisle model. Both views use fictional dimensions and cannot predict real obstructions. Numbered inventory supports up to 26 rows of 12, including a partial final row. Stadium seats are placed on rings of up to 72 places. The WebGL camera follows the same angular position. An open ground supports 1–999 general passes. The API returns a count instead of numbered seats and expects GA in the hold request. PostgreSQL allocates an internal inventory unit with FOR UPDATE SKIP LOCKED. Ticket and notification views hide the internal identifier.

Each showtime is a separate event row. Movie slots are grouped by title, venue and language in the client. A venue advisory lock serializes checks for overlapping movie times. Include the screen name in the venue when a multiplex has several screens. Edits have an edition counter distinct from the scheduling revision. An archive retains history and refuses active bookings, live holds and unresolved payments.
