import time
import wmi
import os

# Crear una instancia del objeto WMI
c = wmi.WMI()

while True:
    # Obtener teclados y dispositivos de apuntado
    keyboards = c.Win32_Keyboard()
    pointing_devices = c.Win32_PointingDevice()

    # Verificar si están los periféricos
    if len(keyboards) == 0 or len(pointing_devices) == 0:
        computer_name = os.environ['COMPUTERNAME']
        message = f"Periférico desconectado en {computer_name}"
        print(f"\033[91m{message}\033[0m")  # Imprimir en rojo

        break

    time.sleep(5)
