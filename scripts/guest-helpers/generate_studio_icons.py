#!/usr/bin/env python3
"""
Pure-stdlib generator for SnapVM Guest Studio icon & branding assets.
Reads app/src/main/res/drawable/img_app_icon_fg.png (PNG) with ZERO third-party
dependencies (only Python 3 stdlib: struct, zlib, os, sys) and writes:
  - scripts/guest-helpers/snapvm_guest_studio/snapvm_app.ico (multi-size 256/48/32/16 PNG-in-ICO + BMP)
  - scripts/guest-helpers/snapvm_guest_studio/snapvm_oem_logo.bmp (120x120 24-bit BMP for Windows OEMInformation)
  - scripts/guest-helpers/snapvm_guest_studio/snapvm_logo_rgba.h (64x64 premultiplied BGRA header for Win32 AlphaBlend)
  - scripts/guest-helpers/snapvm_guest_studio/autorun.inf
  - app/src/main/assets/qemu/display/autorun.inf
"""
import os
import struct
import sys
import zlib


def decode_png_rgba(path: str):
    data = open(path, "rb").read()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError(f"Not a PNG file: {path}")
    pos = 8
    w = h = bit_depth = color_type = 0
    idat = bytearray()
    palette = None
    trns = None
    while pos + 8 <= len(data):
        length, ctype = struct.unpack(">I4s", data[pos:pos + 8])
        chunk = data[pos + 8:pos + 8 + length]
        pos += 12 + length
        if ctype == b"IHDR":
            w, h, bit_depth, color_type, comp, filt, interlace = struct.unpack(">IIBBBBB", chunk)
            if interlace != 0 or bit_depth != 8:
                raise ValueError(f"Unsupported PNG format: depth={bit_depth} interlace={interlace}")
        elif ctype == b"PLTE":
            palette = chunk
        elif ctype == b"tRNS":
            trns = chunk
        elif ctype == b"IDAT":
            idat.extend(chunk)
        elif ctype == b"IEND":
            break

    raw = zlib.decompress(bytes(idat))
    bpp = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}[color_type]
    stride = w * bpp
    recon = bytearray(h * stride)
    src = 0

    def paeth(a, b, c):
        p = a + b - c
        pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
        if pa <= pb and pa <= pc:
            return a
        return b if pb <= pc else c

    for y in range(h):
        ftype = raw[src]
        src += 1
        row_off = y * stride
        prev_off = (y - 1) * stride
        for x in range(stride):
            v = raw[src + x]
            a = recon[row_off + x - bpp] if x >= bpp else 0
            b = recon[prev_off + x] if y > 0 else 0
            c = recon[prev_off + x - bpp] if (y > 0 and x >= bpp) else 0
            if ftype == 0:
                recon[row_off + x] = v
            elif ftype == 1:
                recon[row_off + x] = (v + a) & 0xFF
            elif ftype == 2:
                recon[row_off + x] = (v + b) & 0xFF
            elif ftype == 3:
                recon[row_off + x] = (v + ((a + b) >> 1)) & 0xFF
            elif ftype == 4:
                recon[row_off + x] = (v + paeth(a, b, c)) & 0xFF
            else:
                raise ValueError(f"Unknown PNG filter {ftype}")
        src += stride

    rgba = bytearray(w * h * 4)
    if color_type == 6:
        rgba[:] = recon
    elif color_type == 2:
        for i in range(w * h):
            rgba[i * 4:i * 4 + 3] = recon[i * 3:i * 3 + 3]
            rgba[i * 4 + 3] = 255
    elif color_type == 3 and palette is not None:
        for i in range(w * h):
            idx = recon[i]
            rgba[i * 4:i * 4 + 3] = palette[idx * 3:idx * 3 + 3]
            rgba[i * 4 + 3] = trns[idx] if (trns and idx < len(trns)) else 255
    elif color_type == 0:
        for i in range(w * h):
            g = recon[i]
            rgba[i * 4:i * 4 + 4] = bytes((g, g, g, 255))
    elif color_type == 4:
        for i in range(w * h):
            g, a = recon[i * 2], recon[i * 2 + 1]
            rgba[i * 4:i * 4 + 4] = bytes((g, g, g, a))
    return w, h, bytes(rgba)


def resize_rgba_bilinear(src_w: int, src_h: int, rgba: bytes, dst_w: int, dst_h: int) -> bytes:
    out = bytearray(dst_w * dst_h * 4)
    for dy in range(dst_h):
        sy = (dy + 0.5) * src_h / dst_h - 0.5
        y0 = max(0, min(src_h - 1, int(sy)))
        y1 = min(src_h - 1, y0 + 1)
        fy = max(0.0, sy - y0)
        for dx in range(dst_w):
            sx = (dx + 0.5) * src_w / dst_w - 0.5
            x0 = max(0, min(src_w - 1, int(sx)))
            x1 = min(src_w - 1, x0 + 1)
            fx = max(0.0, sx - x0)
            i00 = (y0 * src_w + x0) * 4
            i10 = (y0 * src_w + x1) * 4
            i01 = (y1 * src_w + x0) * 4
            i11 = (y1 * src_w + x1) * 4
            o = (dy * dst_w + dx) * 4
            for c in range(4):
                top = rgba[i00 + c] * (1.0 - fx) + rgba[i10 + c] * fx
                bot = rgba[i01 + c] * (1.0 - fx) + rgba[i11 + c] * fx
                out[o + c] = max(0, min(255, int(top * (1.0 - fy) + bot * fy + 0.5)))
    return bytes(out)


def encode_png_rgba(w: int, h: int, rgba: bytes) -> bytes:
    def chunk(ctype: bytes, payload: bytes) -> bytes:
        crc = zlib.crc32(ctype + payload) & 0xFFFFFFFF
        return struct.pack(">I", len(payload)) + ctype + payload + struct.pack(">I", crc)

    raw = bytearray()
    stride = w * 4
    for y in range(h):
        raw.append(0)
        raw.extend(rgba[y * stride:(y + 1) * stride])
    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)
    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", ihdr)
        + chunk(b"IDAT", zlib.compress(bytes(raw), 9))
        + chunk(b"IEND", b"")
    )


def encode_ico_dib_32(w: int, h: int, rgba: bytes) -> bytes:
    """XP-compatible 32-bit BGRA DIB entry (XOR mask + 1bpp AND mask) for ICO."""
    bih = struct.pack("<IiiHHIIiiII", 40, w, h * 2, 1, 32, 0, w * h * 4, 0, 0, 0, 0)
    xor_buf = bytearray()
    for y in range(h - 1, -1, -1):
        for x in range(w):
            i = (y * w + x) * 4
            r, g, b, a = rgba[i], rgba[i + 1], rgba[i + 2], rgba[i + 3]
            xor_buf.extend((b, g, r, a))
    and_stride = ((w + 31) // 32) * 4
    and_buf = bytearray(and_stride * h)
    for y in range(h - 1, -1, -1):
        row = (h - 1 - y) * and_stride
        for x in range(w):
            a = rgba[(y * w + x) * 4 + 3]
            if a < 128:
                and_buf[row + (x >> 3)] |= (0x80 >> (x & 7))
    return bih + bytes(xor_buf) + bytes(and_buf)


def write_ico(path: str, src_w: int, src_h: int, rgba: bytes):
    sizes = [16, 32, 48, 256]
    images = []
    for sz in sizes:
        scaled = resize_rgba_bilinear(src_w, src_h, rgba, sz, sz)
        if sz == 256:
            blob = encode_png_rgba(sz, sz, scaled)
        else:
            blob = encode_ico_dib_32(sz, sz, scaled)
        images.append((sz, blob))

    header = struct.pack("<HHH", 0, 1, len(images))
    dir_entries = bytearray()
    offset = 6 + 16 * len(images)
    for sz, blob in images:
        dim = 0 if sz >= 256 else sz
        dir_entries.extend(struct.pack("<BBBBHHII", dim, dim, 0, 0, 1, 32, len(blob), offset))
        offset += len(blob)
    with open(path, "wb") as f:
        f.write(header)
        f.write(dir_entries)
        for _, blob in images:
            f.write(blob)


def write_oem_bmp(path: str, src_w: int, src_h: int, rgba: bytes, size: int = 120):
    """120x120 24-bit BMP on dark obsidian canvas for Windows System Properties OEMInformation."""
    scaled = resize_rgba_bilinear(src_w, src_h, rgba, size, size)
    row_stride = ((size * 3 + 3) // 4) * 4
    pixel_data = bytearray(row_stride * size)
    bg_r, bg_g, bg_b = 15, 23, 42
    for y in range(size):
        dst_row = (size - 1 - y) * row_stride
        for x in range(size):
            i = (y * size + x) * 4
            r, g, b, a = scaled[i], scaled[i + 1], scaled[i + 2], scaled[i + 3]
            rr = (r * a + bg_r * (255 - a)) // 255
            gg = (g * a + bg_g * (255 - a)) // 255
            bb = (b * a + bg_b * (255 - a)) // 255
            pixel_data[dst_row + x * 3:dst_row + x * 3 + 3] = bytes((bb, gg, rr))
    file_size = 54 + len(pixel_data)
    bfh = struct.pack("<2sIHHI", b"BM", file_size, 0, 0, 54)
    bih = struct.pack("<IiiHHIIiiII", 40, size, size, 1, 24, 0, len(pixel_data), 2835, 2835, 0, 0)
    with open(path, "wb") as f:
        f.write(bfh)
        f.write(bih)
        f.write(pixel_data)


def write_rgba_header(path: str, src_w: int, src_h: int, rgba: bytes, size: int = 64):
    """64x64 BGRA (premultiplied) header for crisp GDI AlphaBlend logo rendering."""
    scaled = resize_rgba_bilinear(src_w, src_h, rgba, size, size)
    vals = []
    for i in range(0, len(scaled), 4):
        r, g, b, a = scaled[i], scaled[i + 1], scaled[i + 2], scaled[i + 3]
        pr = (r * a) // 255
        pg = (g * a) // 255
        pb = (b * a) // 255
        px = (a << 24) | (pr << 16) | (pg << 8) | pb
        vals.append(f"0x{px:08X}u")

    lines = [
        "/* Auto-generated from app/src/main/res/drawable/img_app_icon_fg.png */",
        "#ifndef SNAPVM_LOGO_RGBA_H",
        "#define SNAPVM_LOGO_RGBA_H",
        "#include <stdint.h>",
        f"#define SNAPVM_LOGO_W {size}",
        f"#define SNAPVM_LOGO_H {size}",
        f"static const uint32_t g_snapvmLogoPbgra[{size * size}] = {{",
    ]
    for i in range(0, len(vals), 8):
        lines.append("    " + ", ".join(vals[i:i + 8]) + ",")
    lines.append("};")
    lines.append("#endif /* SNAPVM_LOGO_RGBA_H */")
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")


def main():
    repo = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
    src_png = os.path.join(repo, "app", "src", "main", "res", "drawable", "img_app_icon_fg.png")
    out_dir = os.path.join(repo, "scripts", "guest-helpers", "snapvm_guest_studio")
    assets_dir = os.path.join(repo, "app", "src", "main", "assets", "qemu", "display")
    os.makedirs(out_dir, exist_ok=True)
    os.makedirs(assets_dir, exist_ok=True)

    w, h, rgba = decode_png_rgba(src_png)
    ico_path = os.path.join(out_dir, "snapvm_app.ico")
    bmp_path = os.path.join(out_dir, "snapvm_oem_logo.bmp")
    hdr_path = os.path.join(out_dir, "snapvm_logo_rgba.h")
    write_ico(ico_path, w, h, rgba)
    write_oem_bmp(bmp_path, w, h, rgba, 120)
    write_rgba_header(hdr_path, w, h, rgba, 64)

    autorun = (
        "[AutoRun]\r\n"
        "icon=SnapVMStudio.exe,0\r\n"
        "label=SnapVM Guest Studio (Rural ERides)\r\n"
        "open=SnapVMStudio.exe\r\n"
        "action=Launch SnapVM Guest Studio - Bradley Callison\r\n"
    )
    for target in (os.path.join(out_dir, "autorun.inf"), os.path.join(assets_dir, "autorun.inf")):
        with open(target, "wb") as f:
            f.write(autorun.encode("ascii"))

    print(
        f"Generated SnapVM Guest Studio assets from {w}x{h} icon: "
        f"ico={os.path.getsize(ico_path)}B, bmp={os.path.getsize(bmp_path)}B, hdr={os.path.getsize(hdr_path)}B"
    )


if __name__ == "__main__":
    main()
