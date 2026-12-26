# -*- coding: utf-8 -*-
"""
PulseDeck PC Host — Desktop GUI Server (Windows / macOS / Linux)
Совместим с Android-приложением PulseDeck (WebSocket + JPEG + Xbox/Mouse/Keyboard).

Запуск:
  python pulsedeck_host_app.py
"""
import asyncio
import base64
from collections import deque
import io
import json
import os
import queue
import socket
import sys
import threading
import time
import tkinter as tk
from tkinter import messagebox, ttk

try:
    import mss
    import pyautogui
    from PIL import Image
    import websockets
except ImportError as exc:
    missing = getattr(exc, "name", str(exc))
    root = tk.Tk()
    root.withdraw()
    messagebox.showerror(
        "PulseDeck PC Host — Не хватает библиотек",
        f"Не найдена библиотека: {missing}\n\n"
        "Установите зависимости командой:\n"
        "pip install websockets mss pillow pyautogui\n\n"
        "Или запустите start_windows.bat / start_linux_mac.sh"
    )
    sys.exit(1)

_HERE = os.path.dirname(os.path.abspath(__file__))
if _HERE not in sys.path:
    sys.path.insert(0, _HERE)
import pulsedeck_tools as ptools  # noqa: E402
import pulsedeck_video as pvideo  # noqa: E402

pyautogui.FAILSAFE = False
pyautogui.PAUSE = 0

# Попытка подключить виртуальный Xbox 360 геймпад (Windows + ViGEmBus)
PAD = None
BTN_MAP = {}
VGAMEPAD_STATUS = "Клавиатура (vgamepad не найден)"
try:
    import vgamepad as vg  # type: ignore

    PAD = vg.VX360Gamepad()
    BTN_MAP = {
        "A": vg.XUSB_BUTTON.XUSB_GAMEPAD_A,
        "B": vg.XUSB_BUTTON.XUSB_GAMEPAD_B,
        "X": vg.XUSB_BUTTON.XUSB_GAMEPAD_X,
        "Y": vg.XUSB_BUTTON.XUSB_GAMEPAD_Y,
        "LB": vg.XUSB_BUTTON.XUSB_GAMEPAD_LEFT_SHOULDER,
        "RB": vg.XUSB_BUTTON.XUSB_GAMEPAD_RIGHT_SHOULDER,
        "START": vg.XUSB_BUTTON.XUSB_GAMEPAD_START,
        "SELECT": vg.XUSB_BUTTON.XUSB_GAMEPAD_BACK,
        "L3": vg.XUSB_BUTTON.XUSB_GAMEPAD_LEFT_THUMB,
        "R3": vg.XUSB_BUTTON.XUSB_GAMEPAD_RIGHT_THUMB,
        "DPAD_UP": vg.XUSB_BUTTON.XUSB_GAMEPAD_DPAD_UP,
        "DPAD_DOWN": vg.XUSB_BUTTON.XUSB_GAMEPAD_DPAD_DOWN,
        "DPAD_LEFT": vg.XUSB_BUTTON.XUSB_GAMEPAD_DPAD_LEFT,
        "DPAD_RIGHT": vg.XUSB_BUTTON.XUSB_GAMEPAD_DPAD_RIGHT,
    }
    VGAMEPAD_STATUS = "Xbox 360 (vgamepad активен)"
except Exception:
    PAD = None
    BTN_MAP = {}

FALLBACK_KEYS = {
    "A": "space",
    "B": "esc",
    "X": "e",
    "Y": "r",
    "LB": "q",
    "RB": "f",
    "LT": "shift",
    "RT": "ctrl",
    "START": "enter",
    "SELECT": "tab",
    "DPAD_UP": "up",
    "DPAD_DOWN": "down",
    "DPAD_LEFT": "left",
    "DPAD_RIGHT": "right",
}


from concurrent.futures import ThreadPoolExecutor
import platform
import re
import shutil
import subprocess
import urllib.request
import zlib

# Ускорители захвата и сжатия (автоматически используются при наличии, с безопасным откатом на mss + Pillow)
try:
    import numpy as _np  # type: ignore

    _HAS_NP = True
except Exception:
    _np = None
    _HAS_NP = False

try:
    import cv2 as _cv2  # type: ignore

    _HAS_CV2 = True
except Exception:
    _cv2 = None
    _HAS_CV2 = False

try:
    import dxcam as _dxcam  # type: ignore

    _HAS_DXCAM = sys.platform.startswith("win")
except Exception:
    _dxcam = None
    _HAS_DXCAM = False

# Нативная DPI-осознанность на Windows, чтобы координаты мыши совпадали при 125%/150%/200% масштабе
_IS_WIN = sys.platform.startswith("win")
_USER32 = None
if _IS_WIN:
    try:
        import ctypes as _ctypes

        try:
            _ctypes.windll.shcore.SetProcessDpiAwareness(2)
        except Exception:
            try:
                _ctypes.windll.user32.SetProcessDPIAware()
            except Exception:
                pass
        _USER32 = _ctypes.windll.user32
    except Exception:
        _USER32 = None

_HELD_KEYS: set[str] = set()
_HELD_MOUSE: set[str] = set()
_REL_ACC_LOCK = threading.Lock()
_REL_ACC_X = 0.0
_REL_ACC_Y = 0.0
_MOUSE_EVENTF_MOVE = 0x0001
_MOUSE_EVENTF_LEFTDOWN = 0x0002
_MOUSE_EVENTF_LEFTUP = 0x0004
_MOUSE_EVENTF_RIGHTDOWN = 0x0008
_MOUSE_EVENTF_RIGHTUP = 0x0010
_MOUSE_EVENTF_MIDDLEDOWN = 0x0020
_MOUSE_EVENTF_MIDDLEUP = 0x0040
_MOUSE_EVENTF_WHEEL = 0x0800
_MOUSE_EVENTF_MOVE_NOCOALESCE = 0x2000
_MOUSE_EVENTF_VIRTUALDESK = 0x4000
_MOUSE_EVENTF_ABSOLUTE = 0x8000
_KEYEVENTF_EXTENDEDKEY = 0x0001
_KEYEVENTF_KEYUP = 0x0002
_KEYEVENTF_SCANCODE = 0x0008
_INPUT_MOUSE = 0
_INPUT_KEYBOARD = 1

_SEND_INPUT_READY = False
_WIN_INPUT = None
_WIN_MOUSEINPUT = None
_WIN_KEYBDINPUT = None
_WIN_INPUT_UNION = None
_WIN_ULONG_PTR = None
if _USER32 is not None:
    try:
        import ctypes as _ct
        from ctypes import wintypes as _wt

        _WIN_ULONG_PTR = _ct.c_uint64 if _ct.sizeof(_ct.c_void_p) == 8 else _ct.c_uint32

        class _MOUSEINPUT(_ct.Structure):
            _fields_ = [
                ("dx", _wt.LONG),
                ("dy", _wt.LONG),
                ("mouseData", _wt.DWORD),
                ("dwFlags", _wt.DWORD),
                ("time", _wt.DWORD),
                ("dwExtraInfo", _WIN_ULONG_PTR),
            ]

        class _KEYBDINPUT(_ct.Structure):
            _fields_ = [
                ("wVk", _wt.WORD),
                ("wScan", _wt.WORD),
                ("dwFlags", _wt.DWORD),
                ("time", _wt.DWORD),
                ("dwExtraInfo", _WIN_ULONG_PTR),
            ]

        class _HARDWAREINPUT(_ct.Structure):
            _fields_ = [
                ("uMsg", _wt.DWORD),
                ("wParamL", _wt.WORD),
                ("wParamH", _wt.WORD),
            ]

        class _INPUT_UNION(_ct.Union):
            _fields_ = [
                ("mi", _MOUSEINPUT),
                ("ki", _KEYBDINPUT),
                ("hi", _HARDWAREINPUT),
            ]

        class _INPUT(_ct.Structure):
            _fields_ = [
                ("type", _wt.DWORD),
                ("union", _INPUT_UNION),
            ]

        _USER32.SendInput.argtypes = (_wt.UINT, _ct.POINTER(_INPUT), _ct.c_int)
        _USER32.SendInput.restype = _wt.UINT
        _WIN_MOUSEINPUT = _MOUSEINPUT
        _WIN_KEYBDINPUT = _KEYBDINPUT
        _WIN_INPUT_UNION = _INPUT_UNION
        _WIN_INPUT = _INPUT
        _SEND_INPUT_READY = True
    except Exception:
        _SEND_INPUT_READY = False

_VK_MAP = {
    "backspace": 0x08, "tab": 0x09, "enter": 0x0D, "shift": 0x10, "ctrl": 0x11,
    "alt": 0x12, "pause": 0x13, "capslock": 0x14, "esc": 0x1B, "space": 0x20,
    "pageup": 0x21, "pagedown": 0x22, "end": 0x23, "home": 0x24,
    "left": 0x25, "up": 0x26, "right": 0x27, "down": 0x28,
    "insert": 0x2D, "delete": 0x2E, "win": 0x5B,
    "f1": 0x70, "f2": 0x71, "f3": 0x72, "f4": 0x73, "f5": 0x74, "f6": 0x75,
    "f7": 0x76, "f8": 0x77, "f9": 0x78, "f10": 0x79, "f11": 0x7A, "f12": 0x7B,
    "-": 0xBD, "=": 0xBB, "[": 0xDB, "]": 0xDD, ";": 0xBA, "'": 0xDE,
    ",": 0xBC, ".": 0xBE, "/": 0xBF, "\\": 0xDC, "`": 0xC0,
}
_EXTENDED_KEYS = {"left", "up", "right", "down", "insert", "delete", "home", "end", "pageup", "pagedown", "win"}
_RESAMPLE_BILINEAR = getattr(getattr(Image, "Resampling", Image), "BILINEAR")


def _ip_priority(ip: str, adapter: str) -> int:
    """Меньшее значение = выше приоритет реального Wi-Fi / Ethernet адаптера."""
    low = adapter.lower()
    if ip.startswith("127.") or ip.startswith("169.254."):
        return 99
    if any(k in low for k in ("vethernet", "wsl", "hyper-v", "virtualbox", "vmware", "docker", "loopback", "bluetooth")):
        return 50
    if any(k in low for k in ("wi-fi", "wifi", "wlan", "беспровод", "ethernet", "lan", "en0", "eth0")):
        if ip.startswith("192.168."):
            return 1
        if ip.startswith("10."):
            return 2
        if ip.startswith("172."):
            return 3
        return 5
    if ip.startswith("192.168."):
        return 10
    if ip.startswith("10."):
        return 12
    if ip.startswith("100."):  # Tailscale / CGNAT VPN
        return 15
    if ip.startswith("172."):
        return 20
    return 30


def get_all_local_ips():
    """Возвращает список реальных IPv4-адресов ПК: [(ip, label), ...]."""
    found: dict[str, str] = {}

    # 1. Windows ipconfig (самый точный способ увидеть Wi-Fi / Ethernet / VPN)
    if sys.platform.startswith("win"):
        try:
            out = subprocess.check_output(
                ["ipconfig"],
                stderr=subprocess.DEVNULL,
                text=True,
                errors="ignore",
                creationflags=0x08000000,  # CREATE_NO_WINDOW
            )
            current_adapter = "Сеть"
            for raw_line in out.splitlines():
                line = raw_line.strip()
                if raw_line and not raw_line.startswith((" ", "\t")) and line.endswith(":"):
                    current_adapter = line.rstrip(":")
                    current_adapter = re.sub(r"^(Адаптер\s+|Ethernet adapter\s+|Wireless LAN adapter\s+)", "", current_adapter, flags=re.I)
                elif "IPv4" in line:
                    m = re.search(r"(\d{1,3}(?:\.\d{1,3}){3})", line)
                    if m:
                        ip = m.group(1)
                        if not ip.startswith("127.") and not ip.startswith("169.254."):
                            found[ip] = current_adapter
        except Exception:
            pass

    # 2. Linux / macOS
    if not sys.platform.startswith("win"):
        try:
            out = subprocess.check_output(["ip", "-4", "-o", "addr", "show"], stderr=subprocess.DEVNULL, text=True)
            for line in out.splitlines():
                parts = line.split()
                if len(parts) >= 4:
                    iface = parts[1]
                    ip = parts[3].split("/")[0]
                    if not ip.startswith("127.") and not ip.startswith("169.254."):
                        found[ip] = iface
        except Exception:
            pass

    # 3. Стандартный сокет-маршрут (основной интерфейс выхода в интернет)
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("8.8.8.8", 80))
            ip = s.getsockname()[0]
            if ip and not ip.startswith("127."):
                found.setdefault(ip, "Основная сеть")
    except Exception:
        pass

    # 4. getaddrinfo по hostname
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ip = info[4][0]
            if ip and not ip.startswith("127.") and not ip.startswith("169.254."):
                found.setdefault(ip, "Локальный адаптер")
    except Exception:
        pass

    if not found:
        return [("127.0.0.1", "Только этот ПК (сеть не найдена)")]

    ranked = sorted(found.items(), key=lambda pair: (_ip_priority(pair[0], pair[1]), pair[0]))
    return ranked


def get_local_ip() -> str:
    """Возвращает наиболее подходящий реальный локальный IPv4-адрес ПК."""
    return get_all_local_ips()[0][0]


def fetch_public_ip():
    """Пытается получить внешний IP ПК (если есть интернет)."""
    try:
        with urllib.request.urlopen("https://api.ipify.org", timeout=3.0) as resp:
            val = resp.read().decode("utf-8").strip()
            if re.match(r"^\d{1,3}(?:\.\d{1,3}){3}$", val):
                return val
    except Exception:
        pass
    return None


def open_windows_firewall_port(port: int) -> tuple[bool, str]:
    """Открывает входящий TCP-порт в Брандмауэре Windows с запросом прав администратора."""
    if not sys.platform.startswith("win"):
        return False, "Автонастройка доступна только на Windows. Разрешите TCP-порт в вашем файрволе."
    try:
        import ctypes
        rule_name = f"PulseDeck PC Host {port}"
        video_udp_port = int(port) + 2
        exe_rule = ""
        if getattr(sys, "frozen", False):
            exe_path = os.path.abspath(sys.executable)
            exe_rule = (
                f' & netsh advfirewall firewall delete rule name="PulseDeck Host App"'
                f' & netsh advfirewall firewall add rule name="PulseDeck Host App"'
                f' dir=in action=allow program="{exe_path}" profile=any'
            )
        cmd = (
            f'netsh advfirewall firewall delete rule name="{rule_name}" & '
            f'netsh advfirewall firewall add rule name="{rule_name}" '
            f'dir=in action=allow protocol=TCP localport={port} profile=any & '
            f'netsh advfirewall firewall delete rule name="PulseDeck Video UDP {video_udp_port}" & '
            f'netsh advfirewall firewall add rule name="PulseDeck Video UDP {video_udp_port}" '
            f'dir=in action=allow protocol=UDP localport={video_udp_port} profile=any & '
            f'netsh advfirewall firewall delete rule name="PulseDeck Discovery" & '
            f'netsh advfirewall firewall add rule name="PulseDeck Discovery" '
            f'dir=in action=allow protocol=UDP localport=8766 profile=any'
            f'{exe_rule}'
        )
        res = ctypes.windll.shell32.ShellExecuteW(None, "runas", "cmd.exe", f"/c {cmd}", None, 0)
        if res > 32:
            return True, f"Запрошено разрешение на открытие TCP {port}, UDP {video_udp_port}, UDP 8766 и PulseDeckHost.exe в Брандмауэре Windows."
        return False, "Не удалось запросить права администратора."
    except Exception as exc:
        return False, f"Ошибка настройки Брандмауэра: {exc}"


def list_monitors_detailed():
    """Возвращает подробный список мониторов для Android-клиента."""
    items = []
    try:
        with mss.mss() as sct:
            for idx, mon in enumerate(sct.monitors[1:], start=1):
                items.append({
                    "index": idx,
                    "name": f"Экран {idx}",
                    "width": int(mon["width"]),
                    "height": int(mon["height"]),
                })
    except Exception:
        pass
    return items or [{"index": 1, "name": "Основной экран", "width": 1920, "height": 1080}]


def list_monitors():
    """Возвращает список доступных мониторов [(index, label)]."""
    return [
        (m["index"], f"Монитор {m['index']} ({m['width']}×{m['height']})")
        for m in list_monitors_detailed()
    ]


def _resolve_vk(key: str):
    k = normalize_key(key)
    if k in _VK_MAP:
        return _VK_MAP[k], (k in _EXTENDED_KEYS)
    if len(k) == 1:
        ch = k.upper()
        if ("A" <= ch <= "Z") or ("0" <= ch <= "9"):
            return ord(ch), False
    return None, False


def _send_mouse_input(dx: int, dy: int, data: int, flags: int) -> bool:
    if not _SEND_INPUT_READY or _USER32 is None:
        return False
    try:
        import ctypes as _ct

        inp = _WIN_INPUT(
            type=_INPUT_MOUSE,
            union=_WIN_INPUT_UNION(
                mi=_WIN_MOUSEINPUT(
                    dx=int(dx),
                    dy=int(dy),
                    mouseData=int(data) & 0xFFFFFFFF,
                    dwFlags=int(flags),
                    time=0,
                    dwExtraInfo=0,
                )
            ),
        )
        return _USER32.SendInput(1, _ct.byref(inp), _ct.sizeof(_WIN_INPUT)) == 1
    except Exception:
        return False


def _send_key_input(vk: int, scan: int, flags: int) -> bool:
    if not _SEND_INPUT_READY or _USER32 is None:
        return False
    try:
        import ctypes as _ct

        inp = _WIN_INPUT(
            type=_INPUT_KEYBOARD,
            union=_WIN_INPUT_UNION(
                ki=_WIN_KEYBDINPUT(
                    wVk=int(vk),
                    wScan=int(scan),
                    dwFlags=int(flags),
                    time=0,
                    dwExtraInfo=0,
                )
            ),
        )
        return _USER32.SendInput(1, _ct.byref(inp), _ct.sizeof(_WIN_INPUT)) == 1
    except Exception:
        return False


def _native_mouse_move_abs(x: int, y: int):
    if _USER32 is not None:
        if _SEND_INPUT_READY:
            try:
                vx = int(_USER32.GetSystemMetrics(76))  # SM_XVIRTUALSCREEN
                vy = int(_USER32.GetSystemMetrics(77))  # SM_YVIRTUALSCREEN
                vw = max(1, int(_USER32.GetSystemMetrics(78)) - 1)  # SM_CXVIRTUALSCREEN
                vh = max(1, int(_USER32.GetSystemMetrics(79)) - 1)  # SM_CYVIRTUALSCREEN
                nx = max(0, min(65535, int(round((int(x) - vx) * 65535.0 / vw))))
                ny = max(0, min(65535, int(round((int(y) - vy) * 65535.0 / vh))))
                if _send_mouse_input(
                    nx, ny, 0,
                    _MOUSE_EVENTF_MOVE | _MOUSE_EVENTF_ABSOLUTE | _MOUSE_EVENTF_VIRTUALDESK | _MOUSE_EVENTF_MOVE_NOCOALESCE,
                ):
                    return
            except Exception:
                pass
        _USER32.SetCursorPos(int(x), int(y))
    else:
        pyautogui.moveTo(int(x), int(y))


def _native_mouse_move_rel(dx: int, dy: int):
    if _USER32 is not None:
        if _send_mouse_input(dx, dy, 0, _MOUSE_EVENTF_MOVE | _MOUSE_EVENTF_MOVE_NOCOALESCE):
            return
        _USER32.mouse_event(_MOUSE_EVENTF_MOVE, int(dx), int(dy), 0, 0)
    else:
        pyautogui.moveRel(int(dx), int(dy))


def _native_mouse_btn(btn: str, pressed: bool):
    if btn not in ("left", "middle", "right"):
        btn = "left"
    if pressed:
        _HELD_MOUSE.add(btn)
    else:
        _HELD_MOUSE.discard(btn)
    if _USER32 is not None:
        if btn == "left":
            flag = _MOUSE_EVENTF_LEFTDOWN if pressed else _MOUSE_EVENTF_LEFTUP
        elif btn == "right":
            flag = _MOUSE_EVENTF_RIGHTDOWN if pressed else _MOUSE_EVENTF_RIGHTUP
        else:
            flag = _MOUSE_EVENTF_MIDDLEDOWN if pressed else _MOUSE_EVENTF_MIDDLEUP
        if not _send_mouse_input(0, 0, 0, flag):
            _USER32.mouse_event(flag, 0, 0, 0, 0)
    else:
        if pressed:
            pyautogui.mouseDown(button=btn)
        else:
            pyautogui.mouseUp(button=btn)


def _native_mouse_scroll(dy: int):
    if _USER32 is not None:
        if not _send_mouse_input(0, 0, int(dy), _MOUSE_EVENTF_WHEEL):
            _USER32.mouse_event(_MOUSE_EVENTF_WHEEL, 0, 0, int(dy), 0)
    else:
        pyautogui.scroll(int(dy))


def _native_key_state(key: str, pressed: bool):
    k = normalize_key(key)
    if not k:
        return
    if pressed:
        _HELD_KEYS.add(k)
    else:
        _HELD_KEYS.discard(k)
    if _USER32 is not None:
        vk, is_ext = _resolve_vk(k)
        if vk is not None:
            scan = _USER32.MapVirtualKeyW(vk, 0)
            ext_flag = _KEYEVENTF_EXTENDEDKEY if is_ext else 0
            up_flag = 0 if pressed else _KEYEVENTF_KEYUP
            if scan and _send_key_input(0, scan, _KEYEVENTF_SCANCODE | ext_flag | up_flag):
                return
            if _send_key_input(vk, scan, ext_flag | up_flag):
                return
            _USER32.keybd_event(vk, scan, ext_flag | up_flag, 0)
            return
    if pressed:
        pyautogui.keyDown(k)
    else:
        pyautogui.keyUp(k)


def reset_all_inputs():
    if PAD:
        try:
            PAD.reset()
            PAD.update()
        except Exception:
            pass
    for k in list(_HELD_KEYS):
        try:
            _native_key_state(k, False)
        except Exception:
            pass
    _HELD_KEYS.clear()
    for btn in list(_HELD_MOUSE):
        try:
            _native_mouse_btn(btn, False)
        except Exception:
            pass
    _HELD_MOUSE.clear()


def normalize_key(key: str) -> str:
    k = str(key).lower().strip()
    aliases = {
        "ctrl": "ctrl",
        "control": "ctrl",
        "lctrl": "ctrl",
        "alt": "alt",
        "lalt": "alt",
        "shift": "shift",
        "lshift": "shift",
        "win": "win",
        "meta": "win",
        "super": "win",
        "esc": "esc",
        "escape": "esc",
        "del": "delete",
        "delete": "delete",
        "enter": "enter",
        "return": "enter",
        "tab": "tab",
        "space": "space",
        "bksp": "backspace",
        "bs": "backspace",
        "pgup": "pageup",
        "pgdn": "pagedown",
        "arrowup": "up",
        "arrowdown": "down",
        "arrowleft": "left",
        "arrowright": "right",
    }
    return aliases.get(k, k)


def handle_input_event(msg: dict, mon_left: int, mon_top: int, mon_w: int, mon_h: int):
    t = msg.get("type")
    if t == "mouse_abs":
        nx = max(0.0, min(1.0, float(msg.get("x", 0))))
        ny = max(0.0, min(1.0, float(msg.get("y", 0))))
        x = mon_left + int(round(nx * max(1, mon_w - 1)))
        y = mon_top + int(round(ny * max(1, mon_h - 1)))
        _native_mouse_move_abs(x, y)
    elif t == "mouse_rel":
        global _REL_ACC_X, _REL_ACC_Y
        with _REL_ACC_LOCK:
            _REL_ACC_X += float(msg.get("dx", 0))
            _REL_ACC_Y += float(msg.get("dy", 0))
            dx = int(_REL_ACC_X)
            dy = int(_REL_ACC_Y)
            _REL_ACC_X -= dx
            _REL_ACC_Y -= dy
        if dx or dy:
            _native_mouse_move_rel(dx, dy)
    elif t == "mouse_btn":
        btn = str(msg.get("button", "left")).lower()
        _native_mouse_btn(btn, bool(msg.get("pressed", False)))
    elif t == "mouse_click":
        btn = str(msg.get("button", "left")).lower()
        def _tap():
            _native_mouse_btn(btn, True)
            time.sleep(0.025)
            _native_mouse_btn(btn, False)
        threading.Thread(target=_tap, daemon=True).start()
    elif t == "mouse_scroll":
        _native_mouse_scroll(int(round(float(msg.get("dy", 0)))))
    elif t == "key":
        key_name = normalize_key(str(msg.get("key", "")))
        if key_name:
            _native_key_state(key_name, bool(msg.get("pressed", False)))
    elif t == "shortcut":
        keys = [normalize_key(k) for k in msg.get("keys", []) if k]
        if keys:
            if _USER32 is not None:
                for k in keys:
                    _native_key_state(k, True)
                time.sleep(0.015)
                for k in reversed(keys):
                    _native_key_state(k, False)
            else:
                pyautogui.hotkey(*keys)
    elif t == "text":
        val = str(msg.get("value", ""))
        if val:
            pyautogui.typewrite(val)
    elif t == "gp_btn":
        name = str(msg.get("button", ""))
        pressed = bool(msg.get("pressed", False))
        if PAD and name in BTN_MAP:
            if pressed:
                PAD.press_button(BTN_MAP[name])
            else:
                PAD.release_button(BTN_MAP[name])
            PAD.update()
        elif not PAD and name in FALLBACK_KEYS:
            _native_key_state(FALLBACK_KEYS[name], pressed)
    elif t == "gp_stick":
        x = max(-1.0, min(1.0, float(msg.get("x", 0))))
        y = max(-1.0, min(1.0, float(msg.get("y", 0))))
        if PAD:
            if msg.get("stick") == "left":
                PAD.left_joystick_float(x_value_float=x, y_value_float=-y)
            else:
                PAD.right_joystick_float(x_value_float=x, y_value_float=-y)
            PAD.update()
        elif msg.get("stick") == "right":
            dx = int(round(x * 20))
            dy = int(round(y * 20))
            if dx or dy:
                _native_mouse_move_rel(dx, dy)
    elif t == "gp_trigger":
        val = max(0.0, min(1.0, float(msg.get("value", 0))))
        if PAD:
            if msg.get("side") == "left":
                PAD.left_trigger_float(value_float=val)
            else:
                PAD.right_trigger_float(value_float=val)
            PAD.update()
    elif t == "reset_all":
        reset_all_inputs()


class HostServerController:
    """Управляет asyncio WebSocket-сервером в фоновом потоке."""

    def __init__(self, ui_queue: "queue.Queue[tuple]"):
        self.ui_queue = ui_queue
        self._thread = None
        self._loop = None
        self._stop_event = None
        self._active_send = None
        self.running = False

    def start(
        self,
        port: int,
        password: str,
        monitor_idx: int,
        quality: int,
        max_width: int,
        fps: int,
        auto_quality: bool = False,
        true_color: bool = False,
    ):
        if self.running:
            return
        self.running = True
        self._thread = threading.Thread(
            target=self._run_loop,
            args=(port, password, monitor_idx, quality, max_width, fps, auto_quality, true_color),
            daemon=True,
        )
        self._thread.start()

    def stop(self):
        if not self.running:
            return
        self.running = False
        if self._loop and self._stop_event:
            self._loop.call_soon_threadsafe(self._stop_event.set)

    def send_chat_from_pc(self, text: str) -> bool:
        sender = self._active_send
        loop = self._loop
        if not sender or not loop or loop.is_closed():
            return False
        payload = json.dumps({
            "type": "chat_msg",
            "sender": "pc",
            "text": str(text),
            "ts": int(time.time() * 1000),
        })
        try:
            asyncio.run_coroutine_threadsafe(sender(payload), loop)
            return True
        except Exception:
            return False

    def _emit(self, kind: str, payload):
        self.ui_queue.put((kind, payload))

    def _run_loop(
        self,
        port: int,
        password: str,
        monitor_idx: int,
        quality: int,
        max_width: int,
        fps: int,
        auto_quality: bool,
        true_color: bool,
    ):
        self._loop = asyncio.new_event_loop()
        asyncio.set_event_loop(self._loop)
        self._stop_event = asyncio.Event()
        timer_set = False
        if _IS_WIN:
            try:
                import ctypes as _ct

                _ct.windll.winmm.timeBeginPeriod(1)
                timer_set = True
            except Exception:
                pass
            ptools.boost_process_priority()
        try:
            self._loop.run_until_complete(
                self._serve(port, password, monitor_idx, quality, max_width, fps, auto_quality, true_color)
            )
        except OSError as exc:
            self._emit("error", f"Не удалось открыть порт {port}: {exc}")
        except Exception as exc:
            self._emit("error", f"Ошибка сервера: {exc}")
        finally:
            if timer_set:
                try:
                    import ctypes as _ct

                    _ct.windll.winmm.timeEndPeriod(1)
                except Exception:
                    pass
            self._active_send = None
            ptools.set_local_input_locked(False)
            ptools.restore_windows_resolution()
            reset_all_inputs()
            self.running = False
            self._emit("stopped", None)
            self._loop.close()

    async def _serve(
        self,
        port: int,
        password: str,
        monitor_idx: int,
        def_q: int,
        def_w: int,
        def_fps: int,
        def_auto: bool,
        def_true_color: bool,
    ):
        active_clients = 0
        cached_ips = get_all_local_ips()
        cached_host_id = ptools.get_host_id()
        cached_mac = ptools.get_primary_mac_address()
        cached_tailscale_ip = ptools.detect_tailscale_ip(cached_ips)

        async def handle_client(ws, *_args):
            nonlocal active_clients
            remote = getattr(ws, "remote_address", ("?", 0))
            client_ip = remote[0] if isinstance(remote, (list, tuple)) and remote else str(remote)

            # Отключаем алгоритм Нейгла (TCP_NODELAY) и держим компактный буфер (256 КБ) против bufferbloat
            try:
                transport = getattr(ws, "transport", None)
                raw_sock = transport.get_extra_info("socket") if transport else None
                if raw_sock is not None:
                    raw_sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                    try:
                        raw_sock.setsockopt(socket.SOL_SOCKET, socket.SO_SNDBUF, 256 * 1024)
                    except Exception:
                        pass
            except Exception:
                pass

            active_clients += 1
            self._emit("clients", active_clients)
            self._emit("log", f"Подключение от {client_ip}")

            cfg = {
                "quality": def_q,
                "max_width": def_w,
                "fps": def_fps,
                "auto_quality": def_auto,
                "true_color": def_true_color,
                "codec_mode": "auto_h264",
                "transport_mode": "auto_udp",
                "bitrate_mbps": 16,
                "udp_fallback": False,
            }
            auto_tiers = [
                (640, 42),
                (854, 48),
                (1080, 56),
                (1280, 62),
                (1600, 70),
                (1920, 76),
            ]
            auto_state = {"tier": 3, "slow": 0, "fast": 0, "rtt_ms": 25.0, "eff_bitrate": 16, "loss_pct": 0.0}
            stream_state = {
                "codec": "h264" if pvideo.has_pyav() else "jpeg",
                "encoder": (pvideo.detect_available_encoders()[0] if pvideo.has_pyav() else "jpeg"),
                "transport": "ws",
                "dirty": True,
                "force_idr": True,
                "enc_ms": 0,
            }
            authed = not bool(password)
            capture_state = {"idx": monitor_idx, "dirty": False}
            mon_info = {"left": 0, "top": 0, "width": 1920, "height": 1080}

            def _refresh_mon_info(target_idx: int):
                try:
                    with mss.mss() as sct_init:
                        safe_idx = target_idx if 1 <= target_idx < len(sct_init.monitors) else 1
                        m_init = sct_init.monitors[safe_idx]
                        mon_info["left"] = int(m_init["left"])
                        mon_info["top"] = int(m_init["top"])
                        mon_info["width"] = int(m_init["width"])
                        mon_info["height"] = int(m_init["height"])
                        capture_state["idx"] = safe_idx
                        capture_state["dirty"] = True
                except Exception:
                    pass

            _refresh_mon_info(monitor_idx)

            session_stop = threading.Event()
            frame_lock = threading.Lock()
            latest_frame = {"bytes": None, "seq": 0}
            mouse_logged = False
            loop = asyncio.get_running_loop()
            send_lock = asyncio.Lock()
            frame_ready = asyncio.Event()
            ack_state = {"enabled": False, "in_flight": 0, "times": deque(maxlen=16)}
            ack_event = asyncio.Event()
            ack_event.set()
            input_locked = {"enabled": False}
            privacy_on = {"enabled": False}
            upload_state = {"fh": None, "name": "", "path": "", "size": 0}

            async def safe_send(payload):
                if session_stop.is_set():
                    return
                async with send_lock:
                    await ws.send(payload)

            self._active_send = safe_send

            video_udp_port = int(port) + 2

            def _on_udp_client_ready(addr):
                stream_state["transport"] = "udp"
                stream_state["force_idr"] = True
                self._emit("log", f"Прямой UDP-канал активен: {addr[0]}:{addr[1]}")
                if not session_stop.is_set() and not loop.is_closed():
                    try:
                        asyncio.run_coroutine_threadsafe(_send_stream_info(), loop)
                    except RuntimeError:
                        pass

            host_id = cached_host_id
            primary_mac = cached_mac
            tailscale_ip = cached_tailscale_ip

            def _on_udp_input(msg: dict):
                if not authed or session_stop.is_set():
                    return
                try:
                    t = msg.get("type")
                    if t in ("mouse_abs", "mouse_rel", "mouse_btn", "mouse_click", "mouse_scroll", "key", "gp_btn", "gp_stick", "gp_trigger"):
                        handle_input_event(
                            msg,
                            mon_info["left"],
                            mon_info["top"],
                            mon_info["width"],
                            mon_info["height"],
                        )
                except Exception:
                    pass

            udp_sender = pvideo.UdpVideoSender(
                video_udp_port,
                on_client_ready=_on_udp_client_ready,
                on_input=_on_udp_input,
            )
            udp_started = udp_sender.start()

            def _make_ready_payload() -> str:
                return json.dumps({
                    "type": "ready",
                    "host": socket.gethostname(),
                    "host_id": host_id,
                    "mac": primary_mac,
                    "tailscale_ip": tailscale_ip,
                    "width": mon_info["width"],
                    "height": mon_info["height"],
                    "monitor_idx": capture_state["idx"],
                    "monitors": list_monitors_detailed(),
                    "resolutions": ptools.list_supported_resolutions(),
                    "codec": stream_state["codec"],
                    "encoder": stream_state["encoder"],
                    "transport": stream_state["transport"],
                    "udp_port": video_udp_port if udp_started else 0,
                    "udp_token": udp_sender.token if udp_started else 0,
                    "bitrate_mbps": int(cfg["bitrate_mbps"]),
                })

            async def _send_stream_info():
                await safe_send(json.dumps({
                    "type": "stream_info",
                    "codec": stream_state["codec"],
                    "encoder": stream_state["encoder"],
                    "transport": stream_state["transport"],
                    "bitrate_mbps": int(auto_state["eff_bitrate"]),
                    "enc_ms": int(stream_state["enc_ms"]),
                }))

            async def _send_notice(msg_text: str, ok: bool = True):
                await safe_send(json.dumps({
                    "type": "system_notice",
                    "text": msg_text,
                    "ok": ok,
                }))

            def _notify_loop(ev: asyncio.Event):
                if not session_stop.is_set() and not loop.is_closed():
                    try:
                        loop.call_soon_threadsafe(ev.set)
                    except RuntimeError:
                        pass

            # Потоковый аудио-захват WASAPI Loopback
            audio_pending = {"bytes": None}
            audio_busy = {"active": False}

            async def _flush_audio():
                try:
                    pkt = audio_pending["bytes"]
                    if pkt and not session_stop.is_set():
                        async with send_lock:
                            await ws.send(pkt)
                except Exception:
                    pass
                finally:
                    audio_busy["active"] = False

            def _on_audio_packet(pkt: bytes):
                if session_stop.is_set() or loop.is_closed() or not authed:
                    return
                audio_pending["bytes"] = pkt
                if not audio_busy["active"]:
                    audio_busy["active"] = True
                    try:
                        asyncio.run_coroutine_threadsafe(_flush_audio(), loop)
                    except RuntimeError:
                        audio_busy["active"] = False

            def _on_audio_status(active: bool, message: str):
                self._emit("audio_status", active)
                self._emit("log", message)
                if not session_stop.is_set() and not loop.is_closed():
                    try:
                        asyncio.run_coroutine_threadsafe(
                            safe_send(json.dumps({
                                "type": "audio_status",
                                "enabled": active,
                                "message": message,
                            })),
                            loop,
                        )
                    except RuntimeError:
                        pass

            audio_streamer = ptools.WasapiAudioStreamer(_on_audio_packet, _on_audio_status)

            def _encode_jpeg_bytes(frame_data, is_np_bgr: bool, mw_target: int, q: int, true_color: bool):
                """Быстрое сжатие JPEG: SIMD OpenCV (4:2:0 по умолчанию) или Pillow в качестве резерва."""
                if _HAS_CV2 and _HAS_NP and is_np_bgr:
                    arr = frame_data
                    h, w = arr.shape[:2]
                    if w > mw_target:
                        nh = max(2, int(h * (mw_target / float(w))))
                        arr = _cv2.resize(arr, (mw_target, nh), interpolation=_cv2.INTER_LINEAR)
                    params = [int(_cv2.IMWRITE_JPEG_QUALITY), int(q)]
                    sf_key = getattr(_cv2, "IMWRITE_JPEG_SAMPLING_FACTOR", None)
                    if sf_key is not None:
                        if true_color:
                            sf_val = getattr(_cv2, "IMWRITE_JPEG_SAMPLING_FACTOR_444", 0)
                        else:
                            sf_val = getattr(_cv2, "IMWRITE_JPEG_SAMPLING_FACTOR_420", 0)
                        if sf_val:
                            params.extend([int(sf_key), int(sf_val)])
                    ok, enc = _cv2.imencode(".jpg", arr, params)
                    return enc.tobytes() if ok else None

                # Резерв Pillow (4:2:0 для высокого FPS, 4:4:4 только при True Color)
                img = frame_data
                if img.width > mw_target:
                    nh = max(2, int(img.height * (mw_target / img.width)))
                    try:
                        img = img.resize((mw_target, nh), _RESAMPLE_BILINEAR, reducing_gap=2.0)
                    except TypeError:
                        img = img.resize((mw_target, nh), _RESAMPLE_BILINEAR)
                chroma = 0 if true_color else 2
                local_buf = io.BytesIO()
                img.save(local_buf, format="JPEG", quality=q, optimize=False, subsampling=chroma)
                return local_buf.getvalue()

            def capture_worker():
                """Низколатентный захват: DXGI/MSS -> прямой NVENC/x264 H.264 (или откат на Turbo-JPEG) -> UDP/WS."""
                seq_counter = 0
                last_sig = None
                last_emit_time = 0.0
                cpu_cnt = os.cpu_count() or 2
                workers = 2 if cpu_cnt >= 3 else 1
                pending_lock = threading.Lock()
                pending_count = {"n": 0}
                pool = ThreadPoolExecutor(max_workers=workers)
                h264_enc = None
                h264_failed_permanent = False
                h264_err_count = 0
                cap_fps_count = 0
                cap_fps_t0 = time.monotonic()

                def _emit_info_async():
                    if not session_stop.is_set() and not loop.is_closed():
                        try:
                            asyncio.run_coroutine_threadsafe(_send_stream_info(), loop)
                        except RuntimeError:
                            pass

                def _close_h264():
                    nonlocal h264_enc
                    if h264_enc is not None:
                        try:
                            h264_enc.close()
                        except Exception:
                            pass
                        h264_enc = None

                def _target_even_dims(src_w: int, src_h: int, max_w: int) -> tuple[int, int]:
                    if src_w > max_w:
                        tw = max_w
                        th = int(src_h * (max_w / float(src_w)))
                    else:
                        tw, th = src_w, src_h
                    return max(320, (tw // 2) * 2), max(180, (th // 2) * 2)

                def _submit_jpeg_encode(seq_id: int, payload, is_np_bgr: bool, mw_target: int, q: int, true_color: bool, send_ts_ms: int):
                    def _job():
                        try:
                            et0 = time.monotonic()
                            data = _encode_jpeg_bytes(payload, is_np_bgr, mw_target, q, true_color)
                            enc_ms = max(1, int((time.monotonic() - et0) * 1000))
                            stream_state["enc_ms"] = enc_ms
                            if data:
                                use_udp = (
                                    udp_sender.has_live_client()
                                    and not cfg["udp_fallback"]
                                    and cfg["transport_mode"] != "ws_only"
                                )
                                if use_udp:
                                    udp_sender.send_frame(seq_id, data, is_h264=False, is_keyframe=True, send_ts_ms=send_ts_ms, enc_ms=enc_ms)
                                    stream_state["transport"] = "udp"
                                else:
                                    stream_state["transport"] = "ws"
                                    with frame_lock:
                                        if seq_id > latest_frame["seq"]:
                                            latest_frame["bytes"] = data
                                            latest_frame["seq"] = seq_id
                                            latest_frame["is_h264"] = False
                                            latest_frame["is_key"] = True
                                    _notify_loop(frame_ready)
                        except Exception:
                            pass
                        finally:
                            with pending_lock:
                                pending_count["n"] = max(0, pending_count["n"] - 1)

                    with pending_lock:
                        if pending_count["n"] >= workers + 1:
                            return False
                        pending_count["n"] += 1
                    pool.submit(_job)
                    return True

                dx_cam = None
                dx_video_mode = False
                dx_target_fps = 0
                use_dxgi = False
                dx_idx = max(0, capture_state["idx"] - 1)

                def _try_open_dxcam(target_mon_idx: int, target_fps: int):
                    nonlocal dx_video_mode, dx_target_fps
                    if not (_HAS_DXCAM and _HAS_NP):
                        return None
                    try:
                        cam = _dxcam.create(output_idx=max(0, target_mon_idx - 1), output_color="BGR")
                        eff_fps = max(30, min(144, int(target_fps)))
                        try:
                            cam.start(target_fps=eff_fps, video_mode=True)
                            dx_video_mode = True
                            dx_target_fps = eff_fps
                        except Exception:
                            dx_video_mode = False
                            dx_target_fps = 0
                        return cam
                    except Exception:
                        dx_video_mode = False
                        dx_target_fps = 0
                        return None

                def _close_dxcam():
                    nonlocal dx_cam, dx_video_mode, dx_target_fps
                    if dx_cam is not None:
                        try:
                            dx_cam.stop()
                        except Exception:
                            pass
                        try:
                            del dx_cam
                        except Exception:
                            pass
                        dx_cam = None
                    dx_video_mode = False
                    dx_target_fps = 0

                try:
                    dx_cam = _try_open_dxcam(capture_state["idx"], cfg["fps"])
                    use_dxgi = dx_cam is not None
                    cap_name = "DXGI-Video" if (use_dxgi and dx_video_mode) else ("DXGI" if use_dxgi else "MSS")
                    enc_hint = pvideo.detect_available_encoders()[0].upper() if pvideo.has_pyav() else "JPEG"
                    self._emit("log", f"Движок: {cap_name} + {enc_hint} (макс. скорость)")

                    with mss.mss() as sct:
                        idx = capture_state["idx"] if 1 <= capture_state["idx"] < len(sct.monitors) else 1
                        mon = sct.monitors[idx]
                        capture_state["dirty"] = False
                        dx_miss = 0
                        while not session_stop.is_set() and not self._stop_event.is_set():
                            if not authed:
                                time.sleep(0.02)
                                continue
                            if capture_state["dirty"]:
                                idx = capture_state["idx"] if 1 <= capture_state["idx"] < len(sct.monitors) else 1
                                mon = sct.monitors[idx]
                                capture_state["dirty"] = False
                                last_sig = None
                                stream_state["force_idr"] = True
                                if _HAS_DXCAM and idx - 1 != dx_idx:
                                    _close_dxcam()
                                    dx_idx = max(0, idx - 1)
                                    dx_cam = _try_open_dxcam(idx, cfg["fps"])
                                    use_dxgi = dx_cam is not None

                            t0 = time.monotonic()
                            if cfg["auto_quality"]:
                                mw_target, q = auto_tiers[auto_state["tier"]]
                            else:
                                q = cfg["quality"]
                                mw_target = cfg["max_width"]
                            fps_target = cfg["fps"]
                            eff_dx_fps = max(30, min(144, int(fps_target)))
                            if use_dxgi and dx_cam is not None and dx_video_mode and abs(eff_dx_fps - dx_target_fps) >= 15:
                                try:
                                    dx_cam.stop()
                                    dx_cam.start(target_fps=eff_dx_fps, video_mode=True)
                                    dx_target_fps = eff_dx_fps
                                except Exception:
                                    dx_video_mode = False
                            true_color = bool(cfg["true_color"])
                            frame_interval = 1.0 / max(15, fps_target)
                            want_h264 = (
                                cfg["codec_mode"] == "auto_h264"
                                and not h264_failed_permanent
                                and pvideo.has_pyav()
                                and _HAS_NP
                            )

                            # Инициализация или переконфигурация H.264 кодера (NVENC -> x264)
                            if want_h264:
                                ew, eh = _target_even_dims(mon_info["width"], mon_info["height"], mw_target)
                                eff_br = max(3, min(40, int(auto_state["eff_bitrate"])))
                                if h264_enc is None:
                                    try:
                                        h264_enc = pvideo.LowLatencyH264Encoder(ew, eh, fps=fps_target, bitrate_mbps=eff_br)
                                        stream_state["codec"] = "h264"
                                        stream_state["encoder"] = h264_enc.encoder_name
                                        stream_state["dirty"] = False
                                        self._emit("log", f"H.264 активен: {h264_enc.encoder_name.upper()} {ew}×{eh} @ {eff_br} Мбит/с")
                                        _emit_info_async()
                                    except Exception as exc:
                                        h264_failed_permanent = True
                                        want_h264 = False
                                        stream_state["codec"] = "jpeg"
                                        stream_state["encoder"] = "jpeg"
                                        self._emit("log", f"H.264 недоступен ({exc}) — откат на Turbo-JPEG")
                                        _emit_info_async()
                                else:
                                    try:
                                        if h264_enc.reconfigure(ew, eh, fps_target, eff_br):
                                            self._emit("log", f"H.264 перенастроен: {ew}×{eh}, {fps_target} FPS, {eff_br} Мбит/с")
                                            _emit_info_async()
                                    except Exception:
                                        pass
                            elif h264_enc is not None:
                                _close_h264()
                                stream_state["codec"] = "jpeg"
                                stream_state["encoder"] = "jpeg"
                                _emit_info_async()

                            if want_h264 and h264_enc is not None and stream_state["force_idr"]:
                                h264_enc.force_idr()
                                stream_state["force_idr"] = False

                            # Захват кадра (DXGI приоритетно, MSS в качестве надёжного резерва)
                            captured_np = None
                            captured_pil = None
                            if use_dxgi and dx_cam is not None:
                                try:
                                    fr = dx_cam.get_latest_frame() if dx_video_mode else dx_cam.grab()
                                    if fr is not None:
                                        captured_np = fr
                                        dx_miss = 0
                                        last_emit_time = t0
                                    else:
                                        dx_miss += 1
                                        if (t0 - last_emit_time) >= 0.25 and dx_miss > 18:
                                            shot = sct.grab(mon)
                                            arr = _np.frombuffer(shot.bgra, dtype=_np.uint8).reshape(shot.height, shot.width, 4)
                                            captured_np = arr[:, :, :3].copy()
                                            last_emit_time = t0
                                except Exception:
                                    _close_dxcam()
                                    use_dxgi = False
                                    self._emit("log", "DXGI недоступен — переключение на MSS")

                            if captured_np is None and captured_pil is None and not use_dxgi:
                                shot = sct.grab(mon)
                                if _HAS_NP and (want_h264 or _HAS_CV2):
                                    arr = _np.frombuffer(shot.bgra, dtype=_np.uint8).reshape(shot.height, shot.width, 4)
                                    sig = zlib.crc32(arr[::48, ::48, 0].tobytes())
                                    if sig == last_sig and (t0 - last_emit_time) < 0.40 and not stream_state["force_idr"]:
                                        delay = max(0.001, frame_interval - (time.monotonic() - t0))
                                        time.sleep(delay)
                                        continue
                                    last_sig = sig
                                    captured_np = arr[:, :, :3] if want_h264 else arr[:, :, :3].copy()
                                    last_emit_time = t0
                                else:
                                    sig = zlib.crc32(shot.raw[::2039])
                                    if sig == last_sig and (t0 - last_emit_time) < 0.40:
                                        delay = max(0.001, frame_interval - (time.monotonic() - t0))
                                        time.sleep(delay)
                                        continue
                                    last_sig = sig
                                    captured_pil = Image.frombuffer("RGB", shot.size, shot.bgra, "raw", "BGRX", 0, 1).copy()
                                    last_emit_time = t0

                            send_ts_ms = int(time.monotonic() * 1000) & 0xFFFFFFFF

                            if captured_np is not None and want_h264 and h264_enc is not None:
                                try:
                                    et0 = time.monotonic()
                                    res = h264_enc.encode_bgr(captured_np)
                                    enc_ms = max(1, int((time.monotonic() - et0) * 1000))
                                    stream_state["enc_ms"] = enc_ms
                                    h264_err_count = 0
                                    if res is not None:
                                        nal_bytes, is_key = res
                                        seq_counter += 1
                                        use_udp = (
                                            udp_sender.has_live_client()
                                            and not cfg["udp_fallback"]
                                            and cfg["transport_mode"] != "ws_only"
                                        )
                                        if use_udp:
                                            udp_sender.send_frame(
                                                seq_counter,
                                                nal_bytes,
                                                is_h264=True,
                                                is_keyframe=is_key,
                                                send_ts_ms=send_ts_ms,
                                                enc_ms=enc_ms,
                                            )
                                            if stream_state["transport"] != "udp":
                                                stream_state["transport"] = "udp"
                                                _emit_info_async()
                                            cap_fps_count += 1
                                        else:
                                            if stream_state["transport"] != "ws":
                                                stream_state["transport"] = "ws"
                                                _emit_info_async()
                                            packed = pvideo.pack_ws_h264(seq_counter, nal_bytes, is_key, send_ts_ms, enc_ms)
                                            with frame_lock:
                                                # Если предыдущий WS H.264 кадр ещё не ушёл, запрашиваем IDR чтобы не было артефактов
                                                if latest_frame.get("unconsumed") and latest_frame.get("is_h264") and not is_key:
                                                    h264_enc.force_idr()
                                                latest_frame["bytes"] = packed
                                                latest_frame["seq"] = seq_counter
                                                latest_frame["is_h264"] = True
                                                latest_frame["is_key"] = is_key
                                                latest_frame["unconsumed"] = True
                                            _notify_loop(frame_ready)
                                except Exception as exc:
                                    h264_err_count += 1
                                    if h264_err_count >= 5:
                                        _close_h264()
                                        h264_failed_permanent = True
                                        stream_state["codec"] = "jpeg"
                                        stream_state["encoder"] = "jpeg"
                                        self._emit("log", f"Сбой H.264 ({exc}) — переключение на Turbo-JPEG")
                                        _emit_info_async()
                            elif captured_np is not None:
                                seq_counter += 1
                                _submit_jpeg_encode(seq_counter, captured_np.copy(), True, mw_target, q, true_color, send_ts_ms)
                            elif captured_pil is not None:
                                seq_counter += 1
                                _submit_jpeg_encode(seq_counter, captured_pil, False, mw_target, q, true_color, send_ts_ms)

                            now_m = time.monotonic()
                            if now_m - cap_fps_t0 >= 1.0 and stream_state["transport"] == "udp":
                                self._emit("fps", int(cap_fps_count / max(0.001, now_m - cap_fps_t0)))
                                cap_fps_count = 0
                                cap_fps_t0 = now_m

                            delay = frame_interval - (time.monotonic() - t0)
                            if delay > 0.001:
                                time.sleep(delay)
                except Exception as exc:
                    if not session_stop.is_set():
                        self._emit("log", f"Захват экрана остановлен: {exc}")
                finally:
                    _close_h264()
                    _close_dxcam()
                    pool.shutdown(wait=False)

            capture_thread = threading.Thread(target=capture_worker, daemon=True)
            capture_thread.start()

            def _apply_cfg(src: dict):
                cfg["quality"] = max(35, min(95, int(src.get("quality", cfg["quality"]))))
                cfg["max_width"] = max(640, min(3840, int(src.get("max_width", cfg["max_width"]))))
                cfg["fps"] = max(15, min(144, int(src.get("fps", cfg["fps"]))))
                if "true_color" in src:
                    cfg["true_color"] = bool(src.get("true_color"))
                if "auto_quality" in src:
                    cfg["auto_quality"] = bool(src.get("auto_quality"))
                if "codec" in src:
                    c = str(src.get("codec", "auto_h264")).lower()
                    cfg["codec_mode"] = "jpeg_only" if c in ("jpeg", "jpeg_only") else "auto_h264"
                    stream_state["force_idr"] = True
                if "transport" in src:
                    tr = str(src.get("transport", "auto_udp")).lower()
                    cfg["transport_mode"] = "ws_only" if tr in ("ws", "ws_only") else "auto_udp"
                    if cfg["transport_mode"] == "ws_only":
                        stream_state["transport"] = "ws"
                        stream_state["force_idr"] = True
                    else:
                        cfg["udp_fallback"] = False
                if "bitrate_mbps" in src:
                    br = max(3, min(40, int(src.get("bitrate_mbps", cfg["bitrate_mbps"]))))
                    cfg["bitrate_mbps"] = br
                    auto_state["eff_bitrate"] = br

            def _close_upload():
                fh = upload_state.get("fh")
                if fh is not None:
                    try:
                        fh.close()
                    except Exception:
                        pass
                upload_state["fh"] = None

            async def _stream_file_download(req_name: str):
                try:
                    path = ptools.safe_join_pulsedeck(req_name)
                    if not os.path.isfile(path):
                        await _send_notice(f"Файл не найден: {req_name}", ok=False)
                        return
                    total = os.path.getsize(path)
                    fname = os.path.basename(path)
                    await safe_send(json.dumps({
                        "type": "file_download_start",
                        "name": fname,
                        "size": total,
                    }))
                    chunk_size = 48 * 1024
                    with open(path, "rb") as fh:
                        while not session_stop.is_set():
                            chunk = fh.read(chunk_size)
                            if not chunk:
                                break
                            b64 = base64.b64encode(chunk).decode("ascii")
                            await safe_send(json.dumps({
                                "type": "file_download_chunk",
                                "name": fname,
                                "data": b64,
                            }))
                            await asyncio.sleep(0.002)
                    await safe_send(json.dumps({
                        "type": "file_download_end",
                        "name": fname,
                        "size": total,
                    }))
                    self._emit("log", f"Файл отправлен на телефон: {fname} ({total} байт)")
                except Exception as exc:
                    await _send_notice(f"Ошибка отправки файла: {exc}", ok=False)

            try:
                if authed:
                    await safe_send(_make_ready_payload())

                async def recv_loop():
                    nonlocal authed, mouse_logged
                    async for raw in ws:
                        if not isinstance(raw, str):
                            continue
                        msg = json.loads(raw)
                        t = msg.get("type")
                        if t == "ack":
                            ack_state["enabled"] = True
                            if ack_state["in_flight"] > 0:
                                ack_state["in_flight"] -= 1
                            if ack_state["times"]:
                                sent_t = ack_state["times"].popleft()
                                rtt_ms = (time.monotonic() - sent_t) * 1000.0
                                auto_state["rtt_ms"] = (auto_state["rtt_ms"] * 0.7) + (rtt_ms * 0.3)
                                if cfg["auto_quality"]:
                                    if auto_state["rtt_ms"] > 115.0:
                                        auto_state["slow"] += 1
                                        auto_state["fast"] = 0
                                        if auto_state["slow"] >= 3 and auto_state["tier"] > 0:
                                            auto_state["tier"] -= 1
                                            auto_state["slow"] = 0
                                    elif auto_state["rtt_ms"] < 45.0:
                                        auto_state["fast"] += 1
                                        auto_state["slow"] = 0
                                        if auto_state["fast"] >= 10 and auto_state["tier"] < len(auto_tiers) - 1:
                                            auto_state["tier"] += 1
                                            auto_state["fast"] = 0
                            ack_event.set()
                        elif t == "ping":
                            await safe_send(json.dumps({"type": "pong", "ts": msg.get("ts", 0)}))
                        elif t == "hello":
                            if password and msg.get("password", "") != password:
                                await safe_send(json.dumps({"type": "error", "message": "Неверный пароль хоста"}))
                                self._emit("log", f"Отказ {client_ip}: неверный пароль")
                                await ws.close()
                                return
                            _apply_cfg(msg)
                            if not authed:
                                authed = True
                                await safe_send(_make_ready_payload())
                            self._emit(
                                "log",
                                f"Клиент {client_ip}: {cfg['max_width']}px, Q={cfg['quality']}, {cfg['fps']} FPS"
                                + (" [Авто]" if cfg["auto_quality"] else "")
                                + (" [4:4:4]" if cfg["true_color"] else ""),
                            )
                        elif t == "request_idr":
                            stream_state["force_idr"] = True
                        elif t == "udp_fallback":
                            cfg["udp_fallback"] = True
                            stream_state["transport"] = "ws"
                            stream_state["force_idr"] = True
                            await _send_stream_info()
                            self._emit("log", "UDP недоступен на клиенте — видео идёт через WebSocket")
                        elif t == "udp_stats":
                            loss_pct = max(0.0, min(100.0, float(msg.get("loss_pct", 0.0))))
                            auto_state["loss_pct"] = loss_pct
                            base_br = int(cfg["bitrate_mbps"])
                            if loss_pct > 5.0:
                                auto_state["eff_bitrate"] = max(4, int(auto_state["eff_bitrate"] * 0.78))
                            elif loss_pct > 1.5:
                                auto_state["eff_bitrate"] = max(4, int(auto_state["eff_bitrate"] * 0.90))
                            elif loss_pct < 0.5 and auto_state["eff_bitrate"] < base_br:
                                auto_state["eff_bitrate"] = min(base_br, auto_state["eff_bitrate"] + 1)
                        elif t == "config":
                            _apply_cfg(msg)
                            await _send_stream_info()
                            self._emit(
                                "log",
                                f"Поток: {cfg['max_width']}px, {cfg['fps']} FPS, {cfg['bitrate_mbps']} Мбит/с, "
                                f"{cfg['codec_mode']}/{cfg['transport_mode']}",
                            )
                        elif not authed:
                            continue
                        elif t == "switch_monitor":
                            req_idx = int(msg.get("index", 1))
                            _refresh_mon_info(req_idx)
                            await safe_send(_make_ready_payload())
                            await _send_notice(f"Переключено на экран {capture_state['idx']} ({mon_info['width']}×{mon_info['height']})")
                        elif t == "set_resolution":
                            w = int(msg.get("width", 1920))
                            h = int(msg.get("height", 1080))
                            ok, note = ptools.set_windows_resolution(w, h)
                            if ok:
                                time.sleep(0.25)
                                _refresh_mon_info(capture_state["idx"])
                                await safe_send(_make_ready_payload())
                            await _send_notice(note, ok=ok)
                            self._emit("log", note)
                        elif t == "restore_resolution":
                            ok = ptools.restore_windows_resolution()
                            if ok:
                                time.sleep(0.25)
                                _refresh_mon_info(capture_state["idx"])
                                await safe_send(_make_ready_payload())
                            await _send_notice(
                                "Родное разрешение ПК восстановлено" if ok else "Разрешение не менялось",
                                ok=ok,
                            )
                        elif t == "clipboard_get":
                            clip = ptools.get_clipboard_text()
                            await safe_send(json.dumps({"type": "clipboard_data", "text": clip}))
                        elif t == "clipboard_set":
                            val = str(msg.get("text", ""))
                            ok = ptools.set_clipboard_text(val)
                            await _send_notice("Буфер обмена ПК обновлён" if ok else "Не удалось записать буфер ПК", ok=ok)
                        elif t == "text_unicode":
                            val = str(msg.get("value", ""))
                            if val:
                                ptools.set_clipboard_text(val)
                                time.sleep(0.025)
                                if _USER32 is not None:
                                    _native_key_state("ctrl", True)
                                    _native_key_state("v", True)
                                    time.sleep(0.02)
                                    _native_key_state("v", False)
                                    _native_key_state("ctrl", False)
                                else:
                                    pyautogui.hotkey("ctrl", "v")
                        elif t == "chat_msg":
                            txt = str(msg.get("text", "")).strip()
                            if txt:
                                ts = int(msg.get("ts", time.time() * 1000))
                                self._emit("chat_in", {"text": txt, "ts": ts, "from": client_ip})
                        elif t == "file_list":
                            await safe_send(json.dumps({
                                "type": "file_list_data",
                                "files": ptools.list_shared_files(),
                                "folder": ptools.get_pulsedeck_dir(),
                            }))
                        elif t == "file_upload_start":
                            _close_upload()
                            try:
                                fname = ptools.safe_filename(msg.get("name", "upload.bin"))
                                path = ptools.safe_join_pulsedeck(fname)
                                upload_state["fh"] = open(path, "wb")
                                upload_state["name"] = fname
                                upload_state["path"] = path
                                upload_state["size"] = 0
                            except Exception as exc:
                                await _send_notice(f"Ошибка приёма файла: {exc}", ok=False)
                        elif t == "file_upload_chunk":
                            fh = upload_state.get("fh")
                            b64 = msg.get("data", "")
                            if fh is not None and b64:
                                try:
                                    chunk = base64.b64decode(b64)
                                    fh.write(chunk)
                                    upload_state["size"] += len(chunk)
                                except Exception as exc:
                                    _close_upload()
                                    await _send_notice(f"Ошибка записи файла: {exc}", ok=False)
                        elif t == "file_upload_end":
                            if upload_state.get("fh") is not None:
                                fname = upload_state["name"]
                                sz = upload_state["size"]
                                _close_upload()
                                self._emit("log", f"Файл получен от телефона: {fname} ({sz} байт)")
                                await safe_send(json.dumps({
                                    "type": "file_upload_done",
                                    "name": fname,
                                    "size": sz,
                                }))
                                await safe_send(json.dumps({
                                    "type": "file_list_data",
                                    "files": ptools.list_shared_files(),
                                    "folder": ptools.get_pulsedeck_dir(),
                                }))
                                await _send_notice(f"Файл сохранён: {fname}")
                        elif t == "file_download_request":
                            req_name = str(msg.get("name", ""))
                            asyncio.create_task(_stream_file_download(req_name))
                        elif t == "audio_toggle":
                            enable = bool(msg.get("enabled", False))
                            if enable:
                                audio_streamer.start()
                            else:
                                audio_streamer.stop()
                        elif t == "privacy_toggle":
                            enable = bool(msg.get("enabled", False))
                            privacy_on["enabled"] = enable
                            self._emit("privacy", enable)
                            await safe_send(json.dumps({"type": "privacy_status", "enabled": enable}))
                            await _send_notice("Чёрный экран приватности включён" if enable else "Экран ПК снова виден")
                        elif t == "input_lock_toggle":
                            enable = bool(msg.get("enabled", False))
                            ok, note = ptools.set_local_input_locked(enable)
                            actual = enable if ok else input_locked["enabled"]
                            if ok:
                                input_locked["enabled"] = enable
                            self._emit("input_lock_status", actual)
                            await safe_send(json.dumps({"type": "input_lock_status", "enabled": actual}))
                            await _send_notice(note, ok=ok)
                        elif t == "system_action":
                            act = str(msg.get("action", "")).lower().strip()
                            if act == "minimize_all":
                                handle_input_event({"type": "shortcut", "keys": ["win", "d"]}, mon_info["left"], mon_info["top"], mon_info["width"], mon_info["height"])
                                await _send_notice("Показан рабочий стол (Win+D)")
                            elif act == "alt_tab":
                                handle_input_event({"type": "shortcut", "keys": ["alt", "tab"]}, mon_info["left"], mon_info["top"], mon_info["width"], mon_info["height"])
                                await _send_notice("Переключение окон (Alt+Tab)")
                            else:
                                ok, note = ptools.run_system_command(act, mon_info, mss, Image)
                                await _send_notice(note, ok=ok)
                                self._emit("log", note)
                                if act == "screenshot" and ok:
                                    await safe_send(json.dumps({
                                        "type": "file_list_data",
                                        "files": ptools.list_shared_files(),
                                        "folder": ptools.get_pulsedeck_dir(),
                                    }))
                        else:
                            if not mouse_logged and t in ("mouse_abs", "mouse_rel", "mouse_btn", "mouse_click"):
                                mouse_logged = True
                                self._emit("log", "Управление мышью активно")
                            handle_input_event(
                                msg,
                                mon_info["left"],
                                mon_info["top"],
                                mon_info["width"],
                                mon_info["height"],
                            )

                async def send_loop():
                    last_sent_seq = 0
                    frame_count = 0
                    fps_t0 = time.monotonic()
                    while not self._stop_event.is_set() and not session_stop.is_set():
                        # Компактное окно (1–2 кадра в полёте) для минимальной задержки без bufferbloat
                        max_in_flight = 2 if stream_state["codec"] == "h264" else 2
                        if ack_state["enabled"] and ack_state["in_flight"] >= max_in_flight:
                            ack_event.clear()
                            try:
                                await asyncio.wait_for(ack_event.wait(), timeout=0.025)
                            except asyncio.TimeoutError:
                                ack_state["in_flight"] = max(0, ack_state["in_flight"] - 1)
                            continue
                        try:
                            await asyncio.wait_for(frame_ready.wait(), timeout=0.25)
                        except asyncio.TimeoutError:
                            continue
                        frame_ready.clear()
                        with frame_lock:
                            seq = latest_frame["seq"]
                            data = latest_frame["bytes"]
                            latest_frame["unconsumed"] = False
                        if not data or seq == last_sent_seq:
                            continue
                        last_sent_seq = seq
                        if ack_state["enabled"]:
                            ack_state["in_flight"] += 1
                            ack_state["times"].append(time.monotonic())
                        await safe_send(data)

                        frame_count += 1
                        now = time.monotonic()
                        if now - fps_t0 >= 1.0:
                            if stream_state["transport"] != "udp":
                                actual_fps = int(frame_count / max(0.001, now - fps_t0))
                                self._emit("fps", actual_fps)
                            frame_count = 0
                            fps_t0 = now

                recv_task = asyncio.create_task(recv_loop())
                send_task = asyncio.create_task(send_loop())
                done, pending = await asyncio.wait(
                    {recv_task, send_task}, return_when=asyncio.FIRST_COMPLETED
                )
                for task in pending:
                    task.cancel()
                for task in done:
                    try:
                        task.result()
                    except Exception:
                        pass
            except Exception as exc:
                self._emit("log", f"Сессия {client_ip} завершена: {exc}")
            finally:
                session_stop.set()
                udp_sender.close()
                if self._active_send is safe_send:
                    self._active_send = None
                audio_streamer.stop()
                _close_upload()
                if privacy_on["enabled"]:
                    self._emit("privacy", False)
                if input_locked["enabled"]:
                    ptools.set_local_input_locked(False)
                    self._emit("input_lock_status", False)
                ptools.restore_windows_resolution()
                reset_all_inputs()
                active_clients = max(0, active_clients - 1)
                self._emit("clients", active_clients)
                self._emit("fps", 0)
                self._emit("log", f"Отключён {client_ip}")

        async def discovery_loop():
            sock = None
            try:
                sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
                sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                sock.bind(("0.0.0.0", 8766))
                sock.setblocking(False)
                self._emit("log", "Автопоиск в Wi-Fi активен (UDP 8766)")
                loop = asyncio.get_running_loop()
                while not self._stop_event.is_set():
                    try:
                        data, addr = await asyncio.wait_for(loop.sock_recvfrom(sock, 1024), timeout=0.6)
                    except asyncio.TimeoutError:
                        continue
                    if b"PULSEDECK_DISCOVER" in data:
                        reply = json.dumps(
                            {
                                "app": "PulseDeck",
                                "name": socket.gethostname(),
                                "port": port,
                                "host_id": cached_host_id,
                                "mac": cached_mac,
                                "tailscale_ip": cached_tailscale_ip,
                            }
                        ).encode("utf-8")
                        await loop.sock_sendto(sock, reply, addr)
            except Exception as exc:
                self._emit("log", f"Автопоиск UDP 8766 недоступен: {exc}")
            finally:
                if sock:
                    try:
                        sock.close()
                    except Exception:
                        pass

        async with websockets.serve(
            handle_client,
            "0.0.0.0",
            port,
            max_size=None,
            ping_interval=None,
        ):
            self._emit("started", port)
            lan_urls = ", ".join(f"ws://{ip}:{port}/stream" for ip, _lbl in cached_ips[:4])
            self._emit("log", f"Сервер запущен (порт {port}). Для IP: {lan_urls}")
            disc_task = asyncio.create_task(discovery_loop())
            await self._stop_event.wait()
            disc_task.cancel()
            try:
                await disc_task
            except asyncio.CancelledError:
                pass


class CloudflareTunnelManager:
    """Управляет бесплатным Cloudflare Quick Tunnel (wss:// без проброса портов)."""

    _URL_RE = re.compile(r"https://([a-z0-9-]+(?:\.[a-z0-9-]+)*\.trycloudflare\.com)", re.I)

    def __init__(self, ui_queue: "queue.Queue[tuple]"):
        self.ui_queue = ui_queue
        self._proc = None
        self._thread = None
        self._stopping = False
        self.running = False
        self.current_url = ""

    def _emit(self, kind: str, payload):
        self.ui_queue.put((kind, payload))

    @staticmethod
    def _writable_dir() -> str:
        if sys.platform.startswith("win"):
            base = os.environ.get("LOCALAPPDATA") or os.path.expanduser("~")
            path = os.path.join(base, "PulseDeck")
        else:
            path = os.path.join(os.path.expanduser("~"), ".local", "share", "pulsedeck")
        os.makedirs(path, exist_ok=True)
        return path

    @classmethod
    def find_binary(cls):
        name = "cloudflared.exe" if sys.platform.startswith("win") else "cloudflared"
        app_dir = (
            os.path.dirname(os.path.abspath(sys.executable))
            if getattr(sys, "frozen", False)
            else os.path.dirname(os.path.abspath(__file__))
        )
        candidates = [
            os.path.join(app_dir, name),
            os.path.join(cls._writable_dir(), name),
        ]
        for candidate in candidates:
            if os.path.isfile(candidate):
                return candidate
        in_path = shutil.which("cloudflared")
        return in_path if in_path else None

    @staticmethod
    def download_url():
        machine = platform.machine().lower()
        if sys.platform.startswith("win"):
            arch = "386" if machine in ("x86", "i386", "i686") else "amd64"
            return (
                f"https://github.com/cloudflare/cloudflared/releases/latest/download/"
                f"cloudflared-windows-{arch}.exe"
            )
        if sys.platform.startswith("linux"):
            arch = "arm64" if machine in ("aarch64", "arm64") else "amd64"
            return (
                f"https://github.com/cloudflare/cloudflared/releases/latest/download/"
                f"cloudflared-linux-{arch}"
            )
        return None

    def start(self, port: int, allow_download: bool = False):
        if self.running:
            return
        self.running = True
        self._stopping = False
        self.current_url = ""
        self._thread = threading.Thread(
            target=self._run,
            args=(port, allow_download),
            daemon=True,
        )
        self._thread.start()

    def stop(self):
        self._stopping = True
        self.running = False
        self.current_url = ""
        proc = self._proc
        self._proc = None
        if proc and proc.poll() is None:
            try:
                proc.terminate()
                try:
                    proc.wait(timeout=2.0)
                except subprocess.TimeoutExpired:
                    proc.kill()
            except Exception:
                pass

    def _download_binary(self) -> str:
        url = self.download_url()
        if not url:
            raise RuntimeError(
                "Автозагрузка cloudflared не поддерживается для этой ОС. "
                "Установите cloudflared вручную (например: brew install cloudflared)."
            )
        name = "cloudflared.exe" if sys.platform.startswith("win") else "cloudflared"
        target = os.path.join(self._writable_dir(), name)
        tmp = target + ".download"
        self._emit("tunnel_status", "Скачивание cloudflared…")
        self._emit("log", "Скачивание официального клиента Cloudflare Tunnel…")
        req = urllib.request.Request(url, headers={"User-Agent": "PulseDeck-PC-Host"})
        with urllib.request.urlopen(req, timeout=60) as resp, open(tmp, "wb") as out:
            while not self._stopping:
                chunk = resp.read(65536)
                if not chunk:
                    break
                out.write(chunk)
        if self._stopping:
            try:
                os.remove(tmp)
            except OSError:
                pass
            raise InterruptedError("Отменено пользователем")
        os.replace(tmp, target)
        if not sys.platform.startswith("win"):
            os.chmod(target, 0o755)
        self._emit("log", f"cloudflared сохранён: {target}")
        return target

    def _run(self, port: int, allow_download: bool):
        emitted_url = False
        last_lines: list[str] = []
        try:
            binary = self.find_binary()
            if not binary:
                if not allow_download:
                    raise RuntimeError("cloudflared не найден.")
                binary = self._download_binary()

            if self._stopping:
                return

            self._emit("tunnel_status", "Создание туннеля…")
            self._emit("log", f"Запуск Cloudflare Tunnel для 127.0.0.1:{port}…")
            kwargs = {
                "stdout": subprocess.PIPE,
                "stderr": subprocess.STDOUT,
                "text": True,
                "errors": "ignore",
                "bufsize": 1,
            }
            if sys.platform.startswith("win"):
                kwargs["creationflags"] = 0x08000000  # CREATE_NO_WINDOW

            proc = subprocess.Popen(
                [binary, "tunnel", "--no-autoupdate", "--url", f"http://127.0.0.1:{port}"],
                **kwargs,
            )
            self._proc = proc

            assert proc.stdout is not None
            for raw_line in proc.stdout:
                if self._stopping:
                    break
                line = raw_line.strip()
                if line:
                    last_lines.append(line)
                    if len(last_lines) > 6:
                        last_lines.pop(0)
                if not emitted_url:
                    match = self._URL_RE.search(line)
                    if match:
                        emitted_url = True
                        wss_url = f"wss://{match.group(1)}"
                        self.current_url = wss_url
                        self._emit("tunnel_url", wss_url)
                        self._emit("log", f"Интернет-туннель готов: {wss_url}")

            proc.wait(timeout=3)
            if not self._stopping and not emitted_url:
                detail = last_lines[-1] if last_lines else "нет вывода от cloudflared"
                self._emit("error", f"Не удалось создать интернет-туннель: {detail}")
        except InterruptedError:
            pass
        except Exception as exc:
            if not self._stopping:
                self._emit("error", f"Ошибка интернет-туннеля: {exc}")
        finally:
            self._proc = None
            self.running = False
            self.current_url = ""
            self._emit("tunnel_stopped", None)


class PulseDeckHostApp:
    """Тёмный игровой интерфейс управления ПК-хостом PulseDeck."""

    BG = "#0A0E14"
    CARD = "#121821"
    CARD_ALT = "#1A2230"
    CYAN = "#00E5FF"
    LIME = "#69F0AE"
    PURPLE = "#B388FF"
    ERROR = "#FF5252"
    TEXT = "#F0F4F8"
    MUTED = "#8FA3B8"
    BORDER = "#283548"

    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title("PulseDeck PC Host")
        self.root.geometry("560x835")
        self.root.minsize(500, 760)
        self.root.configure(bg=self.BG)

        self.ui_queue: "queue.Queue[tuple]" = queue.Queue()
        self.server = HostServerController(self.ui_queue)
        self.tunnel = CloudflareTunnelManager(self.ui_queue)
        self._cfg = ptools.load_host_config()
        self.host_id = str(self._cfg.get("host_id") or ptools.get_host_id())
        self.primary_mac = ptools.get_primary_mac_address()
        self.monitors = list_monitors()
        self.ip_entries = get_all_local_ips()
        self.tailscale_ip = ptools.detect_tailscale_ip(self.ip_entries)
        self.local_ip = self.ip_entries[0][0]
        self.ip_choice_var = tk.StringVar(value=self._format_ip_entry(self.ip_entries[0]))
        self.public_ip_var = tk.StringVar(value="Внешний IP: проверка…")
        self.identity_var = tk.StringVar(value=self._format_identity_line())
        self.tunnel_url_var = tk.StringVar(value="Туннель выключен — нажмите кнопку ниже для доступа через 4G/5G")

        saved_mon_idx = int(self._cfg.get("monitor_idx", 1) or 1)
        default_mon_lbl = next((lbl for idx, lbl in self.monitors if idx == saved_mon_idx), self.monitors[0][1])
        self.port_var = tk.StringVar(value=str(self._cfg.get("port", 8765)))
        self.password_var = tk.StringVar(value=str(self._cfg.get("password", "")))
        self.monitor_var = tk.StringVar(value=default_mon_lbl)
        self.quality_var = tk.StringVar(value=str(self._cfg.get("quality", "Авто (адаптивное качество)")))
        self.fps_var = tk.StringVar(value=str(self._cfg.get("fps", 120)))
        self.win_autostart_var = tk.BooleanVar(value=ptools.get_windows_autostart())
        self.auto_serve_var = tk.BooleanVar(value=bool(self._cfg.get("auto_serve", True)))
        self.status_var = tk.StringVar(value="ОСТАНОВЛЕН")
        self.clients_var = tk.StringVar(value="0")
        self.actual_fps_var = tk.StringVar(value="0 FPS")
        self.tools_status_var = tk.StringVar(value="Звук: выкл • Приватность: выкл • Ввод: открыт")
        self._audio_active = False
        self._privacy_active = False
        self._input_locked = False
        self._privacy_win = None
        self._chat_win = None
        self._chat_text = None
        self._chat_history: list[tuple[str, str]] = []
        self._chat_unread = 0

        self._build_styles()
        self._build_ui()
        self.root.protocol("WM_DELETE_WINDOW", self._on_close)
        self._poll_queue()
        self._load_public_ip_async()
        if self.auto_serve_var.get() or ("--autostart" in sys.argv):
            self.root.after(450, self._auto_start_server_if_idle)

    def _format_identity_line(self) -> str:
        parts = [f"MAC: {self.primary_mac or '—'}"]
        if self.tailscale_ip:
            parts.append(f"Tailscale: {self.tailscale_ip}")
        parts.append(f"ID: {self.host_id[:8]}")
        return "  •  ".join(parts)

    def _save_current_config(self):
        try:
            port_val = int(self.port_var.get().strip()) if self.port_var.get().strip().isdigit() else 8765
            mon_label = self.monitor_var.get()
            mon_idx = next((idx for idx, lbl in self.monitors if lbl == mon_label), 1)
            fps_val = int(self.fps_var.get() or "120")
            self._cfg.update({
                "host_id": self.host_id,
                "port": port_val,
                "password": self.password_var.get(),
                "fps": fps_val,
                "quality": self.quality_var.get(),
                "monitor_idx": mon_idx,
                "auto_serve": bool(self.auto_serve_var.get()),
            })
            ptools.save_host_config(self._cfg)
        except Exception:
            pass

    def _on_toggle_win_autostart(self):
        want = bool(self.win_autostart_var.get())
        ok, msg = ptools.set_windows_autostart(want)
        if not ok:
            self.win_autostart_var.set(ptools.get_windows_autostart())
        self._append_log(msg)

    def _auto_start_server_if_idle(self):
        if not self.server.running:
            self._append_log("Автозапуск сервера (режим постоянного доступа)…")
            self._toggle_server()

    def _format_ip_entry(self, entry) -> str:
        ip, label = entry
        return f"{ip}  —  {label}"

    def _load_public_ip_async(self):
        def worker():
            pub = fetch_public_ip()
            if pub:
                self.ui_queue.put(("public_ip", pub))
            else:
                self.ui_queue.put(("public_ip", None))

        threading.Thread(target=worker, daemon=True).start()

    def _build_styles(self):
        style = ttk.Style()
        try:
            style.theme_use("clam")
        except Exception:
            pass
        style.configure("TCombobox", fieldbackground=self.CARD_ALT, background=self.CARD_ALT, foreground=self.TEXT)

    def _build_ui(self):
        pad = {"padx": 20, "pady": 6}

        # Header
        header = tk.Frame(self.root, bg=self.BG)
        header.pack(fill="x", padx=20, pady=(16, 4))

        title_col = tk.Frame(header, bg=self.BG)
        title_col.pack(side="left")
        tk.Label(
            title_col,
            text="PulseDeck PC Host",
            font=("Segoe UI", 20, "bold"),
            fg=self.CYAN,
            bg=self.BG,
        ).pack(anchor="w")
        tk.Label(
            title_col,
            text=f"ПК: {socket.gethostname()}  •  Сервер удалённого стола и игр",
            font=("Segoe UI", 9),
            fg=self.MUTED,
            bg=self.BG,
        ).pack(anchor="w")

        self.status_badge = tk.Label(
            header,
            textvariable=self.status_var,
            font=("Consolas", 9, "bold"),
            fg=self.MUTED,
            bg=self.CARD_ALT,
            padx=12,
            pady=6,
            relief="flat",
        )
        self.status_badge.pack(side="right", pady=6)

        # Connection card (Real IP & Adapter Selector)
        conn_card = tk.Frame(
            self.root,
            bg=self.CARD,
            highlightbackground=self.CYAN,
            highlightthickness=1,
            padx=16,
            pady=12,
        )
        conn_card.pack(fill="x", **pad)

        tk.Label(
            conn_card,
            text="РЕАЛЬНЫЙ IP ЭТОГО ПК (ВВЕДИТЕ В ПРИЛОЖЕНИИ НА ТЕЛЕФОНЕ)",
            font=("Consolas", 8, "bold"),
            fg=self.MUTED,
            bg=self.CARD,
        ).pack(anchor="w")

        addr_row = tk.Frame(conn_card, bg=self.CARD)
        addr_row.pack(fill="x", pady=(6, 6))

        self.addr_label = tk.Label(
            addr_row,
            text=f"{self.local_ip}:{self.port_var.get()}",
            font=("Consolas", 19, "bold"),
            fg=self.LIME,
            bg=self.CARD,
        )
        self.addr_label.pack(side="left")

        btn_box = tk.Frame(addr_row, bg=self.CARD)
        btn_box.pack(side="right")

        refresh_btn = tk.Button(
            btn_box,
            text="Обновить",
            command=self._refresh_ips,
            font=("Segoe UI", 9),
            bg=self.CARD_ALT,
            fg=self.MUTED,
            relief="flat",
            padx=10,
            pady=6,
            cursor="hand2",
        )
        refresh_btn.pack(side="left", padx=(0, 6))

        copy_btn = tk.Button(
            btn_box,
            text="Копировать IP",
            command=self._copy_ip,
            font=("Segoe UI", 9, "bold"),
            bg=self.CARD_ALT,
            fg=self.CYAN,
            activebackground=self.CYAN,
            activeforeground=self.BG,
            relief="flat",
            padx=12,
            pady=6,
            cursor="hand2",
        )
        copy_btn.pack(side="left")

        tk.Label(
            conn_card,
            text="Сетевой адаптер (выберите ваш Wi-Fi или Ethernet):",
            font=("Segoe UI", 8),
            fg=self.MUTED,
            bg=self.CARD,
        ).pack(anchor="w")

        self.ip_combo = ttk.Combobox(
            conn_card,
            textvariable=self.ip_choice_var,
            values=[self._format_ip_entry(e) for e in self.ip_entries],
            state="readonly",
        )
        self.ip_combo.pack(fill="x", pady=(2, 6), ipady=2)
        self.ip_combo.bind("<<ComboboxSelected>>", self._on_ip_selected)

        tk.Label(
            conn_card,
            textvariable=self.identity_var,
            font=("Consolas", 8),
            fg=self.CYAN,
            bg=self.CARD,
        ).pack(anchor="w", pady=(0, 4))

        fw_row = tk.Frame(conn_card, bg=self.CARD)
        fw_row.pack(fill="x", pady=(2, 4))

        tk.Label(
            fw_row,
            textvariable=self.public_ip_var,
            font=("Consolas", 8),
            fg=self.MUTED,
            bg=self.CARD,
        ).pack(side="left")

        fw_btn = tk.Button(
            fw_row,
            text="Открыть порт в Брандмауэре",
            command=self._open_firewall,
            font=("Segoe UI", 8, "bold"),
            bg=self.CARD_ALT,
            fg=self.PURPLE,
            relief="flat",
            padx=10,
            pady=4,
            cursor="hand2",
        )
        fw_btn.pack(side="right")

        tk.Label(
            conn_card,
            text="Дома: один Wi-Fi. Издалека (4G/5G): включите «Интернет-туннель (wss://)» ниже — без VPN и проброса портов.",
            font=("Segoe UI", 8),
            fg=self.MUTED,
            bg=self.CARD,
            wraplength=490,
            justify="left",
        ).pack(anchor="w", pady=(2, 4))

        meta_row = tk.Frame(conn_card, bg=self.CARD)
        meta_row.pack(fill="x", pady=(2, 0))
        tk.Label(
            meta_row,
            text=f"Геймпад: {VGAMEPAD_STATUS}",
            font=("Consolas", 8),
            fg=self.LIME if PAD else self.PURPLE,
            bg=self.CARD,
        ).pack(side="left")

        self.stats_label = tk.Label(
            meta_row,
            text="Клиентов: 0  •  0 FPS",
            font=("Consolas", 8, "bold"),
            fg=self.TEXT,
            bg=self.CARD,
        )
        self.stats_label.pack(side="right")

        # Settings card
        cfg_card = tk.Frame(
            self.root,
            bg=self.CARD,
            highlightbackground=self.BORDER,
            highlightthickness=1,
            padx=16,
            pady=14,
        )
        cfg_card.pack(fill="x", **pad)

        grid = tk.Frame(cfg_card, bg=self.CARD)
        grid.pack(fill="x")
        grid.columnconfigure(0, weight=1)
        grid.columnconfigure(1, weight=1)

        tk.Label(grid, text="Порт (TCP/WS)", font=("Segoe UI", 9), fg=self.MUTED, bg=self.CARD).grid(
            row=0, column=0, sticky="w"
        )
        tk.Label(grid, text="Пароль / PIN (необяз.)", font=("Segoe UI", 9), fg=self.MUTED, bg=self.CARD).grid(
            row=0, column=1, sticky="w", padx=(10, 0)
        )

        self.port_entry = tk.Entry(
            grid,
            textvariable=self.port_var,
            font=("Consolas", 11),
            bg=self.CARD_ALT,
            fg=self.TEXT,
            insertbackground=self.CYAN,
            relief="flat",
        )
        self.port_entry.grid(row=1, column=0, sticky="ew", pady=(3, 10), ipady=5)

        self.pass_entry = tk.Entry(
            grid,
            textvariable=self.password_var,
            font=("Consolas", 11),
            bg=self.CARD_ALT,
            fg=self.TEXT,
            insertbackground=self.CYAN,
            show="*",
            relief="flat",
        )
        self.pass_entry.grid(row=1, column=1, sticky="ew", padx=(10, 0), pady=(3, 10), ipady=5)

        tk.Label(grid, text="Монитор", font=("Segoe UI", 9), fg=self.MUTED, bg=self.CARD).grid(
            row=2, column=0, sticky="w"
        )
        tk.Label(grid, text="Целевой FPS", font=("Segoe UI", 9), fg=self.MUTED, bg=self.CARD).grid(
            row=2, column=1, sticky="w", padx=(10, 0)
        )

        self.mon_combo = ttk.Combobox(
            grid,
            textvariable=self.monitor_var,
            values=[m[1] for m in self.monitors],
            state="readonly",
        )
        self.mon_combo.grid(row=3, column=0, sticky="ew", pady=(3, 10), ipady=3)

        self.fps_combo = ttk.Combobox(
            grid,
            textvariable=self.fps_var,
            values=["30", "60", "90", "120", "144"],
            state="readonly",
        )
        self.fps_combo.grid(row=3, column=1, sticky="ew", padx=(10, 0), pady=(3, 10), ipady=3)

        tk.Label(grid, text="Качество потока (все режимы бесплатны)", font=("Segoe UI", 9), fg=self.MUTED, bg=self.CARD).grid(
            row=4, column=0, columnspan=2, sticky="w"
        )
        self.quality_combo = ttk.Combobox(
            grid,
            textvariable=self.quality_var,
            values=[
                "Авто (адаптивное качество)",
                "Ультра 4K (3840px, Q88)",
                "Высокое 2K (2560px, Q84)",
                "Баланс 1080p HQ (1920px, Q78)",
                "Скорость 1080p (1280px, Q65)",
                "Своё (настраивается с телефона)",
            ],
            state="readonly",
        )
        self.quality_combo.grid(row=5, column=0, columnspan=2, sticky="ew", pady=(3, 4), ipady=3)

        tools_bar = tk.Frame(cfg_card, bg=self.CARD)
        tools_bar.pack(fill="x", pady=(8, 0))

        self.chat_btn = tk.Button(
            tools_bar,
            text="💬  Чат с телефоном",
            command=self._open_chat_window,
            font=("Segoe UI", 9, "bold"),
            bg=self.CARD_ALT,
            fg=self.CYAN,
            relief="flat",
            padx=10,
            pady=5,
            cursor="hand2",
        )
        self.chat_btn.pack(side="left", padx=(0, 8))

        folder_btn = tk.Button(
            tools_bar,
            text="📁  Папка PulseDeck",
            command=self._open_shared_folder,
            font=("Segoe UI", 9),
            bg=self.CARD_ALT,
            fg=self.TEXT,
            relief="flat",
            padx=10,
            pady=5,
            cursor="hand2",
        )
        folder_btn.pack(side="left")

        tk.Label(
            cfg_card,
            textvariable=self.tools_status_var,
            font=("Consolas", 8),
            fg=self.MUTED,
            bg=self.CARD,
        ).pack(anchor="w", pady=(6, 0))

        autostart_row = tk.Frame(self.root, bg=self.BG)
        autostart_row.pack(fill="x", padx=20, pady=(4, 0))

        tk.Checkbutton(
            autostart_row,
            text="Запускать вместе с Windows",
            variable=self.win_autostart_var,
            command=self._on_toggle_win_autostart,
            bg=self.BG,
            fg=self.TEXT,
            selectcolor=self.CARD_ALT,
            activebackground=self.BG,
            activeforeground=self.CYAN,
            font=("Segoe UI", 8),
        ).pack(side="left", padx=(0, 14))

        tk.Checkbutton(
            autostart_row,
            text="Автозапуск сервера при открытии",
            variable=self.auto_serve_var,
            command=self._save_current_config,
            bg=self.BG,
            fg=self.TEXT,
            selectcolor=self.CARD_ALT,
            activebackground=self.BG,
            activeforeground=self.CYAN,
            font=("Segoe UI", 8),
        ).pack(side="left")

        # Start / Stop button
        self.toggle_btn = tk.Button(
            self.root,
            text="▶  Запустить сервер",
            command=self._toggle_server,
            font=("Segoe UI", 12, "bold"),
            bg=self.CYAN,
            fg=self.BG,
            activebackground=self.LIME,
            activeforeground=self.BG,
            relief="flat",
            pady=12,
            cursor="hand2",
        )
        self.toggle_btn.pack(fill="x", padx=20, pady=(10, 6))

        # Internet tunnel card (Cloudflare Quick Tunnel wss://)
        tunnel_card = tk.Frame(
            self.root,
            bg=self.CARD,
            highlightbackground=self.PURPLE,
            highlightthickness=1,
            padx=14,
            pady=10,
        )
        tunnel_card.pack(fill="x", padx=20, pady=(0, 6))

        tunnel_top = tk.Frame(tunnel_card, bg=self.CARD)
        tunnel_top.pack(fill="x")

        tk.Label(
            tunnel_top,
            text="ИНТЕРНЕТ-ДОСТУП ИЗДАЛЕКА (4G/5G • WSS://)",
            font=("Consolas", 8, "bold"),
            fg=self.PURPLE,
            bg=self.CARD,
        ).pack(side="left")

        self.tunnel_btn = tk.Button(
            tunnel_top,
            text="Интернет-туннель (wss://)",
            command=self._toggle_tunnel,
            font=("Segoe UI", 9, "bold"),
            bg=self.PURPLE,
            fg=self.BG,
            activebackground=self.CYAN,
            activeforeground=self.BG,
            relief="flat",
            padx=12,
            pady=5,
            cursor="hand2",
        )
        self.tunnel_btn.pack(side="right")

        tunnel_url_row = tk.Frame(tunnel_card, bg=self.CARD)
        tunnel_url_row.pack(fill="x", pady=(8, 0))

        self.tunnel_url_entry = tk.Entry(
            tunnel_url_row,
            textvariable=self.tunnel_url_var,
            font=("Consolas", 9),
            bg=self.BG,
            fg=self.MUTED,
            readonlybackground=self.BG,
            relief="flat",
            state="readonly",
        )
        self.tunnel_url_entry.pack(side="left", fill="x", expand=True, ipady=6, padx=(0, 8))

        self.copy_tunnel_btn = tk.Button(
            tunnel_url_row,
            text="Копировать WSS",
            command=self._copy_tunnel_url,
            font=("Segoe UI", 9, "bold"),
            bg=self.CARD_ALT,
            fg=self.MUTED,
            relief="flat",
            padx=10,
            pady=5,
            state="disabled",
            cursor="hand2",
        )
        self.copy_tunnel_btn.pack(side="right")

        # Log console
        log_card = tk.Frame(
            self.root,
            bg=self.CARD,
            highlightbackground=self.BORDER,
            highlightthickness=1,
            padx=12,
            pady=10,
        )
        log_card.pack(fill="both", expand=True, padx=20, pady=(4, 16))

        tk.Label(
            log_card,
            text="ЖУРНАЛ ПОДКЛЮЧЕНИЙ",
            font=("Consolas", 8, "bold"),
            fg=self.MUTED,
            bg=self.CARD,
        ).pack(anchor="w", pady=(0, 6))

        self.log_text = tk.Text(
            log_card,
            bg=self.BG,
            fg=self.TEXT,
            font=("Consolas", 9),
            relief="flat",
            height=9,
            state="disabled",
            wrap="word",
        )
        self.log_text.pack(fill="both", expand=True)
        self._append_log(f"Готов к запуску. Локальный IP: {self.local_ip}")

    def _on_ip_selected(self, _event=None):
        chosen = self.ip_choice_var.get()
        ip = chosen.split("—")[0].strip()
        if ip:
            self.local_ip = ip
            port = self.port_var.get().strip() or "8765"
            self.addr_label.config(text=f"{self.local_ip}:{port}")
            self._append_log(f"Выбран IP адаптера: {self.local_ip}")

    def _refresh_ips(self):
        self.ip_entries = get_all_local_ips()
        values = [self._format_ip_entry(e) for e in self.ip_entries]
        self.ip_combo.config(values=values)
        self.ip_choice_var.set(values[0])
        self.local_ip = self.ip_entries[0][0]
        port = self.port_var.get().strip() or "8765"
        self.addr_label.config(text=f"{self.local_ip}:{port}")
        self._append_log(f"Обновлён список IP ({len(self.ip_entries)}): {self.local_ip}")
        self._load_public_ip_async()

    def _open_firewall(self):
        port_text = self.port_var.get().strip()
        if not port_text.isdigit() or not (1 <= int(port_text) <= 65535):
            messagebox.showerror("Ошибка", "Укажите корректный порт (1–65535).")
            return
        ok, msg = open_windows_firewall_port(int(port_text))
        self._append_log(msg)
        if not ok:
            messagebox.showinfo("Брандмауэр", msg)

    def _copy_ip(self):
        port = self.port_var.get().strip() or "8765"
        self.root.clipboard_clear()
        self.root.clipboard_append(self.local_ip)
        self._append_log(f"IP скопирован: {self.local_ip} (порт {port})")

    def _parse_quality(self):
        val = self.quality_var.get()
        if "Авто" in val:
            return 62, 1280, True
        if "4K" in val:
            return 85, 3840, False
        if "2K" in val:
            return 80, 2560, False
        if "Скорость" in val:
            return 58, 1280, False
        return 72, 1600, False

    def _update_tools_status(self):
        a = "вкл" if self._audio_active else "выкл"
        p = "вкл" if self._privacy_active else "выкл"
        l = "блок" if self._input_locked else "открыт"
        self.tools_status_var.set(f"Звук: {a} • Приватность: {p} • Ввод: {l}")

    def _set_privacy_curtain(self, enable: bool):
        self._privacy_active = enable
        self._update_tools_status()
        if enable:
            if self._privacy_win is not None and self._privacy_win.winfo_exists():
                return
            win = tk.Toplevel(self.root)
            win.title("PulseDeck Privacy Screen")
            win.configure(bg="#000000")
            win.attributes("-topmost", True)
            try:
                win.overrideredirect(True)
                sw = win.winfo_screenwidth()
                sh = win.winfo_screenheight()
                win.geometry(f"{sw}x{sh}+0+0")
            except Exception:
                pass
            lbl = tk.Label(
                win,
                text="Экран скрыт PulseDeck\n(нажмите Esc на ПК, чтобы показать снова)",
                fg="#222222",
                bg="#000000",
                font=("Segoe UI", 14),
            )
            lbl.pack(expand=True)
            win.bind("<Escape>", lambda _e: self._set_privacy_curtain(False))
            win.update_idletasks()
            if _IS_WIN:
                try:
                    import ctypes as _ct

                    hwnd = _ct.windll.user32.GetParent(win.winfo_id()) or win.winfo_id()
                    # WDA_EXCLUDEFROMCAPTURE = 0x00000011 — монитор чёрный, захват mss видит рабочий стол
                    _ct.windll.user32.SetWindowDisplayAffinity(hwnd, 0x00000011)
                except Exception:
                    pass
            self._privacy_win = win
        else:
            if self._privacy_win is not None:
                try:
                    self._privacy_win.destroy()
                except Exception:
                    pass
                self._privacy_win = None

    def _open_shared_folder(self):
        folder = ptools.get_pulsedeck_dir()
        try:
            if _IS_WIN:
                os.startfile(folder)  # type: ignore[attr-defined]
            elif sys.platform == "darwin":
                subprocess.Popen(["open", folder])
            else:
                subprocess.Popen(["xdg-open", folder])
        except Exception as exc:
            messagebox.showinfo("Папка PulseDeck", f"Путь: {folder}\n({exc})")

    def _open_chat_window(self):
        self._chat_unread = 0
        self.chat_btn.config(text="💬  Чат с телефоном")
        if self._chat_win is not None and self._chat_win.winfo_exists():
            self._chat_win.lift()
            return
        win = tk.Toplevel(self.root)
        win.title("PulseDeck — Чат с телефоном")
        win.geometry("420x380")
        win.configure(bg=self.BG)

        txt = tk.Text(
            win,
            bg=self.CARD,
            fg=self.TEXT,
            font=("Segoe UI", 10),
            relief="flat",
            wrap="word",
            state="disabled",
            padx=10,
            pady=8,
        )
        txt.pack(fill="both", expand=True, padx=12, pady=(12, 8))
        self._chat_text = txt
        for who, msg in self._chat_history:
            self._append_chat_line(who, msg)

        entry_row = tk.Frame(win, bg=self.BG)
        entry_row.pack(fill="x", padx=12, pady=(0, 12))
        entry_var = tk.StringVar()
        entry = tk.Entry(
            entry_row,
            textvariable=entry_var,
            bg=self.CARD_ALT,
            fg=self.TEXT,
            insertbackground=self.CYAN,
            font=("Segoe UI", 10),
            relief="flat",
        )
        entry.pack(side="left", fill="x", expand=True, ipady=6, padx=(0, 8))

        def _send(_e=None):
            val = entry_var.get().strip()
            if not val:
                return
            if self.server.send_chat_from_pc(val):
                self._chat_history.append(("Вы (ПК)", val))
                self._append_chat_line("Вы (ПК)", val)
                entry_var.set("")
            else:
                messagebox.showinfo("Чат", "Телефон сейчас не подключён.")

        entry.bind("<Return>", _send)
        tk.Button(
            entry_row,
            text="Отправить",
            command=_send,
            bg=self.CYAN,
            fg=self.BG,
            font=("Segoe UI", 9, "bold"),
            relief="flat",
            padx=12,
            pady=6,
            cursor="hand2",
        ).pack(side="right")
        self._chat_win = win

    def _append_chat_line(self, who: str, msg: str):
        txt = self._chat_text
        if txt is None or not txt.winfo_exists():
            return
        txt.config(state="normal")
        txt.insert("end", f"{who}: {msg}\n")
        txt.see("end")
        txt.config(state="disabled")

    def _toggle_tunnel(self):
        if self.tunnel.running:
            self.tunnel.stop()
            self.tunnel_btn.config(text="Интернет-туннель (wss://)", bg=self.PURPLE, fg=self.BG)
            self.tunnel_url_var.set("Туннель остановлен")
            self.tunnel_url_entry.config(fg=self.MUTED)
            self.copy_tunnel_btn.config(state="disabled", fg=self.MUTED)
            self._append_log("Остановка интернет-туннеля…")
            return

        if not self.server.running:
            messagebox.showinfo(
                "Сначала запустите сервер",
                "Нажмите «Запустить сервер», а затем включите интернет-туннель (wss://).",
            )
            return

        port_text = self.port_var.get().strip()
        if not port_text.isdigit() or not (1 <= int(port_text) <= 65535):
            messagebox.showerror("Ошибка", "Порт должен быть числом от 1 до 65535.")
            return

        if not self.password_var.get():
            proceed = messagebox.askyesno(
                "Пароль / PIN не задан",
                "Вы открываете доступ к ПК через интернет без пароля.\n"
                "Рекомендуется сначала остановить сервер, задать пароль/PIN и запустить снова.\n\n"
                "Всё равно включить туннель без пароля?",
            )
            if not proceed:
                return

        allow_download = False
        if not self.tunnel.find_binary():
            if not self.tunnel.download_url():
                messagebox.showinfo(
                    "Нужен cloudflared",
                    "Установите cloudflared вручную (например: brew install cloudflared) и повторите.",
                )
                return
            allow_download = messagebox.askyesno(
                "Загрузка cloudflared",
                "Для интернет-туннеля нужен бесплатный официальный компонент Cloudflare (cloudflared).\n\n"
                "Скачать его автоматически сейчас?",
            )
            if not allow_download:
                return

        self.tunnel_btn.config(text="■  Остановить туннель", bg=self.ERROR, fg=self.TEXT)
        self.tunnel_url_var.set("Подключение к Cloudflare Tunnel…")
        self.tunnel_url_entry.config(fg=self.CYAN)
        self.copy_tunnel_btn.config(state="disabled", fg=self.MUTED)
        self.tunnel.start(int(port_text), allow_download=allow_download)

    def _copy_tunnel_url(self):
        url = self.tunnel.current_url
        if not url:
            return
        self.root.clipboard_clear()
        self.root.clipboard_append(url)
        self._append_log(f"WSS-ссылка скопирована: {url}")

    def _toggle_server(self):
        if self.server.running:
            if self.tunnel.running:
                self.tunnel.stop()
            self.server.stop()
            self._append_log("Остановка сервера…")
            return

        port_text = self.port_var.get().strip()
        if not port_text.isdigit() or not (1 <= int(port_text) <= 65535):
            messagebox.showerror("Ошибка", "Порт должен быть числом от 1 до 65535.")
            return
        port = int(port_text)
        password = self.password_var.get()
        mon_label = self.monitor_var.get()
        mon_idx = next((idx for idx, lbl in self.monitors if lbl == mon_label), 1)
        quality, max_width, auto_q = self._parse_quality()
        fps = int(self.fps_var.get() or "120")

        self._save_current_config()
        self.addr_label.config(text=f"{self.local_ip}:{port}")
        self.server.start(port, password, mon_idx, quality, max_width, fps, auto_quality=auto_q)
        self.toggle_btn.config(text="■  Остановить сервер", bg=self.ERROR, fg=self.TEXT)
        self.port_entry.config(state="disabled")
        self.pass_entry.config(state="disabled")
        self.mon_combo.config(state="disabled")

    def _append_log(self, text: str):
        ts = time.strftime("%H:%M:%S")
        self.log_text.config(state="normal")
        self.log_text.insert("end", f"[{ts}] {text}\n")
        self.log_text.see("end")
        self.log_text.config(state="disabled")

    def _poll_queue(self):
        try:
            while True:
                kind, payload = self.ui_queue.get_nowait()
                if kind == "started":
                    self.status_var.set("● ОНЛАЙН")
                    self.status_badge.config(fg=self.LIME, bg="#0E3A28")
                elif kind == "stopped":
                    self.status_var.set("ОСТАНОВЛЕН")
                    self.status_badge.config(fg=self.MUTED, bg=self.CARD_ALT)
                    self.toggle_btn.config(text="▶  Запустить сервер", bg=self.CYAN, fg=self.BG)
                    self.port_entry.config(state="normal")
                    self.pass_entry.config(state="normal")
                    self.mon_combo.config(state="readonly")
                elif kind == "clients":
                    self.clients_var.set(str(payload))
                    self.stats_label.config(
                        text=f"Клиентов: {self.clients_var.get()}  •  {self.actual_fps_var.get()}"
                    )
                elif kind == "fps":
                    self.actual_fps_var.set(f"{payload} FPS")
                    self.stats_label.config(
                        text=f"Клиентов: {self.clients_var.get()}  •  {self.actual_fps_var.get()}"
                    )
                elif kind == "public_ip":
                    if payload:
                        self.public_ip_var.set(f"Внешний IP (интернет): {payload}")
                    else:
                        self.public_ip_var.set("Внешний IP: офлайн / недоступен")
                elif kind == "tunnel_status":
                    self.tunnel_url_var.set(str(payload))
                    self.tunnel_url_entry.config(fg=self.CYAN)
                elif kind == "tunnel_url":
                    url = str(payload)
                    self.tunnel_url_var.set(url)
                    self.tunnel_url_entry.config(fg=self.LIME)
                    self.copy_tunnel_btn.config(state="normal", fg=self.CYAN)
                elif kind == "tunnel_stopped":
                    self.tunnel_btn.config(text="Интернет-туннель (wss://)", bg=self.PURPLE, fg=self.BG)
                    self.copy_tunnel_btn.config(state="disabled", fg=self.MUTED)
                    if not self.tunnel.running:
                        self.tunnel_url_var.set("Туннель выключен — нажмите кнопку выше для доступа через 4G/5G")
                        self.tunnel_url_entry.config(fg=self.MUTED)
                elif kind == "audio_status":
                    self._audio_active = bool(payload)
                    self._update_tools_status()
                elif kind == "privacy":
                    self._set_privacy_curtain(bool(payload))
                elif kind == "input_lock_status":
                    self._input_locked = bool(payload)
                    self._update_tools_status()
                elif kind == "chat_in":
                    msg_text = str(payload.get("text", ""))
                    self._chat_history.append(("Телефон", msg_text))
                    if self._chat_win is not None and self._chat_win.winfo_exists():
                        self._append_chat_line("Телефон", msg_text)
                    else:
                        self._chat_unread += 1
                        self.chat_btn.config(text=f"💬  Чат ({self._chat_unread})")
                    self._append_log(f"Сообщение из чата: {msg_text}")
                elif kind == "log":
                    self._append_log(str(payload))
                elif kind == "error":
                    self._append_log(f"ОШИБКА: {payload}")
                    messagebox.showerror("PulseDeck PC Host", str(payload))
        except queue.Empty:
            pass
        self.root.after(120, self._poll_queue)

    def _on_close(self):
        self._save_current_config()
        self._set_privacy_curtain(False)
        ptools.set_local_input_locked(False)
        ptools.restore_windows_resolution()
        self.tunnel.stop()
        self.server.stop()
        reset_all_inputs()
        self.root.destroy()


def main():
    root = tk.Tk()
    PulseDeckHostApp(root)
    root.mainloop()


if __name__ == "__main__":
    main()
