# Helix DESIGN.md

## Direction
A quiet cockpit in near-black and deep forest green. The stream is the hero; chrome recedes; status is said once.
Pale green means "act here": the primary fill, focus and the cursor. Forest green means "selected" as a fill and
"up" as a status dot or symbol; amber means attention and coral means failed. No glows, gradients,
glass, shadows, tracked caps or pulsing dots. Dark only.

Tokens live in `ui/theme`: `HelixTheme.kt` (colour, shape, Material roles), `HelixType.kt`, `HelixIcons.kt`,
`HelixSurface.kt` (inner edge and the selected state), `HelixStatus.kt`, `HelixMeter.kt`, `Motion.kt`.

## Color roles
`HelixThemeTest` checks the text pairs (4.5:1), the control outline (3:1), and that no Material role keeps its default.

| Token | Hex | Use |
|---|---|---|
| HelixPanel | #080C09 | panels, dock, terminal ground |
| HelixHeader | #0E140F | phone navigation, page headers, tab tracks |
| HelixTile | #151F17 | cards, rows, tiles, menus, dialogs |
| HelixControl | #253628 | a control on a panel or tile, meter tracks |
| HelixSelected | #24452E | the one selected fill |
| HelixAction / HelixOnAction | #BFD6B5 / #0D1D0F | primary fill, focus, cursor |
| HelixText | #EFF2EC | primary text |
| HelixTextStrong | #D1D8CE | quiet actions, second line on a selected item |
| HelixTextSecondary | #A2ADA1 | secondary text, idle icons, normal readings |
| HelixHealthy | #569F6C | up, running, connected: status dots and symbols |
| HelixWarning / container | #E2BF7E / #33291A | needs attention |
| HelixError / container | #E79B8B / #45241D | failed, destructive |
| HelixOutline | #6B786B | borders that identify a control, such as a text field |
| HelixDivider | #1F2721 | dividers only |
| video well | #000000 | stream area only |
| scrim | #000000 @ 72% | anything drawn over live video |

Rules: no hex literals outside `ui/theme`, except the terminal's ANSI palette. A status dot is
filled when the state is known and a hollow ring when it is unknown or disconnected (`HelixStatusDot`).
Every Material role is set. A missing one brings back Material's purple-grey.
Unproven: on optical see-through glasses black is transparent, so the room shows behind a near-black panel.

## Inner edge
Surfaces are separated by a 1px edge of light, rgb(208, 224, 196), not by a shadow: panel 9%, tile 4.5%, control 6%,
selected 13% (`HelixEdge`). The primary button has a white 40% highlight along its top edge.

## Selected state
There is one: `helixItemColors(selected, idleContainer)`. Forest fill, brighter text, selected edge. Tabs, rail rows,
chips, dock toggles and terminal bar toggles all use it. Do not add a border, underline or check mark of your own.
The fill is the visual cue; the control also sets `selected` for screen readers.

## Type
Hanken Grotesk 400 / 500 / 600, one variable font in the app (SIL Open Font License), tabular figures everywhere.
Sizes: 14, 16, 20, 24, 32, 56, plus 40 for the pairing PIN only. 14sp is the floor.
The terminal and code use the platform monospace font: 14sp on the glasses, 12sp on a phone, where about 49 columns fit upright. Do not use monospace for normal text.
No uppercase labels with letter spacing. Sentence case everywhere.

## Icons
`HelixIcons` only: outlines on a 24 grid, 1.75 stroke, round caps. Material icons are not a dependency.

## Spacing (dp): 4, 8, 12, 16, 24, 32, 48
Inside control 8 < between items 8-12 < between groups 16-24 <= panel padding 24 (XR) / 16 (phone).

## Shape (dp)
8 small (code wells), 12 medium (chips, keys, tabs), 16 large (buttons, cards, dock items, rail rows), 24 xLarge
(panels, dock shell: 16 + 8 padding). Full pill for count badges, meters and
the phone bottom bar only.

## Elevation
No shadows. Elevation is the tone ladder panel -> tile -> control plus the inner edge. Over video: scrim 72%.

## Motion (Compose)
| Token | Spec | Use |
|---|---|---|
| press | scale 0.97, tween 70ms in; spring(dampingRatio 0.8, stiffness 700) out | every button/chip/tab |
| fast | tween 150ms, CubicBezier(0.2,0,0,1) | color, opacity, icon swap |
| standard | tween 260ms, CubicBezier(0.2,0,0,1) | sheet/menu enter, tab indicator slide |
| exit | tween 150ms, CubicBezier(0.3,0,1,1) | anything leaving |
| emphasized | tween 400ms, CubicBezier(0.05,0.7,0.1,1) | launch screen -> live stream crossfade, header collapse |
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

## Menus, questions and pages
Nothing on the glasses opens a window of its own: a popup there crashes the app or gets no clicks, because the cursor
only reaches the main window. The phone and Home Space draw the same menus in place. Without a `HelixMenuHost`, which is
the case in the Full Space panels, `HelixMenu` falls back to the system popup.
- **Menu**: `HelixMenu` inside a `HelixMenuHost`. Control fill, radius 16, rows 56dp, 8dp from its button, always inside
  the window. Back or a press beside it closes it.
- **Question**: in place. The row or footer that was pressed becomes "Cancel" and the action, in error text on a control
  fill. Say what is lost when the label alone does not.
- **Page**: `PanelPages` and `PanelPage`. Covers the panel, with a header and Back. An editor asks before it drops text.
Media and Settings open in the panel in every layout (`PageOver`), never as dialogs or floating panels. Stream settings live under Settings, Stream.

## Components
**Rail and detail** (`RailDetail`): from 560dp a rail of names beside the detail; below that the list, then the detail
with a way back. A rail row is a name and the one fact that matters. Workspace: Alerts first, then the hosts.
**Header / dock** (one row while the icons fit in one, 64dp: 48 items + 8 padding x2, shell radius 24, panel fill, panel edge).
Order L->R: area tabs (Home Space only) | spacer | status chip | Alerts | Media | Space toggle | More (three-dot menu).
Short of room (`DockRow`): the labels of the dock go first, then those of the stream controls and of the tabs, then the
display, then the text of the chip. If the icons alone are too wide, the tabs get a row of their own.
More menu holds: Detach > (Stream / Terminal / Workspace), Settings, Refresh homelab, Trackpad deck, Trackpad guide, Sign out. Trackpad deck and Trackpad guide show in the Panels menu only while URXR glasses are attached; the glasses menu always has Trackpad guide.
**Area tabs**: 48dp tall, label titleSmall; the selected fill slides between tabs (standard).
Icon 20dp + label on XR; phone uses bottom nav instead.
**Wing header**: each Full Space / glasses wing has a `HelixTabs` row of its slot choices (its own panel plus Media and Edge). The middle dock still toggles the wings on and off.
**Status chip** (the only connection status): 48dp, no fill, 12dp icon + "host - state" label.
Icon shape carries state: filled dot = streaming, spinner = connecting/pairing (warning),
hollow dot = idle (onSurfaceVariant), triangle = error (error). Tap -> popover: host, app, LAN/WAN, transport,
codec, FPS/Mbps/RTT (only real values; absent -> omit the field, never "--").
**Chips (filter/choice)**: 32dp visual / 48 touch, radius 12. Unselected: tile fill and edge. Selected: the shared
selected state.
**Buttons** (radius 16, label 14sp Medium, icon 20dp, icon-label gap 8, padding h 24):
- Primary: fill primary, text onPrimary, 56 XR / 48 phone. One per region.
- Secondary: control fill, text onSurface, control edge, 48.
- Tertiary: text only, HelixTextStrong, 48 touch.
- Destructive: tertiary in error color, placed in its own section >=24dp from other actions, never on the
  launch screen. Asks in place first (see Menus, questions and pages).
- Pending: spinner replaces icon, label stays, width locked; disabled until resolved.
**Cards**: tile fill and edge, radius 16 (XR) / 12 (phone), padding 16/24, no nesting cards in cards.
**Hover and press**: a layer of the control's own text colour, 10% on hover and 18% on press. The glasses have no eye
tracking, so hover is ours to draw.
**Settings** (`SettingsFrame`): a rail and detail. Each rail row shows the real value of its page. A setting is a tile
with its state in words and at most one button, which goes under the text below 320dp. Two to four choices are
`HelixTabs`, or rows below 280dp. What is typed is saved by a button, and closing asks once when it was not.
**Status indicators**: dot 8dp + text label always; no pulse. Host up/down = dot + "up"/"down" text in
detail views; in chips the dot shape is filled (up) vs hollow (down).
**Terminal bar** (`TerminalKeyBar`): one row always shown under the terminal for what a physical keyboard cannot do:
Write, Copy, Paste, and tmux. Physical keyboard keys (Ctrl, Alt, Tab, Esc, arrows, Home, End, PgUp, PgDn) go directly
to the focused terminal. The shell takes the height left by the tabs, any notice, the Write field and the bar; in a low
window the Write field caps its visible lines and vertical viewport padding yields so at least the prompt line stays in
sight.
**Empty states**: one line saying what is missing + one action. No illustration, no paragraph.
- No PCs on the launch screen: "No PCs to stream from" + Secondary "Refresh".
- No apps on a PC: "<PC> lists no apps" + Secondary "Try again".
- No alerts: "No active alerts" + caption "Checked 2 min ago".
- Stream error: what happened, what it means + Primary "Retry" or "Try again" + Secondary "Stream settings".
