# COLIN FACE — ERGONOMICS PASS v4 (2026-12-16)

Scope: watch face and touch ergonomics of `colin-watchface` (kiosk home app,
Galaxy Watch 6, 450x450 px AMOLED = **240dp x 240dp logical**, density 1.875).
This pass changes layout and type only. No Kotlin behaviour, no protocol, no IDs.

## 1. Defects measured in v3

| # | Defect | Measured |
|---|--------|----------|
| 1 | Type too small to read at arm's length | 15 text sizes across 7 blocks, **8-13sp**; 8sp on this face is ~15px tall |
| 2 | Touch targets below the thumb floor | buttons **28dp and 32dp** tall (44dp is the floor on glass) |
| 3 | Round-mask clipping | three targets in one row in the reader; the outer two fall outside the chord at the bottom arc of a 240dp circle |
| 4 | Mixed symbol fonts | emoji (mic, speech bubble) + `^ o ENTER X` glyphs, three symbol fonts in one glance; emoji render as tofu on some Wear builds |
| 5 | Dead view | `tvMsgTapPrompt` existed in XML, never bound in code, duplicated the header |
| 6 | No ambient implementation | zero `isAmbient`/AOD handling anywhere in the activity: an always-on home face with no ambient path spends full black-AMOLED cost while the wrist is down |

## 2. The v4 scale (values/dimens.xml)

| token | size | used for |
|-------|------|----------|
| `t_primary` | 22sp | clock - glanceable held out |
| `t_body_large` | 15sp | reader body - sustained reading |
| `t_body` | 14sp | biometrics, message preview |
| `t_meta_bold` | 12sp | header, author, button labels |
| `t_meta` | 10sp | socket state, timestamp (never the reason you look) |

Rules: nothing below 10sp; body >= 14sp; clock >= 20sp. Every control is
`touch_target` = 44dp. Action rows are `action_row_width` = 176dp, centred, so
they stay inside the round chord where the circle narrows at the bottom.
Face padding 12dp, box padding 8dp.

## 3. Structure changes

- Reader: ACK is a full-width primary (filled amber). REPLY and CLOSE share one
  176dp row beneath it. Three-across is gone. All three IDs and their listeners
  are unchanged, so `btnReaderAck` enable/disable logic still works.
- Dashboard: DICTATE and MACROS stay in one row, now 44dp tall inside 176dp.
- Preview: `maxLines` 3 -> 4, `lineSpacingExtra` 2dp, at 14sp.
- Labels are ASCII: `DICTATE`, `MACROS`, `ACK`, `REPLY`, `CLOSE`. Nothing else.

## 4. Verification done in this pass

- XML parses (`ElementTree`), dimens parses.
- ID audit: 20 v3 IDs -> 19 v4 IDs, dropped `tvMsgTapPrompt` only; **zero** IDs
  bound by `ColinTerminalActivity.kt` are missing; no new IDs introduced.
- Type audit: v3 `8,8,9,9,9,9,9,9,9,9,10,10,10,13` sp -> v4 `10,12,12,12,12,12,
  12,12,14,14,15,22` sp.
- Height audit: v3 fixed heights `28dp, 32dp` -> v4 all `44dp` via token.
- ASCII audit: zero non-ASCII characters in the layout.

## 5. Not verified (honest limits)

- **No local build**: this box has no JDK and no Android SDK, so the APK is built
  only by GitHub Actions on push. Compilation and rendering are unproven until
  then, and unproven on device until sideloaded.
- No screenshot comparison against the real round mask; the 176dp column is
  arithmetic against a 240dp circle, not a photograph of the glass.

## 6. Open questions for Sculptor

1. Ambient/AOD: add a dimmed variant (clock + HR only, no preview), or leave the
   face interactive-only?
2. Is `CLOSE` needed as a target at all, now that ACK exists, or should back-swipe
   own dismissal?
3. Long-press: only the clock has one. Is there a case for long-press on the
   message box (e.g. mark unread / archive)?

## 7. Ambient / AOD (added same day, Sculptor's call: clock + HR only)

Wiring: `AmbientMode.attach(this)` plus `AmbientMode.AmbientCallbackProvider`.
`androidx.wear:wear:1.3.0` was already a dependency, so no new library.

| state | what the glass shows | what runs |
|-------|----------------------|-----------|
| interactive | full dashboard, reader on tap | clock ticker 1 s, inbox poll 2.5 s, HR sensor |
| ambient | clock (34sp) + last HR (16sp), nothing else | ambient ticker 60 s only |

Deliberate choices:
- **Polling stops in ambient.** A 2.5 s HTTP poll wrist-down is pure battery cost;
  a dispatch that arrives while dark is still in the bridge queue on wrist-up.
- **HR is labelled `(last)`, never presented as live.** The sensor is not driven in
  ambient, so a plain "HR 72" would be a lie with a timestamp problem.
- **No battery %, no socket diode, no preview in ambient.** One glanceable thing
  and one number; the face is for reading with fog, not for dashboards at night.
- Reader state is remembered (`readerOpen`) so wrist-up returns to the layer the
  operator was actually on.
