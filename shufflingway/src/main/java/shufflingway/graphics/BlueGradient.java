package shufflingway.graphics;

import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.TexturePaint;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SplittableRandom;

import javax.swing.JRootPane;
import javax.swing.SwingUtilities;

/**
 * The blue of a classic Final Fantasy menu, softened to a navy that is easy to look at for long: a
 * little azure along the top of the window, going down to nearly black. The Classic Blue theme fills
 * its panels with it ({@link BlueUi}), and the Classic Blue field ({@link BoardTexture#BLUE}) its
 * half of the board.
 *
 * <p>There is one gradient to a window. Each component paints the slice of it that it lies over, so
 * panels side by side or one inside another join without a seam.
 *
 * <p>A screen has too few shades of blue to go round: drawn plainly, each would fill a band of up to
 * eleven rows, and the eye picks out the steps between them. So the colour of every pixel is worked
 * out to a fraction of a shade and rounded up or down at random, in proportion to the fraction. Each
 * row averages out to its exact colour, and no band has an edge to see.
 *
 * <p>The tiles are touched only from painting, so only from the event thread.
 */
public final class BlueGradient {

	private BlueGradient() {}

	/** An empty Damage Zone tile on a Classic Blue field. */
	public static final Color TILE_FACE = new Color(0x27, 0x47, 0x7c);

	// Red, green and blue each run straight from TOP to BOTTOM over the whole height, with GLOW added
	// along the top edge, which falls to about a third every GLOW_REACH of the height.
	private static final double[] TOP    = { 0x21, 0x44, 0x7f };
	private static final double[] BOTTOM = { 0x10, 0x1d, 0x43 };
	private static final double[] GLOW   = { 0x00, 0x14, 0x30 };
	private static final double GLOW_REACH = 0.08;

	// A well is the gradient drawn WELL of the way toward WELL_BLUE.
	private static final double WELL = 0.42;
	private static final double[] WELL_BLUE = { 0x0a, 0x14, 0x33 };

	/** Red, green and blue at {@code t} of the way down, 0 to 1, unrounded. */
	static double[] at(double t, boolean well) {
		double glow = Math.exp(-t / GLOW_REACH);
		double[] c = new double[3];
		for (int i = 0; i < 3; i++) {
			c[i] = TOP[i] + (BOTTOM[i] - TOP[i]) * t + GLOW[i] * glow;
			if (well) c[i] += (WELL_BLUE[i] - c[i]) * WELL;
		}
		return c;
	}

	/** Fills {@code c} with the slice of its window's gradient that it lies over. */
	public static void paint(Graphics g, Component c) {
		paint(g, c, false);
	}

	/**
	 * As {@link #paint}, in the deeper blue that a list, a table or the log is written on: small text
	 * is hard to read on the light end of the gradient itself.
	 */
	public static void paintWell(Graphics g, Component c) {
		paint(g, c, true);
	}

	private static void paint(Graphics g, Component c, boolean well) {
		JRootPane root = SwingUtilities.getRootPane(c);
		int height = root == null ? c.getHeight() : root.getHeight();
		if (height <= 0) return;
		Point at = root == null ? new Point() : SwingUtilities.convertPoint(c, 0, 0, root);
		Graphics2D g2 = (Graphics2D) g.create();
		double device = Math.max(0.25, g2.getTransform().getScaleX());
		BufferedImage tile = TILES.computeIfAbsent(
				new Key(Math.max(1, (int) Math.round(height * device)), well), BlueGradient::build);
		g2.setPaint(new TexturePaint(tile, new Rectangle2D.Double(
				-at.x, -at.y, tile.getWidth() / device, tile.getHeight() / device)));
		g2.fillRect(0, 0, c.getWidth(), c.getHeight());
		g2.dispose();
	}

	// =============================================================================================
	// Tiles
	// =============================================================================================

	/** A tile's width in device pixels. It is as tall as its window and repeats across it. */
	private static final int TILE_W = 128;
	/** Tiles kept, the least lately used dropped first: dragging a window taller asks for one a row. */
	static final int MAX_TILES = 8;

	private record Key(int rows, boolean well) {}

	private static final Map<Key, BufferedImage> TILES = new LinkedHashMap<>(16, 0.75f, true) {
		@Override protected boolean removeEldestEntry(Map.Entry<Key, BufferedImage> eldest) {
			return size() > MAX_TILES;
		}
	};

	/** How many tiles are held now. */
	static int tilesHeld() {
		return TILES.size();
	}

	private static BufferedImage build(Key key) {
		int rows = key.rows();
		SplittableRandom random = new SplittableRandom(rows);
		int[] rgb = new int[TILE_W * rows];
		for (int y = 0, i = 0; y < rows; y++) {
			double[] c = at((y + 0.5) / rows, key.well());
			for (int x = 0; x < TILE_W; x++)
				rgb[i++] = dithered(c[0], random) << 16 | dithered(c[1], random) << 8 | dithered(c[2], random);
		}
		BufferedImage tile = new BufferedImage(TILE_W, rows, BufferedImage.TYPE_INT_RGB);
		tile.setRGB(0, 0, TILE_W, rows, rgb, 0, TILE_W);
		return tile;
	}

	/**
	 * {@code v} rounded to a whole shade after up to a shade of noise either way. The sum of two
	 * random numbers rather than one keeps the grain equally faint everywhere; with one it would come
	 * and go with the fraction, and show as bands of its own.
	 */
	private static int dithered(double v, SplittableRandom random) {
		return Math.clamp((int) Math.floor(v + random.nextDouble() + random.nextDouble() - 0.5), 0, 255);
	}
}
