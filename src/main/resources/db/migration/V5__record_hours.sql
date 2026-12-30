CREATE TABLE record_hours (
    org_id      smallint    NOT NULL,
    dataset_id  text        NOT NULL,
    ts          timestamptz NOT NULL,
    dims        jsonb       NOT NULL,
    dims_hash   text        GENERATED ALWAYS AS (md5(dims::text)) STORED,
    measure     text        NOT NULL,
    n           bigint      NOT NULL,
    total       float8,
    low         float8,
    high        float8,
    first_ts    timestamptz NOT NULL,
    first_value float8,
    last_ts     timestamptz NOT NULL,
    last_value  float8,
    PRIMARY KEY (org_id, dataset_id, ts, dims_hash, measure)
);

CREATE FUNCTION record_values(vals jsonb) RETURNS TABLE (measure text, value float8) LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$
    SELECT '', NULL::float8
    UNION ALL
    SELECT e.key, e.value::float8 FROM jsonb_each(vals) e WHERE jsonb_typeof(e.value) = 'number'
$$;

CREATE FUNCTION add_to_record_hours() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO record_hours AS h
        (org_id, dataset_id, ts, dims, measure, n, total, low, high, first_ts, first_value, last_ts, last_value)
    SELECT a.org_id, a.dataset_id, date_bin('1 hour', a.ts, TIMESTAMPTZ '1970-01-01 00:00:00+00') AS hour, a.dims, v.measure,
           count(*), sum(v.value), min(v.value), max(v.value),
           min(a.ts), (min(ARRAY[extract(epoch FROM a.ts)::float8, v.value]))[2],
           max(a.ts), (max(ARRAY[extract(epoch FROM a.ts)::float8, v.value]))[2]
    FROM added a CROSS JOIN LATERAL record_values(a.vals) v
    GROUP BY a.org_id, a.dataset_id, hour, a.dims, v.measure
    ORDER BY a.org_id, a.dataset_id, hour, md5(a.dims::text), v.measure
    ON CONFLICT (org_id, dataset_id, ts, dims_hash, measure) DO UPDATE SET
        n = h.n + EXCLUDED.n,
        total = h.total + EXCLUDED.total,
        low = least(h.low, EXCLUDED.low),
        high = greatest(h.high, EXCLUDED.high),
        first_ts = least(h.first_ts, EXCLUDED.first_ts),
        first_value = CASE WHEN EXCLUDED.first_ts < h.first_ts THEN EXCLUDED.first_value ELSE h.first_value END,
        last_ts = greatest(h.last_ts, EXCLUDED.last_ts),
        last_value = CASE WHEN EXCLUDED.last_ts > h.last_ts THEN EXCLUDED.last_value ELSE h.last_value END;
    RETURN NULL;
END
$$;

CREATE TRIGGER record_hours_added AFTER INSERT ON records
    REFERENCING NEW TABLE AS added FOR EACH STATEMENT EXECUTE FUNCTION add_to_record_hours();

SET LOCAL jit = off;
SET LOCAL enable_sort = off;
SET LOCAL work_mem = '128MB';
INSERT INTO record_hours
    (org_id, dataset_id, ts, dims, measure, n, total, low, high, first_ts, first_value, last_ts, last_value)
SELECT r.org_id, r.dataset_id, date_bin('1 hour', r.ts, TIMESTAMPTZ '1970-01-01 00:00:00+00') AS hour, r.dims, v.measure,
       count(*), sum(v.value), min(v.value), max(v.value),
       min(r.ts), (min(ARRAY[extract(epoch FROM r.ts)::float8, v.value]))[2],
       max(r.ts), (max(ARRAY[extract(epoch FROM r.ts)::float8, v.value]))[2]
FROM records r CROSS JOIN LATERAL record_values(r.vals) v
GROUP BY r.org_id, r.dataset_id, hour, r.dims, v.measure;

CREATE VIEW record_parts AS
SELECT true AS hourly, org_id, dataset_id, ts, dims, measure, n, total, low, high, first_ts, first_value, last_ts, last_value
FROM record_hours
UNION ALL
SELECT false, r.org_id, r.dataset_id, r.ts, r.dims, v.measure, 1, v.value, v.value, v.value, r.ts, v.value, r.ts, v.value
FROM records r CROSS JOIN LATERAL record_values(r.vals) v;

ANALYZE record_hours;
