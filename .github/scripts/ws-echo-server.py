#!/usr/bin/env python3
"""A tiny WebSocket echo server for the iOS tests (standard library only, RFC 6455).

Listens on 127.0.0.1:<port> (default 8765). Each connection gets "hello" first; then:
  "close-me"  -> close frame 4000 "bye"
  "burst:N"   -> "m1" ... "mN"
  other text  -> "echo:<text>"
  binary      -> the same bytes
  close       -> a close frame with the same code
Pings get pongs. Run it in the background: python3 ws-echo-server.py [port] &
"""
import base64
import hashlib
import socketserver
import struct
import sys

GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"


def read_exact(rfile, n):
    data = b""
    while len(data) < n:
        chunk = rfile.read(n - len(data))
        if not chunk:
            raise ConnectionError("closed")
        data += chunk
    return data


def frame(opcode, payload=b""):
    head = bytes([0x80 | opcode])
    n = len(payload)
    if n < 126:
        head += bytes([n])
    elif n < 65536:
        head += bytes([126]) + struct.pack(">H", n)
    else:
        head += bytes([127]) + struct.pack(">Q", n)
    return head + payload


class Handler(socketserver.StreamRequestHandler):
    def handle(self):
        # The HTTP upgrade request.
        headers = {}
        line = self.rfile.readline().decode("latin-1")
        if not line.startswith("GET"):
            return
        while True:
            line = self.rfile.readline().decode("latin-1").strip()
            if not line:
                break
            name, _, value = line.partition(":")
            headers[name.strip().lower()] = value.strip()
        key = headers.get("sec-websocket-key")
        if not key:
            self.wfile.write(b"HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n")
            return
        accept = base64.b64encode(hashlib.sha1((key + GUID).encode()).digest()).decode()
        self.wfile.write(
            ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
             "Sec-WebSocket-Accept: %s\r\n\r\n" % accept).encode()
        )
        self.send(1, b"hello")
        try:
            while True:
                b1, b2 = read_exact(self.rfile, 2)
                opcode = b1 & 0x0F
                n = b2 & 0x7F
                if n == 126:
                    n = struct.unpack(">H", read_exact(self.rfile, 2))[0]
                elif n == 127:
                    n = struct.unpack(">Q", read_exact(self.rfile, 8))[0]
                mask = read_exact(self.rfile, 4) if b2 & 0x80 else b"\0\0\0\0"
                data = bytes(c ^ mask[i % 4] for i, c in enumerate(read_exact(self.rfile, n)))
                if opcode == 1:
                    text = data.decode("utf-8", "replace")
                    if text == "close-me":
                        self.send(8, struct.pack(">H", 4000) + b"bye")
                        return
                    if text.startswith("burst:"):
                        for i in range(int(text[6:])):
                            self.send(1, ("m%d" % (i + 1)).encode())
                    else:
                        self.send(1, ("echo:" + text).encode())
                elif opcode == 2:
                    self.send(2, data)
                elif opcode == 8:
                    self.send(8, data[:2] if len(data) >= 2 else b"")
                    return
                elif opcode == 9:
                    self.send(10, data)
        except (ConnectionError, OSError):
            return

    def send(self, opcode, payload):
        self.wfile.write(frame(opcode, payload))
        self.wfile.flush()


class Server(socketserver.ThreadingMixIn, socketserver.TCPServer):
    allow_reuse_address = True
    daemon_threads = True


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8765
    with Server(("127.0.0.1", port), Handler) as server:
        print("WebSocket echo server on ws://127.0.0.1:%d" % port, flush=True)
        server.serve_forever()
