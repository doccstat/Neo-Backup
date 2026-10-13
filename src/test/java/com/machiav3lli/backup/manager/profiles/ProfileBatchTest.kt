/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.manager.profiles

import com.machiav3lli.backup.utils.ProfileData
import com.machiav3lli.backup.utils.ProfileTarget
import com.machiav3lli.backup.utils.ProfileUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProfileBatchTest {
    private fun target(user: Int, serial: Int = user) = ProfileTarget(
        ProfileUser(user, serial, "Clone", true), "com.example.fixture", user * 100000 + 10334,
        7, "1.2", 1234, "/data/user/$user/com.example.fixture", "/data/user_de/$user/com.example.fixture",
        listOf("/data/app/base.apk"), listOf("a".repeat(64)))
    private val apps = listOf(target(0), target(900, 10), target(901))
    private val keys = apps.map { it.key }.toSet()
    private fun snapshot(app: ProfileTarget, id: Int = 1, created: String = "2026-10-11T00:00:00Z") = ProfileSnapshot(
        id = "12345678-1234-1234-1234-${id.toString().padStart(12, '0')}", created = created, target = app,
        archives = listOf(ProfileArchive(ProfileData.CE, "data.tar", 1024, "b".repeat(64), ProfileEncoding())))

    @Test fun appBackupKeepsIndependentDataSelectionsForEachClone() {
        val modes = mapOf(apps[1] to ProfileData.DE.mode,
            apps[2] to (ProfileData.EXTERNAL.mode or ProfileData.MEDIA.mode))
        val backedUp = mutableMapOf<String, Set<ProfileData>>()
        runBlocking {
            ProfileBatch.backupApp(apps[0].packageName, modes).execute(current = { it },
                backup = { backedUp[it.key] = ProfileData.fromMode(modes.getValue(it)) },
                restore = { _, _ -> fail("Unexpected restore") }, progress = { _, _ -> })
        }
        assertEquals(mapOf(apps[1].key to setOf(ProfileData.DE),
            apps[2].key to setOf(ProfileData.EXTERNAL, ProfileData.MEDIA)), backedUp)
        assertFalse(backedUp.containsKey(apps[0].key))
    }

    @Test fun appBackupRejectsOwnerWrongAppAndInvalidModesBeforeMutation() {
        for (modes in listOf(emptyMap(), mapOf(apps[0] to ProfileData.CE.mode),
            mapOf(apps[1].copy(packageName = "com.example.other") to ProfileData.CE.mode),
            mapOf(apps[1] to 0), mapOf(apps[1] to com.machiav3lli.backup.MODE_APK))) {
            assertThrows(IllegalArgumentException::class.java) { ProfileBatch.backupApp(apps[0].packageName, modes) }
        }
    }

    @Test fun samePackageAcrossProfilesIsNotDeduplicated() {
        val batch = ProfileBatch.plan(apps, keys, false)
        assertEquals(listOf(0, 900, 901), batch.items.map { it.target.user.id })
        assertEquals(listOf(0, 10, 901), batch.items.map { it.target.user.serial })
        assertTrue(batch.items.all { it.snapshot == null })
    }

    @Test fun rejectsMissingHiddenEmptyOrDuplicateSelections() {
        assertThrows(IllegalArgumentException::class.java) { ProfileBatch.plan(apps, emptySet(), false) }
        assertThrows(IllegalArgumentException::class.java) { ProfileBatch.plan(apps.drop(1), keys, false) }
        assertThrows(IllegalArgumentException::class.java) { ProfileBatch.plan(apps + apps[0], keys, false) }
        assertThrows(IllegalArgumentException::class.java) { ProfileBatch.plan(apps, setOf("com.example.fixture"), false) }
    }

    @Test fun rejectsLockedTargetsAndNeoBeforeMutation() {
        val locked = apps[1].copy(user = apps[1].user.copy(unlocked = false))
        val neo = apps[0].copy(packageName = "com.machiav3lli.backup.debug")
        for (app in listOf(locked, neo)) {
            assertThrows(IllegalArgumentException::class.java) { ProfileBatch.plan(listOf(app), setOf(app.key), false) }
        }
    }

    @Test fun restorePinsTheNewestCompatibleSnapshotPerIdentity() {
        val snapshots = apps.associate { app -> app.key to listOf(
            snapshot(app, 1), snapshot(app, 2, "2026-10-12T00:00:00Z"),
            snapshot(app.copy(signers = listOf("c".repeat(64))), 3, "2026-10-13T00:00:00Z")) }
        val batch = ProfileBatch.plan(apps, keys, true, snapshots)
        assertEquals(3, batch.items.size)
        batch.items.forEach { item ->
            assertEquals(item.target, item.snapshot!!.target)
            assertEquals("2026-10-12T00:00:00Z", item.snapshot.created)
        }
    }

    @Test fun restoreRejectsIncompatibleAppsNotDifferentSourceProfiles() {
        for (source in listOf(apps[0], target(900, 11), apps[1].copy(firstInstallTime = 5555))) {
            val batch = ProfileBatch.plan(listOf(apps[1]), setOf(apps[1].key), true,
                mapOf(apps[1].key to listOf(snapshot(source))))
            assertEquals(apps[1], batch.items.single().target)
            assertEquals(source, batch.items.single().snapshot!!.target)
        }
        val changed = listOf(apps[1].copy(packageName = "com.example.other"),
            apps[1].copy(signers = listOf("c".repeat(64))), apps[1].copy(versionCode = 8))
        for (source in changed) {
            assertThrows(IllegalArgumentException::class.java) {
                ProfileBatch.plan(listOf(apps[1]), setOf(apps[1].key), true,
                    mapOf(apps[1].key to listOf(snapshot(source))))
            }
        }
        assertThrows(IllegalArgumentException::class.java) { ProfileBatch.plan(apps, keys, true) }
    }

    @Test fun invalidDatesAreNotOfferedAsLatestSnapshots() {
        assertTrue(ProfileBatch.compatibleSnapshots(apps[0], listOf(snapshot(apps[0], created = "broken"))).isEmpty())
    }

    @Test fun validatesEntireBatchBeforeStartingAnyApp() {
        val calls = mutableListOf<String>()
        var checking: ProfileTarget? = null
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                ProfileBatch.plan(apps, keys, false).execute(
                    current = { if (it.user.id == 901) it.copy(user = it.user.copy(serial = 902)) else it },
                    backup = { calls += it.key }, restore = { _, _ -> fail("Unexpected restore") },
                    progress = { count, item -> assertEquals(0, count); checking = item?.target })
            }
        }
        assertTrue(calls.isEmpty())
        assertEquals(apps[2], checking)
    }

    @Test fun executesExactTargetsSequentiallyAndReportsProgress() {
        val calls = mutableListOf<ProfileTarget>()
        val completed = mutableListOf<Int>()
        runBlocking {
            ProfileBatch.plan(apps, keys, false).execute(current = { it }, backup = { calls += it },
                restore = { _, _ -> fail("Unexpected restore") }, progress = { count, item -> if (item == null) completed += count })
        }
        assertEquals(apps, calls)
        assertEquals(listOf(1, 2, 3), completed)
    }

    @Test fun restoreUsesConfirmedSnapshotNotAChangedListIndex() {
        val catalogs = apps.associate { it.key to mutableListOf(snapshot(it)) }.toMutableMap()
        val batch = ProfileBatch.plan(apps, keys, true, catalogs)
        catalogs.values.forEach { it.clear() }
        val restored = mutableListOf<ProfileSnapshot>()
        runBlocking {
            batch.execute(current = { it }, backup = { fail("Unexpected backup") },
                restore = { app, snapshot -> assertEquals(app, snapshot.target); restored += snapshot }, progress = { _, _ -> })
        }
        assertEquals(3, restored.size)
        assertEquals(apps.map { it.key }, restored.map { it.target.key })
    }

    @Test fun failureOrCancellationStopsRemainingAppsWithoutRetry() {
        for (failure in listOf(IllegalStateException("fixture failure"), CancellationException("fixture cancellation"))) {
            val calls = mutableListOf<String>()
            assertThrows(failure.javaClass) {
                runBlocking {
                    ProfileBatch.plan(apps, keys, false).execute(current = { it }, backup = {
                        calls += it.key
                        if (it.user.id == 900) throw failure
                    }, restore = { _, _ -> fail("Unexpected restore") }, progress = { _, _ -> })
                }
            }
            assertEquals(apps.take(2).map { it.key }, calls)
        }
    }
}
