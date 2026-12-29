Status 2026-11-26: the native media browser (sections on browse UI, Plex/Jellyfin API additions, IPTV, playback hand-off) is superseded; Helix will embed an existing client (Plezy via Flutter add-to-app or Arvio as a module, A/B pending). The URXR input decisions (eyes-free deck, single cursor routed by position) and YouTube decisions (no ads, official API + Premium-signed-in player, no scraping) still stand.

Status 2026-11-29: the native Media3 video bar (`Media3PlayerController`, `MediaPlayerController`, `MediaViewModel`, `VideoControlsBar`, `SurfacePlacement`) and Live TV/IPTV settings referenced below have been removed from `:app` (Issues #43/#44). Embedded Plezy (`MediaChooserHost` + `PlezyMediaHost`) owns Plex/Jellyfin video playback, and `HelixMediaHost` is music-only (Spotify).

Status 2026-12-25: how the Media panel works now. It takes the place of the slot states, the source chooser and the Expand button described below.

- **Panel.** Plezy, YouTube and Spotify are a list, with Spotify beside it. Plezy and YouTube each open as a page over the panel, with one bar above the video (Back; on YouTube also Previous page, Skip sponsors and Reload; Enlarge). The arrow leaves the page; the Back key goes through the pages of YouTube first. Leaving a page, hiding Media or closing the screen stops its video.
- **Enlarge and Shrink.** Without a stream, Enlarge puts the video page in the centre and the list with Spotify stays in the Media panel. While a Moonlight stream runs the compact panel hides Enlarge and a video stays in its panel, so both keep running; a stream that starts while a video is enlarged takes the centre back. Shrink brings an enlarged video back to the Media panel.
- **One sound at a time,** while "pause Spotify for video" is on. A video that starts pauses Spotify: the Spotify app on this device if it has a player, else what the account plays elsewhere (asked first, then paused). A pause that fails is said on the Spotify page with a Retry. Play or skip on Spotify in Helix pauses the video. Spotify gets one command after the other, and what it took last counts, not what was pressed: for another device the video pauses only once Spotify has taken the command, for the app on this device once the command is sent (it sends no answer). Neither side starts again by itself. A play pressed outside Helix is not seen.
- **How a video is stopped.** Through its own player: YouTube's page is asked to pause, and Plezy's two players get the pause calls Plezy's own screen makes (`pausePlezyPlayers`). Audio focus is not used for it.
- **Moves.** A YouTube view that changes places leaves the window. If its video was playing, Helix asks the page to play on once it is visible again. Plezy's player lives on: the Flutter engine stays attached to the Activity, and is detached, which ends the player, once no panel shows Plezy (`PlezyAttachment`).
- **A closed Plezy video.** Its view is in the panel, not in the window's content view, so both player cores take it out of the parent it is in then (`PlezyEmbedding.removeVideo`).

Status 2026-12-29: swappable wing panels, Media and Moonlight together, and Edge launch.

- **Wing slots.** Full Space wings and the glasses columns have their own top bar (`WingHeader`, the shared
  `HelixTabs`). The left wing offers Terminal, Media and Edge; the right wing offers Workspace, House (when on),
  Media and Edge. Media and Edge are exclusive per slot: selecting Media (or Edge) in a wing returns the other
  wing to its default content only when it holds the same choice, so one Media host or one desktop viewer is never
  drawn twice. A saved slot this build does not know falls back to the default layout.
- **Together with a stream.** A video that starts while a Moonlight stream runs no longer takes the centre; it
  stays in its own panel or wing, and the compact slot hides Enlarge while the stream runs. Both keep running.
- **YouTube in the small player.** The compact slot uses the same WebView host as the large one. A slow load shows
  "Loading YouTube…", then a failure with the reason (error text, HTTP status, SSL, renderer or timeout) and Reload.
- **Edge.** The host whose Selkies desktop is opened prefers a host named for Edge. Selecting Edge in a wing starts
  the desktop and shows the viewer (`Desktop · <host>`, with `Opening the desktop on <host>` while it starts); with no
  open session the wing shows `Edge · <host>` and a `Launch Edge` button. A wing says why instead when no host offers
  a desktop. Opening it in a wing does not take the centre stream. Opening a desktop in the centre returns any Edge
  wing to its own content, so one session is shown once. Workspace's host detail has a labelled "Open desktop" button.
- **Moonlight host list.** The launch screen offers only Moonlight-capable hosts (Windows or the configured stream
  host). Other Termix hosts stay available for status lookup but never appear as PCs to pick.
- **Unavailable slots.** A wing that selects Media or Edge and cannot show it says why instead of leaving an empty
  panel.

# Native media module: design and build plan

Status: design only, no app code yet. Base: `main` at `b7dbe18` (cockpit redesign, unified Media slot).
Paths are relative to `app/src/main/java/com/onyxlens/helix/` unless they start with `app/` or `docs/`.

## 0. Decisions and summary

Fixed by the owner:

- Everything stays inside the Helix APK. One APK serves XREAL Aura (Android XR), URXR glasses (Helix renders through an
  Android `Presentation`, the phone is a trackpad) and a plain phone.
- No separate media apps. SpatialFin embedding (`SpatialActivityPanel`, `SpatialFinHost`, the `dev.spatialfin` query)
  is removed.
- Navigation quality is the top priority. YouTube is important.

Decisions made in this design:

| Topic | Decision |
| --- | --- |
| Where browse lives | One `MediaBrowser` composable. It renders compact in the Media slot (state A) and expanded in the centre slot (new state B-browse). The same composable runs on the phone and on the URXR display. |
| Input | Pointer first (Aura hand/controller ray, touch, URXR trackpad cursor). Every action is a visible button. D-pad focus works but is secondary. |
| Navigation | Own back stack per rail tab in `BrowseViewModel` (no navigation library). Pure Kotlin, unit tested. |
| Playback | `MediaViewModel` plus `Media3PlayerController` stay the single owner of video playback. Browse only calls `play(...)`. YouTube plays in the official IFrame player (a WebView), not in Media3. |
| Sources | Plex and Jellyfin reuse the existing clients plus new browse calls. New `IptvSource` for Dispatcharr M3U + XMLTV, written fresh. Xtream is optional (step 6). |
| YouTube | Official YouTube Data API v3 with OAuth device flow (`youtube.readonly`) for subscriptions, playlists and search. Playback through `androidyoutubeplayer` (IFrame). An unofficial native-playback path is an owner decision (section 4.5). |
| Spotify | Unchanged: App Remote mini bar in state A. |
| Module layout | New packages inside `:app`, not a new Gradle module (section 6.1). |
| Images | Add Coil 3 (Helix has no image loader today). |

## 1. What exists today

| File | Role | Gap for browse |
| --- | --- | --- |
| `media/PlexClient.kt` | PIN sign-in, server selection (`*.plex.direct` > remote > relay, https only), `/library/onDeck`, `resolve` (Direct Play part URL + token), timeline reports | No libraries, no paging, no search, no children, no images, no "recently added" |
| `media/JellyfinClient.kt` | Quick Connect / password sign-in, `/Users/{id}/Items/Resume`, `/Shows/NextUp`, `PlaybackInfo` Direct Play resolve, session reports | Same gaps |
| `media/MediaModels.kt` | `MediaItem` (provider, id, title, subtitle, resume, duration), `ResolvedStream`, `MediaProviderClient` | No item kind, no artwork, no parent ids, no live flag |
| `media/MediaViewModel.kt` | Sign-in flows, refresh of Continue Watching / Up Next, play / stop / progress reports, surface lifecycle | Plays only Plex/Jellyfin `MediaItem`s |
| `media/Media3PlayerController.kt` | ExoPlayer with `DefaultHttpDataSource` + per-stream headers, external subtitles, track selection | No HLS module (needed for some IPTV and YouTube live) |
| `ui/cockpit/MediaSlot.kt` | `MusicSlot` (state A: Spotify bar, source chips, flat Continue Watching list), `VideoControlsBar` (C and B), `MediaSetupSection` | Flat list only. The YouTube chip launches the YouTube app. The `EMBEDDED` chip is SpatialFin. |
| `ui/cockpit/CockpitLogic.kt` | `MediaSlotMode` MUSIC / VIDEO_MINI / WATCHING, `mediaSlotMode()`, `sidePanelVisible()` | No "browse in centre" state |
| `ui/spatial/AndroidXrCockpitScreen.kt` | Centre panel 660x680 until a stream runs, then `centreSize()` (1120-1680 x 780), wings 660x680, slot 640 wide (`MUSIC_SLOT_HEIGHT_DP` 420, `VIDEO_MINI_HEIGHT_DP` 360, `VIDEO_CONTROLS_HEIGHT_DP` 72), one `SpatialExternalSurface` call site for C and B | SpatialFin panel (item 6) to delete |
| `ui/spatial/UrxrExternalCockpit.kt` | Three-column Presentation layout (terminal / Moonlight / workspace). No media. | Media has no place on URXR yet |
| `ui/spatial/PixelTrackpadDeck.kt` | Phone trackpad. Drag sends `StreamInputEvent.MouseMove` to the Moonlight stream only. | No way to point at Helix's own UI on the glasses |
| `ui/panels/PanelsHost.kt` | 2D / Home Space. Media opens `MusicSlot` in a dialog with `canPlayVideo = false`. | Phone cannot play video |
| `ui/media/MediaPanel.kt` | `MediaSignIn`, `formatClock`, `SpatialFinSection`, and a `MediaPanel` composable | `MediaPanel(...)` has no callers (dead). `SpatialFinSection` goes with SpatialFin. |

## 2. Browse UI

### 2.1 Layout states and panel sizes

The current states stay. One state is added: **B-browse**, where the browser takes the centre slot.

The cockpit layout becomes a pure function so it can be unit tested:

```kotlin
enum class CenterOccupant { DESKTOP, BROWSE, VIDEO }
enum class SlotOccupant { NONE, MUSIC_BROWSE, VIDEO_MINI, DESKTOP_MINI }

data class CockpitLayout(val center: CenterOccupant, val slot: SlotOccupant, val wingsVisible: Boolean)

fun cockpitLayout(requestedCenter: CenterOccupant, hasVideo: Boolean, mediaVisible: Boolean): CockpitLayout
```

Truth table (implement exactly this, test every row):

| requestedCenter | hasVideo | mediaVisible | center | slot | wings |
| --- | --- | --- | --- | --- | --- |
| DESKTOP | no | no | DESKTOP | NONE | yes |
| DESKTOP | no | yes | DESKTOP | MUSIC_BROWSE (state A) | yes |
| DESKTOP | yes | no | DESKTOP | NONE (video keeps playing audio; surface detached = paused, as today) | yes |
| DESKTOP | yes | yes | DESKTOP | VIDEO_MINI (state C) | yes |
| BROWSE | no | any | BROWSE | DESKTOP_MINI | no |
| BROWSE | yes | any | BROWSE | VIDEO_MINI (video keeps playing) | no |
| VIDEO | no | any | DESKTOP (falls back) | per DESKTOP rows | yes |
| VIDEO | yes | any | VIDEO (state B) | DESKTOP_MINI | no |

`MediaSlotMode` and `mediaSlotMode()` are replaced by this function. `sidePanelVisible(requested, layout)` becomes
`requested && layout.wingsVisible`. Keep `formatRemaining`.

Panel sizes:

| Surface | State | Size (dp) | Notes |
| --- | --- | --- | --- |
| Android XR slot | A (compact browse + Spotify bar) | 640 x 480 | Was 420 high. 480 fits the bar, the chips and one full card row. Keep `.resizable()`. |
| Android XR slot | C (mini video) | 640 x 360 + 72 controls | Unchanged |
| Android XR slot | DESKTOP_MINI | 640 x 360 | Unchanged (today's "Swap back" panel). Used by B and B-browse. |
| Android XR centre | B-browse | The size of the centre panel: 660x680, or 1120-1680 x 780 while a stream runs | Same panel as the desktop. Left rail 88 wide, content fills the rest. |
| Android XR centre | B (video) | W x W*9/16, where W is the stream width of the chosen resolution (1120-1680) | Unchanged, whether a stream runs or not |
| URXR display | compact browse | the right column (weight 1.1) | Media replaces Workspace while open |
| URXR display | expanded browse / video | the centre column (weight 1.8) | Moonlight moves to the right column |
| Phone | browse | full screen | Same composable, expanded layout above 720 dp width, compact below |
| Phone | video | full screen `SurfaceView`, controls overlay | New (today the phone cannot play) |

`MediaBrowser` picks its layout from its own width with `BoxWithConstraints`: compact below 720 dp, expanded at 720 dp
and above. So the slot, the URXR column, the phone and the centre panel all run one code path.

### 2.2 Screens

The rail (expanded) or the top tab strip (compact) has these tabs: **Home, Libraries, Search, Live TV, YouTube**. The
expanded rail also has a **Collapse** button (back to state A). The compact strip has an **Expand** button.

Spotify is not a tab. It keeps its bar and chip in state A (section 5).

1. **Home** (one vertical list of horizontal rows; every row loads on its own and shows its own error line):
   - Continue Watching: Plex `onDeck` + Jellyfin `Resume`, merged and sorted by last-viewed time, newest first.
     Each card has a progress bar.
   - Up Next: Jellyfin `NextUp` + Plex on-deck items with no progress (today's logic).
   - On Now: favourite live channels with the current programme and a progress bar (needs `IptvSource`).
   - YouTube: latest uploads from subscriptions (needs YouTube sign-in).
   - Recently Added, one row per source and library type: "Plex - Movies", "Jellyfin - Shows", and so on.
   - A source that is not signed in shows one "Set up in Settings" card, never an empty row.
2. **Libraries**: a grid of library tiles grouped by source. Tap a tile to open the **Library** grid: poster grid with
   sort (title, added, year), a watched/unwatched filter and an A-Z jump rail. It pages 60 items at a time.
3. **Search**: one text field and per-source result sections: Plex, Jellyfin, Live channels (local filter on channel
   name and current programme title), YouTube. Plex, Jellyfin and channels search as you type (350 ms debounce,
   2 characters minimum). YouTube searches only on submit, because each search costs 100 quota units (section 4).
4. **Detail** (movie, episode, show, YouTube video): backdrop, title, year, runtime, overview, a source badge.
   Buttons: **Resume from 0:42:10** and **Play from start** (or **Play**), **Mark watched / unwatched**.
   For a show: a season chip row, then the episode list of the selected season with watched marks and progress bars.
   Tapping an episode plays it. A separate "episode detail" step is not needed.
5. **Live TV**:
   - Compact: a "Now / Next" list. Each row shows the channel logo, number, name, current programme with a progress
     bar, and the next programme. A group filter chip row sits on top (`group-title`).
   - Expanded: the EPG grid. Channels run down, time runs across: from now - 30 min to now + 6 h, 4 dp per minute
     (a 30-minute cell is 120 dp), a vertical "now" line, and a sticky channel column 200 dp wide. All programme rows
     share one horizontal `ScrollState`, so they scroll together. Buttons: **Now** (jump back to the current time),
     **-2h / +2h** (page the time axis).
   - Tap a channel or a current programme to tune. Tap a future programme to open its info card (no recording).
6. **YouTube**: rows for Subscriptions feed, My playlists and Liked videos. Tapping a channel opens the channel's
   uploads. Tapping a playlist opens its videos. Tapping a video opens the Detail screen. Signed out, the tab shows the
   device-code sign-in card.

Not in scope: merging the same title across Plex and Jellyfin (each result shows its source badge), recording, and
editing playlists.

### 2.3 Navigation stack and back behaviour

`BrowseViewModel` owns the state. It has no Compose dependency.

```kotlin
sealed interface BrowseRoute {
    data object Home : BrowseRoute
    data object Libraries : BrowseRoute
    data class Library(val source: SourceId, val libraryId: String, val sort: LibrarySort = LibrarySort.TITLE) : BrowseRoute
    data class Search(val query: String = "") : BrowseRoute
    data class Detail(val ref: ItemRef) : BrowseRoute
    data class Guide(val group: String? = null) : BrowseRoute
    data object YouTubeHome : BrowseRoute
    data class YouTubeChannel(val channelId: String) : BrowseRoute
    data class YouTubePlaylist(val playlistId: String) : BrowseRoute
}
enum class BrowseTab { HOME, LIBRARIES, SEARCH, LIVE, YOUTUBE }
```

Rules (all unit tested in `BrowseNavigatorTest`):

1. Each tab keeps its own stack (`Map<BrowseTab, List<BrowseRoute>>`), like the YouTube app. Switching tabs keeps the
   other tabs' stacks.
2. Tapping the tab you are already on pops that tab to its root.
3. `push(route)` does nothing if `route` equals the top of the stack (protects against a double tap with a ray).
4. `back()` returns one of: `Popped`, `SwitchedToHome` (at a non-Home tab root), `Collapse` (at the Home root while
   expanded: the caller sets the centre to DESKTOP or VIDEO), `Close` (at the Home root while compact: the caller
   hides the Media slot).
5. Every screen has a visible back arrow in its header. Ray users cannot reach the system back gesture easily, so the
   back arrow is the main way back. The system back (`BackHandler`) and the phone's back button call the same
   `back()`.
6. Scroll positions are stored per route (a `LazyListState` / `LazyGridState` map keyed by the route, held while the
   route is on a stack), so Back returns to the same card.
7. Expanding or collapsing keeps the stack, so the user stays on the same screen. Only the layout changes.

### 2.4 Input model (pointer, touch, trackpad, D-pad)

Rules for every browse composable:

- Minimum target 48 dp (`DockTouchTarget`). Cards are at least 160 dp wide on XR, with a 12 dp gap, to absorb ray
  jitter.
- Hover and focus share one look: a 2 dp `HelixAction` outline plus a slight scale (1.04). Use the clickable's
  `MutableInteractionSource`, so a hand ray (hover), the trackpad cursor (hover events) and D-pad focus all light the
  same element.
- No long-press-only actions. Secondary actions sit behind a visible "..." button, or on the Detail screen.
- Horizontal rows have **page chevrons** at both ends: one tap scrolls one page with `animateScrollToItem`. They are
  always visible on XR and URXR, and hidden on touch-only phone layouts. Drag scrolling still works, but nobody has to
  ray-drag a long row.
- Grids and the guide have **page up / page down** buttons and the A-Z jump rail (Library). The guide has the
  Now / -2h / +2h buttons.
- Mouse-wheel scroll events (`ACTION_SCROLL`) must scroll lists. Compose does this by default for `Lazy*`. The URXR
  cursor uses it (section 2.4.1).
- Text entry: the system keyboard on Aura and the phone. On URXR the user wears the glasses and does not look at the
  phone, so the keyboard is shown on the glasses (bottom-edge swipe on the deck opens it; section 2.4.1).
- D-pad: every card and button is focusable. Rows use `focusGroup()`. The first card of the first row asks for focus
  when the browser opens with a D-pad or keyboard (`LocalInputModeManager` is `Keyboard`).

#### 2.4.1 URXR: pointing at Helix's own UI

Today the trackpad only moves the Moonlight remote mouse. Browse on the glasses needs a local cursor. The design adds
one local cursor that covers the whole glasses view:

- Today: drag sends `StreamInputEvent.MouseMove` to Moonlight only.
- New: `UrxrCursorController` keeps a cursor position in the Presentation's pixel space. It draws the
  cursor as a top-most overlay in `UrxrExternalCockpit`. It sends synthetic `MotionEvent`s to the Presentation window
  (`presentation.window.decorView.dispatchGenericMotionEvent` / `dispatchTouchEvent`):
  - Drag sends `ACTION_HOVER_MOVE` (`SOURCE_MOUSE`), so hover outlines follow the cursor.
  - A tap on the deck (or its Click button) sends `ACTION_DOWN` + `ACTION_UP` at the cursor.
  - A two-finger drag sends `ACTION_SCROLL` with `AXIS_VSCROLL` / `AXIS_HSCROLL`.
- **No modes** (owner decision 2026-11-26, supersedes the Desktop/Helix toggle): one cursor spans the whole Presentation.
  Where the cursor is decides where input goes. Over the Moonlight panel, input goes to the stream in absolute-position
  mouse mode (panel-local coordinates mapped to the remote desktop resolution), and the local cursor hides while the
  remote Windows cursor shows. Leaving the panel edge returns the cursor to Helix. Keyboard input follows the panel
  under the cursor.
- **The deck is eyes-free** (owner decision 2026-11-26; redrawn in step 10): the user wears the glasses and does not
  read the phone screen. The screen is one continuous pad. A top row below the status bar holds tile buttons
  Screenshot (only when a glasses screenshot is available; it shows its pending state and ignores taps while a
  capture runs) and Exit (dismisses the deck for the glasses session). There is no centre text. Labelled edge bands
  mark the thumb zones: 56 dp left "Back" and right "Dock" bands start 16 dp below the button row and end at the
  72 dp bottom "Keyboard" band; a touch in a band never moves the cursor or clicks. Gestures: 1 finger move, tap
  select/click, 2-finger drag scroll, 2-finger tap right click; a tap or inward swipe in the left, right or bottom
  band fires Back, Dock or Keyboard; hold Volume down recenter. A short haptic tick when the cursor crosses into or
  out of the Moonlight panel. Everything to read is on the glasses: the cursor and hover outline, and the trackpad
  guide.
- **Trackpad guide** (step 10, `GlassGestures.png`): a 660 x 680 dp centre panel on the glasses with the title
  "Trackpad" and eight rows (One finger / Move the cursor, Tap / Click, Two fingers / Scroll, Two-finger tap /
  Right-click, Left edge / Back, Right edge / Dock, Bottom edge / Keyboard, Hold volume down / Recenter). It opens on
  a 1 s stationary rest in the main pad, or from the "Trackpad guide" row in the glasses menu (always) and the
  Panels menu (only while glasses are attached). A click or Back while it is open only closes it; a move or scroll
  hides it.
- URXR hand tracking runs on the GravityXR G-X100 chip in the glasses; Unseen Reality's SDK is not released yet (it
  follows their four companion apps; only the Windows app is out as of 2026-11-26). Revisit when it ships.
- There is **no browsing on the phone**: no Media tab on the deck. Browse happens on the glasses with the cursor.
- Search text entry on URXR uses an on-glasses keyboard driven by the cursor (or the system keyboard if Android shows
  it on the Presentation display; verify on hardware).

### 2.5 Playback handoff to Media3 (states A, B, C)

`MediaViewModel` stays the only owner of `MediaPlayerController`. Browse calls one entry point:

```kotlin
fun play(item: PlayableRef, origin: PlayOrigin)   // PlayOrigin.SLOT | PlayOrigin.CENTER
```

| Start from | What happens |
| --- | --- |
| A (compact browse in the slot) | Resolve and prepare. The layout goes to C: the slot shows the mini video and the controls. **Expand** goes to B (today's behaviour). |
| B-browse (centre) | Resolve and prepare. The centre becomes VIDEO (state B). The browser stack is kept. **Back** or **Shrink** on the video sets the centre to BROWSE again. The video continues in the slot (VIDEO_MINI), so the user lands on the Detail page with the mini player running. |
| B (video in the centre) | A **Browse** button on the video controls sets the centre to BROWSE. The video goes to the slot and keeps playing. |
| Stop | `hasVideo` goes false. `cockpitLayout` drops VIDEO and VIDEO_MINI, as today. |

The `SpatialExternalSurface` stays at one call site. Its modifier is chosen from `layout.center == VIDEO` (centre size)
or `layout.slot == VIDEO_MINI` (slot size). A move between them only changes the modifier, as today.

Item types:

- **Plex / Jellyfin VOD**: unchanged (`resolve`, resume position, progress reports).
- **Live channel** (`IptvSource`): `ResolvedStream(url, headers from #EXTVLCOPT, isLive = true)`. No resume position
  and no progress reports. `VideoControlsBar` in live mode shows the programme title and the time left in the
  programme instead of a seek bar, plus **Channel up / Channel down** buttons (the next and previous channel in the
  current group).
- **YouTube**: not Media3. A `YouTubePlayerHost` (an `AndroidView` with `YouTubePlayerView`) takes the place of the
  `SpatialExternalSurface`. It is a normal `SpatialPanel` with the same sizes for C and B. One player at a time:
  starting YouTube stops Media3 and the other way round (`MediaViewModel.nowPlaying` holds a sealed `NowPlaying`).
  Moving between C and B recreates the WebView, so the host saves the current second (the library's
  `YouTubePlayerTracker`) and reloads with `loadVideo(id, second)`. This causes a short reload. Verify on the headset
  (section 8).
- **Spotify**: if Spotify is playing when a video starts, pause it (section 5; a setting, on by default).

URXR: video plays in the centre column through an `AndroidView(SurfaceView)`. Its `SurfaceHolder.Callback` calls
`onSurfaceCreated` / `onSurfaceDestroyed`, so the existing controller contract does not change. Phone: the same
`SurfaceView` full screen. `PanelsHost` sets `canPlayVideo = true` on a phone (no XR session) and keeps `false` in
Android XR Home Space.

## 3. Sources

### 3.1 Common model

`MediaModels.kt` grows. The existing `MediaProviderClient` stays for playback (resolve and reports). A new browse
interface sits next to it:

```kotlin
enum class MediaProvider { JELLYFIN, PLEX, IPTV, YOUTUBE }

enum class ItemKind { MOVIE, SHOW, SEASON, EPISODE, VIDEO, CHANNEL, FOLDER }

data class Artwork(val url: String, val headers: Map<String, String> = emptyMap())

data class MediaItem(                    // existing fields kept, new fields have defaults
    val provider: MediaProvider,
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val resumePositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val kind: ItemKind = ItemKind.VIDEO,
    val poster: Artwork? = null,         // 2:3
    val thumb: Artwork? = null,          // 16:9 (episode still, channel logo, video thumbnail)
    val year: Int? = null,
    val overview: String? = null,
    val parentId: String? = null,        // season -> show, episode -> season
    val watched: Boolean = false,
    val lastViewedAtMs: Long? = null,    // for the merged Continue Watching sort
    val isLive: Boolean = false,
)

data class Library(val provider: MediaProvider, val id: String, val title: String, val kind: ItemKind)
data class Page<T>(val items: List<T>, val total: Int?, val nextStart: Int?)

interface BrowseSource {
    val provider: MediaProvider
    suspend fun isSignedIn(): Boolean
    suspend fun libraries(): Result<List<Library>>
    suspend fun libraryItems(library: Library, sort: LibrarySort, start: Int, size: Int): Result<Page<MediaItem>>
    suspend fun recentlyAdded(library: Library, limit: Int = 20): Result<List<MediaItem>>
    suspend fun children(item: MediaItem): Result<List<MediaItem>>   // show -> seasons, season -> episodes
    suspend fun detail(item: MediaItem): Result<MediaItem>
    suspend fun search(query: String, limit: Int = 20): Result<List<MediaItem>>
    suspend fun setWatched(item: MediaItem, watched: Boolean): Result<Unit>
}
```

`CatalogRepository` (new) holds the `BrowseSource`s. It builds the Home rows in parallel (`coroutineScope` +
`async`). It keeps the per-row `Result`, so one dead source shows its own error line and does not blank Home.

### 3.2 Plex: missing calls

All calls go through the existing `serverGet` / `withServerBase` (token header, cached server, retry on network error).

| Need | Call |
| --- | --- |
| Libraries | `GET /library/sections` (`MediaContainer.Directory[]`: `key`, `title`, `type` movie / show) |
| Library grid, paged | `GET /library/sections/{key}/all?sort=titleSort:asc` (or `addedAt:desc`, `year:desc`), headers `X-Plex-Container-Start` and `X-Plex-Container-Size`. Use `unwatched=1` for the filter. `totalSize` comes from the container. |
| Recently added | `GET /library/sections/{key}/recentlyAdded` (with `X-Plex-Container-Size: 20`) |
| Seasons / episodes | `GET /library/metadata/{ratingKey}/children` |
| Detail | `GET /library/metadata/{ratingKey}` (already used by `resolve`, now also mapped to `MediaItem`) |
| Search | `GET /hubs/search?query=...&limit=20` (hubs per type; take `Metadata` of the movie, show and episode hubs) |
| Mark watched | `GET /:/scrobble?identifier=com.plexapp.plugins.library&key={ratingKey}`, unwatched with `/:/unscrobble` |
| Artwork | `GET /photo/:/transcode?url={thumb}&width=W&height=H&minSize=1&upscale=1` plus `X-Plex-Token` as a query parameter (the same `withToken` helper). It goes into `Artwork.url`, so Coil needs no extra headers. |
| Last viewed | the `lastViewedAt` field (seconds) on `onDeck` items, mapped to `lastViewedAtMs` |

`toItem()` also maps `type` to `ItemKind`, `thumb` / `art` / `grandparentThumb` to artwork, `year`, `summary`,
`parentRatingKey` and `viewCount > 0` to `watched`.

### 3.3 Jellyfin: missing calls

Use the `userId` query forms. Newer Jellyfin servers (10.9 and later) mark the `/Users/{userId}/...` forms as
deprecated. Check the forms against the owner's server version during step 4. The existing `Resume` call keeps
working.

| Need | Call |
| --- | --- |
| Libraries | `GET /UserViews?userId={id}` (`CollectionType` movies / tvshows / homevideos) |
| Library grid, paged | `GET /Items?userId={id}&ParentId={lib}&Recursive=true&IncludeItemTypes=Movie,Series&SortBy=SortName&SortOrder=Ascending&StartIndex=S&Limit=N&Fields=PrimaryImageAspectRatio,ProductionYear,Overview&EnableTotalRecordCount=true` (`IsPlayed=false` for the filter) |
| Recently added | `GET /Items/Latest?userId={id}&ParentId={lib}&Limit=20` (returns a bare array) |
| Seasons | `GET /Shows/{seriesId}/Seasons?userId={id}` |
| Episodes | `GET /Shows/{seriesId}/Episodes?userId={id}&SeasonId={seasonId}&Fields=Overview` |
| Detail | `GET /Items/{itemId}?userId={id}` |
| Search | `GET /Items?userId={id}&searchTerm=...&Recursive=true&IncludeItemTypes=Movie,Series,Episode&Limit=20` |
| Mark watched | `POST /UserPlayedItems/{itemId}?userId={id}`, unwatched with `DELETE` on the same path |
| Artwork | `{base}/Items/{id}/Images/Primary?maxHeight=H&tag={ImageTags.Primary}` (episodes: `Thumb` or the series' `Primary`). Send the `Authorization` header in `Artwork.headers` in case the server requires authentication for images. |
| Last viewed | `UserData.LastPlayedDate` (ISO 8601), mapped to `lastViewedAtMs` |

### 3.4 IPTV source: Dispatcharr M3U + XMLTV

Dispatcharr's outputs: an M3U playlist at `/output/m3u`, XMLTV at `/output/epg`, and an Xtream Codes API
(`/player_api.php`, `/xmltv.php`, `/live/...`). Stream URLs in the M3U point back at Dispatcharr's proxy
(`/proxy/ts/stream/...`, MPEG-TS by default).

Settings (stored in `CryptoStore`, because the URLs can carry credentials):

- `media.iptv.m3uUrl` (required), `media.iptv.epgUrl` (optional; defaults to the M3U's `url-tvg` / `x-tvg-url`
  attribute).
- https only, the same rule as Plex and Jellyfin: the URL goes through Dispatcharr's reverse proxy. Add a site default
  `HELIX_DISPATCHARR_URL` (in `app/build.gradle.kts` `siteValue` and `docs/configuration.md`), so the M3U and EPG
  fields fill in as `{base}/output/m3u` and `{base}/output/epg`.
- Favourite channels: a set of channel keys in DataStore (they feed the "On Now" Home row).

Parts (all written fresh, section 3.6):

- `media/iptv/M3uParser.kt`: a pure function `parse(text: String): M3uPlaylist`. It handles the `#EXTM3U` header
  attributes (`url-tvg`, `x-tvg-url`), `#EXTINF:-1 key="value" ...,Display name` (commas and quotes inside values),
  `tvg-id`, `tvg-name`, `tvg-logo`, `tvg-chno`, `group-title`, `#EXTVLCOPT:http-user-agent=` / `http-referrer=`
  (they become stream headers), `#EXTGRP`, a BOM, CRLF line ends and blank lines. It ignores `#KODIPROP`. Channel key:
  `tvg-id`, else `tvg-name`, else the URL.
- `media/iptv/XmltvParser.kt`: a streaming `XmlPullParser` reader. It accepts any `XmlPullParser`: production uses
  `Xml.newPullParser()`, the JVM tests use kxml2's `KXmlParser`. It reads `<channel id>` with `<display-name>` and
  `<icon src>`, and `<programme start stop channel>` with `<title>`, `<sub-title>`, `<desc>`, `<category>`. It keeps
  only programmes that overlap a window (now - 2 h to now + 24 h) and channels that are in the playlist. Time format:
  `yyyyMMddHHmmss Z` (offset optional, UTC when it is missing). The input can be gzip: check the magic bytes
  `1f 8b` and wrap in a `GZIPInputStream`.
- `media/iptv/IptvSource.kt`: fetches both files with OkHttp on `Dispatchers.IO`. It caches them in `cacheDir` with
  `ETag` / `Last-Modified`. Refresh: playlist every 12 h, EPG every 4 h, or when the user pulls **Refresh** on Live TV.
  It exposes `channels(group)`, `nowNext(channel)`, `guide(window)` and `search(query)`. It implements
  `BrowseSource` with `libraries()` = channel groups. It resolves a channel to
  `ResolvedStream(url, headers, isLive = true)`.
- Programme lookup: a `Map<channelKey, List<Programme>>` sorted by start, with a binary search for "now". This is
  enough for a few hundred channels over a 26 h window. No SQLite in this pass.

### 3.5 Xtream Codes (optional, step 6)

Only needed if the owner wants Dispatcharr's VOD (movies and series) next to Plex and Jellyfin. Live TV is covered by
M3U + XMLTV.

- `GET {base}/player_api.php?username=U&password=P` (account info), then `&action=` `get_live_categories`,
  `get_live_streams`, `get_vod_categories`, `get_vod_streams`, `get_vod_info&vod_id=`, `get_series`,
  `get_series_info&series_id=`, `get_short_epg&stream_id=&limit=2`.
- Stream URLs: `{base}/live/U/P/{stream_id}.ts`, `{base}/movie/U/P/{id}.{container_extension}`,
  `{base}/series/U/P/{episode_id}.{container_extension}`.
- Panels often return an object where an array is expected (or the other way round), and numbers as strings. Parse
  leniently.

### 3.6 Copy ARVIO code or write fresh?

Write fresh. Reasons:

- ARVIO's IPTV logic sits in `data/repository/IptvRepository.kt` (13,435 lines). It is tied to profiles, DataStore
  keys, partner delivery, Stalker portals, catch-up and a SQLite EPG index (`IptvEpgIndex.kt`, 709 lines). A small,
  clean part cannot be lifted out.
- Helix needs about 150 lines for the M3U parser and about 200 lines for the XMLTV reader. Its tests can be written
  from Dispatcharr output samples.

One small piece is worth copying if Xtream is built: `data/repository/XtreamLenientList.kt` (46 lines, lenient
array/object decoding). If it is copied:

- Keep its Apache-2.0 header, or add one: `Copyright <ARVIO authors>, licensed under the Apache License 2.0`, plus
  "Modified for Helix: <what changed>".
- Add `docs/third-party-notices.md` with the ARVIO repo URL, the source SHA `d072de9`, the file list and the full
  Apache-2.0 text (ARVIO ships `LICENSE` and no `NOTICE` file, so there is no NOTICE text to carry over).
- It uses Gson, and Helix uses kotlinx.serialization. Port it to `JsonElement` instead of adding Gson. The port is
  still a derivative, so keep the attribution.

## 4. YouTube

### 4.1 What ARVIO's sideload flavor does

Checked in `ARVIO-src` at `d072de9`:

- **Flavors**: `app/build.gradle.kts` sets `YOUTUBE_SEARCH_AVAILABLE` to `false` in `play` and `true` in `sideload`.
  The comment says "Searching YouTube from Search is a sideload-only feature (YouTube API policies)". The flag gates
  `SearchViewModel`, `StreamRepository`, `StreamIntegrationRepository` and `DetailsViewModel`.
- **Search** (`data/api/YouTubeSearchApi.kt`): no Data API and no key. It POSTs to the private InnerTube endpoint
  `https://www.youtube.com/youtubei/v1/search?prettyPrint=false` with `clientName WEB`, a hard-coded
  `clientVersion` (`2.20261112.10.00`), a desktop Chrome User-Agent and the "videos only" filter `EgIQAQ==`. It walks
  the JSON for `videoRenderer` / `compactVideoRenderer`. The `youtubekids.com` endpoint is used for kids profiles.
  Results are cached for 30 minutes.
- **Playback**: two paths.
  - `androidyoutubeplayer` `core:13.0.0` (the official IFrame player in a WebView) for the Home billboard and the
    trailer modal (`ui/components/YouTubeTrailerModal.kt`).
  - `data/api/YouTubeExtractor.kt` (`InAppYouTubeExtractor`) for native ExoPlayer playback. It calls
    `youtubei/v1/player` with spoofed `VISIONOS`, `ANDROID_VR`, `ANDROID` and `IOS` clients. It uses a hard-coded
    InnerTube key, or a key and `visitorData` scraped from `sw.js_data` / the watch page
    (`YoutubeGuestSession.kt`). It picks the best HLS or progressive stream and plays it through
    `YoutubeChunkedDataSourceFactory`.
- **Home and subscriptions**: ARVIO has none. There is no `browse` call, no `FEsubscriptions` and no Google sign-in
  for YouTube. Its YouTube use is search plus trailers plus a local list of saved video ids
  (`YouTubeCollection.kt`).

So ARVIO gives Helix nothing for subscriptions or a home feed. Its search and native playback are scraping private
endpoints.

### 4.2 Options

| | A. Official: Data API v3 + IFrame player | B. Unofficial: InnerTube / NewPipeExtractor + Media3 | C. Grayjay plugin runtime |
| --- | --- | --- | --- |
| Subscriptions, playlists, liked | Yes, with OAuth (`youtube.readonly`) | Only with cookie sign-in to private endpoints (account risk), or a local follow list | Yes, through the YouTube plugin's own sign-in |
| Home / recommendations | No API. Approximate with the newest uploads from subscriptions. | Possible through InnerTube `browse` with cookies | Plugin "home" (recommendations) |
| Watch Later / history | No (the API stopped returning them) | With cookies | Partly |
| Search | `search.list`, 100 quota units per call (10,000 units per day by default, so about 100 searches) | Free, unlimited | Plugin search |
| Playback | IFrame in a WebView: ads, no Premium benefits (the WebView has no YouTube sign-in), no `SpatialExternalSurface` | Native Media3: no ads, same surface and controls as Plex, best XR quality | The plugin returns stream URLs that Helix plays in Media3 |
| Terms of Service | Allowed (API Services Terms; the IFrame player is the approved player) | Against the YouTube ToS (no access other than through the API or player). ARVIO keeps it sideload-only for this reason. | Against the YouTube ToS (the plugin scrapes too) |
| Breakage | Stable | Breaks every few weeks (client versions, PO tokens, `n` parameter). NewPipeExtractor is maintained and fixes faster than a hand-rolled port. | Depends on FUTO plugin updates |
| Cost in Helix | Small: about 400 lines plus one dependency | Medium. NewPipeExtractor is GPL-3.0: fine for a private build, a problem if Helix is ever distributed. | Large: a JS runtime (V8 / J2V8, tens of MB) plus Grayjay's package host code. The FUTO Source First licence does not allow commercial use. |

### 4.3 Recommendation

Build option A now. Keep option B as an owner decision behind a build flag (4.5). Keep C only as a fallback if A and
B both fail.

What A needs:

- **A Google Cloud project, owned by the owner**, with the YouTube Data API v3 enabled.
- **An OAuth client of type "TVs and Limited Input devices"**. Use the OAuth 2.0 device flow: Helix shows a code and a
  URL (`https://www.google.com/device`), and the owner approves on the phone. This is the same pattern as the Plex PIN
  and Jellyfin Quick Connect cards, and it works on a headset without a browser. Endpoints:
  `POST https://oauth2.googleapis.com/device/code`, then poll `POST https://oauth2.googleapis.com/token`
  (`authorization_pending`, `slow_down`, `access_denied`, `expired_token`). Store the refresh token in `CryptoStore`.
  The client id and secret go into `HELIX_YOUTUBE_CLIENT_ID` / `HELIX_YOUTUBE_CLIENT_SECRET` (`siteValue`, kept out of
  git like the Spotify client id). For an installed app the secret is not secret, and Google treats it that way.
- **The OAuth consent screen set to "In production"**, not "Testing". In Testing, Google lets refresh tokens expire
  after 7 days, so the owner would need to sign in again every week. In production without verification, Google shows
  an "unverified app" warning at consent, and the app is limited to 100 users. Both are fine for one owner.
- **No API key** is needed once signed in: every call uses the bearer token. A key is only needed for signed-out
  search, and the design does not offer that.

Data calls (quota units in brackets):

| Screen | Calls |
| --- | --- |
| Subscriptions feed | `subscriptions.list?mine=true&part=snippet&maxResults=50` (1 per page). Then `channels.list?id=a,b,c&part=contentDetails` (1 per 50 channels) for `relatedPlaylists.uploads`, then `playlistItems.list?playlistId=UU...&maxResults=5` (1 each). Merge and sort by `publishedAt`. Cache for 30 min. About 2 + N units per refresh (N = channels, capped at 50 most recent). |
| My playlists | `playlists.list?mine=true&part=snippet,contentDetails` (1) |
| Liked videos | `videos.list?myRating=like&part=snippet,contentDetails&maxResults=50` (1). The `LL` playlist is no longer readable through `playlistItems.list`. |
| Playlist / channel uploads | `playlistItems.list` (1 per page) |
| Durations and live state | `videos.list?id=a,b,c&part=contentDetails,snippet,liveStreamingDetails` (1 per 50 ids) |
| Search | `search.list?q=...&type=video&part=snippet&maxResults=25` (100). Only on submit. |

A `403` with reason `quotaExceeded` maps to a clear message ("YouTube daily quota used up, resets at midnight Pacific
time"). The feed keeps its cached copy.

Playback: `com.pierfrancescosoffritti.androidyoutubeplayer:core:13.0.0`, the same version as ARVIO. Version 13.0.0
changed the player origin to the app's package, which fixed the "missing referer" playback errors that 12.x had.
Disable the library's own fullscreen and use Helix's states A, B and C (section 2.5).

### 4.4 ToS notes for option A

- Do not change or hide the player, its ads or its branding. Do not cache video data. Metadata caching is allowed for a
  limited time: 30 minutes is well inside it.
- Show the "YouTube" source badge and the channel name on Detail.
- Sign-out revokes the token: `POST https://oauth2.googleapis.com/revoke?token=...`.

### 4.5 Owner decision: native playback (option B)

Option B gives ad-free native playback, the XR video surface, and the same controls as Plex. It breaks the YouTube ToS
and needs ongoing fixes. If the owner wants it: add a `youtubeNative` build flag (default off), use
NewPipeExtractor for stream URLs only (not a hand port of ARVIO's extractor), and keep the Data API for subscriptions
and search. With the flag off, nothing from B is compiled in.

## 5. Spotify

No change. The App Remote mini bar and the `SpotifyBrowse` chip stay in state A, inside `MusicSlot`'s header area
above the compact browser. Spotify is not a browse tab and does not show in B-browse. When a video starts and Spotify
is playing, call `SpotifyViewModel.togglePlayPause()` (there is no `pause()`), guarded by
`LocalPlayerState.Active.snapshot.isPlaying`. A setting turns this off.

## 6. Module layout, dependencies, removal, tests

### 6.1 Packages, not a Gradle module

A `:media` module would need `CryptoStore`, `SiteConfig`, `MediaHttp`, the theme and the cockpit tokens
(`PanelCorner`, `DockTouchTarget`) moved into a shared `:core` module first. That is a refactor of the whole app, and
it does not fit one session. Use packages inside `:app`. A later move to a module stays easy if the new packages
depend only on `media/*`, `auth/CryptoStore` and `ui/theme`.

```
media/                      existing: PlexClient, JellyfinClient, MediaModels, MediaViewModel, Media3PlayerController, MediaHttp
media/catalog/              BrowseSource impls glue, CatalogRepository, HomeRow, merge and sort logic
media/browse/               BrowseRoute, BrowseTab, BrowseNavigator (pure), BrowseViewModel
media/iptv/                 M3uParser, XmltvParser, IptvModels, IptvSource, (XtreamClient)
media/youtube/              YouTubeDeviceAuth, YouTubeDataApi, YouTubeSource, YouTubePlaybackState
ui/media/browse/            MediaBrowser (compact/expanded), HomeScreen, LibrariesScreen, LibraryGrid, SearchScreen, DetailScreen
ui/media/guide/             NowNextList, EpgGrid, GuideLayout (pure cell maths)
ui/media/youtube/           YouTubePlayerHost, YouTubeSignInCard
ui/media/components/        PosterCard, ThumbCard, PagedRow (chevrons), SourceBadge, HoverFocusOutline
ui/spatial/                 UrxrCursorController (new), UrxrExternalCockpit and PixelTrackpadDeck (changed)
ui/cockpit/                 CockpitLogic: cockpitLayout() replaces mediaSlotMode()
```

### 6.2 Dependencies

Add to `gradle/libs.versions.toml`:

```toml
[versions]
coil = "3.3.0"                 # Coil 3.x, Kotlin 2.2 / Compose BOM 2025.09 compatible; take the newest 3.x patch at build time
androidyoutubeplayer = "13.0.0"
kxml2 = "2.3.0"

[libraries]
androidx-media3-exoplayer-hls = { group = "androidx.media3", name = "media3-exoplayer-hls", version.ref = "media3" }
coil-compose = { group = "io.coil-kt.coil3", name = "coil-compose", version.ref = "coil" }
coil-network-okhttp = { group = "io.coil-kt.coil3", name = "coil-network-okhttp", version.ref = "coil" }
androidyoutubeplayer-core = { group = "com.pierfrancescosoffritti.androidyoutubeplayer", name = "core", version.ref = "androidyoutubeplayer" }
kxml2 = { group = "net.sf.kxml", name = "kxml2", version.ref = "kxml2" }
```

`app/build.gradle.kts`: `implementation` for the first four, `testImplementation(libs.kxml2)`. Notes:

- `media3-exoplayer-hls` uses the existing `media3` ref (1.11.1), so all Media3 artifacts stay on one version.
  MPEG-TS from Dispatcharr already plays with the core extractors. HLS is for M3U entries that are `.m3u8` and for
  YouTube live in option B.
- Coil uses Helix's `OkHttpClient` (`OkHttpNetworkFetcherFactory { client }`). Then Plex artwork goes through the same
  TLS setup, and the Jellyfin `Authorization` header can be added per request.
- `androidyoutubeplayer` pulls in `androidx.lifecycle`. ARVIO excludes it. Helix uses lifecycle 2.9.0: check that the
  resolved version does not drop. If Gradle picks a lower one, add the same `exclude(group = "androidx.lifecycle")`.
- `kxml2` is test-only. `org.xmlpull.v1.XmlPullParser` in `android.jar` is an interface, so the stub does not throw,
  and `KXmlParser` provides the implementation on the JVM. `isReturnDefaultValues = true` is already set.
- The existing Guava constraint stays.
- Remove nothing from the catalog: `androidx.xr.compose` is still used for `SpatialPanel` and
  `SpatialExternalSurface`.

### 6.3 SpatialFin removal (step 1)

| File | Change |
| --- | --- |
| `media/SpatialFinHost.kt` | Delete |
| `app/src/test/java/com/onyxlens/helix/media/SpatialFinHostTest.kt` | Delete |
| `app/src/main/AndroidManifest.xml` | Remove `<package android:name="dev.spatialfin" />` from `<queries>` (keep `com.spotify.music`) |
| `ui/spatial/AndroidXrCockpitScreen.kt` | Remove the `spatialFinHost` / `spatialFinState` / `spatialFinController` block (about lines 178-182), the `embedded = EmbeddedMediaControls(...)` argument (about 449-467), the `SpatialActivityPanel` panel (item 6, about 505-514), and the imports `SpatialActivityPanel`, `SpatialActivityPanelController`, `SpatialFinHost`, `SpatialFinState` |
| `ui/cockpit/MediaSlot.kt` | Remove `MediaSource.EMBEDDED`, `EmbeddedMediaControls`, the `embedded` parameter and its chip filter, and the `SpatialFinSection` / `SpatialFinState` imports |
| `ui/panels/PanelsHost.kt` | Drop the `embedded = null` argument of `MusicSlot` |
| `ui/media/MediaPanel.kt` | Delete `SpatialFinSection` and the unused `MediaPanel` composable. Keep `MediaSignIn` and `formatClock`. |
| `docs/aura-test-runbook.md` | Remove section 4 step H and the SpatialFin preconditions. Add a pointer to section 8 of this file. |

Check with `git grep -n -i spatialfin` (expected: only this design doc and history).

### 6.4 Tests to add

All JVM unit tests in `app/src/test/java/com/onyxlens/helix/...`, in the style of the existing `PlexClientTest` /
`JellyfinClientTest` (MockWebServer, `MediaTestSupport.kt` fakes):

| Test | Covers |
| --- | --- |
| `ui/cockpit/CockpitLogicTest` (extend) | Every row of the `cockpitLayout` table, `sidePanelVisible` with the new layout |
| `media/browse/BrowseNavigatorTest` | Per-tab stacks, re-tap pops to root, duplicate push ignored, every `back()` outcome, expand/collapse keeps the stack |
| `media/PlexBrowseTest` | Sections, paged `all` with container headers, `children`, `hubs/search`, scrobble paths, artwork URL has the token, `lastViewedAt` mapping |
| `media/JellyfinBrowseTest` | `UserViews`, paged `Items`, bare-array `Items/Latest`, seasons and episodes, search, played POST / DELETE, image URL with tag |
| `media/catalog/CatalogRepositoryTest` | Continue Watching merge order across providers, one source failing leaves the other rows, signed-out source gives a setup card |
| `media/iptv/M3uParserTest` | Header `url-tvg`, attributes with commas and quotes, missing `tvg-id` key fallback, `#EXTVLCOPT` headers, BOM, CRLF, junk lines |
| `media/iptv/XmltvParserTest` | Offsets (`+0000`, `-0500`, missing), window filtering, unknown channels skipped, gzip input, broken programme skipped without failing the file |
| `media/iptv/IptvSourceTest` | ETag caching (304), now/next binary search, group listing, resolve gives `isLive` and headers |
| `ui/media/guide/GuideLayoutTest` | Cell x and width from start/stop, clipping at the window edges, now-line offset |
| `media/youtube/YouTubeDeviceAuthTest` | Device code request, `authorization_pending` and `slow_down` back-off, `expired_token`, refresh, revoke |
| `media/youtube/YouTubeDataApiTest` | Subscriptions paging, uploads playlist lookup via `channels.list`, merged feed order, `quotaExceeded` mapping, durations via `videos.list` |
| `media/MediaViewModelTest` (extend) | Live play sends no resume and no reports, starting YouTube stops Media3, `PlayOrigin.CENTER` sets the centre to VIDEO and back returns to BROWSE |
| `ui/spatial/UrxrCursorControllerTest` | Cursor clamping to display bounds, event building (hover / down-up / scroll) at the right coordinates |

## 7. Build plan (one Sonnet session)

Each step ends green with `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug` and is one commit on
`media/native-browse`. If the session runs out, the next session continues from the last green commit. Steps 1-10
are the core. Steps 11-13 can be a second PR without blocking the first.

1. **Remove SpatialFin** (section 6.3). Pure deletion. Run `git grep -n -i spatialfin` and the build.
2. **Model**: extend `MediaItem`, add `ItemKind`, `Artwork`, `Library`, `Page`, `BrowseSource`, and the `IPTV` and
   `YOUTUBE` providers. Fix the `when` exhaustiveness in `MediaViewModel.client()` / `describe()` and in
   `MediaSlot.LibraryList`. Existing tests must still pass unchanged.
3. **Plex browse** (section 3.2) and `PlexBrowseTest`.
4. **Jellyfin browse** (section 3.3) and `JellyfinBrowseTest`. Test against the owner's server version when reachable.
   Otherwise note in the PR that the endpoints were checked only against MockWebServer fixtures.
5. **IPTV**: `M3uParser`, `XmltvParser`, `IptvSource`, the settings fields in `MediaSetupSection` (M3U URL, EPG URL,
   defaults from `HELIX_DISPATCHARR_URL`), the `media3-exoplayer-hls` and `kxml2` dependencies, and the tests.
6. **Xtream (optional)**: `XtreamClient` with lenient lists. Skip it if the owner does not want Dispatcharr VOD.
7. **Catalog and navigation**: `CatalogRepository`, `BrowseNavigator`, `BrowseViewModel` (Home rows, library paging,
   search fan-out with debounce, guide window), and the tests.
8. **Cockpit layout**: `cockpitLayout()` in `CockpitLogic.kt` and its tests. Rewire `AndroidXrCockpitScreen`: the
   centre shows Moonlight, `MediaBrowser` expanded, or video. The slot shows compact browse, mini video or the desktop
   mini. Slot height 420 to 480. Keep the single `SpatialExternalSurface` call site.
9. **Browse UI**: Coil setup, `components/*` (cards, `PagedRow` with chevrons, hover/focus outline), then Home,
   Libraries, Library grid, Search, Detail, Now/Next, EPG grid. `MusicSlot` hosts the compact `MediaBrowser` under the
   Spotify bar and drops the old flat `LibraryList`.
10. **Playback handoff**: `play(ref, origin)`, live mode in `VideoControlsBar` (programme, channel up/down), the Back
    behaviour from B to B-browse with the video in the slot, Spotify pause on video start, and the phone `SurfaceView`
    player in `PanelsHost` (`canPlayVideo = true` when there is no XR session).
11. **YouTube**: `YouTubeDeviceAuth`, `YouTubeDataApi`, `YouTubeSource` (feed, playlists, liked, search on submit),
    the sign-in card, `YouTubePlayerHost` for A/C/B, and the `HELIX_YOUTUBE_CLIENT_ID` / `_SECRET` site values. With
    no client id configured, the YouTube tab shows "Set up in Settings" and nothing else. Remove `launchApp` for
    YouTube from `MediaSlot`.
12. **URXR**: a Media column in `UrxrExternalCockpit` (compact in the right column, expanded and video in the
    centre), `UrxrCursorController` with the overlay cursor and event injection, the eyes-free full-screen
    `PixelTrackpadDeck` (gestures, edge zones, haptics), cursor-position routing (Moonlight panel gets absolute mouse
    input, everything else goes to Helix; no modes), the on-glasses trackpad guide, and the on-glasses keyboard for search. No Media tab on the phone.
13. **Docs**: `docs/configuration.md` (new site values), `docs/upstream-contracts.md` (new sections: Plex browse
    endpoints, Jellyfin browse endpoints, Dispatcharr outputs, YouTube Data API and OAuth, androidyoutubeplayer), and
    the `docs/aura-test-runbook.md` checks from section 8.

Guard rails for the implementing agent:

- Do not change sign-in flows, `orderConnections`, the Direct Play rule, or progress reporting except where a step
  says so.
- Do not add a navigation library, Hilt, Room or Gson.
- Keep every new network call inside the existing `runCatchingApi` / `MediaApiException` pattern.
- The UI must not call clients directly. It talks only to `BrowseViewModel` and `MediaViewModel`.

## 8. Cannot be verified without the headsets

Put these in `docs/aura-test-runbook.md` as pass/fail checks:

Aura (Android XR):

- Ray hover outlines on cards in a `SpatialPanel`, and pinch-drag scrolling of `LazyRow` / `LazyVerticalGrid`. Are the
  page chevrons enough, or is drag scrolling usable too?
- Text size and card size readable at the default panel distance in the slot (640 x 480) and in the centre.
- The B to B-browse swap with the video moving to the slot without a black frame or a pause (one
  `SpatialExternalSurface`, a modifier change only).
- Dispatcharr MPEG-TS live channels through `SpatialExternalSurface`: start time, A/V sync, channel change time.
- `YouTubePlayerView` (WebView) inside a `SpatialPanel`: playback starts, no error 152/153, sound, and the reload
  when it moves between C and B.
- The YouTube device-code sign-in card from the headset, approved on the phone.
- EPG grid scroll smoothness with the real channel count.

URXR:

- `UrxrCursorController`: injected hover, click and scroll reach Compose inside the `Presentation`, at the right
  position, at the display's real resolution.
- Eyes-free deck: gestures, edge zones and haptics usable without looking; the trackpad guide appears on the glasses from a 1 s rest or the menu row.
- Video plays on the glasses (`SurfaceView` in the Presentation) while browsing with the cursor.
- Cursor routing: crossing the Moonlight panel edge hands off cleanly both ways; the remote cursor lands where the
  local one entered; no moves leak into Moonlight while the cursor is outside the panel.
- A WebView (YouTube) inside the Presentation.

Phone:

- The full-screen `SurfaceView` player and the system back from player to Detail. This can be checked on any Android
  phone, so it does not block on the headsets.

## 9. Open question for the owner

1. **YouTube scope.** Will you create the Google Cloud project and the "TVs and Limited Input devices" OAuth client
   (consent screen set to "In production"), so Helix gets subscriptions, playlists and search through the official
   API? Owner decisions (2026-11-26): no ads, ever (he has YouTube Premium); the unofficial native-playback flag
   (section 4.5, NewPipeExtractor) is ruled out. First try the official player signed in with his Premium account;
   if Premium cannot apply inside Helix's WebView, a different legitimate route must be found before step 11 ships.
   Without the OAuth client, the YouTube tab stays "Set up in Settings". Steps 1-10 do not depend on this answer.

Defaults that need no answer unless the owner disagrees: Dispatcharr is reached over https through its reverse proxy;
Xtream (step 6) is skipped unless Dispatcharr VOD is wanted; on URXR all browsing is on the glasses with the
cursor (the phone is an eyes-free pad only).
