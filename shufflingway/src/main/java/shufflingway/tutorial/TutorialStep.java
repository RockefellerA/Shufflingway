package shufflingway.tutorial;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * One thing the tutorial says, with what it points at and what ends it.
 *
 * <ul>
 *   <li>{@link #tell} explains, and waits for Next.</li>
 *   <li>{@link #ask} has the player do something. What it points at is all they can click, and it ends
 *       when {@link #until} says they have done it. To have them play a card, end the prompt with "then" and
 *       the choice in the card's menu as the menu words it, such as {@code Play (Warp 1)}: only that one can
 *       be chosen.</li>
 *   <li>{@link #pay} is an {@code ask} inside the payment dialog or the Limit Break deck's window. If the
 *       player closes that, the tutorial goes back to the step that opened it, so {@link #until} must not
 *       hold just because the window is gone, unless closing it is what the step asks.</li>
 *   <li>{@link #watch} lets the game run on, with nothing to click, until {@link #until}.</li>
 *   <li>{@link #pause} explains what has just happened while the CPU waits: an attack of the player's once
 *       the CPU has blocked it or not, before the damage, one of the CPU's once it is over, and a Summon of
 *       the CPU's once the Stack is empty. Next lets the game go on, and the step ends at {@link #until}.
 *       Each of those needs one, or the game never goes on, but for an attack of the player's that the stage
 *       does not say how to answer, and for the last one in a topic that ends there, which a {@code tell} can
 *       explain.</li>
 * </ul>
 *
 * <p>All but {@code pay} and {@code pause} can also be shown while the game asks the player something: over
 * the Stack's window, a card to choose, the EX Burst prompt, or a prompt to choose between a few buttons. The
 * prompts are modal, so only an {@code ask} for one of their buttons can come up with them. What the CPU puts
 * on the Stack waits for the player, so a topic that has it do so needs an {@code ask} to answer it.
 */
final class TutorialStep {

	enum Kind { TELL, ASK, PAY, WATCH, PAUSE }

	final Kind   kind;
	final String text;
	/** What the player is to do, in a few words; {@code null} for a step with nothing to do. */
	final String prompt;
	private Supplier<CoachOverlay.Target> target = () -> null;
	private BooleanSupplier ready = () -> true;
	private BooleanSupplier done  = () -> false;

	private TutorialStep(Kind kind, String prompt, String text) {
		this.kind   = kind;
		this.prompt = prompt;
		this.text   = text;
	}

	static TutorialStep tell(String text)               { return new TutorialStep(Kind.TELL, null, text); }
	static TutorialStep ask(String prompt, String text) { return new TutorialStep(Kind.ASK, prompt, text); }
	static TutorialStep pay(String prompt, String text) { return new TutorialStep(Kind.PAY, prompt, text); }
	static TutorialStep watch(String text)              { return new TutorialStep(Kind.WATCH, null, text); }
	static TutorialStep pause(String text)              { return new TutorialStep(Kind.PAUSE, null, text); }

	/** Points at {@code target}, which is found again each time the board changes. */
	TutorialStep at(Supplier<CoachOverlay.Target> target) { this.target = target; return this; }

	/** Keeps the step back until {@code ready} holds: for one about what the game is still to do by itself. */
	TutorialStep when(BooleanSupplier ready) { this.ready = ready; return this; }

	/** Ends the step once {@code done} holds. */
	TutorialStep until(BooleanSupplier done) { this.done = done; return this; }

	Supplier<CoachOverlay.Target> target() { return target; }

	boolean isReady() { return ready.getAsBoolean(); }
	boolean isDone()  { return done.getAsBoolean(); }

	/** Whether the player acts on the thing pointed at, rather than reads about it. */
	boolean takesClicks() { return kind == Kind.ASK || kind == Kind.PAY; }
}
