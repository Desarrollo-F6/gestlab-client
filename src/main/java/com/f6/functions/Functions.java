package com.f6.functions;

import java.io.File;
import java.io.IOException;
import java.util.function.Supplier;

import org.json.JSONObject;
import org.tinylog.Logger;

import com.f6.eyespy.SystemInfoCollector;
import com.f6.eyespy.SystemInfoWindow;
import com.f6.peripheral.PeripheralMonitor;

/** Acciones sobre el equipo local (apagado, reinicio, bloqueo, PowerShell). */
public class Functions {

    private final CommandRunner runner;
    private final File binDir;
    private final PeripheralMonitor monitorPerifericos;

    public Functions(CommandRunner runner) {
        this(runner, NotilabBinary.defaultDir());
    }

    /** Directorio de trabajo de los binarios extraidos (se inyecta en tests). */
    public Functions(CommandRunner runner, File binDir) {
        this.runner = runner;
        this.binDir = binDir;
        this.monitorPerifericos = new PeripheralMonitor(runner);
    }

    // Apagado de computadora
    public void apagarComputadora() throws IOException {
        Logger.info("Apagando el equipo");
        runner.run("shutdown", "/s", "/f", "/t", "0");
    }

    // Reinicio de computadora
    public void reiniciarComputadora() throws IOException {
        Logger.info("Reiniciando el equipo");
        runner.run("shutdown", "/r", "/f", "/t", "0");
    }

    // Bloqueo de computadora
    public void bloquearComputadora() throws IOException {
        Logger.info("Bloqueando el equipo");
        runner.run("rundll32.exe", "user32.dll,LockWorkStation");
    }

    // Ejecutar Powershell
    public void ejecutarComandoPowershell(String comando) throws IOException {
        if (comando == null || comando.trim().isEmpty()) {
            Logger.warn("Comando PowerShell vacio, se ignora");
            return;
        }
        Logger.info("Ejecutando comando PowerShell remoto");
        runner.run("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", comando);
    }

    // Mensaje emergente en la PC del laboratorio
    public void mensajeNotilab(String mensaje) throws IOException {
        if (mensaje == null || mensaje.trim().isEmpty()) {
            Logger.warn("Mensaje Notilab vacio, se ignora");
            return;
        }
        File exe = NotilabBinary.ensureExtracted(binDir);
        Logger.info("Mostrando mensaje Notilab");
        runner.runIn(exe.getParentFile(), exe.getAbsolutePath(), "message", mensaje);
    }

    // ── EyeSpy ────────────────────────────────────────────────────────────

    /**
     * Recopila la informacion del equipo (RAM, CPU, discos, red, DeepFreeze,
     * Veyon, internet) y la devuelve como JSON con el reporte en "texto".
     */
    public JSONObject informacionDelSistema(String hostname) throws IOException {
        Logger.info("Recopilando informacion del sistema (EyeSpy)");
        try {
            return SystemInfoCollector.recopilar(hostname).toJson();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("No se pudo recopilar la informacion del sistema", e);
        }
    }

    /**
     * Abre la ventana Swing con la ficha ya recopilada. La informacion se
     * queda en la propia PC: ya no viaja al front, a Notilab solo le llega el
     * acuse de que se abrio. El F5 de la ventana vuelve a recopilar por su
     * cuenta (ver {@link #recolectorDeInfo}).
     */
    public void mostrarInformacionDelSistema(String hostname, JSONObject reporte) {
        Logger.info("Abriendo la ventana de EyeSpy en {}", hostname);
        SystemInfoWindow.mostrar(hostname, reporte, recolectorDeInfo(hostname));
    }

    /**
     * Lo que la ventana vuelve a llamar al pulsar F5. Devuelve {@code null} si
     * falla, para que sea la propia ventana quien lo pinte en rojo.
     */
    Supplier<JSONObject> recolectorDeInfo(final String hostname) {
        return new Supplier<JSONObject>() {
            @Override
            public JSONObject get() {
                try {
                    return informacionDelSistema(hostname);
                } catch (IOException | RuntimeException e) {
                    Logger.error(e, "No se pudo recopilar otra vez la informacion de {}", hostname);
                    return null;
                }
            }
        };
    }

    // ── Peripheral ────────────────────────────────────────────────────────

    /**
     * Arranca o detiene el monitoreo de perifericos segun la orden que llega
     * desde Notilab. Acepta dos formatos, porque el gateway puede mandar o el
     * objeto JSON o el nombre de la accion suelto:
     * <pre>
     *   {"action":"start","intervalMs":5000}
     *   {"action":"stop"}
     *   "stop"
     * </pre>
     */
    public void configurarMonitoreoPerifericos(String orden, PeripheralMonitor.Listener listener)
            throws IOException {
        JSONObject datos = parsearOrdenMonitor(orden);
        String accion = datos.optString("action", "start").trim().toLowerCase();

        if ("stop".equals(accion) || "off".equals(accion) || "detener".equals(accion)) {
            monitorPerifericos.stop();
            return;
        }

        int intervalo = datos.has("intervalMs")
                ? datos.optInt("intervalMs", PeripheralMonitor.INTERVALO_POR_DEFECTO)
                : datos.optInt("interval", PeripheralMonitor.INTERVALO_POR_DEFECTO);
        monitorPerifericos.start(intervalo, listener);
    }

    /** Detiene el monitoreo (usado al cerrar la sesion del agente). */
    public void detenerMonitoreoPerifericos() {
        monitorPerifericos.stop();
    }

    /** Expuesto para los tests y para arrancarlo en {@code Main}. */
    public PeripheralMonitor monitoreoPerifericos() {
        return monitorPerifericos;
    }

    static JSONObject parsearOrdenMonitor(String orden) {
        JSONObject datos = new JSONObject();
        if (orden == null) {
            datos.put("action", "start");
            return datos;
        }

        String texto = orden.trim();
        if (texto.startsWith("{")) {
            try {
                return new JSONObject(texto);
            } catch (RuntimeException e) {
                Logger.warn("Orden de monitoreo JSON invalida ({}), se usan los valores por defecto", texto);
            }
        } else {
            datos.put("action", texto);
            return datos;
        }
        datos.put("action", "start");
        return datos;
    }
}
