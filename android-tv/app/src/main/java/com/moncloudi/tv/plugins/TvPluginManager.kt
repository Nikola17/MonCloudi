package com.moncloudi.tv.plugins

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.utils.extractorApis
import com.moncloudi.tv.core.InstalledPlugin
import com.moncloudi.tv.core.TvLogger
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.tvMapper
import dalvik.system.PathClassLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

sealed interface PluginState {
    data object Loaded : PluginState
    data class Failed(val reason: String) : PluginState
}

/**
 * Native Android loader for CloudStream `.cs3` extensions.
 *
 * Unlike desktop (which needs dex2jar), Android TV executes `classes.dex` inside `.cs3` natively
 * via [PathClassLoader]. On Android 14+ (API 34+), dynamically loaded DEX archives must be
 * read-only (`setReadOnly()`) before passing them to the class loader.
 */
object TvPluginManager {
    private val mutex = Mutex()
    private val loaded = mutableMapOf<String, LoadedPlugin>()
    private var appContext: Context? = null

    val states = mutableStateMapOf<String, PluginState>()

    var revision by mutableIntStateOf(0)
        private set

    fun init(context: Context) {
        appContext = context.applicationContext
        LoadResponse.malIdPrefix = "MAL"
        LoadResponse.aniListIdPrefix = "AniList"
        LoadResponse.kitsuIdPrefix = "Kitsu"
        LoadResponse.simklIdPrefix = "Simkl"
    }

    fun notifyProvidersChanged() {
        revision++
    }

    val providers: List<MainAPI>
        get() {
            revision
            return synchronized(APIHolder.allProviders) { APIHolder.allProviders.toList() }
                .sortedBy { it.name.lowercase() }
        }

    private class LoadedPlugin(val instance: BasePlugin, val file: File)

    private fun safeName(name: String) = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
    private fun cs3File(internalName: String) = File(TvStore.pluginsDir, "${safeName(internalName)}.cs3")

    suspend fun loadInstalled() = withContext(Dispatchers.IO) {
        for (plugin in TvStore.settings.installedPlugins) {
            mutex.withLock { loadLocked(plugin) }
        }
    }

    suspend fun install(plugin: SitePlugin, repositoryUrl: String?) = withContext(Dispatchers.IO) {
        mutex.withLock {
            unloadLocked(plugin.internalName)
            val bytes = app.get(plugin.url, cacheTime = 0).body.bytes()
            val file = cs3File(plugin.internalName)
            if (file.exists()) {
                file.setWritable(true)
                file.delete()
            }
            file.writeBytes(bytes)
            // Required by Android 14+ (SecurityException if DEX archive is writable).
            file.setReadOnly()
            val entry = InstalledPlugin(
                internalName = plugin.internalName,
                name = plugin.name,
                version = plugin.version,
                url = plugin.url,
                repositoryUrl = repositoryUrl,
                description = plugin.description,
                language = plugin.language,
                iconUrl = plugin.iconUrl,
                authors = plugin.authors,
            )
            TvStore.updateSettings { s ->
                s.copy(installedPlugins = s.installedPlugins.filterNot { it.internalName == plugin.internalName } + entry)
            }
            loadLocked(entry)
        }
    }

    suspend fun uninstall(internalName: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            unloadLocked(internalName)
            val file = cs3File(internalName)
            if (file.exists()) {
                file.setWritable(true)
                file.delete()
            }
            states.remove(internalName)
            TvStore.updateSettings { s ->
                s.copy(installedPlugins = s.installedPlugins.filterNot { it.internalName == internalName })
            }
        }
    }

    suspend fun updateAll(): Int {
        var updated = 0
        val byRepo = TvStore.settings.installedPlugins.groupBy { it.repositoryUrl }
        for ((repoUrl, installed) in byRepo) {
            if (repoUrl == null) continue
            val available = runCatching { RepositoryManager.fetchPlugins(repoUrl) }.getOrDefault(emptyList())
            for (plugin in installed) {
                val remote = available.firstOrNull { it.internalName == plugin.internalName } ?: continue
                if (remote.version > plugin.version) {
                    runCatching { install(remote, repoUrl) }.onSuccess { updated++ }
                }
            }
        }
        return updated
    }

    private fun loadLocked(plugin: InstalledPlugin) {
        val name = plugin.internalName
        val file = cs3File(name)
        if (loaded.containsKey(name)) return
        val ctx = appContext ?: return
        try {
            if (!file.exists()) {
                states[name] = PluginState.Failed("Fichier manquant, réinstallez l'extension")
                return
            }
            // Enforce read-only before PathClassLoader (Android 14+ requirement).
            file.setReadOnly()
            val manifest = ZipFile(file).use { zip ->
                val entry = zip.getEntry("manifest.json") ?: error("manifest.json absent")
                zip.getInputStream(entry).use { tvMapper.readValue(it, BasePlugin.Manifest::class.java) }
            }
            val loader = PathClassLoader(file.absolutePath, ctx.classLoader)
            val clazz = loader.loadClass(manifest.pluginClassName)
            val instance = clazz.getDeclaredConstructor().newInstance() as BasePlugin
            instance.filename = file.absolutePath
            loaded[name] = LoadedPlugin(instance, file)
            // Some plugins subclass `com.lagradost.cloudstream3.plugins.Plugin` (load(Context)), others `BasePlugin` (load()).
            val loadWithCtx = runCatching { clazz.getMethod("load", Context::class.java) }.getOrNull()
            if (loadWithCtx != null) loadWithCtx.invoke(instance, ctx) else instance.load()
            states[name] = PluginState.Loaded
            revision++
            TvLogger.info("Extension Android TV chargée : ${manifest.name} v${manifest.version}")
        } catch (t: Throwable) {
            TvLogger.error("Échec chargement extension $name", t)
            states[name] = PluginState.Failed(t.message ?: t.javaClass.simpleName)
            revision++
        }
    }

    private fun unloadLocked(internalName: String) {
        val plugin = loaded.remove(internalName) ?: return
        runCatching { plugin.instance.beforeUnload() }
        val path = plugin.file.absolutePath
        val matching = synchronized(APIHolder.allProviders) {
            val found = APIHolder.allProviders.filter { it.sourcePlugin == path }
            APIHolder.allProviders.removeAll(found.toSet())
            found
        }
        matching.forEach { APIHolder.removePluginMapping(it) }
        synchronized(extractorApis) {
            extractorApis.removeAll(extractorApis.filter { it.sourcePlugin == path }.toSet())
        }
        revision++
    }
}
