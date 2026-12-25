# -*- coding: utf-8 -*-
"""
PulseDeck PC Host — Desktop GUI Server (Windows / macOS / Linux)
Совместим с Android-приложением PulseDeck (WebSocket + JPEG + Xbox/Mouse/Keyboard).

Запуск:
  python pulsedeck_host_app.py
"""
import asyncio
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


import re
import subprocess
import urllib.request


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
        cmd = (
            f'netsh advfirewall firewall delete rule name="{rule_name}" & '
            f'netsh advfirewall firewall add rule name="{rule_name}" '
            f'dir=in action=allow protocol=TCP localport={port} profile=any'
        )
        res = ctypes.windll.shell32.ShellExecuteW(None, "runas", "cmd.exe", f"/c {cmd}", None, 0)
        if res > 32:
            return True, f"Запрошено разрешение на открытие TCP-порта {port} в Брандмауэре Windows."
        return False, "Не удалось запросить права администратора."
    except Exception as exc:
        return False, f"Ошибка настройки Брандмауэра: {exc}"


def list_monitors():
    """Возвращает список доступных мониторов [(index, label)]."""
    items = []
    try:
        with mss.mss() as sct:
            for idx, mon in enumerate(sct.monitors[1:], start=1):
                items.append((idx, f"Монитор {idx} ({mon['width']}×{mon['height']})"))
    except Exception:
        pass
    return items or [(1, "Основной монитор (1)")]


def reset_all_inputs():
    if PAD:
        try:
            PAD.reset()
            PAD.update()
        except Exception:
            pass


def normalize_key(key: str) -> str:
    k = str(key).lower().strip()
    aliases = {
        "ctrl": "ctrl",
        "control": "ctrl",
        "alt": "alt",
        "shift": "shift",
        "win": "win",
        "meta": "win",
        "esc": "esc",
        "escape": "esc",
        "del": "delete",
        "delete": "delete",
        "enter": "enter",
        "return": "enter",
        "tab": "tab",
        "space": "space",
    }
    return aliases.get(k, k)


def handle_input_event(msg: dict, mon_left: int, mon_top: int, mon_w: int, mon_h: int):
    t = msg.get("type")
    if t == "mouse_abs":
        x = mon_left + int(max(0.0, min(1.0, float(msg.get("x", 0)))) * mon_w)
        y = mon_top + int(max(0.0, min(1.0, float(msg.get("y", 0)))) * mon_h)
        pyautogui.moveTo(x, y)
    elif t == "mouse_rel":
        dx = int(float(msg.get("dx", 0)))
        dy = int(float(msg.get("dy", 0)))
        if dx or dy:
            pyautogui.moveRel(dx, dy)
    elif t == "mouse_btn":
        btn = str(msg.get("button", "left")).lower()
        if btn not in ("left", "middle", "right"):
            btn = "left"
        if msg.get("pressed"):
            pyautogui.mouseDown(button=btn)
        else:
            pyautogui.mouseUp(button=btn)
    elif t == "mouse_scroll":
        pyautogui.scroll(int(float(msg.get("dy", 0))))
    elif t == "shortcut":
        keys = [normalize_key(k) for k in msg.get("keys", []) if k]
        if keys:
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
            key = FALLBACK_KEYS[name]
            if pressed:
                pyautogui.keyDown(key)
            else:
                pyautogui.keyUp(key)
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
            dx = int(x * 20)
            dy = int(y * 20)
            if dx or dy:
                pyautogui.moveRel(dx, dy)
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
        self.running = False

    def start(self, port: int, password: str, monitor_idx: int, quality: int, max_width: int, fps: int):
        if self.running:
            return
        self.running = True
        self._thread = threading.Thread(
            target=self._run_loop,
            args=(port, password, monitor_idx, quality, max_width, fps),
            daemon=True,
        )
        self._thread.start()

    def stop(self):
        if not self.running:
            return
        self.running = False
        if self._loop and self._stop_event:
            self._loop.call_soon_threadsafe(self._stop_event.set)

    def _emit(self, kind: str, payload):
        self.ui_queue.put((kind, payload))

    def _run_loop(self, port: int, password: str, monitor_idx: int, quality: int, max_width: int, fps: int):
        self._loop = asyncio.new_event_loop()
        asyncio.set_event_loop(self._loop)
        self._stop_event = asyncio.Event()
        try:
            self._loop.run_until_complete(
                self._serve(port, password, monitor_idx, quality, max_width, fps)
            )
        except OSError as exc:
            self._emit("error", f"Не удалось открыть порт {port}: {exc}")
        except Exception as exc:
            self._emit("error", f"Ошибка сервера: {exc}")
        finally:
            reset_all_inputs()
            self.running = False
            self._emit("stopped", None)
            self._loop.close()

    async def _serve(self, port: int, password: str, monitor_idx: int, def_q: int, def_w: int, def_fps: int):
        active_clients = 0

        async def handle_client(ws, *_args):
            nonlocal active_clients
            remote = getattr(ws, "remote_address", ("?", 0))
            client_ip = remote[0] if isinstance(remote, (list, tuple)) and remote else str(remote)
            active_clients += 1
            self._emit("clients", active_clients)
            self._emit("log", f"Подключение от {client_ip}")

            cfg = {"quality": def_q, "max_width": def_w, "fps": def_fps}
            authed = not bool(password)

            try:
                with mss.mss() as sct:
                    idx = monitor_idx if 1 <= monitor_idx < len(sct.monitors) else 1
                    mon = sct.monitors[idx]
                    ml, mt, mw, mh = mon["left"], mon["top"], mon["width"], mon["height"]

                    if authed:
                        await ws.send(
                            json.dumps(
                                {
                                    "type": "ready",
                                    "host": socket.gethostname(),
                                    "width": mw,
                                    "height": mh,
                                }
                            )
                        )

                    async def recv_loop():
                        nonlocal authed
                        async for raw in ws:
                            if not isinstance(raw, str):
                                continue
                            msg = json.loads(raw)
                            t = msg.get("type")
                            if t == "hello":
                                if password and msg.get("password", "") != password:
                                    await ws.send(
                                        json.dumps(
                                            {"type": "error", "message": "Неверный пароль хоста"}
                                        )
                                    )
                                    self._emit("log", f"Отказ {client_ip}: неверный пароль")
                                    await ws.close()
                                    return
                                if not authed:
                                    authed = True
                                    await ws.send(
                                        json.dumps(
                                            {
                                                "type": "ready",
                                                "host": socket.gethostname(),
                                                "width": mw,
                                                "height": mh,
                                            }
                                        )
                                    )
                                cfg["quality"] = max(25, min(95, int(msg.get("quality", cfg["quality"]))))
                                cfg["max_width"] = max(480, min(3840, int(msg.get("max_width", cfg["max_width"]))))
                                cfg["fps"] = max(10, min(60, int(msg.get("fps", cfg["fps"]))))
                                self._emit(
                                    "log",
                                    f"Клиент {client_ip} готов: {cfg['max_width']}px, Q={cfg['quality']}, {cfg['fps']} FPS",
                                )
                            elif t == "config":
                                cfg["quality"] = max(25, min(95, int(msg.get("quality", cfg["quality"]))))
                                cfg["max_width"] = max(480, min(3840, int(msg.get("max_width", cfg["max_width"]))))
                                cfg["fps"] = max(10, min(60, int(msg.get("fps", cfg["fps"]))))
                            elif t == "ping":
                                await ws.send(json.dumps({"type": "pong", "ts": msg.get("ts", 0)}))
                            elif authed:
                                handle_input_event(msg, ml, mt, mw, mh)

                    async def send_loop():
                        buf = io.BytesIO()
                        frame_count = 0
                        fps_t0 = time.monotonic()
                        while not self._stop_event.is_set():
                            if not authed:
                                await asyncio.sleep(0.05)
                                continue
                            t0 = time.monotonic()
                            shot = sct.grab(mon)
                            img = Image.frombytes("RGB", shot.size, shot.bgra, "raw", "BGRX")
                            if img.width > cfg["max_width"]:
                                nh = int(img.height * (cfg["max_width"] / img.width))
                                img = img.resize((cfg["max_width"], nh), Image.BILINEAR)
                            buf.seek(0)
                            buf.truncate()
                            img.save(buf, format="JPEG", quality=cfg["quality"], optimize=False)
                            await ws.send(buf.getvalue())

                            frame_count += 1
                            now = time.monotonic()
                            if now - fps_t0 >= 1.0:
                                actual_fps = int(frame_count / max(0.001, now - fps_t0))
                                self._emit("fps", actual_fps)
                                frame_count = 0
                                fps_t0 = now

                            delay = max(0.0, (1.0 / cfg["fps"]) - (time.monotonic() - t0))
                            await asyncio.sleep(delay)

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
                reset_all_inputs()
                active_clients = max(0, active_clients - 1)
                self._emit("clients", active_clients)
                self._emit("fps", 0)
                self._emit("log", f"Отключён {client_ip}")

        async with websockets.serve(
            handle_client,
            "0.0.0.0",
            port,
            max_size=None,
            ping_interval=None,
        ):
            self._emit("started", port)
            self._emit("log", f"Сервер запущен: ws://0.0.0.0:{port}/stream")
            await self._stop_event.wait()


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
        self.root.geometry("560x730")
        self.root.minsize(500, 660)
        self.root.configure(bg=self.BG)

        self.ui_queue: "queue.Queue[tuple]" = queue.Queue()
        self.server = HostServerController(self.ui_queue)
        self.monitors = list_monitors()
        self.ip_entries = get_all_local_ips()
        self.local_ip = self.ip_entries[0][0]
        self.ip_choice_var = tk.StringVar(value=self._format_ip_entry(self.ip_entries[0]))
        self.public_ip_var = tk.StringVar(value="Внешний IP: проверка…")

        self.port_var = tk.StringVar(value="8765")
        self.password_var = tk.StringVar(value="")
        self.monitor_var = tk.StringVar(value=self.monitors[0][1])
        self.quality_var = tk.StringVar(value="Баланс (1280px, Q68)")
        self.fps_var = tk.StringVar(value="60")
        self.status_var = tk.StringVar(value="ОСТАНОВЛЕН")
        self.clients_var = tk.StringVar(value="0")
        self.actual_fps_var = tk.StringVar(value="0 FPS")

        self._build_styles()
        self._build_ui()
        self.root.protocol("WM_DELETE_WINDOW", self._on_close)
        self._poll_queue()
        self._load_public_ip_async()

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
            text="Телефон и ПК должны быть в одном Wi-Fi (не на 4G/5G). Для интернета нужен VPN (Tailscale / Radmin).",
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
            values=["30", "45", "60"],
            state="readonly",
        )
        self.fps_combo.grid(row=3, column=1, sticky="ew", padx=(10, 0), pady=(3, 10), ipady=3)

        tk.Label(grid, text="Качество потока", font=("Segoe UI", 9), fg=self.MUTED, bg=self.CARD).grid(
            row=4, column=0, columnspan=2, sticky="w"
        )
        self.quality_combo = ttk.Combobox(
            grid,
            textvariable=self.quality_var,
            values=[
                "Экономия (960px, Q45)",
                "Баланс (1280px, Q68)",
                "Ультра (1920px, Q86)",
            ],
            state="readonly",
        )
        self.quality_combo.grid(row=5, column=0, columnspan=2, sticky="ew", pady=(3, 4), ipady=3)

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
        self.toggle_btn.pack(fill="x", padx=20, pady=(10, 8))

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
        if "Экономия" in val:
            return 45, 960
        if "Ультра" in val:
            return 86, 1920
        return 68, 1280

    def _toggle_server(self):
        if self.server.running:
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
        quality, max_width = self._parse_quality()
        fps = int(self.fps_var.get() or "60")

        self.addr_label.config(text=f"{self.local_ip}:{port}")
        self.server.start(port, password, mon_idx, quality, max_width, fps)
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
                elif kind == "log":
                    self._append_log(str(payload))
                elif kind == "error":
                    self._append_log(f"ОШИБКА: {payload}")
                    messagebox.showerror("PulseDeck PC Host", str(payload))
        except queue.Empty:
            pass
        self.root.after(120, self._poll_queue)

    def _on_close(self):
        self.server.stop()
        reset_all_inputs()
        self.root.destroy()


def main():
    root = tk.Tk()
    PulseDeckHostApp(root)
    root.mainloop()


if __name__ == "__main__":
    main()
