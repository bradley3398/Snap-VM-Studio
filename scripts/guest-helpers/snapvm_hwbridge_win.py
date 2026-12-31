#!/usr/bin/env python3
"""
SnapVM Studio — Open-Source Windows Guest Hardware Bridge Helper (com.snapvm.hwbridge.0)
License: GPL-2.0-only (zero external dependencies; Python 3 stdlib only).

Reads `\\\\.\\Global\\com.snapvm.hwbridge.0` exposed by VirtIO `vioserial` (installable
via SnapDrivers.iso) using the exact `SHWB` 12-byte LE header and 20-byte LE
`XINPUT_STATE` packet defined by SnapHwBridgeClient.kt & SnapGamepadXInputBridge.kt.
"""

import argparse
import ctypes
import json
import os
import struct
import subprocess
import sys
import time
from typing import Any, BinaryIO, Dict, Optional, Tuple

MAGIC = b"SHWB"
HEADER_STRUCT = struct.Struct("<4sBBHI")
HEADER_BYTES = HEADER_STRUCT.size  # 12
PROTOCOL_VERSION = 1
MAX_PAYLOAD_BYTES = 32 * 1024
MAX_CLIPBOARD_BYTES = 16 * 1024

MSG_HOST_INFO = 0x01
MSG_BATTERY = 0x02
MSG_CLIPBOARD_SET = 0x03
MSG_GAMEPAD_XINPUT = 0x04
MSG_CLIPBOARD_GUEST = 0x05
MSG_HEARTBEAT = 0x7F

DEFAULT_WIN_PORT = r"\\.\Global\com.snapvm.hwbridge.0"
XINPUT_STRUCT = struct.Struct("<IHBBhhhhBBH")
XINPUT_PACKET_BYTES = XINPUT_STRUCT.size  # 20


def encode_frame(msg_type: int, payload: bytes = b"", flags: int = 0) -> bytes:
    if not (0 <= msg_type <= 0xFF):
        raise ValueError(f"Invalid hwbridge msgType: {msg_type}")
    if len(payload) > MAX_PAYLOAD_BYTES:
        raise ValueError(f"hwbridge payload too large: {len(payload)} > {MAX_PAYLOAD_BYTES}")
    return HEADER_STRUCT.pack(MAGIC, PROTOCOL_VERSION, msg_type, flags & 0xFFFF, len(payload)) + payload


def read_exact(stream: BinaryIO, count: int) -> bytes:
    buf = bytearray()
    while len(buf) < count:
        chunk = stream.read(count - len(buf))
        if not chunk:
            raise EOFError(f"hwbridge EOF after {len(buf)}/{count} bytes")
        buf.extend(chunk)
    return bytes(buf)


def decode_frame(stream: BinaryIO) -> Tuple[int, int, bytes]:
    raw_hdr = read_exact(stream, HEADER_BYTES)
    magic, version, msg_type, flags, payload_len = HEADER_STRUCT.unpack(raw_hdr)
    if magic != MAGIC:
        raise ValueError(f"Invalid hwbridge magic: {magic!r}")
    if version != PROTOCOL_VERSION:
        raise ValueError(f"Unsupported hwbridge version={version}")
    if payload_len > MAX_PAYLOAD_BYTES:
        raise ValueError(f"Invalid hwbridge payload length={payload_len}")
    payload = read_exact(stream, payload_len) if payload_len > 0 else b""
    return msg_type, flags, payload


def decode_xinput_packet(payload: bytes) -> Dict[str, int]:
    if len(payload) != XINPUT_PACKET_BYTES:
        raise ValueError(f"Expected {XINPUT_PACKET_BYTES}-byte XInput packet, got {len(payload)}")
    pkt_num, buttons, lt, rt, lx, ly, rx, ry, slot, connected, reserved = XINPUT_STRUCT.unpack(payload)
    return {
        "dwPacketNumber": pkt_num,
        "wButtons": buttons,
        "bLeftTrigger": lt,
        "bRightTrigger": rt,
        "sThumbLX": lx,
        "sThumbLY": ly,
        "sThumbRX": rx,
        "sThumbRY": ry,
        "slot": slot,
        "connected": connected,
        "reserved": reserved,
    }


def set_windows_clipboard(text: str) -> bool:
    if os.name != "nt":
        return False
    encoded = text.encode("utf-8")
    if len(encoded) > MAX_CLIPBOARD_BYTES:
        raise ValueError(f"Clipboard exceeds {MAX_CLIPBOARD_BYTES} bytes")
    # Use Win32 clip.exe (UTF-16LE supported cleanly via Set-Clipboard when PowerShell exists).
    try:
        subprocess.run(
            ["powershell", "-NoProfile", "-Command", "Set-Clipboard -Value ([Console]::In.ReadToEnd())"],
            input=text.encode("utf-8"),
            check=True,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        return True
    except Exception:
        return False


def parse_stream_to_events(stream: BinaryIO) -> list:
    events = []
    while True:
        try:
            msg_type, _flags, payload = decode_frame(stream)
        except EOFError:
            break
        ev: Dict[str, Any] = {"msgType": msg_type}
        if msg_type == MSG_HOST_INFO:
            ev["kind"] = "host_info"
            ev["data"] = json.loads(payload.decode("utf-8"))
        elif msg_type == MSG_BATTERY:
            ev["kind"] = "battery"
            ev["data"] = json.loads(payload.decode("utf-8"))
        elif msg_type == MSG_CLIPBOARD_SET:
            ev["kind"] = "clipboard_set"
            ev["text"] = payload.decode("utf-8", errors="replace")
        elif msg_type == MSG_GAMEPAD_XINPUT:
            ev["kind"] = "gamepad_xinput"
            ev["data"] = decode_xinput_packet(payload)
        elif msg_type == MSG_CLIPBOARD_GUEST:
            ev["kind"] = "clipboard_guest"
            ev["text"] = payload.decode("utf-8", errors="replace")
        elif msg_type == MSG_HEARTBEAT:
            ev["kind"] = "heartbeat"
        else:
            ev["kind"] = "unknown"
            ev["length"] = len(payload)
        events.append(ev)
    return events


def main() -> int:
    parser = argparse.ArgumentParser(description="SnapVM Studio Windows SnapHwBridge helper")
    parser.add_argument("--port", default=DEFAULT_WIN_PORT, help="VirtIO serial device path")
    parser.add_argument("--parse-file", help="Parse raw SHWB binary stream from file and print JSON events")
    parser.add_argument("--status-file", default=os.path.join(os.environ.get("TEMP", "."), "snapvm_hwbridge_status.json"))
    parser.add_argument("--send-clipboard", help="Send guest UTF-8 clipboard text back to Android host")
    parser.add_argument("--verbose", action="store_true")
    args = parser.parse_args()

    if args.parse_file:
        with open(args.parse_file, "rb") as fh:
            print(json.dumps(parse_stream_to_events(fh), indent=2))
        return 0

    if args.send_clipboard is not None:
        raw = args.send_clipboard.encode("utf-8")
        if len(raw) > MAX_CLIPBOARD_BYTES:
            print(f"ERROR: clipboard exceeds {MAX_CLIPBOARD_BYTES} bytes", file=sys.stderr)
            return 2
        with open(args.port, "wb", buffering=0) as out_fh:
            out_fh.write(encode_frame(MSG_CLIPBOARD_GUEST, raw))
        return 0

    state: Dict[str, Any] = {"port": args.port}
    print(f"[snapvm-hwbridge-win] listening on {args.port}", flush=True)
    while True:
        try:
            with open(args.port, "r+b", buffering=0) as port_fh:
                while True:
                    msg_type, _flags, payload = decode_frame(port_fh)
                    if msg_type == MSG_HOST_INFO:
                        state["hostInfo"] = json.loads(payload.decode("utf-8"))
                    elif msg_type == MSG_BATTERY:
                        state["battery"] = json.loads(payload.decode("utf-8"))
                    elif msg_type == MSG_CLIPBOARD_SET:
                        text = payload.decode("utf-8", errors="replace")
                        state["clipboardApplied"] = set_windows_clipboard(text)
                        state["lastClipboardChars"] = len(text)
                    elif msg_type == MSG_GAMEPAD_XINPUT:
                        pad = decode_xinput_packet(payload)
                        state.setdefault("gamepads", {})[str(pad["slot"])] = pad
                    elif msg_type == MSG_HEARTBEAT:
                        port_fh.write(encode_frame(MSG_HEARTBEAT, b""))
                        port_fh.flush()

                    with open(args.status_file, "w", encoding="utf-8") as sf:
                        json.dump(state, sf, indent=2, sort_keys=True)
                    if args.verbose:
                        print(json.dumps({"msgType": msg_type, "len": len(payload)}), flush=True)
        except KeyboardInterrupt:
            return 0
        except Exception as exc:
            print(f"[snapvm-hwbridge-win] waiting/error: {exc}", file=sys.stderr, flush=True)
            time.sleep(1.5)


if __name__ == "__main__":
    raise SystemExit(main())
