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
    fun save(profile: Profile) {
        require(ProfileFile.isId(profile.id))
        val file = fileOf(profile.id)
        val new = File(file.parentFile, "profile.tmp")
        Files.createDirectories(file.parentFile!!.toPath())
        FileOutputStream(new).use {
            it.write(ProfileFile.write(profile).toByteArray())
            it.fd.sync()
        }
        replace(new, file)
    }

    /** By name. Leaves out what doesn't open. */
    @Synchronized
    fun all(): List<Profile> {
        val saved = folder.list().orEmpty().filter { ProfileFile.isId(it) }.mapNotNull {
            try { read(it) } catch (_: IOException) { null }
        }
        return (if (saved.any { it.id == Presets.STANDARD.id }) saved else saved + Presets.STANDARD).sortedBy { it.name.lowercase() }
    }

    private fun read(id: String): Profile? = ProfileFile.read(fileOf(id).readText())?.takeIf { it.id == id }

    private fun fileOf(id: String) = File(File(folder, id), "profile.json")

    private fun replace(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
