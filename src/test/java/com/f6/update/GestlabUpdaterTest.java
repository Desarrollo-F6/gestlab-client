package com.f6.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.update4j.Configuration;
import org.update4j.FileMetadata;

/**
 * El updater no se puede probar contra GitHub (ni debe hacerlo en CI): todo el
 * ciclo se ejerce con un config.xml en memoria y doble de las tres piezas.
 */
class GestlabUpdaterTest {

    @TempDir
    Path temp;

    @BeforeEach
    void aislarDirectorioDeTrabajo() {
        // Los tests de arranque no deben tocar %LOCALAPPDATA% de verdad.
        System.setProperty(GestlabUpdater.PROP_HOME, temp.resolve("home").toString());
    }

    @AfterEach
    void limpiar() {
        System.clearProperty(GestlabUpdater.PROP_DESACTIVADO);
        System.clearProperty(GestlabUpdater.PROP_HOME);
    }

    /** Config de mentira con un checksum que nunca va a coincidir. */
    private Configuration configQueQuiereDescargar() throws Exception {
        String xml = "<configuration>"
                + "<base uri=\"http://127.0.0.1:9/\"/>"
                + "<properties><property key=\"default.launcher.main.class\""
                + " value=\"com.f6.Main\"/></properties>"
                + "<files><file uri=\"GestlabClient.jar\""
                + " path=\"" + temp.resolve("descargado").toString().replace('\\', '/') + "/GestlabClient.jar\""
                + " checksum=\"deadbeef\" classpath=\"true\"/></files>"
                + "</configuration>";
        return Configuration.read(new StringReader(xml));
    }

    // ── Camino feliz ─────────────────────────────────────────────────────

    @Test
    void conConfigRemotoSeLanzaUpdate4jYNoElRespaldo() throws Exception {
        Configuration config = configQueQuiereDescargar();
        AtomicBoolean lanzo = new AtomicBoolean();
        AtomicBoolean respaldo = new AtomicBoolean();

        GestlabUpdater.arrancar(home -> config,
                c -> lanzo.set(true),
                () -> respaldo.set(true));

        assertTrue(lanzo.get(), "debia lanzar por update4j");
        assertFalse(respaldo.get(), "no debia caer al respaldo");
    }

    @Test
    void elDirectorioDeActualizacionesVaPorUsuario() {
        System.clearProperty(GestlabUpdater.PROP_HOME);
        String localAppData = System.getenv("LOCALAPPDATA");
        Assumptions.assumeTrue(localAppData != null && !localAppData.isBlank(),
                "LOCALAPPDATA solo existe en Windows");

        assertEquals(Path.of(localAppData, "GestlabClient"),
                GestlabUpdater.directorioDeActualizaciones(),
                "los archivos se guardan por usuario: Program Files no es escribible");
    }

    @Test
    void sePuedeApuntarAotroDirectorioConGestlabHome() {
        Path otro = temp.resolve("otro-lugar");
        System.setProperty(GestlabUpdater.PROP_HOME, otro.toString());

        assertEquals(otro, GestlabUpdater.directorioDeActualizaciones());
    }

    @Test
    void arrancarFijaGestlabHomeAntesDeLeerElConfig() {
        // Si no se fija antes, Configuration.read revienta con
        // "Could not resolve property 'gestlab.home'".
        AtomicReference<Path> homeRecibido = new AtomicReference<>();

        GestlabUpdater.arrancar(home -> {
            homeRecibido.set(home);
            throw new IOException("no importa");
        }, c -> { }, () -> { });

        assertNotNull(homeRecibido.get(), "hay que pasarle el directorio al lector");
        assertEquals(homeRecibido.get().toString(),
                System.getProperty(GestlabUpdater.PROP_HOME));
    }

    // ── Respaldos: el agente nunca se queda muerto ───────────────────────

    @Test
    void sinConfigRemotoSeArrancaLaVersionInstalada() {
        AtomicBoolean lanzo = new AtomicBoolean();
        AtomicBoolean respaldo = new AtomicBoolean();

        GestlabUpdater.arrancar(home -> {
            throw new IOException("sin red");
        }, c -> lanzo.set(true), () -> respaldo.set(true));

        assertFalse(lanzo.get());
        assertTrue(respaldo.get(), "sin red debe arrancar lo instalado");
    }

    @Test
    void siUpdate4jFallaSeRespaldaEnLaVersionInstalada() throws Exception {
        Configuration config = configQueQuiereDescargar();
        AtomicBoolean respaldo = new AtomicBoolean();

        GestlabUpdater.arrancar(home -> config,
                c -> { throw new IllegalStateException("update4j roto"); },
                () -> respaldo.set(true));

        assertTrue(respaldo.get(), "un fallo de lanzamiento no puede dejar la PC sin agente");
    }

    @Test
    void siFallaDescargarPeroElConfigSeLeyoIgualSeLanza() throws Exception {
        // El config se parsea bien pero el archivo remoto no existe: update()
        // revienta (conexion rechazada en 127.0.0.1:9) y aun asi hay que
        // lanzar con lo que hay local.
        Configuration config = configQueQuiereDescargar();
        AtomicBoolean lanzo = new AtomicBoolean();
        AtomicBoolean respaldo = new AtomicBoolean();

        GestlabUpdater.arrancar(home -> config,
                c -> lanzo.set(true),
                () -> respaldo.set(true));

        assertTrue(lanzo.get(), "un fallo de descarga no impide arrancar");
        assertFalse(respaldo.get());
    }

    @Test
    void desactivadoNoConsultaElServidor() {
        System.setProperty(GestlabUpdater.PROP_DESACTIVADO, "true");
        AtomicBoolean consulto = new AtomicBoolean();
        AtomicBoolean respaldo = new AtomicBoolean();

        GestlabUpdater.arrancar(home -> {
            consulto.set(true);
            throw new AssertionError("no debia consultar la red");
        }, c -> { }, () -> respaldo.set(true));

        assertFalse(consulto.get(), "con las actualizaciones off no se toca la red");
        assertTrue(respaldo.get());
    }

    // ── El aislamiento del classloader ───────────────────────────────────

    @Test
    void elClassLoaderDeLanzamientoNoVeLasClasesDelJarInstalado() throws Exception {
        ClassLoader aislado = GestlabUpdater.aislar();

        assertSame(ClassLoader.getPlatformClassLoader(), aislado.getParent(),
                "si heredara del classloader del proceso, la app se cargaria "
                        + "desde el jar viejo y la actualizacion no se notaria");
        assertThrows(ClassNotFoundException.class,
                () -> aislado.loadClass("com.f6.Main"),
                "el jar instalado no debe ser visible desde el aislamiento");
    }

    // ── Siembra del archivo local ────────────────────────────────────────

    @Test
    void siembraElJarInstaladoSoloSiElArchivoFalta() throws Exception {
        Path origen = temp.resolve("origen").resolve("GestlabClient.jar");
        Files.createDirectories(origen.getParent());
        Files.write(origen, "version instalada".getBytes(StandardCharsets.UTF_8));

        Path home = temp.resolve("home");
        Path destino = home.resolve("GestlabClient.jar");
        Configuration config = configConArchivo(destino);

        GestlabUpdater.sembrarArchivoLocal(config, home, origen);
        assertEquals("version instalada", Files.readString(destino));

        // Ya existe (posiblemente mas nueva): no se pisa.
        Files.writeString(destino, "version ya actualizada");
        GestlabUpdater.sembrarArchivoLocal(config, home, origen);
        assertEquals("version ya actualizada", Files.readString(destino),
                "no se debe pisar una actualizacion ya descargada");
    }

    @Test
    void sinJarInstaladoLaSiembraNoHaceNada() throws Exception {
        Path home = temp.resolve("home");
        Configuration config = configConArchivo(home.resolve("GestlabClient.jar"));

        GestlabUpdater.sembrarArchivoLocal(config, home, null);

        assertFalse(Files.exists(home.resolve("GestlabClient.jar")));
    }

    @Test
    void laSiembraIgnoraLosArchivosQueNoSonElJar() throws Exception {
        Path origen = temp.resolve("otro.jar");
        Files.write(origen, "x".getBytes(StandardCharsets.UTF_8));
        Path home = temp.resolve("home");
        Path destino = home.resolve("config.xml");

        GestlabUpdater.sembrarArchivoLocal(configConArchivo(destino), home, origen);

        assertFalse(Files.exists(destino), "solo se siembra el jar, no cualquier archivo");
    }

    // ── Contrato con el repo ─────────────────────────────────────────────

    @Test
    void laConfigRemotaApuntaAlLatestDelReleaseDelRepo() {
        assertEquals("https://github.com/Desarrollo-F6/gestlab-client"
                + "/releases/latest/download/config.xml", GestlabUpdater.CONFIG_REMOTA);
    }

    private Configuration configConArchivo(Path destino) throws Exception {
        String xml = "<configuration>"
                + "<base uri=\"http://127.0.0.1:9/\"/>"
                + "<files><file uri=\"GestlabClient.jar\" path=\""
                + destino.toString().replace('\\', '/')
                + "\" checksum=\"deadbeef\" classpath=\"true\"/></files>"
                + "</configuration>";
        Configuration config = Configuration.read(new StringReader(xml));
        FileMetadata archivo = config.getFiles().get(0);
        assertEquals(destino, archivo.getPath());
        return config;
    }
}
