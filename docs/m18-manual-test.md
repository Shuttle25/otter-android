# M18 manual test (design polish)

App 0.21.0 (25), debug build of `m18-design`; no server or protocol change (server 0.14.0 unchanged, so any dev mesh works).
Decision D170. "—" = not run yet. Rows 1–14 are the findings F1–F14; rows 15–21 are the final reviewer's walk-through checks.

Setup: emulators `m8_api34` (Android 14) in light and dark, and `m8_api30` (Android 11) at font scale 1.3 (`adb shell settings put system font_scale 1.3`); debug builds, headless. No Gradle build runs while the emulators run. Two accounts on a dev mesh for the conversation and call rows.

| # | Step | Expected | Result |
|---|------|----------|--------|
| 1 | F1: open a message menu, the attach menu, a dialog (e.g. «Удалить у меня»), a bottom sheet, the switches in Settings (on and off) and the «Приложение устарело» banner, in light and dark | no lilac anywhere; containers are the grey-green steps of the palette; text readable in both themes | — |
| 2 | F2: Settings, top to bottom, at font 1.3 on `m8_api30` | headers «Общие», «Приватность», «Данные», «Звонки», «Сеть» in that order on the 16 dp gutter, each row under its header; no clipped header | — |
| 3 | F3: the last row of Settings while connected and with the network off | the title is «Сеть» in both states; the status is the subtitle; a tap opens «Состояние сети» | — |
| 4 | F4: «Состояние сети» with a node that is down | the reason is Russian text («Узел недоступен», …), no raw `unreachable`; «Не ограничивать Otter» is a row with an icon and a chevron | — |
| 5 | F5: long-press a message in a chat | the bubble's row is highlighted while the menu is open; the menu opens at the bubble, not over the header; every item has an icon; the highlight clears on back, outside tap and after «Копировать» | — |
| 6 | F6: Settings → Уведомления | «Быстрые уведомления» is a status row «Работают» / «Недоступны»: no ripple, no chevron | — |
| 7 | F7: Settings → Фото и память | «Сохранять в галерею» is a switch row on the gutter; «Временные файлы» and «Фото на телефоне» show the size as a subtitle, no bold sizes | — |
| 8 | F8: Settings → Блокировка приложения (off), Резервная копия (off), Фраза восстановления on a phone without screen lock | the same layout: icon in a circle, text, a full-width button; the phrase screen offers «Включить блокировку Otter», which opens Lock | — |
| 9 | F9: Invite screen with the node unreachable | «Повторить» is the same full-width button as «Включить» on Lock | — |
| 10 | F10: Settings → «Пригласить в семью»; contact profile → «Медиа, файлы и ссылки» | each screen's title equals the row that opened it | — |
| 11 | F11: contact profile | the counts of «Медиа, файлы и ссылки» and «Места» are trailing text before the chevron, in the same style | — |
| 12 | F12: New chat and New group | the member search field has the magnifier in both; same look, a clear button when text is typed | — |
| 13 | F13: a video call and an audio call (dark) | captions «Микрофон», «Завершить», «Динамик», «Камера», «Экономия» (and «Повернуть» in video); none clipped at font 1.3; data saver has its own icon | — |
| 14 | F14: Фото и файлы tabs (photos, files, links, places) of a chat with no media, and the pinned list with no pins | a small icon above each empty text, in light and dark | — |
| 15 | Light theme (system light) video call | the captions over the remote video are readable (white with a shadow); with no video they are the normal grey on the dark call background | — |
| 16 | Message menu on the latest message, on a message in the middle of the screen and on a tall message (taller than half the screen) | the menu never covers the top bar; it opens below the message, above it when there is no room, otherwise at the bottom of the window; every item is reachable | — |
| 17 | Message menu highlight and bursts | the highlight clears after every close; with the menu open, scroll the message away and back: no menu reappears; after a burst of incoming messages (send 10 from the other phone) no menu appears on its own | — |
| 18 | Group info: tap a member row | the member menu opens below the row | — |
| 19 | Phrase → lock → back: with no Otter lock, open «Фраза восстановления» → «Включить блокировку Otter», set a PIN, press back | the phrase screen asks for the PIN / phone authentication (the auth prompt), not the old «turn on lock» text | — |
| 20 | Add members (group info → Добавить): the search field | the magnifier is shown, same look as New chat | — |
| 21 | TalkBack: Notifications «Быстрые уведомления»; contact-profile count rows; the call controls | the status row is read as text, not as a "button"; the contact-profile rows announce "button"; each call control is read once (no separate caption) | — |
