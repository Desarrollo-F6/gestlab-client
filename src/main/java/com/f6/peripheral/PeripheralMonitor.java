package com.f6.peripheral;

import java.io.IOException;
import java.util.Date;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.json.JSONObject;
import org.tinylog.Logger;

import com.f6.functions.CommandRunner;

/**
 * Vigila que el teclado y el mouse sigan conectados, al estilo del programa
 * Peripheral original: cada cierto tiempo pregunta a Windows cuantos
 * dispositivos hay y avisa cuando alguno desaparece.
 *
 * Diferencias respecto al original, pensadas para vivir dentro del agente:
 * <ul>
 *   <li>Las dos consultas se hacen en un solo PowerShell (antes eran dos
 *       procesos cada 5 segundos).</li>
 *   <li>La alerta es <b>por transicion</b>: no se repite en cada ciclo mientras
 *       siga faltando el periferico, y avisa tambien cuando vuelve.</li>
 *   <li>Se puede iniciar y detener desde Notilab.</li>
 * </ul>
 */
public final class PeripheralMonitor {

    /** Notificacion hacia el socket de Notilab. */
    public interface Listener {
        void onAlert(JSONObject alert);
    }

    /** Conteo de dispositivos en un instante. */
    public static final class Resultado {
        public final int teclados;
        public final int punteros;

        public Resultado(int teclados, int punteros) {
            this.teclados = teclados;
            this.punteros = punteros;
        }

        public boolean faltan() {
            return teclados == 0 || punteros == 0;
        }

        /** "teclado", "mouse", "ambos" o cadena vacia si no falta nada. */
        public String faltante() {
            if (teclados == 0 && punteros == 0) {
                return "ambos";
            }
            if (teclados == 0) {
                return "teclado";
            }
            if (punteros == 0) {
                return "mouse";
            }
            return "";
        }
    }

    /**
     * Un solo proceso para los dos conteos.
     *
     * <p><b>No puede tener comillas dobles.</b> ProcessBuilder las escapa como
     * {@code \"} al armar la linea de comando de {@code -Command}, PowerShell
     * las descarta y termina ejecutando {@code Write-Output $k $p}: dos
     * objetos en vez de una cadena, o sea {@code "1\n1"} en dos lineas, y
     * {@link #parsear} no encuentra {@code "1 1"}. Por eso el ensamblaje de la
     * cadena se hace con comillas simples.</p>
     */
    static final String COMANDO =
            "$k = Get-CimInstance -ClassName Win32_Keyboard | Measure-Object | Select-Object -ExpandProperty Count; "
                    + "$p = Get-CimInstance -ClassName Win32_PointingDevice | Measure-Object | Select-Object -ExpandProperty Count; "
                    + "Write-Output ($k.ToString() + ' ' + $p.ToString())";

    public static final int INTERVALO_POR_DEFECTO = 5000;
    public static final int INTERVALO_MINIMO = 1000;

    private final CommandRunner runner;

    private ScheduledExecutorService scheduler;
    private Listener listener;
    private int intervalMs = INTERVALO_POR_DEFECTO;
    private boolean corriendo;

    /** Para detectar transiciones: se necesita haber visto al menos un estado. */
    private boolean algunaVez;
    private boolean faltabanAntes;

    public PeripheralMonitor(CommandRunner runner) {
        if (runner == null) {
            throw new IllegalArgumentException("runner no puede ser null");
        }
        this.runner = runner;
    }

    /** Inicia (o reinicia con otro intervalo) el monitoreo periodico. */
    public synchronized void start(int intervalMs, Listener listener) {
        if (listener == null) {
            throw new IllegalArgumentException("listener no puede ser null");
        }
        detenerScheduler();

        this.intervalMs = Math.max(INTERVALO_MINIMO, intervalMs);
        this.listener = listener;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread hilo = new Thread(r, "peripheral-monitor");
            hilo.setDaemon(true);
            return hilo;
        });
        this.corriendo = true;
        this.scheduler.scheduleWithFixedDelay(this::revisarSeguro,
                this.intervalMs, this.intervalMs, TimeUnit.MILLISECONDS);
        Logger.info("Monitoreo de perifericos iniciado cada {} ms", this.intervalMs);
    }

    public synchronized void stop() {
        if (!corriendo) {
            return;
        }
        detenerScheduler();
        corriendo = false;
        listener = null;
        Logger.info("Monitoreo de perifericos detenido");
    }

    public synchronized boolean isRunning() {
        return corriendo;
    }

    public synchronized int getIntervalMs() {
        return intervalMs;
    }

    /**
     * Una sola revision. Es la que llama el temporizador y la que usan los
     * tests para no depender del reloj.
     */
    public synchronized void revisar() {
        Resultado resultado;
        try {
            resultado = leer(runner);
        } catch (IOException e) {
            Logger.error(e, "No se pudieron leer los perifericos");
            return;
        }

        boolean faltan = resultado.faltan();
        if (faltan && (!algunaVez || !faltabanAntes)) {
            notificar("desconectado", resultado);
        } else if (!faltan && algunaVez && faltabanAntes) {
            notificar("recuperado", resultado);
        }
        faltabanAntes = faltan;
        algunaVez = true;
    }

    /** Ejecuta PowerShell una vez y devuelve los conteos. */
    public static Resultado leer(CommandRunner runner) throws IOException {
        return parsear(runner.runCapture(
                "powershell.exe", "-NoProfile", "-NonInteractive", "-Command", COMANDO));
    }

    /**
     * Lee la ultima linea con formato "&lt;teclados&gt; &lt;punteros&gt;". Se
     * busca desde el final porque PowerShell puede colar avisos antes de la
     * salida util.
     */
    static Resultado parsear(String salida) throws IOException {
        if (salida == null || salida.trim().isEmpty()) {
            throw new IOException("PowerShell no devolvio salida");
        }
        String[] lineas = salida.split("\r?\n");

        // Caso normal: "teclados punteros" en una sola linea.
        for (int i = lineas.length - 1; i >= 0; i--) {
            String[] partes = lineas[i].trim().split("\\s+");
            if (partes.length == 2 && esEntero(partes[0]) && esEntero(partes[1])) {
                return new Resultado(Integer.parseInt(partes[0]), Integer.parseInt(partes[1]));
            }
        }

        // Respaldo: si algo vuelve a partir la cadena en dos objetos, PowerShell
        // imprime cada conteo en su propia linea ("1\n1"). Se toman los dos
        // ultimos enteros sueltos del texto, que es lo ultimo que escribe.
        int[] conteos = new int[2];
        int vistos = 0;
        for (int i = lineas.length - 1; i >= 0 && vistos < 2; i--) {
            String texto = lineas[i].trim();
            if (esEntero(texto)) {
                conteos[1 - vistos] = Integer.parseInt(texto);
                vistos++;
            }
        }
        if (vistos == 2) {
            return new Resultado(conteos[0], conteos[1]);
        }

        throw new IOException("Salida inesperada de PowerShell: " + salida);
    }

    private static boolean esEntero(String valor) {
        return valor.matches("\\d+");
    }

    private void revisarSeguro() {
        if (!corriendo) {
            return;
        }
        try {
            revisar();
        } catch (RuntimeException e) {
            // scheduleWithFixedDelay cancela el ciclo si el task lanza.
            Logger.error(e, "Error revisando perifericos");
        }
    }

    private void notificar(String estado, Resultado resultado) {
        Listener destino = this.listener;
        if (destino == null) {
            return;
        }

        JSONObject alerta = new JSONObject();
        alerta.put("estado", estado);
        alerta.put("faltante", "desconectado".equals(estado) ? resultado.faltante() : "");
        alerta.put("teclados", resultado.teclados);
        alerta.put("punteros", resultado.punteros);
        alerta.put("fecha", new Date().toString());

        Logger.info("Perifericos {}: teclados={}, punteros={}",
                estado, resultado.teclados, resultado.punteros);
        try {
            destino.onAlert(alerta);
        } catch (RuntimeException e) {
            Logger.error(e, "Error al notificar la alerta de perifericos");
        }
    }

    private void detenerScheduler() {
        if (scheduler != null) {
            scheduler.shutdown();
            scheduler = null;
        }
    }
}
