#!/usr/bin/env python3
"""Loopback-only TTS relay: Qwen text -> espeak-ng PCM -> NeuroCore auditory input."""
from __future__ import annotations

import io
import json
import socketserver
import struct
import subprocess
import wave

HOST = "127.0.0.1"
PORT = 38765
TARGET_RATE = 16000
MAX_REQUEST = 8192
MAX_SAMPLES = TARGET_RATE * 30


def read_exact(stream, count: int) -> bytes:
    chunks = bytearray()
    while len(chunks) < count:
        part = stream.recv(count - len(chunks))
        if not part:
            raise ConnectionError("client closed the connection")
        chunks.extend(part)
    return bytes(chunks)


def resample_mono_16bit(raw: bytes, source_rate: int, channels: int) -> bytes:
    if source_rate <= 0 or channels not in (1, 2) or len(raw) % (2 * channels):
        raise ValueError("unsupported TTS PCM format")
    values = struct.unpack("<" + "h" * (len(raw) // 2), raw)
    mono = values if channels == 1 else tuple(
        (values[i] + values[i + 1]) // 2 for i in range(0, len(values), 2)
    )
    if not mono:
        raise ValueError("TTS returned empty audio")
    out_count = min(MAX_SAMPLES, max(1, round(len(mono) * TARGET_RATE / source_rate)))
    if source_rate == TARGET_RATE:
        return struct.pack("<" + "h" * min(len(mono), MAX_SAMPLES), *mono[:MAX_SAMPLES])
    output = []
    scale = source_rate / TARGET_RATE
    for i in range(out_count):
        position = i * scale
        left = min(int(position), len(mono) - 1)
        right = min(left + 1, len(mono) - 1)
        fraction = position - left
        sample = round(mono[left] * (1.0 - fraction) + mono[right] * fraction)
        output.append(max(-32768, min(32767, sample)))
    return struct.pack("<" + "h" * len(output), *output)


def synthesize(text: str, voice: str = "ru") -> bytes:
    safe_text = text.strip()
    if not safe_text or len(safe_text) > 1600:
        raise ValueError("lesson text is empty or too long")
    result = subprocess.run(
        ["espeak-ng", "--stdout", "-v", voice, "-s", "145", safe_text],
        check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=60,
    )
    with wave.open(io.BytesIO(result.stdout), "rb") as wav:
        if wav.getsampwidth() != 2:
            raise ValueError("espeak-ng did not return 16-bit PCM")
        pcm = wav.readframes(wav.getnframes())
        return resample_mono_16bit(pcm, wav.getframerate(), wav.getnchannels())


class Handler(socketserver.BaseRequestHandler):
    def handle(self) -> None:
        request_size = struct.unpack(">I", read_exact(self.request, 4))[0]
        if request_size <= 0 or request_size > MAX_REQUEST:
            raise ValueError("invalid request size")
        request = json.loads(read_exact(self.request, request_size).decode("utf-8"))
        pcm = synthesize(str(request.get("text", "")), str(request.get("voice", "ru")))
        sample_count = len(pcm) // 2
        self.request.sendall(struct.pack(">II", TARGET_RATE, sample_count))
        self.request.sendall(pcm)


class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True


if __name__ == "__main__":
    with Server((HOST, PORT), Handler) as server:
        print(f"NeuroCore Python TTS relay listening on {HOST}:{PORT}")
        server.serve_forever()
