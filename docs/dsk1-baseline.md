# DSK1 baseline

Taken on branch `dsk1-split` at `7957560` (Merge M13, app 0.15.0), before any DSK1 change.
Command: `$G testDebugUnitTest lintDebug assembleDebug --continue` → BUILD SUCCESSFUL (rc=0), plus
`$G :core:crypto:test :core:signal:test :core:network:test :core:proto:test` for the plain-JVM modules.

## Unit tests

| Module | Task | Tests | Failures | Skipped |
|---|---|---|---|---|
| app | testDebugUnitTest | 91 | 0 | 0 |
| core:database | testDebugUnitTest | 45 | 0 | 0 |
| core:data | testDebugUnitTest | 492 | 0 | 6 |
| core:ui | testDebugUnitTest | 10 | 0 | 0 |
| feature:calls | testDebugUnitTest | 35 | 0 | 0 |
| feature:chats | testDebugUnitTest | 28 | 0 | 0 |
| feature:conversation | testDebugUnitTest | 120 | 0 | 0 |
| feature:groups | testDebugUnitTest | 8 | 0 | 0 |
| feature:location | testDebugUnitTest | 38 | 0 | 0 |
| feature:media | testDebugUnitTest | 37 | 0 | 0 |
| feature:onboarding | testDebugUnitTest | 14 | 0 | 0 |
| feature:settings | testDebugUnitTest | 69 | 0 | 0 |
| **Android total** | | **987** | **0** | **6** |
| core:crypto | test | 80 | 0 | — |
| core:network | test | 65 | 0 | — |
| core:signal | test | 10 | 0 | — |
| core:proto | test | 0 (no tests) | — | — |

No failures in the baseline; the known `NoCompressionTest` flake did not occur, so no re-run was needed.

## Lint (`lintDebug`)

| Module | Result |
|---|---|
| app | 0 errors, 61 warnings |
| core:database | 0 errors, 2 warnings |
| core:data | 0 errors, 1 warning |
| core:ui | 0 errors, 2 warnings |
| feature:calls | 0 errors, 2 warnings |
| feature:chats | 0 errors, 2 warnings |
| feature:conversation | 0 errors, 1 warning |
| feature:groups | No issues found |
| feature:location | No issues found |
| feature:media | 0 errors, 1 warning |
| feature:onboarding | No issues found |
| feature:settings | 0 errors, 5 warnings |

## Schema

`core/database/schemas/app.ottermsg.core.database.OtterDatabase/13.json` sha256:
`0e9ec38da7411c769d71dbb2b7b9e55c238d95d8e4bfe4e711c04f571199219b` (schemas `1.json` … `13.json`, no `14.json`).

## Debug APK

`app/build/outputs/apk/debug/app-debug.apk`: 123413283 bytes.

## Version

`versionCode = 19; versionName = "0.15.0"` (`app/build.gradle.kts:37`).
