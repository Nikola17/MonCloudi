package com.moncloudi.tv.core

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fasterxml.jackson.module.kotlin.readValue
import com.lagradost.cloudstream3.TvType
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object TvLogger {
    private const val TAG = "MonCloudiTV"
    fun info(msg: String) = runCatching { Log.i(TAG, msg) }.let {}
    fun error(msg: String, t: Throwable? = null) = runCatching { Log.e(TAG, msg, t) }.let {}
}

object TvStore {
    private lateinit var rootDir: File
    lateinit var pluginsDir: File
        private set
    lateinit var cacheDir: File
        private set
    @Volatile
    var appContext: Context? = null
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
        appContext = context.applicationContext
        initWithDirs(
            File(context.filesDir, "moncloudi"),
            File(context.cacheDir, "moncloudi"),
        )
    }

    internal fun initWithDirs(root: File, cache: File) {
        rootDir = root.apply { mkdirs() }
        pluginsDir = File(rootDir, "plugins").apply { mkdirs() }
        cacheDir = cache.apply { mkdirs() }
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

    // ---- Écritures disque débounce sur Dispatchers.IO (jamais sur le thread main) ----
    private const val WRITE_DEBOUNCE_MS = 5_000L
    private const val PROGRESS_TTL_MS = 30L * 24 * 60 * 60 * 1000 // purge des progress de plus de 30 jours
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val flushMutex = Mutex()
    private var writeJob: Job? = null
    private var lastDiskWriteAt = 0L
    private val pendingWrites = LinkedHashMap<File, Any>()

    /** Planifie une écriture disque : regroupée avec les écritures rapprochées (fenêtre de 5 s), exécutée sur IO. */
    @Synchronized
    private fun enqueueWrite(file: File, value: Any) {
        pendingWrites[file] = value
        if (writeJob?.isActive == true) return
        val waitMs = (WRITE_DEBOUNCE_MS - (System.currentTimeMillis() - lastDiskWriteAt)).coerceAtLeast(0L)
        writeJob = ioScope.launch {
            if (waitMs > 0) delay(waitMs)
            drainPendingWrites()
        }
    }

    /** Force l'écriture immédiate (sur IO) de tout ce qui est en attente — appelée à la fermeture du lecteur. */
    fun flushWrites() {
        ioScope.launch { drainPendingWrites() }
    }

    private suspend fun drainPendingWrites() = flushMutex.withLock {
        while (true) {
            val batch = synchronized(this) {
                if (pendingWrites.isEmpty()) {
                    writeJob = null
                    null
                } else {
                    val copy = pendingWrites.toList()
                    pendingWrites.clear()
                    lastDiskWriteAt = System.currentTimeMillis()
                    copy
                }
            } ?: return@withLock
            batch.forEach { (file, value) -> writeJsonNow(file, value) }
        }
    }

    /** Écriture bloquante — appelée uniquement depuis drainPendingWrites (IO) ou exportBackupFile (action utilisateur explicite). */
    private fun writeJsonNow(file: File, value: Any) {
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
        if (::rootDir.isInitialized) enqueueWrite(File(rootDir, "settings.json"), next)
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
    fun updateActiveProfile(transform: (Profile) -> Profile) {
        val updated = transform(profile)
        saveProfile(updated)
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

    fun pinRequiredFor(target: Profile): String? =
        target.pin?.takeIf { it.isNotBlank() }
            ?: if (profile.kids && !target.kids) settings.parentalPin?.takeIf { it.isNotBlank() } else null

    private fun saveLibrary(next: LibraryData) {
        // Purge les entrées progress de plus de 30 jours pour borner la taille de library.json.
        val cutoff = System.currentTimeMillis() - PROGRESS_TTL_MS
        val purged = if (next.progress.values.any { it.updatedAt < cutoff }) {
            next.copy(progress = next.progress.filterValues { it.updatedAt >= cutoff })
        } else {
            next
        }
        library = purged
        if (::rootDir.isInitialized) enqueueWrite(libraryFile(profile.id), purged)
    }

    // ---- Favorites ----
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

    // ---- Watch status (PC WatchStatus parity) ----
    fun statusOf(apiName: String, url: String): WatchStatus? =
        library.statuses["$apiName|$url"]?.status

    @Synchronized
    fun setStatus(item: SavedItem, status: WatchStatus?) {
        val key = "${item.apiName}|${item.url}"
        val next = library.statuses.toMutableMap()
        if (status == null) next.remove(key) else next[key] = StatusEntry(item, status, System.currentTimeMillis())
        saveLibrary(library.copy(statuses = next))
    }

    // ---- Play Queue ("Lire ensuite") ----
    fun isQueued(apiName: String, url: String): Boolean =
        library.playQueue.any { it.apiName == apiName && it.url == url }

    @Synchronized
    fun toggleQueued(item: SavedItem) {
        val next = if (isQueued(item.apiName, item.url)) {
            library.playQueue.filterNot { it.apiName == item.apiName && it.url == item.url }
        } else {
            library.playQueue + item
        }
        saveLibrary(library.copy(playQueue = next))
    }

    @Synchronized
    fun removeQueued(item: SavedItem) {
        saveLibrary(library.copy(playQueue = library.playQueue.filterNot { it.apiName == item.apiName && it.url == item.url }))
    }

    // ---- Custom Collections ----
    @Synchronized
    fun createCollection(name: String): UserCollection {
        val col = UserCollection(
            id = UUID.randomUUID().toString().take(8),
            name = name.trim(),
            items = emptyList(),
            modifiedAt = System.currentTimeMillis(),
        )
        saveLibrary(library.copy(collections = library.collections + col))
        return col
    }

    @Synchronized
    fun renameCollection(id: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        saveLibrary(
            library.copy(
                collections = library.collections.map {
                    if (it.id == id) it.copy(name = clean, modifiedAt = System.currentTimeMillis()) else it
                },
            ),
        )
    }

    @Synchronized
    fun deleteCollection(id: String) {
        saveLibrary(library.copy(collections = library.collections.filterNot { it.id == id }))
    }

    @Synchronized
    fun toggleInCollection(collectionId: String, item: SavedItem) {
        val updated = library.collections.map { col ->
            if (col.id != collectionId) col
            else {
                val exists = col.items.any { it.apiName == item.apiName && it.url == item.url }
                val nextItems = if (exists) col.items.filterNot { it.apiName == item.apiName && it.url == item.url } else listOf(item) + col.items
                col.copy(items = nextItems, modifiedAt = System.currentTimeMillis())
            }
        }
        saveLibrary(library.copy(collections = updated))
    }

    // ---- Channel Favorites (TV Guide) ----
    fun isChannelFavorite(apiName: String, url: String): Boolean =
        library.channelFavorites.any { it.apiName == apiName && it.url == url }

    @Synchronized
    fun toggleChannelFavorite(item: SavedItem) {
        val exists = isChannelFavorite(item.apiName, item.url)
        val next = if (exists) {
            library.channelFavorites.filterNot { it.apiName == item.apiName && it.url == item.url }
        } else {
            listOf(item) + library.channelFavorites
        }
        saveLibrary(library.copy(channelFavorites = next))
    }

    // ---- Search history ----
    @Synchronized
    fun addSearchQuery(query: String) {
        if (!settings.searchHistoryEnabled || query.isBlank()) return
        val clean = query.trim()
        val next = (listOf(clean) + library.searchHistory.filterNot { it.equals(clean, true) }).take(24)
        saveLibrary(library.copy(searchHistory = next))
    }

    @Synchronized
    fun clearSearchHistory() {
        saveLibrary(library.copy(searchHistory = emptyList()))
    }

    // ---- History, Watched, Progress & Preferred Sources ----
    @Synchronized
    fun recordHistory(item: SavedItem, episodeLabel: String? = null, episodeData: String? = null) {
        val entry = HistoryEntry(item, episodeLabel, episodeData, System.currentTimeMillis())
        val filtered = library.history.filterNot { it.item.apiName == item.apiName && it.item.url == item.url }
        saveLibrary(library.copy(history = (listOf(entry) + filtered).take(80)))
    }

    @Synchronized
    fun clearHistory() {
        saveLibrary(library.copy(history = emptyList()))
    }

    fun progressKey(apiName: String, episodeData: String) = "$apiName|$episodeData"

    fun progressOf(apiName: String, episodeData: String): WatchProgress? =
        library.progress[progressKey(apiName, episodeData)]

    fun isWatched(apiName: String, episodeData: String): Boolean {
        val key = progressKey(apiName, episodeData)
        return key in library.watched || (library.progress[key]?.finished == true)
    }

    @Synchronized
    fun setWatched(apiName: String, episodeData: String, watched: Boolean) {
        val key = progressKey(apiName, episodeData)
        val next = if (watched) library.watched + key else library.watched - key
        saveLibrary(library.copy(watched = next))
    }

    @Synchronized
    fun updateProgress(apiName: String, episodeData: String, positionSec: Double, durationSec: Double) {
        if (durationSec <= 10.0) return
        val key = progressKey(apiName, episodeData)
        val wp = WatchProgress(positionSec.coerceAtLeast(0.0), durationSec, System.currentTimeMillis())
        val map = library.progress.toMutableMap()
        map[key] = wp
        val watchedSet = if (wp.finished) library.watched + key else library.watched
        saveLibrary(library.copy(progress = map, watched = watchedSet))
    }

    // ---- v5.0 Sports, IPTV Pro, Reminders & Offline Downloads helpers ----
    @Synchronized
    fun toggleFavoriteTeam(teamName: String) {
        val clean = teamName.trim()
        if (clean.isEmpty()) return
        updateSettings { s ->
            val exists = s.favoriteTeams.any { it.equals(clean, ignoreCase = true) }
            val next = if (exists) s.favoriteTeams.filterNot { it.equals(clean, ignoreCase = true) }.toSet()
            else s.favoriteTeams + clean
            s.copy(favoriteTeams = next)
        }
    }

    @Synchronized
    fun togglePinnedIptvCategory(category: String) {
        val clean = category.trim()
        if (clean.isEmpty()) return
        updateSettings { s ->
            val next = if (clean in s.pinnedIptvCategories) s.pinnedIptvCategories - clean else s.pinnedIptvCategories + clean
            s.copy(pinnedIptvCategories = next, hiddenIptvCategories = s.hiddenIptvCategories - clean)
        }
    }

    @Synchronized
    fun toggleHiddenIptvCategory(category: String) {
        val clean = category.trim()
        if (clean.isEmpty()) return
        updateSettings { s ->
            val next = if (clean in s.hiddenIptvCategories) s.hiddenIptvCategories - clean else s.hiddenIptvCategories + clean
            s.copy(hiddenIptvCategories = next, pinnedIptvCategories = s.pinnedIptvCategories - clean)
        }
    }

    @Synchronized
    fun saveCustomChannelGroup(groupName: String, channelIds: List<String>) {
        val clean = groupName.trim()
        if (clean.isEmpty()) return
        updateSettings { s ->
            s.copy(customChannelGroups = s.customChannelGroups + (clean to channelIds.distinct()))
        }
    }

    @Synchronized
    fun toggleChannelInCustomGroup(groupName: String, channelId: String) {
        val clean = groupName.trim()
        if (clean.isEmpty()) return
        updateSettings { s ->
            val current = s.customChannelGroups[clean].orEmpty()
            val next = if (channelId in current) current - channelId else current + channelId
            s.copy(customChannelGroups = s.customChannelGroups + (clean to next))
        }
    }

    @Synchronized
    fun deleteCustomChannelGroup(groupName: String) {
        updateSettings { s -> s.copy(customChannelGroups = s.customChannelGroups - groupName) }
    }

    fun hasProgramReminder(channelId: String, startMs: Long): Boolean =
        settings.programReminders.any { it.channelId == channelId && it.startMs == startMs }

    @Synchronized
    fun toggleProgramReminder(reminder: TvProgramReminder): Boolean {
        val exists = settings.programReminders.any { it.channelId == reminder.channelId && it.startMs == reminder.startMs }
        updateSettings { s ->
            val pruned = s.programReminders.filter { it.stopMs > System.currentTimeMillis() - 3600_000L }
            val next = if (exists) {
                pruned.filterNot { it.channelId == reminder.channelId && it.startMs == reminder.startMs }
            } else {
                pruned + reminder.copy(id = reminder.id.ifBlank { UUID.randomUUID().toString().take(8) })
            }
            s.copy(programReminders = next.sortedBy { it.startMs })
        }
        return !exists
    }

    @Synchronized
    fun removeProgramReminder(id: String) {
        updateSettings { s -> s.copy(programReminders = s.programReminders.filterNot { it.id == id }) }
    }

    @Synchronized
    fun upsertOfflineDownload(entry: OfflineDownloadEntry) {
        updateSettings { s ->
            val next = listOf(entry) + s.offlineDownloads.filterNot { it.id == entry.id }
            s.copy(offlineDownloads = next)
        }
    }

    @Synchronized
    fun removeOfflineDownload(id: String) {
        updateSettings { s -> s.copy(offlineDownloads = s.offlineDownloads.filterNot { it.id == id }) }
    }

    fun preferredSource(apiName: String, url: String): String? =
        library.preferredSources["$apiName|$url"]

    @Synchronized
    fun setPreferredSource(apiName: String, url: String, sourceName: String) {
        saveLibrary(library.copy(preferredSources = library.preferredSources + ("$apiName|$url" to sourceName)))
    }

    @Synchronized
    fun mergeLibraryFromRemote(
        remoteFavorites: List<SavedItem>,
        remoteHistory: List<HistoryEntry>,
        remoteWatched: Set<String>,
        remoteProgress: Map<String, WatchProgress>,
    ) {
        val favs = (library.favorites + remoteFavorites).distinctBy { "${it.apiName}|${it.url}" }
        val hist = (library.history + remoteHistory)
            .sortedByDescending { it.watchedAt }
            .distinctBy { "${it.item.apiName}|${it.item.url}" }
            .take(80)
        val mergedProg = library.progress.toMutableMap()
        remoteProgress.forEach { (k, v) ->
            val cur = mergedProg[k]
            if (cur == null || v.updatedAt > cur.updatedAt) mergedProg[k] = v
        }
        saveLibrary(
            library.copy(
                favorites = favs,
                history = hist,
                watched = library.watched + remoteWatched,
                progress = mergedProg,
            ),
        )
    }

    // ---- Backup & Cache ----
    data class BackupBundle(val settings: TvSettings = TvSettings(), val library: LibraryData = LibraryData())

    fun exportBackupFile(): File {
        val dir = File(rootDir, "backups").apply { mkdirs() }
        val file = File(dir, "moncloudi-tv-backup.json")
        // Action utilisateur explicite : écriture directe (l'état en mémoire est toujours à jour).
        writeJsonNow(file, BackupBundle(settings, library))
        return file
    }

    @Synchronized
    fun importBackupFile(): Boolean {
        val file = File(File(rootDir, "backups"), "moncloudi-tv-backup.json")
        if (!file.isFile) return false
        val bundle = runCatching { tvMapper.readValue<BackupBundle>(file) }.getOrNull() ?: return false
        updateSettings { bundle.settings }
        saveLibrary(bundle.library)
        flushWrites() // persiste immédiatement les paramètres/library importés
        return true
    }

    fun clearCaches() {
        if (::cacheDir.isInitialized) {
            runCatching { cacheDir.listFiles()?.forEach { it.deleteRecursively() } }
        }
    }

    fun computeStats(lib: LibraryData = library): ProfileStats {
        val totalSec = lib.progress.values.sumOf { it.positionSec.toLong() }
        val uniqueItems = (lib.history.map { it.item } + lib.favorites).distinctBy { "${it.apiName}|${it.url}" }
        val movies = uniqueItems.count { it.type in setOf(TvType.Movie, TvType.AnimeMovie, TvType.Documentary) }
        val series = uniqueItems.count { it.type in setOf(TvType.TvSeries, TvType.AsianDrama, TvType.Cartoon) }
        val anime = uniqueItems.count { it.type in setOf(TvType.Anime, TvType.OVA, TvType.AnimeMovie) }
        val providers = lib.history.groupingBy { it.item.apiName }.eachCount().entries
            .sortedByDescending { it.value }.take(5).map { it.key to it.value }
        return ProfileStats(
            totalWatchMinutes = totalSec / 60L,
            watchedCount = lib.watched.size,
            historyCount = lib.history.size,
            favoritesCount = lib.favorites.size,
            collectionsCount = lib.collections.size,
            moviesCount = movies,
            seriesCount = series,
            animeCount = anime,
            topProviders = providers,
        )
    }
}
