"""Keep the generated systemd service aligned with compiled release installation."""
import tempfile
import unittest
from pathlib import Path

from baobab_cli.services.release import runtime_workspace


class InstallerLayoutTest(unittest.TestCase):
    def test_service_jar_matches_compiled_runtime_layout(self):
        installer = Path(__file__).resolve().parents[2] / 'scripts/install/install-runtime.sh'
        command = next(line for line in installer.read_text().splitlines()
                       if line.startswith('ExecStart='))
        jar_argument = command.split(' -jar ', 1)[1].split(' ', 1)[0]
        with tempfile.TemporaryDirectory() as root:
            workspace = runtime_workspace(Path(root) / 'runtime-root', create=True)
            self.assertEqual(workspace.server_dir / 'server.jar',
                             Path(jar_argument.replace('$prefix', str(workspace.root))))
