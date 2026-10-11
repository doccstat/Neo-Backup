# Experimental profile snapshots

Run **one Neo instance in owner user 0**, then open **Profiles**. Neo does not
need to be installed in work/App Clone users. This is a manual, data-only
backend, separate from the legacy Home/Backup/Restore catalog.

**Use disposable app data first. End-to-end restore isolation has not yet been
validated on a device.** Profile discovery has been checked on Android 16 with
Motorola users 0, 900 and 901; OEM compatibility is not otherwise established.

## Usage

1. Configure a trusted backup folder and, if wanted, Neo's encryption settings.
   Use a separate test folder while evaluating this feature.
2. Open **Profiles**, refresh, and select the Android user by its **ID**. Users
   must be running and unlocked. The screen also shows the serial number;
   serials and IDs are not interchangeable.
3. Select an installed third-party app, then **Back up data**. Check the user,
   serial and UID in the confirmation before continuing.
4. To restore, select a snapshot in that same user's catalog and confirm
   **Replace data**. The original package installation, version, signers and
   user identity must still match. Open the app manually afterwards.

Both operations force-stop only the explicitly selected user's package and
leave it stopped. Backups include existing CE, DE and primary external,
OBB and media directories; top-level `lib`, `cache` and `code_cache` are
excluded. This screen uses its own fixed data scope, not the legacy batch data
checkboxes. Missing non-CE directories are omitted at backup. A missing restore
directory is an error, not permission to create or guess a destination.

## Isolation and format

Snapshots live under:

```text
<backup folder>/neo-profile-backups-v1/user-<id>-serial-<serial>/<package>/<uuid>/
```

- Profiles never inserts foreign-user packages into the legacy package-name-only
  database. Legacy scan/cleanup skips the reserved subtree. Schedules, automatic
  retention, batch operations and legacy snapshot imports are **not provided**
  for Profiles; existing scheduled jobs continue to target the hosting profile.
- A root-only `app_process` probe reads Android's user and package services.
  It does not alter hidden-API policy, root grants, permissions or package state.
  Unknown APIs, mismatched metadata and locked/unavailable users fail closed.
- Operations recheck user ID/serial, UID, install time, version, signers, APK
  paths and data roots. Private-data ownership must match the target UID.
  Existing OEM external/media ownership and labels are retained, not replaced
  with owner-profile defaults; known cross-user inode aliases are refused.
- The JSON manifest is written last. Every archive has a length and SHA-256.
  Compression/encryption settings are recorded per archive; password-encrypted
  archives have independent IVs. The manifest itself is not encrypted, and
  checksums are corruption checks, not proof of a trusted archive origin.
- Restore verifies and stages **all** archives in Neo's private cache before
  stopping the target or deleting data. A single tar parser validates entries
  and writes fresh, normalized tar headers for extraction. Links, special
  files, path traversal, duplicate names, conflicting file/directory paths and
  set-ID modes are rejected. Sufficient private cache space is required.
- Profile and legacy backup/restore operations share an in-process per-package
  lock. This does not coordinate another Neo installation, another root tool,
  or package changes performed outside Neo. Do not run competing operations.

## Deliberate limitations

No APK installation/restoration, runtime permission grants, system/shared-UID
packages, cross-user imports, reinstall recovery, secondary/removable external
volumes, or legacy-backup conversion. Android APK versions are shared between
users; the old APK-restore UI is **not made profile-safe** by this feature.

Restore replaces the selected data in place. It is **not transactional** across
CE/DE/media roots: interruption, storage errors or ownership/label failures can
leave partial data, with no automatic rollback. Keep Neo open and do not launch
the target or change its profile during an operation. Keystore-bound data may
not remain usable even when file restoration succeeds.

Before relying on real data, test distinct disposable owner/clone sentinels,
restart/relist snapshots, data-only restore, wrong/locked/recreated-user refusal,
corrupt archives, and unchanged sentinels in both untouched users. Test Neo's
own root grant, storage access, compression/encryption and interruption behavior
separately; an ADB root shell is not proof that the app has root.

Developer regression commands are in [tests/README.md](tests/README.md).
