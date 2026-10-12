# Release signing

`assembleRelease` produces the minified **unsigned** APK for
`com.machiav3lli.backup`. Signing is a separate step; the build machine does not
need the release key. Do not use the debug key or generate a new release key for
each build. Preserve the signing identity for future updates.

## Linux signing helper

Requires Python 3.11+, `cryptography` 41+, Java 21 and the Android SDK
`build-tools/<version>/lib/apksigner.jar`. Install any local tooling in a
disposable development directory, but retain original release credentials in
protected durable storage or a secrets manager, never in source/build trees.

Inject exactly these values into the signing process environment through your
trusted secrets manager; do not echo them, put passwords in command arguments,
or use shell tracing:

- `ANDROID_KEYSTORE_BASE64`: base64-encoded PKCS12 containing the release key.
- `ANDROID_KEYSTORE_PASSWORD`: PKCS12 password.
- `ANDROID_KEY_ALIAS`: private-key certificate's friendly name.
- `ANDROID_KEY_PASSWORD`: the same password (this helper supports single-password PKCS12).
- `ANDROID_SIGNING_CERT_SHA256`: 64 hexadecimal characters, SHA-256 of the
  signing **certificate**, not the APK or keystore.

From the project root, after building and transferring the already aligned APK:

```sh
python3 tools/sign_release.py \
  --input /path/to/Neo_Backup_8.3.18_release.apk \
  --output /path/to/new-signed-release.apk \
  --java /path/to/jdk/bin/java \
  --apksigner-jar /path/to/sdk/build-tools/37.0.0/lib/apksigner.jar
```

The output directory must already exist. The helper validates the password,
alias, private-key/certificate match and certificate pin before signing. The
PKCS12 is passed to Java through a sealed anonymous Linux `memfd`, not a named
keystore file. There is no disk fallback. Passwords are passed through environment
variables; base64 is not forwarded to Java. Core/heap dumps are disabled for the
signing invocation and raw tool output is withheld on failure. This still
requires a trusted host: same-account/root access and host memory/swap policy
remain part of the secret boundary.

APK v2/v3 signatures and the exact single certificate pin are verified before
publishing the output. Existing files are never overwritten; temporary APKs are
removed on normal success/failure. No key is sent to the build machine, no new
key is generated, and no APK is installed by this helper.

A different signer cannot normally update an existing installation. Do not
uninstall, clear data or change device signature policy as an automatic fallback.
Signing/build tests also do not establish that backup/restore works safely;
[Profiles remains experimental](PROFILE_BACKUPS.md).

Offline helper tests use an in-memory disposable key and mock the Java signer:

```sh
mkdir -p "$HOME/.cache/neo-backup/tests"
TMPDIR="$HOME/.cache/neo-backup/tests" PYTHONDONTWRITEBYTECODE=1 \
  python3 -m unittest discover -s tests -p test_release_signing.py -v
```
