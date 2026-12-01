"""Send a short key sequence to the focused X11 window with XTEST.

Run by the system python3 as the desktop user, e.g.:
    python3 -I xtest_keys.py enter sleep:150 paste sleep:100 enter
Steps: enter | esc | paste | sleep:<ms>
Based on Decktation's xtest_keyboard.py (MIT).
"""
import ctypes as c
import sys
import time

XK = {"enter": 0xFF0D, "esc": 0xFF1B, "ctrl": 0xFFE3, "v": ord("v")}


def main(steps):
    x11 = c.CDLL("libX11.so.6")
    xtst = c.CDLL("libXtst.so.6")
    x11.XOpenDisplay.argtypes = [c.c_char_p]
    x11.XOpenDisplay.restype = c.c_void_p
    x11.XCloseDisplay.argtypes = [c.c_void_p]
    x11.XKeysymToKeycode.argtypes = [c.c_void_p, c.c_ulong]
    x11.XKeysymToKeycode.restype = c.c_ubyte
    x11.XSync.argtypes = [c.c_void_p, c.c_int]
    xtst.XTestQueryExtension.argtypes = [c.c_void_p] + [c.POINTER(c.c_int)] * 4
    xtst.XTestFakeKeyEvent.argtypes = [c.c_void_p, c.c_uint, c.c_int, c.c_ulong]

    display = x11.XOpenDisplay(None)
    if not display:
        print("cannot open X display", file=sys.stderr)
        return 1
    try:
        out = [c.c_int() for _ in range(4)]
        if not xtst.XTestQueryExtension(display, *[c.byref(v) for v in out]):
            print("XTEST extension missing", file=sys.stderr)
            return 1
        code = {name: x11.XKeysymToKeycode(display, sym) for name, sym in XK.items()}
        if not all(code.values()):
            print("unmapped key", file=sys.stderr)
            return 1

        def tap(*names):
            ok = True
            for name in names:
                ok &= bool(xtst.XTestFakeKeyEvent(display, code[name], 1, 0))
            for name in reversed(names):
                ok &= bool(xtst.XTestFakeKeyEvent(display, code[name], 0, 30))
            x11.XSync(display, 0)
            return ok

        for step in steps:
            if step.startswith("sleep:"):
                time.sleep(max(0, min(int(step[6:]), 5000)) / 1000)
            elif step == "paste":
                if not tap("ctrl", "v"):
                    print("key event failed: paste", file=sys.stderr)
                    return 1
            elif step in ("enter", "esc"):
                if not tap(step):
                    print(f"key event failed: {step}", file=sys.stderr)
                    return 1
            else:
                print(f"unknown step: {step}", file=sys.stderr)
                return 2
        return 0
    finally:
        x11.XCloseDisplay(display)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
