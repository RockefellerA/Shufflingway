package shufflingway.tutorial;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import javax.swing.JComponent;
import javax.swing.JLayeredPane;
import javax.swing.JRootPane;
import javax.swing.SwingUtilities;

import shufflingway.UiScale;
import shufflingway.graphics.HoverThrough;

/**
 * Lies over a window and coaches the player through it: dims it, leaves one thing lit, points an arrow
 * at that thing from the coach's dialog, and takes every click that is not on it.
 *
 * <p>It goes on the window's layered pane, above the board and below popup menus and flying cards. It
 * covers the content and the menu bar but not a title bar the look and feel draws there, so the window
 * can still be moved and closed.
 *
 * <h2>Pointing</h2>
 * A {@link Target} is a component and a shape inside it, so a card in the fan or lying dull in its slot
 * is outlined as it is drawn rather than by its box. Where that comes out in the window is asked again
 * at every {@link #refresh}, so nothing has to say that a card rose, a row closed up or the window was
 * resized. No coordinate is stored, and so none depends on the resolution.
 *
 * <h2>Two windows</h2>
 * A modal dialog stands above the board's overlay and disables it. Another overlay on the dialog, given
 * the same target and told where the coach's dialog is ({@link #setDialogElsewhere}), draws the part of
 * the arrow the first cannot reach.
 */
final class CoachOverlay extends JComponent {

	static final Color GOLD = new Color(255, 214, 92);

	private static final Color DIM          = new Color(0, 0, 0, 105);
	private static final Color ARROW_LIGHT  = new Color(255, 236, 150);
	private static final Color ARROW_DARK   = new Color(226, 150, 24);
	private static final Color ARROW_EDGE   = new Color(20, 16, 8);
	private static final Color ARROW_SHEEN  = new Color(255, 246, 205);
	private static final Color ARROW_SHADOW = new Color(0, 0, 0, 110);

	/** The part of {@code component} that {@code shape} covers, in the component's own coordinates. */
	public record Target(JComponent component, Supplier<Shape> shape) {

		public static Target whole(JComponent component) {
			return new Target(component, () -> new Rectangle(0, 0, component.getWidth(), component.getHeight()));
		}

		/**
		 * The part of this that shows in {@code in}, in its coordinates; {@code null} when none does. A card
		 * in the fan runs off the bottom of the window. {@code in} may be in another window.
		 */
		Area lyingIn(JComponent in) {
			Shape s = shape.get();
			if (s == null) return null;
			Point o = SwingUtilities.convertPoint(component, 0, 0, in);
			Area a = new Area(AffineTransform.getTranslateInstance(o.x, o.y).createTransformedShape(s));
			a.intersect(new Area(new Rectangle(0, 0, in.getWidth(), in.getHeight())));
			return a.isEmpty() ? null : a;
		}

		/** The box around the part of this that shows in {@code in}, or {@code null} when none does. */
		public Rectangle boundsIn(JComponent in) {
			Area a = lyingIn(in);
			return a == null ? null : a.getBounds();
		}

		/** The point of this the arrow aims at in {@code in}, or {@code null} when none of it shows there. */
		public Point2D aimIn(JComponent in) {
			Area a = lyingIn(in);
			return a == null ? null : inside(a);
		}
	}

	private final JRootPane    window;
	private final HoverThrough hover;

	private Supplier<Target> target = () -> null;
	private boolean targetTakesClicks;
	private boolean dimming = true;
	private JComponent dialog;
	private Supplier<Rectangle> dialogBounds = () -> dialog == null || !dialog.isVisible() ? null : dialog.getBounds();

	// Worked out by refresh() and only drawn by the paint.
	private Area      covered = new Area();
	private Area      hole;
	private Rectangle from;
	private Shape     dimmed, ring, arrow;

	/** An overlay for {@code window}, put on it here; {@link #uninstall} takes it off again. */
	public CoachOverlay(JRootPane window) {
		this.window = window;
		setOpaque(false);
		setLayout(null);
		hover = HoverThrough.install(this, window.getContentPane());
		JLayeredPane lp = window.getLayeredPane();
		setBounds(0, 0, lp.getWidth(), lp.getHeight());
		lp.add(this, JLayeredPane.MODAL_LAYER);
	}

	public void uninstall() {
		Container p = getParent();
		if (p == null) return;
		hover.forget();
		p.remove(this);
		p.repaint();
	}

	/**
	 * Lights and points at {@code target}, which is asked for again at each {@link #refresh}; it may
	 * answer {@code null}. The player can click it only if {@code takesClicks}.
	 */
	public void setTarget(Supplier<Target> target, boolean takesClicks) {
		this.target = target;
		targetTakesClicks = takesClicks;
	}

	/** Whether the window is dimmed around the target. Clicks are stopped either way. */
	public void setDimming(boolean dimming) {
		this.dimming = dimming;
		repaint();
	}

	/** Shows {@code dialog} in place of the one shown now; {@code null} shows none. {@link #placeDialog} puts it somewhere. */
	public void setDialog(JComponent dialog) {
		if (this.dialog != null) remove(this.dialog);
		this.dialog = dialog;
		if (dialog != null) {
			add(dialog, 0);
			dialog.setSize(dialog.getPreferredSize());
		}
	}

	/** Draws the arrow from where the coach's dialog lies in another window, in this overlay's coordinates. */
	public void setDialogElsewhere(Supplier<Rectangle> bounds) { dialogBounds = bounds; }

	/**
	 * Puts the dialog on {@code board}, as near {@code near} as it can be while clear of the target and
	 * of {@code avoid}, and of {@code cards} too if there is any such place. All are in this overlay's
	 * coordinates.
	 */
	public void placeDialog(Rectangle board, Point near, List<Rectangle> avoid, List<Rectangle> cards) {
		if (dialog == null) return;
		Dimension d = dialog.getPreferredSize();
		Target t = target.get();
		Area lies = t == null ? null : t.lyingIn(this);
		List<Rectangle> all = new ArrayList<>(avoid);
		all.addAll(cards);
		int forArrow = UiScale.scale(60), touching = UiScale.scale(12);
		Rectangle best = nearestClear(board, d, near, lies, all, forArrow);
		if (best == null) best = nearestClear(board, d, near, lies, avoid, forArrow);
		if (best == null) best = nearestClear(board, d, near, lies, avoid, touching);
		if (best == null) best = new Rectangle(near.x - d.width / 2, near.y - d.height / 2, d.width, d.height);
		dialog.setBounds(best);
		dialog.validate();
	}

	private static Rectangle nearestClear(Rectangle board, Dimension d, Point near, Area target,
			List<Rectangle> avoid, int room) {
		int step = Math.max(4, UiScale.scale(16));
		Rectangle best = null;
		double bestAway = Double.MAX_VALUE;
		int x0 = near.x - d.width / 2, y0 = near.y - d.height / 2;
		for (int dx = -(board.width / step); dx <= board.width / step; dx++) {
			for (int dy = -(board.height / step); dy <= board.height / step; dy++) {
				double away = (double) dx * dx + (double) dy * dy;
				if (away >= bestAway) continue;
				Rectangle at = new Rectangle(x0 + dx * step, y0 + dy * step, d.width, d.height);
				if (!board.contains(at) || avoid.stream().anyMatch(at::intersects)) continue;
				Rectangle clear = new Rectangle(at);
				clear.grow(room, room);
				if (target != null && target.intersects(clear)) continue;
				best = at;
				bestAway = away;
			}
		}
		return best;
	}

	/** Finds the target again and redraws if it, the dialog or the window has moved. */
	public void refresh() {
		Container p = getParent();
		if (p != null && (getWidth() != p.getWidth() || getHeight() != p.getHeight())) {
			setBounds(0, 0, p.getWidth(), p.getHeight());
			dimmed = null;
		}
		Target t = target.get();
		Area now = t == null ? null : t.lyingIn(this);
		Rectangle dialogAt = dialogBounds.get();
		Area covers = covered();
		boolean same = dimmed != null && covers.equals(covered) && Objects.equals(dialogAt, from)
				&& (now == null ? hole == null : hole != null && now.equals(hole));
		if (same) return;
		covered = covers;
		hole = now;
		from = dialogAt;
		Area dim = new Area(covered);
		ring = null;
		if (hole != null) {
			Area around = new Area(stroke(8f).createStrokedShape(hole));
			around.add(hole);
			dim.subtract(around);
			ring = around;
		}
		dimmed = dim;
		arrow = hole == null || from == null ? null : arrow(from, hole);
		repaint();
	}

	/** The window's content and its menu bar, in this overlay's coordinates. */
	private Area covered() {
		Area a = new Area();
		for (Component c : new Component[] { window.getContentPane(), window.getJMenuBar() })
			if (c != null && c.isVisible())
				a.add(new Area(SwingUtilities.convertRectangle(c.getParent(), c.getBounds(), this)));
		return a;
	}

	/** Only the lit target lets a click past, and only while it takes them; the overlay's own dialogs keep theirs. */
	@Override
	public boolean contains(int x, int y) {
		if (!super.contains(x, y)) return false;
		for (Component c : getComponents())
			if (c.isVisible() && c.getBounds().contains(x, y)) return true;
		return covered.contains(x, y) && !(targetTakesClicks && hole != null && hole.contains(x, y));
	}

	@Override
	protected void paintComponent(Graphics g0) {
		if (dimmed == null) return;
		Graphics2D g = (Graphics2D) g0.create();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		if (dimming) {
			g.setColor(DIM);
			g.fill(dimmed);
		}
		if (ring != null) {
			g.setStroke(stroke(3f));
			g.setColor(GOLD);
			g.draw(ring);
		}
		if (arrow != null) paintArrow(g, arrow);
		g.dispose();
	}

	private static BasicStroke stroke(float width) {
		return new BasicStroke(UiScale.scale(width), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
	}

	// -----------------------------------------------------------------------------------------
	// The arrow
	// -----------------------------------------------------------------------------------------

	/** An arrow from the edge of {@code dialog} to just short of {@code hole}, or {@code null} when they are too close for one. */
	static Shape arrow(Rectangle dialog, Area hole) {
		Point2D aim = inside(hole);
		double sx = dialog.getCenterX(), sy = dialog.getCenterY();
		double len = aim.distance(sx, sy);
		if (len == 0) return null;
		double ux = (aim.getX() - sx) / len, uy = (aim.getY() - sy) / len;
		double tip = tipDistance(sx, sy, ux, uy, len, hole) - UiScale.scale(8f);
		double tail = Math.min(ux == 0 ? Double.MAX_VALUE : dialog.width  / 2.0 / Math.abs(ux),
		                       uy == 0 ? Double.MAX_VALUE : dialog.height / 2.0 / Math.abs(uy)) + UiScale.scale(4f);
		double span = tip - tail;
		if (span < UiScale.scale(14f)) return null;

		double w = UiScale.scale(9f), headW = UiScale.scale(19f), headL = Math.min(UiScale.scale(30f), span * .7);
		Path2D p = new Path2D.Double();
		p.moveTo(0, -w * .45);
		p.lineTo(span - headL, -w);
		p.lineTo(span - headL, -headW);
		p.lineTo(span, 0);
		p.lineTo(span - headL, headW);
		p.lineTo(span - headL, w);
		p.lineTo(0, w * .45);
		p.closePath();
		AffineTransform at = AffineTransform.getTranslateInstance(sx + ux * tail, sy + uy * tail);
		at.rotate(ux, uy);
		return at.createTransformedShape(p);
	}

	/** How far along the ray from ({@code sx}, {@code sy}) the shape itself begins, which for a turned card is not its box. */
	private static double tipDistance(double sx, double sy, double ux, double uy, double len, Area hole) {
		double at = 0;
		while (at < len && !hole.contains(sx + ux * at, sy + uy * at)) at += 0.5;
		return at;
	}

	/** The point of {@code a} nearest the middle of its bounds, which for a half-covered card is not in it. */
	static Point2D inside(Area a) {
		Rectangle2D r = a.getBounds2D();
		Point2D mid = new Point2D.Double(r.getCenterX(), r.getCenterY()), best = mid;
		if (a.contains(mid)) return mid;
		double nearest = Double.MAX_VALUE;
		int grid = 24;
		for (int i = 1; i < grid; i++) {
			for (int j = 1; j < grid; j++) {
				Point2D p = new Point2D.Double(r.getX() + r.getWidth() * i / grid, r.getY() + r.getHeight() * j / grid);
				double d = p.distanceSq(mid);
				if (d < nearest && a.contains(p)) { nearest = d; best = p; }
			}
		}
		return best;
	}

	private static void paintArrow(Graphics2D g, Shape arrow) {
		int dx = UiScale.scale(3), dy = UiScale.scale(4);
		g.translate(dx, dy);
		g.setColor(ARROW_SHADOW);
		g.fill(arrow);
		g.translate(-dx, -dy);
		Rectangle2D r = arrow.getBounds2D();
		g.setPaint(new GradientPaint(0, (float) r.getMinY(), ARROW_LIGHT, 0, (float) r.getMaxY() + 1, ARROW_DARK));
		g.fill(arrow);
		g.setStroke(stroke(4f));
		g.setColor(ARROW_EDGE);
		g.draw(arrow);
		g.setStroke(stroke(1.6f));
		g.setColor(ARROW_SHEEN);
		g.draw(arrow);
	}
}
