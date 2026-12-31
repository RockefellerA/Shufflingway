package shufflingway.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import shufflingway.CardData;
import shufflingway.dialog.DivideIntoGroupsDialog.DivideBoard;
import shufflingway.dialog.DivideIntoGroupsDialog.Tile;
import shufflingway.dialog.DivideIntoGroupsDialog.Zone;

/** Kefka 15-071H's divide and select windows: their boards, laid out and dragged on without being shown on screen. */
class DivideIntoGroupsDialogTest {

    private static final int HOLDING = -1;

    private int hidden;

    private DivideBoard board(int cards) {
        DivideBoard board = new DivideBoard(cards(cards), 3, url -> { }, () -> hidden++);
        board.setSize(board.getPreferredSize());
        layOut(board);
        return board;
    }

    private static List<CardData> cards(int n) {
        List<CardData> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            CardData card = mock(CardData.class);
            when(card.name()).thenReturn("Forward " + i);
            out.add(card);
        }
        return out;
    }

    @Test
    void everyGroupIsAsTallAsACardFromTheStart() {
        DivideBoard board = board(9);
        int card = board.tiles.get(0).getHeight();
        assertTrue(card > 0);
        for (Zone z : board.groups) assertTrue(z.getHeight() > card, z.getHeight() + " for a card of " + card);
        assertTrue(board.holding.getHeight() > card);
    }

    @Test
    void theGroupsStayPutWhileTheirCardsFit() {
        DivideBoard board = board(4);
        List<Rectangle> before = bounds(board);
        for (int i = 0; i < 4; i++) drag(board, i, i % 3);
        assertEquals(before, bounds(board));
    }

    @Test
    void aCardIsDraggedIntoAGroupBetweenGroupsAndBack() {
        DivideBoard board = board(3);
        drag(board, 1, 2);
        assertEquals(List.of(HOLDING, 2, HOLDING), board.assignment());
        drag(board, 1, 0);
        assertEquals(List.of(HOLDING, 0, HOLDING), board.assignment());
        drag(board, 1, HOLDING);
        assertEquals(List.of(HOLDING, HOLDING, HOLDING), board.assignment());
    }

    @Test
    void submitWaitsForEveryCard() {
        DivideBoard board = board(2);
        assertFalse(board.submit.isEnabled());
        drag(board, 0, 1);
        assertFalse(board.submit.isEnabled());
        drag(board, 1, 1);
        assertTrue(board.submit.isEnabled(), "two groups may be left empty");
        drag(board, 0, HOLDING);
        assertFalse(board.submit.isEnabled());
    }

    @Test
    void aCardLetGoOutsideTheGroupsGoesBack() {
        DivideBoard board = board(3);
        drag(board, 0, 1);
        Tile tile = board.tiles.get(0);
        Rectangle at = tile.getBounds();
        send(tile, MouseEvent.MOUSE_PRESSED, new Point(10, 10));
        Point outside = SwingUtilities.convertPoint(board, new Point(-50, -50), tile);
        send(tile, MouseEvent.MOUSE_DRAGGED, outside);
        send(tile, MouseEvent.MOUSE_RELEASED, outside);
        layOut(board);
        assertEquals(List.of(1, HOLDING, HOLDING), board.assignment());
        assertEquals(at, tile.getBounds());
    }

    @Test
    void aClickMovesNothing() {
        DivideBoard board = board(3);
        Tile tile = board.tiles.get(0);
        send(tile, MouseEvent.MOUSE_PRESSED, new Point(10, 10));
        send(tile, MouseEvent.MOUSE_DRAGGED, new Point(11, 11));
        send(tile, MouseEvent.MOUSE_RELEASED, new Point(11, 11));
        assertEquals(Collections.nCopies(3, HOLDING), board.assignment());
        assertEquals(0, hidden);
    }

    /** The card is drawn under the pointer, over the group it is held above, which lights up. */
    @Test
    void theDraggedCardFollowsThePointerAndLightsItsGroup() {
        DivideBoard board = board(3);
        Zone group = board.groups.get(1);
        Color rest = group.getBackground();
        BufferedImage before = paint(board);
        Tile tile = board.tiles.get(0);
        Point over = SwingUtilities.convertPoint(group, new Point(group.getWidth() / 2, group.getHeight() / 2), board);
        send(tile, MouseEvent.MOUSE_PRESSED, new Point(tile.getWidth() / 2, tile.getHeight() / 2));
        send(tile, MouseEvent.MOUSE_DRAGGED, SwingUtilities.convertPoint(board, over, tile));
        assertEquals(1, hidden, "the hover zoom is out of the way");
        assertNotEquals(rest, group.getBackground());
        assertEquals(rest, board(3).groups.get(1).getBackground());
        BufferedImage during = paint(board);
        int artX = over.x - tile.getWidth() / 2 + 20, artY = over.y - tile.getHeight() / 2 + 20;
        assertEquals(Color.DARK_GRAY.getRGB(), during.getRGB(artX, artY), "the card's art");
        assertNotEquals(before.getRGB(artX, artY), during.getRGB(artX, artY));
        send(tile, MouseEvent.MOUSE_RELEASED, SwingUtilities.convertPoint(board, over, tile));
        assertEquals(rest, group.getBackground());
        assertEquals(1, board.assignment().get(0));
    }

    /** A lopsided split: the full group takes room from the others, so that no card covers another's name. */
    @Test
    void aFullGroupTakesRoomFromTheOthers() {
        DivideBoard board = board(9);
        for (int[] split : new int[][] { {0, 0, 0, 0, 0, 0, 1, 1, 2}, {2, 2, 2, 2, 2, 2, 2, 2, 2} }) {
            for (int i = 0; i < 9; i++) drag(board, i, split[i]);
            assertNoOverlap(board.groups);
            int right = 0;
            for (Zone z : board.groups) {
                assertTrue(z.getX() >= right, "the groups themselves stay apart");
                assertTrue(z.getWidth() > board.tiles.get(0).getWidth(), "room to drop a card");
                right = z.getX() + z.getWidth();
            }
            assertTrue(right <= board.getWidth());
        }

        JPanel select = DivideIntoGroupsDialog.selectBoard(cards(9), List.of(0, 0, 0, 0, 0, 0, 1, 1, 2), 3, url -> { }, () -> { }, g -> { });
        select.setSize(select.getPreferredSize());
        layOut(select);
        assertNoOverlap(all(select, Zone.class));
    }

    /** More cards than the window has room for: they overlap, but each shows, in order, in one row inside the group. */
    @Test
    void aGroupWithoutRoomOverlapsItsCardsInOneRow() {
        DivideBoard board = board(9);
        board.setSize(board.getWidth() / 2, board.getHeight());
        layOut(board);
        for (int i = 0; i < 9; i++) drag(board, i, 0);
        Zone group = board.groups.get(0);
        int x = 0, y = board.tiles.get(0).getY();
        for (Tile t : board.tiles) {
            assertEquals(group, t.getParent());
            assertTrue(t.getX() > x, "after the one before it");
            assertEquals(y, t.getY());
            assertTrue(t.getX() + t.getWidth() <= group.getWidth());
            assertEquals(t, group.getComponentAt(t.getX() + 2, y + 5), "its left edge is not covered");
            x = t.getX();
        }
    }

    /** What the last window left in the buffer, the board's gauges and cards, must not show through. */
    @Test
    void theWindowCoversWhateverWasDrawnBefore() {
        DivideBoard divide = board(3);
        drag(divide, 0, 1);
        assertCovers(divide);
        JPanel select = DivideIntoGroupsDialog.selectBoard(cards(3), List.of(0, 0, 2), 3, url -> { }, () -> { }, g -> { });
        select.setSize(select.getPreferredSize());
        layOut(select);
        assertCovers(select);
    }

    @Test
    void eachButtonKeepsItsOwnGroup() {
        List<Integer> kept = new ArrayList<>();
        JPanel select = DivideIntoGroupsDialog.selectBoard(cards(3), List.of(0, 0, 2), 3, url -> { }, () -> { }, kept::add);
        for (JButton b : all(select, JButton.class)) b.doClick(0);
        assertEquals(List.of(0, 1, 2), kept);
        assertEquals(List.of(2, 1, 1), all(select, Zone.class).stream().map(Container::getComponentCount).toList(),
                "the empty group says so in a card's place");
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    /** Drags card {@code card} by its corner to the middle of {@code group}, or of the holding row. */
    private static void drag(DivideBoard board, int card, int group) {
        Tile tile = board.tiles.get(card);
        Zone to = group == HOLDING ? board.holding : board.groups.get(group);
        send(tile, MouseEvent.MOUSE_PRESSED, new Point(5, 5));
        Point end = SwingUtilities.convertPoint(to, new Point(to.getWidth() / 2, to.getHeight() / 2), tile);
        for (int s = 1; s <= 4; s++) send(tile, MouseEvent.MOUSE_DRAGGED, new Point(5 + (end.x - 5) * s / 4, 5 + (end.y - 5) * s / 4));
        send(tile, MouseEvent.MOUSE_RELEASED, end);
        layOut(board);
    }

    private static void send(Component target, int id, Point p) {
        int mods = id == MouseEvent.MOUSE_RELEASED ? 0 : InputEvent.BUTTON1_DOWN_MASK;
        target.dispatchEvent(new MouseEvent(target, id, 0, mods, p.x, p.y, 1, false, MouseEvent.BUTTON1));
    }

    private static List<Rectangle> bounds(DivideBoard board) {
        List<Rectangle> out = new ArrayList<>();
        out.add(board.holding.getBounds());
        for (Zone z : board.groups) out.add(SwingUtilities.convertRectangle(z.getParent(), z.getBounds(), board));
        return out;
    }

    private static void assertNoOverlap(List<Zone> groups) {
        for (Zone z : groups) {
            Component[] cards = z.getComponents();
            for (int a = 0; a < cards.length; a++) {
                assertTrue(new Rectangle(z.getSize()).contains(cards[a].getBounds()));
                for (int b = 0; b < a; b++) assertFalse(cards[a].getBounds().intersects(cards[b].getBounds()));
            }
        }
    }

    private static BufferedImage paint(JPanel panel) {
        Dimension size = panel.getSize();
        BufferedImage img = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        panel.paint(g);
        g.dispose();
        return img;
    }

    /** Paints {@code panel} over two different backdrops, which must come out the same. */
    private static void assertCovers(JPanel panel) {
        BufferedImage[] over = new BufferedImage[2];
        for (int i = 0; i < 2; i++) {
            over[i] = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = over[i].createGraphics();
            g.setColor(i == 0 ? Color.MAGENTA : Color.GREEN);
            g.fillRect(0, 0, panel.getWidth(), panel.getHeight());
            panel.paint(g);
            g.dispose();
        }
        int through = 0;
        for (int y = 0; y < panel.getHeight(); y++)
            for (int x = 0; x < panel.getWidth(); x++)
                if (over[0].getRGB(x, y) != over[1].getRGB(x, y)) through++;
        assertEquals(0, through, "pixels showing what was there before");
    }

    private static <T extends Component> List<T> all(Container c, Class<T> type) {
        List<T> out = new ArrayList<>();
        for (Component child : c.getComponents()) {
            if (type.isInstance(child)) out.add(type.cast(child));
            if (child instanceof Container k) out.addAll(all(k, type));
        }
        return out;
    }

    private static void layOut(Container root) {
        root.doLayout();
        for (Component c : root.getComponents()) if (c instanceof Container k) layOut(k);
    }
}
