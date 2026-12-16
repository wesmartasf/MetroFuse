package com.metrolist.shared.local

import coil3.Uri
import coil3.map.Mapper
import coil3.request.Options
import coil3.toUri
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.withLocalReplayGain
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.LocalAudioSource
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.AVFoundation.AVMetadataCommonKeyAlbumName
import platform.AVFoundation.AVMetadataCommonKeyArtist
import platform.AVFoundation.AVMetadataCommonKeyArtwork
import platform.AVFoundation.AVMetadataCommonKeyCreationDate
import platform.AVFoundation.AVMetadataCommonKeyTitle
import platform.AVFoundation.AVMetadataCommonKeyType
import platform.AVFoundation.AVMetadataItem
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.commonKey
import platform.AVFoundation.commonMetadata
import platform.AVFoundation.dataValue
import platform.AVFoundation.duration
import platform.AVFoundation.metadata
import platform.AVFoundation.stringValue
import platform.CoreMedia.CMTimeGetSeconds
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.Foundation.writeToFile

/** Song IDs of music copied into the app start with this; the rest is the file name inside [IosLocalMusic.musicDirectory]. */
internal const val IOS_LOCAL_MUSIC_ID_PREFIX = "file:local-music/"
private const val ARTWORK_PREFIX = "local_music_artwork/"

/**
 * Local music on iOS: audio files the user picks are copied into the app's Application Support folder, their tags
 * are read with AVFoundation, and they are added to the library through [LocalLibraryImporter]. IDs and artwork paths
 * are stored relative to that folder, because the app's container path changes between installs and updates.
 */
@OptIn(ExperimentalForeignApi::class)
internal object IosLocalMusic {
    private val fileManager get() = NSFileManager.defaultManager

    private val supportDirectory: String
        get() = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String

    val musicDirectory: String get() = "$supportDirectory/local_music"
    private val artworkDirectory: String get() = "$supportDirectory/local_music_artwork"

    fun isLocalMusicId(id: String): Boolean = id.startsWith(IOS_LOCAL_MUSIC_ID_PREFIX)

    private fun pathFor(id: String): String? =
        id
            .takeIf(::isLocalMusicId)
            ?.removePrefix(IOS_LOCAL_MUSIC_ID_PREFIX)
            ?.takeIf { it.isNotBlank() && '/' !in it && it != "." && it != ".." }
            ?.let { "$musicDirectory/$it" }

    /** Copies [urls] into the app and adds them to the library. Files that fail to copy or read are counted in `failed`. */
    suspend fun import(
        database: MusicDatabase,
        urls: List<NSURL>,
    ): LocalMusicImportResult =
        withContext(Dispatchers.IO) {
            ensureDirectory(musicDirectory, excludeFromBackup = false)
            ensureDirectory(artworkDirectory, excludeFromBackup = true)
            var failed = 0
            val tracks =
                urls.mapNotNull { url ->
                    try {
                        val name = copyIntoLibrary(url)
                        readTrack(name)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        failed++
                        Logger.w("IosLocalMusic", "Could not import ${url.lastPathComponent}: ${error.message}")
                        null
                    }
                }
            val added = if (tracks.isEmpty()) 0 else LocalLibraryImporter(database).importTracks(tracks)
            LocalMusicImportResult(found = tracks.size, added = added, failed = failed)
        }

    /** The playable file for a local song, or null when [id] is not local music copied into the app. */
    suspend fun resolve(
        database: MusicDatabase?,
        id: String,
        song: SongItem?,
    ): PlaybackResource? {
        val path = pathFor(id) ?: return null
        if (!fileManager.fileExistsAtPath(path)) return null
        val resource =
            PlaybackResource(
                videoId = id,
                url = requireNotNull(NSURL.fileURLWithPath(path).absoluteString),
                headers = emptyMap(),
                loudnessDb = null,
                expiresAt = null,
                contentLengthBytes = fileSize(path),
                mimeType = mimeTypeFor(path),
                clientName = "local",
                profileId = "local-file",
                requireBoundedRange = false,
                durationSeconds = song?.duration?.takeIf { it > 0L },
            )
        return database?.withLocalReplayGain(resource) ?: resource
    }

    fun audioSource(database: () -> MusicDatabase?): LocalAudioSource =
        LocalAudioSource { id, song -> resolve(database(), id, song) }

    private fun copyIntoLibrary(source: NSURL): String {
        val accessed = source.startAccessingSecurityScopedResource()
        try {
            val sourcePath = requireNotNull(source.path) { "The file has no path" }
            val original = sanitizeFileName(source.lastPathComponent ?: "Track")
            val sourceSize = fileSize(sourcePath)
            // The same file picked again replaces nothing and keeps its library entry.
            val existing = original.takeIf { fileManager.fileExistsAtPath("$musicDirectory/$it") && fileSize("$musicDirectory/$it") == sourceSize }
            if (existing != null) return existing
            val name = uniqueFileName(original)
            val destination = NSURL.fileURLWithPath("$musicDirectory/$name")
            check(fileManager.copyItemAtURL(source, toURL = destination, error = null)) { "Could not copy the file" }
            return name
        } finally {
            if (accessed) source.stopAccessingSecurityScopedResource()
        }
    }

    private fun readTrack(name: String): LocalTrack {
        val path = "$musicDirectory/$name"
        val asset = AVURLAsset(uRL = NSURL.fileURLWithPath(path), options = null)
        val common = asset.commonMetadata.filterIsInstance<AVMetadataItem>()

        fun commonString(key: String?): String? =
            common.firstOrNull { it.commonKey == key }?.stringValue?.trim()?.takeIf(String::isNotEmpty)

        val all = asset.metadata.filterIsInstance<AVMetadataItem>()

        fun identifiedString(vararg identifiers: String): String? =
            all.firstOrNull { it.identifier in identifiers }?.stringValue?.trim()?.takeIf(String::isNotEmpty)

        val seconds = CMTimeGetSeconds(asset.duration)
        val id = IOS_LOCAL_MUSIC_ID_PREFIX + name
        return LocalTrack(
            uri = id,
            title = commonString(AVMetadataCommonKeyTitle) ?: name.substringBeforeLast('.'),
            durationSeconds = if (seconds.isFinite() && seconds > 0) seconds.toInt() else 0,
            artist = commonString(AVMetadataCommonKeyArtist),
            album = commonString(AVMetadataCommonKeyAlbumName),
            year = commonString(AVMetadataCommonKeyCreationDate)?.take(4)?.toIntOrNull(),
            trackNumber = parseLocalTrackNumber(identifiedString("id3/TRCK")),
            artworkUri = common.firstOrNull { it.commonKey == AVMetadataCommonKeyArtwork }?.let { saveArtwork(name, it) },
            albumArtist = identifiedString("id3/TPE2", "itsk/aART"),
            genre = commonString(AVMetadataCommonKeyType),
        )
    }

    private fun saveArtwork(
        name: String,
        item: AVMetadataItem,
    ): String? {
        val data = item.dataValue ?: return null
        val fileName = sanitizeFileName(name.substringBeforeLast('.')) + ".img"
        return if (data.writeToFile("$artworkDirectory/$fileName", atomically = true)) ARTWORK_PREFIX + fileName else null
    }

    /** Coil mapper that turns stored `local_music_artwork/…` paths into file URIs in the current container. */
    class ArtworkMapper : Mapper<String, Uri> {
        override fun map(
            data: String,
            options: Options,
        ): Uri? =
            data
                .takeIf { it.startsWith(ARTWORK_PREFIX) }
                ?.removePrefix(ARTWORK_PREFIX)
                ?.takeIf { it.isNotBlank() && '/' !in it }
                ?.let { NSURL.fileURLWithPath("$artworkDirectory/$it").absoluteString?.toUri() }
    }

    private fun uniqueFileName(name: String): String {
        if (!fileManager.fileExistsAtPath("$musicDirectory/$name")) return name
        val base = name.substringBeforeLast('.')
        val extension = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        var index = 2
        while (fileManager.fileExistsAtPath("$musicDirectory/$base ($index)$extension")) index++
        return "$base ($index)$extension"
    }

    private fun sanitizeFileName(name: String): String =
        name
            .replace('/', '_')
            .replace(':', '_')
            .trim()
            .trimStart('.')
            .ifBlank { "Track" }

    private fun ensureDirectory(
        path: String,
        excludeFromBackup: Boolean,
    ) {
        check(fileManager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)) {
            "Could not create $path"
        }
        if (excludeFromBackup) NSURL.fileURLWithPath(path).setResourceValue(true, NSURLIsExcludedFromBackupKey, error = null)
    }

    private fun fileSize(path: String): Long? =
        (fileManager.attributesOfItemAtPath(path, error = null)?.get(NSFileSize) as? NSNumber)?.longLongValue

    private fun mimeTypeFor(path: String): String? =
        when (path.substringAfterLast('.', "").lowercase()) {
            "mp3" -> "audio/mpeg"
            "m4a", "m4b", "mp4", "aac", "alac" -> "audio/mp4"
            "wav" -> "audio/wav"
            "aif", "aiff" -> "audio/aiff"
            "flac" -> "audio/flac"
            "caf" -> "audio/x-caf"
            else -> null
        }
}
