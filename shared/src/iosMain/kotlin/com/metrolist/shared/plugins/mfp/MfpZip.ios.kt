package com.metrolist.shared.plugins.mfp

import no.synth.kmpzip.io.ByteArrayOutputStream
import no.synth.kmpzip.zip.ZipFile

internal actual fun readZipEntries(
    archive: ByteArray,
    maxEntries: Int,
    maxEntryBytes: Int,
    maxTotalBytes: Int,
): Map<String, ByteArray> =
    ZipFile(archive).use { zip ->
        val entries = zip.entries.filterNot { it.isDirectory }
        if (entries.size > maxEntries) throw MfpException("The plugin has more than $maxEntries files")
        var total = 0L
        buildMap {
            for (entry in entries) {
                if (containsKey(entry.name)) throw MfpException("Duplicate file in plugin: ${entry.name}")
                val bytes =
                    zip.getInputStream(entry).use { input ->
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (out.size() + read > maxEntryBytes) throw MfpException("${entry.name} is too large")
                            out.write(buffer, 0, read)
                        }
                        out.toByteArray()
                    }
                total += bytes.size
                if (total > maxTotalBytes) throw MfpException("The plugin's files are too large in total")
                put(entry.name, bytes)
            }
        }
    }
