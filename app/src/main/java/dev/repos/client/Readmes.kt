package dev.repos.client

import java.io.File
import java.io.IOException
import java.security.MessageDigest

/*
 * the last README of every repo that was opened, so that it is there at once the next time. they
 * can be from private repos, so signing out deletes them. folder is null in tests
 */
class Readmes(private val folder: File?) {
    // null when this repo was never opened before
    fun load(repo: String): String? = try {
        fileOf(repo)?.takeIf { it.exists() }?.readText()
    } catch (_: IOException) {
        null
    }

    fun save(repo: String, html: String) {
        try {
            folder?.mkdirs()
            fileOf(repo)?.writeText(html)
        } catch (_: IOException) {
            // a full phone only means that it is loaded again next time
            return
        }
    }

    fun clear() {
        folder?.deleteRecursively()
    }

    // names have slashes, and could be longer than a file name may be
    private fun fileOf(repo: String): File? {
        val hash = MessageDigest.getInstance("SHA-256").digest(repo.lowercase().encodeToByteArray())
        val name = hash.joinToString("") { "%02x".format(it) }

        return folder?.let { File(it, "$name.html") }
    }
}
