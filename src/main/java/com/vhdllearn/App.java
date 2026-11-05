package com.vhdllearn;

import com.vhdllearn.ui.MainWindow;
import javax.swing.SwingUtilities;

/**
 * Punto de entrada de VHDLLearn: entorno para programar y simular VHDL.
 */
public class App {

    public static void main(String[] args) {
        System.setProperty("awt.useSystemAAFontSettings", "on");
        SwingUtilities.invokeLater(() -> {
            MainWindow window = new MainWindow();
            window.setVisible(true);
        });
    }
}
