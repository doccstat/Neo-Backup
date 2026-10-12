# Experimental profile snapshots

Run **one Neo instance in owner user 0**. Open an app and tap **Backup**:
the existing options also offer that app's data in other profiles. There is
no profile selector, separate tab or parallel app list. Neo does not need to
be installed in work/App Clone users.

**Use disposable app data first. End-to-end restore isolation has not yet been
validated on a device.** Profile discovery has been checked on Android 16 with
Motorola users 0, 900 and 901; OEM compatibility is not otherwise established.

## Usage

1. Configure a trusted backup folder and, if wanted, Neo's encryption settings.
   Use a separate test folder while evaluating this feature.
2. Open an app in the normal app list and tap **Backup**. The original APK,
   data, device-protected data, external data, OBB and media options stay as-is.
3. For each installed, unlocked copy, the same dialog adds **five unchecked
   data options**, labelled with its profile name and user ID. Check only the
   types you want for each copy. For example, select only device-protected data
   for user 900 and only media for user 901. APK is shared and appears only once.
   Uncheck the original options to back up only the other-profile copies.
4. Press **OK** once. Selected copies run sequentially, then the original
   options if selected. Keep Neo open until the operation finishes. Selected
   other-profile apps remain stopped; open them manually afterwards.
5. Profile snapshots appear in **that app's existing backup history**, labelled
   by user, date and saved data types. Choose **Restore** on the desired entry
   and confirm the exact snapshot and user. Only its saved data types are
   replaced, in the same user/installation. Old all-data profile snapshots,
   including owner snapshots, remain readable here; no backup files are migrated.

Locked/unavailable users are reported, not silently redirected to owner. The
original app list, filters, blocklists, bulk actions and schedules are unchanged;
these extra checkboxes apply to a **manual backup of one app**. A job including
other profiles uses the foreground manual task even if single-job WorkManager
is enabled. No separate catalog browsing or bulk-profile workflow is needed.

All selected profile identities are rechecked before the first copy runs, then
again by each operation. An error/cancellation stops remaining copies and the
owner backup, without retries or rollback of completed snapshots.

Only checked data types are archived; CE data is **not mandatory**. Top-level
`lib`, `cache` and `code_cache` are excluded. Missing non-CE roots are omitted;
if none of the selected roots exist, backup fails before stopping the app.
Restore refuses missing destinations instead of creating or guessing them.
Partial snapshots without CE require this build or a newer compatible reader.

## Isolation and format

Snapshots live under:

```text
<backup folder>/neo-profile-backups-v1/user-<id>-serial-<serial>/<package>/<uuid>/
```

- Foreign-user packages never enter the legacy package-name-only database or
  workers. Legacy scan/cleanup skips the reserved subtree. Scheduling, automatic
  retention and legacy snapshot imports are **not provided** for profile
  snapshots. The original delete-all/revision-limit controls still apply only
  to legacy backups; they do not delete profile snapshots. Existing scheduled
  jobs still target the hosting profile.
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
- For each app, restore verifies and stages **all** archives in Neo's private
  cache before stopping that target or deleting its data. A single tar parser
  validates entries and writes fresh, normalized tar headers for extraction. Links, special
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
