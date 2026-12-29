package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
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

/**
 * The CP payment window of a Limit Break cast, opened as the Limit Break window opens it. It is modal
 * and shown on screen, so this runs only with {@code -Pdisplay}.
 */
@Tag("display")
class LbPaymentDialogTest {

	private static final String KAIN_25_114R = "Limit Break -- 1[[br]]First Strike[[br]]If you control 3 or more "
			+ "Job Dragoon and/or Card Name Dragoon, the cost required to cast Kain is reduced by 5.[[br]]When Kain "
			+ "enters the field, choose 1 Forward in your Break Zone. Add it to your hand.";

	private static final String AERITH_30_037H = "When Aerith enters the field, during this turn, the cost required to "
			+ "cast your next Category VII Character can be paid with CP of any Element.[[br]]When Aerith is put from the "
			+ "field into the Break Zone, draw 1 card.";

	private static final String ROSA_20_125R = "The cost required to cast your Category IV Forwards can be paid with CP of "
			+ "any Element.[[br]]When a Card Name Cecil enters your field, draw 1 card. This effect will trigger only once "
			+ "per turn.";

	private MainWindow mw;

	@AfterEach
	void tearDown() throws Exception {
		SwingUtilities.invokeAndWait(() -> { for (Window w : Window.getWindows()) w.dispose(); });
	}

	@Test
	void kainAsksForHisReducedCostWithThreeDragoons() throws Exception {
		JDialog dlg = openForKain(3);

		assertEquals("Cost 4 Lightning CP", costAsked(dlg));
		JButton confirm = onEdt(() -> named(dlg, JButton.class, StandardPaymentDialog.CONFIRM));
		press(dlg, 0);
		assertFalse(onEdt(confirm::isEnabled), "2 CP of 4");
		press(dlg, 1);
		assertTrue(onEdt(confirm::isEnabled), "4 CP pays for him");
	}

	@Test
	void kainAsksForHisPrintedCostWithTwoDragoons() throws Exception {
		JDialog dlg = openForKain(2);

		assertEquals("Cost 9 Lightning CP", costAsked(dlg));
		JButton confirm = onEdt(() -> named(dlg, JButton.class, StandardPaymentDialog.CONFIRM));
		press(dlg, 0);
		press(dlg, 1);
		assertFalse(onEdt(confirm::isEnabled), "4 CP of 9");
	}

	@Test
	void aerithLetsGilgameshBePaidForWithCpOfOtherElements() throws Exception {
		CardData gilgamesh = card("Gilgamesh", "Wind/Earth", 4, true, "Limit Break -- 1[[br]]First Strike Brave", "Warrior", "VII");
		for (boolean withAerith : new boolean[] {false, true}) {
			JDialog dlg = open(gilgamesh, "Fire", () -> {
				if (withAerith) TestCards.placeP1Forward(mw, card("Aerith", "Wind", 1, false, AERITH_30_037H, "Ancient", "VII"));
			});
			JButton confirm = onEdt(() -> named(dlg, JButton.class, StandardPaymentDialog.CONFIRM));

			press(dlg, 0);
			assertFalse(onEdt(confirm::isEnabled), "2 CP of 4");
			press(dlg, 1);
			assertEquals(withAerith, onEdt(confirm::isEnabled), "4 Fire CP for a Wind/Earth card, Aerith there " + withAerith);
			if (withAerith) {
				SwingUtilities.invokeAndWait(confirm::doClick);
				assertTrue(onEdt(() -> mw.p1ForwardCards.contains(gilgamesh)));
				assertEquals(List.of(), onEdt(() -> List.copyOf(mw.gameState.getP1Hand())));
				assertEquals(0, onEdt(() -> mw.gameState.getP1CpByElement().values().stream().mapToInt(Integer::intValue).sum()),
						"nothing of the payment is left over");
				assertFalse(onEdt(() -> mw.isAnyElementCast(gilgamesh, true)), "only the next cast");
			}
			SwingUtilities.invokeAndWait(dlg::dispose);
		}
	}

	@Test
	void rosaLetsKainBePaidForWithCpOfOtherElements() throws Exception {
		JDialog dlg = open(kain(), "Fire", () -> {
			placeDragoons(3);
			TestCards.placeP1Forward(mw, card("Rosa", "Water", 3, false, ROSA_20_125R, "White Mage", "IV"));
		});
		JButton confirm = onEdt(() -> named(dlg, JButton.class, StandardPaymentDialog.CONFIRM));

		press(dlg, 0);
		press(dlg, 1);
		assertTrue(onEdt(confirm::isEnabled), "4 Fire CP, his reduced cost");
	}

	/** The payment window for 25-114R Kain with {@code dragoons} Job Dragoon on P1's field and two Lightning cards in hand. */
	private JDialog openForKain(int dragoons) throws Exception {
		return open(kain(), "Lightning", () -> placeDragoons(dragoons));
	}

	private void placeDragoons(int count) {
		for (int i = 0; i < count; i++)
			TestCards.placeP1Forward(mw, TestCards.makeForwardWithJob("Dragoon " + i, "Lightning", 3, 7000, "Dragoon"));
	}

	/** The payment window for {@code card} on a board {@code setUp} readies, with two cards of {@code handElement} in hand. */
	private JDialog open(CardData card, String handElement, Runnable setUp) throws Exception {
		Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
		SwingUtilities.invokeAndWait(() -> {
			mw = new MainWindow();
			setUp.run();
			mw.gameState.getIdentity().put(card, true);
			for (int i = 0; i < 2; i++) {
				CardData payment = TestCards.makeForwardWithJob("Payment " + i, handElement, 2, 5000, null);
				mw.gameState.getIdentity().put(payment, true);
				mw.gameState.getP1Hand().add(payment);
			}
		});
		SwingUtilities.invokeLater(() -> mw.showLbCpPaymentDialog(card, 0, Set.of(1)));
		return awaitDialog("Pay CP for LB: " + card.name());
	}

	private static CardData kain() {
		return card("Kain", "Lightning", 9, true, KAIN_25_114R, "Dragoon", "IV");
	}

	/** A Forward as a dealt deck builds it, of the Limit Break deck when {@code lb}. */
	private static CardData card(String name, String element, int cost, boolean lb, String text, String job, String category) {
		return MainWindow.buildCardData(new DeckCardDetail(null, name, element, cost, 8000, "Forward",
				lb, lb ? 1 : 0, false, text, false, job, category, null));
	}

	private static String costAsked(JDialog dlg) throws Exception {
		return onEdt(() -> all(dlg, JLabel.class).stream().map(JLabel::getText).filter(t -> t != null)
				.map(Pattern.compile("Cost \\d.* CP")::matcher).filter(Matcher::find).map(Matcher::group)
				.findFirst().orElse("no cost shown"));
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

	/** Picks the hand card at {@code handIdx} as a discard, or takes it back. */
	private static void press(JDialog dlg, int handIdx) throws Exception {
		JLabel l = onEdt(() -> named(dlg, JLabel.class, StandardPaymentDialog.discardPart(handIdx)));
		SwingUtilities.invokeAndWait(() -> l.dispatchEvent(new MouseEvent(l, MouseEvent.MOUSE_PRESSED,
				System.currentTimeMillis(), 0, 5, 5, 1, false, MouseEvent.BUTTON1)));
	}

	private static <T extends Component> T named(JDialog dlg, Class<T> type, String name) {
		return all(dlg, type).stream().filter(c -> name.equals(c.getName())).findFirst().orElseThrow();
	}

	private static <T extends Component> List<T> all(Container root, Class<T> type) {
		List<T> out = new ArrayList<>();
		for (Component c : root.getComponents()) {
			if (type.isInstance(c)) out.add(type.cast(c));
			if (c instanceof Container inner) out.addAll(all(inner, type));
		}
		return out;
	}

	private static <T> T onEdt(Supplier<T> read) throws Exception {
		List<T> out = new ArrayList<>();
		SwingUtilities.invokeAndWait(() -> out.add(read.get()));
		return out.get(0);
	}
}
