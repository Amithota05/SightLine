INSERT INTO shows(id,title,venue,kind,starts_at) VALUES
  (1,'Afterglow','Prism Hall, Bengaluru','Live', ((current_date + 21) + time '14:00') AT TIME ZONE 'UTC'),
  (2,'Lunar Drift','Atlas Cinema, Mumbai','Cinema', ((current_date + 28) + time '13:00') AT TIME ZONE 'UTC'),
  (3,'Electric Bloom','Arc Theatre, Delhi','Live', ((current_date + 35) + time '14:30') AT TIME ZONE 'UTC');

INSERT INTO seats(show_id,label,price)
SELECT id, chr(65+r) || n, CASE WHEN r<2 THEN 1499 WHEN r<5 THEN 999 ELSE 699 END
FROM shows CROSS JOIN generate_series(0,7) r CROSS JOIN generate_series(1,12) n;
