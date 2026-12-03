package com.f6.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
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
 * ciclo se ejerce con un config.xml en memoria y doble de las dos piezas
 * externas (el lector de la red y el relanzador de procesos).
 *
 * <p>El relanzador es el que en produccion spawnnea {@code javaw}: si se
 * dejara el real, cada test mataria su propio JVM.</p>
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
        // Un test deja archivos en solo lectura; si no se abren, TempDir no
        // puede borrarlos y el propio test revienta al terminar.
        GestlabUpdater.abrirCarpeta(temp);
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

    private Path homeEsperado() {
        return Path.of(System.getProperty(GestlabUpdater.PROP_HOME));
    }

    private Path bootstrap() throws Exception {
        Path propio = temp.resolve("instalacion").resolve(GestlabUpdater.NOMBRE_JAR);
        Files.createDirectories(propio.getParent());
        Files.write(propio, "bootstrap".getBytes(StandardCharsets.UTF_8));
        return propio;
    }

    // ── Camino feliz: se actualiza y se pasa el testigo ──────────────────

    @Test
    void conConfigRemotoSeRelanzaElProcesoNuevo() throws Exception {
        Configuration config = configQueQuiereDescargar();
        Path propio = bootstrap();
        AtomicReference<Path> destino = new AtomicReference<>();
        AtomicBoolean respaldo = new AtomicBoolean();

        boolean relanzado = GestlabUpdater.arrancar(home -> config,
                jar -> {
                    destino.set(jar);
                    return true;
                },
                () -> respaldo.set(true),
                propio);

        assertTrue(relanzado, "hay que pasar el testigo a un proceso nuevo");
        assertFalse(respaldo.get(),
                "si el relanzado funciono no debe arrancar la app en este proceso");
        assertEquals(homeEsperado().resolve(GestlabUpdater.NOMBRE_JAR), destino.get(),
                "el proceso nuevo tiene que arrancar el jar de actualizaciones");
    }

    @Test
    void siFallaDescargarPeroElConfigSeLeyoIgualSeRelanza() throws Exception {
        // El config se parsea bien pero el archivo remoto no existe: update()
        // revienta (conexion rechazada en 127.0.0.1:9) y aun asi hay que
        // arrancar con lo que hay local.
        Configuration config = configQueQuiereDescargar();
        AtomicBoolean respaldo = new AtomicBoolean();

        boolean relanzado = GestlabUpdater.arrancar(home -> config,
                jar -> true,
                () -> respaldo.set(true),
                null);

        assertTrue(relanzado, "un fallo de descarga no impide arrancar");
        assertFalse(respaldo.get());
    }

    @Test
    void arrancarFijaGestlabHomeAntesDeLeerElConfig() {
        // Si no se fija antes, Configuration.read revienta con
        // "Could not resolve property 'gestlab.home'".
        AtomicReference<Path> homeRecibido = new AtomicReference<>();

        GestlabUpdater.arrancar(home -> {
            homeRecibido.set(home);
            throw new IOException("no importa");
        }, jar -> false, () -> { });

        assertNotNull(homeRecibido.get(), "hay que pasarle el directorio al lector");
        assertEquals(homeRecibido.get().toString(),
                System.getProperty(GestlabUpdater.PROP_HOME));
    }

    // ── Cuando el proceso hijo ya ES la version actualizada ──────────────

    @Test
    void siYaCoroDesdeElJarDeActualizacionesNoSeTocaLaRed() throws Exception {
        Path jar = homeEsperado().resolve(GestlabUpdater.NOMBRE_JAR);
        Files.createDirectories(jar.getParent());
        Files.write(jar, "x".getBytes(StandardCharsets.UTF_8));

        AtomicBoolean consulto = new AtomicBoolean();
        AtomicBoolean relanzo = new AtomicBoolean();
        AtomicBoolean respaldo = new AtomicBoolean();

        boolean relanzado = GestlabUpdater.arrancar(home -> {
            consulto.set(true);
            throw new AssertionError("no debia consultar la red");
        }, nuevo -> {
            relanzo.set(true);
            return true;
        }, () -> respaldo.set(true), jar);

        assertFalse(consulto.get(), "el hijo no vuelve a comprobar actualizaciones");
        assertFalse(relanzo.get(), "el hijo no se vuelve a relanzar (bucle infinito)");
        assertTrue(respaldo.get(), "arranca la aplicacion directamente");
        assertFalse(relanzado);
    }

    // ── Respaldos: el agente nunca se queda muerto ───────────────────────

    @Test
    void sinConfigRemotoSeArrancaLaVersionInstalada() {
        AtomicBoolean relanzo = new AtomicBoolean();
        AtomicBoolean respaldo = new AtomicBoolean();

        boolean relanzado = GestlabUpdater.arrancar(home -> {
            throw new IOException("sin red");
        }, jar -> {
            relanzo.set(true);
            return true;
        }, () -> respaldo.set(true));

        assertFalse(relanzado);
        assertFalse(relanzo.get());
        assertTrue(respaldo.get(), "sin red debe arrancar lo instalado");
    }

    @Test
    void siElRelanzadorFallaSeArrancaLaVersionInstalada() throws Exception {
        Configuration config = configQueQuiereDescargar();
        AtomicBoolean respaldo = new AtomicBoolean();

        boolean relanzado = GestlabUpdater.arrancar(home -> config,
                jar -> false,
                () -> respaldo.set(true),
                bootstrap());

        assertFalse(relanzado);
        assertTrue(respaldo.get(),
                "si no se puede crear el proceso hay que arrancar igual: "
                        + "una PC sin javaw no puede quedarse sin agente");
    }

    @Test
    void desactivadoNoConsultaElServidor() {
        System.setProperty(GestlabUpdater.PROP_DESACTIVADO, "true");
        AtomicBoolean consulto = new AtomicBoolean();
        AtomicBoolean respaldo = new AtomicBoolean();

        GestlabUpdater.arrancar(home -> {
            consulto.set(true);
            throw new AssertionError("no debia consultar la red");
        }, jar -> false, () -> respaldo.set(true));

        assertFalse(consulto.get(), "con las actualizaciones off no se toca la red");
        assertTrue(respaldo.get());
    }

    // ── Donde viven los archivos descargados ─────────────────────────────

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
    void siLaInstalacionEstaEnProgramFilesLasActualizacionesVanPorUsuario() {
        String programFiles = System.getenv("ProgramFiles");
        String localAppData = System.getenv("LOCALAPPDATA");
        Assumptions.assumeTrue(programFiles != null && localAppData != null,
                "solo aplica en Windows");
        System.clearProperty(GestlabUpdater.PROP_HOME);

        Path propio = Path.of(programFiles, "GestlabClient", GestlabUpdater.NOMBRE_JAR);

        assertEquals(Path.of(localAppData, "GestlabClient"),
                GestlabUpdater.directorioDeActualizaciones(propio),
                "Program Files no es escribible para el usuario de la PC");
    }

    @Test
    void siLaInstalacionEstaFueraDeProgramFilesLasActualizacionesVanAlLado() {
        System.clearProperty(GestlabUpdater.PROP_HOME);
        Path raiz = temp.resolve("ThawSpace").resolve("GestlabClient");
        Path propio = raiz.resolve(GestlabUpdater.NOMBRE_JAR);

        assertEquals(raiz.resolve("updates"),
                GestlabUpdater.directorioDeActualizaciones(propio),
                "DeepFreeze borra C: en cada reinicio: las actualizaciones "
                        + "tienen que vivir al lado de la instalacion");
    }

    @Test
    void siElJarYaViveEnElDirectorioDeActualizacionesNoSeDuplica() {
        System.clearProperty(GestlabUpdater.PROP_HOME);
        Path raiz = temp.resolve("ThawSpace").resolve("updates");
        Path propio = raiz.resolve(GestlabUpdater.NOMBRE_JAR);

        assertEquals(raiz, GestlabUpdater.directorioDeActualizaciones(propio),
                "no se puede anidar updates/updates");
    }

    // ── El relanzado por proceso ─────────────────────────────────────────

    @Test
    void elComandoDeRelanzadoApuntaAlJarDeActualizaciones() {
        Path jar = temp.resolve(GestlabUpdater.NOMBRE_JAR);
        List<String> comando = GestlabUpdater.comandoDeRelanzado(jar);

        assertEquals("-jar", comando.get(comando.size() - 2));
        assertEquals(jar, Path.of(comando.get(comando.size() - 1)));
        assertTrue(comando.stream().anyMatch(
                        p -> p.equals("-Dgestlab.home=" + homeEsperado())),
                "el hijo tiene que calcular el mismo gestlab.home que el padre");
        assertTrue(comando.get(0).toLowerCase(Locale.ROOT).contains("java"),
                "hay que relanzar con java/javaw, no con otro binario: " + comando.get(0));
    }

    @Test
    void elBinarioDeRelanzadoEsElJavaDelPropioJvm() {
        Path binario = GestlabUpdater.javaDeArranque();

        assertNotNull(binario);
        assertTrue(Files.isRegularFile(binario),
                "tiene que existir un javaw/java real para poder relanzar: " + binario);
    }

    @Test
    void elRelanzadorRealNoSeLanzaSiElJarNoExiste() {
        assertFalse(GestlabUpdater.relanzarPorProceso(null),
                "sin jar no hay nada que relanzar");
        assertFalse(GestlabUpdater.relanzarPorProceso(temp.resolve("no-existe.jar")),
                "relanzar un archivo que no existe devolveria false, no lanzaria");
    }

    // ── La carpeta de instalacion: solo lectura por defecto ──────────────

    @Test
    void sellarYAbrirLaCarpetaDejanLosArchivosSoloLectura() throws Exception {
        Assumptions.assumeTrue(esWindows(), "dos:readonly es un atributo de Windows");
        Path carpeta = temp.resolve("instalacion");
        Path archivo = carpeta.resolve(GestlabUpdater.NOMBRE_JAR);
        Files.createDirectories(carpeta);
        Files.write(archivo, "x".getBytes(StandardCharsets.UTF_8));

        GestlabUpdater.sellarCarpeta(carpeta);
        assertEquals(Boolean.TRUE, Files.getAttribute(archivo, "dos:readonly"),
                "por defecto el agente no se debe poder ni tocar");

        GestlabUpdater.abrirCarpeta(carpeta);
        assertEquals(Boolean.FALSE, Files.getAttribute(archivo, "dos:readonly"),
                "durante la actualizacion hay que poder escribir");
    }

    // ── Siembra del archivo local ────────────────────────────────────────

    @Test
    void siembraElJarInstaladoSoloSiElArchivoFalta() throws Exception {
        Path origen = temp.resolve("origen").resolve(GestlabUpdater.NOMBRE_JAR);
        Files.createDirectories(origen.getParent());
        Files.write(origen, "version instalada".getBytes(StandardCharsets.UTF_8));

        Path home = temp.resolve("home");
        Path destino = home.resolve(GestlabUpdater.NOMBRE_JAR);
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
        Configuration config = configConArchivo(home.resolve(GestlabUpdater.NOMBRE_JAR));

        GestlabUpdater.sembrarArchivoLocal(config, home, null);

        assertFalse(Files.exists(home.resolve(GestlabUpdater.NOMBRE_JAR)));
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

    @Test
    void elNombreDelJarEsElQueUsanElInstaladorYElConfig() {
        assertEquals("GestlabClient.jar", GestlabUpdater.NOMBRE_JAR,
                "lo fija shadowJar; si cambia hay que cambiarlo tambien en "
                        + "GenerarInstalador.wxs y en update4j/config.template.xml");
    }

    private static boolean esWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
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
