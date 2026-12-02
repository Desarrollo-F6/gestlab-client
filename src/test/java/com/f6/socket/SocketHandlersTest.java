package com.f6.socket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.f6.functions.Functions;
import com.f6.peripheral.PeripheralMonitor;

import io.socket.client.Socket;
import io.socket.emitter.Emitter;

@ExtendWith(MockitoExtension.class)
class SocketHandlersTest {

    @Mock
    private Socket socket;
    @Mock
    private Functions functions;

    private final Map<String, Emitter.Listener> listeners = new HashMap<>();

    @BeforeEach
    void setUp() {
        when(socket.on(any(String.class), any(Emitter.Listener.class))).thenAnswer(inv -> {
            listeners.put(inv.getArgument(0), inv.getArgument(1));
            return socket;
        });
        new SocketHandlers(functions, "LAB-PC-01").register(socket);
    }

    private void fire(String event, Object... args) {
        listeners.get(event).call(args);
    }

    @Test
    void alConectarEnviaPcCheckConElNombreDelEquipo() {
        fire(Socket.EVENT_CONNECT);

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(socket).emit(eq(SocketHandlers.EVT_PC_CHECK), captor.capture());
        assertEquals("LAB-PC-01", ((JSONObject) captor.getValue()).getString("origen"));
    }

    @Test
    void delegaApagadoReinicioYBloqueo() throws IOException {
        fire(SocketHandlers.EVT_APAGADO);
        fire(SocketHandlers.EVT_REINICIO);
        fire(SocketHandlers.EVT_BLOQUEO);

        verify(functions).apagarComputadora();
        verify(functions).reiniciarComputadora();
        verify(functions).bloquearComputadora();
    }

    @Test
    void delegaComandoPowershell() throws IOException {
        fire(SocketHandlers.EVT_COMANDO, "Get-Date");

        verify(functions).ejecutarComandoPowershell("Get-Date");
    }

    @Test
    void comandoConPayloadNoStringPasaNull() throws IOException {
        fire(SocketHandlers.EVT_COMANDO, new JSONObject());

        verify(functions).ejecutarComandoPowershell(null);
    }

    @Test
    void delegaMensajeNotilab() throws IOException {
        fire(SocketHandlers.EVT_MENSAJE, "Recuerden entregar el informe");

        verify(functions).mensajeNotilab("Recuerden entregar el informe");
    }

    @Test
    void losEventosCoincidenConLosQueEmiteElGateway() {
        // Contrato con notilab/src/computer-orders/computerOrder.gateway.ts
        assertEquals("pcComandoObjetivo", SocketHandlers.EVT_COMANDO);
        assertEquals("pcMensajeObjetivo", SocketHandlers.EVT_MENSAJE);
    }

    @Test
    void losEventosDeEyeSpyYPeripheralCoincidenConElGateway() {
        assertEquals("pcSystemInfoObjetivo", SocketHandlers.EVT_INFO_SOLICITUD);
        assertEquals("pcSystemInfoResponse", SocketHandlers.EVT_INFO_RESPUESTA);
        assertEquals("pcPeripheralMonitorObjetivo", SocketHandlers.EVT_PERIFERICOS_ORDEN);
        assertEquals("pcPeripheralAlert", SocketHandlers.EVT_PERIFERICOS_ALERTA);
    }

    // ── EyeSpy ───────────────────────────────────────────────────────────

    private static final String PEDIDO_FICHA = "{\"modo\":\"ficha\"}";
    private static final String PEDIDO_VENTANA = "{\"modo\":\"ventana\"}";

    @Test
    void laSolicitudDeInfoSeContestaConElNombreDelEquipo() throws IOException {
        when(functions.informacionDelSistema("LAB-PC-01"))
                .thenReturn(new JSONObject().put("hostname", "LAB-PC-01"));

        fire(SocketHandlers.EVT_INFO_SOLICITUD); // sin payload = modo ficha

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(socket).emit(eq(SocketHandlers.EVT_INFO_RESPUESTA), captor.capture());
        JSONObject acuse = (JSONObject) captor.getValue();
        assertEquals("LAB-PC-01", acuse.getString("pcName"));
        assertTrue(acuse.getBoolean("ok"));
    }

    @Test
    void conUnSoloEquipoLaFichaEnteraVuelveAlFront() throws IOException {
        when(functions.informacionDelSistema("LAB-PC-01"))
                .thenReturn(new JSONObject()
                        .put("hostname", "LAB-PC-01")
                        .put("ramTotalGb", 16)
                        .put("texto", "Hostname: LAB-PC-01"));

        fire(SocketHandlers.EVT_INFO_SOLICITUD, PEDIDO_FICHA);

        // Un solo equipo pedido: NO se abre nada, la info si viaja.
        verify(functions, never())
                .mostrarInformacionDelSistema(anyString(), any(JSONObject.class));

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(socket).emit(eq(SocketHandlers.EVT_INFO_RESPUESTA), captor.capture());
        JSONObject respuesta = (JSONObject) captor.getValue();
        assertEquals("LAB-PC-01", respuesta.getString("pcName"));
        assertTrue(respuesta.getBoolean("ok"));
        assertEquals("LAB-PC-01", respuesta.getString("hostname"));
        assertTrue(respuesta.has("texto"), "con un solo equipo la ficha si viaja");
        assertTrue(respuesta.has("ramTotalGb"));
    }

    @Test
    void conVariasComputadorasSeAbreLaVentanaYLaFichaNoViaja() throws IOException {
        JSONObject ficha = new JSONObject()
                .put("hostname", "LAB-PC-01")
                .put("ramTotalGb", 8)
                .put("texto", "Hostname: LAB-PC-01\nRAM Total: 8 GB");
        when(functions.informacionDelSistema("LAB-PC-01")).thenReturn(ficha);

        fire(SocketHandlers.EVT_INFO_SOLICITUD, PEDIDO_VENTANA);

        // La ficha se queda en la PC, pintada en la ventana...
        verify(functions).mostrarInformacionDelSistema("LAB-PC-01", ficha);

        // ...y al servidor solo llega el acuse.
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(socket).emit(eq(SocketHandlers.EVT_INFO_RESPUESTA), captor.capture());
        JSONObject acuse = (JSONObject) captor.getValue();
        assertFalse(acuse.has("texto"), "el reporte no debe salir de la PC");
        assertFalse(acuse.has("ramTotalGb"));
        assertFalse(acuse.has("hostname"));
        assertTrue(acuse.getString("message").contains("ventana"));
    }

    @Test
    void elModoSeLeeComoStringPlanoIgualQueElRestoDeOrdenes() {
        assertEquals(SocketHandlers.MODO_VENTANA,
                SocketHandlers.modoDe(new Object[]{PEDIDO_VENTANA}));
        assertEquals(SocketHandlers.MODO_FICHA,
                SocketHandlers.modoDe(new Object[]{PEDIDO_FICHA}));
        // Por si el servidor cambiara a mandarlo como objeto
        assertEquals(SocketHandlers.MODO_VENTANA, SocketHandlers.modoDe(
                new Object[]{new JSONObject().put("modo", "ventana")}));
    }

    @Test
    void sinPayloadOConBasuraSeUsaElModoFicha() {
        // Comportamiento original: sin dato fiable, la ficha viaja al front
        // en vez de quedarse callada en la PC.
        assertEquals(SocketHandlers.MODO_FICHA, SocketHandlers.modoDe(null));
        assertEquals(SocketHandlers.MODO_FICHA, SocketHandlers.modoDe(new Object[]{}));
        assertEquals(SocketHandlers.MODO_FICHA, SocketHandlers.modoDe(new Object[]{null}));
        assertEquals(SocketHandlers.MODO_FICHA, SocketHandlers.modoDe(new Object[]{"no es json"}));
        assertEquals(SocketHandlers.MODO_FICHA,
                SocketHandlers.modoDe(new Object[]{"{\"modo\":\"otra\"}"}));
    }

    @Test
    void siLaVentanaNoSePuedeAbrirElAcuseLoDice() throws IOException {
        when(functions.informacionDelSistema("LAB-PC-01"))
                .thenReturn(new JSONObject().put("hostname", "LAB-PC-01"));
        doThrow(new RuntimeException("sin pantalla"))
                .when(functions).mostrarInformacionDelSistema(anyString(), any(JSONObject.class));

        fire(SocketHandlers.EVT_INFO_SOLICITUD, PEDIDO_VENTANA); // no debe lanzar

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(socket).emit(eq(SocketHandlers.EVT_INFO_RESPUESTA), captor.capture());
        JSONObject acuse = (JSONObject) captor.getValue();
        assertFalse(acuse.getBoolean("ok"));
        assertEquals("sin pantalla", acuse.getString("message"));
    }

    @Test
    void siFallalaRecopilacionIgualSeContesta() throws IOException {
        when(functions.informacionDelSistema("LAB-PC-01"))
                .thenThrow(new IOException("disco no disponible"));

        fire(SocketHandlers.EVT_INFO_SOLICITUD); // no debe lanzar

        verify(functions, never())
                .mostrarInformacionDelSistema(anyString(), any(JSONObject.class));
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(socket).emit(eq(SocketHandlers.EVT_INFO_RESPUESTA), captor.capture());
        JSONObject respuesta = (JSONObject) captor.getValue();
        assertFalse(respuesta.getBoolean("ok"));
        assertEquals("LAB-PC-01", respuesta.getString("pcName"));
        assertEquals("disco no disponible", respuesta.getString("message"));
    }

    @Test
    void unErrorInesperadoTambienSeContestaParaQueElFrontNoSeQuedeEsperando() throws IOException {
        when(functions.informacionDelSistema("LAB-PC-01"))
                .thenThrow(new NullPointerException("fallo raro"));

        fire(SocketHandlers.EVT_INFO_SOLICITUD);

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(socket).emit(eq(SocketHandlers.EVT_INFO_RESPUESTA), captor.capture());
        assertFalse(((JSONObject) captor.getValue()).getBoolean("ok"));
    }

    // ── Peripheral ───────────────────────────────────────────────────────

    @Test
    void alConectarArrancaElMonitoreoDePerifericos() throws IOException {
        fire(Socket.EVENT_CONNECT);

        // Sin orden previa: arranca con los valores por defecto
        verify(functions).configurarMonitoreoPerifericos(
                isNull(), any(PeripheralMonitor.Listener.class));
    }

    @Test
    void alDesconectarSeDetieneElMonitoreo() {
        fire(Socket.EVENT_DISCONNECT);

        // Para no acumular alertas en el buffer de socket.io mientras no
        // haya conexion: al reconectar EVENT_CONNECT vuelve a arrancarlo.
        verify(functions).detenerMonitoreoPerifericos();
    }

    @Test
    void laOrdenDePerifericosSePasaComoStringPlano() throws IOException {
        String orden = "{\"action\":\"start\",\"intervalMs\":5000}";

        fire(SocketHandlers.EVT_PERIFERICOS_ORDEN, orden);

        verify(functions).configurarMonitoreoPerifericos(
                eq(orden), any(PeripheralMonitor.Listener.class));
    }

    @Test
    void laOrdenDePerifericosSinPayloadArrancaConLosDefaults() throws IOException {
        fire(SocketHandlers.EVT_PERIFERICOS_ORDEN);

        verify(functions).configurarMonitoreoPerifericos(
                isNull(), any(PeripheralMonitor.Listener.class));
    }

    @Test
    void laAlertaDePerifericosLlevaElNombreDelEquipo() throws IOException {
        String orden = "{\"action\":\"start\"}";
        ArgumentCaptor<PeripheralMonitor.Listener> oyente =
                ArgumentCaptor.forClass(PeripheralMonitor.Listener.class);
        fire(SocketHandlers.EVT_PERIFERICOS_ORDEN, orden);
        verify(functions).configurarMonitoreoPerifericos(eq(orden), oyente.capture());

        oyente.getValue().onAlert(new JSONObject()
                .put("estado", "desconectado")
                .put("faltante", "mouse")
                .put("teclados", 2)
                .put("punteros", 0));

        ArgumentCaptor<Object> salida = ArgumentCaptor.forClass(Object.class);
        verify(socket).emit(eq(SocketHandlers.EVT_PERIFERICOS_ALERTA), salida.capture());
        JSONObject alerta = (JSONObject) salida.getValue();
        assertEquals("LAB-PC-01", alerta.getString("origen"));
        assertEquals("desconectado", alerta.getString("estado"));
        assertEquals("mouse", alerta.getString("faltante"));
    }

    @Test
    void laInfoYElMonitoreoNoSeColanEntreSi() throws IOException {
        when(functions.informacionDelSistema("LAB-PC-01")).thenReturn(new JSONObject());

        fire(SocketHandlers.EVT_PERIFERICOS_ORDEN, "{\"action\":\"stop\"}");
        fire(SocketHandlers.EVT_INFO_SOLICITUD);

        verify(functions).configurarMonitoreoPerifericos(
                any(String.class), any(PeripheralMonitor.Listener.class));
        verify(functions).informacionDelSistema("LAB-PC-01");
        verify(socket, never()).emit(eq(SocketHandlers.EVT_PERIFERICOS_ALERTA), any(Object.class));
    }

    @Test
    void elMensajeConCaracteresEspecialesLlegaCompleto() throws IOException {
        String texto = "¡Atención! ¿Ya leíste \"las normas\"? 100%.\nSegunda linea.";

        fire(SocketHandlers.EVT_MENSAJE, texto);

        verify(functions).mensajeNotilab(texto);
    }

    @Test
    void mensajeYComandoSonEventosIndependientes() throws IOException {
        fire(SocketHandlers.EVT_MENSAJE, "aviso para la pantalla");
        fire(SocketHandlers.EVT_COMANDO, "Get-Date");

        verify(functions).mensajeNotilab("aviso para la pantalla");
        verify(functions).ejecutarComandoPowershell("Get-Date");
        // ninguno se colo en el otro
        verify(functions, never()).mensajeNotilab("Get-Date");
        verify(functions, never()).ejecutarComandoPowershell("aviso para la pantalla");
    }

    @Test
    void elMensajeVacioSePasaAFunctionsQueLoDescartaEnSilencio() throws IOException {
        fire(SocketHandlers.EVT_MENSAJE, "   ");

        // SocketHandlers no filtra: es Functions.mensajeNotilab quien lo ignora
        verify(functions).mensajeNotilab("   ");
    }

    @Test
    void mensajeConPayloadNoStringPasaNull() throws IOException {
        fire(SocketHandlers.EVT_MENSAJE, new JSONObject());

        verify(functions).mensajeNotilab(null);
    }

    @Test
    void unaIOExceptionNoTumbaElListener() throws IOException {
        doThrow(new IOException("boom")).when(functions).apagarComputadora();

        fire(SocketHandlers.EVT_APAGADO); // no debe lanzar
        verify(functions).apagarComputadora();
    }
}
