"""Check the GitHub 'latest' release for a newer plugin build.

CI publishes version.json next to DeckRemoteInput.zip:
  {"version": "0.2.17", "sha256": "<hex>", "zip": "<release url>", "commit": "<sha>"}
The frontend hands the zip URL and hash to Decky's own installer, which shows
its confirmation prompt and verifies the hash; nothing is installed here.
"""
import json
import os
import re
import ssl
import time
import urllib.request

REPO = "eretz-debug/deck-remote-input"
RELEASE_BASE = f"https://github.com/{REPO}/releases/download/latest/"
VERSION_URL = RELEASE_BASE + "version.json"
ZIP_URL = RELEASE_BASE + "DeckRemoteInput.zip"
CACHE_SECONDS = 10 * 60
_CA_FILES = ("/etc/ssl/certs/ca-certificates.crt", "/etc/ca-certificates/extracted/tls-ca-bundle.pem")
_SEMVER = re.compile(r"(\d+)\.(\d+)\.(\d+)")

_cache = {"time": 0.0, "data": None}


class UpdateError(Exception):
    pass


def parse_version(value):
    match = _SEMVER.fullmatch(value) if isinstance(value, str) else None
    if not match:
        raise UpdateError(f"잘못된 버전 형식: {value!r}")
    return tuple(int(x) for x in match.groups())


def _context():
    for path in _CA_FILES:
        if os.path.isfile(path):
            return ssl.create_default_context(cafile=path)
    return ssl.create_default_context()


def fetch_latest(timeout=10):
    request = urllib.request.Request(VERSION_URL, headers={
        "User-Agent": "deck-remote-input-updater", "Accept": "application/json", "Cache-Control": "no-cache"})
    try:
        with urllib.request.urlopen(request, timeout=timeout, context=_context()) as response:
            raw = response.read(64 * 1024)
    except Exception as exc:
        raise UpdateError(f"GitHub에 접속하지 못했습니다 ({type(exc).__name__})") from exc
    try:
        data = json.loads(raw.decode("utf-8"))
    except ValueError as exc:
        raise UpdateError("버전 정보를 읽지 못했습니다") from exc
    if not isinstance(data, dict):
        raise UpdateError("버전 정보 형식이 잘못되었습니다")
    parse_version(data.get("version"))
    digest = data.get("sha256")
    if not isinstance(digest, str) or not re.fullmatch(r"[0-9a-fA-F]{64}", digest):
        raise UpdateError("해시 정보가 없습니다")
    if data.get("zip") != ZIP_URL:
        raise UpdateError("예상하지 못한 다운로드 주소입니다")
    return {"version": data["version"], "sha256": digest.lower(), "zip": ZIP_URL,
            "commit": str(data.get("commit", ""))[:12]}


def check(current, force=False):
    now = time.time()
    if force or not _cache["data"] or now - _cache["time"] > CACHE_SECONDS:
        _cache["data"] = fetch_latest()
        _cache["time"] = now
    latest = _cache["data"]
    try:
        newer = parse_version(latest["version"]) > parse_version(current)
    except UpdateError:
        newer = True  # unknown local version (dev build): offer the release
    return {**latest, "current": current, "update_available": newer}
