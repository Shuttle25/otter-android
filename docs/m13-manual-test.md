# M13 manual test (files up to 1 GB, shared media)

App 0.15.0 (19), debug build of `9251999`; nodes built from `m13-files` (`d720e03`, server code unchanged since 0.13.0
except the proto). Rows 1–9 ran on 2026-11-28 on the development PC; "—" = not run yet (owner: phones on the real
nodes).

Setup: a throwaway two-node network `x`/`y` in a scratch directory (not `.dev-mesh/`, dev passphrase, `--plain`
endpoints on **127.0.0.1**, `[mesh] allow_plain`, no FCM key, no TURN), as in `m12-manual-test.md`: the emulators
reach the nodes only through `adb reverse` (A: `tcp:9381` → `x`; B: `tcp:9382` → `y`), the nodes replicate over
loopback. Node limits left at the defaults (`user_quota` 2 GiB, `max_blob` 100 MiB): enough for every row, so the
scratch configs have no `[limits]` section. The invites came from a throwaway `otter-admin` build with an in-memory
keyring (the desktop keyring was not used).

Two emulators, debug builds (`x86_64`, no Firebase), headless, app language English (the strings below are the
Russian originals; sizes are always shown with Russian units, e.g. «3,1 КБ · PDF», also in English): **A** =
`m8_api34` (Android 14), account `m13a_emu`, on `x`; **B** = `m8_api30` (Android 11), account `m13b_emu`, on `y`.
Fresh installs (`adb install -g`), each joined with its own `invite bootstrap` link. Without FCM a phone only gets
messages while its app is in the foreground, so B kept the app open unless the row says otherwise. Shade and service
checked with `dumpsys notification --noredact` and `dumpsys activity services app.ottermsg` every ~2 s; screens with
`uiautomator dump` and `screencap`. Test files: a one-page PDF (`ps2pdf`), random `t300.bin` / `t200.bin` /
`t100.bin` (`dd if=/dev/urandom`), a 640×480 JPEG with GPS (52°31′ N, 13°24′ E), Make `TestMake` and Model `TestModel`
(Pillow), 20 KB of random bytes named `x.apk`.

| # | Step | Expected | Result |
|---|------|----------|--------|
| 1 | A: 📎 → «Файл» → PDF → sheet → «Отправить»; B taps, opens, long-press «Сохранить в Загрузки» | B: REMOTE bubble «size · PDF»; download → READY; opens in a viewer; saved copy equals the original | PASS 2026-11-28: sheet «m13-test.pdf / 3,1 КБ · PDF» with caption, «Cancel», «Send»; B: «File, m13-test.pdf, 3,1 КБ, Download», tap → «Open» within 5 s; tap → system chooser → Drive PDF viewer (`VIEW content://app.ottermsg.filecontent/2/m13-test.pdf typ=application/pdf`, page rendered). The long-press menu has «Save to Downloads», «Share», «Delete for me» (no separate «Открыть в…»; opening is the tap). «Saved to Downloads»; `/sdcard/Download/m13-test.pdf` sha256 `ceb5f286…a32276` = original |
| 2 | A sends 300 MB; B downloads it with the app in the background; B saves it | A: «Отправка файла · N %», gone at the end, no FileTransferService afterwards; B: «Загрузка файла · N %», then gone; sha256 equal | PASS 2026-11-28 after fix `bc4a785` (re-run below). First run **FAIL** (A side, see bug below): A 07:15: the upload went through (node blobs 07:15:31–07:16:05) but no notification and no service at any poll, no FGS start in logcat or appops. After `force-stop` and restart, A 200 MB at 07:32: «Sending file · 8 %» … «89 %» (channel `transfers`, name `t200.bin`), service listed 07:32:21–07:32:41, both gone at 07:32:43. B (process fresh) tapped «Download» and went Home at once: «Downloading file · 35 %» … «98 %» (`t300.bin`) 07:20:19–07:20:34, service gone at 07:20:36. B «Save to Downloads»: sha256 `6ef90a31…cf9ac0f` = A's file |
| 3 | A picks a 1.2 GB sparse file | «Файл больше 1 ГБ — отправить нельзя» | PASS 2026-11-28: the sheet shows «big.bin / 1,2 ГБ · BIN» with «Send»; «Send» → snackbar «The file is larger than 1 GB and can't be sent», nothing sent |
| 4 | A: «Фото» → the GPS JPEG → «Без сжатия» on → B downloads, «Сохранить в Загрузки», EXIF read on the PC | no GPS / Make / Model; name IMG_….jpg | PASS 2026-11-28: switch «Uncompressed / Original as a file. Location and camera details will be removed» (off by default); bubble «IMG_20261128_073442.jpg, 31 КБ, uncompressed». Saved file (31 280 B) read with Pillow: tags only width, height, ExifIFD, Orientation 1, DateTime `2026:11:28 07:10:00`; GPS IFD empty, no `TestMake`/`TestModel` bytes; pixels identical to the original. Note: Android 14's system photo picker may itself hide the location from apps, so the GPS part is shown by the camera tags being gone too |
| 5 | A sends `x.apk`; B downloads and taps | warning tile; risky dialog naming the sender | PASS 2026-11-28: REMOTE bubble «x.apk / 20 КБ · APK» with the download button; after download the amber tile with the Android icon; tap → «Open an app file?» / «This file can install an app or change your phone. Open it only if you trust the sender — M13A. Otter updates come only through «Otter News».» with «Cancel» / «Open anyway» |
| 6 | Beforehand A sends «see https://example.org and ask @m13a_emu», a compressed photo and a place pin. B: chat header → profile; tabs; photo viewer from «Фото» → «Показать в чате» | counts right; every tab lists its items; jump to the message | PASS 2026-11-28: tap on the header → «Profile»: M13A, @m13a_emu, «Call», «Mute», «Media, files and links · 10» with 4 previews, «Photos 2», «Files 5», «Links 2», «Places 1» (files: pdf, t300, 2 × t200, x.apk; the original photo counts as a photo). «Attachments» tabs: Photos (2 tiles, one «ORIG»), Files («Search by name», 5 rows, x.apk «Can install an app»), Links (example.org and @m13a_emu with the message text), Places («Pin», 39.23726, -123.15003). The ORIG tile opens through the chooser in Google Photos (`content://app.ottermsg.filecontent/6/IMG_…jpg`); the compressed one opens the in-app viewer with «Show in chat» → the chat scrolled to that photo |
| 7 | A creates group A+B, sends a file; group info | media card; opens the tabs | PASS 2026-11-28: group «M13 Group» (2 members), PDF sent; group info «Media, files and links · 1» → «Attachments / M13 Group», Photos tab first («No photos yet»), Files tab lists «m13-test.pdf / 3,1 КБ · 28 Nov · You» |
| 8 | During a transfer the node goes away; then it comes back and the app comes to the foreground | notification and service gone within ~60 s; resume on foreground | PASS 2026-11-28 (fresh A process): 300 MB send 07:52:34, «Sending file · 2 %» 07:52:41, A Home and node `x` stopped 07:52:42; notification stayed at «5 %» until 07:53:42, logcat 07:53:41 «connection down for 60000 ms: transfer lease released», notification and service gone at 07:53:45 (~61 s). `x` back 07:54:19: nothing started in the background for 20 s. A to the foreground 07:54:39: service and «Sending file · 8 %» at 07:54:42 (resumed, not from 0) … «98 %» 07:55:10, gone 07:55:12; message «Read» |
| 9 | B: fresh install of the M12 app (0.14 build, named 0.13.0), new account `m13c_emu`; A sends a file | «📎 Файл: … — обновите Otter, чтобы открыть» | PASS 2026-11-28: list and bubble «📎 Файл: m13-test.pdf (3,1 КБ) — обновите Otter, чтобы открыть»; no crash |
| 10 | (owner) PDF send, download, open | opens in a viewer, saves to Downloads | — |
| 11 | (owner) ~500 MB video on Wi-Fi, app in the background | «Отправка файла · N %» / «Загрузка файла · N %», gone at the end | — |
| 12 | (owner) 1.5 GB file | «Файл больше 1 ГБ — отправить нельзя» | — |
| 13 | (owner) original-quality photo from the camera | the received file has no location | — |
| 14 | (owner) `.apk` | warning tile and «Открыть файл приложения?» | — |
| 15 | (owner) profile, tabs, «Показать в чате» | counts and lists right, jump works | — |
| 16 | (owner) group info | media card opens the tabs | — |
| 17 | (owner) a phone still on 0.14 receives a file | «📎 Файл: … — обновите Otter, чтобы открыть» | — |

Bug found (row 2): **only the first file transfer of an app process gets the transfer service.** Same A process
(started 07:45 with `force-stop` + start, chat open): 100 MB at 07:46 → «Background started FGS … FileTransferService»
07:46:03, notification shown; 100 MB at 07:47:05 (upload 07:47:07–07:47:16) → no notification, no service, no FGS
start; Home, reopen, 100 MB at 07:48:27 → again none. The first process after onboarding never showed it for the
300 MB upload at 07:15 (only the 3 KB PDF had gone before it). In row 8 the restart after the offline stop did work in
the same process. No exception or `TransferWatcher` warning in logcat. Cause: the `TransferWatcher` debounce was starved by
chunk progress writes; fixed in `bc4a785`.

Re-run of row 2 with `bc4a785` (2026-11-28, same scratch nodes, debug APK rebuilt): the emulators had come back from
an older boot snapshot (accounts of the M11 run), so both got a fresh install of the new build and new accounts
`m13a2_emu` (A) / `m13b2_emu` (B), each with a new invite. In one A process (pid unchanged throughout, chat open,
right after sign-up) three 100 MB random files one after another:

| File | Sent | Service and «Sending file · N %» | Gone (notification and service) |
|------|------|----------------------------------|---------------------------------|
| `r101.bin` | 08:18:09 | FGS start 08:18:09; 14 % 08:18:14 … 86 % 08:18:23 | 08:18:25 |
| `r102.bin` | 08:19:04 | FGS start 08:19:06; 16 % 08:19:08 … 89 % 08:19:17 | 08:19:20 |
| `r103.bin` | 08:19:57 | FGS start 08:19:59; 18 % 08:20:02 … 89 % 08:20:10 | 08:20:13 |

B (Android 11) downloaded `r103.bin` (tap 08:20:54): «Downloading file · 19 %» … «98 %», service and notification
gone at 08:21:09; «Save to Downloads» sha256 `a4c444c1…b63a775` = A's file. No crash in either logcat, no WARN or
ERROR in the node logs.

Also checked / noticed:

* No crash in either logcat (`-b crash` empty for the app, no `FATAL EXCEPTION`); no WARN or ERROR line in either
  node's log.
* B (Android 11): the system file picker (DocumentsUI) did not react to taps on any file (Downloads, grid and list
  view, also a filtered view), so no upload from Android 11 was tried; this looks like the emulator's picker, the
  app's request is a plain `OpenDocument("*/*")`.
* Once during the run B's `adb reverse` was gone and the app process had been removed by the system (exit-info
  `empty`, not a crash); after `adb reverse` again and a restart, the waiting message arrived.
