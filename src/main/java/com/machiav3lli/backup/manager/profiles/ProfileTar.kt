/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Paths

/** Stage ordinary tar data before replacing a selected copy; never extract as the archived UID. */
object ProfileTar {
    fun validate(input: InputStream) = normalize(input, null)

    fun normalize(input: InputStream, output: OutputStream?, excludedRoots: Set<String> = emptySet(), oldLinks: Boolean = false) {
        val writer = output?.let { TarArchiveOutputStream(it).apply {
            setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
        } }
        val entries = mutableMapOf<String, Byte>()
        val parents = mutableSetOf<String>()
        try {
            TarArchiveInputStream(input).use { tar ->
                val buffer = ByteArray(65536)
                while (true) {
                    val entry = tar.nextEntry ?: break
                    val type = when (entry.linkFlag) {
                        TarConstants.LF_OLDNORM -> TarConstants.LF_NORMAL
                        TarConstants.LF_LINK -> if (oldLinks) TarConstants.LF_SYMLINK else TarConstants.LF_LINK
                        else -> entry.linkFlag
                    }
                    val directory = type == TarConstants.LF_DIR
                    val regular = type == TarConstants.LF_NORMAL
                    require(directory || regular || type in setOf(TarConstants.LF_SYMLINK, TarConstants.LF_LINK, TarConstants.LF_FIFO)) {
                        "Unsupported tar entry: ${entry.name}"
                    }
                    require(!entry.name.startsWith('/') && '\u0000' !in entry.name)
                    val parts = entry.name.split('/').filter { it.isNotEmpty() && it != "." }
                    require(".." !in parts && (directory || parts.isNotEmpty())) { "Unsafe archive path: ${entry.name}" }
                    check(entry.isCheckSumOK && !entry.isSparse && tar.canReadEntryData(entry) && entry.size >= 0 &&
                        (regular || entry.size == 0L)) { "Damaged tar entry: ${entry.name}" }
                    val name = parts.joinToString("/").ifEmpty { "." }
                    check(name !in entries && (directory || name !in parents)) { "Conflicting archive path: $name" }
                    for (index in 1 until parts.size) {
                        val parent = parts.take(index).joinToString("/")
                        check(entries[parent] == null || entries[parent] == TarConstants.LF_DIR) { "Archive descends through a file or link: $parent" }
                        parents.add(parent)
                    }
                    entries[name] = type
                    // Leave Android-created roots (including the directory itself) intact.
                    if (parts.isEmpty() || parts.first() in excludedRoots) continue
                    val link = entry.linkName.orEmpty()
                    // A symlink is inert data: no member may descend through it. A hard link writes an inode.
                    if (type == TarConstants.LF_SYMLINK) require(link.isNotEmpty())
                    if (type == TarConstants.LF_LINK) {
                        require(link.isNotEmpty() && !link.startsWith('/') && ".." !in link.split('/')) { "Unsafe hard link: $name" }
                        val resolved = Paths.get(link).normalize()
                        require(resolved.firstOrNull()?.toString() !in excludedRoots && entries[resolved.toString()] == TarConstants.LF_NORMAL) {
                            "Hard link does not reference an archived file: $name"
                        }
                    }
                    writer?.putArchiveEntry(TarArchiveEntry(if (directory) "$name/" else name, type).apply {
                        size = entry.size
                        mode = entry.mode and 0x1FF
                        modTime = entry.modTime
                        if (type == TarConstants.LF_SYMLINK || type == TarConstants.LF_LINK) linkName = link
                    })
                    var copied = 0L
                    while (true) {
                        val n = tar.read(buffer)
                        if (n < 0) break
                        writer?.write(buffer, 0, n)
                        copied += n
                    }
                    check(copied == entry.size) { "Truncated archive entry" }
                    writer?.closeArchiveEntry()
                }
                check(entries.isNotEmpty()) { "Empty or invalid tar archive" }
                while (input.read(buffer) >= 0) { /* finish decompression and authentication */ }
            }
            writer?.finish()
        } finally { writer?.close() }
    }
}
