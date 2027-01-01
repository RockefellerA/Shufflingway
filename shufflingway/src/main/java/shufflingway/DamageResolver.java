package shufflingway;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Damage resolution: how much damage a source actually deals and a target actually
 * takes, after every shield, multiplier, reduction and redirect has been applied.
 *
 * <p>Extracted from {@link MainWindow}, which keeps a one-line delegator for each
 * method so existing call sites are unaffected.  None of this logic touches Swing;
 * it reads board and turn state through {@code mw}.
 */
class DamageResolver {

	private final MainWindow mw;

	DamageResolver(MainWindow mw) {
		this.mw = mw;
	}

	/**
	 * Applies all incoming-damage modifiers for {@code idx} and returns the final amount.
	 * One-time shields (next-damage-zero, next-damage-reduction) are consumed here.
	 * {@code fromAbility} is true when the damage source is an effect/summon, false for combat.
	 * {@code unreduced} bypasses all reductions: one-shot shields are still consumed but
	 * their reduction is not applied; persistent shields stay up and also do not reduce.
	 *
	 * <p>{@link #protections} reads the same sources to draw the damage trait tabs; a shield added
	 * here wants a line there, or the tab will not show it.
	 */
	int modifyIncomingDamage(boolean isP1, int idx, int rawAmount, boolean fromAbility, boolean unreduced) {
		return modifyIncomingDamage(isP1, ForwardTarget.CardZone.FORWARD, idx, rawAmount, fromAbility, unreduced);
	}

	/**
	 * Whether the ability damage now resolving is unreducible because its controller has
	 * "The damage dealt by your abilities to Forwards opponent controls cannot be reduced." on the
	 * field — Adelard 17-001H. {@code targetIsP1} is the side taking the damage; the carrier has to
	 * sit opposite it, and the ability has to be that same player's.
	 *
	 * <p>Summons are excluded: the printing says "abilities", and this mirrors the reading
	 * {@code nullifyAbilityOnlyDmgSet} already applies to a bare "ability".
	 */
	/**
	 * Whether the damage now resolving is the kind Auron 22-001R's shield answers — dealt by the
	 * <em>opposing</em> player's Summon or ability, rather than in combat or by the holder's own
	 * side.
	 *
	 * <p>{@code fromAbility} is true for a Summon as well as an ability, which is what the printed
	 * "Summons or abilities" wants; the side test is what "your opponent's" adds, read off the
	 * resolving source the same way {@link #abilityDamageUnreducibleByField} reads it.
	 */
	private boolean oppEffectShieldApplies(CardData card, boolean targetIsP1, boolean fromAbility) {
		if (card == null || !fromAbility) return false;
		boolean sourceIsP1 = mw.currentResolutionIsSummon
				? mw.currentSummonSourceIsP1 : mw.currentAbilitySourceIsP1;
		return sourceIsP1 != targetIsP1;
	}

	/**
	 * The card that is dealing the damage being resolved, whichever route it came by — the
	 * resolving Summon, the ability's source, the Forward an effect has deal it, or the Forward on
	 * the other side of the battle.
	 *
	 * <p>Nothing new is threaded through to answer this: {@code currentBattleAttacker} is already
	 * set around both combat call sites so the incoming-damage readers can inspect the opposing
	 * Forward, and the two ability-side fields have always been there.
	 *
	 * <p>{@code null} when the source is unknown, which a caller must read as "cannot tell" rather
	 * than as "not the card I am asking about".
	 */
	private CardData damageSourceCard(boolean fromAbility) {
		if (!fromAbility) return mw.currentBattleAttacker;
		if (effectDealer != null) return effectDealer.card();
		return mw.currentResolutionIsSummon ? mw.currentSummonSource : mw.currentAbilitySource;
	}

	/**
	 * The Forward dealing {@code subject} its battle damage: the Forward blocking it when it is the
	 * attacker, the attacker otherwise.
	 */
	private CardData battleDealerOf(CardData subject) {
		if (mw.p1BlockedByAttacker == subject && mw.p1BlockingIdx >= 0 && mw.p1BlockingIdx < mw.p1ForwardCards.size())
			return mw.p1ForwardCards.get(mw.p1BlockingIdx);
		if (mw.p2BlockedByAttacker == subject && mw.p2BlockingIdx >= 0 && mw.p2BlockingIdx < mw.p2ForwardCards.size())
			return mw.p2ForwardCards.get(mw.p2BlockingIdx);
		return mw.currentBattleAttacker;
	}

	/**
	 * Whether {@code dealer} is a Forward (or acts as one) with any of the keywords in
	 * {@code traitsText} — "Haste or First Strike" — read as it stands on the field now. One that
	 * has left the field has no keywords to read.
	 */
	private boolean dealerHasAnyTrait(CardData dealer, String traitsText) {
		Boolean side = mw.fieldSideOf(dealer);
		if (side == null || !(dealer.isForward() || mw.sourceIsActingForward(dealer))) return false;
		for (String t : traitsText.split("(?i)\\s+or\\s+")) {
			CardData.Trait trait = mw.traitFromName(t.trim());
			if (trait != null && mw.effectiveCardHasTrait(dealer, side, trait)) return true;
		}
		return false;
	}

	/**
	 * Whether the damage now being dealt is dealt "by a Forward". All battle damage is, and so is a
	 * Forward's own ability's: 5-042C Trickster's FAQ, "This doesn't apply just for attack or block".
	 * A Summon's is not, nor a Backup's or Monster's ability's unless it is acting as a Forward. A
	 * printed Forward that left the field to pay for the ability still dealt it.
	 */
	private boolean dealtByForward(boolean fromAbility) {
		return !fromAbility || abilityDealingForward() != null;
	}

	/** The Forward whose ability is dealing the damage, or {@code null} when it is anything else. */
	private CardData abilityDealingForward() {
		CardData dealer = effectDealer != null ? effectDealer.card()
				: mw.currentResolutionIsSummon ? null : mw.currentAbilitySource;
		return dealer != null && (dealer.isForward() || mw.sourceIsActingForward(dealer)) ? dealer : null;
	}

	/**
	 * Whether a Backup's ability is dealing the damage, for "is dealt damage by a Backup" (2-037R Jihl
	 * Nabaat). One put into the Break Zone to pay for the ability still dealt it.
	 */
	private boolean abilityDealtByBackup() {
		return !mw.currentResolutionIsSummon && mw.currentAbilitySource != null && mw.currentAbilitySource.isBackup();
	}

	private boolean abilityDamageUnreducibleByField(boolean targetIsP1, boolean fromAbility) {
		if (!fromAbility || mw.currentResolutionIsSummon) return false;
		if (mw.currentAbilitySource == null || mw.currentAbilitySourceIsP1 == targetIsP1) return false;
		boolean casterIsP1 = !targetIsP1;
		List<CardData> casterField = new ArrayList<>(casterIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards);
		for (CardData bkp : casterIsP1 ? mw.p1BackupCards : mw.p2BackupCards)
			if (bkp != null) casterField.add(bkp);
		casterField.addAll(casterIsP1 ? mw.p1MonsterCards : mw.p2MonsterCards);
		for (CardData src : casterField) {
			if (mw.lostAbilitiesCards.contains(src)) continue;
			for (FieldAbility fa : mw.effectiveFieldAbilities(src))
				if (AutoAbilityTriggers.FA_ABILITY_DAMAGE_TO_OPP_FORWARDS_UNREDUCIBLE
						.matcher(fa.effectText()).matches()) {
					mw.logEntry(src.name() + " — ability damage to opponent's Forwards cannot be reduced");
					return true;
				}
		}
		return false;
	}

	/** What the cards on either field add to damage dealt to any Forward: Palom 3-016H's 1000. */
	private int standingForwardDamageIncrease() {
		int more = 0;
		for (boolean side : new boolean[] {true, false})
			for (CardData c : mw.fieldCards(side)) {
				if (mw.lostAbilitiesCards.contains(c)) continue;
				for (FieldAbility fa : mw.effectiveFieldAbilities(c)) {
					Matcher m = AutoAbilityTriggers.FA_ANY_FORWARD_DAMAGE_INCREASE.matcher(fa.effectText().trim());
					if (!m.matches()) continue;
					more += Integer.parseInt(m.group("amount"));
					mw.logEntry(c.name() + " — damage to a Forward increased by " + m.group("amount"));
				}
			}
		return more;
	}

	/**
	 * Zone-aware variant: applies incoming-damage modifiers to a card acting as a Forward from any
	 * zone (a real Forward, or a Monster/Backup temporarily a Forward). A card acting as a Forward
	 * is a Forward for every eligible purpose, so the self- and field-wide protections apply to it.
	 */
	int modifyIncomingDamage(boolean isP1, ForwardTarget.CardZone zone, int idx, int rawAmount,
			boolean fromAbility, boolean unreduced) {
		CardData card = mw.fieldCombatant(isP1, zone, idx);
		if (card == null) return rawAmount;
		// "…or is dealt damage while dull, the damage becomes 0 instead" — a replacement, not a
		// reduction, so it applies to every source and is not lifted by the unreduced flag.
		if (mw.damageZeroedWhileDull(card)) {
			mw.logEntry(card.name() + " is dull — incoming damage becomes 0");
			return 0;
		}
		// 29-012H Neon's Runic and 23-024R Shiva, read here for the same reason and in the same
		// way: the marked source's damage "becomes 0 instead", so it is settled before any
		// multiplier below and is not lifted by the unreduced flag either.
		// The to-a-Forward form of the question, so 17-027R Shiva's narrower mark is read here and
		// not on the path to a player.
		CardData source = damageSource();
		if (fromAbility && mw.sourceDamageToForwardIsZeroedThisTurn(effectDamageDealer())) {
			mw.logEntry(effectDamageDealer().name() + " — its damage becomes 0 this turn");
			return 0;
		}
		// "If [card] deals damage … while dull, the damage becomes 0 instead" (2-124H Cagnazzo), here
		// for damage of an ability; outgoingCombatDamageBecomesZero asks it of battle damage.
		if (fromAbility && mw.damageZeroedWhileDull(source)) {
			mw.logEntry(source.name() + " is dull — its damage becomes 0");
			return 0;
		}
		// "The next damage it deals to a Forward becomes 0" (6-060H Lezaford) is spent by whichever comes
		// first, battle damage (outgoingCombatDamageBecomesZero) or that of an ability of its own.
		if (fromAbility && source != null && mw.nextOutgoingDmgZeroSet.remove(source)) {
			mw.logEntry(source.name() + " — its next damage becomes 0");
			return 0;
		}
		int amount = rawAmount * (mw.turn(isP1).forwardIncomingDmgMult)
		                       * mw.perCardIncomingDmgMultiplierMap.getOrDefault(card, 1);

		// Incoming damage increase (debuff) — applied regardless of reduction-disabled flag
		if (mw.incomingDmgIncreaseMap.containsKey(card))
			amount += mw.incomingDmgIncreaseMap.get(card);
		if (mw.globalForwardIncomingDmgIncrease > 0)
			amount += mw.globalForwardIncomingDmgIncrease;
		if (rawAmount > 0) amount += standingForwardDamageIncrease();

		// A Summon chosen for more damage this turn (Rydia 13-065R), whoever's Forward it hits
		if (fromAbility && effectDealer == null && mw.currentResolutionIsSummon && mw.currentSummonSource != null)
			amount += mw.summonDmgToForwardBoostThisTurn.getOrDefault(mw.currentSummonSource, 0);

		// Outgoing damage boost from caster's side field cards (e.g. Caetuna — Fire Summon +1000)
		if (fromAbility) amount = applyCasterSideElementSummonDamageBoosts(amount);
		// Outgoing damage boost from caster's side field cards when source is an Element Forward
		if (fromAbility) amount = applyCasterSideElementForwardDamageBoosts(amount);

		// Outgoing damage doubler from the source card's own field ability (ability damage to a Forward)
		if (fromAbility && source != null
				&& !mw.lostAbilitiesCards.contains(source)) {
			int doublerDmg = (damageSourceIsP1()
					? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size();
			for (FieldAbility fa : mw.effectiveFieldAbilities(source)) {
				// The printing's own "Damage N --" gate, read here where the FieldAbility still
				// carries it — the same check the combat and damage-to-opponent paths make.
				if (fa.damageThreshold() > 0 && doublerDmg < fa.damageThreshold()) continue;
				// The clause list, not the printed text alone: Kefka 23-004R prints his doubler inside
				// a self grant, and a granted copy has to double exactly as a printed one does.
				for (String clause : CardData.selfPassiveClauses(fa.effectText(), source.name())) {
					Matcher fam = AutoAbilityTriggers.FA_OUTGOING_DAMAGE_DOUBLER.matcher(clause);
					if (!fam.find() || !fam.group("card").trim().equalsIgnoreCase(source.name())) continue;
					if (!fam.group("target").toLowerCase().contains("forward")) continue;
					// 17-133S Scarmiglione doubles only against the Element he named. Read through
					// the effective Element so a card whose Element was overridden counts as what
					// it is now, which is what every other Element filter in the engine does.
					String telem = fam.group("telem");
					if (telem != null && !mw.effectiveContainsElement(card, telem)) continue;
					int before = amount;
					amount *= 2;
					mw.logEntry(source.name() + " — outgoing damage doubled (" + before + " → " + amount + ")");
				}
			}
		}

		// Self unconditional outgoing flat boost from the source card's own field ability
		// (ability damage to a Forward), e.g. Foulander's attack-trigger damage.
		if (fromAbility && source != null && (card.isForward() || mw.sourceIsActingForward(card))) {
			int boost = mw.selfOutgoingFlatBoostVsForward(source, damageSourceIsP1())
					+ mw.costBasedOutgoingBoost(source, card);
			if (damageSourceIsP1() != isP1)
				boost += mw.outgoingDmgToOpposingBoostMap.getOrDefault(source, 0);
			if (boost > 0) {
				int before = amount;
				amount += boost;
				mw.logEntry(source.name() + " — outgoing damage +" + boost
						+ " to Forward (" + before + " → " + amount + ")");
			}
		}

		// Source-based nullification (these block damage by type of source, not by reducing amount)
		if (fromAbility) {
			// Nullify the opponent's ability/summon damage (5-138C Moogle Knight)
			if (mw.nullifyAbilityDmgSet.contains(card) && oppEffectShieldApplies(card, isP1, fromAbility)) return 0;
			// Filter-based nullification: covers Forwards that entered the field after the shield resolved
			for (Predicate<CardData> f : (mw.turn(isP1).nullifyAbilityDmgFilters))
				if (f.test(card)) return 0;
			// Nullify ability-only damage (not Summons)
			if (!mw.currentResolutionIsSummon && mw.nullifyAbilityOnlyDmgSet.contains(card)) return 0;
			// The same, against the opponent's abilities only (17-127H Engelbert's grant).
			if (!mw.currentResolutionIsSummon && mw.nullifyOppAbilityOnlyDmgSet.contains(card)
					&& oppEffectShieldApplies(card, isP1, fromAbility)) return 0;
			// Summon damage only, which is all 6-125R Leviathan's third option stops. Its B-047 reprint
			// says "or an ability" and is one of the filters above.
			if (mw.currentResolutionIsSummon && mw.turn(isP1).forwardsTakeNoSummonDamage) return 0;
			// Element-scoped nullification (Hein ability): covers both targeted and AoE damage
			String nullifyElem = mw.nullifyElementDamageMap.get(card);
			if (nullifyElem != null) {
				CardData resCard = mw.currentResolutionIsSummon ? mw.currentSummonSource : mw.currentAbilitySource;
				if (resCard != null && mw.effectiveElements(resCard).contains(nullifyElem)) return 0;
			}
			// Element-scoped, ability-only nullification (Rubicante ability): Summons are not covered
			if (!mw.currentResolutionIsSummon) {
				String nullifyAbilityElem = mw.nullifyElementDamageAbilityOnlyMap.get(card);
				if (nullifyAbilityElem != null && mw.currentAbilitySource != null
						&& mw.effectiveElements(mw.currentAbilitySource).contains(nullifyAbilityElem)) return 0;
			}
			// Passive field ability: nullify Summon-only damage
			if (mw.currentResolutionIsSummon) {
				for (FieldAbility fa : card.fieldAbilities()) {
					Matcher m = AutoAbilityTriggers.FA_NULLIFY_SUMMON_DAMAGE.matcher(fa.effectText());
					if (m.find() && m.group("card").trim().equalsIgnoreCase(card.name())) return 0;
				}
			}

			// Passive field ability: nullify ability-source damage entirely (not Summons) — e.g. Philia
			if (!mw.currentResolutionIsSummon) {
				for (FieldAbility fa : card.fieldAbilities()) {
					Matcher m = AutoAbilityTriggers.FA_NULLIFY_ABILITY_DAMAGE.matcher(fa.effectText());
					if (m.find() && m.group("card").trim().equalsIgnoreCase(card.name())) {
						mw.logEntry(card.name() + " — ability damage nullified by field ability (→ 0)");
						return 0;
					}
				}
			}

			// Passive field ability: nullify opponent's non-Summon ability damage
			if (!mw.currentResolutionIsSummon && mw.currentAbilitySourceIsP1 != isP1) {
				for (FieldAbility fa : card.fieldAbilities()) {
					Matcher m = AutoAbilityTriggers.FA_NULLIFY_OPPONENT_ABILITY_DAMAGE.matcher(fa.effectText());
					if (m.find() && m.group("card").trim().equalsIgnoreCase(card.name())) {
						mw.logEntry(card.name() + " — opponent ability damage nullified by field ability (→ 0)");
						return 0;
					}
				}
			}

		}

		// Passive field ability: "If [card] is dealt damage by a Forward with Haste or First Strike,
		// the damage becomes 0 instead." (5-042C Trickster). Every route, not only battle: his FAQ —
		// "This doesn't apply just for attack or block" — counts that Forward's ability damage too.
		// The dealer is the Forward in battle with the card (its blocker, when the card attacked) or
		// the ability's source, its keywords read as they stand now. A Summon is not a Forward.
		CardData traitDealer = fromAbility
				? (effectDealer == null && mw.currentResolutionIsSummon ? null : source)
				: battleDealerOf(card);
		if (traitDealer != null) {
			for (FieldAbility fa : card.fieldAbilities()) {
				Matcher fam = AutoAbilityTriggers.FA_NULLIFY_TRAIT_FORWARD_DAMAGE.matcher(fa.effectText());
				if (!fam.find() || !fam.group("card").trim().equalsIgnoreCase(card.name())) continue;
				String traits = fam.group("trait1").trim()
						+ (fam.group("trait2") != null ? " or " + fam.group("trait2").trim() : "");
				if (dealerHasAnyTrait(traitDealer, traits)) {
					mw.logEntry(card.name() + " — damage nullified (" + traitDealer.name() + " has " + traits + ")");
					return 0;
				}
			}
		}

		if (unreduced || abilityDamageUnreducibleByField(isP1, fromAbility)) {
			// Consume one-shot shields so they are spent, but do not apply any reduction.
			// Persistent shields ("until end of turn") remain in place unchanged.
			mw.nextIncomingDmgZeroSet.remove(card);
			if (oppEffectShieldApplies(card, isP1, fromAbility)) mw.nextOppEffectDmgZeroSet.remove(card);
			if (fromAbility) mw.nextEffectDmgZeroSet.remove(card);
			if (!fromAbility || abilityDealingForward() != null) mw.nextForwardDmgZeroSet.remove(card);
			// The shield is spent but reduced nothing, so its bill is dropped with it rather than
			// charged: Cecil takes damage for a hit he softened, not for one that went through.
			mw.nextIncomingDmgReduceMap.remove(card);
			mw.nextIncomingDmgReduceKickbackMap.remove(card);
			if (fromAbility) mw.nextAbilityDmgReduceMap.remove(card);
			return amount;
		}

		// If damage reductions are disabled for this side, skip all target-side protections
		if (mw.turn(isP1).dmgReductionDisabled) return amount;

		// For the rest of the turn: every incoming damage = 0 (5-081C Cockatrice). Read before the
		// one-shot below and without removing, so a Forward carrying both does not spend the
		// single-use shield on a hit this one was already going to stop.
		if (mw.allIncomingDmgZeroThisTurnSet.contains(card)) return 0;

		// One-time: next incoming damage = 0
		if (mw.nextIncomingDmgZeroSet.remove(card)) return 0;

		// The same, scoped to the opposing player's Summons and abilities (Auron 22-001R). Combat
		// damage passes it untouched and, just as importantly, does not spend it.
		if (oppEffectShieldApplies(card, isP1, fromAbility)
				&& mw.nextOppEffectDmgZeroSet.remove(card)) return 0;
		if (fromAbility && mw.nextEffectDmgZeroSet.remove(card)) return 0;
		if ((!fromAbility || abilityDealingForward() != null) && mw.nextForwardDmgZeroSet.remove(card)) return 0;

		// One-time: next incoming damage reduced by N
		if (mw.nextIncomingDmgReduceMap.containsKey(card)) {
			amount = Math.max(0, amount - mw.nextIncomingDmgReduceMap.remove(card));
			// Cecil 9-109H's shield bills him for softening the hit. Queued, not dealt: this method
			// is arithmetic, and the kickback is damage that can break a Forward.
			MainWindow.ShieldKickback owed = mw.nextIncomingDmgReduceKickbackMap.remove(card);
			if (owed != null) mw.pendingShieldKickbacks.add(owed);
		}

		// One-time: next ability/summon damage reduced by N
		if (fromAbility && mw.nextAbilityDmgReduceMap.containsKey(card))
			amount = Math.max(0, amount - mw.nextAbilityDmgReduceMap.remove(card));

		// Passive field ability: self-targeted incoming damage modifier
		// ("by a Forward / by Summon or ability / other than battle damage / less than power / any source")
		// Read through effectiveFieldAbilities, not the printed list: Sarah (MOBIUS) 16-115H hands
		// herself one of these for the turn, and a grant has to be honoured exactly as a printing is.
		//
		// A "Damage N --" prefix gates the whole printing on its controller's own damage zone
		// (Siren (V) 22-098H, Tidus 26-112H, Brute Bomber 28-019R). It has to be read here, where
		// the FieldAbility is still in hand — applyDamageModifierMatch sees only the matcher, and
		// the "threshold" group it does consult is the unrelated "is dealt N damage or more" form.
		int dmgInZone = (isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size();
		for (FieldAbility fa : mw.effectiveFieldAbilities(card)) {
			if (fa.damageThreshold() > 0 && dmgInZone < fa.damageThreshold()) continue;
			Matcher fam = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(fa.effectText());
			if (fam.find() && fam.group("card").trim().equalsIgnoreCase(card.name())) {
				amount = applyDamageModifierMatch(fam, amount, isP1, zone, idx, fromAbility, card);
				continue;
			}
			// The same modifier spelled as a quoted clause the card hands itself ("Charlotte gains
			// +2000 power and \"The damage dealt to Charlotte is reduced by 2000 instead.\"" —
			// 13-023R). parseSelfGainsQuotedGrant has already rewritten it into the canonical
			// wording, so the matcher above reads it unchanged; what kept it out of reach was the
			// outer sentence it is nested in, which no damage pattern matches.
			// Oschon 26-047H hands his shield over only while his power is 10000 or more.
			String grantText = mw.fieldGrantCalculator.openDamageClauseGate(fa.effectText(), card, isP1);
			if (grantText == null) continue;
			CardData.SelfGainsQuotedGrant sgq =
					CardData.parseSelfGainsQuotedGrant(grantText, card.name());
			if (sgq == null) continue;
			for (String passive : sgq.passiveTexts()) {
				Matcher pm = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(passive);
				if (pm.find() && pm.group("card").trim().equalsIgnoreCase(card.name()))
					amount = applyDamageModifierMatch(pm, amount, isP1, zone, idx, fromAbility, card);
			}
		}

		// "If [self] is dealt damage by a Forward of cost N or more, reduce the damage by X instead."
		// (5-056H Cid Pollendina), for that Forward's abilities. Its battle damage is reduced on the
		// way out, by MainWindow.costBasedCombatFlatAdjustments.
		CardData abilityForward = fromAbility ? abilityDealingForward() : null;
		if (abilityForward != null && !mw.lostAbilitiesCards.contains(card)) {
			for (FieldAbility fa : card.fieldAbilities()) {
				Matcher m = AutoAbilityTriggers.FA_INCOMING_REDUCTION_VS_COST.matcher(fa.effectText());
				if (!m.find() || !m.group("card").trim().equalsIgnoreCase(card.name())) continue;
				if (abilityForward.cost() < Integer.parseInt(m.group("cost"))) continue;
				int before = amount;
				amount = Math.max(0, amount - Integer.parseInt(m.group("amount")));
				mw.logEntry(card.name() + " — damage reduced by " + m.group("amount")
						+ " (" + before + " → " + amount + ")");
			}
		}

		// Once-per-turn replacement: "During each turn, if [self] is dealt damage by your opponent's
		// Summons or abilities for the first time in that turn, the damage becomes 0 instead."
		// (Edge 15-045H). Answered after the standing modifiers above so a printing that would have
		// reduced the damage anyway does not burn the turn's one use, and the slot is taken only on
		// a resolution this actually claims.
		if (amount > 0 && fromAbility && firstOppEffectDamageZeroApplies(card, isP1)) {
			mw.turn(isP1).firstOppEffectDamageZeroedThisTurn.add(card);
			mw.logEntry(card.name() + " — first opposing Summon/ability damage this turn becomes 0");
			return 0;
		}

		// Incoming damage modifier granted to this Forward by a counter grant (e.g. Kimahri's
		// Ronso Counter, Tidus's Guardian Counter). "If this Forward is dealt damage …" — the
		// subject is implicit, so no card-name match is required.
		for (String granted : mw.counterGrantedAbilities(card, isP1)) {
			Matcher fam = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(granted);
			if (fam.find()) amount = applyDamageModifierMatch(fam, amount, isP1, zone, idx, fromAbility, card);
		}

		// Passive field ability: self-targeted incoming damage reduction while dull
		for (FieldAbility fa : card.fieldAbilities()) {
			Matcher m = AutoAbilityTriggers.FA_DAMAGE_WHILE_DULL_REDUCTION.matcher(fa.effectText());
			if (!m.find() || !m.group("card").trim().equalsIgnoreCase(card.name())) continue;
			CardState state = mw.fieldTargetState(new ForwardTarget(isP1, idx, zone));
			if (state == CardState.DULL) {
				int reduction = Integer.parseInt(m.group("amount"));
				int before = amount;
				amount = Math.max(0, amount - reduction);
				mw.logEntry(card.name() + " — damage while dull reduced by " + reduction + " (" + before + " → " + amount + ")");
			}
		}

		// Party-conditioned shield: "If [card] forms a party, the damage dealt to [card | the
		// Forwards forming this party] becomes 0 instead." A replacement rather than a reduction,
		// so it answers before the field-wide modifiers rather than after them.
		if (amount > 0 && partyDamageNullified(card, isP1)) {
			mw.logEntry(card.name() + " — damage becomes 0 (forming a party)");
			return 0;
		}

		// The reduction form of the same idea, covering the protector itself as well as its party
		// (White Mage 3-136C). A reduction rather than a replacement, so unlike the nullification
		// above it stacks with the field-wide modifiers instead of short-circuiting them.
		if (amount > 0) {
			int partyRed = selfOrPartyDamageReduction(card, isP1);
			if (partyRed > 0) {
				int before = amount;
				amount = Math.max(0, amount - partyRed);
				mw.logEntry(card.name() + " — damage reduced by " + partyRed
						+ " (" + before + " → " + amount + ")");
			}
		}

		// Passive field ability on other friendly cards: field-wide incoming damage modifier
		amount = applyFieldWideDamageModifiers(amount, card, isP1, zone, idx, fromAbility);

		// Global per-player damage reduction
		int globalRed = mw.turn(isP1).globalDmgReduction;
		if (globalRed > 0) amount = Math.max(0, amount - globalRed);

		// Per-card non-lethal protection: damage < this card's effective power → becomes 0
		if (mw.perCardNonLethalDmgSet.contains(card)) {
			int power = mw.fieldForwardPower(isP1, zone, idx);
			if (amount < power) return 0;
		}

		// Global non-lethal protection: damage < forward's effective power → becomes 0
		boolean nonLethal = mw.turn(isP1).nonLethalProtection;
		if (nonLethal) {
			int power = mw.fieldForwardPower(isP1, zone, idx);
			if (amount < power) return 0;
		}

		return amount;
	}

	/**
	 * The incoming-damage protections standing on one combatant, as tooltip lines, split the way
	 * the trait tabs split them: {@code zeroed} for every "the damage becomes 0" and {@code reduced}
	 * for every "reduce the damage by N" (and the other ways of making a hit smaller).
	 */
	record DamageProtections(List<String> zeroed, List<String> reduced) {}

	/**
	 * The protections {@link #modifyIncomingDamage} would apply to the combatant at {@code idx},
	 * read from the same sources in the same order and spending nothing.
	 *
	 * <p>Conditions on the board are settled now, so a line appears only while its shield is up:
	 * a "Damage N --" printing below its threshold, a "while dull" printing on an active card, a
	 * party shield outside a party and a turn-window shield outside its window are all absent.
	 * Conditions on the hit itself (what dealt it, how large it is) cannot be settled until a hit
	 * arrives, so those stay in the line's wording. A side with damage reductions disabled reports
	 * only the protections that sit ahead of that check.
	 */
	DamageProtections protections(boolean isP1, ForwardTarget.CardZone zone, int idx) {
		Set<String> zeroed  = new LinkedHashSet<>();
		Set<String> reduced = new LinkedHashSet<>();
		CardData card = mw.fieldCombatant(isP1, zone, idx);
		if (card == null) return new DamageProtections(List.of(), List.of());

		if (mw.damageZeroedWhileDull(card)) zeroed.add("Damage becomes 0 while it is dull.");

		if (mw.nullifyAbilityDmgSet.contains(card)) zeroed.add("Damage from opposing Summons and abilities becomes 0 this turn.");
		for (Predicate<CardData> f : mw.turn(isP1).nullifyAbilityDmgFilters)
			if (f.test(card)) zeroed.add("Damage from Summons and abilities becomes 0 this turn.");
		if (mw.nullifyAbilityOnlyDmgSet.contains(card)) zeroed.add("Damage from abilities becomes 0 this turn.");
		if (mw.nullifyOppAbilityOnlyDmgSet.contains(card)) zeroed.add("Damage from opposing abilities becomes 0 this turn.");
		if (mw.turn(isP1).forwardsTakeNoSummonDamage)   zeroed.add("Damage from Summons becomes 0 this turn.");
		String nullifyElem = mw.nullifyElementDamageMap.get(card);
		if (nullifyElem != null) zeroed.add("Damage from " + nullifyElem + " Summons and abilities becomes 0 this turn.");
		String nullifyAbilityElem = mw.nullifyElementDamageAbilityOnlyMap.get(card);
		if (nullifyAbilityElem != null) zeroed.add("Damage from " + nullifyAbilityElem + " abilities becomes 0 this turn.");
		for (FieldAbility fa : card.fieldAbilities()) {
			String text = fa.effectText();
			if (namesSelf(AutoAbilityTriggers.FA_NULLIFY_SUMMON_DAMAGE.matcher(text), card)
					|| namesSelf(AutoAbilityTriggers.FA_NULLIFY_ABILITY_DAMAGE.matcher(text), card)
					|| namesSelf(AutoAbilityTriggers.FA_NULLIFY_OPPONENT_ABILITY_DAMAGE.matcher(text), card)
					|| namesSelf(AutoAbilityTriggers.FA_NULLIFY_TRAIT_FORWARD_DAMAGE.matcher(text), card)) {
				// Worded from the printed clause, so a printing FA_DAMAGE_MODIFIER also reads below
				// comes out as the same line and is listed once.
				Matcher clause = PRINTED_ZERO_CLAUSE.matcher(text);
				zeroed.add("Damage" + (clause.find() ? sourceClausePhrase(clause.group("clause")) : "") + " becomes 0.");
			}
		}

		if (mw.turn(isP1).dmgReductionDisabled) return new DamageProtections(List.copyOf(zeroed), List.copyOf(reduced));

		if (mw.allIncomingDmgZeroThisTurnSet.contains(card)) zeroed.add("Damage becomes 0 this turn.");
		if (mw.nextIncomingDmgZeroSet.contains(card))        zeroed.add("The next damage dealt to it becomes 0.");
		if (mw.nextOppEffectDmgZeroSet.contains(card))
			zeroed.add("The next damage dealt to it by opposing Summons or abilities becomes 0.");
		if (mw.nextEffectDmgZeroSet.contains(card))
			zeroed.add("The next damage dealt to it by a Summon or an ability becomes 0.");
		if (mw.nextForwardDmgZeroSet.contains(card)) zeroed.add("The next damage dealt to it by a Forward becomes 0.");
		Integer nextReduce = mw.nextIncomingDmgReduceMap.get(card);
		if (nextReduce != null) reduced.add("The next damage dealt to it is reduced by " + nextReduce + ".");
		Integer nextAbilityReduce = mw.nextAbilityDmgReduceMap.get(card);
		if (nextAbilityReduce != null)
			reduced.add("The next damage dealt to it by a Summon or an ability is reduced by " + nextAbilityReduce + ".");

		int dmgInZone = (isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size();
		for (FieldAbility fa : mw.effectiveFieldAbilities(card)) {
			if (fa.damageThreshold() > 0 && dmgInZone < fa.damageThreshold()) continue;
			Matcher fam = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(fa.effectText());
			if (namesSelf(fam, card)) {
				describeDamageModifier(fam, isP1, card, "", zeroed, reduced);
				continue;
			}
			String grantText = mw.fieldGrantCalculator.openDamageClauseGate(fa.effectText(), card, isP1);
			if (grantText == null) continue;
			CardData.SelfGainsQuotedGrant sgq = CardData.parseSelfGainsQuotedGrant(grantText, card.name());
			if (sgq == null) continue;
			for (String passive : sgq.passiveTexts()) {
				Matcher pm = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(passive);
				if (namesSelf(pm, card)) describeDamageModifier(pm, isP1, card, "", zeroed, reduced);
			}
		}

		if (!mw.turn(isP1).firstOppEffectDamageZeroedThisTurn.contains(card)) {
			for (FieldAbility fa : mw.effectiveFieldAbilities(card)) {
				if (fa.damageThreshold() > 0 && dmgInZone < fa.damageThreshold()) continue;
				Matcher m = AutoAbilityTriggers.FA_FIRST_OPP_EFFECT_DAMAGE_ZERO_EACH_TURN.matcher(fa.effectText().trim());
				if (m.matches() && m.group("card").trim().equalsIgnoreCase(card.name()))
					zeroed.add("The first damage dealt to it by opposing Summons or abilities each turn becomes 0.");
			}
		}

		for (String granted : mw.counterGrantedAbilities(card, isP1)) {
			Matcher fam = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(granted);
			if (fam.find()) describeDamageModifier(fam, isP1, card, "", zeroed, reduced);
		}

		if (mw.fieldTargetState(new ForwardTarget(isP1, idx, zone)) == CardState.DULL) {
			for (FieldAbility fa : card.fieldAbilities()) {
				Matcher m = AutoAbilityTriggers.FA_DAMAGE_WHILE_DULL_REDUCTION.matcher(fa.effectText());
				if (namesSelf(m, card)) reduced.add("Damage is reduced by " + m.group("amount") + " while it is dull.");
			}
		}

		if (partyDamageNullified(card, isP1)) zeroed.add("Damage becomes 0 while it forms a party.");
		for (CardData protector : mw.fieldCards(isP1)) {
			if (mw.lostAbilitiesCards.contains(protector)) continue;
			for (FieldAbility fa : mw.effectiveFieldAbilities(protector)) {
				Matcher m = AutoAbilityTriggers.FA_SELF_OR_PARTY_DAMAGE_REDUCTION.matcher(fa.effectText());
				if (!m.matches() || !partyReductionCovers(m, protector, card, isP1)) continue;
				reduced.add("Damage is reduced by " + m.group("amount")
						+ (protector == card ? "." : " (" + protector.name() + ")."));
			}
		}

		describeFieldWideDamageModifiers(card, isP1, zeroed, reduced);

		int globalRed = mw.turn(isP1).globalDmgReduction;
		if (globalRed > 0) reduced.add("Damage is reduced by " + globalRed + " this turn.");
		if (mw.perCardNonLethalDmgSet.contains(card) || mw.turn(isP1).nonLethalProtection)
			zeroed.add("Damage less than its power becomes 0 this turn.");

		return new DamageProtections(List.copyOf(zeroed), List.copyOf(reduced));
	}

	/** The source clause of a printed "is dealt damage [clause], the damage becomes 0" sentence. */
	private static final Pattern PRINTED_ZERO_CLAUSE = Pattern.compile(
			"(?i)is\\s+dealt\\s+damage\\s+(?<clause>[^,]+?),\\s+the\\s+damage\\s+becomes\\s+0");

	/** True when {@code m} finds a self-named printing whose {@code card} group names {@code card}. */
	private static boolean namesSelf(Matcher m, CardData card) {
		return m.find() && m.group("card").trim().equalsIgnoreCase(card.name());
	}

	/**
	 * Adds the line for one matched {@link AutoAbilityTriggers#FA_DAMAGE_MODIFIER} to the set its
	 * effect belongs in, or nothing when it is out of its turn window or makes the hit larger.
	 * {@code via} names the card lending the shield, or is empty when it is the damaged card's own.
	 */
	private void describeDamageModifier(Matcher fam, boolean isP1, CardData card, String via,
			Set<String> zeroed, Set<String> reduced) {
		String turnScope = fam.group("turnpre") != null ? fam.group("turnpre") : fam.group("turnpost");
		boolean oppTurnOnly = turnScope != null && turnScope.toLowerCase().contains("opponent");
		if (turnScope != null) {
			boolean ownTurn = (mw.gameState.getCurrentPlayer() == GameState.Player.P1) == isP1;
			if (ownTurn == oppTurnOnly) return;
		}
		StringBuilder subject = new StringBuilder("Damage");
		String thresh = fam.group("threshold");
		if (thresh != null) subject.append(" of ").append(thresh).append(" or ").append(fam.group("threshcmp").toLowerCase());
		subject.append(sourceClausePhrase(fam.group("sourceclause")));
		if (turnScope != null) subject.append(oppTurnOnly ? " during the opposing turn" : " during its controller's turn");

		String rmCount = fam.group("rmcount");
		String cost = rmCount == null ? "" : " by removing " + rmCount + " " + fam.group("rmcounter").trim()
				+ " Counter" + ("1".equals(rmCount) ? "" : "s");
		String reduceBy = fam.group("reduceby");
		String setsTo   = fam.group("setsto");
		if (reduceBy != null)               reduced.add(subject + " is reduced by " + reduceBy + cost + via + ".");
		else if ("0".equals(setsTo))        zeroed.add(subject + " becomes 0" + cost + via + ".");
		else if (setsTo != null)            reduced.add(subject + " becomes " + setsTo + cost + via + ".");
		else if (fam.group("half") != null) reduced.add(subject + " is halved, rounded up to 1000" + cost + via + ".");
	}

	/**
	 * A printed source clause ("by your opponent's Summons or abilities", "less than her power")
	 * reworded for a tooltip that either player may be reading: "your opponent's" becomes
	 * "opposing", "by" becomes "from" and the possessive becomes "its". Empty for no clause.
	 */
	private static String sourceClausePhrase(String clause) {
		if (clause == null || clause.isBlank()) return "";
		String s = clause.trim()
				.replaceFirst("(?i)^(?:by|from)\\s+", "from ")
				.replaceAll("(?i)your\\s+opponent's", "opposing")
				.replaceAll("(?i)less\\s+than\\s+(?:his|her|[^,]+?'s)\\s+power", "less than its power");
		return " " + s;
	}

	/**
	 * {@code text}, a field ability of {@code protector}, matched as a field-wide damage modifier whose
	 * subject takes in {@code damaged}; {@code null} when it is not one or does not cover that Forward.
	 * The source clause is left to the caller.
	 */
	private Matcher fieldDamageModifierCovering(String text, CardData protector, CardData damaged) {
		for (String sentence : CardData.fieldDamageAlternatives(text)) {
			Matcher m = AutoAbilityTriggers.FA_FIELD_DAMAGE_MODIFIER.matcher(sentence);
			if (!m.find()) continue;
			String category = m.group("category");
			String job      = AutoAbilityTriggers.fieldDamageModifierJob(m);
			String element  = m.group("element");
			String costStr  = m.group("cost");
			String except   = m.group("except1") != null ? m.group("except1") : m.group("except2");
			if (category != null && !mw.meetsCategoryFilter(damaged, category)) continue;
			if (job      != null && !mw.meetsJobFilterEffective(damaged, job))            continue;
			if (!CardFilters.meetsCardNameFilter(damaged, m.group("cardname")))           continue;
			if (element  != null && !mw.effectiveElements(damaged).contains(element))     continue;
			if (costStr  != null) {
				int costVal = Integer.parseInt(costStr);
				boolean orMore = "more".equalsIgnoreCase(m.group("costcmp"));
				if (orMore ? damaged.cost() < costVal : damaged.cost() > costVal) continue;
			}
			if (except != null && (CardFilters.namesSource(except.trim(), protector)
					? damaged == protector : except.trim().equalsIgnoreCase(damaged.name()))) continue;
			return m;
		}
		return null;
	}

	/**
	 * The lines {@link #applyFieldWideDamageModifiers} would contribute for {@code damaged}: the
	 * shields its own side's cards lend it. Each names its lender, since the shield moves with it.
	 */
	private void describeFieldWideDamageModifiers(CardData damaged, boolean isP1,
			Set<String> zeroed, Set<String> reduced) {
		for (CardData protector : mw.fieldCards(isP1)) {
			if (mw.lostAbilitiesCards.contains(protector)) continue;
			String via = " (" + protector.name() + ")";
			for (FieldAbility fa : mw.effectiveFieldAbilities(protector)) {
				Matcher red = AutoAbilityTriggers.FA_REDUCE_DAMAGE_TO_FILTER.matcher(fa.effectText().trim());
				if (red.matches()) {
					String rc = red.group("category");
					String rj = red.group("job");
					String re = red.group("element");
					String rt = red.group("types");
					if (rc != null && !mw.meetsCategoryFilter(damaged, rc)) continue;
					if (rj != null && !mw.meetsJobFilterEffective(damaged, rj))      continue;
					if (re != null && !mw.effectiveElements(damaged).contains(re))   continue;
					if (rt != null && rt.toLowerCase().startsWith("forward")
							&& !damaged.isForward() && !mw.sourceIsActingForward(damaged)) continue;
					reduced.add("Damage is reduced by " + red.group("amount") + via + ".");
					continue;
				}
				Matcher m = fieldDamageModifierCovering(fa.effectText(), protector, damaged);
				if (m == null) continue;
				String subject = "Damage" + sourceClausePhrase(m.group("sourceclause"));
				String reduceBy = m.group("reduceby");
				String setsTo   = m.group("setsto");
				if (reduceBy != null)        reduced.add(subject + " is reduced by " + reduceBy + via + ".");
				else if ("0".equals(setsTo)) zeroed.add(subject + " becomes 0" + via + ".");
				else if (setsTo != null)     reduced.add(subject + " becomes " + setsTo + via + ".");
			}
			for (FieldAbility fa : protector.fieldAbilities()) {
				Matcher m = AutoAbilityTriggers.FA_FIELD_DAMAGE_EXACT_NULLIFY.matcher(fa.effectText());
				if (m.find()) zeroed.add("Exactly " + m.group("amount") + " damage becomes 0" + via + ".");
			}
		}
	}

	/**
	 * Returns {@code true} when {@code card}'s damage is replaced with 0 because it is in a party
	 * and something in that party says so — {@link AutoAbilityTriggers#FA_PARTY_SELF_DAMAGE_NULLIFY}.
	 *
	 * <p>Two scopes reach this, and both are read off the party rather than off the damaged card
	 * alone. Chocobo 5-060C and Paladin 12-102C protect only themselves, so their printing has to be
	 * on {@code card} and name it twice over. Chelinka 20-049R protects every Forward in the party,
	 * so any member's printing covers {@code card} — including Chelinka's own copy, which is why the
	 * carrier is not excluded from the walk. Knight 1-165C protects the others in its party and not
	 * itself ({@link AutoAbilityTriggers#FA_PARTY_DAMAGE_PROTECTION}).
	 *
	 * <p>Field abilities are read through {@code effectiveFieldAbilities}, so a granted copy of
	 * either printing is honoured exactly as a printed one is.
	 */
	private boolean partyDamageNullified(CardData card, boolean isP1) {
		if (!mw.isFormingParty(card, isP1)) return false;
		for (FieldAbility fa : mw.effectiveFieldAbilities(card)) {
			Matcher m = AutoAbilityTriggers.FA_PARTY_SELF_DAMAGE_NULLIFY.matcher(fa.effectText());
			if (m.matches() && m.group("wholeparty") == null
					&& m.group("card").trim().equalsIgnoreCase(card.name())
					&& m.group("target").trim().equalsIgnoreCase(card.name())) return true;
		}
		for (CardData member : mw.currentPartyMembers(isP1)) {
			if (mw.lostAbilitiesCards.contains(member)) continue;
			for (FieldAbility fa : mw.effectiveFieldAbilities(member)) {
				Matcher m = AutoAbilityTriggers.FA_PARTY_SELF_DAMAGE_NULLIFY.matcher(fa.effectText());
				if (m.matches() && m.group("wholeparty") != null
						&& m.group("card").trim().equalsIgnoreCase(member.name())) return true;
				Matcher others = AutoAbilityTriggers.FA_PARTY_DAMAGE_PROTECTION.matcher(fa.effectText());
				if (member != card && others.matches()
						&& others.group("source").trim().equalsIgnoreCase(member.name())) return true;
			}
		}
		return false;
	}

	/**
	 * The total reduction {@code card} gets from {@link AutoAbilityTriggers#FA_SELF_OR_PARTY_DAMAGE_REDUCTION}
	 * printings on its own side — White Mage 3-136C's "If White Mage or a Forward forming a party
	 * with White Mage receives damage, the damage decreases by 3000 instead."
	 *
	 * <p>Two arms, and they differ in what they require of the board. The carrier protects itself
	 * unconditionally, so a White Mage sitting alone still takes 3000 less. Everyone else needs to
	 * be in a party <em>with</em> the carrier, which is why both must be declared attackers in a
	 * party of two or more — read the way {@link MainWindow#isFormingParty} reads it, so this and
	 * the party-conditioned power grants agree about when a party exists.
	 *
	 * <p>Both name captures are checked against the protector, so a quoted copy of the sentence
	 * carried by somebody else does not protect that card's party. Moogle Knight 8-086C prints the
	 * party arm alone and gives itself nothing.
	 */
	private int selfOrPartyDamageReduction(CardData card, boolean isP1) {
		int reduction = 0;
		for (CardData protector : mw.fieldCards(isP1)) {
			if (mw.lostAbilitiesCards.contains(protector)) continue;
			for (FieldAbility fa : mw.effectiveFieldAbilities(protector)) {
				Matcher m = AutoAbilityTriggers.FA_SELF_OR_PARTY_DAMAGE_REDUCTION.matcher(fa.effectText());
				if (m.matches() && partyReductionCovers(m, protector, card, isP1))
					reduction += Integer.parseInt(m.group("amount"));
			}
		}
		return reduction;
	}

	/** Whether {@code protector}'s matched {@link AutoAbilityTriggers#FA_SELF_OR_PARTY_DAMAGE_REDUCTION} covers {@code card}. */
	private boolean partyReductionCovers(Matcher m, CardData protector, CardData card, boolean isP1) {
		String self = m.group("card");
		if (self != null && !self.trim().equalsIgnoreCase(protector.name())) return false;
		if (!m.group("partner").trim().equalsIgnoreCase(protector.name())) return false;
		if (protector == card) return self != null;
		return mw.isFormingParty(protector, isP1) && mw.isFormingParty(card, isP1);
	}

	/**
	 * Whether {@code card} prints Edge 15-045H's once-per-turn shield, has not spent it this turn,
	 * and the resolving Summon or ability belongs to its opponent.
	 *
	 * <p>Read through {@code effectiveFieldAbilities} and name-checked against the carrier, like
	 * every other self-targeted damage passive, and gated on a "Damage N --" threshold the same way.
	 * Only the caller records the use, so asking this question does not spend the shield.
	 */
	private boolean firstOppEffectDamageZeroApplies(CardData card, boolean isP1) {
		if (mw.turn(isP1).firstOppEffectDamageZeroedThisTurn.contains(card)) return false;
		// The damage has to originate on the other side of the board — a friendly Summon or ability
		// is not "your opponent's".
		CardData resCard = mw.currentResolutionIsSummon ? mw.currentSummonSource : mw.currentAbilitySource;
		boolean  resIsP1 = mw.currentResolutionIsSummon ? mw.currentSummonSourceIsP1 : mw.currentAbilitySourceIsP1;
		if (resCard == null || resIsP1 == isP1) return false;
		int dmgInZone = (isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size();
		for (FieldAbility fa : mw.effectiveFieldAbilities(card)) {
			if (fa.damageThreshold() > 0 && dmgInZone < fa.damageThreshold()) continue;
			Matcher m = AutoAbilityTriggers.FA_FIRST_OPP_EFFECT_DAMAGE_ZERO_EACH_TURN
					.matcher(fa.effectText().trim());
			if (m.matches() && m.group("card").trim().equalsIgnoreCase(card.name())) return true;
		}
		return false;
	}

	/**
	 * Applies one matched {@link AutoAbilityTriggers#FA_DAMAGE_MODIFIER} effect (reduce/set/increase/
	 * double) to {@code amount}, honoring its optional damage threshold and source clause. Shared by
	 * a Forward's own field ability and abilities granted to it via a counter grant. {@code subject}
	 * is the damaged card — it names the log line, and it is what an optional "remove N [X] Counter
	 * from …" clause spends. Returns the (possibly modified) amount.
	 */
	int applyDamageModifierMatch(Matcher fam, int amount, boolean isP1,
			ForwardTarget.CardZone zone, int idx, boolean fromAbility, CardData subject) {
		String subjectName = subject.name();
		String threshStr = fam.group("threshold");
		if (threshStr != null) {
			// "N damage or more" gates on amount >= N; "or less" (Baigan 9-072H) on amount <= N.
			// Both are inclusive of N, so only the strict comparison on the far side declines.
			int thresh = Integer.parseInt(threshStr);
			boolean orLess = "less".equalsIgnoreCase(fam.group("threshcmp"));
			if (orLess ? amount > thresh : amount < thresh) return amount;
		}
		// "During your turn" (Garland 3-004H) / "during your opponent's turn" (Cagnazzo 3-130R),
		// printed at either end of the sentence and meaning the same either way. "Your" in a
		// card's own text is its controller, so the window is read against the damaged card's side
		// — which for these self-named shields is the carrier's.
		String turnScope = fam.group("turnpre") != null ? fam.group("turnpre") : fam.group("turnpost");
		if (turnScope != null) {
			boolean ownTurn = (mw.gameState.getCurrentPlayer() == GameState.Player.P1) == isP1;
			if (ownTurn == turnScope.toLowerCase().contains("opponent")) return amount;
		}
		String src = fam.group("sourceclause");
		String srcElement = fam.group("srcelement");
		String srcNotElement = fam.group("srcnotelement");
		boolean applies;
		if (src == null || src.isBlank()) {
			applies = true;
		} else if (srcNotElement != null) {
			// Midgardsormr 30-094R, Ozma's complement and on every route the same way. A Multi-Element
			// dealer counts when any of its Elements is another one: a Fire/Ice card is a Fire card.
			// No dealer to read is no Element to read, and the reduction is not given on a guess.
			CardData dealer = damageSourceCard(fromAbility);
			applies = dealer != null && mw.effectiveElements(dealer).stream()
					.anyMatch(e -> !e.equalsIgnoreCase(srcNotElement));
		} else if (srcElement != null) {
			// Ozma 5-124H. The clause names what the damage came from rather than how it came, so
			// unlike every other arm here it is not confined to one route: a Dark Forward's battle
			// damage counts as much as a Dark Summon's. Elements are read through effectiveElements,
			// so a card whose Element an effect has changed is judged on what it is now.
			CardData dealer = damageSourceCard(fromAbility);
			applies = dealer != null && mw.effectiveElements(dealer).stream()
					.anyMatch(e -> e.equalsIgnoreCase(srcElement));
		} else {
			String srcN = src.trim().toLowerCase();
			if (srcN.startsWith("less than") && srcN.endsWith("power")) {
				int power = mw.fieldForwardPower(isP1, zone, idx);
				applies = amount < power;
			} else if (srcN.startsWith("by a forward's abilit") || srcN.startsWith("by a forwards abilit")) {
				// Gawain 7-107R. Narrower than either neighbour, and checked ahead of the bare
				// "by a Forward" branch below, which would otherwise claim it and let battle
				// damage in as well: this one is only ability damage.
				// A Summon's damage is not an ability's, and neither is a Backup's.
				applies = fromAbility && !mw.currentResolutionIsSummon
						&& mw.sourceIsActingForward(damageSource());
			} else if (srcN.startsWith("by a forward") || srcN.startsWith("from a forward")) {
				applies = dealtByForward(fromAbility);
			} else if (srcN.startsWith("by a character")) {
				// The source is a Character rather than a Summon, which covers both the battle
				// damage a Forward deals and the damage a Character's own ability deals. Only a
				// resolving Summon is excluded (Ark Angel EV 4-097H), unless a Forward deals it.
				applies = !fromAbility || (effectDealer != null ? effectDealer.card() != null
						: !mw.currentResolutionIsSummon);
			} else if (srcN.contains("other than special abilit")) {
				// Ghis 2-126R. Special abilities are a separate kind of ability under rule 6-1-1,
				// and this is the one printing that shields against the other kinds while leaving
				// them through. Checked ahead of the general ability branch below, which would
				// answer "yes" to a special.
				applies = fromAbility && !mw.currentResolutionIsSummon && !mw.currentAbilityIsSpecial;
			} else if (srcN.contains("summon") && !srcN.contains("abilit")) {
				applies = fromAbility && mw.currentResolutionIsSummon;
			} else if (!srcN.contains("summon") && !srcN.startsWith("other")) {
				applies = fromAbility && !mw.currentResolutionIsSummon;
			} else {
				applies = fromAbility;
			}
		}
		// "by your opponent's …": the shield's own controller's Summons and abilities pass through it
		// (Selh'teus 24-118R). Lifted only for a source known to be on the shield's side: with no
		// source recorded, the shield holds.
		if (applies && src != null && src.toLowerCase().contains("opponent")) {
			CardData resCard = mw.currentResolutionIsSummon ? mw.currentSummonSource : mw.currentAbilitySource;
			boolean  resIsP1 = mw.currentResolutionIsSummon ? mw.currentSummonSourceIsP1 : mw.currentAbilitySourceIsP1;
			if (resCard != null && resIsP1 == isP1) applies = false;
		}
		if (!applies) return amount;
		// "remove N [X] Counter from [self] and …" — the replacement's own cost, spent only now that
		// the modifier has been claimed. The counter is what conditions the grant in the first place
		// (see MainWindow.counterGrantedAbilities), so spending the last one ends the shield.
		String rmCount = fam.group("rmcount");
		if (rmCount != null) {
			String rmName = fam.group("rmcounter").trim();
			int    need   = Integer.parseInt(rmCount);
			// Pay in full or not at all: a partial payment buys nothing, so the counters stay put and
			// the damage lands unmodified.
			if (mw.gameState.getCounters(subject, rmName) < need) return amount;
			mw.gameState.removeCounters(subject, rmName, need);
			mw.logEntry(subjectName + " — removed " + need + " " + rmName + " Counter"
					+ (need == 1 ? "" : "s") + " (" + mw.gameState.getCounters(subject, rmName) + " left)");
		}
		String reduceStr   = fam.group("reduceby");
		String setstoStr   = fam.group("setsto");
		String increaseStr = fam.group("increaseby");
		if (reduceStr != null) {
			int before = amount;
			amount = Math.max(0, amount - Integer.parseInt(reduceStr));
			mw.logEntry(subjectName + " — damage reduced by " + reduceStr + " (" + before + " → " + amount + ")");
		} else if (setstoStr != null) {
			int fixed = Integer.parseInt(setstoStr);
			mw.logEntry(subjectName + " — damage set to " + fixed + " instead");
			amount = fixed;
		} else if (increaseStr != null) {
			int before = amount;
			amount = amount + Integer.parseInt(increaseStr);
			mw.logEntry(subjectName + " — damage increased by " + increaseStr + " (" + before + " → " + amount + ")");
		} else if (fam.group("double") != null) {
			int before = amount;
			amount = amount * 2;
			mw.logEntry(subjectName + " — damage doubled (" + before + " → " + amount + ")");
		} else if (fam.group("half") != null) {
			int before = amount;
			amount = halveRoundedUpToThousand(amount);
			mw.logEntry(subjectName + " — damage halved (" + before + " → " + amount + ")");
		}
		return amount;
	}

	/**
	 * Halves {@code amount} and rounds the result up to a whole 1000, the rule Rosso 2-024R's
	 * parenthetical states ("numbers are rounded up to units of 1000").
	 *
	 * <p>Rounding is applied to the halved figure, not to the input: 5000 halves to 2500 and rounds
	 * to 3000, while 4000 halves to exactly 2000 and stays there. The odd-input step is there because
	 * damage does not have to arrive in whole thousands — a reduction elsewhere in the chain can
	 * leave any figure — and it rounds up for the same reason the printed rule does.
	 */
	static int halveRoundedUpToThousand(int amount) {
		if (amount <= 0) return 0;
		int halved = (amount + 1) / 2;
		return ((halved + 999) / 1000) * 1000;
	}

	/**
	 * Scans every card on the damaged Forward's own side for
	 * {@link AutoAbilityTriggers#FA_FIELD_DAMAGE_MODIFIER} and
	 * {@link AutoAbilityTriggers#FA_REDUCE_DAMAGE_TO_FILTER} abilities and applies any that target
	 * it. Returns the (possibly modified) damage amount.
	 *
	 * <p>Reads the same three things its outgoing-damage counterparts read, and for the same
	 * reasons. Every row rather than Forwards and Backups by hand, so a Monster printing a shield
	 * is not silently exempt. {@code lostAbilitiesCards} skipped, because a card stripped of its
	 * abilities prints nothing and so shields nothing. And {@code effectiveFieldAbilities} rather
	 * than the printed list, so a shield granted until end of turn is as live as a printed one.
	 */
	int applyFieldWideDamageModifiers(int amount, CardData damaged, boolean isP1,
			ForwardTarget.CardZone zone, int idx, boolean fromAbility) {
		int effectivePower = mw.fieldForwardPower(isP1, zone, idx);
		boolean attackerIsBackup = !fromAbility && mw.attackingWithBackup(!isP1);

		for (CardData protector : mw.fieldCards(isP1)) {
			if (mw.lostAbilitiesCards.contains(protector)) continue;
			for (FieldAbility fa : mw.effectiveFieldAbilities(protector)) {
				// The imperative spelling of the same reduction (Warrior of Light 2-145L). Read
				// first and on its own terms: it carries no condition and no source clause, so
				// none of the filtering below applies to it beyond who the damaged card is.
				Matcher red = AutoAbilityTriggers.FA_REDUCE_DAMAGE_TO_FILTER.matcher(fa.effectText().trim());
				if (red.matches()) {
					String rc = red.group("category");
					String rj = red.group("job");
					String re = red.group("element");
					String rt = red.group("types");
					if (rc != null && !mw.meetsCategoryFilter(damaged, rc)) continue;
					if (rj != null && !mw.meetsJobFilterEffective(damaged, rj))      continue;
					if (re != null && !mw.effectiveElements(damaged).contains(re))   continue;
					// "Forwards" binds the type; "Characters" and the bare form do not, and the
					// damaged card is a combatant either way.
					if (rt != null && rt.toLowerCase().startsWith("forward")
							&& !damaged.isForward() && !mw.sourceIsActingForward(damaged)) continue;
					int by = Integer.parseInt(red.group("amount"));
					int before = amount;
					amount = Math.max(0, amount - by);
					mw.logEntry(damaged.name() + " — damage reduced by " + by + " ("
							+ protector.name() + ") (" + before + " → " + amount + ")");
					continue;
				}
				// Cecil 2-129L prints the shield as a rider on a power grant; the rider is read
				// here in the canonical wording, and the grant half by parseFieldPowerGrants.
				Matcher m = fieldDamageModifierCovering(fa.effectText(), protector, damaged);
				if (m == null) continue;

				// Source clause
				String src = m.group("sourceclause");
				if (src != null && !src.isBlank()) {
					String srcN = src.trim().toLowerCase();
					if (srcN.contains("less than its power") && amount >= effectivePower) continue;
					if (srcN.contains("by a backup") && !(fromAbility ? abilityDealtByBackup() : attackerIsBackup)) continue;
					// The same reading this clause gets on FA_DAMAGE_MODIFIER.
					if (srcN.startsWith("by a forward") && !dealtByForward(fromAbility)) continue;
					if (srcN.contains("abilit") || srcN.contains("summon")) {
						if (!fromAbility) continue;
						boolean namesSummon  = srcN.contains("summon");
						boolean namesAbility = srcN.contains("abilit");
						if (namesSummon && !namesAbility && !mw.currentResolutionIsSummon) continue;
						if (namesAbility && !namesSummon &&  mw.currentResolutionIsSummon) continue;
						// "by your opponent's …" — the damage has to originate on the other side of
						// the board, so a friendly Summon or ability is not covered.
						if (srcN.contains("opponent")) {
							CardData resCard = mw.currentResolutionIsSummon ? mw.currentSummonSource : mw.currentAbilitySource;
							boolean  resIsP1 = mw.currentResolutionIsSummon ? mw.currentSummonSourceIsP1 : mw.currentAbilitySourceIsP1;
							if (resCard == null || resIsP1 == isP1) continue;
						}
					}
				}

				// Apply effect
				String reduceStr = m.group("reduceby");
				String setstoStr = m.group("setsto");
				if (reduceStr != null) {
					int before = amount;
					amount = Math.max(0, amount - Integer.parseInt(reduceStr));
					mw.logEntry(damaged.name() + " — damage reduced by " + reduceStr
							+ " (" + before + " → " + amount + ") [" + protector.name() + "]");
				} else if (setstoStr != null) {
					int fixed = Integer.parseInt(setstoStr);
					mw.logEntry(damaged.name() + " — damage set to " + fixed + " instead [" + protector.name() + "]");
					amount = fixed;
				}
			}

			// Exact-amount nullification: "If a Forward you control receives N damage, the damage becomes 0 instead."
			if (!mw.lostAbilitiesCards.contains(protector)) {
				for (FieldAbility fa : protector.fieldAbilities()) {
					Matcher m = AutoAbilityTriggers.FA_FIELD_DAMAGE_EXACT_NULLIFY.matcher(fa.effectText());
					if (!m.find()) continue;
					int exactAmt = Integer.parseInt(m.group("amount"));
					if (amount == exactAmt) {
						mw.logEntry(damaged.name() + " — " + exactAmt + " damage becomes 0 [" + protector.name() + "]");
						amount = 0;
					}
				}
			}
		}
		return amount;
	}

	/**
	 * Scans the CASTER's side field cards for {@link AutoAbilityTriggers#FA_ELEMENT_SUMMON_DAMAGE_BOOST}
	 * abilities (e.g. Caetuna: "Fire Summon damage +1000") and applies any that match the current
	 * resolving Summon's element. "If a Forward is dealt damage by your Summon" names no side, so
	 * the caster's own Forwards take the raised damage as the opponent's do. Damage a Summon has a
	 * Forward deal (4-093R Hecatoncheir) is the Forward's, not the Summon's.
	 */
	int applyCasterSideElementSummonDamageBoosts(int amount) {
		if (effectDealer != null || !mw.currentResolutionIsSummon || mw.currentSummonSource == null) return amount;
		boolean casterIsP1 = mw.currentSummonSourceIsP1;
		for (CardData booster : mw.fieldCards(casterIsP1)) {
			// A card stripped of its abilities prints nothing, so it boosts nothing.
			if (mw.lostAbilitiesCards.contains(booster)) continue;
			List<FieldAbility> fas = mw.effectiveFieldAbilities(booster);
			for (FieldAbility fa : fas) {
				Matcher m = AutoAbilityTriggers.FA_ELEMENT_SUMMON_DAMAGE_BOOST.matcher(fa.effectText());
				if (!m.find()) continue;
				String elem = m.group("element");
				if (!mw.currentSummonSource.containsElement(elem)) continue;
				int boost = Integer.parseInt(m.group("amount"));
				int before = amount;
				amount += boost;
				mw.logEntry(booster.name() + " — " + elem + " Summon damage increased by " + boost
						+ " (" + before + " → " + amount + ")");
			}
			// The unfiltered form: any Summon of yours, Terra 9-029C. No element to match, so the
			// only question is that the resolving source is this player's Summon, which the guards
			// at the top of the method have already settled.
			for (FieldAbility fa : fas) {
				Matcher m = AutoAbilityTriggers.FA_FRIENDLY_SUMMON_DAMAGE_BOOST.matcher(fa.effectText().trim());
				if (!m.matches()) continue;
				int boost = Integer.parseInt(m.group("amount"));
				int before = amount;
				amount += boost;
				mw.logEntry(booster.name() + " — Summon damage increased by " + boost
						+ " (" + before + " → " + amount + ")");
			}
			// The same boost worded from the dealing side (Lehftia 21-020C). Only its Summon arm is
			// read here; the Character arm belongs to the combat and ability paths.
			for (FieldAbility fa : fas) {
				Matcher m = AutoAbilityTriggers.FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST.matcher(fa.effectText());
				if (!m.matches()) continue;
				// The arm's presence is what this reader needs; its Element is optional, and an
				// unelemented one covers every Summon its controller casts (Ifrit, Lord of the
				// Inferno 14-006R). Reading absence of an Element as absence of the arm is what
				// would have made that printing boost nothing at all.
				if (m.group("summonarm") == null) continue;
				String elem = m.group("summonelement");
				if (elem != null && !mw.currentSummonSource.containsElement(elem)) continue;
				int boost = Integer.parseInt(m.group("amount"));
				int before = amount;
				amount += boost;
				mw.logEntry(booster.name() + " — " + (elem == null ? "" : elem + " ")
						+ "Summon damage increased by " + boost + " (" + before + " → " + amount + ")");
			}
		}
		return amount;
	}

	/**
	 * Scans the caster's side field cards for {@link AutoAbilityTriggers#FA_ELEMENT_FORWARD_DAMAGE_BOOST}
	 * abilities and applies any that match when the resolving ability source is an Element Forward
	 * dealing damage to a Forward, whoever controls it: the printed lines say "to a Forward".
	 *
	 * <p>Also applies the Character arm of
	 * {@link AutoAbilityTriggers#FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST}, which reaches wider:
	 * it says "Character" where this one says "Forward", so a Backup's or Monster's ability carries
	 * it too. That is why the Forward guard below is scoped to the narrower pattern rather than
	 * gating the whole method as it used to.
	 *
	 * <p>Two separate things are "Forward" here and must not be conflated: the guard asks what type
	 * the <em>damage source</em> is, which is what the narrower pattern restricts; the scan asks
	 * which of the caster's cards are <em>printing</em> a boost, and that is every card on their
	 * field. Building the scan from the Forward and Backup rows alone is what left Djinn 16-010H,
	 * a Monster, unable to boost anything.
	 */
	int applyCasterSideElementForwardDamageBoosts(int amount) {
		CardData source = damageSource();
		if (source == null) return amount;
		boolean sourceIsForward = source.isForward() || mw.sourceIsActingForward(source);
		boolean casterIsP1 = damageSourceIsP1();
		for (CardData booster : mw.fieldCards(casterIsP1)) {
			// A card stripped of its abilities prints nothing, so it boosts nothing.
			if (mw.lostAbilitiesCards.contains(booster)) continue;
			List<FieldAbility> fas = mw.effectiveFieldAbilities(booster);
			for (FieldAbility fa : fas) {
				Matcher cm = AutoAbilityTriggers.FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST.matcher(fa.effectText());
				if (!cm.matches()) continue;
				// "An ability of a Character you control" (Ifrit, Lord of the Inferno 14-006R): a
				// Summon had the Forward deal this damage, no ability of its own.
				if (mw.currentAbilitySource == null && cm.group("abilityof") != null) continue;
				if (!AutoAbilityTriggers.characterArmCovers(cm, source, mw)) continue;
				int boost = Integer.parseInt(cm.group("amount"));
				int before = amount;
				amount += boost;
				mw.logEntry(booster.name() + " — " + AutoAbilityTriggers.characterArmLabel(cm)
						+ " ability damage increased by " + boost + " (" + before + " → " + amount + ")");
			}
			if (!sourceIsForward) continue;
			for (FieldAbility fa : fas) {
				// Every Forward you control, ability damage included: 27-122S Wuk Lamat's grant.
				Matcher any = AutoAbilityTriggers.FA_FRIENDLY_FORWARD_DAMAGE_BOOST.matcher(fa.effectText());
				if (any.matches()) {
					int boost = Integer.parseInt(any.group("amount"));
					int before = amount;
					amount += boost;
					mw.logEntry(booster.name() + " — Forward ability damage increased by "
							+ boost + " (" + before + " → " + amount + ")");
					continue;
				}
				Matcher m = AutoAbilityTriggers.FA_ELEMENT_FORWARD_DAMAGE_BOOST.matcher(fa.effectText());
				if (!m.find()) continue;
				if (!AutoAbilityTriggers.elementForwardBoostCovers(m, source, mw)) continue;
				int boost = Integer.parseInt(m.group("amount"));
				int before = amount;
				amount += boost;
				mw.logEntry(booster.name() + " — Forward ability damage increased by "
						+ boost + " (" + before + " → " + amount + ")");
			}
		}
		return amount;
	}

	/** Forward-zone overload — see {@link #modifyOutgoingCombatDamage(boolean, ForwardTarget.CardZone, int, int, CardData)}. */
	int modifyOutgoingCombatDamage(boolean isP1, int idx, int rawAmount, CardData target) {
		return modifyOutgoingCombatDamage(isP1, ForwardTarget.CardZone.FORWARD, idx, rawAmount, target);
	}

	/**
	 * Applies outgoing-damage modifiers for a card that is about to deal combat damage while
	 * acting as a Forward — from any zone (a real Forward, or a Monster/Backup temporarily a
	 * Forward). Checks and consumes the one-time "next outgoing damage = 0" shield.
	 *
	 * <p>The dealing card and its {@code target} are both combatants and so are Forwards for
	 * every eligible purpose; the friendly-element, cost-based, and self "deals damage to a
	 * Forward" boosts therefore apply regardless of the cards' printed card types.
	 */
	int modifyOutgoingCombatDamage(boolean isP1, ForwardTarget.CardZone zone, int idx, int rawAmount, CardData target) {
		CardData card = mw.fieldCombatant(isP1, zone, idx);
		if (card == null) return rawAmount;
		if (outgoingCombatDamageBecomesZero(card)) return 0;
		return boostOutgoingCombatDamage(card, isP1, rawAmount, takeNextOutgoingDoubler(card), target);
	}

	/**
	 * The replacement half of {@link #modifyOutgoingCombatDamage}: whether the battle damage
	 * {@code card} is about to deal "becomes 0 instead". Spends a one-shot "next damage it deals
	 * becomes 0" (Archer 4-070C) when that is what answers.
	 *
	 * <p>A blocker's damage to a party is one blow before it is spread, so this is asked once for
	 * the whole blow there: once it is 0 there is nothing to spread and nothing for a boost to
	 * increase.
	 */
	boolean outgoingCombatDamageBecomesZero(CardData card) {
		// For the rest of the turn: every damage this card deals = 0 (23-024R Shiva). Read before
		// the one-shot below and without removing, so a Forward carrying both does not spend the
		// single-use shield on a hit this one was already going to stop — the ordering the
		// incoming twin uses in modifyIncomingDamage, and for the same reason.
		if (mw.allOutgoingDmgZeroThisTurnSet.contains(card)) return true;
		if (mw.nextOutgoingDmgZeroSet.remove(card)) return true;
		if (mw.dealsNoCombatDamageSet.contains(card)) return true;   // deals no damage for the whole battle
		// "If [card] deals damage … while dull, the damage becomes 0 instead" — Cagnazzo dulls
		// itself when it blocks, so this can flip mid-battle.
		if (mw.damageZeroedWhileDull(card)) {
			mw.logEntry(card.name() + " is dull — outgoing damage becomes 0");
			return true;
		}
		return false;
	}

	/** Whether {@link #outgoingCombatDamageBecomesZero} holds of {@code card} now, asked ahead of the battle: it spends and logs nothing. */
	boolean battleDamageWouldBeZero(CardData card) {
		return mw.allOutgoingDmgZeroThisTurnSet.contains(card) || mw.nextOutgoingDmgZeroSet.contains(card)
				|| mw.dealsNoCombatDamageSet.contains(card) || mw.damageZeroedWhileDull(card);
	}

	/** Spends {@code card}'s one-shot "next damage it deals is doubled": 2 when it had one, else 1. */
	int takeNextOutgoingDoubler(CardData card) {
		return mw.nextOutgoingDmgDoublerSet.remove(card) ? 2 : 1;
	}

	/**
	 * The boost half of {@link #modifyOutgoingCombatDamage}: {@code rawAmount} of battle damage
	 * {@code card} deals to {@code target}, with its multipliers and flat increases applied.
	 * {@code blowMult} is a multiplier already settled for the whole blow — a spent one-shot
	 * doubler — so a blow spread across a party doubles every share off one use.
	 */
	int boostOutgoingCombatDamage(CardData card, boolean isP1, int rawAmount, int blowMult, CardData target) {
		int mult = mw.outgoingDmgMultiplierMap.getOrDefault(card, 1) * blowMult;
		if (target != null) mult *= mw.fieldAbilityCombatOutgoingMult(card, target);
		// Battle damage to a Forward is always to the opponent's.
		int flat = (target != null) ? mw.outgoingDmgFlatBoostMap.getOrDefault(card, 0)
				+ mw.outgoingDmgToOpposingBoostMap.getOrDefault(card, 0) : 0;

		if (target != null) {
			flat += mw.friendlyElementForwardCombatBoost(card, isP1);
			flat += mw.costBasedCombatFlatAdjustments(card, target);
			flat += mw.selfOutgoingFlatBoostVsForward(card, isP1);
		}
		return rawAmount * mult + flat;
	}

	boolean sourceHasOutgoingDmgToOpponentDoubler(CardData attacker) {
		if (attacker == null || mw.lostAbilitiesCards.contains(attacker)) return false;
		// A "Damage N --" gate belongs to the printing, and this reader holds the FieldAbility that
		// carries it — Ardyn 28-002R doubles nothing until his controller has taken 3.
		Boolean side = mw.fieldSideOf(attacker);
		int dmg = side == null ? 0
				: (side ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone()).size();
		for (FieldAbility fa : mw.effectiveFieldAbilities(attacker)) {
			if (fa.damageThreshold() > 0 && dmg < fa.damageThreshold()) continue;
			for (String clause : CardData.selfPassiveClauses(fa.effectText(), attacker.name())) {
				Matcher m = AutoAbilityTriggers.FA_OUTGOING_DAMAGE_DOUBLER.matcher(clause);
				if (!m.find() || !m.group("card").trim().equalsIgnoreCase(attacker.name())) continue;
				// "a player" covers the opponent as surely as "your opponent" does; it is the wider
				// wording, not a different one.
				String target = m.group("target").toLowerCase();
				if (target.contains("opponent") || target.contains("player")) return true;
			}
		}
		return false;
	}

	/** "this Forward" and friends — the self-reference a granted ability uses in place of a name. */
	private static final Pattern DAMAGE_SUBJECT_SELF =
			Pattern.compile("(?i)^this\\s+(?:forward|backup|monster|character)$");

	/**
	 * The fixed number of damage points {@code attacker}'s "If [card] deals damage to your opponent,
	 * the damage becomes N instead" ability replaces its <em>combat</em> damage with, or
	 * {@code null} when it has no such ability. Reads granted abilities too, so an until-end-of-turn
	 * grant counts.
	 */
	Integer outgoingDamageToOpponentOverride(CardData attacker) {
		return damageToOpponentOverride(attacker, false);
	}

	/**
	 * The same replacement as {@link #outgoingDamageToOpponentOverride}, for damage the card deals
	 * through an ability rather than in combat.
	 *
	 * <p>Behemoth 24-084R's grant is the difference: "other than by its ability" narrows the
	 * replacement to combat, so it is dropped here while every unqualified printing — whose wording
	 * covers ability damage as readily as combat — still answers.
	 */
	Integer abilityDamageToOpponentOverride(CardData attacker) {
		if (mw.damageZeroedWhileDull(attacker)) return 0;
		return damageToOpponentOverride(attacker, true);
	}

	private Integer damageToOpponentOverride(CardData attacker, boolean byAbility) {
		if (attacker == null || mw.lostAbilitiesCards.contains(attacker)) return null;
		for (FieldAbility fa : mw.effectiveFieldAbilities(attacker)) {
			Matcher m = AutoAbilityTriggers.FA_OUTGOING_DAMAGE_TO_OPPONENT_SETS_TO.matcher(fa.effectText());
			if (!m.find()) continue;
			if (byAbility && m.group("notbyability") != null) continue;
			// The subject may qualify the attacker rather than only name it — Lightning 26-098L
			// deals the 2 points only "forming a party", which is a board state read at the moment
			// the damage lands, not a property of the card.
			String subject = m.group("card").trim();
			Matcher partyM = AutoAbilityTriggers.FA_SUBJECT_FORMING_PARTY.matcher(subject);
			boolean partyRequired = partyM.matches();
			if (partyRequired) subject = partyM.group("name").trim();
			// A granted ability spells its subject "this Forward" rather than naming a card — the
			// wording is the recipient's, not the granter's, and effectiveFieldAbilities has already
			// established whose ability this is. The same reasoning as
			// AutoAbilityTriggers.ATTACK_SUBJECT_SELF.
			if (!subject.equalsIgnoreCase(attacker.name())
					&& !DAMAGE_SUBJECT_SELF.matcher(subject).matches()) continue;
			if (partyRequired) {
				Boolean side = mw.fieldSideOf(attacker);
				if (side == null || !mw.isFormingParty(attacker, side)) continue;
			}
			return Integer.valueOf(m.group("amount"));
		}
		return null;
	}

	/** The points of combat damage {@code attacker} deals to the opposing player. */
	int combatDamagePointsToOpponent(CardData attacker) {
		// "(this includes player damage)" is what puts the while-dull replacement on this path too.
		if (mw.damageZeroedWhileDull(attacker)) return 0;
		// 23-024R Shiva's "damage to a Forward or a player" — the player half, which is the same
		// mark modifyOutgoingCombatDamage reads for the Forward half.
		if (mw.allOutgoingDmgZeroThisTurnSet.contains(attacker)) return 0;
		Integer override = outgoingDamageToOpponentOverride(attacker);
		if (override != null) return override;
		return sourceHasOutgoingDmgToOpponentDoubler(attacker) ? 2 : 1;
	}

	/**
	 * Deals combat damage to the opponent — normally 1 point, but an outgoing-damage doubler or
	 * "the damage becomes N instead" ability on the attacker changes the count (N may be 0) —
	 * then hands {@code afterDamage} whether any was dealt, once every point and any EX Burst has
	 * resolved. An attacker that "deals no damage" this battle, or whose count came to 0, dealt
	 * none, so its "deals damage to your opponent" abilities have nothing to answer.
	 */
	void dealCombatDamageToOpponent(CardData attacker, boolean attackerIsP1, Consumer<Boolean> afterDamage) {
		if (mw.dealsNoCombatDamageSet.contains(attacker)) {
			mw.logEntry((attackerIsP1 ? "" : "[P2] ") + attacker.name() + " deals no damage this battle");
			afterDamage.accept(false);
			return;
		}
		int points = combatDamagePointsToOpponent(attacker);
		if (points != 1)
			mw.logEntry((attackerIsP1 ? "" : "[P2] ") + attacker.name()
					+ " — combat damage to opponent is " + points + " instead of 1");
		dealOpponentDamagePoints(attacker, attackerIsP1, points, () -> afterDamage.accept(points > 0));
	}

	/**
	 * Deals {@code remaining} points of damage to the opposing player one at a time, each point
	 * re-crediting {@code attacker} as the damage source (it is consumed per call) and the next
	 * point dealt from the previous one's completion callback so EX Bursts resolve in order.
	 */
	void dealOpponentDamagePoints(CardData attacker, boolean attackerIsP1, int remaining,
			Runnable afterDamage) {
		if (remaining <= 0) { afterDamage.run(); return; }
		mw.setPlayerDamageSource(attacker);
		Runnable next = () -> dealOpponentDamagePoints(attacker, attackerIsP1, remaining - 1, afterDamage);
		if (attackerIsP1) mw.p2TakeDamage(next); else mw.p1TakeDamage(next);
	}

	/**
	 * Applies incoming-damage modifiers, writes the result to the damage accumulator,
	 * and breaks the forward if accumulated damage reaches its effective power.
	 */
	void applyDamageToMonster(boolean isP1, int idx, int amount, boolean unreduced) {
		List<CardData> mons = isP1 ? mw.p1MonsterCards : mw.p2MonsterCards;
		if (idx >= mons.size() || amount <= 0) return;
		boolean asFwd = isP1 ? mw.isP1MonsterTemporarilyForward(idx) : mw.isP2MonsterTemporarilyForward(idx);
		if (asFwd && divertAbilityDamage(new ForwardTarget(isP1, idx, ForwardTarget.CardZone.MONSTER), amount, true, unreduced)) return;
		landDamageOnMonster(isP1, idx, amount, unreduced);
	}

	/** {@link #applyDamageToMonster} on the Monster that takes the damage, whoever it was aimed at. */
	private void landDamageOnMonster(boolean isP1, int idx, int amount, boolean unreduced) {
		List<CardData> mons    = isP1 ? mw.p1MonsterCards  : mw.p2MonsterCards;
		List<Integer>  dmgList = isP1 ? mw.p1MonsterDamage : mw.p2MonsterDamage;
		boolean asFwd = isP1 ? mw.isP1MonsterTemporarilyForward(idx) : mw.isP2MonsterTemporarilyForward(idx);
		// A Monster acting as a Forward is a Forward for every eligible purpose, its incoming-damage
		// modifiers included — 7-111R Geosgaeno's granted "the damage is reduced by 1000 instead".
		// Both callers are ability damage.
		if (asFwd) amount = modifyIncomingDamage(isP1, ForwardTarget.CardZone.MONSTER, idx, amount, true, unreduced);
		EffectDealer dealer = settleEffectDealer();
		if (amount <= 0) {
			mw.logEntry((isP1 ? "" : "[P2] ") + mons.get(idx).name() + " — damage reduced to 0");
			mw.fireShieldKickbacks();
			return;
		}
		int accum  = dmgList.get(idx) + amount;
		dmgList.set(idx, accum);
		mw.recordDamagedBy(mons.get(idx), dealer.card(), asFwd);
		int effPow = asFwd ? (isP1 ? mw.p1MonsterForwardPower(idx) : mw.p2MonsterForwardPower(idx))
		                   : (isP1 ? mw.effectiveP1MonsterPower(idx) : mw.effectiveP2MonsterPower(idx));
		mw.logEntry((isP1 ? "" : "[P2] ") + mons.get(idx).name() + " takes " + amount + " damage"
				+ (effPow > 0 ? " (" + (effPow - accum) + " remaining)" : ""));
		mw.floatDamage(mons.get(idx), isP1, amount);
		// Ahead of the break check, and found again after it, as in applyDamageToForward.
		CardRef damaged = mw.gameState.refTo(mons.get(idx));
		if (asFwd) {
			mw.autoAbilityTriggers.fireIsDealtDamageTriggers(damaged.card(), isP1, amount, dealer.asDamageDealer());
			idx = mw.identityIndexOf(mons, damaged.card());
			if (idx < 0 || mw.breakOnDealtDamageGrant(isP1, ForwardTarget.CardZone.MONSTER, idx, damaged.card(), amount)) {
				dealerActsOnDamaged(dealer, damaged, isP1, amount);
				mw.fireShieldKickbacks();
				return;
			}
		}
		// "Cannot be broken" holds for a Monster acting as a Forward as it does for a Forward: it
		// keeps the damage until the end of the turn (30-081R Don Tonberry at Damage 5).
		boolean shielded = asFwd && effPow > 0 && accum >= effPow
				&& mw.effectiveMonsterHasTrait(isP1, idx, CardData.Trait.CANNOT_BE_BROKEN);
		if (shielded) mw.logEntry((isP1 ? "" : "[P2] ") + mons.get(idx).name() + " survives lethal damage (cannot be broken)");
		if (effPow > 0 && accum >= effPow && !shielded) {
			if (isP1) mw.autoAbilityTriggers.breakP1MonsterSlot(idx); else mw.breakP2MonsterSlot(idx);
		} else {
			if (isP1) mw.refreshP1MonsterSlot(idx); else mw.refreshP2MonsterSlot(idx);
			// What it holds now may reach a "received N damage or more" cap (Don Tonberry's 20000).
			mw.enforceForwardBreakRuleProcess();
		}
		if (asFwd) dealerActsOnDamaged(dealer, damaged, isP1, amount);
		mw.fireShieldKickbacks();
	}

	void applyDamageToForward(boolean isP1, int idx, int rawAmount, boolean fromAbility, boolean unreduced) {
		if (idx >= (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).size()) return;
		if (rawAmount > 0 && divertAbilityDamage(new ForwardTarget(isP1, idx, ForwardTarget.CardZone.FORWARD),
				rawAmount, fromAbility, unreduced)) return;
		landDamageOnForward(isP1, idx, rawAmount, fromAbility, unreduced);
	}

	/**
	 * Where damage aimed at a Forward is dealt once "is dealt to [X] instead" has been applied: the
	 * slot it lands {@code on}, and the cards whose one-shot "the next damage dealt to it" that uses
	 * up ({@link #settleRoute}).
	 */
	record DamageRoute(ForwardTarget aimed, ForwardTarget on, List<CardData> spent) {
		boolean moved() { return !on.equals(aimed); }
	}

	/**
	 * Works out who is dealt the damage about to be dealt to the Forward at {@code aimed}: itself,
	 * whoever a one-shot "the next damage dealt to it is dealt to [X] instead" names (Kimahri 20-073C,
	 * Alexander 22-037R), or a standing stand-in (Daisy 18-060H, Tidus 26-112H). Settled ahead of the
	 * damage modifiers, so the ones that apply are those of the card the damage is dealt to. One
	 * replacement can lead to another, and each applies once.
	 *
	 * <p>Changes nothing: a blow that turns out not to be dealt uses up no one-shot.
	 *
	 * @param gone a card on its way off the field, which can take no more damage, or {@code null}
	 */
	DamageRoute routeDamage(ForwardTarget aimed, CardData gone) {
		List<CardData> spent = new ArrayList<>();
		List<CardData> stoodIn = new ArrayList<>();
		ForwardTarget on = aimed;
		while (true) {
			CardData card = mw.fieldCardAt(on.isP1(), on.zone(), on.idx());
			ForwardTarget next = null;
			if (mw.nextIncomingDmgRedirectMap.containsKey(card) && !spent.contains(card)) {
				spent.add(card);
				CardData named = mw.nextIncomingDmgRedirectMap.get(card);
				if (named != gone) next = forwardSlotOf(named);
			}
			if (next == null) {
				CardData standIn = mw.damageRedirectStandIn(card, on.isP1());
				if (standIn != null && standIn != gone && !stoodIn.contains(standIn)) {
					stoodIn.add(standIn);
					next = forwardSlotOf(standIn);
				}
			}
			if (next == null) return new DamageRoute(aimed, on, spent);
			on = next;
		}
	}

	/** Where the next damage dealt to the Character at {@code t} lands: itself, or whoever is dealt it instead ({@link #routeDamage}). */
	ForwardTarget takerOf(ForwardTarget t) {
		return mw.fieldForwardPower(t.isP1(), t.zone(), t.idx()) <= 0 ? t : routeDamage(t, null).on();
	}

	private static final Pattern ZEROES_EFFECT_DAMAGE = Pattern.compile(
			"(?i)^Damage from (?:opposing |your opponent's )?(?:(?<summons>Summons)(?: (?:and|or) (?<both>abilities))?|(?<abilities>abilities))\\b.*becomes 0\\b.*");

	/** Whether what the opponent's Summons, or its abilities, deal the Character at {@code t} becomes 0 for now ({@link #protections}). */
	boolean takesNoEffectDamage(ForwardTarget t, boolean bySummon) {
		return protections(t.isP1(), t.zone(), t.idx()).zeroed().stream().map(ZEROES_EFFECT_DAMAGE::matcher)
				.anyMatch(m -> m.matches() && (m.group("both") != null || (bySummon ? m.group("summons") : m.group("abilities")) != null));
	}

	/**
	 * Whether {@code damage} aimed at the Character at {@code t} breaks a card on its side:
	 * {@link MainWindow#fieldForwardBreakableBy}, asked of whoever takes the damage ({@link #takerOf}).
	 */
	boolean breaksTaker(ForwardTarget t, int damage) {
		ForwardTarget on = takerOf(t);
		return on.isP1() == t.isP1() && mw.fieldForwardBreakableBy(on.isP1(), on.zone(), on.idx(), damage);
	}

	/** Whether {@code damage} aimed at the Character at {@code t} breaks that very card, taking its own damage. */
	boolean breaksAimed(ForwardTarget t, int damage) {
		return takerOf(t).equals(t) && breaksTaker(t, damage);
	}

	/**
	 * The slots {@code damage} dealt to each of {@code swept} would break, on either side: a card that
	 * takes the damage of several (Daisy 18-060H) is dealt all of it, until it breaks. In the order the
	 * sweeps deal it — the Forward row from its end, then the Characters acting as Forwards — and as
	 * optimistic as {@link MainWindow#fieldForwardBreakableBy}.
	 */
	List<ForwardTarget> sweepBreaks(Collection<ForwardTarget> swept, int damage) {
		List<ForwardTarget> order = new ArrayList<>(swept);
		order.sort(Comparator.comparing((ForwardTarget t) -> t.zone() != ForwardTarget.CardZone.FORWARD)
				.thenComparing(Comparator.comparingInt(ForwardTarget::idx).reversed()));
		Map<ForwardTarget, Integer> dealt = new HashMap<>();
		List<ForwardTarget> broken = new ArrayList<>();
		CardData gone = null;
		for (ForwardTarget t : order) {
			if (broken.contains(t)) continue;
			ForwardTarget on = routeDamage(t, gone).on();
			if (broken.contains(on)) on = t;
			if (!mw.fieldForwardBreakableBy(on.isP1(), on.zone(), on.idx(), dealt.merge(on, damage, Integer::sum))) continue;
			broken.add(on);
			gone = mw.fieldCardAt(on.isP1(), on.zone(), on.idx());
		}
		return broken;
	}

	/** Uses up the one-shots {@code route} went through and says where the damage went, as it is dealt. */
	void settleRoute(DamageRoute route) {
		route.spent().forEach(mw.nextIncomingDmgRedirectMap::remove);
		if (!route.moved()) return;
		ForwardTarget from = route.aimed(), to = route.on();
		mw.logEntry((from.isP1() ? "" : "[P2] ") + mw.fieldCardAt(from.isP1(), from.zone(), from.idx()).name()
				+ " — damage dealt to " + (to.isP1() ? "" : "[P2] ")
				+ mw.fieldCardAt(to.isP1(), to.zone(), to.idx()).name() + " instead");
	}

	/** The slot of {@code card} on either field while it is a Forward or acting as one, else {@code null}. */
	private ForwardTarget forwardSlotOf(CardData card) {
		Boolean side = mw.fieldSideOf(card);
		return side != null && mw.isFieldForward(card, side) ? mw.findFieldSlot(card, side) : null;
	}

	/** Deals the damage aimed at {@code aimed} to whoever takes it instead; {@code false} when nobody does. */
	private boolean divertAbilityDamage(ForwardTarget aimed, int amount, boolean fromAbility, boolean unreduced) {
		DamageRoute route = routeDamage(aimed, null);
		settleRoute(route);
		if (!route.moved()) return false;
		ForwardTarget on = route.on();
		switch (on.zone()) {
			case MONSTER -> landDamageOnMonster(on.isP1(), on.idx(), amount, unreduced);
			case BACKUP  -> landDamageOnBackup(on.isP1(), on.idx(), amount, unreduced);
			default      -> landDamageOnForward(on.isP1(), on.idx(), amount, fromAbility, unreduced);
		}
		return true;
	}

	/** {@link #applyDamageToForward} on the Forward that takes the damage, whoever it was aimed at. */
	private void landDamageOnForward(boolean isP1, int idx, int rawAmount, boolean fromAbility, boolean unreduced) {
		List<CardData>  fwds   = isP1 ? mw.p1ForwardCards   : mw.p2ForwardCards;
		List<Integer>   dmgList = isP1 ? mw.p1ForwardDamage  : mw.p2ForwardDamage;
		int amount = modifyIncomingDamage(isP1, idx, rawAmount, fromAbility, unreduced);
		EffectDealer dealer = settleEffectDealer();
		CardRef damaged = mw.gameState.refTo(fwds.get(idx));
		// try/finally so every one of the early returns below still pays out the shields the
		// reduction above just spent. Dealt here, at the end, because a kickback is damage:
		// it can break a Forward and renumber the zone this call is indexing into.
		try {
			if (amount <= 0) {
				mw.logEntry((isP1 ? "" : "[P2] ") + fwds.get(idx).name() + " — damage blocked");
				return;
			}
			int accum  = dmgList.get(idx) + amount;
			dmgList.set(idx, accum);
			(mw.turn(isP1).cardsTookDamageThisTurn).add(fwds.get(idx).name());
			mw.recordDamagedBy(fwds.get(idx), dealer.card());
			int effPow = isP1 ? mw.effectiveP1ForwardPower(idx) : mw.effectiveP2ForwardPower(idx);
			mw.logEntry((isP1 ? "" : "[P2] ") + fwds.get(idx).name() + " takes " + amount + " damage"
					+ (effPow > 0 ? " (" + (effPow - accum) + " remaining)" : ""));
			// Ahead of the triggers below, which can move the card or break it.
			mw.floatDamage(fwds.get(idx), isP1, amount);
			// Fires on being dealt damage, so before the break check below — 28-043R Gi Nattak's
			// trigger still resolves when the damage is lethal.
			CardData damagedCard = fwds.get(idx);
			mw.autoAbilityTriggers.fireIsDealtDamageTriggers(damagedCard, isP1, amount, dealer.asDamageDealer());
			// A trigger the layer resolves inline can move the damaged Forward — 9-072H Baigan puts
			// himself into the Break Zone — so it is found again by identity before anything below
			// indexes the row. Gone from the field, there is nothing left to break.
			if (idx >= fwds.size() || fwds.get(idx) != damagedCard) {
				idx = mw.identityIndexOf(fwds, damagedCard);
				if (idx < 0) return;
			}
			// "When this Forward is dealt damage, break this Forward." — Vallaide 22-020R's grant, on
			// the Forward that just took the damage. Ahead of the lethal check below because any damage
			// at all is enough, and a Forward the damage would have broken anyway leaves by this route.
			if (mw.breakOnDealtDamageGrant(isP1, ForwardTarget.CardZone.FORWARD, idx,
					fwds.get(idx), amount)) return;
			if (effPow > 0 && accum >= effPow) {
				CardData fwd = fwds.get(idx);
				if (isP1 ? mw.effectiveP1HasTrait(idx, CardData.Trait.CANNOT_BE_BROKEN)
				         : mw.effectiveP2HasTrait(idx, CardData.Trait.CANNOT_BE_BROKEN)) {
					mw.logEntry((isP1 ? "" : "[P2] ") + fwd.name() + " survives lethal damage (cannot be broken — damage clears at end of turn)");
					if (isP1) mw.refreshP1ForwardSlot(idx); else mw.refreshP2ForwardSlot(idx);
				} else {
					mw.leavingByRuleProcess = true;
					if (isP1) mw.breakP1Forward(idx); else mw.breakP2Forward(idx);
				}
			} else {
				if (isP1) mw.refreshP1ForwardSlot(idx); else mw.refreshP2ForwardSlot(idx);
			}
		} finally {
			if (amount > 0) dealerActsOnDamaged(dealer, damaged, isP1, amount);
			mw.fireShieldKickbacks();
		}
	}

	/**
	 * Who deals one instance of an effect's damage.
	 *
	 * @param card      the dealing card, or {@code null} when nobody is to be credited
	 * @param isP1      which side controls {@code card}
	 * @param abilities the auto abilities it had as it dealt the damage; none for a card off the field
	 * @param standing  whether it was on the field as it dealt it, for the cards watching it
	 */
	record EffectDealer(CardData card, boolean isP1, List<AutoAbility> abilities, boolean standing) {
		/** Damage no card on the field is dealing. */
		static final EffectDealer NOBODY = new EffectDealer(null, false, List.of(), false);

		AutoAbilityTriggers.DamageDealer asDamageDealer() {
			return card == null ? null : new AutoAbilityTriggers.DamageDealer(card, isP1, true);
		}
	}

	/**
	 * Who deals the instance of effect damage under way, when it is not the card whose Summon or
	 * ability is resolving: "each Forward deals damage equal to its power to the other" (4-093R
	 * Hecatoncheir, 19-062R Nacht) has the Forwards deal it. {@code null} outside one.
	 */
	private EffectDealer effectDealer;

	/** Deals {@code damage}, one instance of it, as {@code dealer}'s. */
	void dealAs(EffectDealer dealer, Runnable damage) {
		EffectDealer outer = effectDealer;
		effectDealer = dealer;
		try {
			damage.run();
		} finally {
			effectDealer = outer;
		}
	}

	/** {@code card} as the dealer of an effect's damage, with the abilities it has now; nobody once it is off the field. */
	EffectDealer standingDealer(CardData card) {
		Boolean side = card == null ? null : mw.fieldSideOf(card);
		return side == null ? EffectDealer.NOBODY
				: new EffectDealer(card, side, mw.abilitiesWhileDamaging(card), true);
	}

	/**
	 * The card whose outgoing-damage modifiers an effect's damage goes through: the Forward an effect
	 * has deal it, else the card whose ability is resolving. {@code null} for a Summon's own damage.
	 */
	CardData damageSource() {
		return effectDealer != null ? effectDealer.card() : mw.currentAbilitySource;
	}

	/** The card dealing the damage of the effect resolving, a Summon included, or {@code null} when nothing is known to be. */
	CardData effectDamageDealer() {
		AutoAbilityTriggers.DamageDealer by = effectDealer == null ? abilityDamageDealer() : null;
		return effectDealer != null ? effectDealer.card() : by == null ? null : by.card();
	}

	/** Which side {@link #damageSource()} is on. */
	private boolean damageSourceIsP1() {
		return effectDealer != null ? effectDealer.isP1() : mw.currentAbilitySourceIsP1;
	}

	/**
	 * The dealer of the instance of effect damage just modified. The Forward an effect had deal it is
	 * done dealing: what the damage sets off is not its damage.
	 */
	private EffectDealer settleEffectDealer() {
		EffectDealer named = effectDealer;
		effectDealer = null;
		if (named != null) return named;
		AutoAbilityTriggers.DamageDealer by = abilityDamageDealer();
		if (by == null) return EffectDealer.NOBODY;
		boolean standing = !by.card().isSummon() && mw.fieldSideOf(by.card()) != null;
		return new EffectDealer(by.card(), by.isP1(),
				standing ? mw.abilitiesWhileDamaging(by.card()) : List.of(), standing);
	}

	/**
	 * What {@code dealer}'s side does on its having dealt {@code damaged} an effect's damage: "When
	 * [X] deals damage to a Forward" is said of any damage it deals, its abilities' as much as battle's
	 * (4-039R Rogue, 27-125S Luso). Run once the damage has broken whatever it breaks, so nothing here
	 * is aimed at a card on its way out.
	 */
	private void dealerActsOnDamaged(EffectDealer dealer, CardRef damaged, boolean damagedIsP1, int amount) {
		if (dealer.card() == null) return;
		ForwardTarget at = mw.gameState.isCurrent(damaged) ? mw.findFieldSlot(damaged.card(), damagedIsP1) : null;
		if (at != null)
			fireBreaktouchForDamage(dealer.card(), dealer.abilities(), dealer.isP1(), damagedIsP1, at.zone(), at.idx(), amount);
		else
			echoDamagePastBroken(dealer.card(), dealer.abilities(), dealer.isP1(), amount);
		if (dealer.standing())
			mw.autoAbilityTriggers.triggerAutoAbilitiesForDealsDamageToForward(dealer.card(), dealer.isP1(), damagedIsP1);
	}

	/**
	 * The card whose Summon or ability is dealing the damage, with its side. The ability source is
	 * preferred over the Summon one: while an ability of a Character resolves, that Character is the
	 * damager, and {@code currentSummonSource} may still be holding an earlier caster. An ability's
	 * card is placed by where it stands: the inline trigger paths set the source without its side
	 * flag. {@code null} when nothing is known to be resolving, and so nobody is credited.
	 */
	private AutoAbilityTriggers.DamageDealer abilityDamageDealer() {
		if (mw.currentAbilitySource != null) {
			Boolean side = mw.fieldSideOf(mw.currentAbilitySource);
			return new AutoAbilityTriggers.DamageDealer(mw.currentAbilitySource,
					side != null ? side : mw.currentAbilitySourceIsP1, true);
		}
		if (mw.currentSummonSource != null)
			return new AutoAbilityTriggers.DamageDealer(mw.currentSummonSource, mw.currentSummonSourceIsP1, true);
		return null;
	}

	/**
	 * Resolves Gulool Ja Ja 27-007H's echo: the damage just dealt is dealt again to another Forward
	 * the opponent controls.
	 *
	 * <p>The printed sentence names neither of the two things it depends on — "that Forward" is the
	 * card the trigger damaged and "the same amount" is how much it took — so both are substituted
	 * from the event and the result goes through the ordinary chain. That reuses the whole choose
	 * and damage machinery rather than rebuilding a selection here.
	 *
	 * <p>The exclusion is written as a card-name filter, which is the only exclusion the choose
	 * grammar has. A second copy of the damaged card's name is therefore excluded too — the same
	 * reading every printed "other than [name]" gets, and the closest the selection layer can come
	 * to a pronoun.
	 *
	 * @param damaged the card the damage was dealt to, or {@code null} once it has left the field,
	 *     when every Forward there is another one
	 */
	private void echoDamageToAnotherForward(AutoAbility fa, CardData source, boolean sourceIsP1,
			CardData damaged, int amount) {
		if (amount <= 0) return;
		// Once per turn, recorded the way executeAutoAbilityImpl records it — this path never
		// reaches that method, so the cap has to be applied here or it is no cap at all.
		if (fa.oncePerTurn()) {
			if (mw.usedOncePerTurnAbilities.getOrDefault(source, java.util.Set.of())
					.contains(fa.effectText())) {
				mw.logEntry((sourceIsP1 ? "" : "[P2] ") + source.name()
						+ " — echo already used this turn");
				return;
			}
			mw.usedOncePerTurnAbilities.computeIfAbsent(source, k -> new java.util.HashSet<>())
					.add(fa.effectText());
		}
		Matcher m = AutoAbilityTriggers.FA_DAMAGE_ECHO_TO_OTHER_FORWARD.matcher(fa.effectText().trim());
		if (!m.matches()) return;
		String rewritten = m.group("head") + (damaged == null ? "" : " other than Card Name " + damaged.name())
				+ ". Deal it " + amount + " damage.";
		Consumer<GameContext> effect = ActionResolver.parse(rewritten, source);
		if (effect == null) {
			mw.logEntry("[AutoAbility] Unrecognized echo effect: " + rewritten);
			return;
		}
		mw.logEntry((sourceIsP1 ? "" : "[P2] ") + source.name() + " — echoes " + amount
				+ " damage to another Forward");
		runAsAbilityOf(source, sourceIsP1, () -> effect.accept(mw.buildGameContext(sourceIsP1)));
	}

	/**
	 * "When [X] deals damage to a Forward" for a Forward the damage has already taken off the field:
	 * nothing is left to break or dull, but Gulool Ja Ja 27-007H's damage still passes on to another.
	 */
	void echoDamagePastBroken(CardData source, List<AutoAbility> abilities, boolean sourceIsP1, int amount) {
		for (AutoAbility fa : abilities) {
			if (!fa.trigger().equals("deals damage to forward")
					|| !fa.triggerCard().equalsIgnoreCase(source.name())
					|| !AutoAbilityTriggers.FA_DAMAGE_ECHO_TO_OTHER_FORWARD.matcher(fa.effectText().trim()).matches()) continue;
			echoDamageToAnotherForward(fa, source, sourceIsP1, null, amount);
			return;
		}
	}

	/** Runs {@code effect}, an ability of {@code source}'s resolved on the spot, with it as the ability's card. */
	private void runAsAbilityOf(CardData source, boolean sourceIsP1, Runnable effect) {
		CardData prevSource     = mw.currentAbilitySource;
		boolean  prevSourceIsP1 = mw.currentAbilitySourceIsP1;
		boolean  prevSpecial    = mw.currentAbilityIsSpecial;
		mw.currentAbilitySource     = source;
		mw.currentAbilitySourceIsP1 = sourceIsP1;
		mw.currentAbilityIsSpecial  = false;
		try {
			effect.run();
		} finally {
			mw.currentAbilitySource     = prevSource;
			mw.currentAbilitySourceIsP1 = prevSourceIsP1;
			mw.currentAbilityIsSpecial  = prevSpecial;
		}
	}

	/** Forward-zone overload for a source still standing where it dealt the damage. */
	boolean fireBreaktouchForDamage(CardData source, boolean sourceIsP1,
			boolean damagedIsP1, int damagedIdx, int amount) {
		return fireBreaktouchForDamage(source, mw.effectiveAutoAbilities(source), sourceIsP1, damagedIsP1,
				ForwardTarget.CardZone.FORWARD, damagedIdx, amount);
	}

	/** @param abilities the auto abilities {@code source} had as it dealt the damage */
	boolean fireBreaktouchForDamage(CardData source, List<AutoAbility> abilities, boolean sourceIsP1,
			boolean damagedIsP1, ForwardTarget.CardZone damagedZone, int damagedIdx, int amount) {
		CardData damaged = mw.fieldCombatant(damagedIsP1, damagedZone, damagedIdx);
		if (damaged == null) return false;

		// Case 1: source card itself has "deals damage to forward" auto-ability.
		// The effective list, not the printed one: Tonberry 19-097C and The Mandragoras 25-048R hand
		// themselves this very trigger along with the Forward body that does the damaging, and read
		// off the printed abilities alone a granted Breaktouch never fired. Mirrors the attack and
		// block walks in AutoAbilityTriggers, which have read the effective list all along.
		for (AutoAbility fa : abilities) {
			if (!fa.trigger().equals("deals damage to forward")) continue;
			if (!fa.triggerCard().equalsIgnoreCase(source.name())) continue;
			// Not every trigger of this shape is Breaktouch. 4-039R Rogue dulls and Freezes the
			// damaged Forward instead, and breaking it here would be plainly wrong rather than
			// merely incomplete. Such effects name no target of their own — "it" is the card just
			// damaged — so they resolve with it preloaded.
			if (ActionResolver.isTriggeredTargetAction(fa.effectText())) {
				runOnDamagedCard(fa, source, sourceIsP1, damagedIsP1, damagedZone, damagedIdx);
				return false;
			}
			// Gulool Ja Ja 27-007H passes the damage on to a second Forward instead.
			if (AutoAbilityTriggers.FA_DAMAGE_ECHO_TO_OTHER_FORWARD.matcher(fa.effectText().trim()).matches()) {
				echoDamageToAnotherForward(fa, source, sourceIsP1, damaged, amount);
				return false;
			}
			// Only the printings that say so break. This used to be the fallback for everything the
			// two branches above did not claim, which handed Gulool Ja Ja a Breaktouch he does not
			// print; an unrecognised shape now does nothing, and says so.
			if (!AutoAbilityTriggers.FA_BREAKTOUCH_BREAK_IT.matcher(fa.effectText().trim()).matches()) {
				mw.logEntry((sourceIsP1 ? "" : "[P2] ") + source.name()
						+ " — unrecognised \"deals damage to a Forward\" effect: " + fa.effectText());
				return false;
			}
			return breakDamaged(source, sourceIsP1, "Breaktouch!", new ForwardTarget(damagedIsP1, damagedIdx, damagedZone));
		}

		// Case 2: source is a Summon of matching element; check caster's field for the Summon trigger
		if (source.isSummon()) {
			CardData breaker = breakerForSummon(source, sourceIsP1);
			if (breaker != null)
				return breakDamaged(breaker, sourceIsP1, "Breaktouch (Summon)!", new ForwardTarget(damagedIsP1, damagedIdx, damagedZone));
		}
		return false;
	}

	/**
	 * Breaks the damaged Forward at {@code t} by an ability of {@code source}'s — "When this Forward deals battle
	 * damage to a Forward, break that Forward." — and returns whether that took it off its slot. An ability
	 * like any other that breaks without dealing damage: a Forward that cannot be broken, or not by those,
	 * stays where it is.
	 */
	boolean breakDamaged(CardData source, boolean sourceIsP1, String how, ForwardTarget t) {
		CardData base = mw.fieldCardAt(t.isP1(), t.zone(), t.idx());
		mw.logEntry((sourceIsP1 ? "" : "[P2] ") + source.name() + " — " + how + " on "
				+ (t.isP1() ? "" : "[P2] ") + mw.fieldCombatant(t.isP1(), t.zone(), t.idx()).name());
		runAsAbilityOf(source, sourceIsP1, () -> mw.buildGameContext(sourceIsP1).breakTarget(t));
		return mw.findFieldSlot(base, t.isP1()) == null;
	}

	/** The Forward of its caster's that breaks what {@code summon} damages (Ramuh, Lord of Levin 14-090R), or {@code null}. */
	private CardData breakerForSummon(CardData summon, boolean casterIsP1) {
		for (CardData fieldCard : casterIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards)
			for (AutoAbility fa : mw.abilitiesWhileDamaging(fieldCard))
				for (String e : summon.elements())
					if (fa.trigger().equalsIgnoreCase(e + " summon deals damage to forward")) return fieldCard;
		return null;
	}

	/**
	 * Whether the Summon or ability resolving breaks a Forward it damages however little it deals: its
	 * card breaks what it damages (27-125S Luso), or another of its side's does so for its Summons.
	 */
	boolean resolvingDamageBreaks() {
		AutoAbilityTriggers.DamageDealer by = abilityDamageDealer();
		if (by == null) return false;
		if (by.card().isSummon()) return breakerForSummon(by.card(), by.isP1()) != null;
		return mw.fieldSideOf(by.card()) != null && breaksWhatItDamages(by.card());
	}

	/** Whether {@code card} breaks every Forward it deals damage to, by an ability of its own (27-125S Luso). */
	boolean breaksWhatItDamages(CardData card) {
		return breaksOn("deals damage to forward", card.name(), card);
	}

	/** Whether {@code card} breaks every Forward that deals it damage, by an ability of its own (17-082R Lich). */
	boolean breaksItsDamager(CardData card) {
		return breaksOn("is dealt damage", card.name() + " by a forward", card);
	}

	private boolean breaksOn(String trigger, String subject, CardData card) {
		return mw.abilitiesWhileDamaging(card).stream().anyMatch(fa -> fa.trigger().equals(trigger)
				&& subject.equalsIgnoreCase(fa.triggerCard())
				&& AutoAbilityTriggers.FA_BREAKTOUCH_BREAK_IT.matcher(fa.effectText().trim()).matches());
	}

	/**
	 * Resolves a "deals damage to a Forward" ability whose target is the card just damaged, with
	 * that card preloaded — the same route {@code AutoAbilityTriggers} uses for the watchers whose
	 * effects say "it" rather than naming a target.
	 */
	private void runOnDamagedCard(AutoAbility fa, CardData source, boolean sourceIsP1,
			boolean damagedIsP1, ForwardTarget.CardZone damagedZone, int damagedIdx) {
		Consumer<GameContext> effect = ActionResolver.parse(fa.effectText(), source);
		if (effect == null) return;

		GameContext ctx = mw.buildGameContext(sourceIsP1);
		ctx.preloadTargets(List.of(new ForwardTarget(damagedIsP1, damagedIdx, damagedZone)));
		runAsAbilityOf(source, sourceIsP1, () -> {
			mw.logEntry((sourceIsP1 ? "" : "[P2] ") + source.name() + " — " + fa.effectText());
			effect.accept(ctx);
		});
	}

	/** Applies ability/combat damage to a backup that is currently acting as a Forward. */
	void applyDamageToBackup(boolean isP1, int idx, int amount, boolean unreduced) {
		CardData[] backs = isP1 ? mw.p1BackupCards : mw.p2BackupCards;
		if (idx < 0 || idx >= backs.length || backs[idx] == null || amount <= 0) return;
		boolean asFwd = isP1 ? mw.isP1BackupTemporarilyForward(idx) : mw.isP2BackupTemporarilyForward(idx);
		if (!asFwd) return;
		if (divertAbilityDamage(new ForwardTarget(isP1, idx, ForwardTarget.CardZone.BACKUP), amount, true, unreduced)) return;
		landDamageOnBackup(isP1, idx, amount, unreduced);
	}

	/** {@link #applyDamageToBackup} on the Backup that takes the damage, whoever it was aimed at. */
	private void landDamageOnBackup(boolean isP1, int idx, int amount, boolean unreduced) {
		CardData[] backs = isP1 ? mw.p1BackupCards : mw.p2BackupCards;
		CardData c = backs[idx];
		// As in landDamageOnMonster: both callers are ability damage, to a card that is a Forward.
		amount = modifyIncomingDamage(isP1, ForwardTarget.CardZone.BACKUP, idx, amount, true, unreduced);
		EffectDealer dealer = settleEffectDealer();
		if (amount <= 0) {
			mw.logEntry((isP1 ? "" : "[P2] ") + c.name() + " — damage reduced to 0");
			mw.fireShieldKickbacks();
			return;
		}
		CardRef damaged = mw.gameState.refTo(c);
		Map<CardData, Integer> dmgMap = isP1 ? mw.p1BackupForwardDamage : mw.p2BackupForwardDamage;
		int accum = dmgMap.getOrDefault(c, 0) + amount;
		dmgMap.put(c, accum);
		mw.recordDamagedBy(c, dealer.card());
		int effPow = isP1 ? mw.p1BackupForwardPower(idx) : mw.p2BackupForwardPower(idx);
		mw.logEntry((isP1 ? "" : "[P2] ") + c.name() + " takes " + amount + " damage"
				+ (effPow > 0 ? " (" + (effPow - accum) + " remaining)" : ""));
		mw.floatDamage(c, isP1, amount);
		mw.autoAbilityTriggers.fireIsDealtDamageTriggers(c, isP1, amount, dealer.asDamageDealer());
		// See landDamageOnForward: a Backup acting as a Forward can carry the grant too.
		if (backs[idx] != c || mw.breakOnDealtDamageGrant(isP1, ForwardTarget.CardZone.BACKUP, idx, c, amount)) {
			dealerActsOnDamaged(dealer, damaged, isP1, amount);
			mw.fireShieldKickbacks();
			return;
		}
		boolean shielded = effPow > 0 && accum >= effPow
				&& mw.effectiveBackupHasTrait(isP1, idx, CardData.Trait.CANNOT_BE_BROKEN);
		if (shielded) mw.logEntry((isP1 ? "" : "[P2] ") + c.name() + " survives lethal damage (cannot be broken)");
		if (effPow > 0 && accum >= effPow && !shielded) {
			if (isP1) mw.autoAbilityTriggers.breakP1BackupSlot(idx); else mw.breakP2BackupSlot(idx);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForBrokenByOpponent(c, isP1);
		} else {
			if (isP1) mw.refreshP1BackupSlot(idx); else mw.refreshP2BackupSlot(idx);
			mw.enforceForwardBreakRuleProcess();
		}
		dealerActsOnDamaged(dealer, damaged, isP1, amount);
		mw.fireShieldKickbacks();
	}
}
