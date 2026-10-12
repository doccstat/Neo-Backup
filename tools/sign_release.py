#!/usr/bin/env python3
"""Sign an already aligned release APK on Linux without a keystore file on disk."""

import argparse
import base64
import fcntl
import hashlib
import os
from pathlib import Path
import re
import resource
import subprocess
import tempfile

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.serialization import pkcs12

SIGNING_NAMES = (
    "ANDROID_KEYSTORE_BASE64",
    "ANDROID_KEYSTORE_PASSWORD",
    "ANDROID_KEY_ALIAS",
    "ANDROID_KEY_PASSWORD",
    "ANDROID_SIGNING_CERT_SHA256",
)


class SigningError(Exception):
    """Messages must never contain secret values or raw tool output."""


def validate_material(env):
    if any(not env.get(name) for name in SIGNING_NAMES):
        raise SigningError("All five ANDROID_* signing values are required")
    pin = env["ANDROID_SIGNING_CERT_SHA256"].lower()
    if not re.fullmatch(r"[0-9a-f]{64}", pin):
        raise SigningError("Certificate pin must be 64 hexadecimal characters")
    # This helper deliberately supports the single-password PKCS12 convention.
    if env["ANDROID_KEYSTORE_PASSWORD"] != env["ANDROID_KEY_PASSWORD"]:
        raise SigningError("PKCS12 store and key passwords must match")
    try:
        data = base64.b64decode(env["ANDROID_KEYSTORE_BASE64"], validate=True)
        store = pkcs12.load_pkcs12(data, env["ANDROID_KEYSTORE_PASSWORD"].encode())
        if not store.key or not store.cert:
            raise ValueError()
        if store.cert.friendly_name != env["ANDROID_KEY_ALIAS"].encode():
            raise ValueError()
        cert = store.cert.certificate
        if cert.fingerprint(hashes.SHA256()).hex() != pin:
            raise ValueError()
        encoding = serialization.Encoding.DER
        form = serialization.PublicFormat.SubjectPublicKeyInfo
        if store.key.public_key().public_bytes(encoding, form) != cert.public_key().public_bytes(encoding, form):
            raise ValueError()
    except Exception:
        raise SigningError("PKCS12/password/alias/key/certificate validation failed") from None
    return data, pin


def sign_release(source, output, java, apksigner, env):
    data, pin = validate_material(env)
    if not hasattr(os, "memfd_create"):
        raise SigningError("Linux memfd support is required; no disk fallback")
    if not source.is_file() or not apksigner.is_file():
        raise SigningError("Input APK and apksigner JAR must exist")
    if output.exists() or output.is_symlink():
        raise SigningError("Refusing to overwrite an existing output")

    child_env = {k: v for k, v in env.items() if k not in SIGNING_NAMES}
    for name in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS"):
        child_env.pop(name, None)
    child_env["ANDROID_KEYSTORE_PASSWORD"] = env["ANDROID_KEYSTORE_PASSWORD"]
    child_env["ANDROID_KEY_PASSWORD"] = env["ANDROID_KEY_PASSWORD"]
    command = [str(java), "-XX:-CreateCoredumpOnCrash", "-XX:-HeapDumpOnOutOfMemoryError",
               "-XX:ErrorFile=/dev/null", "-jar", str(apksigner)]

    fd = os.memfd_create("neo-release-keystore", os.MFD_CLOEXEC | os.MFD_ALLOW_SEALING)
    temporary = None
    try:
        os.fchmod(fd, 0o600)
        with os.fdopen(os.dup(fd), "wb") as stream:
            stream.write(data)
        os.lseek(fd, 0, os.SEEK_SET)
        fcntl.fcntl(fd, fcntl.F_ADD_SEALS, fcntl.F_SEAL_WRITE | fcntl.F_SEAL_GROW |
                    fcntl.F_SEAL_SHRINK | fcntl.F_SEAL_SEAL)
        with tempfile.NamedTemporaryFile(prefix=".neo-sign-", suffix=".apk", dir=output.parent,
                                         delete=False) as stream:
            temporary = Path(stream.name)
        result = subprocess.run(command + [
            "sign", "--ks", f"/proc/self/fd/{fd}", "--ks-type", "PKCS12",
            "--ks-key-alias", env["ANDROID_KEY_ALIAS"],
            "--ks-pass", "env:ANDROID_KEYSTORE_PASSWORD",
            "--key-pass", "env:ANDROID_KEY_PASSWORD",
            "--v1-signing-enabled", "false", "--v2-signing-enabled", "true",
            "--v3-signing-enabled", "true", "--v4-signing-enabled", "false",
            "--out", str(temporary), str(source),
        ], env=child_env, pass_fds=(fd,), capture_output=True, timeout=120)
        if result.returncode:
            raise SigningError("apksigner signing failed; tool output withheld")
        # Verification needs no passwords or inherited keystore descriptor.
        child_env.pop("ANDROID_KEYSTORE_PASSWORD")
        child_env.pop("ANDROID_KEY_PASSWORD")
        result = subprocess.run(command + ["verify", "--verbose", "--print-certs", str(temporary)],
                                env=child_env, capture_output=True, timeout=120)
        text = result.stdout.decode("utf-8", errors="replace")
        pins = re.findall(
            r"^(?:Signer #\d+|V\d+\.\d+ Signer:) certificate SHA-256 digest: ([0-9a-fA-F]{64})$",
            text, re.M)
        counts = re.findall(r"^Number of signers: (\d+)$", text, re.M)
        if result.returncode or counts != ["1"] or [p.lower() for p in pins] != [pin]:
            raise SigningError("APK signature/certificate pin verification failed")
        # Atomic publication without overwriting a file created concurrently.
        with temporary.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        os.link(temporary, output)
        return digest
    finally:
        os.close(fd)
        if temporary is not None:
            temporary.unlink(missing_ok=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True, help="Already aligned, unsigned release APK")
    parser.add_argument("--output", type=Path, required=True, help="New APK path in an existing directory")
    parser.add_argument("--java", default="java", help="Java executable")
    parser.add_argument("--apksigner-jar", type=Path, required=True, help="Android SDK build-tools apksigner.jar")
    args = parser.parse_args()
    resource.setrlimit(resource.RLIMIT_CORE, (0, 0))
    os.umask(0o077)
    try:
        digest = sign_release(args.input, args.output, args.java, args.apksigner_jar, dict(os.environ))
    except (SigningError, OSError, subprocess.SubprocessError) as error:
        message = str(error) if isinstance(error, SigningError) else "Signing failed; details withheld"
        parser.exit(1, message + "\n")
    print("Signed APK verified against the pinned certificate; APK SHA-256: " + digest)


if __name__ == "__main__":
    main()
