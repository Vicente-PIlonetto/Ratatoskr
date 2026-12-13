"""Serviço: recebe o app por Wi-Fi (UDP) e por cabo (adb/TCP local e modo acessório USB),
cuida do pareamento e conversa com a janela por um socket local."""
import json
import os
import secrets
import socket
import struct
import subprocess
import sys
import threading
import time

from . import protocol as p
from . import system
from .usb import CableWatcher
from .ios import IosWatcher
from .mdns import MdnsResponder

SESSION_TIMEOUT = 5.0
PAIR_TIMEOUT = 120.0


def control_path():
    return os.path.join(os.environ.get("XDG_RUNTIME_DIR") or "/tmp", "ratatoskr.sock")


class UdpRoute:
    kind = "wifi"

    def __init__(self, sock, addr):
        self.sock = sock
        self.addr = addr
        self.label = f"Wi-Fi ({addr[0]})"

    def send(self, pkt):
        try:
            self.sock.sendto(pkt, self.addr)
        except OSError:
            pass

    def same(self, other):
        return isinstance(other, UdpRoute) and other.addr[0] == self.addr[0]


class StreamRoute:
    """Cabo: conexão TCP vinda do adb reverse ou do usbmuxd (iPad)."""
    kind = "cable"

    def __init__(self, conn, label):
        self.conn = conn
        self.label = label
        self.lock = threading.Lock()

    def send(self, pkt):
        try:
            with self.lock:
                self.conn.sendall(p.frame(pkt))
        except OSError:
            pass

    def same(self, other):
        return other is self


class AccessoryRoute:
    kind = "cable"

    def __init__(self, link):
        self.link = link
        self.label = "cable (accessory)"

    def send(self, pkt):
        self.link.send(pkt)

    def same(self, other):
        return isinstance(other, AccessoryRoute) and other.link is self.link


class Daemon:
    def __init__(self, config, output, port=p.DATA_PORT, cable_port=p.CABLE_PORT, log=print,
                 auto_accept=False, spawn_gui=True, usb=True, control=True, mdns=True):
        self.config = config
        self.out = output
        self.port = port
        self.cable_port = cable_port
        self.log = log
        self.auto_accept = auto_accept
        self.spawn_gui = spawn_gui
        self.lock = threading.RLock()
        self.seq = 1
        self.session = None
        self.pairing = None
        self.gui_clients = []
        self.bt_address = system.bluetooth_address()
        self.udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.udp.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.udp.bind(("0.0.0.0", port))
        self.tcp = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.tcp.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.tcp.bind(("127.0.0.1", cable_port))
        self.tcp.listen(4)
        self.cable = CableWatcher(config, cable_port, self._on_accessory_packet, self._on_accessory_close,
                                  self.broadcast, log) if usb else None
        self.ios = IosWatcher(self._on_ios_stream, self.broadcast, log) if usb else None
        self.control_enabled = control
        self.mdns = MdnsResponder(config, port, log, on_remote=self._saw_remote_mdns) if mdns else None

    def _saw_remote_mdns(self):
        if not self.config.get("seen_remote_mdns"):
            self.config.set("seen_remote_mdns", True)

    # ------------------------------------------------------------ laços

    def serve_forever(self):
        self.log(f"Listening on UDP {self.port} and cable on 127.0.0.1:{self.cable_port} as \"{self.config.name}\".")
        threading.Thread(target=self._tcp_loop, daemon=True).start()
        if self.control_enabled:
            threading.Thread(target=self._control_loop, daemon=True).start()
        if self.cable:
            self.cable.start()
        if self.ios:
            self.ios.start()
        if self.mdns:
            self.mdns.start()
        while True:
            try:
                self.udp.settimeout(0.5)
                data, addr = self.udp.recvfrom(4096)
                self.handle(data, UdpRoute(self.udp, addr))
            except socket.timeout:
                pass
            self._watchdog()

    def _tcp_loop(self):
        while True:
            conn, _ = self.tcp.accept()
            conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            threading.Thread(target=self._tcp_conn, args=(conn,), daemon=True).start()

    def _on_ios_stream(self, conn, label, done):
        threading.Thread(target=self._tcp_conn, args=(conn, label, done), daemon=True).start()

    def _tcp_conn(self, conn, label="cable (adb)", done=None):
        route = StreamRoute(conn, label)
        de = p.Deframer()
        try:
            while True:
                chunk = conn.recv(16384)
                if not chunk:
                    break
                for pkt in de.feed(chunk):
                    self.handle(pkt, route)
        except OSError:
            pass
        finally:
            conn.close()
            self._route_closed(route)
            if done:
                done()

    def _on_accessory_packet(self, pkt, link):
        route = getattr(link, "route", None)
        if route is None:
            route = link.route = AccessoryRoute(link)
        self.handle(pkt, route)

    def _on_accessory_close(self, link):
        route = getattr(link, "route", None)
        if route:
            self._route_closed(route)

    def _route_closed(self, route):
        with self.lock:
            s = self.session
            if s and s["route"].same(route):
                self.out.release_all()
                self.session = None
                self.log(f"{s['name']}: cable disconnected.")
                self.broadcast()

    def _watchdog(self):
        with self.lock:
            s = self.session
            if s and time.monotonic() - s["last_seen"] > SESSION_TIMEOUT:
                self.log(f"No news from {s['name']}; releasing buttons.")
                self.out.release_all()
                self.session = None
                self.broadcast()
            pr = self.pairing
            if pr and time.monotonic() > pr["expires"]:
                self.pairing = None
                self.broadcast()

    def next_seq(self):
        self.seq += 1
        return self.seq

    # ------------------------------------------------------------ pacotes

    def handle(self, data, route):
        try:
            with self.lock:
                self._handle(data, route)
        except Exception as e:  # um pacote ruim não derruba o serviço
            self.log(f"Ignored packet ({route.label}): {e}")

    def _handle(self, data, route):
        ptype = p.peek_type(data)
        if ptype is None:
            return
        if ptype == p.DISCOVER:
            route.send(p.announce(self.config.pc_id, self.port, self.config.name, self.bt_address))
            return
        if ptype in (p.PAIR_HELLO, p.PAIR_CONFIRM):
            self._pairing_packet(ptype, data, route)
            return
        if len(data) < p.AUTH_HEADER + p.TAG_LEN:
            return
        phone_id = data[4: 4 + p.ID_LEN]
        key = self.config.key_for(phone_id)
        if key is None:
            self.config.reload_if_changed()
            key = self.config.key_for(phone_id)
            if key is None:
                return
        parsed = p.parse_authed(data, key)
        if parsed is None:
            return
        _, _, seq, payload = parsed
        name = self.config.phones[phone_id.hex()].get("name", "celular")
        if route.kind == "wifi" and route.addr[0] not in ("127.0.0.1",):
            if not self.config.get("seen_remote_udp"):
                self.config.set("seen_remote_udp", True)

        if ptype == p.HELLO:
            if len(payload) < 17:
                return
            nonce, multiplier = payload[:16], payload[16]
            self.out.release_all()
            self.out.set_wheel_multiplier(multiplier)
            sid = secrets.token_bytes(16)
            self.session = dict(phone_id=phone_id, key=key, id=sid, last_seq=seq, route=route,
                                last_seen=time.monotonic(), name=name)
            route.send(p.authed(p.WELCOME, phone_id, self.next_seq(), nonce + sid, key))
            self.log(f"{name} connected via {route.label}.")
            self.broadcast()
            return

        s = self.session
        if not s or s["phone_id"] != phone_id or payload[:16] != s["id"] or seq <= s["last_seq"]:
            return
        s["last_seq"] = seq
        s["last_seen"] = time.monotonic()
        if route.kind == "wifi":
            s["route"] = route  # o IP do celular pode mudar
        body = payload[16:]

        if ptype == p.DATA:
            count = body[0] if body else 0
            off = 1
            for _ in range(count):
                rid, n = body[off], body[off + 1]
                report = body[off + 2: off + 2 + n]
                off += 2 + n
                if rid == 1:
                    self.out.mouse_report(report)
                elif rid == 2:
                    self.out.keyboard_report(report)
        elif ptype == p.PING:
            if len(body) >= 9:
                self.out.set_buttons(body[0] & 0x07)
                self.out.keyboard_report(body[1:9])
            route.send(p.authed(p.PONG, phone_id, self.next_seq(), s["id"] + struct.pack(">Q", seq), key))
        elif ptype == p.BYE:
            self.out.release_all()
            self.session = None
            self.log(f"{name} disconnected.")
            self.broadcast()

    # ------------------------------------------------------------ pareamento

    def _pairing_packet(self, ptype, data, route):
        pr = self.pairing
        if ptype == p.PAIR_HELLO:
            if len(data) < 4 + p.ID_LEN + p.KEY_BYTES + 1:
                return
            phone_id = data[4: 4 + p.ID_LEN]
            if pr and pr["phone_id"] != phone_id and time.monotonic() < pr["expires"]:
                return  # outro celular já está pareando
            if pr and pr["phone_id"] == phone_id:
                pr["route"] = route
                route.send(pr["reply"])
                return
            phone_pub = int.from_bytes(data[4 + p.ID_LEN: 4 + p.ID_LEN + p.KEY_BYTES], "big")
            name, _ = p.decode_name(data, 4 + p.ID_LEN + p.KEY_BYTES)
            priv = secrets.randbits(256) | (1 << 255)
            pub = pow(p.G, priv, p.P)
            key = p.session_key(priv, phone_pub, phone_pub, pub)
            reply = p.header(p.PAIR_REPLY) + self.config.pc_id + p.fixed(pub) + p.encode_name(self.config.name)
            self.pairing = dict(phone_id=phone_id, name=name, key=key, code=p.pair_code(key), reply=reply,
                                route=route, accepted=self.auto_accept, confirmed=False,
                                expires=time.monotonic() + PAIR_TIMEOUT)
            route.send(reply)
            self.log(f"Pairing request from {name}. Code {self.pairing['code']}.")
            self.broadcast()
            self._ensure_gui()
        elif ptype == p.PAIR_CONFIRM and pr:
            if len(data) < 4 + p.ID_LEN + 32 or data[4: 4 + p.ID_LEN] != pr["phone_id"]:
                return
            if p.hmac.compare_digest(data[4 + p.ID_LEN: 4 + p.ID_LEN + 32], p.mac(pr["key"], b"phone-confirm")):
                pr["confirmed"] = True
                pr["route"] = route
                self._try_finish_pairing()

    def accept_pairing(self):
        with self.lock:
            if self.pairing:
                self.pairing["accepted"] = True
                self._try_finish_pairing()
                self.broadcast()

    def reject_pairing(self):
        with self.lock:
            pr = self.pairing
            if pr:
                pr["route"].send(p.header(p.PAIR_REJECT) + self.config.pc_id)
                self.pairing = None
                self.broadcast()

    def _try_finish_pairing(self):
        pr = self.pairing
        if not pr or not (pr["accepted"] and pr["confirmed"]):
            return
        self.config.reload_if_changed()
        self.config.phones[pr["phone_id"].hex()] = {"name": pr["name"], "key": pr["key"].hex()}
        self.config.save()
        done = p.header(p.PAIR_DONE) + self.config.pc_id + p.mac(pr["key"], b"pc-confirm")
        for _ in range(3):
            pr["route"].send(done)
        self.log(f"{pr['name']} paired.")
        self.pairing = None
        self.broadcast()

    def forget(self, phone_hex):
        with self.lock:
            self.config.reload_if_changed()
            if self.config.phones.pop(phone_hex, None) is not None:
                self.config.save()
            s = self.session
            if s and s["phone_id"].hex() == phone_hex:
                self.out.release_all()
                self.session = None
            self.broadcast()

    def _ensure_gui(self):
        """Abre a janela quando um celular pede pareamento e ela não está aberta."""
        if not self.spawn_gui or self.gui_clients:
            return
        pkg_parent = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
        env = dict(os.environ, PYTHONPATH=pkg_parent)
        try:
            subprocess.Popen([sys.executable, "-m", "ratatoskr", "gui"], env=env, start_new_session=True,
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        except OSError as e:
            self.log(f"Could not open the window: {e}")

    # ------------------------------------------------------------ janela (socket local)

    def state(self):
        s = self.session
        pr = self.pairing
        return {
            "type": "state",
            "name": self.config.name,
            "session": {"phone": s["name"], "via": s["route"].label} if s else None,
            "pairing": {"name": pr["name"], "code": pr["code"], "accepted": pr["accepted"]} if pr else None,
            "phones": [{"id": k, "name": v.get("name", "phone")} for k, v in self.config.phones.items()],
            "cable": {**(self.cable.status() if self.cable else {}), **(self.ios.status() if self.ios else {})} or None,
            "seen_remote_udp": bool(self.config.get("seen_remote_udp")),
            "firewall_confirmed": bool(self.config.get("firewall_confirmed")),
            "seen_remote_mdns": bool(self.config.get("seen_remote_mdns")),
            "firewall_mdns": bool(self.config.get("firewall_mdns")),
        }

    def broadcast(self):
        if not self.control_enabled:
            return
        msg = (json.dumps(self.state()) + "\n").encode()
        for c in list(self.gui_clients):
            try:
                c.sendall(msg)
            except OSError:
                self.gui_clients.remove(c)

    def _control_loop(self):
        path = control_path()
        try:
            os.unlink(path)
        except FileNotFoundError:
            pass
        srv = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        srv.bind(path)
        os.chmod(path, 0o600)
        srv.listen(4)
        while True:
            c, _ = srv.accept()
            threading.Thread(target=self._control_client, args=(c,), daemon=True).start()

    def _control_client(self, c):
        with self.lock:
            self.gui_clients.append(c)
            try:
                c.sendall((json.dumps(self.state()) + "\n").encode())
            except OSError:
                pass
        f = c.makefile("r")
        try:
            for line in f:
                try:
                    cmd = json.loads(line)
                except ValueError:
                    continue
                op = cmd.get("cmd")
                if op == "pair_accept":
                    self.accept_pairing()
                elif op == "pair_reject":
                    self.reject_pairing()
                elif op == "forget":
                    self.forget(cmd.get("id", ""))
                elif op == "set":
                    self.config.set(cmd["key"], cmd["value"])
                    self.broadcast()
                elif op == "state":
                    with self.lock:
                        self.broadcast()
        except OSError:
            pass
        finally:
            with self.lock:
                if c in self.gui_clients:
                    self.gui_clients.remove(c)
            c.close()
