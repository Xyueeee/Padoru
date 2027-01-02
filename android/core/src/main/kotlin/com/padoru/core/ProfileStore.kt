package com.padoru.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Keeps each profile in a folder of its own, named by its id. Can be used from any thread. */
class ProfileStore(private val folder: File) {

    /** Standard if there's no such profile. A damaged one is set aside, so that it can't stop the app and isn't lost. */
    @Synchronized
    fun open(id: String): Profile {
        if (!ProfileFile.isId(id)) return Presets.STANDARD
        val file = fileOf(id)
        try {
            if (!file.exists()) return Presets.STANDARD
            read(id)?.let { return it }
            replace(file, File(file.parentFile, "damaged.json"))
        } catch (_: IOException) {
            // It may well open the next time.
        }
        return Presets.STANDARD
    }

    /** Afterwards there's either the whole new one or, if something went wrong, still the old one. */
    @Synchronized
    @Throws(IOException::class)
    fun save(profile: Profile) = write(profile, fileOf(profile.id))

    private fun write(profile: Profile, file: File) {
        require(ProfileFile.isId(profile.id))
        writeWhole(file, ProfileFile.write(profile), "profile.tmp")
    }

    /** What [saveDraft] kept, or null if there's none. It isn't worth setting aside if it's damaged. */
    @Synchronized
    fun draft(id: String): Profile? = try { ProfileFile.read(draftOf(id).readText())?.takeIf { it.id == id } } catch (_: IOException) { null }

    /** @param profile Null to remove it. */
    @Synchronized
    @Throws(IOException::class)
    fun saveDraft(id: String, profile: Profile?) {
        require(ProfileFile.isId(id))
        if (profile != null) return write(profile, draftOf(id))
        Files.deleteIfExists(draftOf(id).toPath())
        val own = File(folder, id)
        if (own.list()?.isEmpty() == true) Files.deleteIfExists(own.toPath()) // It was a new one that was never saved.
    }

    @Synchronized
    @Throws(IOException::class)
    fun delete(id: String) {
        require(ProfileFile.isId(id))
        // Only what belongs to it. The profile goes first, so that it's gone even if the rest stays.
        for (name in listOf("profile.json", "draft.json", "damaged.json", "profile.tmp", "")) Files.deleteIfExists(File(File(folder, id), name).toPath())
    }

    /** Everything that [saveDraft] kept, also for those that were never saved themselves. */
    @Synchronized
    fun drafts(): List<Profile> = folder.list().orEmpty().filter { ProfileFile.isId(it) }.mapNotNull(::draft)

    /** Whether it was saved. */
    @Synchronized
    fun has(id: String) = ProfileFile.isId(id) && fileOf(id).exists()

    /** By name. Leaves out what doesn't open. Standard if there's nothing else. */
    @Synchronized
    fun all(): List<Profile> = saved().ifEmpty { listOf(Presets.STANDARD) }

    /** The same without that. */
    @Synchronized
    fun saved(): List<Profile> = folder.list().orEmpty().filter { ProfileFile.isId(it) }.mapNotNull {
        try { read(it) } catch (_: IOException) { null }
    }.sortedWith(Profiles.ORDER)

    private fun read(id: String): Profile? = ProfileFile.read(fileOf(id).readText())?.takeIf { it.id == id }

    private fun fileOf(id: String) = File(File(folder, id), "profile.json")

    private fun draftOf(id: String) = File(File(folder, id), "draft.json")
}

/** Afterwards there's either the whole new one or, if something went wrong, still the old one. */
internal fun writeWhole(file: File, text: String, temporary: String = "${file.name}.tmp") {
    val new = File(file.parentFile, temporary)
    Files.createDirectories(file.parentFile!!.toPath())
    FileOutputStream(new).use {
        it.write(text.toByteArray())
        it.fd.sync()
    }
    replace(new, file)
}

private fun replace(from: File, to: File) {
    Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}
