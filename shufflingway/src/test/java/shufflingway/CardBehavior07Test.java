package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import shufflingway.net.ChoiceKind;

import org.mockito.InOrder;

/** Card behavior tests, one of CardBehaviorNNTest's numbered parts: {@link CardBehaviorSupport} says how they are laid out. */
public class CardBehavior07Test extends CardBehaviorSupport {

	// =========================================================================================
	// PickGate — the "with different names" / "each of a different Element" rider shared by
	// Kefka's Break Zone selection and Golbez's search.
	// =========================================================================================

	@Test
	void distinctNamesRefusesASecondCopyOfANameAndNothingElse() {
		CardData a1 = makeForward("Alpha", "Fire", 3, 7000);
		CardData a2 = makeForward("Alpha", "Ice",  3, 7000);
		CardData b  = makeForward("Beta",  "Fire", 3, 7000);

		assertTrue(PickGate.DISTINCT_NAMES.allows(List.of(), a1));
		assertFalse(PickGate.DISTINCT_NAMES.allows(List.of(a1), a2), "same name, different element");
		assertTrue(PickGate.DISTINCT_NAMES.allows(List.of(a1), b), "same element, different name");
	}

	@Test
	void distinctElementsSpendsEveryElementAMultiElementCardCarries() {
		CardData fire     = makeForward("Fire One",  "Fire",      2, 5000);
		CardData ice      = makeForward("Ice One",   "Ice",       2, 5000);
		CardData fireIce  = makeForward("Both",      "Fire/Ice",  2, 5000);
		CardData wind     = makeForward("Wind One",  "Wind",      2, 5000);

		assertFalse(PickGate.DISTINCT_ELEMENTS.allows(List.of(fire), fireIce),
				"a standing Fire pick blocks a Fire/Ice card");
		assertFalse(PickGate.DISTINCT_ELEMENTS.allows(List.of(fireIce), ice),
				"and a standing Fire/Ice pick blocks a later Ice card");
		assertTrue(PickGate.DISTINCT_ELEMENTS.allows(List.of(fireIce), wind),
				"an element it does not carry is still free");
	}

	@Test
	void distinctElementsAndCostsMustClearBothRules() {
		CardData fire2 = makeForward("Fire Two", "Fire", 2, 5000);
		CardData fire3 = makeForward("Fire Three", "Fire", 3, 5000);
		CardData ice2  = makeForward("Ice Two",  "Ice",  2, 5000);
		CardData ice3  = makeForward("Ice Three","Ice",  3, 5000);

		assertFalse(PickGate.DISTINCT_ELEMENTS_AND_COSTS.allows(List.of(fire2), fire3),
				"a shared Element is refused however it is priced");
		assertFalse(PickGate.DISTINCT_ELEMENTS_AND_COSTS.allows(List.of(fire2), ice2),
				"and a shared cost is refused whatever its Element");
		assertTrue(PickGate.DISTINCT_ELEMENTS_AND_COSTS.allows(List.of(fire2), ice3),
				"differing in both is what the rider asks for");
	}

	@Test
	void aGateReportsHowLargeASelectionItCanActuallyAdmit() {
		// What a mandatory "select as many as possible" confirms at, and what stops an ungated
		// auto-pick from taking a whole pool that is not a legal hand.
		CardData d1 = makeForward("Demon",   "Fire", 5, 9000);
		CardData d2 = makeForward("Demon",   "Fire", 5, 9000);
		CardData g  = makeForward("Goddess", "Wind", 5, 9000);

		assertEquals(2, PickGate.DISTINCT_NAMES.maxSelectable(List.of(d1, d2, g), 3));
		assertEquals(1, PickGate.DISTINCT_NAMES.maxSelectable(List.of(d1, d2, g), 1), "capped");
		assertEquals(3, PickGate.ANY.maxSelectable(List.of(d1, d2, g), 3));
	}

	// =========================================================================================
	// 1-135L Golbez — "you may search for up to 4 Forwards of cost 2, each of a different Element
	// and play them onto the field. Their auto-abilities will not trigger."
	//
	// Two riders, and both were being lost. "each of a different Element" sits where
	// SEARCH_DECK_PATTERN expects the destination clause, so the ability did not parse at all. And
	// once it did, "Their auto-abilities will not trigger" was worse than useless: the search
	// parser hands whatever follows its match to parse(), and a sentence that comes back null is
	// dropped without a word — four Forwards would arrive firing everything they print.
	//
	// The suppression is also the reason MainWindow counts arrivals rather than flagging one. The
	// old one-shot flag silenced the first card of the four and let the other three off.
	// =========================================================================================

	private static final String GOLBEZ_LEAVES =
			"search for up to 4 Forwards of cost 2, each of a different Element and play them onto "
			+ "the field. Their auto-abilities will not trigger.";

	@Test
	void golbezParsesWithBothOfHisRiders() {
		assertEquals("SearchDeck", ActionResolver.matchedPatternName(GOLBEZ_LEAVES, null));
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(GOLBEZ_LEAVES, null).accept(ctx);

		verify(ctx).searchDeckForCardWithRiders(true, false, false, false, 2, null,
				null, null, null, null, null, null, "field", 4, false, null,
				PickGate.DISTINCT_ELEMENTS, true, -1, false);
	}

	@Test
	void andAnOtherwiseIdenticalSearchCarriesNeitherRider() {
		// The control: without the two phrases the same sentence goes to the plain primitive, so a
		// future widening that started claiming ordinary searches would show up here.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(
				"search for up to 4 Forwards of cost 2 and play them onto the field.", null)
				.accept(ctx);

		verify(ctx).searchDeckForCard(true, false, false, false, 2, null,
				null, null, null, null, null, null, "field", 4, false, null);
		verify(ctx, never()).searchDeckForCardWithRiders(anyBoolean(), anyBoolean(), anyBoolean(),
				anyBoolean(), anyInt(), any(), any(), any(), any(), any(), any(), any(), any(),
				anyInt(), anyBoolean(), any(), any(), anyBoolean(), anyInt(), anyBoolean());
	}

	// =========================================================================================
	// 11-061L Yuna: "When Yuna enters the field, you may pay 《Wind》《Wind》《Wind》《2》. When you do
	// so, search for up to 6 Summons, each of a different Element and cost and add them to your
	// hand."
	//
	// The one printing that constrains a search two ways at once, and it sits directly on Golbez's
	// rider: "each of a different Element" is a prefix of "each of a different Element and cost", so
	// the Element rider took its half and left "and cost" standing where the destination clause
	// belongs. The search then did not parse at all — the same failure the Element rider was lifted
	// out of the text to fix, one wording further along.
	//
	// Her cost run is priced by tallyPayRun, which counts an element token as the one CP it is;
	// payRunElementNeeds carries which element, and the payment enforces it (see 28-001R Ursula).
	// =========================================================================================

	private static final String YUNA_11_061L_SEARCH =
			"search for up to 6 Summons, each of a different Element and cost and add them to your hand.";

	@Test
	void yunaIsNamedForTheSearchHerWindBuys() {
		CardData yuna = makeForward("Yuna", "Wind", 3, 7000);
		assertEquals("PayCp(SearchDeck)", ActionResolver.fullDescription(
				"pay 《Wind》《Wind》《Wind》《2》. When you do so, " + YUNA_11_061L_SEARCH, yuna));
	}

	@Test
	void yunasTwoRidersReachTheSelectionAsOneGate() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(YUNA_11_061L_SEARCH, null).accept(ctx);

		verify(ctx).searchDeckForCardWithRiders(false, false, false, true, -1, null,
				null, null, null, null, null, null, "hand", 6, false, null,
				PickGate.DISTINCT_ELEMENTS_AND_COSTS, false, -1, false);
	}

	@Test
	void theElementRiderAloneStillMeansElementAlone() {
		// The control for the prefix: drop "and cost" and the older gate is what reaches the
		// selection, so a combined rider read too eagerly would show up here.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(
				"search for up to 6 Summons, each of a different Element and add them to your hand.",
				null).accept(ctx);

		verify(ctx).searchDeckForCardWithRiders(false, false, false, true, -1, null,
				null, null, null, null, null, null, "hand", 6, false, null,
				PickGate.DISTINCT_ELEMENTS, false, -1, false);
	}

	@Test
	void herMixedCostRunIsPricedAtFiveCp() {
		int[] tally = AutoAbilityTriggers.tallyPayRun("《Wind》《Wind》《Wind》《2》");
		assertEquals(5, tally[0], "three element tokens at 1 CP each, plus the generic 2");
		assertEquals(0, tally[1], "no X in the run");
	}

	@Test
	void theSilencingRiderIsReadEvenWithoutTheElementRider() {
		// It is lifted off the text separately, so it has to work on its own — the singular
		// wording (22-058H, 20-045C) reaches other parsers, but a search could print either.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("search for up to 2 Forwards of cost 2 and play them onto the field. "
				+ "Their auto-abilities will not trigger.", null).accept(ctx);

		verify(ctx).searchDeckForCardWithRiders(true, false, false, false, 2, null,
				null, null, null, null, null, null, "field", 2, false, null,
				PickGate.ANY, true, -1, false);
	}

	@Test
	void golbezTakesOneForwardPerElementAndNoMore() {
		// Through the CPU's side, which resolves a search without a modal picker. The deck holds
		// five cost-2 Forwards across three Elements, so the ceiling that bites is the Element
		// rule and not the printed 4.
		MainWindow mw = new MainWindow();
		java.util.Deque<CardData> deck = mw.gameState.getP2MainDeck();
		deck.add(makeForward("Fire A", "Fire",  2, 5000));
		deck.add(makeForward("Fire B", "Fire",  2, 5000));
		deck.add(makeForward("Ice A",  "Ice",   2, 5000));
		deck.add(makeForward("Wind A", "Wind",  2, 5000));
		deck.add(makeForward("Wind B", "Wind",  2, 5000));

		ActionResolver.parse(GOLBEZ_LEAVES, null).accept(mw.buildGameContext(false));

		List<String> elements = mw.p2ForwardCards.stream().map(CardData::element).sorted().toList();
		assertEquals(3, elements.size(), "three Elements available, so three Forwards");
		assertEquals(List.of("Fire", "Ice", "Wind"), elements, "and one of each");
	}

	@Test
	void andAMultiElementForwardSpendsBothOfItsElements() {
		// Fire/Ice and Fire cannot both be taken, whichever the CPU reaches for first: the pair
		// shares Fire either way round. Two cards on offer, one Forward on the field.
		MainWindow mw = new MainWindow();
		java.util.Deque<CardData> deck = mw.gameState.getP2MainDeck();
		deck.add(makeForward("Both",   "Fire/Ice", 2, 5000));
		deck.add(makeForward("Fire A", "Fire",     2, 5000));

		ActionResolver.parse(GOLBEZ_LEAVES, null).accept(mw.buildGameContext(false));

		assertEquals(1, mw.p2ForwardCards.size(),
				"a Fire/Ice card is blocked by a standing Fire pick, and blocks one in its turn");
	}

	@Test
	void andWhateverIsTakenSharesNoElementWithTheRest() {
		// The general rule, over a pool where more than one legal hand exists — which hand the CPU
		// lands on is its own business, but every one of them has to be element-disjoint.
		MainWindow mw = new MainWindow();
		java.util.Deque<CardData> deck = mw.gameState.getP2MainDeck();
		deck.add(makeForward("Both",   "Fire/Ice", 2, 5000));
		deck.add(makeForward("Fire A", "Fire",     2, 5000));
		deck.add(makeForward("Ice A",  "Ice",      2, 5000));
		deck.add(makeForward("Wind A", "Wind",     2, 5000));

		ActionResolver.parse(GOLBEZ_LEAVES, null).accept(mw.buildGameContext(false));

		List<CardData> played = List.copyOf(mw.p2ForwardCards);
		assertFalse(played.isEmpty(), "something was taken");
		for (int i = 0; i < played.size(); i++)
			for (int j = i + 1; j < played.size(); j++)
				assertTrue(PickGate.DISTINCT_ELEMENTS.allows(List.of(played.get(i)), played.get(j)),
						played.get(i).name() + " and " + played.get(j).name() + " share an Element");
	}

	@Test
	void andNothingGolbezPlaysFiresItsEnterTheFieldAbility() {
		// The rider names all of them. A one-shot suppression would let the second and third
		// arrival off, which on a board of ETF Forwards is most of what the ability does.
		MainWindow mw = new MainWindow();
		String etf = "When Watcher enters the field, draw 1 card.";
		java.util.Deque<CardData> deck = mw.gameState.getP2MainDeck();
		for (String element : List.of("Fire", "Ice", "Wind"))
			deck.add(makeAutoAbilityForward("Watcher", element, 5000, etf));
		// Cost 2, which the factory above does not set — rebuild them at the cost Golbez asks for.
		deck.clear();
		for (String element : List.of("Fire", "Ice", "Wind"))
			deck.add(makeCostTwoAutoForward("Watcher " + element, element, etf));
		int handBefore = mw.gameState.getP2Hand().size();

		ActionResolver.parse(GOLBEZ_LEAVES, null).accept(mw.buildGameContext(false));

		assertEquals(3, mw.p2ForwardCards.size(), "one Forward of each Element arrived");
		assertEquals(handBefore, mw.gameState.getP2Hand().size(),
				"and not one of them drew a card");
		assertEquals(0, mw.suppressAutoAbilityForNextCards,
				"the suppression was spent exactly, leaving nothing armed for the next arrival");
	}

	/** A cost-2 Forward carrying an auto-ability, which Golbez's cost filter is written for. */
	private static CardData makeCostTwoAutoForward(String name, String element, String text) {
		return new CardData(null, name, element, 2, 5000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	// =========================================================================================
	// 4-035R Cid Randell — "When your opponent's Forward enters the field, if your opponent
	// doesn't pay 《1》, dull that Forward."
	//
	// Dormant on two counts. The subject writes the possessive in front, and only the suffix
	// spelling ("a Forward of your opponent") was being reclassified onto the opponent-side
	// watcher trigger, so this one kept trigger "enters the field" with a subject no card can ever
	// be named — nothing dispatched it at all. And its effect did not parse: parseTargetAction
	// reads "dull it and Freeze it" but had no branch for plain dulling, so the gate around it
	// declined for want of an action.
	// =========================================================================================

	private static final String CID_RANDELL_TEXT =
			"When your opponent's Forward enters the field, if your opponent doesn't pay 《1》, "
			+ "dull that Forward.";

	@Test
	void cidRandellsTriggerReadsAsAnOpponentSideWatcher() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(CID_RANDELL_TEXT);
		assertEquals(1, autos.size());
		assertEquals("enters opponent's field", autos.get(0).trigger(),
				"the possessive spelling is the same trigger as \"a Forward of your opponent\"");
		assertEquals("a Forward", autos.get(0).triggerCard(),
				"and normalised to the subject the dispatcher matches against");
	}

	@Test
	void andTheSuffixSpellingStillReadsTheSameWay() {
		// The form that already worked, asserted beside the new one so a change to either shows up
		// as a difference between them rather than as two separate failures.
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"When a Forward of your opponent enters the field, dull it and Freeze it.");
		assertEquals(1, autos.size());
		assertEquals("enters opponent's field", autos.get(0).trigger());
		assertEquals("a Forward", autos.get(0).triggerCard());
	}

	@Test
	void cidRandellDullsTheEnteringForwardWhenTheTollGoesUnpaid() {
		CardData cid = makeForward("Cid Randell", "Ice", 4, 8000);
		ForwardTarget entering = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(entering));
		// The opponent declining is the primitive running its onNotPaid callback.
		doAnswer(inv -> { ((Runnable) inv.getArgument(1)).run(); return null; })
				.when(ctx).opponentMayPayToPreventAction(anyInt(), any());

		ActionResolver.parse(effectOf(CID_RANDELL_TEXT), cid).accept(ctx);

		verify(ctx).opponentMayPayToPreventAction(eq(1), any());
		verify(ctx).dullTarget(entering);
	}

	@Test
	void andLeavesItAloneWhenTheTollIsPaid() {
		CardData cid = makeForward("Cid Randell", "Ice", 4, 8000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets())
				.thenReturn(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		// Paying is the primitive never running the callback.
		doNothing().when(ctx).opponentMayPayToPreventAction(anyInt(), any());

		ActionResolver.parse(effectOf(CID_RANDELL_TEXT), cid).accept(ctx);

		verify(ctx, never()).dullTarget(any());
	}

	@Test
	void plainDullingIsNowATargetActionInItsOwnRight() {
		// The missing branch, exercised directly. "Dull it and Freeze it" already resolved and has
		// to keep resolving as the pair rather than being claimed by the new plain reading.
		assertNotNull(ActionResolver.parseTargetAction("dull it.", 0));
		assertNotNull(ActionResolver.parseTargetAction("dull that Forward.", 0));
		assertNull(ActionResolver.parseTargetAction("dull that Forward and draw 1 card.", 0),
				"the demonstrative is only read as a whole sentence");

		GameContext pair = mock(GameContext.class);
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		ActionResolver.parseTargetAction("dull it and Freeze it.", 0).accept(pair, List.of(t));
		verify(pair).dullAndFreezeTarget(t);
		verify(pair, never()).dullTarget(t);
	}

	@Test
	void aPossessiveSubjectWatcherFiresOnARealBoardWithTheEnteringCardAsItsTarget() {
		// What the reclassification buys, on a real board. Cid Randell's own toll cannot be
		// exercised here: opponentMayPayToPreventAction opens a modal payment dialog whichever side
		// is paying, so a headless run stops there waiting to be dismissed. His trigger is what
		// changed, so this asserts the trigger — the same possessive subject carrying the
		// payment-free wording 26-032L Charlotte prints, which reaches dispatch by the same route.
		String text = "When your opponent's Forward enters the field, dull it and Freeze it.";
		MainWindow mw = new MainWindow();
		CardData watcher = new CardData(null, "Watcher", "Ice", 4, 8000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
		placeP1Forward(mw, watcher);

		CardData arriving = makeForward("Arriving", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(arriving, false);
		mw.placeP2CardInForwardZone(arriving);

		assertEquals(1, mw.p2ForwardCards.size());
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0),
				"the watcher fired with the entering Forward preloaded as its target");
		assertTrue(mw.p2ForwardFrozen.get(0), "and froze it as well");
	}

	@Test
	void andAWatcherThisEngineCannotPointAtTheEnteringCardStaysDormant() {
		// 20-102L Mira reaches the same dispatch now that her possessive subject is reclassified,
		// but "you may pay 《1》 and discard 1 Monster. When you do so, break that Forward."
		// parses today as the discard alone. Running it would pay the cost and drop the payoff, so
		// the dispatcher skips it until the sentence is wired.
		String miraText = "When an opponent's Forward enters the field, you may pay 《1》 and "
				+ "discard 1 Monster. When you do so, break that Forward.";
		List<AutoAbility> autos = CardData.parseAutoAbilities(miraText);
		assertEquals("enters opponent's field", autos.get(0).trigger(), "reclassified all the same");

		MainWindow mw = new MainWindow();
		CardData mira = new CardData(null, "Mira", "Wind", 5, 9000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), autos, List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, miraText);
		placeP1Forward(mw, mira);
		mw.gameState.getP1Hand().add(makeForward("A Monster", "Wind", 2, 5000));
		int handBefore = mw.gameState.getP1Hand().size();

		CardData arriving = makeForward("Arriving", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(arriving, false);
		mw.placeP2CardInForwardZone(arriving);

		assertEquals(handBefore, mw.gameState.getP1Hand().size(), "no card was discarded");
		assertEquals(1, mw.p2ForwardCards.size(), "and nothing was broken either");
	}

	@Test
	void guardiansGatedDullStopsResolvingUnconditionally() {
		// 24-075C Guardian: "choose up to 2 Forwards. If you control 4 or more Lightning Backups,
		// dull them." Collateral from the same gap. The "If you control N or more …" branch is
		// guarded on parseTargetAction being able to read its action, and with no plain-dull branch
		// that guard failed — so the gate was skipped and the chain fell through to an
		// unconditional dull, which dulled two Forwards off a board of zero Lightning Backups.
		String text = "choose up to 2 Forwards. If you control 4 or more Lightning Backups, dull them.";
		assertEquals("ChooseCharacter / IfSelfControlsNElementTypeAction",
				ActionResolver.fullDescription(text, null), "the gate is named, not swallowed");

		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(t));
		when(ctx.selfFieldCount(eq("Lightning"), anyBoolean(), anyBoolean(), anyBoolean()))
				.thenReturn(3);

		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx, never()).dullTarget(any());
	}

	// =========================================================================================
	// 16-011L Squall — a blocker that leaves the field between the block and the damage.
	//
	// "When Squall attacks, deal 4000 damage to all the Forwards opponent controls." and "When
	// Squall is blocked, deal 4000 damage to all the Forwards opponent controls." Both are his,
	// and the second one can finish off the very Forward that just blocked him.
	//
	// resolveCombat was handed the indices recorded when the block was declared and used them for
	// everything after. The is-blocked trigger and a full priority round both run in between, and
	// breaking a Forward compacts its row — so those indices went stale. Reading First Strike off
	// one threw IndexOutOfBoundsException, which left the Attack Phase stalled on damage
	// resolution with priority still held and the game unplayable.
	// =========================================================================================

	private static final String SQUALL_COMBAT_TRIGGERS =
			"When Squall attacks, deal 4000 damage to all the Forwards opponent controls."
			+ "[[br]] When Squall is blocked, deal 4000 damage to all the Forwards opponent controls.";

	private static CardData squallWithCombatTriggers() {
		return new CardData(null, "Squall", "Fire", 4, 8000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(SQUALL_COMBAT_TRIGGERS), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, SQUALL_COMBAT_TRIGGERS);
	}

	@Test
	void combatSurvivesTheBlockerBeingBrokenBeforeDamage() {
		MainWindow mw = new MainWindow();
		CardData squall = squallWithCombatTriggers();
		placeP1Forward(mw, squall);

		// Barret first, so the blocker sits at index 1 and its index moves when Barret breaks —
		// which is what turned a crash into the wrong card on the boards where it did not crash.
		CardData barret = makeForward("Barret", "Fire", 3, 7000);
		CardData cloud  = makeForward("Cloud",  "Fire", 4, 8000);
		placeP2Forward(mw, barret);
		placeP2Forward(mw, cloud);

		// The attack trigger has already landed: 4000 on each, exactly as the reported game had it.
		mw.p2ForwardDamage.set(0, 4000);
		mw.p2ForwardDamage.set(1, 4000);

		// Cloud blocks, and the is-blocked trigger breaks both of them before damage resolves.
		assertDoesNotThrow(() -> {
			mw.autoAbilityTriggers.triggerAutoAbilitiesForIsBlocked(squall, true);
			mw.resolveCombat(squall, true, 0, cloud, false, 1);
		}, "the blocker's index is stale by the time damage resolves");

		assertTrue(mw.p2ForwardCards.isEmpty(), "both of the opponent's Forwards were broken");
		assertTrue(mw.p1ForwardCards.contains(squall), "and Squall is still standing");
	}

	@Test
	void andASurvivingBlockerIsStillTheOneThatFightsAfterTheRowShifts() {
		// The half a crash guard alone would not catch: the row compacted under the blocker, so the
		// declared index now names a different card. Combat has to follow the blocker, not the slot.
		MainWindow mw = new MainWindow();
		CardData attacker = makeForward("Attacker", "Fire", 3, 5000);
		placeP1Forward(mw, attacker);

		CardData bystander = makeForward("Bystander", "Ice", 2, 3000);
		CardData blocker   = makeForward("Blocker",   "Ice", 5, 9000);
		placeP2Forward(mw, bystander);
		placeP2Forward(mw, blocker);

		// Something removes the bystander between the block and the damage; the blocker slides from
		// index 1 to index 0.
		mw.breakP2Forward(0);
		assertSame(blocker, mw.p2ForwardCards.get(0));

		mw.resolveCombat(attacker, true, 0, blocker, false, 1);

		assertEquals(5000, mw.p2ForwardDamage.get(0),
				"the blocker took the attacker's damage, at the index it now occupies");
		assertFalse(mw.p1ForwardCards.contains(attacker),
				"and the 9000-power blocker struck back hard enough to break it");
	}

	@Test
	void andAnAttackerThatLeavesTheFieldTakesTheBattleWithIt() {
		MainWindow mw = new MainWindow();
		CardData attacker = makeForward("Attacker", "Fire", 3, 5000);
		CardData blocker  = makeForward("Blocker",  "Ice",  3, 5000);
		placeP1Forward(mw, attacker);
		placeP2Forward(mw, blocker);

		mw.breakP1Forward(0);

		mw.resolveCombat(attacker, true, 0, blocker, false, 0);

		assertEquals(0, mw.p2ForwardDamage.get(0),
				"a blocker whose attacker is gone is in no battle and takes nothing");
	}

	@Test
	void aBlockerBrokenBeforeDamageSparesThePlayerToo() {
		// A blocked attacker deals no damage to the player, and that stays true when the blocker
		// leaves the battle before damage — the attack was blocked either way.
		MainWindow mw = new MainWindow();
		CardData attacker = makeForward("Attacker", "Fire", 3, 5000);
		CardData blocker  = makeForward("Blocker",  "Ice",  3, 5000);
		placeP1Forward(mw, attacker);
		placeP2Forward(mw, blocker);
		for (int i = 0; i < 8; i++)
			mw.gameState.getP2MainDeck().add(makeForward("Deck" + i, "Fire", 1, 1000));

		mw.breakP2Forward(0);
		mw.resolveCombat(attacker, true, 0, blocker, false, 0);

		assertEquals(0, mw.gameState.getP2DamageZone().size(), "no point reaches the player");
	}

	@Test
	void theFieldLocatorFollowsTheInstanceAndNotTheName() {
		// CardData is a record, so two copies of one printing are equal to each other. An equality
		// search would answer for a copy that was never in this battle; combat is about the
		// instance that was declared. (One player cannot field both copies at once — the
		// same-name rule sends the second to the Break Zone — so the two are separated by side.)
		MainWindow mw = new MainWindow();
		CardData mine   = makeForward("Twin", "Fire", 3, 7000);
		CardData theirs = makeForward("Twin", "Fire", 3, 7000);
		CardData spare  = makeForward("Twin", "Fire", 3, 7000);
		placeP1Forward(mw, mine);
		placeP2Forward(mw, theirs);
		assertNotEquals(mine, theirs, "two copies of one printing are two cards");

		assertEquals(0, mw.currentFieldTargetOf(theirs, false, -1).idx());
		assertNull(mw.currentFieldTargetOf(mine, false, -1),
				"P1's copy is not on P2's field, however equal the two are");
		assertNull(mw.currentFieldTargetOf(spare, false, -1),
				"and a copy that was never on the field is not on it");
	}

	@Test
	void andReadsAPrimedTopCardAsTheSlotItStandsOn() {
		MainWindow mw = new MainWindow();
		CardData under = makeForward("Under", "Fire", 3, 7000);
		CardData top   = makeForward("Top",   "Fire", 5, 9000);
		placeP2Forward(mw, under);
		mw.stackPrimed(false, 0, top);

		assertEquals(0, mw.currentFieldTargetOf(top, false, -1).idx(),
				"the primed top card stands where its slot stands");
		assertEquals(0, mw.currentFieldTargetOf(under, false, -1).idx(),
				"and so does the card underneath it");
	}

	// =========================================================================================
	// 24-052L Belgemine — the two ordinal-Summon triggers.
	//
	// "During each turn, when you cast the second Summon you've cast, choose up to 2 Forwards.
	// Deal them 4000 damage." and "…the third Summon you've cast, choose up to 3 Forwards
	// opponent controls. Your opponent puts them at the bottom of their owner's deck in any
	// order."
	//
	// The trigger half was already wired: CardData reads the ordinal into a "cast nth summon N"
	// key and MainWindow.pushSummonOnStack fires it as each Summon is counted. What these cover is
	// the effect half — in particular the third ability's plural bottom-of-deck wording, which no
	// followup pattern read, and the multi-target removal underneath it.
	// =========================================================================================

	private static final String BELGEMINE_24_052L =
			"Belgemine cannot be chosen by Summons.[[br]]"
			+ "During each turn, when you cast the second Summon you've cast, choose up to 2 Forwards. "
			+ "Deal them 4000 damage.[[br]]"
			+ "During each turn, when you cast the third Summon you've cast, choose up to 3 Forwards "
			+ "opponent controls. Your opponent puts them at the bottom of their owner's deck in any order.";

	@Test
	void belgeminesTwoOrdinalSummonTriggersCarryTheCountsTheyName() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(BELGEMINE_24_052L);
		assertEquals(2, autos.size(), "the shield is a field ability, not a third trigger");
		assertEquals(CardData.nthCastTrigger(true, 2), autos.get(0).trigger());
		assertEquals(CardData.nthCastTrigger(true, 3), autos.get(1).trigger());
	}

	@Test
	void belgeminesSecondSummonTriggerDealsFourThousandToBothChosenForwards() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		ForwardTarget a = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		ForwardTarget b = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(a, b)));

		String effect = CardData.parseAutoAbilities(BELGEMINE_24_052L).get(0).effectText();
		Consumer<GameContext> parsed = ActionResolver.parse(effect, null);
		assertNotNull(parsed, effect);
		parsed.accept(ctx);

		verify(ctx).damageTarget(a, 4000);
		verify(ctx).damageTarget(b, 4000);
	}

	@Test
	void belgeminesThirdSummonTriggerBuriesEveryChosenForwardUnderItsOwnersDeck() {
		MainWindow mw = new MainWindow();
		CardData first  = makeForward("Opp First",  "Water", 2, 5000);
		CardData second = makeForward("Opp Second", "Water", 3, 6000);
		CardData third  = makeForward("Opp Third",  "Water", 4, 7000);
		placeP2Forward(mw, first);
		placeP2Forward(mw, second);
		placeP2Forward(mw, third);

		GameContext ctx = mw.buildGameContext(true);   // P1 controls Belgemine
		ctx.preloadTargets(List.of(
				new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD),
				new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD),
				new ForwardTarget(false, 2, ForwardTarget.CardZone.FORWARD)));

		String effect = CardData.parseAutoAbilities(BELGEMINE_24_052L).get(1).effectText();
		Consumer<GameContext> parsed = ActionResolver.parse(effect, null);
		assertNotNull(parsed, effect);
		parsed.accept(ctx);

		assertTrue(mw.p2ForwardCards.isEmpty(), "all three chosen Forwards should leave the field");
		// Every one of them, and each exactly once. Walking the selection in index order sent the
		// second and third picks to whichever cards had slid into their slots, which left one
		// Forward on the board and buried another twice.
		List<CardData> deck = new ArrayList<>(mw.gameState.getP2MainDeck());
		assertEquals(3, deck.size(), "three Forwards buried, no more and no fewer");
		assertTrue(deck.containsAll(List.of(first, second, third)), "and all three are the ones chosen");
	}

	@Test
	void belgeminesThirdSummonTriggerLeavesTheControllersOwnForwardsAlone() {
		// "Forwards opponent controls" — the selection is one-sided, and the burial follows it.
		MainWindow mw = new MainWindow();
		CardData mine  = makeForward("Mine", "Wind", 2, 5000);
		CardData yours = makeForward("Yours", "Water", 2, 5000);
		placeP1Forward(mw, mine);
		placeP2Forward(mw, yours);

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));

		ActionResolver.parse(CardData.parseAutoAbilities(BELGEMINE_24_052L).get(1).effectText(), null)
				.accept(ctx);

		assertEquals(List.of(mine), mw.p1ForwardCards, "P1's own Forward is untouched");
		assertTrue(mw.p2ForwardCards.isEmpty());
	}

	// =========================================================================================
	// 18-115L Melvien — "When Melvien enters the field, choose up to 2 Backups and up to 2 other
	// Backups. Activate the former and Freeze the latter."
	//
	// The former/latter parser already read the two groups and both actions. What it could not do
	// was keep them apart: "other" was enforced by excluding the first group's *first* pick by
	// card name, which is the only exclusion the general selection offers. Melvien is the one
	// printing whose first group can hold two cards, so it is the one where that shows — the
	// second group could re-take the first group's other member, and a same-named Backup that was
	// never chosen was barred from it.
	// =========================================================================================

	private static final String MELVIEN_18_115L =
			"When Melvien enters the field, choose up to 2 Backups and up to 2 other Backups. "
			+ "Activate the former and Freeze the latter.";

	/** The two Backup groups a mocked selection hands back, in the order the parser asks for them. */
	private static GameContext melvienContext(List<ForwardTarget> group1, List<ForwardTarget> group2) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(group1), new ArrayList<>(group2));
		return ctx;
	}

	@Test
	void melvienActivatesTheFirstGroupAndFreezesTheSecond() {
		ForwardTarget a = new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP);
		ForwardTarget b = new ForwardTarget(true, 1, ForwardTarget.CardZone.BACKUP);
		ForwardTarget c = new ForwardTarget(true, 2, ForwardTarget.CardZone.BACKUP);
		ForwardTarget d = new ForwardTarget(true, 3, ForwardTarget.CardZone.BACKUP);
		GameContext ctx = melvienContext(List.of(a, b), List.of(c, d));

		String effect = CardData.parseAutoAbilities(MELVIEN_18_115L).get(0).effectText();
		Consumer<GameContext> parsed = ActionResolver.parse(effect, null);
		assertNotNull(parsed, effect);
		parsed.accept(ctx);

		verify(ctx).activateTarget(a);
		verify(ctx).activateTarget(b);
		verify(ctx).freezeTarget(c);
		verify(ctx).freezeTarget(d);
		verify(ctx, never()).freezeTarget(a);
		verify(ctx, never()).activateTarget(c);
	}

	@Test
	void melvienBarsTheWholeFirstGroupFromTheSecondSelection() {
		// Both picks, not just the first, and by slot rather than by name — which is what "other"
		// means. The exclusion is lifted again so it cannot leak into a later selection.
		ForwardTarget a = new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP);
		ForwardTarget b = new ForwardTarget(true, 1, ForwardTarget.CardZone.BACKUP);
		ForwardTarget c = new ForwardTarget(true, 2, ForwardTarget.CardZone.BACKUP);
		GameContext ctx = melvienContext(List.of(a, b), List.of(c));

		ActionResolver.parse(CardData.parseAutoAbilities(MELVIEN_18_115L).get(0).effectText(), null)
				.accept(ctx);

		ArgumentCaptor<List<ForwardTarget>> excluded = ArgumentCaptor.forClass(List.class);
		verify(ctx).setSelectionExclusions(excluded.capture());
		assertEquals(List.of(a, b), excluded.getValue(),
				"both of the first group's picks are barred from the second");
		verify(ctx).clearSelectionExclusions();
	}

	@Test
	void melvienExcludesNothingWhenTheFirstGroupTakesNothing() {
		// "Up to 2" may take none, and then there is nothing for "other" to exclude. Setting an
		// empty exclusion would be harmless but the guard also keeps the clear paired with a set.
		ForwardTarget c = new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP);
		GameContext ctx = melvienContext(List.of(), List.of(c));

		ActionResolver.parse(CardData.parseAutoAbilities(MELVIEN_18_115L).get(0).effectText(), null)
				.accept(ctx);

		verify(ctx, never()).setSelectionExclusions(any());
		verify(ctx, never()).clearSelectionExclusions();
		verify(ctx).freezeTarget(c);
	}

	// =========================================================================================
	// 14-050R Naja Salaheem — "When Naja Salaheem deals damage to your opponent, choose 1
	// Character. Select 1 Counter placed on it. Double all Counters of the same type as the
	// selected Counter on that Character."
	//
	// The sibling of Gestahlian Empire Cid 11-026H's "place 1 additional Counter of the same
	// type", and it asks the same question. Two differences carry the wiring: the payoff doubles
	// the pile rather than adding one to it, and the selection and the payoff are printed as two
	// sentences where 11-026H joins them with a comma — so the followup has to be read before the
	// primary/secondary split, not after it.
	// =========================================================================================

	private static final String NAJA_14_050R =
			"Naja Salaheem cannot be chosen by your opponent's Summons or abilities.[[br]]   "
			+ "When Naja Salaheem deals damage to your opponent, choose 1 Character. "
			+ "Select 1 Counter placed on it. Double all Counters of the same type as the selected "
			+ "Counter on that Character.";

	/** Naja's trigger effect, resolved against {@code mw} with {@code target} already chosen. */
	private static void resolveNaja(MainWindow mw, ForwardTarget target) {
		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(target));
		String effect = CardData.parseAutoAbilities(NAJA_14_050R).get(0).effectText();
		Consumer<GameContext> parsed = ActionResolver.parse(effect, null);
		assertNotNull(parsed, effect);
		parsed.accept(ctx);
	}

	@Test
	void najaSalaheemDoublesTheWholePileOfTheOneCounterTypeOnTheChosenCharacter() {
		MainWindow mw = new MainWindow();
		CardData bearer = makeForward("Counter Bearer", "Wind", 3, 7000);
		placeP1Forward(mw, bearer);
		mw.gameState.placeCounters(bearer, "Shuriken", 3);

		resolveNaja(mw, new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));

		// Doubled, not incremented: three Shuriken Counters become six. The 11-026H sibling would
		// have made four, which is the whole difference between the two printings.
		assertEquals(6, mw.gameState.getCounters(bearer, "Shuriken"));
	}

	@Test
	void najaSalaheemLeavesTheOtherCounterTypesAlone() {
		// "All Counters of the same type as the selected Counter" — one type doubles, the rest do
		// not. With more than one type on the card the choice goes to the player; the AI seat picks
		// for itself, so this drives it from P2's side to keep the test headless.
		MainWindow mw = new MainWindow();
		CardData bearer = makeForward("Counter Bearer", "Wind", 3, 7000);
		mw.gameState.getIdentity().put(bearer, false);
		mw.placeP2CardInForwardZone(bearer);
		mw.gameState.placeCounters(bearer, "Shuriken", 2);
		mw.gameState.placeCounters(bearer, "Warp", 3);

		GameContext ctx = mw.buildGameContext(false);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse(CardData.parseAutoAbilities(NAJA_14_050R).get(0).effectText(), null)
				.accept(ctx);

		int shuriken = mw.gameState.getCounters(bearer, "Shuriken");
		int warp     = mw.gameState.getCounters(bearer, "Warp");
		assertTrue((shuriken == 4 && warp == 3) || (shuriken == 2 && warp == 6),
				"exactly one type doubled, and the other kept its count — got Shuriken " + shuriken
						+ ", Warp " + warp);
	}

	@Test
	void najaSalaheemFizzlesOnACharacterCarryingNoCounters() {
		MainWindow mw = new MainWindow();
		CardData bare = makeForward("Bare", "Wind", 3, 7000);
		placeP1Forward(mw, bare);

		resolveNaja(mw, new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));

		assertTrue(mw.gameState.getCountersMap(bare).isEmpty(),
				"nothing to select means nothing to double");
		assertEquals(List.of(bare), mw.p1ForwardCards, "and the Character is otherwise untouched");
	}

	@Test
	void najaSalaheemsTriggerIsTheDamageToTheOpponentOne() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(NAJA_14_050R);
		assertEquals(1, autos.size(), "the shield is a field ability, not a second trigger");
		assertEquals("deals damage to opponent", autos.get(0).trigger());
		assertEquals("Naja Salaheem", autos.get(0).triggerCard());
	}

	// =========================================================================================
	// 15-023R Werei — "At the end of each of your turns, if your opponent has discarded a card
	// from their hand due to your Summons or abilities this turn, draw 1 card."
	//
	// The end-of-turn trigger already parsed; its effect did not, so the ability resolved to
	// nothing. The turn fact it asks about is the one the discard sites already record against the
	// player who caused it — the same flag Kazusa 15-026C's action ability is gated on, read here
	// as an effect condition rather than a usability restriction.
	// =========================================================================================


	/** Runs Werei's end-of-turn effect for P1, with the caused-discard flag set as given. */
	private static MainWindow resolveWerei(boolean causedDiscard) {
		MainWindow mw = new MainWindow();
		mw.gameState.getP1MainDeck().addLast(makeForward("Drawn", "Wind", 1, 1000));
		mw.p1Turn.causedOpponentDiscardThisTurn = causedDiscard;

		String effect = CardData.parseAutoAbilities(WEREI_15_023R).get(0).effectText();
		Consumer<GameContext> parsed = ActionResolver.parse(effect, null);
		assertNotNull(parsed, effect);
		parsed.accept(mw.buildGameContext(true));
		return mw;
	}

	@Test
	void wereiDrawsWhenYourEffectsMadeTheOpponentDiscardThisTurn() {
		assertEquals(1, resolveWerei(true).gameState.getP1Hand().size());
	}

	@Test
	void wereiDrawsNothingWhenTheOpponentDiscardedNothingToYou() {
		MainWindow mw = resolveWerei(false);
		assertTrue(mw.gameState.getP1Hand().isEmpty(), "the condition is not met, so nothing is drawn");
		assertEquals(1, mw.gameState.getP1MainDeck().size(), "and the card stays on the deck");
	}

	@Test
	void wereisTriggerIsTheEndOfEachOfYourTurnsOne() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(WEREI_15_023R);
		assertEquals(1, autos.size());
		assertEquals("end of your turn", autos.get(0).trigger());
	}

	// =========================================================================================
	// 14-108H Jecht — "When Jecht enters the field, choose 1 Forward. If 1 or more Forwards were
	// attacking this turn, return the chosen Forward to its owner's hand. If 3 or more Forwards
	// were attacking this turn, break the chosen Forward and draw 1 card instead."
	//
	// Two tiers over one selection, and "instead" makes the higher one a replacement rather than
	// an addition — so exactly one arm runs, or neither. Both arms end in ordinary followups, so
	// the branch has to be read before every plain return or break matcher and against the unsplit
	// followup; either half alone reads as an unconditional effect.
	//
	// "Forwards were attacking" counts Forwards, not attacks: the engine's per-turn attack map is
	// keyed by card, so a Forward that attacked twice advances the count once.
	// =========================================================================================

	private static final String JECHT_14_108H_ENTERS =
			"When Jecht enters the field, choose 1 Forward. If 1 or more Forwards were attacking "
			+ "this turn, return the chosen Forward to its owner's hand. If 3 or more Forwards were "
			+ "attacking this turn, break the chosen Forward and draw 1 card instead.";

	/**
	 * P1 resolves Jecht's entry against a single P2 Forward, with {@code attackers} distinct
	 * Forwards already recorded as having attacked this turn.
	 */
	private static MainWindow resolveJechtEntry(int attackers) {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Water", 3, 7000);
		placeP2Forward(mw, victim);
		mw.gameState.getP1MainDeck().addLast(makeForward("Drawn", "Fire", 1, 1000));
		for (int i = 0; i < attackers; i++)
			mw.recordAttackDeclared(makeForward("Attacker " + i, "Fire", 2, 5000));

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		String effect = CardData.parseAutoAbilities(JECHT_14_108H_ENTERS).get(0).effectText();
		Consumer<GameContext> parsed = ActionResolver.parse(effect, null);
		assertNotNull(parsed, effect);
		parsed.accept(ctx);
		return mw;
	}

	@Test
	void jechtReturnsTheChosenForwardWhenOneForwardAttackedThisTurn() {
		MainWindow mw = resolveJechtEntry(1);
		assertTrue(mw.p2ForwardCards.isEmpty(), "the chosen Forward leaves the field");
		assertEquals(1, mw.gameState.getP2Hand().size(), "and goes to its owner's hand");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty(), "the lower tier does not break it");
		assertTrue(mw.gameState.getP1Hand().isEmpty(), "and the draw belongs to the upper tier only");
	}

	@Test
	void jechtStillReturnsTheChosenForwardAtTwoAttackers() {
		// Two clears the lower threshold and not the upper, so the base arm is still the one.
		MainWindow mw = resolveJechtEntry(2);
		assertEquals(1, mw.gameState.getP2Hand().size());
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

	@Test
	void jechtBreaksAndDrawsInsteadWhenThreeForwardsAttackedThisTurn() {
		MainWindow mw = resolveJechtEntry(3);
		assertTrue(mw.p2ForwardCards.isEmpty(), "the chosen Forward leaves the field");
		// "instead" — the upgrade replaces the return rather than following it, so the Forward is
		// in the Break Zone and not in its owner's hand.
		assertEquals(1, mw.gameState.getP2BreakZone().size(), "broken, not bounced");
		assertTrue(mw.gameState.getP2Hand().isEmpty(), "and it did not also go to hand");
		assertEquals(1, mw.gameState.getP1Hand().size(), "and Jecht's controller drew the card");
	}

	@Test
	void jechtDoesNothingToTheChosenForwardWhenNoForwardAttackedThisTurn() {
		// The choice is printed ahead of both conditions, so an unmet threshold spends it and does
		// nothing with it rather than skipping the selection.
		MainWindow mw = resolveJechtEntry(0);
		assertEquals(1, mw.p2ForwardCards.size(), "neither threshold is met");
		assertTrue(mw.gameState.getP2Hand().isEmpty());
		assertTrue(mw.gameState.getP1Hand().isEmpty(), "and nothing is drawn");
	}

	@Test
	void jechtCountsForwardsRatherThanAttackDeclarations() {
		// One Forward attacking three times is one Forward attacking, so the upper tier stays shut.
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Water", 3, 7000);
		placeP2Forward(mw, victim);
		mw.gameState.getP1MainDeck().addLast(makeForward("Drawn", "Fire", 1, 1000));
		CardData busy = makeForward("Busy", "Fire", 2, 5000);
		mw.recordAttackDeclared(busy);
		mw.recordAttackDeclared(busy);
		mw.recordAttackDeclared(busy);

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse(CardData.parseAutoAbilities(JECHT_14_108H_ENTERS).get(0).effectText(), null)
				.accept(ctx);

		assertEquals(1, mw.gameState.getP2Hand().size(), "returned by the lower tier");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty(), "three declarations are not three Forwards");
	}

	@Test
	void breakAndDrawKeepsItsDrawWhenReadAsATargetAction() {
		// The upgrade arm's shape, on its own. "Break it" is an unanchored matcher, so without the
		// break-and-draw reading ahead of it the draw was silently dropped.
		assertEquals("TieredAttackersThisTurn",
				ActionResolver.matchedFollowupName(
						"If 1 or more Forwards were attacking this turn, return the chosen Forward to "
						+ "its owner's hand. If 3 or more Forwards were attacking this turn, break the "
						+ "chosen Forward and draw 1 card instead.", null));
	}

	// =========================================================================================
	// Delita 4-087R, Lulu 7-020C and Kain 9-084H: an optional price paid into the Break Zone.
	//
	// Parsing + board behaviour. All three print "you may put ... into the Break Zone. If you do
	// so, ..." with a qualifier the engine had no slot for, and all three used to lose everything
	// after the first clause: the two auto abilities parsed as a bare "choose 1 Forward" and did
	// nothing with it, and Kain's whole cost sentence was dropped, leaving him an 8-CP Forward
	// with no discount on offer.
	// =========================================================================================

	private static final String DELITA_4_087R_TEXT =
			"When Delita enters the field, choose 1 Forward opponent controls. You may put 1 of your "
			+ "Forwards of the same cost other than Delita into the Break Zone. If you do so, break "
			+ "the chosen Forward.";

	private static final String LULU_7_020C_TEXT =
			"When Lulu enters the field, choose 1 Forward. You may put 1 Backup other than Lulu you "
			+ "control into the Break Zone. If you do so, deal it 7000 damage.";

	private static final String KAIN_9_084H_TEXT =
			"Before paying the cost to play Kain onto the field, you may put 1 active Lightning Backup "
			+ "you control into the Break Zone. If you do so, the cost for playing Kain onto the field "
			+ "is reduced by 5.[[br]] When Kain enters the field, choose 1 Forward opponent controls. "
			+ "It loses 8000 power until the end of the turn.";

	/** A Forward of a given cost whose auto abilities are parsed from {@code text}. */
	private static CardData makePricedAutoForward(String name, String element, int cost, int power,
			String text) {
		return new CardData(null, name, element, cost, power, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	/** A Backup of a given cost whose auto abilities are parsed from {@code text}. */
	private static CardData makePricedAutoBackup(String name, String element, int cost, String text) {
		return new CardData(null, name, element, cost, 0, "Backup", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	/** Seats {@code card} in P2's backup slot {@code slot} without firing its entry trigger. */
	private static void seatP2Backup(MainWindow mw, int slot, CardData card, CardState state) {
		mw.gameState.getIdentity().put(card, false);
		mw.p2BackupCards[slot]  = card;
		mw.p2BackupStates[slot] = state;
	}

	@Test
	void breakTheChosenForwardResolvesAgainstAnAlreadyChosenTarget() {
		// The payoff names the card the ability chose two clauses earlier. "Break it" was the only
		// wording the target-action vocabulary knew, so Delita's half had nowhere to land.
		assertNotNull(ActionResolver.parseTargetAction("break the chosen Forward.", 0));
		assertNotNull(ActionResolver.parseFormerLatterGroupAction("deal it 7000 damage."));
	}

	@Test
	void delitaBreaksTheChosenForwardWhenAMatchingCostForwardIsHandedOver() {
		MainWindow mw = new MainWindow();
		CardData delita  = makePricedAutoForward("Delita", "Earth", 3, 7000, DELITA_4_087R_TEXT);
		CardData tribute = makeForward("Tribute", "Earth", 4, 5000);
		CardData victim  = makeForward("Victim", "Water", 4, 9000);
		placeP2Forward(mw, delita);
		placeP2Forward(mw, tribute);
		placeP1Forward(mw, victim);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(delita, false);
		resolveStack(mw);

		assertTrue(mw.p1ForwardCards.isEmpty(), "the chosen Forward is broken outright");
		assertTrue(mw.gameState.getP1BreakZone().contains(victim));
		assertTrue(mw.gameState.getP2BreakZone().contains(tribute), "and the price was paid");
		assertTrue(mw.p2ForwardCards.contains(delita), "Delita is not the price");
	}

	// The choice is printed ahead of the price and is no part of it, so it is made as the ability goes
	// on the Stack (rule 11.8.9), where the opponent can answer it. Losing the chosen Forward cancels
	// the ability (rule 11.8.19): it does not choose again, and no price is asked for.

	@Test
	void delitaChoosesAsHerAbilityGoesOnTheStackAndDoesNotChooseAgain() {
		MainWindow mw = new MainWindow();
		CardData delita  = makePricedAutoForward("Delita", "Earth", 3, 7000, DELITA_4_087R_TEXT);
		CardData tribute = makeForward("Tribute", "Earth", 4, 5000);
		placeP2Forward(mw, tribute);
		placeP1Forward(mw, makeForward("Samurai", "Water", 4, 9000));
		placeP1Forward(mw, makeForward("Viking", "Ice", 4, 9000));
		placeP2Forward(mw, delita);

		List<ForwardTarget> chosen = mw.gameState.peekStack().preSelectedTargets();
		assertNotNull(chosen, "chosen before the opponent answers");
		assertEquals(1, chosen.size());
		assertTrue(chosen.get(0).isP1());

		mw.buildGameContext(true).returnP1ForwardToHand(chosen.get(0).idx());
		resolveStack(mw);

		assertEquals(1, mw.p1ForwardCards.size(), "the Forward she did not choose is left alone");
		assertTrue(mw.p2ForwardCards.contains(tribute), "and nothing is handed over");
	}

	@Test
	void luluChoosesAsHerAbilityGoesOnTheStackAndDoesNotChooseAgain() {
		MainWindow mw = new MainWindow();
		CardData lulu     = makePricedAutoBackup("Lulu", "Fire", 2, LULU_7_020C_TEXT);
		CardData sidekick = makePlainBackup("Sidekick", "Fire", 1);
		seatP2Backup(mw, 0, lulu, CardState.ACTIVE);
		seatP2Backup(mw, 1, sidekick, CardState.ACTIVE);
		placeP1Forward(mw, makeForward("Samurai", "Water", 4, 7000));
		placeP1Forward(mw, makeForward("Viking", "Ice", 4, 7000));
		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(lulu, false);

		List<ForwardTarget> chosen = mw.gameState.peekStack().preSelectedTargets();
		assertNotNull(chosen, "chosen before the opponent answers");
		assertEquals(1, chosen.size());

		mw.buildGameContext(true).returnP1ForwardToHand(chosen.get(0).idx());
		resolveStack(mw);

		assertEquals(1, mw.p1ForwardCards.size(), "the Forward she did not choose is left alone");
		assertSame(sidekick, mw.p2BackupCards[1], "and nothing is handed over");
	}

	@Test
	void delitaKeepsTheChosenForwardWhenNoForwardOfThatCostCanBeHandedOver() {
		// "of the same cost" is read against the Forward just chosen, not against Delita. A cost-2
		// ally cannot buy the break of a cost-4 Forward, and the payoff must not fire on its own.
		MainWindow mw = new MainWindow();
		CardData delita = makePricedAutoForward("Delita", "Earth", 3, 7000, DELITA_4_087R_TEXT);
		CardData cheap  = makeForward("Cheap Ally", "Earth", 2, 3000);
		CardData victim = makeForward("Victim", "Water", 4, 9000);
		placeP2Forward(mw, delita);
		placeP2Forward(mw, cheap);
		placeP1Forward(mw, victim);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(delita, false);

		assertEquals(List.of(victim), mw.p1ForwardCards, "nothing was paid, so nothing breaks");
		assertTrue(mw.p2ForwardCards.contains(cheap), "and the wrong-cost ally is left alone");
	}

	@Test
	void luluDealsSevenThousandToTheChosenForwardOnceABackupIsHandedOver() {
		MainWindow mw = new MainWindow();
		CardData lulu     = makePricedAutoBackup("Lulu", "Fire", 2, LULU_7_020C_TEXT);
		CardData sidekick = makePlainBackup("Sidekick", "Fire", 1);
		CardData victim   = makeForward("Victim", "Water", 4, 7000);
		seatP2Backup(mw, 0, lulu, CardState.ACTIVE);
		seatP2Backup(mw, 1, sidekick, CardState.ACTIVE);
		placeP1Forward(mw, victim);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(lulu, false);
		resolveStack(mw);

		assertTrue(mw.p1ForwardCards.isEmpty(), "7000 damage on a 7000-power Forward breaks it");
		assertNull(mw.p2BackupCards[1], "the Backup was the price");
		assertSame(lulu, mw.p2BackupCards[0], "and Lulu is excluded from paying it");
	}

	@Test
	void luluDoesNothingWhenSheIsTheOnlyBackupSheCouldPayWith() {
		MainWindow mw = new MainWindow();
		CardData lulu   = makePricedAutoBackup("Lulu", "Fire", 2, LULU_7_020C_TEXT);
		CardData victim = makeForward("Victim", "Water", 4, 7000);
		seatP2Backup(mw, 0, lulu, CardState.ACTIVE);
		placeP1Forward(mw, victim);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(lulu, false);

		assertEquals(List.of(victim), mw.p1ForwardCards, "\"other than Lulu\" leaves nothing to pay");
		assertSame(lulu, mw.p2BackupCards[0]);
	}

	@Test
	void kainsPlayCostReductionIsReadAsACostRatherThanDroppedOrAsAnAbility() {
		CardData kain = makePricedAutoForward("Kain", "Lightning", 8, 9000, KAIN_9_084H_TEXT);
		CardData.AltPutToBzReduction cost = kain.altPutToBzReduction();
		assertNotNull(cost, "the cost sentence used to be dropped entirely");
		assertEquals(1, cost.count());
		assertTrue(cost.activeOnly(), "a dull Lightning Backup cannot pay this");
		assertEquals("Lightning", cost.element());
		assertEquals("Backup", cost.type());
		assertEquals(List.of("Lightning", "", ""), kain.altCpElements(),
				"cost 8 reduced by 5, and 1 CP of his Element is all the cost asks for");
		assertNull(kain.altPutToBzCost(),
				"this reduces the cost; Kefka's put-to-BZ cost buys the play outright");
		assertEquals(1, kain.autoAbilities().size(),
				"only the enters-the-field sentence is an ability");
	}

	@Test
	void kainsReductionOffersOnlyActiveLightningBackups() {
		MainWindow mw = new MainWindow();
		CardData kain = makePricedAutoForward("Kain", "Lightning", 8, 9000, KAIN_9_084H_TEXT);

		mw.p1BackupCards[0]  = makePlainBackup("Active Bolt", "Lightning", 2);
		mw.p1BackupStates[0] = CardState.ACTIVE;
		mw.p1BackupCards[1]  = makePlainBackup("Dull Bolt", "Lightning", 2);
		mw.p1BackupStates[1] = CardState.DULL;
		mw.p1BackupCards[2]  = makePlainBackup("Active Flame", "Fire", 2);
		mw.p1BackupStates[2] = CardState.ACTIVE;

		assertEquals(
				List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP)),
				mw.altPutToBzReductionCandidates(kain.altPutToBzReduction(), true),
				"the state and element qualifiers are both part of the price");
	}

	@Test
	void theRevealDialogTellsThePlayerWhatItsOwnButtonDoes() {
		// Snow 18-109C rides the play-onto-field reveal dialog with a different destination. The
		// buttons already said Remove while the instruction line above them still said Field.
		assertEquals("\u2192 Remove", RevealTake.RFG_CASTABLE.buttonLabel());
		assertEquals("remove from the game", RevealTake.RFG_CASTABLE.takeVerb());
		assertEquals("\u2192 Field", RevealTake.FIELD.buttonLabel());
		assertEquals("play", RevealTake.FIELD.takeVerb());
	}

	@Test
	void theRevealDialogNamesNoCountWhereTheCardPrintsNone() {
		// 23-070H Hythlodaeus: "Play any number of Characters among them onto the field".
		String hythlodaeus = RevealTake.takes(Integer.MAX_VALUE, false, "Character");
		assertEquals("Reveal \u2014 Play any number of Characters onto Field, Rest to Break Zone",
				RevealTake.FIELD.title(hythlodaeus, RevealRest.BREAK_ZONE));
		assertEquals("Click '\u2192 Field' on any number of Characters to play. The rest go to your Break Zone.",
				RevealTake.FIELD.instruction(hythlodaeus, -1, RevealRest.BREAK_ZONE));
		// 10-065L Warrior of Light: "as many Job Standard Unit Forwards as you want with a total cost of 5 or less".
		String warrior = RevealTake.takes(Integer.MAX_VALUE, false, "Job Standard Unit Forward");
		assertEquals("Reveal \u2014 Play any number of Job Standard Unit Forwards onto Field, Rest to Bottom",
				RevealTake.FIELD.title(warrior, RevealRest.BOTTOM));
		assertTrue(RevealTake.FIELD.instruction(warrior, 5, RevealRest.BOTTOM)
				.startsWith("Click '\u2192 Field' on any number of Job Standard Unit Forwards totalling cost 5 or less to play."));
	}

	@Test
	void theRevealDialogNamesTheCountTheCardPrints() {
		// 16-070L Kirin's "Play 1 Forward of cost 4" is owed; 26-053L Bartz's "Play up to 1" is an offer.
		assertEquals("1 Forward of cost 4", RevealTake.takes(1, true, "Forward of cost 4"));
		assertEquals("up to 1 Character of cost 3 or less", RevealTake.takes(1, false, "Character of cost 3 or less"));
		// 21-121L Warrior of Light: the plural goes on the noun, not on the end of the cost.
		assertEquals("up to 2 Characters of cost 3", RevealTake.takes(2, false, "Character of cost 3"));
		// 18-109C Snow, whose removal is owed as well.
		String snow = RevealTake.takes(1, true, "Category XIII card");
		assertEquals("Reveal \u2014 Remove 1 Category XIII card from the Game, Rest to Bottom",
				RevealTake.RFG_CASTABLE.title(snow, RevealRest.BOTTOM));
		assertTrue(RevealTake.RFG_CASTABLE.instruction(snow, -1, RevealRest.BOTTOM)
				.startsWith("Click '\u2192 Remove' on 1 Category XIII card to remove from the game."));
		// 22-097L Curilla prints both: "up to 2 Job Knight with a total cost of 4 or less".
		assertTrue(RevealTake.FIELD.instruction(RevealTake.takes(2, false, "Job Knight Character"), 4, RevealRest.BOTTOM)
				.startsWith("Click '\u2192 Field' on up to 2 Job Knight Characters totalling cost 4 or less to play."));
	}

	@Test
	void theRevealDialogPutsNoTotalOnACountForEachKind() {
		// 26-115H Mid Previa, and the cost budget her phrase already ends in is not said twice.
		String previa = LookAtDeckDialogs.describeTypeQuotas(List.of("Forward", "Backup", "Monster"))
				+ " with a total cost of 8 or less";
		assertEquals("Reveal \u2014 Play up to 1 Forward, up to 1 Backup and up to 1 Monster with a total cost of 8 "
				+ "or less onto Field, Rest to Break Zone", RevealTake.FIELD.title(previa, RevealRest.BREAK_ZONE));
		assertEquals("Click '\u2192 Field' on up to 1 Forward, up to 1 Backup and up to 1 Monster with a total cost of 8 "
				+ "or less to play. The rest go to your Break Zone.",
				RevealTake.FIELD.instruction(previa, -1, RevealRest.BREAK_ZONE));
		assertEquals("up to 2 Forwards and up to 1 Backup",
				LookAtDeckDialogs.describeTypeQuotas(List.of("Forward", "Forward", "Backup")));
		assertEquals("up to 1 Forward", LookAtDeckDialogs.describeTypeQuotas(List.of("Forward")));
	}

	// =========================================================================================
	// Golbez 17-140S: a cast-time discount whose price is a triggered ability.
	//
	// Parsing + board behaviour. His first sentence is the only printing that buys a cost
	// reduction with a drawback rather than with something handed over, and it used to read as
	// two separate wrongs at once: an unrecognized field ability, so the discount was never on
	// offer, and — because "when Golbez enters the field, put Golbez into the Break Zone" is a
	// perfectly ordinary trigger sentence sitting inside it — an unconditional enters-the-field
	// ability, so a full-price Golbez broke himself on arrival for nothing.
	// =========================================================================================

	private static final String GOLBEZ_17_140S_TEXT =
			"You may reduce the cost required to cast Golbez by 2. If you do so, when Golbez enters "
			+ "the field, put Golbez into the Break Zone.[[br]] When Golbez enters the field, select "
			+ "1 of the 2 following actions.[[br]] \"Choose 1 Forward. Break it.\"[[br]] \"Choose 1 "
			+ "Character other than Light or Dark in your Break Zone. Add it to your hand.\"";

	@Test
	void golbezsDiscountIsReadAsAnAlternateCostRatherThanAsAnUnreadFieldAbility() {
		CardData golbez = makePricedAutoForward("Golbez", "Dark", 6, 9000, GOLBEZ_17_140S_TEXT);
		CardData.AltSelfReduction discount = golbez.altSelfReduction();
		assertNotNull(discount, "the discount sentence used to be an unrecognized field ability");
		assertEquals(2, discount.reduction());
		assertEquals("when Golbez enters the field, put Golbez into the Break Zone.",
				discount.followupText(), "the drawback is carried whole, trigger clause included");
		// Generic, not Dark. This assertion read "Dark" x4 until playtesting found the discounted
		// cast could never be selected: there is no way to produce Dark CP, so four Dark CP is a
		// cost no board meets. See "a discounted cast of a Dark card" near the end of this file.
		assertEquals(List.of("", "", "", ""), golbez.altCpElements(),
				"cost 6 reduced by 2, owed as generic because any Element pays for a Dark card");
		assertTrue(CardData.parseFieldAbilities(GOLBEZ_17_140S_TEXT, "Forward").isEmpty(),
				"an alternate-cost declaration is not a continuous ability");
	}

	@Test
	void golbezsSelfBreakIsMarkedAsTheDiscountsPriceRatherThanAnOrdinaryArrival() {
		CardData golbez = makePricedAutoForward("Golbez", "Dark", 6, 9000, GOLBEZ_17_140S_TEXT);
		List<AutoAbility> autos = golbez.autoAbilities();
		assertEquals(2, autos.size(), "the discount sentence yields exactly one ability");
		assertTrue(autos.get(0).altCostOnly(), "the self-break is what the discount buys");
		assertEquals("put Golbez into the Break Zone.", autos.get(0).effectText());
		assertFalse(autos.get(1).altCostOnly(),
				"his printed second ability fires on every arrival");
	}

	@Test
	void golbezBreaksHimselfOnArrivalWhenTheDiscountWasTaken() {
		MainWindow mw = new MainWindow();
		CardData golbez = makePricedAutoForward("Golbez", "Dark", 6, 9000, GOLBEZ_DISCOUNT_ONLY);

		mw.lastCardCastViaAltCost = true;
		placeP1Forward(mw, golbez);

		assertTrue(mw.p1ForwardCards.isEmpty(), "the discount is paid for on arrival");
		assertEquals(List.of(golbez), mw.gameState.getP1BreakZone());
	}

	@Test
	void golbezStaysOnTheFieldWhenHeWasCastAtFullPrice() {
		MainWindow mw = new MainWindow();
		CardData golbez = makePricedAutoForward("Golbez", "Dark", 6, 9000, GOLBEZ_DISCOUNT_ONLY);

		placeP1Forward(mw, golbez);

		assertEquals(List.of(golbez), mw.p1ForwardCards,
				"nothing was discounted, so nothing is owed");
		assertTrue(mw.gameState.getP1BreakZone().isEmpty());
	}

	// =========================================================================================
	// Cecil 20-075L: the same shape as Golbez, stated as an instead-of-paying cost.
	//
	// "You can pay 《Earth》《Water》 (instead of paying the CP cost) to cast Cecil. If you do so,
	// when Cecil enters the field, Cecil deals you 1 point of damage." The drawback used to be
	// charged twice over on the alternate cast — once as an unconditional enters-the-field
	// ability and once more as an immediate effect run by the cast path — and once on a
	// full-price cast, which owes nothing at all.
	// =========================================================================================

	private static final String CECIL_20_075L_TEXT =
			"You can pay 《Earth》《Water》 (instead of paying the CP cost) to cast Cecil. If you do "
			+ "so, when Cecil enters the field, Cecil deals you 1 point of damage.";

	@Test
	void cecilsDrawbackIsAnAbilityOfHisRatherThanAnEffectTheCastPathAlsoRuns() {
		CardData cecil = makePricedAutoForward("Cecil", "Earth", 5, 8000, CECIL_20_075L_TEXT);

		assertEquals(1, cecil.autoAbilities().size());
		assertTrue(cecil.autoAbilities().get(0).altCostOnly(),
				"the damage is what the alternate cost buys");
		assertEquals("", cecil.altFollowupText(),
				"a trigger sentence is an ability, so the cast path must not run it as well");
	}

	@Test
	void cecilDealsHisControllerOnePointOfDamageOnAnAlternateCast() {
		MainWindow mw = boardWithP1Deck();
		CardData cecil = makePricedAutoForward("Cecil", "Earth", 5, 8000, CECIL_20_075L_TEXT);

		mw.lastCardCastViaAltCost = true;
		placeP1Forward(mw, cecil);

		assertEquals(1, mw.gameState.getP1DamageZone().size(), "one point, not two");
	}

	@Test
	void cecilDealsNoDamageWhenHeWasCastAtFullPrice() {
		MainWindow mw = boardWithP1Deck();
		CardData cecil = makePricedAutoForward("Cecil", "Earth", 5, 8000, CECIL_20_075L_TEXT);

		placeP1Forward(mw, cecil);

		assertTrue(mw.gameState.getP1DamageZone().isEmpty(),
				"the CP cost was paid, so nothing was bought with damage");
	}

	// =========================================================================================
	// An alternate cast across the wire.
	//
	// The play itself always crossed — it goes out as an ordinary PLAY_CARD. What did not was
	// everything the alternate cost handed over, which no index in that payload accounts for:
	// Crystals spent, Forwards dulled, Backups removed, cards put into the Break Zone. The
	// receiving client replayed the play alone, so the two boards disagreed from that point on
	// about what the caster still had — and about whether a drawback the cost armed had fired.
	// =========================================================================================


	@Test
	void anOrdinaryCastCarriesNoAlternateCostAtAll() {
		CardData card = makeForward("Cast Me", "Wind", 2, 5000);
		JSONObject payload = RemoteOpponent.playCardAction(card, 0, List.of(), List.of(0),
				Map.of(), List.of(), Map.of()).payload();
		assertFalse(payload.has("alt"),
				"presence is the signal, so an ordinary cast must not carry the key");
	}

	@Test
	void anAlternateCastCarriesEverythingItHandedOver() {
		CardData card = makeForward("Cast Me", "Wind", 2, 5000);
		AltPayment paid = new AltPayment(2, List.of(new ForwardTarget(true, 1, ForwardTarget.CardZone.BACKUP)),
				List.of(3), List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER)), List.of(4));

		JSONObject alt = RemoteOpponent.playCardAction(card, 0, List.of(), List.of(),
				Map.of(), List.of(), Map.of(), paid).payload().getJSONObject("alt");

		assertEquals(2, alt.getInt("crystals"));
		assertEquals(1, alt.getJSONArray("dull").getJSONObject(0).getInt("idx"));
		assertEquals("BACKUP", alt.getJSONArray("dull").getJSONObject(0).getString("zone"),
				"a dulled card names its row: 30-085R Lucielle Ovis's King may be a Backup");
		assertEquals(3, alt.getJSONArray("removeBackups").getInt(0));
		assertEquals(4, alt.getJSONArray("bzRemovals").getInt(0));
		assertEquals("MONSTER", alt.getJSONArray("putToBz").getJSONObject(0).getString("zone"));
		assertEquals(0, alt.getJSONArray("putToBz").getJSONObject(0).getInt("idx"));
	}

	@Test
	void aCostThatHandsNothingOverStillTravels() {
		// Golbez 17-140S buys his discount with a drawback rather than with anything on the board,
		// so the payment is empty — and the receiver still has to know the discount was taken.
		CardData card = makeForward("Golbez", "Dark", 6, 9000);
		JSONObject payload = RemoteOpponent.playCardAction(card, 0, List.of(), List.of(),
				Map.of(), List.of(), Map.of(), AltPayment.NOTHING_HANDED_OVER).payload();
		assertTrue(payload.has("alt"));
		assertEquals(0, payload.getJSONObject("alt").getInt("crystals"));
	}

	@Test
	void anOpponentsAlternateCostIsPaidOutOfTheirOwnBoard() {
		MainWindow mw = new MainWindow();
		CardData dulled  = makeForward("Dulled", "Fire", 2, 5000);
		CardData removed = makePlainBackup("Removed", "Fire", 2);
		placeP2Forward(mw, dulled);
		mw.p2BackupCards[1]  = removed;
		mw.p2BackupStates[1] = CardState.ACTIVE;
		CardData handedOver = placeP2Monster(mw, "Handed Over", false);
		mw.gameState.addP2Crystals(3);

		CardData cast = makeForward("Cast Me", "Dark", 2, 5000);
		mw.gameState.getIdentity().put(cast, false);
		mw.gameState.getP2Hand().add(cast);

		AltPayment paid = new AltPayment(2, List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)),
				List.of(1), List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER)), List.of());
		inboundOnly(mw).onActionReceived(RemoteOpponent.playCardAction(cast, 0, List.of(),
				List.of(), Map.of(), List.of(), Map.of(), paid));

		assertEquals(1, mw.gameState.getP2Crystals(), "3 held, 2 spent");
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "their Forward, not ours");
		assertNull(mw.p2BackupCards[1], "the Backup was removed from the game");
		assertTrue(mw.gameState.getP2BreakZone().contains(handedOver));
		assertTrue(mw.p2ForwardCards.contains(cast), "and the card they cast arrived");
		assertTrue(mw.p1ForwardCards.isEmpty(), "none of it touched this player's board");
	}

	/**
	 * An opponent's triggered ability goes on the Stack on arrival and resolves from there, the
	 * same as any other. These two assert on the push rather than on the board, because the gate
	 * being tested is read as the entry is queued — a board assertion would be measuring the
	 * Stack's resolution schedule instead of whether the drawback was armed.
	 */
	private static AutoAbility queuedAutoAbility(MainWindow mw) {
		StackEntry top = mw.gameState.peekStack();
		return top == null ? null : top.autoAbility();
	}

	@Test
	void anOpponentsDiscountedGolbezArmsHisDrawbackOnThisClientToo() {
		MainWindow mw = new MainWindow();
		CardData golbez = makePricedAutoForward("Golbez", "Dark", 6, 9000, GOLBEZ_DISCOUNT_ONLY);
		mw.gameState.getIdentity().put(golbez, false);
		mw.gameState.getP2Hand().add(golbez);

		inboundOnly(mw).onActionReceived(RemoteOpponent.playCardAction(golbez, 0, List.of(),
				List.of(), Map.of(), List.of(), Map.of(), AltPayment.NOTHING_HANDED_OVER));

		assertEquals(List.of(golbez), mw.p2ForwardCards, "their Golbez arrived on their field");
		AutoAbility queued = queuedAutoAbility(mw);
		assertNotNull(queued, "the drawback was armed here as well as on the caster's client");
		assertTrue(queued.altCostOnly());
		assertEquals("put Golbez into the Break Zone.", queued.effectText());
	}

	@Test
	void anOpponentsFullPriceGolbezArmsNothing() {
		MainWindow mw = new MainWindow();
		CardData golbez = makePricedAutoForward("Golbez", "Dark", 6, 9000, GOLBEZ_DISCOUNT_ONLY);
		mw.gameState.getIdentity().put(golbez, false);
		mw.gameState.getP2Hand().add(golbez);

		inboundOnly(mw).onActionReceived(RemoteOpponent.playCardAction(golbez, 0, List.of(),
				List.of(), Map.of(), List.of(), Map.of()));

		assertEquals(List.of(golbez), mw.p2ForwardCards);
		assertNull(queuedAutoAbility(mw), "no alternate cost crossed, so no drawback is owed");
	}

	// 20-081H Fenrir's discount is paid for by what it chooses, and an alternate payment names
	// nothing, so the targets that travel with the play are what this client checks.
	private static final String FENRIR_20_081H = "If Fenrir chooses a Forward of cost 2 or less, the cost "
			+ "required to cast Fenrir is reduced by 1.[[br]]   Choose 1 Forward. It gains \"This Forward cannot "
			+ "be chosen by your opponent's Summons.\" until the end of the turn.";

	/** Their discounted Fenrir, pointed at their own Forward in {@code slot}: 0 costs 2, 1 costs 3. */
	private static MainWindow anOpponentsDiscountedFenrirChoosing(int slot) {
		MainWindow mw = new MainWindow();
		mw.desyncReported = true;
		CardData fenrir = makeSummon("Fenrir", "Earth", 1, FENRIR_20_081H);
		mw.gameState.getIdentity().put(fenrir, false);
		mw.gameState.getP2Hand().add(fenrir);
		placeP2Forward(mw, makeForward("Two", "Earth", 2, 5000));
		placeP2Forward(mw, makeForward("Three", "Earth", 3, 7000));
		// Packed from their seat, where their own Forwards are P1's.
		inboundOnly(mw).onActionReceived(RemoteOpponent.playCardAction(fenrir, 0, List.of(), List.of(),
				Map.of(), List.of(new ForwardTarget(true, slot, ForwardTarget.CardZone.FORWARD)), Map.of(),
				AltPayment.NOTHING_HANDED_OVER));
		return mw;
	}

	@Test
	void anOpponentsDiscountedFenrirOnACostTwoForwardIsCast() {
		MainWindow mw = anOpponentsDiscountedFenrirChoosing(0);
		assertTrue(mw.gameState.getP2Hand().isEmpty(), "the cast went ahead");
	}

	@Test
	void anOpponentsDiscountedFenrirOnACostThreeForwardIsRefused() {
		MainWindow mw = anOpponentsDiscountedFenrirChoosing(1);
		assertEquals(1, mw.gameState.getP2Hand().size(), "a discount its choice did not earn");
		assertEquals(0, mw.gameState.stackSize());
	}

	// =========================================================================================
	// An extra cost across the wire.
	//
	// The same hole as the alternate costs next door, in the other optional-cost family. A
	// surcharge is paid out of the caster's Break Zone, hand or Crystals, and none of that is
	// accounted for by the indices an ordinary PLAY_CARD carries — so the receiving client left
	// those cards where they were. It also never learned that the surcharge had been paid at all,
	// which is the question every "If you paid the extra cost, …" clause on the arriving card
	// asks, so the opponent's Samurai resolved as though it had been cast for its printed cost.
	// =========================================================================================

	private static final String TITAN_18_136S_TEXT =
			"If you cast Titan, you may remove 1 Forward in your Break Zone from the game as an "
			+ "extra cost.[[br]] Choose 1 Forward. Deal it damage equal to the power of the Forward "
			+ "removed by the extra cost.";

	private static final String FENRIR_24_065H_TEXT =
			"If you cast Fenrir, you may discard 1 card as an extra cost.[[br]]Choose 1 Forward "
			+ "opponent controls. If its cost is equal to the cost of the card discarded by the "
			+ "extra cost, break it and draw 1 card.";

	private static final String SAMURAI_27_009C_TEXT =
			"If you cast Samurai, you may pay 《Wind》《2》 as an extra cost.[[br]]When Samurai "
			+ "enters the field, choose 1 Forward of cost 6 or more. If you paid the extra cost, "
			+ "break it.";

	/**
	 * Bahamut SIN 28-087H's shape, which is the only way a Crystal surcharge is printed: the cost
	 * rides on the modal choice rather than on an "as an extra cost" sentence.
	 */
	private static final String CRYSTAL_SURCHARGE_TEXT =
			"Select up to 2 of the 2 following actions. If you selected 2 actions, the cost required "
			+ "to cast Bahamut SIN is increased by 《C》《C》."
			+ "[[br]]\"Choose 1 active Forward. Break it.\""
			+ "[[br]]\"Choose 1 Forward of cost 3 or less. Break it.\"";

	/** The paid-extra-cost flag the arrival queued, or null when nothing was queued. */
	private static Boolean queuedPaidExtraCost(MainWindow mw) {
		StackEntry top = mw.gameState.peekStack();
		return top == null ? null : top.paidExtraCost();
	}

	@Test
	void anOrdinaryCastCarriesNoExtraCostAtAll() {
		CardData card = makeForward("Cast Me", "Wind", 2, 5000);
		JSONObject payload = RemoteOpponent.playCardAction(card, 0, List.of(), List.of(0),
				Map.of(), List.of(), Map.of()).payload();
		assertFalse(payload.has("extra"), "nothing was surcharged, so nothing is claimed");
	}

	@Test
	void anExtraCostCarriesWhatItTook() {
		CardData card = makeForward("Cast Me", "Wind", 2, 5000);
		JSONObject extra = RemoteOpponent.playCardAction(card, 0, List.of(), List.of(),
				Map.of(), List.of(), Map.of(), null,
				new ExtraPayment(ExtraCost.Type.BZ_REMOVE, 0, 0, List.of(2, 5), List.of()))
				.payload().getJSONObject("extra");

		assertEquals("BZ_REMOVE", extra.getString("type"));
		assertEquals(2, extra.getJSONArray("bzRemovals").getInt(0));
		assertEquals(5, extra.getJSONArray("bzRemovals").getInt(1));
	}

	@Test
	void payingNothingForAnXSurchargeIsDecliningIt() {
		// Valefor 24-038H. The spinner allows 0, and a cast for 0 extra CP has paid no extra cost —
		// so the clauses that read the flag must not fire.
		assertFalse(ExtraPayment.cpX(0).counts(), "X of nothing is not a payment");
		assertTrue(ExtraPayment.cpX(3).counts());
		assertTrue(ExtraPayment.bzRemovals(List.of()).counts(),
				"a selection was made, even if the printing asked for none");
	}

	@Test
	void anOpponentsBreakZoneSurchargeIsTakenFromTheirBreakZone() {
		MainWindow mw = new MainWindow();
		CardData keep      = makeForward("Keep", "Fire", 2, 5000);
		CardData surcharge = makeForward("Surcharge", "Fire", 3, 7000);
		mw.gameState.getP2BreakZone().add(keep);
		mw.gameState.getP2BreakZone().add(surcharge);

		CardData titan = makeSummon("Titan", "Earth", 3, TITAN_18_136S_TEXT);
		mw.gameState.getIdentity().put(titan, false);
		mw.gameState.getP2Hand().add(titan);

		inboundOnly(mw).onActionReceived(RemoteOpponent.playCardAction(titan, 0, List.of(),
				List.of(), Map.of(), List.of(), Map.of(), null,
				ExtraPayment.bzRemovals(List.of(1))));

		assertEquals(List.of(keep), mw.gameState.getP2BreakZone(),
				"the card they paid with left their Break Zone");
		assertTrue(mw.gameState.getP2PermanentRfp().contains(surcharge),
				"and went out of the game, on their side of it");
		assertTrue(mw.gameState.getP1BreakZone().isEmpty(), "none of it touched this player");
	}

	@Test
	void anOpponentsBreakZoneSurchargeCarriesThePowerItsSummonReadsBack() {
		// Titan 18-136S deals damage equal to the power of the Forward its extra cost removed,
		// so that power has to be worked out from the card they actually paid with.
		MainWindow mw = new MainWindow();
		mw.gameState.getP2BreakZone().add(makeForward("Surcharge", "Earth", 3, 7000));
		CardData titan = makeSummon("Titan", "Earth", 3, TITAN_18_136S_TEXT);
		mw.gameState.getIdentity().put(titan, false);
		mw.gameState.getP2Hand().add(titan);

		inboundOnly(mw).onActionReceived(RemoteOpponent.playCardAction(titan, 0, List.of(),
				List.of(), Map.of(), List.of(), Map.of(), null,
				ExtraPayment.bzRemovals(List.of(0))));

		StackEntry queued = mw.gameState.peekStack();
		assertNotNull(queued, "their Summon is on the Stack here too");
		assertEquals(7000, queued.extraCostRemovedCardPower());
		assertTrue(queued.paidExtraCost());
	}

	@Test
	void anOpponentsHandSurchargeSurvivesTheHandShiftingUnderIt() {
		// The surcharge indexes the hand as it stood when it was chosen. By the time it is charged
		// the hand has lost the card paid for CP and the card being cast, so a slot number read at
		// that point would name the wrong card — or none at all.
		MainWindow mw = new MainWindow();
		CardData paidForCp = makeForward("Paid For CP", "Ice", 1, 5000);
		CardData surcharge = makeForward("Surcharge",   "Ice", 2, 5000);
		CardData fenrir    = makeSummon("Fenrir", "Ice", 2, FENRIR_24_065H_TEXT);
		for (CardData c : List.of(paidForCp, surcharge, fenrir)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}

		inboundOnly(mw).onActionReceived(RemoteOpponent.playCardAction(fenrir, 2, List.of(0),
				List.of(), Map.of(), List.of(), Map.of(), null,
				ExtraPayment.handDiscards(List.of(1))));

		assertTrue(mw.gameState.getP2Hand().isEmpty(), "one cast, one spent, one surcharged");
		assertTrue(mw.gameState.getP2BreakZone().contains(surcharge),
				"the surcharge took the card slot 1 held before the play started");
	}

	@Test
	void anOpponentsCrystalSurchargeSpendsTheirCrystals() {
		MainWindow mw = new MainWindow();
		mw.gameState.addP2Crystals(3);
		CardData bahamut = makeSummon("Bahamut SIN", "Lightning", 4, CRYSTAL_SURCHARGE_TEXT);
		mw.gameState.getIdentity().put(bahamut, false);
		mw.gameState.getP2Hand().add(bahamut);

		inboundOnly(mw).onActionReceived(RemoteOpponent.playCardAction(bahamut, 0, List.of(),
				List.of(), Map.of(), List.of(), Map.of(), null, ExtraPayment.crystals(2)));

		assertEquals(1, mw.gameState.getP2Crystals(), "3 held, 2 surcharged");
		assertEquals(0, mw.gameState.getP1Crystals(), "theirs, not ours");
	}

	@Test
	void anOpponentsPaidSurchargeReachesTheArrivalThatAsksAboutIt() {
		MainWindow mw = new MainWindow();
		CardData samurai = makePricedAutoBackup("Samurai", "Wind", 3, SAMURAI_27_009C_TEXT);
		mw.gameState.getIdentity().put(samurai, false);
		mw.gameState.getP2Hand().add(samurai);

		inboundOnly(mw).onActionReceived(RemoteOpponent.playCardAction(samurai, 0, List.of(),
				List.of(), Map.of(), List.of(), Map.of(), null, ExtraPayment.cpFixed()));

		assertEquals(Boolean.TRUE, queuedPaidExtraCost(mw),
				"their Samurai breaks what it chooses, here as well as on their client");
	}

	@Test
	void anOpponentsUnpaidSurchargeLeavesTheArrivalOnItsBaseEffect() {
		MainWindow mw = new MainWindow();
		CardData samurai = makePricedAutoBackup("Samurai", "Wind", 3, SAMURAI_27_009C_TEXT);
		mw.gameState.getIdentity().put(samurai, false);
		mw.gameState.getP2Hand().add(samurai);

		inboundOnly(mw).onActionReceived(RemoteOpponent.playCardAction(samurai, 0, List.of(),
				List.of(), Map.of(), List.of(), Map.of()));

		// Strip the clause and what is left is "choose 1 Forward of cost 6 or more" — a choice with
		// nothing to do to what it chooses. So an unpaid Samurai queues nothing, which is the
		// strongest form of "the break clause does not apply".
		assertNull(queuedPaidExtraCost(mw), "no surcharge crossed, so the break was never armed");
	}

	// =========================================================================================
	// An opponent's target choice across the wire.
	//
	// "Choose 1 Forward. Break it." was answered on the receiving client by the AI heuristic,
	// because the branch picking the answerer asked only whether the effect's controller was P1 —
	// which is false both for the built-in opponent and for a remote human. The heuristic shuffles
	// among equally good targets, so an opponent's break took one Forward on their screen and,
	// half the time, a different one on yours. The boards then drifted with nothing to show for it
	// until a checksum failed several turns later.
	//
	// The choice crosses at push time, not at resolution, because that is when the rules fix a
	// target: the opponent responds to an ability knowing what it is pointed at.
	// =========================================================================================

	private static final String SEPHIROTH_20_097C_CHOICE =
			"Choose 1 Forward other than Sephiroth. Break it.";

	/** Delivers {@code targets} as the answer the remote player sent, packed from their seat. */
	private static void remoteChose(RemoteOpponent remote, ForwardTarget... targets) {
		List<Integer> codes = new ArrayList<>();
		for (ForwardTarget t : targets) codes.add(t.choiceCode());
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.CHOSEN_TARGETS, codes));
	}

	/**
	 * A board where the opponent's Sephiroth is about to choose, with a Forward on each side to
	 * choose between. The AI would take the one on this player's side — a break aims at the
	 * opponent — so an answer naming the other proves the wire was read rather than the heuristic.
	 */
	private static MainWindow boardForOpponentsChoice() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Cloud", "Wind", 5, 9000));
		placeP2Forward(mw, makeForward("Sephiroth", "Dark", 5, 9000));
		placeP2Forward(mw, makeForward("Sacrifice", "Dark", 2, 5000));
		return mw;
	}

	@Test
	void anOpponentsTargetChoiceIsReadFromTheWireRatherThanGuessed() {
		MainWindow mw = boardForOpponentsChoice();
		RemoteOpponent remote = seatAgainstRemote(mw);
		// From their seat, their own Sacrifice is P1's. The AI on this client would never pick it:
		// it narrows a break to the opponent's side, and this player's Cloud is eligible.
		remoteChose(remote, new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD));

		resolveAsP2(mw, SEPHIROTH_20_097C_CHOICE, makeForward("Sephiroth", "Dark", 5, 9000));

		assertEquals(List.of("Sephiroth"), forwardNames(mw.p2ForwardCards),
				"they broke their own Forward, because that is what they chose");
		assertEquals(List.of("Cloud"), forwardNames(mw.p1ForwardCards),
				"and the Forward the heuristic would have taken survives");
	}

	@Test
	void anOpponentsTargetChoiceIsFlippedIntoThisClientsFrame() {
		MainWindow mw = boardForOpponentsChoice();
		RemoteOpponent remote = seatAgainstRemote(mw);
		// From their seat, this player's Cloud is their opponent's — so they pack it as not-P1.
		remoteChose(remote, new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD));

		resolveAsP2(mw, SEPHIROTH_20_097C_CHOICE, makeForward("Sephiroth", "Dark", 5, 9000));

		assertTrue(mw.p1ForwardCards.isEmpty(), "their \"opponent's slot 0\" is this client's own");
		assertEquals(List.of("Sephiroth", "Sacrifice"), forwardNames(mw.p2ForwardCards));
	}

	@Test
	void aTargetChoiceNamingSomethingIneligibleIsRefusedRatherThanApproximated() {
		MainWindow mw = boardForOpponentsChoice();
		// The refusal reports a desync, whose dialog would hold a headless run open; the report is
		// pre-marked so what is under test here is the refusal itself.
		mw.desyncReported = true;
		RemoteOpponent remote = seatAgainstRemote(mw);
		// Sephiroth himself, whom "other than Sephiroth" rules out. Acting on the nearest plausible
		// card instead would put the two boards further apart than doing nothing.
		remoteChose(remote, new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));

		resolveAsP2(mw, SEPHIROTH_20_097C_CHOICE, makeForward("Sephiroth", "Dark", 5, 9000));

		assertEquals(List.of("Sephiroth", "Sacrifice"), forwardNames(mw.p2ForwardCards),
				"nothing broke — an answer this client cannot make sense of is a desync, not a move");
		assertEquals(List.of("Cloud"), forwardNames(mw.p1ForwardCards));
	}

	@Test
	void aSoloGameStillLetsTheAiChoose() {
		// The routing added a seat, it did not remove one: against the built-in opponent the
		// heuristic still answers, and it still aims a break at this player's side.
		MainWindow mw = boardForOpponentsChoice();

		resolveAsP2(mw, SEPHIROTH_20_097C_CHOICE, makeForward("Sephiroth", "Dark", 5, 9000));

		assertTrue(mw.p1ForwardCards.isEmpty(), "the AI takes the opponent's Forward");
		assertEquals(List.of("Sephiroth", "Sacrifice"), forwardNames(mw.p2ForwardCards));
	}

	// =========================================================================================
	// Ramza 10-138S, Ardyn 20-001R and Laguna 1-059R: three enters-the-field abilities that were
	// losing everything after their first clause.
	//
	// Parsing + board behaviour. Ramza's per-type reveal quota had no parser at all. Ardyn's dig
	// was the unread tail of an optional Break Zone price, so the price was never offered. And
	// Laguna's conditional Freeze was dropped by the Choose chain, which reads the primary
	// sentence and stops — the same drop that hid 1-043H Snow's and 5-029L Orphan's.
	//
	// The dig also fixes 7-106L Agrias, which shares Ardyn's sentence: it had been claimed by
	// PlaySourceOntoField, whose find() took "Play it onto the field" out of the middle and
	// resolved the "it" to Agrias herself.
	// =========================================================================================

	private static final String RAMZA_10_138S_TEXT =
			"When Ramza enters the field, reveal the top 3 cards of your deck. Add 1 Forward, "
			+ "1 Backup, and 1 Summon among them to your hand, and put the rest of the cards into "
			+ "the Break Zone.";

	private static final String ARDYN_20_001R_TEXT =
			"When Ardyn enters the field, you may put 2 Backups you control into the Break Zone. "
			+ "If you do so, turn over one card at a time from the top of your deck until 2 "
			+ "Characters other than Card Name Ardyn are revealed. Play them onto the field. Then, "
			+ "shuffle the other cards revealed and return them to the bottom of your deck.";

	private static final String AGRIAS_7_106L_TEXT =
			"When Agrias enters the field, turn over one card at a time from the top of your deck "
			+ "until a Character of cost 3 or less is revealed. Play it onto the field. Then, "
			+ "shuffle the other cards revealed and return them to the bottom of your deck.";

	private static final String LAGUNA_1_059R_TEXT =
			"When Laguna enters the field, choose 1 Forward opponent controls. Dull it. "
			+ "If you control Card Name Squall, Freeze this forward also.";

	private static final String SNOW_1_043H_TEXT =
			"When Snow attacks, choose 1 Forward opponent controls. Dull it. "
			+ "If you have cast Card Name Shiva this turn, Freeze it also.";

	private static final String ORPHAN_5_029L_TEXT =
			"When Orphan enters the field, choose up to 2 Forwards opponent controls. Dull them. "
			+ "If you control 5 or more Ice Characters, Freeze them also.";

	/** A Backup of a given name/element/cost whose auto abilities are parsed from {@code text}. */
	private static CardData makeAutoAbilityBackupNamed(String name, String element, int cost,
			String text) {
		return new CardData(null, name, element, cost, 0, "Backup", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	/** A Summon whose text is irrelevant — these tests only ever ask what type it is. */
	private static CardData makePlainSummon(String name, String element, int cost) {
		return new CardData(null, name, element, cost, 0, "Summon", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, "");
	}

	/** The single auto ability of a card built from {@code text}, resolved against {@code ctx}. */
	private static Consumer<GameContext> soleAutoEffect(CardData card) {
		assertEquals(1, card.autoAbilities().size(), "one trigger on " + card.name());
		Consumer<GameContext> effect =
				ActionResolver.parse(card.autoAbilities().get(0).effectText(), card);
		assertNotNull(effect, "the ability text parses");
		return effect;
	}

	// ---- Ramza: one card of each printed type ------------------------------------------------

	@Test
	void ramzasPerTypeQuotaParsesAsItsOwnRevealRatherThanNotAtAll() {
		CardData ramza = makeAutoAbilityBackupNamed("Ramza", "Lightning", 5, RAMZA_10_138S_TEXT);
		String text = ramza.autoAbilities().get(0).effectText();
		assertEquals("RevealTopNAddOnePerTypeRestBz", ActionResolver.matchedPatternName(text, ramza));
		assertEquals("RevealTopNAddOnePerTypeRestBz", ActionResolver.fullDescription(text, ramza));
	}

	@Test
	void ramzaTakesOneOfEachTypeAndBreaksWhatIsLeft() {
		List<CardData> revealed = List.of(
				makeForward("A Forward", "Fire", 4, 7000),
				makePlainBackup("A Backup", "Fire", 2),
				makePlainSummon("A Summon", "Fire", 3));

		DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddOnePerTypeToHandRestBz(
				revealed, List.of("Forward", "Backup", "Summon"));

		assertEquals(List.of(0, 1, 2), d.toHand().stream().sorted().toList(),
				"one of each type is one of every card here");
		assertTrue(d.toBreak().isEmpty());
	}

	@Test
	void ramzasForwardQuotaIsOneEvenWhenTwoForwardsAreRevealed() {
		// The quota is per type, so the second Forward is broken rather than filling the Backup
		// or Summon slot. A single running total would have taken both.
		CardData dear  = makeForward("Dear Forward", "Fire", 5, 9000);
		CardData cheap = makeForward("Cheap Forward", "Fire", 1, 3000);
		CardData backup = makePlainBackup("A Backup", "Fire", 2);
		List<CardData> revealed = List.of(cheap, dear, backup);

		DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddOnePerTypeToHandRestBz(
				revealed, List.of("Forward", "Backup", "Summon"));

		assertEquals(List.of(1, 2), d.toHand().stream().sorted().toList(),
				"the dearer Forward and the Backup; no Summon was revealed");
		assertEquals(List.of(0), d.toBreak(), "the spare Forward is broken");
	}

	@Test
	void ramzaFillsHandAndBreakZoneFromTheRealDeck() {
		MainWindow mw = new MainWindow();
		CardData fwd  = makeForward("A Forward", "Fire", 4, 7000);
		CardData bkp  = makePlainBackup("A Backup", "Fire", 2);
		CardData spare = makeForward("Spare Forward", "Fire", 1, 3000);
		CardData buried = makeForward("Buried", "Fire", 2, 5000);
		stackP2Deck(mw, fwd, bkp, spare, buried);
		mw.gameState.getP2Hand().clear();

		CardData ramza = makeAutoAbilityBackupNamed("Ramza", "Lightning", 5, RAMZA_10_138S_TEXT);
		soleAutoEffect(ramza).accept(mw.buildGameContext(false));

		assertEquals(List.of(fwd, bkp), mw.gameState.getP2Hand(),
				"one Forward and one Backup; no Summon was among the three");
		assertEquals(List.of(spare), mw.gameState.getP2BreakZone(), "the third revealed card");
		assertEquals(List.of(buried), List.copyOf(mw.gameState.getP2MainDeck()),
				"only the top 3 were revealed");
	}

	// ---- Ardyn and Agrias: turning cards over until enough Characters show up -----------------

	@Test
	void agriasDigsForACharacterInsteadOfReplayingHerself() {
		// PlaySourceOntoField used to claim this text, resolve "it" to Agrias and try to return
		// her from the Break Zone. The dig never happened.
		MainWindow mw = new MainWindow();
		CardData dear  = makeForward("Too Dear", "Water", 5, 9000);
		CardData cheap = makeForward("Cheap Enough", "Water", 3, 5000);
		CardData buried = makeForward("Buried", "Water", 2, 5000);
		stackP2Deck(mw, dear, cheap, buried);

		CardData agrias = makeAutoAbilityForward("Agrias", "Water", 7000, AGRIAS_7_106L_TEXT);
		soleAutoEffect(agrias).accept(mw.buildGameContext(false));

		assertEquals(List.of(cheap), mw.p2ForwardCards, "the first Character at or under cost 3");
		assertTrue(mw.gameState.getP2MainDeck().contains(dear),
				"the card passed over is shuffled to the bottom, not lost");
		assertTrue(mw.gameState.getP2MainDeck().contains(buried), "and the rest of the deck is intact");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty(), "nothing is broken by a dig");
	}

	@Test
	void ardynDigsUntilTwoCharactersThatAreNotAnotherArdynAreFound() {
		MainWindow mw = new MainWindow();
		CardData otherArdyn = makeForward("Ardyn", "Fire", 5, 7000);
		CardData summon     = makePlainSummon("A Summon", "Fire", 2);
		CardData first      = makeForward("First Hit", "Fire", 3, 5000);
		CardData second     = makePlainBackup("Second Hit", "Fire", 2);
		CardData buried     = makeForward("Buried", "Fire", 2, 5000);
		stackP2Deck(mw, otherArdyn, summon, first, second, buried);

		CardData ardyn = makeAutoAbilityForward("Ardyn", "Fire", 7000, ARDYN_20_001R_TEXT);
		String tail = "turn over one card at a time from the top of your deck until 2 Characters "
				+ "other than Card Name Ardyn are revealed. Play them onto the field. Then, shuffle "
				+ "the other cards revealed and return them to the bottom of your deck.";
		Consumer<GameContext> dig = ActionResolver.parse(tail, ardyn);
		assertNotNull(dig, "the dig is the tail of Ardyn's optional price");
		dig.accept(mw.buildGameContext(false));

		assertEquals(List.of(first), mw.p2ForwardCards, "the Forward it found");
		assertSame(second, mw.p2BackupCards[0], "and the Backup, which is also a Character");
		assertTrue(mw.gameState.getP2MainDeck().contains(otherArdyn),
				"another Ardyn is passed over, not played");
		assertTrue(mw.gameState.getP2MainDeck().contains(summon), "and a Summon is not a Character");
		assertTrue(mw.gameState.getP2MainDeck().contains(buried), "the untouched rest of the deck");
	}

	@Test
	void theDigStopsCleanlyOnAnEmptyDeck() {
		// Turning cards over is not drawing, so running out costs nothing.
		MainWindow mw = new MainWindow();
		mw.gameState.getP2MainDeck().clear();

		CardData agrias = makeAutoAbilityForward("Agrias", "Water", 7000, AGRIAS_7_106L_TEXT);
		soleAutoEffect(agrias).accept(mw.buildGameContext(false));

		assertTrue(mw.p2ForwardCards.isEmpty());
		assertTrue(mw.gameState.getP2MainDeck().isEmpty(), "an exhausted dig is not a deck-out");
	}

	@Test
	void ardynsWholeAbilityIsRecognisedNowThatItsTailResolves() {
		// The outer half — "you may put 2 Backups you control into the Break Zone. If you do so,
		// …" — has always been dispatched by AutoAbilityTriggers. It refused to fire because the
		// tail did not parse, which is what made the price pointless to offer.
		CardData ardyn = makeAutoAbilityForward("Ardyn", "Fire", 7000, ARDYN_20_001R_TEXT);
		AutoAbility fa = ardyn.autoAbilities().get(0);
		assertTrue(fa.youMay(), "the price is optional");
		assertTrue(AutoAbilityTriggers.dispatchedByTriggers(fa, ardyn),
				"the put-into-Break-Zone dispatcher only claims it once the tail resolves");
	}

	@Test
	void ardynPaysTwoBackupsAndThenDigs() {
		MainWindow mw = new MainWindow();
		CardData ardyn = makeAutoAbilityForward("Ardyn", "Fire", 7000, ARDYN_20_001R_TEXT);
		placeP2Forward(mw, ardyn);
		CardData price1 = makePlainBackup("Price One", "Fire", 1);
		CardData price2 = makePlainBackup("Price Two", "Fire", 1);
		seatP2Backup(mw, 0, price1, CardState.ACTIVE);
		seatP2Backup(mw, 1, price2, CardState.ACTIVE);

		CardData first  = makeForward("First Hit", "Fire", 3, 5000);
		CardData second = makeForward("Second Hit", "Fire", 2, 5000);
		stackP2Deck(mw, first, second);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(ardyn, false);
		resolveStack(mw);

		assertTrue(mw.gameState.getP2BreakZone().contains(price1), "both Backups paid");
		assertTrue(mw.gameState.getP2BreakZone().contains(price2));
		assertTrue(mw.p2ForwardCards.contains(first), "and the dig put both Characters out");
		assertTrue(mw.p2ForwardCards.contains(second));
	}

	// ---- Laguna, Snow and Orphan: a second action gated on a condition ------------------------

	@Test
	void theGatedAlsoClauseIsDescribedRatherThanDropped() {
		// All three used to lose this sentence. The description is what says which gate was read:
		// Laguna's and Orphan's ask about the field, Snow's about what was cast.
		CardData laguna = makeAutoAbilityForward("Laguna", "Ice", 7000, LAGUNA_1_059R_TEXT);
		assertEquals("ChooseCharacter / Dull + IfControl(Squall)[Freeze]",
				ActionResolver.fullDescription(laguna.autoAbilities().get(0).effectText(), laguna));

		CardData snow = makeAutoAbilityForward("Snow", "Ice", 7000, SNOW_1_043H_TEXT);
		assertEquals("ChooseCharacter / Dull + IfCast(Shiva)[Freeze]",
				ActionResolver.fullDescription(snow.autoAbilities().get(0).effectText(), snow));

		CardData orphan = makeAutoAbilityForward("Orphan", "Ice", 9000, ORPHAN_5_029L_TEXT);
		assertEquals("ChooseCharacter / Dull + IfControl(5+ Ice Character)[Freeze]",
				ActionResolver.fullDescription(orphan.autoAbilities().get(0).effectText(), orphan));
	}

	/** Laguna on P2's field, with a lone P1 Forward for the AI to choose. */
	private static MainWindow lagunaBoard(boolean withSquall) {
		MainWindow mw = new MainWindow();
		CardData laguna = makeAutoAbilityForward("Laguna", "Ice", 7000, LAGUNA_1_059R_TEXT);
		placeP2Forward(mw, laguna);
		if (withSquall) placeP2Forward(mw, makeForward("Squall", "Ice", 3, 7000));
		placeP1Forward(mw, makeForward("Victim", "Fire", 3, 7000));
		return mw;
	}

	@Test
	void lagunaDullsWithoutSquallAndOnlyDullsWithoutHim() {
		MainWindow mw = lagunaBoard(false);
		CardData laguna = mw.p2ForwardCards.get(0);

		soleAutoEffect(laguna).accept(mw.buildGameContext(false));

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0), "the dull is unconditional");
		assertFalse(mw.p1ForwardFrozen.get(0), "the Freeze is not");
	}

	@Test
	void lagunaAlsoFreezesWhileHeControlsSquall() {
		MainWindow mw = lagunaBoard(true);
		CardData laguna = mw.p2ForwardCards.get(0);

		soleAutoEffect(laguna).accept(mw.buildGameContext(false));

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertTrue(mw.p1ForwardFrozen.get(0), "\"Freeze this forward also\" used to be dropped whole");
	}

	@Test
	void snowsGateAsksWhatWasCastRatherThanWhatIsOnTheField() {
		MainWindow mw = new MainWindow();
		CardData snow = makeAutoAbilityForward("Snow", "Ice", 7000, SNOW_1_043H_TEXT);
		placeP2Forward(mw, snow);
		placeP1Forward(mw, makeForward("Victim", "Fire", 3, 7000));
		mw.turn(false).castCountByNameThisTurn.put("shiva", 1);

		soleAutoEffect(snow).accept(mw.buildGameContext(false));

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertTrue(mw.p1ForwardFrozen.get(0), "Shiva was cast this turn");
	}

	@Test
	void snowDoesNotFreezeWhenShivaWasNotCast() {
		MainWindow mw = new MainWindow();
		CardData snow = makeAutoAbilityForward("Snow", "Ice", 7000, SNOW_1_043H_TEXT);
		placeP2Forward(mw, snow);
		placeP1Forward(mw, makeForward("Victim", "Fire", 3, 7000));

		soleAutoEffect(snow).accept(mw.buildGameContext(false));

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertFalse(mw.p1ForwardFrozen.get(0));
	}

	@Test
	void orphansGateCountsCharactersRatherThanNamingOne() {
		MainWindow mw = new MainWindow();
		CardData orphan = makeAutoAbilityForward("Orphan", "Ice", 9000, ORPHAN_5_029L_TEXT);
		placeP2Forward(mw, orphan);
		for (int i = 0; i < 4; i++)
			seatP2Backup(mw, i, makePlainBackup("Ice Ally " + i, "Ice", 1), CardState.ACTIVE);
		placeP1Forward(mw, makeForward("Victim", "Fire", 3, 7000));

		soleAutoEffect(orphan).accept(mw.buildGameContext(false));

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertTrue(mw.p1ForwardFrozen.get(0), "Orphan plus four Ice Backups is five Ice Characters");
	}

	// =========================================================================================
	// Ulmia 24-020C: the same shape as the three above, with the "also" pointing somewhere else.
	//
	// Parsing + board behaviour. Laguna, Snow and Orphan all say "<verb> it also" — a second
	// action on the card the primary sentence already chose, which is what
	// SECONDARY_CONDITION_GATED_ACTION_ALSO reads and why that parser rebuilds the clause as
	// "<verb> it" before handing it to the target-action vocabulary. Ulmia's second sentence is
	// gated the same way but its payoff is aimed at a player, not at the frozen Character, so
	// that parser declines it — correctly, and it should keep declining it.
	//
	// Nothing else was missing. The control gate and the opponent discard are both ordinary
	// parsers the chain has had all along; the sentence was unread because "also" sat between
	// them, inside OPPONENT_DISCARD's span. Ulmia is the corpus' only printing of a player-
	// directed "also", so admitting it there costs one optional group.
	// =========================================================================================

	private static final String ULMIA_24_020C_TEXT =
			"When Ulmia enters the field, choose 1 Character. Freeze it. "
			+ "If you control a Category XI Forward, your opponent also discards 1 card.";

	@Test
	void ulmiasDiscardIsReadRatherThanStoppingAtTheFreeze() {
		// "+ ?" here was the whole second sentence going unread — the freeze resolved and the
		// discard silently did not.
		CardData ulmia = makeAutoAbilityBackupNamed("Ulmia", "Ice", 3, ULMIA_24_020C_TEXT);
		assertEquals("ChooseCharacter / Freeze + IfControl(1+ XI Forward: OpponentDiscard)",
				ActionResolver.fullDescription(ulmia.autoAbilities().get(0).effectText(), ulmia));
	}

	@Test
	void theSecondaryAlsoParserStillDeclinesAPlayerDirectedAlso() {
		// The guard on the family Laguna, Snow and Orphan belong to. Its clause has to act on the
		// chosen card; Ulmia's acts on a player, and rebuilding hers as "discards 1 card it"
		// must not produce a target action. If this ever starts returning non-null, her discard
		// is being applied to the frozen Character.
		assertNull(ActionResolverChoose.secondaryConditionGatedActionAlso(
				"If you control a Category XI Forward, your opponent also discards 1 card."));
	}

	/**
	 * Ulmia on P1's Backup row with one P2 Forward to freeze and two cards in P2's hand.
	 * P1 resolves rather than P2 so the forced discard runs through the AI's own picker instead
	 * of the modal dialog the human side opens.
	 */
	private static MainWindow ulmiaBoard(boolean withCategoryXiForward) {
		MainWindow mw = new MainWindow();
		CardData ulmia = makeAutoAbilityBackupNamed("Ulmia", "Ice", 3, ULMIA_24_020C_TEXT);
		mw.gameState.getIdentity().put(ulmia, true);
		mw.p1BackupCards[0]  = ulmia;
		mw.p1BackupStates[0] = CardState.ACTIVE;
		if (withCategoryXiForward)
			placeP1Forward(mw, makeCategoryCardForward("Prishe", "XI", 7000));
		placeP2Forward(mw, makeForward("Victim", "Fire", 3, 7000));
		mw.gameState.getP2Hand().add(makeForward("Held", "Ice", 2, 5000));
		mw.gameState.getP2Hand().add(makeForward("Held 2", "Ice", 2, 5000));
		return mw;
	}

	/** Resolves Ulmia's entry trigger for P1 against P2's only Forward. */
	private static void runUlmia(MainWindow mw) {
		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		soleAutoEffect(mw.p1BackupCards[0]).accept(ctx);
	}

	@Test
	void ulmiaFreezesAndTakesACardWhileSheControlsACategoryXiForward() {
		MainWindow mw = ulmiaBoard(true);

		runUlmia(mw);

		assertTrue(mw.p2ForwardFrozen.get(0), "the Freeze is unconditional");
		assertEquals(1, mw.gameState.getP2Hand().size(),
				"\"your opponent also discards 1 card\" used to be dropped whole");
	}

	@Test
	void ulmiaStillFreezesWithoutTheCategoryButTakesNothing() {
		MainWindow mw = ulmiaBoard(false);

		runUlmia(mw);

		assertTrue(mw.p2ForwardFrozen.get(0), "the Freeze does not sit behind the gate");
		assertEquals(2, mw.gameState.getP2Hand().size(),
				"the discard does, and a Fire Forward is not a Category XI one");
	}

	// =========================================================================================
	// Parivir 5-022C and Yuna 2-138L: two board-wide effects the resolver was not reading at all.
	//
	// Parsing + board behaviour. Parivir needed nothing but a wording: 12-122L Regis and 16-127L
	// Warrior of Light print the same shield as a quoted-ability grant, and the parser behind them
	// already calls shieldAllOwnForwards(). Parivir states it flat — no quoted ability, and "this
	// turn" where the others say "until the end of the turn" — so the pattern missed it.
	//
	// Yuna needed a sweep that did not exist. The engine could silence every opposing *Forward*,
	// which is what the Forward-only sibling of her sentence does, but she names Characters: left
	// on that primitive she would leave her opponent every Backup and Monster they control. Her
	// Element exclusion had nowhere to go either.
	// =========================================================================================

	private static final String PARIVIR_5_022C_TEXT =
			"When Parivir enters the field, all the Forwards you control cannot be broken this turn.";

	private static final String YUNA_2_138L_TEXT =
			"When Yuna attacks, all Characters other than Light and Dark opponent controls lose "
			+ "all their abilities until the end of the turn.";

	@Test
	void parivirsFlatWordingReadsAsTheShieldTheQuotedOnesGrant() {
		CardData parivir = makeAutoAbilityBackupNamed("Parivir", "Fire", 3, PARIVIR_5_022C_TEXT);
		assertEquals("StandaloneShieldCannotBeBroken",
				ActionResolver.fullDescription(parivir.autoAbilities().get(0).effectText(), parivir));
	}

	@Test
	void parivirShieldsOnlyItsOwnSide() {
		MainWindow mw = new MainWindow();
		CardData parivir = makeAutoAbilityBackupNamed("Parivir", "Fire", 3, PARIVIR_5_022C_TEXT);
		mw.gameState.getIdentity().put(parivir, true);
		mw.p1BackupCards[0]  = parivir;
		mw.p1BackupStates[0] = CardState.ACTIVE;
		placeP1Forward(mw, makeForward("Ally", "Fire", 3, 7000));
		placeP1Forward(mw, makeForward("Ally 2", "Fire", 2, 5000));
		placeP2Forward(mw, makeForward("Theirs", "Ice", 3, 7000));

		soleAutoEffect(parivir).accept(mw.buildGameContext(true));

		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN));
		assertTrue(mw.effectiveP1HasTrait(1, CardData.Trait.CANNOT_BE_BROKEN),
				"\"all the Forwards you control\" is every one of them, not the first");
		assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN),
				"\"you control\" stops at the table's edge");
	}

	@Test
	void theFlatShieldWordingWillNotClaimANarrowerRestriction() {
		// The flat arm ends on sentence punctuation precisely so that this cannot match. Scanning
		// with find(), an open tail would read a qualified restriction as a blanket shield — which
		// is stronger than any card prints. No printing says this today; the guard is what keeps
		// one from being misread if it ever does.
		assertFalse(ActionResolverPatterns.STANDALONE_ALL_FORWARDS_SHIELD_CANNOT_BE_BROKEN
				.matcher("All the Forwards you control cannot be broken this turn by opposing Summons.")
				.find());
	}

	@Test
	void yunasSweepIsReadAsCoveringCharactersRatherThanForwards() {
		CardData yuna = makeAutoAbilityForward("Yuna", "Water", 7000, YUNA_2_138L_TEXT);
		assertEquals("OppCharactersLoseAllAbilitiesEot",
				ActionResolver.fullDescription(yuna.autoAbilities().get(0).effectText(), yuna));
	}

	@Test
	void theForwardOnlySweepStillAnswersForItsOwnWording() {
		// The two are siblings, not a replacement: a sentence that says Forwards must not reach a
		// parser that silences Backups and Monsters as well.
		CardData any = makeForward("Source", "Water", 3, 7000);
		assertEquals("OppFwdsLoseAllAbilitiesEot", ActionResolver.fullDescription(
				"All the Forwards opponent controls lose all their abilities until the end of the turn.",
				any));
	}

	/** P2 fields one Character of each zone, in the Elements the caller names. */
	private static MainWindow yunaBoard(String fwdElement, String backupElement, String monsterElement) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeAutoAbilityForward("Yuna", "Water", 7000, YUNA_2_138L_TEXT));
		placeP2Forward(mw, makeForward("Their Forward", fwdElement, 3, 7000));
		seatP2Backup(mw, 0, makePlainBackup("Their Backup", backupElement, 2), CardState.ACTIVE);
		CardData monster = makeMonsterWithText("Their Monster", monsterElement, "");
		mw.gameState.getIdentity().put(monster, false);
		mw.p2MonsterCards.add(monster);
		mw.p2MonsterStates.add(CardState.ACTIVE);
		mw.p2MonsterFrozen.add(false);
		return mw;
	}

	private static void runYuna(MainWindow mw) {
		soleAutoEffect(mw.p1ForwardCards.get(0)).accept(mw.buildGameContext(true));
	}

	@Test
	void yunaSilencesEveryZoneHerOpponentControls() {
		MainWindow mw = yunaBoard("Fire", "Water", "Ice");

		runYuna(mw);

		assertTrue(mw.lostAbilitiesCards.contains(mw.p2ForwardCards.get(0)));
		assertTrue(mw.lostAbilitiesCards.contains(mw.p2BackupCards[0]),
				"\"Characters\" reaches the Backup row; the Forward-only sweep left it alone");
		assertTrue(mw.lostAbilitiesCards.contains(mw.p2MonsterCards.get(0)),
				"and the Monster zone with it");
		assertFalse(mw.lostAbilitiesCards.contains(mw.p1ForwardCards.get(0)),
				"Yuna does not silence herself");
	}

	@Test
	void yunaSparesLightAndDarkInEveryZone() {
		MainWindow mw = yunaBoard("Light", "Dark", "Light");

		runYuna(mw);

		assertTrue(mw.lostAbilitiesCards.isEmpty(),
				"\"other than Light and Dark\" is the whole point of her sweep");
	}

	@Test
	void aMultiElementCharacterCountsAsEachElementItPrints() {
		// A Light/Fire Character is a Light Character, so "other than Light and Dark" spares it.
		// Reading the exclusion as needing every Element to match would silence exactly the cards
		// the word "other" is there to protect.
		MainWindow mw = yunaBoard("Light/Fire", "Fire", "Fire");

		runYuna(mw);

		assertFalse(mw.lostAbilitiesCards.contains(mw.p2ForwardCards.get(0)),
				"one excluded Element is enough to spare the card");
		assertTrue(mw.lostAbilitiesCards.contains(mw.p2BackupCards[0]),
				"the mono-Fire cards around it are still swept");
	}

	@Test
	void theExclusionListReadsLightningAsLightningAndNotAsLight() {
		// "Lightning" opens with the five letters of "Light". The Element alternation puts the
		// longer name first for exactly this reason, here as everywhere else in the pattern file.
		MainWindow mw = new MainWindow();
		CardData source = makeForward("Source", "Water", 3, 7000);
		placeP2Forward(mw, makeForward("Lightning One", "Lightning", 3, 7000));
		placeP2Forward(mw, makeForward("Light One", "Light", 3, 7000));

		Consumer<GameContext> effect = ActionResolver.parse("All Characters other than Lightning "
				+ "opponent controls lose all their abilities until the end of the turn.", source);
		assertNotNull(effect);
		effect.accept(mw.buildGameContext(true));

		assertFalse(mw.lostAbilitiesCards.contains(mw.p2ForwardCards.get(0)),
				"the Lightning Character is the one excluded");
		assertTrue(mw.lostAbilitiesCards.contains(mw.p2ForwardCards.get(1)),
				"the Light Character is not, and must still be silenced");
	}

	@Test
	void theSilenceIsLiftedAtEndOfTurn() {
		MainWindow mw = yunaBoard("Fire", "Fire", "Fire");
		runYuna(mw);
		assertEquals(3, mw.lostAbilitiesCards.size());

		for (Consumer<GameContext> eot : new ArrayList<>(mw.endOfTurnEffects))
			eot.accept(mw.buildGameContext(true));

		assertTrue(mw.lostAbilitiesCards.isEmpty(), "\"until the end of the turn\" has to end");
	}

	@Test
	void yunaAsksForEveryZoneAndNamesExactlyTheElementsSheSpares() {
		CardData yuna = makeAutoAbilityForward("Yuna", "Water", 7000, YUNA_2_138L_TEXT);
		GameContext ctx = mock(GameContext.class);

		soleAutoEffect(yuna).accept(ctx);

		verify(ctx).opponentCharactersLoseAllAbilitiesUntilEndOfTurn(
				true, true, true, Set.of("Light", "Dark"));
	}

	// ---- The two printings the same sweep turned out to unblock ------------------------------
	//
	// Neither was in the brief, and both were found by the characterization diff rather than by
	// reading the corpus: they print the same Character-wide sweep and were losing it the same
	// way. Locked here because their behaviour changed, and a behaviour change nobody is testing
	// is one nobody will notice going away.

	private static final String SHIVA_22_027R_TEXT =
			"All the Characters opponent controls lose all their abilities until the end of the "
			+ "turn. If the CP paid to cast Shiva was only produced by Backups, also draw 1 card.";

	private static final String MINERVA_3_146H_TEXT =
			"At the beginning of your Main Phase 1, select 1 of the 3 following actions. "
			+ "\"All the Forwards you control gain +3000 power until the end of the turn.\" "
			+ "\"All Characters opponent controls lose their abilities until the end of the turn.\" "
			+ "\"Draw 1 card.\"";

	@Test
	void shivasSweepRunsRatherThanOnlyTheDrawBehindIt() {
		// Her text parsed before this, which is what made the gap easy to miss: the second
		// sentence's conditional draw was read and reported, and the sweep in front of it — the
		// whole reason to cast her — was dropped.
		MainWindow mw = new MainWindow();
		CardData shiva = makeSummon("Shiva", "Ice", 3, SHIVA_22_027R_TEXT);
		placeP2Forward(mw, makeForward("Their Forward", "Fire", 3, 7000));
		seatP2Backup(mw, 0, makePlainBackup("Their Backup", "Fire", 2), CardState.ACTIVE);

		Consumer<GameContext> effect = ActionResolver.parse(SHIVA_22_027R_TEXT, shiva);
		assertNotNull(effect);
		effect.accept(mw.buildGameContext(true));

		assertTrue(mw.lostAbilitiesCards.contains(mw.p2ForwardCards.get(0)));
		assertTrue(mw.lostAbilitiesCards.contains(mw.p2BackupCards[0]),
				"nothing is spared — she prints no Element exclusion");
	}

	@Test
	void minervasMiddleOptionSweepsInsteadOfDoingNothing() {
		// "lose their abilities", with neither "all" nor a possessive before it — the third
		// spelling of the same clause, and the reason the pattern admits both words optionally.
		CardData minerva = makeAutoAbilityForward("Minerva", "Earth", 8000, MINERVA_3_146H_TEXT);
		GameContext ctx = mock(GameContext.class);
		// The middle of the three, picked off the list the parser actually offers so this test
		// says "the second printed option" rather than restating the sentence.
		when(ctx.chooseActions(any(), any(), anyInt(), anyBoolean()))
				.thenAnswer(inv -> List.of(((List<?>) inv.getArgument(1)).get(1).toString()));

		soleAutoEffect(minerva).accept(ctx);

		verify(ctx).opponentCharactersLoseAllAbilitiesUntilEndOfTurn(true, true, true, Set.of());
	}

	// =========================================================================================
	// Leo 13-067L: the half of a card that stocks the other half.
	//
	// Parsing + board behaviour. Both primitives this needs were already here — placeCounters()
	// and a field count that takes a Category — and so was the parser: "place N [Name] Counters on
	// [Self] for each [Type] you control" has read 12-109L Lenna's Backups all along. What it could
	// not read was a filter in front of the type. Leo counts Category FFCC Characters, "Category
	// FFCC" met no slot, the required "for each" separator never lined up again, and the sentence
	// went unread.
	//
	// That left Leo's action ability — "《1》《Dull》, remove X Kingdom Counters from Leo: choose 1
	// Forward … If its cost is X, play it onto the field" — parsing correctly and unusable, because
	// its variable counter cost needs at least one counter to spend and nothing ever placed one.
	// The last test here is that end of it: the pile the auto builds is the pile the cost reads.
	//
	// The multiplier clause is now spelled exactly as REMOVE_WARP_COUNTERS_FROM_NAMED spells it.
	// The two sentences ask the same board question and differ only in which way the counters move.
	// =========================================================================================

	/** Leo's printed text, both halves: the auto that stocks the pile and the ability that spends it. */
	private static final String LEO_13_067L_TEXT =
			"When Leo enters the field, place 1 Kingdom Counter on Leo for each Category FFCC "
			+ "Character you control.[[br]] 《1》《Dull》, remove X Kingdom "
			+ "Counters from Leo: Choose 1 Forward other than Card Name Leo, Light or Dark in your "
			+ "Break Zone. If its cost is X, play it onto the field. You can only use this ability "
			+ "during your turn and only once per turn.";

	private static final String LENNA_12_109L_TEXT =
			"When Lenna enters the field, place 1 Arise Counter on Lenna for each Backup you control.";

	/** A Forward of {@code category} with both its ability lists parsed from {@code text}. */
	private static CardData makeCategoryAutoForward(String name, String category, String text) {
		return new CardData(null, name, "Earth", 1, 3000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(text), CardData.parseAutoAbilities(text),
				List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, category, null, text);
	}

	@Test
	void leosCounterStockingIsReadRatherThanDroppedOnTheCategory() {
		CardData leo = makeCategoryAutoForward("Leo", "FFCC", LEO_13_067L_TEXT);
		assertEquals("PlaceCountersForEach",
				ActionResolver.fullDescription(leo.autoAbilities().get(0).effectText(), leo));
	}

	@Test
	void lennasBareTypeMultiplierStillReadsTheSameWay() {
		// The widened clause left every filter optional, so the printing that had no filter has to
		// count exactly what it counted before.
		MainWindow mw = new MainWindow();
		mw.p1BackupCards[0] = makePlainBackup("Backup A", "Light", 2);
		mw.p1BackupCards[1] = makePlainBackup("Backup B", "Light", 2);
		CardData lenna = makeAutoAbilityForward("Lenna", "Light", 5000, LENNA_12_109L_TEXT);

		placeP1Forward(mw, lenna);

		assertEquals(2, mw.gameState.getCounters(lenna, "Arise"),
				"two Backups, two Arise Counters — Lenna herself is not one");
	}

	/**
	 * The board Leo arrives onto — everything else seated first, because he counts what is already
	 * there. {@code placeP1Forward} fires his entry trigger for real, which is why these tests do
	 * not invoke the effect by hand: doing both would stock the pile twice.
	 */
	private static MainWindow leoBoard(int ffccBackups, int ffccMonsters, int otherForwards) {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < ffccBackups; i++)
			mw.p1BackupCards[i] = makeCategoryCard("FFCC Backup " + i, "FFCC", "Backup");
		for (int i = 0; i < ffccMonsters; i++) {
			CardData mon = makeCategoryCard("FFCC Monster " + i, "FFCC", "Monster");
			mw.gameState.getIdentity().put(mon, true);
			mw.p1MonsterCards.add(mon);
			mw.p1MonsterStates.add(CardState.ACTIVE);
			mw.p1MonsterFrozen.add(false);
		}
		for (int i = 0; i < otherForwards; i++)
			placeP1Forward(mw, makeCategoryCardForward("Outsider " + i, "XIII", 7000));
		return mw;
	}

	/** Plays Leo onto {@code mw}'s P1 field and returns the pile his arrival stocked. */
	private static int playLeoOnto(MainWindow mw) {
		CardData leo = makeCategoryAutoForward("Leo", "FFCC", LEO_13_067L_TEXT);
		placeP1Forward(mw, leo);
		return mw.gameState.getCounters(leo, "Kingdom");
	}

	@Test
	void leoCountsHimselfAmongTheCategoryHeIsIn() {
		// He is on the field by the time the entry trigger resolves, and he is Category FFCC, so
		// an empty board still stocks one counter. Getting this wrong would leave him unusable on
		// exactly the board he is most often played onto.
		assertEquals(1, playLeoOnto(leoBoard(0, 0, 0)));
	}

	@Test
	void leoCountsCategoryCharactersInEveryZone() {
		// "Character" is all three rows. Counting Forwards alone would have found only Leo.
		assertEquals(4, playLeoOnto(leoBoard(2, 1, 0)), "Leo plus two Backups plus one Monster");
	}

	@Test
	void leoDoesNotCountCharactersOutsideHisCategory() {
		assertEquals(1, playLeoOnto(leoBoard(0, 0, 3)),
				"three Category XIII Forwards are still not Category FFCC ones");
	}

	@Test
	void theStockedCountersAreWhatLeosActionAbilityCanThenSpend() {
		// The point of the card, and the reason the gap was worth closing: his ability carries a
		// variable counter cost, which needs something on the pile to be offered at all. Before
		// this it was permanently unusable — parsed, named, and dead.
		MainWindow mw = leoBoard(2, 0, 0);
		CardData leo = makeCategoryAutoForward("Leo", "FFCC", LEO_13_067L_TEXT);
		ActionAbility ability = leo.actionAbilities().get(0);
		assertFalse(ability.counterCosts().isEmpty(), "the cost is a counter cost");
		assertTrue(ability.counterCosts().get(0).variable(), "and its amount is X");
		assertFalse(mw.autoAbilityTriggers.counterCostSatisfied(ability.counterCosts().get(0), leo),
				"before he arrives there is nothing to remove");

		placeP1Forward(mw, leo);

		assertEquals(3, mw.gameState.getCounters(leo, "Kingdom"));
		assertTrue(mw.autoAbilityTriggers.counterCostSatisfied(ability.counterCosts().get(0), leo),
				"the auto stocks exactly the pile the action ability spends");
	}

	// =========================================================================================
	// Kelger 7-049H and Ace 9-004C: two reveal-the-top-5 abilities, missing two different things.
	//
	// Parsing + board behaviour. Kelger needed one slot. The reveal-and-play family has read
	// "Play [up to] M [Category X] [Type] among them" for a dozen printings, but its filter run had
	// no place for a Job, and Kelger prints "Play 1 Job Dawn Warrior among them" — a Job and no card
	// type at all. Both had to become optional, which is why the parser now declines when all three
	// filters are absent: without that guard a bare "Play 1 among them" would read as "play
	// anything".
	//
	// Ace needed a branch. His three sentences are one effect, and the choose chain's ". " split
	// pulled them apart: the reveal became an unreadable primary and "If you have a Job Class Zero
	// Cadet among them, deal it 7000 damage" landed in a secondary whose damage arms scan with
	// find(). He described as "ChooseCharacter / ? + Damage" — a name claiming a burn the card only
	// owes when the reveal earns it. The fix is the one his scaling sibling already uses: match the
	// whole followup before the split can reach it.
	// =========================================================================================

	private static final String KELGER_7_049H_TEXT =
			"When Kelger enters the field, reveal the top 5 cards of your deck. Play 1 Job Dawn "
			+ "Warrior among them onto the field and return the other cards to the bottom of your "
			+ "deck in any order.";

	private static final String ACE_9_004C_TEXT =
			"When Ace enters the field, choose 1 Forward opponent controls. Reveal the top 5 cards "
			+ "of your deck. Shuffle the revealed cards and return them to the bottom of your deck. "
			+ "If you have a Job Class Zero Cadet among them, deal it 7000 damage.";

	@Test
	void kelgersJobFilterReachesThePlayPicker() {
		CardData kelger = makeAutoAbilityForward("Kelger", "Wind", 9000, KELGER_7_049H_TEXT);
		GameContext ctx = mock(GameContext.class);

		soleAutoEffect(kelger).accept(ctx);

		// "Character" is the type, because he names none: the Job is doing all the filtering.
		// "Dawn Warrior" and not "Dawn" — the lazy Job group has to expand past the first word
		// once the optional type slot declines to match "Warrior".
		verify(ctx).revealTopNPlayUpToTypeOntoFieldRestBottom(5, 1, "Character", null,
				"Dawn Warrior", true);
	}

	@Test
	void kelgersPlayIsOwedRatherThanOffered() {
		// He prints "Play 1", not "Play up to 1" — the distinction the upto group exists for. The
		// mandatory flag is the last argument above; this states it as its own claim so a change
		// to it fails with the reason rather than as an argument mismatch.
		CardData kelger = makeAutoAbilityForward("Kelger", "Wind", 9000, KELGER_7_049H_TEXT);
		GameContext ctx = mock(GameContext.class);

		soleAutoEffect(kelger).accept(ctx);

		verify(ctx).revealTopNPlayUpToTypeOntoFieldRestBottom(anyInt(), anyInt(), any(), any(),
				any(), eq(true));
	}

	@Test
	void theRevealPlayFilterRunStillDeclinesWhenNothingIsFiltered() {
		// The guard that pays for making the type noun optional. Every filter absent means the
		// sentence says nothing about what may be played, and reading it as "anything" would be
		// strictly stronger than any card prints.
		assertNull(ActionResolver.parse("reveal the top 5 cards of your deck. Play 1 among them "
				+ "onto the field and return the other cards to the bottom of your deck in any order.",
				null));
	}

	@Test
	void theCategoryOnlySiblingIsUnchangedByTheNewJobSlot() {
		// 14-093H Luso, who names a Category and a type and no Job.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Reveal the top 5 cards of your deck. Play 1 Category FFTA2 Character "
				+ "among them onto the field and return the other cards to the bottom of your deck "
				+ "in any order.", null).accept(ctx);

		verify(ctx).revealTopNPlayUpToTypeOntoFieldRestBottom(5, 1, "Character", "FFTA2", null, true);
	}

	@Test
	void acesRevealIsReadAsOneEffectRatherThanSplitApart() {
		CardData ace = makeAutoAbilityBackupNamed("Ace", "Fire", 2, ACE_9_004C_TEXT);
		assertEquals("ChooseCharacter / RevealTopNShuffleBottomIfJobDamage",
				ActionResolver.fullDescription(ace.autoAbilities().get(0).effectText(), ace));
	}

	/** Ace's ability against a mock that reveals {@code matches} Job Class Zero Cadets. */
	private static GameContext aceContext(int matches, ForwardTarget chosen) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
			.thenReturn(new ArrayList<>(List.of(chosen)));
		when(ctx.revealTopNCountJobPlaceAllAtBottom(anyInt(), any())).thenReturn(matches);
		return ctx;
	}

	@Test
	void aceBurnsTheChosenForwardOnlyWhenTheRevealTurnsUpACadet() {
		ForwardTarget victim = fwd(false, 0);
		CardData ace = makeAutoAbilityBackupNamed("Ace", "Fire", 2, ACE_9_004C_TEXT);

		GameContext hit = aceContext(1, victim);
		soleAutoEffect(ace).accept(hit);
		verify(hit).revealTopNCountJobPlaceAllAtBottom(5, "Class Zero Cadet");
		verify(hit).damageTarget(victim, 7000);
	}

	@Test
	void aceDealsNoDamageWhenNoCadetIsRevealed() {
		// The condition, which is the half a find() damage arm would have dropped. It never got
		// that far before this: measured against the previous revision, Ace chose his target and
		// then did nothing at all — no reveal, no shuffle, no damage — while the description
		// advertised "? + Damage". The name overstating the behaviour is its own hazard, since it
		// reads as a wired card in every report that lists one.
		ForwardTarget victim = fwd(false, 0);
		CardData ace = makeAutoAbilityBackupNamed("Ace", "Fire", 2, ACE_9_004C_TEXT);

		GameContext miss = aceContext(0, victim);
		soleAutoEffect(ace).accept(miss);

		verify(miss).revealTopNCountJobPlaceAllAtBottom(5, "Class Zero Cadet");
		verify(miss, never()).damageTarget(any(), anyInt());
	}

	@Test
	void acesRevealHappensEvenWhenTheBurnDoesNot() {
		// The reveal is an instruction of its own, not a rider on the damage: the deck is disturbed
		// whatever the cards turn out to be, and a flat 7000 is owed once rather than per match.
		ForwardTarget victim = fwd(false, 0);
		CardData ace = makeAutoAbilityBackupNamed("Ace", "Fire", 2, ACE_9_004C_TEXT);

		GameContext many = aceContext(3, victim);
		soleAutoEffect(ace).accept(many);

		verify(many).revealTopNCountJobPlaceAllAtBottom(5, "Class Zero Cadet");
		verify(many).damageTarget(victim, 7000);
		verify(many, never()).damageTarget(victim, 21000);
	}

	// =========================================================================================
	// Artemicion 3-122C and Penelo 17-057H: two abilities whose machinery was already built.
	//
	// Parsing + board behaviour. Neither needed a primitive. Artemicion prints 8-047C Waltrill's
	// cycle with the cap taken off — "any number" rather than "up to 2", and the short spelling of
	// the redraw clause — so the parser that has run Waltrill all along just could not read the two
	// wordings. Penelo prints the board-scaled sweep that eleven cards share, with the multiplier
	// swapped from what is on the field to what has been cast this turn.
	//
	// Both are widenings of a shared pattern, so both sections below check the sibling that was
	// already passing through it: the cost of widening one of these is claiming a neighbour.
	// =========================================================================================

	private static final String ARTEMICION_3_122C_ETB =
			"place any number of cards from your hand at the bottom of your deck in any order. "
			+ "Then, draw the same number of cards.";

	private static final String PENELO_17_057H_ETB =
			"deal 1000 damage for each card you have cast this turn to all the Forwards "
			+ "opponent controls.";

	@Test
	void artemicionsUncappedCycleReadsAsTheSameEffectWaltrillPrints() {
		assertEquals("PlaceUpToHandToBottomThenRedraw",
				ActionResolver.matchedPatternName(ARTEMICION_3_122C_ETB, null));
	}

	@Test
	void artemicionsAnyNumberIsUnboundedRatherThanACount() {
		// "Any number" has no printed cap, and the hand it would be read against is not the hand
		// that will be there when the ability resolves — so the sentinel is passed through and
		// both sides of the primitive clamp it with Math.min(max, hand.size()).
		Consumer<GameContext> fn = ActionResolver.parse(ARTEMICION_3_122C_ETB, null);
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		when(ctx.placeUpToFromHandToBottomOfDeck(Integer.MAX_VALUE)).thenReturn(3);

		fn.accept(ctx);

		verify(ctx).placeUpToFromHandToBottomOfDeck(Integer.MAX_VALUE);
		verify(ctx).drawCards(3);
	}

	@Test
	void artemicionDrawsNothingWhenNothingIsReturned() {
		// Returning none is a legal choice on the uncapped form exactly as it is on Waltrill's.
		Consumer<GameContext> fn = ActionResolver.parse(ARTEMICION_3_122C_ETB, null);
		GameContext ctx = mock(GameContext.class);
		when(ctx.placeUpToFromHandToBottomOfDeck(anyInt())).thenReturn(0);

		fn.accept(ctx);

		verify(ctx, never()).drawCards(anyInt());
	}

	@Test
	void waltrillsCappedCycleStillPassesItsPrintedCap() {
		// The sibling that shares the widened pattern: his 2 must not become "any number".
		Consumer<GameContext> fn = ActionResolver.parse(
				"place up to 2 cards from your hand at the bottom of your deck in any order. "
				+ "Then, draw the same number of cards as were returned to your deck.", null);
		GameContext ctx = mock(GameContext.class);
		when(ctx.placeUpToFromHandToBottomOfDeck(2)).thenReturn(2);

		fn.accept(ctx);

		verify(ctx).placeUpToFromHandToBottomOfDeck(2);
		verify(ctx).drawCards(2);
	}

	@Test
	void penelosSweepIsReadAsScaledByTheTurnsCasts() {
		CardData penelo = makeAutoAbilityForward("Penelo", "Wind", 5000,
				"At the end of each of your turns, " + PENELO_17_057H_ETB);
		assertEquals("DealDamageToForwardsForEach",
				ActionResolver.fullDescription(penelo.autoAbilities().get(0).effectText(), penelo));
	}

	/** P1 has cast {@code casts} cards this turn and faces two opposing Forwards. */
	private static MainWindow peneloBoard(int casts) {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Theirs A", "Fire", 3, 7000));
		placeP2Forward(mw, makeForward("Theirs B", "Fire", 2, 5000));
		placeP1Forward(mw, makeForward("Mine", "Wind", 2, 5000));
		mw.turn(true).cardsCastThisTurn = casts;
		return mw;
	}

	private static void runPenelo(MainWindow mw) {
		ActionResolver.parse(PENELO_17_057H_ETB, null).accept(mw.buildGameContext(true));
	}

	@Test
	void peneloHitsEveryOpposingForwardForTheScaledAmount() {
		MainWindow mw = peneloBoard(3);

		runPenelo(mw);

		assertEquals(3000, mw.p2ForwardDamage.get(0), "1000 per card cast, three cast");
		assertEquals(3000, mw.p2ForwardDamage.get(1), "the sweep is every Forward, not one");
		assertEquals(0, mw.p1ForwardDamage.get(0), "\"opponent controls\" spares her own side");
	}

	@Test
	void peneloDoesNothingOnATurnWithNoCasts() {
		// The multiplier is zero far more often than a board count is, so the zero case is the
		// normal one rather than an edge: a turn spent attacking casts nothing.
		MainWindow mw = peneloBoard(0);

		runPenelo(mw);

		assertEquals(0, mw.p2ForwardDamage.get(0));
		assertEquals(0, mw.p2ForwardDamage.get(1));
	}

	@Test
	void theCastCountIsReadWhenTheAbilityResolvesNotWhenItIsParsed() {
		// One parsed Consumer, two turns. A count captured at parse time would burn the first
		// turn's number into every later one.
		Consumer<GameContext> fn = ActionResolver.parse(PENELO_17_057H_ETB, null);

		MainWindow first = peneloBoard(1);
		fn.accept(first.buildGameContext(true));
		assertEquals(1000, first.p2ForwardDamage.get(0));

		MainWindow second = peneloBoard(4);
		fn.accept(second.buildGameContext(true));
		assertEquals(4000, second.p2ForwardDamage.get(0), "the same Consumer, a different turn");
	}

	@Test
	void theBoardScaledSiblingsAreUnchangedByTheCastArm() {
		// The eleven printings that scale by the field have to keep counting the field. Cyan
		// 11-003R reaches a neighbouring pattern; this one goes through the widened one itself.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally A", "Wind", 2, 5000));
		placeP1Forward(mw, makeForward("Ally B", "Wind", 2, 5000));
		placeP2Forward(mw, makeForward("Theirs", "Fire", 3, 7000));
		mw.turn(true).cardsCastThisTurn = 7;   // must be ignored by a board-count printing

		ActionResolver.parse("Deal 1000 damage for each Wind Forward you control to all the "
				+ "Forwards opponent controls.", null).accept(mw.buildGameContext(true));

		assertEquals(2000, mw.p2ForwardDamage.get(0),
				"two Wind Forwards, not seven casts — the arms must not cross");
	}

	// =========================================================================================
	// Scarmiglione 13-059H and Exdeath 7-087R: two choose followups, and a third card fixed on
	// the way past.
	//
	// Parsing + board behaviour. Scarmiglione's primitive, pattern and parser all existed —
	// doubleForwardIncomingDamageThisTurn, CHOOSE_FORWARD_DOUBLE_INCOMING_THIS_TURN and the
	// tryParse that calls it — and none of it could ever run: tryParseChooseCharacter is dispatched
	// 300 lines earlier and claims every text that whole-text pattern could match. He is the only
	// printing of the wording, so the parser written for him was dead on arrival. The fix is the
	// one his outgoing twin 9-078C Rinok already uses: the same effect as a choose *followup*,
	// which also gets him the selection path the standalone parser skipped — preloaded targets,
	// recordChosenTargets, and the armed Break-Zone marks.
	//
	// Exdeath prints the cost gate that 13-134S Y'shtola prints, counting a card type where she
	// counts a Job, and playing onto "your field" where every sibling says "the field". The type
	// form had no pattern. 24-053H Minwu prints the same gate and was reached by a find()
	// PlayOntoField arm that took "play it onto the field" off the end of his sentence and dropped
	// the cost condition — so he was playing a Forward of any cost at all. One branch fixes both,
	// from opposite directions: Exdeath did nothing, Minwu did too much.
	// =========================================================================================

	private static final String SCARMIGLIONE_13_059H_ETB =
			"choose 1 Forward. During this turn, if it is dealt damage, double the damage instead.";

	private static final String EXDEATH_7_087R_ETB =
			"choose 1 Forward from either player's Break Zone. If its cost is equal to or less "
			+ "than the number of Backups you control, play it onto your field.";

	private static final String MINWU_24_053H_ETB =
			"choose 1 Category II Forward other than Card Name Minwu in your Break Zone. If its "
			+ "cost is equal to or less than the number of Backups you control, play it onto the field.";

	@Test
	void scarmiglionesDoublerIsReadAsAFollowupRatherThanLeftUnnamed() {
		assertEquals("ChooseCharacter / DoubleIncomingDamageThisTurn",
				ActionResolver.fullDescription(SCARMIGLIONE_13_059H_ETB, null));
	}

	@Test
	void scarmiglioneDoublesIncomingDamageOnTheForwardHeChose() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget chosen = fwd(true, 0);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
			.thenReturn(new ArrayList<>(List.of(chosen)));

		ActionResolver.parse(SCARMIGLIONE_13_059H_ETB, null).accept(ctx);

		verify(ctx).doubleForwardIncomingDamageThisTurn(chosen);
	}

	@Test
	void scarmiglioneGoesThroughTheSharedSelectionPath() {
		// The reason this is a followup and not a hoist of the standalone parser, which called
		// selectCharacters directly: preloaded targets are how the AI and the network layer hand a
		// choice over, and a parser that never consumes them silently re-prompts.
		GameContext ctx = mock(GameContext.class);
		ForwardTarget preloaded = fwd(false, 1);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(preloaded));

		ActionResolver.parse(SCARMIGLIONE_13_059H_ETB, null).accept(ctx);

		verify(ctx).doubleForwardIncomingDamageThisTurn(preloaded);
		verify(ctx, never()).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(),
				anyBoolean(), any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void theOutgoingDoublerIsUntouchedByTheIncomingOne() {
		// 9-078C Rinok. The two are told apart by the verb — "if it is dealt damage" against "the
		// next damage it deals" — so neither can take the other's sentence under find().
		assertEquals("ChooseCharacter / DoubleNextOutgoingDamage",
				ActionResolver.fullDescription("Choose 1 Job Headhunter. During this turn, the next "
				+ "damage it deals to a Forward becomes double the damage instead. You can only use "
				+ "this ability once per turn.", null));
	}

	@Test
	void exdeathAndMinwuBothReadTheirCostGateNow() {
		// Minwu's "onto the field" is a payoff the shared target-action vocabulary reads, so he
		// goes through the general gate. Exdeath's "onto your field" is not, so he keeps the
		// branch written for that wording. Different readings, same guarantee.
		assertEquals("ChooseCharacter / PlayIfCostLeFieldCount",
				ActionResolver.fullDescription(EXDEATH_7_087R_ETB, null));
		assertEquals("ChooseCharacter / CostLeFieldCount(PlayOntoField)",
				ActionResolver.fullDescription(MINWU_24_053H_ETB, null));
	}

	@Test
	void aJobCountedGateCountsTheJobAndNotTheWholeBoard() {
		// 5-163S Urianger, "Job Scion of the Seventh Dawn Forwards you control". This used to
		// assert the older PlayIfCostLeJobCount name; the general gate reads it now, and what
		// actually matters is unchanged and is what is asserted here — that the Job reaches the
		// count. Dropping it would count every Forward on the board and open the gate far wider
		// than the card does.
		GameContext ctx = mock(GameContext.class);
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));
		when(ctx.p1BreakZoneCard(0)).thenReturn(makeForward("Salvage", "Lightning", 1, 3000));
		when(ctx.countSelfFieldCards(anyBoolean(), anyBoolean(), anyBoolean(), any(), any(), any(), any()))
			.thenReturn(2);

		ActionResolver.parse("Choose 1 Forward in your Break Zone. If its cost is equal to or less "
				+ "than the number of Job Scion of the Seventh Dawn Forwards you control, play it "
				+ "onto the field.", null).accept(ctx);

		verify(ctx).countSelfFieldCards(anyBoolean(), anyBoolean(), anyBoolean(),
				eq("Scion of the Seventh Dawn"), any(), any(), any());
		verify(ctx).playTargetOntoField(t);
	}

	/** Stubs a Break-Zone choice of {@code chosen} whose card is {@code card}, with {@code backups} Backups out. */
	private static GameContext costGateContext(ForwardTarget chosen, CardData card, int backups) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharactersFromBreakZone(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(),
				anyBoolean(), any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
			.thenReturn(new ArrayList<>(List.of(chosen)));
		when(ctx.countSelfFieldCards(anyBoolean(), anyBoolean(), anyBoolean(), any(), any(), any(), any()))
			.thenReturn(backups);
		if (chosen.isP1()) when(ctx.p1BreakZoneCard(chosen.idx())).thenReturn(card);
		else               when(ctx.p2BreakZoneCard(chosen.idx())).thenReturn(card);
		return ctx;
	}

	@Test
	void exdeathPlaysOntoHisOwnFieldFromEitherBreakZone() {
		// "Onto your field" is not decoration: he reaches across the table, so a card taken from
		// the opponent's Break Zone has to arrive on his side rather than back on its owner's.
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE);
		GameContext ctx = costGateContext(theirs, makeForward("Cheap", "Wind", 2, 5000), 3);

		ActionResolver.parse(EXDEATH_7_087R_ETB, null).accept(ctx);

		verify(ctx).playTargetOntoOwnField(theirs);
		verify(ctx, never()).playTargetOntoField(any());
	}

	@Test
	void exdeathDeclinesAForwardDearerThanHisBackupCount() {
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE);
		GameContext ctx = costGateContext(theirs, makeForward("Pricey", "Wind", 5, 9000), 3);

		ActionResolver.parse(EXDEATH_7_087R_ETB, null).accept(ctx);

		verify(ctx, never()).playTargetOntoOwnField(any());
		verify(ctx, never()).playTargetOntoField(any());
	}

	@Test
	void theGateIsAtMostRatherThanUnder() {
		// "Equal to or less than": cost 3 against 3 Backups plays.
		ForwardTarget mine = new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE);
		GameContext ctx = costGateContext(mine, makeForward("Exact", "Wind", 3, 7000), 3);

		ActionResolver.parse(EXDEATH_7_087R_ETB, null).accept(ctx);

		verify(ctx).playTargetOntoOwnField(mine);
	}

	@Test
	void minwuNoLongerPlaysAForwardOfAnyCost() {
		// He was reported as a plain PlayOntoField, which is what he was doing: a find() arm took
		// "play it onto the field" off the end of the sentence and left the cost gate behind.
		ForwardTarget mine = new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE);
		GameContext ctx = costGateContext(mine, makeForward("Pricey", "Wind", 7, 9000), 2);

		ActionResolver.parse(MINWU_24_053H_ETB, null).accept(ctx);

		verify(ctx, never()).playTargetOntoField(any());
		verify(ctx, never()).playTargetOntoOwnField(any());
	}

	@Test
	void minwuPlaysOntoTheFieldRatherThanNamingASide() {
		// He only ever reaches his own Break Zone, so "the field" and "your field" coincide for
		// him — but the branch still has to pick the method his wording names.
		ForwardTarget mine = new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE);
		GameContext ctx = costGateContext(mine, makeForward("Cheap", "Wind", 1, 3000), 2);

		ActionResolver.parse(MINWU_24_053H_ETB, null).accept(ctx);

		verify(ctx).playTargetOntoField(mine);
		verify(ctx, never()).playTargetOntoOwnField(any());
	}

	@Test
	void theUnionCountingWordingIsStillRefused() {
		// 12-124L Thancred counts "Water Forwards and/or Water Backups" — a union this branch
		// cannot express. It carries no lazy group to backtrack into, so the phrase fails at
		// "and/or" and this pattern does not claim it.
		//
		// He is still misread: the find() PlayOntoField arm that has always had him reports him
		// ungated, exactly as it reported Minwu. That is a pre-existing gap this change does not
		// close and must not paper over — counting his union as Forwards alone would be a wrong
		// number rather than a missing one. What this asserts is only that the new branch keeps
		// its hands off him.
		assertNotEquals("PlayIfCostLeFieldCount", ActionResolver.matchedFollowupName(
				"If its cost is equal to or less than the number of Water Forwards and/or Water "
				+ "Backups you control, play it onto the field.", null));
	}

	private static final String CLOUD_21_090R_ETB =
			"choose 1 Forward opponent controls. If its cost is equal to or less than the number "
			+ "of Category WOFF  Characters you control, break it.";

	@Test
	void cloudBreaksOnlyWithinHisCategoryCount() {
		ForwardTarget victim = fwd(false, 0);

		GameContext under = gateCtx(victim, makeForward("Small", "Fire", 2, 5000), 3);
		ActionResolver.parse(CLOUD_21_090R_ETB, null).accept(under);
		verify(under).breakTarget(victim);

		GameContext over = gateCtx(victim, makeForward("Big", "Fire", 9, 9000), 3);
		ActionResolver.parse(CLOUD_21_090R_ETB, null).accept(over);
		verify(over, never()).breakTarget(any());
	}

	@Test
	void cloudsDoubleSpacedCategoryIsStillRead() {
		// His printed text has two spaces after "Category WOFF". Every optional group in the
		// pattern owns its leading whitespace as "\\s+", which absorbs it.
		assertEquals("ChooseCharacter / CostLeFieldCount(Break)",
				ActionResolver.fullDescription(CLOUD_21_090R_ETB, null));
	}

	@Test
	void thancredsUnionCountsBothTypesRatherThanOne() {
		// "Water Forwards and/or Water Backups you control" — one count over two rows. Both halves
		// name the same Element, which is what lets a single query answer it.
		ForwardTarget victim = fwd(false, 0);
		GameContext ctx = gateCtx(victim, makeForward("Mid", "Fire", 4, 7000), 4);

		ActionResolver.parse("choose 1 active Forward opponent controls. If its cost is equal to "
				+ "or less than the number of Lightning Forwards and/or Lightning Backups you "
				+ "control, break it.", null).accept(ctx);

		verify(ctx).countSelfFieldCards(eq(true), eq(true), eq(false), any(), any(), any(), eq("Lightning"));
		verify(ctx).breakTarget(victim);
	}

	@Test
	void gauAndYunaDeckTheForwardOnlyInsideTheirBudget() {
		String gau = "choose 1 Forward opponent controls. If its cost is equal to or less than "
				+ "the number of Monsters you control, put it at the bottom of its owner's deck.";
		ForwardTarget victim = fwd(false, 0);

		GameContext within = gateCtx(victim, makeForward("Small", "Fire", 1, 3000), 2);
		ActionResolver.parse(gau, null).accept(within);
		verify(within).returnP2ForwardToDeckBottom(0);

		GameContext beyond = gateCtx(victim, makeForward("Big", "Fire", 8, 9000), 2);
		ActionResolver.parse(gau, null).accept(beyond);
		verify(beyond, never()).returnP2ForwardToDeckBottom(anyInt());

		String yuna = "choose 1 Forward opponent controls. If its cost is equal to or less than "
				+ "the number of Category X Characters you control, put it at the top or bottom "
				+ "of its owner's deck.";
		GameContext over = gateCtx(victim, makeForward("Big", "Fire", 8, 9000), 2);
		ActionResolver.parse(yuna, null).accept(over);
		verify(over, never()).returnP2ForwardToDeckBottom(anyInt());
		verify(over, never()).returnP2ForwardToDeckTop(anyInt());
	}

	@Test
	void aJobCountWithNoCardTypeIsRead() {
		// 22-078C Sice, "the number of Job Class Zero Cadet you control" — the commonest phrase in
		// the family, and the one the first spelling of this pattern silently failed on because an
		// absent type left two whitespace separators to match where the text has one.
		ForwardTarget victim = fwd(true, 0);
		GameContext ctx = gateCtx(victim, makeForward("Small", "Fire", 1, 3000), 2);

		ActionResolver.parse("choose 1 Forward. If its cost is equal to or less than the number "
				+ "of Job Class Zero Cadet you control, break it.", null).accept(ctx);

		verify(ctx).countSelfFieldCards(eq(true), eq(true), eq(true),
				eq("Class Zero Cadet"), any(), any(), any());
		verify(ctx).breakTarget(victim);
	}

	@Test
	void aCostTheGateCannotReadDoesNotOpenIt() {
		// targetCard answers for the three field rows and returns null for a Break Zone row, so a
		// gate reading the cost through it alone would have waved every Break-Zone card through
		// untested — the exact fail-open this branch exists to close. Unreadable means skipped.
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE);
		GameContext ctx = gateCtx(t, null, 5);

		ActionResolver.parse("choose 1 Forward in your Break Zone. If its cost is equal to or less "
				+ "than the number of Backups you control, play it onto the field.", null).accept(ctx);

		verify(ctx, never()).playTargetOntoField(any());
	}

	private static final String IZAYOI_11_107C_ETB =
			"choose 1 Forward opponent controls. If its cost is equal to or less than the number "
			+ "of Job Ninja or Card Name Ninja you control, return it to its owner's hand.";

	/** A gate mock for Izayoi: {@code job}/{@code name}/{@code both} are the three field counts. */
	private static GameContext izayoiCtx(ForwardTarget t, CardData card, int job, int name, int both) {
		GameContext ctx = gateCtx(t, card, -1);
		when(ctx.countSelfFieldCards(eq(true), eq(true), eq(true), eq("Ninja"), isNull(), isNull(), isNull()))
			.thenReturn(job);
		when(ctx.countSelfFieldCards(eq(true), eq(true), eq(true), isNull(), eq("Ninja"), isNull(), isNull()))
			.thenReturn(name);
		when(ctx.countSelfFieldCards(eq(true), eq(true), eq(true), eq("Ninja"), eq("Ninja"), isNull(), isNull()))
			.thenReturn(both);
		return ctx;
	}

	@Test
	void izayoiDoesNotBounceAForwardDearerThanHisNinjaCount() {
		// Found in playtesting: the CPU's Izayoi, with only Edge 17-135S and himself — two Job
		// Ninja — on its field, bounced a cost-4 Ardyn 18-140S. The gate refused the union and the
		// sentence fell through to the plain return-to-hand branch, which ran it ungated.
		ForwardTarget ardyn = fwd(true, 0);
		GameContext ctx = izayoiCtx(ardyn, makeForward("Ardyn", "Lightning", 4, 9000), 2, 0, 0);

		ActionResolver.parse(IZAYOI_11_107C_ETB, null).accept(ctx);

		verify(ctx, never()).returnP1ForwardToHand(anyInt());
	}

	@Test
	void izayoiBouncesAForwardWithinHisNinjaCount() {
		ForwardTarget victim = fwd(true, 0);
		GameContext ctx = izayoiCtx(victim, makeForward("Small", "Fire", 2, 5000), 2, 0, 0);

		ActionResolver.parse(IZAYOI_11_107C_ETB, null).accept(ctx);

		verify(ctx).returnP1ForwardToHand(0);
	}

	@Test
	void izayoisJobOrNameUnionCountsTheOverlapOnce() {
		// Field counts AND Job and name, so the union is job + name - both. Two Job Ninja plus one
		// Card Name Ninja is three when they are different cards and two when they are the same.
		ForwardTarget victim = fwd(true, 0);
		CardData cost3 = makeForward("Mid", "Fire", 3, 7000);

		GameContext apart = izayoiCtx(victim, cost3, 2, 1, 0);
		ActionResolver.parse(IZAYOI_11_107C_ETB, null).accept(apart);
		verify(apart).returnP1ForwardToHand(0);

		GameContext overlap = izayoiCtx(victim, cost3, 2, 1, 1);
		ActionResolver.parse(IZAYOI_11_107C_ETB, null).accept(overlap);
		verify(overlap, never()).returnP1ForwardToHand(anyInt());
	}

	@Test
	void izayoiIsDescribedAsGated() {
		assertEquals("ChooseCharacter / CostLeFieldCount(ReturnToOwnersHand)",
				ActionResolver.fullDescription(IZAYOI_11_107C_ETB, null));
	}

	@Test
	void aCountTheGateRefusesIsUnreadRatherThanUngated() {
		// "Job Ninja or Job Samurai" is a union the gate cannot split: the lazy Job group ends up
		// holding "Ninja or Job Samurai". Refused, it must not fall through to the find()-based
		// return-to-hand branch, which would run the bounce with the cost condition dropped.
		String text = "choose 1 Forward opponent controls. If its cost is equal to or less than "
				+ "the number of Job Ninja or Job Samurai you control, return it to its owner's hand.";
		ForwardTarget victim = fwd(true, 0);
		GameContext ctx = gateCtx(victim, makeForward("Small", "Fire", 1, 3000), 5);

		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx, never()).returnP1ForwardToHand(anyInt());
		assertNull(ActionResolver.matchedFollowupName("If its cost is equal to or less than the "
				+ "number of Job Ninja or Job Samurai you control, return it to its owner's hand.", null));
	}

	// The CPU is told the ceiling before it picks (GameContext.setAiCostCeiling), so it aims the
	// payoff at a card the gate lets through. Field chooses pick as the ability goes on the Stack,
	// through preSelectTargets; Break Zone chooses pick at resolution, inside the gate branch.

	/** The CPU's (P2's) field, as playtested: Edge 17-135S and Izayoi, two Job Ninja. */
	private static MainWindow twoNinjaOnP2() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeJobCard("Edge", "Lightning", "Forward", "Ninja"));
		placeP2Forward(mw, makeJobCard("Izayoi", "Water", "Forward", "Ninja"));
		return mw;
	}

	@Test
	void theCpusIzayoiChoosesAForwardHisNinjaCountCanBounce() {
		MainWindow mw = twoNinjaOnP2();
		CardData ardyn = makeForward("Ardyn", "Lightning", 4, 9000);
		CardData small = makeForward("Small", "Fire", 2, 5000);
		placeP1Forward(mw, ardyn);
		placeP1Forward(mw, small);
		CardData izayoi = mw.p2ForwardCards.get(1);

		// The pick is otherwise a shuffle between the two, so ask often enough that a blind pick
		// would have landed on Ardyn.
		for (int i = 0; i < 20; i++) {
			List<ForwardTarget> picked = ActionResolver.preSelectTargets(
					IZAYOI_11_107C_ETB, izayoi, 0, mw.buildGameContext(false));
			assertEquals(1, picked.size());
			assertSame(small, mw.p1ForwardCards.get(picked.get(0).idx()),
					"cost 4 is over two Ninja, so only the cost-2 Forward can be bounced");
		}
	}

	@Test
	void withNothingInsideTheCeilingTheCpuStillMakesAChoiceItMustMake() {
		// "choose 1" is not "up to 1": the ability still chooses, and the gate then skips it.
		MainWindow mw = twoNinjaOnP2();
		CardData ardyn = makeForward("Ardyn", "Lightning", 4, 9000);
		placeP1Forward(mw, ardyn);

		List<ForwardTarget> picked = ActionResolver.preSelectTargets(
				IZAYOI_11_107C_ETB, mw.p2ForwardCards.get(1), 0, mw.buildGameContext(false));

		assertEquals(1, picked.size());
		assertSame(ardyn, mw.p1ForwardCards.get(picked.get(0).idx()));
	}

	@Test
	void aBreakTheCpuMustAimAtItsOwnForwardsGoesWhereTheGateSkipsIt() {
		// 22-078C Sice's "choose 1 Forward", with nothing across the table: the break lands only on
		// a Forward within her Job Class Zero Cadet count, so the CPU picks one outside it.
		MainWindow mw = new MainWindow();
		CardData sice  = makeJobCard("Sice", "Wind", "Forward", "Class Zero Cadet");   // cost 3
		CardData cheap = makeForward("Cheap", "Fire", 1, 3000);
		placeP2Forward(mw, sice);
		placeP2Forward(mw, cheap);

		List<ForwardTarget> picked = ActionResolver.preSelectTargets("choose 1 Forward. If its cost "
				+ "is equal to or less than the number of Job Class Zero Cadet you control, break it.",
				sice, 0, mw.buildGameContext(false));

		assertEquals(1, picked.size());
		assertSame(sice, mw.p2ForwardCards.get(picked.get(0).idx()),
				"one Cadet admits cost 1; the cheapest own Forward would have been broken");
	}

	@Test
	void theCpuPlaysTheDearestBreakZoneForwardItsBackupsAdmit() {
		Consumer<GameContext> play = ActionResolver.parse("choose 1 Forward in your Break Zone. If "
				+ "its cost is equal to or less than the number of Backups you control, play it onto "
				+ "the field.", null);
		// A blind pick lands on the right card one time in three, so a fresh board each time.
		for (int i = 0; i < 10; i++) {
			MainWindow mw = new MainWindow();
			mw.placeP2CardInFirstBackupSlot(makeJobCard("Scholar", "Earth", "Backup", "Scholar"));
			mw.placeP2CardInFirstBackupSlot(makeJobCard("Sage", "Earth", "Backup", "Sage"));
			CardData one = makeForward("One", "Fire", 1, 3000);
			CardData two = makeForward("Two", "Fire", 2, 5000);
			CardData six = makeForward("Six", "Fire", 6, 9000);
			mw.gameState.getP2BreakZone().addAll(List.of(one, six, two));

			play.accept(mw.buildGameContext(false));

			assertEquals(List.of(two), mw.p2ForwardCards,
					"two Backups admit cost 2, and 2 beats 1");
			assertTrue(mw.gameState.getP2BreakZone().containsAll(List.of(one, six)));
		}
	}


	// ---- Removing yourself from the game, from the Break Zone you are already in ---------------
	//
	// Found in playtesting on 13-138S The Oracle of Light, which logged
	//   [Warning] removeNamedCardFromGame: "The Oracle of Light" not found on field
	// "When [Self] is put from the field into the Break Zone, you may remove [Self] from the game"
	// resolves after the card has arrived in the Break Zone, and the lookup only ever searched the
	// field. Nine cards print that sentence.
	//
	// The warning was the visible half. The damaging half was quieter: effect progress defaults to
	// true and a failed lookup never cleared it, so the "When you do so" payoff was paid out for a
	// cost that had not been met — the Oracle revived a Scion and then stayed in the Break Zone,
	// available to be revived itself later.

	private static final String ORACLE_13_138S_TEXT =
			"When The Oracle of Light is put from the field into the Break Zone, you may remove "
			+ "The Oracle of Light from the game. When you do so, choose 1 Job Scion of the Seventh "
			+ "Dawn in your Break Zone. Play it onto the field dull.";

	@Test
	void aCardRemovesItselfFromTheBreakZoneItIsAlreadyIn() {
		MainWindow mw = new MainWindow();
		CardData oracle = makeAutoAbilityForward("The Oracle of Light", "Light", 5000, ORACLE_13_138S_TEXT);
		mw.gameState.getIdentity().put(oracle, true);
		mw.gameState.getP1BreakZone().add(oracle);

		mw.buildGameContext(true).removeSourceCardFromGame(oracle);

		assertFalse(mw.gameState.getP1BreakZone().contains(oracle), "it leaves the Break Zone");
		assertTrue(mw.gameState.getP1PermanentRfp().contains(oracle), "and arrives in the RFG zone");
	}

	@Test
	void theFieldIsStillSearchedFirst() {
		// The same sentence is printed on cards whose trigger fires while they are standing, so
		// the field has to keep winning when the card is on it.
		MainWindow mw = new MainWindow();
		CardData standing = makeForward("Angeal", "Light", 3, 7000);
		placeP1Forward(mw, standing);

		mw.buildGameContext(true).removeSourceCardFromGame(standing);

		assertFalse(mw.p1ForwardCards.contains(standing));
		assertTrue(mw.gameState.getP1PermanentRfp().contains(standing));
	}

	@Test
	void theRightCopyGoesWhenTwoAreInPlay() {
		// CardData is a record, so a second copy of the same printing is equals() to this one. The
		// removal matches on identity for that reason: a name scan would take whichever copy it
		// met first, which on this board is the wrong one.
		MainWindow mw = new MainWindow();
		CardData older = makeForward("Ultros", "Water", 2, 5000);
		CardData justDied = makeForward("Ultros", "Water", 2, 5000);
		mw.gameState.getIdentity().put(older, true);
		mw.gameState.getIdentity().put(justDied, true);
		mw.gameState.getP1BreakZone().add(older);
		mw.gameState.getP1BreakZone().add(justDied);

		mw.buildGameContext(true).removeSourceCardFromGame(justDied);

		assertSame(older, mw.gameState.getP1BreakZone().get(0), "the earlier copy stays put");
		assertEquals(1, mw.gameState.getP1BreakZone().size());
		assertSame(justDied, mw.gameState.getP1PermanentRfp().get(0));
	}

	@Test
	void aRemovalThatCannotHappenSuppressesThePayoffItPaysFor() {
		// The quiet half of the bug. "You may remove X from the game. When you do so, <payoff>"
		// is a cost and its purchase; a cost that could not be paid must not buy anything. Progress
		// defaults to true, so the not-found path has to clear it explicitly.
		MainWindow mw = new MainWindow();
		CardData absent = makeForward("Nowhere", "Light", 3, 7000);
		mw.gameState.getIdentity().put(absent, true);

		GameContext ctx = mw.buildGameContext(true);
		ctx.resetEffectProgress();
		ctx.removeSourceCardFromGame(absent);

		assertFalse(ctx.effectMadeProgress(), "nothing was removed, so nothing was bought");
	}

	@Test
	void theOracleRemovesItselfWhenItsTriggerResolves() {
		// End to end through the parser, which is where the playtest hit it: the ability is a
		// "you may <cost>. When you do so, <payoff>" sequence and the cost half is what failed.
		MainWindow mw = new MainWindow();
		CardData oracle = makeAutoAbilityForward("The Oracle of Light", "Light", 5000, ORACLE_13_138S_TEXT);
		mw.gameState.getIdentity().put(oracle, true);
		mw.gameState.getP1BreakZone().add(oracle);

		Consumer<GameContext> effect = ActionResolver.parse(
				oracle.autoAbilities().get(0).effectText(), oracle);
		assertNotNull(effect);
		effect.accept(mw.buildGameContext(true));

		assertTrue(mw.gameState.getP1PermanentRfp().contains(oracle),
				"the Oracle used to stay in the Break Zone and log a warning instead");
	}

	// =========================================================================================
	// The CPU aims a dull at an active card and a lone freeze at a dull one
	// (GameContext.setAiTargetStateHint, read off the text by ActionResolver.aiTargetStateOf).
	//
	// Playtested: the CPU's Yazoo 11-040C ("choose 1 Character opponent controls. Dull it.") chose an
	// already-dull Cloud of Darkness beside an active Terra, and the dull did nothing. The pick was a
	// shuffle among the opponent's cards with no regard to their state.
	// =========================================================================================

	private static final String YAZOO_11_040C_ETB = "choose 1 Character opponent controls. Dull it.";

	/** P1's board from the playtest: a dull Cloud of Darkness in slot 0, an active Terra in slot 1. */
	private static MainWindow dullCloudBesideActiveTerra() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Cloud of Darkness", "Ice", 4, 8000));
		placeP1Forward(mw, makeForward("Terra", "Ice", 3, 6000));
		mw.p1ForwardStates.set(0, CardState.DULL);
		mw.p1ForwardStates.set(1, CardState.ACTIVE);
		return mw;
	}

	@Test
	void aDullOrAFreezeIsReadForTheStateItWants() {
		assertEquals(CardState.ACTIVE, ActionResolver.aiTargetStateOf(YAZOO_11_040C_ETB));
		assertEquals(CardState.ACTIVE, ActionResolver.aiTargetStateOf(
				"choose 1 Character opponent controls. Dull it and Freeze it."),
				"Yazoo's break trigger: the dull is the half a dull card would waste");
		assertEquals(CardState.ACTIVE, ActionResolver.aiTargetStateOf("choose up to 2 Forwards. Dull them."));
		assertEquals(CardState.DULL, ActionResolver.aiTargetStateOf(
				"choose 1 Character opponent controls. Freeze it."), "Kadaj 11-027R");
		assertNull(ActionResolver.aiTargetStateOf("choose 1 Forward. Deal it 5000 damage."));
	}

	@Test
	void theCpusYazooDullsTheActiveTerraNotTheDullCloudOfDarkness() {
		MainWindow mw = dullCloudBesideActiveTerra();
		CardData yazoo = makeForward("Yazoo", "Ice", 2, 5000);
		placeP2Forward(mw, yazoo);

		// A blind pick lands on the dull Forward half the time, so ask often enough to catch one.
		for (int i = 0; i < 20; i++) {
			List<ForwardTarget> picked = ActionResolver.preSelectTargets(
					YAZOO_11_040C_ETB, yazoo, 0, mw.buildGameContext(false));
			assertEquals(1, picked.size());
			assertEquals("Terra", mw.p1ForwardCards.get(picked.get(0).idx()).name(),
					"dulling a card already dull does nothing");
		}
	}

	@Test
	void anActiveForwardIsDulledAheadOfAnActiveBackup() {
		// A Character dull reaches Backups too; the Forward is the blocker or attacker it removes.
		MainWindow mw = dullCloudBesideActiveTerra();
		mw.p1BackupCards[0] = makeCostedTraitCard("Sage", "Ice", "Backup", 2, "");
		mw.p1BackupStates[0] = CardState.ACTIVE;
		CardData yazoo = makeForward("Yazoo", "Ice", 2, 5000);
		placeP2Forward(mw, yazoo);

		for (int i = 0; i < 20; i++) {
			List<ForwardTarget> picked = ActionResolver.preSelectTargets(
					YAZOO_11_040C_ETB, yazoo, 0, mw.buildGameContext(false));
			assertEquals(1, picked.size());
			assertEquals(ForwardTarget.CardZone.FORWARD, picked.get(0).zone());
			assertEquals(1, picked.get(0).idx(), "the active Terra");
		}
	}

	@Test
	void aChooseTwoDullWithOneActiveCardStillMakesBothPicks() {
		// Ordered, not narrowed: "choose 2" is not "up to 2", so the dull card is still the second pick.
		MainWindow mw = dullCloudBesideActiveTerra();
		CardData source = makeForward("Source", "Ice", 2, 5000);
		placeP2Forward(mw, source);

		List<ForwardTarget> picked = ActionResolver.preSelectTargets(
				"choose 2 Forwards opponent controls. Dull them.", source, 0, mw.buildGameContext(false));

		assertEquals(2, picked.size());
		assertEquals(1, picked.get(0).idx(), "the active Terra first");
	}

	@Test
	void theCpusLoneFreezeGoesOnTheDullForward() {
		// Kadaj 11-027R: a freeze only costs a dull card its next activation.
		MainWindow mw = dullCloudBesideActiveTerra();
		CardData kadaj = makeForward("Kadaj", "Ice", 3, 7000);
		placeP2Forward(mw, kadaj);

		for (int i = 0; i < 20; i++) {
			List<ForwardTarget> picked = ActionResolver.preSelectTargets(
					"choose 1 Character opponent controls. Freeze it.", kadaj, 0, mw.buildGameContext(false));
			assertEquals(1, picked.size());
			assertEquals("Cloud of Darkness", mw.p1ForwardCards.get(picked.get(0).idx()).name());
		}
	}

	// =========================================================================================
	// Dancer 15-046C, Malboro 24-105R, Chocobo 25-045C and Maquis the Phantasm 17-115R: four
	// abilities the resolver was not reading, for four different reasons.
	//
	// Parsing + board behaviour. Dancer's whole effect sits behind a gate on its own state, which
	// had no parser. Malboro's parting shot strips abilities and power in one sentence, and the
	// parser for each half deliberately refuses the other's. Chocobo's printed text has a typo
	// ("play it to onto the field") that the search pattern's destination list did not admit. And
	// Maquis' offer and payoff are two sentences about one X, which the choose chain's sentence
	// split pulled apart.
	//
	// Balthier 5-156S is here too, but only as a lock: its reveal already resolved correctly.
	// =========================================================================================


	private static final String MALBORO_24_105R_TEXT =
			"When Malboro is put from the field into the Break Zone, until the end of the turn, "
			+ "all the Forwards opponent controls lose all their abilities and 3000 power.";

	private static final String CHOCOBO_25_045C_TEXT =
			"When Chocobo forming a party is put from the field into the Break Zone, you may "
			+ "search for 1 Card Name Chocobo Character of cost 2 or less and play it to onto the field.";

	private static final String MAQUIS_17_115R_TEXT =
			"When Maquis the Phantasm enters the field, choose 1 Job Duelhorn in your Break Zone. "
			+ "You may pay 《X》. If its cost is X, play it onto the field.";

	private static final String BALTHIER_5_156S_TEXT =
			"When Balthier enters the field, reveal the top 5 cards of your deck. Add 1 Job Sky "
			+ "Pirate among them to your hand and return the other cards to the bottom of your "
			+ "deck in any order.";

	// ---- Dancer: an ability gated on the state of the card printing it ------------------------

	@Test
	void dancersGateIsReadAsItsOwnStateRatherThanNotAtAll() {
		CardData dancer = makeAutoAbilityForward("Dancer", "Wind", 7000, DANCER_15_046C_TEXT);
		String text = dancer.autoAbilities().get(0).effectText();
		assertEquals("IfSelfIsStateGate", ActionResolver.matchedPatternName(text, dancer));
		assertEquals("IfSelfIsDull(DealDamageToForwards)",
				ActionResolver.fullDescription(text, dancer),
				"the gate is named and the sweep it guards described inside it");
	}

	@Test
	void dancerSweepsOnlyWhileItIsDull() {
		MainWindow mw = new MainWindow();
		CardData dancer = makeAutoAbilityForward("Dancer", "Wind", 7000, DANCER_15_046C_TEXT);
		placeP2Forward(mw, dancer);
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		placeP1Forward(mw, victim);

		Consumer<GameContext> effect =
				ActionResolver.parse(dancer.autoAbilities().get(0).effectText(), dancer);
		assertNotNull(effect);

		effect.accept(mw.buildGameContext(false));
		assertEquals(0, mw.p1ForwardDamage.get(0), "an active Dancer deals nothing");

		mw.p2ForwardStates.set(0, CardState.DULL);
		effect.accept(mw.buildGameContext(false));
		assertEquals(2000, mw.p1ForwardDamage.get(0), "a dull one sweeps for 2000");
	}

	@Test
	void theSelfStateGateRefusesASentenceAboutSomeoneElsesCard() {
		// "choose 1 Forward. If it is dull, deal it 8000 damage" (10-033L Sephiroth) prints the
		// same words about the card the sentence just chose. Reading it as a self-gate would test
		// the ability's own carrier, so the parser insists the name is the source's.
		CardData other = makeAutoAbilityForward("Someone Else", "Fire", 7000, "");
		assertNull(ActionResolverGate.tryParseIfSelfIsStateGate(
				"If Dancer is dull, deal 2000 damage to all the Forwards opponent controls.",
				other, 0),
				"the gate only speaks for the card that prints it");
		assertNull(ActionResolverGate.tryParseIfSelfIsStateGate(
				"If Dancer is dull, deal 2000 damage to all the Forwards opponent controls.",
				null, 0),
				"and needs a source at all");
	}

	// ---- Malboro: one sentence that strips abilities and power --------------------------------

	@Test
	void malborosPartingShotStripsAbilitiesAndPowerTogether() {
		MainWindow mw = new MainWindow();
		CardData malboro = makeAutoAbilityForward("Malboro", "Water", 0, MALBORO_24_105R_TEXT);
		CardData victim  = makeForward("Victim", "Fire", 3, 7000);
		placeP1Forward(mw, victim);

		AutoAbility bzTrigger = malboro.autoAbilities().stream()
				.filter(fa -> fa.trigger().equals("put into break zone")).findFirst().orElseThrow();
		Consumer<GameContext> effect = ActionResolver.parse(bzTrigger.effectText(), malboro);
		assertNotNull(effect, "the sentence used to match nothing at all");
		effect.accept(mw.buildGameContext(false));

		assertTrue(mw.lostAbilitiesCards.contains(victim), "abilities stripped");
		assertEquals(4000, mw.effectiveP1ForwardPower(0), "and 3000 power gone with them");
	}

	@Test
	void malborosSweepEndsWithTheTurn() {
		MainWindow mw = new MainWindow();
		CardData malboro = makeAutoAbilityForward("Malboro", "Water", 0, MALBORO_24_105R_TEXT);
		CardData victim  = makeForward("Victim", "Fire", 3, 7000);
		placeP1Forward(mw, victim);

		AutoAbility bzTrigger = malboro.autoAbilities().stream()
				.filter(fa -> fa.trigger().equals("put into break zone")).findFirst().orElseThrow();
		ActionResolver.parse(bzTrigger.effectText(), malboro).accept(mw.buildGameContext(false));

		GameContext ctx = mw.buildGameContext(false);
		for (Consumer<GameContext> eot : List.copyOf(mw.endOfTurnEffects)) eot.accept(ctx);

		assertFalse(mw.lostAbilitiesCards.contains(victim), "\"until the end of the turn\"");
		// The power half expires by a different route: it lands in the turn-scoped boost list
		// the turn loop clears at the boundary, which is where every other "until the end of
		// the turn" power effect puts it, rather than on the endOfTurnEffects queue above.
		assertEquals(-3000, mw.p1ForwardPowerBoost.get(0),
				"the sweep is turn-scoped, not permanent");
	}

	// ---- Chocobo: a printed typo in the destination clause ------------------------------------

	@Test
	void chocobosSearchSurvivesItsPrintedTypo() {
		CardData chocobo = makeAutoAbilityForward("Chocobo", "Wind", 3000, CHOCOBO_25_045C_TEXT);
		String text = chocobo.autoAbilities().get(0).effectText();
		assertTrue(text.contains("play it to onto the field"), "the typo is in the printed text");
		assertEquals("SearchDeck", ActionResolver.matchedPatternName(text, chocobo),
				"the stray \"to\" is the whole of what used to make this unreadable");
	}

	@Test
	void theStrayToIsAdmittedOnlyWhereItIsPrinted() {
		// The optional group cannot reach anything else: without the typo the same text has always
		// parsed, and no other destination wording gains a "to".
		assertEquals("SearchDeck", ActionResolver.matchedPatternName(
				"search for 1 Card Name Chocobo Character of cost 2 or less and play it onto the field.",
				null));
	}

	// ---- Maquis: an offer and a payoff that share one X ---------------------------------------

	@Test
	void maquisOfferAndPayoffAreReadAsOneEffect() {
		CardData maquis = makeAutoAbilityForward("Maquis the Phantasm", "Water", 7000, MAQUIS_17_115R_TEXT);
		String text = maquis.autoAbilities().get(0).effectText();
		assertEquals("ChooseCharacter / MayPayXPlayIfCostIsX",
				ActionResolver.fullDescription(text, maquis),
				"split, the offer bought nothing and the play had no X to test");
	}

	@Test
	void maquisPlaysTheChosenDuelhornWhenTheAiPaysItsCost() {
		MainWindow mw = new MainWindow();
		CardData maquis = makeAutoAbilityForward("Maquis the Phantasm", "Water", 7000, MAQUIS_17_115R_TEXT);
		CardData buried = makeJobbedAutoCard("Rune Blade", "Water", "Forward", "Duelhorn", 2, 5000, "");
		mw.gameState.getIdentity().put(buried, false);
		mw.gameState.getP2BreakZone().add(buried);
		// Two active Backups cover the 《2》 the AI is asked for.
		seatP2Backup(mw, 0, makePlainBackup("Bank One", "Water", 1), CardState.ACTIVE);
		seatP2Backup(mw, 1, makePlainBackup("Bank Two", "Water", 1), CardState.ACTIVE);

		ActionResolver.parse(maquis.autoAbilities().get(0).effectText(), maquis)
				.accept(mw.buildGameContext(false));

		assertTrue(mw.p2ForwardCards.contains(buried), "the Duelhorn came back for its own cost");
		assertFalse(mw.gameState.getP2BreakZone().contains(buried));
	}

	@Test
	void maquisLeavesTheDuelhornBuriedWhenTheCostCannotBePaid() {
		MainWindow mw = new MainWindow();
		CardData maquis = makeAutoAbilityForward("Maquis the Phantasm", "Water", 7000, MAQUIS_17_115R_TEXT);
		CardData buried = makeJobbedAutoCard("Rune Blade", "Water", "Forward", "Duelhorn", 2, 5000, "");
		mw.gameState.getIdentity().put(buried, false);
		mw.gameState.getP2BreakZone().add(buried);
		// No Backups, so 《2》 is unaffordable and the offer is never made.

		ActionResolver.parse(maquis.autoAbilities().get(0).effectText(), maquis)
				.accept(mw.buildGameContext(false));

		assertTrue(mw.p2ForwardCards.isEmpty(), "nothing is played for free");
		assertTrue(mw.gameState.getP2BreakZone().contains(buried));
	}

	@Test
	void chaosReadsAsTheSameEffectMaquisDoes() {
		CardData chaos = makeJobbedAutoCard("Chaos", "Dark", "Backup", null, 1, 0, CHAOS_11_129H_TEXT);
		assertEquals("ChooseCharacter / MayPayXPlayIfCostIsX",
				ActionResolver.fullDescription(chaosEffect(), chaos),
				"the bridge sentence and \"your field\" are spelling, not a different effect");
	}

	@Test
	void maquisSpellingStillReadsAfterTheWidening() {
		// The widening added optional words; the printing that had none must be untouched by it.
		CardData maquis = makeAutoAbilityForward("Maquis the Phantasm", "Water", 7000, MAQUIS_17_115R_TEXT);
		assertEquals("ChooseCharacter / MayPayXPlayIfCostIsX",
				ActionResolver.fullDescription(maquis.autoAbilities().get(0).effectText(), maquis));
	}

	@Test
	void chaosPlaysTheBuriedForwardWhenTheAiPaysItsCost() {
		MainWindow mw = new MainWindow();
		CardData chaos  = makeJobbedAutoCard("Chaos", "Dark", "Backup", null, 1, 0, CHAOS_11_129H_TEXT);
		CardData buried = makeJobbedAutoCard("Garland", "Fire", "Forward", "Knight", 5, 9000, "");
		mw.gameState.getIdentity().put(buried, false);
		mw.gameState.getP2BreakZone().add(buried);
		// Five active Backups cover the 《5》 the AI is asked for.
		for (int i = 0; i < 5; i++)
			seatP2Backup(mw, i, makePlainBackup("Bank " + i, "Fire", 1), CardState.ACTIVE);

		ActionResolver.parse(chaosEffect(), chaos).accept(mw.buildGameContext(false));
		resolveStack(mw);   // the payoff, its own entry on the Stack

		assertTrue(mw.p2ForwardCards.contains(buried), "a cost-5 Forward came back for 5 CP");
		assertFalse(mw.gameState.getP2BreakZone().contains(buried));
	}

	@Test
	void chaosLeavesItBuriedWhenTheCostCannotBePaid() {
		MainWindow mw = new MainWindow();
		CardData chaos  = makeJobbedAutoCard("Chaos", "Dark", "Backup", null, 1, 0, CHAOS_11_129H_TEXT);
		CardData buried = makeJobbedAutoCard("Garland", "Fire", "Forward", "Knight", 5, 9000, "");
		mw.gameState.getIdentity().put(buried, false);
		mw.gameState.getP2BreakZone().add(buried);
		// Four Backups against a cost of 5 — the offer cannot be taken.
		for (int i = 0; i < 4; i++)
			seatP2Backup(mw, i, makePlainBackup("Bank " + i, "Fire", 1), CardState.ACTIVE);

		ActionResolver.parse(chaosEffect(), chaos).accept(mw.buildGameContext(false));

		assertTrue(mw.p2ForwardCards.isEmpty(), "nothing is played for free");
		assertTrue(mw.gameState.getP2BreakZone().contains(buried));
	}

	@Test
	void chaosCannotReachAForwardUnderCostFive() {
		// The "of cost 5 or more" filter belongs to the choose, not to the payment, so a cheap
		// Forward is never offered however much CP is banked.
		MainWindow mw = new MainWindow();
		CardData chaos = makeJobbedAutoCard("Chaos", "Dark", "Backup", null, 1, 0, CHAOS_11_129H_TEXT);
		CardData cheap = makeJobbedAutoCard("Squire", "Dark", "Forward", "Knight", 4, 7000, "");
		mw.gameState.getIdentity().put(cheap, false);
		mw.gameState.getP2BreakZone().add(cheap);
		for (int i = 0; i < 5; i++)
			seatP2Backup(mw, i, makePlainBackup("Bank " + i, "Dark", 1), CardState.ACTIVE);

		ActionResolver.parse(chaosEffect(), chaos).accept(mw.buildGameContext(false));

		assertTrue(mw.p2ForwardCards.isEmpty(), "cost 4 is below the floor the card names");
		assertTrue(mw.gameState.getP2BreakZone().contains(cheap));
	}

	// ---- Balthier: already working, locked so it stays that way -------------------------------

	@Test
	void balthiersRevealTakesTheSkyPirateAndBottomsTheRest() {
		MainWindow mw = new MainWindow();
		CardData pirate = makeJobbedAutoCard("Fran", "Wind", "Forward", "Sky Pirate", 3, 7000, "");
		CardData[] filler = new CardData[4];
		for (int i = 0; i < 4; i++)
			filler[i] = makeJobbedAutoCard("Filler " + i, "Fire", "Forward", "Knight", 2, 5000, "");
		CardData buried = makeJobbedAutoCard("Buried", "Fire", "Forward", "Knight", 2, 5000, "");
		stackP2Deck(mw, filler[0], filler[1], pirate, filler[2], filler[3], buried);
		mw.gameState.getP2Hand().clear();

		CardData balthier = makeAutoAbilityForward("Balthier", "Wind", 7000, BALTHIER_5_156S_TEXT);
		ActionResolver.parse(balthier.autoAbilities().get(0).effectText(), balthier)
				.accept(mw.buildGameContext(false));

		assertEquals(List.of(pirate), mw.gameState.getP2Hand(), "only the Job Sky Pirate is taken");
		assertEquals(1 + 4, mw.gameState.getP2MainDeck().size(),
				"the four passed-over cards join the untouched sixth at the bottom");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty(), "a reveal-to-bottom breaks nothing");
	}

    // =========================================================================================

	// =========================================================================================
	// Heretical Knight Garland 16-066R / Lunafreya 15-125R — a buff that lasts as long as its
	// warden stands
	//
	// "When [Self] enters the field, choose 1 Forward other than [Self] you control. As long as
	// [Self] is on the field, it gains +N power and <Brave | "This Forward cannot be chosen by your
	// opponent's Summons or abilities.">" — the positive twin of Aerith 25-035L's standing silence,
	// and the one duration this engine had no store for: it outlasts the turn, but ends when the
	// granting card leaves rather than when the grantee does.
	//
	// Applied into the ordinary outlasts-the-turn stores, so every reader already honours it, with
	// the delta recorded beside it so the warden's departure can take back exactly what this grant
	// added and nothing a second source contributed.
	//
	// Before this, the sentence reached the chain's plain power-boost branch, which reads "+4000
	// power" with find(): the grant landed as an ordinary until-end-of-turn buff and the quoted
	// clause was dropped entirely.
	// =========================================================================================

	private static final String GARLAND_16_066R_EFFECT =
			"choose 1 Forward other than Heretical Knight Garland you control. As long as "
			+ "Heretical Knight Garland is on the field, it gains +4000 power and Brave.";

	private static final String LUNAFREYA_15_125R_EFFECT =
			"choose 1 Category XV Forward other than Lunafreya you control. As long as Lunafreya "
			+ "is on the field, it gains +2000 power and \"This Forward cannot be chosen by your "
			+ "opponent's Summons or abilities.\"";

	@Test
	void theStandingGrantIsNamedAndNotConfusedWithAnEndOfTurnBoost() {
		CardData garland = makeForward("Heretical Knight Garland", "Earth", 5, 8000);
		assertEquals("ChooseCharacter / GainsWhileSourceOnField",
				ActionResolver.fullDescription(GARLAND_16_066R_EFFECT, garland));
		assertEquals("ChooseCharacter / PowerBoost",
				ActionResolver.fullDescription(
						"Choose 1 Forward. It gains +4000 power until the end of the turn.", garland),
				"the until-end-of-turn wording still reaches its own branch");
	}

	@Test
	void theStandingGrantIsDeclinedWhenTheClauseNamesACardOtherThanTheSource() {
		// The primitive keys the grant to the printing that resolved it, so a sentence naming some
		// other card would be silently rewired to this one.
		CardData tifa = makeForward("Tifa", "Wind", 2, 4000);
		assertNotEquals("GainsWhileSourceOnField",
				ActionResolver.matchedFollowupName(
						"As long as Heretical Knight Garland is on the field, it gains +4000 power and Brave.",
						tifa));
	}

	/** Resolves {@code effect} against a mock, with {@code chosen} as the target it settles on. */
	private static GameContext resolveChoosingOne(String effect, CardData source, ForwardTarget chosen) {
		Consumer<GameContext> fn = ActionResolver.parse(effect, source);
		assertNotNull(fn, "the standing-grant effect should parse");
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(chosen));
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void garlandGrantsPowerAndBraveKeyedToHimself() {
		CardData garland = makeForward("Heretical Knight Garland", "Earth", 5, 8000);
		ForwardTarget t = fwd(true, 1);
		verify(resolveChoosingOne(GARLAND_16_066R_EFFECT, garland, t))
				.boostTargetWhileWardenOnField(t, garland, 4000,
						EnumSet.of(CardData.Trait.BRAVE), false, false);
	}

	@Test
	void lunafreyaGrantsPowerAndTheCannotBeChosenShield() {
		CardData luna = makeForward("Lunafreya", "Light", 3, 7000);
		ForwardTarget t = fwd(true, 1);
		verify(resolveChoosingOne(LUNAFREYA_15_125R_EFFECT, luna, t))
				.boostTargetWhileWardenOnField(t, luna, 2000,
						EnumSet.noneOf(CardData.Trait.class), true, true);
	}

	@Test
	void theGrantSurvivesTheTurnAndEndsWhenTheWardenLeaves() {
		MainWindow mw = new MainWindow();
		CardData ally    = makeForward("Garland", "Earth", 3, 7000);
		CardData garland = makeForward("Heretical Knight Garland", "Earth", 5, 8000);
		placeP1Forward(mw, ally);      // index 0
		placeP1Forward(mw, garland);   // index 1

		mw.buildGameContext(true).boostTargetWhileWardenOnField(
				fwd(true, 0), garland, 4000, EnumSet.of(CardData.Trait.BRAVE), false, false);

		assertEquals(11000, mw.effectiveP1ForwardPower(0), "the grant is live while Garland stands");
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));

		mw.breakP1Forward(1);
		assertEquals(7000, mw.effectiveP1ForwardPower(0), "Garland left, so the power goes with him");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
	}

	@Test
	void lunafreyasShieldIsHonouredUntilSheLeaves() {
		MainWindow mw = new MainWindow();
		CardData ally = makeForward("Noctis", "Light", 4, 8000);
		CardData luna = makeForward("Lunafreya", "Light", 3, 7000);
		placeP1Forward(mw, ally);   // index 0
		placeP1Forward(mw, luna);   // index 1

		mw.buildGameContext(true).boostTargetWhileWardenOnField(
				fwd(true, 0), luna, 2000, EnumSet.noneOf(CardData.Trait.class), true, true);

		assertTrue(mw.isProtectedFromChoice(ally, true, false, true, null),
				"the opponent's Summons cannot choose it");
		assertTrue(mw.isProtectedFromChoice(ally, true, false, false, null),
				"nor their abilities");
		assertFalse(mw.isProtectedFromChoice(ally, true, true, true, null),
				"the clause names the opponent, so its own controller may still choose it");

		mw.breakP1Forward(1);
		assertFalse(mw.isProtectedFromChoice(ally, true, false, true, null),
				"Lunafreya left, so the shield lifts");
	}

	@Test
	void revokingTakesBackOnlyWhatThisGrantAdded() {
		// The store is shared with the ordinary permanent grants, so the withdrawal has to be a
		// delta rather than a wipe: a Forward already carrying Brave and a boost of its own keeps
		// both when the warden leaves.
		MainWindow mw = new MainWindow();
		CardData ally    = makeForward("Garland", "Earth", 3, 7000);
		CardData garland = makeForward("Heretical Knight Garland", "Earth", 5, 8000);
		placeP1Forward(mw, ally);
		placeP1Forward(mw, garland);

		GameContext ctx = mw.buildGameContext(true);
		ctx.boostTargetPermanently(fwd(true, 0), 1000, EnumSet.of(CardData.Trait.BRAVE));
		ctx.boostTargetWhileWardenOnField(fwd(true, 0), garland, 4000,
				EnumSet.of(CardData.Trait.BRAVE), false, false);
		assertEquals(12000, mw.effectiveP1ForwardPower(0));

		mw.breakP1Forward(1);
		assertEquals(8000, mw.effectiveP1ForwardPower(0), "only Garland's 4000 is taken back");
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE),
				"the Brave it already held permanently is not Garland's to remove");
	}

	@Test
	void theGranteeLeavingDropsTheRecordToo() {
		MainWindow mw = new MainWindow();
		CardData ally    = makeForward("Garland", "Earth", 3, 7000);
		CardData garland = makeForward("Heretical Knight Garland", "Earth", 5, 8000);
		placeP1Forward(mw, ally);
		placeP1Forward(mw, garland);

		mw.buildGameContext(true).boostTargetWhileWardenOnField(
				fwd(true, 0), garland, 4000, EnumSet.of(CardData.Trait.BRAVE), false, false);
		mw.breakP1Forward(0);
		assertTrue(mw.wardenHeldGrants.isEmpty(),
				"the grantee took every granted thing with it, so nothing is left to withdraw");
	}

    // =========================================================================================

	// =========================================================================================
	// Thief 24-043C — a quoted "cannot be blocked" grant behind a board condition
	//
	// "When Thief enters the field, choose 1 Forward. If you control 4 or more Wind Backups, it
	// gains "This Forward cannot be blocked." until the end of the turn."
	//
	// The gate itself was already read; what it had no answer for was the action behind it, so the
	// whole followup fell through to the chain's "not yet implemented" warning and the Forward was
	// chosen for nothing. Reading the grant in parseTargetAction is what puts it behind the gate
	// rather than in a branch of its own — a branch would scan with find() and grant the immunity
	// however few Wind Backups were out.
	// =========================================================================================

	private static final String THIEF_24_043C_EFFECT =
			"choose 1 Forward. If you control 4 or more Wind Backups, it gains "
			+ "\"This Forward cannot be blocked.\" until the end of the turn.";

	/** Resolves Thief's enters-the-field effect with {@code windBackups} Wind Backups controlled. */
	private static GameContext resolveThief(ForwardTarget chosen, int windBackups) {
		Consumer<GameContext> fn = ActionResolver.parse(
				THIEF_24_043C_EFFECT, makeForward("Thief", "Wind", 2, 0));
		assertNotNull(fn, "Thief's conditional grant should parse");
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(chosen));
		when(ctx.selfFieldCount(eq("Wind"), anyBoolean(), anyBoolean(), anyBoolean())).thenReturn(windBackups);
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void thiefsGrantIsNamedRatherThanReportedUnhandled() {
		assertEquals("ChooseCharacter / IfSelfControlsNElementTypeAction",
				ActionResolver.fullDescription(THIEF_24_043C_EFFECT, makeForward("Thief", "Wind", 2, 0)));
	}

	@Test
	void thiefGrantsTheImmunityWithFourWindBackups() {
		verify(resolveThief(fwd(true, 0), 4)).setP1ForwardCannotBeBlocked(0);
	}

	@Test
	void thiefGrantsNothingWithFewerThanFourWindBackups() {
		verify(resolveThief(fwd(true, 0), 3), never()).setP1ForwardCannotBeBlocked(anyInt());
	}

	@Test
	void thiefsGrantReachesTheOpponentsSideToo() {
		// "Choose 1 Forward" names no controller, so the chosen Forward can be either player's.
		verify(resolveThief(fwd(false, 2), 4)).setP2ForwardCannotBeBlocked(2);
	}

    // =========================================================================================

	// =========================================================================================
	// Lehko Habhoka 27-053C — a look sized by the board rather than by a printed number
	//
	// "When Lehko Habhoka enters the field, look at the same number of cards from the top of your
	// deck as the Backups you control. Add 1 card among them to your hand and return the other
	// cards to the bottom of your deck in any order."
	//
	// The count is read when the effect resolves, not when the text is parsed, which is what makes
	// Lehko Habhoka part of its own total: it is a Backup, and its enters-the-field trigger
	// resolves with it already seated.
	// =========================================================================================

	private static final String LEHKO_27_053C_EFFECT =
			"look at the same number of cards from the top of your deck as the Backups you control. "
			+ "Add 1 card among them to your hand and return the other cards to the bottom of your "
			+ "deck in any order.";

	/** Resolves Lehko Habhoka's effect with {@code backups} Backups on the controller's field. */
	private static GameContext resolveLehko(int backups) {
		Consumer<GameContext> fn = ActionResolver.parse(
				LEHKO_27_053C_EFFECT, makeForward("Lehko Habhoka", "Wind", 2, 0));
		assertNotNull(fn, "Lehko Habhoka's board-scaled look should parse");
		GameContext ctx = mock(GameContext.class);
		when(ctx.countSelfFieldCards(false, true, false, null, null, null, null)).thenReturn(backups);
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void lehkoLooksAtOneCardPerBackupAndTakesOne() {
		ArgumentCaptor<LookConfig> cfg = ArgumentCaptor.forClass(LookConfig.class);
		verify(resolveLehko(3)).lookAtTopDeck(cfg.capture());
		assertEquals(3, cfg.getValue().count());
		assertEquals(LookConfig.LookAction.ADD_TO_HAND_REST_BOTTOM, cfg.getValue().action());
		assertFalse(cfg.getValue().reveal(), "\"look at\" keeps the cards private to its controller");
		assertNull(cfg.getValue().handFilterLabel(), "any of the cards seen may be taken");
	}

	@Test
	void lehkoLooksAtNothingWithNoBackups() {
		// Reached only if every Backup left between the trigger and its resolution, Lehko Habhoka
		// included: a look of 0 cards is not a look at the top card.
		verify(resolveLehko(0), never()).lookAtTopDeck(any());
	}

	@Test
	void lehkosLookIsNamedForItsOwnPattern() {
		assertEquals("LookSelfFieldScaleAddToHandRestBottom",
				ActionResolver.fullDescription(
						LEHKO_27_053C_EFFECT, makeForward("Lehko Habhoka", "Wind", 2, 0)));
	}

	// =========================================================================================
	// Maria 17-128L, Stiltzkin 13-043C, Cutter 25-057R and Samurai 16-009C — four
	// enters-the-field abilities, three of which nothing claimed.
	//
	// Each failed for its own reason, and the fourth is here because it did not fail. The report
	// that listed these four reads a card's extracted auto-abilities, and 16-009C's ability is an
	// action ability whose *followup* carries a "When it enters the field" clause. The extractor
	// lifts that clause out as a trigger of its own with the subject "it", which matches no card
	// name and so fires nowhere; the real ability resolves through the action, condition and all.
	// The last two tests say so, so that entry does not get wired a second time.
	// =========================================================================================

	private static final String MARIA_17_128L =
			"When Maria enters the field, choose up to 1 Backup you control. Activate it. "
			+ "It loses all its abilities and also becomes a Forward with 8000 power. "
			+ "(This effect does not end at the end of the turn.)";

	private static final String STILTZKIN_13_043C =
			"When Stiltzkin enters the field, you may search for 1 Forward of cost 1 or "
			+ "Monster of cost 1 and add it to your hand.";

	/** The Re-069C reprint of the same card, which states the shared cost once. */
	private static final String STILTZKIN_RE_069C =
			"When Stiltzkin enters the field, you may search for 1 Forward or Monster of cost 1 "
			+ "and add it to your hand.";

	private static final String CUTTER_25_057R =
			"When Cutter enters the field, you may pay 《X》《X》. When you do so, "
			+ "choose X dull Forwards. Break them.";

	private static String firstAutoEffect(String cardText) {
		return CardData.parseAutoAbilities(cardText).get(0).effectText();
	}

	// ---- Maria: the promotion ---------------------------------------------------------------

	/** Resolves Maria's trigger against a mocked selection that hands back {@code picks}. */
	private static GameContext resolveMaria(List<ForwardTarget> picks) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(picks));
		Consumer<GameContext> fn = ActionResolver.parse(firstAutoEffect(MARIA_17_128L), null);
		assertNotNull(fn, "Maria's three-part promotion should parse");
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void mariaActivatesSilencesAndPromotesTheChosenBackup() {
		ForwardTarget bkp = new ForwardTarget(true, 2, ForwardTarget.CardZone.BACKUP);
		GameContext ctx = resolveMaria(List.of(bkp));

		verify(ctx).activateTarget(bkp);
		verify(ctx).targetLoseAllAbilitiesPermanently(bkp);
		verify(ctx).makeTargetForwardPermanently(bkp, 8000);
	}

	@Test
	void mariasPromotionIsNotTheUntilEndOfTurnKind() {
		// Both clauses have an end-of-turn sibling that reads the same words; the reminder in
		// brackets is the whole difference between them.
		ForwardTarget bkp = new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP);
		GameContext ctx = resolveMaria(List.of(bkp));

		verify(ctx, never()).targetLoseAllAbilitiesUntilEndOfTurn(any());
		verify(ctx, never()).makeTargetTemporaryForward(any(), anyInt());
	}

	@Test
	void mariasSelectionIsBackupsSheControlsAndMayTakeNone() {
		GameContext ctx = resolveMaria(List.of());
		// count, upTo, opponentOnly, selfOnly, then the three card-kind flags.
		verify(ctx).selectCharacters(eq(1), eq(true), eq(false), eq(true), any(), any(),
				anyInt(), any(), anyInt(), any(),
				eq(false), eq(true), eq(false),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx, never()).activateTarget(any());
		verify(ctx, never()).makeTargetForwardPermanently(any(), anyInt());
	}

	@Test
	void mariasPromotionIsNamedForItsWholeSentence() {
		assertEquals("ChooseCharacter / ActivateLoseAbilitiesBecomeForwardPermanent",
				ActionResolver.fullDescription(firstAutoEffect(MARIA_17_128L), null),
				"named off the unsplit followup, so the reminder is not left as a dangling \"+ ?\"");
	}

	// ---- Maria: what "does not end at the end of the turn" costs the board -------------------

	private static MainWindow mariaBoard() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		mw.p1BackupCards[0]  = makePlainBackup("Scholar", "Light", 2);
		mw.p1BackupStates[0] = CardState.DULL;
		return mw;
	}

	@Test
	void mariasPromotedBackupSurvivesTheEndOfTurnSweep() {
		MainWindow mw = mariaBoard();
		CardData scholar = mw.p1BackupCards[0];
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP);

		GameContext ctx = mw.buildGameContext(true);
		ctx.makeTargetForwardPermanently(t, 8000);
		ctx.targetLoseAllAbilitiesPermanently(t);
		assertTrue(mw.isP1BackupTemporarilyForward(0));
		assertEquals(8000, mw.p1BackupForwardPower(0));

		mw.clearBackupForwardState();
		for (Consumer<GameContext> e : new ArrayList<>(mw.endOfTurnEffects))
			e.accept(mw.buildGameContext(true));

		assertTrue(mw.isP1BackupTemporarilyForward(0),
				"\"does not end at the end of the turn\" — the sweep holds this promotion back");
		assertEquals(8000, mw.p1BackupForwardPower(0));
		assertTrue(mw.lostAbilitiesCards.contains(scholar), "and so does the silence");
	}

	@Test
	void theUntilEndOfTurnPromotionIsStillSweptAway() {
		// The contrast that gives the test above its meaning: 17-012R Tifa's kind shares the same
		// map, and the exemption set is the only thing telling the two apart.
		MainWindow mw = mariaBoard();
		mw.makeTemporaryForward(mw.p1BackupCards[0], true, 8000);
		assertTrue(mw.isP1BackupTemporarilyForward(0));

		mw.clearBackupForwardState();

		assertFalse(mw.isP1BackupTemporarilyForward(0));
	}

	@Test
	void mariasPromotionEndsWhenTheBackupLeavesTheField() {
		// A continuous effect lives on the copy, not on the card: neither half may follow it back.
		MainWindow mw = mariaBoard();
		CardData scholar = mw.p1BackupCards[0];
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP);

		GameContext ctx = mw.buildGameContext(true);
		ctx.makeTargetForwardPermanently(t, 8000);
		ctx.targetLoseAllAbilitiesPermanently(t);

		mw.clearPermanentGrants(scholar);

		assertFalse(mw.isP1BackupTemporarilyForward(0));
		assertFalse(mw.lostAbilitiesCards.contains(scholar));
	}

	// ---- Stiltzkin: one cost printed twice ---------------------------------------------------

	@Test
	void stiltzkinSearchesForwardsAndMonstersOfCostOne() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(firstAutoEffect(STILTZKIN_13_043C), null);
		assertNotNull(fn, "the repeated per-type cost should not stop the search parsing");
		fn.accept(ctx);

		verify(ctx).searchDeckForCard(true, false, true, false, 1, null,
				null, null, null, null, null, null, "hand", 1, false, null);
	}

	@Test
	void bothStiltzkinPrintingsSearchTheSameWay() {
		// The reprint states the shared cost once. Same card, so the same search.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(firstAutoEffect(STILTZKIN_RE_069C), null).accept(ctx);

		verify(ctx).searchDeckForCard(true, false, true, false, 1, null,
				null, null, null, null, null, null, "hand", 1, false, null);
	}

	@Test
	void twoDifferentPerTypeCostsAreNotCollapsed() {
		// The rewrite folds one cost clause into the type union, which can only be right when the
		// two costs agree. Nothing in the corpus prints them differing; if something ever does, it
		// has to arrive unparsed rather than as a search for the wrong thing.
		assertNull(ActionResolver.parse(
				"search for 1 Forward of cost 2 or Monster of cost 3 and add it to your hand.", null));
	}

	// ---- Cutter: two CP for every Forward ----------------------------------------------------

	@Test
	void cuttersDoubledXCostIsPricedAtTwoCpPerForward() {
		int[] tally = AutoAbilityTriggers.tallyPayRun("《X》《X》");
		assertNotNull(tally);
		assertEquals(0, tally[0], "nothing fixed to pay before X starts");
		assertEquals(2, tally[1], "《X》《X》 is two CP for each 1 of X");

		assertEquals(0, AutoAbilityTriggers.xBoughtBy(1, 0, 2), "1 CP does not reach the first");
		assertEquals(1, AutoAbilityTriggers.xBoughtBy(2, 0, 2));
		assertEquals(1, AutoAbilityTriggers.xBoughtBy(3, 0, 2), "the odd CP is overpayment");
		assertEquals(2, AutoAbilityTriggers.xBoughtBy(4, 0, 2));
	}

	@Test
	void aSingleXTokenStillBuysOneUnitPerCp() {
		// The eight "you may pay 《X》. When you do so, … of cost X" printings, whose X has always
		// been however much was paid.
		int[] tally = AutoAbilityTriggers.tallyPayRun("《X》");
		assertEquals(0, tally[0]);
		assertEquals(1, tally[1]);
		assertEquals(3, AutoAbilityTriggers.xBoughtBy(3, 0, 1));
	}

	@Test
	void aFixedCostRunPassesThePaidAmountThrough() {
		int[] tally = AutoAbilityTriggers.tallyPayRun("《2》");
		assertEquals(2, tally[0]);
		assertEquals(0, tally[1], "no X in the run");
		assertEquals(2, AutoAbilityTriggers.xBoughtBy(2, 2, 0));
	}

	@Test
	void aCrystalCostRunIsDeclined() {
		// 《C》 is not CP the payment dialog charges, and the caller falls back to plain parsing.
		assertNull(AutoAbilityTriggers.tallyPayRun("《C》"));
	}

	@Test
	void cuttersTriggerIsRecognisedAndNamed() {
		CardData cutter = makeForward("Cutter", "Earth", 3, 8000);
		AutoAbility etf = CardData.parseAutoAbilities(CUTTER_25_057R).get(0);
		assertTrue(AutoAbilityTriggers.dispatchedByTriggers(etf, cutter),
				"the payment run is what the triggers dispatch; parse() alone never charges it");
		// Named for the site parse() reaches at X = 1. The Choose chain is read ahead of
		// PayCpWhenDoSo and claims "choose X dull Forwards" on its own, as it does for every
		// "pay 《N》. When you do so, choose …" trigger.
		assertEquals("ChooseCharacter",
				ActionResolver.matchedPatternName(etf.effectText(), cutter));
	}

	@Test
	void cuttersFollowupBreaksAsManyDullForwardsAsXBought() {
		ForwardTarget a = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		ForwardTarget b = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(a, b)));

		Consumer<GameContext> fn = ActionResolver.parse("choose X dull Forwards. Break them.", null, 2);
		assertNotNull(fn, "X is the count here, not a cost");
		fn.accept(ctx);

		verify(ctx).selectCharacters(eq(2), anyBoolean(), anyBoolean(), anyBoolean(),
				eq("dull"), any(), anyInt(), any(), anyInt(), any(),
				eq(true), eq(false), eq(false),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx).breakTarget(a);
		verify(ctx).breakTarget(b);
	}

	@Test
	void nothingPaidForXChoosesNothingRatherThanEveryone() {
		// A count of X with no X behind it is not a choice anyone makes, and must not fall through
		// to a selection of zero — or worse, to a parser that reads the sentence some other way.
		assertNull(ActionResolver.parse("choose X dull Forwards. Break them.", null, 0));
	}

	// ---- Samurai 16-009C: already wired, through its action ability --------------------------

	@Test
	void samuraisPlayFromBreakZoneCarriesItsEntersTheFieldCondition() {
		CardData samurai = makeForward("Samurai", "Fire", 4, 0);
		String effect = CardData.parseActionAbilities(SAMURAI_16_009C).get(0).effectText();
		assertNotNull(ActionResolver.parse(effect, samurai));
		assertEquals("ChooseCharacter / PlayOntoField + IfETF(DealDamageToForwards)",
				ActionResolver.fullDescription(effect, samurai),
				"the play and the condition on what it played are one ability");
	}

	@Test
	void samuraiPrintsNoStandingEntersTheFieldAbility() {
		// The extractor used to lift the followup's "When it enters the field, …" out as a trigger
		// of its own, because the cost marker required the colon to sit against the 《Dull》 token
		// and this one is three clauses past it. The entry was inert — its subject was "it", and
		// the dispatch matches that against a card name — but an inert entry is still an ability
		// reporting parse=false, which is why a coverage report called this card unwired while the
		// card itself worked. Recognising the cost removes the entry rather than the symptom.
		assertTrue(CardData.parseAutoAbilities(SAMURAI_16_009C).isEmpty());
	}

	@Test
	void samuraisConditionalDamageStaysWithTheAbilityThatPlaysTheForward() {
		// Truncation ends the cost at the colon and keeps everything after it, so the trigger
		// sentence stays where it was printed — on the ability that plays the Forward, which is
		// what "it" refers to.
		List<ActionAbility> abilities = CardData.parseActionAbilities(SAMURAI_16_009C);
		assertEquals(1, abilities.size());
		assertTrue(abilities.get(0).effectText().contains("When it enters the field"),
				"the trigger sentence is the ability's, and must not be truncated away with the cost");
	}

	// =========================================================================================
	// Wicked Thunder 28-077R, Lenne 2-142R, Sin 19-106H and White Tiger l'Cie Nimbus 23-035H.
	//
	// Four enters-the-field-or-attacks abilities, each of which failed on a different word its
	// family's pattern had never had to read: a cost clause between "1 Forward" and "they control",
	// an absent Element on a Summon search, a count stated as a rate against damage taken, and a
	// keyword other than Warp after "with".
	//
	// Lenne also needed its trigger fixed before the effect could matter — see the party section
	// below, which is about six cards rather than one.
	// =========================================================================================

	private static final String WICKED_THUNDER_28_077R =
			"When Wicked Thunder enters the field, each player selects 1 Forward of cost 3 or more "
			+ "they control. Break them.";

	private static final String LENNE_2_142R =
			"When Lenne forms a party with Card Name Yuna and attacks, you may search for 1 Summon "
			+ "and cast it without paying the cost. If you do not cast it, put the Summon into the "
			+ "Break Zone. If you cast a Summon of cost 5 or more with this ability, put Lenne into "
			+ "the Break Zone.";

	private static final String SIN_19_106H =
			"When Sin enters the field due to your cast, your opponent selects 1 Forward or Backup "
			+ "they control for every 2 points of damage you have received (select as many as "
			+ "possible). Put them into the Break Zone.";

	private static final String BHUNIVELZE_24_033L =
			"When Bhunivelze enters the field, you may put any number of Forwards and/or Monsters "
			+ "you control into the Break Zone. When you do so, your opponent selects 1 Forward "
			+ "they control for each Character you put into the Break Zone by this effect (select "
			+ "as many as possible). Put them into the Break Zone. Your opponent discards 1 card "
			+ "for each Character you put into the Break Zone by this effect.";

	private static final String NIMBUS_23_035H =
			"When White Tiger l'Cie Nimbus enters the field, you may search for 1 Forward with "
			+ "Brave and add it to your hand.";

	// ---- Wicked Thunder: a threshold on what each side may offer up ---------------------------

	@Test
	void wickedThunderMakesBothPlayersBreakAForwardOfCostThreeOrMore() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(firstAutoEffect(WICKED_THUNDER_28_077R), null);
		assertNotNull(fn, "the cost clause should not stop the each-player break parsing");
		fn.accept(ctx);

		verify(ctx).eachPlayerSelectForwardAndBreak(3, "more", true);
	}

	@Test
	void theUnqualifiedEachPlayerBreakStillPassesNoThreshold() {
		// 9-113H Famfrit's wording, which the same pattern has always claimed. Its selection is
		// unrestricted, and the sentinel is what says so.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(
				"Both players select 1 Forward they control and put it into the Break Zone.", null)
				.accept(ctx);

		verify(ctx).eachPlayerSelectForwardAndBreak(-1, null, false);
	}

	@Test
	void wickedThundersBreakSentenceIsNotReadAsBreakingEverything() {
		// "Break them." on its own is the shape that breaks the whole row. It has to be claimed
		// together with the selection in front of it, or the effect is a board wipe.
		assertEquals("BothPlayersSelectForwardToBreakZone",
				ActionResolver.fullDescription(firstAutoEffect(WICKED_THUNDER_28_077R), null));
	}

	// ---- Wicked Thunder: each side's pool is judged on its own --------------------------------

	private static MainWindow wickedThunderBoard() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		return mw;
	}

	/** Seats {@code cards} as P2 Forwards through the real placement path, so the slots exist. */
	private static void seatP2Forwards(MainWindow mw, List<CardData> cards) {
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, false);
			mw.placeP2CardInForwardZone(c);
		}
	}

	@Test
	void theAiOffersItsCheapestForwardThatClearsTheThreshold() {
		MainWindow mw = wickedThunderBoard();
		seatP2Forwards(mw, List.of(
				makeForward("Cheap",  "Fire", 1, 3000),
				makeForward("Middle", "Fire", 4, 7000),
				makeForward("Costly", "Fire", 7, 9000)));

		ActionResolver.parse(firstAutoEffect(WICKED_THUNDER_28_077R), null)
				.accept(mw.buildGameContext(true));

		// The cheapest Forward on the board is ineligible under "cost 3 or more", so the AI gives
		// up the cheapest one that qualifies — not the cheapest one it owns.
		List<String> left = mw.p2ForwardCards.stream().map(CardData::name).toList();
		assertEquals(List.of("Cheap", "Costly"), left,
				"the AI parted with Middle, its cheapest Forward of cost 3 or more");
	}

	@Test
	void aSideWithNothingOverTheThresholdLosesNothing() {
		MainWindow mw = wickedThunderBoard();
		seatP2Forwards(mw, List.of(
				makeForward("Cheap",   "Fire", 1, 3000),
				makeForward("Cheaper", "Fire", 2, 2000)));

		ActionResolver.parse(firstAutoEffect(WICKED_THUNDER_28_077R), null)
				.accept(mw.buildGameContext(true));

		assertEquals(2, mw.p2ForwardCards.size(),
				"\"of cost 3 or more\" is a filter on the pool, so a board under it offers nothing");
	}

	// ---- Lenne: the Summon search, and what casting a big one costs her ------------------------

	@Test
	void lenneSearchesAnySummonAtAll() {
		GameContext ctx = mock(GameContext.class);
		CardData lenne = makeForward("Lenne", "Water", 3, 7000);
		Consumer<GameContext> fn = ActionResolver.parse(firstAutoEffect(LENNE_2_142R), lenne);
		assertNotNull(fn, "the search names no Element, which is the whole difference from its siblings");
		fn.accept(ctx);

		verify(ctx).searchAndCastSummonFreeFromDeck(-1, null);
	}

	@Test
	void lennePutsHerselfIntoTheBreakZoneForCastingASummonOfCostFiveOrMore() {
		GameContext ctx = mock(GameContext.class);
		CardData lenne = makeForward("Lenne", "Water", 3, 7000);
		when(ctx.searchAndCastSummonFreeFromDeck(anyInt(), any())).thenReturn(5);

		ActionResolver.parse(firstAutoEffect(LENNE_2_142R), lenne).accept(ctx);

		verify(ctx).putSourceIntoBreakZone(lenne);
	}

	@Test
	void lenneSurvivesACheaperSummon() {
		GameContext ctx = mock(GameContext.class);
		CardData lenne = makeForward("Lenne", "Water", 3, 7000);
		when(ctx.searchAndCastSummonFreeFromDeck(anyInt(), any())).thenReturn(4);

		ActionResolver.parse(firstAutoEffect(LENNE_2_142R), lenne).accept(ctx);

		verify(ctx, never()).putSourceIntoBreakZone(any());
	}

	@Test
	void lenneSurvivesWhenTheSummonWasNotCastAtAll() {
		// The search may find nothing, or the player may send the Summon straight to the Break
		// Zone. Neither is "you cast a Summon of cost 5 or more with this ability".
		GameContext ctx = mock(GameContext.class);
		CardData lenne = makeForward("Lenne", "Water", 3, 7000);
		when(ctx.searchAndCastSummonFreeFromDeck(anyInt(), any())).thenReturn(-1);

		ActionResolver.parse(firstAutoEffect(LENNE_2_142R), lenne).accept(ctx);

		verify(ctx, never()).putSourceIntoBreakZone(any());
	}

	@Test
	void theSelfBreakRiderIsDroppedWhenItNamesSomeoneElse() {
		// The rider is only honoured for the card it is printed on. Read off any other name it
		// would break a card the sentence is not about.
		GameContext ctx = mock(GameContext.class);
		CardData notLenne = makeForward("Yuna", "Water", 3, 7000);
		when(ctx.searchAndCastSummonFreeFromDeck(anyInt(), any())).thenReturn(9);

		ActionResolver.parse(firstAutoEffect(LENNE_2_142R), notLenne).accept(ctx);

		verify(ctx).searchAndCastSummonFreeFromDeck(-1, null);
		verify(ctx, never()).putSourceIntoBreakZone(any());
	}

	@Test
	void garnetsCostWordingReachesTheSameParser() {
		// 3-152S prints "with a cost of 2 or less" where its siblings print "of cost 2 or less" —
		// the same clause, and the reason that printing had gone unread.
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"search for 1 Water Summon with a cost of 2 or less and cast it without paying the "
				+ "cost. If you do not cast it, put the Summon into the Break Zone.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).searchAndCastSummonFreeFromDeck(2, "Water");
	}

	// ---- Sin: a count stated as a rate ---------------------------------------------------------

	/** Resolves Sin's trigger against a board where its controller has taken {@code damage}. */
	private static GameContext resolveSin(int damage) {
		GameContext ctx = mock(GameContext.class);
		// selfDamageCount() is a default method on the interface, so a mock intercepts it rather
		// than running its p1/p2 switch — stubbing the halves it would have read does nothing.
		when(ctx.selfDamageCount()).thenReturn(damage);
		when(ctx.opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(), any(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any()))
				.thenReturn(new ArrayList<>());
		Consumer<GameContext> fn = ActionResolver.parse(firstAutoEffect(SIN_19_106H), null);
		assertNotNull(fn, "the rate clause should not stop the opponent-selects parsing");
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void sinTakesOneCharacterForEveryTwoDamageItsControllerHasTaken() {
		verify(resolveSin(6)).opponentSelectsOwnCharacters(eq(3), anyBoolean(), any(), any(),
				any(), anyInt(), any(), eq(true), eq(true), eq(false), any());
	}

	@Test
	void sinRoundsTheRateDown() {
		// 5 damage is two whole units of "every 2", not two and a half.
		verify(resolveSin(5)).opponentSelectsOwnCharacters(eq(2), anyBoolean(), any(), any(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any());
	}

	@Test
	void sinSelectsNothingBelowTheFirstWholeUnit() {
		// A count of 0 is not a selection of 0 — asking for one would put an empty picker in front
		// of the player, and the effect simply does not happen.
		verify(resolveSin(1), never()).opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(), any(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any());
	}

	@Test
	void sinsSelectionTakesAsManyAsTheOpponentHolds() {
		// "(select as many as possible)": the opponent selects min(count, eligible) and chooses
		// only which, so they cannot confirm short of what their board holds.
		verify(resolveSin(6)).opponentSelectsOwnCharacters(anyInt(), eq(false), any(), any(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any());
	}

	@Test
	void sinPutsWhatWasSelectedIntoTheBreakZone() {
		ForwardTarget a = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
		ForwardTarget b = new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP);
		GameContext ctx = mock(GameContext.class);
		when(ctx.selfDamageCount()).thenReturn(4);
		when(ctx.opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(), any(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any()))
				.thenReturn(new ArrayList<>(List.of(a, b)));

		ActionResolver.parse(firstAutoEffect(SIN_19_106H), null).accept(ctx);

		verify(ctx).forceTargetToBreakZone(a);
		verify(ctx).forceTargetToBreakZone(b);
	}

	@Test
	void theSingularPutToBreakZoneFollowupStillReads() {
		// The plural was added for Sin; the ~40 printings that say "it" must not have moved.
		GameContext ctx = mock(GameContext.class);
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(), any(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any()))
				.thenReturn(new ArrayList<>(List.of(t)));

		ActionResolver.parse(
				"Your opponent selects 1 Forward they control. Put it into the Break Zone.", null)
				.accept(ctx);

		verify(ctx).forceTargetToBreakZone(t);
	}

	// ---- Bhunivelze: one count driving three clauses --------------------------------------------

	/** Resolves Bhunivelze's trigger against a sacrifice of {@code put} Characters. */
	private static GameContext resolveBhunivelze(int put, List<ForwardTarget> selected) {
		GameContext ctx = resolvingPayoffsAtOnce(mock(GameContext.class));
		when(ctx.putAnyNumberOfOwnCharactersToBz(anyBoolean(), anyBoolean(), anyBoolean(), any()))
				.thenReturn(put);
		when(ctx.opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(), any(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any()))
				.thenReturn(new ArrayList<>(selected));
		Consumer<GameContext> fn = ActionResolver.parse(firstAutoEffect(BHUNIVELZE_24_033L), null);
		assertNotNull(fn);
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void bhunivelzeIsNotAFlatOpponentDiscard() {
		// The trailing sentence alone is a clean OPPONENT_DISCARD match under find(), and claiming
		// it there dropped the sacrifice, the opponent's Forwards and both "for each" scalings —
		// a board-emptying Legend resolving as "your opponent discards 1 card".
		assertEquals("PutAnyNumberToBzOppSelectsAndDiscards",
				ActionResolver.matchedPatternName(firstAutoEffect(BHUNIVELZE_24_033L), null));
	}

	@Test
	void bhunivelzeOffersForwardsAndMonstersButNotBackups() {
		verify(resolveBhunivelze(2, List.of()))
				.putAnyNumberOfOwnCharactersToBz(eq(true), eq(false), eq(true), any());
	}

	@Test
	void bhunivelzeTakesOneOpponentForwardPerCharacterSacrificed() {
		verify(resolveBhunivelze(3, List.of())).opponentSelectsOwnCharacters(eq(3), anyBoolean(),
				any(), any(), any(), anyInt(), any(), eq(true), eq(false), eq(false), any());
	}

	@Test
	void bhunivelzeDiscardsOneCardPerCharacterSacrificed() {
		verify(resolveBhunivelze(3, List.of())).forceOpponentDiscard(3);
	}

	@Test
	void bhunivelzesSelectionTakesAsManyAsTheOpponentHolds() {
		// "(select as many as possible)" — the opponent selects min(count, Forwards they control):
		// all of them on a short board, and never fewer than they could.
		verify(resolveBhunivelze(4, List.of())).opponentSelectsOwnCharacters(anyInt(), eq(false),
				any(), any(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any());
	}

	@Test
	void bhunivelzePutsWhatTheOpponentSelectedIntoTheBreakZone() {
		ForwardTarget a = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
		ForwardTarget b = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = resolveBhunivelze(2, List.of(a, b));

		verify(ctx).forceTargetToBreakZone(a);
		verify(ctx).forceTargetToBreakZone(b);
	}

	@Test
	void bhunivelzeDoesNothingWhenNothingWasSacrificed() {
		// "When you do so" gates both halves on the sacrifice happening. A count of 0 is also how
		// a controller declines after the trigger's "you may" has already been accepted, and
		// asking the opponent to select 0 Forwards would put an empty picker in front of them.
		GameContext ctx = resolveBhunivelze(0, List.of());

		verify(ctx, never()).opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(), any(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any());
		verify(ctx, never()).forceOpponentDiscard(anyInt());
	}

	// ---- Nimbus: a keyword other than Warp ------------------------------------------------------

	@Test
	void nimbusSearchesForAForwardCarryingBrave() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(firstAutoEffect(NIMBUS_23_035H), null);
		assertNotNull(fn, "\"with Brave\" is the same clause as \"with Warp\", read for a second keyword");
		fn.accept(ctx);

		verify(ctx).searchDeckForCard(true, false, false, false, -1, null,
				null, null, null, null, null, null, "hand", 1, false, CardData.Trait.BRAVE);
	}

	@Test
	void theWarpSearchesStillAskForWarp() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("search for 1 card with Warp and add it to your hand.", null).accept(ctx);

		verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(),
				eq("hand"), eq(1), eq(false), eq(CardData.Trait.WARP));
	}

	@Test
	void aSearchNamingNoKeywordRequiresNone() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("search for 1 Forward and add it to your hand.", null).accept(ctx);

		verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(),
				eq("hand"), eq(1), eq(false), isNull());
	}

	@Test
	void theKeywordFilterReadsTheDeckCardsPrinting() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		CardData brave = makeForwardWithTraits("Brave One", "Ice", 8000, Set.of(CardData.Trait.BRAVE));
		CardData plain = makeForward("Plain One", "Ice", 3, 8000);
		mw.gameState.getP2MainDeck().addAll(List.of(brave, plain));

		// P2's seat is the AI's, which takes the only match without a dialog.
		mw.searchDeckForCard(false, true, false, false, false, -1, null,
				null, null, null, null, null, null, "hand", 1, false, CardData.Trait.BRAVE);

		assertEquals(List.of("Brave One"),
				mw.gameState.getP2Hand().stream().map(CardData::name).toList(),
				"only the printing that carries the keyword is a match");
	}

	// =========================================================================================
	// "When <Self> forms a party with <partner> and attacks" — six cards that fired on any party.
	//
	// AUTO_ABILITY_PATTERN's subject group runs up to the trigger word, so for these printings it
	// swallowed the whole party clause: "Lenne forms a party with Card Name Yuna and". That subject
	// contains the word "party", which is exactly what marks a subject as *being* the party rather
	// than naming a member of one, so the filter extraction skipped it and every one of the six
	// recorded no requirement at all — partner absent, carrier at home, the trigger fired anyway.
	// =========================================================================================

	private static AutoAbility partyTriggerOf(String cardText) {
		return CardData.parseAutoAbilities(cardText).stream()
				.filter(fa -> fa.trigger().equals("party attacks"))
				.findFirst().orElseThrow();
	}

	@Test
	void theCarrierAndItsPartnerAreBothRequired() {
		AutoAbility fa = partyTriggerOf(LENNE_2_142R);
		assertEquals("Lenne", fa.triggerCard(),
				"the subject reverts to the carrier, so the trigger reads like every other one");
		assertEquals(List.of("Lenne", "Yuna"), fa.partyCardNames());
	}

	@Test
	void twoPartnersAreAConjunctionNotAChoice() {
		// 12-044R Shikaree X wants Y *and* Z on the attack, which is why the filter is a list.
		AutoAbility fa = partyTriggerOf(
				"When Shikaree X forms a party with Card Name Shikaree Y and Card Name Shikaree Z "
				+ "and attacks, Shikaree X deals your opponent 3 points of damage.");
		assertEquals(List.of("Shikaree X", "Shikaree Y", "Shikaree Z"), fa.partyCardNames());
	}

	@Test
	void aCategoryPartnerBecomesACountFilterRatherThanAName() {
		// 20-034R Terra's partner is named by category, which is what partyMinCount counts.
		AutoAbility fa = partyTriggerOf(
				"When Terra forms a party with a Category VI Forward and attacks, you may cast 1 "
				+ "Summon of cost 4 or less from your hand without paying the cost.");
		assertEquals("Terra", fa.triggerCard());
		assertEquals(List.of("Terra"), fa.partyCardNames());
		assertEquals("VI", fa.partyCategory());
		assertEquals(1, fa.partyMinCount());
	}

	@Test
	void thePlainNamedPartySubjectIsUnchanged() {
		// "When a Card Name Chocobo you control forms a party and attacks" (9-050C) names a member
		// of the party rather than the carrier, and goes through the branch it always did.
		AutoAbility fa = partyTriggerOf(
				"When a Card Name Chocobo you control forms a party and attacks, draw 1 card.");
		assertEquals(List.of("Chocobo"), fa.partyCardNames());
	}

	@Test
	void everyNameOnTheListMustBeInTheParty() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		CardData lenne = makeForward("Lenne", "Water", 3, 7000, List.of());
		CardData yuna  = makeForward("Yuna",  "Water", 4, 7000, List.of());
		CardData other = makeForward("Rikku", "Water", 2, 5000, List.of());
		AutoAbility fa = partyTriggerOf(LENNE_2_142R);

		assertTrue(mw.autoAbilityTriggers.partyAttackMatchesFilter(fa, List.of(lenne, yuna)),
				"the carrier and the named partner are both attacking");
		assertFalse(mw.autoAbilityTriggers.partyAttackMatchesFilter(fa, List.of(lenne, other)),
				"the partner the ability names is not in the party");
		assertFalse(mw.autoAbilityTriggers.partyAttackMatchesFilter(fa, List.of(yuna, other)),
				"a carrier sitting at home did not form the party its ability describes");
	}

	private static final String SHIKAREE_X_PARTY =
			"When Shikaree X forms a party with Card Name Shikaree Y and Card Name Shikaree Z "
			+ "and attacks, Shikaree X deals your opponent 3 points of damage.";

	/** Declares an attack the way both seats do: each attacker's own triggers, then the party's. */
	private static void declareAttack(MainWindow mw, List<CardData> attackers) {
		for (CardData a : attackers) mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(a, true);
		if (attackers.size() > 1) mw.autoAbilityTriggers.triggerAutoAbilitiesForPartyAttack(true, attackers);
	}

	@Test
	void aPartyTriggerFiresOnceForItsParty() {
		// The per-attacker walk matched "party attacks" on the word "attack" and fired it a second
		// time, unfiltered: X, Y and Z attacking together dealt 3 twice.
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		for (int i = 0; i < 10; i++) mw.gameState.getP2MainDeck().add(makeForward("Deck", "Wind", 1, 1000));
		CardData x = makeAutoAbilityForward("Shikaree X", "Wind", 7000, SHIKAREE_X_PARTY);
		CardData y = makeForward("Shikaree Y", "Wind", 2, 7000);
		CardData z = makeForward("Shikaree Z", "Wind", 2, 7000);
		for (CardData c : List.of(x, y, z)) mw.placeCardInForwardZone(c);

		declareAttack(mw, List.of(x, y, z));

		assertEquals(3, mw.gameState.getP2DamageZone().size(), "3 points, once");
	}

	@Test
	void aPartyTriggerDoesNotFireOnASoloAttack() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		for (int i = 0; i < 10; i++) mw.gameState.getP2MainDeck().add(makeForward("Deck", "Wind", 1, 1000));
		CardData x = makeAutoAbilityForward("Shikaree X", "Wind", 7000, SHIKAREE_X_PARTY);
		mw.placeCardInForwardZone(x);

		declareAttack(mw, List.of(x));

		assertEquals(0, mw.gameState.getP2DamageZone().size(), "no party was formed");
	}

	// =========================================================================================
	// "Your opponent selects N … they control" — some forty printings, resolved as if it read
	// "choose N … opponent controls".
	//
	// Three things were wrong with that, and the card text asks for all three:
	//
	//   * The wrong player decided. Comprehensive rule 11.11.5.1 — "the player specified in the
	//     card text makes the required declaration". The text specifies the opponent, and which of
	//     their own Characters they can best afford to lose is the whole decision.
	//   * "Cannot be chosen" was applied. A select is not a choose — the rules say so in as many
	//     words, once per ability kind (11.3.3, 11.6.5, 11.7.5, 11.8.4, 11.8.9, 11.8.19) — and
	//     every one of those immunities is printed in terms of being *chosen*. Getting past them
	//     is what this wording is for, so honouring them against it read the card backwards.
	//   * The AI could not use any of them. The sweep that acted on the picks filtered to P2's
	//     side alone, so when P2 controlled the effect — its opponent being P1 — the selection was
	//     made and then silently dropped, and forty cards did nothing whatsoever in its hands.
	// =========================================================================================

	private static final String OPP_SELECTS_BREAK =
			"Your opponent selects 1 Forward they control. Put it into the Break Zone.";

	/** A mocked context whose select primitive hands back {@code picks}. */
	private static GameContext opponentSelectsContext(List<ForwardTarget> picks) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(), any(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any()))
				.thenReturn(new ArrayList<>(picks));
		return ctx;
	}

	@Test
	void theOpponentIsTheOneWhoSelects() {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = opponentSelectsContext(List.of(t));

		ActionResolver.parse(OPP_SELECTS_BREAK, null).accept(ctx);

		verify(ctx).opponentSelectsOwnCharacters(eq(1), anyBoolean(), any(), any(),
				any(), anyInt(), any(), eq(true), eq(false), eq(false), any());
		verify(ctx, never()).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void aSelectIsActedOnWhicheverSideOfTheBoardItLandsOn() {
		// The regression that made these forty cards inert for the AI: with P2 controlling the
		// effect its opponent is P1, so the picks come back on P1's side, and a sweep that only
		// ever looked at P2's threw them away.
		ForwardTarget onP1 = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = opponentSelectsContext(List.of(onP1));

		ActionResolver.parse(OPP_SELECTS_BREAK, null).accept(ctx);

		verify(ctx).forceTargetToBreakZone(onP1);
	}

	@Test
	void bothSidesOfASplitSelectionAreActedOn() {
		ForwardTarget onP1 = new ForwardTarget(true,  0, ForwardTarget.CardZone.FORWARD);
		ForwardTarget onP2 = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = opponentSelectsContext(List.of(onP1, onP2));

		ActionResolver.parse(OPP_SELECTS_BREAK, null).accept(ctx);

		verify(ctx).forceTargetToBreakZone(onP1);
		verify(ctx).forceTargetToBreakZone(onP2);
	}

	// ---- The rules distinction, on a real board -----------------------------------------------

	private static CardData shieldedForward(String name, int cost) {
		String text = name + " cannot be chosen by your opponent's abilities.";
		return new CardData(null, name, "Fire", cost, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1, null, null, null, text);
	}

	@Test
	void aSelectGetsPastCannotBeChosen() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		CardData warded = shieldedForward("Warded", 3);
		mw.gameState.getIdentity().put(warded, false);
		mw.placeP2CardInForwardZone(warded);

		// The shield really is in force against a P1 ability — this is the check the choose path
		// consults, and it says no.
		assertTrue(mw.isProtectedFromChoice(warded, false, true, false, null),
				"the Forward is genuinely protected from being chosen by a P1 ability");

		// P1 controls the effect, so the opponent doing the selecting is the AI and the whole
		// thing resolves without a prompt.
		ActionResolver.parse(OPP_SELECTS_BREAK, null).accept(mw.buildGameContext(true));

		assertTrue(mw.p2ForwardCards.isEmpty(),
				"a select is not a choose, so \"cannot be chosen\" does not answer it");
	}

	@Test
	void theAiGivesUpTheCheapestCharacterItCanSpare() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		seatP2Forwards(mw, List.of(
				makeForward("Costly",  "Fire", 7, 9000),
				makeForward("Cheapest", "Fire", 1, 3000),
				makeForward("Middle",  "Fire", 4, 7000)));

		ActionResolver.parse(OPP_SELECTS_BREAK, null).accept(mw.buildGameContext(true));

		assertEquals(List.of("Costly", "Middle"),
				mw.p2ForwardCards.stream().map(CardData::name).toList(),
				"choosing which of your own to lose is a question about what you can spare");
	}

	@Test
	void thePrintedFilterStillNarrowsWhatMayBeSelected() {
		// The filter belongs to the card, not to the immunity machinery: dropping the latter must
		// not drop the former.
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		seatP2Forwards(mw, List.of(makeForward("Cheap", "Fire", 2, 5000)));

		ActionResolver.parse(
				"Your opponent selects 1 Forward of cost 5 or more they control. "
				+ "Put it into the Break Zone.", null)
				.accept(mw.buildGameContext(true));

		assertEquals(1, mw.p2ForwardCards.size(),
				"nothing on their board clears the printed threshold, so nothing is selected");
	}

	@Test
	void aSelectDoesNotFireTheChosenByOpponentTriggers() {
		// Those watchers all read "when [this] is chosen by your opponent's Summon or ability".
		String watchText = "When Watcher is chosen by your opponent's Summons or abilities, draw 1 card.";
		CardData watcher = new CardData(null, "Watcher", "Fire", 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(watchText), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1, null, null, null, watchText);
		assertEquals("chosen by opponent's summon or ability",
				watcher.autoAbilities().get(0).trigger(),
				"the watcher carries the trigger this select must leave alone");

		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		mw.gameState.initializeDeck(List.of(), List.of(
				makeForward("P2 Deck A", "Fire", 2, 5000),
				makeForward("P2 Deck B", "Fire", 2, 5000)));
		mw.gameState.getP2Hand().clear();
		mw.gameState.getIdentity().put(watcher, false);
		mw.placeP2CardInForwardZone(watcher);

		ActionResolver.parse(OPP_SELECTS_BREAK, null).accept(mw.buildGameContext(true));

		assertTrue(mw.p2ForwardCards.isEmpty(), "the select still took it");
		assertTrue(mw.gameState.getP2Hand().isEmpty(),
				"but it was selected, not chosen, so the watcher never fired");
	}

	// =========================================================================================
	// "Choose N …. Put it into the Break Zone." — a followup the choose chain had no reading for.
	//
	// The name chain had an entry for it, so these abilities described themselves as
	// "ChooseCharacter / PutToBreakZone" and looked implemented in every report. The choose chain
	// itself had none: FOLLOWUP_PUT_TO_BREAK_ZONE was referenced in exactly two places, the name
	// chain and tryParseOpponentSelects. So each of these logged a line and stopped, without even
	// offering a selection — 12-107R Lunafreya, 24-100C Cecil, 3-142H Famed Mimic Gogo, 18-127C
	// Lilisette, 17-121H Frimelda's quoted grant, and 18-097R Rinoa.
	//
	// It is the *forced* removal, not a break: "put into the Break Zone" moves the card whatever it
	// says about not being broken, which is what separates it from the Break arm beside it.
	// =========================================================================================

	/** Runs {@code text} against a mock whose selection hands back {@code picks}. */
	private static GameContext resolveChoose(String text, int xValue, List<ForwardTarget> picks) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(picks));
		Consumer<GameContext> fn = ActionResolver.parse(text, null, xValue);
		assertNotNull(fn, text);
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void chooseThenPutIntoTheBreakZoneRemovesWhatWasChosen() {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = resolveChoose("Choose 1 Forward. Put it into the Break Zone.", 0, List.of(t));

		verify(ctx).forceTargetToBreakZone(t);
	}

	@Test
	void itIsAForcedMoveRatherThanABreak() {
		// The distinction is the whole reason the two arms are separate: a Forward that cannot be
		// broken is still put into the Break Zone by this one.
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = resolveChoose("Choose 1 Forward. Put it into the Break Zone.", 0, List.of(t));

		verify(ctx, never()).breakTarget(any());
	}

	@Test
	void lilisettesPrintedFilterReachesTheSelection() {
		// 18-127C, the one printing of this shape that narrows what may be chosen.
		GameContext ctx = resolveChoose(
				"choose 1 Forward of cost 2 or less opponent controls. Put it into the Break Zone.",
				0, List.of());

		verify(ctx).selectCharacters(eq(1), anyBoolean(), eq(true), anyBoolean(), any(), any(),
				eq(2), eq("less"), anyInt(), any(),
				eq(true), eq(false), eq(false),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void bothSidesOfTheBoardAreSweptInDescendingOrder() {
		// Removing a card closes the zone list up, so the higher index has to go first or the
		// second removal lands on the survivor that slid into its place. The controller's side goes
		// first, which is P2's here: the mock's isP1() is false.
		ForwardTarget low    = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		ForwardTarget high   = new ForwardTarget(false, 2, ForwardTarget.CardZone.FORWARD);
		ForwardTarget theirs = new ForwardTarget(true,  1, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = resolveChoose("Choose 3 Forwards. Put them into the Break Zone.", 0,
				List.of(low, theirs, high));

		InOrder order = inOrder(ctx);
		order.verify(ctx).forceTargetToBreakZone(high);
		order.verify(ctx).forceTargetToBreakZone(low);
		order.verify(ctx).forceTargetToBreakZone(theirs);
	}

	// ---- What the anchored followup deliberately leaves alone -----------------------------------

	@Test
	void theDelayedFormIsNotTakenAsAnImmediateRemoval() {
		// 17-109R Cúchulainn: "At the beginning of the next Main Phase 1, put it into the Break
		// Zone." Those are the same words about a later turn, and it stays unimplemented rather
		// than resolving now — which would be worse than not resolving at all.
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = resolveChoose(
				"Choose 1 Forward. At the beginning of the next Main Phase 1, put it into the Break Zone.",
				0, List.of(t));

		verify(ctx, never()).forceTargetToBreakZone(any());
		verify(ctx, never()).breakTarget(any());
	}

	@Test
	void theInsteadFormKeepsItsOwnReading() {
		// 25-089R Cagnazzo: the Break Zone is the alternative branch of a return-to-hand, already
		// read as one. The new arm must not claim it off the trailing sentence.
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = resolveChoose(
				"choose 1 Forward opponent controls. Return it to its owner's hand. "
				+ "If you control a Card Name Golbez, put it into the Break Zone instead.",
				0, List.of(t));

		verify(ctx).returnP2ForwardToHand(0);
	}

	// ---- Rinoa: a chosen card's cost measured in X ----------------------------------------------

	@Test
	void aChooseMayMeasureCostInTheXThatWasPaid() {
		// 18-097R Rinoa, whose blocker was one step earlier than the followup: "of cost X or less"
		// never matched the choose header at all, so the sentence reached no followup to begin with.
		GameContext ctx = resolveChoose(
				"choose 1 Forward of cost X or less. Put it into the Break Zone.", 3, List.of());

		verify(ctx).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				eq(3), eq("less"), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void aCostOfZeroIsStillARealFilter() {
		// Unlike a count of X, which declines at zero because choosing none is not a choice, a cost
		// of 0 names the cost 0 cards and is a filter like any other.
		GameContext ctx = resolveChoose(
				"choose 1 Forward of cost X or less. Put it into the Break Zone.", 0, List.of());

		verify(ctx).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				eq(0), eq("less"), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void rinoasWholeTriggerIsRecognised() {
		AutoAbility etf = CardData.parseAutoAbilities(
				"When Rinoa enters the field, you may pay 《X》. When you do so, "
				+ "choose 1 Forward of cost X or less. Put it into the Break Zone.").get(0);
		assertTrue(AutoAbilityTriggers.dispatchedByTriggers(etf, null),
				"the payment run is what the triggers dispatch, and its sub-effect now resolves");
	}

	// ---- Rinoa: the X a CPU pays (AI payment) ----------------------------------------------------
	//
	// Found in playtesting: the CPU bought one unit of X, as it does for any plain 《X》, paid it with
	// a 2-CP discard, and broke nothing — P1 had no Forward of cost 2 or less. X is now the cost of
	// the dearest opposing Forward the AI can reach, and with none in reach the offer is declined.

	private static final String RINOA_18_097R_ETB = "When Rinoa enters the field, you may pay 《X》. When you do so, "
			+ "choose 1 Forward of cost X or less. Put it into the Break Zone.";

	@Test
	void aCpuRinoaKeepsItsCardWhenNoOpposingForwardIsWithinReach() {
		CardData held  = makeForward("Kurasame", "Ice", 3, 7000);
		CardData rival = makeForward("Rival", "Fire", 5, 8000);
		MainWindow mw = cpuDiscarderArrives("Rinoa", RINOA_18_097R_ETB, List.of(rival), held);

		assertTrue(mw.gameState.getP2Hand().stream().anyMatch(c -> c == held),
				"one card is 2 CP, short of the cost-5 Forward");
		assertTrue(mw.p1ForwardCards.stream().anyMatch(c -> c == rival));
		assertTrue(mw.gameLogText().contains("no opposing card of cost 2 or less to choose"), mw.gameLogText());
	}

	@Test
	void aCpuRinoaPaysTheXItsDearestReachableTargetCosts() {
		CardData cheap = makeForward("Cheap", "Fire", 2, 5000);
		CardData dear  = makeForward("Dear", "Fire", 4, 8000);
		CardData far   = makeForward("Far", "Fire", 7, 10000);
		MainWindow mw = cpuDiscarderArrives("Rinoa", RINOA_18_097R_ETB, List.of(cheap, dear, far),
				makeForward("Held 1", "Ice", 3, 7000), makeForward("Held 2", "Ice", 3, 7000));

		assertTrue(mw.gameLogText().contains("Rinoa — paid 4 CP"), mw.gameLogText());
		assertTrue(mw.p1ForwardCards.stream().noneMatch(c -> c == dear), "the dearest of the 4 CP it can reach");
		assertTrue(mw.p1ForwardCards.stream().anyMatch(c -> c == cheap));
		assertTrue(mw.p1ForwardCards.stream().anyMatch(c -> c == far), "cost 7 is past what two cards pay");
	}

	// ---- The rest of the 《X》 family: deck searches and a Break Zone choice (AI payment) ---------
	//
	// Nine searches (22-004H Angeal, 23-051L Hope, 25-051L Rem, …) and 23-061H Warrior of Light's
	// Break Zone choice had the same one unit of X, which finds a cost-1 card or nothing. The CPU
	// counts its own deck's contents — not their order — as its owner may.

	private static final String ANGEAL_22_004H_ETB = "When Angeal enters the field, you may pay 《X》. When you do so, "
			+ "search for 1 Job SOLDIER Forward of cost X and play it onto the field.";
	private static final String ANGEAL_PAYOFF = "search for 1 Job SOLDIER Forward of cost X and play it onto the field.";

	/** A CPU Angeal entering with {@code deck} as its deck and {@code hand} in its hand. */
	private static MainWindow cpuAngealArrives(List<CardData> deck, CardData... hand) {
		MainWindow mw = new MainWindow();
		stackP2Deck(mw, deck.toArray(CardData[]::new));
		holdP2(mw, hand);
		placeP2Forward(mw, makeTextCard("Angeal", "Earth", "Forward", 4, 8000, "SOLDIER", ANGEAL_22_004H_ETB));
		resolveStack(mw);
		return mw;
	}

	@Test
	void aCpuAngealPaysTheExactCostOfTheDearestSoldierItCanReach() {
		CardData two = soldier("Kunsel", 2), four = soldier("Zack", 4), seven = soldier("Sephiroth", 7);
		MainWindow mw = cpuAngealArrives(List.of(two, four, seven),
				makeForward("Held 1", "Ice", 3, 7000), makeForward("Held 2", "Ice", 3, 7000));

		assertTrue(mw.gameLogText().contains("Angeal — paid 4 CP"), mw.gameLogText());
		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c == four), "X = 4 finds the cost-4 SOLDIER");
		assertTrue(mw.gameState.getP2MainDeck().stream().anyMatch(c -> c == two));
	}

	@Test
	void aCpuAngealKeepsItsCardWhenNoSoldierIsWithinWhatItCanPay() {
		CardData held = makeForward("Held", "Ice", 3, 7000);
		MainWindow mw = cpuAngealArrives(List.of(soldier("Sephiroth", 7)), held);

		assertTrue(mw.gameState.getP2Hand().stream().anyMatch(c -> c == held));
		assertTrue(mw.gameLogText().contains("nothing of cost 2 or less in the deck for it to find"), mw.gameLogText());
	}

	@Test
	void aSearchedCardThatWouldClashByNameIsNotPaidFor() {
		// A second Angeal played onto the field puts both into the Break Zone (the unique-name rule).
		MainWindow mw = new MainWindow();
		CardData angeal = makeTextCard("Angeal", "Earth", "Forward", 4, 8000, "SOLDIER", "");
		placeP2Forward(mw, angeal);
		stackP2Deck(mw, soldier("Kunsel", 2), soldier("Angeal", 4));

		assertEquals(2, mw.autoAbilityTriggers.aiXFor(ANGEAL_PAYOFF, angeal, false, 5));
		assertEquals(-1, mw.autoAbilityTriggers.aiXFor(ANGEAL_PAYOFF, angeal, false, 1));
	}

	@Test
	void aBreakZoneChoiceMeasuredInXIsPaidTheCostOfTheDearestCardThere() {
		// 23-061H Warrior of Light: "choose 1 Job Standard Unit of cost X in your Break Zone. Play it
		// onto the field."
		MainWindow mw = new MainWindow();
		CardData wol = makeForward("Warrior of Light", "Light", 5, 9000);
		for (int cost : new int[]{2, 5, 8}) {
			CardData unit = makeTextCard("Unit " + cost, "Fire", "Forward", cost, 5000, "Standard Unit", "");
			mw.gameState.getIdentity().put(unit, false);
			mw.gameState.getP2BreakZone().add(unit);
		}
		String payoff = "choose 1 Job Standard Unit of cost X in your Break Zone. Play it onto the field.";

		assertEquals(5, mw.autoAbilityTriggers.aiXFor(payoff, wol, false, 6));
		assertEquals(-1, mw.autoAbilityTriggers.aiXFor(payoff, wol, false, 1));
	}

	@Test
	void aPayoffWithNoCardMeasuredInXLeavesTheOneUnitStanding() {
		MainWindow mw = new MainWindow();
		assertNull(mw.autoAbilityTriggers.aiXFor("gain 《C》 for each CP paid as X.", null, false, 4));
	}

	// =========================================================================================
	// Effect wiring — 19-037R Wol, 14-098R Ultimecia, 23-058C Dark Knight and 13-081H Lightning.
	//
	// Four abilities that had no reading at all between them, plus two that had one and got it
	// wrong. Grouped because they share the shape the resolver kept getting caught by: a sentence
	// whose meaning is set by a clause some earlier matcher was happy to stop in front of.
	// =========================================================================================


	/** Resolves an effect against a mock whose field shows {@code distinctElements} Elements. */
	private static GameContext resolveWithDistinctElements(String text, int distinctElements) {
		Consumer<GameContext> fn = ActionResolver.parse(text, null);
		assertNotNull(fn, "effect should parse");
		GameContext ctx = mock(GameContext.class);
		when(ctx.selfDistinctElementCount(anyBoolean(), anyBoolean(), anyBoolean()))
				.thenReturn(distinctElements);
		when(ctx.promptYouMay(any())).thenReturn(true);
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void wolSearchesOnExactlyThreeElements() {
		GameContext ctx = resolveWithDistinctElements(WOL_19_037R_TEXT, 3);
		// The element filter reaches the deck scan as the pseudo-element "Multi-Element", which
		// CardData.containsElement resolves to "prints more than one".
		verify(ctx).searchDeckForCard(eq(true), eq(false), eq(false), eq(false),
				anyInt(), any(), any(), any(), any(), eq("Multi-Element"), any(), any(),
				eq("hand"), eq(1), anyBoolean(), any());
	}

	@Test
	void wolDoesNotSearchOnFourElements() {
		// The whole point of the wording: a fourth Element takes the search away again, where the
		// "N or more" reading this gate used to have would have kept it.
		GameContext ctx = resolveWithDistinctElements(WOL_19_037R_TEXT, 4);
		verify(ctx, never()).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(),
				any(), anyInt(), anyBoolean(), any());
	}

	@Test
	void wolDoesNotSearchOnTwoElements() {
		GameContext ctx = resolveWithDistinctElements(WOL_19_037R_TEXT, 2);
		verify(ctx, never()).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(),
				any(), anyInt(), anyBoolean(), any());
	}

	@Test
	void theOrMoreReadingStillMeansOrMore() {
		// 22-111L Raegen's comparator, which the same pattern now carries alongside Wol's.
		GameContext ctx = resolveWithDistinctElements(
				"if there are 3 or more different Elements among Characters you control, draw 1 card.", 4);
		verify(ctx).drawCards(1);
	}

	// ---- 14-098R Ultimecia: give a Forward, take one of the same cost ---------------------------

	private static final String ULTIMECIA_14_098R_TEXT =
			"select 1 Forward you control. Put it into the Break Zone. When you do so, "
			+ "choose 1 Forward of the same cost as the Forward you put into the Break Zone. "
			+ "You gain control of it.";

	@Test
	void ultimeciaResolvesAsOneExchange() {
		Consumer<GameContext> fn = ActionResolver.parse(ULTIMECIA_14_098R_TEXT, null);
		assertNotNull(fn, "Ultimecia's trigger should parse");
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		verify(ctx).selectOwnForwardToBzThenGainControlOfSameCost();
		// The three sentences are one effect: nothing may run the closing choose on its own, which
		// is what the generic choose chain would have done with it.
		verify(ctx, never()).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(),
				anyBoolean(), any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx, never()).selectControlledTypeAndBreak(anyBoolean(), anyBoolean(), anyBoolean());
	}

	@Test
	void thePlainSelectToBreakZoneKeepsItsOwnReading() {
		// The two-sentence printing this one extends must still take the shorter route.
		Consumer<GameContext> fn = ActionResolver.parse(
				"select 1 Forward you control. Put it into the Break Zone.", null);
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		verify(ctx).selectControlledTypeAndBreak(true, false, false);
		verify(ctx, never()).selectOwnForwardToBzThenGainControlOfSameCost();
	}

	// ---- 23-058C Dark Knight: keywords in front of a damage-scaled boost ------------------------

	private static final String DARK_KNIGHT_TEXT =
			"choose 1 Forward. Until the end of the turn, it gains Brave and +1000 power "
			+ "for each point of damage you have received. If you control 5 or more Backups, "
			+ "until the end of the turn, all the Forwards you control gain Brave and +1000 power "
			+ "for each point of damage you have received instead.";

	/** Resolves Dark Knight with {@code damage} in the user's damage zone and the gate as given. */
	private static GameContext resolveDarkKnight(int damage, boolean fiveBackups) {
		Consumer<GameContext> fn = ActionResolver.parse(DARK_KNIGHT_TEXT, null);
		assertNotNull(fn, "Dark Knight's trigger should parse");
		ForwardTarget chosen = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selfDamageCount()).thenReturn(damage);
		when(ctx.controlConditionMet(any())).thenReturn(fiveBackups);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(chosen)));
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void darkKnightGrantsBothBraveAndTheScaledPower() {
		GameContext ctx = resolveDarkKnight(4, false);
		// Before this, FOLLOWUP_KEYWORD_GRANT_UNTIL claimed the sentence off "it gains Brave" and
		// the power clause behind it was dropped entirely.
		verify(ctx).boostTarget(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
				4000, EnumSet.of(CardData.Trait.BRAVE));
	}

	@Test
	void darkKnightScalesOffTheAbilityUsersOwnDamage() {
		// selfDamageCount, not p1DamageCount: the AI plays this card too.
		GameContext ctx = resolveDarkKnight(0, false);
		verify(ctx).selfDamageCount();
		verify(ctx).boostTarget(any(), eq(0), eq(EnumSet.of(CardData.Trait.BRAVE)));
	}

	@Test
	void darkKnightWithFiveBackupsBoostsTheWholeFieldInstead() {
		GameContext ctx = resolveDarkKnight(3, true);
		verify(ctx).applyMassFieldPowerBoost(eq(3000), eq(true), eq(false), eq(false), eq(true),
				any(), anyInt(), any(), any(), any());
		verify(ctx).applyMassFieldKeywordGrant(eq(EnumSet.of(CardData.Trait.BRAVE)),
				eq(true), eq(false), eq(false), eq(true), any(), anyInt(), any(), any());
		// "instead" — one branch or the other, never both.
		verify(ctx, never()).boostTarget(any(), anyInt(), any());
	}

	@Test
	void darkKnightWithoutFiveBackupsLeavesTheRestOfTheFieldAlone() {
		GameContext ctx = resolveDarkKnight(3, false);
		verify(ctx, never()).applyMassFieldPowerBoost(anyInt(), anyBoolean(), anyBoolean(),
				anyBoolean(), anyBoolean(), any(), anyInt(), any(), any(), any());
	}

	// ---- 13-081H Lightning: one allowance across two zones, given back on the way out -----------

	private static final String LIGHTNING_ETF =
			"choose up to 2 Forwards opponent controls or Forwards in your Break Zone. "
			+ "Remove them from the game.";
	private static final String LIGHTNING_LTF =
			"return each card removed by Lightning's ability to its owner's hand.";

	@Test
	void lightningOffersBothPoolsAsOneChoice() {
		Consumer<GameContext> fn = ActionResolver.parse(LIGHTNING_ETF, null);
		assertNotNull(fn, "Lightning's arrival should parse");
		ForwardTarget onField = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
		ForwardTarget inBz    = new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE);
		GameContext ctx = mock(GameContext.class);
		when(ctx.selectForwardsOppFieldOrOwnBreakZone(anyInt(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(onField, inBz)));
		fn.accept(ctx);

		verify(ctx).selectForwardsOppFieldOrOwnBreakZone(2, true);
		verify(ctx).removeTargetFromGame(onField);
		verify(ctx).removeTargetFromGame(inBz);
		// The zone-switching choose route cannot span both pools, so it must not be the one used.
		verify(ctx, never()).selectCharactersFromBreakZone(anyInt(), anyBoolean(), anyBoolean(),
				anyBoolean(), any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(),
				anyBoolean(), anyBoolean(), any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void lightningRemovesTheHigherIndexFirst() {
		// Two picks in one Break Zone: taking the lower index first would slide the higher one
		// onto a different card.
		Consumer<GameContext> fn = ActionResolver.parse(LIGHTNING_ETF, null);
		assertNotNull(fn);
		ForwardTarget low  = new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE);
		ForwardTarget high = new ForwardTarget(true, 3, ForwardTarget.CardZone.BREAK_ZONE);
		GameContext ctx = mock(GameContext.class);
		when(ctx.selectForwardsOppFieldOrOwnBreakZone(anyInt(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(low, high)));
		fn.accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).removeTargetFromGame(high);
		order.verify(ctx).removeTargetFromGame(low);
	}

	@Test
	void lightningsDepartureGivesBackItsOwnPile() {
		CardData lightning = makeForward("Lightning", "Lightning", 7, 9000);
		Consumer<GameContext> fn = ActionResolver.parse(LIGHTNING_LTF, lightning);
		assertNotNull(fn, "Lightning's departure should parse");
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		verify(ctx).returnCardsRemovedBySourceToOwnersHands(lightning);
		// RETURN_NAMED_TO_OWNERS_HAND used to take the whole description for a card name and hunt
		// the field for a card called "each card removed by Lightning's ability".
		verify(ctx, never()).returnNamedCardToOwnersHand(any());
	}

	@Test
	void aPlainReturnByNameStillGoesTheOldWay() {
		CardData lightning = makeForward("Lightning", "Lightning", 7, 9000);
		Consumer<GameContext> fn = ActionResolver.parse("Return Shantotto to its owner's hand.", lightning);
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		verify(ctx).returnNamedCardToOwnersHand("Shantotto");
		verify(ctx, never()).returnCardsRemovedBySourceToOwnersHands(any());
	}

	@Test
	void anotherCardsRemovedPileIsNotLightningsToGiveBack() {
		// The parser is self-named: a text naming some other card is not this ability.
		CardData other = makeForward("Vincent", "Dark", 4, 7000);
		assertNull(ActionResolverHand.tryParseReturnRemovedBySourceToOwnersHand(LIGHTNING_LTF, other),
				"a pile belonging to a different card is not this parser's to claim");
	}

	// ---- 14-098R Ultimecia on a real board ------------------------------------------------------

	@Test
	void ultimeciaTradesAForwardForOneOfTheSameCost() {
		// Resolved from P2's seat, where the AI answers both halves and no dialog is shown.
		MainWindow mw = new MainWindow();
		CardData give  = makeForward("Give", "Water", 4, 5000);   // P2's own, cost 4
		CardData prize = makeForward("Prize", "Fire", 4, 8000);   // P1's, cost 4 — the same cost
		CardData decoy = makeForward("Decoy", "Ice", 6, 9000);    // P1's, cost 6 — the wrong cost
		mw.gameState.getIdentity().put(give, false);
		mw.placeP2CardInForwardZone(give);
		placeP1Forward(mw, prize);
		placeP1Forward(mw, decoy);

		// Resolved under Ultimecia as the Stack resolves her: "When you do so" puts the take on the
		// Stack as its own ability, with the cost written in and its target chosen as it goes on.
		CardData ultimecia = makeForward("Ultimecia", "Dark", 5, 9000);
		mw.currentAbilitySource = ultimecia;
		mw.currentAbilitySourceIsP1 = false;
		try {
			mw.buildGameContext(false).selectOwnForwardToBzThenGainControlOfSameCost();
		} finally {
			mw.currentAbilitySource = null;
		}
		assertTrue(mw.gameState.getP2BreakZone().contains(give), "the price");
		StackEntry take = mw.gameState.peekStack();
		assertSame(ultimecia, take.source());
		assertEquals("choose 1 Forward of cost 4. You gain control of it.", take.autoAbility().effectText());
		assertEquals(List.of(fwd(true, 0)), take.preSelectedTargets(), "Prize, the one Forward of cost 4");
		resolveStack(mw);

		assertEquals(List.of("Prize"), mw.p2ForwardCards.stream().map(CardData::name).toList(),
				"the Forward given up is gone and the one of matching cost has changed hands");
		assertEquals(List.of("Decoy"), mw.p1ForwardCards.stream().map(CardData::name).toList(),
				"the Forward of a different cost was never eligible");
		assertEquals(List.of("Give"), mw.gameState.getP2BreakZone().stream().map(CardData::name).toList(),
				"and the price was paid into the Break Zone");
	}

	@Test
	void ultimeciaTakesNothingWhenThereIsNothingToGiveUp() {
		MainWindow mw = new MainWindow();
		CardData prize = makeForward("Prize", "Fire", 4, 8000);
		placeP1Forward(mw, prize);

		mw.buildGameContext(false).selectOwnForwardToBzThenGainControlOfSameCost();

		assertEquals(List.of(prize), mw.p1ForwardCards,
				"the whole ability hangs off \"When you do so\" — no put, no prize");
		assertTrue(mw.p2ForwardCards.isEmpty());
	}

	// ---- 13-081H Lightning on a real board -----------------------------------------------------

	@Test
	void lightningTakesFromBothZonesAndGivesItAllBackOnTheWayOut() {
		// Resolved from P2's seat so the AI answers the selection; from there the "opponent
		// controls" half is P1's field and the "your Break Zone" half is P2's.
		MainWindow mw = new MainWindow();
		CardData lightning = makeForward("Lightning", "Lightning", 7, 9000);
		CardData theirs    = makeForward("Theirs", "Ice", 3, 6000);
		CardData buried    = makeForward("Buried", "Wind", 4, 7000);
		mw.gameState.getIdentity().put(lightning, false);
		mw.gameState.getIdentity().put(buried, false);
		mw.placeP2CardInForwardZone(lightning);
		placeP1Forward(mw, theirs);
		mw.gameState.getP2BreakZone().add(buried);

		// The removals are credited to whatever ability is resolving, which is how the departure
		// half finds them again.
		mw.currentAbilitySource = lightning;
		ActionResolver.parse(LIGHTNING_ETF, lightning).accept(mw.buildGameContext(false));

		assertTrue(mw.p1ForwardCards.isEmpty(), "the opponent's Forward was removed from the game");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty(), "and so was the one in the user's Break Zone");
		assertEquals(List.of(theirs), mw.gameState.getP1PermanentRfp());
		assertEquals(List.of(buried), mw.gameState.getP2PermanentRfp());

		ActionResolver.parse(LIGHTNING_LTF, lightning).accept(mw.buildGameContext(false));

		assertEquals(List.of(theirs), mw.gameState.getP1Hand(),
				"each card goes to its own owner, not to whoever played Lightning");
		assertEquals(List.of(buried), mw.gameState.getP2Hand());
		assertTrue(mw.gameState.getP1PermanentRfp().isEmpty());
		assertTrue(mw.gameState.getP2PermanentRfp().isEmpty());
	}

	@Test
	void everyRemovedCardGoesHomeToItsOwnOwner() {
		MainWindow mw = new MainWindow();
		CardData lightning = makeForward("Lightning", "Lightning", 7, 9000);
		CardData mine      = makeForward("Mine", "Fire", 2, 5000);
		CardData theirs    = makeForward("Theirs", "Ice", 3, 6000);
		mw.gameState.getIdentity().put(lightning, true);
		mw.gameState.getIdentity().put(mine, true);
		mw.gameState.getIdentity().put(theirs, false);
		mw.gameState.addToPermanentRfp(mine);
		mw.gameState.addToPermanentRfp(theirs);
		mw.cardsRemovedBySource.put(lightning, new ArrayList<>(List.of(mine, theirs)));

		mw.buildGameContext(true).returnCardsRemovedBySourceToOwnersHands(lightning);

		assertTrue(mw.gameState.getP1Hand().contains(mine), "the user's own card comes back to them");
		assertTrue(mw.gameState.getP2Hand().contains(theirs),
				"the opponent's Forward goes to the opponent, not to whoever played Lightning");
		assertTrue(mw.gameState.getP1PermanentRfp().isEmpty(), "and neither is still removed");
		assertTrue(mw.gameState.getP2PermanentRfp().isEmpty());
		assertFalse(mw.cardsRemovedBySource.containsKey(lightning),
			"the pile is spent — a second departure has nothing left to give back");
	}

	@Test
	void aCardThatLeftTheRemovedZoneIsNotConjuredBack() {
		MainWindow mw = new MainWindow();
		CardData lightning = makeForward("Lightning", "Lightning", 7, 9000);
		CardData gone      = makeForward("Gone", "Fire", 2, 5000);
		mw.gameState.getIdentity().put(lightning, true);
		mw.gameState.getIdentity().put(gone, true);
		// Recorded as removed by Lightning, but something has since taken it out of the RFP zone.
		mw.cardsRemovedBySource.put(lightning, new ArrayList<>(List.of(gone)));

		mw.buildGameContext(true).returnCardsRemovedBySourceToOwnersHands(lightning);

		assertFalse(mw.gameState.getP1Hand().contains(gone),
				"only what is still removed from the game comes home");
	}

	@Test
	void theUnionPoolHoldsOpponentForwardsAndOwnBreakZoneForwards() {
		// Resolved from P2's seat, so the AI branch answers and no dialog is shown. From there the
		// "opponent controls" half is P1's field and the "your Break Zone" half is P2's.
		MainWindow mw = new MainWindow();
		CardData theirs   = makeForward("Theirs", "Ice", 3, 6000);      // P1's field — the opponent's
		CardData ours     = makeForward("Ours", "Fire", 2, 5000);       // P2's field — the user's own
		CardData buried   = makeForward("Buried", "Wind", 4, 7000);     // P2's Break Zone
		mw.gameState.getIdentity().put(theirs, true);
		mw.gameState.getIdentity().put(ours, false);
		mw.gameState.getIdentity().put(buried, false);
		placeP1Forward(mw, theirs);
		mw.placeP2CardInForwardZone(ours);
		mw.gameState.getP2BreakZone().add(buried);

		List<ForwardTarget> picked =
				mw.buildGameContext(false).selectForwardsOppFieldOrOwnBreakZone(2, true);

		assertEquals(2, picked.size(),
				"one allowance of 2 filled from both pools — the user's own Forward is not in either");
		assertTrue(picked.contains(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)),
				"the opponent's field is offered");
		assertTrue(picked.contains(new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE)),
				"and so is the ability user's own Break Zone");
		assertTrue(picked.stream().noneMatch(
					t -> t.zone() == ForwardTarget.CardZone.FORWARD && !t.isP1()),
				"but the user's own field is not — the text says the Forwards opponent controls");
	}

	// =========================================================================================
	// Effect wiring — 13-080C Marach and 23-049C Ninja.
	//
	// Both had a reading that stopped short: each parsed, named itself, and then dropped the
	// clause that says what actually happens. Marach made no selection at all and dealt no
	// damage; Ninja chose a Forward and gave it nothing.
	// =========================================================================================


	@Test
	void marachDamagesEveryForwardTheOpponentDidNotSpare() {
		MainWindow mw = new MainWindow();
		CardData spared = makeForward("Spared", "Lightning", 3, 9000);
		CardData b      = makeForward("B", "Lightning", 3, 9000);
		CardData c      = makeForward("C", "Lightning", 3, 9000);
		for (CardData x : List.of(spared, b, c)) mw.gameState.getIdentity().put(x, false);
		mw.placeP2CardInForwardZone(spared);
		mw.placeP2CardInForwardZone(b);
		mw.placeP2CardInForwardZone(c);

		// Resolved from P1's seat, so the opponent making the selection is the AI at P2, which
		// takes the first of its eligible Forwards.
		ActionResolver.parse(MARACH_TEXT, null).accept(mw.buildGameContext(true));

		assertEquals(0, mw.p2ForwardDamage.get(0), "the Forward the opponent selected is the one spared");
		assertEquals(4000, mw.p2ForwardDamage.get(1), "every other Forward they control takes the damage");
		assertEquals(4000, mw.p2ForwardDamage.get(2));
	}

	@Test
	void marachLeavesTheAbilityUsersOwnForwardsAlone() {
		MainWindow mw = new MainWindow();
		CardData mine   = makeForward("Mine", "Lightning", 3, 9000);
		CardData spared = makeForward("Spared", "Lightning", 3, 9000);
		CardData theirs = makeForward("Theirs", "Lightning", 3, 9000);
		mw.gameState.getIdentity().put(spared, false);
		mw.gameState.getIdentity().put(theirs, false);
		placeP1Forward(mw, mine);
		mw.placeP2CardInForwardZone(spared);
		mw.placeP2CardInForwardZone(theirs);

		ActionResolver.parse(MARACH_TEXT, null).accept(mw.buildGameContext(true));

		assertEquals(0, mw.p1ForwardDamage.get(0),
				"\"all the other Forwards opponent controls\" is one side of the board, not both");
		assertEquals(4000, mw.p2ForwardDamage.get(1));
	}

	@Test
	void marachWithOneOpposingForwardHitsNothing() {
		// The opponent spares their only Forward, so the complement is empty.
		MainWindow mw = new MainWindow();
		CardData only = makeForward("Only", "Lightning", 3, 9000);
		mw.gameState.getIdentity().put(only, false);
		mw.placeP2CardInForwardZone(only);

		ActionResolver.parse(MARACH_TEXT, null).accept(mw.buildGameContext(true));

		assertEquals(0, mw.p2ForwardDamage.get(0));
		assertEquals(1, mw.p2ForwardCards.size(), "and nothing is broken");
	}

	@Test
	void marachMakesTheSelectionRatherThanSkippingIt() {
		// The followup used to fall through to the not-yet-implemented warning, which returned
		// before the opponent was ever asked.
		Consumer<GameContext> fn = ActionResolver.parse(MARACH_TEXT, null);
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		when(ctx.opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(), any(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(), any())).thenReturn(new ArrayList<>());
		fn.accept(ctx);

		verify(ctx).opponentSelectsOwnCharacters(eq(1), anyBoolean(), any(), any(), any(), anyInt(), any(),
				eq(true), eq(false), eq(false), any());
	}

	// ---- 23-049C Ninja: a quoted block restriction, granted to one Forward or to all -----------

	private static final String NINJA_TEXT =
			"choose 1 Forward. It gains \"This Forward cannot be blocked by a Forward of cost 3 or more.\" "
			+ "until the end of the turn. If you control 5 or more Backups, all the Forwards you control "
			+ "gain \"This Forward cannot be blocked by a Forward of cost 3 or more.\" until the end of the "
			+ "turn instead.";
	private static final String NINJA_MASS_CLAUSE =
			"all the Forwards you control gain \"This Forward cannot be blocked by a Forward of cost 3 "
			+ "or more.\" until the end of the turn.";

	@Test
	void ninjaGrantsTheBlockRestrictionToTheChosenForward() {
		Consumer<GameContext> fn = ActionResolver.parse(
				"choose 1 Forward. It gains \"This Forward cannot be blocked by a Forward of cost 3 or more.\" "
				+ "until the end of the turn.", null);
		assertNotNull(fn, "the suffix word order should parse");
		ForwardTarget chosen = new ForwardTarget(true, 2, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(chosen)));
		fn.accept(ctx);

		// Written into the per-Forward this-turn store, the same one a printed "cannot be blocked
		// by a Forward of cost N or more" is read from.
		verify(ctx).setP1ForwardCannotBeBlockedByCost(2, 3, true);
	}

	@Test
	void theSingleQuotedNestingIsTheSameGrant() {
		// 25-041C Thief prints this sentence inside a quoted option, so its double quotes are
		// already spent and the grant is nested in apostrophes.
		Consumer<GameContext> fn = ActionResolver.parse(
				"Choose 1 Forward. It gains 'This Forward cannot be blocked by a Forward of cost 4 or more.' "
				+ "until the end of the turn.", null);
		assertNotNull(fn);
		ForwardTarget chosen = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(chosen)));
		fn.accept(ctx);

		verify(ctx).setP2ForwardCannotBeBlockedByCost(0, 4, true);
	}

	@Test
	void aPermanentQuotedGrantIsNotThisEffect() {
		// The shared pattern makes both "until the end of the turn" positions optional so one
		// regex covers the two printed word orders. A match with neither is a permanent grant,
		// and must not be resolved as a turn-scoped one.
		Matcher m = ActionResolverPatterns.FOLLOWUP_GAINS_QUOTED_ABILITY_UNTIL_EOT.matcher(
				"It gains \"This Forward cannot be blocked by a Forward of cost 3 or more.\"");
		assertTrue(m.find(), "the pattern still matches the sentence");
		assertNull(ActionResolver.quotedGrantUntilEot(m),
				"but the reader declines it, so the grant falls through as unhandled");
	}

	@Test
	void aGrantNamingSomeOtherCardIsNotThisForwards() {
		// 11-051C Tsukinowa's self-named printing of the same sentence belongs to the self-grant
		// path, which resolves it against the card that prints it.
		assertNull(ActionResolver.grantedThisForwardCannotBeBlockedByCost(
				"Tsukinowa cannot be blocked by a Forward of cost 5 or more."),
				"a quotation naming a card is about that card, not about whatever was chosen");
		assertNotNull(ActionResolver.grantedThisForwardCannotBeBlockedByCost(
				"This Forward cannot be blocked by a Forward of cost 5 or more."));
	}

	@Test
	void ninjaWithFiveBackupsCoversTheWholeRowInstead() {
		Consumer<GameContext> fn = ActionResolver.parse(NINJA_TEXT, null);
		assertNotNull(fn, "Ninja's trigger should parse");
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.controlConditionMet(any())).thenReturn(true);
		fn.accept(ctx);

		verify(ctx).grantOwnForwardsCannotBeBlockedByCost(3, true);
		// "instead" — the single-target branch must not also run.
		verify(ctx, never()).setP1ForwardCannotBeBlockedByCost(anyInt(), anyInt(), anyBoolean());
		verify(ctx, never()).setP2ForwardCannotBeBlockedByCost(anyInt(), anyInt(), anyBoolean());
	}

	@Test
	void ninjaWithoutFiveBackupsGrantsToOneForwardOnly() {
		Consumer<GameContext> fn = ActionResolver.parse(NINJA_TEXT, null);
		assertNotNull(fn);
		ForwardTarget chosen = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.controlConditionMet(any())).thenReturn(false);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(chosen)));
		fn.accept(ctx);

		verify(ctx).setP1ForwardCannotBeBlockedByCost(0, 3, true);
		verify(ctx, never()).grantOwnForwardsCannotBeBlockedByCost(anyInt(), anyBoolean());
	}

	// ---- 23-049C Ninja on a real board ---------------------------------------------------------

	@Test
	void theGrantedRestrictionIsHonouredByTheBlockRules() {
		MainWindow mw = new MainWindow();
		CardData runner = makeForward("Runner", "Wind", 2, 5000);
		CardData other  = makeForward("Other", "Wind", 2, 5000);
		placeP1Forward(mw, runner);
		placeP1Forward(mw, other);

		assertFalse(mw.p1AttackerCostFiltersExclude(runner, 5),
				"nothing stops a cost 5 blocker before the grant");

		ActionResolver.parse(NINJA_MASS_CLAUSE, null).accept(mw.buildGameContext(true));

		assertTrue(mw.p1AttackerCostFiltersExclude(runner, 5),
				"a granted restriction is read by the same rule that reads a printed one");
		assertTrue(mw.p1AttackerCostFiltersExclude(other, 5), "and it covers every Forward in the row");
		assertFalse(mw.p1AttackerCostFiltersExclude(runner, 2),
				"a blocker under the threshold is still allowed");
	}

	// =========================================================================================
	// 29-087L Sephiroth — a self-cost reduction conditioned on the removed-from-game zone
	//
	// "If any Card Name Sephiroth you own are removed from the game, the cost required to cast
	// Sephiroth is reduced by 3." The zone it reads is the one the card's own ETF ability feeds
	// ("choose 1 Character you control. Remove it from the game"), so a board that has already
	// played one copy casts the next for 2 instead of 5.
	//
	// Two things separate it from the self-cost conditions already wired. It asks about ownership
	// rather than control — a removed card is in nobody's field — and "if any" is a yes/no: a
	// second removed copy pays no further discount. Both are what the tests below pin down.
	// =========================================================================================

	private static final String SEPHIROTH_29_087L_COST =
			"If any Card Name Sephiroth you own are removed from the game, "
			+ "the cost required to cast Sephiroth is reduced by 3.";

	/** Sephiroth as printed: cost 5, with her self-cost modifier parsed from her text. */
	private static CardData makeSephiroth() {
		return new CardData(null, "Sephiroth", "Lightning", 5, 9000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(SEPHIROTH_29_087L_COST, "Forward"),
				List.of(), List.of(), List.of(), List.of(),
				CardData.parseSelfCostModifiers(SEPHIROTH_29_087L_COST),
				List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, SEPHIROTH_29_087L_COST);
	}

	@Test
	void sephirothRfgConditionParsesAsAFlatNameLookup() {
		List<SelfCostModifier> mods = CardData.parseSelfCostModifiers(SEPHIROTH_29_087L_COST);

		assertEquals(1, mods.size(), "the sentence is one self-cost modifier");
		SelfCostModifier mod = mods.get(0);
		assertEquals(SelfCostModifier.ScalingType.IF_NAME_IN_RFP, mod.scalingType());
		assertEquals("Sephiroth", mod.param1());
		assertEquals(3, mod.amountPerUnit());
		assertFalse(mod.isIncrease());
		assertEquals(0, mod.minCost(), "no \"it cannot become 0\" rider is printed");
	}

	@Test
	void sephirothCostsHerPrintedCostWithNothingRemoved() {
		MainWindow mw = new MainWindow();
		assertEquals(5, mw.effectiveCastCost(makeSephiroth()));
	}

	@Test
	void sephirothCostsThreeLessWithACopyRemovedFromTheGame() {
		MainWindow mw = new MainWindow();
		CardData removed = makeForward("Sephiroth", "Lightning", 5, 9000);
		mw.gameState.getIdentity().put(removed, true);   // owned by P1
		mw.gameState.addToPermanentRfp(removed);

		assertEquals(2, mw.effectiveCastCost(makeSephiroth()));
	}

	@Test
	void aSecondRemovedCopyDiscountsNoFurther() {
		// "If any" is a yes/no, not a count — the distinction from an EACH_NAME_IN_BZ style scale.
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 3; i++) {
			CardData removed = makeForward("Sephiroth", "Lightning", 5, 9000);
			mw.gameState.getIdentity().put(removed, true);
			mw.gameState.addToPermanentRfp(removed);
		}

		assertEquals(2, mw.effectiveCastCost(makeSephiroth()), "still one discount, not three");
	}

	@Test
	void someOtherCardRemovedFromTheGameIsNotSephiroth() {
		MainWindow mw = new MainWindow();
		CardData removed = makeForward("Cloud", "Lightning", 5, 9000);
		mw.gameState.getIdentity().put(removed, true);
		mw.gameState.addToPermanentRfp(removed);

		assertEquals(5, mw.effectiveCastCost(makeSephiroth()));
	}

	@Test
	void aSephirothTheOpponentOwnsDoesNotDiscountYours() {
		// The text says "you own". The removed-from-game zone is split by owner, so reading the
		// wrong half here would hand the discount to whichever player did not pay for it.
		MainWindow mw = new MainWindow();
		CardData removed = makeForward("Sephiroth", "Lightning", 5, 9000);
		mw.gameState.getIdentity().put(removed, false);  // owned by P2
		mw.gameState.addToPermanentRfp(removed);

		assertEquals(5, mw.effectiveCastCost(makeSephiroth()));
	}

	@Test
	void aSephirothInTheBreakZoneIsNotRemovedFromTheGame() {
		// The neighbouring condition (Astrius 24-091L) reads Break Zone *and* RFG together; this
		// one reads RFG alone, and the Break Zone must not stand in for it.
		MainWindow mw = new MainWindow();
		mw.gameState.getP1BreakZone().add(makeForward("Sephiroth", "Lightning", 5, 9000));

		assertEquals(5, mw.effectiveCastCost(makeSephiroth()));
	}

	@Test
	void aWarpedSephirothIsRemovedFromTheGameToo() {
		// Warp removes the card from the game and puts counters on it saying when it comes back —
		// it is in the removed-from-game zone the whole time it is warped. The cost reader used to
		// look only at the permanent half of that zone, so a warped Sephiroth bought no discount.
		//
		// 29-087L itself has no Warp (it prints Haste and First Strike), but 20-097C Sephiroth is
		// "Warp 3 -- 《Lightning》", so a warped Sephiroth is an ordinary board state to arrive at
		// across printings — and "Card Name Sephiroth you own" spans all of them.
		MainWindow mw = new MainWindow();
		CardData warped = makeForward("Sephiroth", "Lightning", 5, 9000);
		mw.gameState.getIdentity().put(warped, true);    // owned by P1
		mw.gameState.addToP1WarpZone(warped, 2);

		assertEquals(2, mw.effectiveCastCost(makeSephiroth()));
	}

	@Test
	void aWarpedSephirothTheOpponentOwnsStillDoesNotDiscountYours() {
		// The Warp half is filed by owner just as the permanent half is, so "you own" has to keep
		// holding once the Warp zone is being read as well.
		MainWindow mw = new MainWindow();
		CardData warped = makeForward("Sephiroth", "Lightning", 5, 9000);
		mw.gameState.getIdentity().put(warped, false);   // owned by P2
		mw.gameState.addToP2WarpZone(warped, 2);

		assertEquals(5, mw.effectiveCastCost(makeSephiroth()));
	}

	@Test
	void aWarpedCopyAndAPermanentlyRemovedOneStillDiscountOnlyOnce() {
		// "If any" stays a yes/no across both halves of the zone.
		MainWindow mw = new MainWindow();
		CardData warped = makeForward("Sephiroth", "Lightning", 5, 9000);
		CardData gone   = makeForward("Sephiroth", "Lightning", 5, 9000);
		mw.gameState.getIdentity().put(warped, true);
		mw.gameState.getIdentity().put(gone, true);
		mw.gameState.addToP1WarpZone(warped, 2);
		mw.gameState.addToPermanentRfp(gone);

		assertEquals(2, mw.effectiveCastCost(makeSephiroth()), "one discount, not two");
	}

	@Test
	void theCombinedRemovedFromGameViewCarriesBothHalves() {
		// The shared accessor the cost reader now goes through, checked directly: both halves,
		// owner-scoped, and the opponent's zone untouched by either.
		MainWindow mw = new MainWindow();
		CardData warped = makeForward("Warped", "Ice", 2, 5000);
		CardData gone   = makeForward("Gone", "Fire", 3, 6000);
		CardData theirs = makeForward("Theirs", "Wind", 4, 7000);
		mw.gameState.getIdentity().put(warped, true);
		mw.gameState.getIdentity().put(gone, true);
		mw.gameState.getIdentity().put(theirs, false);
		mw.gameState.addToP1WarpZone(warped, 3);
		mw.gameState.addToPermanentRfp(gone);
		mw.gameState.addToPermanentRfp(theirs);

		List<CardData> mine = mw.gameState.getP1RemovedFromGame();
		assertEquals(2, mine.size());
		assertTrue(mine.contains(warped), "the warped card is removed from the game");
		assertTrue(mine.contains(gone));
		assertFalse(mine.contains(theirs), "the opponent's removed card is in their half");
		assertEquals(List.of(theirs), mw.gameState.getP2RemovedFromGame());
	}

	@Test
	void takingACardBackOutOfTheZoneStillIgnoresTheWarpZone() {
		// The retrieval effects deliberately did not change with the count readers: lifting a card
		// out of the Warp zone would strand its counters and rob it of the return that is the whole
		// point of having been warped. Only the permanent half is offered.
		MainWindow mw = new MainWindow();
		CardData warped = makeForward("Sephiroth", "Lightning", 5, 9000);
		mw.gameState.getIdentity().put(warped, true);
		mw.gameState.addToP1WarpZone(warped, 2);

		mw.buildGameContext(true).chooseNamedFromOwnRfgToHand("Sephiroth");

		assertFalse(mw.gameState.getP1Hand().contains(warped),
				"a warped card is not retrievable as an ordinary removed-from-game card");
		assertEquals(1, mw.gameState.getP1WarpZone().size(), "and it is still warped");
	}

	// =========================================================================================
	// 9-014L Nael and family — "add up to M among them, rest to the Break Zone"
	//
	// Seven printings share this sentence, and none of them worked. The reveal/add family had a
	// pattern for every "return the other cards to the bottom of your deck" ending and, for the
	// Break-Zone ending, only the two special cases: "add 1 [Element|Category] card" and "add up
	// to M cards other than Card Name X". The plain "add up to M [Category X] [Type]" fell past
	// all of them into parse()'s compound-sentence fallback, which split on the full stop and read
	// "Add up to 2 Forwards among them to your hand" as a request to return a card *named* "up to
	// 2 Forwards among them" — logged in playtesting as
	//   [Warning] returnNamedCardToYourHand: "up to 2 Forwards among them" not found
	// so the cards were revealed and then nothing happened to them.
	// =========================================================================================

	private static final String NAEL_9_014L_ETF =
			"reveal the top 3 cards of your deck. Add up to 2 Forwards among them to your hand "
			+ "and put the rest of the cards into the Break Zone.";
	private static final String ZENOS_14_015R_ETF =
			"reveal the top 5 cards of your deck. Add up to 2 Category XIV Forwards among them to "
			+ "your hand and put the rest of the cards into the Break Zone.";
	private static final String MEIA_19_121H_ETF =
			"reveal the top 5 cards of your deck. Add up to 2 Category MOBIUS cards among them to "
			+ "your hand and put the rest of the cards into the Break Zone.";

	@Test
	void naelRevealAddsUpToTwoForwardsAndBinsTheRest() {
		Consumer<GameContext> fn = ActionResolver.parse(NAEL_9_014L_ETF, null);
		assertNotNull(fn, "Nael's enter-the-field reveal should parse");
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		verify(ctx).revealTopAddUpToMatchingRestBz(3, 2, null, "Forward");
		// The bug: the second sentence used to be claimed as a return-a-named-card.
		verify(ctx, never()).returnNamedCardToYourHand(anyString());
	}

	@Test
	void naelIsAttributedToItsOwnParserRatherThanTheNamedReturn() {
		assertEquals("RevealTopNAddUpToMatchingRestBz",
				ActionResolver.matchedPatternName(NAEL_9_014L_ETF, null),
				"it used to report ReturnNamedToHand, which is what the warning came from");
	}

	@Test
	void aCategoryAndATypeAreBothCarriedThrough() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(ZENOS_14_015R_ETF, null).accept(ctx);
		verify(ctx).revealTopAddUpToMatchingRestBz(5, 2, "XIV", "Forward");
	}

	@Test
	void aCategoryWithoutATypeLeavesTheTypeFilterOpen() {
		// "Category MOBIUS cards" restricts the category and nothing else — a Summon qualifies.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(MEIA_19_121H_ETF, null).accept(ctx);
		verify(ctx).revealTopAddUpToMatchingRestBz(5, 2, "MOBIUS", null);
	}

	@Test
	void theRestToBottomSiblingIsNotClaimedByTheBreakZoneParser() {
		// The two endings are what tell these apart; claiming the wrong one would send the
		// leftovers to the wrong zone silently.
		String toBottom = "reveal the top 5 cards of your deck. Add 2 Forwards among them to your "
				+ "hand and return the other cards to the bottom of your deck in any order.";
		assertNotEquals("RevealTopNAddUpToMatchingRestBz",
				ActionResolver.matchedPatternName(toBottom, null));
	}

	@Test
	void theAiTakesOnlyTheTypeTheRevealNames() {
		// Same eligibility test as the rest-to-bottom arm, so a filter means one thing throughout.
		List<CardData> cards = List.of(
				makeForward("Dear Forward", "Fire", 6, 9000),
				makeSummon("Costly Summon", "Fire", 7, ""),
				makeForward("Cheap Forward", "Fire", 1, 5000));
		DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBz(cards, 2, null, "Forward");

		assertEquals(List.of(0, 2), d.toHand(), "both Forwards, dearest first — never the Summon");
		assertEquals(List.of(1), d.toBreak(), "the Summon is what the Break Zone gets");
		assertTrue(d.toBottom().isEmpty(), "this reveal has no bottom-of-deck destination");
	}

	@Test
	void theAiTakesNothingWhenNothingRevealedQualifies() {
		List<CardData> cards = List.of(
				makeSummon("Summon A", "Fire", 4, ""),
				makeSummon("Summon B", "Fire", 2, ""));
		DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBz(cards, 2, null, "Forward");

		assertTrue(d.toHand().isEmpty(), "a reveal that turns up no Forward adds no Forward");
		assertEquals(List.of(0, 1), d.toBreak(), "and everything revealed still leaves the deck");
	}

	// =========================================================================================
	// Two playtest reports, both about a card that had left the board in one sense but not another
	//
	//   * A Brave attacker held the Attack Phase open after spending its declaration. Brave does
	//     not dull, and hasAttackableForward asked only whether a Forward was ACTIVE, while
	//     isForwardSelectable — what decides if you can actually click one — also asked whether it
	//     had an attack left. The phase kept asking for an attacker that could not be chosen.
	//
	//   * A Backup removed from the game as a cost stayed drawn on the field and never reached the
	//     RFG zone, yet stopped answering for CP. GameState.addToPermanentRfp routed by the owner
	//     map and unboxed a null for a card that map had never heard of, so it threw between
	//     clearing the slot and filing the card — leaving it in neither place.
	// =========================================================================================

	@Test
	void aSpentBraveAttackerNoLongerHoldsTheAttackPhaseOpen() {
		MainWindow mw = new MainWindow();
		CardData brave = makeForwardWithTraits("Brave One", "Fire", 9000,
				Set.of(CardData.Trait.BRAVE, CardData.Trait.HASTE));
		mw.placeCardInForwardZone(brave);
		mw.gameState.getIdentity().put(brave, true);

		assertTrue(mw.hasAttackableForward(), "Haste makes it attackable the turn it lands");

		mw.executeP1Attack(List.of(0));

		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0), "Brave does not dull on attack");
		assertFalse(mw.hasAttackRemaining(brave), "and its one declaration is spent");
		assertFalse(mw.hasAttackableForward(),
				"so the phase has nothing left to offer and must close rather than ask for another");
	}

	@Test
	void anUnspentBraveAttackerStillHoldsThePhaseOpen() {
		// The other side of the same rule: the fix must not close the phase on a Forward that can
		// still declare.
		MainWindow mw = new MainWindow();
		CardData brave = makeForwardWithTraits("Brave One", "Fire", 9000,
				Set.of(CardData.Trait.BRAVE, CardData.Trait.HASTE));
		mw.placeCardInForwardZone(brave);
		mw.gameState.getIdentity().put(brave, true);

		mw.executeP1Attack(List.of(0));
		mw.buildGameContext(true).grantMaxAttacksUntilEndOfTurn(brave, 2);

		assertTrue(mw.hasAttackableForward(),
				"a second declaration is available, so the phase still has an attacker to offer");
	}

	@Test
	void aFieldCardWithNoRecordedOwnerStillLeavesTheFieldWhenRemoved() {
		// Never registered in the owner map — which used to make removing it throw, stranding it.
		MainWindow mw = new MainWindow();
		CardData orphan = makePlainBackup("Red Mage", "Fire", 2);
		mw.p1BackupCards[0] = orphan;

		mw.buildGameContext(true).removeTargetFromGame(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP));

		assertNull(mw.p1BackupCards[0], "the slot it occupied is cleared");
		assertEquals(List.of(orphan), mw.gameState.getP1PermanentRfp(),
				"and it is filed with the side that removed it rather than lost between the two");
	}

	@Test
	void aRecordedOwnerStillBeatsTheSideDoingTheRemoving() {
		// Control changes hands and ownership does not, so a borrowed Backup removed from P1's
		// field belongs in P2's zone. The fallback is only for a card with no owner on record.
		MainWindow mw = new MainWindow();
		CardData borrowed = makePlainBackup("Borrowed Mage", "Fire", 2);
		mw.gameState.getIdentity().put(borrowed, false);
		mw.p1BackupCards[0] = borrowed;

		mw.buildGameContext(true).removeTargetFromGame(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP));

		assertTrue(mw.gameState.getP1PermanentRfp().isEmpty(), "not the controller's zone");
		assertEquals(List.of(borrowed), mw.gameState.getP2PermanentRfp(), "its owner's");
	}

	@Test
	void anUnownedRemovedCardCanStillBeCalledBack() {
		// The lookup half of the same map. A card filed under the fallback has to be findable
		// again, or anything that returns cards from the RFG zone would quietly leave it there.
		MainWindow mw = new MainWindow();
		CardData orphan = makePlainBackup("Red Mage", "Fire", 2);
		mw.p1BackupCards[0] = orphan;
		mw.buildGameContext(true).removeTargetFromGame(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP));

		assertTrue(mw.gameState.removeFromPermanentRfp(orphan), "found where it was filed");
		assertTrue(mw.gameState.getP1PermanentRfp().isEmpty());
	}

	// =========================================================================================
	// Removing a Backup from the game as a cost — Nael 9-014L, reported from playtesting as
	// "targeted Red Mage but it's still visibly on the field, and it isn't showing in the RFP
	// zone ... it's not showing during CP payments and Nael's ability doesn't see an eligible
	// backup."
	//
	// All four halves of that are one bug. refreshP1BackupSlot decides a slot is empty by asking
	// whether its *url* is null, not its card; removeTargetFromGame cleared only the card, so the
	// row stopped answering for CP and for targeting while the slot happily redrew the departed
	// card from the image cache. And the RFG label is painted from the zone list by
	// refreshWarpZoneUI, which the Backup and Monster branches never called.
	// =========================================================================================

	@Test
	void aBackupRemovedFromTheGameLeavesNothingBehindInItsSlot() {
		MainWindow mw = new MainWindow();
		CardData redMage = makePlainBackup("Red Mage", "Fire", 2);
		mw.gameState.getIdentity().put(redMage, true);
		mw.p1BackupCards[0] = redMage;
		mw.p1BackupUrls[0]  = "http://example.invalid/red-mage.jpg";

		mw.buildGameContext(true).removeTargetFromGame(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP));

		assertNull(mw.p1BackupCards[0], "gone from the row every rule reads");
		assertNull(mw.p1BackupUrls[0],
				"and from the url the slot repaints itself from — a stale url redrew the card "
				+ "that had just been removed from the game");
		assertEquals(List.of(redMage), mw.gameState.getP1PermanentRfp(), "and it is out of the game");
	}

	@Test
	void theSlotDoesNotCarryAFrozenFlagOverToTheNextBackup() {
		// p1BackupFrozen is indexed by slot, not by card, so leaving it set tints whatever lands
		// in that slot next. The break path clears it; this one used not to.
		MainWindow mw = new MainWindow();
		CardData frozen = makePlainBackup("Frozen Mage", "Fire", 2);
		mw.gameState.getIdentity().put(frozen, true);
		mw.p1BackupCards[0]  = frozen;
		mw.p1BackupUrls[0]   = "http://example.invalid/frozen.jpg";
		mw.p1BackupFrozen[0] = true;

		mw.buildGameContext(true).removeTargetFromGame(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP));

		assertFalse(mw.p1BackupFrozen[0], "the slot is clean for whoever occupies it next");
	}

	// =========================================================================================
	// 27-110H Bartz and 9-003L Ace — "Then shuffle the other cards and return them to the bottom"
	//
	// The same take-up-to-M shape as Nael's family, with a tail that matters: the cards nobody
	// took are shuffled *among themselves* and go under the deck in an order neither player knows.
	// That is not the "return the other cards to the bottom of your deck in any order" ending,
	// where the player arranges them and therefore does know — same cards, same destination,
	// different information — so it gets its own pattern and its own executor rather than being
	// folded into the existing bottom-of-deck reveals.
	//
	// Both had been falling through to parse()'s compound-sentence fallback and reporting as
	// ReturnNamedToHand, the same way Nael did.
	// =========================================================================================

	private static final String BARTZ_27_110H_ETF =
			"reveal the top 7 cards of your deck. Add up to 2 Category V cards among them to your "
			+ "hand. Then shuffle the other cards and return them to the bottom of your deck.";
	private static final String ACE_9_003L_ETF =
			"reveal the top 7 cards of your deck. Add up to 2 Job Class Zero Cadet other than Card "
			+ "Name Ace among them to your hand. Then, shuffle the other cards revealed and return "
			+ "them to the bottom of your deck.";

	@Test
	void bartzTakesUpToTwoOfACategoryAndShufflesTheRestUnderTheDeck() {
		Consumer<GameContext> fn = ActionResolver.parse(BARTZ_27_110H_ETF, null);
		assertNotNull(fn, "Bartz's enter-the-field reveal should parse");
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		verify(ctx).revealTopAddUpToMatchingRestShuffledBottom(7, 2, null, "V", null, null);
		verify(ctx, never()).returnNamedCardToYourHand(anyString());
	}

	@Test
	void aceCarriesItsJobFilterAndItsSelfExclusion() {
		// "Job Class Zero Cadet other than Card Name Ace" — the Job group is lazy so that the
		// exclusion splits off at the right word rather than being swallowed into the Job name.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(ACE_9_003L_ETF, null).accept(ctx);

		verify(ctx).revealTopAddUpToMatchingRestShuffledBottom(
				7, 2, "Class Zero Cadet", null, null, "Ace");
	}

	@Test
	void bothAreAttributedToTheShuffledBottomParser() {
		assertEquals("RevealTopNAddUpToMatchingRestShuffledBottom",
				ActionResolver.matchedPatternName(BARTZ_27_110H_ETF, null));
		assertEquals("RevealTopNAddUpToMatchingRestShuffledBottom",
				ActionResolver.matchedPatternName(ACE_9_003L_ETF, null));
	}

	@Test
	void theShuffledTailIsNotConfusedWithTheOrderedOne() {
		// The player orders the leftovers in this one, so it must keep its own parser.
		String ordered = "reveal the top 5 cards of your deck. Add up to 2 Forwards among them to "
				+ "your hand and return the other cards to the bottom of your deck in any order.";
		assertNotEquals("RevealTopNAddUpToMatchingRestShuffledBottom",
				ActionResolver.matchedPatternName(ordered, null));
	}

	@Test
	void theLeftoversGoUnderTheDeckRatherThanIntoTheBreakZone() {
		List<CardData> revealed = List.of(
				makeForward("Cadet A", "Fire", 5, 8000),
				makeForward("Cadet B", "Fire", 2, 5000),
				makeForward("Cadet C", "Fire", 3, 6000));
		DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddUpToMatchingRestShuffledBottom(
				revealed, 1, null, null, null, null);

		assertEquals(List.of(0), d.toHand(), "the dearest card it is allowed");
		assertTrue(d.toBreak().isEmpty(), "nothing is binned by this effect");
		assertTrue(d.toTop().isEmpty(), "and nothing goes back on top");
		assertEquals(Set.of(1, 2), Set.copyOf(d.toBottom()), "the rest go under the deck");
	}

	@Test
	void aCategoryFilterDoesNotSilentlyExcludeSummons() {
		// Bartz says "Category V cards", not "Category V Characters". The shared reveal helper
		// narrows a bare Category to Characters — correct for the patterns that drop the printed
		// noun, wrong here, and it would have made a Category V Summon unselectable.
		CardData summon = makeSummon("Category V Summon", "Wind", 3, "");
		DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddUpToMatchingRestShuffledBottom(
				List.of(summon), 1, null, null, null, null);

		assertEquals(List.of(0), d.toHand(), "a Summon is a card and may be taken");
	}

	@Test
	void anExcludedNameIsNeverTakenAndStillGoesUnderTheDeck() {
		List<CardData> revealed = List.of(
				makeForward("Ace", "Fire", 9, 9000),      // dearest, but excluded by name
				makeForward("Cadet", "Fire", 2, 5000));
		DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddUpToMatchingRestShuffledBottom(
				revealed, 2, null, null, null, "Ace");

		assertEquals(List.of(1), d.toHand(), "only the card that is not an Ace");
		assertEquals(List.of(0), d.toBottom(), "and the Ace still leaves the reveal");
	}

	@Test
	void theLeftoversAreActuallyShuffledRatherThanKeptInRevealOrder() {
		// The contract is that nobody knows the resulting order, so the only honest assertion is
		// that the order varies. Five leftovers give 120 arrangements; 200 draws landing on one
		// arrangement every time would be beyond coincidence, so a single order here means the
		// shuffle is not happening at all.
		List<CardData> revealed = List.of(
				makeForward("A", "Fire", 1, 1000), makeForward("B", "Fire", 1, 1000),
				makeForward("C", "Fire", 1, 1000), makeForward("D", "Fire", 1, 1000),
				makeForward("E", "Fire", 1, 1000));
		Set<List<Integer>> seen = new java.util.HashSet<>();
		for (int i = 0; i < 200; i++) {
			DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddUpToMatchingRestShuffledBottom(
					revealed, 0, null, null, null, null);
			assertEquals(Set.of(0, 1, 2, 3, 4), Set.copyOf(d.toBottom()),
					"every revealed card goes under the deck exactly once, however it is ordered");
			seen.add(d.toBottom());
		}
		assertTrue(seen.size() > 1, "the leftovers are shuffled, not returned in reveal order");
	}

	// =========================================================================================
	// The four remaining "Then, shuffle the other cards" cards
	//
	// Each pairs that tail with a different second mechanic, which is why they needed four pieces
	// of work rather than one: an optional price paid in your own board (Ardyn), a removal that
	// places a Warp Counter (Setzer), a permanent Element/Job grant on the card just played
	// (Chaos Advent), and a repeat of the whole action past a damage threshold (Vaan).
	//
	// All four had been unparsed or claimed by a fallback. Wiring Vaan also made the reveal-and-play
	// family's conflated tail matter for the first time: it read "shuffle the other cards" and
	// "return the other cards ... in any order" through one branch, which would have let the player
	// arrange leftovers the card says to shuffle.
	// =========================================================================================

	private static final String ARDYN_20_001R_ETF =
			"put 2 Backups you control into the Break Zone. If you do so, turn over one card at a "
			+ "time from the top of your deck until 2 Characters other than Card Name Ardyn are "
			+ "revealed. Play them onto the field. Then, shuffle the other cards revealed and "
			+ "return them to the bottom of your deck.";
	private static final String SETZER_29_103H_ETF =
			"reveal the top 7 cards of your deck. Remove 1 card with Warp among them from the game "
			+ "and place 1 Warp Counter on it. Then shuffle the other cards and return them to the "
			+ "bottom of your deck.";
	private static final String CHAOS_ADVENT_27_006R =
			"reveal the top 7 cards of your deck. Play up to 1 Category SOPFFO Forward among them "
			+ "onto the field. Then, shuffle the other cards revealed and return them to the bottom "
			+ "of your deck. The Forward's Element becomes Dark and it gains Job Chaos. (This "
			+ "effect does not end at the end of the turn.)";
	private static final String VAAN_10_133S_ETF =
			"reveal the top 5 cards of your deck. Play 1 Forward of cost 3 or less among them onto "
			+ "the field. Then, shuffle the other cards revealed and return them to the bottom of "
			+ "your deck. If you have received 5 points of damage or more, perform this action "
			+ "twice instead.";

	@Test
	void ardynBuysItsRevealWithTwoBackups() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(ARDYN_20_001R_ETF, null);
		assertNotNull(fn, "Ardyn's enter-the-field ability should parse");
		fn.accept(ctx);

		verify(ctx).putOwnTypeToBzThenDoSo(eq(2), eq("Backup"), any());
		assertEquals("PutOwnTypeToBzIfDoSo",
				ActionResolver.matchedPatternName(ARDYN_20_001R_ETF, null));
	}

	@Test
	void ardynsPriceIsPaidWithoutAskingTwice() {
		// The printed "you may" is the auto-ability's youMay flag, and the trigger has already put
		// that question to the player. With exactly the required number of Backups there is nothing
		// left to choose, so this resolves with no dialog at all — which is what makes it testable.
		MainWindow mw = new MainWindow();
		CardData a = makePlainBackup("Backup A", "Dark", 2);
		CardData b = makePlainBackup("Backup B", "Dark", 3);
		mw.gameState.getIdentity().put(a, true);
		mw.gameState.getIdentity().put(b, true);
		mw.p1BackupCards[0] = a;
		mw.p1BackupCards[1] = b;

		boolean[] ran = { false };
		mw.buildGameContext(true).putOwnTypeToBzThenDoSo(2, "Backup", c -> ran[0] = true);

		assertNull(mw.p1BackupCards[0], "both Backups are spent");
		assertNull(mw.p1BackupCards[1]);
		assertTrue(ran[0], "and what they bought resolves");
	}

	@Test
	void ardynBuysNothingWhenThePriceCannotBeMet() {
		MainWindow mw = new MainWindow();
		CardData only = makePlainBackup("Lonely Backup", "Dark", 2);
		mw.gameState.getIdentity().put(only, true);
		mw.p1BackupCards[0] = only;

		boolean[] ran = { false };
		mw.buildGameContext(true).putOwnTypeToBzThenDoSo(2, "Backup", c -> ran[0] = true);

		assertEquals(only, mw.p1BackupCards[0], "a partial payment buys nothing, so nothing is spent");
		assertFalse(ran[0], "and the effect does not resolve");
	}

	@Test
	void setzerRemovesAWarpCardAndPlacesACounterOnIt() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(SETZER_29_103H_ETF, null).accept(ctx);

		verify(ctx).revealTopNRemoveWarpCardPlaceCountersRestShuffledBottom(7, 1);
		assertEquals("RevealTopNRemoveWarpCardPlaceCountersRestShuffledBottom",
				ActionResolver.matchedPatternName(SETZER_29_103H_ETF, null));
	}

	@Test
	void setzersPickLandsInTheWarpZoneWithOneCounter() {
		// A Warp Counter is what the Warp zone *is* — it ticks down and the card becomes castable
		// when it runs out — so the removed card belongs there rather than in the plain
		// removed-from-game pile. Resolved from P2's seat so the AI answers and no dialog opens.
		MainWindow mw = new MainWindow();
		CardData warped = makeWarpForward("Warper", "Wind", 5, 3);
		CardData plain  = makeForward("Plain", "Wind", 2, 5000);
		mw.gameState.getIdentity().put(warped, false);
		mw.gameState.getIdentity().put(plain, false);
		mw.gameState.getP2MainDeck().addLast(warped);
		mw.gameState.getP2MainDeck().addLast(plain);

		mw.buildGameContext(false).revealTopNRemoveWarpCardPlaceCountersRestShuffledBottom(2, 1);

		assertEquals(1, mw.gameState.getP2WarpZone().size(), "the card with Warp is taken");
		assertEquals(warped, mw.gameState.getP2WarpZone().get(0).card);
		assertEquals(1, mw.gameState.getP2WarpZone().get(0).counters,
				"one counter, as the ability says — not the card's printed Warp 3");
		assertTrue(mw.gameState.getP1WarpZone().isEmpty(), "and none of it touches the other seat");
	}

	@Test
	void setzerTakesNothingWhenNothingRevealedHasWarp() {
		MainWindow mw = new MainWindow();
		CardData plain = makeForward("Plain", "Wind", 2, 5000);
		mw.gameState.getIdentity().put(plain, false);
		mw.gameState.getP2MainDeck().addLast(plain);

		mw.buildGameContext(false).revealTopNRemoveWarpCardPlaceCountersRestShuffledBottom(1, 1);

		assertTrue(mw.gameState.getP2WarpZone().isEmpty(),
				"a card without Warp is not \"a card with Warp\"");
	}

	@Test
	void chaosAdventCarriesItsCategoryAndItsPermanentGrant() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(CHAOS_ADVENT_27_006R, null).accept(ctx);

		verify(ctx).revealTopNPlayCategoryTypeRestShuffledBottomGrantElementJob(
				7, 1, "SOPFFO", "Forward", "Dark", "Chaos");
		assertEquals("RevealPlayCategoryTypeRestShuffledBottomGrantElementJob",
				ActionResolver.matchedPatternName(CHAOS_ADVENT_27_006R, null));
	}

	@Test
	void vaanPerformsItsActionOnceBelowTheDamageThreshold() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.ownDamageCount()).thenReturn(4);
		ActionResolver.parse(VAAN_10_133S_ETF, null).accept(ctx);

		verify(ctx, times(1)).revealTopNPlayUpToElementTypeCostOntoField(
				5, 1, List.of(), "Forward", 3, "less", true, RevealRest.SHUFFLED_BOTTOM);
	}

	@Test
	void vaanPerformsItTwiceAtFiveDamage() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.ownDamageCount()).thenReturn(5);
		ActionResolver.parse(VAAN_10_133S_ETF, null).accept(ctx);

		verify(ctx, times(2)).revealTopNPlayUpToElementTypeCostOntoField(
				5, 1, List.of(), "Forward", 3, "less", true, RevealRest.SHUFFLED_BOTTOM);
	}

	@Test
	void vaansLeftoversAreShuffledRatherThanArrangedByThePlayer() {
		// The reveal-and-play family read "shuffle the other cards" and "return the other cards to
		// the bottom in any order" through one branch, so both arrived as RevealRest.BOTTOM — the
		// destination whose dialog lets the player set the order. Vaan is the first card to make
		// that difference reachable.
		GameContext ctx = mock(GameContext.class);
		when(ctx.ownDamageCount()).thenReturn(0);
		ActionResolver.parse(VAAN_10_133S_ETF, null).accept(ctx);

		verify(ctx, never()).revealTopNPlayUpToElementTypeCostOntoField(
				anyInt(), anyInt(), any(), any(), anyInt(), any(), anyBoolean(), eq(RevealRest.BOTTOM));
	}

	@Test
	void theOrderedTailStillReachesTheOrderedDestination() {
		// The other half of that split: a card that really does let the player arrange the
		// leftovers must keep doing so.
		String ordered = "reveal the top 5 cards of your deck. Play 1 Forward of cost 3 or less "
				+ "among them onto the field and return the other cards to the bottom of your deck "
				+ "in any order.";
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(ordered, null).accept(ctx);

		verify(ctx).revealTopNPlayUpToElementTypeCostOntoField(
				5, 1, List.of(), "Forward", 3, "less", true, RevealRest.BOTTOM);
	}

	// =========================================================================================
	// 8-097H Jake: "When a Forward other than Jake enters your field, that Forward gains +4000
	// power until the end of the turn."
	//
	// The trigger parsed; the effect did not. "That Forward" names no target of its own — it means
	// the card that just arrived — and the machinery for that already existed, but only on the
	// "enters opponent's field" side (26-032L Charlotte's "dull it and Freeze it"). The your-field
	// watchers went straight to the stack, where there is no target to point at.
	//
	// Two gaps, then: the your-field path had to preload the entering card the way its opposite
	// number does, and parseTargetAction — the builder the triggered-target route uses — had no
	// power-grant arm at all. It lives in parseFormerLatterGroupAction, a different family.
	// =========================================================================================

	private static final String JAKE_8_097H_GRANT =
			"that Forward gains +4000 power until the end of the turn.";

	@Test
	void jakesGrantIsReadAsAnActionOnTheCardThatEntered() {
		assertEquals("TriggeredTargetAction",
				ActionResolver.matchedPatternName(JAKE_8_097H_GRANT, null));
		assertTrue(ActionResolver.isTriggeredTargetAction(JAKE_8_097H_GRANT),
				"the trigger side reads this flag to decide whether to preload the entering card");
	}

	@Test
	void aForwardArrivingUnderJakeGetsTheBoost() {
		MainWindow mw = new MainWindow();
		CardData jake = makeAutoAbilityForward("Jake", "Wind", 7000,
				"When a Forward other than Jake enters your field, " + JAKE_8_097H_GRANT);
		placeP1Forward(mw, jake);

		// Placing the card is what fires the trigger — placeCardInForwardZone routes through
		// fieldEntryAnimator.fireEntersField — so driving it a second time by hand would apply the
		// grant twice.
		CardData arrival = makeForward("Newcomer", "Wind", 2, 5000);
		placeP1Forward(mw, arrival);

		int idx = mw.p1ForwardCards.indexOf(arrival);
		assertEquals(9000, mw.effectiveP1ForwardPower(idx),
				"5000 printed plus Jake's +4000 for the turn");
	}

	@Test
	void jakeDoesNotBoostHimself() {
		// "other than Jake" — the subject filter is the trigger's, and it must still hold when the
		// entering card is the watcher itself.
		MainWindow mw = new MainWindow();
		CardData jake = makeAutoAbilityForward("Jake", "Wind", 7000,
				"When a Forward other than Jake enters your field, " + JAKE_8_097H_GRANT);
		placeP1Forward(mw, jake);   // his own arrival fires the watcher, and must not match it

		int idx = mw.p1ForwardCards.indexOf(jake);
		assertEquals(7000, mw.effectiveP1ForwardPower(idx), "Jake's own arrival grants nothing");
	}

	@Test
	void theDemonstrativeGrantDoesNotClaimALongerSentence() {
		// 14-038H Lugae prints the same words behind an "If you do so," — its "that Forward" points
		// at a card the earlier clause established, so the anchored gate must not take it.
		String lugae = "you may remove Lugae from the game. If you do so, that Forward gains "
				+ "+2000 power and Brave. (This effect does not end at the end of the turn.)";
		assertFalse(ActionResolver.isTriggeredTargetAction(lugae),
				"only a bare sentence names the card that fired the trigger");
	}

	// =========================================================================================
	// 10-052L Cid (FFBE): "When a Forward of your opponent enters the field, deal it 2000 damage.
	// If the Forward entered play without paying for its CP cost, deal it 9000 damage instead."
	//
	// Both sentences are about the card that fired the trigger, so the effect is read whole — "it"
	// and "the Forward" are the same card, and neither has an earlier clause to point back at. The
	// trigger side already knew how to preload an entering card for the opponent's-field watchers;
	// this needed admitting to that list and a query for how the card arrived.
	//
	// That query is answered from lastCardWasCast, the same signal the engine's "enters ... not
	// from hand" triggers use. It does not separate a Forward *cast* from hand without paying —
	// see GameContext.triggeringCardEnteredWithoutPayingCost for why that line is drawn here.
	// =========================================================================================

	private static final String CID_FFBE_10_052L =
			"deal it 2000 damage. If the Forward entered play without paying for its CP cost, "
			+ "deal it 9000 damage instead.";

	@Test
	void cidsPunishmentIsReadAsOneEffectOnTheArrivingForward() {
		assertEquals("TriggeredDamageInsteadIfEnteredUnpaid",
				ActionResolver.matchedPatternName(CID_FFBE_10_052L, null));
		assertTrue(ActionResolver.isEnteredUnpaidDamage(CID_FFBE_10_052L),
				"the watcher dispatch reads this to decide whether to preload the entering card");
	}

	@Test
	void aCastForwardTakesTheSmallerHit() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget arriving = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(arriving));
		when(ctx.triggeringCardEnteredWithoutPayingCost()).thenReturn(false);

		ActionResolver.parse(CID_FFBE_10_052L, null).accept(ctx);

		verify(ctx).damageTarget(arriving, 2000);
		verify(ctx, never()).damageTarget(arriving, 9000);
	}

	@Test
	void aForwardPutOntoTheFieldForFreeTakesNineThousand() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget arriving = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(arriving));
		when(ctx.triggeringCardEnteredWithoutPayingCost()).thenReturn(true);

		ActionResolver.parse(CID_FFBE_10_052L, null).accept(ctx);

		verify(ctx).damageTarget(arriving, 9000);
		verify(ctx, never()).damageTarget(arriving, 2000);
	}

	@Test
	void cidDoesNothingWithoutATriggeringCard() {
		// The effect names no target of its own, so with nothing preloaded there is nothing to hit
		// — it must not fall back to asking the player to choose one.
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);

		ActionResolver.parse(CID_FFBE_10_052L, null).accept(ctx);

		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	@Test
	void cidHitsAForwardTheOpponentPlaysOntoTheField() {
		// End to end: Cid watches P2's side from P1's field, and a Forward that arrives without
		// being cast takes the larger hit.
		MainWindow mw = new MainWindow();
		CardData cid = makeAutoAbilityForward("Cid (FFBE)", "Wind", 8000,
				"When a Forward of your opponent enters the field, " + CID_FFBE_10_052L);
		placeP1Forward(mw, cid);

		// Power well above the hit, so the assertion can read the damage rather than an empty row:
		// a 9000-power Forward would break on arrival and leave the field before it could be asked.
		CardData arrival = makeForward("Cheated In", "Fire", 7, 12000);
		mw.gameState.getIdentity().put(arrival, false);
		mw.lastCardWasCast = false;          // put onto the field by an effect, not cast
		mw.placeP2CardInForwardZone(arrival);

		int idx = mw.p2ForwardCards.indexOf(arrival);
		assertEquals(9000, mw.p2ForwardDamage.get(idx),
				"a Forward that paid no CP takes 9000, not 2000");
	}

	// =========================================================================================
	// 19-067C Monk, and the cast-payment condition it shares with nine other abilities
	//
	// "Choose 1 Forward opponent controls. If the cost to cast Monk was paid with CP of 3 or more
	// different Elements, Monk and the chosen Forward deal damage equal to their respective power
	// to the other."
	//
	// Wiring Monk turned up a live bug in the nine cards printing the same shape. The gate that
	// reads this condition splits the text into a base and a conditional tail and parses each; for
	// these the base is a bare "choose 1 Forward", which parses as nothing — choosing with no
	// payoff does nothing — so the gate declined and the text fell through to the Choose family.
	// Its followup matchers are unanchored, so they found "break it" and "deal it 8000 damage"
	// *inside* the conditional clause and ran them with the condition never read.
	//
	// Lezaford broke the Forward it chose whatever CP had been spent; Lilty dealt its 8000 the
	// same way. Both are covered below, because a fix that only satisfied Monk would leave them.
	// =========================================================================================

	private static final String MONK_19_067C =
			"choose 1 Forward opponent controls. If the cost to cast Monk was paid with CP of 3 or "
			+ "more different Elements, Monk and the chosen Forward deal damage equal to their "
			+ "respective power to the other.";
	private static final String LEZAFORD_14_055C =
			"choose 1 Forward. If the cost to cast Lezaford was paid with CP of 3 or more different "
			+ "Elements, break it.";
	private static final String BLACK_MAGE_SOLDIER_11_005C =
			"choose 1 Forward opponent controls. If the cost to play Black Mage Soldier was paid "
			+ "with CP of 2 or more different Elements, deal it 5000 damage.";

	/** Drives one of these abilities with {@code paid} distinct Elements spent on the caster. */
	private static GameContext runWithCastPayment(String cardName, String effect, int paid) {
		CardData self = makeForwardWithText(cardName, "Earth", 3, 7000, effect);
		ForwardTarget chosen = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.castPaymentDistinctElements()).thenReturn(paid);
		when(ctx.castPaymentDistinctElementsFor(any())).thenReturn(paid);
		when(ctx.powerOf(self)).thenReturn(7000);
		when(ctx.fieldSlotOf(self)).thenReturn(OWN_FORWARD_0);   // still there to deal its share
		when(ctx.effectiveTargetPower(any())).thenReturn(5000);
		Consumer<GameContext> fn = ActionResolver.parse(effect, self);
		assertNotNull(fn, "must parse: " + effect);
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void monkTradesBlowsOnlyWhenThreeElementsPaid() {
		GameContext met = runWithCastPayment("Monk", MONK_19_067C, 3);
		verify(met).damageTarget(any(), eq(7000));                  // Monk's power, onto the Forward
		verify(met).damageTarget(OWN_FORWARD_0, 5000);              // and the Forward's, back onto this Monk
	}

	@Test
	void monkTradesNoBlowsBelowThreeElements() {
		GameContext unmet = runWithCastPayment("Monk", MONK_19_067C, 2);
		verify(unmet, never()).damageTarget(any(), anyInt());
		verify(unmet, never()).damageFieldForwardByName(anyString(), anyInt());
	}

	@Test
	void monkIsAttributedToTheGateRatherThanTheBareChoose() {
		CardData monk = makeForwardWithText("Monk", "Earth", 3, 7000, MONK_19_067C);
		assertEquals("CastPaymentElementsGate", ActionResolver.matchedPatternName(MONK_19_067C, monk),
				"ChooseCharacter meant the condition was never being read");
	}

	@Test
	void lezafordBreaksNothingWhenTheConditionIsUnmet() {
		// The bug in its plainest form: this used to break the chosen Forward regardless.
		GameContext unmet = runWithCastPayment("Lezaford", LEZAFORD_14_055C, 1);
		verify(unmet, never()).breakTarget(any());
	}

	@Test
	void lezafordStillBreaksWhenItIsMet() {
		GameContext met = runWithCastPayment("Lezaford", LEZAFORD_14_055C, 3);
		verify(met).breakTarget(any());
	}

	@Test
	void theConditionIsReadFromThePlayWordingToo() {
		// The 11-xxx printings say "the cost to play", which the gate did not accept — so those
		// three kept firing unconditionally even after the split was fixed.
		GameContext unmet = runWithCastPayment("Black Mage Soldier", BLACK_MAGE_SOLDIER_11_005C, 1);
		verify(unmet, never()).damageTarget(any(), anyInt());

		GameContext met = runWithCastPayment("Black Mage Soldier", BLACK_MAGE_SOLDIER_11_005C, 2);
		verify(met).damageTarget(any(), eq(5000));
	}

	// =========================================================================================
	// 18-139S Noctis: "When a Wind or Earth Forward other than Noctis enters your field, choose 1
	// Forward opponent controls. The Forward that entered the field deals damage equal to its power
	// to the chosen Forward. This effect will trigger only once per turn."
	//
	// The trigger, its subject filter and the once-per-turn restriction all parsed already; the
	// effect chose a Forward and then did nothing, because no followup matched the sentence.
	//
	// It is the first effect needing *two* cards at once — the Forward that arrived is the source
	// of the damage, and the target is one the same ability chooses. The existing preloaded-target
	// route cannot supply both: it hands the arriving card over *as* the target, which is right for
	// "dull it and Freeze it" and would make Noctis hit the wrong Forward. So the arriving card is
	// held on MainWindow for the resolution, the way triggeringBrokenCard already is.
	// =========================================================================================


	@Test
	void noctisDealsTheArrivingForwardsPowerToTheChosenOne() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget chosen = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.triggeringEnteredCardPower()).thenReturn(8000);

		Consumer<GameContext> fn = ActionResolver.parse(NOCTIS_18_139S, null);
		assertNotNull(fn, "Noctis's watcher effect should parse");
		fn.accept(ctx);

		verify(ctx).damageTarget(chosen, 8000);
	}

	@Test
	void noctisDealsNothingWhenTheArrivingForwardHasGone() {
		// The arriving Forward can leave before the ability resolves; its power is then 0, and
		// nothing should be dealt in its name.
		GameContext ctx = mock(GameContext.class);
		ForwardTarget chosen = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.triggeringEnteredCardPower()).thenReturn(0);

		ActionResolver.parse(NOCTIS_18_139S, null).accept(ctx);

		verify(ctx).damageTarget(chosen, 0);
	}

	@Test
	void theArrivingForwardsPowerIsReadOffTheBoard() {
		// The half worth exercising against a real board: triggeringEnteredCardPower resolves the
		// arriving card to its slot and reports its *effective* power.
		//
		// The choose is preloaded rather than driven through placement, the way every other
		// choose-based test here does it — a watcher firing on placement puts the question to a
		// seat that has no dialog in a test, and the selection would come back empty.
		MainWindow mw = new MainWindow();
		CardData noctis = makeAutoAbilityForward("Noctis", "Wind", 9000,
				"When a Wind or Earth Forward other than Noctis enters your field, "
				+ NOCTIS_18_139S + ".");
		placeP1Forward(mw, noctis);

		CardData arrival = makeForward("Arriving", "Wind", 4, 7000);
		placeP1Forward(mw, arrival);
		CardData victim = makeForward("Victim", "Fire", 6, 12000);
		placeP2Forward(mw, victim);

		mw.triggeringEnteredCard = arrival;    // what the watcher dispatch sets for the resolution
		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false,
				mw.p2ForwardCards.indexOf(victim), ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse(NOCTIS_18_139S, noctis).accept(ctx);

		assertEquals(7000, mw.p2ForwardDamage.get(mw.p2ForwardCards.indexOf(victim)),
				"the chosen Forward takes the arriving Forward's power");
		assertEquals(0, mw.p1ForwardDamage.get(mw.p1ForwardCards.indexOf(arrival)),
				"and the arriving Forward takes nothing — it is the source, not the target");
	}

	@Test
	void noctisFindsTheArrivingForwardAfterItsTriggerCrossesTheStack() {
		// The tests above set triggeringEnteredCard by hand. In play the watcher is pushed and the
		// dispatcher unwinds that field as the push returns, so the entry has to carry the card to
		// resolution. On P2's side, so the AI makes the choice as the entry goes on the Stack.
		MainWindow mw = new MainWindow();
		CardData noctis = makeAutoAbilityForward("Noctis", "Wind", 9000,
				"When a Wind or Earth Forward other than Noctis enters your field, "
				+ NOCTIS_18_139S + ".");
		placeP2Forward(mw, noctis);
		CardData victim = makeForward("Victim", "Fire", 6, 12000);
		placeP1Forward(mw, victim);
		assertEquals(0, mw.gameState.getStack().size(), "Noctis does not watch himself arrive");

		CardData arrival = makeForward("Arriving", "Wind", 4, 7000);
		placeP2Forward(mw, arrival);

		assertEquals(1, mw.gameState.getStack().size(), "one arrival, one trigger");
		StackEntry entry = mw.gameState.getStack().get(0);
		assertSame(noctis, entry.source());
		assertSame(arrival, entry.enteredCard());
		assertNull(mw.triggeringEnteredCard, "the dispatcher has already unwound it");

		// resolveTopOfStack is private and drives the UI; re-establish what it re-establishes
		// from the entry, and run the effect.
		mw.triggeringEnteredCard = entry.enteredCard();
		GameContext ctx = mw.buildGameContext(false);
		if (entry.preSelectedTargets() != null) ctx.preloadTargets(entry.preSelectedTargets());
		ActionResolver.parse(entry.effectText(), noctis).accept(ctx);

		assertEquals(7000, mw.p1ForwardDamage.get(mw.p1ForwardCards.indexOf(victim)),
				"the chosen Forward takes the arriving Forward's power");
	}

	@Test
	void noctisWatchesWindAndEarthForwardsButNotOthers() {
		// "a Wind or Earth Forward" used to split on "or" into "a Wind", which matched nothing.
		for (String element : List.of("Wind", "Earth", "Fire")) {
			MainWindow mw = new MainWindow();
			placeP2Forward(mw, makeAutoAbilityForward("Noctis", "Wind", 9000,
					"When a Wind or Earth Forward other than Noctis enters your field, "
					+ NOCTIS_18_139S + "."));
			placeP1Forward(mw, makeForward("Victim", "Fire", 6, 12000));
			placeP2Forward(mw, makeForward("Arriving", element, 4, 7000));
			assertEquals(element.equals("Fire") ? 0 : 1, mw.gameState.getStack().size(), element);
		}
	}

	@Test
	void aBuffOnTheArrivingForwardIsCountedInTheDamage() {
		// Effective power, not printed: the number dealt is what the Forward is worth when the
		// ability resolves.
		MainWindow mw = new MainWindow();
		CardData arrival = makeForward("Arriving", "Wind", 4, 7000);
		placeP1Forward(mw, arrival);
		CardData victim = makeForward("Victim", "Fire", 6, 20000);
		placeP2Forward(mw, victim);

		int arrivalIdx = mw.p1ForwardCards.indexOf(arrival);
		mw.p1ForwardPowerBoost.set(arrivalIdx, 3000);

		mw.triggeringEnteredCard = arrival;
		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false,
				mw.p2ForwardCards.indexOf(victim), ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse(NOCTIS_18_139S, null).accept(ctx);

		assertEquals(10000, mw.p2ForwardDamage.get(mw.p2ForwardCards.indexOf(victim)),
				"7000 printed plus the 3000 it is carrying");
	}

	// =========================================================================================
	// 13-009H Selphie: "When a Multi-Element Forward enters your field, you may pay 《Fire》. When
	// you do so, until the end of the turn, it gains +2000 power and Haste."
	//
	// The payment side was already here — AutoAbilityTriggers charges every "pay 《…》. When you do
	// so, …" trigger before parse() sees the sub-effect, and prices an element token as the one CP
	// it is. What was missing was the grant, and the reason it stayed missing is that its sentence
	// belongs to somebody else everywhere it appears.
	//
	// "Until the end of the turn, it gains +N power" is the Choose family's followup wording: 11-066C
	// Antlion and 25-056L Wol both reach parse() with it as a choose secondary, where "it" is the
	// Forward they chose. Selphie is the only printing with no choose in front of it, so hers is the
	// only one where "it" can mean the card that entered. Admitting the sentence to the general
	// chain would have taken Antlion's and Wol's grants off the cards they picked and handed them to
	// a preloaded target that is not there.
	//
	// So the parser is not a chain entry at all. It hangs off ActionResolver.parsePayGatedFollowup,
	// which is reachable only from the followup slot of "pay 《…》. When you do so, …".
	// =========================================================================================


	private static final String SELPHIE_GRANT =
			"until the end of the turn, it gains +2000 power and Haste.";

	@Test
	void selphieIsNamedForTheGrantHerFireBuys() {
		CardData selphie = makeForward("Selphie", "Fire", 2, 5000);
		assertEquals("PayCpWhenDoSo", ActionResolver.matchedPatternName(SELPHIE_13_009H, selphie));
		assertEquals("PayCp(EnteringCardBoost)",
				ActionResolver.fullDescription(SELPHIE_13_009H, selphie));
	}

	@Test
	void theGrantLandsOnTheArrivingForwardAndNotOnSelphie() {
		MainWindow mw = new MainWindow();
		CardData selphie = makeAutoAbilityForward("Selphie", "Fire", 5000,
				"When a Multi-Element Forward enters your field, " + SELPHIE_13_009H);
		placeP1Forward(mw, selphie);
		CardData arrival = makeForward("Arriving", "Fire/Ice", 4, 7000);
		placeP1Forward(mw, arrival);

		int arrivalIdx = mw.p1ForwardCards.indexOf(arrival);
		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(true, arrivalIdx, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse(SELPHIE_13_009H, selphie).accept(ctx);

		assertEquals(2000, mw.p1ForwardPowerBoost.get(arrivalIdx));
		assertTrue(mw.p1ForwardTempTraits.get(arrivalIdx).contains(CardData.Trait.HASTE));
		int selphieIdx = mw.p1ForwardCards.indexOf(selphie);
		assertEquals(0, mw.p1ForwardPowerBoost.get(selphieIdx), "Selphie buys this for the arrival");
		assertTrue(mw.p1ForwardTempTraits.get(selphieIdx).isEmpty());
	}

	@Test
	void theGrantIsUnreachableFromTheGeneralChain() {
		// The guard for Antlion and Wol: their secondary is this sentence, and a chain entry would
		// claim it out from under the card they chose.
		assertNull(ActionResolver.parse(SELPHIE_GRANT, makeForward("Probe", "Fire", 2, 5000)));
		assertNull(ActionResolver.matchedPatternName(SELPHIE_GRANT, makeForward("Probe", "Fire", 2, 5000)));
	}

	@Test
	void antlionAndWolStillGrantToTheForwardTheyChose() {
		assertEquals("ChooseCharacter / Dull + PowerBoost + CannotBeBroken", ActionResolver.fullDescription(
				"Choose 1 Forward you control. Dull it. Until the end of the turn, it gains +2000 "
				+ "power and \"This Forward cannot be broken.\"", null));
		assertEquals("ChooseCharacter / Dull + CannotBeBroken", ActionResolver.fullDescription(
				"Choose 1 Earth Forward you control. Dull it. Until the end of the turn, it gains "
				+ "\"This Forward cannot be broken.\"", null));
	}

	@Test
	void withNothingPreloadedTheGrantDoesNothing() {
		// The arriving Forward can have left the field between the trigger and the resolution.
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);

		ActionResolver.parse(SELPHIE_13_009H, makeForward("Selphie", "Fire", 2, 5000)).accept(ctx);

		verify(ctx, never()).boostTarget(any(), anyInt(), any());
	}

	@Test
	void herSingleElementTokenIsPricedAtOneCp() {
		int[] tally = AutoAbilityTriggers.tallyPayRun("《Fire》");
		assertEquals(1, tally[0], "an element token is the one CP it is");
		assertEquals(0, tally[1], "no X in the run");
	}

	// =========================================================================================
	// 16-002H Ace: "When Ace enters the field, choose 1 Forward. Reveal any number of cards from
	// your hand. Deal it 3000 damage for each different Element among the revealed cards."
	//
	// The reveal is part of the payoff, not a cost — nothing leaves the hand, and the only thing it
	// produces is the multiplier. Read as one followup for that reason: split, the second sentence
	// would be a "deal it 3000 damage for each different Element" with nothing to count.
	//
	// Before this the choose parsed and the rest was dropped, so Ace chose a Forward and dealt it
	// nothing at all.
	// =========================================================================================

	private static final String ACE_16_002H =
			"choose 1 Forward. Reveal any number of cards from your hand. Deal it 3000 damage for "
			+ "each different Element among the revealed cards.";

	@Test
	void aceScalesItsDamageByTheElementsRevealed() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget chosen = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.revealAnyNumberFromHandDistinctElements()).thenReturn(3);

		Consumer<GameContext> fn = ActionResolver.parse(ACE_16_002H, null);
		assertNotNull(fn, "Ace's enter-the-field ability should parse");
		fn.accept(ctx);

		verify(ctx).damageTarget(chosen, 9000);
	}

	@Test
	void aceDealsNothingWhenNothingIsRevealed() {
		// "Any number" includes none, and none is zero Elements — the Forward is still chosen.
		GameContext ctx = mock(GameContext.class);
		ForwardTarget chosen = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.revealAnyNumberFromHandDistinctElements()).thenReturn(0);

		ActionResolver.parse(ACE_16_002H, null).accept(ctx);

		verify(ctx).damageTarget(chosen, 0);
	}

	@Test
	void aceDoesNotAskForARevealWithNothingChosen() {
		// The reveal follows the choice, as the sentences are printed. With no Forward to hit there
		// is nothing to reveal for, and the player must not be asked to show their hand for nothing.
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of());

		ActionResolver.parse(ACE_16_002H, null).accept(ctx);

		verify(ctx, never()).revealAnyNumberFromHandDistinctElements();
		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	@Test
	void aMultiElementRevealCountsEachOfItsElements() {
		// The count is of Elements, not cards: one Fire/Ice card is two Elements, and two Fire
		// cards are one. Exercised against a real hand rather than a stubbed count.
		MainWindow mw = new MainWindow();
		mw.gameState.getP2Hand().add(makeForward("Split Card", "Fire/Ice", 3, 5000));
		mw.gameState.getP2Hand().add(makeForward("Plain Fire",  "Fire",     2, 5000));

		// P2's seat reveals its whole hand, so the count comes off real cards.
		assertEquals(2, mw.buildGameContext(false).revealAnyNumberFromHandDistinctElements(),
				"Fire, Ice — the second Fire card adds no new Element");
	}

	@Test
	void anEmptyHandRevealsNoElements() {
		MainWindow mw = new MainWindow();
		assertEquals(0, mw.buildGameContext(false).revealAnyNumberFromHandDistinctElements());
	}

	// ---- and the same reading in the report --------------------------------------------------
	//
	// The choose chain knew the two sentences were one effect; the naming chains did not, and
	// applied their ordinary sentence split. That described the pair as a reveal that does nothing
	// ("?") followed by a flat "Damage" that counts nothing — the misreading the parse-side guard
	// exists to prevent, mirrored back into the report as though it had happened.

	@Test
	void aceIsDescribedAsOneEffectNotTwoHalves() {
		assertEquals("ChooseCharacter / RevealHandDamagePerElement",
				ActionResolver.fullDescription(ACE_16_002H, null),
				"split, the report reads as a flat 3000 with the multiplier dropped");
	}

	@Test
	void aPlainDamageFollowupIsStillNamedPlainly() {
		// The guard is keyed to the reveal sentence, so an ordinary "Deal it N damage" is untouched.
		assertEquals("ChooseCharacter / Damage",
				ActionResolver.fullDescription("choose 1 Forward. Deal it 3000 damage.", null));
	}

	// =========================================================================================
	// 14-115L Shinryu: "At the beginning of Main Phase 1 during each of your turns, reveal the top
	// card of opponent's deck. If it is a Forward, all the Forwards opponent controls lose 7000
	// power until the end of the turn. If it is not a Forward, draw 2 cards."
	//
	// The worst of the six, because it already "worked": AllFieldPowerBoost is read with find(),
	// so it caught "all the Forwards opponent controls lose 7000 power" in the middle of the
	// sentence and applied it every upkeep — no reveal, no condition, and the draw-2 branch gone.
	// Both halves of the card were wrong at once: the power loss fired when it should not have,
	// and the draw never fired at all.
	//
	// So this parser has to sit ahead of the mass-power readers in all three chains, which is the
	// ordering hazard CLAUDE.md warns about: a general pattern read with find() ahead of a specific
	// one silently claims text belonging to the specific one.
	// =========================================================================================

	private static final String SHINRYU_14_115L =
			"reveal the top card of opponent's deck. If it is a Forward, all the Forwards opponent "
			+ "controls lose 7000 power until the end of the turn. If it is not a Forward, draw 2 cards.";

	@Test
	void shinryuIsNoLongerReadAsAPlainPowerSweep() {
		assertEquals("RevealOpponentTopBranchOnType",
				ActionResolver.matchedPatternName(SHINRYU_14_115L, null),
				"AllFieldPowerBoost meant the reveal and both conditions were being skipped");
	}

	@Test
	void aForwardOnTopCostsTheOpponentSevenThousand() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.revealOpponentTopCardIsType("Forward")).thenReturn(true);

		Consumer<GameContext> fn = ActionResolver.parse(SHINRYU_14_115L, null);
		assertNotNull(fn, "Shinryu's upkeep ability should parse");
		fn.accept(ctx);

		verify(ctx).applyMassFieldPowerBoost(eq(-7000), anyBoolean(), anyBoolean(),
				anyBoolean(), anyBoolean(), any(), anyInt(), any(), any(), any(), any());
		verify(ctx, never()).drawCards(anyInt());
	}

	@Test
	void anythingElseOnTopDrawsTwoInstead() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.revealOpponentTopCardIsType("Forward")).thenReturn(false);

		ActionResolver.parse(SHINRYU_14_115L, null).accept(ctx);

		verify(ctx).drawCards(2);
		verify(ctx, never()).applyMassFieldPowerBoost(anyInt(), anyBoolean(), anyBoolean(),
				anyBoolean(), anyBoolean(), any(), anyInt(), any(), any(), any());
	}

	@Test
	void theRevealReadsTheOpponentsTopCardAndLeavesItThere() {
		// Revealing moves nothing: the card both players just saw is still the opponent's next draw.
		MainWindow mw = new MainWindow();
		CardData top = makeForward("Top Card", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(top, false);
		mw.gameState.getP2MainDeck().addFirst(top);

		GameContext ctx = mw.buildGameContext(true);
		assertTrue(ctx.revealOpponentTopCardIsType("Forward"), "a Forward is a Forward");
		assertEquals(top, mw.gameState.getP2MainDeck().peekFirst(),
				"and it is still on top afterwards");
	}

	@Test
	void aSummonOnTopIsNotAForward() {
		MainWindow mw = new MainWindow();
		CardData top = makeSummon("Top Summon", "Fire", 3, "");
		mw.gameState.getIdentity().put(top, false);
		mw.gameState.getP2MainDeck().addFirst(top);

		assertFalse(mw.buildGameContext(true).revealOpponentTopCardIsType("Forward"));
	}

	@Test
	void anEmptyOpponentDeckTakesTheNotBranch() {
		// Nothing to reveal is not a Forward, so Shinryu draws rather than doing nothing at all.
		MainWindow mw = new MainWindow();
		assertFalse(mw.buildGameContext(true).revealOpponentTopCardIsType("Forward"));
	}

	// =========================================================================================
	// 29-058R Ardyn: "When Ardyn enters the field due to your cast, Ardyn gains 'Ardyn cannot be
	// broken.' until the end of your opponent's turn."  Board behaviour.
	//
	// The one printing whose self-shield outlasts the turn it was made on. Every other "cannot be
	// broken" grant lands in the per-slot temp traits, which the end phase empties; this one has
	// to survive that boundary and expire at the next, so it is held in its own set and each
	// side's is cleared by the <em>other</em> side's end-of-turn cleanup.
	// =========================================================================================

	private static final String ARDYN_29_058R_SHIELD =
			"Ardyn gains \"Ardyn cannot be broken.\" until the end of your opponent's turn.";

	@Test
	void ardynsShieldIsReadAsASelfShieldRatherThanLeftUnparsed() {
		assertEquals("StandaloneShieldCannotBeBroken",
				ActionResolver.matchedPatternName(ARDYN_29_058R_SHIELD,
						makeForward("Ardyn", "Dark", 6, 9000)));
	}

	@Test
	void ardynCannotBeBrokenOnceTheShieldIsUp() {
		MainWindow mw = new MainWindow();
		CardData ardyn = makeForward("Ardyn", "Dark", 6, 9000);
		placeP1Forward(mw, ardyn);

		ActionResolver.parse(ARDYN_29_058R_SHIELD, ardyn).accept(mw.buildGameContext(true));

		int idx = mw.p1ForwardCards.indexOf(ardyn);
		assertTrue(mw.effectiveP1HasTrait(idx, CardData.Trait.CANNOT_BE_BROKEN));
	}

	@Test
	void theShieldOutlivesTheEndPhaseOfTheTurnItWasMadeOn() {
		// What separates it from every other until-end-of-turn grant: emptying the temp traits,
		// which is what P1's own end phase does, must leave this one standing.
		MainWindow mw = new MainWindow();
		CardData ardyn = makeForward("Ardyn", "Dark", 6, 9000);
		placeP1Forward(mw, ardyn);
		ActionResolver.parse(ARDYN_29_058R_SHIELD, ardyn).accept(mw.buildGameContext(true));

		mw.p1ForwardTempTraits.forEach(EnumSet::clear);

		int idx = mw.p1ForwardCards.indexOf(ardyn);
		assertTrue(mw.effectiveP1HasTrait(idx, CardData.Trait.CANNOT_BE_BROKEN),
				"the grant is not held in the per-slot temp traits");
	}

	@Test
	void andExpiresAtTheEndOfTheOpponentsTurn() {
		MainWindow mw = new MainWindow();
		CardData ardyn = makeForward("Ardyn", "Dark", 6, 9000);
		placeP1Forward(mw, ardyn);
		ActionResolver.parse(ARDYN_29_058R_SHIELD, ardyn).accept(mw.buildGameContext(true));

		mw.turnPhases().runEndPhase(false, () -> { });

		int idx = mw.p1ForwardCards.indexOf(ardyn);
		assertFalse(mw.effectiveP1HasTrait(idx, CardData.Trait.CANNOT_BE_BROKEN),
				"P2's end phase is the boundary the printed duration names");
	}

	@Test
	void aShieldedArdynSurvivesAnEffectThatWouldBreakHim() {
		MainWindow mw = new MainWindow();
		CardData ardyn = makeForward("Ardyn", "Dark", 6, 9000);
		placeP1Forward(mw, ardyn);
		GameContext ctx = mw.buildGameContext(true);
		ActionResolver.parse(ARDYN_29_058R_SHIELD, ardyn).accept(ctx);

		ctx.breakTarget(fwd(true, mw.p1ForwardCards.indexOf(ardyn)));

		assertTrue(mw.p1ForwardCards.contains(ardyn), "the break is refused while the shield holds");
	}

	@Test
	void andLosesTheShieldIfHeLeavesTheFieldAndComesBack() {
		// Instance keying is only honest if leaving the field drops it: the rules treat a card
		// changing zones as a new object, and the same CardData is what comes back.
		MainWindow mw = new MainWindow();
		CardData ardyn = makeForward("Ardyn", "Dark", 6, 9000);
		placeP1Forward(mw, ardyn);
		ActionResolver.parse(ARDYN_29_058R_SHIELD, ardyn).accept(mw.buildGameContext(true));

		mw.clearCombatRestrictionsFor(ardyn);
		placeP1Forward(mw, ardyn);

		int idx = mw.p1ForwardCards.indexOf(ardyn);
		assertFalse(mw.effectiveP1HasTrait(idx, CardData.Trait.CANNOT_BE_BROKEN));
	}

	// =========================================================================================
	// 11-048C Thief: "When Thief enters the field, if the cost to play Thief was paid with CP of
	// 2 or more different Elements, draw 1 card."  Parsing.
	//
	// The condition already had machinery — CardData strips it into
	// AutoAbility.castPaymentMinElements and AutoAbilityTriggers gates the effect on it — but the
	// stripper only knew "the cost to cast". The 11-xxx printings word it as playing the card
	// onto the field, so the clause stayed in the effect text, where nothing parses it, and the
	// ability was reported unrecognised rather than gated.
	// =========================================================================================

	private static final String THIEF_11_048C =
			"When Thief enters the field, if the cost to play Thief was paid with CP of 2 or more "
			+ "different Elements, draw 1 card.";

	@Test
	void thiefsPlayWordingIsLiftedIntoTheCastPaymentGate() {
		List<AutoAbility> abilities = CardData.parseAutoAbilities(THIEF_11_048C);
		assertEquals(1, abilities.size());
		AutoAbility fa = abilities.get(0);
		assertEquals(2, fa.castPaymentMinElements(), "the condition becomes the gate, not effect text");
		assertEquals("draw 1 card.", fa.effectText());
		assertEquals("DrawCards", ActionResolver.matchedPatternName(fa.effectText(), null));
	}

	@Test
	void theCastWordingOfTheSameConditionStillReads() {
		// The wording the stripper always accepted, kept as a control on the widening.
		AutoAbility fa = CardData.parseAutoAbilities(
				"When Selkie enters the field, if the cost to cast Selkie was paid with CP of 3 or "
				+ "more different Elements, draw 1 card.").get(0);
		assertEquals(3, fa.castPaymentMinElements());
		assertEquals("draw 1 card.", fa.effectText());
	}

	// =========================================================================================
	// 12-069H Borghen: "When Borghen is put from the field into the Break Zone, your opponent
	// selects 1 Forward in their Break Zone. Your opponent adds it to their hand."  Effect wiring.
	//
	// The opponent-selects family's Break Zone member, and the only one that gives rather than
	// takes: the pool is the opponent's Break Zone rather than their board, and the card ends up
	// in their hand. OPPONENT_SELECTS_PATTERN requires "they control" and so could not reach it.
	// =========================================================================================

	private static final String BORGHEN_12_069H =
			"your opponent selects 1 Forward in their Break Zone. Your opponent adds it to their hand.";

	@Test
	void borghensGiftGoesToTheBreakZoneSelectPrimitive() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(BORGHEN_12_069H, null);
		assertNotNull(fn, "Borghen's break trigger should parse");
		fn.accept(ctx);

		verify(ctx).opponentSelectsOwnBreakZoneCardsToHand(1, true, false, false, false, "1 Forward");
	}

	@Test
	void andIsNamedApartFromTheBoardScopedOpponentSelects() {
		assertEquals("OpponentSelectsFromOwnBzToHand",
				ActionResolver.matchedPatternName(BORGHEN_12_069H, null));
		assertEquals("Your opponent selects 1 Forward in their Break Zone and adds it to their hand",
				ActionResolver.fullDescription(BORGHEN_12_069H, null));
	}

	@Test
	void theOpponentTakesTheDearestForwardTheirBreakZoneHolds() {
		// P1 controls Borghen, so the selecting seat is P2 — the AI, which answers a question about
		// what it can best use back by taking the most board presence on offer.
		MainWindow mw = new MainWindow();
		CardData cheap = makeForward("Cheap", "Fire", 1, 3000);
		CardData dear  = makeForward("Dear",  "Fire", 5, 9000);
		mw.gameState.getP2BreakZone().add(cheap);
		mw.gameState.getP2BreakZone().add(dear);
		mw.gameState.getIdentity().put(cheap, false);
		mw.gameState.getIdentity().put(dear,  false);

		ActionResolver.parse(BORGHEN_12_069H, null).accept(mw.buildGameContext(true));

		assertEquals(List.of(dear), mw.gameState.getP2Hand(), "the pick reaches their hand");
		assertEquals(List.of(cheap), mw.gameState.getP2BreakZone(), "and leaves their Break Zone");
	}

	@Test
	void aBreakZoneWithNoForwardInItGivesNothing() {
		MainWindow mw = new MainWindow();
		CardData summon = makeSummon("Nothing Doing", "Fire", 2, "");
		mw.gameState.getP2BreakZone().add(summon);
		mw.gameState.getIdentity().put(summon, false);

		ActionResolver.parse(BORGHEN_12_069H, null).accept(mw.buildGameContext(true));

		assertTrue(mw.gameState.getP2Hand().isEmpty(), "a Summon is not a Forward");
		assertEquals(1, mw.gameState.getP2BreakZone().size());
	}

	// =========================================================================================
	// 11-035R Setzer: "When Setzer enters the field, each player randomly discards 1 card from
	// their hand. Then, any player who discards a Category VI card, draws 1 card."
	// Effect wiring plus board behaviour.
	//
	// Symmetric, and the payoff is settled per player against that player's own discard, so it
	// cannot be composed from the self- and opponent-discard parsers: the two rolls are
	// independent and either, both or neither may earn its draw.
	// =========================================================================================

	private static final String SETZER_11_035R =
			"each player randomly discards 1 card from their hand. Then, any player who discards a "
			+ "Category VI card, draws 1 card.";

	@Test
	void setzerHitsBothHandsAndPaysPerPlayer() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(SETZER_11_035R, null);
		assertNotNull(fn, "Setzer's enter-the-field ability should parse");
		fn.accept(ctx);

		verify(ctx).eachPlayerRandomDiscardThenCategoryDraw(1, "VI", 1);
	}

	@Test
	void onlyThePlayerWhoDiscardedTheCategoryCardDraws() {
		// One card in each hand makes the roll forced, so what each player loses is settled and
		// only the payoff is under test.
		MainWindow mw = new MainWindow();
		CardData p1Card = makeCategoryForward("Locke", "Fire", "VI");
		CardData p2Card = makeCategoryForward("Vaan",  "Wind", "XII");
		mw.gameState.getP1Hand().add(p1Card);
		mw.gameState.getP2Hand().add(p2Card);
		mw.gameState.getIdentity().put(p1Card, true);
		mw.gameState.getIdentity().put(p2Card, false);
		CardData p1Draw = makeForward("P1 Draw", "Fire", 2, 5000);
		CardData p2Draw = makeForward("P2 Draw", "Wind", 2, 5000);
		mw.gameState.getP1MainDeck().add(p1Draw);
		mw.gameState.getP2MainDeck().add(p2Draw);

		ActionResolver.parse(SETZER_11_035R, null).accept(mw.buildGameContext(true));

		assertEquals(List.of(p1Draw), mw.gameState.getP1Hand(),
				"P1 discarded a Category VI card, so P1 draws");
		assertTrue(mw.gameState.getP2Hand().isEmpty(),
				"P2 discarded a Category XII card and draws nothing");
		assertTrue(mw.gameState.getP1BreakZone().contains(p1Card));
		assertTrue(mw.gameState.getP2BreakZone().contains(p2Card));
	}

	@Test
	void andBothDrawWhenBothTurnOneUp() {
		MainWindow mw = new MainWindow();
		CardData p1Card = makeCategoryForward("Locke", "Fire", "VI");
		CardData p2Card = makeCategoryForward("Celes", "Ice",  "VI");
		mw.gameState.getP1Hand().add(p1Card);
		mw.gameState.getP2Hand().add(p2Card);
		mw.gameState.getIdentity().put(p1Card, true);
		mw.gameState.getIdentity().put(p2Card, false);
		mw.gameState.getP1MainDeck().add(makeForward("P1 Draw", "Fire", 2, 5000));
		mw.gameState.getP2MainDeck().add(makeForward("P2 Draw", "Wind", 2, 5000));

		ActionResolver.parse(SETZER_11_035R, null).accept(mw.buildGameContext(true));

		assertEquals(1, mw.gameState.getP1Hand().size());
		assertEquals(1, mw.gameState.getP2Hand().size());
	}

	@Test
	void anEmptyHandDiscardsNothingAndEarnsNothing() {
		MainWindow mw = new MainWindow();
		CardData p2Card = makeCategoryForward("Celes", "Ice", "VI");
		mw.gameState.getP2Hand().add(p2Card);
		mw.gameState.getIdentity().put(p2Card, false);
		mw.gameState.getP1MainDeck().add(makeForward("P1 Draw", "Fire", 2, 5000));
		mw.gameState.getP2MainDeck().add(makeForward("P2 Draw", "Wind", 2, 5000));

		ActionResolver.parse(SETZER_11_035R, null).accept(mw.buildGameContext(true));

		assertTrue(mw.gameState.getP1Hand().isEmpty(), "nothing to discard, so nothing to be paid for");
		assertEquals(1, mw.gameState.getP2Hand().size(), "P2 lost a Category VI card and drew");
	}

	// =========================================================================================
	// 29-057L Luso: "When Luso enters the field, you may search for up to 3 Category FFTA2
	// Forwards with a total cost of 6 or less and play them onto the field."
	//
	// "With a total cost of N or less" is an allowance spent across the picks together, not a
	// filter on any one of them — a different thing from the search pattern's own "of cost N or
	// less". It is lifted off the text ahead of SEARCH_DECK_PATTERN, as its two sibling riders
	// are, because it sits where that pattern expects the destination clause; without that the
	// whole search failed to parse rather than parsing without the cap.
	// =========================================================================================

	private static final String LUSO_29_057L =
			"search for up to 3 Category FFTA2 Forwards with a total cost of 6 or less and play "
			+ "them onto the field.";

	@Test
	void lusosBudgetReachesTheSearchAsARiderAndTheFiltersAreUnchanged() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(LUSO_29_057L, null);
		assertNotNull(fn, "Luso's search should parse with the budget lifted off");
		fn.accept(ctx);

		verify(ctx).searchDeckForCardWithRiders(true, false, false, false, -1, null,
				null, null, "FFTA2", null, null, null, "field", 3, false, null,
				PickGate.ANY, false, 6, false);
	}

	@Test
	void anOtherwiseIdenticalSearchCarriesNoBudget() {
		// The control: without the phrase the same sentence goes to the plain primitive, so a
		// widening that started claiming ordinary searches would show up here.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(
				"search for up to 3 Category FFTA2 Forwards and play them onto the field.", null)
				.accept(ctx);

		verify(ctx).searchDeckForCard(true, false, false, false, -1, null,
				null, null, "FFTA2", null, null, null, "field", 3, false, null);
		verify(ctx, never()).searchDeckForCardWithRiders(anyBoolean(), anyBoolean(), anyBoolean(),
				anyBoolean(), anyInt(), any(), any(), any(), any(), any(), any(), any(), any(),
				anyInt(), anyBoolean(), any(), any(), anyBoolean(), anyInt(), anyBoolean());
	}

	@Test
	void theBudgetIsSpentAcrossThePicksRatherThanPerCard() {
		// P2's side, which resolves a search without a modal picker. Four cost-3 Forwards are all
		// individually affordable and the count allows three, so only the shared allowance can
		// stop it at two.
		MainWindow mw = new MainWindow();
		for (int i = 1; i <= 4; i++) {
			CardData c = makeCategoryForward("FFTA2 " + i, "Wind", "FFTA2");
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}

		ActionResolver.parse(LUSO_29_057L, null).accept(mw.buildGameContext(false));

		assertEquals(2, mw.p2ForwardCards.size(), "6 covers two cost-3 Forwards and no more");
		int spent = mw.p2ForwardCards.stream().mapToInt(CardData::cost).sum();
		assertTrue(spent <= 6, "the picks together stay inside the allowance, spent " + spent);
	}

	@Test
	void andACardTheAllowanceCannotCoverIsNotTakenAtAll() {
		MainWindow mw = new MainWindow();
		CardData tooDear = new CardData(null, "Too Dear", "Wind", 7, 9000, "Forward", false, 0,
				false, false, Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, "FFTA2", null, "");
		mw.gameState.getIdentity().put(tooDear, false);
		mw.gameState.getP2MainDeck().add(tooDear);

		ActionResolver.parse(LUSO_29_057L, null).accept(mw.buildGameContext(false));

		assertTrue(mw.p2ForwardCards.isEmpty(), "a cost-7 Forward never fits an allowance of 6");
	}

	// =========================================================================================
	// 1-022R Firion's four abilities, and what the CPU does with them. Board behaviour.
	//
	// Watched in a game: Firion bought "Firion gains First Strike until the end of the turn."
	// again and again until his CP ran out. Nothing stopped him — the ability has a CP cost, no
	// once-per-turn limit, and every existing hold rule is about spending a card or a target, not
	// about buying something already standing.
	//
	// Three rules now decide it. A keyword the source already carries is never bought again; power
	// and First Strike are bought only when they carry the Forward through a block it would
	// otherwise die to; and a hand of five or more is spent on the board before any ability, since
	// the fifth card up is one the end phase would discard anyway.
	// =========================================================================================


	@Test
	void firionsFourAbilitiesAreReadAsThreeSelfBoostsAndADamageEffect() {
		CardData firion = makeTraitCard("Firion", "Fire", "Forward", FIRION_1_022R);
		assertEquals(4, firion.actionAbilities().size());

		ActionResolver.SelfBoost fs = ActionResolver.selfBoostGrant(
				firionAbility(firion, "First Strike").effectText(), firion);
		assertNotNull(fs);
		assertEquals(0, fs.power());
		assertEquals(EnumSet.of(CardData.Trait.FIRST_STRIKE), fs.traits());

		ActionResolver.SelfBoost pump = ActionResolver.selfBoostGrant(
				firionAbility(firion, "+1000 power").effectText(), firion);
		assertNotNull(pump);
		assertEquals(1000, pump.power());
		assertTrue(pump.traits().isEmpty());

		assertNull(ActionResolver.selfBoostGrant(
				firionAbility(firion, "Deal it 1000 damage").effectText(), firion),
				"a damage effect is not a self-boost and is judged by the damage rules");
	}

	@Test
	void firionBuysFirstStrikeOnceAndNeverAgain() {
		MainWindow mw = new MainWindow();
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData firion = seatFirionReadyToAttack(mw);
		// A blocker of equal power: without First Strike the trade breaks both, with it Firion
		// finishes the blocker before it strikes back.
		placeP1Forward(mw, makeForward("Blocker", "Ice", 3, 7000));
		ActionAbility firstStrike = firionAbility(firion, "First Strike");

		assertFalse(cpu.p2ShouldHoldSelfBoost(firstStrike, firion),
				"the grant turns that block, so it is worth its CP");

		mw.p2ForwardTempTraits.get(0).add(CardData.Trait.FIRST_STRIKE);

		assertTrue(cpu.p2ShouldHoldSelfBoost(firstStrike, firion),
				"buying a keyword already standing changes nothing — this is the loop");
	}

	@Test
	void andNeverBuysAKeywordHeWasPrintedWith() {
		MainWindow mw = new MainWindow();
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData firion = makeTraitCard("Firion", "Fire", "Forward",
				"First Strike[[br]]《1》: Firion gains First Strike until the end of the turn.");
		assertTrue(firion.hasTrait(CardData.Trait.FIRST_STRIKE), "printed, not granted");
		mw.gameState.getIdentity().put(firion, false);
		mw.placeP2CardInForwardZone(firion);
		mw.p2ForwardPlayedOnTurn.set(0, -1);
		placeP1Forward(mw, makeForward("Blocker", "Ice", 3, 7000));

		assertTrue(cpu.p2ShouldHoldSelfBoost(firion.actionAbilities().get(0), firion));
	}

	@Test
	void thePowerBoostIsBoughtOnlyWhenItTurnsABlock() {
		MainWindow mw = new MainWindow();
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData firion = seatFirionReadyToAttack(mw);
		ActionAbility pump = firionAbility(firion, "+1000 power");

		// 7000 into 7000: the blocker's blow is lethal, and +1000 makes it survivable.
		placeP1Forward(mw, makeForward("Even", "Ice", 3, 7000));
		assertFalse(cpu.p2ShouldHoldSelfBoost(pump, firion));

		// The same blocker at 9000 is past what 1000 can reach, so the CP buys nothing.
		mw.p1ForwardPowerBoost.set(0, 2000);
		assertTrue(cpu.p2ShouldHoldSelfBoost(pump, firion));
	}

	@Test
	void aBlockFirionAlreadyWalksThroughBuysNothingEither() {
		MainWindow mw = new MainWindow();
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData firion = seatFirionReadyToAttack(mw);
		placeP1Forward(mw, makeForward("Weak", "Ice", 1, 3000));

		assertTrue(cpu.p2ShouldHoldSelfBoost(firionAbility(firion, "+1000 power"), firion),
				"3000 was never going to break a 7000 Forward");
		assertTrue(cpu.p2ShouldHoldSelfBoost(firionAbility(firion, "First Strike"), firion));
	}

	@Test
	void anEmptyBoardOppositeBuysNothingAtAll() {
		MainWindow mw = new MainWindow();
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData firion = seatFirionReadyToAttack(mw);

		assertTrue(cpu.p2ShouldHoldSelfBoost(firionAbility(firion, "First Strike"), firion),
				"no blocker to survive, so nothing to survive it with");
		assertTrue(cpu.p2ShouldHoldSelfBoost(firionAbility(firion, "+1000 power"), firion));
	}

	@Test
	void aDullBlockerIsNotABlockTheBoostHasToTurn() {
		MainWindow mw = new MainWindow();
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData firion = seatFirionReadyToAttack(mw);
		placeP1Forward(mw, makeForward("Even", "Ice", 3, 7000));
		mw.p1ForwardStates.set(0, CardState.DULL);

		assertTrue(cpu.p2ShouldHoldSelfBoost(firionAbility(firion, "+1000 power"), firion),
				"a dull Forward cannot block, so it threatens nothing");
	}

	@Test
	void aFirionWhoCannotAttackHoldsHisTricks() {
		// The block the boost would carry him through is one he will not be in.
		MainWindow mw = new MainWindow();
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData firion = seatFirionReadyToAttack(mw);
		placeP1Forward(mw, makeForward("Even", "Ice", 3, 7000));
		mw.p2ForwardStates.set(0, CardState.DULL);

		assertTrue(cpu.p2ShouldHoldSelfBoost(firionAbility(firion, "First Strike"), firion));
		assertTrue(cpu.p2ShouldHoldSelfBoost(firionAbility(firion, "+1000 power"), firion));
	}

	@Test
	void damageAlreadyOnTheAttackerIsPartOfTheSum() {
		// 7000 into a 5000 blocker is survivable outright — until 3000 of damage is already on
		// Firion, and then the blocker's blow finishes him and the boost is worth buying.
		MainWindow mw = new MainWindow();
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData firion = seatFirionReadyToAttack(mw);
		placeP1Forward(mw, makeForward("Middling", "Ice", 3, 5000));
		ActionAbility pump = firionAbility(firion, "+1000 power");

		assertTrue(cpu.p2ShouldHoldSelfBoost(pump, firion), "undamaged, he walks through it");

		mw.p2ForwardDamage.set(0, 2000);
		assertFalse(cpu.p2ShouldHoldSelfBoost(pump, firion),
				"2000 already on him plus a 5000 blow reaches 7000, but not the boosted 8000");
	}

	@Test
	void braveIsBoughtOnceWithoutBeingWeighedAgainstABlock() {
		// What Brave buys is staying active through the attack, not surviving the block, so the
		// combat test does not apply to it — only the once rule does.
		MainWindow mw = new MainWindow();
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData firion = seatFirionReadyToAttack(mw);
		ActionAbility brave = firionAbility(firion, "Brave");

		assertFalse(cpu.p2ShouldHoldSelfBoost(brave, firion), "empty board opposite, and still worth it");

		mw.p2ForwardTempTraits.get(0).add(CardData.Trait.BRAVE);
		assertTrue(cpu.p2ShouldHoldSelfBoost(brave, firion), "but only the once");
	}

	@Test
	void anAbilityThatIsNotASelfBoostIsLeftToTheOtherRules() {
		MainWindow mw = new MainWindow();
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData firion = seatFirionReadyToAttack(mw);

		assertFalse(cpu.p2ShouldHoldSelfBoost(firionAbility(firion, "Deal it 1000 damage"), firion),
				"the damage rules decide this one, and this guard must not pre-empt them");
	}

	@Test
	void aFullHandIsSpentOnTheBoardBeforeAnyAbility() {
		MainWindow mw = new MainWindow();
		ComputerPlayer cpu = new ComputerPlayer(mw);
		for (int i = 1; i <= 4; i++) mw.gameState.getP2Hand().add(makeForward("Card" + i, "Fire", 2, 5000));
		assertFalse(cpu.p2PrefersHandPlayOverAbilities(), "four cards is under the end-phase limit");

		mw.gameState.getP2Hand().add(makeForward("Card5", "Fire", 2, 5000));
		assertTrue(cpu.p2PrefersHandPlayOverAbilities(),
				"the fifth card up is one the end phase would discard, so the board is worth more");
	}
}
