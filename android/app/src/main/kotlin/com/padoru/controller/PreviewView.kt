package com.padoru.controller

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.padoru.core.Action
import com.padoru.core.Area
import com.padoru.core.Control
import com.padoru.core.Corners
import com.padoru.core.LightsSize
import com.padoru.core.LightsStyle
import com.padoru.core.Look
import com.padoru.core.Profile
import com.padoru.core.Steering
import com.padoru.core.hasLetter
import java.io.ByteArrayOutputStream

/** A small drawing of a layout, so that two with the same name can be told apart. */
class PreviewView(context: Context) : View(context) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val soft = context.getColor(R.color.soft)
    private val cross = Path()
    private val upright = Path()
    private val frame = Path()
    private val ground = Ground(context)
    private val pictures = (context.applicationContext as PadoruApp).pictures
    private val onPicture: () -> Unit = { invalidate() }
    private var profile: Profile? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        pictures.listen(onPicture)
    }

    override fun onDetachedFromWindow() {
        pictures.forget(onPicture)
        super.onDetachedFromWindow()
    }

    fun show(new: Profile) {
        if (new == profile) return
        profile = new
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val profile = profile ?: return
        val edge = line.strokeWidth
        val area = Area(width - 2 * edge, height - 2 * edge)
        val unit = Profile.unit(area.width, area.height)
        val lights = profile.lights(area, profile.lightsStyle.let { LightsSize(it.width / 2 * unit, (it.height / 2 + 4) * unit, it.top * unit) })
        val controls = profile.layout(edge, edge, area.width, area.height).controls
        val hasFrame = controls.isEmpty() || profile.look.ground != null
        canvas.save()
        if (hasFrame) canvas.clipPath(frame.apply { rewind(); addRoundRect(edge, edge, width - edge, height - edge, 6 * edge, 6 * edge, Path.Direction.CW) })
        ground.draw(canvas, profile.look, width.toFloat(), height.toFloat())
        val grey = ground.contextAt(profile.look, area.width, area.height, lights.box()).getColor(if (profile.look.ground == Look.PICTURE) R.color.text else R.color.soft)
        fill.color = grey
        line.color = grey
        val (apart, size) = when (profile.lightsStyle) {
            LightsStyle.DOTS -> 7 to 1.5f
            LightsStyle.DOT, LightsStyle.LABEL -> 0 to 2f
            else -> 11 to 2.5f
        }
        for (i in -1..1) canvas.drawCircle(edge + lights.cx + i * apart * unit, edge + lights.cy - 4 * unit, size * unit, fill)
        canvas.drawLine(edge + lights.cx - lights.halfWidth / 2, edge + lights.cy + 5 * unit, edge + lights.cx + lights.halfWidth / 2, edge + lights.cy + 5 * unit, line) // The message.
        for (c in controls) {
            val skin = ground.skinOf(profile.look, c.copy(cx = c.cx - edge, cy = c.cy - edge), area.width, area.height).first
            val colours = if (c.usedAs == Steering.STICK) skin.base else skin.up
            val own = if (skin.up.hasPicture) skin.behind else if (c.usedAs == Steering.STICK) skin.knob.fill.takeIf { c.look.fill != null } else skin.up.fill
            val inside = if (c.usedAs == Steering.STICK) colours.fill ?: own else own
            inside?.let { draw(canvas, c, fill.apply { color = it }) }
            colours.outline?.let { draw(canvas, c, line.apply { color = it }) }
            // Too small for letters, but not for their colours.
            if (c.action.hasLetter && c.look.letterColor in Look.PRESETS && c.action in Look.FACE) canvas.drawCircle(c.cx, c.cy, c.halfWidth * 0.5f, fill.apply { color = skin.up.letter })
        }
        canvas.restore()
        if (hasFrame) canvas.drawRoundRect(edge, edge, width - edge, height - edge, 6 * edge, 6 * edge, line.apply { color = soft })
    }

    private fun draw(canvas: Canvas, c: Control, paint: Paint) {
        if (c.usedAs == Steering.CROSS) {
            val arm = c.halfWidth * 0.33f
            cross.rewind()
            cross.addRect(c.cx - c.halfWidth, c.cy - arm, c.cx + c.halfWidth, c.cy + arm, Path.Direction.CW)
            upright.rewind()
            upright.addRect(c.cx - arm, c.cy - c.halfHeight, c.cx + arm, c.cy + c.halfHeight, Path.Direction.CW)
            cross.op(upright, Path.Op.UNION)
            canvas.drawPath(cross, paint)
        } else if (c.round) canvas.drawOval(c.cx - c.halfWidth, c.cy - c.halfHeight, c.cx + c.halfWidth, c.cy + c.halfHeight, paint)
        else {
            val round = minOf(c.halfWidth, c.halfHeight) * if (c.corners == Corners.SMALL) 0.35f else 1f
            canvas.drawRoundRect(c.cx - c.halfWidth, c.cy - c.halfHeight, c.cx + c.halfWidth, c.cy + c.halfHeight, round, round, paint)
        }
    }

    companion object {
        // In dp, as a row shows it.
        const val WIDTH = 88
        const val HEIGHT = 40
    }
}

/** The same as on the layout page, in "Dark" and in "Light", for the PC app's page. Its pictures have to be loaded. */
fun previewsOf(context: Context, layout: Profile): Map<String, ByteArray> = mapOf("Dark" to Configuration.UI_MODE_NIGHT_YES, "Light" to Configuration.UI_MODE_NIGHT_NO).mapValues { (_, night) ->
    val view = PreviewView(context.createConfigurationContext(Configuration(context.resources.configuration).apply { uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or night }))
    val dp = context.resources.displayMetrics.density
    view.show(layout)
    view.layout(0, 0, (PreviewView.WIDTH * dp).toInt(), (PreviewView.HEIGHT * dp).toInt())
    // Larger than it's shown, for screens where everything is larger.
    val bitmap = Bitmap.createBitmap(PreviewView.WIDTH * 4, PreviewView.HEIGHT * 4, Bitmap.Config.ARGB_8888)
    Canvas(bitmap).let { it.scale(bitmap.width / view.width.toFloat(), bitmap.height / view.height.toFloat()); view.draw(it) }
    ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}
