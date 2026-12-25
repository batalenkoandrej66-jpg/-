# -*- coding: utf-8 -*-
"""
Вспомогательный модуль инструментов PulseDeck PC Host:
- Буфер обмена (Win32 Unicode, потокобезопасный) и ввод кириллицы
- Мониторы и смена разрешения экрана Windows с автовозвратом
- Безопасный файловый менеджер (~/Downloads/PulseDeck)
- Системные команды (Диспетчер, Блокировка, Сон, Перезагрузка, Выключение, Скриншот)
- Блокировка локального ввода (BlockInput)
- Потоковый захват звука ПК (WASAPI Loopback через PyAudioWPatch)
"""
from __future__ import annotations

import ctypes
import os
import re
import struct
import subprocess
import sys
import threading
import time
from typing import Callable, Optional

_IS_WIN = sys.platform.startswith("win")
_ORIG_DEVMODE = None
_RES_LOCK = threading.Lock()


def get_pulsedeck_dir() -> str:
    home = os.path.expanduser("~")
    downloads = os.path.join(home, "Downloads", "PulseDeck")
    os.makedirs(downloads, exist_ok=True)
    return downloads


def safe_filename(raw_name: str) -> str:
    base = os.path.basename(str(raw_name).replace("\\", "/")).strip()
    base = re.sub(r'[<>:"/\\|?*\x00-\x1f]', "_", base)
    if not base or base in (".", ".."):
        base = f"file_{int(time.time())}"
    return base[:160]


def safe_join_pulsedeck(raw_name: str) -> str:
    base_dir = os.path.realpath(get_pulsedeck_dir())
    target = os.path.realpath(os.path.join(base_dir, safe_filename(raw_name)))
    if not target.startswith(base_dir):
        raise ValueError("Недопустимое имя файла")
    return target


def list_shared_files(limit: int = 80) -> list[dict]:
    base_dir = get_pulsedeck_dir()
    items = []
    try:
        entries = sorted(
            os.scandir(base_dir),
            key=lambda e: e.stat().st_mtime if e.is_file() else 0,
            reverse=True,
        )
        for entry in entries:
            if not entry.is_file():
                continue
            st = entry.stat()
            items.append(
                {
                    "name": entry.name,
                    "size": int(st.st_size),
                    "mtime": int(st.st_mtime * 1000),
                }
            )
            if len(items) >= limit:
                break
    except Exception:
        pass
    return items


# ---------------------------------------------------------------------------
# Потокобезопасный Win32 Unicode буфер обмена (для буфера и ввода кириллицы)
# ---------------------------------------------------------------------------
_CF_UNICODETEXT = 13
_GMEM_MOVEABLE = 0x0002


def _win_setup_clipboard_api():
    k32 = ctypes.windll.kernel32
    u32 = ctypes.windll.user32
    k32.GlobalAlloc.argtypes = [ctypes.c_uint, ctypes.c_size_t]
    k32.GlobalAlloc.restype = ctypes.c_void_p
    k32.GlobalLock.argtypes = [ctypes.c_void_p]
    k32.GlobalLock.restype = ctypes.c_void_p
    k32.GlobalUnlock.argtypes = [ctypes.c_void_p]
    k32.GlobalUnlock.restype = ctypes.c_int
    u32.OpenClipboard.argtypes = [ctypes.c_void_p]
    u32.OpenClipboard.restype = ctypes.c_int
    u32.GetClipboardData.argtypes = [ctypes.c_uint]
    u32.GetClipboardData.restype = ctypes.c_void_p
    u32.SetClipboardData.argtypes = [ctypes.c_uint, ctypes.c_void_p]
    u32.SetClipboardData.restype = ctypes.c_void_p
    return k32, u32


def get_clipboard_text(tk_fallback: Optional[Callable[[], str]] = None) -> str:
    if _IS_WIN:
        try:
            k32, u32 = _win_setup_clipboard_api()
            if u32.OpenClipboard(None):
                try:
                    handle = u32.GetClipboardData(_CF_UNICODETEXT)
                    if not handle:
                        return ""
                    ptr = k32.GlobalLock(handle)
                    if not ptr:
                        return ""
                    try:
                        return ctypes.wstring_at(ptr)
                    finally:
                        k32.GlobalUnlock(handle)
                finally:
                    u32.CloseClipboard()
        except Exception:
            pass
    if tk_fallback:
        try:
            return tk_fallback()
        except Exception:
            pass
    return ""


def set_clipboard_text(text: str, tk_fallback: Optional[Callable[[str], None]] = None) -> bool:
    if _IS_WIN:
        try:
            k32, u32 = _win_setup_clipboard_api()
            data = (str(text) + "\x00").encode("utf-16-le")
            hmem = k32.GlobalAlloc(_GMEM_MOVEABLE, len(data))
            if not hmem:
                return False
            ptr = k32.GlobalLock(hmem)
            if not ptr:
                return False
            try:
                ctypes.memmove(ptr, data, len(data))
            finally:
                k32.GlobalUnlock(hmem)
            if not u32.OpenClipboard(None):
                return False
            try:
                u32.EmptyClipboard()
                u32.SetClipboardData(_CF_UNICODETEXT, hmem)
                return True
            finally:
                u32.CloseClipboard()
        except Exception:
            pass
    if tk_fallback:
        try:
            tk_fallback(text)
            return True
        except Exception:
            pass
    return False


# ---------------------------------------------------------------------------
# Мониторы и смена разрешения экрана Windows
# ---------------------------------------------------------------------------
class _DEVMODEW(ctypes.Structure):
    _fields_ = [
        ("dmDeviceName", ctypes.c_wchar * 32),
        ("dmSpecVersion", ctypes.c_ushort),
        ("dmDriverVersion", ctypes.c_ushort),
        ("dmSize", ctypes.c_ushort),
        ("dmDriverExtra", ctypes.c_ushort),
        ("dmFields", ctypes.c_ulong),
        ("dmPositionX", ctypes.c_long),
        ("dmPositionY", ctypes.c_long),
        ("dmDisplayOrientation", ctypes.c_ulong),
        ("dmDisplayFixedOutput", ctypes.c_ulong),
        ("dmColor", ctypes.c_short),
        ("dmDuplex", ctypes.c_short),
        ("dmYResolution", ctypes.c_short),
        ("dmTTOption", ctypes.c_short),
        ("dmCollate", ctypes.c_short),
        ("dmFormName", ctypes.c_wchar * 32),
        ("dmLogPixels", ctypes.c_ushort),
        ("dmBitsPerPel", ctypes.c_ulong),
        ("dmPelsWidth", ctypes.c_ulong),
        ("dmPelsHeight", ctypes.c_ulong),
        ("dmDisplayFlags", ctypes.c_ulong),
        ("dmDisplayFrequency", ctypes.c_ulong),
        ("dmICMMethod", ctypes.c_ulong),
        ("dmICMIntent", ctypes.c_ulong),
        ("dmMediaType", ctypes.c_ulong),
        ("dmDitherType", ctypes.c_ulong),
        ("dmReserved1", ctypes.c_ulong),
        ("dmReserved2", ctypes.c_ulong),
        ("dmPanningWidth", ctypes.c_ulong),
        ("dmPanningHeight", ctypes.c_ulong),
    ]


_ENUM_CURRENT_SETTINGS = -1
_DM_PELSWIDTH = 0x00080000
_DM_PELSHEIGHT = 0x00100000
_CDS_UPDATEREGISTRY = 0x00000001
_DISP_CHANGE_SUCCESSFUL = 0


def list_supported_resolutions(max_items: int = 10) -> list[dict]:
    if not _IS_WIN:
        return []
    found: set[tuple[int, int]] = set()
    try:
        u32 = ctypes.windll.user32
        dm = _DEVMODEW()
        dm.dmSize = ctypes.sizeof(_DEVMODEW)
        idx = 0
        while u32.EnumDisplaySettingsW(None, idx, ctypes.byref(dm)):
            w, h = int(dm.dmPelsWidth), int(dm.dmPelsHeight)
            if w >= 1024 and h >= 600:
                found.add((w, h))
            idx += 1
    except Exception:
        return []
    ordered = sorted(found, key=lambda wh: (wh[0] * wh[1], wh[0]), reverse=True)
    return [{"width": w, "height": h, "label": f"{w} × {h}"} for w, h in ordered[:max_items]]


def set_windows_resolution(width: int, height: int) -> tuple[bool, str]:
    global _ORIG_DEVMODE
    if not _IS_WIN:
        return False, "Смена разрешения поддерживается только на Windows."
    with _RES_LOCK:
        try:
            u32 = ctypes.windll.user32
            if _ORIG_DEVMODE is None:
                orig = _DEVMODEW()
                orig.dmSize = ctypes.sizeof(_DEVMODEW)
                if u32.EnumDisplaySettingsW(None, _ENUM_CURRENT_SETTINGS, ctypes.byref(orig)):
                    _ORIG_DEVMODE = orig

            dm = _DEVMODEW()
            dm.dmSize = ctypes.sizeof(_DEVMODEW)
            dm.dmPelsWidth = int(width)
            dm.dmPelsHeight = int(height)
            dm.dmFields = _DM_PELSWIDTH | _DM_PELSHEIGHT
            res = u32.ChangeDisplaySettingsW(ctypes.byref(dm), 0)
            if res == _DISP_CHANGE_SUCCESSFUL:
                return True, f"Разрешение изменено на {width} × {height}"
            return False, f"Система не применила {width} × {height} (код {res})"
        except Exception as exc:
            return False, f"Ошибка смены разрешения: {exc}"


def restore_windows_resolution() -> bool:
    global _ORIG_DEVMODE
    if not _IS_WIN:
        return False
    with _RES_LOCK:
        if _ORIG_DEVMODE is None:
            return False
        try:
            u32 = ctypes.windll.user32
            res = u32.ChangeDisplaySettingsW(ctypes.byref(_ORIG_DEVMODE), 0)
            _ORIG_DEVMODE = None
            return res == _DISP_CHANGE_SUCCESSFUL
        except Exception:
            _ORIG_DEVMODE = None
            return False


# ---------------------------------------------------------------------------
# Блокировка локального ввода и системные команды
# ---------------------------------------------------------------------------
def set_local_input_locked(locked: bool) -> tuple[bool, str]:
    if not _IS_WIN:
        return False, "Блокировка ввода доступна только на Windows."
    try:
        ok = bool(ctypes.windll.user32.BlockInput(bool(locked)))
        if ok:
            return True, "Локальный ввод ПК заблокирован" if locked else "Локальный ввод ПК разблокирован"
        return False, "Нужен запуск PulseDeckHost.exe от имени администратора"
    except Exception as exc:
        return False, f"Ошибка блокировки ввода: {exc}"


def run_system_command(action: str, mon_info: dict, mss_mod, pil_image_mod) -> tuple[bool, str]:
    act = str(action).lower().strip()
    try:
        if act == "screenshot":
            with mss_mod.mss() as sct:
                shot = sct.grab(
                    {
                        "left": mon_info["left"],
                        "top": mon_info["top"],
                        "width": mon_info["width"],
                        "height": mon_info["height"],
                    }
                )
                img = pil_image_mod.frombuffer("RGB", shot.size, shot.bgra, "raw", "BGRX", 0, 1)
                fname = f"screenshot_{time.strftime('%Y%m%d_%H%M%S')}.png"
                path = safe_join_pulsedeck(fname)
                img.save(path, format="PNG")
                return True, f"Скриншот сохранён: {fname}"
        if not _IS_WIN:
            return False, f"Команда «{act}» доступна только на Windows."
        if act == "taskmgr":
            subprocess.Popen(["taskmgr.exe"], creationflags=0x08000000)
            return True, "Открыт Диспетчер задач"
        if act == "lock":
            ctypes.windll.user32.LockWorkStation()
            return True, "Экран ПК заблокирован"
        if act == "sleep":
            ctypes.windll.powrprof.SetSuspendState(0, 1, 0)
            return True, "ПК переводится в сон"
        if act == "reboot":
            subprocess.Popen(["shutdown", "/r", "/t", "2"], creationflags=0x08000000)
            return True, "Перезагрузка ПК через 2 сек."
        if act == "shutdown":
            subprocess.Popen(["shutdown", "/s", "/t", "2"], creationflags=0x08000000)
            return True, "Выключение ПК через 2 сек."
        return False, f"Неизвестная команда: {act}"
    except Exception as exc:
        return False, f"Ошибка команды «{act}»: {exc}"


# ---------------------------------------------------------------------------
# Потоковый захват звука Windows (WASAPI Loopback via PyAudioWPatch)
# ---------------------------------------------------------------------------
class WasapiAudioStreamer:
    """Отправляет PCM 16-bit LE пакеты с префиксом 0x02 + [channels, rate_lo, rate_hi]."""

    def __init__(self, on_packet: Callable[[bytes], None], on_status: Callable[[bool, str], None]):
        self._on_packet = on_packet
        self._on_status = on_status
        self._stop = threading.Event()
        self._thread: Optional[threading.Thread] = None
        self.active = False

    def start(self):
        if self.active:
            return
        self._stop.clear()
        self._thread = threading.Thread(target=self._run, daemon=True)
        self._thread.start()

    def stop(self):
        self._stop.set()
        self.active = False

    def _run(self):
        if not _IS_WIN:
            self._on_status(False, "Звук с ПК поддерживается только на Windows.")
            return
        try:
            import pyaudiowpatch as pyaudio  # type: ignore
        except Exception:
            self._on_status(False, "Модуль звука (PyAudioWPatch) не установлен на ПК.")
            return

        pa = None
        stream = None
        try:
            pa = pyaudio.PyAudio()
            wasapi_info = pa.get_host_api_info_by_type(pyaudio.paWASAPI)
            default_speakers = pa.get_device_info_by_index(wasapi_info["defaultOutputDevice"])
            loopback = None
            if default_speakers.get("isLoopbackDevice"):
                loopback = default_speakers
            else:
                for dev in pa.get_loopback_device_info_generator():
                    if default_speakers["name"] in dev["name"]:
                        loopback = dev
                        break
            if loopback is None:
                self._on_status(False, "Не найдено loopback-аудиоустройство Windows.")
                return

            rate = int(loopback.get("defaultSampleRate", 48000))
            channels = max(1, min(2, int(loopback.get("maxInputChannels", 2))))
            # Прореживание не нужно — Android AudioTrack отлично играет 44.1/48 kHz напрямую
            header = struct.pack("<BBH", 0x02, channels, min(65535, rate))
            frames_per_buf = max(512, int(rate * 0.02))  # ~20мс пакеты

            stream = pa.open(
                format=pyaudio.paInt16,
                channels=channels,
                rate=rate,
                input=True,
                input_device_index=loopback["index"],
                frames_per_buffer=frames_per_buf,
            )
            self.active = True
            self._on_status(True, f"Звук включён ({rate} Гц, {channels} кан.)")
            while not self._stop.is_set():
                pcm = stream.read(frames_per_buf, exception_on_overflow=False)
                if pcm:
                    self._on_packet(header + pcm)
        except Exception as exc:
            self._on_status(False, f"Ошибка захвата звука: {exc}")
        finally:
            self.active = False
            try:
                if stream is not None:
                    stream.stop_stream()
                    stream.close()
            except Exception:
                pass
            try:
                if pa is not None:
                    pa.terminate()
            except Exception:
                pass
            self._on_status(False, "Звук выключен")
