package shufflingway.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import org.junit.jupiter.api.Test;

import shufflingway.UiScale;

/** The opening coin flip: it lands on the winner's face, in the time it is meant to take, and hands the game on once. */
class CoinFlipOverlayTest {

	private static final int W = 900, H = 700;

	/** The longest flip takes a little over three seconds; counted in ticks on the board below it would take sixteen. */
	private static final int LANDED_WITHIN_S = 7;

	private static <T> T onEdt(Callable<T> task) throws Exception {
		FutureTask<T> f = new FutureTask<>(task);
		SwingUtilities.invokeLater(f);
		return f.get();
	}

	private static CoinFlipOverlay overlay() {
		CoinFlipOverlay overlay = CoinFlipOverlay.install(new JFrame());
		overlay.setBounds(0, 0, W, H);
		return overlay;
	}

	private static BufferedImage painted(CoinFlipOverlay overlay) {
		BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		overlay.paint(g);
		g.dispose();
		return img;
	}

	@Test
	void eachFlipLandsOnItsWinnerOnTimeHoweverSlowTheBoardIsToPaint() throws Exception {
		List<String> done = Collections.synchronizedList(new ArrayList<>());
		CountDownLatch landed = new CountDownLatch(2);
		CoinFlipOverlay p1 = onEdt(CoinFlipOverlayTest::overlay), p2 = onEdt(CoinFlipOverlayTest::overlay);
		CoinFlipOverlay dropped = onEdt(CoinFlipOverlayTest::overlay);
		BufferedImage[] last = new BufferedImage[2];   // each flip as last seen before it began to fade
		Timer slowBoard = new Timer(1, e -> {
			if (p1.isPlaying()) keepIfUnfaded(last, 0, painted(p1));
			if (p2.isPlaying()) keepIfUnfaded(last, 1, painted(p2));
			try { Thread.sleep(80); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
		});
		onEdt(() -> {
			dropped.play(true, () -> done.add("dropped"));
			p1.play(true,  () -> { done.add("P1"); landed.countDown(); });
			p2.play(false, () -> { done.add("P2"); landed.countDown(); });
			assertTrue(dropped.isPlaying());
			dropped.cancel();
			assertFalse(dropped.isPlaying());
			slowBoard.start();
			return null;
		});
		try {
			assertTrue(landed.await(LANDED_WITHIN_S, TimeUnit.SECONDS), "still in the air: only " + done);
		} finally {
			onEdt(() -> { slowBoard.stop(); return null; });
		}

		// The two last equally long, so either may be the first to land.
		assertEquals(List.of("P1", "P2"), done.stream().sorted().toList(), "each hands on once, and a cancelled flip never does");
		assertFalse(onEdt(() -> p1.isPlaying() || p2.isPlaying()));
		assertEquals(0, onEdt(() -> painted(p1)).getRGB(0, 0), "nothing is left over the board");
		assertShows(last[0], 0);
		assertShows(last[1], 1);
	}

	/** The dim over the board is at its full strength until the fade. */
	private static void keepIfUnfaded(BufferedImage[] last, int flip, BufferedImage now) {
		if (last[flip] == null || alphaAtCorner(now) >= alphaAtCorner(last[flip])) last[flip] = now;
	}

	private static int alphaAtCorner(BufferedImage img) {
		return new Color(img.getRGB(0, 0), true).getAlpha();
	}

	/** {@code shown} has the coin at rest on {@code face}: 0 for P1's, the sheet's first frame, and 1 for P2's, its middle one. */
	private static void assertShows(BufferedImage shown, int face) throws Exception {
		assertNotNull(shown);
		BufferedImage sheet = ImageIO.read(CoinFlipOverlay.class.getResource("/images/coin/coin_spin.png"));
		int side = sheet.getHeight(), frames = sheet.getWidth() / side, px = Math.max(1, UiScale.scale(4));
		int left = W / 2 - side * px / 2, top = H / 2 + side * px / 2 - side * px + 2 * px;
		int wrong = 0;
		for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) {
			int want = sheet.getRGB(face * frames / 2 * side + x, y);
			if (want >>> 24 == 255 && shown.getRGB(left + x * px + px / 2, top + y * px + px / 2) != want) wrong++;
		}
		assertEquals(0, wrong, "sprite pixels that are not P" + (face + 1) + "'s face");
	}
}
