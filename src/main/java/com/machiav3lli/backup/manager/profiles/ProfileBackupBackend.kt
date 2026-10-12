/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import android.content.Context
import com.machiav3lli.backup.NeoApp
import com.machiav3lli.backup.data.entity.StorageFile
import com.machiav3lli.backup.manager.handler.ShellHandler
import com.machiav3lli.backup.utils.ProfileData
import com.machiav3lli.backup.utils.ProfileRules
import com.machiav3lli.backup.utils.ProfileRules.quote
import com.machiav3lli.backup.utils.ProfileTarget
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

/**
 * Manual, partitioned profile catalog. Never sends a foreign user into the legacy Room DB,
 * Package constructor, schedules, retention or package-name-only caches. No APK installation.
 */
class ProfileBackupBackend(private val context: Context) {
    private val discovery = ProfileDiscovery(context)
    private val json = Json { encodeDefaults = true; prettyPrint = true }
    private val toybox = "/system/bin/toybox"
    private val protectedNames = listOf("lib", "cache", "code_cache")

    data class Entry(val snapshot: ProfileSnapshot, val directory: StorageFile)
    private data class Directory(
        val path: String, val uid: Int, val gid: Int, val node: String,
        val mode: String, val label: String,
    )

    private fun root(command: String): String = ShellHandler.runAsRoot(command).out.joinToString("\n").trim()
    private fun exists(path: String): Boolean {
        val result = root("if [ -e ${quote(path)} ]; then echo yes; else echo no; fi")
        check(result == "yes" || result == "no") { "Cannot check data directory" }
        return result == "yes"
    }

    private fun directory(target: ProfileTarget, kind: ProfileData): Directory? {
        val path = kind.path(target)
        if (path.isEmpty() || !exists(path)) return null
        val canonical = root("$toybox readlink -f ${quote(path)}")
        ProfileRules.requirePath(target, kind, canonical)
        root("test -d ${quote(canonical)}")
        val stat = root("$toybox stat -c '%u %g %d:%i %a' ${quote(canonical)}").split(' ')
        check(stat.size == 4 && stat[2].matches(Regex("[0-9]+:[0-9]+")) && stat[3].matches(Regex("[0-7]{3,4}")))
        val uid = stat[0].toInt(); val gid = stat[1].toInt()
        if (kind == ProfileData.CE || kind == ProfileData.DE) {
            check(uid == target.uid && gid == target.uid) { "Data directory belongs to a different UID" }
        }
        val label = root("$toybox ls -Zd ${quote(canonical)}").split(Regex("\\s+"))
            .singleOrNull { it.startsWith("u:object_r:") }
            ?: error("Cannot determine SELinux context for $kind")
        check(label.matches(Regex("[A-Za-z0-9_:,.-]+")))
        return Directory(canonical, uid, gid, stat[2], stat[3], label)
    }

    private fun targetDirectories(target: ProfileTarget, kinds: Set<ProfileData>, restoring: Boolean): Map<ProfileData, Directory> {
        discovery.current(target)
        val directories = kinds.mapNotNull { kind ->
            val dir = directory(target, kind)
            check(dir != null || (!restoring && kind != ProfileData.CE)) {
                "$kind directory missing. Open the target app in user ${target.user.id} first; no directory will be guessed or created."
            }
            dir?.let { kind to it }
        }.toMap()
        check(directories.isNotEmpty()) { "No data directories to back up" }
        check(directories.values.map { it.node }.distinct().size == directories.size) { "Data roots alias each other" }
        // External/media UIDs are OEM-dependent. Compare inodes rather than rewriting them to the private UID.
        val others = discovery.users().filter { it.id != target.user.id }
        directories.filterKeys { it !in setOf(ProfileData.CE, ProfileData.DE) }.forEach { (kind, dir) ->
            others.forEach { other ->
                val path = kind.path(target.copy(user = other, uid = other.id * 100000 + target.uid % 100000))
                if (exists(path)) check(root("$toybox stat -L -c '%d:%i' ${quote(path)}") != dir.node) {
                    "$kind storage is shared with user ${other.id}; refusing a non-isolated operation"
                }
            }
        }
        return directories
    }

    private fun appFolder(target: ProfileTarget, create: Boolean): StorageFile? {
        var folder = NeoApp.backupRoot ?: error("Configure a backup folder in Neo first")
        for (part in listOf(ProfileRules.VAULT, target.user.storageKey, target.packageName)) {
            StorageFile.invalidateCache(folder)
            folder = if (create) folder.ensureDirectory(part) else folder.findFile(part) ?: return null
            check(folder.isDirectory) { "Profile storage component is not a directory: $part" }
        }
        return folder
    }

    fun snapshots(target: ProfileTarget): List<Entry> {
        val folder = appFolder(target, false) ?: return emptyList()
        StorageFile.invalidateCache(folder)
        return folder.listFiles(useCache = false).filter { it.isDirectory }.mapNotNull { dir ->
            val manifest = dir.findFile(ProfileRules.MANIFEST) ?: return@mapNotNull null // interrupted write, not a backup
            val bytes = (manifest.inputStream() ?: error("Cannot read profile manifest")).use { input ->
                val buffer = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    check(buffer.size() + n <= 1024 * 1024) { "Profile manifest is too large" }
                    buffer.write(chunk, 0, n)
                }
                buffer.toByteArray()
            }
            val snapshot = json.decodeFromString<ProfileSnapshot>(bytes.decodeToString())
            check(snapshot.target.key == target.key && snapshot.id == dir.name) { "Profile manifest identity mismatch" }
            Entry(snapshot, dir)
        }.sortedByDescending { it.snapshot.created }
    }

    private fun digest(input: InputStream, output: OutputStream? = null): Pair<Long, String> {
        val hash = MessageDigest.getInstance("SHA-256")
        var size = 0L
        val buffer = ByteArray(65536)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            hash.update(buffer, 0, n)
            output?.write(buffer, 0, n)
            size += n
        }
        return size to hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    suspend fun backup(target: ProfileTarget, kinds: Set<ProfileData>): Entry = ProfileOperationLocks.forPackage(target.packageName).withLock {
        require(!target.packageName.startsWith("com.machiav3lli.backup")) { "Neo cannot stop itself" }
        require(kinds.isNotEmpty()) { "Select at least one data type" }
        val live = discovery.current(target)
        val before = targetDirectories(live, kinds, false)
        // Validate encryption settings before stopping anything; use a fresh IV for EACH archive.
        ProfileArchiveCodec.configured()
        val id = UUID.randomUUID().toString()
        val folder = appFolder(live, true)!!.createDirectory(id)
        var committed = false
        try {
            // Deliberately use only an explicit-user stop, not owner-context PM or UID heuristics.
            discovery.current(live)
            root(ProfileRules.stopCommand(live))
            val after = targetDirectories(live, before.keys, true)
            check(before == after) { "Target directories changed while stopping the app" }
            val archives = after.map { (kind, dir) ->
                discovery.current(live)
                check(directory(live, kind) == dir) { "Target directory was replaced" }
                val codec = ProfileArchiveCodec.configured()
                val name = kind.archiveName + codec.encoding.suffix
                val file = folder.createFile(name)
                codec.output(file.outputStream() ?: error("Cannot write archive")).use { stream ->
                    val excludes = protectedNames.joinToString(" ") { "--exclude=${quote("./$it")}" }
                    val (code, err) = ShellHandler.runAsRootPipeOutCollectErr(stream,
                        "exec $toybox tar -c -f - -C ${quote(dir.path)} $excludes .")
                    check(code == 0) { "Incomplete $kind archive: $err" }
                }
                // Validate our own archives too; unsupported links must fail at backup, not surprise at restore.
                codec.input(file.inputStream() ?: error("Cannot verify archive")).use { ProfileTar.validate(it) }
                val (size, hash) = file.inputStream()!!.use { digest(it) }
                ProfileArchive(kind, name, size, hash, codec.encoding)
            }
            discovery.current(live)
            check(after == targetDirectories(live, after.keys, true)) { "Target directories changed during backup" }
            val snapshot = ProfileSnapshot(id = id, created = Instant.now().toString(), target = live,
                archives = archives)
            // Commit marker is last. Partial archives are never offered for restore.
            check(folder.createFile(ProfileRules.MANIFEST).writeText(json.encodeToString(snapshot))) {
                "Cannot commit profile snapshot manifest"
            }
            committed = true
            StorageFile.invalidateCache(folder)
            Entry(snapshot, folder)
        } finally {
            if (!committed) runCatching { folder.deleteRecursive() }
        }
    }

    suspend fun restore(target: ProfileTarget, selected: ProfileSnapshot) = ProfileOperationLocks.forPackage(target.packageName).withLock {
        require(!target.packageName.startsWith("com.machiav3lli.backup")) { "Neo cannot restore itself" }
        // Read the manifest again from our own exact profile partition, never trust a UI path or stale list index.
        val entry = snapshots(target).singleOrNull { it.snapshot.id == selected.id }
            ?: error("Selected snapshot disappeared")
        check(entry.snapshot == selected || json.encodeToString(entry.snapshot) == json.encodeToString(selected)) {
            "Snapshot changed since confirmation"
        }
        val source = entry.snapshot
        val live = discovery.current(target)
        ProfileRules.requireRestore(source.target, live)
        val before = targetDirectories(live, source.archives.map { it.kind }.toSet(), true)
        val staging = File(context.cacheDir, "profile-restore-${UUID.randomUUID()}")
        check(staging.mkdir()) { "Cannot create private restore staging directory" }
        try {
            // Verify and privately pin EVERY archive before stopping the app or touching any target data.
            source.archives.forEach { archive ->
                val input = entry.directory.findFile(archive.file)?.inputStream() ?: error("Missing ${archive.file}")
                val staged = File(staging, archive.file)
                val (size, hash) = input.use { data -> staged.outputStream().use { digest(data, it) } }
                check(size == archive.bytes && hash == archive.sha256) { "Archive checksum mismatch: ${archive.file}" }
                ProfileArchiveCodec(archive.encoding).input(staged.inputStream()).use { decoded ->
                    File(staging, archive.kind.archiveName + ".checked.tar").outputStream().use { checked ->
                        ProfileTar.normalize(decoded, checked)
                    }
                }
                check(staged.delete()) { "Cannot remove encoded staging file" }
            }
            discovery.current(live)
            check(before == targetDirectories(live, before.keys, true)) { "Restore targets changed" }
            root(ProfileRules.stopCommand(live))
            check(before == targetDirectories(live, before.keys, true)) { "Restore targets changed after stop" }
            source.archives.forEach { archive ->
                discovery.current(live)
                val dir = before.getValue(archive.kind)
                check(directory(live, archive.kind) == dir) { "Target directory was replaced" }
                val members = "$toybox find ${quote(dir.path)} -mindepth 1 -maxdepth 1 " +
                    protectedNames.joinToString(" ") { "! -name ${quote(it)}" }
                root("$members -exec $toybox rm -rf -- {} +")
                check(root("$members -print").isEmpty()) { "Target could not be cleared; extraction refused" }
                try {
                    File(staging, archive.kind.archiveName + ".checked.tar").inputStream().use { input ->
                        val (code, err) = ShellHandler.runAsRootPipeInCollectErr(input,
                            "exec $toybox tar -x -p -o -f - -C ${quote(dir.path)}")
                        check(code == 0) { "Extraction failed for ${archive.kind}: $err" }
                    }
                } finally {
                    // Preserve this target's existing UID/GID/context, especially OEM external/media metadata.
                    root("$members -exec $toybox chown -R ${dir.uid}:${dir.gid} {} + && " +
                        "$members -exec chcon -R -h ${quote(dir.label)} {} + && " +
                        "$toybox chmod ${dir.mode} ${quote(dir.path)}")
                }
            }
        } finally { staging.deleteRecursively() }
    }
}
