package shufflingway.tutorial;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

import shufflingway.CardData;
import shufflingway.GameState;

/**
 * The board a tutorial topic starts from, and what the CPU does on it, with every hand, field and draw
 * fixed. Cards are given by serial.
 *
 * <p>The player goes first, so odd turns are theirs and even turns the CPU's. A turn of the player's starts
 * in their Main Phase 1 unless it says {@link #inMainPhase2}. One of the CPU's starts as its Main Phase 1
 * ends: it goes straight to its {@link #cpuAttacks}.
 */
final class TutorialStage {

	/** One player's half: {@code draws} is the top of the deck, the next card first. */
	private static final class Seat {
		List<String> hand = List.of(), draws = List.of(), breakZone = List.of(), damage = List.of(), deck = List.of(), dull = List.of(),
				limitDeck = List.of();
		/** The cards on the field, by the turn they were played in. */
		final Map<Integer, List<String>> field = new TreeMap<>();
		/** The damage on its Forwards, by name. */
		final Map<String, Integer> hurt = new TreeMap<>();
		int crystals;
	}

	/** Cards in each deck under the ones a stage fixes: enough that it looks like a deck in play. */
	private static final int DECK_REST = 34;

	private final int  turn;
	private final Seat you = new Seat(), cpu = new Seat();
	private final List<TutorialGame.Play> plays  = new ArrayList<>();
	private List<String> attacks = List.of(), blocks = List.of();
	private final Map<String, String> answers = new TreeMap<>();
	private GameState.GamePhase phase = GameState.GamePhase.MAIN_1;

	private TutorialStage(int turn) { this.turn = turn; }

	static TutorialStage onTurn(int turn) { return new TutorialStage(turn); }

	TutorialStage inMainPhase2() { phase = GameState.GamePhase.MAIN_2; return this; }

	/** What each deck is made up of under its {@code draws}; its cards repeat until there are enough. */
	TutorialStage decks(List<String> yours, List<String> cpus) { you.deck = yours; cpu.deck = cpus; return this; }

	TutorialStage hand(String... serials)         { you.hand      = List.of(serials); return this; }
	TutorialStage draws(String... serials)        { you.draws     = List.of(serials); return this; }
	TutorialStage breakZone(String... serials)    { you.breakZone = List.of(serials); return this; }
	TutorialStage cpuHand(String... serials)      { cpu.hand      = List.of(serials); return this; }
	TutorialStage cpuDraws(String... serials)     { cpu.draws     = List.of(serials); return this; }
	TutorialStage cpuBreakZone(String... serials) { cpu.breakZone = List.of(serials); return this; }
	/** The damage the player has taken, the first point first. */
	TutorialStage damage(String... serials)       { you.damage    = List.of(serials); return this; }
	/** The damage the CPU has taken, the first point first. */
	TutorialStage cpuDamage(String... serials)    { cpu.damage    = List.of(serials); return this; }

	/** Puts {@code serials} on the field of the player whose turn {@code turn} was, played in it. */
	TutorialStage played(int turn, String... serials) {
		seatOf(turn).field.put(turn, List.of(serials));
		return this;
	}

	/** The player's Limit Break deck, all of it face down, in the order its window shows it. */
	TutorialStage limitDeck(String... serials)    { you.limitDeck = List.of(serials); return this; }

	/** Gives the player {@code n} Crystals to start with. */
	TutorialStage crystals(int n) { you.crystals = n; return this; }

	/** Dulls the player's cards with these names, used earlier in the turn. */
	TutorialStage dull(String... names) { you.dull = List.of(names); return this; }

	/** Dulls the CPU's Forwards with these names. */
	TutorialStage cpuDull(String... names) { cpu.dull = List.of(names); return this; }

	/** Puts {@code damage}, taken earlier in the turn, on the CPU's Forward with this name. */
	TutorialStage cpuHurt(String name, int damage) { cpu.hurt.put(name, damage); return this; }

	/** Has the CPU play {@code card} in its next turn, by name, discarding {@code discards} for the CP. */
	TutorialStage cpuPlays(String card, String... discards) {
		plays.add(new TutorialGame.Play(card, List.of(discards)));
		return this;
	}

	/** Has the CPU attack with these Forwards one after another, by name: in its next turn, or in this one if it is the CPU's. */
	TutorialStage cpuAttacks(String... names) { attacks = List.of(names); return this; }

	/**
	 * Has the CPU block the player's attacks with these Forwards in turn, by name; {@link TutorialGame#NO_BLOCK}
	 * for none. Each needs a {@code pause}; an attack after the last of them is let through and needs none.
	 */
	TutorialStage cpuBlocks(String... names) { blocks = List.of(names); return this; }

	/**
	 * Gives the player priority when the CPU attacks with {@code attacker}, until they have played
	 * {@code card} from hand; both by name. It needs an {@code ask} to play the card, or the game never goes on.
	 */
	TutorialStage answer(String attacker, String card) { answers.put(attacker, card); return this; }

	private Seat seatOf(int turn) { return turn % 2 == 1 ? you : cpu; }

	/** Every card the stage uses. */
	Set<String> serials() {
		Set<String> all = new LinkedHashSet<>();
		for (Seat s : List.of(you, cpu)) {
			all.addAll(s.hand);
			all.addAll(s.draws);
			all.addAll(s.breakZone);
			all.addAll(s.damage);
			all.addAll(s.deck);
			all.addAll(s.limitDeck);
			s.field.values().forEach(all::addAll);
		}
		return all;
	}

	/** Replaces the game on {@code game} with this one. {@code print} makes a copy of the card with a serial. */
	void deal(TutorialGame game, Function<String, CardData> print) {
		game.deal(new TutorialGame.Deal(turn, phase, cardsOf(you, print), cardsOf(cpu, print),
				new TutorialGame.Script(List.copyOf(plays), attacks, blocks, Map.copyOf(answers))));
	}

	private static TutorialGame.Seat cardsOf(Seat s, Function<String, CardData> print) {
		List<String> deck = new ArrayList<>(s.draws);
		for (int i = 0; i < DECK_REST; i++) deck.add(s.deck.get(i % s.deck.size()));
		Map<Integer, List<CardData>> field = new TreeMap<>();
		s.field.forEach((turn, serials) -> field.put(turn, cards(serials, print)));
		return new TutorialGame.Seat(cards(s.hand, print), cards(deck, print), cards(s.limitDeck, print),
				cards(s.breakZone, print), cards(s.damage, print), field, s.dull, s.hurt, s.crystals);
	}

	private static List<CardData> cards(List<String> serials, Function<String, CardData> print) {
		return serials.stream().map(print).toList();
	}
}
