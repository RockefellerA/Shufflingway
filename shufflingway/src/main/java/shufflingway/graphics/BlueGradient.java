package shufflingway.graphics;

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
 * The blue of a Final Fantasy menu, in either {@link BlueShade}, light at the top of the window and
 * dark at the bottom. The Classic Blue and Modern Blue themes fill their panels with it
 * ({@link BlueUi}), and a field of either blue ({@link BoardTexture#blue}) its half of the board.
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

	/** Fills {@code c} with the slice of its window's gradient that it lies over, in the theme's blue. */
	public static void paint(Graphics g, Component c) {
		paint(g, c, BlueShade.ofTheme());
	}

	/** As {@link #paint(Graphics, Component)}, in {@code shade} whatever the theme. */
	public static void paint(Graphics g, Component c, BlueShade shade) {
		paint(g, c, shade, false);
	}

	/**
	 * As {@link #paint(Graphics, Component)}, in the deeper blue that a list, a table or the log is
	 * written on: small text is hard to read on the light end of the gradient itself.
	 */
	public static void paintWell(Graphics g, Component c) {
		paint(g, c, BlueShade.ofTheme(), true);
	}

	static void paint(Graphics g, Component c, BlueShade shade, boolean well) {
		JRootPane root = SwingUtilities.getRootPane(c);
		int height = root == null ? c.getHeight() : root.getHeight();
		if (height <= 0) return;
		Point at = root == null ? new Point() : SwingUtilities.convertPoint(c, 0, 0, root);
		Graphics2D g2 = (Graphics2D) g.create();
		double device = Math.max(0.25, g2.getTransform().getScaleX());
		BufferedImage tile = TILES.computeIfAbsent(
				new Key(Math.max(1, (int) Math.round(height * device)), shade, well), BlueGradient::build);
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

	private record Key(int rows, BlueShade shade, boolean well) {}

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
			double[] c = key.shade().at((y + 0.5) / rows, key.well());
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
