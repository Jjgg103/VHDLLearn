package com.vhdllearn.ufbr.hw;

import java.nio.file.Path;
import java.util.Locale;

/**
 * Un dispositivo USB conectado, tal como lo describe el núcleo en
 * {@code /sys/bus/usb/devices}. Leerlo no necesita permisos especiales.
 *
 * @param sysName      nombre en sysfs ({@code 3-7}, {@code usb1}); identifica el puerto físico
 * @param bus          número de bus
 * @param device       número de dispositivo en el bus (cambia al reconectar)
 * @param vendorId     VID en hexadecimal de 4 cifras, minúsculas ({@code 0403})
 * @param productId    PID en hexadecimal de 4 cifras, minúsculas ({@code 6010})
 * @param manufacturer cadena del fabricante, o {@code null}
 * @param product      cadena del producto, o {@code null}
 * @param serial       número de serie, o {@code null}
 * @param hub          si es un concentrador (clase 09)
 */
public record UsbDevice(String sysName, int bus, int device, String vendorId, String productId,
                        String manufacturer, String product, String serial, boolean hub) {

    public String vidPid() {
        return vendorId + ":" + productId;
    }

    /** Para {@code openFPGALoader --busdev-num}. */
    public String busDev() {
        return bus + ":" + device;
    }

    /** Nodo de libusb: {@code /dev/bus/usb/003/005} (raíz cambiable con {@code ufbr.usb.devroot}). */
    public Path devNode() {
        return Path.of(System.getProperty("ufbr.usb.devroot", "/dev/bus/usb"), String.format(Locale.ROOT, "%03d", bus),
                String.format(Locale.ROOT, "%03d", device));
    }

    /** Nombre legible: producto y fabricante, o el VID:PID si no los declara. */
    public String label() {
        String p = product == null ? "" : product.strip();
        String m = manufacturer == null ? "" : manufacturer.strip();
        if (p.isEmpty() && m.isEmpty()) {
            return "Dispositivo " + vidPid();
        }
        if (m.isEmpty() || p.toLowerCase(Locale.ROOT).contains(m.toLowerCase(Locale.ROOT))) {
            return p.isEmpty() ? m : p;
        }
        return p.isEmpty() ? m : p + " (" + m + ")";
    }

    /**
     * Clave estable para recordar el dispositivo: VID:PID y número de serie. Sin
     * número de serie se usa el puerto físico, así que solo vale mientras siga
     * enchufado en el mismo puerto.
     */
    public String key() {
        return serial != null && !serial.isBlank() ? vidPid() + "#" + serial.strip() : vidPid() + "@" + sysName;
    }
}
