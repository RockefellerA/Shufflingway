package shufflingway;

import javax.swing.JFrame;

import shufflingway.tutorial.Tutorial;
import shufflingway.tutorial.TutorialGame;

/** A game window for the tests in the tutorial's package, which cannot reach into {@link MainWindow}. */
public final class TutorialWindow {

	private final MainWindow mw = new MainWindow();

	public JFrame       frame() { return mw.frame; }
	public TutorialGame game()  { return new TutorialGameImpl(mw); }

	/** Chooses Help &gt; Tutorial. */
	public Tutorial start() {
		mw.startTutorial();
		return mw.tutorial;
	}

	/** The tutorial the window is running, or {@code null}. */
	public Tutorial running() { return mw.tutorial; }
}
