package com.f6.eyespy;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextPane;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

import org.json.JSONObject;
import org.tinylog.Logger;

/**
 * Ventana Swing con la ficha tecnica del equipo, abierta en la propia PC.
 *
 * Es el EyeSpy original ({@code src/utils/EyeSpy}) reaprovechado: mismo tema
 * oscuro, mismas lineas en rojo, F5 para recopilar de nuevo. La diferencia es
 * que ya no es una aplicacion aparte: la abre el agente cuando Notilab lo pide,
 * y la ficha no viaja al front.
 *
 * Dos detalles que no se pueden cambiar sin romper cosas:
 *
 * <ul>
 *   <li>{@code DISPOSE_ON_CLOSE}, nunca {@code EXIT_ON_CLOSE}: cerrar la ficha
 *       no puede matar el agente ni dejar el laboratorio sin gestlab.</li>
 *   <li>Se reutiliza: si ya esta abierta solo se refresca, no se apilan
 *       ventanas aunque se pida la info de la misma PC varias veces.</li>
 * </ul>
 */
public final class SystemInfoWindow {

    private static final Color FONDO = new Color(33, 37, 41);
    private static final Color PANEL = new Color(52, 58, 64);
    private static final Font FUENTE = new Font("Consolas", Font.BOLD, 13);

    private static final SimpleAttributeSet NORMAL = atributos(Color.WHITE);
    private static final SimpleAttributeSet CRITICO = atributos(Color.RED);

    /** La unica ventana de esta PC. */
    private static JFrame frame;
    private static JTextPane area;

    /** Lo que vuelve a recopilar el F5 (lo pone Functions). */
    private static Supplier<JSONObject> recolector;

    /** Para que dos "Actualizar" casi simultaneos no se pisen. */
    private static final AtomicLong peticion = new AtomicLong();

    private SystemInfoWindow() {
    }

    /**
     * Muestra (o refresca) la ventana con el reporte ya recopilado y deja el
     * recolector listo para el F5. Nunca bloquea al que llama: el trabajo va
     * al EDT de Swing.
     */
    public static void mostrar(final String hostname, final JSONObject reporte,
            final Supplier<JSONObject> recopilador) {
        if (GraphicsEnvironment.isHeadless()) {
            Logger.warn("Sin pantalla: no se pudo abrir la ventana de EyeSpy");
            return;
        }
        recolector = recopilador;

        SwingUtilities.invokeLater(() -> {
            if (frame == null || !frame.isDisplayable()) {
                frame = crear(hostname);
            }
            if (area != null) {
                pintar(area, textoDe(reporte));
            }
            frame.setVisible(true);
            frame.toFront();
            frame.requestFocus();
        });
    }

    /**
     * Construye la ventana sin mostrarla, para que los tests puedan
     * inspeccionarla sin abrir ventanas de verdad.
     */
    static JFrame crear(final String hostname) {
        JFrame ventana = new JFrame("EyeSpy - " + hostname);
        // Solo cierra la ficha; el agente sigue vivo.
        ventana.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        ventana.setSize(600, 700);
        ventana.setMinimumSize(new Dimension(600, 600));
        ventana.setBackground(FONDO);

        area = new JTextPane();
        area.setFont(FUENTE);
        area.setBackground(PANEL);
        area.setForeground(Color.WHITE);
        area.setEditable(false);

        JScrollPane scroll = new JScrollPane(area);
        scroll.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));

        JLabel titulo = new JLabel("Información del sistema: " + hostname,
                SwingConstants.CENTER);
        titulo.setFont(new Font("Arial", Font.BOLD, 16));
        titulo.setForeground(Color.WHITE);

        JPanel panel = new JPanel(new BorderLayout(0, 10));
        panel.setBackground(FONDO);
        panel.setBorder(BorderFactory.createEmptyBorder(15, 15, 15, 15));
        panel.add(titulo, BorderLayout.NORTH);
        panel.add(scroll, BorderLayout.CENTER);

        ventana.setContentPane(panel);
        ventana.setJMenuBar(menu());
        ventana.setLocationRelativeTo(null);
        atarF5(ventana);
        return ventana;
    }

    /** Pinta el reporte linea a linea, en rojo las que EyeSpy marca criticas. */
    static void pintar(JTextPane destino, String reporte) {
        try {
            StyledDocument doc = destino.getStyledDocument();
            doc.remove(0, doc.getLength());
            for (String linea : reporte.split("\n")) {
                SimpleAttributeSet attrs = SystemInfoCollector.esCritico(linea)
                        ? CRITICO
                        : NORMAL;
                doc.insertString(doc.getLength(), linea + "\n", attrs);
            }
        } catch (BadLocationException e) {
            Logger.error(e, "No se pudo pintar la ficha del equipo");
        }
    }

    /** Lo que se pinta a partir de lo que devolvio la recopilacion. */
    static String textoDe(JSONObject reporte) {
        if (reporte == null) {
            return "No se pudo recopilar la informacion del equipo.\n";
        }
        String texto = reporte.optString("texto", "");
        return texto.isEmpty() ? "(La PC no devolvio reporte)\n" : texto;
    }

    /**
     * F5 y el menu "Actualizar": recopila <b>fuera</b> del EDT (OSHI tarda
     * hasta 5 segundos por el chequeo de internet) y solo pinta si nadie
     * pidio algo mas reciente.
     */
    static void actualizar() {
        final Supplier<JSONObject> recopilador = recolector;
        if (recopilador == null) {
            return;
        }
        final long id = peticion.incrementAndGet();

        Thread hilo = new Thread(() -> {
            final JSONObject info = recopilador.get();
            SwingUtilities.invokeLater(() -> {
                if (id != peticion.get() || area == null) {
                    return;
                }
                pintar(area, textoDe(info));
            });
        }, "eyespy-recopilacion");
        hilo.setDaemon(true);
        hilo.start();
    }

    private static void atarF5(JFrame ventana) {
        KeyStroke f5 = KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0);
        ventana.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(f5, "actualizar");
        ventana.getRootPane().getActionMap().put("actualizar", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                actualizar();
            }
        });
    }

    private static JMenuBar menu() {
        JMenuBar barra = new JMenuBar();

        JMenu archivo = new JMenu("Archivo");

        JMenuItem actualizarItem = new JMenuItem("Actualizar      F5");
        actualizarItem.addActionListener(e -> actualizar());
        archivo.add(actualizarItem);

        JMenuItem copiarItem = new JMenuItem("Copiar texto");
        copiarItem.addActionListener(e -> copiarTexto());
        archivo.add(copiarItem);

        archivo.addSeparator();

        // El original decia "Salir" y llamaba a System.exit(0): ahi mataba
        // la aplicacion entera. Aqui solo se cierra la ficha.
        JMenuItem cerrarItem = new JMenuItem("Cerrar ventana");
        cerrarItem.addActionListener(e -> cerrar());
        archivo.add(cerrarItem);

        barra.add(archivo);

        JMenu ayuda = new JMenu("Ayuda");
        JMenuItem acercaItem = new JMenuItem("Acerca de EyeSpy");
        acercaItem.addActionListener(e -> JOptionPane.showMessageDialog(frame,
                "EyeSpy - información del equipo\nGestlab Client",
                "Acerca de", JOptionPane.INFORMATION_MESSAGE));
        ayuda.add(acercaItem);
        barra.add(ayuda);

        return barra;
    }

    private static void copiarTexto() {
        if (area == null) {
            return;
        }
        Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(area.getText()), null);
    }

    private static void cerrar() {
        if (frame != null) {
            frame.dispose();
        }
    }

    private static SimpleAttributeSet atributos(Color color) {
        SimpleAttributeSet attrs = new SimpleAttributeSet();
        StyleConstants.setForeground(attrs, color);
        StyleConstants.setFontFamily(attrs, "Consolas");
        StyleConstants.setFontSize(attrs, 13);
        StyleConstants.setBold(attrs, true);
        return attrs;
    }

    /** Solo para tests: cierra y olvida la ventana. */
    static void reiniciar() {
        if (frame != null) {
            frame.dispose();
            frame = null;
        }
        area = null;
        recolector = null;
    }
}
