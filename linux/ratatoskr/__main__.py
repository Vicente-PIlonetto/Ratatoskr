import argparse
import sys

from . import __version__


def main(argv=None):
    ap = argparse.ArgumentParser(prog="ratatoskr", description="Trackpad do celular (cabo USB e Wi-Fi).")
    ap.add_argument("--version", action="version", version=__version__)
    ap.add_argument("--config", default=None)
    sub = ap.add_subparsers(dest="cmd")
    run = sub.add_parser("run", help="serviço (o systemd usa este)")
    run.add_argument("--port", type=int, default=None)
    run.add_argument("--cable-port", type=int, default=None)
    run.add_argument("--dry-run", action="store_true", help="não cria dispositivos; só imprime os eventos")
    run.add_argument("--auto-accept-pairing", action="store_true", help=argparse.SUPPRESS)
    run.add_argument("--no-gui", action="store_true", help=argparse.SUPPRESS)
    run.add_argument("--no-usb", action="store_true", help=argparse.SUPPRESS)
    run.add_argument("--no-control", action="store_true", help=argparse.SUPPRESS)
    sub.add_parser("gui", help="abre a janela")
    sub.add_parser("fix", help="aplica as correções do sistema que faltam (pede a senha)")
    args = ap.parse_args(argv)

    if args.cmd in (None, "gui"):
        from .gui import main as gui_main
        return gui_main()

    from . import protocol, system
    from .config import Config
    config = Config(args.config)

    if args.cmd == "fix":
        fixes = system.needed_fixes(bool(config.get("firewall_confirmed") or config.get("seen_remote_udp")))
        ok = system.run_root_fix(fixes)
        if ok and "firewall" in fixes:
            config.set("firewall_confirmed", True)
        print("Nada a corrigir." if not fixes else ("Corrigido." if ok else "Não foi possível corrigir."))
        return 0 if ok else 1

    from .daemon import Daemon
    from .uinput import Output
    try:
        out = Output(dry_run=args.dry_run)
    except PermissionError:
        print("Sem permissão para /dev/uinput. Abra a janela do Ratatoskr e use Corrigir.", file=sys.stderr)
        return 2
    except FileNotFoundError:
        print("/dev/uinput não existe. Abra a janela do Ratatoskr e use Corrigir.", file=sys.stderr)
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
