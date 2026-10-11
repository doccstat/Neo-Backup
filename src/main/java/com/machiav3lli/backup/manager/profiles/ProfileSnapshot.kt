/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import com.machiav3lli.backup.utils.ProfileData
import com.machiav3lli.backup.utils.ProfileRules
import com.machiav3lli.backup.utils.ProfileTarget
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class ProfileArchive(
    val kind: ProfileData, val file: String, val bytes: Long, val sha256: String,
    val encoding: ProfileEncoding,
) {
    init {
        require(file.matches(Regex("[a-z_]+\\.tar(?:\\.(?:gz|zst))?(?:\\.enc)?")))
        require(file == kind.archiveName + encoding.suffix)
        require(bytes > 0 && ProfileRules.isDigest(sha256))
    }
}

@Serializable
data class ProfileEncoding(
    val compression: String? = null,
    val encryption: String = "none",
    val iv: ByteArray = byteArrayOf(),
    val salt: ByteArray = byteArrayOf(),
) {
    init {
        require(compression in listOf(null, "gz", "zst"))
        require(encryption in listOf("none", "password", "pgp"))
        require(encryption != "password" || (iv.size == 16 && salt.isNotEmpty()))
    }
    val suffix: String get() = ".tar" + (compression?.let { ".$it" } ?: "") +
        if (encryption == "none") "" else ".enc"

    override fun equals(other: Any?): Boolean = other is ProfileEncoding &&
        compression == other.compression && encryption == other.encryption &&
        iv.contentEquals(other.iv) && salt.contentEquals(other.salt)

    override fun hashCode(): Int = 31 * (31 * (31 * (compression?.hashCode() ?: 0) +
        encryption.hashCode()) + iv.contentHashCode()) + salt.contentHashCode()
}

@Serializable
data class ProfileSnapshot(
    val format: Int = 1,
    val id: String,
    val created: String,
    val target: ProfileTarget,
    val archives: List<ProfileArchive>,
) {
    init {
        require(format == 1) { "Unknown profile snapshot format" }
        require(id.matches(Regex("[a-f0-9-]{36}")))
        require(archives.isNotEmpty() && archives.distinctBy { it.kind }.size == archives.size)
        require(archives.any { it.kind == ProfileData.CE }) { "Profile snapshot must include CE data" }
    }
}

/** APKs are shared between users. Serialize operations on the same package, not all apps. */
object ProfileOperationLocks {
    private val locks = ConcurrentHashMap<String, Mutex>()
    fun forPackage(packageName: String): Mutex = locks.computeIfAbsent(packageName) { Mutex() }
}
