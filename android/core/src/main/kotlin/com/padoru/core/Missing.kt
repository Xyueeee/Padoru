package com.padoru.core

/** What a mode needs on the PC that isn't there. */
enum class Missing {
    /** Padoru.exe wasn't found. It can still be there, for example if a guest network keeps the two apart. */
    PC_APP,

    /** Padoru.exe said that it has no administrator rights. */
    ADMIN,
}

/** Null if nothing is missing, as far as this phone can tell. */
fun missingFor(mode: Mode, isPcAppMissing: Boolean, isAdminMissing: Boolean): Missing? = when {
    mode == Mode.AUTOMATIC || mode == Mode.PLAIN -> null // Both work with the phone's own gamepad.
    isPcAppMissing -> Missing.PC_APP
    isAdminMissing && mode == Mode.WINUSB -> Missing.ADMIN
    else -> null
}

/** Notices that Padoru.exe isn't there. Not at once, as looking for it takes a moment. */
class PcAppWatch {
    private var silentMs: Long? = null

    /** @param isHeard Whether there's any sign of it now. Call this all the time. */
    fun isMissing(isHeard: Boolean, now: Long): Boolean {
        if (isHeard) silentMs = null
        else silentMs = silentMs ?: now
        return silentMs.let { it != null && now - it >= WAIT_MS }
    }

    /** Starts looking again. */
    fun reset() {
        silentMs = null
    }

    private companion object {
        const val WAIT_MS = 3_000L
    }
}
