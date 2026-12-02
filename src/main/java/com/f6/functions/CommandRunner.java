package com.f6.functions;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/** Abstraccion sobre la ejecucion de procesos del SO, para poder mockearla en tests. */
public interface CommandRunner {

    void run(String... command) throws IOException;

    /** Igual que {@link #run}, pero con un directorio de trabajo propio. */
    default void runIn(File workingDirectory, String... command) throws IOException {
        run(command);
    }

    /**
     * Ejecuta el proceso, espera a que termine y devuelve la salida combinada
     * (stdout + stderr) recortada. Es lo que necesita Peripheral, que tiene que
     * leer el conteo que imprime PowerShell.
     */
    String runCapture(String... command) throws IOException;

    /** Implementacion real: lanza el proceso sin esperar a que termine. */
    static CommandRunner system() {
        return new CommandRunner() {

            @Override
            public void run(String... command) throws IOException {
                start(null, command);
            }

            @Override
            public void runIn(File workingDirectory, String... command) throws IOException {
                start(workingDirectory, command);
            }

            @Override
            public String runCapture(String... command) throws IOException {
                ProcessBuilder builder = new ProcessBuilder(command);
                // PowerShell avisa por stderr: se une al stdout para no perderlo.
                builder.redirectErrorStream(true);
                Process process = builder.start();

                // Se lee primero y se espera despues: si se hiciera al reves, el
                // buffer del SO se llenaria y el proceso quedaria bloqueado.
                String salida = readAll(process.getInputStream());
                try {
                    process.waitFor();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrumpido esperando la salida de " + command[0], e);
                }
                return salida.trim();
            }

            private void start(File workingDirectory, String... command) throws IOException {
                ProcessBuilder builder = new ProcessBuilder(command);
                if (workingDirectory != null) {
                    builder.directory(workingDirectory);
                }
                builder.inheritIO().start();
            }

            /** Java 8: InputStream.readAllBytes() es de Java 9. */
            private String readAll(InputStream in) throws IOException {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int read = in.read(buffer); read != -1; read = in.read(buffer)) {
                    out.write(buffer, 0, read);
                }
                in.close();
                return new String(out.toByteArray(), "UTF-8");
            }
        };
    }
}
