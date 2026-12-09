import importlib.util
import tempfile
import unittest
import zipfile
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "import_nano7_firmware.py"
SPEC = importlib.util.spec_from_file_location("nano7_importer", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class Nano7ImporterTests(unittest.TestCase):
    def test_known_update_catalog_is_pinned(self):
        self.assertEqual(MODULE.EXPECTED_SIZE, 121168449)
        self.assertEqual(
            MODULE.EXPECTED_SHA256,
            "960d570aa073f278f21b2c99d1aa3601ef136539353492b71cc71f462870a252",
        )

    def test_safe_extraction_and_hash_manifest(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            archive = root / "fixture.ipsw"
            with zipfile.ZipFile(archive, "w", zipfile.ZIP_DEFLATED) as zf:
                zf.writestr("Firmware/test.bin", b"nano7-fixture")
            out = root / "out"
            entries = MODULE.extract_archive(archive, out)
            self.assertEqual(len(entries), 1)
            self.assertEqual((out / "Firmware/test.bin").read_bytes(), b"nano7-fixture")
            self.assertEqual(entries[0]["size"], len(b"nano7-fixture"))
            self.assertEqual(len(entries[0]["sha256"]), 64)

    def test_rejects_path_traversal(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            archive = root / "bad.ipsw"
            with zipfile.ZipFile(archive, "w") as zf:
                zf.writestr("../outside.txt", b"no")
            with self.assertRaises(MODULE.ImportErrorSafe):
                MODULE.extract_archive(archive, root / "out")
            self.assertFalse((root / "outside.txt").exists())

    def test_recovery_is_never_reported_as_retail_os(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "recovery.ipsw"
            path.write_bytes(b"x" * 689191)
            record = MODULE.classify_archive(path, "recovery")
            self.assertEqual(record["kind"], "recovery-dfu")
            self.assertIs(record["retail_os"], False)


if __name__ == "__main__":
    unittest.main()
