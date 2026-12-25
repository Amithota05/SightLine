ALTER TABLE accounts
 ADD COLUMN role text NOT NULL DEFAULT 'CUSTOMER' CHECK (role IN ('CUSTOMER','ADMIN')),
 ADD COLUMN display_name text NOT NULL DEFAULT '',
 ADD COLUMN city text NOT NULL DEFAULT '',
 ADD COLUMN mfa_secret text,
 ADD COLUMN pending_secret text,
 ADD COLUMN last_step bigint NOT NULL DEFAULT -1;

CREATE TABLE reset_codes(
 digest text PRIMARY KEY, account_id uuid UNIQUE NOT NULL REFERENCES accounts,
 expires_at timestamptz NOT NULL
);

CREATE TABLE artwork(
 id uuid PRIMARY KEY, bytes bytea NOT NULL CHECK(octet_length(bytes)<=3000000)
);
CREATE SEQUENCE show_ids START 100;
ALTER TABLE shows
 ADD COLUMN category text NOT NULL DEFAULT 'Music',
 ADD COLUMN description text NOT NULL DEFAULT '',
 ADD COLUMN language text NOT NULL DEFAULT 'English',
 ADD COLUMN minutes integer NOT NULL DEFAULT 120,
 ADD COLUMN poster text NOT NULL DEFAULT 'stage',
 ADD COLUMN age text NOT NULL DEFAULT 'All ages',
 ADD COLUMN base_price integer NOT NULL DEFAULT 699;
UPDATE shows SET description='A guitar-led night of indie rock, intimate acoustic sets and a full-band finale. Doors open 45 minutes before the first act.',poster='afterglow',age='16+' WHERE id=1;
UPDATE shows SET description='An astronaut hears a familiar voice on the far side of the moon. A science-fiction feature followed by a short discussion.',category='Movies',poster='lunar',age='13+' WHERE id=2;
UPDATE shows SET description='Three live electronic sets bring a garden of lights to the dance floor. Doors open at 6 PM.',poster='bloom',age='18+' WHERE id=3;
INSERT INTO shows(id,title,venue,kind,starts_at,category,description,language,minutes,poster,age,base_price)
SELECT id,title,venue,kind,((current_date+d)+t::time) AT TIME ZONE 'Asia/Kolkata',category,description,lang,mins,art,age,price
FROM (VALUES
(4,'Off Script','The Attic, Bengaluru','Live',2,'20:00','Comedy','Four comics, a bowl of audience suggestions and absolutely no prepared material. Arrive early to add a prompt.','English & Hindi',90,'comic','18+',499),
(5,'The Last Crossing','Saffron Cinema, Chennai','Cinema',4,'18:30','Movies','Two friends take the long way home through the mountains in this quiet road movie. With English subtitles.','Tamil',135,'road','13+',299),
(6,'Clay & Coffee','Studio Nine, Mumbai','Live',3,'11:00','Workshops','Shape a pair of cups with a local potter. All clay, firing and a cup of filter coffee are included. No experience needed.','English',150,'clay','12+',899),
(7,'Midnight Frequency','Pulse Room, Delhi','Live',5,'21:00','Music','A vinyl-only night of house and disco, from slow grooves to the final floor-filler.','Instrumental',180,'mix','18+',799),
(8,'Behind the Curtain','Kala House, Bengaluru','Live',6,'19:30','Theatre','A backstage mix-up turns opening night into a comedy of mistaken identities. One interval.','Kannada',110,'stage','All ages',349),
(9,'Table for Twelve','The Courtyard, Mumbai','Live',8,'18:00','Food','Watch a chef build a seasonal menu and enjoy a guided tasting. Contact the organizer about allergies before booking.','English',100,'table','16+',1299),
(10,'Blue Hour','Marina Screens, Chennai','Cinema',10,'16:30','Movies','An intimate documentary about the lives of coastal fishing families across a single monsoon.','Tamil & English',95,'ocean','All ages',249),
(11,'Unplugged Sundays','The Listening Room, Pune','Live',12,'18:00','Music','An acoustic showcase with original songs and stories from independent musicians.','Hindi & English',100,'studio','All ages',599),
(12,'The Art Walk','Frame Gallery, Delhi','Live',15,'10:30','Workshops','A guided look at contemporary art followed by a hands-on composition workshop. All materials provided.','English',120,'art','All ages',449),
(13,'A Little Too Honest','Junction, Pune','Live',17,'20:00','Comedy','A stand-up special about flatmates, office life and the family group chat.','Hindi',75,'laugh','18+',549)
) v(id,title,venue,kind,d,t,category,description,lang,mins,art,age,price);
INSERT INTO seats(show_id,label,price)
SELECT id,chr(65+r)||n, base_price+CASE WHEN r<2 THEN 800 WHEN r<5 THEN 300 ELSE 0 END
FROM shows CROSS JOIN generate_series(0,7) r CROSS JOIN generate_series(1,12) n WHERE id BETWEEN 4 AND 13;
CREATE INDEX show_browse ON shows(starts_at,category);
CREATE TABLE saved(account_id uuid REFERENCES accounts,show_id int REFERENCES shows,PRIMARY KEY(account_id,show_id));
CREATE TABLE payments(
 id uuid PRIMARY KEY,account_id uuid NOT NULL REFERENCES accounts,show_id integer NOT NULL REFERENCES shows,
 label text NOT NULL,amount integer NOT NULL CHECK(amount>0),expires_at timestamptz NOT NULL,
 method text NOT NULL CHECK(method IN ('RAZORPAY','UPI')),
 status text NOT NULL CHECK(status IN ('PENDING','REVIEW','PAID','REFUND_DUE','REJECTED','REFUNDED')),
 order_id text UNIQUE,provider_id text UNIQUE,utr text,reviewer uuid REFERENCES accounts,
 created_at timestamptz DEFAULT now()
);
CREATE UNIQUE INDEX unique_verified_utr ON payments(utr) WHERE status IN ('PAID','REFUND_DUE','REFUNDED');
CREATE INDEX payments_owner ON payments(account_id,created_at DESC);
CREATE INDEX payments_review ON payments(status,created_at);

-- A pooled connection never retains the prior transaction's principal.
CREATE FUNCTION sl_self(owner_id uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT current_setting('sightline.scope',true) IN ('service',owner_id::text)
$$;
ALTER TABLE bookings ENABLE ROW LEVEL SECURITY;
ALTER TABLE bookings FORCE ROW LEVEL SECURITY;
CREATE POLICY owned ON bookings USING(sl_self(account_id)) WITH CHECK(sl_self(account_id));
ALTER TABLE tickets ENABLE ROW LEVEL SECURITY;
ALTER TABLE tickets FORCE ROW LEVEL SECURITY;
CREATE POLICY owned ON tickets USING(EXISTS(SELECT FROM bookings WHERE id=booking_id));
ALTER TABLE saved ENABLE ROW LEVEL SECURITY;
ALTER TABLE saved FORCE ROW LEVEL SECURITY;
CREATE POLICY owned ON saved USING(sl_self(account_id)) WITH CHECK(sl_self(account_id));
ALTER TABLE notifications ENABLE ROW LEVEL SECURITY;
ALTER TABLE notifications FORCE ROW LEVEL SECURITY;
CREATE POLICY owned ON notifications USING(sl_self(account_id)) WITH CHECK(sl_self(account_id));
ALTER TABLE payments ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments FORCE ROW LEVEL SECURITY;
CREATE POLICY owned ON payments USING(sl_self(account_id)) WITH CHECK(sl_self(account_id));
