# Colin watch face v4 — redesign proposal (2026-12-22)

Co-designed per `WATCHFACE_CODesign_BRIEF_2026-12-19.md` (Sculptor / Letters Wait brief):
glanceable with time first, severity as a word before color, missing readings named
missing (never invented), no new dependencies, graceful plain-text fallback, health
shapes as enum tags only. Every shown element maps to a receipt (per the 2026-12-14
design inventory axiom).

## Wireframe options

All options: 480x480 round AMOLED, true black `#000000`, 38dp side padding
(content 328px < 339px inscribed square — circle-safe, verified 2026-12-14), monospace.

### Option A — "Big clock, quiet chrome" (RECOMMENDED, implemented)

```
        21:47 // 82%
        ● LINK: HOT
        BIO: STEADY
        ──────────────
   ┌──────────────────┐
   │ ▲ TRANSMISSION   │
   │ FROM: RIG        │
   │ preview preview  │
   │ preview preview  │
   │ [ TAP TO READ ]  │
   └──────────────────┘
   [ 🎙 VOICE ] [ 💬 MACROS ]
```

- Clock is the hero: 30sp bold, battery inline at 14sp. Link and BIO are one quiet
  10sp line each, word-first (`LINK: HOT` / `LINK: DOWN` / `STANDBY`).
- Message box owns the middle (weight=1), preview 11sp / 5 lines, 10dp padding.
- Buttons 44dp tall (Wear touch-target floor), 11sp labels.

### Option B — "Center hero clock"

Clock dead-center at 40sp; link + BIO as a single footer line; message box shrinks to
a 3-line strip above the buttons. More glanceable time, less message room — rejected:
the transmission box is the comms surface, it needs the space.

### Option C — "Minimal single line"

One line: time + link + BIO inline; message = badge count only, tap opens reader.
Rejected: hides the last transmission's author/preview, which is the receipt the user
actually glances at.

## Interaction model (unchanged from v3, re-sized)

- Face: tap message box → full-screen reader. Long-press clock → IP config dialog.
  Tap BIO line → clear verbal self-report override. Tap state card → dismiss.
- Reader: ACK / REPLY / CLOSE, all 44dp. Tap outside card dismisses (never blocking).
- State card: rare event flash only (rig verdict ELEVATED, DOSE CONFIRMED), banner
  word first, color second, auto-dismiss 4s.
- Incoming transmission: LRA double pulse + header flips to `▲ TRANSMISSION [HH:mm:ss]`;
  older than 10 min it is named `▲ STALE [HH:mm:ss]`, never shown as fresh.

## Plain-text fallback

The whole UI is already plain `TextView`/`Button` on black — no images, no custom
canvas. Degraded fallback = reader layer only: `AUTHOR:` / `TIMESTAMP:` / body /
ACK-REPLY-CLOSE, which renders legibly even if the CRT drawables fail. Layout
defaults are honest placeholders (`--:-- // --%`, `○ 8765 STANDBY`, `BIO: --`,
`FROM: —`, "No transmission received this session.") so nothing invented is ever
shown before the first receipt arrives.

## Receipt map (every element → its receipt)

| element | receipt |
|---|---|
| clock / battery | system clock + battery intent |
| link line | last `/inbox` poll status code |
| BIO line | sensor event enum tag (rig `[SOMATIC]` verdict or sensor fallback); raw HR/RMSSD never shown on glass |
| message box | last accepted inbox item id + timestamp, 10-min STALE gate |
| state card | rig verdict / dose-confirmed event only, rate-limited 60s |

## Changes in this branch

- `app/src/main/res/layout/activity_colin_terminal.xml` — full v4 layout (option A),
  all view ids unchanged (pure layout change, no Kotlin edits required).
- Honest layout defaults replace the phantom `13:00 // 82%` / `DR. JOHN H. WATSON`
  strings in the XML itself (code already overrides at runtime; now the layout agrees).
- This design doc.
