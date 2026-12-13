"""Anúncio Bonjour (mDNS/DNS-SD) do Ratatoskr, sem dependências.

O iPad não pode mandar broadcast (a Apple exige uma permissão especial), então ele acha o
computador pelo Bonjour: pergunta por _ratatoskr._udp.local e recebe nome, porta e endereço.
Divide a porta 5353 com o avahi, se ele estiver rodando.
"""

import fcntl
import socket
import struct
import threading
import time

GROUP = "224.0.0.251"
PORT = 5353
SERVICE = "_ratatoskr._udp.local"
META = "_services._dns-sd._udp.local"

T_A, T_PTR, T_TXT, T_SRV, T_ANY = 1, 12, 16, 33, 255
CLASS_IN = 1
FLUSH = 0x8000  # o registro é só nosso: o cache troca o antigo
SIOCGIFADDR = 0x8915


def local_ipv4s():
    """Endereços IPv4 das interfaces de rede, menos o loopback e as de contêiner."""
    out = []
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        for _, name in socket.if_nameindex():
            if name == "lo" or name.startswith(("docker", "br-", "veth", "virbr")):
                continue
            try:
                req = struct.pack("256s", name[:15].encode())
                ip = socket.inet_ntoa(fcntl.ioctl(s.fileno(), SIOCGIFADDR, req)[20:24])
            except OSError:
                continue
            out.append(ip)
    finally:
        s.close()
    return out


def source_ip_for(peer):
    """O endereço local que o sistema usaria para falar com [peer]."""
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect((peer, 9))
        return s.getsockname()[0]
    except OSError:
        return None
    finally:
        s.close()


def encode_name(name):
    out = b""
    for label in name.rstrip(".").split("."):
        raw = label.encode()[:63]
        out += bytes([len(raw)]) + raw
    return out + b"\0"


def read_name(data, off):
    """Lê um nome (com compressão). Devolve (nome em minúsculas, próximo offset)."""
    labels, end, jumps = [], None, 0
    while True:
        n = data[off]
        if n & 0xC0 == 0xC0:
            if end is None:
                end = off + 2
            off = ((n & 0x3F) << 8) | data[off + 1]
            jumps += 1
            if jumps > 20:
                raise ValueError("loop")
            continue
        off += 1
        if n == 0:
            break
        labels.append(data[off:off + n].decode(errors="replace"))
        off += n
    return ".".join(labels).lower(), (end if end is not None else off)


def record(name, rtype, ttl, rdata, flush=False):
    cls = CLASS_IN | (FLUSH if flush else 0)
    return encode_name(name) + struct.pack("!HHIH", rtype, cls, ttl, len(rdata)) + rdata


def label_safe(text):
    keep = "".join(c if c.isalnum() or c == "-" else "-" for c in text.lower())
    return keep.strip("-")[:40] or "pc"


class MdnsResponder:
    def __init__(self, config, port, log=print, on_remote=None):
        self.config = config
        self.port = port
        self.log = log
        self.sock = None
        # Avisado uma vez quando chega mDNS de outro aparelho: o firewall deixa a 5353 passar.
        self.on_remote = on_remote
        self.local = set()

    # ------------------------------------------------------------ nomes e registros

    def _names(self):
        instance = f"{self.config.name}.{SERVICE}"
        host = f"{label_safe(socket.gethostname())}-ratatoskr.local"
        return instance, host

    def _records(self, ip, want):
        instance, host = self._names()
        txt = f"id={self.config.pc_id.hex()}".encode()
        recs = {
            "ptr": record(SERVICE, T_PTR, 4500, encode_name(instance)),
            "meta": record(META, T_PTR, 4500, encode_name(SERVICE)),
            "srv": record(instance, T_SRV, 120, struct.pack("!HHH", 0, 0, self.port) + encode_name(host), flush=True),
            "txt": record(instance, T_TXT, 4500, bytes([len(txt)]) + txt, flush=True),
            "a": record(host, T_A, 120, socket.inet_aton(ip), flush=True),
        }
        answers = [recs[k] for k in want]
        extra = [recs[k] for k in ("srv", "txt", "a") if k not in want]
        return answers, extra

    def _answer_for(self, questions):
        instance, host = (n.lower() for n in self._names())
        want = []
        for name, qtype in questions:
            if name == SERVICE.lower() and qtype in (T_PTR, T_ANY):
                want.append("ptr")
            elif name == META.lower() and qtype in (T_PTR, T_ANY):
                want.append("meta")
            elif name == instance:
                if qtype in (T_SRV, T_ANY):
                    want.append("srv")
                if qtype in (T_TXT, T_ANY):
                    want.append("txt")
            elif name == host and qtype in (T_A, T_ANY):
                want.append("a")
        return list(dict.fromkeys(want))

    @staticmethod
    def _packet(answers, extra, qid=0):
        head = struct.pack("!HHHHHH", qid, 0x8400, 0, len(answers), 0, len(extra))
        return head + b"".join(answers) + b"".join(extra)

    # ------------------------------------------------------------ rede

    def _open(self):
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        if hasattr(socket, "SO_REUSEPORT"):
            s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
        s.bind(("", PORT))
        s.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 255)
        self._join(s)
        return s

    def _join(self, s):
        self.local = set(local_ipv4s())
        for ip in self.local:
            try:
                mreq = socket.inet_aton(GROUP) + socket.inet_aton(ip)
                s.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, mreq)
            except OSError:
                pass  # já estava no grupo nessa interface

    def _send_multicast(self, data, ip):
        try:
            self.sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton(ip))
            self.sock.sendto(data, (GROUP, PORT))
        except OSError:
            pass

    def announce(self):
        for ip in local_ipv4s():
            answers, extra = self._records(ip, ["ptr", "srv", "txt", "a"])
            self._send_multicast(self._packet(answers, extra), ip)

    def start(self):
        try:
            self.sock = self._open()
        except OSError as e:
            self.log(f"Bonjour unavailable: {e}")
            return
        threading.Thread(target=self._loop, daemon=True).start()
        threading.Thread(target=self._announcer, daemon=True).start()

    def _announcer(self):
        # Duas vezes ao abrir (como pede o mDNS) e de vez em quando, para redes que mudam.
        for wait in (0, 1, 60):
            time.sleep(wait)
            self._join(self.sock)
            self.announce()
        while True:
            time.sleep(300)
            self._join(self.sock)
            self.announce()

    def _loop(self):
        while True:
            try:
                data, (peer, peer_port) = self.sock.recvfrom(9000)
                self._handle(data, peer, peer_port)
            except (OSError, ValueError, IndexError, struct.error):
                continue

    def _handle(self, data, peer, peer_port):
        if self.on_remote and peer not in self.local and not peer.startswith("127."):
            self.on_remote()
            self.on_remote = None
        qid, flags, qd = struct.unpack("!HHH", data[:6])
        if flags & 0x8000 or qd == 0:
            return  # resposta de outro, ou sem perguntas
        off, questions, unicast = 12, [], peer_port != PORT
        for _ in range(qd):
            name, off = read_name(data, off)
            qtype, qclass = struct.unpack("!HH", data[off:off + 4])
            off += 4
            questions.append((name, qtype))
            unicast |= bool(qclass & 0x8000)  # bit QU: o perguntador aceita resposta direta
        want = self._answer_for(questions)
        if not want:
            return
        ip = source_ip_for(peer)
        if not ip or ip.startswith("127."):
            return
        answers, extra = self._records(ip, want)
        if peer_port != PORT:
            # Pergunta "comum" (fora da 5353): responde direto, repetindo o id.
            self.sock.sendto(self._packet(answers, extra, qid), (peer, peer_port))
            return
        if unicast:
            self.sock.sendto(self._packet(answers, extra), (peer, peer_port))
        self._send_multicast(self._packet(answers, extra), ip)
