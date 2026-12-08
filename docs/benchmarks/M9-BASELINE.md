# M9 Unoptimized JVM Baseline

Captured on 2026-08-23 against commit `357235046c6465941a4325a9cfe3512b75c5747f` (`feat: add canvas appearance controls (M8)`). This is a measurement baseline only; it contains no performance optimization and no functional UI change.

## Deterministic fixture contract

- Generator seed: decimal `5564560545040320817` (hex `0x4D394A555A484931`), mixed with the node count through an in-repository SplitMix64 implementation.
- Scales: 100/200, 1,000/2,000, 5,000/10,000, and 10,000/20,000 nodes/edges.
- Every graph has a directed ring, at least `N / 4` explicit reverse relationships, unique directed endpoint pairs, no self-edge, and deterministic additional edges up to exactly `2N`.
- Edge content includes straight and curved paths, explicit bidirectional pairs, populated and empty relationship labels, all relationship colors, and detailed notes with note anchors.
- Node narratives contain 184 Han characters normally and 600 every 25th node, for an exact average of 200.64 Han characters per node at all four scales. Text markers and paragraph breaks are also deterministic.
- Approximate world-space node bounds are generated beside the persisted project snapshot so pure JVM edge-geometry measurements do not depend on Compose layout.

The fixture lives in the debug source set and has no Android or Compose dependency, so JVM and future device tests can share the same data without shipping it in release builds.

## Environment and command

| Item | Value |
| --- | --- |
| OS / architecture | Windows 11 / amd64 |
| Java / VM | 25.0.3 / OpenJDK 64-Bit Server VM |
| Gradle | 9.5.0 |
| AGP / Kotlin | 9.3.1 / 2.2.10 |
| Logical processors visible to JVM | 24 |
| Gradle test-worker max heap | 512 MiB |
| Test result | BUILD SUCCESSFUL in 17s |

PowerShell command:

```powershell
.\gradlew.bat testDebugUnitTest --tests "com.pulenge.plotcanvas.testing.M9LargeGraphFixtureTest" --tests "com.pulenge.plotcanvas.performance.M9BaselineBenchmarkTest" --info
```

## Observed timings

All values are wall-clock observations from one unoptimized JVM run. They are printed by the test and are deliberately not asserted as thresholds.

| Scale | Construct ms | Validate EditorState ms | 12 gestures total / each ms | 8 node updates total / each ms | Command commit ms | All-edge geometry ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 100 / 200 | 13.394 | 0.275 | 3.250 / 0.271 | 1.479 / 0.185 | 8.928 | 6.178 |
| 1,000 / 2,000 | 10.421 | 1.895 | 17.548 / 1.462 | 2.874 / 0.359 | 2.669 | 6.840 |
| 5,000 / 10,000 | 24.030 | 1.068 | 19.665 / 1.639 | 15.483 / 1.935 | 11.613 | 9.791 |
| 10,000 / 20,000 | 29.336 | 2.403 | 29.302 / 2.442 | 16.810 / 2.101 | 6.855 | 11.501 |

The gesture result is a sequence of pan/zoom updates on `EditorState`. The node-update result moves one middle node repeatedly. Command history measures one commit after a node move. Edge geometry visits every edge and asserts that every path is valid.

## Codec size and round-trip

| Scale | UTF-8 bytes | MiB | Encode ms | Decode + assertions ms | Current 20 MiB limit | Round-trip |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| 100 / 200 | 115,004 | 0.110 | 34.169 | 21.065 | below | ok |
| 1,000 / 2,000 | 1,155,977 | 1.102 | 15.061 | 24.100 | below | ok |
| 5,000 / 10,000 | 5,811,246 | 5.542 | 24.713 | 88.725 | below | ok |
| 10,000 / 20,000 | 11,653,690 | 11.114 | 34.655 | 70.900 | below | ok |

The round-trip check decodes the encoded UTF-8 bytes and requires equality for project name, nodes, edges, canvas transform, and canvas appearance. The 10,000-node fixture is below the existing 20 MiB import cap; this observation does not change the format version or prove peak-memory safety.

## Reproducibility fingerprints

| Scale | Fixture SHA-256 | Codec SHA-256 |
| --- | --- | --- |
| 100 / 200 | `9ca7d16388d70a83cf60f083188cc5db7009cdaa02d9d58ac29e629a3e27ec2f` | `a34e3af66f78f8bf62e4b3a21ca7b42169b8c2aa251599a595589074664d97de` |
| 1,000 / 2,000 | `70c85c67739b12b0adb1ac17cbf8873eb3eff876eb99e51a359200e04370114a` | `d4f861932f76ba0b103caa74de1ff0efa0cd83311ce8054d883f39b4030bfce3` |
| 5,000 / 10,000 | `7637b7dd94da0eeb8845426106aa9a6286398caa3ecedd4bb8040381c7e06625` | `c54334a5a3eee5baa78535a74123022d55dd6b1652e93d47f40526d17ad312ea` |
| 10,000 / 20,000 | `bebfd06fa56083be3ecd524a52cb73448fa1e2f897b42f406d924602b7f76446` | `bfc2e02853f6401d54e433f44e6c3896870ddaad306dd6d4658c4f6550be2920` |

## Interpretation boundary

These measurements cover pure Kotlin construction, graph validation/state copies, command history, pure edge geometry, and the current codec. They do not measure Compose composition, drawing, frame pacing, Room I/O, Android document-provider I/O, thumbnails, or device memory. JIT warm-up, GC, and host load can move individual timing values; comparisons should rerun the same command and fixture fingerprints rather than promote these observations to brittle test gates.

## Post-implementation JVM query observations

Captured on 2026-08-24 from the final uncommitted M9 implementation with:

```powershell
.\gradlew.bat testDebugUnitTest --tests "com.pulenge.plotcanvas.performance.M9OptimizedQueryBenchmarkTest" --info --no-configuration-cache
```

The collector builds exact node bounds and shared edge paths, then performs 20 stable-order visibility queries and 20 point-nearby coarse queries. Values remain single-run observations.

| Scale | Geometry cold ms | Geometry warm ms | Visibility ms / query | Point ms / query | Last visible candidates | Last point candidates |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 100 / 200 | 14.908 | 0.457 | 0.315 | 0.155 | 34 | 1 |
| 1,000 / 2,000 | 7.405 | 1.523 | 2.067 | 2.671 | 39 | 1 |
| 5,000 / 10,000 | 18.896 | 8.106 | 1.922 | 0.747 | 44 | 1 |
| 10,000 / 20,000 | 22.331 | 4.158 | 1.489 | 1.664 | 31 | 1 |

The linear O(N + E) coarse scan remained around a few milliseconds even at the stress fixture, while the overscanned viewport admitted only a small visible subset. This is the measured reason M9 retains a pure Kotlin linear scan and does not add `SpatialIndex`.

## Pixel 7 Pro API 36 AVD observations

A complete M9 suite ran after a clean AVD reboot on 2026-08-24. Gradle discovered 82 tests: 80 passed, the two explicit `m9Stress` tests were skipped by their default gate, and none failed. Total connected-suite time was 25 minutes 24 seconds.

A later final-code full rerun was aborted at item 56 by an AVD `HardwareRenderer` finalizer watchdog and broken Android system services, not by a product assertion. After a no-snapshot cold start, five class-group runs covered the same default set successfully (80 passed plus two expected stress skips); the explicit supported/stress group then passed 6/6 with `m9Stress=true`.

### 5,000 nodes / 10,000 relationships

| Path | Observation |
| --- | ---: |
| Room save | 1,043 ms |
| Room reopen | 204 ms |
| SAF-style staged export | 1,518 ms |
| Same-version import | 532 ms |
| Recovery copy write | 745 ms |
| Recovery restore as new project | 480 ms |
| `.juzhi` bytes | 5,811,261 |
| PSS before / after data path | 134.1 / 151.7 MiB |
| Heap after data path | 15.8 MiB |
| Compose + 0.5 / 1.0 / 2.0 visibility sequence | 2,729 ms |
| PSS during visibility sequence | 163.8 MiB |
| Node drag + text session + relationship save test flow | 19,883 ms |
| PSS during edit flow | 140.7 MiB |

The 19.9-second edit-flow number includes Compose test synchronization, a 500 ms synthetic drag, double-tap recognition, text input, dialog interaction, and idle waits. It is not a claim that one user edit takes 19.9 seconds.

### 10,000 nodes / 20,000 relationships stress run

Both gated stress tests were also run explicitly with `m9Stress=true` before the final default suite and passed.

| Path | Observation |
| --- | ---: |
| Room save | 443 ms |
| Room reopen | 295 ms |
| Streamed exchange round-trip | 1,436 ms |
| Recovery write + read | 1,936 ms |
| `.juzhi` bytes | 11,653,708 |
| PSS before / after data path | 124.8 / 146.8 MiB |
| Heap after data path | 42.5 MiB |
| Compose open + pan + pinch | 5,454 ms |
| PSS during Compose stress | 249.9 MiB |

The stress project remained openable, navigable, saveable, exchangeable, and recoverable in automation. Its Compose PSS is materially higher than the supported fixture, so 10,000 nodes remains an observation target rather than a formal equal-fluidity guarantee.

The final cold-start explicit rerun produced a second, deliberately retained sample: supported save/reopen/export/import/recovery-write/recovery-restore were 1,841/153/1,221/2,239/958/1,915 ms; supported data-path PSS was 117.0→127.3 MiB, three-scale Compose was 1,944 ms at 149.8 MiB, and the edit flow was 5,599 ms at 170.0 MiB. Stress save/reopen/exchange/recovery were 3,898/503/3,971/3,979 ms with PSS 124.8→147.4 MiB and heap 39.4 MiB; stress Compose was 3,484 ms at 147.1 MiB. The spread from the earlier table is expected AVD variance and is why these remain observations rather than gates.

## Evidence boundary

- The AVD numbers are one-run wall-clock and process-memory observations, not hard performance thresholds.
- AVD automation verifies graph equality, transaction atomicity, new-ID recovery, original-project preservation, visibility at three scales, and representative edits; it does not replace real-touch judgment.
- Representative real-device and user manual acceptance remain unchecked in `docs/tasks/TASK-009-LARGE-CANVAS-PERFORMANCE-AND-DATA-SAFETY.md`.
- The current 20 MiB common import/export gate remains above both representative fixtures; no format or Room schema version was changed.
