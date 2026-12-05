"""Local-network TLS gateway for AI Atelier Windows."""
import argparse
import base64
from datetime import datetime, timedelta, timezone
import hashlib
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler, HTTPServer
import ipaddress
import json
from pathlib import Path
import re
import secrets
from socketserver import ThreadingMixIn
import sqlite3
import ssl
import struct
import threading
import time

MAX_INPUT = 20 * 1024 * 1024
MAX_RESULT = 80 * 1024 * 1024
PNG = b"\x89PNG\r\n\x1a\n"
OUTPUT = re.compile(r"workspace/outputs/(enhance/[A-Za-z0-9_-]+/(?:result_seed_0|comparison)\.png)")
TERMINAL = {"completed", "cancelled", "failed"}


class RequestError(Exception):
    def __init__(self, status, code):
        self.status, self.code = status, code


def digest(value):
    return hashlib.sha256(value.encode("ascii")).hexdigest()


class Desktop:
    def __init__(self, port):
        self.port = port

    def call(self, path, body=None, timeout=8, binary=False):
        connection = HTTPConnection("127.0.0.1", self.port, timeout=timeout)
        try:
            data = None if body is None else json.dumps(body)
            connection.request("GET" if data is None else "POST", path, data,
                               {"Content-Type": "application/json"} if data is not None else {})
            response = connection.getresponse()
            limit = MAX_RESULT if binary else 1024 * 1024
            payload = response.read(limit + 1)
            if response.status not in (200, 201) and (binary or response.status != 400):
                raise OSError("Desktop request failed")
            if len(payload) > limit:
                raise OSError("Desktop response exceeded limit")
            return payload if binary else json.loads(payload)
        finally:
            connection.close()

    def capabilities(self):
        try:
            data = self.call("/api/enhance-config")
            return {"serviceReady": data.get("serviceReady") is True, "modelReady": data.get("modelReady") is True}
        except (OSError, ValueError):
            return {"serviceReady": False, "modelReady": False}


class Bridge:
    def __init__(self, directory, desktop, pairing_code):
        self.directory, self.desktop = directory, desktop
        self.directory.mkdir(parents=True, exist_ok=True)
        self.pairing_code = pairing_code
        self.pairing_deadline = time.monotonic() + 300
        self.pairing_lock = threading.Lock()
        self.wake = threading.Event()
        self.stop = threading.Event()
        with self.connect() as db:
            db.executescript("""
                PRAGMA journal_mode=WAL;
                CREATE TABLE IF NOT EXISTS devices (token TEXT PRIMARY KEY);
                CREATE TABLE IF NOT EXISTS jobs (
                  owner TEXT NOT NULL, id TEXT NOT NULL, remote TEXT UNIQUE NOT NULL,
                  status TEXT NOT NULL, image BLOB, checksum TEXT NOT NULL, source TEXT,
                  result TEXT, comparison TEXT, error TEXT, stage TEXT,
                  PRIMARY KEY (owner, id)
                );
            """)

    def connect(self):
        return closing_transaction(self.directory / "bridge.sqlite3")

    def pair(self, code):
        with self.pairing_lock:
            if not self.pairing_code or time.monotonic() > self.pairing_deadline or not secrets.compare_digest(
                self.pairing_code.encode("ascii"), code.encode("utf-8")
            ):
                raise RequestError(403, "pairing_rejected")
            token = secrets.token_urlsafe(32)
            with self.connect() as db:
                db.execute("INSERT INTO devices VALUES (?)", (digest(token),))
            self.pairing_code = None
            return {"token": token}

    def owner(self, token):
        if not re.fullmatch(r"[A-Za-z0-9_-]{43}", token):
            raise RequestError(401, "unauthorized")
        owner = digest(token)
        with self.connect() as db:
            if not db.execute("SELECT 1 FROM devices WHERE token=?", (owner,)).fetchone():
                raise RequestError(401, "unauthorized")
        return owner

    def revoke(self, owner=None):
        with self.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            if owner:
                db.execute("DELETE FROM devices WHERE token=?", (owner,))
                db.execute("UPDATE jobs SET status='cancelled', image=NULL WHERE owner=? AND status='queued'", (owner,))
            else:
                db.execute("DELETE FROM devices")
                db.execute("UPDATE jobs SET status='cancelled', image=NULL WHERE status='queued'")

    def submit(self, owner, job, image):
        if len(image) < 24 or image[:16] != PNG + b"\0\0\0\rIHDR":
            raise RequestError(400, "invalid_image")
        width, height = struct.unpack(">II", image[16:24])
        if not width or not height or max(width, height) > 4096 or width * height > 4194304:
            raise RequestError(400, "invalid_dimensions")
        checksum = hashlib.sha256(image).hexdigest()
        with self.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            if not db.execute("SELECT 1 FROM devices WHERE token=?", (owner,)).fetchone():
                raise RequestError(401, "unauthorized")
            prior = db.execute("SELECT checksum FROM jobs WHERE owner=? AND id=?", (owner, job)).fetchone()
            if prior:
                if prior["checksum"] != checksum:
                    raise RequestError(409, "id_conflict")
                return
            count = db.execute("SELECT count(*) FROM jobs WHERE status IN ('queued','running','cancelling')").fetchone()[0]
            if count >= 8:
                raise RequestError(429, "queue_full")
            remote = "mobile-" + secrets.token_hex(16)
            db.execute("INSERT INTO jobs (owner,id,remote,status,image,checksum) VALUES (?,?,?,'queued',?,?)",
                       (owner, job, remote, image, checksum))
        self.wake.set()

    def row(self, owner, job):
        with self.connect() as db:
            row = db.execute("SELECT owner,id,remote,status,source,result,comparison,error,stage FROM jobs WHERE owner=? AND id=?",
                             (owner, job)).fetchone()
        if row is None:
            raise RequestError(404, "job_not_found")
        return row

    def status(self, owner, job):
        row = self.row(owner, job)
        if row["status"] in ("running", "cancelling"):
            try:
                state = self.desktop.call("/api/job-status", {"jobId": row["remote"]}, timeout=3)
                self.observe(row, state)
            except (OSError, ValueError):
                pass
            row = self.row(owner, job)
        return {key: row[key] for key in ("id", "status", "stage", "error")}

    def cancel(self, owner, job):
        row = self.row(owner, job)
        if row["status"] in TERMINAL:
            return self.status(owner, job)
        with self.connect() as db:
            queued = db.execute("UPDATE jobs SET status='cancelled',image=NULL WHERE owner=? AND id=? AND status='queued'",
                                (owner, job)).rowcount
            if not queued:
                db.execute("UPDATE jobs SET status='cancelling' WHERE owner=? AND id=? AND status='running'",
                           (owner, job))
        if not queued:
            self.request_cancel(row)
        return self.status(owner, job)

    def request_cancel(self, row):
        try:
            self.desktop.call("/api/cancel-job", {"jobId": row["remote"]}, timeout=3)
        except (OSError, ValueError):
            pass

    def material(self, owner, job, variant):
        row = self.row(owner, job)
        path = OUTPUT.fullmatch(row[variant] or "")
        if row["status"] != "completed" or not path:
            raise RequestError(404, "result_not_available")
        return self.desktop.call("/outputs/" + path[1], binary=True, timeout=20)

    def observe(self, row, state):
        status = state.get("status")
        results = state.get("results") or []
        if status == "completed" or (state.get("ok") is True and results):
            item = results[0] if results else {}
            result, comparison = item.get("file"), item.get("comparisonFile")
            if all(isinstance(v, str) and OUTPUT.fullmatch(v) for v in (result, comparison)):
                self.finish(row, "completed", result=result, comparison=comparison)
            else:
                self.finish(row, "failed", error="missing_result")
        elif status == "cancelled":
            self.finish(row, "cancelled")
        elif status in ("failed", "interrupted"):
            self.finish(row, "failed", error="desktop_failed")
        elif status in ("running", "queued", "cancelling"):
            with self.connect() as db:
                db.execute("UPDATE jobs SET stage=? WHERE remote=?",
                           (str(state.get("stage") or "")[:80], row["remote"]))

    def finish(self, row, status, result=None, comparison=None, error=None):
        with self.connect() as db:
            db.execute("UPDATE jobs SET status=?,image=NULL,result=?,comparison=?,error=? WHERE remote=? "
                       "AND status NOT IN ('completed','cancelled','failed')",
                       (status, result, comparison, error, row["remote"]))

    def worker(self):
        while not self.stop.is_set():
            self.wake.clear()
            try:
                self.process_one()
            except (OSError, ValueError, sqlite3.Error):
                pass
            self.wake.wait(2)

    def process_one(self):
        with self.connect() as db:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute("SELECT * FROM jobs WHERE status IN ('running','cancelling','queued') "
                             "ORDER BY status='queued', rowid LIMIT 1").fetchone()
            if not row:
                return
            fresh = row["status"] == "queued"
            if fresh:
                db.execute("UPDATE jobs SET status='running' WHERE remote=?", (row["remote"],))

        if not fresh:
            state = self.desktop.call("/api/job-status", {"jobId": row["remote"]})
            self.observe(row, state)
            if state.get("status") in ("running", "queued", "cancelling") and row["status"] == "cancelling":
                self.request_cancel(row)
            if state.get("status") in ("running", "queued", "cancelling", "completed", "cancelled", "failed", "interrupted"):
                return
            if row["status"] == "cancelling":
                self.finish(row, "cancelled")
                return

        if not all(self.desktop.capabilities().values()):
            if fresh:
                self.finish(row, "failed", error="model_unavailable")
            return
        source = row["source"]
        if not source:
            encoded = base64.b64encode(row["image"]).decode("ascii")
            upload = self.desktop.call("/api/images/upload", {"name": row["remote"] + ".png",
                                                              "data": "data:image/png;base64," + encoded}, timeout=30)
            source = upload.get("image", {}).get("id")
            if not upload.get("ok") or not source:
                self.finish(row, "failed", error="invalid_image")
                return
            with self.connect() as db:
                db.execute("UPDATE jobs SET source=?, image=NULL WHERE remote=?", (source, row["remote"]))
        if self.row(row["owner"], row["id"])["status"] == "cancelling":
            self.finish(row, "cancelled")
            return
        result = self.desktop.call("/api/enhance", {"sampleId": source, "jobId": row["remote"], "method": "ai2x"},
                                   timeout=600)
        self.observe(row, result)
        if result.get("ok") is False and not result.get("status"):
            state = self.desktop.call("/api/job-status", {"jobId": row["remote"]})
            self.observe(row, state)
            if state.get("status") not in ("queued", "running", "cancelling"):
                self.finish(row, "failed", error="desktop_failed")


class closing_transaction:
    def __init__(self, path):
        self.db = sqlite3.connect(path, timeout=8)
        self.db.row_factory = sqlite3.Row

    def __enter__(self):
        return self.db.__enter__()

    def __exit__(self, *exc):
        try:
            return self.db.__exit__(*exc)
        finally:
            self.db.close()


class Handler(BaseHTTPRequestHandler):
    def setup(self):
        self.request.settimeout(12)
        super().setup()

    def log_message(self, *_):
        pass

    def do_GET(self):
        self.dispatch()

    def do_POST(self):
        self.dispatch()

    def do_PUT(self):
        self.dispatch()

    def do_DELETE(self):
        self.dispatch()

    def body(self, limit):
        try:
            size = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            raise RequestError(400, "invalid_length")
        if not 0 < size <= limit:
            raise RequestError(413, "invalid_length")
        data = self.rfile.read(size)
        if len(data) != size:
            raise RequestError(400, "incomplete_upload")
        return data

    def reply(self, status, body, mime="application/json"):
        data = json.dumps(body).encode() if mime == "application/json" else body
        self.send_response(status)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def dispatch(self):
        bridge = self.server.bridge
        try:
            if self.path == "/v1/pair" and self.command == "POST":
                code = json.loads(self.body(2048)).get("code", "")
                if not isinstance(code, str):
                    raise RequestError(400, "invalid_request")
                return self.reply(200, bridge.pair(code))
            owner = bridge.owner(self.headers.get("Authorization", "").removeprefix("Bearer "))
            if self.path == "/v1/session" and self.command == "DELETE":
                bridge.revoke(owner)
                return self.reply(200, {"ok": True})
            if self.path == "/v1/capabilities" and self.command == "GET":
                return self.reply(200, bridge.desktop.capabilities())
            match = re.fullmatch(r"/v1/jobs/([0-9a-f]{32})(?:/(cancel|result|comparison))?", self.path)
            if match:
                job, variant = match.groups()
                if self.command == "PUT" and not variant:
                    if self.headers.get("Content-Type") != "image/png":
                        raise RequestError(415, "invalid_image")
                    bridge.submit(owner, job, self.body(MAX_INPUT))
                    return self.reply(202, bridge.status(owner, job))
                if self.command == "POST" and variant == "cancel":
                    return self.reply(200, bridge.cancel(owner, job))
                if self.command == "GET":
                    if variant in ("result", "comparison"):
                        return self.reply(200, bridge.material(owner, job, variant), "image/png")
                    if not variant:
                        return self.reply(200, bridge.status(owner, job))
            raise RequestError(404, "not_found")
        except RequestError as error:
            self.reply(error.status, {"error": error.code})
        except (ValueError, AttributeError):
            self.reply(400, {"error": "invalid_request"})
        except (BrokenPipeError, ConnectionResetError):
            return
        except (OSError, sqlite3.Error):
            self.reply(503, {"error": "desktop_unavailable"})


class Server(ThreadingMixIn, HTTPServer):
    daemon_threads = True
    request_queue_size = 16

    def __init__(self, address, bridge, tls):
        self.bridge, self.tls = bridge, tls
        self.slots = threading.BoundedSemaphore(12)
        super().__init__(address, Handler)

    def process_request(self, request, client_address):
        if not self.slots.acquire(blocking=False):
            self.close_request(request)
            return
        try:
            super().process_request(request, client_address)
        except Exception:
            self.slots.release()
            raise

    def process_request_thread(self, request, client_address):
        try:
            request.settimeout(5)
            with self.tls.wrap_socket(request, server_side=True) as connection:
                self.finish_request(connection, client_address)
        except (OSError, ssl.SSLError):
            pass
        finally:
            self.shutdown_request(request)
            self.slots.release()


def certificate(directory, address):
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
    from cryptography.x509.oid import NameOID

    cert_file = directory / ("certificate-" + str(address) + ".pem")
    key_file = directory / ("key-" + str(address) + ".pem")
    now = datetime.now(timezone.utc)
    if not cert_file.exists() or not key_file.exists() or (
        x509.load_pem_x509_certificate(cert_file.read_bytes()).not_valid_after_utc <= now
    ):
        key = ec.generate_private_key(ec.SECP256R1())
        name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "AI Atelier Mobile")])
        cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
                .serial_number(x509.random_serial_number()).not_valid_before(now - timedelta(minutes=5))
                .not_valid_after(now + timedelta(days=365))
                .add_extension(x509.SubjectAlternativeName([x509.IPAddress(address)]), critical=False)
                .sign(key, hashes.SHA256()))
        key_file.write_bytes(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                               serialization.NoEncryption()))
        cert_file.write_bytes(cert.public_bytes(serialization.Encoding.PEM))
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.minimum_version = ssl.TLSVersion.TLSv1_2
    tls.load_cert_chain(cert_file, key_file)
    pin = hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert_file.read_text("ascii"))).hexdigest()
    return tls, pin


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bind", required=True, help="IPv4 address of the Windows LAN adapter")
    parser.add_argument("--port", default=7443, type=int)
    parser.add_argument("--desktop-port", default=7860, type=int)
    parser.add_argument("--data", default=Path.home() / "AppData/Local/AIAtelier/MobileBridge", type=Path)
    parser.add_argument("--pair", action="store_true", help="Authorize one pairing using a short-lived code")
    parser.add_argument("--revoke-all", action="store_true")
    args = parser.parse_args()
    address = ipaddress.IPv4Address(args.bind)
    if not (address.is_private and not (address.is_unspecified or address.is_link_local)):
        parser.error("use a private LAN IPv4 address or loopback for testing")
    code = secrets.token_urlsafe(24) if args.pair else None
    bridge = Bridge(args.data, Desktop(args.desktop_port), code)
    if args.revoke_all:
        bridge.revoke()
        print("Mobile sessions revoked.", flush=True)
        return
    tls, pin = certificate(args.data, address)
    with Server((str(address), args.port), bridge, tls) as server:
        print(f"AI Atelier bridge: https://{address}:{args.port}", flush=True)
        if code:
            invite = f"https://{address}:{args.port}#{pin}.{code}"
            print(invite, flush=True)
            try:
                import qrcode
                qr = qrcode.QRCode(border=2)
                qr.add_data(invite)
                qr.print_ascii(invert=True)
            except ImportError:
                pass
        thread = threading.Thread(target=bridge.worker, daemon=True)
        thread.start()
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            bridge.stop.set()
            bridge.wake.set()


if __name__ == "__main__":
    main()
