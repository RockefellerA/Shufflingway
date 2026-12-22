package shufflingway;

import static shufflingway.CardFilters.matchesAltBzType;
import static shufflingway.CpPaymentUtils.matchesAnyElement;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Cost and affordability rules: what a card actually costs to cast after modifiers,
 * and whether a player can pay for it.
 *
 * <p>Extracted from {@link MainWindow}, which keeps a one-line delegator for each
 * method so existing call sites are unaffected.  None of this logic touches Swing;
 * it reads board and turn state through {@code mw}.
 */
class CostCalculator {

	private final MainWindow mw;

	CostCalculator(MainWindow mw) {
		this.mw = mw;
	}

	/**
	 * Returns the effective cast cost of {@code card} after applying any active
	 * cost-reduction modifier that matches it.  Only the first matching modifier
	 * is applied (modifiers stack only when multiple fire independently).
	 */
	int effectiveCastCost(CardData card) {
		// Doublecast (Yuna): Summons with printed cost lower than the last Summon cast this turn cast free
		if (card.isSummon() && mw.p1DoublecastFreeSummons
				&& mw.p1DoublecastLastSummonCost >= 0 && card.cost() < mw.p1DoublecastLastSummonCost)
			return 0;
		int cost = castCostFor(card, true);
		for (CostReductionModifier m : mw.activeCostReductions) {
			if (m.matches(card)) return m.apply(cost);
		}
		return cost;
	}

	/**
	 * What {@code card} costs {@code isP1} to cast from hand under the card's own cost modifiers and
	 * the field's cost reductions — the part of {@link #effectiveCastCost} that belongs to a side.
	 *
	 * <p>The CPU prices its hand casts here. It used to plan and pay the printed cost, so a field
	 * discount such as Sterne Leonis's "The cost required to cast your Forwards is reduced by 1"
	 * never reached a P2 cast. P2's one-shot "next cast costs N less" discounts are taken off here too;
	 * P1's are {@link #effectiveCastCost}'s.
	 */
	int castCostFor(CardData card, boolean isP1) {
		int selfRed = 0;
		int selfInc = 0;
		int selfFloor = 0;
		Integer setTo = null;
		for (SelfCostModifier mod : card.selfCostModifiers()) {
			// A "becomes N" modifier replaces the printed cost rather than shifting it, so it is
			// kept out of the delta arithmetic — its scaling type is read only as the on/off test.
			if (mod.setsToCost() >= 0) {
				if (computeSelfCostUnits(mod, isP1) > 0) setTo = mod.setsToCost();
				continue;
			}
			int units = computeSelfCostUnits(mod, isP1);
			int delta = mod.amountPerUnit() * units;
			if (mod.isIncrease()) selfInc += delta;
			else {
				selfRed += delta;
				selfFloor = Math.max(selfFloor, mod.minCost());
			}
		}
		// The replacement stands in for the printed cost, then the ordinary reductions run on top —
		// they can only lower it further, so nothing can raise a cost back out of "becomes 0".
		int cost = (setTo != null ? setTo : card.cost()) + selfInc - selfRed;
		cost = Math.max(selfFloor, cost);
		cost = mw.applyFieldReductions(cost, card, isP1);
		if (!isP1)
			for (CostReductionModifier m : mw.p2ActiveCostReductions)
				if (m.matches(card)) return m.apply(cost);
		return cost;
	}

	/** Returns {@code true} if any card in P1's hand has self-cost modifiers that vary with game state. */
	boolean p1HandHasSelfCostModifiers() {
		for (CardData c : mw.gameState.getP1Hand())
			if (!c.selfCostModifiers().isEmpty()) return true;
		return false;
	}

	int computeSelfCostUnits(SelfCostModifier mod, boolean isP1) {
		List<CardData>   fwds  = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
		CardData[]       bkps  = isP1 ? mw.p1BackupCards  : mw.p2BackupCards;
		List<CardData>   bz    = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
		List<CardData>   dmg   = isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone();
		boolean summonCastFlag = mw.turn(isP1).summonCastThisTurn;

		return switch (mod.scalingType()) {
			case IF_CAST_SUMMON_THIS_TURN ->
				summonCastFlag ? 1 : 0;
			case IF_CAST_JOB_OR_NAME_THIS_TURN -> {
				Set<String> castJobs  = mw.turn(isP1).castJobsThisTurn;
				Set<String> castNames = mw.turn(isP1).castNamesThisTurn;
				yield (castJobs.contains(mod.param1().toLowerCase())
						|| castNames.contains(mod.param2().toLowerCase())) ? 1 : 0;
			}
			case IF_CONTROL_NAME -> {
				String name = mod.param1();
				String type = mod.param2();
				boolean fwdOk = type == null || "Forward".equalsIgnoreCase(type);
				boolean bkpOk = type == null || "Backup".equalsIgnoreCase(type);
				yield fwdOk && fwds.stream().anyMatch(f -> f.name().equalsIgnoreCase(name))
					|| bkpOk && Arrays.stream(bkps).filter(b -> b != null)
					         .anyMatch(b -> b.name().equalsIgnoreCase(name))
					? 1 : 0;
			}
			case IF_CONTROL_NAME_OR_NAME -> {
				String n1 = mod.param1(), n2 = mod.param2();
				// One unit whichever name answers, and one unit when both do: the printed condition
				// is "if you control", not "for each".
				yield fwds.stream().anyMatch(f -> f.name().equalsIgnoreCase(n1) || f.name().equalsIgnoreCase(n2))
					|| Arrays.stream(bkps).filter(b -> b != null)
					         .anyMatch(b -> b.name().equalsIgnoreCase(n1) || b.name().equalsIgnoreCase(n2))
					? 1 : 0;
			}
			case EACH_FORWARD ->
				fwds.size();
			case EACH_BACKUP ->
				(int) Arrays.stream(bkps).filter(b -> b != null).count();
			case EACH_FORWARD_WITH_CATEGORY -> {
				String cat = mod.param1();
				yield (int) fwds.stream()
						.filter(f -> cat.equalsIgnoreCase(f.category1()) || cat.equalsIgnoreCase(f.category2()))
						.count();
			}
			case EACH_FORWARD_WITH_JOB -> {
				String job = mod.param1();
				yield (int) (fwds.stream().filter(f -> f.hasJob(job)).count()
						+ Arrays.stream(bkps).filter(b -> b != null && b.hasJob(job)).count());
			}
			case EACH_FORWARD_WITH_JOB_OR_NAME -> {
				String job  = mod.param1();
				String name = mod.param2();
				yield (int) (fwds.stream().filter(f -> f.hasJob(job) || name.equalsIgnoreCase(f.name())).count()
						+ Arrays.stream(bkps).filter(b -> b != null
								&& (b.hasJob(job) || name.equalsIgnoreCase(b.name()))).count());
			}
			case EACH_DAMAGE_RECEIVED ->
				dmg.size();
			case EACH_NAME_IN_BZ -> {
				String name = mod.param1();
				yield (int) bz.stream()
						.filter(c -> c.name().equalsIgnoreCase(name))
						.count();
			}
			case PER_N_BZ_CARDS -> {
				int n = Integer.parseInt(mod.param1());
				yield bz.size() / n;
			}
			case EACH_OPPONENT_HAND_CARD ->
				(isP1 ? mw.gameState.getP2Hand() : mw.gameState.getP1Hand()).size();
		case IF_RECEIVED_N_DAMAGE_OR_MORE -> {
				int threshold = Integer.parseInt(mod.param1());
				yield dmg.size() >= threshold ? 1 : 0;
			}
		case IF_OPPONENT_FORWARD_BROKEN_THIS_TURN ->
				(mw.turn(isP1).turnOpponentFwdBroken) ? 1 : 0;
		case IF_CONTROL_N_OR_MORE_CATEGORY_TYPE -> {
				int n = Integer.parseInt(mod.param1());
				String[] parts = mod.param2().split("\\|", 2);
				String cat  = parts[0];
				String type = parts.length > 1 ? parts[1] : "Forward";
				long fwdCount = 0, bkpCount = 0;
				if ("Forward".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					fwdCount = fwds.stream()
							.filter(f -> cat.equalsIgnoreCase(f.category1()) || cat.equalsIgnoreCase(f.category2()))
							.count();
				if ("Backup".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					bkpCount = Arrays.stream(bkps)
							.filter(b -> b != null && (cat.equalsIgnoreCase(b.category1()) || cat.equalsIgnoreCase(b.category2())))
							.count();
				yield (fwdCount + bkpCount) >= n ? 1 : 0;
			}
		case EACH_CATEGORY_TYPE_CONTROLLED -> {
				String cat  = mod.param1();
				String type = mod.param2() == null || mod.param2().isBlank() ? "Forward" : mod.param2();
				long fwdCount = fwds.stream()
						.filter(f -> cat.equalsIgnoreCase(f.category1()) || cat.equalsIgnoreCase(f.category2()))
						.count();
				long bkpCount = 0;
				if ("Character".equalsIgnoreCase(type)) {
					bkpCount = Arrays.stream(bkps)
							.filter(b -> b != null)
							.filter(b -> cat.equalsIgnoreCase(b.category1()) || cat.equalsIgnoreCase(b.category2()))
							.count();
				}
				yield (int) (fwdCount + bkpCount);
			}
		case EACH_NAME_OR_NAME_CONTROLLED -> {
				String name1 = mod.param1();
				String name2 = mod.param2();
				yield (int) fwds.stream()
						.filter(f -> f.name().equalsIgnoreCase(name1) || f.name().equalsIgnoreCase(name2))
						.count();
			}
		case PER_N_FILTERED_BZ_CARDS -> {
				int n = Integer.parseInt(mod.param1());
				String spec = mod.param2() == null ? "" : mod.param2();
				String[] parts = spec.split("\\|", 2);
				String elemFilter = parts.length > 0 ? parts[0].trim() : "";
				String typeFilter = parts.length > 1 ? parts[1].trim() : "";
				long filtered = bz.stream().filter(c -> {
					if (!elemFilter.isEmpty() && !elemFilter.equalsIgnoreCase(c.element())) return false;
					if (!typeFilter.isEmpty() && !typeFilter.equalsIgnoreCase(c.type()))   return false;
					return true;
				}).count();
				yield (int) (filtered / n);
			}
		case EACH_CARD_CAST_THIS_TURN ->
				mw.turn(isP1).cardsCastThisTurn;
		case IF_OWN_JOB_PUT_INTO_BZ_THIS_TURN ->
				mw.turn(isP1).characterPutFromFieldToBzThisTurn(
						c -> CardFilters.meetsJobFilter(c, mod.param1())) ? 1 : 0;
		case IF_CONTROL_NONE_OF_TYPE -> {
				String type = mod.param1() == null ? "Forward" : mod.param1();
				long fwdCount = 0, bkpCount = 0, monCount = 0;
				List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				if ("Forward".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					fwdCount = fwds.size();
				if ("Backup".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					bkpCount = Arrays.stream(bkps).filter(b -> b != null).count();
				if ("Monster".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					monCount = mons.size();
				yield (fwdCount + bkpCount + monCount) == 0 ? 1 : 0;
			}
		case IF_OPPONENT_DISCARDED_THIS_TURN ->
				(mw.oppTurn(isP1).discardedByEffectThisTurn) ? 1 : 0;
		case IF_DRAWN_N_OR_MORE_THIS_TURN -> {
				int n = Integer.parseInt(mod.param1());
				yield (mw.turn(isP1).cardsDrawnThisTurn) >= n ? 1 : 0;
			}
		case IF_OPPONENT_DISCARDED_BY_ME_THIS_TURN ->
				(mw.turn(isP1).causedOpponentDiscardThisTurn) ? 1 : 0;
		case IF_OWN_FORWARD_FORMED_PARTY_THIS_TURN ->
				(mw.turn(isP1).formedPartyThisTurn) ? 1 : 0;
		case IF_OWN_FORWARD_ATTACKED_THIS_TURN ->
				isP1 == (mw.gameState.getCurrentPlayer() == GameState.Player.P1)
						&& !mw.attacksMadeThisTurn.isEmpty() ? 1 : 0;
		case IF_OPPONENT_HAND_N_OR_LESS -> {
				int n = Integer.parseInt(mod.param1());
				yield (isP1 ? mw.gameState.getP2Hand() : mw.gameState.getP1Hand()).size() <= n ? 1 : 0;
			}
		case EACH_TYPE_WITH_MIN_COST -> {
				int minCostVal = Integer.parseInt(mod.param1());
				String type = mod.param2() == null ? "Character" : mod.param2();
				long fwdCount = 0, bkpCount = 0;
				if ("Forward".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					fwdCount = fwds.stream().filter(f -> f.cost() >= minCostVal).count();
				if ("Backup".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					bkpCount = Arrays.stream(bkps)
							.filter(b -> b != null && b.cost() >= minCostVal).count();
				yield (int) (fwdCount + bkpCount);
			}
		case IF_OPPONENT_CONTROLS_MORE_TYPE -> {
				String type = mod.param1() == null ? "Forward" : mod.param1();
				List<CardData> oppFwds = isP1 ? mw.p2ForwardCards : mw.p1ForwardCards;
				CardData[]     oppBkps = isP1 ? mw.p2BackupCards  : mw.p1BackupCards;
				List<CardData> oppMons = isP1 ? mw.p2MonsterCards  : mw.p1MonsterCards;
				long selfCount = 0, oppCount = 0;
				if ("Forward".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type)) {
					selfCount += fwds.size();
					oppCount  += oppFwds.size();
				}
				if ("Backup".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type)) {
					selfCount += Arrays.stream(bkps).filter(b -> b != null).count();
					oppCount  += Arrays.stream(oppBkps).filter(b -> b != null).count();
				}
				if ("Monster".equalsIgnoreCase(type)) {
					List<CardData> selfMons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
					selfCount += selfMons.size();
					oppCount  += oppMons.size();
				}
				yield oppCount > selfCount ? 1 : 0;
			}
		case EACH_DISTINCT_OPPONENT_TYPE_ELEMENT -> {
				String type = mod.param1() == null ? "Character" : mod.param1();
				List<CardData> oppFwds = isP1 ? mw.p2ForwardCards : mw.p1ForwardCards;
				CardData[]     oppBkps = isP1 ? mw.p2BackupCards  : mw.p1BackupCards;
				Set<String> elems = new HashSet<>();
				if ("Forward".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					for (CardData f : oppFwds)
						for (String e : f.element().split("/")) elems.add(e.trim().toLowerCase());
				if ("Backup".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					for (CardData b : oppBkps)
						if (b != null) for (String e : b.element().split("/")) elems.add(e.trim().toLowerCase());
				yield elems.size();
			}
		case EACH_CRYSTAL_YOU_HAVE ->
				isP1 ? mw.gameState.getP1Crystals() : mw.gameState.getP2Crystals();
		case IF_CONTROL_CATEGORY_TYPE_NOT_ELEMENT -> {
				String[] catType = mod.param1().split("\\|", 2);
				String cat      = catType[0];
				String type     = catType.length > 1 ? catType[1] : "Forward";
				String excluded = mod.param2();
				Predicate<CardData> matches = c ->
						(cat.equalsIgnoreCase(c.category1()) || cat.equalsIgnoreCase(c.category2()))
						&& !mw.effectiveContainsElement(c, excluded);
				boolean found = false;
				if ("Forward".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					found = fwds.stream().anyMatch(matches);
				if (!found && ("Backup".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type)))
					found = Arrays.stream(bkps).filter(b -> b != null).anyMatch(matches);
				yield found ? 1 : 0;
			}
		case EACH_DISTINCT_BACKUP_ELEMENT -> {
				Set<String> distinctElems = new HashSet<>();
				for (CardData b : bkps) {
					if (b != null && b.element() != null && !b.element().contains("/"))
						distinctElems.add(b.element().toLowerCase());
				}
				yield distinctElems.size();
			}
		case EACH_ELEMENT_TYPE_CONTROLLED -> {
				String elem = mod.param1();
				String type = mod.param2() == null ? "Forward" : mod.param2();
				// "Character" is all three field rows, Monsters included — 22-009H Jecht's "for
				// each Fire Character you control". The Monster row used to be reached only by a
				// literal "Monster", so every one of the nine printings that says "Character" here
				// counted Forwards and Backups and quietly skipped Monsters.
				boolean anyCharacter = "Character".equalsIgnoreCase(type);
				long count = 0;
				if (anyCharacter || "Forward".equalsIgnoreCase(type))
					count += fwds.stream().filter(f -> mw.effectiveContainsElement(f, elem)).count();
				if (anyCharacter || "Backup".equalsIgnoreCase(type))
					count += Arrays.stream(bkps).filter(b -> mw.effectiveContainsElement(b, elem)).count();
				if (anyCharacter || "Monster".equalsIgnoreCase(type)) {
					List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
					count += mons.stream().filter(mn -> mw.effectiveContainsElement(mn, elem)).count();
				}
				yield (int) count;
			}
		case IF_N_OR_MORE_FORWARDS_LEFT_FIELD_THIS_TURN -> {
				int n = Integer.parseInt(mod.param1());
				yield (mw.turn(isP1).forwardsLeftFieldThisTurn) >= n ? 1 : 0;
			}
		case IF_CONTROL_N_OR_MORE_JOB -> {
				int n    = Integer.parseInt(mod.param1());
				String job = mod.param2();
				long count = fwds.stream().filter(f -> f.hasJob(job)).count()
						+ Arrays.stream(bkps).filter(b -> b != null && b.hasJob(job)).count();
				yield count >= n ? 1 : 0;
			}
		case IF_CONTROL_N_OR_MORE_JOB_TYPE -> {
				int n = Integer.parseInt(mod.param1());
				String[] parts = mod.param2().split("\\|", 2);
				String job  = parts[0];
				String type = parts.length > 1 ? parts[1] : "Forward";
				long count = 0;
				if ("Forward".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					count += fwds.stream().filter(f -> f.hasJob(job)).count();
				if ("Backup".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					count += Arrays.stream(bkps).filter(b -> b != null && b.hasJob(job)).count();
				yield count >= n ? 1 : 0;
			}
		case IF_ELEMENT_FORWARD_ENTERED_FIELD_THIS_TURN -> {
				String elem = mod.param1();
				yield (mw.turn(isP1).elementForwardsEnteredThisTurn)
						.stream().anyMatch(e -> elem.equalsIgnoreCase(e)) ? 1 : 0;
			}
		case IF_OPPONENT_CONTROLS_N_OR_MORE_TYPE -> {
				int n = Integer.parseInt(mod.param1());
				String type = mod.param2() == null ? "Forward" : mod.param2();
				List<CardData> oppFwds = isP1 ? mw.p2ForwardCards : mw.p1ForwardCards;
				CardData[]     oppBkps = isP1 ? mw.p2BackupCards  : mw.p1BackupCards;
				List<CardData> oppMons = isP1 ? mw.p2MonsterCards : mw.p1MonsterCards;
				long count = 0;
				if ("Forward".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					count += oppFwds.size();
				if ("Backup".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					count += Arrays.stream(oppBkps).filter(b -> b != null).count();
				if ("Monster".equalsIgnoreCase(type))
					count += oppMons.size();
				yield count >= n ? 1 : 0;
			}
		case IF_FORWARD_ENTERED_VIA_WARP_THIS_TURN ->
				(mw.turn(isP1).forwardEnteredViaWarpThisTurn) ? 1 : 0;
		case IF_N_OR_MORE_JOB_IN_BZ -> {
				int n    = Integer.parseInt(mod.param1());
				String job = mod.param2();
				long count = bz.stream().filter(c -> c.hasJob(job)).count();
				yield count >= n ? 1 : 0;
			}
		case IF_RECEIVED_EXACTLY_N_DAMAGE -> {
				int n = Integer.parseInt(mod.param1());
				yield dmg.size() == n ? 1 : 0;
			}
		case HIGHEST_COST_ELEMENT_FORWARD -> {
				String elem = mod.param1();
				yield fwds.stream()
						.filter(f -> elem.equalsIgnoreCase(f.element()))
						.mapToInt(CardData::cost)
						.max()
						.orElse(0);
			}
		case IF_CONTROL_N_OR_MORE_TYPE -> {
				int n = Integer.parseInt(mod.param1());
				String type = mod.param2() == null ? "Forward" : mod.param2();
				long fwdCount = 0, bkpCount = 0, monCount = 0;
				if ("Forward".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					fwdCount = fwds.size();
				if ("Backup".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					bkpCount = Arrays.stream(bkps).filter(b -> b != null).count();
				if ("Monster".equalsIgnoreCase(type)) {
					List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
					monCount = mons.size();
				}
				yield (fwdCount + bkpCount + monCount) >= n ? 1 : 0;
			}
		case IF_CONTROL_N_OR_MORE_ELEMENT_TYPE -> {
				int n = Integer.parseInt(mod.param1());
				String[] parts = mod.param2().split("\\|", 2);
				String elem = parts[0];
				String type = parts.length > 1 ? parts[1] : "Forward";
				long fwdCount = 0, bkpCount = 0, monCount = 0;
				if ("Forward".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					fwdCount = fwds.stream().filter(f -> elem.equalsIgnoreCase(f.element())).count();
				if ("Backup".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					bkpCount = Arrays.stream(bkps)
							.filter(b -> b != null && elem.equalsIgnoreCase(b.element())).count();
				if ("Monster".equalsIgnoreCase(type)) {
					List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
					monCount = mons.stream().filter(mn -> elem.equalsIgnoreCase(mn.element())).count();
				}
				yield (fwdCount + bkpCount + monCount) >= n ? 1 : 0;
			}
		case IF_BOTH_NAMES_IN_BZ -> {
				String name1 = mod.param1();
				String name2 = mod.param2();
				boolean has1 = bz.stream().anyMatch(c -> c.name().equalsIgnoreCase(name1));
				boolean has2 = bz.stream().anyMatch(c -> c.name().equalsIgnoreCase(name2));
				yield (has1 && has2) ? 1 : 0;
			}
		case PER_N_ELEMENT_TYPE_CONTROLLED -> {
				int n = Integer.parseInt(mod.param1());
				String[] parts = mod.param2().split("\\|", 2);
				String elem = parts[0];
				String type = parts.length > 1 ? parts[1] : "Forward";
				long fwdCount = 0, bkpCount = 0, monCount = 0;
				if ("Forward".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					fwdCount = fwds.stream().filter(f -> elem.equalsIgnoreCase(f.element())).count();
				if ("Backup".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
					bkpCount = Arrays.stream(bkps)
							.filter(b -> b != null && elem.equalsIgnoreCase(b.element())).count();
				if ("Monster".equalsIgnoreCase(type)) {
					List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
					monCount = mons.stream().filter(mn -> elem.equalsIgnoreCase(mn.element())).count();
				}
				yield (int) ((fwdCount + bkpCount + monCount) / n);
			}
		case IF_IS_YOUR_TURN ->
				(isP1 == (mw.gameState.getCurrentPlayer() == GameState.Player.P1)) ? 1 : 0;
		case IF_CONTROL_JOB_OR_NAME -> {
				String job  = mod.param1();
				String name = mod.param2();
				boolean found = fwds.stream().anyMatch(f -> f.hasJob(job) || name.equalsIgnoreCase(f.name()))
						|| Arrays.stream(bkps).filter(b -> b != null)
								.anyMatch(b -> b.hasJob(job) || name.equalsIgnoreCase(b.name()));
				yield found ? 1 : 0;
			}
		case EACH_MONSTER -> {
				List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				yield mons.size();
			}
		case IF_OPPONENT_CHARACTER_RETURNED_TO_HAND_THIS_TURN ->
				(mw.turn(isP1).turnOpponentCharReturnedToHand) ? 1 : 0;
		case IF_CONTROL_N_OR_MORE_JOB_OR_NAME -> {
				int n = Integer.parseInt(mod.param1());
				String[] parts = mod.param2().split("\\|", 2);
				String job  = parts[0];
				String name = parts.length > 1 ? parts[1] : "";
				long count = fwds.stream()
								.filter(f -> f.hasJob(job) || name.equalsIgnoreCase(f.name())).count()
						+ Arrays.stream(bkps).filter(b -> b != null
								&& (b.hasJob(job) || name.equalsIgnoreCase(b.name()))).count();
				yield count >= n ? 1 : 0;
			}
		case EACH_CARD_DRAWN_THIS_TURN ->
				mw.turn(isP1).cardsDrawnThisTurn;
		case IF_N_OR_MORE_CATEGORY_IN_BZ_AND_RFP -> {
				int n    = Integer.parseInt(mod.param1());
				String cat = mod.param2();
				Predicate<CardData> hasCat = c ->
						cat.equalsIgnoreCase(c.category1()) || cat.equalsIgnoreCase(c.category2());
				long bzCount  = bz.stream().filter(hasCat).count();
				List<CardData> rfp = isP1 ? mw.gameState.getP1RemovedFromGame() : mw.gameState.getP2RemovedFromGame();
				long rfpCount = rfp.stream().filter(hasCat).count();
				yield (bzCount + rfpCount) >= n ? 1 : 0;
			}
		case IF_NAME_IN_RFP -> {
				String name = mod.param1();
				// Ownership, not control: the removed-from-game zone is kept per owner, so the
				// controller's own half is exactly what "you own ... removed from the game" means.
				// Warp zone included — a warped copy is removed from the game just as a permanently
				// removed one is, and 29-087L Sephiroth's own Warp is the ordinary way a Sephiroth
				// gets there.
				List<CardData> rfp = isP1 ? mw.gameState.getP1RemovedFromGame() : mw.gameState.getP2RemovedFromGame();
				yield rfp.stream().anyMatch(c -> name.equalsIgnoreCase(c.name())) ? 1 : 0;
			}
		case IF_OWN_ELEMENT_OR_CATEGORY_PUT_INTO_BZ_THIS_TURN -> {
				String elem = mod.param1();
				String cat  = mod.param2();
				yield mw.turn(isP1).characterPutFromFieldToBzThisTurn(
						c -> (elem != null && c.containsElement(elem))
							|| (cat != null && CardFilters.meetsCategoryFilter(c, cat))) ? 1 : 0;
			}
		case IF_OPPONENT_CONTROLS_N_MORE_THAN_ME -> {
				int n = Integer.parseInt(mod.param1());
				String type = mod.param2() == null ? "Forward" : mod.param2();
				List<CardData> oppFwds = isP1 ? mw.p2ForwardCards : mw.p1ForwardCards;
				CardData[]     oppBkps = isP1 ? mw.p2BackupCards  : mw.p1BackupCards;
				List<CardData> oppMons = isP1 ? mw.p2MonsterCards : mw.p1MonsterCards;
				long selfCount = 0, oppCount = 0;
				if ("Forward".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type)) {
					selfCount += fwds.size();
					oppCount  += oppFwds.size();
				}
				if ("Backup".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type)) {
					selfCount += Arrays.stream(bkps).filter(b -> b != null).count();
					oppCount  += Arrays.stream(oppBkps).filter(b -> b != null).count();
				}
				if ("Monster".equalsIgnoreCase(type)) {
					List<CardData> selfMons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
					selfCount += selfMons.size();
					oppCount  += oppMons.size();
				}
				yield (oppCount - selfCount) >= n ? 1 : 0;
			}
		case EACH_JOB_OR_ELEMENT_TYPE_CONTROLLED -> {
				String job = mod.param1();
				String[] parts = mod.param2().split("\\|", 2);
				String elem = parts[0];
				String type = parts.length > 1 ? parts[1] : "Character";
				List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
				Predicate<CardData> fwdPred = f ->
						f.hasJob(job)
						|| (("Forward".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
							&& elem.equalsIgnoreCase(f.element()));
				Predicate<CardData> bkpPred = b ->
						b.hasJob(job)
						|| (("Backup".equalsIgnoreCase(type) || "Character".equalsIgnoreCase(type))
							&& elem.equalsIgnoreCase(b.element()));
				yield (int) (fwds.stream().filter(fwdPred).count()
						+ Arrays.stream(bkps).filter(b -> b != null).filter(bkpPred).count()
						+ mons.stream().filter(mn -> mn.hasJob(job)
								|| ("Monster".equalsIgnoreCase(type) && elem.equalsIgnoreCase(mn.element()))).count());
			}
		};
	}

	/** {@link #castRestrictionMet(CardData, boolean)} from P1's perspective. */
	boolean castRestrictionMet(CardData card) {
		return castRestrictionMet(card, true);
	}

	/**
	 * Returns {@code true} if the card's "You cannot cast X." / "You can only cast X …" restriction
	 * (if any) is satisfied by the current game state for the player casting it.
	 *
	 * <p>Every zone this reads — Forwards controlled, Break Zone contents, removed-from-game
	 * Summons, the <em>opponent's</em> hand — is taken from {@code isP1}'s side, so the CPU is held
	 * to the same conditions the player is.  The turn checks are likewise relative: "during your
	 * turn" means the caster's own turn, not P1's.
	 */
	boolean castRestrictionMet(CardData card, boolean isP1) {
		// Ahead of the printed restriction, and of the null check that skips it: this ban comes
		// from the board (19-101R Leviathan bounced a copy and barred the name), so a card with no
		// restriction of its own is just as subject to it.
		if (mw.castNameBanned(card.name(), isP1)) return false;
		// A cast is a play, so a play restriction binds it too.
		if (aliasPlayBlocked(card, isP1)) return false;
		return castRestrictionConditionsMet(card, isP1);
	}

	/**
	 * Whether a Summon or ability may put {@code card} onto {@code isP1}'s field as far as the
	 * restrictions printed with <em>play</em> go — the half of {@link #castRestrictionMet} that an
	 * effect is held to as well. Their FAQs: Rursan Arbiter 21-040R, Lyse 17-081H and Hooded Man
	 * 11-054R stay where they are while their pair is controlled, and Red XIII 20-021R "cannot be
	 * deployed through summons or abilities" without a Category VII Forward. A "cast" restriction
	 * ("You can only cast X during your turn") binds the cast alone and is not read here.
	 */
	boolean playRestrictionMet(CardData card, boolean isP1) {
		if (aliasPlayBlocked(card, isP1)) return false;
		return !card.hasOnlyPlayIfRestriction() || castRestrictionConditionsMet(card, isP1);
	}

	/**
	 * "You cannot play [Self] or Card Name X while already in control of either Character." — true
	 * while {@code isP1} controls a Character with either name, read off the card acting in each
	 * slot (a primed top card included).
	 */
	private boolean aliasPlayBlocked(CardData card, boolean isP1) {
		String alias = card.aliasPlayRestrictionName();
		if (alias == null) return false;
		List<CardData> chars = new ArrayList<>();
		int nFwd = (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).size();
		for (int i = 0; i < nFwd; i++) chars.add(isP1 ? mw.effectiveP1Forward(i) : mw.effectiveP2Forward(i));
		for (CardData b : isP1 ? mw.p1BackupCards : mw.p2BackupCards) if (b != null) chars.add(b);
		chars.addAll(isP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
		for (CardData c : chars)
			if (CardFilters.meetsCardNameFilter(c, card.name()) || CardFilters.meetsCardNameFilter(c, alias))
				return true;
		return false;
	}

	/** The conditions {@code card}'s {@link CastRestriction} states, read against {@code isP1}'s board. */
	private boolean castRestrictionConditionsMet(CardData card, boolean isP1) {
		CastRestriction cr = card.castRestriction();
		if (cr == null) return true;

		// "You cannot cast X." — never castable; only effects that put it onto the field work.
		if (cr.castProhibited()) return false;

		boolean ownTurn = (mw.gameState.getCurrentPlayer() == GameState.Player.P1) == isP1;

		if (cr.opponentTurnOnly() && ownTurn)  return false;
		if ((cr.yourTurnOnly() || cr.mainPhaseOnly()) && !ownTurn) return false;

		List<CardData> ownForwards = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
		if (cr.requiresNoForwards() && !ownForwards.isEmpty()) return false;
		if (cr.requiresAForward()   &&  ownForwards.isEmpty()) return false;

		List<CardData> opponentHand = isP1 ? mw.gameState.getP2Hand() : mw.gameState.getP1Hand();
		if (cr.maxOpponentHandSize() >= 0
				&& opponentHand.size() > cr.maxOpponentHandSize()) return false;

		List<CardData> bz = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
		if (!cr.requiredBZTypes().isEmpty()) {
			for (String requiredType : cr.requiredBZTypes()) {
				boolean found = switch (requiredType) {
					case "Forward" -> bz.stream().anyMatch(CardData::isForward);
					case "Backup"  -> bz.stream().anyMatch(CardData::isBackup);
					case "Monster" -> bz.stream().anyMatch(CardData::isMonster);
					case "Summon"  -> bz.stream().anyMatch(CardData::isSummon);
					default        -> false;
				};
				if (!found) return false;
			}
		}

		if (cr.minBZAndRfpSummons() > 0) {
			long bzSummons  = bz.stream().filter(CardData::isSummon).count();
			long rfpSummons = (isP1 ? mw.gameState.getP1RemovedFromGame() : mw.gameState.getP2RemovedFromGame())
					.stream().filter(CardData::isSummon).count();
			if (bzSummons + rfpSummons < cr.minBZAndRfpSummons()) return false;
		}

		// Nox Suzaku 15-130H. The same per-turn flag the ability-level restriction reads, so a
		// Forward lost this turn opens both, and the end of the turn shuts both.
		if (cr.requiresForwardPutToBZThisTurn() && !mw.turn(isP1).forwardPutToBZThisTurn) return false;

		// Sephiroth 11-130L. "Either player" is the larger of the two damage zones, not the caster's
		// own — the opponent taking four opens the cast just as the caster taking four does.
		if (cr.minEitherPlayerDamage() > 0
				&& Math.max(mw.gameState.getP1DamageZone().size(), mw.gameState.getP2DamageZone().size())
					< cr.minEitherPlayerDamage()) return false;

		if (cr.mustControlCondition() != null && !mw.controlConditionMet(cr.mustControlCondition(), isP1))
			return false;

		// "You must control Characters of cost 1, 2, 3, 4, 5 and 6" (Leo 16-126R) — one Character
		// per listed cost. A Character has a single cost, so no card can cover two of them.
		if (!cr.mustControlCosts().isEmpty()) {
			List<CardData> chars = new ArrayList<>(isP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
			for (CardData b : (isP1 ? mw.p1BackupCards : mw.p2BackupCards)) if (b != null) chars.add(b);
			chars.addAll(isP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
			for (int required : cr.mustControlCosts())
				if (chars.stream().noneMatch(c -> c.cost() == required)) return false;
		}

		return true;
	}

	boolean canAffordCard(CardData card, int excludeHandIdx) {
		return canAffordCard(card, excludeHandIdx, null, 0);
	}

	/**
	 * Like {@link #canAffordCard(CardData, int)} but on top of the card's own casting cost — used to
	 * pre-check a fixed-CP extra cost (e.g. "pay 《Wind》《2》 as an extra cost"). The surcharge's
	 * {@code extraGenericCost} and its named {@code extraRequiredElems}, one entry per token, are
	 * both added to the CP total, and each named token owes one more CP of its Element: Fina
	 * 8-060L's 《Wind》《Wind》《Wind》 needs 4 Wind CP in all, counted as the payment dialog counts it.
	 *
	 * <p>Counts what {@code StandardPaymentDialog} will accept, so the hand's playable ring and the
	 * dialog agree: every active Backup and every discardable card, the off-Element ones towards
	 * the generic part of the cost only. Two printed restrictions narrow that, as the dialog does —
	 * "You can only pay with [Element] CP to cast …" (13-075R Sakura) admits only sources of that
	 * Element, and "… only pay with CP produced by [Element] Backups …" (8-015H Bahamut, 24-083H
	 * Firion) admits no discards, and only Backups of that Element when one is named.
	 */
	boolean canAffordCard(CardData card, int excludeHandIdx, String[] extraRequiredElems, int extraGenericCost) {
		String   elemOnly = card.castElementOnly();
		String[] base     = elemOnly != null ? new String[]{ elemOnly } : card.elements();
		String[] elems = (extraRequiredElems == null || extraRequiredElems.length == 0) ? base
				: java.util.stream.Stream.concat(Arrays.stream(base), Arrays.stream(extraRequiredElems))
						.distinct().toArray(String[]::new);
		boolean offElementPays = elemOnly == null;
		// Non-null when only Backups may pay; non-empty when they must also be of that Element.
		String  backupElemOnly = card.cpBackupElement();
		boolean discardsPay    = backupElemOnly == null;
		List<CardData> hand  = mw.gameState.getP1Hand();
		Set<String> ldGrants = mw.lightDarkDiscardGrants(true);
		int totalGenerate = 0;
		int totalCostNeeded = effectiveCastCost(card) + extraGenericCost
				+ (extraRequiredElems == null ? 0 : extraRequiredElems.length);

		// A cost reduced to nothing is paid with nothing: the cast opens no payment, so the
		// per-Element minimum below, which is a rule about a payment, asks for no source. It had
		// held 20-013C Culinarian — free with 3 Fire Backups — back until a Fire card sat in hand
		// or a Fire Backup was active. An extra cost's own Elements still have to be paid.
		if (totalCostNeeded <= 0 && (extraRequiredElems == null || extraRequiredElems.length == 0))
			return true;

		// A Light or Dark card accepts CP of any Element, and so does a card a field ability lets be
		// paid that way (26-059R Llymlaen's Job The Twelve) — the payment dialog already took both.
		if ((card.isLightOrDark() || mw.isAnyElementCast(card, true)) && offElementPays) {
			// Any element pays — sum all banked CP and all available sources
			int totalExisting = mw.gameState.getP1CpByElement().values().stream().mapToInt(Integer::intValue).sum();
			for (int i = 0; i < hand.size() && discardsPay; i++) {
				if (i == excludeHandIdx) continue;
				if (CpPaymentUtils.canDiscardForCp(hand.get(i), ldGrants)) totalGenerate += 2;
			}
			if (!mw.backupCpSuppressed(true))
				for (int i = 0; i < mw.p1BackupCards.length; i++) {
					if (mw.p1BackupCards[i] != null && mw.p1BackupStates[i] == CardState.ACTIVE
							&& backupMayPay(mw.p1BackupCards[i], backupElemOnly))
						totalGenerate += 1;
				}
			return totalExisting + totalGenerate >= totalCostNeeded;
		}

		// Each element of the cost needs 1 CP of its own. Banked CP of an element covers it outright;
		// the rest must each be matched to a different source, since one discard or one Backup pays
		// one element however many it carries — see CpPaymentUtils.distinctSourcesCover.
		List<String> unbanked = new ArrayList<>();
		int totalExisting = 0;
		for (String e : elems) {
			int ex = mw.gameState.getP1CpForElement(e);
			totalExisting += ex;
			if (ex == 0) unbanked.add(e);
		}
		List<Set<String>> sources = new ArrayList<>();
		List<Integer> sourceCp = new ArrayList<>();   // what each of sources produces
		for (int i = 0; i < hand.size() && discardsPay; i++) {
			if (i == excludeHandIdx) continue;
			CardData h = hand.get(i);
			if (!CpPaymentUtils.canDiscardForCp(h, ldGrants)) continue;
			Set<String> producible = elementsProducible(elems, h::containsElement);
			if (producible.isEmpty() && !offElementPays) continue;
			totalGenerate += 2;
			sources.add(producible);
			sourceCp.add(2);
		}
		for (int i = 0; i < mw.p1BackupCards.length && !mw.backupCpSuppressed(true); i++) {
			if (mw.p1BackupCards[i] != null && mw.p1BackupStates[i] == CardState.ACTIVE
					&& backupMayPay(mw.p1BackupCards[i], backupElemOnly)) {
				CardData bkp = mw.p1BackupCards[i];
				String anyElemCat = bkp.backupCpAnyElementCategory();
				boolean isAnyElem = bkp.backupCpAnyElement()
						|| (bkp.backupCpAnyElementOfForwards() && !mw.p1ForwardCards.isEmpty())
						|| (!anyElemCat.isEmpty()
							&& (anyElemCat.equalsIgnoreCase(card.category1())
								|| anyElemCat.equalsIgnoreCase(card.category2())))
						|| mw.isGrantedAnyElementCp(bkp);
				if (isAnyElem) {
					totalGenerate += 1;
					sources.add(elementsProducible(elems, e -> true));
					sourceCp.add(1);
				} else {
					List<String> grantedSpecific = mw.getGrantedSpecificElementsCp(bkp);
					Set<String> producible = elementsProducible(elems,
							e -> mw.effectiveContainsElement(bkp, e) || grantedSpecific.contains(e));
					// An off-Element Backup still pays the generic part of the cost.
					if (!producible.isEmpty() || offElementPays) {
						totalGenerate += 1;
						sources.add(producible);
						sourceCp.add(1);
					}
				}
			}
		}
		if (!CpPaymentUtils.distinctSourcesCover(unbanked, sources)) return false;
		// An Element owed more than 1 CP — only an extra cost's tokens make one — needs that much
		// from what is banked in it and the sources able to make it.
		for (Map.Entry<String, Integer> need
				: CpPaymentUtils.requiredCpByElement(base, extraRequiredElems).entrySet()) {
			if (need.getValue() <= 1) continue;
			int available = mw.gameState.getP1CpForElement(need.getKey());
			for (int s = 0; s < sources.size(); s++)
				if (sources.get(s).contains(need.getKey())) available += sourceCp.get(s);
			if (available < need.getValue()) return false;
		}
		return totalExisting + totalGenerate >= totalCostNeeded;
	}

	/**
	 * Whether {@code bkp} may be dulled towards a cast restricted to "CP produced by [Element]
	 * Backups" — {@code backupElemOnly} from {@link CardData#cpBackupElement}. Any Backup may when
	 * it is {@code null} or empty; otherwise only one that is (or has become) that Element.
	 */
	boolean backupMayPay(CardData bkp, String backupElemOnly) {
		return backupElemOnly == null || backupElemOnly.isEmpty()
				|| mw.effectiveContainsElement(bkp, backupElemOnly);
	}

	/** The elements of {@code elems} a CP source could pay, by {@code produces}. */
	private static Set<String> elementsProducible(String[] elems, Predicate<String> produces) {
		Set<String> out = new LinkedHashSet<>();
		for (String e : elems) if (produces.test(e)) out.add(e);
		return out;
	}

	/** Returns {@code true} when P1 can pay the extra cost. */
	boolean canAffordExtraCost(CardData card, int handIdx, ExtraCost ec) {
		return switch (ec.type()) {
			case BZ_REMOVE    -> mw.gameState.getP1BreakZone().stream().filter(ec::matches).count() >= ec.count();
			case DISCARD_HAND -> mw.gameState.getP1Hand().size() > ec.count(); // must have cards beyond the one being cast
			case CP_X         -> true;
			// Crystals are checked against the player's own stock; the printed CP cost is asked
			// about separately by the menu item's canAffordCard call.
			case CRYSTAL      -> mw.playerCrystals(true) >= ec.count();
			case CP_FIXED     -> {
				String[] extraElems = ec.cpElements().stream().filter(e -> !e.isEmpty())
						.toArray(String[]::new);
				int extraGeneric = (int) ec.cpElements().stream().filter(String::isEmpty).count();
				yield canAffordCard(card, handIdx, extraElems, extraGeneric);
			}
		};
	}

	/**
	 * Returns true when the player can pay the alternate cast cost for {@code card},
	 * including satisfying any field-presence condition.
	 */
	boolean canAffordAltCost(CardData card, int handIdx) {
		// Condition check: "If you control a Card Name X or a Card Name Y"
		List<String> condNames = card.altConditionCardNames();
		if (!condNames.isEmpty() && condNames.stream().noneMatch(mw::hasCharacterNameOnField)) return false;

		if (mw.playerCrystals(true) < card.altCrystalCost()) return false;

		// Field removal check ("remove 1 Fire Backup you control from the game", and 18-123L Sonon's
		// Earth-and-Lightning pair, where one Backup can pay only one clause)
		List<CardData.AltFieldRemoval> fieldRemovals = card.altFieldRemovals();
		if (!fieldRemovals.isEmpty() && !mw.altFieldRemovalsPayable(fieldRemovals)) return false;

		// Break Zone removal reduction ("remove 4 Characters in your Break Zone from the game to reduce
		// the cost … by 4"). Unaffordable without the cards, as the reduced CP quoted is owed only then.
		CardData.AltBzRemovalReduction bzReduce = card.altBzRemovalReduction();
		if (bzReduce != null && !bzReduce.payableFrom(mw.gameState.getP1BreakZone())) return false;

		// Dull check ("dull 1 active Fire Job Class Zero Cadet Forward you control and 1 …")
		if (!mw.canPayAltDullCost(card)) return false;

		// Put-into-Break-Zone check ("put a total of 3 Forwards or Monsters you control into the
		// Break Zone"). Kefka 4-080L is the card being played, so it is not on the field to count
		// itself; every eligible card is a legitimate payment.
		CardData.AltPutToBzCost putToBz = card.altPutToBzCost();
		if (putToBz != null && mw.altPutToBzCandidates(putToBz, true).size() < putToBz.count())
			return false;

		// Put-into-Break-Zone cost reduction ("you may put 1 active Lightning Backup you control
		// into the Break Zone"). Unaffordable without the card to hand over, because the reduced
		// CP this menu item quotes is only owed once the price is paid.
		CardData.AltPutToBzReduction putToBzReduce = card.altPutToBzReduction();
		if (putToBzReduce != null
				&& mw.altPutToBzReductionCandidates(putToBzReduce).size() < putToBzReduce.count())
			return false;

		// Break Zone removal check
		List<String> bzReqs = card.altBzRemovals();
		if (!bzReqs.isEmpty()) {
			List<CardData> available = new ArrayList<>(mw.gameState.getP1BreakZone());
			for (String req : bzReqs) {
				String[] parts = req.split(" ", 2);
				String elem = parts[0], type = parts.length > 1 ? parts[1] : "";
				boolean found = false;
				for (int i = 0; i < available.size(); i++) {
					CardData c = available.get(i);
					if (c.containsElement(elem) && matchesAltBzType(c, type)) {
						available.remove(i); found = true; break;
					}
				}
				if (!found) return false;
			}
		}

		List<String> altElems = card.altCpElements();
		// Per-card removal (15-088H Vayne): priced at its best, every eligible Backup removed —
		// each is worth its reduction there and only 1 CP dulled, so no split does better. Those
		// Backups are then reserved, and cannot also be counted as CP below.
		CardData.AltFieldRemovalPerCard perCard = card.altFieldRemovalPerCard();
		Set<Integer> reserved = Set.of();
		if (perCard != null) {
			List<Integer> candidates = mw.altFieldRemovalPerCardCandidates(perCard);
			if (candidates.isEmpty()) return false;
			reserved = Set.copyOf(candidates);
			altElems = card.cpElementsReducedBy(perCard.reductionEach() * candidates.size());
		}
		if (altElems.isEmpty()) return true;

		// Count available CP sources (backup-only restriction respected)
		LinkedHashMap<String, Integer> needed = new LinkedHashMap<>();
		long genericNeeded = 0;
		for (String e : altElems) { if (e.isEmpty()) genericNeeded++; else needed.merge(e, 1, Integer::sum); }
		String[] elems = needed.keySet().toArray(String[]::new);

		int totalSources = 0;
		for (String e : elems) totalSources += mw.gameState.getP1CpForElement(e);
		for (int i = 0; i < mw.p1BackupCards.length && !mw.backupCpSuppressed(true); i++)
			if (mw.p1BackupCards[i] != null && mw.p1BackupStates[i] == CardState.ACTIVE && !reserved.contains(i)
					&& (genericNeeded > 0 || matchesAnyElement(mw.p1BackupCards[i], elems))) totalSources++;
		if (!card.altBackupOnlyCp()) {
			Set<String> ldGrants = mw.lightDarkDiscardGrants(true);
			for (int i = 0; i < mw.gameState.getP1Hand().size(); i++) {
				if (i == handIdx) continue;
				CardData h = mw.gameState.getP1Hand().get(i);
				if (CpPaymentUtils.canDiscardForCp(h, ldGrants)
						&& (genericNeeded > 0 || matchesAnyElement(h, elems))) totalSources += 2;
			}
		}
		return totalSources >= altElems.size();
	}

	/**
	 * Returns true if the player can afford the Warp alternate cost of {@code card}.
	 * Warp cost is a list of element CP requirements (e.g. ["Lightning"] = 1 Lightning CP).
	 */
	boolean canAffordWarpCost(CardData card, int handIdx) {
		List<String> warpCost = card.warpCost();
		if (warpCost.isEmpty()) return true;

		// Separate element-specific requirements from generic CP (empty-string entries).
		// A Fina-style grant collapses the whole cost to generic: no element requirement survives.
		boolean anyElem    = warpCostAnyElement(true);
		boolean hasGeneric = anyElem || warpCost.contains("");
		LinkedHashMap<String, Integer> needed = new LinkedHashMap<>();
		if (!anyElem) for (String e : warpCost) if (!e.isEmpty()) needed.merge(e, 1, Integer::sum);
		String[] elems = needed.keySet().toArray(String[]::new);
		int total = warpCost.size();

		boolean[] hasSrc = new boolean[elems.length];
		int available = 0;

		// Banked CP (element-specific)
		for (int ei = 0; ei < elems.length; ei++) {
			int b = mw.gameState.getP1CpForElement(elems[ei]);
			available += b;
			if (b > 0) hasSrc[ei] = true;
		}
		// Banked CP of any element counts toward generic
		if (hasGeneric) {
			available += mw.gameState.getP1CpByElement().values().stream().mapToInt(Integer::intValue).sum();
			for (int ei = 0; ei < elems.length; ei++)
				available -= mw.gameState.getP1CpForElement(elems[ei]); // avoid double-counting
		}

		// Undulled backups: matching backups satisfy element requirements;
		// any backup can cover generic CP
		for (int i = 0; i < mw.p1BackupCards.length && !mw.backupCpSuppressed(true); i++) {
			if (mw.p1BackupCards[i] == null || mw.p1BackupStates[i] != CardState.ACTIVE) continue;
			boolean matched = false;
			for (int ei = 0; ei < elems.length; ei++) {
				if (mw.effectiveContainsElement(mw.p1BackupCards[i], elems[ei])) {
					available++;
					hasSrc[ei] = true;
					matched = true;
					break;
				}
			}
			if (!matched && hasGeneric) available++;
		}

		// Non-L/D (or grant-covered L/D) hand cards always contribute 2 CP toward total
		List<CardData> hand = mw.gameState.getP1Hand();
		Set<String> ldGrants = mw.lightDarkDiscardGrants(true);
		for (int i = 0; i < hand.size(); i++) {
			if (i == handIdx) continue;
			CardData h = hand.get(i);
			if (!CpPaymentUtils.canDiscardForCp(h, ldGrants)) continue;
			available += 2;
			for (int ei = 0; ei < elems.length; ei++) {
				if (h.containsElement(elems[ei])) hasSrc[ei] = true;
			}
		}

		for (boolean s : hasSrc) if (!s) return false;
		return available >= total;
	}

	/**
	 * Returns true if the given player controls a card granting "Your Warp cost can be paid with
	 * CP of any Element." (Fina), which makes every element of the Warp cost payable by any CP.
	 */
	boolean warpCostAnyElement(boolean isP1) {
		for (CardData c : mw.playerForwardCards(isP1))
			if (c.warpCostAnyElement() && !mw.lostAbilitiesCards.contains(c)) return true;
		for (CardData c : mw.playerBackupCards(isP1))
			if (c != null && c.warpCostAnyElement() && !mw.lostAbilitiesCards.contains(c)) return true;
		for (CardData c : mw.playerMonsterCards(isP1))
			if (c.warpCostAnyElement() && !mw.lostAbilitiesCards.contains(c)) return true;
		return false;
	}

	/**
	 * True when {@code isP1} can currently pay an optional "if you don't pay 《…》" cost. Exactly one
	 * of the three forms applies: {@code crystals} Crystals, one CP of {@code element}, or
	 * {@code cp} generic CP.
	 */
	boolean canPayOptionalCost(boolean isP1, int cp, String element, int crystals) {
		if (crystals > 0)      return mw.playerCrystals(isP1) >= crystals;
		if (element != null)   return canAffordCpTokens(List.of(element), 1, isP1);
		if (cp > 0)            return canAffordCpTokens(Collections.nCopies(cp, ""), cp, isP1);
		return true;
	}

	/**
	 * Returns {@code true} if the player can afford the CP portion of an action
	 * ability's cost (element and generic CP only; Dull/S requirements are checked
	 * separately in the context-menu enable logic).
	 */
	boolean canAffordAbilityCost(ActionAbility ability, boolean isP1) {
		return canAffordAbilityCost(ability, isP1, ReservedCards.NONE);
	}

	/**
	 * Cards already spoken for by the parts of a cost that are not CP, so the CP check does not
	 * count them again. A card pays one part of a cost: a Backup dulled for a 《Dull》 cost cannot
	 * also be dulled for CP, and a hand card discarded for an 《S》 or a discard cost cannot also be
	 * discarded for CP. Both lists are compared by identity — {@code CardData} is a record, so two
	 * copies of one printing are {@code equals}.
	 *
	 * @param backups field cards the cost dulls
	 * @param hand    hand cards the cost discards
	 */
	record ReservedCards(List<CardData> backups, List<CardData> hand) {
		static final ReservedCards NONE = new ReservedCards(List.of(), List.of());

		boolean holdsBackup(CardData c)   { return holds(backups, c); }
		boolean holdsHandCard(CardData c) { return holds(hand, c); }

		private static boolean holds(List<CardData> cards, CardData c) {
			for (CardData x : cards) if (x == c) return true;
			return false;
		}
	}

	/**
	 * As {@link #canAffordAbilityCost(ActionAbility, boolean)}, leaving {@code reserved} out of the
	 * CP sources — Time Mage 1-049C's "《Ice》《Dull》" needs its Ice from somewhere other than Time
	 * Mage, which the 《Dull》 turns sideways.
	 */
	boolean canAffordAbilityCost(ActionAbility ability, boolean isP1, ReservedCards reserved) {
		List<String> cost = ability.cpCost();
		if (cost.isEmpty()) return true;
		int total = cost.size();
		if (ability.inlineCostReductionJob() != null)
			total = Math.max(0, total - mw.computeInlineReduction(ability.inlineCostReductionJob(),
					ability.inlineCostReductionExcludeName(), isP1));
		return canAffordCpTokens(cost, total, isP1, reserved, ability);
	}

	/**
	 * True when {@code isP1} could currently assemble a CP payment described by {@code cost} — one
	 * token per CP, {@code ""} for generic CP and an element name for element-specific CP. Counts
	 * CP already produced, active Backups and hand cards that could be discarded for 2 CP. Every
	 * named token owes 1 CP of its own Element, as {@code AbilityPaymentDialog} counts it: Ninja
	 * 2-115C's 《Lightning》《Lightning》 wants two Lightning CP, which one Lightning Backup and a
	 * Wind card in hand do not make however much CP they add up to.
	 *
	 * @param total the number of CP actually owed, which cost reductions may drop below {@code cost.size()}
	 */
	boolean canAffordCpTokens(List<String> cost, int total, boolean isP1) {
		return canAffordCpTokens(cost, total, isP1, ReservedCards.NONE);
	}

	/** As {@link #canAffordCpTokens(List, int, boolean)}, never counting a {@code reserved} card as a CP source. */
	boolean canAffordCpTokens(List<String> cost, int total, boolean isP1, ReservedCards reserved) {
		return canAffordCpTokens(cost, total, isP1, reserved, null);
	}

	/** As above, counting only the sources {@code ability} lets pay for it; {@code null} for no limit. */
	private boolean canAffordCpTokens(List<String> cost, int total, boolean isP1, ReservedCards reserved,
			ActionAbility ability) {
		if (cost.isEmpty()) return true;

		LinkedHashMap<String, Integer> owed = new LinkedHashMap<>();
		for (String e : cost) if (!e.isEmpty()) owed.merge(e, 1, Integer::sum);
		String[] elems = owed.keySet().toArray(String[]::new);

		// CP already produced is fixed in its Element: it pays that Element outright, and any of it
		// pays the generic part.
		int available = mw.playerCpByElem(isP1).values().stream().mapToInt(Integer::intValue).sum();
		for (String e : elems) owed.merge(e, -mw.playerCpForElem(isP1, e), Integer::sum);

		// Everything that could still make CP, each with the owed Elements it could make. Any of
		// them pays the generic part; only the ones that make an Element can pay that Element.
		List<Set<String>> sources = new ArrayList<>();
		List<Integer> sourceCp = new ArrayList<>();
		CardData[]  bkpCards  = mw.playerBackupCards(isP1);
		CardState[] bkpStates = mw.playerBackupStates(isP1);
		for (int i = 0; i < bkpCards.length && !mw.backupCpSuppressed(isP1); i++) {
			if (bkpCards[i] == null || bkpStates[i] != CardState.ACTIVE) continue;
			if (reserved.holdsBackup(bkpCards[i])) continue;
			CardData bkp = bkpCards[i];
			boolean isAnyElem = bkp.backupCpAnyElement()
					|| (bkp.backupCpAnyElementOfForwards() && !mw.playerForwardCards(isP1).isEmpty())
					|| mw.isGrantedAnyElementCp(bkp);
			List<String> grantedSpecific = isAnyElem ? List.of() : mw.getGrantedSpecificElementsCp(bkp);
			Predicate<String> makes = e -> isAnyElem
					|| mw.effectiveContainsElement(bkp, e) || grantedSpecific.contains(e);
			if (ability != null && !CpPaymentUtils.backupMayPayFor(ability, makes)) continue;
			sources.add(elementsProducible(elems, makes));
			sourceCp.add(1);
			available += 1;
		}
		Set<String> ldGrants = mw.lightDarkDiscardGrants(isP1);
		for (CardData h : mw.playerHand(isP1)) {
			if (!CpPaymentUtils.canDiscardForCp(h, ldGrants)) continue;
			if (reserved.holdsHandCard(h)) continue;
			if (ability != null && !CpPaymentUtils.discardMayPayFor(ability, h)) continue;
			sources.add(elementsProducible(elems, h::containsElement));
			sourceCp.add(2);
			available += 2;
		}
		return available >= total && CpPaymentUtils.elementCpCoverable(owed, sources, sourceCp);
	}

	/** Returns true if the player can afford the Priming cost of {@code card} (card is on the field, not in hand). */
	boolean canAffordPrimingCost(CardData card) {
		// The effective cost, not the printed one: Dion 29-106H's discount has to gate the menu item
		// as well as the payment, or it would offer a price the dialog then charges differently.
		List<String> cost = mw.effectivePrimingCost(card, true);
		if (cost.isEmpty()) return true;

		boolean hasGeneric = cost.contains("");
		LinkedHashMap<String, Integer> needed = new LinkedHashMap<>();
		for (String e : cost) if (!e.isEmpty()) needed.merge(e, 1, Integer::sum);
		String[] elems = needed.keySet().toArray(String[]::new);
		int total = cost.size();

		boolean[] hasSrc = new boolean[elems.length];
		int available = 0;

		for (int ei = 0; ei < elems.length; ei++) {
			int b = mw.gameState.getP1CpForElement(elems[ei]);
			available += b;
			if (b > 0) hasSrc[ei] = true;
		}
		if (hasGeneric) {
			available += mw.gameState.getP1CpByElement().values().stream().mapToInt(Integer::intValue).sum();
			for (int ei = 0; ei < elems.length; ei++) available -= mw.gameState.getP1CpForElement(elems[ei]);
		}
		for (int i = 0; i < mw.p1BackupCards.length && !mw.backupCpSuppressed(true); i++) {
			if (mw.p1BackupCards[i] == null || mw.p1BackupStates[i] != CardState.ACTIVE) continue;
			boolean matched = false;
			for (int ei = 0; ei < elems.length; ei++) {
				if (mw.effectiveContainsElement(mw.p1BackupCards[i], elems[ei])) { available++; hasSrc[ei] = true; matched = true; break; }
			}
			if (!matched && hasGeneric) available++;
		}
		List<CardData> hand = mw.gameState.getP1Hand();
		Set<String> ldGrants = mw.lightDarkDiscardGrants(true);
		for (CardData h : hand) {
			if (!CpPaymentUtils.canDiscardForCp(h, ldGrants)) continue;
			available += 2;
			for (int ei = 0; ei < elems.length; ei++) if (h.containsElement(elems[ei])) hasSrc[ei] = true;
		}
		for (boolean s : hasSrc) if (!s) return false;
		return available >= total;
	}
}
