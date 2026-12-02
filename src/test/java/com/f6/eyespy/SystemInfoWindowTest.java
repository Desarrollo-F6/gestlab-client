package com.f6.eyespy;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.GraphicsEnvironment;

import javax.swing.JFrame;
import javax.swing.JTextPane;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * La ventana Swing que abre el agente en la propia PC.
 *
 * Los tests no llegan a {@code mostrar()} (eso abria ventanas de verdad):
 * se prueba {@code crear()}, que construye el JFrame sin mostrarlo, y
 * {@code pintar()}, que es donde estan las reglas de rojo.
 */
class SystemInfoWindowTest {

    @BeforeEach
    @AfterEach
    void limpiaLaVentana() {
        SystemInfoWindow.reiniciar();
    }

    private static void hayPantalla() {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(),
                "sin pantalla no se puede construir un JFrame");
    }

    @Test
    void alCerrarSoloSeCierraLaFichaYElAgenteSigueVivo() {
        hayPantalla();

        JFrame ventana = SystemInfoWindow.crear("F6-8");
        try {
            // EXIT_ON_CLOSE llamaria a System.exit(0) y mataria el agente:
            // el laboratorio se quedaria sin gestlab al cerrar la ficha.
            assertEquals(JFrame.DISPOSE_ON_CLOSE, ventana.getDefaultCloseOperation());
        } finally {
            ventana.dispose();
        }
    }

    @Test
    void elTituloLlevaElNombreDelEquipo() {
        hayPantalla();

        JFrame ventana = SystemInfoWindow.crear("F6-8");
        try {
            assertEquals("EyeSpy - F6-8", ventana.getTitle());
        } finally {
            ventana.dispose();
        }
    }

    @Test
    void traeElMenuDeActualizarCopiarYCerrar() {
        hayPantalla();

        JFrame ventana = SystemInfoWindow.crear("F6-8");
        try {
            assertEquals(2, ventana.getJMenuBar().getMenuCount());
            assertEquals("Archivo", ventana.getJMenuBar().getMenu(0).getText());
            assertEquals("Ayuda", ventana.getJMenuBar().getMenu(1).getText());
        } finally {
            ventana.dispose();
        }
    }

    @Test
    void pintaEnRojoLoQueLaFichaMarcaComoCritico() throws BadLocationException {
        JTextPane pane = new JTextPane();
        String reporte = "Hostname: LAB-PC-01\n"
                + "RAM Total: 8 GB\n"
                + "DeepFreeze en ejecución: true\n"
                + "Dominio completo (FQDN): labcomp.urbe.edu\n"
                + "Conectividad a Internet: No\n";

        SystemInfoWindow.pintar(pane, reporte);

        assertEquals(Color.RED, colorDe(pane, "RAM Total: 8 GB"));
        assertEquals(Color.RED, colorDe(pane, "Conectividad a Internet: No"));
    }

    @Test
    void pintaEnBlancoLoQueEstaEnOrden() throws BadLocationException {
        JTextPane pane = new JTextPane();
        String reporte = "Hostname: LAB-PC-01\n"
                + "RAM Total: 32 GB\n"
                + "DeepFreeze en ejecución: true\n"
                + "Dominio completo (FQDN): LAB-PC-01.labcomp.urbe.edu\n"
                + "Conectividad a Internet: Sí\n";

        SystemInfoWindow.pintar(pane, reporte);

        assertEquals(Color.WHITE, colorDe(pane, "Hostname: LAB-PC-01"));
        assertEquals(Color.WHITE, colorDe(pane, "RAM Total: 32 GB"));
        assertEquals(Color.WHITE, colorDe(pane, "DeepFreeze en ejecución: true"));
        assertEquals(Color.WHITE, colorDe(pane, "Conectividad a Internet: Sí"));
    }

    @Test
    void alVolverAPintarNoSeAcumulaElReporteAnterior() throws BadLocationException {
        JTextPane pane = new JTextPane();
        SystemInfoWindow.pintar(pane, "Hostname: VIEJO\n");
        SystemInfoWindow.pintar(pane, "Hostname: NUEVO\n");

        // Se compara contra el documento: JTextPane.getText() normaliza \n a
        // \r\n en Windows y ahi no se ve lo que se pinto de verdad.
        StyledDocument doc = pane.getStyledDocument();
        assertEquals("Hostname: NUEVO\n", doc.getText(0, doc.getLength()));
    }

    @Test
    void pintaElReportePlanoQueTraeElJson() {
        assertEquals("Hola\nmundo", SystemInfoWindow.textoDe(
                new JSONObject().put("texto", "Hola\nmundo")));
    }

    @Test
    void siElJsonNoTraeReporteSePintaUnAviso() {
        assertEquals("(La PC no devolvio reporte)\n",
                SystemInfoWindow.textoDe(new JSONObject()));
    }

    @Test
    void siLaRecopilacionFalloSePintaElError() {
        String texto = SystemInfoWindow.textoDe(null);

        assertTrue(texto.contains("No se pudo recopilar"));
    }

    @Test
    void actualizarSinRecolectorNoTumbaElHilo() {
        // F5 antes de que Notilab pida nada: no hay nada que recopilar.
        assertDoesNotThrow(SystemInfoWindow::actualizar);
    }

    private static Color colorDe(JTextPane pane, String linea) throws BadLocationException {
        StyledDocument doc = pane.getStyledDocument();
        // Se busca en el documento, no en getText(): este ultimo mete un \r
        // por cada salto de linea y los indices quedarian desplazados.
        String texto = doc.getText(0, doc.getLength());
        int posicion = texto.indexOf(linea);
        assertTrue(posicion >= 0, "falta la linea: " + linea);
        AttributeSet attrs = doc.getCharacterElement(posicion).getAttributes();
        return StyleConstants.getForeground(attrs);
    }
}
