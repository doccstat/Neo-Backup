/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ProfileTarTest {
    private fun tar(vararg entries: Pair<TarArchiveEntry, ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        TarArchiveOutputStream(bytes).use { out ->
            out.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            out.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
            entries.forEach { (entry, data) ->
                // Stable whole-second mtime avoids an incidental leading PAX time header.
                entry.modTime = java.util.Date(0)
                entry.size = data.size.toLong()
                out.putArchiveEntry(entry)
                out.write(data)
                out.closeArchiveEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun entry(name: String, text: String = "sentinel") = TarArchiveEntry(name) to text.toByteArray()

    @Test fun normalizesOnlySafeMetadataAndPreservesData() {
        val original = TarArchiveEntry("./files/sentinel").apply {
            mode = 0x180 // 0600
            setUserId(90010334L)
            setGroupId(90010334L)
            addPaxHeader("SCHILY.xattr.security.selinux", "untrusted")
        }
        val output = ByteArrayOutputStream()
        ProfileTar.normalize(ByteArrayInputStream(tar(original to "clone900".toByteArray())), output)
        TarArchiveInputStream(ByteArrayInputStream(output.toByteArray())).use { input ->
            val value = input.nextEntry!!
            assertEquals("files/sentinel", value.name)
            assertEquals(0L, value.longUserId)
            assertEquals(0L, value.longGroupId)
            assertEquals(0x180, value.mode)
            assertFalse(value.extraPaxHeaders.containsKey("SCHILY.xattr.security.selinux"))
            assertEquals("clone900", input.readBytes().decodeToString())
            assertNull(input.nextEntry)
        }
    }

    @Test fun acceptsEmptyDirectoryArchiveAndLongPaths() {
        val longName = "files/" + "a".repeat(200)
        ProfileTar.validate(ByteArrayInputStream(tar(entry("./", ""))))
        val out = ByteArrayOutputStream()
        ProfileTar.normalize(ByteArrayInputStream(tar(entry(longName))), out)
        ProfileTar.validate(ByteArrayInputStream(out.toByteArray()))
    }

    @Test fun rejectsTraversalAndAbsoluteNames() {
        for (name in listOf("../escape", "a/../../escape")) {
            assertThrows(name, IllegalArgumentException::class.java) {
                ProfileTar.validate(ByteArrayInputStream(tar(entry(name))))
            }
        }
        val absolute = TarArchiveEntry("/absolute", true)
        assertThrows(IllegalArgumentException::class.java) {
            ProfileTar.validate(ByteArrayInputStream(tar(absolute to byteArrayOf())))
        }
    }

    @Test fun rejectsEscapingHardlinksAndDevices() {
        for (flag in listOf(TarConstants.LF_LINK, TarConstants.LF_CHR)) {
            val link = TarArchiveEntry("files/link", flag).apply { linkName = "../../outside" }
            assertThrows(IllegalArgumentException::class.java) {
                ProfileTar.validate(ByteArrayInputStream(tar(link to byteArrayOf())))
            }
        }
    }

    @Test fun rejectsDuplicatesAndFileDirectoryConflictsInEitherOrder() {
        for (entries in listOf(
            arrayOf(entry("files/a"), entry("./files//a")),
            arrayOf(entry("files"), entry("files/child")),
            arrayOf(entry("files/child"), entry("files")),
        )) {
            assertThrows(IllegalStateException::class.java) { ProfileTar.validate(ByteArrayInputStream(tar(*entries))) }
        }
    }

    @Test fun stripsSetIdAndRejectsBadChecksum() {
        val setid = TarArchiveEntry("files/a").apply { mode = 0x9ED /* 04755 */ }
        val out = ByteArrayOutputStream()
        ProfileTar.normalize(ByteArrayInputStream(tar(setid to byteArrayOf())), out)
        TarArchiveInputStream(ByteArrayInputStream(out.toByteArray())).use { assertEquals(0x1ED, it.nextEntry!!.mode) }
        val bad = tar(entry("files/a"))
        bad[0] = 'x'.code.toByte()
        assertThrows(IllegalStateException::class.java) { ProfileTar.validate(ByteArrayInputStream(bad)) }
    }

    @Test fun ordinaryArchivesKeepLinksAsLeavesAndSkipOnlyExcludedRoots() {
        val link = TarArchiveEntry("files/link", TarConstants.LF_SYMLINK).apply { linkName = "/elsewhere" } to byteArrayOf()
        val hard = TarArchiveEntry("copy", TarConstants.LF_LINK).apply { linkName = "./files/value" } to byteArrayOf()
        val out = ByteArrayOutputStream()
        ProfileTar.normalize(ByteArrayInputStream(tar(entry("./", ""), entry("files/value"), link, hard, entry("lib/x"))), out, setOf("lib"))
        TarArchiveInputStream(ByteArrayInputStream(out.toByteArray())).use {
            assertEquals("files/value", it.nextEntry!!.name)
            assertEquals("/elsewhere", it.nextEntry!!.linkName)
            assertTrue(it.nextEntry!!.isLink)
            assertNull(it.nextEntry)
        }
        for (entries in listOf(arrayOf(link, entry("files/link/child")), arrayOf(entry("files/link/child"), link))) {
            assertThrows(IllegalStateException::class.java) { ProfileTar.validate(ByteArrayInputStream(tar(*entries))) }
        }
    }

    @Test fun rejectsEmptyAndTruncatedArchive() {
        assertThrows(IllegalStateException::class.java) { ProfileTar.validate(ByteArrayInputStream(byteArrayOf())) }
        val truncated = tar(entry("files/a", "x".repeat(1000))).copyOf(600)
        assertThrows(java.io.IOException::class.java) { ProfileTar.validate(ByteArrayInputStream(truncated)) }
    }
}
