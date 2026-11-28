"""Hermes simulado para probar el cliente contra el Gateway real (solo biblioteca estándar).

Imita lo que el Gateway consume de Hermes (`POST /api/sessions` y SSE de `chat/stream`).
El comportamiento depende del texto del mensaje:
  - empieza por «lento»: 8 deltas con 0,5 s entre ellos (permite cortar la conexión a mitad);
  - empieza por «error»: HTTP 500;
  - cualquier otro: 3 deltas rápidos.
`GET /_calls` devuelve cuántas sesiones y turnos se han pedido (para comprobar que no se duplican).
"""

import itertools
import json
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LENTO = "uno dos tres cuatro cinco seis siete ocho".split(" ")
RAPIDO = ["Hola, ", "soy el ", "agente."]

lock = threading.Lock()
sessions = itertools.count(1)
messages = itertools.count(1)
stats = {"sessions": 0, "chats": 0, "chat_texts": []}


def sse(name, data):
    return f"event: {name}\ndata: {json.dumps(data)}\n\n".encode()


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):  # silencioso
        pass

    def _json(self, status, body):
        raw = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        if self.path == "/_calls":
            with lock:
                self._json(200, dict(stats))
        else:
            self._json(404, {})

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        body = json.loads(self.rfile.read(length) or b"{}")
        if self.path == "/api/sessions":
            with lock:
                stats["sessions"] += 1
                n = next(sessions)
            return self._json(201, {"object": "hermes.session", "session": {"id": f"api_{n}_fake"}})
        if self.path.endswith("/chat/stream"):
            text = body.get("message", "")
            with lock:
                stats["chats"] += 1
                stats["chat_texts"].append(text)
                mid = f"m_{next(messages)}"
            if text.startswith("error"):
                return self._json(500, {"error": "simulado"})
            chunks, pause = (LENTO, 0.5) if text.startswith("lento") else (RAPIDO, 0.05)
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.send_header("Connection", "close")
            self.end_headers()
            try:
                acc = ""
                for i, chunk in enumerate(chunks):
                    piece = chunk + (" " if text.startswith("lento") and i < len(chunks) - 1 else "")
                    acc += piece
                    self.wfile.write(sse("assistant.delta", {"message_id": mid, "delta": piece}))
                    self.wfile.flush()
                    time.sleep(pause)
                self.wfile.write(sse("assistant.completed", {"message_id": mid, "content": acc}))
                self.wfile.write(sse("run.completed", {}))
                self.wfile.write(sse("done", {}))
                self.wfile.flush()
            except (BrokenPipeError, ConnectionResetError):
                pass
            self.close_connection = True
            return
        self._json(404, {})


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 18642
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()
