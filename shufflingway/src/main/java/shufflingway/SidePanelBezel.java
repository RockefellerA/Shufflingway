package shufflingway;

import java.awt.Color;
import javax.swing.BorderFactory;
import javax.swing.border.BevelBorder;
import javax.swing.border.Border;
import shufflingway.graphics.BlueFrame;

/**
 * The bezel the side panel is sunk into, running the height of the window around the card preview, the
 * phase tracker, the phase buttons, the log and the chat bar. Every theme has it but the two blue ones,
 * which put a {@code BlueFrame} round each of those parts instead. The divider beside the panel is raised
 * in the same shades, and under a blue theme is a rail of the same metal as those frames.
 *
 * <p>Its shades are the theme's, so what has a border from here sets it again in its {@code updateUI}.
 */
final class SidePanelBezel {

	private SidePanelBezel() {}

	/** The ground left showing outside the bezel: between it and the edge of the screen, and it and the divider. */
	private static final int GAP = 4;
	/** All of the border on one side: the gap, and the two lines of the bezel. */
	static final int THICKNESS = GAP + 2;

	/** Whether the theme in use has the bezel. Classic keeps the plain panel the app always had. */
	static boolean isShown() {
		return ThemeColors.isFlat() && !Theme.current().isBlue();
	}

	/**
	 * Dark along the top and left and light along the bottom and right, all shades of the theme's own
	 * ground. A dark theme's ground takes more black and less white to show it.
	 */
	static Border border() {
		return BorderFactory.createCompoundBorder(
				BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP),
				BorderFactory.createBevelBorder(BevelBorder.LOWERED, brightLight(), light(), shadow(), deepShadow()));
	}

	/**
	 * The long edges of the divider dragged to resize the panel, which stands up where the panel is sunk:
	 * two light lines down its left and two dark ones down its right, the stronger of each outermost. Its
	 * ends have none, as it runs the whole height of the window. Under a blue theme it is a
	 * {@link BlueFrame.Rail} instead. Classic has none.
	 */
	static Border dividerEdges() {
		if (!ThemeColors.isFlat()) return null;
		if (Theme.current().isBlue()) return new BlueFrame.Rail();
		return BorderFactory.createCompoundBorder(
				BorderFactory.createCompoundBorder(
						BorderFactory.createMatteBorder(0, 1, 0, 0, brightLight()),
						BorderFactory.createMatteBorder(0, 0, 0, 1, deepShadow())),
				BorderFactory.createCompoundBorder(
						BorderFactory.createMatteBorder(0, 1, 0, 0, light()),
						BorderFactory.createMatteBorder(0, 0, 0, 1, shadow())));
	}

	/**
	 * The log's own edges inside the bezel: along its top the same two dark lines as the bezel's, so that
	 * it is sunk below the buttons above it, and a single line between it and the chat bar.
	 */
	static Border logEdges() {
		return BorderFactory.createCompoundBorder(
				BorderFactory.createMatteBorder(1, 0, 0, 0, deepShadow()),
				BorderFactory.createMatteBorder(1, 0, 1, 0, shadow()));
	}

	/** The outer of the two light lines, the lighter. */
	private static Color brightLight() {
		return ThemeColors.tint(Color.WHITE, ThemeColors.isDark() ? 0.22f : 0.85f);
	}

	/** The inner of the two light lines. */
	private static Color light() {
		return ThemeColors.tint(Color.WHITE, ThemeColors.isDark() ? 0.10f : 0.45f);
	}

	/** The inner of the two dark lines. */
	private static Color shadow() {
		return ThemeColors.tint(Color.BLACK, ThemeColors.isDark() ? 0.45f : 0.28f);
	}

	/** The outer of the two dark lines, the darker. */
	private static Color deepShadow() {
		return ThemeColors.tint(Color.BLACK, ThemeColors.isDark() ? 0.70f : 0.48f);
	}
}
