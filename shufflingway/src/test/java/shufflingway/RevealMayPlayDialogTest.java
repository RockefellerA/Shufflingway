package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import scraper.DeckDatabase.DeckCardDetail;
import shufflingway.graphics.CardAnimation;
import shufflingway.graphics.CardCaption;

/**
 * Ultimecia 9-102H's enters-the-field effect driven through its windows against the CPU: "each
 * player reveals the top card of his/her deck. Each player who revealed a Character may play it
 * onto the field." The windows are modal and shown on screen, so this runs only with
 * {@code -Pdisplay}.
 */
@Tag("display")
class RevealMayPlayDialogTest {

    private static final String TEXT = "Each player reveals the top card of his/her deck. "
            + "Each player who revealed a Character may play it onto the field.";

    private MainWindow mw;

    @BeforeEach
    void setUp() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        SwingUtilities.invokeAndWait(() -> mw = new MainWindow());
    }

    @AfterEach
    void tearDown() throws Exception {
        SwingUtilities.invokeAndWait(() -> { for (Window w : Window.getWindows()) w.dispose(); });
    }

    @Test
    void bothPlayersPlayTheCharacterTheyRevealed() throws Exception {
        CardData mine = card("Mine", "Fire", "Forward"), theirs = card("Theirs", "Ice", "Backup");
        decks(List.of(mine), List.of(theirs));
        List<Boolean> done = run(true);

        JDialog reveal = await("Reveal");
        assertTrue(texts(reveal).contains("Mine"), () -> "" + texts(reveal));
        assertTrue(texts(reveal).contains("Opponent revealed: Theirs"), () -> "" + texts(reveal));
        assertTrue(mw.gameState.isKnownInDeck(theirs), "both cards are turned up before anyone decides");
        click(reveal, "Play onto field");
        JDialog spectator = await("Opponent Reveal");
        assertTrue(texts(spectator).contains("Theirs to field"), () -> "" + texts(spectator));
        click(spectator, "OK");
        finish(done);

        assertEquals(List.of(mine), mw.p1ForwardCards);
        assertEquals(theirs, mw.p2BackupCards[0]);
        assertTrue(mw.gameState.getP1MainDeck().isEmpty() && mw.gameState.getP2MainDeck().isEmpty());
    }

    @Test
    void aDeclinedCardStaysOnTopOfTheDeckWhereBothPlayersKnowIt() throws Exception {
        CardData mine = card("Mine", "Fire", "Forward"), next = card("Next", "Fire", "Forward");
        decks(List.of(mine, next), List.of());
        List<Boolean> done = run(true);
        JDialog reveal = await("Reveal");
        assertFalse(texts(reveal).stream().anyMatch(t -> t.startsWith("Opponent revealed")), "their deck is empty");
        click(reveal, "Decline");
        finish(done);

        assertTrue(mw.p1ForwardCards.isEmpty());
        assertEquals(List.of(mine, next), List.copyOf(mw.gameState.getP1MainDeck()));
        assertTrue(mw.gameState.isKnownInDeck(mine));
    }

    /** The CPU's Ultimecia asks the CPU first; a Summon is nobody's Character. */
    @Test
    void aSummonIsShownAndStaysInTheDeck() throws Exception {
        CardData mine = card("Mine", "Fire", "Summon"), theirs = card("Theirs", "Ice", "Summon");
        decks(List.of(mine), List.of(theirs));
        List<Boolean> done = run(false);
        JDialog spectator = await("Opponent Reveal");
        assertTrue(texts(spectator).contains("Theirs to deck"), () -> "" + texts(spectator));
        click(spectator, "OK");
        JDialog reveal = await("Reveal");
        assertEquals(List.of("OK"), buttons(reveal));
        click(reveal, "OK");
        finish(done);

        assertEquals(List.of(mine), List.copyOf(mw.gameState.getP1MainDeck()));
        assertEquals(List.of(theirs), List.copyOf(mw.gameState.getP2MainDeck()));
    }

    @Test
    void aBackupWithNoFreeSlotStaysInTheDeck() throws Exception {
        CardData mine = card("Mine", "Fire", "Backup"), theirs = card("Theirs", "Ice", "Backup");
        decks(List.of(mine), List.of(theirs));
        SwingUtilities.invokeAndWait(() -> {
            for (int i = 0; i < 5; i++) {
                mw.placeCardInFirstBackupSlot(card("P1 Backup " + i, "Fire", "Backup"));
                mw.placeP2CardInFirstBackupSlot(card("P2 Backup " + i, "Ice", "Backup"));
            }
        });
        neitherMayEnter(mine, theirs);
    }

    @Test
    void aSecondCopyOfANameStaysInTheDeck() throws Exception {
        CardData mine = card("Twin", "Fire", "Forward"), theirs = card("Twin", "Ice", "Forward");
        decks(List.of(mine), List.of(theirs));
        SwingUtilities.invokeAndWait(() -> {
            mw.placeCardInForwardZone(card("Twin", "Fire", "Forward"));
            mw.placeP2CardInForwardZone(card("Twin", "Ice", "Forward"));
        });
        neitherMayEnter(mine, theirs);
        assertEquals(1, mw.p1ForwardCards.size());
        assertEquals(1, mw.p2ForwardCards.size());
    }

    @Test
    void aDarkCharacterBesideALightOneStaysInTheDeck() throws Exception {
        CardData mine = card("Mine", "Dark", "Forward"), theirs = card("Theirs", "Dark", "Forward");
        decks(List.of(mine), List.of(theirs));
        SwingUtilities.invokeAndWait(() -> {
            mw.placeCardInForwardZone(card("Light One", "Light", "Forward"));
            mw.placeP2CardInForwardZone(card("Light Two", "Light", "Forward"));
        });
        neitherMayEnter(mine, theirs);
    }

    /** A name wider than the card art goes onto a second line rather than being cut short. */
    @Test
    void aLongNameIsShownInFull() throws Exception {
        String longest = "Springserpent General Mihli Aliapoh";
        decks(List.of(card(longest, "Fire", "Forward")), List.of(card(longest, "Ice", "Forward")));
        List<Boolean> done = run(true);
        JDialog reveal = await("Reveal");
        assertShownInFull(reveal, longest);
        click(reveal, "Decline");
        JDialog spectator = await("Opponent Reveal");
        assertShownInFull(spectator, longest + " to field");
        click(spectator, "OK");
        finish(done);
    }

    private static void assertShownInFull(JDialog d, String caption) throws Exception {
        CardCaption label = onEdt(() -> all(d, CardCaption.class).stream()
                .filter(l -> caption.equals(l.getText())).findFirst().orElseThrow());
        assertTrue(onEdt(label::extraHeight) > 0, "the name takes a second line");
        assertEquals(onEdt(label::getPreferredSize).height, label.getHeight(), "and has the room for it");
        assertTrue(label.getWidth() >= CardAnimation.CARD_W);
    }

    private void neitherMayEnter(CardData mine, CardData theirs) throws Exception {
        List<Boolean> done = run(true);
        JDialog reveal = await("Reveal");
        assertEquals(List.of("OK"), buttons(reveal));
        assertTrue(texts(reveal).contains("It cannot enter your field"), () -> "" + texts(reveal));
        click(reveal, "OK");
        click(await("Opponent Reveal"), "OK");
        finish(done);
        assertEquals(List.of(mine), List.copyOf(mw.gameState.getP1MainDeck()));
        assertEquals(List.of(theirs), List.copyOf(mw.gameState.getP2MainDeck()));
    }

    private void decks(List<CardData> p1, List<CardData> p2) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            mw.gameState.getP1MainDeck().clear();
            mw.gameState.getP2MainDeck().clear();
            for (CardData c : p1) { mw.gameState.getIdentity().put(c, true);  mw.gameState.getP1MainDeck().addLast(c); }
            for (CardData c : p2) { mw.gameState.getIdentity().put(c, false); mw.gameState.getP2MainDeck().addLast(c); }
        });
    }

    /** Resolves the effect for that player; the list fills once it is over. */
    private List<Boolean> run(boolean isP1) {
        CardData ultimecia = card("Ultimecia", "Water", "Backup");
        Consumer<GameContext> effect = ActionResolver.parse(TEXT, ultimecia);
        assertNotNull(effect);
        List<Boolean> done = new ArrayList<>();
        SwingUtilities.invokeLater(() -> { effect.accept(mw.buildGameContext(isP1)); done.add(true); });
        return done;
    }

    private static void finish(List<Boolean> done) throws Exception {
        for (int i = 0; i < 100 && !onEdt(() -> !done.isEmpty()); i++) Thread.sleep(20);
        assertEquals(List.of(true), onEdt(() -> List.copyOf(done)), "the effect finished");
    }

    private static CardData card(String name, String element, String type) {
        return MainWindow.buildCardData(new DeckCardDetail(null, name, element, 2, type.equals("Forward") ? 5000 : 0, type,
                false, 0, false, "", false, null, null, null));
    }

    private static JDialog await(String title) throws Exception {
        JDialog found = null;
        for (int i = 0; i < 100 && found == null; i++) {
            Thread.sleep(20);
            found = onEdt(() -> {
                for (Window w : Window.getWindows())
                    if (w instanceof JDialog d && d.isShowing() && title.equals(d.getTitle())) return d;
                return null;
            });
        }
        assertNotNull(found, "the \"" + title + "\" window opened");
        return found;
    }

    private static List<String> texts(JDialog d) {
        return all(d, JLabel.class).stream().map(JLabel::getText).filter(t -> t != null).toList();
    }

    private static List<String> buttons(JDialog d) {
        return all(d, JButton.class).stream().map(JButton::getText).toList();
    }

    private static void click(JDialog d, String button) throws Exception {
        JButton b = onEdt(() -> all(d, JButton.class).stream().filter(x -> button.equals(x.getText())).findFirst().orElseThrow());
        SwingUtilities.invokeLater(b::doClick);
        for (int i = 0; i < 100 && onEdt(d::isShowing); i++) Thread.sleep(20);
    }

    private static <T> T onEdt(Supplier<T> read) throws Exception {
        List<T> out = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> out.add(read.get()));
        return out.get(0);
    }

    private static <T extends Component> List<T> all(Container c, Class<T> type) {
        List<T> out = new ArrayList<>();
        for (Component child : c.getComponents()) {
            if (type.isInstance(child)) out.add(type.cast(child));
            if (child instanceof Container k) out.addAll(all(k, type));
        }
        return out;
    }
}
