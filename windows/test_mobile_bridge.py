import http.client
import ipaddress
import json
from pathlib import Path
import ssl
import struct
import sys
import tempfile
import threading
import unittest

from mobile_bridge import Bridge, PNG, Server, certificate


class DesktopFixture:
    def __init__(self):
        self.jobs = {}
        self.enqueued = 0

    def capabilities(self):
        return {"serviceReady": True, "modelReady": True}

    def call(self, path, body=None, **kwargs):
        if path == "/api/images/upload":
            return {"ok": True, "image": {"id": "uploads/mobile.png"}}
        if path == "/api/job-status":
            return self.jobs.get(body["jobId"], {"status": "unknown"})
        if path == "/api/cancel-job":
            self.jobs[body["jobId"]] = {"status": "cancelled"}
            return self.jobs[body["jobId"]]
        if path == "/api/enhance":
            self.enqueued += 1
            result = {"ok": True, "status": "completed", "results": [{
                "file": "workspace/outputs/enhance/sample/result_seed_0.png",
                "comparisonFile": "workspace/outputs/enhance/sample/comparison.png",
            }]}
            self.jobs[body["jobId"]] = result
            return result
        if path.startswith("/outputs/enhance/sample/"):
            return PNG
        raise AssertionError(path)


class BridgeTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.folder = Path(self.temp.name)
        self.desktop = DesktopFixture()
        self.bridge = Bridge(self.folder, self.desktop, "pair-code")
        tls, self.pin = certificate(self.folder, ipaddress.IPv4Address("127.0.0.1"))
        self.server = Server(("127.0.0.1", 0), self.bridge, tls)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        self.trust = ssl.create_default_context(cafile=str(self.folder / "certificate-127.0.0.1.pem"))
        self.input = PNG + b"\x00\x00\x00\x0dIHDR" + struct.pack(">II", 96, 64)
        self.job = "/v1/jobs/" + "1" * 32

    def call(self, method, path, token=None, body=None, png=False):
        client = http.client.HTTPSConnection("127.0.0.1", self.server.server_port, context=self.trust, timeout=5)
        headers = {"Content-Type": "image/png" if png else "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        try:
            client.request(method, path, body if png or body is None else json.dumps(body), headers)
            response = client.getresponse()
            payload = response.read()
            return response.status, payload if response.getheader("Content-Type") == "image/png" else json.loads(payload)
        finally:
            client.close()

    def pair(self):
        status, value = self.call("POST", "/v1/pair", body={"code": "pair-code"})
        self.assertEqual(200, status)
        return value["token"]

    def test_authorization_replay_restart_and_results(self):
        self.assertEqual(401, self.call("GET", "/v1/capabilities")[0])
        token = self.pair()
        self.assertEqual(403, self.call("POST", "/v1/pair", body={"code": "pair-code"})[0])
        self.assertTrue(self.call("GET", "/v1/capabilities", token)[1]["modelReady"])
        self.assertEqual(202, self.call("PUT", self.job, token, self.input, True)[0])
        self.assertEqual(202, self.call("PUT", self.job, token, self.input, True)[0])
        self.assertEqual(409, self.call("PUT", self.job, token, self.input + b"x", True)[0])
        restarted = Bridge(self.folder, self.desktop, None)
        restarted.process_one()
        self.assertEqual(1, self.desktop.enqueued)
        self.assertEqual("completed", self.call("GET", self.job, token)[1]["status"])
        self.assertEqual((200, PNG), self.call("GET", self.job + "/result", token))
        self.assertEqual((200, PNG), self.call("GET", self.job + "/comparison", token))
        self.bridge.pairing_code = "pair-code"
        other = self.pair()
        self.assertEqual(404, self.call("GET", self.job + "/result", other)[0])
        self.assertEqual(200, self.call("DELETE", "/v1/session", token)[0])
        self.assertEqual(401, self.call("GET", self.job, token)[0])

    def test_queued_cancel_and_invalid_png(self):
        token = self.pair()
        self.assertEqual(400, self.call("PUT", self.job, token, b"fake", True)[0])
        self.assertEqual(202, self.call("PUT", self.job, token, self.input, True)[0])
        self.assertEqual("cancelled", self.call("POST", self.job + "/cancel", token)[1]["status"])
        self.bridge.process_one()
        self.assertEqual(0, self.desktop.enqueued)


def fixture(directory):
    directory = Path(directory)
    code = "fixture" + "0" * 25
    bridge = Bridge(directory, DesktopFixture(), code)
    tls, pin = certificate(directory, ipaddress.IPv4Address("127.0.0.1"))
    with Server(("127.0.0.1", 17443), bridge, tls) as server:
        threading.Thread(target=bridge.worker, daemon=True).start()
        print(f"https://127.0.0.1:17443#{pin}.{code}", flush=True)
        server.serve_forever()


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "--fixture":
        fixture(sys.argv[2])
    else:
        unittest.main()
