"""Verificações do sistema e as correções que precisam de root (executadas via pkexec)."""
import ipaddress
import os
import shutil
import subprocess
import sys

UDEV_RULE = "/etc/udev/rules.d/60-ratatoskr.rules"
MODULES_CONF = "/etc/modules-load.d/ratatoskr.conf"

# Fabricantes de celulares Android (mesma ideia do pacote android-udev).
ANDROID_VIDS = [
    "18d1", "2717", "04e8", "22b8", "12d1", "2a70", "0bb4", "1004", "0fce", "05c6", "2ae5",
    "1949", "0e8d", "19d2", "2a45", "22d9", "2d95", "17ef", "0b05", "1bbb", "29a9", "2916",
]

UDEV_CONTENT = """# Ratatoskr: uinput para o usuário da sessão e acesso aos celulares Android pelo cabo.
KERNEL=="uinput", SUBSYSTEM=="misc", TAG+="uaccess", OPTIONS+="static_node=uinput"
""" + "".join(
    f'SUBSYSTEM=="usb", ENV{{DEVTYPE}}=="usb_device", ATTR{{idVendor}}=="{v}", TAG+="uaccess"\n' for v in ANDROID_VIDS
)


def run(cmd, timeout=5):
    try:
        return subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
    except (OSError, subprocess.TimeoutExpired):
        return None


def uinput_ok():
    return os.access("/dev/uinput", os.W_OK)


def ufw_active():
    r = run(["systemctl", "is-active", "ufw"])
    return bool(r and r.stdout.strip() == "active")


def usb_rule_installed():
    return os.path.exists(UDEV_RULE)


def bluetooth_address():
    """Endereço do adaptador Bluetooth padrão (o celular usa para ligar Wi-Fi e Bluetooth ao mesmo PC)."""
    r = run(["bluetoothctl", "list"], timeout=3)
    if not r:
        return None
    lines = [ln.split() for ln in r.stdout.splitlines() if ln.startswith("Controller")]
    for parts in lines:
        if "[default]" in parts:
            return parts[1]
    return lines[0][1] if lines else None


def find_adb():
    """O adb do SDK costuma ser mais novo que o do sistema; usar versões diferentes reinicia o servidor."""
    for p in (os.path.expanduser("~/android-sdk/platform-tools/adb"),
              os.path.expanduser("~/Android/Sdk/platform-tools/adb")):
        if os.access(p, os.X_OK):
            return p
    return shutil.which("adb")


def lan_networks():
    r = run(["ip", "-4", "-o", "addr", "show", "scope", "global"])
    nets = []
    if not r:
        return nets
    for line in r.stdout.splitlines():
        parts = line.split()
        iface, cidr = parts[1], parts[3]
        if iface.startswith(("docker", "br-", "veth", "virbr", "tailscale")):
            continue
        net = ipaddress.ip_network(cidr, strict=False)
        if net.is_private:
            nets.append(str(net))
    return nets


def has_interface(name):
    return os.path.exists(f"/sys/class/net/{name}")


def firewall_ok(st):
    """O Ratatoskr (47822) e o Bonjour (5353) passam: já se viu tráfego de fora ou o ajuste foi feito."""
    ratatoskr = st.get("seen_remote_udp") or st.get("firewall_confirmed")
    bonjour = st.get("seen_remote_mdns") or st.get("firewall_mdns")
    return bool(ratatoskr and bonjour)


def needed_fixes(firewall_confirmed):
    fixes = []
    if not uinput_ok() or not usb_rule_installed():
        fixes.append("udev")
    if ufw_active() and not firewall_confirmed:
        fixes.append("firewall")
    return fixes


def run_root_fix(fixes):
    """Pede a senha uma vez (pkexec) e aplica as correções. Devolve True se deu certo."""
    if not fixes:
        return True
    script = os.path.abspath(__file__)
    cmd = ["pkexec", sys.executable, script, "--root-fix", *fixes]
    if "firewall" in fixes:
        cmd += ["--nets", ",".join(lan_networks()), "--tailscale", "1" if has_interface("tailscale0") else "0"]
    r = run(cmd, timeout=180)
    return bool(r and r.returncode == 0)


def _root_fix(argv):
    """Executado como root pelo pkexec."""
    fixes = []
    for a in argv:
        if a.startswith("--"):
            break
        fixes.append(a)
    nets = argv[argv.index("--nets") + 1].split(",") if "--nets" in argv else []
    tailscale = "--tailscale" in argv and argv[argv.index("--tailscale") + 1] == "1"
    if "udev" in fixes:
        with open(UDEV_RULE, "w") as f:
            f.write(UDEV_CONTENT)
        with open(MODULES_CONF, "w") as f:
            f.write("uinput\n")
        subprocess.run(["modprobe", "uinput"], check=False)
        subprocess.run(["udevadm", "control", "--reload-rules"], check=False)
        subprocess.run(["udevadm", "trigger", "--subsystem-match=misc", "--subsystem-match=usb"], check=False)
    if "firewall" in fixes:
        for n in filter(None, nets):
            ipaddress.ip_network(n)  # só aceita redes válidas
            # 47822: o Ratatoskr; 5353: o Bonjour, para o iPad achar o computador.
            subprocess.run(["ufw", "allow", "proto", "udp", "from", n, "to", "any", "port", "47822,5353",
                            "comment", "Ratatoskr"], check=False)
        if tailscale:
            subprocess.run(["ufw", "allow", "in", "on", "tailscale0", "to", "any", "port", "47822",
                            "proto", "udp", "comment", "Ratatoskr"], check=False)
    return 0


if __name__ == "__main__" and "--root-fix" in sys.argv:
    sys.exit(_root_fix(sys.argv[sys.argv.index("--root-fix") + 1:]))
