package shufflingway;

import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Sends what {@link AppLogger} is given to the console ({@link AppLogger#logToConsole}) before each
 * test class. Its file is the developer's own error log, shared with the installed app, where a
 * failure a test brings about on purpose reads as one the app ran into. Applied to every test by
 * autodetection, as {@link shufflingway.audio.SilenceSoundEffects} is.
 */
public class KeepOutOfTheAppLog implements BeforeAllCallback {

	@Override
	public void beforeAll(ExtensionContext context) {
		AppLogger.logToConsole();
	}
}
