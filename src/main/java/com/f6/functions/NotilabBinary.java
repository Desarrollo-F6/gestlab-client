package com.f6.functions;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

import org.tinylog.Logger;

/**
 * Binarios de Message Notilab embebidos en el classpath (JAR) y extraidos a un
 * directorio escribible. Windows no puede ejecutar un .exe que vive dentro de
 * un JAR, y ademas WebView2Loader.dll debe quedar junto al .exe para que la
 * app Tauri arranque.
 */
final class NotilabBinary {

    static final String EXE = "message-notilab.exe";
    static final String DLL = "WebView2Loader.dll";

    private static final String RESOURCE_DIR = "/utils/";

    private NotilabBinary() {
    }

    /**
     * Directorio por defecto: el perfil del usuario, porque el JAR se instala en
     * Program Files, que no es escribible sin privilegios de administrador.
     */
    static File defaultDir() {
        return new File(System.getProperty("user.home"), ".gestlab/bin");
    }

    /**
     * Garantiza que los binarios esten extraidos en {@code dir} y devuelve la
     * ruta al .exe. Se re-extrae solo si cambio el tamano (p. ej. al actualizar
     * el cliente), para no reescribir los archivos en cada evento.
     */
    static File ensureExtracted(File dir) throws IOException {
        Files.createDirectories(dir.toPath());
        extract(dir, EXE);
        extract(dir, DLL);
        return new File(dir, EXE);
    }

    private static void extract(File dir, String name) throws IOException {
        byte[] data = readResource(name);
        File target = new File(dir, name);
        if (target.isFile() && target.length() == data.length) {
            return;
        }

        // Se escribe en un temporal y se renombra para no dejar un .exe a medias
        // si algo falla a mitad de la copia.
        File tmp = new File(dir, name + ".tmp");
        try {
            Files.write(tmp.toPath(), data);
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Files.deleteIfExists(tmp.toPath());
            if (!target.isFile()) {
                throw e;
            }
            // Falla si la version anterior sigue en uso: se conserva la existente.
            Logger.warn(e, "No se pudo actualizar {}; se usara la copia existente", name);
            return;
        }
        Logger.info("Extraido {} a {}", name, target.getAbsolutePath());
    }

    private static byte[] readResource(String name) throws IOException {
        try (InputStream in = NotilabBinary.class.getResourceAsStream(RESOURCE_DIR + name)) {
            if (in == null) {
                throw new IOException("Recurso no encontrado en el classpath: " + RESOURCE_DIR + name);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int read = in.read(buffer); read != -1; read = in.read(buffer)) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }
}
