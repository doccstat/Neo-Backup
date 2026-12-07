/* SPDX-License-Identifier: AGPL-3.0-or-later */
package tests

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.test.platform.app.InstrumentationRegistry
import com.machiav3lli.backup.data.dbs.dao.AppInfoDao
import com.machiav3lli.backup.data.dbs.entity.AppInfo
import com.machiav3lli.backup.data.dbs.entity.Backup
import com.machiav3lli.backup.data.entity.BackupsCache
import com.machiav3lli.backup.data.entity.Package
import com.machiav3lli.backup.data.repository.PackageRepository
import com.machiav3lli.backup.utils.getPackageStorageStats
import com.machiav3lli.backup.utils.getStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.time.LocalDateTime

/** Read-only metadata/own-size checks; the DAO records updates without touching a database. */
class PackageRefreshTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val updates = mutableListOf<AppInfo>()
    private val cache = BackupsCache()
    private var sizeQueries = 0
    private val app = object : Application() {
        init { attachBaseContext(context) }

        override fun getPackageManager(): PackageManager {
            assertNotSame("Package lookup blocked the UI thread", Looper.getMainLooper(), Looper.myLooper())
            return super.getPackageManager()
        }

        override fun getSystemService(name: String): Any? {
            if (name == Context.STORAGE_STATS_SERVICE) sizeQueries++
            return super.getSystemService(name)
        }
    }
    private val dao = Proxy.newProxyInstance(
        AppInfoDao::class.java.classLoader, arrayOf(AppInfoDao::class.java)
    ) { _, method, args ->
        when (method.name) {
            "upsert" -> {
                updates.addAll((args!![0] as Array<*>).map { it as AppInfo })
                Unit
            }
            "getAllFlow" -> flowOf(emptyList<AppInfo>())
            else -> error("Unexpected DAO call: ${method.name}")
        }
    } as AppInfoDao
    private val repository = PackageRepository(dao, app, cache)

    @Test
    fun refreshFromMainReadsMetadataOnIoWithoutStorageQueries() = runBlocking {
        withContext(Dispatchers.Main) { repository.updatePackage(context.packageName) }
        assertEquals(context.packageName, updates.single().packageName)
        assertTrue(updates.single().installed)
        assertEquals(0, sizeQueries)
    }

    @Test
    fun uninstalledPackageKeepsNewestBackupMetadata() = runBlocking {
        val old = backup("com.machiav3lli.backup.tests.missing", 1)
        val latest = old.copy(versionCode = 2, backupDate = old.backupDate.plusDays(1))
        cache.updateBackups(old.packageName, linkedSetOf(latest, old))
        withContext(Dispatchers.Main) { repository.updatePackage(old.packageName) }
        assertEquals(2, updates.single().versionCode)
        assertFalse(updates.single().installed)
        assertEquals(0, sizeQueries)
    }

    @Test
    fun unknownAndSpecialPackagesDoNotBecomeAppRows() = runBlocking {
        val special = backup("special.sms", 1)
        cache.updateBackups(special.packageName, setOf(special))
        withContext(Dispatchers.Main) {
            repository.updatePackage("com.machiav3lli.backup.tests.missing")
            repository.updatePackage(special.packageName)
        }
        assertTrue(updates.isEmpty())
        assertEquals(0, sizeQueries)
    }

    @Test
    fun screensReuseTheSameCatalogFlow() {
        assertSame(repository.getPackagesFlow(), repository.getPackagesFlow())
    }

    @Test
    fun catalogMetadataAndSizeSnapshotsPreservePendingFailureAndRealValues() = runBlocking {
        withContext(Dispatchers.IO) {
            val metadata = AppInfo(app, app.packageManager.getPackageInfo(
                context.packageName, PackageManager.GET_PERMISSIONS
            ))
            val pending = Package(metadata)
            assertEquals(0, sizeQueries)
            assertTrue(pending.storageStatsPending)
            val stats = requireNotNull(app.getPackageStorageStats(context.packageName))
            val ready = pending.withStorageStats(stats)
            assertEquals(1, sizeQueries)
            assertSame(metadata, ready.packageInfo)
            assertEquals(stats.appBytes, ready.appBytes)
            assertEquals(stats.dataBytes, ready.dataBytes)
            assertEquals(stats.cacheBytes, ready.storageStats!!.cacheBytes)
            assertFalse(ready.storageStatsPending)
            assertFalse(ready.storageStatsUnavailable)
            assertTrue(pending.storageStatsPending)
            assertTrue(getStats(listOf(pending)).sizesPending)
            assertTrue(getStats(listOf(pending.withStorageStats(null))).sizesUnavailable)
            val totals = getStats(listOf(ready))
            assertEquals(stats.appBytes, totals.szApps)
            assertEquals(stats.dataBytes, totals.szData)
            assertFalse(totals.sizesPending)
            assertFalse(totals.sizesUnavailable)
        }
    }

    private fun backup(name: String, version: Int) = Backup(
        packageName = name, packageLabel = name, versionCode = version,
        backupDate = LocalDateTime.of(2026, 1, 1, 0, 0), cpuArch = null,
    )
}
