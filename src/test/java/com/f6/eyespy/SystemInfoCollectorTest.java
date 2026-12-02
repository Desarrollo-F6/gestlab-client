package com.f6.eyespy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

class SystemInfoCollectorTest {

    /** Datos de ejemplo, para no depender del hardware de la maquina de CI. */
    private static SystemInfoCollector.Datos ejemplo() {
        SystemInfoCollector.Datos d = new SystemInfoCollector.Datos();
        d.fecha = "2026-11-27 12:00:00";
        d.serie = "ABC123";
        d.hostname = "LAB-PC-01";
        d.fqdn = "LAB-PC-01.labcomp.urbe.edu";
        d.ramTotalGb = 16;
        d.ramUsoPct = 43.7;
        d.so = "Windows 10 10.0.19045";
        d.arquitectura = "64-bit";
        d.procesador = "Intel Core i5-8400";
        d.frecuenciaGhz = 2.8;
        d.bios = "F.20";
        d.discos.add(new SystemInfoCollector.Disco("C:\\", 476.83));
        d.gpus.add("NVIDIA GeForce GTX 1650");
        d.deepfreeze = true;
        d.veyon = false;
        d.red.add("IPv4 (Ethernet): 10.200.12.34/255.255.255.0");
        d.internet = true;
        return d;
    }

    // ── Recopilacion real (usa el hardware de la maquina) ────────────────

    @Test
    void recopilaLaFichaTecnicaDeLaMaquina() throws Exception {
        SystemInfoCollector.Datos datos = SystemInfoCollector.recopilar("LAB-PC-01");

        assertEquals("LAB-PC-01", datos.hostname);
        assertTrue(datos.ramTotalGb > 0, "deberia leer la RAM");
        assertFalse(datos.so.trim().isEmpty(), "deberia leer el SO");
        assertFalse(datos.procesador.trim().isEmpty(), "deberia leer el CPU");
        assertFalse(datos.discos.isEmpty(), "deberia listar al menos una unidad");
        assertFalse(datos.gpus.isEmpty(), "deberia listar las tarjetas graficas");
        assertFalse(datos.red.isEmpty(), "deberia leer la configuracion de red");
        assertFalse(datos.fqdn.trim().isEmpty());
        assertFalse(datos.serie.trim().isEmpty());
    }

    @Test
    void laRecopilacionGeneraElReporteCompleto() throws Exception {
        SystemInfoCollector.Datos datos = SystemInfoCollector.recopilar("LAB-PC-01");

        String texto = datos.toTexto();
        // Los mismos rotulos que pintaba la ventana de EyeSpy
        assertTrue(texto.contains("Fecha y hora actual: "));
        assertTrue(texto.contains("Número de serie de la computadora: "));
        assertTrue(texto.contains("Hostname: LAB-PC-01"));
        assertTrue(texto.contains("RAM Total: "));
        assertTrue(texto.contains("Uso de la memoria RAM: "));
        assertTrue(texto.contains("Sistema Operativo: "));
        assertTrue(texto.contains("Arquitectura: "));
        assertTrue(texto.contains("Procesador: "));
        assertTrue(texto.contains("Frecuencia del procesador: "));
        assertTrue(texto.contains("Versión de la BIOS: "));
        assertTrue(texto.contains("Unidades de Almacenamiento:"));
        assertTrue(texto.contains("Tarjetas Gráficas:"));
        assertTrue(texto.contains("DeepFreeze en ejecución: "));
        assertTrue(texto.contains("veyon-service.exe en ejecución: "));
        assertTrue(texto.contains("Configuración de red:"));
        assertTrue(texto.contains("Dominio completo (FQDN): "));
        assertTrue(texto.contains("Conectividad a Internet: "));
    }

    @Test
    void elJsonDeLaMaquinaRealTieneLosCamposDelFront() throws Exception {
        JSONObject json = SystemInfoCollector.recopilar("LAB-PC-01").toJson();

        for (String campo : new String[] {
                "fecha", "serie", "hostname", "fqdn", "ramTotalGb", "ramUsoPct",
                "so", "arquitectura", "procesador", "frecuenciaGhz", "bios",
                "discos", "gpus", "red", "deepfreeze", "veyon", "internet", "texto" }) {
            assertTrue(json.has(campo), "falta el campo " + campo);
        }
        assertTrue(json.getJSONArray("discos").length() > 0);
    }

    // ── Forma estructurada ───────────────────────────────────────────────

    @Test
    void elJsonRedondeaLosDecimalesComoLosMuestraEyeSpy() {
        JSONObject json = ejemplo().toJson();

        assertEquals(43.7, json.getDouble("ramUsoPct"));
        assertEquals(2.8, json.getDouble("frecuenciaGhz"));
        assertEquals(476.83, json.getJSONArray("discos").getJSONObject(0).getDouble("totalGb"));
    }

    @Test
    void elJsonAgrupaLosPerifericosDeRed() {
        SystemInfoCollector.Datos datos = ejemplo();
        datos.red.add("IPv6 (Ethernet): fe80::1");
        datos.red.add("Dirección física (Ethernet): 00:11:22:33:44:55");

        JSONObject json = datos.toJson();

        assertEquals(3, json.getJSONArray("red").length());
        assertEquals(1, json.getJSONArray("gpus").length());
        assertEquals(1, json.getJSONArray("discos").length());
        assertTrue(json.getBoolean("internet"));
        assertFalse(json.getBoolean("veyon"));
    }

    @Test
    void elJsonIncluyeElReportePlanoParaMostrarloTalCual() {
        JSONObject json = ejemplo().toJson();

        assertEquals(ejemplo().toTexto(), json.getString("texto"));
    }

    // ── Reporte plano ────────────────────────────────────────────────────

    @Test
    void elTextoReplicaElFormatoDeLaVentanaDeEyeSpy() {
        String texto = ejemplo().toTexto();

        assertEquals(
                "Fecha y hora actual: 2026-11-27 12:00:00\n"
                        + "Número de serie de la computadora: ABC123\n"
                        + "Hostname: LAB-PC-01\n"
                        + "RAM Total: 16 GB\n"
                        + "Uso de la memoria RAM: 43.7%\n"
                        + "Sistema Operativo: Windows 10 10.0.19045\n"
                        + "Arquitectura: 64-bit\n"
                        + "Procesador: Intel Core i5-8400\n"
                        + "Frecuencia del procesador: 2.80 GHz\n"
                        + "Versión de la BIOS: F.20\n"
                        + "---\n"
                        + "Unidades de Almacenamiento:\n"
                        // "C:\\" + ": " evita la trampa de escapar "C\:"
                        + "Disco " + "C:\\" + ": 476.83 GB\n"
                        + "\n---\n"
                        + "Tarjetas Gráficas:\n"
                        + "NVIDIA GeForce GTX 1650\n"
                        + "\n---\n"
                        + "DeepFreeze en ejecución: true\n"
                        + "veyon-service.exe en ejecución: false\n"
                        + "---\n"
                        + "Configuración de red:\n"
                        + "Dominio completo (FQDN): LAB-PC-01.labcomp.urbe.edu\n"
                        + "IPv4 (Ethernet): 10.200.12.34/255.255.255.0\n"
                        + "---\n"
                        + "Conectividad a Internet: Sí\n"
                        + "---\n",
                texto);
    }

    @Test
    void elTextoSinInternetDiceNo() {
        SystemInfoCollector.Datos datos = ejemplo();
        datos.internet = false;

        assertTrue(datos.toTexto().contains("Conectividad a Internet: No"));
        assertFalse(datos.toTexto().contains("Conectividad a Internet: Sí"));
    }

    // ── Reglas de resaltado en rojo ──────────────────────────────────────

    @Test
    void marcaEnRojoLoQueEyeSpyMarcabaEnRojo() {
        SystemInfoCollector.Datos datos = ejemplo();

        assertTrue(datos.esCritico("DeepFreeze en ejecución: false"));
        assertTrue(datos.esCritico("veyon-service.exe en ejecución: false"));
        assertTrue(datos.esCritico("Conectividad a Internet: No"));
        assertTrue(datos.esCritico("Dominio completo (FQDN): OTRO-DOMINIO"));
        assertTrue(datos.esCritico("RAM Total: 8 GB"));
    }

    @Test
    void noMarcaEnRojoLoQueEyeSpyDejabaEnBlanco() {
        SystemInfoCollector.Datos datos = ejemplo();

        assertFalse(datos.esCritico("DeepFreeze en ejecución: true"));
        assertFalse(datos.esCritico("veyon-service.exe en ejecución: true"));
        assertFalse(datos.esCritico("Conectividad a Internet: Sí"));
        assertFalse(datos.esCritico("Dominio completo (FQDN): LAB-PC-01.labcomp.urbe.edu"));
        assertFalse(datos.esCritico("RAM Total: 32 GB"));
        assertFalse(datos.esCritico("RAM Total: 4 GB"));
        assertFalse(datos.esCritico("Hostname: LAB-PC-01"));
    }

    @Test
    void unaRamQueNoSePuedeLeerNoTumbaElReporte() {
        SystemInfoCollector.Datos datos = ejemplo();

        assertFalse(datos.esCritico("RAM Total: N/A GB"));
        assertNotNull(datos.toTexto());
    }

    @Test
    void lasGpusVaciasSeRellenanComoEnElOriginal() {
        SystemInfoCollector.Datos datos = ejemplo();
        datos.gpus.clear();
        datos.gpus.add("No se detectaron tarjetas gráficas");

        assertTrue(datos.toTexto().contains("No se detectaron tarjetas gráficas"));
    }
}
