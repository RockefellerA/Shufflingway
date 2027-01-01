package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** Card behavior tests, one of CardBehaviorNNTest's numbered parts: {@link CardBehaviorSupport} says how they are laid out. */
public class CardBehavior04Test extends CardBehaviorSupport {

	// =========================================================================================
	// Tchakka 18-092C: "The Forwards of an Element other than Water lose 1000 power." — a debuff
	// naming no controller, so it reaches both boards, and excluding an Element rather than
	// selecting one.
	// =========================================================================================

	private static final String TCHAKKA_18_092C =
			"The Forwards of an Element other than Water lose 1000 power.";

	@Test
	void tchakkaShrinksEveryNonWaterForwardOnBothBoards() {
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeForwardWithPowerGrant("Tchakka", "Water", 7000, TCHAKKA_18_092C));
		mw.placeCardInForwardZone(makeForward("Ally", "Fire", 3, 7000));      // P1 idx 1
		placeP2Forward(mw, makeForward("Enemy", "Fire", 3, 7000));            // P2 idx 0
		placeP2Forward(mw, makeForward("Wet Enemy", "Water", 3, 7000));       // P2 idx 1

		assertEquals(7000, mw.effectiveP1ForwardPower(0), "Tchakka is Water — it spares itself");
		assertEquals(6000, mw.effectiveP1ForwardPower(1), "its own side is not exempt");
		assertEquals(6000, mw.effectiveP2ForwardPower(0), "and neither is the opponent's");
		assertEquals(7000, mw.effectiveP2ForwardPower(1), "Water is spared wherever it stands");
	}

	@Test
	void aMultiElementForwardCarryingTheNamedElementIsSpared() {
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeForwardWithPowerGrant("Tchakka", "Water", 7000, TCHAKKA_18_092C));
		mw.placeCardInForwardZone(makeForward("Hybrid", "Water/Fire", 3, 7000));  // P1 idx 1

		assertEquals(7000, mw.effectiveP1ForwardPower(1),
				"\"other than Water\" is not \"not only Water\" — having the Element is enough");
	}

	@Test
	void theDebuffParsesAsOneGrantPerSide() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(TCHAKKA_18_092C, "Forward");
		assertEquals(2, grants.size(), "one side each, since a grant scopes to one at a time");
		assertEquals(1, grants.stream().filter(FieldPowerGrant::affectsOpponent).count());
		for (FieldPowerGrant g : grants) {
			assertEquals(-1000, g.powerBonus());
			assertEquals("Water", g.excludeElement());
		}
	}

	// =========================================================================================
	// Chocobo 2-060C: "The Forwards forming a party with Chocobo gain First Strike." — a grant
	// conditioned on board state that exists only while a party is declared.
	// =========================================================================================

	private static final String CHOCOBO_2_060C =
			"First Strike[[br]]The Forwards forming a party with Chocobo gain First Strike.";

	@Test
	void chocobosPartyGrantIsLiveOnlyWhileThePartyIs() {
		MainWindow mw = new MainWindow();
		CardData chocobo = makeForwardWithPowerGrant("Chocobo", "Wind", 7000, CHOCOBO_2_060C);
		CardData friend  = makeForward("Moogle", "Wind", 3, 7000);
		mw.placeCardInForwardZone(chocobo);  // idx 0
		mw.placeCardInForwardZone(friend);   // idx 1

		assertFalse(mw.effectiveP1HasTrait(1, CardData.Trait.FIRST_STRIKE),
				"no party declared — nobody is forming one with Chocobo");

		mw.p1DeclaredAttackers.addAll(List.of(chocobo, friend));
		assertTrue(mw.effectiveP1HasTrait(1, CardData.Trait.FIRST_STRIKE),
				"attacking together is what forms the party");
	}

	@Test
	void aLoneChocoboFormsAPartyWithNobody() {
		MainWindow mw = new MainWindow();
		CardData chocobo = makeForwardWithPowerGrant("Chocobo", "Wind", 7000, CHOCOBO_2_060C);
		CardData bystander = makeForward("Moogle", "Wind", 3, 7000);
		mw.placeCardInForwardZone(chocobo);
		mw.placeCardInForwardZone(bystander);

		mw.p1DeclaredAttackers.add(chocobo);   // attacking alone
		assertFalse(mw.effectiveP1HasTrait(1, CardData.Trait.FIRST_STRIKE),
				"a Forward sitting at home is not in the attacker's party");
	}

	@Test
	void thePartyGrantCarriesTheNameItWasPrintedWith() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(CHOCOBO_2_060C, "Forward");
		assertEquals(1, grants.size());
		assertEquals("Chocobo", grants.get(0).partyWithCardName(),
				"carried rather than reduced to a self-reference, so a future printing naming "
				+ "somebody else cannot silently become one");
		assertEquals(Set.of(CardData.Trait.FIRST_STRIKE), grants.get(0).grantedTraits());
	}

	// =========================================================================================
	// Tifa 11-071L: "If you control a Card Name Cloud, the cost for playing Tifa onto the field is
	// reduced by 1 and can be paid with CP of any Element." — one sentence carrying a conditional
	// discount and a payment permission. The trailing clause used to defeat the end anchor, losing
	// both halves.
	// =========================================================================================

	private static final String TIFA_11_071L =
			"If you control a Card Name Cloud, the cost for playing Tifa onto the field is "
			+ "reduced by 1 and can be paid with CP of any Element.";

	/** Tifa 11-071L as a 5-cost hand card carrying her own cost modifier. */
	private static CardData makeTifa() {
		return new CardData(null, "Tifa", "Earth", 5, 8000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(TIFA_11_071L, "Forward"),
				List.of(), List.of(), List.of(), List.of(),
				CardData.parseSelfCostModifiers(TIFA_11_071L),
				List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, TIFA_11_071L);
	}

	@Test
	void tifasDiscountAndPaymentPermissionBothWaitOnCloud() {
		MainWindow mw = new MainWindow();
		CardData tifa = makeTifa();

		assertEquals(5, mw.effectiveCastCost(tifa), "no Cloud — the printed cost stands");
		assertFalse(mw.selfGrantsAnyElement(tifa), "and no payment permission either");

		mw.placeCardInForwardZone(makeForward("Cloud", "Ice", 4, 8000));
		assertEquals(4, mw.effectiveCastCost(tifa), "Cloud on the field opens the discount");
		assertTrue(mw.selfGrantsAnyElement(tifa), "and the same condition opens the permission");
	}

	@Test
	void tifasSentenceIsOneCostModifierRatherThanAFieldAbility() {
		List<SelfCostModifier> mods = CardData.parseSelfCostModifiers(TIFA_11_071L);
		assertEquals(1, mods.size());
		SelfCostModifier mod = mods.get(0);
		assertEquals(1, mod.amountPerUnit());
		assertFalse(mod.isIncrease());
		assertEquals(SelfCostModifier.ScalingType.IF_CONTROL_NAME, mod.scalingType());
		assertEquals("Cloud", mod.param1());
		assertTrue(mod.anyElement(), "the trailing clause rides the same modifier");
		assertTrue(CardData.parseFieldAbilities(TIFA_11_071L, "Forward").isEmpty(),
				"and the sentence is no longer also reported as an unhandled field ability");
	}

	// =========================================================================================
	// Variable counter costs: "remove X [Name] Counters from [Self]:" (Lenna 12-109L, Leo 13-067L)
	//
	// The counter-cost pattern accepted only a literal count, so the whole ability failed to parse
	// as an action ability and fell through into the field-ability list. The effect half already
	// worked — Zemus 5-108L prints it verbatim behind a 《X》 CP cost — so what X means here is the
	// same xValue that cost produces, sourced from the counters spent instead of from CP.
	// =========================================================================================

	private static final String LENNA_12_109L_ABILITY =
			"《Dull》, remove X Arise Counters from Lenna: Choose 1 Forward in your Break Zone. "
			+ "If its cost is X, play it onto the field.";

	@Test
	void aVariableCounterCostParsesAsAnActionAbility() {
		for (String[] c : new String[][]{{"Lenna", LENNA_12_109L_ABILITY, "Arise"},
		                                 {"Leo",   LEO_13_067L_ABILITY,   "Kingdom"}}) {
			List<ActionAbility> abilities = CardData.parseActionAbilities(c[1]);
			assertEquals(1, abilities.size(), c[0] + " parses as one action ability");
			List<CounterCost> costs = abilities.get(0).counterCosts();
			assertEquals(1, costs.size(), c[0] + " carries its counter cost");
			assertTrue(costs.get(0).variable(), c[0] + "'s amount is chosen at activation");
			assertEquals(c[2], costs.get(0).counterName());
			assertEquals(c[0], costs.get(0).cardName());
			assertTrue(CardData.parseFieldAbilities(c[1], "Forward").isEmpty(),
					c[0] + " no longer leaks into the field-ability list");
		}
	}

	@Test
	void aFixedCounterCostStillParsesAsBefore() {
		List<CounterCost> costs = CardData.parseActionAbilities(
				"Remove 1 Shuriken Counter from Edge: Choose 1 Forward. Deal it 3000 damage.")
				.get(0).counterCosts();
		assertEquals(1, costs.size());
		assertFalse(costs.get(0).variable(), "a literal count is not the X form");
		assertEquals(1, costs.get(0).count());
	}

	@Test
	void aVariableCostNeedsOnlyOneCounterToBeActivatable() {
		MainWindow mw = new MainWindow();
		CardData lenna = makeForward("Lenna", "Light", 5, 9000,
				CardData.parseActionAbilities(LENNA_12_109L_ABILITY));
		mw.placeCardInForwardZone(lenna);
		CounterCost cc = lenna.actionAbilities().get(0).counterCosts().get(0);

		assertFalse(mw.autoAbilityTriggers.counterCostSatisfied(cc, lenna),
				"X = 0 buys nothing, so an empty card cannot pay");
		mw.gameState.placeCounters(lenna, "Arise", 1);
		assertTrue(mw.autoAbilityTriggers.counterCostSatisfied(cc, lenna));
	}

	@Test
	void theCountersSpentBecomeTheXTheEffectReads() {
		// Driven from P2's seat so the amount is chosen without a dialog.
		MainWindow mw = new MainWindow();
		CardData lenna = makeForward("Lenna", "Light", 5, 9000,
				CardData.parseActionAbilities(LENNA_12_109L_ABILITY));
		placeP2Forward(mw, lenna);
		mw.gameState.placeCounters(lenna, "Arise", 5);
		// Costs 2 and 4 are reachable; 7 is not, and nothing should be spent reaching for it.
		for (int cost : new int[]{2, 4, 7})
			mw.gameState.getP2BreakZone().add(makeForward("Bz" + cost, "Light", cost, 5000));

		mw.autoAbilityTriggers.executeP2AbilityActivation(
				lenna.actionAbilities().get(0), lenna, () -> {}, new ArrayList<>(), new ArrayList<>(), 0);

		assertEquals(4, mw.gameState.peekStack().xValue(),
				"the most expensive Break Zone Forward within reach sets X");
		assertEquals(1, mw.gameState.getCounters(lenna, "Arise"), "and 4 of the 5 counters paid for it");
	}

	@Test
	void anUnreachableBreakZoneDoesNotStopTheAbilityResolving() {
		MainWindow mw = new MainWindow();
		CardData lenna = makeForward("Lenna", "Light", 5, 9000,
				CardData.parseActionAbilities(LENNA_12_109L_ABILITY));
		placeP2Forward(mw, lenna);
		mw.gameState.placeCounters(lenna, "Arise", 3);
		mw.gameState.getP2BreakZone().add(makeForward("Pricey", "Light", 9, 9000));

		mw.autoAbilityTriggers.executeP2AbilityActivation(
				lenna.actionAbilities().get(0), lenna, () -> {}, new ArrayList<>(), new ArrayList<>(), 0);

		assertEquals(3, mw.gameState.peekStack().xValue(),
				"nothing is reachable, so the full range stays open rather than the cost being blocked");
	}

	// =========================================================================================
	// The Scions of the Seventh Dawn PR-150 — "The Scions of the Seventh Dawn cannot be chosen by
	// Summons or abilities."  (Field-ability passive and the choice gate.)
	//
	// The unqualified member of a family of 25 that is otherwise printed "by your OPPONENT'S Summons
	// or abilities". Naming no player, it binds whoever is choosing — its own controller included —
	// so it seeds the symmetric shields rather than the opponent-scoped ones.
	//
	// That is the card, not a technicality. It cannot attack or block and only has to stay on the
	// field until ten Job Scions are out, so a body nobody can point anything at is the whole point;
	// read as the opponent-scoped sentence, its controller would gain the ability to bounce or
	// sacrifice it out of the way.
	//
	// The negative lookahead is what keeps the two apart, and the assertions below check it from
	// both sides: this one has to reach its own controller, and the 25 must not.
	// =========================================================================================

	private static final String SCIONS_PR_150 =
			"The Scions of the Seventh Dawn cannot be chosen by Summons or abilities.";

	@Test
	void theScionsAreShieldedFromEitherPlayer() {
		CardData scions = makeFieldAbilityCard("The Scions of the Seventh Dawn", "Light", "Forward",
				SCIONS_PR_150);
		assertTrue(ActionResolver.hasCannotBeChosenByAnyFieldAbility(scions, true, DMG_GATES_MET),  "by Summons");
		assertTrue(ActionResolver.hasCannotBeChosenByAnyFieldAbility(scions, false, DMG_GATES_MET), "by abilities");

		MainWindow mw = new MainWindow();
		placeP1Forward(mw, scions);
		for (boolean bySummon : new boolean[]{true, false}) {
			assertTrue(mw.isProtectedFromChoice(scions, true, false, bySummon, null),
					"the opponent cannot choose it");
			assertTrue(mw.isProtectedFromChoice(scions, true, true, bySummon, null),
					"and neither can its own controller — no player is named");
		}
	}

	@Test
	void theOpponentScopedPrintingsStillLetTheirControllerChoose() {
		// Terra 1-046H is the printing that omits "your", so she is the one a lookahead written
		// against "your opponent's" alone would have mistaken for the unqualified form.
		CardData terra = makeFieldAbilityCard("Terra", "Ice", "Forward",
				"Terra cannot be chosen by opponent's Summons.");
		assertFalse(ActionResolver.hasCannotBeChosenByAnyFieldAbility(terra, true, DMG_GATES_MET),
				"\"opponent's\" is still a player named, with or without \"your\"");
		assertTrue(ActionResolver.hasCannotBeChosenByOppFieldAbility(terra, true, DMG_GATES_MET));

		MainWindow mw = new MainWindow();
		placeP1Forward(mw, terra);
		assertTrue(mw.isProtectedFromChoice(terra, true, false, true, null));
		assertFalse(mw.isProtectedFromChoice(terra, true, true, true, null),
				"her own controller may still choose her");
	}

	@Test
	void theQualifiedWordingsAreNotClaimedAsUnqualified() {
		// Both continue past the keyword with a qualifier that narrows the immunity. Anchored end to
		// end, neither reaches this reader — Bartz has his own, Jack Garland stays visibly unread.
		CardData bartz = makeFieldAbilityCard("Bartz", "Wind", "Forward",
				"Bartz cannot be chosen by your opponent's Summons or abilities that share its Element.");
		assertFalse(ActionResolver.hasCannotBeChosenByAnyFieldAbility(bartz, true, DMG_GATES_MET));

		CardData garland = makeFieldAbilityCard("Jack Garland", "Dark", "Forward",
				"Jack Garland cannot be chosen by your opponent's abilities of Characters with the named Job.");
		assertFalse(ActionResolver.hasCannotBeChosenByAnyFieldAbility(garland, false, DMG_GATES_MET));
	}

	@Test
	void theShieldHasToNameItsOwnCarrier() {
		CardData impostor = makeFieldAbilityCard("Y'shtola", "Light", "Forward", SCIONS_PR_150);
		assertFalse(ActionResolver.hasCannotBeChosenByAnyFieldAbility(impostor, true, DMG_GATES_MET),
				"a card's own name in its own text means that card");
	}

	// =========================================================================================
	// Flowering Cactoid 28-068R — "《0》: Until the end of the turn, Flowering Cactoid also becomes a
	// Forward with 6000 power and "Flowering Cactoid cannot be chosen by Summons or abilities.""
	//
	// PR-150's sentence again, handed over for a turn instead of printed. The rider was being
	// dropped in silence: BECOME_FORWARD_UNTIL_EOT_PATTERN ends at the power and scans with find(),
	// so everything after it fell off and the card resolved as a bare promotion.
	//
	// That is a weaker card than the printed one rather than a stronger one, which decides what to
	// do about a rider this engine cannot read: the promotion still stands. Losing the body an
	// ability exists to grant costs the player more than losing its rider, and the description says
	// which happened either way.
	//
	// The clause itself is not interpreted at the promotion. It goes to grantedSelfFieldAbilityEffect
	// — the dispatcher the two other until-the-turn-ends self-grants already use — so the vocabulary
	// stays in one place and a wording it learns is read here too.
	// =========================================================================================

	private static final String CACTOID_28_068R =
			"Until the end of the turn, Flowering Cactoid also becomes a Forward with 6000 power "
			+ "and \"Flowering Cactoid cannot be chosen by Summons or abilities.\" "
			+ "You can only use this ability once per turn.";

	@Test
	void cactoidIsAttributedToBothHalvesOfWhatItDoes() {
		CardData cactoid = makeMonsterWithText("Flowering Cactoid", "Earth", CACTOID_28_068R);
		assertEquals("BecomeForwardUntilEot + SelfCannotBeChosenByAnyone",
				ActionResolver.fullDescription(CACTOID_28_068R, cactoid));
	}

	@Test
	void theShieldIsHandedToTheBodyThePromotionJustMade() {
		// Order matters as documented rather than as an accident: the clause is about a Forward that
		// does not exist until the promotion runs.
		CardData cactoid = makeMonsterWithText("Flowering Cactoid", "Earth", CACTOID_28_068R);
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(CACTOID_28_068R, cactoid).accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).makeMonsterTemporaryForward(cactoid, 6000);
		order.verify(ctx).shieldSelfCannotBeChosenByAnySummonOrAbility(cactoid);
	}

	@Test
	void theGrantedShieldBindsEitherPlayerJustAsThePrintedOneDoes() {
		MainWindow mw = new MainWindow();
		CardData cactoid = makeMonsterWithText("Flowering Cactoid", "Earth", CACTOID_28_068R);
		mw.placeCardInMonsterZone(cactoid);
		ActionResolver.parse(CACTOID_28_068R, cactoid).accept(mw.buildGameContext(true));

		for (boolean bySummon : new boolean[]{true, false}) {
			assertTrue(mw.isProtectedFromChoice(cactoid, true, false, bySummon, null),
					"the opponent cannot choose it");
			assertTrue(mw.isProtectedFromChoice(cactoid, true, true, bySummon, null),
					"and neither can its own controller — no player is named");
		}
	}

	@Test
	void aRiderNamingAnotherCardIsNotApplied() {
		CardData cactoid = makeMonsterWithText("Flowering Cactoid", "Earth", CACTOID_28_068R);
		String text = CACTOID_28_068R.replace("\"Flowering Cactoid cannot", "\"Sephiroth cannot");
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(text, cactoid).accept(ctx);

		verify(ctx).makeMonsterTemporaryForward(cactoid, 6000);
		verify(ctx, never()).shieldSelfCannotBeChosenByAnySummonOrAbility(any());
	}

	@Test
	void theOpponentScopedWordingIsNotTakenForTheSymmetricOne() {
		// The granted path has to keep the two scopes apart exactly as the printed one does. Read as
		// the symmetric shield, this would stop its own controller choosing the card as well.
		CardData cactoid = makeMonsterWithText("Flowering Cactoid", "Earth", CACTOID_28_068R);
		String text = CACTOID_28_068R.replace("chosen by Summons",
				"chosen by your opponent's Summons");
		assertNull(ActionResolver.becomeForwardRiderGrant(text, cactoid));
	}

	@Test
	void thePromotionStandsWhenTheRiderCannotBeRead() {
		// Every rider the corpus prints is read now, so the unreadable case is shown with an
		// invented clause — the rule it pins is about shape, not about any one card. The body is
		// the point of the ability and is granted anyway; the description names no rider, which is
		// what would leave a future gap visible instead of silent.
		String text = "Until the end of the turn, Gizamaluke also becomes a Forward with 8000 power "
				+ "and \"Gizamaluke does something no reader covers.\" "
				+ "You can only use this ability once per turn.";
		CardData giza = makeMonsterWithText("Gizamaluke", "Water", text);
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(text, giza).accept(ctx);

		verify(ctx).makeMonsterTemporaryForward(giza, 8000);
		assertNull(ActionResolver.becomeForwardRiderGrant(text, giza));
		assertEquals("BecomeForwardUntilEot", ActionResolver.fullDescription(text, giza));
	}

	@Test
	void aTriggerBearingBranchKeepsItsOwnRider() {
		// The three branches above the fallback read their rider themselves and return there, so the
		// rider path must not claim it a second time. 4-142R Malboro quotes a power sweep inside a
		// block trigger, and naming it here described him as performing the sweep himself.
		String text = "Until the end of the turn, Malboro also becomes a Forward with 6000 power "
				+ "and \"When Malboro blocks or is blocked, all the Forwards opponent controls "
				+ "lose 2000 power until the end of the turn.\" "
				+ "You can only use this ability once per turn.";
		CardData malboro = makeMonsterWithText("Malboro", "Water", text);
		assertNull(ActionResolver.becomeForwardRiderGrant(text, malboro));
		assertEquals("BecomeForwardUntilEot", ActionResolver.fullDescription(text, malboro));
	}

	// -- The rest of the rider family -------------------------------------------------------
	// Everything below shares Flowering Cactoid's plumbing and differs only in the clause. Five
	// printings had a rider dropped in silence; each needed its own reader, and two of those
	// readers already existed for the printed twin of the same sentence.

	@Test
	void koboldroidYinsBlockRestrictionIsGranted() {
		// The reader existed; the granted pattern was written narrower than the printed one it
		// mirrors and missed the plural. "Of cost 3 or more" is the printed default either way.
		String text = "Until the end of the turn, Koboldroid Yin also becomes a Forward with 3000 "
				+ "power and \"Koboldroid Yin cannot be blocked by Forwards of cost 3 or more.\" "
				+ "You can only use this ability once per turn.";
		CardData yin = makeMonsterWithText("Koboldroid Yin", "Wind", text);
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(text, yin).accept(ctx);

		verify(ctx).makeMonsterTemporaryForward(yin, 3000);
		verify(ctx).grantSelfCannotBeBlockedByCost(yin, 3, true);
	}

	@Test
	void anAbsentComparatorStillMeansOrMore() {
		// The comparator became optional to match the printed reader, so the call sites test for
		// "less" rather than for "more" — read the other way a bare threshold inverts the shield.
		int[] parsed = ActionResolver.grantedThisForwardCannotBeBlockedByCost(
				"This Forward cannot be blocked by a Forward of cost 3.");
		assertArrayEquals(new int[]{3, 1}, parsed);
	}

	private static final String DEATHGAZE_5_063H =
			"Until the end of the turn, Deathgaze also becomes a Forward with 7000 power and "
			+ "\"Deathgaze cannot be blocked by a Forward with a power greater than Deathgaze's.\" "
			+ "You can only use this ability once per turn.";

	@Test
	void deathgazesRelativeBlockRestrictionIsGranted() {
		CardData deathgaze = makeMonsterWithText("Deathgaze", "Wind", DEATHGAZE_5_063H);
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(DEATHGAZE_5_063H, deathgaze).accept(ctx);

		verify(ctx).makeMonsterTemporaryForward(deathgaze, 7000);
		verify(ctx).grantSelfCannotBeBlockedByHigherPower(deathgaze);
	}

	@Test
	void theGrantedRestrictionReadsLikeLannsPrintedOne() {
		// Lann 1-027H prints the same sentence and it is read straight off the record, so the block
		// rule now asks both stores. A granted copy has to bite exactly as a printed one does.
		MainWindow mw = new MainWindow();
		CardData deathgaze = makeMonsterWithText("Deathgaze", "Wind", DEATHGAZE_5_063H);
		placeP2Forward(mw, deathgaze);
		assertFalse(mw.carriesHigherPowerBlockShield(deathgaze, false), "nothing granted yet");

		mw.buildGameContext(false).grantSelfCannotBeBlockedByHigherPower(deathgaze);
		assertTrue(mw.carriesHigherPowerBlockShield(deathgaze, false));
	}

	@Test
	void theGrantedRestrictionIsScopedToItsOwnSideAndTurn() {
		MainWindow mw = new MainWindow();
		CardData deathgaze = makeMonsterWithText("Deathgaze", "Wind", DEATHGAZE_5_063H);
		placeP2Forward(mw, deathgaze);
		mw.buildGameContext(false).grantSelfCannotBeBlockedByHigherPower(deathgaze);

		assertFalse(mw.carriesHigherPowerBlockShield(deathgaze, true),
				"the grant was made on P2's side, and the sets are per side");

		mw.p2CannotBeBlockedByHigherPower.clear();   // the turn boundary does this
		assertFalse(mw.carriesHigherPowerBlockShield(deathgaze, false), "and it is a turn effect");
	}

	@Test
	void theGrantedRestrictionDiesWithTheCard() {
		MainWindow mw = new MainWindow();
		CardData deathgaze = makeMonsterWithText("Deathgaze", "Wind", DEATHGAZE_5_063H);
		placeP2Forward(mw, deathgaze);
		mw.buildGameContext(false).grantSelfCannotBeBlockedByHigherPower(deathgaze);

		mw.clearCombatRestrictionsFor(deathgaze);
		assertFalse(mw.carriesHigherPowerBlockShield(deathgaze, false),
				"cleared on departure with the rest of the combat restrictions");
	}

	private static final String TONBERRY_19_097C =
			"Until the end of the turn, Tonberry also becomes a Forward with 2000 power and "
			+ "\"When Tonberry deals damage to a Forward, break it.\" "
			+ "You can only use this ability once per turn.";

	@Test
	void tonberrysTriggerIsGrantedForTheTurn() {
		CardData tonberry = makeMonsterWithText("Tonberry", "Water", TONBERRY_19_097C);
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(TONBERRY_19_097C, tonberry).accept(ctx);

		verify(ctx).makeMonsterTemporaryForward(tonberry, 2000);
		verify(ctx).grantSelfAutoAbilityUntilEndOfTurn(tonberry,
				"When Tonberry deals damage to a Forward, break it.");
	}

	@Test
	void theGrantedBreaktouchStaysOnTheDamagePath() {
		// "break it." deliberately does not parse: "it" is the card the damage event just hit, which
		// only that event knows, and DamageResolver keys its Breaktouch path off exactly that. The
		// clause is handed over whole and resolves there, so the grant needs no reader of its own —
		// teaching parse() to read the sentence would divert Breaktouch instead of helping it.
		CardData tonberry = makeMonsterWithText("Tonberry", "Water", TONBERRY_19_097C);
		assertNull(ActionResolver.parse("break it.", tonberry),
				"the bare pronoun form stays out — see TRIGGERED_TARGET_ACTION_BARE");
		assertFalse(ActionResolver.isTriggeredTargetAction("break it."));

		// Which is why the description names it rather than reporting the "?" parse() honestly
		// returns: the card is not missing a reader, it is on a different path.
		assertEquals("BecomeForwardUntilEot + SelfAutoAbility(Breaktouch)",
				ActionResolver.fullDescription(TONBERRY_19_097C, tonberry));
	}

	@Test
	void aGrantedBreaktouchActuallyBreaks() {
		// The last link, and the one that made the grant worth anything: the Breaktouch walk read
		// the printed abilities alone, so a Tonberry that had just handed itself the trigger dealt
		// its damage and broke nothing.
		MainWindow mw = new MainWindow();
		CardData tonberry = makeMonsterWithText("Tonberry", "Water", TONBERRY_19_097C);
		placeP1Forward(mw, tonberry);
		CardData victim = makeForward("Victim", "Fire", 2, 5000);
		placeP2Forward(mw, victim);

		assertFalse(mw.damageResolver.fireBreaktouchForDamage(tonberry, true, false, 0, 2000),
				"nothing granted yet, and Tonberry prints no Breaktouch of its own");

		mw.buildGameContext(true).grantSelfAutoAbilityUntilEndOfTurn(tonberry,
				"When Tonberry deals damage to a Forward, break it.");
		assertTrue(mw.damageResolver.fireBreaktouchForDamage(tonberry, true, false, 0, 2000),
				"the granted trigger is read off the effective list, like the attack and block walks");
	}

	@Test
	void theGrantedTriggerIsWithdrawnAtEndOfTurn() {
		MainWindow mw = new MainWindow();
		CardData tonberry = makeMonsterWithText("Tonberry", "Water", TONBERRY_19_097C);
		placeP1Forward(mw, tonberry);
		mw.buildGameContext(true).grantSelfAutoAbilityUntilEndOfTurn(tonberry,
				"When Tonberry deals damage to a Forward, break it.");
		assertEquals(1, mw.effectiveAutoAbilities(tonberry).size());

		mw.fireEndOfTurnEffects(true);
		assertTrue(mw.effectiveAutoAbilities(tonberry).isEmpty(),
				"granted until the end of the turn, and withdrawn by it");
	}

	private static final String MANDRAGORAS_25_048R =
			"Until the end of the turn, The Mandragoras also becomes a Forward with 5000 power, "
			+ "\"When The Mandragoras deals damage to a Forward, break it.\" and \"When The "
			+ "Mandragoras is put from the field into the Break Zone, choose 1 Forward opponent "
			+ "controls. Break it.\" You can only use this ability once per turn.";

	@Test
	void bothOfTheMandragorasClausesAreGranted() {
		CardData mandragoras = makeMonsterWithText("The Mandragoras", "Wind", MANDRAGORAS_25_048R);
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(MANDRAGORAS_25_048R, mandragoras).accept(ctx);

		verify(ctx).makeMonsterTemporaryForward(mandragoras, 5000);
		verify(ctx).grantSelfAutoAbilityUntilEndOfTurn(mandragoras,
				"When The Mandragoras deals damage to a Forward, break it.");
		verify(ctx).grantSelfAutoAbilityUntilEndOfTurn(mandragoras,
				"When The Mandragoras is put from the field into the Break Zone, choose 1 Forward "
				+ "opponent controls. Break it.");
	}

	@Test
	void theClauseRunIsCapturedWholeRatherThanByItsLastRound() {
		// A named group written around the repetition, not as the repetition — the other way it
		// keeps only its final round, and the pair silently became whichever clause came second.
		assertEquals(2, ActionResolver.becomeForwardRiderClauses(MANDRAGORAS_25_048R).size());
	}

	@Test
	void neitherClauseIsAppliedIfEitherIsUnreadable() {
		// All or nothing: a printing that hands over two clauses means both, and applying the half
		// this engine happens to read is a card it never printed.
		String text = MANDRAGORAS_25_048R.replace(
				"When The Mandragoras deals damage to a Forward, break it.",
				"The Mandragoras does something no reader covers.");
		CardData mandragoras = makeMonsterWithText("The Mandragoras", "Wind", text);
		assertNull(ActionResolver.becomeForwardRiderGrant(text, mandragoras));
	}

	@Test
	void melusinesCancelTriggerIsGranted() {
		String text = "Until the end of the turn, Melusine also becomes a Forward with 7000 power "
				+ "and \"When Melusine is chosen by your opponent's Summons or abilities, if your "
				+ "opponent doesn't discard 1 card, cancel its effect.\" "
				+ "You can only use this ability once per turn.";
		CardData melusine = makeMonsterWithText("Melusine", "Lightning", text);
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(text, melusine).accept(ctx);

		verify(ctx).makeMonsterTemporaryForward(melusine, 7000);
		verify(ctx).grantSelfAutoAbilityUntilEndOfTurn(eq(melusine), contains("cancel its effect"));
	}

	@Test
	void yktSixtyThreeNoLongerBreaksRegardlessOfTheHand() {
		// Not one of the riders, but the same find() hazard one row over, and the rider work made
		// it visible: the break arm scanned, took "break it" out of the middle of the condition and
		// applied it whatever the opponent held — strictly stronger than the printed card.
		CardData ykt = makeMonsterWithText("YKT-63", "Ice",
				"When YKT-63 enters the field, choose 1 Forward. Dull it and Freeze it. "
				+ "If your opponent has 1 card or less in their hand, break it instead.");
		String effect = "choose 1 Forward. Dull it and Freeze it. If your opponent has 1 card or "
				+ "less in their hand, break it instead.";
		ForwardTarget chosen = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);

		GameContext full = mock(GameContext.class);
		when(full.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(full.lastChosenTargets()).thenReturn(List.of(chosen));
		when(full.opponentHandSize()).thenReturn(5);
		ActionResolver.parse(effect, ykt).accept(full);
		verify(full, never()).breakTarget(any());

		GameContext empty = mock(GameContext.class);
		when(empty.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(empty.lastChosenTargets()).thenReturn(List.of(chosen));
		when(empty.opponentHandSize()).thenReturn(1);
		ActionResolver.parse(effect, ykt).accept(empty);
		verify(empty).breakTarget(chosen);
	}

	@Test
	void aPromotionWithNoRiderIsUnchanged() {
		// The overwhelming majority of the family. The rider lookup has to be a no-op for them.
		String text = "Until the end of the turn, Hell House also becomes a Forward with 7000 power. "
				+ "You can only use this ability once per turn.";
		CardData hellHouse = makeMonsterWithText("Hell House", "Earth", text);
		assertNull(ActionResolver.becomeForwardRiderGrant(text, hellHouse));
		assertEquals("BecomeForwardUntilEot", ActionResolver.fullDescription(text, hellHouse));
	}

	// -- Calbrena 5-079H: "return Calbrena to the field dull." -------------------------------
	// The machinery was there for Vanille 1-093H's "return Vanille ONTO the field dull", and the
	// pattern was written for that one word. Two other printings say "to": Calbrena, and Cloud
	// 8-006L, whose "If you do so, return Cloud to the field dull" was being dropped off the end of
	// a removal that reported as fully read.
	//
	// The return is by identity now rather than by name. The by-name sweep it used to share with
	// Vanille returns every copy in the Break Zone, and all three sentences are leaves-field
	// triggers that mean the one card that just died.

	private static final String CALBRENA_5_079H =
			"Until the end of the turn, Calbrena also becomes a Forward with 7000 power and "
			+ "\"When Calbrena is put from the field into the Break Zone, return Calbrena to the "
			+ "field dull.\" You can only use this ability once per turn.";

	@Test
	void calbrenaIsAttributedToBothHalves() {
		CardData calbrena = makeMonsterWithText("Calbrena", "Earth", CALBRENA_5_079H);
		assertEquals("BecomeForwardUntilEot + SelfAutoAbility(ReturnSourceOntoField)",
				ActionResolver.fullDescription(CALBRENA_5_079H, calbrena));
	}

	@Test
	void theReturnClauseReadsOnItsOwn() {
		// It arrives as a whole effect text, with no search in front of it — which is why it needed
		// a top-level entry rather than staying a private payoff of the search parser.
		CardData calbrena = makeMonsterWithText("Calbrena", "Earth", CALBRENA_5_079H);
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("return Calbrena to the field dull.", calbrena).accept(ctx);

		verify(ctx).returnSourceFromBreakZoneToField(calbrena, true);
	}

	@Test
	void bothPrepositionsReachTheSameReading() {
		CardData vanille = makeForwardWithText("Vanille", "Earth", 4, 7000, "");
		assertNotNull(ActionResolverSearch.tryParseReturnSourceOntoField(
				"return Vanille onto the field dull.", vanille));
		assertNotNull(ActionResolverSearch.tryParseReturnSourceOntoField(
				"return Vanille to the field dull.", vanille));
	}

	@Test
	void theReturnHasToNameItsOwnCarrier() {
		CardData calbrena = makeMonsterWithText("Calbrena", "Earth", CALBRENA_5_079H);
		assertNull(ActionResolverSearch.tryParseReturnSourceOntoField(
				"return Sephiroth to the field dull.", calbrena));
	}

	@Test
	void calbrenaComesBackDullOnTheRowSheBelongsTo() {
		MainWindow mw = new MainWindow();
		CardData calbrena = makeMonsterWithText("Calbrena", "Earth", CALBRENA_5_079H);
		mw.gameState.getP1BreakZone().add(calbrena);

		mw.buildGameContext(true).returnSourceFromBreakZoneToField(calbrena, true);

		assertFalse(mw.gameState.getP1BreakZone().contains(calbrena), "she left the Break Zone");
		assertEquals(1, mw.p1MonsterCards.size(), "and came back the Monster she is");
		assertSame(calbrena, mw.p1MonsterCards.get(0));
		assertEquals(CardState.DULL, mw.p1MonsterStates.get(0), "dull, as the sentence says");
	}

	@Test
	void aTwinInTheBreakZoneStaysThere() {
		// By identity. The by-name sweep this replaced would have returned both.
		MainWindow mw = new MainWindow();
		CardData died = makeMonsterWithText("Calbrena", "Earth", CALBRENA_5_079H);
		CardData twin = makeMonsterWithText("Calbrena", "Earth", CALBRENA_5_079H);
		mw.gameState.getP1BreakZone().add(twin);
		mw.gameState.getP1BreakZone().add(died);

		mw.buildGameContext(true).returnSourceFromBreakZoneToField(died, true);

		assertEquals(1, mw.p1MonsterCards.size());
		assertSame(died, mw.p1MonsterCards.get(0));
		assertTrue(mw.gameState.getP1BreakZone().contains(twin), "the twin is a different card");
	}

	@Test
	void aCardNoLongerInTheBreakZoneIsANoOp() {
		MainWindow mw = new MainWindow();
		CardData calbrena = makeMonsterWithText("Calbrena", "Earth", CALBRENA_5_079H);

		mw.buildGameContext(true).returnSourceFromBreakZoneToField(calbrena, true);
		assertTrue(mw.p1MonsterCards.isEmpty(), "something else had already moved her on");
	}

	// =========================================================================================
	// Kain 13-073H: "Haste[[br]] When Kain enters the field from your hand, place 1 Brainwashing
	// Counter on Kain.[[br]] When Kain is put from the field into the Break Zone, if a Brainwashing
	// Counter is placed on Kain, play Kain from your Break Zone onto your opponent's field."
	//
	// Trigger reading + effect wiring. Neither half worked, and the first is why: "enters the field
	// from your hand" was not a trigger the auto-ability pattern knew. It matched the head of the
	// phrase as plain "enters the field", then failed on the comma it expects next, so the whole
	// sentence was dropped — Kain had one auto-ability instead of two, and no Brainwashing Counter
	// was ever placed for the second to ask about.
	//
	// The second half then needed three things. The gate is the article form of the counted counter
	// gate ("if a X Counter", not "if N or more"). The payoff is the far-side twin of Calbrena's
	// return above — the same by-identity move out of the Break Zone, onto the other player's field.
	// And the counter it asks about is gone by the time it resolves: counters are swept when a card
	// leaves the field, which happens before any put-into-the-Break-Zone trigger resolves, so the
	// gate has to read the card as it left. That is the rules' last known information, and Kain is
	// the corpus's only printing that needs it.
	// =========================================================================================


	/** His Break Zone trigger's effect text — the gate and its payoff. */
	private static String kainBzEffect() {
		return kain().autoAbilities().get(1).effectText();
	}

	@Test
	void kainReadsBothOfHisAutoAbilitiesNowThatTheTriggerIsKnown() {
		List<AutoAbility> autos = kain().autoAbilities();
		assertEquals(2, autos.size(), "the from-hand sentence used to be dropped whole");
		assertEquals("enters the field from hand", autos.get(0).trigger());
		assertEquals("put into break zone",        autos.get(1).trigger());
	}

	@Test
	void theFromHandTriggerIsNotConfusedWithItsOwnExclusion() {
		// "other than from your hand" contains "from your hand", so the two readings compete and
		// the wrong winner would fire on exactly the entries the card excludes.
		CardData other = makeForwardWithText("Sice", "Dark", 3, 7000,
				"When Sice enters your field other than from your hand, draw 1 card.");
		assertEquals("enters your field not from hand", other.autoAbilities().get(0).trigger());
	}

	@Test
	void kainsBreakZoneTriggerIsAttributedToBothHalves() {
		assertEquals("IfSelfCounters(1+ Brainwashing: PlaySourceFromBzOntoOppField)",
				ActionResolver.fullDescription(kainBzEffect(), kain()));
	}

	@Test
	void theGateRunsItsPayoffOnlyWhileTheCounterIsThere() {
		for (int held : new int[] { 0, 1 }) {
			CardData kain = kain();
			GameContext ctx = mock(GameContext.class);
			when(ctx.lastKnownCounters(kain, "Brainwashing")).thenReturn(held);

			ActionResolver.parse(kainBzEffect(), kain).accept(ctx);

			if (held > 0) verify(ctx).playSourceFromBreakZoneOntoOpponentField(kain);
			else          verify(ctx, never()).playSourceFromBreakZoneOntoOpponentField(any());
		}
	}

	@Test
	void theGateAsksForTheCounterAsItLeftTheFieldNotAsItIsNow() {
		// The distinction the whole card turns on: getCounters is truthfully 0 by the time this
		// resolves, because leaving the field swept the pile.
		CardData kain = kain();
		GameContext ctx = mock(GameContext.class);
		when(ctx.getCounters(any(), any())).thenReturn(5);
		when(ctx.lastKnownCounters(kain, "Brainwashing")).thenReturn(0);

		ActionResolver.parse(kainBzEffect(), kain).accept(ctx);

		verify(ctx, never()).playSourceFromBreakZoneOntoOpponentField(any());
	}

	@Test
	void theGateHasToNameItsOwnCarrier() {
		assertNull(ActionResolverState.tryParseCounterPresentOnSelfGate(
				"if a Brainwashing Counter is placed on Cecil, play Kain from your Break Zone "
				+ "onto your opponent's field.", kain(), 0));
	}

	@Test
	void theGateIsNotClaimedWhenItsInnerClauseIsUnread() {
		// What keeps it off the four cards that print the same sentence as a standing field
		// ability. Llednar 13-108L is one: "cannot be broken" is not something the chain reads,
		// and claiming the gate around it would turn a continuous condition into a one-shot.
		CardData llednar = makeForwardWithText("Llednar", "Fire", 3, 7000, "");
		assertNull(ActionResolverState.tryParseCounterPresentOnSelfGate(
				"If a Fortune Counter is placed on Llednar, Llednar cannot be broken.", llednar, 0));
	}

	@Test
	void theCountedAndTheArticleGateDoNotOverlap() {
		CardData kain = kain();
		assertNull(ActionResolverState.tryParseCountersOnSelfGate(
				"if a Brainwashing Counter is placed on Kain, place 1 Brainwashing Counter on Kain.",
				kain, 0), "\"a\" is not a count this one reads");
		assertNull(ActionResolverState.tryParseCounterPresentOnSelfGate(
				"if 3 or more Brainwashing Counters are placed on Kain, place 1 Brainwashing "
				+ "Counter on Kain.", kain, 0), "and \"N or more\" is not an article");
	}

	@Test
	void breakingHimWithTheCounterHandsHimToTheOpponent() {
		// The whole card, end to end: he enters, carries a Brainwashing Counter, dies, and the
		// trigger reads the counter he left with to put him on the other side of the table.
		MainWindow mw = new MainWindow();
		CardData kain = kain();
		placeP1Forward(mw, kain);
		mw.gameState.placeCounters(kain, "Brainwashing", 1);

		mw.putP1ForwardIntoBreakZone(0);

		assertTrue(mw.p1ForwardCards.isEmpty());
		assertFalse(mw.gameState.getP1BreakZone().contains(kain), "he did not stay in the Break Zone");
		assertEquals(1, mw.p2ForwardCards.size(), "he is the opponent's problem now");
		assertSame(kain, mw.p2ForwardCards.get(0));
	}

	@Test
	void withoutTheCounterHeJustDies() {
		MainWindow mw = new MainWindow();
		CardData kain = kain();
		placeP1Forward(mw, kain);

		mw.putP1ForwardIntoBreakZone(0);

		assertTrue(mw.p2ForwardCards.isEmpty(), "no counter, no handover");
		assertTrue(mw.gameState.getP1BreakZone().contains(kain));
	}

	@Test
	void theCounterSurvivesADepartureAsLastKnownInformation() {
		// The mechanism the gate rests on, on a card with no abilities of its own so that nothing
		// moves it on before the state can be read.
		MainWindow mw = new MainWindow();
		CardData golem = makeForward("Golem", "Earth", 3, 7000);
		placeP1Forward(mw, golem);
		mw.gameState.placeCounters(golem, "Brainwashing", 1);

		mw.putP1ForwardIntoBreakZone(0);

		assertEquals(0, mw.gameState.getCounters(golem, "Brainwashing"),
				"leaving the field sweeps the pile, which is why the gate cannot read it");
		assertEquals(1, mw.buildGameContext(true).lastKnownCounters(golem, "Brainwashing"),
				"but what he left with is still answerable");
	}

	@Test
	void aLaterStayWithoutTheCounterAnswersForItself() {
		// The snapshot is written on every departure, empty pile included. Left only on the
		// departures that had counters, a card replayed clean and broken again would still be
		// answering for the counter it carried two stays ago — which for Kain is a handover that
		// bounces him back and forth forever.
		MainWindow mw = new MainWindow();
		CardData golem = makeForward("Golem", "Earth", 3, 7000);
		placeP1Forward(mw, golem);
		mw.gameState.placeCounters(golem, "Brainwashing", 1);
		mw.putP1ForwardIntoBreakZone(0);

		placeP1Forward(mw, golem);
		mw.putP1ForwardIntoBreakZone(0);

		assertEquals(0, mw.buildGameContext(true).lastKnownCounters(golem, "Brainwashing"));
	}

	@Test
	void aCardOnTheFieldIsReadLiveRatherThanFromTheSnapshot() {
		MainWindow mw = new MainWindow();
		CardData golem = makeForward("Golem", "Earth", 3, 7000);
		placeP1Forward(mw, golem);
		mw.gameState.placeCounters(golem, "Brainwashing", 1);
		mw.putP1ForwardIntoBreakZone(0);
		placeP1Forward(mw, golem);

		assertEquals(0, mw.buildGameContext(true).lastKnownCounters(golem, "Brainwashing"),
				"it is standing on the field with no counter; the old stay must not answer for it");
	}

	@Test
	void theBrainwashedKainLandsOnTheOtherPlayersField() {
		MainWindow mw = new MainWindow();
		CardData kain = kain();
		mw.gameState.getIdentity().put(kain, true);
		mw.gameState.getP1BreakZone().add(kain);

		mw.buildGameContext(true).playSourceFromBreakZoneOntoOpponentField(kain);

		assertFalse(mw.gameState.getP1BreakZone().contains(kain), "he left his owner's Break Zone");
		assertTrue(mw.p1ForwardCards.isEmpty(), "and not back onto the field he came from");
		assertEquals(1, mw.p2ForwardCards.size());
		assertSame(kain, mw.p2ForwardCards.get(0));
	}

	@Test
	void heIsMovedByIdentitySoATwinStaysPut() {
		MainWindow mw = new MainWindow();
		CardData died = kain();
		CardData twin = kain();
		mw.gameState.getP1BreakZone().add(twin);
		mw.gameState.getP1BreakZone().add(died);

		mw.buildGameContext(true).playSourceFromBreakZoneOntoOpponentField(died);

		assertEquals(1, mw.p2ForwardCards.size());
		assertSame(died, mw.p2ForwardCards.get(0));
		assertTrue(mw.gameState.getP1BreakZone().contains(twin), "the twin is a different card");
	}

	@Test
	void aKainAlreadyMovedOnIsANoOp() {
		MainWindow mw = new MainWindow();
		mw.buildGameContext(true).playSourceFromBreakZoneOntoOpponentField(kain());
		assertTrue(mw.p2ForwardCards.isEmpty(), "something else had already moved him");
	}

	@Test
	void theOtherPrintingOfThisTriggerIsReadToo() {
		// G'raha Tia 27-044L shares the trigger. For one session he was deliberately held unread,
		// because the chain claimed a tier out of the middle of his effect and ran it ungated; he
		// has his own section further down now. This is the trigger half of him, which is Kain's.
		CardData graha = makeForwardWithText("G'raha Tia", "Wind", 5, 9000,
				"When G'raha Tia enters the field from your hand, reveal the top 5 cards of your "
				+ "deck. Return them to the bottom of your deck in any order. If there were 3 or "
				+ "more different Elements among the revealed cards, draw 2 cards.");
		assertEquals(1, graha.autoAbilities().size());
		assertEquals("enters the field from hand", graha.autoAbilities().get(0).trigger());
	}

	// =========================================================================================
	// The "Remove all … from the game" sweeps: Shantotto 1-107L and 22-118H, Exdeath 3-100L's
	// Grand Cross, Baron Guardsman 17-072H.
	//
	// All four reported as parsed and did nothing. REMOVE_NAMED_FROM_GAME matches with find() and
	// has a lazy name group, so "remove all the Forwards from the game" was read as a removal of a
	// card *named* "all the Forwards" — searched for on the field, not found, and logged as
	// [Warning] … not found on field. The quiet kind of wrong: nothing reported it as a gap, so
	// nothing was looking for it.
	//
	// They have an anchored reader now, placed ahead of that one, and the pattern carries the
	// third guard of the kind it already had for "it/them" and "the top" so it cannot take the
	// shape back. The field halves go through the same applyMassFieldEffect as the Break and Dull
	// sweeps, which is what gives them the leave-the-field shields a card-name removal never had.
	// =========================================================================================

	private static final String SHANTOTTO_1_107L_SWEEP = "remove all the Forwards from the game.";
	private static final String SHANTOTTO_22_118H_SWEEP =
			"remove all the Forwards and Monsters other than Shantotto from the game.";
	private static final String GRAND_CROSS_3_100L =
			"Remove all Characters on the field other than Exdeath and all cards in the Break Zone "
			+ "from the game.";
	private static final String BARON_GUARDSMAN_17_072H_SWEEP =
			"name 1 card type. Remove all the cards of named card type in your opponent's Break "
			+ "Zone from the game.";

	@Test
	void theSweepsNoLongerReadAsACardNameRemoval() {
		for (String text : List.of(SHANTOTTO_1_107L_SWEEP, SHANTOTTO_22_118H_SWEEP, GRAND_CROSS_3_100L)) {
			assertEquals("RemoveAllFieldFromGame", ActionResolver.matchedPatternName(text, null), text);
		}
		assertEquals("NameCardTypeRemoveOppBzFromGame",
				ActionResolver.matchedPatternName(BARON_GUARDSMAN_17_072H_SWEEP, null));
	}

	@Test
	void aSweepIsNotClaimedOutOfTheMiddleOfALongerSentence() {
		// The anchoring, which is what separates the new reader from the one it took these off.
		assertNull(ActionResolverFieldAbility.tryParseRemoveAllFieldFromGame(
				"Draw 1 card. Then, remove all the Forwards from the game. Then, draw 1 card."));
	}

	@Test
	void shantottoTakesEveryForwardOnTheTable() {
		MainWindow mw = new MainWindow();
		CardData mine  = makeForward("Vaan",  "Wind",  3, 7000);
		CardData yours = makeForward("Vayne", "Wind",  4, 8000);
		CardData backup = makeForward("Scholar", "Wind", 2, 0);
		placeP1Forward(mw, mine);
		placeP2Forward(mw, yours);
		mw.placeCardInFirstBackupSlot(backup);

		ActionResolver.parse(SHANTOTTO_1_107L_SWEEP, null).accept(mw.buildGameContext(true));

		assertTrue(mw.p1ForwardCards.isEmpty());
		assertTrue(mw.p2ForwardCards.isEmpty());
		assertSame(backup, mw.p1BackupCards[0], "the sentence says Forwards, and a Backup is not one");
	}

	@Test
	void theSweepSparesTheCardItNames() {
		MainWindow mw = new MainWindow();
		CardData shantotto = makeForward("Shantotto", "Earth", 4, 9000);
		CardData other     = makeForward("Vaan",      "Wind",  3, 7000);
		placeP1Forward(mw, shantotto);
		placeP1Forward(mw, other);

		ActionResolver.parse(SHANTOTTO_22_118H_SWEEP, null).accept(mw.buildGameContext(true));

		assertEquals(1, mw.p1ForwardCards.size(), "\"other than Shantotto\" is the whole point");
		assertSame(shantotto, mw.p1ForwardCards.get(0));
	}

	@Test
	void grandCrossTakesTheFieldAndBothBreakZones() {
		MainWindow mw = new MainWindow();
		CardData exdeath = makeForward("Exdeath", "Lightning", 5, 9000);
		CardData theirs  = makeForward("Vayne",   "Wind",      4, 8000);
		CardData myBkp   = makeForward("Scholar", "Wind",      2, 0);
		placeP1Forward(mw, exdeath);
		placeP2Forward(mw, theirs);
		mw.placeCardInFirstBackupSlot(myBkp);
		mw.gameState.getP1BreakZone().add(makeForward("Dead1", "Fire", 1, 1000));
		mw.gameState.getP2BreakZone().add(makeForward("Dead2", "Fire", 1, 1000));

		ActionResolver.parse(GRAND_CROSS_3_100L, null).accept(mw.buildGameContext(true));

		assertEquals(1, mw.p1ForwardCards.size(), "only Exdeath is left standing");
		assertSame(exdeath, mw.p1ForwardCards.get(0));
		assertTrue(mw.p2ForwardCards.isEmpty());
		assertNull(mw.p1BackupCards[0], "\"Characters\" is Forwards, Backups and Monsters alike");
		assertTrue(mw.gameState.getP1BreakZone().isEmpty(), "\"the Break Zone\" names no owner");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

	@Test
	void baronGuardsmanEmptiesOneCardTypeOutOfTheOpponentsBreakZone() {
		// Resolved for P2 so the naming takes the AI's branch and no dialog opens. It names the
		// type that takes the most out of the zone it is aimed at, which here is Forward.
		MainWindow mw = new MainWindow();
		CardData fwd1   = makeForward("Dead1", "Fire", 1, 1000);
		CardData fwd2   = makeForward("Dead2", "Fire", 1, 1000);
		CardData summon = makeSummon("Ifrit", "Fire", 2, "Choose 1 Forward. Deal it 7000 damage.");
		mw.gameState.getP1BreakZone().add(fwd1);
		mw.gameState.getP1BreakZone().add(fwd2);
		mw.gameState.getP1BreakZone().add(summon);

		ActionResolver.parse(BARON_GUARDSMAN_17_072H_SWEEP, null).accept(mw.buildGameContext(false));

		assertEquals(List.of(summon), mw.gameState.getP1BreakZone(),
				"the two Forwards went; the Summon is not the named type");
	}

	@Test
	void anEmptyBoardIsASweepThatDoesNothingRatherThanAFailure() {
		MainWindow mw = new MainWindow();
		ActionResolver.parse(GRAND_CROSS_3_100L, null).accept(mw.buildGameContext(true));
		assertTrue(mw.p1ForwardCards.isEmpty());
	}

	// =========================================================================================
	// G'raha Tia 27-044L: "When G'raha Tia enters the field from your hand, reveal the top 5 cards
	// of your deck. Return them to the bottom of your deck in any order. If there were 3 or more
	// different Elements among the revealed cards, draw 2 cards. If there were 5 or more, also
	// during this turn, the cost required to cast your next card is reduced by 4. If there were 8
	// or more, also remove all the Characters opponent controls and all cards in your opponent's
	// Break Zone from the game."
	//
	// Five sentences that are one effect: the reveal produces a number and everything after it is a
	// threshold on that number. With no reader for the whole, parse() did not decline it — the
	// parsers below match with find(), so one claimed a tier out of the middle and ran it with no
	// threshold in front of it. He handed out a flat 4 CP discount on any reveal at all.
	//
	// Each tier still goes back through parse(), so this adds no understanding of what they do; it
	// adds the number they are thresholds on, which only the reveal knows. Every stated tier has to
	// parse or none of it is claimed — a tier nobody reads is one that would be silently skipped or
	// silently always run, and leaving the ability honestly unread beats both.
	// =========================================================================================

	private static final String GRAHA_TIA_27_044L_EFFECT =
			"reveal the top 5 cards of your deck. Return them to the bottom of your deck in any "
			+ "order. If there were 3 or more different Elements among the revealed cards, draw 2 "
			+ "cards. If there were 5 or more, also during this turn, the cost required to cast "
			+ "your next card is reduced by 4. If there were 8 or more, also remove all the "
			+ "Characters opponent controls and all cards in your opponent's Break Zone from the "
			+ "game.";

	@Test
	void grahaTiaIsReadAsOneEffectWithThreeTiers() {
		assertEquals("RevealTopNTieredByDistinctElements",
				ActionResolver.matchedPatternName(GRAHA_TIA_27_044L_EFFECT, null));
		assertEquals("RevealTop5Elements(3+: DrawCards | 5+: CostReductionThisTurn "
				+ "| 8+: RemoveAllFieldFromGame)",
				ActionResolver.fullDescription(GRAHA_TIA_27_044L_EFFECT, null));
	}

	@Test
	void eachTierFiresOnlyOnceItsThresholdIsMet() {
		for (int seen : new int[] { 2, 3, 5, 8 }) {
			GameContext ctx = mock(GameContext.class);
			when(ctx.revealTopNCountDistinctElementsPlaceAllAtBottom(5)).thenReturn(seen);

			ActionResolver.parse(GRAHA_TIA_27_044L_EFFECT, null).accept(ctx);

			verify(ctx, times(seen >= 3 ? 1 : 0)).drawCards(2);
			verify(ctx, times(seen >= 5 ? 1 : 0)).applyNextCastCostReduction(any());
			verify(ctx, times(seen >= 8 ? 1 : 0)).removeAllOpponentBzFromGame();
		}
	}

	@Test
	void theTiersAreCumulativeSoTheTopOnePaysOutAllThree() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.revealTopNCountDistinctElementsPlaceAllAtBottom(5)).thenReturn(8);

		ActionResolver.parse(GRAHA_TIA_27_044L_EFFECT, null).accept(ctx);

		// "also" — not "instead". Meeting 8 means meeting 3 and 5 as well.
		verify(ctx).drawCards(2);
		verify(ctx).applyNextCastCostReduction(any());
		verify(ctx).removeAllOpponentBzFromGame();
	}

	@Test
	void aTierTheChainCannotReadCostsTheWholeAbilityItsClaim() {
		// Fail closed, and the reason the parser exists: claiming a compound whose tiers are only
		// partly understood is how a payoff ends up running with no threshold in front of it.
		assertNull(ActionResolverSearch.tryParseRevealTopNTieredByDistinctElements(
				"reveal the top 5 cards of your deck. Return them to the bottom of your deck in any "
				+ "order. If there were 3 or more different Elements among the revealed cards, "
				+ "do something no parser in this engine has ever heard of.", null, 0));
	}

	@Test
	void hisAbilityFiresFromHandAndNotFromTheBreakZone() {
		CardData graha = makeForwardWithText("G'raha Tia", "Wind", 5, 9000,
				"When G'raha Tia enters the field from your hand, " + GRAHA_TIA_27_044L_EFFECT);
		assertEquals(1, graha.autoAbilities().size());
		assertEquals("enters the field from hand", graha.autoAbilities().get(0).trigger());
	}

	@Test
	void theRevealCountsEachElementOfAMulticardOnce() {
		MainWindow mw = new MainWindow();
		// Two cards, three Elements between them: the count is of Elements, not of cards, and a
		// second Fire card must not raise it.
		mw.gameState.getP1MainDeck().addFirst(makeForward("Wind One",  "Wind",  2, 5000));
		mw.gameState.getP1MainDeck().addFirst(makeForward("Fire Two",  "Fire",  2, 5000));
		mw.gameState.getP1MainDeck().addFirst(makeForward("Fire One",  "Fire",  2, 5000));

		assertEquals(2, mw.buildGameContext(true).revealTopNCountDistinctElementsPlaceAllAtBottom(3));
	}

	@Test
	void theRevealedCardsGoUnderTheDeckRatherThanAway() {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 4; i++)
			mw.gameState.getP1MainDeck().addLast(makeForward("Card" + i, "Fire", 2, 5000));
		int before = mw.gameState.getP1MainDeck().size();

		mw.buildGameContext(true).revealTopNCountDistinctElementsPlaceAllAtBottom(3);

		assertEquals(before, mw.gameState.getP1MainDeck().size(), "nothing is lost by looking");
	}

	@Test
	void anEmptyDeckRevealsNothingAndMeetsNoThreshold() {
		MainWindow mw = new MainWindow();
		assertEquals(0, mw.buildGameContext(true).revealTopNCountDistinctElementsPlaceAllAtBottom(5));
	}

	// =========================================================================================
	// Ingrid 18-088R: "When Ingrid is put from the field into the Break Zone, remove all the
	// Characters in your opponent's Break Zone from the game. If 5 or more cards are removed from
	// the game by this effect, draw 1 card."
	//
	// The removal parser already keeps the count its primitive returns — it was built that way for
	// Kefka 20-008H's "place 1 Magic Counter for each card you removed" — but it knew only that one
	// trailing payoff, and declined anything else. So Ingrid fell past it to parse()'s
	// compound-sentence fallback, which ran the removal and dropped the condition and the draw
	// together. Reading the tail here is what puts the draw back on the number it asks about:
	// split off into a sentence of its own it is a bare "draw 1 card" that the chain claims and
	// runs however much the removal actually took.
	//
	// Irvine 21-081L prints the same sentence over a count of Characters rather than cards. The
	// primitive reports how many cards it took and not what they were, so that form is declined
	// rather than answered with the wrong number — he reaches the board by another route and is
	// still wrong there, which is a separate job.
	// =========================================================================================

	private static final String INGRID_18_088R_EFFECT =
			"remove all the Characters in your opponent's Break Zone from the game. If 5 or more "
			+ "cards are removed from the game by this effect, draw 1 card.";

	/** Stubs the Break Zone removal to report {@code removed} cards taken. */
	private static GameContext ctxRemoving(int removed) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.removeCardsFromBreakZoneFromGame(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any())).thenReturn(removed);
		return ctx;
	}

	@Test
	void ingridIsAttributedToBothHalves() {
		assertEquals("RemoveFromBreakZoneFromGame + IfNRemoved",
				ActionResolver.matchedPatternName(INGRID_18_088R_EFFECT, null));
		assertEquals("RemoveFromBreakZoneFromGame + IfRemoved(5+: DrawCards)",
				ActionResolver.fullDescription(INGRID_18_088R_EFFECT, null));
	}

	@Test
	void ingridDrawsOnlyOnceTheRemovalHasTakenEnough() {
		for (int removed : new int[] { 0, 4, 5, 9 }) {
			GameContext ctx = ctxRemoving(removed);

			ActionResolver.parse(INGRID_18_088R_EFFECT, null).accept(ctx);

			verify(ctx, times(removed >= 5 ? 1 : 0)).drawCards(1);
		}
	}

	@Test
	void theRemovalStillHappensWhenTheDrawDoesNot() {
		// The condition gates the payoff, not the sweep in front of it.
		GameContext ctx = ctxRemoving(2);

		ActionResolver.parse(INGRID_18_088R_EFFECT, null).accept(ctx);

		verify(ctx).removeCardsFromBreakZoneFromGame(anyInt(), anyBoolean(), anyBoolean(),
				anyBoolean(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyBoolean(), any(), any(), any(), any());
		verify(ctx, never()).drawCards(anyInt());
	}

	@Test
	void aCountOfCharactersIsDeclinedRatherThanAnsweredWithACountOfCards() {
		// Irvine 21-081L's form. The primitive counts cards, so answering this would be answering
		// a different question — and a buff handed out on the wrong number is the failure this
		// whole family keeps producing.
		assertNull(ActionResolverState.tryParseRemoveFromBreakZoneFromGame(
				"remove all the Characters in your opponent's Break Zone from the game. If 2 "
				+ "Characters are removed from the game by this effect, draw 1 card.", null));
	}

	@Test
	void anExactCountIsNotReadAsAThreshold() {
		// "If 5 cards are removed" and "If 5 or more cards are removed" are different sentences;
		// only the second is a floor.
		String exact = "remove all the Characters in your opponent's Break Zone from the game. "
				+ "If 5 cards are removed from the game by this effect, draw 1 card.";
		GameContext over = ctxRemoving(9);
		ActionResolver.parse(exact, null).accept(over);
		verify(over, never()).drawCards(anyInt());

		GameContext on = ctxRemoving(5);
		ActionResolver.parse(exact, null).accept(on);
		verify(on).drawCards(1);
	}

	@Test
	void kefkasTrailingPayoffStillWinsItsOwnSentence() {
		// The two payoffs sit side by side in one parser; neither may claim the other's text.
		CardData kefka = makeForwardWithText("Kefka", "Fire", 4, 8000, "");
		assertEquals("RemoveFromBreakZoneFromGame + PlaceCountersPerCardRemoved",
				ActionResolver.matchedPatternName(
						"remove up to 3 Job Warring Triad with different names in your Break Zone "
						+ "from the game. Then, place 1 Magic Counter on Kefka for each card you "
						+ "removed due to this ability.", kefka));
	}

	@Test
	void aTrailingSentenceNobodyReadsStillDeclinesTheWholeAbility() {
		assertNull(ActionResolverState.tryParseRemoveFromBreakZoneFromGame(
				"remove all the Characters in your opponent's Break Zone from the game. If 5 or "
				+ "more cards are removed from the game by this effect, do something no parser in "
				+ "this engine has ever heard of.", null));
	}

	// =========================================================================================
	// Irvine 21-081L: "When Irvine enters the field or attacks, choose up to 2 cards in your
	// opponent's Break Zone. Remove them from the game. If 2 Characters are removed from the game
	// by this effect, until the end of the turn, Irvine gains +2000 power, Haste and First Strike."
	//
	// The same sentence Ingrid 18-088R prints, reached by the other route: hers trails a Break Zone
	// removal, his trails a choose. It was a live bug rather than a gap — the choose chain's
	// secondary arms scan with find(), and one took "+2000 power, Haste and First Strike" out of
	// the middle of the sentence and handed it over with the count dropped. Irvine got the buff
	// whether he removed two Characters, one, or none at all.
	//
	// The count has to be what the removal actually took. It cannot come from the selection, which
	// is what was picked rather than what went — a Break Zone shield (Lenna 18-100L, Ultimecia
	// 22-073L, Terra 23-011L) can refuse one — and it cannot come from lastChosenTargets(), which
	// by the time a secondary runs names Break Zone rows the removal has emptied. So it is a
	// before-and-after of what the engine credited to Irvine, narrowed to Characters: a Summon in
	// a Break Zone is a card and not a Character, and his sentence counts Characters.
	// =========================================================================================

	private static final String IRVINE_21_081L_EFFECT =
			"choose up to 2 cards in your opponent's Break Zone. Remove them from the game. If 2 "
			+ "Characters are removed from the game by this effect, until the end of the turn, "
			+ "Irvine gains +2000 power, Haste and First Strike.";

	private static CardData irvine() {
		return makeForwardWithText("Irvine", "Lightning", 3, 7000, "");
	}

	@Test
	void irvinesBuffIsAttributedToTheCountItIsGatedOn() {
		assertEquals("ChooseCharacter / RemoveFromGame + IfRemoved(2 Characters: StandalonePowerBoostUntil)",
				ActionResolver.fullDescription(IRVINE_21_081L_EFFECT, irvine()));
	}

	@Test
	void irvineGetsTheBuffOnlyWhenTwoCharactersActuallyWent() {
		for (int took : new int[] { 0, 1, 2 }) {
			CardData    irvine = irvine();
			GameContext ctx    = mock(GameContext.class);
			// Before, then after: the tally behind the count is cumulative over the whole game,
			// so the effect reads the difference rather than the total.
			when(ctx.cardsRemovedBySourceCount(irvine)).thenReturn(0, took);
			when(ctx.charactersRemovedBySourceCount(irvine)).thenReturn(0, took);

			ActionResolver.parse(IRVINE_21_081L_EFFECT, irvine).accept(ctx);

			verify(ctx, times(took == 2 ? 1 : 0))
					.boostSourceForward(any(), anyInt(), any());
		}
	}

	@Test
	void theCountIsOfTheRemovalItselfAndNotOfAnEarlierOne() {
		// A tally already standing from a previous resolution must not pay this one out: Irvine
		// triggers on entering the field *and* on attacking, so the second firing always finds the
		// first firing's cards still credited to him.
		CardData    irvine = irvine();
		GameContext ctx    = mock(GameContext.class);
		when(ctx.cardsRemovedBySourceCount(irvine)).thenReturn(2, 2);
		when(ctx.charactersRemovedBySourceCount(irvine)).thenReturn(2, 2);

		ActionResolver.parse(IRVINE_21_081L_EFFECT, irvine).accept(ctx);

		verify(ctx, never()).boostSourceForward(any(), anyInt(), any());
	}

	@Test
	void aSummonInTheBreakZoneIsACardAndNotACharacter() {
		MainWindow mw = new MainWindow();
		CardData irvine = irvine();
		CardData fwd    = makeForward("Dead", "Fire", 1, 1000);
		CardData summon = makeSummon("Ifrit", "Fire", 2, "Choose 1 Forward. Deal it 7000 damage.");
		mw.currentAbilitySource = irvine;
		mw.gameState.getP1BreakZone().add(fwd);
		mw.gameState.getP1BreakZone().add(summon);
		GameContext ctx = mw.buildGameContext(false);

		ctx.removeTargetFromGame(new ForwardTarget(true, 1, ForwardTarget.CardZone.BREAK_ZONE));
		ctx.removeTargetFromGame(new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE));

		assertEquals(2, ctx.cardsRemovedBySourceCount(irvine), "both cards left the game");
		assertEquals(1, ctx.charactersRemovedBySourceCount(irvine), "only one of them was a Character");
	}

	@Test
	void aPayoffTheChainCannotReadDeclinesTheWholeAbility() {
		// Fail closed, and the reason this branch exists at all: if the condition cannot be read,
		// an arm below would claim the payoff out of the sentence and run it ungated.
		assertNull(ActionResolver.parse(
				"choose up to 2 cards in your opponent's Break Zone. Remove them from the game. "
				+ "If 2 Characters are removed from the game by this effect, do something no parser "
				+ "in this engine has ever heard of.", irvine()));
	}

	@Test
	void theGateDeclinesWithoutASourceToCreditTheRemovalTo() {
		assertNull(ActionResolverChoose.secondaryIfNRemovedFromGame(
				"If 2 Characters are removed from the game by this effect, draw 1 card.",
				null, new int[2]));
	}

	// =========================================================================================
	// Alba 12-075R: "When Alba enters the field or attacks, choose 1 card in your opponent's Break
	// Zone. Remove it from the game. If it is a Summon, Alba gains Haste until the end of the turn.
	// If it is a Character, Alba gains +3000 power until the end of the turn."
	//
	// Irvine's shape with the gate asking a different question: his counts what the removal took,
	// Alba's asks what the one card he took *was*. The sentence shape is the one 6-004C Kiros
	// prints, and the difference is where the grant lands — Kiros's "it also gains" goes to the
	// chosen card, Alba's goes to Alba. Every other printing of the shape says "it", so the subject
	// is what tells the two families apart.
	//
	// The gate has to read a card captured before the removal. lastChosenTargets() names Break Zone
	// rows, and by the time a secondary runs the removal has emptied one — so index 0 no longer
	// holds what was chosen, it holds whatever slid down into it. That is a wrong answer rather
	// than an empty one, which is why the removal branch snapshots.
	// =========================================================================================

	private static final String ALBA_12_075R_EFFECT =
			"choose 1 card in your opponent's Break Zone. Remove it from the game. If it is a "
			+ "Summon, Alba gains Haste until the end of the turn. If it is a Character, Alba "
			+ "gains +3000 power until the end of the turn.";

	/** Alba on P1's Forward row with {@code oppBreakZone} sitting in P2's Break Zone. */
	private static MainWindow albaFacing(List<CardData> oppBreakZone) {
		MainWindow mw   = new MainWindow();
		CardData   alba = makeForward("Alba", "Lightning", 2, 5000);
		mw.gameState.getIdentity().put(alba, true);
		mw.placeCardInForwardZone(alba);
		mw.currentAbilitySource = alba;
		mw.gameState.getP2BreakZone().addAll(oppBreakZone);
		return mw;
	}

	@Test
	void albaIsAttributedToBothOfHisBranches() {
		assertEquals("ChooseCharacter / RemoveFromGame"
				+ " + IfChosenCardSelf(a Summon: StandaloneSelfBoost)"
				+ "+IfChosenCardSelf(a Character: StandaloneSelfBoost)",
				ActionResolver.fullDescription(ALBA_12_075R_EFFECT, alba()));
	}

	@Test
	void takingASummonGivesAlbaHasteAndNoPower() {
		MainWindow mw = albaFacing(List.of(
				makeSummon("Ifrit", "Fire", 2, "Choose 1 Forward. Deal it 7000 damage."),
				makeForward("Dead Guy", "Fire", 1, 1000)));
		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE)));

		ActionResolver.parse(ALBA_12_075R_EFFECT, mw.currentAbilitySource).accept(ctx);

		assertEquals(0, mw.p1ForwardPowerBoost.get(0), "a Summon is not a Character");
		assertTrue(mw.p1ForwardTempTraits.get(0).contains(CardData.Trait.HASTE), "Alba should have Haste");
	}

	@Test
	void takingACharacterGivesAlbaPowerAndNoHaste() {
		MainWindow mw = albaFacing(List.of(
				makeForward("Dead Guy", "Fire", 1, 1000),
				makeSummon("Ifrit", "Fire", 2, "Choose 1 Forward. Deal it 7000 damage.")));
		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE)));

		ActionResolver.parse(ALBA_12_075R_EFFECT, mw.currentAbilitySource).accept(ctx);

		assertEquals(3000, mw.p1ForwardPowerBoost.get(0), "a Forward is a Character");
		assertFalse(mw.p1ForwardTempTraits.get(0).contains(CardData.Trait.HASTE), "a Forward is not a Summon");
	}

	@Test
	void theGateReadsTheCardTakenAndNotTheOneThatSlidIntoItsRow() {
		// Both branches would be answered the wrong way round by a read taken after the removal:
		// the Summon at index 0 goes, the Forward behind it moves up, and index 0 now says
		// "Character". This is the whole reason the removal branch snapshots.
		MainWindow mw = albaFacing(List.of(
				makeSummon("Ifrit", "Fire", 2, "Choose 1 Forward. Deal it 7000 damage."),
				makeForward("Bystander", "Fire", 1, 1000)));
		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE)));

		ActionResolver.parse(ALBA_12_075R_EFFECT, mw.currentAbilitySource).accept(ctx);

		assertEquals(1, mw.gameState.getP2BreakZone().size(), "only the Summon should have gone");
		assertEquals("Bystander", mw.gameState.getP2BreakZone().get(0).name());
		assertTrue(mw.p1ForwardTempTraits.get(0).contains(CardData.Trait.HASTE),
				"the gate should answer for the Summon that was removed");
		assertEquals(0, mw.p1ForwardPowerBoost.get(0),
				"and not for the Forward now standing in its row");
	}

	@Test
	void anEmptyBreakZoneGrantsNeitherBranch() {
		MainWindow  mw  = albaFacing(List.of());
		GameContext ctx = mw.buildGameContext(true);

		ActionResolver.parse(ALBA_12_075R_EFFECT, mw.currentAbilitySource).accept(ctx);

		assertEquals(0, mw.p1ForwardPowerBoost.get(0));
		assertTrue(mw.p1ForwardTempTraits.get(0).isEmpty());
	}

	@Test
	void aGrantToAnyoneButTheSourceBelongsToTheOtherFamily() {
		// "it gains" is the chosen card's grant — 6-004C Kiros's family, read ahead of this one.
		assertNull(ActionResolverChoose.secondaryChosenCardGatedSourceGrant(
				"If it is a Summon, it gains Haste until the end of the turn.", alba(), List.of()));
	}

	@Test
	void aBranchTheChainCannotReadDeclinesTheWholeSecondary() {
		// Fail closed across branches: the readable half must not pay out alone.
		assertNull(ActionResolverChoose.secondaryChosenCardGatedSourceGrant(
				"If it is a Summon, Alba gains Haste until the end of the turn. If it is a "
				+ "Quizzlewump, Alba gains +3000 power until the end of the turn.",
				alba(), List.of()));
	}

	// -- Ozma 5-124H: "If Ozma is dealt damage by a Dark card, the damage becomes 0 instead." ----
	// The one printing in the damage-modifier family whose source clause names an ELEMENT rather
	// than a kind of effect. Every other arm answers "what sort of thing dealt this" and so confines
	// the shield to one route; this one answers "what colour was it", which leaves every route in —
	// a Dark Forward's battle damage counts as much as a Dark Summon's.
	//
	// Nothing had to be threaded through for the battle case. currentBattleAttacker is already set
	// around both combat call sites so the incoming-damage readers can inspect the opposing Forward.

	private static final String OZMA_5_124H_CLAUSE =
			"If Ozma is dealt damage by a Dark card, the damage becomes 0 instead.";

	@Test
	void ozmaIsAttributedToBothHalves() {
		String text = "Until the end of the turn, Ozma also becomes a Forward with 8000 power and "
				+ "\"" + OZMA_5_124H_CLAUSE + "\" You can only use this ability once per turn.";
		CardData ozma = makeMonsterWithText("Ozma", "Water", text);
		assertEquals("BecomeForwardUntilEot + SelfDamageModifier",
				ActionResolver.fullDescription(text, ozma));
	}

	/** Ozma on P1's Forward row carrying the shield, with a P2 Forward of {@code element} opposite. */
	private static MainWindow ozmaFacing(String element) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Ozma", "Water", "Forward", OZMA_5_124H_CLAUSE));
		placeP2Forward(mw, makeForward("Dealer", element, 3, 7000));
		return mw;
	}

	@Test
	void aDarkForwardsBattleDamageBecomesZero() {
		MainWindow mw = ozmaFacing("Dark");
		mw.currentBattleAttacker = mw.p2ForwardCards.get(0);

		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 7000,
				false, false), "battle damage is in scope — the clause names the card, not the route");
	}

	@Test
	void aFireForwardsBattleDamageIsUntouched() {
		MainWindow mw = ozmaFacing("Fire");
		mw.currentBattleAttacker = mw.p2ForwardCards.get(0);

		assertEquals(7000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 7000,
				false, false));
	}

	@Test
	void aDarkAbilitysDamageBecomesZeroToo() {
		MainWindow mw = ozmaFacing("Dark");
		mw.currentAbilitySource = mw.p2ForwardCards.get(0);
		mw.currentAbilitySourceIsP1 = false;
		mw.currentResolutionIsSummon = false;

		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 4000,
				true, false));
	}

	@Test
	void aDarkSummonsDamageBecomesZeroToo() {
		MainWindow mw = ozmaFacing("Fire");
		mw.currentSummonSource = makeSummon("Bahamut", "Dark", 5, "");
		mw.currentResolutionIsSummon = true;

		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 9000,
				true, false), "the Summon is the dealer, not the Forward standing opposite");
	}

	@Test
	void anUnknownDealerLeavesTheDamageAlone() {
		// Null is "cannot tell", not "not Dark". Zeroing on an unknown source would shield Ozma
		// from everything the engine happens not to attribute.
		MainWindow mw = ozmaFacing("Dark");
		mw.currentBattleAttacker = null;

		assertEquals(7000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 7000,
				false, false));
	}

	// =========================================================================================
	// Charlotte 27-128S — "The Forwards you control cannot be chosen by your opponent's Summons of
	// cost 1."  (Party shield, narrowed by what the source cost.)
	//
	// The party-wide shield already existed, stored as an IfControlBoost with a target filter and no
	// conditions, and it already knew how to narrow by the SOURCE: Aerith 3-050L shields only against
	// "your opponent's Backup abilities". Charlotte narrows the same slot by cost instead, so the
	// mechanism is one more field on that record and one more clause in admitsChooserSource.
	//
	// Exactly cost 1, not "cost 1 or less". The sentence names a number with no comparator, and a
	// range would shield the party from the cost-2 and cost-3 Summons she was priced against.
	// =========================================================================================

	private static final String CHARLOTTE_27_128S_SHIELD =
			"The Forwards you control cannot be chosen by your opponent's Summons of cost 1.";

	@Test
	void charlottesShieldRecordsTheCostItNames() {
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(CHARLOTTE_27_128S_SHIELD, "Forward");
		assertEquals(1, boosts.size());
		IfControlBoost icb = boosts.get(0);
		assertEquals(1, icb.chosenImmunitySourceCost());
		assertTrue(icb.cannotBeChosenBySummons());
		assertFalse(icb.cannotBeChosenByAbilities(), "she names Summons alone");
		assertTrue(icb.chosenImmunityOpponentOnly(), "\"your opponent's\" — her own side may choose");
	}

	@Test
	void onlyASummonOfThatCostIsTurnedAway() {
		IfControlBoost icb = CardData.parseIfControlBoosts(CHARLOTTE_27_128S_SHIELD, "Forward").get(0);
		assertFalse(icb.admitsChooserSource(makeSummon("Bigger", "Fire", 2, "")),
				"a cost-2 Summon is not the one she names");
		assertTrue(icb.admitsChooserSource(makeSummon("Chocobo", "Fire", 1, "")));
	}

	@Test
	void charlotteShieldsTheWholeRowRatherThanHerself() {
		MainWindow mw = new MainWindow();
		CardData charlotte = makeIcbCard("Charlotte", "Water", "Forward",
				CHARLOTTE_27_128S_SHIELD);
		CardData ally = makeForward("Ally", "Water", 2, 5000);
		placeP1Forward(mw, charlotte);
		placeP1Forward(mw, ally);
		CardData cheapSummon = makeSummon("Chocobo", "Fire", 1, "");

		assertTrue(mw.isProtectedFromChoice(ally, true, false, true, cheapSummon),
				"\"the Forwards you control\" is the row, not the carrier");
		assertTrue(mw.isProtectedFromChoice(charlotte, true, false, true, cheapSummon));
	}

	@Test
	void aDearerSummonStillReachesThem() {
		MainWindow mw = new MainWindow();
		CardData charlotte = makeIcbCard("Charlotte", "Water", "Forward",
				CHARLOTTE_27_128S_SHIELD);
		CardData ally = makeForward("Ally", "Water", 2, 5000);
		placeP1Forward(mw, charlotte);
		placeP1Forward(mw, ally);

		assertFalse(mw.isProtectedFromChoice(ally, true, false, true, makeSummon("Ifrit", "Fire", 2, "")),
				"cost 2 is outside what she names");
	}

	@Test
	void charlottesShieldIsOpponentScopedAndSummonOnly() {
		MainWindow mw = new MainWindow();
		CardData charlotte = makeIcbCard("Charlotte", "Water", "Forward",
				CHARLOTTE_27_128S_SHIELD);
		CardData ally = makeForward("Ally", "Water", 2, 5000);
		placeP1Forward(mw, charlotte);
		placeP1Forward(mw, ally);
		CardData cheapSummon = makeSummon("Chocobo", "Fire", 1, "");

		assertFalse(mw.isProtectedFromChoice(ally, true, true, true, cheapSummon),
				"her own controller's cost-1 Summon may still choose");
		assertFalse(mw.isProtectedFromChoice(ally, true, false, false, makeForward("Vaan", "Fire", 1, 5000)),
				"and she says nothing about abilities, whatever they cost");
	}

	@Test
	void aerithsSourceTypeNarrowingIsUnchanged() {
		// The two narrowings share a slot on the record and are read in one pass, so the printing
		// that was already using it is worth checking beside the one that just joined.
		IfControlBoost icb = CardData.parseIfControlBoosts(
				"The Forwards you control cannot be chosen by your opponent's Backup abilities.",
				"Backup").get(0);
		assertEquals("Backup", icb.chosenImmunitySourceType());
		assertEquals(0, icb.chosenImmunitySourceCost(), "she narrows by type, not by cost");
		assertTrue(icb.admitsChooserSource(makePlainBackup("Scholar", "Wind", 2)));
		assertFalse(icb.admitsChooserSource(makeForward("Vaan", "Wind", 2, 7000)));
	}

	// =========================================================================================
	// The Emperor 2-147L — "The Characters opponent controls cannot use special or action
	// abilities."
	//
	// The wide twin of Sin 14-045H's lock, which the engine already carried: Sin binds Forwards,
	// action abilities only, and only while the locked player is taking their turn. This one
	// drops all three narrowings and keeps only the side scoping. So the interesting assertions
	// are the three places it reaches that Sin's does not, and the one place it still stops.
	// =========================================================================================

	private static final String EMPEROR_2_147L_LOCK =
			"The Characters opponent controls cannot use special or action abilities.";

	/** P2 fields The Emperor; P1 fields a Forward with an ordinary action ability. Returns it. */
	private static CardData emperorFacingAnAbilityUser(MainWindow mw, GameState.Player whoseTurn) {
		advanceTo(mw, whoseTurn, GameState.GamePhase.MAIN_1);
		mw.placeP2CardInFirstBackupSlot(
				makeFieldAbilityCard("The Emperor", "Dark", "Backup", EMPEROR_2_147L_LOCK));
		CardData user = makeForward("Vaan", "Wind", 3, 7000,
				CardData.parseActionAbilities(PLAIN_ACTION_ABILITY));
		placeP1Forward(mw, user);
		return user;
	}

	@Test
	void theEmperorLocksTheOpposingForwardsOutOfActionAbilities() {
		MainWindow mw = new MainWindow();
		CardData user = emperorFacingAnAbilityUser(mw, GameState.Player.P1);

		assertTrue(mw.characterAbilitiesLockedFor(true));
		assertFalse(mw.canActivateAbility(user.actionAbilities().get(0), false,
				CardState.ACTIVE, 0, user, true));
	}

	@Test
	void theEmperorsLockDoesNotLiftOnItsControllersTurn() {
		MainWindow mw = new MainWindow();
		CardData user = emperorFacingAnAbilityUser(mw, GameState.Player.P2);

		assertTrue(mw.characterAbilitiesLockedFor(true),
				"no \"during your opponent's turn\" clause — unlike Sin, this one never lifts");
		assertFalse(mw.canActivateAbility(user.actionAbilities().get(0), false,
				CardState.ACTIVE, 0, user, true));
	}

	@Test
	void theEmperorCatchesSpecialAbilitiesToo() {
		MainWindow mw = new MainWindow();
		emperorFacingAnAbilityUser(mw, GameState.Player.P1);
		CardData bartz = makeForward("Bartz", "Wind", 3, 7000, CardData.parseActionAbilities(
				"[[s]]Spellblade[[/]] 《S》: Choose 1 Forward. Deal it 5000 damage."));
		placeP1Forward(mw, bartz);
		mw.gameState.getP1Hand().add(makeForward("Bartz", "Wind", 3, 7000)); // discarded for the 《S》

		ActionAbility s = bartz.actionAbilities().get(0);
		assertTrue(s.isSpecial(), "《S》 marks it Special");
		assertFalse(mw.canActivateAbility(s, false, CardState.ACTIVE, 0, bartz, true),
				"the text names both kinds, so rule 6-1-1's separation does not exempt this one");
	}

	@Test
	void theEmperorReachesBackupsAndMonstersAsWell() {
		MainWindow mw = new MainWindow();
		emperorFacingAnAbilityUser(mw, GameState.Player.P1);
		CardData backup = makeForward("Scholar", "Wind", 2, 0,
				CardData.parseActionAbilities(PLAIN_ACTION_ABILITY));
		mw.placeCardInFirstBackupSlot(backup);

		assertFalse(mw.isFieldForward(backup, true), "a Backup is not a Forward");
		assertFalse(mw.canActivateAbility(backup.actionAbilities().get(0), false,
				CardState.ACTIVE, 0, backup, true),
				"but it is a Character, and this lock names Characters");
	}

	@Test
	void theEmperorDoesNotLockItsOwnControllersCharacters() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
		mw.placeP2CardInFirstBackupSlot(
				makeFieldAbilityCard("The Emperor", "Dark", "Backup", EMPEROR_2_147L_LOCK));
		CardData ally = makeForward("Ally", "Dark", 3, 7000,
				CardData.parseActionAbilities(PLAIN_ACTION_ABILITY));
		placeP2Forward(mw, ally);

		assertFalse(mw.characterAbilitiesLockedFor(false),
				"the text locks the opponent's Characters, never its own side's");
		assertTrue(mw.canActivateAbility(ally.actionAbilities().get(0), false,
				CardState.ACTIVE, 0, ally, false));
	}

	@Test
	void theEmperorLeavingTheFieldEndsTheLock() {
		MainWindow mw = new MainWindow();
		CardData user = emperorFacingAnAbilityUser(mw, GameState.Player.P1);
		mw.p2BackupCards[0] = null;

		assertFalse(mw.characterAbilitiesLockedFor(true));
		assertTrue(mw.canActivateAbility(user.actionAbilities().get(0), false,
				CardState.ACTIVE, 0, user, true));
	}

	// =========================================================================================
	// The Fiend 20-114L — "During each turn, when your opponent casts a Summon for the first
	// time in that turn, cancel its effect."
	//
	// Read off the board as each Summon goes on the Stack rather than dispatched through the
	// "cast summon" trigger, which fires on the casting player's own side and only once the
	// Summon has already resolved — neither the side nor the timing this needs. The counting is
	// the caster's, not the carrier's: "the first time in that turn" asks how many Summons the
	// opponent has cast this turn, so a second one resolves even if the first went uncancelled.
	// =========================================================================================

	private static final String FIEND_20_114L_CANCEL =
			"During each turn, when your opponent casts a Summon for the first time in that turn, "
			+ "cancel its effect.";

	/** P1 fields The Fiend, so P2's casts are the ones being watched. */
	private static void fieldTheFiend(MainWindow mw) {
		placeP1Forward(mw, makeFieldAbilityCard("The Fiend", "Water", "Forward", FIEND_20_114L_CANCEL));
	}

	@Test
	void theFiendCancelsTheFirstSummonItsOpponentCastsInATurn() {
		MainWindow mw = new MainWindow();
		fieldTheFiend(mw);

		StackEntry first = cast(mw, false, "Shiva");

		assertTrue(mw.cancelledStackEntries.contains(first),
				"cancelled on the Stack, before it has a chance to resolve");
	}

	@Test
	void theSecondSummonOfTheSameTurnResolvesNormally() {
		MainWindow mw = new MainWindow();
		fieldTheFiend(mw);

		cast(mw, false, "Shiva");
		StackEntry second = cast(mw, false, "Ifrit");

		assertFalse(mw.cancelledStackEntries.contains(second),
				"\"for the first time in that turn\" — this is the second");
	}

	@Test
	void theFiendDoesNotCancelItsOwnControllersSummons() {
		MainWindow mw = new MainWindow();
		fieldTheFiend(mw);

		StackEntry own = cast(mw, true, "Shiva");

		assertFalse(mw.cancelledStackEntries.contains(own),
				"the text watches your opponent's casts, not your own");
	}

	@Test
	void eachPlayersSummonCountIsKeptApart() {
		MainWindow mw = new MainWindow();
		fieldTheFiend(mw);

		cast(mw, true, "Shiva");                       // The Fiend's controller casts first
		StackEntry opposing = cast(mw, false, "Ifrit"); // still the opponent's first

		assertTrue(mw.cancelledStackEntries.contains(opposing),
				"the count that matters is the caster's own");
	}

	@Test
	void theCountIsClearedAtTheTurnBoundarySoTheNextFirstSummonIsCaughtToo() {
		MainWindow mw = new MainWindow();
		fieldTheFiend(mw);
		cast(mw, false, "Shiva");

		mw.p2Turn.resetCastTracking(); // what the turn-boundary hooks call

		StackEntry nextTurn = cast(mw, false, "Ifrit");
		assertTrue(mw.cancelledStackEntries.contains(nextTurn),
				"\"during each turn\" — every turn gets its own first Summon");
	}

	@Test
	void theFiendLeavingTheFieldEndsTheCancellation() {
		MainWindow mw = new MainWindow();
		fieldTheFiend(mw);
		mw.p1ForwardCards.clear();

		assertFalse(mw.cancelledStackEntries.contains(cast(mw, false, "Shiva")));
	}

	// =========================================================================================
	// Aranea 11-086L — "Damage 6 -- Aranea gains "The Forwards you control gain Haste.""
	//
	// A card handing itself a whole passive ability once its controller is deep enough in
	// damage. The wrapper contributes only the gate: the quoted half is an ordinary field grant,
	// so it is parsed on its own and comes back carrying minDamageThreshold. Two gaps had to
	// close for that to work — the unwrapping, and the trait-only grant with no Job/Category or
	// power clause, which no existing pattern accepted.
	// =========================================================================================

	private static final String ARANEA_11_086L_GRANT =
			"Damage 6 -- Aranea gains \"The Forwards you control gain Haste.\"";

	@Test
	void aTraitOnlyGrantWithNoFilterParsesOnItsOwn() {
		List<FieldPowerGrant> grants =
				CardData.parseFieldPowerGrants("The Forwards you control gain Haste.", "Forward");
		assertEquals(1, grants.size(), "no power clause and no Job/Category filter is still a grant");
		FieldPowerGrant g = grants.get(0);
		assertEquals(0, g.powerBonus());
		assertEquals(Set.of(CardData.Trait.HASTE), g.grantedTraits());
		assertTrue(g.inclForwards());
		assertFalse(g.inclBackups(), "\"Forwards\" names one row");
	}

	@Test
	void theResolvedEffectWordingIsNotClaimedAsAPassiveGrant() {
		assertEquals(List.of(), CardData.parseFieldPowerGrants(
				"The Forwards you control gain Haste until the end of the turn.", "Forward"),
				"that one is an effect the ActionResolver runs, not a standing grant");
	}

	@Test
	void araneasQuotedGrantIsUnwrappedAndKeepsItsDamageGate() {
		List<FieldPowerGrant> grants =
				CardData.parseFieldPowerGrants(ARANEA_11_086L_GRANT, "Forward", "Aranea");
		assertEquals(1, grants.size());
		FieldPowerGrant g = grants.get(0);
		assertEquals(Set.of(CardData.Trait.HASTE), g.grantedTraits());
		assertEquals(6, g.minDamageThreshold(), "the \"Damage 6 --\" prefix the wrapper carried");
	}

	@Test
	void aQuotedGrantNamingSomebodyElseIsNotReadAsSelfGranted() {
		assertEquals(List.of(), CardData.parseFieldPowerGrants(
				ARANEA_11_086L_GRANT, "Forward", "Biggs"),
				"the subject has to be the carrier when the carrier's name is known");
	}

	@Test
	void araneaHandsOutHasteOnlyOnceTheDamageIsDeepEnough() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForwardWithPowerGrant("Aranea", "Lightning", 7000, ARANEA_11_086L_GRANT));
		CardData ally = makeForward("Biggs", "Lightning", 2, 5000);
		placeP1Forward(mw, ally);
		int allyIdx = mw.p1ForwardCards.indexOf(ally);

		for (int i = 0; i < 5; i++)
			mw.gameState.getP1DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));
		assertFalse(mw.effectiveP1HasTrait(allyIdx, CardData.Trait.HASTE), "5 damage is not 6");

		mw.gameState.getP1DamageZone().add(makeForward("Damage 5", "Fire", 1, 1000));
		assertTrue(mw.effectiveP1HasTrait(allyIdx, CardData.Trait.HASTE));
	}

	@Test
	void araneasGrantStaysOnItsOwnSide() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForwardWithPowerGrant("Aranea", "Lightning", 7000, ARANEA_11_086L_GRANT));
		CardData opposing = makeForward("Biggs", "Lightning", 2, 5000);
		placeP2Forward(mw, opposing);
		for (int i = 0; i < 6; i++)
			mw.gameState.getP1DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));

		assertFalse(mw.effectiveP2HasTrait(mw.p2ForwardCards.indexOf(opposing), CardData.Trait.HASTE),
				"\"you control\" — the opposing Forwards get nothing");
	}

	// =========================================================================================
	// Tifa 11-071L — "Damage 3 -- Tifa gains "The Category VII Forwards you control cannot be
	// broken by opposing Summons or abilities that don't deal damage.""
	//
	// The same self-granted wrapper Aranea prints, but the quoted half is a break shield, which
	// FieldGrantCalculator reads straight off the field abilities rather than through
	// parseFieldPowerGrants. So the unwrap had to happen there too — and the gate with it: that
	// loop had no damage check at all, because until now nothing damage-gated reached it.
	// =========================================================================================

	private static final String TIFA_11_071L_SHIELD =
			"Damage 3 -- Tifa gains \"The Category VII Forwards you control cannot be broken by "
			+ "opposing Summons or abilities that don't deal damage.\"";

	/** Builds a Category VII Forward, the set Tifa's shield names. */
	private static CardData makeCategoryVIIForward(String name, String text) {
		return new CardData(null, name, "Fire", 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, "VII", null, text);
	}

	@Test
	void tifasQuotedShieldIsDormantUntilThreeDamage() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeCategoryVIIForward("Tifa", TIFA_11_071L_SHIELD));
		CardData cloud = makeCategoryVIIForward("Cloud", "");
		placeP1Forward(mw, cloud);
		int idx = mw.p1ForwardCards.indexOf(cloud);

		for (int i = 0; i < 2; i++)
			mw.gameState.getP1DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));
		assertFalse(mw.effectiveP1HasTrait(idx, CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG),
				"2 damage is not 3 — the wrapper's gate has to be read");

		mw.gameState.getP1DamageZone().add(makeForward("Damage 2", "Fire", 1, 1000));
		assertTrue(mw.effectiveP1HasTrait(idx, CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG));
	}

	@Test
	void tifasShieldCoversHerselfButNotOffCategoryForwards() {
		MainWindow mw = new MainWindow();
		CardData tifa = makeCategoryVIIForward("Tifa", TIFA_11_071L_SHIELD);
		placeP1Forward(mw, tifa);
		CardData outsider = makeForward("Vaan", "Wind", 3, 7000); // no category
		placeP1Forward(mw, outsider);
		for (int i = 0; i < 3; i++)
			mw.gameState.getP1DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));

		assertTrue(mw.effectiveP1HasTrait(mw.p1ForwardCards.indexOf(tifa),
				CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG),
				"Tifa is herself a Category VII Forward, so she is inside her own filter");
		assertFalse(mw.effectiveP1HasTrait(mw.p1ForwardCards.indexOf(outsider),
				CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG));
	}

	@Test
	void aQuotedShieldNamingSomebodyElseIsNotUnwrapped() {
		assertNull(CardData.selfGrantedFieldAbility(
				"Tifa gains \"The Category VII Forwards you control cannot be broken by opposing "
				+ "Summons or abilities that don't deal damage.\"", "Cloud"),
				"the wrapper only unwraps for the card it names");
	}

	// =========================================================================================
	// The cast-a-Summon trigger family — three triggers, three different sides
	//
	// "When you cast a Summon" (Yuna 1-214S and ~20 others) belongs to the caster; "When your
	// opponent casts a Summon" (Lenne 1-215S, Ezel 4-053R, Gladiator 7-090C, Nelapa 23-014H) to
	// the player who did not cast; "When either player casts a Summon" (Clione 4-125C) to both.
	// All three normalised to one key and dispatched on the caster's field, so the opponent-side
	// printings fired for exactly the player their text excludes and never for the one it names.
	//
	// The trigger also moved from after the Summon resolved to the cast itself, which is both
	// what the text says and the only timing at which Clione's cancel can mean anything.
	// =========================================================================================

	private static final String EZEL_4_053R =
			"When your opponent casts a Summon, activate all the Forwards you control.";
	private static final String CLIONE_4_125C =
			"When either player casts a Summon, put Clione into the Break Zone. "
			+ "If you do so, cancel the Summon's effect.";
	/** An "either player" watcher with a trivial effect, for testing dispatch without Clione's prompt. */
	private static final String EITHER_PLAYER_WATCHER =
			"When either player casts a Summon, draw 1 card.";

	/** The Stack entries a cast produced, bottom first. */
	private static List<StackEntry> stackOf(MainWindow mw) {
		return mw.gameState.getStack();
	}

	@Test
	void theThreeCastSummonSubjectsNormaliseToThreeTriggers() {
		assertEquals("cast summon", CardData.parseAutoAbilities(
				"When you cast a Summon, draw 1 card.").get(0).trigger());
		assertEquals("opponent casts summon", CardData.parseAutoAbilities(
				"When your opponent casts a Summon, draw 1 card.").get(0).trigger());
		assertEquals("either player casts summon", CardData.parseAutoAbilities(
				"When either player casts a Summon, draw 1 card.").get(0).trigger());
	}

	@Test
	void anOpponentCastsTriggerFiresForTheWatcherNotTheCaster() {
		MainWindow mw = new MainWindow();
		CardData ezel = makeForwardWithText("Ezel", "Fire", 3, 7000, EZEL_4_053R);
		placeP1Forward(mw, ezel);

		mw.pushSummonOnStack(makeSummon("Shiva", "Ice", 2, "Draw 1 card."), false, 0, 0, false, null, false);

		assertEquals(2, stackOf(mw).size(), "the Summon, and Ezel's trigger above it");
		assertSame(ezel, stackOf(mw).get(1).source());
		assertTrue(stackOf(mw).get(1).isAutoAbility());
		assertTrue(stackOf(mw).get(0).isSummon(),
				"the trigger resolves first — that is what \"when ... casts\" means");
	}

	@Test
	void anOpponentCastsTriggerStaysSilentOnItsOwnControllersCast() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForwardWithText("Ezel", "Fire", 3, 7000, EZEL_4_053R));

		mw.pushSummonOnStack(makeSummon("Shiva", "Ice", 2, "Draw 1 card."), true, 0, 0, false, null, false);

		assertEquals(1, stackOf(mw).size(), "Ezel watches the opponent, and the opponent did not cast");
	}

	@Test
	void aYouCastTriggerStillBelongsToTheCaster() {
		MainWindow mw = new MainWindow();
		CardData yuna = makeForwardWithText("Yuna", "Water", 3, 7000,
				"When you cast a Summon, draw 1 card.");
		placeP1Forward(mw, yuna);

		mw.pushSummonOnStack(makeSummon("Shiva", "Ice", 2, "Draw 1 card."), false, 0, 0, false, null, false);
		assertEquals(1, stackOf(mw).size(), "P2 cast it, so P1's \"when you cast\" does not fire");

		mw.pushSummonOnStack(makeSummon("Ifrit", "Fire", 2, "Draw 1 card."), true, 0, 0, false, null, false);
		assertSame(yuna, stackOf(mw).get(stackOf(mw).size() - 1).source());
	}

	@Test
	void anEitherPlayerTriggerFiresWhicheverSideCasts() {
		for (boolean casterIsP1 : new boolean[]{true, false}) {
			MainWindow mw = new MainWindow();
			CardData watcher = makeForwardWithText("Clione", "Water", 2, 3000, EITHER_PLAYER_WATCHER);
			placeP1Forward(mw, watcher);

			mw.pushSummonOnStack(makeSummon("Shiva", "Ice", 2, "Draw 1 card."),
					casterIsP1, 0, 0, false, null, false);

			assertEquals(2, stackOf(mw).size(), "cast by " + (casterIsP1 ? "P1" : "P2"));
			assertSame(watcher, stackOf(mw).get(1).source());
		}
	}

	@Test
	void anEitherPlayerTriggerFiresOnceForEachWatcherNotOncePerSide() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForwardWithText("Clione", "Water", 2, 3000, EITHER_PLAYER_WATCHER));

		mw.pushSummonOnStack(makeSummon("Shiva", "Ice", 2, "Draw 1 card."), true, 0, 0, false, null, false);

		assertEquals(2, stackOf(mw).size(),
				"both sides are walked, but only the side holding the watcher yields an entry");
	}

	/** P1 fields Clione as the Monster it is, so the self-break executor can find it. */
	private static CardData fieldClione(MainWindow mw) {
		CardData clione = makeMonsterWithText("Clione", "Water", CLIONE_4_125C);
		mw.gameState.getIdentity().put(clione, true);
		mw.placeCardInMonsterZone(clione); // the full row, not just the card list — the break needs it
		return clione;
	}

	@Test
	void aMandatorySelfBreakIsNotOfferedAsAChoice() {
		CardData clione = makeMonsterWithText("Clione", "Water", CLIONE_4_125C);
		AutoAbility fa = clione.autoAbilities().stream()
				.filter(a -> a.trigger().equals("either player casts summon")).findFirst().orElseThrow();
		assertFalse(fa.youMay(), "\"If you do so\" is a gate, not an offer — nothing here is optional");
		assertFalse(fa.opponentMay());

		AutoAbility optional = CardData.parseAutoAbilities(
				"When you cast a Summon, you may put Summoner into the Break Zone. "
				+ "When you do so, draw 2 cards.").get(0);
		assertTrue(optional.youMay(), "the printings that do say \"you may\" still offer the choice");
	}

	@Test
	void clioneSacrificesItselfAndCancelsTheSummonWithoutPrompting() {
		MainWindow mw = new MainWindow();
		CardData clione = fieldClione(mw);

		// The trigger goes on the Stack above the Summon and resolves first. Before the prompt was
		// gated on "you may", it blocked here on a modal Decline dialog instead.
		CardData shiva = makeSummon("Shiva", "Ice", 2, "Draw 1 card.");
		mw.gameState.getIdentity().put(shiva, false);
		int handBefore = mw.gameState.getP2Hand().size();
		mw.pushSummonOnStack(shiva, false, 0, 0, false, null, false);
		assertEquals(2, stackOf(mw).size(), "Clione's trigger above the Summon");
		mw.resolveTopOfStack();

		// The cancelled Summon is resolved straight after, without a response window: to the
		// Break Zone, its effect undone — the sacrifice buys the cancel, which the sentence split
		// used to drop.
		assertTrue(stackOf(mw).isEmpty());
		assertTrue(mw.gameState.getP2BreakZone().contains(shiva));
		assertEquals(handBefore, mw.gameState.getP2Hand().size(), "its draw never happened");
		assertFalse(mw.p1MonsterCards.contains(clione), "and Clione paid for it");
	}

	// -- Which row the self-break searches -------------------------------------------------
	// The executor used to look for the source in the Monster row only, so every Backup and
	// Forward printing in the family logged "no longer on field" and dropped its sub-effect —
	// after charging the player for it. Clione and the other mandatory ones happen to be
	// Monsters, which is why the row never came up until the rest of the family was examined.

	private static final String SUMMONER_12_031C =
			"When you cast a Summon, you may put Summoner into the Break Zone. "
			+ "When you do so, draw 2 cards.";

	/**
	 * P2 casts a plain Summon. Both row tests are driven from P2's seat because the executor asks
	 * the human before an optional self-break: Summoner 12-031C really does print "you may", so a
	 * P1-side cast raises its Decline dialog and blocks. From P2's seat the AI auto-accepts, which
	 * leaves the row lookup — the thing under test — as the only variable.
	 */
	private static void castAsP2(MainWindow mw, String name) {
		mw.pushSummonOnStack(makeSummon(name, "Ice", 2, "Draw 1 card."), false, 0, 0, false, null, false);
		mw.resolveTopOfStack();   // the cast trigger, which went on the Stack above the Summon
	}

	@Test
	void aBackupSelfBreakReachesItsSubEffect() {
		MainWindow mw = new MainWindow();
		CardData summoner = new CardData(null, "Summoner", "Water", 2, 0, "Backup", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(SUMMONER_12_031C),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, SUMMONER_12_031C);
		mw.gameState.getIdentity().put(summoner, false);
		mw.placeP2CardInFirstBackupSlot(summoner);
		int handBefore = mw.gameState.getP2Hand().size();
		for (int i = 0; i < 5; i++) mw.gameState.getP2MainDeck().push(makeForward("Card " + i, "Water", 1, 1000));

		castAsP2(mw, "Shiva");
		assertNull(mw.p2BackupCards[0], "the Backup broke itself — the Monster-only lookup never found it");
		mw.resolveTopOfStack();   // "When you do so": the draw went on the Stack, above the Summon

		assertEquals(handBefore + 2, mw.gameState.getP2Hand().size(), "and the sub-effect it paid for ran");
	}

	@Test
	void aForwardSelfBreakReachesItsSubEffectToo() {
		MainWindow mw = new MainWindow();
		CardData tama = makeForwardWithText("Tama", "Water", 2, 5000,
				"When you cast a Summon, put Tama into the Break Zone. If you do so, draw 1 card.");
		placeP2Forward(mw, tama);
		int handBefore = mw.gameState.getP2Hand().size();
		mw.gameState.getP2MainDeck().push(makeForward("Top", "Water", 1, 1000));

		castAsP2(mw, "Shiva");

		assertFalse(mw.p2ForwardCards.contains(tama), "the Forward row was as unreachable as the Backup one");
		assertEquals(handBefore + 1, mw.gameState.getP2Hand().size());
	}

	@Test
	void cancelTheSummonsEffectIsItsOwnEffect() {
		assertEquals("CancelTriggeringSummon",
				ActionResolver.matchedPatternName("Cancel the Summon's effect.", null));
		assertEquals("CancelChosenTargetBare",
				ActionResolver.matchedPatternName("Cancel its effect.", null),
				"the pronominal sibling answers a selection instead, and is untouched");
	}

	@Test
	void cancellingTheTriggeringSummonHitsTheSummonOnTheStack() {
		MainWindow mw = new MainWindow();
		mw.pushSummonOnStack(makeSummon("Shiva", "Ice", 2, "Draw 1 card."), false, 0, 0, false, null, false);
		StackEntry summon = stackOf(mw).get(0);

		ActionResolver.parse("Cancel the Summon's effect.", null).accept(mw.buildGameContext(true));

		assertTrue(mw.cancelledStackEntries.contains(summon),
				"nothing is chosen — \"the Summon\" is the one this trigger sits on top of");
	}

	@Test
	void cancellingWithNoSummonOnTheStackIsHarmless() {
		MainWindow mw = new MainWindow();
		mw.buildGameContext(true).cancelTriggeringSummon();
		assertTrue(mw.cancelledStackEntries.isEmpty());
	}

	@Test
	void anAbilityOnTheStackIsNotMistakenForTheSummon() {
		MainWindow mw = new MainWindow();
		CardData watcher = makeForwardWithText("Clione", "Water", 2, 3000, EITHER_PLAYER_WATCHER);
		placeP1Forward(mw, watcher);
		mw.pushSummonOnStack(makeSummon("Shiva", "Ice", 2, "Draw 1 card."), false, 0, 0, false, null, false);

		mw.buildGameContext(true).cancelTriggeringSummon();

		assertFalse(mw.cancelledStackEntries.contains(stackOf(mw).get(1)),
				"the watcher's own trigger sits above the Summon and must not be the one cancelled");
		assertTrue(mw.cancelledStackEntries.contains(stackOf(mw).get(0)));
	}

	// =========================================================================================
	// Mystic Knight 3-048C — "If Mystic Knight receives damage from Summons or abilities, reduce
	// the damage by 5000 instead."
	//
	// The engine already read every shape of this sentence; the one thing it did not accept was
	// the preposition. Every other printing in the corpus says "by", and the two that say "from"
	// mean no different — Mystic Knight, and the ability Behemoth 4-111H grants itself.
	// =========================================================================================

	private static final String MYSTIC_KNIGHT_3_048C =
			"If Mystic Knight receives damage from Summons or abilities, reduce the damage by 5000 instead.";

	@Test
	void theDamageModifierReadsFromAsWellAsBy() {
		for (String prep : new String[]{"from", "by"}) {
			String text = "If Mystic Knight receives damage " + prep
					+ " Summons or abilities, reduce the damage by 5000 instead.";
			assertTrue(AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(text).matches(), prep);
		}
	}

	@Test
	void mysticKnightSheddsFiveThousandOfAbilityDamage() {
		MainWindow mw = new MainWindow();
		CardData mk = makeFieldAbilityCard("Mystic Knight", "Ice", "Forward", MYSTIC_KNIGHT_3_048C);
		placeP1Forward(mw, mk);
		int idx = mw.p1ForwardCards.indexOf(mk);

		assertEquals(3000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, idx, 8000, true, false));
		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, idx, 4000, true, false),
				"a reduction cannot go below zero");
	}

	@Test
	void mysticKnightStillTakesBattleDamageInFull() {
		MainWindow mw = new MainWindow();
		CardData mk = makeFieldAbilityCard("Mystic Knight", "Ice", "Forward", MYSTIC_KNIGHT_3_048C);
		placeP1Forward(mw, mk);
		int idx = mw.p1ForwardCards.indexOf(mk);

		assertEquals(8000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, idx, 8000, false, false),
				"the source clause names Summons and abilities, not combat");
	}

	// =========================================================================================
	// Chocobo 5-060C / Paladin 12-102C / Chelinka 20-049R — "If [card] forms a party, the damage
	// dealt to [that card | the Forwards forming this party] becomes 0 instead."
	//
	// The mirror image of the party shield the engine already had. That one is printed on the
	// protector and asks whether the damaged Forward is partied with it; this one asks whether
	// the printing card is in a party at all, then protects either itself or the whole party.
	// =========================================================================================

	private static final String CHOCOBO_5_060C =
			"If Chocobo forms a party, the damage dealt to Chocobo becomes 0 instead.";
	private static final String CHELINKA_20_049R =
			"If Chelinka forms a party, the damage dealt to the Forwards forming this party becomes 0 instead.";

	/** Declares {@code members} as one attacking party for P1 — which is what "forms a party" means. */
	private static void formParty(MainWindow mw, CardData... members) {
		mw.p1DeclaredAttackers.clear();
		for (CardData c : members) mw.p1DeclaredAttackers.add(c);
	}

	private static int damageTo(MainWindow mw, CardData card, int raw) {
		return mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD,
				mw.p1ForwardCards.indexOf(card), raw, true, false);
	}

	@Test
	void theTwoPartyNullifyWordingsAreToldApart() {
		Matcher self = AutoAbilityTriggers.FA_PARTY_SELF_DAMAGE_NULLIFY.matcher(CHOCOBO_5_060C);
		assertTrue(self.matches());
		assertNull(self.group("wholeparty"), "Chocobo protects only itself");
		assertEquals("Chocobo", self.group("target"));

		Matcher party = AutoAbilityTriggers.FA_PARTY_SELF_DAMAGE_NULLIFY.matcher(CHELINKA_20_049R);
		assertTrue(party.matches());
		assertNotNull(party.group("wholeparty"), "Chelinka protects everyone alongside her");
		assertEquals("Chelinka", party.group("card"));
	}

	@Test
	void chocoboTakesNothingWhileInAPartyAndEverythingAlone() {
		MainWindow mw = new MainWindow();
		CardData chocobo = makeFieldAbilityCard("Chocobo", "Wind", "Forward", CHOCOBO_5_060C);
		CardData ally    = makeForward("Vaan", "Wind", 3, 7000);
		placeP1Forward(mw, chocobo);
		placeP1Forward(mw, ally);

		assertEquals(6000, damageTo(mw, chocobo, 6000), "no party declared — no shield");

		formParty(mw, chocobo, ally);
		assertEquals(0, damageTo(mw, chocobo, 6000));
		assertEquals(6000, damageTo(mw, ally, 6000), "the shield is self-scoped, so the ally is bare");
	}

	@Test
	void aLoneAttackerIsNotAParty() {
		MainWindow mw = new MainWindow();
		CardData chocobo = makeFieldAbilityCard("Chocobo", "Wind", "Forward", CHOCOBO_5_060C);
		placeP1Forward(mw, chocobo);
		formParty(mw, chocobo);

		assertEquals(6000, damageTo(mw, chocobo, 6000), "one Forward attacking is not a party");
	}

	@Test
	void chelinkaShieldsEveryForwardInHerParty() {
		MainWindow mw = new MainWindow();
		CardData chelinka = makeFieldAbilityCard("Chelinka", "Wind", "Forward", CHELINKA_20_049R);
		CardData ally     = makeForward("Yuri", "Wind", 3, 7000);
		CardData bystander = makeForward("Vaan", "Wind", 3, 7000);
		placeP1Forward(mw, chelinka);
		placeP1Forward(mw, ally);
		placeP1Forward(mw, bystander);
		formParty(mw, chelinka, ally);

		assertEquals(0, damageTo(mw, chelinka, 6000), "her own copy is not excluded from the walk");
		assertEquals(0, damageTo(mw, ally, 6000));
		assertEquals(6000, damageTo(mw, bystander, 6000), "not in the party, not protected");
	}

	// =========================================================================================
	// Cherukiki 19-109H / Zangan 26-070H — "… can use action abilities [and special abilities]
	// with 《Dull》 in the cost as though they had Haste."
	//
	// This is one consequence of Haste lifted out on its own, not a Haste grant: a Forward under
	// it still may not attack the turn it enters. It is therefore asked as its own question at
	// the point the dull cost's summoning-sickness check runs.
	//
	// That check had no Haste exemption at all, so printed Haste did not beat summoning sickness
	// for a 《Dull》 ability either. Both are fixed by the same query.
	// =========================================================================================

	private static final String CHERUKIKI_19_109H =
			"The Category XI Forwards you control can use action abilities with 《Dull》 in the cost "
			+ "as though they had Haste.";
	private static final String ZANGAN_26_070H =
			"Zangan and the Card Name Tifa you control can use action abilities and special "
			+ "abilities with 《Dull》 in the cost as though they had Haste.";
	private static final String DULL_ABILITY = "《Dull》: Choose 1 Forward. Deal it 1000 damage.";
	private static final String DULL_SPECIAL =
			"[[s]]Final Heaven[[/]] 《S》《Dull》: Choose 1 Forward. Deal it 9000 damage.";

	/** A Forward built with a category, placed on P1's field as though it just arrived this turn. */
	private static CardData placeFreshP1(MainWindow mw, String name, String category, String text) {
		CardData c = new CardData(null, name, "Fire", 3, 7000, "Forward", false, 0, false, false,
				CardData.parseTraits(text, name), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(text), List.of(),
				CardData.parseFieldAbilities(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, category, null, text);
		placeP1Forward(mw, c);
		return c;
	}

	/** Can {@code card} use its first action ability right now, having arrived this very turn? */
	private static boolean canUseDullAbilityThisTurn(MainWindow mw, CardData card) {
		return mw.canActivateAbility(card.actionAbilities().get(0), false, CardState.ACTIVE,
				mw.gameState.getTurnNumber(), card, true);
	}

	@Test
	void printedHasteNowBeatsSummoningSicknessForADullCost() {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(GameState.Player.P1);
		CardData hasty = placeFreshP1(mw, "Hasty", null, "Haste[[br]]" + DULL_ABILITY);
		CardData plain = placeFreshP1(mw, "Plain", null, DULL_ABILITY);

		assertTrue(hasty.hasTrait(CardData.Trait.HASTE));
		assertTrue(canUseDullAbilityThisTurn(mw, hasty),
				"Haste lifts summoning sickness for 《Dull》 costs, not only for attacking");
		assertFalse(canUseDullAbilityThisTurn(mw, plain));
	}

	@Test
	void cherukikiFreesTheDullCostsOfCategoryXIOnly() {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(GameState.Player.P1);
		placeP1Forward(mw, makeFieldAbilityCard("Cherukiki", "Fire", "Forward", CHERUKIKI_19_109H));
		CardData inSet  = placeFreshP1(mw, "Kukki-Chebukki", "XI", DULL_ABILITY);
		CardData outSet = placeFreshP1(mw, "Vaan", "XII", DULL_ABILITY);

		assertTrue(canUseDullAbilityThisTurn(mw, inSet));
		assertFalse(canUseDullAbilityThisTurn(mw, outSet), "Category XII is not Category XI");
	}

	@Test
	void cherukikisPermissionIsNotHasteAndGrantsNoAttack() {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(GameState.Player.P1);
		placeP1Forward(mw, makeFieldAbilityCard("Cherukiki", "Fire", "Forward", CHERUKIKI_19_109H));
		CardData inSet = placeFreshP1(mw, "Kukki-Chebukki", "XI", DULL_ABILITY);

		assertTrue(canUseDullAbilityThisTurn(mw, inSet), "the dull cost is freed");
		assertFalse(mw.effectiveP1HasTrait(mw.p1ForwardCards.indexOf(inSet), CardData.Trait.HASTE),
				"but only that half — the Forward still has no Haste, so it cannot attack");
	}

	@Test
	void cherukikiDoesNotReachSpecialAbilities() {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(GameState.Player.P1);
		placeP1Forward(mw, makeFieldAbilityCard("Cherukiki", "Fire", "Forward", CHERUKIKI_19_109H));
		CardData tifa = placeFreshP1(mw, "Tifa", "XI", DULL_SPECIAL);
		mw.gameState.getP1Hand().add(makeForward("Tifa", "Earth", 3, 7000)); // the 《S》 discard

		assertTrue(tifa.actionAbilities().get(0).isSpecial());
		assertFalse(canUseDullAbilityThisTurn(mw, tifa),
				"Cherukiki's text names action abilities alone");
	}

	@Test
	void zanganCoversItselfAndTifaIncludingSpecialAbilities() {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(GameState.Player.P1);
		CardData zangan = placeFreshP1(mw, "Zangan", null, ZANGAN_26_070H + "[[br]]" + DULL_ABILITY);
		CardData tifa   = placeFreshP1(mw, "Tifa", null, DULL_SPECIAL);
		CardData other  = placeFreshP1(mw, "Vaan", null, DULL_ABILITY);
		mw.gameState.getP1Hand().add(makeForward("Tifa", "Earth", 3, 7000)); // the 《S》 discard

		assertTrue(canUseDullAbilityThisTurn(mw, zangan), "\"Zangan and …\" names its own copy");
		assertTrue(canUseDullAbilityThisTurn(mw, tifa),
				"and Tifa's Special Ability, which only Zangan's wording extends to");
		assertFalse(canUseDullAbilityThisTurn(mw, other), "nobody else is named");
	}

	@Test
	void theDullCostGrantIsReadOffTheGrantersOwnSide() {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(GameState.Player.P1);
		mw.placeP2CardInFirstBackupSlot(
				makeFieldAbilityCard("Cherukiki", "Fire", "Backup", CHERUKIKI_19_109H));
		CardData inSet = placeFreshP1(mw, "Kukki-Chebukki", "XI", DULL_ABILITY);

		assertFalse(canUseDullAbilityThisTurn(mw, inSet),
				"\"you control\" — the opponent's Cherukiki frees nothing of mine");
	}

	// =========================================================================================
	// White Mage 13-042C / Black Mage 13-005C: "When [name] enters the field, turn over one card
	// at a time from the top of your deck until a [Element] or [Element] card is revealed. Add it
	// to your hand. Then, shuffle the other cards revealed and return them to the bottom of your
	// deck."
	//
	// Board behaviour. Twelve cards share this text, one per element pair, across two printings
	// that differ by the word "revealed". The rule worth pinning is the miss case: turning cards
	// over is not drawing, so exhausting the deck here must not put the player at risk of decking
	// out, and an already-empty deck is a legal no-op rather than a loss.
	// =========================================================================================

	private static final String WHITE_MAGE_13_042C =
			"When White Mage enters the field, turn over one card at a time from the top of your "
			+ "deck until a Fire or Ice card is revealed. Add it to your hand. Then, shuffle the "
			+ "other cards revealed and return them to the bottom of your deck.";

	/** The 11- printing of the same ability, which omits "revealed" from the shuffle clause. */
	private static final String LILTY_11_020C =
			"When Lilty enters the field, turn over one card at a time from the top of your deck "
			+ "until an Ice or Wind card is revealed. Add it to your hand. Then, shuffle the other "
			+ "cards and return them to the bottom of your deck.";

	private static Consumer<GameContext> flipUntilElement(String text) {
		CardData card = makeAutoAbilityForward("Flipper", text);
		assertEquals(1, card.autoAbilities().size(), "one ETF trigger: " + text);
		Consumer<GameContext> effect = ActionResolver.parse(card.autoAbilities().get(0).effectText(), card);
		assertNotNull(effect, "the flip-until-element text parses");
		return effect;
	}

	@Test
	void theFlipStopsAtTheFirstMatchingElementAndTakesIt() {
		MainWindow mw = new MainWindow();
		CardData miss1 = makeForward("Wind Miss", "Wind", 2, 5000);
		CardData miss2 = makeForward("Earth Miss", "Earth", 2, 5000);
		CardData hit   = makeForward("Ice Hit", "Ice", 2, 5000);
		CardData below = makeForward("Fire Below", "Fire", 2, 5000);
		stackP1Deck(mw, miss1, miss2, hit, below);

		flipUntilElement(WHITE_MAGE_13_042C).accept(mw.buildGameContext(true));

		assertEquals(List.of(hit), mw.gameState.getP1Hand(), "the first Fire-or-Ice card is taken");
		assertEquals(3, mw.gameState.getP1MainDeck().size(), "one card left the deck");
		assertEquals(below, mw.gameState.getP1MainDeck().peekFirst(),
				"the flip stopped at the hit, so the card under it stays on top");
		assertEquals(Set.of(miss1, miss2),
				Set.copyOf(new ArrayList<>(mw.gameState.getP1MainDeck()).subList(1, 3)),
				"and the two misses went to the bottom");
	}

	@Test
	void aMultiElementCardCountsOnEitherOfItsElements() {
		MainWindow mw = new MainWindow();
		CardData multi = makeForward("Y'shtola", "Fire/Earth", 2, 5000);
		stackP1Deck(mw, multi, makeForward("Below", "Wind", 2, 5000));

		flipUntilElement(WHITE_MAGE_13_042C).accept(mw.buildGameContext(true));

		assertEquals(List.of(multi), mw.gameState.getP1Hand(),
				"Fire/Earth matches on the Fire half of \"a Fire or Ice card\"");
	}

	// The point of the whole section: a miss is not a deck-out.
	@Test
	void runningTheDeckOutRevealsEverythingAndAddsNothing() {
		MainWindow mw = new MainWindow();
		CardData miss1 = makeForward("Wind Miss", "Wind", 2, 5000);
		CardData miss2 = makeForward("Earth Miss", "Earth", 2, 5000);
		stackP1Deck(mw, miss1, miss2);

		flipUntilElement(WHITE_MAGE_13_042C).accept(mw.buildGameContext(true));

		assertTrue(mw.gameState.getP1Hand().isEmpty(), "no Fire or Ice card to add");
		assertEquals(2, mw.gameState.getP1MainDeck().size(),
				"every revealed card went back to the bottom, so the deck is whole again");
		assertFalse(mw.gameState.isP1GameOver(),
				"turning cards over is not drawing — emptying the deck this way loses nothing");
	}

	@Test
	void anEmptyDeckRevealsNothingRatherThanLosing() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP1MainDeck().clear();

		flipUntilElement(WHITE_MAGE_13_042C).accept(mw.buildGameContext(true));

		assertTrue(mw.gameState.getP1Hand().isEmpty());
		assertTrue(mw.gameState.getP1MainDeck().isEmpty());
		assertFalse(mw.gameState.isP1GameOver(),
				"0 cards left is a no-op here, not a forced draw on an empty deck");
	}

	@Test
	void theFlipResolvesOnWhicheverSideControlsIt() {
		MainWindow mw = new MainWindow();
		CardData hit = makeForward("Ice Hit", "Ice", 2, 5000);
		mw.gameState.getP2MainDeck().clear();
		mw.gameState.getP2MainDeck().addLast(makeForward("Wind Miss", "Wind", 2, 5000));
		mw.gameState.getP2MainDeck().addLast(hit);
		int p1DeckBefore = mw.gameState.getP1MainDeck().size();

		flipUntilElement(WHITE_MAGE_13_042C).accept(mw.buildGameContext(false));

		assertEquals(List.of(hit), mw.gameState.getP2Hand(), "P2's own deck is the one flipped");
		assertEquals(p1DeckBefore, mw.gameState.getP1MainDeck().size(), "P1's deck is untouched");
	}

	// The 11- and 13- printings differ only by "revealed" in the shuffle clause; both are the same
	// ability and must reach the same primitive.
	@Test
	void bothPrintingsOfTheShuffleClauseParse() {
		MainWindow mw = new MainWindow();
		CardData hit = makeForward("Wind Hit", "Wind", 2, 5000);
		stackP1Deck(mw, makeForward("Fire Miss", "Fire", 2, 5000), hit);

		flipUntilElement(LILTY_11_020C).accept(mw.buildGameContext(true));

		assertEquals(List.of(hit), mw.gameState.getP1Hand(),
				"\"shuffle the other cards\" without \"revealed\" is the same effect");
	}

	@Test
	void theFlipUntilElementTextIsNamedAndDescribed() {
		CardData whiteMage = makeAutoAbilityForward("White Mage", WHITE_MAGE_13_042C);
		String effect = whiteMage.autoAbilities().get(0).effectText();

		assertEquals("FlipUntilElementToHandRestShuffleBottom",
				ActionResolver.matchedPatternName(effect, whiteMage));
		assertEquals("FlipUntilElementToHandRestShuffleBottom",
				ActionResolver.fullDescription(effect, whiteMage));
	}

	// =========================================================================================
	// Leon 1-060H: "When Leon enters the field, your opponent may play 1 Character Card from
	// his/her hand onto the field."  Bel Dat 11-058H: "When Bel Dat enters the field, you may
	// search 1 Job Standard Unit Category FFCC Forward and add it to your hand."
	//
	// Parsing. Each was unparsed over one word: Leon for the possessive ("his/her hand", not
	// "your hand") and Bel Dat for the corpus's only "search" that omits "for". Leon needs no new
	// primitive — AutoAbility.opponentMay already flips the execution context to the opponent, so
	// "play 1 … from hand" resolves against the right player once the text matches at all.
	// =========================================================================================

	private static final String LEON_1_060H =
			"When Leon enters the field, your opponent may play 1 Character Card from his/her "
			+ "hand onto the field.";

	private static final String BEL_DAT_11_058H =
			"When Bel Dat enters the field, you may search 1 Job Standard Unit Category FFCC "
			+ "Forward and add it to your hand.";

	@Test
	void leonsEtbIsAnOpponentMayPlayFromHand() {
		CardData leon = makeAutoAbilityForward("Leon", LEON_1_060H);
		AutoAbility fa = leon.autoAbilities().get(0);

		assertEquals("enters the field", fa.trigger());
		assertTrue(fa.opponentMay(), "\"your opponent may\" — the opponent chooses, and the context "
				+ "flip that follows from it is what makes \"his/her hand\" read the right hand");
		assertFalse(fa.youMay(), "the choice is not the controller's");
		assertEquals("PlayFromHand", ActionResolver.matchedPatternName(fa.effectText(), leon));
	}

	@Test
	void leonPlaysACharacterOfAnyTypeWithNoCostLimit() {
		GameContext ctx = mock(GameContext.class);
		CardData leon = makeAutoAbilityForward("Leon", LEON_1_060H);

		ActionResolver.parse(leon.autoAbilities().get(0).effectText(), leon).accept(ctx);

		// "Character Card" is every non-Summon type, and the text caps nothing.
		verify(ctx).playCharacterFromHand(eq(true), eq(true), eq(true), eq(-1), isNull(), eq(-1),
				isNull(), isNull(), isNull(), isNull(), isNull(), eq(false), isNull(), eq(false), isNull());
	}

	// Shadow Lord is the other "from their hand" card, and it carries the filters Leon does not.
	@Test
	void shadowLordPlaysABackupOfCostTwoOrLess() {
		GameContext ctx = mock(GameContext.class);
		CardData shadowLord = makeAutoAbilityForward("Shadow Lord",
				"When Shadow Lord enters the field, your opponent may play 1 Backup of cost 2 or "
				+ "less from their hand onto the field.");

		ActionResolver.parse(shadowLord.autoAbilities().get(0).effectText(), shadowLord).accept(ctx);

		verify(ctx).playCharacterFromHand(eq(false), eq(true), eq(false), eq(2), eq("less"), eq(-1),
				isNull(), isNull(), isNull(), isNull(), isNull(), eq(false), isNull(), eq(false), isNull());
	}

	// Board behaviour, through the real trigger and the real Stack. The effect text reaches the
	// resolver (and CardProbe) as a bare "play 1 … from his/her hand", with "your opponent may"
	// lifted into the flag, so read in isolation it looks like the controller's own play. The
	// flag is what hands both the offer and the resolution to the other seat. Both hands hold
	// something playable here: a play from the controller's hand would leave a trace on P1's side.
	//
	// Placing the card fires its enters-the-field trigger; the P2 offer goes to the AI, which
	// accepts, so one entry is waiting on the Stack for P1 to pass.
	@Test
	void leonEnteringP1sFieldPlaysFromP2sHandOntoP2sField() {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(GameState.Player.P1);
		CardData leon   = makeAutoAbilityForward("Leon", LEON_1_060H);
		CardData mine   = makeForward("Mine", "Ice", 2, 5000);
		CardData theirs = makeForward("Theirs", "Earth", 2, 5000);
		mw.gameState.getP1Hand().clear();
		mw.gameState.getP1Hand().add(mine);
		mw.gameState.getP2Hand().clear();
		mw.gameState.getP2Hand().add(theirs);

		mw.placeCardInForwardZone(leon);
		assertEquals(1, mw.gameState.stackSize(), "the opponent took the offer");
		assertFalse(mw.gameState.peekStack().isP1(), "and the entry resolves on their side");
		mw.passStackPriority();

		assertEquals(List.of(theirs), mw.p2ForwardCards, "the opponent played onto their own field");
		assertTrue(mw.gameState.getP2Hand().isEmpty(), "out of their own hand");
		assertEquals(List.of(leon), mw.p1ForwardCards, "Leon's controller played nothing");
		assertEquals(List.of(mine), mw.gameState.getP1Hand());
	}

	@Test
	void shadowLordEnteringP1sFieldPlaysABackupFromP2sHand() {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(GameState.Player.P1);
		CardData shadowLord = makeAutoAbilityForward("Shadow Lord",
				"When Shadow Lord enters the field, your opponent may play 1 Backup of cost 2 or "
				+ "less from their hand onto the field.");
		CardData mine   = makePlainBackup("Mine", "Earth", 2);
		CardData theirs = makePlainBackup("Theirs", "Wind", 2);
		mw.gameState.getP1Hand().clear();
		mw.gameState.getP1Hand().add(mine);
		mw.gameState.getP2Hand().clear();
		mw.gameState.getP2Hand().add(theirs);

		mw.placeCardInForwardZone(shadowLord);
		mw.passStackPriority();

		assertEquals(theirs, mw.p2BackupCards[0], "the opponent's Backup, in the opponent's row");
		assertNull(mw.p1BackupCards[0], "nothing reached the controller's Backup row");
		assertEquals(List.of(mine), mw.gameState.getP1Hand());
	}

	// =========================================================================================
	// Black Cat 28-051R: "When Black Cat enters the field, each player may play 1 Character of
	// cost 3 or less from their hand onto the field."
	//
	// Board behaviour. The corpus's only "each player may play" — both players get the offer, on
	// their own hand and their own field. It cannot go through the single-player PlayFromHand
	// reading, which resolves for whichever side the context belongs to and would silently drop
	// the other player's half; the guard that keeps it off is what makes the two readings split.
	//
	// P1's half opens a card chooser, so the board tests below stock only P2's hand and assert
	// that the halves are independent of each other. The resolution order (turn player first) is
	// deliberately not asserted: observing it needs both halves to actually play, and that means
	// driving P1's modal chooser.
	// =========================================================================================

	private static final String BLACK_CAT_28_051R =
			"When Black Cat enters the field, each player may play 1 Character of cost 3 or less "
			+ "from their hand onto the field.";

	private static Consumer<GameContext> blackCatEtb() {
		CardData blackCat = makeAutoAbilityForward("Black Cat", BLACK_CAT_28_051R);
		Consumer<GameContext> effect =
				ActionResolver.parse(blackCat.autoAbilities().get(0).effectText(), blackCat);
		assertNotNull(effect, "\"each player may play\" has its own reading");
		return effect;
	}

	/** A board with P1 holding nothing, so only P2's half of the effect can act without a dialog. */
	private static MainWindow blackCatBoard() {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(GameState.Player.P1);
		mw.gameState.getP1Hand().clear();
		mw.effectProgress = true;
		return mw;
	}

	@Test
	void blackCatIsReadAsAnEachPlayerPlayNotASinglePlay() {
		GameContext ctx = mock(GameContext.class);
		CardData blackCat = makeAutoAbilityForward("Black Cat", BLACK_CAT_28_051R);
		String effect = blackCat.autoAbilities().get(0).effectText();

		assertEquals("EachPlayerMayPlayFromHand", ActionResolver.matchedPatternName(effect, blackCat));

		ActionResolver.parse(effect, blackCat).accept(ctx);

		// Same filters the single-player reading would produce — "Character" is every non-Summon
		// type, capped at cost 3 — but dispatched to the both-players primitive.
		verify(ctx).eachPlayerMayPlayCharacterFromHand(eq(true), eq(true), eq(true), eq(3),
				eq("less"), eq(-1), isNull(), isNull(), isNull(), isNull(), isNull(), eq(false),
				isNull(), eq(false), isNull());
		verify(ctx, never()).playCharacterFromHand(anyBoolean(), anyBoolean(), anyBoolean(), anyInt(),
				any(), anyInt(), any(), any(), any(), any(), any(), anyBoolean(), any(), anyBoolean(), any());
	}

	@Test
	void theOpponentsHalfResolvesEvenWhenTheControllerHoldsNothing() {
		MainWindow mw = blackCatBoard();
		CardData theirs = makeForward("Tonberry", "Earth", 2, 5000);
		mw.gameState.getP2Hand().add(theirs);

		blackCatEtb().accept(mw.buildGameContext(true));

		assertEquals(List.of(theirs), mw.p2ForwardCards, "P2 played onto P2's own field");
		assertTrue(mw.gameState.getP2Hand().isEmpty(), "and out of P2's own hand");
		assertTrue(mw.p1ForwardCards.isEmpty(), "P1 had nothing to play");
		assertTrue(mw.effectProgress, "one player passing is not the effect failing");
	}

	@Test
	void eachHalfIsCappedAgainstThatPlayersOwnHand() {
		MainWindow mw = blackCatBoard();
		mw.gameState.getP2Hand().add(makeForward("Bahamut", "Fire", 4, 9000));

		blackCatEtb().accept(mw.buildGameContext(true));

		assertTrue(mw.p2ForwardCards.isEmpty(), "cost 4 is over the cap of 3");
		assertEquals(1, mw.gameState.getP2Hand().size(), "so it stays in hand");
	}

	@Test
	void aBackupPlayedThisWayLandsInTheBackupRow() {
		MainWindow mw = blackCatBoard();
		CardData backup = makePlainBackup("Chocobo", "Wind", 2);
		mw.gameState.getP2Hand().add(backup);

		blackCatEtb().accept(mw.buildGameContext(true));

		assertEquals(backup, mw.p2BackupCards[0], "\"Character\" covers Backups, placed by their type");
		assertTrue(mw.p2ForwardCards.isEmpty());
	}

	@Test
	void aSummonInHandIsNeverEligible() {
		MainWindow mw = blackCatBoard();
		mw.gameState.getP2Hand().add(makeSummon("Shiva", "Ice", 2, ""));

		blackCatEtb().accept(mw.buildGameContext(true));

		assertTrue(mw.p2ForwardCards.isEmpty(), "a Summon is not a Character and is not played");
		assertEquals(1, mw.gameState.getP2Hand().size());
	}

	@Test
	void neitherPlayerPlayingFizzlesTheEffect() {
		MainWindow mw = blackCatBoard();
		mw.gameState.getP2Hand().clear();

		blackCatEtb().accept(mw.buildGameContext(true));

		assertFalse(mw.effectProgress, "both hands empty — nothing happened at all");
	}

	// The controller is not privileged here: the same board resolves the same way from either
	// side's context, because the effect names each player rather than "you" and "your opponent".
	@Test
	void theEffectReadsTheSameFromEitherControllersContext() {
		MainWindow mw = blackCatBoard();
		CardData theirs = makeForward("Tonberry", "Earth", 2, 5000);
		mw.gameState.getP2Hand().add(theirs);

		blackCatEtb().accept(mw.buildGameContext(false));

		assertEquals(List.of(theirs), mw.p2ForwardCards,
				"P2's half still plays onto P2's field when P2 controls Black Cat");
	}

	@Test
	void belDatSearchesWithoutTheWordFor() {
		GameContext ctx = mock(GameContext.class);
		CardData belDat = makeAutoAbilityForward("Bel Dat", BEL_DAT_11_058H);
		AutoAbility fa = belDat.autoAbilities().get(0);

		assertTrue(fa.youMay(), "\"you may search\" is the controller's own choice");
		assertEquals("SearchDeck", ActionResolver.matchedPatternName(fa.effectText(), belDat));

		ActionResolver.parse(fa.effectText(), belDat).accept(ctx);

		verify(ctx).searchDeckForJobInCategory(eq(true), eq(false), eq(false), eq(false), eq(-1), isNull(),
				eq("Standard Unit"), eq("FFCC"), isNull(), isNull(), isNull(),
				eq("hand"), eq(1), eq(false), isNull());
	}

	// Dropping "for" must not widen the parser onto anything else. "Research" ends in "search", so
	// the word boundary added with the optional "for" is what keeps the Chadley cards out.
	@Test
	void theSpelledOutSearchStillParsesAndResearchCountersDoNot() {
		GameContext ctx = mock(GameContext.class);
		CardData leon19 = makeAutoAbilityForward("Leon",
				"When Leon enters the field, you may search for 1 Card Name Maria and add it to your hand.");

		ActionResolver.parse(leon19.autoAbilities().get(0).effectText(), leon19).accept(ctx);
		verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), isNull(), eq("Maria"), isNull(), isNull(), isNull(), isNull(), isNull(),
				eq("hand"), eq(1), eq(false), isNull());

		CardData chadley = makeAutoAbilityForward("Chadley",
				"When Chadley enters the field, place 2 Research Counters on Chadley.");
		assertNotEquals("SearchDeck",
				ActionResolver.matchedPatternName(chadley.autoAbilities().get(0).effectText(), chadley),
				"\"Research Counters\" is not a search");
	}

	// =========================================================================================
	// "All the Forwards other than Ultimecia enter the field dull." (Ultimecia 1-152L) — the
	// both-sides twin of Maquis the Phantasm's "The opponent's Forwards enter the field dull.".
	// It names no controller, so it dulls its own controller's Forwards alongside the opponent's,
	// and it spares by Card Name rather than by instance: a second Ultimecia entering is spared too.
	// =========================================================================================

	private static final String ULTIMECIA_TEXT =
			"All the Forwards other than Ultimecia enter the field dull.[[br]] "
			+ "Time Compression 《S》《Water》《Water》《Water》: "
			+ "Freeze all the Forwards other than Ultimecia.";

	@Test
	void ultimeciaParsesAsABothSidesEnterDullWithANamedException() {
		CardData ultimecia = makeFieldAbilityCard("Ultimecia", "Water", "Forward", ULTIMECIA_TEXT);

		assertEquals("Ultimecia", ultimecia.allForwardsEnterFieldDullExcept());
		assertFalse(ultimecia.opponentForwardsEnterFieldDull(),
				"the one-sided pattern must not claim a text that names no controller");
	}

	@Test
	void ultimeciaDullsForwardsEnteringOnBothSidesOfTheField() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Ultimecia", "Water", "Forward", ULTIMECIA_TEXT));

		placeP1Forward(mw, makeForward("Ally", "Water", 3, 7000));
		mw.placeP2CardInForwardZone(makeForward("Enemy", "Fire", 3, 7000));

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(1),
				"its own controller's Forwards are not spared — the text names no side");
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0));
	}

	@Test
	void ultimeciaSparesEveryForwardSharingHerName() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Ultimecia", "Water", "Forward", ULTIMECIA_TEXT));

		// A different copy of the same printing, seated on the other side of the field.
		mw.placeP2CardInForwardZone(makeFieldAbilityCard("Ultimecia", "Water", "Forward", ULTIMECIA_TEXT));

		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0),
				"card text names cards by Card Name, so the exception covers the second copy");
	}

	@Test
	void theEnterDullLockLiftsWhenItsSourceLeavesTheField() {
		MainWindow mw = new MainWindow();
		CardData ultimecia = makeFieldAbilityCard("Ultimecia", "Water", "Forward", ULTIMECIA_TEXT);
		placeP1Forward(mw, ultimecia);
		mw.placeP2CardInForwardZone(makeForward("First", "Fire", 3, 7000));
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0));

		mw.breakP1Forward(0);

		mw.placeP2CardInForwardZone(makeForward("Second", "Fire", 3, 7000));
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(1),
				"the lock is a field ability, so it stops applying the moment its source is gone");
	}

	// =========================================================================================
	// "Forwards of cost 5 or more cannot block." (Edea 2-100H) — a board-wide block lock. Unlike
	// its self-named neighbours ("[CardName] cannot block.") it names no controller, so it bars
	// its own controller's expensive Forwards as readily as the opponent's, and unlike the
	// attacker-side cost filters it is sourced from a card that is not in the combat at all.
	// =========================================================================================

	private static final String EDEA_TEXT = "Forwards of cost 5 or more cannot block.";

	@Test
	void edeaParsesAsABoardWideCostGatedBlockLock() {
		CardData edea = makeFieldAbilityCard("Edea", "Lightning", "Backup", EDEA_TEXT);

		assertArrayEquals(new int[] { 5, 1 }, edea.costForwardsCannotBlock());
		assertFalse(CardData.parseCannotBlockAtAll(EDEA_TEXT, "Edea"),
				"the self-named pattern's lazy name group also matches this sentence, "
				+ "but the carrier check is what keeps it from claiming it");
	}

	@Test
	void edeaBarsExpensiveForwardsFromBlockingAndLeavesCheapOnesAlone() {
		MainWindow mw = new MainWindow();
		enterAttackDeclarationStep(mw, false);
		mw.p2BackupCards[0]  = makeFieldAbilityCard("Edea", "Lightning", "Backup", EDEA_TEXT);
		mw.p2BackupStates[0] = CardState.ACTIVE;
		mw.placeP2CardInForwardZone(makeForward("Attacker", "Fire", 3, 7000));

		CardData cheap     = makeForward("Cheap",     "Ice", 4, 7000);
		CardData expensive = makeForward("Expensive", "Ice", 5, 9000);
		placeP1Forward(mw, cheap);      // idx 0
		placeP1Forward(mw, expensive);  // idx 1
		openPartyBlockStep(mw);

		assertTrue(mw.isForwardBlockSelectable(0), "cost 4 is below the lock's threshold");
		assertFalse(mw.isForwardBlockSelectable(1), "cost 5 is \"5 or more\"");
	}

	@Test
	void edeaBarsItsOwnControllersForwardsToo() {
		MainWindow mw = new MainWindow();
		enterAttackDeclarationStep(mw, false);
		mw.p1BackupCards[0]  = makeFieldAbilityCard("Edea", "Lightning", "Backup", EDEA_TEXT);
		mw.p1BackupStates[0] = CardState.ACTIVE;
		mw.placeP2CardInForwardZone(makeForward("Attacker", "Fire", 3, 7000));
		placeP1Forward(mw, makeForward("Expensive", "Ice", 6, 9000));
		openPartyBlockStep(mw);

		assertFalse(mw.isForwardBlockSelectable(0),
				"the text names no side, so its controller's own Forwards are caught by it");
	}

	@Test
	void theBlockLockIsReadPerCheckRatherThanLatched() {
		MainWindow mw = new MainWindow();
		enterAttackDeclarationStep(mw, false);
		CardData edea = makeFieldAbilityCard("Edea", "Lightning", "Forward", EDEA_TEXT);
		mw.gameState.getIdentity().put(edea, false);   // owned by P2, so the break can find its side
		mw.placeP2CardInForwardZone(edea);                                   // P2 idx 0
		mw.placeP2CardInForwardZone(makeForward("Attacker", "Fire", 3, 7000)); // P2 idx 1
		placeP1Forward(mw, makeForward("Expensive", "Ice", 7, 9000));
		openPartyBlockStep(mw);
		assertFalse(mw.isForwardBlockSelectable(0));

		mw.breakP2Forward(0);

		assertTrue(mw.isForwardBlockSelectable(0),
				"the source can leave mid-Attack Phase, and the lock leaves with it");
	}

	// =========================================================================================
	// Shantotto: "If Shantotto is on the field, [it | Shantotto] gains Elements of Fire, Ice,
	// Wind, Earth, Lightning and Water." Two printings word the subject differently — 1-107L uses
	// the pronoun, the reprint Re-099L/1-107L spells the name out — and only the pronoun form was
	// being read, so the reprint granted nothing at all.
	//
	// The other half is what "gains Elements" means. It was driving CP production alone, which is
	// the narrower reading: producing CP of an Element does not make a card that Element, but
	// gaining one does. So the same list now also widens effectiveElements, where every board-aware
	// Element comparison already goes.
	// =========================================================================================

	private static final String SHANTOTTO_NAMED =
			"If Shantotto is on the field, Shantotto gains Elements of Fire, Ice, Wind, Earth, Lightning and Water.";

	@Test
	void bothShantottoPrintingsGrantTheSameSixElements() {
		List<String> six = List.of("Fire", "Ice", "Wind", "Earth", "Lightning", "Water");
		assertEquals(six, shantotto(SHANTOTTO_PRONOUN).selfGainedElements(), "the pronoun printing");
		assertEquals(six, shantotto(SHANTOTTO_NAMED).selfGainedElements(),
				"the reprint spells the name out and must read identically");
	}

	@Test
	void theElementGrantIsNameCheckedAgainstItsCarrier() {
		assertTrue(makeForwardWithText("Ajido-Marujido", "Earth", 3, 7000, SHANTOTTO_NAMED)
						.selfGainedElements().isEmpty(),
				"the sentence is about Shantotto, not about whoever quotes it");
	}

	@Test
	void shantottoCountsAsEveryElementItNames() {
		MainWindow mw = new MainWindow();
		CardData shan = shantotto(SHANTOTTO_NAMED);
		mw.placeCardInFirstBackupSlot(shan);

		assertTrue(mw.effectiveContainsElement(shan, "Earth"), "its printed Element stays");
		assertTrue(mw.effectiveContainsElement(shan, "Fire"));
		assertTrue(mw.effectiveContainsElement(shan, "Lightning"));
		assertFalse(mw.effectiveContainsElement(shan, "Light"), "the six named stop short of Light");
		assertFalse(mw.effectiveContainsElement(shan, "Dark"));
	}

	@Test
	void theGrantedElementsReachTheCpPaymentPath() {
		MainWindow mw = new MainWindow();
		CardData shan = shantotto(SHANTOTTO_NAMED);
		mw.placeCardInFirstBackupSlot(shan);

		assertTrue(mw.cpElementsOf(shan, true, null).contains("Water"),
				"dulling it for CP must offer every Element it gained, not just its printed Earth");
	}

	@Test
	void anAbilityStrippedShantottoIsBackToItsPrintedElement() {
		MainWindow mw = new MainWindow();
		CardData shan = shantotto(SHANTOTTO_NAMED);
		mw.placeCardInFirstBackupSlot(shan);
		mw.lostAbilitiesCards.add(shan);

		assertEquals(List.of("Earth"), mw.effectiveElements(shan));
		assertEquals(List.of("Earth"), mw.cpElementsOf(shan, true, null));
	}

	// =========================================================================================
	// Serah 1-045R: "If you control Card Name Snow, it cannot be chosen by your opponent's
	// abilities." The conditional twin of "The Card Name X you control cannot be chosen by …",
	// with the pronoun standing in for the card the condition names. It rides the same
	// IfControlBoost the unconditional form does, so the immunity lookup needed nothing new —
	// only a parser that recognises the wording.
	// =========================================================================================

	private static final String SERAH_SNOW_SHIELD =
			"If you control Card Name Snow, it cannot be chosen by your opponent's abilities.";

	@Test
	void serahParsesAsAConditionalNamedChoiceShield() {
		CardData serah = makeIcbCard("Serah", "Ice", "Backup", SERAH_SNOW_SHIELD);

		assertEquals(1, serah.ifControlBoosts().size());
		IfControlBoost icb = serah.ifControlBoosts().get(0);
		assertEquals("Snow", icb.targetCardName(), "\"it\" is the card the condition names");
		assertTrue(icb.cannotBeChosenByAbilities());
		assertFalse(icb.cannotBeChosenBySummons(), "the text names abilities only");
		assertTrue(icb.chosenImmunityOpponentOnly(), "\"your opponent's\" scopes it to one side");
		assertEquals(List.of("Snow"), icb.conditions().get(0).requiredCardNames());
	}

	@Test
	void snowIsShieldedFromOpposingAbilitiesButNotSummons() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Serah", "Ice", "Backup", SERAH_SNOW_SHIELD));
		placeP1Forward(mw, makeForward("Snow", "Ice", 3, 7000));
		CardData snow = mw.p1ForwardCards.get(1);

		assertTrue(mw.isProtectedFromChoice(snow, true, false, false, null),
				"an opposing ability may not choose him");
		assertFalse(mw.isProtectedFromChoice(snow, true, false, true, null),
				"a Summon still may — the text names abilities alone");
		assertFalse(mw.isProtectedFromChoice(snow, true, true, false, null),
				"and his own controller's ability may, since the grant names the opponent");
	}

	@Test
	void theShieldCoversOnlySnowAndOnlyOnSerahsSide() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Serah", "Ice", "Backup", SERAH_SNOW_SHIELD));
		placeP1Forward(mw, makeForward("Snow", "Ice", 3, 7000));
		placeP1Forward(mw, makeForward("Lightning", "Ice", 3, 7000));
		placeP2Forward(mw, makeForward("Snow", "Ice", 3, 7000));

		assertTrue(mw.icbGrantsImmunity(makeForward("Snow", "Ice", 3, 7000), true, false));
		assertFalse(mw.icbGrantsImmunity(makeForward("Lightning", "Ice", 3, 7000), true, false),
				"the grant names one card, not the board");
		assertFalse(mw.icbGrantsImmunity(makeForward("Snow", "Ice", 3, 7000), false, false),
				"\"you control\" keeps it on the granter's own side");
	}

	// =========================================================================================
	// The directly stated conditional self-shield: "If you control X, [Self] cannot be chosen by
	// your opponent's Summons or abilities." — Fran 10-060L, Yuri 11-062R and 18-049R, Adelle
	// 14-039R, Jack Garland 27-046H, Mog (VI) 4-140H and Elena B-051.
	//
	// The same rule the quoted spelling states ("… gains \"[Self] cannot be chosen …\""), written
	// as one sentence instead of as a grant of a quoted ability. Both now land on the same
	// IfControlBoost, so the immunity lookup and the condition evaluation are shared and only the
	// wording differs. Before that they did not: the sentence parsed as a one-shot consumer, which
	// a field ability never executes, and the shield was silently dropped.
	// =========================================================================================

	private static final String YURI_FFCC_SHIELD =
			"If you control 3 or more Category FFCC Characters, Yuri cannot be chosen by "
			+ "your opponent's Summons or abilities.";

	private static final String FRAN_BALTHIER_SHIELD =
			"If you control a Card Name Balthier Forward, Fran cannot be chosen by "
			+ "your opponent's Summons or abilities.";

	private static final String ELENA_TURKS_SHIELD =
			"If you control a Job Member of the Turks other than Elena, Elena cannot be chosen by "
			+ "your opponent's Summons.";

	@Test
	void aDirectlyStatedSelfShieldParsesIntoTheSameBoostTheQuotedSpellingDoes() {
		CardData yuri = makeIcbCard("Yuri", "Wind", "Forward", YURI_FFCC_SHIELD);

		assertEquals(1, yuri.ifControlBoosts().size());
		IfControlBoost icb = yuri.ifControlBoosts().get(0);
		assertEquals("Yuri", icb.targetCardName(), "the sentence names its own carrier");
		assertTrue(icb.cannotBeChosenBySummons());
		assertTrue(icb.cannotBeChosenByAbilities(), "\"Summons or abilities\" sets both halves");
		assertTrue(icb.chosenImmunityOpponentOnly(), "\"your opponent's\" scopes it to one side");
		assertEquals(3, icb.conditions().get(0).minCount());
		assertEquals("FFCC", icb.conditions().get(0).category());
	}

	@Test
	void theExclusionInTheConditionSurvivesTheDirectSpelling() {
		CardData elena = makeIcbCard("Elena", "Fire", "Forward", ELENA_TURKS_SHIELD);

		assertEquals(1, elena.ifControlBoosts().size());
		IfControlBoost icb = elena.ifControlBoosts().get(0);
		assertEquals("Elena", icb.exceptCardName(),
				"\"other than Elena\" means a second Turk, not Elena counting herself");
		assertTrue(icb.cannotBeChosenBySummons());
		assertFalse(icb.cannotBeChosenByAbilities(), "the text names Summons alone");
	}

	@Test
	void franIsShieldedOnlyWhileTheConditionHolds() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Fran", "Wind", "Forward", FRAN_BALTHIER_SHIELD));
		CardData fran = mw.p1ForwardCards.get(0);

		assertFalse(mw.isProtectedFromChoice(fran, true, false, false, null),
				"no Balthier on the field, so the condition is unmet and nothing is shielded");

		placeP1Forward(mw, makeForward("Balthier", "Wind", 3, 7000));

		assertTrue(mw.isProtectedFromChoice(fran, true, false, false, null),
				"an opposing ability may no longer choose her");
		assertTrue(mw.isProtectedFromChoice(fran, true, false, true, null),
				"nor an opposing Summon — the text names both");
		assertFalse(mw.isProtectedFromChoice(fran, true, true, false, null),
				"her own controller still may, since the grant names the opponent");
	}

	@Test
	void theConditionIsReadOnTheShieldedCardsOwnSide() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Fran", "Wind", "Forward", FRAN_BALTHIER_SHIELD));
		placeP2Forward(mw, makeForward("Balthier", "Wind", 3, 7000));
		CardData fran = mw.p1ForwardCards.get(0);

		assertFalse(mw.isProtectedFromChoice(fran, true, false, false, null),
				"\"you control\" is Fran's controller, not whoever happens to control a Balthier");
	}

	// =========================================================================================
	// The named-card state gate: "If [CardName] is [dull|active|attacking], …" — Trey 3-064H, who
	// prints one shield for each of the first two states, Knight 17-100C and Queen 21-089R.
	//
	// The gate already existed for "dull" alone and only for a "gains" consequence, which is why
	// Knight's +3000 power worked while his immunity in the sentence above it did not. Widening it
	// to the three states and letting the consequence be an immunity puts all four abilities on the
	// one IfControlBoost path.
	//
	// Attacking is read off the declared attackers rather than off dull/active: a Forward with
	// Brave attacks without dulling, so its state says nothing about whether it is attacking.
	// =========================================================================================

	private static final String TREY_ACTIVE_SHIELD =
			"If Trey is active, Trey cannot be chosen by your opponent's abilities.";

	private static final String TREY_DULL_SHIELD =
			"If Trey is dull, Trey cannot be chosen by your opponent's Summons.";

	private static final String QUEEN_ATTACKING_SHIELD =
			"If Queen is attacking, Queen gains \"If Queen is dealt damage, the damage becomes 0 "
			+ "instead.\" and \"Queen cannot be chosen by your opponent's Summons or abilities.\"";

	@Test
	void treysTwoStateGatesParseToOppositeShields() {
		CardData trey = makeIcbCard("Trey", "Wind", "Forward",
				TREY_ACTIVE_SHIELD + "[[br]]" + TREY_DULL_SHIELD);

		assertEquals(2, trey.ifControlBoosts().size(), "one boost per printed sentence");
		IfControlBoost whileActive = trey.ifControlBoosts().get(0);
		assertEquals(ControlCondition.NamedCardState.ACTIVE, whileActive.conditions().get(0).namedState());
		assertEquals("Trey", whileActive.conditions().get(0).stateCardName());
		assertTrue(whileActive.cannotBeChosenByAbilities());
		assertFalse(whileActive.cannotBeChosenBySummons());

		IfControlBoost whileDull = trey.ifControlBoosts().get(1);
		assertEquals(ControlCondition.NamedCardState.DULL, whileDull.conditions().get(0).namedState());
		assertTrue(whileDull.cannotBeChosenBySummons());
		assertFalse(whileDull.cannotBeChosenByAbilities());
	}

	@Test
	void treySwapsWhichHalfShieldsHimWhenHeDulls() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Trey", "Wind", "Forward",
				TREY_ACTIVE_SHIELD + "[[br]]" + TREY_DULL_SHIELD));
		CardData trey = mw.p1ForwardCards.get(0);

		assertTrue(mw.isProtectedFromChoice(trey, true, false, false, null),
				"active, so opposing abilities cannot choose him");
		assertFalse(mw.isProtectedFromChoice(trey, true, false, true, null),
				"but opposing Summons can");

		mw.p1ForwardStates.set(0, CardState.DULL);

		assertFalse(mw.isProtectedFromChoice(trey, true, false, false, null),
				"dull, so the ability shield is gone");
		assertTrue(mw.isProtectedFromChoice(trey, true, false, true, null),
				"and the Summon shield is on");
	}

	@Test
	void queenIsShieldedOnlyWhileSheIsInTheDeclaredAttack() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Queen", "Lightning", "Forward", QUEEN_ATTACKING_SHIELD));
		CardData queen = mw.p1ForwardCards.get(0);

		assertFalse(mw.isProtectedFromChoice(queen, true, false, false, null),
				"nothing is attacking yet");

		mw.p1DeclaredAttackers.add(queen);

		assertTrue(mw.isProtectedFromChoice(queen, true, false, false, null),
				"the quoted shield reads the same under this gate as under any other");
		assertTrue(mw.isProtectedFromChoice(queen, true, false, true, null),
				"\"Summons or abilities\" covers both halves");
		assertFalse(mw.isProtectedFromChoice(queen, true, true, false, null),
				"her own controller may still choose her");
	}

	// =========================================================================================
	// Cecil 7-135S: "If you have received 5 points of damage or more, Cecil gains +2000 power and
	// "Cecil cannot be chosen by your opponent's abilities"."
	//
	// The damage-count gate already built an IfControlBoost for the power half and threw the
	// quoted shield away; the clause now reads the same under this gate as under "If you
	// control …". Which gate a card prints decides only when the shield is live, never what it
	// covers.
	// =========================================================================================

	private static final String CECIL_DAMAGE_SHIELD =
			"If you have received 5 points of damage or more, Cecil gains +2000 power and "
			+ "\"Cecil cannot be chosen by your opponent's abilities\".";

	@Test
	void cecilKeepsBothHalvesOfTheDamageGatedGrant() {
		CardData cecil = makeIcbCard("Cecil", "Dark", "Forward", CECIL_DAMAGE_SHIELD);

		assertEquals(1, cecil.ifControlBoosts().size(), "one gate, one boost carrying both halves");
		IfControlBoost icb = cecil.ifControlBoosts().get(0);
		assertEquals(2000, icb.powerBonus());
		assertEquals(5, icb.minDamageReceived());
		assertTrue(icb.cannotBeChosenByAbilities());
		assertFalse(icb.cannotBeChosenBySummons(), "the quoted text names abilities alone");
		assertTrue(icb.chosenImmunityOpponentOnly());
	}

	@Test
	void cecilIsShieldedOnlyOnceTheFifthPointOfDamageIsIn() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Cecil", "Dark", "Forward", CECIL_DAMAGE_SHIELD));
		CardData cecil = mw.p1ForwardCards.get(0);

		for (int i = 1; i <= 4; i++)
			mw.gameState.getP1DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));
		assertFalse(mw.isProtectedFromChoice(cecil, true, false, false, null),
				"four points is not five");

		mw.gameState.getP1DamageZone().add(makeForward("Damage 5", "Fire", 1, 1000));
		assertTrue(mw.isProtectedFromChoice(cecil, true, false, false, null),
				"an opposing ability may no longer choose him");
		assertFalse(mw.isProtectedFromChoice(cecil, true, false, true, null),
				"a Summon still may");
	}

	// =========================================================================================
	// White Mage 3-136C: "If White Mage or a Forward forming a party with White Mage receives
	// damage, the damage decreases by 3000 instead."
	//
	// The reduction relative of Knight 1-165C's party shield, and it differs on both counts that
	// matter: it reduces rather than replacing with 0, so it cannot ride the nullification path;
	// and its first arm is unconditional, so White Mage is covered whether or not a party exists
	// while everyone else needs one.
	// =========================================================================================

	private static final String WHITE_MAGE_TEXT =
			"If White Mage or a Forward forming a party with White Mage receives damage, "
			+ "the damage decreases by 3000 instead.";

	@Test
	void whiteMageProtectsItselfWithNoPartyAtAll() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("White Mage", "Water", "Forward", WHITE_MAGE_TEXT));

		assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 8000, true, false),
				"the self arm carries no party condition");
	}

	@Test
	void aNeighbourIsCoveredOnlyWhileTheyAreInAPartyTogether() {
		MainWindow mw = new MainWindow();
		enterAttackDeclarationStep(mw, true);
		placeP1Forward(mw, makeFieldAbilityCard("White Mage", "Water", "Forward", WHITE_MAGE_TEXT));
		CardData ally = makeForward("Ally", "Water", 3, 9000);
		placeP1Forward(mw, ally);

		assertEquals(8000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 8000, true, false),
				"nobody is attacking, so there is no party to be forming");

		mw.p1DeclaredAttackers.add(mw.p1ForwardCards.get(0));
		mw.p1DeclaredAttackers.add(ally);

		assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 8000, true, false),
				"partied with White Mage — 3000 less");
	}

	@Test
	void aForwardAttackingAloneAlongsideWhiteMageIsNotInAPartyWithIt() {
		MainWindow mw = new MainWindow();
		enterAttackDeclarationStep(mw, true);
		placeP1Forward(mw, makeFieldAbilityCard("White Mage", "Water", "Forward", WHITE_MAGE_TEXT));
		CardData ally = makeForward("Ally", "Water", 3, 9000);
		placeP1Forward(mw, ally);
		mw.p1DeclaredAttackers.add(ally);   // attacking by itself

		assertEquals(8000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 8000, true, false),
				"one Forward attacking alone forms no party, so the second arm never opens");
	}

	@Test
	void theReductionIsNameCheckedAndSideScoped() {
		assertFalse(FieldAbilityParsingTest.isFieldAbilityRecognized(
						new FieldAbility(WHITE_MAGE_TEXT, 0),
						makeFieldAbilityCard("Black Mage", "Water", "Forward", WHITE_MAGE_TEXT), "Forward"),
				"the sentence names White Mage, so a card quoting it grants nothing");

		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("White Mage", "Water", "Forward", WHITE_MAGE_TEXT));
		placeP2Forward(mw, makeForward("Enemy", "Fire", 3, 9000));

		assertEquals(8000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 8000, true, false),
				"the protector's own side is the only one it reads");
	}

	// =========================================================================================
	// Lehftia 21-020C: "If your Fire Summon or a Fire Character you control deals damage to a
	// Forward, the damage increases by 2000 instead."
	//
	// Two arms, and the engine already had a pattern for each half — but each differed on the axis
	// this text needs. FA_ELEMENT_SUMMON_DAMAGE_BOOST says the Summon half from the receiving side
	// ("If a Forward is dealt damage by your Fire Summon"), and FA_ELEMENT_FORWARD_DAMAGE_BOOST
	// covers Forwards where this covers every Character. Iroha 8-004R prints the Character arm on
	// its own, and falls out of the same pattern.
	// =========================================================================================

	private static final String LEHFTIA_TEXT =
			"If your Fire Summon or a Fire Character you control deals damage to a Forward, "
			+ "the damage increases by 2000 instead.";
	private static final String IROHA_TEXT =
			"If a Fire Character you control deals damage to a Forward, the damage increases by 1000 instead.";

	@Test
	void bothArmsAreReadOffLehftiaAndOnlyTheCharacterArmOffIroha() {
		Matcher leh = AutoAbilityTriggers.FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST.matcher(LEHFTIA_TEXT);
		assertTrue(leh.matches());
		assertEquals("Fire", leh.group("summonelement"));
		assertEquals("Fire", AutoAbilityTriggers.characterArmElement(leh));
		assertEquals("2000", leh.group("amount"));

		Matcher iro = AutoAbilityTriggers.FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST.matcher(IROHA_TEXT);
		assertTrue(iro.matches(), "the Character arm stands alone on Iroha");
		assertNull(iro.group("summonelement"), "she names no Summon");
		assertEquals("Fire", AutoAbilityTriggers.characterArmElement(iro),
				"the arm lands in a different group without the Summon half, which is why callers "
				+ "go through characterArmElement");
	}

	@Test
	void lehftiaBoostsAFireSummonsDamage() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Lehftia", "Fire", "Forward", LEHFTIA_TEXT));
		mw.currentResolutionIsSummon  = true;
		mw.currentSummonSourceIsP1    = true;
		mw.currentSummonSource        = makeForward("Ifrit", "Fire", 3, 0);

		assertEquals(10000, mw.damageResolver.applyCasterSideElementSummonDamageBoosts(8000),
				"a Fire Summon of its controller's — +2000");

		mw.currentSummonSource = makeForward("Shiva", "Ice", 3, 0);
		assertEquals(8000, mw.damageResolver.applyCasterSideElementSummonDamageBoosts(8000),
				"an Ice Summon is outside the Element the arm names");
	}

	@Test
	void theCharacterArmCoversABackupsAbilityWhereTheForwardOnlyPatternWouldNot() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Lehftia", "Fire", "Forward", LEHFTIA_TEXT));
		CardData caster = new CardData(null, "Fire Backup", "Fire", 2, 0, "Backup", false, 0, false,
				false, Set.of(), 0, List.of(), null, List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1, null, null, null, "");
		mw.placeCardInFirstBackupSlot(caster);
		mw.currentAbilitySource     = caster;
		mw.currentAbilitySourceIsP1 = true;

		assertEquals(6000, mw.damageResolver.applyCasterSideElementForwardDamageBoosts(4000),
				"\"Character\" reaches a Backup's ability; the Forward-only pattern never would");
	}

	@Test
	void theCharacterArmBoostsCombatDamageFromAFireAttacker() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Lehftia", "Fire", "Forward", LEHFTIA_TEXT)); // idx 0
		placeP1Forward(mw, makeForward("Fire Ally", "Fire", 3, 7000));                        // idx 1
		placeP1Forward(mw, makeForward("Ice Ally",  "Ice",  3, 7000));                        // idx 2
		CardData target = makeForward("Target", "Wind", 3, 9000);
		placeP2Forward(mw, target);

		assertEquals(9000, mw.modifyOutgoingCombatDamage(true, 1, 7000, target),
				"a Fire attacker — +2000");
		assertEquals(7000, mw.modifyOutgoingCombatDamage(true, 2, 7000, target),
				"an Ice attacker is outside the Element the arm names");
	}

	@Test
	void theBoostReadsItsControllersSideOnly() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeFieldAbilityCard("Lehftia", "Fire", "Forward", LEHFTIA_TEXT));
		CardData attacker = makeForward("Fire Ally", "Fire", 3, 7000);
		placeP1Forward(mw, attacker);
		CardData target = makeForward("Target", "Wind", 3, 9000);
		placeP2Forward(mw, target);

		assertEquals(7000, mw.modifyOutgoingCombatDamage(true, 0, 7000, target),
				"\"you control\" scopes the boost to Lehftia's own controller");
	}

	// =========================================================================================
	// The dealing-side damage boosts, filtered by something other than an Element.
	//
	// Both boost patterns had grown an Element filter first and a second filter later, and both
	// stopped there. Angeal 22-004H filters the Forward-scoped one by Job; Chelinka 7-054L filters
	// the Character-scoped one by Category, and Rapha 13-082C and Papalymo 5-159S filter it by Card
	// Name. Every one of them is the same boost with a different way of naming who carries it.
	//
	// Each new filter is a sibling arm rather than a relaxation of the Element group: making that
	// group optional would let a Job printing match with a null Element, and an Element-scoped card
	// would then boost every Forward on the field — the trap FA_FRIENDLY_FORWARD_BATTLE_DAMAGE_BOOST
	// is kept separate to avoid. Both readers of each pattern ask one shared covers() helper, so the
	// combat path and the ability path cannot come to different answers about the same printing.
	//
	// Papalymo also prints the imperative wording ("increase the damage by") where every other
	// printing is declarative ("the damage increases by"); the tail accepts both.
	// =========================================================================================

	private static final String ANGEAL_22_004H =
			"If a Job SOLDIER Forward you control deals damage to a Forward, "
			+ "the damage increases by 2000 instead.";
	private static final String CHELINKA_7_054L =
			"If a Category FFCC Character you control deals damage to a Forward, "
			+ "the damage increases by 1000 instead.";
	private static final String RAPHA_13_082C =
			"If the Card Name Marach you control deals damage to a Forward, "
			+ "the damage increases by 1000 instead.";
	private static final String PAPALYMO_5_159S =
			"If the Card Name Yda you control deals damage to a Forward, "
			+ "increase the damage by 2000 instead.";

	@Test
	void theForwardBoostReadsAJobFilterWithNoElementPresent() {
		Matcher m = AutoAbilityTriggers.FA_ELEMENT_FORWARD_DAMAGE_BOOST.matcher(ANGEAL_22_004H);
		assertTrue(m.find());
		assertNull(m.group("element"), "Angeal's sentence names no Element");
		assertNull(m.group("category"));
		assertEquals("SOLDIER", m.group("job").trim());
		assertEquals("2000", m.group("amount"));
	}

	@Test
	void angealBoostsAJobSoldierForwardAndLeavesOtherJobsAlone() {
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(makeFieldAbilityCard("Angeal", "Fire", "Backup", ANGEAL_22_004H));
		placeP1Forward(mw, makeJobForwardWithAutos("Zack",   "Fire", 8000, "SOLDIER", ""));  // idx 0
		placeP1Forward(mw, makeJobForwardWithAutos("Cissnei", "Fire", 8000, "Turks",  ""));  // idx 1
		CardData target = makeForward("Target", "Wind", 3, 20000);
		placeP2Forward(mw, target);

		assertEquals(10000, mw.modifyOutgoingCombatDamage(true, 0, 8000, target),
				"a Job SOLDIER Forward — +2000");
		assertEquals(8000, mw.modifyOutgoingCombatDamage(true, 1, 8000, target),
				"another Job is outside the filter the sentence names");
	}

	@Test
	void angealBoostsTheAbilityDamageAJobSoldierForwardDeals() {
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(makeFieldAbilityCard("Angeal", "Fire", "Backup", ANGEAL_22_004H));
		CardData zack = makeJobForwardWithAutos("Zack", "Fire", 8000, "SOLDIER", "");
		placeP1Forward(mw, zack);
		mw.currentAbilitySource     = zack;
		mw.currentAbilitySourceIsP1 = true;

		assertEquals(6000, mw.damageResolver.applyCasterSideElementForwardDamageBoosts(4000),
				"the boost is not restricted to battle damage");
	}

	@Test
	void theCharacterArmReadsACategoryFilterAndACardNameFilter() {
		Matcher che = AutoAbilityTriggers.FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST.matcher(CHELINKA_7_054L);
		assertTrue(che.matches());
		assertNull(AutoAbilityTriggers.characterArmElement(che), "she names a Category, not an Element");
		assertEquals("FFCC", che.group("category"));

		Matcher rap = AutoAbilityTriggers.FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST.matcher(RAPHA_13_082C);
		assertTrue(rap.matches());
		assertEquals("Marach", rap.group("cardname").trim());
		assertNull(rap.group("category"));

		Matcher pap = AutoAbilityTriggers.FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST.matcher(PAPALYMO_5_159S);
		assertTrue(pap.matches(), "the imperative wording of the same boost");
		assertEquals("Yda", pap.group("cardname").trim());
		assertEquals("2000", pap.group("amount"));
	}

	private static final String GARNET_BAHAMUT_17_035R =
			"If a Job Winged Chaos you control deals damage to a Forward, "
			+ "the damage increases by 3000 instead.";

	@Test
	void theCharacterArmReadsAJobFilterThatNamesNoCardType() {
		Matcher m = AutoAbilityTriggers.FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST.matcher(GARNET_BAHAMUT_17_035R);
		assertTrue(m.matches(), "\"a Job Winged Chaos you control\" names no card type at all");
		assertEquals("Winged Chaos", m.group("job").trim(), "a job of two words");
		assertNull(AutoAbilityTriggers.characterArmElement(m));
		assertEquals("3000", m.group("amount"));
	}

	@Test
	void theJobArmRefusesAJobEndingInACardTypeSoTheForwardPatternKeepsIt() {
		// The guard that stops the two boost patterns claiming the same sentence. Without the
		// lookbehinds the lazy job group swallows "Forward" and Angeal matches here too — and both
		// readers add every match they find, so his +2000 would apply twice.
		assertFalse(AutoAbilityTriggers.FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST
				.matcher(ANGEAL_22_004H).matches(),
				"the Forward-scoped printing belongs to FA_ELEMENT_FORWARD_DAMAGE_BOOST alone");
		assertTrue(AutoAbilityTriggers.FA_ELEMENT_FORWARD_DAMAGE_BOOST
				.matcher(ANGEAL_22_004H).find(), "and it still claims it");

		assertFalse(AutoAbilityTriggers.FA_ELEMENT_FORWARD_DAMAGE_BOOST
				.matcher(GARNET_BAHAMUT_17_035R).find(),
				"and the type-less printing is not claimed by the Forward-scoped pattern");
	}

	@Test
	void garnetBahamutBoostsItsOwnJobAndNoOther() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Garnet Bahamut", "Ice", "Forward", GARNET_BAHAMUT_17_035R));
		placeP1Forward(mw, makeJobForwardWithAutos("Amber Bahamut", "Ice", 7000, "Winged Chaos", "")); // idx 1
		placeP1Forward(mw, makeJobForwardWithAutos("Shiva",         "Ice", 7000, "Ice Sprite",    "")); // idx 2
		CardData target = makeForward("Target", "Fire", 3, 30000);
		placeP2Forward(mw, target);

		assertEquals(10000, mw.modifyOutgoingCombatDamage(true, 1, 7000, target),
				"a Job Winged Chaos Character — +3000");
		assertEquals(7000, mw.modifyOutgoingCombatDamage(true, 2, 7000, target),
				"another Job is outside the filter");
	}

	@Test
	void theSummonOnlyArmCoversNoCharacterAtAll() {
		// Every Character filter group is absent on a Summon-only printing, and a Summon is not a
		// Character — so the covers() helper has to decline rather than read a null filter as "any".
		Matcher m = AutoAbilityTriggers.FA_ELEMENT_SUMMON_OR_CHARACTER_DAMAGE_BOOST.matcher(
				"If your Fire Summon deals damage to a Forward, the damage increases by 1000 instead.");
		assertTrue(m.matches());
		assertEquals("Fire", m.group("summonelement"));
		assertFalse(AutoAbilityTriggers.characterArmCovers(m, makeForward("Fire Ally", "Fire", 3, 7000),
				new MainWindow()), "the Summon arm boosts Summons, not the Characters that share its Element");
	}

	@Test
	void chelinkaBoostsCategoryFfccCombatDamageOnly() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Chelinka", "Wind", "Forward", CHELINKA_7_054L)); // idx 0
		placeP1Forward(mw, makeCategoryForward("Yuri",  "Wind", "FFCC"));                        // idx 1
		placeP1Forward(mw, makeCategoryForward("Vaan",  "Wind", "XII"));                         // idx 2
		CardData target = makeForward("Target", "Fire", 3, 20000);
		placeP2Forward(mw, target);

		assertEquals(8000, mw.modifyOutgoingCombatDamage(true, 1, 7000, target),
				"a Category FFCC Forward — +1000");
		assertEquals(7000, mw.modifyOutgoingCombatDamage(true, 2, 7000, target),
				"another Category is outside the filter");
	}

	@Test
	void chelinkaReachesABackupsAbilityBecauseSheSaysCharacter() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Chelinka", "Wind", "Forward", CHELINKA_7_054L));
		CardData caster = makeCategoryBackup("FFCC Backup", "Wind", "FFCC");
		mw.placeCardInFirstBackupSlot(caster);
		mw.currentAbilitySource     = caster;
		mw.currentAbilitySourceIsP1 = true;

		assertEquals(5000, mw.damageResolver.applyCasterSideElementForwardDamageBoosts(4000),
				"\"Character\" reaches a Backup's ability; the Forward-scoped pattern never would");
	}

	@Test
	void raphaBoostsOnlyTheCardSheNames() {
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(makeFieldAbilityCard("Rapha", "Lightning", "Backup", RAPHA_13_082C));
		placeP1Forward(mw, makeForward("Marach", "Lightning", 3, 7000));  // idx 0
		placeP1Forward(mw, makeForward("Rapha's Ally", "Lightning", 3, 7000)); // idx 1
		CardData target = makeForward("Target", "Water", 3, 20000);
		placeP2Forward(mw, target);

		assertEquals(8000, mw.modifyOutgoingCombatDamage(true, 0, 7000, target),
				"the Card Name the sentence names — +1000");
		assertEquals(7000, mw.modifyOutgoingCombatDamage(true, 1, 7000, target),
				"another card of the same Element is not that name");
	}

	@Test
	void theCategoryAndCardNameBoostsReadTheirControllersSideOnly() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeFieldAbilityCard("Chelinka", "Wind", "Forward", CHELINKA_7_054L));
		placeP1Forward(mw, makeCategoryForward("Yuri", "Wind", "FFCC"));
		CardData target = makeForward("Target", "Fire", 3, 20000);
		placeP2Forward(mw, target);

		assertEquals(7000, mw.modifyOutgoingCombatDamage(true, 0, 7000, target),
				"\"you control\" scopes the boost to Chelinka's own controller");
	}

	// =========================================================================================
	// Firion 21-099H: "If your opponent controls 4 or more dull Characters, Firion gains +5000
	// power, Brave and "Firion can attack twice in the same turn.""
	//
	// The same three-part grant Gilgamesh 18-074L prints (power + trait + quoted multi-attack
	// permission), gated on the opposing board rather than on a damage count. So it is wired the
	// way the other gated grants are: a splitter takes the condition off the front and the
	// remainder goes to the parser that already owns each half — the power sum in
	// fieldBoostContribution, the trait in FieldGrantCalculator, the permission in maxAttacksPerTurn.
	// One shared helper answers the condition, so the three cannot disagree about whether it holds.
	//
	// "Characters" spans all three opposing rows: a dull Backup counts as readily as a dull Forward.
	// =========================================================================================

	private static final String FIRION_21_099H =
			"If your opponent controls 4 or more dull Characters, Firion gains +5000 power, Brave "
			+ "and \"Firion can attack twice in the same turn.\"";

	/** Dulls the first {@code n} of P2's Forwards. */
	private static void dullP2Forwards(MainWindow mw, int n) {
		for (int i = 0; i < n; i++) mw.p2ForwardStates.set(i, CardState.DULL);
	}

	@Test
	void firionsGateSplitsOffLeavingAnOrdinarySelfGrant() {
		CardData.OppDullCharsGatedGrant gate = CardData.parseOppDullCharsGatedGrant(FIRION_21_099H);
		assertNotNull(gate);
		assertEquals(4, gate.minDullCharacters());
		assertEquals(5000, CardData.parseSelfPowerGrant(gate.remainder(), "Firion"),
				"the power half is read by the parser that already owns it");
		CardData.SelfGainsQuotedGrant q =
				CardData.parseSelfGainsQuotedGrant(gate.remainder(), "Firion");
		assertNotNull(q);
		assertEquals(2, q.maxAttacks(), "and the quoted permission by its own");
		assertTrue(q.traits().contains(CardData.Trait.BRAVE));
	}

	@Test
	void firionCountsDullCharactersAcrossEveryOpposingRow() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("A", "Fire", 3, 7000));
		placeP2Forward(mw, makeForward("B", "Fire", 3, 7000));
		dullP2Forwards(mw, 2);
		assertEquals(2, mw.opposingDullCharacterCount(true), "two dull Forwards");

		mw.placeP2CardInFirstBackupSlot(makeFieldAbilityCard("Backup", "Fire", "Backup", ""));
		mw.p2BackupStates[0] = CardState.DULL;
		assertEquals(3, mw.opposingDullCharacterCount(true), "a dull Backup is a dull Character too");

		assertEquals(0, mw.opposingDullCharacterCount(false),
				"and the count is asked of the other side's board, not this one's");
	}

	@Test
	void firionGainsAllThreeHalvesOnlyWhileTheGateIsOpen() {
		MainWindow mw = new MainWindow();
		CardData firion = makeForwardWithPowerGrant("Firion", "Lightning", 8000, FIRION_21_099H);
		placeP1Forward(mw, firion);
		for (int i = 0; i < 4; i++) placeP2Forward(mw, makeForward("Enemy" + i, "Fire", 3, 7000));

		assertEquals(8000, mw.effectiveP1ForwardPower(0), "three dull is not four");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
		assertEquals(1, mw.maxAttacksPerTurn(firion));

		dullP2Forwards(mw, 3);
		assertEquals(8000, mw.effectiveP1ForwardPower(0), "still short");

		dullP2Forwards(mw, 4);
		assertEquals(13000, mw.effectiveP1ForwardPower(0), "+5000 at the threshold");
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE), "Brave alongside it");
		assertEquals(2, mw.maxAttacksPerTurn(firion), "and the second attack");
	}

	@Test
	void firionsGrantLapsesWhenTheOpposingCharactersActivate() {
		MainWindow mw = new MainWindow();
		CardData firion = makeForwardWithPowerGrant("Firion", "Lightning", 8000, FIRION_21_099H);
		placeP1Forward(mw, firion);
		for (int i = 0; i < 4; i++) placeP2Forward(mw, makeForward("Enemy" + i, "Fire", 3, 7000));
		dullP2Forwards(mw, 4);
		assertEquals(13000, mw.effectiveP1ForwardPower(0));

		mw.p2ForwardStates.set(0, CardState.ACTIVE);

		assertEquals(8000, mw.effectiveP1ForwardPower(0), "a live condition, re-read per query");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
		assertEquals(1, mw.maxAttacksPerTurn(firion));
	}

	// =========================================================================================
	// Gentiana 11-033R: "The dull Forwards opponent controls lose their abilities."
	//
	// Not the field-ability spelling of Halicarnassus 7-119H's "all the Forwards opponent controls
	// lose their abilities until the end of the turn". That one is a one-shot: it writes every
	// opposing Forward into lostAbilitiesCards and schedules the removal for end of turn. This one
	// carries no duration and a state filter, so it cannot be written in — a Forward it covers gets
	// its abilities back the instant it activates, and there is no event to hang that on.
	//
	// So membership in lostAbilitiesCards became part stored and part derived: contains() also asks
	// whether a standing suppression covers the card. That is what lets all 121 places that consult
	// the set honour this without any of them changing. The structural test comes first and is
	// cheap — active cards and non-Forwards are answered without touching a field.
	// =========================================================================================


	@Test
	void gentianaIsAStandingSuppressionNotTheUntilEndOfTurnOne() {
		assertTrue(AutoAbilityTriggers.FA_OPP_DULL_FORWARDS_LOSE_ABILITIES
				.matcher(GENTIANA_11_033R).matches());
		assertFalse(AutoAbilityTriggers.FA_OPP_DULL_FORWARDS_LOSE_ABILITIES.matcher(
				"All the Forwards opponent controls lose their abilities until the end of the turn.")
				.matches(), "Halicarnassus 7-119H's one-shot is a different ability");
		assertTrue(AutoAbilityTriggers.FA_OPP_DULL_FORWARDS_LOSE_ABILITIES.matcher(
				"The dull Forwards opponent controls lose all abilities.").matches(),
				"\"their\" and \"all\" say the same thing");
	}

	@Test
	void gentianaSilencesOpposingForwardsExactlyWhileTheyAreDull() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Gentiana", "Ice", "Forward", GENTIANA_11_033R));
		CardData enemy = makeForward("Enemy", "Fire", 3, 7000);
		placeP2Forward(mw, enemy);

		assertFalse(mw.lostAbilitiesCards.contains(enemy), "active — it keeps its abilities");

		mw.p2ForwardStates.set(0, CardState.DULL);
		assertTrue(mw.lostAbilitiesCards.contains(enemy), "dull — silenced while it stays that way");

		mw.p2ForwardStates.set(0, CardState.ACTIVE);
		assertFalse(mw.lostAbilitiesCards.contains(enemy),
				"and it recovers the instant it activates, with no event to restore it");
	}

	@Test
	void gentianaReachesOnlyTheOpposingSide() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Gentiana", "Ice", "Forward", GENTIANA_11_033R));
		CardData ally = makeForward("Ally", "Ice", 3, 7000);
		placeP1Forward(mw, ally);
		mw.p1ForwardStates.set(1, CardState.DULL);

		assertFalse(mw.lostAbilitiesCards.contains(ally),
				"\"opponent controls\" — a dull Forward of its own controller is untouched");
	}

	@Test
	void gentianaLeavingTheFieldRestoresTheAbilities() {
		MainWindow mw = new MainWindow();
		CardData gentiana = makeFieldAbilityCard("Gentiana", "Ice", "Forward", GENTIANA_11_033R);
		placeP1Forward(mw, gentiana);
		CardData enemy = makeForward("Enemy", "Fire", 3, 7000);
		placeP2Forward(mw, enemy);
		mw.p2ForwardStates.set(0, CardState.DULL);
		assertTrue(mw.lostAbilitiesCards.contains(enemy));

		mw.p1ForwardCards.remove(gentiana);
		assertFalse(mw.lostAbilitiesCards.contains(enemy),
				"the suppression is hers, and it goes with her");
	}

	@Test
	void theExplicitlyStrippedHalfStillBehavesAsBefore() {
		// The stored half of the set is untouched by the derived one: an effect strips a card
		// regardless of its state, and removal still restores it.
		MainWindow mw = new MainWindow();
		CardData c = makeForward("Someone", "Fire", 3, 7000);
		placeP1Forward(mw, c);

		assertTrue(mw.lostAbilitiesCards.add(c));
		assertTrue(mw.lostAbilitiesCards.contains(c), "active, but explicitly stripped");
		assertTrue(mw.lostAbilitiesCards.remove(c));
		assertFalse(mw.lostAbilitiesCards.contains(c));
	}

	@Test
	void aSilencedGentianaSuppressesNothing() {
		// A card an effect has stripped prints nothing, so it cannot be the source of a standing
		// suppression either. Reading the stored half here is also what stops contains() recursing.
		MainWindow mw = new MainWindow();
		CardData gentiana = makeFieldAbilityCard("Gentiana", "Ice", "Forward", GENTIANA_11_033R);
		placeP1Forward(mw, gentiana);
		CardData enemy = makeForward("Enemy", "Fire", 3, 7000);
		placeP2Forward(mw, enemy);
		mw.p2ForwardStates.set(0, CardState.DULL);
		assertTrue(mw.lostAbilitiesCards.contains(enemy));

		mw.lostAbilitiesCards.add(gentiana);
		assertFalse(mw.lostAbilitiesCards.contains(enemy), "her own abilities are gone, this one included");
	}

	@Test
	void twoFacingGentianasDoNotSilenceEachOther() {
		// Both dull, both printing the suppression: the terminating answer, and the one the
		// stored-half check produces.
		MainWindow mw = new MainWindow();
		CardData mine   = makeFieldAbilityCard("Gentiana", "Ice", "Forward", GENTIANA_11_033R);
		CardData theirs = makeFieldAbilityCard("Gentiana", "Ice", "Forward", GENTIANA_11_033R);
		placeP1Forward(mw, mine);
		placeP2Forward(mw, theirs);
		mw.p1ForwardStates.set(0, CardState.DULL);
		mw.p2ForwardStates.set(0, CardState.DULL);

		assertTrue(mw.lostAbilitiesCards.contains(mine),  "each is a dull Forward the other opposes");
		assertTrue(mw.lostAbilitiesCards.contains(theirs), "and the query terminates");
	}

	// =========================================================================================
	// Amber Bahamut 17-036R: "If a Job Winged Chaos you control is dealt damage by a Forward,
	// reduce the damage by 2000 instead."
	//
	// The incoming mirror of Garnet Bahamut's outgoing boost, and it was reporting as parsed while
	// doing nothing at all — the worst way for an ability to be broken. FA_DAMAGE_MODIFIER, the
	// SELF-targeted pattern, claimed it with card = "a Job Winged Chaos you control", which the
	// coverage report accepted because it matches without a name check. The engine does name-check,
	// against the carrier, so "a Job Winged Chaos you control" never equalled "Amber Bahamut" and
	// the reduction never applied.
	//
	// It belongs to FA_FIELD_DAMAGE_MODIFIER, which needed two things it did not have: the
	// type-less Job filter (the sentence names no card type), and a "by a Forward" source clause —
	// a Forward's battle damage and its abilities' damage both, whichever card prints the clause.
	// =========================================================================================

	private static final String AMBER_BAHAMUT_17_036R =
			"If a Job Winged Chaos you control is dealt damage by a Forward, "
			+ "reduce the damage by 2000 instead.";

	@Test
	void amberBahamutIsReadAsAFieldWideModifierNotASelfTargetedOne() {
		Matcher m = AutoAbilityTriggers.FA_FIELD_DAMAGE_MODIFIER.matcher(AMBER_BAHAMUT_17_036R);
		assertTrue(m.matches(), "the field-wide pattern is the one that owns this sentence");
		assertEquals("Winged Chaos", AutoAbilityTriggers.fieldDamageModifierJob(m).trim());
		assertNull(m.group("job"), "the type-less arm carries it, so the typed group stays empty");
		assertEquals(" by a Forward", m.group("sourceclause"));
		assertEquals("2000", m.group("reduceby"));
	}

	@Test
	void amberBahamutReducesBattleDamageToItsJobAndNoOther() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Amber Bahamut", "Ice", "Forward", AMBER_BAHAMUT_17_036R));
		CardData ally  = makeJobForwardWithAutos("Garnet Bahamut", "Ice", 7000, "Winged Chaos", "");
		CardData other = makeJobForwardWithAutos("Shiva",          "Ice", 7000, "Ice Sprite",    "");
		placeP1Forward(mw, ally);   // idx 1
		placeP1Forward(mw, other);  // idx 2

		assertEquals(6000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 8000, false, false),
				"a Job Winged Chaos Character — battle damage reduced by 2000");
		assertEquals(8000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 2, 8000, false, false),
				"another Job is outside the filter");
	}

	@Test
	void amberBahamutReducesAForwardsAbilityDamageButNoOtherEffects() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Amber Bahamut", "Ice", "Forward", AMBER_BAHAMUT_17_036R));
		placeP1Forward(mw, makeJobForwardWithAutos("Garnet Bahamut", "Ice", 7000, "Winged Chaos", ""));
		assertOnlyAForwardsEffectIsReduced(mw, 1, 2000);
	}

	/**
	 * Deals 8000 to P1's Forward at {@code idx} from each kind of source. "Dealt damage by a Forward"
	 * takes in a Forward's abilities — 5-042C Trickster's FAQ, "This doesn't apply just for attack or
	 * block" — and neither a Summon nor a Backup's ability.
	 */
	private static void assertOnlyAForwardsEffectIsReduced(MainWindow mw, int idx, int reduction) {
		CardData forward = makeForward("Dealer", "Fire", 5, 7000);
		placeP2Forward(mw, forward);
		assertEquals(8000 - reduction, abilityDamageFrom(mw, forward, idx), "a Forward's ability");
		assertEquals(8000 - reduction, abilityDamageFrom(mw, makeForward("Spent", "Fire", 5, 7000), idx),
				"a Forward put into the Break Zone to pay for it");
		assertEquals(8000, abilityDamageFrom(mw, makePlainBackup("Backup", "Fire", 5), idx), "a Backup's ability");

		mw.currentResolutionIsSummon = true;
		mw.currentSummonSource       = makeSummon("Ifrit", "Fire", 5, "Choose 1 Forward. Deal it 8000 damage.");
		mw.currentSummonSourceIsP1   = false;
		assertEquals(8000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, idx, 8000, true, false), "a Summon");
	}

	private static int abilityDamageFrom(MainWindow mw, CardData source, int idx) {
		mw.currentAbilitySource     = source;
		mw.currentAbilitySourceIsP1 = false;
		try { return mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, idx, 8000, true, false); }
		finally { mw.currentAbilitySource = null; }
	}

	@Test
	void aShieldAgainstDamageByAForwardCoversItsAbilitiesOnTheCardItself() {
		// 6-120C Paladin, 8-086C Moogle Knight, 9-081R Azul, and 5-056H Cid Pollendina's cost floor.
		record Shield(String name, String by, int reduction) {}
		for (Shield s : List.of(new Shield("Paladin", "a Forward", 4000), new Shield("Moogle Knight", "a Forward", 3000),
				new Shield("Azul", "a Forward", 5000), new Shield("Cid Pollendina", "a Forward of cost 5 or more", 4000))) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeFieldAbilityCard(s.name(), "Earth", "Forward", "If " + s.name() + " is dealt damage by "
					+ s.by() + ", reduce the damage by " + s.reduction() + " instead."));
			assertOnlyAForwardsEffectIsReduced(mw, 0, s.reduction());
		}
	}

	@Test
	void jihlNabaatStopsABackupsDamageInBattleOrByAbility() {
		// 2-037R. The Forward hit is hers to protect along with herself.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Jihl Nabaat", "Ice", "Forward",
				"If a Forward you control is dealt damage by a Backup, the damage becomes 0 instead."));
		placeP1Forward(mw, makeForward("Ally", "Ice", 3, 7000));
		CardData backup = makePlainBackup("Backup", "Fire", 5), forward = makeForward("Dealer", "Fire", 5, 7000);
		placeBackup(mw, backup, false);
		placeP2Forward(mw, forward);
		assertEquals(0, abilityDamageFrom(mw, backup, 1), "a Backup's ability");
		assertEquals(0, abilityDamageFrom(mw, makePlainBackup("Spent", "Fire", 1), 1),
				"a Backup put into the Break Zone to pay for it");
		assertEquals(8000, abilityDamageFrom(mw, forward, 1), "a Forward's ability");
		assertEquals(8000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 8000, false, false),
				"a Forward's battle damage");
		mw.p2DeclaredAttackers.add(backup);
		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 8000, false, false),
				"a Backup attacking as a Forward");

		mw.currentResolutionIsSummon = true;
		mw.currentSummonSource       = makeSummon("Ifrit", "Fire", 5, "Choose 1 Forward. Deal it 8000 damage.");
		mw.currentSummonSourceIsP1   = false;
		assertEquals(8000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 8000, true, false), "a Summon");
	}

	@Test
	void cidPollendinaTakesACheaperForwardsAbilityDamageInFull() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Cid Pollendina", "Earth", "Forward", "If Cid Pollendina is dealt damage by "
				+ "a Forward of cost 5 or more, reduce the damage by 4000 instead."));
		CardData cheap = makeForward("Cheap", "Fire", 4, 7000);
		placeP2Forward(mw, cheap);
		assertEquals(8000, abilityDamageFrom(mw, cheap, 0));
	}

	// =========================================================================================
	// Gogo 4-127H: "If a Forward in your Break Zone has Haste, First Strike, or Brave, Gogo gains
	// those abilities."
	//
	// A self trait grant whose granted set is discovered rather than printed: the sentence lists
	// keywords to look for, and which of them Gogo actually gains depends on what is in the Break
	// Zone when the question is asked. So the parser returns candidates and FieldGrantCalculator
	// intersects them with the Break Zone, exactly where the other board-conditioned grants live.
	//
	// The list's last joint is "First Strike, or Brave" — comma AND conjunction. A separator that
	// accepts only one of the two stops the list at "First Strike" and lets the lazy name group
	// absorb "or Brave, Gogo"; the sentence still matches, and it is the carrier's name check that
	// quietly fails. Asserting the captures rather than the match is what catches that.
	// =========================================================================================

	private static final String GOGO_4_127H =
			"If a Forward in your Break Zone has Haste, First Strike, or Brave, "
			+ "Gogo gains those abilities.";

	@Test
	void gogoListsAllThreeKeywordsAndNamesHimselfAsTheCarrier() {
		assertEquals(EnumSet.of(CardData.Trait.HASTE, CardData.Trait.FIRST_STRIKE, CardData.Trait.BRAVE),
				CardData.parseBreakZoneTraitGrantCandidates(GOGO_4_127H, "Gogo"),
				"the comma-plus-conjunction joint must not truncate the list");
		assertTrue(CardData.parseBreakZoneTraitGrantCandidates(GOGO_4_127H, "Someone Else").isEmpty(),
				"the sentence names its own carrier");
	}

	@Test
	void gogoGainsOnlyTheKeywordsPresentInHisBreakZone() {
		MainWindow mw = new MainWindow();
		CardData gogo = makeFieldAbilityCard("Gogo", "Water", "Forward", GOGO_4_127H);
		placeP1Forward(mw, gogo);

		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "an empty Break Zone grants nothing");

		mw.gameState.getP1BreakZone().add(
				makeForwardWithTraits("Sabin", "Fire", 7000, Set.of(CardData.Trait.BRAVE)));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE), "Brave is there to be found");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "Haste is not");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE), "nor First Strike");

		mw.gameState.getP1BreakZone().add(
				makeForwardWithTraits("Shadow", "Wind", 7000, Set.of(CardData.Trait.HASTE)));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE),
				"a second Forward contributes its own keyword");
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE), "without displacing the first");
	}

	@Test
	void gogoIgnoresNonForwardsAndTheOpposingBreakZone() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Gogo", "Water", "Forward", GOGO_4_127H));
		// A Backup with Haste in your own Break Zone: the sentence says "a Forward".
		mw.gameState.getP1BreakZone().add(makeFieldAbilityCard("Hasty Backup", "Fire", "Backup", ""));
		mw.gameState.getP2BreakZone().add(
				makeForwardWithTraits("Enemy", "Fire", 7000, Set.of(CardData.Trait.BRAVE)));

		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE),
				"\"your Break Zone\" is one-sided");
	}

	// =========================================================================================
	// Maat 6-078R: "The Job Monk Forwards and Card Name Monk Forwards you control cannot become
	// dull by your opponent's Summons or abilities."
	//
	// Stored as a passive grant of CANNOT_BE_DULLED_BY_OPP, the trait every dulling path already
	// consults, so this printing meets the per-card quoted wording at one enforcement point.
	//
	// The two filters are ORed by emitting one grant each, exactly as Faris 21-114L's base-power
	// grant is: appliesToCard ANDs job and card-name filters, so a single grant carrying both
	// would cover only the cards satisfying the two at once — which is nearly none of them.
	// =========================================================================================

	private static final String MAAT_6_078R =
			"The Job Monk Forwards and Card Name Monk Forwards you control cannot become dull "
			+ "by your opponent's Summons or abilities.";

	@Test
	void maatEmitsOneGrantPerFilterBranch() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(MAAT_6_078R, "Forward");
		assertEquals(2, grants.size(), "job and card-name filters are ANDed, so they are ORed by splitting");
		assertEquals("Monk", grants.get(0).jobFilter());
		assertNull(grants.get(0).inclCardName());
		assertNull(grants.get(1).jobFilter());
		assertEquals("Monk", grants.get(1).inclCardName());
		for (FieldPowerGrant g : grants) {
			assertEquals(Set.of(CardData.Trait.CANNOT_BE_DULLED_BY_OPP), g.grantedTraits());
			assertEquals(0, g.powerBonus(), "a protection, not a boost");
			assertFalse(g.affectsOpponent());
		}
	}

	@Test
	void maatProtectsBothFiltersAndNobodyElse() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForwardWithPowerGrant("Maat", "Earth", 7000, MAAT_6_078R));
		placeP1Forward(mw, makeJobForwardWithAutos("Sabin", "Earth", 7000, "Monk", "")); // idx 1, by Job
		placeP1Forward(mw, makeForward("Monk", "Earth", 3, 7000));                       // idx 2, by Card Name
		placeP1Forward(mw, makeJobForwardWithAutos("Vaan", "Earth", 7000, "Sky Pirate", "")); // idx 3

		assertTrue(mw.effectiveP1HasTrait(1, CardData.Trait.CANNOT_BE_DULLED_BY_OPP), "Job Monk");
		assertTrue(mw.effectiveP1HasTrait(2, CardData.Trait.CANNOT_BE_DULLED_BY_OPP), "Card Name Monk");
		assertFalse(mw.effectiveP1HasTrait(3, CardData.Trait.CANNOT_BE_DULLED_BY_OPP),
				"neither Job Monk nor named Monk");
	}

	// =========================================================================================
	// Titan (XVI) 29-068L: "During your turn, the Backups opponent controls cannot produce CP."
	//
	// Read off the OPPOSING field, like the Haste-suppression sentences it is shaped like: whoever
	// controls the printing taxes the other player, and "during your turn" scopes it to the
	// printer's own turn — which is exactly when the taxed player would be paying at instant speed.
	// =========================================================================================

	private static final String TITAN_XVI_29_068L =
			"During your turn, the Backups opponent controls cannot produce CP.";

	@Test
	void titanSuppressesTheOpposingBackupsOnlyOnItsControllersTurn() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeFieldAbilityCard("Titan (XVI)", "Earth", "Forward", TITAN_XVI_29_068L));

		advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
		assertTrue(mw.backupCpSuppressed(true),
				"P2 controls it and holds the turn, so P1's Backups cannot produce CP");
		assertFalse(mw.backupCpSuppressed(false), "its controller's own Backups are untouched");

		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		assertFalse(mw.backupCpSuppressed(true),
				"\"during your turn\" is the printer's turn, and it is not theirs");
	}

	@Test
	void titanMasksTheBackupRowHandedToThePaymentDialogs() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeFieldAbilityCard("Titan (XVI)", "Earth", "Forward", TITAN_XVI_29_068L));
		mw.placeCardInFirstBackupSlot(makeFieldAbilityCard("Some Backup", "Fire", "Backup", ""));
		advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);

		CardData[] masked = mw.cpPayableBackupCards(true);
		for (CardData c : masked)
			assertNull(c, "every slot reads empty while the suppression holds");
		assertNotNull(mw.playerBackupCards(true)[0],
				"the live row is untouched — the Backup is still on the field for everything else");
	}

	// =========================================================================================
	// Edge 15-045H: "During each turn, if Edge is dealt damage by your opponent's Summons or
	// abilities for the first time in that turn, the damage becomes 0 instead."
	//
	// A once-per-turn replacement, so unlike its standing relatives it has to record that it fired.
	// The slot is spent only on a resolution it actually claims: battle damage, and anything
	// originating on Edge's own side, leave the shield up. Tracked identity-wise, because CardData
	// is a record and two copies of Edge would otherwise share one shield.
	// =========================================================================================

	private static final String EDGE_15_045H =
			"During each turn, if Edge is dealt damage by your opponent's Summons or abilities "
			+ "for the first time in that turn, the damage becomes 0 instead.";

	/** Puts P2 in the seat of the resolving Summon, which is what "your opponent's" asks about. */
	private static void resolveAsP2Summon(MainWindow mw) {
		mw.currentResolutionIsSummon  = true;
		mw.currentSummonSourceIsP1    = false;
		mw.currentSummonSource        = makeForward("Shiva", "Ice", 3, 0);
	}

	@Test
	void edgeZeroesTheFirstOpposingEffectDamageEachTurnAndOnlyTheFirst() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Edge", "Wind", "Forward", EDGE_15_045H));
		resolveAsP2Summon(mw);

		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 7000, true, false),
				"the first opposing Summon this turn");
		assertEquals(7000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 7000, true, false),
				"the second lands in full");
	}

	@Test
	void edgesShieldDoesNotCoverBattleDamageOrHisOwnSide() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Edge", "Wind", "Forward", EDGE_15_045H));

		assertEquals(7000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 7000, false, false),
				"battle damage is outside \"Summons or abilities\"");

		mw.currentResolutionIsSummon = true;
		mw.currentSummonSourceIsP1   = true;
		mw.currentSummonSource       = makeForward("Own Summon", "Wind", 3, 0);
		assertEquals(7000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 7000, true, false),
				"a friendly Summon is not \"your opponent's\"");

		// Neither of those spent the shield, so it is still up for the first opposing one.
		resolveAsP2Summon(mw);
		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 7000, true, false),
				"the slot was never taken by a resolution the clause does not cover");
	}

	@Test
	void edgesShieldReturnsOnTheNextTurn() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Edge", "Wind", "Forward", EDGE_15_045H));
		resolveAsP2Summon(mw);
		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 7000, true, false));

		mw.p1Turn.firstOppEffectDamageZeroedThisTurn.clear();
		mw.p2Turn.firstOppEffectDamageZeroedThisTurn.clear();

		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 7000, true, false),
				"\"during each turn\" — the shield is back");
	}

	// =========================================================================================
	// Tifa 26-076H: "If you control a Card Name Zangan, you can discard 1 card instead of 《S》
	// when paying for Tifa's special ability."
	//
	// The board-conditioned relative of the S-cost substitutions already wired (Braska 16-133S,
	// Rydia 2-094H, Duncan 8-014L). Those widen the S cost permanently and by card kind
	// ("discarding an Earth Summon"); this widens it to any card at all, but only while its
	// controller has a Zangan on the field.
	//
	// Carried as a SpecialAbilityProxy so it reaches the four places that already read one — the
	// menu gate, the payment dialog, the S-cost candidate list and its chooser title — and the
	// board condition is checked in MainWindow.effectiveSpecialAbilityProxy, which those four now
	// share. A CardData cannot see the board, so the condition cannot live on the record.
	// =========================================================================================

	private static final String TIFA_26_076H =
			"If you control a Card Name Zangan, you can discard 1 card instead of 《S》 "
			+ "when paying for Tifa's special ability.";

	@Test
	void tifasSubstitutionParsesAsAnAnyCardProxyCarryingItsBoardCondition() {
		CardData.SpecialAbilityProxy p = CardData.parseSpecialAbilityProxy(TIFA_26_076H);
		assertNotNull(p, "the 《S》 markup reaches the pattern intact");
		assertEquals("Tifa",   p.targetName());
		assertEquals("Zangan", p.requiresControlCardName());
		assertEquals("card",   p.subType(), "\"1 card\" means any card");
		assertNull(p.subCardName());
		assertNull(p.subElement());
		assertEquals("any card", p.substituteDescription(), "how the S slot's header names it");
	}

	@Test
	void theUnconditionalSubstitutionsStillParseAndCarryNoCondition() {
		// The three printings that were already wired, asserted alongside so widening the parser
		// cannot quietly change what they mean.
		CardData.SpecialAbilityProxy braska = CardData.parseSpecialAbilityProxy(
				"You may use Braska's special ability by discarding a Summon instead of "
				+ "discarding a Card Name Braska as part of the cost.");
		assertNotNull(braska);
		assertEquals("Summon", braska.subType());
		assertNull(braska.requiresControlCardName(), "no board condition on the printed form");

		CardData.SpecialAbilityProxy duncan = CardData.parseSpecialAbilityProxy(
				"You may use Duncan's special ability by discarding a Card Name Sabin instead of "
				+ "discarding a Card Name Duncan as part of the cost.");
		assertNotNull(duncan);
		assertEquals("Sabin", duncan.subCardName());
		assertNull(duncan.requiresControlCardName());
	}

	@Test
	void tifasSubstitutionIsLiveOnlyWhileAZanganIsOnTheField() {
		MainWindow mw = new MainWindow();
		CardData tifa = makeFieldAbilityCard("Tifa", "Earth", "Forward", TIFA_26_076H);
		placeP1Forward(mw, tifa);

		assertNull(mw.effectiveSpecialAbilityProxy(tifa, true),
				"no Zangan on the field — the substitution is not offered");

		placeP1Forward(mw, makeForward("Zangan", "Earth", 5, 9000));
		assertNotNull(mw.effectiveSpecialAbilityProxy(tifa, true), "with a Zangan it is");
	}

	@Test
	void aZanganInAnyRowSatisfiesTheCondition() {
		// "You control a Card Name Zangan" names a name, not a row, and Zangan is printed as a
		// Backup (1-188S) as well as a Forward (26-070H).
		MainWindow mw = new MainWindow();
		CardData tifa = makeFieldAbilityCard("Tifa", "Earth", "Forward", TIFA_26_076H);
		placeP1Forward(mw, tifa);
		mw.placeCardInFirstBackupSlot(makeFieldAbilityCard("Zangan", "Fire", "Backup", ""));

		assertNotNull(mw.effectiveSpecialAbilityProxy(tifa, true), "a Backup Zangan counts");
	}

	@Test
	void theOpponentsZanganDoesNotUnlockTifasSubstitution() {
		MainWindow mw = new MainWindow();
		CardData tifa = makeFieldAbilityCard("Tifa", "Earth", "Forward", TIFA_26_076H);
		placeP1Forward(mw, tifa);
		placeP2Forward(mw, makeForward("Zangan", "Earth", 5, 9000));

		assertNull(mw.effectiveSpecialAbilityProxy(tifa, true), "\"you control\" is one-sided");
	}

	@Test
	void withAZanganAnyHandCardCanPayTifasSCost() {
		MainWindow mw = new MainWindow();
		CardData tifa = makeFieldAbilityCard("Tifa", "Earth", "Forward", TIFA_26_076H);
		placeP1Forward(mw, tifa);
		placeP1Forward(mw, makeForward("Zangan", "Earth", 5, 9000));

		CardData.SpecialAbilityProxy p = mw.effectiveSpecialAbilityProxy(tifa, true);
		assertNotNull(p);
		assertTrue(p.meetsSubstitute(makeForward("Cloud", "Earth", 3, 7000)), "a Forward pays it");
		assertTrue(p.meetsSubstitute(makeFieldAbilityCard("Potion", "Earth", "Summon", "")),
				"and so does a Summon — the cost names a card, with no filter at all");
	}

	// =========================================================================================
	// Gippal 12-058C: "The Forwards forming a party you control gain Brave."
	//
	// The unnamed sibling of Chocobo 2-060C's "The Forwards forming a party with Chocobo gain
	// First Strike." That one names the partymate the grant flows from and requires it to be in
	// the party; this one names only whose party it must be, and Gippal himself need not be in it
	// or attacking at all.
	//
	// Carried as FieldPowerGrant.ANY_PARTY in partyWithCardName rather than as a thirtieth record
	// component: that field is read in exactly one place, so one branch there expresses the whole
	// difference where a new field would mean editing thirteen constructors for one card.
	// =========================================================================================

	private static final String GIPPAL_12_058C = "The Forwards forming a party you control gain Brave.";

	@Test
	void gippalsGrantParsesAsAPartyConditionThatNamesNoCard() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(GIPPAL_12_058C, "Forward");
		assertEquals(1, grants.size());
		FieldPowerGrant g = grants.get(0);
		assertEquals(FieldPowerGrant.ANY_PARTY, g.partyWithCardName(),
				"the party condition is present but names nobody");
		assertEquals(Set.of(CardData.Trait.BRAVE), g.grantedTraits());
		assertEquals(0, g.powerBonus(), "traits only");
		assertTrue(g.inclForwards());
		assertFalse(g.inclBackups());
	}

	@Test
	void gippalGrantsBraveOnlyWhileAPartyIsActuallyFormed() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForwardWithPowerGrant("Gippal", "Earth", 7000, GIPPAL_12_058C)); // idx 0
		placeP1Forward(mw, makeForward("Ally",      "Earth", 3, 7000));                         // idx 1
		placeP1Forward(mw, makeForward("Bystander", "Earth", 3, 7000));                         // idx 2

		assertFalse(mw.effectiveP1HasTrait(1, CardData.Trait.BRAVE),
				"no attack declared — there is no party to be forming");

		mw.p1DeclaredAttackers.add(mw.p1ForwardCards.get(1));
		assertFalse(mw.effectiveP1HasTrait(1, CardData.Trait.BRAVE),
				"one Forward attacking alone is not forming a party");

		mw.p1DeclaredAttackers.add(mw.p1ForwardCards.get(2));
		assertTrue(mw.effectiveP1HasTrait(1, CardData.Trait.BRAVE), "two attackers make a party");
		assertTrue(mw.effectiveP1HasTrait(2, CardData.Trait.BRAVE), "and it reaches both of them");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE),
				"Gippal is not attacking, so he is not one of the Forwards forming the party");
	}

	@Test
	void gippalNeedNotBeInThePartyForTheGrantToApply() {
		// The axis that separates this from Chocobo 2-060C's named form, where the grant flows from
		// one named partymate and dies if that card is not in the party.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForwardWithPowerGrant("Gippal", "Earth", 7000, GIPPAL_12_058C));
		placeP1Forward(mw, makeForward("Ally One", "Earth", 3, 7000));
		placeP1Forward(mw, makeForward("Ally Two", "Earth", 3, 7000));
		mw.p1DeclaredAttackers.add(mw.p1ForwardCards.get(1));
		mw.p1DeclaredAttackers.add(mw.p1ForwardCards.get(2));

		assertTrue(mw.effectiveP1HasTrait(1, CardData.Trait.BRAVE),
				"the grant asks about the target's party, not the source's");
	}

	@Test
	void gippalDoesNotReachTheOpposingSidesParty() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForwardWithPowerGrant("Gippal", "Earth", 7000, GIPPAL_12_058C));
		placeP2Forward(mw, makeForward("Enemy One", "Fire", 3, 7000));
		placeP2Forward(mw, makeForward("Enemy Two", "Fire", 3, 7000));
		mw.p2DeclaredAttackers.add(mw.p2ForwardCards.get(0));
		mw.p2DeclaredAttackers.add(mw.p2ForwardCards.get(1));

		assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE), "\"you control\" is one-sided");
	}

	// =========================================================================================
	// Sophie 16-076R: "If Sophie deals damage to a Forward due to an ability, double the damage
	// instead."
	//
	// The doubling itself was already live — GameContextImpl.applyOutgoingFieldAbilityMult reads
	// this pattern on every ability damage the carrier deals to a Forward. What was missing was the
	// coverage report's row for it, so the card read as unwired. These tests pin the behaviour the
	// row now claims, including the name check that stops it applying to anyone else's ability.
	// =========================================================================================

	private static final String SOPHIE_16_076R =
			"If Sophie deals damage to a Forward due to an ability, double the damage instead.";

	@Test
	void sophieDoublesTheAbilityDamageSheDealsToAForward() {
		MainWindow mw = new MainWindow();
		CardData sophie = makeFieldAbilityCard("Sophie", "Earth", "Forward", SOPHIE_16_076R);
		placeP1Forward(mw, sophie);
		placeP2Forward(mw, makeForward("Target", "Fire", 3, 20000));
		mw.currentAbilitySource     = sophie;
		mw.currentAbilitySourceIsP1 = true;

		mw.buildGameContext(true).damageP2Forward(0, 4000);

		assertEquals(8000, (int) mw.p2ForwardDamage.get(0), "4000 doubled");
	}

	@Test
	void sophiesDoublerDoesNotApplyToAnotherCardsAbility() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Sophie", "Earth", "Forward", SOPHIE_16_076R));
		CardData other = makeForward("Someone Else", "Earth", 3, 7000);
		placeP1Forward(mw, other);
		placeP2Forward(mw, makeForward("Target", "Fire", 3, 20000));
		mw.currentAbilitySource     = other;
		mw.currentAbilitySourceIsP1 = true;

		mw.buildGameContext(true).damageP2Forward(0, 4000);

		assertEquals(4000, (int) mw.p2ForwardDamage.get(0),
				"the sentence names Sophie, and it is read off the dealing card's own abilities");
	}

	// =========================================================================================
	// Rosso 2-024R: "If Rosso receives damage, reduce the damage by half instead (numbers are
	// rounded up to units of 1000)."
	//
	// The one incoming-damage modifier whose result is a function of the amount rather than a
	// printed number, which is why its arm captures no digits. The trailing parenthetical states
	// the rounding rule the arm already implements, so it is matched and discarded — left
	// unmatched, the whole sentence failed the pattern's end anchor.
	//
	// Rounding applies to the halved figure, not the input: 5000 halves to 2500 and rounds up to
	// 3000, while 4000 halves to exactly 2000 and stays there.
	// =========================================================================================

	private static final String ROSSO_2_024H =
			"If Rosso receives damage, reduce the damage by half instead "
			+ "(numbers are rounded up to units of 1000).";

	@Test
	void theRoundingParentheticalIsMatchedRatherThanLeftToBreakTheAnchor() {
		Matcher m = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(ROSSO_2_024H);
		assertTrue(m.matches(), "the sentence ends in a parenthetical, and the pattern is end-anchored");
		assertEquals("Rosso", m.group("card").trim(), "the parenthetical must not leak into the subject");
		assertNotNull(m.group("half"));
		assertNull(m.group("reduceby"), "\"half\" is not a number the reduction arm could read");
		assertNull(m.group("sourceclause"), "unqualified — every source is halved");
	}

	@Test
	void rossoHalvesIncomingDamageRoundingUpToAWholeThousand() {
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeFieldAbilityCard("Rosso", "Fire", "Forward", ROSSO_2_024H));

		assertEquals(3000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false),
				"2500 rounds up to 3000");
		assertEquals(2000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 4000, false, false),
				"an exact half stays where it lands");
		assertEquals(4000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 7000, false, false),
				"3500 rounds up to 4000");
		assertEquals(1000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 1000, false, false),
				"500 rounds up to a whole unit rather than down to nothing");
		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 0, false, false),
				"nothing halves to nothing");
	}

	@Test
	void rossoHalvesAbilityDamageAsWellAsBattleDamage() {
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeFieldAbilityCard("Rosso", "Fire", "Forward", ROSSO_2_024H));

		assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 9000, true, false),
				"the sentence carries no source clause, so an ability is halved too");
	}

	// =========================================================================================
	// Snow 18-109C: "When Snow enters the field or attacks, reveal the top 2 cards of your deck.
	// Remove 1 Category XIII card among them from the game and return the other cards to the
	// bottom of your deck in any order. You can cast it at any time you could normally cast it
	// this turn."
	//
	// It was already reporting as parsed, which is the worst way for an ability to be broken:
	// tryParseRemoveNamedFromGame find()s a lazy name group and claimed the middle clause with
	// named = "1 Category XIII card among them", so the effect resolved to a search of the field
	// for a card by that name, found nothing, and the reveal and the cast permission never
	// happened at all. The new parser has to sit ahead of it in all three chains.
	//
	// Warrior of Light 20-004C prints the same sentence without the Category filter and falls out
	// of the same pattern.
	// =========================================================================================

	private static final String SNOW_REVEAL_TEXT =
			"reveal the top 2 cards of your deck. Remove 1 Category XIII card among them from the game "
			+ "and return the other cards to the bottom of your deck in any order. "
			+ "You can cast it at any time you could normally cast it this turn.";
	private static final String WOL_REVEAL_TEXT =
			"reveal the top 4 cards of your deck. Remove 1 card among them from the game "
			+ "and return the other cards to the bottom of your deck in any order. "
			+ "You can cast it at any time you could normally cast it this turn.";

	@Test
	void snowsRevealNoLongerLosesToTheRemoveNamedParser() {
		CardData snow = makeAutoAbilityForward("Snow",
				"When Snow enters the field or attacks, " + SNOW_REVEAL_TEXT);
		AutoAbility aa = snow.autoAbilities().get(0);

		assertEquals("RevealTopNRfgOneCastableRestBottom",
				ActionResolver.matchedPatternName(aa.effectText(), snow),
				"the general remove-a-named-card parser must not reach this text first");
		assertEquals("enters the field or attacks", aa.trigger(),
				"both halves of the trigger are already dispatched — on entry and on attack");
	}

	@Test
	void snowRevealsTwoAndRemovesOneCategoryXiiiCard() {
		GameContext ctx = mock(GameContext.class);
		CardData snow = makeAutoAbilityForward("Snow",
				"When Snow enters the field or attacks, " + SNOW_REVEAL_TEXT);

		ActionResolver.parse(snow.autoAbilities().get(0).effectText(), snow).accept(ctx);

		verify(ctx).revealTopNRemoveOneFromGameCastableThisTurnRestBottom(2, "XIII", 0);
	}

	@Test
	void warriorOfLightPrintsTheSameSentenceWithNoCategoryFilter() {
		GameContext ctx = mock(GameContext.class);
		CardData wol = makeAutoAbilityForward("Warrior of Light",
				"When Warrior of Light enters the field, " + WOL_REVEAL_TEXT);

		ActionResolver.parse(wol.autoAbilities().get(0).effectText(), wol).accept(ctx);

		verify(ctx).revealTopNRemoveOneFromGameCastableThisTurnRestBottom(4, null, 0);
	}

	// The three chains have to agree, so the description is asserted alongside the name — a guard
	// inserted into parse() alone is exactly the drift the characterization test cannot classify.
	@Test
	void allThreeChainsClaimTheRevealForTheSameParser() {
		CardData snow = makeAutoAbilityForward("Snow",
				"When Snow enters the field or attacks, " + SNOW_REVEAL_TEXT);
		String effect = snow.autoAbilities().get(0).effectText();

		assertNotNull(ActionResolver.parse(effect, snow));
		assertEquals("RevealTopNRfgOneCastableRestBottom",
				ActionResolver.matchedPatternName(effect, snow));
		assertEquals("RevealTopNRfgOneCastableRestBottom",
				ActionResolver.fullDescription(effect, snow));
	}

	// -----------------------------------------------------------------------------------------
	// The registration the effect leaves behind: the removed card is castable from the removed-
	// from-game zone until the turn ends, and an uncast one simply stops being offered — it does
	// not come back to hand or deck, it stays removed.
	// -----------------------------------------------------------------------------------------

	@Test
	void theRemovedCardIsCastableFromRfgUntilTheTurnEnds() {
		MainWindow mw = new MainWindow();
		CardData removed = makeForward("Lightning", "Ice", 3, 7000);
		mw.gameState.getIdentity().put(removed, true);
		mw.gameState.addToPermanentRfp(removed);
		mw.registerBorrowedPlayable(true, removed, new PlayableEntry(
				PlayableEntry.SourceZone.RFP, 0, false, false, false, true));

		assertTrue(mw.bzPlayableP1.containsKey(removed), "it shows up among the cards P1 may cast");
		assertEquals(PlayableEntry.SourceZone.RFP, mw.bzPlayableP1.get(removed).source());
		assertEquals(3, mw.bzPlayableP1.get(removed).effectiveCost(removed),
				"it is cast at its printed cost — the ability grants no discount");

		for (Consumer<GameContext> eot : new ArrayList<>(mw.endOfTurnEffects))
			eot.accept(mw.buildGameContext(true));

		assertFalse(mw.bzPlayableP1.containsKey(removed),
				"the permission is \"this turn\", so it lapses with the turn");
		assertTrue(mw.gameState.getP1PermanentRfp().contains(removed),
				"and the card stays removed from the game — losing the permission moves nothing");
	}

	// =========================================================================================
	// The field-ability scans that ask "which of my cards print this?" have to walk every row.
	// Three of them built the list from the Forward and Backup rows by hand, which quietly
	// exempted every Monster: Djinn 16-010H's "If a Fire Forward you control deals damage to a
	// Forward, the damage increases by 1000 instead." did nothing at all, in combat or from an
	// ability, because Djinn is a Monster and the scan never looked at its row.
	//
	// The report cannot catch this — it checks that the text matches a pattern, not that the
	// runtime scan reaches the card printing it. So these are board tests, not parse tests.
	// =========================================================================================

	private static final String DJINN_BOOST =
			"If a Fire Forward you control deals damage to a Forward, the damage increases by 1000 instead.";

	private static CardData djinn() {
		return new CardData(null, "Djinn", "Fire", 2, 7000, "Monster", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(DJINN_BOOST, "Monster"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, DJINN_BOOST);
	}

	@Test
	void aMonstersDamageBoostReachesCombatDamage() {
		MainWindow mw = new MainWindow();
		mw.p1MonsterCards.add(djinn());
		mw.p1MonsterStates.add(CardState.ACTIVE);
		placeP1Forward(mw, makeForward("Fire Ally", "Fire", 3, 7000));   // idx 0
		placeP1Forward(mw, makeForward("Ice Ally",  "Ice",  3, 7000));   // idx 1
		CardData target = makeForward("Target", "Wind", 3, 9000);
		placeP2Forward(mw, target);

		assertEquals(8000, mw.modifyOutgoingCombatDamage(true, 0, 7000, target),
				"a Monster's field ability is as live as anyone else's");
		assertEquals(7000, mw.modifyOutgoingCombatDamage(true, 1, 7000, target),
				"and it still only boosts the Element it names");
	}

	@Test
	void aMonstersDamageBoostReachesAbilityDamage() {
		MainWindow mw = new MainWindow();
		mw.p1MonsterCards.add(djinn());
		mw.p1MonsterStates.add(CardState.ACTIVE);
		CardData caster = makeForward("Fire Caster", "Fire", 3, 7000);
		placeP1Forward(mw, caster);
		mw.currentAbilitySource     = caster;
		mw.currentAbilitySourceIsP1 = true;

		assertEquals(5000, mw.damageResolver.applyCasterSideElementForwardDamageBoosts(4000));
	}

	@Test
	void theScanStillReadsTheForwardAndBackupRows() {
		// Widening to three rows must not drop the two it already had.
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(makeFieldAbilityCard("Djinn", "Fire", "Backup", DJINN_BOOST));
		placeP1Forward(mw, makeForward("Fire Ally", "Fire", 3, 7000));
		CardData target = makeForward("Target", "Wind", 3, 9000);
		placeP2Forward(mw, target);

		assertEquals(8000, mw.modifyOutgoingCombatDamage(true, 0, 7000, target));
	}

	@Test
	void aBoosterStrippedOfItsAbilitiesBoostsNothing() {
		// The scan reads the printed text, so it needs the lostAbilities check every other
		// field-ability scan makes; without it a silenced card keeps handing out its boost.
		MainWindow mw = new MainWindow();
		CardData djinn = djinn();
		mw.p1MonsterCards.add(djinn);
		mw.p1MonsterStates.add(CardState.ACTIVE);
		CardData caster = makeForward("Fire Caster", "Fire", 3, 7000);
		placeP1Forward(mw, caster);
		CardData target = makeForward("Target", "Wind", 3, 9000);
		placeP2Forward(mw, target);

		mw.lostAbilitiesCards.add(djinn);

		assertEquals(7000, mw.modifyOutgoingCombatDamage(true, 0, 7000, target),
				"combat damage is unboosted");

		mw.currentAbilitySource     = caster;
		mw.currentAbilitySourceIsP1 = true;
		assertEquals(4000, mw.damageResolver.applyCasterSideElementForwardDamageBoosts(4000),
				"and so is ability damage — the sibling scan had the same hole");
	}

	@Test
	void aBoostGrantedUntilEndOfTurnRegisters() {
		// The other half of the same question: the scans read the printed list, so a card that
		// gains the boost for the turn never handed it out. Every field-ability check a grant
		// should be able to satisfy has to go through effectiveFieldAbilities.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Fire Ally", "Fire", 3, 7000));   // idx 0, the dealer
		placeP1Forward(mw, makeForward("Granted",   "Fire", 3, 7000));   // idx 1, the booster
		CardData target = makeForward("Target", "Wind", 3, 9000);
		placeP2Forward(mw, target);

		assertEquals(7000, mw.modifyOutgoingCombatDamage(true, 0, 7000, target),
				"nothing on the board prints a boost yet");

		mw.buildGameContext(true).grantFieldAbilityUntilEndOfTurn(
				new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD), DJINN_BOOST);

		assertEquals(8000, mw.modifyOutgoingCombatDamage(true, 0, 7000, target),
				"a granted boost is as live as a printed one");

		mw.currentAbilitySource     = mw.p1ForwardCards.get(0);
		mw.currentAbilitySourceIsP1 = true;
		assertEquals(5000, mw.damageResolver.applyCasterSideElementForwardDamageBoosts(4000),
				"and the ability-damage scan reads the same view");
	}

	@Test
	void theSummonScanReadsTheSameTwoViews() {
		// The third of the three, and it had both holes. Its dealer is the resolving Summon rather
		// than a card in a field row, and it matches Caetuna's wording rather than Djinn's, so it
		// takes its own fixture — but the question it asks of the board is the same one.
		MainWindow mw = new MainWindow();
		CardData booster = makeForward("Booster", "Fire", 3, 7000);
		placeP1Forward(mw, booster);
		mw.currentResolutionIsSummon = true;
		mw.currentSummonSource       = makeFieldAbilityCard("Ifrit", "Fire", "Summon", "");
		mw.currentSummonSourceIsP1   = true;

		assertEquals(7000, mw.damageResolver.applyCasterSideElementSummonDamageBoosts(7000),
				"nothing on the board prints the boost yet");

		mw.buildGameContext(true).grantFieldAbilityUntilEndOfTurn(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD), CAETUNA_6_010H);
		assertEquals(8000, mw.damageResolver.applyCasterSideElementSummonDamageBoosts(7000),
				"a boost granted for the turn registers");

		mw.lostAbilitiesCards.add(booster);
		assertEquals(7000, mw.damageResolver.applyCasterSideElementSummonDamageBoosts(7000),
				"and silencing the booster takes the granted text with it — the check sits ahead of "
				+ "the view, so it drops everything the card would have printed");
	}

	// =========================================================================================
	// Helena Leonis 22-052H prints Snow 18-109C's reveal with two differences: her two-card
	// reveal leaves exactly one card over, so she says "put the other" and skips "in any order"
	// (with one card there is no order to choose), and she discounts the removed card by 2.
	//
	// She was the printing left behind when Snow's parser went in — still claimed by
	// tryParseRemoveNamedFromGame off her middle clause.
	// =========================================================================================

	private static final String HELENA_TEXT =
			"Reveal the top 2 cards of your deck. Remove 1 card among them from the game and put the "
			+ "other to the bottom of your deck. You can cast it at any time you could normally cast "
			+ "it this turn. The cost required to cast it is reduced by 2. "
			+ "You can only use this ability during your turn and only once per turn.";

	@Test
	void helenasSingularRestClauseAndDiscountParseAsTheSameEffect() {
		GameContext ctx = mock(GameContext.class);
		CardData helena = makeFieldAbilityCard("Helena Leonis", "Wind", "Forward", HELENA_TEXT);

		assertEquals("RevealTopNRfgOneCastableRestBottom",
				ActionResolver.matchedPatternName(HELENA_TEXT, helena),
				"the general remove-a-named-card parser must not reach this text first");

		ActionResolver.parse(HELENA_TEXT, helena).accept(ctx);
		verify(ctx).revealTopNRemoveOneFromGameCastableThisTurnRestBottom(2, null, 2);
	}

	@Test
	void theTrailingRestrictionSentenceDoesNotDefeatTheEndAnchor() {
		// The restriction is captured as a flag on the ability and gated at activation, so the
		// parser matches the stripped text. Without that the end anchor fails and the whole
		// ability falls through to the parser it was taken from.
		CardData helena = makeFieldAbilityCard("Helena Leonis", "Wind", "Forward", HELENA_TEXT);
		assertNotNull(ActionResolver.parse(HELENA_TEXT, helena));
		assertTrue(HELENA_TEXT.contains("You can only use this ability"),
				"this test is worthless if the restriction ever leaves the printed text");
	}

	@Test
	void theDiscountRidesThroughToTheCastCost() {
		MainWindow mw = new MainWindow();
		CardData removed = makeForward("Bahamut", "Wind", 5, 9000);
		mw.gameState.getIdentity().put(removed, true);
		mw.gameState.addToPermanentRfp(removed);
		mw.registerBorrowedPlayable(true, removed, new PlayableEntry(
				PlayableEntry.SourceZone.RFP, 2, false, false, false, true));

		assertEquals(3, mw.bzPlayableP1.get(removed).effectiveCost(removed),
				"cost 5 less Helena's 2");
	}

	// =========================================================================================
	// Nox Suzaku 15-130H: "You can only play Nox Suzaku if a Forward you controlled has been put
	// from the field into the Break Zone this turn."
	//
	// A cast-time restriction rather than a field ability, so it joins CastRestriction and drops
	// out of the field-ability report the way the other static properties there do. The board
	// condition was already tracked — PlayerTurnState.forwardPutToBZThisTurn is what the
	// ability-level "You can only use this ability if …" printings read, and this is that same
	// condition moved to the cast.
	// =========================================================================================

	private static final String NOX_SUZAKU_RESTRICTION =
			"You can only play Nox Suzaku if a Forward you controlled has been put from the field "
			+ "into the Break Zone this turn.";

	@Test
	void noxSuzakuParsesAsACastRestrictionNotAFieldAbility() {
		CardData nox = makeFieldAbilityCard("Nox Suzaku", "Fire", "Forward", NOX_SUZAKU_RESTRICTION);

		CastRestriction cr = nox.castRestriction();
		assertNotNull(cr, "the sentence is a restriction, not a passive");
		assertTrue(cr.requiresForwardPutToBZThisTurn());
		assertTrue(nox.fieldAbilities().isEmpty(),
				"read as a static property, so it does not also show up as a field ability");
	}

	@Test
	void noxSuzakuCannotBePlayedUntilAForwardHasBeenLost() {
		MainWindow mw = new MainWindow();
		CardData nox = makeFieldAbilityCard("Nox Suzaku", "Fire", "Forward", NOX_SUZAKU_RESTRICTION);

		assertFalse(mw.costs.castRestrictionMet(nox, true),
				"nothing has been put into the Break Zone this turn");

		mw.p1Turn.forwardPutToBZThisTurn = true;

		assertTrue(mw.costs.castRestrictionMet(nox, true));
	}

	@Test
	void theRestrictionIsReadFromTheCastersOwnSide() {
		MainWindow mw = new MainWindow();
		CardData nox = makeFieldAbilityCard("Nox Suzaku", "Fire", "Forward", NOX_SUZAKU_RESTRICTION);
		mw.p1Turn.forwardPutToBZThisTurn = true;

		assertTrue(mw.costs.castRestrictionMet(nox, true));
		assertFalse(mw.costs.castRestrictionMet(nox, false),
				"P2 losing nothing this turn is P2's problem, whatever P1 lost");
	}

	// =========================================================================================
	// Kefka 4-080L: "You can put a total of 3 Forwards or Monsters you control into the Break
	// Zone to play Kefka from your hand onto the field."
	//
	// An alternate cast cost of a kind the engine had not seen: it carries no "(instead of paying
	// the CP cost)" marker and leaves no CP to pay, because "to play Kefka from your hand onto the
	// field" already says what the payment buys. So it replaces the cost outright rather than
	// reducing it, and reports separately from altCpElements.
	//
	// "a total of" is the load-bearing phrase — three cards across the two rows in any mix, not
	// three of each.
	// =========================================================================================


	@Test
	void kefkaParsesAsAPooledPutToBreakZoneCost() {
		CardData.AltPutToBzCost cost = kefka().altPutToBzCost();

		assertNotNull(cost);
		assertEquals(3, cost.count(), "\"a total of 3\" is one pooled count");
		assertTrue(cost.inclForwards());
		assertTrue(cost.inclMonsters());
		assertFalse(cost.inclBackups(), "the text names Forwards and Monsters, not Backups");
	}

	@Test
	void theAlternateCostIsNotAlsoReadAsAFieldAbility() {
		CardData k = kefka();
		assertTrue(k.fieldAbilities().isEmpty(),
				"an alternate cost is a cast-time property, like its neighbours in that family");
		assertEquals(0, k.altCpCost(), "it leaves no CP to pay — it buys the play outright");
		assertEquals(0, k.altCrystalCost());
	}

	@Test
	void theCostPoolsAcrossTheForwardAndMonsterRows() {
		MainWindow mw = new MainWindow();
		CardData k = kefka();

		assertFalse(mw.costs.canAffordAltCost(k, -1), "an empty board pays nothing");

		placeP1Forward(mw, makeForward("A", "Fire", 2, 5000));
		placeP1Forward(mw, makeForward("B", "Fire", 2, 5000));
		assertFalse(mw.costs.canAffordAltCost(k, -1), "two is short of three");

		// The third comes from the Monster row — "a total of" is what lets the rows combine.
		mw.p1MonsterCards.add(makeForward("C", "Fire", 2, 5000));
		mw.p1MonsterStates.add(CardState.ACTIVE);

		assertEquals(3, mw.altPutToBzCandidates(k.altPutToBzCost(), true).size());
		assertTrue(mw.costs.canAffordAltCost(k, -1), "three across both rows pays it");
	}

	@Test
	void theCandidateListReadsTheCastersOwnSide() {
		MainWindow mw = new MainWindow();
		CardData k = kefka();
		for (int i = 0; i < 3; i++) placeP2Forward(mw, makeForward("Enemy " + i, "Fire", 2, 5000));

		assertTrue(mw.altPutToBzCandidates(k.altPutToBzCost(), true).isEmpty(),
				"the opponent's Forwards are not yours to hand over");
		assertEquals(3, mw.altPutToBzCandidates(k.altPutToBzCost(), false).size());
		assertFalse(mw.costs.canAffordAltCost(k, -1));
	}

	// -----------------------------------------------------------------------------------------
	// Paying the cost is a *put*, not a break. The two share a destination and nothing else that
	// matters: the card leaves the field either way, so everything watching for that still fires,
	// but only a break answers "was a Forward broken this turn" — which several cards read as a
	// cost reduction or a cast condition, and which handing a card over must not hand out.
	// -----------------------------------------------------------------------------------------

	@Test
	void payingTheCostIsAPutAndNotABreak() {
		MainWindow mw = new MainWindow();
		CardData paid = makeForward("Paid", "Fire", 2, 5000);
		placeP1Forward(mw, paid);

		mw.putP1ForwardIntoBreakZone(0);

		assertTrue(mw.p1ForwardCards.isEmpty(), "it left the field");
		assertTrue(mw.gameState.getP1BreakZone().contains(paid), "and it is in the Break Zone");
		assertTrue(mw.p1Turn.forwardPutToBZThisTurn,
				"\"put from the field into the Break Zone this turn\" is worded to cover this route "
				+ "(Nox Suzaku 15-130H)");

		assertTrue(mw.p1Turn.characterPutFromFieldToBzThisTurn(c -> c == paid),
				"and so is \"a Fire Character you controlled has been put from the field into the "
				+ "Break Zone\" (Nyx 23-127R's spelling)");

		assertFalse(mw.p2Turn.turnOpponentFwdBroken, "but P2 broke nothing");
	}

	@Test
	void breakingTheSameForwardStillRecordsTheBreak() {
		// The contrast that gives the test above its meaning: the guard splits the two paths, it
		// does not disable the trackers.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Broken", "Fire", 2, 5000));

		mw.breakP1Forward(0);

		assertTrue(mw.p2Turn.turnOpponentFwdBroken);
		assertTrue(mw.p1Turn.forwardPutToBZThisTurn, "a break is also a departure to the Break Zone");
	}

	// The two other routes that print "put … into the Break Zone": an action ability's cost (27-117R
	// Onion Knight's "Put Onion Knight into the Break Zone:") and forceTargetToBreakZone, the effect
	// behind "Put it into the Break Zone" (12-107R Lunafreya). Both used to break, so each read as a
	// Forward broken this turn, and the effect let "cannot be broken" refuse the put.

	@Test
	void anAbilityCostThatPutsAForwardIntoTheBreakZoneIsNotABreak() {
		MainWindow mw = new MainWindow();
		CardData payer = makeForwardWithText("Payer", "Fire", 2, 5000, "Put Payer into the Break Zone: Draw 1 card.");
		placeP2Forward(mw, payer);

		assertTrue(mw.autoAbilityTriggers.executeP2AbilityActivation(payer.actionAbilities().get(0), payer,
				() -> {}, new ArrayList<>(), new ArrayList<>(), 0));

		assertTrue(mw.gameState.getP2BreakZone().contains(payer), "the cost was paid");
		assertFalse(mw.p1Turn.turnOpponentFwdBroken, "P1's opponent broke nothing");
	}

	@Test
	void puttingAForwardIntoTheBreakZoneByEffectIsNotABreakAndIgnoresCannotBeBroken() {
		MainWindow mw = new MainWindow();
		CardData sturdy = makeForwardWithTraits("Sturdy", "Earth", 7000, Set.of(CardData.Trait.CANNOT_BE_BROKEN));
		placeP1Forward(mw, sturdy);

		mw.buildGameContext(false).forceTargetToBreakZone(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));

		assertTrue(mw.gameState.getP1BreakZone().contains(sturdy), "\"cannot be broken\" does not stop a put");
		assertFalse(mw.p2Turn.turnOpponentFwdBroken);
	}

	@Test
	void cannotBePutIntoTheBreakZoneByTheOpponentStillStopsTheirPut() {
		MainWindow mw = new MainWindow();
		CardData warded = makeForwardWithText("Warded", "Earth", 3, 7000,
				"Warded cannot be put into the Break Zone by your opponent's Summons or abilities.");
		placeP1Forward(mw, warded);
		ForwardTarget slot = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);

		mw.buildGameContext(false).forceTargetToBreakZone(slot);
		assertTrue(mw.p1ForwardCards.contains(warded), "the opponent's effect");
		mw.buildGameContext(true).forceTargetToBreakZone(slot);
		assertTrue(mw.gameState.getP1BreakZone().contains(warded), "its own controller's");
	}

	@Test
	void warriorOfLightParsesAsANoCrystalPowerLoss() {
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(WARRIOR_OF_LIGHT_TEXT, "Forward");
		assertEquals(1, boosts.size());
		IfControlBoost icb = boosts.get(0);
		assertEquals("Warrior of Light", icb.targetCardName());
		assertEquals(-20000, icb.powerBonus());
		assertEquals("crystals=0", icb.conditions().get(0).toString());
	}

	@Test
	void warriorOfLightKeepsHisPowerWhileYouHaveACrystal() {
		MainWindow mw = new MainWindow();
		mw.gameState.addP1Crystals(1);
		placeP1Forward(mw, makeWarriorOfLight());

		assertEquals(20000, mw.effectiveP1ForwardPower(0));
		mw.enforceForwardBreakRuleProcess();
		assertEquals(1, mw.p1ForwardCards.size(), "he stays");
	}

	@Test
	void spendingTheLastCrystalPutsWarriorOfLightIntoTheBreakZoneWithoutBreakingHim() {
		MainWindow mw = new MainWindow();
		mw.gameState.addP1Crystals(1);
		CardData wol = makeWarriorOfLight();
		placeP1Forward(mw, wol);

		mw.playerSpendCrystals(true, 1);

		assertTrue(mw.p1ForwardCards.isEmpty(), "0 power: the rule process takes him");
		assertTrue(mw.gameState.getP1BreakZone().contains(wol));
		assertFalse(mw.p2Turn.turnOpponentFwdBroken, "a rule-process put is not a break");
	}

	@Test
	void warriorOfLightEnteringWithoutACrystalGoesStraightToTheBreakZone() {
		MainWindow mw = new MainWindow();
		CardData wol = makeWarriorOfLight();
		placeP1Forward(mw, wol);

		assertTrue(mw.p1ForwardCards.isEmpty(), "he enters at 0 power and the rule process takes him");
		assertTrue(mw.gameState.getP1BreakZone().contains(wol));
		assertFalse(mw.p2Turn.turnOpponentFwdBroken);
	}

	// -----------------------------------------------------------------------------------------
	// The CPU's Kefka. Asked only when it cannot raise the 8 CP, it hands over its three cheapest
	// Forwards or Monsters when Kefka plus the cheapest card his arrival can break is worth more,
	// in printed cost, than they are (ComputerPlayer.p2PlanAltPutToBzCost).
	// -----------------------------------------------------------------------------------------

	private static final String KEFKA_4_080L = KEFKA_ALT_COST + " [[br]] When Kefka enters the field, choose "
			+ "1 Forward or Monster opponent controls. Break it.";

	/** P2 with no CP to spend, Kefka in hand, and Forwards of {@code costs} on its field. */
	private static MainWindow p2HoldsKefkaBeside(int... costs) {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < costs.length; i++)
			placeP2Forward(mw, makeForward("Own " + i + " (cost " + costs[i] + ")", "Earth", costs[i], 5000));
		CardData kefka = makeForwardWithText("Kefka", "Earth", 8, 8000, KEFKA_4_080L);
		mw.gameState.getIdentity().put(kefka, false);
		mw.gameState.getP2Hand().add(kefka);
		return mw;
	}

	@Test
	void theCpuPlaysKefkaByHandingOverItsThreeCheapestForwards() {
		MainWindow mw = p2HoldsKefkaBeside(1, 5, 2, 2);
		CardData theirs = makeForward("Theirs", "Fire", 3, 7000);
		placeP1Forward(mw, theirs);
		List<CardData> cheapest = List.of(mw.p2ForwardCards.get(0), mw.p2ForwardCards.get(2), mw.p2ForwardCards.get(3));
		CardData dear = mw.p2ForwardCards.get(1);

		assertTrue(new ComputerPlayer(mw).castFromHandIfAble(), "1 + 2 + 2 for Kefka and a cost-3 Forward");

		assertEquals(List.of(dear, mw.p2ForwardCards.get(1)), mw.p2ForwardCards);
		assertEquals("Kefka", mw.p2ForwardCards.get(1).name());
		assertTrue(mw.gameState.getP2BreakZone().containsAll(cheapest));
		assertTrue(mw.gameState.getP2Hand().isEmpty());
		assertFalse(mw.p1Turn.turnOpponentFwdBroken, "handed over, not broken");
		mw.resolveTopOfStack();
		assertTrue(mw.gameState.getP1BreakZone().contains(theirs), "and his arrival breaks it");
	}

	@Test
	void theCpuKeepsItsBoardWhenKefkaWouldHaveNothingToBreak() {
		MainWindow mw = p2HoldsKefkaBeside(1, 1, 1);
		assertFalse(new ComputerPlayer(mw).castFromHandIfAble(), "three cards for one body is never worth it");
		assertEquals(3, mw.p2ForwardCards.size());
	}

	@Test
	void theCpuKeepsItsBoardWhenItsCheapestThreeOutweighKefkaAndHisTarget() {
		MainWindow mw = p2HoldsKefkaBeside(4, 4, 4);
		placeP1Forward(mw, makeForward("Theirs", "Fire", 2, 5000));
		assertFalse(new ComputerPlayer(mw).castFromHandIfAble(), "12 handed over for 8 + 2");
		assertEquals(3, mw.p2ForwardCards.size());
	}

	// =========================================================================================
	// PR-085 Clan Gully: "Clan Gully is also Card Name Luso, Card Name Adelle, Card Name Cid of
	// Clan Gully and Card Name Hurdy in all situations. If you have at least 1 Card Name Luso,
	// 1 Card Name Adelle, 1 Card Name Cid of Clan Gully, and 1 Card Name Hurdy among four different
	// cards in your Damage Zone, Clan Gully gains +20000 power and Brave."
	//
	// "Four different cards" makes this more than four name lookups: each name needs a card of its
	// own. A Clan Gully in the Damage Zone is all four names at once, yet covers only one of them.
	// =========================================================================================

	private static final String CLAN_GULLY_TEXT = "Clan Gully is also Card Name Luso, Card Name Adelle, "
			+ "Card Name Cid of Clan Gully and Card Name Hurdy in all situations. [[br]] If you have at least "
			+ "1 Card Name Luso, 1 Card Name Adelle, 1 Card Name Cid of Clan Gully, and 1 Card Name Hurdy "
			+ "among four different cards in your Damage Zone, Clan Gully gains +20000 power and Brave.";

	/** A Forward whose aliases and conditional boosts are parsed from {@code text}. */
	private static CardData makeAliasForward(String name, int power, String job, String category, String text) {
		return new CardData(null, name, "Light", 3, power, "Forward", false, 0, false, false,
				CardData.parseTraits(text, name), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"),
				CardData.parseIfControlBoosts(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				job, category, null, text);
	}

	private static CardData makeClanGully() {
		return makeAliasForward("Clan Gully", 8000, "Clan", "FFTA2", CLAN_GULLY_TEXT);
	}

	/** Clan Gully on P1's field, with one card per name in P1's Damage Zone. */
	private static MainWindow gullyWithP1Damage(String... names) {
		MainWindow mw = new MainWindow();
		for (String name : names)
			mw.gameState.getP1DamageZone().add(
					name.equals("Clan Gully") ? makeClanGully() : makeForward(name, "Light", 3, 7000));
		placeP1Forward(mw, makeClanGully());
		return mw;
	}

	@Test
	void clanGullyIsAllFourOfItsNames() {
		CardData gully = makeClanGully();
		assertEquals(List.of("Luso", "Adelle", "Cid of Clan Gully", "Hurdy"), List.copyOf(gully.alsoCardNames()));
		assertTrue(CardFilters.cardNamesOverlap(gully, makeForward("Cid of Clan Gully", "Fire", 3, 7000)),
				"a name from the middle of the comma list counts for the uniqueness rule");
		assertTrue(CardFilters.cardNamesOverlap(gully, makeForward("Hurdy", "Wind", 2, 5000)));
		assertFalse(CardFilters.cardNamesOverlap(gully, makeForward("Vaan", "Wind", 2, 5000)));
	}

	@Test
	void aTwoNameAliasStillSplitsOnAnd() {
		CardData yunaTidus = makeAliasForward("Yuna & Tidus", 8000, "Summoner/Guardian", "Anniversary",
				"Yuna & Tidus is also Card Name Yuna and Card Name Tidus in all situations.");
		assertEquals(List.of("Yuna", "Tidus"), List.copyOf(yunaTidus.alsoCardNames()));
	}

	@Test
	void clanGullyParsesAsADamageZoneGatedBoost() {
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(CLAN_GULLY_TEXT, "Forward");
		assertEquals(1, boosts.size());
		IfControlBoost icb = boosts.get(0);
		assertEquals("Clan Gully", icb.targetCardName());
		assertEquals(20000, icb.powerBonus());
		assertEquals(EnumSet.of(CardData.Trait.BRAVE), icb.grantedTraits());
		assertEquals("damageZone(Luso & Adelle & Cid of Clan Gully & Hurdy)", icb.conditions().get(0).toString());
		assertTrue(makeClanGully().traits().isEmpty(), "Brave comes with the boost; it is not printed");
	}

	@Test
	void aCountThatDisagreesWithTheNamesListedIsLeftUnread() {
		String miscounted = CLAN_GULLY_TEXT.replace("among four different", "among three different");
		assertTrue(CardData.parseIfControlBoosts(miscounted, "Forward").isEmpty(),
				"claiming it would read a condition the card does not print");
	}

	@Test
	void allFourNamesInTheDamageZoneGiveClanGully28000PowerAndBrave() {
		MainWindow mw = gullyWithP1Damage("Luso", "Adelle", "Cid of Clan Gully", "Hurdy");
		assertEquals(28000, mw.effectiveP1ForwardPower(0));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
	}

	@Test
	void threeOfTheFourIsNotEnough() {
		MainWindow mw = gullyWithP1Damage("Luso", "Adelle", "Cid of Clan Gully", "Vaan");
		assertEquals(8000, mw.effectiveP1ForwardPower(0));
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
	}

	@Test
	void theBoostArrivesWithTheDamageThatCompletesTheSet() {
		MainWindow mw = gullyWithP1Damage("Luso", "Adelle", "Cid of Clan Gully");
		assertEquals(8000, mw.effectiveP1ForwardPower(0));

		mw.gameState.getP1DamageZone().add(makeForward("Hurdy", "Light", 2, 5000));

		assertEquals(28000, mw.effectiveP1ForwardPower(0));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
	}

	@Test
	void aClanGullyInTheDamageZoneStandsInForTheOneNameMissing() {
		MainWindow mw = gullyWithP1Damage("Luso", "Adelle", "Cid of Clan Gully", "Clan Gully");
		assertEquals(28000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void oneClanGullyCannotBeTwoOfTheFourCards() {
		// It could be Adelle or Hurdy, but not both: three cards cannot cover four names.
		MainWindow mw = gullyWithP1Damage("Luso", "Cid of Clan Gully", "Clan Gully");
		assertEquals(8000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void fourCopiesOfOneNameAreNotFourDifferentNames() {
		MainWindow mw = gullyWithP1Damage("Luso", "Luso", "Luso", "Luso");
		assertEquals(8000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void twoClanGullysAreSavedForTheNamesNothingElseCovers() {
		// Taken in order, the two Gullys would be spent on Luso and Adelle, leaving nothing for Cid of
		// Clan Gully or Hurdy. The real Luso and Adelle are later in the zone, so the match has to
		// back out of that first choice to find the assignment that works.
		MainWindow mw = gullyWithP1Damage("Clan Gully", "Clan Gully", "Luso", "Adelle");
		assertEquals(28000, mw.effectiveP1ForwardPower(0));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
	}

	@Test
	void theOpponentsDamageZoneDoesNotCount() {
		MainWindow mw = new MainWindow();
		for (String name : List.of("Luso", "Adelle", "Cid of Clan Gully", "Hurdy")) {
			mw.gameState.getP2DamageZone().add(makeForward(name, "Light", 3, 7000));
			mw.p2DamageCount++;
		}
		placeP1Forward(mw, makeClanGully());
		assertEquals(8000, mw.effectiveP1ForwardPower(0));
	}

	// =========================================================================================
	// Ramza 7-104H prints three self-power gates at rising thresholds — Haste at 4000, Brave at
	// 6000, First Strike at 8000 — off a printed power of 2000, which clears none of them. The
	// card is built to unlock its own gates: its 《Lightning》 ability is +2000 power.
	//
	// So the threshold has to be read against *current* power, the same reading Hyoh 16-097H's
	// "You can only use this ability if Hyoh has 7000 power or more" already gets. Reading the
	// printed value would make all three sentences dead text on every board.
	//
	// These are continuous grants, not one-shots: the gate closes again when the power leaves.
	// =========================================================================================


	@Test
	void theThreeGatesParseAsThreeFieldAbilities() {
		List<FieldAbility> fas = ramza().fieldAbilities();

		assertEquals(3, fas.size(), "one per sentence");
		assertEquals(4000, CardData.parseIfSelfPowerTraitGrantThreshold(fas.get(0).effectText(), "Ramza"));
		assertEquals(6000, CardData.parseIfSelfPowerTraitGrantThreshold(fas.get(1).effectText(), "Ramza"));
		assertEquals(8000, CardData.parseIfSelfPowerTraitGrantThreshold(fas.get(2).effectText(), "Ramza"));
		assertEquals(EnumSet.of(CardData.Trait.BRAVE),
				CardData.parseIfSelfPowerTraitGrantTraits(fas.get(1).effectText()));
	}

	@Test
	void ramzasGatesOpenOneByOneAsHisPowerRises() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, ramza());

		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE),
				"a printed 2000 clears none of the three");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));

		mw.p1ForwardPowerBoost.set(0, 2000);                       // 4000
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "his own +2000 opens the first");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE), "and only the first");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));

		mw.p1ForwardPowerBoost.set(0, 4000);                       // 6000
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));

		mw.p1ForwardPowerBoost.set(0, 6000);                       // 8000
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));
	}

	@Test
	void theGatesCloseAgainWhenThePowerLeaves() {
		// Continuous, not a one-shot grant: what opens on a boost shuts when it expires.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, ramza());
		mw.p1ForwardPowerBoost.set(0, 6000);
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));

		mw.p1ForwardPowerBoost.set(0, 0);

		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
	}

	@Test
	void aPowerReductionCanShutAGateTheBoardHadOpened() {
		// Current power is the whole point of the wording, so it has to fall as well as rise.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, ramza());
		mw.p1ForwardPowerBoost.set(0, 6000);
		mw.p1ForwardPowerReduction.set(0, 4000);                   // 8000 - 4000 = 4000

		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "4000 still clears the first");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE), "but no longer the second");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));
	}

	@Test
	void aLongerSentenceSharingThePrefixIsNotClaimed() {
		// Three corpus printings open exactly like Ramza's and then keep going. Claiming them on
		// the keyword alone would grant that keyword and drop everything after it, so the trait
		// list is anchored to the end of the sentence and this reader refuses them. Ramza 5-118L
		// is read whole by CardData.parseSelfPowerGatedGrant instead (below).
		assertEquals(-1, CardData.parseIfSelfPowerTraitGrantThreshold(
				"If Ramza has 10000 power or more, Ramza gains Haste and \"When Ramza attacks, "
				+ "choose 1 Forward of cost 3 or less opponent controls. Break it.\"", "Ramza"),
				"Ramza 5-118L also hands itself a quoted ability");
		assertEquals(-1, CardData.parseIfSelfPowerTraitGrantThreshold(
				"If Gilgamesh has 10000 power or more, Gilgamesh gains Brave and can attack twice "
				+ "in the same turn.", "Gilgamesh"),
				"Gilgamesh 7-088L also grants a second attack");
		assertEquals(-1, CardData.parseIfSelfPowerTraitGrantThreshold(
				"If Oschon has 10000 power or more, Oschon gains \"Oschon cannot be chosen by your "
				+ "opponent's abilities.\" and \"If Oschon is dealt damage by your opponent's "
				+ "abilities, the damage becomes 0 instead.\"", "Oschon"),
				"Oschon 26-047H grants no keyword at all");
	}

	@Test
	void theGateOnlyAnswersForTheCardThatPrintsIt() {
		// Both names in the sentence are checked, so a card naming someone else is not a self grant.
		assertEquals(-1, CardData.parseIfSelfPowerTraitGrantThreshold(
				"If Ramza has 4000 power or more, Ramza gains Haste.", "Steiner"));
	}

	// Ramza 5-118L: "If Ramza has 10000 power or more, Ramza gains Haste and "When Ramza attacks,
	// choose 1 Forward of cost 3 or less opponent controls. Break it."" The same power gate in
	// front of a keyword and a quoted attack trigger, stripped the way Machina 15-017H's Forward
	// count is and read against current power, so both halves open and close together.

	private static final String RAMZA_5_118L_GATE = "If Ramza has 10000 power or more, Ramza gains Haste and "
			+ "\"When Ramza attacks, choose 1 Forward of cost 3 or less opponent controls. Break it.\"";

	private static CardData ramza5() {
		return new CardData(null, "Ramza", "Earth", 5, 6000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(RAMZA_5_118L_GATE, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, RAMZA_5_118L_GATE);
	}

	private static boolean hasAttackTrigger(MainWindow mw, CardData card) {
		return mw.effectiveAutoAbilities(card).stream().anyMatch(a -> a.trigger().equals("attacks"));
	}

	@Test
	void ramza5GainsNeitherHalfBelowTenThousand() {
		MainWindow mw = new MainWindow();
		CardData ramza = ramza5();
		placeP1Forward(mw, ramza);
		mw.p1ForwardPowerBoost.set(0, 3000);                       // 9000

		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
		assertFalse(hasAttackTrigger(mw, ramza), "the attack trigger is behind the same gate");
	}

	@Test
	void ramza5GainsHasteAndTheAttackTriggerAtTenThousand() {
		MainWindow mw = new MainWindow();
		CardData ramza = ramza5();
		placeP1Forward(mw, ramza);
		mw.p1ForwardPowerBoost.set(0, 4000);                       // 10000

		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
		assertTrue(hasAttackTrigger(mw, ramza));
		AutoAbility onAttack = mw.effectiveAutoAbilities(ramza).stream()
				.filter(a -> a.trigger().equals("attacks")).findFirst().orElseThrow();
		assertEquals("ChooseCharacter / Break", ActionResolver.fullDescription(onAttack.effectText(), ramza));

		mw.p1ForwardPowerBoost.set(0, 0);                          // back to 6000
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "and both close again");
		assertFalse(hasAttackTrigger(mw, ramza));
	}

	@Test
	void ramza5sGateAnswersOnlyForRamzaAndOnlyForAQuotedGrant() {
		assertNotNull(CardData.parseSelfPowerGatedGrant(RAMZA_5_118L_GATE, "Ramza"));
		assertNull(CardData.parseSelfPowerGatedGrant(RAMZA_5_118L_GATE, "Steiner"));
		assertNull(CardData.parseSelfPowerGatedGrant("If Ramza has 4000 power or more, Ramza gains Haste.", "Ramza"),
				"the keyword-only form stays with the trait reader");
	}

	// Oschon 26-047H: "If Oschon has 10000 power or more, Oschon gains "Oschon cannot be chosen by
	// your opponent's abilities." and "If Oschon is dealt damage by your opponent's abilities, the
	// damage becomes 0 instead."" Both halves were dropped: the quoted-grant reader had no reader
	// for the first clause, so it declined the whole grant.

	private static final String OSCHON_26_047H_GATE = "If Oschon has 10000 power or more, Oschon gains \"Oschon "
			+ "cannot be chosen by your opponent's abilities.\" and \"If Oschon is dealt damage by your "
			+ "opponent's abilities, the damage becomes 0 instead.\"";

	private static final String BREAK_OPPOSING_FORWARD = "Choose 1 Forward opponent controls. Break it.";

	/** P1's Oschon (printed 7000) with {@code boost} more power. */
	private static MainWindow oschonAt(int boost, CardData oschon) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, oschon);
		mw.p1ForwardPowerBoost.set(0, boost);
		return mw;
	}

	@Test
	void oschonBelowTenThousandCanBeChosenByAnOpposingAbility() {
		CardData oschon = makeCostTextForward("Oschon", "Water", 4, OSCHON_26_047H_GATE);
		MainWindow mw = oschonAt(2000, oschon);                     // 9000
		p2Resolves(mw, BREAK_OPPOSING_FORWARD, false);
		assertTrue(mw.gameState.getP1BreakZone().contains(oschon));
	}

	@Test
	void oschonAtTenThousandCannotBeChosenByAnOpposingAbility() {
		CardData oschon = makeCostTextForward("Oschon", "Water", 4, OSCHON_26_047H_GATE);
		MainWindow mw = oschonAt(3000, oschon);                     // 10000
		p2Resolves(mw, BREAK_OPPOSING_FORWARD, false);
		assertEquals(List.of(oschon), mw.p1ForwardCards);
	}

	@Test
	void butAnOpposingSummonCanStillChooseHim() {
		// "your opponent's abilities" — a Summon is not one.
		CardData oschon = makeCostTextForward("Oschon", "Water", 4, OSCHON_26_047H_GATE);
		MainWindow mw = oschonAt(3000, oschon);
		p2Resolves(mw, BREAK_OPPOSING_FORWARD, true);
		assertTrue(mw.gameState.getP1BreakZone().contains(oschon));
	}

	@Test
	void andSoCanHisOwnController() {
		CardData oschon = makeCostTextForward("Oschon", "Water", 4, OSCHON_26_047H_GATE);
		MainWindow mw = oschonAt(3000, oschon);
		assertTrue(mw.grantedSelfCannotBeChosenByOpp(oschon, true, false));
		assertFalse(mw.grantedSelfCannotBeChosenByOpp(oschon, true, true), "abilities only, not Summons");
		ActionResolver.parse("Choose 1 Forward you control. Break it.", makeForward("Mine", "Water", 2, 5000))
				.accept(mw.buildGameContext(true));
		assertTrue(mw.gameState.getP1BreakZone().contains(oschon), "the shield is against the opponent");
	}

	@Test
	void oschonAtTenThousandTakesNoDamageFromAnOpposingAbility() {
		CardData oschon = makeCostTextForward("Oschon", "Water", 4, OSCHON_26_047H_GATE);
		MainWindow mw = oschonAt(3000, oschon);
		p2Resolves(mw, "Deal 5000 damage to all the Forwards opponent controls.", false);
		assertEquals(0, mw.p1ForwardDamage.get(0));
	}

	@Test
	void oschonBelowTenThousandTakesTheDamage() {
		CardData oschon = makeCostTextForward("Oschon", "Water", 4, OSCHON_26_047H_GATE);
		MainWindow mw = oschonAt(2000, oschon);
		p2Resolves(mw, "Deal 5000 damage to all the Forwards opponent controls.", false);
		assertEquals(5000, mw.p1ForwardDamage.get(0));
	}

	// Gilgamesh 7-088L: "If Gilgamesh has 10000 power or more, Gilgamesh gains Brave and can attack
	// twice in the same turn." The second attack is printed bare rather than quoted, and read as
	// Gilgamesh 18-074L's quoted spelling of it.

	private static final String GILGAMESH_7_088L_GATE = "If Gilgamesh has 10000 power or more, Gilgamesh gains "
			+ "Brave and can attack twice in the same turn.";

	@Test
	void gilgameshGainsBraveAndASecondAttackAtTenThousand() {
		CardData gilgamesh = makeCostTextForward("Gilgamesh", "Lightning", 5, GILGAMESH_7_088L_GATE);
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, gilgamesh);
		mw.p1ForwardPowerBoost.set(0, 2000);                       // 9000
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
		assertEquals(1, mw.maxAttacksPerTurn(gilgamesh));

		mw.p1ForwardPowerBoost.set(0, 3000);                       // 10000
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
		assertEquals(2, mw.maxAttacksPerTurn(gilgamesh));
	}

	@Test
	void gilgameshsBarePermissionIsReadAsTheQuotedOne() {
		CardData.SelfPowerGatedGrant g = CardData.parseSelfPowerGatedGrant(GILGAMESH_7_088L_GATE, "Gilgamesh");
		assertNotNull(g);
		assertEquals(10000, g.minPower());
		CardData.SelfGainsQuotedGrant q = CardData.parseSelfGainsQuotedGrant(g.remainder(), "Gilgamesh");
		assertEquals(Set.of(CardData.Trait.BRAVE), q.traits());
		assertEquals(2, q.maxAttacks());
	}

	// Weiss 18-019R: "Damage 5 -- Weiss gains +1000 power and "Weiss cannot be chosen by your
	// opponent's Summons or abilities."" The same quoted shield behind a damage prefix, read by the
	// same reader Oschon's is.

	@Test
	void weissCannotBeChosenOnceItsControllerHasFiveDamage() {
		String text = "Damage 5 -- Weiss gains +1000 power and \"Weiss cannot be chosen by your opponent's "
				+ "Summons or abilities.\"";
		CardData weiss = makeCostTextForward("Weiss", "Dark", 5, text);
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, weiss);
		for (int i = 0; i < 4; i++) mw.gameState.getP1DamageZone().add(makeForward("Dmg " + i, "Fire", 1, 1000));
		assertFalse(mw.grantedSelfCannotBeChosenByOpp(weiss, true, true), "four is not five");

		mw.gameState.getP1DamageZone().add(makeForward("Dmg 4", "Fire", 1, 1000));
		assertTrue(mw.grantedSelfCannotBeChosenByOpp(weiss, true, true));
		assertTrue(mw.grantedSelfCannotBeChosenByOpp(weiss, true, false));
		p2Resolves(mw, BREAK_OPPOSING_FORWARD, true);
		assertEquals(List.of(weiss), mw.p1ForwardCards);
	}

	/** P1's Bartz beside {@code others} Forwards, each of a Job of its own: Bartz has 1 + others Jobs. */
	private static MainWindow bartzWithJobs(CardData bartz, int others) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, bartz);
		String[] jobs = { "Knight", "Monk", "Thief", "Black Mage", "White Mage" };
		for (int i = 0; i < others; i++)
			placeP1Forward(mw, makeJobCard("Ally " + i, "Wind", "Forward", jobs[i]));
		return mw;
	}

	@Test
	void bartzPrintsOnlyOneAttackAndHasNoStandingGrants() {
		CardData bartz = makeBartz();
		assertEquals(1, bartz.maxAttacksPerTurn(), "the second attack is gated, not printed");
		assertTrue(bartz.fieldAbilities().stream().anyMatch(fa -> fa.effectText().startsWith("If Bartz has 5 Jobs")),
				"and the five-Job line reaches the field abilities rather than being skipped");
	}

	@Test
	void bartzAtFourJobsHasOnlyTheThreeJobGrant() {
		CardData bartz = makeBartz();
		MainWindow mw = bartzWithJobs(bartz, 3);

		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE), "four is not five");
		assertEquals(6000, mw.effectiveP1ForwardPower(0));
		assertEquals(1, mw.maxAttacksPerTurn(bartz));
	}

	@Test
	void bartzAtFiveJobsGainsThePowerBraveAndASecondAttack() {
		CardData bartz = makeBartz();
		MainWindow mw = bartzWithJobs(bartz, 4);

		assertEquals(9000, mw.effectiveP1ForwardPower(0), "6000 + 3000");
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "and keeps the three-Job grant");
		assertEquals(2, mw.maxAttacksPerTurn(bartz));
	}

	@Test
	void bartzLosesItAllWhenAForwardLeavesAndTheCountDrops() {
		CardData bartz = makeBartz();
		MainWindow mw = bartzWithJobs(bartz, 4);
		mw.buildGameContext(true).returnP1ForwardToHand(4);       // one Job fewer: four

		assertEquals(6000, mw.effectiveP1ForwardPower(0));
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
		assertEquals(1, mw.maxAttacksPerTurn(bartz));
	}

	@Test
	void bartzsFiveJobLineReadsAsItsThreeHalves() {
		CardData.SelfJobCountGatedGrant g = CardData.parseSelfJobCountGatedGrant(
				"If Bartz has 5 Jobs or more, Bartz gains +3000 power, Brave, and can attack twice in the same turn.",
				"Bartz");
		assertNotNull(g);
		assertEquals(5, g.minJobs());
		assertEquals(3000, CardData.parseSelfPowerGrant(g.remainder(), "Bartz"));
		CardData.SelfGainsQuotedGrant q = CardData.parseSelfGainsQuotedGrant(g.remainder(), "Bartz");
		assertEquals(Set.of(CardData.Trait.BRAVE), q.traits());
		assertEquals(2, q.maxAttacks());
		assertNull(CardData.parseSelfJobCountGatedGrant("If Bartz has 3 Jobs or more, Bartz gains Haste and "
				+ "First Strike.", "Bartz"), "the keyword-only line stays with the trait reader");
	}

	// =========================================================================================
	// Steiner 14-109C: "You must control 2 or more Forwards to cast Steiner."
	//
	// The unqualified sibling of the "N or more Job X Forwards and/or Job Y Forwards" wording
	// (Warrior of Light 24-120R) the parser already read. That one requires a "Job …" segment
	// after the count, so a bare "Forwards" fell through every branch and the sentence surfaced
	// as an unparsed field ability instead of a cast restriction.
	// =========================================================================================

	private static final String STEINER_14_109C =
			"You must control 2 or more Forwards to cast Steiner.";

	@Test
	void steinersRestrictionIsACastRestrictionNotAFieldAbility() {
		CardData steiner = makeFieldAbilityCard("Steiner", "Earth", "Forward", STEINER_14_109C);

		assertTrue(steiner.fieldAbilities().isEmpty(),
				"a cast restriction is a static property, like its neighbours in that family");
		CastRestriction cr = steiner.castRestriction();
		assertNotNull(cr);
		ControlCondition cond = cr.mustControlCondition();
		assertNotNull(cond);
		assertEquals(2, cond.minCount());
		assertEquals("Forward", cond.cardType());
		assertNull(cond.job(), "no Job qualifies the count");
		assertNull(cond.category());
	}

	@Test
	void steinerNeedsTwoForwardsBeforeHeCanBeCast() {
		MainWindow mw = new MainWindow();
		CardData steiner = makeFieldAbilityCard("Steiner", "Earth", "Forward", STEINER_14_109C);

		assertFalse(mw.castRestrictionMet(steiner, true), "an empty board controls none");

		placeP1Forward(mw, makeForward("Ally", "Earth", 2, 5000));
		assertFalse(mw.castRestrictionMet(steiner, true), "one is short of two");

		placeP1Forward(mw, makeForward("Second Ally", "Earth", 2, 5000));
		assertTrue(mw.castRestrictionMet(steiner, true), "two of any Job or Element will do");
	}

	@Test
	void steinersCountReadsTheCastersOwnSide() {
		MainWindow mw = new MainWindow();
		CardData steiner = makeFieldAbilityCard("Steiner", "Earth", "Forward", STEINER_14_109C);
		for (int i = 0; i < 3; i++) placeP2Forward(mw, makeForward("Enemy " + i, "Fire", 2, 5000));

		assertFalse(mw.castRestrictionMet(steiner, true),
				"the opponent's Forwards are not yours to control");
		assertTrue(mw.castRestrictionMet(steiner, false));
	}

	// =========================================================================================
	// The Night Dancer 17-078R: "Your opponent may only declare as many attacks in the same turn
	// as the number of Backups they control."
	//
	// A cap on attack *declarations*, the unit PlayerTurnState already counts for Folka 22-104R's
	// one-shot "your opponent may only declare attack once" — so a party attack is one declaration
	// however many Forwards join it.
	//
	// Unlike Folka's, this one cannot be written into attackDeclarationLimit when it resolves: it
	// has no moment of resolution, and the number moves with the board. A Backup entering during
	// the Attack Phase raises the cap and one leaving lowers it, so it is derived at the moment a
	// declaration is asked about.
	//
	// "they" is the attacking player, not the card's controller — the attacker counts their own
	// Backups.
	// =========================================================================================

	private static final String NIGHT_DANCER =
			"Your opponent may only declare as many attacks in the same turn as the number of "
			+ "Backups they control.";

	/**
	 * Fills {@code n} Backup slots on a side. Not placeCardInFirstBackupSlot: that one finds its
	 * slot by looking for a label with no icon, and headless tests never set icons, so repeated
	 * calls all land in slot 0.
	 */
	private static void fillBackups(MainWindow mw, boolean isP1, int n, String prefix) {
		CardData[] row = isP1 ? mw.p1BackupCards : mw.p2BackupCards;
		int placed = 0;
		for (int i = 0; i < row.length && placed < n; i++)
			if (row[i] == null) { row[i] = makeForward(prefix + placed, "Earth", 2, 0); placed++; }
	}

	private static MainWindow nightDancerFacing() {
		MainWindow mw = new MainWindow();
		mw.p2BackupCards[0] = makeFieldAbilityCard("The Night Dancer", "Earth", "Backup", NIGHT_DANCER);
		return mw;
	}

	@Test
	void theNightDancerCapsTheOpponentAtTheirOwnBackupCount() {
		MainWindow mw = nightDancerFacing();

		assertEquals(0, mw.effectiveAttackDeclarationLimit(true),
				"P1 controls no Backups, so P1 may declare nothing");
		assertTrue(mw.attackDeclarationsExhausted(true));

		fillBackups(mw, true, 1, "Aide ");
		assertEquals(1, mw.effectiveAttackDeclarationLimit(true), "one Backup buys one declaration");
		assertFalse(mw.attackDeclarationsExhausted(true));

		mw.p1Turn.attackDeclarationsThisTurn = 1;
		assertTrue(mw.attackDeclarationsExhausted(true), "and it is spent");
	}

	@Test
	void theCapCountsTheAttackersBackupsNotItsControllers() {
		// P2 holds The Night Dancer *and* Backups of their own; none of that helps P1.
		MainWindow mw = nightDancerFacing();
		fillBackups(mw, false, 2, "Theirs ");

		assertEquals(0, mw.effectiveAttackDeclarationLimit(true));

		fillBackups(mw, true, 1, "Mine ");
		assertEquals(1, mw.effectiveAttackDeclarationLimit(true),
				"only the attacker's own Backups count");
	}

	@Test
	void theCapMovesWithTheBoard() {
		// The reason it is derived rather than stored: the number is live.
		MainWindow mw = nightDancerFacing();
		fillBackups(mw, true, 2, "Aide ");
		assertEquals(2, mw.effectiveAttackDeclarationLimit(true));

		mw.p1BackupCards[1] = null;

		assertEquals(1, mw.effectiveAttackDeclarationLimit(true),
				"losing a Backup mid-phase lowers the cap");
	}

	@Test
	void theLowestCapWinsAndTheDancerLeavingLiftsHers() {
		MainWindow mw = nightDancerFacing();
		fillBackups(mw, true, 3, "Aide ");
		assertEquals(3, mw.effectiveAttackDeclarationLimit(true));

		// Folka 22-104R's one-shot sets the turn-state limit; the tighter of the two binds.
		mw.p1Turn.attackDeclarationLimit = 1;
		assertEquals(1, mw.effectiveAttackDeclarationLimit(true));

		mw.p1Turn.attackDeclarationLimit = Integer.MAX_VALUE;
		mw.p2BackupCards[0] = null;
		assertEquals(Integer.MAX_VALUE, mw.effectiveAttackDeclarationLimit(true),
				"with the card gone the cap goes with it");
	}

	@Test
	void aSilencedDancerCapsNothing() {
		MainWindow mw = nightDancerFacing();
		assertEquals(0, mw.effectiveAttackDeclarationLimit(true));

		mw.lostAbilitiesCards.add(mw.p2BackupCards[0]);

		assertEquals(Integer.MAX_VALUE, mw.effectiveAttackDeclarationLimit(true));
	}

	// =========================================================================================
	// Lenna 18-100L and Ultimecia 22-073L: "All cards in your Break Zone cannot be removed from
	// the game by your opponent's Summons or abilities."
	//
	// Terra 23-011L already printed the same sentence scoped to Summons, and was enforced at one
	// candidate-list site. This is that shield widened to every card type, enforced at the removal
	// itself — which is where it has to be, because the wording stops the removal rather than the
	// choosing. Kalmia 18-090R's neighbour stops the *choosing* and is deliberately silent about a
	// sweep that names no card; this one is not.
	//
	// Opponent-scoped: the zone's owner may still remove their own cards, which is what keeps
	// their own recursion working.
	// =========================================================================================

	private static final String BZ_RFG_SHIELD =
			"All cards in your Break Zone cannot be removed from the game by your opponent's "
			+ "Summons or abilities.";

	/** P2 holds the shield and two cards in their Break Zone; P1 is the would-be remover. */
	private static MainWindow shieldedBreakZone(String shieldText) {
		MainWindow mw = new MainWindow();
		CardData lenna = makeFieldAbilityCard("Lenna", "Water", "Forward", shieldText);
		mw.placeP2CardInForwardZone(lenna);
		mw.gameState.getIdentity().put(lenna, false);
		CardData fwd = makeForward("BzForward", "Water", 2, 5000);
		CardData summon = makeSummon("BzSummon", "Water", 2, "");
		mw.gameState.getP2BreakZone().add(fwd);
		mw.gameState.getP2BreakZone().add(summon);
		mw.gameState.getIdentity().put(fwd, false);
		mw.gameState.getIdentity().put(summon, false);
		return mw;
	}

	@Test
	void theOpponentCannotRemoveAnythingFromAShieldedBreakZone() {
		MainWindow mw = shieldedBreakZone(BZ_RFG_SHIELD);

		mw.buildGameContext(true).removeTargetFromGame(
				new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE));

		assertEquals(2, mw.gameState.getP2BreakZone().size(), "the Forward stays put");
		assertTrue(mw.gameState.getP2PermanentRfp().isEmpty());
	}

	@Test
	void theOwnerMayStillRemoveTheirOwn() {
		// Opponent-scoped. Without this the shield would shut off its own controller's recursion.
		MainWindow mw = shieldedBreakZone(BZ_RFG_SHIELD);

		mw.buildGameContext(false).removeTargetFromGame(
				new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE));

		assertEquals(1, mw.gameState.getP2BreakZone().size());
		assertEquals(1, mw.gameState.getP2PermanentRfp().size());
	}

	@Test
	void aBlockedRemovalIsNotCreditedToTheResolvingAbility() {
		// The shield is checked ahead of the cardsRemovedBySource bookkeeping. Otherwise a later
		// "the cards removed by this ability" wording would call back a card still in the zone.
		MainWindow mw = shieldedBreakZone(BZ_RFG_SHIELD);
		CardData remover = makeAutoAbilityForward("Anima", "");
		GameContext ctx = mw.buildGameContext(true);
		mw.currentAbilitySource = remover;
		try {
			ctx.removeTargetFromGame(new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE));
		} finally {
			mw.currentAbilitySource = null;
		}

		assertEquals(0, ctx.cardsRemovedBySourceCount(remover));
	}

	@Test
	void terrasNarrowerShieldStillOnlyCoversSummons() {
		String terra = "All Summons in your Break Zone cannot be removed from the game by your "
				+ "opponent's Summons or abilities.";
		MainWindow mw = shieldedBreakZone(terra);
		GameContext ctx = mw.buildGameContext(true);

		// idx 1 is the Summon — shielded.
		ctx.removeTargetFromGame(new ForwardTarget(false, 1, ForwardTarget.CardZone.BREAK_ZONE));
		assertEquals(2, mw.gameState.getP2BreakZone().size());

		// idx 0 is the Forward — Terra says nothing about it.
		ctx.removeTargetFromGame(new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE));
		assertEquals(1, mw.gameState.getP2BreakZone().size(),
				"the Summons-only wording leaves everything else exposed");
	}

	@Test
	void theWiderShieldCoversTheSummonToo() {
		MainWindow mw = shieldedBreakZone(BZ_RFG_SHIELD);

		mw.buildGameContext(true).removeTargetFromGame(
				new ForwardTarget(false, 1, ForwardTarget.CardZone.BREAK_ZONE));

		assertEquals(2, mw.gameState.getP2BreakZone().size(), "\"All cards\" includes the Summons");
	}

	@Test
	void aSilencedShieldProtectsNothing() {
		MainWindow mw = shieldedBreakZone(BZ_RFG_SHIELD);
		mw.lostAbilitiesCards.add(mw.p2ForwardCards.get(0));

		mw.buildGameContext(true).removeTargetFromGame(
				new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE));

		assertEquals(1, mw.gameState.getP2BreakZone().size());
	}

	@Test
	void theShieldReadsTheZoneOwnersOwnField() {
		// P1 holding a Lenna does nothing for P2's Break Zone — the scan was P1-hardcoded before.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Lenna", "Water", "Forward", BZ_RFG_SHIELD));
		CardData bzCard = makeForward("BzForward", "Water", 2, 5000);
		mw.gameState.getP2BreakZone().add(bzCard);
		mw.gameState.getIdentity().put(bzCard, false);

		assertFalse(mw.bzCardProtectedFromOppRfg(bzCard, false),
				"the shield belongs to whoever owns the Break Zone it names");
		assertTrue(mw.bzCardProtectedFromOppRfg(bzCard, true));
	}

	// =========================================================================================
	// Terra 9-029C: "If a Forward is dealt damage by your Summon, the damage increases by 2000
	// instead." — Caetuna 6-010H's boost with the Element qualifier removed.
	//
	// Kept as its own pattern rather than by making the element group optional, for the reason
	// FA_FRIENDLY_FORWARD_BATTLE_DAMAGE_BOOST is: an optional group would let the element-scoped
	// pattern match this text with a null element, and every Caetuna would then boost every Summon.
	// =========================================================================================

	private static final String TERRA_9_029C =
			"If a Forward is dealt damage by your Summon, the damage increases by 2000 instead.";

	@Test
	void terraBoostsEverySummonRegardlessOfElement() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Terra", "Fire", "Forward", TERRA_9_029C));
		mw.currentResolutionIsSummon = true;
		mw.currentSummonSourceIsP1   = true;

		mw.currentSummonSource = makeSummon("Ifrit", "Fire", 2, "");
		assertEquals(9000, mw.damageResolver.applyCasterSideElementSummonDamageBoosts(7000));

		mw.currentSummonSource = makeSummon("Shiva", "Ice", 2, "");
		assertEquals(9000, mw.damageResolver.applyCasterSideElementSummonDamageBoosts(7000),
				"no Element qualifier, so the Element cannot fail to match");
	}

	@Test
	void terraBoostsOnlyHerControllersSummons() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Terra", "Fire", "Forward", TERRA_9_029C));
		mw.currentResolutionIsSummon = true;
		mw.currentSummonSource       = makeSummon("Ifrit", "Fire", 2, "");
		mw.currentSummonSourceIsP1   = false;

		assertEquals(7000, mw.damageResolver.applyCasterSideElementSummonDamageBoosts(7000),
				"\"your Summon\": the opponent's gets nothing");
	}

	@Test
	void anElementScopedBoostDoesNotClaimTheUnfilteredText() {
		// The reason the two are separate patterns.
		assertFalse(AutoAbilityTriggers.FA_ELEMENT_SUMMON_DAMAGE_BOOST.matcher(TERRA_9_029C).find(),
				"Caetuna's pattern must not read Terra's sentence");
	}

	// =========================================================================================
	// Warrior of Light 2-145L: "Reduce the damage dealt to the Job Warrior of Light you control
	// by 2000." — FA_FIELD_DAMAGE_MODIFIER's reduction said imperatively instead of as a
	// condition-and-outcome. No source clause, so it covers combat, ability and Summon damage.
	// =========================================================================================

	private static final String WOL_2_145L =
			"Reduce the damage dealt to the Job Warrior of Light you control by 2000.";

	/** A P1 board holding the reducer plus a Job Warrior of Light and an unrelated Forward. */
	private static MainWindow wolReducerBoard() {
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(makeFieldAbilityCard("Cid", "Light", "Backup", WOL_2_145L));
		placeP1Forward(mw, makeJobCard("Warrior of Light", "Light", "Forward", "Warrior of Light"));
		placeP1Forward(mw, makeJobCard("Bystander", "Light", "Forward", "Knight"));
		return mw;
	}

	@Test
	void theReductionAppliesToTheNamedJobOnly() {
		MainWindow mw = wolReducerBoard();

		assertEquals(3000, mw.damageResolver.applyFieldWideDamageModifiers(
				5000, mw.p1ForwardCards.get(0), true, ForwardTarget.CardZone.FORWARD, 0, false));
		assertEquals(5000, mw.damageResolver.applyFieldWideDamageModifiers(
				5000, mw.p1ForwardCards.get(1), true, ForwardTarget.CardZone.FORWARD, 1, false),
				"a Knight is not a Warrior of Light");
	}

	@Test
	void theReductionIsNotScopedToADamageSource() {
		// Its FA_FIELD_DAMAGE_MODIFIER sibling can carry "by a Summon or ability"; this wording
		// carries nothing, so ability damage is reduced exactly as combat damage is.
		MainWindow mw = wolReducerBoard();

		assertEquals(3000, mw.damageResolver.applyFieldWideDamageModifiers(
				5000, mw.p1ForwardCards.get(0), true, ForwardTarget.CardZone.FORWARD, 0, true),
				"fromAbility makes no difference");
	}

	@Test
	void theReductionCannotDriveDamageBelowZero() {
		MainWindow mw = wolReducerBoard();

		assertEquals(0, mw.damageResolver.applyFieldWideDamageModifiers(
				1000, mw.p1ForwardCards.get(0), true, ForwardTarget.CardZone.FORWARD, 0, false));
	}

	// -----------------------------------------------------------------------------------------
	// The incoming-damage scan reads the same three things the outgoing ones do. It read none of
	// them: it built its source list from the Forward and Backup rows by hand, took the printed
	// ability list, and never asked whether the printing card still had its abilities. All three
	// are the holes already closed on the boost side; these pin them on the reduction side.
	// -----------------------------------------------------------------------------------------

	@Test
	void aMonsterPrintingTheShieldStillShieldsIt() {
		MainWindow mw = new MainWindow();
		mw.p1MonsterCards.add(makeFieldAbilityCard("Cid", "Light", "Monster", WOL_2_145L));
		mw.p1MonsterStates.add(CardState.ACTIVE);
		placeP1Forward(mw, makeJobCard("Warrior of Light", "Light", "Forward", "Warrior of Light"));

		assertEquals(3000, mw.damageResolver.applyFieldWideDamageModifiers(
				5000, mw.p1ForwardCards.get(0), true, ForwardTarget.CardZone.FORWARD, 0, false),
				"a Monster's field ability is as live as anyone else's");
	}

	@Test
	void aShieldGrantedUntilEndOfTurnReducesToo() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeJobCard("Warrior of Light", "Light", "Forward", "Warrior of Light"));
		placeP1Forward(mw, makeForward("Granted", "Light", 3, 7000));   // idx 1, the shield's future home

		assertEquals(5000, mw.damageResolver.applyFieldWideDamageModifiers(
				5000, mw.p1ForwardCards.get(0), true, ForwardTarget.CardZone.FORWARD, 0, false),
				"nothing prints the shield yet");

		mw.buildGameContext(true).grantFieldAbilityUntilEndOfTurn(
				new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD), WOL_2_145L);

		assertEquals(3000, mw.damageResolver.applyFieldWideDamageModifiers(
				5000, mw.p1ForwardCards.get(0), true, ForwardTarget.CardZone.FORWARD, 0, false),
				"a granted shield is as live as a printed one");
	}

	@Test
	void aSilencedShieldReducesNothing() {
		MainWindow mw = wolReducerBoard();
		assertEquals(3000, mw.damageResolver.applyFieldWideDamageModifiers(
				5000, mw.p1ForwardCards.get(0), true, ForwardTarget.CardZone.FORWARD, 0, false));

		mw.lostAbilitiesCards.add(mw.p1BackupCards[0]);

		assertEquals(5000, mw.damageResolver.applyFieldWideDamageModifiers(
				5000, mw.p1ForwardCards.get(0), true, ForwardTarget.CardZone.FORWARD, 0, false));
	}

	// =========================================================================================
	// Mayakov 15-121R: "The Job Dancer and Card Name Dancer you control cannot be chosen by your
	// opponent's abilities."
	//
	// The two halves are alternatives — a Job Dancer qualifies whatever it is called, a card named
	// Dancer qualifies whatever Job it has. FieldPowerGrant's job and card-name filters are
	// conjunctive, so this parses to two boosts, one per branch, the way Faris 21-114L's
	// "Job Pirate and Card Name Viking" base-power grant does.
	// =========================================================================================


	@Test
	void mayakovParsesAsOneBoostPerBranch() {
		List<IfControlBoost> boosts = mayakov().ifControlBoosts();

		assertEquals(2, boosts.size(), "a single filter would AND the Job with the Card Name");
		assertTrue(boosts.stream().anyMatch(b -> b.targetFilter() != null
				&& "Dancer".equalsIgnoreCase(b.targetFilter().jobFilter())), "the Job branch");
		assertTrue(boosts.stream().anyMatch(b -> b.targetFilter() == null
				&& "Dancer".equalsIgnoreCase(b.targetCardName())), "the Card Name branch");
		assertTrue(boosts.stream().allMatch(IfControlBoost::cannotBeChosenByAbilities));
		assertTrue(boosts.stream().noneMatch(IfControlBoost::cannotBeChosenBySummons),
				"the text names abilities only");
		assertTrue(boosts.stream().allMatch(IfControlBoost::chosenImmunityOpponentOnly),
				"\"your opponent's\" — Mayakov's controller may still choose them");
	}

	@Test
	void eitherBranchAloneIsEnoughToShield() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, mayakov());
		// A Job Dancer under another name, and a card named Dancer with another Job.
		placeP1Forward(mw, makeJobCard("Kuja", "Earth", "Forward", "Dancer"));
		placeP1Forward(mw, makeJobCard("Dancer", "Earth", "Forward", "Entertainer"));
		placeP1Forward(mw, makeJobCard("Nobody", "Earth", "Forward", "Knight"));

		assertTrue(mw.icbGrantsImmunity(mw.p1ForwardCards.get(1), true, false, true, null),
				"Job Dancer, whatever it is called");
		assertTrue(mw.icbGrantsImmunity(mw.p1ForwardCards.get(2), true, false, true, null),
				"Card Name Dancer, whatever Job it has");
		assertFalse(mw.icbGrantsImmunity(mw.p1ForwardCards.get(3), true, false, true, null));
	}

	// =========================================================================================
	// The Emperor 20-092R: "The cost required for the Characters opponent controls to use action
	// abilities is increased by 《2》."
	//
	// The tax is generic CP, matching the printed 《2》, so it may be paid with any Element — the
	// exact inverse of the inline reduction, which removes generic entries and leaves the
	// Element-specific ones alone. Read off the opposing field: it taxes its controller's opponent.
	// =========================================================================================

	private static final String EMPEROR_20_092R =
			"The cost required for the Characters opponent controls to use action abilities is "
			+ "increased by 《2》.";

	@Test
	void theEmperorTaxesTheOpposingSideOnly() {
		MainWindow mw = new MainWindow();
		mw.p2BackupCards[0] = makeFieldAbilityCard("The Emperor", "Dark", "Backup", EMPEROR_20_092R);

		assertEquals(2, mw.actionAbilityCostIncreaseFor(true), "P1 pays the tax");
		assertEquals(0, mw.actionAbilityCostIncreaseFor(false), "its own controller does not");
	}

	@Test
	void theTaxIsGenericCpAddedOnTopOfTheAbilitysOwnElements() {
		ActionAbility ability = CardData.parseActionAbilities(
				"《Fire》《1》: Deal 1000 damage to all the Forwards.").get(0);
		assertEquals(2, ability.cpCost().size());

		ActionAbility taxed = ability.withIncreasedCp(2);

		assertEquals(4, taxed.cpCost().size());
		assertEquals(2, taxed.cpCost().stream().filter(String::isEmpty).count() - 1,
				"two generic entries added beside the ability's own one");
		assertTrue(taxed.cpCost().contains("Fire"), "the Element entry is untouched");
	}

	@Test
	void twoEmperorsStack() {
		MainWindow mw = new MainWindow();
		mw.p2BackupCards[0] = makeFieldAbilityCard("The Emperor", "Dark", "Backup", EMPEROR_20_092R);
		mw.p2BackupCards[1] = makeFieldAbilityCard("The Emperor II", "Dark", "Backup", EMPEROR_20_092R);

		assertEquals(4, mw.actionAbilityCostIncreaseFor(true));
	}

	@Test
	void aSilencedEmperorTaxesNothing() {
		MainWindow mw = new MainWindow();
		CardData emperor = makeFieldAbilityCard("The Emperor", "Dark", "Backup", EMPEROR_20_092R);
		mw.p2BackupCards[0] = emperor;
		mw.lostAbilitiesCards.add(emperor);

		assertEquals(0, mw.actionAbilityCostIncreaseFor(true));
	}

	// =========================================================================================
	// Machina 15-017H: "If you control 2 or less Forwards, Machina gains Brave and "When Machina
	// attacks, deal 4000 damage to all the Forwards opponent controls.""
	//
	// The same shape as Yumcax 18-067C's "Damage 3 -- Yumcax gains Brave and "…"" — a self grant
	// of a trait plus a quoted auto-ability — with a board condition where Yumcax has a damage
	// threshold. The difference is that a damage threshold is recorded on the FieldAbility at parse
	// time, while a Forward count moves during the turn and so is re-read on every lookup.
	// =========================================================================================

	private static final String MACHINA_15_017H =
			"If you control 2 or less Forwards, Machina gains Brave and \"When Machina attacks, "
			+ "deal 4000 damage to all the Forwards opponent controls.\"";

	@Test
	void machinaSplitsIntoAGateAndAGrant() {
		CardData.MaxForwardsGatedGrant gate = CardData.parseMaxForwardsGatedGrant(MACHINA_15_017H);

		assertNotNull(gate);
		assertEquals(2, gate.maxForwards());
		assertTrue(gate.remainder().startsWith("Machina gains Brave"));
		CardData.SelfGainsQuotedGrant grant =
				CardData.parseSelfGainsQuotedGrant(gate.remainder(), "Machina");
		assertNotNull(grant, "the remainder is an ordinary quoted self grant");
		assertTrue(grant.traits().contains(CardData.Trait.BRAVE));
		assertEquals(1, grant.abilityTexts().size());
	}

	@Test
	void machinaHasBraveOnlyWhileTheBoardIsSmall() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Machina", "Water", "Forward", MACHINA_15_017H));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE), "1 Forward is 2 or less");

		placeP1Forward(mw, makeForward("Ally", "Water", 2, 5000));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE), "2 is still 2 or less");

		placeP1Forward(mw, makeForward("Second Ally", "Water", 2, 5000));
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE), "3 is not");
	}

	@Test
	void theQuotedAbilityComesAndGoesWithTheSameGate() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Machina", "Water", "Forward", MACHINA_15_017H));
		CardData machina = mw.p1ForwardCards.get(0);

		assertEquals(1, mw.effectiveAutoAbilities(machina).size(),
				"the attack trigger is live while the gate holds");

		placeP1Forward(mw, makeForward("Ally", "Water", 2, 5000));
		placeP1Forward(mw, makeForward("Second Ally", "Water", 2, 5000));

		assertTrue(mw.effectiveAutoAbilities(machina).isEmpty(),
				"and gone once a third Forward joins — re-read, not cached");
	}

	@Test
	void theGateCountsOnlyTheControllersOwnForwards() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Machina", "Water", "Forward", MACHINA_15_017H));
		for (int i = 0; i < 4; i++) placeP2Forward(mw, makeForward("Enemy " + i, "Fire", 2, 5000));

		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE),
				"\"you control\" — the opponent's board is not counted");
	}

	// =========================================================================================
	// Five field abilities read straight off the card rather than through ActionResolver.
	//
	// Zidane 8-115L  "If you have 6 or more cards in your hand, Zidane cannot be blocked."
	// Kain 28-081L   "Damage 3 -- Kain gains +1000 power, Haste and First Strike."
	// Bartz 1-081R   "Bartz has all the jobs."
	// Squall 2-038H  "For each dull Character opponent controls, Squall gains +1000 power."
	// Susano 14-011H "If a Forward damaged by Susano, Lord of the Revel is put from the field into
	//                 the Break Zone on the same turn, remove it from the game instead."
	//
	// None of the five is an effect that resolves, so none goes through ActionResolver: each is a
	// standing property the engine queries while the card sits on the field. What they had in
	// common before this section is that every one of them fell a step short — Zidane's condition
	// had no unblockable arm, Kain's keywords were dropped because the power clause in front of
	// them broke the trait match, Bartz's rule was live but invisible to the coverage report,
	// Squall's counter had no source that counts the opponent's dull side, and Susano needed a
	// record of who dealt each Forward its damage that nothing was keeping.
	// =========================================================================================

	private static final String ZIDANE_8_115L =
			"If you have 6 or more cards in your hand, Zidane cannot be blocked.";
	private static final String KAIN_28_081L =
			"Damage 3 -- Kain gains +1000 power, Haste and First Strike.";
	private static final String BARTZ_1_081R = "Bartz has all the jobs.";
	private static final String SQUALL_2_038H =
			"For each dull Character opponent controls, Squall gains +1000 power.";
	private static final String SUSANO_14_011H =
			"If a Forward damaged by Susano, Lord of the Revel is put from the field into the "
			+ "Break Zone on the same turn, remove it from the game instead.";

	@Test
	void zidanesHandSizeConditionCarriesAnUnblockableArm() {
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(ZIDANE_8_115L, "Forward");

		assertEquals(1, boosts.size());
		IfControlBoost icb = boosts.get(0);
		assertEquals(6, icb.minOwnHandSize(), "a floor, not the ceiling maxOwnHandSize expresses");
		assertTrue(icb.cannotBeBlocked());
		assertEquals(0, icb.powerBonus(), "the printing grants no power");
		assertTrue(icb.grantedTraits().isEmpty(), "and no traits");
		assertEquals("Zidane", icb.targetCardName());
	}

	@Test
	void galufsGainsLineIsStillReadAsAGrantAndNotAsZidanes() {
		// The two share the "If you have N or more cards in your hand," opening, so the branch added
		// for Zidane must not reach text that ends in a grant.
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(
				"If you have 4 or more cards in your hand, Galuf gains +2000 power.", "Forward");

		assertEquals(1, boosts.size());
		assertEquals(2000, boosts.get(0).powerBonus());
		assertFalse(boosts.get(0).cannotBeBlocked());
	}

	@Test
	void zidaneBecomesUnblockableOnlyAtSixCards() {
		MainWindow mw = new MainWindow();
		CardData zidane = makeGrantForward("Zidane", "Water", ZIDANE_8_115L);
		placeP1Forward(mw, zidane);

		fillP1Hand(mw, 5);
		assertFalse(mw.attackerConditionallyUnblockable(zidane, true), "5 is short of 6");
		fillP1Hand(mw, 6);
		assertTrue(mw.attackerConditionallyUnblockable(zidane, true), "at 6 the block is off");
		fillP1Hand(mw, 9);
		assertTrue(mw.attackerConditionallyUnblockable(zidane, true), "and stays off above it");
	}

	@Test
	void zidanesGrantReachesNobodyElse() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeGrantForward("Zidane", "Water", ZIDANE_8_115L));
		CardData ally = makeForward("Ally", "Water", 3, 7000);
		placeP1Forward(mw, ally);
		fillP1Hand(mw, 8);

		assertFalse(mw.attackerConditionallyUnblockable(ally, true),
				"the grant names Zidane, so it is Zidane's alone");
	}

	@Test
	void kainsPowerClauseNoLongerSwallowsHisKeywords() {
		List<FieldAbility> fas = CardData.parseFieldAbilities(KAIN_28_081L, "Forward");

		assertEquals(1, fas.size());
		FieldAbility fa = fas.get(0);
		assertEquals(3, fa.damageThreshold(), "the \"Damage 3 --\" prefix is lifted onto the gate");
		assertEquals(1000, CardData.parseSelfPowerGrant(fa.effectText(), "Kain"));
		assertEquals(EnumSet.of(CardData.Trait.HASTE, CardData.Trait.FIRST_STRIKE),
				CardData.parseSelfTraitGrant(fa.effectText(), "Kain"),
				"both keywords, read from the same sentence as the power");
	}

	@Test
	void aSelfTraitGrantStillRejectsAnotherCardsName() {
		assertTrue(CardData.parseSelfTraitGrant("Kain gains +1000 power, Haste and First Strike.",
				"Cecil").isEmpty(), "the optional power clause must not loosen the name check");
	}

	@Test
	void kainsPowerAndKeywordsArriveTogetherAtDamageThree() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Kain", "Lightning", "Forward", KAIN_28_081L));

		assertEquals(7000, mw.effectiveP1ForwardPower(0), "below the gate, the printed power stands");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));

		giveP1Damage(mw, 3);

		assertEquals(8000, mw.effectiveP1ForwardPower(0));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "the half that used to go missing");
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));
	}

	@Test
	void bartzsAllJobsRuleIsReadableFromItsTextAlone() {
		assertTrue(CardData.isHasAllJobsAbility(BARTZ_1_081R));
		assertTrue(CardData.isHasAllJobsAbility("  Bartz has all the jobs  "),
				"trimmed before matching, as every other text-level predicate is");
		assertFalse(CardData.isHasAllJobsAbility("Bartz has the Jobs of the Forwards you control."),
				"its neighbour reads the board and is a different rule");
		assertFalse(CardData.isHasAllJobsAbility(null));
	}

	@Test
	void theAllJobsCardQueryAndTheTextPredicateAgree() {
		CardData bartz = makeFieldAbilityForward("Bartz", BARTZ_1_081R);

		assertTrue(bartz.hasAllJobs());
		assertTrue(CardData.isHasAllJobsAbility(bartz.fieldAbilities().get(0).effectText()));
	}

	@Test
	void squallCountsTheOpponentsDullCharacters() {
		List<ScalingSelfPowerBoost> boosts =
				CardData.parseScalingSelfPowerBoosts(SQUALL_2_038H, "Forward", "Squall");

		assertEquals(1, boosts.size());
		assertEquals(ScalingSelfPowerBoost.Source.OPPONENT_DULL_CHARACTERS, boosts.get(0).source());
		assertEquals(1000, boosts.get(0).perUnit());
		assertEquals(1, boosts.get(0).groupSize());
		assertTrue(CardData.parseFieldAbilities(SQUALL_2_038H, "Forward").isEmpty(),
				"claimed as a scaling boost, so it is not also reported as an unparsed field ability");
	}

	@Test
	void squallsBoostTracksTheOpposingBoardAsItDulls() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeScalingSelfForward("Squall", "Ice", 8000, SQUALL_2_038H));
		placeP2Forward(mw, makeForward("Enemy Forward", "Fire", 3, 7000));
		mw.placeP2CardInFirstBackupSlot(makeForward("Enemy Backup", "Fire", 2, 1000));

		mw.p2ForwardStates.set(0, CardState.ACTIVE);
		mw.p2BackupStates[0] = CardState.ACTIVE;
		assertEquals(8000, mw.effectiveP1ForwardPower(0), "nothing dull, nothing counted");

		mw.p2ForwardStates.set(0, CardState.DULL);
		assertEquals(9000, mw.effectiveP1ForwardPower(0));

		// "Character" spans the Backup row too — which is the point of the attack trigger printed
		// beside this line, since it dulls exactly those Backups.
		mw.p2BackupStates[0] = CardState.DULL;
		assertEquals(10000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void squallIgnoresHisOwnSidesDullCharacters() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeScalingSelfForward("Squall", "Ice", 8000, SQUALL_2_038H));
		placeP1Forward(mw, makeForward("Friendly", "Ice", 3, 7000));
		mw.p1ForwardStates.set(1, CardState.DULL);

		assertEquals(8000, mw.effectiveP1ForwardPower(0), "\"opponent controls\" — not your own row");
	}

	@Test
	void susanosRedirectIsReadOnlyOffItsOwnCarrier() {
		CardData susano = makeFieldAbilityForward("Susano, Lord of the Revel", SUSANO_14_011H);
		assertTrue(AutoAbilityTriggers.hasDamagedBySelfFieldToBzRfg(susano),
				"the comma in the name must not truncate the capture");

		CardData impostor = makeFieldAbilityForward("Bystander", SUSANO_14_011H);
		assertFalse(AutoAbilityTriggers.hasDamagedBySelfFieldToBzRfg(impostor),
				"a card naming someone else's damage does not get the redirect");
	}

	/** Seats Susano for P1 and a victim for P2, with Susano credited as the ability source. */
	private static void susanoBoard(MainWindow mw, CardData susano, CardData victim) {
		placeP1Forward(mw, susano);
		placeP2Forward(mw, victim);
		mw.currentAbilitySource     = susano;
		mw.currentAbilitySourceIsP1 = true;
	}

	@Test
	void aForwardSusanoDamagedIsRemovedFromTheGameRatherThanBroken() {
		MainWindow mw = new MainWindow();
		CardData susano = makeFieldAbilityForward("Susano, Lord of the Revel", SUSANO_14_011H);
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		susanoBoard(mw, susano, victim);

		mw.applyDamageToForward(false, 0, 9000, true, false);

		assertTrue(mw.gameState.getP2PermanentRfp().contains(victim), "removed from the game");
		assertFalse(mw.gameState.getP2BreakZone().contains(victim), "and never reached the Break Zone");
	}

	@Test
	void aForwardSomebodyElseDamagedGoesToTheBreakZone() {
		MainWindow mw = new MainWindow();
		CardData susano = makeFieldAbilityForward("Susano, Lord of the Revel", SUSANO_14_011H);
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		susanoBoard(mw, susano, victim);
		mw.currentAbilitySource = makeForward("Someone Else", "Fire", 3, 7000);

		mw.applyDamageToForward(false, 0, 9000, true, false);

		assertTrue(mw.gameState.getP2BreakZone().contains(victim),
				"the redirect is owed to Susano's damage and to nothing else");
		assertFalse(mw.gameState.getP2PermanentRfp().contains(victim));
	}

	@Test
	void aSilencedSusanoRedirectsNothing() {
		MainWindow mw = new MainWindow();
		CardData susano = makeFieldAbilityForward("Susano, Lord of the Revel", SUSANO_14_011H);
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		susanoBoard(mw, susano, victim);
		mw.lostAbilitiesCards.add(susano);

		mw.applyDamageToForward(false, 0, 9000, true, false);

		assertTrue(mw.gameState.getP2BreakZone().contains(victim));
	}

	@Test
	void theDamageRecordIsKeptUntilTheDamagedForwardIsSeatedAgain() {
		MainWindow mw = new MainWindow();
		CardData susano = makeFieldAbilityForward("Susano, Lord of the Revel", SUSANO_14_011H);
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		susanoBoard(mw, susano, victim);

		mw.applyDamageToForward(false, 0, 3000, true, false);
		assertTrue(mw.wasDamagedBy(victim, susano), "non-lethal damage still records");

		// Cleared as the card is seated, not as it departs: the readers — this replacement and the
		// break-zone triggers behind it — all run on the way out.
		mw.forgetDamageRecordFor(victim);
		assertFalse(mw.wasDamagedBy(victim, susano),
				"a card that changed zones is a new object and carries none of the old damage");
	}

	// =========================================================================================
	// "When a Forward damaged by [self] is put from the field into the Break Zone on the same
	// turn, [effect]" — the trigger half of the family whose replacement half is Susano 14-011H.
	//
	// Galuf 15-066C, Tifa 23-012C  gain 《C》
	// Firion 16-120C               draw 2 cards
	// Delita 16-014R               gain 《C》, and over Characters rather than Forwards
	// Machina 3-022H               choose 1 Forward opponent controls, deal it 4000 damage
	// Zhuyu 5-011H                 activate itself and attack once more
	// Bahamut 24-015C              deal the opponent 1 point, and only for their Forwards
	// Cid Highwind 1-072R/1-073C   mill the opponent 2, worded "that took damage from" instead
	// Morrow 11-013R               Zhuyu's effect, handed to itself in quotes behind Damage 6
	// Palom 2-016R                 this trigger OR "deals damage to your opponent"
	//
	// Every effect already parsed; what none of them had was a trigger. AUTO_ABILITY_PATTERN's
	// break-zone arm stopped at "Break Zone" and then demanded the comma that "on the same turn"
	// stands in front of, so the whole sentence failed to match and the ability was dropped.
	//
	// The subject is what separates this from the plain break-zone trigger: it asks who dealt the
	// damage, which no filter over the departing card can answer. That is what
	// MainWindow.damagedBySourcesThisTurn is for, and why the record is cleared as a card arrives
	// on the field rather than as it leaves — these triggers fire on the way out and would find it
	// already gone.
	// =========================================================================================

	private static final String GALUF_15_066C =
			"When a Forward damaged by Galuf is put from the field into the Break Zone on the same turn, gain 《C》.";
	private static final String FIRION_16_120C =
			"When a Forward damaged by Firion is put from the field into the Break Zone on the same turn, draw 2 cards.";
	private static final String DELITA_16_014R =
			"When a Character damaged by Delita is put from the field into the Break Zone on the same turn, gain 《C》.";
	private static final String MACHINA_3_022H =
			"When the Forward damaged by Machina is put from the field into the Break Zone on the same turn, "
			+ "choose 1 Forward opponent controls. Deal it 4000 damage.";
	private static final String BAHAMUT_24_015C =
			"When a Forward opponent controls damaged by Bahamut is put from the field into the Break Zone "
			+ "on the same turn, Bahamut deals your opponent 1 point of damage.";
	private static final String CID_HIGHWIND_1_072R =
			"When the Forward that took damage from Cid Highwind is put from the field into the Break Zone "
			+ "on the same turn, your opponent puts the top 2 cards of his/her deck into the Break Zone.";
	private static final String MORROW_11_013R =
			"Damage 6 -- Morrow gains +2000 power and \"When the Forward damaged by Morrow is put from the "
			+ "field into the Break Zone on the same turn, activate Morrow. Morrow can attack once more this turn.\"";
	private static final String PALOM_2_016R =
			"When Palom deals damage to your opponent, or when the Forward damaged by Palom is put from the "
			+ "field into the Break Zone during the same turn, you may put Palom into the Break Zone. "
			+ "If you do so, search for 1 Card Name Palom, and play it onto the field.";

	/** The single auto-ability {@code text} parses to. */
	private static AutoAbility onlyAuto(String text) {
		List<AutoAbility> autos = CardData.parseAutoAbilities(text);
		assertEquals(1, autos.size(), "expected exactly one auto-ability from: " + text);
		return autos.get(0);
	}

	@Test
	void theWholeFamilyParsesToOneTriggerWithItsDamagerNamed() {
		Map<String, String> subjects = new LinkedHashMap<>();
		subjects.put(GALUF_15_066C,   "a Forward damaged by Galuf");
		subjects.put(FIRION_16_120C,  "a Forward damaged by Firion");
		subjects.put(DELITA_16_014R,  "a Character damaged by Delita");
		subjects.put(MACHINA_3_022H,  "the Forward damaged by Machina");
		subjects.put(BAHAMUT_24_015C, "a Forward opponent controls damaged by Bahamut");
		subjects.put(CID_HIGHWIND_1_072R, "the Forward that took damage from Cid Highwind");
		for (Map.Entry<String, String> e : subjects.entrySet()) {
			AutoAbility aa = onlyAuto(e.getKey());
			assertEquals("damaged card put into break zone", aa.trigger(), e.getValue());
			assertEquals(e.getValue(), aa.triggerCard());
		}
	}

	@Test
	void everyEffectInTheFamilyStillReachesTheResolver() {
		// The trigger was the only missing half — none of these effects needed new wiring.
		for (String text : List.of(GALUF_15_066C, FIRION_16_120C, DELITA_16_014R,
				MACHINA_3_022H, BAHAMUT_24_015C, CID_HIGHWIND_1_072R)) {
			AutoAbility aa = onlyAuto(text);
			CardData src = makeForward("Src", "Fire", 3, 7000);
			assertNotNull(ActionResolver.parse(aa.effectText(), src), aa.effectText());
		}
	}

	@Test
	void cidHighwindFiresOnTheSameEventFromTheOtherEnd() {
		// "the Forward that took damage from Cid Highwind" says what "a Forward damaged by Galuf"
		// says with the departing card in the subject position. One trigger, not two: without the
		// second wording these two would have fallen through to the plain break-zone trigger, whose
		// subject matcher cannot answer them — parsed on paper and dead in play.
		MainWindow mw = new MainWindow();
		CardData cid = makeAutoAbilityForward("Cid Highwind", "Wind", 7000, CID_HIGHWIND_1_072R);
		placeP2Forward(mw, cid);
		CardData victim = makeForward("Victim", "Ice", 3, 7000);
		placeP1Forward(mw, victim);

		damage(mw, cid, victim, true);
		breakAndDispatch(mw, victim, true);

		assertEquals(List.of(cid), triggeredSources(mw));
	}

	@Test
	void thePlainBreakZoneTriggerIsUntouched() {
		// The arm this widened is shared with every "is put from the field into the Break Zone"
		// printing, so the tail has to stay optional in fact and not only in intent.
		AutoAbility aa = onlyAuto(DARK_KNIGHT_1_055C);

		assertEquals("put into break zone", aa.trigger());
		assertEquals("Dark Knight", aa.triggerCard());
	}

	@Test
	void morrowsQuotedCopyOfTheTriggerParsesToo() {
		CardData.SelfGainsQuotedGrant grant =
				CardData.parseSelfGainsQuotedGrant(
						CardData.parseFieldAbilities(MORROW_11_013R, "Forward").get(0).effectText(), "Morrow");

		assertNotNull(grant, "the grant declines whole when its quoted clause has no trigger");
		assertEquals(1, grant.abilityTexts().size());
		assertEquals("damaged card put into break zone",
				onlyAuto(grant.abilityTexts().get(0)).trigger());
	}

	@Test
	void morrowOnlyCarriesTheTriggerOnceTheDamageGateOpens() {
		MainWindow mw = new MainWindow();
		CardData morrow = makeFieldAbilityCard("Morrow", "Fire", "Forward", MORROW_11_013R);
		placeP1Forward(mw, morrow);

		assertTrue(mw.effectiveAutoAbilities(morrow).isEmpty(), "below Damage 6 it has no trigger");
		giveP1Damage(mw, 6);
		assertEquals(List.of("damaged card put into break zone"),
				mw.effectiveAutoAbilities(morrow).stream().map(AutoAbility::trigger).toList());
	}

	@Test
	void palomsTwoAlternativeTriggersBecomeTwoAbilitiesSharingOneEffect() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(PALOM_2_016R);

		assertEquals(2, autos.size(), "\"When A, or when B\" is two triggers, not one");
		assertEquals("deals damage to opponent", autos.get(0).trigger());
		assertEquals("damaged card put into break zone", autos.get(1).trigger());
		assertEquals(autos.get(0).effectText(), autos.get(1).effectText(),
				"both arms carry the whole shared effect — the first used to carry the word \"or\"");
		assertTrue(autos.get(0).youMay(), "and the \"you may\" in front of it");
		assertTrue(autos.get(1).youMay());
	}

	/**
	 * Takes {@code victim} off its Forward row and runs the break-zone dispatch, as a break does.
	 * Like {@link #broken}, this drops the card from the row without touching the parallel per-slot
	 * lists, so nothing may be seated on that row afterwards.
	 */
	private static void breakAndDispatch(MainWindow mw, CardData victim, boolean victimIsP1) {
		(victimIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards).remove(victim);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBreakZone(victim, victimIsP1, Set.of());
	}

	@Test
	void galufFiresForTheForwardHeDamagedAndForNoOther() {
		MainWindow mw = new MainWindow();
		CardData galuf = makeAutoAbilityForward("Galuf", "Fire", 7000, GALUF_15_066C);
		placeP2Forward(mw, galuf);
		CardData victim    = makeForward("Victim", "Ice", 3, 7000);
		CardData bystander = makeForward("Bystander", "Ice", 3, 7000);
		placeP1Forward(mw, victim);
		placeP1Forward(mw, bystander);
		damage(mw, galuf, victim, true);

		breakAndDispatch(mw, bystander, true);
		assertEquals(List.of(), triggeredSources(mw), "Galuf never touched it");

		breakAndDispatch(mw, victim, true);
		assertEquals(List.of(galuf), triggeredSources(mw), "this one he did");
	}

	@Test
	void aSecondGalufThatDealtNoDamageDoesNotFire() {
		MainWindow mw = new MainWindow();
		CardData dealer = makeAutoAbilityForward("Galuf", "Fire", 7000, GALUF_15_066C);
		placeP2Forward(mw, dealer);
		// The second copy sits opposite because the uniqueness rule bars two of one name on the
		// same side. Galuf's subject names no controller, so this one watches the same Forward.
		CardData idler = makeAutoAbilityForward("Galuf", "Fire", 7000, GALUF_15_066C);
		placeP1Forward(mw, idler);
		CardData victim = makeForward("Victim", "Ice", 3, 7000);
		placeP1Forward(mw, victim);

		damage(mw, dealer, victim, true);

		assertTrue(mw.wasDamagedBy(victim, dealer));
		assertFalse(mw.wasDamagedBy(victim, idler),
				"CardData is a record, so a value compare would hand the bystander the same credit");

		breakAndDispatch(mw, victim, true);
		assertEquals(List.of(dealer), triggeredSources(mw),
				"\"damaged by Galuf\" is this Galuf, not any Galuf");
	}

	@Test
	void bahamutWatchesOnlyTheOpponentsForwards() {
		MainWindow mw = new MainWindow();
		CardData bahamut = makeAutoAbilityForward("Bahamut", "Fire", 9000, BAHAMUT_24_015C);
		placeP2Forward(mw, bahamut);
		CardData friendly = makeForward("Friendly", "Fire", 3, 7000);
		placeP2Forward(mw, friendly);
		CardData enemy = makeForward("Enemy", "Ice", 3, 7000);
		placeP1Forward(mw, enemy);
		damage(mw, bahamut, friendly, false);
		damage(mw, bahamut, enemy, true);

		breakAndDispatch(mw, friendly, false);
		assertEquals(List.of(), triggeredSources(mw), "\"opponent controls\" excludes his own side");

		breakAndDispatch(mw, enemy, true);
		assertEquals(List.of(bahamut), triggeredSources(mw));
	}

	@Test
	void delitasCharacterSubjectReachesAMonsterToo() {
		MainWindow mw = new MainWindow();
		CardData delita = makeAutoAbilityForward("Delita", "Ice", 8000, DELITA_16_014R);
		placeP2Forward(mw, delita);
		CardData beast = makeFieldAbilityCard("Beast", "Fire", "Monster", "");
		mw.gameState.getIdentity().put(beast, true);
		mw.placeCardInMonsterZone(beast);

		mw.currentAbilitySource = delita;
		mw.applyDamageToMonster(true, mw.p1MonsterCards.indexOf(beast), 1000, false);
		mw.currentAbilitySource = null;
		mw.p1MonsterCards.remove(beast);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBreakZone(beast, true, Set.of());

		assertEquals(List.of(delita), triggeredSources(mw),
				"a Monster is a Character, and its damage is recorded on the same path");
	}

	@Test
	void firionDoesNotFireForAForwardHeOnlyWatched() {
		MainWindow mw = new MainWindow();
		CardData firion = makeAutoAbilityForward("Firion", "Fire", 7000, FIRION_16_120C);
		placeP2Forward(mw, firion);
		CardData other = makeForward("Someone Else", "Fire", 3, 7000);
		placeP2Forward(mw, other);
		CardData victim = makeForward("Victim", "Ice", 3, 7000);
		placeP1Forward(mw, victim);

		damage(mw, other, victim, true);
		breakAndDispatch(mw, victim, true);

		assertEquals(List.of(), triggeredSources(mw), "somebody else's damage is not Firion's");
	}

	@Test
	void aReplayedForwardCarriesNoneOfItsOldDamage() {
		MainWindow mw = new MainWindow();
		CardData galuf = makeAutoAbilityForward("Galuf", "Fire", 7000, GALUF_15_066C);
		placeP2Forward(mw, galuf);
		CardData victim = makeForward("Victim", "Ice", 3, 7000);
		placeP1Forward(mw, victim);
		damage(mw, galuf, victim, true);
		assertTrue(mw.wasDamagedBy(victim, galuf));

		// Broken and replayed from the Break Zone: the same CardData is seated again, and the
		// rules treat that as a new object.
		mw.breakP1Forward(0);
		assertEquals(List.of(galuf), triggeredSources(mw), "the break it was damaged for fires");
		placeP1Forward(mw, victim);

		assertFalse(mw.wasDamagedBy(victim, galuf),
				"seating a card forgets what its previous incarnation took");
	}

	// =========================================================================================
	// Four standing rules a card states about itself or about its side of the board.
	//
	// Cloud 21-090R  "If you control a Card Name Lann or a Card Name Reynn, the cost required to
	//                 cast Cloud can be paid with CP of any Element."
	// Terra 1-046H   "Terra cannot be chosen by opponent's Summons."
	// Cloud 1-187S   "Each time a Forward you control attacks, it gains +1000 power until the end
	//                 of the turn."
	// Neon 21-011H   "If a Fire Forward or a Category SOPFFO Forward you control deals damage to a
	//                 Forward, the damage increases by 1000 instead."
	//
	// Each fell a different step short. Cloud 21-090R's sentence carries a payment permission and
	// no discount at all, which the cost pattern required, and names two cards where the condition
	// read one. Terra's omits the "your" every other printing of that sentence has — and behind
	// that, nothing was reading the sentence at all: it parsed as an effect, and a field ability is
	// never resolved. Cloud 1-187S opens with "Each time" rather than "When", and names a subject
	// the attack watcher had no case for. Neon's adds a Category arm to a pattern that knew only
	// Elements.
	// =========================================================================================

	private static final String CLOUD_21_090R =
			"If you control a Card Name Lann  or a Card Name Reynn , the cost required to cast Cloud "
			+ "can be paid with CP of any Element.";
	private static final String TERRA_1_046H = "Terra cannot be chosen by opponent's Summons.";
	private static final String CLOUD_1_187S =
			"Each time a Forward you control attacks, it gains +1000 power until the end of the turn.";
	private static final String NEON_21_011H =
			"If a Fire Forward or a Category SOPFFO  Forward you control deals damage to a Forward, "
			+ "the damage increases by 1000 instead.";

	/** Cloud 21-090R as a 2-cost hand card carrying its own cost modifier. */
	private static CardData makeWoffCloud() {
		return new CardData(null, "Cloud", "Lightning", 2, 5000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(CLOUD_21_090R, "Forward"),
				List.of(), List.of(), List.of(), List.of(),
				CardData.parseSelfCostModifiers(CLOUD_21_090R),
				List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, "WOFF", null, CLOUD_21_090R);
	}

	@Test
	void cloudsPermissionParsesWithoutADiscountToRideOn() {
		List<SelfCostModifier> mods = CardData.parseSelfCostModifiers(CLOUD_21_090R);

		assertEquals(1, mods.size());
		SelfCostModifier mod = mods.get(0);
		assertTrue(mod.anyElement(), "the permission is the whole of what the sentence grants");
		assertEquals(0, mod.amountPerUnit(), "and there is no discount beside it");
		assertEquals(SelfCostModifier.ScalingType.IF_CONTROL_NAME_OR_NAME, mod.scalingType());
		assertEquals("Lann", mod.param1());
		assertEquals("Reynn", mod.param2(),
				"two names, not one called \"Lann or a Card Name Reynn\"");
	}

	@Test
	void eitherTwinOpensCloudsPermissionAndNeitherChangesHisCost() {
		MainWindow mw = new MainWindow();
		CardData cloud = makeWoffCloud();

		assertEquals(2, mw.effectiveCastCost(cloud));
		assertFalse(mw.selfGrantsAnyElement(cloud), "neither twin on the field");

		placeP1Forward(mw, makeForward("Lann", "Wind", 2, 5000));
		assertTrue(mw.selfGrantsAnyElement(cloud), "Lann alone answers it");
		assertEquals(2, mw.effectiveCastCost(cloud), "the sentence discounts nothing");

		MainWindow other = new MainWindow();
		placeP1Forward(other, makeForward("Reynn", "Wind", 2, 5000));
		assertTrue(other.selfGrantsAnyElement(makeWoffCloud()), "and so does Reynn alone");
	}

	@Test
	void aBystanderDoesNotOpenCloudsPermission() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Tama", "Wind", 2, 5000));

		assertFalse(mw.selfGrantsAnyElement(makeWoffCloud()));
	}

	@Test
	void tifasSingleNameConditionStillReadsAsOne() {
		// The two-name branch runs first, so the one-name printing has to survive it.
		SelfCostModifier mod = CardData.parseSelfCostModifiers(TIFA_11_071L).get(0);

		assertEquals(SelfCostModifier.ScalingType.IF_CONTROL_NAME, mod.scalingType());
		assertEquals("Cloud", mod.param1());
	}

	@Test
	void terrasImmunityIsReadOffHerPrintingRatherThanResolved() {
		CardData terra = makeFieldAbilityCard("Terra", "Ice", "Forward", TERRA_1_046H);

		assertTrue(ActionResolver.hasCannotBeChosenByOppFieldAbility(terra, true, DMG_GATES_MET),
				"the printing omits \"your\", which is why the qualifier is optional");
		assertFalse(ActionResolver.hasCannotBeChosenByOppFieldAbility(terra, false, DMG_GATES_MET),
				"it names Summons, so an ability may still choose her");
	}

	@Test
	void terraIsUnchoosableByTheOpponentsSummonAndChoosableByHerOwnControllers() {
		MainWindow mw = new MainWindow();
		CardData terra = makeFieldAbilityCard("Terra", "Ice", "Forward", TERRA_1_046H);
		placeP2Forward(mw, terra);
		CardData chooser = makeForward("Chooser", "Fire", 3, 7000);

		assertTrue(mw.isProtectedFromChoice(terra, false, true, true, chooser),
				"P1's Summon cannot choose her");
		assertFalse(mw.isProtectedFromChoice(terra, false, true, false, chooser),
				"P1's ability still can — the printing names Summons alone");
		assertFalse(mw.isProtectedFromChoice(terra, false, false, true, chooser),
				"and her own controller is not the opponent");
	}

	@Test
	void theScopeWordDecidesWhichHalfOfTheImmunityApplies() {
		CardData seiryu = makeFieldAbilityCard("Seiryu", "Water", "Forward",
				"Seiryu cannot be chosen by your opponent's abilities.");
		assertFalse(ActionResolver.hasCannotBeChosenByOppFieldAbility(seiryu, true, DMG_GATES_MET));
		assertTrue(ActionResolver.hasCannotBeChosenByOppFieldAbility(seiryu, false, DMG_GATES_MET));

		CardData fina = makeFieldAbilityCard("Fina", "Water", "Forward",
				"Fina cannot be chosen by your opponent's Summons or abilities.");
		assertTrue(ActionResolver.hasCannotBeChosenByOppFieldAbility(fina, true, DMG_GATES_MET));
		assertTrue(ActionResolver.hasCannotBeChosenByOppFieldAbility(fina, false, DMG_GATES_MET));
	}

	@Test
	void aQualifiedImmunityIsNotClaimedAsABlanketOne() {
		// Both of these continue past the keyword with a clause that narrows the immunity. A
		// scanning matcher would stop at "abilities" and hand them protection they do not print;
		// the reader is anchored precisely so it cannot.
		CardData bartz = makeFieldAbilityCard("Bartz", "Wind", "Forward",
				"Bartz cannot be chosen by your opponent's Summons or abilities that share its Element.");
		assertFalse(ActionResolver.hasCannotBeChosenByOppFieldAbility(bartz, true, DMG_GATES_MET));
		assertFalse(ActionResolver.hasCannotBeChosenByOppFieldAbility(bartz, false, DMG_GATES_MET));

		CardData garland = makeFieldAbilityCard("Jack Garland", "Dark", "Forward",
				"Jack Garland cannot be chosen by your opponent's abilities of Characters with the named Job.");
		assertFalse(ActionResolver.hasCannotBeChosenByOppFieldAbility(garland, false, DMG_GATES_MET));
	}

	@Test
	void anImmunityNamingAnotherCardIsNotThisCardsOwn() {
		CardData impostor = makeFieldAbilityCard("Bystander", "Ice", "Forward", TERRA_1_046H);

		assertFalse(ActionResolver.hasCannotBeChosenByOppFieldAbility(impostor, true, DMG_GATES_MET),
				"a card's own name in its own text means that card");
	}

	@Test
	void cloudsEachTimeOpenerIsTheSameTriggerWordAsWhen() {
		AutoAbility aa = onlyAuto(CLOUD_1_187S);

		assertEquals("other forward attacks", aa.trigger());
		assertEquals("a Forward you control", aa.triggerCard());
		assertEquals("it gains +1000 power until the end of the turn.", aa.effectText());
		assertTrue(CardData.parseFieldAbilities(CLOUD_1_187S, "Forward").isEmpty(),
				"claimed as an auto-ability, so not also listed as an unparsed field ability");
	}

	@Test
	void cloudBoostsEveryAttackerOnHisSideIncludingHimself() {
		MainWindow mw = new MainWindow();
		CardData cloud = makeAutoAbilityForward("Cloud", "Fire", 9000, CLOUD_1_187S);
		placeP1Forward(mw, cloud);
		CardData ally = makeForward("Ally", "Fire", 3, 7000);
		placeP1Forward(mw, ally);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(ally, true);
		assertEquals(8000, mw.effectiveP1ForwardPower(1), "the ally attacked and gained +1000");
		assertEquals(9000, mw.effectiveP1ForwardPower(0), "Cloud did not attack, so Cloud gained nothing");

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(cloud, true);
		assertEquals(10000, mw.effectiveP1ForwardPower(0),
				"\"a Forward you control\" excludes nobody — Cloud answers his own subject");
	}

	@Test
	void cloudDoesNotBoostTheOpponentsAttackers() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeAutoAbilityForward("Cloud", "Fire", 9000, CLOUD_1_187S));
		CardData enemy = makeForward("Enemy", "Ice", 3, 7000);
		placeP2Forward(mw, enemy);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(enemy, false);

		assertEquals(7000, mw.effectiveP2ForwardPower(0), "\"you control\" is Cloud's side, not theirs");
	}

	@Test
	void neonsCategoryArmQualifiesTheSameBoostAsHisElementArm() {
		Matcher m = AutoAbilityTriggers.FA_ELEMENT_FORWARD_DAMAGE_BOOST.matcher(NEON_21_011H);

		assertTrue(m.find());
		assertEquals("Fire", m.group("element"));
		assertEquals("SOPFFO", m.group("category"));
		assertEquals("1000", m.group("amount"));
	}

	@Test
	void theElementOnlyPrintingStillParsesWithNoCategoryArm() {
		Matcher m = AutoAbilityTriggers.FA_ELEMENT_FORWARD_DAMAGE_BOOST.matcher(
				"If a Fire Forward you control deals damage to a Forward, "
				+ "the damage increases by 1000 instead.");

		assertTrue(m.find());
		assertEquals("Fire", m.group("element"));
		assertNull(m.group("category"), "the arm is optional, not defaulted");
	}

	/** A Forward carrying {@code category} in its first category slot. */
	private static CardData makeCategoryFwd(String name, String element, String category) {
		return new CardData(null, name, element, 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, category, null, "");
	}

	@Test
	void neonBoostsEitherArmAndNeitherTwice() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Neon", "Fire", "Forward", NEON_21_011H));

		assertEquals(1000, mw.friendlyElementForwardCombatBoost(
				makeCategoryFwd("Firestarter", "Fire", "XV"), true), "the Element arm");
		assertEquals(1000, mw.friendlyElementForwardCombatBoost(
				makeCategoryFwd("Ash", "Wind", "SOPFFO"), true), "the Category arm");
		assertEquals(1000, mw.friendlyElementForwardCombatBoost(
				makeCategoryFwd("Jack Garland", "Fire", "SOPFFO"), true),
				"both arms at once is still one boost — they qualify the same +1000");
		assertEquals(0, mw.friendlyElementForwardCombatBoost(
				makeCategoryFwd("Stranger", "Wind", "XV"), true), "and neither arm answers this one");
	}

	// =========================================================================================
	// AI damage targeting: which Forward the CPU aims a "Choose 1 Forward. Deal it N damage."
	// effect at, and when it holds such an ability instead of spending a card on it. The bug this
	// section pins: a Black Mage put itself into the Break Zone for 5000 damage and the shuffle
	// aimed it at a 7000-power Forward (5000 printed, boosted) standing next to a 5000-power one
	// it would have broken outright.
	// =========================================================================================

	private static final String BLACK_MAGE_DAMAGE_ABILITY =
			"《Dull》, put Black Mage into the Break Zone: Choose 1 Forward. Deal it 5000 damage.";

	/** The one Forward the AI picked for {@code effectText}, resolving as P2. */
	private static CardData aiDamagePick(MainWindow mw, String effectText) {
		CardData source = makeForward("Source", "Fire", 2, 5000);
		List<ForwardTarget> picked = ActionResolver.preSelectTargets(
				effectText, source, 0, mw.buildGameContext(false));
		assertNotNull(picked, "a \"Choose 1 Forward\" effect selects its target at activation");
		assertEquals(1, picked.size(), "one Forward chosen");
		ForwardTarget t = picked.get(0);
		assertTrue(t.isP1(), "a damage effect is aimed across the field");
		return mw.p1ForwardCards.get(t.idx());
	}

	@Test
	void theDamageClauseAmountIsReadOffTheChooseText() {
		assertEquals(5000, ActionResolver.chooseTargetDamageAmount(
				"Choose 1 Forward. Deal it 5000 damage."));
		assertEquals(9000, ActionResolver.chooseTargetDamageAmount(
				"Choose 1 Forward opponent controls. Deal it 9000 damage."));
		assertEquals(3000, ActionResolver.chooseTargetDamageAmount(
				"Choose up to 2 Forwards. Deal them 3000 damage."));
		assertEquals(5000, ActionResolver.chooseTargetDamageAmount(
				"Choose 1 Forward. Deal it 5000 damage. If you control 3 Fire Characters, deal it "
				+ "9000 damage instead."),
				"the base amount is the one every branch is sure to deal");
		assertEquals(0, ActionResolver.chooseTargetDamageAmount(
				"Choose 1 Forward. Deal it damage equal to its power."),
				"an amount computed at resolution time cannot be read off the text");
		assertEquals(0, ActionResolver.chooseTargetDamageAmount("Choose 1 Forward. Break it."));
		assertEquals(0, ActionResolver.chooseTargetDamageAmount(null));
	}

	@Test
	void aiAimsDamageAtTheForwardItBreaksRatherThanTheBoostedOne() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Urianger", "Ice", 3, 5000));
		placeP1Forward(mw, makeForward("Papalymo", "Ice", 3, 5000));
		mw.p1ForwardPowerBoost.set(0, 2000);   // Urianger stands at 7000 and survives the hit

		// Repeated because the pick is shuffled among equally good choices: one run passing could
		// be luck, twenty cannot.
		for (int i = 0; i < 20; i++)
			assertEquals("Papalymo", aiDamagePick(mw, "Choose 1 Forward. Deal it 5000 damage.").name(),
					"5000 damage goes to the Forward it breaks, not the one boosted past it");
	}

	@Test
	void amongBreakableForwardsTheAiTakesTheBiggest() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Chocobo", "Wind", 1, 3000));
		placeP1Forward(mw, makeForward("Bahamut", "Fire", 5, 5000));

		for (int i = 0; i < 20; i++)
			assertEquals("Bahamut", aiDamagePick(mw, "Choose 1 Forward. Deal it 5000 damage.").name(),
					"both break, so the bigger one is the better trade");
	}

	@Test
	void damageAlreadyOnAForwardCountsTowardBreakingIt() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Odin", "Dark", 6, 9000));
		placeP1Forward(mw, makeForward("Shiva", "Ice", 4, 7000));
		mw.p1ForwardDamage.set(0, 5000);   // Odin has 4000 left — inside the hit; Shiva has 7000

		for (int i = 0; i < 20; i++)
			assertEquals("Odin", aiDamagePick(mw, "Choose 1 Forward. Deal it 5000 damage.").name(),
					"the damage on the board is part of what the next hit has to beat");
	}

	@Test
	void anEffectThatBreaksNothingStillPicksATarget() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ark", "Dark", 7, 9000));

		// A preference, never a veto: the effect is already being resolved, and declining to choose
		// would fizzle it rather than improve it.
		assertEquals("Ark", aiDamagePick(mw, "Choose 1 Forward. Deal it 5000 damage.").name());
	}

	@Test
	void aBuffIsStillAimedAtTheAiOwnBoardWhenTheTextAlsoNamesDamage() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Vivi", "Ice", 2, 3000));

		// No damage clause to read, so the hint stays clear and the existing side preference decides.
		assertEquals(0, ActionResolver.chooseTargetDamageAmount(
				"Choose 1 Forward. During this turn, if it is dealt damage, double the damage instead."));
	}

	@Test
	void amultiTargetDamageEffectFillsUpFromTheBreakableForwards() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Moogle", "Wind", 1, 2000));
		placeP1Forward(mw, makeForward("Ark", "Dark", 7, 9000));
		placeP1Forward(mw, makeForward("Chocobo", "Wind", 1, 3000));

		CardData source = makeForward("Source", "Fire", 2, 5000);
		List<ForwardTarget> picked = ActionResolver.preSelectTargets(
				"Choose up to 2 Forwards. Deal them 3000 damage.", source, 0, mw.buildGameContext(false));
		assertNotNull(picked);
		assertEquals(List.of("Chocobo", "Moogle"),
				picked.stream().map(t -> mw.p1ForwardCards.get(t.idx()).name()).toList(),
				"both Forwards the damage breaks, biggest first — Ark survives it and is passed over");
	}

	@Test
	void aDamageAbilityHoldsItselfWhenNothingWouldBreak() {
		MainWindow mw = new MainWindow();
		CardData blackMage = makeTraitCard("Black Mage", "Fire", "Backup", BLACK_MAGE_DAMAGE_ABILITY);
		ActionAbility ability = blackMage.actionAbilities().get(0);
		assertFalse(ability.breakZoneCosts().isEmpty(), "the cost puts Black Mage into the Break Zone");

		ComputerPlayer cpu = new ComputerPlayer(mw);
		placeP1Forward(mw, makeForward("Urianger", "Ice", 3, 5000));
		mw.p1ForwardPowerBoost.set(0, 2000);
		assertTrue(cpu.p2ShouldHoldDamageAbility(ability, blackMage),
				"a card spent on damage the 7000-power Forward shrugs off changes nothing");

		// A second Forward inside the hit, and the trade is worth making.
		placeP1Forward(mw, makeForward("Papalymo", "Ice", 3, 5000));
		assertFalse(cpu.p2ShouldHoldDamageAbility(ability, blackMage));
	}

	@Test
	void theHoldOnlyAppliesToAbilitiesThatSpendACard() {
		MainWindow mw = new MainWindow();
		ComputerPlayer cpu = new ComputerPlayer(mw);
		placeP1Forward(mw, makeForward("Urianger", "Ice", 3, 5000));
		mw.p1ForwardPowerBoost.set(0, 2000);

		// Dull only: the cost comes back next turn, and non-lethal damage can still set up a block
		// or an attack later in the same turn.
		CardData dullOnly = makeTraitCard("Firion", "Fire", "Forward",
				"《Dull》: Choose 1 Forward. Deal it 5000 damage.");
		assertFalse(cpu.p2ShouldHoldDamageAbility(dullOnly.actionAbilities().get(0), dullOnly));

		// A break-zone cost aimed at P2's own board is not being held back for a better target.
		CardData ownBoard = makeTraitCard("Selfharm", "Fire", "Backup",
				"《Dull》, put Selfharm into the Break Zone: Choose 1 Forward you control. "
				+ "Deal it 5000 damage.");
		assertFalse(cpu.p2ShouldHoldDamageAbility(ownBoard.actionAbilities().get(0), ownBoard));

		// And an amount that is only known at resolution time is never second-guessed.
		CardData computed = makeTraitCard("Titan", "Earth", "Backup",
				"《Dull》, put Titan into the Break Zone: Choose 1 Forward. Deal it damage equal to its power.");
		assertFalse(cpu.p2ShouldHoldDamageAbility(computed.actionAbilities().get(0), computed));
	}

	@Test
	void aSweepThatSpendsACardHoldsItselfWhenNothingWouldBreak() {
		// 27-008C Gladiator puts himself into the Break Zone for 2000 to each of P1's Forwards.
		MainWindow mw = new MainWindow();
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData gladiator = makeTraitCard("Gladiator", "Fire", "Backup",
				"《Dull》, put Gladiator into the Break Zone: Deal 2000 damage to all the Forwards opponent controls.");
		ActionAbility sweep = gladiator.actionAbilities().get(0);
		placeP1Forward(mw, makeForward("Sturdy", "Water", 3, 5000));
		assertTrue(cpu.p2ShouldHoldDamageAbility(sweep, gladiator), "2000 breaks nothing of 5000, and Gladiator is gone");

		placeP1Forward(mw, makeForward("Moogle", "Wind", 1, 2000));
		assertTrue(cpu.p2ShouldHoldDamageAbility(sweep, gladiator), "Moogle costs less than Gladiator does");

		placeP1Forward(mw, makeForward("Chocobo", "Wind", 2, 2000));
		assertFalse(cpu.p2ShouldHoldDamageAbility(sweep, gladiator), "now it breaks two that cost as much as he does");
	}

	// =========================================================================================
	// Whether a Backup may dull itself for CP toward its own ability turns on one thing: whether
	// the ability's cost already spends that dull (CpPaymentUtils.sourceCanFundOwnAbility).
	//
	// Yotsuyu's "《Fire》《Dull》: …" was activating with no other Backup dulled and nothing
	// discarded — the CPU's planner did not know which card was paying, so it dulled Yotsuyu for
	// the 《Fire》 and the 《Dull》 cost then re-dulled the same already-dull card, one dull
	// settling both halves. The opposite error sat on the human side: AbilityPaymentDialog barred
	// the source unconditionally, so P1 could not dull a 《Dull》-free Backup for its own cost even
	// though the rules allow it — including a Backup the cost was about to sacrifice anyway
	// (1-053C Summoner), whose dull is free money. Both seats now read the one predicate.
	// =========================================================================================

	private static final String YOTSUYU_ABILITY =
			"《Fire》《Dull》: Choose 1 Forward of cost 5 or less. It cannot block this turn.";

	/** 1-053C Summoner: a CP cost with no 《Dull》, and the source sacrificed by the same cost. */
	private static final String SUMMONER_ABILITY =
			"《Ice》, put Summoner into the Break Zone: Choose 1 Summon. Cancel its effect.";

	/** 3-131H Ghido: one ability with no 《Dull》 cost that re-activates him, one with a 《Dull》. */
	private static final String GHIDO_TEXT =
			"Ghido does not activate during the Active Phase.[[br]] 《Water》: Activate Ghido.[[br]] "
			+ "《Water》《1》《Dull》: Choose 1 Forward of cost 5 or more opponent controls. "
			+ "Put it on top of its owner's deck.";

	@Test
	void yotsuyusAbilityCostsBothOneFireAndTheDull() {
		ActionAbility ability = CardData.parseActionAbilities(YOTSUYU_ABILITY).get(0);
		assertTrue(ability.requiresDull(), "《Dull》 is half the cost");
		assertEquals(List.of("Fire"), ability.cpCost(), "and 1 Fire CP is the other half");
	}

	@Test
	void aBackupCannotDullForCpTowardItsOwnDullAbility() {
		MainWindow mw = new MainWindow();
		CardData yotsuyu = makeTraitCard("Yotsuyu", "Fire", "Backup", YOTSUYU_ABILITY);
		placeP2Backup(mw, 0, yotsuyu);

		assertNull(planAbilityPayment(mw, yotsuyu.actionAbilities().get(0), yotsuyu),
				"the one dull cannot pay the 《Fire》 and the 《Dull》 both — with no other CP source "
				+ "on the board the ability is simply unaffordable");
	}

	@Test
	void theCpForADullAbilityComesFromSomeOtherBackup() {
		MainWindow mw = new MainWindow();
		CardData yotsuyu = makeTraitCard("Yotsuyu", "Fire", "Backup", YOTSUYU_ABILITY);
		placeP2Backup(mw, 0, yotsuyu);
		placeP2Backup(mw, 1, makeFieldAbilityCard("Chocobo Rider", "Fire", "Backup", ""));

		assertEquals(List.of(1), planAbilityPayment(mw, yotsuyu.actionAbilities().get(0), yotsuyu),
				"the neighbour pays the 《Fire》; Yotsuyu's own dull is spoken for");
	}

	@Test
	void asecondCopyOfTheSameCardIsStillAValidCpSource() {
		MainWindow mw = new MainWindow();
		CardData yotsuyu = makeTraitCard("Yotsuyu", "Fire", "Backup", YOTSUYU_ABILITY);
		CardData twin    = makeTraitCard("Yotsuyu", "Fire", "Backup", YOTSUYU_ABILITY);
		assertNotEquals(yotsuyu, twin, "two copies of one printing are two cards");
		placeP2Backup(mw, 0, yotsuyu);
		placeP2Backup(mw, 1, twin);

		assertEquals(List.of(1), planAbilityPayment(mw, yotsuyu.actionAbilities().get(0), yotsuyu),
				"only the card actually paying is excluded, which is why the check is by identity");
	}

	@Test
	void onlyADullCostStopsASourceFundingItsOwnAbility() {
		ActionAbility dullCost = CardData.parseActionAbilities(YOTSUYU_ABILITY).get(0);
		assertFalse(CpPaymentUtils.sourceCanFundOwnAbility(dullCost),
				"the 《Dull》 is what the dull is for");

		ActionAbility cpOnly = CardData.parseActionAbilities(SUMMONER_ABILITY).get(0);
		assertTrue(CpPaymentUtils.sourceCanFundOwnAbility(cpOnly),
				"no 《Dull》 cost, so the source is an ordinary CP source for itself");
	}

	@Test
	void aBackupWithNoDullCostPaysForItselfByDulling() {
		MainWindow mw = new MainWindow();
		CardData summoner = makeTraitCard("Summoner", "Ice", "Backup", SUMMONER_ABILITY);
		placeP2Backup(mw, 0, summoner);

		// Alone on the row, and still affordable: Summoner dulls for the 《Ice》 it needs. It is
		// being put into the Break Zone by the same cost, so the dull costs it nothing at all.
		assertEquals(List.of(0), planAbilityPayment(mw, summoner.actionAbilities().get(0), summoner),
				"the source's own slot pays when no 《Dull》 cost is competing for it");
	}

	@Test
	void aDullCostAbilityStillCannotBeSelfFundedEvenAlongsideOtherCosts() {
		// The 《Water》《1》《Dull》 half of Ghido 3-131H: a Dull cost bars self-funding no matter
		// what else the cost carries.
		MainWindow mw = new MainWindow();
		CardData ghido = makeTraitCard("Ghido", "Water", "Backup", GHIDO_TEXT);
		ActionAbility dullAbility = ghido.actionAbilities().stream()
				.filter(ActionAbility::requiresDull).findFirst().orElseThrow();
		placeP2Backup(mw, 0, ghido);

		assertNull(planAbilityPayment(mw, dullAbility, ghido),
				"2 CP needed, and Ghido's own dull is spoken for by the 《Dull》");
	}

	@Test
	void theAiHoldsActivateSelfWhileTheSourceIsAlreadyActive() {
		MainWindow mw = new MainWindow();
		CardData ghido = makeTraitCard("Ghido", "Water", "Backup", GHIDO_TEXT);
		ActionAbility activateSelf = ghido.actionAbilities().stream()
				.filter(a -> !a.requiresDull()).findFirst().orElseThrow();
		assertEquals("Activate Ghido.", activateSelf.effectText());

		ComputerPlayer cpu = new ComputerPlayer(mw);
		// Active: using it changes nothing, and self-funding makes it free — so P2 would otherwise
		// pay its own dull, get it back, and restart the Main Phase on the same board forever.
		assertTrue(cpu.p2ShouldHoldActivateSelf(activateSelf, ghido, CardState.ACTIVE));
		// Dull: this is the board the ability was printed for.
		assertFalse(cpu.p2ShouldHoldActivateSelf(activateSelf, ghido, CardState.DULL));
		// And it is the source being activated that matters, not the word "activate".
		ActionAbility other = CardData.parseActionAbilities(
				"《Water》: Choose 1 Forward you control. Activate it.").get(0);
		assertFalse(cpu.p2ShouldHoldActivateSelf(other, ghido, CardState.ACTIVE));
	}

	@Test
	void aDulledSourceIsNotSilentlyDulledAgainForCp() {
		// The end state the bug produced: Yotsuyu dull, every other Backup untouched, no discard.
		// With a second Fire Backup present the planner must reach for it rather than for the source.
		MainWindow mw = new MainWindow();
		CardData yotsuyu = makeTraitCard("Yotsuyu", "Fire", "Backup", YOTSUYU_ABILITY);
		placeP2Backup(mw, 0, yotsuyu);
		placeP2Backup(mw, 1, makeFieldAbilityCard("Chocobo Rider", "Fire", "Backup", ""));

		List<Integer> planned = planAbilityPayment(mw, yotsuyu.actionAbilities().get(0), yotsuyu);
		assertNotNull(planned);
		assertFalse(planned.contains(0), "the source's slot never appears in the payment plan");
	}

	// =========================================================================================
	// A CP cost that is entirely generic — Onion Knight 1-181H's
	// "《1》《Dull》, return Onion Knight to its owner's hand:" — names no Element at all, so the
	// CPU's planner works with a zero-length per-element array and every CP it assembles has to
	// land in the generic pool. Crediting a discard to element slot 0 threw
	// ArrayIndexOutOfBoundsException out of p2PlanAbilityPayment, killing the CPU mid Main Phase
	// and leaving the turn unable to advance. Only a board with no active Backup reaches it: a
	// Backup settles the payment one loop earlier, which is why it survived until P2 had dulled
	// its row for the cast that preceded the activation.
	// =========================================================================================

	/** Onion Knight 1-181H's ability: one generic CP, a dull, and a self-bounce. */
	private static final String GENERIC_CP_COST_ABILITY =
			"《1》《Dull》, return Onion Knight to its owner's hand: You may play 1 Card Name "
			+ "Onion Knight from your hand onto the field.";

	@Test
	void aGenericCpCostNamesNoElement() {
		ActionAbility ability = CardData.parseActionAbilities(GENERIC_CP_COST_ABILITY).get(0);
		assertEquals(List.of(""), ability.cpCost(), "《1》 expands to one generic, unnamed CP token");
		assertTrue(ability.requiresDull());
	}

	@Test
	void aGenericCpCostIsPaidByDullingAnyBackup() {
		MainWindow mw = new MainWindow();
		CardData onionKnight = makeTraitCard("Onion Knight", "Light", "Forward", GENERIC_CP_COST_ABILITY);
		// Fire, against a cost naming no Element: no Backup can ever "match", so the whole row is
		// off-colour and pays generically.
		placeP2Backup(mw, 0, makeFieldAbilityCard("Chocobo Rider", "Fire", "Backup", ""));

		assertEquals(List.of(0), planAbilityPayment(mw, onionKnight.actionAbilities().get(0), onionKnight),
				"1 generic CP, and the one Backup on the row produces it");
	}

	@Test
	void aGenericCpCostFallsBackToADiscardWithNoBackupToDull() {
		MainWindow mw = new MainWindow();
		CardData onionKnight = makeTraitCard("Onion Knight", "Light", "Forward", GENERIC_CP_COST_ABILITY);
		mw.gameState.getP2Hand().add(makeFieldAbilityCard("Chocobo Rider", "Fire", "Backup", ""));

		List<Integer>        backups      = new ArrayList<>();
		Map<Integer, String> backupElems  = new LinkedHashMap<>();
		List<Integer>        discards     = new ArrayList<>();
		Map<Integer, String> discardElems = new LinkedHashMap<>();
		assertTrue(new ComputerPlayer(mw).p2PlanAbilityPayment(onionKnight.actionAbilities().get(0),
				onionKnight, backups, backupElems, discards, discardElems),
				"the empty row leaves the hand to pay — the plan that used to throw instead");
		assertEquals(List.of(0), discards, "the one discardable card, worth 2 CP against a cost of 1");
		assertEquals("", discardElems.get(0), "no Element is named, so the CP is assigned none");
	}

	// =========================================================================================
	// Cloud 10-006R's "Cross-slash" — 《S》《Fire》《Fire》《1》《Dull》 — against a two-card hand
	// holding the second Cloud.
	//
	// The 《S》 discard and the CP payment want the same card, and the CPU's planner only knew about
	// the CP: it spent the copy on the cost, and executeAbilityPayment then found no card left to
	// pay the 《S》 and backed out — no log, nothing committed, the Backup still active. The Main
	// Phase loop re-read the board, found the ability available and affordable exactly as before,
	// and activated it again, forever. The planner now reserves a payer before it starts spending,
	// and reports the ability unaffordable when there is none to reserve — so an activation that
	// gets logged is one the payment can carry through.
	// =========================================================================================

	private static final String CROSS_SLASH =
			"[[s]]Cross-slash[[/]] 《S》《Fire》《Fire》《1》《Dull》: Choose up to 2 Forwards. "
			+ "Divide 10000 damage among them equally.";

	/** Runs the CPU's ability-cost planner, returning the hand discards it planned. */
	private static List<Integer> planAbilityDiscards(MainWindow mw, ActionAbility ability,
			CardData source, boolean expectPayable) {
		List<Integer>        backups      = new ArrayList<>();
		Map<Integer, String> backupElems  = new LinkedHashMap<>();
		List<Integer>        discards     = new ArrayList<>();
		Map<Integer, String> discardElems = new LinkedHashMap<>();
		assertEquals(expectPayable, new ComputerPlayer(mw).p2PlanAbilityPayment(
				ability, source, backups, backupElems, discards, discardElems));
		return discards;
	}

	@Test
	void crossSlashCostsAnSDiscardOnTopOfItsCp() {
		ActionAbility ability = CardData.parseActionAbilities(CROSS_SLASH).get(0);
		assertTrue(ability.isSpecial(), "《S》 — a same-named card leaves the hand as well");
		assertEquals(List.of("Fire", "Fire", ""), ability.cpCost(), "《Fire》《Fire》《1》");
		assertTrue(ability.requiresDull());
	}

	@Test
	void theCpuKeepsBackTheOneCardThatCanPayAnSCost() {
		MainWindow mw = new MainWindow();
		CardData cloud = makeTraitCard("Cloud", "Fire", "Backup", CROSS_SLASH);
		placeP2Backup(mw, 0, cloud);                                  // the source — its own 《Dull》
		placeP2Backup(mw, 1, makeFieldAbilityCard("Alchemist", "Fire", "Backup", ""));
		placeP2Backup(mw, 2, makeFieldAbilityCard("Alchemist", "Fire", "Backup", ""));
		mw.gameState.getP2Hand().add(makeTraitCard("Cloud", "Fire", "Backup", CROSS_SLASH));
		mw.gameState.getP2Hand().add(makeFieldAbilityCard("Chocobo Rider", "Fire", "Backup", ""));

		// Two Backups cover 《Fire》《Fire》; the last 《1》 has to come out of the hand, where the first
		// card the planner reaches for is the Cloud the 《S》 needs.
		assertEquals(List.of(1), planAbilityDiscards(mw, cloud.actionAbilities().get(0), cloud, true),
				"the CP comes from the other card — the Cloud is spoken for");
	}

	@Test
	void anSCostWithNoCardToSpareMakesTheAbilityUnaffordable() {
		MainWindow mw = new MainWindow();
		CardData cloud = makeTraitCard("Cloud", "Fire", "Backup", CROSS_SLASH);
		placeP2Backup(mw, 0, cloud);
		mw.gameState.getP2Hand().add(makeTraitCard("Cloud", "Fire", "Backup", CROSS_SLASH));
		mw.gameState.getP2Hand().add(makeFieldAbilityCard("Chocobo Rider", "Fire", "Backup", ""));

		// With the Cloud held back the hand is one card, worth 2 CP against a cost of 3. Answering
		// "no" here is what ends the loop: the CPU passes over the ability instead of announcing an
		// activation the payment cannot finish.
		planAbilityDiscards(mw, cloud.actionAbilities().get(0), cloud, false);
	}

	// =========================================================================================
	// The Priming trait tab — a capability before it is a fact.
	//
	// The tab shows on any Forward that can prime, so a player can see the option without reading
	// the card, and takes on its colour only once a card has actually been pulled from the deck and
	// stacked on top. The trait itself never stops reporting true after priming: the base card stays
	// in pNForwardCards and is what effectiveHasTrait reads, which is exactly why the tab survives
	// to change state rather than disappearing at the moment it becomes interesting.
	// =========================================================================================

	private static final String CLIVE_PRIMING =
			"Priming \"Ifrit (XVI)\" -- 《Fire》《2》[[br]]"
			+ "When Clive enters the field, choose 1 Forward. Deal it 3000 damage.";

	@Test
	void aCardThatCanPrimeCarriesThePrimingTrait() {
		CardData clive = makeTraitCard("Clive", "Fire", "Forward", CLIVE_PRIMING);
		assertTrue(clive.hasTrait(CardData.Trait.PRIMING), "the Priming line is what grants the trait");
		assertTrue(shufflingway.graphics.TraitTab.hasGlyph(CardData.Trait.PRIMING),
				"and the trait draws a tab");
	}

	@Test
	void thePrimingTabIsUnlitUntilACardIsStackedOnTop() {
		MainWindow mw = new MainWindow();
		CardData clive = makeTraitCard("Clive", "Fire", "Forward", CLIVE_PRIMING);
		placeP2Forward(mw, clive);
		int idx = mw.p2ForwardCards.indexOf(clive);
		assertTrue(idx >= 0, "the Forward should have taken a slot");

		assertFalse(mw.isPrimedForward(false, idx),
				"printing Priming is a capability — nothing has been primed yet");

		mw.stackPrimed(false, idx, makeTraitCard("Ifrit (XVI)", "Fire", "Forward", ""));
		assertTrue(mw.isPrimedForward(false, idx), "a stacked top card is what primed means");
		assertTrue(mw.visibleTraitTabs(false, idx, Map.of()).contains(CardData.Trait.PRIMING),
				"the tab stays on the board to light up");
	}

	// =========================================================================================
	// The rest of what the 《S》 reservation left open: the other hand cost that competes with the
	// CP plan, which copy pays the 《S》, and the contract that makes a bailed payment visible.
	//
	// A discard cost is checked against the whole hand before planning starts
	// (MainWindow.discardCostSatisfied), and was then never reserved — so the CP planner could
	// spend the only card that met its filter, and the payment bailed with the Backups already
	// dulled, the hand already burned for CP and the ability already marked used. That one
	// terminates rather than looping, because the board changed; it just pays in full for nothing.
	//
	// Which copy pays a 《S》 is now one rule read from both ends (AutoAbilityTriggers.cheapest),
	// because the reserved slot is never handed to the payment — only agreement makes the
	// reservation mean anything.
	//
	// And executeP2AbilityActivation now answers whether the ability reached the stack, so a
	// bail-out of any kind moves the scan on instead of restarting it into the same ability.
	// =========================================================================================

	/** A CP cost and a filtered hand cost on one ability, wanting the same two-card hand. */
	private static final String ICE_TITHE =
			"《1》《Dull》, discard 1 Ice card: Choose 1 Forward. Deal it 5000 damage.";

	/** A 《S》 with no CP alongside it, so the payment runs without a planner in front of it. */
	private static final String BLADE_BEAM =
			"[[s]]Blade Beam[[/]] 《S》: Choose 1 Forward. Deal it 5000 damage.";

	@Test
	void theIceTitheCostsBothCpAndAFilteredDiscard() {
		ActionAbility ability = CardData.parseActionAbilities(ICE_TITHE).get(0);
		assertEquals(List.of(""), ability.cpCost(), "《1》 — one generic slot, no Element named");
		assertTrue(ability.requiresDull(), "《Dull》 — so the source cannot fund its own 《1》");
		assertEquals(1, ability.discardCosts().size());
		assertEquals("Ice", ability.discardCosts().get(0).element());
		assertEquals(1, ability.discardCosts().get(0).count());
	}

	@Test
	void theCpuKeepsBackTheOneCardThatCanPayADiscardCost() {
		MainWindow mw = new MainWindow();
		CardData shiva = makeCostedTraitCard("Shiva", "Ice", "Backup", 3, ICE_TITHE);
		placeP2Backup(mw, 0, shiva);   // the 《Dull》 is spent on the cost, so it cannot fund the 《1》
		mw.gameState.getP2Hand().add(makeCostedTraitCard("Ice Brand", "Ice", "Backup", 1, ""));
		mw.gameState.getP2Hand().add(makeCostedTraitCard("Fire Brand", "Fire", "Backup", 3, ""));

		// No Backup left to dull, so the 《1》 has to come out of the hand — and the cheapest card
		// there, the one the CP planner reaches for first, is the only card the discard cost accepts.
		assertEquals(List.of(1), planAbilityDiscards(mw, shiva.actionAbilities().get(0), shiva, true),
				"the CP comes from the card the discard cost cannot use");
	}

	@Test
	void aDiscardCostWithNoCardToSpareMakesTheAbilityUnaffordable() {
		MainWindow mw = new MainWindow();
		CardData shiva = makeCostedTraitCard("Shiva", "Ice", "Backup", 3, ICE_TITHE);
		placeP2Backup(mw, 0, shiva);
		mw.gameState.getP2Hand().add(makeCostedTraitCard("Ice Brand", "Ice", "Backup", 1, ""));

		// One card, wanted by both costs. Answering "no" is what stops P2 dulling Shiva and burning
		// the card for CP on an ability the discard cost then refuses to complete.
		planAbilityDiscards(mw, shiva.actionAbilities().get(0), shiva, false);
	}

	// =========================================================================================
	// Cu Sith's "discard 3 cards, each of a different card type" — the set rule, held by both
	// players. The only printing in the corpus that carries the constraint.
	//
	// eachDifferentType constrains the selection rather than the card, so it lived only in P1's
	// picker, which enforces it by refusing the click. Everything else counted eligible cards and
	// stopped there: the availability gate offered the ability on a hand of three Forwards, P2's
	// payment paid it with them, and the reservation added by the branch above set the same three
	// aside. All four now read discardCostPayerIdxs, which answers with one slot per card type.
	//
	// The CP-competition cases below use a constructed 《1》《Dull》 version rather than Cu Sith's own
	// cost, which names no CP and so never reaches the planner's hand-spending at all.
	// =========================================================================================

	private static final String CU_SITH =
			"《Dull》, discard 3 cards, each of a different card type, "
			+ "put Cu Sith into the Break Zone: Draw 4 cards.";

	@Test
	void cuSithNeedsThreeCardTypesAndNotMerelyThreeCards() {
		MainWindow mw = new MainWindow();
		ActionAbility ability = CardData.parseActionAbilities(CU_SITH).get(0);
		DiscardCost dc = ability.discardCosts().get(0);
		assertEquals(3, dc.count());
		assertTrue(dc.eachDifferentType(), "the printed constraint");

		fillP2Hand(mw, "Soldier", "Forward", "Knight", "Forward", "Squire", "Forward");
		assertFalse(mw.autoAbilityTriggers.discardCostSatisfied(dc, false),
				"three Forwards are three cards but one card type");

		mw.gameState.getP2Hand().add(makeCostedTraitCard("Sage", "Fire", "Backup", 1, ""));
		assertFalse(mw.autoAbilityTriggers.discardCostSatisfied(dc, false), "two types is still short");

		mw.gameState.getP2Hand().add(makeCostedTraitCard("Behemoth", "Fire", "Monster", 1, ""));
		assertTrue(mw.autoAbilityTriggers.discardCostSatisfied(dc, false), "Forward, Backup, Monster");
		assertEquals(List.of(0, 3, 4), mw.autoAbilityTriggers.discardCostPayerIdxs(dc,
				mw.gameState.getP2Hand(), Set.of()),
				"one Forward and the two cards that bring a new type each");
	}

	private static final String THREE_TYPE_TITHE =
			"《1》《Dull》, discard 3 cards, each of a different card type: "
			+ "Choose 1 Forward. Deal it 5000 damage.";

	@Test
	void theThreeTypeTitheParsesAsADiversityConstrainedDiscard() {
		ActionAbility ability = CardData.parseActionAbilities(THREE_TYPE_TITHE).get(0);
		assertEquals(1, ability.discardCosts().size());
		assertEquals(3, ability.discardCosts().get(0).count());
		assertTrue(ability.discardCosts().get(0).eachDifferentType(),
				"the constraint is on the set, which is what made it easy to drop");
	}

	@Test
	void aHandOfOneTypeCannotPayADifferentTypesDiscardCost() {
		MainWindow mw = new MainWindow();
		CardData source = makeCostedTraitCard("Ashe", "Fire", "Backup", 3, THREE_TYPE_TITHE);
		placeP2Backup(mw, 0, source);
		fillP2Hand(mw, "Soldier", "Forward", "Knight", "Forward", "Squire", "Forward",
				"Militia", "Forward");
		DiscardCost dc = source.actionAbilities().get(0).discardCosts().get(0);

		// Four cards meet every per-card filter, so the old count was 4 and the cost read as payable.
		assertEquals(4, mw.autoAbilityTriggers.discardCostCandidateIdxs(dc,
				mw.gameState.getP2Hand(), Set.of()).size(), "all four are eligible cards");
		assertEquals(1, mw.autoAbilityTriggers.discardCostPayerIdxs(dc,
				mw.gameState.getP2Hand(), Set.of()).size(), "but they are one card type between them");
		assertFalse(mw.autoAbilityTriggers.discardCostSatisfied(dc, false),
				"so the ability is not offered at all");
		planAbilityDiscards(mw, source.actionAbilities().get(0), source, false);
	}

	@Test
	void aHandOfThreeTypesPaysItAndKeepsThoseThreeOutOfTheCpPlan() {
		MainWindow mw = new MainWindow();
		CardData source = makeCostedTraitCard("Ashe", "Fire", "Backup", 3, THREE_TYPE_TITHE);
		placeP2Backup(mw, 0, source);
		// One of each type up front, then a spare Forward the CP can have.
		fillP2Hand(mw, "Soldier", "Forward", "Sage", "Backup", "Behemoth", "Monster",
				"Militia", "Forward");
		DiscardCost dc = source.actionAbilities().get(0).discardCosts().get(0);

		assertEquals(List.of(0, 1, 2), mw.autoAbilityTriggers.discardCostPayerIdxs(dc,
				mw.gameState.getP2Hand(), Set.of()),
				"the first card of each type — the spare Forward adds no new type");
		// The 《1》 has to come out of the hand, and the only slot the discard cost has not spoken
		// for is the spare Forward at 3.
		assertEquals(List.of(3), planAbilityDiscards(mw, source.actionAbilities().get(0), source, true),
				"the CP takes the one card the diversity rule left over");
	}

	@Test
	void theDiversityRuleIsIgnoredWhenTheCostDoesNotAskForIt() {
		MainWindow mw = new MainWindow();
		ActionAbility plain = CardData.parseActionAbilities(
				"《Dull》, discard 2 cards: Choose 1 Forward. Deal it 5000 damage.").get(0);
		DiscardCost dc = plain.discardCosts().get(0);
		fillP2Hand(mw, "Soldier", "Forward", "Knight", "Forward", "Squire", "Forward");

		assertEquals(3, mw.autoAbilityTriggers.discardCostPayerIdxs(dc,
				mw.gameState.getP2Hand(), Set.of()).size(),
				"an unconstrained cost is happy with three of a kind");
	}

	// 18-003C Machinist and the 28 other Backups that pay an ability by discarding themselves print
	// the cost without a count — "《Fire》, discard Machinist:", not "discard 1 Card Name Machinist".
	// The cost pattern required the count, so the phrase parsed to no discard cost at all: the
	// ability stayed usable, paid for its element alone, and left Machinist sitting in hand.
	private static final String MACHINIST_SELF_DISCARD =
			"《Fire》, discard Machinist: Draw 1 card. "
			+ "You can only use this ability if Machinist is in your hand.";

	@Test
	void anUncountedSelfDiscardCostParsesAsOneCardOfThatName() {
		ActionAbility ability = CardData.parseActionAbilities(MACHINIST_SELF_DISCARD).get(0);
		assertEquals(List.of("Fire"), ability.cpCost());
		assertEquals(1, ability.discardCosts().size(), "the discard is a cost, not part of the effect");
		DiscardCost dc = ability.discardCosts().get(0);
		assertEquals(1, dc.count(), "an uncounted discard is exactly one card");
		assertEquals("Machinist", dc.cardName());
	}

	@Test
	void anUncountedSelfDiscardCostIsOnlyPayableWithThatCardInHand() {
		MainWindow mw = new MainWindow();
		DiscardCost dc = CardData.parseActionAbilities(MACHINIST_SELF_DISCARD).get(0)
				.discardCosts().get(0);
		fillP2Hand(mw, "Black Mage", "Backup", "Thief", "Backup");
		assertFalse(mw.autoAbilityTriggers.discardCostSatisfied(dc, false),
				"no Machinist in hand, so there is nothing to pay with");
		fillP2Hand(mw, "Machinist", "Backup");
		assertTrue(mw.autoAbilityTriggers.discardCostSatisfied(dc, false));
		assertEquals(List.of(2), mw.autoAbilityTriggers.discardCostPayerIdxs(dc,
				mw.gameState.getP2Hand(), Set.of()), "and only the Machinist may pay it");
	}

	// 11-021C Red Cap prints the same uncounted discard alongside a remove-from-game cost. The two
	// have to split at the comma: a discard phrase that ran on to the end would claim both.
	@Test
	void anUncountedSelfDiscardSplitsFromARemoveFromGameCost() {
		ActionAbility ability = CardData.parseActionAbilities(
				"《Fire》, discard Red Cap, remove 1 Backup from the game: "
				+ "Choose 1 Forward. Deal it 4000 damage.").get(0);
		assertEquals("Red Cap", ability.discardCosts().get(0).cardName());
		assertEquals(1, ability.removeFromGameCosts().size(), "the RFG half survives the split");
	}

	// The uncounted branch must not swallow a generic phrase and invent a card name out of it: a
	// cost filtered in a way the counted forms cannot express has to stay unread, because a name
	// conjured from the sentence matches no card and leaves the ability permanently unusable.
	@Test
	void aGenericUncountedDiscardPhraseIsNotMistakenForACardName() {
		ActionAbility ability = CardData.parseActionAbilities(
				"Discard cards equal to the number of Forwards you control: Draw 1 card.").get(0);
		assertTrue(ability.discardCosts().isEmpty(),
				"unread is the right answer here — a name conjured from this would be unpayable");
	}

	@Test
	void theActionMenuShowsWhatADiscardCostTakes() {
		MainWindow mw = new MainWindow();
		CardData machinist = makeCostedTraitCard("Machinist", "Fire", "Backup", 1,
				MACHINIST_SELF_DISCARD);
		String label = mw.buildAbilityMenuLabel(machinist.actionAbilities().get(0));
		assertTrue(label.contains("[Fire, discard Machinist]"),
				"the discard was priced and paid but never shown, so the ability read as free: " + label);
	}

	@Test
	void theActionMenuNamesTheFilterOnAGenericDiscardCost() {
		MainWindow mw = new MainWindow();
		CardData ashe = makeCostedTraitCard("Ashe", "Fire", "Backup", 3,
				"《Dull》, discard 1 Water card: Draw 1 card.");
		assertTrue(mw.buildAbilityMenuLabel(ashe.actionAbilities().get(0))
				.contains("discard 1 Water card"));
	}

	// Four cards filter a discard by Job, and the cost pattern knew nothing about Jobs, so all four
	// parsed to no discard cost: 5-152S Serah, 21-048L Princess Sarah, 21-053L Balthier and
	// 17-103R Yugiri each offered their ability for the CP alone and discarded nothing.
	@Test
	void aJobFilteredDiscardCostParses() {
		DiscardCost dc = CardData.parseActionAbilities(
				"Discard 1 Job Moogle: Draw 1 card.").get(0).discardCosts().get(0);
		assertEquals(1, dc.count());
		assertEquals("Moogle", dc.job());
		assertNull(dc.cardName(), "a Job filter is not a name filter");
		assertFalse(dc.jobOrName());
	}

	/** A multi-word Job has to survive the capture whole — 21-053L pays with a Job Sky Pirate. */
	@Test
	void aMultiWordJobFilteredDiscardCostKeepsTheWholeJobName() {
		assertEquals("Sky Pirate", CardData.parseActionAbilities(
				"Discard 1 Job Sky Pirate: Draw 1 card.").get(0).discardCosts().get(0).job());
	}

	@Test
	void aJobFilteredDiscardCostIsOnlyPayableByThatJob() {
		MainWindow mw = new MainWindow();
		DiscardCost dc = CardData.parseActionAbilities(
				"Discard 1 Job Moogle: Draw 1 card.").get(0).discardCosts().get(0);
		mw.gameState.getP2Hand().add(makeJobCard("Soldier", "Fire", "Forward", "Soldier"));
		assertFalse(mw.autoAbilityTriggers.discardCostSatisfied(dc, false),
				"a hand with no Moogle in it cannot pay a Moogle");
		mw.gameState.getP2Hand().add(makeJobCard("Stiltzkin", "Ice", "Forward", "Moogle"));
		assertEquals(List.of(1), mw.autoAbilityTriggers.discardCostPayerIdxs(dc,
				mw.gameState.getP2Hand(), Set.of()), "only the Moogle may pay it");
		assertTrue(mw.autoAbilityTriggers.discardCostSatisfied(dc, false));
	}

	// 17-103R Yugiri: "Discard a total of 2 Job Ninja or Card Name Ninja". Two things the counted
	// forms could not express — the "a total of" prefix ahead of the count, and a filter that is a
	// union of Job and name rather than the usual intersection.
	private static final String YUGIRI_NINJA_TITHE =
			"Discard a total of 2 Job Ninja or Card Name Ninja: "
			+ "Choose 1 Forward of cost 4 or less. Break it.";

	@Test
	void yugirisDiscardCostReadsAsAUnionOfJobAndName() {
		DiscardCost dc = CardData.parseActionAbilities(YUGIRI_NINJA_TITHE).get(0)
				.discardCosts().get(0);
		assertEquals(2, dc.count(), "'a total of 2' is still a count of 2");
		assertEquals("Ninja", dc.job());
		assertEquals("Ninja", dc.cardName());
		assertTrue(dc.jobOrName(), "either half qualifies a card, so this must not be an AND");
	}

	@Test
	void yugirisDiscardCostAcceptsEitherHalfOfTheUnion() {
		MainWindow mw = new MainWindow();
		DiscardCost dc = CardData.parseActionAbilities(YUGIRI_NINJA_TITHE).get(0)
				.discardCosts().get(0);
		// Job Ninja under another name, a card actually called Ninja, and neither.
		mw.gameState.getP2Hand().add(makeJobCard("Yugiri", "Lightning", "Forward", "Ninja"));
		mw.gameState.getP2Hand().add(makeJobCard("Ninja", "Wind", "Forward", "Thief"));
		mw.gameState.getP2Hand().add(makeJobCard("Soldier", "Fire", "Forward", "Soldier"));
		assertEquals(List.of(0, 1), mw.autoAbilityTriggers.discardCostPayerIdxs(dc,
				mw.gameState.getP2Hand(), Set.of()),
				"both halves of the union pay; read as an AND neither card would have");
		assertTrue(mw.autoAbilityTriggers.discardCostSatisfied(dc, false));
	}

	@Test
	void yugirisDiscardCostNeedsTwoOfThemAndNotJustOne() {
		MainWindow mw = new MainWindow();
		DiscardCost dc = CardData.parseActionAbilities(YUGIRI_NINJA_TITHE).get(0)
				.discardCosts().get(0);
		mw.gameState.getP2Hand().add(makeJobCard("Yugiri", "Lightning", "Forward", "Ninja"));
		mw.gameState.getP2Hand().add(makeJobCard("Soldier", "Fire", "Forward", "Soldier"));
		assertFalse(mw.autoAbilityTriggers.discardCostSatisfied(dc, false),
				"one Ninja is not a total of 2");
	}

	@Test
	void theActionMenuNamesBothHalvesOfAJobOrNameDiscardCost() {
		MainWindow mw = new MainWindow();
		CardData yugiri = makeCostedTraitCard("Yugiri", "Lightning", "Forward", 3,
				YUGIRI_NINJA_TITHE);
		assertTrue(mw.buildAbilityMenuLabel(yugiri.actionAbilities().get(0))
				.contains("discard 2 Job Ninja or Name Ninja"));
	}

	@Test
	void theActionMenuNamesTheJobOnAJobFilteredDiscardCost() {
		MainWindow mw = new MainWindow();
		CardData serah = makeCostedTraitCard("Serah", "Ice", "Forward", 5,
				"Discard 1 Job Moogle: Draw 1 card.");
		assertTrue(mw.buildAbilityMenuLabel(serah.actionAbilities().get(0))
				.contains("discard 1 Job Moogle"));
	}

	// Generic CP reads as the card prints it, one circled amount, not "any" per CP.
	@Test
	void theActionMenuShowsGenericCpAsOneCircledAmount() {
		MainWindow mw = new MainWindow();
		CardData card = makeCostedTraitCard("Auron", "Fire", "Forward", 5,
				"《Dull》《Fire》《2》: Draw 1 card.");
		assertEquals("[Dull, Fire, " + GenericCp.label(2) + "]",
				mw.buildAbilityMenuLabel(card.actionAbilities().get(0)).split(": ")[0]);
	}

	// HTML labels set the circle in a font that draws it well.
	@Test
	void theActionMenuHtmlSetsTheCircleInItsFont() {
		assumeTrue(GenericCp.FAMILY != null, "no font here draws the circled digits");
		MainWindow mw = new MainWindow();
		ActionAbility ability = makeCostedTraitCard("Auron", "Fire", "Forward", 5,
				"《Dull》《Fire》《2》: Draw 1 card.").actionAbilities().get(0);
		String circle = "<font face='" + GenericCp.FAMILY + "'>" + GenericCp.circle(2) + "</font>";
		assertTrue(mw.buildAbilityMenuLabelHtml(ability).contains(circle), "the menu");
		assertTrue(mw.abilityDescriptionHtml(ability, false).contains(circle), "the tooltip");
	}

	// Counter and dull-other costs never reached the action menu label either. 89 abilities carry
	// one, and most have no CP cost at all, so they rendered as "[0]: <effect>" — an ability that
	// costs dulling five Characters advertising itself as free.
	@Test
	void theActionMenuShowsACounterCost() {
		MainWindow mw = new MainWindow();
		CardData edge = makeCostedTraitCard("Edge", "Wind", "Forward", 3,
				"Remove 1 Shuriken Counter from Edge: Choose 1 Forward. Deal it 3000 damage.");
		assertTrue(mw.buildAbilityMenuLabel(edge.actionAbilities().get(0))
				.startsWith("[remove 1 Shuriken Ctr]"),
				"the holder is the source card, so naming it again would be noise");
	}

	/** 12-109L Lenna's is the "remove X" form — the amount is chosen at activation. */
	@Test
	void theActionMenuShowsAVariableCounterCostAsX() {
		MainWindow mw = new MainWindow();
		CardData lenna = makeCostedTraitCard("Lenna", "Water", "Forward", 4,
				"《Dull》, remove X Arise Counters from Lenna: "
				+ "Choose 1 Forward in your Break Zone. If its cost is X, play it onto the field.");
		assertTrue(mw.buildAbilityMenuLabel(lenna.actionAbilities().get(0))
				.startsWith("[Dull, remove X Arise Ctr]"));
	}

	/** 20-028R Cissnei spends a counter off someone else, so the holder has to be named. */
	@Test
	void theActionMenuNamesACounterHolderThatIsNotTheSource() {
		MainWindow mw = new MainWindow();
		CardData cissnei = makeCostedTraitCard("Cissnei", "Fire", "Forward", 3,
				"《Dull》, remove 1 Shuriken Counter from a Character you control: "
				+ "Choose 1 Character. Dull it and Freeze it.");
		assertTrue(mw.buildAbilityMenuLabel(cissnei.actionAbilities().get(0))
				.contains("remove 1 Shuriken Ctr from a Character you control"));
	}

	@Test
	void theActionMenuShowsADullOtherCardsCost() {
		MainWindow mw = new MainWindow();
		CardData sakura = makeCostedTraitCard("Sakura", "Lightning", "Forward", 5,
				"Dull 5 active Lightning Backups: Choose 1 Forward. Break it.");
		assertTrue(mw.buildAbilityMenuLabel(sakura.actionAbilities().get(0))
				.startsWith("[dull 5 active Lightning "),
				"an ability that dulls five Characters must not read as free");
	}

	/**
	 * 12-107R Lunafreya prints the same filter at two prices. Her effects differ, so the entries
	 * were never confusable — but with the cost missing, both read "[0]" and nothing said the
	 * Break costs four Forwards where the power boost costs one.
	 */
	@Test
	void lunafreyasTwoAbilitiesShowTheirDifferentPrices() {
		MainWindow mw = new MainWindow();
		CardData luna = makeCostedTraitCard("Lunafreya", "Wind", "Forward", 4,
				"Dull 1 active Category XV Forward: "
				+ "Lunafreya gains +2000 power until the end of the turn.[[br]]   "
				+ "Dull 4 active Category XV Forwards: Choose 1 Forward. Put it into the Break Zone.");
		List<ActionAbility> abilities = luna.actionAbilities();
		assertEquals(2, abilities.size());
		String one  = mw.buildAbilityMenuLabel(abilities.get(0));
		String four = mw.buildAbilityMenuLabel(abilities.get(1));
		assertTrue(one.startsWith("[dull 1 active Cat.XV Forward]"), one);
		assertTrue(four.startsWith("[dull 4 active Cat.XV Forwards]"), four);
		assertNotEquals(one, four, "the two prices must not render the same");
	}

	/** 17-057H Penelo's cost unions a Job with a name and then bars one card by name. */
	@Test
	void theActionMenuShowsBothTheUnionAndTheExclusionOnADullCost() {
		MainWindow mw = new MainWindow();
		CardData penelo = makeCostedTraitCard("Penelo", "Wind", "Forward", 3,
				"Dull 1 active Job Dancer or Card Name Dancer other than Penelo: "
				+ "Choose 1 Forward. Its power becomes 4000 until the end of the turn.");
		assertEquals("[dull 1 active Job Dancer or Name Dancer except Penelo]",
				mw.buildAbilityMenuLabel(penelo.actionAbilities().get(0)).split(": ")[0]);
	}

	/** 29-005L Cloud pays with either of two named Forwards, and both belong in the label. */
	@Test
	void theActionMenuShowsBothNamesOnATwoNameDullCost() {
		MainWindow mw = new MainWindow();
		CardData cloud = makeCostedTraitCard("Cloud", "Fire", "Forward", 5,
				"[[s]]Power Cleave/Spell Blade[[/]] 《S》《Dull》, dull 1 active Card Name Tifa or "
				+ "Card Name Aerith: Choose 2 Forwards. Break them.");
		assertTrue(mw.buildAbilityMenuLabel(cloud.actionAbilities().get(0))
				.contains("dull 1 active Tifa/Aerith"));
	}

	// 8-096L Sakura: "Dull 5 active Lightning Backups". The cost parser folded a Backups-only
	// phrase into cardType "Character" — a superset of Forwards — so the cost could be paid by
	// dulling Forwards, which the card never offers. It is the only card in the corpus whose dull
	// cost names Backups alone; "Forwards or Backups" (5-024H Luneth and friends) is a type of its own.
	private static final String SAKURA_DULL_BACKUPS =
			"Dull 5 active Lightning Backups: Choose 1 Forward. Break it.";

	@Test
	void aBackupsOnlyDullCostIsNotWidenedToEveryCharacter() {
		DullForwardCost dfc = CardData.parseActionAbilities(SAKURA_DULL_BACKUPS).get(0)
				.dullForwardCosts().get(0);
		assertEquals(5, dfc.count());
		assertEquals("Lightning", dfc.element());
		assertEquals("Backup", dfc.cardType(), "\"Character\" here would admit Forwards");
	}

	@Test
	void aForwardsOrBackupsDullCostNamesBothTypes() {
		assertEquals(DullForwardCost.FORWARD_OR_BACKUP, CardData.parseActionAbilities(
				"Dull a total of 3 active Fire Forwards or Fire Backups: Choose 1 Forward. "
				+ "Deal it 2000 damage.").get(0).dullForwardCosts().get(0).cardType());
	}

	@Test
	void aBackupsOnlyDullCostCannotBePaidWithForwards() {
		MainWindow mw = new MainWindow();
		DullForwardCost dfc = CardData.parseActionAbilities(SAKURA_DULL_BACKUPS).get(0)
				.dullForwardCosts().get(0);
		for (int i = 0; i < 5; i++)
			placeP2Forward(mw, makeJobCard("Zidane" + i, "Lightning", "Forward", "Thief"));
		assertFalse(mw.autoAbilityTriggers.dullForwardCostSatisfied(dfc, false),
				"five active Lightning Forwards pay nothing towards a Backups cost");
	}

	@Test
	void aBackupsOnlyDullCostIsPaidWithBackups() {
		MainWindow mw = new MainWindow();
		DullForwardCost dfc = CardData.parseActionAbilities(SAKURA_DULL_BACKUPS).get(0)
				.dullForwardCosts().get(0);
		for (int i = 0; i < 4; i++)
			placeP2Backup(mw, i, makeJobCard("Scholar" + i, "Lightning", "Backup", "Scholar"));
		assertFalse(mw.autoAbilityTriggers.dullForwardCostSatisfied(dfc, false), "four is not five");
		placeP2Backup(mw, 4, makeJobCard("Scholar4", "Lightning", "Backup", "Scholar"));
		assertTrue(mw.autoAbilityTriggers.dullForwardCostSatisfied(dfc, false));
	}

	/** The element filter still binds — Backups of the wrong Element pay nothing. */
	@Test
	void aBackupsOnlyDullCostStillHonoursItsElementFilter() {
		MainWindow mw = new MainWindow();
		DullForwardCost dfc = CardData.parseActionAbilities(SAKURA_DULL_BACKUPS).get(0)
				.dullForwardCosts().get(0);
		for (int i = 0; i < 5; i++)
			placeP2Backup(mw, i, makeJobCard("Scholar" + i, "Fire", "Backup", "Scholar"));
		assertFalse(mw.autoAbilityTriggers.dullForwardCostSatisfied(dfc, false));
	}

	@Test
	void theActionMenuNamesTheBackupZoneOnSakurasCost() {
		MainWindow mw = new MainWindow();
		CardData sakura = makeCostedTraitCard("Sakura", "Lightning", "Forward", 5,
				SAKURA_DULL_BACKUPS);
		assertTrue(mw.buildAbilityMenuLabel(sakura.actionAbilities().get(0))
				.startsWith("[dull 5 active Lightning Backups]"));
	}

	// 7-128H Yuri is the only card in the corpus with either of the two set-wide terms below: his
	// picks must share an Element with one another, and dulling Yuri himself may stand in for one
	// of them. The item pattern's end-of-item lookahead refused the whole phrase, so his cost
	// parsed to nothing at all and the ability was a free, repeatable choice of four effects.
	private static final String YURI_DULL_BACKUPS =
			"Dull a total of 3 active Backups of the same Element or 2 active Backups of the same "
			+ "Element and Yuri: Draw 2 cards.";

	@Test
	void yurisTwoBundleDullCostParses() {
		List<DullForwardCost> costs = CardData.parseActionAbilities(YURI_DULL_BACKUPS).get(0)
				.dullForwardCosts();
		assertEquals(1, costs.size(), "the two bundles are one cost with the source covering one");
		DullForwardCost dfc = costs.get(0);
		assertEquals(3, dfc.count());
		assertEquals("Backup", dfc.cardType());
		assertNull(dfc.element(), "\"the same Element\" names no particular Element");
		assertTrue(dfc.sameElement());
		assertTrue(dfc.sourceReplacesOne());
	}

	/** An alternative asking for some other number is a different bargain, and goes unread. */
	@Test
	void aSelfCoversOneAlternativeIsRejectedWhenItIsNotOneFewer() {
		DullForwardCost dfc = CardData.parseActionAbilities(
				"Dull a total of 3 active Backups of the same Element or 1 active Backup of the "
				+ "same Element and Yuri: Draw 2 cards.").get(0).dullForwardCosts().get(0);
		assertFalse(dfc.sourceReplacesOne(),
				"guessing at this would price the ability wrong in one direction or the other");
	}

	@Test
	void yurisCostIsNotPaidByBackupsOfScatteredElements() {
		MainWindow mw = new MainWindow();
		CardData yuri = makeJobCard("Yuri", "Light", "Forward", "Lay Crystal User");
		placeP2Forward(mw, yuri);
		DullForwardCost dfc = CardData.parseActionAbilities(YURI_DULL_BACKUPS).get(0)
				.dullForwardCosts().get(0);
		// Three Backups, three Elements: no Element runs through the set, so with Yuri covering
		// one there is still no pair to go with him.
		placeP2Backup(mw, 0, makeJobCard("Sage", "Fire", "Backup", "Sage"));
		placeP2Backup(mw, 1, makeJobCard("Scholar", "Ice", "Backup", "Scholar"));
		placeP2Backup(mw, 2, makeJobCard("Mage", "Wind", "Backup", "Mage"));
		assertFalse(mw.autoAbilityTriggers.dullForwardCostSatisfied(dfc, false, yuri),
				"three Backups of three Elements pay nothing towards a same-Element cost");
	}

	@Test
	void yurisCostIsPaidByThreeBackupsOfOneElement() {
		MainWindow mw = new MainWindow();
		CardData yuri = makeJobCard("Yuri", "Light", "Forward", "Lay Crystal User");
		placeP2Forward(mw, yuri);
		DullForwardCost dfc = CardData.parseActionAbilities(YURI_DULL_BACKUPS).get(0)
				.dullForwardCosts().get(0);
		for (int i = 0; i < 3; i++)
			placeP2Backup(mw, i, makeJobCard("Sage" + i, "Fire", "Backup", "Sage"));
		assertTrue(mw.autoAbilityTriggers.dullForwardCostSatisfied(dfc, false, yuri));
	}

	/** The second bundle: two of one Element plus Yuri, who is exempt from the Element rule. */
	@Test
	void yurisCostIsPaidByTwoBackupsPlusYuriHimself() {
		MainWindow mw = new MainWindow();
		CardData yuri = makeJobCard("Yuri", "Light", "Forward", "Lay Crystal User");
		placeP2Forward(mw, yuri);
		DullForwardCost dfc = CardData.parseActionAbilities(YURI_DULL_BACKUPS).get(0)
				.dullForwardCosts().get(0);
		for (int i = 0; i < 2; i++)
			placeP2Backup(mw, i, makeJobCard("Sage" + i, "Fire", "Backup", "Sage"));
		assertTrue(mw.autoAbilityTriggers.dullForwardCostSatisfied(dfc, false, yuri),
				"two Fire Backups and Yuri is the printed second bundle");
		// One Backup is a bundle short either way.
		MainWindow lean = new MainWindow();
		CardData yuri2 = makeJobCard("Yuri", "Light", "Forward", "Lay Crystal User");
		placeP2Forward(lean, yuri2);
		placeP2Backup(lean, 0, makeJobCard("Sage", "Fire", "Backup", "Sage"));
		assertFalse(lean.autoAbilityTriggers.dullForwardCostSatisfied(dfc, false, yuri2));
	}

	/** Without Yuri on the field to dull, only the three-Backup bundle is left. */
	@Test
	void yurisCostCannotUseTheSelfBundleWhenTheSourceIsAlreadyDull() {
		MainWindow mw = new MainWindow();
		CardData yuri = makeJobCard("Yuri", "Light", "Forward", "Lay Crystal User");
		placeP2Forward(mw, yuri);
		mw.p2ForwardStates.set(mw.p2ForwardCards.indexOf(yuri), CardState.DULL);
		DullForwardCost dfc = CardData.parseActionAbilities(YURI_DULL_BACKUPS).get(0)
				.dullForwardCosts().get(0);
		for (int i = 0; i < 2; i++)
			placeP2Backup(mw, i, makeJobCard("Sage" + i, "Fire", "Backup", "Sage"));
		assertFalse(mw.autoAbilityTriggers.dullForwardCostSatisfied(dfc, false, yuri),
				"a dull Yuri cannot be dulled again to cover the third card");
	}

	@Test
	void theActionMenuNamesYurisTwoSetWideTerms() {
		MainWindow mw = new MainWindow();
		CardData yuri = makeCostedTraitCard("Yuri", "Light", "Forward", 4, YURI_DULL_BACKUPS);
		assertEquals("[dull 3 active Backups (same Elem.), self may cover 1]",
				mw.buildAbilityMenuLabel(yuri.actionAbilities().get(0)).split(": ")[0]);
	}

	/** The "own Job X to BZ" restriction was emitted by two identical lines, so it printed twice. */
	@Test
	void aJobToBreakZoneRestrictionIsPrintedOnlyOnce() {
		MainWindow mw = new MainWindow();
		CardData barret = makeCostedTraitCard("Barret", "Fire", "Forward", 5,
				"Dull active Barret: Choose 1 Forward opponent controls. Break it. You can only use "
				+ "this ability if a Job AVALANCHE Operative you controlled has been put from the "
				+ "field into the Break Zone this turn.");
		String label = mw.buildAbilityMenuLabel(barret.actionAbilities().get(0));
		int first = label.indexOf("own Job ");
		assertTrue(first >= 0, label);
		assertEquals(-1, label.indexOf("own Job ", first + 1), "printed twice: " + label);
	}

	@Test
	void theSCostIsPlannedOntoTheCheapestOfSeveralEligibleCopies() {
		MainWindow mw = new MainWindow();
		CardData cloud = makeTraitCard("Cloud", "Fire", "Backup", CROSS_SLASH);
		placeP2Backup(mw, 0, cloud);
		placeP2Backup(mw, 1, makeFieldAbilityCard("Alchemist", "Fire", "Backup", ""));
		placeP2Backup(mw, 2, makeFieldAbilityCard("Alchemist", "Fire", "Backup", ""));
		mw.gameState.getP2Hand().add(makeCostedTraitCard("Cloud", "Fire", "Backup", 2, CROSS_SLASH));
		mw.gameState.getP2Hand().add(makeCostedTraitCard("Cloud", "Fire", "Backup", 6, CROSS_SLASH));

		// Both copies can pay the 《S》, so the choice is only about which one P2 keeps. Every hand
		// card is worth 2 CP whatever it cost to play, so setting the cheap copy aside for the 《S》
		// and letting the dear one pay the 《1》 is strictly the worse trade — reversed here.
		assertEquals(List.of(1), planAbilityDiscards(mw, cloud.actionAbilities().get(0), cloud, true),
				"the dear copy pays the CP; the cheap one is held back for the 《S》");
	}

	@Test
	void anUnpayableP2ActivationReportsItselfRatherThanReturningQuietly() {
		MainWindow mw = new MainWindow();
		CardData cloud = makeTraitCard("Cloud", "Fire", "Backup", BLADE_BEAM);
		placeP2Backup(mw, 0, cloud);

		// Nothing in hand to pay the 《S》 and no Crystal to stand in for it. The payment backs out
		// before committing anything, which is exactly the board the Main Phase scan just read — so
		// the answer has to come back to the caller, or it offers the same ability again forever.
		assertFalse(mw.autoAbilityTriggers.executeP2AbilityActivation(cloud.actionAbilities().get(0),
				cloud, () -> {}, new ArrayList<>(), new ArrayList<>(), 0),
				"an activation that committed nothing must not read as one that happened");
		assertEquals(0, mw.gameState.stackSize(), "and nothing reached the stack");
	}

	@Test
	void aPayableP2ActivationReportsSuccess() {
		MainWindow mw = new MainWindow();
		CardData cloud = makeTraitCard("Cloud", "Fire", "Backup", BLADE_BEAM);
		placeP2Backup(mw, 0, cloud);
		mw.gameState.getP2Hand().add(makeTraitCard("Cloud", "Fire", "Backup", BLADE_BEAM));

		// The other half of the contract: with a payer in hand the same call answers true, so the
		// false above is the payment reporting a bail-out and not a constant.
		assertTrue(mw.autoAbilityTriggers.executeP2AbilityActivation(cloud.actionAbilities().get(0),
				cloud, () -> {}, new ArrayList<>(), new ArrayList<>(), 0),
				"the ability reached the stack");
		assertEquals(1, mw.gameState.stackSize());
		assertTrue(mw.gameState.getP2Hand().isEmpty(), "the 《S》 copy was discarded to pay for it");
	}
}
