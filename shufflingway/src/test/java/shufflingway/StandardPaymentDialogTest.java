package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import scraper.DeckDatabase.DeckCardDetail;
import shufflingway.dialog.StandardPaymentDialog;
import shufflingway.graphics.CardAnimation;

/**
 * The cast payment window driven for real: which cards it offers, what it says is owed, and when it
 * lets the player confirm. The window is modal and shown on screen, so this runs only with
 * {@code -Pdisplay}.
 */
@Tag("display")
class StandardPaymentDialogTest {

    @AfterEach
    void tearDown() throws Exception {
        SwingUtilities.invokeAndWait(() -> { for (Window w : Window.getWindows()) w.dispose(); });
    }

    /** Wol 9-121L, whose line names four Elements and asks for two of them. */
    @Test
    void wolTakesOnlyHisFourElementsAndWantsTwoOfThem() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        CardData wol = card("Wol", "Light", "Forward", 4, "You can only pay with Fire CP, Wind CP, Earth CP or Water CP and you must use "
                + "CP of 2 or more different Elements to play Wol onto the field.");
        List<CardData> hand = List.of(wol, card("Wind", "Wind", "Forward", 1, ""), card("Lightning", "Lightning", "Forward", 1, ""));
        CardData[] backups = new CardData[5];
        CardState[] states = new CardState[5];
        String[] elements = {"Fire", "Fire", "Ice", "Fire", "Fire"};
        for (int i = 0; i < 5; i++) {
            backups[i] = card("Backup " + i, elements[i], "Backup", 1, "");
            states[i] = CardState.ACTIVE;
        }
        List<List<Integer>> paid = new ArrayList<>();
        SwingUtilities.invokeLater(() -> new StandardPaymentDialog(null, wol, 0, 4, hand, backups, states, new String[5], u -> {}, () -> {},
                (discards, dulled, elems, breaks) -> { paid.add(discards); paid.add(dulled); },
                false, null, Set.of(), b -> List.of(b.elements()), Map.of()).show());

        JDialog dlg = awaitDialog("Play Wol");
        List<JLabel> cards = onEdt(() -> all(dlg, JLabel.class).stream()
                .filter(l -> l.getPreferredSize().width == CardAnimation.CARD_W && l.getPreferredSize().height == CardAnimation.CARD_H).toList());
        assertEquals(6, cards.size(), "the 4 Fire Backups, not the Ice one, and both hand cards");
        JButton confirm = onEdt(() -> all(dlg, JButton.class).stream().filter(b -> "Confirm".equals(b.getText())).findFirst().orElseThrow());

        for (int i = 0; i < 4; i++) press(cards.get(i));
        assertEquals(false, onEdt(confirm::isEnabled), "4 CP, all of Fire");
        press(cards.get(5));
        assertEquals(false, onEdt(confirm::isEnabled), "the Lightning card is not one he takes");
        press(cards.get(4));
        assertEquals(true, onEdt(confirm::isEnabled), "Fire and Wind");
        press(cards.get(0));
        press(cards.get(1));
        assertEquals(true, onEdt(confirm::isEnabled), "2 of Fire and 2 of Wind");

        SwingUtilities.invokeAndWait(confirm::doClick);
        SwingUtilities.invokeAndWait(() -> {});
        assertEquals(List.of(List.of(1), List.of(3, 4)), paid);
    }

    /** Bard 27-024C, an Ice card of 1 CP whose extra cost is 《Earth》《3》. */
    @Test
    void anExtraCostsElementIsNamedBesideTheCardsOwn() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        CardData bard = card("Bard", "Ice", "Backup", 1, "");
        List<CardData> hand = List.of(bard, card("Ice", "Ice", "Forward", 1, ""), card("Fire", "Fire", "Forward", 1, ""),
                card("Earth", "Earth", "Forward", 1, ""));
        assertEquals(List.of("Cost 1 Ice CP", "Hand cards (Ice, non-Light/Dark)"), told(bard, 1, hand, null));
        assertEquals(List.of("Cost 5 Ice/Earth CP", "Hand cards (Ice/Earth, non-Light/Dark)"),
                told(bard, 5, hand, new String[] { "Earth" }));
    }

    /** What the window says {@code card} costs and which hand cards pay for it, when asked for {@code cost} CP. */
    private static List<String> told(CardData card, int cost, List<CardData> hand, String[] extraElements) throws Exception {
        SwingUtilities.invokeLater(() -> new StandardPaymentDialog(null, card, 0, cost, hand, new CardData[5], new CardState[5],
                new String[5], u -> {}, () -> {}, (discards, dulled, elems, breaks) -> {}, false, extraElements, Set.of(),
                b -> List.of(b.elements()), Map.of()).show());
        JDialog dlg = awaitDialog("Play " + card.name());
        List<String> told = onEdt(() -> all(dlg, JLabel.class).stream().map(JLabel::getText).filter(t -> t != null)
                .map(Pattern.compile("Cost \\d.* CP|Hand cards \\(.*?\\)")::matcher).filter(Matcher::find).map(Matcher::group).toList());
        SwingUtilities.invokeAndWait(dlg::dispose);
        return told;
    }

    private static CardData card(String name, String element, String type, int cost, String text) {
        return MainWindow.buildCardData(new DeckCardDetail(null, name, element, cost, type.equals("Forward") ? 5000 : 0, type,
                false, 0, false, text, false, null, null, null));
    }

    private static JDialog awaitDialog(String title) throws Exception {
        JDialog found = null;
        for (int i = 0; i < 100 && found == null; i++) {
            Thread.sleep(50);
            found = onEdt(() -> {
                for (Window w : Window.getWindows())
                    if (w instanceof JDialog d && d.isShowing() && title.equals(d.getTitle())) return d;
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
