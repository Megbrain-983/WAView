# WAView performance benchmarks

## Stage 3A host query benchmarks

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

These measurements cover host SQL execution and fetching results. The device
benchmark below measures Android SQLite and the native dashboard separately.

The Android probe separately opens synthetic schema versions 1, 2, and 3
through WAView's version 4 migration. It checks preview values, attachment
references, the archive baseline, timestamp ties, and filtered gallery pages.
Version 4 adds two indexes. The probe uses an isolated database and test files.

## Stage 5A device benchmark

Build the release APK with the existing signing key and run the benchmark.

```bash
bash tests/check-device-media.sh --benchmark
```

Pass an ADB serial before `--benchmark` to select a phone when more than one
is connected. Keep the phone available for testing. The script installs and
replaces data in the isolated `dev.waview.probe` package with synthetic
fixtures. The benchmark launches the production UI code in that test package.

- Cold launch uses 20 separate process starts per dataset and records
  `am start -W -S` total time to initial display. Android's filesystem cache
  can remain warm. The query and search timings capture conversation loading separately.
- Resident memory is the median of five total PSS readings taken two seconds
  after initial display. It is a steady-screen sample of the probe process.
- Query timings use 100 results per call, one warm-up and 20 timed calls
  through Android's production `MessageStore`. Half the fixture rows share a
  conversation, timestamps repeat and every 17th preview matches the search.
  Deep history starts 90% of the way through that conversation.
- Search UI timings run the normal search field 20 times and end at the first
  pre-draw with loaded results. They include WAView's 160 ms debounce and a
  layout pass. Device frame presentation and scrolling jank require their own
  measurements.
- The two 100k-row capture pairs each use equal 15-second idle and burst
  windows, with run order reversed in the second pair. Each burst window
  submits five batches of 16 previews with eight 256 KiB attachments per
  batch through the production capture queue. Each batch is checked for
  publication. Process CPU milliseconds describe the workload cost.
  [Android ADB diagnostics](https://developer.android.com/tools/dumpsys)

### Moto G84 5G results

Android 15 (API 35), USB powered. Battery temperature at the start of the
run was 34.2 °C. Production source revision `d6d5242`. The signed release
APK was 233,967 bytes. The repeated runs replace fixture rows in the probe's
existing database file.

| Metric | 10,000 previews | 100,000 previews |
|---|---:|---:|
| Cold initial display, p50 / p95 | 413.5 / 637 ms | 480.5 / 666 ms |
| Resident PSS, median (range) | 61.0 MiB (60.9–61.3) | 60.8 MiB (60.3–60.9) |
| Home query, p50 / p95 | 24.76 / 24.92 ms | 262.55 / 265.12 ms |
| Search query, p50 / p95 | 21.11 / 21.42 ms | 235.32 / 240.76 ms |
| First history page, p50 / p95 | 0.57 / 0.63 ms | 0.60 / 0.72 ms |
| Deep history page, p50 / p95 | 0.64 / 0.79 ms | 0.62 / 0.75 ms |
| Search input to results pre-draw, p50 / p95 | 225.96 / 251.54 ms | 530.82 / 537.76 ms |

| CPU window | Idle process CPU | Burst process CPU |
|---|---:|---:|
| Pair 1 | 48 ms | 205 ms |
| Pair 2 | 2 ms | 196 ms |

At 100,000 previews, Home and search query medians exceeded 200 ms while
deep history stayed below 1 ms. Stage 5B can focus on conversation grouping
and search while preserving literal substring matching and cursor ordering.

The connected phone was drawing USB power. An unplugged,
longer-duration comparison with per-UID Android battery stats or an external
meter is still needed for direct battery results. For Stage 5B, compare
against the device table on the same phone under similar conditions and
investigate changes above 10% before attributing them to code.

## Stage 5B query optimization

Home reads distinct conversation identities from the existing index and fetches
each group's latest preview before applying the page cursor. Search checks up
to 256 recently inserted previews to choose between two full-history query
plans. The grouped plan is used when at least four sampled conversations match
and repeat previews account for at least a quarter of the sample. Both plans
preserve literal substring matches, show the latest preview in each matched
conversation, and use the same timestamp and row ID ordering.

The Moto G84 tuning run used Android SQLite 3.44.5 and 100,000 synthetic
previews. The grouped search reduced median query time from 234.80 to 89.18 ms
for the representative term, but increased zero-result search from 222.21 to
296.47 ms. A host fixture with one preview per conversation also showed a
regression with unconditional grouping. These results motivated the sample
checks. [SQLite query-plan reference](https://www.sqlite.org/eqp.html)

### Stage 5B Moto G84 results

Same workloads and device as Stage 5A, with USB connected. The battery
temperature at the beginning was 31.8 °C. The signed APK was 233,967 bytes.

| Metric | 10,000 previews, p50 / p95 | 100,000 previews, p50 / p95 |
|---|---:|---:|
| Cold initial display | 528.5 / 700 ms | 374 / 549 ms |
| Home query | 6.62 / 6.76 ms | 29.33 / 29.71 ms |
| Search query | 20.06 / 20.43 ms | 90.95 / 95.43 ms |
| First history page | 0.60 / 0.63 ms | 0.73 / 0.84 ms |
| Deep history page | 0.61 / 0.66 ms | 0.74 / 0.82 ms |
| Search input to results pre-draw | 248.84 / 301.33 ms | 298.74 / 372.75 ms |

Median resident PSS was 63.4 MiB at 10,000 rows and 63.3 MiB at 100,000 rows.
One 100,000-row launch produced no Android display timing. The harness
retried it and collected 20 reported cold launches.

At 10,000 rows, search SQL improved while input-to-layout p95 rose from
252 to 301 ms. An earlier Stage 5B run measured 271 ms. Initial display was
also variable across repetitions, with 10,000-row medians of 395.5 and
528.5 ms. The history SQL is identical across revisions, and the observed
100,000-row history timings remained below 1 ms. These comparisons leave
small-history rendering and startup variance open for further measurement.

The two 15-second capture windows used 410 and 289 ms of process CPU, up
from 205 and 196 ms in the recorded Stage 5A run. Idle windows used 9 and
2 ms. An earlier Stage 5A trial measured 397 and 379 ms of burst CPU. The
capture workload runs after the dashboard closes and uses the same capture
and history code across revisions. The burst CPU samples vary across runs
and do not establish a change in battery drain. Direct battery verification
remains open because the phone stayed USB-powered.
