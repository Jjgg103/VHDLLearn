package com.vhdllearn.ufbr.hw;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Lista los dispositivos USB leyendo {@code /sys/bus/usb/devices} (Linux).
 * No abre ningún dispositivo ni necesita permisos: solo lee los atributos que
 * el núcleo publica para todos los usuarios.
 */
public final class UsbScanner {

    /** {@code /sys/bus/usb/devices}, o la propiedad {@code ufbr.usb.sysfs} (contenedores, pruebas). */
    public static final Path SYSFS = Path.of(System.getProperty("ufbr.usb.sysfs", "/sys/bus/usb/devices"));

    private UsbScanner() {
    }

    /** Dispositivos del sistema; lista vacía si no hay sysfs (otro sistema operativo). */
    public static List<UsbDevice> scan() {
        return scan(SYSFS);
    }

    /** Para pruebas: un árbol con la misma forma que sysfs. */
    public static List<UsbDevice> scan(Path root) {
        List<UsbDevice> out = new ArrayList<>();
        if (!Files.isDirectory(root)) {
            return out;
        }
        try (Stream<Path> entries = Files.list(root)) {
            for (Path dir : entries.toList()) {
                String name = dir.getFileName().toString();
                if (name.contains(":")) {
                    continue;                                   // interfaz, no dispositivo
                }
                String vid = read(dir, "idVendor");
                String pid = read(dir, "idProduct");
                String bus = read(dir, "busnum");
                String dev = read(dir, "devnum");
                if (vid == null || pid == null || bus == null || dev == null) {
                    continue;
                }
                try {
                    out.add(new UsbDevice(name, Integer.parseInt(bus), Integer.parseInt(dev),
                            vid.toLowerCase(Locale.ROOT), pid.toLowerCase(Locale.ROOT),
                            read(dir, "manufacturer"), read(dir, "product"), read(dir, "serial"),
                            "09".equals(read(dir, "bDeviceClass"))));
                } catch (NumberFormatException ex) {
                    // atributo corrupto: se ignora ese dispositivo
                }
            }
        } catch (IOException ex) {
            return out;
        }
        out.sort(Comparator.comparingInt(UsbDevice::bus).thenComparingInt(UsbDevice::device));
        return out;
    }

    private static String read(Path dir, String attr) {
        try {
            String s = Files.readString(dir.resolve(attr), StandardCharsets.UTF_8).strip();
            return s.isEmpty() ? null : s;
        } catch (IOException | RuntimeException ex) {
            return null;
        }
    }
}
