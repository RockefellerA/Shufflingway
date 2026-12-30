package shufflingway;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a removal does to one chosen opposing Forward, read off an effect's text: damage, a break, power
 * lost until the end of the turn, or the power it has until then (cpu-decisions.md OT 6). The CPU plays one on
 * P1's turn when it breaks a Forward outright.
 *
 * <p>Read anchored end to end, from the wordings below alone, as {@link CombatTrick} is: a removal
 * misread could be paid for and break nothing.
 *
 * @param kind   what it does to the Forward
 * @param amount the damage dealt, the power lost or the power it comes to; 0 for a break
 */
record Removal(Kind kind, int amount) {

	enum Kind { DAMAGE, BREAK, POWER_LOSS, POWER_BECOMES, POWER_HALVES }

	private static final Pattern EX_BURST = Pattern.compile("(?i)^(?:\\[\\[ex\\]\\])?\\s*EX\\s+BURST\\s*(?:\\[\\[/\\]\\])?\\s*");

	/**
	 * Sentences a removal may end with that cost nothing: "Draw 1 card.", "If …, draw 1 card.", "This damage cannot be
	 * reduced.", and the note of when an ability can be used, which is asked before it is (26-093C Ninja).
	 */
	private static final Pattern HARMLESS_TAIL = Pattern.compile("(?i)^(?:\\s*(?:(?:If\\s+[^,.]+,\\s+)?draw\\s+\\d+\\s+cards?"
			+ "|This\\s+damage\\s+cannot\\s+be\\s+reduced|Freeze\\s+all\\s+the\\s+Forwards\\s+opponent\\s+controls|You\\s+can\\s+only\\s+use\\s+this\\s+ability\\s+[^.]*)\\.)*\\s*$");

	/** "choose 1 [filters] Forward / Character [opponent controls]." — never one of its controller's own. */
	private static final String CHOICE =
			"choose\\s+1\\s+(?:(?!you\\s+control)[^.])*?\\b(?:Forward|Character)\\b(?:(?!you\\s+control)[^.])*?\\.\\s+";

	private static final Pattern DAMAGE = Pattern.compile("(?is)^" + CHOICE
			+ "deal\\s+it\\s+(?<n>\\d+)\\s+damage\\s*\\.(?<rest>.*)$");

	private static final Pattern BREAK = Pattern.compile("(?is)^" + CHOICE + "break\\s+it\\s*\\.(?<rest>.*)$");

	/**
	 * A break the payoff gates on the chosen Forward's cost: "… If its cost is equal to or less than
	 * the number of Job Class Zero Cadet you control, break it." (25-078H Seven's Sadistic Spikes).
	 * Read only when the resolver can count the gate ({@link ActionResolverChoose#chosenCostGate}),
	 * since otherwise the break resolves as unread. Which Forwards it reaches is the gate's to say,
	 * and {@code ComputerPlayer.choiceReaches} asks it.
	 */
	private static final Pattern COST_GATED_BREAK = Pattern.compile("(?is)^" + CHOICE
			+ "If\\s+its\\s+cost\\s+is\\s+equal\\s+to\\s+or\\s+less\\s+than\\s+the\\s+number\\s+of\\s+[^,.]+?"
			+ "\\s+you\\s+control,\\s+break\\s+it\\s*\\.(?<rest>.*)$");

	/**
	 * A break gated on what the chosen Forward is or did: "… If it is dull or has received damage, break
	 * it." (27-031H Moomba). Read only when the resolver reads the condition ({@link
	 * ActionResolverChoose#pickConditionOf}); which Forwards meet it is {@code ComputerPlayer.choiceReaches}'s
	 * to ask, as for the gate on cost.
	 */
	private static final Pattern CONDITIONAL_BREAK = Pattern.compile("(?is)^" + CHOICE
			+ "(?<followup>If\\s+its?\\s+[^.]+,\\s+break\\s+it\\s*\\.)$");

	private static final Pattern POWER_LOSS = Pattern.compile("(?is)^" + CHOICE
			+ "(?:until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+it\\s+loses\\s+(?<n1>\\d+)\\s+power"
			+ "|it\\s+loses\\s+(?<n2>\\d+)\\s+power\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)\\s*\\.(?<rest>.*)$");

	/** "Its power becomes 4000 until the end of the turn." (17-060C Yagudo), "… it loses all its abilities and its power becomes 1000." (1-216S Wakka) */
	private static final Pattern POWER_BECOMES = Pattern.compile("(?is)^" + CHOICE
			+ "(?:until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+(?:it\\s+loses\\s+all\\s+its\\s+abilities\\s+and\\s+)?its\\s+power\\s+becomes\\s+(?<n1>\\d+)"
			+ "|its\\s+power\\s+becomes\\s+(?<n2>\\d+)\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)\\s*\\.(?<rest>.*)$");

	/** "Halve its power until the end of the turn (round down to the nearest 1000)." (30-092R Steiner) */
	private static final Pattern POWER_HALVES = Pattern.compile("(?is)^" + CHOICE
			+ "halve\\s+its\\s+power\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\s*\\(round\\s+down\\s+to\\s+the\\s+nearest\\s+1000\\)\\s*\\.(?<rest>.*)$");

	/** What {@link Kind#POWER_HALVES} leaves of {@code power}. */
	static int halved(int power) { return power / 2000 * 1000; }

	/** "… It cannot block this turn." / "… Dull it[ and Freeze it]." — a chosen Forward kept from blocking. */
	private static final Pattern DENIES_BLOCK = Pattern.compile("(?is)^" + CHOICE
			+ "(?:it\\s+cannot\\s+block\\s+this\\s+turn|dull\\s+it(?:\\s+and\\s+freeze\\s+it)?)\\s*\\.(?<rest>.*)$");

	/** "Deal N damage to the blocking Forward." / "Deal the blocking Forward N damage." / "… to the Forward that blocks X." */
	private static final Pattern DAMAGES_BLOCKER = Pattern.compile("(?is)^deal\\s+(?:(?<n1>\\d+)\\s+damage\\s+to\\s+"
			+ "(?:the\\s+blocking\\s+Forward|the\\s+Forward\\s+that\\s+blocks\\s+[^.]+?)|the\\s+blocking\\s+Forward\\s+(?<n2>\\d+)\\s+damage)"
			+ "\\s*\\.(?<rest>.*)$");

	private static final Pattern BREAKS_BLOCKER = Pattern.compile(
			"(?is)^break\\s+the\\s+(?:blocking\\s+Forward|Forward\\s+that\\s+blocks\\s+[^.]+?)\\s*\\.(?<rest>.*)$");

	/**
	 * Whether {@code effectText} keeps one chosen Forward from blocking — "it cannot block this turn",
	 * or dulled — read as {@link #of} reads a removal. Not a removal: once a block is made, dulling the
	 * blocker does not take it out of the battle, so this is asked only before blocks are declared.
	 */
	static boolean deniesBlock(String effectText) {
		if (effectText == null) return false;
		Matcher m = DENIES_BLOCK.matcher(EX_BURST.matcher(effectText.trim()).replaceFirst("").trim());
		return m.matches() && harmless(m.group("rest"));
	}

	/**
	 * The removal {@code effectText} deals the Forward blocking its source, with nothing chosen — the
	 * "When … is blocked" wordings (2-013C, 15-096C Noel, 6-088L Estinien) — or {@code null}.
	 */
	static Removal ofBlocker(String effectText) {
		if (effectText == null) return null;
		String text = EX_BURST.matcher(effectText.trim()).replaceFirst("").trim();
		Matcher m = DAMAGES_BLOCKER.matcher(text);
		if (m.matches() && harmless(m.group("rest")))
			return new Removal(Kind.DAMAGE, Integer.parseInt(m.group("n1") != null ? m.group("n1") : m.group("n2")));
		m = BREAKS_BLOCKER.matcher(text);
		if (m.matches() && harmless(m.group("rest"))) return new Removal(Kind.BREAK, 0);
		return null;
	}

	/** The removal {@code effectText} is, or {@code null} when it is none this reads. */
	static Removal of(String effectText) {
		if (effectText == null) return null;
		String text = EX_BURST.matcher(effectText.trim()).replaceFirst("").trim();
		Matcher m = DAMAGE.matcher(text);
		if (m.matches() && harmless(m.group("rest"))) return new Removal(Kind.DAMAGE, Integer.parseInt(m.group("n")));
		m = BREAK.matcher(text);
		if (m.matches() && harmless(m.group("rest"))) return new Removal(Kind.BREAK, 0);
		m = COST_GATED_BREAK.matcher(text);
		if (m.matches() && harmless(m.group("rest")) && ActionResolverChoose.chosenCostGate(text, null) != null)
			return new Removal(Kind.BREAK, 0);
		m = CONDITIONAL_BREAK.matcher(text);
		if (m.matches() && ActionResolverChoose.pickConditionOf(m.group("followup"), null) != null) return new Removal(Kind.BREAK, 0);
		m = POWER_LOSS.matcher(text);
		if (m.matches() && harmless(m.group("rest")))
			return new Removal(Kind.POWER_LOSS, Integer.parseInt(m.group("n1") != null ? m.group("n1") : m.group("n2")));
		m = POWER_BECOMES.matcher(text);
		if (m.matches() && harmless(m.group("rest")))
			return new Removal(Kind.POWER_BECOMES, Integer.parseInt(m.group("n1") != null ? m.group("n1") : m.group("n2")));
		m = POWER_HALVES.matcher(text);
		if (m.matches() && harmless(m.group("rest"))) return new Removal(Kind.POWER_HALVES, 0);
		return null;
	}

	private static boolean harmless(String rest) {
		return rest == null || HARMLESS_TAIL.matcher(rest).matches();
	}
}
