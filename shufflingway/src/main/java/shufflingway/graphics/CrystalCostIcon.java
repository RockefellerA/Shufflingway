package shufflingway.graphics;

import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;

import javax.swing.Icon;

/** The 《C》 of a card's text, a Crystal gained or paid, as {@link ActionButton#drawCrystalIcon} draws it. */
public class CrystalCostIcon implements Icon {

	/** How much of the box {@link ActionButton#drawCrystalIcon} is given its glyph fills. */
	private static final float FILLED = 15 / 24f;

	private final int size;

	/** @param size the side of the square the Crystal fills, in pixels */
	public CrystalCostIcon(int size) { this.size = size; }

	@Override public int getIconWidth()  { return size; }
	@Override public int getIconHeight() { return size; }

	@Override
	public void paintIcon(Component c, Graphics g, int x, int y) {
		float box = size / FILLED, margin = (box - size) / 2;
		ActionButton.drawCrystalIcon((Graphics2D) g, x - margin, y - margin, box);
	}
}
