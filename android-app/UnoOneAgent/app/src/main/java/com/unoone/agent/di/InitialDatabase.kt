package com.unoone.agent.di

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/**
 * Android may terminate the process between creating an empty database file and
 * writing its first page. Only a marked first creation is eligible to resume.
 * All nonempty stores and all transaction sidecars retain normal recovery rules.
 */
internal class InitialDatabase(private val db: File, private val key: File, private val sync: (File) -> Unit) {
    private val marker = File(key.parentFile, "creating-first-database")
    private fun absent(file: File) = Files.notExists(file.toPath(), NOFOLLOW_LINKS)
    private fun regular(file: File) = Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)

    fun begin() {
        check(absent(db) && regular(key))
        Files.createFile(marker.toPath())
        sync(marker.parentFile!!)
    }

    fun resumeIfEmpty() {
        if (!regular(marker) || !regular(key) || !regular(db) || Files.size(db.toPath()) != 0L) return
        if (listOf("-wal", "-shm", "-journal").any { !absent(File(db.path + it)) }) return
        val empty = File(db.parentFile, db.name + ".interrupted-empty")
        if (!absent(empty)) return
        // Preserve even the empty file. Never overwrite another attempt or touch a key.
        Files.move(db.toPath(), empty.toPath())
        sync(db.parentFile!!)
    }

    fun complete() {
        if (absent(marker)) return
        check(regular(marker) && regular(db) && Files.size(db.toPath()) >= 16L)
        Files.delete(marker.toPath())
        sync(marker.parentFile!!)
    }
}
