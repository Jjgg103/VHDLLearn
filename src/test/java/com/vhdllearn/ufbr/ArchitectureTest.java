package com.vhdllearn.ufbr;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * UFBR debe poder separarse de VHDLLearn como proyecto propio. Por eso su
 * código solo puede depender de sí mismo y de las bibliotecas sin interfaz
 * gráfica ({@code vhdl}, {@code ghdl}, {@code util}), nunca de la GUI.
 */
class ArchitectureTest {

    private static final Path UFBR_SRC = Path.of("src/main/java/com/vhdllearn/ufbr");
    private static final List<String> ALLOWED = List.of(
            "com.vhdllearn.ufbr.", "com.vhdllearn.vhdl.", "com.vhdllearn.ghdl.", "com.vhdllearn.util.");
    private static final Pattern IMPORT = Pattern.compile("^import\\s+(?:static\\s+)?(com\\.vhdllearn\\.[\\w.]+)",
            Pattern.MULTILINE);

    @Test
    void ufbrNoDependeDeLaGui() throws IOException {
        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(UFBR_SRC)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String src = Files.readString(f);
                Matcher m = IMPORT.matcher(src);
                while (m.find()) {
                    String imp = m.group(1);
                    if (ALLOWED.stream().noneMatch(imp::startsWith)) {
                        violations.add(f + " importa " + imp);
                    }
                }
                if (src.contains("javax.swing") || src.contains("java.awt")) {
                    violations.add(f + " usa Swing/AWT");
                }
            }
        }
        assertTrue(violations.isEmpty(), String.join("\n", violations));
    }
}
