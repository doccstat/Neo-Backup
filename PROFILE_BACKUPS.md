# Experimental profile backups and portable data restore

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
5. Each selected source profile creates **its own backup**, not merged data.
   Profile snapshots appear in **that app's existing backup history**, labelled
   by source user, date and saved types, even after that source user is removed
   or the app is reinstalled. No backup files are migrated.
6. Choose **Restore** on an owner backup or profile snapshot. Select a
   **destination profile** and the data types to replace, then confirm the
   source backup and destination user/serial/UID. A profile snapshot requires
   an explicit destination; it does not silently fall back to owner. Users 0,
   900 and 901 can exchange data backups of the same compatible app. Install
   and open the app in the destination first, and unlock that profile.
   The destination must have the same signing identity and an equal or newer
   app version. Its UID, installation time and paths need not match the source.
7. Existing owner/legacy backups also offer other-profile data destinations.
   Legacy metadata lacks signing certificates and archive hashes, so the
   confirmation warns to use a trusted backup. Compression/encryption must
   match the recorded format; encrypted legacy backups require the appropriate
   encryption mode/password in preferences. No plaintext fallback is attempted.
   Unsupported tar entries (including links or protected cache roots) fail
   before stopping or replacing destination data.

Locked/unavailable users are reported, not silently redirected to owner. The
original app list, filters, blocklists, bulk actions and schedules are unchanged;
these extra checkboxes apply to a **manual backup of one app**. A job including
other profiles uses the foreground manual task even if single-job WorkManager
is enabled. No separate catalog browsing or bulk-profile workflow is needed.

Profile choices use one package-specific root probe across users, not repeated
full-app scans. History loads separately and cannot hold up the choices. Manual
restore always uses the exact selected backup, not a worker's latest-backup
lookup; keep Neo open, including for an owner restore.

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
  retention and conversion of legacy backups into profile snapshots are **not
  provided**. The original delete-all/revision-limit controls still apply only
  to legacy backups; they do not delete profile snapshots. Existing scheduled
  jobs still target the hosting profile.
- A root-only `app_process` probe reads Android's user and package services.
  It does not alter hidden-API policy, root grants, permissions or package state.
  Unknown APIs, mismatched metadata and locked/unavailable users fail closed.
- Operations recheck the **confirmed destination's** user ID/serial, UID,
  install time, version, signers, APK paths and data roots. A destination that
  changes after selection is refused; recreating a source user does not block
  a backup. Private-data ownership must match the destination UID.
  Existing OEM external/media ownership and labels are retained, not replaced
  with owner-profile defaults; known cross-user inode aliases are refused.
- The JSON manifest is written last. Every archive has a length and SHA-256.
  Compression/encryption settings are recorded per archive; password-encrypted
  archives have independent IVs. The manifest itself is not encrypted, and
  checksums are corruption checks, not proof of a trusted archive origin.
- For each app, restore verifies and stages **all selected** archives in Neo's private
  cache before stopping that target or deleting its data. A single tar parser
  validates entries and writes fresh, normalized tar headers for extraction. Links, special
  files, path traversal, duplicate names, conflicting file/directory paths and
  set-ID modes are rejected. Sufficient private cache space is required.
- Profile and legacy backup/restore operations share an in-process per-package
  lock. This does not coordinate another Neo installation, another root tool,
  or package changes performed outside Neo. Do not run competing operations.

## Deliberate limitations

No automatic APK installation into other profiles, runtime permission grants,
system/shared-UID targets, app-data downgrades, secondary/removable external
volumes, or legacy-backup conversion. APK restore remains on the current-profile
path: choosing another destination switches to data only. Android APK versions
are shared between users, so replacing APK code can affect every profile.
Snapshots from different devices can be read from the same trusted folder, but
app/device-specific data compatibility is not guaranteed. The existing owner
app list still opens the app's history: if an app has only profile snapshots
and no owner catalog entry, install it in owner first to reach those snapshots.

Restore replaces the selected data in place. It is **not transactional** across
CE/DE/media roots: interruption, storage errors or ownership/label failures can
leave partial data, with no automatic rollback. Keep Neo open and do not launch
the target or change its profile during an operation. Keystore-bound data may
not remain usable even when file restoration succeeds.

Before relying on real data, test distinct disposable owner/clone sentinels,
restart/relist snapshots, owner → clone, clone → owner and clone → clone restores,
reinstalled targets, removed-source history, stale/locked/recreated-destination
refusal, corrupt archives, and unchanged sentinels in untouched roots/users. Test Neo's
own root grant, storage access, compression/encryption and interruption behavior
separately; an ADB root shell is not proof that the app has root.

Developer regression commands are in [tests/README.md](tests/README.md).
