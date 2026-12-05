package com.hdemirbassmusic.music.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hdemirbassmusic.music.viewmodels.BackupDatabaseValidator
import com.hdemirbassmusic.music.viewmodels.NewerBackupSchemaException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class BackupDatabaseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun snapshotIncludesWalWritesAndIsIndependentOfLaterChanges() {
        val name = "backup-snapshot-test.db"
        context.deleteDatabase(name)
        val snapshot = File(context.cacheDir, "backup-snapshot-test-copy.db")
        val database = InternalDatabase.newInstance(context, name)
        try {
            val db = database.openHelper.writableDatabase
            db.execSQL("INSERT INTO song (id, title, duration, liked, totalPlayTime) VALUES ('snapshot', 'Before', 1, 1, 9)")
            DatabaseBackup.snapshot(db, snapshot)
            db.execSQL("UPDATE song SET title = 'After' WHERE id = 'snapshot'")
            SQLiteDatabase.openDatabase(snapshot.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { copy ->
                copy.rawQuery("SELECT title FROM song WHERE id = 'snapshot'", null).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("Before", cursor.getString(0))
                }
            }
        } finally {
            database.close()
            context.deleteDatabase(name)
            snapshot.delete()
        }
    }

    @Test
    fun checkpointRejectsAnActiveTransaction() {
        val name = "backup-transaction-test.db"
        context.deleteDatabase(name)
        val database = InternalDatabase.newInstance(context, name)
        try {
            val db = database.openHelper.writableDatabase
            db.beginTransactionNonExclusive()
            try {
                try {
                    DatabaseBackup.checkpoint(db)
                    fail("Checkpoint inside a transaction must fail")
                } catch (expected: IllegalStateException) {
                    assertTrue(expected.message.orEmpty().contains("transaction"))
                }
            } finally {
                db.endTransaction()
            }
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun stagedOlderBackupMigratesBeforeInstallation() {
        val name = "backup-older-test.db"
        context.deleteDatabase(name)
        try {
            val helper = MigrationTestHelper(instrumentation, InternalDatabase::class.java)
            helper.createDatabase(name, 39).use { db ->
                db.execSQL("INSERT INTO song (id, title, duration, liked, totalPlayTime) VALUES ('old', 'Keep old', 1, 1, 9)")
            }
            val staged = context.getDatabasePath(name)
            BackupDatabaseValidator.validate(context, staged)
            SQLiteDatabase.openDatabase(staged.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                assertEquals(INTERNAL_DATABASE_VERSION, db.version)
                db.rawQuery("SELECT title FROM song WHERE id = 'old'", null).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("Keep old", cursor.getString(0))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun futureBackupIsRejectedBeforeReplacingAnyData() {
        val liveName = "backup-live-test.db"
        val stagedName = "backup-future-test.db"
        context.deleteDatabase(liveName)
        context.deleteDatabase(stagedName)
        val helper = MigrationTestHelper(instrumentation, InternalDatabase::class.java)
        try {
            helper.createDatabase(liveName, INTERNAL_DATABASE_VERSION).use { db ->
                db.execSQL("INSERT INTO song (id, title, duration, liked, totalPlayTime) VALUES ('live', 'Keep live', 1, 1, 9)")
            }
            helper.createDatabase(stagedName, INTERNAL_DATABASE_VERSION).use { db ->
                db.execSQL("INSERT INTO song (id, title, duration, liked, totalPlayTime) VALUES ('future', 'Keep backup', 1, 1, 9)")
            }
            val staged = context.getDatabasePath(stagedName)
            SQLiteDatabase.openDatabase(staged.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use {
                it.version = INTERNAL_DATABASE_VERSION + 1
            }
            try {
                BackupDatabaseValidator.validate(context, staged)
                fail("A future backup must be rejected")
            } catch (expected: NewerBackupSchemaException) {
                assertEquals(INTERNAL_DATABASE_VERSION + 1, expected.version)
            }
            listOf(liveName to "Keep live", stagedName to "Keep backup").forEach { (name, expected) ->
                SQLiteDatabase.openDatabase(context.getDatabasePath(name).absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    db.rawQuery("SELECT title FROM song", null).use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        assertEquals(expected, cursor.getString(0))
                    }
                }
            }
        } finally {
            context.deleteDatabase(liveName)
            context.deleteDatabase(stagedName)
        }
    }
}
