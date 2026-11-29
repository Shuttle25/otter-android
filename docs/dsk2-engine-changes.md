# DSK2 engine changes

Branch `dsk2-engine` holds the engine changes that the desktop app (otter-desktop 0.1.0, DSK2) needs. The branch
starts from `main` at `d4da003` (Merge DSK1, app 0.16.0). It touches only `core/data`, `core/data-jvm`,
`core/database`, `core/database-jvm` and `core/signal`: 14 files, +423 −210. No `app/`, `feature/*`, Gradle,
manifest or resource file changed. The phone version stays at `versionCode = 20; versionName = "0.16.0"`.

## Commits (`git log --oneline main..HEAD`, oldest first)

| Commit | Change | What the phone sees |
|---|---|---|
| `4e39e5e` data: EXIF container stripping shared for the desktop (D156) | The JPEG/PNG/WebP container parsing moved from `AndroidExifStripper` into a plain-Kotlin `ExifContainers` (in `core/data`, run on the JVM too), and `AndroidExifStripper` delegates to it. New `ExifContainersTest`. | Nothing. The phone strips the same metadata from the same bytes. |
| `d0e1607` data: registration stores Signal keys with one suspend insert (desktop tx deadlock) (D152) | `Registration` writes the fresh Signal keys with the new suspend `SignalKvDao.putAll` (REPLACE) inside its `tx { }`, instead of `InMemorySignalKeyValue.copyInto` with blocking `put`s. A blocking call inside a transaction deadlocks on the desktop's connection pool. New tests: `MessagingDaoTest.signalKvPutAllReplaces` and `JvmDatabaseTest.putAllInsideTxDoesNotDeadlock`. | Nothing. The same rows are written in the same transaction, as one batch. |
| `e19641f` data: photo download and decrypt shared for the desktop (D156) | `PhotoTransfers` (observe, observeOne, download, photoBytes) and `PhotoReaders` (blob decrypt, C21 decode bounds) were moved verbatim out of `MediaRepository` and `PhotoLoader`, which now delegate to them. Android decoding and caching stay in `PhotoLoader`. | Nothing. Same calls and same results. |
| `ebd42c4` data: photo as a decrypting stream for the desktop (D156) | New `PhotoReaders.open` / `PhotoTransfers.openPhoto`: the `BlobCipher` stream that `PhotoLoader` already decodes from, so the desktop never holds a whole photo in memory. `PhotoFlowTest` was extended. | Nothing. The phone's path is unchanged. |
| `dc19221` signal: review leftovers | Removed the unused `InMemorySignalKeyValue.copyInto`. Its only caller was replaced in `d0e1607`. | Nothing. |

No database schema change: `core/database/schemas/app.ottermsg.core.database.OtterDatabase/13.json`
sha256 is `0e9ec38da7411c769d71dbb2b7b9e55c238d95d8e4bfe4e711c04f571199219b`, the same as in the DSK1 baseline.
The folder holds schemas `1.json` … `13.json` and no `14.json`.

## Checks (2026-11-29, `dc19221`)

Command:

```sh
$G testDebugUnitTest lintDebug :core:database-jvm:test :core:data-jvm:test :core:crypto:test :core:signal:test \
   :core:network:test assembleDebug --continue
```

Result: BUILD SUCCESSFUL (rc=0) in 5 min, with no failures.

| Module | Task | Tests | Failures | Skipped | Baseline (main after DSK1) |
|---|---|---|---|---|---|
| app | testDebugUnitTest | 91 | 0 | 0 | 91 |
| core:database | testDebugUnitTest | 46 | 0 | 0 | 45 (+1 `signalKvPutAllReplaces`) |
| core:data | testDebugUnitTest | 497 | 0 | 6 | 493 (+4 `ExifContainersTest`) |
| core:ui | testDebugUnitTest | 10 | 0 | 0 | 10 |
| feature:calls | testDebugUnitTest | 35 | 0 | 0 | 35 |
| feature:chats | testDebugUnitTest | 28 | 0 | 0 | 28 |
| feature:conversation | testDebugUnitTest | 120 | 0 | 0 | 120 |
| feature:groups | testDebugUnitTest | 8 | 0 | 0 | 8 |
| feature:location | testDebugUnitTest | 38 | 0 | 0 | 38 |
| feature:media | testDebugUnitTest | 37 | 0 | 0 | 37 |
| feature:onboarding | testDebugUnitTest | 14 | 0 | 0 | 14 |
| feature:settings | testDebugUnitTest | 69 | 0 | 0 | 69 |
| **Android total** | | **993** | **0** | **6** | **988** |
| core:crypto | test | 80 | 0 | 0 | 80 |
| core:network | test | 65 | 0 | 0 | 65 |
| core:signal | test | 10 | 0 | 0 | 10 |
| core:database-jvm | test | 3 | 0 | 0 | 2 (+1 `putAllInsideTxDoesNotDeadlock`) |
| core:data-jvm | test | 112 | 0 | 0 | 108 (+4 `ExifContainersTest`, added to `jvm-tests.txt`) |

The six new `@Test`s in `main..HEAD` explain every count above the baseline: `ExifContainersTest` adds 4 (in
core:data and again in core:data-jvm, which runs the engine tests listed in `jvm-tests.txt`), and the two `putAll`
tests add 1 each. The baselines for core:data-jvm and core:database-jvm are the counts here minus those tests.

### Lint (`lintDebug`)

Every module has 0 errors. Warnings: app 64, core:database 2, core:data 1, core:ui 2, feature:calls 2,
feature:chats 2, feature:conversation 1, feature:media 1, feature:settings 5, and no issues in feature:groups,
feature:location or feature:onboarding.

These match the DSK1 baseline except app (61 → 64). The extra app warnings are `GradleDependency` /
`NewerVersionAvailable` notes: lint looks up newer releases online and found new versions since the baseline.
The branch touches no app or Gradle file, so it adds no code warnings.

### APK

`app/build/outputs/apk/debug/app-debug.apk`: 123429667 bytes. The DSK2 end-to-end run uses a copy of it.

## Merging

The branch is ready to merge into `main`, but only on the owner's "merge". After the merge, otter-desktop's
`gradle.properties` goes back to `otter.android.dir=../otter-android` before any release build (D151).
