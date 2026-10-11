# Profile/process-control regressions

Run pure JVM tests with Java 21 and the configured Android SDK:

```sh
./gradlew testDebugUnitTest
```

`AndroidProfileTest` covers user-ID decoding and exclusion of system/foreign
UIDs. `ProcessIdsTest` covers separate resume arguments and rejects malformed
or process-group IDs.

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

The Android tests in `src/androidTest/kotlin/tests/AndroidProfileTest.kt` are
read-only profile/metadata checks. Compile them with
`./gradlew compileDebugAndroidTestKotlin`; run only that class on an explicitly
selected test device/profile. The other upstream instrumentation tests are
not covered by this read-only guarantee.

These checks do **not** prove end-to-end backup/restore isolation. Before using
an experimental cloned instance, test with disposable app data and independent
backup folders. APK code can be shared across profiles even when private data
is separate; a profile-targeted APK install can change the other copy's version.
