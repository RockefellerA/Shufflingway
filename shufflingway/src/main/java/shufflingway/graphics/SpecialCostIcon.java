package shufflingway.graphics;

import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Rectangle2D;

import javax.swing.Icon;

/** The 《S》 of a Special ability's cost as cards print it: a red S on a white square. */
public class SpecialCostIcon implements Icon {

	/** How much of the square's height the letter takes up. */
	private static final double LETTER = 0.78;

	private final int size;

	/** @param size the square's side, in pixels */
	public SpecialCostIcon(int size) { this.size = size; }

	@Override public int getIconWidth()  { return size; }
	@Override public int getIconHeight() { return size; }

	@Override
	public void paintIcon(Component c, Graphics g0, int x, int y) {
		Graphics2D g = (Graphics2D) g0.create();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setColor(Color.WHITE);
		g.fillRect(x, y, size, size);
		Shape letter = new Font(Font.SANS_SERIF, Font.BOLD, 100).createGlyphVector(g.getFontRenderContext(), "S").getOutline();
		Rectangle2D b = letter.getBounds2D();
		double scale = size * LETTER / b.getHeight();
		// Centred by the letter's own outline, not its font metrics: an S has no descender.
		g.translate(x + size / 2.0, y + size / 2.0);
		g.scale(scale, scale);
		g.translate(-b.getCenterX(), -b.getCenterY());
		g.setColor(ActionButton.SPECIAL_RED);
		g.fill(letter);
		g.dispose();
	}
}
