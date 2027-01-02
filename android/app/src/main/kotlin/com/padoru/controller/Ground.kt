package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import com.padoru.core.Box
import com.padoru.core.Control
import com.padoru.core.Look
import com.padoru.core.Shades
import com.padoru.core.Skin
import com.padoru.core.Steering

fun shadesOf(context: Context) = Shades(
    context.getColor(R.color.background), context.getColor(R.color.raised), context.getColor(R.color.fill), context.getColor(R.color.key),
    context.getColor(R.color.well), context.getColor(R.color.knob), context.getColor(R.color.ring), context.getColor(R.color.text),
)

/** How large the inner circle of a stick is, compared to all of it. */
const val KNOB = 0.52f

/** What its own picture fills: only the inner circle of a stick. */
fun Control.inside() = if (usedAs == Steering.STICK) (halfWidth * KNOB).let { Box(cx - it, cy - it, cx + it, cy + it) } else box()

fun Control.box() = Box(cx - halfWidth, cy - halfHeight, cx + halfWidth, cy + halfHeight)

/** What's behind all buttons, and which greys can be seen on it. */
class Ground(private val context: Context) {
    private val pictures = (context.applicationContext as PadoruApp).pictures
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val all = RectF()

    /** The colours of the app, and the same for when it's dark or light, whatever it is now. */
    private val own = shadesOf(context)
    private val dark by lazy { contextFor(Configuration.UI_MODE_NIGHT_YES) }
    private val light by lazy { contextFor(Configuration.UI_MODE_NIGHT_NO) }
    private val darkShades by lazy { shadesOf(dark) }
    private val lightShades by lazy { shadesOf(light) }

    private fun contextFor(night: Int) = context.createConfigurationContext(Configuration(context.resources.configuration).apply {
        uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or night
    })

    /** Kept while it's needed, or it would be loaded again and again. */
    private var shown: Pictures.Loaded? = null

    /** Null if there's none, or not yet. */
    private fun pictureOf(look: Look) = (if (look.ground == Look.PICTURE) pictures.find(look.groundPicture?.id) else null).also { shown = it }

    private fun colorOf(look: Look) = if (look.ground == Look.PICTURE) look.groundPicture?.rest ?: Look.BLACK else look.ground?.takeIf(Look::isColor) ?: own.background

    /** What's seen all over [part] of a screen of this size. */
    private fun colorsAt(look: Look, width: Float, height: Float, part: Box): IntArray {
        val behind = colorOf(look)
        val picture = pictureOf(look) ?: return intArrayOf(behind)
        return picture.colors(look.groundPicture!!.on(Box(0f, 0f, width, height), picture.width, picture.height), part, behind, look.groundOpacity)
    }

    /** The same from afar. */
    private fun colorAt(look: Look, width: Float, height: Float, part: Box) = Look.average(colorsAt(look, width, height, part))

    private fun isDark(color: Int) = Look.blackOrWhite(color) == Look.WHITE

    fun shadesAt(look: Look, width: Float, height: Float, part: Box): Shades {
        if (look.ground == null) return own
        val parts = colorsAt(look, width, height, part)
        val color = Look.average(parts)
        // The same greys for all buttons, even if some are on a darker part of the picture.
        val all = if (look.ground == Look.PICTURE) colorAt(look, width, height, Box(0f, 0f, width, height)) else color
        return (if (isDark(all)) darkShades else lightShades).on(color, parts.takeIf { look.ground == Look.PICTURE })
    }

    /** Where to get colours from for what isn't a button. */
    fun contextAt(look: Look, width: Float, height: Float, part: Box) = if (look.ground == null) context else if (isDark(colorAt(look, width, height, part))) dark else light

    /** With what's around it and in it. */
    fun skinOf(layout: Look, c: Control, width: Float, height: Float): Pair<Skin, Shades> {
        val shades = shadesAt(layout, width, height, c.box())
        val picture = c.look.picture.takeIf { c.look.fill == Look.PICTURE }
        val box = c.inside()
        val seen = pictures.find(picture?.id)?.let { it.colors(picture!!.on(box, it.width, it.height), box, picture.rest ?: shades.background) }
        return c.look.skin(c.action, shades, seen) to shades
    }

    fun draw(canvas: Canvas, look: Look, width: Float, height: Float) {
        if (look.ground == null) return
        canvas.drawColor(colorOf(look))
        val picture = pictureOf(look) ?: return
        look.groundPicture!!.on(Box(0f, 0f, width, height), picture.width, picture.height).let { all.set(it.left, it.top, it.right, it.bottom) }
        paint.alpha = look.groundOpacity * 255 / 100
        canvas.drawBitmap(picture.bitmap, null, all, paint)
    }
}

/** Only what's behind a layout, for where something else has to be between that and the buttons. */
@SuppressLint("ViewConstructor")
class GroundView(context: Context) : View(context) {
    private val ground = Ground(context)
    private val pictures = (context.applicationContext as PadoruApp).pictures
    private val onPicture: () -> Unit = { invalidate() }
    var look = Look.USUAL
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        pictures.listen(onPicture)
    }

    override fun onDetachedFromWindow() {
        pictures.forget(onPicture)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) = ground.draw(canvas, look, width.toFloat(), height.toFloat())
}
