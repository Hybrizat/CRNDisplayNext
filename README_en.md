# CRN Display Native Extended

English | [中文](README.md)

This add-on for [Create: Railways Navigator](https://github.com/MisterJulsen/Create-Train-Navigator) (CRN) adds six styles to the Advanced Display Board. Build JR East-style departure boards, fit trains with front and side destination signs, show passengers the route and connecting lines on an in-car VIS, or display a custom image.

## Installation and compatibility

This branch builds **0.3.0-beta**. The following versions were used for development and multiplayer testing.

| Component | Tested version |
| --- | --- |
| Minecraft / Java | 1.21.1 / 21 |
| NeoForge | 21.1.219 |
| Create | 6.0.10 |
| Create: Railways Navigator | 0.10.1-beta |
| DragonLib | 3.0.28-beta |

1. Install NeoForge, Create, CRN, DragonLib and their dependencies.
2. Put the regular mod JAR in your game's `mods` folder. The `-sources.jar` contains only source code.
3. **For multiplayer, install the mod on both the client and the server.** We recommend matching versions. The server resolves departure board destinations, looks up connections and downloads images.

This branch requires CRN 0.10.0-C6 or later. We recommend 0.10.1-beta as listed above. If you still use CRN 0.9.x, stay on version 0.2.2 of this add-on.

## Choosing a display

Open the settings on a CRN Advanced Display Board. Choose a display type, then a style. The names below match the English menus in CRN 0.10.1.

| CRN display type | Style | Registry name | What it shows |
| --- | --- | --- | --- |
| Platform Display | JRE Station | `jre_station` | Concourse departures with a platform number (番線) column |
| Platform Display | JRE Platform | `jre_platform` | Departures without the platform column, with optional direction arrows |
| Train Destination | JRE Front | `jre_front` | Service type, destination, line name or loop direction |
| Train Destination | JRE Side | `jre_side` | Destination sign with an optional next stop or a full-width line name |
| Passenger Information | JRE VIS | `jre_vis` | Current or next stop, route map, arrival estimates, door side and connections |
| Static Text | Custom Image Display | `jre_graphics` | An image from a URL or the server cache |

## Platform and concourse boards

Both use a three-colour LED dot matrix. The default colours are amber for destinations, green for scheduled times and red for delays.

- **Train text and columns.** Show the train name, service type or line name, with an optional service or line colour background. You can change the time format and allow multiple departures for the same train. Set an adjustable column width to `-1` for automatic sizing or `0` to hide it.
- **Narrow boards.** Each departure can wrap onto two or three rows, reducing the number of departures shown at once. Very narrow concourse boards may show only the platform number. Optional via stations scroll in a separate area on wide boards or within the destination column on narrow boards.
- **Direction arrows.** On JRE Platform, the left and right filters match each departure's platform number or station name. Use `*` as a wildcard. Leave a filter blank to hide the arrow on that side.
- **Delays.** The time field alternates between the scheduled time and “遅れN分” every four seconds. Boards taller than one block also scroll delay information from CRN along the bottom. The bottom row returns to departures when there are no delays.
- **End of service.** The message follows the display language, including “Service has ended for today” in English and “本日は終了しました” in Japanese.

### Through services and loop directions

Each departure uses **the section that contains that particular stop**. If a train runs from A through B to C and changes sections at B, the board at A shows C. If the terminus is on CRN's station blacklist, the board works back to the nearest visible stop. Train signs and the VIS also resolve the destination across linked sections. The VIS route ribbon shows each section in its own colour.

On a loop, enable **Major Station Destination** to show the direction of a major stop in the forward half of the loop. The board favours stations whose CRN tags contain more members. When the tags do not distinguish the stops, it favours an eligible stop near the halfway point.

## Front and side signs

Choose **Sign preset** in the JRE Front or JRE Side settings. Switching back to **Custom** restores your previous field choices.

| Preset | Left field | Main field | Next stop on JRE Side |
| --- | --- | --- | --- |
| Custom | Your choice | Your choice | Your choice |
| E233 Chuo | Auto | Destination | At stops |
| E233 Commuter | Auto | Destination ⇄ Line | At stops |
| E235 Loop | Hidden | Direction ⇄ Line | Off |

- Under Custom, choose Auto, Service, Line, Train or Hidden for the left field. Auto prefers the service type. The main field can show the destination, line name or loop direction. The destination or direction can alternate with the line name every 2–10 seconds, with a default of 4 seconds.
- On JRE Side, set **Next stop** to Off, Always, At stops or Moving. Select **Line only** to use the entire sign for the line name.
- Loop direction selects up to two landmarks from the forward half of the loop, prioritising tagged stations. They appear in travel order, separated by “・”. Other routes show the destination.
- Normal lettering occupies about 75% of the row height. Wide text shrinks proportionally down to 50% of its normal size before scrolling horizontally. This rule applies only to front and side signs.

## Passenger VIS

The **upper panel** shows the service type, destination, current or next station and clock. **Upper Band Uses Line Color** is on by default. Turn it off to prefer the service colour. The badge keeps the service colour.

**Door indicators** use CRN's exit direction on approach and while stopped. Depending on the screen's orientation, passengers see a left or right arrow or a “This Side” / “Opposite Side” message. Each face of a double-sided display is calculated separately, including after the train reverses. Turn off **Show exit direction** to hide the indicator.

### Route map and arrival estimates

- Linear maps show up to 14 stops per row and 28 per page. By default, the current section alternates with up to five upcoming stops and other sections every four seconds. Set **Route Map Page Interval (Seconds)** to `0` to keep the current section on screen. Connections have a separate switch.
- Cyclic timetables automatically use a ring map. The map shows one circuit, merges a repeated closing stop and greys out the section already travelled.
- A pointer marks the current stop while the train is stationary. A green arrow points ahead while moving. Both layouts show minutes to arrival inside the stop circles. Long names and numbers shrink to fit.

### Setting up transfers across platforms

1. Put the Create stations serving different platforms in **one CRN station tag**. For example, add Central 1 on Line A and Central 2 on Line B to a tag called Central.
2. Give each line a name in CRN and check that the connecting service has an available departure.
3. Enable **Show next connections** in the VIS settings. It is on by default. Passengers on Line A can now see Line B as their train approaches or stops at Central 1.

The lower panel alternates between the map and connections every four seconds, with up to six lines per page. The station name and door indicator remain visible above. The list excludes the current train and line, cancelled services, calls already passed, terminating services and unnamed lines. Each line appears once. The map stays on screen when there are no eligible connections.

## Custom Image Display

Choose **Static Text → Custom Image Display** and enter a direct HTTP or HTTPS image URL. Open **Browse...** to preview a URL or choose from the 16 most recently cached images on the **Cached** tab. You can change the image in the display settings even after the train is assembled.

- Images are centred at their original aspect ratio by default. You can also choose **Crop to fill** or **Stretch to fill**.
- Width and height are each limited to 4,096 pixels. The PNG produced by the server must fit within 16 MiB.
- **Network access and privacy.** Previewing or loading an uncached image makes the server contact the image host. In singleplayer, the integrated server runs on your computer. The server stores images and original URLs in `<world folder>/crndisplaynext/cache/`. Players browsing the cache receive URLs and thumbnails. Use links you can share publicly and avoid URLs containing private tokens or credentials.
- The cache identifies images by URL. If you replace an image at the same address, use a new URL to display the update immediately.

You can also aim at a stationary Advanced Display Board and use these shortcuts. For displays on assembled trains, use the display settings.

| Command | Action |
| --- | --- |
| `/gfxgui` | Opens the picker for a board already set to Custom Image Display |
| `/gfxurl <url>` | Sets the image URL directly and switches the board to Custom Image Display if needed |

## Multiplayer and performance

- **Departure boards.** The client caches destinations by train, running session and stop, keeping the last result visible during refreshes. The server shares journey and destination lookups within a tick and rebuilds the loop station index after station tags change.
- **VIS connections.** Displays on the same client share a lookup for each visit. The server reuses queries for the same train and station within a tick and normally sends only line IDs, names and colours. Populated lists refresh about every eight seconds. The client falls back to CRN's original query if the compact channel is unavailable or the result exceeds its limits.
- **Images.** Screens and previews on one client share an in-progress request for the same URL. The server reads and splits files asynchronously and can share chunks across players. Each tick, it sends up to 512 KiB of image data per player and 4 MiB in total. Large images arrive over several ticks.

## Fonts

All displays work with the bundled fonts.

| Use | Bundled font | Licence |
| --- | --- | --- |
| Japanese text | M+ 2P (Medium, Bold, Light) | M+ FONTS LICENSE |
| Missing glyphs and station badges | Noto Sans CJK | SIL OFL 1.1 |
| Service, destination and via text on departure boards | Fusion Pixel 12px Mono (Japanese and Simplified Chinese) | SIL OFL 1.1 |
| Latin text and clock | Liberation Sans | SIL OFL 1.1 |

Departure boards map each bitmap pixel to one LED. Small fields, missing glyphs and installations with a custom ShinGo Bold use outline fonts. The bitmaps come from [Fusion Pixel 2026.11.10](https://github.com/TakWolf/fusion-pixel-font/releases/tag/2026.11.10). See the [fonts directory](src/main/resources/assets/crndisplaynext/fonts/) for font files and licence notices.

### Optional fonts

If you have a licence for any of the following fonts, place the `.otf` or `.ttf` files in `<game folder>/crndisplaynext/fonts/` on the client. The mod does not include these fonts.

| Font | File name contains | Use |
| --- | --- | --- |
| ShinGo | `shingo` or `shin-go` | Preferred for Japanese. Supply Medium or Regular alongside Bold |
| Helvetica Neue / Arial | `helvetica` or `arial` | Replaces Liberation Sans for Latin text and the clock |
| Neue Frutiger World | `frutiger` | Replaces Noto Sans for station badges |

Japanese text uses ShinGo → M+ → Noto Sans → system default in order of preference. Only missing characters fall back to another font.

## Upgrading from 0.2.2

- Upgrade CRN first. We recommend 0.10.1-beta for its station blacklist and priority destination fixes.
- The 0.3.0 series reads train and station data through CRN's public snapshot API. The client checks the VIS panel size after Create builds the carriage's render copy, so multi-block panels pick up their full size on first load.
- **Hide technical stops** has been removed. Use CRN's pass-through and technical stop settings.
- Destinations follow the section of each stop and any linked through sections, respecting the station blacklist.
- Helvetica Neue and Neue Frutiger World are no longer bundled. Licensed users can install them as described above.

## Known issues and limitations

- **Doors opening on both sides in CRN 0.10.1.** At stations configured to open both sides, CRN reports only one side, so the VIS can show only that side.
- If a train reverses before a station and the two timetable sections use different service types, the wrong type may appear briefly after departure.
- Very narrow displays may lack room for all columns.
- The VIS settings include on-board statistics and carriage number options. The current version does not yet display those values.

## Future plans

- CR, JRW and other display styles
- Line information displays

## License

This project uses the GNU General Public License version 3 (GPL-3.0-only). See the [full licence](LICENSE). Bundled fonts retain their respective licences.

## Disclaimer

- The JRE styles draw primarily on JR East displays and also take inspiration from other Japanese railway operators.
- This mod makes extensive use of generative AI assistance. If this causes you any discomfort, we sincerely apologize.
