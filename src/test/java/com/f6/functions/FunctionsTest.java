package com.f6.functions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.io.File;
import java.io.IOException;
import java.util.function.Supplier;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FunctionsTest {

    @Mock
    private CommandRunner runner;

    @TempDir
    private File binDir;

    private Functions functions;

    @BeforeEach
    void setUp() {
        functions = new Functions(runner, binDir);
    }

    @Test
    void apagaConShutdownForzado() throws IOException {
        functions.apagarComputadora();
        verify(runner).run("shutdown", "/s", "/f", "/t", "0");
    }

    @Test
    void reiniciaConShutdownForzado() throws IOException {
        functions.reiniciarComputadora();
        verify(runner).run("shutdown", "/r", "/f", "/t", "0");
    }

    @Test
    void bloqueaConLockWorkStation() throws IOException {
        functions.bloquearComputadora();
        verify(runner).run("rundll32.exe", "user32.dll,LockWorkStation");
    }

    @Test
    void pasaElComandoPowershellComoUnSoloArgumento() throws IOException {
        functions.ejecutarComandoPowershell("Get-Process | Select -First 1");
        verify(runner).run("powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                "Get-Process | Select -First 1");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void ignoraComandoVacio(String comando) throws IOException {
        functions.ejecutarComandoPowershell(comando);
        verifyNoInteractions(runner);
    }

    @Test
    void muestraElMensajeNotilabExtraidoDelJar() throws IOException {
        functions.mensajeNotilab("Hola clase");

        ArgumentCaptor<String> exe = ArgumentCaptor.forClass(String.class);
        verify(runner).runIn(any(File.class), exe.capture(), eq("message"), eq("Hola clase"));
        assertTrue(exe.getValue().endsWith("message-notilab.exe"));
        assertTrue(new File(exe.getValue()).isFile());
        assertTrue(new File(new File(exe.getValue()).getParentFile(), "WebView2Loader.dll").isFile());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void ignoraMensajeNotilabVacio(String mensaje) throws IOException {
        functions.mensajeNotilab(mensaje);
        verifyNoInteractions(runner);
    }

    @Test
    void elMensajeConCaracteresEspecialesVaComoUnSoloArgumento() throws IOException {
        // El texto viaja como argumento de ProcessBuilder: nada de comillas ni
        // tokenizacion, asi que ", ', $, acentos y saltos de linea sobreviven.
        String texto = "¡Atención! ¿Ya leíste \"las normas\"? 100% obligatorio. 'x' $y\nSegunda linea.";

        functions.mensajeNotilab(texto);

        ArgumentCaptor<String> capturado = ArgumentCaptor.forClass(String.class);
        verify(runner).runIn(any(File.class), any(String.class), eq("message"), capturado.capture());
        assertEquals(texto, capturado.getValue());
    }

    @Test
    void elMensajeLargoSePasaCompletoSinTruncar() throws IOException {
        String texto = "A".repeat(4000);

        functions.mensajeNotilab(texto);

        verify(runner).runIn(any(File.class), any(String.class), eq("message"), eq(texto));
    }

    @Test
    void elMensajeSeMuestraDesdeElBinarioExtraidoDelJar() throws IOException {
        functions.mensajeNotilab("Hola");

        ArgumentCaptor<String> exe = ArgumentCaptor.forClass(String.class);
        verify(runner).runIn(any(File.class), exe.capture(), eq("message"), eq("Hola"));
        // La ruta debe ser la que garantiza NotilabBinary.ensureExtracted
        assertTrue(exe.getValue().endsWith("message-notilab.exe"));
    }

    // ── EyeSpy ───────────────────────────────────────────────────────────

    @Test
    void laInfoDelSistemaSeDevuelveComoJsonConElReportePlano() throws IOException {
        JSONObject info = functions.informacionDelSistema("LAB-PC-01");

        assertEquals("LAB-PC-01", info.getString("hostname"));
        // El reporte plano es lo que pinta la ventana en la PC.
        assertTrue(info.has("texto"), "la ventana necesita el reporte plano");
        assertTrue(info.has("ramTotalGb"));
        assertTrue(info.has("discos"));
        assertTrue(info.has("internet"));
    }

    @Test
    void laInfoDelSistemaUsaElHostnameQueLePasaElSocketHandlers() throws IOException {
        JSONObject info = functions.informacionDelSistema("OTRO-EQUIPO");

        assertEquals("OTRO-EQUIPO", info.getString("hostname"));
        assertTrue(info.getString("texto").contains("Hostname: OTRO-EQUIPO"));
    }

    @Test
    void elRecolectorDelF5VuelveAPasarElMismoHostname() throws IOException {
        Supplier<JSONObject> recolector = functions.recolectorDeInfo("LAB-PC-01");

        JSONObject info = recolector.get();

        assertEquals("LAB-PC-01", info.getString("hostname"));
        assertTrue(info.getString("texto").contains("Hostname: LAB-PC-01"));
    }

    @Test
    void elRecolectorDelF5DevuelveNullSiVuelveAFallar() throws Exception {
        // Corre en el hilo de Swing: lanzaria una excepcion sin capturar y
        // la ventana se quedaria congelada. Tiene que devolver null.
        Functions roto = spy(functions);
        doThrow(new IOException("disco no disponible"))
                .when(roto).informacionDelSistema("ROTO");

        assertNull(roto.recolectorDeInfo("ROTO").get());
    }

    // ── Peripheral ───────────────────────────────────────────────────────

    @Test
    void unaOrdenNulaArrancaElMonitoreoConLosDefaults() throws IOException {
        functions.configurarMonitoreoPerifericos(null, alerta -> { });

        assertTrue(functions.monitoreoPerifericos().isRunning());
        assertEquals(5000, functions.monitoreoPerifericos().getIntervalMs());
        functions.detenerMonitoreoPerifericos();
    }

    @Test
    void laOrdenJsonArrancaConElIntervaloPedido() throws IOException {
        functions.configurarMonitoreoPerifericos(
                "{\"action\":\"start\",\"intervalMs\":15000}", alerta -> { });

        assertTrue(functions.monitoreoPerifericos().isRunning());
        assertEquals(15000, functions.monitoreoPerifericos().getIntervalMs());
        functions.detenerMonitoreoPerifericos();
    }

    @Test
    void laOrdenStopDetieneElMonitoreo() throws IOException {
        functions.configurarMonitoreoPerifericos(null, alerta -> { });
        assertTrue(functions.monitoreoPerifericos().isRunning());

        functions.configurarMonitoreoPerifericos("{\"action\":\"stop\"}", alerta -> { });

        assertFalse(functions.monitoreoPerifericos().isRunning());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "start", "on"})
    void unaOrdenQueNoSeaStopArrancaElMonitoreo(String orden) throws IOException {
        functions.configurarMonitoreoPerifericos(orden, alerta -> { });

        assertTrue(functions.monitoreoPerifericos().isRunning());
        functions.detenerMonitoreoPerifericos();
    }

    @ParameterizedTest
    @ValueSource(strings = {"stop", "STOP", "detener", "off", "{\"action\":\"stop\"}"})
    void cualquierVarianteDeStopDetieneElMonitoreo(String orden) throws IOException {
        functions.configurarMonitoreoPerifericos(null, alerta -> { });
        assertTrue(functions.monitoreoPerifericos().isRunning());

        functions.configurarMonitoreoPerifericos(orden, alerta -> { });

        assertFalse(functions.monitoreoPerifericos().isRunning());
    }

    @Test
    void unJsonMalformadoCaeEnLosValoresPorDefecto() throws IOException {
        functions.configurarMonitoreoPerifericos("{\"action\":\"start\",", alerta -> { });

        assertTrue(functions.monitoreoPerifericos().isRunning());
        assertEquals(5000, functions.monitoreoPerifericos().getIntervalMs());
        functions.detenerMonitoreoPerifericos();
    }

    @Test
    void laOrdenJsonSeInterpreta() {
        assertEquals("stop", Functions.parsearOrdenMonitor("{\"action\":\"stop\"}").getString("action"));
        assertEquals("start", Functions.parsearOrdenMonitor(null).getString("action"));
        assertEquals("stop", Functions.parsearOrdenMonitor("stop").getString("action"));
        assertEquals("start", Functions.parsearOrdenMonitor("{basura}").getString("action"));
    }

    @Test
    void elIntervaloMinimoSeAplicaDesdeLaOrden() throws IOException {
        functions.configurarMonitoreoPerifericos(
                "{\"action\":\"start\",\"intervalMs\":10}", alerta -> { });

        assertEquals(1000, functions.monitoreoPerifericos().getIntervalMs());
        functions.detenerMonitoreoPerifericos();
    }
}
