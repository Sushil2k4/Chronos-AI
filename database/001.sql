\getenv rows ROWS
CREATE TABLE sales (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 ts timestamptz NOT NULL, category text NOT NULL, region text NOT NULL,
 segment text NOT NULL, quantity integer NOT NULL, cents bigint NOT NULL, event text NOT NULL
);
INSERT INTO sales(ts,category,region,segment,quantity,cents,event)
SELECT '2026-01-01 UTC'::timestamptz + ((i*7919::bigint)%2678400)*interval '1 second',
 (ARRAY['books','food','tech'])[1+i%3], (ARRAY['east','west','north','south'])[1+(i/7)%4],
 CASE WHEN i%5=0 THEN 'business' ELSE 'consumer' END,
 1+i%9, 100+(i*104729::bigint)%50000, CASE WHEN i%17=0 THEN 'return' ELSE 'sale' END
FROM generate_series(1, :'rows'::integer) i;
CREATE INDEX sales_ts ON sales(ts);
CREATE INDEX sales_region_time ON sales(region,ts);
ANALYZE sales;
