import os
import tempfile
import subprocess
import unittest
from pathlib import Path
from unittest.mock import patch

from baobab_cli.services.java_runtime import resolve_java, workspace_java_args, java_major_version


class JavaVersionTest(unittest.TestCase):
    def test_jvm_options_notice_before_version(self):
        result = subprocess.CompletedProcess([], 0, stdout='', stderr='Picked up JAVA_TOOL_OPTIONS: -Djava.net.preferIPv4Stack=true\nopenjdk version "17.0.20.1" 2026-08-18\n')
        with patch('baobab_cli.services.java_runtime.subprocess.run', return_value=result):
            self.assertEqual(java_major_version('java'), 17)

    def test_notice_without_version_is_not_a_runtime(self):
        result = subprocess.CompletedProcess([], 0, stdout='', stderr='Picked up JAVA_TOOL_OPTIONS: -Dsome.option=true\n')
        with patch('baobab_cli.services.java_runtime.subprocess.run', return_value=result):
            self.assertIsNone(java_major_version('java'))


@unittest.skipIf(os.name == "nt", "SDKMAN runs on Linux and macOS")
class SdkmanTest(unittest.TestCase):
    def test_an_installed_sdkman_version_is_used_when_the_shell_is_on_an_older_java(self):
        with tempfile.TemporaryDirectory() as directory:
            for version in ("17.0.21.0+9-tem", "25.0.5.0+8-tem", "25.0.10.0+1-tem", "26.0.1-tem"):
                java = Path(directory) / "candidates/java" / version / "bin/java"
                java.parent.mkdir(parents=True)
                java.touch()
            environment = {"SDKMAN_DIR": directory, "JAVA_HOME": str(Path(directory) / "candidates/java/17.0.21.0+9-tem")}
            with (patch.dict(os.environ, environment, clear=True),
                  patch("baobab_cli.services.java_runtime.which", return_value=None),
                  patch("baobab_cli.services.java_runtime.java_major_version",
                        side_effect=lambda java: int(Path(java).parts[-3].split(".")[0]))):
                self.assertIn("/25.0.5.0+8-tem/", resolve_java())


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
