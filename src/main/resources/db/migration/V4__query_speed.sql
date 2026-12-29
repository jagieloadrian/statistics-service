CREATE INDEX records_dims ON records USING gin (dims jsonb_path_ops);

CREATE STATISTICS records_bucket_1m ON (date_bin('60 seconds'::interval, ts, TIMESTAMPTZ '1970-01-01 00:00:00+00')) FROM records;
CREATE STATISTICS records_bucket_5m ON (date_bin('300 seconds'::interval, ts, TIMESTAMPTZ '1970-01-01 00:00:00+00')) FROM records;
CREATE STATISTICS records_bucket_10m ON (date_bin('600 seconds'::interval, ts, TIMESTAMPTZ '1970-01-01 00:00:00+00')) FROM records;
CREATE STATISTICS records_bucket_30m ON (date_bin('1800 seconds'::interval, ts, TIMESTAMPTZ '1970-01-01 00:00:00+00')) FROM records;
CREATE STATISTICS records_bucket_1h ON (date_bin('3600 seconds'::interval, ts, TIMESTAMPTZ '1970-01-01 00:00:00+00')) FROM records;
CREATE STATISTICS records_bucket_6h ON (date_bin('21600 seconds'::interval, ts, TIMESTAMPTZ '1970-01-01 00:00:00+00')) FROM records;
CREATE STATISTICS records_bucket_1d ON (date_bin('86400 seconds'::interval, ts, TIMESTAMPTZ '1970-01-01 00:00:00+00')) FROM records;

ANALYZE records;
