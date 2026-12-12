# Ratatoskr

[English](README.md) · **Português**

App Android que transforma o celular num trackpad para o computador. Três caminhos, nesta
ordem de preferência, trocando sozinho quando um aparece ou cai:

1. **Cabo USB**: o mais rápido. Precisa do Ratatoskr instalado no computador (Linux).
2. **Bluetooth**: o celular vira um mouse Bluetooth comum (perfil HID, API
   `BluetoothHidDevice`); não precisa instalar nada no Windows nem no Linux.
3. **Wi-Fi**: pela rede local ou pelo Tailscale, também com o Ratatoskr no computador.

No computador, o Ratatoskr cria um mouse e um teclado virtuais pelo uinput e tem uma
janela com o estado, o pareamento e o que falta configurar.

- Android 9 ou mais novo, sempre na horizontal.
- O Bluetooth depende do fabricante deixar o `BluetoothHidDevice` ligado. A tela
  **Diagnóstico** diz se o seu celular permite.
- O app e a janela do Linux seguem o idioma do sistema: inglês ou português.

<p>
  <img src="docs/prints/pt-BR/celular-trackpad.png" width="49%" alt="Trackpad no celular, conectado por cabo">
  <img src="docs/prints/pt-BR/celular-configuracoes.png" width="49%" alt="Configurações do ponteiro no celular">
</p>
<p>
  <img src="docs/prints/pt-BR/pc-janela.png" width="49%" alt="Janela do Ratatoskr no Linux">
  <img src="docs/prints/pt-BR/pc-pareamento.png" width="49%" alt="Pedido de pareamento na janela do Ratatoskr">
</p>

## Compilar

Precisa do JDK 17+ e do Android SDK (platform 36). O caminho do SDK fica em
`local.properties` (`sdk.dir=...`).

```sh
./gradlew assembleDebug          # APK de teste
./gradlew assembleRelease        # APK otimizado (R8), assinado com a chave de debug
./gradlew testDebugUnitTest      # testes unitários
```

Os APKs ficam em `app/build/outputs/apk/debug/` e `app/build/outputs/apk/release/`.
A versão de release é bem mais fluida que a de debug.

## Instalar

Com o celular no cabo e a depuração USB ligada:

```sh
adb install -r app/build/outputs/apk/release/app-release.apk
```

O pacote é `app.ratatoskr`. Quem tinha a versão antiga (`app.trackpad`) pode remover:

```sh
adb uninstall app.trackpad
```

Na primeira abertura o app pede as permissões de Bluetooth (dispositivos próximos) e de
notificação. A de notificação é opcional: sem ela o app funciona, só não mostra o aviso
de conexão.

## Ratatoskr no computador (Linux)

```sh
./linux/install.sh
```

Instala o programa em `~/.local/share/ratatoskr`, o comando `~/.local/bin/ratatoskr`, o
serviço do usuário `ratatoskr` (systemd) e o atalho **Ratatoskr** no menu de apps.
Remove a versão antiga (`trackpad-helper`) e mantém os celulares já pareados.

O que precisa de administrador é feito de uma vez, com uma janela de senha (pkexec),
e só se faltar:

- regra do udev para o seu usuário usar o `/dev/uinput` e os celulares no USB;
- carregar o módulo `uinput` na inicialização;
- com o ufw ativo, liberar a porta UDP 47822 só para a rede local e o `tailscale0`.

A janela do Ratatoskr mostra essas verificações e tem o botão **Corrigir**. Ela também
abre sozinha quando um celular pede pareamento.

### Cabo

Ligue o celular no USB com o app aberto. Duas formas, escolhidas sozinhas:

- **Depuração USB autorizada**: o Ratatoskr usa `adb reverse` (TCP 47824). Não muda
  nada no modo USB do celular. Ele procura o `adb` no PATH e em `~/android-sdk`.
- **Sem depuração**: o Ratatoskr põe o celular em modo acessório USB (Android Open
  Accessory). O Android pergunta se quer abrir o Ratatoskr; marque para sempre.

### Parear

1. No celular: o computador aparece na lista como "não pareado" (pelo cabo ou pela
   rede). Toque em **Parear**.
2. A janela do Ratatoskr abre no computador com um código de 6 dígitos. Se for igual ao
   do celular, clique em **Os códigos são iguais** e toque no mesmo botão no celular.

O pareamento usa troca de chaves Diffie-Hellman; o código confirma que ninguém no
meio trocou as chaves. Depois disso, todo pacote vai assinado (HMAC-SHA256) e com
número de sequência, então outra pessoa na rede não consegue mexer no seu mouse nem
repetir pacotes gravados. O conteúdo não é criptografado (são movimentos de mouse e
alguns atalhos).

O computador informa o endereço Bluetooth dele, então o app junta cabo, Bluetooth e
Wi-Fi do mesmo PC numa linha só, e o perfil de atalhos vale para os três.

### Como funciona

O app faz os gestos igual ao modo Bluetooth e manda os mesmos relatórios HID: por UDP
no Wi-Fi, com 2 bytes de tamanho na frente no cabo. O programa traduz para eventos do
Linux, com rolagem em alta resolução (`REL_WHEEL_HI_RES`). No Wi-Fi, mudanças de botão
e de tecla vão duplicadas; em todos os caminhos o app manda o estado atual uma vez por
segundo, então um pacote perdido não deixa botão preso. Se o celular some por 5
segundos, o programa solta tudo.

```sh
systemctl --user status ratatoskr
journalctl --user -u ratatoskr -f
```

No Hyprland, os dispositivos aparecem em `hyprctl devices` como `ratatoskr-mouse` e
`ratatoskr-keyboard`; dá para ajustar só eles num bloco `device { ... }` (veja abaixo).

O plano para um modo "touchpad nativo" (gestos do próprio sistema) está em
`docs/precision-touchpad-plan.pt-BR.md`.

## Parear no Windows

1. No celular: abra o app e toque em **Parear novo computador**. Aceite deixar o celular
   visível (2 minutos).
2. No Windows: Configurações > Bluetooth e dispositivos > Adicionar dispositivo > Bluetooth.
3. Escolha o celular (aparece com o nome do celular), confirme o código nos dois lados.
4. O app conecta sozinho logo depois do pareamento. Se não conectar, toque em **Conectar**
   na lista.
5. Na lista, escolha o perfil **Windows** para esse computador (muda os atalhos dos
   gestos de três dedos).

## Parear no Arch Linux

Instale e ligue o bluez:

```sh
sudo pacman -S bluez bluez-utils
sudo systemctl enable --now bluetooth
```

No celular, toque em **Parear novo computador**. No computador:

```sh
bluetoothctl
[bluetooth]# power on
[bluetooth]# agent on
[bluetooth]# default-agent
[bluetooth]# scan on
# espere aparecer o celular: Device XX:XX:XX:XX:XX:XX Nome-do-celular
[bluetooth]# pair XX:XX:XX:XX:XX:XX
[bluetooth]# trust XX:XX:XX:XX:XX:XX
[bluetooth]# connect XX:XX:XX:XX:XX:XX
[bluetooth]# scan off
```

O `trust` é importante: sem ele o bluez pode recusar a reconexão automática que o app
faz quando abre.

Depois disso, basta abrir o app: ele reconecta ao último computador.

### Atalhos no Hyprland

O Hyprland não tem atalhos padrão para trocar de área de trabalho pelo teclado. A
sugestão "Hyprland" do app manda `Ctrl+Super+→` (três dedos para a esquerda) e
`Ctrl+Super+←` (três dedos para a direita). Para funcionarem, adicione no
`hyprland.conf`:

```ini
bind = SUPER CTRL, right, workspace, e+1
bind = SUPER CTRL, left, workspace, e-1
```

Para cima e para baixo ficam vazios; escolha outro atalho no app e faça o `bind`
correspondente, se quiser.

## Ponteiro lento ou rolagem estranha no Linux

O app manda movimento relativo, como qualquer mouse (nos dois modos). Quem decide a
velocidade final é o libinput (e o compositor).

**Ponteiro lento ou rápido demais**: ajuste primeiro a velocidade no app
(Configurações > Ponteiro). Se ainda estiver ruim, mude a aceleração do libinput só para
esse dispositivo. No Hyprland:

```sh
hyprctl devices     # Bluetooth: nome do celular; cabo e Wi-Fi: ratatoskr-mouse
```

```ini
device {
    name = nome-do-dispositivo-que-apareceu-no-hyprctl
    sensitivity = 0.0
    accel_profile = flat
}
```

Com `accel_profile = flat`, a aceleração fica só a do app, que é a curva ajustável.

**Rolagem aos saltos**: o app usa o Resolution Multiplier para rolagem suave (kernel 5.0
ou mais novo). Confira em Diagnóstico > "Rolagem suave". Se aparecer "Inativa", o
computador não ativou o multiplicador e a rolagem vai em degraus inteiros. Para ver o que
chega:

```sh
sudo libinput debug-events
```

Com a rolagem suave ativa, os eventos `POINTER_SCROLL_WHEEL` chegam em frações de
degrau. Sem ela, cada evento é um degrau inteiro (15 graus).

**Rolagem invertida ou dupla inversão**: a rolagem natural é feita no app (Configurações >
Rolagem). Deixe a opção `natural_scroll` do compositor desligada para esse dispositivo,
senão as duas inversões se anulam.

## Gestos

| Gesto | Ação |
| --- | --- |
| Um dedo arrastando | Move o ponteiro |
| Toque com um dedo | Clique esquerdo |
| Toque com dois dedos | Clique direito |
| Toque com três dedos | Clique do meio |
| Toque duplo e segura | Arrasta (segura o botão esquerdo até soltar) |
| Dois dedos arrastando | Rolagem vertical e horizontal, com inércia |
| Pinça | Zoom (Ctrl + roda) |
| Três dedos para cima, baixo, esquerda, direita | Atalhos do perfil |
| Segurar um botão da tela e arrastar com outro dedo | Arrastar e soltar |

Atalhos padrão do perfil Windows: para cima `Win+Tab`, para baixo `Win+D`, para a
esquerda `Ctrl+Win+→` (área de trabalho seguinte), para a direita
`Ctrl+Win+←`. O perfil Linux tem sugestões para KDE, GNOME e Hyprland, e cada
direção pode ser trocada ou desligada.

## Organização do código

```
app/src/main/java/app/ratatoskr/
  core/            Kotlin puro, sem Android (testado em app/src/test)
    gesture/       reconhecimento de gestos, curva de aceleração, inércia
    hid/           descritor HID, montagem dos relatórios, agregador com taxa fixa
    shortcuts/     perfis e atalhos dos gestos de três dedos
    engine/        liga gestos, preferências e relatórios
    net/           protocolo: pareamento, pacotes, cliente, transportes UDP e cabo
  bt/              BluetoothHidDevice, envio em taxa fixa, serviço, vibração
  net/             cabo e Wi-Fi: descoberta, pareamento e sessão no Android
  data/            preferências (DataStore)
  ui/              telas em Compose
app/src/main/res/  values/ em inglês, values-pt/ em português
linux/ratatoskr/   programa do computador (Python; a janela usa GTK 4 e libadwaita)
linux/             serviço, atalho e instalador
docs/              planos para versões futuras
```

O teste `NetEndToEndTest` roda o Ratatoskr do computador de verdade (em `--dry-run`) e
conversa com ele pelo cliente Kotlin, no Wi-Fi e no cabo: pareamento, conexão,
relatórios, ping e saída.

## Descritor HID

- Relatório 1, mouse: 3 botões, X/Y relativos de 16 bits, roda vertical (Wheel) e
  horizontal (AC Pan), cada uma com Resolution Multiplier (feature, 1 a 12).
- Relatório 2, teclado: modificadores + 6 teclas, usado só pelos atalhos.

Os relatórios saem de uma thread própria numa taxa fixa (100 por segundo por padrão,
ajustável em Avançado). O movimento é acumulado entre um envio e outro, e cliques e
teclas vão numa fila ordenada para que pressionar e soltar nunca caiam no mesmo
relatório.

A fonte Inter está em `app/src/main/res/font` sob a SIL Open Font License
(`INTER-LICENSE.txt`).
