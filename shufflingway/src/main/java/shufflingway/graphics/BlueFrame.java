package shufflingway.graphics;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;

import javax.swing.border.AbstractBorder;
import javax.swing.plaf.UIResource;

import shufflingway.UiScale;

/**
 * The frame round a window of a classic Final Fantasy menu: a silver line with rounded corners, going
 * to steel down its height, between a dark line outside it and another inside. The Classic Blue theme
 * puts it round scroll panes, titled groups and the parts of the side panel.
 *
 * <p>A {@code UIResource}, so a look-and-feel that installs it can also take it back.
 */
public final class BlueFrame extends AbstractBorder implements UIResource {

	private static final Color LINE_TOP    = new Color(0xe4, 0xe9, 0xee);
	private static final Color LINE_BOTTOM = new Color(0x8e, 0xa4, 0xbd);
	// The inner half of the line, a shade darker, which makes it look rounded rather than flat.
	private static final Color EDGE_TOP    = new Color(0xb9, 0xc5, 0xd2);
	private static final Color EDGE_BOTTOM = new Color(0x6a, 0x80, 0x9c);
	private static final Color OUTSIDE       = new Color(4, 9, 22, 150);
	private static final Color INSIDE_TOP    = new Color(0x10, 0x1e, 0x3e, 200);
	private static final Color INSIDE_BOTTOM = new Color(4, 9, 22, 220);

	/** One line's thickness. The frame is four: dark, two of silver, dark. */
	private static int line() {
		return Math.max(1, UiScale.scale(1));
	}

	@Override
	public Insets getBorderInsets(Component c, Insets insets) {
		int in = 4 * line() + 1;
		insets.set(in, in, in, in);
		return insets;
	}

	@Override
	public boolean isBorderOpaque() {
		return false;
	}

	@Override
	public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
		Graphics2D g2 = (Graphics2D) g.create();
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		g2.translate(x, y);
		float t = line();
		ring(g2, w, h, 0.5f * t, t,     OUTSIDE,    OUTSIDE);
		ring(g2, w, h, 3.5f * t, t,     INSIDE_TOP, INSIDE_BOTTOM);
		ring(g2, w, h, 2f   * t, 2 * t, LINE_TOP,   LINE_BOTTOM);
		ring(g2, w, h, 2.5f * t, t,     EDGE_TOP,   EDGE_BOTTOM);
		g2.dispose();
	}

	/** A rounded outline {@code thick} wide, its middle {@code in} from the edge, shaded top to bottom. */
	private static void ring(Graphics2D g, int w, int h, float in, float thick, Color top, Color bottom) {
		float arc = 14f * line() - 2 * in;
		g.setStroke(new BasicStroke(thick));
		g.setPaint(new GradientPaint(0, 0, top, 0, h, bottom));
		g.draw(new RoundRectangle2D.Float(in, in, w - 2 * in, h - 2 * in, arc, arc));
	}
}
