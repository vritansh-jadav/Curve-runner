import java.awt.*;
import java.awt.event.*;
import java.util.Locale;
import java.util.Random;
import javax.swing.*;
import javax.sound.sampled.*;
import java.nio.file.*;
import java.io.IOException;

/** A fixed-step rooftop runner with a live speed curve. */
public final class CurveRunner extends JPanel {
    private static final int W = 840, FLOOR = 278, X = 99;
    private static final double STEP_NS = 1e9 / 60;
    private static final Color NIGHT = new Color(26, 28, 54), MINT = new Color(104, 243, 204),
            GOLD = new Color(255, 211, 112), CORAL = new Color(255, 111, 88), PAPER = new Color(249, 244, 228);
    private enum Hazard {
        CONE(24, 30, 0), CRATE(38, 39, 0), DRONE(54, 19, 29),
        TIRE(32, 32, 0), BARRIER(48, 36, 0), HYDRANT(32, 46, 0),
        VENT(42, 28, 0), CABLE_REEL(36, 36, 0), LOG(48, 26, 0), GATE(52, 35, 0);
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
    private static final double MAX_SPEED = 15, ACCELERATION = 0.0017;
    private static final int SHIELD_TICKS = 4 * 60;
    private static final int FLIGHT_TICKS = 5 * 60, FLIGHT_HEIGHT = 115;
    private int flightTicks, nextJetpackCoins;
    private boolean landing;
    private Hazard hazard, nextHazard;
    private double nextObstacle, pickupX;
    private int shieldTicks, nextPickupScore, pickupCount;
    private boolean pickupVisible, crossingProtected;
    private boolean active, crashed, duck, passed, collected, spaceHeld;
    private long lastTime;
    private static final Hazard[] SIGNATURES = {Hazard.VENT,Hazard.CABLE_REEL,Hazard.LOG,Hazard.GATE};
    private final Path recordFile = Paths.get(System.getProperty("curverunner.data",
            System.getenv().getOrDefault("LOCALAPPDATA", System.getProperty("user.home"))),"CurveRunner","distance.txt");
    private long recordDistance, targetDistance;
    private final Clip[] cues = new Clip[3];
    private boolean muted;

    private void saveDistance() {
        long finished = (long)distance;
        if (finished <= recordDistance) return;
        recordDistance = finished;
        try {
            Files.createDirectories(recordFile.getParent());
            Files.writeString(recordFile, Long.toString(finished));
        } catch (IOException | SecurityException ignored) { /* Keep the session record on read-only storage. */ }
    }

    // Three short PCM tones are generated once. Each gameplay cue restarts a cached clip in O(1).
    private void prepareAudio() {
        if (GraphicsEnvironment.isHeadless()) return;
        int[] pitch = {990, 530, 330}, duration = {80, 220, 180};
        for (int i = 0; i < cues.length; i++) {
            byte[] pcm = new byte[16 * duration[i]];
            double phase = 0;
            for (int j=0; j<pcm.length; j++) {
                double progress = (double)j / pcm.length;
                phase += 2*Math.PI*(pitch[i] + (i==1 ? 450*progress : 0))/16000;
                pcm[j]=(byte)(34*Math.sin(phase)*Math.min(1,j/60.0)*(1-progress));
            }
            try {
                Clip clip = AudioSystem.getClip();
                clip.open(new AudioFormat(16000,8,1,true,false),pcm,0,pcm.length);
                cues[i]=clip;
            } catch (LineUnavailableException | IllegalArgumentException | SecurityException ignored) { return; }
        }
    }

    private void cue(int index) {
        Clip clip = cues[index];
        if (muted || clip == null) return;
        clip.stop();
        clip.setFramePosition(0);
        clip.start();
    }

    static double nextSpeed(double current) {
        return Math.min(MAX_SPEED, current + ACCELERATION);
    }

    private CurveRunner() {
        try { recordDistance = Long.parseLong(Files.readString(recordFile).trim()); }
        catch (IOException | NumberFormatException | SecurityException ignored) { recordDistance = 0; }
        prepareAudio();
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
        JCheckBox mute = new JCheckBox("Mute");
        mute.setOpaque(false);
        mute.setFocusable(false);
        mute.addActionListener(e -> {
            muted = mute.isSelected();
            if (muted) for (Clip clip : cues) if (clip != null) clip.stop();
        });
        controls.add(mute);
        add(controls, BorderLayout.SOUTH);
        reset.addActionListener(e -> reset());
        startSpeed.addChangeListener(e -> reset());
        bind("pressed SPACE", () -> { if (!spaceHeld) jump(); spaceHeld = true; });
        bind("released SPACE", () -> spaceHeld = false);
        bind("pressed DOWN", () -> duck = true);
        bind("released DOWN", () -> duck = false);
        bind("pressed J", this::launchJetpack);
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
        saveDistance();
        targetDistance = recordDistance;
        speed = startSpeed.getValue();
        setting.setText("Starting speed   " + (int) speed);
        height = lift = distance = pending = 0;
        ticks = cleared = coins = flash = 0;
        active = crashed = duck = passed = collected = spaceHeld = false;
        obstacle = W - 100;
        hazard = Hazard.CONE;
        queueObstacle(1);
        shieldTicks = pickupCount = 0;
        flightTicks = 0;
        landing = false;
        nextJetpackCoins = 75;
        nextPickupScore = 5000;
        pickupVisible = crossingProtected = false;
        repaint();
    }

    private void queueObstacle(int index) {
        Hazard[] types = Hazard.values();
        // Early gaps are gentle. Over 20,000 pixels, widen the range of encounter timings.
        double progress = Math.min(1.0, distance / 20_000.0);
        double shortestGap = 810 - 210 * progress;
        double spread = 150 + 510 * progress;
        // At maximum speed even the shortest gap allows 40 ticks for a 35-tick jump.
        nextObstacle = obstacle + shortestGap + random.nextDouble() * spread;
        int common = Hazard.VENT.ordinal();
        if (index % 4 == 2) {
            // Predict the district at crossing using the same capped acceleration as the live run.
            double travel = Math.max(0, nextObstacle-X);
            double toCap = (MAX_SPEED-speed)/ACCELERATION;
            double rampDistance = (speed+MAX_SPEED)*toCap/2;
            double arrival = travel <= rampDistance ? 2*travel/(speed+Math.sqrt(speed*speed+2*ACCELERATION*travel))
                    : toCap + (travel-rampDistance)/MAX_SPEED;
            int district = (int)((long)((sceneryPosition()+arrival*2.5+X)/DISTRICT_LENGTH)%SIGNATURES.length);
            nextHazard = SIGNATURES[district];
        } else {
            nextHazard = index < common ? types[index] : types[random.nextInt(common)];
            if (nextHazard == hazard) nextHazard = types[(hazard.ordinal()+1)%common];
        }
    }

    private void jump() {
        if (crashed) reset();
        if (!active) lastTime = System.nanoTime();
        active = true;
        if (height == 0) { duck = false; lift = 11; }
    }

    private boolean sliding() { return duck && height == 0; }
    private void launchJetpack() {
        if (!active || inFlightSequence() || shieldTicks > 0 || coins < nextJetpackCoins) return;
        flightTicks = FLIGHT_TICKS;
        nextJetpackCoins = coins + 125; // Store at most one charge, even if activation is delayed.
        duck = false;
        lift = 0;
    }

    private boolean inFlightSequence() { return landing || flightTicks > 0; }
    private int score() { return cleared * 10 + coins * 25; }
    private int coinY(Hazard hazard) {
        // Rendering and pickup detection share the chest-height flight path.
        if (inFlightSequence()) return FLOOR - (int)Math.round(height) - 24;
        return FLOOR - (hazard == Hazard.DRONE ? 13 : 100);
    }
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
        boolean flightProtected = inFlightSequence();
        if (flightTicks > 0) {
            height = Math.min(FLIGHT_HEIGHT, height + 7);
            lift = 0;
        } else {
            height = Math.max(0, height + lift);
            lift = height == 0 ? 0 : lift - 0.65;
            if (height == 0) landing = false;
        }
        obstacle -= speed;
        nextObstacle -= speed;
        if (pickupVisible) pickupX -= speed;
        int body = sliding() ? 23 : 48;
        double feet = FLOOR - height, top = feet - body;
        int bottom = FLOOR - hazard.clearance;
        // Collect on the runner's body before testing hazards in this tick.
        if (!flightProtected && pickupVisible && Math.abs(pickupX - X) < 21 && feet > FLOOR - 43 && top < FLOOR - 23) {
            shieldTicks = SHIELD_TICKS;
            pickupVisible = false;
        }
        if (pickupVisible && pickupX < -12) pickupVisible = false;
        boolean overlapping = obstacle < X + 12 && obstacle + hazard.width > X - 9
                && feet > bottom - hazard.height && top < bottom;
        if (!overlapping) crossingProtected = false;
        if (overlapping && (shieldTicks > 0 || flightProtected)) crossingProtected = true;
        if (overlapping && !crossingProtected) {
            active = false;
            crashed = true;
            saveDistance();
            return;
        }
        if (flash > 0) flash--;
        if (!collected && Math.abs(coinX() - X) < 20 && coinY(hazard) + 8 > top && coinY(hazard) - 8 < feet) {
            collected = true;
            coins++;
            cue(coins == nextJetpackCoins ? 1 : 0);
            flash = 26;
        }
        if (!passed && obstacle + hazard.width < X - 9) { passed = true; cleared++; }
        best = Math.max(best, score());
        if (obstacle < -80) {
            hazard = nextHazard;
            obstacle = nextObstacle;
            queueObstacle(cleared + 1);
            collected = passed = false;
        }
        if (!pickupVisible && score() >= nextPickupScore) {
            // Place the pickup in a clear stretch, ahead of the next approaching obstacle.
            pickupX = nextObstacle - 160;
            pickupVisible = true;
            pickupCount++;
            nextPickupScore = score() + 2000 + Math.min(6, pickupCount) * 500 + random.nextInt(751);
        }
        if (shieldTicks > 0) shieldTicks--;
        if (flightTicks > 0) {
            flightTicks--;
            if (flightTicks == 60) cue(2);
            if (flightTicks == 0) landing = true;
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

    private double sceneryPosition() { return ticks * 2.5; }
    private void skyline(Graphics2D g, int base, int width, double scroll, Color color) {
        long first = (long) (sceneryPosition() * scroll / width);
        int offset = (int) (sceneryPosition() * scroll % width);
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
    private static final int DISTRICT_LENGTH = 5000, DAY_LENGTH = 18000;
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
        int ridgeOffset = (int)(sceneryPosition() * .13 % 260);
        g.setColor(far);
        for (int x = -260 - ridgeOffset; x < W; x += 260) {
            int peak = district == 3 ? 205 : 143;
            g.fillPolygon(new int[]{x, x+77, x+130, x+175, x+260},
                    new int[]{FLOOR, peak+37, peak, peak+24, FLOOR}, 5);
        }
        int spacing = district == 1 ? 173 : district == 2 ? 53 : 204;
        long first = (long)(sceneryPosition() * .32 / spacing);
        int offset = (int)(sceneryPosition() * .32 % spacing);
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
                        double angle = sceneryPosition() / 490 + (first + i) + blade * 2 * Math.PI / 3;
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
        double phase = (sceneryPosition() % DAY_LENGTH) / DAY_LENGTH;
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
        int district = (int)((long)(sceneryPosition() / DISTRICT_LENGTH) % DISTRICTS.length);
        // The district boundary scrolls across the viewport instead of swapping the whole scene.
        int boundary = Math.min(W,(int)(DISTRICT_LENGTH - sceneryPosition() % DISTRICT_LENGTH));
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

    private void encounter(Graphics2D g, Hazard hazard, double position, boolean collected) {
        int x = (int) position, y = FLOOR - hazard.clearance - hazard.height;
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
            case TIRE:
                g.setColor(NIGHT);
                g.fillOval(x, y, 32, 32);
                g.setColor(new Color(133, 150, 163));
                g.fillOval(x + 7, y + 7, 18, 18);
                g.setColor(NIGHT);
                g.fillOval(x + 12, y + 12, 8, 8);
                g.setColor(PAPER);
                double rotation = -distance / 16;
                g.fillOval(x + 14 + (int)(12 * Math.cos(rotation)),
                        y + 14 + (int)(12 * Math.sin(rotation)), 4, 4);
                break;
            case BARRIER:
                g.setColor(NIGHT);
                g.fillRect(x + 5, y + 16, 5, 20);
                g.fillRect(x + 38, y + 16, 5, 20);
                g.setColor(GOLD);
                g.fillRoundRect(x, y, 48, 20, 4, 4);
                g.setColor(NIGHT);
                for (int stripe = 4; stripe <= 30; stripe += 13)
                    g.fillPolygon(new int[]{x+stripe,x+stripe+6,x+stripe+14,x+stripe+8},
                            new int[]{y+17,y+17,y+3,y+3}, 4);
                break;
            case HYDRANT:
                g.setColor(new Color(162, 48, 63));
                g.fillRoundRect(x, y + 18, 32, 11, 5, 5);
                g.setColor(CORAL);
                g.fillRoundRect(x + 6, y, 20, 45, 13, 13);
                g.fillRect(x + 3, y + 41, 26, 5);
                g.setColor(NIGHT);
                g.fillRoundRect(x + 5, y + 10, 22, 4, 3, 3);
                g.fillOval(x + 12, y + 20, 8, 8);
                break;
            case VENT:
                g.setColor(NIGHT); g.fillRoundRect(x,y,42,28,5,5);
                g.setColor(MINT);
                for(int row=5;row<25;row+=6) g.fillRect(x+5,y+row,32,2);
                break;
            case CABLE_REEL:
                g.setColor(NIGHT); g.fillOval(x,y,36,36);
                g.setColor(GOLD); g.drawOval(x+4,y+4,27,27); g.drawOval(x+8,y+8,19,19);
                g.fillOval(x+14,y+14,8,8);
                break;
            case LOG:
                g.setColor(new Color(108,66,47)); g.fillRoundRect(x,y,48,26,14,14);
                g.setColor(GOLD); g.fillOval(x+2,y+2,18,22);
                g.setColor(NIGHT); g.drawOval(x+6,y+6,10,14); g.drawLine(x+24,y+9,x+42,y+7);
                break;
            case GATE:
                g.setColor(NIGHT); g.fillRect(x+2,y+2,7,33); g.fillRect(x+43,y+2,7,33);
                g.setColor(PAPER); g.fillRoundRect(x,y,52,13,4,4);
                g.setColor(CORAL);
                for(int stripe=4;stripe<44;stripe+=13) g.fillRect(x+stripe,y+1,7,11);
                break;
        }
        if (!collected) {
            int cx = (int)(position + hazard.width / 2.0), cy = coinY(hazard);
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
        double flagPosition = X + targetDistance - distance;
        if (targetDistance > 0 && flagPosition >= -45 && flagPosition <= W) {
            int fx=(int)flagPosition;
            g.setColor(PAPER); g.fillRect(fx,FLOOR-71,3,71);
            g.setColor(NIGHT); g.fillRect(fx+3,FLOOR-71,39,17);
            label(g,"BEST",fx+7,FLOOR-58,11,true,GOLD);
        }
        encounter(g, hazard, obstacle, collected);
        encounter(g, nextHazard, nextObstacle, false);
        if (pickupVisible) {
            int px = (int)pickupX, py = FLOOR - 33;
            g.setColor(NIGHT);
            g.fillOval(px-12,py-12,24,24);
            g.setColor(MINT);
            g.fillPolygon(new int[]{px-7,px+7,px+6,px,px-6},
                    new int[]{py-7,py-7,py+2,py+8,py+2},5);
        }
        if (shieldTicks > 0) {
            g.setColor(MINT);
            g.drawOval(X-24,FLOOR-(int)height-55,50,58);
        }
        runner(g);
        if (inFlightSequence()) {
            int packX = X - 14, packY = FLOOR - (int)height - 37;
            g.setColor(NIGHT);
            g.fillRoundRect(packX, packY, 11, 21, 5, 5);
            g.setColor(GOLD);
            g.fillRoundRect(packX+2, packY+3, 7, 14, 3, 3);
            if (flightTicks > 0) {
                g.setColor(CORAL);
                g.fillPolygon(new int[]{packX+1,packX+9,packX+5},
                        new int[]{packY+20,packY+20,packY+29+(ticks%5)},3);
            }
        }
        g.setColor(NIGHT);
        g.fillRect(0, 0, W, 59);
        label(g, "Curve Runner", 22, 36, 25, true, PAPER);
        int district = (int)((long)((sceneryPosition() + X) / DISTRICT_LENGTH) % DISTRICTS.length);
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
        if (flightTicks > 0 || shieldTicks > 0) {
            boolean flying = flightTicks > 0;
            int remaining = flying ? flightTicks : shieldTicks;
            Color accent = flying ? GOLD : MINT;
            String time = String.format(Locale.ROOT,"%s   %.1f s", flying ? "Jetpack" : "Shield",
                    Math.ceil(remaining / 6.0) / 10.0);
            label(g, time, 24, 302, 14, true, accent);
            g.setColor(new Color(78,77,97));
            g.fillRoundRect(165,294,140,7,5,5);
            g.setColor(accent);
            g.fillRoundRect(165,294,(int)Math.ceil(140.0 * remaining / (flying ? FLIGHT_TICKS : SHIELD_TICKS)),7,5,5);
        } else {
            String status = landing ? "Jetpack landing" : coins >= nextJetpackCoins ? "Jetpack ready   ·   Press J"
                    : "Jetpack in " + (nextJetpackCoins-coins) + " coins";
            label(g, status, 24, 302, 13, true, GOLD);
        }
        if (pickupVisible) label(g, "Collect the mint shield", 375, 302, 13, true, MINT);
        label(g, "Speed curve", 24, 323, 18, true, PAPER);
        label(g, String.format(Locale.ROOT, "%.3f px/tick", speed), 24, 349, 15, false, MINT);
        label(g, active || crashed ? "Cleared  " + cleared : "Space or click to start", 24, 379, 14, false, PAPER);
        int left = 237, length = 563, bottom = 367;
        label(g, Integer.toString((int)MAX_SPEED), 208, 320, 12, false, PAPER);
        label(g, "6", 216, bottom, 12, false, PAPER);
        label(g, "0 s", left, 387, 12, false, PAPER);
        label(g, "120 s", 768, 387, 12, false, PAPER);
        g.setColor(new Color(95, 94, 120));
        g.drawLine(left, bottom, left + length, bottom);
        int knee = (int)Math.round((MAX_SPEED - startSpeed.getValue()) / (7200 * ACCELERATION) * length);
        g.setColor(MINT);
        g.drawLine(left, bottom - (int)Math.round((startSpeed.getValue() - 6) * (49.0 / (MAX_SPEED - 6))), left + knee, bottom - 49);
        g.drawLine(left + knee, bottom - 49, left + length, bottom - 49);
        g.setColor(GOLD);
        g.fillOval(left + (int)(Math.min(ticks,7200) * length / 7200.0) - 4,
                bottom - (int)Math.round((speed - 6) * (49.0 / (MAX_SPEED - 6))) - 4, 9, 9);
        g.dispose();
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            JFrame window = new JFrame("Curve Runner | Rooftop Run");
            CurveRunner game = new CurveRunner();
            window.addWindowListener(new WindowAdapter() {
                public void windowClosing(WindowEvent e) { game.saveDistance(); }
            });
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
