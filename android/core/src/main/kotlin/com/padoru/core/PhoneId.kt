package com.padoru.core

import java.security.MessageDigest

/**
 * This phone's id for PCs, made from Android's own, so it's the same after reinstalling the app. Null if that can't tell
 * phones apart: some have none, and some old ones share a well-known one.
 */
fun phoneIdOf(androidId: String?): String? {
    val id = androidId?.trim()?.lowercase().orEmpty()
    if (id.length < 8 || id.toSet().size <= 2 || id == SHARED_ID || id == "unknown") return null
    return MessageDigest.getInstance("SHA-256").digest("padoru:$id".toByteArray()).copyOf(8).toHex()
}

private const val SHARED_ID = "9774d56d682e549c"
