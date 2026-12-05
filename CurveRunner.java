import java.awt.*;
import java.awt.event.*;
import java.util.Locale;
import java.util.Random;
import javax.swing.*;

/** A fixed-step rooftop runner with a live view of Chromium's desktop speed curve. */
public final class CurveRunner extends JPanel {
    private static final int W = 840, FLOOR = 278, X = 99;
    private static final double STEP_NS = 1e9 / 60;
    private static final Color NIGHT = new Color(26, 28, 54), MINT = new Color(104, 243, 204),
            GOLD = new Color(255, 211, 112), CORAL = new Color(255, 111, 88), PAPER = new Color(249, 244, 228);
    private enum Hazard {
        CONE(24, 30, 0), CRATE(38, 39, 0), DRONE(54, 19, 29);
        final int width, height, clearance;
        Hazard(int width, int height, int clearance) {
            this.width = width;
            this.height = height;
            this.clearance = clearance;
        }
    }
    private final Random random = new Random();
    private final JSlider startSpeed = new JSlider(6, 13, 6);
    private final JLabel setting = new JLabel();
    private int ticks, cleared, coins, best, flash;
    private double speed, distance, height, lift, obstacle, pending;
    private Hazard hazard;
    private boolean active, crashed, duck, passed, collected, spaceHeld;
    private long lastTime;

    static double nextSpeed(double current) {
        return current < 13 ? current + 0.001 : current;
    }

    private CurveRunner() {
        setLayout(new BorderLayout());
        setPreferredSize(new Dimension(W, 438));
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 5));
        controls.setBackground(PAPER);
        controls.add(setting);
        startSpeed.setFocusable(false);
        startSpeed.setPreferredSize(new Dimension(120, 26));
        startSpeed.setOpaque(false);
        controls.add(startSpeed);
        JButton reset = new JButton("Restart");
        reset.setFocusable(false);
        controls.add(reset);
        controls.add(new JLabel("Space / click   jump       Hold ↓ / right click   slide"));
        add(controls, BorderLayout.SOUTH);
        reset.addActionListener(e -> reset());
        startSpeed.addChangeListener(e -> reset());
        bind("pressed SPACE", () -> { if (!spaceHeld) jump(); spaceHeld = true; });
        bind("released SPACE", () -> spaceHeld = false);
        bind("pressed DOWN", () -> duck = true);
        bind("released DOWN", () -> duck = false);
        addMouseListener(new MouseAdapter() {
            public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isRightMouseButton(e)) duck = true;
                else if (SwingUtilities.isLeftMouseButton(e)) jump();
            }
            public void mouseReleased(MouseEvent e) {
                if (SwingUtilities.isRightMouseButton(e)) duck = false;
            }
        });
        reset();
        new Timer(12, e -> advanceClock()).start();
    }

    private void bind(String key, Runnable action) {
        getInputMap(WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(key), key);
        getActionMap().put(key, new AbstractAction() {
            public void actionPerformed(ActionEvent e) { action.run(); }
        });
    }

    private void reset() {
        speed = startSpeed.getValue();
        setting.setText("Starting speed   " + (int) speed);
        height = lift = distance = pending = 0;
        ticks = cleared = coins = flash = 0;
        active = crashed = duck = passed = collected = spaceHeld = false;
        obstacle = W - 100;
        hazard = Hazard.CONE;
        repaint();
    }

    private void jump() {
        if (crashed) reset();
        if (!active) lastTime = System.nanoTime();
        active = true;
        if (height == 0) { duck = false; lift = 11; }
    }

    private boolean sliding() { return duck && height == 0; }
    private int score() { return cleared * 10 + coins * 25; }
    private int coinY() { return FLOOR - (hazard == Hazard.DRONE ? 13 : 100); }
    private double coinX() { return obstacle + hazard.width / 2.0; }

    private void advanceClock() {
        if (!active) return;
        long now = System.nanoTime();
        pending += Math.min(now - lastTime, 100_000_000L);
        lastTime = now;
        while (active && pending >= STEP_NS) { pending -= STEP_NS; step(); }
        repaint();
    }

    // A single encounter and collectible keep each tick O(1) in time and space.
    private void step() {
        height = Math.max(0, height + lift);
        lift = height == 0 ? 0 : lift - 0.65;
        obstacle -= speed;
        int body = sliding() ? 23 : 48;
        double feet = FLOOR - height, top = feet - body;
        int bottom = FLOOR - hazard.clearance;
        if (obstacle < X + 12 && obstacle + hazard.width > X - 9
                && feet > bottom - hazard.height && top < bottom) {
            active = false;
            crashed = true;
            return;
        }
        if (flash > 0) flash--;
        if (!collected && Math.abs(coinX() - X) < 20 && coinY() + 8 > top && coinY() - 8 < feet) {
            collected = true;
            coins++;
            flash = 26;
        }
        if (!passed && obstacle + hazard.width < X - 9) { passed = true; cleared++; }
        best = Math.max(best, score());
        if (obstacle < -80) {
            // First lap teaches all three silhouettes. Later encounters vary in order and spacing.
            if (cleared == 1) hazard = Hazard.CRATE;
            else if (cleared == 2) hazard = Hazard.DRONE;
            else hazard = Hazard.values()[(hazard.ordinal() + 1 + random.nextInt(2)) % 3];
            obstacle = W + random.nextInt(140);
            collected = passed = false;
        }
        distance += speed;
        speed = nextSpeed(speed);
        ticks++;
    }

    private static void label(Graphics2D g, String value, int x, int y, int size, boolean bold, Color color) {
        g.setColor(color);
        g.setFont(new Font(Font.SANS_SERIF, bold ? Font.BOLD : Font.PLAIN, size));
        g.drawString(value, x, y);
    }

    private void skyline(Graphics2D g, int base, int width, double scroll, Color color) {
        long first = (long) (distance * scroll / width);
        int offset = (int) (distance * scroll % width);
        for (int i = 0; i <= W / width + 1; i++) {
            long index = first + i;
            int h = 24 + (int) Math.floorMod(index * 73 + index % 7 * 17, 69L);
            int x = i * width - offset, y = base - h;
            g.setColor(color);
            g.fillRect(x, y, width - 5, h);
            g.fillRect(x + 6, y - 7, width / 3, 7);
            g.setColor(new Color(255, 211, 157, 115));
            for (int row = 9; row < h - 4; row += 15)
                for (int col = 7; col < width - 10; col += 16)
                    if ((index + row + col) % 3 != 0) g.fillRect(x + col, y + row, 5, 3);
        }
    }

    private static final String[] DISTRICTS = {"CITY ROOFS", "WIND PASS", "PINE RIDGE", "HARBOR BRIDGE"};
    private static final int DISTRICT_LENGTH = 3200, DAY_LENGTH = 12600;
    private static final Color[] SKY = {new Color(89,176,215), new Color(180,122,167),
            new Color(20,29,66), new Color(122,127,181)};
    private static final Color[] HORIZON = {new Color(239,227,185), new Color(255,169,117),
            new Color(69,83,128), new Color(255,199,154)};

    private static Color blend(Color a, Color b, double t) {
        return new Color((int)Math.round(a.getRed() + t * (b.getRed() - a.getRed())),
                (int)Math.round(a.getGreen() + t * (b.getGreen() - a.getGreen())),
                (int)Math.round(a.getBlue() + t * (b.getBlue() - a.getBlue())));
    }

    private void landscape(Graphics2D g, int district, Color far, Color near) {
        if (district == 0) {
            skyline(g, FLOOR - 25, 62, .13, far);
            skyline(g, FLOOR + 5, 85, .32, near);
            return;
        }
        // Two parallax layers; draw only the landmarks within one screen of the viewport.
        int ridgeOffset = (int)(distance * .13 % 260);
        g.setColor(far);
        for (int x = -260 - ridgeOffset; x < W; x += 260) {
            int peak = district == 3 ? 205 : 143;
            g.fillPolygon(new int[]{x, x+77, x+130, x+175, x+260},
                    new int[]{FLOOR, peak+37, peak, peak+24, FLOOR}, 5);
        }
        int spacing = district == 1 ? 173 : district == 2 ? 53 : 204;
        long first = (long)(distance * .32 / spacing);
        int offset = (int)(distance * .32 % spacing);
        g.setColor(near);
        g.fillRect(0, FLOOR-12, W, 12);
        g.setStroke(new BasicStroke(3));
        for (int i = -1; i <= W / spacing + 1; i++) {
            int x = i * spacing - offset;
            int variation = (int)Math.floorMod((first + i) * 17, 39L);
            switch (district) {
                case 1:
                    int hub = 160 + variation;
                    g.fillPolygon(new int[]{x-4,x,x+4}, new int[]{FLOOR,hub,FLOOR},3);
                    for (int blade = 0; blade < 3; blade++) {
                        double angle = distance / 490 + (first + i) + blade * 2 * Math.PI / 3;
                        g.drawLine(x,hub,x+(int)(32*Math.cos(angle)),hub+(int)(32*Math.sin(angle)));
                    }
                    break;
                case 2:
                    int tip = 163 + variation;
                    g.fillRect(x-3,tip+47,6,FLOOR-tip-47);
                    for (int tier = 0; tier < 3; tier++) {
                        int y = tip + tier*18, radius = 15 + tier*5;
                        g.fillPolygon(new int[]{x-radius,x,x+radius},new int[]{y+34,y,y+34},3);
                    }
                    break;
                case 3:
                    g.fillRect(x-4,162,8,FLOOR-162);
                    g.fillRect(x,224,spacing,6);
                    for (int anchor=24; anchor < 102; anchor+=24) {
                        g.drawLine(x,165,x+anchor,224);
                        g.drawLine(x,165,x-anchor,224);
                    }
                    break;
                default: throw new AssertionError(district);
            }
        }
        g.setStroke(new BasicStroke(1));
    }

    private void drawWorld(Graphics2D g) {
        double phase = (distance % DAY_LENGTH) / DAY_LENGTH;
        double key = phase * 4;
        int from = (int)key, to = (from + 1) % 4;
        double fade = key - from;
        fade = fade * fade * (3 - 2 * fade);
        Color sky = blend(SKY[from], SKY[to], fade);
        Color horizon = blend(HORIZON[from], HORIZON[to], fade);
        g.setPaint(new GradientPaint(0, 59, sky, 0, FLOOR, horizon));
        g.fillRect(0,59,W,FLOOR-59);
        double angle = phase * Math.PI * 2, light = Math.cos(angle);
        g.setColor(new Color(248,243,223,(int)(215*Math.max(0,-light))));
        for (int i=0; i<48; i++) {
            int x=(i*149+i*i*7)%W, y=68+(i*41+i*i*3)%125;
            g.fillOval(x,y,i%5==0?3:2,2);
        }
        int shift = (int)(315*Math.sin(angle));
        g.setColor(GOLD);
        g.fillOval(400+shift, (int)(FLOOR-176*light), 52,52);
        g.setColor(PAPER);
        g.fillOval(400-shift, (int)(FLOOR+176*light), 34,34);
        Color near = blend(new Color(68,109,116), new Color(42,44,76), (1-light)/2);
        Color far = blend(horizon,near,.48);
        int district = (int)((long)(distance / DISTRICT_LENGTH) % DISTRICTS.length);
        // The district boundary scrolls across the viewport instead of swapping the whole scene.
        int boundary = Math.min(W,(int)(DISTRICT_LENGTH - distance % DISTRICT_LENGTH));
        for (int segment=0; segment<2; segment++) {
            int start = segment==0 ? 0 : boundary, end = segment==0 ? boundary : W;
            if (end <= start) continue;
            Graphics2D layer = (Graphics2D)g.create();
            layer.clipRect(start,59,end-start,FLOOR-59);
            landscape(layer,(district+segment)%DISTRICTS.length,far,near);
            layer.dispose();
        }
    }

    private static void limb(Graphics2D g, Color color, int ax, int ay, int bx, int by, int cx, int cy) {
        g.setColor(color);
        g.setStroke(new BasicStroke(5, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(ax, ay, bx, by);
        g.drawLine(bx, by, cx, cy);
    }

    private void runner(Graphics2D screen) {
        Graphics2D g = (Graphics2D) screen.create();
        g.translate(X, FLOOR - (int) height);
        boolean slide = sliding();
        int stride = height > 0 ? 8 : (int) Math.round(11 * Math.sin(distance / 22));
        int hip = slide ? -9 : -22, shoulder = slide ? -14 : -36;
        int lean = slide ? 8 : 3;
        Color denim = new Color(45, 58, 98), skin = new Color(156, 88, 62);
        limb(g, denim, 0, hip, slide ? -13 : -stride, -10, slide ? -22 : -stride - 4, -3);
        limb(g, NIGHT, 0, hip, slide ? 12 : stride + 4, -12, slide ? 21 : stride, -3);
        g.setColor(PAPER);
        g.fillRoundRect(slide ? 18 : stride - 3, -5, 10, 5, 3, 3);
        limb(g, MINT, -1, hip, 1, (hip + shoulder) / 2, lean, shoulder);
        limb(g, skin, lean, shoulder + 2, lean - stride / 2, shoulder + 9, lean + 8 - stride / 2, shoulder + 6);
        g.setColor(skin);
        g.fillOval(lean - 4, shoulder - 14, 13, 14);
        g.setColor(NIGHT);
        g.fillArc(lean - 5, shoulder - 16, 15, 14, 0, 180);
        g.setColor(CORAL);
        g.fillRoundRect(lean - 6, shoulder - 11, 18, 3, 3, 3);
        g.fillPolygon(new int[]{lean - 5, lean - 5, lean - 16}, new int[]{shoulder - 10, shoulder - 7, shoulder - 5}, 3);
        g.dispose();
    }

    private void encounter(Graphics2D g) {
        int x = (int) obstacle, y = FLOOR - hazard.clearance - hazard.height;
        switch (hazard) {
            case CONE:
                g.setColor(CORAL);
                g.fillPolygon(new int[]{x, x + 12, x + 24}, new int[]{FLOOR, y, FLOOR}, 3);
                g.setColor(PAPER);
                g.fillPolygon(new int[]{x+7,x+17,x+19,x+5},new int[]{y+13,y+13,y+18,y+18},4);
                g.setColor(NIGHT);
                g.fillRoundRect(x - 3, FLOOR - 4, 30, 4, 2, 2);
                break;
            case CRATE:
                g.setColor(new Color(123, 64, 62));
                g.fillRoundRect(x, y, 38, 39, 5, 5);
                g.setColor(GOLD);
                g.drawRect(x + 4, y + 4, 30, 31);
                g.drawLine(x + 4, y + 35, x + 34, y + 4);
                g.drawLine(x + 4, y + 4, x + 34, y + 35);
                break;
            case DRONE:
                g.setColor(NIGHT);
                g.fillRoundRect(x + 8, y + 3, 38, 14, 12, 12);
                g.fillRect(x + 3, y + 4, 48, 4);
                int rotor = 4 + (ticks % 4) * 2;
                g.fillOval(x + 5 - rotor, y, 2 * rotor, 4);
                g.fillOval(x + 49 - rotor, y, 2 * rotor, 4);
                g.setColor(CORAL);
                g.fillOval(x + 22, y + 7, 9, 6);
                break;
        }
        if (!collected) {
            int cx = (int) coinX(), cy = coinY();
            g.setColor(NIGHT);
            g.fillOval(cx - 9, cy - 9, 18, 18);
            g.setColor(GOLD);
            g.fillOval(cx - 7, cy - 7, 14, 14);
            g.setColor(new Color(167, 102, 47));
            g.fillRect(cx - 1, cy - 4, 2, 8);
        }
    }

    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        drawWorld(g);
        g.setColor(NIGHT);
        g.fillRect(0, FLOOR, W, getHeight() - FLOOR);
        g.setColor(CORAL);
        g.fillRect(0, FLOOR, W, 4);
        g.setColor(new Color(101, 92, 119));
        for (int x = -(int)(distance % 64); x < W; x += 64) g.drawLine(x, FLOOR + 6, x - 6, FLOOR + 12);
        encounter(g);
        runner(g);
        g.setColor(NIGHT);
        g.fillRect(0, 0, W, 59);
        label(g, "Curve Runner", 22, 36, 25, true, PAPER);
        int district = (int)((long)((distance + X) / DISTRICT_LENGTH) % DISTRICTS.length);
        label(g, DISTRICTS[district], 198, 34, 12, true, MINT);
        label(g, "COINS  " + coins, 448, 35, 15, true, GOLD);
        label(g, "SCORE  " + score(), 568, 35, 15, true, PAPER);
        label(g, "BEST  " + best, 726, 35, 15, true, PAPER);
        if (!active) {
            g.setColor(NIGHT);
            g.fillRoundRect(210, 86, 420, 81, 16, 16);
            label(g, crashed ? "Run complete   /   " + score() + " pts" : "Run the rooftops", 232, 119, 23, true, PAPER);
            label(g, crashed ? "Space or click to retry" : "Jump the cones and crates. Slide under drones.", 232, 146, 15, false, MINT);
        } else if (flash > 0) label(g, "+25", X + 18, FLOOR - (int)height - 45, 17, true, GOLD);
        label(g, "Speed curve", 24, 323, 18, true, PAPER);
        label(g, String.format(Locale.ROOT, "%.3f px/tick", speed), 24, 349, 15, false, MINT);
        label(g, active || crashed ? "Cleared  " + cleared : "Space or click to start", 24, 379, 14, false, PAPER);
        int left = 237, length = 563, bottom = 367;
        label(g, "13", 208, 320, 12, false, PAPER);
        label(g, "6", 216, bottom, 12, false, PAPER);
        label(g, "0 s", left, 387, 12, false, PAPER);
        label(g, "120 s", 768, 387, 12, false, PAPER);
        g.setColor(new Color(95, 94, 120));
        g.drawLine(left, bottom, left + length, bottom);
        int knee = (int)Math.round((13 - startSpeed.getValue()) / 7.2 * length);
        g.setColor(MINT);
        g.drawLine(left, bottom - (startSpeed.getValue() - 6) * 7, left + knee, bottom - 49);
        g.drawLine(left + knee, bottom - 49, left + length, bottom - 49);
        g.setColor(GOLD);
        g.fillOval(left + (int)(Math.min(ticks,7200) * length / 7200.0) - 4,
                bottom - (int)Math.round((speed - 6) * 7) - 4, 9, 9);
        g.dispose();
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            JFrame window = new JFrame("Curve Runner | Rooftop Run");
            CurveRunner game = new CurveRunner();
            window.addWindowFocusListener(new WindowAdapter() {
                public void windowLostFocus(WindowEvent e) { game.duck = game.spaceHeld = false; }
            });
            window.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            window.setContentPane(game);
            window.pack();
            window.setResizable(false);
            window.setLocationRelativeTo(null);
            window.setVisible(true);
        });
    }
}
