package shufflingway.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static shufflingway.graphics.CardAnimation.CARD_H;
import static shufflingway.graphics.CardAnimation.CARD_W;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.Random;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import shufflingway.CardState;

/**
 * The animations on a scaled screen. A card handed to an animator at the screen's resolution is
 * drawn at its board size, and pixel for pixel wherever it is at rest, so it is as sharp
 * mid-animation as in its slot. The screen here is a 2x transform over device pixels, as on a
 * Retina display.
 */
class HiDpiAnimationTest {

	private static final int SCALE = 2;
	/** The overlay's size, in board pixels. */
	private static final int SIZE = 400;
	private static final Point CENTER = new Point(SIZE / 2, SIZE / 2);
	/** Even, so a card centred on {@link #CENTER} lands on whole board pixels. */
	private static final int W = 100, H = 140;
	private static final Color CARD = new Color(10, 200, 30), STRIPE = new Color(200, 10, 160);
	private static final Color BACKDROP = new Color(28, 34, 44);

	@AfterEach
	void resetScale() {
		CardAnimation.setRenderScale(1.0);
	}

	@Test
	void aSlidingCardIsDrawnPixelForPixel() throws Exception {
		onEdt(() -> {
			HiDpiCanvas card = card(W, H);
			CardSlideAnimator a = sized(new CardSlideAnimator());
			a.startSlide(card, CENTER, CENTER, 0);
			a.tick();
			assertSamePixels(placed(card, CENTER.x - W / 2, CENTER.y - H / 2), painted(a), "slide");
		});
	}

	@Test
	void aBreakingCardIsDrawnAtItsBoardSize() throws Exception {
		onEdt(() -> {
			CardBreakAnimator a = sized(new CardBreakAnimator());
			a.startBreak(card(W, H), CENTER);
			// The slash crosses the card's middle; its corners, and so its box, are the card's.
			assertEquals(cardOnScreen(), boxOf(painted(a), CARD, STRIPE), "frame 0");
		});
	}

	@Test
	void aRemovedCardStartsPixelForPixel() throws Exception {
		onEdt(() -> {
			HiDpiCanvas card = card(W, H);
			CardRfpAnimator a = sized(new CardRfpAnimator());
			a.startRfp(card, CENTER);
			assertSamePixels(placed(card, CENTER.x - W / 2, CENTER.y - H / 2), painted(a), "frame 0");
		});
	}

	@Test
	void aLimitBreakCardSettlesPixelForPixel() throws Exception {
		onEdt(() -> {
			HiDpiCanvas card = card(W, H);
			CardLimitBreakAnimator a = sized(new CardLimitBreakAnimator());
			a.start(card, CENTER);
			// Past the shake and the gold wash; the last sparks are flying well clear of the card.
			for (int f = 0; f < 35; f++) a.tick();
			BufferedImage shown = painted(a);
			assertSamePixels(placed(card, CENTER.x - W / 2, CENTER.y - H / 2), shown, cardOnScreen(), "frame 35");
			assertEquals(cardOnScreen(), boxOf(shown, CARD, STRIPE));
		});
	}

	@Test
	void aPrimingHandsOverPixelForPixelAtBothEnds() throws Exception {
		onEdt(() -> {
			BufferedImage from = slot(new Color(200, 40, 30)), to = slot(new Color(30, 60, 200));
			CardPrimingAnimator a = sized(new CardPrimingAnimator());
			a.start(from, to, CENTER, new String[] { "Fire", "Ice" });
			int x = CENTER.x - CARD_H / 2, y = CENTER.y - CARD_H / 2;
			assertSamePixels(placed(from, x, y), painted(a), "frame 0");
			for (int f = 0; f < CardPrimingAnimator.TOTAL_FRAMES; f++) a.tick();
			assertSamePixels(placed(to, x, y), painted(a), "frame " + CardPrimingAnimator.TOTAL_FRAMES);
		});
	}

	@Test
	void aPrimingFromABoardResolutionCardDrawsItAtItsBoardSize() throws Exception {
		onEdt(() -> {
			Color red = new Color(200, 40, 30);
			BufferedImage plain = new BufferedImage(CARD_W, CARD_H, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = plain.createGraphics();
			g.setColor(red);
			g.fillRect(0, 0, CARD_W, CARD_H);
			g.dispose();
			BufferedImage from = CardAnimation.renderBackupCard(plain, CardState.ACTIVE);
			CardPrimingAnimator a = sized(new CardPrimingAnimator());
			a.start(from, slot(new Color(30, 60, 200)), CENTER, new String[] { "Fire" });

			Rectangle box = boxOf(painted(a), red);
			assertNotNull(box);
			// The art's box at 1x: right of the tab gutter, the card's full height.
			int x = CENTER.x - CARD_H / 2 + CardAnimation.LEFT_GUTTER, y = CENTER.y - CARD_H / 2;
			assertTrue(Math.abs(box.x - SCALE * x) <= 1 && Math.abs(box.y - SCALE * y) <= 1
					&& Math.abs(box.width - SCALE * CARD_W) <= 2 && Math.abs(box.height - SCALE * CARD_H) <= 2,
					"the outgoing card's box on screen: " + box);
		});
	}

	@Test
	void aShuffleHandsOverPixelForPixelAtBothEnds() throws Exception {
		onEdt(() -> {
			CardAnimation.setRenderScale(SCALE);
			BufferedImage back = cardback();
			Dimension pile = CardPile.size(CARD_W, CARD_H);
			Point origin = new Point(SIZE / 2 - pile.width / 2, SIZE / 2 - pile.height / 2);
			DeckShuffleAnimator a = sized(new DeckShuffleAnimator());
			a.start(new Object(), origin, back, 37, CARD_W, CARD_H, CardPile.Lean.LEFT, false, null, new Random(1));

			BufferedImage expected = placed(CardPile.render(back, 37, CARD_W, CARD_H, CardPile.Lean.LEFT, SCALE),
					origin.x, origin.y);
			assertSamePixels(expected, painted(a), "frame 0");
			for (int f = 0; f < DeckShuffleAnimator.TOTAL_FRAMES; f++) a.tick();
			assertSamePixels(expected, painted(a), "frame " + DeckShuffleAnimator.TOTAL_FRAMES);
		});
	}

	// -------------------------------------------------------------------------

	/** A {@code w × h} card at 2x, striped every third device row, so a resampled pixel would show. */
	private static HiDpiCanvas card(int w, int h) {
		HiDpiCanvas c = new HiDpiCanvas(w, h, SCALE);
		for (int y = 0; y < c.getHeight(); y++)
			for (int x = 0; x < c.getWidth(); x++)
				c.setRGB(x, y, (y % 3 == 0 ? STRIPE : CARD).getRGB());
		return c;
	}

	/** A slot render at 2x: a card of {@code color}, striped in board pixels, on its ACTIVE canvas. */
	private static BufferedImage slot(Color color) {
		HiDpiCanvas card = new HiDpiCanvas(CARD_W, CARD_H, SCALE);
		Graphics2D g = card.createGraphics();
		g.setColor(color);
		g.fillRect(0, 0, CARD_W, CARD_H);
		g.setColor(color.darker());
		for (int y = 0; y < CARD_H; y += 6) g.fillRect(0, y, CARD_W, 2);
		g.dispose();
		return CardAnimation.renderBackupCard(card, CardState.ACTIVE);
	}

	/** A cardback five times the card's size, striped both ways. */
	private static BufferedImage cardback() {
		BufferedImage img = new BufferedImage(CARD_W * 5, CARD_H * 5, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = img.createGraphics();
		g.setColor(new Color(40, 70, 160));
		g.fillRect(0, 0, img.getWidth(), img.getHeight());
		g.setColor(new Color(220, 190, 90));
		for (int y = 0; y < img.getHeight(); y += 35) g.fillRect(0, y, img.getWidth(), 10);
		g.setColor(new Color(150, 30, 40));
		for (int x = 0; x < img.getWidth(); x += 55) g.fillRect(x, 0, 5, img.getHeight());
		g.dispose();
		return img;
	}

	private static <T extends JComponent> T sized(T animator) {
		animator.setSize(SIZE, SIZE);
		return animator;
	}

	/** Where a {@code W × H} card centred on {@link #CENTER} lies in device pixels. */
	private static Rectangle cardOnScreen() {
		return new Rectangle(SCALE * (CENTER.x - W / 2), SCALE * (CENTER.y - H / 2), SCALE * W, SCALE * H);
	}

	private static BufferedImage screen() {
		BufferedImage out = new BufferedImage(SCALE * SIZE, SCALE * SIZE, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.setColor(BACKDROP);
		g.fillRect(0, 0, out.getWidth(), out.getHeight());
		g.dispose();
		return out;
	}

	/** {@code img}'s own pixels on the screen, its top-left at board point ({@code x}, {@code y}). */
	private static BufferedImage placed(BufferedImage img, int x, int y) {
		BufferedImage out = screen();
		Graphics2D g = out.createGraphics();
		g.drawImage(img, SCALE * x, SCALE * y, null);
		g.dispose();
		return out;
	}

	/** The animator painted on the screen, through the screen's 2x transform. */
	private static BufferedImage painted(JComponent a) {
		BufferedImage out = screen();
		Graphics2D g = out.createGraphics();
		g.scale(SCALE, SCALE);
		a.paint(g);
		g.dispose();
		return out;
	}

	/** The device-pixel box round every pixel of one of {@code colours}, or null when there are none. */
	private static Rectangle boxOf(BufferedImage img, Color... colours) {
		int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = -1, maxY = -1;
		for (int y = 0; y < img.getHeight(); y++)
			for (int x = 0; x < img.getWidth(); x++) {
				int rgb = img.getRGB(x, y) & 0xFFFFFF;
				for (Color c : colours)
					if (rgb == (c.getRGB() & 0xFFFFFF)) {
						minX = Math.min(minX, x); minY = Math.min(minY, y);
						maxX = Math.max(maxX, x); maxY = Math.max(maxY, y);
					}
			}
		return maxX < 0 ? null : new Rectangle(minX, minY, maxX - minX + 1, maxY - minY + 1);
	}

	private static void assertSamePixels(BufferedImage expected, BufferedImage actual, String what) {
		assertSamePixels(expected, actual, new Rectangle(0, 0, expected.getWidth(), expected.getHeight()), what);
	}

	private static void assertSamePixels(BufferedImage expected, BufferedImage actual, Rectangle within, String what) {
		for (int y = within.y; y < within.y + within.height; y++)
			for (int x = within.x; x < within.x + within.width; x++)
				if (expected.getRGB(x, y) != actual.getRGB(x, y))
					assertEquals(Integer.toHexString(expected.getRGB(x, y)), Integer.toHexString(actual.getRGB(x, y)),
							what + " differs at device pixel (" + x + ", " + y + ")");
	}

	/** Runs {@code body} on the EDT, so an animator's own timer cannot step a frame mid-test. */
	private static void onEdt(Runnable body) throws Exception {
		Throwable[] failure = new Throwable[1];
		SwingUtilities.invokeAndWait(() -> {
			try { body.run(); } catch (Throwable t) { failure[0] = t; }
		});
		if (failure[0] instanceof Error e) throw e;
		if (failure[0] instanceof Exception e) throw e;
	}
}
