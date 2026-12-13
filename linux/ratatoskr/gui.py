"""Janela do Ratatoskr: estado, pareamento, celulares pareados e verificações do sistema."""
import json
import socket
import subprocess
import threading

import gi

gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import Adw, Gdk, GLib, Gtk  # noqa: E402

from . import system  # noqa: E402
from .daemon import control_path  # noqa: E402
from .i18n import _  # noqa: E402

CSS = """
@define-color accent_bg_color #8FA36B;
@define-color accent_color #8FA36B;
@define-color accent_fg_color #121212;
@define-color window_bg_color #121212;
@define-color view_bg_color #121212;
@define-color card_bg_color #1C1C1C;
@define-color headerbar_bg_color #121212;
@define-color window_fg_color #D6D6D2;
@define-color view_fg_color #D6D6D2;
@define-color headerbar_fg_color #D6D6D2;
@define-color card_fg_color #D6D6D2;
@define-color accent_hover_color #9DB078;
@define-color accent_active_color #7F925D;
:root {
  --accent-bg-color: #8FA36B; --accent-color: #8FA36B; --accent-fg-color: #121212;
  --window-bg-color: #121212; --view-bg-color: #121212; --card-bg-color: #1C1C1C;
  --headerbar-bg-color: #121212; --window-fg-color: #D6D6D2;
  --view-fg-color: #D6D6D2; --headerbar-fg-color: #D6D6D2; --card-fg-color: #D6D6D2;
  --accent-hover-color: #9DB078; --accent-active-color: #7F925D;
}
window, headerbar { background-color: #121212; }
.boxed-list, list.boxed-list { background-color: #1C1C1C; }
window, label, button, entry { font-family: "Inter"; }
.code { font-size: 42px; font-weight: 600; letter-spacing: 6px; }
.ok { color: #8FA36B; }
.dim { color: #8A8A86; }
"""


class Window(Adw.ApplicationWindow):
    def __init__(self, app):
        super().__init__(application=app, title="Ratatoskr", default_width=620, default_height=680)
        self.sock = None
        self.state = None
        self.connected = False

        page = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=24,
                       margin_top=18, margin_bottom=24, margin_start=18, margin_end=18)

        # Pareamento (só aparece quando há pedido)
        self.pair_group = Adw.PreferencesGroup(title=_("Pairing request"))
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=10, margin_top=6)
        self.pair_name = Gtk.Label(xalign=0)
        self.pair_code = Gtk.Label(xalign=0, css_classes=["code"])
        self.pair_hint = Gtk.Label(xalign=0, wrap=True, css_classes=["dim"])
        buttons = Gtk.Box(spacing=10)
        self.pair_ok = Gtk.Button(label=_("Codes match"), css_classes=["suggested-action"])
        self.pair_ok.connect("clicked", lambda *_: self.send({"cmd": "pair_accept"}))
        self.pair_no = Gtk.Button(label=_("Cancel"))
        self.pair_no.connect("clicked", lambda *_: self.send({"cmd": "pair_reject"}))
        buttons.append(self.pair_ok)
        buttons.append(self.pair_no)
        for w in (self.pair_name, self.pair_code, self.pair_hint, buttons):
            box.append(w)
        self.pair_group.add(box)
        self.pair_group.set_visible(False)
        page.append(self.pair_group)

        # Estado
        status = Adw.PreferencesGroup(title=_("Status"))
        self.row_service = Adw.ActionRow(title=_("Service"))
        self.btn_start = Gtk.Button(label=_("Start"), valign=Gtk.Align.CENTER)
        self.btn_start.connect("clicked", self.on_start_service)
        self.row_service.add_suffix(self.btn_start)
        self.row_phone = Adw.ActionRow(title=_("Phone"))
        status.add(self.row_service)
        status.add(self.row_phone)
        page.append(status)

        # Pareados
        self.phones_group = Adw.PreferencesGroup(title=_("Paired phones"))
        self.phone_rows = []
        page.append(self.phones_group)

        # Verificações
        checks = Adw.PreferencesGroup(title=_("Checks"))
        self.row_uinput = Adw.ActionRow(title=_("Virtual mouse (uinput)"))
        self.row_firewall = Adw.ActionRow(title=_("Firewall"))
        self.row_cable = Adw.ActionRow(title=_("USB cable"))
        self.row_fix = Adw.ActionRow(title=_("Pending fixes"))
        self.btn_fix = Gtk.Button(label=_("Fix"), valign=Gtk.Align.CENTER, css_classes=["suggested-action"])
        self.btn_fix.connect("clicked", self.on_fix)
        self.row_fix.add_suffix(self.btn_fix)
        for r in (self.row_uinput, self.row_firewall, self.row_cable, self.row_fix):
            checks.add(r)
        page.append(checks)

        clamp = Adw.Clamp(maximum_size=560, child=page)
        scroll = Gtk.ScrolledWindow(child=clamp, hscrollbar_policy=Gtk.PolicyType.NEVER)
        view = Adw.ToolbarView(content=scroll)
        view.add_top_bar(Adw.HeaderBar())
        self.set_content(view)

        self.refresh()
        GLib.timeout_add_seconds(3, self._periodic)
        threading.Thread(target=self._connect_loop, daemon=True).start()

    # ------------------------------------------------------------ serviço

    def _connect_loop(self):
        while True:
            try:
                s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
                s.connect(control_path())
                self.sock = s
                GLib.idle_add(self._set_connected, True)
                for line in s.makefile("r"):
                    try:
                        st = json.loads(line)
                    except ValueError:
                        continue
                    GLib.idle_add(self._apply, st)
            except OSError:
                pass
            self.sock = None
            GLib.idle_add(self._set_connected, False)
            threading.Event().wait(1.5)

    def send(self, obj):
        s = self.sock
        if s:
            try:
                s.sendall((json.dumps(obj) + "\n").encode())
            except OSError:
                pass

    def _set_connected(self, value):
        self.connected = value
        if not value:
            self.state = None
        self.refresh()

    def _apply(self, st):
        had_pairing = bool(self.state and self.state.get("pairing"))
        self.state = st
        if st.get("pairing") and not had_pairing:
            self.present()
        self.refresh()

    def _periodic(self):
        self.refresh()
        return True

    def on_start_service(self, *_):
        subprocess.Popen(["systemctl", "--user", "enable", "--now", "ratatoskr.service"])

    def on_fix(self, *_):
        fixes = self._fixes()
        self.btn_fix.set_sensitive(False)
        self.row_fix.set_subtitle(_("Waiting for the password."))

        def work():
            ok = system.run_root_fix(fixes)
            if ok and "firewall" in fixes:
                self.send({"cmd": "set", "key": "firewall_confirmed", "value": True})
                self.send({"cmd": "set", "key": "firewall_mdns", "value": True})
            if ok and "udev" in fixes:
                # O serviço precisa reabrir o /dev/uinput com a permissão nova.
                subprocess.run(["systemctl", "--user", "restart", "ratatoskr.service"], check=False)
            GLib.idle_add(self._fix_done, ok)

        threading.Thread(target=work, daemon=True).start()

    def _fix_done(self, ok):
        self.btn_fix.set_sensitive(True)
        if not ok:
            self.row_fix.set_subtitle(_("Could not fix."))
        self.refresh()

    # ------------------------------------------------------------ tela

    def _firewall_ok(self):
        st = self.state or {}
        return not system.ufw_active() or system.firewall_ok(st)

    def _fixes(self):
        fixes = []
        if not system.uinput_ok() or not system.usb_rule_installed():
            fixes.append("udev")
        if not self._firewall_ok():
            fixes.append("firewall")
        return fixes

    @staticmethod
    def _mark(row, ok, text):
        row.set_subtitle(text)
        if ok:
            row.add_css_class("ok-row")
        row.set_subtitle_lines(2)

    def refresh(self):
        st = self.state or {}

        # Serviço e celular
        if self.connected:
            self.row_service.set_subtitle(_("Running as \"{name}\"", name=st.get("name", "")))
            self.btn_start.set_visible(False)
        else:
            self.row_service.set_subtitle(_("Stopped"))
            self.btn_start.set_visible(True)
        sess = st.get("session")
        if sess:
            self.row_phone.set_subtitle(_("{phone}, via {via}", phone=sess["phone"], via=_(sess["via"])))
            self.row_phone.add_css_class("ok")
        else:
            self.row_phone.set_subtitle(_("None connected"))
            self.row_phone.remove_css_class("ok")

        # Pareamento
        pr = st.get("pairing")
        self.pair_group.set_visible(bool(pr))
        if pr:
            code = pr["code"]
            self.pair_name.set_label(pr["name"])
            self.pair_code.set_label(f"{code[:3]} {code[3:]}")
            if pr.get("accepted"):
                self.pair_hint.set_label(_("Confirm on the phone."))
                self.pair_ok.set_visible(False)
            else:
                self.pair_hint.set_label(_("Check that the same code shows on the phone."))
                self.pair_ok.set_visible(True)

        # Pareados
        for r in self.phone_rows:
            self.phones_group.remove(r)
        self.phone_rows = []
        phones = st.get("phones") or []
        if not phones:
            r = Adw.ActionRow(title=_("No paired phones."),
                              subtitle=_("In the phone app, tap Pair on this computer."))
            self.phones_group.add(r)
            self.phone_rows.append(r)
        for ph in phones:
            r = Adw.ActionRow(title=ph["name"])
            b = Gtk.Button(label=_("Forget"), valign=Gtk.Align.CENTER, css_classes=["flat"])
            b.connect("clicked", lambda _b, pid=ph["id"]: self.send({"cmd": "forget", "id": pid}))
            r.add_suffix(b)
            self.phones_group.add(r)
            self.phone_rows.append(r)

        # Verificações
        self.row_uinput.set_subtitle(_("Ready") if system.uinput_ok() else _("No permission to create the virtual mouse"))
        if not system.ufw_active():
            self.row_firewall.set_subtitle(_("No active firewall"))
        elif self._firewall_ok():
            self.row_firewall.set_subtitle(_("Wi-Fi allowed"))
        else:
            self.row_firewall.set_subtitle(_("ufw may be blocking Wi-Fi"))
        cable = st.get("cable") or {}
        if cable.get("ios"):
            self.row_cable.set_subtitle(_("iPad on the cable"))
        elif cable.get("ios_needs_trust"):
            self.row_cable.set_subtitle(_("On the iPad, tap Trust this computer"))
        elif cable.get("adb"):
            self.row_cable.set_subtitle(_("Phone on the cable, via adb"))
        elif cable.get("accessory"):
            self.row_cable.set_subtitle(_("Phone on the cable, accessory mode"))
        elif cable.get("permission_denied") or not system.usb_rule_installed():
            self.row_cable.set_subtitle(_("No permission to talk to the phone over USB"))
        else:
            self.row_cable.set_subtitle(_("No phone on the cable"))
        fixes = self._fixes()
        self.row_fix.set_visible(bool(fixes))
        if fixes and self.btn_fix.get_sensitive():
            names = {"udev": _("USB and uinput permissions"), "firewall": _("allow Wi-Fi in the firewall")}
            text = ", ".join(names[f] for f in fixes)
            self.row_fix.set_subtitle(_("{fixes}. Asks for the password once.", fixes=text[0].upper() + text[1:]))


class App(Adw.Application):
    def __init__(self):
        super().__init__(application_id="app.ratatoskr.Janela")
        self.win = None

    def do_startup(self):
        Adw.Application.do_startup(self)
        Adw.StyleManager.get_default().set_color_scheme(Adw.ColorScheme.FORCE_DARK)
        provider = Gtk.CssProvider()
        provider.load_from_string(CSS)
        # Acima do gtk.css do usuário (temas como o do matugen), para manter as cores do app.
        Gtk.StyleContext.add_provider_for_display(Gdk.Display.get_default(), provider,
                                                  Gtk.STYLE_PROVIDER_PRIORITY_USER + 1)

    def do_activate(self):
        if not self.win:
            self.win = Window(self)
        self.win.present()


def main():
    return App().run([])
