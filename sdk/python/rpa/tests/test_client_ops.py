import json
import tempfile
import threading
import unittest
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.error import HTTPError
from baobab_rpa import Client, Context, Worker


class FrameworkOpsTest(unittest.TestCase):
    def setUp(self):
        self.calls = []
        calls = self.calls
        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *_): pass
            def do_GET(self): self.respond()
            def do_PUT(self): self.respond()
            def do_POST(self): self.respond()
            def respond(self):
                body = self.rfile.read(int(self.headers.get('Content-Length', 0)))
                calls.append((self.command, self.path, dict(self.headers), body))
                if self.path.endswith('/redirect'):
                    self.send_response(302); self.send_header('Location','/api/document/other/forbidden'); self.end_headers(); return
                response = {'name': 'DOC-1'}
                if self.path == '/api/core/files/upload': response = {'fileId':'file-1'}
                elif self.path.endswith('/claims'): response = {}
                elif self.path.endswith('/artifacts') or self.path.endswith('/exceptions'): response = {'reference':'linked-record'}
                data = json.dumps(response).encode()
                self.send_response(200); self.send_header('Content-Length',str(len(data))); self.end_headers(); self.wfile.write(data)
        self.server = ThreadingHTTPServer(('127.0.0.1',0),Handler)
        self.thread = threading.Thread(target=self.server.serve_forever,daemon=True); self.thread.start()
        self.client = Client(f'http://127.0.0.1:{self.server.server_port}','tenant-a','synthetic-token')
    def tearDown(self):
        self.server.shutdown(); self.server.server_close(); self.thread.join()
    def context(self):
        return Context(self.client,'run-1',{'assignment':{'id':'assignment','incarnation':'process','operationKey':'stable'},'input':{},'checkpoint':{}})
    def test_document_helpers_use_normal_lifecycle_routes_and_versions(self):
        self.client.save_document('Task',{'subject':'Synthetic'})
        self.client.save_document('Task',{'version':3,'status':'Closed'},name='DOC-1')
        self.client.get_document('Task','DOC-1')
        self.assertEqual(['POST','PUT','GET'],[call[0] for call in self.calls])
        self.assertEqual(3,json.loads(self.calls[1][3])['version'])
        self.assertTrue(all(call[2]['X-Baobab-Tenant']=='tenant-a' for call in self.calls))
    def test_file_and_exception_are_referenced_to_owned_step(self):
        ctx = self.context()
        with tempfile.TemporaryDirectory() as folder:
            image = Path(folder)/'screen.png'; image.write_bytes(b'\x89PNG\r\n\x1a\nsynthetic')
            self.assertEqual('linked-record',ctx.attach_file(image,'Evidence')['reference'])
        self.assertEqual('/api/core/files/upload',self.calls[0][1])
        self.assertIn(b'name="isPrivate"\r\n\r\ntrue',self.calls[0][3])
        link = json.loads(self.calls[1][3]); self.assertEqual('file-1',link['fileId']); self.assertEqual('assignment',link['assignmentId'])
        ctx.log_exception('Synthetic failure',ValueError('synthetic'),message='Custom safe message',message_id='stable-log')
        log = json.loads(self.calls[2][3]); self.assertEqual('stable-log',log['messageId']); self.assertEqual('ValueError',log['exceptionClass'])
    def test_poll_reports_presence_without_faking_online_from_workflow(self):
        with tempfile.TemporaryDirectory() as spool:
            worker = Worker(self.client,spool,implementations={'lookup@1'},label='Synthetic worker')
            self.assertIsNone(worker.poll('lookup@1',lambda _: None)); self.assertIsNone(worker.poll('lookup@1',lambda _: None))
        self.assertEqual(1,len([call for call in self.calls if call[1].endswith('/workers/heartbeat')]))
        self.assertEqual(2,len([call for call in self.calls if call[1].endswith('/claims')]))
    def test_redirects_do_not_forward_credentials_and_remote_paths_are_rejected(self):
        with self.assertRaises(HTTPError): self.client.get_document('Task','redirect')
        self.assertEqual(1,len(self.calls))
        with self.assertRaises(ValueError): self.client._send('https://elsewhere.example/api/document/Task')
