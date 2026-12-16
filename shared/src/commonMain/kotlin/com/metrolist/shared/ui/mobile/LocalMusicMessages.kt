package com.metrolist.shared.ui.mobile

import com.metrolist.shared.local.LocalMusicImportResult

/** Snackbar text after adding local music. */
internal fun localMusicImportMessage(result: LocalMusicImportResult): String {
    val songs = if (result.found == 1) "1 song" else "${result.found} songs"
    val base =
        when {
            result.found == 0 -> "No songs were added"
            result.added == result.found -> "Added $songs to your library"
            else -> "Updated $songs (${result.added} new) in your library"
        }
    return if (result.failed > 0) "$base. ${result.failed} could not be read." else "$base."
}
