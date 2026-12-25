CREATE TABLE order_items (
  token uuid PRIMARY KEY, root uuid NOT NULL, account_id uuid NOT NULL REFERENCES accounts,
  position int NOT NULL CHECK(position BETWEEN 0 AND 7),
  expires_at timestamptz NOT NULL, UNIQUE(root,position)
);
CREATE INDEX cart_expiry ON order_items(expires_at);
ALTER TABLE order_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE order_items FORCE ROW LEVEL SECURITY;
CREATE POLICY owner_items ON order_items USING(sl_self(account_id)) WITH CHECK(sl_self(account_id));
ALTER TABLE tickets ADD COLUMN scanned_at timestamptz, ADD COLUMN scanned_by uuid REFERENCES accounts,
 ADD COLUMN mail_due timestamptz, ADD COLUMN attempts integer NOT NULL DEFAULT 0,
 ADD COLUMN emailed_at timestamptz;
CREATE INDEX ticket_delivery ON tickets(mail_due) WHERE revoked_at IS NULL AND emailed_at IS NULL;
CREATE TABLE refunds (
 id uuid PRIMARY KEY, payment_id uuid NOT NULL REFERENCES payments,
 amount integer NOT NULL CHECK(amount>0), state text NOT NULL DEFAULT 'DUE'
 CHECK(state IN ('DUE','SUBMITTING','PENDING','PROCESSED','FAILED','RECONCILE')),
 receipt text UNIQUE, created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX refund_lookup ON refunds(payment_id);
ALTER TABLE refunds ENABLE ROW LEVEL SECURITY;
ALTER TABLE refunds FORCE ROW LEVEL SECURITY;
CREATE POLICY own_refunds ON refunds USING(current_setting('sightline.scope',true)='service' OR EXISTS(SELECT FROM payments WHERE id=payment_id))
 WITH CHECK(current_setting('sightline.scope',true)='service');
INSERT INTO refunds(id,payment_id,amount)
SELECT id,id,amount FROM payments WHERE status='REFUND_DUE' AND method='RAZORPAY';
