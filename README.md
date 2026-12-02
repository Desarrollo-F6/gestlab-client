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

Para obtener el .jar y ejecutarlo en alguna pc, se debe:

1.- ir a Project Structure
2.- ir a Artifacts
3.- darle a el signo +, luego a JAR y luego en "From modules wih dependencies..."
4.- en Main Class seleccionar la clase principal (Al haber una sola se selecciona com.f6.Main), luego presionar "OK"
5.- ir a la pestaña de Gradle, task, shadow, ejecutar shadowajr, eso generara un jar que incluya todas las dependencias
6.- ir a la ubicacion del JAR (al ser un proyecto en Java Gradle, se debera de dirigirse a la ubicacion: build/libs), es el que al final tiene -all
7.- LISTO el ejecutable es Gestlab-Client.jar
