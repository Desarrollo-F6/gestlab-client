package com.f6;

import java.awt.Image;
import java.awt.SystemTray;
import java.awt.Toolkit;
import java.awt.TrayIcon;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URL;
import java.util.jar.Manifest;

import javax.swing.JOptionPane;

import org.tinylog.Logger;

import com.f6.config.AppConfig;
import com.f6.functions.CommandRunner;
import com.f6.functions.Functions;
import com.f6.socket.SocketHandlers;

import io.socket.client.IO;
import io.socket.client.Socket;


public class Main {

    public static void main(String[] args) {
        try {
            Logger.info("Gestlab Client {} en {} (Java {})",
                    versionDelAgente(),
                    System.getProperty("os.name"),
                    System.getProperty("java.version"));

            if (!installTrayIcon()) {
                return;
            }

            AppConfig config = AppConfig.load();
            String machineName = InetAddress.getLocalHost().getHostName();

            Socket socket = IO.socket(config.getServerUrl());
            SocketHandlers handlers = new SocketHandlers(
                    new Functions(CommandRunner.system()),
                    machineName);
            handlers.register(socket);

            socket.connect();
            Logger.info("Conectando a {} como {}", config.getServerUrl(), machineName);
        } catch (Exception e) {
            Logger.error(e, "Error en main");
        }
    }

    private static boolean installTrayIcon() throws Exception {
        if (!SystemTray.isSupported()) {
            Logger.error("SystemTray no soportado");
            JOptionPane.showMessageDialog(null, "SystemTray is not supported", "Error", JOptionPane.ERROR_MESSAGE);
            return false;
        }

        URL iconUrl = Main.class.getResource("/icon.png");
        if (iconUrl == null) {
            Logger.warn("icon.png no encontrado en el classpath");
        }
        Image image = iconUrl != null
                ? Toolkit.getDefaultToolkit().createImage(iconUrl)
                : new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB);

        TrayIcon trayIcon = new TrayIcon(image, "Gestlab Client");
        trayIcon.setImageAutoSize(true);
        trayIcon.setToolTip("Gestlab Client " + versionDelAgente()
                + " - esperando ordenes del servidor");
        SystemTray.getSystemTray().add(trayIcon);
        Logger.info("Activado el SystemTray");
        return true;
    }

    /**
     * Version escrita en el manifest por Gradle ({@code Implementation-Version}).
     *
     * <p>Se lee del manifest y no de {@code Package.getImplementationVersion()}
     * porque el agente arranca desde un {@code URLClassLoader} que monta update4j
     * al actualizar: la version tiene que salir del jar que se acaba de instalar,
     * no de la copia que estuviera en memoria.</p>
     *
     * <p>{@code "desconocida"} es un valor valido: un manifest incompleto jamas
     * debe impedir que el agente arranque.</p>
     */
    static String versionDelAgente() {
        try {
            URL manifiesto = Main.class.getResource("/META-INF/MANIFEST.MF");
            if (manifiesto != null) {
                try (InputStream entrada = manifiesto.openStream()) {
                    String version = new Manifest(entrada)
                            .getMainAttributes()
                            .getValue("Implementation-Version");
                    if (version != null && !version.isBlank()) {
                        return version.trim();
                    }
                }
            }
        } catch (Exception e) {
            Logger.debug(e, "No se pudo leer Implementation-Version del manifest");
        }
        return "desconocida";
    }
}
