# M11 manual test (location sharing)

App 0.13.0 (17), server 0.13.0. Rows 1–6 ran on 2026-11-26 on the development PC; "—" = not run yet (owner: two phones
on the real nodes).

Setup: a throwaway two-node network `x`/`y` in a scratch directory (not `.dev-mesh/`, dev passphrase, `--plain`
endpoints, `[mesh] allow_plain`, no TURN, no FCM key), binaries from `make build` on `m11-location`, created as in
`otter-server/docs/m8-manual-test.md` ("Local two-node run") but on **127.0.0.1** instead of the LAN address: the PC's
application firewall drops connections from new binaries to the LAN address, loopback is allowed. The emulators reach
the nodes through `adb reverse` (A: only `tcp:9381` → `x`; B: only `tcp:9382` → `y`), which also pins each phone to
its node without iptables; the nodes replicate over loopback.

* `x` has `[tiles] upstream = "https://127.0.0.1:9443/{z}/{x}/{y}.pbf"`, `cache_mb = 64`. The upstream is a small
  Python `http.server` with a self-signed certificate for `IP:127.0.0.1`; it answers any `{z}/{x}/{y}.pbf` (z ≤ 14)
  with a generated vector tile (OpenMapTiles layer names: `water`, `park`, `building`, `transportation`), **gzip for
  even x+y, plain otherwise**. Only `x`'s process trusts that certificate (`SSL_CERT_FILE=<cert> otter-node run …`;
  Go reads it on Linux); no switch was added to the node.
* `y` has no `[tiles]` section (no upstream): every piece it serves comes from `x` over the peer session.

Two emulators, debug builds (`x86_64`, no Firebase), app language English (the strings below are the Russian
originals): **A** = `m8_api34` (Android 14), account `m11a_emu`, on `x`; **B** = `m8_api30` (Android 11), account
`m11b_emu`, on `y`. Both joined with their own `invite bootstrap` link (typed in 25-character chunks, compared with
`uiautomator dump`); A found B with «Имя или @username» → «Найти @m11b_emu». Positions with `adb emu geo fix` at two
public landmarks; the walk was 10 points 20 s apart on a straight line between them (~1.9 km, ~210 m per step).
B kept the chat or the live map open (no FCM). Lock screen for row 5: a throwaway PIN (`locksettings set-pin`),
cleared afterwards.

| # | Step | Expected | Result |
|---|------|----------|--------|
| 1 | A: 📎 → «Местоположение» → «Отправить моё местоположение» (after `geo fix`) | B gets a bubble with a map picture and the right place | PASS 2026-11-26 after fix `e3fe8ea`: B's bubble «Местоположение», 52.51628, 13.37770 · ±5 м, map picture with the pin; the pieces came to B through `y` from `x`. First run (before the fix): right place, but both bubbles showed the coordinates card (see Findings) |
| 2 | A: «Делиться в реальном времени» → «15 минут» while `geo fix` walks the route (a point every 20 s); B opens the live bubble | notification «Вы делитесь местоположением» on A; B's dot moves; `y` (no upstream) gets pieces only through the peer | PASS 2026-11-26 after fix `50f0c68`: B's coordinates followed every 1–2 points (52.51608 → 52.51454 within 20–40 s of each point, the last point 52.51454, 13.35016), the map moved under the dot at zoom 14 and loaded new pieces as it went. `y`: `tiles_served 30`, `tiles_peer 30`, `tiles_upstream 0`; `x`: `tiles_served 23`, `tiles_upstream 19`, `tiles_cache_hits 4`; `otter-node status --line` `tiles=30/0` and `tiles=23/4`. A: `LiveLocationService` `types=00000008` (location), channel `location`, `vis=PRIVATE`. First run (before the fix) the coordinates moved the same way but the live map stayed on the world view |
| 3 | A: notification «Остановить» | the service stops; B shows «Трансляция завершена» | PASS 2026-11-26: no `LiveLocationService` left on A; B's bubble «Трансляция завершена» 2 s after the tap (B's chat open). On B's live map the ended share becomes «Точка на карте» at its last position |
| 4 | A: «Пока не остановлю», then `adb -s emulator-5554 reboot`, open the app | B shows the share ended once A's app starts | PASS 2026-11-26: B kept «Обновлено только что» through the reboot (no updates, nothing ended); 11 s after A's app was opened (and `adb reverse` set again) B showed «Трансляция завершена»; no service on A after the reboot |
| 5 | Lock screen on B, A sends a pin | B's notification «📍 Местоположение», no coordinates | PASS 2026-11-26: lock screen «M11A / 📍 Местоположение»; `dumpsys notification --noredact`: `android.text=📍 Местоположение`, no coordinate anywhere in the dump; chat list line «📍 Местоположение» |
| 6 | Picker without the location permission: «Не разрешать» once, «Разрешить», «Не разрешать» again, then «Открыть настройки» | after the first refusal «Разрешить» asks again; after the second the button is «Открыть настройки» and opens Otter's app page; after allowing there the picker finds the position | PASS 2026-11-26 on A (API 34: «Don't allow» twice → «Open settings» → App info → Permissions → Location «Allow only while using the app» → back: «Определяем местоположение…», then the position) and on B (API 30: «Deny», then «Deny & don't ask again» → «Open settings» → App info) |
| 7 | (owner) both phones 0.13.0: 📎 → «Местоположение» → «Отправить моё местоположение» | the other phone gets a bubble with a map and the right place | — |
| 8 | (owner) drag the map under the pin, «Отправить эту точку» | arrives at the dragged place | — |
| 9 | (owner) «Делиться в реальном времени» → «15 минут», walk ~100 m | notification «Вы делитесь местоположением»; the other phone's dot moves within about a minute while its chat is open | — |
| 10 | (owner) «Остановить» from the notification | the other phone shows «Трансляция завершена» | — |
| 11 | (owner) «Пока не остановлю», then restart the sharing phone | after it starts, the other phone shows the share ended | — |
| 12 | (owner) a phone on ru-1 opens the map in a new area | pieces load (through eeee); `deploy/status.sh` shows `tiles=` counts on both nodes | — |
| 13 | (owner) lock screen notification for a pin | «📍 Местоположение», no coordinates | — |

Also checked: no tile coordinates in either node's log (`grep` for the x and y of every piece the stub served: only
chance digit matches in node ids for the z0/z1 pieces), no WARN or ERROR lines; the stub saw 35 piece requests, all
from `x` (plus one `curl` check before the run; the emulators and `y` never reach it).

## Findings fixed during the run

* `e3fe8ea` — gzip map pieces drew nothing. Nodes keep pieces as the upstream sent them (usually gzip, D141) and
  `TileBridge` handed those bytes to MapLibre unchanged; MapLibre parses only plain tiles. With the mixed stub, plain
  pieces rendered and gzip pieces stayed blank (the picker map showed every other piece), and the bubble snapshot
  failed on a gzip piece, so both bubbles of row 1 showed the coordinates card. The bridge now unzips a gzip piece
  (at most 8 MiB unzipped, like the node; broken or larger → 404). `TileBridgeTest`: unzipped hand-over, cut-off
  stream and an over-limit piece → 404, exactly 8 MiB → 200. Note: MapLibre's own cache (30 days) still holds the
  raw gzip answers a build before this fix received, so bubbles drawn on such a build stay cards until the cache
  expires or the app data is cleared (debug builds only; no release had maps).
* `50f0c68` — the picker and the live map stayed on the world view. Both start at zoom 1 while the position (or the
  share) is still unknown; when it arrived the map moved to the place but kept zoom 1, because a camera change only
  moved the target. The map now also applies the screen's zoom when the screen asks for a different one (a new
  place alone still keeps the user's zoom). `MapCameraTest`.

## Not fixed (noted)

* The names under the dots on the map («Вы», the contact's name) were not drawn on the emulators; the dots and the
  list under the map were fine. Not an app bug: the headless emulators used the default GPU mode, which picked
  «Android Emulator OpenGL ES Translator (Google SwiftShader)», and that renderer draws no MapLibre text. Checked on
  `m8_api34` with a temporary debug build (MapLibre log on, the bridge logging glyph requests, `queryRenderedFeatures`
  on the name layer): the label feature was laid out and placed, the glyph ranges came through the bridge with the
  right bytes (`Noto%20Sans%20Bold/0-255.pbf` from MapLibre's cache equal to the bundled file,
  `Noto%20Sans%20Bold/1024-1279.pbf` → 200), no style or shader error — and the text was invisible on SwiftShader.
  The same APK on the same emulator started with `-gpu host` (Mesa) draws «You» and «Вы» under the dot. For map checks
  on emulators start them with `-gpu host`; the phones' own GPUs are covered by rows 7–9.
* Without FCM the receiver must be in the foreground to get updates (M8 findings); row 9 checks the behaviour on
  phones with push.
