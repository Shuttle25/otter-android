# M16 manual test (profile photos)

App 0.19.0 (23), debug build of `m16` (HEAD `09b16fa`); compatibility row: the 0.18.0 (22) debug build from M15;
nodes: the M13–M15 throwaway build (the nodes only relay the encrypted `ProfileUpdate`, no server change needed for
these rows). Rows 1–6 ran on 2026-11-30 on the development PC; "—" = not run yet (owner: phones on the real nodes).

Setup: a throwaway two-node network `x`/`y` in a scratch directory (not `.dev-mesh/`, dev passphrase, `--plain`
endpoints on **127.0.0.1**, `[mesh] allow_plain`, no FCM key, no TURN), as in `m15-manual-test.md`: the M15 scratch
admin state, binaries and node configs copied to a new directory (paths fixed), fresh node data directories (manifest
imported), the emulators reach the nodes only through `adb reverse` (A: `tcp:9381` → `x`; B and C: `tcp:9382` → `y`),
the nodes replicate over loopback. The invites came from the throwaway `otter-admin` build with an in-memory keyring
(the desktop keyring was not used).

Emulators, debug builds (`x86_64`, no Firebase), headless, cold boot, app language English (the strings below are the
Russian originals), at most two running at a time (the others booted later and synced on opening the app): **A** =
`m8_api34` (Android 14), account `m16a_emu` («M16A»), on `x`; **B** = `m8_api30` (Android 11), account `m16b_emu`
(«M16B»), on `y`; **C** = `Medium_Phone_API_35` (Android 15), account `m16c_emu` («M16C»), on `y`; for row 5 C was
reinstalled with the 0.18.0 build and a fresh account `m16c18_emu` («M16C_old»). Fresh installs (`adb install -g`),
each joined with its own `invite bootstrap` link. Without FCM a phone only gets messages while its app is in the
foreground. Screens with `uiautomator dump` and `screencap`; test pictures pushed to A's `Pictures/` (a 1600×1200
four-colour quadrant JPEG, a 1600×1200 smiley JPEG, a 4000×3000 noisy smiley JPEG of 6.6 MB). Record sizes were read
from node `x`'s database (read-only `sqlite3` on `mailbox` ⋈ `records`, for a recipient whose emulator was off).

| # | Step | Expected | Result |
|---|------|----------|--------|
| 1 | A and B chat 1:1 (texts both ways). A: Settings → Профиль → camera badge → «Выбрать фото» → test JPEG → editor → «Готово». B (app open) checks chat list, chat header, A's contact profile; taps the avatar | editor: round 1:1 frame, no ratio chips; snackbar «Фото обновлено»; A's own avatar shows the photo; B shows A's photo in the list, header and profile; tap → full-screen viewer, Back closes | PASS 2026-11-30: 3 texts from A, 2 from B. Profile: big «M» avatar with a camera badge; sheet «Choose photo» / «Take photo» (no «Remove photo» while no photo is set). System photo picker → editor «Cancel / Reset / Done», the quadrant picture with a round white frame (1:1), dimmed outside, «Rotate» and «Mirror», no ratio chips. «Done» → snackbar «Photo updated», the profile avatar shows the quadrants; A's Settings row and the chat-list corner avatar too. B had the chat open: the header avatar changed to the quadrants within ~5 s without any new message (eager send); chat list row and A's contact profile show it; tapping the profile avatar opens a black full-screen viewer (square photo, «Close» ✕), Back returns to the profile |
| 2 | Group: C (who only found A by username search) checks A's avatar; A creates «M16_Group» (A + B + C; C never chatted 1:1 with A); A sends a group message | C sees initials before; after A's group message C sees A's photo in the members list | PASS 2026-11-30: C's «Find @m16a_emu» sheet shows «M16A» with initials «M». C turned on «Show me in the network directory» so A could pick C in «New group». After creation, before any group message, C's group members list showed A with initials. A sent «Group_hello_A» → C's members list shows A with the quadrant photo. Group bubbles have no per-sender avatar in this app (only the sender name above the bubble), so the «sender avatar» check is n/a; the photo shows wherever a person avatar is drawn. Node `x` held the group `ProfileUpdate` for C (offline later) as a 43,571-byte record (the big photo of row 4) |
| 3 | A: «Удалить фото» | B and C show A's initials again (after sync) | PASS 2026-11-30: the sheet now has «Remove photo»; dialog «Remove profile photo?» «Cancel» / «Remove photo» → A's avatar back to «M». C (group info open) showed «M» for A within ~6 s; B was off, booted afterwards and opened the app: chat list row for M16A shows «M» |
| 4 | Very large photo (4000×3000 JPEG, 6.6 MB) | saves (scaled to 640, ≤ 96 KiB); B shows it | PASS 2026-11-30: editor opened in a few seconds with the round frame; «Done» → «Photo updated» within a few seconds. B (app open on the chat list) showed the smiley in the M16A row; A's contact profile → viewer shows it square and sharp. The encrypted group copy waiting on node `x` for C was 43,571 bytes (≤ 96 KiB incl. encryption overhead) |
| 5 | Compatibility: 0.18.0 build on C (fresh account), chat with A; A sets a photo and sends a message | C shows initials, message arrives, nothing breaks | PASS 2026-11-30: C (0.18.0, «M16C_old») wrote first, A replied; A set the quadrant photo (eager `ProfileUpdate` to C) and sent «After_photo_to_old_C». C: header and chat list show «M» for A, all three messages there; C's «Old_C_still_works» reached A. C's logcat: no crash, no app warnings or errors |
| 6 | Backup restore: A turns on Backup (Settings → Резервная копия), reinstalls, restores; A sends to B | A's own photo is back; B gets A's photo again exactly once | PASS 2026-11-30: «Turn on» with a backup password → «Last backup: November 30 at 8:22 AM». Uninstall, install, «Restore my account» → invite link → «Username and backup password» → chats back (M16C_old, M16_Group, M16B), the chat-list corner avatar, Settings row and Profile show the quadrant photo; tapping it opens the full-screen viewer. B was off; A sent 3 texts to B: node `x` got one 6,077-byte record (the photo `ProfileUpdate`) + 1,959 bytes for the first text, then only 1,959-byte records for the next two (no storm). B booted later: all three texts and «M16A restored their account», A's photo in list, header and group members; B's reply reached A |
| 7 | (owner) set a photo from the camera | the other phone shows it in the chat list, header and profile; tap → full screen | — |
| 8 | (owner) a family member who only shares a group | sees the photo | — |
| 9 | (owner) remove the photo | initials everywhere | — |
| 10 | (owner) a phone on 0.18 | shows initials and keeps working | — |
| 11 | (owner) restore a backup on a spare phone | photos are back | — |

Also checked / noticed:

* No app crash on B, C (0.19 and 0.18) or A after the app was installed: `-b crash` empty on B and C, no
  `FATAL EXCEPTION`. A's crash buffer has one framework NPE at 07:47:51 (`ConfigurationController.updateLocaleListFromAppContext`
  in `handleBindApplication`, no app frames) while the previous run's app was being uninstalled, before 0.19.0 was
  installed; not M16. No WARN or ERROR line in either node's log.
* Own photo viewer: tapping the own avatar on Settings → Профиль opens the same full-screen viewer.
* Not M16 (seen while B or C was offline and synced later): a group chat's list preview stays on «M16A created the group
  “M16_Group”» (stamped with the receive time) although «Group_hello_A» came after it; likewise «M16A restored their
  account» is placed below the texts A sent after the restore.
