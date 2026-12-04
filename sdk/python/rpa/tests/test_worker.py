import json
import socket
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from baobab_rpa import Client, Worker, completed


class WorkerHttpTest(unittest.TestCase):
    def test_lost_result_receipt_replays_result_without_repeating_handler(self):
        calls = {"handler": 0, "results": 0, "claims": 0}

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                if self.headers.get("X-Baobab-Automation-Protocol") != "experimental-1":
                    self.send_error(400)
                    return
                if self.path.endswith("/claim"):
                    calls["claims"] += 1
                    response = dict(assignment=dict(id="assignment", incarnation=body["incarnation"], operationKey="stable-key"), input={"customer": "synthetic"}, checkpoint={})
                elif self.path.endswith("/heartbeat"):
                    response = {"control": "RUN"}
                else:
                    calls["results"] += 1
                    calls.setdefault("message", body["messageId"])
                    self.server.test.assertEqual(calls["message"], body["messageId"])
                    if calls["results"] == 1:
                        self.connection.shutdown(socket.SHUT_RDWR)
                        self.connection.close()
                        return
                    response = {"state": "COMPLETED", "revision": 2}
                data = json.dumps(response).encode()
                self.send_response(200)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

        with ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server, tempfile.TemporaryDirectory() as spool:
            server.test = self
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                worker = Worker(Client(f"http://127.0.0.1:{server.server_port}", "test", "synthetic-token"), spool)

                def bot(context):
                    calls["handler"] += 1
                    self.assertEqual(context.operation_key, "stable-key")
                    return completed("FOUND", {"customer_reference": "synthetic"})

                with self.assertRaises(Exception):
                    worker.execute("run-1", "lookup@1", bot)
                # Recreate the process-side worker; the durable result spool survives it.
                recovered = Worker(worker.client, spool)
                self.assertEqual(recovered.deliver_pending()[0]["state"], "COMPLETED")
                self.assertEqual(calls["handler"], 1)
                self.assertEqual(calls["claims"], 1)
                self.assertEqual(calls["results"], 2)
            finally:
                server.shutdown()
                thread.join()

    def test_refuses_non_tls_remote_manager(self):
        with self.assertRaises(ValueError):
            Client("http://remote.example", "test", "token")

    def test_lost_cleanup_receipt_replays_evidence_without_releasing_twice(self):
        calls = {"handler": 0, "release": [], "teardown": 0, "committed": False}

        class Manager:
            def request(self, path, body):
                if path.endswith("/claim"):
                    return dict(assignment=dict(id="a", incarnation=body["incarnation"], operationKey="key"), input={}, checkpoint={}, resource="cbs")
                if path.endswith("/heartbeat"):
                    return {"control": "RUN"}
                if path.endswith("/result"):
                    return {"state": "COMPLETED" if calls["committed"] else "QUIESCING", "cleanupRequired": not calls["committed"]}
                calls["release"].append(body.copy())
                calls["committed"] = True
                if len(calls["release"]) == 1:
                    raise ConnectionError("Receipt lost after committed release")
                return {"state": "COMPLETED"}

        class Provider:
            def acquire(self): return object()
            def ensure_valid(self, session): pass
            def release(self, session): calls["teardown"] += 1

        with tempfile.TemporaryDirectory() as spool:
            client = Manager()
            worker = Worker(client, spool, resource_providers={"cbs": Provider()})
            def bot(context):
                calls["handler"] += 1
                return completed("DONE")
            with self.assertRaises(ConnectionError):
                worker.execute("run", "work@1", bot)
            recovered = Worker(client, spool)
            self.assertEqual(recovered.deliver_pending()[0]["state"], "COMPLETED")
            self.assertEqual(calls["handler"], 1)
            self.assertEqual(calls["teardown"], 1)
            self.assertEqual(calls["release"][0], calls["release"][1])
            self.assertTrue(calls["release"][1]["cleaned"])
