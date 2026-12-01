# M17 manual test (security pass)

App 0.20.0 (24), debug build of `m17-security`; nodes: server 0.14.0 built from `m17-security` (throwaway build).
Decisions D163–D169. "—" = not run yet. Rows 1–8 are for the development PC (controller), row 9 is the owner's.

Setup: a throwaway two-node network in a scratch directory (not `.dev-mesh/`, dev passphrase, `--plain` endpoints on
**127.0.0.1**, `[mesh] allow_plain`, no FCM key, no TURN), as in `m16-manual-test.md`; one node marked `no_backups`
for row 4. The emulators reach the nodes only through `adb reverse`; the nodes replicate over loopback. Invites from
the throwaway `otter-admin` build with an in-memory keyring (the desktop keyring is not used). Emulators: `m8_api34`
(Android 14) and `m8_api30` (Android 11), debug builds (`x86_64`, no Firebase), headless, cold boot. No Gradle build
runs while the emulators run.

| # | Step | Expected | Result |
|---|------|----------|--------|
| 1 | Prekey rotation (D163): A and B chat; move A's clock 8 days ahead (the node refuses a `PREKEYS` dated more than 5 min ahead of its own clock, so the nodes' clock has to move too, e.g. a fake time for the throwaway nodes), open the app so it syncs; B starts a new session to A (e.g. after reinstalling B or a session reset) and sends | A publishes one `PREKEYS` record with a new signed prekey id 2 and a Kyber prekey; the node hands out id 2; the message from B decrypts on A; an old session still decrypts | — |
| 2 | Outdated banner (D165): `otter-admin manifest sign --min-app 25`, `manifest publish`; open the chat list on A (0.20.0 = 24); then `--min-app 0` | the strip «Приложение устарело для этой сети» under the connection banner, not dismissable; «Обновить» only if the news offers a newer APK; the app keeps working; after `--min-app 0` the strip is gone | — |
| 3 | `otter-node status --line` on both nodes after A and B logged in (D165) | the line ends with `apps=phone:24×2` (or the per-node count); `status.json` has `apps`; no user id anywhere | — |
| 4 | Restore through the `no_backups` node's tunnel (D166, D167): A sets a backup password, the backup reaches the backup node; reinstall A connected only to the `no_backups` node; restore with username + password | the restore runs through `<path>/tunnel?to=…` and succeeds; the target node counts the attempt as `tunnel:<relay>/<source>`; the `no_backups` node hands off the uploaded blob only after a proof (`backup handed off`, no `handoff=waiting` left) | — |
| 5 | «Обновите защиту копии» (D168): a phone with a P1 backup (made with 0.19.0) updated to 0.20.0; at the first start online the dialog appears; enter a wrong password, then the right one | wrong → «Неверный пароль», nothing uploaded, the dialog stays; right → a new backup version with P2 numbers (`backup.auth` answers 131072/4/1); the «Резервная копия» row dot disappears; the dialog does not appear again on the next start | — |
| 6 | `otter-admin user list` flags a fixture account (D169): an account whose invite was made before its inviter's revocation (or used more than 7 days after it was made) | the member's line shows `⚠ invite predates inviter's revocation` (or `⚠ invite used late`); a normal account shows no flag | — |
| 7 | Frame guard smoke test with the real guard (D164) on API 30 and API 34: register a new account, connect, stop and restart the node, reconnect | registration and the connection work; after the node restart the app reconnects by itself; «Журнал подключений» shows no `limit:` line; no crash | — |
| 8 | `adb logcat -s otter-kdf` while setting a backup password (D168) | one line `otter-kdf profile=P2 ms=… heapUsedMiB=…->… heapMaxMiB=…`, no password, salt or keys | — |
| 9 | (owner) On each family phone: `adb shell getprop dalvik.vm.heapgrowthlimit` and `adb shell getprop dalvik.vm.heapsize`. Set a backup password on the phone with the smallest heapsize and read the `otter-kdf` line (`adb logcat -s otter-kdf`) | every heapsize ≥ 256m; the derivation succeeds in ≤ 3 s. **If any heapsize is under 256m, or the derivation fails or takes more than 3 s: stop and ask the owner** | — |
