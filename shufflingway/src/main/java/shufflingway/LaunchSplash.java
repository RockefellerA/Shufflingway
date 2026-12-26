package shufflingway;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.SplashScreen;
import java.util.List;

/**
 * The launch splash: the app icon, whose card fills from left to right as startup gets further.
 *
 * <p>The JVM shows the image itself, from the {@code -splash:} option, before any class of this app
 * runs, and takes it down when the first window opens. This class only paints the fill over it. A run
 * started without that option has no splash, and every call here then does nothing.
 *
 * <p>The installers pass the option (release.yml), and {@link UpdateChecker#addSplash} adds it to a
 * Windows install that lacks it. On a scaled screen the JVM shows the image named for the scale
 * instead, e.g. {@code splash@150pct.png}, when it sits beside the one the option names. Painting
 * stays in {@code splash.png}'s coordinates at every scale.
 */
final class LaunchSplash {

	/** The images, under {@code /splash/} in the jar: the one the option names, then its scaled copies. */
	static final List<String> IMAGES = List.of(
			"splash.png", "splash@125pct.png", "splash@150pct.png", "splash@175pct.png",
			"splash@200pct.png", "splash@225pct.png", "splash@250pct.png", "splash@300pct.png");

	/** The inside of the card's frame in {@code splash.png}: {@link #COLUMNS} of the art's pixels wide. */
	static final Rectangle CARD = new Rectangle(40, 136, 168, 80);

	/** How many steps the card fills in. */
	static final int COLUMNS = 21;

	private static final int COLUMN_W = CARD.width / COLUMNS;

	/** The blue ringing a card in hand that can be paid for. */
	static final Color FILL = new Color(30, 144, 255);

	private static final int TICK_MS = 15;

	/**
	 * Points startup passes, in order, with the columns filled at each: roughly its share of the
	 * launch time. The last is passed with the board still to be painted, which is what gives the
	 * fill time to be seen reaching the end: the splash goes down the moment the window shows.
	 */
	enum Stage {
		SCREEN_MEASURED(6),
		THEME_APPLIED(9),
		WINDOW_STARTED(11),
		MENUS_BUILT(13),
		OPPONENT_SIDE_BUILT(16),
		WINDOW_BUILT(18),
		WINDOW_LAID_OUT(COLUMNS);

		final int columns;

		Stage(int columns) { this.columns = columns; }
	}

	/** The splash on screen, or {@code null} when this run has none. */
	private static volatile LaunchSplash current;

	private final SplashScreen screen;
	private final Graphics2D   g;
	private volatile int       target;

	private LaunchSplash(SplashScreen screen) {
		this.screen = screen;
		// Made on the calling thread, so the painting thread isn't the one that starts up AWT's
		// drawing classes while startup is loading them too.
		this.g = screen.createGraphics();
	}

	/** Takes over the splash the JVM is showing, if it is showing one. */
	static void start() {
		if (GraphicsEnvironment.isHeadless()) return;
		try {
			SplashScreen screen = SplashScreen.getSplashScreen();
			if (screen == null) return;
			LaunchSplash splash = new LaunchSplash(screen);
			current = splash;
			Thread painter = new Thread(splash::fillAsStartupAdvances, "launch-splash");
			painter.setDaemon(true);
			painter.start();
		} catch (IllegalStateException e) {
			// Taken down in the meantime: nothing to fill.
		}
	}

	/** Fills the card as far as {@code stage}. Callable from any thread. */
	static void reached(Stage stage) {
		LaunchSplash splash = current;
		if (splash != null) splash.target = stage.columns;
	}

	/**
	 * Takes the splash down if it is still up. The first window does that by itself; this is for a
	 * startup that fails before opening one, which would leave the splash on screen.
	 */
	static void close() {
		LaunchSplash splash = current;
		current = null;
		if (splash == null) return;
		try {
			splash.screen.close();
		} catch (IllegalStateException e) {
			// Already down.
		}
	}

	private void fillAsStartupAdvances() {
		int filled = 0;
		try {
			while (filled < COLUMNS && screen.isVisible()) {
				int next = nextFill(filled, target);
				if (next > filled) {
					paint(g, filled, next);
					screen.update();
					filled = next;
				}
				Thread.sleep(TICK_MS);
			}
		} catch (IllegalStateException e) {
			// The first window opened between the check and the update.
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	/** The columns to show a tick after {@code filled}: a third of what is missing, at least one. */
	static int nextFill(int filled, int target) {
		return target <= filled ? filled : filled + (target - filled + 2) / 3;
	}

	/** Paints columns {@code from} (inclusive) to {@code to} (exclusive) of the card. */
	static void paint(Graphics2D g, int from, int to) {
		g.setColor(FILL);
		g.fillRect(CARD.x + from * COLUMN_W, CARD.y, (to - from) * COLUMN_W, CARD.height);
	}
}
