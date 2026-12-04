import importlib.util
import tempfile
import unittest
from pathlib import Path

from baobab_cli import __version__
from baobab_cli.services.app_scaffold import framework_version

REPO = Path(__file__).resolve().parents[2]


def release_script():
    spec = importlib.util.spec_from_file_location('set_version', REPO / 'scripts/release/set_version.py')
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class VersionTests(unittest.TestCase):
    def test_every_part_matches_the_version_file(self):
        script = release_script()
        self.assertEqual([], script.mismatches(script.current()))
        self.assertEqual(script.current(), __version__)

    def test_new_apps_follow_the_checkout_framework_version(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            self.assertEqual(__version__, framework_version(root))
            (root / 'pom.xml').write_text('<project><groupId>com.baobab</groupId>'
                                          '<artifactId>baobab-parent</artifactId>\n  <version>1.4.2</version></project>')
            self.assertEqual('1.4.2', framework_version(root))
        self.assertEqual(release_script().current(), framework_version(REPO))


if __name__ == '__main__':
    unittest.main()
