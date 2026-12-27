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

	/** The power a Forward on the field has now. */
	public int power(CardData forward, boolean isP1) {
		return isP1 ? mw.effectiveP1ForwardPower(mw.p1ForwardCards.indexOf(forward))
				: mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(forward));
	}

	/** The power this Monster of the player's has as a Forward, or 0 while it is only a Monster. */
	public int powerAsForward(CardData monster) {
		int i = mw.p1MonsterCards.indexOf(monster);
		return mw.isP1MonsterTemporarilyForward(i) ? mw.p1MonsterForwardPower(i) : 0;
	}

	/** Whether the player can play the card at {@code handIdx} now, for its printed cost. */
	public boolean canPlayFromHand(int handIdx) {
		return mw.canCastFromHand(mw.gameState.getP1Hand().get(handIdx), handIdx);
	}

	/** The tutorial the window is running, or {@code null}. */
	public Tutorial running() { return mw.tutorial; }
}
