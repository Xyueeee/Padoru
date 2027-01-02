package com.padoru.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Base64

/**
 * A layout as a file of its own, to keep it or to use it on another phone, with the macros that it starts. It can come from
 * anyone, so nothing in it is trusted.
 */
object LayoutFile {
    sealed interface Result

    /** @property pictures By id. One that isn't there, or isn't what it says it is, is only missing. The same for [fonts]. */
    data class Content(val layout: Profile, val macros: List<Macro>, val pictures: Map<String, ByteArray> = emptyMap(), val fonts: Map<String, ByteArray> = emptyMap()) : Result {
        /** @param ids What the macros are called on this phone, by their id in the file. See [Macros.adopt]. */
        fun layoutWith(ids: Map<String, String>) = layout.copy(starts = layout.starts.map { it.copy(macro = ids[it.macro] ?: it.macro) })

        /** Whether [here] does exactly the same, so that there's nothing to import. */
        fun isSame(here: Profile, macros: Macros) = macros.known(this.macros).let { it.size == this.macros.size && layoutWith(it) == here }
    }

    enum class Problem : Result { TOO_LARGE, NEWER, UNKNOWN }

    /** Far more than any layout needs, and no problem for an old phone. */
    const val MOST_BYTES = 40 * 1024 * 1024
    private const val KIND = "Padoru layout"
    private const val VERSION = 2

    /**
     * How every file starts, also those of later versions, whatever comes behind it. Then this one can say "update Padoru", even if it
     * can't read the rest or the file is larger.
     */
    private const val START = "{\"kind\":\"$KIND\",\"version\":"
    private val LATER = Regex("^" + Regex.escape(START) + "(\\d{1,9})[,}]")

    fun nameOf(layout: Profile) = layout.name.map { if (it in "\\/:*?\"<>|" || it.isISOControl()) '_' else it }.joinToString("").trim('.', ' ').ifEmpty { "Layout" } + ".padoru"

    /**
     * Throws [TooLarge] if its pictures and fonts are more than [read] takes.
     *
     * @param macros All of the user's, by id.
     * @param pictureOf Gets the file of a picture, or null if it's gone.
     * @param fontOf The same for the file of a font.
     * @param previews What it looks like in "Dark" and in "Light", as pictures. Only for the PC app to show, so [read] leaves them out.
     */
    fun write(layout: Profile, macros: Map<String, Macro>, previews: Map<String, ByteArray> = emptyMap(), fontOf: (String) -> ByteArray? = { null }, pictureOf: (String) -> ByteArray? = { null }): String {
        var left = MOST_BYTES
        // Before they're put together, as an old phone could run out of memory.
        fun fitting(fileOf: (String) -> ByteArray?): (String) -> ByteArray? = { id -> fileOf(id)?.also { left -= it.size / 3 * 4; if (left < 0) throw TooLarge() } }
        val own = layout.starts.map { it.macro }.distinct().mapNotNull(macros::get)
        return "$START${ProfileFile.versionOf(layout)},\"layout\":${ProfileFile.write(layout)},\"macros\":${own.joinToString(",", "[", "]", transform = MacroFile::write)}${previews.entries.joinToString("") { (name, file) -> ",\"preview$name\":${text(file)}" }}${files("pictures", layout.pictures, fitting(pictureOf))}${files("fonts", layout.fonts, fitting(fontOf))}}"
    }

    /** What [write] made, as it's saved. Throws [TooLarge] if [read] would refuse it. */
    fun bytesOf(text: String): ByteArray = text.toByteArray().also { if (it.size > MOST_BYTES) throw TooLarge() }

    class TooLarge : IOException("too large")

    /** Without any, the file is as small as it always was. */
    private fun files(name: String, ids: Set<String>, fileOf: (String) -> ByteArray?): String {
        val all = ids.mapNotNull { id -> fileOf(id)?.let { "\"$id\":${text(it)}" } }
        return if (all.isEmpty()) "" else all.joinToString(",", ",\"$name\":{", "}")
    }

    private fun text(file: ByteArray) = "\"${Base64.getEncoder().encodeToString(file)}\""

    fun read(bytes: ByteArray): Result =
        if (isLater(bytes)) Problem.NEWER
        else if (bytes.size > MOST_BYTES) Problem.TOO_LARGE
        else try {
            val from = JSONObject(String(bytes))
            require(from.getString("kind") == KIND)
            if (isNewer(from, VERSION)) Problem.NEWER else content(from.getJSONObject("layout"), from.getJSONArray("macros"), from.optJSONObject("pictures"), from.optJSONObject("fonts"))
        } catch (_: JSONException) {
            Problem.UNKNOWN
        } catch (_: IllegalArgumentException) {
            Problem.UNKNOWN
        } catch (_: StackOverflowError) {
            Problem.UNKNOWN // Thousands of brackets in each other. Older versions of Android don't count them.
        } catch (_: OutOfMemoryError) {
            Problem.TOO_LARGE
        }

    private fun content(layout: JSONObject, all: JSONArray, pictures: JSONObject?, fonts: JSONObject?): Result {
        require(all.length() <= Macros.MOST)
        val macros = List(all.length()) { all.getJSONObject(it) }
        if (isNewer(layout, ProfileFile.VERSION) || macros.any { isNewer(it, MacroFile.VERSION) }) return Problem.NEWER
        val own = macros.map { requireNotNull(MacroFile.read(it.toString())) }.map { it.copy(name = plain(it.name, "Macro")) }
        val ids = own.map { it.id }.toSet()
        require(ids.size == own.size)
        val profile = requireNotNull(ProfileFile.read(layout.toString()))
        // One that isn't in the file could be a different one on this phone.
        return Content(profile.copy(name = plain(profile.name, "Layout"), starts = profile.starts.filter { it.macro in ids }), own, filesIn(pictures, profile.pictures, Picture.MOST_BYTES), filesIn(fonts, profile.fonts, Font.MOST_BYTES))
    }

    private fun filesIn(all: JSONObject?, ids: Set<String>, most: Int) = ids.mapNotNull { id -> fileIn(all, id, most)?.let { id to it } }.toMap()

    private fun fileIn(all: JSONObject?, id: String, most: Int): ByteArray? {
        val text = all?.optString(id, "").orEmpty()
        if (text.isEmpty() || text.length > most * 2) return null
        return try { Base64.getDecoder().decode(text).takeIf { it.size <= most && Picture.idOf(it) == id } } catch (_: IllegalArgumentException) { null }
    }

    private fun isLater(bytes: ByteArray) =
        LATER.find(String(bytes, 0, minOf(bytes.size, 100), Charsets.ISO_8859_1))?.let { it.groupValues[1].toInt() > VERSION } ?: false

    private fun isNewer(from: JSONObject, known: Int) = from.getInt("version").also { require(it > 0) } > known

    private fun plain(name: String, otherwise: String) = cleanName(name.map { if (it.isISOControl()) ' ' else it }.joinToString(""), otherwise)
}
