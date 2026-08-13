# XMB Launcher

An Android launcher in the style of XrossMediaBar (XMB) — the interface of PlayStation 3 and PSP.

<p align="center"><i>A horizontal bar of categories, a vertical bar of items, and a live wave in the background.</i></p>

## What Is Implemented

### 1:1 XMB Interface

- **The Cross.** The horizontal category bar and the vertical item column intersect at
  the "cross point" (≈24% width, ≈34% height) — exactly like the PS3. The selected
  category sits right at this point, its items grow downward, and scrolled items move
  upward and fade under the category bar.
- **Categories in PS3 order:** Settings · Photo · Music · Video ·
  Games · Apps · Network · Friends. Applications are sorted into columns
  automatically: first by `ApplicationInfo.category` (Android 8+) and
  `FLAG_IS_GAME`, then by package name heuristics.
- **Custom categories.** A second bar mode: Settings → Categories →
  "My categories". By default it has only two columns — Settings and "All
  applications" — and further to the right sit the ones you create yourself. There you
  can name a category, choose an icon from the XMB set, assign applications to it
  (a list of all installed apps with an "In this category" marker),
  move it along the bar (left / right / to start / to end), rearrange
  applications inside it in any order ("Application order" → item →
  up / down / to start / to end), and delete it. Columns are stored in preferences
  as JSON (`data/CustomCategory.kt`). The cursor during reordering follows the item
  itself, not its position in the column, so each step is visible one after another.
- **Icons.** Category and item icons are taken from the original console icon sheet
  (`icons_276.svg`, cut into `res/drawable/orig_*.xml`): user figure,
  toolbox (Settings), camera (Photo), note (Music), film strip
  (Video), gamepad (Games), globe (Network), two silhouettes (Friends), folder, screen,
  speaker, lock, clock, magnifying glass, power button. What's not on the sheet — grid (Apps),
  arrows, sliders, toggles, sparkle — are still drawn as vectors in code
  (`ui/Glyphs.kt`); any key not mapped to an `orig_*` goes there too
  (`Glyphs.ORIGINAL`). Some sheet icons are settings packs with a small wrench circle
  in the corner. This is split three ways: the Settings column items carry the full
  pack icon (`orig_set_*.xml`) — symbol plus wrench in the corner; inside an item
  where the line already shows a value, there's just the wrench circle
  (`orig_wrench.xml`), cut out separately; and the symbols without the circle
  (`orig_display`, `orig_screen`, `orig_sound`, `orig_lock`, `orig_clock`) go as
  regular icons. The search magnifying glass is also cut from its own icon
  separately, without the sliders underneath (`orig_search.xml`). They are drawn not
  as flat fills but as glass (`ui/GlyphCache.kt`): the shape is filled with a vertical
  gradient of the wave colour through which the background shows, with a light bevel
  along the top edge, a faint reflection along the bottom, and underneath it all the
  soft XMB halo — a blurred copy of the icon's own alpha, also in the wave colour.
  It's the halo that keeps the shape readable over wallpaper.
- **Animations.** Nothing "switches" with a jump: icon scale, label brightness,
  column unfolding and folding — all are continuous functions of distance to the cross
  point. The departing category's column folds toward the cross, the arriving one
  unfolds. The sub-menu (Settings → Theme Settings → Wave and Background Colour)
  slides in from the right, and everything left behind darkens and loses its labels:
  on the bar only the current category icon remains, and its column turns into a
  narrow strip of icons to the left of the sub-menu — exactly like the console, where
  words on screen belong only to the open level. A value selection column opens
  immediately on the currently selected value ("Selected"), not on the first line.
  And if nesting is such that the new column no longer fits in width, the entire
  cross smoothly shifts left just enough to give the open column room for its labels —
  as long as there is room, nothing moves at all.
- **Small details.** Spacing around the selected item, long name wrapping to a second
  line (in the open column — word-wrapped to the screen edge; marquee remains for
  what won't fit in two lines), ellipsis instead of a truncated value, and a
  description subtitle under the selected item.
- **Search across all applications.** Prefix match comes before word-start match, then
  plain substring, and lastly the package name (`data/MenuBuilder.kt`). An empty query
  is simply the whole list, so search always opens on something. What was found is a
  regular XMB column: it scrolls, is tapped and long-pressed like any other, "Go" on
  the keyboard opens whatever is on the cross point. The keyboard shifts nothing: the
  column itself stays above it by the window insets. It's not asked for immediately:
  the gesture that leads into search hides the keyboard while it plays, so the request
  waits until the launcher is back in focus and repeats until the keyboard actually
  appears; tapping the search line calls it up manually.
- **Search as a bar column.** With the "Search" category on (it's the default,
  "Settings → Categories"), search is that column and nothing more. It's a category
  like the rest: the bar steps onto it, the icons of the other columns stay where they
  are, and its rows are what the query found — with nothing typed, everything
  installed. The one thing it does differently is what's written beside its icon:
  instead of the name under the icon, the search line stands to the right of it —
  what's being typed with a blinking caret, and "Found: N" under it, exactly as the
  full-screen search draws them. The keyboard follows the bar: it comes up as the bar
  arrives at the column and goes away as it leaves, and what was typed goes with it,
  so the column is always entered on the whole list. "Back" from any other column
  takes the bar to "Search"; "back" from inside it steps off — to the column the bar
  came from, not to the neighbour: the bar remembers it by name and survives an app
  reinstall under open search. The neighbour is taken only when there's nowhere to
  return to, for example when the launcher opened directly on search. Leaving the
  launcher hands the keyboard back and clears the query; coming home to a bar still
  standing in that column asks for the keyboard again.
- **Full-screen search.** With the "Search" category turned off there's nowhere to
  send the bar, so search takes the screen instead — this is what "back" opens when
  there's nowhere left to exit: sub-menus closed, the bar is all that's on screen.
  What you type appears in place of the category bar, and beneath it is the same
  column of everything that matches. "Back", swipe left, "home", or a tap to the left
  of the column close it and hand the menu back on the column it was left on.
- **Favourite category.** "Settings → Categories → Favourite category" — the column
  the launcher opens on when the phone boots, and the one the bar returns to when
  "home" is asked of the launcher that's already on screen (all columns fold on the
  first press, and on the second the bar travels to the favourite — you can see where
  it went). It's chosen from the bar as it is, with its own columns and "Search" —
  and "Search" remains itself even as a favourite: the launcher opens on it with the
  keyboard already asked for. From phone boot there is nowhere to return from it, and
  stepping off takes the bar to the neighbouring column; from "home" — to the column the bar was on.
  "No favourite" leaves everything as it was. "Home from an app" differs from "home
  already in the launcher" not by window focus but by whether the launcher left the
  screen (`onStop`): during the transition the system pauses it, and everything
  measured at that moment describes the animation, not where the person came from.
- **Settings in a single column.** The "Settings" column holds everything related to
  the launcher itself, plus two doors to the system. At the top — "Theme Settings"
  (background and everything related to it), "Interface Settings" (control mode,
  category labels, alphabet index, clock, full screen, orientation, text size and icon
  size, app icon style, category and item positions), "Categories" (bar mode,
  favourite category, search category, and custom columns), menu sounds, and reset to
  defaults (it asks for confirmation — there's nothing to cancel it with). Below —
  "Default home app" and system settings: the launcher no longer lists separate system
  sub-menus (display, sound, network, Bluetooth, storage, date, language) — a single
  door leads to them. Closing the column is "About XHS" — it doesn't open a sub-menu
  but takes over the entire screen, see "Information Screen". A setting that currently
  has nothing to configure doesn't appear in the menu at all: colour — while the wave
  is drawn (over wallpaper it is itself the colour), "Day / Night" — only where a
  custom gradient is drawn (PS3 background and PSP background), speed, intensity, and
  sparkles — while the wave is drawn, dimming, blur, and wallpaper picker — while
  wallpaper is in the background. Clock — a single item with four states: off,
  original PS3, modern, PSP (the old pair of settings is read from their own keys, so
  an update doesn't reset anything).
- **Extra details.** Spacing around the selected item, marquee for long names, a
  description subtitle under the selected item, clock and date in the top-right
  corner (tapping them opens the Clock app — the one responsible for alarms; in the
  PSP style it is the handheld's status line, "day/month hour" with the three-bar
  battery at the end of it, shown only where there is a battery to report),
  zoom animation when launching an app (`ActivityOptions.makeScaleUpAnimation`),
  synthesized menu sounds (move / enter / back) — without a single audio file, pure
  PCM in `audio/XmbSound.kt`.

### Information Screen

"Settings → About XHS" opens not a sub-menu but a full-screen page
(`ui/XmbInfoScreen.kt`) — just as the console shows system information.
There's nothing to select on it, so the cross is not behind it at all: the bar,
columns, clock, and alphabet index don't darken but leave — everything the cross
draws is pulled into a single layer that fades and shifts back slightly as the page
unfolds, and when the page is fully open, the cross is not drawn at all (and receives
no hits either — they are collected during drawing).

The background behind the window is blurred in the process. There's no way to blur it
from inside the window: both the wave and the wallpaper lie below everything the
launcher draws, so the page asks the window (`FLAG_BLUR_BEHIND`, Android 12+) — the
same system blur used by the wallpaper setting, only requested on top of it and under
any background, including the wave. It's not asked for frame-by-frame but in eight
steps: each is a window attribute that must be communicated to the window manager. The
window responds whether it accepted the blur; where it didn't (Android before 12, or
blurs are disabled on the device), the page darkens the background more — rather than
silently showing the unblurred wave.

The page itself is the console frame: two lines across the entire screen, above the
upper one — the icon and name of the item the page was opened from, below the lower
one — the exit hint "○ Back", between them — "label — value" rows. The lines grow
from the middle to the edges as the page opens, the rows arrive one after another
with a slight offset. The row columns are measured by the widest label and the widest
value and centred as a single block, so a translation twice as long as the original
still meets its values in the middle. A page that doesn't fit in height is scrollable
by finger or arrows.

Exit — "back" in any form: gesture, button, swipe back across the page, "○" on the
gamepad, or tapping the hint itself. "Home" leaves it the same as leaving a panel,
and the launcher leaving the screen removes it immediately — along with the blur it
held on the window.

It shows the XHS version, the author, and where both backgrounds came from: the PS3 wave —
based on the analysis of [linkev/PlayStation-3-XMB](https://github.com/linkev/PlayStation-3-XMB)
(MIT), the PSP wave — from the [PSP XMB Original Theme Wave
Animation](https://steamcommunity.com/sharedfiles/filedetails/?id=3019859948) shader for
Wallpaper Engine. Neither was traced from a picture, both are someone else's work,
dissected and ported, so the page names them.

### Background — PS3 Wave

The wave is reproduced based on the analysis of the
[linkev/PlayStation-3-XMB](https://github.com/linkev/PlayStation-3-XMB) project (MIT), where
the firmware module `spline.elf` (SPU) was disassembled in Ghidra. From it the shape
of the real pipeline is known: two blocks arrive via DMA — `b300` (16 scalars) and
`b380` (a stream of descriptors), from `b380` a table of 361 entries of four floats
each is assembled, `b300` is mixed into each entry, entries are normalized, and a
kernel of eight iterations walks the table, outputting eight vectors per iteration.
The real contents of `b380` have not yet been dumped from the console by anyone, so
it is synthesized — as in the original project.

Implemented in four passes (`wave/`):

1. **gradient** — fragment shader, two colours at a given angle, plus dithering
   (to avoid banding on 8-bit displays). In "wave over wallpaper" mode this pass is
   skipped entirely — the frame starts with a transparent clear, and the wallpaper
   shows between the ribbons;
2. **wave** — a 100×100 mesh directly in clip space. Each vertex height is taken from
   a small float texture (256×64) that `SplinePipeline` recalculates on the CPU every
   frame: kernel → 28 control points → cubic B-spline along the row. The vertex
   shader adds deformation (FFD), and brightness — a Fresnel term from the normal
   derived from screen-space derivatives. The mesh rows nearly overlap, producing
   that bundle of thin glowing ribbons;
3. **sparkles** — additive point-sprites;
4. **bloom** — what glows (ribbons and sparkles) is drawn again separately from the
   background into a buffer half the frame size, blurred there, and composited on top.

**Bloom.** This is the barely noticeable halo that on the PS3 gives the ribbons and
sparkles glow around them, rather than just making them brighter. It's assembled
right up to the frame: everything drawn off-screen is done in one go, and then the
frame goes from clear to output in a single pass — as the tile GPU wants. Only light
goes into the buffer — no background at all — and the ribbons are added with their
own alpha as weight, because that's where their brightness lives. Then two passes of
separable Gaussian, narrow and wide: one alone gives either a halo with an edge or a
haze without a core, the pair together gives the desired falloff. A third is added
back (`SplineSettings.BLOOM_*`), and alpha is written alongside colour — over
wallpaper the glow must make the frame exactly as less transparent as the sparkles
beneath it do. Half resolution and eight bits per channel is enough: what goes in is
light already faded nearly to zero, and a third of it comes back out. The PSP
background has no ribbons, and there the same pass only makes the sparkles glow.

The pipeline port is verified against the original JavaScript: over 200 frames the
maximum discrepancy across all 16384 texels is 6e-8, i.e. only float rounding.

**Colour switching.** Settings → Theme Settings → Wave and Background Colour. These are the
12 real PS3 gradients — each with its own two colours and angle, in day and night
variants — plus "Original (by month)" mode where, like the console, the colour changes
every month. "Day / Night" is the choice of gradient half, so the toggle only appears
in the menu where a gradient is drawn — in the original PS3 background. The colour
itself is offered wherever the wave is drawn: over wallpaper there is no gradient, and
the colour there is the colour of the ribbons themselves (see below).

**Material You (wallpaper colour).** Second to last in the colour list — the very
colour Android itself took from your wallpaper and uses to colour the rest of the
system. On Android 12 and newer it's read from the platform palette
(`android.R.color.system_accent1_500` — this is the wallpaper colour before the
palette lightens or darkens it for its surfaces), on 8.1–11 the palette doesn't exist
yet but the wallpaper itself reports its primary colour
(`WallpaperManager.getWallpaperColors`); below 8.1 the system has nowhere to take a
colour from, and the item doesn't appear in the menu at all
(`theme/MaterialYou.kt`). The rest is the same as "custom colour": from a single
colour a gradient like the PS3 presets is derived, and from that the wave ribbon, icon
glass, and selection halo are computed. Luminance is raised to 0.9 — the XMB gradient
is mixed from colour at full strength, but the palette tone starts from the middle
and the wave from it would come out muddy; saturation is untouched, so grey wallpapers
stay grey. There's nothing to configure inside: the colour is chosen by changing the
wallpaper, and it's picked up immediately — the launcher listens to
`WallpaperManager.OnColorsChangedListener` while it's on screen, and re-reads the
colour every time it returns.

**Custom colour (RGB).** Last item in the colour list — a custom gradient mixed from a
single colour. Inside, three sliders, red, green and blue, 0–255 each; the circle by
the line shows its channel, and the top line — the colour itself and its `#RRGGBB`.
It doesn't become a flat fill: from the chosen colour a gradient like the PS3 presets
is derived — by day, from a darker version of it to itself, by night, the same tone
taken nearly to black, with angles taken from the August blue. The wave tone, icon
glass, selection halo, and the circle in the menu are computed from these four colours
exactly as for a finished gradient (`theme/XmbTheme.kt`). The slider both selects and
mixes the colour: the wave changes under your finger, so there's nothing to confirm,
and the circle re-reads the colour every frame (`XmbItem.swatchOf`) — fixed at menu
build time it would lag behind what's already visible in the background. The colour
itself is stored separately from the theme choice, so you can leave for a preset and
come back without losing anything.

The gradient values are taken from the analysis of `.dds` files from the PS3 done by
the [linkev/PlayStation-3-XMB](https://github.com/linkev/PlayStation-3-XMB) project (MIT).

### Background — PSP Wave

The second "native" background: Settings → Theme Settings → "PSP wave". This is the
original PSP theme, ported from a fragment shader from the
[PSP XMB Original Theme Wave Animation](https://steamcommunity.com/sharedfiles/filedetails/?id=3019859948)
scene for Wallpaper Engine (`shaders/effects/rainbow_spline.frag` inside `scene.pkg`).

It's drawn by the same `GLSurfaceView` and the same means as the PS3 wave —
GLSL ES 3.00, constants extracted into a settings object (`wave/PspSettings.kt`) and
sent to the shader as uniforms once at link time. What changes is not the surface but
which pass runs over it (`WaveRenderer.psp`) — the EGL configuration can't be changed
after `setRenderer`, nor does it need to be.

The difference from the PS3 is where the shape lives. On the console the wave is
geometry: a 100×100 mesh, vertex heights from a texture that the CPU recomputes every
frame. The PSP has no geometry at all (`wave/PspShaders.kt`): one full-screen pass,
and each pixel simply asks how deep it lies under each of the two bands. Above the
crest the pixel doesn't belong to the band; the ribbon the eye sees is the bright
edge right at the surface (`EDGE_GLOW`, falls off over 40 pixels), and the spread
across the bottom of the screen is the second glow (`DEPTH_GLOW`), which conversely
builds up with depth over 400 pixels. Both depths in the shader are recomputed
proportionally to screen height, otherwise the edge would be a different thickness
at another resolution.

The crests are sine waves per band: roughly one period per ten width units, a short
ripple is layered on top, and both bands slowly "breathe" with different periods
(10 and 13 seconds). The second band has its own clock that is pulled back and forth
(`WAVE_WOBBLE`) — so the crests sometimes diverge and sometimes converge, rather
than running strictly parallel. The bands sit at two-thirds of the height from the
top. The crest edge is a hard boundary, and one sample per pixel isn't enough for it,
so the pass is computed 2×2, as in the original scene; EGL multisampling doesn't help
here, because the edges are drawn by the shader itself, not the rasterizer.

Band height on the console is a tenth of the screen width. On a phone placed
vertically this would flatten them to lines, so the width is taken no smaller than
what 16:9 gives (`REFERENCE_ASPECT`) — the shape stays exactly the one the scene was
tuned for.

**Colour.** The same colour list as the PS3, and the same "day / night" pair — this
background has its own gradient, so the toggle is offered in the menu. But the
gradient here is different: not a ramp along an angle, but the product of two axes —
colour reaches full depth in one corner and washes out along the two far edges. The
angle is taken from the same theme value: it's the angle at which the PS3 linear ramp
starts, so the initial theme colour lies in the same place on screen in both
backgrounds.

The two bands are coloured with subdued versions of the light half of the gradient —
on the console its blue goes as the background as `0, 0.66, 1`, and the bands as
`0, 0.24, 0.38` and `0, 0.19, 0.31`, hence the fractions 0.36 and 0.30
(`XmbTheme.pspSheetColor`). This is computed from `waveColor`, not from one end of
the gradient: at night the light half is the start, by day it's the end, and a band
mixed from the dark one simply wouldn't be visible. The shader draws a seventh of
the colour and adds glow in the same tone, normalized by the strongest channel — so
a dim band glows in its own tone instead of washing out to white.

Speed, intensity, and sparkles work like the PS3: speed rotates the same clocks,
intensity multiplies the band contribution, sparkles — the same additive point-sprite
pass and the same bloom around them. There's no dimming or blur here — there is never
wallpaper under this background.

### Background — Android Wallpaper

The second background mode: Settings → Theme Settings → "Android wallpaper". The wave
is neither computed nor drawn at all (`GLSurfaceView` is removed from the layout),
and the window becomes transparent and asks the system to show the wallpaper under it —
the `FLAG_SHOW_WALLPAPER` flag. The system draws it, so live wallpapers stay live,
parallax works like in any other launcher, and no permissions are needed.

One flag alone isn't enough, and both missing conditions are set up in advance, not
at the moment the mode switches:

- the theme declares `android:windowShowWallpaper` — an activity whose theme never
  mentions wallpaper is considered opaque, wallpaper is not composited under it at
  all, and a flag set later changes nothing: it stays black;
- the window format is declared `TRANSLUCENT` once in `onCreate`, before the window
  reaches the window manager. That's when it's decided whether the frame is cleared
  before drawing, and a window that became transparent later draws on top of whatever
  the buffer held from the previous owner — where the launcher draws nothing, garbage
  is visible.

In wave mode the window is opaque not because of the format but because of the black
window background under the wave.

**Anti-aliasing.** The ribbons are geometry, not a picture of geometry: the mesh rows
overlap until each row of cells becomes a strip a pixel or two tall, and the edges of
these strips are what the eye reads as a ribbon. With one sample per pixel the edges
are stair-stepped, and the shader can't fix it — the rasterizer has already decided
the pixel is either inside or outside. So the EGL configuration is requested with
multisampling: first four samples, then two, then none
(`WaveView.MultisampleConfigChooser`). Nobody waits for a configuration that doesn't
exist — the last step exactly repeats what was there before. On tile GPUs the
multisample resolves in tile memory, so four samples cost much less than it sounds.

Two settings lie on top of the wallpaper, appearing in "Theme Settings" as soon as
the wallpaper becomes part of the background:

- **Dimming** (0–90%) — a black veil over the wallpaper so menu labels can be read over
  a bright photo. The launcher doesn't draw it; it asks the window manager
  (`FLAG_DIM_BEHIND` + `dimAmount`), and the window manager places it **behind the
  window** — between the wallpaper and everything the launcher draws, the wave surface
  included.

  The difference is visible during the "home" animation. The system brings the window
  back with transparency and slightly offset from the screen it settles into, while
  the wallpaper under it belongs to the system and doesn't move. Everything drawn
  inside the window moves with it: a drawn veil during the animation doesn't reach
  the edges of the screen, and uncovered wallpaper is visible at the edges. The window
  can't reach past its own edges — that's why the veil is placed where the window
  isn't.
- **Blur** (0–100%) — on Android 12 and newer the system blurs using the same mechanism
  as the notification shade (`FLAG_BLUR_BEHIND` + `blurBehindRadius`); live wallpapers
  under the blur keep moving. Where this isn't available — on older versions or when
  the device has disabled cross-window blurs — `WallpaperView` takes a snapshot of the
  wallpaper and blurs it itself: three passes of a box filter over a downscaled buffer
  (each pass writes the result transposed, so one procedure blurs both axes). The
  stronger the blur, the smaller the buffer — stretched back to the screen, it provides
  half the blur all by itself.

  A snapshot can't always be taken. Live wallpapers can't be captured — they are drawn
  by another process, and there is simply no frame that could be read. And to hand over
  a static wallpaper picture, the system asks for an image permission:
  `READ_MEDIA_IMAGES` on Android 13 and newer, `READ_EXTERNAL_STORAGE` before it.
  The launcher asks for it itself — but only when blur is on and there's nothing else
  to blur with: if the system can blur behind the window, no permission is needed at
  all and the question won't come up. Refusing breaks nothing: the blur simply isn't
  applied, and the slider reads — "not available for this wallpaper", instead of a
  percentage that does nothing. Cross-window blur can be turned on and off on the fly
  by the device (power saving mode is enough), so the launcher subscribes to
  `addCrossWindowBlurEnabledListener` and switches between the two methods in
  realtime.

Beside these is "Choose wallpaper", which opens the system wallpaper picker
(`ACTION_SET_WALLPAPER`). The wave settings — speed, intensity, and sparkles — are
removed from the menu in wallpaper mode, as are colour and "Day / Night": there's
nothing to configure at that point.

### Background — Wave Over Wallpaper

The third mode: Settings → Theme Settings → "Wave over wallpaper". The wave is drawn
as usual but without its gradient, and the system wallpaper is visible between its
ribbons. This works naturally from how the system stacks layers: the `GLSurfaceView`
surface is a descendant of the window and lies below it, and the wallpaper lies below
the window entirely, so the order is wallpaper → wave → menu. The wave only needs its
own alpha channel:

- the EGL configuration is requested with alpha (`WaveView.MultisampleConfigChooser`)
  and the surface is declared transparent. The configuration can't be changed after
  `setRenderer`, so it's the same for both modes: in the standalone wave mode the
  frame is cleared with opaque black and there's no difference;
- the frame is cleared to zero, and the gradient pass is not drawn at all;
- the alpha channel is blended separately from the colour (`glBlendFuncSeparate`). A
  plain `glBlendFunc` would use the source alpha as a factor for the alpha itself too,
  i.e. would square it: the frame would stay more transparent than what was drawn into
  it, and whatever lies behind the launcher would show through the wave ribbons;
- sparkles are added to the frame (`GL_ONE, GL_ONE`), so they write the same alpha as
  colour. With one instead of it each sparkle would punch an opaque disc into the
  frame.

**Ribbon colour.** On the console the wave is nearly white: the colour is carried by
the gradient under it, and the ribbons get only a hint of it (`0.8 + 0.2 * colour`).
Over wallpaper there is no gradient, and with the same hint the wave would be white
under any theme — so here the ribbons and sparkles are coloured with a second tone
that takes the colour almost fully (`0.15 + 0.85 * colour`) and is computed from the
theme separately (`XmbTheme.waveColor`): the saturation that the selection halo drops
stays, and luminance is raised to 0.8 so the ribbon reads as light, not as a dark
smear. It's changed in the same place as always — "Wave and Background Colour"; the
item is offered wherever the wave is drawn. "Day / Night" doesn't exist in this mode
because there's no gradient that has day and night — and the colour here is taken as
chosen, not as the clock would have made it (`Prefs.night()`).

Both lightenings are computed by `XmbTheme.ribbonColor(night, overWallpaper)` — the
shader receives them ready. The same call also gives the colour to the icon glass
(`XmbView.setGlassTint`), so the icons are always made from the tone the wave shows
right now: over its own gradient — nearly white, over wallpaper — the theme colour.
The colour is baked into bitmaps, so changing the theme or background rebuilds the
icon cache. This doesn't touch application icons — they have their own picture —
except for the glass style, which is made from the same tone (see below).

**Glass application icons.** Settings → Interface Settings → Application Icon Style →
"Glass (Material You)". The fifth style alongside wide, round, square, and rounded:
what's taken from the app is not the picture but the shape, and from it the same
glass is cut as for XMB icons — the same halo, the same wave colour stretch, the
same bevel (`ui/Glass.kt`, shared now by `GlyphCache` and `IconCache`). No backing
plate: the app's silhouette stands on the bar glowing in the wave colour.

The shape comes from the monochrome layer of the adaptive icon — the very one Material
You uses to draw themed icons (`AdaptiveIconDrawable.getMonochrome()`, Android 13+).
For apps that don't provide one, the foreground layer of the adaptive icon is used —
but only if it's actually a silhouette: a solid foreground layer is a backing plate
under another name, and glass from it would just be a glowing circle. So at
rasterization time, the fraction of its own bounding box the shape occupies is
computed (`IconCache.coverage`): a circle fills 79% of the box, a rounded square —
nearly all of it, while a letter, a bird, or a "play" triangle — noticeably less.
Above 72% — the icon is drawn in the previous rounded style, in its own colours.
The column may end up mixed because of this, but no app turns into an unrecognizable
blot.

The shape is also stretched to the field size by its bounding box: the monochrome
layer is drawn inside the safe zone of the adaptive icon and would otherwise stand
noticeably smaller than XMB icons in the same column. The glass colour enters the
cache key (`IconCache.renderKey`) rather than invalidating it: when the wave changes
colour — for example, along with the wallpaper in a Material You theme — each icon
is re-rendered in the new tone, and until then it draws in the old one, without
flicker.

Dimming in this mode is the same as without the wave: the window manager's veil
behind the window. It lies below the wave surface, i.e. exactly where it's needed —
on the wallpaper, under the ribbons. Nothing needs to be drawn for it.

Blur — for the same reason and by the same method: the wave draws it. System blur
(`FLAG_BLUR_BEHIND`) is not requested here at all — it blurs everything behind the
window, and the wave is behind the window; a snapshot drawn inside the window would
simply cover the wave. So the snapshot is made in the same place as always
(`WallpaperView` — the same box filter over a downscaled buffer), but not drawn;
instead it's handed to the wave: `WaveView.setWallpaperBackdrop` puts it into a
texture, and instead of a transparent clear the frame starts with a full-screen quad
with this texture, with dimming already multiplied in. The ribbons and sparkles are
laid on top — only the wallpaper ends up blurred. The GL thread loads the texture:
the main thread only leaves a bitmap for it, and it does the same again after context
loss. The snapshot isn't always obtainable — live wallpapers can't be captured, and
static ones need the image permission, which the launcher asks for when blur is
enabled. In that case the frame stays transparent, and the ordinary unblurred system
wallpaper is visible under the ribbons; the slider in this case reads that blur is
unavailable.

### Controls

There are two modes: **Swipes** (console-like, default) and **Taps**.
Switched in Settings → Interface Settings → Control Mode.

**Swipes**

| Gesture | Action |
|---|---|
| Swipe up / down | Scrolls items in the current category (with inertia — a fast flick scrolls several items) |
| Swipe left / right | Changes category; inside a sub-menu, swipe right goes back, swipe left opens the nested sub-menu |
| Tap anywhere on screen | Launches whatever is at the cross point (or opens a sub-menu) |
| Tap the clock | Opens the Clock application |
| Long press | Open · App Info · Uninstall |

The gesture axis locks after the first movement past the `scaledTouchSlop` threshold,
so diagonal swipes don't "jerk" the interface.

**Taps**

| Gesture | Action |
|---|---|
| Tap a category icon | Selects the category (and collapses open sub-menus) |
| Tap an item | Immediately launches the app or opens a sub-menu — no need to aim at the cross point; the column doesn't move |
| Tap left of an open sub-menu | Goes back one level |
| Tap the clock | Opens the Clock application |
| Long press on an item | Open · App Info · Uninstall for the item your finger is on |
| Swipes | Work as usual — convenient for scrolling a long column |

Since any element can be tapped, there's no need to highlight one: in this mode the
icon enlargement under the cursor and the white halo around it disappear, all icons
are the same size, and labels get a plain drop shadow instead of a pulsing glow to be
readable over the wave (the shadow fades with the text, so lines disappearing under
the bar don't leave a dark trail). Tapping doesn't move the column: only the line
that opens a sub-menu is pulled to the cross point — it needs to grow from its parent.
Everything else opens where it stands, and the launch zoom grows from the icon that
was touched; the column is scrolled by swipes.

In both modes "back" — gesture or button — closes whatever is open: information
screen, panel, slider, sub-menu, search. In the search column it steps the bar off it;
when there's nothing left to close, "back" asks for search across all applications —
the bar travels to the "Search" column, or search takes the screen where there is no
such column. You can't exit the launcher with this gesture, it has no way out.

Additionally, D-pad / keyboard / gamepad (arrows, Enter/A, Back/B) are supported —
convenient for emulators and Android TV, in both modes. "B" on the gamepad only goes
back and doesn't ask for search.

## Build

```bash
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Requires Android SDK (compileSdk 35) and JDK 17. The project opens in Android Studio
as is. `minSdk 24`, single dependency — `androidx.core:core-ktx`.

After installation you need to set the launcher as default once:
press Home → choose **XMB**, or Settings → Default home app.

### Signing and Updates

A new build installs over the installed one only if it's signed with the same key and
its `versionCode` is not lower. Previously neither matched: Android's debug key
generates its own on every machine and every GitHub Actions runner, and `versionCode`
stayed at one. So the launcher had to be deleted every time.

Now every build — release and debug, local and CI — is signed with one and the same
key. The key itself is not in the repository; it is supplied from the outside, in
descending priority: environment variables `XMB_KEYSTORE_FILE`,
`XMB_KEYSTORE_PASSWORD`, `XMB_KEY_ALIAS`, `XMB_KEY_PASSWORD`, then
`signing/keystore.properties` (not committed):

```properties
# signing/keystore.properties
storeFile=/path/to/your.jks
storePassword=…
keyAlias=…
keyPassword=…
```

With no key configured a debug build still works — it falls back to Android's own
debug key — while a release build stops at packaging with a message listing the four
names to set. That way an unsigned APK never quietly reaches a release.

In GitHub Actions the key comes from the secrets `KEYSTORE_BASE64` (the key file,
`base64 -w0 xmb.jks`), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. The release
workflow decodes them into a keystore, checks with `keytool` that the alias is
readable, and after the build runs `apksigner verify` on the APK.

`versionCode` is a fixed base plus the commit count, so every next build is newer
than the previous one (in CI the full history is fetched for this — `fetch-depth: 0`).
The base is 111 — the `versionCode` the last build of the old history reached before
it was squashed into a single commit. Without it the count would have restarted at
one and updates would no longer install.

**You will still have to delete once** — if an old debug build is currently
installed. It's signed with a random key, and Android won't let anything update it.
After that, you won't have to again.

### Workflows

Two workflows, both under `.github/workflows`:

- `ci.yml` — the gate for pull requests into `master`: lint, unit tests and a debug
  build. Needs no secrets, since the debug build signs itself.
- `release.yml` — a manual build (`workflow_dispatch`) that signs the APK with the
  secrets above and publishes it to GitHub Releases. The tag defaults to
  `v<version>`, the description to the commit log since the previous tag; both can
  be typed into the run form instead.

## Structure

```
app/src/main/java/com/xhl/xmb/
├── LauncherActivity.kt        entry point, window, app launching, install/uninstall listener
├── model/XmbModel.kt          categories, items, actions (sub-menu / launch / command)
├── data/
│   ├── AppRepository.kt       reading installed apps and sorting into categories
│   ├── CustomCategory.kt      user-built column and its JSON storage
│   ├── MenuBuilder.kt         menu tree, including Settings and theme palette
│   └── Prefs.kt               settings
├── theme/
│   ├── XmbTheme.kt            palette, colour derivation from base, monthly colours
│   └── MaterialYou.kt         wallpaper colour from Android palette (Material You)
├── ui/
│   ├── XmbView.kt             the cross itself: layout, animations, gestures, hit testing
│   ├── XmbInfoScreen.kt       full-screen page: frame, rows, background blur
│   ├── Glyphs.kt              vector XMB icons
│   ├── Glass.kt               XMB glass: halo, wave colour gradient, bevels
│   ├── GlyphCache.kt          rasterizing XMB icons as glass
│   └── IconCache.kt           app icons (background loading, LRU, glass style)
├── wave/                      background: GLSurfaceView, spline pipeline and shaders
├── wallpaper/WallpaperView.kt Android wallpaper as background: blur (snapshot) and dimming
└── audio/XmbSound.kt          menu sound synthesis
```

## Credits

- PS3 wave engine ported from [linkev/PlayStation-3-XMB](https://github.com/linkev/PlayStation-3-XMB) (MIT)
- PSP wave shader ported from [PSP XMB Original Theme Wave Animation](https://steamcommunity.com/sharedfiles/filedetails/?id=3019859948)
