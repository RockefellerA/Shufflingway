package shufflingway;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What an effect does to keep a card of its controller's safe for the turn: from being chosen, from
 * damage, from being broken — with any power it adds on the way. The CPU plays one in answer to an
 * effect on the Stack or in a battle, the two moments it is worth something.
 *
 * <p>Read clause by clause from the first word to the last, and only from the wordings below, so a text
 * this does not wholly understand is no protection: one the CPU misreads could be paid for and do nothing.
 *
 * @param reach       which cards it covers
 * @param group       the cards a {@link Reach#GROUP} covers, as a choice would name them ("Card Name
 *                    Cecil", "Job Dancer or Card Name Dancer"); {@code null} for every other reach
 * @param power       power it adds until the end of the turn
 * @param firstStrike whether it gives First Strike
 * @param dulls       whether it dulls the card too
 * @param hidden      whose choice it takes the card out of the reach of; {@code null}: nobody's
 * @param damage      whose damage it lessens; {@code null}: none
 * @param reduces     how much it takes off that damage, or {@link #TO_ZERO}
 * @param nextOnly    whether it lessens the next damage alone
 * @param underPower  whether it stops only damage less than the card's power
 * @param unbreakable whether the card cannot be broken at all
 * @param unbreakableByEffects whether it cannot be broken by an opposing effect that deals no damage
 * @param lasts       whether it outlasts the turn, and so is worth something before anything threatens
 * @param activates   whether it activates Forwards as well, which has a use of its own
 */
record Protection(Reach reach, String group, int power, boolean firstStrike, boolean dulls, From hidden, From damage,
		int reduces, boolean nextOnly, boolean underPower, boolean unbreakable, boolean unbreakableByEffects, boolean lasts,
		boolean activates) {

	/** Which cards a protection covers: its own card, the one it chooses, both, or the controller's Forwards or some of them. */
	enum Reach { SELF, CHOSEN, SELF_AND_CHOSEN, SELF_AND_GROUP, GROUP, ALL_OWN }

	/** What a protection is against: Summons, abilities, and the damage of a battle. */
	record From(boolean summons, boolean abilities, boolean battle) {
		boolean effect(boolean summon) { return summon ? summons : abilities; }
	}

	/** {@link #reduces} of a protection that makes the damage 0. */
	static final int TO_ZERO = Integer.MAX_VALUE;

	private static final Pattern NOTES = Pattern.compile("(?i)\\s*You\\s+can\\s+only\\s+use\\s+this\\s+ability\\s+[^.]*\\.");
	/** The clauses that say how long an effect holds, or that a value stands in for another. */
	private static final Pattern DURATION = Pattern.compile("(?i)\\s*\\b(?:(?:during|until\\s+the\\s+end\\s+of)\\s+(?:this|the)\\s+turn"
			+ "|until\\s+the\\s+end\\s+of\\s+your\\s+opponent's\\s+turn|this\\s+turn|instead)\\b,?");
	private static final Pattern LASTS = Pattern.compile("(?i)\\byour\\s+opponent's\\s+turn\\b|\\bnext\\s+turn\\b|\\bdoes\\s+not\\s+end\\b");

	private static final String EFFECTS = "(?:(?:a\\s+)?(?<summons>Summons?)(?:\\s+or\\s+(?:an\\s+)?(?<both>abilit(?:y|ies)))?|(?<abilities>abilities))";
	private static final String BY = "by\\s+(?:your\\s+opponent's\\s+)?(?:" + EFFECTS + "|(?<forward>a\\s+Forward))(?:\\s+of\\s+the\\s+named\\s+Element)?";

	/** Every text read so far, by the name of its card: the CPU asks of each ability many times a turn. */
	private static final Map<List<String>, Optional<Protection>> READ = new ConcurrentHashMap<>();

	/** {@code effectText}, printed on the card named {@code selfName}, as a protection, or {@code null} when it is none this reads. */
	static Protection of(String effectText, String selfName) {
		if (effectText == null || selfName == null) return null;
		return READ.computeIfAbsent(List.of(effectText, selfName), k -> Optional.ofNullable(read(effectText, selfName))).orElse(null);
	}

	private static Protection read(String effectText, String selfName) {
		String text = NOTES.matcher(effectText.trim()).replaceAll("");
		boolean lasts = LASTS.matcher(text).find();
		text = DURATION.matcher(text).replaceAll(" ").replaceAll("\\s+", " ").replaceAll(" ([.,])", "$1").trim();
		Reading r = new Reading(selfName);
		if (!r.clauses(text) || r.hidden == null && r.damage == null && !r.unbreakable && !r.unbreakableByEffects) return null;
		return new Protection(r.reach, r.group, r.power, r.firstStrike, r.dulls, r.hidden, r.damage, r.reduces, r.nextOnly,
				r.underPower, r.unbreakable, r.unbreakableByEffects, lasts, r.all);
	}

	/**
	 * What it does in a battle for the Forward it covers, or {@code null} when that is nothing: a shield
	 * against the damage of a Forward, a power boost.
	 */
	CombatTrick inBattle() {
		boolean lessens = damage != null && damage.battle() && !underPower;
		boolean shield = unbreakable || lessens && reduces == TO_ZERO;
		int less = lessens && reduces != TO_ZERO ? reduces : 0;
		if (!shield && less == 0 && power == 0 && !firstStrike) return null;
		return new CombatTrick(null, power, firstStrike, shield, dulls, unbreakable, false, less);
	}

	/** What is left of {@code hits} blows of {@code amount} each, dealt by a Summon or an ability to a card of {@code cardPower} it covers. */
	int leftOf(int amount, int hits, boolean bySummon, int cardPower) {
		if (damage == null || !damage.effect(bySummon) || underPower && amount >= cardPower + power) return amount * hits;
		int lessened = reduces == TO_ZERO ? 0 : Math.max(0, amount - reduces);
		return nextOnly ? lessened + amount * (hits - 1) : lessened * hits;
	}

	/** The clauses of one text, read from left to right. */
	private static final class Reading {
		private final List<Clause> clauses = new ArrayList<>();
		private Reach reach;
		private String group;
		private boolean chooses, all;
		int power, reduces;
		boolean firstStrike, dulls, nextOnly, underPower, unbreakable, unbreakableByEffects;
		From hidden, damage;

		private record Clause(Pattern pattern, Predicate<Matcher> read) {}

		Reading(String selfName) {
			String self = selfName.trim().replaceAll("([\\\\.*+?^${}()|\\[\\]])", "\\\\$1").replaceAll("\\s+", "\\\\s+");
			String who = "(?<who>(?<selfAndChosen>" + self + "\\s+and\\s+it)"
					+ "|(?<selfAndGroup>" + self + ")\\s+and\\s+the\\s+(?<with>[^\".,]+?)\\s+you\\s+control"
					+ "|(?<all>all\\s+the\\s+Forwards\\s+you\\s+control|the\\s+Forwards\\s+you\\s+control|a\\s+Forward\\s+you\\s+control)"
					+ "|an?\\s+(?<group>[^\".,]+?)\\s+you\\s+control|(?<named>Card\\s+Name\\s+(?:(?!by\\b)[^\".,\\s]+))"
					+ "|(?<self>" + self + ")|(?<it>it|they|him|her|this\\s+(?:Forward|Character)))";
			add("Choose 1 (?!Monster\\b)(?:(?!opponent\\b)[^.])+", m -> { chooses = true; return true; });
			add("Name 1 Element", m -> true);
			add("Activate all (?:the )?Forwards you control", m -> { all = true; return true; });
			add("Dull (?:it|" + self + ")", m -> dulls = true);
			add("Draw 1 card", m -> true);
			add("If the Forward is Card Name [^.]+", m -> true);
			add("(?:" + who + "\\s+)?cannot be chosen " + BY, m -> {
				hidden = from(m);
				return covers(m) && m.group("forward") == null;
			});
			add("(?:" + who + "\\s+)?cannot be broken by opposing Summons or abilities that don't deal damage",
					m -> covers(m) && (unbreakableByEffects = true));
			add("(?:" + who + "\\s+)?cannot be broken", m -> covers(m) && (unbreakable = true));
			add("the next damage dealt to " + who + "(?:\\s+" + BY + ")?,? (?:becomes 0|is reduced by (?<n>\\d+))",
					m -> covers(m) && lessens(m, true));
			add("reduce the next damage dealt to " + who + " by (?<n>\\d+)",
					m -> { damage = new From(true, true, true); nextOnly = true; reduces = Integer.parseInt(m.group("n")); return covers(m); });
			add("if " + who + " is dealt damage(?<under> less than (?:its|his|her) power)?(?:\\s+" + BY
					+ ")?, (?:the damage becomes 0|reduce the damage by (?<n>\\d+))", m -> {
				underPower = m.group("under") != null;
				return covers(m) && lessens(m, false);
			});
			add(who + " gains?(?= )", this::covers);
			add("gains?(?= )", m -> reach != null);
			add("\\+(?<n>\\d+) power", m -> { power += Integer.parseInt(m.group("n")); return true; });
			add("First Strike", m -> firstStrike = true);
			add("Brave|Haste", m -> true);
			add("(?<quote>[\"'])(?<inner>(?:(?!\\k<quote>)[^\"]|(?<=[a-z])'(?=[a-z]))+)\\k<quote>", m -> clauses(m.group("inner")));
		}

		private void add(String regex, Predicate<Matcher> read) {
			clauses.add(new Clause(Pattern.compile("(?i)" + regex.replace(" ", "\\s+")), read));
		}

		/** Reads {@code text} to its end; {@code false} at the first words that are no clause of a protection. */
		boolean clauses(String text) {
			int at = 0;
			while (true) {
				Matcher between = Pattern.compile("(?i)[\\s.,]*(?:and\\s+)?").matcher(text).region(at, text.length());
				if (between.lookingAt()) at = between.end();
				if (at >= text.length()) return true;
				boolean read = false;
				for (Clause c : clauses) {
					Matcher m = c.pattern().matcher(text).region(at, text.length());
					if (!m.lookingAt() || m.end() == at) continue;
					if (!c.read().test(m)) return false;
					at = m.end();
					read = true;
					break;
				}
				if (!read) return false;
			}
		}

		/** Takes in which card a clause is about; {@code false} when that is not who the text has been about so far. */
		private boolean covers(Matcher m) {
			if (m.group("who") == null) return reach != null;
			Reach on;
			if (m.group("selfAndChosen") != null)     on = Reach.SELF_AND_CHOSEN;
			else if (m.group("selfAndGroup") != null) { on = Reach.SELF_AND_GROUP; group = m.group("with"); }
			else if (m.group("all") != null)          on = Reach.ALL_OWN;
			else if (m.group("group") != null)        { on = Reach.GROUP; group = m.group("group"); }
			else if (m.group("named") != null)        { on = Reach.GROUP; group = m.group("named"); }
			else if (m.group("self") != null)         on = Reach.SELF;
			else if (reach != null)                   return true;
			else on = all ? Reach.ALL_OWN : chooses ? Reach.CHOSEN : Reach.SELF;
			if (reach != null && on != reach) return on == Reach.SELF && reach == Reach.SELF_AND_GROUP;
			reach = on;
			return on != Reach.SELF_AND_CHOSEN || chooses;
		}

		private boolean lessens(Matcher m, boolean next) {
			damage   = from(m);
			nextOnly = next;
			reduces  = m.group("n") == null ? TO_ZERO : Integer.parseInt(m.group("n"));
			return true;
		}

		/** Whose effects a "by …" names, or everyone's when it names nobody. */
		private static From from(Matcher m) {
			if (m.group("forward") != null) return new From(false, false, true);
			if (m.group("summons") != null) return new From(true, m.group("both") != null, false);
			if (m.group("abilities") != null) return new From(false, true, false);
			return new From(true, true, true);
		}
	}
}
