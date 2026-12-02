package com.f6.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.update4j.Configuration;
import org.update4j.FileMetadata;

/**
 * Valida la plantilla real del repositorio: si alguien cambia los elementos o
 * el orden, el config que publica CI deja de leerse en las PCs y las
 * actualizaciones se caen en silencio.
 */
class ConfigUpdate4jTest {

    private static final String VERSION = "9.9.9";
    private static final String CHECKSUM = "deadbeef";

    @AfterEach
    void limpiar() {
        System.clearProperty(GestlabUpdater.PROP_HOME);
    }

    @Test
    void laPlantillaSeLeeConUpdate4jYResuelveTodo() throws Exception {
        Path home = Path.of("C:/Users/prueba/AppData/Local/GestlabClient");
        System.setProperty(GestlabUpdater.PROP_HOME, home.toString());

        String xml = plantilla()
                .replace("@BASE_URI@",
                        "https://github.com/Desarrollo-F6/gestlab-client/releases/download/v"
                                + VERSION + "/")
                .replace("@ARCHIVO@", "GestlabClient.jar")
                .replace("@SIZE@", "12345")
                .replace("@CHECKSUM@", CHECKSUM)
                .replace("@VERSION@", VERSION);

        Configuration config = Configuration.read(new StringReader(xml));

        assertEquals("com.f6.Main", config.getResolvedProperty("default.launcher.main.class"),
                "la app se lanza por su main, no por el del bootstrap");

        assertEquals(1, config.getFiles().size(), "un solo archivo: el fat jar");
        FileMetadata archivo = config.getFiles().get(0);

        assertEquals("https://github.com/Desarrollo-F6/gestlab-client/releases/download/v"
                + VERSION + "/GestlabClient.jar", archivo.getUri().toString());
        assertEquals(home.resolve("GestlabClient.jar"), archivo.getPath(),
                "los archivos descargados viven en gestlab.home, no en Program Files "
                        + "(eso no es escribible para el usuario)");
        assertEquals(Long.parseLong(CHECKSUM, 16), archivo.getChecksum(),
                "update4j guarda el Adler32 en hexadecimal");
        assertEquals(12345L, archivo.getSize());
        assertTrue(archivo.isClasspath(), "la app se carga en el classpath, no en el module path");
        assertEquals(VERSION, archivo.getComment(), "el comentario deja la version visible");
    }

    @Test
    void laPlantillaNoLeQuedaNingunMarcadorSinSustituir() throws Exception {
        System.setProperty(GestlabUpdater.PROP_HOME, "C:/temp");
        String xml = plantilla()
                .replace("@BASE_URI@", "https://example.com/")
                .replace("@ARCHIVO@", "GestlabClient.jar")
                .replace("@SIZE@", "1")
                .replace("@CHECKSUM@", "1")
                .replace("@VERSION@", "0.0.0");

        assertTrue(!xml.contains("@BASE_URI@") && !xml.contains("@CHECKSUM@"),
                "los marcadores de CI deben sustituirse todos");
        // ${gestlab.home} si se queda: la resuelve la PC, no CI.
        assertTrue(xml.contains("${gestlab.home}"));
    }

    private String plantilla() throws Exception {
        Path archivo = buscarPlantilla();
        return Files.readString(archivo, StandardCharsets.UTF_8);
    }

    /** La plantilla esta en la raiz del proyecto; los IDE no siempre arrancan ahi. */
    private Path buscarPlantilla() throws Exception {
        Path directo = Path.of("update4j", "config.template.xml");
        if (Files.isRegularFile(directo)) {
            return directo;
        }
        Path cursor = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (cursor != null) {
            Path candidato = cursor.resolve("update4j").resolve("config.template.xml");
            if (Files.isRegularFile(candidato)) {
                return candidato;
            }
            cursor = cursor.getParent();
        }
        throw new IllegalStateException("No se encontro update4j/config.template.xml");
    }
}
