# DSK1 manual test (engine split, no visible change)

App 0.16.0 (20), debug build of `c133bcb` (branch `dsk1-split`); upgrade source: the M13 debug build 0.15.0 (19) of
`otter-android` main `7957560`, built before any emulator was started. Nodes built from `otter-server` main
(`0cdc99b`) with `nice -n 15 go build`. Rows 1–7 ran on 2026-11-29 on the development PC; "—" = not run yet (owner:
phones on the real nodes).

Setup: a throwaway two-node network `x`/`y` in a scratch directory (not `.dev-mesh/`; the M12 scratch network copied,
dev passphrase, `--plain` endpoints on **127.0.0.1**, `[mesh] allow_plain`, no FCM key), fresh node data. The
emulators reach the nodes only through `adb reverse` (A: `tcp:9381` → `x`, `tcp:3478` → `x`'s TURN; B: `tcp:9382` →
`y`, `tcp:3479` → `y`'s TURN); the nodes replicate over loopback. Both nodes have `[turn]` on loopback (`relay_ip =
"127.0.0.1"`, ports 49160–49200, `allow_private_peers`). News: the network's own throwaway news key (scratch
`news.seed`, never the desktop keyring); invites from a throwaway `otter-admin` build with an in-memory keyring. The
owner's servers were never contacted.

Two emulators, debug builds (`x86_64`, no Firebase), headless, app language English (the strings below are the
English UI; sizes are always shown with Russian units): **A** = `m8_api34` (Android 14), account `dsk1a_emu`, on `x`;
**B** = `m8_api30` (Android 11), account `dsk1b_emu`, on `y`. Both started as fresh installs of the M13 build
(`adb install -g`), each joined with its own `invite bootstrap` link, then upgraded in place with `adb install -r`.
Without FCM a phone only gets messages while its app is in the foreground, so B kept the app open unless the row says
otherwise. Screens with `uiautomator dump` and `screencap`; shade and service with `dumpsys notification --noredact`
and `dumpsys activity services app.ottermsg` every ~2 s.

| # | Step | Expected | Result |
|---|------|----------|--------|
| 1 | A on 0.15.0: sign up, send text + photo + file to B, Dark theme, app lock; `adb install -r` the 0.16.0 build | chats, photos, the file, settings and the app lock still there; new messages both ways | PASS 2026-11-29: on 0.15.0 A sent «hello from A on 0.15», a photo and `dsk1-test.pdf` (3,1 КБ), B downloaded the PDF; A set Appearance «Dark» and App lock (PIN, «Immediately»). 03:36:49 `adb install -r` → versionCode 20 / 0.16.0. Launch → «Enter PIN»; after the PIN: list «DSK1B, You: 📎 File, Read», chat with the text, photo and file (all «Read»), Dark theme. Tap on the PDF → chooser → `VIEW content://app.ottermsg.filecontent/… typ=application/pdf` (the stored parts still decrypt). «after upgrade to 0.16» reached B, «B replies after upgrade» reached A. B (Android 11) upgraded in place the same way: history and the downloaded PDF («Open») kept |
| 2 | Text, photo, «Без сжатия» photo, 100 MB file with notification, group message | all arrive; original photo without location and camera details; «Отправка файла · N %» / «Загрузка файла · N %», gone at the end; sha256 equal | PASS 2026-11-29 (both on 0.16.0): compressed photo «Read». Original: switch «Uncompressed / Original as a file. Location and camera details will be removed» → `IMG_20261129_033937.jpg, 31 КБ, uncompressed`; B downloaded it and «Save to Downloads»: 31 280 B, Pillow: no GPS IFD, no `TestMake`/`TestModel` (the source has GPS 52°31′ N 13°24′ E and both), pixels identical. `d100.bin` (100 MB random): A «Sending file · 11 %» … «96 %» with FileTransferService 03:40:52–03:41:06, both gone 03:41:08; B tapped «Download» and went Home: «Downloading file · 5 %» … «96 %» 03:41:50–03:41:58, gone 03:42:00; B «Save to Downloads» sha256 `dc998a97…50291d07` = original. Group «DSK1 Group» (A + B): «group hello on 0.16» → B, «B in group» → A |
| 3 | A: backup to nodes; fresh install; restore with username + password | chats, contacts, groups back; messages flow | PASS 2026-11-29: Settings → Backup → password → «Turn on»: «Last backup: November 29 at 3:45». `adb uninstall`, `adb install -g` 0.16.0, «Restore my account» → network link (a new bootstrap invite) → «Username and backup password» → list with «DSK1 Group» and «DSK1B»; the 1:1 chat has every text, photo and file row (media «Not in the backup» / «The file is not in the backup», as designed, D55), Dark theme kept. «after restore» in the group → «Read»; B shows «DSK1A restored their account» |
| 4 | Location pin; 15-min live share | pin arrives; live position moves on B; share ends by itself | PASS 2026-11-29: «Send my current location» → B «📍 Location» (39.23726, -123.15003, the emulator's fix at that moment). «15 minutes» at 03:51 → strip «You are sharing your location», LiveLocationService on A; B «Live location, 52.52000, 13.40500 · 15 min left»; `geo fix` moved → B «52.52500, 13.41000 · Updated just now». Checked at 04:07: ended by itself, see note 1 |
| 5 | Audio call A → B | rings; connects; audio both ways; call lines; relays released | PASS 2026-11-29: A «Connecting…» → «Ringing…»; B heads-up «DSK1A / Incoming call» (channel `calls`), «Answer» 03:53:43 → timers on both; `otter_turn_relayed_bytes_total` 28 766 → 48 874 B in 20 s, one allocation on each node; A «End call» → «Outgoing call · 0:50» / «Incoming call · 0:50», allocations 0 on both |
| 6 | News published | arrives on both, shown in «Новости Выдры» | PASS 2026-11-29: `announce --ru --en --allow-plain` 03:55:02 (x ok, y ok) → both lists «Otter News, Test news DSK1, 03:55, 1 unread», notification on channel `news`; B opens it: «Otter, Test news DSK1» |
| 7 | Android 11 (`m8_api30`) receives and downloads | as on Android 14 | PASS 2026-11-29: B is `m8_api30`; on 0.16.0 it received and downloaded the original photo and the 100 MB file in the background (row 2), the PDF opened on 0.15 stayed «Open» after the upgrade (row 1), and it took the call (row 5) |
| 8 | (owner) the update installs over 0.15.0 on a real phone | chats intact | — |
| 9 | (owner) a file and a photo send and arrive | arrive, open | — |
| 10 | (owner) a call works | connects, audio both ways | — |

No crash in either logcat (`-b crash` empty, no `FATAL`); no WARN or ERROR line in either node's log.

Notes:

1. Live share end: checked at 04:07:09 (started 03:51): LiveLocationService gone on A, no «You are sharing your location»
   strip, both bubbles «Live location, 52.52500, 13.41000 · Live location ended».
2. The app lock was set on the 0.15 install of A (row 1); the restore in row 3 is a fresh install, so it starts without one
   (the lock is not part of backups). The Dark theme came back with the restore.
