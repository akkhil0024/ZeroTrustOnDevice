import importlib.util
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("export_qwen3", Path(__file__).parents[1] / "model/export_qwen3.py")
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)

class ExportRecipeTests(unittest.TestCase):
    def test_int4_and_context(self):
        cfg = mod.make_config("checkpoint", "params", "/tmp/out", "8da4w")
        self.assertEqual(cfg["quantization"]["qmode"], "8da4w")
        self.assertTrue(cfg["backend"]["xnnpack"]["enabled"])
        self.assertEqual(cfg["export"]["max_context_length"], 512)
        self.assertEqual(cfg["base"]["model_class"], "qwen3_0_6b")
    def test_fp32_is_explicit(self):
        self.assertNotIn("quantization", mod.make_config("a","b","c","fp32"))
        with self.assertRaises(ValueError):
            mod.make_config("a","b","c","bad")
    def test_digest(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "a"; p.write_bytes(b"abc")
            self.assertEqual(mod.digest(p), "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")

if __name__ == "__main__":
    unittest.main()
