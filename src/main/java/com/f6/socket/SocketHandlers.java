package com.f6.socket;

import java.io.IOException;

import org.json.JSONObject;
import org.tinylog.Logger;

import com.f6.functions.Functions;
import com.f6.peripheral.PeripheralMonitor;

import io.socket.client.Socket;

/** Registra los listeners de eventos del servidor Notilab. */
public class SocketHandlers {

    static final String EVT_PC_CHECK = "pcCheck";
    static final String EVT_APAGADO = "pcApagadoObjetivo";
    static final String EVT_REINICIO = "pcReinicioObjetivo";
    static final String EVT_BLOQUEO = "pcBloqueoObjetivo";
    static final String EVT_COMANDO = "pcComandoObjetivo";
    static final String EVT_MENSAJE = "pcMensajeObjetivo";

    // EyeSpy: Notilab pide la informacion del equipo y aqui se decide si la
    // ficha vuelve entera al front o se pinta en una ventana de la propia PC.
    static final String EVT_INFO_SOLICITUD = "pcSystemInfoObjetivo";
    static final String EVT_INFO_RESPUESTA = "pcSystemInfoResponse";

    /** Un solo equipo pedido: el JSON completo viaja al front. */
    static final String MODO_FICHA = "ficha";
    /** Varios equipos: cada PC se la pinta en su propia pantalla. */
    static final String MODO_VENTANA = "ventana";

    // Peripheral: orden de monitoreo hacia abajo, alerta hacia arriba.
    static final String EVT_PERIFERICOS_ORDEN = "pcPeripheralMonitorObjetivo";
    static final String EVT_PERIFERICOS_ALERTA = "pcPeripheralAlert";

    private final Functions functions;
    private final String machineName;

    public SocketHandlers(Functions functions, String machineName) {
        this.functions = functions;
        this.machineName = machineName;
    }

    public void register(Socket socket) {
        socket.on(Socket.EVENT_CONNECT, args -> {
            Logger.info("Conectado al servidor ws, enviando {}", EVT_PC_CHECK);
            JSONObject data = new JSONObject();
            data.put("origen", machineName);
            socket.emit(EVT_PC_CHECK, data);
            arrancarMonitoreoPerifericos(socket);
        });
        socket.on(Socket.EVENT_DISCONNECT, args -> {
            Logger.warn("Desconectado del servidor ws");
            // Mientras no haya conexion las alertas se acumularian en el
            // buffer de socket.io-client y se dispararian todas juntas al
            // reconectar; ademas no hay a quien avisar.
            functions.detenerMonitoreoPerifericos();
        });

        socket.on(EVT_APAGADO, args -> runSafely(EVT_APAGADO, functions::apagarComputadora));
        socket.on(EVT_REINICIO, args -> runSafely(EVT_REINICIO, functions::reiniciarComputadora));
        socket.on(EVT_BLOQUEO, args -> runSafely(EVT_BLOQUEO, functions::bloquearComputadora));
        socket.on(EVT_COMANDO, args -> runSafely(EVT_COMANDO,
                () -> functions.ejecutarComandoPowershell(firstString(args))));

        socket.on(EVT_MENSAJE, args -> runSafely(EVT_MENSAJE,
                () -> functions.mensajeNotilab(firstString(args))));

        // EyeSpy: siempre se contesta, aunque falle, para que el front no se
        // quede esperando una respuesta que nunca llega.
        socket.on(EVT_INFO_SOLICITUD, args -> atenderSolicitud(socket, args));

        socket.on(EVT_PERIFERICOS_ORDEN, args -> runSafely(EVT_PERIFERICOS_ORDEN,
                () -> functions.configurarMonitoreoPerifericos(firstString(args),
                        alertaPerifericos(socket))));
    }

    /**
     * Notilab avisa como se quiere la ficha:
     *
     * <ul>
     *   <li>{@code {"modo":"ficha"}} — un solo equipo pedido: el JSON entero
     *       vuelve al front y no se abre nada.</li>
     *   <li>{@code {"modo":"ventana"}} — varios equipos: cada PC se la pinta
     *       en su propia pantalla y al front solo va el acuse.</li>
     * </ul>
     *
     * Sin payload (o con uno ilegible) se usa {@code ficha}, que es el
     * comportamiento original: asi un agente nuevo sigue funcionando contra
     * un servidor que aun no manda el modo.
     */
    private void atenderSolicitud(Socket socket, Object[] args) {
        if (MODO_VENTANA.equals(modoDe(args))) {
            recopilarYAbrirVentana(socket);
        } else {
            recopilarYResponder(socket);
        }
    }

    /** Lee el modo del payload; cualquier cosa rara cae en "ficha". */
    static String modoDe(Object[] args) {
        if (args == null || args.length == 0 || args[0] == null) {
            return MODO_FICHA;
        }
        try {
            JSONObject pedido = args[0] instanceof JSONObject
                    ? (JSONObject) args[0]
                    : new JSONObject(String.valueOf(args[0]));
            return MODO_VENTANA.equals(pedido.optString("modo", MODO_FICHA))
                    ? MODO_VENTANA
                    : MODO_FICHA;
        } catch (RuntimeException e) {
            Logger.warn("Payload ilegible en {}: se usa el modo {}",
                    EVT_INFO_SOLICITUD, MODO_FICHA);
            return MODO_FICHA;
        }
    }

    /**
     * Modo "ficha": la PC manda el JSON completo al front, que es lo que
     * pide el navegador cuando selecciona UN solo equipo.
     */
    private void recopilarYResponder(Socket socket) {
        JSONObject respuesta = new JSONObject();
        respuesta.put("pcName", machineName);
        try {
            JSONObject info = functions.informacionDelSistema(machineName);
            if (info == null) {
                throw new IOException("informacionDelSistema devolvio null");
            }
            info.put("pcName", machineName);
            info.put("ok", true);
            socket.emit(EVT_INFO_RESPUESTA, info);
        } catch (IOException | RuntimeException e) {
            Logger.error(e, "No se pudo recopilar la informacion del sistema");
            respuesta.put("ok", false);
            respuesta.put("message",
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            socket.emit(EVT_INFO_RESPUESTA, respuesta);
        }
    }

    /**
     * Modo "ventana": la ficha se pinta en la <b>propia PC</b> y al servidor
     * solo se le devuelve el acuse de que la ventana se abrio (o el motivo
     * por el que no).
     */
    private void recopilarYAbrirVentana(Socket socket) {
        JSONObject respuesta = new JSONObject();
        respuesta.put("pcName", machineName);
        try {
            JSONObject info = functions.informacionDelSistema(machineName);
            if (info == null) {
                throw new IOException("informacionDelSistema devolvio null");
            }
            // Se abre primero: si la ventana no se puede abrir, el acuse lo dice.
            functions.mostrarInformacionDelSistema(machineName, info);
            respuesta.put("ok", true);
            respuesta.put("message", "Se abrio la ventana con la informacion del equipo");
            socket.emit(EVT_INFO_RESPUESTA, respuesta);
        } catch (IOException | RuntimeException e) {
            Logger.error(e, "No se pudo recopilar la informacion del sistema");
            respuesta.put("ok", false);
            respuesta.put("message",
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            socket.emit(EVT_INFO_RESPUESTA, respuesta);
        }
    }

    /**
     * El monitoreo de perifericos arranca solo al conectar: es la unica forma
     * de que una PC avise por su cuenta si alguien desconecta el mouse.
     */
    private void arrancarMonitoreoPerifericos(Socket socket) {
        try {
            functions.configurarMonitoreoPerifericos(null, alertaPerifericos(socket));
        } catch (IOException | RuntimeException e) {
            Logger.error(e, "No se pudo iniciar el monitoreo de perifericos");
        }
    }

    /** La alerta siempre lleva el nombre del equipo para que el front la enrute. */
    private PeripheralMonitor.Listener alertaPerifericos(Socket socket) {
        return alerta -> {
            alerta.put("origen", machineName);
            socket.emit(EVT_PERIFERICOS_ALERTA, alerta);
        };
    }

    private static String firstString(Object[] args) {
        return args.length > 0 && args[0] instanceof String ? (String) args[0] : null;
    }

    private static void runSafely(String event, IoAction action) {
        try {
            action.run();
        } catch (IOException | RuntimeException e) {
            Logger.error(e, "Error procesando evento {}", event);
        }
    }

    @FunctionalInterface
    interface IoAction {
        void run() throws IOException;
    }
}
