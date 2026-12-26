# -*- coding: utf-8 -*-
"""
PulseDeck low-latency video module:
- H.264 encoding via PyAV (NVIDIA NVENC ultra-low-latency -> libx264 zerolatency -> None/JPEG fallback)
- Direct UDP video packetizer/sender (MTU-safe 1200-byte chunks, zero bufferbloat, session token auth)
"""
from __future__ import annotations

import os
import secrets
import socket
import struct
import threading
import time
from typing import Optional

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
    import av as _av  # type: ignore

    _HAS_AV = True
except Exception:
    _av = None
    _HAS_AV = False

# Binary framing constants (shared with Android client)
WS_TYPE_H264 = 0x01
WS_H264_HEADER = struct.Struct("<BIIBB")  # type, frame_id, send_ts_ms, flags, reserved (11 bytes)

UDP_MAGIC = b"PDV1"
UDP_HELLO_MAGIC = b"PDV1_HELLO"
UDP_HELLO_ACK = b"PDV1_ACK"
UDP_INPUT_MAGIC = b"PDI1"  # magic(4) + token(4 LE) + utf8 JSON command
# Layout: magic(4s), token(I), frame_id(I), chunk_idx(H), chunk_count(H), send_ts_ms(I), flags(B), enc_ms(B) = 22 bytes
UDP_HEADER = struct.Struct("<4sIIHHIBB")
UDP_FLAG_KEYFRAME = 0x01
UDP_FLAG_H264 = 0x02
UDP_MAX_PAYLOAD = 1180  # 22 + 1180 = 1202 bytes (safe for Wi-Fi, 4G, Tailscale MTU 1280)


def has_pyav() -> bool:
    return _HAS_AV and _HAS_NP


def detect_available_encoders() -> list[str]:
    if not _HAS_AV:
        return ["jpeg"]
    out = []
    avail = getattr(_av, "codecs_available", set()) or set()
    if "h264_nvenc" in avail:
        out.append("nvenc")
    if "libx264" in avail:
        out.append("x264")
    out.append("jpeg")
    return out


def pack_ws_h264(frame_id: int, nal_bytes: bytes, is_keyframe: bool, send_ts_ms: int, enc_ms: int = 0) -> bytes:
    flags = UDP_FLAG_KEYFRAME if is_keyframe else 0
    return WS_H264_HEADER.pack(
        WS_TYPE_H264,
        frame_id & 0xFFFFFFFF,
        send_ts_ms & 0xFFFFFFFF,
        flags,
        max(0, min(255, int(enc_ms))),
    ) + nal_bytes


def _extract_sps_pps_prefix(annexb: bytes) -> Optional[bytes]:
    """Extracts SPS/PPS NAL units from an Annex-B bitstream so IDR frames are self-contained."""
    starts: list[int] = []
    i = 0
    n = len(annexb)
    while i < n - 3:
        if annexb[i] == 0 and annexb[i + 1] == 0:
            if annexb[i + 2] == 1:
                starts.append(i)
                i += 3
                continue
            if i < n - 4 and annexb[i + 2] == 0 and annexb[i + 3] == 1:
                starts.append(i)
                i += 4
                continue
        i += 1
    if not starts:
        return None
    sps_pps = bytearray()
    for idx, pos in enumerate(starts):
        end = starts[idx + 1] if idx + 1 < len(starts) else n
        sc_len = 4 if (pos + 3 < n and annexb[pos + 2] == 0) else 3
        if pos + sc_len >= end:
            continue
        nal_type = annexb[pos + sc_len] & 0x1F
        if nal_type in (7, 8):
            sps_pps.extend(annexb[pos:end])
    return bytes(sps_pps) if sps_pps else None


def _contains_sps(annexb: bytes) -> bool:
    i = 0
    n = len(annexb)
    while i < n - 4:
        if annexb[i] == 0 and annexb[i + 1] == 0:
            if annexb[i + 2] == 1 and (annexb[i + 3] & 0x1F) == 7:
                return True
            if i < n - 5 and annexb[i + 2] == 0 and annexb[i + 3] == 1 and (annexb[i + 4] & 0x1F) == 7:
                return True
        i += 1
    return False


class LowLatencyH264Encoder:
    """
    Zero-latency H.264 encoder for game streaming.
    Tries NVIDIA NVENC (ultra-low-latency) first, then libx264 ultrafast zerolatency.
    """

    def __init__(self, width: int, height: int, fps: int = 60, bitrate_mbps: int = 16):
        if not has_pyav():
            raise RuntimeError("PyAV or numpy is not installed")
        self.width = max(160, (int(width) // 2) * 2)
        self.height = max(120, (int(height) // 2) * 2)
        self.fps = max(15, min(144, int(fps)))
        self.bitrate_mbps = max(2, min(50, int(bitrate_mbps)))
        self._codec = None
        self.encoder_name = ""
        self._force_idr_next = True
        self._last_sps_pps: Optional[bytes] = None
        self._resize_buf = None
        self._i420_buf = None
        self._lock = threading.Lock()
        self._open_best_encoder()

    def _try_open(self, codec_name: str, options: dict, label: str) -> bool:
        try:
            ctx = _av.CodecContext.create(codec_name, "w")
            ctx.width = self.width
            ctx.height = self.height
            ctx.pix_fmt = "yuv420p"
            from fractions import Fraction

            ctx.time_base = Fraction(1, self.fps)
            ctx.framerate = Fraction(self.fps, 1)
            ctx.bit_rate = self.bitrate_mbps * 1_000_000
            ctx.max_b_frames = 0
            ctx.gop_size = max(self.fps, 60)
            ctx.thread_type = "SLICE" if codec_name == "libx264" else "NONE"
            ctx.options = dict(options)
            ctx.open()
            self._codec = ctx
            self.encoder_name = label
            return True
        except Exception:
            return False

    def _open_best_encoder(self):
        gop = str(max(self.fps, 60))
        br_str = f"{self.bitrate_mbps}M"
        buf_str = f"{max(2, self.bitrate_mbps // 2)}M"

        # 1. NVIDIA NVENC (modern preset p1 + tune ull + parallel slices for CS2 / BeamNG)
        if self._try_open(
            "h264_nvenc",
            {
                "preset": "p1",
                "tune": "ull",
                "zerolatency": "1",
                "rc": "cbr",
                "bf": "0",
                "delay": "0",
                "slices": "4",
                "g": gop,
                "forced-idr": "1",
                "repeat-headers": "1",
                "no-scenecut": "1",
                "spatial-aq": "0",
                "temporal-aq": "0",
                "maxrate": br_str,
                "bufsize": buf_str,
            },
            "nvenc",
        ):
            return

        # 1b. NVIDIA NVENC (p1 without slices if driver rejects slices option)
        if self._try_open(
            "h264_nvenc",
            {
                "preset": "p1",
                "tune": "ull",
                "zerolatency": "1",
                "rc": "cbr",
                "bf": "0",
                "delay": "0",
                "g": gop,
                "forced-idr": "1",
                "repeat-headers": "1",
                "no-scenecut": "1",
                "spatial-aq": "0",
                "temporal-aq": "0",
                "maxrate": br_str,
                "bufsize": buf_str,
            },
            "nvenc",
        ):
            return

        # 2. NVIDIA NVENC (legacy driver preset llhp)
        if self._try_open(
            "h264_nvenc",
            {
                "preset": "llhp",
                "zerolatency": "1",
                "rc": "cbr",
                "bf": "0",
                "delay": "0",
                "g": gop,
                "forced-idr": "1",
                "repeat-headers": "1",
            },
            "nvenc",
        ):
            return

        # 3. CPU libx264 ultrafast zerolatency fallback
        cpu_threads = str(max(1, min(6, (os.cpu_count() or 2))))
        if self._try_open(
            "libx264",
            {
                "preset": "ultrafast",
                "tune": "zerolatency",
                "profile": "baseline",
                "coder": "0",
                "aq-mode": "0",
                "weightp": "0",
                "deblock": "-1:-1",
                "bf": "0",
                "rc-lookahead": "0",
                "sync-lookahead": "0",
                "sliced-threads": "1",
                "threads": cpu_threads,
                "repeat-headers": "1",
                "annexb": "1",
                "g": gop,
                "keyint_min": gop,
                "scenecut": "0",
                "vbv-maxrate": str(self.bitrate_mbps * 1000),
                "vbv-bufsize": str(max(2000, self.bitrate_mbps * 500)),
            },
            "x264",
        ):
            return

        raise RuntimeError("Neither h264_nvenc nor libx264 could be initialized")

    def force_idr(self):
        with self._lock:
            self._force_idr_next = True

    def reconfigure(self, width: int, height: int, fps: int, bitrate_mbps: int) -> bool:
        nw = max(160, (int(width) // 2) * 2)
        nh = max(120, (int(height) // 2) * 2)
        nf = max(15, min(144, int(fps)))
        nb = max(2, min(50, int(bitrate_mbps)))
        with self._lock:
            if nw == self.width and nh == self.height and nf == self.fps and nb == self.bitrate_mbps:
                return False
            # Minor bitrate change only: recreate cleanly so NVENC/CBR honors target immediately
            self.width = nw
            self.height = nh
            self.fps = nf
            self.bitrate_mbps = nb
            self._resize_buf = None
            self._i420_buf = None
            self._close_unlocked()
            self._open_best_encoder()
            self._force_idr_next = True
            return True

    def encode_bgr(self, bgr_array) -> Optional[tuple[bytes, bool]]:
        """Encodes a BGR24 numpy frame into (annex_b_bytes, is_keyframe)."""
        with self._lock:
            if self._codec is None:
                return None
            arr = bgr_array
            h, w = arr.shape[:2]
            if w != self.width or h != self.height:
                if _HAS_CV2:
                    if self._resize_buf is None or self._resize_buf.shape[:2] != (self.height, self.width):
                        self._resize_buf = _np.empty((self.height, self.width, 3), dtype=_np.uint8)
                    _cv2.resize(arr, (self.width, self.height), dst=self._resize_buf, interpolation=_cv2.INTER_LINEAR)
                    arr = self._resize_buf
                else:
                    return None
            if _HAS_CV2:
                i420_h = (self.height * 3) // 2
                if self._i420_buf is None or self._i420_buf.shape != (i420_h, self.width):
                    self._i420_buf = _np.empty((i420_h, self.width), dtype=_np.uint8)
                _cv2.cvtColor(arr, _cv2.COLOR_BGR2YUV_I420, dst=self._i420_buf)
                frame = _av.VideoFrame.from_ndarray(self._i420_buf, format="yuv420p")
            else:
                frame = _av.VideoFrame.from_ndarray(_np.ascontiguousarray(arr), format="bgr24").reformat(format="yuv420p")

            if self._force_idr_next:
                try:
                    frame.pict_type = _av.video.frame.PictureType.I
                except Exception:
                    try:
                        frame.pict_type = 1
                    except Exception:
                        pass
                self._force_idr_next = False

            packets = self._codec.encode(frame)
            if not packets:
                return None
            out = bytearray()
            is_key = False
            for pkt in packets:
                if pkt.is_keyframe:
                    is_key = True
                out.extend(bytes(pkt))
            if not out:
                return None

            data = bytes(out)
            if is_key:
                hdr = _extract_sps_pps_prefix(data)
                if hdr:
                    self._last_sps_pps = hdr
                elif self._last_sps_pps and not _contains_sps(data):
                    data = self._last_sps_pps + data
            return data, is_key

    def _close_unlocked(self):
        if self._codec is not None:
            try:
                self._codec.close()
            except Exception:
                pass
            self._codec = None

    def close(self):
        with self._lock:
            self._close_unlocked()


class UdpVideoSender:
    """
    Direct low-latency UDP video channel for Wi-Fi / LAN / Tailscale.
    Supports simple token-authenticated client endpoint registration so the server
    punches straight back to the phone without router config over LAN or Tailscale.
    """

    def __init__(self, port: int, on_client_ready=None, on_input=None):
        self.port = int(port)
        self.token = secrets.randbits(32) or 1
        self._on_client_ready = on_client_ready
        self._on_input = on_input
        self._sock: Optional[socket.socket] = None
        self._target_addr: Optional[tuple[str, int]] = None
        self._stop = threading.Event()
        self._thread: Optional[threading.Thread] = None
        self._last_hello_ts = 0.0
        self.active = False

    def start(self) -> bool:
        try:
            sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            # Moderate send buffer to avoid latency buildup (bufferbloat)
            try:
                sock.setsockopt(socket.SOL_SOCKET, socket.SO_SNDBUF, 256 * 1024)
            except Exception:
                pass
            try:
                sock.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 128 * 1024)
            except Exception:
                pass
            sock.bind(("0.0.0.0", self.port))
            sock.settimeout(0.25)
            self._sock = sock
            self._stop.clear()
            self._thread = threading.Thread(target=self._recv_loop, daemon=True)
            self._thread.start()
            return True
        except Exception:
            self.close()
            return False

    def _recv_loop(self):
        import json as _json

        tok_bytes = struct.pack("<I", self.token)
        expected_hello = UDP_HELLO_MAGIC + tok_bytes
        expected_input = UDP_INPUT_MAGIC + tok_bytes
        while not self._stop.is_set() and self._sock is not None:
            try:
                data, addr = self._sock.recvfrom(2048)
            except socket.timeout:
                continue
            except OSError:
                break
            except Exception:
                continue
            if data.startswith(expected_input):
                if self._on_input is not None and len(data) > 8:
                    try:
                        msg = _json.loads(data[8:].decode("utf-8"))
                        if isinstance(msg, dict):
                            self._on_input(msg)
                    except Exception:
                        pass
                continue
            if data.startswith(expected_hello):
                first = self._target_addr != addr
                self._target_addr = addr
                self._last_hello_ts = time.monotonic()
                self.active = True
                try:
                    self._sock.sendto(UDP_HELLO_ACK + tok_bytes, addr)
                except Exception:
                    pass
                if first and self._on_client_ready is not None:
                    try:
                        self._on_client_ready(addr)
                    except Exception:
                        pass

    def has_live_client(self) -> bool:
        return self.active and self._target_addr is not None and (time.monotonic() - self._last_hello_ts) < 12.0

    def send_frame(
        self,
        frame_id: int,
        payload: bytes,
        is_h264: bool,
        is_keyframe: bool,
        send_ts_ms: int,
        enc_ms: int = 0,
    ) -> bool:
        sock = self._sock
        addr = self._target_addr
        if sock is None or addr is None or not self.has_live_client():
            return False
        total_len = len(payload)
        if total_len == 0:
            return False
        chunk_count = (total_len + UDP_MAX_PAYLOAD - 1) // UDP_MAX_PAYLOAD
        if chunk_count > 65535:
            return False
        flags = (UDP_FLAG_KEYFRAME if is_keyframe else 0) | (UDP_FLAG_H264 if is_h264 else 0)
        fid = frame_id & 0xFFFFFFFF
        ts32 = send_ts_ms & 0xFFFFFFFF
        tok = self.token & 0xFFFFFFFF
        enc_b = max(0, min(255, int(enc_ms)))
        for idx in range(chunk_count):
            start = idx * UDP_MAX_PAYLOAD
            end = start + UDP_MAX_PAYLOAD
            pkt = UDP_HEADER.pack(
                UDP_MAGIC,
                tok,
                fid,
                idx,
                chunk_count,
                ts32,
                flags,
                enc_b,
            ) + payload[start:end]
            try:
                sock.sendto(pkt, addr)
            except OSError:
                return False
        return True

    def deactivate(self):
        self.active = False
        self._target_addr = None

    def close(self):
        self._stop.set()
        self.active = False
        self._target_addr = None
        sock = self._sock
        self._sock = None
        if sock is not None:
            try:
                sock.close()
            except Exception:
                pass
