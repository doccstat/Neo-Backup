# Profile/process-control regressions

Run pure JVM tests with Java 21, Android SDK platform 37.1 and the pinned
Gradle wrapper (9.8.2):

```sh
./gradlew testDebugUnitTest
```

`AndroidProfileTest` covers user-ID decoding and exclusion of system/foreign
UIDs. `ProcessIdsTest` covers separate resume arguments and rejects malformed
or process-group IDs. `ProfileTargetTest` exercises actual profile/installation,
path and archive-member policy. `ProfileSnapshotTest` checks manifest round-trips
and invalid JSON/encoding/identity, and `ProfileTarTest` runs the actual tar
validator/normalizer with corrupt, duplicate, traversal, link, set-ID and
file/directory-conflict fixtures. `ProfileBatchTest` covers same-package copies
in users 0/900/901, serial 10 versus ID 900, missing/hidden selections, locked/
recreated installations, exact compatible snapshot pinning, all-member identity
preflight, sequential progress and stopping without retries on failure/cancel.
The per-app request tests reject another app, the owner target, APK/invalid
masks and empty selections, and keep each clone's data choices independent.
All 31 nonempty data-type combinations are checked; every single-type snapshot
round-trips without forcing CE data. `ProfileCopiesTest` covers the targeted
catalog's package/user/serial validation and all 32 legacy data-flag combinations.
Portable-restore tests allow every 0/900/901 source/destination combination and
reinstallation, while rejecting wrong apps/signers, older versions, locked
destinations and a destination changed after confirmation. These JVM tests do
not execute root commands.

Run the real pause script against synthetic process and open-file tables with
Python 3 and Bash:

```sh
python3 tests/test_pause_script.py -v
```

This suite never signals a real process or invokes Android package commands.
All `ps`, `ls`, `kill`, `pm`, and `am` calls are mocked. Temporary fixtures live
under `~/.cache/neo-backup`, or under `TMPDIR` when set. The tests include owner,
work and high-numbered clone profiles, cross-profile fd holders, protected
providers, system UIDs in secondary profiles, invalid/multiple resume PIDs,
and PIDs that disappeared or now belong to another profile. To demonstrate
regressions against an earlier script, set `PAUSE_SCRIPT` to its path.

`PackageSizesTest` uses the real catalog flow with fake size reads to check
metadata-first delivery, immutable pending/failed results, foreground pause/resume,
cancellation after both suspended and truly blocking calls, skipped special and
uninstalled rows, backup notifications during a blocked query, installed/enabled
changes before sizes arrive, and unknown-last sorting in both directions. These
JVM tests need neither root nor Android services; they are not a device benchmark.

The Android tests in `src/androidTest/kotlin/tests/AndroidProfileTest.kt` are
read-only profile/metadata checks. `PackageRefreshTest` checks that refreshes
called from Main read metadata on IO without querying storage sizes, retain the
newest uninstalled-app metadata, skip unknown/special app rows, and share one
catalog flow across screens. It also checks pending/unavailable totals and actual
size values for the test app itself. It uses a recording DAO, not the real database.
Compile both with `./gradlew compileDebugAndroidTestKotlin`; run only these
classes on an explicitly selected test device/profile. The other upstream
instrumentation tests are not covered by this read-only guarantee.

Host-only guards for that performance wiring run with:

```sh
python3 tests/test_package_refresh_rules.py -v
```

These source checks are not device timings or a substitute for running the
Android tests and checking UI responsiveness with a large installed-app list.

The profile backend is intentionally separate from the legacy package-name-only
Room catalog. It discovers users and package metadata through a root-only,
read-only Binder probe, keys snapshots by both user ID and serial number, and
writes them below `neo-profile-backups-v1/user-<id>-serial-<serial>/`. It
rechecks the user, UID, install time, version, signer, APK/data paths and unlock
state before stopping or touching data. Snapshot manifests commit last and
archives are checksummed, validated, and normalized into private staging before
restore. Source identity and the independently confirmed destination are
separate; source users need not still exist. Restore is data-only into a live,
compatible installation. It does not install APKs, grant runtime permissions,
write foreign targets into the legacy catalog, or silently choose a destination. See [usage and limitations](../PROFILE_BACKUPS.md).

Run supplemental source-wiring checks with Python 3:

```sh
python3 tests/test_profile_rules.py -v
```

The Python checks inspect integration wiring (vault exclusion, shared locks,
release keep rule, the existing Backup dialog, removal of the global selector,
selected-type dispatch, independent history loading, portable restore staging,
source/destination separation, disabled invalid restore actions and owner-only
legacy workers); these eight checks
are not a duplicate
implementation of the Kotlin policy and do not execute Android code.

The separate [release-signing helper](../SIGNING.md) has seven offline tests in
`test_release_signing.py` for credential/pin validation, sealed in-memory key
handoff, old/new build-tools verification formats, failure cleanup and refusing
to overwrite an existing APK. They use a disposable in-memory fixture key and
mock Java; actual release signing still needs `apksigner verify`.

These checks do **not** prove end-to-end backup/restore isolation. Before using
the other-profile backup options, test with disposable app data and independent
backup folders. Verify owner-only, clone-only, mixed selections, DE/media-only
snapshots, owner → clone / clone → owner / clone → clone restores, existing
legacy backups, removed-source history, and untouched unselected roots/users.
APK code can be shared across
profiles even when private data is
separate; APK installation remains outside this backend.
