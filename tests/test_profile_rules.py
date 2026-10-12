#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Source-wiring checks only. JVM tests execute the real policies and tar parser.

No Android device, root operation, or duplicated Python policy implementation.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "src/main/java/com/machiav3lli/backup"


class ProfileWiringTest(unittest.TestCase):
    def test_legacy_scan_excludes_profile_vault_before_cleanup(self):
        source = (JAVA / "manager/handler/BackendController.kt").read_text()
        start = source.index("suspend fun handleDirectory(")
        end = source.index("fun indent(", start)
        method = source[start:end]
        self.assertLess(method.index("isProfileStorageName"), method.index("damagedOp"))
        self.assertIn("filterNot { ProfileRules.isProfileStorageName(it.name) }", method)

    def test_both_backends_share_operation_locks(self):
        for path in ("manager/handler/BackupRestoreHelper.kt", "manager/profiles/ProfileBackupBackend.kt"):
            source = (JAVA / path).read_text()
            self.assertEqual(source.count("ProfileOperationLocks.forPackage("), 2)
            self.assertEqual(source.count(".withLock {"), 2)

    def test_profile_probe_survives_release_shrinking(self):
        source = (ROOT / "proguard-rules.pro").read_text()
        self.assertIn("-keep class com.machiav3lli.backup.manager.profiles.ProfileProbe", source)
        self.assertIn("public static void main(java.lang.String[]);", source)

    def test_profiles_has_confirmation_and_owner_gate(self):
        source = (JAVA / "ui/pages/ProfileAppsPage.kt").read_text()
        self.assertIn("confirmation?.let { batch ->", source)
        self.assertIn("viewModel.run(batch)", source)
        self.assertIn("item.target.user.serial", source)
        self.assertIn("item.target.uid", source)
        self.assertIn("There is no automatic rollback", (ROOT / "src/main/res/values/strings.xml").read_text())
        discovery = (JAVA / "manager/profiles/ProfileDiscovery.kt").read_text()
        self.assertIn("AndroidProfile.fromUid(Process.myUid()) == 0", discovery)

    def test_profile_scope_is_shared_by_existing_app_pages_not_a_tab(self):
        main = (JAVA / "ui/pages/MainPage.kt").read_text()
        self.assertIn("AppProfileSelector(profileApps)", main)
        self.assertIn("profileApps.setSearchQuery(newQuery)", main)
        self.assertNotIn("NavItem.Profiles", main)
        self.assertIn("pagerState.currentPage.coerceIn(0, pages.lastIndex)", main)
        self.assertNotIn("data object Profiles", (JAVA / "ui/navigation/Item.kt").read_text())
        for page in ("HomePage", "BatchPage"):
            source = (JAVA / f"ui/pages/{page}.kt").read_text()
            self.assertIn("if (profileState.usesSnapshots)", source)
            self.assertIn("ProfileAppsPage(profileApps", source)
        self.assertFalse((JAVA / "ui/pages/ProfilesPage.kt").exists())

    def test_profile_ui_and_queue_never_route_through_legacy_package_workers(self):
        for path in ("ui/pages/ProfileAppsPage.kt", "viewmodels/ProfileAppsVM.kt", "manager/profiles/ProfileBatch.kt"):
            source = (JAVA / path).read_text()
            for forbidden in ("startBatchAction", "AppActionWork", "Package(context", "Package(NeoApp"):
                self.assertNotIn(forbidden, source)
        source = (JAVA / "ui/pages/ProfileAppsPage.kt").read_text()
        self.assertIn("items(apps, key = { it.key })", source)
        self.assertIn("selected.intersect(apps.map { it.key }.toSet())", source)
        source = (JAVA / "manager/profiles/ProfileBackupBackend.kt").read_text()
        self.assertIn("entry.snapshot == selected", source)
        self.assertIn("it.snapshot.id == selected.id", source)


if __name__ == "__main__":
    unittest.main(verbosity=2)
