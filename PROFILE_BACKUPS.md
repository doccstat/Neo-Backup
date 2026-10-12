# Experimental profile snapshots

Run **one Neo instance in owner user 0**. The profile selector on **Home,
Backup and Restore** shows other users in those existing app pages; there is
no separate Profiles tab. Neo does not need to be installed in work/App Clone
users. Profile operations are data-only and use an isolated snapshot catalog.

**Use disposable app data first. End-to-end restore isolation has not yet been
validated on a device.** Profile discovery has been checked on Android 16 with
Motorola users 0, 900 and 901; OEM compatibility is not otherwise established.

## Usage

1. Configure a trusted backup folder and, if wanted, Neo's encryption settings.
   Use a separate test folder while evaluating this feature.
2. Use the profile selector below the app-page toolbar. **Current profile ·
   existing backups** keeps the original owner catalog, APK/data controls,
   filters, blocklists and schedules. Choose another user by **ID**, or **All
   profiles · data snapshots** to list unlocked users together, including owner.
   The selection is shared by Home, Backup and Restore. User serials are shown
   on rows and confirmations; serials and IDs are not interchangeable.
3. Search by app label, package name, user name or ID. Select rows with the
   checkboxes/long press, or **Select all visible**, then **Back up data**.
   Copies of the same package in different users remain separate selections.
4. On **Restore**, only apps with compatible data snapshots appear. Select apps
   and use **Restore latest data**, or open **Details** to pick a specific
   snapshot. The confirmation pins each exact snapshot and lists package,
   user, serial and UID; check these before **Replace data**. The original
   installation, version, signers and user identity must still match.
5. Keep Neo open until the completed count reaches the batch size. Apps remain
   stopped; open them manually afterwards.

The old Profiles-tab snapshots, including owner snapshots, remain available in
**All profiles**. Existing owner backups are not converted or mixed into that
catalog; return to **Current profile** to use them. Search/select-all applies
only to visible rows. Profile changes and refresh clear selections. Locked or
unavailable users are reported and omitted, never redirected to owner.

Batches run sequentially and revalidate every selected installation before
starting any member. Each operation repeats its own full preflight. The first
error stops the remaining queue, without automatic retries: completed apps are
not rolled back, and a failing restore can leave partial data. The confirmation
lists all targets; a batch is not a transaction across apps or users.

Both operations force-stop only the explicitly selected user's package and
leave it stopped. Backups include existing CE, DE and primary external,
OBB and media directories; top-level `lib`, `cache` and `code_cache` are
excluded. Snapshot mode uses its own fixed data scope, not the legacy batch data
checkboxes. Missing non-CE directories are omitted at backup. A missing restore
directory is an error, not permission to create or guess a destination.

## Isolation and format

Snapshots live under:

```text
<backup folder>/neo-profile-backups-v1/user-<id>-serial-<serial>/<package>/<uuid>/
```

- Profile app lists never insert foreign-user packages into the legacy
  package-name-only database or workers. Legacy scan/cleanup skips the reserved
  subtree. Manual single/bulk data operations are supported; scheduling,
  automatic retention and legacy snapshot imports are **not provided** for
  profile snapshots. Existing scheduled jobs still target the hosting profile.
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
