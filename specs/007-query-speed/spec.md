# Feature Specification: Hourly rollups for long ranges

**Created**: 2026-12-30 | **Status**: Draft, waits for a decision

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

## Proposal

A table `record_hours (org_id, dataset_id, hour, dims, measure, n, total, low, high, first_ts, first, last_ts, last)`,
one row per hour, dimension set and number measure, written in the same transaction as the records.

- **FR-001**: Queries with buckets of `1h`, `6h` and `1d` that use only `count`, `sum`, `avg`, `min`, `max`, `first`, `last`
  of number measures read the rollup. Everything else reads records as today: smaller buckets, `raw`, `none`, `at_max`,
  `at_min`, calculated, boolean and text measures.
- **FR-002**: Both paths return the same numbers; a range that starts or ends inside an hour reads that part from records.
- **FR-003**: Late records and resends change the rollup exactly once.
- **FR-004**: Retention and dataset deletion clear the rollup too; the migration fills it from existing records.

**Success**: SC-004 met, ingest stays above 480 records/s.

## Risks

- Parallel batches that touch the same hours wait for each other and can deadlock; writes must go in one fixed order.
- The epidemic `none` widgets do not get faster. A shorter default range than 30 days helps them more.

## Alternatives

- TimescaleDB: does the same with less code, but needs the extension on the Postgres of the storage node that all apps share.
- Shorter retention for the epidemic dataset (`retentionDays`, exists today): no code, loses old runs.
