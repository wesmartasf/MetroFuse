package com.metrolist.shared.plugins.mfp

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile

internal actual fun mfpStore(): MfpStore = IosMfpStore

/** Application Support/mfp_plugins/<id>.mfp, with each plugin's data in mfp_plugins/data/<id>/. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private object IosMfpStore : MfpStore {
    private val files get() = NSFileManager.defaultManager
    private val root: String by lazy {
        (NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String) + "/mfp_plugins"
    }

    private fun ensureDirectory(path: String) {
        files.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
    }

    private fun read(path: String): ByteArray? {
        val data = NSData.dataWithContentsOfFile(path) ?: return null
        val length = data.length.toInt()
        if (length == 0) return ByteArray(0)
        return data.bytes?.reinterpret<ByteVar>()?.readBytes(length)
    }

    private fun write(
        path: String,
        bytes: ByteArray,
    ) {
        val written =
            if (bytes.isEmpty()) {
                NSData().writeToFile(path, atomically = true)
            } else {
                bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()).writeToFile(path, atomically = true) }
            }
        check(written) { "Could not save $path" }
    }

    override fun archives(): List<ByteArray> {
        val names = files.contentsOfDirectoryAtPath(root, error = null)?.filterIsInstance<String>().orEmpty()
        return names.filter { it.endsWith(".mfp") }.sorted().mapNotNull { read("$root/$it") }
    }

    override fun saveArchive(
        id: String,
        bytes: ByteArray,
    ) {
        ensureDirectory(root)
        write("$root/$id.mfp", bytes)
    }

    override fun deleteArchive(id: String) {
        files.removeItemAtPath("$root/$id.mfp", error = null)
    }

    override fun readText(
        id: String,
        name: String,
    ): String? = read("$root/data/$id/$name")?.decodeToString()

    override fun writeText(
        id: String,
        name: String,
        text: String,
    ) {
        ensureDirectory("$root/data/$id")
        write("$root/data/$id/$name", text.encodeToByteArray())
    }
}
