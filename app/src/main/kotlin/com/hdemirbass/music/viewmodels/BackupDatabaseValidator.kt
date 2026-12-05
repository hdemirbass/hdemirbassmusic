package com.hdemirbassmusic.music.viewmodels

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.hdemirbassmusic.music.db.DatabaseBackup
import com.hdemirbassmusic.music.db.INTERNAL_DATABASE_VERSION
import com.hdemirbassmusic.music.db.InternalDatabase
import java.io.File

internal class NewerBackupSchemaException(val version: Int) : IllegalArgumentException(
    "Backup database version $version is newer than supported version $INTERNAL_DATABASE_VERSION",
)

internal object BackupDatabaseValidator {
    fun validate(context: Context, stagedFile: File) {
        val version = SQLiteDatabase.openDatabase(stagedFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { it.version }
        if (version > INTERNAL_DATABASE_VERSION) throw NewerBackupSchemaException(version)
        require(version > 0) { "Invalid backup database version: $version" }

        val stagedDatabase = InternalDatabase.newInstance(context = context, databaseName = stagedFile.name)
        try {
            val db = stagedDatabase.openHelper.writableDatabase
            check(db.version == INTERNAL_DATABASE_VERSION) { "Backup database failed to migrate" }
            db.query("PRAGMA quick_check").use { cursor ->
                check(cursor.moveToFirst() && cursor.getString(0) == "ok") { "Backup database is corrupt" }
            }
            DatabaseBackup.checkpoint(db)
        } finally {
            stagedDatabase.close()
        }
    }
}
