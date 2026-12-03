# gestlab-client
Software que se ejecutara en cada equipo de los laboratorios de computacion


# EVENTOS DEL SOCKET

El agente se conecta al servidor notilab y escucha estos eventos
(definidos en `com.f6.socket.SocketHandlers`, con el mismo nombre que los
que emite `notilab/src/computer-orders/computerOrder.gateway.ts`):

| Evento recibido | Accion |
|---|---|
| `pcApagadoObjetivo` | `shutdown /s /f /t 0` |
| `pcReinicioObjetivo` | `shutdown /r /f /t 0` |
| `pcBloqueoObjetivo` | `rundll32.exe user32.dll,LockWorkStation` |
| `pcComandoObjetivo` | `powershell.exe -NoProfile -NonInteractive -Command <content>` |
| `pcMensajeObjetivo` | `message-notilab.exe message <content>` (popup) |
| `pcSystemInfoObjetivo` | **EyeSpy**: recopila la ficha tecnica del equipo |
| `pcPeripheralMonitorObjetivo` | **Peripheral**: arranca/detiene el monitoreo de teclado y mouse |

Y emite:

| Evento enviado | Cuándo |
|---|---|
| `pcCheck` | al conectarse, con `{origen: <hostname>}` |
| `pcSystemInfoResponse` | respuesta a `pcSystemInfoObjetivo` (`{pcName, ok, ...}`) |
| `pcPeripheralAlert` | cuando falta el teclado o el mouse (`{origen, estado, faltante, ...}`) |

**Payload:** todos los eventos hacia la PC viajan como **string plano**
(`SocketHandlers.firstString`); la orden de monitoreo va serializada
(`'{"action":"start","intervalMs":5000}'`).

El monitoreo de perifericos arranca **solo al conectar** (cada 5 s) y se detiene
al desconectar.

`pcSystemInfoObjetivo` ademas lleva el **modo** serializado en su payload:

| Payload | Resultado |
|---|---|
| `'{"modo":"ficha"}'` (1 sola PC pedida) | **No abre ventana**: devuelve la ficha completa por `pcSystemInfoResponse` |
| `'{"modo":"ventana"}'` (2 o mas PCs pedidas) | Abre la ventana Swing en cada PC y responde solo un acuse (sin ficha) |

# REQUISITOS

* **Java 17 o superior** en la PC del laboratorio. El bytecode esta en 17 y
  update4j no arranca en Java 8.
* El instalador por defecto lanza `[System64Folder]javaw.exe`. Si Java esta en
  otro sitio se puede indicar al instalar:

```
msiexec /i GestlabClient-1.1.0.msi JAVAW="C:\Program Files\Eclipse Adoptium\jdk-17.0.13.11-hotspot\bin\javaw.exe"
```

# CONSTRUIR

```
.\gradlew.bat build                  # compila +131 tests
.\gradlew.bat shadowJar              # build\libs\GestlabClient.jar
.\gradlew.bat generarConfigUpdate4j  # build\config.xml
```

El nombre del fat jar es **fijo** (`GestlabClient.jar`) y no depende de la
version: lo fija `shadowJar` en `build.gradle` para que ni el instalador ni el
`config.xml` de update4j se rompan al publicar una version nueva.

La version unica vive en el archivo `VERSION`; `build.gradle`, el workflow de
release y el `GenerarInstalador.wxs` se validan entre si antes de publicar.

# AUTO-ACTUALIZACION (update4j)

El `Main-Class` del jar **no** es `com.f6.Main` sino `com.f6.update.GestlabUpdater`,
que hace de bootstrap de update4j:

1. Lee el `config.xml` de la ultima version publicada desde la URL fija
   `https://github.com/Desarrollo-F6/gestlab-client/releases/latest/download/config.xml`.
2. Compara el **Adler32** de cada archivo con el local y baja **unicamente lo que
   cambio** hacia `%LOCALAPPDATA%\GestlabClient` (no a `Program Files`, que no es
   escribible): primero a un zip y despues lo instala, de modo que si la descarga
   se corta los archivos locales quedan intactos.
3. Lanza `com.f6.Main` desde los archivos ya actualizados.

Si el archivo local todavia no existe lo **siembra** desde el jar instalado, asi
que la primera instalacion no se descarga 30 MB: solo se descarga cuando el
checksum del release es distinto.

**Cualquier fallo** (sin red, sin release, XML roto, update4j caido) termina
arrancando la version instalada: el agente nunca se queda muerto por culpa de
una actualizacion. Para apagarlo en desarrollo o CI: `-Dgestlab.update.disabled=true`
(lo pone `gradlew run`).

### Publicar una version

1. Subir la version en `VERSION` **y** en `GenerarInstalador.wxs` (`Version=`).
2. Etiquetar y subir la etiqueta:

```
git tag v1.1.0
git push origin v1.1.0
```

3. El workflow `.github/workflows/release.yml` verifica que la etiqueta,
   `VERSION` y el `.wxs` digan lo mismo, compila, testea, genera
   `GestlabClient.jar`, `config.xml` y el `.msi`, y los publica **juntos en el
   mismo Release**. Eso es obligatorio: el `config.xml` lleva el checksum del
   jar, asi que tiene que vivir en el release del que calculo ese checksum.

Tambien hay `.github/workflows/ci.yml`, que compila y testea en cada push y
en cada pull request.

# INSTALADOR (.msi)

Se puede generar a mano desde la raiz del proyecto (requiere **WiX 3.11.2**,
el CI lo descarga solo):

```
candle.exe -nologo -arch x64 GenerarInstalador.wxs -out build\instalador.wixobj
light.exe  -nologo build\instalador.wixobj -out build\GestlabClient-1.1.0.msi
```

Ojo con el namespace del `.wxs`: tiene que ser
`http://schemas.microsoft.com/wix/2006/wi`; WiX lo rechaza con `CNDL0199`.

El MSI es **perMachine** e instala en `C:\Program Files\GestlabClient`, deja:

* acceso directo en el **Escritorio de todos los usuarios**,
* acceso directo en el **Menu Inicio de todos los usuarios**,
* arranque automatico en `HKLM\Software\Microsoft\Windows\CurrentVersion\Run`.

Los accesos van a las carpetas `Common*` (y no a `DesktopFolder`/`ProgramMenuFolder`)
precisamente porque la instalacion es perMachine: con las carpetas por usuario solo
los veria el administrador que instalo, y en un laboratorio los tienen que ver todos.
