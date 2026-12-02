package com.f6.eyespy;

import java.io.File;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

import oshi.SystemInfo;
import oshi.hardware.CentralProcessor;
import oshi.hardware.ComputerSystem;
import oshi.hardware.Firmware;
import oshi.hardware.GlobalMemory;
import oshi.hardware.GraphicsCard;
import oshi.hardware.NetworkIF;
import oshi.software.os.OSProcess;

/**
 * Recopilacion de informacion del equipo, extraida del proyecto EyeSpy original
 * (src/utils/EyeSpy). Alli la info se pintaba en un JFrame; aqui se expone como
 * datos y es {@link SystemInfoWindow} quien la pinta en la propia PC. La ficha
 * no viaja al front: a Notilab solo le llega el acuse de que se abrio.
 *
 * Los campos del texto conservan exactamente las mismas cadenas que EyeSpy, de
 * modo que las mismas reglas de resaltado en rojo (DeepFreeze caido, sin
 * internet, FQDN fuera del dominio, RAM distinta de 4/32 GB) funcionan tanto en
 * el reporte plano como en la ventana.
 */
public final class SystemInfoCollector {

    private static final int TIMEOUT_INTERNET_MS = 5000;
    private static final String FQDN_ESPERADO = "labcomp.urbe.edu";

    private SystemInfoCollector() {
    }

    /**
     * Tomada del EyeSpy original: {@code true} si se puede abrir un socket a
     * un puerto conocido de Internet.
     */
    static boolean hayInternet() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("www.google.com", 80), TIMEOUT_INTERNET_MS);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Reglas de resaltado en rojo del EyeSpy original. Las comparten el JSON
     * ({@link Datos#esCritico}) y la ventana Swing que se abre en la propia PC:
     * DeepFreeze/Veyon caidos, sin internet, FQDN fuera del dominio y RAM
     * distinta de 4/32 GB.
     */
    public static boolean esCritico(String linea) {
        if (linea == null) {
            return false;
        }
        if (linea.contains("DeepFreeze en ejecución: false")
                || linea.contains("veyon-service.exe en ejecución: false")
                || linea.contains("Conectividad a Internet: No")) {
            return true;
        }
        if (linea.contains("Dominio completo (FQDN): ")) {
            return !linea.contains(FQDN_ESPERADO);
        }
        if (linea.contains("RAM Total: ")) {
            try {
                String valor = linea.replace("RAM Total: ", "").replace(" GB", "").trim();
                int ram = Integer.parseInt(valor);
                return ram != 32 && ram != 4;
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return false;
    }

    /** Recopila el estado real de la maquina. */
    public static Datos recopilar(String hostname) throws Exception {
        SystemInfo systemInfo = new SystemInfo();
        ComputerSystem computerSystem = systemInfo.getHardware().getComputerSystem();
        Firmware firmware = computerSystem.getFirmware();
        GlobalMemory memory = systemInfo.getHardware().getMemory();
        CentralProcessor processor = systemInfo.getHardware().getProcessor();

        Datos datos = new Datos();
        datos.fecha = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        datos.hostname = hostname;

        String serie = computerSystem.getSerialNumber();
        datos.serie = (serie == null || serie.trim().isEmpty()) ? "No disponible" : serie;

        datos.ramTotalGb = Math.round((double) memory.getTotal() / (1024 * 1024 * 1024));
        long ramUsada = memory.getTotal() - memory.getAvailable();
        datos.ramUsoPct = (double) ramUsada / memory.getTotal() * 100;

        datos.so = System.getProperty("os.name") + " " + System.getProperty("os.version");

        String arquitectura = System.getProperty("os.arch");
        datos.arquitectura = arquitectura.contains("64") ? "64-bit" : "32-bit";

        datos.procesador = processor.getProcessorIdentifier().getName();
        datos.frecuenciaGhz = (processor.getMaxFreq() / 1000000) / 1000.0;

        datos.bios = firmware.getVersion();
        if (datos.bios == null) {
            datos.bios = "No disponible";
        }

        // Unidades logicas (misma fuente que EyeSpy: File.listRoots)
        for (File unidad : File.listRoots()) {
            if (!unidad.exists() || !unidad.canRead()) {
                continue;
            }
            double totalGb = unidad.getTotalSpace() / (1024.0 * 1024.0 * 1024.0);
            datos.discos.add(new Disco(unidad.getAbsolutePath(), totalGb));
        }

        for (GraphicsCard gpu : systemInfo.getHardware().getGraphicsCards()) {
            datos.gpus.add(gpu.getName());
        }
        if (datos.gpus.isEmpty()) {
            datos.gpus.add("No se detectaron tarjetas gráficas");
        }

        // DeepFreeze / Veyon: se detectan por el proceso en ejecucion
        for (OSProcess proceso : systemInfo.getOperatingSystem().getProcesses()) {
            String nombre = proceso.getName().toLowerCase();
            if (nombre.contains("dfserv")) {
                datos.deepfreeze = true;
            }
            if (nombre.contains("veyon-service")) {
                datos.veyon = true;
            }
        }

        try {
            datos.fqdn = InetAddress.getLocalHost().getCanonicalHostName();
        } catch (Exception e) {
            datos.fqdn = "No disponible";
        }

        for (NetworkIF interfaz : systemInfo.getHardware().getNetworkIFs()) {
            Short[] mascaras = interfaz.getSubnetMasks();
            String[] ipv4 = interfaz.getIPv4addr();

            for (int i = 0; i < ipv4.length; i++) {
                String mascara = (i < mascaras.length) ? String.valueOf(mascaras[i]) : "N/A";
                datos.red.add(String.format("IPv4 (%s): %s/%s",
                        interfaz.getName(), ipv4[i], mascara));
            }
            for (String ipv6 : interfaz.getIPv6addr()) {
                datos.red.add(String.format("IPv6 (%s): %s", interfaz.getName(), ipv6));
            }
            if (!interfaz.getMacaddr().isEmpty()) {
                datos.red.add(String.format("Dirección física (%s): %s",
                        interfaz.getName(), interfaz.getMacaddr()));
            }
        }

        datos.internet = hayInternet();
        return datos;
    }

    /** Unidad logica con su tamano en GB. */
    public static final class Disco {
        public final String unidad;
        public final double totalGb;

        public Disco(String unidad, double totalGb) {
            this.unidad = unidad;
            this.totalGb = totalGb;
        }
    }

    /** DTO plano: se construye a mano en los tests sin tocar el hardware. */
    public static final class Datos {
        public String fecha = "";
        public String serie = "";
        public String hostname = "";
        public String fqdn = "";
        public long ramTotalGb;
        public double ramUsoPct;
        public String so = "";
        public String arquitectura = "";
        public String procesador = "";
        public double frecuenciaGhz;
        public String bios = "";
        public final List<Disco> discos = new ArrayList<Disco>();
        public final List<String> gpus = new ArrayList<String>();
        public boolean deepfreeze;
        public boolean veyon;
        public final List<String> red = new ArrayList<String>();
        public boolean internet;

        /** Forma estructurada; el reporte plano que pinta la ventana va en "texto". */
        public JSONObject toJson() {
            JSONObject json = new JSONObject();
            json.put("fecha", fecha);
            json.put("serie", serie);
            json.put("hostname", hostname);
            json.put("fqdn", fqdn);
            json.put("ramTotalGb", ramTotalGb);
            json.put("ramUsoPct", Math.round(ramUsoPct * 10.0) / 10.0);
            json.put("so", so);
            json.put("arquitectura", arquitectura);
            json.put("procesador", procesador);
            json.put("frecuenciaGhz", Math.round(frecuenciaGhz * 100.0) / 100.0);
            json.put("bios", bios);
            json.put("deepfreeze", deepfreeze);
            json.put("veyon", veyon);
            json.put("internet", internet);

            JSONArray jsonDiscos = new JSONArray();
            for (Disco disco : discos) {
                JSONObject d = new JSONObject();
                d.put("unidad", disco.unidad);
                d.put("totalGb", Math.round(disco.totalGb * 100.0) / 100.0);
                jsonDiscos.put(d);
            }
            json.put("discos", jsonDiscos);
            json.put("gpus", new JSONArray(gpus));
            json.put("red", new JSONArray(red));
            json.put("texto", toTexto());
            return json;
        }

        /**
         * El mismo reporte plano que pintaba la ventana de EyeSpy, para
         * mostrarlo tal cual o para copiarlo al portapapeles.
         *
         * Locale.US fijo a proposito: sin el, en una maquina con separador
         * decimal "," el reporte saldria "43,7%" mientras que el JSON numeric
         * saldria "43.7", y el texto no seria comparable entre equipos.
         */
        public String toTexto() {
            StringBuilder t = new StringBuilder();
            t.append(String.format(Locale.US, "Fecha y hora actual: %s\n", fecha));
            t.append(String.format(Locale.US, "Número de serie de la computadora: %s\n", serie));
            t.append(String.format(Locale.US, "Hostname: %s\n", hostname));
            t.append(String.format(Locale.US, "RAM Total: %d GB\n", ramTotalGb));
            t.append(String.format(Locale.US, "Uso de la memoria RAM: %.1f%%\n", ramUsoPct));
            t.append(String.format(Locale.US, "Sistema Operativo: %s\n", so));
            t.append(String.format(Locale.US, "Arquitectura: %s\n", arquitectura));
            t.append(String.format(Locale.US, "Procesador: %s\n", procesador));
            t.append(String.format(Locale.US, "Frecuencia del procesador: %.2f GHz\n", frecuenciaGhz));
            t.append(String.format(Locale.US, "Versión de la BIOS: %s\n", bios));
            t.append("---\n");
            t.append("Unidades de Almacenamiento:\n");
            for (Disco disco : discos) {
                t.append(String.format(Locale.US, "Disco %s: %.2f GB\n", disco.unidad, disco.totalGb));
            }
            t.append("\n---\n");
            t.append("Tarjetas Gráficas:\n");
            for (String gpu : gpus) {
                t.append(gpu).append("\n");
            }
            t.append("\n---\n");
            t.append(String.format(Locale.US, "DeepFreeze en ejecución: %s\n", deepfreeze));
            t.append(String.format(Locale.US, "veyon-service.exe en ejecución: %s\n", veyon));
            t.append("---\n");
            t.append("Configuración de red:\n");
            t.append(String.format(Locale.US, "Dominio completo (FQDN): %s\n", fqdn));
            for (String linea : red) {
                t.append(linea).append("\n");
            }
            t.append("---\n");
            t.append(String.format(Locale.US, "Conectividad a Internet: %s\n", internet ? "Sí" : "No"));
            t.append("---\n");
            return t.toString();
        }

        /** Reglas de resaltado de EyeSpy; la misma logica que pinta la ventana. */
        public boolean esCritico(String linea) {
            return SystemInfoCollector.esCritico(linea);
        }
    }
}
