package shufflingway;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * A rule that can refuse a pick because of what has already been picked in the same selection.
 *
 * <p>Card text spells these as a rider on a multi-card choice — "up to 3 Job Warring Triad
 * <em>with different names</em>" (20-008H Kefka), "up to 4 Forwards of cost 2, <em>each of a
 * different Element</em>" (1-135L Golbez). The filters those selections already carry decide
 * which cards are <em>eligible</em>; this decides which combinations of them are <em>legal</em>,
 * which no per-card filter can express.
 *
 * <p>Enforced at pick time rather than by narrowing the pool before the window opens: every
 * eligible card stays on offer, and one that would collide simply will not select. That is what
 * lets a player take the copy they want when several share a name, and it is the rule
 * {@code CardPickerDialog}'s deck-search picker was already following for "with different names".
 */
public enum PickGate {

	/** No constraint — every eligible card can be added to any selection. */
	ANY,

	/** No two picks may share a name. */
	DISTINCT_NAMES,

	/**
	 * No two picks may share an <em>any</em> element. A multi-element card takes every element it
	 * carries out of play for the rest of the selection, and cannot itself be added once any one of
	 * its elements is spoken for — Fire/Ice blocks a later Fire pick and a later Ice pick alike, and
	 * a standing Fire pick blocks it.
	 */
	DISTINCT_ELEMENTS,

	/**
	 * No two picks may share a printed cost — "choose 2 Summons, <em>each with a different
	 * cost</em>, in your Break Zone" (13-110H Unei).
	 *
	 * <p>The printed cost, not an effective one: the cards this reads are in a Break Zone, where
	 * nothing is discounting anything.
	 */
	DISTINCT_COSTS,

	/**
	 * Both of the above at once — "search for up to 6 Summons, <em>each of a different Element and
	 * cost</em>" (11-061L Yuna, the one printing). A pick must clear the element rule and the cost
	 * rule, so a second Fire Summon is refused however it is priced, and a second cost-2 Summon is
	 * refused whatever its element.
	 */
	DISTINCT_ELEMENTS_AND_COSTS;

	/** Whether {@code candidate} may join a selection that already holds {@code picked}. */
	public boolean allows(List<CardData> picked, CardData candidate) {
		if (candidate == null) return false;
		switch (this) {
			case ANY -> { return true; }
			case DISTINCT_NAMES -> {
				for (CardData c : picked)
					if (c != null && c.name().equalsIgnoreCase(candidate.name())) return false;
				return true;
			}
			case DISTINCT_ELEMENTS -> {
				for (CardData c : picked)
					if (c != null && sharesAnyElement(c, candidate)) return false;
				return true;
			}
			case DISTINCT_COSTS -> {
				for (CardData c : picked)
					if (c != null && c.cost() == candidate.cost()) return false;
				return true;
			}
			case DISTINCT_ELEMENTS_AND_COSTS -> {
				return DISTINCT_ELEMENTS.allows(picked, candidate)
						&& DISTINCT_COSTS.allows(picked, candidate);
			}
		}
		return true;
	}

	/** True when the two cards have at least one element in common. */
	private static boolean sharesAnyElement(CardData a, CardData b) {
		for (String e : elementsOf(b))
			if (a.containsElement(e)) return true;
		return false;
	}

	/** The printed elements of {@code card}, which the model stores slash-separated. */
	static List<String> elementsOf(CardData card) {
		String raw = card.element();
		if (raw == null || raw.isBlank()) return List.of();
		return Arrays.stream(raw.split("/")).map(String::trim).filter(e -> !e.isEmpty()).toList();
	}

	/** The rider as a selection dialog should word it, or {@code ""} for {@link #ANY}. */
	public String hint() {
		return switch (this) {
			case ANY              -> "";
			case DISTINCT_NAMES   -> ", each with a different name";
			case DISTINCT_ELEMENTS-> ", each of a different Element";
			case DISTINCT_COSTS   -> ", each with a different cost";
			case DISTINCT_ELEMENTS_AND_COSTS -> ", each of a different Element and cost";
		};
	}

	/** The most cards of {@code pool} this gate lets a selection of up to {@code cap} hold at once. */
	public int maxSelectable(List<CardData> pool, int cap) {
		return largestPick(pool, cap).size();
	}

	/**
	 * A largest selection of up to {@code cap} cards this gate admits from {@code pool}, as ascending
	 * positions in it. Earlier cards are preferred among equals, so a shuffled pool gives a random one.
	 *
	 * <p>Not a pass that takes each card it can: a Fire Summon of cost 2 taken first rules out both the
	 * Fire one of cost 1 and the Ice one of cost 2, which together would have made one more, and so does
	 * a Fire/Ice card. The cards one rule lets a selection hold only one of (a name, a cost) are weighed
	 * together, and for each set of Elements spoken for, the longest selection that speaks for exactly
	 * those is kept — at most 256 of them.
	 */
	List<Integer> largestPick(List<CardData> pool, int cap) {
		Map<Object, List<Integer>> rivals = new LinkedHashMap<>();
		for (int i = 0; i < pool.size(); i++)
			if (pool.get(i) != null) rivals.computeIfAbsent(rivalKey(pool.get(i), i), k -> new ArrayList<>()).add(i);
		List<String> elements = new ArrayList<>();
		Map<Integer, List<Integer>> longest = new LinkedHashMap<>();
		longest.put(0, List.of());
		for (List<Integer> group : rivals.values()) {
			Map<Integer, List<Integer>> next = new LinkedHashMap<>(longest);
			longest.forEach((spoken, picks) -> {
				for (int i : group) {
					int mine = elementMask(pool.get(i), elements);
					if ((spoken & mine) != 0) continue;
					List<Integer> known = next.get(spoken | mine);
					if (known != null && known.size() > picks.size()) continue;
					List<Integer> longer = new ArrayList<>(picks);
					longer.add(i);
					next.put(spoken | mine, longer);
				}
			});
			longest = next;
		}
		List<Integer> best = List.of();
		for (List<Integer> picks : longest.values()) if (picks.size() > best.size()) best = picks;
		return List.copyOf(new TreeSet<>(best.subList(0, Math.min(Math.max(cap, 0), best.size()))));
	}

	/** What {@code card}, at {@code position}, shares with the cards no selection holds beside it, Elements aside. */
	private Object rivalKey(CardData card, int position) {
		return switch (this) {
			case ANY, DISTINCT_ELEMENTS -> position;
			case DISTINCT_NAMES -> card.name().toLowerCase(Locale.ROOT);
			case DISTINCT_COSTS, DISTINCT_ELEMENTS_AND_COSTS -> card.cost();
		};
	}

	/** One bit per Element of {@code card}, numbered as {@code known} lists them; none where Elements do not matter. */
	private int elementMask(CardData card, List<String> known) {
		if (this != DISTINCT_ELEMENTS && this != DISTINCT_ELEMENTS_AND_COSTS) return 0;
		int mask = 0;
		for (String element : elementsOf(card)) {
			String e = element.toLowerCase(Locale.ROOT);
			if (!known.contains(e)) known.add(e);
			mask |= 1 << known.indexOf(e);
		}
		return mask;
	}
}
