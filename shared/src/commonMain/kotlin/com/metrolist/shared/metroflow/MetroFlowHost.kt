package com.metrolist.shared.metroflow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.metrolist.shared.ui.components.images.AsyncImage
import dev.metrofuse.api.AudioProvider
import dev.metrofuse.api.AudioSource
import dev.metrofuse.api.CatalogAlbum
import dev.metrofuse.api.CatalogArtist
import dev.metrofuse.api.CatalogPlaylist
import dev.metrofuse.api.CatalogProvider
import dev.metrofuse.api.HomeShelf
import dev.metrofuse.api.HookPhase
import dev.metrofuse.api.HttpRequest
import dev.metrofuse.api.HttpResponse
import dev.metrofuse.api.JsonService
import dev.metrofuse.api.Layer
import dev.metrofuse.api.LyricsProvider
import dev.metrofuse.api.LyricsResult
import dev.metrofuse.api.MatchCandidate
import dev.metrofuse.api.MetadataDocument
import dev.metrofuse.api.MetadataProvider
import dev.metrofuse.api.MetadataSource
import dev.metrofuse.api.NativeComponent
import dev.metrofuse.api.NativeScreen
import dev.metrofuse.api.Player
import dev.metrofuse.api.PluginContext
import dev.metrofuse.api.PluginNetwork
import dev.metrofuse.api.PluginResources
import dev.metrofuse.api.PluginSettings
import dev.metrofuse.api.PluginStorage
import dev.metrofuse.api.SearchProvider
import dev.metrofuse.api.SearchResult
import dev.metrofuse.api.ServiceContract
import dev.metrofuse.api.Subscription
import dev.metrofuse.api.Track
import dev.metrofuse.api.TrackIdentity
import dev.metrofuse.api.TrackMatcher
import dev.metrofuse.api.UiArtworkEnvironment
import dev.metrofuse.api.UiContext
import dev.metrofuse.api.UiPluginState
import dev.metrofuse.metroflow.MetroFlowPlugin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

private const val METROFLOW_ID = "metroflow"

/**
 * Hosts the MetroFlow UI on iOS without the MetroFuse plugin runtime. It answers MetroFlow's
 * `ui.*` services from [PlaceholderCatalog] and drives a [PlaceholderPlayer]. Replace these with
 * the real runtime and playback once they exist on iOS.
 */
internal class MetroFlowPlaceholderHost(
    override val scope: CoroutineScope,
    private val onUseOriginalUi: () -> Unit,
) : PluginContext {
    private val codec = Json { encodeDefaults = true }
    private val playerImpl = PlaceholderPlayer(scope)
    override val player: Player get() = playerImpl

    override val metadata: StateFlow<Track> =
        playerImpl.state.map { it.track }.stateIn(scope, SharingStarted.Eagerly, playerImpl.state.value.track)
    override val metadataDocument: StateFlow<MetadataDocument> =
        MutableStateFlow(MetadataDocument(TrackIdentity(""))).asStateFlow()

    /** Selected Home source, i.e. the "music.frontend" setting of the real host. */
    private val selectedSource = MutableStateFlow(PlaceholderCatalog.plugins.first().id)
    // Shared with the original interface so both show the same enabled plugins.
    private val enabledPlugins = PlaceholderPluginState.enabled
    private val hostSettings =
        MutableStateFlow<Map<String, JsonElement>>(
            mapOf(
                "appearance.pureBlack" to JsonPrimitive(true),
                "lyrics.autoScroll" to JsonPrimitive(true),
                "lyrics.clickToSeek" to JsonPrimitive(true),
                "content.hideExplicit" to JsonPrimitive(false),
                "content.language" to JsonPrimitive("SYSTEM"),
                "content.country" to JsonPrimitive("SYSTEM"),
            ),
        )

    val screens = mutableMapOf<String, NativeScreen>()

    private fun selectedPlugin(): PlaceholderPlugin? =
        selectedSource.value
            .takeIf { it in enabledPlugins.value }
            ?.let(PlaceholderCatalog::plugin)

    val environment: UiArtworkEnvironment =
        object : UiArtworkEnvironment {
            override val platform: String = "ios"
            override val destination: StateFlow<String> = MutableStateFlow("home").asStateFlow()
            override val pluginStates: Flow<List<UiPluginState>> =
                enabledPlugins.map { enabled ->
                    PlaceholderCatalog.plugins.map { UiPluginState(it.id, it.name, if (it.id in enabled) "Enabled" else "Disabled") }
                }
            override val homeShelves: Flow<List<HomeShelf>> =
                selectedSource.map { selectedPlugin()?.home.orEmpty() }

            override fun library(
                offset: Int,
                limit: Int,
            ): Flow<List<Track>> =
                flowOf(
                    PlaceholderCatalog.plugins
                        .flatMap { it.tracks.take(12) }
                        .drop(offset)
                        .take(limit),
                )

            @Composable
            override fun Render(
                point: String,
                fallback: @Composable () -> Unit,
            ) = fallback()

            @Composable
            override fun Artwork(
                url: String,
                description: String?,
                modifier: Modifier,
            ) = PlaceholderArtwork(url, description, modifier)
        }

    override suspend fun callService(
        name: String,
        request: JsonObject,
    ): JsonObject =
        when (name) {
            "ui.source/v1" -> sourceSnapshot()
            "ui.frontends/v1" -> frontends(request)
            "ui.search/v1" -> search(request)
            "ui.home/v1" -> buildJsonObject { put("shelves", codec.encodeToJsonElement(ListSerializer(HomeShelf.serializer()), selectedPlugin()?.home.orEmpty())) }
            "ui.collection/v1" -> collection(request)
            "ui.lyrics/v1" -> lyrics()
            "ui.settings/v1" -> settings(request)
            "ui.plugins/v1" -> plugins(request)
            else -> throw IllegalArgumentException("Service $name is not available in the iOS placeholder host")
        }

    private fun sourceSnapshot(): JsonObject {
        val plugin = selectedPlugin()
        return buildJsonObject {
            put("id", plugin?.id.orEmpty())
            put("offline", plugin == null)
            put("loggedIn", plugin?.accountName?.isNotBlank() == true)
            plugin?.let { put("title", it.homeTitle) }
            plugin?.accountName?.takeIf { it.isNotBlank() }?.let { put("accountName", it) }
        }
    }

    private fun frontends(request: JsonObject): JsonObject {
        (request["select"] as? JsonPrimitive)?.contentOrNull?.let { selection ->
            require(selection.isEmpty() || selection in enabledPlugins.value) { "Unavailable frontend" }
            selectedSource.value = selection
        }
        val sources = PlaceholderCatalog.plugins.filter { it.id in enabledPlugins.value }
        return buildJsonObject {
            put("selected", selectedSource.value.takeIf { id -> sources.any { it.id == id } }.orEmpty())
            put(
                "sources",
                buildJsonArray {
                    sources.forEach { source ->
                        add(
                            buildJsonObject {
                                put("id", source.id)
                                put("title", source.homeTitle)
                            },
                        )
                    }
                },
            )
        }
    }

    private fun search(request: JsonObject): JsonObject {
        val query = request["query"]?.jsonPrimitive?.contentOrNull.orEmpty().take(250)
        val limit = (request["limit"]?.jsonPrimitive?.intOrNull ?: 40).coerceIn(1, 100)
        val result = selectedPlugin()?.search(query, limit) ?: SearchResult(emptyList())
        return buildJsonObject { put("results", codec.encodeToJsonElement(SearchResult.serializer(), result)) }
    }

    private fun collection(request: JsonObject): JsonObject {
        val id = request["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val owner = PlaceholderCatalog.ownerOf(id)
        val item: JsonElement? =
            when (request["kind"]?.jsonPrimitive?.contentOrNull) {
                "album" -> owner?.albums?.firstOrNull { it.id == id }?.let { codec.encodeToJsonElement(CatalogAlbum.serializer(), it) }
                "artist" -> owner?.artists?.firstOrNull { it.id == id }?.let { codec.encodeToJsonElement(CatalogArtist.serializer(), it) }
                "playlist" -> owner?.playlists?.firstOrNull { it.id == id }?.let { codec.encodeToJsonElement(CatalogPlaylist.serializer(), it) }
                else -> null
            }
        return buildJsonObject { if (item != null) put("item", item) }
    }

    private fun lyrics(): JsonObject {
        val track = playerImpl.state.value.track
        val result = PlaceholderCatalog.lyrics(track)
        return buildJsonObject {
            put("trackId", track.id)
            if (result != null) put("lyrics", codec.encodeToJsonElement(LyricsResult.serializer(), result))
        }
    }

    private fun settings(request: JsonObject): JsonObject {
        when ((request["action"] as? JsonPrimitive)?.contentOrNull ?: "snapshot") {
            "set" -> {
                val key = (request["key"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val value = request["value"]
                if (key in hostSettings.value && value != null) hostSettings.value = hostSettings.value + (key to value)
            }

            "openOriginal", "useOriginalUi" -> onUseOriginalUi()
        }
        val values = hostSettings.value
        fun bool(
            key: String,
            title: String,
            category: String,
        ) = buildJsonObject {
            put("key", key)
            put("title", title)
            put("category", category)
            put("type", "boolean")
            put("value", (values[key] as? JsonPrimitive)?.booleanOrNull == true)
        }
        fun text(
            key: String,
            title: String,
            category: String,
        ) = buildJsonObject {
            put("key", key)
            put("title", title)
            put("category", category)
            put("type", "string")
            put("value", (values[key] as? JsonPrimitive)?.contentOrNull.orEmpty())
        }
        return buildJsonObject {
            put("platform", "ios")
            put(
                "settings",
                buildJsonArray {
                    add(bool("appearance.pureBlack", "Pure black dark mode", "Appearance"))
                    add(bool("lyrics.autoScroll", "Auto-scroll lyrics", "Lyrics"))
                    add(bool("lyrics.clickToSeek", "Tap lyrics to seek", "Lyrics"))
                    add(text("content.language", "Content language", "Content & Region"))
                    add(text("content.country", "Content country", "Content & Region"))
                    add(bool("content.hideExplicit", "Hide explicit tracks", "Content & Region"))
                },
            )
        }
    }

    private fun plugins(request: JsonObject): JsonObject {
        val id = (request["id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        when ((request["action"] as? JsonPrimitive)?.contentOrNull ?: "snapshot") {
            "enable" -> PlaceholderPluginState.setEnabled(id, true)
            "disable" -> {
                PlaceholderPluginState.setEnabled(id, false)
                if (selectedSource.value == id) {
                    selectedSource.value = PlaceholderCatalog.plugins.firstOrNull { it.id in enabledPlugins.value }?.id.orEmpty()
                }
            }
            "setUiApp" -> if (id.isBlank()) onUseOriginalUi()
            "setSafeMode" -> if ((request["enabled"] as? JsonPrimitive)?.booleanOrNull != false) onUseOriginalUi()
            "uninstall", "reload", "installMarketplace" ->
                throw UnsupportedOperationException("Plugin management is not available on iOS yet")
        }
        return buildJsonObject {
            put(
                "plugins",
                buildJsonArray {
                    PlaceholderCatalog.plugins.forEach { plugin ->
                        add(
                            buildJsonObject {
                                put("id", plugin.id)
                                put("name", plugin.name)
                                put("version", "0.0.0-placeholder")
                                put("author", plugin.author)
                                put("description", plugin.description)
                                put("runtime", "placeholder")
                                val enabled = plugin.id in enabledPlugins.value
                                put("state", if (enabled) "Enabled" else "Disabled")
                                put("phase", if (enabled) "ACTIVE" else "STOPPED")
                                put("enabled", enabled)
                                put("capabilities", buildJsonArray { add(JsonPrimitive("home")); add(JsonPrimitive("search")) })
                                put("hasLogin", false)
                                put("loggedIn", plugin.accountName.isNotBlank())
                                put("settings", buildJsonArray {})
                            },
                        )
                    }
                },
            )
            put(
                "uiApps",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("id", METROFLOW_ID)
                            put("name", "MetroFlow")
                            put("active", true)
                        },
                    )
                },
            )
            put("marketplace", buildJsonArray {})
            put("marketplaceUrl", "")
        }
    }

    override fun registerUi(
        point: String,
        screen: NativeScreen,
        layer: Layer,
    ) {
        if (layer == Layer.REPLACE) screens[point] = screen
    }

    // The rest of the plugin API has no iOS runtime yet; registrations are accepted and ignored.
    override val settings: PluginSettings =
        object : PluginSettings {
            override val values: StateFlow<Map<String, JsonElement>> = MutableStateFlow(emptyMap<String, JsonElement>()).asStateFlow()

            override suspend fun set(
                key: String,
                value: JsonElement,
            ) = Unit
        }
    override val storage: PluginStorage =
        object : PluginStorage {
            private val values = mutableMapOf<String, JsonElement?>()

            override suspend fun get(key: String) = values[key]

            override suspend fun set(
                key: String,
                value: JsonElement?,
            ) {
                values[key] = value
            }
        }
    override val network: PluginNetwork =
        object : PluginNetwork {
            override suspend fun request(request: HttpRequest): HttpResponse =
                throw UnsupportedOperationException("Plugin networking is not available on iOS yet")
        }
    override val resources: PluginResources =
        object : PluginResources {
            override suspend fun readAsset(path: String): ByteArray = throw UnsupportedOperationException("No plugin assets on iOS yet")

            override val platformResources: Any? = null
        }
    override val matcher: TrackMatcher =
        object : TrackMatcher {
            override fun selectSafeCandidates(
                metadata: Track,
                candidates: List<MatchCandidate>,
                providerOrder: List<String>,
                maximumCandidates: Int,
            ): List<MatchCandidate> = candidates.take(maximumCandidates)
        }

    override fun registerComponent(
        type: String,
        component: NativeComponent,
    ) = Unit

    override fun registerService(
        name: String,
        service: JsonService,
    ) = Unit

    override fun registerContract(contract: ServiceContract) = Unit

    override fun registerHook(
        name: String,
        phase: HookPhase,
        observer: JsonService,
    ) = Unit

    override fun subscribe(
        event: String,
        handler: suspend (JsonObject) -> Unit,
    ): Subscription = Subscription {}

    override suspend fun publish(
        event: String,
        payload: JsonObject,
    ) = Unit

    override fun registerMetadata(provider: MetadataProvider) = Unit

    override fun registerMetadataSource(provider: MetadataSource) = Unit

    override fun registerAudio(
        id: String,
        provider: AudioProvider,
    ) = Unit

    override fun registerAudioSource(provider: AudioSource) = Unit

    override fun registerLyricsProvider(provider: LyricsProvider) = Unit

    override fun registerSearchProvider(provider: SearchProvider) = Unit

    override fun registerCatalogProvider(provider: CatalogProvider) = Unit

    override fun log(message: String) = println("MetroFlow: $message")
}

/** Placeholder items have no artwork: show a tinted tile with the item's initial instead. */
@Composable
internal fun PlaceholderArtwork(
    url: String,
    description: String?,
    modifier: Modifier,
) {
    if (url.isNotBlank()) {
        AsyncImage(url = url, modifier = modifier, contentDescription = description)
        return
    }
    val seed = description.orEmpty()
    val hue = ((seed.hashCode() and 0x7FFFFFFF) % 360).toFloat()
    Box(
        modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(4))
            .background(Brush.linearGradient(listOf(Color.hsv(hue, 0.55f, 0.55f), Color.hsv((hue + 40f) % 360f, 0.65f, 0.25f)))),
        contentAlignment = Alignment.Center,
    ) {
        Text(seed.firstOrNull()?.uppercase().orEmpty(), color = Color.White.copy(alpha = 0.85f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}

/**
 * iOS entry for the MetroFlow interface. "Settings → Use original interface" and choosing no UI
 * app in Plugins call [onUseOriginalUi], which returns to the built-in screens.
 */
@Composable
fun MetroFlowApp(onUseOriginalUi: () -> Unit) {
    val scope = rememberCoroutineScope()
    val host = remember { MetroFlowPlaceholderHost(scope, onUseOriginalUi) }
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(host) {
        MetroFlowPlugin().start(host)
        started = true
    }
    var route by remember { mutableStateOf("app") }
    val ui =
        remember(host) {
            UiContext(
                player = host.player,
                metadata = host.metadata,
                navigate = { target ->
                    route =
                        when (target) {
                            "settings" -> "ui.settings"
                            "plugins" -> "ui.plugins"
                            else -> "app"
                        }
                },
                extensions = host.environment,
            )
        }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        if (started) {
            val point = if (route == "app") "ui.app" else route
            (host.screens[point] ?: host.screens["ui.app"])?.Content(ui)
        }
    }
}
