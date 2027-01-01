package shufflingway.graphics;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.RoundRectangle2D;

import javax.swing.JLabel;
import javax.swing.SwingConstants;

import shufflingway.ThemeColors;

/**
 * One format on the Deck Manager's Formats row. While the deck is legal in it, its letter is bold
 * and in the format's colour, on a rounded badge tinted to match; otherwise it is a dim letter with
 * nothing around it. The badge is flat, so that it reads as a status and not as a button.
 */
public class FormatIndicator extends JLabel {

	/** How far the badge's fill and outline are from the panel's background toward the format's colour. */
	private static final float FILL_TINT = 0.16f, OUTLINE_TINT = 0.6f;
	/** The diameter of the circle each corner of the badge is a quarter of. */
	private static final int CORNER = 10;

	private final Color legalColor;
	private boolean legal;

	/**
	 * @param text       the format's letter or two
	 * @param legalColor the format's colour, picked against a light background (see
	 *                   {@link ThemeColors#text})
	 */
	public FormatIndicator(String text, Color legalColor) {
		super(text, SwingConstants.CENTER);
		this.legalColor = legalColor;
	}

	/** Shows the badge for a legal deck, or takes it away. */
	public void setLegal(boolean legal) {
		this.legal = legal;
		repaint();
	}

	public boolean isLegal() {
		return legal;
	}

	/** Worked out on each call, so a theme switched with the window open recolours the letter. */
	@Override
	public Color getForeground() {
		return legal ? ThemeColors.text(legalColor) : ThemeColors.dimText();
	}

	/** Likewise from the theme's own label font. */
	@Override
	public Font getFont() {
		Font font = super.getFont();
		return font == null ? null : font.deriveFont(legal ? Font.BOLD : Font.PLAIN);
	}

	/** Room for the badge and the bold letter in either state, so the row does not shift between them. */
	@Override
	public Dimension getPreferredSize() {
		FontMetrics bold = getFontMetrics(getFont().deriveFont(Font.BOLD));
		int height = bold.getHeight() + 4;
		return new Dimension(Math.max(height + 6, bold.stringWidth(getText()) + 10), height);
	}

	@Override
	protected void paintComponent(Graphics g0) {
		if (legal) {
			Color color = getForeground();
			Graphics2D g = (Graphics2D) g0.create();
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			Shape badge = new RoundRectangle2D.Double(0.5, 0.5, getWidth() - 1, getHeight() - 1, CORNER, CORNER);
			g.setColor(ThemeColors.tint(color, FILL_TINT));
			g.fill(badge);
			g.setColor(ThemeColors.tint(color, OUTLINE_TINT));
			g.draw(badge);
			g.dispose();
		}
		super.paintComponent(g0);
	}
}
