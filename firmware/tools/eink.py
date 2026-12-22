"""Talk to the e-ink board over USB (debug console of the firmware).

  python tools/eink.py serve                   keep the port open (opening it resets the board)
  python tools/eink.py log [seconds]          print the logs
  python tools/eink.py cmd "<line>" [seconds]  send a console command
  python tools/eink.py shot out.png [--flipped]  screenshot of the panel

Needs pyserial (bundled with Homebrew's esptool: `make firmware-shot` uses it).
The port is opened without toggling DTR/RTS, so the board does not reset.
"""

import base64
import json
import socket
import struct
import sys
import threading
import time
import zlib

import serial
import serial.tools.list_ports

W, H = 480, 800  # logical, portrait
PW, PH = 800, 480  # panel


def port():
    for p in serial.tools.list_ports.comports():
        if "usbmodem" in p.device or (p.vid == 0x303A):
            return p.device
    sys.exit("no board found (USB)")


def open_port():
    s = serial.Serial()
    s.port = port()
    s.baudrate = 115200
    s.timeout = 0.2
    s.dtr = False
    s.rts = False
    s.open()
    return s


def read_for(s, seconds, until=None):
    end = time.time() + seconds
    buf = b""
    while time.time() < end:
        chunk = s.read(4096)
        if chunk:
            buf += chunk
            if until and until in buf:
                break
    return buf


RELAY = ("127.0.0.1", 47661)


def serve():
    """Keeps the serial port open; local clients send lines and get the output."""
    s = open_port()
    lock = threading.Lock()
    log = bytearray()

    def reader():
        while True:
            chunk = s.read(4096)
            if chunk:
                with lock:
                    log.extend(chunk)
                sys.stdout.write(chunk.decode(errors="replace"))
                sys.stdout.flush()

    threading.Thread(target=reader, daemon=True).start()
    srv = socket.create_server(RELAY)
    while True:
        conn, _ = srv.accept()
        with conn:
            req = json.loads(conn.makefile().readline())
            with lock:
                start = len(log)
            if req.get("line"):
                s.write(req["line"].encode() + b"\n")
            end = time.time() + req.get("seconds", 2)
            until = req.get("until", "").encode()
            while time.time() < end:
                with lock:
                    out = bytes(log[start:])
                if until and until in out:
                    break
                time.sleep(0.05)
            with lock:
                out = bytes(log[start:])
            conn.sendall(out)


def relay(line, seconds, until=""):
    """Through a running `serve`, else directly (which resets the board)."""
    try:
        c = socket.create_connection(RELAY, timeout=2)
    except OSError:
        s = open_port()
        s.reset_input_buffer()
        if line:
            s.write(line.encode() + b"\n")
        return read_for(s, seconds, until.encode() if until else None)
    with c:
        c.settimeout(seconds + 5)
        c.sendall((json.dumps({"line": line, "seconds": seconds, "until": until}) + "\n").encode())
        buf = b""
        while True:
            chunk = c.recv(65536)
            if not chunk:
                return buf
            buf += chunk


def png(pixels, w, h, path):
    raw = b"".join(b"\x00" + bytes(pixels[y * w:(y + 1) * w]) for y in range(h))

    def chunk(t, d):
        c = struct.pack(">I", len(d)) + t + d
        return c + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)

    data = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 0, 0, 0, 0))
    data += chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(data)


def shot(path, flipped):
    buf = relay("shot", 20, "SHOT-END")
    start = buf.find(b"SHOT-BEGIN")
    end = buf.find(b"SHOT-END")
    if start < 0 or end < 0:
        sys.exit("no screenshot in the output:\n" + buf.decode(errors="replace")[-2000:])
    lines = buf[start:end].split(b"\n")[1:]
    frame = base64.b64decode(b"".join(l.strip() for l in lines))
    if len(frame) != PW * PH // 8:
        sys.exit(f"bad frame size {len(frame)}")
    px = bytearray(W * H)
    for y in range(H):
        for x in range(W):
            # Same mapping as core/canvas.cpp.
            pxl, pyl = (PW - 1 - y, x) if flipped else (y, PH - 1 - x)
            bit = frame[pyl * (PW // 8) + pxl // 8] & (0x80 >> (pxl % 8))
            px[y * W + x] = 255 if bit else 0
    png(px, W, H, path)
    print(path)


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    cmd = sys.argv[1]
    if cmd == "serve":
        serve()
    elif cmd == "log":
        sys.stdout.write(relay("", float(sys.argv[2]) if len(sys.argv) > 2 else 5).decode(errors="replace"))
    elif cmd == "cmd":
        out = relay(sys.argv[2], float(sys.argv[3]) if len(sys.argv) > 3 else 2)
        sys.stdout.write(out.decode(errors="replace"))
    elif cmd == "wav":
        buf = relay("wav", 60, "SHOT-END")
        start, end = buf.find(b"SHOT-BEGIN"), buf.find(b"SHOT-END")
        if start < 0 or end < 0:
            sys.exit("no recording")
        data = base64.b64decode(b"".join(l.strip() for l in buf[start:end].split(b"\n")[1:]))
        with open(sys.argv[2], "wb") as f:
            f.write(data)
        print(sys.argv[2], len(data), "bytes")
    elif cmd == "shot":
        shot(sys.argv[2], "--flipped" in sys.argv)
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
