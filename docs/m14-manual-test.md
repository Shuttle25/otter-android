# M14 manual test (photo editor, aligned screens)

App 0.17.0 (21), debug build of `m14-edit` (HEAD `5b57d46`); nodes: the M13 throwaway build (server code unchanged
since M13). Rows 1–6 ran on 2026-11-30 on the development PC; "—" = not run yet (owner: phones on the real nodes).

Setup: a throwaway two-node network `x`/`y` in a scratch directory (not `.dev-mesh/`, dev passphrase, `--plain`
endpoints on **127.0.0.1**, `[mesh] allow_plain`, no FCM key, no TURN), as in `m13-manual-test.md`: the M13 scratch
admin state and node configs copied to a new directory, fresh node data directories (manifest imported), the
emulators reach the nodes only through `adb reverse` (A: `tcp:9381` → `x`; B: `tcp:9382` → `y`), the nodes replicate
over loopback. The invites came from the throwaway `otter-admin` build with an in-memory keyring (the desktop keyring
was not used).

Two emulators, debug builds (`x86_64`, no Firebase), headless, cold boot, app language English (the strings below are
the Russian originals): **A** = `m8_api34` (Android 14), account `m14a_emu`, on `x`; **B** = `m8_api30` (Android 11),
account `m14b_emu`, on `y`. Fresh installs (`adb install -g`), each joined with its own `invite bootstrap` link. Without
FCM a phone only gets messages while its app is in the foreground, so B kept the chat open. Screens with
`uiautomator dump` and `screencap`; received files pulled and read on the PC with Pillow (`python3 -I`). Test picture:
a 1600×1200 JPEG with four coloured quadrants (top left red, top right green, bottom left blue, bottom right yellow),
EXIF GPS (52°31′ N, 13°24′ E), Make `TestMake`, Model `TestModel` (Pillow), pushed to A's `/sdcard/Pictures/` and
media-scanned; A picked it in the Android 14 system photo picker.

| # | Step | Expected | Result |
|---|------|----------|--------|
| 1 | A: 📎 → «Фото» → the quadrant JPEG → «Изменить» → «1:1» → «Повернуть» → «Отразить» → «Готово» → send; B opens it and saves it to the gallery | preview «Изменено»; B: square photo; colours where the math says | PASS 2026-11-30: the preview has the «Edit» pill top right; the editor opens with «Free» selected, «Reset» greyed, the white frame on the whole photo. «1:1» → centred square frame (red/green/blue/yellow inside, the side strips dimmed); «Rotate» turns the picture a quarter counter-clockwise (green top left, yellow top right, red bottom left, blue bottom right) and keeps the square frame and «1:1»; «Mirror» flips it left–right (yellow, green / blue, red). «Done» → preview shows that square picture and «Edited». Sent 04:52; A's bubble and B's bubble both square, yellow TL, green TR, blue BL, red BR. B: tap → full-screen viewer with «Save to gallery» → `Pictures/Otter/Otter_….jpg`, 1200×1200 JPEG, quadrant centres TL (239,220,20) yellow, TR (29,180,39) green, BL (30,60,220) blue, BR (220,30,30) red = one counter-clockwise turn of the 1:1 centre crop, then mirrored; no EXIF at all |
| 2 | A: same photo, «Без сжатия» on + «3:4» crop → send; B downloads, «Сохранить в Загрузки»; EXIF and size on the PC | no «Сжать / Отправить как есть» dialog; no GPS / Make / Model; JPEG; size of the edit, long edge ≤ 4096 | PASS 2026-11-30: preview «Edited» with a 3:4 portrait picture, switch «Uncompressed» on, «Send» → no dialog, straight to the chat: «File, IMG_20261130_045413.jpg, 11 КБ, uncompressed». B: «Download» → «Open», long-press «Save to Downloads» → `/sdcard/Download/IMG_20261130_045413.jpg` (11 256 B): JPEG 900×1200 (= 3:4 centre crop of 1600×1200), quadrants red/green/blue/yellow in place; EXIF empty (no GPS IFD, no Exif IFD), no `TestMake`/`TestModel` bytes |
| 3 | Editor: «3:4», «Повернуть», then the emulator turned to landscape and back; «Готово» | same ratio chip and same frame after each turn | PASS 2026-11-30: «3:4» + «Rotate» → the chip becomes «4:3» (the turn swaps the ratio) with a 4:3 frame on the turned picture. `user_rotation 1` (auto-rotate off): landscape editor with the same picture, frame and «4:3» selected (picture small: the chips and buttons take most of the 1080 px height). Back to portrait: chip «4:3», screen identical to the one before the turn (pixel diff of the editor area empty). «Done» → preview «Edited», turned picture |
| 4 | Reopen «Изменить» on an edited preview; «Сбросить»; «Отмена» and system Back; close the preview and pick again | previous edit there; reset → whole photo, «Сбросить» disabled; Cancel / Back change nothing; new pick unedited | PASS 2026-11-30 (on row 1's preview before sending): reopen → turned, mirrored picture with the square frame (the ratio chip shows «Free»: the chip is not part of the saved edit, by design in `PhotoEditorScreen`); «Reset» → original picture, whole-photo frame, «Reset» greyed; «Cancel» → preview still «Edited» with the square picture. Again reopen → «Reset» → system Back → still «Edited», quadrant colours unchanged (yellow/green/blue/red). Preview «Cancel» after row 3, 📎 → «Photo» → same file → no «Edited», editor opens on the whole photo with «Free» and «Reset» greyed |
| 5 | Drag a corner handle; pinch | frame changes, stays inside the photo | PASS 2026-11-30 for the drag, pinch not checked on emulator (`adb shell input` has no multi-touch): top-left handle dragged (85,800) → (340,1000): frame top-left moved to ~(318,980), the rest dimmed; dragged back out to (120,300), above the photo: the frame top stops at the photo's top edge (y 781). Dragging inside the frame towards the bottom left moves it and it stops at the photo's left edge (frame x 61–973, photo x 63–1017). «Done» → «Edited». Note: a first try that started the drag at x = 64 was taken by Android 14's back gesture (left screen edge) and closed the editor without changes, as Back should |
| 6 | Quick look: composer (empty and long draft), group info, Settings main screen | 📎, field, camera, send on one line; group name centred; texts on one start line, chevrons/switches at the edge | PASS 2026-11-30: composer empty: 📎, «Message» field, camera and send centred on one line (y 2253); a six-sentence draft grows the field to five lines and the three buttons stay on the bottom line. Group «M14 Group» (A + B): «Group» screen, «MG» picture centred, «M14 Group» centred under it with the pencil to its right, «2 members» centred; «Add members», «You» (admin chip at the end), «M14B», «Leave group» start on one line (x 180). Settings: row texts start at x 148 (Invite, Notifications, Appearance, Photos & storage, App lock, Block screenshots, directory, Backup, Recovery phrase, Connected, Calls only through the server), chevrons at x ~1027, switches end at 1037; the profile row's name starts at x 200 because of its larger picture. Nothing looked misaligned |
| 7 | (owner) crop a gallery photo to 1:1, send | the other phone sees a square | — |
| 8 | (owner) rotate + mirror a camera shot, send | the other phone sees it turned and mirrored | — |
| 9 | (owner) «Без сжатия» + crop | no «Сжать / как есть» question; the receiver's saved photo has no location | — |
| 10 | (owner) reopen «Изменить» before sending | the previous edit is there; «Сбросить» brings back the whole photo | — |
| 11 | (owner) composer | 📎, field, camera and send on one line; a long draft keeps the buttons at the bottom | — |
| 12 | (owner) group info | name centred under the picture | — |
| 13 | (owner) a call | the camera/saver buttons stand over mute/speaker | — |
| 14 | (owner) Settings and «Новая переписка» | texts start on one line | — |
| 15 | (owner) large font (Settings → Display → Font size max) | initials stay inside the circles, buttons with two-line labels are centred | — |

Also checked / noticed:

* No crash in either logcat (`-b crash` empty, no `FATAL EXCEPTION`); no WARN or ERROR line in either node's log.
* Editor ratio chips: the last chip «16:9» ends ~5 px from the right screen edge in portrait while «Free» starts 42 px
  from the left (the row is wider than the 1080 px screen); everything is readable and tappable.
* Preview of a portrait edit (row 2): the «Edit» pill overlaps the top 25 px of the picture; it stays readable.
* The ratio chip resets to «Free» when the editor is reopened (row 4), while the frame, turn and mirror come back; a
  later drag is then free-form. By design (the chip is not stored in the edit), noted for the owner.
