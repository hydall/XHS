package com.xhl.xmb.data

import com.xhl.xmb.ui.Glyphs
import org.json.JSONArray
import org.json.JSONObject

/**
 * A column the user built themselves: a name, an icon and the packages that
 * were assigned to it.
 *
 * They make up the bar whenever the application list is shown in categories,
 * see [Prefs.appListMode].
 */
class CustomCategory(
    val id: String,
    val name: String,
    val glyph: String,
    val packages: List<String>
) {

    fun withName(value: String): CustomCategory = CustomCategory(id, value, glyph, packages)

    fun withGlyph(value: String): CustomCategory = CustomCategory(id, name, value, packages)

    /** Adds the package when it is not in the column yet, removes it otherwise. */
    fun toggle(packageName: String): CustomCategory {
        val next = ArrayList(packages)
        if (!next.remove(packageName)) next.add(packageName)
        return CustomCategory(id, name, glyph, next)
    }

    /**
     * The column in the order of [order], as dragged into place. Packages not
     * named in [order] keep their relative order after the ones that are.
     */
    fun reordered(order: List<String>): CustomCategory {
        val wanted = order.filter { packages.contains(it) }.distinct()
        val rest = packages.filter { !wanted.contains(it) }
        return CustomCategory(id, name, glyph, wanted + rest)
    }

    private fun toJson(): JSONObject {
        val apps = JSONArray()
        for (p in packages) apps.put(p)
        return JSONObject()
            .put(KEY_ID, id)
            .put(KEY_NAME, name)
            .put(KEY_GLYPH, glyph)
            .put(KEY_APPS, apps)
    }

    companion object {

        private const val KEY_ID = "id"
        private const val KEY_NAME = "name"
        private const val KEY_GLYPH = "glyph"
        private const val KEY_APPS = "apps"

        /** Icons offered when a column is created or its icon is changed. */
        val GLYPHS: List<String> = listOf(
            Glyphs.FOLDER, Glyphs.APPS, Glyphs.GAME, Glyphs.MUSIC, Glyphs.VIDEO,
            Glyphs.PHOTO, Glyphs.NETWORK, Glyphs.FRIENDS, Glyphs.USER, Glyphs.CLOCK,
            Glyphs.PALETTE, Glyphs.SPARKLE, Glyphs.GEAR, Glyphs.STORAGE, Glyphs.LOCK,
            Glyphs.POWER, Glyphs.SEARCH
        )

        fun parse(raw: String?): List<CustomCategory> {
            if (raw.isNullOrBlank()) return emptyList()
            val array = try {
                JSONArray(raw)
            } catch (t: Throwable) {
                return emptyList()
            }
            val out = ArrayList<CustomCategory>(array.length())
            for (i in 0 until array.length()) {
                val json = array.optJSONObject(i) ?: continue
                val id = json.optString(KEY_ID)
                if (id.isEmpty()) continue
                val apps = json.optJSONArray(KEY_APPS)
                val packages = ArrayList<String>(apps?.length() ?: 0)
                if (apps != null) {
                    for (a in 0 until apps.length()) {
                        val name = apps.optString(a)
                        if (name.isNotEmpty()) packages.add(name)
                    }
                }
                out.add(
                    CustomCategory(
                        id = id,
                        name = json.optString(KEY_NAME),
                        glyph = json.optString(KEY_GLYPH).ifEmpty { Glyphs.FOLDER },
                        packages = packages
                    )
                )
            }
            return out
        }

        fun encode(categories: List<CustomCategory>): String {
            val array = JSONArray()
            for (category in categories) array.put(category.toJson())
            return array.toString()
        }
    }
}
