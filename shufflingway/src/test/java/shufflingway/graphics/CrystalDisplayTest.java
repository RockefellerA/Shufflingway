package shufflingway.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import shufflingway.UiScale;

/**
 * A Crystal count changes with a flash, white for a gain and yellow for a spend, and the number
 * changes only at the flash's brightest frame. Each badge here animates as if on screen, and the
 * tests step its frames by hand.
 */
class CrystalDisplayTest {

	/** A badge showing {@code count} that animates as though it were on screen. */
	private static CrystalDisplay onScreen(int count) {
		return new CrystalDisplay(count, Color.BLUE, BezelButton.Round.NONE) {
			@Override boolean animates() { return true; }
		};
	}

	private static void ticks(CrystalDisplay d, int n) {
		for (int i = 0; i < n; i++) d.tick();
	}

	/** The badge closes off its bar: the corners at that end let the board show, and the others do not. */
	@Test
	void onlyTheCornersAtTheRoundedEndAreCutOff() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			int s = 30, last = s - 1;
			for (BezelButton.Round round : BezelButton.Round.values()) {
				CrystalDisplay d = new CrystalDisplay(3, Color.BLUE, round) {
					@Override boolean animates() { return true; }
				};
				d.setSize(s, s);
				// At the flash's brightest, when its glow is the likeliest thing to spill past a corner.
				d.setCount(4);
				ticks(d, CrystalDisplay.APEX_FRAME);
				BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
				d.paint(img.createGraphics());
				for (int y : new int[] {0, last}) {
					assertEquals(round == BezelButton.Round.LEFT,  img.getRGB(0, y) >>> 24 == 0,    round + ", left");
					assertEquals(round == BezelButton.Round.RIGHT, img.getRGB(last, y) >>> 24 == 0, round + ", right");
				}
				d.hardReset();
			}
		});
	}

	/** Cut like a gem: its edges are light on the upper left and dark on the lower right, its face between the two. */
	@Test
	void theHexagonsEdgesAreShadedByTheLight() throws Exception {
		onEdt(() -> {
			BufferedImage img = paint(0, 36);
			// The 20 x 28 hexagon fills columns 8 to 27 and rows 4 to 31. Its outline is half a pixel in.
			int face = light(img, 12, 12);
			assertTrue(light(img, 9, 18)  > face, "left");
			assertTrue(light(img, 26, 18) < face, "right");
			assertTrue(light(img, 13, 8)  > light(img, 22, 8),  "the upper left is lighter than the upper right");
			assertTrue(light(img, 13, 27) > light(img, 22, 27), "the lower left is lighter than the lower right");
			assertTrue(light(img, 13, 8)  > light(img, 13, 27), "and the top than the foot");
			// It stands clear of the badge's own edges.
			assertTrue(!gem(img, 18, 2) && gem(img, 18, 6) && gem(img, 18, 29) && !gem(img, 18, 33), "top and bottom");
		});
	}

	/** At each scale the window comes in, a count of two digits lies within the hexagon's sides. */
	@Test
	void twoDigitsFitInTheHexagon() throws Exception {
		double before = UiScale.factor;
		try {
			onEdt(() -> {
				for (double factor : new double[] {0.67, 1, 9 / 7.0, 1.5, 2}) {
					UiScale.factor = factor;
					int s = UiScale.scale(28);
					BufferedImage one = paint(1, s);
					int left = 0, right = s - 1;
					while (!gem(one, left, s / 3))  left++;
					while (!gem(one, right, s / 3)) right--;
					for (int count : new int[] {10, 12, 20, 88, 99}) {
						BufferedImage img = paint(count, s);
						int digits = 0;
						for (int y = 0; y < s; y++)
							for (int x = 0; x < s; x++) {
								if (!white(img, x, y)) continue;
								digits++;
								assertTrue(x >= left && x <= right,
										count + " at " + factor + ": column " + x + " is outside " + left + " to " + right);
							}
						assertTrue(digits > 0, count + " at " + factor + " is drawn");
					}
				}
			});
		} finally {
			UiScale.factor = before;
		}
	}

	private static BufferedImage paint(int count, int size) {
		CrystalDisplay d = new CrystalDisplay(count, Color.BLUE, BezelButton.Round.NONE);
		d.setBackground(new Color(30, 30, 30));
		d.setSize(size, size);
		BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
		d.paint(img.createGraphics());
		return img;
	}

	private static int light(BufferedImage img, int x, int y) {
		Color c = new Color(img.getRGB(x, y));
		return c.getRed() + c.getGreen() + c.getBlue();
	}

	/** Whether the pixel is the blue hexagon's, rather than the grey badge's. */
	private static boolean gem(BufferedImage img, int x, int y) {
		Color c = new Color(img.getRGB(x, y));
		return c.getBlue() > c.getRed() + 40;
	}

	/** Whether the pixel is the count's: brighter than any edge of the hexagon or the badge. */
	private static boolean white(BufferedImage img, int x, int y) {
		return new Color(img.getRGB(x, y)).getRed() > 180;
	}

	@Test
	void aGainFlashesWhiteAndTheNumberChangesAtTheBrightestFrame() throws Exception {
		onEdt(() -> {
			CrystalDisplay d = onScreen(2);
			d.setCount(3);
			assertEquals(CrystalDisplay.GAIN_FLASH, d.flashColor());
			double before = -1;
			for (int f = 0; f < CrystalDisplay.APEX_FRAME; f++) {
				assertEquals(2, d.shownCount(), "frame " + f + ", before the brightest");
				assertTrue(d.flashLevel() > before, "the flash brightens on frame " + f);
				before = d.flashLevel();
				d.tick();
			}
			assertEquals(3, d.shownCount(), "the brightest frame");
			assertEquals(1.0, d.flashLevel(), 1e-9);
			ticks(d, CrystalDisplay.FLASH_FRAMES - CrystalDisplay.APEX_FRAME);
			assertNull(d.flashColor(), "the flash is over");
			assertEquals(0, d.flashLevel());
			assertEquals(3, d.shownCount());
		});
	}

	@Test
	void aSpendFlashesYellow() throws Exception {
		onEdt(() -> {
			CrystalDisplay d = onScreen(3);
			d.setCount(1);
			assertEquals(CrystalDisplay.SPEND_FLASH, d.flashColor());
			ticks(d, CrystalDisplay.APEX_FRAME - 1);
			assertEquals(3, d.shownCount());
			d.tick();
			assertEquals(1, d.shownCount());
			ticks(d, CrystalDisplay.FLASH_FRAMES);
		});
	}

	// Gaining a Crystal and spending it at once is two changes, and each is seen.
	@Test
	void aChangeDuringAFlashWaitsForItToFinish() throws Exception {
		onEdt(() -> {
			CrystalDisplay d = onScreen(2);
			d.setCount(3);
			d.tick();
			d.setCount(2);
			assertEquals(CrystalDisplay.GAIN_FLASH, d.flashColor(), "the first flash runs on");
			ticks(d, CrystalDisplay.FLASH_FRAMES - 1);
			assertEquals(3, d.shownCount(), "the gain has landed");
			assertEquals(CrystalDisplay.SPEND_FLASH, d.flashColor(), "then the spend flashes");
			ticks(d, CrystalDisplay.APEX_FRAME);
			assertEquals(2, d.shownCount());
			ticks(d, CrystalDisplay.FLASH_FRAMES - CrystalDisplay.APEX_FRAME);
			assertNull(d.flashColor());
		});
	}

	// The window refreshes the count far more often than it changes.
	@Test
	void settingTheCountItIsShowingOrAboutToShowFlashesNothingMore() throws Exception {
		onEdt(() -> {
			CrystalDisplay d = onScreen(2);
			d.setCount(2);
			assertNull(d.flashColor());
			d.setCount(3);
			d.setCount(3);
			ticks(d, CrystalDisplay.FLASH_FRAMES);
			assertNull(d.flashColor(), "one change, one flash");
			assertEquals(3, d.shownCount());
		});
	}

	@Test
	void offScreenTheNumberSimplyChanges() throws Exception {
		onEdt(() -> {
			CrystalDisplay d = new CrystalDisplay(2, Color.BLUE, BezelButton.Round.NONE);
			d.setCount(5);
			assertEquals(5, d.shownCount());
			assertNull(d.flashColor());
		});
	}

	@Test
	void aNewGameResetsAtOnceAndDropsAnyFlash() throws Exception {
		onEdt(() -> {
			CrystalDisplay d = onScreen(2);
			d.setCount(4);
			d.tick();
			d.setCount(1);
			d.hardReset();
			assertEquals(0, d.shownCount());
			assertNull(d.flashColor());
			d.tick();
			assertEquals(0, d.shownCount(), "nothing queued survives the reset");
		});
	}

	private static void onEdt(Runnable body) throws Exception {
		Throwable[] failure = new Throwable[1];
		SwingUtilities.invokeAndWait(() -> {
			try { body.run(); } catch (Throwable t) { failure[0] = t; }
		});
		if (failure[0] instanceof Error e) throw e;
		if (failure[0] instanceof Exception e) throw e;
	}
}
