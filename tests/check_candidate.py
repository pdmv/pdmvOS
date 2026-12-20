import importlib.util
from pathlib import Path
import unittest

ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('candidate',ROOT/'tools/package-candidate.py')
candidate=importlib.util.module_from_spec(spec)
spec.loader.exec_module(candidate)


class CandidateBoundary(unittest.TestCase):
    def test_distribution_inputs_remain_available(self):
        for path in ['README.md','.github/workflows/ci.yml','app/src/main/java/dev/pdmv/os/MainActivity.java','gradle/media3-artifacts.lock.json','rust/third_party/shairplay/airport.key']:
            self.assertEqual(str(candidate.source_name(path)),path)

    def test_private_and_generated_files_cannot_enter_source_snapshot(self):
        for path in ['.env.production','../password','/tmp/key','.local/signing/password','.git/config','app/build/tmp/file','rust/target/release/code','dist/old.apk','private.pem','secret.p12','app/src/main/jniLibs/arm64-v8a/code.so']:
            with self.subTest(path=path),self.assertRaises(ValueError):candidate.source_name(path)


if __name__=='__main__':unittest.main()
