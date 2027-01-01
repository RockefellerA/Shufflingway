package shufflingway.graphics;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.function.Consumer;

import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The two blues: smooth from light to dark with no bands in them, one gradient to a window however
 * many components paint it, and the fields that are made of them.
 */
class BlueGradientTest {

	/** Window heights from a small window to a tall one: the taller, the wider each band would be. */
	private static final int[] HEIGHTS = { 711, 1071, 1392, 2160 };

	/** A band is two or more rows alike. Drawn without the noise, a window has runs of eleven. */
	@ParameterizedTest
	@EnumSource
	void noRowRepeatsTheOneAboveIt(BlueShade shade) throws Exception {
		onEdt(() -> {
			for (int h : HEIGHTS) {
				BufferedImage gradient = painted(128, h, shade, false), well = painted(128, h, shade, true);
				for (int y = 1; y < h; y++) {
					assertFalse(Arrays.equals(row(gradient, y - 1), row(gradient, y)), "rows alike at " + y + " of " + h);
					assertFalse(Arrays.equals(row(well, y - 1), row(well, y)), "well rows alike at " + y + " of " + h);
				}
			}
		});
	}

	/** The noise hides the steps between shades without moving the colour: a row's average is its own. */
	@ParameterizedTest
	@EnumSource
	void eachRowAveragesOutToItsExactColour(BlueShade shade) throws Exception {
		onEdt(() -> {
			for (int h : HEIGHTS) {
				for (boolean well : new boolean[] { false, true }) {
					BufferedImage img = painted(128, h, shade, well);
					for (int y = 0; y < h; y++) {
						double[] sum = new double[3];
						for (int rgb : row(img, y)) {
							sum[0] += rgb >> 16 & 255;
							sum[1] += rgb >> 8 & 255;
							sum[2] += rgb & 255;
						}
						double[] exact = shade.at((y + 0.5) / h, well);
						assertEquals(exact[0], sum[0] / 128, 0.35, "red, row " + y + " of " + h);
						assertEquals(exact[1], sum[1] / 128, 0.35, "green, row " + y + " of " + h);
						assertEquals(exact[2], sum[2] / 128, 0.35, "blue, row " + y + " of " + h);
					}
				}
			}
		});
	}

	@ParameterizedTest
	@EnumSource
	void itRunsFromLightToDarkDownTheWindow(BlueShade shade) {
		for (boolean well : new boolean[] { false, true }) {
			for (int i = 1; i <= 200; i++) {
				double[] above = shade.at((i - 1) / 200.0, well), here = shade.at(i / 200.0, well);
				for (int k = 0; k < 3; k++) assertTrue(here[k] <= above[k], "lighter again at " + i);
			}
			for (int k = 1; k < 3; k++) assertTrue(shade.at(0, well)[k] > 2 * shade.at(1, well)[k]);
		}
	}

	/** Panels side by side, or one in another, join without a seam. */
	@Test
	void aComponentPaintsTheSliceOfItsWindowItLiesOver() throws Exception {
		onEdt(() -> {
			JRootPane root = new JRootPane();
			root.setSize(300, 400);
			JPanel outer = new JPanel(null), inner = new JPanel();
			root.getLayeredPane().setBounds(0, 0, 300, 400);
			root.getLayeredPane().add(outer);
			outer.setBounds(40, 90, 200, 250);
			outer.add(inner);
			inner.setBounds(13, 37, 150, 120);

			BufferedImage whole = image(300, 400, g -> BlueGradient.paint(g, root));
			BufferedImage slice = image(150, 120, g -> BlueGradient.paint(g, inner));
			for (int y = 0; y < 120; y++)
				assertArrayEquals(whole.getRGB(53, 127 + y, 150, 1, null, 0, 150), row(slice, y), "row " + y);
		});
	}

	/** Dragging a window taller asks for a tile at every height on the way. */
	@Test
	void onlyAFewTilesAreKept() throws Exception {
		onEdt(() -> {
			for (int h = 300; h < 340; h++) painted(10, h, BlueShade.MODERN, false);
			assertEquals(BlueGradient.MAX_TILES, BlueGradient.tilesHeld());
		});
	}

	/** Each blue field is its own blue, whatever the theme. */
	@Test
	void aBlueFieldIsItsGradientAndNotItsColour() throws Exception {
		onEdt(() -> {
			BoardEdgeFadePanel field = new BoardEdgeFadePanel(true, 20);
			field.setSize(60, 200);
			field.setBackground(Color.ORANGE);
			BufferedImage coloured = image(60, 200, field::paint);
			field.setTexture(BoardTexture.CLASSIC_BLUE, 0);
			BufferedImage classic = image(60, 200, field::paint);
			field.setTexture(BoardTexture.MODERN_BLUE, 0);
			BufferedImage modern = image(60, 200, field::paint);
			field.setTexture(BoardTexture.NONE, 0);
			BufferedImage after = image(60, 200, field::paint);

			BufferedImage classicGradient = painted(60, 200, BlueShade.CLASSIC, false);
			BufferedImage modernGradient  = painted(60, 200, BlueShade.MODERN, false);
			for (int y = 0; y < 200; y++) {
				assertArrayEquals(row(classicGradient, y), row(classic, y), "classic, row " + y);
				assertArrayEquals(row(modernGradient, y), row(modern, y), "modern, row " + y);
				assertArrayEquals(row(coloured, y), row(after, y), "its colour back, row " + y);
			}
		});
	}

	@ParameterizedTest
	@EnumSource
	void theStripBesideABlueFieldIsPartOfIt(BlueShade shade) throws Exception {
		onEdt(() -> {
			GradientPanel strip = new GradientPanel(true);
			strip.setSize(40, 90);
			strip.setGradientColor(Color.ORANGE);
			strip.setBlue(shade);
			BufferedImage blue = image(40, 90, strip::paint);
			BufferedImage gradient = painted(40, 90, shade, false);
			for (int y = 0; y < 90; y++) assertArrayEquals(row(gradient, y), row(blue, y), "row " + y);
		});
	}

	// =============================================================================================

	/** A component of its own {@code w} by {@code h}, filled. */
	private static BufferedImage painted(int w, int h, BlueShade shade, boolean well) {
		Component c = new JPanel();
		c.setSize(w, h);
		return image(w, h, g -> BlueGradient.paint(g, c, shade, well));
	}

	private static BufferedImage image(int w, int h, Consumer<Graphics2D> painter) {
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = img.createGraphics();
		painter.accept(g);
		g.dispose();
		return img;
	}

	private static int[] row(BufferedImage img, int y) {
		return img.getRGB(0, y, img.getWidth(), 1, null, 0, img.getWidth());
	}

	private static void onEdt(Runnable body) throws Exception {
		Throwable[] failure = new Throwable[1];
		SwingUtilities.invokeAndWait(() -> {
			try { body.run(); } catch (Throwable t) { failure[0] = t; }
		});
		if (failure[0] instanceof Error e) throw e;
		if (failure[0] instanceof Exception e) throw e;
	}
}
