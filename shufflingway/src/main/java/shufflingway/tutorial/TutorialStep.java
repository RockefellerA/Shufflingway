package shufflingway.tutorial;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * One thing the tutorial says, with what it points at and what ends it.
 *
 * <ul>
 *   <li>{@link #tell} explains, and waits for Next.</li>
 *   <li>{@link #ask} has the player do something. What it points at is all they can click, and it ends
 *       when {@link #until} says they have done it.</li>
 *   <li>{@link #pay} is an {@code ask} inside the payment dialog. If the player closes that dialog, the
 *       tutorial goes back to the step that opened it.</li>
 *   <li>{@link #watch} lets the game run on, with nothing to click, until {@link #until}.</li>
 * </ul>
 */
final class TutorialStep {

	enum Kind { TELL, ASK, PAY, WATCH }

	final Kind   kind;
	final String text;
	/** What the player is to do, in a few words; {@code null} for a step with nothing to do. */
	final String prompt;
	private Supplier<CoachOverlay.Target> target = () -> null;
	private BooleanSupplier done = () -> false;

	private TutorialStep(Kind kind, String prompt, String text) {
		this.kind   = kind;
		this.prompt = prompt;
		this.text   = text;
	}

	static TutorialStep tell(String text)               { return new TutorialStep(Kind.TELL, null, text); }
	static TutorialStep ask(String prompt, String text) { return new TutorialStep(Kind.ASK, prompt, text); }
	static TutorialStep pay(String prompt, String text) { return new TutorialStep(Kind.PAY, prompt, text); }
	static TutorialStep watch(String text)              { return new TutorialStep(Kind.WATCH, null, text); }

	/** Points at {@code target}, which is found again each time the board changes. */
	TutorialStep at(Supplier<CoachOverlay.Target> target) { this.target = target; return this; }

	/** Ends the step once {@code done} holds. */
	TutorialStep until(BooleanSupplier done) { this.done = done; return this; }

	Supplier<CoachOverlay.Target> target() { return target; }

	boolean isDone() { return done.getAsBoolean(); }

	/** Whether the player acts on the thing pointed at, rather than reads about it. */
	boolean takesClicks() { return kind == Kind.ASK || kind == Kind.PAY; }
}
