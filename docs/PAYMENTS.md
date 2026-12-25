# Demo checkout

Version 2.6.0 fixes Compose checkout to DEMO, including when an older .env has a different setting. Hold and confirm a reservation without transferring money. Use dummy data. Do not bring a deployment with unsettled real transactions into this demo.

Customer profiles can store a UPI ID or card type and last four digits. These private display references have an owner policy and a limit of eight per customer. No full card number, expiry, PIN, CVV or payment authorization is collected. A usable saved card would require provider tokenization.

Earlier gateway adapters and synthetic signature tests remain in the source for future work. Payment verification and refund processing are outside this release. No real merchant accounts or funds were used.
