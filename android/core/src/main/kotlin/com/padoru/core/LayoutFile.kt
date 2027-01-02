package com.padoru.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * A layout as a file of its own, to keep it or to use it on another phone, with the macros that it starts. It can come from
 * anyone, so nothing in it is trusted.
 */
object LayoutFile {
    sealed interface Result

    data class Content(val layout: Profile, val macros: List<Macro>) : Result {
        /** @param ids What the macros are called on this phone, by their id in the file. See [Macros.adopt]. */
        fun layoutWith(ids: Map<String, String>) = layout.copy(starts = layout.starts.map { it.copy(macro = ids[it.macro] ?: it.macro) })

        /** Whether [here] does exactly the same, so that there's nothing to import. */
        fun isSame(here: Profile, macros: Macros) = macros.known(this.macros).let { it.size == this.macros.size && layoutWith(it) == here }
    }

    enum class Problem : Result { TOO_LARGE, NEWER, UNKNOWN }

    /** Far more than any layout needs, and no problem for an old phone. */
    const val MOST_BYTES = 5 * 1024 * 1024
    private const val KIND = "Padoru layout"
    private const val VERSION = 1

    /**
     * How every file starts, also those of later versions, whatever comes behind it. Then this one can say "update Padoru", even if it
     * can't read the rest or the file is larger.
     */
    private const val START = "{\"kind\":\"$KIND\",\"version\":"
    private val LATER = Regex("^" + Regex.escape(START) + "(\\d{1,9})[,}]")

    fun nameOf(layout: Profile) = layout.name.map { if (it in "\\/:*?\"<>|" || it.isISOControl()) '_' else it }.joinToString("").trim('.', ' ').ifEmpty { "Layout" } + ".padoru"

    /** @param macros All of the user's, by id. */
    fun write(layout: Profile, macros: Map<String, Macro>): String {
        val own = layout.starts.map { it.macro }.distinct().mapNotNull(macros::get)
        return "$START$VERSION,\"layout\":${ProfileFile.write(layout)},\"macros\":${own.joinToString(",", "[", "]", transform = MacroFile::write)}}"
    }

    fun read(bytes: ByteArray): Result =
        if (isLater(bytes)) Problem.NEWER
        else if (bytes.size > MOST_BYTES) Problem.TOO_LARGE
        else try {
            val from = JSONObject(String(bytes))
            require(from.getString("kind") == KIND)
            if (isNewer(from, VERSION)) Problem.NEWER else content(from.getJSONObject("layout"), from.getJSONArray("macros"))
        } catch (_: JSONException) {
            Problem.UNKNOWN
        } catch (_: IllegalArgumentException) {
            Problem.UNKNOWN
        } catch (_: StackOverflowError) {
            Problem.UNKNOWN // Thousands of brackets in each other. Older versions of Android don't count them.
        } catch (_: OutOfMemoryError) {
            Problem.TOO_LARGE
        }

    private fun content(layout: JSONObject, all: JSONArray): Result {
        require(all.length() <= Macros.MOST)
        val macros = List(all.length()) { all.getJSONObject(it) }
        if (isNewer(layout, ProfileFile.VERSION) || macros.any { isNewer(it, MacroFile.VERSION) }) return Problem.NEWER
        val own = macros.map { requireNotNull(MacroFile.read(it.toString())) }.map { it.copy(name = plain(it.name, "Macro")) }
        val ids = own.map { it.id }.toSet()
        require(ids.size == own.size)
        val profile = requireNotNull(ProfileFile.read(layout.toString()))
        // One that isn't in the file could be a different one on this phone.
        return Content(profile.copy(name = plain(profile.name, "Layout"), starts = profile.starts.filter { it.macro in ids }), own)
    }

    private fun isLater(bytes: ByteArray) =
        LATER.find(String(bytes, 0, minOf(bytes.size, 100), Charsets.ISO_8859_1))?.let { it.groupValues[1].toInt() > VERSION } ?: false

    private fun isNewer(from: JSONObject, known: Int) = from.getInt("version").also { require(it > 0) } > known

    private fun plain(name: String, otherwise: String) = cleanName(name.map { if (it.isISOControl()) ' ' else it }.joinToString(""), otherwise)
}
