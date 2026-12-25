ALTER TABLE shows
 ADD COLUMN layout text NOT NULL DEFAULT 'Hall' CHECK(layout IN ('Hall','Cinema','Stadium','Ground')),
 ADD COLUMN capacity int NOT NULL DEFAULT 96 CHECK(capacity BETWEEN 1 AND 999),
 ADD COLUMN archived boolean NOT NULL DEFAULT false,
 ADD COLUMN edition int NOT NULL DEFAULT 1;
-- Existing seats, booked or held, must retain their original labels and prices.
UPDATE shows SET layout='Cinema' WHERE kind='Cinema';
UPDATE shows SET capacity=CASE id WHEN 2 THEN 132 WHEN 3 THEN 144 WHEN 5 THEN 120 WHEN 8 THEN 108 WHEN 10 THEN 156 ELSE 96 END
WHERE id BETWEEN 1 AND 13;
-- Shrink smaller rooms only on unused inventory, including on an upgrade.
SELECT set_config('sightline.scope','service',true);
UPDATE shows SET capacity=CASE id WHEN 4 THEN 60 WHEN 6 THEN 24 WHEN 9 THEN 12 WHEN 11 THEN 72 WHEN 12 THEN 36 WHEN 13 THEN 84 END
WHERE id IN (4,6,9,11,12,13) AND NOT EXISTS(SELECT FROM seats WHERE show_id=shows.id AND holder IS NOT NULL)
 AND NOT EXISTS(SELECT FROM bookings WHERE show_id=shows.id) AND NOT EXISTS(SELECT FROM payments WHERE show_id=shows.id);
DELETE FROM seats s USING shows e WHERE e.id=s.show_id AND e.id BETWEEN 1 AND 13 AND (ascii(s.label)-65)*12+substr(s.label,2)::int>e.capacity;
UPDATE seats SET price=e.base_price FROM shows e WHERE e.id=show_id AND e.capacity<=60 AND e.id BETWEEN 1 AND 13;
INSERT INTO shows(id,title,venue,kind,starts_at,category,description,language,minutes,poster,age,base_price,layout,capacity)
VALUES
(14,'Bengaluru vs Mumbai · T20','Garden City Oval, Bengaluru','Live',(current_date+8+time '19:00') AT TIME ZONE 'Asia/Kolkata','Sports','An evening of cricket under the lights. North stand tickets include access to the fan zone. Gates open at 5 PM.','English & Hindi',220,'cricket','All ages',550,'Stadium',288),
(15,'United vs Harbour · Football','Coastal Arena, Chennai','Live',(current_date+6+time '18:00') AT TIME ZONE 'Asia/Kolkata','Sports','An evening derby from the east stand. Arrive early for team warm-ups.','English & Tamil',120,'football','All ages',390,'Stadium',216),
(16,'Sunset Sessions','Riverside Grounds, Pune','Live',(current_date+5+time '17:30') AT TIME ZONE 'Asia/Kolkata','Music','Three indie bands under the open sky. Standing admission with food trucks and water stations.','Hindi & English',240,'bloom','12+',499,'Ground',650),
(17,'Neon Skyline','City Bowl, Delhi','Live',(current_date+9+time '19:30') AT TIME ZONE 'Asia/Kolkata','Music','An outdoor stadium rock show with a full band and a panoramic light show. Reserved seating in the south stand.','English',150,'mix','14+',899,'Stadium',252);
INSERT INTO shows(id,title,venue,kind,starts_at,category,description,language,minutes,poster,age,base_price,layout,capacity)
SELECT 18+(id-1)*2+n,title,venue,kind,starts_at-(n+1)*interval '3 hours',category,description,language,minutes,poster,age,base_price,layout,capacity
FROM shows CROSS JOIN generate_series(0,1)n WHERE id in(2,5,10);
INSERT INTO seats(show_id,label,price)
SELECT id,CASE WHEN layout='Ground' THEN 'G'||i ELSE chr(65+(i-1)/12)||((i-1)%12+1) END,
 base_price+CASE WHEN layout='Ground' OR capacity<=60 THEN 0 WHEN i<=24 THEN 800 WHEN i<=60 THEN 300 ELSE 0 END
FROM shows CROSS JOIN LATERAL generate_series(1,capacity)i WHERE id<100
ON CONFLICT DO NOTHING;
CREATE INDEX upcoming_visible ON shows(starts_at,id) WHERE NOT archived;
CREATE INDEX active_show_totals ON bookings(show_id) INCLUDE(price) WHERE cancelled_at IS NULL;
CREATE INDEX live_inventory ON seats(show_id,hold_until) WHERE holder IS NOT NULL;
CREATE TABLE preferences(id uuid PRIMARY KEY DEFAULT gen_random_uuid(),account_id uuid NOT NULL REFERENCES accounts,
 kind text NOT NULL CHECK(kind IN ('Credit','Debit','UPI')), hint text NOT NULL, UNIQUE(account_id,kind,hint));
ALTER TABLE preferences ENABLE ROW LEVEL SECURITY;
ALTER TABLE preferences FORCE ROW LEVEL SECURITY;
CREATE POLICY owner_pref ON preferences USING(sl_self(account_id)) WITH CHECK(sl_self(account_id));
