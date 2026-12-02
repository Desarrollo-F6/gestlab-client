package org.example;

import oshi.SystemInfo;
import oshi.hardware.*;
import oshi.software.os.*;
import oshi.software.os.OperatingSystem;
import javax.swing.*;
import javax.swing.text.BadLocationException;
import javax.swing.text.Style;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.*;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public class EyeSpy extends JFrame {
    private JTextPane systemInfoText;
    private final SystemInfo systemInfo;
    private final HardwareAbstractionLayer hardware;
    private final OperatingSystem operatingSystem;

    public EyeSpy() {
        systemInfo = new SystemInfo();
        hardware = systemInfo.getHardware();
        operatingSystem = systemInfo.getOperatingSystem();

        initializeGUI();
        displayComputerInfo();
    }

//Gui
    private void initializeGUI() {
        setTitle("EyeSpy");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setResizable(false);
        setSize(600, 700);
        setMinimumSize(new Dimension(600, 600));
        setMaximumSize(new Dimension(600, 600));

        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            UIManager.put("Panel.background", new Color(33, 37, 41));
            UIManager.put("TextPane.background", new Color(52, 58, 64));
            UIManager.put("TextPane.foreground", Color.WHITE);
            UIManager.put("Label.foreground", Color.WHITE);
        } catch (Exception e) {
            e.printStackTrace();
        }

        // ICON
        try {
            String scriptDir = System.getProperty("user.dir");
            ImageIcon icon = new ImageIcon(Paths.get(scriptDir, "eye.ico").toString());
            Image image = icon.getImage().getScaledInstance(32, 32, Image.SCALE_SMOOTH);
            setIconImage(image);
        } catch (Exception e) {
            System.err.println("No se pudo cargar el icono: " + e.getMessage());
        }

        createMenuBar();

        JPanel frame = new JPanel();
        frame.setLayout(new BorderLayout());
        frame.setBackground(new Color(33, 37, 41));
        frame.setBorder(BorderFactory.createEmptyBorder(20, 20, 20, 20));

        JLabel systemInfoLabel = new JLabel("Información del sistema:");
        systemInfoLabel.setFont(new Font("Arial", Font.BOLD, 16));
        systemInfoLabel.setForeground(Color.WHITE);
        systemInfoLabel.setHorizontalAlignment(SwingConstants.CENTER);
        frame.add(systemInfoLabel, BorderLayout.NORTH);

        //text
        systemInfoText = new JTextPane();
        systemInfoText.setFont(new Font("consolas", Font.BOLD, 13));
        systemInfoText.setBackground(new Color(52, 58, 64));
        systemInfoText.setForeground(Color.WHITE);
        systemInfoText.setEditable(false);

        JScrollPane scrollPane = new JScrollPane(systemInfoText);
        scrollPane.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        scrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scrollPane.setBorder(BorderFactory.createEmptyBorder(5, 0, 5, 0));
        frame.add(scrollPane, BorderLayout.CENTER);

        add(frame);

        //F5 para actualizar
        KeyStroke f5KeyStroke = KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0);
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(f5KeyStroke, "refresh");
        getRootPane().getActionMap().put("refresh", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                displayComputerInfo();
            }
        });

        setLocationRelativeTo(null);
    }

    private void createMenuBar() {
        JMenuBar menubar = new JMenuBar();

        // Menú
        JMenu fileMenu = new JMenu("Archivo");

        JMenuItem updateItem = new JMenuItem("Actualizar             F5");
        updateItem.addActionListener(e -> displayComputerInfo());
        fileMenu.add(updateItem);

        JMenuItem copyItem = new JMenuItem("Copiar texto");
        copyItem.addActionListener(e -> copyText());
        fileMenu.add(copyItem);

        fileMenu.addSeparator();

        JMenuItem exitItem = new JMenuItem("Salir                  Alt+F4");
        exitItem.addActionListener(e -> exitApp());
        fileMenu.add(exitItem);

        menubar.add(fileMenu);

        //Ayuda
        JMenu helpMenu = new JMenu("Ayuda");
        JMenuItem aboutItem = new JMenuItem("Acerca de EyeSpy");
        aboutItem.addActionListener(e -> about());
        helpMenu.add(aboutItem);

        menubar.add(helpMenu);

        setJMenuBar(menubar);
    }

    private String getComputerInfo(String hostname) {
        StringBuilder infoText = new StringBuilder();
        String drivesText = "";

        try {
            // Dominio completo
            String fqdn = InetAddress.getLocalHost().getCanonicalHostName();

            // RAM
            GlobalMemory memory = hardware.getMemory();
            long ramTotal = Math.round((double) memory.getTotal() / (1024 * 1024 * 1024));
            String ramText = String.format("RAM Total: %d GB\n", ramTotal);

            // Porcentaje de uso de la memoria RAM
            long ramUsed = memory.getTotal() - memory.getAvailable();
            double ramUsage = (double) ramUsed / memory.getTotal() * 100;
            String ramUsageText = String.format("Uso de la memoria RAM: %.1f%%\n", ramUsage);

            // Sistema operativo
            String osName = System.getProperty("os.name");
            String osVersion = System.getProperty("os.version");

            // Arquitectura
            String arch = System.getProperty("os.arch");
            if (arch.contains("64")) {
                arch = "64-bit";
            } else {
                arch = "32-bit";
            }

            // Procesador
            CentralProcessor processor = hardware.getProcessor();
            String cpuBrand = processor.getProcessorIdentifier().getName();

            // Frecuencia del procesador
            long cpuFreq = processor.getMaxFreq() / 1000000; // Convertir a MHz y luego a GHz
            double cpuFreqGHz = cpuFreq / 1000.0;
            String cpuFreqText = String.format("Frecuencia del procesador: %.2f GHz\n", cpuFreqGHz);

            // Información de la BIOS
            ComputerSystem computerSystem = hardware.getComputerSystem();
            Firmware firmware = computerSystem.getFirmware();
            String biosVersion = firmware.getVersion();

            // Unidades de almacenamiento
            List<HWDiskStore> diskStores = hardware.getDiskStores();
            StringBuilder drivesTextBuilder = new StringBuilder();
            File[] drives = File.listRoots();

            for (File drive : drives) {
                String diskName = drive.getAbsolutePath();
                if (drive.exists()) {
                    try {
                        if (drive.canRead()) {
                            long totalSpace = drive.getTotalSpace();
                            double totalSizeGb = totalSpace / (1024.0 * 1024.0 * 1024.0);
                            drivesTextBuilder.append(String.format("Disco %s: %.2f GB\n", diskName, totalSizeGb));
                        } else {
                            drivesTextBuilder.append(String.format("Error al acceder a %s: No se puede leer la unidad\n", diskName));
                        }
                    } catch (Exception e) {
                        drivesTextBuilder.append(String.format("Error al obtener información de %s: %s\n", diskName, e.getMessage()));
                    }
                }
            }
            drivesText = drivesTextBuilder.toString();

            // Tarjetas gráficas
            List<GraphicsCard> graphicsCards = hardware.getGraphicsCards();
            StringBuilder gpuNamesText = new StringBuilder();
            for (GraphicsCard gpu : graphicsCards) {
                gpuNamesText.append(gpu.getName()).append("\n");
            }
            if (gpuNamesText.length() == 0) {
                gpuNamesText.append("No se detectaron tarjetas gráficas\n");
            }

            // Deepfreeze y Veyon instalados
            List<OSProcess> processes = operatingSystem.getProcesses();
            boolean dfservRunning = false;
            boolean veyonRunning = false;

            for (OSProcess process : processes) {
                String processName = process.getName().toLowerCase();
                if (processName.contains("dfserv")) {
                    dfservRunning = true;
                }
                if (processName.contains("veyon-service")) {
                    veyonRunning = true;
                }
            }

            String dfservText = String.format("DeepFreeze en ejecución: %s\n", dfservRunning);
            String veyonText = String.format("veyon-service.exe en ejecución: %s\n", veyonRunning);

            // Serial
            String computerSn = computerSystem.getSerialNumber();
            if (computerSn == null || computerSn.trim().isEmpty()) {
                computerSn = "No disponible";
            }

            // Dirección IPv4, IPv6, máscara de subred y dirección física
            List<String> ipInfo = new ArrayList<>();
            List<NetworkIF> networkIFs = hardware.getNetworkIFs();

            for (NetworkIF networkIF : networkIFs) {
                String[] ipv4Addresses = networkIF.getIPv4addr();
                String[] ipv6Addresses = networkIF.getIPv6addr();

                // Obtener las máscaras de subred como Short[]
                Short[] subnetMasksShort = networkIF.getSubnetMasks();

                // Convertir Short[] a String[]
                String[] subnetMasks = new String[subnetMasksShort.length];
                for (int i = 0; i < subnetMasksShort.length; i++) {
                    subnetMasks[i] = subnetMasksShort[i].toString();
                }

                String macAddress = networkIF.getMacaddr();
                String interfaceName = networkIF.getName();

                for (int i = 0; i < ipv4Addresses.length; i++) {
                    String subnet = (i < subnetMasks.length) ? subnetMasks[i] : "N/A";
                    ipInfo.add(String.format("IPv4 (%s): %s/%s", interfaceName, ipv4Addresses[i], subnet));
                }

                for (String ipv6 : ipv6Addresses) {
                    ipInfo.add(String.format("IPv6 (%s): %s", interfaceName, ipv6));
                }

                if (!macAddress.isEmpty()) {
                    ipInfo.add(String.format("Dirección física (%s): %s", interfaceName, macAddress));
                }
            }

            // Verificar conectividad a Internet
            boolean hasInternet = hasInternet();

            // Texto de información
            DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
            infoText.append(String.format("Fecha y hora actual: %s\n", LocalDateTime.now().format(formatter)));
            infoText.append(String.format("Número de serie de la computadora: %s\n", computerSn));
            infoText.append(String.format("Hostname: %s\n", hostname));
            infoText.append(ramText);
            infoText.append(ramUsageText);
            infoText.append(String.format("Sistema Operativo: %s %s\n", osName, osVersion));
            infoText.append(String.format("Arquitectura: %s\n", arch));
            infoText.append(String.format("Procesador: %s\n", cpuBrand));
            infoText.append(cpuFreqText);
            infoText.append(String.format("Versión de la BIOS: %s\n", biosVersion));
            infoText.append("---\n");
            infoText.append(String.format("Unidades de Almacenamiento:\n%s\n", drivesText));
            infoText.append("---\n");
            infoText.append(String.format("Tarjetas Gráficas:\n%s\n", gpuNamesText));
            infoText.append("---\n");
            infoText.append(dfservText);
            infoText.append(veyonText);
            infoText.append("---\n");
            infoText.append("Configuración de red:\n");
            infoText.append(String.format("Dominio completo (FQDN): %s\n", fqdn));
            for (String info : ipInfo) {
                infoText.append(info).append("\n");
            }
            infoText.append("---\n");

            if (hasInternet) {
                infoText.append("Conectividad a Internet: Sí\n");
            } else {
                infoText.append("Conectividad a Internet: No\n");
            }
            infoText.append("---\n");

            return infoText.toString();

        } catch (Exception e) {
            return String.format("Error al obtener información del computador %s: %s", hostname, e.getMessage());
        }
    }

    private boolean hasInternet() {
        try {
            Socket socket = new Socket();
            socket.connect(new InetSocketAddress("www.google.com", 80), 5000);
            socket.close();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private void displayComputerInfo() {
        try {
            String hostname = InetAddress.getLocalHost().getHostName();
            String infoText = getComputerInfo(hostname);
            systemInfoText.setText("");

            StyledDocument doc = systemInfoText.getStyledDocument();

            // Definir estilo rojo
            Style redStyle = systemInfoText.addStyle("red", null);
            StyleConstants.setForeground(redStyle, Color.RED);

            // Definir estilo normal
            Style normalStyle = systemInfoText.addStyle("normal", null);
            StyleConstants.setForeground(normalStyle, Color.WHITE);

            String[] lines = infoText.split("\n");
            for (String line : lines) {
                Style styleToUse = normalStyle;

                // Verificar si la línea debe ser roja según condiciones existentes
                if (line.contains("DeepFreeze en ejecución: false") ||
                        line.contains("veyon-service.exe en ejecución: false") ||
                        line.contains("Conectividad a Internet: No")) {
                    styleToUse = redStyle;
                }

                // Condición para el dominio completo
                if (line.contains("Dominio completo (FQDN): ")) { //Fully Qualified Domain Name
                    if (!line.contains("labcomp.urbe.edu")) {
                        styleToUse = redStyle;
                    }
                }

                // Verificar RAM
                if (line.contains("RAM Total: ")) {
                    try {
                        String ramValueStr = line.replace("RAM Total: ", "").replace(" GB", "").trim();
                        int ramValue = Integer.parseInt(ramValueStr);
                        if (ramValue != 32 && ramValue != 4) {
                            styleToUse = redStyle;
                        }
                    } catch (NumberFormatException ignored) {

                    }
                }

                try {
                    doc.insertString(doc.getLength(), line + "\n", styleToUse);
                } catch (BadLocationException e) {
                    e.printStackTrace();
                }
            }

        } catch (Exception e) {
            systemInfoText.setText("Error al obtener información: " + e.getMessage());
        }
    }

    private void copyText() {
        String text = systemInfoText.getText();
        StringSelection stringSelection = new StringSelection(text);
        Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
        clipboard.setContents(stringSelection, null);
    }

    private void about() {
        JOptionPane.showMessageDialog(this,
                "© 2024 Jose Hernandez. Todos los derechos reservados.\n" +
                        "No se permite la reproducción, distribución, modificación o uso comercial sin permiso previo y por escrito.",
                "Copyright",
                JOptionPane.INFORMATION_MESSAGE);
    }

    private void exitApp() {
        System.exit(0);
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
                UIManager.put("Panel.background", new Color(33, 37, 41));
                UIManager.put("TextPane.background", new Color(52, 58, 64));
                UIManager.put("TextPane.foreground", Color.WHITE);
                UIManager.put("Label.foreground", Color.WHITE);
            } catch (Exception e) {
                e.printStackTrace();
            }

            new EyeSpy().setVisible(true);
        });
    }
}