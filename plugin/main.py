"""Decky backend for Deck Remote Input.

Receives text from the Android app over the LAN and pastes it into the
focused game (see py_modules/dri/injector.py).
"""
import asyncio
import json
import os
import sys

import decky

PLUGIN_DIR = decky.DECKY_PLUGIN_DIR
sys.path.insert(0, os.path.join(PLUGIN_DIR, "py_modules"))

from dri import updater  # noqa: E402
from dri.injector import Injector, InjectionError  # noqa: E402
from dri.server import RemoteServer  # noqa: E402
from dri.settings import Settings, local_ipv4_addresses  # noqa: E402


def _version():
    try:
        with open(os.path.join(PLUGIN_DIR, "package.json"), encoding="utf-8") as f:
            return json.load(f).get("version", "0")
    except (OSError, ValueError):
        return "0"


class Plugin:
    settings = None
    injector = None
    server = None

    # ----------------------------------------------------------- lifecycle
    async def _main(self):
        Plugin.settings = Settings(decky.DECKY_PLUGIN_SETTINGS_DIR)
        Plugin.injector = Injector(PLUGIN_DIR, decky.DECKY_USER_HOME)
        Plugin.server = RemoteServer(_version(), Plugin.settings.get, Plugin._inject)
        if Plugin.settings.get()["enabled"]:
            Plugin.server.start(Plugin.settings.get()["port"])
        decky.logger.info("Deck Remote Input started (tools: %s)", Plugin.injector.tools())

    async def _unload(self):
        if Plugin.server:
            Plugin.server.stop()
        if Plugin.injector:
            Plugin.injector.stop_ydotoold()
        decky.logger.info("Deck Remote Input stopped")

    async def _uninstall(self):
        await self._unload()

    # ------------------------------------------------------------- helpers
    @staticmethod
    def _inject(text, open_chat, send, close=None, multiline=False):
        s = Plugin.settings.get()
        return Plugin.injector.inject(
            text, method=s["method"], open_chat=open_chat, send=send,
            open_delay_ms=s["open_delay_ms"], send_delay_ms=s["send_delay_ms"],
            restore_clipboard=s["restore_clipboard"],
            close_after_send=s["close_after_send"] if close is None else bool(close),
            close_delay_ms=s["close_delay_ms"], multiline=multiline)

    # ------------------------------------------------------ frontend calls
    async def get_state(self):
        s = Plugin.settings.get()
        ips = local_ipv4_addresses()
        tools = Plugin.injector.tools()
        return {
            "version": _version(),
            "settings": s,
            "ips": ips,
            "running": Plugin.server.running,
            "server_error": Plugin.server.error,
            "last": Plugin.server.last,
            "tools": {k: bool(v) for k, v in tools.items()},
            "pair_uri": f"dri://{ips[0] if ips else '0.0.0.0'}:{s['port']}?token={s['token']}",
        }

    async def set_setting(self, key, value):
        try:
            Plugin.settings.set(key, value)
        except ValueError as exc:
            return {"ok": False, "error": str(exc)}
        s = Plugin.settings.get()
        if key in ("enabled", "port"):
            if s["enabled"]:
                if not Plugin.server.start(s["port"]):
                    return {"ok": False, "error": Plugin.server.error}
            else:
                Plugin.server.stop()
        if key == "method" and value != "ydotool":
            Plugin.injector.stop_ydotoold()
        return {"ok": True}

    async def check_update(self, force=False):
        try:
            result = await asyncio.get_running_loop().run_in_executor(
                None, updater.check, _version(), bool(force))
            return {"ok": True, **result}
        except updater.UpdateError as exc:
            decky.logger.warning("Update check failed: %s", exc)
            return {"ok": False, "error": str(exc), "current": _version()}

    async def reset_settings(self):
        before = Plugin.settings.get()
        Plugin.settings.reset()
        s = Plugin.settings.get()
        if before["method"] == "ydotool" and s["method"] != "ydotool":
            Plugin.injector.stop_ydotoold()
        if not s["enabled"]:
            Plugin.server.stop()
        elif not Plugin.server.running or before["port"] != s["port"]:
            if not Plugin.server.start(s["port"]):
                return {"ok": False, "error": Plugin.server.error}
        return {"ok": True}

    async def regenerate_token(self):
        return {"ok": True, "token": Plugin.settings.regenerate_token()}

    async def test_inject(self, delay_seconds=3):
        """Wait (so the user can close the menu), then paste a draft test line."""
        await asyncio.sleep(max(0, min(int(delay_seconds), 10)))
        try:
            await asyncio.get_running_loop().run_in_executor(
                None, Plugin._inject, "[테스트] 안녕하세요 Deck Remote Input", True, False)
            return {"ok": True}
        except InjectionError as exc:
            return {"ok": False, "error": str(exc)}
