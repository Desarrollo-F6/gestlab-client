import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public class Peripheral {
    // Ejecuta comando PowerShell y devuelve salida como String
    private static String executePowerShellCommand(String command) throws IOException {
        ProcessBuilder builder = new ProcessBuilder("powershell.exe", "-Command", command);
        builder.redirectErrorStream(true);
        Process process = builder.start();

        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append("\n");
            }
        }
        return output.toString().trim();
    }

    public static void main(String[] args) {
        final String RED_COLOR = "\033[91m";
        final String RESET_COLOR = "\033[0m";

        while (true) {
            try {
                // Ejecutar comando para obtener cantidad de teclados usando Get-CimInstance
                String keyboardsCommand = "Get-CimInstance -ClassName Win32_Keyboard | Measure-Object | Select-Object -ExpandProperty Count";
                String keyboardsCountStr = executePowerShellCommand(keyboardsCommand).trim();

                int keyboardsCount = 0;
                try {
                    keyboardsCount = Integer.parseInt(keyboardsCountStr);
                } catch (NumberFormatException e) {
                    System.err.println("Error al interpretar el conteo de teclados: '" + keyboardsCountStr + "'");
                    System.err.println("Salida cruda de teclados:");
                    System.err.println(keyboardsCountStr);
                }

                // Ejecutar comando para obtener cantidad de dispositivos apuntadores usando Get-CimInstance
                String pointingDevicesCommand = "Get-CimInstance -ClassName Win32_PointingDevice | Measure-Object | Select-Object -ExpandProperty Count";
                String pointingDevicesCountStr = executePowerShellCommand(pointingDevicesCommand).trim();

                int pointingDevicesCount = 0;
                try {
                    pointingDevicesCount = Integer.parseInt(pointingDevicesCountStr);
                } catch (NumberFormatException e) {
                    System.err.println("Error al interpretar el conteo de dispositivos apuntadores: '" + pointingDevicesCountStr + "'");
                    System.err.println("Salida cruda de dispositivos apuntadores:");
                    System.err.println(pointingDevicesCountStr);
                }

                // Verificar si alguno está desconectado
                if (keyboardsCount == 0 || pointingDevicesCount == 0) {
                    String computerName = System.getenv("COMPUTERNAME");
                    String message = "Periférico desconectado en " + computerName;
                    System.out.println(RED_COLOR + message + RESET_COLOR);
                    break;
                }

                Thread.sleep(5000);
            } catch (IOException e) {
                System.err.println("Error al ejecutar comandos PowerShell: " + e.getMessage());
                break;
            } catch (InterruptedException e) {
                System.err.println("Interrumpido: " + e.getMessage());
                break;
            }
        }
    }
}