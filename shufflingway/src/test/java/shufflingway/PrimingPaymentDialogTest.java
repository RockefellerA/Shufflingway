package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.MenuElement;
import javax.swing.MenuSelectionManager;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import scraper.DeckDatabase.DeckCardDetail;
import shufflingway.graphics.CardAnimation;

/**
 * The Priming payment window driven for real with a dull Sherlotta (8-053H) on the field: it offers the copy
 * of her that breaks for CP, and confirming takes her. The window is modal and shown on screen, so this runs
 * only with {@code -Pdisplay}.
 */
@Tag("display")
class PrimingPaymentDialogTest {

    private static final String TITLE = "Prime: Primer";

    @AfterEach
    void tearDown() throws Exception {
        SwingUtilities.invokeAndWait(() -> { for (Window w : Window.getWindows()) w.dispose(); });
    }

    @Test
    void sherlottaIsOfferedToBreakForThePrimingCost() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        MainWindow mw = new MainWindow();
        CardData primer = card("Primer", "Fire", "Forward", "Priming \"Ifrit\" -- 《Fire》《1》"), ifrit = card("Ifrit", "Fire", "Forward", "");
        CardData sherlotta = card("Sherlotta", "Wind", "Backup",
                "If you pay a CP, you may put Sherlotta into the Break Zone to produce 1 CP of any Element.");
        CardData aide = card("Aide", "Ice", "Backup", "");
        for (CardData c : List.of(primer, ifrit, sherlotta, aide)) mw.gameState.getIdentity().put(c, true);
        SwingUtilities.invokeAndWait(() -> {
            mw.placeCardInForwardZone(primer);
            mw.p1BackupCards[0]  = sherlotta;
            mw.p1BackupStates[0] = CardState.DULL;
            mw.p1BackupCards[1]  = aide;
            mw.p1BackupStates[1] = CardState.ACTIVE;
            mw.gameState.getP1MainDeck().add(ifrit);
        });
        SwingUtilities.invokeLater(() -> mw.priming.showPrimingPaymentDialog(primer, 0));

        JDialog dlg = awaitDialog();
        List<JLabel> cards = onEdt(() -> all(dlg, JLabel.class).stream()
                .filter(l -> l.getPreferredSize().width == CardAnimation.CARD_W && l.getPreferredSize().height == CardAnimation.CARD_H).toList());
        assertEquals(2, cards.size(), "the Aide to dull, and Sherlotta, who is dull, only to break");
        JButton confirm = onEdt(() -> all(dlg, JButton.class).stream().filter(b -> b.getText().startsWith("Confirm")).findFirst().orElseThrow());

        press(cards.get(0));
        assertFalse(onEdt(confirm::isEnabled), "1 CP, and none of Fire");
        press(cards.get(1));
        pick("Fire");
        assertTrue(onEdt(confirm::isEnabled), "Ice for the generic CP and Fire out of Sherlotta");

        SwingUtilities.invokeAndWait(confirm::doClick);
        SwingUtilities.invokeAndWait(() -> {});
        assertSame(ifrit, mw.p1ForwardPrimedTop.get(0));
        assertNull(mw.p1BackupCards[0]);
        assertTrue(mw.gameState.getP1BreakZone().contains(sherlotta));
        assertEquals(CardState.DULL, mw.p1BackupStates[1]);
    }

    /** Takes {@code element} from the menu the break copy opened. */
    private static void pick(String element) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MenuElement[] open = MenuSelectionManager.defaultManager().getSelectedPath();
            assertTrue(open.length > 0, "the Element menu opened");
            JPopupMenu menu = (JPopupMenu) open[0];
            Arrays.stream(menu.getComponents()).filter(JMenuItem.class::isInstance).map(JMenuItem.class::cast)
                    .filter(i -> element.equals(i.getText())).findFirst().orElseThrow().doClick();
            menu.setVisible(false);
        });
    }

    private static CardData card(String name, String element, String type, String text) {
        return MainWindow.buildCardData(new DeckCardDetail(null, name, element, 3, type.equals("Forward") ? 5000 : 0, type,
                false, 0, false, text, false, null, null, null));
    }

    private static JDialog awaitDialog() throws Exception {
        JDialog found = null;
        for (int i = 0; i < 100 && found == null; i++) {
            Thread.sleep(50);
            found = onEdt(() -> {
                for (Window w : Window.getWindows())
                    if (w instanceof JDialog d && d.isShowing() && TITLE.equals(d.getTitle())) return d;
                return null;
            });
        }
        assertNotNull(found, "the payment window opened");
        return found;
    }

    private static void press(JLabel l) throws Exception {
        SwingUtilities.invokeAndWait(() -> l.dispatchEvent(new MouseEvent(l, MouseEvent.MOUSE_PRESSED,
                System.currentTimeMillis(), 0, 5, 5, 1, false, MouseEvent.BUTTON1)));
    }

    private static <T> T onEdt(Supplier<T> read) throws Exception {
        List<T> out = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> out.add(read.get()));
        return out.get(0);
    }

    private static <T extends Component> List<T> all(Container root, Class<T> type) {
        List<T> out = new ArrayList<>();
        for (Component c : root.getComponents()) {
            if (type.isInstance(c)) out.add(type.cast(c));
            if (c instanceof Container inner) out.addAll(all(inner, type));
        }
        return out;
    }
}
