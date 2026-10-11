/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import com.machiav3lli.backup.utils.ProfileRules
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import java.io.InputStream
import java.io.OutputStream

/** Validate once, then emit only the entries we validated, not untrusted tar/PAX headers. */
object ProfileTar {
    fun validate(input: InputStream) = normalize(input, null)

    fun normalize(input: InputStream, output: OutputStream?) {
        val writer = output?.let { TarArchiveOutputStream(it).apply {
            setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
        } }
        try {
            TarArchiveInputStream(input).use { tar ->
                val entries = mutableMapOf<String, Boolean>()
                val parents = mutableSetOf<String>()
                val buffer = ByteArray(65536)
                while (true) {
                    val entry = tar.nextEntry ?: break
                    val directory = entry.linkFlag == TarConstants.LF_DIR
                    val regular = entry.linkFlag == TarConstants.LF_NORMAL || entry.linkFlag == TarConstants.LF_OLDNORM
                    ProfileRules.requireArchiveEntry(entry.name, directory, regular)
                    check(entry.isCheckSumOK && !entry.isSparse && tar.canReadEntryData(entry)) { "Unsupported or damaged tar entry" }
                    check(entry.mode and 0xC00 == 0 && entry.size >= 0) { "Unsafe tar metadata" }
                    check(!directory || entry.size == 0L) { "Directory entry contains data" }
                    val parts = entry.name.split('/').filter { it.isNotEmpty() && it != "." }
                    val name = parts.joinToString("/").ifEmpty { "." }
                    check(name !in entries) { "Duplicate archive entry: $name" }
                    check(directory || name !in parents) { "File replaces archive directory: $name" }
                    for (index in 1 until parts.size) {
                        val parent = parts.take(index).joinToString("/")
                        check(entries[parent] != false) { "Archive parent is not a directory" }
                        parents.add(parent)
                    }
                    entries[name] = directory
                    // Drop link targets, user/group IDs, extended attributes and all original PAX headers.
                    writer?.putArchiveEntry(TarArchiveEntry(if (directory) "$name/" else name).apply {
                        size = entry.size
                        mode = entry.mode and 0x1FF
                        modTime = entry.modTime
                        setUserId(0L)
                        setGroupId(0L)
                        userName = ""
                        groupName = ""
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
                // Finish compression/decryption verification even after the tar EOF marker.
                while (input.read(buffer) >= 0) { /* drain */ }
            }
            writer?.finish()
        } finally { writer?.close() }
    }
}
