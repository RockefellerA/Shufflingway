package shufflingway.dialog;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Insets;
import java.awt.Point;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.border.Border;
import javax.swing.border.TitledBorder;

import shufflingway.CardData;
import shufflingway.FontLoader;
import shufflingway.ImageCache;
import shufflingway.ThemeColors;
import shufflingway.UiScale;
import shufflingway.graphics.CardAnimation;
import shufflingway.graphics.CardCaption;
import shufflingway.graphics.HiDpiCanvas;

/**
 * The two halves of Kefka 15-071H: "Divide all the Forwards opponent controls into N groups …
 * Your opponent selects 1 group among them. Put all the Forwards of the other groups into the
 * Break Zone."
 *
 * <p>Two dialogs because two players decide, one after the other, and neither sees the other's
 * screen. {@link #showDivide} puts the Forwards in a holding row and lets the ability's controller
 * drag each one into a coloured group; {@link #showSelect} shows the finished groups to the player
 * who owns those Forwards and asks which one survives. The second is laid out from the first's
 * answer, so the player choosing sees the split exactly as it was made.
 *
 * <p>Neither can be dismissed. The ability has already been paid for by the time either opens, and
 * a closed dialog would leave the effect half-resolved — and, in a networked game, one client
 * waiting on an answer that is never sent.
 *
 * <p>Cards are drawn smaller than in the hand pickers: three groups side by side, each wide enough
 * for a board's worth of Forwards, does not fit at full size.
 */
public final class DivideIntoGroupsDialog {

    private DivideIntoGroupsDialog() {}

    /** A card in the holding row, waiting to be put in a group. */
    private static final int UNASSIGNED = -1;

    private static final int TILE_W = CardAnimation.CARD_W * 3 / 5;
    private static final int TILE_H = CardAnimation.CARD_H * 3 / 5;

    /**
     * Group colours, in order. Chosen to stay apart from the blue and yellow the board's own
     * selection glow uses, so a group tint never reads as "this card is selected".
     */
    private static final Color[] ZONE_COLORS = {
        new Color(198,  76,  76),   // red
        new Color( 88, 148,  96),   // green
        new Color(150, 108, 186),   // violet
        new Color(202, 152,  70),   // amber — only reached if a future card asks for four
    };

    // -------------------------------------------------------------------------
    // Dividing
    // -------------------------------------------------------------------------

    /**
     * Asks the local player to put every card in {@code cards} into one of {@code groupCount}
     * groups, and returns the group each one ended up in, positionally.
     *
     * <p>Submit stays disabled until the holding row is empty: the card says to divide <em>all</em>
     * the Forwards, so leaving one out is not a division. Groups may be empty — the card says so
     * outright, and an empty group is the whole point of the effect when the player wants to make
     * every option a bad one.
     */
    public static List<Integer> showDivide(JFrame owner, List<CardData> cards, int groupCount,
                                           Consumer<String> onZoom, Runnable onZoomHide) {
        JDialog dlg = modalDialog(owner, "Divide your opponent's Forwards");
        DivideBoard board = new DivideBoard(cards, groupCount, onZoom, onZoomHide);
        board.submit.addActionListener(ae -> { onZoomHide.run(); dlg.dispose(); });
        show(dlg, owner, board);
        return board.assignment();
    }

    /**
     * The holding row above the groups, and the cards dragged between them. A card picked up follows
     * the pointer, a dashed outline keeping its place, and the group it would land in lights up; let
     * go anywhere else, it goes back where it was.
     *
     * <p>Every row is a card tall whether or not a card is in it, so there is somewhere to drop the
     * first one, and the groups stay as they are until one of them needs another's room.
     */
    static final class DivideBoard extends JPanel {

        /** How far the pointer moves with the button down before a press becomes a drag. */
        private static final int DRAG_THRESHOLD = 5;
        private static final Color  SHADOW = new Color(0, 0, 0, 90);
        private static final Border LIFTED = CardAnimation.createCardGlowBorder(Color.YELLOW);

        final Zone       holding;
        final List<Zone> groups = new ArrayList<>();
        final List<Tile> tiles;
        final JButton    submit = new JButton("Submit");

        private final JLabel status = new JLabel("", SwingConstants.CENTER);
        /** The group each card is in, or {@link #UNASSIGNED}. */
        private final int[] group;

        /** The card the button went down on, or {@code null}. */
        private Tile    pressed;
        private boolean dragging;
        /** Where in the card the pointer took hold of it, and where the pointer is now, in this panel. */
        private Point   grab, pointer;

        DivideBoard(List<CardData> cards, int groupCount, Consumer<String> onZoom, Runnable onZoomHide) {
            super(new BorderLayout(0, UiScale.scale(8)));
            group = new int[cards.size()];
            Arrays.fill(group, UNASSIGNED);
            tiles = buildTiles(cards);
            for (Tile tile : tiles) {
                MouseAdapter mouse = tileMouse(tile, onZoom, onZoomHide);
                tile.addMouseListener(mouse);
                tile.addMouseMotionListener(mouse);
                tile.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            }

            Dimension size = sizeOf(tiles);
            holding = new Zone("Forwards to divide — drag each one into a group", Color.GRAY, size, cards.size());
            GroupRow groupRow = new GroupRow();
            // An even split, and one more, before a group's cards have to overlap.
            int across = Math.min(cards.size(), (cards.size() + groupCount - 1) / groupCount + 1);
            for (int g = 0; g < groupCount; g++) {
                Zone zone = new Zone("Group " + (g + 1), zoneColor(g), size, across);
                groups.add(zone);
                groupRow.addGroup(zone, zone);
            }

            status.setFont(FontLoader.loadPixelFont(10));
            submit.setFont(FontLoader.loadPixelFont(11));
            JPanel south = new JPanel(new BorderLayout(UiScale.scale(8), 0));
            south.add(status, BorderLayout.CENTER);
            south.add(submit, BorderLayout.EAST);

            add(holding,  BorderLayout.NORTH);
            add(groupRow, BorderLayout.CENTER);
            add(south,    BorderLayout.SOUTH);
            place();
        }

        /** The group each card is in, one entry per card in the order they were given. */
        List<Integer> assignment() {
            return Arrays.stream(group).boxed().toList();
        }

        /** Puts every card in the row it belongs to. */
        private void place() {
            holding.removeAll();
            for (Zone z : groups) z.removeAll();
            int left = 0;
            for (int i = 0; i < tiles.size(); i++) {
                (group[i] == UNASSIGNED ? holding : groups.get(group[i])).addCard(tiles.get(i));
                if (group[i] == UNASSIGNED) left++;
            }
            status.setText(left > 0
                    ? left + (left == 1 ? " Forward" : " Forwards") + " still to place — every one has to go in a group."
                    : "All placed. Your opponent will keep one group; the rest are broken.");
            submit.setEnabled(left == 0);
            revalidate();
            repaint();
        }

        private MouseAdapter tileMouse(Tile tile, Consumer<String> onZoom, Runnable onZoomHide) {
            return new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { if (!dragging) onZoom.accept(tile.card.imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { if (!dragging) onZoomHide.run(); }
                @Override public void mousePressed(MouseEvent e) {
                    if (!SwingUtilities.isLeftMouseButton(e) || pressed != null) return;
                    pressed = tile;
                    grab    = e.getPoint();
                }
                // Swing sends the whole drag, and the release, to the card the button went down on.
                @Override public void mouseDragged(MouseEvent e) {
                    if (pressed != tile) return;
                    if (!dragging) {
                        if (e.getPoint().distance(grab) < DRAG_THRESHOLD) return;
                        dragging = true;
                        tile.setLifted(true);
                        onZoomHide.run();
                    }
                    pointer = SwingUtilities.convertPoint(tile, e.getPoint(), DivideBoard.this);
                    light(zoneAt(pointer));
                    repaint();
                }
                @Override public void mouseReleased(MouseEvent e) {
                    if (pressed != tile || !SwingUtilities.isLeftMouseButton(e)) return;
                    pressed = null;
                    if (!dragging) return;   // a click, not a drag
                    dragging = false;
                    tile.setLifted(false);
                    light(null);
                    Zone onto = zoneAt(SwingUtilities.convertPoint(tile, e.getPoint(), DivideBoard.this));
                    if (onto != null) group[tiles.indexOf(tile)] = groups.indexOf(onto);   // -1, UNASSIGNED, for the holding row
                    place();
                }
            };
        }

        /** The row under {@code p}, or {@code null} between and outside them. */
        private Zone zoneAt(Point p) {
            if (contains(holding, p)) return holding;
            for (Zone z : groups) if (contains(z, p)) return z;
            return null;
        }

        private boolean contains(Zone z, Point p) {
            return z.contains(SwingUtilities.convertPoint(this, p, z));
        }

        private void light(Zone lit) {
            holding.setLit(holding == lit);
            for (Zone z : groups) z.setLit(z == lit);
        }

        /** So that a card's art arriving mid-drag is painted under the card being dragged, not over it. */
        @Override
        protected boolean isPaintingOrigin() {
            return true;
        }

        /** The dragged card, drawn over everything else. */
        @Override
        protected void paintChildren(Graphics g) {
            super.paintChildren(g);
            if (!dragging) return;
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                int w = pressed.getWidth(), h = pressed.getHeight();
                g2.translate(pointer.x - grab.x, pointer.y - grab.y);
                g2.setColor(SHADOW);
                g2.fillRect(4, 6, w, h);
                pressed.paintFace(g2);
                LIFTED.paintBorder(this, g2, 0, 0, w, h);
            } finally {
                g2.dispose();
            }
        }
    }

    // -------------------------------------------------------------------------
    // Selecting
    // -------------------------------------------------------------------------

    /**
     * Shows {@code cards} laid out by {@code assignment} and asks the local player which group to
     * keep, returning its number. Every group is offered, empty ones included: keeping nothing is a
     * legal answer, and hiding it would misrepresent the choice the divider actually left.
     */
    public static int showSelect(JFrame owner, List<CardData> cards, List<Integer> assignment,
                                 int groupCount, Consumer<String> onZoom, Runnable onZoomHide) {
        JDialog dlg = modalDialog(owner, "Choose the group to keep");
        final int[] kept = { 0 };
        show(dlg, owner, selectBoard(cards, assignment, groupCount, onZoom, onZoomHide,
                g -> { kept[0] = g; onZoomHide.run(); dlg.dispose(); }));
        return kept[0];
    }

    /** The finished groups, each over the button that hands its number to {@code onKeep}. */
    static JPanel selectBoard(List<CardData> cards, List<Integer> assignment, int groupCount,
                              Consumer<String> onZoom, Runnable onZoomHide, IntConsumer onKeep) {
        List<Tile> tiles = buildTiles(cards);
        for (Tile tile : tiles)
            tile.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { onZoom.accept(tile.card.imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { onZoomHide.run(); }
            });
        Dimension size = sizeOf(tiles);
        int[] members = new int[groupCount];
        for (int g : assignment) if (g >= 0 && g < groupCount) members[g]++;

        GroupRow groupRow = new GroupRow();
        for (int g = 0; g < groupCount; g++) {
            final int number = g;
            Zone zone = new Zone("Group " + (g + 1), zoneColor(g), size, members[g]);
            for (int i = 0; i < cards.size() && i < assignment.size(); i++)
                if (assignment.get(i) == number) zone.addCard(tiles.get(i));
            if (members[g] == 0) {
                JLabel empty = new JLabel("No Forwards", SwingConstants.CENTER);
                empty.setFont(FontLoader.loadPixelFont(10));
                empty.setPreferredSize(size);
                zone.addCard(empty);
            }
            JButton keep = new JButton("Keep group " + (g + 1));
            keep.setFont(FontLoader.loadPixelFont(11));
            keep.addActionListener(ae -> onKeep.accept(number));

            JPanel column = new JPanel(new BorderLayout(0, UiScale.scale(6)));
            column.add(zone, BorderLayout.CENTER);
            column.add(keep, BorderLayout.SOUTH);
            groupRow.addGroup(column, zone);
        }

        JLabel note = new JLabel(
                "Your opponent divided your Forwards. Keep one group — the rest are put into the Break Zone.",
                SwingConstants.CENTER);
        note.setFont(FontLoader.loadPixelFont(10));

        JPanel body = new JPanel(new BorderLayout(0, UiScale.scale(8)));
        body.add(note,     BorderLayout.NORTH);
        body.add(groupRow, BorderLayout.CENTER);
        return body;
    }

    // -------------------------------------------------------------------------
    // Pieces
    // -------------------------------------------------------------------------

    /**
     * A row for cards with a coloured, titled border: as tall as a card whatever is in it, and
     * preferably {@code across} cards wide. More than fit side by side overlap, each over the one
     * before it, so the row never runs onto a second line.
     */
    static final class Zone extends JPanel {

        private static final int GAP = UiScale.scale(6);

        private final Color     color;
        private final Dimension card;
        private final int       across;

        Zone(String title, Color color, Dimension card, int across) {
            super(null);
            this.color  = color;
            this.card   = card;
            this.across = Math.max(1, across);
            TitledBorder border = BorderFactory.createTitledBorder(
                    BorderFactory.createLineBorder(color, UiScale.scale(3)), title);
            border.setTitleFont(FontLoader.loadPixelFont(11));
            border.setTitleColor(ThemeColors.text(color.darker()));
            setBorder(border);
            setLit(false);
        }

        /** Tinted rather than filled, so the cards stay readable on it, and more strongly while a card is held over it. */
        void setLit(boolean lit) {
            setBackground(ThemeColors.tint(color, lit ? 0.35f : 0.11f));
        }

        /** Adds {@code c} at the right-hand end. Swing draws the first component on top, so the newest goes first. */
        void addCard(Component c) {
            add(c, 0);
        }

        /** The width that shows {@code cards} cards side by side. */
        private int widthFor(int cards) {
            Insets in = getInsets();
            return in.left + in.right + cards * card.width + (cards + 1) * GAP;
        }

        /** The width that shows every card now in it, and never less than one card's. */
        int neededWidth() {
            return widthFor(Math.max(1, getComponentCount()));
        }

        @Override
        public Dimension getPreferredSize() {
            Insets in = getInsets();
            return new Dimension(widthFor(across), in.top + in.bottom + card.height + 2 * GAP);
        }

        @Override
        public void doLayout() {
            int n = getComponentCount();
            Insets in = getInsets();
            int room = getWidth() - in.left - in.right - 2 * GAP;
            int step = n < 2 ? 0 : Math.max(0, Math.min(card.width + GAP, (room - card.width) / (n - 1)));
            for (int i = 0; i < n; i++)
                getComponent(n - 1 - i).setBounds(in.left + GAP + i * step, in.top + GAP, card.width, card.height);
        }

        /** The cards may overlap. */
        @Override
        public boolean isOptimizedDrawingEnabled() {
            return false;
        }
    }

    /**
     * The groups side by side, equally wide until one holds more cards than its share has room for.
     * It then takes what it needs from the others, so that no card is covered while the row as a
     * whole has room for them all.
     */
    private static final class GroupRow extends JPanel {

        private static final int GAP = UiScale.scale(8);

        private final List<Zone> zones = new ArrayList<>();

        GroupRow() {
            super(null);
        }

        /** Adds the group {@code zone}, shown in {@code column}: itself, or the panel it stands in. */
        void addGroup(JComponent column, Zone zone) {
            zones.add(zone);
            add(column);
        }

        @Override
        public Dimension getPreferredSize() {
            int widest = 0, tallest = 0, needed = 0;
            for (int i = 0; i < zones.size(); i++) {
                Dimension d = getComponent(i).getPreferredSize();
                widest  = Math.max(widest, d.width);
                tallest = Math.max(tallest, d.height);
                needed += zones.get(i).neededWidth();
            }
            return new Dimension(Math.max(widest * zones.size(), needed) + GAP * (zones.size() - 1), tallest);
        }

        @Override
        public void doLayout() {
            int[] widths = share(zones.stream().mapToInt(Zone::neededWidth).toArray(),
                    getWidth() - GAP * (zones.size() - 1), zones.stream().mapToInt(z -> z.widthFor(1)).max().orElse(0));
            int x = 0;
            for (int i = 0; i < widths.length; i++) {
                getComponent(i).setBounds(x, 0, widths[i], getHeight());
                x += widths[i] + GAP;
            }
        }
    }

    /**
     * Splits {@code room} between groups that need {@code needs}: equally, but for those that need
     * more than an equal share. Without room for them all, each gets {@code least} and the rest goes
     * by how much more it needs.
     */
    static int[] share(int[] needs, int room, int least) {
        int[] widths = new int[needs.length];
        int total = Arrays.stream(needs).sum();
        if (total > room) {
            int spare = Math.max(0, room - least * needs.length), wanted = Math.max(1, total - least * needs.length);
            for (int i = 0; i < needs.length; i++) widths[i] = least + spare * (needs[i] - least) / wanted;
            return widths;
        }
        int left = room, open = needs.length;
        for (boolean took = true; took; ) {
            took = false;
            for (int i = 0; i < needs.length; i++) {
                if (widths[i] > 0 || needs[i] <= left / open) continue;
                widths[i] = needs[i];
                left -= needs[i];
                open--;
                took = true;
            }
        }
        for (int i = 0; i < needs.length; i++) if (widths[i] == 0) widths[i] = left / open;
        return widths;
    }

    /** A card's picture with its name under it, at group-dialog size. */
    static final class Tile extends JPanel {

        private static final Border OUTLINE = BorderFactory.createDashedBorder(Color.GRAY, 2, 6, 4, true);

        final CardData card;
        private boolean lifted;

        Tile(CardData card) {
            super(new BorderLayout(0, UiScale.scale(2)));
            this.card = card;
            JLabel art = new JLabel("...", SwingConstants.CENTER);
            art.setPreferredSize(new Dimension(TILE_W, TILE_H));
            art.setOpaque(true);
            art.setBackground(Color.DARK_GRAY);
            art.setForeground(Color.WHITE);
            art.setFont(FontLoader.loadPixelFont(9));
            loadTileImage(art, card.imageUrl());

            setBorder(BorderFactory.createLineBorder(Color.LIGHT_GRAY, 1));
            add(art, BorderLayout.CENTER);
            add(new CardCaption(card.name(), CardCaption.SIZE, TILE_W, UiScale.scale(16)), BorderLayout.SOUTH);
        }

        /** While lifted, only an outline is drawn in the card's place. */
        void setLifted(boolean lifted) {
            this.lifted = lifted;
            setOpaque(!lifted);
        }

        @Override
        public void paint(Graphics g) {
            if (lifted) OUTLINE.paintBorder(this, g, 0, 0, getWidth(), getHeight());
            else super.paint(g);
        }

        /** The card itself, lifted or not. */
        void paintFace(Graphics g) {
            g.setColor(getBackground());
            g.fillRect(0, 0, getWidth(), getHeight());
            super.paint(g);
        }
    }

    /** A tile for each card, their names levelled so that all are one height. */
    private static List<Tile> buildTiles(List<CardData> cards) {
        List<Tile> tiles = cards.stream().map(Tile::new).toList();
        CardCaption.level(tiles);
        return tiles;
    }

    private static Dimension sizeOf(List<Tile> tiles) {
        return tiles.isEmpty() ? new Dimension(TILE_W, TILE_H) : tiles.get(0).getPreferredSize();
    }

    private static Color zoneColor(int group) {
        return ZONE_COLORS[group % ZONE_COLORS.length];
    }

    /** A dialog that has to be answered. */
    private static JDialog modalDialog(JFrame owner, String title) {
        JDialog dlg = new JDialog(owner, title, true);
        dlg.setResizable(false);
        CloseButton.remove(dlg);
        return dlg;
    }

    /** Shows {@code body} in {@code dlg}, no wider than the board behind it: its rows overlap their cards to fit. */
    private static void show(JDialog dlg, JFrame owner, JPanel body) {
        body.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createRaisedBevelBorder(),
                BorderFactory.createEmptyBorder(UiScale.scale(10), UiScale.scale(10),
                        UiScale.scale(10), UiScale.scale(10))));
        Dimension size = body.getPreferredSize();
        int width = Math.max(size.width, UiScale.scale(640));
        if (owner != null && owner.getWidth() > 0) width = Math.min(width, owner.getWidth() - UiScale.scale(40));
        body.setPreferredSize(new Dimension(width, size.height));
        dlg.getContentPane().add(body);
        dlg.pack();
        dlg.setLocationRelativeTo(owner);
        dlg.setVisible(true);
    }

    private static void loadTileImage(JLabel lbl, String url) {
        new SwingWorker<ImageIcon, Void>() {
            @Override protected ImageIcon doInBackground() throws Exception {
                Image img = ImageCache.load(url);
                if (img == null) return null;
                return new ImageIcon(HiDpiCanvas.display(CardAnimation.dialogCard(img, TILE_W, TILE_H)));
            }
            @Override protected void done() {
                try {
                    ImageIcon icon = get();
                    if (icon != null) { lbl.setIcon(icon); lbl.setText(null); }
                } catch (InterruptedException | ExecutionException ignored) { }
            }
        }.execute();
    }
}
