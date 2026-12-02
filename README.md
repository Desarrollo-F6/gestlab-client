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

# EJECUTABLE

El punto de entrada del jar es `com.f6.update.GestlabUpdater`, **no** `com.f6.Main`:
primero consulta si hay version nueva y recien entonces arranca la app.

```bash
./gradlew shadowJar
```

Eso genera **`build/libs/GestlabClient.jar`** (fat jar con todas las dependencias,
nombre fijo e independiente de la version). Ese es el archivo que se instala en
las PCs del laboratorio:

```bash
java -jar build/libs/GestlabClient.jar
```

En desarrollo, sin consultar GitHub:

```bash
./gradlew run    # arranca con -Dgestlab.update.disabled=true
```

Los tests: `./gradlew test`.

# ACTUALIZACIONES AUTOMATICAS (update4j)

Cada PC arranca leyendo el `config.xml` del ultimo Release de GitHub:

```
https://github.com/Desarrollo-F6/gestlab-client/releases/latest/download/config.xml
```

Ese `config.xml` declara el Adler32 y el tamanio de `GestlabClient.jar`. El
agente compara con lo que hay en `%LOCALAPPDATA%\GestlabClient`, baja **solo lo
que cambio** a un zip y lo instala despues: si la descarga se corta, los
archivos locales quedan intactos. Luego lanza `com.f6.Main` desde los archivos
ya actualizados.

**Nunca se queda muerto por una actualizacion:** sin red, sin release, con el
XML roto o con update4j caido, termina arrancando la version instalada.

`%LOCALAPPDATA%\GestlabClient` es el directorio de updates (por usuario, porque
Program Files no es escribible). Se puede cambiar con `-Dgestlab.home=<ruta>`.

El jar que quedo en `Program Files` es solo el **bootstrap**: no se actualiza a
si mismo, actualiza la copia de LOCALAPPDATA. Un cambio en el bootstrap (en
`GestlabUpdater`) requiere reinstalar el MSI.

## Publicar una version nueva

`version` en `build.gradle` y `Version` en `GenerarInstalador.wxs` deben ser
iguales y el tag debe ser `v<esa-version>`; el workflow lo verifica y falla si
hay desfase (si no, el `config.xml` apuntaria a una URL inexistente y las PCs
se quedarian sin actualizarse en silencio).

```bash
# 1. Bump de la version en build.gradle y en GenerarInstalador.wxs
./gradlew test shadowJar generarConfigUpdate4j    # 2. verificar en local

git commit -am "Bump a 1.2.0"
git tag v1.2.0                                     # 3. tag = v + build.gradle
git push origin main --tags                        # 4. dispara el Release
```

El workflow `.github/workflows/release.yml` compila, genera el `config.xml` y
publica el Release con los dos assets: `GestlabClient.jar` y `config.xml`.

# INSTALADOR

`GenerarInstalador.wxs` compila el MSI (WiX) tomando `build/libs/GestlabClient.jar`:

```bash
./gradlew shadowJar
candle GenerarInstalador.wxs
light GenerarInstalador.wixobj -out GestlabClient.msi
```
