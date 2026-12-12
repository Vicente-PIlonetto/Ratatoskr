"""Formato dos pacotes trocados com o app. Precisa bater byte a byte com core/net no Android."""
import hashlib
import hmac
import struct

DATA_PORT = 47822   # UDP: descoberta, pareamento e sessão pelo Wi-Fi
CABLE_PORT = 47824  # TCP em 127.0.0.1: cabo via adb reverse
MAGIC = b"TP"
VERSION = 1

DISCOVER, ANNOUNCE = 0x01, 0x02
HELLO, WELCOME, DATA, PING, PONG, BYE = 0x10, 0x11, 0x12, 0x13, 0x14, 0x15
PAIR_HELLO, PAIR_REPLY, PAIR_CONFIRM, PAIR_DONE, PAIR_REJECT = 0x20, 0x21, 0x22, 0x23, 0x24

ID_LEN = 16
TAG_LEN = 16
AUTH_HEADER = 4 + ID_LEN + 8
KEY_BYTES = 256

# Grupo MODP de 2048 bits (RFC 3526, grupo 14), gerador 2.
P = int(
    "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74"
    "020BBEA63B139B22514A08798E3404DDEF9519B3CD3A431B302B0A6DF25F1437"
    "4FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED"
    "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF05"
    "98DA48361C55D39A69163FA8FD24CF5F83655D23DCA3AD961C62F356208552BB"
    "9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B"
    "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF695581718"
    "3995497CEA956AE515D2261898FA051015728E5A8AACAA68FFFFFFFFFFFFFFFF",
    16,
)
G = 2


def fixed(n):
    return n.to_bytes(KEY_BYTES, "big")


def session_key(priv, other_pub, phone_pub, pc_pub):
    if not (1 < other_pub < P - 1):
        raise ValueError("chave pública inválida")
    shared = pow(other_pub, priv, P)
    return hashlib.sha256(fixed(shared) + fixed(phone_pub) + fixed(pc_pub)).digest()


def pair_code(key):
    h = hashlib.sha256(b"trackpad-code" + key).digest()
    return "%06d" % (int.from_bytes(h[:4], "big") % 1_000_000)


def mac(key, *parts):
    return hmac.new(key, b"".join(parts), hashlib.sha256).digest()


def header(ptype):
    return MAGIC + bytes([VERSION, ptype])


def peek_type(data):
    if len(data) < 4 or data[:2] != MAGIC or data[2] != VERSION:
        return None
    return data[3]


def encode_name(name):
    raw = name.encode("utf-8")[:60]
    return bytes([len(raw)]) + raw


def decode_name(data, offset):
    n = data[offset]
    return data[offset + 1: offset + 1 + n].decode("utf-8", "replace"), offset + 1 + n


def announce(pc_id, port, name, bt_address=None):
    """ANNOUNCE: id, porta, nome e, se houver, o endereço Bluetooth do computador."""
    pkt = header(ANNOUNCE) + pc_id + struct.pack(">H", port) + encode_name(name)
    if bt_address:
        pkt += bytes([6]) + bytes(int(x, 16) for x in bt_address.split(":"))
    return pkt


def authed(ptype, phone_id, seq, payload, key):
    body = header(ptype) + phone_id + struct.pack(">Q", seq) + payload
    return body + mac(key, body)[:TAG_LEN]


def parse_authed(data, key):
    """Devolve (tipo, phone_id, seq, payload) se a assinatura confere."""
    if len(data) < AUTH_HEADER + TAG_LEN or peek_type(data) is None:
        return None
    body, tag = data[:-TAG_LEN], data[-TAG_LEN:]
    if not hmac.compare_digest(mac(key, body)[:TAG_LEN], tag):
        return None
    seq = struct.unpack(">Q", body[4 + ID_LEN: AUTH_HEADER])[0]
    return data[3], body[4: 4 + ID_LEN], seq, body[AUTH_HEADER:]


def frame(packet):
    """Cabo (TCP ou USB): cada pacote vai com 2 bytes de tamanho na frente."""
    return struct.pack(">H", len(packet)) + packet


class Deframer:
    """Junta pedaços de um fluxo e devolve os pacotes completos."""

    def __init__(self):
        self.buf = bytearray()

    def feed(self, chunk):
        self.buf += chunk
        out = []
        while len(self.buf) >= 2:
            n = struct.unpack(">H", self.buf[:2])[0]
            if len(self.buf) < 2 + n:
                break
            out.append(bytes(self.buf[2: 2 + n]))
            del self.buf[: 2 + n]
        return out
