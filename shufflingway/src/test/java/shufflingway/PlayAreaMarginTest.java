package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Rectangle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import shufflingway.graphics.CardAnimation;

/**
 * The Damage Zones and the corners' button bars stand clear of the edges of the play area, all by the
 * same margin, and reach no further into the board for it. Measured on a window laid out but never
 * shown.
 */
class PlayAreaMarginTest {

	@Test
	void theDamageZonesAndButtonBarsStandOffTheEdgesWithoutReachingFurtherIn() throws Exception {
		MainWindow mw = laidOut();
		try {
			int margin = UiScale.scale(4);
			Component p1Zones = part(mw, "p1ZonesPanel"), p2Zones = part(mw, "p2ZonesPanel");
			int w = p1Zones.getWidth(), h = p1Zones.getHeight();
			assertTrue(w > 0 && h > 0, "the board should be laid out");

			Rectangle p1Damage = span(p1Zones, mw.p1DamageSlots), p2Damage = span(p2Zones, mw.p2DamageSlots);
			assertEquals(margin, p1Damage.x, "P1's Damage Zone, from the left");
			assertEquals(margin, h - p1Damage.y - p1Damage.height, "and from the bottom");
			assertEquals(margin, w - p2Damage.x - p2Damage.width, "P2's Damage Zone, from the right");
			assertEquals(margin, p2Damage.y, "and from the top");
			assertEquals(CardAnimation.CARD_W, p1Damage.x + p1Damage.width, "P1's reaches a card's width in");
			assertEquals(CardAnimation.CARD_W, w - p2Damage.x, "and P2's");
			assertTrue(margin + p1Damage.height <= 2 * CardAnimation.CARD_H, "neither is taller than two cards");
			assertEquals(p1Damage.getSize(), p2Damage.getSize());

			Rectangle p1Crystal = in(p1Zones, mw.p1CrystalDisplay), p2Crystal = in(p2Zones, part(mw, "p2CrystalDisplay"));
			assertEquals(margin, w - p1Crystal.x - p1Crystal.width, "P1's buttons, from the right");
			assertEquals(margin, p2Crystal.x, "P2's buttons, from the left");
			// The far end of each bar is level with the edge of the pile beside it, which stays put as the
			// pile grows: its bottom card is in that corner of the slot, inside the slot's own margin.
			Rectangle p1Limit = in(p1Zones, mw.p1LimitButton), p2Limit = in(p2Zones, part(mw, "p2LimitButton"));
			Rectangle p1Deck = in(p1Zones, mw.p1DeckLabel), p2Deck = in(p2Zones, mw.p2DeckLabel);
			assertEquals(p1Deck.x + mw.p1DeckLabel.getInsets().left, p1Limit.x);
			assertEquals(p2Deck.x + p2Deck.width - mw.p2DeckLabel.getInsets().right, p2Limit.x + p2Limit.width);
			assertEquals(p1Limit.getSize(), p2Limit.getSize());
			assertEquals(p1Crystal.height, p1Crystal.width, "LIMIT gave up the room, not the crystal");
		} finally {
			SwingUtilities.invokeAndWait(mw.frame::dispose);
		}
	}

	/** The tiles are the same height and evenly set, with no more at either end of the stack. */
	@Test
	void theDamageTilesFillTheirStackExactly() throws Exception {
		MainWindow mw = laidOut();
		try {
			for (Component[] tiles : new Component[][] {mw.p1DamageSlots, mw.p2DamageSlots}) {
				Component stack = tiles[0].getParent();
				assertEquals(0, tiles[0].getY());
				assertEquals(stack.getHeight(), tiles[6].getY() + tiles[6].getHeight());
			}
		} finally {
			SwingUtilities.invokeAndWait(mw.frame::dispose);
		}
	}

	// =============================================================================================

	/** A window laid out as it is during a game: before one, the button bars are empty. */
	private static MainWindow laidOut() throws Exception {
		MainWindow mw = new MainWindow();
		Method show = MainWindow.class.getDeclaredMethod("setCornerButtonsShown", boolean.class);
		show.setAccessible(true);
		show.invoke(mw, true);
		SwingUtilities.invokeAndWait(() -> {
			mw.frame.addNotify();
			mw.frame.validate();
		});
		return mw;
	}

	private static Rectangle in(Component ancestor, Component c) {
		return SwingUtilities.convertRectangle(c.getParent(), c.getBounds(), ancestor);
	}

	private static Rectangle span(Component ancestor, Component[] parts) {
		Rectangle r = in(ancestor, parts[0]);
		for (Component c : parts) r = r.union(in(ancestor, c));
		return r;
	}

	private static Component part(MainWindow mw, String name) throws Exception {
		Field f = MainWindow.class.getDeclaredField(name);
		f.setAccessible(true);
		return (Component) f.get(mw);
	}
}
