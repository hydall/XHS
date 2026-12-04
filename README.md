# XHS — XrossHomeLauncher

A home screen launcher for Android that brings back the **XrossMediaBar (XMB)**
interface of the PlayStation 3 and PSP.

> [!WARNING]
> The launcher was fully vibecoded. If that bothers you - please don't use it.

## [Download](https://github.com/hydall/XHS/releases/latest)

## Screenshots

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/screenshots/01-ps3-wave.png" width="100%"
           alt="The app column over the PS3 wave, with the PSP clock in the corner">
      <br><sub><b>PS3 wave</b></sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/screenshots/02-psp-wave.png" width="100%"
           alt="The same column over the PSP wave">
      <br><sub><b>PSP wave</b></sub>
    </td>
  </tr>
</table>

<p align="center">
  <img src="docs/screenshots/03-fullscreen-landscape.png" width="100%"
       alt="Landscape, full screen mode: no system bars, only the PSP status line">
  <br><sub><b>Full screen mode</b></sub>
</p>

<p align="center">
  <img src="docs/screenshots/04-search.png" width="45%"
       alt="The search screen listing matching applications as the query is typed">
  <br><sub><b>Search</b></sub>
</p>

## Features

### Interface

- **Faithful XMB recreation** — the whole interface is being carefully recreated based on interacting with the original PS3 XMB.
- **Original XMB sounds and icons** — together with the layout, original sounds and icons are being used.
- **Reverse-engineered PS3 wave** — PS3 background is using [linkev's](https://github.com/linkev) reverse engineered XMB waves, making them look as close as possible to the original.
- **Replicated PSP wave** — PSP waves were being made by replicating [this WE wallpaper](https://steamcommunity.com/sharedfiles/filedetails/?id=3019859948).
- **Wallpaper modes** — you can use PSP or PS3 background, or your own image background, layered with XMB waves.
- **Free coloring** — you can choose PS3 or PSP XMB original color schemes with changing by month and time of the day. Not a fan of them? You can also pick the color by yourself or make XHS use the color of your wallpaper.
- **Configurable** text size, icon size, category and item position offsets.
- **5 app icon styles** — choose from default Android shapes, or use XHS's implementation, making the app icons look like XMB icons.
- **Full screen mode** — hides system bars and shows PSP-styled system information.

### Application Management

- **Three ways to show apps** — one All applications column, category columns, or category columns followed by All applications.
- **Automatic categorization** — on first start the PS3 columns (Photo, Music, Video, Game, Network, Friends) are created as editable categories from Android category flags.
- **Alphabet index bar** — scroll quickly through your apps by the first letter of their name.
- **Search** — press back on the main screen, tap the open All applications icon, or move past it to the right: the keyboard opens and All applications itself is filtered as you type. With app categories only, a dedicated search column can be enabled instead.
- **App categories** — create your own columns with custom names and icons. One page lists
  every application: tap to add or remove (apps outside the category are dimmed), drag
  to reorder. Columns are reordered by dragging too.
- **One column per swipe** — optionally limit a sideways swipe to a single column.
- **Favourite category** — you can choose the column the launcher opens on at boot and returns to
  when pressing Home.

### Input

There are multiple ways to navigate through XHS:
- **Swipe mode** — vertical swipes scroll the column, horizontal swipes change
  categories, tap to open; basically using swipes as D-pad
- **Tap mode** — tap any category or item directly, no cursor; more usual way of navigating through a launcher
- **Physical inputs support** — keyboards, gamepads and TV remotes are supported

## Credits

- PS3 wave engine ported from [linkev/PlayStation-3-XMB](https://github.com/linkev/PlayStation-3-XMB)
- PSP wave ported from [PSP XMB Original Theme Wave Animation](https://steamcommunity.com/sharedfiles/filedetails/?id=3019859948)
- Palette and wave icons from [Material Symbols](https://github.com/google/material-design-icons) (Apache License 2.0)

If you are the author of either, feel free to open an issue if you are uncomfortable with me using it.

## Development

```bash
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Requires Android SDK (compileSdk 35) and JDK 17. Opens in Android Studio as is.
`minSdk 24` (Android 7.0), single dependency: `androidx.core:core-ktx`.

## License

MIT — see [LICENSE](LICENSE) for details.
