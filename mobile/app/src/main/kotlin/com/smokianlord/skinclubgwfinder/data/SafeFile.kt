package com.smokianlord.skinclubgwfinder.data

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Writes the app's JSON files so that a crash or an empty battery can never leave the only copy damaged
 * (same rules as the desktop app): the new text is flushed to storage under another name first, then swapped
 * in, and the previous version stays next to it as `<file>.bak`.
 */
internal object SafeFile {
    fun backupOf(file: File) = File(file.parentFile, file.name + ".bak")

    fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        flushTo(tmp, text.toByteArray(Charsets.UTF_8))
        if (file.exists()) {
            if (looksWhole(file)) {
                // Copied, not renamed, so that the file itself is there at every moment.
                val copy = File(file.parentFile, file.name + ".bak.tmp")
                flushTo(copy, file.readBytes())
                swap(copy, backupOf(file))
            } else {
                // The file being replaced is damaged. It must not become the backup: the good one stays.
                keepDamagedCopy(file)
            }
        }
        swap(tmp, file)
    }

    private fun flushTo(file: File, bytes: ByteArray) {
        FileOutputStream(file).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
    }

    private fun swap(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /** What [parse] makes of the file, or of its backup when the file is damaged or gone; null when neither can be read. */
    fun <T : Any> read(file: File, parse: (String) -> T): Read<T>? {
        for (candidate in listOf(file, backupOf(file))) {
            if (!candidate.exists()) continue
            try {
                return Read(parse(candidate.readText(Charsets.UTF_8)), fromBackup = candidate !== file, savedAt = candidate.lastModified())
            } catch (e: Exception) {
                ActivityLog.write("WARN", "Could not read ${candidate.name}: ${e.message}")
            }
        }
        return null
    }

    data class Read<T>(val value: T, val fromBackup: Boolean, val savedAt: Long)

    fun keepDamagedCopy(file: File) {
        file.copyTo(File(file.parentFile, "${file.name}.corrupt-${System.currentTimeMillis()}"), overwrite = true)
    }

    /** Cheap check of a JSON file's two ends: a file cut short or filled with zeros fails it. */
    fun looksWhole(file: File): Boolean {
        val length = file.length()
        if (length < 2) return false
        java.io.RandomAccessFile(file, "r").use { raf ->
            val head = ByteArray(minOf(16L, length).toInt())
            val tail = ByteArray(head.size)
            raf.readFully(head)
            raf.seek(length - tail.size)
            raf.readFully(tail)
            val first = String(head, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\r', '\n', '\t')
            val last = String(tail, Charsets.UTF_8).trimEnd(' ', '\r', '\n', '\t')
            return (first.startsWith("{") && last.endsWith("}")) || (first.startsWith("[") && last.endsWith("]"))
        }
    }
}
