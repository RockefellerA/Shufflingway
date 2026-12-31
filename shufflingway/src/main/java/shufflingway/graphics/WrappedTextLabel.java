package shufflingway.graphics;

import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.font.FontRenderContext;
import java.awt.font.LineMetrics;
import java.awt.geom.AffineTransform;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.swing.JComponent;

import shufflingway.FontLoader;

/**
 * Text wrapped to a fixed width and centred line by line, laid out at the widths it is drawn at.
 *
 * <p>An HTML {@code JLabel} wraps its text with the font's widths at 1x and draws it at the
 * screen's scale, and on a Retina screen the two disagree. With whole-pixel metrics each glyph's
 * advance is rounded to a pixel at 1x but to a device pixel when drawn, half a point at 2x, so the
 * pixel font's 7.44-point advance is laid out as 7 and drawn as 7.5. A line laid out 352 points wide
 * is drawn 371 points wide, and centred in its row it runs off the label's right edge. Here every
 * line is broken and centred with the font render context of the screen it is drawn on, so no line
 * is drawn wider than the row it was given.
 *
 * <p>Characters the pixel font has no glyph for are drawn in its fallback
 * ({@link FontLoader#drawWithFallback}).
 */
public final class WrappedTextLabel extends JComponent {

	/** Left free on each side of a line: a glyph's ink can stand a pixel past its advance. */
	private static final int BEARING = 1;

	private final String text;
	private final Font font;
	private final Font fallback;
	private final int wrapWidth;

	/**
	 * @param fontSize  the size {@link FontLoader#loadPixelFont} takes, drawn at the whole point it
	 *                  rounds to, as the app's HTML-wrapped text is
	 * @param wrapWidth the width each line is broken to, in layout pixels; also the preferred width
	 */
	public WrappedTextLabel(String text, float fontSize, int wrapWidth) {
		this.text = text == null ? "" : text;
		Font pixel = FontLoader.loadPixelFont(fontSize);
		this.font = pixel.deriveFont((float) pixel.getSize());
		this.fallback = FontLoader.fallbackFont(fontSize);
		this.wrapWidth = wrapWidth;
		setOpaque(false);
		setFont(font);
	}

	/** The whole text, unbroken. */
	public String text() {
		return text;
	}

	@Override
	public Dimension getPreferredSize() {
		if (isPreferredSizeSet()) return super.getPreferredSize();
		Insets in = getInsets();
		FontRenderContext frc = layoutContext();
		int lines = wrap(text, font, fallback, wrapWidth - 2 * BEARING, frc).size();
		return new Dimension(in.left + wrapWidth + in.right,
				in.top + (int) Math.ceil(lines * lineHeight(frc)) + in.bottom);
	}

	@Override
	public Dimension getMinimumSize() {
		return isMinimumSizeSet() ? super.getMinimumSize() : getPreferredSize();
	}

	@Override
	public Dimension getMaximumSize() {
		return isMaximumSizeSet() ? super.getMaximumSize() : getPreferredSize();
	}

	@Override
	protected void paintComponent(Graphics g) {
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			applyTextHints(g2);
			g2.setColor(getForeground());
			FontRenderContext frc = g2.getFontRenderContext();
			Insets in = getInsets();
			int inner = getWidth() - in.left - in.right;
			LineMetrics lm = font.getLineMetrics("Ag", frc);
			float lineHeight = lineHeight(frc);
			float baseline = in.top + lm.getAscent();
			for (String line : wrap(text, font, fallback, Math.min(wrapWidth, inner) - 2 * BEARING, frc)) {
				float w = FontLoader.widthWithFallback(frc, line, font, fallback);
				FontLoader.drawWithFallback(g2, line, in.left + (inner - w) / 2f, baseline, font, fallback);
				baseline += lineHeight;
			}
		} finally {
			g2.dispose();
		}
	}

	/**
	 * {@code text} broken into lines no wider than {@code width} as {@code frc} draws them: whole
	 * words where they fit, a word too long for any line split where it must. Runs of whitespace
	 * read as one space, and a newline always breaks.
	 */
	static List<String> wrap(String text, Font font, Font fallback, float width, FontRenderContext frc) {
		List<String> lines = new ArrayList<>();
		for (String paragraph : text.split("\\R")) {
			StringBuilder line = new StringBuilder();
			for (String word : paragraph.trim().split("\\s+")) {
				if (word.isEmpty()) continue;
				String joined = line.length() == 0 ? word : line + " " + word;
				if (FontLoader.widthWithFallback(frc, joined, font, fallback) <= width) {
					line.setLength(0);
					line.append(joined);
					continue;
				}
				if (line.length() > 0) lines.add(line.toString());
				line.setLength(0);
				String rest = word;
				while (FontLoader.widthWithFallback(frc, rest, font, fallback) > width && rest.length() > 1) {
					int cut = rest.length() - 1;
					while (cut > 1 && FontLoader.widthWithFallback(frc, rest.substring(0, cut), font, fallback) > width) cut--;
					lines.add(rest.substring(0, cut));
					rest = rest.substring(cut);
				}
				line.append(rest);
			}
			if (line.length() > 0 || lines.isEmpty()) lines.add(line.toString());
		}
		return lines;
	}

	/** The height of one line, the taller of the two fonts where the text needs the fallback. */
	private float lineHeight(FontRenderContext frc) {
		float h = lineHeightOf(font, frc);
		if (!FontLoader.canDisplayAll(text)) h = Math.max(h, lineHeightOf(fallback, frc));
		return h;
	}

	private static float lineHeightOf(Font f, FontRenderContext frc) {
		LineMetrics lm = f.getLineMetrics("Ag", frc);
		return lm.getAscent() + lm.getDescent() + lm.getLeading();
	}

	private FontRenderContext layoutContext() {
		return layoutContext(getGraphicsConfiguration());
	}

	/**
	 * How the screen {@code gc} draws text: its scale, and the desktop's antialiasing, as
	 * {@link #applyTextHints} sets it. For no screen, {@code null}, at 1x.
	 */
	static FontRenderContext layoutContext(GraphicsConfiguration gc) {
		AffineTransform tx = gc != null ? gc.getDefaultTransform() : new AffineTransform();
		Object aa = desktopTextHints().get(RenderingHints.KEY_TEXT_ANTIALIASING);
		return new FontRenderContext(tx, aa != null ? aa : RenderingHints.VALUE_TEXT_ANTIALIAS_ON,
				RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
	}

	static void applyTextHints(Graphics2D g2) {
		Map<?, ?> hints = desktopTextHints();
		if (hints.isEmpty()) g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		else g2.addRenderingHints(hints);
		g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
	}

	/** The desktop's text rendering hints, which Swing draws its own text with; empty when it publishes none. */
	private static Map<?, ?> desktopTextHints() {
		Object hints = Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints");
		return hints instanceof Map<?, ?> m ? m : Map.of();
	}
}
