package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.board.BoardYaml;
import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.importer.Importer;
import com.vhdllearn.ufbr.importer.Importers;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * {@code ufbr import <archivo> --id <id> [--as <ruta-citada>] [--url <url>]
 * [--importer <id>] [-o <salida.yaml>]}: genera un borrador de tarjeta.
 */
final class ImportCommand {

    private final PrintStream out;
    private final PrintStream err;

    ImportCommand(PrintStream out, PrintStream err) {
        this.out = out;
        this.err = err;
    }

    int run(List<String> argv) throws Args.UsageException {
        Args a = Args.parse(argv, Set.of("id", "as", "url", "importer", "o", "output"), Set.of());
        if (a.positional.size() != 1) {
            throw new Args.UsageException("uso: ufbr import <archivo> --id <id> [--as <ruta-citada>] "
                    + "[--url <url>] [--importer <id>] [-o <salida.yaml>]");
        }
        Path file = Path.of(a.positional.getFirst());
        if (!Files.isRegularFile(file)) {
            err.println("ufbr: no existe el archivo " + file);
            return UfbrCli.EXIT_FAILURE;
        }
        String id = a.option("id").orElseThrow(() -> new Args.UsageException("falta --id <id-de-la-tarjeta>"));
        if (!id.matches("[a-z][a-z0-9_-]*")) {
            throw new Args.UsageException("--id debe ir en minúsculas: letras, dígitos, '_' y '-'");
        }

        Optional<Importer> imp = a.option("importer").isPresent()
                ? Importers.byId(a.option("importer").get())
                : Importers.forFile(file);
        if (imp.isEmpty()) {
            err.println("ufbr: ningún importador reconoce " + file + ". Importadores:");
            Importers.ALL.forEach(i -> err.println("  " + i.id() + " — " + i.description()));
            return UfbrCli.EXIT_FAILURE;
        }
        if (!imp.get().available()) {
            err.println("ufbr: el importador '" + imp.get().id() + "' (" + imp.get().description()
                    + ") todavía no está implementado.");
            return UfbrCli.EXIT_NOT_IMPLEMENTED;
        }

        String citeAs = a.option("as").orElse(file.toString());
        Importer.Result r;
        try {
            r = imp.get().importFrom(new Importer.Request(file, id, citeAs, a.option("url").orElse(null)));
        } catch (IOException ex) {
            err.println("ufbr: no se pudo leer " + file + ": " + ex.getMessage());
            return UfbrCli.EXIT_FAILURE;
        }

        String yaml = "# Borrador generado por 'ufbr import' (" + imp.get().id() + ") a partir de " + file.getFileName()
                + ".\n# Revísalo: completa board/fpga con sus fuentes y comprueba con 'ufbr boards check'.\n"
                + BoardYaml.write(r.board());
        Optional<String> output = a.option("o").or(() -> a.option("output"));
        if (output.isPresent()) {
            try {
                Files.writeString(Path.of(output.get()), yaml, StandardCharsets.UTF_8);
            } catch (IOException ex) {
                err.println("ufbr: no se pudo escribir " + output.get() + ": " + ex.getMessage());
                return UfbrCli.EXIT_FAILURE;
            }
        } else {
            out.print(yaml);
        }

        for (Problem p : r.issues()) {
            err.println(p);
        }
        long pins = r.board().allPins().count();
        long unknown = r.board().allPins().filter(p -> !p.trusted()).count();
        err.printf("%d reloj(es), %d recurso(s), %d pin(es); %d sin datos confiables; %d aviso(s)%s%n",
                r.board().clocks().size(), r.board().resources().size(), pins, unknown,
                r.issues().stream().filter(p -> p.severity() != Problem.Severity.NOTE).count(),
                output.map(o -> " → " + o).orElse(""));
        return r.issues().stream().anyMatch(Problem::isError) ? UfbrCli.EXIT_FAILURE : UfbrCli.EXIT_OK;
    }
}
