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
        self.assertIn("dao.update(new)", UPDATE)

    def test_all_screens_share_the_catalog_without_persistent_replay(self):
        self.assertIn("private val packagesFlow by lazy", SOURCE)
        self.assertIn("fun getPackagesFlow(): Flow<List<Package>> = packagesFlow", SOURCE)
        shared = SOURCE[SOURCE.index("private val packagesFlow by lazy"):SOURCE.index("    fun getPackagesFlow()")]
        self.assertIn(".shareIn(", shared)
        self.assertIn("NeoApp.NB.applicationScope", shared)
        self.assertIn("SharingStarted.WhileSubscribed(STATEFLOW_SUBSCRIBE_BUFFER, replayExpirationMillis = 0)", shared)
        self.assertIn("backupsCache.observeBackupsList()", shared)
        self.assertIn("dao.getAllFlow()", shared)
        self.assertIn("replay = 1", shared)


if __name__ == "__main__":
    unittest.main(verbosity=2)
