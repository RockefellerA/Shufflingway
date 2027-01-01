package shufflingway.graphics;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.MultipleGradientPaint.ColorSpaceType;
import java.awt.MultipleGradientPaint.CycleMethod;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayDeque;

import javax.swing.DefaultButtonModel;
import javax.swing.Timer;

import shufflingway.FontLoader;

/**
 * A player's Crystal count: an elongated upright hexagon (point-top, flat left/right sides) in the
 * player's colour, cut like a gem, with the count centred on the flat of it, on a raised face like the
 * bar's buttons beside it.
 * It is not a button to click: it never lights up, sinks or fires. Like theirs, its corners may be
 * rounded at one end, where it closes off the bar.
 *
 * <p>A change of count is shown with a soft flash, white for a Crystal gained and yellow for one
 * spent. The flash brightens and fades over {@link #FLASH_FRAMES}, and the number changes at its
 * brightest. A count set while a flash runs waits for it to finish, so each change gets a flash.
 */
public class CrystalDisplay extends BezelButton {
	public static final int CRYSTAL_H = 36;  // default height

	/** Frame interval of the flash, as the other animations use. */
	static final int FRAME_MS = 16;
	/** How long one flash lasts, rising and falling: 448 ms. */
	static final int FLASH_FRAMES = 28;
	/** The flash's brightest frame, where the number changes. */
	static final int APEX_FRAME = FLASH_FRAMES / 2;

	/** The flash for a count going up, and for one going down. */
	static final Color GAIN_FLASH  = new Color(255, 255, 255);
	static final Color SPEND_FLASH = new Color(255, 214, 80);
	/**
	 * How opaque each flash is over the hexagon at its brightest. The yellow is laid on thicker: a
	 * thin yellow over the ice-blue hexagon mixes to green, and over the fire-red one to orange.
	 */
	private static final float GAIN_WASH_ALPHA  = 0.55f;
	private static final float SPEND_WASH_ALPHA = 0.75f;
	/** How opaque the glow around the hexagon is at the flash's brightest. */
	private static final float GLOW_ALPHA = 0.45f;

	/** The clear space above the hexagon, and again below it, as a part of the badge's height. */
	private static final double GAP = 0.11;
	/** The hexagon's width to its height. */
	private static final double PROPORTION = 0.72;
	/** How wide the shaded edges are, as a part of the hexagon's width. */
	private static final double EDGE = 0.10;
	/** The least a wide count is shrunk to, to fit between the edges. Any smaller and it is hard to read. */
	private static final double SMALLEST_COUNT = 0.85;
	/**
	 * The point size below which the count is neither shrunk nor given a shadow, either of which would
	 * smudge it. In a badge that small it may lie over the shaded edges instead.
	 */
	private static final float SMALL_PRINT = 8f;

	/** The count drawn. While a flash is rising, it is still the count before the change. */
	private int shown;
	/** Counts set but not yet flashed in, oldest first. Each differs from the one before it. */
	private final ArrayDeque<Integer> queued = new ArrayDeque<>();
	/** The running flash: the count it brings in, its colour, and its frame, -1 when none runs. */
	private int flashTo;
	private Color flashColor = GAIN_FLASH;
	private int flashFrame = -1;
	private Timer frames;

	/** The hexagon's colour. Fixed, so the white count always reads against it. */
	private final Color color;

	public CrystalDisplay(int initial, Color color, Round round) {
		super("", round);
		this.shown = initial;
		this.color = color;
		// Left enabled, so it is drawn raised rather than dimmed, but with a model the mouse and
		// keyboard cannot arm, press or roll over.
		setModel(new DefaultButtonModel() {
			@Override public void setArmed(boolean b)    {}
			@Override public void setPressed(boolean b)  {}
			@Override public void setRollover(boolean b) {}
		});
		setFocusable(false);
		setPreferredSize(new Dimension(CardAnimation.CARD_W, CRYSTAL_H));
		setMinimumSize(new Dimension(CardAnimation.CARD_W, CRYSTAL_H));
		setMaximumSize(new Dimension(CardAnimation.CARD_W, CRYSTAL_H));
		setToolTipText("Crystals");
	}

	/**
	 * Shows {@code n}, flashing it in: white when it is more than the count before it, yellow when
	 * less. Setting the count it already shows or is about to show does nothing. Off screen there is
	 * nothing to see, so the number simply changes.
	 */
	public void setCount(int n) {
		if (n == latest()) return;
		if (!animates()) {
			cancelFlash();
			shown = n;
			repaint();
			return;
		}
		queued.add(n);
		if (flashFrame < 0) startNext();
	}

	/** Resets the count for a new game, at once and without a flash. */
	public void hardReset() {
		cancelFlash();
		shown = 0;
		repaint();
	}

	/** The count drawn right now: until a flash reaches its brightest, the count before the change. */
	int shownCount() {
		return shown;
	}

	/** The running flash's strength, from 0 to 1 at its brightest; 0 when none runs. */
	double flashLevel() {
		if (flashFrame < 0) return 0;
		double s = Math.sin(Math.PI * flashFrame / FLASH_FRAMES);
		return s * s;
	}

	/** The running flash's colour, or {@code null} when none runs. */
	Color flashColor() {
		return flashFrame < 0 ? null : flashColor;
	}

	/** Whether a change is animated: only when the badge is on screen. Overridden by tests. */
	boolean animates() {
		return isShowing();
	}

	/** Advances the running flash one frame, changing the number on its brightest frame. */
	void tick() {
		if (flashFrame < 0) return;
		flashFrame++;
		if (flashFrame == APEX_FRAME) shown = flashTo;
		if (flashFrame >= FLASH_FRAMES) startNext();
		repaint();
	}

	/** The last count set, whether or not it is drawn yet. */
	private int latest() {
		if (!queued.isEmpty()) return queued.peekLast();
		return flashFrame >= 0 ? flashTo : shown;
	}

	/** Starts the flash for the next queued count, or stops when there is none. */
	private void startNext() {
		if (queued.isEmpty()) {
			cancelFlash();
			return;
		}
		flashTo    = queued.pollFirst();
		flashColor = flashTo > shown ? GAIN_FLASH : SPEND_FLASH;
		flashFrame = 0;
		if (frames == null) {
			frames = new Timer(FRAME_MS, e -> tick());
			frames.start();
		}
		repaint();
	}

	private void cancelFlash() {
		queued.clear();
		flashFrame = -1;
		if (frames != null) {
			frames.stop();
			frames = null;
		}
	}

	@Override
	protected void paintComponent(Graphics g0) {
		super.paintComponent(g0);
		Graphics2D g = (Graphics2D) g0.create();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

		int cw = getWidth(), ch = getHeight();

		// A whole number of pixels clear on either side, so the hexagon is centred and its sides are sharp:
		// 20 x 28 in a 36px badge.
		double hxH = ch - 2 * Math.round(ch * GAP);
		double hxW = cw - 2 * Math.round((cw - hxH * PROPORTION) / 2);
		double edge = Math.max(1, Math.round(hxW * EDGE * 2) / 2.0);
		Rectangle2D bounds = new Rectangle2D.Double((cw - hxW) / 2, (ch - hxH) / 2, hxW, hxH);
		Point2D[] rim = hexagon(bounds, 0);

		double level = flashLevel();
		if (level > 0) paintGlow(g, cw / 2.0, ch / 2.0, hxW * 1.6, ch / 2.0, level);

		Color base = Bezel.mix(color, Color.BLACK, 0.15);
		paintGem(g, rim, hexagon(bounds, edge), base);
		if (level > 0) {
			float wash = flashColor == SPEND_FLASH ? SPEND_WASH_ALPHA : GAIN_WASH_ALPHA;
			g.setColor(withAlpha(flashColor, wash * level));
			g.fill(path(rim));
		}
		g.setColor(Bezel.mix(base, Color.BLACK, 0.45));
		g.setStroke(new BasicStroke(1f));
		g.draw(path(rim));
		paintCount(g, cw / 2.0, ch / 2.0, hxW - 2 * edge);

		g.dispose();
	}

	/**
	 * The hexagon as a cut gem: its flat face, {@code face}, and the six edges that slope from it to
	 * {@code rim}, each lit or shaded by how far it is turned to the light, which comes from the upper
	 * left as it does on a {@link Bezel}.
	 */
	private static void paintGem(Graphics2D g, Point2D[] rim, Point2D[] face, Color base) {
		g.setColor(base);
		g.fill(path(rim));   // under the edges, whose antialiased joins would let the badge show between them
		for (int i = 0; i < rim.length; i++) {
			int next = (i + 1) % rim.length;
			double dx = rim[next].getX() - rim[i].getX(), dy = rim[next].getY() - rim[i].getY();
			// The side faces (dy, -dx), and the light is at (-0.6, -0.8): 1 is turned full to it, -1 full away.
			double lit = (-0.6 * dy + 0.8 * dx) / Math.hypot(dx, dy);
			g.setColor(lit > 0 ? Bezel.mix(base, Color.WHITE, 0.55 * lit) : Bezel.mix(base, Color.BLACK, -0.45 * lit));
			g.fill(path(rim[i], rim[next], face[next], face[i]));
		}
		g.setPaint(new GradientPaint(0, (float) face[0].getY(), Bezel.mix(base, Color.WHITE, 0.06),
				0, (float) face[3].getY(), Bezel.mix(base, Color.BLACK, 0.12)));
		g.fill(path(face));
	}

	/**
	 * The count, its ink centred on {@code (cx, cy)}, shrunk a little if it is wider than {@code room},
	 * over a faint shadow that keeps it readable at the white flash's brightest.
	 */
	private void paintCount(Graphics2D g, double cx, double cy, double room) {
		String text = String.valueOf(shown);
		Font font = FontLoader.loadOverlayFont(10);
		boolean small = font.getSize2D() < SMALL_PRINT;
		Rectangle2D ink = font.createGlyphVector(g.getFontRenderContext(), text).getVisualBounds();
		if (!small && ink.getWidth() > room) {
			font = font.deriveFont((float) (font.getSize2D() * Math.max(SMALLEST_COUNT, room / ink.getWidth())));
			ink = font.createGlyphVector(g.getFontRenderContext(), text).getVisualBounds();
		}
		g.setFont(font);
		int x = (int) Math.round(cx - ink.getCenterX()), y = (int) Math.round(cy - ink.getCenterY());
		if (!small) {
			g.setColor(new Color(0, 0, 0, 110));
			g.drawString(text, x + 1, y + 1);
		}
		g.setColor(Color.WHITE);
		g.drawString(text, x, y);
	}

	/**
	 * The corners of an upright hexagon filling {@code b}, clockwise from its top point, each side moved
	 * in by {@code in}.
	 */
	private static Point2D[] hexagon(Rectangle2D b, double in) {
		double half = b.getWidth() / 2, shoulder = b.getHeight() / 5;
		double slope = Math.hypot(half, shoulder);
		double left = b.getMinX() + in, right = b.getMaxX() - in, cx = b.getCenterX();
		// Moving a sloping side in by a distance lowers it by more than that, the steeper the more.
		double tip  = in * slope / half;
		double side = shoulder + in * (slope - shoulder) / half;
		return new Point2D[] {
				new Point2D.Double(cx,    b.getMinY() + tip),
				new Point2D.Double(right, b.getMinY() + side),
				new Point2D.Double(right, b.getMaxY() - side),
				new Point2D.Double(cx,    b.getMaxY() - tip),
				new Point2D.Double(left,  b.getMaxY() - side),
				new Point2D.Double(left,  b.getMinY() + side) };
	}

	private static Shape path(Point2D... corners) {
		Path2D.Double p = new Path2D.Double();
		p.moveTo(corners[0].getX(), corners[0].getY());
		for (int i = 1; i < corners.length; i++) p.lineTo(corners[i].getX(), corners[i].getY());
		p.closePath();
		return p;
	}

	/**
	 * The flash's light around the hexagon: an elliptical glow centred on it, {@code rx} by
	 * {@code ry}, fading to nothing at its rim. Its height is the badge's own, so it is never cut
	 * off by the badge's edge, and it stays within the badge's rounded corners.
	 */
	private void paintGlow(Graphics2D g, double cx, double cy, double rx, double ry, double level) {
		AffineTransform toEllipse = new AffineTransform(rx, 0, 0, ry, cx, cy);
		float a = (float) (GLOW_ALPHA * level);
		g.setPaint(new RadialGradientPaint(new Point2D.Double(0, 0), 1f, new Point2D.Double(0, 0),
				new float[] { 0f, 0.45f, 1f },
				new Color[] { withAlpha(flashColor, a), withAlpha(flashColor, a * 0.45f), withAlpha(flashColor, 0f) },
				CycleMethod.NO_CYCLE, ColorSpaceType.SRGB, toEllipse));
		g.fill(silhouette());
	}

	private static Color withAlpha(Color c, double alpha) {
		int a = (int) Math.round(Math.max(0, Math.min(1, alpha)) * 255);
		return new Color(c.getRed(), c.getGreen(), c.getBlue(), a);
	}
}
