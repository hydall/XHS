package com.xhl.xmb.data

import com.xhl.xmb.ui.Glyphs
import org.json.JSONArray
import org.json.JSONObject

/**
 * A column the user built themselves: a name, an icon and the packages that
 * were assigned to it.
 *
 * Only used by the custom category mode, where the bar is made of Settings,
 * these columns and All applications.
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

    /** Moves the package [delta] places along the column. */
    fun move(packageName: String, delta: Int): CustomCategory {
        val from = packages.indexOf(packageName)
        if (from < 0) return this
        return moveTo(packageName, from + delta)
    }

    /** Moves the package to [index], clamped to the ends of the column. */
    fun moveTo(packageName: String, index: Int): CustomCategory {
        val next = ArrayList(packages)
        val from = next.indexOf(packageName)
        if (from < 0) return this
        val to = index.coerceIn(0, next.size - 1)
        if (to == from) return this
        next.add(to, next.removeAt(from))
        return CustomCategory(id, name, glyph, next)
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
