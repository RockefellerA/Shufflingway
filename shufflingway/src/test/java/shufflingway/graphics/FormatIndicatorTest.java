package shufflingway.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import org.junit.jupiter.api.Test;

import shufflingway.ThemeColors;

class FormatIndicatorTest {

	private final FormatIndicator indicator = new FormatIndicator("L3", Color.BLUE);

	@Test
	void theLetterIsBoldAndColouredOnlyWhileLegal() {
		assertFalse(indicator.getFont().isBold());

		indicator.setLegal(true);
		assertTrue(indicator.getFont().isBold());
		assertEquals(ThemeColors.text(Color.BLUE), indicator.getForeground());

		indicator.setLegal(false);
		assertFalse(indicator.getFont().isBold());
		assertEquals(ThemeColors.dimText(), indicator.getForeground());
	}

	@Test
	void itKeepsItsSizeAndEveryFormatHasTheSame() {
		Dimension notLegal = indicator.getPreferredSize();

		indicator.setLegal(true);
		assertEquals(notLegal, indicator.getPreferredSize());
		assertEquals(notLegal, new FormatIndicator("S", Color.BLUE).getPreferredSize());
	}

	@Test
	void theBadgeIsDrawnOnlyWhileLegal() {
		assertFalse(badgeDrawn());

		indicator.setLegal(true);
		assertTrue(badgeDrawn());

		indicator.setLegal(false);
		assertFalse(badgeDrawn());
	}

	/** Whether anything is painted halfway down the left edge, which the letter never reaches. */
	private boolean badgeDrawn() {
		Dimension size = indicator.getPreferredSize();
		indicator.setSize(size);
		BufferedImage img = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		indicator.paint(g);
		g.dispose();
		return img.getRGB(1, size.height / 2) >>> 24 != 0;
	}
}
