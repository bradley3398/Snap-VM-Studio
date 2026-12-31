#!/usr/bin/env python3
"""
SnapVM Studio — Open-Source Linux Guest Hardware Bridge Daemon (com.snapvm.hwbridge.0)
License: GPL-2.0-only (zero external dependencies; Python 3 stdlib only).

Matches SnapHwBridgeClient.kt (`SHWB` 12-byte LE header) and
SnapGamepadXInputBridge.kt (20-byte LE `XINPUT_STATE` packet).
"""

import argparse
import json
import os
import shutil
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

DEFAULT_PORT_PATH = "/dev/virtio-ports/com.snapvm.hwbridge.0"
XINPUT_STRUCT = struct.Struct("<IHBBhhhhBBH")
XINPUT_PACKET_BYTES = XINPUT_STRUCT.size  # 20


def encode_frame(msg_type: int, payload: bytes = b"", flags: int = 0) -> bytes:
    if not (0 <= msg_type <= 0xFF):
        raise ValueError(f"Invalid hwbridge msgType: {msg_type}")
    if len(payload) > MAX_PAYLOAD_BYTES:
        raise ValueError(f"hwbridge payload too large: {len(payload)} > {MAX_PAYLOAD_BYTES}")
    header = HEADER_STRUCT.pack(MAGIC, PROTOCOL_VERSION, msg_type, flags & 0xFFFF, len(payload))
    return header + payload


def read_exact(stream: BinaryIO, count: int) -> bytes:
    chunks = bytearray()
    while len(chunks) < count:
        chunk = stream.read(count - len(chunks))
        if not chunk:
            raise EOFError(f"hwbridge EOF after {len(chunks)}/{count} bytes")
        chunks.extend(chunk)
    return bytes(chunks)


def decode_frame(stream: BinaryIO) -> Tuple[int, int, bytes]:
    header = read_exact(stream, HEADER_BYTES)
    magic, version, msg_type, flags, payload_len = HEADER_STRUCT.unpack(header)
    if magic != MAGIC:
        raise ValueError(f"Invalid hwbridge magic: {magic!r}")
    if version != PROTOCOL_VERSION:
        raise ValueError(f"Unsupported hwbridge protocol version={version}")
    if payload_len > MAX_PAYLOAD_BYTES:
        raise ValueError(f"Invalid hwbridge payload length={payload_len} (max={MAX_PAYLOAD_BYTES})")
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


def apply_guest_clipboard(text: str) -> Optional[str]:
    encoded = text.encode("utf-8")
    if len(encoded) > MAX_CLIPBOARD_BYTES:
        raise ValueError(f"Clipboard payload exceeds {MAX_CLIPBOARD_BYTES} bytes")
    if os.environ.get("WAYLAND_DISPLAY") and shutil.which("wl-copy"):
        subprocess.run(["wl-copy"], input=encoded, check=False)
        return "wl-copy"
    if os.environ.get("DISPLAY") and shutil.which("xclip"):
        subprocess.run(["xclip", "-selection", "clipboard"], input=encoded, check=False)
        return "xclip"
    if os.environ.get("DISPLAY") and shutil.which("xsel"):
        subprocess.run(["xsel", "--clipboard", "--input"], input=encoded, check=False)
        return "xsel"
    return None


def write_status_snapshot(path: str, state: Dict[str, Any]) -> None:
    tmp = f"{path}.tmp"
    with open(tmp, "w", encoding="utf-8") as fh:
        json.dump(state, fh, indent=2, sort_keys=True)
    os.replace(tmp, path)


def handle_frame(
    msg_type: int,
    payload: bytes,
    state: Dict[str, Any],
    out_stream: Optional[BinaryIO] = None,
    status_file: Optional[str] = None,
    verbose: bool = False,
) -> Dict[str, Any]:
    event: Dict[str, Any] = {"msgType": msg_type, "timestampMs": int(time.time() * 1000)}
    if msg_type == MSG_HOST_INFO:
        info = json.loads(payload.decode("utf-8"))
        state["hostInfo"] = info
        event["kind"] = "host_info"
        event["data"] = info
    elif msg_type == MSG_BATTERY:
        battery = json.loads(payload.decode("utf-8"))
        state["battery"] = battery
        event["kind"] = "battery"
        event["data"] = battery
    elif msg_type == MSG_CLIPBOARD_SET:
        text = payload.decode("utf-8", errors="replace")
        tool = apply_guest_clipboard(text)
        state["lastClipboardChars"] = len(text)
        state["clipboardTool"] = tool or "none"
        event["kind"] = "clipboard_set"
        event["text"] = text
        event["tool"] = tool
    elif msg_type == MSG_GAMEPAD_XINPUT:
        pad = decode_xinput_packet(payload)
        state.setdefault("gamepads", {})[str(pad["slot"])] = pad
        event["kind"] = "gamepad_xinput"
        event["data"] = pad
    elif msg_type == MSG_CLIPBOARD_GUEST:
        event["kind"] = "clipboard_guest"
        event["text"] = payload.decode("utf-8", errors="replace")
    elif msg_type == MSG_HEARTBEAT:
        event["kind"] = "heartbeat"
        if out_stream is not None:
            out_stream.write(encode_frame(MSG_HEARTBEAT, b""))
            out_stream.flush()
    else:
        event["kind"] = "unknown"
        event["length"] = len(payload)

    if status_file:
        write_status_snapshot(status_file, state)
    if verbose:
        print(json.dumps(event), flush=True)
    return event


def parse_stream_to_events(stream: BinaryIO) -> list:
    state: Dict[str, Any] = {}
    events = []
    while True:
        try:
            msg_type, _flags, payload = decode_frame(stream)
        except EOFError:
            break
        events.append(handle_frame(msg_type, payload, state))
    return events


def main() -> int:
    parser = argparse.ArgumentParser(description="SnapVM Studio Linux SnapHwBridge guest daemon")
    parser.add_argument("--port", default=DEFAULT_PORT_PATH, help="VirtIO serial port path")
    parser.add_argument("--status-file", default="/tmp/snapvm_hwbridge_status.json", help="Live JSON telemetry output")
    parser.add_argument("--send-clipboard", help="Send UTF-8 guest clipboard text to host and exit")
    parser.add_argument("--parse-file", help="Parse raw SHWB binary stream from file and print JSON events")
    parser.add_argument("--verbose", action="store_true", help="Print JSON events to stdout")
    args = parser.parse_args()

    if args.parse_file:
        with open(args.parse_file, "rb") as fh:
            print(json.dumps(parse_stream_to_events(fh), indent=2))
        return 0

    if args.send_clipboard is not None:
        raw = args.send_clipboard.encode("utf-8")
        if len(raw) > MAX_CLIPBOARD_BYTES:
            print(f"ERROR: clipboard text exceeds {MAX_CLIPBOARD_BYTES} bytes", file=sys.stderr)
            return 2
        with open(args.port, "wb", buffering=0) as out_fh:
            out_fh.write(encode_frame(MSG_CLIPBOARD_GUEST, raw))
        return 0

    state: Dict[str, Any] = {"port": args.port}
    print(f"[snapvm-hwbridge] listening on {args.port}", flush=True)
    while True:
        try:
            with open(args.port, "r+b", buffering=0) as port_fh:
                while True:
                    msg_type, _flags, payload = decode_frame(port_fh)
                    handle_frame(msg_type, payload, state, out_stream=port_fh, status_file=args.status_file, verbose=args.verbose)
        except FileNotFoundError:
            print(f"[snapvm-hwbridge] waiting for {args.port}...", file=sys.stderr, flush=True)
            time.sleep(2.0)
        except EOFError:
            time.sleep(0.5)
        except KeyboardInterrupt:
            return 0
        except Exception as exc:
            print(f"[snapvm-hwbridge] error: {exc}", file=sys.stderr, flush=True)
            time.sleep(1.0)


if __name__ == "__main__":
    raise SystemExit(main())
