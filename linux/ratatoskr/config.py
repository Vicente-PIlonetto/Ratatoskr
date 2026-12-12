"""Configuração em ~/.config/ratatoskr/config.json (pareamentos e estado aprendido)."""
import json
import os
import secrets
import shutil
import socket
import threading

ID_LEN = 16


def config_dir():
    base = os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config")
    return os.path.join(base, "ratatoskr")


def default_path():
    return os.path.join(config_dir(), "config.json")


def migrate_old(path):
    """Traz os pareamentos do antigo trackpad-helper, para ninguém precisar parear de novo."""
    old = os.path.join(os.path.dirname(os.path.dirname(path)), "trackpad-helper", "config.json")
    if not os.path.exists(path) and os.path.exists(old):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        shutil.copy2(old, path)


class Config:
    def __init__(self, path=None):
        self.path = path or default_path()
        self.lock = threading.RLock()
        self.mtime = None
        self.pc_id = None
        self.name = socket.gethostname()
        self.phones = {}
        self.extra = {}
        migrate_old(self.path)
        self.load()

    def load(self):
        with self.lock:
            try:
                with open(self.path) as f:
                    d = json.load(f)
                self.mtime = os.stat(self.path).st_mtime
                self.pc_id = bytes.fromhex(d["pc_id"])
                self.name = d.get("name") or self.name
                self.phones = d.get("phones", {})
                self.extra = {k: v for k, v in d.items() if k not in ("pc_id", "name", "phones")}
            except FileNotFoundError:
                self.pc_id = secrets.token_bytes(ID_LEN)
                self.save()

    def reload_if_changed(self):
        try:
            if os.stat(self.path).st_mtime != self.mtime:
                self.load()
        except FileNotFoundError:
            pass

    def save(self):
        with self.lock:
            os.makedirs(os.path.dirname(self.path), exist_ok=True)
            tmp = self.path + ".tmp"
            fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
            data = {"pc_id": self.pc_id.hex(), "name": self.name, "phones": self.phones, **self.extra}
            with os.fdopen(fd, "w") as f:
                json.dump(data, f, indent=2)
            os.replace(tmp, self.path)
            self.mtime = os.stat(self.path).st_mtime

    def key_for(self, phone_id):
        p = self.phones.get(phone_id.hex())
        return bytes.fromhex(p["key"]) if p else None

    def get(self, k, default=None):
        return self.extra.get(k, default)

    def set(self, k, v):
        with self.lock:
            if self.extra.get(k) != v:
                self.extra[k] = v
                self.save()
