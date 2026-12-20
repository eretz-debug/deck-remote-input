"""Paste UTF-8 text (including Korean) into the focused Gaming Mode game.

Approach (validated with tools/probe.sh on a Steam Deck running WoW):
  1. put the text on the X11 CLIPBOARD with xclip, as the desktop user
  2. optionally press Enter to open chat
  3. press Ctrl+V
  4. optionally press Enter to send
  5. restore the previous plain-text clipboard

Keys are sent with XTEST (default, no root needed) or ydotool (fallback,
needs root for /dev/uinput). The clipboard/key approach follows Decktation
(MIT, https://github.com/silverfoxy/decktation).

The text itself is never logged.
"""

import logging
import os
import pwd
import shutil
import subprocess
import sys
import threading
import time

logger = logging.getLogger("dri.injector")

MAX_CHARS = 255  # WoW chat edit box limit
MAX_MULTILINE_CHARS = 1000  # e.g. WoW macros (the game itself caps a macro at 255)
YDOTOOL_SOCKET = "/tmp/dri-ydotool.sock"
DECKTATION_BIN = "homebrew/plugins/decktation/bin"
_TEXT_TARGETS = {b"UTF8_STRING", b"STRING", b"TEXT", b"text/plain", b"text/plain;charset=utf-8"}
_YDOTOOL_KEYS = {
    "enter": ["28:1", "28:0"],
    "esc": ["1:1", "1:0"],
    "paste": ["29:1", "47:1", "47:0", "29:0"],
}


class InjectionError(Exception):
    def __init__(self, code, message, inserted=False):
        super().__init__(message)
        self.code = code
        self.inserted = inserted


def normalize_text(text, multiline=False):
    """Return paste-ready text or raise InjectionError.

    Chat (multiline=False): one line, newlines become spaces, max 255 chars.
    Multiline (macro editor etc.): keeps line breaks, max MAX_MULTILINE_CHARS.
    """
    if not isinstance(text, str):
        raise InjectionError("invalid_text", "텍스트가 없습니다.")
    text = text.replace("\r\n", "\n").replace("\r", "\n")
    if multiline:
        text = "\n".join(line.rstrip() for line in text.split("\n")).strip("\n")
        limit = MAX_MULTILINE_CHARS
    else:
        text = " ".join(text.split("\n")).strip()
        limit = MAX_CHARS
    if not text.strip():
        raise InjectionError("invalid_text", "빈 텍스트입니다.")
    if len(text) > limit:
        raise InjectionError("too_long", f"{limit}자를 넘을 수 없습니다.")
    return text


class Injector:
    def __init__(self, plugin_dir, user_home=None):
        self.plugin_dir = plugin_dir
        self.user_home = user_home or os.environ.get("DECKY_USER_HOME") or "/home/deck"
        self._lock = threading.Lock()
        self._ydotoold = None

    # ------------------------------------------------------------------ env
    def _account(self):
        if os.geteuid() != 0:
            return pwd.getpwuid(os.geteuid())
        for path in (self.user_home, "/home/deck"):
            try:
                uid = os.stat(path).st_uid
                if uid != 0:
                    return pwd.getpwuid(uid)
            except (OSError, KeyError):
                pass
        return pwd.getpwuid(1000)

    def session_env(self):
        """Environment for helpers that talk to the Gaming Mode X server."""
        account = self._account()
        env = {k: v for k, v in os.environ.items()
               if not k.startswith(("_PYI_", "PYTHON", "_MEI")) and k != "LD_LIBRARY_PATH"}
        # Decky's PyInstaller runtime overrides LD_LIBRARY_PATH; restore the original.
        original = env.pop("LD_LIBRARY_PATH_ORIG", None)
        if original:
            env["LD_LIBRARY_PATH"] = original
        runtime = f"/run/user/{account.pw_uid}"
        env.update(XDG_RUNTIME_DIR=runtime, HOME=account.pw_dir,
                   USER=account.pw_name, LOGNAME=account.pw_name)
        if os.environ.get("DRI_DISPLAY"):
            env["DISPLAY"] = os.environ["DRI_DISPLAY"]
        elif os.path.exists(os.path.join(runtime, "gamescope-0")) and os.path.exists("/tmp/.X11-unix/X1"):
            env["DISPLAY"] = ":1"
        elif not env.get("DISPLAY"):
            env["DISPLAY"] = ":0"
        return env, account

    def _identity(self, account):
        if os.geteuid() != 0:
            return {}
        return {"user": account.pw_uid, "group": account.pw_gid, "extra_groups": []}

    # ---------------------------------------------------------------- tools
    def find_tool(self, name):
        candidates = [
            os.path.join(self.plugin_dir, "bin", name),
            os.path.join(self.user_home, DECKTATION_BIN, name),
        ]
        for path in candidates:
            if os.path.isfile(path) and os.access(path, os.X_OK):
                return path
        return shutil.which(name)

    def system_python(self):
        for path in ("/usr/bin/python3", shutil.which("python3")):
            if path and os.path.isfile(path):
                return path
        return None

    def tools(self):
        return {
            "xclip": self.find_tool("xclip"),
            "python": self.system_python(),
            "ydotool": self.find_tool("ydotool"),
            "ydotoold": self.find_tool("ydotoold"),
        }

    # ------------------------------------------------------------ clipboard
    def _clip(self, xclip, env, ident, mode, data=None, target=None):
        args = [xclip, "-selection", "clipboard", mode]
        if target:
            args += ["-target", target]
        if mode == "-in":
            # xclip forks a child that keeps serving the selection; do not
            # attach pipes it could inherit, or run() would wait for it.
            result = subprocess.run(args, input=data, stdout=subprocess.DEVNULL,
                                    stderr=subprocess.DEVNULL, env=env, timeout=3, **ident)
        else:
            result = subprocess.run(args, capture_output=True, env=env, timeout=3, **ident)
        if result.returncode != 0:
            raise InjectionError("clipboard", "클립보드에 접근하지 못했습니다.")
        return result.stdout

    def _backup(self, xclip, env, ident):
        try:
            targets = set(self._clip(xclip, env, ident, "-out", target="TARGETS").splitlines())
            if targets & _TEXT_TARGETS:
                return self._clip(xclip, env, ident, "-out")
        except Exception:
            pass
        return None

    # ----------------------------------------------------------------- keys
    def _xtest(self, env, ident, steps):
        python = self.system_python()
        if not python:
            raise InjectionError("no_python", "시스템 python3를 찾지 못했습니다.")
        helper = os.path.join(os.path.dirname(os.path.abspath(__file__)), "xtest_keys.py")
        timeout = 5 + sum(int(s[6:]) for s in steps if s.startswith("sleep:")) / 1000
        result = subprocess.run([python, "-I", helper, *steps], capture_output=True, text=True,
                                env=env, timeout=timeout, **ident)
        if result.returncode != 0:
            detail = (result.stderr or result.stdout).strip().splitlines()[-1:] or [""]
            raise InjectionError("keys", f"XTEST 키 입력 실패: {detail[0]}")

    def ensure_ydotoold(self):
        if self._ydotoold and self._ydotoold.poll() is None and os.path.exists(YDOTOOL_SOCKET):
            return
        if os.geteuid() != 0:
            raise InjectionError("ydotool", "ydotool 방식은 root 권한이 필요합니다.")
        daemon = self.find_tool("ydotoold")
        if not daemon:
            raise InjectionError("ydotool", "ydotoold를 찾지 못했습니다.")
        self.stop_ydotoold()
        self._ydotoold = subprocess.Popen(
            [daemon, "--socket-path", YDOTOOL_SOCKET, "--socket-perm", "0600"],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        for _ in range(50):
            if os.path.exists(YDOTOOL_SOCKET):
                time.sleep(0.5)  # let gamescope pick up the new virtual keyboard
                return
            if self._ydotoold.poll() is not None:
                break
            time.sleep(0.1)
        self.stop_ydotoold()
        raise InjectionError("ydotool", "ydotoold를 시작하지 못했습니다.")

    def stop_ydotoold(self):
        process, self._ydotoold = self._ydotoold, None
        if process and process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=2)
            except subprocess.TimeoutExpired:
                process.kill()
        try:
            os.unlink(YDOTOOL_SOCKET)
        except FileNotFoundError:
            pass
        except OSError as exc:
            logger.warning("Could not remove ydotool socket: %s", exc)

    def _ydotool(self, steps):
        self.ensure_ydotoold()
        tool = self.find_tool("ydotool")
        if not tool:
            raise InjectionError("ydotool", "ydotool을 찾지 못했습니다.")
        env = dict(os.environ, YDOTOOL_SOCKET=YDOTOOL_SOCKET)
        env.pop("LD_LIBRARY_PATH", None)
        for step in steps:
            if step.startswith("sleep:"):
                time.sleep(int(step[6:]) / 1000)
                continue
            result = subprocess.run([tool, "key", *_YDOTOOL_KEYS[step]], capture_output=True, env=env, timeout=3)
            if result.returncode != 0:
                raise InjectionError("keys", f"ydotool 키 입력 실패 ({step})")

    # ----------------------------------------------------------------- main
    def inject(self, text, method="xtest", open_chat=True, send=True,
               open_delay_ms=150, send_delay_ms=100, restore_clipboard=True,
               close_after_send=False, close_delay_ms=150, multiline=False):
        text = normalize_text(text, multiline)
        if not self._lock.acquire(timeout=10):
            raise InjectionError("busy", "이전 입력이 아직 처리 중입니다.")
        try:
            env, account = self.session_env()
            ident = self._identity(account)
            xclip = self.find_tool("xclip")
            if not xclip:
                raise InjectionError("no_xclip", "xclip을 찾지 못했습니다.")

            previous = self._backup(xclip, env, ident) if restore_clipboard else None
            payload = text.encode("utf-8")
            self._clip(xclip, env, ident, "-in", payload)

            steps = []
            if open_chat:
                steps += ["enter", f"sleep:{int(open_delay_ms)}"]
            steps.append("paste")
            if send:
                steps += [f"sleep:{int(send_delay_ms)}", "enter"]
                if close_after_send:
                    # Only after a send: Esc on a closed chat box would open the game menu.
                    steps += [f"sleep:{int(close_delay_ms)}", "esc"]
            try:
                if method == "ydotool":
                    self._ydotool(steps)
                else:
                    self._xtest(env, ident, steps)
            finally:
                # Proton may read the clipboard asynchronously after Ctrl+V.
                time.sleep(0.3)
                if previous is not None:
                    try:
                        if self._clip(xclip, env, ident, "-out") == payload:
                            self._clip(xclip, env, ident, "-in", previous)
                    except Exception:
                        logger.warning("Could not restore previous clipboard text")
            logger.info("Injected text: chars=%d lines=%d method=%s open=%s send=%s close=%s",
                        len(text), text.count("\n") + 1, method, open_chat, send, bool(send and close_after_send))
            return len(text)
        finally:
            self._lock.release()


if __name__ == "__main__":  # manual test: python3 injector.py "안녕하세요"
    logging.basicConfig(level=logging.INFO)
    inj = Injector(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
    print(inj.tools())
    inj.inject(sys.argv[1] if len(sys.argv) > 1 else "[테스트] 안녕하세요", send=False)
