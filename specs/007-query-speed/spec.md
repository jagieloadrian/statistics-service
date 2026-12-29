# Feature Specification: Hourly rollups for long ranges

**Created**: 2026-12-30 | **Status**: Implemented on `feature-23/hourly-rollups`, not deployed

**Input**: SC-004 of spec 004: 8 widgets over 30 days and 5 million records in under 2 s p95. Measured 12 s.

## What was measured (2026-12-30, laptop, Postgres 16, 5 to 8 million records)

| Cause | Fix | Effect |
|-------|-----|--------|
| The planner took hourly buckets for 2.6 million groups and sorted 240 MB on disk per query | expression statistics on the seven bucket sizes (V4) | one query 2.9 s → 2.0 s, no temporary files |
| A filter on one dimension value read the whole range | GIN index on `dims`, filter by containment (V4) | one epidemic run 1.2 s → 1 ms |
| Every query reads and parses JSON of every record in the range | needs rollups, this spec | 8 in parallel: slowest 11 to 13 s before V4, 10 to 11 s after |

The table compares SQL run side by side. One run of 8 through the API took 18 to 29 s on the busy laptop, so measure again
through the API on the homelab before deciding.

V4 is done on `feature-19/query-speed`. The rest pays off only for charts over all records of a busy source. The epidemic
simulator alone writes about 3 million records in 30 days; a temperature device writes 86 thousand.

## Design

Table `record_hours`: one row per hour, dimension set and number measure with count, sum, min, max, first and last value.
A row with an empty measure name counts all records of the hour, so records without a measure still show up as empty cells.

- A statement trigger on `records` adds new rows in the same transaction. It also covers an old pod that still writes
  during a rolling update. Records go in as one statement per batch, so rows lock in one order.
- The view `record_parts` offers rollup rows and single records in one shape. A query reads whole hours from the first
  kind and the cut hours at both ends of the range from the second.
- Retention cuts at a full hour, so records live up to one hour longer than `retentionDays`.

- **FR-001**: Queries with buckets of `1h`, `6h` and `1d` that use only `count`, `sum`, `avg`, `min`, `max`, `first`, `last`
  of number measures read the rollup. Everything else reads records as today: smaller buckets, `raw`, `none`, `at_max`,
  `at_min`, calculated, boolean and text measures.
- **FR-002**: Both paths return the same numbers, apart from floating-point rounding of sums and averages; a range that starts or ends inside an hour reads that part from records.
- **FR-003**: Late records and resends change the rollup exactly once.
- **FR-004**: Retention and dataset deletion clear the rollup too; the migration fills it from existing records.

## Result (2026-12-30, busy laptop, 5 million records, through the API)

| | Before | After |
|-|--------|-------|
| 8 parallel 30-day hourly charts, slowest | 18 to 29 s | 0.9 s (target 2 s) |
| one chart | 2.5 to 6 s | 0.5 s |
| ingest at 480 requests/s, two alternating runs | 427 and 480/s, p95 101 and 54 ms | 479 and 480/s, p95 75 and 92 ms |
| `record_hours` for 5 million records | | 64 thousand rows, 19 MB |

## Limits

- The migration fills the rollup before the service starts and took 131 s for 5 million records, writes wait meanwhile.
  The app chart gives a start 120 s, then the pod is killed and the migration starts over. Above about 2 million existing
  records raise `failureThreshold` of the startup probe for that release. A new database is not affected.
- `bucket: "none"` widgets, calculated measures, `at_max` and `at_min` do not get faster.

## Alternatives

- TimescaleDB: does the same with less code, but needs the extension on the Postgres of the storage node that all apps share.
- Shorter retention for the epidemic dataset (`retentionDays`, exists today): no code, loses old runs.
