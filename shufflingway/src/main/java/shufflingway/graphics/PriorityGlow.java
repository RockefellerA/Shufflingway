package shufflingway.graphics;

import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.LinearGradientPaint;
import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import shufflingway.Theme;

/**
 * A faint glow beside the board's centre line that shows who holds priority: red above the line,
 * on the opponent's side, while they hold it; blue below it, on yours, while you do.
 *
 * <p>Painted by every panel the glow crosses ({@link #addPainter}), each calling {@link #paint}
 * from its own {@code paintComponent} — so it lies behind that panel's contents and never tints a
 * card. More than one panel is needed because two meet at the line on each side: the board strip
 * that touches it, which shrinks to nothing as the zones grow, and the zone backdrop beyond.
 * Each paints the slice of the glow that falls inside it.
 *
 * <p>A change of priority fades over {@link #FADE_MS} rather than switching, so a hand-off that
 * comes straight back — the CPU passing — reads as a flicker of colour, not a flash.
 *
 * <p>A faint blue is lost on a blue board, so on one your glow is cyan or sky blue, and both are
 * stronger. The ground at the line is blue beside a field of either {@link BlueShade}, and under the
 * themes of those blues, which every other field fades into there.
 */
public final class PriorityGlow {

	/** The two sides' colours on one kind of ground, and their opacity at the line itself, fading to nothing {@link #depth} away. */
	private record Glow(Color opponent, Color you, float peak) {}

	private static final Glow PLAIN           = new Glow(new Color(225, 55, 55), new Color(60, 125, 235), 0.20f);
	private static final Glow ON_CLASSIC_BLUE = new Glow(new Color(255, 60, 70), new Color(0, 223, 222),  0.38f);
	private static final Glow ON_MODERN_BLUE  = new Glow(new Color(255, 60, 70), new Color(40, 180, 240), 0.34f);

	/** The glow beside a field of {@code field}'s blue, or for {@code null} one of no blue, which fades into the theme's. */
	private static Glow beside(BlueShade field) {
		return switch (field != null ? field : Theme.current().blue()) {
			case null    -> PLAIN;
			case CLASSIC -> ON_CLASSIC_BLUE;
			case MODERN  -> ON_MODERN_BLUE;
		};
	}

	/** Where the fade stands, as a fraction of the peak, a third of the way out: a glow, not a stripe. */
	private static final float[] FALLOFF_AT = { 0f, 0.33f, 1f };
	private static final float[] FALLOFF    = { 1f, 0.40f, 0f };

	private static final int FADE_MS = 200;

	private final int depth;
	private final List<JComponent> painters = new ArrayList<>();
	private final Timer fader;
	private JComponent line;
	private BooleanSupplier shown = () -> true;

	private boolean youHavePriority = true;
	/** How strongly each side glows now, 0 to 1 — moving towards the side that holds priority. */
	private float yours = 1f, theirs = 0f;
	private long fadeStart;
	private float yoursFrom, theirsFrom;

	/** @param depth how far, in pixels, the glow reaches from the line into each side */
	public PriorityGlow(int depth) {
		this.depth = depth;
		fader = new Timer(15, e -> step());
	}

	private BlueShade yourFieldBlue, theirFieldBlue;

	/** The blue of one side's field, yours or the opponent's, or {@code null} for a field of no blue. */
	public void setFieldBlue(boolean yours, BlueShade blue) {
		if (yours) yourFieldBlue = blue; else theirFieldBlue = blue;
		repaintBand();
	}

	/** The centre line the glow lies against. */
	public void setLine(JComponent line) {
		this.line = line;
	}

	/** A panel the glow may cross: it calls {@link #paint} first thing in its {@code paintComponent}. */
	public void addPainter(JComponent panel) {
		painters.add(panel);
	}

	/** When the glow shows at all — while a game is in progress, not over an empty board. */
	public void setShown(BooleanSupplier shown) {
		this.shown = shown;
		repaintBand();
	}

	/** Who holds priority now: you ({@code true}) or your opponent. */
	public void setYouHavePriority(boolean you) {
		if (you == youHavePriority && !fader.isRunning()) {
			repaintBand();   // a game starting: the glow appears without anything having changed
			return;
		}
		youHavePriority = you;
		yoursFrom  = yours;
		theirsFrom = theirs;
		fadeStart  = System.currentTimeMillis();
		if (!fader.isRunning()) fader.start();
	}

	private void step() {
		float t = Math.min(1f, (System.currentTimeMillis() - fadeStart) / (float) FADE_MS);
		yours  = yoursFrom  + ((youHavePriority ? 1f : 0f) - yoursFrom)  * t;
		theirs = theirsFrom + ((youHavePriority ? 0f : 1f) - theirsFrom) * t;
		if (t >= 1f) fader.stop();
		repaintBand();
	}

	/** Repaints only the strip the glow can occupy, in each painter. */
	private void repaintBand() {
		if (line == null) return;
		for (JComponent p : painters) {
			Point top = SwingUtilities.convertPoint(line, 0, 0, p);
			int y0 = top.y - depth, y1 = top.y + line.getHeight() + depth;
			if (y1 >= 0 && y0 <= p.getHeight()) p.repaint(0, y0, p.getWidth(), y1 - y0);
		}
	}

	/** Paints the part of the glow that falls inside {@code panel}, which is one of the {@link #addPainter painters}. */
	public void paint(JComponent panel, Graphics g) {
		if (line == null || line.getParent() == null || !shown.getAsBoolean()) return;
		Point top = SwingUtilities.convertPoint(line, 0, 0, panel);
		int above = top.y, below = top.y + line.getHeight();
		if (below + depth < 0 || above - depth > panel.getHeight()) return;
		Graphics2D g2 = (Graphics2D) g.create();
		Glow their = beside(theirFieldBlue), your = beside(yourFieldBlue);
		band(g2, panel.getWidth(), above, above - depth, their.opponent(), theirs * their.peak());
		band(g2, panel.getWidth(), below, below + depth, your.you(), yours * your.peak());
		g2.dispose();
	}

	/** A band from {@code edge}, where its opacity is {@code peak}, fading out ({@link #FALLOFF}) by {@code far}. */
	private static void band(Graphics2D g2, int width, int edge, int far, Color c, float peak) {
		if (peak <= 0.002f || edge == far) return;
		Color[] stops = new Color[FALLOFF.length];
		for (int i = 0; i < stops.length; i++)
			stops[i] = new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.round(255 * peak * FALLOFF[i]));
		g2.setPaint(new LinearGradientPaint(0, edge, 0, far, FALLOFF_AT, stops));
		g2.fillRect(0, Math.min(edge, far), width, Math.abs(far - edge));
	}
}
