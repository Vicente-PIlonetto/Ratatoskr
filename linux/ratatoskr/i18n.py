"""Interface in English, with a Portuguese translation picked from the session language."""
import os

PT = {
    "Pairing request": "Pedido de pareamento",
    "Codes match": "Os códigos são iguais",
    "Cancel": "Cancelar",
    "Status": "Estado",
    "Service": "Serviço",
    "Start": "Iniciar",
    "Phone": "Celular",
    "Paired phones": "Celulares pareados",
    "Checks": "Verificações",
    "Virtual mouse (uinput)": "Mouse virtual (uinput)",
    "Firewall": "Firewall",
    "USB cable": "Cabo USB",
    "Pending fixes": "Correções pendentes",
    "Fix": "Corrigir",
    "Waiting for the password.": "Aguardando a senha.",
    "Could not fix.": "Não foi possível corrigir.",
    "Running as \"{name}\"": "Rodando como \"{name}\"",
    "Stopped": "Parado",
    "{phone}, via {via}": "{phone}, por {via}",
    "None connected": "Nenhum conectado",
    "Confirm on the phone.": "Confirme no celular.",
    "Check that the same code shows on the phone.": "Confira se o mesmo código aparece no celular.",
    "No paired phones.": "Nenhum celular pareado.",
    "In the phone app, tap Pair on this computer.": "No app do celular, toque em Parear neste computador.",
    "Forget": "Esquecer",
    "Ready": "Pronto",
    "No permission to create the virtual mouse": "Sem permissão para criar o mouse virtual",
    "No active firewall": "Nenhum firewall ativo",
    "Wi-Fi allowed": "Wi-Fi liberado",
    "ufw may be blocking Wi-Fi": "O ufw pode estar bloqueando o Wi-Fi",
    "Phone on the cable, via adb": "Celular no cabo, por adb",
    "Phone on the cable, accessory mode": "Celular no cabo, modo acessório",
    "No permission to talk to the phone over USB": "Sem permissão para falar com o celular pelo USB",
    "No phone on the cable": "Nenhum celular no cabo",
    "USB and uinput permissions": "Permissões de USB e uinput",
    "allow Wi-Fi in the firewall": "liberar o Wi-Fi no firewall",
    "{fixes}. Asks for the password once.": "{fixes}. Pede a senha uma vez.",
    "cable (adb)": "cabo (adb)",
    "cable (accessory)": "cabo (modo acessório)",
    "cable (iPad)": "cabo (iPad)",
    "iPad on the cable": "iPad no cabo",
    "On the iPad, tap Trust this computer": "No iPad, toque em Confiar neste computador",
    "Nothing to fix.": "Nada a corrigir.",
    "Fixed.": "Corrigido.",
    "No permission for /dev/uinput. Open the Ratatoskr window and use Fix.":
        "Sem permissão para /dev/uinput. Abra a janela do Ratatoskr e use Corrigir.",
    "/dev/uinput does not exist. Open the Ratatoskr window and use Fix.":
        "/dev/uinput não existe. Abra a janela do Ratatoskr e use Corrigir.",
    "Phone trackpad (USB cable and Wi-Fi).": "Trackpad do celular (cabo USB e Wi-Fi).",
}


def _language():
    for var in ("LANGUAGE", "LC_ALL", "LC_MESSAGES", "LANG"):
        value = os.environ.get(var)
        if value:
            return value.split(":")[0]
    return ""


_portuguese = _language().lower().startswith("pt")


def _(text, **kw):
    out = PT.get(text, text) if _portuguese else text
    return out.format(**kw) if kw else out
