import tempfile
import unittest
from unittest.mock import patch
from pathlib import Path
from tests.test_local_setup import build_workspace, create_task_app_module
from baobab_cli.services.examples import select_examples
from baobab_cli.services.installed_apps_state import load_installed_apps_state


class ExamplesTest(unittest.TestCase):
    def test_noninteractive_setup_never_installs_examples_implicitly(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            create_task_app_module(workspace)
            with patch("baobab_cli.services.examples.interactive", return_value=False):
                self.assertEqual([], select_examples(workspace))
            self.assertEqual([], load_installed_apps_state(workspace).apps)

    def test_explicit_selection_and_skip_are_independent_of_source_manifest_enabled_flag(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            create_task_app_module(workspace)
            self.assertEqual(["task"], select_examples(workspace,["task","task"]))
            self.assertTrue(load_installed_apps_state(workspace).apps[0].installed)
            select_examples(workspace, skip=True)
            self.assertTrue(load_installed_apps_state(workspace).apps[0].installed)
            with self.assertRaises(ValueError): select_examples(workspace,["task"],skip=True)

    def test_prompt_once_and_no_partial_registry_change_for_missing_source(self):
        with tempfile.TemporaryDirectory() as directory:
            workspace = build_workspace(Path(directory))
            create_task_app_module(workspace)
            with patch("baobab_cli.services.examples.interactive",return_value=True), patch("baobab_cli.services.examples.confirm",side_effect=[True,False,False]) as prompt:
                self.assertEqual(["task"],select_examples(workspace))
                self.assertEqual([],select_examples(workspace))
                self.assertEqual(3,prompt.call_count)
            with self.assertRaises(ValueError): select_examples(workspace,["task","browser-demo"])
            self.assertEqual(1,len(load_installed_apps_state(workspace).apps))
