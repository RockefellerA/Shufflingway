package shufflingway;

import java.awt.Window;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Disposes every window a test leaves behind, once its own {@code @AfterEach} methods have run.
 * Swing's {@code KeyboardManager} keeps a static map of each frame with a keyboard shortcut and
 * drops a frame only when it is disposed, so a {@link MainWindow} would otherwise stay in memory,
 * shown or not, until its JVM ends: over a megabyte for every board a test builds. Applied to every
 * test by autodetection, as {@code shufflingway.audio.SilenceSoundEffects} is.
 */
public class DisposeWindows implements AfterEachCallback {

	@Override
	public void afterEach(ExtensionContext context) throws Exception {
		if (Window.getWindows().length == 0) return;
		SwingUtilities.invokeAndWait(() -> { for (Window w : Window.getWindows()) w.dispose(); });
	}
}
