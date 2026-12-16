package com.metrolist.shared.metroflow

import dev.metrofuse.api.CatalogAlbum
import dev.metrofuse.api.CatalogArtist
import dev.metrofuse.api.CatalogPlaylist
import dev.metrofuse.api.HomeItem
import dev.metrofuse.api.HomeLayout
import dev.metrofuse.api.HomeShelf
import dev.metrofuse.api.LyricsLine
import dev.metrofuse.api.LyricsResult
import dev.metrofuse.api.SearchResult
import dev.metrofuse.api.Track

/**
 * Stand-in plugins for the MetroFlow UI on iOS. Nothing here talks to a real service: each
 * "plugin" is a fixed, generated catalog so the Home source switcher, shelves, collections,
 * search and queue have something to show until the real plugin runtime exists on iOS.
 */
internal data class PlaceholderPlugin(
    val id: String,
    val name: String,
    val author: String,
    val description: String,
    val homeTitle: String,
    val accountName: String,
    private val words: List<String>,
    private val artistNames: List<String>,
) {
    private fun track(
        index: Int,
        artist: String = artistNames[index % artistNames.size],
        album: String = "${words[(index + 3) % words.size]} ${words[(index + 7) % words.size]}",
    ): Track =
        Track(
            id = "placeholder:$id:track:$index",
            title = "${words[index % words.size]} ${words[(index * 5 + 2) % words.size]}",
            artist = artist,
            album = album,
            duration = (150 + (index * 37) % 140) * 1000L,
        )

    val tracks: List<Track> = List(60) { track(it) }

    val albums: List<CatalogAlbum> =
        List(12) { a ->
            val artist = artistNames[a % artistNames.size]
            val title = "${words[(a * 3 + 1) % words.size]} ${words[(a * 7 + 4) % words.size]}"
            CatalogAlbum(
                id = "placeholder:$id:album:$a",
                title = title,
                artist = artist,
                tracks = List(10) { t -> track(a * 10 + t, artist, title) },
            )
        }

    val artists: List<CatalogArtist> =
        artistNames.mapIndexed { a, name ->
            CatalogArtist(
                id = "placeholder:$id:artist:$a",
                name = name,
                tracks = tracks.filter { it.artist == name }.take(10),
                albums = albums.filter { it.artist == name },
            )
        }

    val playlists: List<CatalogPlaylist> =
        listOf("Daily Mix 1", "Daily Mix 2", "Discover Weekly", "Release Radar", "Chill Vibes", "Focus Flow", "Late Night", "Throwbacks")
            .mapIndexed { p, title ->
                CatalogPlaylist(
                    id = "placeholder:$id:playlist:$p",
                    title = title,
                    author = name,
                    tracks = List(15) { t -> tracks[(p * 7 + t * 3) % tracks.size] },
                )
            }

    val home: List<HomeShelf> =
        listOf(
            HomeShelf("Quick picks", tracks.take(8).map { HomeItem(track = it) }, HomeLayout.ROWS_GRID),
            HomeShelf("Made for you", playlists.take(6).map { HomeItem(playlist = it) }),
            HomeShelf("New releases", albums.take(8).map { HomeItem(album = it) }),
            HomeShelf("Your favourite artists", artists.map { HomeItem(artist = it) }),
            HomeShelf("More to explore", playlists.drop(4).map { HomeItem(playlist = it) } + albums.drop(8).map { HomeItem(album = it) }),
        )

    fun search(
        query: String,
        limit: Int,
    ): SearchResult {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return SearchResult(emptyList())
        fun String.hit() = lowercase().contains(q)
        return SearchResult(
            tracks = tracks.filter { it.title.hit() || it.artist.hit() || it.album.hit() }.take(limit),
            albums = albums.filter { it.title.hit() || it.artist.hit() }.take(limit),
            artists = artists.filter { it.name.hit() }.take(limit),
            playlists = playlists.filter { it.title.hit() }.take(limit),
        )
    }
}

internal object PlaceholderCatalog {
    val plugins: List<PlaceholderPlugin> =
        listOf(
            PlaceholderPlugin(
                id = "placeholder.youtube-music",
                name = "YouTube Music",
                author = "MetroFuse (placeholder)",
                description = "Placeholder YouTube Music source. Real plugins are not available on iOS yet.",
                homeTitle = "YouTube Music",
                accountName = "Guest",
                words = listOf("Neon", "Midnight", "Echo", "Golden", "Velvet", "Static", "Ocean", "Paper", "Orbit", "Ember", "Silver", "Wild"),
                artistNames = listOf("Aurora Lane", "The Night Shift", "Kairo", "Mira Sol", "Static Bloom", "Juno Park"),
            ),
            PlaceholderPlugin(
                id = "placeholder.spotify",
                name = "Spotify",
                author = "MetroFuse (placeholder)",
                description = "Placeholder Spotify source. Real plugins are not available on iOS yet.",
                homeTitle = "Spotify",
                accountName = "Listener",
                words = listOf("Summer", "Cloud", "Heart", "Cosmic", "River", "Fever", "Glass", "Shadow", "Bloom", "Drift", "Stone", "Light"),
                artistNames = listOf("Lumen", "Harbor Kids", "Nova Reyes", "Ghostlight", "Pale Coast", "Rio Vance"),
            ),
            PlaceholderPlugin(
                id = "placeholder.soundcloud",
                name = "SoundCloud",
                author = "MetroFuse (placeholder)",
                description = "Placeholder SoundCloud source. Real plugins are not available on iOS yet.",
                homeTitle = "SoundCloud",
                accountName = "",
                words = listOf("Lo-fi", "Tape", "Basement", "Signal", "Rain", "Bedroom", "Demo", "Pulse", "Haze", "Loop", "Dusk", "Wave"),
                artistNames = listOf("bedroomkid", "Tape Deck", "fogwave", "Lowtide", "Sunny Static", "the moths"),
            ),
        )

    fun plugin(id: String): PlaceholderPlugin? = plugins.firstOrNull { it.id == id }

    /** Resolves "placeholder:<plugin>:<kind>:<n>" IDs from any placeholder plugin. */
    fun ownerOf(itemId: String): PlaceholderPlugin? = itemId.split(':').getOrNull(1)?.let(::plugin)

    fun lyrics(track: Track): LyricsResult? {
        if (track.id.isBlank()) return null
        val step = (track.duration / 12).coerceAtLeast(4_000)
        val lines =
            listOf(
                "(Placeholder lyrics for \"${track.title}\")",
                "Lights are low and the city hums",
                "Every echo knows where it comes from",
                "Hold the moment, let it play",
                "Turn it up and drift away",
                "",
                "Real lyrics arrive with the iOS plugin runtime",
            ).mapIndexed { i, text -> LyricsLine(text, timeMs = i * step) }
        return LyricsResult(lines, source = "Placeholder")
    }
}
