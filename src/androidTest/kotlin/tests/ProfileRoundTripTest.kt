/* SPDX-License-Identifier: AGPL-3.0-or-later */
package tests

import androidx.test.platform.app.InstrumentationRegistry
import com.machiav3lli.backup.NeoApp
import com.machiav3lli.backup.data.entity.Package
import com.machiav3lli.backup.data.entity.StorageFile
import com.machiav3lli.backup.manager.handler.BackupRestoreHelper
import com.machiav3lli.backup.manager.handler.ShellHandler.Companion.runAsRoot
import com.machiav3lli.backup.manager.handler.findBackupsPackage
import com.machiav3lli.backup.manager.profiles.ProfileDirectories
import com.machiav3lli.backup.manager.profiles.ProfileDiscovery
import com.machiav3lli.backup.manager.profiles.profileData
import com.machiav3lli.backup.utils.ProfileData
import com.machiav3lli.backup.utils.ProfileRules.quote
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.nio.file.Files

/** Opt in with -e profileFixtureUsers 0,10,X. Only this fixed, disposable fixture is ever modified. */
class ProfileRoundTripTest {
    @Test fun reloadAndRestoreEverySourceToEveryDestination() = runBlocking {
        val arg = InstrumentationRegistry.getArguments().getString("profileFixtureUsers")
        assumeNotNull(arg)
        val ids = arg!!.split(',').map(String::toInt)
        require(ids.size == 3 && ids.distinct().size == 3 && 0 in ids)
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val pkg = "org.neobackup.profilefixture"
        val app = Package(ctx, pkg)
        val copies = ProfileDiscovery(ctx).copies(pkg).targets.filter { it.user.id in ids }
        assertEquals(ids.toSet(), copies.map { it.user.id }.toSet())
        val shell = requireNotNull(NeoApp.shellHandler)
        val kinds = ProfileData.entries.toSet()
        val mode = kinds.fold(0) { bits, kind -> bits or kind.mode }
        val history = app.backupList
        val previousRoot = runCatching { NeoApp.backupRoot }.getOrNull()
        val temp = Files.createTempDirectory(ctx.cacheDir.toPath(), "roundtrip-").toFile()
        val marker = "neo-profile-sentinel"
        try {
            NeoApp.backupRoot = StorageFile(temp)
            app.setBackupList(emptySet())
            for (copy in copies) {
                assertEquals(kinds, ProfileDirectories(ctx).check(copy, kinds, restoring = false).keys)
                for (kind in kinds) {
                    val path = quote("${kind.path(copy)}/$marker")
                    val value = "${copy.user.id}:${kind.name}"
                    val setOwner = if (kind == ProfileData.CE || kind == ProfileData.DE) " && chown ${copy.uid}:${copy.uid} $path" else ""
                    runAsRoot("test ! -L $path && printf %s ${quote(value)} > $path$setOwner")
                }
                val saved = BackupRestoreHelper.backup(ctx, null, shell, app, mode, source = copy)
                assertTrue(saved.message, saved.succeeded)
                assertEquals(kinds, saved.backup!!.profileData())
            }
            // Rebuild the index from files. None of the in-memory action results are used to restore.
            app.setBackupList(emptySet())
            val generations = findBackupsPackage(pkg).getValue(pkg)
            assertEquals(3, generations.size)
            assertEquals(ids.toSet(), generations.map { it.profileId }.toSet())
            assertEquals(3, generations.map { it.dir!!.path }.distinct().size)
            val expected = ids.associateWith { it }.toMutableMap()
            for (generation in generations) for (destination in copies) {
                val restored = BackupRestoreHelper.restore(ctx, null, shell, app, mode, generation, destination = destination)
                assertTrue(restored.message, restored.succeeded)
                expected[destination.user.id] = generation.profileId
                for (copy in copies) for (kind in kinds) {
                    val path = quote("${kind.path(copy)}/$marker")
                    assertEquals("${expected.getValue(copy.user.id)}:${kind.name}", runAsRoot("cat $path").out.single())
                    if (kind == ProfileData.CE || kind == ProfileData.DE) {
                        assertEquals(copy.uid.toString(), runAsRoot("stat -c %u $path").out.single())
                    }
                }
            }
        } finally {
            app.setBackupList(history)
            NeoApp.backupRoot = previousRoot
            StorageFile(temp).deleteRecursive()
        }
    }
}
