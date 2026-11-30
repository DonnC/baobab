from pathlib import Path
import json
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'tools'))
import worker_process


class IndependentProcessTest(unittest.TestCase):
    def test_worker_is_detached_and_no_credentials_are_written_to_state(self):
        with tempfile.TemporaryDirectory() as folder:
            state = Path(folder)/'process.json'
            process = Mock(pid=123)
            with patch.object(worker_process,'STATE',state), patch.object(worker_process,'status',return_value={'running':False}), patch.object(worker_process.subprocess,'Popen',return_value=process) as launch:
                worker_process.launch_worker({'BAOBAB_TOKEN':'private-token'})
                options = launch.call_args.kwargs
                self.assertEqual(worker_process.subprocess.DEVNULL, options['stdin'])
                self.assertEqual('private-token',options['env']['BAOBAB_TOKEN'])
                self.assertNotIn('private-token',state.read_text())
                if worker_process.os.name == 'nt':
                    self.assertTrue(options['creationflags'] & worker_process.subprocess.CREATE_NEW_PROCESS_GROUP)
                else:
                    self.assertTrue(options['start_new_session'])

    def test_stop_never_terminates_an_unowned_or_replaced_process(self):
        with patch.object(worker_process,'status',return_value={'running':False}), patch.object(worker_process.subprocess,'run') as terminate:
            self.assertFalse(worker_process.stop_worker())
            terminate.assert_not_called()
        with patch.object(worker_process,'status',return_value={'running':True,'pid':123}), patch.object(worker_process.subprocess,'run') as terminate:
            with self.assertRaisesRegex(RuntimeError,'ownership changed'):
                worker_process.stop_worker(expected_pid=456)
            terminate.assert_not_called()
