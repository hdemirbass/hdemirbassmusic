package com.hdemirbassmusic.music.db

import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File

/** SQLite checkpoints must run outside a transaction, and a busy checkpoint is not a backup. */
internal object DatabaseBackup {
    fun checkpoint(db: SupportSQLiteDatabase) {
        check(!db.inTransaction()) { "WAL checkpoint cannot run inside a transaction" }
        db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { cursor ->
            check(cursor.moveToFirst() && cursor.getInt(0) == 0) { "Database WAL checkpoint was busy" }
        }
    }

    /** Flush the original after Room is closed, before removing its sidecars or replacing it. */
    fun checkpointClosedDatabase(file: File) {
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == 0) { "Database WAL checkpoint was busy" }
            }
        }
    }

    /** Copy only while a write transaction prevents writers and the WAL is known to be empty. */
    fun snapshot(db: SupportSQLiteDatabase, destination: File) {
        val source = File(checkNotNull(db.path))
        val wal = File(source.path + "-wal")
        repeat(3) {
            checkpoint(db)
            db.beginTransactionNonExclusive()
            try {
                // A writer may have committed between checkpoint and acquiring the write lock.
                if (!wal.exists() || wal.length() == 0L) {
                    source.inputStream().use { input -> destination.outputStream().use { output -> input.copyTo(output) } }
                    return
                }
            } finally {
                db.endTransaction()
            }
        }
        error("Database changed repeatedly while preparing a backup")
    }
}
