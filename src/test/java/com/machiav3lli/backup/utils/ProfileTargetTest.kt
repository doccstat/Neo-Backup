/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.utils

import com.machiav3lli.backup.MODE_APK
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileTargetTest {
    private val user = ProfileUser(900, 10, "App Clone", true)
    private val target = ProfileTarget(
        user = user,
        packageName = "com.example.fixture",
        uid = 90010334,
        versionCode = 7,
        versionName = "1.2",
        firstInstallTime = 1234,
        ce = "/data/user/900/com.example.fixture",
        de = "/data/user_de/900/com.example.fixture",
        apks = listOf("/data/app/base.apk"),
        signers = listOf("a".repeat(64)),
    )

    @Test
    fun selectedModesIncludeOnlyTheCheckedDataTypes() {
        for (bits in 1 until (1 shl ProfileData.entries.size)) {
            val selected = ProfileData.entries.filterIndexed { index, _ -> bits and (1 shl index) != 0 }.toSet()
            val mode = selected.fold(0) { mask, kind -> mask or kind.mode }
            assertEquals(selected, ProfileData.fromMode(mode))
        }
        for (bad in listOf(0, MODE_APK, MODE_APK or ProfileData.CE.mode, 1 shl 20, -1)) {
            assertThrows(IllegalArgumentException::class.java) { ProfileData.fromMode(bad) }
        }
    }

    @Test
    fun keyIncludesRealUserIdAndSerial() {
        assertEquals("user-900-serial-10/com.example.fixture", target.key)
        assertEquals("user-900-serial-10", user.storageKey)
    }

    @Test
    fun pathsMustBelongToTheSelectedProfile() {
        ProfileRules.requirePath(target, ProfileData.CE, target.ce)
        ProfileRules.requirePath(target, ProfileData.DE, target.de)
        assertThrows(IllegalArgumentException::class.java) {
            ProfileRules.requirePath(target, ProfileData.CE, "/data/user/0/com.example.fixture")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProfileRules.requirePath(target, ProfileData.EXTERNAL, "/data/media/0/Android/data/com.example.fixture")
        }
    }

    @Test
    fun archiveEntriesRejectTraversalLinksAndProtectedRoots() {
        ProfileRules.requireArchiveEntry("files/ok", false, true)
        ProfileRules.requireArchiveEntry("files", true, false)
        for (bad in listOf("../escape", "/absolute", "files/../../escape", "lib/a", "cache/a", "a\\b", "a\u0000b")) {
            assertThrows(IllegalArgumentException::class.java) {
                ProfileRules.requireArchiveEntry(bad, false, true)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProfileRules.requireArchiveEntry("link", false, false)
        }
    }

    @Test
    fun profileVaultIsReservedFromLegacyCleanup() {
        assertTrue(ProfileRules.isProfileStorageName(ProfileRules.VAULT))
        assertFalse(ProfileRules.isProfileStorageName("com.example.fixture"))
        assertFalse(ProfileRules.isProfileStorageName(null))
    }

    @Test
    fun stopAlwaysIncludesExplicitUserAndQuotedPackage() {
        assertEquals("am force-stop --user 900 'com.example.fixture'", ProfileRules.stopCommand(target))
        assertEquals("'a'\\''b'", ProfileRules.quote("a'b"))
    }

    @Test
    fun rejectsRecreatedLockedUpdatedOrReinstalledTargets() {
        for (changed in listOf(
            target.copy(user = user.copy(serial = 900)),
            target.copy(user = user.copy(unlocked = false)),
            target.copy(uid = 90010335),
            target.copy(versionCode = 8),
            target.copy(firstInstallTime = 5678),
            target.copy(signers = listOf("b".repeat(64))),
            target.copy(apks = listOf("/data/app/other.apk")),
            target.copy(ce = "/data/user/0/com.example.fixture"),
            target.copy(de = "/data/user_de/0/com.example.fixture"),
        )) {
            assertThrows(IllegalArgumentException::class.java) { ProfileRules.requireSameInstallation(target, changed) }
        }
    }

    @Test
    fun rejectsUnknownIdentityAndSystemUid() {
        assertThrows(IllegalArgumentException::class.java) { user.copy(id = -1) }
        assertThrows(IllegalArgumentException::class.java) { target.copy(uid = 90001000) }
        assertThrows(IllegalArgumentException::class.java) { target.copy(signers = emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { target.copy(firstInstallTime = 0) }
        assertThrows(IllegalArgumentException::class.java) { target.copy(packageName = "com.example;id") }
    }

    @Test
    fun adoptedStorageAndAllExternalKindsAreProfileBounded() {
        ProfileRules.requirePath(target, ProfileData.CE, "/mnt/expand/aa-bb/user/900/com.example.fixture")
        ProfileRules.requirePath(target, ProfileData.DE, "/mnt/expand/aa-bb/user_de/900/com.example.fixture")
        for (kind in listOf(ProfileData.EXTERNAL, ProfileData.OBB, ProfileData.MEDIA)) {
            ProfileRules.requirePath(target, kind, kind.path(target))
            assertThrows(IllegalArgumentException::class.java) {
                ProfileRules.requirePath(target, kind, kind.path(target).replace("/900/", "/901/"))
            }
        }
    }

    @Test
    fun restoresBetweenEveryProfileAndAfterReinstallation() {
        val copies = listOf(0, 900, 901).map { id -> target.copy(
            user = ProfileUser(id, id + 20, "Destination", true), uid = id * 100000 + 10444,
            firstInstallTime = 9999, apks = listOf("/data/app/new/base.apk"), versionCode = 8,
            ce = "/data/user/$id/com.example.fixture", de = "/data/user_de/$id/com.example.fixture") }
        for (source in copies) for (destination in copies) {
            ProfileRules.requireRestore(source.copy(user = source.user.copy(unlocked = false)), destination)
        }
        copies.forEach { destination -> ProfileRules.requireRestore(target, destination) }
        assertFalse(ProfileRules.isDigest("not-a-digest"))
    }

    @Test
    fun portableRestoreRejectsWrongAppSignerOlderVersionAndLockedDestination() {
        for (destination in listOf(
            target.copy(packageName = "com.example.other"), target.copy(signers = listOf("b".repeat(64))),
            target.copy(versionCode = 6), target.copy(user = user.copy(unlocked = false)),
        )) assertThrows(IllegalArgumentException::class.java) { ProfileRules.requireRestore(target, destination) }
    }

    @Test
    fun legacyRestoreChecksPackageVersionAndUnlockWithoutInventingSigningMetadata() {
        ProfileRules.requireRestoreApp(target.packageName, 6, target)
        ProfileRules.requireRestoreApp(target.packageName, 7, target)
        for (version in listOf(-1L, 8L)) assertThrows(IllegalArgumentException::class.java) {
            ProfileRules.requireRestoreApp(target.packageName, version, target)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProfileRules.requireRestoreApp("com.example.other", 7, target)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProfileRules.requireRestoreApp(target.packageName, 7, target.copy(user = user.copy(unlocked = false)))
        }
    }
}
