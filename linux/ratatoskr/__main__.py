import argparse
import sys

from . import __version__
from .i18n import _


def main(argv=None):
    ap = argparse.ArgumentParser(prog="ratatoskr", description=_("Phone trackpad (USB cable and Wi-Fi)."))
    ap.add_argument("--version", action="version", version=__version__)
    ap.add_argument("--config", default=None)
    sub = ap.add_subparsers(dest="cmd")
    run = sub.add_parser("run", help="service (systemd runs this)")
    run.add_argument("--port", type=int, default=None)
    run.add_argument("--cable-port", type=int, default=None)
    run.add_argument("--dry-run", action="store_true", help="do not create devices; only print the events")
    run.add_argument("--auto-accept-pairing", action="store_true", help=argparse.SUPPRESS)
    run.add_argument("--no-gui", action="store_true", help=argparse.SUPPRESS)
    run.add_argument("--no-usb", action="store_true", help=argparse.SUPPRESS)
    run.add_argument("--no-control", action="store_true", help=argparse.SUPPRESS)
    run.add_argument("--no-mdns", action="store_true", help=argparse.SUPPRESS)
    sub.add_parser("gui", help="open the window")
    sub.add_parser("fix", help="apply missing system fixes (asks for the password)")
    args = ap.parse_args(argv)

    if args.cmd in (None, "gui"):
        from .gui import main as gui_main
        return gui_main()

    from . import protocol, system
    from .config import Config
    config = Config(args.config)

    if args.cmd == "fix":
        fixes = system.needed_fixes(system.firewall_ok(config))
        ok = system.run_root_fix(fixes)
        if ok and "firewall" in fixes:
            config.set("firewall_confirmed", True)
            config.set("firewall_mdns", True)
        print(_("Nothing to fix.") if not fixes else (_("Fixed.") if ok else _("Could not fix.")))
        return 0 if ok else 1

    from .daemon import Daemon
    from .uinput import Output
    try:
        out = Output(dry_run=args.dry_run)
    except PermissionError:
        print(_("No permission for /dev/uinput. Open the Ratatoskr window and use Fix."), file=sys.stderr)
        return 2
    except FileNotFoundError:
        print(_("/dev/uinput does not exist. Open the Ratatoskr window and use Fix."), file=sys.stderr)
        return 2
    d = Daemon(
        config, out,
        port=args.port or protocol.DATA_PORT,
        cable_port=args.cable_port or protocol.CABLE_PORT,
        log=lambda m: print(m, flush=True),
        auto_accept=args.auto_accept_pairing,
        spawn_gui=not args.no_gui,
        usb=not args.no_usb,
        control=not args.no_control,
        mdns=not args.no_mdns,
    )
    try:
        d.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        out.close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
