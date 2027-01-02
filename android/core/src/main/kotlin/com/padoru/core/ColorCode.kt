package com.padoru.core

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A colour as it's written elsewhere, so that it can be copied from there.
 *
 * @property color Without see-through.
 * @property opacity In percent. Null if it isn't in the text.
 */
data class ColorCode(val color: Int, val opacity: Int? = null) {
    companion object {
        private val HEX = Regex("(?:#|0x)?([0-9a-f]{3}|[0-9a-f]{6}|[0-9a-f]{8})")
        private val NUMBERS = Regex("(rgba?|hsla?|hsv|hsb)?\\s*\\(?\\s*([0-9.]+%?°?(?:[\\s,/]+[0-9.]+%?){2,3})\\s*\\)?")

        fun write(color: Int) = "#" + Integer.toHexString(color and 0xFFFFFF).uppercase().padStart(6, '0')

        /** Hex as #RGB, #RRGGBB or #RRGGBBAA, or numbers as RGB, HSL or HSV. Without a name, numbers are RGB. Null if it's nothing of that. */
        fun read(text: String): ColorCode? {
            val clean = text.trim().lowercase()
            HEX.matchEntire(clean)?.let { return hex(it.groupValues[1]) }
            val (kind, all) = (NUMBERS.matchEntire(clean) ?: return null).destructured
            val parts = all.replace("°", "").split(Regex("[\\s,/]+"))
            val numbers = parts.map { it.removeSuffix("%").toDoubleOrNull() ?: return null }
            val opacity = if (parts.size == 4) (if (parts[3].endsWith("%")) numbers[3] else numbers[3] * 100).also { if (it > 100) return null }.roundToInt() else null
            val (a, b, c) = numbers
            if (kind.startsWith("h")) {
                if (a > 360 || b > 100 || c > 100) return null
                return ColorCode(if (kind.startsWith("hsl")) hsl(a, b / 100, c / 100) else hsv(a, b / 100, c / 100), opacity)
            }
            val rgb = numbers.take(3).zip(parts) { number, part -> if (part.endsWith("%")) number * 2.55 else number }
            if (rgb.any { it > 255.1 }) return null
            return ColorCode(rgb(rgb[0], rgb[1], rgb[2]), opacity)
        }

        private fun hex(digits: String): ColorCode {
            val full = if (digits.length == 3) digits.map { "$it$it" }.joinToString("") else digits
            return ColorCode(full.take(6).toInt(16) or BLACK, full.drop(6).takeIf { it.isNotEmpty() }?.let { (it.toInt(16) / 2.55).roundToInt() })
        }

        private fun rgb(r: Double, g: Double, b: Double) = BLACK or (r.roundToInt().coerceAtMost(255) shl 16) or (g.roundToInt().coerceAtMost(255) shl 8) or b.roundToInt().coerceAtMost(255)

        private fun hsl(h: Double, s: Double, l: Double): Int = ((1 - abs(2 * l - 1)) * s).let { strength -> wheel(h, strength, l - strength / 2) }

        private fun hsv(h: Double, s: Double, v: Double): Int = wheel(h, v * s, v - v * s)

        /** @param least What all three parts have. */
        private fun wheel(h: Double, strength: Double, least: Double): Int {
            val at = h % 360 / 60
            val second = strength * (1 - abs(at % 2 - 1))
            val (r, g, b) = when (at.toInt()) {
                0 -> Triple(strength, second, 0.0)
                1 -> Triple(second, strength, 0.0)
                2 -> Triple(0.0, strength, second)
                3 -> Triple(0.0, second, strength)
                4 -> Triple(second, 0.0, strength)
                else -> Triple(strength, 0.0, second)
            }
            return rgb((r + least) * 255, (g + least) * 255, (b + least) * 255)
        }

        private const val BLACK = 0xFF000000.toInt()
    }
}
