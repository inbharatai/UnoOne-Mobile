package com.unoone.agent.di

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InitialDatabaseTest {
    @get:Rule val tmp = TemporaryFolder()
    private val db get() = File(tmp.root, "test-store")
    private val key get() = File(tmp.root, "key")
    private val boot get() = InitialDatabase(db, key) {}

    @Test fun onlyTheInterruptedEmptyCreationCanResume() {
        key.writeText("wrapped")
        boot.begin()
        db.createNewFile()
        boot.resumeIfEmpty()
        assertFalse(db.exists())
        assertTrue(File(tmp.root, "test-store.interrupted-empty").isFile)
        assertEquals("wrapped", key.readText())
        db.writeBytes(ByteArray(4096))
        boot.complete()
        assertFalse(File(tmp.root, "creating-first-database").exists())
    }

    @Test fun existingEmptyFileNeverResumesWithoutMarker() {
        key.writeText("wrapped")
        db.createNewFile()
        boot.resumeIfEmpty()
        assertTrue(db.exists())
    }

    @Test fun nonemptyDataAndOrphanTransactionsRemainForRecovery() {
        key.writeText("wrapped")
        boot.begin()
        db.createNewFile()
        File(db.path + "-wal").writeText("pending")
        boot.resumeIfEmpty()
        assertTrue(db.exists())
        assertEquals("pending", File(db.path + "-wal").readText())
    }

    @Test fun incompleteNonemptyFileIsNotFresh() {
        key.writeText("wrapped")
        boot.begin()
        db.writeText("partial")
        boot.resumeIfEmpty()
        assertEquals("partial", db.readText())
    }
}
