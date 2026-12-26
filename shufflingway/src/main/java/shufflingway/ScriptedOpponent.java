package shufflingway;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.function.Consumer;

import shufflingway.tutorial.TutorialGame;
import shufflingway.tutorial.TutorialGame.Play;

/**
 * The tutorial's CPU: takes its turns as {@link ComputerPlayer} does, but plays only the cards it is
 * told to, blocks as it is told to, and does nothing else. It never attacks and passes every priority
 * window. Cards are named; the first copy of the name in its hand or on its field is the one meant.
 */
final class ScriptedOpponent extends ComputerPlayer {

	private final Queue<Play>   plays;
	private final Queue<String> blocks;

	/**
	 * @param plays  what it plays, one after another in its next Main Phase
	 * @param blocks what it blocks each of the player's attacks with, in order; {@link TutorialGame#NO_BLOCK} for none.
	 *               An attack past the end of the list is not blocked.
	 */
	ScriptedOpponent(MainWindow mw, List<Play> plays, List<String> blocks) {
		super(mw);
		this.plays  = new ArrayDeque<>(plays);
		this.blocks = new ArrayDeque<>(blocks);
	}

	@Override
	void doMainPhase(Runnable onDone) {
		if (mw.gameState.isP1GameOver()) return;
		Play next = plays.poll();
		if (next == null) {
			mw.p2AutoPass(() -> mw.offerP1MainPhasePriority(onDone));
			return;
		}
		List<CardData> hand = mw.gameState.getP2Hand();
		int idx = indexOf(hand, next.card(), List.of());
		List<Integer> discards = new ArrayList<>();
		for (String name : next.discards()) discards.add(indexOf(hand, name, discards));
		mw.executePlay(false, hand.get(idx), idx, discards, List.of(), Map.of());
		step(() -> doMainPhase(onDone));
	}

	/** Where {@code name} stands in {@code cards}, passing over the places in {@code taken}. */
	private static int indexOf(List<CardData> cards, String name, List<Integer> taken) {
		for (int i = 0; i < cards.size(); i++)
			if (cards.get(i).name().equals(name) && !taken.contains(i)) return i;
		throw new IllegalStateException("the script wants " + name + ", which the CPU does not have");
	}

	@Override
	void doAttackPhase(Runnable onDone) { onDone.run(); }

	@Override
	boolean playInWindow(PriorityWindow window, StackEntry entry) { return false; }

	@Override
	public void requestBlocker(int effectiveAttackerPower, ForwardTarget attacker, boolean forcedBlock,
	                           Consumer<ForwardTarget> onChosen) {
		String blocker = blocks.poll();
		onChosen.accept(blocker == null || blocker.equals(TutorialGame.NO_BLOCK) ? null
				: new ForwardTarget(false, indexOf(mw.p2ForwardCards, blocker, List.of()), ForwardTarget.CardZone.FORWARD));
	}
}
