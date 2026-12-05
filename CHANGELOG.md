# Changelog — Otter app

All notable changes to the Android app. Versions are `versionName (versionCode)`; dates are build dates (UTC).
Design decisions are numbered `Dnnn` in [otter-docs](https://github.com/Shuttle25/otter-docs) `00-decisions.md`;
milestones are in `09-roadmap.md`. The matching node changes are in
[otter-server/CHANGELOG.md](https://github.com/Shuttle25/otter-server/blob/main/CHANGELOG.md).

## 0.21.0 (25) — 2026-12-03 — M18 design polish (server unchanged)

- Colours (D170): every colour role of the theme now comes from Otter's palette, so menus, dialogs, bottom sheets,
  switch tracks, the pin strip and the «Приложение устарело» banner no longer show Material's default lilac, in
  light and dark.
- Settings: section headers «Общие», «Приватность», «Данные», «Звонки», «Сеть»; the network row is titled «Сеть» and
  shows the connection state under it. «Состояние сети» shows readable reasons instead of English codes, and
  «Не ограничивать Otter» is a normal row with a chevron.
- Message menu: opens at the pressed message (below it, or above when there is no room), the message is highlighted
  while the menu is open, and every item has an icon.
- «Быстрые уведомления» is a status row («Работают» / «Недоступны»): no ripple, no chevron. «Фото и память»:
  «Сохранять в галерею» is a normal switch row, sizes are subtitles.
- «Блокировка приложения», «Резервная копия», «Фраза восстановления» and the invite error share one layout (icon, text,
  full-width button). The phrase screen offers «Включить блокировку Otter» and shows the phrase when you come back.
- Titles match the row that opens them («Пригласить в семью», «Медиа, файлы и ссылки»); counts in the contact profile
  are on the right. One search field, with a magnifier, in New chat, New group and Add members.
- Call screen: short captions under the buttons («Микрофон», «Завершить», «Динамик», «Камера», «Экономия»,
  «Повернуть»), readable over video in the light theme too; a data-saver icon.
- Empty lists (photos, files, links, places, pinned messages, no people) show a small icon above the text.
- Room unchanged (v15); no server change (server 0.14.0).

## 0.20.0 (24) — 2026-12-01 — M17 security pass (server 0.14.0)

- Signed prekey rotation (D163): every 7 days the phone makes a new signed prekey and a new Kyber prekey and publishes
  them; replaced ones are kept 30 days for messages already on their way. Registration, restore and «Этот телефон
  снова главный» start again at id 1. The desktop rotates the same way (shared engine).
- Frame guard (D164): every connection to a node (pinned and unpinned WSS, plain `ws://`, both layers of the restore
  tunnel) reads WebSocket frame headers as they arrive and drops the connection before a frame over 4 MiB is read
  («Журнал подключений»: `limit: frame`). After a failed upgrade at most 64 KiB more are read (`limit: http`); node
  connections are never reused.
- Version at login and outdated banner (D165): the app sends its versionCode and client kind at login (nodes keep
  counts only). When the network's minimum app version is above this one, the chat list shows «Приложение устарело
  для этой сети» with «Обновить» (opens «Новости Выдры», shown when a newer APK is offered); the app keeps working.
- Argon2 profile 2 (D168): new and changed backup passwords use 128 MiB, t 4. A phone with only a decoy republishes it
  once with the new numbers. A phone with an older backup asks once «Обновите защиту копии» (password checked first,
  then a new backup); after «Позже» the «Резервная копия» row shows a dot and the same action. Out of memory during
  the derivation shows «Недостаточно памяти для защиты копии» / «Недостаточно памяти для восстановления». One
  `otter-kdf` log line per derivation (time and heap, no secrets).
- Notes:
  - Restoring a backup made with 0.20.0 needs app 0.20.0 (older apps refuse the new numbers as «Копия повреждена»).
  - Registration is refused when the phone's clock is more than 5 minutes ahead of the node (server 0.14.0 checks
    the new prekeys' time, as it already did for every later upload).
  - The app requests a large heap (`android:largeHeap`), since profile 2 needs about 135 MiB of Java heap.
  - Desktop backups stay P1 until a new password is set there: the desktop has no «Обновите защиту копии» prompt.
- Room unchanged (v15, key–value settings only). Needs server 0.14.0 on every node first.

## 0.19.0 (23) — 2026-11-30 — M16 profile photos

- Profile photos (D162): Settings → Профиль → camera badge → «Выбрать фото» / «Сделать фото» / «Удалить фото»; the M14
  editor crops a round 1:1 frame (rotate, mirror). JPEG ≤ 640 px, ≤ 96 KiB, no metadata; «Фото обновлено».
- The photo replaces the initials wherever a person is shown: chat list, chat header, group members, message info,
  contact profile, call screen and the incoming-call notification. Groups keep initials / the family picture; people
  found only in search keep initials. Tap a photo in a profile → full screen (pinch zoom, no save/share).
- Sent end-to-end encrypted as `Content.profile` (`ProfileUpdate`) to chat partners and group members (on change, and
  once before the next message to anyone who has an older one); nodes never see it. Every incoming photo is checked
  (contact, shared chat or group, version, JPEG header 64..640 px, size). Older apps ignore it.
- Room v15 (`avatars`, `avatar_sent`); backups keep photos (`BackupSnapshot.avatars`). No server code change (proto
  copy only).

## 0.18.0 (22) — 2026-11-30 — M15 pinned messages

- Pinned messages (D161): long-press a text, photo, file or place → «Закрепить» — «У обоих» / «У всех» or «Только у
  меня»; «Открепить» the same way (a shared pin can also be hidden «Только у меня»). «Новости Выдры»: pins stay local.
- Strip under the chat header («Закреплённое сообщение» / «Закреплено · 2 из 3»): tap jumps to the message and shows
  the next older one; the list icon opens «Закреплённые сообщения».
- Up to 10 pins per chat (the 11th drops the oldest on every phone); a pin or unpin by someone else adds a silent grey
  line (no sound, no unread, not in the chat-list preview).
- New E2E content `Content.pin` (`PinMessage`); every incoming pin is checked (chat, membership, target, author,
  newer-wins); pins for messages not received yet wait up to 7 days. Older apps ignore pins.
- Room v14 (`pins`); backups keep pins (`BackupSnapshot.pins`). No server code change (proto copy only).

## 0.17.0 (21) — 2026-11-30 — M14 photo editor and alignment

- Photo editor before sending (D159): «Изменить» in the photo preview opens crop (Свободно · Исходный · 1:1 · 4:3 ·
  3:4 · 16:9, pinch to zoom for fine crops), «Повернуть» (90° counter-clockwise) and «Отразить»; the preview then shows
  the result with «Изменено». The edit is applied once to the full-resolution photo at send time; edited photos carry
  no metadata. «Без сжатия» + edit sends a JPEG (quality 95, long edge ≤ 4096 px) without the «Сжать / Отправить как
  есть» question.
- Alignment pass (D160), 25 fixes from the 2026-11-30 audit: composer buttons and field on one axis (48 dp field, camera
  beside it); file bubble tile slot; undecryptable message as a centred chip; message info names; group name centred;
  group and new-chat rows on one text line; call buttons on one grid; initials no longer grow with the font setting,
  status icons do; settings, notifications, photo storage and network screens on one text line and one trailing edge;
  recovery phrase grid with a fixed number column; centred button labels; centred welcome and progress screens;
  restore word numbers inside the fields; «Открыть в картах» aligned with the names.
- Screenshot and bounds tests guard every fix. No server change, no protocol change, Room schema unchanged (v13).

## 0.16.0 (20) — 2026-11-29 — DSK1 engine split

- Internal: engine split for the desktop app (D152); no visible change.
- `core:database` and `core:data` keep their Android builds; their shared code (`src/main/kotlin`) no longer touches
  Android, which lives in `src/android/kotlin` behind small seams (app folders, network, foreground, photos and
  metadata, MIME types, picked files, gallery).
- New plain-JVM modules `core:database-jvm` and `core:data-jvm` compile the same engine for the desktop; 108 shared
  engine tests also run there.
- Room schema unchanged (v13); no server change.

## 0.14.0 (18) — 2026-11-26 — M12 per-chat mute

- Any chat can be muted: 1:1, group and «Новости Выдры» (D146).
- Bell button in every chat's top bar, with a snackbar.
- Chat list: 🔕 after the title, grey unread badge, long-press «Без звука» / «Включить уведомления».
- A muted chat makes no sound and shows no notification (a shown one is cleared); unread still counts.
- Calls and missed calls from a muted chat still ring and show.
- Room v12 (`conversations.muted`); backups keep mutes (`BackupConversation.muted`, `BackupSnapshot.news_muted`).
- Nodes are never told which chats are muted; no server change.

## 0.13.0 (17) — 2026-11-26 — M11 location sharing

- 📎 menu «Фото» / «Местоположение» (D143).
- Send a pin, or share live for 15 min / 30 min / 1 h / 8 h / until stopped, in 1:1 and group chats.
- `LiveLocationService` (location foreground service, no open connection, D142).
- MapLibre 11.13.5; map pieces load only through Otter nodes (`tiles.get`), never from outside services (D144).
- Location bubble with a map snapshot, live map, sharing strip; Room v11 (`live_locations`).
- Group outbox expiry fixed (D140).
- Release APKs are 64-bit only (arm64-v8a, D145): 53.5 MB → 49.9 MB.
- Needs nodes 0.13.0.

## 0.12.0 (16) — 2026-11-26 — M10 video calls

- Camera on/off at any time in a 1:1 call; only the user's tap turns it on (D125).
- 720p ≤ 1.5 Mbit/s with automatic downgrade; «Экономить трафик» (360p ≤ 500 kbit/s).
- Front/back camera switch, picture-in-picture.
- On a weak link video pauses and the call continues with voice, resuming by itself.
- Older apps (0.11) still get audio: the first offer is audio-only, video is added by a re-offer.

## 0.11.0 (15) — 2026-11-19 — M9.5 member privacy

- «Написать» and the group pickers show only related, chat and group contacts and members who opted in (D136); Room v10.
- Exact `@username` search with a person card; tappable `@username` in messages; «Поделиться именем пользователя».
- «Показывать меня в каталоге сети», off by default.
- Unknown senders and group members fetched by id.
- Network code on the join screen and in «Состояние сети», with each node's version; «Сеть изменилась» warning (D139).
- Includes everything from 0.10.1.

## 0.10.1 (14) — 2026-11-18 — M9.4 operations hardening

- App lock with PIN or biometrics; private notifications while locked; calls still answer (D121).
- «Запрет скриншотов».
- «Состояние сети» with per-node history and the battery-optimization helper (D123).
- «Оформление» (light / dark / system); «Фраза восстановления» viewable again after unlocking the phone (D124).
- Settings as one list in the guide's order; ticks design B (teal read badge); news without the sender line.

## 0.10.0 (13) — 2026-11-16 — M9.3 lost phones and network-bound signatures

- Record signatures v2, bound to the network id (D109, D110).
- Lost-phone re-key: the chat moves to the new account, «ключ безопасности изменился»; «Код аккаунта» in Профиль (D111, D112).
- Room v9 (`rekeys`); group states of revoked or re-keyed signers refused (D134).
- Restore through a `no_backups` node's tunnel with TLS pinned to the target (D114).

## 0.9.1 (12) — 2026-11-15 — M9.2 membership checked by every phone

- Phones verify invite chains, revocations and invite rights themselves (D104).
- «Участник удалён»: revoked contacts can't message or call; groups drop them and rotate keys.
- Invite links carry the signed invite; old links stop working.
- Restore of a clashed name tries `name#tag`; restore attempts are throttled, not locked (D105).
- Bounded TURN answers; revoked or future-dated callers don't ring (D108).

## 0.9.0 (11) — 2026-11-15 — M9.1 the phone trusts no node

- Client-owned KDF profiles; restore verifies signed backup metas and directory entries.
- «Этот телефон снова главный».
- Envelopes are used only after verification; receive limits and bounded picture decoding.
- Secure screens for secrets; redacted shared log; release signing key required.
- «Пробуждение через Google» switch (off = 15-minute saver check, no own keep-alive connection).

## 0.8.2 (10) — 2026-11-14

- Asks once for full-screen call notifications on Android 14+.

## 0.8.1 (9) — 2026-11-13

- Calls crashed in release builds: WebRTC and jni_zero classes kept from R8.

## 0.8.0 (8) — 2026-11-13 — M8 audio calls

- 1:1 audio calls over WebRTC (Opus), signaling inside Signal-encrypted messages (D76–D81).
- «Звонки только через сервер» (default on, hides IP addresses).
- Full-screen ringing, Telecom `ConnectionService`, call screen, missed-call entries.
- Call lines in the connection log.

## 0.7.0 (7) — 2026-11-13 — M7 DPI transports

- «Журнал подключений» with «Поделиться» (D74).
- Failure classes and endpoint demotion on throttling.

## 0.6.0 (6) — 2026-11-12 — M6.5 Otter news

- Read-only «Новости Выдры» chat with notifications.
- «Обновить» button: the APK is downloaded from the nodes and checked by SHA-256 (D68).
- Release signing; app version and build hash at the bottom of Settings.

## Before 0.6.0 — 2026-11-10 … 2026-11-12 — M0–M6

- M0: multi-module project, Hilt, Room + SQLCipher, BIP-39 seed, Ed25519; manifests verified on the phone.
- M1: onboarding by invite, libsignal 1:1 chats, outbox, chat list, ✓/✓✓/read.
- M1.5: profile editing, pinned TLS.
- M2: mesh — node selection race, manifest updates, 24 h resend.
- M3: groups with sender keys.
- M4: photos (gallery/camera, preview with caption, viewer, save to gallery).
- M5: FCM wake-up with a battery-saver fallback, notifications with reply and read.
- M6: password backup and restore.
