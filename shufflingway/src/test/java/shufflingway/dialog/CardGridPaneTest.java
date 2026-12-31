package shufflingway.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;

import org.junit.jupiter.api.Test;

import shufflingway.graphics.CardAnimation;
import shufflingway.graphics.CardCaption;

/** How the shared card area of the choose dialogs sizes itself. Nothing here is shown on screen. */
class CardGridPaneTest {

    private static final int W = 100, H = 150, GAP = 8;

    @Test
    void aLongListIsCappedAtItsColumnsAndTwoRows() {
        JScrollPane pane = CardGridPane.of(cells(30));
        assertEquals(new Dimension(across(5), across(2, H)), viewport(pane));
        assertEquals(across(6, H), pane.getViewport().getView().getPreferredSize().height, "all six rows are there to scroll to");
        assertEquals(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER, pane.getHorizontalScrollBarPolicy());
        assertEquals(viewport(pane), viewport(CardGridPane.of(cells(300))), "however long the list");
    }

    @Test
    void theScrollbarIsAddedToTheCardsRatherThanTakenFromThem() {
        JScrollPane pane = CardGridPane.of(cells(30));
        layOut(pane, pane.getPreferredSize());
        assertTrue(pane.getVerticalScrollBar().isVisible());
        assertTrue(pane.getViewport().getWidth() >= across(5));
    }

    @Test
    void aShortListIsOnlyAsBigAsItsCards() {
        assertEquals(new Dimension(across(1), across(1, H)), viewport(CardGridPane.of(cells(1))));
        assertEquals(new Dimension(across(5), across(1, H)), viewport(CardGridPane.of(cells(5))));
        assertEquals(new Dimension(across(5), across(2, H)), viewport(CardGridPane.of(cells(6))));
    }

    @Test
    void aDeckSearchRunsEightAcross() {
        assertEquals(across(8), viewport(CardGridPane.of(cells(34), CardGridPane.SEARCH_COLUMNS)).width);
    }

    @Test
    void aWiderDialogCentresTheCardsInsteadOfStretchingThem() {
        List<Component> one = cells(1);
        JScrollPane pane = CardGridPane.of(one);
        layOut(pane, new Dimension(600, 400));
        assertEquals(new Dimension(W, H), one.get(0).getSize());
        int left = one.get(0).getParent().getX();
        assertTrue(Math.abs(left - (600 - W) / 2) <= 4, "centred, not at " + left);
    }

    /** A name on two lines makes room for itself without pushing its card out of line with the next one. */
    @Test
    void aNameOnTwoLinesLeavesTheCardsInLine() {
        List<Component> cells = new ArrayList<>();
        List<JPanel> arts = new ArrayList<>();
        for (String name : List.of("Rydia", "Springserpent General Mihli Aliapoh")) {
            JPanel art = new JPanel(), cell = new JPanel(new BorderLayout(0, 4));
            art.setPreferredSize(new Dimension(CardAnimation.CARD_W, H));
            cell.add(art, BorderLayout.CENTER);
            cell.add(CardGridPane.caption(name), BorderLayout.SOUTH);
            arts.add(art);
            cells.add(cell);
        }
        JScrollPane pane = CardGridPane.of(cells);
        layOut(pane, pane.getPreferredSize());
        for (JPanel art : arts) {
            assertEquals(new Dimension(CardAnimation.CARD_W, H), art.getSize());
            assertEquals(0, art.getY());
        }
        int cell = cells.get(0).getHeight();
        assertTrue(cell > H + 4 + CardCaption.STRIP, "the second line has room");
        assertEquals(cell, cells.get(1).getHeight());
        assertEquals(across(1, cell), viewport(pane).height, "and nothing has to be scrolled to");
    }

    @Test
    void twoPlayersPoolsGoOnTabsNamedAndCounted() {
        JTabbedPane tabs = CardGridPane.byPlayer(new CardGridPane.Pool("Mine", cells(9)),
                new CardGridPane.Pool("Theirs", cells(14)));
        assertEquals("Mine — 9", tabs.getTitleAt(0));
        assertEquals("Theirs — 14", tabs.getTitleAt(1));
        assertEquals(0, tabs.getSelectedIndex());
    }

    @Test
    void tabsOpenOnThePlayerWhoHasCards() {
        JTabbedPane tabs = CardGridPane.byPlayer(new CardGridPane.Pool("Mine", cells(0)),
                new CardGridPane.Pool("Theirs", cells(3)));
        assertEquals(2, tabs.getTabCount());
        assertEquals(1, tabs.getSelectedIndex());
    }

    @Test
    void onePlayersPoolsAreStackedARowEach() {
        List<JScrollPane> panes = panesIn(CardGridPane.stacked(8, List.of(
                new CardGridPane.Pool("Forward", cells(14)), new CardGridPane.Pool("Backup", cells(9)))));
        assertEquals(2, panes.size());
        for (JScrollPane p : panes) assertEquals(new Dimension(across(8), across(1, H)), viewport(p));
    }

    @Test
    void aStackedPoolLeftAloneGetsBothRows() {
        List<JScrollPane> panes = panesIn(CardGridPane.stacked(8, List.of(
                new CardGridPane.Pool("Forward", cells(14)), new CardGridPane.Pool("Backup", cells(0)))));
        assertEquals(1, panes.size());
        assertEquals(across(2, H), viewport(panes.get(0)).height);
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    private static List<Component> cells(int n) {
        List<Component> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            JPanel p = new JPanel();
            p.setPreferredSize(new Dimension(W, H));
            out.add(p);
        }
        return out;
    }

    private static int across(int n) { return across(n, W); }

    /** {@code n} cells of {@code size} with a gap between them and at each end. */
    private static int across(int n, int size) { return n * size + (n + 1) * GAP; }

    private static Dimension viewport(JScrollPane pane) { return pane.getViewport().getPreferredSize(); }

    private static List<JScrollPane> panesIn(JComponent root) {
        List<JScrollPane> out = new ArrayList<>();
        for (Component c : root.getComponents()) if (c instanceof JScrollPane p) out.add(p);
        return out;
    }

    private static void layOut(Container root, Dimension size) {
        root.setSize(size);
        layOut(root);
    }

    private static void layOut(Container root) {
        root.doLayout();
        for (Component c : root.getComponents()) if (c instanceof Container k) layOut(k);
    }
}
