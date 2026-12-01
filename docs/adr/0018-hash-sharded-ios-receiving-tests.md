# 18. Hash-sharded iOS receiving tests

Date: 2026-12-01

## Status

Proposed

## Context

iOS CI runs the affected iOS tests in parallel macOS jobs called shards. Before this decision, the
workflow had four shards: `logic`, `data`, `receiving` and `extensions`. Each shard runs whole
modules.

The `receiving` shard runs one Gradle task, `:domain:messaging:receiving:iosSimulatorArm64Test`. It
was the slowest shard. Over the 95 successful pull request runs from 2026-11-24 to 2026-12-01, its
job took a median of 44.1 minutes, against 32.9 minutes for `logic`, the next slowest shard. It
finished last in 70 of those 95 runs, so it set the length of the iOS check on most pull requests.

A split by module, package or class cannot balance this shard. One class,
`NotificationProcessorNativeTest`, takes about 98% of the module's test time: 1433 of 1453 seconds
in the measured runs. Its 494 tests are short, with a median of 1.5 seconds and a maximum of
27 seconds.

A first split assigned that class's methods to two halves by the first letter of each method name.
The halves were balanced, but the patterns were chosen by hand. A renamed or moved class made the
first half run zero tests, and the job still passed. The Kotlin Gradle plugin sets
`failOnNoMatchingTests = false` on native test tasks, so Gradle does not report an include filter
that matches nothing.

## Decision

Split the `receiving` tests into `N` shards by a stable hash of each test name.

1. Each receiving shard builds the test binary and boots the simulator, as every shard does.
2. `scripts/ios-test-shard.py` lists the tests in the binary with `--ktest_list_tests`.
3. The script assigns each test to shard `crc32(<class>.<method>) % N + 1`.
4. The script checks every shard, not only its own. It fails if any shard is empty, or if the
   runner's own filter for a shard does not select exactly that shard's tests.
5. The script writes the job's tests to an include list, one exact test name per line.
6. The test task reads the list through `-PreceivingIosTestShardFile=<file>`. The build fails if the
   file is empty.

`N` is `RECEIVING_TEST_SHARDS` in `.github/workflows/gradle-ios-tests.yml`. The workflow has one
matrix entry for each shard: `receiving-1` to `receiving-<N>`. A step fails the job if `N` and the
number of entries differ.

Without the property, the test task runs every test, as it did before. Local runs and the other
shards do not change.

The Kotlin/Native test runner has no escape for `*`, `,` and `=` in a filter. The script replaces
these characters with `*` in a test's pattern. If the wider pattern then matches another test, the
shard check fails.

## Consequences

- A new or renamed test goes to a shard without an edit. Every listed test runs in exactly one
  shard, and the job fails before the tests run if the split is wrong.
- A change to the shard count is one number and one matrix entry for each shard.
- The balance depends on the hash, not on measured times. With `N = 2`, per-test times from earlier
  runs put the shards at 13.7 and 12.1 minutes of test time, against 12.9 and 12.9 for the
  hand-picked split. Adding or removing tests can move a test to another shard.
- Each shard repeats the fixed job work: setup, the build of the test binaries, the simulator boot
  and the X.509 fixture install. That work takes about 15 to 23 minutes. More shards reduce the test
  time, not this fixed work, and each one adds one macOS job to every run.
- The first green run of the hash split took 41.7 minutes for the iOS check. Three runs without
  the split on the same day took 47.0 to 52.3 minutes. The receiving test step took 16.9 and 18.1
  minutes in the two shards, against 29.7 to 31.3 minutes in one job. That run had a cold build
  cache, because the test files changed.
- After the split, the `logic` shard sets the length of the iOS check. In the run above it took
  38.1 minutes, against 38.7 for the slower receiving shard, and 26 of those minutes were the build
  of its test binaries. More receiving shards do not shorten the check until that build gets
  faster.
- Only `receiving-1` saves the build-output cache on develop, so the shards do not write the same
  cache key at the same time.
- Timing-based assignment gives a better balance but needs stored test times and a fallback for
  new tests. A split of `NotificationProcessorNativeTest` into smaller classes would allow a
  class-level split and smaller test files. That refactor is larger than this decision and is not
  needed for it.
