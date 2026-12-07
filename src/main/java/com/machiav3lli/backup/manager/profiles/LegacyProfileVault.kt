/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import com.machiav3lli.backup.NeoApp
import com.machiav3lli.backup.data.dbs.entity.Backup
import com.machiav3lli.backup.data.entity.StorageFile
import com.machiav3lli.backup.utils.ProfileData
import com.machiav3lli.backup.utils.ProfileRules
import com.machiav3lli.backup.utils.SystemUtils
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Read compatibility for v1 snapshots. New writes always go through BackupAppAction. */
object LegacyProfileVault {
    data class Entry(val snapshot: ProfileSnapshot, val directory: StorageFile)

    fun snapshots(packageName: String): List<Entry> {
        ProfileRules.requirePackage(packageName)
        val root = NeoApp.backupRoot ?: return emptyList()
        val vault = root.findFile(ProfileRules.VAULT) ?: return emptyList()
        return vault.listFiles(useCache = false).filter {
            it.isDirectory && it.name?.matches(Regex("user-[0-9]+-serial-[0-9]+")) == true
        }.flatMap { partition ->
            val folder = partition.findFile(packageName) ?: return@flatMap emptyList()
            folder.listFiles(useCache = false).filter { it.isDirectory }.mapNotNull { dir ->
                val manifest = dir.findFile(ProfileRules.MANIFEST) ?: return@mapNotNull null
                val bytes = ByteArrayOutputStream()
                requireNotNull(manifest.inputStream()).use { input ->
                    val chunk = ByteArray(8192)
                    while (true) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        check(bytes.size() + n <= 1024 * 1024) { "Profile manifest is too large" }
                        bytes.write(chunk, 0, n)
                    }
                }
                val snapshot = Json.decodeFromString<ProfileSnapshot>(bytes.toString("UTF-8"))
                check(snapshot.target.packageName == packageName && snapshot.target.user.storageKey == partition.name &&
                    snapshot.id == dir.name) { "Profile manifest identity mismatch" }
                Entry(snapshot, dir)
            }
        }.sortedByDescending { it.snapshot.created }
    }

    /** Adapt per-archive keys/IVs to ordinary plaintext tar streams in private, temporary storage. */
    suspend fun <T> withBackup(selected: ProfileSnapshot, kinds: Set<ProfileData>, cache: File, use: suspend (Backup) -> T): T {
        val source = selected.target
        val entry = snapshots(source.packageName).single { it.snapshot.id == selected.id && it.snapshot.target.key == source.key }
        check(entry.snapshot == selected) { "Selected snapshot changed" }
        require(kinds.isNotEmpty() && selected.archives.map { it.kind }.containsAll(kinds))
        val dir = Files.createTempDirectory(cache.toPath(), "profile-v1-").toFile()
        try {
            for (archive in selected.archives.filter { it.kind in kinds }) {
                val input = requireNotNull(entry.directory.findFile(archive.file)?.inputStream()) { "Missing ${archive.file}" }
                val encoded = File(dir, "encoded")
                val digest = MessageDigest.getInstance("SHA-256")
                val size = DigestInputStream(input, digest).use { data -> encoded.outputStream().use { data.copyTo(it) } }
                check(size == archive.bytes && digest.digest().joinToString("") { "%02x".format(it) } == archive.sha256) {
                    "Archive checksum mismatch: ${archive.file}"
                }
                ProfileArchiveCodec(archive.encoding).input(encoded.inputStream()).use { decoded ->
                    File(dir, archive.kind.archiveName + ".tar").outputStream().use { decoded.copyTo(it) }
                }
                check(encoded.delete())
            }
            val backup = Backup(backupVersionCode = SystemUtils.backupVersionCode, packageName = source.packageName,
                packageLabel = source.packageName, versionCode = source.versionCode.toInt(), versionName = source.versionName,
                profileId = source.user.id, backupDate = LocalDateTime.ofInstant(Instant.parse(selected.created), ZoneId.systemDefault()),
                hasAppData = ProfileData.CE in kinds, hasDevicesProtectedData = ProfileData.DE in kinds,
                hasExternalData = ProfileData.EXTERNAL in kinds, hasObbData = ProfileData.OBB in kinds,
                hasMediaData = ProfileData.MEDIA in kinds, cpuArch = null)
            backup.dir = StorageFile(dir)
            return use(backup)
        } finally { dir.deleteRecursively() }
    }
}
