# Stage 3A query benchmarks

Run `bash tests/check-dashboard.sh --benchmark` from the WAView source directory.
The harness uses host SQLite 3.45.1, an in-memory synthetic database, and 20 warm
runs per query after one warm-up. Every fourth inserted row shares a timestamp
with neighboring rows. Half of the rows belong to one large conversation.
Results below compare commit `08b9736` and Stage 3A on the same host.

| Dataset | Query | Before p50 / p95 | After p50 / p95 |
|---|---|---:|---:|
| 10,000 rows | Home | 52.23 / 53.50 ms | 13.42 / 13.98 ms |
| 10,000 rows | Conversation search | 105.03 / 106.78 ms | 5.59 / 7.15 ms |
| 10,000 rows | First history page | 0.31 / 0.33 ms | 0.13 / 0.14 ms |
| 10,000 rows | History load more at 90% depth | 15.07 / 15.67 ms | 0.13 / 0.14 ms |
| 100,000 rows | Home | 274.10 / 537.92 ms | 141.34 / 143.97 ms |
| 100,000 rows | Conversation search | 565.51 / 575.61 ms | 16.60 / 19.24 ms |
| 100,000 rows | First history page | 0.16 / 0.17 ms | 0.13 / 0.14 ms |
| 100,000 rows | History load more at 90% depth | 101.32 / 102.88 ms | 0.13 / 0.14 ms |

The deep history comparison measures the action a user takes to load another
100 rows. The earlier implementation queried the entire visible prefix again.
The new implementation seeks after the last displayed timestamp and row ID.
The harness also walks the large conversation from start to finish and verifies
that each of its 50,000 rows appears once in the correct order.

Search still accepts the existing literal substring queries. A host FTS5
trigram probe found a three-character substring of a synthetic word and missed
its two-character substring. The current query finds both. Stage 3A therefore
uses an expression index and a latest-row lookup without enabling a separate
full-text index.

These measurements cover host SQL execution and fetching results. Android
startup, memory, power, frame timing, and real-device query latency remain
separate Stage 5 measurements.

The Android probe separately opens synthetic schema versions 1, 2, and 3
through WAView's version 4 migration. It checks preview values, attachment
references, the archive baseline, timestamp ties, and filtered gallery pages.
Version 4 adds two indexes. The probe uses an isolated database and test files.
