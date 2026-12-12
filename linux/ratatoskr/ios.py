"""iPad on the USB cable: talks to usbmuxd and opens a TCP stream to the app on the device.

usbmuxd protocol (version 1, plist messages): every message is a 16-byte header
(length, version=1, type=8, tag; little-endian uint32) followed by an XML plist.
After a successful "Connect", the same socket becomes a raw byte stream to the
device port.
"""
import os
import plistlib
import shutil
import socket
import struct
import subprocess
import threading
import time

from . import protocol

SOCKET_PATHS = ("/run/usbmuxd", "/var/run/usbmuxd")
DEVICE_PORT = protocol.CABLE_PORT  # the iPad app listens on 127.0.0.1:47824
RESULT_OK = 0


class UsbmuxError(Exception):
    pass


def _socket_path():
    for path in SOCKET_PATHS:
        if os.path.exists(path):
            return path
    return None


def available():
    return _socket_path() is not None


class _Mux:
    def __init__(self, timeout=3.0):
        path = _socket_path()
        if not path:
            raise UsbmuxError("usbmuxd is not running")
        self.sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        self.sock.settimeout(timeout)
        self.sock.connect(path)
        self.tag = 0

    def send(self, message):
        self.tag += 1
        body = plistlib.dumps(dict(message, ClientVersionString="ratatoskr", ProgName="ratatoskr"))
        self.sock.sendall(struct.pack("<IIII", 16 + len(body), 1, 8, self.tag) + body)

    def _read_exact(self, n):
        out = b""
        while len(out) < n:
            chunk = self.sock.recv(n - len(out))
            if not chunk:
                raise UsbmuxError("usbmuxd closed the connection")
            out += chunk
        return out

    def recv(self):
        length, _version, _type, _tag = struct.unpack("<IIII", self._read_exact(16))
        return plistlib.loads(self._read_exact(length - 16))

    def close(self):
        try:
            self.sock.close()
        except OSError:
            pass


def list_devices():
    """USB-connected iOS devices: [(device_id, serial)]."""
    mux = _Mux()
    try:
        mux.send({"MessageType": "ListDevices"})
        reply = mux.recv()
    finally:
        mux.close()
    out = []
    for d in reply.get("DeviceList", []):
        props = d.get("Properties", {})
        if props.get("ConnectionType") == "USB":
            out.append((d["DeviceID"], props.get("SerialNumber", "")))
    return out


def connect(device_id, port=DEVICE_PORT):
    """Opens a stream to [port] on the device. Returns the socket, or raises UsbmuxError."""
    mux = _Mux()
    try:
        swapped = ((port & 0xFF) << 8) | (port >> 8)  # usbmuxd wants the port in network order
        mux.send({"MessageType": "Connect", "DeviceID": device_id, "PortNumber": swapped})
        reply = mux.recv()
        if reply.get("MessageType") != "Result" or reply.get("Number") != RESULT_OK:
            raise UsbmuxError(f"connect refused ({reply.get('Number')})")
        mux.sock.settimeout(None)
        return mux.sock
    except BaseException:
        mux.close()
        raise


def is_trusted(serial):
    """None when libimobiledevice is not installed."""
    tool = shutil.which("idevicepair")
    if not tool or not serial:
        return None
    r = subprocess.run([tool, "-u", serial, "validate"], capture_output=True, timeout=10)
    return r.returncode == 0


def ask_trust(serial):
    """Makes the iPad show "Trust this computer?"."""
    tool = shutil.which("idevicepair")
    if tool and serial:
        subprocess.run([tool, "-u", serial, "pair"], capture_output=True, timeout=30)


class IosWatcher:
    """Every 2 s: for each iPad on USB without a stream, tries to reach the app through usbmuxd."""

    def __init__(self, on_stream, on_change, log):
        self.on_stream = on_stream    # (sock, label, done_callback)
        self.on_change = on_change
        self.log = log
        self.connected = {}           # device_id -> serial
        self.devices = []
        self.needs_trust = set()
        self.last_trust_request = {}
        self.last_trust_check = {}
        self.lock = threading.Lock()

    def status(self):
        with self.lock:
            return {
                "ios": sorted(self.connected.values()),
                "ios_devices": len(self.devices),
                "ios_needs_trust": bool(self.needs_trust),
                "usbmuxd": available(),
            }

    def start(self):
        threading.Thread(target=self._loop, daemon=True).start()

    def _loop(self):
        while True:
            try:
                self._tick()
            except Exception as e:  # noqa: BLE001 - keep watching
                self.log(f"iPad cable: {e}")
            time.sleep(2)

    def _tick(self):
        if not available():
            return
        devices = list_devices()
        changed = False
        with self.lock:
            if devices != self.devices:
                self.devices = devices
                changed = True
            ids = {d for d, _ in devices}
            self.needs_trust &= {s for _, s in devices}
        for device_id, serial in devices:
            with self.lock:
                if device_id in self.connected:
                    continue
            try:
                sock = connect(device_id)
            except (UsbmuxError, OSError):
                changed |= self._check_trust(serial)
                continue
            with self.lock:
                self.connected[device_id] = serial
                self.needs_trust.discard(serial)
            self.log(f"Cable: iPad {serial[:8]} connected through usbmuxd.")
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_KEEPALIVE, 1)
            self.on_stream(sock, "cable (iPad)", lambda d=device_id: self._done(d))
            changed = True
        with self.lock:
            for gone in [d for d in self.connected if d not in ids]:
                del self.connected[gone]
                changed = True
        if changed:
            self.on_change()

    def _check_trust(self, serial):
        now = time.monotonic()
        with self.lock:
            if now - self.last_trust_check.get(serial, -1e9) < 15:
                return False
            self.last_trust_check[serial] = now
        trusted = is_trusted(serial)
        if trusted is None or trusted:
            with self.lock:
                had = serial in self.needs_trust
                self.needs_trust.discard(serial)
            return had
        with self.lock:
            first = serial not in self.needs_trust
            self.needs_trust.add(serial)
            last = self.last_trust_request.get(serial, 0)
        if time.monotonic() - last > 20:
            with self.lock:
                self.last_trust_request[serial] = time.monotonic()
            self.log(f"Cable: asking iPad {serial[:8]} to trust this computer.")
            ask_trust(serial)
        return first

    def _done(self, device_id):
        with self.lock:
            self.connected.pop(device_id, None)
        self.on_change()
