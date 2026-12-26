"""The unsigned copy of the support app (NXTPOSV2RS-14, NXTPOSV2RS-74). Run: python nextpos/tests/test_unsigned_apk.py"""
import os
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import unsigned_apk  # noqa: E402

ENTRIES = [
    ("AndroidManifest.xml", b"<manifest/>", zipfile.ZIP_DEFLATED),
    ("classes.dex", b"dex\n035" + bytes(range(256)), zipfile.ZIP_DEFLATED),
    ("lib/arm64-v8a/librustdesk.so", b"\x7fELF" + b"x" * 5000, zipfile.ZIP_STORED),
    ("resources.arsc", b"arsc" * 100, zipfile.ZIP_STORED),
    ("META-INF/services/kotlinx.coroutines.CoroutineExceptionHandler", b"handler", zipfile.ZIP_DEFLATED),
    ("META-INF/com/android/build/gradle/app-metadata.properties", b"appMetadataVersion=1.1", zipfile.ZIP_DEFLATED),
]
SIGNATURE = [("META-INF/MANIFEST.MF", b"Manifest"), ("META-INF/CERT.SF", b"sf"), ("META-INF/CERT.RSA", b"rsa")]


class Unsigned(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.signed = os.path.join(self.dir, "signed.apk")
        with zipfile.ZipFile(self.signed, "w") as z:
            for name, data in SIGNATURE[:1]:
                z.writestr(name, data)
            for name, data, how in ENTRIES:
                z.writestr(zipfile.ZipInfo(name, (2026, 12, 25, 0, 0, 0)), data, compress_type=how)
            for name, data in SIGNATURE[1:]:
                z.writestr(name, data)

    def tearDown(self):
        for f in os.listdir(self.dir):
            os.remove(os.path.join(self.dir, f))
        os.rmdir(self.dir)

    def out(self, name="unsigned.apk"):
        return os.path.join(self.dir, name)

    def test_only_the_signature_files_are_left_out(self):
        dropped = unsigned_apk.unsign(self.signed, self.out())
        self.assertEqual(sorted(dropped), sorted(n for n, _ in SIGNATURE))
        with zipfile.ZipFile(self.out()) as z:
            self.assertEqual([i.filename for i in z.infolist()], [n for n, _, _ in ENTRIES])
            for name, data, how in ENTRIES:
                self.assertEqual(z.read(name), data, name)
                self.assertEqual(z.getinfo(name).compress_type, how, name)
        unsigned_apk.check_same_contents(self.signed, self.out())

    def test_which_names_are_signature_files(self):
        for name in ("META-INF/MANIFEST.MF", "META-INF/CERT.SF", "META-INF/CERT.RSA", "META-INF/ANDROIDD.DSA",
                     "META-INF/KEY.EC", "meta-inf/cert.rsa"):
            self.assertTrue(unsigned_apk.is_signature(name), name)
        for name in ("META-INF/services/x", "META-INF/sub/CERT.RSA", "assets/CERT.RSA", "META-INF/CERT.RSA.txt",
                     "META-INF/version.properties", "AndroidManifest.xml"):
            self.assertFalse(unsigned_apk.is_signature(name), name)

    def _rewrite(self, change):
        """A copy of the unsigned file with `change(entries)` applied to its (name, data, how) list."""
        unsigned_apk.unsign(self.signed, self.out())
        with zipfile.ZipFile(self.out()) as z:
            items = [(i.filename, z.read(i), i.compress_type) for i in z.infolist()]
        items = change(items)
        bad = self.out("bad.apk")
        with zipfile.ZipFile(bad, "w") as z:
            for name, data, how in items:
                z.writestr(name, data, compress_type=how)
        return bad

    def test_a_changed_byte_fails(self):
        bad = self._rewrite(lambda it: [(n, d[:-1] + b"!" if n == "classes.dex" else d, h) for n, d, h in it])
        with self.assertRaises(SystemExit):
            unsigned_apk.check_same_contents(self.signed, bad)

    def test_a_missing_extra_or_reordered_entry_fails(self):
        for change in (lambda it: it[1:], lambda it: it + [("extra.txt", b"x", zipfile.ZIP_STORED)], lambda it: it[::-1]):
            with self.assertRaises(SystemExit):
                unsigned_apk.check_same_contents(self.signed, self._rewrite(change))

    def test_a_signature_file_left_in_fails(self):
        bad = self._rewrite(lambda it: it + [("META-INF/CERT.RSA", b"rsa", zipfile.ZIP_DEFLATED)])
        with self.assertRaises(SystemExit):
            unsigned_apk.check_same_contents(self.signed, bad)

    def test_a_changed_compression_fails(self):
        bad = self._rewrite(lambda it: [(n, d, zipfile.ZIP_DEFLATED if n == "resources.arsc" else h) for n, d, h in it])
        with self.assertRaises(SystemExit):
            unsigned_apk.check_same_contents(self.signed, bad)

    def test_the_command_refuses_a_signing_block(self):
        # A file still holding the v2/v3 block's magic words is refused, whatever its entries say.
        unsigned_apk.unsign(self.signed, self.out())
        with open(self.out(), "rb") as f:
            data = f.read()
        with open(self.out("block.apk"), "wb") as f:
            f.write(b"APK Sig Block 42" + data)   # leading bytes: zip readers find the end record from the back
        old = sys.argv
        try:
            sys.argv = ["unsigned_apk.py", self.signed, self.out("again.apk")]
            self.assertEqual(unsigned_apk.main(), 0)
            orig_unsign = unsigned_apk.unsign
            unsigned_apk.unsign = lambda src, dst: (os.replace(self.out("block.apk"), dst), [])[1]
            try:
                sys.argv = ["unsigned_apk.py", self.signed, self.out("again2.apk")]
                with self.assertRaises(SystemExit):
                    unsigned_apk.main()
            finally:
                unsigned_apk.unsign = orig_unsign
        finally:
            sys.argv = old


if __name__ == "__main__":
    unittest.main()
