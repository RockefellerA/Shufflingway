package shufflingway;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.function.Consumer;

import shufflingway.tutorial.TutorialGame;
import shufflingway.tutorial.TutorialGame.Play;
import shufflingway.tutorial.TutorialGame.Script;

/**
 * The tutorial's CPU: takes its turns as {@link ComputerPlayer} does, but plays only the cards it is
 * told to, attacks and blocks as it is told to, and does nothing else. It passes every priority window.
 * Cards are named; the first copy of the name in its hand or on its field is the one meant.
 *
 * <p>It stops until {@link #goOn}, for the tutorial to explain what has happened, once in every attack and
 * once for every Summon it casts: in an attack of the player's when it has blocked or let it through, before
 * the damage, in one of its own when that is over, and for a Summon when the Stack is empty again. An attack
 * of the player's that the script says nothing about is let through without a stop.
 */
final class ScriptedOpponent extends ComputerPlayer {

	private final Queue<Play>   plays;
	private final Queue<String> attacks;
	private final Queue<String> blocks;
	private final Map<String, String> answers;
	/** Whether the script says how to answer the attack the player is making. */
	private boolean answerScripted;
	/** What it does next, while it waits to be told to go on; {@code null} while it does not. */
	private Runnable waiting;

	ScriptedOpponent(MainWindow mw, Script script) {
		super(mw);
		this.plays   = new ArrayDeque<>(script.plays());
		this.attacks = new ArrayDeque<>(script.attacks());
		this.blocks  = new ArrayDeque<>(script.blocks());
		this.answers = script.answers();
	}

	@Override
	void doMainPhase(Runnable onDone) {
		if (mw.gameState.isP1GameOver()) return;
		Play next = plays.poll();
		if (next == null) {
			mw.p2AutoPass(() -> mw.offerP1MainPhasePriority(onDone, () -> doMainPhase(onDone)));
			return;
		}
		List<CardData> hand = mw.gameState.getP2Hand();
		int idx = indexOf(hand, next.card(), List.of());
		List<Integer> discards = new ArrayList<>();
		for (String name : next.discards()) discards.add(indexOf(hand, name, discards));
		CardData card = hand.get(idx);
		mw.executePlay(false, card, idx, discards, List.of(), Map.of());
		Runnable goOn = () -> doMainPhase(onDone);
		step(card.isSummon() ? () -> waiting = goOn : goOn);
	}

	/** Where {@code name} stands in {@code cards}, passing over the places in {@code taken}. */
	private static int indexOf(List<CardData> cards, String name, List<Integer> taken) {
		for (int i = 0; i < cards.size(); i++)
			if (cards.get(i).name().equals(name) && !taken.contains(i)) return i;
		throw new IllegalStateException("the script wants " + name + ", which the CPU does not have");
	}

	@Override
	void doAttackPhase(Runnable onDone) {
		if (mw.gameState.isP1GameOver()) return;
		String attacker = attacks.poll();
		if (attacker == null) { onDone.run(); return; }
		declareAttack(forward(attacker), null, () -> waiting = () -> step(() -> doAttackPhase(onDone)));
	}

	/** The card the player is to answer the attack under way with, or {@code null} for none, or none any more. */
	String awaitedAnswer() {
		for (CardData attacker : mw.p2DeclaredAttackers) {
			String card = answers.get(attacker.name());
			if (card != null && mw.gameState.getP1Hand().stream().anyMatch(c -> c.name().equals(card))) return card;
		}
		return null;
	}

	private ForwardTarget forward(String name) {
		return new ForwardTarget(false, indexOf(mw.p2ForwardCards, name, List.of()), ForwardTarget.CardZone.FORWARD);
	}

	@Override
	boolean playInWindow(PriorityWindow window, StackEntry entry) { return false; }

	@Override
	public void holdPriority(PriorityWindow window, Runnable onPass, Runnable onActed) {
		if (window == PriorityWindow.BLOCK_DECLARED && answerScripted
				&& mw.gameState.getCurrentPlayer() == GameState.Player.P1)
			waiting = () -> super.holdPriority(window, onPass, onActed);
		else super.holdPriority(window, onPass, onActed);
	}

	boolean isWaiting() { return waiting != null; }

	void goOn() {
		Runnable next = waiting;
		waiting = null;
		if (next != null) next.run();
	}

	@Override
	public void requestBlocker(int effectiveAttackerPower, ForwardTarget attacker, boolean forcedBlock,
	                           Consumer<ForwardTarget> onChosen) {
		onChosen.accept(nextBlocker());
	}

	@Override
	public void requestPartyBlocker(List<Integer> attackerIndices, int combinedPower, boolean forcedBlock,
	                                Consumer<Integer> onChosen) {
		ForwardTarget blocker = nextBlocker();
		onChosen.accept(blocker == null ? null : blocker.slotCode());
	}

	/** What the script blocks the player's next attack with, or {@code null} for nothing. */
	private ForwardTarget nextBlocker() {
		String blocker = blocks.poll();
		answerScripted = blocker != null;
		return blocker == null || blocker.equals(TutorialGame.NO_BLOCK) ? null : forward(blocker);
	}
}
