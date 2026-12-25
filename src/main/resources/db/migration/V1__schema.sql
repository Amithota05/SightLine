CREATE TABLE accounts (
  id uuid PRIMARY KEY,
  username varchar(24) UNIQUE NOT NULL CHECK (username = lower(username)),
  email varchar(254) UNIQUE NOT NULL CHECK (email = lower(email)),
  password_hash text NOT NULL
);
CREATE TABLE sessions (
  digest text PRIMARY KEY,
  account_id uuid NOT NULL REFERENCES accounts,
  expires_at timestamptz NOT NULL
);
CREATE INDEX sessions_expiry ON sessions(expires_at);

CREATE TABLE shows (
  id int PRIMARY KEY,
  title text NOT NULL,
  venue text NOT NULL,
  kind text NOT NULL CHECK (kind IN ('Live','Cinema')),
  starts_at timestamptz NOT NULL,
  revision int NOT NULL DEFAULT 1
);
CREATE TABLE seats (
  show_id int REFERENCES shows,
  label varchar(4),
  price int NOT NULL CHECK (price > 0),
  hold_id uuid UNIQUE,
  holder uuid REFERENCES accounts,
  hold_until timestamptz,
  PRIMARY KEY(show_id,label),
  CHECK (num_nonnulls(hold_id,holder,hold_until) IN (0,3))
);
CREATE INDEX seats_by_holder ON seats(holder,hold_until) WHERE holder IS NOT NULL;
CREATE TABLE bookings (
  id uuid PRIMARY KEY,
  account_id uuid NOT NULL REFERENCES accounts,
  show_id int NOT NULL,
  label varchar(4) NOT NULL,
  price int NOT NULL,
  booked_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  cancelled_at timestamptz,
  FOREIGN KEY(show_id,label) REFERENCES seats
);
CREATE UNIQUE INDEX one_active_booking ON bookings(show_id,label) WHERE cancelled_at IS NULL;
CREATE INDEX user_history ON bookings(account_id,booked_at DESC);
CREATE TABLE tickets (
  ticket_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  booking_id uuid NOT NULL REFERENCES bookings,
  starts_at timestamptz NOT NULL,
  revision int NOT NULL,
  revoked_at timestamptz,
  UNIQUE(booking_id,revision)
);
CREATE UNIQUE INDEX one_live_ticket ON tickets(booking_id) WHERE revoked_at IS NULL;
CREATE TABLE outbox (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  booking_id uuid NOT NULL REFERENCES bookings,
  kind text NOT NULL,
  message text NOT NULL,
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  sent_at timestamptz
);
CREATE INDEX pending_events ON outbox(created_at) WHERE sent_at IS NULL;
CREATE TABLE notifications (
  event_id uuid PRIMARY KEY REFERENCES outbox,
  account_id uuid NOT NULL REFERENCES accounts,
  message text NOT NULL,
  occurred_at timestamptz NOT NULL,
  seen boolean NOT NULL DEFAULT false
);
CREATE INDEX inbox ON notifications(account_id,occurred_at DESC);
