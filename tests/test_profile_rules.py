#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-or-later
"""Guard the Android/UI wiring. ProfileRoundTripTest exercises files and the normal scanner."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "src/main/java/com/machiav3lli/backup"


def source(path):
    return (JAVA / path).read_text()


class ProfileWiringTest(unittest.TestCase):
    def test_one_writer_for_all_selected_copies(self):
        task = source("manager/tasks/BackupActionTask.kt")
        self.assertIn("for ((source, selectedMode) in sources)", task)
        self.assertIn("app, selectedMode, source)", task)
        self.assertIn("check(saved.succeeded)", task)
        helper = source("manager/handler/BackupRestoreHelper.kt")
        self.assertIn("packageItem.forProfile(ProfileDiscovery(context).current(it))", helper)
        self.assertIn("action.run(app, reBackupMode)", helper)
        profiles = JAVA / "manager/profiles"
        self.assertFalse((profiles / "ProfileBackupBackend.kt").exists())
        self.assertNotIn("ensureDirectory(", (profiles / "LegacyProfileVault.kt").read_text())
        self.assertIn("LegacyProfileVault.withBackup", source("viewmodels/AppVM.kt"))

    def test_restores_the_exact_generation_not_latest_or_source_user(self):
        page = source("ui/pages/AppPage.kt").split("DialogMode.RESTORE        ->")[1].split("DialogMode.BLOCKLIST")[0]
        self.assertIn("obj as Backup, password, target", page)
        self.assertNotIn("startBatchAction", page)
        helper = source("manager/handler/BackupRestoreHelper.kt").split("suspend fun restore(")[1].split("fun copySelfApk")[0]
        self.assertIn("appInfo.forProfile(live)", helper)
        self.assertIn("action.run(app, backup, mode, password)", helper)
        self.assertNotIn("backup.profileId", helper)
        restore = source("manager/actions/RestoreAppAction.kt")
        self.assertIn("singleOrNull { it.sameGeneration(backup) }", restore)
        self.assertIn("ProfileTar.normalize(input, output", restore)
        self.assertLess(restore.index("ProfileTar.normalize"), restore.index("restoreDataModes(app, plain"))

    def test_normal_backup_identity_and_index(self):
        package = source("data/entity/Package.kt")
        self.assertEqual(package.count("it.sameGeneration(backup)"), 2)
        self.assertIn("groupBy { it.profileId }", package)
        self.assertIn("backupRoot.findFile(name) == null", source("manager/handler/BackupBuilder.kt"))
        scan = source("manager/handler/BackendController.kt")
        self.assertIn("filterNot { ProfileRules.isProfileStorageName(it.name) }", scan)
        self.assertIn("ConcurrentHashMap.newKeySet()", scan)

    def test_targeted_discovery_and_selection(self):
        probe = source("manager/profiles/ProfileProbe.java")
        single = probe.split("private static JSONObject copies(")[1].split("public static void main")[0]
        self.assertIn('packageCall(pm, "getPackageInfo", id, pkg)', single)
        self.assertNotIn("getInstalledPackages", single)
        self.assertIn('getField("credentialProtectedDataDir")', probe)
        self.assertIn("-keep class com.machiav3lli.backup.manager.profiles.ProfileProbe", (ROOT / "proguard-rules.pro").read_text())
        dialog = source("ui/dialogs/BackupDialogUI.kt")
        self.assertIn("put(target to mode", dialog)
        self.assertIn("firstOrNull { it.profileId == currentProfile }", dialog)
        self.assertIn("R.string.profile_user, item.profileId", source("ui/compose/component/BackupItem.kt"))
        self.assertIn("it.first == null && it.second in selectedMode", dialog)
        self.assertIn("ProfileRules.isPackage(query)", source("ui/pages/HomePage.kt"))

    def test_pause_uses_selected_uid_and_real_script_command(self):
        action = source("manager/actions/BaseAppAction.kt")
        self.assertIn("target?.uid ?: context.packageManager", action)
        self.assertIn("target?.user?.id ?: currentProfile", action)
        self.assertIn('"${wh.name.lowercase()}-$type"', action)
        self.assertIn("pauseOptions(command)", action)


if __name__ == "__main__":
    unittest.main()
