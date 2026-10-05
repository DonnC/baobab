import unittest
from unittest.mock import patch, MagicMock
from baobab_cli.services.portal_example import seed_task_portal

class TaskPortalExampleTest(unittest.TestCase):
    def test_rejects_remote_seed_and_wrong_app_before_any_login(self):
        for owner, name, url in [('task','operations','https://example.com'), ('other','operations','http://localhost:8080'), ('task','operations','http://user:secret@localhost:8080'), ('task','operations','http://localhost:8080/../secret'), ('task','operations','http://localhost:8080/%2e%2e')]:
            with self.subTest(url=url), patch('baobab_cli.services.portal_example.urlopen') as network:
                with self.assertRaises(ValueError): seed_task_portal(owner,name,url,'default','demo','secret')
                network.assert_not_called()

    def test_second_run_preserves_existing_demo_records(self):
        import json
        requests=[]
        def respond(request, **kwargs):
            requests.append(request)
            body = {'accessToken':'token'} if request.full_url.endswith('/login') else ([{'id':'existing'}] if request.data is None else {})
            context=MagicMock(); context.__enter__.return_value.read.return_value=json.dumps(body).encode(); return context
        with patch('baobab_cli.services.portal_example.urlopen', side_effect=respond):
            result=seed_task_portal('task','operations','http://localhost:8080/baobab','default','demo','secret')
        self.assertEqual({'projects_created':0,'tasks_created':0},result)
        self.assertFalse(any(r.data is not None and '/api/document/' in r.full_url for r in requests))
        self.assertTrue(requests[-1].full_url.endswith('/logout'))
        self.assertTrue(all(r.full_url.startswith('http://localhost:8080/baobab/api/') for r in requests))
