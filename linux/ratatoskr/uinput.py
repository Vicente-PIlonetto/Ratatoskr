"""Mouse e teclado virtuais pelo /dev/uinput (ioctl direto, sem dependências)."""
import fcntl
import os
import struct

EV_SYN, EV_KEY, EV_REL = 0x00, 0x01, 0x02
SYN_REPORT = 0
REL_X, REL_Y, REL_HWHEEL, REL_WHEEL = 0x00, 0x01, 0x06, 0x08
REL_WHEEL_HI_RES, REL_HWHEEL_HI_RES = 0x0B, 0x0C
BTN_LEFT, BTN_RIGHT, BTN_MIDDLE = 0x110, 0x111, 0x112
BUS_VIRTUAL = 0x06

UI_SET_EVBIT = 0x40045564
UI_SET_KEYBIT = 0x40045565
UI_SET_RELBIT = 0x40045566
UI_DEV_SETUP = 0x405C5503
UI_DEV_CREATE = 0x5501
UI_DEV_DESTROY = 0x5502

# Uso HID (página teclado) -> código de tecla do Linux.
HID_TO_LINUX = {
    0x04: 30, 0x05: 48, 0x06: 46, 0x07: 32, 0x08: 18, 0x09: 33, 0x0A: 34, 0x0B: 35, 0x0C: 23,
    0x0D: 36, 0x0E: 37, 0x0F: 38, 0x10: 50, 0x11: 49, 0x12: 24, 0x13: 25, 0x14: 16, 0x15: 19,
    0x16: 31, 0x17: 20, 0x18: 22, 0x19: 47, 0x1A: 17, 0x1B: 45, 0x1C: 21, 0x1D: 44,
    0x1E: 2, 0x1F: 3, 0x20: 4, 0x21: 5, 0x22: 6, 0x23: 7, 0x24: 8, 0x25: 9, 0x26: 10, 0x27: 11,
    0x28: 28, 0x29: 1, 0x2A: 14, 0x2B: 15, 0x2C: 57, 0x2D: 12, 0x2E: 13,
    0x3A: 59, 0x3B: 60, 0x3C: 61, 0x3D: 62, 0x3E: 63, 0x3F: 64, 0x40: 65, 0x41: 66, 0x42: 67,
    0x43: 68, 0x44: 87, 0x45: 88,
    0x4A: 102, 0x4B: 104, 0x4C: 111, 0x4D: 107, 0x4E: 109,
    0x4F: 106, 0x50: 105, 0x51: 108, 0x52: 103,
}
MODIFIER_KEYS = [29, 42, 56, 125, 97, 54, 100, 126]  # bits 0..7 do byte de modificadores


class Device:
    """Um dispositivo uinput. Com dry_run, só imprime os eventos."""

    def __init__(self, name, keys=(), rels=(), dry_run=False):
        self.name = name
        self.dry_run = dry_run
        self.fd = None
        if dry_run:
            return
        self.fd = os.open("/dev/uinput", os.O_WRONLY | os.O_NONBLOCK)
        if keys:
            fcntl.ioctl(self.fd, UI_SET_EVBIT, EV_KEY)
            for k in keys:
                fcntl.ioctl(self.fd, UI_SET_KEYBIT, k)
        if rels:
            fcntl.ioctl(self.fd, UI_SET_EVBIT, EV_REL)
            for r in rels:
                fcntl.ioctl(self.fd, UI_SET_RELBIT, r)
        setup = struct.pack("HHHH80sI", BUS_VIRTUAL, 0x1209, 0x7470, 1, name.encode()[:79], 0)
        fcntl.ioctl(self.fd, UI_DEV_SETUP, setup)
        fcntl.ioctl(self.fd, UI_DEV_CREATE)

    def emit(self, etype, code, value):
        if self.dry_run:
            if etype != EV_SYN:
                print(f"[{self.name}] tipo={etype} código={code} valor={value}", flush=True)
            return
        os.write(self.fd, struct.pack("llHHi", 0, 0, etype, code, value))

    def syn(self):
        self.emit(EV_SYN, SYN_REPORT, 0)

    def close(self):
        if self.fd is not None:
            try:
                fcntl.ioctl(self.fd, UI_DEV_DESTROY)
            finally:
                os.close(self.fd)
                self.fd = None


class Output:
    """Traduz os relatórios HID do app em eventos do Linux."""

    def __init__(self, dry_run=False):
        self.mouse = Device(
            "Ratatoskr Mouse",
            keys=(BTN_LEFT, BTN_RIGHT, BTN_MIDDLE),
            rels=(REL_X, REL_Y, REL_WHEEL, REL_HWHEEL, REL_WHEEL_HI_RES, REL_HWHEEL_HI_RES),
            dry_run=dry_run,
        )
        self.keyboard = Device(
            "Ratatoskr Keyboard",
            keys=sorted(set(HID_TO_LINUX.values()) | set(MODIFIER_KEYS)),
            dry_run=dry_run,
        )
        self.buttons = 0
        self.keys = set()
        self.hi_per_unit = 10  # 120 / multiplicador da roda
        self.acc_v = 0
        self.acc_h = 0

    def set_wheel_multiplier(self, m):
        self.hi_per_unit = 120 // m if m and 120 % m == 0 else 120

    def mouse_report(self, data):
        if len(data) < 7:
            return
        buttons = data[0] & 0x07
        dx, dy = struct.unpack("<hh", data[1:5])
        wheel, pan = struct.unpack("bb", data[5:7])
        self.set_buttons(buttons, sync=False)
        if dx:
            self.mouse.emit(EV_REL, REL_X, dx)
        if dy:
            self.mouse.emit(EV_REL, REL_Y, dy)
        if wheel:
            hi = wheel * self.hi_per_unit
            self.mouse.emit(EV_REL, REL_WHEEL_HI_RES, hi)
            self.acc_v += hi
            steps = int(self.acc_v / 120)
            if steps:
                self.acc_v -= steps * 120
                self.mouse.emit(EV_REL, REL_WHEEL, steps)
        if pan:
            hi = pan * self.hi_per_unit
            self.mouse.emit(EV_REL, REL_HWHEEL_HI_RES, hi)
            self.acc_h += hi
            steps = int(self.acc_h / 120)
            if steps:
                self.acc_h -= steps * 120
                self.mouse.emit(EV_REL, REL_HWHEEL, steps)
        self.mouse.syn()

    def set_buttons(self, buttons, sync=True):
        changed = buttons ^ self.buttons
        if not changed:
            return
        for bit, code in ((0x01, BTN_LEFT), (0x02, BTN_RIGHT), (0x04, BTN_MIDDLE)):
            if changed & bit:
                self.mouse.emit(EV_KEY, code, 1 if buttons & bit else 0)
        self.buttons = buttons
        if sync:
            self.mouse.syn()

    def keyboard_report(self, data):
        if len(data) < 8:
            return
        wanted = {MODIFIER_KEYS[i] for i in range(8) if data[0] & (1 << i)}
        wanted |= {HID_TO_LINUX[k] for k in data[2:8] if k in HID_TO_LINUX}
        if wanted == self.keys:
            return
        # Solta primeiro as teclas comuns e depois os modificadores; aperta na ordem inversa.
        for k in sorted(self.keys - wanted, key=lambda c: c in MODIFIER_KEYS):
            self.keyboard.emit(EV_KEY, k, 0)
        for k in sorted(wanted - self.keys, key=lambda c: c not in MODIFIER_KEYS):
            self.keyboard.emit(EV_KEY, k, 1)
        self.keys = wanted
        self.keyboard.syn()

    def release_all(self):
        self.set_buttons(0)
        self.keyboard_report(bytes(8))

    def close(self):
        self.release_all()
        self.mouse.close()
        self.keyboard.close()
