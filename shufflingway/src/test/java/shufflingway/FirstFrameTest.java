package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLightLaf;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.Graphics;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.LookAndFeel;
import javax.swing.UIManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The main window opening with its contents drawn, and what it is filled with until they are. */
class FirstFrameTest {

	private final LookAndFeel before = UIManager.getLookAndFeel();

	@AfterEach
	void restoreTheLook() throws Exception {
		UIManager.setLookAndFeel(before);
	}

	@Test
	void aLightThemesUnpaintedWindowIsAMiddleShade() throws Exception {
		UIManager.setLookAndFeel(new FlatLightLaf());
		int shade = brightness(ThemeColors.unpaintedWindow());
		assertTrue(shade > 100 && shade < 180, "" + shade);
		assertTrue(shade < brightness(UIManager.getColor("control")) - 50, "" + shade);
	}

	@Test
	void aDarkThemesUnpaintedWindowIsItsOwnGround() throws Exception {
		UIManager.setLookAndFeel(new FlatDarkLaf());
		assertEquals(UIManager.getColor("control"), ThemeColors.unpaintedWindow());
	}

	/** Painted once out of sight and once on screen, both before the event queue gets another turn. */
	@Test
	@Tag("display")
	void theWindowIsPaintedByTheTimeItIsShown() throws Exception {
		EventQueue.invokeAndWait(() -> {
			JFrame frame = new JFrame();
			List<Boolean> paintedWhileShowing = new ArrayList<>();
			JPanel board = new JPanel() {
				@Override protected void paintComponent(Graphics g) {
					super.paintComponent(g);
					paintedWhileShowing.add(isShowing());
				}
			};
			board.setPreferredSize(new Dimension(300, 200));
			frame.add(board);
			frame.setSize(320, 240);
			Color ground = frame.getBackground();
			try {
				FirstFrame.show(frame);
				assertEquals(List.of(false, true), paintedWhileShowing);
				assertEquals(ground, frame.getBackground());
			} finally {
				frame.dispose();
			}
		});
	}

	private static int brightness(Color c) {
		return (299 * c.getRed() + 587 * c.getGreen() + 114 * c.getBlue()) / 1000;
	}
}
