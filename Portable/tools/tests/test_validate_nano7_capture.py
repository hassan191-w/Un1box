import importlib.util
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "validate_nano7_capture.py"
SPEC = importlib.util.spec_from_file_location("nano7_capture", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class Nano7CaptureTests(unittest.TestCase):
    def make_snapshot(self, root):
        snapshot = root / "snapshot"
        snapshot.mkdir()
        for name in MODULE.REQUIRED:
            (snapshot / name).write_bytes(("fixture:" + name).encode())
        return snapshot

    def make_resume(self, root):
        ctx = root / "snap6-ctx.bin"
        poke = root / "snap6-resume.poke"
        ctx.write_bytes(b"ctx")
        poke.write_bytes(b"poke")
        return ctx, poke

    def test_required_capture_generates_private_manifest(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            snapshot = self.make_snapshot(root)
            ctx = root / "snap6-ctx.bin"
            poke = root / "resume.poke"
            ctx.write_bytes(b"ctx")
            poke.write_bytes(b"poke")
            manifest = MODULE.build_manifest(snapshot, ctx=ctx, os_poke=poke)
            self.assertEqual(manifest["mode"], "resume-from-device-capture")
            self.assertFalse(manifest["zero_device_coldboot"])
            self.assertFalse(manifest["boot_verified"])
            self.assertEqual(len(manifest["files"]), 4)
            self.assertEqual(len(manifest["resume_support_files"]), 2)
            argv = manifest["launch_argv"]
            self.assertEqual(argv[0:2], ["--ramfull", manifest["files"]["ram-full.bin"]["path"]])
            self.assertIn("--os-poke-file", argv)
            self.assertIn("-M", argv)
            self.assertIn("nano7,mmu=0x08b28000,torn-ignore-pc=0x093d2a80:0x093d4100", argv)
            self.assertNotIn(";", " ".join(argv))

    def test_missing_resume_recipe_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            snapshot = self.make_snapshot(Path(tmp))
            with self.assertRaises(MODULE.CaptureError):
                MODULE.build_manifest(snapshot)

    def test_missing_required_capture_file_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            snapshot = self.make_snapshot(Path(tmp))
            (snapshot / "iram.bin").unlink()
            ctx, poke = self.make_resume(Path(tmp))
            with self.assertRaises(MODULE.CaptureError):
                MODULE.build_manifest(snapshot, ctx=ctx, os_poke=poke)

    def test_empty_file_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            snapshot = self.make_snapshot(Path(tmp))
            (snapshot / "overlay.bin").write_bytes(b"")
            ctx, poke = self.make_resume(Path(tmp))
            with self.assertRaises(MODULE.CaptureError):
                MODULE.build_manifest(snapshot, ctx=ctx, os_poke=poke)

    def test_symlink_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            snapshot = self.make_snapshot(root)
            target = root / "outside.bin"
            target.write_bytes(b"private")
            (snapshot / "ram-full.bin").unlink()
            (snapshot / "ram-full.bin").symlink_to(target)
            ctx, poke = self.make_resume(root)
            with self.assertRaises(MODULE.CaptureError):
                MODULE.build_manifest(snapshot, ctx=ctx, os_poke=poke)

    def test_optional_disk_and_resources_are_included(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            snapshot = self.make_snapshot(root)
            (snapshot / "ipod-disk.dd").write_bytes(b"disk")
            (snapshot / "rsrc.img1").write_bytes(b"resource")
            ctx, poke = self.make_resume(root)
            manifest = MODULE.build_manifest(snapshot, ctx=ctx, os_poke=poke)
            self.assertIn("ipod-disk.dd", manifest["files"])
            self.assertIn("rsrc.img1", manifest["files"])
            self.assertIn("--nand-disk", manifest["launch_argv"])
            self.assertIn("--nand-rsrc", manifest["launch_argv"])


if __name__ == "__main__":
    unittest.main()
