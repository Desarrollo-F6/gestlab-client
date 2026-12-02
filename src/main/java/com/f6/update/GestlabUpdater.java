package com.f6.update;

import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;

import org.tinylog.Logger;
import org.update4j.Archive;
import org.update4j.Configuration;
import org.update4j.FileMetadata;
import org.update4j.UpdateOptions;
import org.update4j.UpdateResult;

import com.f6.Main;

/**
 * Punto de entrada del agente: es lo que lanzan los accesos directos que deja
 * el instalador y, a la vez, el bootstrap de update4j.
 *
 * <p>El ciclo de actualizacion es:</p>
 * <ol>
 *   <li>Lee el {@code config.xml} de la ultima version publicada en los
 *       Releases de GitHub (URL fija, siempre apunta a la ultima).</li>
 *   <li>Compara el Adler32 de cada archivo con el que hay localmente y baja
 *       <b>unicamente lo que cambio</b> hacia
 *       {@code %LOCALAPPDATA%\GestlabClient}, primero a un zip y despues lo
 *       instala: si la descarga se corta, los archivos locales quedan
 *       intactos.</li>
 *   <li>Lanza {@link Main} desde los archivos ya actualizados.</li>
 * </ol>
 *
 * <p><b>Nunca se queda muerto por culpa de una actualizacion:</b> sin red, sin
 * release, con el XML roto o con update4j caido, termina arrancando la version
 * que ya esta instalada.</p>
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

    static final String NOMBRE_ZIP = "actualizacion.zip";

    static final int TIMEOUT_CONEXION_MS = 5_000;
    static final int TIMEOUT_LECTURA_MS = 15_000;

    private GestlabUpdater() {
    }

    public static void main(String[] args) {
        arrancar(GestlabUpdater::leerConfigRemota,
                GestlabUpdater::lanzarConUpdate4j,
                () -> Main.main(args));
    }

    /**
     * Nucleo del arranque, separado de {@code main} para poder probarlo sin
     * red y sin levantar el SystemTray.
     *
     * @param configRemota        lee el config.xml de GitHub
     * @param lanzadorUpdate4j    arranca la app desde los archivos ya actualizados
     * @param aplicacionInstalada arranca la app desde el jar instalado (respaldo)
     */
    static void arrancar(ConfigRemota configRemota,
                         Consumer<Configuration> lanzadorUpdate4j,
                         Runnable aplicacionInstalada) {
        if (Boolean.parseBoolean(System.getProperty(PROP_DESACTIVADO))) {
            Logger.info("Actualizaciones desactivadas ({}=true)", PROP_DESACTIVADO);
            aplicacionInstalada.run();
            return;
        }

        Path home = directorioDeActualizaciones();
        System.setProperty(PROP_HOME, home.toString());
        // update4j abre sus propias conexiones al descargar: sin esto una red
        // mala dejaria el agente colgado para siempre en el arranque.
        fijarTimeoutsDeRed();

        Configuration config = null;
        try {
            config = configRemota.leer(home);
        } catch (Throwable t) {
            Logger.warn(t, "No hay config remoto (sin red o sin release): "
                    + "se arranca la version instalada");
        }

        if (config != null) {
            sembrarArchivoLocal(config, home);
            actualizar(config, home);

            try {
                lanzadorUpdate4j.accept(config);
                return;
            } catch (Throwable t) {
                Logger.error(t, "update4j no pudo lanzar la aplicacion");
            }
        }

        aplicacionInstalada.run();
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
     * Arranca la aplicacion con los archivos que acaba de actualizar.
     *
     * <p>update4j monta el classloader de la app <b>sobre el context classloader
     * del proceso</b>, que es el que trae el jar instalado. Si lo dejamos, la app
     * se cargaria desde la version vieja y la actualizacion no se notaria nunca.
     * Por eso lo cambiamos por uno vacio colgado solo del platform loader.</p>
     */
    static void lanzarConUpdate4j(Configuration config) {
        ClassLoader anterior = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(aislar());
        try {
            config.launch();
        } finally {
            Thread.currentThread().setContextClassLoader(anterior);
        }
    }

    /** Classloader sin nada del jar instalado: solo ve lo que traiga la app. */
    static ClassLoader aislar() {
        return new URLClassLoader(new URL[0], ClassLoader.getPlatformClassLoader());
    }

    /**
     * Si en el directorio de actualizaciones todavia no esta el archivo que
     * declara el config, lo copia desde el jar instalado. Asi la primera
     * instalacion (o una PC que arranco sin red) no tiene que bajarse 30 MB:
     * solo se descarga cuando el checksum del release es distinto.
     */
    static void sembrarArchivoLocal(Configuration config, Path home) {
        sembrarArchivoLocal(config, home, jarInstalado());
    }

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
     * Donde viven los archivos que descarga update4j: por usuario y escribible
     * (Program Files no lo es). Si {@code gestlab.home} ya esta definida se
     * respeta.
     */
    static Path directorioDeActualizaciones() {
        String explicito = System.getProperty(PROP_HOME);
        if (explicito != null && !explicito.isBlank()) {
            return Path.of(explicito);
        }
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData != null && !localAppData.isBlank()) {
            return Path.of(localAppData, "GestlabClient");
        }
        return Path.of(System.getProperty("user.home"), ".gestlab", "updates");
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
}
