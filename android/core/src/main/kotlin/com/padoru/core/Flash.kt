package com.padoru.core

/**
 * Decides whether one button is lit, so that each press is long enough to see and apart from the next. Only for drawing: the
 * PC gets every press at once. The PC app's Flash.cs does the same in its tester.
 */
class Flash {
    private var isLit = false
    private var isDown = false
    private var waiting = 0 // Presses that weren't shown yet.
    private var sinceMs = Long.MIN_VALUE / 2 // When it last changed.

    /** False while it has to be drawn again, although nothing is touched. */
    val isSettled get() = isLit == isDown && waiting == 0

    /**
     * Call this for every picture. Returns whether it's lit.
     *
     * @param presses How often it was pressed since the last call.
     */
    fun update(isDown: Boolean, presses: Int, nowMs: Long): Boolean {
        val new = if (isDown && !this.isDown) presses.coerceAtLeast(1) else presses
        this.isDown = isDown
        waiting = (waiting + new).coerceAtMost(if (isLit) 1 else 2) // Or it would go on after fast ones.
        val passed = nowMs - sinceMs
        if (if (isLit) passed >= LIT_MS && (!isDown || waiting > 0) else passed >= DARK_MS && waiting > 0) {
            isLit = !isLit
            sinceMs = nowMs
            if (isLit) waiting--
        }
        return isLit
    }

    private companion object {
        const val LIT_MS = 50 // At least.
        const val DARK_MS = 30
    }
}
