import io
import json
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import MagicMock, patch
from baobab_cli.services.auth_verification import verify_shared_auth


class SharedAuthVerificationTest(unittest.TestCase):
    def test_rejects_wrong_replica_identity_immediately_and_stops_owned_process(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            process = MagicMock(pid=103); process.poll.return_value = None
            def response(item, **kwargs):
                stream = io.BytesIO(json.dumps({'status': 'UP'} if isinstance(item, str) else {'runId': 'another-run'}).encode())
                return stream
            with patch('baobab_cli.services.auth_verification.urlopen', side_effect=response), \
                 patch('baobab_cli.services.auth_verification.subprocess.Popen', return_value=process), \
                 patch('baobab_cli.services.auth_verification.time.sleep', side_effect=AssertionError('Must not retry a wrong identity')), \
                 patch('baobab_cli.services.load_testing.stop_owned_process', side_effect=lambda p: setattr(p.poll, 'return_value', 0)), \
                 patch('baobab_cli.services.java_runtime.resolve_java', return_value='java'), \
                 patch('baobab_cli.services.java_runtime.workspace_java_args', return_value=[]):
                with self.assertRaisesRegex(ValueError, 'identity mismatch'):
                    verify_shared_auth(SimpleNamespace(root=root), root, {'baobab.testing.run-id': 'owned-run'}, {}, 'http://primary', root / 'server.jar')
            self.assertEqual(process.poll(), 0)
            self.assertEqual(json.loads((root / 'auth-verification.json').read_text())['status'], 'failed')

    def test_checks_replicas_restart_revocation_limits_and_cleanup_without_recording_tokens(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            processes = [MagicMock(pid=101), MagicMock(pid=102)]
            for process in processes:
                process.poll.return_value = None
            attempts = 0
            revoked = False
            identities = []
            def response(payload, status=200, headers=None):
                stream = io.BytesIO(json.dumps(payload).encode())
                stream.status = status; stream.headers = headers or {}
                return stream
            def request(item, **kwargs):
                nonlocal attempts, revoked
                url = item if isinstance(item, str) else item.full_url
                if url.endswith('/actuator/health/readiness'): return response({'status': 'UP'})
                if url.endswith('/api/testing/identity'):
                    identities.append(url); return response({'runId': 'owned-run'})
                if url.endswith('/api/auth/login'):
                    body = json.loads(item.data)
                    if body['username'] == 'rate-limit-probe':
                        attempts += 1
                        return response({}, 401 if attempts <= 10 else 429, {'Retry-After': '30'})
                    return response({'accessToken': 'private-token'})
                if url.endswith('/api/auth/logout'):
                    revoked = True; return response({}, 204)
                return response({'tenantId': 'default'}, 401 if revoked else 200)
            def stop(process): process.poll.return_value = 0
            with patch('baobab_cli.services.auth_verification.urlopen', side_effect=request), \
                 patch('baobab_cli.services.auth_verification.subprocess.Popen', side_effect=processes), \
                 patch('baobab_cli.services.load_testing.stop_owned_process', side_effect=stop), \
                 patch('baobab_cli.services.java_runtime.resolve_java', return_value='java'), \
                 patch('baobab_cli.services.java_runtime.workspace_java_args', return_value=[]):
                result = verify_shared_auth(SimpleNamespace(root=root), root, {'baobab.testing.run-id': 'owned-run'}, {}, 'http://primary', root / 'server.jar')
            self.assertEqual(result['status'], 'passed')
            self.assertEqual(len(result['checks']), 4)
            self.assertEqual(len(identities), 2)
            self.assertTrue(result['replica_stopped'])
            self.assertNotIn('private-token', (root / 'auth-verification.json').read_text())
            self.assertTrue(all(process.poll() == 0 for process in processes))
