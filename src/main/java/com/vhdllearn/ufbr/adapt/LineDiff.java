package com.vhdllearn.ufbr.adapt;

import java.util.ArrayList;
import java.util.List;

/** Diferencia línea a línea entre dos textos (subsecuencia común más larga). */
public final class LineDiff {

    public enum Op { SAME, ADDED, REMOVED }

    /**
     * @param oldLine número de línea en el original, o 0 si se añadió
     * @param newLine número de línea en el nuevo, o 0 si se quitó
     */
    public record Line(Op op, int oldLine, int newLine, String text) {
    }

    private LineDiff() {
    }

    public static List<Line> of(String before, String after) {
        String[] a = before.replace("\r\n", "\n").split("\n", -1);
        String[] b = after.replace("\r\n", "\n").split("\n", -1);
        int n = a.length;
        int m = b.length;
        int[][] lcs = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                lcs[i][j] = a[i].equals(b[j]) ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }
        List<Line> out = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < n || j < m) {
            if (i < n && j < m && a[i].equals(b[j])) {
                out.add(new Line(Op.SAME, i + 1, j + 1, a[i]));
                i++;
                j++;
            } else if (i < n && (j == m || lcs[i + 1][j] >= lcs[i][j + 1])) {
                // primero lo que se quita, luego lo que lo sustituye
                out.add(new Line(Op.REMOVED, i + 1, 0, a[i]));
                i++;
            } else {
                out.add(new Line(Op.ADDED, 0, j + 1, b[j]));
                j++;
            }
        }
        return out;
    }

    /**
     * Formato unificado con {@code context} líneas alrededor de cada cambio:
     * {@code -} quitada, {@code +} añadida, espacio sin cambios.
     */
    public static String unified(List<Line> diff, int context) {
        boolean[] show = new boolean[diff.size()];
        for (int k = 0; k < diff.size(); k++) {
            if (diff.get(k).op() != Op.SAME) {
                for (int d = Math.max(0, k - context); d <= Math.min(diff.size() - 1, k + context); d++) {
                    show[d] = true;
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        boolean gap = false;
        for (int k = 0; k < diff.size(); k++) {
            if (!show[k]) {
                gap = true;
                continue;
            }
            Line l = diff.get(k);
            if (gap || (k == 0 && l.op() == Op.SAME && l.oldLine() > 1)) {
                sb.append("@@ línea ").append(l.oldLine() > 0 ? l.oldLine() : l.newLine()).append(" @@\n");
            }
            gap = false;
            sb.append(switch (l.op()) {
                case SAME -> ' ';
                case ADDED -> '+';
                case REMOVED -> '-';
            }).append(l.text()).append('\n');
        }
        return sb.toString();
    }
}
