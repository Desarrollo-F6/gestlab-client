package com.f6.peripheral;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.f6.functions.CommandRunner;

@ExtendWith(MockitoExtension.class)
class PeripheralMonitorTest {

    @Mock
    private CommandRunner runner;

    private PeripheralMonitor monitor;
    private final List<JSONObject> alertas = new ArrayList<>();

    @BeforeEach
    void setUp() {
        monitor = new PeripheralMonitor(runner);
        alertas.clear();
    }

    @AfterEach
    void tearDown() {
        monitor.stop();
    }

    /**
     * Arranca el monitor escuchando. El listener solo se asigna en
     * {@code start()}, asi que sin esto {@code revisar()} no tendria a quien
     * avisar. Se usa un intervalo enorme para que el temporizador no dispare
     * durante la prueba.
     */
    private void vigilando() {
        monitor.start(60000, alerta -> alertas.add(alerta));
    }

    /**
     * Mockito no expande los varargs con {@code any(String[].class)}: hay que
     * poner un matcher por cada argumento que manda {@link PeripheralMonitor#leer}.
     */
    private void conSalida(String salida) throws IOException {
        when(runner.runCapture(any(), any(), any(), any(), any())).thenReturn(salida);
    }

    private void con(int teclados, int punteros) throws IOException {
        conSalida(teclados + " " + punteros);
    }

    // ── Parseo de la salida de PowerShell ────────────────────────────────

    @Test
    void parseaLosDosConteos() throws IOException {
        PeripheralMonitor.Resultado r = PeripheralMonitor.parsear("2 1");

        assertEquals(2, r.teclados);
        assertEquals(1, r.punteros);
        assertFalse(r.faltan());
        assertEquals("", r.faltante());
    }

    @Test
    void ignoraElRuidoQuePuedeColarPowerShell() throws IOException {
        PeripheralMonitor.Resultado r = PeripheralMonitor.parsear(
                "AVISO: el proveedor CIM no respondio\n\n  3   2  \n");

        assertEquals(3, r.teclados);
        assertEquals(2, r.punteros);
    }

    @Test
    void aceptaSalidaConWindowsEnLosSaltosDeLinea() throws IOException {
        PeripheralMonitor.Resultado r = PeripheralMonitor.parsear("1 1\r\n");

        assertEquals(1, r.teclados);
        assertEquals(1, r.punteros);
    }

    /**
     * Es lo que imprime PowerShell cuando las comillas del {@code -Command}
     * se pierden y {@code Write-Output} recibe dos objetos en vez de una
     * cadena. En produccion ya ocurrio: el monitor llevaba horas sin poder
     * leer nada por esto.
     */
    @Test
    void aceptaCadaConteoEnSuPropiaLinea() throws IOException {
        PeripheralMonitor.Resultado r = PeripheralMonitor.parsear("1\r\n1");

        assertEquals(1, r.teclados);
        assertEquals(1, r.punteros);
        assertFalse(r.faltan());
    }

    @Test
    void aceptaConteosSeparadosConRuidoDePowerShell() throws IOException {
        PeripheralMonitor.Resultado r = PeripheralMonitor.parsear(
                "AVISO: el proveedor CIM no respondio\r\n0\r\n2\r\n");

        assertEquals(0, r.teclados);
        assertEquals(2, r.punteros);
        assertEquals("teclado", r.faltante());
    }

    /**
     * Guardarraíl contra la regresión: ProcessBuilder escapa mal las comillas
     * dobles dentro de {@code -Command}.
     */
    @Test
    void elComandoNoPuedeLlevarComillasDobles() {
        assertFalse(PeripheralMonitor.COMANDO.contains("\""));
        assertTrue(PeripheralMonitor.COMANDO.contains("Win32_Keyboard"));
        assertTrue(PeripheralMonitor.COMANDO.contains("Win32_PointingDevice"));
    }

    @Test
    void lanzaSiLaSalidaNoTieneConteos() {
        assertThrows(IOException.class, () -> PeripheralMonitor.parsear("hola mundo"));
    }

    @Test
    void lanzaSiNoHaySalida() {
        assertThrows(IOException.class, () -> PeripheralMonitor.parsear(null));
        assertThrows(IOException.class, () -> PeripheralMonitor.parsear("   "));
    }

    @Test
    void clasificaQueEsLoQueFalta() throws IOException {
        assertEquals("teclado", PeripheralMonitor.parsear("0 1").faltante());
        assertEquals("mouse", PeripheralMonitor.parsear("2 0").faltante());
        assertEquals("ambos", PeripheralMonitor.parsear("0 0").faltante());
    }

    // ── Alertas ──────────────────────────────────────────────────────────

    @Test
    void noAlertaSiTodoEstaConectado() throws IOException {
        vigilando();
        con(2, 1);

        monitor.revisar();

        assertTrue(alertas.isEmpty());
    }

    /**
     * El monitor solo cuenta los dispositivos que Windows reporta y avisa
     * cuando el conteo llega a 0. Instalar un mouse o un teclado extra sube el
     * conteo, asi que jamas debe generar error ni alerta.
     */
    @Test
    void instalarUnPerifericoExtraNoGeneraNiErrorNiAlerta() throws IOException {
        vigilando();

        con(1, 1);          // lo que trae de fabrica
        monitor.revisar();

        con(1, 2);          // le conectan un mouse extra
        monitor.revisar();

        con(2, 2);          // y tambien un teclado extra
        monitor.revisar();

        con(1, 1);          // luego quitan los extras: sigue sin faltar nada
        monitor.revisar();

        assertTrue(alertas.isEmpty());
    }

    @Test
    void alertaCuandoFaltaElTeclado() throws IOException {
        vigilando();
        con(0, 1);

        monitor.revisar();

        assertEquals(1, alertas.size());
        assertEquals("desconectado", alertas.get(0).getString("estado"));
        assertEquals("teclado", alertas.get(0).getString("faltante"));
        assertEquals(0, alertas.get(0).getInt("teclados"));
        assertEquals(1, alertas.get(0).getInt("punteros"));
        assertTrue(alertas.get(0).has("fecha"));
    }

    @Test
    void alertaCuandoFaltaElMouse() throws IOException {
        vigilando();
        con(2, 0);

        monitor.revisar();

        assertEquals(1, alertas.size());
        assertEquals("mouse", alertas.get(0).getString("faltante"));
    }

    @Test
    void alertaCuandoFaltanLosDos() throws IOException {
        vigilando();
        con(0, 0);

        monitor.revisar();

        assertEquals(1, alertas.size());
        assertEquals("ambos", alertas.get(0).getString("faltante"));
    }

    @Test
    void noRepiteLaAlertaMientrasSigaFaltando() throws IOException {
        vigilando();
        con(0, 1);

        monitor.revisar();
        monitor.revisar();
        monitor.revisar();

        // El programa original imprimia el aviso cada 5 segundos; aqui solo
        // importa la transicion para no inundar al front.
        assertEquals(1, alertas.size());
    }

    @Test
    void avisaCuandoElPerifericoVuelve() throws IOException {
        vigilando();
        con(0, 1);
        monitor.revisar();
        assertEquals("desconectado", alertas.get(0).getString("estado"));

        con(2, 1);
        monitor.revisar();

        assertEquals(2, alertas.size());
        assertEquals("recuperado", alertas.get(1).getString("estado"));
        assertEquals("", alertas.get(1).getString("faltante"));
    }

    @Test
    void vuelveAlertarSiSeDesconectaOtraVez() throws IOException {
        vigilando();

        con(0, 1);
        monitor.revisar();
        con(2, 1);
        monitor.revisar();
        con(1, 0);
        monitor.revisar();

        assertEquals(3, alertas.size());
        assertEquals("desconectado", alertas.get(2).getString("estado"));
        assertEquals("mouse", alertas.get(2).getString("faltante"));
    }

    @Test
    void arrancaAlertandoSiYaEstabaDesconectado() throws IOException {
        vigilando();
        con(1, 0);

        monitor.revisar();

        assertEquals(1, alertas.size());
        assertEquals("desconectado", alertas.get(0).getString("estado"));
    }

    // ── Fallos y ciclo de vida ───────────────────────────────────────────

    @Test
    void unaSalidaMalaNoLanzaNiAlerta() throws IOException {
        vigilando();
        conSalida("PowerShell no respondio");

        monitor.revisar(); // no debe lanzar

        assertTrue(alertas.isEmpty());
    }

    @Test
    void unErrorDeProcesoNoLanzaNiAlerta() throws IOException {
        vigilando();
        when(runner.runCapture(any(), any(), any(), any(), any()))
                .thenThrow(new IOException("acceso denegado"));

        monitor.revisar();

        assertTrue(alertas.isEmpty());
    }

    @Test
    void unListenerQueTruenaNoDetieneElCiclo() throws IOException {
        AtomicInteger intentos = new AtomicInteger();
        monitor.start(60000, alerta -> {
            intentos.incrementAndGet();
            throw new RuntimeException("el front cerro la conexion");
        });

        con(0, 1);
        monitor.revisar();

        assertEquals(1, intentos.get());
        assertTrue(monitor.isRunning());
    }

    @Test
    void startYStop() {
        assertFalse(monitor.isRunning());

        vigilando();
        assertTrue(monitor.isRunning());

        monitor.stop();
        assertFalse(monitor.isRunning());
    }

    @Test
    void stopDosVecesNoLanza() {
        vigilando();
        monitor.stop();
        monitor.stop();

        assertFalse(monitor.isRunning());
    }

    @Test
    void elIntervaloNoPuedeSerMenorQueUnSegundo() {
        monitor.start(500, alerta -> alertas.add(alerta));

        assertEquals(PeripheralMonitor.INTERVALO_MINIMO, monitor.getIntervalMs());
        monitor.stop();
    }

    @Test
    void unaOrdenNulaArrancaConElIntervaloPorDefecto() {
        monitor.start(PeripheralMonitor.INTERVALO_POR_DEFECTO, alerta -> alertas.add(alerta));

        assertEquals(5000, monitor.getIntervalMs());
    }

    @Test
    void startSinListenerEsUnError() {
        assertThrows(IllegalArgumentException.class, () -> monitor.start(5000, null));
    }

    @Test
    void elMonitorExigeUnRunner() {
        assertThrows(IllegalArgumentException.class, () -> new PeripheralMonitor(null));
    }
}
