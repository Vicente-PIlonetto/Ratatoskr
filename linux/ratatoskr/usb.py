"""Cabo USB: adb reverse (quando a depuração USB está autorizada) e modo acessório Android (AOA).

O AOA usa o usbdevfs do kernel direto (ioctl), sem libusb.
"""
import ctypes
import errno
import fcntl
import os
import struct
import subprocess
import threading
import time

from . import protocol, system

ACCESSORY_VID = "18d1"
ACCESSORY_PIDS = {"2d00", "2d01", "2d02", "2d03", "2d04", "2d05"}
AOA_STRINGS = ["Ratatoskr", "Ratatoskr", "Trackpad do celular", "1",
               "https://github.com/Vicente-PIlonetto/Ratatoskr", "ratatoskr"]

USBDEVFS_CONTROL = 0xC0185500
USBDEVFS_BULK = 0xC0185502
USBDEVFS_CLAIMINTERFACE = 0x8004550F
USBDEVFS_RELEASEINTERFACE = 0x80045510

SYS = "/sys/bus/usb/devices"


def _read(path):
    try:
        with open(path) as f:
            return f.read().strip()
    except OSError:
        return None


class UsbDev:
    def __init__(self, sysname):
        base = os.path.join(SYS, sysname)
        self.sysname = sysname
        self.vid = _read(os.path.join(base, "idVendor"))
        self.pid = _read(os.path.join(base, "idProduct"))
        self.serial = _read(os.path.join(base, "serial")) or ""
        self.product = _read(os.path.join(base, "product")) or ""
        self.busnum = int(_read(os.path.join(base, "busnum")) or 0)
        self.devnum = int(_read(os.path.join(base, "devnum")) or 0)

    @property
    def node(self):
        return "/dev/bus/usb/%03d/%03d" % (self.busnum, self.devnum)

    @property
    def is_accessory(self):
        return self.vid == ACCESSORY_VID and self.pid in ACCESSORY_PIDS

    @property
    def is_android(self):
        return self.vid in system.ANDROID_VIDS

    def endpoints(self, iface=0):
        """Endereços (entrada, saída) dos endpoints bulk da interface."""
        ep_in = ep_out = None
        for d in os.listdir(os.path.join(SYS, self.sysname)):
            if not d.startswith(self.sysname + ":") or not d.endswith(f".{iface}"):
                continue
            idir = os.path.join(SYS, self.sysname, d)
            for e in os.listdir(idir):
                if not e.startswith("ep_"):
                    continue
                if _read(os.path.join(idir, e, "type")) != "Bulk":
                    continue
                addr = int(e[3:], 16)
                if _read(os.path.join(idir, e, "direction")) == "in":
                    ep_in = addr
                else:
                    ep_out = addr
        return ep_in, ep_out


def scan():
    devs = []
    try:
        names = os.listdir(SYS)
    except OSError:
        return devs
    for n in names:
        if ":" in n or n.startswith("usb"):
            continue
        d = UsbDev(n)
        if d.vid:
            devs.append(d)
    return devs


def _control(fd, rtype, req, value, index, data=b"", length=None, timeout=1000):
    n = len(data) if length is None else length
    buf = ctypes.create_string_buffer(bytes(data), max(n, 1)) if data else ctypes.create_string_buffer(max(n, 1))
    arg = bytearray(struct.pack("@BBHHHIP", rtype, req, value, index, n, timeout, ctypes.addressof(buf)))
    got = fcntl.ioctl(fd, USBDEVFS_CONTROL, arg, True)
    return buf.raw[:got]


def _bulk(fd, ep, data=None, length=16384, timeout=500):
    if data is not None:
        buf = ctypes.create_string_buffer(bytes(data), len(data))
        n = len(data)
    else:
        buf = ctypes.create_string_buffer(length)
        n = length
    arg = bytearray(struct.pack("@IIIP", ep, n, timeout, ctypes.addressof(buf)))
    got = fcntl.ioctl(fd, USBDEVFS_BULK, arg, True)
    return buf.raw[:got]


def switch_to_accessory(dev):
    """Pede ao celular para entrar em modo acessório. Devolve False se ele não suportar."""
    fd = os.open(dev.node, os.O_RDWR)
    try:
        ver = _control(fd, 0xC0, 51, 0, 0, length=2)
        if len(ver) < 2 or struct.unpack("<H", ver)[0] < 1:
            return False
        for i, s in enumerate(AOA_STRINGS):
            _control(fd, 0x40, 52, 0, i, s.encode() + b"\0")
        _control(fd, 0x40, 53, 0, 0)
        return True
    finally:
        os.close(fd)


class AccessoryLink:
    """Conexão com o app pelo modo acessório: lê e escreve pacotes com tamanho na frente."""

    def __init__(self, dev, on_packet, on_close, log):
        self.dev = dev
        self.on_packet = on_packet
        self.on_close = on_close
        self.log = log
        self.fd = os.open(dev.node, os.O_RDWR)
        self.ep_in, self.ep_out = dev.endpoints(0)
        if self.ep_in is None or self.ep_out is None:
            os.close(self.fd)
            raise OSError("endpoints do acessório não encontrados")
        fcntl.ioctl(self.fd, USBDEVFS_CLAIMINTERFACE, struct.pack("I", 0))
        self.closed = False
        self.wlock = threading.Lock()
        threading.Thread(target=self._read_loop, daemon=True).start()

    def send(self, packet):
        if self.closed:
            return
        try:
            with self.wlock:
                _bulk(self.fd, self.ep_out, protocol.frame(packet), timeout=1000)
        except OSError:
            self.close()

    def _read_loop(self):
        de = protocol.Deframer()
        while not self.closed:
            try:
                chunk = _bulk(self.fd, self.ep_in, length=16384, timeout=500)
            except OSError as e:
                if e.errno == errno.ETIMEDOUT:
                    continue
                break
            for pkt in de.feed(chunk):
                self.on_packet(pkt, self)
        self.close()

    def close(self):
        if self.closed:
            return
        self.closed = True
        try:
            fcntl.ioctl(self.fd, USBDEVFS_RELEASEINTERFACE, struct.pack("I", 0))
        except OSError:
            pass
        try:
            os.close(self.fd)
        except OSError:
            pass
        self.on_close(self)


class CableWatcher:
    """A cada 2 s: configura o adb reverse nos celulares autorizados e liga o modo acessório nos outros."""

    def __init__(self, config, cable_port, on_packet, on_close, on_change, log):
        self.config = config
        self.cable_port = cable_port
        self.on_packet = on_packet
        self.on_close = on_close
        self.on_change = on_change
        self.log = log
        self.adb = system.find_adb()
        self.adb_serials = set()      # com adb reverse ativo
        self.accessories = {}         # sysname -> AccessoryLink
        self.attempted = {}           # (bus, dev) -> momento da tentativa de AOA
        self.permission_denied = False

    def status(self):
        return {
            "adb": sorted(self.adb_serials),
            "accessory": [l.dev.product or "celular" for l in self.accessories.values()],
            "adb_found": bool(self.adb),
            "permission_denied": self.permission_denied,
        }

    def start(self):
        threading.Thread(target=self._loop, daemon=True).start()

    def _loop(self):
        while True:
            try:
                self._tick()
            except Exception as e:  # nunca derruba o serviço
                self.log(f"Cabo: {e}")
            time.sleep(2)

    def _adb(self, *args):
        if not self.adb:
            return None
        return system.run([self.adb, *args], timeout=5)

    def _tick(self):
        before = (frozenset(self.adb_serials), frozenset(self.accessories), self.permission_denied)
        # 1. adb: celulares com depuração USB autorizada usam adb reverse (não mexe no modo USB).
        authorized = set()
        r = self._adb("devices")
        if r and r.returncode == 0:
            for line in r.stdout.splitlines()[1:]:
                parts = line.split()
                if len(parts) >= 2 and parts[1] == "device" and not parts[0].startswith(("emulator-", "127.", "localhost")) and ":" not in parts[0]:
                    authorized.add(parts[0])
        for s in authorized:
            lst = self._adb("-s", s, "reverse", "--list")
            if lst is None or f"tcp:{protocol.CABLE_PORT}" not in lst.stdout:
                rr = self._adb("-s", s, "reverse", f"tcp:{protocol.CABLE_PORT}", f"tcp:{self.cable_port}")
                if rr and rr.returncode == 0:
                    self.log(f"Cabo: adb reverse ativo em {s}.")
                else:
                    authorized.discard(s)
        self.adb_serials = authorized

        # 2. Modo acessório para os outros celulares.
        devs = scan()
        present = {d.sysname for d in devs}
        for name in list(self.accessories):
            if name not in present:
                self.accessories.pop(name).close()
        denied = False
        for d in devs:
            if d.is_accessory and d.sysname not in self.accessories:
                try:
                    self.accessories[d.sysname] = AccessoryLink(d, self.on_packet, self._closed, self.log)
                    self.log("Cabo: modo acessório conectado.")
                except PermissionError:
                    denied = True
                except OSError:
                    pass
            elif d.is_android and not d.is_accessory and d.serial not in authorized:
                if self.config.get("cable_accessory", True) is False:
                    continue
                key = (d.busnum, d.devnum)
                if key in self.attempted or d.serial in self.config.get("usb_ignored", []):
                    continue
                self.attempted[key] = time.monotonic()
                try:
                    if switch_to_accessory(d):
                        self.log(f"Cabo: pedindo modo acessório a {d.product or d.serial}.")
                except PermissionError:
                    denied = True
                    self.attempted.pop(key, None)
                except OSError:
                    pass
        self.permission_denied = denied
        if before != (frozenset(self.adb_serials), frozenset(self.accessories), self.permission_denied):
            self.on_change()

    def _closed(self, link):
        self.accessories.pop(link.dev.sysname, None)
        self.on_close(link)
        self.on_change()
