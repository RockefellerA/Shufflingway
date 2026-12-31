package shufflingway.graphics;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;

import org.junit.jupiter.api.Test;

import shufflingway.FontLoader;

/** The caption under a card: whole on one line if it fits, on a second if not. Nothing here is shown on screen. */
class CardCaptionTest {

	private static final String SHORT = "Rydia";
	private static final List<String> LONG = List.of("Springserpent General Mihli Aliapoh",
			"Skyserpent General Rughadjeen", "The Scions of the Seventh Dawn", "Black Tortoise l'Cie Gilgamesh");

	@Test
	void aShortNameStaysOnOneLine() {
		CardCaption caption = new CardCaption(SHORT);
		assertEquals(List.of(SHORT), caption.lines());
		assertEquals(new Dimension(CardAnimation.CARD_W, CardCaption.STRIP), caption.getPreferredSize());
	}

	@Test
	void aLongNameKeepsEveryWordOnLinesThatFit() {
		for (String name : LONG) {
			CardCaption caption = new CardCaption(name);
			assertEquals(name, String.join(" ", caption.lines()));
			assertEquals(name, caption.getText(), "the text itself is unbroken");
			for (String line : caption.lines()) assertTrue(widthOf(line, caption) <= CardAnimation.CARD_W, line);
		}
		CardCaption longest = new CardCaption(LONG.get(0));
		assertEquals(2, longest.lines().size());
		assertEquals(CardAnimation.CARD_W, longest.getPreferredSize().width, "taller, not wider");
		assertTrue(longest.getPreferredSize().height > CardCaption.STRIP);
	}

	/** Never "(cost" on one line and "5)" on the next. */
	@Test
	void whatTheDialogAddsIsKeptOnOneLine() {
		StringBuilder name = new StringBuilder("M");
		for (int i = 0; i < 40; i++) {
			for (String tag : List.of("(cost 10)", "[Any Element]", "- LB 3")) {
				List<String> lines = new CardCaption(name + " " + tag).lines();
				assertTrue(lines.get(lines.size() - 1).endsWith(tag), () -> "" + lines);
			}
			name.append(i % 6 == 5 ? ' ' : 'n');
		}
	}

	@Test
	void levelledCaptionsAreAsTallAsTheTallest() {
		CardCaption two = new CardCaption(LONG.get(0)), one = new CardCaption(SHORT);
		int extra = CardCaption.level(List.of(two, one));
		assertEquals(two.extraHeight(), extra);
		assertEquals(CardCaption.STRIP + extra, two.getPreferredSize().height);
		assertEquals(two.getPreferredSize(), one.getPreferredSize());
		assertEquals(extra, CardCaption.level(List.of(two, one)), "levelling again changes nothing");
		assertEquals(two.getPreferredSize(), one.getPreferredSize());
		assertEquals(0, CardCaption.level(List.of(new CardCaption(SHORT), new CardCaption("Odin"))));
	}

	@Test
	void aLevelledShortNameIsDrawnWhereItWouldBeAlone() {
		int[] alone = strip(new CardCaption(SHORT));
		CardCaption levelled = new CardCaption(SHORT);
		CardCaption.level(List.of(levelled, new CardCaption(LONG.get(0))));
		assertArrayEquals(alone, strip(levelled));
	}

	@Test
	void bothLinesAreDrawnInsideTheCaption() {
		CardCaption caption = new CardCaption("Gypsy Jugglers of the Quay, Jumping Quickly");
		caption.setSize(caption.getPreferredSize());
		int pad = 20, w = caption.getWidth(), h = caption.getHeight();
		BufferedImage img = new BufferedImage(w + 2 * pad, h + 2 * pad, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = img.createGraphics();
		g.setColor(Color.WHITE);
		g.fillRect(0, 0, img.getWidth(), img.getHeight());
		g.translate(pad, pad);
		caption.setForeground(Color.BLACK);
		caption.paintComponent(g);
		g.dispose();
		boolean second = false;
		for (int y = 0; y < img.getHeight(); y++)
			for (int x = 0; x < img.getWidth(); x++) {
				if ((img.getRGB(x, y) & 0xFFFFFF) == 0xFFFFFF) continue;
				assertTrue(x >= pad && x < pad + w && y >= pad && y < pad + h, "ink at " + (x - pad) + "," + (y - pad));
				second |= y >= pad + CardCaption.STRIP;
			}
		assertTrue(second, "the second line is there");
	}

	private static float widthOf(String line, CardCaption caption) {
		return caption.getFontMetrics(FontLoader.loadPixelFont(CardCaption.SIZE)).stringWidth(line);
	}

	/** The pixels of the first line's strip. */
	private static int[] strip(CardCaption caption) {
		caption.setSize(caption.getPreferredSize());
		BufferedImage img = new BufferedImage(caption.getWidth(), caption.getHeight(), BufferedImage.TYPE_INT_RGB);
		Graphics2D g = img.createGraphics();
		caption.paint(g);
		g.dispose();
		return img.getRGB(0, 0, caption.getWidth(), CardCaption.STRIP, null, 0, caption.getWidth());
	}
}
