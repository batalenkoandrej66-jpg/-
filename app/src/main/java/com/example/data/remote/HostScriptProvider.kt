package com.example.data.remote

object HostScriptProvider {

    const val PIP_INSTALL_CMD = "pip install websockets mss pillow pyautogui"
    const val PIP_VGAMEPAD_CMD = "pip install vgamepad"
    const val RUN_CMD = "python pulsedeck_host.py --port 8765"

    val PYTHON_HOST_SCRIPT: String = """
# PulseDeck PC Host v1.0 (Windows / macOS / Linux)
# Установка: pip install websockets mss pillow pyautogui
# Для виртуального Xbox 360 геймпада на Windows: pip install vgamepad
import argparse, asyncio, io, json, socket, time
import mss, pyautogui
from PIL import Image
import websockets

pyautogui.FAILSAFE = False
pyautogui.PAUSE = 0

try:
    import vgamepad as vg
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
    print("[PulseDeck] Виртуальный Xbox-геймпад активирован!")
except Exception:
    PAD = None
    BTN_MAP = {}
    print("[PulseDeck] vgamepad не установлен — геймпад эмулируется клавиатурой.")

FALLBACK_KEYS = {
    "A": "space", "B": "esc", "X": "e", "Y": "r",
    "LB": "q", "RB": "f", "LT": "shift", "RT": "ctrl",
    "START": "enter", "SELECT": "tab",
    "DPAD_UP": "up", "DPAD_DOWN": "down",
    "DPAD_LEFT": "left", "DPAD_RIGHT": "right",
}

def reset_all():
    if PAD:
        PAD.reset()
        PAD.update()

def handle_input(msg, screen_w, screen_h):
    t = msg.get("type")
    if t == "mouse_abs":
        pyautogui.moveTo(int(msg["x"] * screen_w), int(msg["y"] * screen_h))
    elif t == "mouse_rel":
        pyautogui.moveRel(int(msg["dx"]), int(msg["dy"]))
    elif t == "mouse_btn":
        btn = msg.get("button", "left")
        (pyautogui.mouseDown if msg.get("pressed") else pyautogui.mouseUp)(button=btn)
    elif t == "mouse_scroll":
        pyautogui.scroll(int(msg.get("dy", 0)))
    elif t == "shortcut":
        keys = msg.get("keys", [])
        if keys:
            pyautogui.hotkey(*keys)
    elif t == "text":
        pyautogui.typewrite(msg.get("value", ""))
    elif t == "gp_btn":
        name, pressed = msg.get("button"), msg.get("pressed", False)
        if PAD and name in BTN_MAP:
            (PAD.press_button if pressed else PAD.release_button)(BTN_MAP[name])
            PAD.update()
        elif name in FALLBACK_KEYS:
            (pyautogui.keyDown if pressed else pyautogui.keyUp)(FALLBACK_KEYS[name])
    elif t == "gp_stick":
        x, y = float(msg.get("x", 0)), float(msg.get("y", 0))
        if PAD:
            if msg.get("stick") == "left":
                PAD.left_joystick_float(x_value_float=x, y_value_float=-y)
            else:
                PAD.right_joystick_float(x_value_float=x, y_value_float=-y)
            PAD.update()
        elif msg.get("stick") == "right":
            pyautogui.moveRel(int(x * 18), int(y * 18))
    elif t == "gp_trigger":
        val = float(msg.get("value", 0))
        if PAD:
            if msg.get("side") == "left":
                PAD.left_trigger_float(value_float=val)
            else:
                PAD.right_trigger_float(value_float=val)
            PAD.update()
    elif t == "reset_all":
        reset_all()

async def stream_handler(ws, password):
    cfg = {"quality": 68, "max_width": 1280, "fps": 60}
    with mss.mss() as sct:
        mon = sct.monitors[1]
        sw, sh = mon["width"], mon["height"]
        await ws.send(json.dumps({
            "type": "ready", "host": socket.gethostname(),
            "width": sw, "height": sh
        }))

        async def recv_loop():
            async for raw in ws:
                msg = json.loads(raw)
                t = msg.get("type")
                if t == "hello":
                    if password and msg.get("password", "") != password:
                        await ws.send(json.dumps({"type": "error", "message": "Неверный пароль хоста"}))
                        await ws.close()
                        return
                    cfg["quality"] = int(msg.get("quality", cfg["quality"]))
                    cfg["max_width"] = int(msg.get("max_width", cfg["max_width"]))
                    cfg["fps"] = max(10, min(60, int(msg.get("fps", cfg["fps"]))))
                elif t == "config":
                    cfg["quality"] = int(msg.get("quality", cfg["quality"]))
                    cfg["max_width"] = int(msg.get("max_width", cfg["max_width"]))
                    cfg["fps"] = max(10, min(60, int(msg.get("fps", cfg["fps"]))))
                elif t == "ping":
                    await ws.send(json.dumps({"type": "pong", "ts": msg.get("ts", 0)}))
                else:
                    handle_input(msg, sw, sh)

        async def send_loop():
            buf = io.BytesIO()
            while True:
                t0 = time.monotonic()
                shot = sct.grab(mon)
                img = Image.frombytes("RGB", shot.size, shot.bgra, "raw", "BGRX")
                if img.width > cfg["max_width"]:
                    h = int(img.height * (cfg["max_width"] / img.width))
                    img = img.resize((cfg["max_width"], h), Image.BILINEAR)
                buf.seek(0)
                buf.truncate()
                img.save(buf, format="JPEG", quality=cfg["quality"], optimize=False)
                await ws.send(buf.getvalue())
                sleep_s = max(0.0, (1.0 / cfg["fps"]) - (time.monotonic() - t0))
                await asyncio.sleep(sleep_s)

        try:
            await asyncio.gather(recv_loop(), send_loop())
        finally:
            reset_all()

async def main():
    p = argparse.ArgumentParser()
    p.add_argument("--port", type=int, default=8765)
    p.add_argument("--password", type=str, default="")
    args = p.parse_args()
    print(f"[PulseDeck] Сервер запущен: ws://0.0.0.0:{args.port}/stream")
    async with websockets.serve(lambda ws: stream_handler(ws, args.password), "0.0.0.0", args.port, max_size=None):
        await asyncio.Future()

if __name__ == "__main__":
    asyncio.run(main())
""".trimIndent()
}
