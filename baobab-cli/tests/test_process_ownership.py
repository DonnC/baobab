import os
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

from baobab_cli.services import local_runtime


@unittest.skipIf(os.name == "nt", "Windows reads the original command line")
class ProcessOwnershipTest(unittest.TestCase):
    """Angular renames its process to `ng serve ... (project)`, hiding the ng.js path the CLI tracked."""

    def check(self, command: str, cwd: Path | None):
        listing = SimpleNamespace(returncode=0, stdout=command)
        with mock.patch.object(local_runtime.Path, "read_bytes", side_effect=OSError), \
                mock.patch.object(local_runtime.subprocess, "run", return_value=listing), \
                mock.patch.object(local_runtime, "process_cwd", return_value=cwd):
            local_runtime.assert_owned({"pid": 4321}, "/clone/baobab-client/node_modules/@angular/cli/bin/ng.js",
                                       title="ng serve", cwd=Path("/clone/baobab-client"))

    def test_a_renamed_desk_in_this_clone_is_recognised(self):
        self.check("ng serve --host 127.0.0.1 --port 4200 (baobab-client)", Path("/clone/baobab-client"))

    def test_a_renamed_desk_from_another_clone_is_refused(self):
        with self.assertRaisesRegex(ValueError, "no longer matches"):
            self.check("ng serve --host 127.0.0.1 --port 4200 (baobab-client)", Path("/other-clone/baobab-client"))

    def test_an_unrelated_process_is_refused(self):
        with self.assertRaisesRegex(ValueError, "no longer matches"):
            self.check("/usr/bin/python3 something-else.py", Path("/clone/baobab-client"))


if __name__ == "__main__":
    unittest.main()
