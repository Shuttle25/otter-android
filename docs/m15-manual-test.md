# M15 manual test (pinned messages)

App 0.18.0 (22), debug build of `m15` (HEAD `1acf36b`); nodes: the M13/M14 throwaway build (server code unchanged
except the proto copy). Rows 1–7 ran on 2026-11-30 on the development PC; "—" = not run yet (owner: phones on the real
nodes).

Setup: a throwaway two-node network `x`/`y` in a scratch directory (not `.dev-mesh/`, dev passphrase, `--plain`
endpoints on **127.0.0.1**, `[mesh] allow_plain`, no FCM key, no TURN), as in `m14-manual-test.md`: the M14 scratch
admin state, binaries and node configs copied to a new directory (paths fixed), fresh node data directories (manifest
imported), the emulators reach the nodes only through `adb reverse` (A: `tcp:9381` → `x`; B: `tcp:9382` → `y`), the
nodes replicate over loopback. The invites came from the throwaway `otter-admin` build with an in-memory keyring (the
desktop keyring was not used).

Two emulators, debug builds (`x86_64`, no Firebase), headless, cold boot, app language English (the strings below are
the Russian originals): **A** = `m8_api34` (Android 14), account `m15a_emu` («M15A»), on `x`; **B** = `m8_api30`
(Android 11), account `m15b_emu` («M15B»), on `y`. Fresh installs (`adb install -g`), each joined with its own
`invite bootstrap` link. Without FCM a phone only gets messages while its app is in the foreground. Screens with
`uiautomator dump` and `screencap`; notifications with `dumpsys notification --noredact` (active records and the
app's posts-today counter). The group rows used A + B (a group of two).

| # | Step | Expected | Result |
|---|------|----------|--------|
| 1 | A and B chat 1:1 (3 texts from A, 2 from B); A long-presses a text → «Закрепить» → «У обоих» | dialog «Закрепить сообщение?» with «У обоих» / «Только у меня» / «Отмена»; A and B see the strip; B gets a grey line «<A> закрепил(а) «…»», no notification, chat list preview and unread count unchanged | PASS 2026-11-30: menu «Copy / Pin / Delete for me»; dialog «Pin message?» with «For both of us», «Only for me», «Cancel». «For both of us» → A: strip «Pinned · Second_A_text» with the list icon, grey line «You pinned “Second_A_text”». B (chat open): same strip and «M15A pinned “Second_A_text”» within ~5 s; no app notification record on B. B back to the chat list: preview «You: B_second_text» (the last real message), no unread badge |
| 2 | B long-presses the pinned message → «Открепить» → «Открепить у всех» | both strips gone; A gets a grey line | PASS 2026-11-30: B's menu shows «Unpin»; dialog «Unpin message?» with «Unpin for everyone», «Only for me», «Cancel». «Unpin for everyone» → B's strip gone, «You unpinned “Second_A_text”». A was on the chat list meanwhile: preview stayed «B_second_text», no unread badge, no notification; opening the chat: no strip, grey line «M15B unpinned “Second_A_text”» |
| 3 | A pins another message «Только у меня» | A sees the strip; B sees nothing | PASS 2026-11-30: A: strip «Pinned · Third_A_text», no grey line; B (chat open): no strip, no line. A's «Unpin» on its private pin unpins at once (no dialog) |
| 4 | A sends 11 texts and pins each «У обоих» | both end with 10, the oldest gone; list newest first | PASS 2026-11-30: «Pin_01» … «Pin_11», each pinned for both right after sending. Both strips «Pinned · 1 of 10 · Pin_11». List icon → «Pinned messages» on A and B: 10 rows Pin_11, Pin_10 … Pin_02 (newest first, sender and «30 Nov» above each, an «Unpin» icon at the end); Pin_01 gone on both |
| 5 | Tap the strip repeatedly | jumps to the pinned message with a highlight; the strip moves to the next older pin; cycles | PASS 2026-11-30: each tap scrolls to the strip's message, highlights its row and moves the strip on: 1 of 10 (Pin_11) → 2 of 10 (Pin_10) → … → 10 of 10 (Pin_02) → 1 of 10 (Pin_11) → 2 of 10. Note: the jumped-to message lands at the bottom edge of the list, partly under the «scroll down» button (`shots/r5-tap2.png`: «Pin_10» highlighted, its text half covered); readable, the highlight band is clear |
| 6 | Group «M15 Group» (A + B): A pins «У всех»; B hides it «Только у меня» | B sees strip + line; after hiding, B's strip loses it, A keeps it | PASS 2026-11-30: group dialog «Pin message?» with «For everyone», «Only for me», «Cancel». B was on the chat list when A pinned «Group_pin_me»: the row stayed «M15A: Group_pin_me, 2 unread» (unread not raised by the pin). Opening it: strip «Pinned · Group_pin_me» and «M15A pinned “Group_pin_me”». B (not admin) → «Unpin» → dialog «Unpin for everyone» / «Only for me» → «Only for me»: B's strip gone, no line; A keeps the strip |
| 7 | Pin a photo and a file | snippets «📷 Фото…», «📎 name» in strip/list | PASS 2026-11-30: A sent a JPEG (system photo picker) and `notes-m15.txt` (📎 → «File»), pinned both «For both of us». Grey lines «You pinned “📷 Photo”» / «You pinned “📎 notes-m15.txt”»; B's strip «1 of 10 · 📎 notes-m15.txt»; both lists start «📎 notes-m15.txt», «📷 Photo», Pin_11 … Pin_04 (Pin_02, Pin_03 dropped). Note: A's strip showed «2 of 10 · 📷 Photo» after the new pins, because A had left the strip on «2 of 10» by tapping in row 5 (the strip keeps its position instead of jumping back to the newest pin) |
| 8 | 0.17 app on B, A pins for both | B shows nothing, nothing breaks | — owner row (no 0.17.0 APK available on the development PC, building is not allowed in this run) |
| 9 | (owner) pin «У обоих» in a 1:1 chat | the other phone shows the strip and a grey line, no sound | — |
| 10 | (owner) pin «Только у меня» | the other sees nothing | — |
| 11 | (owner) group: someone else unpins for everyone | the strip goes on every phone, grey line | — |
| 12 | (owner) hide a shared pin «только у меня» | gone only on that phone | — |
| 13 | (owner) strip taps and the list screen | strip tap cycles and jumps; the list screen unpins | — |
| 14 | (owner) pin in «Новости Выдры» | works there too | — |
| 15 | (owner) restore a backup on a spare phone | pins are back | — |

Also checked / noticed:

* Extra notification check (B on the chat list, app in foreground): A sent «Notif_check» in the group → B's app posts
  went from 19 to 21 today (the message notification); A then pinned it «For everyone» → posts stayed at 21, the
  active notification still «M15 Group: M15A / Notif_check», the row «M15A: Notif_check, 1 unread». The pin's grey line
  causes no notification and no unread.
* No crash in either logcat (`-b crash` empty, no `FATAL EXCEPTION`); no WARN or ERROR line in either node's log.
* A file bubble in the English UI shows the size as «18 Б» (Russian unit); not part of M15, noted for the owner.
