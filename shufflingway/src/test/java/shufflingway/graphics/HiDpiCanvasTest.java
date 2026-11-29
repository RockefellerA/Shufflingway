package shufflingway.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static shufflingway.graphics.CardAnimation.CARD_H;
import static shufflingway.graphics.CardAnimation.CARD_W;
import static shufflingway.graphics.CardAnimation.LEFT_GUTTER;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.color.ColorSpace;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.ColorConvertOp;

import javax.swing.ImageIcon;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import shufflingway.CardState;

/**
 * Field cards on a scaled screen (Retina, Windows display scaling) render at the screen's
 * resolution and are shown at their board size, so the screen gets one canvas pixel per device
 * pixel instead of blowing a board-sized card back up. At 100% nothing changes.
 */
class HiDpiCanvasTest {

	/** A stand-in for a card scan: opaque, the size of a typical source image. */
	private static BufferedImage scan() {
		BufferedImage img = new BufferedImage(429, 600, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = img.createGraphics();
		for (int y = 0; y < img.getHeight(); y += 2) {
			g.setColor(y % 4 == 0 ? Color.BLACK : Color.WHITE);
			g.fillRect(0, y, img.getWidth(), 2);
		}
		g.dispose();
		return img;
	}

	@AfterEach
	void resetScale() {
		CardAnimation.setRenderScale(1.0);
	}

	@Test
	void atOneHundredPercentAFieldCardIsAPlainBoardSizedImage() {
		CardAnimation.setRenderScale(1.0);
		BufferedImage card = CardAnimation.fieldCard(scan());
		assertFalse(card instanceof HiDpiCanvas);
		assertEquals(CARD_W, card.getWidth());
		assertEquals(CARD_H, card.getHeight());
		BufferedImage canvas = CardAnimation.renderBackupCard(card, CardState.DULL, false, false, true);
		assertFalse(canvas instanceof HiDpiCanvas);
		assertEquals(CARD_H, canvas.getWidth());
	}

	@Test
	void onARetinaScreenAFieldCardHoldsTwiceThePixelsAtTheSameBoardSize() {
		CardAnimation.setRenderScale(2.0);
		BufferedImage card = CardAnimation.fieldCard(scan());
		assertInstanceOf(HiDpiCanvas.class, card);
		assertEquals(2 * CARD_W, card.getWidth());
		assertEquals(2 * CARD_H, card.getHeight());
		assertEquals(CARD_W, HiDpiCanvas.logicalWidth(card));
		assertEquals(CARD_H, HiDpiCanvas.logicalHeight(card));
	}

	@Test
	void theSlotCanvasKeepsTheResolutionActiveDullAndFrozen() {
		CardAnimation.setRenderScale(2.0);
		for (CardState state : new CardState[] { CardState.ACTIVE, CardState.DULL }) {
			for (boolean frozen : new boolean[] { false, true }) {
				BufferedImage canvas = CardAnimation.renderBackupCard(
						CardAnimation.fieldCard(scan()), state, false, false, frozen);
				String what = state + (frozen ? " frozen" : "");
				assertInstanceOf(HiDpiCanvas.class, canvas, what);
				assertEquals(2 * CARD_H, canvas.getWidth(), what);
				assertEquals(CARD_H, HiDpiCanvas.logicalWidth(canvas), what);
			}
		}
	}

	@Test
	void theCardSitsWhereItDoesAtOneHundredPercent() {
		for (CardState state : new CardState[] { CardState.ACTIVE, CardState.DULL }) {
			CardAnimation.setRenderScale(1.0);
			BufferedImage one = CardAnimation.renderBackupCard(CardAnimation.fieldCard(scan()), state);
			CardAnimation.setRenderScale(2.0);
			BufferedImage two = CardAnimation.renderBackupCard(CardAnimation.fieldCard(scan()), state);
			boolean dull = state == CardState.DULL;
			// The middle of the art, and the middle of the empty gutter beside it.
			int artX = dull ? CARD_H / 2 : LEFT_GUTTER + CARD_W / 2, artY = dull ? LEFT_GUTTER + CARD_W / 2 : CARD_H / 2;
			int gutX = dull ? CARD_H / 2 : LEFT_GUTTER / 2,          gutY = dull ? LEFT_GUTTER / 2 : CARD_H / 2;
			assertEquals(255, alpha(one, artX, artY), state + " art at 1x");
			assertEquals(255, alpha(two, 2 * artX, 2 * artY), state + " art at 2x");
			assertEquals(0, alpha(one, gutX, gutY), state + " gutter at 1x");
			assertEquals(0, alpha(two, 2 * gutX, 2 * gutY), state + " gutter at 2x");
		}
	}

	@Test
	void overlaysDrawnInBoardCoordinatesLandInTheSamePlace() {
		CardAnimation.setRenderScale(1.0);
		BufferedImage one = CardAnimation.renderBackupCard(CardAnimation.fieldCard(scan()), CardState.ACTIVE);
		BufferedImage oneBefore = copy(one);
		CardAnimation.renderDamageOverlay(one, 3000, CardState.ACTIVE);
		CardAnimation.setRenderScale(2.0);
		BufferedImage two = CardAnimation.renderBackupCard(CardAnimation.fieldCard(scan()), CardState.ACTIVE);
		BufferedImage twoBefore = copy(two);
		CardAnimation.renderDamageOverlay(two, 3000, CardState.ACTIVE);

		int[] b1 = changedBounds(oneBefore, one);
		int[] b2 = changedBounds(twoBefore, two);
		assertNotNull(b1, "the pill drew at 1x");
		assertNotNull(b2, "the pill drew at 2x");
		for (int i = 0; i < 4; i++)
			assertTrue(Math.abs(b2[i] - 2 * b1[i]) <= 3, "pill edge " + i + ": 1x " + b1[i] + ", 2x " + b2[i]);
	}

	@Test
	void theIconIsBoardSizedAndDrawsTheCanvasPixelForPixelOnARetinaScreen() {
		CardAnimation.setRenderScale(2.0);
		BufferedImage canvas = CardAnimation.renderBackupCard(CardAnimation.fieldCard(scan()), CardState.ACTIVE);
		FieldCardIcon icon = new FieldCardIcon(canvas, CardState.ACTIVE);
		assertEquals(CARD_H, icon.getIconWidth());
		assertEquals(CARD_H, icon.getIconHeight());

		// A Retina screen: a 2x transform over device pixels.
		BufferedImage screen = new BufferedImage(2 * CARD_H, 2 * CARD_H, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = screen.createGraphics();
		g.scale(2, 2);
		g.setComposite(AlphaComposite.Src);
		icon.paintIcon(null, g, 0, 0);
		g.dispose();
		for (int y = 0; y < screen.getHeight(); y++)
			for (int x = 0; x < screen.getWidth(); x++)
				if (screen.getRGB(x, y) != canvas.getRGB(x, y))
					throw new AssertionError("device pixel (" + x + ", " + y + ") was resampled");
	}

	@Test
	void anIconsBufferIsItsCanvasAtFullResolution() {
		CardAnimation.setRenderScale(2.0);
		BufferedImage canvas = CardAnimation.renderBackupCard(CardAnimation.fieldCard(scan()), CardState.ACTIVE);
		assertSame(canvas, HiDpiCanvas.bufferOf(new FieldCardIcon(canvas, CardState.ACTIVE).getImage()));

		BufferedImage plain = new BufferedImage(10, 10, BufferedImage.TYPE_INT_ARGB);
		assertSame(plain, HiDpiCanvas.bufferOf(plain), "a plain image passes through");
		assertNull(HiDpiCanvas.bufferOf(scan().getScaledInstance(10, 10, Image.SCALE_SMOOTH)), "a toolkit image has none");
	}

	@Test
	void atOneHundredPercentDrawingThroughATransformIsThePlainDraw() {
		BufferedImage card = CardAnimation.toARGB(scan(), CARD_W, CARD_H);
		AffineTransform at = AffineTransform.getRotateInstance(0.3, CARD_H / 2.0, CARD_H / 2.0);
		BufferedImage plain = new BufferedImage(CARD_H, CARD_H, BufferedImage.TYPE_INT_ARGB);
		BufferedImage logical = new BufferedImage(CARD_H, CARD_H, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = plain.createGraphics();
		g.drawImage(card, at, null);
		g.dispose();
		g = logical.createGraphics();
		HiDpiCanvas.drawLogical(g, card, at);
		g.dispose();
		assertSamePixels(plain, logical);
	}

	@Test
	void throughATransformACanvasIsDrawnAtItsLogicalSize() {
		BufferedImage card = CardAnimation.toARGB(scan(), CARD_W, CARD_H, 2.0);
		BufferedImage screen = new BufferedImage(2 * CARD_W + 40, 2 * CARD_H + 40, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = screen.createGraphics();
		g.scale(2, 2);
		g.setComposite(AlphaComposite.Src);
		HiDpiCanvas.drawLogical(g, card, AffineTransform.getTranslateInstance(10, 20));
		g.dispose();
		for (int y = 0; y < card.getHeight(); y++)
			for (int x = 0; x < card.getWidth(); x++)
				if (screen.getRGB(20 + x, 40 + y) != card.getRGB(x, y))
					throw new AssertionError("device pixel (" + (20 + x) + ", " + (40 + y) + ") was resampled");
	}

	@Test
	void atOneHundredPercentADialogsCardIconIsTheScaledInstance() {
		CardAnimation.setRenderScale(1.0);
		BufferedImage src = scan();
		ImageIcon icon = CardAnimation.cardIcon(src, CARD_W, CARD_H);
		assertNull(HiDpiCanvas.bufferOf(icon.getImage()), "still the toolkit image the dialogs made");
		assertSamePixels(painted(new ImageIcon(src.getScaledInstance(CARD_W, CARD_H, Image.SCALE_SMOOTH))), painted(icon));
	}

	@Test
	void onARetinaScreenADialogsCardIconHoldsTwiceThePixels() {
		CardAnimation.setRenderScale(2.0);
		ImageIcon icon = CardAnimation.cardIcon(scan(), CARD_W, CARD_H);
		assertEquals(CARD_W, icon.getIconWidth());
		assertEquals(CARD_H, icon.getIconHeight());
		BufferedImage canvas = HiDpiCanvas.bufferOf(icon.getImage());
		assertInstanceOf(HiDpiCanvas.class, canvas);
		assertEquals(2 * CARD_W, canvas.getWidth());
	}

	@Test
	void atOneHundredPercentAGreyCardIconIsTheBilinearGrey() {
		CardAnimation.setRenderScale(1.0);
		BufferedImage src = scan();
		BufferedImage buf = new BufferedImage(CARD_W, CARD_H, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = buf.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(src, 0, 0, CARD_W, CARD_H, null);
		g.dispose();
		BufferedImage old = new ColorConvertOp(ColorSpace.getInstance(ColorSpace.CS_GRAY), null).filter(buf, null);

		BufferedImage grey = HiDpiCanvas.bufferOf(CardAnimation.greyCardIcon(src, CARD_W, CARD_H).getImage());
		assertFalse(grey instanceof HiDpiCanvas);
		assertSamePixels(old, grey);
		assertSamePixels(buf, CardAnimation.dialogCard(src, CARD_W, CARD_H));
	}

	@Test
	void onARetinaScreenAGreyCardIconHoldsTwiceThePixelsInGreys() {
		CardAnimation.setRenderScale(2.0);
		ImageIcon icon = CardAnimation.greyCardIcon(colourScan(), CARD_W, CARD_H);
		assertEquals(CARD_W, icon.getIconWidth());
		BufferedImage grey = HiDpiCanvas.bufferOf(icon.getImage());
		assertInstanceOf(HiDpiCanvas.class, grey);
		assertEquals(2 * CARD_W, grey.getWidth());
		assertGrey(grey);
		assertInstanceOf(HiDpiCanvas.class, CardAnimation.dialogCard(scan(), CARD_W, CARD_H));
	}

	@Test
	void theRemovedZoneLabelGreysAtTheIconsResolution() {
		CardAnimation.setRenderScale(1.0);
		BufferedImage src = colourScan();
		ImageIcon one = CardAnimation.cardIcon(src, CARD_W, CARD_H);
		BufferedImage buf = new BufferedImage(CARD_W, CARD_H, BufferedImage.TYPE_INT_ARGB);
		buf.getGraphics().drawImage(one.getImage(), 0, 0, null);
		BufferedImage old = new ColorConvertOp(ColorSpace.getInstance(ColorSpace.CS_GRAY), null).filter(buf, null);
		GrayscaleLabel label = new GrayscaleLabel("");
		label.setIcon(one);
		assertSamePixels(old, HiDpiCanvas.bufferOf(((ImageIcon) label.getIcon()).getImage()));

		CardAnimation.setRenderScale(2.0);
		label.setIcon(CardAnimation.cardIcon(src, CARD_W, CARD_H));
		assertEquals(CARD_W, label.getIcon().getIconWidth());
		BufferedImage two = HiDpiCanvas.bufferOf(((ImageIcon) label.getIcon()).getImage());
		assertInstanceOf(HiDpiCanvas.class, two);
		assertEquals(2 * CARD_W, two.getWidth());
		assertGrey(two);
	}

	@Test
	void atOneHundredPercentDrawingAtLogicalSizeIsThePlainDraw() {
		BufferedImage card = CardAnimation.toARGB(scan(), CARD_W, CARD_H);
		BufferedImage plain = new BufferedImage(CARD_H, CARD_H, BufferedImage.TYPE_INT_ARGB);
		BufferedImage logical = new BufferedImage(CARD_H, CARD_H, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = plain.createGraphics();
		g.drawImage(card, LEFT_GUTTER, 0, null);
		g.dispose();
		g = logical.createGraphics();
		HiDpiCanvas.drawLogical(g, card, LEFT_GUTTER, 0);
		g.dispose();
		for (int y = 0; y < CARD_H; y++)
			for (int x = 0; x < CARD_H; x++)
				assertEquals(plain.getRGB(x, y), logical.getRGB(x, y), "pixel (" + x + ", " + y + ")");
	}

	@Test
	void aPileOnARetinaScreenHoldsTwiceThePixelsAtItsBoardSize() {
		Dimension size = CardPile.size(CARD_W, CARD_H);
		BufferedImage pile = CardPile.render(scan(), 30, CARD_W, CARD_H, CardPile.Lean.LEFT, 2.0);
		assertInstanceOf(HiDpiCanvas.class, pile);
		assertEquals(2 * size.width, pile.getWidth());
		assertEquals(size.width, HiDpiCanvas.logicalWidth(pile));
		assertEquals(size.height, HiDpiCanvas.logicalHeight(pile));

		BufferedImage known = CardPile.renderKnownTop(scan(), scan(), 30, CARD_W, CARD_H, CardPile.Lean.RIGHT, 2.0);
		assertInstanceOf(HiDpiCanvas.class, known);
		assertEquals(size.width, HiDpiCanvas.logicalWidth(known));

		assertFalse(CardPile.render(scan(), 30, CARD_W, CARD_H, CardPile.Lean.LEFT, 1.0) instanceof HiDpiCanvas);
	}

	@Test
	void aPilesTopCardSitsWhereItDoesAtOneHundredPercent() {
		for (CardPile.Lean lean : CardPile.Lean.values()) {
			BufferedImage one = CardPile.render(scan(), 30, CARD_W, CARD_H, lean, 1.0);
			BufferedImage two = CardPile.render(scan(), 30, CARD_W, CARD_H, lean, 2.0);
			Rectangle top = CardPile.topCard(30, CARD_W, CARD_H, lean);
			int cx = top.x + top.width / 2, cy = top.y + top.height / 2;
			assertEquals(255, alpha(one, cx, cy), lean + " top card at 1x");
			assertEquals(255, alpha(two, 2 * cx, 2 * cy), lean + " top card at 2x");
			// Above the top card is clear canvas at both scales.
			assertEquals(0, alpha(one, cx, Math.max(0, top.y - 2)), lean + " clear above at 1x");
			assertEquals(0, alpha(two, 2 * cx, Math.max(0, 2 * top.y - 4)), lean + " clear above at 2x");
		}
	}

	private static int alpha(BufferedImage img, int x, int y) {
		return img.getRGB(x, y) >>> 24;
	}

	/** A scan in colour, so greying it shows: red, green and blue bands. */
	private static BufferedImage colourScan() {
		BufferedImage img = new BufferedImage(429, 600, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = img.createGraphics();
		Color[] bands = { new Color(200, 30, 30), new Color(30, 180, 40), new Color(40, 60, 220) };
		for (int y = 0; y < img.getHeight(); y += 20) {
			g.setColor(bands[(y / 20) % bands.length]);
			g.fillRect(0, y, img.getWidth(), 20);
		}
		g.dispose();
		return img;
	}

	/** {@code icon} painted onto a plain image of its size. */
	private static BufferedImage painted(ImageIcon icon) {
		BufferedImage out = new BufferedImage(icon.getIconWidth(), icon.getIconHeight(), BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		icon.paintIcon(null, g, 0, 0);
		g.dispose();
		return out;
	}

	private static void assertSamePixels(BufferedImage expected, BufferedImage actual) {
		assertEquals(expected.getWidth(), actual.getWidth(), "width");
		assertEquals(expected.getHeight(), actual.getHeight(), "height");
		for (int y = 0; y < expected.getHeight(); y++)
			for (int x = 0; x < expected.getWidth(); x++)
				if (expected.getRGB(x, y) != actual.getRGB(x, y))
					assertEquals(Integer.toHexString(expected.getRGB(x, y)), Integer.toHexString(actual.getRGB(x, y)),
							"pixel (" + x + ", " + y + ")");
	}

	private static void assertGrey(BufferedImage img) {
		for (int y = 0; y < img.getHeight(); y += 7)
			for (int x = 0; x < img.getWidth(); x += 7) {
				int rgb = img.getRGB(x, y), r = (rgb >> 16) & 0xFF, gr = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
				if (Math.abs(r - gr) > 1 || Math.abs(gr - b) > 1)
					throw new AssertionError("pixel (" + x + ", " + y + ") is not grey: " + Integer.toHexString(rgb));
			}
	}

	private static BufferedImage copy(BufferedImage src) {
		BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < src.getHeight(); y++)
			for (int x = 0; x < src.getWidth(); x++)
				out.setRGB(x, y, src.getRGB(x, y));
		return out;
	}

	/** {minX, minY, maxX, maxY} of the pixels that differ, or null when none do. */
	private static int[] changedBounds(BufferedImage before, BufferedImage after) {
		int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = -1, maxY = -1;
		for (int y = 0; y < after.getHeight(); y++)
			for (int x = 0; x < after.getWidth(); x++)
				if (before.getRGB(x, y) != after.getRGB(x, y)) {
					minX = Math.min(minX, x); minY = Math.min(minY, y);
					maxX = Math.max(maxX, x); maxY = Math.max(maxY, y);
				}
		return maxX < 0 ? null : new int[] { minX, minY, maxX, maxY };
	}
}
