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
        source = (JAVA / "ui/pages/ProfilesPage.kt").read_text()
        self.assertIn("AlertDialog(", source)
        self.assertIn("confirmRestore = entry", source)
        self.assertIn("There is no automatic rollback", source)
        discovery = (JAVA / "manager/profiles/ProfileDiscovery.kt").read_text()
        self.assertIn("AndroidProfile.fromUid(Process.myUid()) == 0", discovery)


if __name__ == "__main__":
    unittest.main(verbosity=2)
