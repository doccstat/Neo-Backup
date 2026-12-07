# Backup regressions

```sh
python3 -m unittest discover -s tests -v
./gradlew testDebugUnitTest compileDebugAndroidTestKotlin assembleRelease
```

The host suite runs the actual pause script against synthetic process tables,
checks Android/UI wiring and exercises the signing helper with disposable keys.
JVM tests cover profile identity, independent sources/destinations, archive
paths and links, old manifest decoding, same-time history identity, foreground
size-scan cancellation and sorting. `PackageRefreshTest` and `AndroidProfileTest`
in `src/androidTest/kotlin/tests` check Android metadata and permissions.

## Rooted-device round trip

`tests.ProfileRoundTripTest` uses the production discovery, backup, scanner and
restore code. It is skipped unless explicitly given three user IDs. It replaces
**only the data of `org.neobackup.profilefixture`**, not an arbitrary package.
Build the included fixture and provision it in three unlocked users, including
0. Replace the IDs below with your test users. Grant the Neo debug build its
normal root access. With Neo debug and its instrumentation APK installed:

```sh
./gradlew -p tests/profile-fixture assembleDebug
fixture=org.neobackup.profilefixture
adb -s "$SERIAL" install -r --user 0 tests/profile-fixture/build/outputs/apk/debug/profile-fixture-debug.apk
for user in 10 901; do adb -s "$SERIAL" shell cmd package install-existing --user "$user" "$fixture"; done
for user in 0 10 901; do adb -s "$SERIAL" shell am start -W --user "$user" -n "$fixture/.Prepare"; done
adb -s "$SERIAL" shell am instrument -w \
  -e class tests.ProfileRoundTripTest -e profileFixtureUsers 0,10,901 \
  com.machiav3lli.backup.tests/androidx.test.runner.AndroidJUnitRunner
```

The test writes different marker bytes to each of the 15 directories, saves
three ordinary generations to a private test folder, discards the in-memory
history, reloads the `.properties` files and restores all nine source/destination
pairs. It checks every marker after each restore, including the users not
selected, and checks CE/DE ownership against the destination UID. Use the actual
IDs on your device. General usage is in [Profile backups](../PROFILE_BACKUPS.md).
