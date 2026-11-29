#!/usr/bin/env python3
"""
S!pad PC Receiver v2.0 — Low-Latency Wi-Fi Virtual Gamepad Server
Supports:
  • Auto-Discovery on LAN Wi-Fi (UDP 5151 probe responder + beacon)
  • Bidirectional Low-Latency Input + Ping/Pong RTT + Live Game Rumble (UDP 5150)
  • Virtual Xbox 360 Controller (vgamepad / ViGEmBus)
  • Virtual DualShock 4 Controller (vgamepad / ViGEmBus)
  • Zero-Driver Keyboard & Mouse Mode (Windows Win32 SendInput / pynput)
  • Linux uinput Virtual Gamepad (optional python-evdev)
  • Built-in Dark Desktop GUI with Live Controller Visualizer + CLI (--nogui) mode
"""

import argparse
import ctypes
import json
import math
import os
import platform
import queue
import signal
import socket
import struct
import sys
import threading
import time
from typing import Callable, Dict, Optional, Set, Tuple

# ---------------------------------------------------------------------------
# Protocol Constants (Must match Android PacketModels.kt exactly)
# ---------------------------------------------------------------------------
MAGIC_HEADER = 0x5350  # "SP"
EXPECTED_VERSION = 1
PACKET_SIZE = 24
DEFAULT_PORT = 5150
DISCOVERY_PORT = 5151
DISCOVERY_PROBE_PREFIX = "SPAD_DISCOVER"
RECEIVER_VERSION = "2.0"

FLAG_INPUT = 0x00
FLAG_PING = 0x01
FLAG_PONG = 0x02
FLAG_RUMBLE = 0x03
FLAG_DISCONNECT = 0x04

MODE_DIAGNOSTIC = 0
MODE_XBOX360 = 1
MODE_DS4 = 2
MODE_KEYBOARD = 3
MODE_UINPUT = 4

MODE_LABELS = {
    MODE_XBOX360: "Xbox 360 Virtual Pad",
    MODE_DS4: "DualShock 4 Virtual Pad",
    MODE_KEYBOARD: "Keyboard & Mouse Mode",
    MODE_UINPUT: "Linux uinput Gamepad",
    MODE_DIAGNOSTIC: "Diagnostic Mode",
}

WATCHDOG_TIMEOUT_SECONDS = 3.5  # Android sends keep-alive pings every 0.5s

# Button Bitmask Flags (matching Android SpadPacketSerializer)
BTN_A = 1 << 0
BTN_B = 1 << 1
BTN_X = 1 << 2
BTN_Y = 1 << 3
BTN_DPAD_UP = 1 << 4
BTN_DPAD_DOWN = 1 << 5
BTN_DPAD_LEFT = 1 << 6
BTN_DPAD_RIGHT = 1 << 7
BTN_L1 = 1 << 8
BTN_R1 = 1 << 9
BTN_START = 1 << 10
BTN_SELECT = 1 << 11
BTN_L3 = 1 << 12
BTN_R3 = 1 << 13
BTN_GUIDE = 1 << 14

# Optional third-party backends
try:
    import vgamepad as vg
    VGAMEPAD_AVAILABLE = True
except Exception:
    vg = None
    VGAMEPAD_AVAILABLE = False

try:
    from pynput.keyboard import Controller as PynputKeyboard, Key as PynputKey
    from pynput.mouse import Button as PynputMouseButton, Controller as PynputMouse
    PYNPUT_AVAILABLE = True
except Exception:
    PynputKeyboard = None
    PynputKey = None
    PynputMouse = None
    PynputMouseButton = None
    PYNPUT_AVAILABLE = False

try:
    import evdev
    from evdev import AbsInfo, UInput, ecodes
    EVDEV_AVAILABLE = platform.system() == "Linux"
except Exception:
    evdev = None
    UInput = None
    ecodes = None
    EVDEV_AVAILABLE = False

try:
    import tkinter as tk
    from tkinter import ttk
    TKINTER_AVAILABLE = True
except Exception:
    tk = None
    ttk = None
    TKINTER_AVAILABLE = False


# ---------------------------------------------------------------------------
# Network Utilities
# ---------------------------------------------------------------------------
def get_local_lan_ip() -> str:
    """Detects the PC's primary LAN IPv4 address used for Wi-Fi/Ethernet."""
    candidates = []
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            s.connect(("8.8.8.8", 80))
            ip = s.getsockname()[0]
            if ip and not ip.startswith("127."):
                return ip
        finally:
            s.close()
    except Exception:
        pass

    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ip = info[4][0]
            if ip and not ip.startswith("127.") and not ip.startswith("169.254."):
                candidates.append(ip)
    except Exception:
        pass

    return candidates[0] if candidates else "127.0.0.1"


def get_broadcast_targets(lan_ip: str) -> Set[str]:
    targets = {"255.255.255.255"}
    parts = lan_ip.split(".")
    if len(parts) == 4 and not lan_ip.startswith("127."):
        targets.add(f"{parts[0]}.{parts[1]}.{parts[2]}.255")
    return targets


# ---------------------------------------------------------------------------
# Controller Backends
# ---------------------------------------------------------------------------
class BaseBackend:
    mode_code: int = MODE_DIAGNOSTIC
    label: str = MODE_LABELS[MODE_DIAGNOSTIC]

    def apply(self, state: dict) -> None:
        pass

    def reset(self) -> None:
        pass

    def close(self) -> None:
        self.reset()


class DiagnosticBackend(BaseBackend):
    mode_code = MODE_DIAGNOSTIC
    label = MODE_LABELS[MODE_DIAGNOSTIC]


class Xbox360Backend(BaseBackend):
    mode_code = MODE_XBOX360
    label = MODE_LABELS[MODE_XBOX360]

    def __init__(self, on_rumble: Callable[[int, int], None]):
        if not VGAMEPAD_AVAILABLE:
            raise RuntimeError("vgamepad is not installed. Run: pip install vgamepad")
        self.on_rumble = on_rumble
        self.pad = vg.VX360Gamepad()
        try:
            self.pad.register_notification(callback_function=self._rumble_callback)
        except Exception:
            pass

    def _rumble_callback(self, client, target, large_motor, small_motor, led_number, user_data):
        try:
            self.on_rumble(int(large_motor) & 0xFF, int(small_motor) & 0xFF)
        except Exception:
            pass

    def apply(self, state: dict) -> None:
        self.pad.left_joystick(x_value=state["stick_lx"], y_value=state["stick_ly"])
        self.pad.right_joystick(x_value=state["stick_rx"], y_value=state["stick_ry"])
        self.pad.left_trigger(value=state["trigger_l"])
        self.pad.right_trigger(value=state["trigger_r"])

        b = state["buttons"]
        mapping = (
            (BTN_A, vg.XUSB_BUTTON.XUSB_GAMEPAD_A),
            (BTN_B, vg.XUSB_BUTTON.XUSB_GAMEPAD_B),
            (BTN_X, vg.XUSB_BUTTON.XUSB_GAMEPAD_X),
            (BTN_Y, vg.XUSB_BUTTON.XUSB_GAMEPAD_Y),
            (BTN_DPAD_UP, vg.XUSB_BUTTON.XUSB_GAMEPAD_DPAD_UP),
            (BTN_DPAD_DOWN, vg.XUSB_BUTTON.XUSB_GAMEPAD_DPAD_DOWN),
            (BTN_DPAD_LEFT, vg.XUSB_BUTTON.XUSB_GAMEPAD_DPAD_LEFT),
            (BTN_DPAD_RIGHT, vg.XUSB_BUTTON.XUSB_GAMEPAD_DPAD_RIGHT),
            (BTN_L1, vg.XUSB_BUTTON.XUSB_GAMEPAD_LEFT_SHOULDER),
            (BTN_R1, vg.XUSB_BUTTON.XUSB_GAMEPAD_RIGHT_SHOULDER),
            (BTN_START, vg.XUSB_BUTTON.XUSB_GAMEPAD_START),
            (BTN_SELECT, vg.XUSB_BUTTON.XUSB_GAMEPAD_BACK),
            (BTN_L3, vg.XUSB_BUTTON.XUSB_GAMEPAD_LEFT_THUMB),
            (BTN_R3, vg.XUSB_BUTTON.XUSB_GAMEPAD_RIGHT_THUMB),
            (BTN_GUIDE, vg.XUSB_BUTTON.XUSB_GAMEPAD_GUIDE),
        )
        for bit, btn in mapping:
            if b & bit:
                self.pad.press_button(button=btn)
            else:
                self.pad.release_button(button=btn)

        self.pad.update()

    def reset(self) -> None:
        try:
            self.pad.reset()
            self.pad.update()
        except Exception:
            pass

    def close(self) -> None:
        try:
            self.pad.unregister_notification()
        except Exception:
            pass
        self.reset()
        self.pad = None


class DualShock4Backend(BaseBackend):
    mode_code = MODE_DS4
    label = MODE_LABELS[MODE_DS4]

    def __init__(self, on_rumble: Callable[[int, int], None]):
        if not VGAMEPAD_AVAILABLE:
            raise RuntimeError("vgamepad is not installed. Run: pip install vgamepad")
        self.on_rumble = on_rumble
        self.pad = vg.VDS4Gamepad()
        try:
            self.pad.register_notification(callback_function=self._rumble_callback)
        except Exception:
            pass

    def _rumble_callback(self, client, target, large_motor, small_motor, lightbar_color, user_data):
        try:
            self.on_rumble(int(large_motor) & 0xFF, int(small_motor) & 0xFF)
        except Exception:
            pass

    def apply(self, state: dict) -> None:
        # DS4 float Y axis: -1.0 is UP, +1.0 is DOWN; S!pad sends +32767 for UP
        lx = max(-1.0, min(1.0, state["stick_lx"] / 32767.0))
        ly = max(-1.0, min(1.0, -state["stick_ly"] / 32767.0))
        rx = max(-1.0, min(1.0, state["stick_rx"] / 32767.0))
        ry = max(-1.0, min(1.0, -state["stick_ry"] / 32767.0))

        self.pad.left_joystick_float(x_value_float=lx, y_value_float=ly)
        self.pad.right_joystick_float(x_value_float=rx, y_value_float=ry)
        self.pad.left_trigger_float(value_float=state["trigger_l"] / 255.0)
        self.pad.right_trigger_float(value_float=state["trigger_r"] / 255.0)

        b = state["buttons"]
        mapping = (
            (BTN_A, vg.DS4_BUTTONS.DS4_BUTTON_CROSS),
            (BTN_B, vg.DS4_BUTTONS.DS4_BUTTON_CIRCLE),
            (BTN_X, vg.DS4_BUTTONS.DS4_BUTTON_SQUARE),
            (BTN_Y, vg.DS4_BUTTONS.DS4_BUTTON_TRIANGLE),
            (BTN_L1, vg.DS4_BUTTONS.DS4_BUTTON_SHOULDER_LEFT),
            (BTN_R1, vg.DS4_BUTTONS.DS4_BUTTON_SHOULDER_RIGHT),
            (BTN_START, vg.DS4_BUTTONS.DS4_BUTTON_OPTIONS),
            (BTN_SELECT, vg.DS4_BUTTONS.DS4_BUTTON_SHARE),
            (BTN_L3, vg.DS4_BUTTONS.DS4_BUTTON_THUMB_LEFT),
            (BTN_R3, vg.DS4_BUTTONS.DS4_BUTTON_THUMB_RIGHT),
        )
        for bit, btn in mapping:
            if b & bit:
                self.pad.press_button(button=btn)
            else:
                self.pad.release_button(button=btn)

        if b & BTN_GUIDE:
            self.pad.press_special_button(special_button=vg.DS4_SPECIAL_BUTTONS.DS4_SPECIAL_BUTTON_PS)
        else:
            self.pad.release_special_button(special_button=vg.DS4_SPECIAL_BUTTONS.DS4_SPECIAL_BUTTON_PS)

        # D-Pad hat mapping
        up = bool(b & BTN_DPAD_UP)
        down = bool(b & BTN_DPAD_DOWN)
        left = bool(b & BTN_DPAD_LEFT)
        right = bool(b & BTN_DPAD_RIGHT)
        if up and right:
            dpad = vg.DS4_DPAD_DIRECTIONS.DS4_BUTTON_DPAD_NORTHEAST
        elif down and right:
            dpad = vg.DS4_DPAD_DIRECTIONS.DS4_BUTTON_DPAD_SOUTHEAST
        elif down and left:
            dpad = vg.DS4_DPAD_DIRECTIONS.DS4_BUTTON_DPAD_SOUTHWEST
        elif up and left:
            dpad = vg.DS4_DPAD_DIRECTIONS.DS4_BUTTON_DPAD_NORTHWEST
        elif up:
            dpad = vg.DS4_DPAD_DIRECTIONS.DS4_BUTTON_DPAD_NORTH
        elif right:
            dpad = vg.DS4_DPAD_DIRECTIONS.DS4_BUTTON_DPAD_EAST
        elif down:
            dpad = vg.DS4_DPAD_DIRECTIONS.DS4_BUTTON_DPAD_SOUTH
        elif left:
            dpad = vg.DS4_DPAD_DIRECTIONS.DS4_BUTTON_DPAD_WEST
        else:
            dpad = vg.DS4_DPAD_DIRECTIONS.DS4_BUTTON_DPAD_NONE
        self.pad.directional_pad(direction=dpad)

        self.pad.update()

    def reset(self) -> None:
        try:
            self.pad.reset()
            self.pad.update()
        except Exception:
            pass

    def close(self) -> None:
        try:
            self.pad.unregister_notification()
        except Exception:
            pass
        self.reset()
        self.pad = None


# ---------------------------------------------------------------------------
# Zero-Driver Windows Win32 SendInput + Cross-platform pynput Keyboard/Mouse
# ---------------------------------------------------------------------------
if platform.system() == "Windows":
    PUL = ctypes.POINTER(ctypes.c_ulong)

    class _KeyBdInput(ctypes.Structure):
        _fields_ = [
            ("wVk", ctypes.c_ushort),
            ("wScan", ctypes.c_ushort),
            ("dwFlags", ctypes.c_ulong),
            ("time", ctypes.c_ulong),
            ("dwExtraInfo", PUL),
        ]

    class _HardwareInput(ctypes.Structure):
        _fields_ = [
            ("uMsg", ctypes.c_ulong),
            ("wParamL", ctypes.c_short),
            ("wParamH", ctypes.c_ushort),
        ]

    class _MouseInput(ctypes.Structure):
        _fields_ = [
            ("dx", ctypes.c_long),
            ("dy", ctypes.c_long),
            ("mouseData", ctypes.c_ulong),
            ("dwFlags", ctypes.c_ulong),
            ("time", ctypes.c_ulong),
            ("dwExtraInfo", PUL),
        ]

    class _InputUnion(ctypes.Union):
        _fields_ = [("ki", _KeyBdInput), ("mi", _MouseInput), ("hi", _HardwareInput)]

    class _InputStruct(ctypes.Structure):
        _fields_ = [("type", ctypes.c_ulong), ("ii", _InputUnion)]

    # Hardware scan codes (work inside DirectX/Vulkan games as well as desktop apps)
    WIN_SCANCODES = {
        "w": (0x11, False),
        "a": (0x1E, False),
        "s": (0x1F, False),
        "d": (0x20, False),
        "e": (0x12, False),
        "r": (0x13, False),
        "q": (0x10, False),
        "f": (0x21, False),
        "c": (0x2E, False),
        "space": (0x39, False),
        "lctrl": (0x1D, False),
        "lshift": (0x2A, False),
        "esc": (0x01, False),
        "tab": (0x0F, False),
        "up": (0x48, True),
        "down": (0x50, True),
        "left": (0x4B, True),
        "right": (0x4D, True),
    }

    def _win_send_key(key_name: str, pressed: bool) -> None:
        entry = WIN_SCANCODES.get(key_name)
        if not entry:
            return
        scan, extended = entry
        flags = 0x0008  # KEYEVENTF_SCANCODE
        if extended:
            flags |= 0x0001  # KEYEVENTF_EXTENDEDKEY
        if not pressed:
            flags |= 0x0002  # KEYEVENTF_KEYUP
        extra = ctypes.c_ulong(0)
        ii = _InputUnion()
        ii.ki = _KeyBdInput(0, scan, flags, 0, ctypes.pointer(extra))
        x = _InputStruct(ctypes.c_ulong(1), ii)
        ctypes.windll.user32.SendInput(1, ctypes.pointer(x), ctypes.sizeof(x))

    def _win_send_mouse_move(dx: int, dy: int) -> None:
        if dx == 0 and dy == 0:
            return
        extra = ctypes.c_ulong(0)
        ii = _InputUnion()
        ii.mi = _MouseInput(dx, dy, 0, 0x0001, 0, ctypes.pointer(extra))  # MOUSEEVENTF_MOVE
        x = _InputStruct(ctypes.c_ulong(0), ii)
        ctypes.windll.user32.SendInput(1, ctypes.pointer(x), ctypes.sizeof(x))

    def _win_send_mouse_btn(button: str, pressed: bool) -> None:
        if button == "left":
            flag = 0x0002 if pressed else 0x0004
        else:
            flag = 0x0008 if pressed else 0x0010
        extra = ctypes.c_ulong(0)
        ii = _InputUnion()
        ii.mi = _MouseInput(0, 0, 0, flag, 0, ctypes.pointer(extra))
        x = _InputStruct(ctypes.c_ulong(0), ii)
        ctypes.windll.user32.SendInput(1, ctypes.pointer(x), ctypes.sizeof(x))


class KeyboardMouseBackend(BaseBackend):
    """Zero-driver Keyboard & Mouse mapper for PC games and desktop apps."""

    mode_code = MODE_KEYBOARD
    label = MODE_LABELS[MODE_KEYBOARD]

    def __init__(self):
        self.is_windows = platform.system() == "Windows"
        if not self.is_windows and not PYNPUT_AVAILABLE:
            raise RuntimeError("On macOS/Linux, install 'pip install pynput' for Keyboard & Mouse mode.")
        self.kb = PynputKeyboard() if (not self.is_windows and PYNPUT_AVAILABLE) else None
        self.mouse = PynputMouse() if (not self.is_windows and PYNPUT_AVAILABLE) else None
        self.held_keys: Set[str] = set()
        self.held_mouse: Set[str] = set()
        self._last_mouse_time = time.time()

    def _pynput_key(self, name: str):
        mapping = {
            "space": PynputKey.space,
            "lctrl": PynputKey.ctrl_l,
            "lshift": PynputKey.shift_l,
            "esc": PynputKey.esc,
            "tab": PynputKey.tab,
            "up": PynputKey.up,
            "down": PynputKey.down,
            "left": PynputKey.left,
            "right": PynputKey.right,
        }
        return mapping.get(name, name)

    def _set_key(self, name: str, active: bool) -> None:
        if active and name not in self.held_keys:
            self.held_keys.add(name)
            if self.is_windows:
                _win_send_key(name, True)
            elif self.kb:
                self.kb.press(self._pynput_key(name))
        elif not active and name in self.held_keys:
            self.held_keys.discard(name)
            if self.is_windows:
                _win_send_key(name, False)
            elif self.kb:
                self.kb.release(self._pynput_key(name))

    def _set_mouse_btn(self, btn: str, active: bool) -> None:
        if active and btn not in self.held_mouse:
            self.held_mouse.add(btn)
            if self.is_windows:
                _win_send_mouse_btn(btn, True)
            elif self.mouse:
                self.mouse.press(PynputMouseButton.left if btn == "left" else PynputMouseButton.right)
        elif not active and btn in self.held_mouse:
            self.held_mouse.discard(btn)
            if self.is_windows:
                _win_send_mouse_btn(btn, False)
            elif self.mouse:
                self.mouse.release(PynputMouseButton.left if btn == "left" else PynputMouseButton.right)

    def apply(self, state: dict) -> None:
        b = state["buttons"]
        lx = state["stick_lx"] / 32767.0
        ly = state["stick_ly"] / 32767.0
        rx = state["stick_rx"] / 32767.0
        ry = state["stick_ry"] / 32767.0

        # Left Stick -> WASD
        self._set_key("w", ly > 0.30)
        self._set_key("s", ly < -0.30)
        self._set_key("d", lx > 0.30)
        self._set_key("a", lx < -0.30)

        # D-Pad -> Arrow keys
        self._set_key("up", bool(b & BTN_DPAD_UP))
        self._set_key("down", bool(b & BTN_DPAD_DOWN))
        self._set_key("left", bool(b & BTN_DPAD_LEFT))
        self._set_key("right", bool(b & BTN_DPAD_RIGHT))

        # Action & system buttons
        self._set_key("space", bool(b & BTN_A))
        self._set_key("lctrl", bool(b & BTN_B))
        self._set_key("e", bool(b & BTN_X))
        self._set_key("r", bool(b & BTN_Y))
        self._set_key("q", bool(b & BTN_L1))
        self._set_key("f", bool(b & BTN_R1))
        self._set_key("esc", bool(b & BTN_START))
        self._set_key("tab", bool(b & BTN_SELECT))
        self._set_key("lshift", bool(b & BTN_L3))
        self._set_key("c", bool(b & BTN_R3))

        # Triggers -> Mouse Buttons (RT = Left Click / Shoot, LT = Right Click / Aim)
        self._set_mouse_btn("right", state["trigger_l"] > 90)
        self._set_mouse_btn("left", state["trigger_r"] > 90)

        # Right Stick -> Smooth Mouse Look
        now = time.time()
        dt = min(0.05, max(0.004, now - self._last_mouse_time))
        self._last_mouse_time = now
        if abs(rx) > 0.12 or abs(ry) > 0.12:
            speed = 950.0  # pixels/sec at full tilt
            dx = int(round(rx * abs(rx) * speed * dt))
            dy = int(round(-ry * abs(ry) * speed * dt))
            if dx != 0 or dy != 0:
                if self.is_windows:
                    _win_send_mouse_move(dx, dy)
                elif self.mouse:
                    self.mouse.move(dx, dy)

    def reset(self) -> None:
        for k in list(self.held_keys):
            self._set_key(k, False)
        for m in list(self.held_mouse):
            self._set_mouse_btn(m, False)


class LinuxUInputBackend(BaseBackend):
    mode_code = MODE_UINPUT
    label = MODE_LABELS[MODE_UINPUT]

    def __init__(self):
        if not EVDEV_AVAILABLE:
            raise RuntimeError("Linux evdev/uinput not available. Install 'pip install evdev'.")
        caps = {
            ecodes.EV_KEY: [
                ecodes.BTN_SOUTH, ecodes.BTN_EAST, ecodes.BTN_NORTH, ecodes.BTN_WEST,
                ecodes.BTN_TL, ecodes.BTN_TR, ecodes.BTN_SELECT, ecodes.BTN_START,
                ecodes.BTN_MODE, ecodes.BTN_THUMBL, ecodes.BTN_THUMBR,
            ],
            ecodes.EV_ABS: [
                (ecodes.ABS_X, AbsInfo(0, -32768, 32767, 16, 128, 0)),
                (ecodes.ABS_Y, AbsInfo(0, -32768, 32767, 16, 128, 0)),
                (ecodes.ABS_RX, AbsInfo(0, -32768, 32767, 16, 128, 0)),
                (ecodes.ABS_RY, AbsInfo(0, -32768, 32767, 16, 128, 0)),
                (ecodes.ABS_Z, AbsInfo(0, 0, 255, 0, 0, 0)),
                (ecodes.ABS_RZ, AbsInfo(0, 0, 255, 0, 0, 0)),
                (ecodes.ABS_HAT0X, AbsInfo(0, -1, 1, 0, 0, 0)),
                (ecodes.ABS_HAT0Y, AbsInfo(0, -1, 1, 0, 0, 0)),
            ],
        }
        self.ui = UInput(caps, name="S!pad Virtual Xbox Controller", vendor=0x045E, product=0x028E)

    def apply(self, state: dict) -> None:
        b = state["buttons"]
        self.ui.write(ecodes.EV_ABS, ecodes.ABS_X, state["stick_lx"])
        self.ui.write(ecodes.EV_ABS, ecodes.ABS_Y, -state["stick_ly"])
        self.ui.write(ecodes.EV_ABS, ecodes.ABS_RX, state["stick_rx"])
        self.ui.write(ecodes.EV_ABS, ecodes.ABS_RY, -state["stick_ry"])
        self.ui.write(ecodes.EV_ABS, ecodes.ABS_Z, state["trigger_l"])
        self.ui.write(ecodes.EV_ABS, ecodes.ABS_RZ, state["trigger_r"])

        hat_x = (1 if (b & BTN_DPAD_RIGHT) else 0) - (1 if (b & BTN_DPAD_LEFT) else 0)
        hat_y = (1 if (b & BTN_DPAD_DOWN) else 0) - (1 if (b & BTN_DPAD_UP) else 0)
        self.ui.write(ecodes.EV_ABS, ecodes.ABS_HAT0X, hat_x)
        self.ui.write(ecodes.EV_ABS, ecodes.ABS_HAT0Y, hat_y)

        btn_map = (
            (BTN_A, ecodes.BTN_SOUTH),
            (BTN_B, ecodes.BTN_EAST),
            (BTN_X, ecodes.BTN_WEST),
            (BTN_Y, ecodes.BTN_NORTH),
            (BTN_L1, ecodes.BTN_TL),
            (BTN_R1, ecodes.BTN_TR),
            (BTN_SELECT, ecodes.BTN_SELECT),
            (BTN_START, ecodes.BTN_START),
            (BTN_GUIDE, ecodes.BTN_MODE),
            (BTN_L3, ecodes.BTN_THUMBL),
            (BTN_R3, ecodes.BTN_THUMBR),
        )
        for bit, code in btn_map:
            self.ui.write(ecodes.EV_KEY, code, 1 if (b & bit) else 0)
        self.ui.syn()

    def reset(self) -> None:
        self.apply({
            "buttons": 0,
            "stick_lx": 0, "stick_ly": 0,
            "stick_rx": 0, "stick_ry": 0,
            "trigger_l": 0, "trigger_r": 0,
        })

    def close(self) -> None:
        try:
            self.reset()
            self.ui.close()
        except Exception:
            pass


# ---------------------------------------------------------------------------
# Core Receiver Engine (Thread-safe, runs identically in GUI or CLI mode)
# ---------------------------------------------------------------------------
def neutral_state() -> dict:
    return {
        "sequence": 0,
        "timestamp": 0,
        "buttons": 0,
        "stick_lx": 0,
        "stick_ly": 0,
        "stick_rx": 0,
        "stick_ry": 0,
        "trigger_l": 0,
        "trigger_r": 0,
    }


def parse_packet(data: bytes) -> Optional[dict]:
    if len(data) != PACKET_SIZE:
        return None
    magic, ver, flags, seq, ts, buttons, lx, ly, rx, ry, lt, rt = struct.unpack(
        "<HBBIIHhhhhBB", data
    )
    if magic != MAGIC_HEADER or ver != EXPECTED_VERSION:
        return None
    return {
        "flags": flags,
        "sequence": seq,
        "timestamp": ts,
        "buttons": buttons,
        "stick_lx": lx,
        "stick_ly": ly,
        "stick_rx": rx,
        "stick_ry": ry,
        "trigger_l": lt,
        "trigger_r": rt,
    }


class SpadReceiverServer:
    def __init__(self, port: int = DEFAULT_PORT, preferred_mode: str = "auto", on_log: Optional[Callable[[str], None]] = None):
        self.port = port
        self.pc_name = socket.gethostname() or "S!pad-PC"
        self.lan_ip = get_local_lan_ip()
        self.os_name = platform.system()
        self.on_log = on_log

        self._lock = threading.Lock()
        self._stop_event = threading.Event()
        self._udp_sock: Optional[socket.socket] = None
        self._disc_sock: Optional[socket.socket] = None

        self.backend: BaseBackend = DiagnosticBackend()
        self.connected_client: Optional[Tuple[str, int]] = None
        self.last_packet_time: float = 0.0
        self.latest_state: dict = neutral_state()
        self.packets_per_sec: int = 0
        self._pps_counter: int = 0
        self._pps_window_start: float = time.time()
        self._last_rumble_sent: Tuple[int, int, float] = (0, 0, 0.0)

        self.switch_mode(preferred_mode)

    def log(self, message: str) -> None:
        stamp = time.strftime("%H:%M:%S")
        line = f"[{stamp}] {message}"
        if self.on_log:
            self.on_log(line)
        else:
            print(line, flush=True)

    def switch_mode(self, mode_key: str) -> Tuple[bool, str]:
        """Switches the active virtual controller backend live."""
        requested = mode_key.lower().strip()
        if requested == "auto":
            if VGAMEPAD_AVAILABLE:
                requested = "xbox360"
            elif EVDEV_AVAILABLE:
                requested = "uinput"
            elif platform.system() == "Windows" or PYNPUT_AVAILABLE:
                requested = "keyboard"
            else:
                requested = "diagnostic"

        with self._lock:
            try:
                new_backend: BaseBackend
                if requested in ("xbox", "xbox360"):
                    new_backend = Xbox360Backend(on_rumble=self.send_rumble_to_phone)
                elif requested in ("ds4", "ps4", "dualshock4"):
                    new_backend = DualShock4Backend(on_rumble=self.send_rumble_to_phone)
                elif requested in ("keyboard", "kb", "kbm"):
                    new_backend = KeyboardMouseBackend()
                elif requested in ("uinput", "linux"):
                    new_backend = LinuxUInputBackend()
                else:
                    new_backend = DiagnosticBackend()

                old = self.backend
                self.backend = new_backend
                if old:
                    old.close()
                self.log(f"Controller driver active: {self.backend.label}")
                return True, self.backend.label
            except Exception as exc:
                self.log(f"Could not switch to '{requested}': {exc}")
                return False, str(exc)

    def send_rumble_to_phone(self, left_motor: int, right_motor: int, force: bool = False) -> bool:
        """Forwards PC game controller vibration to the connected S!pad Android phone."""
        client = self.connected_client
        sock = self._udp_sock
        if not client or not sock:
            return False

        left_val = max(0, min(255, int(left_motor)))
        right_val = max(0, min(255, int(right_motor)))
        now = time.time()
        last_l, last_r, last_t = self._last_rumble_sent

        # Light throttle to avoid flooding identical non-zero rumble callbacks
        if not force and left_val == last_l and right_val == last_r and (now - last_t) < 0.08:
            return True

        self._last_rumble_sent = (left_val, right_val, now)
        packet = struct.pack(
            "<HBBBB",
            MAGIC_HEADER,
            EXPECTED_VERSION,
            FLAG_RUMBLE,
            left_val,
            right_val,
        )
        try:
            sock.sendto(packet, client)
            return True
        except Exception:
            return False

    def reset_neutral(self) -> None:
        with self._lock:
            self.latest_state = neutral_state()
            self.backend.reset()

    def _discovery_payload(self) -> bytes:
        self.lan_ip = get_local_lan_ip()
        payload = {
            "magic": "SPAD_PC",
            "name": self.pc_name,
            "ip": self.lan_ip,
            "port": self.port,
            "os": self.os_name,
            "driver": self.backend.label,
            "version": RECEIVER_VERSION,
        }
        return json.dumps(payload).encode("utf-8")

    def start(self) -> None:
        self._stop_event.clear()

        # Bind main input UDP socket
        self._udp_sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self._udp_sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self._udp_sock.bind(("0.0.0.0", self.port))
        self._udp_sock.settimeout(0.1)

        # Start threads
        threading.Thread(target=self._input_loop, name="SpadInputLoop", daemon=True).start()
        threading.Thread(target=self._discovery_loop, name="SpadDiscoveryLoop", daemon=True).start()

        self.log(f"Listening on Wi-Fi {self.lan_ip}:{self.port} (UDP)")
        self.log(f"Auto-Discovery active on UDP {DISCOVERY_PORT}")

    def stop(self) -> None:
        self._stop_event.set()
        time.sleep(0.12)
        with self._lock:
            try:
                self.backend.close()
            except Exception:
                pass
        for s in (self._udp_sock, self._disc_sock):
            if s:
                try:
                    s.close()
                except Exception:
                    pass
        self._udp_sock = None
        self._disc_sock = None

    def _send_pong(self, addr: Tuple[str, int], seq: int, timestamp: int) -> None:
        sock = self._udp_sock
        if not sock:
            return
        pong = struct.pack(
            "<HBBIIH",
            MAGIC_HEADER,
            EXPECTED_VERSION,
            FLAG_PONG,
            seq & 0xFFFFFFFF,
            timestamp & 0xFFFFFFFF,
            self.backend.mode_code,
        )
        try:
            sock.sendto(pong, addr)
        except Exception:
            pass

    def _input_loop(self) -> None:
        while not self._stop_event.is_set():
            try:
                data, addr = self._udp_sock.recvfrom(128)
            except socket.timeout:
                now = time.time()
                if now - self._pps_window_start >= 1.0:
                    self.packets_per_sec = self._pps_counter
                    self._pps_counter = 0
                    self._pps_window_start = now
                if self.connected_client and (now - self.last_packet_time > WATCHDOG_TIMEOUT_SECONDS):
                    old_client = self.connected_client
                    self.connected_client = None
                    self.packets_per_sec = 0
                    self.reset_neutral()
                    self.log(f"Phone {old_client[0]} disconnected (timeout). Controls reset.")
                continue
            except OSError:
                break

            parsed = parse_packet(data)
            if not parsed:
                continue

            now = time.time()
            flags = parsed["flags"]

            if flags == FLAG_DISCONNECT:
                if self.connected_client == addr:
                    self.log(f"Phone {addr[0]} disconnected cleanly.")
                    self.connected_client = None
                    self.packets_per_sec = 0
                    self.reset_neutral()
                continue

            self.last_packet_time = now
            if self.connected_client != addr:
                self.connected_client = addr
                self.log(f"Phone connected from {addr[0]}:{addr[1]}")

            if flags == FLAG_PING:
                self._send_pong(addr, parsed["sequence"], parsed["timestamp"])
                continue

            if flags == FLAG_INPUT:
                self._pps_counter += 1
                if now - self._pps_window_start >= 1.0:
                    self.packets_per_sec = self._pps_counter
                    self._pps_counter = 0
                    self._pps_window_start = now

                with self._lock:
                    self.latest_state = parsed
                    try:
                        self.backend.apply(parsed)
                    except Exception as exc:
                        self.log(f"Backend input error: {exc}")

    def _discovery_loop(self) -> None:
        try:
            sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
            sock.bind(("0.0.0.0", DISCOVERY_PORT))
            sock.settimeout(0.5)
            self._disc_sock = sock
        except Exception as exc:
            self.log(f"Auto-Discovery port {DISCOVERY_PORT} busy ({exc}). Manual IP still works.")
            return

        last_beacon = 0.0
        while not self._stop_event.is_set():
            try:
                data, addr = sock.recvfrom(512)
                msg = data.decode("utf-8", errors="ignore").strip()
                if msg.startswith(DISCOVERY_PROBE_PREFIX):
                    reply = self._discovery_payload()
                    sock.sendto(reply, addr)
            except socket.timeout:
                pass
            except OSError:
                break

            # Periodic beacon every 2.5s so phones passively discover this PC
            now = time.time()
            if now - last_beacon >= 2.5:
                last_beacon = now
                payload = self._discovery_payload()
                for target in get_broadcast_targets(self.lan_ip):
                    try:
                        sock.sendto(payload, (target, DISCOVERY_PORT))
                    except Exception:
                        pass


# ---------------------------------------------------------------------------
# Dark Cyberpunk Desktop GUI (Built-in tkinter — zero extra dependencies)
# ---------------------------------------------------------------------------
class SpadReceiverGui:
    BG = "#0B0E14"
    CARD = "#141923"
    BORDER = "#242E42"
    CYAN = "#00F0FF"
    GREEN = "#39FF14"
    ORANGE = "#FFB800"
    RED = "#FF3B6B"
    TEXT = "#F1F5F9"
    MUTED = "#8B9BB4"

    def __init__(self, server: SpadReceiverServer):
        self.server = server
        self.log_queue: "queue.Queue[str]" = queue.Queue()
        self.server.on_log = self.log_queue.put

        self.root = tk.Tk()
        self.root.title(f"S!pad PC Receiver v{RECEIVER_VERSION}")
        self.root.geometry("760x620")
        self.root.minsize(700, 560)
        self.root.configure(bg=self.BG)
        self.root.protocol("WM_DELETE_WINDOW", self._on_close)

        self._build_ui()
        self.server.start()
        self._schedule_refresh()

    def _build_ui(self) -> None:
        # Header Bar
        header = tk.Frame(self.root, bg=self.BG)
        header.pack(fill="x", padx=20, pady=(16, 10))

        title_frame = tk.Frame(header, bg=self.BG)
        title_frame.pack(side="left")
        tk.Label(
            title_frame,
            text="S!pad PC RECEIVER",
            fg=self.CYAN,
            bg=self.BG,
            font=("Segoe UI", 16, "bold"),
        ).pack(anchor="w")
        tk.Label(
            title_frame,
            text="Low-Latency Wi-Fi Virtual Gamepad Server  •  v" + RECEIVER_VERSION,
            fg=self.MUTED,
            bg=self.BG,
            font=("Segoe UI", 9),
        ).pack(anchor="w")

        self.status_badge = tk.Label(
            header,
            text="● WAITING FOR PHONE",
            fg=self.ORANGE,
            bg="#262115",
            font=("Segoe UI", 9, "bold"),
            padx=12,
            pady=6,
        )
        self.status_badge.pack(side="right")

        # Top Info Cards Row
        cards = tk.Frame(self.root, bg=self.BG)
        cards.pack(fill="x", padx=20, pady=4)

        # Connection Info Card
        conn_card = tk.Frame(cards, bg=self.CARD, highlightbackground=self.BORDER, highlightthickness=1)
        conn_card.pack(side="left", fill="both", expand=True, padx=(0, 8))

        tk.Label(
            conn_card, text="WI-FI CONNECTION DETAILS", fg=self.MUTED, bg=self.CARD, font=("Segoe UI", 8, "bold")
        ).pack(anchor="w", padx=14, pady=(10, 2))

        ip_row = tk.Frame(conn_card, bg=self.CARD)
        ip_row.pack(fill="x", padx=14, pady=(2, 4))
        self.ip_label = tk.Label(
            ip_row,
            text=f"{self.server.lan_ip}:{self.server.port}",
            fg=self.CYAN,
            bg=self.CARD,
            font=("Consolas", 16, "bold"),
        )
        self.ip_label.pack(side="left")

        copy_btn = tk.Button(
            ip_row,
            text="Copy IP",
            command=self._copy_ip,
            bg="#1E293B",
            fg=self.TEXT,
            activebackground=self.CYAN,
            activeforeground=self.BG,
            relief="flat",
            font=("Segoe UI", 8, "bold"),
            padx=10,
            pady=3,
            cursor="hand2",
        )
        copy_btn.pack(side="right")

        tk.Label(
            conn_card,
            text=f"PC Name: {self.server.pc_name}  •  Auto-Discovery UDP {DISCOVERY_PORT} Active",
            fg=self.MUTED,
            bg=self.CARD,
            font=("Segoe UI", 8),
        ).pack(anchor="w", padx=14, pady=(0, 10))

        # Driver Mode Card
        mode_card = tk.Frame(cards, bg=self.CARD, highlightbackground=self.BORDER, highlightthickness=1)
        mode_card.pack(side="right", fill="both", expand=True, padx=(8, 0))

        tk.Label(
            mode_card, text="VIRTUAL CONTROLLER MODE", fg=self.MUTED, bg=self.CARD, font=("Segoe UI", 8, "bold")
        ).pack(anchor="w", padx=14, pady=(10, 4))

        self.mode_var = tk.StringVar(value=self._mode_code_to_key(self.server.backend.mode_code))
        btn_grid = tk.Frame(mode_card, bg=self.CARD)
        btn_grid.pack(fill="x", padx=12, pady=(0, 6))

        modes = [
            ("Xbox 360", "xbox360"),
            ("DualShock 4", "ds4"),
            ("Keyboard & Mouse", "keyboard"),
            ("Diagnostic", "diagnostic"),
        ]
        self.mode_buttons: Dict[str, tk.Radiobutton] = {}
        for idx, (label, key) in enumerate(modes):
            rb = tk.Radiobutton(
                btn_grid,
                text=label,
                value=key,
                variable=self.mode_var,
                command=lambda k=key: self._switch_mode(k),
                indicatoron=False,
                bg="#1C2333",
                fg=self.TEXT,
                selectcolor="#0E3A47",
                activebackground="#1E3A5F",
                activeforeground=self.CYAN,
                relief="flat",
                font=("Segoe UI", 8, "bold"),
                padx=8,
                pady=5,
                cursor="hand2",
            )
            rb.grid(row=idx // 2, column=idx % 2, sticky="ew", padx=3, pady=3)
            btn_grid.columnconfigure(idx % 2, weight=1)
            self.mode_buttons[key] = rb

        self.driver_hint = tk.Label(
            mode_card,
            text=f"Active: {self.server.backend.label}",
            fg=self.GREEN if self.server.backend.mode_code != MODE_DIAGNOSTIC else self.ORANGE,
            bg=self.CARD,
            font=("Segoe UI", 8, "bold"),
        )
        self.driver_hint.pack(anchor="w", padx=14, pady=(0, 8))

        # Live Gamepad Visualizer Canvas
        vis_card = tk.Frame(self.root, bg=self.CARD, highlightbackground=self.BORDER, highlightthickness=1)
        vis_card.pack(fill="both", expand=True, padx=20, pady=8)

        vis_header = tk.Frame(vis_card, bg=self.CARD)
        vis_header.pack(fill="x", padx=14, pady=(8, 0))
        tk.Label(
            vis_header, text="LIVE CONTROLLER MONITOR", fg=self.MUTED, bg=self.CARD, font=("Segoe UI", 8, "bold")
        ).pack(side="left")

        action_btns = tk.Frame(vis_header, bg=self.CARD)
        action_btns.pack(side="right")

        tk.Button(
            action_btns,
            text="Test Phone Rumble",
            command=self._test_rumble,
            bg="#183440",
            fg=self.CYAN,
            activebackground=self.CYAN,
            activeforeground=self.BG,
            relief="flat",
            font=("Segoe UI", 8, "bold"),
            padx=10,
            pady=3,
            cursor="hand2",
        ).pack(side="left", padx=(0, 6))

        tk.Button(
            action_btns,
            text="Reset Neutral",
            command=self.server.reset_neutral,
            bg="#262C3A",
            fg=self.TEXT,
            activebackground="#3A4459",
            activeforeground=self.TEXT,
            relief="flat",
            font=("Segoe UI", 8, "bold"),
            padx=10,
            pady=3,
            cursor="hand2",
        ).pack(side="left")

        self.canvas = tk.Canvas(vis_card, bg=self.CARD, height=235, highlightthickness=0)
        self.canvas.pack(fill="both", expand=True, padx=12, pady=6)

        # Activity Log
        log_card = tk.Frame(self.root, bg=self.CARD, highlightbackground=self.BORDER, highlightthickness=1)
        log_card.pack(fill="x", padx=20, pady=(2, 16))

        tk.Label(
            log_card, text="ACTIVITY LOG", fg=self.MUTED, bg=self.CARD, font=("Segoe UI", 8, "bold")
        ).pack(anchor="w", padx=14, pady=(8, 2))

        self.log_text = tk.Text(
            log_card,
            height=5,
            bg="#0D1119",
            fg="#CBD5E1",
            font=("Consolas", 8),
            relief="flat",
            state="disabled",
            padx=8,
            pady=6,
        )
        self.log_text.pack(fill="x", padx=12, pady=(0, 10))

    @staticmethod
    def _mode_code_to_key(code: int) -> str:
        return {
            MODE_XBOX360: "xbox360",
            MODE_DS4: "ds4",
            MODE_KEYBOARD: "keyboard",
            MODE_UINPUT: "uinput",
        }.get(code, "diagnostic")

    def _copy_ip(self) -> None:
        self.root.clipboard_clear()
        self.root.clipboard_append(self.server.lan_ip)
        self.server.log(f"Copied IP {self.server.lan_ip} to clipboard.")

    def _switch_mode(self, key: str) -> None:
        ok, msg = self.server.switch_mode(key)
        self.mode_var.set(self._mode_code_to_key(self.server.backend.mode_code))
        if ok:
            self.driver_hint.config(text=f"Active: {msg}", fg=self.GREEN)
        else:
            self.driver_hint.config(text=f"Unavailable ({key}) — see log", fg=self.RED)

    def _test_rumble(self) -> None:
        if not self.server.connected_client:
            self.server.log("Connect your phone first to test rumble.")
            return
        self.server.log("Sending test vibration burst to phone...")
        self.server.send_rumble_to_phone(220, 180, force=True)
        self.root.after(260, lambda: self.server.send_rumble_to_phone(0, 0, force=True))

    def _draw_controller(self) -> None:
        c = self.canvas
        w = max(620, c.winfo_width())
        h = max(210, c.winfo_height())
        c.delete("all")

        st = self.server.latest_state
        b = st["buttons"]
        lx = st["stick_lx"] / 32767.0
        ly = st["stick_ly"] / 32767.0
        rx = st["stick_rx"] / 32767.0
        ry = st["stick_ry"] / 32767.0
        lt = st["trigger_l"] / 255.0
        rt = st["trigger_r"] / 255.0

        cx = w / 2

        # Triggers (LT / RT progress bars)
        self._draw_trigger_bar(c, cx - 260, 18, 120, 18, "LT", lt)
        self._draw_trigger_bar(c, cx + 140, 18, 120, 18, "RT", rt)

        # Bumpers (L1 / R1)
        self._draw_pill(c, cx - 260, 46, 120, 24, "LB / L1", bool(b & BTN_L1))
        self._draw_pill(c, cx + 140, 46, 120, 24, "RB / R1", bool(b & BTN_R1))

        # Center buttons (Select, Guide, Start)
        self._draw_pill(c, cx - 88, 52, 50, 22, "VIEW", bool(b & BTN_SELECT))
        self._draw_circle_btn(c, cx, 63, 15, "X", bool(b & BTN_GUIDE), self.GREEN)
        self._draw_pill(c, cx + 38, 52, 50, 22, "MENU", bool(b & BTN_START))

        # Left Analog Stick
        self._draw_stick(c, cx - 210, 138, 42, lx, ly, bool(b & BTN_L3), "LS")

        # D-Pad
        dx, dy = cx - 95, 148
        self._draw_pill(c, dx - 14, dy - 38, 28, 22, "▲", bool(b & BTN_DPAD_UP))
        self._draw_pill(c, dx - 14, dy + 16, 28, 22, "▼", bool(b & BTN_DPAD_DOWN))
        self._draw_pill(c, dx - 44, dy - 11, 28, 22, "◄", bool(b & BTN_DPAD_LEFT))
        self._draw_pill(c, dx + 16, dy - 11, 28, 22, "►", bool(b & BTN_DPAD_RIGHT))

        # Right Analog Stick
        self._draw_stick(c, cx + 85, 148, 42, rx, ry, bool(b & BTN_R3), "RS")

        # Face Buttons (A / B / X / Y)
        fx, fy = cx + 215, 138
        self._draw_circle_btn(c, fx, fy + 34, 17, "A", bool(b & BTN_A), "#22C55E")
        self._draw_circle_btn(c, fx + 34, fy, 17, "B", bool(b & BTN_B), "#EF4444")
        self._draw_circle_btn(c, fx - 34, fy, 17, "X", bool(b & BTN_X), "#3B82F6")
        self._draw_circle_btn(c, fx, fy - 34, 17, "Y", bool(b & BTN_Y), "#EAB308")

        # Bottom hint when Keyboard & Mouse mode active
        if self.server.backend.mode_code == MODE_KEYBOARD:
            c.create_text(
                cx,
                h - 10,
                text="Keyboard Mode: LS=WASD  •  RS=Mouse  •  A=Space  •  B=Ctrl  •  LT/RT=Right/Left Click",
                fill=self.MUTED,
                font=("Segoe UI", 8),
            )

    def _draw_trigger_bar(self, c, x, y, w, h, label, value):
        c.create_rectangle(x, y, x + w, y + h, fill="#0D1119", outline=self.BORDER, width=1)
        if value > 0.01:
            c.create_rectangle(x + 1, y + 1, x + 1 + (w - 2) * value, y + h - 1, fill=self.CYAN, outline="")
        c.create_text(
            x + w / 2, y + h / 2,
            text=f"{label} {int(value * 100)}%",
            fill=self.BG if value > 0.5 else self.TEXT,
            font=("Segoe UI", 8, "bold"),
        )

    def _draw_pill(self, c, x, y, w, h, label, active):
        fill = self.CYAN if active else "#1B2230"
        fg = self.BG if active else self.TEXT
        outline = self.CYAN if active else self.BORDER
        c.create_rectangle(x, y, x + w, y + h, fill=fill, outline=outline, width=1)
        c.create_text(x + w / 2, y + h / 2, text=label, fill=fg, font=("Segoe UI", 8, "bold"))

    def _draw_circle_btn(self, c, x, y, r, label, active, accent):
        fill = accent if active else "#1B2230"
        fg = self.BG if active else self.TEXT
        outline = accent if active else self.BORDER
        c.create_oval(x - r, y - r, x + r, y + r, fill=fill, outline=outline, width=2)
        c.create_text(x, y, text=label, fill=fg, font=("Segoe UI", 10, "bold"))

    def _draw_stick(self, c, cx, cy, r, x_val, y_val, clicked, label):
        c.create_oval(cx - r, cy - r, cx + r, cy + r, fill="#0D1119", outline=self.CYAN if clicked else self.BORDER, width=2)
        c.create_line(cx - r + 6, cy, cx + r - 6, cy, fill="#1E293B")
        c.create_line(cx, cy - r + 6, cx, cy + r - 6, fill="#1E293B")
        px = cx + x_val * (r - 12)
        py = cy - y_val * (r - 12)
        dot_color = self.GREEN if clicked else self.CYAN
        c.create_oval(px - 11, py - 11, px + 11, py + 11, fill=dot_color, outline="#FFFFFF", width=1)
        c.create_text(cx, cy + r + 14, text=label, fill=self.MUTED, font=("Segoe UI", 8, "bold"))

    def _schedule_refresh(self) -> None:
        # Flush queued logs
        while not self.log_queue.empty():
            line = self.log_queue.get_nowait()
            self.log_text.configure(state="normal")
            self.log_text.insert("end", line + "\n")
            self.log_text.see("end")
            self.log_text.configure(state="disabled")

        # Update status badge
        if self.server.connected_client:
            ip = self.server.connected_client[0]
            hz = self.server.packets_per_sec
            self.status_badge.config(
                text=f"● CONNECTED • {ip} • {hz} Hz",
                fg=self.GREEN,
                bg="#122B1A",
            )
        else:
            self.status_badge.config(
                text="● WAITING FOR PHONE",
                fg=self.ORANGE,
                bg="#262115",
            )

        self._draw_controller()
        self.root.after(33, self._schedule_refresh)

    def _on_close(self) -> None:
        self.server.stop()
        self.root.destroy()

    def run(self) -> None:
        self.root.mainloop()


# ---------------------------------------------------------------------------
# Entry Point
# ---------------------------------------------------------------------------
def run_cli(server: SpadReceiverServer) -> None:
    print("=" * 64)
    print(f"              S!pad PC Receiver v{RECEIVER_VERSION} (CLI Mode)")
    print("=" * 64)
    print(f"[*] PC Name   : {server.pc_name}")
    print(f"[*] Wi-Fi IP  : {server.lan_ip}")
    print(f"[*] UDP Port  : {server.port} (Discovery: {DISCOVERY_PORT})")
    print(f"[*] Driver    : {server.backend.label}")
    print("=" * 64)
    print("[*] Open S!pad on your phone -> PC Wi-Fi -> tap this PC!")
    print("[*] Press Ctrl+C to quit.\n")

    server.start()
    try:
        while True:
            time.sleep(0.5)
    except KeyboardInterrupt:
        print("\n[*] Shutting down S!pad PC Receiver...")
    finally:
        server.stop()


def main() -> None:
    parser = argparse.ArgumentParser(description="S!pad PC Receiver v2.0 — Wi-Fi Virtual Gamepad Server")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT, help=f"UDP input port (default: {DEFAULT_PORT})")
    parser.add_argument(
        "--mode",
        choices=["auto", "xbox360", "ds4", "keyboard", "uinput", "diagnostic"],
        default="auto",
        help="Controller output driver mode",
    )
    parser.add_argument("--nogui", action="store_true", help="Run in headless terminal mode without GUI")
    args = parser.parse_args()

    server = SpadReceiverServer(port=args.port, preferred_mode=args.mode)

    use_gui = (not args.nogui) and TKINTER_AVAILABLE
    if use_gui:
        try:
            gui = SpadReceiverGui(server)
            gui.run()
            return
        except Exception as exc:
            print(f"[!] Could not start GUI ({exc}), falling back to terminal mode.")

    run_cli(server)


if __name__ == "__main__":
    main()
