# Watchface design inventory — 2026-12-14 (design pass opened by Sculptor)

Axiom: **every element shown must correspond to a receipt, or not be shown.**
An element that asserts an unverified state is a defect, not decoration.

## Face layer (`layoutWatchFace`)

| element | data source | receipt | state |
|---|---|---|---|
| `tvClock` | `clockTicker` runnable, system clock | system clock + battery | layout default was a fake "13:00 // 82%" — fixed to `--:-- // --%` |
| `tvSocketStatus` | `pollRigInbox` HTTP result | last poll's status code | default claimed `LINK: HOT` before any poll — fixed to `○ STANDBY` |
| `tvBiometrics` | HR sensor events via `onSensorChanged` | sensor event; RMSSD is null on this watch and stays `--` | honest already |
| `tvMsgHeader` / `tvMsgAuthor` / `tvMsgPreview` | `renderLatestMessage()` from the last accepted inbox item | bridge message id + its timestamp, with a 10-minute STALE gate | Kotlin defaults were the phantom `DR. JOHN H. WATSON` — fixed in code (53ed56e); layout defaults fixed now |
| `tvMsgTapPrompt` | static hint, no claim | n/a | fine |
| `btnDictate` / `btnMacros` | actions, no claim | n/a | fine |
| `circumferenceRing` | decorative frame line | n/a (no data claim) | built in `372f428`, **not yet verified on device** — wireless debugging was off at build time |

## Reader layer (`layoutReaderView`)

| element | data source | receipt | state |
|---|---|---|---|
| `tvReaderAuthor` / `tvReaderTime` / `tvReaderBody` | same message as the face, one renderer | same | defaults fixed to `—` / "No transmission received this session." in `53ed56e` |
| padding | round mask: 480px circle, inscribed square ~339px | geometry | was 8dp (clipped `AUTHOR:`) — now 26dp/30dp in `53ed56e`, verified by screenshot |
| ACK / REPLY / CLOSE | actions | n/a | fine |

## Verified on device (screenshots, 2026-12-14)

- empty state: `▲ NO TRANSMISSION`, `FROM: —` (20:25)
- stale gate: `▲ STALE [19:47:11]` for a 40-minute-old packet (20:27)
- reader: `AUTHOR: RIG` unclipped, `STALE SINCE:` label

## Pending device verification

- the circumference ring (`372f428`) — needs wireless debugging on to install and photograph.

## Known display-tier defects elsewhere (host app, not this face)

- "share this session" button sits next to a stop control and reads as transcript-sharing; it ended a
  live session tonight. Labeling defect, host app, Sculptor's side.

## Ring decision — RESOLVED 2026-12-14 ~22:56 (commit 5a7a082, device-verified)
- Symptom: ring sat at ~87% of the glass radius; negative margin alone was clipped at the inset window edge (measured r=208/240 in 480px screencaps, both -14dp and -23dp).
- Fix: edge-to-edge window in ColinTerminalActivity.onCreate (FLAG_LAYOUT_NO_LIMITS + LAYOUT_STABLE/FULLSCREEN/HIDE_NAVIGATION) + ring margin -16dp. Screencap after deploy shows the 1dp dim-amber ring hugging the glass edge.
- Receipt: design_ring_e2e.png (scratch), CI run 49402499790, install Success 22:56:22.
- Loudness stays at 1dp #7A4A10 — bezel line, not a highlight (2dp full orange was device-verified too loud, commit d437dfe).
