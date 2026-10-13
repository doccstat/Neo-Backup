/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.utils

import com.machiav3lli.backup.MODE_DATA
import com.machiav3lli.backup.MODE_DATA_DE
import com.machiav3lli.backup.MODE_DATA_EXT
import com.machiav3lli.backup.MODE_DATA_OBB
import com.machiav3lli.backup.MODE_DATA_MEDIA
import kotlinx.serialization.Serializable

@Serializable
data class ProfileUser(val id: Int, val serial: Int, val name: String, val unlocked: Boolean) {
    init { require(id >= 0 && serial >= 0) { "Unknown Android user identity" } }
    val storageKey: String get() = "user-$id-serial-$serial"
}

@Serializable
data class ProfileTarget(
    val user: ProfileUser,
    val packageName: String,
    val uid: Int,
    val versionCode: Long,
    val versionName: String,
    val firstInstallTime: Long,
    val ce: String,
    val de: String,
    val apks: List<String>,
    val signers: List<String>,
) {
    init {
        ProfileRules.requirePackage(packageName)
        require(AndroidProfile.isAppUidInProfile(uid, user.id)) { "UID does not belong to selected user" }
        require(versionCode >= 0 && firstInstallTime > 0 && apks.isNotEmpty() &&
            signers.isNotEmpty() && signers.all(ProfileRules::isDigest)) {
            "Missing package version/signing identity"
        }
    }
    val key: String get() = "${user.storageKey}/$packageName"
}

@Serializable
enum class ProfileData(val archiveName: String, val mode: Int) {
    CE("data", MODE_DATA), DE("device_protected_files", MODE_DATA_DE),
    EXTERNAL("external_files", MODE_DATA_EXT), OBB("obb_files", MODE_DATA_OBB),
    MEDIA("media_files", MODE_DATA_MEDIA);

    companion object {
        fun fromMode(mode: Int): Set<ProfileData> {
            val kinds = entries.filter { mode and it.mode != 0 }.toSet()
            require(kinds.isNotEmpty() && kinds.fold(0) { bits, kind -> bits or kind.mode } == mode) {
                "Select data types only; APKs are shared between profiles"
            }
            return kinds
        }
    }

    fun path(target: ProfileTarget): String = when (this) {
        CE -> target.ce
        DE -> target.de
        EXTERNAL -> "/data/media/${target.user.id}/Android/data/${target.packageName}"
        OBB -> "/data/media/${target.user.id}/Android/obb/${target.packageName}"
        MEDIA -> "/data/media/${target.user.id}/Android/media/${target.packageName}"
    }
}

/** Pure policy shared by discovery, operation preflight and tests. No owner fallback. */
object ProfileRules {
    // Reserved subtree: never ingest it into the legacy package-name-only Room catalog.
    const val VAULT = "neo-profile-backups-v1"
    const val MANIFEST = "profile-snapshot.json"
    private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    fun requirePackage(name: String) { require(packagePattern.matches(name)) { "Invalid package name" } }
    fun isDigest(value: String): Boolean = value.matches(Regex("[0-9a-f]{64}"))

    fun requireSameInstallation(expected: ProfileTarget, actual: ProfileTarget) {
        require(expected.user.id == actual.user.id && expected.user.serial == actual.user.serial) {
            "User changed or was recreated; refresh apps"
        }
        require(actual.user.unlocked) { "Target user is locked or stopped" }
        require(expected.packageName == actual.packageName && expected.uid == actual.uid) {
            "Package installation changed; refresh apps"
        }
        require(expected.versionCode == actual.versionCode && expected.signers.sorted() == actual.signers.sorted()) {
            "Installed version or signing identity changed"
        }
        require(expected.firstInstallTime == actual.firstInstallTime && expected.apks == actual.apks) {
            "Package was reinstalled or its APK paths changed"
        }
        require(expected.ce == actual.ce && expected.de == actual.de) { "Package data paths changed" }
    }

    fun requireRestoreApp(packageName: String, versionCode: Long, target: ProfileTarget) {
        requirePackage(packageName)
        require(target.user.unlocked) { "Destination user is locked or stopped" }
        require(packageName == target.packageName) { "Backup belongs to another app" }
        require(versionCode >= 0 && target.versionCode >= versionCode) {
            "Install the backed-up app version or newer in the destination first"
        }
    }

    fun requireRestore(source: ProfileTarget, target: ProfileTarget) {
        // Source identity is provenance; only the confirmed live destination is installation-bound.
        requireRestoreApp(source.packageName, source.versionCode, target)
        require(source.signers.sorted() == target.signers.sorted()) { "App signing identity differs from backup" }
    }

    fun requirePath(target: ProfileTarget, kind: ProfileData, canonical: String) {
        val pkg = Regex.escape(target.packageName)
        val id = target.user.id
        val expected = when (kind) {
            ProfileData.CE -> Regex("(?:/data|/mnt/expand/[A-Za-z0-9-]+)/user/$id/$pkg")
            ProfileData.DE -> Regex("(?:/data|/mnt/expand/[A-Za-z0-9-]+)/user_de/$id/$pkg")
            else -> Regex(Regex.escape(kind.path(target)))
        }
        require(expected.matches(canonical)) { "Unsafe $kind path for user $id: $canonical" }
    }

    fun requireArchiveEntry(name: String, directory: Boolean, regular: Boolean) {
        require(directory || regular) { "Links and special files are not supported in profile archives" }
        require(!name.startsWith('/') && '\\' !in name && '\u0000' !in name) { "Unsafe archive path" }
        val parts = name.split('/').filter { it.isNotEmpty() && it != "." }
        require(parts.none { it == ".." }) { "Archive path escapes target" }
        require(parts.isNotEmpty() || directory) { "Empty file name in archive" }
        require(parts.firstOrNull() !in setOf("lib", "cache", "code_cache")) { "Protected archive entry" }
    }

    fun isProfileStorageName(name: String?): Boolean = name == VAULT

    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
    fun stopCommand(target: ProfileTarget): String =
        "am force-stop --user ${target.user.id} ${quote(target.packageName)}"
}
