package shufflingway;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import shufflingway.ComputerPlayer.Fighter;

/**
 * The battle arithmetic the CPU plans its attacks with, kept apart from any board: what a block on a
 * party can cost it, and whether its attacks force lethal through every way of blocking them
 * (HANDOFF-cpu-backlog.md item 6, and the gaps it left). Battles are fought with
 * {@link ComputerPlayer#battle}, which favours neither side, so the same search serves P1's attacks
 * on P2 as P2's on P1.
 */
final class CombatMath {

	private CombatMath() {}

	/**
	 * A block on a party that goes wrong for the party's side: the members the blocker's damage
	 * breaks, by index, and whether the blocker comes through it.
	 */
	record PartyLoss(List<Integer> broken, boolean blockerSurvives) {}

	/**
	 * The worst a block by {@code blocker} can do to the party {@code members}, when the blocker's
	 * controller spreads its damage — or {@code null} when no spread goes wrong. A spread goes wrong
	 * when it breaks a member and the blocker survives, or breaks members whose costs add up to more
	 * than the blocker's: a trade, but one that loses the dearer cards.
	 *
	 * <p>The rules of {@link MainWindow#resolvePartyBlockDamage}: the party deals its combined power
	 * as one blow; a party has First Strike only when every member does, and then a blocker it breaks
	 * deals nothing back; a blocker with First Strike against a party without it deals its spread
	 * first, and only the members left strike back. Of the bad spreads, the one returned leaves the
	 * blocker standing if any does, then breaks the most cost.
	 */
	static PartyLoss partyLoss(List<Fighter> members, int[] costs, Fighter blocker, int blockerCost) {
		List<Breakable> breakable = new ArrayList<>();
		for (int i = 0; i < members.size(); i++) breakable.add(new Breakable(members.get(i), costs[i], i));
		return partyLoss(members, breakable, blocker, blockerCost);
	}

	/**
	 * A card a blocker's damage to a party can break, and what it costs: the party's {@code member} of
	 * that index, or, at {@code -1}, one outside the party. {@code inReach} is whether the blocker's
	 * spread can reach it: a member that takes its own damage, or whoever takes a member's for it.
	 */
	record Breakable(Fighter fighter, int cost, int member, boolean inReach) {
		Breakable(Fighter fighter, int cost, int member) { this(fighter, cost, member, true); }
	}

	/**
	 * {@link #partyLoss(List, int[], Fighter, int)} where the blocker's damage breaks {@code breakable}
	 * rather than the members as they stand (Daisy 18-060H takes the damage of all of them): the
	 * indices of the loss are into it. {@code blockerCost} is likewise that of the card the blocker's
	 * side would lose. A blocker whose damage another card takes is never broken before it strikes.
	 */
	static PartyLoss partyLoss(List<Fighter> members, List<Breakable> breakable, Fighter blocker, int blockerCost) {
		return partyLoss(members, breakable, blocker, blockerCost, -1);
	}

	/**
	 * {@link #partyLoss(List, List, Fighter, int)} where the party's own blow on the blocker is dealt to
	 * the card at {@code returnedTo} in {@code breakable} instead (22-037R Alexander), on top of what the
	 * blocker deals it; {@code -1} when it is not. A blocker with First Strike turns back only what the
	 * members left standing deal.
	 *
	 * <p>One that breaks what it damages ({@link ComputerPlayer.Touch}) breaks a member with 1000 of its
	 * damage, and any member that does breaks the blocker, whatever they deal. Broken so, a member has
	 * struck all the same, even at a First Strike. The first member stands for a party that damages a
	 * blocker which breaks what damages it ({@link MainWindow#resolvePartyBlockDamage}).
	 */
	static PartyLoss partyLoss(List<Fighter> members, List<Breakable> breakable, Fighter blocker, int blockerCost,
			int returnedTo) {
		int n = breakable.size();
		boolean partyFirst = members.stream().allMatch(Fighter::firstStrike) && !blocker.firstStrike();
		boolean blockerFirst = blocker.firstStrike() && !members.stream().allMatch(Fighter::firstStrike);
		int total = members.stream().mapToInt(Fighter::power).sum();
		boolean blockerYields = !blocker.shielded() && !blocker.touch().stands();
		int stands = -1;   // the member a blocker that breaks its damagers breaks
		for (int i = 0; i < n; i++)
			if (breakable.get(i).member() == 0 && blocker.breaksItsDealer(total) && yields(breakable.get(i).fighter())) stands = i;
		PartyLoss worst = null;
		int worstCost = -1;
		for (int mask = stands < 0 ? 1 : 0; mask < (1 << n); mask++) {
			int need = 0, byAmount = 0, lost = 0, standing = total, touched = 0, inTheWay = 0;
			boolean reachable = true, strikesAWard = false;
			for (int i = 0; i < n; i++) {
				if ((mask & (1 << i)) == 0) continue;
				Breakable b = breakable.get(i);
				Fighter m = b.fighter();
				if (m.shielded() || !b.inReach() && i != returnedTo) { reachable = false; break; }
				lost += b.cost();
				if (i == returnedTo) continue;   // broken by its own side's blow, so it dealt it
				int left = Math.max(0, m.power() - m.damage()), least = Math.min(left, leastThatIsFelt(m));
				boolean gives = yields(m) && (blocker.touch().breaksWhatItHits() || m.touch().breaksOnceHit()) && least < left;
				need += gives ? least : left;
				byAmount += left;
				if (gives) touched |= 1 << i;
				strikesAWard |= m.touch().breaksWhatHitsIt();
				if (b.member() >= 0) { standing -= m.power(); inTheWay |= 1 << b.member(); }
			}
			// Short of breaking them by amount, those broken by what the damage sets off strike all the same.
			if (byAmount > blocker.power())
				for (int i = 0; i < n; i++)
					if ((touched & (1 << i)) != 0 && breakable.get(i).member() >= 0) {
						standing += breakable.get(i).fighter().power();
						inTheWay &= ~(1 << breakable.get(i).member());
					}
			int blow = blockerFirst ? standing : total;
			boolean deadly = false;
			for (int i = 0; i < members.size(); i++)
				deadly |= members.get(i).touch().breaksWhatItHits() && !(blockerFirst && (inTheWay & (1 << i)) != 0);
			if (reachable && returnedTo >= 0 && (mask & (1 << returnedTo)) != 0) {
				Breakable b = breakable.get(returnedTo);
				int left = deadly && yields(b.fighter()) ? 0 : b.fighter().power() - b.fighter().damage() - blow;
				if (left > 0 && !b.inReach()) reachable = false;
				need += Math.max(0, left);
			}
			if (!reachable || need > blocker.power()) continue;
			if (partyFirst && blocker.falls(blow)) continue;   // it never strikes back
			int broken = stands >= 0 && blow > 0 ? mask | 1 << stands : mask;
			if (broken != mask) lost += breakable.get(stands).cost();
			if (broken == 0) continue;
			boolean blockerBroken = blocker.loses(blow, deadly) || strikesAWard && blockerYields;
			if (blockerBroken && lost <= blockerCost) continue;
			boolean better = worst == null || (!blockerBroken && !worst.blockerSurvives())
					|| (!blockerBroken == worst.blockerSurvives() && lost > worstCost);
			if (!better) continue;
			List<Integer> names = new ArrayList<>();
			for (int i = 0; i < n; i++) if ((broken & (1 << i)) != 0) names.add(i);
			worst = new PartyLoss(names, !blockerBroken);
			worstCost = lost;
		}
		return worst;
	}

	/** Whether {@code f} gives way to an ability that breaks it without dealing damage. */
	private static boolean yields(Fighter f) { return !f.shielded() && !f.touch().stands(); }

	/** The least of a spread that damages {@code f} at all: 1000, on top of what lessens its next damage, kept as damage below 0. */
	private static int leastThatIsFelt(Fighter f) { return 1000 + Math.max(0, -f.damage()); }

	/** How far {@link #lethalOpener} searches before it gives up and reports no lethal. */
	static final int SEARCH_BUDGET = 200_000;

	/**
	 * The attacker to lead with that forces {@code hitsNeeded} unblocked attacks through
	 * {@code blockers} whatever the defender does, by index — or {@code -1} when the defender can always
	 * stop short of it, or the search ran past {@link #SEARCH_BUDGET}.
	 *
	 * <p>Each attacker attacks once, one at a time, in the order the attacker picks; against each,
	 * the defender takes the hit or blocks with any Forward still standing that {@code canBlock} allows
	 * ({@code canBlock[attacker][blocker]}). Blocking does not dull, so a blocker that survives can
	 * block again — carrying the damage it took, which is what lets a weaker attacker sent first
	 * leave it for a later one to break. Tricks, triggers and parties are not in the search.
	 */
	static int lethalOpener(List<Fighter> attackers, List<Fighter> blockers, boolean[][] canBlock, int hitsNeeded) {
		int[] cover = new int[blockers.size()];
		Arrays.fill(cover, -1);
		return lethalOpener(attackers, blockers, canBlock, cover, hitsNeeded);
	}

	/**
	 * {@link #lethalOpener(List, List, boolean[][], int)} where, for as long as it stands, the blocker at
	 * index {@code cover[b]} takes the damage blocker {@code b} is dealt ({@code -1}: none does). One
	 * may take that of several, so the damage it carries is shared between their blocks. A cover that
	 * cannot block is listed all the same, with {@code canBlock} false throughout. A blocker whose next
	 * damage goes to another card once ({@link Fighter#across}) takes none in the first battle it is
	 * dealt some; what that does to the other card is not in the search.
	 */
	static int lethalOpener(List<Fighter> attackers, List<Fighter> blockers, boolean[][] canBlock, int[] cover, int hitsNeeded) {
		if (hitsNeeded <= 0 || attackers.size() < hitsNeeded || attackers.size() > 30) return -1;
		Search s = new Search(attackers.toArray(new Fighter[0]), canBlock, cover);
		Fighter[] standing = blockers.toArray(new Fighter[0]);
		try {
			for (int a = 0; a < s.attackers.length; a++)
				if (!s.refuted(a, 0, standing, hitsNeeded)) return a;
		} catch (Search.OutOfBudget e) {
			return -1;
		}
		return -1;
	}

	private static final class Search {
		static final class OutOfBudget extends RuntimeException {
			OutOfBudget() { super(null, null, false, false); }
		}

		final Fighter[] attackers;
		final boolean[][] canBlock;
		final int[] cover;
		final Map<String, Boolean> memo = new HashMap<>();
		int nodes = 0;

		Search(Fighter[] attackers, boolean[][] canBlock, int[] cover) {
			this.attackers = attackers;
			this.canBlock = canBlock;
			this.cover = cover;
		}

		/** Whether the attackers not in {@code used} force {@code hits} more through {@code standing} (a gone blocker is null). */
		boolean forces(int used, Fighter[] standing, int hits) {
			if (hits <= 0) return true;
			if (attackers.length - Integer.bitCount(used) < hits) return false;
			if (++nodes > SEARCH_BUDGET) throw new OutOfBudget();
			String key = key(used, standing, hits);
			Boolean known = memo.get(key);
			if (known != null) return known;
			boolean wins = false;
			for (int a = 0; a < attackers.length && !wins; a++)
				if ((used & (1 << a)) == 0 && !refuted(a, used, standing, hits)) wins = true;
			memo.put(key, wins);
			return wins;
		}

		/** Whether the defender has an answer to attacker {@code a} that leaves the rest short. */
		boolean refuted(int a, int used, Fighter[] standing, int hits) {
			int next = used | (1 << a);
			if (!forces(next, standing, hits - 1)) return true;   // the hit is taken
			for (int b = 0; b < standing.length; b++) {
				if (standing[b] == null || !canBlock[a][b]) continue;
				Fighter[] after = standing.clone();
				int hit = cover[b] >= 0 && standing[cover[b]] != null && !standing[b].across() ? cover[b] : b;
				after[hit] = afterTaking(standing[hit], dealtTo(attackers[a], standing[b]), attackers[a].touch().breaksWhatItHits());
				if (brokenByWhatItHits(attackers[a], standing[b])) after[b] = null;
				if (!forces(next, after, hits)) return true;
			}
			return false;
		}

		private static String key(int used, Fighter[] standing, int hits) {
			StringBuilder sb = new StringBuilder().append(used).append(':').append(hits);
			for (Fighter f : standing) {
				sb.append(':').append(f == null ? -1 : f.damage());
				if (f != null && f.across()) sb.append('a');
			}
			return sb.toString();
		}
	}

	/**
	 * {@code blocker} after blocking {@code attacker}: {@code null} when the battle breaks it, else
	 * carrying the damage the attacker dealt — none from an attacker its First Strike broke first.
	 */
	static Fighter afterBlocking(Fighter attacker, Fighter blocker) {
		return brokenByWhatItHits(attacker, blocker) ? null
				: afterTaking(blocker, dealtTo(attacker, blocker), attacker.touch().breaksWhatItHits());
	}

	/** Whether {@code blocker} strikes an {@code attacker} that breaks what damages it (17-082R Lich), and gives way to that. */
	private static boolean brokenByWhatItHits(Fighter attacker, Fighter blocker) {
		boolean strikes = !(attacker.firstStrike() && !blocker.firstStrike() && blocker.falls(attacker.power()));
		return strikes && attacker.breaksItsDealer(blocker.power()) && yields(blocker);
	}

	/** What {@code attacker} deals to {@code blocker}'s side: nothing when a First Strike breaks it first. */
	private static int dealtTo(Fighter attacker, Fighter blocker) {
		boolean struckFirst = blocker.firstStrike() && !attacker.firstStrike();
		return struckFirst && attacker.falls(blocker.power()) ? 0 : attacker.power();
	}

	/** {@code f} once dealt {@code damage}, by one that breaks what it damages when {@code deadly}: {@code null} when that breaks it. */
	private static Fighter afterTaking(Fighter f, int damage, boolean deadly) {
		return damage <= 0 ? f : f.falls(damage, deadly) ? null : f.struck(damage);
	}
}
