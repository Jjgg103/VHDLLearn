package com.vhdllearn;

import com.vhdllearn.ufbr.cli.UfbrCli;
import com.vhdllearn.ui.MainWindow;
import javax.swing.SwingUtilities;

/**
 * Punto de entrada de VHDLLearn: entorno para programar y simular VHDL.
 *
 * <p>Sin argumentos abre la GUI. Con argumentos delega en el CLI de UFBR
 * ({@code java -jar VHDLLearn.jar build top.vhd --board pynq-z2}).
 */
public class App {

    public static void main(String[] args) {
        if (args.length > 0) {
            UfbrCli.main(args);
            return;
        }
        System.setProperty("awt.useSystemAAFontSettings", "on");
        SwingUtilities.invokeLater(() -> {
            MainWindow window = new MainWindow();
            window.setVisible(true);
        });
    }
}
