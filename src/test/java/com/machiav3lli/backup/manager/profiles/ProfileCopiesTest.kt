/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import com.machiav3lli.backup.data.dbs.entity.Backup
import com.machiav3lli.backup.utils.ProfileData
import com.machiav3lli.backup.utils.ProfileTarget
import com.machiav3lli.backup.utils.ProfileUser
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class ProfileCopiesTest {
    private val user = ProfileUser(900, 10, "App Clone", true)
    private val target = ProfileTarget(user, "com.example.fixture", 90010334, 7, "1", 1234,
        "/data/user/900/com.example.fixture", "/data/user_de/900/com.example.fixture",
        listOf("/data/app/base.apk"), listOf("a".repeat(64)))
    private val copies = ProfileCopies(listOf(user), listOf(target), emptyList())

    @Test fun targetedCatalogRoundTripsAndAllowsAbsentAndLockedCopies() {
        assertEquals(copies, Json.decodeFromString<ProfileCopies>(Json.encodeToString(copies)).checked(target.packageName))
        assertTrue(copies.copy(targets = emptyList()).checked(target.packageName).targets.isEmpty())
        assertTrue(ProfileCopies(listOf(user.copy(unlocked = false)), emptyList(), listOf("Locked"))
            .checked(target.packageName).targets.isEmpty())
    }

    @Test fun catalogRejectsWrongAppUserSerialLockedTargetAndDuplicates() {
        for (bad in listOf(copies.copy(users = emptyList()), copies.copy(users = listOf(user, user)),
            copies.copy(targets = listOf(target, target)), copies.copy(users = listOf(user.copy(serial = 11))),
            copies.copy(targets = listOf(target.copy(packageName = "com.example.other"))),
            copies.copy(targets = listOf(target.copy(user = user.copy(unlocked = false)))))) {
            assertThrows(IllegalArgumentException::class.java) { bad.checked(target.packageName) }
        }
    }

    @Test fun legacyPlainEncodingUsesOnlyTheRecordedArchiveName() {
        val backup = Backup(packageName = target.packageName, packageLabel = "Fixture",
            backupDate = LocalDateTime.of(2026, 1, 1, 0, 0), cpuArch = "arm64")
        for ((compression, suffix) in listOf(null to ".tar", "" to ".tar", "no" to ".tar",
            "gz" to ".tar.gz", "zst" to ".tar.zst")) {
            val encoding = ProfileArchiveCodec.legacy(backup.copy(compressionType = compression)).encoding
            assertEquals(suffix, encoding.suffix)
            assertEquals("none", encoding.encryption)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProfileArchiveCodec.legacy(backup.copy(compressionType = "../../other"))
        }
        val pgp = ProfileArchiveCodec.legacy(backup.copy(cipherType = "AES_256")).encoding
        assertEquals("pgp", pgp.encryption)
        assertEquals(".tar.enc", pgp.suffix)
        assertThrows(IllegalArgumentException::class.java) {
            ProfileArchiveCodec.legacy(backup.copy(cipherType = "unknown"))
        }
    }

    @Test fun legacyTypesUseActualFlagsNotTheUmbrellaDataMode() {
        for (bits in 0 until (1 shl ProfileData.entries.size)) {
            val kinds = ProfileData.entries.filterIndexed { i, _ -> bits and (1 shl i) != 0 }.toSet()
            val backup = Backup(packageName = target.packageName, packageLabel = "Fixture",
                backupDate = LocalDateTime.of(2026, 1, 1, 0, 0), cpuArch = "arm64",
                hasApk = true, hasAppData = ProfileData.CE in kinds, hasDevicesProtectedData = ProfileData.DE in kinds,
                hasExternalData = ProfileData.EXTERNAL in kinds, hasObbData = ProfileData.OBB in kinds,
                hasMediaData = ProfileData.MEDIA in kinds)
            assertEquals(kinds, backup.profileData())
        }
    }
}
