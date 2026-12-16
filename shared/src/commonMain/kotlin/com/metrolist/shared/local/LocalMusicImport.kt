package com.metrolist.shared.local

/** Outcome of adding audio files to the local library: how many were read and how many are new in the library. */
data class LocalMusicImportResult(
    val found: Int,
    val added: Int,
    val failed: Int = 0,
)
