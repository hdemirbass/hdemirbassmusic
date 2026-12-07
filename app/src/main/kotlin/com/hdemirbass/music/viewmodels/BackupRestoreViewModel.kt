/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.hdemirbassmusic.music.viewmodels

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModel
import com.hdemirbassmusic.music.MainActivity
import com.hdemirbassmusic.music.R
import com.hdemirbassmusic.music.constants.DataSyncIdKey
import com.hdemirbassmusic.music.constants.DeeplApiKey
import com.hdemirbassmusic.music.constants.DiscordTokenKey
import com.hdemirbassmusic.music.constants.InnerTubeCookieKey
import com.hdemirbassmusic.music.constants.LastFMSessionKey
import com.hdemirbassmusic.music.constants.ListenBrainzTokenKey
import com.hdemirbassmusic.music.constants.ListenTogetherSessionTokenKey
import com.hdemirbassmusic.music.constants.OpenRouterApiKey
import com.hdemirbassmusic.music.constants.ProxyPasswordKey
import com.hdemirbassmusic.music.constants.SavedAccountsKey
import com.hdemirbassmusic.music.constants.VisitorDataKey
import com.hdemirbassmusic.music.db.InternalDatabase
import com.hdemirbassmusic.music.db.DatabaseBackup
import com.hdemirbassmusic.music.db.MusicDatabase
import com.hdemirbassmusic.music.db.entities.ArtistEntity
import com.hdemirbassmusic.music.db.entities.Song
import com.hdemirbassmusic.music.db.entities.SongEntity
import com.hdemirbassmusic.music.extensions.div
import com.hdemirbassmusic.music.extensions.zipInputStream
import com.hdemirbassmusic.music.extensions.zipOutputStream
import com.hdemirbassmusic.music.playback.MusicService
import com.hdemirbassmusic.music.playback.MusicService.Companion.PERSISTENT_AUTOMIX_FILE
import com.hdemirbassmusic.music.playback.MusicService.Companion.PERSISTENT_PLAYBACK_SNAPSHOT_FILE
import com.hdemirbassmusic.music.playback.MusicService.Companion.PERSISTENT_QUEUE_FILE
import com.hdemirbassmusic.music.playback.MusicService.Companion.PERSISTENT_PLAYER_STATE_FILE
import com.hdemirbassmusic.music.utils.reportException
import com.tencent.mmkv.MMKV
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import kotlin.system.exitProcess

data class CsvImportState(
    val previewRows: List<List<String>> = emptyList(),
    val artistColumnIndex: Int = 0,
    val titleColumnIndex: Int = 1,
    val urlColumnIndex: Int = -1,
    val hasHeader: Boolean = true,
)

data class ConvertedSongLog(
    val title: String,
    val artists: String,
)

class BackupRestoreViewModel(
    val database: MusicDatabase,
) : ViewModel() {
    /**
     * Deliberately not [kotlinx.coroutines.viewModelScope]: a restore replaces the database
     * and restarts the process, and backup must finish even if the settings screen (whose
     * back stack entry would cancel viewModelScope) is left mid-run. Both operations are
     * short user actions; the scope lives with the process.
     */
    private val workScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun backup(context: Context, uri: Uri, includeCredentials: Boolean = false) {
        workScope.launch {
            runCatching {
                val appContext = context.applicationContext
                Timber.tag(LOG_TAG).i("Backup started: %s (includeCredentials=%s)", uri, includeCredentials)

                // apply() writes are asynchronous; force a synchronous write per known prefs
                // file so the XML we zip reflects the values the user just saw.
                flushSharedPreferences(appContext, includeCredentials = includeCredentials)

                val destination = appContext.contentResolver.openOutputStream(uri)
                    ?: error("Could not open backup destination")
                destination.use {
                    it.buffered().zipOutputStream().use { outputStream ->
                        val entries = mutableListOf<BackupManifest.Entry>()

                        fun writeEntry(entryName: String, source: File) {
                            val digester = EntryDigester()
                            outputStream.putNextEntry(ZipEntry(entryName))
                            source.inputStream().buffered().use { inputStream ->
                                copyWithDigest(inputStream, outputStream, digester)
                            }
                            outputStream.closeEntry()
                            entries += digester.entryFor(entryName)
                            Timber.tag(LOG_TAG).d("Backed up %s (%d bytes)", entryName, source.length())
                        }

                        // An absent DataStore file stays absent in the archive; writing an empty
                        // entry would zero out a valid settings file on restore.
                        // Strip auth tokens/API keys by default so unencrypted backup ZIPs do not leak sessions.
                        val settingsFile = appContext.filesDir / "datastore" / SETTINGS_FILENAME
                        if (settingsFile.isFile) {
                            if (includeCredentials) {
                                writeEntry(SETTINGS_FILENAME, settingsFile)
                            } else {
                                val sanitized = createSanitizedSettingsSnapshot(appContext, settingsFile)
                                try {
                                    writeEntry(SETTINGS_FILENAME, sanitized)
                                } finally {
                                    sanitized.delete()
                                }
                            }
                        }

                        val snapshot = File.createTempFile("backup-database-", ".db", appContext.cacheDir)
                        try {
                            // Checkpoints the WAL and copies under a write transaction, so the
                            // snapshot contains everything including this second's listens —
                            // the Replay/Wrapped statistics live in the event table of this file.
                            DatabaseBackup.snapshot(database.openHelper.writableDatabase, snapshot)
                            writeEntry(InternalDatabase.DB_NAME, snapshot)
                        } finally {
                            snapshot.delete()
                        }

                        // Background media is stored as files; DataStore saves only its path.
                        appContext.filesDir.listFiles { file -> file.name.startsWith(HOME_BACKGROUND_FILE_PREFIX) }
                            ?.forEach { bgFile -> writeEntry("$HOME_BACKGROUND_ZIP_DIR/${bgFile.name}", bgFile) }

                        // User-installed font files (app fonts and the lyrics font).
                        listOf(CUSTOM_FONTS_DIR, LYRICS_FONTS_DIR).forEach { dirName ->
                            appContext.filesDir.resolve(dirName)
                                .takeIf { it.isDirectory }
                                ?.listFiles { file -> file.isFile }
                                ?.forEach { fontFile -> writeEntry("$dirName/${fontFile.name}", fontFile) }
                        }

                        // SharedPreferences — exclude device-bound AndroidKeyStore files (unreadable on
                        // another device) and, by default, plaintext credential XML files.
                        sharedPrefsDir(appContext)
                            .takeIf { it.isDirectory }
                            ?.listFiles { file ->
                                file.isFile && BackupArchiveEntryPolicy.shouldBackupSharedPrefs(
                                    file.name,
                                    includeCredentials = includeCredentials,
                                )
                            }
                            ?.forEach { prefsFile -> writeEntry("$SHARED_PREFS_ZIP_DIR/${prefsFile.name}", prefsFile) }

                        // MMKV (EQ profiles, EQ preferences, widget config). Exclude auth_seed mirror,
                        // which caches sensitive tokens and is re-seeded from DataStore on startup.
                        val mmkvStaging = File.createTempFile("backup-mmkv-", "", appContext.cacheDir)
                        try {
                            mmkvStaging.delete()
                            mmkvStaging.mkdirs()
                            val backedUp = MMKV.backupAllToDirectory(mmkvStaging.absolutePath)
                            Timber.tag(LOG_TAG).i("MMKV instances backed up: %d", backedUp)
                            mmkvStaging.listFiles { file ->
                                file.isFile && BackupArchiveEntryPolicy.shouldIncludeMmkvFile(file.name)
                            }
                                ?.forEach { mmkvFile -> writeEntry("$MMKV_ZIP_DIR/${mmkvFile.name}", mmkvFile) }
                        } finally {
                            mmkvStaging.deleteRecursively()
                        }

                        val manifest = BackupManifest(
                            appVersionName = BuildConfigHolder.appVersionName,
                            appVersionCode = BuildConfigHolder.appVersionCode,
                            createdAtEpochMs = System.currentTimeMillis(),
                            entries = entries,
                        )
                        outputStream.putNextEntry(ZipEntry(BackupManifest.FILE_NAME))
                        outputStream.write(BackupManifest.encode(manifest).toByteArray(Charsets.UTF_8))
                        outputStream.closeEntry()
                        Timber.tag(LOG_TAG).i("Backup finished: %d entries", entries.size)
                    }
                }
            }.onSuccess {
                Timber.tag(LOG_TAG).i("Backup succeeded")
                toast(context, R.string.backup_create_success)
            }.onFailure { error ->
                reportException(error)
                Timber.tag(LOG_TAG).e(error, "Backup failed")
                toast(context, R.string.backup_create_failed)
            }
        }
    }

    fun restore(context: Context, uri: Uri) {
        var databaseClosed = false
        var restoreCommitted = false
        workScope.launch {
            val stagedFiles = linkedMapOf<File, StagedFileReplacement>()
            runCatching {
                Timber.tag(LOG_TAG).i("Starting restore from URI: %s", uri)
                val appContext = context.applicationContext
                val databaseFile = File(database.openHelper.writableDatabase.path)
                var manifestContent: String? = null
                val mmkvStaging = File.createTempFile("restore-mmkv-", "", appContext.cacheDir)
                try {
                    mmkvStaging.delete()
                    check(mmkvStaging.mkdirs()) { "Could not create MMKV restore staging directory" }
                    val raw = appContext.contentResolver.openInputStream(uri)
                        ?: error("Could not open backup archive")
                    raw.use { archive ->
                        archive.zipInputStream().use { inputStream ->
                            var entryCount = 0
                            var totalBytes = 0L
                            var entry = inputStream.nextEntry
                            while (entry != null) {
                                entryCount++
                                check(entryCount <= BackupArchiveEntryPolicy.MAX_ENTRIES) {
                                    "Backup archive exceeds maximum entry count (${BackupArchiveEntryPolicy.MAX_ENTRIES})"
                                }
                                if (entry.isDirectory) {
                                    inputStream.closeEntry()
                                    entry = inputStream.nextEntry
                                    continue
                                }
                                Timber.tag(LOG_TAG).d("Found zip entry: %s", entry.name)
                                if (entry.name == BackupManifest.FILE_NAME) {
                                    check(manifestContent == null) { "Duplicate backup manifest entry" }
                                    val content = BackupArchiveEntryPolicy.readBoundedUtf8(
                                        inputStream,
                                        maxBytes = minOf(
                                            BackupArchiveEntryPolicy.MAX_MANIFEST_BYTES,
                                            BackupArchiveEntryPolicy.MAX_TOTAL_UNCOMPRESSED_BYTES - totalBytes,
                                        ),
                                    )
                                    totalBytes += content.toByteArray(Charsets.UTF_8).size
                                    manifestContent = content
                                } else {
                                    totalBytes += stageArchiveEntry(
                                        entryName = entry.name,
                                        inputStream = inputStream,
                                        context = appContext,
                                        databaseFile = databaseFile,
                                        stagedFiles = stagedFiles,
                                        mmkvStagingDir = mmkvStaging,
                                        remainingTotalBytes = BackupArchiveEntryPolicy.MAX_TOTAL_UNCOMPRESSED_BYTES - totalBytes,
                                    )
                                }
                                inputStream.closeEntry()
                                entry = inputStream.nextEntry
                            }
                        }
                    }

                    check(stagedFiles.isNotEmpty()) { "Backup archive contains no supported files" }

                    // Manifest: fail fast on a newer format, and verify every staged entry
                    // against the recorded size and SHA-256 before anything is replaced.
                    // Archives without a manifest are legacy backups and skip this check.
                    manifestContent?.let { content ->
                        val manifest = BackupManifest.read(content)
                            ?: error("Backup manifest is unreadable")
                        Timber.tag(LOG_TAG).i(
                            "Manifest: format=%d app=%s (%d) created=%d entries=%d",
                            manifest.formatVersion, manifest.appVersionName, manifest.appVersionCode,
                            manifest.createdAtEpochMs, manifest.entries.size,
                        )
                        if (manifest.formatVersion > BackupManifest.CURRENT_FORMAT_VERSION) {
                            throw NewerBackupSchemaException(manifest.formatVersion)
                        }
                        verifyManifestEntries(manifest, stagedFiles.values)
                    } ?: Timber.tag(LOG_TAG).i("Legacy backup without manifest; skipping integrity check")

                    val settingsFile = appContext.filesDir.resolve("datastore").resolve(SETTINGS_FILENAME)
                    stagedFiles[settingsFile.canonicalFile]?.let {
                        BackupArchiveStagedSettingsValidator.validate(it.stagedFile)
                    }
                    stagedFiles.values.firstOrNull { it.destinationFile.canonicalFile == databaseFile.canonicalFile }
                        ?.let { BackupDatabaseValidator.validate(appContext, it.stagedFile) }

                    if (stagedFiles.values.any { it.destinationFile.canonicalFile == databaseFile.canonicalFile }) {
                        appContext.stopService(Intent(appContext, MusicService::class.java))
                        com.hdemirbassmusic.music.utils.CrashHandler.databaseCloseExpected = true
                        databaseClosed = true
                        // stopService is asynchronous (and a bound service can remain alive);
                        // give it a beat so live DB collectors finish before Room closes.
                        delay(250)
                        database.close()
                        // Closing Room first prevents further Room writes; flush its last WAL
                        // before removing sidecars.
                        DatabaseBackup.checkpointClosedDatabase(databaseFile)
                        deleteDatabaseSidecars(databaseFile, required = true)
                    }

                    AtomicFileReplacement.commit(stagedFiles.values.toList())
                    restoreCommitted = true

                    // MMKV data (EQ profiles, widget config, auth cache) goes back through the
                    // official restore API after the file commits; the process restarts right
                    // after, which makes the running instances pick the restored files up.
                    val mmkvFiles = mmkvStaging.listFiles { file -> file.isFile }.orEmpty()
                    if (mmkvFiles.isNotEmpty()) {
                        val restored = MMKV.restoreAllFromDirectory(mmkvStaging.absolutePath)
                        Timber.tag(LOG_TAG).i("MMKV instances restored: %d of %d files", restored, mmkvFiles.size)
                    }
                } finally {
                    stagedFiles.values.forEach { replacement ->
                        replacement.stagedFile.delete()
                        if (replacement.destinationFile.canonicalFile == databaseFile.canonicalFile) {
                            deleteDatabaseSidecars(replacement.stagedFile)
                        }
                    }
                    mmkvStaging.deleteRecursively()
                }

                appContext.stopService(Intent(appContext, MusicService::class.java))
                clearPersistedPlaybackState(appContext)
                restartApplication(appContext)
                exitProcess(0)
            }.onFailure { error ->
                reportException(error)
                Timber.tag(LOG_TAG).e(error, "Restore failed at databaseClosed=%s committed=%s", databaseClosed, restoreCommitted)
                val message = if (error is NewerBackupSchemaException) R.string.restore_newer_backup else R.string.restore_failed
                toast(context, message, Toast.LENGTH_LONG)
                if (databaseClosed || restoreCommitted) {
                    restartApplication(context.applicationContext)
                    exitProcess(0)
                }
            }
        }
    }

    /** Verifies every staged entry against [manifest] and rejects any unmanifested extra file. */
    private fun verifyManifestEntries(
        manifest: BackupManifest,
        stagedFiles: Collection<StagedFileReplacement>,
    ) {
        BackupArchiveEntryPolicy.verifyManifestEntries(manifest, stagedFiles)
        Timber.tag(LOG_TAG).d("Integrity ok for %d staged entries", stagedFiles.size)
    }

    private fun stageArchiveEntry(
        entryName: String,
        inputStream: InputStream,
        context: Context,
        databaseFile: File,
        stagedFiles: MutableMap<File, StagedFileReplacement>,
        mmkvStagingDir: File,
        remainingTotalBytes: Long,
    ): Long {
        val appContext = context.applicationContext
        val destinationFile = when (entryName) {
            SETTINGS_FILENAME -> appContext.filesDir.resolve("datastore").resolve(SETTINGS_FILENAME)
            InternalDatabase.DB_NAME -> databaseFile
            else -> {
                val destination = when {
                    BackupArchiveEntryPolicy.backgroundFileName(entryName) != null ->
                        BackupArchiveEntryPolicy.backgroundDestination(appContext.filesDir, entryName)
                    entryName.startsWith("$MMKV_ZIP_DIR/") -> {
                        val fileName = entryName.removePrefix("$MMKV_ZIP_DIR/")
                        if (BackupArchiveEntryPolicy.shouldIncludeMmkvFile(fileName)) {
                            BackupArchiveEntryPolicy.safeFileUnder(mmkvStagingDir, entryName, "$MMKV_ZIP_DIR/")
                        } else {
                            null
                        }
                    }
                    entryName.startsWith("$SHARED_PREFS_ZIP_DIR/") && entryName.endsWith(".xml") -> {
                        val fileName = entryName.removePrefix("$SHARED_PREFS_ZIP_DIR/")
                        if (BackupArchiveEntryPolicy.shouldRestoreSharedPrefs(fileName)) {
                            BackupArchiveEntryPolicy.safeFileUnder(sharedPrefsDir(appContext), entryName, "$SHARED_PREFS_ZIP_DIR/")
                        } else {
                            null
                        }
                    }
                    entryName.startsWith("$CUSTOM_FONTS_ZIP_DIR/") ->
                        BackupArchiveEntryPolicy.safeFileUnder(appContext.filesDir.resolve(CUSTOM_FONTS_DIR), entryName, "$CUSTOM_FONTS_ZIP_DIR/")
                    entryName.startsWith("$LYRICS_FONTS_ZIP_DIR/") ->
                        BackupArchiveEntryPolicy.safeFileUnder(appContext.filesDir.resolve(LYRICS_FONTS_DIR), entryName, "$LYRICS_FONTS_ZIP_DIR/")
                    else -> null
                }
                if (destination == null) {
                    Timber.tag(LOG_TAG).i("Skipping unexpected or excluded entry: %s", entryName)
                    return 0L
                }
                destination
            }
        }

        val canonicalDestination = destinationFile.canonicalFile
        check(canonicalDestination !in stagedFiles) { "Duplicate backup entry: $entryName" }
        val replacement = run {
            val parent = canonicalDestination.parentFile ?: error("Restore destination has no parent")
            check(parent.isDirectory || parent.mkdirs()) { "Could not create restore directory: $parent" }
            val stagedFile = Files.createTempFile(
                parent.toPath(),
                "hdemirbassmusic-restore-${canonicalDestination.name}-",
                if (entryName == SETTINGS_FILENAME) BackupArchiveStagedSettingsValidator.STAGED_SUFFIX else ".staged",
            ).toFile()
            StagedFileReplacement(stagedFile, canonicalDestination, entryName).also {
                stagedFiles[canonicalDestination] = it
            }
        }

        Timber.tag(LOG_TAG).d("Staging archive entry: %s", entryName)
        return replacement.stagedFile.outputStream().buffered().use { outputStream ->
            BackupArchiveEntryPolicy.copyBounded(
                input = inputStream,
                output = outputStream,
                maxEntryBytes = BackupArchiveEntryPolicy.MAX_ENTRY_BYTES,
                remainingTotalBytes = remainingTotalBytes,
            )
        }
    }

    private suspend fun createSanitizedSettingsSnapshot(context: Context, source: File): File {
        val tempFile = Files.createTempFile(
            context.cacheDir.toPath(),
            "backup-settings-",
            BackupArchiveStagedSettingsValidator.STAGED_SUFFIX,
        ).toFile()
        try {
            source.copyTo(tempFile, overwrite = true)
            val job = SupervisorJob()
            val scope = CoroutineScope(job + Dispatchers.IO)
            try {
                val copyStore = PreferenceDataStoreFactory.create(
                    scope = scope,
                    produceFile = { tempFile },
                )
                copyStore.edit { prefs ->
                    SENSITIVE_SETTINGS_KEYS.forEach { prefs.remove(it) }
                }
            } finally {
                scope.cancel()
                job.join()
            }
            return tempFile
        } catch (error: Throwable) {
            tempFile.delete()
            throw error
        }
    }

    private fun deleteDatabaseSidecars(databaseFile: File, required: Boolean = false) {
        listOf("-wal", "-shm", "-journal").forEach { suffix ->
            val sidecar = File(databaseFile.absolutePath + suffix)
            if (sidecar.exists()) {
                val deleted = sidecar.delete()
                check(deleted || !sidecar.exists() || !required) {
                    "Could not remove database sidecar: $sidecar"
                }
            }
        }
    }

    /**
     * Forces a synchronous disk write per known SharedPreferences file. apply() only queues
     * the write, and a backup taken right after a settings change would otherwise zip the
     * previous XML content. The sentinel boolean is internal bookkeeping; every reader of
     * these files ignores unknown keys.
     */
    private fun flushSharedPreferences(context: Context, includeCredentials: Boolean = false) {
        FLUSHED_PREFS_FILES
            .filter { includeCredentials || "$it.xml" !in BackupArchiveEntryPolicy.CREDENTIAL_SHARED_PREFS_FILES }
            .forEach { name ->
                runCatching {
                    val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
                    prefs.edit()
                        .putBoolean(BACKUP_FLUSH_SENTINEL_KEY, !prefs.getBoolean(BACKUP_FLUSH_SENTINEL_KEY, false))
                        .commit()
                }.onFailure { Timber.tag(LOG_TAG).w(it, "Could not flush SharedPreferences: %s", name) }
            }
    }

    /** `SharedPreferences` files live at `<dataDir>/shared_prefs`, next to (not inside) filesDir. */
    private fun sharedPrefsDir(context: Context): File =
        File(context.dataDir ?: context.filesDir.parentFile, "shared_prefs")

    private fun clearPersistedPlaybackState(context: Context) {
        context.filesDir.resolve(PERSISTENT_QUEUE_FILE).delete()
        context.filesDir.resolve(PERSISTENT_AUTOMIX_FILE).delete()
        context.filesDir.resolve(PERSISTENT_PLAYER_STATE_FILE).delete()
        context.filesDir.resolve(PERSISTENT_PLAYBACK_SNAPSHOT_FILE).delete()
    }

    private suspend fun toast(context: Context, messageRes: Int, length: Int = Toast.LENGTH_SHORT) {
        withContext(Dispatchers.Main) {
            Toast.makeText(context, messageRes, length).show()
        }
    }

    private fun restartApplication(context: Context) {
        context.startActivity(
            Intent(context, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK,
            ),
        )
    }

    private fun copyWithDigest(inputStream: InputStream, outputStream: java.io.OutputStream, digester: EntryDigester) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = inputStream.read(buffer)
            if (read < 0) break
            digester.update(buffer, 0, read)
            outputStream.write(buffer, 0, read)
        }
    }

    fun previewCsvFile(context: Context, uri: Uri): CsvImportState {
        val previewState = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                val lines = reader.lineSequence().take(6).toList()
                CsvImportState(
                    previewRows = lines.map(::parseCsvLine),
                    hasHeader = lines.firstOrNull()?.contains(",") == true,
                )
            }
        }.onFailure { error ->
            reportException(error)
            Toast.makeText(context, "Failed to preview CSV file", Toast.LENGTH_SHORT).show()
        }.getOrNull()

        return previewState ?: CsvImportState()
    }

    fun importPlaylistFromCsv(
        context: Context,
        uri: Uri,
        columnMapping: CsvImportState,
        onProgress: (Int) -> Unit = {},
        onLogUpdate: (List<ConvertedSongLog>) -> Unit = {},
    ): ArrayList<Song> {
        val songs = arrayListOf<Song>()
        val recentLogs = mutableListOf<ConvertedSongLog>()

        runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val lines = stream.bufferedReader().readLines()
                val startIndex = if (columnMapping.hasHeader) 1 else 0
                val totalLines = lines.size - startIndex

                lines.drop(startIndex).forEachIndexed { index, line ->
                    val song = parseCsvSong(parseCsvLine(line), columnMapping)
                    if (song != null) {
                        songs.add(song)
                        val logEntry = ConvertedSongLog(
                            title = song.song.title,
                            artists = song.artists.joinToString(", ") { it.name },
                        )
                        recentLogs.add(0, logEntry)
                        if (recentLogs.size > 3) recentLogs.removeAt(recentLogs.lastIndex)
                        onLogUpdate(recentLogs.toList())
                    }

                    val progress = ((index + 1) * 100) / totalLines
                    onProgress(progress.coerceIn(0, 99))
                }
            }
        }.onFailure {
            reportException(it)
            Timber.tag("CSV_IMPORT").e(it, "CSV import failed")
            Toast.makeText(
                context,
                "Failed to import CSV file",
                Toast.LENGTH_SHORT
            ).show()
        }

        if (songs.isEmpty()) {
            Toast.makeText(
                context,
                "No songs found. Invalid file, or perhaps no song matches were found.",
                Toast.LENGTH_SHORT
            ).show()
        }
        return songs
    }

    private fun parseCsvSong(parts: List<String>, mapping: CsvImportState): Song? {
        if (parts.isEmpty()) return null
        if (mapping.artistColumnIndex >= parts.size || mapping.titleColumnIndex >= parts.size) return null

        val title = parts[mapping.titleColumnIndex].trim()
        val artistNames = parts[mapping.artistColumnIndex].trim()
        if (title.isEmpty() || artistNames.isEmpty()) return null

        val artists = artistNames.split(";", ",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { ArtistEntity(id = "", name = it) }

        return Song(
            song = SongEntity(id = "", title = title),
            artists = artists,
        )
    }

    fun importPlaylistFromCsv(context: Context, uri: Uri): ArrayList<Song> {
        return importPlaylistFromCsv(context, uri, CsvImportState())
    }

    private fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        var current = StringBuilder()
        var inQuotes = false

        for (char in line) {
            when {
                char == '"' -> inQuotes = !inQuotes
                char == ',' && !inQuotes -> {
                    result.add(current.toString())
                    current = StringBuilder()
                }
                else -> current.append(char)
            }
        }
        result.add(current.toString())
        return result.map { it.trim().trim('"') }
    }

    fun loadM3UOnline(
        context: Context,
        uri: Uri,
    ): ArrayList<Song> {
        val songs = ArrayList<Song>()

        runCatching {
            context.applicationContext.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                if (reader.readLine()?.startsWith("#EXTM3U") == true) {
                    reader.forEachLine { line ->
                        parseM3uEntry(line)?.let(songs::add)
                    }
                }
            }
        }.onFailure { reportException(it) }

        if (songs.isEmpty()) {
            Toast.makeText(
                context,
                "No songs found. Invalid file, or perhaps no song matches were found.",
                Toast.LENGTH_SHORT
            ).show()
        }
        return songs
    }

    private fun parseM3uEntry(line: String): Song? {
        if (!line.startsWith("#EXTINF:")) return null

        val metadata = line.substringAfter("#EXTINF:").substringAfter(',')
        val artists = metadata.substringBefore(" - ").split(';')
        val title = metadata.substringAfter(" - ")
        return Song(
            song = SongEntity(id = "", title = title),
            artists = artists.map { ArtistEntity("", it) },
        )
    }

    companion object {
        private const val LOG_TAG = "BackupRestore"
        const val SETTINGS_FILENAME = "settings.preferences_pb"

        // Keep these names in sync with the writers above and with
        // HomeBackgroundSettings.copyBackgroundMedia().
        private const val HOME_BACKGROUND_FILE_PREFIX = "home_background_"
        private const val HOME_BACKGROUND_ZIP_DIR = "home_background_files"
        private const val CUSTOM_FONTS_DIR = "custom_fonts"
        private const val LYRICS_FONTS_DIR = "lyrics-fonts"
        private const val MMKV_ZIP_DIR = "mmkv"
        private const val SHARED_PREFS_ZIP_DIR = "shared_prefs"
        private const val CUSTOM_FONTS_ZIP_DIR = CUSTOM_FONTS_DIR
        private const val LYRICS_FONTS_ZIP_DIR = LYRICS_FONTS_DIR

        /** SharedPreferences files known to hold user data; flushed before a backup zips them. */
        private val FLUSHED_PREFS_FILES = listOf("jam", "lyrics_credentials", "local_audio_access", "vivimusic_settings")
        private const val BACKUP_FLUSH_SENTINEL_KEY = "hdemirbassmusic_backup_flush"

        /** Sensitive session keys stripped from unencrypted DataStore backups by default. */
        private val SENSITIVE_SETTINGS_KEYS = listOf(
            InnerTubeCookieKey,
            VisitorDataKey,
            DataSyncIdKey,
            SavedAccountsKey,
            LastFMSessionKey,
            DiscordTokenKey,
            ListenBrainzTokenKey,
            ListenTogetherSessionTokenKey,
            ProxyPasswordKey,
            OpenRouterApiKey,
            DeeplApiKey,
        )
    }
}

/** App identity for the manifest; read once so the backup does not touch Android APIs mid-write. */
private object BuildConfigHolder {
    val appVersionName: String = com.hdemirbassmusic.music.BuildConfig.VERSION_NAME
    val appVersionCode: Long = com.hdemirbassmusic.music.BuildConfig.VERSION_CODE.toLong()
}
