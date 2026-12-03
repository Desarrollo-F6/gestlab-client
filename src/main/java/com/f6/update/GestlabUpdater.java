package com.f6.update;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;

import org.tinylog.Logger;
import org.update4j.Archive;
import org.update4j.Configuration;
import org.update4j.FileMetadata;
import org.update4j.UpdateOptions;
import org.update4j.UpdateResult;

import com.f6.Main;

/**
 * Punto de entrada del agente: es lo que lanzan los accesos directos y el
 * autostart que deja el instalador y, a la vez, el bootstrap de update4j.
 *
 * <p>El ciclo de actualizacion es:</p>
 * <ol>
 *   <li>Lee el {@code config.xml} de la ultima version publicada en los
 *       Releases de GitHub (URL fija, siempre apunta a la ultima).</li>
 *   <li>Compara el Adler32 de cada archivo con el que hay localmente y baja
 *       <b>unicamente lo que cambio</b> hacia {@code gestlab.home}, primero a
 *       un zip y despues lo instala: si la descarga se corta, los archivos
 *       locales quedan intactos.</li>
 *   <li>Arranca la aplicacion en <b>otro proceso</b>
 *       ({@code javaw -jar <gestlab.home>/GestlabClient.jar}) y este bootstrap
 *       termina.</li>
 * </ol>
 *
 * <p><b>Por que otro proceso y no en el mismo:</b> update4j instala los
 * archivos con {@code secureMoveFile}, que <i>borra</i> el destino; Windows se
 * niega a borrar el archivo que esta ejecutando el proceso, de modo que el
 * arrancador jamas puede pisarse a si mismo. Y lanzar la app en el mismo JVM
 * obligaria a cargar {@code com.f6.Main} desde el jar viejo (el classloader del
 * proceso ya lo trae), con lo que la actualizacion nunca se notaria. Con un
 * proceso nuevo las dos cosas quedan resueltas: el jar que se ejecuta es
 * siempre el recien instalado.</p>
 *
 * <p>El proceso hijo ve {@code -Dgestlab.home} en la linea de comandos, asi que
 * calcula exactamente el mismo directorio que el padre y no hay que
 * descubrirlo dos veces.</p>
 *
 * <p><b>Nunca se queda muerto por culpa de una actualizacion:</b> sin red, sin
 * release, con el XML roto, con update4j caido o si no se puede relanzar el
 * proceso nuevo, termina arrancando la version que ya esta instalada.</p>
 *
 * <p>Desactivar en desarrollo o CI: {@code -Dgestlab.update.disabled=true}.</p>
 */
public final class GestlabUpdater {

    /** Config remota: la URL fija del "latest" de los Releases del repo. */
    static final String CONFIG_REMOTA =
            "https://github.com/Desarrollo-F6/gestlab-client/releases/latest/download/config.xml";

    /**
     * Propiedad de sistema que el {@code config.xml} usa como
     * {@code ${gestlab.home}} para saber donde viven los archivos descargados.
     * Si ya esta definida, se respeta: sirve para apuntar a otro directorio.
     */
    static final String PROP_HOME = "gestlab.home";

    /** {@code -Dgestlab.update.disabled=true} salta toda la consulta. */
    static final String PROP_DESACTIVADO = "gestlab.update.disabled";

    /**
     * Nombre del fat jar. Tiene que ser el mismo en el instalador (WiX), en el
     * {@code config.xml} que publica CI y aqui: de el depende que el bootstrap
     * sepa reconocer su propio archivo y que {@link #sembrarArchivoLocal} sepa
     * que copiar.
     */
    static final String NOMBRE_JAR = "GestlabClient.jar";

    static final String NOMBRE_ZIP = "actualizacion.zip";

    /** Subcarpeta de una instalacion en un sitio escribible (ThawSpace...). */
    static final String SUBCARPETA_ACTUALIZACIONES = "updates";

    static final int TIMEOUT_CONEXION_MS = 5_000;
    static final int TIMEOUT_LECTURA_MS = 15_000;

    private GestlabUpdater() {
    }

    public static void main(String[] args) {
        boolean relanzado = arrancar(GestlabUpdater::leerConfigRemota,
                GestlabUpdater::relanzarPorProceso,
                () -> Main.main(args));
        if (relanzado) {
            // El proceso nuevo (javaw -jar <jar de actualizaciones>) ya arranco
            // la aplicacion: este bootstrap termina para que no haya dos
            // agentes con dos bandejas. System.exit para no dejar ningun hilo
            // de este JVM (tinylog) vivo.
            System.exit(0);
        }
    }

    /**
     * Nucleo del arranque, separado de {@code main} para poder probarlo sin
     * red y sin levantar el SystemTray.
     *
     * @param configRemota        lee el config.xml de GitHub
     * @param relanzador          arranca la aplicacion en otro proceso
     * @param aplicacionInstalada arranca la app en este mismo proceso (respaldo)
     * @return {@code true} si la aplicacion se lanzo en otro proceso y este
     *         JVM debe terminar
     */
    static boolean arrancar(ConfigRemota configRemota,
                            Relanzador relanzador,
                            Runnable aplicacionInstalada) {
        return arrancar(configRemota, relanzador, aplicacionInstalada, jarInstalado());
    }

    /**
     * Variante con el jar origen explicito: es la que se prueba (en los tests
     * el jar de verdad es una carpeta de clases, no un archivo).
     */
    static boolean arrancar(ConfigRemota configRemota,
                            Relanzador relanzador,
                            Runnable aplicacionInstalada,
                            Path propio) {
        Path home = directorioDeActualizaciones(propio);
        // Hay que fijarla ANTES de leer el config: update4j resuelve
        // ${gestlab.home} mientras parsea y si no esta, revienta con
        // "Could not resolve property 'gestlab.home'".
        System.setProperty(PROP_HOME, home.toString());

        if (Boolean.parseBoolean(System.getProperty(PROP_DESACTIVADO))) {
            Logger.info("Actualizaciones desactivadas ({}=true)", PROP_DESACTIVADO);
            sellar(instalacionDe(propio));
            sellar(home);
            aplicacionInstalada.run();
            return false;
        }

        // update4j abre sus propias conexiones al descargar: sin esto una red
        // mala dejaria el agente colgado para siempre en el arranque.
        fijarTimeoutsDeRed();

        // Este proceso ES la aplicacion ya actualizada: no hay nada que
        // descargar ni que relanzar (es lo que ve el hijo tras el arranque).
        Path objetivo = home.resolve(NOMBRE_JAR);
        if (propio != null && mismoArchivo(propio, objetivo)) {
            Logger.info("Arrancando la aplicacion desde {}", propio);
            aplicacionInstalada.run();
            return false;
        }

        Configuration config = null;
        try {
            config = configRemota.leer(home);
        } catch (Throwable t) {
            Logger.warn(t, "No hay config remoto (sin red o sin release): "
                    + "se arranca la version instalada");
        }

        if (config == null) {
            sellar(instalacionDe(propio));
            sellar(home);
            aplicacionInstalada.run();
            return false;
        }

        // update4j se niega a borrar/escribir un archivo de solo lectura, que
        // es como queda la carpeta por defecto: se abre unicamente mientras
        // dura la actualizacion y en cuanto termina se vuelve a sellar.
        abrirCarpeta(home);
        sembrarArchivoLocal(config, home, propio);
        actualizar(config, home);
        sellar(instalacionDe(propio));
        sellar(home);

        if (relanzador.relanzar(objetivo)) {
            return true;
        }
        Logger.warn("No se pudo relanzar la aplicacion en un proceso nuevo; "
                + "se arranca la version instalada en este mismo proceso");
        aplicacionInstalada.run();
        return false;
    }

    /** Lee y parsea el config.xml del ultimo Release. */
    static Configuration leerConfigRemota(Path home) throws Exception {
        URLConnection conexion = URI.create(CONFIG_REMOTA).toURL().openConnection();
        conexion.setConnectTimeout(TIMEOUT_CONEXION_MS);
        conexion.setReadTimeout(TIMEOUT_LECTURA_MS);
        try (Reader lector = new InputStreamReader(conexion.getInputStream(), StandardCharsets.UTF_8)) {
            return Configuration.read(lector);
        }
    }

    /**
     * Baja a un zip lo que este desactualizado y solo despues lo instala.
     *
     * <p>update4j <b>no lanza excepcion</b>: el fallo viene en
     * {@link UpdateResult#getException()}. Si algo falla se sigue adelante
     * con lo local, que sigue siendo una version valida del agente.</p>
     */
    static void actualizar(Configuration config, Path home) {
        Path zip = home.resolve(NOMBRE_ZIP);
        try {
            Files.createDirectories(home);
            Files.deleteIfExists(zip);

            UpdateResult resultado = config.update(UpdateOptions.archive(zip));
            Throwable fallo = resultado.getException();
            if (fallo != null) {
                Logger.warn(fallo, "No se pudo descargar la actualizacion; "
                        + "se arranca con lo que hay local");
                return;
            }
            if (!Files.exists(zip)) {
                Logger.info("Ya se esta en la ultima version publicada ({})", home);
                return;
            }
            Archive.read(zip).install();
            Logger.info("Actualizacion instalada en {}", home);
        } catch (Throwable t) {
            Logger.warn(t, "No se pudo instalar la actualizacion; "
                    + "se arranca con lo que hay local");
        } finally {
            borrar(zip);
        }
    }

    /**
     * Arranca la aplicacion en <b>otro proceso</b> apuntando al jar de
     * actualizaciones y devuelve {@code true} si arranco.
     *
     * <p>Este es el corazon del arreglo: el jar que ejecuta el nuevo proceso
     * es el que acaba de instalar update4j, asi que la app arranca con el
     * codigo nuevo sin pelearse con el classloader del bootstrap ni con el
     * archivo que este proceso tiene abierto.</p>
     */
    static boolean relanzarPorProceso(Path jar) {
        if (jar == null || !Files.isRegularFile(jar)) {
            Logger.warn("No hay jar que relanzar en {}", jar);
            return false;
        }
        try {
            Process proceso = new ProcessBuilder(comandoDeRelanzado(jar)).start();
            Logger.info("Relanzando la aplicacion (PID {}) desde {}", proceso.pid(), jar);
            return true;
        } catch (Throwable t) {
            Logger.error(t, "No se pudo relanzar la aplicacion desde {}", jar);
            return false;
        }
    }

    /**
     * Linea de comandos del proceso hijo. {@code -Dgestlab.home} va antes de
     * {@code -jar} para que el hijo calcule exactamente el mismo directorio
     * que este proceso.
     */
    static List<String> comandoDeRelanzado(Path jar) {
        String binario = javaDeArranque().toString();
        String home = System.getProperty(PROP_HOME, "");
        if (home.isBlank()) {
            return List.of(binario, "-jar", jar.toString());
        }
        return List.of(binario, "-Dgestlab.home=" + home, "-jar", jar.toString());
    }

    /**
     * El {@code javaw} del propio JVM (sin consola, que es lo que le corresponde
     * a un agente de bandeja); si no, el {@code java} del mismo {@code java.home}
     * y, en ultimo caso, lo que haya en el {@code PATH}.
     */
    static Path javaDeArranque() {
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        String javaw = windows ? "javaw.exe" : "javaw";
        Path javaHome = Path.of(System.getProperty("java.home", "."));
        Path candidato = javaHome.resolve("bin").resolve(javaw);
        if (Files.isRegularFile(candidato)) {
            return candidato;
        }
        candidato = javaHome.resolve("bin").resolve(windows ? "java.exe" : "java");
        if (Files.isRegularFile(candidato)) {
            return candidato;
        }
        return Path.of(javaw);
    }

    /**
     * Si en el directorio de actualizaciones todavia no esta el archivo que
     * declara el config, lo copia desde el jar instalado. Asi la primera
     * instalacion (o una PC que arranco sin red) no tiene que bajarse 30 MB:
     * solo se descarga cuando el checksum del release es distinto.
     */
    static void sembrarArchivoLocal(Configuration config, Path home, Path origen) {
        if (origen == null || !Files.isRegularFile(origen)) {
            return;
        }
        String nombreOrigen = origen.getFileName().toString();
        for (FileMetadata archivo : config.getFiles()) {
            Path destino = archivo.getPath();
            if (destino == null || !nombreOrigen.equals(destino.getFileName().toString())) {
                continue;
            }
            if (Files.exists(destino)) {
                // Ya hay una version (posiblemente mas nueva): no se toca.
                continue;
            }
            try {
                Files.createDirectories(destino.getParent());
                Files.copy(origen, destino, StandardCopyOption.REPLACE_EXISTING);
                Logger.info("Sembrado {} desde el jar instalado (sin descargar)", destino);
            } catch (Throwable t) {
                Logger.warn(t, "No se pudo sembrar {}; update4j lo bajara solo", destino);
            }
        }
    }

    /** El jar desde el que se esta ejecutando este proceso, o null si no es un jar. */
    static Path jarInstalado() {
        try {
            URL ubicacion = GestlabUpdater.class.getProtectionDomain().getCodeSource().getLocation();
            if (ubicacion == null) {
                return null;
            }
            Path propio = Path.of(ubicacion.toURI());
            return Files.isRegularFile(propio) ? propio : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Donde viven los archivos que descarga update4j.
     *
     * <p>Orden:</p>
     * <ol>
     *   <li>Si {@code gestlab.home} ya esta definida se respeta (es lo que
     *       usa el proceso padre para pasarselo al hijo con {@code -D}).</li>
     *   <li>Si el jar ya vive en un directorio de actualizaciones, ese mismo:
     *       no se puede anidar {@code updates/updates}.</li>
     *   <li>Si la instalacion esta en Program Files (o en el propio
     *       {@code LOCALAPPDATA}), {@code %LOCALAPPDATA%\GestlabClient}: Program
     *       Files no es escribible para el usuario de la PC.</li>
     *   <li>Cualquier otra cosa (la ThawSpace de DeepFreeze, por ejemplo):
     *       las actualizaciones van <b>al lado</b> de la instalacion, en
     *       {@code updates/}. DeepFreeze borra {@code C:} en cada reinicio, de
     *       modo que dejarlas en {@code LOCALAPPDATA} seria perderlas siempre.
     * </ol>
     */
    static Path directorioDeActualizaciones() {
        return directorioDeActualizaciones(jarInstalado());
    }

    static Path directorioDeActualizaciones(Path propio) {
        String explicito = System.getProperty(PROP_HOME);
        if (explicito != null && !explicito.isBlank()) {
            return Path.of(explicito);
        }

        String localAppData = System.getenv("LOCALAPPDATA");
        Path porDefecto = (localAppData != null && !localAppData.isBlank())
                ? Path.of(localAppData, "GestlabClient")
                : null;

        Path dir = propio != null ? propio.getParent() : null;
        if (dir != null) {
            if (esDeNombre(dir, SUBCARPETA_ACTUALIZACIONES)) {
                return dir;
            }
            if (porDefecto != null && mismaRuta(dir, porDefecto)) {
                return dir;
            }
            if (!esDeProgramFiles(dir)) {
                return dir.resolve(SUBCARPETA_ACTUALIZACIONES);
            }
        }
        if (porDefecto != null) {
            return porDefecto;
        }
        return Path.of(System.getProperty("user.home"), ".gestlab", SUBCARPETA_ACTUALIZACIONES);
    }

    /**
     * Quita el atributo de solo lectura de todo el arbol. Hace falta antes de
     * actualizar: Windows se niega a borrar o sobreescribir un archivo de solo
     * lectura y update4j hace las dos cosas al instalar.
     */
    static void abrirCarpeta(Path raiz) {
        cambiarSoloLectura(raiz, false, "abrir");
    }

    /** Deja el arbol en solo lectura: es el estado normal de la carpeta. */
    static void sellarCarpeta(Path raiz) {
        cambiarSoloLectura(raiz, true, "sellar");
    }

    private static void cambiarSoloLectura(Path raiz, boolean soloLectura, String accion) {
        if (raiz == null || !Files.isDirectory(raiz)) {
            return;
        }
        try {
            Files.walkFileTree(raiz, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path archivo, BasicFileAttributes atributos) {
                    fijarSoloLectura(archivo, soloLectura);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path directorio, IOException fallo) {
                    if (fallo != null) {
                        return FileVisitResult.CONTINUE;
                    }
                    fijarSoloLectura(directorio, soloLectura);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (Throwable t) {
            Logger.debug(t, "No se pudo {} la carpeta {}", accion, raiz);
        }
    }

    private static void fijarSoloLectura(Path ruta, boolean soloLectura) {
        try {
            Files.setAttribute(ruta, "dos:readonly", soloLectura);
        } catch (Throwable t) {
            // En Program Files hace falta ser administrador: ahi ya protegen
            // las ACLs de Windows, asi que no es un problema.
            Logger.debug(t, "No se pudo fijar dos:readonly en {}", ruta);
        }
    }

    /**
     * Sella la carpeta en la que se instalo el agente, salvo que sea Program
     * Files (protegido por ACLs y ademas inaccesible para el usuario de la PC).
     */
    private static void sellar(Path raiz) {
        if (raiz == null || esDeProgramFiles(raiz)) {
            return;
        }
        sellarCarpeta(raiz);
    }

    private static Path instalacionDe(Path propio) {
        return propio != null ? propio.getParent() : null;
    }

    /** Dos caminos al mismo archivo, tolerando que alguno de los dos falte. */
    static boolean mismoArchivo(Path a, Path b) {
        if (a == null || b == null) {
            return false;
        }
        try {
            return Files.isSameFile(a, b);
        } catch (Throwable t) {
            return mismaRuta(a, b);
        }
    }

    private static boolean mismaRuta(Path a, Path b) {
        return a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
    }

    private static boolean esDeNombre(Path dir, String nombre) {
        Path nombreReal = dir.getFileName();
        return nombreReal != null && nombreReal.toString().equalsIgnoreCase(nombre);
    }

    /** {@code true} si el directorio esta dentro de Program Files (o su variente x86). */
    static boolean esDeProgramFiles(Path dir) {
        return estaBajo(dir, pathDeEntorno("ProgramFiles"))
                || estaBajo(dir, pathDeEntorno("ProgramFiles(x86)"))
                || estaBajo(dir, pathDeEntorno("ProgramW6432"));
    }

    private static Path pathDeEntorno(String variable) {
        String valor = System.getenv(variable);
        return (valor == null || valor.isBlank()) ? null : Path.of(valor);
    }

    private static boolean estaBajo(Path dir, Path raiz) {
        if (dir == null || raiz == null) {
            return false;
        }
        return dir.toAbsolutePath().normalize().startsWith(raiz.toAbsolutePath().normalize());
    }

    private static void borrar(Path zip) {
        try {
            Files.deleteIfExists(zip);
        } catch (Throwable t) {
            Logger.debug(t, "No se pudo borrar {}", zip);
        }
    }

    private static void fijarTimeoutsDeRed() {
        try {
            System.setProperty("sun.net.client.defaultConnectTimeout",
                    String.valueOf(TIMEOUT_CONEXION_MS));
            System.setProperty("sun.net.client.defaultReadTimeout",
                    String.valueOf(TIMEOUT_LECTURA_MS));
        } catch (Throwable t) {
            Logger.warn(t, "No se pudieron fijar los timeouts de red");
        }
    }

    /** Lo que hace el bootstrap con el config remoto. */
    @FunctionalInterface
    interface ConfigRemota {
        Configuration leer(Path home) throws Exception;
    }

    /**
     * Arranca la aplicacion en un proceso nuevo. Es una costura a probar: en
     * los tests se sustituye por un doble, porque el real spawnnea javaw y
     * mata este proceso.
     */
    @FunctionalInterface
    interface Relanzador {
        boolean relanzar(Path jar);
    }
}
