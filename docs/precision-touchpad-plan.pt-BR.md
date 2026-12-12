# Plano: modo touchpad nativo (Precision Touchpad)

[English](precision-touchpad-plan.md) · **Português**

Situação: não implementado. Este é o plano para uma versão futura.

## Objetivo

Hoje o app reconhece os gestos e manda ao computador o resultado (movimento, roda,
cliques, atalhos). No modo touchpad nativo, o app manda **os dedos** (posição de cada
contato) e o computador faz o resto, como num touchpad de notebook:

- **Windows**: vira um Precision Touchpad. Gestos nativos de três e quatro dedos,
  rolagem suave do sistema, configurações em Configurações > Touchpad.
- **Linux**: o `hid-multitouch` (Bluetooth) ou um dispositivo uinput multitoque (Wi-Fi)
  faz o libinput tratar como touchpad. Toque para clicar, rolagem e os gestos do
  Hyprland (`gestures { workspace_swipe }`) passam a funcionar sem atalho de teclado.

O modo atual continua existindo; o novo seria uma opção: "Gestos do app" ou
"Touchpad nativo".

## O que muda no descritor HID (Bluetooth)

Uma coleção nova, no lugar do mouse quando o modo estiver ligado:

- Usage Page Digitizer (0x0D), Usage Touch Pad (0x05), Collection Application.
- Até 5 coleções lógicas "Finger" (0x22), cada uma com: Confidence, Tip Switch,
  Contact Identifier, X e Y absolutos com unidade física (cm, expoente), para o sistema
  saber o tamanho real da área.
- Scan Time (0x56, em unidades de 100 µs), Contact Count (0x54), um botão (Button 1).
- Relatórios de feature que o Windows pede:
  - Device Capabilities: Contact Count Maximum (0x55) e Pad Type (0x59, "sem botão
    físico").
  - Bloco de certificação (página vendor 0xFF00, uso 0xC5, 256 bytes). O Windows lê
    esse bloco; sem ele o dispositivo pode cair no driver de mouse comum. Existe um
    bloco de exemplo público usado por projetos abertos; **a confirmar** se o Windows 11
    aceita esse bloco vindo de Bluetooth.
  - Input Mode (0x52), Collection Configuration: o Windows escreve 3 ("touchpad")
    por SET_REPORT; até lá o dispositivo deve se comportar como mouse.
  - Function Switch (0x57 superfície, 0x58 botão), também por SET_REPORT.

O app já responde GET_REPORT e SET_REPORT de feature (é como o multiplicador da roda
funciona hoje), então essa parte reaproveita a estrutura existente.

## O que muda no app

- Um caminho novo de toque que **não passa** pelo `GestureRecognizer`: cada quadro de
  toque vira um relatório com os contatos (id, posição, encostado ou não), na mesma
  taxa fixa do `ReportPump`.
- Conversão de dp para coordenadas lógicas com a área física real da tela
  (6,7" na horizontal ≈ 150 × 70 mm), para o sistema calcular velocidade certa.
- Zona morta nas bordas continua no app (marcando o contato com Confidence = 0, que
  é o jeito padrão de dizer "palma").
- Botões na tela: viram o botão do touchpad (Button 1); o direito vira "clique com
  dois dedos" do sistema.
- Vibração: só dá para vibrar no clique físico da tela; o app não sabe quando o
  sistema reconheceu um gesto.
- Configurações de velocidade, aceleração, rolagem e atalhos ficam desativadas nesse
  modo (quem decide é o sistema).

Banda: 5 contatos × ~6 bytes + cabeçalho ≈ 40 bytes por relatório; a 125 por segundo
são 5 KB/s, folgado para o Bluetooth.

## Wi-Fi no Linux (passo intermediário, mais fácil)

O Ratatoskr do computador pode criar um dispositivo uinput multitoque (`ABS_MT_SLOT`,
`ABS_MT_TRACKING_ID`, `ABS_MT_POSITION_X/Y`, `BTN_TOUCH`, `BTN_TOOL_FINGER` ...
`BTN_TOOL_QUINTTAP`, `INPUT_PROP_POINTER` e `INPUT_PROP_BUTTONPAD`). O libinput trata
isso como touchpad. É o jeito mais rápido de validar o caminho "mandar dedos" sem
depender do Windows nem do suporte HID do celular, e já dá os gestos nativos do
Hyprland.

## Etapas sugeridas

1. Wi-Fi + uinput multitoque no Linux (protocolo novo: pacote CONTACTS). Valida a
   conversão de coordenadas e a sensação no Hyprland.
2. Descritor PTP no Bluetooth, testado primeiro no Linux (`hid-multitouch`,
   `libinput debug-events`, `hid-decode` do pacote hid-tools).
3. Teste no Windows: aparece em Configurações > Touchpad? Gestos de três dedos
   funcionam? Se o bloco de certificação for recusado, avaliar o comportamento sem ele.
4. Opção na interface e na tela de Diagnóstico ("Modo touchpad: ativo / o computador
   não ativou").

## Riscos

- Windows recusar o dispositivo como Precision Touchpad (bloco de certificação ou
  algum relatório de feature fora do esperado). Só se descobre testando.
- Alguns celulares podem limitar o tamanho do descritor ou a taxa do `sendReport`.
- Mudar de modo exige registrar o app HID de novo; o computador pode precisar
  reconectar.
