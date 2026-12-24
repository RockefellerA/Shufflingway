package shufflingway;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;

/** Pure static utilities for CP element-assignment during card payment. */
public class CpPaymentUtils {
	private CpPaymentUtils() {}

	/** Returns the first element of {@code source} that matches one of {@code playedElems}. */
	public static String contributingElement(CardData source, String[] playedElems) {
		for (String pe : playedElems)
			if (source.containsElement(pe)) return pe;
		return playedElems[0];
	}

	/**
	 * Returns the element of {@code source} that has the largest remaining deficit
	 * ({@code required - alreadyPaid}), so multi-element payment cards fill whichever
	 * requirement is still most needed rather than always defaulting to the first match.
	 */
	public static String contributingElement(CardData source, String[] playedElems,
			Map<String, Integer> cpByElem, Map<String, Integer> costByElem) {
		return contributingElement(source::containsElement, playedElems, cpByElem, costByElem);
	}

	/** As above, for a source known by the Elements it {@code makes} CP of ({@code MainWindow.cpElementsOf}). */
	public static String contributingElement(Predicate<String> makes, String[] playedElems,
			Map<String, Integer> cpByElem, Map<String, Integer> costByElem) {
		String best = null;
		int maxDeficit = Integer.MIN_VALUE;
		for (String pe : playedElems) {
			if (makes.test(pe)) {
				int deficit = costByElem.getOrDefault(pe, 0) - cpByElem.getOrDefault(pe, 0);
				if (deficit > maxDeficit) {
					maxDeficit = deficit;
					best = pe;
				}
			}
		}
		return best != null ? best : playedElems[0];
	}

	/**
	 * The CP of each Element a cast owes: 1 for each of the card's own {@code baseElems}, plus 1 for
	 * every entry of {@code extraElems} — a fixed extra cost's named tokens, one entry per token.
	 * Fina 8-060L (Wind) with her 《Wind》《Wind》《Wind》 surcharge owes 4 Wind.
	 */
	public static Map<String, Integer> requiredCpByElement(String[] baseElems, String[] extraElems) {
		Map<String, Integer> need = new java.util.LinkedHashMap<>();
		for (String e : baseElems) need.put(e, 1);
		if (extraElems != null) for (String e : extraElems) need.merge(e, 1, Integer::sum);
		return need;
	}

	/** How many Elements {@code paid} holds any CP of. */
	public static long elementsPaid(Map<String, Integer> paid) {
		return paid.values().stream().filter(n -> n > 0).count();
	}

	/** Whether {@code paid} has at least the CP of every Element {@code need} asks for. */
	public static boolean requiredCpMet(Map<String, Integer> paid, Map<String, Integer> need) {
		return need.entrySet().stream().allMatch(e -> paid.getOrDefault(e.getKey(), 0) >= e.getValue());
	}

	/**
	 * Whether dulling {@code backups} (1 CP each) and discarding {@code discards} (2 CP each) meets
	 * every per-element minimum in {@code needs} — the element half of a cost like 《Fire》, which a
	 * total alone cannot check. Each card is credited to whichever of its elements is still most
	 * short, the assignment {@code AbilityPaymentDialog} makes, so a multi-element card fills the
	 * requirement that needs it. Empty {@code needs} is always met.
	 */
	public static boolean elementNeedsMet(Iterable<CardData> backups, Iterable<CardData> discards,
			Map<String, Integer> needs) {
		return elementNeedsMet(backups, discards, needs, b -> List.of(b.elements()));
	}

	/** As above, with {@code backupMakes} giving the Elements each Backup can produce CP of. */
	public static boolean elementNeedsMet(Iterable<CardData> backups, Iterable<CardData> discards,
			Map<String, Integer> needs, Function<CardData, List<String>> backupMakes) {
		if (needs.isEmpty()) return true;
		Map<String, Integer> paid = elementCpPaid(backups, discards, needs, backupMakes);
		return needs.entrySet().stream().allMatch(e -> paid.getOrDefault(e.getKey(), 0) >= e.getValue());
	}

	/** Per element of {@code needs}, the CP {@code backups} and {@code discards} put toward it. */
	public static Map<String, Integer> elementCpPaid(Iterable<CardData> backups, Iterable<CardData> discards,
			Map<String, Integer> needs) {
		return elementCpPaid(backups, discards, needs, b -> List.of(b.elements()));
	}

	/** As above, with {@code backupMakes} giving the Elements each Backup can produce CP of. */
	public static Map<String, Integer> elementCpPaid(Iterable<CardData> backups, Iterable<CardData> discards,
			Map<String, Integer> needs, Function<CardData, List<String>> backupMakes) {
		String[] elems = needs.keySet().toArray(String[]::new);
		Map<String, Integer> paid = new java.util.LinkedHashMap<>();
		for (String e : elems) paid.put(e, 0);
		if (elems.length == 0) return paid;
		for (CardData c : backups) {
			if (c == null) continue;
			Predicate<String> makes = backupMakes.apply(c)::contains;
			if (matchesAnyElement(makes, elems))
				paid.merge(contributingElement(makes, elems, paid, needs), 1, Integer::sum);
		}
		for (CardData c : discards)
			if (c != null && matchesAnyElement(c, elems))
				paid.merge(contributingElement(c, elems, paid, needs), 2, Integer::sum);
		return paid;
	}

	/**
	 * Whether every element in {@code needed} can be given a CP source of its own from
	 * {@code sources}, each source being the set of those elements it could produce.
	 *
	 * <p>A source pays one element, not all of them: discarding a Fire/Ice card makes 2 CP of Fire
	 * <em>or</em> of Ice, and an any-element Backup makes 1 CP of one. So a Fire/Ice cost cannot be
	 * met by a single Fire/Ice discard, and asking each element separately whether some source
	 * could cover it says yes to exactly that. This is a bipartite matching, found by augmenting
	 * paths; {@code needed} is never more than a few elements.
	 */
	public static boolean distinctSourcesCover(List<String> needed, List<Set<String>> sources) {
		int[] paying = new int[sources.size()];   // element index each source is assigned, or -1
		Arrays.fill(paying, -1);
		for (int e = 0; e < needed.size(); e++)
			if (!assignSource(e, needed, sources, paying, new boolean[sources.size()])) return false;
		return true;
	}

	/** Every way to take {@code size} of {@code from}, the ones that take its earlier entries first. */
	public static List<Set<Integer>> choicesOf(List<Integer> from, int size) {
		if (size == 0) return List.of(Set.of());
		List<Set<Integer>> out = new ArrayList<>();
		for (int first = 0; first + size <= from.size(); first++)
			for (Set<Integer> rest : choicesOf(from.subList(first + 1, from.size()), size - 1)) {
				Set<Integer> choice = new LinkedHashSet<>();
				choice.add(from.get(first));
				choice.addAll(rest);
				out.add(choice);
			}
		return out;
	}

	/**
	 * How many different Elements of {@code elems} a payment can include, when CP of {@code banked}
	 * is already there and every one of {@code sources} pays a single Element of those it could
	 * produce — what Wol 9-121L's "you must use CP of 2 or more different Elements" is held to.
	 */
	public static int mostElementsPaid(List<String> elems, Collection<String> banked, List<Set<String>> sources) {
		List<String> open = new ArrayList<>(elems);
		open.removeAll(banked);
		int paid = elems.size() - open.size();
		int[] paying = new int[sources.size()];
		Arrays.fill(paying, -1);
		for (int e = 0; e < open.size(); e++)
			if (assignSource(e, open, sources, paying, new boolean[sources.size()])) paid++;
		return paid;
	}

	/** Finds element {@code e} a source, moving an earlier element to another source if that frees one. */
	private static boolean assignSource(int e, List<String> needed, List<Set<String>> sources,
			int[] paying, boolean[] tried) {
		for (int s = 0; s < sources.size(); s++) {
			if (tried[s] || !sources.get(s).contains(needed.get(e))) continue;
			tried[s] = true;
			if (paying[s] < 0 || assignSource(paying[s], needed, sources, paying, tried)) {
				paying[s] = e;
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether {@code sources} can pay the CP still {@code owed} in each Element, when every source
	 * puts all its CP towards one Element: a Backup's 1 CP, or a discard's 2, go to one of the
	 * Elements the card carries even when it carries several. {@code sources.get(i)} is the set of
	 * owed Elements source {@code i} could make and {@code sourceCp.get(i)} how much it makes; an
	 * Element owed 0 or less is already paid.
	 *
	 * <p>Summing each Element's sources on its own counts a Fire/Ice discard towards Fire and Ice
	 * at once, so 《Fire》《Fire》《Ice》 would look payable with that one card. This searches the
	 * assignments instead, which stays small: only a source able to make more than one owed
	 * Element branches.
	 */
	public static boolean elementCpCoverable(Map<String, Integer> owed, List<Set<String>> sources,
			List<Integer> sourceCp) {
		String[] elems = owed.keySet().toArray(String[]::new);
		int[] left = new int[elems.length];
		for (int e = 0; e < elems.length; e++) left[e] = owed.get(elems[e]);
		// The sources with the fewest Elements to choose between go first, so that what has to be
		// spent one way is settled before any branching.
		List<Integer> order = new ArrayList<>();
		for (int s = 0; s < sources.size(); s++) order.add(s);
		order.sort(Comparator.comparingInt(s -> sources.get(s).size()));
		return coverFrom(0, order, elems, left, sources, sourceCp);
	}

	/** {@link #elementCpCoverable} from the {@code at}-th source of {@code order} on. */
	private static boolean coverFrom(int at, List<Integer> order, String[] elems, int[] left,
			List<Set<String>> sources, List<Integer> sourceCp) {
		boolean paid = true;
		for (int e = 0; e < elems.length; e++) {
			if (left[e] <= 0) continue;
			paid = false;
			// Prune: the sources not yet spent must still be able to make what this Element is owed.
			int reachable = 0;
			for (int i = at; i < order.size(); i++)
				if (sources.get(order.get(i)).contains(elems[e])) reachable += sourceCp.get(order.get(i));
			if (reachable < left[e]) return false;
		}
		if (paid) return true;
		int s = order.get(at);
		boolean spent = false;
		for (int e = 0; e < elems.length; e++) {
			if (left[e] <= 0 || !sources.get(s).contains(elems[e])) continue;
			spent = true;
			left[e] -= sourceCp.get(s);
			boolean ok = coverFrom(at + 1, order, elems, left, sources, sourceCp);
			left[e] += sourceCp.get(s);
			if (ok) return true;
		}
		// Holding a source back never beats spending it on an Element still owed.
		return !spent && coverFrom(at + 1, order, elems, left, sources, sourceCp);
	}

	/**
	 * Takes back the sources a planned payment does not need. A discard makes 2 CP, so one added to
	 * make up the last 1 CP leaves a Backup dulled for nothing; and one added for its Element can make
	 * earlier sources needless. The hand cards go back first, then the Backups, each from the last
	 * picked: the planners add what they would rather keep last.
	 *
	 * @param stillPays whether what {@code dulls} and {@code discards} hold as it is asked pays the cost;
	 *                  a payment it refuses to begin with loses nothing
	 */
	static void takeBackSpares(List<Integer> dulls, List<Integer> discards, BooleanSupplier stillPays) {
		for (List<Integer> from : List.of(discards, dulls))
			for (int i = from.size() - 1; i >= 0; i--) {
				Integer source = from.remove(i);
				if (!stillPays.getAsBoolean()) from.add(i, source);
			}
	}

	/** Returns true if {@code source} contains any element from {@code playedElems}. */
	public static boolean matchesAnyElement(CardData source, String[] playedElems) {
		return matchesAnyElement(source::containsElement, playedElems);
	}

	/** As above, for a source known by the Elements it {@code makes} CP of. */
	public static boolean matchesAnyElement(Predicate<String> makes, String[] playedElems) {
		for (String pe : playedElems)
			if (makes.test(pe)) return true;
		return false;
	}

	/**
	 * Returns true when the card whose action ability is being paid for may also be dulled for CP
	 * toward that same ability.
	 *
	 * <p>It comes down to whether the ability spends the source's dull. A 《Dull》 cost does, so the
	 * one dull cannot also be sold for CP — letting it would settle both halves of a
	 * 《Fire》《Dull》 cost with a single dull, which is the bug this rule was written for. Without a
	 * 《Dull》 cost the source is an ordinary CP source like any other Backup on the row, and a
	 * Backup that the ability's own cost sacrifices (1-053C Summoner, 6-047C White Mage) is the case
	 * that makes it worth having: it is leaving the field regardless, so its dull is free money.
	 *
	 * <p>Both seats ask this one question — {@code AbilityPaymentDialog} when it decides which slots
	 * a human may click, {@code ComputerPlayer.p2PlanAbilityPayment} when it plans P2's payment.
	 * They disagreed once already, in P2's favour.
	 */
	public static boolean sourceCanFundOwnAbility(ActionAbility ability) {
		return !ability.requiresDull();
	}

	/**
	 * Returns true when {@code handCard} may be discarded from hand for CP: non-Light/Dark
	 * cards always may; Light/Dark cards only when a field grant ("You can discard [Light and
	 * Dark|Dark] Element cards from your hand to produce CP") covers their element.
	 *
	 * @param ldDiscardGrants the Light/Dark elements granted by the player's field cards
	 *                        (see {@code MainWindow.lightDarkDiscardGrants})
	 */
	public static boolean canDiscardForCp(CardData handCard, Set<String> ldDiscardGrants) {
		if (!handCard.isLightOrDark()) return true;
		for (String e : handCard.elements())
			if (ldDiscardGrants.contains(e)) return true;
		return false;
	}

	/**
	 * Whether a Backup carrying the Elements {@code carries} answers to may be dulled for CP towards
	 * {@code ability} — "You can only pay with CP produced by [Element] Backups to use this ability"
	 * (Tifa 20-077L) and "You can only pay with Fire CP, Ice CP, or Lightning CP …" (Hein 10-129L).
	 * True for an ability that prints neither.
	 */
	public static boolean backupMayPayFor(ActionAbility ability, Predicate<String> carries) {
		String backupElement = ability.cpBackupElement();
		if (backupElement != null && !backupElement.isEmpty() && !carries.test(backupElement)) return false;
		return ability.cpAllowedElements() == null
				|| Arrays.stream(ability.cpAllowedElements().split("\\|")).anyMatch(carries);
	}

	/** Whether {@code handCard} may be discarded for CP towards {@code ability}; see {@link #backupMayPayFor}. */
	public static boolean discardMayPayFor(ActionAbility ability, CardData handCard) {
		return ability.cpBackupElement() == null && backupMayPayFor(ability, handCard::containsElement);
	}

	/**
	 * Returns the parenthetical text for a payment dialog's hint, listing which hand cards may be
	 * discarded for CP.
	 *
	 * @param elem            the element being paid
	 * @param isLD            true when the cost is element-agnostic (Light/Dark card, or a cast that
	 *                        accepts any element). {@code elem} is then omitted from the list: it is
	 *                        irrelevant to eligibility, and naming Light or Dark there would wrongly
	 *                        imply those cards are discardable
	 * @param elemOnly        true when only cards of {@code elem} may be discarded ("you can only pay
	 *                        with [Element] CP")
	 * @param ldDiscardGrants the Light/Dark elements a field grant makes discardable. A grant is
	 *                        stated as the exclusion it lifts rather than appended as an extra
	 *                        clause: Spiritus (Dark only) narrows the text to "non-Light", and
	 *                        Tilika (both) removes the exclusion entirely
	 */
	public static String discardEligibility(String elem, boolean isLD, boolean elemOnly,
			Set<String> ldDiscardGrants) {
		if (elemOnly) return elem + " only";
		boolean light = containsIgnoreCase(ldDiscardGrants, "Light");
		boolean dark  = containsIgnoreCase(ldDiscardGrants, "Dark");
		if (light && dark) return (isLD ? "" : elem + ", ") + "including Light/Dark";
		String excluded = light ? "non-Dark" : dark ? "non-Light" : "non-Light/Dark";
		return (isLD ? "" : elem + ", ") + excluded;
	}

	/** Returns true if {@code values} holds {@code target}, ignoring case. */
	private static boolean containsIgnoreCase(Set<String> values, String target) {
		for (String v : values)
			if (v.equalsIgnoreCase(target)) return true;
		return false;
	}
}
