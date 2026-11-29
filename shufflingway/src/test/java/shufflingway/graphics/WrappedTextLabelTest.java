package shufflingway.graphics;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.List;

import org.junit.jupiter.api.Test;

import shufflingway.FontLoader;

/**
 * The Stack window's effect text on a Retina Mac: laid out at 1x by an HTML label, a full centred line
 * was drawn some 5% wider at 2x and ran off the window's right edge (17-138S Rosa's ability).
 */
class WrappedTextLabelTest {

	private static final String ROSA = "Select 1 of the 2 following actions. If you control a Card Name Cecil, "
			+ "select up to 2 of the 2 following actions instead. You can only use this ability once per turn. "
			+ "\"Choose 1 Forward. Activate it.\" \"Choose 1 Forward. It gains +1000 power until the end of the turn.\"";

	private static final Color BACKGROUND = new Color(28, 24, 40);

	private static FontRenderContext at(double scale) {
		return new FontRenderContext(AffineTransform.getScaleInstance(scale, scale),
				RenderingHints.VALUE_TEXT_ANTIALIAS_ON, RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
	}

	@Test
	void noLineIsWiderThanItsRowAtTheScaleItIsDrawnAt() {
		for (float size = 8f; size <= 16f; size += 0.5f) {
			Font font = FontLoader.loadPixelFont(size);
			Font fallback = FontLoader.fallbackFont(size);
			for (double scale : new double[] { 1, 1.25, 1.5, 2 }) {
				FontRenderContext frc = at(scale);
				for (int width = 180; width <= 440; width += 13)
					for (String line : WrappedTextLabel.wrap(ROSA, font, fallback, width, frc))
						assertTrue(FontLoader.widthWithFallback(frc, line, font, fallback) <= width,
								"\"" + line + "\" at " + size + "pt, " + scale + "x, in " + width);
			}
		}
	}

	@Test
	void everyWordIsKeptInOrder() {
		Font font = FontLoader.loadPixelFont(12f);
		List<String> lines = WrappedTextLabel.wrap("  " + ROSA.replace(" ", "   ") + "\n", font,
				FontLoader.fallbackFont(12f), 260, at(2));
		assertTrue(lines.size() > 1);
		assertEquals(ROSA, String.join(" ", lines));
	}

	@Test
	void aWordTooLongForAnyLineIsSplitRatherThanRunningOver() {
		Font font = FontLoader.loadPixelFont(12f);
		Font fallback = FontLoader.fallbackFont(12f);
		String word = "Supercalifragilisticexpialidocious".repeat(3);
		List<String> lines = WrappedTextLabel.wrap(word, font, fallback, 120, at(2));
		assertTrue(lines.size() > 1);
		assertEquals(word, String.join("", lines));
		for (String line : lines) assertTrue(FontLoader.widthWithFallback(at(2), line, font, fallback) <= 120);
	}

	@Test
	void paintedAt2xNoTextLandsPastEitherEdge() {
		for (float size = 9f; size <= 15f; size += 1f) {
			WrappedTextLabel label = new WrappedTextLabel(ROSA, size, Math.round(size * 30));
			label.setForeground(Color.WHITE);
			Dimension d = label.getPreferredSize();
			// Taller than it asks: before it is on a screen it lays out at 1x, and painted at 2x it may
			// take a line more. Only its width is under test.
			label.setSize(d.width, d.height * 2);
			int pad = 40, scale = 2;
			BufferedImage img = new BufferedImage((d.width + 2 * pad) * scale, d.height * 2 * scale, BufferedImage.TYPE_INT_RGB);
			Graphics2D g = img.createGraphics();
			g.setColor(BACKGROUND);
			g.fillRect(0, 0, img.getWidth(), img.getHeight());
			g.scale(scale, scale);
			g.translate(pad, 0);
			g.setClip(-pad, 0, d.width + 2 * pad, d.height * 2);
			label.paint(g);
			g.dispose();
			int minX = Integer.MAX_VALUE, maxX = -1;
			for (int y = 0; y < img.getHeight(); y++)
				for (int x = 0; x < img.getWidth(); x++)
					if ((img.getRGB(x, y) & 0xFFFFFF) != (BACKGROUND.getRGB() & 0xFFFFFF)) {
						minX = Math.min(minX, x);
						maxX = Math.max(maxX, x);
					}
			assertTrue(maxX > 0, "something was drawn");
			assertTrue(minX >= pad * scale, "text left of the label at " + size + "pt");
			assertTrue(maxX < (pad + d.width) * scale, "text right of the label at " + size + "pt");
		}
	}
}
