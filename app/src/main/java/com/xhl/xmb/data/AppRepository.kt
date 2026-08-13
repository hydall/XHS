package com.xhl.xmb.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import com.xhl.xmb.ui.IconCache
import java.text.Collator

/**
 * Reads the launchable applications and sorts them into the XMB columns.
 */
class AppRepository(private val context: Context) {

    enum class Group { PHOTO, MUSIC, VIDEO, GAME, NETWORK, FRIENDS, OTHER }

    class Entry(
        val label: String,
        val packageName: String,
        val className: String,
        val user: UserHandle?,
        val group: Group,
        val key: String,
        /**
         * [key] with the version of the package written after it, so an
         * application that was updated no longer answers to the key its
         * artwork was cached under. See [IconCache.key].
         */
        val iconKey: String,
        val loadIcon: () -> Drawable?,
        /** The `android:banner` of the application, null when it declares none. */
        val loadBanner: () -> Drawable?
    )

    /**
     * How many times the system has said that a package changed, per package,
     * plus one count for "all of them". Both only ever go up, so the two added
     * together name every state a package has been in, in the order it was in
     * them: that number is what [Entry.iconKey] carries.
     *
     * Read on the loading thread and written from wherever the system is
     * listened to, hence the lock around the pair.
     */
    private val changes = HashMap<String, Int>()
    private var epoch = 0

    /** Said when the system reports that one package was added, changed or removed. */
    @Synchronized
    fun invalidate(packageName: String) {
        changes[packageName] = (changes[packageName] ?: 0) + 1
    }

    /** Said when what changed is not known package by package. */
    @Synchronized
    fun invalidateAll() {
        epoch++
    }

    @Synchronized
    private fun version(packageName: String): Int = epoch + (changes[packageName] ?: 0)

    fun load(): List<Entry> {
        val entries = ArrayList<Entry>(128)
        try {
            loadViaLauncherApps(entries)
        } catch (t: Throwable) {
            entries.clear()
        }
        if (entries.isEmpty()) loadViaPackageManager(entries)

        val collator = Collator.getInstance()
        entries.sortWith(Comparator { a, b -> collator.compare(a.label, b.label) })
        return entries
    }

    private fun loadViaLauncherApps(out: MutableList<Entry>) {
        val launcherApps =
            context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps ?: return
        val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        val profiles = userManager?.userProfiles ?: listOf(Process.myUserHandle())
        val self = context.packageName

        for (user in profiles) {
            val list = try {
                launcherApps.getActivityList(null, user)
            } catch (t: Throwable) {
                continue
            }
            for (info in list) {
                val component = info.componentName
                if (component.packageName == self) continue
                val appInfo: ApplicationInfo? = try {
                    info.applicationInfo
                } catch (t: Throwable) {
                    null
                }
                val key =
                    component.packageName + "/" + component.className + "/" + user.hashCode()
                out.add(
                    Entry(
                        label = info.label?.toString().orEmpty().ifEmpty { component.packageName },
                        packageName = component.packageName,
                        className = component.className,
                        user = user,
                        group = classify(component.packageName, appInfo),
                        key = key,
                        iconKey = IconCache.key(key, version(component.packageName)),
                        loadIcon = { iconOf(info, component.packageName) },
                        loadBanner = { bannerFor(component) }
                    )
                )
            }
        }
    }

    private fun loadViaPackageManager(out: MutableList<Entry>) {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = try {
            pm.queryIntentActivities(intent, 0)
        } catch (t: Throwable) {
            return
        }
        val self = context.packageName
        for (info in resolved) {
            val activity = info.activityInfo ?: continue
            if (activity.packageName == self) continue
            val key = activity.packageName + "/" + activity.name + "/0"
            out.add(
                Entry(
                    label = info.loadLabel(pm)?.toString().orEmpty().ifEmpty { activity.packageName },
                    packageName = activity.packageName,
                    className = activity.name,
                    user = null,
                    group = classify(activity.packageName, activity.applicationInfo),
                    key = key,
                    iconKey = IconCache.key(key, version(activity.packageName)),
                    loadIcon = { iconOf(info, activity.packageName) },
                    loadBanner = { bannerFor(ComponentName(activity.packageName, activity.name)) }
                )
            )
        }
    }

    /**
     * The launcher icon of an entry, asked of the entry itself first.
     *
     * An entry is read once and drawn later, and in between the package may
     * have been replaced: the object still points at the resources of the
     * version that is gone, and asking it for the icon then comes back empty.
     * The package is asked directly in that case, so an application that was
     * updated is drawn with the icon it has now instead of with nothing.
     */
    private fun iconOf(info: LauncherActivityInfo, packageName: String): Drawable? {
        runCatching { info.getBadgedIcon(0) }.getOrNull()?.let { return it }
        return applicationIcon(packageName)
    }

    private fun iconOf(info: ResolveInfo, packageName: String): Drawable? {
        runCatching { info.loadIcon(context.packageManager) }.getOrNull()?.let { return it }
        return applicationIcon(packageName)
    }

    private fun applicationIcon(packageName: String): Drawable? =
        runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull()

    /**
     * The wide icon style paints this instead of the launcher icon.
     *
     * An activity may declare its own `android:banner` (that is what a Leanback
     * entry point normally does); everything else falls back to the banner of
     * the application. Apps that ship neither simply have none.
     */
    private fun bannerFor(component: ComponentName): Drawable? {
        val pm = context.packageManager
        runCatching { pm.getActivityBanner(component) }.getOrNull()?.let { return it }
        return runCatching { pm.getApplicationBanner(component.packageName) }.getOrNull()
    }

    private fun classify(packageName: String, appInfo: ApplicationInfo?): Group {
        if (appInfo != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                when (appInfo.category) {
                    ApplicationInfo.CATEGORY_GAME -> return Group.GAME
                    ApplicationInfo.CATEGORY_AUDIO -> return Group.MUSIC
                    ApplicationInfo.CATEGORY_VIDEO -> return Group.VIDEO
                    ApplicationInfo.CATEGORY_IMAGE -> return Group.PHOTO
                    ApplicationInfo.CATEGORY_SOCIAL -> return Group.FRIENDS
                    ApplicationInfo.CATEGORY_NEWS -> return Group.NETWORK
                }
            }
            @Suppress("DEPRECATION")
            if (appInfo.flags and ApplicationInfo.FLAG_IS_GAME != 0) return Group.GAME
        }

        val name = packageName.lowercase()
        EXACT[name]?.let { return it }
        for ((needles, group) in KEYWORDS) {
            if (needles.any { name.contains(it) }) return group
        }
        return Group.OTHER
    }

    private companion object {

        val EXACT: Map<String, Group> = mapOf(
            "com.google.android.gm" to Group.NETWORK,
            "com.android.vending" to Group.NETWORK,
            "com.google.android.apps.messaging" to Group.FRIENDS,
            "com.android.mms" to Group.FRIENDS,
            "com.google.android.apps.photos" to Group.PHOTO,
            "com.google.android.youtube" to Group.VIDEO,
            "com.google.android.apps.youtube.music" to Group.MUSIC,
            "com.android.deskclock" to Group.OTHER
        )

        /** Checked in order, so music beats video for "youtube music" and friends beat network. */
        val KEYWORDS: List<Pair<List<String>, Group>> = listOf(
            listOf(
                "game", "minecraft", "roblox", "pubg", "genshin", "playstation", "emulator",
                "retroarch", "ppsspp", "dolphin"
            ) to Group.GAME,
            listOf(
                "camera", "gallery", "photos", "album", "snapseed", "lightroom", "picsart",
                "gallery3d"
            ) to Group.PHOTO,
            listOf(
                "music", "spotify", "deezer", "soundcloud", "audio", "podcast", "shazam",
                "poweramp", "aimp", "yandex.music", "tidal"
            ) to Group.MUSIC,
            listOf(
                "video", "youtube", "netflix", "plex", "kodi", "vlc", "twitch", "ivi",
                "kinopoisk", "mxtech", "player", "cinema", "movie"
            ) to Group.VIDEO,
            listOf(
                "telegram", "whatsapp", "viber", "messenger", "facebook", "instagram",
                "twitter", "discord", "signal", "skype", "vkontakte", "contacts", "dialer",
                "phone", "messaging", "snapchat", "tiktok", "linkedin", "zoom", "mattermost",
                "slack"
            ) to Group.FRIENDS,
            listOf(
                "browser", "chrome", "firefox", "opera", "duckduckgo", "brave", "edge",
                "torrent", "vpn", "mail", "news", "rss", "store", "market", "webview"
            ) to Group.NETWORK
        )
    }
}
