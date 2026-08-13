package com.xhl.xmb.ui

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import com.xhl.xmb.R

/**
 * The XMB icon set, drawn as vector geometry on a 100x100 grid.
 *
 * Everything is painted flat white, the way the original bar does it; the soft
 * halo around each icon is added by [GlyphCache].
 *
 * The renderer must be given a software backed Canvas: holes are punched with
 * PorterDuff.CLEAR, which needs a bitmap with an alpha channel.
 */
object Glyphs {

    // categories
    const val USERS = "users"
    const val SETTINGS = "settings"
    const val PHOTO = "photo"
    const val MUSIC = "music"
    const val VIDEO = "video"
    const val GAME = "game"
    const val APPS = "apps"
    const val NETWORK = "network"
    const val FRIENDS = "friends"

    // menu items
    const val USER = "user"
    const val FOLDER = "folder"
    const val DISPLAY = "display"
    const val SOUND = "sound"
    const val WIFI = "wifi"
    const val BLUETOOTH = "bluetooth"
    const val STORAGE = "storage"
    const val INFO = "info"
    const val PALETTE = "palette"
    const val SPEED = "speed"
    const val SPARKLE = "sparkle"
    const val CLOCK = "clock"
    const val LOCK = "lock"
    const val POWER = "power"
    const val GEAR = "gear"
    const val SEARCH = "search"
    const val BACK = "back"
    const val FORWARD = "forward"
    const val UP = "up"
    const val DOWN = "down"
    const val TOGGLE_ON = "toggle_on"
    const val TOGGLE_OFF = "toggle_off"
    const val SCREEN_FULL = "screen_full"
    const val SWIPE = "swipe"
    const val TOUCH = "touch"
    const val PLUS = "plus"
    const val HASH = "hash"

    /**
     * The wrench in its disc that the console stamps into the corner of every
     * icon of its settings pack, on its own: what everything inside a setting
     * is marked with, where a row sets a value rather than naming a thing.
     */
    const val WRENCH = "wrench"

    // The rows of the Settings column: the icons of the settings pack whole,
    // symbol and badge together.
    const val SETTINGS_THEME = "settings_theme"
    const val SETTINGS_DISPLAY = "settings_display"
    const val SETTINGS_COLUMNS = "settings_columns"
    const val SETTINGS_SOUND = "settings_sound"
    const val SETTINGS_RESET = "settings_reset"
    const val SETTINGS_SYSTEM = "settings_system"
    const val HOME = "home"
    const val HELP = "help"

    /**
     * Glyphs drawn from the original PS3 icon sheet ([R.drawable] `orig_*`).
     * Keys not listed here fall back to the hand drawn vectors above.
     *
     * The settings pack of the sheet is cut three ways: `orig_set_*` is an icon
     * of it whole, badge and all; `orig_display`, `orig_screen`, `orig_sound`,
     * `orig_lock` and `orig_clock` are the same icons with the badge taken off,
     * so what is left is the symbol alone; and `orig_wrench` is that badge by
     * itself. `orig_search` is the magnifier of the search icon without the
     * sliders it stands over on the sheet.
     */
    val ORIGINAL: Map<String, Int> = mapOf(
        SETTINGS to R.drawable.orig_layer_32,
        PHOTO to R.drawable.orig_layer_40,
        FRIENDS to R.drawable.orig_add_user_copy,
        USERS to R.drawable.orig_user,
        USER to R.drawable.orig_user,
        MUSIC to R.drawable.orig_music,
        VIDEO to R.drawable.orig_layer_39,
        GAME to R.drawable.orig_game,
        NETWORK to R.drawable.orig_web,
        FOLDER to R.drawable.orig_folder,
        POWER to R.drawable.orig_power,
        SEARCH to R.drawable.orig_search,
        DISPLAY to R.drawable.orig_display,
        SCREEN_FULL to R.drawable.orig_screen,
        SOUND to R.drawable.orig_sound,
        LOCK to R.drawable.orig_lock,
        CLOCK to R.drawable.orig_clock,
        WRENCH to R.drawable.orig_wrench,
        SETTINGS_THEME to R.drawable.orig_set_theme,
        SETTINGS_DISPLAY to R.drawable.orig_set_display,
        SETTINGS_COLUMNS to R.drawable.orig_set_columns,
        SETTINGS_SOUND to R.drawable.orig_set_sound,
        SETTINGS_RESET to R.drawable.orig_set_reset,
        SETTINGS_SYSTEM to R.drawable.orig_set_system,
        HOME to R.drawable.orig_user_home,
        HELP to R.drawable.orig_layer_43
    )

    /** Resource id of the original icon for [key], or 0 if it is hand drawn. */
    fun originalRes(key: String): Int = ORIGINAL[key] ?: 0

    /**
     * Draws [key] centred in a [size] x [size] box whose top left corner is the
     * current canvas origin.
     */
    fun render(canvas: Canvas, key: String, size: Float, color: Int) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).also {
            it.style = Paint.Style.FILL
            it.color = color
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).also {
            it.style = Paint.Style.STROKE
            it.strokeWidth = 7f
            it.strokeCap = Paint.Cap.ROUND
            it.strokeJoin = Paint.Join.ROUND
            it.color = color
        }
        val clear = Paint(Paint.ANTI_ALIAS_FLAG).also {
            it.style = Paint.Style.FILL
            it.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }

        val saved = canvas.save()
        canvas.scale(size / 100f, size / 100f)
        draw(canvas, key, fill, stroke, clear)
        canvas.restoreToCount(saved)
    }

    private fun draw(c: Canvas, key: String, fill: Paint, stroke: Paint, clear: Paint) {
        when (key) {

            USERS, USER -> person(c, 50f, 50f, 1.18f, fill)

            FRIENDS -> {
                person(c, 64f, 42f, 0.86f, fill)
                person(c, 40f, 52f, 1.06f, clear)
                person(c, 40f, 52f, 0.92f, fill)
            }

            SETTINGS -> {
                val body = Path()
                body.fillType = Path.FillType.EVEN_ODD
                body.addRoundRect(RectF(12f, 42f, 88f, 84f), 6f, 6f, Path.Direction.CW)
                body.addRect(RectF(12f, 54f, 88f, 59f), Path.Direction.CW)
                body.addRect(RectF(43f, 60f, 57f, 70f), Path.Direction.CW)
                c.drawPath(body, fill)

                val handle = Path()
                handle.moveTo(36f, 42f)
                handle.lineTo(36f, 32f)
                handle.quadTo(36f, 26f, 42f, 26f)
                handle.lineTo(58f, 26f)
                handle.quadTo(64f, 26f, 64f, 32f)
                handle.lineTo(64f, 42f)
                c.drawPath(handle, stroke)
            }

            PHOTO -> {
                val flower = Path()
                val petal = Path()
                petal.addOval(RectF(41f, 6f, 59f, 52f), Path.Direction.CW)
                val m = Matrix()
                for (i in 0 until 6) {
                    m.setRotate(i * 60f, 50f, 50f)
                    val p = Path(petal)
                    p.transform(m)
                    flower.addPath(p)
                }
                c.drawPath(flower, fill)
                c.drawCircle(50f, 50f, 8f, clear)
            }

            MUSIC -> {
                val saved = c.save()
                c.rotate(-18f, 40f, 70f)
                c.drawOval(RectF(21f, 57f, 59f, 83f), fill)
                c.restoreToCount(saved)

                val stem = Path()
                stem.addRoundRect(RectF(54f, 16f, 62f, 72f), 3f, 3f, Path.Direction.CW)
                c.drawPath(stem, fill)

                val flag = Path()
                flag.moveTo(62f, 16f)
                flag.cubicTo(82f, 22f, 88f, 34f, 79f, 53f)
                flag.cubicTo(84f, 33f, 76f, 26f, 62f, 31f)
                flag.close()
                c.drawPath(flag, fill)
            }

            VIDEO -> {
                val p = Path()
                p.fillType = Path.FillType.EVEN_ODD
                p.addRoundRect(RectF(8f, 24f, 92f, 76f), 5f, 5f, Path.Direction.CW)
                for (i in 0 until 5) {
                    val x = 14f + i * 15.5f
                    p.addRoundRect(RectF(x, 29f, x + 9f, 37f), 2f, 2f, Path.Direction.CW)
                    p.addRoundRect(RectF(x, 63f, x + 9f, 71f), 2f, 2f, Path.Direction.CW)
                }
                c.drawPath(p, fill)
            }

            GAME -> {
                val body = Path()
                body.addRoundRect(RectF(10f, 34f, 90f, 64f), 15f, 15f, Path.Direction.CW)
                body.addCircle(26f, 58f, 16f, Path.Direction.CW)
                body.addCircle(74f, 58f, 16f, Path.Direction.CW)
                c.drawPath(body, fill)

                c.drawRect(22f, 44f, 42f, 50f, clear)
                c.drawRect(29f, 37f, 35f, 57f, clear)
                c.drawCircle(68f, 42f, 5.5f, clear)
                c.drawCircle(78f, 52f, 5.5f, clear)
            }

            APPS -> {
                for (row in 0 until 3) {
                    for (col in 0 until 3) {
                        val x = 16f + col * 26f
                        val y = 16f + row * 26f
                        c.drawRoundRect(RectF(x, y, x + 20f, y + 20f), 4f, 4f, fill)
                    }
                }
            }

            NETWORK -> {
                stroke.strokeWidth = 6f
                c.drawCircle(50f, 50f, 38f, stroke)
                c.drawLine(12f, 50f, 88f, 50f, stroke)
                c.drawOval(RectF(30f, 12f, 70f, 88f), stroke)
                val north = Path()
                north.moveTo(17f, 35f)
                north.quadTo(50f, 47f, 83f, 35f)
                c.drawPath(north, stroke)
                val south = Path()
                south.moveTo(17f, 65f)
                south.quadTo(50f, 53f, 83f, 65f)
                c.drawPath(south, stroke)
            }

            FOLDER -> {
                val p = Path()
                p.moveTo(12f, 80f)
                p.lineTo(12f, 26f)
                p.lineTo(40f, 26f)
                p.lineTo(48f, 36f)
                p.lineTo(88f, 36f)
                p.lineTo(88f, 80f)
                p.close()
                c.drawPath(p, fill)
            }

            DISPLAY, SCREEN_FULL -> {
                val p = Path()
                p.fillType = Path.FillType.EVEN_ODD
                p.addRoundRect(RectF(10f, 22f, 90f, 66f), 5f, 5f, Path.Direction.CW)
                p.addRect(RectF(17f, 29f, 83f, 59f), Path.Direction.CW)
                c.drawPath(p, fill)
                c.drawRect(43f, 66f, 57f, 76f, fill)
                c.drawRoundRect(RectF(28f, 76f, 72f, 82f), 3f, 3f, fill)
            }

            SOUND -> {
                val p = Path()
                p.moveTo(8f, 40f)
                p.lineTo(26f, 40f)
                p.lineTo(46f, 22f)
                p.lineTo(46f, 78f)
                p.lineTo(26f, 60f)
                p.lineTo(8f, 60f)
                p.close()
                c.drawPath(p, fill)
                stroke.strokeWidth = 6f
                c.drawArc(RectF(44f, 34f, 72f, 66f), -60f, 120f, false, stroke)
                c.drawArc(RectF(44f, 22f, 86f, 78f), -60f, 120f, false, stroke)
            }

            WIFI -> {
                stroke.strokeWidth = 8f
                c.drawArc(RectF(14f, 24f, 86f, 96f), -145f, 110f, false, stroke)
                c.drawArc(RectF(26f, 36f, 74f, 84f), -145f, 110f, false, stroke)
                c.drawArc(RectF(38f, 48f, 62f, 72f), -145f, 110f, false, stroke)
                c.drawCircle(50f, 76f, 6f, fill)
            }

            BLUETOOTH -> {
                stroke.strokeWidth = 7f
                val p = Path()
                p.moveTo(50f, 14f)
                p.lineTo(50f, 86f)
                p.moveTo(50f, 14f)
                p.lineTo(72f, 34f)
                p.lineTo(28f, 66f)
                p.moveTo(50f, 86f)
                p.lineTo(72f, 66f)
                p.lineTo(28f, 34f)
                c.drawPath(p, stroke)
            }

            STORAGE -> {
                val p = Path()
                p.fillType = Path.FillType.EVEN_ODD
                p.moveTo(26f, 14f)
                p.lineTo(62f, 14f)
                p.lineTo(76f, 28f)
                p.lineTo(76f, 86f)
                p.lineTo(26f, 86f)
                p.close()
                for (i in 0 until 3) {
                    val x = 34f + i * 11f
                    p.addRect(RectF(x, 22f, x + 6f, 38f), Path.Direction.CW)
                }
                c.drawPath(p, fill)
            }

            INFO -> {
                stroke.strokeWidth = 7f
                c.drawCircle(50f, 50f, 36f, stroke)
                c.drawCircle(50f, 30f, 5f, fill)
                c.drawRoundRect(RectF(45f, 42f, 55f, 72f), 5f, 5f, fill)
            }

            PALETTE -> {
                val p = Path()
                p.fillType = Path.FillType.EVEN_ODD
                p.addOval(RectF(10f, 12f, 90f, 88f), Path.Direction.CW)
                p.addCircle(34f, 32f, 7f, Path.Direction.CW)
                p.addCircle(62f, 26f, 7f, Path.Direction.CW)
                p.addCircle(76f, 50f, 7f, Path.Direction.CW)
                p.addCircle(40f, 66f, 12f, Path.Direction.CW)
                c.drawPath(p, fill)
            }

            SPEED -> {
                stroke.strokeWidth = 8f
                c.drawArc(RectF(14f, 24f, 86f, 96f), 180f, 180f, false, stroke)
                val needle = Path()
                needle.moveTo(50f, 60f)
                needle.lineTo(72f, 38f)
                c.drawPath(needle, stroke)
                c.drawCircle(50f, 60f, 7f, fill)
            }

            SPARKLE -> {
                val p = Path()
                p.moveTo(50f, 8f)
                p.quadTo(56f, 44f, 92f, 50f)
                p.quadTo(56f, 56f, 50f, 92f)
                p.quadTo(44f, 56f, 8f, 50f)
                p.quadTo(44f, 44f, 50f, 8f)
                p.close()
                c.drawPath(p, fill)
            }

            CLOCK -> {
                stroke.strokeWidth = 7f
                c.drawCircle(50f, 50f, 36f, stroke)
                val hands = Path()
                hands.moveTo(50f, 26f)
                hands.lineTo(50f, 52f)
                hands.lineTo(68f, 62f)
                c.drawPath(hands, stroke)
            }

            LOCK -> {
                stroke.strokeWidth = 8f
                c.drawArc(RectF(30f, 20f, 70f, 60f), 180f, 180f, false, stroke)
                c.drawRoundRect(RectF(22f, 44f, 78f, 86f), 6f, 6f, fill)
            }

            POWER -> {
                stroke.strokeWidth = 8f
                c.drawArc(RectF(18f, 22f, 82f, 86f), -60f, 300f, false, stroke)
                val bar = Path()
                bar.moveTo(50f, 12f)
                bar.lineTo(50f, 46f)
                c.drawPath(bar, stroke)
            }

            GEAR -> {
                val p = Path()
                val tooth = Path()
                tooth.addRoundRect(RectF(43f, 6f, 57f, 32f), 3f, 3f, Path.Direction.CW)
                val m = Matrix()
                for (i in 0 until 8) {
                    m.setRotate(i * 45f, 50f, 50f)
                    val t = Path(tooth)
                    t.transform(m)
                    p.addPath(t)
                }
                p.addCircle(50f, 50f, 27f, Path.Direction.CW)
                c.drawPath(p, fill)
                c.drawCircle(50f, 50f, 12f, clear)
            }

            SEARCH -> {
                stroke.strokeWidth = 8f
                c.drawCircle(44f, 42f, 26f, stroke)
                val handle = Path()
                handle.moveTo(63f, 61f)
                handle.lineTo(84f, 82f)
                c.drawPath(handle, stroke)
            }

            BACK -> {
                stroke.strokeWidth = 10f
                val p = Path()
                p.moveTo(62f, 24f)
                p.lineTo(36f, 50f)
                p.lineTo(62f, 76f)
                c.drawPath(p, stroke)
            }

            FORWARD -> {
                stroke.strokeWidth = 10f
                val p = Path()
                p.moveTo(38f, 24f)
                p.lineTo(64f, 50f)
                p.lineTo(38f, 76f)
                c.drawPath(p, stroke)
            }

            UP -> {
                stroke.strokeWidth = 10f
                val p = Path()
                p.moveTo(24f, 62f)
                p.lineTo(50f, 36f)
                p.lineTo(76f, 62f)
                c.drawPath(p, stroke)
            }

            DOWN -> {
                stroke.strokeWidth = 10f
                val p = Path()
                p.moveTo(24f, 38f)
                p.lineTo(50f, 64f)
                p.lineTo(76f, 38f)
                c.drawPath(p, stroke)
            }

            SWIPE -> {
                stroke.strokeWidth = 7f
                val shafts = Path()
                shafts.moveTo(50f, 26f)
                shafts.lineTo(50f, 74f)
                shafts.moveTo(26f, 50f)
                shafts.lineTo(74f, 50f)
                c.drawPath(shafts, stroke)

                val head = Path()
                head.moveTo(50f, 8f)
                head.lineTo(61f, 26f)
                head.lineTo(39f, 26f)
                head.close()
                val heads = Path()
                val m = Matrix()
                for (i in 0 until 4) {
                    m.setRotate(i * 90f, 50f, 50f)
                    val h = Path(head)
                    h.transform(m)
                    heads.addPath(h)
                }
                c.drawPath(heads, fill)
            }

            TOUCH -> {
                stroke.strokeWidth = 7f
                c.drawCircle(50f, 50f, 13f, fill)
                // two pairs of ripples, open at the sides, like a tap indicator
                c.drawArc(RectF(24f, 24f, 76f, 76f), -55f, 110f, false, stroke)
                c.drawArc(RectF(24f, 24f, 76f, 76f), 125f, 110f, false, stroke)
                c.drawArc(RectF(8f, 8f, 92f, 92f), -45f, 90f, false, stroke)
                c.drawArc(RectF(8f, 8f, 92f, 92f), 135f, 90f, false, stroke)
            }

            PLUS -> {
                stroke.strokeWidth = 10f
                val p = Path()
                p.moveTo(50f, 20f)
                p.lineTo(50f, 80f)
                p.moveTo(20f, 50f)
                p.lineTo(80f, 50f)
                c.drawPath(p, stroke)
            }

            HASH -> {
                stroke.strokeWidth = 9f
                val p = Path()
                // The two uprights lean, the way the character does.
                p.moveTo(42f, 16f)
                p.lineTo(32f, 84f)
                p.moveTo(72f, 16f)
                p.lineTo(62f, 84f)
                p.moveTo(18f, 38f)
                p.lineTo(86f, 38f)
                p.moveTo(14f, 62f)
                p.lineTo(82f, 62f)
                c.drawPath(p, stroke)
            }

            TOGGLE_ON, TOGGLE_OFF -> {
                stroke.strokeWidth = 6f
                c.drawRoundRect(RectF(12f, 34f, 88f, 66f), 16f, 16f, stroke)
                c.drawCircle(if (key == TOGGLE_ON) 70f else 30f, 50f, 11f, fill)
            }

            else -> {
                stroke.strokeWidth = 7f
                c.drawRoundRect(RectF(20f, 20f, 80f, 80f), 10f, 10f, stroke)
            }
        }
    }

    private fun person(c: Canvas, cx: Float, cy: Float, k: Float, paint: Paint) {
        val saved = c.save()
        c.translate(cx, cy)
        c.scale(k, k)
        c.drawCircle(0f, -20f, 14f, paint)
        val body = Path()
        body.moveTo(-30f, 34f)
        body.cubicTo(-30f, 6f, -16f, -2f, 0f, -2f)
        body.cubicTo(16f, -2f, 30f, 6f, 30f, 34f)
        body.close()
        c.drawPath(body, paint)
        c.restoreToCount(saved)
    }
}
