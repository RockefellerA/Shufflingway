package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import shufflingway.LaunchSplash.Stage;

class LaunchSplashTest {

	/** The inside of the empty card. */
	private static final int CARD_BLACK = 0xFF1C1C1F;

	@Test
	void theFillCoversTheInsideOfTheCardAndNothingElse() throws IOException {
		BufferedImage empty = image("splash.png");
		BufferedImage full  = image("splash.png");
		Graphics2D g = full.createGraphics();
		LaunchSplash.paint(g, 0, LaunchSplash.COLUMNS);
		g.dispose();

		for (int y = 0; y < empty.getHeight(); y++) {
			for (int x = 0; x < empty.getWidth(); x++) {
				boolean inside = LaunchSplash.CARD.contains(x, y);
				if (inside) assertEquals(CARD_BLACK, empty.getRGB(x, y), "card at " + x + "," + y);
				assertEquals(inside ? LaunchSplash.FILL.getRGB() : empty.getRGB(x, y), full.getRGB(x, y),
						"painted at " + x + "," + y);
			}
		}
	}

	/** The JVM picks an image by the scale in its name, and the fill is painted at that scale over it. */
	@Test
	void everyScaledImageIsTheFirstOneAtTheScaleItsNameGives() throws IOException {
		BufferedImage base = image("splash.png");
		for (String name : LaunchSplash.IMAGES.subList(1, LaunchSplash.IMAGES.size())) {
			int pct = Integer.parseInt(name.replaceAll("splash@(\\d+)pct\\.png", "$1"));
			BufferedImage scaled = image(name);
			assertEquals(base.getWidth()  * pct / 100, scaled.getWidth(),  name);
			assertEquals(base.getHeight() * pct / 100, scaled.getHeight(), name);
			for (int y = 0; y < scaled.getHeight(); y++)
				for (int x = 0; x < scaled.getWidth(); x++)
					assertEquals(base.getRGB(x * 100 / pct, y * 100 / pct), scaled.getRGB(x, y),
							name + " at " + x + "," + y);
		}
	}

	@Test
	void theFillGlidesToItsTargetAndNeverGoesBack() {
		int filled = 0;
		for (int ticks = 0; filled < LaunchSplash.COLUMNS; ticks++) {
			int next = LaunchSplash.nextFill(filled, LaunchSplash.COLUMNS);
			assertTrue(next > filled && next <= LaunchSplash.COLUMNS, filled + " -> " + next);
			assertTrue(ticks < LaunchSplash.COLUMNS);
			filled = next;
		}
		assertEquals(9, LaunchSplash.nextFill(9, 9));
		assertEquals(9, LaunchSplash.nextFill(9, 6));
	}

	@Test
	void eachStageFillsMoreThanTheOneBeforeAndTheLastFillsTheCard() {
		int before = 0;
		for (Stage stage : Stage.values()) {
			assertTrue(stage.columns > before, stage.name());
			before = stage.columns;
		}
		assertEquals(LaunchSplash.COLUMNS, before);
	}

	/** Every window the test suite builds passes these, with no splash on screen. */
	@Test
	void withoutASplashEveryCallDoesNothing() {
		LaunchSplash.start();
		LaunchSplash.reached(Stage.WINDOW_BUILT);
		LaunchSplash.close();
	}

	private static BufferedImage image(String name) throws IOException {
		return ImageIO.read(LaunchSplashTest.class.getResource("/splash/" + name));
	}
}
