# Checkout modes

Select one PAYMENT_MODE per deployment. The app starts in DEMO. Keep keys in the private environment or a managed secrets service. Never put a gateway secret, webhook secret or payment image into the repository. Apply configuration changes with `docker compose up -d --force-recreate app`. Do not switch modes with payments outstanding.

## DEMO

The customer explicitly confirms a test booking. There is no gateway call. The direct confirmation endpoint refuses requests in either money-handling mode.

## Personal UPI QR with bank review

1. Obtain your own variable-amount UPI QR as a clear PNG. Place it at `private/upi.png` alongside the project files. Keep the private directory out of Git. The app reads it through a read-only mount.
2. Set PAYMENT_MODE=UPI. Restart the app. It accepts a readable UPI payment URI and re-renders the code without the uploaded image metadata. Fixed-amount codes are refused. An unreadable or missing QR stops startup in UPI mode.
3. Verify the payee name and VPA on a trusted UPI app before distributing it. Customers see the exact amount in INR, the QR and a field for the 12-digit bank reference. The QR identifies the payee. It cannot prove the amount transferred or the identity of the payer.
4. The customer submits the reference. A pending review creates **no ticket**. The administrator checks the actual credited amount, bank reference and payer in their own bank statement. Screenshots and typed references alone are insufficient. The same account cannot approve its own deposit.
5. Use **Verify deposit** only after matching the bank entry. A timely approval confirms the original seat. If the hold ended, the seat moved or the show was rescheduled, a verified late deposit enters REFUND_DUE. Reject unmatched references. Match each reference only once.
6. Return funds through your bank when required. **Record completed refund** only updates the internal record. It does not transfer money. An unsubmitted reference cannot be automatically reconciled. Ask the customer to submit it from Payments & refunds or contact the organizer.

Manual checking is time-sensitive. Avoid this mode for unattended bookings. Real UPI payments go to the payee encoded by the supplied QR. Never send a UPI PIN or a banking OTP to the organizer.

## Razorpay hosted Checkout

1. Use an authorized merchant account and start with **test** credentials. Set PAYMENT_MODE=RAZORPAY, RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET and a separate random RAZORPAY_WEBHOOK_SECRET of at least 16 characters.
2. Use a publicly reachable HTTPS origin for the application. Configure PUBLIC_URL with no trailing slash and SECURE_COOKIE=true. In the Razorpay dashboard route **payment.captured** and **order.paid** to `https://your-host/api/hooks/razorpay` using the matching webhook secret. Preserve the raw body, content length and X-Razorpay-Signature header. Configure automatic capture or arrange capture within the hold window.
3. The backend obtains the price from the held seat, creates a fixed INR order in paise and reuses its order ID on retries. Only the public key ID, amount and order ID reach the checkout page. The browser opens the official Checkout script. Its success handler returns to payment status and cannot mint a ticket.
4. The server verifies HMAC-SHA256 on the original payload, then matches the order, amount, currency, payment status and capture flag. Redelivery of the same payment is idempotent. Unmatched events are refused. Verify delivery in the provider dashboard.
5. Test a successful payment, abandoned checkout, duplicate event, cancellation and delayed capture in the provider test environment. If the signed event arrives after the lease has expired the order is flagged for refund. Refund the payment externally before marking it refunded in Sightline.

The merchant account determines gateway settlement. A personal static QR is a separate mode. Real merchant credentials were not available during development. No external gateway transaction, settlement or refund was performed. Do not use the fictional inventory for real sales. Replace it, review your terms and cancellation policy, validate contact channels, test the webhook and add operational reconciliation before a live launch.

[Create orders](https://razorpay.com/docs/api/orders/create/) · [Standard Checkout](https://razorpay.com/docs/payments/payment-gateway/web-integration/standard/integration-steps/) · [Webhook validation](https://razorpay.com/docs/webhooks/validate-test/) · [Order events](https://razorpay.com/docs/webhooks/orders/)
