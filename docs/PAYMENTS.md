# Checkout and email

Keep `PAYMENT_MODE=DEMO` for local testing. Check your existing .env on upgrade because Compose now respects this setting. The payment references in a customer profile are display labels. Never store complete card details or CVVs. Legacy manual UPI mode supports one ticket per checkout.

## Razorpay test mode

Use a dedicated test database and a Razorpay test account. Set PAYMENT_MODE=RAZORPAY, RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET and a separate RAZORPAY_WEBHOOK_SECRET of at least 16 characters in the private .env file. Recreate the app with `docker compose up -d --force-recreate app`. Configure the merchant test webhook at the public HTTPS origin plus `/api/hooks/razorpay` for payment.captured, order.paid, refund.processed and refund.failed. Keep the raw request body unchanged. Never expose the database, broker, monitoring endpoints or Mailpit.

The server prices the group in paise, creates an order, checks the checkout signature with its stored order ID and fetches the payment from the provider. A verified capture for the expected order, INR and exact total can issue the tickets. Signed webhook delivery also handles a closed checkout tab. A late capture queues a full refund. Cancelling one eligible ticket queues a partial refund for its original price.

An administrator reviews and submits each refund from the dashboard. A callback can finalize it later. If a request is ambiguous, failed or stuck in SUBMITTING, reconcile it with the merchant dashboard using the payment and refund IDs before taking further action. Automatic resubmission is disabled. Test a successful capture, a cancelled checkout, a duplicate callback, a late payment and a partial refund with test credentials before considering live operation.

## SMTP

By default [Mailpit](http://localhost:8025) receives registration, recovery and ticket emails. For a provider offering authenticated STARTTLS, set SMTP_HOST, SMTP_PORT, SMTP_AUTH=true, SMTP_TLS=true, SMTP_USER, SMTP_PASSWORD and MAIL_FROM to a verified sender. Recreate the app after editing .env. Confirmations and reissues each enqueue one PNG per ticket. The worker retries deferred deliveries at two-minute intervals for up to six attempts before showtime. SMTP acceptance cannot guarantee inbox delivery. A crash after sending can cause a repeat email with the same single-use code. Use My tickets as the source of current passes.
