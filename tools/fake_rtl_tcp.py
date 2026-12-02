"""Serves an I/Q file (unsigned 8-bit pairs) as an rtl_tcp server, looping, in real time.

Lets the app be tried without a key, e.g. in the emulator (server address 10.0.2.2):
    python tools/fake_rtl_tcp.py dab-demo.iq --only 220352000
With --only, the file plays only while the client is tuned to that frequency (here DAB
channel 11C); noise is sent elsewhere, as on a real band. Other commands are ignored.
"""
import argparse
import os
import socket
import struct
import threading
import time


def serve(conn, path, rate, only):
    conn.sendall(b"RTL0" + struct.pack(">II", 5, 29))  # R820T, 29 gains
    stop = threading.Event()
    state = {"freq": None}

    def commands():
        buf = b""
        try:
            while True:
                data = conn.recv(64)
                if not data:
                    break
                buf += data
                while len(buf) >= 5:
                    cmd, param = buf[0], struct.unpack(">I", buf[1:5])[0]
                    buf = buf[5:]
                    if cmd == 0x01:
                        state["freq"] = param
        except OSError:
            pass
        stop.set()

    threading.Thread(target=commands, daemon=True).start()
    chunk = 2 * rate // 50  # 20 ms
    start = time.monotonic()
    sent = 0
    with open(path, "rb") as f:
        while not stop.is_set():
            if only is None or state["freq"] == only:
                data = f.read(chunk)
                if len(data) < chunk:
                    f.seek(0)
                    data += f.read(chunk - len(data))
            else:
                data = bytes(127 + (b % 3) for b in os.urandom(chunk))
            try:
                conn.sendall(data)
            except OSError:
                break
            sent += len(data)
            ahead = sent / (2 * rate) - (time.monotonic() - start)
            if ahead > 0:
                time.sleep(ahead)
    conn.close()


def main():
    p = argparse.ArgumentParser()
    p.add_argument("file")
    p.add_argument("--port", type=int, default=1234)
    p.add_argument("--rate", type=int, default=2_048_000)
    p.add_argument("--only", type=int, help="frequency (Hz) at which the file plays")
    a = p.parse_args()
    srv = socket.socket()
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("0.0.0.0", a.port))
    srv.listen()
    print(f"rtl_tcp factice sur le port {a.port}, fichier {a.file}", flush=True)
    while True:
        conn, addr = srv.accept()
        print("client", addr, flush=True)
        threading.Thread(target=serve, args=(conn, a.file, a.rate, a.only), daemon=True).start()


if __name__ == "__main__":
    main()
