# Trackpad

App Android que transforma o celular num trackpad Bluetooth. O celular se apresenta ao
computador como um mouse Bluetooth comum (perfil HID, API `BluetoothHidDevice`), então
não é preciso instalar nada no Windows nem no Linux.

- Android 9 ou mais novo, sempre na horizontal.
- Depende do fabricante deixar o `BluetoothHidDevice` ligado. A tela **Diagnóstico** diz
  se o seu celular permite.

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

Na primeira abertura o app pede as permissões de Bluetooth (dispositivos próximos) e de
notificação. A de notificação é opcional: sem ela o app funciona, só não mostra o aviso
de conexão.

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
sugestão "Hyprland" do app manda `Ctrl+Super+Direita` (três dedos para a esquerda) e
`Ctrl+Super+Esquerda` (três dedos para a direita). Para funcionarem, adicione no
`hyprland.conf`:

```ini
bind = SUPER CTRL, right, workspace, e+1
bind = SUPER CTRL, left, workspace, e-1
```

Para cima e para baixo ficam em "Nenhum"; escolha outro atalho no app e faça o `bind`
correspondente, se quiser.

## Ponteiro lento ou rolagem estranha no Linux

O app manda movimento relativo, como qualquer mouse. Quem decide a velocidade final é o
libinput (e o compositor).

**Ponteiro lento ou rápido demais**: ajuste primeiro a velocidade no app
(Configurações > Ponteiro). Se ainda estiver ruim, mude a aceleração do libinput só para
esse dispositivo. No Hyprland:

```sh
hyprctl devices     # o mouse aparece com o nome do celular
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
esquerda `Ctrl+Win+Direita` (área de trabalho seguinte), para a direita
`Ctrl+Win+Esquerda`. O perfil Linux tem sugestões para KDE, GNOME e Hyprland, e cada
direção pode ser trocada ou desligada.

## Organização do código

```
app/src/main/java/app/trackpad/
  core/            Kotlin puro, sem Android (testado em app/src/test)
    gesture/       reconhecimento de gestos, curva de aceleração, inércia
    hid/           descritor HID, montagem dos relatórios, agregador com taxa fixa
    shortcuts/     perfis e atalhos dos gestos de três dedos
    engine/        liga gestos, preferências e relatórios
  bt/              BluetoothHidDevice, serviço em primeiro plano, vibração
  data/            preferências (DataStore)
  ui/              telas em Compose
```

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
