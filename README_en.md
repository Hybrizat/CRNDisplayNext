# CRN Display Native Extended

English | [中文](README.md)

Create: Railways Navigator Display Native Extended is an add-on mod for [Create: Railways Navigator](https://github.com/MisterJulsen/Create-Train-Navigator), providing JR East-style platform departure boards, train destination indicators and in-car VIS displays.

---

## Display Types

| Display | Registry name | Placement | Content |
| --- | --- | --- | --- |
| JRE Concourse Display | `jre_station` | Station | Departure board with a 番線 (platform) column |
| JRE Platform Display | `jre_platform` | Platform | Departure board without the platform column, optional direction arrows |
| JRE Front Destination | `jre_front` | Train front | Train category block + destination / line name |
| JRE Side Destination | `jre_side` | Train side | Next stop / destination / line name, three layouts |
| JRE Passenger VIS | `jre_vis` | Inside the train | Route map (header + station ribbon) |
| Custom Image Display | `jre_graphics` | Anywhere | Shows an image from the internet |

---

## Features

### Through Services (直通区段)

- The destination is resolved across sections, to the **end of the whole through group** rather than stopping at the handover station
- Platform and concourse boards are correct too: CRN only attaches the journey snapshot to displays mounted on a train, so the client asks the server for each train's through destination, caches it per (train, running session), and keeps showing the previous value while it refreshes
- Colours follow the section the train is working, and the VIS ribbon is colour-banded per section

### Destinations

- Resolved from the **section the individual call belongs to**. Every row of a departure board is one call, so a row cannot be labelled from wherever the train happens to be at that moment
- Honours CRN's **station blacklist**: when the terminus is blacklisted, it walks back to the nearest station that may be named
- Cyclic and turn-back timetables no longer mistake the first stop for the terminus

### Departure Boards

- Platform and concourse boards use a three-colour LED dot matrix, with amber destinations by default, green scheduled times and red delay notices
- Train text can be the train name, the train category or the line name
- Category / line colour background (optional)
- Supports time formats, repeated departures for the same train and per-column widths. Set a width to `-1` to allocate it from the board size or `0` to hide that column
- Narrow panels use two or three lines per departure and show fewer departures at once. Narrow concourse panels display the platform number on its own
- Optional via stations scroll in their own area on wide boards or within the destination column on narrower boards
- The platform display can show ← / → direction arrows: each row is matched against the left/right filter by the platform (or station name) it calls at, with `*` wildcards; leave a filter empty and that side draws nothing
- When a train is late the time cell alternates between the timetable time and “遅れN分” every 4 seconds; on boards more than one block tall a scrolling caption along the bottom names the delay and its cause. The data comes straight from CRN's `BoardEntry`, with no server request. The caption only takes a row while something is late
- Regular services show the destination name. With "Major Station Destination" enabled on a loop, the board displays the direction of a major stop in the forward half of the loop. It ranks stops by station-tag size and uses the midpoint when no tags are available

### Destination Indicators

- **Front** uses an E233-style full-colour LED matrix; **Side** uses a dot-matrix layout
- Both share one set of settings:
  - **Preset**: Custom / E233 Chuo / E233 Commuter / E235 Loop; picking a preset overrides the per-column values, and switching back to Custom restores the last custom values
  - **Left**: Auto (category first, line name when none) / Category / Line name / Train name / Hidden
  - **Main**: Destination / Line name / Destination ⇄ Line name / Loop direction / Direction ⇄ Line name; Front also has a full-width “Line name only” mode
  - **Next stop** (Side only): Off / Always / Stopped only / Moving only
  - **Alternate interval**: 2–10 seconds
- Text that does not fit shrinks down to 50% of its normal size, then scrolls horizontally
- “Loop direction” names tagged stations in the forward half of the loop (or the farthest stop when none is tagged), separated by “・”

### Passenger VIS

- Upper part: category block, destination, current / next station, time; “show line color” decides whether the upper band is line- or category-coloured (line by default; the category badge always keeps the category colour)
- On approach and while stopped, the VIS uses CRN's door-side data to show a left/right arrow or “This Side” / “Opposite Side”. Double-sided displays calculate the direction for each viewing face, including after the train reverses. The indicator can be turned off in the display settings
- Lower part: route ribbon, colour-banded per section; the pointer marks the current station while dwelling, and a green arrow points at the station ahead while running
- Linear route maps show up to 28 stops per page. The current section opens first and alternates with up to five upcoming stops and other sections every four seconds by default. Set the page interval to `0` to show the current section only
- Long station names shrink to the vertical space available instead of being clipped
- A loop timetable (cyclic) switches to the ring layout and draws one turn only: a repeated closing station is deduplicated and the arc already covered stays greyed
- Stations already passed are greyed out, and nothing is projected into the next cycle
- Minutes to arrival are drawn inside each upcoming stop's circle and shrink to fit the circle when longer; the same goes for loop and linear displays
- Multi-block VIS panels on assembled trains detect the full panel size before the first draw. Status messages such as “Do not board” use per-character font fallback
- With connections enabled, the lower panel alternates between the route map and transfer information every four seconds on approach and while stopped. Each page lists up to six lines. The station name and door indicator remain visible above
- Group Create stations under the same CRN station tag to show transfers across platforms. The list includes named lines with departures available from CRN, omitting the current line, cancelled services and duplicates. If none qualify, the route map stays on screen
- The settings for on-board stats and carriage number are present, but the VIS does not display them yet

### Custom Image Display

- Point it at an http(s) URL
- The server downloads and caches the image; the client never goes to the network itself. "Browse…" lets you preview a URL or pick an image the server has already cached
- The image can be changed at any time, including while the train is assembled
- The image keeps its aspect ratio and is centred (bars) by default; the settings button cycles through Crop to Fill and Stretch to Fill. The base colour is baked into the texture so the display draws a single quad and does not flicker against it at distance

---

## Mod Dependencies

- Create 6.0.10
- Create: Railways Navigator beta 0.10.1 (recommended; 0.10.0 still runs, but without the fixes listed below)
- DragonLib beta 3.0.28

*Only tested with the above mod versions; compatibility with other versions is not guaranteed.*

---

## Installation

- Singleplayer: drop the mod into `mods`
- Dedicated server: **the server needs it as well**. Resolving through-service destinations and downloading custom images both happen server-side; with a client-only install those two features do not work, and everything else displays normally

### Fonts

Only freely redistributable faces ship with the mod:

| Use | Bundled face | Licence |
|---|---|---|
| Japanese body | M+ 2P (medium / bold / light) | M+ FONTS LICENSE |
| Missing glyphs | Noto Sans CJK (fills what M+ lacks) | SIL OFL 1.1 |
| Service, destination and via text on departure boards | Fusion Pixel 12px Mono (Japanese and Simplified Chinese) | SIL OFL 1.1 |
| Latin / clock | Liberation Sans (metric-compatible with Helvetica, similar shapes) | SIL OFL 1.1 |

Departure boards map each bitmap pixel to one LED. Fields that are too small, labels with missing glyphs, and installations with a custom ShinGo Bold use the outline font. The bundled bitmaps come from [Fusion Pixel 2026.11.10](https://github.com/TakWolf/fusion-pixel-font/releases/tag/2026.11.10). Their license notices ship in `assets/crndisplaynext/fonts/fusion-pixel/`.

Full licence texts are shipped in `assets/crndisplaynext/fonts/` (`LiberationSans-OFL.txt`, `NotoSans-OFL.txt`).

Fonts that need a licence are **not** distributed, but can be dropped into `<game dir>/crndisplaynext/fonts/` (`.otf` / `.ttf`):

- `ShinGo`: file name containing `shingo` / `shin-go`; supply both the `Medium` / `Regular` and the `Bold` weight for a consistent look
- `Helvetica Neue` / `Arial`: file name containing `helvetica` / `arial`, replacing the bundled Liberation Sans
- `Neue Frutiger World`: file name containing `frutiger`, used for the station badge

Resolution order:

- Japanese body: ShinGo → M+ → Noto Sans → system default
- Per-glyph gaps: the primary → M+ → Noto Sans → system default (only the missing character is substituted)
- Latin / clock: user Helvetica / Arial → Liberation Sans
- Station badge: user Frutiger → Noto Sans

---

## Upgrading from 0.2.2

0.3.0 requires **CRN 0.10.0-C6 or newer**. If you are still on CRN 0.9.x, please stay on 0.2.2. 0.10.1 is recommended: it fixes blacklisted stations being ignored and priority destinations not working, while this mod's own blacklist fallback remains in place.

- Train and station data now come from CRN's public snapshot API. A client-side mixin checks the VIS panel size after Create builds the carriage's render copy
- "Hide technical stops" has been removed — use CRN's own pass-through / technical stop settings instead
- The destination is now the end of the current section, and the station blacklist is honoured
- Helvetica Neue and Neue Frutiger World are no longer bundled (commercial faces); the clock now uses Liberation Sans and the station badge uses Noto Sans, and licensed users can restore the originals by dropping them into `crndisplaynext/fonts/`

---

## Known Issues

- **CRN 0.10.1 dependency limitation**: When a station is configured to open doors on both sides, CRN reports a single door side, so the VIS displays only one side
- When performing a turn-back with two timetable segments having different train types, the train type may be incorrectly recognized for a short time after departure
- Issues may occur when the display width is insufficient

---

## Future Plans

- CR, JRW and other style displays
- Line detail displays

---

## License

This project is licensed under the GNU General Public License version 3 (GPL-3.0-only). [Full license text](LICENSE)

---

## Disclaimer

- Although the currently implemented display style is named after `JRE`, it actually references the display methods of some private railways. Therefore, it can be considered a `JRE-flavored` display.
- This mod makes extensive use of generative AI assistance. If this causes you any discomfort, we sincerely apologize.
