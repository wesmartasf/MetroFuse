package com.metrolist.shared.plugins.mfp

import dev.metrofuse.api.HomeRequest
import dev.metrofuse.api.HomeShelf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** Saves installed archives and each plugin's data on the device. */
internal interface MfpStore {
    fun archives(): List<ByteArray>

    fun saveArchive(
        id: String,
        bytes: ByteArray,
    )

    fun deleteArchive(id: String)

    fun readText(
        id: String,
        name: String,
    ): String?

    fun writeText(
        id: String,
        name: String,
        text: String,
    )
}

internal expect fun mfpStore(): MfpStore

/** Home source IDs of imported plugins are this prefix plus the plugin ID. */
const val MFP_HOME_PREFIX = "mfp:"

/** The running imported plugin a Home source ID names, if it provides Home. */
fun mfpHomePlugin(
    source: String,
    plugins: List<MfpPluginInfo>,
): MfpPluginInfo? =
    source
        .takeIf { it.startsWith(MFP_HOME_PREFIX) }
        ?.removePrefix(MFP_HOME_PREFIX)
        ?.let { id -> plugins.firstOrNull { it.id == id && it.providesHome } }

enum class MfpState { DISABLED, STARTING, ACTIVE, FAILED }

/** One imported `.mfp` plugin as shown in the Plugins page. */
data class MfpPluginInfo(
    val id: String,
    val name: String,
    val author: String,
    val version: String,
    val description: String,
    val homeTitle: String?,
    val state: MfpState,
    val error: String? = null,
    val warnings: List<String> = emptyList(),
) {
    /** True when this plugin is running and registered a Home. */
    val providesHome: Boolean get() = state == MfpState.ACTIVE && homeTitle != null
}

/**
 * Experimental: imports, runs and removes `.mfp` JavaScript plugins on iOS. Imported plugins start
 * disabled, as on the other hosts, and are kept across restarts; which ones are enabled is not
 * remembered yet.
 */
object MfpPlugins {
    private val store: MfpStore by lazy { mfpStore() }
    private val http by lazy { MfpRuntime.httpClient() }
    private val mutex = Mutex()
    private val packages = mutableMapOf<String, MfpPackage>()
    private val runtimes = mutableMapOf<String, MfpRuntime>()
    private val _plugins = MutableStateFlow<List<MfpPluginInfo>>(emptyList())
    private var restored = false

    val plugins: StateFlow<List<MfpPluginInfo>> = _plugins.asStateFlow()

    /** Loads plugins saved by earlier sessions. Safe to call more than once. */
    suspend fun restore() =
        mutex.withLock {
            if (restored) return@withLock
            restored = true
            for (bytes in store.archives()) {
                try {
                    val pkg = parseMfpPackage(bytes)
                    packages[pkg.manifest.id] = pkg
                    publish(pkg, MfpState.DISABLED)
                } catch (error: MfpException) {
                    println("MFP: skipped a saved plugin: ${error.message}")
                }
            }
        }

    /** Validates and installs (or updates) a plugin from `.mfp` bytes; returns its name. */
    suspend fun import(bytes: ByteArray): String =
        mutex.withLock {
            val pkg = parseMfpPackage(bytes)
            val id = pkg.manifest.id
            runtimes.remove(id)?.stop()
            store.saveArchive(id, bytes)
            packages[id] = pkg
            publish(pkg, MfpState.DISABLED)
            pkg.manifest.name
        }

    suspend fun setEnabled(
        id: String,
        enabled: Boolean,
    ) = mutex.withLock {
        val pkg = packages[id] ?: return@withLock
        if (!enabled) {
            runtimes.remove(id)?.stop()
            publish(pkg, MfpState.DISABLED)
            return@withLock
        }
        if (id in runtimes) return@withLock
        publish(pkg, MfpState.STARTING)
        val runtime = MfpRuntime(pkg, loadData(id), http) { message -> println("MFP[$id]: $message") }
        try {
            runtime.start()
            runtimes[id] = runtime
            publish(pkg, MfpState.ACTIVE, homeTitle = if (runtime.capabilities.home) homeTitle(pkg) else null)
        } catch (error: CancellationException) {
            publish(pkg, MfpState.DISABLED)
            throw error
        } catch (error: Throwable) {
            publish(pkg, MfpState.FAILED, error = error.message ?: error::class.simpleName)
        }
    }

    suspend fun remove(id: String) =
        mutex.withLock {
            runtimes.remove(id)?.stop()
            packages.remove(id)
            store.deleteArchive(id)
            _plugins.update { list -> list.filterNot { it.id == id } }
        }

    /** Home shelves from a running plugin. */
    suspend fun home(
        id: String,
        language: String,
        country: String,
    ): List<HomeShelf> {
        val runtime = mutex.withLock { runtimes[id] } ?: throw MfpException("The plugin isn't running")
        val request = json.encodeToJsonElement(HomeRequest.serializer(), HomeRequest(language, country))
        return json.decodeFromJsonElement(ListSerializer(HomeShelf.serializer()), runtime.invoke("home", request))
    }

    private fun homeTitle(pkg: MfpPackage): String = pkg.manifest.home?.title ?: pkg.manifest.name

    private fun publish(
        pkg: MfpPackage,
        state: MfpState,
        homeTitle: String? = null,
        error: String? = null,
    ) {
        val manifest = pkg.manifest
        val info =
            MfpPluginInfo(
                id = manifest.id,
                name = manifest.name,
                author = manifest.author,
                version = manifest.version,
                description = manifest.description,
                homeTitle = homeTitle,
                state = state,
                error = error,
                warnings = pkg.warnings,
            )
        _plugins.update { list ->
            if (list.any { it.id == info.id }) list.map { if (it.id == info.id) info else it } else list + info
        }
    }

    private fun loadData(id: String): MfpPluginData {
        val storage =
            store.readText(id, STORAGE_FILE)?.let { runCatching { json.decodeFromString(stringMap, it) }.getOrNull() }.orEmpty()
        val settings =
            store.readText(id, SETTINGS_FILE)?.let { runCatching { json.decodeFromString(elementMap, it) }.getOrNull() }.orEmpty()
        val data = MfpPluginData(storage.toMutableMap(), settings.toMutableMap()) {}
        return MfpPluginData(data.storage, data.settings) {
            store.writeText(id, STORAGE_FILE, json.encodeToString(stringMap, data.storage))
            store.writeText(id, SETTINGS_FILE, json.encodeToString(elementMap, data.settings))
        }
    }

    private const val STORAGE_FILE = "storage.json"
    private const val SETTINGS_FILE = "settings.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val stringMap = MapSerializer(String.serializer(), String.serializer())
    private val elementMap = MapSerializer(String.serializer(), JsonElement.serializer())
}
