"""Model-free PC commands (English, Banglish, Bengali). No API key needed."""

from __future__ import annotations

import re
import sys
import threading
import webbrowser

SITES = {n: f"https://www.{n}.com/" for n in ("instagram", "youtube", "facebook")}
SITES |= {"whatsapp": "https://web.whatsapp.com/", "gmail": "https://mail.google.com/"}
_BN = {
    "ইনস্টাগ্রাম": "instagram",
    "ইউটিউব": "youtube",
    "ফেসবুক": "facebook",
    "হোয়াটসঅ্যাপ": "whatsapp",
    "ক্রোম": "chrome",
}
_stop = threading.Event()
_thread: threading.Thread | None = None


def _ready() -> bool:
    from ultron.server.ultron_brain import desktop_control_enabled

    return sys.platform == "win32" and desktop_control_enabled()


def _scroll(stop: threading.Event) -> None:
    import ctypes

    user = ctypes.windll.user32
    title = ctypes.create_unicode_buffer(256)
    for _ in range(100):  # about 13 minutes at most
        if stop.wait(8):
            return
        user.GetWindowTextW(user.GetForegroundWindow(), title, 256)
        if "instagram" in title.value.lower():  # never type into another app
            user.keybd_event(0x28, 0, 1, 0)  # Down arrow
            user.keybd_event(0x28, 0, 3, 0)


def _start(m: re.Match[str]) -> str | None:
    global _stop, _thread
    if not _ready():
        return None
    _stop.set()
    _stop = threading.Event()
    webbrowser.open("https://www.instagram.com/reels/")
    _thread = threading.Thread(target=_scroll, args=(_stop,), daemon=True)
    _thread.start()
    return "Reels scroll shuru. Thamate bolo: reels bondho koro."


def _halt(m: re.Match[str]) -> str | None:
    if not (_thread and _thread.is_alive()):
        return None
    _stop.set()
    return "Reels scroll bondho."


def _open(m: re.Match[str]):
    if not _ready():
        return None
    from ultron.server import pc_control

    name = (m["a"] or m["b"]).strip().lower()
    name = _BN.get(name, name)
    if name in pc_control._ALIASES or name in pc_control._start_menu_shortcuts():
        return "open_app", {"name": name}
    if name in SITES:
        webbrowser.open(SITES[name])
        return f"Opening {name}."
    return None


_NAME = r"[a-z0-9\u0980-\u09FF ]{2,30}?"
_END = r"[.!।]?"
_HALT = r"(?:\bstop\b|bondho|thamo|don'?t|বন্ধ|থাম)"
_REEL = r"(?:reel|scroll|রিল|স্ক্রল)"
PATTERNS = [
    (re.compile(rf"(?=.*{_HALT})(?=.*{_REEL}).{{0,90}}", re.I), _halt),
    (re.compile(rf"(?:stop|thamo|থামো){_END}", re.I), _halt),
    (
        re.compile(
            r"(?!.*\b(?:how|what|why|keno|kivabe)\b)(?=.*(?:reel|রিল))"
            r"(?=.*(?:scroll|স্ক্রল)).{0,90}",
            re.I,
        ),
        _start,
    ),
    (
        re.compile(
            rf"(?:(?:open|launch|start) (?P<a>{_NAME})|(?P<b>{_NAME}) "
            r"(?:open koro|open kor|chalu koro|kholo|khulo|chalao|"
            r"খোলো|খুলো|চালু করো|ওপেন করো))"
            rf"{_END}",
            re.I,
        ),
        _open,
    ),
]
