package com.vhdllearn.ui;

import com.vhdllearn.circuit.CircuitLayout;
import com.vhdllearn.circuit.CircuitLayout.Segment;
import com.vhdllearn.circuit.Node;
import com.vhdllearn.circuit.Node.Kind;
import com.vhdllearn.circuit.Pin;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.Map;
import javax.swing.JComponent;

/**
 * Dibuja un {@link CircuitLayout}. Rueda del ratón: zoom; arrastrar: mover;
 * doble clic: volver a ajustar a la ventana.
 */
public class CircuitView extends JComponent {

    private static final Color BG = new Color(0xFAFBFC);
    private static final Color GRID = new Color(0xEDEFF2);
    private static final Color WIRE = new Color(0x2F3A48);
    private static final Color GATE_FILL = Color.WHITE;
    private static final Color GATE_STROKE = new Color(0x1F2937);
    private static final Color INPUT_FILL = new Color(0xDCF2E3);
    private static final Color INPUT_STROKE = new Color(0x2E7D4F);
    private static final Color OUTPUT_FILL = new Color(0xDCE9F8);
    private static final Color OUTPUT_STROKE = new Color(0x2B5C9E);
    private static final Color NET_LABEL = new Color(0x7A4FB0);
    private static final Color CONST = new Color(0xB4561F);
    private static final Color MUTED = new Color(0x8A8F98);

    private static final Stroke WIRE_STROKE = new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    private static final Stroke BUS_STROKE = new BasicStroke(3.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    private static final Stroke SHAPE_STROKE = new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    private static final Stroke DASHED = new BasicStroke(1.6f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND,
            10f, new float[]{4f, 3f}, 0f);

    private CircuitLayout layout;
    private String emptyMessage = "Escribe una entidad VHDL para ver su circuito.";
    private boolean stale;

    private double scale = 1;
    private double offsetX;
    private double offsetY;
    private boolean autoFit = true;
    private Point dragStart;

    public CircuitView() {
        setOpaque(true);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                dragStart = e.getPoint();
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (dragStart != null) {
                    offsetX += e.getX() - dragStart.x;
                    offsetY += e.getY() - dragStart.y;
                    dragStart = e.getPoint();
                    autoFit = false;
                    repaint();
                }
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    fitToWindow();
                }
            }

            @Override
            public void mouseWheelMoved(MouseWheelEvent e) {
                zoomAt(Math.pow(1.1, -e.getPreciseWheelRotation()), e.getX(), e.getY());
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
        addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent e) {
                if (autoFit) {
                    fit();
                }
            }
        });
    }

    /** Muestra un nuevo circuito. {@code stale}: el código actual tiene errores y este es el último válido. */
    public void setLayout(CircuitLayout layout, boolean stale) {
        this.layout = layout;
        this.stale = stale;
        if (autoFit) {
            fit();
        }
        repaint();
    }

    public void setEmptyMessage(String msg) {
        this.emptyMessage = msg;
        repaint();
    }

    public void zoomIn() {
        zoomAt(1.2, getWidth() / 2.0, getHeight() / 2.0);
    }

    public void zoomOut() {
        zoomAt(1 / 1.2, getWidth() / 2.0, getHeight() / 2.0);
    }

    public void fitToWindow() {
        autoFit = true;
        fit();
        repaint();
    }

    private void zoomAt(double factor, double px, double py) {
        double ns = Math.max(0.15, Math.min(6, scale * factor));
        factor = ns / scale;
        offsetX = px - (px - offsetX) * factor;
        offsetY = py - (py - offsetY) * factor;
        scale = ns;
        autoFit = false;
        repaint();
    }

    private void fit() {
        if (layout == null || layout.width <= 0 || getWidth() <= 0) {
            return;
        }
        double s = Math.min(getWidth() / layout.width, getHeight() / layout.height);
        scale = Math.max(0.15, Math.min(1.6, s));
        offsetX = (getWidth() - layout.width * scale) / 2;
        offsetY = (getHeight() - layout.height * scale) / 2;
    }

    // ================================================================= dibujo

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setColor(BG);
        g.fillRect(0, 0, getWidth(), getHeight());

        if (layout == null || layout.boxes.isEmpty()) {
            g.setColor(MUTED);
            g.setFont(getFont().deriveFont(13f));
            FontMetrics fm = g.getFontMetrics();
            g.drawString(emptyMessage, (getWidth() - fm.stringWidth(emptyMessage)) / 2, getHeight() / 2);
            g.dispose();
            return;
        }

        drawGrid(g);
        AffineTransform saved = g.getTransform();
        g.translate(offsetX, offsetY);
        g.scale(scale, scale);
        if (stale) {
            g.setComposite(java.awt.AlphaComposite.getInstance(java.awt.AlphaComposite.SRC_OVER, 0.35f));
        }
        drawWires(g);
        for (Map.Entry<Node, Rectangle2D> e : layout.boxes.entrySet()) {
            drawNode(g, e.getKey(), e.getValue());
        }
        drawNetLabels(g);
        g.setTransform(saved);
        g.dispose();
    }

    private void drawGrid(Graphics2D g) {
        double step = 20 * scale;
        if (step < 6) {
            return;
        }
        g.setColor(GRID);
        double x0 = offsetX % step;
        double y0 = offsetY % step;
        for (double x = x0; x < getWidth(); x += step) {
            for (double y = y0; y < getHeight(); y += step) {
                g.fill(new Rectangle2D.Double(x - 0.75, y - 0.75, 1.5, 1.5));
            }
        }
    }

    private void drawWires(Graphics2D g) {
        g.setColor(WIRE);
        for (Segment s : layout.segments) {
            g.setStroke(s.bus() ? BUS_STROKE : WIRE_STROKE);
            g.draw(new Line2D.Double(s.x1(), s.y1(), s.x2(), s.y2()));
        }
        for (Point2D p : layout.junctions) {
            g.fill(new Ellipse2D.Double(p.getX() - 3.5, p.getY() - 3.5, 7, 7));
        }
    }

    private void drawNetLabels(Graphics2D g) {
        g.setFont(CircuitLayout.SMALL_FONT.deriveFont(java.awt.Font.ITALIC));
        g.setColor(NET_LABEL);
        for (Map.Entry<Node, Point2D> e : layout.netLabelPos.entrySet()) {
            Point2D p = e.getValue();
            g.drawString(e.getKey().netLabel, (float) p.getX(), (float) p.getY());
        }
    }

    private void drawNode(Graphics2D g, Node n, Rectangle2D b) {
        switch (n.kind) {
            case INPUT -> drawPort(g, n, b, true);
            case OUTPUT -> drawPort(g, n, b, false);
            default -> drawGate(g, n, b);
        }
    }

    private void drawPort(Graphics2D g, Node n, Rectangle2D b, boolean input) {
        double x = b.getX();
        double y = b.getY();
        double w = b.getWidth();
        double h = b.getHeight();
        Path2D p = new Path2D.Double();
        if (input) {                       // flecha hacia la derecha, pin a la derecha
            p.moveTo(x, y);
            p.lineTo(x + w - 10, y);
            p.lineTo(x + w, y + h / 2);
            p.lineTo(x + w - 10, y + h);
            p.lineTo(x, y + h);
        } else {                           // muesca a la izquierda donde entra el cable
            p.moveTo(x, y + h / 2);
            p.lineTo(x + 10, y);
            p.lineTo(x + w, y);
            p.lineTo(x + w, y + h);
            p.lineTo(x + 10, y + h);
        }
        p.closePath();
        g.setColor(input ? INPUT_FILL : OUTPUT_FILL);
        if (n.implicit) {
            g.setColor(new Color(0xF1F1F1));
        }
        g.fill(p);
        g.setColor(input ? INPUT_STROKE : OUTPUT_STROKE);
        if (n.implicit) {
            g.setColor(MUTED);
        }
        g.setStroke(n.implicit ? DASHED : (n.bus ? new BasicStroke(2.6f) : SHAPE_STROKE));
        g.draw(p);
        g.setFont(CircuitLayout.LABEL_FONT);
        FontMetrics fm = g.getFontMetrics();
        double tx = input ? x + 8 : x + 16;
        g.drawString(n.label, (float) tx, (float) (y + h / 2 + fm.getAscent() / 2.0 - 2));
        if (!input) {
            drawPinStubs(g, n, b, b.getX());
        }
    }

    private void drawGate(Graphics2D g, Node n, Rectangle2D b) {
        double x = b.getX();
        double y = b.getY();
        double h = b.getHeight();
        double bw = b.getWidth() - (n.kind.inverted() ? CircuitLayout.BUBBLE : 0);
        Shape body;
        Shape extra = null;
        double backInset = 0;
        switch (n.kind) {
            case AND, NAND -> body = andShape(x, y, bw, h);
            case OR, NOR -> {
                body = orShape(x, y, bw, h);
                backInset = 1;
            }
            case XOR, XNOR -> {
                body = orShape(x + 7, y, bw - 7, h);
                Path2D back = new Path2D.Double();
                back.moveTo(x, y);
                back.quadTo(x + 0.36 * (bw - 7), y + h / 2, x, y + h);
                extra = back;
                backInset = 1;
            }
            case NOT -> {
                Path2D p = new Path2D.Double();
                p.moveTo(x, y);
                p.lineTo(x + bw, y + h / 2);
                p.lineTo(x, y + h);
                p.closePath();
                body = p;
            }
            case MUX -> {
                Path2D p = new Path2D.Double();
                p.moveTo(x, y);
                p.lineTo(x + bw, y + h * 0.2);
                p.lineTo(x + bw, y + h * 0.8);
                p.lineTo(x, y + h);
                p.closePath();
                body = p;
            }
            default -> body = new RoundRectangle2D.Double(x, y, bw, h, 8, 8);
        }

        g.setColor(GATE_FILL);
        g.fill(body);
        g.setColor(GATE_STROKE);
        g.setStroke(SHAPE_STROKE);
        g.draw(body);
        if (extra != null) {
            g.draw(extra);
        }
        if (n.kind.inverted()) {
            double r = CircuitLayout.BUBBLE;
            Ellipse2D bubble = new Ellipse2D.Double(x + bw, y + h / 2 - r / 2, r, r);
            g.setColor(GATE_FILL);
            g.fill(bubble);
            g.setColor(GATE_STROKE);
            g.draw(bubble);
        }

        // Pines de entrada hasta el contorno curvo (OR / XOR).
        int k = n.pins.size();
        g.setStroke(WIRE_STROKE);
        g.setColor(WIRE);
        if (backInset > 0) {
            // Curva trasera: Bézier cuadrática => x(t) = x + 2·c·t·(1−t)
            double c = n.kind == Kind.XOR || n.kind == Kind.XNOR ? 0.36 * (bw - 7) : 0.36 * bw;
            for (int i = 0; i < k; i++) {
                double py = y + CircuitLayout.pinOffset(i, k, h);
                double t = (py - y) / h;
                g.draw(new Line2D.Double(x, py, x + 2 * c * t * (1 - t), py));
            }
        }

        g.setColor(GATE_STROKE);
        if (n.kind == Kind.MUX) {
            g.setFont(CircuitLayout.SMALL_FONT);
            FontMetrics fm = g.getFontMetrics();
            for (int i = 0; i < k; i++) {
                String lbl = n.pins.get(i).label;
                if (lbl != null) {
                    double py = y + CircuitLayout.pinOffset(i, k, h);
                    g.setColor(i == k - 1 ? CONST : GATE_STROKE);
                    g.drawString(shorten(lbl, 5), (float) (x + 4), (float) (py + fm.getAscent() / 2.0 - 1));
                }
            }
        } else if (n.kind == Kind.BLOCK) {
            g.setFont(CircuitLayout.LABEL_FONT);
            FontMetrics fm = g.getFontMetrics();
            g.drawString(n.label, (float) (x + (bw - fm.stringWidth(n.label)) / 2),
                    (float) (y + h / 2 + fm.getAscent() / 2.0 - 2));
        }
        drawPinStubs(g, n, b, x);
    }

    /** Constantes ('1', "0101") y bits concretos (a(0)) junto al pin. */
    private void drawPinStubs(Graphics2D g, Node n, Rectangle2D b, double x) {
        int k = n.pins.size();
        g.setFont(CircuitLayout.SMALL_FONT);
        FontMetrics fm = g.getFontMetrics();
        for (int i = 0; i < k; i++) {
            Pin p = n.pins.get(i);
            double py = b.getY() + CircuitLayout.pinOffset(i, k, b.getHeight());
            String text = p.constant() != null ? p.constant() : p.tag;
            if (p.source() == null && p.constant() == null) {
                g.setColor(MUTED);
                g.setStroke(DASHED);
                g.draw(new Line2D.Double(x - 14, py, x, py));
                continue;
            }
            if (text == null) {
                continue;
            }
            text = shorten(text, 10);
            g.setColor(CONST);
            if (p.constant() != null) {
                g.setStroke(WIRE_STROKE);
                g.draw(new Line2D.Double(x - 8, py, x, py));
                g.drawString(text, (float) (x - 10 - fm.stringWidth(text)), (float) (py + fm.getAscent() / 2.0 - 1));
            } else {
                g.drawString(text, (float) (x - 2 - fm.stringWidth(text)), (float) (py - 3));
            }
        }
    }

    private static String shorten(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private static Shape andShape(double x, double y, double w, double h) {
        double xm = x + w * 0.45;
        double c = (8 * (x + w) - 2 * xm) / 6;     // el punto medio de la curva toca x + w
        Path2D p = new Path2D.Double();
        p.moveTo(x, y);
        p.lineTo(xm, y);
        p.curveTo(c, y, c, y + h, xm, y + h);
        p.lineTo(x, y + h);
        p.closePath();
        return p;
    }

    private static Shape orShape(double x, double y, double w, double h) {
        Path2D p = new Path2D.Double();
        p.moveTo(x, y);
        p.quadTo(x + 0.36 * w, y + h / 2, x, y + h);
        p.quadTo(x + 0.62 * w, y + h, x + w, y + h / 2);
        p.quadTo(x + 0.62 * w, y, x, y);
        p.closePath();
        return p;
    }
}
