package shufflingway.dialog;

import static shufflingway.graphics.CardAnimation.CARD_W;

import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.util.List;

import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.SwingConstants;

import shufflingway.FontLoader;
import shufflingway.UiScale;

/**
 * The card area of a dialog that shows or picks from a zone or a deck: a grid up to
 * {@link #COLUMNS} cards across with as many rows as the cards need, sized to show
 * {@link #VISIBLE_ROWS} rows and scrolling vertically past that. Never horizontally: a long list
 * grows downward instead of into a strip wider than the screen, and a short one is only as wide
 * as its cards.
 *
 * <p>A dialog offering two pools separates them by whose they are: pools of different players go
 * on tabs ({@link #byPlayer}), pools of one player are stacked under headings ({@link #stacked}).
 */
public final class CardGridPane {

    /** Cards across in most dialogs. */
    static final int COLUMNS        = 5;
    /** Cards across in a deck search, whose lists run the longest. */
    static final int SEARCH_COLUMNS = 8;
    static final int VISIBLE_ROWS   = 2;
    private static final int GAP  = 8;

    private CardGridPane() {}

    /** Cards that belong together, under the name a tab or a heading gives them. */
    record Pool(String name, List<? extends Component> cells) {}

    /** Lays {@code cells} out {@link #COLUMNS} across. */
    public static JScrollPane of(List<? extends Component> cells) {
        return of(cells, COLUMNS);
    }

    /** Lays {@code cells} out {@code columns} across, showing {@link #VISIBLE_ROWS} rows. */
    static JScrollPane of(List<? extends Component> cells, int columns) {
        return of(cells, columns, VISIBLE_ROWS);
    }

    /**
     * Lays {@code cells} out in the grid. Every cell takes the size of the largest. The grid keeps
     * its own width, centred, when a prompt or a row of buttons makes the dialog wider than it.
     */
    static JScrollPane of(List<? extends Component> cells, int columns, int visibleRows) {
        int cols = Math.max(1, Math.min(columns, cells.size()));
        int rows = (cells.size() + cols - 1) / cols;

        JPanel grid = new JPanel(new GridLayout(0, cols, GAP, GAP));
        Dimension cell = new Dimension(0, 0);
        for (Component c : cells) {
            grid.add(c);
            Dimension size = c.getPreferredSize();
            cell.setSize(Math.max(cell.width, size.width), Math.max(cell.height, size.height));
        }
        JPanel centred = new JPanel(new FlowLayout(FlowLayout.CENTER, GAP, GAP));
        centred.add(grid);

        int shown = Math.max(1, Math.min(rows, visibleRows));
        int w = cols  * cell.width  + (cols  - 1) * GAP + 2 * GAP;
        int h = shown * cell.height + (shown - 1) * GAP + 2 * GAP;

        JScrollPane scroll = new JScrollPane(centred,
                JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        // The viewport is sized, not the pane: the pane then adds room for the scrollbar itself
        // when the grid is taller than the viewport, rather than taking it out of the cards.
        scroll.getViewport().setPreferredSize(new Dimension(w, h));
        // A wheel notch moves a fraction of a row; the default single pixel barely moves at all.
        scroll.getVerticalScrollBar().setUnitIncrement(Math.max(16, cell.height / 6));
        return scroll;
    }

    /**
     * Two players' pools, a tab each with its count on it, open on the first that has any cards.
     */
    static JTabbedPane byPlayer(Pool own, Pool opponent) {
        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(FontLoader.loadPixelFont(10));
        for (Pool p : List.of(own, opponent)) tabs.addTab(p.name() + " — " + p.cells().size(), of(p.cells()));
        if (own.cells().isEmpty() && !opponent.cells().isEmpty()) tabs.setSelectedIndex(1);
        return tabs;
    }

    /**
     * One player's pools, stacked under their names with every one in view: each shows a single row
     * and scrolls by itself. An empty pool is left out, and one left alone gets the usual rows.
     */
    static JComponent stacked(int columns, List<Pool> pools) {
        List<Pool> filled = pools.stream().filter(p -> !p.cells().isEmpty()).toList();
        JPanel stack = new JPanel();
        stack.setLayout(new BoxLayout(stack, BoxLayout.Y_AXIS));
        for (Pool p : filled) {
            JLabel heading = new JLabel(p.name(), SwingConstants.CENTER);
            heading.setFont(FontLoader.loadPixelFont(11));
            heading.setAlignmentX(Component.CENTER_ALIGNMENT);
            stack.add(heading);
            stack.add(of(p.cells(), columns, filled.size() > 1 ? 1 : VISIBLE_ROWS));
        }
        return stack;
    }

    /** Height of the caption strip under a card. */
    private static final int CAPTION_H = 18;

    /** Caption font size on macOS, where 9 reads too small; see {@link UiScale#macSize}. */
    private static final float MAC_CAPTION_SIZE = 12f;

    /** The smallest a Mac caption shrinks to for a long name: the size every other platform uses. */
    private static final float CAPTION_SIZE = 9f;

    /**
     * Room left beside a fitted caption. It is measured before the label is on screen, where the
     * metrics can come out a pixel or two narrower than the ones it is drawn with.
     */
    private static final int CAPTION_SLACK = 4;

    /**
     * The one-line caption under a card in a zone viewer: its name, and whatever the zone adds.
     * On macOS it starts at {@link #MAC_CAPTION_SIZE} and shrinks a half point at a time, no
     * smaller than {@link #CAPTION_SIZE}, until it fits the card's width.
     */
    static JLabel caption(String text) {
        JLabel label = new JLabel(text, SwingConstants.CENTER);
        float size = UiScale.macSize(CAPTION_SIZE, MAC_CAPTION_SIZE);
        Font font = FontLoader.loadPixelFont(size);
        while (size > CAPTION_SIZE
                && label.getFontMetrics(font).stringWidth(text) > CARD_W - CAPTION_SLACK) {
            size -= 0.5f;
            font = FontLoader.loadPixelFont(size);
        }
        label.setFont(font);
        label.setPreferredSize(new Dimension(CARD_W, CAPTION_H));
        return label;
    }
}
