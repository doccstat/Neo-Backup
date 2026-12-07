#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Source-wiring guards; PackageRefreshTest exercises the Android implementation."""
from pathlib import Path
import unittest

SOURCE = (Path(__file__).resolve().parents[1] /
          "src/main/java/com/machiav3lli/backup/data/repository/PackageRepository.kt").read_text()
UPDATE = SOURCE[SOURCE.index("    suspend fun updatePackage("):
                SOURCE.index("    suspend fun upsertAppInfo(")]


class PackageRefreshWiringTest(unittest.TestCase):
    def test_refresh_dispatches_metadata_to_io_without_querying_sizes(self):
        self.assertIn("private val cc = Dispatchers.IO", SOURCE)
        self.assertIn("suspend fun updatePackage(packageName: String): Unit = withContext(cc)", UPDATE)
        self.assertIn("AppInfo(appContext, appContext.packageManager.getPackageInfo(", UPDATE)
        self.assertIn("PackageManager.GET_PERMISSIONS", UPDATE)
        for expensive in ("Package(appContext", "refreshFromPackageManager", "refreshStorageStats"):
            self.assertNotIn(expensive, UPDATE)

    def test_uninstalled_history_and_special_exclusion_are_preserved(self):
        self.assertIn("catch (e: PackageManager.NameNotFoundException)", UPDATE)
        self.assertIn("getBackups(packageName).maxByOrNull { it.backupDate }?.toAppInfo()", UPDATE)
        self.assertIn("new != null && !new.isSpecial", UPDATE)
        self.assertIn("dao.upsert(new)", UPDATE)

    def test_all_screens_share_the_catalog_without_persistent_replay(self):
        self.assertIn("private val packagesFlow by lazy", SOURCE)
        self.assertIn("fun getPackagesFlow(): Flow<List<Package>> = packagesFlow", SOURCE)
        shared = SOURCE[SOURCE.index("private val packagesFlow by lazy"):SOURCE.index("    fun getPackagesFlow()")]
        self.assertIn(".shareIn(", shared)
        self.assertIn("NeoApp.NB.applicationScope", shared)
        self.assertIn("SharingStarted.WhileSubscribed(STATEFLOW_SUBSCRIBE_BUFFER, replayExpirationMillis = 0)", shared)
        self.assertIn("backupsCache.observeBackupsMap()", shared)
        self.assertLess(shared.index(".withStorageStats("), shared.index(".combine(backupsCache"))
        self.assertIn("withCatalogBackups(backups[it.packageName].orEmpty())", shared)
        self.assertIn("ProcessLifecycleOwner.get().lifecycle.currentStateFlow", shared)
        self.assertIn("it.isAtLeast(Lifecycle.State.STARTED)", shared)
        self.assertIn("dao.getAllFlow()", shared)
        self.assertIn("replay = 1", shared)

    def test_catalog_constructor_never_queries_sizes(self):
        root = Path(__file__).resolve().parents[1] / "src/main/java/com/machiav3lli/backup"
        package = (root / "data/entity/Package.kt").read_text()
        constructor = package[package.index("    internal constructor(appInfo:"):
                              package.index("    internal fun withStorageStats")]
        self.assertNotIn("refreshStorageStats", constructor)
        backend = (root / "utils/BackendUtils.kt").read_text()
        catalog = backend[backend.index("fun List<AppInfo>.toPackageList("):
                          backend.index("@Throws(PackageManager.NameNotFoundException::class)")]
        self.assertIn("Package(it)", catalog)
        self.assertNotIn("Package(context, it)", catalog)

    def test_pending_and_failed_sizes_have_visible_states(self):
        root = Path(__file__).resolve().parents[1] / "src/main/java/com/machiav3lli/backup"
        items = (root / "utils/ItemUtils.kt").read_text()
        self.assertIn("pending -> stringResource(R.string.storage_sizes_pending)", items)
        self.assertIn("unavailable -> stringResource(R.string.storage_sizes_unavailable)", items)
        self.assertEqual(3, items.count("storageStatsPending, storageStatsUnavailable"))
        totals = (root / "ui/sheets/SortFilterSheet.kt").read_text()
        self.assertEqual(2, totals.count("stats.sizesPending, stats.sizesUnavailable"))
        for page in ("HomePage", "BatchPage"):
            self.assertIn("R.string.storage_sizes_progress", (root / f"ui/pages/{page}.kt").read_text())


if __name__ == "__main__":
    unittest.main(verbosity=2)
