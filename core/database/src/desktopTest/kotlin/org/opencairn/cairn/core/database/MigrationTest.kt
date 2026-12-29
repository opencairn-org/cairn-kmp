package org.opencairn.cairn.core.database

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.io.File
import java.nio.file.Files
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MigrationTest {
    /** A database file as release 0.1.x left it: the committed version 1 schema with `user_version` 1. */
    private fun versionOneFile(): File {
        val dir = Files.createTempDirectory("cairn-migration").toFile()
        val file = File(dir, "cairn.db")
        File("src/commonMain/sqldelight/schema/1.db").copyTo(file)
        JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}").use { driver ->
            driver.execute(null, "INSERT INTO snapshot(account, key, bytes, fetched_at) VALUES ('a', 'k', x'01', 1)", 0)
            driver.execute(null, "PRAGMA user_version = 1", 0)
        }
        return file
    }

    @Test
    fun versionOneDatabaseGainsAppSettingsAndKeepsItsData() {
        val file = versionOneFile()
        val db = CairnDb(DatabaseDriverFactory(file.parentFile).create(file.name))
        assertEquals(
            1,
            db.cacheQueries
                .snapshotByKey("a", "k")
                .executeAsOne()
                .bytes.size,
        )
        assertNull(db.settingsQueries.byKey("update.enabled").executeAsOneOrNull())
        db.settingsQueries.put("update.enabled", "false")
        assertEquals("false", db.settingsQueries.byKey("update.enabled").executeAsOne())
    }

    @Test
    fun versionOneDatabaseGainsTheRecordingTables() {
        val file = versionOneFile()
        val db = CairnDb(DatabaseDriverFactory(file.parentFile).create(file.name))
        val recordings = db.recordingQueries
        assertNull(recordings.activeRecording().executeAsOneOrNull())
        recordings.insertRecording("r1", "a", 1_000, "transition,ride")
        recordings.insertEvent("r1", 0, "START", 1_000, "swim")
        recordings.insertPoint("r1", 1_500, 47.0, 8.0, null, 1.2, 4.0, 0.0, 140, null, null)
        assertEquals("transition,ride", recordings.activeRecording().executeAsOne().plan)
        assertEquals(1, recordings.pointsOf("r1").executeAsList().size)
        recordings.finishRecording(byteArrayOf(1, 2), "swim", 12.5, 9_000, "Morning swim", "r1")
        assertNull(recordings.activeRecording().executeAsOneOrNull())
        assertEquals(12.5, recordings.pendingRecordings("a").executeAsOne().distance_m)
        assertEquals("Morning swim", recordings.fitOf("r1").executeAsOne().title)
        // Looked over first: not yet among those that are sent.
        recordings.reviewRecording("r1")
        assertEquals("r1", recordings.recordingInReview().executeAsOne().id)
        assertNull(recordings.pendingRecordings("a").executeAsOneOrNull())
    }

    @Test
    fun freshDatabaseIsCreatedAtTheCurrentVersion() {
        val dir = Files.createTempDirectory("cairn-fresh").toFile()
        val db = CairnDb(DatabaseDriverFactory(dir).create("cairn.db"))
        db.settingsQueries.put("k", "v")
        db.settingsQueries.remove("k")
        assertNull(db.settingsQueries.byKey("k").executeAsOneOrNull())
        assertEquals(5L, CairnDb.Schema.version)
    }
}
