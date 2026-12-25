# Bug review and failure cases

This project was built from a specification. The table separates issues reproduced during development from failure scenarios covered by tests and design review. It does not imply that every scenario previously existed as a defect.

## Version 2 findings and regression checks

| Finding | Change | Check |
| --- | --- | --- |
| The old home screen skipped event choice and selected F6 | Separate discovery, details and seats. Start with an empty selection. Restore only a deliberate live hold. | Browser checks for zero seats on login and no selected seat or viewer on initial map load |
| The shared organizer key exposed privileged operations to a browser workflow | Replace the key with credentialed admin accounts, required TOTP and server-side role checks | Customer event and review requests returned 403. Replayed authenticator code was refused |
| A static QR transfer could be mistaken for confirmed payment | Keep a review queue. Disable the free confirmation path in paid modes | Disposable UPI test, no money moved |
| A late or duplicated payment could issue an invalid ticket | Check the signed amount, order and lease. Route late money to refund review | Signed fixture tests covered duplicate, modified, mismatched and late messages |
| An early API check returned a request parsing error before it checked the user's role | Check protected routes before controller data binding, then authorize each action | Anonymous holds and unauthorized event creation now return 401 and 403 |
| A file extension does not establish image content | Verify the decoded format, check dimensions and re-encode the image | A fake PNG was refused. A real JPEG produced an event poster |
| An old session or copied recovery link could retain access | Revoke sessions and consume the recovery digest atomically | SMTP and browser checks confirmed single-use reset and invalidation |
| The earlier dependency set matched public advisories | Upgrade Spring Boot, Kafka, compression libraries and frontend dependencies | See the scoped results in SECURITY.md |

## Earlier issues found while building

| Finding | Change | Check |
| --- | --- | --- |
| The initial Mockito configuration failed on a JVM that disallowed agent attachment | Use Mockito's subclass mock maker for these non-final classes | Full Maven verification passed |
| A workspace variable called BASE made k6 send paths without an HTTP origin | Use BASE_URL and an explicit loopback default | Both measured runs received complete seat maps |
| An initial run exhausted available load workers and dropped two uncached iterations | Raise the preallocated pool from 50 to 150, prime the endpoint and repeat both configurations with the same settings | Both final runs had zero dropped iterations |
| Front-row projections could crop the top of the cinema screen, and geometry near the camera could be clipped | Aim the camera vertically and skip seats crossing the near plane | The browser rendered all 192 seat and mode combinations without a script error |
| A second tab could keep a stale countdown after another tab finished the hold | Reconcile the active lease during visible map refreshes and discard late map responses | Code review plus refresh test. A simultaneous two-tab race remains a manual check |
| An expired show could leave an old selection on screen | Re-fetch the catalog on a missing map and clear the seat selection when no upcoming shows remain | Code review |

## Regression scenarios across both versions

The separate Redis and Kafka outage drills were run on version 1. Version 2 also exercises lost lease keys, SQL-only contention, inbox deduplication and Kafka dead-letter processing in its automated suite.

| Failure case | Protection | Evidence |
| --- | --- | --- |
| Multiple buyers choose the last seat | Redis NX lease, locked seat row and partial unique index | 64 contenders, one hold |
| Redis disappears during a hold | PostgreSQL keeps the lease and owner | Deleted the key, second customer was rejected |
| Redis is bypassed altogether | Same SQL locking and uniqueness constraints | 32 concurrent attempts, one sale |
| Redis server is offline | Cache and lock exceptions fall back to PostgreSQL | HTTP smoke flow passed while Redis was stopped |
| Browser repeats confirmation | Same lease UUID identifies the booking | 16 simultaneous confirmations, one booking and one confirmation event |
| Old customer releases the next buyer's lock | Lua compares the owner token before deleting | Expired-token test left the new Redis key intact |
| Expired lease submitted before cleanup | Database time is rechecked after the seat lock | Forced expired timestamp, confirmation rejected |
| Same account hoards multiple seats | Account lock serializes active-hold checks | Second simultaneous live lease rejected |
| Customer accesses someone else's booking | Queries bind owner and booking or lease ID | Wrong customer could neither confirm nor cancel |
| Cancelled booking comes back on confirmation retry | Replay requires an active booking | Retry rejected, cancelled seat resold |
| Two cancellations both trigger side effects | Conditional update and transaction | Second cancellation returned a conflict |
| Reschedule races with confirmation | Exclusive schedule lock against shared locks | Eight races ended without an active ticket for an obsolete revision |
| Organizer overwrites another organizer's change | Match expected revision | Stale request rejected |
| Reschedule partially commits | One transaction covers date, tickets, holds and outbox | Forced rollback preserved original history and removed the unsent change |
| Cancelled tickets are replaced | Reissue query filters active bookings | Cancelled booking had zero live tickets |
| Old hold survives a date change | Clear holds, version Redis keys, verify revision | Old token and stale selection rejected. New revision accepted |
| Outbox publication fails | Mark sent only after broker acknowledgement | Paused Kafka, observed deferred sends, resumed it and received the expected inbox entries |
| Duplicate Kafka delivery | Unique notification event ID | Replaying the reschedule event left the count unchanged |
| Invalid message retries forever | Bounded retries then dead-letter topic | Consumer observed the test UUID on the DLT |
| Mixed-case duplicate accounts and stale availability hints | Normalize identity, invalidate cache and enforce unique indexes | Smoke flow checked both fields before and after registration |
| Form checks bypassed or passwords differ | Server repeats policy and confirmation checks | Unit, API and browser checks passed |
| Anonymous visitor attempts a purchase or organizer change | Check authenticated account and admin role | API checks returned 401 and 403 |

## Remaining limitations

- Live merchant checkout, actual bank settlement, provider callback delivery and real refunds were not exercised. Razorpay refunds require admin submission. Reconcile ambiguous transfers manually. The customer support inbox and phone must be configured by the organizer.
- Hosted orders can outlive a seat lease. A correctly matched late capture goes to refund review. Unmatched payments and reports without a reference require manual reconciliation.
- The generated admin email is for local testing. A lost MFA device requires access to a protected backup. There is no self-service MFA bypass. 
- If the local catalog ages out, the admin can publish new dates as new events. All event types use the same fictional seat map. There is no gate-scanning hardware integration.


- Redis cache fills can race with invalidation. A stale map may briefly show an unavailable seat. Map entries expire two seconds after filling. A failed unlock can also block a seat until its Redis TTL runs out. The database remains authoritative. Identity hints have a 30-second TTL.
- A stale browser tab may take a polling cycle to update. A sleeping computer or slow network can skew the displayed countdown. Only the server decides whether a hold is valid.
- Availability hints intentionally reveal whether a username or email is registered. The IP limiter falls back to per-process counters during Redis outages. Use fictitious data. A public deployment should revisit this disclosure, review previously unverified accounts, harden request limits and provide an audited recovery procedure for lost authenticators.
- Local Compose uses HTTP on loopback and plaintext internal networking. Public use requires TLS, secure cookies, managed secrets, service authentication and infrastructure hardening.
- One Kafka broker and one PostgreSQL instance are single points of failure. The outbox retries transient publication failures. Permanent broker data loss after acknowledgement, failover, backups and multi-region recovery have not been tested.
- The outbox relay publishes serially and the reschedule transaction touches every active booking. Scale testing is needed for larger venues. Stadium maps use circular sections and previews use simulated geometry. Notification and outbox history need retention policies for sustained operation.
- The test suite covers the listed scenarios. It cannot prove universal consistency, guarantee zero defects or establish a production service level.

## Version 2.6 review

| Risk or regression | Change | Check |
| --- | --- | --- |
| The earlier email-only path could conflict with password-first login | Removed the login purpose and endpoint. A session-bound nonce follows the password check | Invalid email-code purpose rejected. Second browser cannot complete the first browser's challenge |
| Login form showed authenticator to all users | Render the second screen only after a successful password check for enrolled users | Browser journeys for ordinary customers, enrolled customers and admin |
| New booking flow still assumed eight rows | Generate inventory from the per-show capacity and draw the rows present | Partial row, theatre, cinema, sports and general admission checks |
| Ground reservations could expose internal labels | Return aggregate availability, show GA on passes and use general admission in messages | Browser, service and concurrent capacity tests |
| An archive could race a hold or detach sold tickets | Exclusive show lock and checks for holds, live tickets and unresolved payments | Rejected deletion while held, verified archive after release |
| Extra cinema showtimes could overlap | Check screen and duration in one transaction under a venue lock | Duplicate slot rejected |
| Cross-account payment reference deletion | Owner predicate and PostgreSQL policy on preferences | Other account received 404 |
| Tests requested a second reset during cooldown | Use an independent enrolled fixture | Repeated HTTP smoke tests passed with cooldown intact |

## 2.10 regression review

- A mobile SVG inherited the small navigation icon height. The stadium now uses its own sizing and a section selector.
- A foreign order returned a different error from a missing hold. Both now return 404.
- A scan racing cancellation could invalidate an admitted ticket. The writes now serialize on the ticket row.
- An ongoing show disappeared from discovery at its start time. The organizer can access its gate until the scheduled end.
- Concurrent price changes could invalidate a displayed total. An edition check and an exclusive show lock protect the price update. The organizer cannot change a price during a live hold.
- The gate checks the event, revision, cancellation and admission state. QR images act as bearer passes. The first valid scan wins even if someone copied the code. No identity check or configurable gate opening time is included.
