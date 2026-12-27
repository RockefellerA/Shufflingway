package shufflingway.graphics;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;

import javax.swing.Icon;

import shufflingway.ElementColor;

/** The crystal behind a card's cost, in the color of the card's Element. */
public class ElementCrystalIcon implements Icon {

	/** Light enough that the crystal of Dark shows on a dark ground. */
	private static final Color OUTLINE = new Color(0xe6, 0xe6, 0xea);
	private static final Color SHINE   = new Color(255, 255, 255, 70);

	private final ElementColor element;
	private final int width, height;

	/** @param height the crystal's height, in pixels; it is about two thirds as wide */
	public ElementCrystalIcon(ElementColor element, int height) {
		this.element = element;
		this.height  = height;
		this.width   = Math.round(height * 0.66f);
	}

	public ElementColor element() { return element; }

	@Override public int getIconWidth()  { return width; }
	@Override public int getIconHeight() { return height; }

	@Override
	public void paintIcon(Component c, Graphics g0, int x, int y) {
		Graphics2D g = (Graphics2D) g0.create();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		float line = Math.max(1f, height / 16f);
		// Inside its box by half the line, so that the outline is not cut off.
		g.translate(x + line / 2, y + line / 2);
		float w = width - line, h = height - line;
		g.setColor(element.color);
		g.fill(crystal(w, h, w));
		g.setColor(SHINE);
		g.fill(crystal(w, h, w / 2));
		g.setColor(OUTLINE);
		g.setStroke(new BasicStroke(line, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.draw(crystal(w, h, w));
		g.dispose();
	}

	/** An upright hexagon {@code w} by {@code h}, pointed at the top and bottom, up to {@code right} of its width. */
	private static Path2D crystal(float w, float h, float right) {
		float point = h * 0.24f;
		Path2D.Float p = new Path2D.Float();
		p.moveTo(w / 2, 0);
		if (right > w / 2) {
			p.lineTo(w, point);
			p.lineTo(w, h - point);
		}
		p.lineTo(w / 2, h);
		p.lineTo(0, h - point);
		p.lineTo(0, point);
		p.closePath();
		return p;
	}
}
