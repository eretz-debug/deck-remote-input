import json
import os
import secrets
import socket
import threading

TOKEN_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"  # no 0/O/1/I

DEFAULTS = {
    "enabled": True,
    "port": 8765,
    "token": "",
    "method": "xtest",          # "xtest" (default) | "ydotool" (fallback)
    "open_chat": True,          # press Enter before pasting
    "auto_send": True,          # press Enter after pasting (app may override)
    "open_delay_ms": 150,
    "send_delay_ms": 100,
    "close_after_send": False,  # press Esc after sending (chat box stays open in some UIs)
    "close_delay_ms": 150,
    "restore_clipboard": True,
}
LIMITS = {"port": (1024, 65535), "open_delay_ms": (0, 2000), "send_delay_ms": (0, 2000), "close_delay_ms": (0, 2000)}


def new_token(length=8):
    return "".join(secrets.choice(TOKEN_ALPHABET) for _ in range(length))


class Settings:
    def __init__(self, directory):
        self.path = os.path.join(directory, "settings.json")
        self._lock = threading.Lock()
        self.data = dict(DEFAULTS)
        try:
            with open(self.path, encoding="utf-8") as f:
                stored = json.load(f)
            for key, value in stored.items():
                if key in DEFAULTS and type(value) is type(DEFAULTS[key]):
                    self.data[key] = value
        except (OSError, ValueError):
            pass
        if not self.data["token"]:
            self.data["token"] = new_token()
            self.save()

    def get(self):
        with self._lock:
            return dict(self.data)

    def set(self, key, value):
        if key not in DEFAULTS or key == "token":
            raise ValueError(f"unknown setting: {key}")
        expected = type(DEFAULTS[key])
        if expected is int and isinstance(value, float) and value.is_integer():
            value = int(value)
        if type(value) is not expected:
            raise ValueError(f"invalid value for {key}")
        if key == "method" and value not in ("xtest", "ydotool"):
            raise ValueError("invalid method")
        if key in LIMITS:
            low, high = LIMITS[key]
            if not low <= value <= high:
                raise ValueError(f"{key} must be between {low} and {high}")
        with self._lock:
            self.data[key] = value
        self.save()

    def reset(self):
        """Restore defaults but keep the pairing token so the phone stays connected."""
        with self._lock:
            token = self.data["token"]
            self.data = dict(DEFAULTS)
            self.data["token"] = token
        self.save()

    def regenerate_token(self):
        with self._lock:
            self.data["token"] = new_token()
        self.save()
        return self.data["token"]

    def save(self):
        os.makedirs(os.path.dirname(self.path), exist_ok=True)
        tmp = self.path + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(self.data, f, indent=2)
        os.chmod(tmp, 0o600)
        os.replace(tmp, self.path)


def local_ipv4_addresses():
    """Best-effort list of this device's LAN IPv4 addresses, primary first."""
    found = []
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("192.0.2.1", 9))  # no packet is sent for UDP connect
            found.append(s.getsockname()[0])
    except OSError:
        pass
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            addr = info[4][0]
            if addr not in found and not addr.startswith("127."):
                found.append(addr)
    except OSError:
        pass
    return found
