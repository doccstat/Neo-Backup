package com.machiav3lli.backup.data.repository

import android.app.Application
import android.content.pm.PackageManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.machiav3lli.backup.NeoApp
import com.machiav3lli.backup.R
import com.machiav3lli.backup.STATEFLOW_SUBSCRIBE_BUFFER
import com.machiav3lli.backup.data.dbs.dao.AppInfoDao
import com.machiav3lli.backup.data.dbs.entity.AppInfo
import com.machiav3lli.backup.data.dbs.entity.Backup
import com.machiav3lli.backup.data.entity.BackupsCache
import com.machiav3lli.backup.data.entity.Package
import com.machiav3lli.backup.manager.handler.LogsHandler
import com.machiav3lli.backup.manager.handler.ShellCommands
import com.machiav3lli.backup.utils.getPackageStorageStats
import com.machiav3lli.backup.utils.toPackageList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import timber.log.Timber

class PackageRepository(
    private val dao: AppInfoDao,
    private val appContext: Application,
    private val backupsCache: BackupsCache,
) {
    private val cc = Dispatchers.IO

    fun getBackupsFlow(): Flow<Map<String, Set<Backup>>> =
        backupsCache.observeBackupsMap().flowOn(cc)

    fun getBackupsListFlow(): Flow<List<Backup>> =
        backupsCache.observeBackupsList().flowOn(cc)

    fun getBackupsFlow(packageName: String): Flow<Set<Backup>> =
        backupsCache.observeBackups(packageName).flowOn(cc)

    fun getBackupsMap(): Map<String, Set<Backup>> =
        backupsCache.getBackupsMap()

    val isInitialized: Boolean
        get() = backupsCache.isInitialized

    fun getBackupsList(): List<Backup> =
        backupsCache.getBackupsList()

    fun getBackups(packageName: String): Set<Backup> =
        backupsCache.getBackups(packageName)

    // One foreground size scan, independent of backup-cache notifications and list availability.
    private val packagesFlow by lazy {
        dao.getAllFlow()
            .map { it.toPackageList(appContext) }
            .withStorageStats(
                ProcessLifecycleOwner.get().lifecycle.currentStateFlow.map {
                    it.isAtLeast(Lifecycle.State.STARTED)
                }
            ) { pkg ->
                val stats = try {
                    appContext.getPackageStorageStats(pkg.packageName)
                } catch (e: PackageManager.NameNotFoundException) {
                    LogsHandler.logException(e, "Could not refresh StorageStats. Package was not found")
                    null
                }
                pkg.withStorageStats(stats)
            }
            .combine(backupsCache.observeBackupsMap()) { packages, backups ->
                packages.map { it.withCatalogBackups(backups[it.packageName].orEmpty()) }
            }
            .flowOn(cc)
            .shareIn(
                NeoApp.NB.applicationScope,
                SharingStarted.WhileSubscribed(STATEFLOW_SUBSCRIBE_BUFFER, replayExpirationMillis = 0),
                replay = 1,
            )
    }

    fun getPackagesFlow(): Flow<List<Package>> = packagesFlow

    suspend fun updatePackage(packageName: String): Unit = withContext(cc) {
        Package.invalidateCacheForPackage(packageName)
        // Only metadata is persisted here; constructing Package also queries storage sizes.
        val new = try {
            AppInfo(appContext, appContext.packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS))
        } catch (e: PackageManager.NameNotFoundException) {
            getBackups(packageName).maxByOrNull { it.backupDate }?.toAppInfo()
        }
        if (new != null && !new.isSpecial) {
            dao.upsert(new)
        }
    }

    suspend fun upsertAppInfo(vararg appInfos: AppInfo) =
        dao.upsert(*appInfos)

    suspend fun replaceAppInfos(vararg appInfos: AppInfo) =
        dao.updateList(*appInfos)

    fun updatePackageBackups(packageName: String, backups: Set<Backup>) = runBlocking(cc) {
        backupsCache.updateBackups(packageName, backups)
    }

    fun replaceAllBackups(backups: Map<String, Set<Backup>>) = runBlocking(cc) {
        backupsCache.replaceAll(backups)
    }

    fun emptyBackupsTable() = runBlocking(cc) {
        backupsCache.clear()
    }

    fun deleteBackupsOf(packageNames: List<String>) = runBlocking(cc) {
        backupsCache.removeAll(packageNames)
    }

    suspend fun rewriteBackup(pkg: Package?, backup: Backup, transform: Backup.() -> Backup) {
        pkg?.rewriteBackup(backup, transform)
    }

    suspend fun deleteAppInfoOf(packageName: String) = dao.deleteAllOf(packageName)

    suspend fun deleteBackup(pkg: Package?, backup: Backup, onDismiss: () -> Unit) =
        pkg?.let { pkg ->
            pkg.removeBackup(backup)
            if (!pkg.isInstalled && pkg.backupList.isEmpty() && backup.packageLabel != "? INVALID") {
                dao.deleteAllOf(pkg.packageName)
                onDismiss()
            }
        }

    suspend fun deleteAllBackups(pkg: Package?, onDismiss: () -> Unit) {
        pkg?.let { pkg ->
            pkg.deleteAllBackups()
            if (!pkg.isInstalled && pkg.backupList.isEmpty()) {
                dao.deleteAllOf(pkg.packageName)
                onDismiss()
            }
        }
    }

    @Throws(ShellCommands.ShellActionFailedException::class)
    suspend fun enableDisable(packageName: String, users: List<String>, enable: Boolean) {
        ShellCommands.enableDisable(users, packageName, enable)
    }

    suspend fun uninstall(
        mPackage: Package?,
        users: List<String>,
        onDismiss: () -> Unit,
        showNotification: (String) -> Unit,
    ) {
        mPackage?.let { mPackage ->
            Timber.i("uninstalling: ${mPackage.packageLabel}")
            try {
                ShellCommands.uninstall(
                    users,
                    mPackage.packageName, mPackage.apkPath,
                    mPackage.dataPath, mPackage.isSystem
                )
                if (mPackage.backupList.isEmpty()) {
                    dao.deleteAllOf(mPackage.packageName)
                    onDismiss()
                }
                showNotification(appContext.getString(R.string.uninstallSuccess))
            } catch (e: ShellCommands.ShellActionFailedException) {
                showNotification(appContext.getString(R.string.uninstallFailure))
                e.message?.let { message -> LogsHandler.logErrors(message) }
            }
        }
    }
}