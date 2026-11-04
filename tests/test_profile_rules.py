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

    def test_other_profiles_are_options_in_the_existing_backup_dialog(self):
        source = (JAVA / "ui/dialogs/BackupDialogUI.kt").read_text()
        self.assertIn("MultiSelectionDialogUI(", source)
        self.assertIn("ProfileData.entries.forEach", source)
        self.assertIn("entries[target to kind.mode]", source)
        self.assertIn("Pair<ProfileTarget?, Int>(null, it)", source)  # Defaults select owner only.
        self.assertIn("groupBy { requireNotNull(it.first) }", source)
        page = (JAVA / "ui/pages/AppPage.kt").read_text()
        self.assertIn("otherProfiles.isEmpty() && pref_useWorkManagerForSingleManualJob.value", page)
        self.assertIn("pkg, mActivity, NeoApp.shellHandler!!, mode, otherProfiles", page)
        discovery = (JAVA / "manager/profiles/ProfileDiscovery.kt").read_text()
        self.assertIn("AndroidProfile.fromUid(Process.myUid()) == 0", discovery)

    def test_no_profile_selector_or_parallel_app_list_remains(self):
        for page in ("HomePage", "BatchPage", "MainPage"):
            source = (JAVA / f"ui/pages/{page}.kt").read_text()
            for removed in ("ProfileAppsPage", "ProfileAppsVM", "AppProfileSelector", "NavItem.Profiles"):
                self.assertNotIn(removed, source)
        self.assertNotIn("data object Profiles", (JAVA / "ui/navigation/Item.kt").read_text())
        for path in ("ui/pages/ProfilesPage.kt", "ui/pages/ProfileAppsPage.kt", "viewmodels/ProfileAppsVM.kt"):
            self.assertFalse((JAVA / path).exists())

    def test_selected_data_reaches_isolated_backend_and_history_remains_restorable(self):
        task = (JAVA / "manager/tasks/BackupActionTask.kt").read_text()
        self.assertIn("ProfileBatch.backupApp(app.packageName, profiles)", task)
        self.assertIn("backend.backup(target, ProfileData.fromMode(profiles.getValue(target)))", task)
        self.assertIn("if (mode != MODE_UNSET) BackupRestoreHelper.backup", task)
        source = (JAVA / "manager/profiles/ProfileBackupBackend.kt").read_text()
        self.assertIn("targetDirectories(live, kinds, false)", source)
        self.assertNotIn("ProfileData.entries.toSet()", source)
        self.assertIn("entry.snapshot == selected", source)
        self.assertIn("it.snapshot.id == selected.id", source)
        page = (JAVA / "ui/pages/AppPage.kt").read_text()
        self.assertIn("items(profiles.snapshots", page)
        self.assertIn("snapshot = obj as? ProfileSnapshot", page)
        self.assertIn("viewModel.restoreProfile(requireNotNull(target), obj, ProfileData.fromMode(mode))", page)
        self.assertIn("There is no automatic rollback", (ROOT / "src/main/res/values/strings.xml").read_text())
        vm = (JAVA / "viewmodels/AppVM.kt").read_text()
        self.assertIn("it.restore(target, snapshot, kinds)", vm)
        for forbidden in ("AppActionWork", "Package(context", "Package(NeoApp"):
            self.assertNotIn(forbidden, task + vm)

    def test_discovery_is_one_targeted_probe_and_history_is_independent(self):
        discovery = (JAVA / "manager/profiles/ProfileDiscovery.kt").read_text()
        self.assertIn('probe("copies ${ProfileRules.quote(packageName)}")', discovery)
        vm = (JAVA / "viewmodels/AppVM.kt").read_text()
        self.assertIn(".copies(pn)", vm)
        self.assertIn(".snapshots(pn)", vm)
        self.assertNotIn("discovery.users()", vm)
        self.assertNotIn("compatibleSnapshots", vm)
        probe = (JAVA / "manager/profiles/ProfileProbe.java").read_text()
        copies = probe[probe.index("private static JSONObject copies"):probe.index("public static void main")]
        self.assertIn('packageCall(pm, "getPackageInfo", id, pkg)', copies)
        self.assertNotIn("getInstalledPackages", copies)
        self.assertIn("stillUnlocked(um, u)", copies)

    def test_portable_restore_pins_source_but_mutates_only_confirmed_destination(self):
        source = (JAVA / "manager/profiles/ProfileBackupBackend.kt").read_text()
        self.assertIn("snapshots(selected.target)", source)
        self.assertIn("ProfileRules.requireRestore(entry.snapshot.target, live)", source)
        self.assertIn("source.toSerialized() == selected.toSerialized()", source)
        self.assertIn("ProfileArchiveCodec.legacy(source)", source)
        restore = source[source.index("private suspend fun restoreData("):]
        self.assertLess(restore.index("prepare(live, staging)"), restore.index("root(ProfileRules.stopCommand(live))"))
        self.assertLess(restore.index("ensureActive()"), restore.index("root(ProfileRules.stopCommand(live))"))
        self.assertIn("discovery.current(target)", restore)
        self.assertIn("${dir.uid}:${dir.gid}", restore)
        self.assertNotIn("selected.target", restore)
        dialog = (JAVA / "ui/dialogs/RestoreDialogUI.kt").read_text()
        self.assertIn("confirmed = mode to destination", dialog)
        self.assertIn("mode = mode and MODE_APK.inv()", dialog)
        self.assertIn("profile_legacy_warning", dialog)
        self.assertIn("mutableStateOf(available)", dialog)
        self.assertIn("enabled = mode != 0", dialog)
        buttons = (JAVA / "ui/compose/component/DialogButton.kt").read_text()
        self.assertIn("enabled: Boolean = true", buttons)
        self.assertIn("enabled = enabled", buttons)
        page = (JAVA / "ui/pages/AppPage.kt").read_text()
        self.assertIn("viewModel.restoreLegacy(target, obj as Backup, ProfileData.fromMode(mode))", page)


if __name__ == "__main__":
    unittest.main(verbosity=2)
