package com.xhl.xmb

import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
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
import com.xhl.xmb.theme.XmbThemes
import com.xhl.xmb.ui.XmbView
import com.xhl.xmb.wave.WaveView
import java.util.concurrent.Executors

class LauncherActivity : Activity(), XmbView.Callbacks, MenuBuilder.Host {

    private lateinit var prefs: Prefs
    private lateinit var repository: AppRepository
    private lateinit var menu: MenuBuilder
    private lateinit var wave: WaveView
    private lateinit var xmb: XmbView
    private val sound = XmbSound(this)

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private var menuLoaded = false

    private val reload = Runnable { loadMenu(false) }

    private val clockTick = object : Runnable {
        override fun run() {
            xmb.invalidate()
            main.postDelayed(this, 20_000L)
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            main.removeCallbacks(reload)
            main.postDelayed(reload, 700L)
        }
    }

    // --------------------------------------------------------------- set up

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefs = Prefs(this)
        repository = AppRepository(this)
        menu = MenuBuilder(this, prefs, this)
        sound.enabled = prefs.sounds
        updateLauncherIcon()

        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attributes = window.attributes
            attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = attributes
        }

        val root = FrameLayout(this)
        wave = WaveView(this)
        xmb = XmbView(this)
        root.addView(
            wave,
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
        setContentView(root)

        xmb.callbacks = this
        xmb.showClock = prefs.showClock

        ViewCompat.setOnApplyWindowInsetsListener(root) { _: View, insets: WindowInsetsCompat ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            xmb.setInsets(bars.top.toFloat(), bars.right.toFloat())
            insets
        }

        applyTheme()
        applyDisplayPrefs()
        loadMenu(true)

        io.execute {
            sound.prepare()
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter()
        filter.addAction(Intent.ACTION_PACKAGE_ADDED)
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED)
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED)
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED)
        filter.addDataScheme("package")
        ContextCompat.registerReceiver(
            this, packageReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStop() {
        super.onStop()
        try {
            unregisterReceiver(packageReceiver)
        } catch (t: Throwable) {
            // was not registered
        }
    }

    override fun onResume() {
        super.onResume()
        wave.onResume()
        applyTheme()
        applyDisplayPrefs()
        main.removeCallbacks(clockTick)
        main.post(clockTick)
    }

    override fun onPause() {
        super.onPause()
        wave.onPause()
        main.removeCallbacks(clockTick)
    }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacksAndMessages(null)
        sound.release()
        io.shutdownNow()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // pressing Home while already home folds every open column back
        xmb.resetToRoot()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        // a launcher never leaves; back only closes an open sub column
        xmb.goBack()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && xmb.handleKey(event.keyCode)) return true
        if (event.keyCode == KeyEvent.KEYCODE_BACK) return true
        return super.dispatchKeyEvent(event)
    }

    // ------------------------------------------------------------- settings

    private fun applyTheme() {
        val theme = XmbThemes.resolve(prefs.themeId)
        val night = XmbThemes.isNight(prefs.dayNight)
        wave.applyTheme(theme, night)
        xmb.setAccent(theme.accent(night))
    }

    private fun applyDisplayPrefs() {
        wave.setWaveSpeed(prefs.waveSpeedFactor())
        wave.setWaveIntensity(prefs.waveAmountFactor())
        wave.setParticlesEnabled(prefs.particles)
        xmb.showClock = prefs.showClock
        xmb.originalClockStyle = prefs.originalClockStyle
        xmb.setLayoutPreferences(
            prefs.textSize,
            prefs.iconSize,
            prefs.categoryVerticalOffset,
            prefs.itemHorizontalOffset
        )
        sound.enabled = prefs.sounds

        requestedOrientation = if (prefs.forceLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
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
                if (first && !menuLoaded) {
                    menuLoaded = true
                    xmb.selectCategoryById("apps")
                }
            }
        }
    }

    // ------------------------------------------------------ XmbView.Callbacks

    override fun onRequestCategories(): List<XmbCategory> = menu.rebuild()

    override fun onSound(kind: Int) = sound.play(kind)

    override fun onLongPressItem(item: XmbItem, source: Rect) {
        val packageName = item.packageName ?: return
        val labels = arrayOf(
            getString(R.string.opt_open),
            getString(R.string.opt_app_info),
            getString(R.string.opt_uninstall)
        )
        sound.play(XmbSound.NOTICE)
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(item.label)
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> (item.action as? XmbAction.Launch)?.start(source)
                    1 -> startSafely(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:$packageName")
                        ),
                        null
                    )

                    2 -> startSafely(
                        Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")),
                        null
                    )
                }
            }
            .setNegativeButton(R.string.opt_cancel, null)
            .setOnDismissListener { sound.play(XmbSound.NOTICE_BACK) }
            .show()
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
        updateLauncherIcon()
    }

    private fun updateLauncherIcon() {
        val packageManager = packageManager
        val aliases = arrayOf(
            "IconAndroidTv",
            "IconRound",
            "IconSquare",
            "IconMaterialYou"
        )
        val selected = aliases[prefs.appIconMode]
        for (alias in aliases) {
            val component = ComponentName(this, "$packageName.$alias")
            val state = if (alias == selected) {
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            packageManager.setComponentEnabledSetting(
                component,
                state,
                android.content.pm.PackageManager.DONT_KILL_APP
            )
        }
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
