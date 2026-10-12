"""Offline signing-helper tests. All key material is an in-memory test fixture."""

import base64
from datetime import datetime, timedelta, timezone
import importlib.util
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest import mock

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.hazmat.primitives.serialization import pkcs12
from cryptography.x509.oid import NameOID

spec = importlib.util.spec_from_file_location(
    "sign_release", Path(__file__).resolve().parents[1] / "tools/sign_release.py")
signing = importlib.util.module_from_spec(spec)
spec.loader.exec_module(signing)


class ReleaseSigningTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "Disposable test only")])
        now = datetime.now(timezone.utc)
        cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name)
                .public_key(key.public_key()).serial_number(x509.random_serial_number())
                .not_valid_before(now - timedelta(minutes=1))
                .not_valid_after(now + timedelta(days=1)).sign(key, hashes.SHA256()))
        cls.password = "fixture-password-not-production"
        cls.store = pkcs12.serialize_key_and_certificates(
            b"test-key", key, cert, None, serialization.BestAvailableEncryption(cls.password.encode()))
        cls.values = {
            "ANDROID_KEYSTORE_BASE64": base64.b64encode(cls.store).decode(),
            "ANDROID_KEYSTORE_PASSWORD": cls.password,
            "ANDROID_KEY_ALIAS": "test-key",
            "ANDROID_KEY_PASSWORD": cls.password,
            "ANDROID_SIGNING_CERT_SHA256": cert.fingerprint(hashes.SHA256()).hex(),
        }

    def test_valid_material(self):
        data, pin = signing.validate_material(self.values)
        self.assertEqual(data, self.store)
        self.assertEqual(pin, self.values["ANDROID_SIGNING_CERT_SHA256"])

    def test_missing_values(self):
        for name in signing.SIGNING_NAMES:
            with self.subTest(name=name):
                values = self.values.copy()
                del values[name]
                with self.assertRaises(signing.SigningError):
                    signing.validate_material(values)

    def test_rejects_invalid_material_without_echoing_secrets(self):
        for name, value in (
            ("ANDROID_KEYSTORE_BASE64", "not base64!"),
            ("ANDROID_KEY_ALIAS", "wrong-alias"),
            ("ANDROID_SIGNING_CERT_SHA256", "not a pin"),
            ("ANDROID_SIGNING_CERT_SHA256", "0" * 64),
            ("ANDROID_KEY_PASSWORD", "different-password"),
        ):
            with self.subTest(name=name, value=value):
                with self.assertRaises(signing.SigningError) as error:
                    signing.validate_material(dict(self.values, **{name: value}))
                self.assertNotIn(value, str(error.exception))
        values = dict(self.values, ANDROID_KEYSTORE_PASSWORD="wrong-password",
                      ANDROID_KEY_PASSWORD="wrong-password")
        with self.assertRaises(signing.SigningError):
            signing.validate_material(values)

    def run_signer(self, directory, *, failure=None, new_format=False):
        source, output, jar = (directory / name for name in ("unsigned.apk", "signed.apk", "apksigner.jar"))
        source.write_bytes(b"unsigned fixture")
        jar.write_bytes(b"tool placeholder")

        def run(command, **kwargs):
            self.assertNotIn(self.password, " ".join(command))
            self.assertNotIn("ANDROID_KEYSTORE_BASE64", kwargs["env"])
            if "sign" in command:
                fd, = kwargs["pass_fds"]
                self.assertEqual(os.pread(fd, len(self.store), 0), self.store)
                with self.assertRaises(OSError):
                    os.write(fd, b"cannot modify a sealed memfd")
                temporary = Path(command[command.index("--out") + 1])
                temporary.write_bytes(b"signed fixture")
                return subprocess.CompletedProcess(command, 1 if failure == "sign" else 0, b"", b"")
            self.assertNotIn("pass_fds", kwargs)
            self.assertNotIn("ANDROID_KEYSTORE_PASSWORD", kwargs["env"])
            self.assertNotIn("ANDROID_KEY_PASSWORD", kwargs["env"])
            pin = "0" * 64 if failure == "pin" else self.values["ANDROID_SIGNING_CERT_SHA256"]
            prefix = "V3.0 Signer:" if new_format else "Signer #1"
            text = f"Number of signers: 1\n{prefix} certificate SHA-256 digest: {pin}\n"
            if failure == "multiple":
                text += f"Signer #2 certificate SHA-256 digest: {pin}\n"
            if failure == "count":
                text = text.replace("Number of signers: 1", "Number of signers: 2")
            return subprocess.CompletedProcess(command, 1 if failure == "verify" else 0, text.encode(), b"")

        with mock.patch.object(signing.subprocess, "run", side_effect=run):
            digest = signing.sign_release(source, output, "java", jar, self.values)
        return output, digest

    def test_memfd_and_verified_publication(self):
        with tempfile.TemporaryDirectory() as folder:
            directory = Path(folder)
            output, digest = self.run_signer(directory)
            self.assertEqual(output.read_bytes(), b"signed fixture")
            self.assertEqual(len(digest), 64)
            self.assertEqual(list(directory.glob(".neo-sign-*")), [])

    def test_build_tools_37_certificate_format(self):
        with tempfile.TemporaryDirectory() as folder:
            output, _ = self.run_signer(Path(folder), new_format=True)
            self.assertEqual(output.read_bytes(), b"signed fixture")

    def test_failed_signing_or_verification_leaves_no_output(self):
        for failure in ("sign", "pin", "multiple", "verify", "count"):
            with self.subTest(failure=failure), tempfile.TemporaryDirectory() as folder:
                directory = Path(folder)
                with self.assertRaises(signing.SigningError):
                    self.run_signer(directory, failure=failure)
                self.assertFalse((directory / "signed.apk").exists())
                self.assertEqual(list(directory.glob(".neo-sign-*")), [])

    def test_does_not_overwrite_existing_output(self):
        with tempfile.TemporaryDirectory() as folder:
            directory = Path(folder)
            output = directory / "signed.apk"
            output.write_bytes(b"keep existing")
            with self.assertRaises(signing.SigningError):
                self.run_signer(directory)
            self.assertEqual(output.read_bytes(), b"keep existing")


if __name__ == "__main__":
    unittest.main()
