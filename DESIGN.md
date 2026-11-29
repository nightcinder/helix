# Helix DESIGN.md

## Direction
Program monitor + side console. The stream is the hero; chrome recedes; status is said once.
Cyan = "act here" (primary action, selection, focus). Never decorative. No glows, gradients, glass,
tracked caps, or pulsing dots. Inherited brand: dark, cyan accent. Font: system Roboto (zero cost,
legible at distance; Roboto Flex considered and rejected: +1.7 MB for little gain; Inter rejected as reflex).
Mono: system monospace for terminal/telemetry only, always tabular (fontFeatureSettings "tnum").

## Color roles (contrast measured on the actual pair)
| Role | Hex | Use | Pair -> ratio |
|---|---|---|---|
| bg | #0A0F14 | panel ground | - |
| surface (L1) | #101720 | header row, sheets | - |
| surfaceHigh (L2) | #182230 | secondary buttons, cards, dock shell (opaque 0.96) | - |
| surfaceHighest (L3) | #223042 | menus, dialogs, hover/pressed fill | - |
| videoWell | #000000 | stream area only | - |
| onSurface | #E2E8F0 | primary text, icons | on bg 15.4:1; on L2 13.1:1 |
| onSurfaceVariant | #94A3B8 | secondary text | on bg 7.4; on L1 7.1; on L2 6.2 |
| outlineStrong | #5B6B80 | borders that identify a control (text fields, unselected chips) | on L1 3.3:1 |
| outlineSubtle | #334155 | dividers only (non-essential) | on L1 1.75 (decorative only) |
| primary | #00E5FF | primary button fill, focus ring, tab indicator, selected | on bg 12.4:1 |
| onPrimary | #001F24 | text on primary | on primary 11.2:1 |
| primaryContainer | #004D56 | selected chip fill | - |
| onPrimaryContainer | #80F2FF | selected chip text | on #004D56 ~7:1 |
| success | #00E676 | connected, host up | on bg 11.4:1 |
| warning | #FFB300 | connecting, alerts (non-critical), WAN | on bg 10.6:1 |
| error | #FF5252 | failed, critical, destructive text | on bg 6.0; on L1 5.7 |
| onError | #410002 | text on error fill / critical badge | on #FF5252 5.4:1 |
| errorContainer | #5A0000 | destructive confirm button fill | #FFDAD6 on it 11.2:1 |
| scrim | #000000 @ 72% | anything drawn over live video | - |
| disabled | onSurface @ 38% | inactive controls | exempt, never the only path |
Rules: no hex literals outside HelixTheme.kt. Never put #030507/#05080C-class near-blacks under chrome
on XR: on optical see-through they read as holes. State is never color-only (see status indicator).
Avoid areas of #FFFFFF larger than a button on XR (glare); text max #E2E8F0.

## Type scale (sp). XR floor = 14sp; phone floor = 12sp.
| Role | Size/line | Weight | Use |
|---|---|---|---|
| pin | 40/48 mono | Bold, tnum | pairing PIN only |
| title | 20/28 | SemiBold | hero heading (host - app), sheet titles |
| titleSmall | 16/24 | Medium | section headers, tabs (XR) |
| body | 16/24 XR, 14/20 phone | Regular | body, list rows |
| label | 14/20 | Medium | buttons, chips, tabs (phone) |
| telemetry | 14/20 mono XR, 12/16 phone | Medium, tnum | FPS/Mbps/RTT |
| caption | 12/16 (phone only) | Regular | timestamps |
No uppercase + letter-spacing labels. Sentence case everywhere.

## Spacing (dp): 4, 8, 12, 16, 24, 32, 48
Inside control 8 < between items 8-12 < between groups 16-24 <= panel padding 24 (XR) / 16 (phone).

## Shape (dp)
8 small (menus items, text fields), 12 medium (cards on phone), 16 large (buttons, cards XR, sheets),
24 xLarge (panels, dock items), 28 dock shell (24 + 4), full pill = chips and status chip only.
Buttons are 16dp-rounded rectangles, chips are full pills: shape alone separates "act" from "pick".

## Elevation
No shadows (XR renders panels spatially; shadows smear on passthrough). Elevation = tone ladder
bg -> L1 -> L2 -> L3. Menus/dialogs: L3 + 1dp outlineSubtle. Over video: scrim 72%.

## Motion (Compose)
| Token | Spec | Use |
|---|---|---|
| press | scale 0.96, tween 90ms in; spring(dampingRatio 0.8, stiffness 700) out | every button/chip/tab |
| fast | tween 150ms, CubicBezier(0.2,0,0,1) | color, opacity, icon swap |
| standard | tween 250ms, CubicBezier(0.2,0,0,1) | sheet/menu enter, tab indicator slide |
| exit | tween 150ms, CubicBezier(0.3,0,1,1) | anything leaving |
| emphasized | tween 400ms, CubicBezier(0.05,0.7,0.1,1) | launch card -> live stream crossfade, header collapse |
| value | animateIntAsState 250ms | telemetry digits roll |
Menus grow from their trigger (transformOrigin). Exits faster than entrances. No infinite animation
except the connecting spinner. Reduced motion (ANIMATOR_DURATION_SCALE == 0 or user toggle):
spatial moves become 150ms crossfades; press keeps a color step.

## Touch targets
| Context | Min | Primary | Gap between targets |
|---|---|---|---|
| Phone | 48x48 | 48 tall | 8 |
| XR Home/Full (pinch + gaze) | 48x48 | 56 tall | 12 (gaze jitter) |
| URXR trackpad deck (eyes-free) | 56x56 | mouse buttons 72 tall | 12 |

## Components
**Header / dock** (one row, 56dp: 48 items + 4 padding x2, shell radius 28, fill L2 @0.96, no border).
Order L->R: area tabs (Home Space only) | spacer | status chip | Alerts | Media | Space toggle | More (three-dot menu).
More menu holds: Detach > (Stream / Terminal / Workspace), Session, Refresh homelab, Trackpad deck, Sign out.
**Area tabs**: 48dp tall, label titleSmall; selected = onSurface + 3dp primary indicator (slides, standard);
unselected = onSurfaceVariant. Icon 20dp + label on XR; phone uses bottom nav instead.
**Status chip** (the only connection status): full pill, 48dp, L3 fill, 12dp icon + "host - state" label.
Icon shape carries state: filled dot = streaming (success), spinner = connecting/pairing (warning),
hollow dot = idle (onSurfaceVariant), triangle = error (error). Tap -> popover: host, app, LAN/WAN, transport,
codec, FPS/Mbps/RTT (only real values; absent -> omit the field, never "--").
**Chips (filter/choice)**: 32dp visual / 48 touch, full pill. Unselected: transparent + 1dp outlineStrong,
onSurface. Selected: primaryContainer + onPrimaryContainer + 18dp check icon (non-color cue).
**Buttons** (radius 16, label 14sp Medium, icon 20dp, icon-label gap 8, padding h 24):
- Primary: fill primary, text onPrimary, 56 XR / 48 phone. One per region.
- Secondary: fill L2, text onSurface, no border, 48.
- Tertiary: text only, primary color, 48 touch.
- Destructive: tertiary in error color, placed in its own section >=24dp from other actions, never in the
  launch card. Confirms with a dialog whose confirm button is errorContainer/#FFDAD6.
- Pending: spinner replaces icon, label stays, width locked; disabled until resolved.
**Cards**: L2 fill, radius 16 (XR) / 12 (phone), padding 16/24, no border, no nesting cards in cards.
**Segmented control** (codec, path): SingleChoiceSegmentedButtonRow, 48dp, settings sheet only.
**Status indicators**: dot 8dp + text label always; no pulse. Host up/down = dot + "up"/"down" text in
detail views; in chips the dot shape is filled (up) vs hollow (down).
**Empty states**: one line saying what is missing + one action. No illustration, no paragraph.
- No hosts: "No hosts from Termix" + Secondary "Refresh".
- No apps on host: "Host returned no apps" + Secondary "Retry".
- No alerts: "No active alerts" + caption "Checked 2 min ago".
- Stream error: message from mapping table + Primary "Retry" + Tertiary "Details".
