#!/usr/bin/env python3
"""Recibe el protocolo UDP del ESP32 en :5005 y lo retransmite por SSE local."""
from __future__ import annotations

import json
import math
import socket
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

HERE = Path(__file__).resolve().parent
UDP_HOST, UDP_PORT = "0.0.0.0", 5005
HTTP_HOST, HTTP_PORT = "127.0.0.1", 8080
LOCK = threading.Lock()
STATE = {
    "received": False, "packets": 0, "seq": None, "source": "",
    "last_rx": 0.0, "v": 0.0, "w": 0.0, "wL": 0.0, "wR": 0.0,
}


def finite_number(message: dict, key: str) -> float:
    value = message.get(key)
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
        raise ValueError(f"campo {key} inválido")
    return float(value)


def receive_udp() -> None:
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.bind((UDP_HOST, UDP_PORT))
    print(f"UDP escuchando en 0.0.0.0:{UDP_PORT}", flush=True)
    while True:
        data, address = sock.recvfrom(2048)
        try:
            message = json.loads(data.decode("utf-8"))
            if not isinstance(message, dict):
                raise ValueError("se esperaba un objeto JSON")
            seq = message.get("seq")
            if isinstance(seq, bool) or not isinstance(seq, int) or not 0 <= seq <= 0xFFFFFFFF:
                raise ValueError("campo seq inválido")
            values = {key: finite_number(message, key) for key in ("v", "w", "wL", "wR")}
        except (UnicodeDecodeError, json.JSONDecodeError, ValueError) as error:
            print(f"Paquete inválido de {address[0]}: {error}", flush=True)
            continue
        with LOCK:
            STATE.update(received=True, packets=STATE["packets"] + 1, seq=seq,
                         source=address[0], last_rx=time.monotonic(), **values)


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *_args) -> None:
        pass

    def do_GET(self) -> None:
        if self.path == "/events":
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream; charset=utf-8")
            self.send_header("Cache-Control", "no-cache, no-transform")
            self.send_header("Connection", "keep-alive")
            self.end_headers()
            try:
                while True:
                    with LOCK:
                        snapshot = dict(STATE)
                    snapshot["age"] = (time.monotonic() - snapshot["last_rx"]
                                       if snapshot["last_rx"] else None)
                    body = f"data: {json.dumps(snapshot, separators=(',', ':'))}\n\n"
                    self.wfile.write(body.encode("utf-8"))
                    self.wfile.flush()
                    time.sleep(0.1)
            except (BrokenPipeError, ConnectionResetError, OSError):
                return
        elif self.path in ("/", "/index.html"):
            page = (HERE / "index.html").read_bytes()
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(page)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(page)
        else:
            self.send_error(404)


def main() -> None:
    threading.Thread(target=receive_udp, daemon=True).start()
    server = ThreadingHTTPServer((HTTP_HOST, HTTP_PORT), Handler)
    print(f"Panel listo: http://{HTTP_HOST}:{HTTP_PORT}", flush=True)
    print("Deja esta ventana abierta durante la prueba. Ctrl+C para salir.", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nCerrando puente.", flush=True)
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
