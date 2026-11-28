package com.xhl.xmb

import android.Manifest
import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserHandle
import android.provider.AlarmClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.xhl.xmb.audio.XmbSound
import com.xhl.xmb.data.AppRepository
import com.xhl.xmb.data.MenuBuilder
import com.xhl.xmb.data.Prefs
import com.xhl.xmb.model.XmbAction
import com.xhl.xmb.model.XmbCategory
import com.xhl.xmb.model.XmbItem
import com.xhl.xmb.theme.MaterialYou
import com.xhl.xmb.ui.Glyphs
import com.xhl.xmb.ui.XmbView
import com.xhl.xmb.wallpaper.WallpaperView
import com.xhl.xmb.wave.WaveView
import java.util.concurrent.Executors
import java.util.function.Consumer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class LauncherActivity : Activity(), XmbView.Callbacks, MenuBuilder.Host {

    private lateinit var prefs: Prefs
    private lateinit var repository: AppRepository
    private lateinit var menu: MenuBuilder
    private lateinit var wave: WaveView
    private lateinit var wallpaper: WallpaperView
    private lateinit var xmb: XmbView
    /**
     * Invisible field that owns the keyboard while the search is open. The
     * search itself is drawn by [XmbView]; this only exists because the letters
     * have to arrive from an input method, and one needs something to type in.
     */
    private lateinit var searchInput: EditText
    private val sound = XmbSound(this)

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private var menuLoaded = false

    /** Background mode, dimming and blur rolled into one, to spot a real change. */
    private var backgroundState = -1

    /**
     * How far the information page has asked for the background to be blurred,
     * 0 to 100, over and above whatever the wallpaper settings ask for. It is a
     * request about the window, so it is kept here and put to the window by
     * [applyOverlayBlur].
     */
    private var overlayBlur = 0

    /** What the wallpaper settings alone ask the window to blur, 0 to 100. */
    private var windowBlurWanted = 0

    /** True between [onResume] and [onPause], so the wave is only run then. */
    private var resumed = false

    /**
     * When the launcher last went out of sight, or 0 while it has not been
     * away since it was last on screen. This is what tells a Home that brings
     * the launcher back from an application from one asked for while it was
     * already the thing on screen.
     */
    private var awaySince = 0L

    /** The search is open and still waiting for its keyboard. */
    private var keyboardWanted = false
    private var keyboardTries = 0

    /** Asked once a launch, so a refused wallpaper is not asked about again. */
    private var wallpaperPermissionAsked = false

    /**
     * Whether a blurred copy of the wallpaper can be made at all. Taken to be
     * true until one is asked for and comes back empty: a live wallpaper has no
     * still image, and from Android 14 on the system does not hand the picture
     * to applications however they ask. It is what decides, for the console's
     * wave over the wallpaper, between the copy drawn under the ribbons and the
     * platform's own blur behind the window — see [applyBackground].
     */
    private var wallpaperSnapshotWorks = true

    /**
     * Told when the platform turns its window blurs on or off — battery saver
     * is enough to do it — so the launcher moves between blurring behind the
     * window and blurring a snapshot itself instead of being left with neither.
     */
    private val blurEnabledListener = Consumer<Boolean> {
        backgroundState = -1
        applyBackground()
    }

    /**
     * The wallpaper saying its colours have changed — a new picture, or a live
     * wallpaper that has moved on. The Material You gradient is built out of
     * that colour, so the cross is re-tinted where it stands instead of waiting
     * for the launcher to be left and come back.
     */
    private val wallpaperColorsListener =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            WallpaperManager.OnColorsChangedListener { _, which ->
                if (which and WallpaperManager.FLAG_SYSTEM != 0) {
                    MaterialYou.invalidate()
                    applyTheme()
                }
            }
        } else {
            null
        }

    /** An application list read again is waiting to be asked for. */
    private var reloadPending = false

    private val reload = Runnable {
        reloadPending = false
        loadMenu(false)
    }

    private val clockTick = object : Runnable {
        override fun run() {
            xmb.invalidate()
            main.postDelayed(this, 20_000L)
        }
    }

    /**
     * The system telling the launcher that the installed applications changed.
     *
     * This is the launcher's own way of hearing it rather than the package
     * broadcasts: it covers every profile at once — a work profile installs
     * through the same list — and it also reports the changes that are not an
     * install at all, an application going away with its SD card or being
     * suspended among them.
     *
     * Whatever it says, the package it names is marked as changed before the
     * list is read again, so the artwork of that package is rasterised from
     * what it is now instead of being served from what it was.
     */
    private val appsCallback = object : LauncherApps.Callback() {
        override fun onPackageAdded(packageName: String, user: UserHandle) =
            packagesChanged(packageName)

        override fun onPackageRemoved(packageName: String, user: UserHandle) =
            packagesChanged(packageName)

        override fun onPackageChanged(packageName: String, user: UserHandle) =
            packagesChanged(packageName)

        override fun onPackagesAvailable(
            packageNames: Array<out String>,
            user: UserHandle,
            replacing: Boolean
        ) = packagesChanged(*packageNames)

        override fun onPackagesUnavailable(
            packageNames: Array<out String>,
            user: UserHandle,
            replacing: Boolean
        ) = packagesChanged(*packageNames)

        override fun onPackagesSuspended(packageNames: Array<out String>, user: UserHandle) =
            packagesChanged(*packageNames)

        override fun onPackagesUnsuspended(packageNames: Array<out String>, user: UserHandle) =
            packagesChanged(*packageNames)
    }

    /** True while [appsCallback] is the one listening, so nothing listens twice. */
    private var appsCallbackRegistered = false

    /**
     * What hears about installs where [appsCallback] could not be registered.
     * It only ever sees the current user, which is why it is the second choice.
     */
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val packageName = intent?.data?.schemeSpecificPart
            if (packageName.isNullOrEmpty()) {
                repository.invalidateAll()
                scheduleReload()
            } else {
                packagesChanged(packageName)
            }
        }
    }

    // --------------------------------------------------------------- set up

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefs = Prefs(this)
        repository = AppRepository(this)
        menu = MenuBuilder(this, prefs, this)
        sound.enabled = prefs.sounds

        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        // The window is asked for its alpha channel once and for good, before
        // it is ever handed to the window manager. Whether the frame is wiped
        // before it is drawn into is settled the moment the window is attached
        // and from this very format: a window that only turns see-through
        // later on keeps drawing over whatever the buffer it was handed
        // happens to still hold, which is the last thing anything drew into
        // it. Wherever the launcher then draws nothing, that rubbish shows.
        window.setFormat(PixelFormat.TRANSLUCENT)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attributes = window.attributes
            attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = attributes
        }

        val root = FrameLayout(this)
        wave = WaveView(this)
        wallpaper = WallpaperView(this)
        xmb = XmbView(this)
        root.addView(
            wave,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(
            wallpaper,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(
            xmb,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        searchInput = buildSearchInput()
        root.addView(searchInput, FrameLayout.LayoutParams(1, 1))
        setContentView(root)

        xmb.callbacks = this
        xmb.showClock = prefs.clockMode != Prefs.CLOCK_OFF
        // Blurring under the wave is the wave's own business: the snapshot is
        // made where it always was and handed down to it.
        wallpaper.snapshotListener = { bitmap -> wave.setWallpaperBackdrop(bitmap) }
        wallpaper.snapshotAvailabilityListener = { works -> onWallpaperSnapshot(works) }

        ViewCompat.setOnApplyWindowInsetsListener(root) { _: View, insets: WindowInsetsCompat ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            // The keyboard is only ever up during a search; the column is kept
            // above it instead of being drawn behind it.
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            xmb.setInsets(bars.top.toFloat(), bars.right.toFloat(), ime.bottom.toFloat())
            applyTopEdge(insets)
            insets
        }

        applyTheme()
        applyDisplayPrefs()
        watchInstalledApps()
        loadMenu(true)

        io.execute {
            sound.prepare()
        }
    }

    /**
     * Tells the cross what the top edge is made of, the bars apart from the
     * cutout, so that whatever holds a single corner of it — the PSP clock —
     * can be pushed down by the notch that is over that corner and by nothing
     * else. Hidden bars report nothing, which is what fullscreen leaves, while
     * a cutout is reported wherever along the edge it happens to sit.
     */
    private fun applyTopEdge(insets: WindowInsetsCompat) {
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()).top.toFloat()
        val cutout = insets.displayCutout
        val top = cutout?.safeInsetTop?.toFloat() ?: 0f
        if (cutout == null || top <= 0f) {
            xmb.setTopEdge(bars, 0f, 0f, 0f)
            return
        }
        var left = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        for (rect in cutout.boundingRects) {
            // Only what hangs from the top edge stands over the top row; the
            // cutouts of the other edges are somebody else's business.
            if (rect.isEmpty || rect.top >= top) continue
            left = min(left, rect.left.toFloat())
            right = max(right, rect.right.toFloat())
        }
        if (left >= right) {
            // There is a cutout up there but the device will not say where it
            // is: the whole edge is treated as taken, as it was before.
            xmb.setTopEdge(bars, top, -Float.MAX_VALUE, Float.MAX_VALUE)
        } else {
            xmb.setTopEdge(bars, top, left, right)
        }
    }

    /**
     * Starts listening for applications being installed, updated and removed,
     * and goes on listening for as long as the launcher exists.
     *
     * It deliberately outlives being on screen. An application is installed or
     * uninstalled while the user is somewhere else — in the store, in the
     * settings — which is precisely the stretch a launcher spends stopped: a
     * listener that only ran between onStart and onStop would miss every change
     * it is there for and hand the user back a bar that is one install behind.
     */
    private fun watchInstalledApps() {
        val launcherApps = getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
        if (launcherApps != null && !appsCallbackRegistered) {
            try {
                launcherApps.registerCallback(appsCallback, main)
                appsCallbackRegistered = true
            } catch (t: Throwable) {
                appsCallbackRegistered = false
            }
        }
        // The broadcasts are only fallen back on where the launcher list would
        // not have us; both at once would read the applications twice a change.
        if (appsCallbackRegistered) return
        val filter = IntentFilter()
        filter.addAction(Intent.ACTION_PACKAGE_ADDED)
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED)
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED)
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED)
        filter.addDataScheme("package")
        try {
            ContextCompat.registerReceiver(
                this, packageReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (t: Throwable) {
            // then the list is only as fresh as the launcher is old
        }
    }

    /** One package the system has just said something about. */
    private fun packagesChanged(vararg packages: String) {
        for (name in packages) repository.invalidate(name)
        scheduleReload()
    }

    /**
     * Reads the applications again, shortly. Shortly, because a single install
     * is several of these — added, then changed — and because the entry of a
     * package that has just landed is worth asking for once it has settled.
     */
    private fun scheduleReload() {
        reloadPending = true
        main.removeCallbacks(reload)
        main.postDelayed(reload, RELOAD_DELAY_MS)
    }

    override fun onStop() {
        super.onStop()
        // Out of sight: whatever the user does next, the Home that brings the
        // launcher back is the one that only folds the columns.
        awaySince = SystemClock.uptimeMillis()
        // Whatever was searched for has been opened (or something else has):
        // the keyboard goes with the launcher and the query is not kept. This is
        // left until the launcher has really gone — a pause is also what the
        // system does to it for the length of the Home animation, and closing
        // there would take the search away the moment it was asked for.
        xmb.suspendSearch()
        // Same for the panel: whatever was on offer there has been dealt with,
        // and coming home to a menu the user left behind would be a surprise.
        xmb.closePanel(false)
        // And the same for the information page, which also hands back the blur
        // it was holding the window at.
        xmb.closeInfo(false)
        xmb.closeReorder(false)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        // Back on screen: from here on Home is being asked for from the
        // launcher. Cleared behind the current message rather than in it,
        // because the Home that brought the launcher back is delivered in the
        // same transaction as this resume, and either one may run first; this
        // way the intent always reads the flag as it was before coming back.
        main.post { awaySince = 0L }
        // The wallpaper — and with it the colour Material You takes from it —
        // may well have been changed while we were away.
        MaterialYou.invalidate()
        applyTheme()
        // Whether the platform is willing to blur can change while we are away
        // (battery saver turns it off), so the background is laid out afresh.
        // This is also what starts the wave back up, if it is the background.
        backgroundState = -1
        applyDisplayPrefs()
        // The wallpaper itself may well have been changed while we were away.
        wallpaper.refresh()
        main.removeCallbacks(clockTick)
        main.post(clockTick)
        // Whether the platform is willing to blur is watched while we are on
        // screen; it answers straight away with the state it is in now.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                windowManager.addCrossWindowBlurEnabledListener(blurEnabledListener)
            } catch (t: Throwable) {
                // then it is only read when the background is laid out
            }
        }
        // Same for the colour of the wallpaper: watched while we are on screen,
        // read again anyway on the way back in.
        val colorsListener = wallpaperColorsListener
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && colorsListener != null) {
            try {
                WallpaperManager.getInstance(this)
                    .addOnColorsChangedListener(colorsListener, main)
            } catch (t: Throwable) {
                // then the colour is only read when the launcher comes back
            }
        }
        // Something was installed or removed while we were away. It is read now
        // rather than a moment from now: the bar is about to be looked at, and
        // it should already be the one the user is coming back to.
        if (reloadPending) {
            main.removeCallbacks(reload)
            reload.run()
        }
        // A bar left standing in the search column is the search, so coming back
        // to it is coming back to the search: the keyboard is asked for again,
        // on the whole list rather than on what was typed before leaving.
        xmb.resumeSearch()
        // A search opened by the Home gesture is still waiting for its keyboard.
        if (keyboardWanted) scheduleKeyboard()
    }

    /**
     * The end of the Home gesture: the launcher is back to being the window
     * the user is talking to. A keyboard asked for before this point was asked
     * for mid-gesture, and the gesture took it away again.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && keyboardWanted) {
            keyboardTries = 0
            scheduleKeyboard()
        }
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        wave.onPause()
        main.removeCallbacks(clockTick)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                windowManager.removeCrossWindowBlurEnabledListener(blurEnabledListener)
            } catch (t: Throwable) {
                // was not registered
            }
        }
        val colorsListener = wallpaperColorsListener
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && colorsListener != null) {
            try {
                WallpaperManager.getInstance(this)
                    .removeOnColorsChangedListener(colorsListener)
            } catch (t: Throwable) {
                // was not registered
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacksAndMessages(null)
        if (appsCallbackRegistered) {
            appsCallbackRegistered = false
            try {
                (getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps)
                    ?.unregisterCallback(appsCallback)
            } catch (t: Throwable) {
                // was not registered
            }
        } else {
            try {
                unregisterReceiver(packageReceiver)
            } catch (t: Throwable) {
                // was not registered
            }
        }
        wallpaper.release()
        sound.release()
        io.shutdownNow()
    }

    /**
     * Home, whether it is the button or the gesture.
     *
     * Coming back from an application it does what it always did: every open
     * column folds back to the bar. Asking for Home while the launcher is
     * already what is on screen, and the bar is already all there is, means
     * something else is wanted — so the bar travels to the favourite column,
     * the same one the launcher starts the phone on.
     *
     * The two are told apart by [awaySince], and not by whether the launcher
     * happens to be resumed and focused at this instant: the system pauses it
     * for the length of the Home animation, and the intent lands in the middle
     * of that, so anything measured now describes the animation rather than
     * where the user came from. Having been out of sight is what an application
     * leaves behind, and that is what is asked about.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val alreadyHome = !cameBackFromAnApp()
        if (xmb.closeSearch()) return
        val folded = xmb.resetToRoot()
        if (!folded && alreadyHome) goToFavorite(animate = true)
    }

    /**
     * Puts the bar on the favourite column. Nothing happens without one: the
     * launcher is then left wherever it was, which is what "no favourite" means.
     */
    private fun goToFavorite(animate: Boolean) {
        val favorite = prefs.favoriteCategory
        if (favorite.isEmpty()) {
            // Only worth doing when the launcher has just started, where there
            // is nowhere it was left and the applications are the better guess.
            if (!animate) xmb.selectCategoryById(Prefs.DEFAULT_FAVORITE)
            return
        }
        xmb.selectCategoryById(favorite, animate)
    }

    /**
     * Whether this Home is the one fetching the launcher back from somewhere
     * else. A stretch out of sight too short to have been an application is
     * not counted: that is the system taking the launcher through a transition,
     * not the user having been away.
     */
    private fun cameBackFromAnApp(): Boolean {
        if (awaySince == 0L) return false
        return SystemClock.uptimeMillis() - awaySince > AWAY_GRACE_MS
    }

    /**
     * Back: a launcher never leaves, so it only closes whatever is open — and
     * once nothing is, there is nowhere left to go back to and the search over
     * everything installed opens instead.
     *
     * Most of the time this is not what runs: the key event is taken apart in
     * [dispatchKeyEvent] before it ever becomes a press. It is here for the ways
     * back arrives without one, the predictive back gesture among them.
     */
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        xmb.backOrSearch()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && xmb.handleKey(event.keyCode)) return true
        if (event.keyCode == KeyEvent.KEYCODE_BACK) return true
        return super.dispatchKeyEvent(event)
    }

    // ------------------------------------------------------------- settings

    private fun applyTheme() {
        val theme = prefs.theme()
        val night = prefs.night()
        wave.applyTheme(theme, night)
        xmb.setAccent(theme.accent(night))
        // The icons are glass in the colour of the wave, and which colour that
        // is depends on what is behind it: over the gradient the ribbons are
        // all but white, over the wallpaper they carry the theme themselves.
        xmb.setGlassTint(
            theme.ribbonColor(night, Prefs.wallpaperBehind(prefs.backgroundMode))
        )
    }

    /**
     * Puts the chosen background behind the cross: the console's wave, the
     * wallpaper Android itself shows, that wallpaper with the wave over it, or
     * the two sheets of the handheld.
     *
     * The wallpaper is not drawn by the launcher. The window is made
     * see-through and asks for the wallpaper behind it, so a live wallpaper
     * keeps living and no permission is needed. What is stacked between the two
     * is the wave's own surface, which the system composites below the window:
     * with an alpha channel of its own it lets the wallpaper through wherever
     * the ribbons are not.
     *
     * Dimming is asked of the window manager, which lays it behind the whole
     * window — under the wave's surface, over the wallpaper — rather than
     * anywhere inside the window. See [applyWindowDim] for why that matters.
     * What the launcher draws itself of the wallpaper, the blurred snapshot,
     * is the one thing that hides that dimming, so it carries its own.
     *
     * Blurring is done by the platform where it can (Android 12 and up), and by
     * a snapshot in the view where it cannot — and under the wave by the wave:
     * everything above that surface would blur the wave with the wallpaper, so
     * the snapshot goes down there instead of into the window.
     */
    private fun applyBackground() {
        val mode = prefs.backgroundMode
        val behindIsWallpaper = Prefs.wallpaperBehind(mode)
        // Both the console's wave and the handheld's sheets are that one surface.
        val drawsWave = mode != Prefs.BACKGROUND_WALLPAPER
        val waveOverWallpaper = behindIsWallpaper && drawsWave

        // Which wave it is changes as much as which background it is: the pass
        // the renderer runs, and how the wallpaper under it can be blurred. It
        // belongs in the state below for that reason — left out of it, choosing
        // the other wave was a setting the launcher only read the next time the
        // background itself was changed.
        val isPsp = drawsWave && prefs.waveType == Prefs.WAVE_TYPE_PSP

        val dim = if (behindIsWallpaper) prefs.wallpaperDim else 0
        val blur = if (behindIsWallpaper) prefs.wallpaperBlur else 0

        val state = (((mode * 2 + (if (isPsp) 1 else 0)) * 101 + blur) * 101 + dim)
        if (state == backgroundState) return
        backgroundState = state

        wave.visibility = if (drawsWave) View.VISIBLE else View.GONE
        wallpaper.visibility = if (behindIsWallpaper) View.VISIBLE else View.GONE
        // A wave nobody can see is a wave nobody has to compute.
        if (drawsWave) { if (resumed) wave.onResume() } else wave.onPause()
        wave.setPspBackground(isPsp)
        wave.setOverWallpaper(waveOverWallpaper, dim / 100f)

        if (behindIsWallpaper) {
            // Nothing of ours goes behind the cross: the window carries no
            // background of its own, and asks for the wallpaper below it.
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        } else {
            // The wave covers the window, and black is what shows until it
            // does. The window keeps its alpha channel either way — it is the
            // background drawn here, not the format, that makes it opaque.
            window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        }

        // The wallpaper the system draws is taken down behind the window; the
        // copy the launcher draws of it, if the blur made one, is taken down
        // where it is drawn, since it covers the first.
        applyWindowDim(dim)
        wallpaper.setDim(if (waveOverWallpaper) 0 else dim)
        // The platform blur takes everything behind the window, and the wave's
        // own surface is one of the things behind it: asked for under the PS3
        // wave it softens the ribbons along with the wallpaper. So under that
        // wave the blur is a copy of the wallpaper drawn by the wave itself,
        // below the ribbons, and the platform is only fallen back on where no
        // such copy can be made — a live wallpaper, or an Android that will not
        // hand the picture over. A softened wave over a blurred wallpaper is
        // nearer what was asked for than a slider that does nothing, which is
        // what the launcher was left with there.
        //
        // The PSP background is two soft sheets and nothing else, so there is
        // nothing in it for the platform blur to spoil, and it is used straight
        // away: it costs nothing, needs no permission, and blurs a live
        // wallpaper as happily as a still one.
        val snapshotUnderWave = waveOverWallpaper && !isPsp &&
            wallpaperSnapshotWorks && !liveWallpaper()
        windowBlurWanted = if (snapshotUnderWave) 0 else blur
        val wanted = windowBlurWanted
        // The information page asks for the same blur over and above this one,
        // whatever the background is, so the two are put to the window together.
        val windowBlur = applyOverlayBlur()
        // The blur the page asked for is the page's, not the wallpaper's: the
        // snapshot is still made where the setting wanted one, so leaving the
        // page hands the wallpaper back exactly as blurred as it was.
        val blurredByWindow = windowBlur && wanted > 0
        wallpaper.setBlur(blur, blurredByWindow, drawHere = !waveOverWallpaper)
        // A snapshot is the only blur left, and the wallpaper cannot be read
        // without being allowed to. Asked for here, where the user has just
        // turned the blur on, and not at startup for its own sake.
        if (blur > 0 && !blurredByWindow) ensureWallpaperReadable()
    }

    /**
     * Whether the wallpaper the system is showing can be blurred at all, which
     * decides whether the slider in Settings has anything to say.
     *
     * Two ways lead there: the platform blurs behind the window itself, or the
     * launcher blurs a snapshot of the wallpaper. The first is not offered by
     * every device and never covers the wave over the wallpaper; the second
     * needs a wallpaper that can be read — a still one, and the permission of
     * this Android version to look at it.
     */
    override fun wallpaperBlurWorks(): Boolean {
        if (Prefs.wallpaperBehind(prefs.backgroundMode) && crossWindowBlur()) return true
        return wallpaperSnapshotWorks && !liveWallpaper() && canReadWallpaper()
    }

    /**
     * A copy of the wallpaper was asked for and either came back or did not.
     * Only the answer changing is of any interest, and what it changes is how
     * the wave over the wallpaper is blurred — so the background is laid out
     * again from scratch, and the row that says whether the blur can be had is
     * written again with it.
     */
    private fun onWallpaperSnapshot(works: Boolean) {
        if (works == wallpaperSnapshotWorks) return
        wallpaperSnapshotWorks = works
        backgroundState = -1
        applyBackground()
        xmb.refreshOpenMenus()
    }

    private fun crossWindowBlur(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return try {
            windowManager.isCrossWindowBlurEnabled
        } catch (t: Throwable) {
            false
        }
    }

    /** A live wallpaper draws itself and has no still image to be snapshotted. */
    private fun liveWallpaper(): Boolean = try {
        WallpaperManager.getInstance(this).wallpaperInfo != null
    } catch (t: Throwable) {
        false
    }

    /**
     * The permission the system wants before it hands over the picture the
     * wallpaper was set from: the image permission of the version in use.
     */
    private fun wallpaperPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            @Suppress("DEPRECATION")
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private fun canReadWallpaper(): Boolean = try {
        checkSelfPermission(wallpaperPermission()) == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    /**
     * Asks to be allowed to read the wallpaper, once per launch. A live
     * wallpaper is left alone: there is no still image behind it, so the
     * permission would buy nothing.
     */
    private fun ensureWallpaperReadable() {
        if (wallpaperPermissionAsked || canReadWallpaper() || liveWallpaper()) return
        wallpaperPermissionAsked = true
        try {
            requestPermissions(arrayOf(wallpaperPermission()), REQUEST_WALLPAPER)
        } catch (t: Throwable) {
            // A version that will not be asked keeps its wallpaper to itself.
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_WALLPAPER) return
        if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) return
        // The wallpaper can be read now, so the snapshot that came back empty
        // is asked for again, and the row that said so is written again. What
        // was learned from that empty snapshot is unlearned first: it was the
        // permission that was missing, and it is missing no longer.
        wallpaperSnapshotWorks = true
        backgroundState = -1
        applyBackground()
        wallpaper.refresh()
        xmb.rebuild()
    }

    /**
     * Takes the wallpaper down by [percent], and does it through the window
     * manager rather than by painting anything.
     *
     * A scrim painted by the launcher is part of the window, and the window is
     * not the screen. Home is an animation the system runs on the window: it
     * arrives faded and a little off the screen it is settling into, while the
     * wallpaper below stays exactly where it was — the wallpaper belongs to the
     * system, not to this window. Anything painted inside the window travels
     * with it, so for the length of that animation a painted scrim stops short
     * of the edges and the wallpaper shows around it undimmed. Nothing drawn in
     * a window can reach past its own edges to fix that.
     *
     * What the window manager lays behind the window is not part of the window.
     * It goes between the wallpaper and everything the launcher draws — the
     * wave's own surface included, which is why this works for the wave over
     * the wallpaper as well as for the wallpaper on its own.
     */
    private fun applyWindowDim(percent: Int) {
        val amount = (percent.coerceIn(0, 100) / 100f)
        val attributes = window.attributes
        if (amount > 0f) {
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        attributes.dimAmount = amount
        window.attributes = attributes
    }

    /**
     * Android 12 can blur whatever is behind the window, the wallpaper
     * included, and a live wallpaper keeps moving under it. Returns true when
     * the blur took, so the view knows it has nothing left to do itself.
     */
    private fun applyWindowBlur(percent: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val radius = if (crossWindowBlur()) {
            (percent / 100f * MAX_BLUR_DP * resources.displayMetrics.density).toInt()
        } else {
            0
        }
        val attributes = window.attributes
        if (radius > 0) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        }
        attributes.blurBehindRadius = radius
        window.attributes = attributes
        return radius > 0
    }

    private fun applyDisplayPrefs() {
        // The background comes first only in the menu: which one it is decides
        // what the theme colours mean, so they are worked out again with it.
        applyTheme()
        applyBackground()
        wave.setWaveSpeed(prefs.waveSpeedFactor())
        wave.setWaveIntensity(prefs.waveAmountFactor())
        wave.setParticlesEnabled(prefs.particlesDrawn())
        xmb.showClock = prefs.clockMode != Prefs.CLOCK_OFF
        xmb.clockStyle = prefs.clockMode
        xmb.tapMode = prefs.controlMode == Prefs.CONTROL_TAP
        xmb.singleColumnSwipe =
            prefs.controlMode == Prefs.CONTROL_SWIPE && prefs.singleColumnSwipe
        xmb.allCategoryLabels = prefs.categoryLabels == Prefs.LABELS_ALL
        xmb.indexBar = prefs.indexBar
        xmb.setLayoutPreferences(
            prefs.textSize,
            prefs.iconSize,
            prefs.categoryVerticalOffset,
            prefs.itemHorizontalOffset
        )
        xmb.setAppIconMode(prefs.appIconMode)
        sound.enabled = prefs.sounds

        // Android 8.0, and only that one, throws rather than shrugs when an
        // activity that may show the wallpaper — which this one now may — asks
        // for an orientation. There the launcher turns with the device.
        try {
            requestedOrientation = if (prefs.forceLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        } catch (t: IllegalStateException) {
            // "Only fullscreen opaque activities can request orientation"
        }

        val controller: WindowInsetsControllerCompat =
            WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (prefs.fullscreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun loadMenu(first: Boolean) {
        io.execute {
            val installed = try {
                repository.load()
            } catch (t: Throwable) {
                emptyList()
            }
            val categories = menu.build(installed)
            main.post {
                xmb.setCategories(categories)
                // A sub column that is open was written from the applications
                // as they were — the list of an own column, the applications
                // that can be put in one — so it is written again from these.
                xmb.refreshOpenMenus()
                if (first && !menuLoaded) {
                    menuLoaded = true
                    // Started with the phone: the bar opens on the favourite
                    // column, already there rather than travelling to it.
                    goToFavorite(animate = false)
                }
            }
        }
    }

    // ------------------------------------------------------ XmbView.Callbacks

    override fun onRequestCategories(): List<XmbCategory> = menu.rebuild()

    override fun onSound(kind: Int) = sound.play(kind)

    /**
     * Holding a row down puts what can be done to it in the panel. The row that
     * was held is what the panel is titled with, and the row that opens the
     * application keeps the bounds it was held at, so it still zooms out of the
     * icon the finger was on.
     */
    override fun onLongPressItem(item: XmbItem, source: Rect) {
        val packageName = item.packageName ?: return
        val launch = item.action as? XmbAction.Launch
        val options = ArrayList<XmbItem>(3)
        if (launch != null) {
            options.add(
                XmbItem(
                    id = "opt_open",
                    label = getString(R.string.opt_open),
                    glyph = Glyphs.FORWARD,
                    action = XmbAction.Launch { launch.start(source) }
                )
            )
        }
        options.add(
            XmbItem(
                id = "opt_info",
                label = getString(R.string.opt_app_info),
                sub = packageName,
                glyph = Glyphs.INFO,
                action = XmbAction.Launch {
                    startSafely(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:$packageName")
                        ),
                        null
                    )
                }
            )
        )
        options.add(
            XmbItem(
                id = "opt_uninstall",
                label = getString(R.string.opt_uninstall),
                glyph = Glyphs.BACK,
                action = XmbAction.Launch {
                    startSafely(
                        Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")),
                        null
                    )
                }
            )
        )
        xmb.openPanel(item.label, options)
    }

    override fun onClockTapped(source: Rect) {
        launchIntent(clockIntent(), source)
    }

    override fun onSearch(query: String): List<XmbItem> = menu.searchItems(query)

    /**
     * The information page asking for what is behind the window to be blurred.
     *
     * It is the same platform blur the wallpaper setting uses, and for the same
     * reason it is asked of the window manager rather than painted: everything
     * the launcher draws — the cross, and the wave's own surface with it — lies
     * inside the window, so nothing drawn here could blur what is under it. The
     * answer says whether the platform took it, so a device that cannot blur is
     * told to darken the page instead of quietly showing an unblurred wave.
     */
    override fun onBackdropBlur(amount: Float): Boolean {
        val percent = (amount.coerceIn(0f, 1f) * 100f).roundToInt()
        if (percent != overlayBlur) {
            overlayBlur = percent
            // Only the blur has changed. The rest of the background is left
            // exactly where it was put: this arrives while the page is being
            // drawn, and nothing that lays a window out again belongs there.
            applyOverlayBlur()
        }
        return percent > 0 && crossWindowBlur()
    }

    /** A link on the information page was touched; the address is opened. */
    override fun onInfoLink(url: String) {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return
        startSafely(Intent(Intent.ACTION_VIEW, parsed), null)
    }

    /**
     * Blurs the window by whichever asks for more, the wallpaper setting or the
     * information page. Answers whether the platform took it.
     */
    private fun applyOverlayBlur(): Boolean =
        applyWindowBlur(max(windowBlurWanted, overlayBlur))

    override fun onSearchOpened() {
        searchInput.isFocusable = true
        searchInput.isFocusableInTouchMode = true
        searchInput.setText("")
        searchInput.requestFocus()
        // The window is left where it is: the column keeps itself above the
        // keyboard by the insets, so nothing has to be panned out of the way.
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        keyboardWanted = true
        keyboardTries = 0
        scheduleKeyboard()
    }

    override fun onSearchClosed() {
        keyboardWanted = false
        main.removeCallbacks(keyboardRequest)
        inputMethodManager()?.hideSoftInputFromWindow(searchInput.windowToken, 0)
        searchInput.setText("")
        searchInput.clearFocus()
        // Nothing else on screen is focusable, so the field is taken out of the
        // way entirely: it must not catch the focus while the bar is back.
        searchInput.isFocusableInTouchMode = false
        searchInput.isFocusable = false
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        xmb.requestFocus()
    }

    override fun onSearchKeyboard() {
        if (!xmb.isSearchOpen) return
        // Whatever has been typed stays: only the keyboard is asked for.
        if (!searchInput.isFocusable) {
            searchInput.isFocusable = true
            searchInput.isFocusableInTouchMode = true
        }
        keyboardWanted = true
        keyboardTries = 0
        scheduleKeyboard()
    }

    /**
     * Asks for the keyboard, later.
     *
     * The search is opened by the Home gesture, and that gesture takes the
     * keyboard away as part of finishing: a keyboard asked for while the
     * launcher is still coming to rest is put up and pulled straight back down.
     * So the request waits for the launcher to be resumed and holding the
     * focus, and then keeps asking until the keyboard is really there.
     */
    private fun scheduleKeyboard() {
        main.removeCallbacks(keyboardRequest)
        if (!keyboardWanted) return
        main.postDelayed(keyboardRequest, KEYBOARD_SETTLE_MS)
    }

    private val keyboardRequest = object : Runnable {
        override fun run() {
            if (!keyboardWanted || !xmb.isSearchOpen) return
            // Not settled yet. Coming to rest calls back here by itself, so
            // there is nothing to retry from: this attempt simply stands down.
            if (!resumed || !hasWindowFocus()) return
            if (keyboardVisible()) return

            if (!searchInput.hasFocus()) searchInput.requestFocus()
            WindowCompat.getInsetsController(window, searchInput)
                .show(WindowInsetsCompat.Type.ime())
            // Explicitly, not implicitly: an implicit request is the one the
            // system feels free to ignore.
            inputMethodManager()?.showSoftInput(searchInput, 0)

            keyboardTries++
            if (keyboardTries < KEYBOARD_TRIES) main.postDelayed(this, KEYBOARD_RETRY_MS)
        }
    }

    /**
     * Whether the keyboard is up. Only Android 11 and up really knows; older
     * versions answer no, which costs nothing but the handful of retries the
     * request is capped at anyway.
     */
    private fun keyboardVisible(): Boolean =
        ViewCompat.getRootWindowInsets(searchInput)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    /**
     * The field the letters actually arrive in. It is one pixel wide and fully
     * transparent: what the user sees of the query is painted by [XmbView].
     */
    private fun buildSearchInput(): EditText {
        val input = EditText(this)
        input.setSingleLine()
        input.background = null
        input.alpha = 0f
        input.isCursorVisible = false
        input.setTextColor(Color.TRANSPARENT)
        input.setPadding(0, 0, 0, 0)
        input.isFocusable = false
        input.isFocusableInTouchMode = false
        input.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            InputType.TYPE_TEXT_VARIATION_FILTER
        input.imeOptions = EditorInfo.IME_ACTION_SEARCH or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                xmb.setSearchQuery(s?.toString().orEmpty())
            }
        })
        // The keyboard's own Go key opens whatever the column is pointing at.
        input.setOnEditorActionListener { _, _, _ ->
            xmb.openSelected()
            true
        }
        return input
    }

    private fun inputMethodManager(): InputMethodManager? =
        getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager

    /**
     * The clock application, found the way the platform describes it: whoever
     * handles the alarm intent is the clock app, so its own launcher entry is
     * opened. Devices without one fall back to the date and time settings.
     */
    private fun clockIntent(): Intent {
        val pm = packageManager
        val alarms = Intent(AlarmClock.ACTION_SHOW_ALARMS)
        val handler = try {
            alarms.resolveActivity(pm)
        } catch (t: Throwable) {
            null
        }
        if (handler != null) {
            launchIntentFor(handler.packageName)?.let { return it }
            return alarms
        }
        for (name in CLOCK_PACKAGES) {
            launchIntentFor(name)?.let { return it }
        }
        return Intent(Settings.ACTION_DATE_SETTINGS)
    }

    private fun launchIntentFor(packageName: String): Intent? = try {
        packageManager.getLaunchIntentForPackage(packageName)
    } catch (t: Throwable) {
        null
    }

    // ----------------------------------------------------- MenuBuilder.Host

    override fun launchApp(entry: AppRepository.Entry, source: Rect) {
        val options = launchOptions(source)
        val bounds = toScreen(source)
        val user = entry.user
        if (user != null) {
            val launcherApps =
                getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
            if (launcherApps != null) {
                try {
                    launcherApps.startMainActivity(
                        ComponentName(entry.packageName, entry.className),
                        user,
                        bounds,
                        options
                    )
                    return
                } catch (t: Throwable) {
                    // fall back to a plain intent below
                }
            }
        }
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(entry.packageName, entry.className))
            .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        intent.sourceBounds = bounds
        startSafely(intent, options)
    }

    override fun launchIntent(intent: Intent, source: Rect) {
        intent.sourceBounds = toScreen(source)
        startSafely(intent, launchOptions(source))
    }

    override fun onThemeChanged() {
        applyTheme()
    }

    override fun onDisplayPrefsChanged() {
        applyDisplayPrefs()
    }

    override fun onAppIconModeChanged() {
        xmb.setAppIconMode(prefs.appIconMode)
    }

    override fun onCustomCategoriesChanged() {
        xmb.rebuild()
    }

    /**
     * Clearing every setting cannot be taken back, and the row that asks for it
     * sits among rows that only change one thing, so it is asked about first:
     * the question is put on the information page, with the yes and the no
     * under it, and the answer comes back through [onInfoConfirm].
     */
    override fun resetSettings() {
        xmb.openConfirm(
            getString(R.string.th_reset),
            Glyphs.SETTINGS_RESET,
            getString(R.string.th_reset_confirm),
            getString(R.string.confirm_yes),
            getString(R.string.confirm_no)
        )
    }

    /** The reset question was answered: yes clears everything, no does nothing. */
    override fun onInfoConfirm(accepted: Boolean) {
        if (!accepted) return
        prefs.reset()
        applyTheme()
        applyDisplayPrefs()
        xmb.setAppIconMode(prefs.appIconMode)
        // The bar itself is made of settings too — the columns that were
        // built, the search column, which flavour of bar it is.
        xmb.rebuild()
    }

    override fun createCustomCategory() {
        askForName(R.string.cc_new, "") { name ->
            prefs.addCustomCategory(name)
            xmb.rebuild()
        }
    }

    override fun renameCustomCategory(id: String, currentName: String) {
        askForName(R.string.cc_rename, currentName) { name ->
            prefs.renameCustomCategory(id, name)
            xmb.rebuild()
        }
    }

    override fun deleteCustomCategory(id: String, name: String) {
        sound.play(XmbSound.NOTICE)
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(name)
            .setMessage(R.string.cc_delete_confirm)
            .setPositiveButton(R.string.cc_delete) { _, _ ->
                prefs.removeCustomCategory(id)
                // The column being edited is gone, so its own menu goes with it.
                xmb.goBack()
                xmb.rebuild()
            }
            .setNegativeButton(R.string.opt_cancel, null)
            .setOnDismissListener { sound.play(XmbSound.NOTICE_BACK) }
            .show()
    }

    /** Single line prompt used to create and to rename a column. */
    private fun askForName(titleRes: Int, initial: String, accept: (String) -> Unit) {
        val input = EditText(this)
        input.setSingleLine()
        input.setText(initial)
        input.setSelection(input.text.length)
        input.hint = getString(R.string.cc_name_hint)

        val padding = (24 * resources.displayMetrics.density).toInt()
        val frame = FrameLayout(this)
        frame.setPadding(padding, padding / 2, padding, 0)
        frame.addView(
            input,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        sound.play(XmbSound.NOTICE)
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(titleRes)
            .setView(frame)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) accept(name)
            }
            .setNegativeButton(R.string.opt_cancel, null)
            .setOnDismissListener { sound.play(XmbSound.NOTICE_BACK) }
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
    }

    // ---------------------------------------------------------------- utils

    private fun launchOptions(source: Rect): Bundle? = try {
        ActivityOptions.makeScaleUpAnimation(
            xmb, source.left, source.top, source.width(), source.height()
        ).toBundle()
    } catch (t: Throwable) {
        null
    }

    private fun toScreen(local: Rect): Rect {
        val location = IntArray(2)
        xmb.getLocationOnScreen(location)
        return Rect(
            local.left + location[0],
            local.top + location[1],
            local.right + location[0],
            local.bottom + location[1]
        )
    }

    private companion object {
        /** Strongest wallpaper blur the window is asked for, in dp. */
        const val MAX_BLUR_DP = 40f

        /** Shorter than this out of sight is a transition, not a visit to an app. */
        const val AWAY_GRACE_MS = 700L

        /** Left for an install to settle before the applications are read again. */
        const val RELOAD_DELAY_MS = 700L

        /** Tag of the one permission request the launcher ever makes. */
        const val REQUEST_WALLPAPER = 1

        /** Left for the Home gesture to finish before the keyboard is asked for. */
        const val KEYBOARD_SETTLE_MS = 180L

        /** Between one unanswered request for the keyboard and the next. */
        const val KEYBOARD_RETRY_MS = 260L

        /** How many times the keyboard is asked for before letting it be. */
        const val KEYBOARD_TRIES = 6

        /** Tried in order when nothing answers the alarm intent. */
        val CLOCK_PACKAGES = listOf(
            "com.google.android.deskclock",
            "com.android.deskclock",
            "com.sec.android.app.clockpackage",
            "com.oneplus.deskclock",
            "com.coloros.alarmclock",
            "com.oppo.alarmclock",
            "com.asus.deskclock",
            "com.lge.clock",
            "com.htc.android.worldclock",
            "com.transsion.deskclock"
        )
    }

    private fun startSafely(intent: Intent, options: Bundle?) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent, options)
        } catch (t: Throwable) {
            try {
                startActivity(intent)
            } catch (t2: Throwable) {
                Toast.makeText(this, R.string.toast_no_handler, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
