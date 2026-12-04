package com.moncloudi.tv.core

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fasterxml.jackson.module.kotlin.readValue
import java.io.File

object TvLogger {
    private const val TAG = "MonCloudiTV"
    fun info(msg: String) = Log.i(TAG, msg)
    fun error(msg: String, t: Throwable? = null) = Log.e(TAG, msg, t)
}

object TvStore {
    private lateinit var rootDir: File
    lateinit var pluginsDir: File
        private set
    lateinit var cacheDir: File
        private set

    var settings by mutableStateOf(TvSettings())
        private set

    var library by mutableStateOf(LibraryData())
        private set

    val profile: Profile
        get() = settings.profiles.firstOrNull { it.id == settings.currentProfile }
            ?: settings.profiles.firstOrNull()
            ?: Profile()

    fun init(context: Context) {
        rootDir = File(context.filesDir, "moncloudi").apply { mkdirs() }
        pluginsDir = File(rootDir, "plugins").apply { mkdirs() }
        cacheDir = File(context.cacheDir, "moncloudi").apply { mkdirs() }
        settings = readJson(File(rootDir, "settings.json")) { TvSettings() }
        if (settings.profiles.isEmpty()) {
            settings = settings.copy(profiles = listOf(Profile()), currentProfile = "default")
        }
        library = readJson(libraryFile(profile.id)) { LibraryData() }
    }

    private fun libraryFile(profileId: String): File =
        if (profileId == "default") File(rootDir, "library.json")
        else File(rootDir, "library-${profileId.replace(Regex("[^A-Za-z0-9._-]"), "_")}.json")

    private inline fun <reified T> readJson(file: File, fallback: () -> T): T =
        if (file.isFile) runCatching { tvMapper.readValue<T>(file) }.getOrElse { fallback() } else fallback()

    private fun writeJson(file: File, value: Any) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tvMapper.writeValue(tmp, value)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }.onFailure { TvLogger.error("Write ${file.name}", it) }
    }

    @Synchronized
    fun updateSettings(transform: (TvSettings) -> TvSettings) {
        val next = transform(settings)
        settings = next
        if (::rootDir.isInitialized) writeJson(File(rootDir, "settings.json"), next)
    }

    @Synchronized
    fun switchProfile(id: String) {
        if (settings.profiles.none { it.id == id }) return
        updateSettings { it.copy(currentProfile = id) }
        if (::rootDir.isInitialized) {
            library = readJson(libraryFile(id)) { LibraryData() }
        }
    }

    @Synchronized
    fun saveProfile(p: Profile) {
        updateSettings { s ->
            val exists = s.profiles.any { it.id == p.id }
            val updated = if (exists) s.profiles.map { if (it.id == p.id) p else it } else s.profiles + p
            s.copy(profiles = updated)
        }
    }

    @Synchronized
    fun deleteProfile(id: String) {
        if (settings.profiles.size <= 1) return
        val remaining = settings.profiles.filterNot { it.id == id }
        val nextCurrent = if (settings.currentProfile == id) remaining.first().id else settings.currentProfile
        updateSettings { it.copy(profiles = remaining, currentProfile = nextCurrent) }
        if (::rootDir.isInitialized) {
            libraryFile(id).delete()
            library = readJson(libraryFile(nextCurrent)) { LibraryData() }
        }
    }

    private fun saveLibrary(next: LibraryData) {
        library = next
        if (::rootDir.isInitialized) writeJson(libraryFile(profile.id), next)
    }

    fun isFavorite(apiName: String, url: String): Boolean =
        library.favorites.any { it.apiName == apiName && it.url == url }

    @Synchronized
    fun toggleFavorite(item: SavedItem) {
        val exists = isFavorite(item.apiName, item.url)
        val next = if (exists) {
            library.favorites.filterNot { it.apiName == item.apiName && it.url == item.url }
        } else {
            listOf(item) + library.favorites
        }
        saveLibrary(library.copy(favorites = next))
    }

    @Synchronized
    fun recordHistory(item: SavedItem, episodeLabel: String? = null, episodeData: String? = null) {
        val entry = HistoryEntry(item, episodeLabel, episodeData, System.currentTimeMillis())
        val filtered = library.history.filterNot { it.item.apiName == item.apiName && it.item.url == item.url }
        saveLibrary(library.copy(history = (listOf(entry) + filtered).take(80)))
    }

    fun progressKey(apiName: String, episodeData: String) = "$apiName|$episodeData"

    fun progressOf(apiName: String, episodeData: String): WatchProgress? =
        library.progress[progressKey(apiName, episodeData)]

    @Synchronized
    fun updateProgress(apiName: String, episodeData: String, positionSec: Double, durationSec: Double) {
        if (durationSec <= 10.0) return
        val key = progressKey(apiName, episodeData)
        val map = library.progress.toMutableMap()
        map[key] = WatchProgress(positionSec.coerceAtLeast(0.0), durationSec, System.currentTimeMillis())
        saveLibrary(library.copy(progress = map))
    }
}
