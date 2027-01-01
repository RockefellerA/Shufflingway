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
 * The frame round a window of a Final Fantasy menu: a pale line with rounded corners, going to steel
 * down its height, between a dark line outside it and another inside. The Classic Blue and Modern Blue
 * themes put it round scroll panes, titled groups and the parts of the side panel.
 *
 * <p>A {@code UIResource}, so a look-and-feel that installs it can also take it back.
 */
public final class BlueFrame extends AbstractBorder implements UIResource {

	/**
	 * A frame's colours, each pair from the top of the frame to the bottom. {@code edge} is the inner
	 * half of the line, a shade darker, which makes it look rounded rather than flat.
	 */
	private record Metal(Color lineTop, Color lineBottom, Color edgeTop, Color edgeBottom,
	                     Color outside, Color insideTop, Color insideBottom) {}

	/** White, under Classic Blue. */
	private static final Metal WHITE = new Metal(
			Color.WHITE,                 new Color(0x9f, 0xb8, 0xc0),
			new Color(0xd4, 0xda, 0xdc), new Color(0x7c, 0x96, 0x97),
			new Color(0, 0, 20, 150),
			new Color(0x20, 0x28, 0x50, 200), new Color(0, 0, 20, 220));

	/** Silver, under Modern Blue. */
	private static final Metal SILVER = new Metal(
			new Color(0xe4, 0xe9, 0xee), new Color(0x8e, 0xa4, 0xbd),
			new Color(0xb9, 0xc5, 0xd2), new Color(0x6a, 0x80, 0x9c),
			new Color(4, 9, 22, 150),
			new Color(0x10, 0x1e, 0x3e, 200), new Color(4, 9, 22, 220));

	/** One line's thickness. The frame is four: dark, two of the pale line, dark. */
	private static int line() {
		return Math.max(1, UiScale.scale(1));
	}

	/** The metal of the theme in use. */
	private static Metal metal() {
		return BlueShade.ofTheme() == BlueShade.MODERN ? SILVER : WHITE;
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
		Metal m = metal();
		ring(g2, w, h, 0.5f * t, t,     m.outside(),   m.outside());
		ring(g2, w, h, 3.5f * t, t,     m.insideTop(), m.insideBottom());
		ring(g2, w, h, 2f   * t, 2 * t, m.lineTop(),   m.lineBottom());
		ring(g2, w, h, 2.5f * t, t,     m.edgeTop(),   m.edgeBottom());
		g2.dispose();
	}

	/** A rounded outline {@code thick} wide, its middle {@code in} from the edge, shaded top to bottom. */
	private static void ring(Graphics2D g, int w, int h, float in, float thick, Color top, Color bottom) {
		float arc = 14f * line() - 2 * in;
		g.setStroke(new BasicStroke(thick));
		g.setPaint(new GradientPaint(0, 0, top, 0, h, bottom));
		g.draw(new RoundRectangle2D.Float(in, in, w - 2 * in, h - 2 * in, arc, arc));
	}

	/**
	 * The frame's line as an upright rail, {@link #WIDTH} across, for the divider beside the side panel:
	 * two columns of the pale line and one of its darker edge, lit from the left, between the same dark
	 * lines. It runs from one end of the component to the other, with nothing across either.
	 */
	public static final class Rail extends AbstractBorder {

		public static final int WIDTH = 5;

		@Override
		public Insets getBorderInsets(Component c, Insets insets) {
			insets.set(0, WIDTH, 0, 0);
			return insets;
		}

		@Override
		public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
			Graphics2D g2 = (Graphics2D) g.create();
			g2.translate(x, y);
			Metal m = metal();
			column(g2, 0, 1, h, m.outside(),   m.outside());
			column(g2, 1, 2, h, m.lineTop(),   m.lineBottom());
			column(g2, 3, 1, h, m.edgeTop(),   m.edgeBottom());
			column(g2, 4, 1, h, m.insideTop(), m.insideBottom());
			g2.dispose();
		}

		/** A column {@code w} wide from {@code x}, shaded top to bottom. */
		private static void column(Graphics2D g, int x, int w, int h, Color top, Color bottom) {
			g.setPaint(new GradientPaint(0, 0, top, 0, h, bottom));
			g.fillRect(x, 0, w, h);
		}
	}
}
