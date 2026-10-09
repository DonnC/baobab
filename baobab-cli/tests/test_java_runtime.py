import tempfile
import subprocess
import unittest
from pathlib import Path
from unittest.mock import patch

from baobab_cli.services.java_runtime import workspace_java_args, java_major_version


class JavaVersionTest(unittest.TestCase):
    def test_jvm_options_notice_before_version(self):
        result = subprocess.CompletedProcess([], 0, stdout='', stderr='Picked up JAVA_TOOL_OPTIONS: -Djava.net.preferIPv4Stack=true\nopenjdk version "17.0.20.1" 2026-08-18\n')
        with patch('baobab_cli.services.java_runtime.subprocess.run', return_value=result):
            self.assertEqual(java_major_version('java'), 17)

    def test_notice_without_version_is_not_a_runtime(self):
        result = subprocess.CompletedProcess([], 0, stdout='', stderr='Picked up JAVA_TOOL_OPTIONS: -Dsome.option=true\n')
        with patch('baobab_cli.services.java_runtime.subprocess.run', return_value=result):
            self.assertIsNone(java_major_version('java'))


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
