"""Small LAN HTTP API that the Android app talks to.

  GET  /api/ping   -> {"ok": true, "app": ..., "version": ..., "auth": bool}
  POST /api/send   -> body {"text": "...", "open": bool?, "send": bool?, "close": bool?,
                              "multiline": bool? (keep line breaks, e.g. macros)}
                      header "Authorization: Bearer <token>"

Only private / link-local / loopback clients are accepted. Text is never logged.
"""
import hmac
import ipaddress
import json
import logging
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from .injector import InjectionError

logger = logging.getLogger("dri.server")
APP_ID = "deck-remote-input"
MAX_BODY = 8192


def _allowed_client(host):
    try:
        ip = ipaddress.ip_address(host)
    except ValueError:
        return False
    if ip.version == 6 and ip.ipv4_mapped:
        ip = ip.ipv4_mapped
    return ip.is_private or ip.is_loopback or ip.is_link_local


class RemoteServer:
    def __init__(self, version, get_settings, inject):
        """get_settings() -> dict; inject(text, open_chat, send, close, multiline) -> chars."""
        self.version = version
        self.get_settings = get_settings
        self.inject = inject
        self.httpd = None
        self.thread = None
        self.error = None
        self.last = None  # {"time", "ok", "chars", "error", "client"}
        self.port = None

    # ------------------------------------------------------------ lifecycle
    def start(self, port):
        self.stop()
        server = self

        class Handler(BaseHTTPRequestHandler):
            server_version = "DeckRemoteInput"
            protocol_version = "HTTP/1.1"

            def log_message(self, fmt, *args):  # keep request lines out of logs
                pass

            def _reply(self, status, body):
                data = json.dumps(body, ensure_ascii=False).encode("utf-8")
                self.send_response(status)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(data)))
                self.send_header("Connection", "close")
                self.end_headers()
                self.wfile.write(data)

            def _authorized(self, body=None):
                token = server.get_settings().get("token", "")
                header = self.headers.get("Authorization", "")
                given = header[7:].strip() if header.lower().startswith("bearer ") else ""
                if not given and isinstance(body, dict):
                    given = str(body.get("token", ""))
                return bool(token) and hmac.compare_digest(given.upper(), token.upper())

            def _check_client(self):
                if not _allowed_client(self.client_address[0]):
                    self._reply(403, {"ok": False, "error": "forbidden", "message": "내부 네트워크에서만 접속할 수 있습니다."})
                    return False
                return True

            def do_GET(self):
                if not self._check_client():
                    return
                if self.path.split("?")[0] in ("/api/ping", "/"):
                    s = server.get_settings()
                    self._reply(200, {"ok": True, "app": APP_ID, "version": server.version,
                                      "enabled": bool(s.get("enabled", True)), "auth": self._authorized()})
                else:
                    self._reply(404, {"ok": False, "error": "not_found"})

            def do_POST(self):
                if not self._check_client():
                    return
                if self.path.split("?")[0] != "/api/send":
                    self._reply(404, {"ok": False, "error": "not_found"})
                    return
                try:
                    length = int(self.headers.get("Content-Length", "0"))
                except ValueError:
                    length = -1
                if not 0 < length <= MAX_BODY:
                    self._reply(413 if length > MAX_BODY else 400, {"ok": False, "error": "invalid_body"})
                    return
                try:
                    body = json.loads(self.rfile.read(length).decode("utf-8"))
                    if not isinstance(body, dict):
                        raise ValueError
                except (ValueError, UnicodeDecodeError):
                    self._reply(400, {"ok": False, "error": "invalid_json"})
                    return
                if not self._authorized(body):
                    self._reply(401, {"ok": False, "error": "unauthorized", "message": "연결 코드가 맞지 않습니다."})
                    return
                settings = server.get_settings()
                if not settings.get("enabled", True):
                    self._reply(503, {"ok": False, "error": "disabled", "message": "스팀덱 플러그인이 꺼져 있습니다."})
                    return
                open_chat = body.get("open", settings.get("open_chat", True))
                send = body.get("send", settings.get("auto_send", True))
                close = body.get("close")  # None -> plugin setting
                multiline = bool(body.get("multiline", False))
                record = {"time": time.time(), "client": self.client_address[0]}
                try:
                    chars = server.inject(body.get("text"), bool(open_chat), bool(send),
                                          None if close is None else bool(close), multiline)
                    record.update(ok=True, chars=chars)
                    server.last = record
                    self._reply(200, {"ok": True, "chars": chars})
                except InjectionError as exc:
                    record.update(ok=False, error=exc.code)
                    server.last = record
                    status = 400 if exc.code in ("invalid_text", "too_long") else 500
                    self._reply(status, {"ok": False, "error": exc.code, "message": str(exc)})
                except Exception as exc:  # pragma: no cover - defensive
                    logger.exception("Injection failed")
                    record.update(ok=False, error="internal")
                    server.last = record
                    self._reply(500, {"ok": False, "error": "internal", "message": type(exc).__name__})

        try:
            self.httpd = ThreadingHTTPServer(("0.0.0.0", int(port)), Handler)
        except OSError as exc:
            self.error = f"포트 {port}를 열 수 없습니다: {exc.strerror or exc}"
            logger.error(self.error)
            self.httpd = None
            return False
        self.httpd.daemon_threads = True
        self.port = int(port)
        self.error = None
        self.thread = threading.Thread(target=self.httpd.serve_forever, name="dri-http", daemon=True)
        self.thread.start()
        logger.info("Listening on port %s", port)
        return True

    def stop(self):
        httpd, self.httpd = self.httpd, None
        if httpd:
            httpd.shutdown()
            httpd.server_close()
        if self.thread:
            self.thread.join(timeout=2)
            self.thread = None

    @property
    def running(self):
        return self.httpd is not None
