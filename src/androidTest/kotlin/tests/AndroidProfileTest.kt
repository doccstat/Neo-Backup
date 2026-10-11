/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package tests

import android.content.pm.ApplicationInfo
import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry
import com.machiav3lli.backup.data.dbs.entity.PackageInfo
import com.machiav3lli.backup.manager.handler.ShellCommands
import org.junit.Assert.assertEquals
import org.junit.Test

/** Read-only integration checks; these tests never back up, install or restore an app. */
class AndroidProfileTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun currentProfileBelongsToNeoProcess() {
        assertEquals(Process.myUid() / 100_000, ShellCommands.currentProfile)
    }

    @Test
    fun packageMetadataUsesUidNotDataDirectory() {
        val pi = context.packageManager.getPackageInfo(context.packageName, 0)
        val appInfo = ApplicationInfo(pi.applicationInfo!!)
        pi.applicationInfo = appInfo
        appInfo.uid = 99_910_123
        for (path in listOf("/data/data/${pi.packageName}", "/data/user/0/${pi.packageName}", "/data/system")) {
            appInfo.dataDir = path
            assertEquals(999, PackageInfo(context, pi).profileId)
        }
    }

    @Test
    fun missingApplicationInfoDoesNotImplyOwner() {
        val pi = context.packageManager.getPackageInfo(context.packageName, 0)
        pi.applicationInfo = null
        assertEquals(-1, PackageInfo(context, pi).profileId)
    }
}
