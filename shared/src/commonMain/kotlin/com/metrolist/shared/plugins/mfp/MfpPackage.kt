package com.metrolist.shared.plugins.mfp

import com.metrolist.shared.deviceconnect.DeviceCrypto
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/** Plugin API version this host speaks; manifests must name it exactly. */
internal const val MFP_API_VERSION = "1.1.0"

internal const val MFP_MAX_ARCHIVE_BYTES = 16 * 1024 * 1024
private const val MFP_MAX_ENTRIES = 512
private const val MFP_MAX_ENTRY_BYTES = 8 * 1024 * 1024
private const val MFP_MAX_TOTAL_BYTES = 32 * 1024 * 1024

private val pluginId = Regex("^[a-z0-9]+(?:[._-][a-z0-9]+)*$")
private val stableVersion = Regex("^\\d+\\.\\d+\\.\\d+$")

class MfpException(
    message: String,
) : Exception(message)

@Serializable
internal data class MfpHome(
    val title: String? = null,
    val icon: String? = null,
)

/** The `manifest.json` of an `.mfp` archive, as documented for plugin API 1.1.0. */
@Serializable
internal data class MfpManifest(
    val id: String,
    val name: String,
    val author: String = "",
    val version: String,
    val api: String,
    val runtime: String,
    val platforms: List<String> = emptyList(),
    val script: String? = null,
    val capabilities: List<String> = emptyList(),
    val home: MfpHome? = null,
    val icon: String? = null,
    val description: String = "",
    val dependencies: Map<String, String> = emptyMap(),
    val minimumHostVersion: String? = null,
    val settings: List<JsonObject> = emptyList(),
    val integrity: Map<String, String> = emptyMap(),
) {
    val hasHome: Boolean get() = "home" in capabilities
}

/** A validated `.mfp` archive: its manifest, files, and anything worth warning about. */
internal class MfpPackage(
    val manifest: MfpManifest,
    private val files: Map<String, ByteArray>,
    val warnings: List<String>,
) {
    fun text(path: String): String? = files[path]?.decodeToString()

    val entryScript: String get() = requireNotNull(manifest.script)

    /** Default value of each declared setting, keyed by setting key. */
    val settingDefaults: Map<String, JsonElement> =
        manifest.settings
            .mapNotNull { definition ->
                val key = (definition["key"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                definition["default"]?.let { key to it }
            }.toMap()

    /** Checks [value] against the manifest's definition of [key]; returns an error, or null when valid. */
    fun settingError(
        key: String,
        value: JsonElement,
    ): String? {
        val definition =
            manifest.settings.firstOrNull { (it["key"] as? JsonPrimitive)?.contentOrNull == key }
                ?: return "Unknown setting $key"
        val primitive = value as? JsonPrimitive
        return when ((definition["type"] as? JsonPrimitive)?.contentOrNull?.uppercase()) {
            "BOOLEAN" -> if (primitive?.booleanOrNull == null) "$key must be a boolean" else null
            "STRING" -> if (primitive?.isString != true) "$key must be a string" else null
            "OBJECT" -> if (value !is JsonObject) "$key must be an object" else null
            "ENUM" -> {
                val options = definition["options"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
                if (primitive?.isString != true || primitive.content !in options) "$key must be one of $options" else null
            }
            "NUMBER" -> {
                val number = primitive?.takeUnless { it.isString }?.doubleOrNull
                val minimum = (definition["minimum"] as? JsonPrimitive)?.doubleOrNull
                val maximum = (definition["maximum"] as? JsonPrimitive)?.doubleOrNull
                when {
                    number == null -> "$key must be a number"
                    minimum != null && number < minimum -> "$key must be at least $minimum"
                    maximum != null && number > maximum -> "$key must be at most $maximum"
                    else -> null
                }
            }
            else -> "Setting $key has an unsupported type"
        }
    }
}

/** Reads every file entry of a ZIP archive, enforcing the given limits. */
internal expect fun readZipEntries(
    archive: ByteArray,
    maxEntries: Int,
    maxEntryBytes: Int,
    maxTotalBytes: Int,
): Map<String, ByteArray>

private val manifestJson = Json { ignoreUnknownKeys = true }

/** A relative archive path using `/`, without `.`/`..` segments, drive letters or control characters. */
internal fun isSafeArchivePath(path: String): Boolean =
    path.isNotEmpty() &&
        !path.startsWith('/') &&
        '\\' !in path &&
        ':' !in path &&
        path.none { it.code < 0x20 } &&
        path.split('/').none { it.isEmpty() || it == "." || it == ".." }

/** Opens and validates an `.mfp` archive, the way the desktop and Android hosts do before installing. */
internal fun parseMfpPackage(bytes: ByteArray): MfpPackage {
    if (bytes.size > MFP_MAX_ARCHIVE_BYTES) throw MfpException("The plugin file is larger than 16 MB")
    val files =
        try {
            readZipEntries(bytes, MFP_MAX_ENTRIES, MFP_MAX_ENTRY_BYTES, MFP_MAX_TOTAL_BYTES)
        } catch (error: MfpException) {
            throw error
        } catch (error: Exception) {
            throw MfpException("This isn't a valid .mfp file (${error.message ?: "unreadable ZIP"})")
        }
    files.keys.firstOrNull { !isSafeArchivePath(it) }?.let { throw MfpException("Unsafe path in plugin: $it") }
    val manifestBytes = files["manifest.json"] ?: throw MfpException("The plugin has no manifest.json")
    val manifest =
        try {
            manifestJson.decodeFromString(MfpManifest.serializer(), manifestBytes.decodeToString())
        } catch (error: SerializationException) {
            throw MfpException("Invalid manifest.json: ${error.message}")
        } catch (error: IllegalArgumentException) {
            throw MfpException("Invalid manifest.json: ${error.message}")
        }
    if (!pluginId.matches(manifest.id)) throw MfpException("Invalid plugin ID ${manifest.id}")
    if (!stableVersion.matches(manifest.version)) throw MfpException("Invalid plugin version ${manifest.version}")
    if (manifest.api != MFP_API_VERSION) throw MfpException("Plugin needs API ${manifest.api}; this build supports $MFP_API_VERSION")
    if (manifest.runtime != "javascript") throw MfpException("Only JavaScript plugins (.mfp) can run on iOS")
    val script = manifest.script ?: throw MfpException("The manifest has no script entry")
    if (!isSafeArchivePath(script) || script !in files) throw MfpException("The entry script $script is missing")
    if (manifest.dependencies.isNotEmpty()) throw MfpException("Plugins with dependencies are not supported on iOS yet")
    for ((path, expected) in manifest.integrity) {
        val data = files[path] ?: throw MfpException("Integrity list names a missing file: $path")
        if (!DeviceCrypto.sha256(data).toHex().equals(expected, ignoreCase = true)) {
            throw MfpException("Integrity check failed for $path")
        }
    }
    val warnings =
        buildList {
            if ("ios" !in manifest.platforms) {
                add("Made for ${manifest.platforms.joinToString().ifEmpty { "no platforms" }}, not iOS. It may not work fully.")
            }
            if (manifest.integrity.isEmpty()) add("The archive has no integrity hashes.")
            manifest.minimumHostVersion?.let { add("Needs MetroFuse $it or later; this isn't checked on iOS yet.") }
        }
    return MfpPackage(manifest, files, warnings)
}

private fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
