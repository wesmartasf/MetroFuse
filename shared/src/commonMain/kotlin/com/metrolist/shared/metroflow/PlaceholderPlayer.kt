package com.metrolist.shared.metroflow

import dev.metrofuse.api.PlaybackState
import dev.metrofuse.api.Player
import dev.metrofuse.api.Track
import dev.metrofuse.api.UiPlaybackControls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Simulated player for the MetroFlow UI. It keeps a queue and advances the position while
 * "playing" so the controls, seek bar and queue behave, but it does not output audio. The real
 * iOS playback engine will replace it.
 */
internal class PlaceholderPlayer(
    private val scope: CoroutineScope,
) : Player,
    UiPlaybackControls {
    private val _state = MutableStateFlow(PlaybackState(EMPTY))
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()

    override val capabilities: Set<String> =
        setOf("toggle", "play", "pause", "next", "previous", "seek", "stop", "playTracks", "addToQueue", "queueIndex", "shuffle", "repeat")

    private var ticker: Job? = null
    private var repeat = RepeatMode.OFF

    private fun publish(
        queue: List<Track>,
        index: Int,
        playing: Boolean,
        position: Long = 0,
    ) {
        val track = queue.getOrNull(index) ?: EMPTY
        _state.value =
            PlaybackState(track, playing && track.id.isNotBlank(), position, queue).apply {
                currentIndex = index.takeIf { track.id.isNotBlank() }
            }
        ensureTicker()
    }

    private fun ensureTicker() {
        if (ticker?.isActive == true) return
        ticker =
            scope.launch {
                while (isActive) {
                    delay(TICK_MS)
                    val current = _state.value
                    if (!current.playing) continue
                    val next = current.position + TICK_MS
                    if (current.track.duration in 1..next) {
                        advance(fromUser = false)
                    } else {
                        _state.value = current.copy(position = next).apply {
                            currentIndex = current.currentIndex
                        }
                    }
                }
            }
    }

    private fun advance(fromUser: Boolean) {
        val current = _state.value
        val index = current.currentIndex ?: return
        when {
            !fromUser && repeat == RepeatMode.ONE -> publish(current.queue, index, true)
            index + 1 < current.queue.size -> publish(current.queue, index + 1, true)
            repeat == RepeatMode.ALL && current.queue.isNotEmpty() -> publish(current.queue, 0, true)
            else -> publish(current.queue, index, false, current.track.duration)
        }
    }

    override fun toggle() {
        val current = _state.value
        if (current.track.id.isBlank()) return
        val restart = !current.playing && current.track.duration in 1..current.position
        publish(current.queue, current.currentIndex ?: 0, !current.playing, if (restart) 0 else current.position)
    }

    override fun seek(position: Long) {
        val current = _state.value
        val limit = current.track.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        publish(current.queue, current.currentIndex ?: 0, current.playing, position.coerceIn(0, limit))
    }

    override fun next() = advance(fromUser = true)

    override fun previous() {
        val current = _state.value
        val index = current.currentIndex ?: return
        if (current.position > 3_000 || index == 0) seek(0) else publish(current.queue, index - 1, current.playing)
    }

    override fun stop() = publish(_state.value.queue, _state.value.currentIndex ?: 0, false)

    override fun setVolume(volume: Float) = Unit

    override fun playTracks(
        tracks: List<Track>,
        startIndex: Int,
    ) {
        if (tracks.isEmpty()) return
        publish(tracks, startIndex.coerceIn(0, tracks.lastIndex), true)
    }

    override fun addToQueue(tracks: List<Track>) {
        val current = _state.value
        if (current.track.id.isBlank()) {
            playTracks(tracks, 0)
        } else {
            publish(current.queue + tracks, current.currentIndex ?: 0, current.playing, current.position)
        }
    }

    override fun toggleShuffle() {
        val current = _state.value
        val index = current.currentIndex ?: return
        val playingTrack = current.queue[index]
        val rest = (current.queue.take(index) + current.queue.drop(index + 1)).shuffled()
        publish(listOf(playingTrack) + rest, 0, current.playing, current.position)
    }

    override fun cycleRepeat() {
        repeat = RepeatMode.entries[(repeat.ordinal + 1) % RepeatMode.entries.size]
    }

    override fun selectQueueIndex(index: Int) {
        val current = _state.value
        if (index in current.queue.indices) publish(current.queue, index, true)
    }

    override fun startTrackRadio() {
        val current = _state.value
        val owner = PlaceholderCatalog.ownerOf(current.track.id) ?: return
        addToQueue(owner.tracks.filter { it.id != current.track.id }.shuffled().take(10))
    }

    private enum class RepeatMode { OFF, ALL, ONE }

    private companion object {
        const val TICK_MS = 500L
        val EMPTY = Track(id = "", title = "", artist = "", album = "")
    }
}
