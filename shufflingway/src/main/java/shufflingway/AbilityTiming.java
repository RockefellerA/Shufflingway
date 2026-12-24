package shufflingway;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What an ability's text says about when it is worth using, for the CPU, which sweeps its abilities up in
 * its own Main Phase: whether what it does waits on something that has not happened yet. Each reading is
 * of the whole text, so an ability that does anything more is left to the other gates.
 */
final class AbilityTiming {

	private AbilityTiming() {}

	private static final String CHOICE   = "(?:Choose\\s+(?:up\\s+to\\s+)?\\d+\\s+[^.]*\\.\\s+)?";
	private static final String USE_NOTE = "(?:\\s*You\\s+can\\s+only\\s+use\\s+this\\s+ability\\s+[^.]*\\.)*\\s*";

	/** Being chosen, or being dealt damage, that an effect would keep from a card. */
	private static final Pattern SHIELDS = Pattern.compile("(?i)\\bcannot\\s+be\\s+chosen\\s+by\\b"
			+ "|\\bnext\\s+damage\\s+(?:dealt\\s+to|it\\s+deals\\s+to)\\b|\\bis\\s+dealt\\s+damage\\b[^.]*\\bdamage\\s+becomes\\s+0\\b"
			+ "|\\bis\\s+dealt\\s+damage\\b[^.]*\\breduce\\s+the\\s+damage\\b");

	/** Anything beside the shield, or a shield that outlasts the turn (2-103H Kain, 28-072L Rydia). */
	private static final Pattern MORE_THAN_A_SHIELD = Pattern.compile("(?i)\\+\\d+\\s+power|\\bpower\\s+(?:becomes|will)\\b"
			+ "|\\b(?:First\\s+Strike|Haste|Brave|draws?|activate|Select|Search|cast)\\b|\\bbecomes?\\s+a\\s+Forward\\b"
			+ "|\\bdeal\\s+(?!damage\\b)|\\bdeals\\s+(?:it|them|\\d)|\\bbreak\\s+(?:it|them|all)\\b|\\byour\\s+opponent's\\s+turn\\b"
			+ "|\\bnext\\s+turn\\b|\\bdoes\\s+not\\s+end\\b|\\bGain\\s+《");

	/**
	 * Whether {@code text} only shields a card for the turn — from being chosen, or from damage — which is
	 * worth something against an effect on the Stack or in a battle, and nothing before there is one.
	 */
	static boolean onlyShields(String text) {
		return SHIELDS.matcher(text).find() && !MORE_THAN_A_SHIELD.matcher(text).find();
	}

	private static final Pattern BARS_ATTACKS = Pattern.compile("(?is)^" + CHOICE
			+ "(?:Select\\s+1\\s+number\\.\\s+)?(?:(?:It|They|All\\s+Forwards\\s+of\\s+that\\s+cost)\\s+cannot\\s+attack"
			+ "|No\\s+Forwards?\\b[^.]*\\s+can\\s+attack)\\s+this\\s+turn\\." + USE_NOTE + "$");

	/** Whether {@code text} only keeps Forwards from attacking this turn, which on the CPU's own turn reaches nobody's attack but its own. */
	static boolean onlyBarsAttacks(String text) {
		return BARS_ATTACKS.matcher(text.trim()).matches();
	}

	private static final Pattern RAISES_DAMAGE = Pattern.compile("(?is)^" + CHOICE + "(?:If\\s+[^,.]+\\s+(?:deals|receives)\\s+damage\\b[^,.]*,\\s+"
			+ "(?:the\\s+damage\\s+increases|increase\\s+the\\s+damage)|During\\s+this\\s+turn,\\s+the\\s+damage\\s+dealt\\s+to\\s+it\\s+is\\s+increased)"
			+ "\\s+by\\s+\\d+\\s+instead\\." + USE_NOTE + "$");

	/** Whether {@code text} only adds to damage still to be dealt this turn. */
	static boolean onlyRaisesDamage(String text) {
		return RAISES_DAMAGE.matcher(text.trim()).matches();
	}

	private static final Pattern STRIPS_KEYWORDS = Pattern.compile("(?is)^(?:Choose\\s+1\\s+Forward(?:\\s+opponent\\s+controls)?\\.\\s+)?"
			+ "(?:Until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+)?(?:it\\s+loses|all\\s+the\\s+Forwards\\s+opponent\\s+controls\\s+lose)\\s+"
			+ "(?<lost>(?:Haste|First\\s+Strike|Brave|,|and|\\s)+?)(?:\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)?\\." + USE_NOTE + "$");

	/** Whether {@code text} only takes Haste, First Strike or Brave from Forwards for the turn. */
	static boolean onlyStripsKeywords(String text) {
		return STRIPS_KEYWORDS.matcher(text.trim()).matches();
	}

	/** Whether what {@link #onlyStripsKeywords} takes includes First Strike, the one of the three a blocker has a use for. */
	static boolean stripsFirstStrike(String text) {
		Matcher m = STRIPS_KEYWORDS.matcher(text.trim());
		return m.matches() && m.group("lost").toLowerCase(Locale.ROOT).contains("first");
	}

	/** "Dull all the Forwards …": every one the opponent controls, theirs with a keyword, or anyone's of a cost the controller's Jobs count (2-043C Hurdy). */
	static final Pattern DULLS_ALL = Pattern.compile("(?is)^Dull\\s+all\\s+the\\s+Forwards\\s+(?:"
			+ "with\\s+a\\s+cost\\s+equal\\s+to\\s+the\\s+number\\s+of\\s+Job\\s+(?<job>[^.]+?)\\s+you\\s+control"
			+ "|(?<keyword>with\\s+Haste,\\s+First\\s+Strike\\s+or\\s+Brave\\s+)?opponent\\s+controls)\\." + USE_NOTE + "$");

	private static final Pattern SHOWS_HAND = Pattern.compile("(?i)^Your\\s+opponent\\s+(?:shows|reveals)\\s+(?:his/her|his|her|their)\\s+hand\\.");

	/** Whether {@code text} opens by having the opponent show their hand, which everything after it is about. */
	static boolean opensOpponentsHand(String text) {
		return SHOWS_HAND.matcher(text.trim()).find();
	}

	private static final Pattern NAMES_FOR_ITSELF = Pattern.compile("(?is)^Name\\s+1\\s+Element\\b[^.]*\\.\\s+(?<who>[^.]+?)\\s+becomes\\s+the\\s+named\\s+"
			+ "Element(?:\\s+and\\s+Job)?\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\." + USE_NOTE + "$");

	/** Whether {@code text} only gives its own card a named Element, or Element and Job, for the turn. */
	static boolean onlyRenamesItself(String text) {
		return NAMES_FOR_ITSELF.matcher(text.trim()).matches();
	}

	private static final Pattern BREAKS_WITH_ITS_FOE = Pattern.compile(
			"(?is)^Break\\s+[^.]+?\\s+as\\s+well\\s+as\\s+the\\s+Forward\\s+that\\s+blocks\\s+or\\s+is\\s+blocked\\s+by\\s+[^.]+\\.$");

	/** Whether {@code text} breaks its own card along with the Forward it is in a battle with (2-114C Ninja). */
	static boolean breaksWithItsFoe(String text) {
		return BREAKS_WITH_ITS_FOE.matcher(text.trim()).matches();
	}

	/** "Cast 1 Summon … from your hand": without paying its cost, or for less. */
	static final Pattern CASTS_A_SUMMON_FROM_HAND = Pattern.compile("(?i)^Cast\\s+1\\s+Summon\\b[^.]*\\bfrom\\s+your\\s+hand\\b");
}
