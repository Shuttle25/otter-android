# M12 manual test (per-chat mute)

App 0.14.0 (18) (the emulator run used the debug build of `b17b865`, still named 0.13.0 before the version bump),
server unchanged 0.13.0 (nodes built from `m12-mute`, `dev-b41cbdd`). Rows 1–9 ran on 2026-11-26 on the development
PC; "—" = not run yet (owner: two phones on the real nodes).

Setup: a throwaway two-node network `x`/`y` in a scratch directory (not `.dev-mesh/`, dev passphrase, `--plain`
endpoints on **127.0.0.1**, `[mesh] allow_plain`, no FCM key), as in `m11-manual-test.md`: the emulators reach the
nodes only through `adb reverse` (A: `tcp:9381` → `x`, `tcp:3478` → `x`'s TURN; B: `tcp:9382` → `y`, `tcp:3479` →
`y`'s TURN), which also pins each phone to its node; the nodes replicate over loopback. Both nodes have `[turn]` on
loopback (`relay_ip = "127.0.0.1"`, ports 49160–49200, `allow_private_peers`) so the caller gets TURN credentials;
only ringing was checked, no call was answered.

* News: the network got its own news key. `otter-admin news init` keeps the key in the desktop keyring, so it was
  not used; instead a throwaway `otter-admin` build (a copy of `cmd/otter-admin` with an extra file that calls
  `keyring.MockInit()` and loads the seed from a scratch file) and a generated key listed in the scratch
  `news_keys.json`, then `manifest sign`. Announcements: `announce --ru ru.txt --en en.txt --allow-plain`
  (both nodes `ok`).

Two emulators, debug builds (`x86_64`, no Firebase), headless, app language English (the strings below are the
Russian originals): **A** = `m8_api34` (Android 14), account `m12a_emu`, on `x`; **B** = `m8_api30` (Android 11),
account `m12b_emu`, on `y`. Fresh installs (`adb install -g`), each joined with its own `invite bootstrap` link
(typed in 25-character chunks, compared with `uiautomator dump`); A found B with «Имя или @username» →
«Найти @m12b_emu». Without FCM a phone only gets messages while its app is in the foreground (M8 findings), so B
kept the chat list open unless the row says otherwise. Shade checked with
`adb -s emulator-5556 shell dumpsys notification --noredact` (`android.title` / `android.text` of `app.ottermsg`
records), the list with `uiautomator dump` and `adb exec-out screencap -p`.

Baseline before muting: A's first message «hello from A» and a first announcement both posted on B (channel
`messages` «M12A / hello from A», channel `news` «Новости Выдры: Выдра / Test news 1 (M12)»), B in the foreground
on the chat list.

| # | Step | Expected | Result |
|---|------|----------|--------|
| 1 | B opens the chat with A, taps the bell | snackbar «Уведомления выключены», bell turns to 🔕 («Включить уведомления») | PASS 2026-11-26: snackbar «Notifications off», the bell's description changed to «Turn on notifications», crossed-out bell icon; list row «M12A, muted, …» (`chats_muted_label`) |
| 2 | B opens «Новости Выдры», taps the bell | same snackbar; news chat muted | PASS 2026-11-26: «Notifications off»; list row «Otter News, muted, …» |
| 3 | B on the chat list: A sends 2 messages, then a news item is published | B's shade stays empty; list shows 🔕 after both titles, grey «2» on A's row and grey «1» on the news row | PASS 2026-11-26: no `app.ottermsg` record in `dumpsys notification` 8 s after the announce; screenshot: 🔕 after «Otter News» and «M12A», grey badges «1» and «2»; last lines «Test news 2 (M12, muted)», «muted test 2». A's two messages stayed «Delivered» (no read receipt from the muted unread chat) |
| 4 | A calls B (muted chat; A's «Позвонить всё равно» after the no-push warning) | B rings | PASS 2026-11-26: heads-up «M12A / Incoming call» with Decline/Answer, channel `calls`, `category=call`, `importance=4`; A showed «Ringing…» |
| 5 | A hangs up before B answers | missed call still shown | PASS 2026-11-26: «Missed call / M12A» (channel `missed_calls`); A's row «Missed call», grey «3» |
| 6 | B long-presses A's row → «Включить уведомления»; A sends a message | the message notifies; badge back to the accent colour, no 🔕 | PASS 2026-11-26: menu with one item «Unmute» (bell icon); after it «M12A / after unmute» posted (channel `messages`) next to the missed call; green «4», no 🔕 |
| 7 | B long-presses A's row → «Без звука» while A's message notification is shown | the shown message notification is cleared; calls' notifications stay | PASS 2026-11-26: «M12A / after unmute» gone at once, «Missed call / M12A» kept; row «M12A, muted» |
| 8 | B: force-stop the app, start it; A sends a message | mute kept after the restart; no notification | PASS 2026-11-26: both rows still muted after the restart; «after restart muted» arrived (grey «5»), shade empty (force-stop had removed the old ones) |
| 9 | B: news bell → on; a news item is published | snackbar «Уведомления включены»; the news notifies | PASS 2026-11-26: «Notifications on»; «Otter News: Otter / Test news 3 (M12, unmuted)» posted |
| 10 | (owner) mute a 1:1 chat with the bell | snackbar «Уведомления выключены», 🔕 in the list; messages from it make no sound and no notification, the grey count grows | — |
| 11 | (owner) same for a group | as row 10 | — |
| 12 | (owner) mute «Новости Выдры» | the 0.14.0 news (or the next one) does not notify | — |
| 13 | (owner) a call from the muted contact | rings | — |
| 14 | (owner) long-press → «Включить уведомления» | the next message notifies | — |
| 15 | (owner, optional) backup → restore on a second phone | the mutes are kept | — |

Also checked:

* B in the background (Home, 30 s, connection closed without FCM), A sent «while B in background» (stayed «Sent»
  on A); nothing in B's shade; on the next start B received it in the muted chat (grey «6») and posted nothing.
* The bell on A (Android 14): «Notifications off» / «Notifications on» snackbars, the description switches
  «Turn off notifications» ↔ «Turn on notifications».
* No crash in either logcat (`-b crash` empty for the app, no `FATAL`); no WARN or ERROR line in either node's log.

No app bugs found.
