import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from baobab_cli.services.java_runtime import workspace_java_args


class WorkspaceJavaArgsTest(unittest.TestCase):
    def test_windows_socket_directory_is_workspace_local(self):
        with tempfile.TemporaryDirectory(prefix="baobab space ") as root:
            with patch("baobab_cli.services.java_runtime.sys.platform", "win32"):
                args = workspace_java_args(Path(root))
            ipc = Path(root).resolve() / ".baobab" / "ipc"
            self.assertTrue(ipc.is_dir())
            self.assertEqual(args, [f"-Djdk.net.unixdomain.tmpdir={ipc.as_posix()}"])

    def test_other_platforms_keep_default_java_socket_settings(self):
        with tempfile.TemporaryDirectory() as root:
            with patch("baobab_cli.services.java_runtime.sys.platform", "linux"):
                self.assertEqual(workspace_java_args(Path(root)), [])
            self.assertFalse((Path(root) / ".baobab").exists())
