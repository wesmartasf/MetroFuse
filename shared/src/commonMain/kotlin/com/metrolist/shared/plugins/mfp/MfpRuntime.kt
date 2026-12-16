package com.metrolist.shared.plugins.mfp

import com.dokar.quickjs.ModuleContent
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.define
import com.dokar.quickjs.moduleLoader
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.headers
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.http.content.TextContent
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

// Limits match the documented desktop/Android JavaScript runtime.
private const val MEMORY_LIMIT_BYTES = 32L * 1024 * 1024
private const val STACK_LIMIT_BYTES = 512L * 1024
private const val CALL_DEADLINE_MS = 30_000L
private const val DISPOSE_DEADLINE_MS = 2_000L
private const val HTTP_MAX_BYTES = 2 * 1024 * 1024
private const val STORAGE_MAX_KEYS = 1024
private const val STORAGE_MAX_BYTES = 1024 * 1024
private const val LOG_MAX_CHARS = 2_000

private val httpMethods = setOf("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE")
private val urlSecrets = Regex("([?&][^=&#]+=)[^&#]*")

/** What a started plugin registered, reported by the JavaScript host. */
@Serializable
internal data class MfpCapabilities(
    val home: Boolean = false,
    val login: Boolean = false,
    val search: List<String> = emptyList(),
    val catalog: List<String> = emptyList(),
    val lyrics: List<String> = emptyList(),
    val audio: List<String> = emptyList(),
    val metadata: List<String> = emptyList(),
    val services: List<String> = emptyList(),
)

/** Plugin-owned JSON storage and settings values; [save] persists both. */
internal class MfpPluginData(
    val storage: MutableMap<String, String>,
    val settings: MutableMap<String, JsonElement>,
    val save: () -> Unit,
)

/** Resolves an ES module specifier relative to the importing module, staying inside the archive. */
internal fun resolveModulePath(
    base: String,
    requested: String,
): String {
    if (!requested.startsWith("./") && !requested.startsWith("../")) return requested
    val parts = base.split('/').dropLast(1).toMutableList()
    for (segment in requested.split('/')) {
        when (segment) {
            "", "." -> Unit
            ".." -> if (parts.isEmpty()) return "../$requested" else parts.removeAt(parts.lastIndex)
            else -> parts += segment
        }
    }
    return parts.joinToString("/")
}

private val json = Json { ignoreUnknownKeys = true }

/**
 * One running `.mfp` plugin: a QuickJS context (QuickJS-KT, as on desktop and Android) with the
 * plugin's ES modules, the [MFP_HOST_SHIM] host object and native log/HTTP/storage/settings.
 * Every call is serialized onto one dispatcher because a QuickJS context is single-threaded.
 */
internal class MfpRuntime(
    private val pkg: MfpPackage,
    private val data: MfpPluginData,
    private val http: HttpClient,
    private val log: (String) -> Unit,
) {
    private val dispatcher = Dispatchers.Default.limitedParallelism(1)
    private var quickJs: QuickJs? = null

    var capabilities: MfpCapabilities = MfpCapabilities()
        private set

    suspend fun start() =
        withContext(dispatcher) {
            val loader =
                moduleLoader {
                    normalize { base, requested -> resolveModulePath(base, requested) }
                    load { name -> pkg.text(name)?.takeIf { isSafeArchivePath(name) }?.let { ModuleContent.Source(it) } }
                }
            val js = QuickJs.create(dispatcher, loader)
            try {
                js.memoryLimit = MEMORY_LIMIT_BYTES
                js.maxStackSize = STACK_LIMIT_BYTES
                js.evaluationTimeoutMillis = CALL_DEADLINE_MS
                defineNative(js)
                js.evaluate<Any?>(MFP_HOST_SHIM, "metrofuse-host.js")
                val entry = pkg.entryScript
                js.evaluate<Any?>(requireNotNull(pkg.text(entry)), entry, asModule = true)
                withTimeout(CALL_DEADLINE_MS) { js.evaluate<Any?>("await globalThis.__mf.start();", "metrofuse-init.js") }
                capabilities =
                    json.decodeFromString(
                        MfpCapabilities.serializer(),
                        js.evaluate<String>("globalThis.__mf.capabilities()", "metrofuse-capabilities.js"),
                    )
                quickJs = js
            } catch (error: Throwable) {
                js.close()
                throw error
            }
        }

    /** Calls a registered callback (`home`, `search`, `catalog`, `audio`) with a JSON argument. */
    suspend fun invoke(
        kind: String,
        argument: JsonElement,
    ): JsonElement =
        withContext(dispatcher) {
            val js = quickJs ?: throw MfpException("The plugin isn't running")
            val code =
                "JSON.stringify((await globalThis.__mf.invoke(${JsonPrimitive(kind)}, " +
                    "JSON.parse(${JsonPrimitive(argument.toString())}))) ?? null)"
            val result = withTimeout(CALL_DEADLINE_MS) { js.evaluate<String>(code, "metrofuse-call.js") }
            json.parseToJsonElement(result)
        }

    suspend fun stop() =
        withContext(dispatcher) {
            val js = quickJs ?: return@withContext
            quickJs = null
            try {
                withTimeout(DISPOSE_DEADLINE_MS) { js.evaluate<Any?>("await globalThis.__mf.dispose();", "metrofuse-dispose.js") }
            } catch (_: Throwable) {
                // Dispose is best-effort cleanup, as on the other hosts.
            } finally {
                js.close()
            }
        }

    private fun defineNative(js: QuickJs) {
        js.define("__mfNative") {
            function<String?>("log") { args ->
                val message = args.firstOrNull()?.toString().orEmpty()
                log(message.replace(urlSecrets, "$1…").take(LOG_MAX_CHARS))
                null
            }
            function<String?>("loginState") { null }
            asyncFunction<String>("http") { args -> httpRequest(args.firstOrNull()?.toString().orEmpty()) }
            function<String?>("storageGet") { args -> data.storage[args.firstOrNull()?.toString().orEmpty()] }
            function<String?>("storageSet") { args ->
                val key = args.getOrNull(0)?.toString().orEmpty()
                val value = args.getOrNull(1)?.toString() ?: "null"
                val updated = data.storage.toMutableMap().apply { put(key, value) }
                if (updated.size > STORAGE_MAX_KEYS) throw MfpException("Plugin storage is limited to $STORAGE_MAX_KEYS keys")
                if (updated.entries.sumOf { it.key.length + it.value.length } > STORAGE_MAX_BYTES) {
                    throw MfpException("Plugin storage is limited to 1 MB")
                }
                data.storage[key] = value
                data.save()
                null
            }
            function<String?>("storageRemove") { args ->
                if (data.storage.remove(args.firstOrNull()?.toString().orEmpty()) != null) data.save()
                null
            }
            function<String>("settingsAll") { JsonObject(pkg.settingDefaults + data.settings).toString() }
            function<String?>("settingsGet") { args ->
                val key = args.firstOrNull()?.toString().orEmpty()
                (data.settings[key] ?: pkg.settingDefaults[key])?.toString()
            }
            function<String?>("settingsSet") { args ->
                val key = args.getOrNull(0)?.toString().orEmpty()
                val value = args.getOrNull(1)?.toString()?.let(json::parseToJsonElement) ?: JsonNull
                pkg.settingError(key, value)?.let { throw MfpException(it) }
                data.settings[key] = value
                data.save()
                null
            }
        }
    }

    /** `host.http`: UTF-8 text bodies up to 2 MiB, at most 30 s, redirects returned to the plugin. */
    private suspend fun httpRequest(requestJson: String): String {
        val request = json.parseToJsonElement(requestJson).jsonObject
        val url = (request["url"] as? JsonPrimitive)?.contentOrNull ?: throw MfpException("http needs a url")
        val scheme = Url(url).protocol.name
        if (scheme != "https" && scheme != "http") throw MfpException("Only http and https URLs are allowed")
        val method = ((request["method"] as? JsonPrimitive)?.contentOrNull ?: "GET").uppercase()
        if (method !in httpMethods) throw MfpException("Unsupported HTTP method $method")
        val maxBytes = ((request["maxBytes"] as? JsonPrimitive)?.intOrNull ?: HTTP_MAX_BYTES).coerceIn(1, HTTP_MAX_BYTES)
        val timeoutMs = ((request["timeoutMs"] as? JsonPrimitive)?.longOrNull ?: CALL_DEADLINE_MS).coerceIn(1, CALL_DEADLINE_MS)
        val requestHeaders =
            (request["headers"] as? JsonObject)
                ?.mapNotNull { (name, value) -> (value as? JsonPrimitive)?.contentOrNull?.let { name to it } }
                .orEmpty()
        val contentType =
            requestHeaders.firstOrNull { it.first.equals(HttpHeaders.ContentType, ignoreCase = true) }?.second
        val body = (request["body"] as? JsonPrimitive)?.contentOrNull
        if (body != null && body.length > HTTP_MAX_BYTES) throw MfpException("HTTP request body is larger than 2 MB")
        val response =
            http.request(url) {
                this.method = HttpMethod.parse(method)
                timeout { requestTimeoutMillis = timeoutMs }
                headers {
                    requestHeaders
                        .filterNot { (name, _) ->
                            name.equals(HttpHeaders.ContentType, ignoreCase = true) ||
                                name.equals(HttpHeaders.ContentLength, ignoreCase = true)
                        }.forEach { (name, value) -> append(name, value) }
                }
                if (body != null) {
                    setBody(TextContent(body, contentType?.let(ContentType::parse) ?: ContentType.Application.Json))
                }
            }
        val bytes = response.bodyAsChannel().readRemaining(maxBytes.toLong() + 1).readByteArray()
        if (bytes.size > maxBytes) throw MfpException("HTTP response is larger than $maxBytes bytes")
        return buildJsonObject {
            put("status", response.status.value)
            put(
                "headers",
                buildJsonObject {
                    response.headers.entries().forEach { (name, values) -> put(name.lowercase(), values.joinToString(", ")) }
                },
            )
            put("body", bytes.decodeToString())
        }.toString()
    }

    companion object {
        /** A client without the app's cookies, sessions or auth, as the plugin docs require. */
        fun httpClient(): HttpClient =
            HttpClient {
                followRedirects = false
                expectSuccess = false
                install(HttpTimeout) { requestTimeoutMillis = CALL_DEADLINE_MS }
            }
    }
}
