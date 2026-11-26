# M10 manual test (1:1 video calls)

App 0.12.0 (16). Server-side rows are in `otter-server/docs/m10-manual-test.md`.

Setup: a throwaway local two-node network `x`/`y` with TURN as in `otter-server/docs/m8-manual-test.md` ("Local
two-node run"), nodes built from the `m10-video` branch, `relay_kbps` unset (→ 2000), no FCM key. Two emulators,
debug builds (`x86_64`, no Firebase), app language English (the strings below are the Russian originals):

* **A** = `m8_api34` (Google APIs, Android 14), `-camera-front emulated -camera-back virtualscene`, account `m10a_emu`
  (joined with an `invite bootstrap` link), connected to `x`;
* **B** = `m8_api30` (Google APIs, Android 11), `-camera-front emulated` (the AVD also has an emulated back camera),
  account `m10b_emu` (joined with A's family invite, QR decoded on the PC); pinned to `y` with
  `iptables -A OUTPUT -p tcp -d 192.168.x.y --dport 9381 -j REJECT` **inside the emulator** (`adb root`), nothing on
  the PC.

«Звонки только через сервер» on for both (default). Invite links typed in 25-character chunks and compared with
`uiautomator dump`. Without FCM a phone rings only while its app is in the foreground or a few seconds after (M8
findings), so B kept the chat open (row 4: the screen was locked right before the call). Lock screens for rows 4
and 9: a throwaway PIN set with `locksettings set-pin`, cleared afterwards. "Within ~2 s" times were measured from
`adb exec-out screencap` sequences on the other emulator. Emulator scenes are mostly static, so the video encoder
used far less than the caps (typically 30–300 kbit/s); the caps themselves are covered by the unit tests (Task 10)
and by the capture formats in logcat.

Results: 2026-11-26 emulator run. "—" = not run yet (owner: the two phones, the real nodes, Bluetooth).

| # | Step | Expected | Result |
|---|------|----------|--------|
| 1 | A calls B (relay-only), B answers; A taps the camera the first time | Android asks for the camera on A; after «Разрешить» A shows its tile (mirrored, front); B shows A's video within ~2 s; B's camera stays off; speaker turns on on both | PASS 2026-11-26: camera dialog on A, mirrored front tile, B showed A's video 2.3 s after the tap (incl. camera start); B's camera off; speaker on both (the emulators only have the speaker route, so the earpiece → speaker switch itself is an owner check, row 16) |
| 2 | B taps the camera, then «Сменить камеру» on B | both videos; B's tile un-mirrored with the back camera; A sees the back camera | PASS 2026-11-26: B's tile un-mirrored after the switch, A sees B's back camera; also A switched to the `virtualscene` back camera (un-mirrored tile, B saw the room scene) |
| 3 | A taps the camera off | A's tile gone; B shows A's avatar within ~2 s | PASS 2026-11-26: avatar on B < 1 s after the tap |
| 4 | A calls B with A's camera on before B answers; B's screen locked | B's full-screen ringing shows name and buttons only, no video; after Accept B's camera is off and B sees «Разблокируйте телефон, чтобы видеть видео» until unlocked, then A's video | PASS 2026-11-26 (adapted, see note 1): full-screen ringing over the lock screen with name, «Incoming call», Decline/Accept only; A's camera button disabled until the answer, A turned it on right after B accepted; B: avatar, «Unlock the phone to see video» + «Unlock», no camera start in B's log; after the PIN A's video within 1 s |
| 5 | Deny the camera on B (first tap) | «Нет доступа к камере»; «Настройки» opens Otter's system page; after allowing there, the next tap works | PASS 2026-11-26: «No access to the camera» + «Settings» → Otter's App info; allowed under Permissions → Camera; the call went on and the next tap started the camera |
| 6 | «Экономить трафик» on in the call (A camera on), 60 s; then off, 60 s | node log for A's allocation: peak `to_peer` ≤ ~600 kbit/s during saver, ≤ ~1600 kbit/s without | PASS 2026-11-26 (see note 2): in-call saver switched A's capture 1280x720@30 → 640x360@20 and back (logcat); relay on `x` 85–107 kbit/s with saver, 25–149 without; whole-call saver allocation peak 192, other calls without saver 336–515; one earlier call's line had a single 3152 kbit/s second (no drops), not reproduced |
| 7 | Settings → Подключение → «Экономить трафик в видеозвонках» on; new call, camera on | the in-call saver button is already on; the setting itself is unchanged by in-call toggles | PASS 2026-11-26: row «Save data in video calls» (no section headers any more); in-call button on, capture 640x360@20; after toggling it off in a later call the setting was still on; switched off again |
| 8 | B presses Home while A's video is shown (API 34 and API 30) | B goes into a 9:16 picture-in-picture window with A's video; its end-call action ends the call on both | PASS 2026-11-26: A (API 34) Home → `mode=pinned`, PiP with B's video, A's camera kept sending; B (API 30) Home → `mode=pinned`, bounds 297×528 (9:16) with A's video; B's PiP «End call» action ended the call on both (no CallService left) |
| 9 | A (camera on) presses power (screen off), waits 10 s, powers on, unlocks | B shows A's avatar within ~2 s; nothing while locked; A's video back after the unlock without a new permission prompt | PASS 2026-11-26 after fix `75ec9ef` (see Findings): avatar on B 0.9 s after power; on the lock screen A shows «Unlock the phone to see video», B keeps the avatar; after the PIN A's video on B in 1.4 s, no prompt |
| 10 | Throttle A to 200:200 kbit/s with both cameras on, 60 s; then `network speed full` | both screens «Видео приостановлено: слабая связь» within ~10–15 s, audio continues; after the limit is removed video returns within ~2 min (test bursts) and the notice goes away | PASS 2026-11-26: «Video paused: weak connection» on both between 10 and 19 s (polled every ~9 s), call timer and audio relay went on; after `speed full` video and notice back after 133–143 s (the limit was lifted just after a burst, so the next one came ~2 min later; 15 s ≥ 400 kbit/s then resumed) |
| 11 | A on 0.11.0 (debug build of the M9.5 merge commit: `git worktree add /tmp/otter-0110 <that commit>`) calls B on 0.12.0, and the other way round | calls connect with audio; on the 0.12.0 side the camera button is disabled with «У собеседника старая версия»; the 0.11.0 side shows nothing new | PASS 2026-11-26 (roles swapped: B ran 0.11.0 from `cbd0fb5`, A 0.12.0): A→B and B→A connected with audio; A's camera and saver buttons disabled with «The other person has an old version»; B's screen unchanged (no video buttons); no native crash in either logcat |
| 12 | `adb install -r` 0.12.0 over 0.11.0 on B | account and chats kept; the next call works with video | PASS 2026-11-26: same account, chat and call lines (incl. the 0.11 calls) kept; the next call reached video both ways (rows 1–3) |
| 13 | (owner) both phones 0.12.0, relay only, 5-min video call via the relays: camera on/off, switch, PiP, saver | clear video and audio for 5 min; «Журнал подключений» `call:relay-…` | — |
| 14 | (owner) one phone on a hotspot limited to ~200 kbit/s | the call turns to audio with «Видео приостановлено: слабая связь» on both instead of dropping; video comes back when the limit is removed | — |
| 15 | (owner) answer while the caller's camera is on | the answering phone's camera stays off; its lock screen and incoming notification show no video | — |
| 16 | (owner) Bluetooth headset in a video call | audio stays on the headset (no forced speaker) | — |
| 17 | (owner) «Запрет скриншотов» on (M9) in a video call, then PiP | screenshot black; PiP window black or hidden per Android; the call goes on | — |
| 18 | (owner) node logs after row 13 | `turn allocation closed … to_peer_peak_kbps` ≤ 2000, `rate_limited` false on a good link | — |

Also checked (deferred from Tasks 13/14), API 34: `dumpsys activity services app.ottermsg` shows the call service
with `types=00000084` (phoneCall | microphone) while ringing and answered, `types=000000C4` (+ camera) while the
camera is on and `00000084` again after it is turned off. The camera permission dialog appears on the first tap only
(rows 1, 5).

Notes:

1. Row 4 as written cannot happen since amendment A: the first offer is audio-only and the caller's camera button
   stays disabled until the add-video re-answer, so "camera on before B answers" is impossible. The privacy part of
   the row (no video while ringing or locked, B's camera off after Accept) was checked with A's camera turned on
   right after the answer.
2. Row 6/18 and server row 3: one allocation line (A's allocation in the first 10-minute call: camera start, camera
   switches, PiP, in-call saver toggles) had `to_peer_peak_kbps` 3152 with `to_peer_dropped` 0 and average 129. The
   relay's token bucket holds one second of `relay_kbps`, so a single one-second window can carry up to twice the
   rate after a quieter moment without drops. A dedicated repeat (camera on, three camera switches, 2 min) peaked
   at 515. Likely an emulator burst (queued packets after a host stall), not confirmed; owner row 18 checks peaks on
   real phones.

## Findings fixed during the run

* `75ec9ef` — on Android 14 the call screen never noticed the unlock: SystemUI sends `ACTION_USER_PRESENT` under its
  own uid, so the `RECEIVER_NOT_EXPORTED` receiver was not even in the broadcast's receiver list
  (`dumpsys activity broadcasts history`). After an unlock the screen kept «Разблокируйте телефон…» and A's camera
  stayed paused until the activity was restarted. The receiver is now exported (the action is protected; only the
  platform can send it); `UserPresentReceiverTest` checks the flag. API 30 was not affected (no export flags).

## Not fixed (noted)

* While the screen is off or locked the camera keeps capturing (logcat `Camera fps`), only sending stops; the system
  camera indicator stays on. This matches the plan (the track is detached, the capturer stays open) but the owner may
  want the capturer stopped on lock.
* When the remote camera turns off, the other screen shows a black frame for ~0.5 s before the avatar.
