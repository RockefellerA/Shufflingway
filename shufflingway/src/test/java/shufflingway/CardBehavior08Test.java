package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/** Card behavior tests, one of CardBehaviorNNTest's numbered parts: {@link CardBehaviorSupport} says how they are laid out. */
public class CardBehavior08Test extends CardBehaviorSupport {

	// =========================================================================================
	// Arc 18-035R: "When Arc enters the field, reveal the top 5 cards of your deck. Add 1 Fire,
	// Earth or Water card among them to your hand and return the other cards to the bottom of
	// your deck in any order."  (Effect wiring.)
	//
	// The reveal-and-take pattern read one Element and one only, so a card naming three matched
	// nothing and the whole ability went unparsed. The element gate downstream has always taken a
	// bar-separated list, so what was missing was only the joiner.
	//
	// The list must stay an alternation. "Add up to 1 Wind card and up to 1 Earth card"
	// (Shantotto 14-067H) is one allowance per Element, a different effect this must not claim.
	// =========================================================================================

	private static final String ARC_18_035R =
			"reveal the top 5 cards of your deck. Add 1 Fire, Earth or Water card among them to "
			+ "your hand and return the other cards to the bottom of your deck in any order.";

	@Test
	void arcTakesACardOfAnyOfTheThreeElementsNamed() {
		Consumer<GameContext> fn = ActionResolver.parse(ARC_18_035R, null);
		assertNotNull(fn, "the three-Element list has to parse");
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		// Bar-separated, and as the AND-gate elementFilter rather than the orElementFilter disjunct:
		// with every other filter null the disjunction admits everything, so the Elements are what
		// selects.
		verify(ctx).revealTopAddUpToMatchingRestBottom(5, 1, null, null, null, null, -1,
				"Fire|Earth|Water", null, true);
	}

	@Test
	void theSingleElementPrintingsAreUnchanged() {
		Consumer<GameContext> fn = ActionResolver.parse(
				"Reveal the top 3 cards of your deck. Add 1 Fire Forward among them to your hand "
				+ "and return the other cards to the bottom of your deck in any order.", null);
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		verify(ctx).revealTopAddUpToMatchingRestBottom(3, 1, null, null, null, "Forward", -1,
				"Fire", null, true);
	}

	@Test
	void aPerElementQuotaIsNotReadAsAnAlternation() {
		// Shantotto 14-067H: two separate allowances, not one card qualifying on either Element.
		// Claiming it here would let a player take two Wind cards and no Earth one.
		//
		// It is not asserted unparsed, because it is not: the compound-sentence fallback already
		// misreads its second sentence as a return-a-named-card and has done all along. That is a
		// separate, pre-existing gap; what this pins is that widening the Element list did not
		// make it worse by handing the text to the reveal.
		assertNotEquals("RevealTopNElementToHand", ActionResolver.matchedPatternName(
				"Reveal the top 5 cards of your deck. Add up to 1 Wind card and up to 1 Earth card "
				+ "among them to your hand and return the other cards to the bottom of your deck "
				+ "in any order.", null),
				"a per-Element quota is a different effect and must not reach this pattern");
	}

	@Test
	void arcIsAttributedToTheElementReveal() {
		assertEquals("RevealTopNElementToHand", ActionResolver.matchedPatternName(ARC_18_035R, null));
	}

	// =========================================================================================
	// Dyne 25-064C: "When Dyne enters the field, choose 1 Forward opponent controls. If you
	// control 5 or more Backups, Dyne and the chosen Forward deal damage equal to their
	// respective power to the other."  (Effect wiring.)
	//
	// The exchange itself was already wired for the eleven ungated printings (Jecht 22-009H,
	// Prishe 17-074L, Roche 29-076H and the rest). Dyne is the one that gates it on a Backup
	// count, and the gate had to go inside the followup pattern rather than ahead of it: the
	// source-name group is lazy, so left alone it swallowed "If you control 5 or more Backups,
	// Dyne", failed the name check, and the followup went unclaimed — a card that chose a Forward
	// and then did nothing to it.
	//
	// The choice is not gated, only the damage. A legal target must still be chosen, which is
	// what "when chosen by your opponent's abilities" watchers on the other side react to.
	// =========================================================================================

	private static final String DYNE_25_064C =
			"choose 1 Forward opponent controls. If you control 5 or more Backups, Dyne and the "
			+ "chosen Forward deal damage equal to their respective power to the other.";

	/** Drives Dyne with {@code backups} Backups on his controller's field. */
	private static GameContext runDyneWithBackups(int backups) {
		CardData dyne = makeForwardWithText("Dyne", "Earth", 5, 9000, DYNE_25_064C);
		ForwardTarget chosen = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.countSelfFieldCards(false, true, false, null, null)).thenReturn(backups);
		when(ctx.powerOf(dyne)).thenReturn(9000);
		when(ctx.fieldSlotOf(dyne)).thenReturn(OWN_FORWARD_0);   // he deals his share, so he is still there
		when(ctx.effectiveTargetPower(any())).thenReturn(7000);
		Consumer<GameContext> fn = ActionResolver.parse(DYNE_25_064C, dyne);
		assertNotNull(fn, "must parse: " + DYNE_25_064C);
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void dyneTradesBlowsOnFiveBackups() {
		GameContext ctx = runDyneWithBackups(5);
		verify(ctx).damageTarget(any(), eq(9000));                  // Dyne's power, onto the Forward
		verify(ctx).damageTarget(OWN_FORWARD_0, 7000);              // and the Forward's, back onto Dyne
	}

	@Test
	void dyneTradesNoBlowsOnFour() {
		GameContext ctx = runDyneWithBackups(4);
		verify(ctx, never()).damageTarget(any(), anyInt());
		verify(ctx, never()).damageFieldForwardByName(anyString(), anyInt());
	}

	@Test
	void theForwardIsStillChosenWhenTheGateIsUnmet() {
		GameContext ctx = runDyneWithBackups(0);
		// The selection is what the preloaded-target stub answers, so the ability asking for it at
		// all is the observable part: a gate hoisted above the choice would never have asked.
		verify(ctx).consumePreloadedTargets();
	}

	@Test
	void theUngatedPrintingsStillTradeUnconditionally() {
		// Jecht 22-009H, and the ten beside him. Backups: none.
		CardData jecht = makeForwardWithText("Jecht", "Fire", 5, 9000, "");
		String effect = "choose 1 Forward opponent controls. Jecht and the chosen Forward deal "
				+ "damage equal to their respective power to the other.";
		ForwardTarget chosen = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.countSelfFieldCards(anyBoolean(), anyBoolean(), anyBoolean(), any(), any())).thenReturn(0);
		when(ctx.powerOf(jecht)).thenReturn(9000);
		when(ctx.fieldSlotOf(jecht)).thenReturn(OWN_FORWARD_0);   // still there to deal his share
		when(ctx.effectiveTargetPower(any())).thenReturn(5000);

		ActionResolver.parse(effect, jecht).accept(ctx);

		verify(ctx).damageTarget(chosen, 9000);
		verify(ctx).damageTarget(OWN_FORWARD_0, 5000);
	}

	@Test
	void dyneIsAttributedToTheGatedExchange() {
		CardData dyne = makeForwardWithText("Dyne", "Earth", 5, 9000, DYNE_25_064C);
		assertEquals("ChooseCharacter / MutualPowerDamageIfBackups",
				ActionResolver.fullDescription(DYNE_25_064C, dyne),
				"a bare MutualPowerDamage would not say the exchange is conditional at all");
	}

	// =========================================================================================
	// Mira 4-137L: "When a Monster you control is put from the field into the Break Zone, you may
	// dull Mira if it is active. If you do so, search for a Monster with the same name and add it
	// to your hand."  (Effect wiring.)
	//
	// Two halves, neither of which existed. The cost is a self-dull gated on being active — the
	// same shape as the self-break family, so it is dispatched beside it rather than through
	// parse(), which cannot pay a cost. Yuna 1-214S is the other printing and came with it.
	//
	// The payoff names no card: "the same name" is the Monster whose departure fired the trigger,
	// so it joins the two effects that already read that card (Lunafreya 8-132L, Gogo 24-022H).
	// Only the name is copied off it — the type stays the one the sentence prints.
	// =========================================================================================

	private static final String MIRA_4_137L =
			"dull Mira if it is active. If you do so, search for a Monster with the same name and "
			+ "add it to your hand.";

	@Test
	void mirasPayoffSearchesOnTheBrokenCardsNameForTheTypeItPrints() {
		Consumer<GameContext> fn = ActionResolver.parse(
				"search for a Monster with the same name and add it to your hand.", null);
		assertNotNull(fn, "the payoff has to parse on its own — the executor runs it through parse()");
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		// Monsters only: a Monster's departure fetches a Monster, not anything sharing its name.
		verify(ctx).searchDeckMatchingTriggeringBrokenCardName(false, false, true, false, "hand", 1);
	}

	@Test
	void thePayoffIsNotReadAsAPlainMonsterSearch() {
		assertEquals("SearchMatchingBrokenCard", ActionResolver.matchedPatternName(
				"search for a Monster with the same name and add it to your hand.", null),
				"SearchDeck here would drop the name — the one thing the sentence is about");
	}

	@Test
	void magicPotsCostPaidVersionIsLeftAlone() {
		// 4-094R Magic Pot spells the source out because there the Break Zone card is an action
		// ability's cost, not a trigger's event: no trigger is resolving, so the trigger-card
		// search would find no card and quietly fetch nothing. It has its own cost-keyed reading.
		assertEquals("SearchForwardKeyedToBzCostForward", ActionResolver.matchedPatternName(
				"Search for 1 Forward with the same name as the Forward you put into the Break "
				+ "Zone and play it onto the field.", null),
				"the cost-paid wording must not reach the trigger-card search");
	}

	@Test
	void theChosenCardSearchesAreNotClaimedByTheTriggerCardOne() {
		// Relm 12-106R, Alisaie 23-078C and Chaos 27-052H all search on the name of a card the
		// player has just chosen, which the choose chain resolves for itself. Nothing in either
		// sentence says which card "the same name" points at -- only the article differs, and it
		// is what this parser is held to.
		assertNull(ActionResolver.parse(
				"Search for 1 Character with the same name and add it to your hand.", null),
				"the numeral form belongs to the chosen-card family");

		CardData chaos = makeForwardWithText("Chaos, Walker of the Wheel", "Dark", 6, 10000, "");
		String chaosEffect = "Choose 1 Character without 《Multicard》 you control. Remove it "
				+ "from the game. Search for 1 Character with the same name and add it to your hand.";
		assertEquals("ChooseCharacter / RemoveFromGame + SearchMatchingChosen",
				ActionResolver.fullDescription(chaosEffect, chaos),
				"the tail must still reach the chosen-card search, not the trigger-card one");
	}

	@Test
	void miraAndYunaAreBothDispatchedByTheSelfDullExecutor() {
		CardData mira = makeForwardWithText("Mira", "Water", 2, 5000,
				"When a Monster you control is put from the field into the Break Zone, you may "
				+ "dull Mira if it is active. If you do so, search for a Monster with the same "
				+ "name and add it to your hand.");
		AutoAbility miraFa = mira.autoAbilities().get(0);
		assertEquals(MIRA_4_137L, miraFa.effectText());
		assertTrue(AutoAbilityTriggers.dispatchedByTriggers(miraFa, mira),
				"parse() cannot pay the dull, so the reports have to be told the executor claims it");

		CardData yuna = makeForwardWithText("Yuna", "Water", 3, 7000,
				"When you cast a Summon, you may dull Yuna if it is active. If you do so, draw 1 "
				+ "card. This effect will trigger only once per turn.");
		AutoAbility yunaFa = yuna.autoAbilities().get(0);
		assertTrue(AutoAbilityTriggers.dispatchedByTriggers(yunaFa, yuna),
				"1-214S is the other printing of the shape and rides along");
	}

	@Test
	void aSelfDullWhoseSubEffectIsUnknownIsNotClaimed() {
		// The predicate mirrors what the executor requires: an unparseable payoff means the
		// executor would pay the dull and drop it, so the reports must not call it working.
		CardData probe = makeForwardWithText("Probe", "Water", 2, 5000,
				"When you cast a Summon, you may dull Probe if it is active. If you do so, "
				+ "flumph the widget.");
		assertFalse(AutoAbilityTriggers.dispatchedByTriggers(probe.autoAbilities().get(0), probe));
	}

	// =========================================================================================
	// Sol (FFBE) 18-106H: "At the beginning of the Attack Phase during each player's turn, select
	// 1 of the 3 following actions. If you have received 5 points of damage or more, select up to
	// 3 of the 3 following actions instead."  (Effect wiring and board behaviour.)
	//
	// Two gaps. The count upgrade was gated on a Backup/Character count or on the opponent's hand
	// size, never on damage taken — which is the largest of the three families (eight cards).
	//
	// And the third option, "During this turn, your opponent cannot cast Summons", was left
	// unimplemented on purpose: the only nearby effect was Vayne 28-117H's total ban, and reading
	// this as that one would have barred every card. It needs its own gate because the total ban
	// is answered without a card in hand and a type ban cannot be.
	// =========================================================================================

	private static final String SOL_18_106H =
			"select 1 of the 3 following actions. If you have received 5 points of damage or more, "
			+ "select up to 3 of the 3 following actions instead. "
			+ "\"Until the end of the turn, all the Forwards you control gain +1000 power and Brave.\" "
			+ "\"All the Forwards opponent controls lose 2000 power until the end of the turn.\" "
			+ "\"During this turn, your opponent cannot cast Summons.\"";

	private static final String SOL_SUMMON_BAN = "During this turn, your opponent cannot cast Summons.";

	/** Runs Sol's modal ability with {@code damage} points taken; returns {select count, upTo}. */
	private static int[] runSolWithDamage(int damage) {
		CardData sol = makeForwardWithText("Sol (FFBE)", "Dark", 3, 9000, "");
		GameContext ctx = mock(GameContext.class);
		when(ctx.selfDamageCount()).thenReturn(damage);
		when(ctx.chooseActions(any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());
		ActionResolver.parse(SOL_18_106H, sol).accept(ctx);

		ArgumentCaptor<Integer> count = ArgumentCaptor.forClass(Integer.class);
		ArgumentCaptor<Boolean> upTo  = ArgumentCaptor.forClass(Boolean.class);
		verify(ctx).chooseActions(any(), any(), count.capture(), upTo.capture());
		return new int[]{count.getValue(), upTo.getValue() ? 1 : 0};
	}

	@Test
	void solOffersOneActionBelowFiveDamage() {
		assertArrayEquals(new int[]{1, 0}, runSolWithDamage(4),
				"under the threshold it is the printed \"select 1\", and not an \"up to\"");
	}

	@Test
	void solOffersUpToThreeAtFiveDamage() {
		assertArrayEquals(new int[]{3, 1}, runSolWithDamage(5), "\"or more\" starts at five");
		assertArrayEquals(new int[]{3, 1}, runSolWithDamage(7), "and does not stop above it");
	}

	// =========================================================================================
	// 19-045H Sophie: "When Sophie enters the field, select up to the same number of the 3
	// following actions as the Forwards you control other than Sophie."
	//
	// The count variant of the modal header. Every other printing states a number; Sophie's is a
	// board count read when the ability resolves, and capped at the option count — the options are
	// a menu and the selection dialog is checkboxes, so each can be taken once and a count above 3
	// buys nothing.
	//
	// Two separate things had to change for her. The header shape is new to SELECT_FOLLOWING_ACTIONS,
	// and it is also new to CardData's SELECT_ACTIONS_JOINER, which is what glues the quoted options
	// onto the header before the resolver ever sees them. Until the joiner knew the shape her effect
	// text arrived with no options at all, so the ability read as unparsed for a reason that had
	// nothing to do with the resolver.
	//
	// All three of her options already parsed on their own.
	// =========================================================================================

	private static final String SOPHIE_19_045H =
			"select up to the same number of the 3 following actions as the Forwards you control "
			+ "other than Sophie. \"Choose 1 Monster. Break it.\" "
			+ "\"Activate all the Backups you control.\" "
			+ "\"Until the end of the turn, Sophie gains +2000 power and Haste.\"";

	/** Runs Sophie with {@code others} Forwards controlled besides herself. */
	private static int[] runSophieWith(int others) {
		CardData sophie = makeForwardWithText("Sophie", "Wind", 4, 7000, "");
		GameContext ctx = mock(GameContext.class);
		when(ctx.countSelfFieldCardsExcluding(true, false, false, sophie)).thenReturn(others);
		when(ctx.chooseActions(any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());
		ActionResolver.parse(SOPHIE_19_045H, sophie).accept(ctx);

		ArgumentCaptor<Integer> count = ArgumentCaptor.forClass(Integer.class);
		ArgumentCaptor<Boolean> upTo  = ArgumentCaptor.forClass(Boolean.class);
		verify(ctx).chooseActions(any(), any(), count.capture(), upTo.capture());
		return new int[]{count.getValue(), upTo.getValue() ? 1 : 0};
	}

	@Test
	void sophieNamesAllThreeOptionsAndTheCountThatBuysThem() {
		CardData sophie = makeForwardWithText("Sophie", "Wind", 4, 7000, "");
		assertEquals("SelectFollowingActions(up to FieldCount of 3: ChooseCharacter / Break "
				+ "| AllFieldEffect | StandalonePowerBoostUntil)",
				ActionResolver.fullDescription(SOPHIE_19_045H, sophie));
	}

	@Test
	void sophiesOptionsSurviveTheJoinerAndReachTheResolver() {
		// The half that had nothing to do with the resolver: CardData has to hand the header its
		// three quoted options, or the ability arrives as a header alone.
		AutoAbility etf = CardData.parseAutoAbilities(
				"When Sophie enters the field, select up to the same number of the 3 following "
				+ "actions as the Forwards you control other than Sophie.[[br]]   "
				+ "\"Choose 1 Monster. Break it.\"[[br]]   "
				+ "\"Activate all the Backups you control.\"[[br]]   "
				+ "\"Until the end of the turn, Sophie gains +2000 power and Haste.\"").get(0);

		CardData sophie = makeForwardWithText("Sophie", "Wind", 4, 7000, "");
		GameContext ctx = mock(GameContext.class);
		when(ctx.countSelfFieldCardsExcluding(true, false, false, sophie)).thenReturn(2);
		when(ctx.chooseActions(any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());
		ActionResolver.parse(etf.effectText(), sophie).accept(ctx);

		ArgumentCaptor<List<String>> actions = ArgumentCaptor.forClass(List.class);
		verify(ctx).chooseActions(any(), actions.capture(), anyInt(), anyBoolean());
		assertEquals(3, actions.getValue().size(), "all three options reach the selection");
	}

	@Test
	void sophieBuysOneActionPerOtherForwardAndAlwaysAsAnUpTo() {
		assertArrayEquals(new int[]{2, 1}, runSophieWith(2));
		assertArrayEquals(new int[]{1, 1}, runSophieWith(1));
	}

	@Test
	void sophieIsCappedAtTheNumberOfOptionsSheOffers() {
		// The point of the cap: the options are a menu, not a pool, so a fifth Forward buys nothing
		// and the dialog must not ask for picks that do not exist.
		assertArrayEquals(new int[]{3, 1}, runSophieWith(5), "five others, three options");
	}

	@Test
	void sophieAloneOffersNoChoiceAtAll() {
		// Not "up to 0" — the dialog is never shown, because there is nothing it could return.
		CardData sophie = makeForwardWithText("Sophie", "Wind", 4, 7000, "");
		GameContext ctx = mock(GameContext.class);
		when(ctx.countSelfFieldCardsExcluding(true, false, false, sophie)).thenReturn(0);

		ActionResolver.parse(SOPHIE_19_045H, sophie).accept(ctx);

		verify(ctx, never()).chooseActions(any(), any(), anyInt(), anyBoolean());
	}

	@Test
	void theExclusionIsTheCardItselfAndNotEverythingWithItsName() {
		// Against a real board, because a mock cannot tell the two readings apart: CardData is a
		// record, so a second copy of one printing is equals() to the first, and a name filter
		// cannot distinguish them while an identity test can.
		//
		// The two copies are not both put on the field — the game's uniqueness rule forbids a player
		// controlling two Sophies, which is why the readings never disagree at the table. The twin
		// is used as the card handed to the filter: equal to the one standing there, and not it.
		MainWindow mw = new MainWindow();
		CardData sophie = makeForwardWithText("Sophie", "Wind", 4, 7000, "");
		CardData twin   = makeForwardWithText("Sophie", "Wind", 4, 7000, "");
		assertNotEquals(sophie, twin, "two copies of one printing are two cards");
		for (CardData c : List.of(sophie, makeForward("Ally A", "Wind", 2, 5000),
								  makeForward("Ally B", "Wind", 2, 5000)))
			placeP1Forward(mw, c);
		GameContext ctx = mw.buildGameContext(true);

		assertEquals(2, ctx.countSelfFieldCardsExcluding(true, false, false, sophie),
				"the card resolving the ability is left out");
		assertEquals(3, ctx.countSelfFieldCardsExcluding(true, false, false, twin),
				"an equal copy that is not it leaves out nothing — which a name filter could not say");
	}

	@Test
	void aCountSourceThisCannotReadDeclinesTheWholeAbility() {
		// Neither a board count nor a counter pile. Defaulting to some number the card does not
		// print would be worse than reporting the ability unread.
		assertNull(ActionResolver.parse(
				"select up to the same number of the 3 following actions as the cards in your "
				+ "opponent's hand. \"Draw 1 card.\" \"Draw 2 cards.\" \"Draw 3 cards.\"",
				makeForwardWithText("Whoever", "Ice", 2, 5000, "")));
	}

	@Test
	void aCounterPileOnSomebodyElseIsNotACountThisCanRead() {
		// The pile has to be the source's own — there is no other card for the count to reach.
		assertNull(ActionResolver.parse(
				"select up to the same number of the 3 following actions as Development Counters "
				+ "placed on Scarlet. \"Draw 1 card.\" \"Draw 2 cards.\" \"Draw 3 cards.\"",
				makeForwardWithText("Somebody Else", "Ice", 2, 5000, "")));
	}

	// =========================================================================================
	// 16-031R Scarlet: "When a Development Counter is placed on Scarlet, select up to the same
	// number of the 3 following actions as Development Counters placed on Scarlet. This effect will
	// trigger only once per turn."
	//
	// Sophie's header over a counter pile, and four separate things had to give before the resolver
	// ever mattered:
	//
	//  - The trigger did not exist. "When a Development Counter is placed on Scarlet" is the only
	//    trigger in the corpus whose subject is not a card — the counter is the subject and the
	//    watching card is the object — so parseAutoAbilities returned nothing at all for her.
	//  - Her three options share one [[br]] instead of taking one each, which the joiner's option
	//    half did not admit, so only the first would have been carried onto the header.
	//  - "This effect will trigger only once per turn." sits between the header and the options, so
	//    once the options are joined on it is no longer the last sentence and the anchored strip
	//    could not see it.
	//  - The count source is a counter pile rather than a board count.
	//
	// All three of her options already parsed on their own.
	// =========================================================================================

	private static final String SCARLET_16_031R_TEXT =
			"When a Development Counter is placed on Scarlet, select up to the same number of the 3 "
			+ "following actions as Development Counters placed on Scarlet. This effect will "
			+ "trigger only once per turn.[[br]]   \"Choose up to 2 Characters. Dull them.\" "
			+ "\"Choose 1 Character. Freeze it.\" "
			+ "\"Your opponent discards 1 card from their hand.\"";

	private static AutoAbility scarletTrigger() {
		return CardData.parseAutoAbilities(SCARLET_16_031R_TEXT).get(0);
	}

	@Test
	void scarletsCounterTriggerIsReadWithAllThreeOptionsAndItsOncePerTurn() {
		AutoAbility fa = scarletTrigger();
		assertEquals("counter placed", fa.trigger());
		assertEquals("a Development Counter", fa.triggerCard(),
				"the subject is the counter, which is where its name is read back from");
		assertTrue(fa.oncePerTurn(), "the restriction sits mid-effect and still has to be seen");
		assertFalse(fa.effectText().contains("trigger only"),
				"and is taken out of the effect rather than left for the resolver to trip over");
		assertEquals("SelectFollowingActions(up to CounterCount of 3: ChooseCharacter / Dull "
				+ "| ChooseCharacter / Freeze | OpponentDiscard)",
				ActionResolver.fullDescription(fa.effectText(),
						makeForwardWithText("Scarlet", "Ice", 2, 5000, "")));
	}

	@Test
	void scarletBuysOneActionPerCounterOnHer() {
		CardData scarlet = makeForwardWithText("Scarlet", "Ice", 2, 5000, "");
		GameContext ctx = mock(GameContext.class);
		when(ctx.getCounters(scarlet, "Development")).thenReturn(2);
		when(ctx.chooseActions(any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());

		ActionResolver.parse(scarletTrigger().effectText(), scarlet).accept(ctx);

		verify(ctx).chooseActions(any(), any(), eq(2), eq(true));
	}

	@Test
	void scarletIsCappedAtHerThreeOptionsHoweverHighThePileGets() {
		CardData scarlet = makeForwardWithText("Scarlet", "Ice", 2, 5000, "");
		GameContext ctx = mock(GameContext.class);
		when(ctx.getCounters(scarlet, "Development")).thenReturn(7);
		when(ctx.chooseActions(any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());

		ActionResolver.parse(scarletTrigger().effectText(), scarlet).accept(ctx);

		verify(ctx).chooseActions(any(), any(), eq(3), eq(true));
	}

	/** Scarlet carrying her real abilities, for the end-to-end placement tests. */
	private static CardData scarletCard() {
		return new CardData(null, "Scarlet", "Ice", 2, 5000, "Forward", false, 0,
				false, false, Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(SCARLET_16_031R_TEXT),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, SCARLET_16_031R_TEXT);
	}

	/** True once Scarlet's trigger has resolved this turn — what the once-per-turn ledger records. */
	private static boolean scarletHasFired(MainWindow mw, CardData scarlet) {
		return mw.usedOncePerTurnAbilities.getOrDefault(scarlet, Set.of())
				.contains(scarletTrigger().effectText());
	}

	@Test
	void placingACounterOnScarletFiresHerTrigger() {
		// End to end through the real placement route, which is what the trigger hangs off.
		//
		// On P2's side, because the selection is a modal dialog from P1's seat and a test has
		// nobody to answer it. The evidence is the once-per-turn ledger rather than a board effect:
		// her first option is an "up to" choose, so whether anything is actually dulled is the AI's
		// call, while reaching the ledger at all means the trigger fired and resolved.
		MainWindow mw = new MainWindow();
		CardData scarlet = scarletCard();
		placeP2Forward(mw, scarlet);
		placeP1Forward(mw, makeForward("Victim", "Fire", 3, 7000));

		GameContext ctx = mw.buildGameContext(false);
		assertFalse(scarletHasFired(mw, scarlet), "nothing has happened yet");

		ctx.placeCounters(scarlet, "Development", 1);

		assertEquals(1, mw.gameState.getCounters(scarlet, "Development"));
		assertTrue(scarletHasFired(mw, scarlet), "placing the counter fired her");
	}

	@Test
	void aCounterOfAnotherNameIsNotScarletsTrigger() {
		MainWindow mw = new MainWindow();
		CardData scarlet = scarletCard();
		placeP2Forward(mw, scarlet);
		placeP1Forward(mw, makeForward("Victim", "Fire", 3, 7000));

		mw.buildGameContext(false).placeCounters(scarlet, "Monster", 1);

		assertEquals(1, mw.gameState.getCounters(scarlet, "Monster"), "the counter still landed");
		assertFalse(scarletHasFired(mw, scarlet),
				"but a Monster Counter is not a Development Counter, so nothing fired");
	}

	@Test
	void aSecondCounterInTheSameTurnDoesNotFireHerAgain() {
		// "This effect will trigger only once per turn." — the restriction that had to be found
		// mid-effect, doing the job it was found for.
		MainWindow mw = new MainWindow();
		CardData scarlet = scarletCard();
		placeP2Forward(mw, scarlet);
		placeP1Forward(mw, makeForward("Victim", "Fire", 3, 7000));
		GameContext ctx = mw.buildGameContext(false);

		ctx.placeCounters(scarlet, "Development", 1);
		int firedAfterFirst = mw.gameState.getCounters(scarlet, "Development");
		ctx.placeCounters(scarlet, "Development", 1);

		assertEquals(1, firedAfterFirst);
		assertEquals(2, mw.gameState.getCounters(scarlet, "Development"),
				"the second counter is still placed — only the trigger is spent");
	}

	@Test
	void thePrintedNumberFormIsUntouched() {
		// The control for widening the header: a stated count still reads as a stated count, and
		// still says so in the description.
		assertEquals("SelectFollowingActions(1 of 2: DrawCards | GainCrystal)",
				ActionResolver.fullDescription(
						"select 1 of the 2 following actions. \"Draw 1 card.\" \"Gain 《C》.\"", null));
	}

	@Test
	void ultimeciasThresholdWithoutOrMoreReadsTheSameWay() {
		// 7-133S prints "If you have received 6 points of damage" and means at least six, the way
		// every damage threshold in the game does.
		CardData ultimecia = makeForwardWithText("Ultimecia", "Dark", 5, 9000, "");
		String text = "select 1 of the 3 following actions. If you have received 6 points of "
				+ "damage, select up to 2 of the 3 following actions instead. "
				+ "\"Draw 1 card.\" \"Draw 2 cards.\" \"Draw 3 cards.\"";
		GameContext ctx = mock(GameContext.class);
		when(ctx.selfDamageCount()).thenReturn(6);
		when(ctx.chooseActions(any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());
		ActionResolver.parse(text, ultimecia).accept(ctx);

		verify(ctx).chooseActions(any(), any(), eq(2), eq(true));
	}

	@Test
	void solsThirdActionBansTheOpponentsSummonsAndNothingElse() {
		MainWindow mw = new MainWindow();
		CardData summon = makeSummon("Shiva", "Ice", 3, "");
		assertFalse(mw.summonCastBlocked(summon, true), "nothing bars P1 to begin with");

		resolveAsP2(mw, SOL_SUMMON_BAN, makeForward("Sol (FFBE)", "Dark", 3, 9000));

		assertTrue(mw.summonCastBlocked(summon, true), "the ban binds the resolving player's opponent");
		assertFalse(mw.summonCastBlocked(summon, false), "and only them");
		assertFalse(mw.p1CastLimitReached(), "Characters are untouched — this bans one card type");
	}

	// =========================================================================================
	// 5-075L Wol's fourth option: "All Forwards cannot be chosen by Summons' EX Bursts or
	// Characters' EX Bursts this turn."
	//
	// An EX Burst belongs to a Summon or to a Character, so naming both is the card spelling out
	// "every EX Burst" — which is why this is one blanket rather than two shields combined.
	//
	// And why it is its own flag rather than a seed for the Summon and ability shields beside it:
	// those stop a Summon or an ability outright, and Wol stops neither. An ordinarily cast Summon
	// still chooses whatever it likes; only the EX Burst route is closed. 21-061H Ursula's narrower
	// "the Forwards you control cannot be chosen by EX Bursts" goes through the older shield and is
	// left alone here.
	//
	// Held as a flag rather than as the Forwards standing when it resolved, because the sentence is
	// about Forwards and not about that particular set of them.
	// =========================================================================================

	private static final String WOL_5_075L_EX_BURST_BAN =
			"All Forwards cannot be chosen by Summons' EX Bursts or Characters' EX Bursts this turn.";

	@Test
	void wolNamesAllFourOfHisOptions() {
		assertEquals("SelectFollowingActions(up to 2 of 4: ChooseCharacter / KeywordGrant "
				+ "| ChooseCharacter / PowerBoost | ChooseCharacter / Damage "
				+ "| AllForwardsCannotBeChosenByExBursts)",
				ActionResolver.fullDescription(
						"select up to 2 of the 4 following actions. "
						+ "\"Choose 1 Forward. It gains Brave until the end of the turn.\" "
						+ "\"Choose 1 Forward. It gains +2000 power until the end of the turn.\" "
						+ "\"Choose 1 dull Forward. Deal it 3000 damage.\" "
						+ "\"" + WOL_5_075L_EX_BURST_BAN + "\"", null));
	}

	@Test
	void anExBurstCanChooseNoForwardOnEitherFieldAfterWolResolves() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Mine", "Earth", 3, 7000));
		placeP2Forward(mw, makeForward("Theirs", "Fire", 3, 7000));
		assertTrue(aChooseFindsAForward(mw, true), "an EX Burst finds a Forward to begin with");

		resolveAsP2(mw, WOL_5_075L_EX_BURST_BAN, makeForward("Wol", "Earth", 4, 8000));

		assertFalse(aChooseFindsAForward(mw, true),
				"no Forward on either field is left for an EX Burst to choose");
	}

	@Test
	void anOrdinaryCastStillChoosesFreely() {
		// The whole reason this is not the Summon shield: Wol closes the EX Burst route and no
		// other. A Summon cast from hand is untouched.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Mine", "Earth", 3, 7000));
		placeP2Forward(mw, makeForward("Theirs", "Fire", 3, 7000));

		resolveAsP2(mw, WOL_5_075L_EX_BURST_BAN, makeForward("Wol", "Earth", 4, 8000));

		assertTrue(aChooseFindsAForward(mw, false),
				"a choose that is not an EX Burst resolves as it always did");
	}

	@Test
	void aForwardArrivingAfterwardsIsCoveredToo() {
		// A snapshot of the Forwards standing at resolution would let the next one through.
		MainWindow mw = new MainWindow();
		resolveAsP2(mw, WOL_5_075L_EX_BURST_BAN, makeForward("Wol", "Earth", 4, 8000));

		placeP1Forward(mw, makeForward("Latecomer", "Earth", 3, 7000));

		assertFalse(aChooseFindsAForward(mw, true));
	}

	@Test
	void theBanLastsExactlyAsLongAsTheFlagDoes() {
		// The sweep itself runs inside onNextPhase, which a test cannot drive headlessly, so what
		// is pinned here is that nothing else holds the ban up: clear the flag and every Forward is
		// choosable again. The flag is cleared beside cannotBeChosenBySummons and its siblings, in
		// both of the places those are cleared.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Mine", "Earth", 3, 7000));
		resolveAsP2(mw, WOL_5_075L_EX_BURST_BAN, makeForward("Wol", "Earth", 4, 8000));
		assertTrue(mw.forwardsCannotBeChosenByExBurstThisTurn);
		assertFalse(aChooseFindsAForward(mw, true));

		mw.forwardsCannotBeChosenByExBurstThisTurn = false;

		assertTrue(aChooseFindsAForward(mw, true), "\"this turn\" means this turn");
	}

	@Test
	void bothHalvesOfTheWordingAreRequired() {
		// A printing naming only one kind of EX Burst would be a narrower card, and reading it here
		// would silently make it the wider one.
		assertNull(ActionResolver.parse(
				"All Forwards cannot be chosen by Summons' EX Bursts this turn.", null));
	}

	@Test
	void everyCastRouteAsksTheSameQuestion() {
		// The Playable Cards dialog (Break Zone and removed-from-game borrowed casts) used to
		// open-code the field-ability prohibition on its own, so a turn ban added beside it would
		// have bound the hand and not that menu. Both now read one method.
		MainWindow mw = new MainWindow();
		assertFalse(mw.summonCastingBanned(true), "nothing bars P1 to begin with");

		resolveAsP2(mw, SOL_SUMMON_BAN, makeForward("Sol (FFBE)", "Dark", 3, 9000));

		assertTrue(mw.summonCastingBanned(true));
		assertFalse(mw.summonCastingBanned(false), "and only the opponent");
	}

	@Test
	void theSummonBanEndsWithTheTurn() {
		MainWindow mw = new MainWindow();
		resolveAsP2(mw, SOL_SUMMON_BAN, makeForward("Sol (FFBE)", "Dark", 3, 9000));

		mw.turnPhases().runEndPhase(false, () -> { });

		assertFalse(mw.summonCastBlocked(makeSummon("Shiva", "Ice", 3, ""), true),
				"\"during this turn\" ends when the turn does");
	}

	@Test
	void theTotalBanAndTheSummonBanStayApart() {
		CardData probe = makeForward("Probe", "Dark", 4, 9000);
		assertEquals("OpponentCannotCastSummons",
				ActionResolver.matchedPatternName(SOL_SUMMON_BAN, probe));
		assertEquals("OpponentCannotCastAnyCards", ActionResolver.matchedPatternName(
				"During this turn, your opponent cannot cast any cards.", probe));
	}

	// =========================================================================================
	// Shantotto 14-067H, Terra 27-014H, Cindy 27-063H: "Reveal the top N cards of your deck. Add
	// up to 1 [Element] card and up to 1 [Element] card among them to your hand and [return the
	// other cards to the bottom | put the rest into the Break Zone]."  (Effect wiring and board
	// behaviour.)
	//
	// All three fell to parse()'s compound-sentence fallback, which read the second sentence as a
	// request to return a card NAMED "up to 1 Wind card and up to 1 Earth card among them" and
	// looked for it on the field. The reveal never happened, nothing was ever added, and the
	// effect reported success — the same fallback bug the rest-to-Break-Zone family was written
	// to close, still open for this shape.
	//
	// One allowance per Element, not one count over an Element list: reveal two Wind cards and no
	// Earth one and you take a single card. And because Elements are not mutually exclusive the
	// way card types are, a Wind/Earth multicard fills either allowance but spends only one —
	// which is what makes eligibility a matching question rather than a per-card test.
	// =========================================================================================

	private static final String SHANTOTTO_14_067H =
			"reveal the top 5 cards of your deck. Add up to 1 Wind card and up to 1 Earth card "
			+ "among them to your hand and return the other cards to the bottom of your deck in "
			+ "any order.";
	private static final String TERRA_27_014H =
			"reveal the top 2 cards of your deck. Add up to 1 Fire card and up to 1 Wind or "
			+ "Lightning card among them to your hand and put the rest of the cards into the "
			+ "Break Zone.";

	@Test
	void theQuotaRevealsParseAsThemselvesRatherThanAsAFieldLookup() {
		assertEquals("RevealTopNAddPerElementQuota",
				ActionResolver.matchedPatternName(SHANTOTTO_14_067H, null),
				"ReturnNamedToHand meant the reveal was being dropped entirely");
		assertEquals("RevealTopNAddPerElementQuota",
				ActionResolver.matchedPatternName(TERRA_27_014H, null));
	}

	@Test
	void shantottoSendsTwoSingleElementQuotasToTheBottomArm() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(SHANTOTTO_14_067H, null).accept(ctx);

		verify(ctx).revealTopAddPerElementQuota(5,
				List.of(new RevealQuota(1, "Wind"), new RevealQuota(1, "Earth")), false);
	}

	@Test
	void terraKeepsTheAlternationInsideTheSecondQuota() {
		// "up to 1 Wind or Lightning card" is one allowance either Element fills — a disjunction
		// inside a quota, where the list of quotas is a conjunction. Both levels have to survive.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(TERRA_27_014H, null).accept(ctx);

		verify(ctx).revealTopAddPerElementQuota(2,
				List.of(new RevealQuota(1, "Fire"), new RevealQuota(1, "Wind|Lightning")), true);
	}

	@Test
	void theFlatElementRevealStillClaimsItsOwnTexts() {
		// Arc 18-035R's "Add 1 Fire, Earth or Water card" is one allowance any of the three fills.
		// The quota parser sits ahead of it in the chain and must not have taken it.
		assertEquals("RevealTopNElementToHand", ActionResolver.matchedPatternName(
				"reveal the top 5 cards of your deck. Add 1 Fire, Earth or Water card among them "
				+ "to your hand and return the other cards to the bottom of your deck in any "
				+ "order.", null));
	}

	// ---- the matching rule: a card fills at most one allowance --------------------------------

	private static final List<RevealQuota> WIND_AND_EARTH =
			List.of(new RevealQuota(1, "Wind"), new RevealQuota(1, "Earth"));

	@Test
	void aSecondCardOfASpentElementIsRefused() {
		CardData wind1 = makeForward("Wind One", "Wind", 3, 5000);
		CardData wind2 = makeForward("Wind Two", "Wind", 4, 7000);

		assertTrue(LookAtDeckDialogs.quotasAdmit(List.of(), wind1, WIND_AND_EARTH));
		assertFalse(LookAtDeckDialogs.quotasAdmit(List.of(wind1), wind2, WIND_AND_EARTH),
				"the one Wind allowance is spent, though the card itself qualifies");
	}

	@Test
	void aMulticardFillsEitherAllowanceButOnlyOne() {
		CardData both = makeForward("Wind Earth", "Wind/Earth", 4, 7000);
		CardData wind = makeForward("Wind One", "Wind", 3, 5000);

		assertTrue(LookAtDeckDialogs.quotasAdmit(List.of(), both, WIND_AND_EARTH));
		assertTrue(LookAtDeckDialogs.quotasAdmit(List.of(both), wind, WIND_AND_EARTH),
				"the multicard moves to the Earth allowance so the Wind one is free");
		assertFalse(LookAtDeckDialogs.quotasAdmit(List.of(both, wind),
				makeForward("Wind Three", "Wind", 2, 3000), WIND_AND_EARTH),
				"but both allowances are now spent between them");
	}

	@Test
	void twoMulticardsCannotBothSitInOneAllowance() {
		// Each fills both allowances, so two of them are legal and three are not — which a
		// per-card eligibility test would never have noticed.
		CardData a = makeForward("Both A", "Wind/Earth", 4, 7000);
		CardData b = makeForward("Both B", "Wind/Earth", 3, 5000);
		CardData c = makeForward("Both C", "Wind/Earth", 2, 3000);

		assertTrue(LookAtDeckDialogs.quotasAdmit(List.of(a), b, WIND_AND_EARTH));
		assertFalse(LookAtDeckDialogs.quotasAdmit(List.of(a, b), c, WIND_AND_EARTH));
	}

	@Test
	void aCardMatchingNoAllowanceIsRefused() {
		assertFalse(LookAtDeckDialogs.quotasAdmit(List.of(),
				makeForward("Icy", "Ice", 3, 5000), WIND_AND_EARTH));
	}

	// ---- the AI's answer ---------------------------------------------------------------------

	@Test
	void theAiTakesTheDearestCardPerAllowance() {
		List<CardData> revealed = List.of(
				makeForward("Cheap Wind", "Wind", 1, 3000),
				makeForward("Dear Wind", "Wind", 5, 9000),
				makeForward("An Earth", "Earth", 3, 5000),
				makeForward("An Ice", "Ice", 6, 9000));

		DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddPerQuotaRestBz(revealed, WIND_AND_EARTH);

		assertEquals(List.of(1, 2), d.toHand(), "the dearer Wind and the only Earth");
		assertEquals(List.of(0, 3), d.toBreak(),
				"the spare Wind and the Ice, which no allowance accepts however dear it is");
	}

	@Test
	void theAiDoesNotStrandItselfBySpendingAnAllowanceACheaperCardNeeded() {
		// The dearest card fills both allowances. Taking it must not cost the Earth card its seat:
		// the greedy is exact here because the legal hauls form a matroid, so the multicard is
		// re-seated rather than blocking.
		CardData both  = makeForward("Dear Both", "Wind/Earth", 9, 9000);
		CardData earth = makeForward("An Earth", "Earth", 2, 5000);

		DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddPerQuotaRestBz(
				List.of(both, earth), WIND_AND_EARTH);

		assertEquals(List.of(0, 1), d.toHand(), "both are taken — one Wind seat, one Earth seat");
		assertTrue(d.toBreak().isEmpty());
	}

	@Test
	void theBottomArmSendsLeftoversUnderTheDeckRatherThanToTheBreakZone() {
		List<CardData> revealed = List.of(
				makeForward("A Wind", "Wind", 3, 5000),
				makeForward("An Ice", "Ice", 3, 5000));

		DeckLookDecision d = LookAtDeckDialogs.cpuRevealAddPerQuotaRestBottom(revealed, WIND_AND_EARTH);

		assertEquals(List.of(0), d.toHand());
		assertEquals(List.of(1), d.toBottom(), "Shantotto returns them to the deck");
		assertTrue(d.toBreak().isEmpty(), "and breaks nothing");
	}

	// ---- end to end against a real deck ------------------------------------------------------

	@Test
	void shantottoFillsHandFromTheRealDeckAndBuriesTheRest() {
		MainWindow mw = new MainWindow();
		CardData wind   = makeForward("A Wind", "Wind", 4, 7000);
		CardData earth  = makeForward("An Earth", "Earth", 3, 5000);
		CardData spare  = makeForward("Spare Wind", "Wind", 1, 3000);
		CardData ice    = makeForward("An Ice", "Ice", 2, 5000);
		CardData buried = makeForward("Buried", "Fire", 2, 5000);
		stackP2Deck(mw, wind, earth, spare, ice, buried);
		mw.gameState.getP2Hand().clear();

		ActionResolver.parse(SHANTOTTO_14_067H, null).accept(mw.buildGameContext(false));

		assertEquals(List.of(wind, earth), mw.gameState.getP2Hand(),
				"one card per allowance; the second Wind does not fill the Earth one");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty(), "Shantotto breaks nothing");
		assertTrue(List.copyOf(mw.gameState.getP2MainDeck()).containsAll(List.of(spare, ice)),
				"the cards nobody took go back under the deck");
	}

	@Test
	void terraFillsHandFromTheRealDeckAndBreaksTheRest() {
		MainWindow mw = new MainWindow();
		CardData fire = makeForward("A Fire", "Fire", 4, 7000);
		CardData ice  = makeForward("An Ice", "Ice", 3, 5000);
		CardData buried = makeForward("Buried", "Fire", 2, 5000);
		stackP2Deck(mw, fire, ice, buried);
		mw.gameState.getP2Hand().clear();

		ActionResolver.parse(TERRA_27_014H, null).accept(mw.buildGameContext(false));

		assertEquals(List.of(fire), mw.gameState.getP2Hand(),
				"the Ice card fills neither the Fire nor the Wind-or-Lightning allowance");
		assertEquals(List.of(ice), mw.gameState.getP2BreakZone());
		assertEquals(List.of(buried), List.copyOf(mw.gameState.getP2MainDeck()),
				"only the top 2 were revealed");
	}

	// =========================================================================================
	// Zargabaath 2-034R: "When Zargabaath enters the field, you may play a Forward of any Element
	// except Ice and of cost 3 or less from your hand onto the field."  (Effect wiring.)
	//
	// The play-from-hand pattern already carried an Element-exclusion group, already wired through
	// to the executor — and it had never once fired. All three printings that state an exclusion
	// are worded "play **a** Forward", and the pattern demanded the numeral "1".
	//
	// Shelke 2-035H and Ghis 2-126R are the other two, and came with it.
	// =========================================================================================

	private static final String ZARGABAATH_2_034R =
			"play a Forward of any Element except Ice and of cost 3 or less from your hand onto the field.";

	@Test
	void zargabaathPlaysAForwardOfAnyElementButIce() {
		Consumer<GameContext> fn = ActionResolver.parse(ZARGABAATH_2_034R, null);
		assertNotNull(fn, "the indefinite article has to parse");
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		// Forwards only, cost 3 or less, and "Ice" as the exclusion rather than as a filter.
		verify(ctx).playCharacterFromHand(true, false, false, 3, "less", -1,
				null, null, null, null, null, false, "Ice", false, null);
	}

	@Test
	void ghisExcludesWaterOnTheSameReading() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(
				"play a Forward of any Element except Water and of cost 3 or less from your hand "
				+ "onto the field.", null).accept(ctx);

		verify(ctx).playCharacterFromHand(true, false, false, 3, "less", -1,
				null, null, null, null, null, false, "Water", false, null);
	}

	@Test
	void theNumeralFormIsUnchanged() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(
				"Play 1 Ice Forward of cost 3 or less from your hand onto the field.", null).accept(ctx);

		verify(ctx).playCharacterFromHand(true, false, false, 3, "less", -1,
				null, null, null, "Ice", null, false, null, false, null);
	}

	@Test
	void zargabaathIsAttributedToPlayFromHand() {
		assertEquals("PlayFromHand", ActionResolver.matchedPatternName(ZARGABAATH_2_034R, null));
	}

	// =========================================================================================
	// Job and Card Name mass power boosts: the job-or-name filter, and the Job-only sweeps beside it.
	//
	// 24-115R Tenzen's three payloads ride the same job-or-name filter; he is tested in
	// LimitBehaviorTest, and the first test here is the narrower text his parser must not take.
	// =========================================================================================

	@Test
	void theNarrowerJobOnlyBoostStillClaimsItsOwnText() {
		assertEquals("AllFieldJobPowerBoost", ActionResolver.matchedPatternName(
				"All the Job Warrior Forwards you control gain +3000 power until the end of the turn.",
				null));
	}

	// ---- the job-or-name filter itself -------------------------------------------------------

	@Test
	void aNameOnlyMassBoostNoLongerBoostsEveryForward() {
		// Rosa 16-063R: "The Card Name Ceodore Forward and Card Name Cecil Forward you control gain
		// +1000 power." A null Job filter answers "any Job, or none", which is right when the Job
		// is the only filter and was disastrous as the left half of an OR — it short-circuited the
		// name test away and every Forward on the field got the boost.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Cecil", "Ice", 3, 7000));
		placeP1Forward(mw, makeForward("Bystander", "Fire", 3, 7000));

		mw.buildGameContext(true).applyMassFieldJobCardNamePowerBoost(
				1000, true, false, false, true, null, "Ceodore|Cecil", null);

		assertEquals(8000, mw.effectiveP1ForwardPower(0), "the named Forward is boosted");
		assertEquals(7000, mw.effectiveP1ForwardPower(1), "and the one nobody named is not");
	}

	@Test
	void aJobOnlyMassBoostIsUnaffectedByTheFix() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeJobForwardWithAutos("Samurai Guy", "Fire", 7000, "Samurai", ""));
		placeP1Forward(mw, makeJobForwardWithAutos("Monk Guy", "Fire", 7000, "Monk", ""));

		mw.buildGameContext(true).applyMassFieldJobCardNamePowerBoost(
				1000, true, false, false, true, "Samurai", null, null);

		assertEquals(8000, mw.effectiveP1ForwardPower(0));
		assertEquals(7000, mw.effectiveP1ForwardPower(1));
	}

	// 10-126R Rikken: "all the Job Sky Pirate Forwards other than Rikken you control gain +2000
	// power until the end of the turn." Each qualifier had a home already — the Job filter on the
	// Job sweep, the exclusion on the general one — and neither pattern took both, so the sentence
	// went unread rather than half-read.
	private static final String RIKKEN_JOB_SWEEP =
			"All the Job Sky Pirate Forwards other than Rikken you control gain +2000 power "
			+ "until the end of the turn.";

	@Test
	void rikkenJobSweepReadsBothTheJobFilterAndTheExclusion() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(RIKKEN_JOB_SWEEP, null);
		assertNotNull(fn, "a Job sweep carrying an exclusion should parse");
		fn.accept(ctx);
		verify(ctx).applyMassFieldJobCardNamePowerBoost(2000, true, false, false, true,
				"Sky Pirate", null, "Rikken");
	}

	@Test
	void rikkenIsNamedByTheJobSweepParser() {
		assertEquals("AllFieldJobPowerBoost", ActionResolver.matchedPatternName(RIKKEN_JOB_SWEEP, null));
	}

	@Test
	void theJobSweepExclusionLeavesTheNamedCardAlone() {
		// Against a real board, not a mock: the argument reaching the primitive proves nothing
		// about the four loops inside it that have to honour it.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeJobForwardWithAutos("Rikken", "Water", 7000, "Sky Pirate", ""));
		placeP1Forward(mw, makeJobForwardWithAutos("Ayde", "Water", 7000, "Sky Pirate", ""));
		placeP1Forward(mw, makeJobForwardWithAutos("Landlubber", "Water", 7000, "Monk", ""));

		mw.buildGameContext(true).applyMassFieldJobCardNamePowerBoost(
				2000, true, false, false, true, "Sky Pirate", null, "Rikken");

		assertEquals(7000, mw.effectiveP1ForwardPower(0), "the excluded card is not boosted");
		assertEquals(9000, mw.effectiveP1ForwardPower(1), "the other Sky Pirate is");
		assertEquals(7000, mw.effectiveP1ForwardPower(2), "and a different Job is untouched");
	}

	// =========================================================================================
	// Vincent 16-024H: "When Vincent enters the field, choose 1 Backup. As long as Vincent is on
	// the field, it does not activate during its controller's Active Phase."  (Effect wiring and
	// board behaviour.)
	//
	// There was no non-activation mechanism at all — the Active Phase activated every dull card
	// that was not frozen, full stop. So this needed the gate as well as the wiring.
	//
	// Warden-held, like Aerith 25-035L's standing silence: bounded by the card that made it still
	// being on the field, so it is a live query rather than anything scheduled. Unei 5-027R prints
	// the same sentence behind a "Dull it.", which puts it in the secondary slot instead.
	//
	// Note whose phase is meant. "Its controller's" is the chosen card's controller, not the
	// warden's, so a lock laid across the board bites on the opponent's own turn.
	// =========================================================================================

	private static final String VINCENT_16_024H =
			"choose 1 Backup. As long as Vincent is on the field, it does not activate during its "
			+ "controller's Active Phase.";

	@Test
	void vincentIsAttributedToTheStandingLock() {
		CardData vincent = makeForwardWithText("Vincent", "Ice", 3, 7000, "");
		assertEquals("ChooseCharacter / DoesNotActivateWhileSourceOnField",
				ActionResolver.fullDescription(VINCENT_16_024H, vincent));
	}

	@Test
	void theLockedBackupStaysDullThroughItsControllersActivePhase() {
		MainWindow mw = new MainWindow();
		CardData vincent = makeForward("Vincent", "Ice", 3, 7000);
		placeP1Forward(mw, vincent);
		CardData backup = makePlainBackup("Locked", "Ice", 2);
		mw.p1BackupCards[0] = backup;
		mw.p1BackupStates[0] = CardState.DULL;
		mw.gameState.getIdentity().put(backup, true);

		mw.buildGameContext(true).targetDoesNotActivateWhileWardenOnField(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP), vincent);
		mw.turnPhases().runP1TurnStart();

		assertEquals(CardState.DULL, mw.p1BackupStates[0],
				"the lock holds it out of the Active Phase");
	}

	@Test
	void anUnlockedBackupBesideItStillActivates() {
		MainWindow mw = new MainWindow();
		CardData vincent = makeForward("Vincent", "Ice", 3, 7000);
		placeP1Forward(mw, vincent);
		CardData locked = makePlainBackup("Locked", "Ice", 2);
		CardData free   = makePlainBackup("Free", "Ice", 2);
		mw.p1BackupCards[0] = locked;
		mw.p1BackupCards[1] = free;
		mw.p1BackupStates[0] = CardState.DULL;
		mw.p1BackupStates[1] = CardState.DULL;

		mw.buildGameContext(true).targetDoesNotActivateWhileWardenOnField(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP), vincent);
		mw.turnPhases().runP1TurnStart();

		assertEquals(CardState.DULL,   mw.p1BackupStates[0]);
		assertEquals(CardState.ACTIVE, mw.p1BackupStates[1], "the lock is on one card, not the row");
	}

	@Test
	void theLockLiftsWhenTheWardenLeavesTheField() {
		MainWindow mw = new MainWindow();
		CardData vincent = makeForward("Vincent", "Ice", 3, 7000);
		placeP1Forward(mw, vincent);
		CardData backup = makePlainBackup("Locked", "Ice", 2);
		mw.p1BackupCards[0] = backup;
		mw.p1BackupStates[0] = CardState.DULL;

		mw.buildGameContext(true).targetDoesNotActivateWhileWardenOnField(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP), vincent);
		assertTrue(mw.blockedFromActivating(backup), "held while Vincent stands");

		mw.p1ForwardCards.remove(vincent);
		assertFalse(mw.blockedFromActivating(backup),
				"and released the moment he is gone — it is a live query, not a timer");
	}

	@Test
	void aWardenThatComesBackDoesNotLockAgain() {
		// The entry is dropped as soon as it is found stale, so the returning card is a different
		// card and holds nothing. Mirrors the standing-silence rule beside it.
		MainWindow mw = new MainWindow();
		CardData vincent = makeForward("Vincent", "Ice", 3, 7000);
		placeP1Forward(mw, vincent);
		CardData backup = makePlainBackup("Locked", "Ice", 2);
		mw.p1BackupCards[0] = backup;

		mw.buildGameContext(true).targetDoesNotActivateWhileWardenOnField(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP), vincent);
		mw.p1ForwardCards.remove(vincent);
		assertFalse(mw.blockedFromActivating(backup));

		// Seated again by hand rather than through placeP1Forward: the removal above takes the card
		// off the list without touching the parallel state rows, which is this file's idiom for
		// staging a departure, and re-placing properly would push those rows out of step.
		mw.p1ForwardCards.add(vincent);
		assertFalse(mw.blockedFromActivating(backup), "the pairing was forgotten when it went stale");
	}

	@Test
	void uneisCopyOfTheSentenceReachesTheSameLock() {
		// 5-027R prints it behind a "Dull it.", so it arrives as the secondary rather than the
		// primary followup — and was being read as ActivateNamedCard, an activate aimed at the
		// very Forward the sentence locks down.
		CardData unei = makeForwardWithText("Unei", "Wind", 3, 5000, "");
		assertEquals("ChooseCharacter / Dull + DoesNotActivateWhileSourceOnField",
				ActionResolver.fullDescription(
						"choose 1 Forward opponent controls. Dull it. As long as Unei is on the "
						+ "field, it does not activate during its controller's Active Phase.", unei));
	}

	@Test
	void aRealActivateInstructionIsStillRead() {
		// The guard is a negative lookbehind on "not ", so an ordinary activate is untouched.
		assertEquals("ActivateNamedCard",
				ActionResolver.matchedPatternName("Activate Cloud.", null));
	}

	@Test
	void theSelfDenialSentencesAreNoLongerReadAsAnActivate() {
		// The lookbehind turned up a whole family the activate parser had been claiming: "Sazh will
		// not activate during your next Active Phase" (1-013H, and Kain 1-127H, Magitek Armor
		// 15-099C, Barret 20-016R, Ram 21-078C, Adelle 23-040L, Lorenzo 17-084C, Jack 3-111H), plus
		// the standing "X does not activate during your Active Phase" field abilities (Larkeicus
		// 13-014R and six more).
		//
		// None of them is an instruction to activate anything. Read as one they resolved as an
		// activate aimed at a card named "during your next Active Phase" -- inert only because no
		// card is so named. Both halves are now wired as what they are: the "next Active Phase"
		// one-shot by tryParseSelfSkipNextActivePhase, and the standing field ability by
		// AutoAbilityTriggers.hasSelfNeverActivates, read off the card rather than resolved (see
		// the Larkeicus section below).
		//
		// Both stay out of ActionResolver, which is why the assertions below still hold: a passive
		// is not an effect, and nothing in the resolver should claim one. Passed a null source they
		// go unclaimed for the further reason that both are self-named, and with nothing to check
		// the name against there is no card to charge.
		assertNull(ActionResolver.parse(
				"Sazh will not activate during your next Active Phase.", null));
		assertNull(ActionResolver.parse(
				"Larkeicus does not activate during your Active Phase.", null));
		assertNull(ActionResolver.parse(
				"Larkeicus does not activate during your Active Phase.",
				makeForwardWithText("Larkeicus", "Ice", 4, 8000, "")));
	}

	@Test
	void aLockNamingSomeOtherCardIsNotClaimed() {
		CardData vincent = makeForwardWithText("Vincent", "Ice", 3, 7000, "");
		assertNotEquals("ChooseCharacter / DoesNotActivateWhileSourceOnField",
				ActionResolver.fullDescription(
						"choose 1 Backup. As long as Sephiroth is on the field, it does not "
						+ "activate during its controller's Active Phase.", vincent),
				"the warden has to be the ability's own printing");
	}

	// =========================================================================================
	// Larkeicus 13-014R: "Larkeicus does not activate during your Active Phase."  (Field-ability
	// passive and board behaviour.)
	//
	// The third and simplest member of the non-activation family, and the one that is not an effect
	// at all: nothing resolves it and nothing records it, so AutoAbilityTriggers.hasSelfNeverActivates
	// reads it off the card and blockedFromActivating asks per phase. Seven printings -- Larkeicus,
	// Broden 25-098R, Alys the Ensorceled 17-118R, Ryid 5-023C, Unei 5-027R, Ghido 3-131H, who
	// writes "the Active Phase" where the rest write "your", and Aria (III) 10-108R, who is held
	// only while her controller has no Forwards.
	//
	// All seven had been reported unparsed, and before the "not activate" lookbehind landed they
	// were worse than that: read as an instruction to activate a card named "during your Active
	// Phase", which is the exact opposite of what they say.
	//
	// It gates the Active Phase and nothing else. Four of the seven print an activate of their own
	// -- Ghido's 《Water》, Ryid's break-zone trigger -- and those still turn the card back over.
	// =========================================================================================

	@Test
	void larkeicusHoldsHimselfOutOfHisOwnActivePhase() {
		MainWindow mw = new MainWindow();
		CardData larkeicus = makeFieldAbilityCard("Larkeicus", "Fire", "Backup",
				"Larkeicus does not activate during your Active Phase.");
		mw.p1BackupCards[0] = larkeicus;
		mw.p1BackupStates[0] = CardState.DULL;
		mw.turnPhases().runP1TurnStart();

		assertEquals(CardState.DULL, mw.p1BackupStates[0],
				"his own text holds him out of the phase");
	}

	@Test
	void aBackupBesideHimStillActivates() {
		MainWindow mw = new MainWindow();
		mw.p1BackupCards[0] = makeFieldAbilityCard("Larkeicus", "Fire", "Backup",
				"Larkeicus does not activate during your Active Phase.");
		mw.p1BackupCards[1] = makePlainBackup("Free", "Ice", 2);
		mw.p1BackupStates[0] = CardState.DULL;
		mw.p1BackupStates[1] = CardState.DULL;
		mw.turnPhases().runP1TurnStart();

		assertEquals(CardState.DULL,   mw.p1BackupStates[0]);
		assertEquals(CardState.ACTIVE, mw.p1BackupStates[1], "the lock is the card, not the row");
	}

	@Test
	void bothCopiesAreLockedByTheirOwnText() {
		// Nothing is recorded against a copy, so a second printing is held for the reason the first
		// is -- it prints the sentence. The warden-held lock beside it works the other way round,
		// and that difference is the whole distinction between the two.
		MainWindow mw = new MainWindow();
		String text = "Larkeicus does not activate during your Active Phase.";
		mw.p1BackupCards[0] = makeFieldAbilityCard("Larkeicus", "Fire", "Backup", text);
		mw.p1BackupCards[1] = makeFieldAbilityCard("Larkeicus", "Fire", "Backup", text);
		mw.p1BackupStates[0] = CardState.DULL;
		mw.p1BackupStates[1] = CardState.DULL;
		mw.turnPhases().runP1TurnStart();

		assertEquals(CardState.DULL, mw.p1BackupStates[0]);
		assertEquals(CardState.DULL, mw.p1BackupStates[1]);
	}

	@Test
	void ghidosTheActivePhaseSpellingReachesTheSameLock() {
		CardData ghido = makeFieldAbilityCard("Ghido", "Water", "Backup",
				"Ghido does not activate during the Active Phase.");
		assertTrue(AutoAbilityTriggers.hasSelfNeverActivates(ghido),
				"\"the Active Phase\" is the same sentence as \"your Active Phase\"");
	}

	@Test
	void ariaIsHeldOnlyWhileHerControllerHasNoForwards() {
		CardData aria = makeFieldAbilityCard("Aria (III)", "Water", "Backup",
				"If you don't control any Forwards, Aria (III) does not activate during your "
				+ "Active Phase.");
		assertFalse(AutoAbilityTriggers.hasSelfNeverActivates(aria),
				"her condition is not swallowed into the unconditional arm");

		MainWindow mw = new MainWindow();
		mw.p1BackupCards[0] = aria;
		assertTrue(mw.blockedFromActivating(aria), "no Forwards, so she is held");

		placeP1Forward(mw, makeForward("Onion Knight", "Water", 2, 5000));
		assertFalse(mw.blockedFromActivating(aria),
				"and released the moment one lands -- asked live, not once");
	}

	@Test
	void theConditionIsAskedOfHerOwnSide() {
		// "You" is Aria's controller. A Forward across the table is not one she controls, and
		// reading the board rather than her side of it would let the opponent free her.
		MainWindow mw = new MainWindow();
		CardData aria = makeFieldAbilityCard("Aria (III)", "Water", "Backup",
				"If you don't control any Forwards, Aria (III) does not activate during your "
				+ "Active Phase.");
		mw.p1BackupCards[0] = aria;
		placeP2Forward(mw, makeForward("Kefka", "Fire", 3, 7000));

		assertTrue(mw.blockedFromActivating(aria));
	}

	@Test
	void aSentenceNamingAnotherCardIsNotClaimed() {
		CardData broden = makeFieldAbilityCard("Broden", "Water", "Backup",
				"Larkeicus does not activate during your Active Phase.");
		assertFalse(AutoAbilityTriggers.hasSelfNeverActivates(broden),
				"a card's own name in its own text means that card");
	}

	@Test
	void theTwoAsLongAsWordingsAreLeftAlone() {
		// Vincent 16-024H locks a card a choice picked, and Reeve 16-104R locks himself only while
		// a Forward he played from the Break Zone stands. Both spell it "As long as ...", which the
		// end-to-end anchor leaves in the name capture -- so both fail the name check rather than
		// being read as a lock with no end to it. Reeve is a gap; a visible one beats a wrong one.
		CardData reeve = makeFieldAbilityCard("Reeve", "Lightning", "Backup",
				"As long as it is on the field, Reeve does not activate during your Active Phase.");
		assertFalse(AutoAbilityTriggers.hasSelfNeverActivates(reeve));

		CardData vincent = makeFieldAbilityCard("Vincent", "Ice", "Forward",
				"As long as Vincent is on the field, it does not activate during its controller's "
				+ "Active Phase.");
		assertFalse(AutoAbilityTriggers.hasSelfNeverActivates(vincent));
	}

	@Test
	void theOneShotSkipWordingIsNotReadAsTheStandingLock() {
		// "Your next Active Phase" is one phase, once. The alternation admits "your Active Phase"
		// and "the Active Phase" only, so the nine printings that pay the one-shot price keep it.
		CardData lorenzo = makeFieldAbilityCard("Lorenzo", "Earth", "Forward",
				"Lorenzo will not activate during your next Active Phase.");
		assertFalse(AutoAbilityTriggers.hasSelfNeverActivates(lorenzo));

		CardData jack = makeFieldAbilityCard("Jack", "Lightning", "Forward",
				"Jack does not activate during your next Active Phase.");
		assertFalse(AutoAbilityTriggers.hasSelfNeverActivates(jack),
				"Jack writes \"does not\" where the rest write \"will not\", and still means once");
	}

	// =========================================================================================
	// Reeve 16-104R: "When Reeve enters the field, choose 1 Forward of cost 2 or less in your Break
	// Zone. Play it onto the field. As long as it is on the field, Reeve does not activate during
	// your Active Phase."  (Effect wiring and board behaviour.)
	//
	// The warden relation inverted, and the corpus's only printing of it. Vincent 16-024H and Unei
	// 5-027R lock a card a choice picked and stand as its warden themselves; Reeve locks himself,
	// and the warden is the Forward he just bought back out of his own Break Zone. Same pairing,
	// same map, the two arguments the other way round -- so blockedFromActivating and its staleness
	// rule serve this with no change, and Reeve is free the moment the Forward is gone.
	//
	// It is not run as an ordinary secondary. "It" is the card the primary played, and the secondary
	// slot is handed lastChosenTargets(), which by then names Break Zone rows that play has emptied
	// -- so the PlayOntoField branch arms it off the card it moved, and the sentence is nulled out
	// of the secondary slot the way "Its auto-ability will not trigger." already was.
	// =========================================================================================

	private static final String REEVE_16_104R =
			"choose 1 Forward of cost 2 or less in your Break Zone. Play it onto the field. "
			+ "As long as it is on the field, Reeve does not activate during your Active Phase.";

	@Test
	void reeveIsAttributedToBothHalvesOfWhatHeDoes() {
		CardData reeve = makePlainBackup("Reeve", "Lightning", 3);
		assertEquals("ChooseCharacter / PlayOntoField + SelfDoesNotActivateWhilePlayedOnField",
				ActionResolver.fullDescription(REEVE_16_104R, reeve));
	}

	@Test
	void theLockIsArmedOnTheCardThePlayMoved() {
		CardData reeve   = makePlainBackup("Reeve", "Lightning", 3);
		CardData forward = makeForward("Bought Back", "Lightning", 2, 5000);
		ForwardTarget pick = new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE);

		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(pick));
		when(ctx.p1BreakZoneCard(0)).thenReturn(forward);
		when(ctx.playTargetOntoField(pick))
				.thenReturn(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));
		ActionResolver.parse(REEVE_16_104R, reeve).accept(ctx);

		verify(ctx).sourceDoesNotActivateWhileWardenOnField(reeve, forward);
	}

	@Test
	void aPlayTheBoardRefusedArmsNothing() {
		// "As long as it is on the field" is false of a card that never reached it. The play's own
		// return value is what says so -- a refused play leaves the card in the Break Zone.
		CardData reeve   = makePlainBackup("Reeve", "Lightning", 3);
		CardData forward = makeForward("Bought Back", "Lightning", 2, 5000);
		ForwardTarget pick = new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE);

		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(pick));
		when(ctx.p1BreakZoneCard(0)).thenReturn(forward);
		when(ctx.playTargetOntoField(pick)).thenReturn(null);
		ActionResolver.parse(REEVE_16_104R, reeve).accept(ctx);

		verify(ctx, never()).sourceDoesNotActivateWhileWardenOnField(any(), any());
	}

	@Test
	void reeveStaysDullThroughHisOwnActivePhaseWhileTheForwardStands() {
		MainWindow mw = new MainWindow();
		CardData reeve   = makePlainBackup("Reeve", "Lightning", 3);
		CardData forward = makeForward("Bought Back", "Lightning", 2, 5000);
		mw.p1BackupCards[0] = reeve;
		mw.p1BackupStates[0] = CardState.DULL;
		placeP1Forward(mw, forward);

		mw.buildGameContext(true).sourceDoesNotActivateWhileWardenOnField(reeve, forward);
		mw.turnPhases().runP1TurnStart();

		assertEquals(CardState.DULL, mw.p1BackupStates[0],
				"the Forward he paid for holds him out of the phase");
	}

	@Test
	void reeveIsFreedWhenTheForwardLeaves() {
		MainWindow mw = new MainWindow();
		CardData reeve   = makePlainBackup("Reeve", "Lightning", 3);
		CardData forward = makeForward("Bought Back", "Lightning", 2, 5000);
		mw.p1BackupCards[0] = reeve;
		placeP1Forward(mw, forward);

		mw.buildGameContext(true).sourceDoesNotActivateWhileWardenOnField(reeve, forward);
		assertTrue(mw.blockedFromActivating(reeve), "held while it stands");

		mw.p1ForwardCards.remove(forward);
		assertFalse(mw.blockedFromActivating(reeve),
				"and released the moment it is gone — a live query, not a timer");
	}

	@Test
	void aTwinOfTheWardenDoesNotSustainTheLock() {
		// Identity on the warden side, as everywhere in this family. Another printing of the same
		// name is a different card and neither holds Reeve nor frees him.
		MainWindow mw = new MainWindow();
		CardData reeve   = makePlainBackup("Reeve", "Lightning", 3);
		CardData forward = makeForward("Bought Back", "Lightning", 2, 5000);
		CardData twin    = makeForward("Bought Back", "Lightning", 2, 5000);
		mw.p1BackupCards[0] = reeve;
		placeP1Forward(mw, forward);
		placeP1Forward(mw, twin);

		mw.buildGameContext(true).sourceDoesNotActivateWhileWardenOnField(reeve, forward);
		mw.p1ForwardCards.remove(forward);

		assertFalse(mw.blockedFromActivating(reeve), "the twin is not the card he bought back");
	}

	@Test
	void aBackupBesideReeveStillActivates() {
		MainWindow mw = new MainWindow();
		CardData reeve   = makePlainBackup("Reeve", "Lightning", 3);
		CardData forward = makeForward("Bought Back", "Lightning", 2, 5000);
		mw.p1BackupCards[0] = reeve;
		mw.p1BackupCards[1] = makePlainBackup("Free", "Lightning", 2);
		mw.p1BackupStates[0] = CardState.DULL;
		mw.p1BackupStates[1] = CardState.DULL;
		placeP1Forward(mw, forward);

		mw.buildGameContext(true).sourceDoesNotActivateWhileWardenOnField(reeve, forward);
		mw.turnPhases().runP1TurnStart();

		assertEquals(CardState.DULL,   mw.p1BackupStates[0]);
		assertEquals(CardState.ACTIVE, mw.p1BackupStates[1]);
	}

	@Test
	void aLockNamingSomeOtherCardIsTurnedDown() {
		CardData reeve = makePlainBackup("Reeve", "Lightning", 3);
		assertNotEquals("ChooseCharacter / PlayOntoField + SelfDoesNotActivateWhilePlayedOnField",
				ActionResolver.fullDescription(
						REEVE_16_104R.replace("Reeve does not", "Sephiroth does not"), reeve),
				"the sentence names the card it locks, and that has to be this printing");
	}

	@Test
	void theSentenceIsOnlyReadBehindThePlayItDependsOn() {
		// "It" is whatever the play moved. Behind any other primary there is no such card, so the
		// sentence is left to the generic parse and reports unread rather than quietly vanishing --
		// the secondary slot is nulled for the play alone.
		CardData reeve = makePlainBackup("Reeve", "Lightning", 3);
		assertEquals("ChooseCharacter / Break + ?",
				ActionResolver.fullDescription(
						"choose 1 Forward. Break it. As long as it is on the field, Reeve does not "
						+ "activate during your Active Phase.", reeve));
	}

	// =========================================================================================
	// Lorenzo 17-084C: "When Lorenzo attacks, Lorenzo will not activate during your next Active
	// Phase."  (Effect wiring and board behaviour.)
	//
	// The self-imposed price nine printings attach to an oversized effect, and the sibling of the
	// warden-held lock in the section above -- but a one-shot rather than a standing effect, so it
	// is spent by the phase it is charged for rather than queried against a card still standing.
	//
	// Seven of the nine print it as the tail sentence of an action ability, where it arrives as a
	// secondary clause: Kain 1-127H and Magitek Armor 15-099C buy a free Break with it, Barret
	// 20-016R 10000 damage, Sazh 1-013H and Ram 21-078C a cheap ability, Adelle 23-040L a mass
	// activate. Only Lorenzo and Jack 3-111H carry it alone, on an attack trigger, and Jack writes
	// "does not" where the rest write "will not".
	//
	// The skip is spent in the Active Phase whether or not the card it holds was dull enough to be
	// asked. Consuming it on the asking instead would let a card that happened to be active carry
	// the debt forward to a later phase the text never charged for.
	// =========================================================================================

	private static final String LORENZO_17_084C =
			"Lorenzo will not activate during your next Active Phase.";

	@Test
	void lorenzoChargesTheSkipToHimself() {
		CardData lorenzo = makeForwardWithText("Lorenzo", "Earth", 3, 7000, "");
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(LORENZO_17_084C, lorenzo).accept(ctx);

		verify(ctx).sourceSkipsNextActivePhase(lorenzo);
	}

	@Test
	void jacksDoesNotWordingReachesTheSameEffect() {
		CardData jack = makeForwardWithText("Jack", "Lightning", 3, 7000, "");
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Jack does not activate during your next Active Phase.", jack)
				.accept(ctx);

		verify(ctx).sourceSkipsNextActivePhase(jack);
	}

	@Test
	void aSkipNamingSomeOtherCardIsDeclined() {
		// No corpus wording puts this sentence on anything but the card that prints it, so a text
		// naming another card is turned down rather than guessed at.
		CardData lorenzo = makeForwardWithText("Lorenzo", "Earth", 3, 7000, "");
		assertNull(ActionResolver.parse(
				"Sephiroth will not activate during your next Active Phase.", lorenzo));
	}

	@Test
	void lorenzoIsAttributedToTheSkip() {
		CardData lorenzo = makeForwardWithText("Lorenzo", "Earth", 3, 7000, "");
		assertEquals("SelfSkipNextActivePhase",
				ActionResolver.matchedPatternName(LORENZO_17_084C, lorenzo));
		assertEquals("SelfSkipNextActivePhase",
				ActionResolver.fullDescription(LORENZO_17_084C, lorenzo));
	}

	@Test
	void theTailSentenceFormsNoLongerReportAsUnread() {
		// Kain and the six others print it after the effect it pays for, where it lands in the
		// secondary slot. Both halves are named now; the whole sentence used to describe as "+ ?".
		CardData kain = makeForwardWithText("Kain", "Lightning", 3, 8000, "");
		assertEquals("ChooseCharacter / Break + SelfSkipNextActivePhase",
				ActionResolver.fullDescription(
						"Choose 1 Forward. Break it. Kain will not activate during your next "
						+ "Active Phase.", kain));
	}

	@Test
	void theSkippedForwardStaysDullThroughItsOwnActivePhase() {
		MainWindow mw = new MainWindow();
		CardData lorenzo = makeForward("Lorenzo", "Earth", 3, 7000);
		CardData ally    = makeForward("Ally", "Earth", 3, 7000);
		placeP1Forward(mw, lorenzo);
		placeP1Forward(mw, ally);
		mw.p1ForwardStates.set(0, CardState.DULL);
		mw.p1ForwardStates.set(1, CardState.DULL);

		mw.buildGameContext(true).sourceSkipsNextActivePhase(lorenzo);
		mw.turnPhases().runP1TurnStart();

		assertEquals(CardState.DULL,   mw.p1ForwardStates.get(0), "Lorenzo sits the phase out");
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(1), "his neighbour does not");
	}

	@Test
	void theSkipIsSpentByTheOnePhaseAndNoMore() {
		MainWindow mw = new MainWindow();
		CardData lorenzo = makeForward("Lorenzo", "Earth", 3, 7000);
		placeP1Forward(mw, lorenzo);
		mw.p1ForwardStates.set(0, CardState.DULL);

		mw.buildGameContext(true).sourceSkipsNextActivePhase(lorenzo);
		mw.turnPhases().runP1TurnStart();
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertFalse(mw.blockedFromActivating(lorenzo), "the debt was paid by that phase");

		mw.p1ForwardStates.set(0, CardState.DULL);
		mw.turnPhases().runP1TurnStart();
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0),
				"one phase, once — the next one activates him as normal");
	}

	@Test
	void theOpponentsActivePhaseDoesNotSpendTheSkip() {
		// "Your next Active Phase" is the controller's. Every printing pays on its own turn, so the
		// flag has to survive the opponent's turn in between untouched.
		MainWindow mw = new MainWindow();
		CardData lorenzo = makeForward("Lorenzo", "Earth", 3, 7000);
		placeP1Forward(mw, lorenzo);

		mw.buildGameContext(true).sourceSkipsNextActivePhase(lorenzo);
		mw.turnPhases().runP2ActivePhase();

		assertTrue(mw.blockedFromActivating(lorenzo),
				"P2's Active Phase spends P2's skips, not P1's");
	}

	@Test
	void aSkipHeldByOneCopyLeavesItsTwinFree() {
		MainWindow mw = new MainWindow();
		CardData paid = makeForward("Lorenzo", "Earth", 3, 7000);
		CardData twin = makeForward("Lorenzo", "Earth", 3, 7000);
		placeP1Forward(mw, paid);
		placeP1Forward(mw, twin);

		mw.buildGameContext(true).sourceSkipsNextActivePhase(paid);

		assertTrue(mw.blockedFromActivating(paid));
		assertFalse(mw.blockedFromActivating(twin), "identity, not name");
	}

	@Test
	void aSkipDiesWithTheCardThatOwedIt() {
		// A card that comes back is a new card, and owes nothing the old one ran up.
		MainWindow mw = new MainWindow();
		CardData lorenzo = makeForward("Lorenzo", "Earth", 3, 7000);
		placeP1Forward(mw, lorenzo);

		mw.buildGameContext(true).sourceSkipsNextActivePhase(lorenzo);
		assertTrue(mw.blockedFromActivating(lorenzo));

		mw.clearPermanentGrants(lorenzo);
		assertFalse(mw.blockedFromActivating(lorenzo));
	}

	// =========================================================================================
	// Sazh 1-013H: "《Dull》: Choose 1 Forward. Deal it 2000 damage. Sazh will not activate during
	// your next Active Phase. If you have cast Card Name Brynhildr this turn, deal that Forward
	// 4000 damage instead. Sazh will not activate during your next Active Phase."
	//
	// Fifty-odd printings write "Deal it N damage. If <cond>, deal it M damage instead." as two
	// sentences back to back, and the damage-instead branch reads them off the whole followup for
	// exactly that reason -- the split would drop the condition. Sazh charges the skip to each arm,
	// so his two sentences are not adjacent, and he spells the upgraded target "that Forward".
	//
	// Read by the split he became partly unreadable: the base damage resolved, the two skips
	// resolved, and the Brynhildr upgrade in between reported as an unread tail. So the skip
	// clauses are admitted into the pattern as optional groups and charged by the branch that
	// swallowed them -- once, whichever arm ran, because the card prints the price on both arms
	// rather than charging it twice.
	//
	// His condition is the family's only one that names a card instead of counting them; it is read
	// through the same gate 1-043H Snow's "Freeze it also" uses.
	// =========================================================================================

	private static final String SAZH_1_013H =
			"Choose 1 Forward. Deal it 2000 damage. Sazh will not activate during your next Active "
			+ "Phase. If you have cast Card Name Brynhildr this turn, deal that Forward 4000 damage "
			+ "instead. Sazh will not activate during your next Active Phase.";

	@Test
	void sazhIsAttributedToBothHalvesOfWhatHeDoes() {
		CardData sazh = makeForwardWithText("Sazh", "Fire", 3, 0, "");
		assertEquals("ChooseCharacter / DamageInstead + SelfSkipNextActivePhase",
				ActionResolver.fullDescription(SAZH_1_013H, sazh));
	}

	@Test
	void theBrynhildrConditionIsRead() {
		assertEquals(new DamageInsteadCondition.YouCastCardNamed("Brynhildr"),
				ActionResolver.parseDamageInsteadCondition(
						"you have cast Card Name Brynhildr this turn"));
	}

	@Test
	void oneCastOfTheNamedCardIsEnough() {
		// The counting wording elsewhere in the resolver asks for more than one because the source's
		// own cast is one of the ones counted. Nothing casts Sazh here -- the card named is never
		// the card asking -- so one is the whole condition.
		DamageInsteadCondition cond = new DamageInsteadCondition.YouCastCardNamed("Brynhildr");

		GameContext none = mock(GameContext.class);
		when(none.countCardsNamedCastThisTurn("Brynhildr")).thenReturn(0);
		assertFalse(ActionResolver.insteadConditionMet(none, cond));

		GameContext one = mock(GameContext.class);
		when(one.countCardsNamedCastThisTurn("Brynhildr")).thenReturn(1);
		assertTrue(ActionResolver.insteadConditionMet(one, cond));
	}

	@Test
	void theUpgradedAmountIsTakenWhenBrynhildrWasCast() {
		DamageInsteadCondition cond = new DamageInsteadCondition.YouCastCardNamed("Brynhildr");
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);

		GameContext none = mock(GameContext.class);
		when(none.countCardsNamedCastThisTurn("Brynhildr")).thenReturn(0);
		assertEquals(2000, ActionResolver.resolveInsteadDamage(none, t, cond, 2000, 4000));

		GameContext cast = mock(GameContext.class);
		when(cast.countCardsNamedCastThisTurn("Brynhildr")).thenReturn(1);
		assertEquals(4000, ActionResolver.resolveInsteadDamage(cast, t, cond, 2000, 4000));
	}

	@Test
	void theSkipIsStillChargedByTheBranchThatSwallowedIt() {
		// The branch claims the whole followup, so a skip it absorbed and did not charge would be
		// gone. Charged once, on the arm that ran and on the arm that did not.
		CardData sazh = makeForwardWithText("Sazh", "Fire", 3, 0, "");
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(SAZH_1_013H, sazh).accept(ctx);

		verify(ctx).sourceSkipsNextActivePhase(sazh);
	}

	@Test
	void aSkipClauseNamingAnotherCardIsDeclined() {
		// The skip is only ever charged to the card that prints it. Rather than charge it to the
		// wrong card or drop it silently, the branch stands down and the text falls through.
		CardData sazh = makeForwardWithText("Sazh", "Fire", 3, 0, "");
		assertNotEquals("ChooseCharacter / DamageInstead + SelfSkipNextActivePhase",
				ActionResolver.fullDescription(
						SAZH_1_013H.replace("Sazh will not", "Kefka will not"), sazh));
	}

	@Test
	void theAdjacentFormIsUnchanged() {
		// The skip clauses are optional groups, so every other printing of the family matches the
		// text it always did -- and describes without a skip it never had.
		CardData sabin = makeForwardWithText("Sabin", "Fire", 2, 7000, "");
		assertEquals("ChooseCharacter / DamageInstead",
				ActionResolver.fullDescription(
						"choose 1 Forward. Deal it 2000 damage. If you control Card Name Edgar, "
						+ "deal it 4000 damage instead.", sabin));
	}

	// =========================================================================================
	// Princess Sarah 11-128H: "When Princess Sarah enters the field, name 1 Element. Princess
	// Sarah becomes that Element. (This effect does not end at the end of the turn.)"  (Parsing.)
	//
	// The effect was already implemented, for Kam'lanaut 5-148H, and already permanent. Only the
	// house style differed: Kam'lanaut writes "select", puts the reminder inside the sentence and
	// its period outside; Sarah writes "name", closes the sentence first and puts the period
	// inside the parentheses. Neither variation says anything about what the effect does, so the
	// one pattern spans both rather than being copied per style.
	//
	// It matters to her second ability, which reads the element back: "《Dull》: All the Forwards of
	// the same Element as Princess Sarah you control gain +1000 power until the end of the turn."
	// =========================================================================================

	private static final String PRINCESS_SARAH_11_128H =
			"name 1 Element. Princess Sarah becomes that Element. "
			+ "(This effect does not end at the end of the turn.)";

	@Test
	void princessSarahNamesAnElementAndBecomesIt() {
		CardData sarah = makeForwardWithText("Princess Sarah", "Light", 1, 0, "");
		GameContext ctx = mock(GameContext.class);
		when(ctx.selectElement(anyString())).thenReturn("Fire");
		ActionResolver.parse(PRINCESS_SARAH_11_128H, sarah).accept(ctx);

		verify(ctx).setCardElement("Princess Sarah", "Fire");
	}

	@Test
	void decliningTheChoiceChangesNothing() {
		CardData sarah = makeForwardWithText("Princess Sarah", "Light", 1, 0, "");
		GameContext ctx = mock(GameContext.class);
		when(ctx.selectElement(anyString())).thenReturn(null);
		ActionResolver.parse(PRINCESS_SARAH_11_128H, sarah).accept(ctx);

		verify(ctx, never()).setCardElement(anyString(), anyString());
	}

	@Test
	void kamlanautsWordingIsUnchanged() {
		CardData kam = makeForwardWithText("Kam'lanaut", "Dark", 5, 9000, "");
		GameContext ctx = mock(GameContext.class);
		when(ctx.selectElement(anyString())).thenReturn("Ice");
		ActionResolver.parse(
				"select 1 Element. Kam'lanaut becomes that Element "
				+ "(this effect does not end at the end of the turn).", kam).accept(ctx);

		verify(ctx).setCardElement("Kam'lanaut", "Ice");
	}

	@Test
	void bothPrintingsAreAttributedToTheOneName() {
		CardData sarah = makeForwardWithText("Princess Sarah", "Light", 1, 0, "");
		assertEquals("ElementChange", ActionResolver.matchedPatternName(PRINCESS_SARAH_11_128H, sarah));
		assertEquals("ElementChange", ActionResolver.fullDescription(PRINCESS_SARAH_11_128H, sarah));
	}

	@Test
	void anElementChangeNamingSomeOtherCardIsDeclined() {
		CardData sarah = makeForwardWithText("Princess Sarah", "Light", 1, 0, "");
		assertNull(ActionResolver.parse(
				"name 1 Element. Sephiroth becomes that Element.", sarah));
	}

	@Test
	void theNewElementOutlastsTheTurn() {
		// The parenthetical is not decoration: the override goes into the store with no end-of-turn
		// hook behind it, which is what makes it permanent.
		MainWindow mw = new MainWindow();
		CardData sarah = makeForward("Princess Sarah", "Light", 1, 1000);
		placeP1Forward(mw, sarah);

		GameContext ctx = mw.buildGameContext(true);
		ctx.setCardElement("Princess Sarah", "Fire");
		assertEquals("Fire", mw.effectiveElement(sarah));

		for (Consumer<GameContext> eot : List.copyOf(mw.endOfTurnEffects)) eot.accept(ctx);
		assertEquals("Fire", mw.effectiveElement(sarah), "nothing was scheduled to take it back");
	}

	// =========================================================================================
	// Gnash 7-057R: "When Gnash enters the field, choose 1 Forward of cost 1 opponent controls or
	// 1 Monster of cost 2 or less opponent controls. Break it."  (Effect wiring and board
	// behaviour.)
	//
	// The corpus's only choice offered over two alternative target descriptions rather than one
	// description covering both, and there was nowhere in the choose chain to put it: every filter
	// that chain carries is a conjunction narrowing a single pool, so it read the first half and
	// offered a prompt the Monster could never appear on.
	//
	// Each half becomes a TargetSpec and selectCharactersEitherSpec offers their union, which
	// keeps both halves inside the ordinary eligibility rules -- the "cannot be chosen" shields on
	// either description hold, and a card answering both is offered once.
	// =========================================================================================

	private static final String GNASH_7_057R =
			"choose 1 Forward of cost 1 opponent controls or 1 Monster of cost 2 or less "
			+ "opponent controls. Break it.";

	@Test
	void gnashOffersBothDescriptionsAtOnce() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.selectCharactersEitherSpec(any(), any(), anyString()))
				.thenReturn(new ArrayList<>(List.of(fwd(false, 0))));

		ActionResolver.parse(GNASH_7_057R, null).accept(ctx);

		ArgumentCaptor<TargetSpec> specs = ArgumentCaptor.forClass(TargetSpec.class);
		verify(ctx).selectCharactersEitherSpec(specs.capture(), specs.capture(), anyString());
		TargetSpec first = specs.getAllValues().get(0), second = specs.getAllValues().get(1);

		// Forwards of exactly cost 1 -- a null comparator is what makes the cost an equality.
		assertTrue(first.inclForwards());
		assertFalse(first.inclMonsters());
		assertEquals(1, first.costVal());
		assertNull(first.costCmp());
		// Monsters of cost 2 or less.
		assertTrue(second.inclMonsters());
		assertFalse(second.inclForwards());
		assertEquals(2, second.costVal());
		assertEquals("less", second.costCmp());
		// One pick, from the opponent's side, on both halves.
		assertEquals(1, first.maxCount());
		assertTrue(first.opponentOnly());
		assertTrue(second.opponentOnly());

		verify(ctx).breakTarget(fwd(false, 0));
	}

	@Test
	void gnashIsAttributedToTheAlternativeReading() {
		assertEquals("ChooseEitherCostSpecBreak",
				ActionResolver.matchedPatternName(GNASH_7_057R, null));
		assertEquals("ChooseEitherCostSpecBreak",
				ActionResolver.fullDescription(GNASH_7_057R, null));
	}

	@Test
	void anOrdinarySingleDescriptionChooseIsUntouched() {
		assertEquals("ChooseCharacter / Break", ActionResolver.fullDescription(
				"choose 1 Forward of cost 1 opponent controls. Break it.", null));
	}

	@Test
	void theUnionSpansBothDescriptionsAndExcludesTheRest() {
		// Built from P2's side, so "opponent controls" means P1's row -- which is what lets the
		// selection resolve without a dialog, through the AI's own pick.
		MainWindow mw = new MainWindow();
		CardData cheapFwd = makeForward("Cheap Forward", "Wind", 1, 5000);
		CardData dearFwd  = makeForward("Dear Forward",  "Wind", 3, 8000);
		placeP1Forward(mw, cheapFwd);
		placeP1Forward(mw, dearFwd);
		CardData smallMonster = makeMonsterWithText("Small Monster", "Wind", "");
		mw.gameState.getIdentity().put(smallMonster, true);
		mw.placeCardInMonsterZone(smallMonster);

		List<ForwardTarget> picked = mw.buildGameContext(false).selectCharactersEitherSpec(
				oppSpec(true, false, 1, null), oppSpec(false, true, 2, "less"),
				"Choose 1 Forward of cost 1 or Monster of cost 2 or less (opponent)");

		// makeMonsterWithText builds a cost-2 Monster, so the union is the cost-1 Forward and it.
		// The AI takes the dearest of the two; the cost-3 Forward was never on the list.
		assertEquals(1, picked.size());
		assertEquals(smallMonster, mw.p1MonsterCards.get(picked.get(0).idx()));
		assertEquals(ForwardTarget.CardZone.MONSTER, picked.get(0).zone());
	}

	@Test
	void theUnionIsEmptyWhenNeitherDescriptionIsAnswered() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Dear Forward", "Wind", 3, 8000));

		assertTrue(mw.buildGameContext(false).selectCharactersEitherSpec(
				oppSpec(true, false, 1, null), oppSpec(false, true, 2, "less"), "Choose 1")
				.isEmpty(), "a cost-3 Forward answers neither description");
	}

	/** One opponent-only, single-pick half of Gnash's choice. */
	private static TargetSpec oppSpec(boolean forwards, boolean monsters, int cost, String cmp) {
		return new TargetSpec(1, false, true, false, null, null, cost, cmp, -1, null,
				forwards, false, monsters, null, null, null, null, false, null, false,
				null, false, false);
	}

	// =========================================================================================
	// 18-139S Noctis, second half: "…The Forward that entered the field deals damage equal to its
	// power to the chosen Forward."  (Parsing.)
	//
	// The section above wired the effect and it has resolved correctly since. Only the name was
	// missing, so the card reported as "ChooseCharacter / ?" — indistinguishable from a followup
	// that was being dropped, which is exactly what the report is read to rule out.
	//
	// The damage carries no number: its amount is the arriving Forward's power, which is why the
	// plain damage matcher never claimed it and why nothing else did either.
	// =========================================================================================

	@Test
	void noctisFollowupIsNamedRatherThanReportedAsUnread() {
		assertEquals("ChooseCharacter / EnteredForwardPowerDamageToChosen",
				ActionResolver.fullDescription(NOCTIS_18_139S, null));
	}

	@Test
	void aNumberedDamageFollowupIsUnaffected() {
		assertEquals("ChooseCharacter / Damage",
				ActionResolver.fullDescription("choose 1 Forward. Deal it 7000 damage.", null));
	}

	// =========================================================================================
	// 6-004C Kiros: "When Kiros enters the field, choose 1 Forward you control other than Kiros.
	// It gains +2000 power until the end of the turn. If it is a Category VIII Forward, it also
	// gains Haste, First Strike and Brave until the end of the turn."  (Effect wiring.)
	//
	// The choose and the power boost parsed; the second sentence was dropped whole, so a Category
	// VIII Forward got its +2000 and none of the three keywords.
	//
	// The gate is on the chosen card, not on the board — which is what separates this from the
	// "If <you control X>, <action> it also" secondary beside it, and why it is tested per target
	// rather than once for the selection.
	//
	// It also turned up a hole in the shared target-action vocabulary: parseTargetAction knew
	// "+N power and Haste" but not "Haste" alone, so every construct routing a payload through it
	// declined a keyword-only grant the choose chain would have resolved one level up.
	// =========================================================================================


	@Test
	void kirosBoostsAndThenGrantsTheThreeKeywords() {
		CardData kiros = makeForwardWithText("Kiros", "Fire", 2, 7000, "");
		GameContext ctx = mock(GameContext.class);
		ForwardTarget chosen = fwd(true, 0);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.lastChosenTargets()).thenReturn(List.of(chosen));
		when(ctx.targetCard(chosen)).thenReturn(makeCategoryCardForward("Laguna", "VIII", 7000));

		ActionResolver.parse(KIROS_6_004C, kiros).accept(ctx);

		verify(ctx).boostTarget(chosen, 2000, EnumSet.noneOf(CardData.Trait.class));
		verify(ctx).boostTarget(chosen, 0, EnumSet.of(
				CardData.Trait.HASTE, CardData.Trait.FIRST_STRIKE, CardData.Trait.BRAVE));
	}

	@Test
	void aForwardOutsideTheCategoryGetsThePowerAndNothingElse() {
		CardData kiros = makeForwardWithText("Kiros", "Fire", 2, 7000, "");
		GameContext ctx = mock(GameContext.class);
		ForwardTarget chosen = fwd(true, 0);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.lastChosenTargets()).thenReturn(List.of(chosen));
		when(ctx.targetCard(chosen)).thenReturn(makeCategoryCardForward("Bystander", "VII", 7000));

		ActionResolver.parse(KIROS_6_004C, kiros).accept(ctx);

		verify(ctx).boostTarget(chosen, 2000, EnumSet.noneOf(CardData.Trait.class));
		verify(ctx, never()).boostTarget(eq(chosen), eq(0), any());
	}

	@Test
	void theGateIsAskedOfEachChosenCardSeparately() {
		// Every printing of this shape chooses one, so nothing in the corpus can tell the
		// difference — but resolving it once for the whole list would be reading the sentence as
		// the board-state gate beside it, which asks a different question entirely.
		CardData kiros = makeForwardWithText("Kiros", "Fire", 2, 7000, "");
		GameContext ctx = mock(GameContext.class);
		ForwardTarget inCat = fwd(true, 0), outOfCat = fwd(true, 1);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(inCat, outOfCat));
		when(ctx.lastChosenTargets()).thenReturn(List.of(inCat, outOfCat));
		when(ctx.targetCard(inCat)).thenReturn(makeCategoryCardForward("Laguna", "VIII", 7000));
		when(ctx.targetCard(outOfCat)).thenReturn(makeCategoryCardForward("Bystander", "VII", 7000));

		ActionResolver.parse(KIROS_6_004C, kiros).accept(ctx);

		EnumSet<CardData.Trait> all = EnumSet.of(
				CardData.Trait.HASTE, CardData.Trait.FIRST_STRIKE, CardData.Trait.BRAVE);
		verify(ctx).boostTarget(inCat, 0, all);
		verify(ctx, never()).boostTarget(outOfCat, 0, all);
	}

	@Test
	void kirosIsAttributedToBothHalves() {
		CardData kiros = makeForwardWithText("Kiros", "Fire", 2, 7000, "");
		assertEquals("ChooseCharacter / PowerBoost + IfChosenCard(a Category VIII Forward: KeywordGrant)",
				ActionResolver.fullDescription(KIROS_6_004C, kiros));
	}

	@Test
	void aGrantOfSomethingUnreadableIsDeclinedRatherThanHalfApplied() {
		// 15-004C Edgar and 25-061R Scarmiglione print the same sentence with a quoted ability as
		// the payload. The gate is understood and the payload is not, so this handler stands aside
		// rather than granting a card the engine would not enforce — the rule the choose chain's
		// other quoted-grant branches follow.
		assertNull(ActionResolverChoose.secondaryChosenCardGatedGrantAlso(
				"If it is a Category VI Forward, it also gains \"When this Forward attacks, it "
				+ "flumphs the widget.\" until the end of the turn."));
	}

	@Test
	void theKeywordOnlyGrantIsNowInTheSharedVocabulary() {
		// The hole this filled, exercised directly: a payload of keywords with no power amount.
		GameContext ctx = mock(GameContext.class);
		ForwardTarget t = fwd(true, 0);
		ActionResolver.parseTargetAction("it gains Haste until the end of the turn", 0)
				.accept(ctx, List.of(t));

		verify(ctx).boostTarget(t, 0, EnumSet.of(CardData.Trait.HASTE));
	}

	@Test
	void marilithsHasteIsNowActuallyGated() {
		// 21-015R Marilith: "choose up to 2 Forwards. If you control 7 or more Fire Characters,
		// they gain Haste until the end of the turn."
		//
		// Found by the characterization diff, not by looking for it. The gated-action branch is
		// guarded on parseTargetAction understanding its payload, and a keyword-only grant was
		// exactly what it did not understand — so the guard declined, the text fell through to the
		// unconditional keyword grant, and Marilith handed out Haste whatever the board looked
		// like. Filling the vocabulary hole let the guard pass and the condition take effect.
		String marilith = "choose up to 2 Forwards. If you control 7 or more Fire Characters, "
				+ "they gain Haste until the end of the turn.";
		ForwardTarget chosen = fwd(true, 0);

		GameContext enough = mock(GameContext.class);
		when(enough.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(enough.selfFieldCount(eq("Fire"), anyBoolean(), anyBoolean(), anyBoolean())).thenReturn(7);
		ActionResolver.parse(marilith, null).accept(enough);
		verify(enough).boostTarget(chosen, 0, EnumSet.of(CardData.Trait.HASTE));

		GameContext tooFew = mock(GameContext.class);
		when(tooFew.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(tooFew.selfFieldCount(eq("Fire"), anyBoolean(), anyBoolean(), anyBoolean())).thenReturn(6);
		ActionResolver.parse(marilith, null).accept(tooFew);
		verify(tooFew, never()).boostTarget(any(), anyInt(), any());
	}

	@Test
	void theCombinedPowerAndKeywordFormStillGoesToThePowerArm() {
		// The new arm sits below the power arms, so a sentence carrying both is unaffected.
		GameContext ctx = mock(GameContext.class);
		ForwardTarget t = fwd(true, 0);
		ActionResolver.parseTargetAction("it gains +1000 power and Haste until the end of the turn", 0)
				.accept(ctx, List.of(t));

		verify(ctx).boostTarget(t, 1000, EnumSet.of(CardData.Trait.HASTE));
	}

	// =========================================================================================
	// The "If you control N or more …" followup gate, widened past the Element it used to read.
	//
	// 28-088H Balthier: "When Balthier attacks, choose 1 Forward. If you control 5 or more
	// Category MBM Characters, it gains Haste until the end of the turn."  (Effect wiring.)
	//
	// The same defect the Marilith test above records, one qualifier over: the gate pattern took
	// an Element between "N or more" and the type word and nothing else, so a Category or a Job
	// there made the whole sentence unreadable to it. Every followup parser below it scans with
	// find(), so each of them reached past the condition and took the verb on its own — Balthier
	// granted Haste on every attack, 23-037R Lightning dulled every turn, 8-143S Cloud broke on
	// arrival and 22-092C Agrias bounced, all unconditionally. 41 abilities in all.
	//
	// The qualifier now reads Element, "Category X", "Job Y", "Card Name Z", the "and/or" union of
	// a Job and a Card Name, a second Element over the same type word, and a trailing "other than
	// <name>". An absent type word means Characters, which is what "2 or more Job Knight" states.
	// The union and the exclusion go through countSelfFieldCards the way its own javadoc
	// prescribes — three counts and an overlap subtraction — because that method ANDs its job and
	// card-name filters on purpose, and handing it a union as one filter would match nobody and
	// leave the gate permanently shut.
	//
	// What the counts still cannot express gives up the whole sentence rather than falling through
	// to those find() parsers, which is the one thing that must not happen here: an ability that
	// reports "?" is a known gap, one that quietly drops its condition is not.
	// =========================================================================================

	/** "Choose 1 Forward. <gate>, <action>." — the shape every test in this section parses. */
	private static String gatedChoose(String gateAndAction) {
		return "choose 1 Forward. " + gateAndAction;
	}

	@Test
	void balthiersHasteIsGatedOnTheCategoryCount() {
		String text = gatedChoose("If you control 5 or more Category MBM Characters, "
				+ "it gains Haste until the end of the turn.");
		ForwardTarget chosen = fwd(true, 0);

		GameContext enough = mock(GameContext.class);
		when(enough.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(enough.countSelfFieldCards(true, true, true, null, null, "MBM", null)).thenReturn(5);
		ActionResolver.parse(text, null).accept(enough);
		verify(enough).boostTarget(chosen, 0, EnumSet.of(CardData.Trait.HASTE));

		GameContext tooFew = mock(GameContext.class);
		when(tooFew.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(tooFew.countSelfFieldCards(true, true, true, null, null, "MBM", null)).thenReturn(4);
		ActionResolver.parse(text, null).accept(tooFew);
		verify(tooFew, never()).boostTarget(any(), anyInt(), any());
	}

	@Test
	void aJobGateWithNoTypeWordCountsEveryCharacter() {
		// 22-092C Agrias prints "2 or more Job Knight" with no type after it. Job is a Character
		// attribute, so the pool is Forwards, Backups and Monsters alike — all three booleans set.
		String text = gatedChoose("If you control 2 or more Job Knight, break it.");
		ForwardTarget chosen = fwd(false, 1);

		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.countSelfFieldCards(true, true, true, "Knight", null, null, null)).thenReturn(2);
		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx).breakTarget(chosen);
	}

	@Test
	void aMultiWordJobNameStopsAtTheTypeWordRatherThanSwallowingIt() {
		// 3-151S Queen: "2 or more Job Class Zero Cadet Forwards". The Job is three words and the
		// type is the fourth, with nothing but position to tell them apart — read greedily the
		// filter becomes "Class Zero Cadet Forwards" and matches nobody, so the gate never opens.
		String text = gatedChoose("If you control 2 or more Job Class Zero Cadet Forwards, dull it.");
		ForwardTarget chosen = fwd(false, 0);

		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.countSelfFieldCards(true, false, false, "Class Zero Cadet", null, null, null))
				.thenReturn(2);
		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx).dullTarget(chosen);
	}

	@Test
	void theJobAndCardNameUnionIsCountedByInclusionExclusion() {
		// 22-094C Vaan: "3 or more Job Pirate and/or Card Name Viking" — a union, counted as
		// |Job| + |Name| - |both|. Two Pirates and two Vikings with one card in both is three.
		String text = gatedChoose("If you control 3 or more Job Pirate and/or Card Name Viking, "
				+ "it loses 8000 power until the end of the turn.");
		ForwardTarget chosen = fwd(false, 0);

		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.countSelfFieldCards(true, true, true, "Pirate", null,     null, null)).thenReturn(2);
		when(ctx.countSelfFieldCards(true, true, true, null,     "Viking", null, null)).thenReturn(2);
		when(ctx.countSelfFieldCards(true, true, true, "Pirate", "Viking", null, null)).thenReturn(1);
		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx).reduceTarget(chosen, 8000, EnumSet.noneOf(CardData.Trait.class));
	}

	@Test
	void theUnionDoesNotDoubleCountACardThatIsBothJobAndName() {
		// The same board with the overlap term dropped would read four and open a gate that wants
		// three of four distinct cards; counted properly it is three, so one fewer of each closes it.
		String text = gatedChoose("If you control 3 or more Job Pirate and/or Card Name Viking, "
				+ "it loses 8000 power until the end of the turn.");
		ForwardTarget chosen = fwd(false, 0);

		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.countSelfFieldCards(true, true, true, "Pirate", null,     null, null)).thenReturn(2);
		when(ctx.countSelfFieldCards(true, true, true, null,     "Viking", null, null)).thenReturn(2);
		when(ctx.countSelfFieldCards(true, true, true, "Pirate", "Viking", null, null)).thenReturn(2);
		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx, never()).reduceTarget(any(), anyInt(), any());
	}

	@Test
	void anOtherThanExclusionSubtractsTheNamedCardFromThePool() {
		// 6-083H Y'shtola: "5 or more Job Scion of the Seventh Dawn other than Y'shtola". Six
		// Scions of which one is Y'shtola is five, and the gate opens; take one away and it does not.
		String text = gatedChoose("If you control 5 or more Job Scion of the Seventh Dawn "
				+ "other than Y'shtola, deal it 8000 damage.");
		ForwardTarget chosen = fwd(false, 0);

		GameContext enough = mock(GameContext.class);
		when(enough.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(enough.countSelfFieldCards(true, true, true, "Scion of the Seventh Dawn", null, null, null))
				.thenReturn(6);
		when(enough.countSelfFieldCards(true, true, true, "Scion of the Seventh Dawn", "Y'shtola", null, null))
				.thenReturn(1);
		ActionResolver.parse(text, null).accept(enough);
		verify(enough).damageTarget(chosen, 8000);

		GameContext tooFew = mock(GameContext.class);
		when(tooFew.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(tooFew.countSelfFieldCards(true, true, true, "Scion of the Seventh Dawn", null, null, null))
				.thenReturn(5);
		when(tooFew.countSelfFieldCards(true, true, true, "Scion of the Seventh Dawn", "Y'shtola", null, null))
				.thenReturn(1);
		ActionResolver.parse(text, null).accept(tooFew);
		verify(tooFew, never()).damageTarget(any(), anyInt());
	}

	@Test
	void aCardNameGateCountsByNameAlone() {
		// 3-001C Red Mage: "4 or more Card Name Red Mage" — no Job, no Category, no type word.
		String text = gatedChoose("If you control 4 or more Card Name Red Mage, deal it 8000 damage.");
		ForwardTarget chosen = fwd(false, 0);

		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.countSelfFieldCards(true, true, true, null, "Red Mage", null, null)).thenReturn(4);
		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx).damageTarget(chosen, 8000);
	}

	@Test
	void aSecondElementJoinsTheFirstAsOneBarSeparatedFilter() {
		// 27-114R Robel-Akbel: "5 or more Fire Backups and/or Earth Backups". Asked as two counts
		// this would double-count a Fire/Earth Backup; asked as one "Fire|Earth" filter it cannot,
		// because effectiveContainsElement answers per card rather than per Element.
		String text = "choose 1 Character. If you control 5 or more Fire Backups and/or Earth "
				+ "Backups, break it.";
		ForwardTarget chosen = fwd(false, 0);

		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.selfFieldCount("Fire|Earth", false, true, false)).thenReturn(5);
		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx).breakTarget(chosen);
	}

	@Test
	void aGateNoCountCanExpressGivesUpTheWholeSentence() {
		// 3-079H Kefka's "3 or more different Element Backups" is a shape none of the field counts
		// name. Falling through would hand "break it" to the unconditional break handler, which is
		// strictly stronger than the printed card — so the text is left unread instead.
		String text = gatedChoose("If you control 3 or more different Element Backups, break it.");

		assertNull(ActionResolver.parse(text, null));
	}

	@Test
	void theGateIsNamedRatherThanTheVerbItGuards() {
		// The description is the only place the condition is visible to a reader, and it was
		// reporting the bare verb — "ChooseCharacter / Break" for a break that is conditional.
		assertEquals("ChooseCharacter / IfSelfControlsNElementTypeAction",
				ActionResolver.fullDescription(
						gatedChoose("If you control 4 or more Category VII Forwards, break it."), null));
		assertEquals("ChooseCharacter / IfSelfControlsNElementTypeDamage",
				ActionResolver.fullDescription(
						gatedChoose("If you control 4 or more Category IX Characters, deal it 7000 damage."), null));
	}

	@Test
	void anUngatedFollowupIsUnaffectedByTheWiderQualifier() {
		// The qualifier now ends at a required comma, so a sentence whose words merely resemble it
		// cannot be claimed with the leftovers swept into the action.
		assertEquals("ChooseCharacter / Break",
				ActionResolver.fullDescription(gatedChoose("Break it."), null));
	}

	// -----------------------------------------------------------------------------------------
	// The same gate counted by Element spread rather than by card: "If there are N different
	// Elements among <type> you control" and "If you have N or more different Elements among cards
	// in your Break Zone".
	//
	// Three printings, all of them dropping the condition the same way — the followup handlers
	// below found their verb inside the sentence and ran it. 23-047H Tyro added the chosen card to
	// hand, 14-023L Gilgamesh (FFBE) dulled and froze, 29-057L Luso granted Haste, none of them
	// looking at a spread at all. The standalone spelling of this condition has been read since
	// 19-037R Wol was wired; only the followup position was missing.
	// -----------------------------------------------------------------------------------------

	@Test
	void tyrosAddToHandIsGatedOnTheBackupElementSpread() {
		String text = "choose 1 card in your Break Zone. If there are exactly 3 different Elements "
				+ "among the Backups you control, add it to your hand.";
		ForwardTarget chosen = fwd(true, 0);

		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.selfDistinctElementCount(false, true, false)).thenReturn(3);
		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx).addTargetToHand(chosen);
	}

	@Test
	void tyrosExactCountIsAnUpperBoundAsWellAsALower() {
		// "Exactly 3" is the whole point of the wording — a fourth Element takes the card back.
		String text = "choose 1 card in your Break Zone. If there are exactly 3 different Elements "
				+ "among the Backups you control, add it to your hand.";
		ForwardTarget chosen = fwd(true, 0);

		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.selfDistinctElementCount(false, true, false)).thenReturn(4);
		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx, never()).addTargetToHand(any());
	}

	@Test
	void ultimeciaChoosesAsManyCharactersAsSheRemoved() {
		ForwardTarget a = fwd(false, 1);
		ForwardTarget b = fwd(false, 0);
		GameContext ctx = resolvingPayoffsAtOnce(mock(GameContext.class));
		when(ctx.removeCardsFromBreakZoneFromGame(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any())).thenReturn(2);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(a, b));

		ActionResolver.parse(ULTIMECIA_RFG_THEN_CHOOSE, null).accept(ctx);

		// The count asked for is the count removed, not the printed ceiling of 5.
		verify(ctx).selectCharacters(eq(2), eq(false), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx).dullAndFreezeTarget(a);
		verify(ctx).dullAndFreezeTarget(b);
		verify(ctx).forceOpponentDiscard(1);
	}

	@Test
	void ultimeciaSkipsTheSelectionWhenSheRemovedNothing() {
		// "When you removed 1 or more cards" is a gate, and declining an "up to" removal is a legal
		// answer — so the dull, the freeze and the discard all have to stay unpaid.
		GameContext ctx = mock(GameContext.class);
		when(ctx.removeCardsFromBreakZoneFromGame(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any())).thenReturn(0);
		when(ctx.consumePreloadedTargets()).thenReturn(null);

		ActionResolver.parse(ULTIMECIA_RFG_THEN_CHOOSE, null).accept(ctx);

		verify(ctx, never()).dullAndFreezeTarget(any());
		verify(ctx, never()).forceOpponentDiscard(anyInt());
	}

	@Test
	void ultimeciaNoLongerSearchesTheFieldForACardNamedAfterHerFilter() {
		// The shape of the old failure, pinned: the ability must not resolve as a named-card
		// removal. Its name group is lazy and matches with find(), so it read the entire filter
		// phrase as a card name.
		GameContext ctx = mock(GameContext.class);
		when(ctx.removeCardsFromBreakZoneFromGame(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any())).thenReturn(0);
		when(ctx.consumePreloadedTargets()).thenReturn(null);

		ActionResolver.parse(ULTIMECIA_RFG_THEN_CHOOSE, null).accept(ctx);

		verify(ctx, never()).removeNamedCardFromGame(any());
		verify(ctx).removeCardsFromBreakZoneFromGame(eq(5), eq(true), anyBoolean(), anyBoolean(),
				any(), eq(5), eq("more"), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any());
	}

	// -----------------------------------------------------------------------------------------
	// 16-109C Kyrie: "your opponent reveals their hand. Then, look at the top 2 cards of your
	// deck. Return these to the top and/or bottom of your deck in any order."
	//
	// OPPONENT_REVEAL_HAND_PATTERN matches with find(), so it claimed the whole ability off the
	// first sentence and the look was never reached. Independent-sentence composition could not
	// rescue it either: the last two sentences are linked by "these", and composition is
	// all-or-nothing. The tail parsed perfectly on its own the whole time.
	//
	// The golden file records no change for this — name and description were already
	// OpponentRevealHand, and parse outcome never moved.
	// -----------------------------------------------------------------------------------------

	@Test
	void kyrieLooksAtHerDeckAfterTheOpponentRevealsTheirHand() {
		String text = "your opponent reveals their hand. Then, look at the top 2 cards of your "
				+ "deck. Return these to the top and/or bottom of your deck in any order.";
		GameContext ctx = mock(GameContext.class);

		ActionResolver.parse(text, null).accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).revealOpponentHand();
		order.verify(ctx).lookAtTopDeck(argThat(cfg ->
				cfg.count() == 2 && cfg.action() == LookConfig.LookAction.TOP_OR_BOTTOM_ORDERED));
	}

	// -----------------------------------------------------------------------------------------
	// "This damage cannot be reduced." is a modifier on the sentence before it, not an effect.
	//
	// 20-053H Number 128 prints the same two sentences twice, once with a trailing restriction and
	// once without. The restricted copy worked and the bare one did not: independent-sentence
	// composition claimed the bare text, split the modifier off, and resolved it through the
	// no-op entry that exists to keep it quiet as a followup — so Gale Cut dealt ordinary
	// reducible damage. The restricted copy escaped only because "this ability" in its third
	// sentence tripped the backward-reference guard by accident.
	// -----------------------------------------------------------------------------------------

	@Test
	void thisDamageCannotBeReducedBindsToThePrecedingSentence() {
		String text = "Deal 7000 damage to all the Forwards opponent controls. "
				+ "This damage cannot be reduced.";
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(true);
		when(ctx.p2ForwardCount()).thenReturn(1);
		when(ctx.p2Forward(0)).thenReturn(makeForward("Target", "Fire", 3, 7000));

		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx).damageP2ForwardUnreduced(0, 7000);
		verify(ctx, never()).damageP2Forward(anyInt(), anyInt());
	}

	@Test
	void theRestrictedCopyOfGaleCutIsStillUnreduced() {
		// The copy that already worked, pinned so a later ordering change cannot trade one for the
		// other — the two texts take different routes through parse() and always have.
		String text = "Deal 7000 damage to all the Forwards opponent controls. "
				+ "This damage cannot be reduced. You can only use this ability if Number 128 "
				+ "has received 4000 damage or more and only once per turn.";
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(true);
		when(ctx.p2ForwardCount()).thenReturn(1);
		when(ctx.p2Forward(0)).thenReturn(makeForward("Target", "Fire", 3, 7000));

		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx).damageP2ForwardUnreduced(0, 7000);
	}

	// -----------------------------------------------------------------------------------------
	// "Add it to your hand. If it is <card>, <action> it instead." — 24-085C Mid (XVI).
	//
	// The replacement acts on the card this ability just chose, so it has to be applied to that
	// target. Parsing the inner sentence standalone binds its bare "it" to the source card
	// instead: Mid was playing himself out of the Break Zone and adding the chosen Cidolfus to
	// hand as well, so "instead" replaced nothing and the wrong card hit the field.
	//
	// None of this is visible to the golden file. Parse outcome, pattern name and description are
	// identical before and after — fullDescription already said IfAddedCard(PlayOntoField) while
	// the resolver played the wrong card.
	// -----------------------------------------------------------------------------------------

	private static final String MID_ADD_OR_PLAY =
			"Choose 1 Forward of cost 4 or less in your Break Zone. Add it to your hand. "
			+ "If it is a Card Name Cidolfus, play it onto the field instead.";

	@Test
	void midPlaysTheChosenCardRatherThanHimself() {
		ForwardTarget chosen = fwd(true, 0);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.p1BreakZoneCard(0)).thenReturn(makeForward("Cidolfus", "Lightning", 3, 7000));

		ActionResolver.parse(MID_ADD_OR_PLAY, makeForward("Mid (XVI)", "Lightning", 2, 5000))
				.accept(ctx);

		verify(ctx).playTargetOntoField(chosen);
	}

	@Test
	void midsInsteadReplacesTheAddToHand() {
		// The half that made this a live bug rather than a cosmetic one: the card was reaching
		// both zones at once.
		ForwardTarget chosen = fwd(true, 0);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.p1BreakZoneCard(0)).thenReturn(makeForward("Cidolfus", "Lightning", 3, 7000));

		ActionResolver.parse(MID_ADD_OR_PLAY, makeForward("Mid (XVI)", "Lightning", 2, 5000))
				.accept(ctx);

		verify(ctx, never()).addTargetToHand(any());
	}

	@Test
	void midAddsToHandWhenTheChosenCardIsNotNamed() {
		ForwardTarget chosen = fwd(true, 0);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.p1BreakZoneCard(0)).thenReturn(makeForward("Barret", "Lightning", 3, 7000));

		ActionResolver.parse(MID_ADD_OR_PLAY, makeForward("Mid (XVI)", "Lightning", 2, 5000))
				.accept(ctx);

		verify(ctx).addTargetToHand(chosen);
		verify(ctx, never()).playTargetOntoField(any());
	}

	@Test
	void sheiransSelfContainedInnerStillRunsStandalone() {
		// The fallback the target-aware path must not swallow: 26-071C Sheiran's inner effect names
		// its own card and needs no target, so it is still parsed as a standalone sentence.
		String text = "choose 1 Category VII Character in your Break Zone. Add it to your hand. "
				+ "If it is a Card Name Tifa, during this turn, the cost required to cast your "
				+ "next Card Name Tifa is reduced by 3 (it cannot become 0).";
		ForwardTarget chosen = fwd(true, 0);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.p1BreakZoneCard(0)).thenReturn(makeForward("Tifa", "Earth", 4, 8000));

		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx).addTargetToHand(chosen);
		verify(ctx).applyNextCastCostReduction(argThat(m ->
				m.amount() == 3 && "Tifa".equals(m.cardNameFilter())));
	}

	@Test
	void gilgameshCountsTheBreakZoneSpreadRatherThanTheField() {
		// 14-023L Gilgamesh (FFBE): the pool is a Break Zone and carries no type word, because the
		// printing takes none — a Summon there is as much an Element seen as a Forward is.
		String text = "choose 1 Character. If you have 5 or more different Elements among cards in "
				+ "your Break Zone, dull it and Freeze it.";
		ForwardTarget chosen = fwd(false, 0);

		GameContext enough = mock(GameContext.class);
		when(enough.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(enough.selfBreakZoneDistinctElementCount()).thenReturn(5);
		ActionResolver.parse(text, null).accept(enough);
		verify(enough).dullAndFreezeTarget(chosen);

		GameContext tooFew = mock(GameContext.class);
		when(tooFew.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(tooFew.selfBreakZoneDistinctElementCount()).thenReturn(4);
		ActionResolver.parse(text, null).accept(tooFew);
		verify(tooFew, never()).dullAndFreezeTarget(any());
	}

	@Test
	void lusosHasteIsGatedOnTheCharacterElementSpread() {
		// 29-057L Luso, the Balthier shape one condition over: a keyword grant behind a spread.
		String text = "choose 1 Category FFTA2 Forward. If there are 4 or more different Elements "
				+ "among Characters you control, it gains Haste until the end of the turn.";
		ForwardTarget chosen = fwd(true, 0);

		GameContext enough = mock(GameContext.class);
		when(enough.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(enough.selfDistinctElementCount(true, true, true)).thenReturn(4);
		ActionResolver.parse(text, null).accept(enough);
		verify(enough).boostTarget(chosen, 0, EnumSet.of(CardData.Trait.HASTE));

		GameContext tooFew = mock(GameContext.class);
		when(tooFew.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(tooFew.selfDistinctElementCount(true, true, true)).thenReturn(3);
		ActionResolver.parse(text, null).accept(tooFew);
		verify(tooFew, never()).boostTarget(any(), anyInt(), any());
	}

	@Test
	void theStandaloneSpellingOfTheSpreadConditionIsUntouched() {
		// 19-037R Wol states the same condition as a whole effect rather than as a followup, and
		// keeps the parser that has been reading it — the two are anchored differently and neither
		// can claim the other's text.
		assertEquals("IfNDiffElements",
				ActionResolver.matchedPatternName(
						"if there are exactly 3 different Elements among Characters you control, "
						+ "draw 1 card.", null));
	}

	// =========================================================================================
	// 12-042C Cactuar: "When Cactuar enters the field, select 1 of the 2 following actions.
	// 'Cactuar also becomes a Forward with 4000 power.' (This effect does not end at the end of the
	// turn.) 'Put Cactuar into the Break Zone. When you do so, choose 1 Forward. Your opponent
	// reveals the top card of their deck. If the revealed card's cost is 3 or less, deal it 1000
	// damage. If the revealed card's cost is 4 or more, deal it 10000 damage.'"
	//  (Parsing, effect wiring and board behaviour.)
	//
	// Three faults stacked, and the first hid the other two. The [[br]] joiner that gathers a
	// modal ability's quoted options stopped at the parenthetical between them, so the second
	// option never reached the resolver at all: the ability parsed, offered a choice, and the
	// choice had one arm. The whole set-12 Monster cycle is built this way — 12-006C Ogre, 12-036C
	// Mimic, 12-064C Objet d'Art, 12-086C Behemoth and 12-094C Captain — so all six were losing
	// their sacrifice option in silence.
	//
	// Then the parenthetical itself, which sits outside the quotation and is the only thing saying
	// the promotion outlasts the turn. It is now appended to the option it follows, so one string
	// carries the whole sentence and every reader of the construct agrees on what the option is.
	//
	// Then Cactuar's own payoff, which is the corpus's only reveal of the opponent's top card that
	// reads its cost. Its three sentences are one effect: split, the last of them is a bare "deal
	// it 10000 damage" that the plain damage followup claims, dealing the high arm every time with
	// no reveal in front of it.
	// =========================================================================================

	private static final String CACTUAR_12_042C =
			"When Cactuar enters the field, select 1 of the 2 following actions.[[br]]   "
			+ "\"Cactuar also becomes a Forward with 4000 power.\" (This effect does not end at the "
			+ "end of the turn.)[[br]]   \"Put Cactuar into the Break Zone. When you do so, choose 1 "
			+ "Forward. Your opponent reveals the top card of their deck. If the revealed card's "
			+ "cost is 3 or less, deal it 1000 damage. If the revealed card's cost is 4 or more, "
			+ "deal it 10000 damage.\"";

	private static final String CACTUAR_REVEAL_PAYOFF =
			"choose 1 Forward. Your opponent reveals the top card of their deck. If the revealed "
			+ "card's cost is 3 or less, deal it 1000 damage. If the revealed card's cost is 4 or "
			+ "more, deal it 10000 damage.";

	@Test
	void bothOfCactuarsOptionsSurviveTheJoin() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(CACTUAR_12_042C);
		assertEquals(1, autos.size());
		String effect = autos.get(0).effectText();
		assertTrue(effect.contains("Cactuar also becomes a Forward"), "the first option");
		assertTrue(effect.contains("Put Cactuar into the Break Zone"),
				"and the second, which the parenthetical between them used to cut off");
	}

	@Test
	void thePermanenceReminderTravelsWithTheOptionItQualifies() {
		List<String> options = ActionResolver.selectFollowingOptions(
				"\"Cactuar also becomes a Forward with 4000 power.\" (This effect does not end at "
				+ "the end of the turn.) \"Put Cactuar into the Break Zone.\"");

		assertEquals(2, options.size());
		assertTrue(options.get(0).endsWith("(This effect does not end at the end of the turn.)"),
				"the reminder belongs to the option it follows");
		assertFalse(options.get(1).contains("does not end"), "and not to the one after it");
	}

	@Test
	void cactuarDescribesBothOptions() {
		CardData cactuar = makeMonsterWithText("Cactuar", "Wind", "");
		List<AutoAbility> autos = CardData.parseAutoAbilities(CACTUAR_12_042C);
		assertEquals("SelectFollowingActions(1 of 2: SelfBecomeForwardPermanent | WhenYouDoSo)",
				ActionResolver.fullDescription(autos.get(0).effectText(), cactuar));
	}

	// ---- option 1: the permanent promotion ---------------------------------------------------

	@Test
	void cactuarsFirstOptionPromotesItPermanently() {
		CardData cactuar = makeMonsterWithText("Cactuar", "Wind", "");
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(
				"Cactuar also becomes a Forward with 4000 power. "
				+ "(This effect does not end at the end of the turn.)", cactuar).accept(ctx);

		// The three-argument form, which is the only one the resolver calls. Verifying the
		// two-argument convenience beside it passes on a real context — that one delegates — but
		// not on a mock, where the two are separate methods and only the one actually called is
		// recorded. Cactuar grants no keyword, so the trait set is empty rather than absent.
		verify(ctx).makeSourceForwardPermanently(cactuar, 4000,
				EnumSet.noneOf(CardData.Trait.class));
	}

	@Test
	void varunaCarriesItsKeywordThroughTheSamePromotion() {
		// 7-006R Varuna promotes itself "with 8000 power and Brave", and the keyword is the whole
		// reason the promotion takes a trait set at all. Nothing pinned it, which is how the
		// Cactuar assertion above was able to go stale against the widened call without anything
		// failing that pointed at the traits.
		CardData varuna = makeMonsterWithText("Varuna", "Water", "");
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(
				"if Varuna is not a Forward, Varuna also becomes a Forward with 8000 power and Brave. "
				+ "(This effect does not end at the end of the turn. "
				+ "This ability will not trigger if Varuna is a Forward.)", varuna).accept(ctx);

		verify(ctx).makeSourceForwardPermanently(varuna, 8000,
				EnumSet.of(CardData.Trait.BRAVE));
	}

	@Test
	void zaghnalPromotesWithNoKeywordAtAll() {
		// The sibling printing without a keyword, so the trait set is read rather than assumed:
		// a parser that always handed back Brave would pass the Varuna test above on its own.
		CardData zaghnal = makeMonsterWithText("Zaghnal", "Earth", "");
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(
				"if Zaghnal is not a Forward, Zaghnal also becomes a Forward with 9000 power. "
				+ "(This effect does not end at the end of the turn. "
				+ "This ability will not trigger if Zaghnal is a Forward.)", zaghnal).accept(ctx);

		verify(ctx).makeSourceForwardPermanently(zaghnal, 9000,
				EnumSet.noneOf(CardData.Trait.class));
	}

	@Test
	void withoutTheReminderTheSentenceIsNotClaimedAsPermanent() {
		// The reminder is the only thing separating this from the turn-scoped form, so its absence
		// is not an invitation to guess.
		CardData cactuar = makeMonsterWithText("Cactuar", "Wind", "");
		assertNull(ActionResolver.matchedPatternName(
				"Cactuar also becomes a Forward with 4000 power.", cactuar));
	}

	@Test
	void thePromotionNamingAnotherCardIsDeclined() {
		CardData cactuar = makeMonsterWithText("Cactuar", "Wind", "");
		assertNull(ActionResolver.parse(
				"Behemoth also becomes a Forward with 9000 power. "
				+ "(This effect does not end at the end of the turn.)", cactuar));
	}

	@Test
	void theUntilEndOfTurnPromotionIsUntouched() {
		CardData gigas = makeMonsterWithText("Gigas", "Lightning", "");
		assertEquals("BecomeForwardUntilEot", ActionResolver.matchedPatternName(
				"Until the end of the turn, Gigas also becomes a Forward with 9000 power.", gigas));
	}

	@Test
	void thePromotedMonsterSurvivesTheEndOfTurnSweep() {
		MainWindow mw = new MainWindow();
		CardData cactuar = makeMonsterWithText("Cactuar", "Wind", "");
		mw.gameState.getIdentity().put(cactuar, true);
		mw.placeCardInMonsterZone(cactuar);

		GameContext ctx = mw.buildGameContext(true);
		ctx.makeSourceForwardPermanently(cactuar, 4000);
		assertEquals(4000, mw.p1MonsterTempForwardPower.get(cactuar));

		for (Consumer<GameContext> e : List.copyOf(mw.endOfTurnEffects)) e.accept(ctx);

		assertEquals(4000, mw.p1MonsterTempForwardPower.get(cactuar),
				"\"does not end at the end of the turn\" — nothing was registered to take it back");
	}

	@Test
	void gremlinBecomesAForwardAndGainsItsQuotedAbilityOnce() {
		MainWindow mw = new MainWindow();
		CardData gremlin = makeMonsterWithText("Gremlin", "Ice", "");
		mw.gameState.getIdentity().put(gremlin, true);
		mw.placeCardInMonsterZone(gremlin);
		CardData theirs = makeForward("Theirs", "Fire", 3, 7000);
		placeP2Forward(mw, theirs);

		Consumer<GameContext> parsed = ActionResolver.parse(GREMLIN_7_026R_EFFECT, gremlin);
		assertEquals("SelfBecomeForwardPermanent", ActionResolver.matchedPatternName(GREMLIN_7_026R_EFFECT, gremlin));
		parsed.accept(mw.buildGameContext(true));
		assertEquals(7000, mw.p1MonsterTempForwardPower.get(gremlin));
		assertEquals(1, mw.grantedAutoAbilities.get(gremlin).size(), "the quoted Break Zone trigger");
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "nothing is dulled by the promotion itself");

		parsed.accept(mw.buildGameContext(true));
		assertEquals(1, mw.grantedAutoAbilities.get(gremlin).size(), "already a Forward: nothing granted twice");
	}

	@Test
	void condorNeedsFiveBackupsToBecomeAForward() {
		String effect = "if you control 5 or more Backups and if Condor is not a Forward, Condor also becomes a "
				+ "Forward with 8000 power and \"When Condor attacks, activate all the Wind Characters other than "
				+ "Condor you control\". (This effect does not end at the end of the turn. This ability will not "
				+ "trigger if Condor is a Forward.)";
		MainWindow mw = new MainWindow();
		CardData condor = makeMonsterWithText("Condor", "Wind", "");
		mw.gameState.getIdentity().put(condor, true);
		mw.placeCardInMonsterZone(condor);
		for (int i = 0; i < 4; i++) placeBackup(mw, makePlainBackup("B" + i, "Wind", 2), true);
		Consumer<GameContext> parsed = ActionResolver.parse(effect, condor);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(true));
		assertNull(mw.p1MonsterTempForwardPower.get(condor), "four Backups: stays a Monster");

		placeBackup(mw, makePlainBackup("B4", "Wind", 2), true);
		parsed.accept(mw.buildGameContext(true));
		assertEquals(8000, mw.p1MonsterTempForwardPower.get(condor));
		assertEquals(1, mw.grantedAutoAbilities.get(condor).size());
	}

	// 18-038C Kytes — "reveal the top 3 … Add 1 Wind card among them to your hand … If it is a
	// Category XII Character, also activate Kytes." The activation ran every time; the reveal never.
	@Test
	void kytesActivatesOnlyForACategoryXiiCharacter() {
		String text = "reveal the top 3 cards of your deck. Add 1 Wind card among them to your hand and return "
				+ "the other cards to the bottom of your deck in any order. If it is a Category XII Character, also "
				+ "activate Kytes.";
		CardData kytes = makeForward("Kytes", "Wind", 4, 5000);
		CardData[] added = { makeCategoryForward("Vaan", "Wind", "XII"), makeCategoryForward("Tidus", "Wind", "X"), null };
		for (CardData card : added) {
			GameContext ctx = mock(GameContext.class);
			when(ctx.cardAddedToHandByLook()).thenReturn(card);
			ActionResolver.parse(text, kytes).accept(ctx);
			verify(ctx).revealTopAddUpToMatchingRestBottom(eq(3), eq(1), any(), any(), any(), any(), anyInt(),
					any(), any(), anyBoolean());
			if (card != null && card.name().equals("Vaan")) verify(ctx).logEntry("Effect: Activate Kytes");
			else verify(ctx, never()).logEntry("Effect: Activate Kytes");
		}
	}

	@Test
	void miraPaysAndDiscardsToBreakTheArrivingForward() {
		MainWindow mw = miraBoard(true);
		CardData arriving = makeForward("Arriving", "Fire", 3, 7000);
		placeP1Forward(mw, arriving);
		resolveStack(mw);
		assertFalse(mw.p1ForwardCards.contains(arriving), "that Forward is broken");
		assertTrue(mw.gameState.getP2Hand().isEmpty(), "the Monster was discarded");
		assertEquals(CardState.DULL, mw.p2BackupStates[0], "and 《1》 paid");
	}

	@Test
	void miraPaysNothingWithoutAMonsterToDiscard() {
		MainWindow mw = miraBoard(false);
		CardData arriving = makeForward("Arriving", "Fire", 3, 7000);
		placeP1Forward(mw, arriving);
		resolveStack(mw);
		assertTrue(mw.p1ForwardCards.contains(arriving));
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0], "no CP spent on a discard that cannot happen");
	}

	// 29-095H Ramuh (XVI) — "discard 1 Summon or Job Eikon. When you do so, reveal the top 2 … Add all
	// the Lightning cards and Category XVI cards among them to your hand and put the rest … into the
	// Break Zone." The discard ran and the payoff was dropped.
	@Test
	void ramuhDiscardsAnEikonAndTakesEveryLightningOrXviCard() {
		MainWindow mw = new MainWindow();
		CardData eikon = makeJobCard("Garuda", "Wind", "Forward", "Eikon");
		mw.gameState.getIdentity().put(eikon, false);
		mw.gameState.getP2Hand().add(eikon);
		CardData bolt = makeForward("Bolt", "Lightning", 2, 5000);
		CardData other = makeForward("Other", "Fire", 2, 5000);
		mw.gameState.getP2MainDeck().addLast(bolt);
		mw.gameState.getP2MainDeck().addLast(other);
		Consumer<GameContext> parsed = ActionResolver.parse("discard 1 Summon or Job Eikon. When you do so, reveal "
				+ "the top 2 cards of your deck. Add all the Lightning cards and Category XVI cards among them to your "
				+ "hand and put the rest of the cards into the Break Zone.", makeForward("Ramuh", "Lightning", 3, 7000));
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(false));
		resolveStack(mw);   // the reveal, its own ability once the discard is made
		assertTrue(mw.gameState.getP2BreakZone().contains(eikon), "the Job Eikon is a legal discard");
		assertTrue(mw.gameState.getP2Hand().contains(bolt), "the Lightning card goes to hand");
		assertTrue(mw.gameState.getP2BreakZone().contains(other), "the rest to the Break Zone");
	}

	// 15-109R Ultros — "Put Ultros at the bottom of its owner's deck. If you do so, shuffle your deck.
	// Then, reveal the top 5 cards of your deck. Play 1 Card Name Ultros among them onto the field …"
	// Only the shuffle ran: the trailing use restriction defeated the anchored reveal-and-play.
	@Test
	void ultrosShufflesThenRevealsAndPlaysAnotherUltros() {
		CardData ultros = makeForward("Ultros", "Water", 1, 3000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.effectMadeProgress()).thenReturn(true);
		ActionResolver.parse("Put Ultros at the bottom of its owner's deck. If you do so, shuffle your deck. Then, "
				+ "reveal the top 5 cards of your deck. Play 1 Card Name Ultros among them onto the field and return "
				+ "the other cards to the bottom of your deck in any order. You can only use this ability once per "
				+ "turn.", ultros).accept(ctx);
		verify(ctx).shuffleDeck();
		verify(ctx).revealTopNPlayNamedOntoFieldRestBottom(5, "Ultros");
	}

	// 15-120H Mind Flayer — "Look at the top 2 cards of your opponent's deck. Remove 1 card among them
	// from the game and put the other to the bottom … You can cast the removed card as though you owned
	// it without paying the cost this turn." It removed a card *named* "1 card among them": nothing.
	@Test
	void mindFlayerTakesOneOfTheOpponentsTopTwoToCastFree() {
		MainWindow mw = new MainWindow();
		CardData cheap = makeForward("Cheap", "Fire", 1, 1000);
		CardData dear  = makeForward("Dear", "Ice", 6, 9000);
		CardData deep  = makeForward("Deep", "Ice", 2, 3000);
		for (CardData c : new CardData[] { cheap, dear, deep }) {
			mw.gameState.getIdentity().put(c, true);
			mw.gameState.getP1MainDeck().addLast(c);
		}
		Consumer<GameContext> parsed = ActionResolver.parse("Look at the top 2 cards of your opponent's deck. Remove 1 "
				+ "card among them from the game and put the other to the bottom of your opponent's deck. You can cast "
				+ "the removed card as though you owned it without paying the cost this turn.", null);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP1PermanentRfp().contains(dear), "the chosen card is removed from the game");
		assertTrue(mw.bzPlayableP2.containsKey(dear), "and castable by the player who took it");
		assertSame(deep, mw.gameState.getP1MainDeck().peekFirst(), "the untouched card is now on top");
		assertSame(cheap, mw.gameState.getP1MainDeck().peekLast(), "the other goes to the bottom");
	}

	// The Bahamut rider — "Choose 1 Forward. Deal it 8000 damage. If it is put from the field into the
	// Break Zone this turn, remove it from the game instead." (4-016R and nine more). Read as a trailing
	// secondary it marked the Forward after the damage had already broken it, so a lethal hit sent it
	// to the Break Zone. It is armed before the selection now, like the delayed Break Zone marks.
	@Test
	void bahamutRemovesTheForwardItsDamageBreaks() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		placeP1Forward(mw, victim);
		Consumer<GameContext> parsed = ActionResolver.parse("Choose 1 Forward. Deal it 8000 damage. If it is put "
				+ "from the field into the Break Zone this turn, remove it from the game instead.", null);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(false));
		assertFalse(mw.p1ForwardCards.contains(victim), "8000 breaks it");
		assertTrue(mw.gameState.getP1BreakZone().isEmpty(), "not to the Break Zone");
		assertTrue(mw.gameState.getP1PermanentRfp().contains(victim), "removed from the game instead");
	}

	// 22-015C Meeth — "When Meeth enters the field, remove 1 Backup other than Meeth you control from the
	// game. If you do so, draw 2 cards." The removal was read as a card named "1 Backup other than Meeth
	// you control": nothing removed, 2 cards drawn. The trigger layer's removal shape reads it now.
	private static MainWindow meethEnters(boolean otherBackup) {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 3; i++) mw.gameState.getP2MainDeck().addLast(makeForward("Card " + i, "Wind", 1, 1000));
		if (otherBackup) placeBackup(mw, makePlainBackup("Helper", "Wind", 2), false);
		CardData meeth = makeTextCard("Meeth", "Wind", "Backup", 2, 0, null, "When Meeth enters the field, remove 1 "
				+ "Backup other than Meeth you control from the game. If you do so, draw 2 cards.");
		mw.gameState.getIdentity().put(meeth, false);
		mw.placeP2CardInFirstBackupSlot(meeth);
		resolveStack(mw);
		return mw;
	}

	@Test
	void meethDrawsOnlyByRemovingAnotherBackup() {
		MainWindow with = meethEnters(true);
		assertEquals(2, with.gameState.getP2Hand().size(), "the Helper removed, 2 drawn");
		assertEquals(1, with.gameState.getP2PermanentRfp().size());
		assertEquals("Helper", with.gameState.getP2PermanentRfp().get(0).name(), "never Meeth herself");

		MainWindow without = meethEnters(false);
		assertTrue(without.gameState.getP2Hand().isEmpty(), "nothing to remove, nothing drawn");
	}

	// 16-114C White Mage — "When you discard 1 or more cards due to Summons or abilities, draw 1 card.
	// This effect will trigger only during your opponent's turn." The trigger was never recognised.
	private static long whiteMageTriggersOnStack(MainWindow mw, CardData whiteMage) {
		return mw.gameState.getStack().stream().filter(e -> e.source() == whiteMage).count();
	}

	@Test
	void whiteMageDrawsOncePerEffectThatMakesItsControllerDiscard() {
		MainWindow mw = new MainWindow();
		CardData whiteMage = makeTextCard("White Mage", "Water", "Forward", 3, 7000, null, "When you discard 1 or "
				+ "more cards due to Summons or abilities, draw 1 card. This effect will trigger only during your "
				+ "opponent's turn.");
		placeP2Forward(mw, whiteMage);
		for (int i = 0; i < 4; i++) {
			CardData c = makeForward("Card " + i, "Fire", 1, 1000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
		CardData causer = makeForward("Causer", "Fire", 2, 5000);
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);

		// One resolution of P1's ability discards two of P2's cards: one trigger.
		mw.resolutionSerial = mw.nextResolutionSerial();
		mw.currentAbilitySource = causer;
		mw.currentAbilitySourceIsP1 = true;
		mw.playerBreakFromHand(false, 0);
		mw.playerBreakFromHand(false, 0);
		assertEquals(1, whiteMageTriggersOnStack(mw, whiteMage), "\"1 or more cards\" — once per effect");

		// A second effect is a second trigger.
		mw.resolutionSerial = mw.nextResolutionSerial();
		mw.playerBreakFromHand(false, 0);
		assertEquals(2, whiteMageTriggersOnStack(mw, whiteMage));

		// Not on its controller's own turn.
		advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
		mw.resolutionSerial = mw.nextResolutionSerial();
		mw.playerBreakFromHand(false, 0);
		assertEquals(2, whiteMageTriggersOnStack(mw, whiteMage), "only during your opponent's turn");
		mw.currentAbilitySource = null;
	}

	// Chosen-by triggers that do not care whose effect chose — none was recognised: 22-068R Prishe,
	// 2-017R Bergan, 13-079L Behemoth K and the rest of the family.
	@Test
	void prisheGainsPowerWhenChosenEvenByHerOwnSide() {
		MainWindow mw = new MainWindow();
		CardData prishe = makeTextCard("Prishe", "Earth", "Forward", 3, 7000, null, "When Prishe is chosen by a "
				+ "Summon or an ability, Prishe gains +2000 power until the end of the turn.");
		placeP2Forward(mw, prishe);
		mw.currentAbilitySource = makeForward("Ally", "Earth", 2, 5000);
		mw.currentAbilitySourceIsP1 = false;
		ActionResolver.parse("Choose 1 Forward you control. Dull it.", null).accept(mw.buildGameContext(false));
		mw.currentAbilitySource = null;
		assertTrue(mw.gameState.getStack().stream().anyMatch(e -> e.source() == prishe),
				"her trigger goes on the Stack, though her own side chose her");
	}

	@Test
	void berganLeavesWhenChosenByASummon() {
		MainWindow mw = new MainWindow();
		CardData bergan = makeTextCard("Bergan", "Earth", "Forward", 3, 7000, null, "When Bergan is chosen by a "
				+ "Summon, put Bergan into the Break Zone.");
		placeP2Forward(mw, bergan);
		mw.currentResolutionIsSummon = true;
		mw.currentSummonSource = makeSummon("Spell", "Earth", 2, "");
		ActionResolver.parse("Choose 1 Forward you control. Dull it.", null).accept(mw.buildGameContext(false));
		mw.currentResolutionIsSummon = false;
		mw.currentSummonSource = null;
		assertTrue(mw.gameState.getStack().stream().anyMatch(e -> e.source() == bergan),
				"chosen by a Summon: his trigger goes on the Stack");
	}

	@Test
	void behemothKBreaksTheForwardWhoseAbilityChoseIt() {
		MainWindow mw = new MainWindow();
		CardData behemoth = makeTextCard("Behemoth K", "Fire", "Forward", 5, 9000, null, "When Behemoth K is chosen "
				+ "by a Forward's ability, break that Forward.");
		placeP1Forward(mw, behemoth);
		CardData chooser = makeForward("Chooser", "Ice", 3, 7000);
		placeP2Forward(mw, chooser);
		mw.currentAbilitySource = chooser;
		mw.currentAbilitySourceIsP1 = false;
		ActionResolver.parse("Choose 1 Forward opponent controls. Dull it.", null).accept(mw.buildGameContext(false));
		mw.currentAbilitySource = null;
		assertTrue(mw.gameState.getP2BreakZone().contains(chooser), "the Forward that chose is broken");
		assertTrue(mw.p1ForwardCards.contains(behemoth));
	}

	// 7-111R Geosgaeno — "When a Forward opponent controls returns to its owner's hand from the field,
	// if Geosgaeno is not a Forward, Geosgaeno also becomes a Forward with 7000 power and "If Geosgaeno
	// receives damage, the damage is reduced by 1000 instead". (…)" Neither the trigger nor the grant
	// (a damage modifier, not an auto ability) was read.
	private static final String GEOSGAENO_7_111R_TEXT = "When a Forward opponent controls returns to its owner's "
			+ "hand from the field, if Geosgaeno is not a Forward, Geosgaeno also becomes a Forward with 7000 power "
			+ "and \"If Geosgaeno receives damage, the damage is reduced by 1000 instead\". (This effect does not "
			+ "end at the end of the turn. This ability will not trigger if Geosgaeno is a Forward.)";

	@Test
	void geosgaenoTriggersWhenAnOpposingForwardReturnsToHand() {
		MainWindow mw = new MainWindow();
		CardData geo = makeTextCard("Geosgaeno", "Water", "Monster", 2, 0, null, GEOSGAENO_7_111R_TEXT);
		mw.gameState.getIdentity().put(geo, false);
		mw.placeP2CardInMonsterZone(geo);
		CardData theirs = makeForward("Theirs", "Fire", 3, 7000);
		placeP1Forward(mw, theirs);
		mw.returnP1ForwardToHand(mw.p1ForwardCards.indexOf(theirs));
		assertTrue(mw.gameState.getStack().stream().anyMatch(e -> e.source() == geo));
	}

	// The passive wording, "a Forward / Character opponent controls is returned from the field to its
	// owner's hand" — 16-117H Tros, 24-101C Tidus and three more, none recognised.
	@Test
	void returnedToHandWatchersSplitForwardsFromCharacters() {
		MainWindow mw = new MainWindow();
		CardData tros = makeTextCard("Tros", "Water", "Forward", 3, 7000, null, "When a Forward opponent controls "
				+ "is returned from the field to its owner's hand, draw 1 card.");
		CardData tidus = makeTextCard("Tidus", "Water", "Forward", 3, 7000, null, "When a Character opponent "
				+ "controls is returned from the field to its owner's hand, draw 1 card.");
		placeP2Forward(mw, tros);
		placeP2Forward(mw, tidus);
		CardData backup = makePlainBackup("Helper", "Fire", 2);
		placeBackup(mw, backup, true);
		mw.returnP1BackupToHand(0);
		assertFalse(mw.gameState.getStack().stream().anyMatch(e -> e.source() == tros), "a Backup is not a Forward");
		assertEquals(1, mw.gameState.getStack().stream().filter(e -> e.source() == tidus).count(), "but is a Character");

		CardData fwd = makeForward("Theirs", "Fire", 3, 7000);
		placeP1Forward(mw, fwd);
		mw.returnP1ForwardToHand(mw.p1ForwardCards.indexOf(fwd));
		assertEquals(1, mw.gameState.getStack().stream().filter(e -> e.source() == tros).count());
		assertEquals(2, mw.gameState.getStack().stream().filter(e -> e.source() == tidus).count());
	}

	// "When a Character is returned from the field to its owner's hand" with no side named — 14-042L
	// Bismarck — watches its own side too.
	@Test
	void anUnsidedReturnWatcherSeesItsOwnSide() {
		MainWindow mw = new MainWindow();
		CardData bismarck = makeTextCard("Bismarck", "Wind", "Forward", 5, 9000, null, "When a Character is "
				+ "returned from the field to its owner's hand, draw 1 card.");
		placeP2Forward(mw, bismarck);
		CardData own = makeForward("Own", "Wind", 2, 5000);
		placeP2Forward(mw, own);
		mw.returnP2ForwardToHand(mw.p2ForwardCards.indexOf(own));
		assertEquals(1, mw.gameState.getStack().stream().filter(e -> e.source() == bismarck).count());
	}

	// "When X enters the field due to an ability / by Summons or abilities / due to your Summons or
	// abilities" — 21-018R Rain, 28-081L Kain, 12-004R Alphinaud and ten more, none recognised.
	private static boolean entersAndTriggers(String name, String trigger, boolean abilityP1, boolean summon) {
		MainWindow mw = new MainWindow();
		CardData card = makeTextCard(name, "Fire", "Forward", 3, 7000, null,
				"When " + name + " enters the field " + trigger + ", draw 1 card.");
		if (summon) {
			mw.currentResolutionIsSummon = true;
			mw.currentSummonSource = makeSummon("Spell", "Fire", 2, "");
			mw.currentSummonSourceIsP1 = abilityP1;
		} else if (abilityP1 || name.equals("Rain") || name.equals("Alphinaud")) {
			mw.currentAbilitySource = makeForward("Helper", "Fire", 2, 5000);
			mw.currentAbilitySourceIsP1 = abilityP1;
		}
		placeP2Forward(mw, card);
		return mw.gameState.getStack().stream().anyMatch(e -> e.source() == card);
	}

	@Test
	void entersDueToAnEffectTriggersReadWhatWasResolving() {
		assertTrue(entersAndTriggers("Rain", "due to an ability", false, false), "an ability put Rain out");
		assertFalse(entersAndTriggers("Rain", "due to an ability", false, true), "a Summon is not an ability");
		assertTrue(entersAndTriggers("Kain", "by Summons or abilities", false, true), "Kain takes Summons too");
		assertTrue(entersAndTriggers("Alphinaud", "due to your Summons or abilities", false, false),
				"P2's own ability put P2's Alphinaud out");
		assertFalse(entersAndTriggers("Alphinaud", "due to your Summons or abilities", true, false),
				"the opponent's ability is not \"your\"");

		MainWindow plain = new MainWindow();
		CardData rain = makeTextCard("Rain", "Fire", "Forward", 3, 7000, null,
				"When Rain enters the field due to an ability, draw 1 card.");
		placeP2Forward(plain, rain);
		assertTrue(plain.gameState.getStack().isEmpty(), "nothing was resolving: no trigger");
	}

	// "When you cast a <filter>, …" — 10-078H Doga, 16-044L Wol, 27-014H Terra and eight more, none
	// recognised. Fired from noteCardCast for every cast, Summon or Character, filter checked there.
	private static long stackEntriesFrom(MainWindow mw, CardData source) {
		return mw.gameState.getStack().stream().filter(e -> e.source() == source).count();
	}

	@Test
	void filteredCastTriggersReadTheirFilter() {
		MainWindow mw = new MainWindow();
		CardData doga = makeTextCard("Doga", "Water", "Forward", 3, 7000, null,
				"When you cast a Summon of cost 4 or more, draw 1 card.");
		CardData wol = makeTextCard("Wol", "Light", "Forward", 3, 7000, null,
				"When you cast a Character of cost 5 or more, draw 1 card.");
		CardData terra = makeTextCard("Terra", "Wind", "Forward", 3, 7000, null,
				"When you cast a Wind or Lightning card, draw 1 card.");
		placeP2Forward(mw, doga);
		placeP2Forward(mw, wol);
		placeP2Forward(mw, terra);

		mw.noteCardCast(makeSummon("Big Summon", "Fire", 4, ""), false);
		mw.noteCardCast(makeSummon("Small Summon", "Fire", 3, ""), false);
		mw.noteCardCast(makeForward("Big Forward", "Lightning", 5, 9000), false);
		mw.noteCardCast(makeSummon("Pricey Summon", "Ice", 6, ""), false);

		assertEquals(2, stackEntriesFrom(mw, doga), "Summons of cost 4 and 6, not 3");
		assertEquals(1, stackEntriesFrom(mw, wol), "the cost-5 Forward; a Summon is not a Character");
		assertEquals(1, stackEntriesFrom(mw, terra), "only the Lightning card");
	}

	@Test
	void geosgaenoBecomesAForwardAndGainsItsDamageReduction() {
		MainWindow mw = new MainWindow();
		CardData geo = makeTextCard("Geosgaeno", "Water", "Monster", 2, 0, null, GEOSGAENO_7_111R_TEXT);
		mw.gameState.getIdentity().put(geo, false);
		mw.placeP2CardInMonsterZone(geo);
		String effect = geo.autoAbilities().get(0).effectText();
		ActionResolver.parse(effect, geo).accept(mw.buildGameContext(false));
		assertEquals(7000, mw.p2MonsterTempForwardPower.get(geo));
		assertTrue(mw.effectiveFieldAbilities(geo).stream()
				.anyMatch(fa -> fa.effectText().toLowerCase().contains("reduce")), "the quoted damage reduction");

		int idx = mw.p2MonsterCards.indexOf(geo);
		mw.buildGameContext(true).damageTarget(new ForwardTarget(false, idx, ForwardTarget.CardZone.MONSTER), 3000);
		assertEquals(2000, (int) mw.p2MonsterDamage.get(idx), "3000 dealt, 1000 of it prevented");
	}

	@Test
	void thePromotionFindsOnlyTheResolvingPlayersOwnCopy() {
		MainWindow mw = new MainWindow();
		CardData mine   = makeMonsterWithText("Cactuar", "Wind", "");
		CardData theirs = makeMonsterWithText("Cactuar", "Wind", "");
		mw.gameState.getIdentity().put(mine, true);
		mw.placeCardInMonsterZone(mine);
		mw.gameState.getIdentity().put(theirs, false);
		mw.p2MonsterCards.add(theirs);
		mw.p2MonsterStates.add(CardState.ACTIVE);
		mw.p2MonsterFrozen.add(false);

		mw.buildGameContext(true).makeSourceForwardPermanently(mine, 4000);

		assertEquals(4000, mw.p1MonsterTempForwardPower.get(mine));
		assertNull(mw.p2MonsterTempForwardPower.get(theirs), "the opposing copy is a different card");
	}

	// ---- option 2: the opponent's top card picks the amount -----------------------------------

	@Test
	void aCheapRevealedCardDealsTheLowAmount() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget chosen = fwd(false, 0);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.revealOpponentTopCardCost()).thenReturn(2);

		ActionResolver.parse(CACTUAR_REVEAL_PAYOFF, null).accept(ctx);

		verify(ctx).damageTarget(chosen, 1000);
	}

	@Test
	void anExpensiveRevealedCardDealsTheHighAmount() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget chosen = fwd(false, 0);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.revealOpponentTopCardCost()).thenReturn(7);

		ActionResolver.parse(CACTUAR_REVEAL_PAYOFF, null).accept(ctx);

		verify(ctx).damageTarget(chosen, 10000);
	}

	@Test
	void theBoundariesBelongToTheArmsThatNameThem() {
		// "3 or less" and "4 or more" — the two arms meet with no gap, and each end is inclusive.
		for (int[] pair : new int[][]{{3, 1000}, {4, 10000}}) {
			GameContext ctx = mock(GameContext.class);
			ForwardTarget chosen = fwd(false, 0);
			when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
			when(ctx.revealOpponentTopCardCost()).thenReturn(pair[0]);

			ActionResolver.parse(CACTUAR_REVEAL_PAYOFF, null).accept(ctx);

			verify(ctx).damageTarget(chosen, pair[1]);
		}
	}

	@Test
	void anEmptyOpponentDeckDealsNothing() {
		// -1, not 0: a real card can cost 0, and the low arm would have paid out for it.
		GameContext ctx = mock(GameContext.class);
		ForwardTarget chosen = fwd(false, 0);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.revealOpponentTopCardCost()).thenReturn(-1);

		ActionResolver.parse(CACTUAR_REVEAL_PAYOFF, null).accept(ctx);

		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	@Test
	void nothingChosenMeansNoReveal() {
		// The reveal follows the choice, as the sentences are printed. With no Forward to hit there
		// is nothing for the number to be spent on, and the opponent's top card stays private.
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of());

		ActionResolver.parse(CACTUAR_REVEAL_PAYOFF, null).accept(ctx);

		verify(ctx, never()).revealOpponentTopCardCost();
		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	@Test
	void theThreeSentencesAreNamedAsOneEffect() {
		assertEquals("ChooseCharacter / OppRevealTopCostBranchDamage",
				ActionResolver.fullDescription(CACTUAR_REVEAL_PAYOFF, null),
				"split, the report reads as a flat 10000 with the reveal dropped");
	}

	@Test
	void theRevealReadsTheOpponentsDeckAndLeavesTheCardOnIt() {
		MainWindow mw = new MainWindow();
		CardData top = makeForward("Their Top Card", "Fire", 5, 8000);
		mw.gameState.getP2MainDeck().addFirst(top);
		int before = mw.gameState.getP2MainDeck().size();

		assertEquals(5, mw.buildGameContext(true).revealOpponentTopCardCost());
		assertEquals(before, mw.gameState.getP2MainDeck().size(), "a reveal is not a draw");
		assertSame(top, mw.gameState.getP2MainDeck().peekFirst());
	}

	// =========================================================================================
	// The "put from the field into the Break Zone this turn" gate family — 24-024R Shiva (XVI),
	// 15-035H Setzer, 15-100R Ragelise, 22-060H Ghido and 16-021C Rain.
	//
	// Every one of these states a condition and then an effect, and before the gate parsers existed
	// each of the five lost its condition entirely: the effect parsers match with find(), so they
	// claimed the gated tail out of the middle of the sentence and ran it unconditionally. Four
	// failed open — Shiva discarded a card at the end of every one of its controller's turns
	// whatever the opponent had lost — and Ghido failed closed, always placing 1 counter with its
	// 3-counter branch unreachable.
	//
	// So each card is tested on both sides of its threshold. A test that only asserts the effect
	// fires when the condition holds would have passed against the broken code.
	// =========================================================================================


	@Test
	void shivaXviDiscardsOnlyOnceTwoOpposingForwardsHaveGone() {
		Consumer<GameContext> fn = ActionResolver.parse(SHIVA_XVI_END_OF_TURN, null);
		assertNotNull(fn);

		GameContext none = gateCtx(0, 0);
		fn.accept(none);
		verify(none, never()).forceOpponentDiscard(anyInt());

		// One short of the threshold is the case the bug hid: "2 or more" is not "any".
		GameContext one = gateCtx(0, 1);
		fn.accept(one);
		verify(one, never()).forceOpponentDiscard(anyInt());

		GameContext two = gateCtx(0, 2);
		fn.accept(two);
		verify(two).forceOpponentDiscard(1);
	}

	@Test
	void shivaXviCountsOnlyTheOpponentsLosses() {
		// Shiva's own controller breaking three of their own Forwards must not feed a gate worded
		// "Forwards opponent controlled".
		GameContext ctx = gateCtx(3, 0);
		ActionResolver.parse(SHIVA_XVI_END_OF_TURN, null).accept(ctx);
		verify(ctx, never()).forceOpponentDiscard(anyInt());
	}

	@Test
	void shivaXviBreaksUpToTwoDullForwardsOnEntryAndOnBeingPrimedInto() {
		String text = "When Shiva (XVI) enters the field or when Jill primes into Shiva (XVI), "
				+ "choose up to 2 dull Forwards. Break them.[[br]]"
				+ "At the end of each of your turns, if 2 or more Forwards opponent controlled "
				+ "were put from the field into the Break Zone this turn, your opponent discards 1 card.";
		List<AutoAbility> autos = CardData.parseAutoAbilities(text);

		assertTrue(autos.stream().anyMatch(a -> "enters the field".equals(a.trigger())),
				"the ETF half of the shared trigger");
		assertTrue(autos.stream().anyMatch(a -> "primed into".equals(a.trigger())
						&& "Jill".equals(a.triggerCard())),
				"the priming half, naming Jill as the primer");

		// The choice is capped at 2, optional, and restricted to dull Forwards.
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of());
		ActionResolver.parse("choose up to 2 dull Forwards. Break them.", null).accept(ctx);
		verify(ctx).selectCharacters(eq(2), eq(true), anyBoolean(), anyBoolean(),
				eq("dull"), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void setzerGainsCrystalOnlyAfterLosingOneOfHisOwnForwards() {
		String text = "if a Forward you controlled has been put from the field into the "
				+ "Break Zone this turn, gain 《C》.";
		Consumer<GameContext> fn = ActionResolver.parse(text, null);
		assertNotNull(fn);

		// "you controlled" — the opponent losing five Forwards satisfies nothing.
		GameContext theirs = gateCtx(0, 5);
		fn.accept(theirs);
		verify(theirs, never()).gainCrystal(anyInt());

		GameContext mine = gateCtx(1, 0);
		fn.accept(mine);
		verify(mine).gainCrystal(1);
	}

	@Test
	void rageliseGainsCrystalForEitherPlayersLoss() {
		// Ragelise names no controller, so either side's Forward satisfies it — the one card in
		// the family whose gate is unscoped, and the reason the scope group is allowed to be absent.
		String text = "if a Forward has been put from the field into the Break Zone this turn, gain 《C》.";
		Consumer<GameContext> fn = ActionResolver.parse(text, null);
		assertNotNull(fn);

		GameContext none = gateCtx(0, 0);
		fn.accept(none);
		verify(none, never()).gainCrystal(anyInt());

		GameContext theirs = gateCtx(0, 1);
		fn.accept(theirs);
		verify(theirs).gainCrystal(1);

		GameContext mine = gateCtx(1, 0);
		fn.accept(mine);
		verify(mine).gainCrystal(1);
	}

	@Test
	void ghidoPlacesThreeCountersInsteadOfOneAfterLosingACharacter() {
		CardData ghido = makeForward("Ghido", "Earth", 2, 7000);
		String text = "place 1 Knowledge Counter on Ghido. If a Character you controlled has been "
				+ "put from the field into the Break Zone this turn, place 3 Knowledge Counters "
				+ "on Ghido instead.";
		Consumer<GameContext> fn = ActionResolver.parse(text, ghido);
		assertNotNull(fn);

		// The base branch — the only one that used to be reachable.
		GameContext none = gateCtx(0, 0);
		fn.accept(none);
		verify(none).placeCounters(any(), eq("Knowledge"), eq(1));
		verify(none, never()).placeCounters(any(), anyString(), eq(3));

		// "a Character", not "a Forward": a Backup leaving satisfies it too, which is why the
		// gate passes a null type filter rather than "Forward".
		GameContext lost = gateCtx(1, 0);
		fn.accept(lost);
		verify(lost).placeCounters(any(), eq("Knowledge"), eq(3));
		verify(lost, never()).placeCounters(any(), anyString(), eq(1));
	}

	@Test
	void rainDealsItsDamageOnlyAfterLosingOneOfYourOwnForwards() {
		String text = "choose 1 Forward opponent controls. If a Forward you controlled has been "
				+ "put from the field into the Break Zone this turn, deal it 9000 damage.";
		Consumer<GameContext> fn = ActionResolver.parse(text, null);
		assertNotNull(fn);

		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext none = gateCtx(0, 0);
		when(none.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
		fn.accept(none);
		verify(none, never()).damageTarget(any(), anyInt());

		GameContext lost = gateCtx(1, 0);
		when(lost.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
		fn.accept(lost);
		verify(lost).damageTarget(t, 9000);
	}

	@Test
	void allThreeGateFormsAreNamedByTheirOwnParser() {
		// The three dispatch chains have to agree, and the name is what says which parser won.
		// If one of these comes back as OpponentDiscard / GainCrystal / PlaceCounters /
		// ChooseCharacter again, an effect parser has taken the sentence back and the gate is
		// being dropped exactly as it was before.
		assertEquals("IfPutFromFieldToBzThisTurn",
				ActionResolver.matchedPatternName(SHIVA_XVI_END_OF_TURN, null));
		assertEquals("IfPutFromFieldToBzThisTurn",
				ActionResolver.matchedPatternName(
						"if a Forward you controlled has been put from the field into the "
						+ "Break Zone this turn, gain 《C》.", null));
		assertEquals("IfPutFromFieldToBzThisTurnInstead",
				ActionResolver.matchedPatternName(
						"place 1 Knowledge Counter on Ghido. If a Character you controlled has been "
						+ "put from the field into the Break Zone this turn, place 3 Knowledge "
						+ "Counters on Ghido instead.", makeForward("Ghido", "Earth", 2, 7000)));
		assertEquals("IfPutFromFieldToBzThisTurnMidGate",
				ActionResolver.matchedPatternName(
						"choose 1 Forward opponent controls. If a Forward you controlled has been "
						+ "put from the field into the Break Zone this turn, deal it 9000 damage.", null));
	}

	// =========================================================================================
	// Keyword traits printed behind "[[br]] " — 3-099R / B-035 Angeal Penance and 13 others.
	//
	// The four keyword patterns each demanded the keyword butt straight up against the [[br]]
	// separator, and a good deal of the printed corpus puts a space there. Angeal Penance reads
	// "…in all situations. [[br]] Haste[[br]] When…" and so had no Haste at all: it could not
	// attack the turn it arrived, which is the whole of what the card is for.
	// =========================================================================================

	private static final String ANGEAL_PENANCE_TEXT =
			"Angeal Penance is also Card Name Angeal in all situations. [[br]] Haste[[br]] "
			+ "When Angeal Penance deals damage to your opponent, choose 1 damaged Forward. Break it.";

	@Test
	void angealPenanceHasHasteDespiteTheSpaceAfterTheSeparator() {
		assertTrue(CardData.parseTraits(ANGEAL_PENANCE_TEXT, "Angeal Penance")
						.contains(CardData.Trait.HASTE),
				"Haste sits behind \"[[br]] \" with a space, which used to match nothing");
	}

	@Test
	void aKeywordStillNeedsItsOwnLine() {
		// The widening is whitespace only. A keyword buried mid-sentence must not be picked up,
		// or every card that merely mentions Haste in its rules text would gain it.
		assertFalse(CardData.parseTraits(
						"When Cloud attacks, he gains Haste until the end of the turn.", "Cloud")
					.contains(CardData.Trait.HASTE),
				"a keyword named inside a sentence is not a keyword the card has");
	}

	@Test
	void theOtherKeywordsToleratedTheSameSpacing() {
		assertTrue(CardData.parseTraits("Something. [[br]] Brave[[br]] More.", "X")
				.contains(CardData.Trait.BRAVE));
		assertTrue(CardData.parseTraits("Something. [[br]]  First Strike[[br]] More.", "X")
				.contains(CardData.Trait.FIRST_STRIKE));
		assertTrue(CardData.parseTraits("Something. [[br]] Back Attack[[br]] More.", "X")
				.contains(CardData.Trait.BACK_ATTACK));
	}

	// =========================================================================================
	// 11-138S Sephiroth's end-of-turn upkeep: "remove 3 cards from your Break Zone from the game
	// or put Sephiroth into the Break Zone."
	//
	// This used to reach tryParseRemoveNamedFromGame, which read "3 cards from your Break Zone"
	// as the name of a card to find on the field and logged a warning when it could not. Neither
	// branch ran, so the upkeep cost nothing and Sephiroth never left play.
	// =========================================================================================

	private static final String SEPHIROTH_UPKEEP =
			"remove 3 cards from your Break Zone from the game or put Sephiroth into the Break Zone.";

	@Test
	void sephirothUpkeepIsNamedAsAChoiceNotAsANamedRemoval() {
		assertEquals("EffectOrPutSelfToBreakZone",
				ActionResolver.matchedPatternName(SEPHIROTH_UPKEEP,
						makeForward("Sephiroth", "Lightning", 3, 8000)),
				"RemoveNamedFromGame here is the bug: it treats the count phrase as a card name");
	}

	@Test
	void sephirothRemovesThreeWhenThatBranchIsTakenAndSurvives() {
		CardData seph = makeForward("Sephiroth", "Lightning", 3, 8000);
		Consumer<GameContext> fn = ActionResolver.parse(SEPHIROTH_UPKEEP, seph);
		assertNotNull(fn);

		GameContext ctx = mock(GameContext.class);
		// The player picks the alternative, and it succeeds.
		when(ctx.chooseActions(any(), anyList(), anyInt(), anyBoolean()))
				.thenAnswer(inv -> List.of(inv.<List<String>>getArgument(1).get(0)));
		when(ctx.effectMadeProgress()).thenReturn(true);

		fn.accept(ctx);

		verify(ctx).removeCardsFromBreakZoneFromGame(eq(3), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any());
		verify(ctx, never()).putSourceIntoBreakZone(any());
	}

	@Test
	void sephirothGoesToTheBreakZoneWhenThatBranchIsTaken() {
		CardData seph = makeForward("Sephiroth", "Lightning", 3, 8000);
		GameContext ctx = mock(GameContext.class);
		// The player picks the second option.
		when(ctx.chooseActions(any(), anyList(), anyInt(), anyBoolean()))
				.thenAnswer(inv -> List.of(inv.<List<String>>getArgument(1).get(1)));

		ActionResolver.parse(SEPHIROTH_UPKEEP, seph).accept(ctx);

		verify(ctx).putSourceIntoBreakZone(seph);
		verify(ctx, never()).removeCardsFromBreakZoneFromGame(anyInt(), anyBoolean(), anyBoolean(),
				anyBoolean(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyBoolean(), any(), any(), any(), any());
	}

	@Test
	void sephirothStillGoesWhenTheAlternativeCannotBeMet() {
		// Picking the removal with too few cards in the Break Zone is not a way out of the upkeep:
		// the removal fizzles, and the card goes anyway.
		CardData seph = makeForward("Sephiroth", "Lightning", 3, 8000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.chooseActions(any(), anyList(), anyInt(), anyBoolean()))
				.thenAnswer(inv -> List.of(inv.<List<String>>getArgument(1).get(0)));
		when(ctx.effectMadeProgress()).thenReturn(false);

		ActionResolver.parse(SEPHIROTH_UPKEEP, seph).accept(ctx);

		verify(ctx).putSourceIntoBreakZone(seph);
	}

	// =========================================================================================
	// 22-009H Jecht — "reduced by 1 for each Fire Character you control"
	//
	// "Character" is all three field rows. The reader reached the Monster row only on a literal
	// "Monster", so every one of the nine printings that scales on "[Element] Character" counted
	// Forwards and Backups and skipped Monsters outright.
	//
	// The same three lines matched elements by string equality against the printed value, which is
	// "Fire/Ice" on a multi-element card — so none of the 145 multi-element printings counted for
	// their own elements either. Both are fixed by going through effectiveContainsElement, which
	// is what every other element-filtered count in the engine already uses.
	// =========================================================================================

	private static final String JECHT_22_009H_COST =
			"The cost required to cast Jecht is reduced by 1 for each Fire Character you control.";

	/** Jecht as printed: Fire, cost 6, carrying the self-cost modifier off that sentence. */
	private static CardData makeJecht() {
		return new CardData(null, "Jecht", "Fire", 6, 9000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(JECHT_22_009H_COST, "Forward"),
				List.of(), List.of(), List.of(), List.of(),
				CardData.parseSelfCostModifiers(JECHT_22_009H_COST),
				List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, JECHT_22_009H_COST);
	}

	private static CardData plainMonster(String name, String element) {
		return new CardData(null, name, element, 2, 3000, "Monster", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, "");
	}

	@Test
	void jechtCostsHisPrintedCostOnAnEmptyBoard() {
		MainWindow mw = new MainWindow();
		assertEquals(6, mw.effectiveCastCost(makeJecht()));
	}

	@Test
	void jechtCountsFireMonstersAsCharacters() {
		// The reported bug: a Fire Monster is a Fire Character and must discount.
		MainWindow mw = new MainWindow();
		mw.placeCardInMonsterZone(plainMonster("Bomb", "Fire"));

		assertEquals(5, mw.effectiveCastCost(makeJecht()));
	}

	@Test
	void jechtCountsAllThreeRowsTogether() {
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeForward("Fire Fwd", "Fire", 3, 7000));
		mw.p1BackupCards[0] = makeForward("Fire Bkp", "Fire", 2, 0);
		mw.placeCardInMonsterZone(plainMonster("Fire Mon", "Fire"));

		assertEquals(3, mw.effectiveCastCost(makeJecht()), "one off per row, Monster included");
	}

	@Test
	void jechtIgnoresMonstersOfAnotherElement() {
		MainWindow mw = new MainWindow();
		mw.placeCardInMonsterZone(plainMonster("Ice Bomb", "Ice"));

		assertEquals(6, mw.effectiveCastCost(makeJecht()));
	}

	@Test
	void jechtIgnoresMonstersTheOpponentControls() {
		// "you control" — the opponent's board is not Jecht's discount.
		MainWindow mw = new MainWindow();
		mw.placeP2CardInMonsterZone(plainMonster("Their Bomb", "Fire"));

		assertEquals(6, mw.effectiveCastCost(makeJecht()));
	}

	@Test
	void aMultiElementCharacterCountsForEachOfItsElements() {
		// The second defect on the same lines: the element was compared by string equality against
		// the printed value, so "Fire/Ice" was never "Fire". 145 printings are multi-element.
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeForward("Fire/Ice Fwd", "Fire/Ice", 3, 7000));

		assertEquals(5, mw.effectiveCastCost(makeJecht()));
	}

	@Test
	void aMultiElementMonsterCountsToo() {
		MainWindow mw = new MainWindow();
		mw.placeCardInMonsterZone(plainMonster("Fire/Wind Mon", "Fire/Wind"));

		assertEquals(5, mw.effectiveCastCost(makeJecht()));
	}

	@Test
	void aBackupScalingStillReadsOnlyBackups() {
		// The Forward/Backup/Monster forms must stay narrow — widening "Character" must not have
		// widened them. 8-003C Ifrit's wording, checked against a board with one of each row.
		String ifrit = "The cost required to cast Ifrit is reduced by 1 for each Fire Backup you control.";
		CardData card = new CardData(null, "Ifrit", "Fire", 5, 8000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(ifrit, "Forward"),
				List.of(), List.of(), List.of(), List.of(),
				CardData.parseSelfCostModifiers(ifrit),
				List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, ifrit);

		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeForward("Fire Fwd", "Fire", 3, 7000));
		mw.placeCardInMonsterZone(plainMonster("Fire Mon", "Fire"));
		mw.p1BackupCards[0] = makeForward("Fire Bkp", "Fire", 2, 0);

		assertEquals(4, mw.effectiveCastCost(card), "only the Backup counts, not the other two rows");
	}

	// =========================================================================================
	// 26-073C Dyne — "choose 1 Forward. Deal it 4000 damage for each card you discarded to cast
	// Dyne." The only printing that scales a payoff off the cards pitched for CP to pay for it.
	//
	// FOLLOWUP_DAMAGE_FOR_EACH matches with find(), so it claimed the flat "4000 damage" out of
	// the front of the sentence and the multiplier was dropped: Dyne dealt 4000 whether you had
	// pitched nothing or four cards.
	//
	// The count is owner-checked through lastCastPaymentCard, because the seat-wide payment record
	// is simply the last payment made and nothing clears it when a card reaches the field some
	// other way. A Dyne put onto the field by an effect must deal nothing, not bill the opponent
	// for whatever the previous cast discarded.
	// =========================================================================================

	private static final String DYNE_26_073C_ETF =
			"choose 1 Forward. Deal it 4000 damage for each card you discarded to cast Dyne.";

	/** A mocked context reporting {@code discards} cards pitched to cast {@code payer}. */
	private static GameContext dyneCtx(CardData payer, int discards, ForwardTarget target) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.cardsDiscardedToCast(payer)).thenReturn(discards);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
			.thenReturn(List.of(target));
		return ctx;
	}

	@Test
	void dyneScalesItsDamageByTheCardsDiscardedToCastIt() {
		CardData dyne = makeForward("Dyne", "Earth", 6, 9000);
		Consumer<GameContext> fn = ActionResolver.parse(DYNE_26_073C_ETF, dyne);
		assertNotNull(fn);
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);

		GameContext one = dyneCtx(dyne, 1, t);
		fn.accept(one);
		verify(one).damageTarget(t, 4000);

		// Three discards is 12000, not the flat 4000 the old reading gave for every payment.
		GameContext three = dyneCtx(dyne, 3, t);
		fn.accept(three);
		verify(three).damageTarget(t, 12000);
	}

	@Test
	void dyneDealsNothingWhenNoCardsWereDiscarded() {
		// Paid entirely from Backups: the multiplier is 0, so there is no damage and no target to
		// pick. The old reading dealt a flat 4000 here, which is the most visible half of the bug.
		CardData dyne = makeForward("Dyne", "Earth", 6, 9000);
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = dyneCtx(dyne, 0, t);

		ActionResolver.parse(DYNE_26_073C_ETF, dyne).accept(ctx);

		verify(ctx, never()).damageTarget(any(), anyInt());
		verify(ctx).markEffectFizzled();
	}

	@Test
	void aDyneThatWasNeverPaidForDealsNothing() {
		// The owner check, at the real context boundary rather than against a mock: CardData is a
		// record, so two copies of one printing are equal, and a mock would match a stub for either
		// against the other. The production check is ==, which is the point — a Dyne put onto the
		// field by an effect must read 0 rather than inherit the discards that paid for the copy
		// cast a moment earlier.
		MainWindow mw = new MainWindow();
		CardData paidFor  = makeForward("Dyne", "Earth", 6, 9000);
		CardData arrived  = makeForward("Dyne", "Earth", 6, 9000);
		assertNotSame(paidFor, arrived);

		mw.lastCastPaymentCard = paidFor;
		mw.lastCastPaymentDiscardCount = 3;

		GameContext ctx = mw.buildGameContext(true);
		assertEquals(3, ctx.cardsDiscardedToCast(paidFor), "the copy actually paid for");
		assertEquals(0, ctx.cardsDiscardedToCast(arrived),
				"an equal copy that reached the field some other way is billed nothing");
	}

	@Test
	void dyneIsNamedForItsMultiplierNotAsFlatDamage() {
		assertEquals("ChooseCharacter / DamageForEachDiscardedToCast",
				ActionResolver.fullDescription(DYNE_26_073C_ETF, makeForward("Dyne", "Earth", 6, 9000)),
				"\"ChooseCharacter / Damage\" here is the bug: the multiplier reads as unread");
	}

	@Test
	void theDiscardCountIsCardsNotTheCpTheyProduced() {
		// A discard is worth 2 CP; the card counts cards. Recorded straight off the discard list,
		// so two discards paying 4 CP is a multiplier of 2.
		MainWindow mw = new MainWindow();
		mw.lastCastPaymentCard = makeForward("Dyne", "Earth", 6, 9000);
		mw.lastCastPaymentDiscardCount = 2;

		assertEquals(2, mw.buildGameContext(true).cardsDiscardedToCast(mw.lastCastPaymentCard));
	}

	@Test
	void theDiscardCountIsOwnerCheckedAtTheContextBoundary() {
		MainWindow mw = new MainWindow();
		mw.lastCastPaymentCard = makeForward("Something Else", "Fire", 3, 7000);
		mw.lastCastPaymentDiscardCount = 4;

		GameContext ctx = mw.buildGameContext(true);
		assertEquals(0, ctx.cardsDiscardedToCast(makeForward("Dyne", "Earth", 6, 9000)),
				"a card that was not the one paid for reads 0");
		assertEquals(0, ctx.cardsDiscardedToCast(null), "and null is not a payer either");
	}

	// =========================================================================================
	// 29-005L Cloud — "you may remove 3 Fire cards in your Break Zone and/or Category VII cards in
	// your Break Zone from the game. When you do so, search for 1 Fire Forward of cost 2 or less
	// and of power 5000 or less, and play it onto the field."
	//
	// Three separate things were wrong, and each sent a half of the ability somewhere else:
	//
	//   * The "and/or" removal was declined outright — the filters are a conjunction, so honouring
	//     the phrase through the single-filter removal would have asked for cards that are Fire
	//     *and* Category VII. The sentence then fell to tryParseRemoveNamedFromGame, which looked
	//     on the field for a card literally named "3 Fire cards in your Break Zone and/or Category
	//     VII cards" and logged a warning.
	//   * "of power 5000 or less" was not a clause the search pattern knew.
	//   * Nor was the comma in "…or less, and play it onto the field" — on its own enough to fail
	//     the whole match.
	//
	// Either search failure dropped the sentence through to playAllByNameFromOwnBreakZoneDull,
	// which replayed *Cloud itself* out of the Break Zone instead of searching the deck. That is
	// the most damaging of the three, and the reason the power and comma cases are pinned
	// separately below rather than only through the whole ability.
	// =========================================================================================

	private static final String CLOUD_29_005L_ETF =
			"remove 3 Fire cards in your Break Zone and/or Category VII cards in your Break Zone "
			+ "from the game. When you do so, search for 1 Fire Forward of cost 2 or less and of "
			+ "power 5000 or less, and play it onto the field.";

	private static CardData makeCloud29005L() {
		return new CardData(null, "Cloud", "Fire", 4, 8000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				"Warrior", "VII", null, "");
	}

	@Test
	void cloudRemovesFromTheUnionOfBothDescriptionsWithOneSharedCount() {
		Consumer<GameContext> fn = ActionResolver.parse(CLOUD_29_005L_ETF, makeCloud29005L());
		assertNotNull(fn);

		GameContext ctx = mock(GameContext.class);
		when(ctx.effectMadeProgress()).thenReturn(true);
		when(ctx.removeCardsFromBreakZoneFromGameEitherSpec(any(), any(), anyInt(), anyBoolean(), anyString()))
				.thenReturn(3);
		// The removal is the payoff's price, which is only taken when all 3 can be.
		when(ctx.breakZoneRemovalCapacity(any(), any(), anyInt(), any())).thenReturn(3);
		ArgumentCaptor<TargetSpec> a = ArgumentCaptor.forClass(TargetSpec.class);
		ArgumentCaptor<TargetSpec> b = ArgumentCaptor.forClass(TargetSpec.class);

		fn.accept(ctx);

		verify(ctx).removeCardsFromBreakZoneFromGameEitherSpec(
				a.capture(), b.capture(), eq(3), eq(false), anyString());
		// One selection over two pools: Fire cards, and Category VII cards.
		assertEquals("Fire", a.getValue().element());
		assertNull(a.getValue().categoryFilter(), "the Fire half carries no category requirement");
		assertEquals("VII", b.getValue().categoryFilter());
		assertNull(b.getValue().element(), "the Category half carries no element requirement");
		// "cards" is every type, and the count is shared rather than per-pool.
		assertTrue(a.getValue().inclForwards() && a.getValue().inclBackups()
				&& a.getValue().inclMonsters() && a.getValue().inclSummons());
		assertEquals(3, a.getValue().maxCount());
		assertEquals(3, b.getValue().maxCount());
		// And it must not have reached the field-scoped named removal that used to claim it.
		verify(ctx, never()).removeNamedCardFromGame(anyString());
	}

	@Test
	void cloudSearchesWithBothTheCostAndThePowerThreshold() {
		GameContext ctx = resolvingPayoffsAtOnce(mock(GameContext.class));
		when(ctx.effectMadeProgress()).thenReturn(true);
		when(ctx.removeCardsFromBreakZoneFromGameEitherSpec(any(), any(), anyInt(), anyBoolean(), anyString()))
				.thenReturn(3);

		ActionResolver.parse(CLOUD_29_005L_ETF, makeCloud29005L()).accept(ctx);

		verify(ctx).searchDeckForCardWithPower(eq(true), eq(false), eq(false), eq(false),
				eq(2), eq("less"), eq(5000), eq("less"),
				isNull(), isNull(), isNull(), eq("Fire"), isNull(), isNull(),
				eq("field"), eq(1), eq(false), isNull());
		// The mis-parse this replaced replayed Cloud out of the Break Zone instead of searching.
		verify(ctx, never()).playAllByNameFromOwnBreakZoneDull(anyString(), anyBoolean());
	}

	@Test
	void cloudSearchesOnlyIfTheRemovalActuallyHappened() {
		// "When you do so" — a removal that took nothing pays out nothing.
		GameContext ctx = mock(GameContext.class);
		when(ctx.removeCardsFromBreakZoneFromGameEitherSpec(any(), any(), anyInt(), anyBoolean(), anyString()))
				.thenReturn(0);
		when(ctx.effectMadeProgress()).thenReturn(false);

		ActionResolver.parse(CLOUD_29_005L_ETF, makeCloud29005L()).accept(ctx);

		verify(ctx, never()).searchDeckForCardWithPower(anyBoolean(), anyBoolean(), anyBoolean(),
				anyBoolean(), anyInt(), any(), anyInt(), any(), any(), any(), any(), any(), any(),
				any(), any(), anyInt(), anyBoolean(), any());
	}

	@Test
	void cloudsRemovalIsOptional() {
		// "you may" is lifted into the AutoAbility rather than left in the effect text, which is
		// what makes the prompt the trigger dispatcher's job.
		String full = "When Cloud enters the field, you may " + CLOUD_29_005L_ETF;
		List<AutoAbility> autos = CardData.parseAutoAbilities(full);
		assertEquals(1, autos.size());
		assertTrue(autos.get(0).youMay(), "the removal is optional");
		assertEquals("enters the field", autos.get(0).trigger());
	}

	@Test
	void theSiblingUnionRemovalReadsItsOwnTwoPools() {
		// 23-117L Chaos, the only other printing of the shape: "Job Chaos and/or Monsters".
		// Its halves are a Job filter and a bare type, which the Fire/Category pair does not cover.
		CardData chaos = makeForward("Chaos", "Dark", 4, 9000);
		Consumer<GameContext> fn = ActionResolver.parse(
				"remove 5 Job Chaos in your Break Zone and/or Monsters in your Break Zone from the game.",
				chaos);
		assertNotNull(fn);

		GameContext ctx = mock(GameContext.class);
		ArgumentCaptor<TargetSpec> a = ArgumentCaptor.forClass(TargetSpec.class);
		ArgumentCaptor<TargetSpec> b = ArgumentCaptor.forClass(TargetSpec.class);
		fn.accept(ctx);

		verify(ctx).removeCardsFromBreakZoneFromGameEitherSpec(
				a.capture(), b.capture(), eq(5), eq(false), anyString());
		assertEquals("Chaos", a.getValue().jobFilter());
		assertTrue(b.getValue().inclMonsters(), "the second half is Monsters");
		assertFalse(b.getValue().inclForwards(), "and only Monsters");
	}

	@Test
	void aJoinedPhraseWithAnUnreadableHalfIsStillDeclined() {
		// The blanket decline became a split, and the split must not become a way in for a phrase
		// neither half can be read: a removal that ignores part of its filter takes cards the card
		// text protects. "of the highest cost" is not a filter this engine expresses.
		//
		// Asserted against the removal parser rather than parse(), which has fallbacks below this
		// one and will hand back something for almost any sentence — the question here is only
		// whether *this* parser declines.
		assertNull(ActionResolverState.tryParseRemoveFromBreakZoneFromGame(
				"remove 3 Fire cards in your Break Zone and/or cards of the highest cost among them "
				+ "in your Break Zone from the game.", makeCloud29005L()),
				"a half nothing can read declines the whole removal");
		// The readable pair still parses, so the guard above is not simply refusing everything.
		assertNotNull(ActionResolverState.tryParseRemoveFromBreakZoneFromGame(
				"remove 3 Fire cards in your Break Zone and/or Category VII cards in your Break Zone "
				+ "from the game.", makeCloud29005L()));
	}

	@Test
	void theSearchPatternToleratesTheCommaBeforeItsDestination() {
		// The comma alone used to fail the whole match, with no power clause involved.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Search for 1 Fire Forward of cost 2 or less, and play it onto the field.",
				null).accept(ctx);

		verify(ctx).searchDeckForCard(eq(true), eq(false), eq(false), eq(false),
				eq(2), eq("less"), isNull(), isNull(), isNull(), eq("Fire"), isNull(), isNull(),
				eq("field"), eq(1), eq(false), isNull());
	}

	@Test
	void aSearchWithNoPowerClauseStillTakesTheOrdinaryRoute() {
		// The power-aware call is reserved for texts that state a threshold; everything else must
		// keep going through the search it went through before.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Search for 1 Fire Forward and play it onto the field.", null).accept(ctx);

		verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(), any(), anyInt(),
				anyBoolean(), any());
		verify(ctx, never()).searchDeckForCardWithPower(anyBoolean(), anyBoolean(), anyBoolean(),
				anyBoolean(), anyInt(), any(), anyInt(), any(), any(), any(), any(), any(), any(),
				any(), any(), anyInt(), anyBoolean(), any());
	}

	@Test
	void theDeckSearchPowerThresholdFiltersOnPrintedPower() {
		// Against a real deck, on the AI side to avoid the modal picker a P1 search opens.
		MainWindow mw = new MainWindow();
		CardData tooBig = makeForward("Big One",   "Fire", 2, 7000);
		CardData justOk = makeForward("Small One", "Fire", 2, 5000);
		mw.gameState.getP2MainDeck().add(tooBig);
		mw.gameState.getP2MainDeck().add(justOk);

		mw.searchDeckForCardWithPower(false, true, false, false, false,
				2, "less", 5000, "less", null, null, null, "Fire", null, null,
				"hand", 1, false, null);

		assertTrue(mw.gameState.getP2Hand().contains(justOk), "5000 is \"5000 or less\"");
		assertFalse(mw.gameState.getP2Hand().contains(tooBig), "7000 is over the threshold");
	}

	@Test
	void theSearchPowerThresholdDoesNotLeakIntoTheNextSearch() {
		// The threshold is a rider on a shared field, cleared in a finally. A search that follows
		// one carrying a threshold must see the whole deck again.
		MainWindow mw = new MainWindow();
		CardData big = makeForward("Big One", "Fire", 2, 7000);
		mw.gameState.getP2MainDeck().add(big);

		mw.searchDeckForCardWithPower(false, true, false, false, false,
				-1, null, 5000, "less", null, null, null, "Fire", null, null,
				"hand", 1, false, null);
		assertFalse(mw.gameState.getP2Hand().contains(big), "filtered out by the threshold");

		mw.searchDeckForCard(false, true, false, false, false, -1, null,
				null, null, null, "Fire", null, null, "hand", 1, false, null);
		assertTrue(mw.gameState.getP2Hand().contains(big), "the next search sees it again");
	}

	// =========================================================================================
	// "When it is put from the field into the Break Zone this turn, <effect>" — the delayed
	// consequence six printings hang off a card they have just chosen.
	//
	// Two separate faults, one on top of the other:
	//
	//   * AUTO_ABILITY_PATTERN's effect capture stopped at the next "When … " trigger header, and
	//     this clause looks like one — subject "it", verb "is put". So every auto ability carrying
	//     it was truncated in front of the clause and the whole consequence was discarded. Ritz
	//     20-062R lost its draw, 1-192S Cid Raines its discard, 1-211S Rygdea its dull, 20-130L
	//     Zenos its two-way choice. A negative lookahead fixes that, and is safe because every
	//     printing of the tail has subject "it"/"they" — no card uses it as a standing trigger.
	//   * Un-truncating alone made three of them worse rather than better: the delayed machinery
	//     only ever understood "draw N", so the other consequences were appended as ordinary
	//     secondary effects and fired immediately, on resolution, instead of when the marked
	//     Forward died. Zenos additionally collapsed to its first option, losing the Haste one.
	//
	// So the mark now carries an arbitrary effect rather than a card count, and the draw rides the
	// same path as the rest. The tests below pin the arming, the payload, and the firing.
	// =========================================================================================

	private static final String RITZ_20_062R_ETF =
			"choose 1 Forward opponent controls. Deal it 3000 damage. When it is put from the field "
			+ "into the Break Zone this turn, draw 1 card.";

	/** Runs an effect against a mock that hands back one opposing Forward, and returns the mock. */
	private static GameContext runChoosing(String text, CardData source) {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
		Consumer<GameContext> fn = ActionResolver.parse(text, source);
		assertNotNull(fn, "the ability must parse");
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void ritzKeepsItsDelayedClauseThroughTheAutoAbilitySplit() {
		// The truncation was upstream of the resolver: the clause never reached it at all.
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"When Ritz enters the field, choose 1 Forward opponent controls. Deal it 3000 damage. "
				+ "When it is put from the field into the Break Zone this turn, draw 1 card.");
		assertEquals(1, autos.size(), "one ability, not two — the clause is not a second trigger");
		assertTrue(autos.get(0).effectText().contains("draw 1 card"),
				"the delayed clause survives the effect capture");
	}

	@Test
	void ritzArmsItsDrawRatherThanDrawingOnResolution() {
		GameContext ctx = runChoosing(RITZ_20_062R_ETF, makeForward("Ritz", "Wind", 1, 3000));

		ArgumentCaptor<GameContext.DelayedBzEffect> armed =
				ArgumentCaptor.forClass(GameContext.DelayedBzEffect.class);
		verify(ctx).armEffectOnFieldToBzMark(armed.capture());
		assertEquals("DrawCards", armed.getValue().label());
		// The damage still happens now; only the draw waits.
		verify(ctx).damageTarget(any(), eq(3000));
		verify(ctx, never()).drawCards(anyInt());
	}

	@Test
	void theMarkIsArmedBeforeThePrimaryThatMayBreakTheTarget() {
		// Order is the whole point: a lethal primary must not consume the target before anything
		// is watching it.
		GameContext ctx = runChoosing(RITZ_20_062R_ETF, makeForward("Ritz", "Wind", 1, 3000));
		InOrder order = inOrder(ctx);
		order.verify(ctx).armEffectOnFieldToBzMark(any());
		order.verify(ctx).damageTarget(any(), anyInt());
	}

	@Test
	void theOtherPayloadsAreDelayedRatherThanImmediate() {
		// Each of these used to fire on resolution once the truncation was lifted, which is the
		// regression this whole mechanism exists to prevent.
		GameContext cid = runChoosing(
				"choose 1 dull Forward opponent controls. Deal it 4000 damage. When it is put from "
				+ "the field into the Break Zone this turn, your opponent discards 1 card from his/her hand.",
				makeForward("Cid Raines", "Ice", 2, 5000));
		verify(cid, never()).forceOpponentDiscard(anyInt());

		GameContext rygdea = runChoosing(
				"choose 1 active Forward. Deal it 3000 damage. When it is put from the field into "
				+ "the Break Zone this turn, choose 1 Forward opponent controls. Dull it.",
				makeForward("Rygdea", "Lightning", 2, 5000));
		verify(rygdea, never()).dullTarget(any());

		GameContext harlequin = runChoosing(
				"Choose 1 Job Manikin you control. It gains +2000 power until the end of the turn. "
				+ "When it is put from the field into the Break Zone this turn, break all the "
				+ "Card Name Phantasmal Harlequin you control.",
				makeForward("Phantasmal Harlequin", "Earth", 2, 0));
		// This one was never truncated — it is an action ability — but it was firing immediately
		// all the same, breaking every Harlequin the moment the boost resolved.
		verify(harlequin).armEffectOnFieldToBzMark(any());
	}

	@Test
	void zenosKeepsBothOfItsDelayedOptions() {
		// The immediate reading collapsed this to its first option and lost the Haste one.
		GameContext ctx = runChoosing(
				"choose 1 Forward of cost 3 or less. Break it. When it is put from the field into "
				+ "the Break Zone this turn, select 1 of the 2 following actions. "
				+ "\"Your opponent discards 1 card.\" \"Zenos gains Haste until the end of the turn.\"",
				makeForward("Zenos", "Dark", 4, 9000));

		ArgumentCaptor<GameContext.DelayedBzEffect> armed =
				ArgumentCaptor.forClass(GameContext.DelayedBzEffect.class);
		verify(ctx).armEffectOnFieldToBzMark(armed.capture());
		assertTrue(armed.getValue().label().contains("1 of 2"), armed.getValue().label());
		verify(ctx, never()).forceOpponentDiscard(anyInt());
	}

	@Test
	void theDelayedEffectFiresWhenTheMarkedForwardReachesTheBreakZone() {
		// End to end on a real board: mark, then send the Forward to the Break Zone.
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(victim, false);
		mw.placeP2CardInForwardZone(victim);
		for (int i = 0; i < 5; i++) mw.gameState.getP1MainDeck().add(makeForward("Deck " + i, "Wind", 1, 1000));
		int handBefore = mw.gameState.getP1Hand().size();

		GameContext ctx = mw.buildGameContext(true);
		ctx.markTargetEffectOnFieldToBzThisTurn(
				new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD),
				ritzDrawMark());

		mw.breakP2Forward(0);

		assertEquals(handBefore + 1, mw.gameState.getP1Hand().size(),
				"the mark's owner drew when the marked Forward was put into the Break Zone");
	}

	@Test
	void anUnmarkedForwardReachingTheBreakZoneFiresNothing() {
		MainWindow mw = new MainWindow();
		CardData bystander = makeForward("Bystander", "Fire", 3, 7000);
		// addToBreakZone reads the owner straight out of the identity map and unboxes it, so a
		// card fielded in a test without one never reaches the trigger under test.
		mw.gameState.getIdentity().put(bystander, false);
		mw.placeP2CardInForwardZone(bystander);
		for (int i = 0; i < 5; i++) mw.gameState.getP1MainDeck().add(makeForward("Deck " + i, "Wind", 1, 1000));
		int handBefore = mw.gameState.getP1Hand().size();

		mw.breakP2Forward(0);

		assertEquals(handBefore, mw.gameState.getP1Hand().size());
	}

	@Test
	void bahamutsDelayedPingIsGatedOnTheOpponentsDamageCount() {
		// 29-013H's delayed half carries its own condition — "if your opponent has received 5
		// points of damage or less" — and it was being dropped by the same find() hazard as the
		// gates elsewhere: the ping fired whatever the opponent's damage count.
		String delayed = "if your opponent has received 5 points of damage or less, "
				+ "Bahamut deals your opponent 1 point of damage.";
		CardData bahamut = makeSummon("Bahamut", "Fire", 6, "");
		Consumer<GameContext> fn = ActionResolver.parse(delayed, bahamut);
		assertNotNull(fn);

		GameContext healthy = mock(GameContext.class);
		when(healthy.opponentDamageCount()).thenReturn(5);
		fn.accept(healthy);
		verify(healthy).dealDamageToOpponent(1);

		// A ceiling, not a floor: past it the payoff stops rather than starts.
		GameContext hurt = mock(GameContext.class);
		when(hurt.opponentDamageCount()).thenReturn(6);
		fn.accept(hurt);
		verify(hurt, never()).dealDamageToOpponent(anyInt());
	}

	@Test
	void theMarkIsSpentOnceAndDoesNotSurviveTheCard() {
		// A card can only leave the field for the Break Zone once, and the mark is consumed on the
		// way through — a second arrival of an equal card must not re-fire it.
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(victim, false);
		mw.placeP2CardInForwardZone(victim);
		for (int i = 0; i < 5; i++) mw.gameState.getP1MainDeck().add(makeForward("Deck " + i, "Wind", 1, 1000));

		mw.buildGameContext(true).markTargetEffectOnFieldToBzThisTurn(
				new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD),
				ritzDrawMark());
		mw.breakP2Forward(0);
		int afterFirst = mw.gameState.getP1Hand().size();

		// Put the same card object back on the field and break it again.
		mw.placeP2CardInForwardZone(victim);
		mw.breakP2Forward(0);

		assertEquals(afterFirst, mw.gameState.getP1Hand().size(), "the mark was spent");
	}

	// =========================================================================================
	// Three followups that had no reader — 23-077H Azul, 21-074L Neo Exdeath, 7-067L Galuf.
	//
	// Each was reported as "ChooseCharacter / ?", and the "?" was doing real work: it said the
	// engine chose a target and then did nothing with it. Galuf's was the dangerous one — the
	// compulsion behind its optional cost was picked up as an ordinary secondary and applied
	// without anyone paying for it.
	// =========================================================================================

	/** Runs a choose-and-act against a mock that offers one opposing Forward. */
	private static GameContext runChoose(String text, CardData source, int xValue) {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
		Consumer<GameContext> fn = ActionResolver.parse(text, source, xValue);
		assertNotNull(fn, "the ability must parse");
		fn.accept(ctx);
		return ctx;
	}

	private static final String AZUL_23_077H_ECHO =
			"choose up to 1 Forward opponent controls. Deal it the same amount of damage.";

	@Test
	void azulEchoesTheDamageItWasDealt() {
		// "The same amount" is not in the text — it is the size of the damage instance that fired
		// the trigger, which the dispatcher puts on the stack entry as its xValue.
		GameContext ctx = runChoose(AZUL_23_077H_ECHO, makeForward("Azul", "Lightning", 4, 8000), 7000);
		verify(ctx).damageTarget(any(), eq(7000));
	}

	@Test
	void azulEchoesNothingWithNoDamageInstanceBehindIt() {
		// An entry carrying nothing there deals no damage rather than guessing at one.
		GameContext ctx = runChoose(AZUL_23_077H_ECHO, makeForward("Azul", "Lightning", 4, 8000), 0);
		verify(ctx, never()).damageTarget(any(), anyInt());
		verify(ctx).markEffectFizzled();
	}

	@Test
	void theExcludedEchoStillBelongsToItsOwnDispatchPath() {
		// 27-007H Gulool Ja Ja prints the same followup with "other than that Forward", and that
		// one is dispatched by AutoAbilityTriggers and resolved by DamageResolver rather than by
		// the choose chain. Naming it off the whole sentence is what keeps the two apart.
		assertEquals("ChooseCharacter / DamageSameAmount",
				ActionResolver.fullDescription(
						"choose 1 Forward opponent controls other than that Forward. "
						+ "Deal it the same amount of damage.",
						makeAutoAbilityForward("Gulool Ja Ja", GULOOL_JA_JA_TEXT)));
	}

	@Test
	void neoExdeathRemovesWhatItChoseAndSweepsTheOpposingBoard() {
		GameContext ctx = runChoose(
				"choose 2 Backups you control. Remove them, and all the Forwards and Monsters "
				+ "opponent controls from the game.",
				makeForward("Neo Exdeath", "Earth", 8, 10000), 0);

		verify(ctx).removeTargetFromGame(any());
		// The sweep is opponent-scoped and covers Forwards and Monsters but not Backups: the text
		// names two rows, and taking the third would clear a board half the card never mentions.
		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.REMOVE_FROM_GAME),
				eq(true), eq(false), eq(true), eq(true), eq(false),
				isNull(), eq(-1), isNull(), eq(-1), isNull(), isNull(), any(), isNull());
	}

	@Test
	void galufsCompulsionSitsBehindItsOptionalCost() {
		// The bug: the pay clause read as unclaimed and the compulsion behind it was applied as a
		// free secondary. Nothing may reach the target until the cost is actually paid.
		CardData galuf = makeForward("Galuf", "Earth", 5, 9000);
		GameContext ctx = runChoose(
				"choose 1 Forward. You may pay  《Earth》《Earth》. If you do so, it must block Galuf "
				+ "this turn if possible.", galuf, 0);

		verify(ctx).mayPayElementCpToEffect(eq("Earth"), eq(2), any());
		// Not granted directly: it is inside the onPay callback, which the mock never runs.
		verify(ctx, never()).grantFieldAbilityUntilEndOfTurn(any(), anyString());
	}

	@Test
	void galufChargesForBothEarthNotOne() {
		// The run is two 《Earth》, and matching only the first token is what left the whole gate
		// unread. A count of 1 here would sell the compulsion at half price.
		ArgumentCaptor<Integer> count = ArgumentCaptor.forClass(Integer.class);
		GameContext ctx = runChoose(
				"choose 1 Forward. You may pay 《Earth》《Earth》. If you do so, it must block Galuf "
				+ "this turn if possible.", makeForward("Galuf", "Earth", 5, 9000), 0);
		verify(ctx).mayPayElementCpToEffect(eq("Earth"), count.capture(), any());
		assertEquals(2, count.getValue());
	}

	@Test
	void aSingleElementPayGateIsUnchanged() {
		// 3-030L Kuja's 《Ice》 — the shape that already worked, which the widened run must not
		// have disturbed. It was one of ten cards a first attempt at Galuf quietly took over.
		GameContext ctx = runChoose(
				"choose 1 Forward. You may pay 《Ice》. If you do so, Freeze it.",
				makeForward("Kuja", "Ice", 3, 7000), 0);
		verify(ctx).mayPayElementCpToEffect(eq("Ice"), eq(1), any());
	}

	@Test
	void aPayRunNamingTwoDifferentElementsIsNotChargedForOneOfThem() {
		// The run has to be one element repeated: the payment charges one element at a time, so a
		// mixed run must not be read as a cost of whichever token came first.
		//
		// Asserted on the payment rather than on the followup name — the trailing "Freeze it" is
		// claimed by the freeze followup whatever the gate does, so a name assertion here would
		// pass or fail for reasons that have nothing to do with the cost.
		GameContext ctx = runChoose(
				"choose 1 Forward. You may pay 《Fire》《Ice》. If you do so, Freeze it.",
				makeForward("Nobody", "Fire", 3, 7000), 0);
		verify(ctx, never()).mayPayElementCpToEffect(any(), anyInt(), any());
		verify(ctx, never()).mayPayElementCpToEffect(any(), any());
	}

	// =========================================================================================
	// "Choose 1 X in your opponent's Break Zone. Play it onto your field." — 19-127L Relm (a
	// Monster) and 22-048H Nanaa Mihgo (a Forward of cost 2 or less).
	//
	// The followup matched nothing: FOLLOWUP_PLAY_ONTO_FIELD wants "onto [the] field" with nothing
	// between, and "onto your field" has a word there. Both cards chose a target and then did
	// nothing with it.
	//
	// The side it lands on is the whole point of the wording, and it is what separates this from
	// the ordinary salvage play: that one returns the card to the field belonging to the Break Zone
	// it came out of, which here would hand the opponent their own Monster back.
	// =========================================================================================

	private static final String RELM_19_127L_STEAL =
			"Choose 1 Monster in your opponent's Break Zone. Play it onto your field.";

	@Test
	void relmTakesTheMonsterOntoHerOwnField() {
		MainWindow mw = new MainWindow();
		CardData theirMonster = plainMonster("Cactuar", "Wind");
		mw.gameState.getIdentity().put(theirMonster, false);   // owned by P2
		mw.gameState.getP2BreakZone().add(theirMonster);

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE)));
		ActionResolver.parse(RELM_19_127L_STEAL, makeForward("Relm", "Water", 2, 5000)).accept(ctx);

		assertTrue(mw.p1MonsterCards.contains(theirMonster), "it lands on the resolving player's field");
		assertFalse(mw.p2MonsterCards.contains(theirMonster), "and not back on its owner's");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty(), "it left the Break Zone it came from");
	}

	@Test
	void theStolenCardIsStillOwnedByTheOpponent() {
		// Control is which row it sits in; ownership is what decides whose Break Zone it returns to
		// when it later leaves the field. Taking the card must not rewrite that — otherwise it
		// would break into the wrong player's Break Zone for the rest of the game.
		MainWindow mw = new MainWindow();
		CardData theirMonster = plainMonster("Cactuar", "Wind");
		mw.gameState.getIdentity().put(theirMonster, false);
		mw.gameState.getP2BreakZone().add(theirMonster);

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE)));
		ActionResolver.parse(RELM_19_127L_STEAL, makeForward("Relm", "Water", 2, 5000)).accept(ctx);

		assertEquals(Boolean.FALSE, mw.gameState.getIdentity().get(theirMonster),
				"still the opponent's card, on our side of the table");
	}

	@Test
	void nanaaMihgoTakesAForwardTheSameWay() {
		// The sibling printing, whose pool is a Forward of cost 2 or less rather than a Monster —
		// the same followup, so wiring one wired both.
		MainWindow mw = new MainWindow();
		CardData theirForward = makeForward("Cheap One", "Fire", 2, 3000);
		mw.gameState.getIdentity().put(theirForward, false);
		mw.gameState.getP2BreakZone().add(theirForward);

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE)));
		ActionResolver.parse(
				"Choose 1 Forward of cost 2 or less in your opponent's Break Zone. Play it onto your field.",
				makeForward("Nanaa Mihgo", "Wind", 4, 7000)).accept(ctx);

		assertTrue(mw.p1ForwardCards.contains(theirForward), "onto the resolving player's Forward row");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

	@Test
	void theOrdinarySalvagePlayStillReturnsToItsOwnSide() {
		// The existing "Play it onto the field" wording must keep putting the card back on the side
		// whose Break Zone it came from — widening that would quietly turn every salvage into a
		// steal.
		MainWindow mw = new MainWindow();
		CardData mine = makeForward("Mine", "Fire", 2, 3000);
		mw.gameState.getIdentity().put(mine, true);
		mw.gameState.getP1BreakZone().add(mine);

		GameContext ctx = mw.buildGameContext(true);
		ctx.playTargetOntoField(new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE));

		assertTrue(mw.p1ForwardCards.contains(mine));
	}

	@Test
	void aConditionInFrontOfThePhraseIsNotClaimedUngated() {
		// The followup is anchored end to end on purpose. Other printings put a condition before
		// the same phrase — 7-087R Exdeath's "if its cost is equal to or less than the number of
		// Backups you control" — and a find() claimed the play out of the middle of the sentence
		// and ran it ungated, which is strictly stronger than the card.
		//
		// This used to assert "ChooseCharacter / ?", the unread marker that was the right answer
		// while nothing could read the gate: better an unread card than a Forward that arrives
		// whatever it costs. The gate is wired now, so the standard the test was holding — that
		// the play never runs ungated — is met by reading it rather than by refusing it. What must
		// never come back is the bare "PlayOntoField" this card reported before the marker went in;
		// see exdeathDeclinesAForwardDearerThanHisBackupCount for the behavioural half.
		assertEquals("ChooseCharacter / PlayIfCostLeFieldCount",
				ActionResolver.fullDescription(
						"choose 1 Forward from either player's Break Zone. If its cost is equal to "
						+ "or less than the number of Backups you control, play it onto your field.",
						makeForward("Exdeath", "Lightning", 6, 0)));
	}

	@Test
	void bothPrintingsAreNamedForTheSideTheyPlayOnto() {
		assertEquals("ChooseCharacter / PlayOntoOwnField",
				ActionResolver.fullDescription(RELM_19_127L_STEAL,
						makeForward("Relm", "Water", 2, 5000)));
		assertEquals("ChooseCharacter / PlayOntoOwnField",
				ActionResolver.fullDescription(
						"Choose 1 Forward of cost 2 or less in your opponent's Break Zone. "
						+ "Play it onto your field.",
						makeForward("Nanaa Mihgo", "Wind", 4, 7000)));
	}

	// =========================================================================================
	// The second options of 19-127L Relm and 22-048H Nanaa Mihgo.
	//
	// Nanaa's is the existing "choose a Summon in a Break Zone, cast it free, remove it from the
	// game after use" family, pointed at the opponent's Break Zone instead of her own. The
	// PlayableEntry javadoc already named her — the borrowing machinery was built with this card
	// in mind and only the selection side was missing.
	//
	// Relm's is a replacement armed against a cast that has not happened yet, which is what makes
	// it the only member of that family needing new state: everything else names a card already
	// sitting in a Break Zone.
	// =========================================================================================

	private static final String RELM_19_127L_RECAST =
			"During this turn, if your next Summon of cost 4 or less cast from your hand is put "
			+ "into the Break Zone, remove it from the game instead. Then, cast it again without "
			+ "paying the cost.";

	private static final String NANAA_22_048H_BORROW =
			"Choose 1 Summon of cost 3 or less in your opponent's Break Zone. Cast it as though you "
			+ "owned it without paying the cost. If you cast it, remove that Summon from the game "
			+ "after use instead of putting it in the Break Zone.";

	@Test
	void nanaaBorrowsFromTheOpponentsBreakZoneRatherThanHerOwn() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(NANAA_22_048H_BORROW, makeForward("Nanaa Mihgo", "Wind", 4, 7000)).accept(ctx);

		// The zone flag is the whole difference from 9-103R Iedolas and 29-033L Terra.
		verify(ctx).chooseSummonInBzByMaxCostFreeCastRfgAfterUse(eq(3), any(), eq(true), isNull(), eq(false));
	}

	@Test
	void theOwnBreakZoneSiblingsStillReadTheirOwnZone() {
		// Widening the pattern to admit "your opponent's" must not have flipped the printings that
		// say "your".
		GameContext iedolas = mock(GameContext.class);
		ActionResolver.parse(
				"Choose 1 Summon of cost 4 or less in your Break Zone. Cast it without paying the "
				+ "cost. Remove that Summon from the game after use instead of putting it in the "
				+ "Break Zone.", makeForward("Iedolas", "Water", 4, 0)).accept(iedolas);
		verify(iedolas).chooseSummonInBzByMaxCostFreeCastRfgAfterUse(eq(4), any(), eq(false), isNull(), eq(false));
	}

	@Test
	void nanaaCastsTheSummonOutOfTheOpponentsBreakZoneAndRemovesItAfterUse() {
		MainWindow mw = new MainWindow();
		CardData theirSummon = makeSummon("Their Summon", "Fire", 3, "Draw 1 card.");
		CardData drawn       = makeForward("Drawn", "Fire", 1, 1000);
		mw.gameState.getIdentity().put(theirSummon, true);
		mw.gameState.getIdentity().put(drawn, false);
		mw.gameState.getP1BreakZone().add(theirSummon);
		mw.gameState.getP2MainDeck().add(drawn);

		mw.buildGameContext(false)
				.chooseSummonInBzByMaxCostFreeCastRfgAfterUse(3, Set.of(), true, null, false);

		assertTrue(mw.gameState.getP1BreakZone().isEmpty(), "cast as the ability resolves");
		assertTrue(mw.p2Turn.summonCastThisTurn);
		StackEntry cast = mw.gameState.peekStack();
		assertSame(theirSummon, cast.source());
		assertFalse(cast.isP1(), "by the player who took it");

		mw.resolveTopOfStack();
		assertEquals(List.of(drawn), mw.gameState.getP2Hand(), "who has its effect");
		assertEquals(List.of(theirSummon), mw.gameState.getP1PermanentRfp(), "and its owner has it removed");
		assertTrue(mw.gameState.getP1BreakZone().isEmpty());
	}

	@Test
	void aBreakZoneSummonThatCannotBeCastNowStaysThere() {
		// Not kept for later in the turn: "Cast it without paying the cost." is now or never.
		MainWindow mw = new MainWindow();
		CardData bolt = makeSummon("Bolt", "Fire", 3, "Choose 1 Forward. Deal it 5000 damage.");
		mw.gameState.getIdentity().put(bolt, false);
		mw.gameState.getP2BreakZone().add(bolt);

		mw.buildGameContext(false)
				.chooseSummonInBzByMaxCostFreeCastRfgAfterUse(4, Set.of(), false, null, false);

		assertEquals(List.of(bolt), mw.gameState.getP2BreakZone(), "no Forward for it to choose");
		assertTrue(mw.gameState.getStack().isEmpty());
		assertTrue(mw.bzPlayableP2.isEmpty(), "and no leave to cast it later");
	}

	@Test
	void relmArmsTheNextSummonRatherThanActingImmediately() {
		MainWindow mw = new MainWindow();
		ActionResolver.parse(RELM_19_127L_RECAST, makeForward("Relm", "Water", 2, 5000))
				.accept(mw.buildGameContext(true));

		assertEquals(4, mw.p1Turn.summonRecastArmedMaxCost);
		assertEquals(0, mw.p2Turn.summonRecastArmedMaxCost, "the opponent is not armed");
	}

	@Test
	void theArmedMarkerIsAOneShotAndRespectsTheCostCeiling() {
		MainWindow mw = new MainWindow();
		mw.p1Turn.summonRecastArmedMaxCost = 4;

		// Too expensive: the marker is untouched and waits for a cheaper one.
		CardData big = makeSummon("Big", "Fire", 5, "");
		mw.armSummonRecastIfWatched(big, true);
		assertEquals(4, mw.p1Turn.summonRecastArmedMaxCost);
		assertFalse(mw.rfgAfterUseSummons.contains(big));

		// The first matching Summon consumes it...
		CardData first = makeSummon("First", "Fire", 4, "");
		mw.armSummonRecastIfWatched(first, true);
		assertEquals(0, mw.p1Turn.summonRecastArmedMaxCost, "consumed — \"your next Summon\"");
		assertTrue(mw.rfgAfterUseSummons.contains(first));
		assertTrue(mw.recastFreeAfterRfgSummons.contains(first));

		// ...and a second one that turn is unaffected.
		CardData second = makeSummon("Second", "Fire", 2, "");
		mw.armSummonRecastIfWatched(second, true);
		assertFalse(mw.rfgAfterUseSummons.contains(second));
	}

	@Test
	void theSummonRelmWatchesForIsCastAgainAsSoonAsItIsUsed() {
		MainWindow mw = new MainWindow();
		CardData draw = makeSummon("Draw", "Water", 2, "Draw 1 card.");
		mw.gameState.getIdentity().put(draw, false);
		for (int i = 0; i < 3; i++) {
			CardData c = makeForward("Deck " + i, "Ice", 1, 1000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}
		mw.p2Turn.summonRecastArmedMaxCost = 4;
		mw.armSummonRecastIfWatched(draw, false);
		mw.showFreeSummonOnStack(draw, false);

		mw.resolveTopOfStack();
		assertEquals(1, mw.gameState.getP2Hand().size());
		assertSame(draw, mw.gameState.peekStack().source(), "back on the Stack");
		assertTrue(mw.gameState.getP2PermanentRfp().isEmpty());

		mw.resolveTopOfStack();
		assertEquals(2, mw.gameState.getP2Hand().size());
		assertTrue(mw.gameState.getStack().isEmpty(), "once");
		assertEquals(List.of(draw), mw.gameState.getP2BreakZone());
	}

	@Test
	void aNonSummonNeverConsumesTheMarker() {
		MainWindow mw = new MainWindow();
		mw.p1Turn.summonRecastArmedMaxCost = 4;
		mw.armSummonRecastIfWatched(makeForward("A Forward", "Fire", 2, 3000), true);
		assertEquals(4, mw.p1Turn.summonRecastArmedMaxCost, "it watches Summons only");
	}

	@Test
	void bothSecondOptionsAreNamedRatherThanReportedUnread() {
		assertEquals("SelectFollowingActions(1 of 2: ChooseCharacter / PlayOntoOwnField | ArmNextSummonRecast)",
				ActionResolver.fullDescription(
						"select 1 of the 2 following actions. "
						+ "\"Choose 1 Monster in your opponent's Break Zone. Play it onto your field.\" "
						+ "\"" + RELM_19_127L_RECAST + "\"",
						makeForward("Relm", "Water", 2, 5000)));
	}

	// =========================================================================================
	// 13-110H Unei — another way into the free-cast borrowing family.
	//
	// It ends where Terra and Nanaa Mihgo end: a Summon the ability user casts out of a Break Zone
	// without paying for it. What differs is how the Summon is picked.
	//
	// Unei is the only card in the corpus that hands the choice to two players — the controller
	// puts two Summons up and the opponent takes one away, so what the controller is really
	// choosing is which pair they are willing to be talked down to. That makes the opponent's half
	// a SELECT (rule 11.11.5.1), which is not subject to "cannot be chosen", where the
	// controller's half one sentence earlier is an ordinary choose and is.
	//
	// 23-124L Eiko, wired alongside it, is tested in LimitBehaviorTest. Her text stays here for
	// 22-110L Citra's test in the next section, which tells the two search payoffs apart.
	// =========================================================================================

	private static final String UNEI_13_110H =
			"Choose 2 Summons, each with a different cost in your Break Zone. Your opponent "
			+ "selects 1 Summon among them. You may cast the other Summon without paying the cost. "
			+ "If you cast it, remove that Summon from the game after use instead of putting it in "
			+ "the Break Zone.";

	private static final String EIKO_23_124L =
			"search for 1 Summon and remove it from the game. You can cast it without paying the "
			+ "cost this turn.";

	@Test
	void uneiIsReadAsOneTwoPlayerDecisionRatherThanAPlainBreakZoneChoose() {
		// It parsed before this was wired — as ChooseCharacter, with the opponent's half dropped
		// and the tail read as a bare "remove from the game". That is the failure mode the whole
		// sentence-spanning pattern exists to stop: a partial match here is strictly stronger than
		// the printed card, since it never gives the opponent their say.
		assertEquals("ChooseSummonsDiffCostOppSelectsOther",
				ActionResolver.matchedPatternName(UNEI_13_110H, makeForward("Unei", "Ice", 5, 8000)));
	}

	@Test
	void uneiRoutesToTheTwoSidedPrimitiveCarryingItsCount() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(UNEI_13_110H, makeForward("Unei", "Ice", 5, 8000)).accept(ctx);
		verify(ctx).chooseSummonsDiffCostOpponentSelectsOtherFreeCastRfg(2);
	}

	@Test
	void uneiCastsTheSummonTheOpponentPassedOver() {
		CardData cheap = makeSummon("Cheap", "Ice", 2, "");
		CardData dear  = makeSummon("Dear",  "Ice", 5, "");
		MainWindow mw = new MainWindow() {
			// P1 answers for itself here: it selects the dear one.
			@Override List<ForwardTarget> selectBreakZoneTargets(boolean chooserIsP1, List<ForwardTarget> eligible,
					List<CardData> zone, int count, PickGate gate, String title, String waitPrompt,
					Supplier<List<ForwardTarget>> cpuPick) {
				return chooserIsP1 ? eligible.stream().filter(t -> zone.get(t.idx()) == dear).toList()
						: super.selectBreakZoneTargets(false, eligible, zone, count, gate, title, waitPrompt, cpuPick);
			}
		};
		for (CardData c : List.of(cheap, dear)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2BreakZone().add(c);
		}

		mw.buildGameContext(false).chooseSummonsDiffCostOpponentSelectsOtherFreeCastRfg(2);

		assertSame(cheap, mw.gameState.peekStack().source(), "the Summon left over is cast");
		assertEquals(List.of(dear), mw.gameState.getP2BreakZone(), "the one the opponent selected is not");
		mw.resolveTopOfStack();
		assertEquals(List.of(cheap), mw.gameState.getP2PermanentRfp(), "removed from the game after use");
	}

	@Test
	void uneiOffersOnlyWhatTheBreakZoneCanActuallyFieldAtDistinctCosts() {
		// One Summon is all there is to put up, so the opponent takes it and there is no "other".
		MainWindow mw = new MainWindow();
		CardData only = makeSummon("Only", "Ice", 3, "");
		mw.gameState.getIdentity().put(only, true);
		mw.gameState.getP1BreakZone().add(only);

		mw.buildGameContext(true).chooseSummonsDiffCostOpponentSelectsOtherFreeCastRfg(2);

		assertTrue(mw.gameState.getStack().isEmpty(), "nothing survives a one-card offer");
		assertTrue(mw.gameState.getP1BreakZone().contains(only));
	}

	@Test
	void uneiIsNotClaimedWhenTheOpponentsHalfIsMissing() {
		// Anchored end to end: without the select, the text is a different card and must fall
		// through rather than be resolved as Unei minus her drawback.
		assertNotEquals("ChooseSummonsDiffCostOppSelectsOther",
				ActionResolver.matchedPatternName(
						"Choose 2 Summons, each with a different cost in your Break Zone. You may "
						+ "cast the other Summon without paying the cost.",
						makeForward("Unei", "Ice", 5, 8000)));
	}

	@Test
	void distinctCostsRefusesASecondPickOfTheSameCost() {
		CardData two      = makeSummon("Two",      "Ice", 2, "");
		CardData alsoTwo  = makeSummon("Also Two", "Fire", 2, "");
		CardData five     = makeSummon("Five",     "Ice", 5, "");
		assertFalse(PickGate.DISTINCT_COSTS.allows(List.of(two), alsoTwo));
		assertTrue(PickGate.DISTINCT_COSTS.allows(List.of(two), five));
		assertEquals(1, PickGate.DISTINCT_COSTS.maxSelectable(List.of(two, alsoTwo), 2),
				"a zone holding one cost can only field one pick");
	}

	// =========================================================================================
	// 22-110L Citra and 22-111L Raegen — "Choose N cards in your Break Zone. Remove them from the
	// game. If <something about the Elements of what went>, <payoff>."
	//
	// One sentence shape, two printings, and both were coming apart at the full stops. Left to the
	// sentence splitter the removal resolved on its own and the payoff was claimed by the generic
	// chain with nothing in front of it — Raegen played a free Forward onto the field whatever he
	// had removed, which is strictly stronger than the card, and Citra's cast was dropped entirely
	// while her search was read as a second removal of the cards she had already taken.
	//
	// The condition reads what was actually removed, not what was asked for, which is why it
	// cannot be a filter on the choice: the player picks freely and finds out afterwards whether
	// they built the set the card wanted.
	// =========================================================================================

	private static final String CITRA_22_110L =
			"Choose 5 cards in your Break Zone. Remove them from the game. If all the cards removed "
			+ "by this effect are of the same Element, search for 1 Summon of cost 3 or less and "
			+ "remove it from the game. Then, cast it without paying the cost.";

	private static final String RAEGEN_22_111L =
			"Choose 4 cards in your Break Zone. Remove them from the game. If there are 4 or more "
			+ "different Elements among cards removed by this effect, search for 1 Forward of cost "
			+ "4 or less other than Multi-Element and play it onto the field.";

	/** Runs {@code text} against a context whose Break Zone removal answers with {@code removed}. */
	private static GameContext runBzGate(String text, CardData source, List<CardData> removed) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.chooseCardsInOwnBzRemoveFromGame(anyInt())).thenReturn(removed);
		ActionResolver.parse(text, source).accept(ctx);
		return ctx;
	}

	@Test
	void bothPrintingsAreReadAsOneGatedAbilityRatherThanThreeSentences() {
		assertEquals("ChooseBzCardsRfgElementGate",
				ActionResolver.matchedPatternName(CITRA_22_110L, makeForward("Citra", "Light", 3, 7000)));
		assertEquals("ChooseBzCardsRfgElementGate",
				ActionResolver.matchedPatternName(RAEGEN_22_111L, makeForward("Raegen", "Dark", 6, 9000)));
	}

	@Test
	void theGateNamesThePayoffItGuards() {
		assertEquals("ChooseBzCardsRfgElementGate(5, all one Element: SearchSummonRfgThenCastFree)",
				ActionResolver.fullDescription(CITRA_22_110L, makeForward("Citra", "Light", 3, 7000)));
		assertEquals("ChooseBzCardsRfgElementGate(4, 4+ Elements: SearchDeck)",
				ActionResolver.fullDescription(RAEGEN_22_111L, makeForward("Raegen", "Dark", 6, 9000)));
	}

	@Test
	void citraSearchesOnlyWhenEveryRemovedCardSharesAnElement() {
		CardData citra = makeForward("Citra", "Light", 3, 7000);
		verify(runBzGate(CITRA_22_110L, citra, List.of(
						makeSummon("A", "Light", 1, ""), makeSummon("B", "Light", 2, ""),
						makeSummon("C", "Light", 3, ""), makeSummon("D", "Light", 4, ""),
						makeSummon("E", "Light", 5, ""))))
				.searchSummonRfgThenCastFree(3, null);

		verify(runBzGate(CITRA_22_110L, citra, List.of(
						makeSummon("A", "Light", 1, ""), makeSummon("B", "Fire", 2, ""))),
				never()).searchSummonRfgThenCastFree(anyInt(), any());
	}

	@Test
	void aMultiElementCardIsOfEveryElementItPrints() {
		// "Of the same Element" is shared, not equal: a Fire/Ice card and a Fire card are both of
		// Fire. Read as equality this removal would fail the condition, which is not what a
		// Multi-Element card means.
		CardData citra = makeForward("Citra", "Light", 3, 7000);
		verify(runBzGate(CITRA_22_110L, citra, List.of(
						makeSummon("Mono", "Fire", 1, ""), makeSummon("Multi", "Fire/Ice", 2, ""))))
				.searchSummonRfgThenCastFree(3, null);

		// ...and two Multi-Element cards sharing nothing still fail it.
		verify(runBzGate(CITRA_22_110L, citra, List.of(
						makeSummon("One", "Fire/Ice", 1, ""), makeSummon("Two", "Wind/Earth", 2, ""))),
				never()).searchSummonRfgThenCastFree(anyInt(), any());
	}

	@Test
	void raegenCountsElementsAcrossWhatWasRemoved() {
		CardData raegen = makeForward("Raegen", "Dark", 6, 9000);
		// Four cards, four Elements — the threshold is met exactly.
		verify(runBzGate(RAEGEN_22_111L, raegen, List.of(
						makeSummon("A", "Fire", 1, ""),  makeSummon("B", "Ice", 2, ""),
						makeSummon("C", "Wind", 3, ""),  makeSummon("D", "Earth", 4, ""))))
				.searchDeckForCard(eq(true), eq(false), eq(false), eq(false),
						eq(4), eq("less"), any(), any(), any(), any(), any(), eq("Multi-Element"),
						eq("field"), eq(1), eq(false), any());

		// Four cards but only three Elements — one short.
		verify(runBzGate(RAEGEN_22_111L, raegen, List.of(
						makeSummon("A", "Fire", 1, ""),  makeSummon("B", "Ice", 2, ""),
						makeSummon("C", "Wind", 3, ""),  makeSummon("D", "Wind", 4, ""))),
				never()).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
						anyInt(), any(), any(), any(), any(), any(), any(), any(),
						any(), anyInt(), anyBoolean(), any());
	}

	@Test
	void aRemovalThatTookNothingNeverPaysOut() {
		// "All the cards removed by this effect are of the same Element" is vacuously true over an
		// empty removal, which is plainly not what the card means — an empty Break Zone must not
		// hand Citra a free Summon.
		CardData citra = makeForward("Citra", "Light", 3, 7000);
		verify(runBzGate(CITRA_22_110L, citra, List.of()), never())
				.searchSummonRfgThenCastFree(anyInt(), any());
	}

	@Test
	void raegensPayoffSearchesRatherThanReplayingRaegenHimself() {
		// The payoff parses on its own, and used to parse *wrongly*: "other than Multi-Element" was
		// not in the search pattern's exclusion group, so the sentence fell past it to a matcher
		// that read the bare "play it onto the field" as playing the source card.
		assertEquals("SearchDeck",
				ActionResolver.matchedPatternName(
						"search for 1 Forward of cost 4 or less other than Multi-Element and play "
						+ "it onto the field",
						makeForward("Raegen", "Dark", 6, 9000)));
	}

	@Test
	void citrasPayoffCastsNowWhereEikosOffersAPermission() {
		assertEquals("SearchSummonRfgThenCastFree",
				ActionResolver.matchedPatternName(
						"search for 1 Summon of cost 3 or less and remove it from the game. Then, "
						+ "cast it without paying the cost.",
						makeForward("Citra", "Light", 3, 7000)));
		assertEquals("SearchSummonRfgFreeCastThisTurn",
				ActionResolver.matchedPatternName(EIKO_23_124L, makeForward("Eiko", "Earth", 6, 9000)));
	}

	@Test
	void theGateIsRefusedOutrightWhenItsPayoffCannotBeRead() {
		// Fail closed: a gate whose payoff is dropped looks like it worked, where an ability
		// reported unread is a gap somebody is looking at. The parser is asked directly because
		// declining hands the text back to the chain, which still has its own reading of the
		// opening sentence — what must not happen is this parser claiming it.
		String unreadablePayoff =
				"Choose 5 cards in your Break Zone. Remove them from the game. If all the cards "
				+ "removed by this effect are of the same Element, wibble the frobnitz.";
		CardData citra = makeForward("Citra", "Light", 3, 7000);
		assertNull(ActionResolverBreak.tryParseChooseBzCardsRfgElementGate(unreadablePayoff, citra, 0));
		assertNotEquals("ChooseBzCardsRfgElementGate",
				ActionResolver.matchedPatternName(unreadablePayoff, citra));
	}

	@Test
	void theRemovalReportsWhatActuallyWentRatherThanWhatWasPicked() {
		MainWindow mw = new MainWindow();
		List<CardData> bz = mw.gameState.getP2BreakZone();
		CardData a = makeSummon("A", "Fire", 1, "");
		CardData b = makeSummon("B", "Ice",  2, "");
		for (CardData c : List.of(a, b)) { mw.gameState.getIdentity().put(c, false); bz.add(c); }

		// The AI takes the first legal run, which on a two-card zone is both of them.
		List<CardData> removed = mw.buildGameContext(false).chooseCardsInOwnBzRemoveFromGame(4);

		assertEquals(2, removed.size(), "a zone holding 2 gives up 2, not 4");
		assertTrue(removed.containsAll(List.of(a, b)));
		assertTrue(bz.isEmpty());
		assertTrue(mw.gameState.getP2RemovedFromGame().containsAll(List.of(a, b)));
	}

	@Test
	void citrasSearchedSummonIsRemovedFromTheGameAndThenCast() {
		MainWindow mw = new MainWindow();
		CardData summon = makeSummon("Fetched", "Light", 2, "");
		CardData tooDear = makeSummon("Too Dear", "Light", 9, "");
		mw.gameState.getIdentity().put(summon,  false);
		mw.gameState.getIdentity().put(tooDear, false);
		mw.gameState.getP2MainDeck().add(summon);
		mw.gameState.getP2MainDeck().add(tooDear);

		mw.buildGameContext(false).searchSummonRfgThenCastFree(3, null);

		assertFalse(mw.gameState.getP2MainDeck().contains(summon), "it left the deck");
		assertFalse(mw.gameState.getP2RemovedFromGame().contains(summon),
				"and came back out of the RFG zone to be cast");
		assertTrue(mw.p2Turn.summonCastThisTurn, "the cast is real, not a permission");
		assertTrue(mw.gameState.getP2MainDeck().contains(tooDear), "the cost ceiling is honoured");
	}

	// =========================================================================================
	// 17-071R Dorando — two allowances over one Break Zone.
	//
	// "Choose up to 1 Forward in your Break Zone and up to 1 Backup in your Break Zone" is a
	// Forward's worth and a Backup's worth, not one pick from a pool holding both. The choose
	// chain reads a single pool, so it took the Forward, left "and up to 1 Backup in your Break
	// Zone" as an unread followup, and handed back half of what the card prints — which is why it
	// showed as "ChooseCharacter / ? + AddToHand" rather than as unparsed.
	//
	// Two selections in printed order, then one action over both, is the shape
	// tryParseChooseFwdPowerLeAndOptOppBzFwdRfp already uses for the corpus's other two-pool
	// printing.
	// =========================================================================================

	private static final String DORANDO_17_071R =
			"choose up to 1 Forward in your Break Zone and up to 1 Backup in your Break Zone. "
			+ "Add them to your hand.";

	@Test
	void dorandoIsReadAsTwoAllowancesRatherThanOne() {
		CardData dorando = makeForward("Dorando", "Earth", 3, 7000);
		assertEquals("ChooseUpTo1EachInOwnBzToHand",
				ActionResolver.matchedPatternName(DORANDO_17_071R, dorando));
		assertEquals("ChooseUpTo1EachInOwnBz / AddToHand",
				ActionResolver.fullDescription(DORANDO_17_071R, dorando));
	}

	@Test
	void dorandoAsksTheBreakZoneTwice_onceForEachType() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		ForwardTarget fwd = new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE);
		ForwardTarget bkp = new ForwardTarget(true, 3, ForwardTarget.CardZone.BREAK_ZONE);
		when(ctx.selectCharactersFromBreakZone(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				eq(true), eq(false), eq(false),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(fwd)));
		when(ctx.selectCharactersFromBreakZone(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				eq(false), eq(true), eq(false),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(bkp)));

		ActionResolver.parse(DORANDO_17_071R, makeForward("Dorando", "Earth", 3, 7000)).accept(ctx);

		// One allowance each, both "up to" — taking neither is a legal answer to both halves.
		verify(ctx).selectCharactersFromBreakZone(eq(1), eq(true), eq(false), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), eq(true), eq(false), eq(false),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx).selectCharactersFromBreakZone(eq(1), eq(true), eq(false), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), eq(false), eq(true), eq(false),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx).addTargetToHand(fwd);
		verify(ctx).addTargetToHand(bkp);
	}

	@Test
	void dorandoTakesTheHigherIndexFirst() {
		// Both picks index the same Break Zone, so taking the low one out first would shift the
		// index the high one was recorded at and hand back the wrong card.
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		ForwardTarget low  = new ForwardTarget(true, 1, ForwardTarget.CardZone.BREAK_ZONE);
		ForwardTarget high = new ForwardTarget(true, 4, ForwardTarget.CardZone.BREAK_ZONE);
		when(ctx.selectCharactersFromBreakZone(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				eq(true), eq(false), eq(false),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(low)));
		when(ctx.selectCharactersFromBreakZone(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				eq(false), eq(true), eq(false),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(high)));

		ActionResolver.parse(DORANDO_17_071R, makeForward("Dorando", "Earth", 3, 7000)).accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).addTargetToHand(high);
		order.verify(ctx).addTargetToHand(low);
	}

	@Test
	void dorandoTakesNothingWhenTheBreakZoneOffersNothing() {
		// "Up to" on both halves: an empty Break Zone is not a failure, it is no cards.
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharactersFromBreakZone(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(),
				anyBoolean(), any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>());

		ActionResolver.parse(DORANDO_17_071R, makeForward("Dorando", "Earth", 3, 7000)).accept(ctx);

		verify(ctx, never()).addTargetToHand(any());
	}

	@Test
	void aSingleAllowanceStillReachesTheOrdinaryChooseChain() {
		// The new pattern is anchored end to end, so either half on its own is left where it was.
		assertEquals("ChooseCharacter",
				ActionResolver.matchedPatternName(
						"choose up to 1 Forward in your Break Zone. Add it to your hand.",
						makeForward("Dorando", "Earth", 3, 7000)));
	}

	// =========================================================================================
	// 29-008L Zidane, and the three other printings that remove the top of their own deck.
	//
	// Both halves of the card were broken, in opposite ways.
	//
	// The removal — "Remove the top 2 cards of your deck from the game. You can cast them at any
	// time you could normally cast them this turn." — was claimed by REMOVE_TOP_OF_DECK_FROM_GAME,
	// which matches with find() and stops at the first full stop. All four printings spent deck
	// cards and dropped the only sentence that makes the removal worth anything: the cards reached
	// the removed-from-game zone and could never be cast.
	//
	// The other ability — "When you cast a card removed from the game, …" — was not extracted at
	// all. AUTO_ABILITY_PATTERN's trigger list is closed, that phrase was not on it, and a card
	// text that matches no trigger yields no AutoAbility, so the ability simply did not exist.
	// =========================================================================================

	private static final String ZIDANE_29_008L_TEXT =
			"When you cast a card removed from the game, choose 1 Forward opponent controls. "
			+ "Deal it 5000 damage.[[br]]When Zidane enters the field or attacks, remove the top 2 "
			+ "cards of your deck from the game. You can cast them at any time you could normally "
			+ "cast them this turn.";

	private static final String ZIDANE_29_008L_REMOVAL =
			"remove the top 2 cards of your deck from the game. You can cast them at any time you "
			+ "could normally cast them this turn.";

	private static final String MOG_17_040C_REMOVAL =
			"remove the top card of your deck from the game. You can cast it this turn. "
			+ "The cost required to cast it is reduced by 2 (it cannot become 0).";

	@Test
	void theRemovalAndThePermissionAreReadAsOneEffect() {
		CardData zidane = makeForward("Zidane", "Fire", 2, 7000);
		assertEquals("RemoveTopOfDeckRfgCastableThisTurn",
				ActionResolver.matchedPatternName(ZIDANE_29_008L_REMOVAL, zidane));
		assertEquals("RemoveTopOfDeckRfgCastableThisTurn",
				ActionResolver.fullDescription(ZIDANE_29_008L_REMOVAL, zidane),
				"named the same way by both chains — fullDescription trims the trailing full stop "
				+ "along with the restriction sentences it strips, which the pattern allows for");
	}

	@Test
	void theBareRemovalWithNoPermissionIsLeftWhereItWas() {
		// Anchored at the start and requiring the permission clause, so the printings that only
		// remove still reach the parser they always did.
		assertEquals("RemoveTopOfDeckFromGame",
				ActionResolver.matchedPatternName("Remove the top 3 cards of your deck from the game.",
						makeForward("Someone", "Fire", 2, 7000)));
	}

	@Test
	void zidaneRemovesTwoAndAsksForNoDiscount() {
		GameContext ctx = mock(GameContext.class);
		CardData zidane = makeForward("Zidane", "Fire", 2, 7000);
		ActionResolver.parse(ZIDANE_29_008L_REMOVAL, zidane).accept(ctx);
		verify(ctx).removeTopCardsOfDeckFromGameCastableThisTurn(2, zidane, 0, false);
	}

	@Test
	void mogCarriesItsDiscountAndItsFloor() {
		GameContext ctx = mock(GameContext.class);
		CardData mog = makeForward("Mog (XIII-2)", "Ice", 3, 0);
		ActionResolver.parse(MOG_17_040C_REMOVAL, mog).accept(ctx);
		verify(ctx).removeTopCardsOfDeckFromGameCastableThisTurn(1, mog, 2, true);
	}

	@Test
	void theRemovedCardsBecomeCastableFromTheRemovedFromGameZone() {
		MainWindow mw = new MainWindow();
		CardData top    = makeForward("Top", "Fire", 3, 5000);
		CardData second = makeForward("Second", "Fire", 4, 6000);
		CardData buried = makeForward("Buried", "Fire", 5, 7000);
		for (CardData c : List.of(top, second, buried)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}

		mw.buildGameContext(false)
				.removeTopCardsOfDeckFromGameCastableThisTurn(2, null, 0, false);

		assertTrue(mw.gameState.getP2RemovedFromGame().containsAll(List.of(top, second)));
		assertTrue(mw.bzPlayableP2.containsKey(top), "and castable — this is what was dropped");
		assertTrue(mw.bzPlayableP2.containsKey(second));
		assertTrue(mw.bzPlayableP2.get(top).expiresThisTurn(), "\"this turn\"");
		assertFalse(mw.bzPlayableP2.get(top).freeCast(), "castable, not free");
		assertEquals(3, mw.bzPlayableP2.get(top).effectiveCost(top), "no discount on this printing");
		assertTrue(mw.gameState.getP2MainDeck().contains(buried), "only the top 2 went");
	}

	@Test
	void mogsDiscountStopsAtOneRatherThanReachingZero() {
		// "(It cannot become 0)" is a floor on the price, applied against the card's own cost at
		// registration — which is why PlayableEntry needs no floor of its own.
		MainWindow mw = new MainWindow();
		CardData cheap = makeForward("Cheap", "Ice", 1, 1000);
		mw.gameState.getIdentity().put(cheap, false);
		mw.gameState.getP2MainDeck().add(cheap);

		mw.buildGameContext(false).removeTopCardsOfDeckFromGameCastableThisTurn(1, null, 2, true);

		assertEquals(1, mw.bzPlayableP2.get(cheap).effectiveCost(cheap),
				"a cost-1 card still costs 1, not nothing");
	}

	@Test
	void andTakesTheWholeDiscountWhenThereIsRoomForIt() {
		MainWindow mw = new MainWindow();
		CardData dear = makeForward("Dear", "Ice", 5, 9000);
		mw.gameState.getIdentity().put(dear, false);
		mw.gameState.getP2MainDeck().add(dear);

		mw.buildGameContext(false).removeTopCardsOfDeckFromGameCastableThisTurn(1, null, 2, true);

		assertEquals(3, mw.bzPlayableP2.get(dear).effectiveCost(dear));
	}

	@Test
	void zidanesOtherAbilityIsExtractedAtAll() {
		// It was not: a card text matching no trigger in AUTO_ABILITY_PATTERN yields no
		// AutoAbility, so this half of the card had no existence to debug.
		List<AutoAbility> autos = CardData.parseAutoAbilities(ZIDANE_29_008L_TEXT);
		assertEquals(2, autos.size(), "both halves of the card");
		assertTrue(autos.stream().anyMatch(a -> a.trigger().equals("cast removed card")),
				"the cast-a-removed-card watcher");
		assertTrue(autos.stream().anyMatch(a -> a.trigger().equals("enters the field or attacks")));
	}

	@Test
	void castingOutOfTheRemovedFromGameZoneFiresTheWatcher() {
		MainWindow mw = new MainWindow();
		CardData zidane = makeJobForwardWithAutos("Zidane", "Fire", 7000, null, ZIDANE_29_008L_TEXT);
		placeP2Forward(mw, zidane);
		CardData borrowed = makeForward("Borrowed", "Fire", 1, 1000);
		mw.gameState.getIdentity().put(borrowed, false);
		mw.gameState.addToPermanentRfp(borrowed);
		PlayableEntry entry =
				new PlayableEntry(PlayableEntry.SourceZone.RFP, 0, false, true, false, true);
		mw.registerBorrowedPlayable(false, borrowed, entry);

		mw.executePlayFromBzP2(borrowed, entry, 0, List.of(), Map.of(), List.of(), Map.of());

		assertTrue(castRemovedWatcherFired(mw, zidane), "the watcher fired");
	}

	/** Whether {@code watcher}'s "cast removed card" ability is waiting on the Stack. */
	private static boolean castRemovedWatcherFired(MainWindow mw, CardData watcher) {
		return mw.gameState.getStack().stream().anyMatch(e -> e.source() == watcher
				&& e.autoAbility() != null
				&& e.autoAbility().trigger().equals("cast removed card"));
	}

	@Test
	void butCastingOutOfABreakZoneDoesNot() {
		// The zone is what the trigger names, and a borrowed cast out of a Break Zone reaches the
		// same code — which is why the event is raised where the source zone is still known.
		MainWindow mw = new MainWindow();
		CardData zidane = makeJobForwardWithAutos("Zidane", "Fire", 7000, null, ZIDANE_29_008L_TEXT);
		placeP2Forward(mw, zidane);
		CardData borrowed = makeForward("Borrowed", "Fire", 1, 1000);
		mw.gameState.getIdentity().put(borrowed, false);
		mw.gameState.getP2BreakZone().add(borrowed);
		PlayableEntry entry =
				new PlayableEntry(PlayableEntry.SourceZone.BREAK_ZONE, 0, false, true, false, true);
		mw.registerBorrowedPlayable(false, borrowed, entry);

		mw.executePlayFromBzP2(borrowed, entry, 0, List.of(), Map.of(), List.of(), Map.of());

		assertFalse(castRemovedWatcherFired(mw, zidane),
				"a Break Zone is not the removed-from-game zone");
	}

	// =========================================================================================
	// Re-179L/16-129L Chaos — "your opponent selects 1 Forward other than Light or Dark they
	// control. You gain control of it."
	//
	// Two gaps, and the card sat between them. OPPONENT_SELECTS_PATTERN had no way to say "other
	// than <Element>", so the whole sentence failed to match — Chaos is the only printing in the
	// family that excludes one. And the family's followup arms cover break-zone, dull and
	// return-to-hand, with everything else falling to a logging no-op; gaining control was not
	// among them, so even once the selection read, the effect would have done nothing.
	//
	// The exclusion belongs to the *selection*, not to what happens afterwards: a Forward the card
	// puts out of reach must never be offered, because the opponent handing one over and the effect
	// then declining to act on it is a different card — one that can be answered by controlling
	// nothing but Light and Dark.
	// =========================================================================================


	private static CardData chaos16129L() { return makeForward("Chaos", "Dark", 11, 11000); }

	@Test
	void chaosIsReadAsAnOpponentSelectionRatherThanLeftUnparsed() {
		assertEquals("OpponentSelects",
				ActionResolver.matchedPatternName(CHAOS_16_129L, chaos16129L()));
		assertNotNull(ActionResolver.parse(CHAOS_16_129L, chaos16129L()));
	}

	@Test
	void theExclusionReachesTheSelectionItself() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget picked = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(), any(), any(),
				anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any()))
				.thenReturn(new ArrayList<>(List.of(picked)));

		ActionResolver.parse(CHAOS_16_129L, chaos16129L()).accept(ctx);

		verify(ctx).opponentSelectsOwnCharacters(eq(1), anyBoolean(), any(), any(),
				eq("Light or Dark"), anyInt(), any(),
				eq(true), eq(false), eq(false), any());
		verify(ctx).gainControlOfForward(picked, "permanent", false);
	}

	@Test
	void aSelectionWithNoExclusionStillPassesNone() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(), any(), any(),
				anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any()))
				.thenReturn(new ArrayList<>());

		ActionResolver.parse("your opponent selects 1 Forward they control. Put it into the Break Zone.",
				chaos16129L()).accept(ctx);

		verify(ctx).opponentSelectsOwnCharacters(eq(1), anyBoolean(), any(), any(),
				isNull(), anyInt(), any(), eq(true), eq(false), eq(false), any());
	}

	@Test
	void theBorrowedFormIsToldApartFromTheKeptOne() {
		// "Gain control of it" is a prefix of "gain control of it until the end of the turn", so the
		// unqualified arm is checked second — otherwise Chaos's wording would claim both and a
		// borrowed Forward would never go home.
		GameContext ctx = mock(GameContext.class);
		ForwardTarget picked = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(), any(), any(),
				anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any()))
				.thenReturn(new ArrayList<>(List.of(picked)));

		ActionResolver.parse("your opponent selects 1 Forward they control. "
				+ "You gain control of it until the end of the turn.", chaos16129L()).accept(ctx);

		verify(ctx).gainControlOfForward(picked, "endOfTurn", false);
		verify(ctx, never()).gainControlOfForward(any(), eq("permanent"), anyBoolean());
	}

	@Test
	void chaosTakesAForwardTheExclusionAllows() {
		MainWindow mw = new MainWindow();
		CardData fire  = makeForward("Fire Forward", "Fire", 2, 5000);
		CardData light = makeForward("Light Forward", "Light", 1, 3000);
		placeP2Forward(mw, fire);
		placeP2Forward(mw, light);

		ActionResolver.parse(CHAOS_16_129L, chaos16129L()).accept(mw.buildGameContext(true));

		assertTrue(mw.p1ForwardCards.contains(fire), "changed sides");
		assertFalse(mw.p2ForwardCards.contains(fire));
		assertTrue(mw.p2ForwardCards.contains(light),
				"the Light Forward was never on offer, cheap as it is");
	}

	@Test
	void andTakesNothingFromABoardOfNothingButLightAndDark() {
		MainWindow mw = new MainWindow();
		CardData light = makeForward("Light Forward", "Light", 1, 3000);
		CardData dark  = makeForward("Dark Forward",  "Dark",  2, 5000);
		placeP2Forward(mw, light);
		placeP2Forward(mw, dark);

		ActionResolver.parse(CHAOS_16_129L, chaos16129L()).accept(mw.buildGameContext(true));

		assertTrue(mw.p1ForwardCards.isEmpty(), "nothing was eligible to be handed over");
		assertEquals(2, mw.p2ForwardCards.size());
	}

	@Test
	void aMultiElementForwardCarryingAnExcludedElementIsExcludedByIt() {
		// A Light/Fire Forward is a Light Forward, so "other than Light or Dark" puts it out of
		// reach the same way a mono-Light one is.
		MainWindow mw = new MainWindow();
		CardData multi = makeForward("Light/Fire Forward", "Light/Fire", 1, 3000);
		CardData fire  = makeForward("Fire Forward", "Fire", 5, 9000);
		placeP2Forward(mw, multi);
		placeP2Forward(mw, fire);

		ActionResolver.parse(CHAOS_16_129L, chaos16129L()).accept(mw.buildGameContext(true));

		assertTrue(mw.p1ForwardCards.contains(fire),
				"the dearer Fire Forward, because the cheap one was not eligible");
		assertTrue(mw.p2ForwardCards.contains(multi));
	}

	// =========================================================================================
	// 18-033R Yuna — the one card that was falling through the opponent-selects followups.
	//
	// Chasing Chaos turned up a trailing "followup not yet implemented" no-op on that parser, and
	// exactly one corpus ability whose followup had no arm. It never actually reached the no-op:
	// tryParseAllFieldEffect, six hundred lines earlier in the chain, claimed Yuna off her second
	// sentence — so no selection was made, nothing was spared, and the sweep reached both sides of
	// the board rather than the opponent's.
	//
	// The cause was in ALL_FIELD_EFFECT_PATTERN, not in the ordering: every filter group after
	// "all the" is optional, so under find() the pattern matched the bare "Dull and Freeze all "
	// with no target type and no side. "All the other X" is never a sweep of its own — in all four
	// printings that word points back at a card the same ability chose or had the opponent select.
	// =========================================================================================


	private static CardData yuna18033R() { return makeForward("Yuna", "Ice", 3, 7000); }

	@Test
	void yunaIsReadAsASelectionRatherThanABoardWideSweep() {
		assertEquals("OpponentSelects",
				ActionResolver.matchedPatternName(YUNA_18_033R, yuna18033R()));
		assertEquals("OpponentSelects / DullFreezeOtherOppForwards",
				ActionResolver.fullDescription(YUNA_18_033R, yuna18033R()));
	}

	@Test
	void aGenuineFieldSweepStillReadsAsOne() {
		// The guard refuses "all the other …" and nothing else: a sweep that names no back-reference
		// is still a sweep.
		assertEquals("AllFieldEffect",
				ActionResolver.matchedPatternName(
						"Dull and Freeze all the Forwards opponent controls.", yuna18033R()));
		assertEquals("AllFieldEffect",
				ActionResolver.matchedPatternName("Break all the Forwards.", yuna18033R()));
	}

	@Test
	void yunaSparesTheSelectedForwardAndTakesTheRest() {
		MainWindow mw = new MainWindow();
		CardData spared = makeForward("Cheap",  "Fire", 1, 3000);
		CardData other1 = makeForward("Middle", "Fire", 2, 5000);
		CardData other2 = makeForward("Dear",   "Fire", 3, 7000);
		placeP2Forward(mw, spared);
		placeP2Forward(mw, other1);
		placeP2Forward(mw, other2);
		CardData mine = makeForward("Mine", "Ice", 2, 5000);
		mw.gameState.getIdentity().put(mine, true);
		mw.placeCardInForwardZone(mine);

		ActionResolver.parse(YUNA_18_033R, yuna18033R()).accept(mw.buildGameContext(true));

		// The AI gives up what it can best spare, which is its cheapest — and that is the one the
		// card leaves alone.
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "the selected Forward is spared");
		assertFalse(mw.p2ForwardFrozen.get(0));
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(1));
		assertTrue(mw.p2ForwardFrozen.get(1));
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(2));
		assertTrue(mw.p2ForwardFrozen.get(2));
		// The old reading swept both sides of the table.
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0), "the caster's own row is untouched");
		assertFalse(mw.p1ForwardFrozen.get(0));
	}

	@Test
	void yunaDoesNothingToALoneForwardBecauseItIsTheOneSpared() {
		MainWindow mw = new MainWindow();
		CardData only = makeForward("Only", "Fire", 2, 5000);
		placeP2Forward(mw, only);

		ActionResolver.parse(YUNA_18_033R, yuna18033R()).accept(mw.buildGameContext(true));

		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0));
		assertFalse(mw.p2ForwardFrozen.get(0));
	}

	// =========================================================================================
	// Ninja 12-013C / 27-104C: "Choose 1 Forward. It gains \"<auto ability>\" until the end of
	// the turn."
	//
	// Effect wiring + board behaviour. Both are the turn-scoped twin of Lich 21-079R's permanent
	// grant, and neither had a reader: 27-104C fell off the end of the followup chain as
	// "followup not yet implemented", and 12-013C was caught by the multi-sentence quoted-grant
	// guard, which is what kept the damage followup from taking "Deal it 5000 damage" out of the
	// middle of the quotation and having the Ninja deal it.
	//
	// The grant is handed over parsed, so the trigger dispatcher reads it as it reads a printed
	// ability. That is also where 27-104C's half needed work: the "deals damage to opponent"
	// dispatch matched its subject by card name only, so a quotation saying "this Forward" — the
	// only way a granted ability can name its holder — landed and then sat inert.
	// =========================================================================================

	private static final String NINJA_12_013C =
			"Choose 1 Forward. It gains \"When this Forward attacks, choose 1 Forward. "
			+ "Deal it 5000 damage.\" until the end of the turn.";

	private static final String NINJA_12_013C_GRANT =
			"When this Forward attacks, choose 1 Forward. Deal it 5000 damage.";

	private static final String NINJA_27_104C =
			"Choose 1 Forward. It gains \"When this Forward deals damage to your opponent, "
			+ "draw 1 card.\" until the end of the turn.";

	private static final String NINJA_27_104C_GRANT =
			"When this Forward deals damage to your opponent, draw 1 card.";

	/** A board with cards left in P1's deck and an empty hand, so a draw is observable. */
	private static MainWindow stockedBoard() {
		MainWindow mw = new MainWindow();
		mw.gameState.initializeDeck(List.of(
				makeForward("Deck Card A", "Fire", 2, 5000),
				makeForward("Deck Card B", "Fire", 2, 5000)), List.of());
		mw.gameState.getP1Hand().clear();
		return mw;
	}

	/** A mock that answers one chosen Forward, the way the Vallaide grant beside this one is driven. */
	private static GameContext mockChoosing(ForwardTarget chosen) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(chosen)));
		return ctx;
	}

	@Test
	void ninjaHandsTheChosenForwardTheQuotedAttackTrigger() {
		GameContext ctx = mockChoosing(fwd(true, 0));

		Consumer<GameContext> fn = ActionResolver.parse(NINJA_12_013C, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).grantAutoAbilityUntilEndOfTurn(fwd(true, 0), NINJA_12_013C_GRANT);
	}

	@Test
	void ninjaDoesNotDealTheDamagePrintedInsideTheQuotation() {
		// The regression this card is here for. "Deal it 5000 damage." is the granted trigger's
		// payload, owed to whatever that Forward later attacks — not to the Forward being chosen
		// now, and not at cast time.
		GameContext ctx = mockChoosing(fwd(true, 0));
		ActionResolver.parse(NINJA_12_013C, null).accept(ctx);

		verify(ctx, never()).damageTarget(any(), anyInt());
		verify(ctx, never()).damageTargetUnreduced(any(), anyInt());
	}

	@Test
	void ninjaHandsTheChosenForwardTheQuotedDamageTrigger() {
		GameContext ctx = mockChoosing(fwd(true, 0));

		Consumer<GameContext> fn = ActionResolver.parse(NINJA_27_104C, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).grantAutoAbilityUntilEndOfTurn(fwd(true, 0), NINJA_27_104C_GRANT);
		verify(ctx, never()).drawCards(anyInt());
	}

	@Test
	void bothNinjaGrantsAreNamedRatherThanReportedAsUnread() {
		assertEquals("ChooseCharacter / GainsQuotedAutoAbilityUntilEot",
				ActionResolver.fullDescription(NINJA_12_013C, null));
		assertEquals("ChooseCharacter / GainsQuotedAutoAbilityUntilEot",
				ActionResolver.fullDescription(NINJA_27_104C, null));
	}

	@Test
	void aGrantedDamageToOpponentTriggerFiresForItsHolder() {
		// The last link, and the one the grant was worth nothing without: the dispatch matched its
		// subject by card name, and a granted ability never names the card holding it.
		MainWindow mw = stockedBoard();
		CardData holder = makeForward("Shadow", "Fire", 3, 7000);
		placeP1Forward(mw, holder);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForDealsDamageToOpponent(holder, true);
		assertEquals(0, mw.gameState.getP1Hand().size(), "nothing granted yet, and Shadow prints nothing");

		mw.buildGameContext(true).grantAutoAbilityUntilEndOfTurn(fwd(true, 0), NINJA_27_104C_GRANT);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForDealsDamageToOpponent(holder, true);
		assertEquals(1, mw.gameState.getP1Hand().size(),
				"the granted trigger is read off the effective list, like the attack walk");
	}

	@Test
	void theGrantedTriggerStaysWithTheChosenForwardAlone() {
		// "this Forward" is the only way a granted ability can name its holder, and the dispatch now
		// accepts it. The risk that comes with that is a self-reference matching every Forward on
		// the side, so the neighbour has to stay silent.
		MainWindow mw = stockedBoard();
		CardData grantee   = makeForward("Shadow", "Fire", 3, 7000);
		CardData bystander = makeForward("Edge", "Water", 3, 7000);
		placeP1Forward(mw, grantee);
		placeP1Forward(mw, bystander);

		mw.buildGameContext(true).grantAutoAbilityUntilEndOfTurn(fwd(true, 0), NINJA_27_104C_GRANT);
		assertSame(grantee, mw.p1ForwardCards.get(0), "the grant landed on the Forward chosen");

		mw.autoAbilityTriggers.triggerAutoAbilitiesForDealsDamageToOpponent(bystander, true);
		assertEquals(0, mw.gameState.getP1Hand().size(), "the neighbour was not the one chosen");
		mw.autoAbilityTriggers.triggerAutoAbilitiesForDealsDamageToOpponent(grantee, true);
		assertEquals(1, mw.gameState.getP1Hand().size());
	}

	@Test
	void theNinjaGrantsAreWithdrawnAtEndOfTurn() {
		MainWindow mw = new MainWindow();
		CardData holder = makeForward("Shadow", "Fire", 3, 7000);
		placeP1Forward(mw, holder);
		mw.buildGameContext(true).grantAutoAbilityUntilEndOfTurn(fwd(true, 0), NINJA_12_013C_GRANT);
		assertEquals(1, mw.effectiveAutoAbilities(holder).size());

		mw.fireEndOfTurnEffects(true);
		assertTrue(mw.effectiveAutoAbilities(holder).isEmpty(),
				"granted until the end of the turn, and withdrawn by it");
	}

	@Test
	void theGrantDeclinesAnEmptyBackupSlot() {
		// The reachable empty target: the Backup row is an array with holes in it, unlike the two
		// list-backed rows. Nothing printed grants an auto ability to a Backup, so this only has to
		// decline rather than resolve.
		MainWindow mw = new MainWindow();
		mw.buildGameContext(true).grantAutoAbilityUntilEndOfTurn(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP), NINJA_12_013C_GRANT);
		assertTrue(mw.grantedAutoAbilities.isEmpty(), "nothing to grant to, and nothing recorded");
	}

	@Test
	void vallaideKeepsItsOwnBranchAheadOfTheGeneralGrant() {
		// Vallaide's quotation parses as an auto ability too, so the general branch would claim it
		// anywhere earlier in the chain — and it is represented as a rule, not as granted text.
		GameContext ctx = mockChoosing(fwd(false, 0));
		ActionResolver.parse(VALLAIDE_22_020R_ABILITY, null).accept(ctx);

		verify(ctx).grantBreakWhenDealtDamage(fwd(false, 0));
		verify(ctx, never()).grantAutoAbilityUntilEndOfTurn(any(), any());
	}

    // =========================================================================================

	// =========================================================================================
	// PR-150 The Scions of the Seventh Dawn: "At the beginning of Main Phase 1 during each of
	// your turns, if you control 10 or more Job Scion of the Seventh Dawn, your opponent loses
	// the game."
	//
	// Effect wiring + board behaviour. Three of the four parts were already here — the Main
	// Phase 1 trigger, the control gate that counts a Job, and causeOpponentToLose() (Sin
	// 7-130L's payoff). The gap was the bare sentence "Your opponent loses the game.", which no
	// parser read, so the gate could not resolve its own payoff and the whole ability reported
	// unparsed.
	//
	// The clause is read anchored. Sin prints it too, behind a schedule and a condition, and a
	// reader that took it out of the middle of that sentence would end the game on resolution
	// rather than at the end of the next turn — the most expensive possible version of the
	// find() hazard, since the effect skipped past is the game itself.
	// =========================================================================================

	private static final String SCIONS_PR_150_GATE =
			"if you control 10 or more Job Scion of the Seventh Dawn, your opponent loses the game.";

	private static final String SIN_7_130L =
			"At the end of your next turn, if Sin is on the field, your opponent loses the game.";

	@Test
	void theBareLossClauseIsRead() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse("your opponent loses the game.", null);
		assertNotNull(fn, "the clause PR-150's gate has to resolve to");
		fn.accept(ctx);

		verify(ctx).causeOpponentToLose();
	}

	@Test
	void theScionsAbilityResolvesOnlyWhenTenAreControlled() {
		for (boolean met : new boolean[] { true, false }) {
			GameContext ctx = mock(GameContext.class);
			when(ctx.controlConditionMet(any())).thenReturn(met);

			Consumer<GameContext> fn = ActionResolver.parse(SCIONS_PR_150_GATE, null);
			assertNotNull(fn);
			fn.accept(ctx);

			verify(ctx, met ? times(1) : never()).causeOpponentToLose();
		}
	}

	@Test
	void theScionsGateIsDescribedWithBothHalvesRead() {
		// A "?" on either side would mean the gate resolved something it had not read; the whole
		// point of this wiring is that the count and the payoff are both understood.
		assertEquals("IfControl(10+ Scion of the Seventh Dawn: OpponentLosesTheGame)",
				ActionResolver.fullDescription(SCIONS_PR_150_GATE, null));
	}

	@Test
	void sinsScheduledLossIsNotClaimedByTheBareClause() {
		// The regression the anchor exists for. Sin's loss is owed at the end of the next turn and
		// only if Sin is still standing; read off the bare clause it would land immediately.
		assertEquals("EndOfNextTurnIfCardOnFieldOppLoses",
				ActionResolver.matchedPatternName(SIN_7_130L, null));

		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(SIN_7_130L, null).accept(ctx);
		verify(ctx, never()).causeOpponentToLose();
		verify(ctx).scheduleAtEndOfControllerNextTurn(any());
	}

	@Test
	void tenScionsOnTheBoardEndTheGameAtMainPhaseOne() {
		MainWindow mw = boardWithScions(9);

		assertFalse(mw.gameState.isP1GameOver(), "nothing has fired yet");
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1(true);
		assertTrue(mw.gameState.isP1GameOver(), "10 Scions standing at Main Phase 1");
	}

	@Test
	void nineScionsLeaveTheGameRunning() {
		MainWindow mw = boardWithScions(8);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1(true);
		assertFalse(mw.gameState.isP1GameOver(), "one short of ten, and the game goes on");
	}

    // =========================================================================================

	// =========================================================================================
	// Babus 16-037R / Chaos 29-080C: "your opponent selects N of the M following actions."
	//
	// Two defects, one behind the other. The options never reached the resolver at all: the
	// joiner that pulls the quoted options up onto the header line matched "select", and these
	// two printings inflect the verb for their subject — "your opponent selects". The ability
	// therefore arrived as a bare header with nothing after it, which is what showed up as no
	// options being printed.
	//
	// Joining them exposed the second: with the options attached but the header still unread,
	// the modal parser declined and a find()-based reader took an option out of the middle of
	// the run and resolved it on its own — Babus freezing every Character unconditionally,
	// Chaos discarding three. Strictly worse than the unparsed state it replaced, so the header
	// had to be taught the inflected form in the same change rather than after it.
	//
	// Who selects is the substance. The options are written from the controller's seat, so they
	// resolve in the controller's context exactly as a "select"-headed card's would; only the
	// seat picking among them moves.
	// =========================================================================================

	private static final String BABUS_16_037R =
			"your opponent selects 2 of the 4 following actions. "
			+ "\"Skip your opponent's Main Phase 1 and Main Phase 2 in their next turn.\" "
			+ "\"Freeze all the Characters opponent controls.\" "
			+ "\"Your opponent selects 1 Forward they control. Put it into the Break Zone.\" "
			+ "\"Your opponent discards 2 cards from their hand.\"";

	private static final String BABUS_16_037R_PRINTED =
			"When Babus enters the field, your opponent selects 2 of the 4 following actions.[[br]]"
			+ "   \"Skip your opponent's Main Phase 1 and Main Phase 2 in their next turn.\"[[br]]"
			+ "   \"Freeze all the Characters opponent controls.\"[[br]]"
			+ "   \"Your opponent selects 1 Forward they control. Put it into the Break Zone.\"[[br]]"
			+ "   \"Your opponent discards 2 cards from their hand.\"";

	@Test
	void babussOptionsSurviveTheJoinOntoTheHeader() {
		// The reported defect: the auto ability came through carrying only its header, so there
		// were no options to print.
		List<AutoAbility> autos = CardData.parseAutoAbilities(BABUS_16_037R_PRINTED);
		assertEquals(1, autos.size());
		AutoAbility etb = autos.get(0);
		assertEquals("enters the field", etb.trigger());

		for (String option : List.of("Skip your opponent's Main Phase 1",
				"Freeze all the Characters opponent controls.",
				"Put it into the Break Zone.",
				"Your opponent discards 2 cards from their hand.")) {
			assertTrue(etb.effectText().contains(option),
					"option missing from the joined effect text: " + option);
		}
	}

	@Test
	void babusOffersTheChoiceToTheOpponent() {
		CardData babus = makeForwardWithText("Babus", "Ice", 6, 1000, "");
		GameContext ctx = mock(GameContext.class);
		when(ctx.chooseActionsByOpponent(any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());

		Consumer<GameContext> fn = ActionResolver.parse(BABUS_16_037R, babus);
		assertNotNull(fn, "the modal header has to be read, or an option gets claimed on its own");
		fn.accept(ctx);

		verify(ctx).chooseActionsByOpponent(any(), any(), eq(2), eq(false));
		verify(ctx, never()).chooseActions(any(), any(), anyInt(), anyBoolean());
	}

	@Test
	void allFourOfBabussOptionsAreOffered() {
		CardData babus = makeForwardWithText("Babus", "Ice", 6, 1000, "");
		GameContext ctx = mock(GameContext.class);
		when(ctx.chooseActionsByOpponent(any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());
		ActionResolver.parse(BABUS_16_037R, babus).accept(ctx);

		ArgumentCaptor<List<String>> offered = ArgumentCaptor.forClass(List.class);
		verify(ctx).chooseActionsByOpponent(any(), offered.capture(), anyInt(), anyBoolean());
		assertEquals(4, offered.getValue().size(), "2 of 4 means four were on the table");
	}

	@Test
	void babusDoesNotResolveAnOptionOnItsOwn() {
		// The regression the header fix exists for: with the options joined but the header unread,
		// "Freeze all the Characters opponent controls." was taken out of the middle of the run and
		// applied unconditionally, skipping the choice entirely.
		CardData babus = makeForwardWithText("Babus", "Ice", 6, 1000, "");
		assertEquals("SelectFollowingActions",
				ActionResolver.matchedPatternName(BABUS_16_037R, babus),
				"the modal reader has to win, not one of the options");

		// Read as "which parser won": all four options accounted for means the run was claimed
		// whole. A description naming one effect would be the bug this test is here for. Asserted
		// on the description rather than with a never() on the freeze primitive, because that one
		// has a default convenience beside it and a never() naming the wrong arity passes for
		// reasons that have nothing to do with the card.
		assertEquals("SelectFollowingActions(2 of 4: SkipOpponentPhasesNextTurn | AllFieldEffect "
						+ "| OpponentSelects / PutToBreakZone | OpponentDiscard)",
				ActionResolver.fullDescription(BABUS_16_037R, babus));
	}

	@Test
	void aChosenOptionStillResolvesFromTheControllersSeat() {
		// Only the chooser moves. "Your opponent discards 2 cards" is the controller's opponent
		// whichever player picked it, so the effect runs in the same context it always did.
		CardData babus = makeForwardWithText("Babus", "Ice", 6, 1000, "");
		GameContext ctx = mock(GameContext.class);
		when(ctx.chooseActionsByOpponent(any(), any(), anyInt(), anyBoolean()))
				.thenReturn(List.of("Your opponent discards 2 cards from their hand."));

		ActionResolver.parse(BABUS_16_037R, babus).accept(ctx);

		verify(ctx).forceOpponentDiscard(2);
	}

	@Test
	void aPlainSelectHeaderStillAsksItsOwnController() {
		// The other half of the guard: widening the verb must not hand every modal card's choice
		// to the opponent. Lenna 26-120L prints the ordinary header and mentions "your opponent"
		// only inside an option.
		CardData lenna = makeForwardWithText("Lenna", "Water", 4, 7000, "");
		String text = "select 1 of the 2 following actions. "
				+ "\"Your opponent selects 1 Forward they control. Put it into the Break Zone.\" "
				+ "\"Search for 1 Job Warrior of Light and add it to your hand.\"";
		GameContext ctx = mock(GameContext.class);
		when(ctx.chooseActions(any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());

		ActionResolver.parse(text, lenna).accept(ctx);

		verify(ctx).chooseActions(any(), any(), eq(1), eq(false));
		verify(ctx, never()).chooseActionsByOpponent(any(), any(), anyInt(), anyBoolean());
	}

    // =========================================================================================

	// =========================================================================================
	// The two options Babus 16-037R and Chaos 29-080C were offering as "?"
	//
	// Chaos's was a wording the opponent-selects family already had machinery for, behind a
	// documented exclusion: "up to N" was reserved for OPP_SELECTS_UP_TO_N_FORWARDS_BREAK_REST,
	// where the picks are the ones that SURVIVE and the sweep takes the rest. Both families open
	// identically and mean opposite things, so the guard reads the sentence after — a followup
	// putting "all … other than the selected" into the Break Zone is the other family's.
	//
	// Babus's needed a mechanism: nothing in the engine could skip a phase. The mark is per
	// player rather than per card (no card carries the debt, so breaking one cannot shed it) and
	// is spent as the phase it names is reached, which costs exactly one phase on one turn.
	//
	// 6-127L Hraesvelgr came with it, and was the more urgent half: its option reads "Skip your
	// opponent's Attack Phase in their next turn. Remove the top 5 cards of your deck from the
	// game.", and the removal's find() was claiming the whole option off that second sentence
	// while the skip went unread. It resolved, so nothing looked wrong.
	// =========================================================================================

	private static final String BABUS_SKIP_OPTION =
			"Skip your opponent's Main Phase 1 and Main Phase 2 in their next turn.";

	private static final String HRAESVELGR_SKIP_OPTION =
			"Skip your opponent's Attack Phase in their next turn. "
			+ "Remove the top 5 cards of your deck from the game.";

	private static final String CHAOS_BREAK_OPTION =
			"Your opponent selects up to 2 Forwards they control (select as many as possible). "
			+ "Put them into the Break Zone.";

	@Test
	void babussOptionTakesBothMainPhasesAndLeavesTheAttackPhase() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(BABUS_SKIP_OPTION, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).skipOpponentMainPhasesNextTurn();
		verify(ctx, never()).skipOpponentAttackPhaseNextTurn();
	}

	@Test
	void hraesvelgrsOptionResolvesBothOfItsHalves() {
		// The half that was being dropped, and the half that was hiding it.
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(HRAESVELGR_SKIP_OPTION, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).skipOpponentAttackPhaseNextTurn();
		verify(ctx, never()).skipOpponentMainPhasesNextTurn();
		assertEquals("SkipOpponentPhasesNextTurn + RemoveTopOfDeckFromGame",
				ActionResolver.matchedPatternName(HRAESVELGR_SKIP_OPTION, null),
				"both halves named, so neither can go missing unnoticed");
	}

	@Test
	void aSkipOptionWithAnUnreadableTailIsDeclinedByThisParser() {
		// This parser claims an option only when all of it is understood, which is what keeps
		// Hraesvelgr's two halves together.
		//
		// Asserted against the parser rather than against parse(): the chain has a compound-sentence
		// fallback well below this point that splits on the full stop and resolves the first
		// sentence alone, so the whole text does come back with a consumer. That hole is older and
		// wider than this card — it is why the option had to be claimed here, as one unit, rather
		// than left to the chain to assemble.
		assertNull(ActionResolverState.tryParseSkipOpponentPhasesNextTurn(
				"Skip your opponent's Attack Phase in their next turn. Blorp the wibbling gnomes.", null),
				"the tail has to parse before either half is claimed");
		assertNotNull(ActionResolverState.tryParseSkipOpponentPhasesNextTurn(
				HRAESVELGR_SKIP_OPTION, null),
				"and a tail that does parse is claimed together with the skip");
	}

	@Test
	void aSingleNamedMainPhaseIsLeftUnread() {
		// The primitive is the pair; no printing names one, and rounding a narrower effect up to a
		// wider one would be worse than reporting the gap.
		assertNull(ActionResolver.parse(
				"Skip your opponent's Main Phase 1 in their next turn.", null));
	}

	@Test
	void chaossOptionBreaksTheForwardsTheOpponentPicks() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(), any(), any(),
				anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any()))
				.thenReturn(new ArrayList<>(List.of(fwd(false, 0))));

		Consumer<GameContext> fn = ActionResolver.parse(CHAOS_BREAK_OPTION, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).forceTargetToBreakZone(fwd(false, 0));
		// "(select as many as possible)" behind "up to" takes the "how many" back out: the
		// opponent selects min(2, Forwards they control).
		verify(ctx).opponentSelectsOwnCharacters(eq(2), eq(false), any(), any(), any(),
				anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any());
	}

	@Test
	void cloudOfDarknessStillSparesWhatItsOpponentPicks() {
		// The opposite family, sharing Chaos's opening word for word. Getting these two confused
		// breaks exactly the Forwards the card says survive.
		String cod = "your opponent selects up to 2 Forwards they control. Then, put all the "
				+ "Forwards opponent controls other than the selected Forwards into the Break Zone.";
		assertEquals("OppSelectsUpToNForwardsBreakRest",
				ActionResolver.matchedPatternName(cod, null));

		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(cod, null).accept(ctx);
		verify(ctx).opponentSelectsUpToNForwardsBreakRest(2);
		verify(ctx, never()).forceTargetToBreakZone(any());
	}

	@Test
	void aCompoundOpponentSelectionIsLeftUnreadRatherThanHalfRead() {
		// 27-101L Sin asks for up to 2 Forwards AND up to 1 Backup. The pattern carries one type
		// and one count, so claiming this would break the Forwards and forget the Backup.
		assertNull(ActionResolverChoose.tryParseOpponentSelects(
				"Your opponent selects up to 2 Forwards they control and up to 1 Backup they "
				+ "control (select as many as possible). Put them into the Break Zone."));
	}

	@Test
	void aPhaseSkipIsSpentByTheFirstPhaseThatAsks() {
		MainWindow mw = new MainWindow();
		mw.addPhaseSkip(false, GameState.GamePhase.MAIN_1);
		mw.addPhaseSkip(false, GameState.GamePhase.MAIN_2);

		assertFalse(mw.consumePhaseSkip(true, GameState.GamePhase.MAIN_1),
				"the mark was laid on P2, and P1's turn must not spend it");
		assertTrue(mw.consumePhaseSkip(false, GameState.GamePhase.MAIN_1));
		assertFalse(mw.consumePhaseSkip(false, GameState.GamePhase.MAIN_1),
				"one phase on one turn — asking twice does not skip twice");
		assertTrue(mw.consumePhaseSkip(false, GameState.GamePhase.MAIN_2),
				"the other Main Phase is a mark of its own");
		assertFalse(mw.consumePhaseSkip(false, GameState.GamePhase.ATTACK),
				"Babus leaves the Attack Phase alone");
	}

	@Test
	void theSkipIsLaidOnTheResolvingPlayersOpponent() {
		for (boolean isP1 : new boolean[]{true, false}) {
			MainWindow mw = new MainWindow();
			mw.buildGameContext(isP1).skipOpponentMainPhasesNextTurn();
			assertTrue(mw.skipPhasesNextTurn(!isP1).contains(GameState.GamePhase.MAIN_1),
					"the opponent of whoever resolved it sits the phase out");
			assertTrue(mw.skipPhasesNextTurn(isP1).isEmpty(),
					"and the resolving player's own turn is untouched");
		}
	}

    // =========================================================================================

	// =========================================================================================
	// Sin 27-101L: "remove 15 cards in your Break Zone from the game. If you do so, your opponent
	// selects up to 2 Forwards they control and up to 1 Backup they control (select as many as
	// possible). Put them into the Break Zone."
	//
	// The only printing asking for two selections of different types, each with its own count —
	// a shape OPPONENT_SELECTS_PATTERN cannot carry, having one count and one type set. Left to
	// it, the "and" joining the two halves is read as the separator before its followup: the
	// Forwards resolve, and the Backup rides along in the followup text where the Break Zone arm
	// finds the final sentence and never acts on it.
	//
	// What that actually looked like was worse than a half-done effect. With the payoff unread,
	// the "If you do so" wrapper declined — it requires both halves — and the card fell through
	// to a find() parser that claimed its opening sentence alone, so Sin removed 15 cards from
	// the Break Zone and did nothing else. The cost was paid and the payoff was silent.
	//
	// The "and" in "selects 1 active Character they control and dulls it" (11-030C Chronos,
	// 8-026L Garland (IX), 5-129C Schrodinger) joins a verb, not a second selection. Those stay
	// with the single-selection parser, which is why the two shapes are read apart.
	// =========================================================================================


	private static final String SIN_27_101L =
			"remove 15 cards in your Break Zone from the game. If you do so, " + SIN_27_101L_PAYOFF;

	/** A mock answering the Forward selection first and the Backup selection second. */
	private static GameContext mockTwoTypeSelection(List<ForwardTarget> first, List<ForwardTarget> second) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(), any(), any(),
				anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any()))
				.thenReturn(new ArrayList<>(first), new ArrayList<>(second));
		return ctx;
	}

	@Test
	void sinBreaksTheBackupAsWellAsTheForwards() {
		// The half that was being dropped.
		GameContext ctx = mockTwoTypeSelection(List.of(fwd(false, 1), fwd(false, 0)),
				List.of(bkp(false, 2)));

		Consumer<GameContext> fn = ActionResolver.parse(SIN_27_101L_PAYOFF, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).forceTargetToBreakZone(fwd(false, 1));
		verify(ctx).forceTargetToBreakZone(fwd(false, 0));
		verify(ctx).forceTargetToBreakZone(bkp(false, 2));
	}

	@Test
	void sinAsksForBothCountsBeforeBreakingAnything() {
		// One selection, resolved as one: a Forward already in the Break Zone would change the
		// board the Backup is picked from.
		GameContext ctx = mockTwoTypeSelection(List.of(fwd(false, 0)), List.of(bkp(false, 0)));
		ActionResolver.parse(SIN_27_101L_PAYOFF, null).accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx, times(2)).opponentSelectsOwnCharacters(anyInt(), anyBoolean(), any(),
				any(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any());
		order.verify(ctx, atLeastOnce()).forceTargetToBreakZone(any());
	}

	@Test
	void sinsTwoSelectionsCarryTheirOwnCountsAndRows() {
		GameContext ctx = mockTwoTypeSelection(List.of(), List.of());
		ActionResolver.parse(SIN_27_101L_PAYOFF, null).accept(ctx);

		// 2, Forward row only; "(select as many as possible)" makes both counts min(N, eligible).
		verify(ctx).opponentSelectsOwnCharacters(eq(2), eq(false), any(), any(), any(), anyInt(),
				any(), eq(true), eq(false), eq(false), any());
		// 1, Backup row only.
		verify(ctx).opponentSelectsOwnCharacters(eq(1), eq(false), any(), any(), any(), anyInt(),
				any(), eq(false), eq(true), eq(false), any());
	}

	@Test
	void sinsPayoffOnlyFollowsARemovalThatHappened() {
		// The wrapper this restores: with the payoff unreadable it declined, and the card fell
		// through to a parser that took the opening sentence and left the payoff unspoken.
		assertEquals("WhenYouDoSo", ActionResolver.matchedPatternName(SIN_27_101L, null),
				"both halves read, so the removal and its payoff travel together");

		GameContext ctx = mockTwoTypeSelection(List.of(fwd(false, 0)), List.of());
		when(ctx.effectMadeProgress()).thenReturn(false);
		ActionResolver.parse(SIN_27_101L, null).accept(ctx);
		verify(ctx, never()).forceTargetToBreakZone(any());
	}

	@Test
	void aVerbJoinedByAndIsStillOneSelection() {
		// The shape the two-type reader must not claim: "and" before a verb, not before a count.
		for (String text : List.of(
				"Your opponent selects 1 active Character they control and dulls it.",
				"your opponent selects 1 Forward he/she controls and return it to its owner's hand.")) {
			assertNull(ActionResolverChoose.tryParseOpponentSelectsTwoTypes(text),
					"one selection, not two: " + text);
			assertNotNull(ActionResolverChoose.tryParseOpponentSelects(text),
					"and it stays with the parser that has always read it: " + text);
		}
	}

	@Test
	void aTwoTypeSelectionWithAnUnreadFollowupIsDeclined() {
		// Only the Break Zone followup is printed. Anything else would have the opponent hand over
		// cards the effect then does nothing with, which is worse than reporting the gap.
		assertNull(ActionResolverChoose.tryParseOpponentSelectsTwoTypes(
				"Your opponent selects up to 2 Forwards they control and up to 1 Backup they "
				+ "control (select as many as possible). Blorp the wibbling gnomes."));
	}

	// =========================================================================================
	// The CP payment log.
	//
	// A payment used to write one line per card, so a three-Backup cast pushed the play it paid
	// for off the visible end of the log. One line per kind instead — and the LB cast path, which
	// dulled and discarded without writing anything at all, now writes them too.
	// =========================================================================================

	@Test
	void aListOfOneNameIsJustTheName() {
		assertEquals("Cissnei", ActionResolver.joinOxford(List.of("Cissnei")));
	}

	@Test
	void twoNamesAreJoinedWithAndAndNoComma() {
		assertEquals("Cissnei and Vayne", ActionResolver.joinOxford(List.of("Cissnei", "Vayne")));
	}

	@Test
	void threeOrMoreNamesTakeTheSerialComma() {
		assertEquals("Cissnei, Vayne, and Quistis",
				ActionResolver.joinOxford(List.of("Cissnei", "Vayne", "Quistis")));
		assertEquals("A, B, C, and D", ActionResolver.joinOxford(List.of("A", "B", "C", "D")));
	}

	@Test
	void anEmptyListJoinsToNothing() {
		assertEquals("", ActionResolver.joinOxford(List.of()));
	}

	@Test
	void theTraitSuffixStillReadsTheWayItDid() {
		// boostLogSuffix was rewritten onto the shared joiner; its output must not have moved.
		assertEquals(" — Gain +1000 power, Haste, and First Strike until end of turn",
				ActionResolver.boostLogSuffix(1000,
						EnumSet.of(CardData.Trait.HASTE, CardData.Trait.FIRST_STRIKE)));
		assertEquals(" — Gain +2000 power and Brave until end of turn",
				ActionResolver.boostLogSuffix(2000, EnumSet.of(CardData.Trait.BRAVE)));
	}

	@Test
	void severalDiscardsForCpShareOneLogLine() {
		MainWindow mw = new MainWindow();
		mw.logCpPayment(false, List.of(), List.of("Cissnei", "Vayne"));

		assertTrue(mw.gameLogText().contains("[P2] Discards Cissnei and Vayne for CP"),
				mw.gameLogText());
		assertEquals(1, countLogLinesContaining(mw, "for CP"), "one line, not one per card");
	}

	@Test
	void dullsAndDiscardsDoNotShareALine() {
		// Separate rules — a dull yields 1 CP and a discard 2 — so a reader checking that a payment
		// added up has to be able to tell which cards did which.
		MainWindow mw = new MainWindow();
		mw.logCpPayment(true, List.of("Ramuh", "Shiva"), List.of("Cissnei"));

		assertTrue(mw.gameLogText().contains("Dulls Ramuh and Shiva for CP"), mw.gameLogText());
		assertTrue(mw.gameLogText().contains("Discards Cissnei for CP"), mw.gameLogText());
		assertEquals(2, countLogLinesContaining(mw, "for CP"));
	}

	@Test
	void p1sPaymentCarriesNoPlayerPrefix() {
		MainWindow mw = new MainWindow();
		mw.logCpPayment(true, List.of("Ramuh"), List.of());

		assertTrue(mw.gameLogText().contains("Dulls Ramuh for CP"), mw.gameLogText());
		assertFalse(mw.gameLogText().contains("[P2]"), "that prefix is the opponent's");
	}

	@Test
	void aPaymentThatSpentNothingWritesNothing() {
		MainWindow mw = new MainWindow();
		mw.logCpPayment(false, List.of(), List.of());

		assertEquals(0, countLogLinesContaining(mw, "for CP"));
	}

	@Test
	void anOrdinaryHandCastLogsTheBackupsThatPaidForIt() {
		// executePlay is P1's own cast and a networked opponent's, and it wrote nothing at all —
		// the same gap the LB path had, on the path most casts actually take.
		CardData cast = makeForward("Quistis", "Fire", 2, 7000);
		MainWindow mw = castPayingWithBackups(cast,
				makeCategoryBackup("Cissnei", "Fire", null),
				makeCategoryBackup("Vayne", "Fire", null));

		assertTrue(mw.gameLogText().contains("Dulls Cissnei and Vayne for CP"), mw.gameLogText());
		assertEquals(1, countLogLinesContaining(mw, "for CP"));
	}

	@Test
	void anOrdinaryHandCastLogsTheCardsDiscardedForIt() {
		CardData cast = makeForward("Quistis", "Fire", 2, 7000);
		MainWindow mw = new MainWindow();
		mw.gameState.getP1Hand().add(cast);
		mw.gameState.getP1Hand().add(makeForward("Cissnei", "Fire", 2, 5000));
		mw.gameState.getP1Hand().add(makeForward("Vayne", "Fire", 3, 8000));
		mw.executePlay(true, cast, 0, List.of(1, 2), List.of(), Map.of(), null, false);

		// Named in the order they are spent — highest hand index first, so the removals do not
		// shift the indices still to come. The AI path has always written them that way.
		assertTrue(mw.gameLogText().contains("Discards Vayne and Cissnei for CP"), mw.gameLogText());
		assertEquals(1, countLogLinesContaining(mw, "for CP"));
	}

	@Test
	void theCastLogsWhatPaidForItBeforeTheCardItBought() {
		CardData cast = makeForward("Quistis", "Fire", 2, 7000);
		MainWindow mw = castPayingWithBackups(cast, makeCategoryBackup("Cissnei", "Fire", null));

		String log = mw.gameLogText();
		assertTrue(log.indexOf("for CP") < log.indexOf("Played \"Quistis\""),
				"the payment reads above the play it bought:\n" + log);
	}

	/** How many lines of {@code mw}'s game log contain {@code needle}. */
	private static int countLogLinesContaining(MainWindow mw, String needle) {
		int n = 0;
		for (String line : mw.gameLogText().split("\n")) if (line.contains(needle)) n++;
		return n;
	}

	// =========================================================================================
	// Kain 23-003C: "When Kain attacks, all the Forwards with Haste or First Strike you control
	// gain +2000 power until the end of the turn."
	//
	// The mass-boost pattern had no keyword clause, so the sentence went unread entirely. Adding
	// one is what the mass break/dull/freeze sweep already carries; the interesting half is that
	// the filter has to be read off the board rather than off the printing, because Kain's own
	// second ability and every other keyword grant put Forwards in and out of the set mid-turn.
	// =========================================================================================

	private static final String KAIN_23_003C_ATTACK =
			"all the Forwards with Haste or First Strike you control gain +2000 power "
			+ "until the end of the turn.";

	@Test
	void kainsAttackBoostReadsBothKeywordsOffTheSentence() {
		GameContext ctx = quietContext();
		Consumer<GameContext> fn = ActionResolver.parse(KAIN_23_003C_ATTACK, null);
		assertNotNull(fn, "Kain's attack trigger should parse");
		fn.accept(ctx);

		verify(ctx).applyMassFieldPowerBoost(2000, true, false, false, true, null, -1, null, null, null,
				EnumSet.of(CardData.Trait.HASTE, CardData.Trait.FIRST_STRIKE));
	}

	@Test
	void kainsBoostSkipsTheForwardsWithNeitherKeyword() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeTraitForward("Kain", "Fire", 4, 8000, CardData.Trait.HASTE));
		placeP1Forward(mw, makeTraitForward("Cecil", "Fire", 3, 7000, CardData.Trait.FIRST_STRIKE));
		placeP1Forward(mw, makeForward("Rosa", "Fire", 2, 5000));

		ActionResolver.parse(KAIN_23_003C_ATTACK, null).accept(mw.buildGameContext(true));

		assertEquals(2000, mw.p1ForwardPowerBoost.get(0), "Haste is in the set");
		assertEquals(2000, mw.p1ForwardPowerBoost.get(1), "First Strike is in the set");
		assertEquals(0, mw.p1ForwardPowerBoost.get(2), "Rosa has neither and is not boosted");
	}

	@Test
	void aKeywordGainedEarlierInTheTurnPutsAForwardInKainsSet() {
		// The point of reading the board: a Forward given Haste this turn is a Forward with Haste,
		// and a printed keyword that was removed is not one.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Rosa", "Fire", 2, 5000));
		placeP1Forward(mw, makeTraitForward("Cecil", "Fire", 3, 7000, CardData.Trait.FIRST_STRIKE));
		mw.p1ForwardTempTraits.get(0).add(CardData.Trait.HASTE);
		mw.p1ForwardRemovedTraits.get(1).add(CardData.Trait.FIRST_STRIKE);

		ActionResolver.parse(KAIN_23_003C_ATTACK, null).accept(mw.buildGameContext(true));

		assertEquals(2000, mw.p1ForwardPowerBoost.get(0), "granted Haste counts");
		assertEquals(0, mw.p1ForwardPowerBoost.get(1), "a removed First Strike does not");
	}

	@Test
	void kainDoesNotBoostTheOpponentsHastyForwards() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeTraitForward("Kain", "Fire", 4, 8000, CardData.Trait.HASTE));
		placeP2Forward(mw, makeTraitForward("Golbez", "Dark", 5, 9000, CardData.Trait.HASTE));

		ActionResolver.parse(KAIN_23_003C_ATTACK, null).accept(mw.buildGameContext(true));

		assertEquals(2000, mw.p1ForwardPowerBoost.get(0));
		assertEquals(0, mw.p2ForwardPowerBoost.get(0), "\"you control\" is one side of the table");
	}

	/**
	 * The keyword clause is optional, so the sentences the pattern already read must read
	 * identically — the filter is only consulted when the text spells one.
	 */
	@Test
	void theMassBoostWithoutAKeywordClauseStillTakesEveryForward() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Rosa", "Fire", 2, 5000));
		placeP1Forward(mw, makeTraitForward("Kain", "Fire", 4, 8000, CardData.Trait.HASTE));

		ActionResolver.parse(
				"all the Forwards you control gain +2000 power until the end of the turn.", null)
				.accept(mw.buildGameContext(true));

		assertEquals(2000, mw.p1ForwardPowerBoost.get(0));
		assertEquals(2000, mw.p1ForwardPowerBoost.get(1));
	}

	/**
	 * A keyword filter over a set that includes Monsters would apply to the Forward half and be
	 * ignored on the other, so the sentence is declined rather than half-honoured. No printing
	 * combines the two; this pins the choice so a later widening has to make it deliberately.
	 */
	@Test
	void aKeywordFilterOverCharactersIsDeclinedRatherThanHalfApplied() {
		assertNull(ActionResolver.parse(
				"all the Characters with Haste you control gain +2000 power until the end of the turn.",
				null));
		assertNull(ActionResolver.parse(
				"all the Forwards and Monsters with Brave you control gain +2000 power "
				+ "until the end of the turn.", null));
	}

	// =========================================================================================
	// The passive-grant guard, and the two gates that make it safe.
	//
	// tryParseFieldPowerGrantPassive claims a text so parse() does not report an always-on grant
	// as unread; the grant itself is applied from CardData.fieldPowerGrants(). It used to answer
	// out of five literal patterns covering a fraction of the shapes that parser reads, so 74
	// field abilities over 72 wordings reported unparsed while working in play. It now asks that
	// parser directly.
	//
	// The hazard is that the guard is dispatched ahead of every mass-boost parser, and
	// parseFieldPowerGrants -- handed a bare sentence rather than whole card text, which is the
	// only way it is ever called in anger -- accepts until-end-of-turn texts as grants. Ungated,
	// the guard would no-op Pelna's, Llyud's and Zenos' one-turn boosts. The tests below are those
	// gates; without them the failure is silent, since a no-op consumer still reports as parsed.
	// =========================================================================================

	@Test
	void aFilteredPassiveGrantIsNoLongerReportedUnread() {
		// 21-062H Ash. Wired the whole time via fieldPowerGrants(); only the resolver disagreed.
		String ash = "The Forwards with Brave other than Ash you control gain +3000 power.";
		assertNotNull(ActionResolver.parse(ash, null), "an always-on grant is not a gap");
		assertEquals("FieldPowerGrant", ActionResolver.matchedPatternName(ash, null));
	}

	@Test
	void theGuardAgreesWithTheParserThatBuildsTheGrants() {
		// The point of delegating: the guard cannot drift from CardData again. Any text that
		// yields a grant and states neither a duration nor a trigger has to be claimed.
		for (String text : List.of(
				"The Lightning Forwards you control gain +1000 power.",
				"The Card Name Vincent you control gains +1000 power and Brave.",
				"The Category MOBIUS Forwards other than Wol you control gain +2000 power.",
				"The Job Dragoon and Card Name Dragoon Forwards other than Kain you control gain +1000 power.",
				"The Forwards of cost 2 or less you control gain +1000 power.")) {
			assertFalse(CardData.parseFieldPowerGrants(text, "Forward").isEmpty(),
					"precondition — CardData reads this as a grant: " + text);
			assertEquals("FieldPowerGrant", ActionResolver.matchedPatternName(text, null),
					"the guard must agree with it: " + text);
		}
	}

	/**
	 * The duration gate. Each of these yields a grant when {@code parseFieldPowerGrants} is handed
	 * it alone, and each is really a one-turn effect belonging to a parser further down the chain —
	 * so the guard has to decline all three and leave them to it.
	 */
	@Test
	void theGuardDeclinesAOneTurnBoostRatherThanNoOpItsEffect() {
		assertEquals("AllFieldPowerBoost", ActionResolver.matchedPatternName(
				"All the Category XV Forwards you control gain +2000 power until the end of the turn.",
				null), "15-098C Pelna's action ability");
		assertEquals("AllFieldJobPowerBoost", ActionResolver.matchedPatternName(
				"all the Job Warrior Forwards you control gain +3000 power until the end of the turn.",
				null), "15-059C Llyud's attack trigger");
		assertEquals("AllFieldKeywordGrant", ActionResolver.matchedPatternName(
				"all the Category XIV Forwards you control gain Haste until the end of the turn.",
				null), "14-015R Zenos' trigger");
	}

	@Test
	void aDeclinedOneTurnBoostStillRunsItsEffect() {
		// The gate is only worth anything if what it hands on actually resolves — a no-op consumer
		// reports as parsed just as a real one does, which is why this asserts the call and not
		// merely the name.
		GameContext ctx = quietContext();
		Consumer<GameContext> fn = ActionResolver.parse(
				"All the Category XV Forwards you control gain +2000 power until the end of the turn.",
				null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).applyMassFieldPowerBoost(2000, true, false, false, true, null, -1, null, "XV", null,
				EnumSet.noneOf(CardData.Trait.class));
	}

	/**
	 * The trigger gate. A grant-shaped sentence carrying an event happens once when the event does,
	 * and a text whose first sentence is a grant and whose second is a trigger is not a grant at
	 * all — claiming either would drop the half the guard cannot see.
	 */
	@Test
	void theGuardDeclinesAGrantShapedSentenceThatCarriesATrigger() {
		assertNull(ActionResolverPower.tryParseFieldPowerGrantPassive(
				"When Wol deals damage to your opponent, the Category MOBIUS Forwards you control "
				+ "gain +2000 power.", null),
				"an event makes it an auto-ability, not an always-on grant");
		assertNull(ActionResolverPower.tryParseFieldPowerGrantPassive(
				"The Category MOBIUS Forwards other than Wol you control gain +2000 power. "
				+ "When Wol deals damage to your opponent, draw 1 card.", null),
				"the second sentence is not the guard's to swallow");
	}

	@Test
	void theOpponentSideDebuffKeepsItsOwnName() {
		assertEquals("FieldOpponentPowerDebuff", ActionResolver.matchedPatternName(
				"The Forwards opponent controls lose 2000 power.", null));
	}

	// =========================================================================================
	// "Damage N -- <unquoted passive grant>" — 10-065L Warrior of Light, 14-004C Warrior of Light's
	// second grant, 15-087C Aranea.
	//
	// Every pattern in parseFieldPowerGrants is anchored on "^The ", and that method reads raw
	// [[br]] segments rather than the ones parseFieldAbilities has stripped — so the damage gate
	// sat in front of the anchor and hid the grant behind it. All three cards carried no grant for
	// the gated half and the boost never applied at any damage total.
	//
	// The quoted twin ("Damage 6 -- Aranea gains "…"") was already read, which is what made this
	// hard to see: the mechanism and FieldPowerGrant.withMinDamageThreshold both existed, only the
	// unquoted wording had no way in. Neither the golden file nor the field-ability coverage test
	// could see it either, because both ask about the STRIPPED text, which matches on its own.
	// =========================================================================================


	private static final String ARANEA_15_087C_GATED =
			"Damage 3 -- The Job Dragoon Forwards you control gain +2000 power.";

	@Test
	void theDamageGatedGrantIsReadAtAll() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(ARANEA_15_087C_GATED, "Forward");
		assertEquals(1, grants.size(), "the gate used to hide the grant behind it entirely");
		assertEquals(2000, grants.get(0).powerBonus());
		assertEquals("Dragoon", grants.get(0).jobFilter());
		assertEquals(3, grants.get(0).minDamageThreshold(), "the gate becomes the grant's threshold");
	}

	@Test
	void theGatedGrantWaitsForTheDamageAndThenApplies() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForwardWithPowerGrant("Aranea", "Lightning", 7000, "Dragoon",
				ARANEA_15_087C_GATED));
		assertEquals(7000, mw.effectiveP1ForwardPower(0), "no damage taken yet");

		for (int i = 0; i < 2; i++)
			mw.gameState.getP1DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));
		assertEquals(7000, mw.effectiveP1ForwardPower(0), "2 damage is short of the gate");

		mw.gameState.getP1DamageZone().add(makeForward("Damage 2", "Fire", 1, 1000));
		assertEquals(9000, mw.effectiveP1ForwardPower(0), "at 3 damage the grant turns on");
	}

	@Test
	void theGatedGrantStillRespectsItsOwnJobFilter() {
		// The gate is a condition on the grant, not a replacement for its filter — a threshold that
		// was honoured while the filter was dropped would buff the whole board.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForwardWithPowerGrant("Aranea", "Lightning", 7000, "Dragoon",
				ARANEA_15_087C_GATED));
		placeP1Forward(mw, makeJobCard("Vaan", "Wind", "Forward", "Sky Pirate"));
		for (int i = 0; i < 3; i++)
			mw.gameState.getP1DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));

		assertEquals(9000, mw.effectiveP1ForwardPower(0), "Aranea is a Dragoon herself");
		assertEquals(7000, mw.effectiveP1ForwardPower(1), "a Sky Pirate is not in the filter");
	}

	/**
	 * 14-004C prints an ungated grant and a gated one on the same card. It was the partial case:
	 * the +1000 applied all along and the +2000 never did, so the card looked like it worked.
	 */
	@Test
	void aCardPrintingBothAGatedAndAnUngatedGrantKeepsBoth() {
		String text = "The Job Standard Unit Forwards you control gain +1000 power.[[br]]"
				+ "Damage 3 -- The Job Standard Unit Forwards you control gain +2000 power.";
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(text, "Forward");
		assertEquals(2, grants.size(), "both halves are grants");
		assertEquals(0, grants.get(0).minDamageThreshold(), "the first is unconditional");
		assertEquals(3, grants.get(1).minDamageThreshold(), "the second waits for damage");

		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForwardWithPowerGrant("Warrior of Light", "Light", 8000,
				"Standard Unit", text));
		assertEquals(9000, mw.effectiveP1ForwardPower(0), "+1000 with no damage");
		for (int i = 0; i < 3; i++)
			mw.gameState.getP1DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));
		assertEquals(11000, mw.effectiveP1ForwardPower(0), "both grants stack at 3 damage");
	}

	/**
	 * The prefix is also printed in front of abilities that are none of this parser's business, so
	 * the branch falls through instead of consuming the segment when the remainder is not a grant.
	 * Claiming these would have been worse than missing them: a power grant would be invented from
	 * a cost ability.
	 */
	@Test
	void aDamageGatedAbilityThatIsNotAGrantIsLeftAlone() {
		for (String text : List.of(
				"Damage 5 -- The cost required for your opponent to cast cards other than a Backup "
						+ "is increased by 1.",
				"Damage 5 -- The Backups you control can produce CP of any Element.",
				"Damage 3 -- The cost required to cast your Summons is reduced by 1 "
						+ "(it cannot become 0).")) {
			assertTrue(CardData.parseFieldPowerGrants(text, "Forward").isEmpty(),
					"not a power grant: " + text);
		}
	}

	// =========================================================================================
	// "Add 1 X among them to your hand" is an instruction; "Add up to 1 X" is an offer.
	//
	// The reveal-add patterns collapsed both into one count group, on the reasoning that the
	// executor treats the count as a ceiling either way. True of the ceiling, but the ceiling is
	// not the whole instruction, and the dialog's Confirm was unconditionally enabled — so every
	// mandatory printing could be confirmed with nothing taken and the add simply skipped. 113 of
	// the family's printings are mandatory against 19 genuinely optional.
	//
	// The distinction now rides to the dialog as mustAdd, which gates Confirm through the same
	// revealTakeStillOffered rule that drives the card toggles — one rule in both places, so a
	// reveal that turns up no match cannot strand the player.
	// =========================================================================================

	/** The take-into-hand call the reveal dialogs are driven by, with {@code mustAdd} last. */
	private static void verifyRevealAdd(GameContext ctx, int reveal, int maxAdd, String job,
			String cat, String name, String type, int maxCost, String element, String orElement,
			boolean mustAdd) {
		verify(ctx).revealTopAddUpToMatchingRestBottom(reveal, maxAdd, job, cat, name, type,
				maxCost, element, orElement, mustAdd);
	}

	private static GameContext runReveal(String text) {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(text, null);
		assertNotNull(fn, "should parse: " + text);
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void aBareAddCountIsMandatoryAcrossTheRevealAddPatterns() {
		// One printing per pattern, each spelling the count bare.
		verifyRevealAdd(runReveal(                                    // 20-042L Locke
				"reveal the top 4 cards of your deck. Add 1 Category VI Character among them to your "
				+ "hand and return the other cards to the bottom of your deck in any order."),
				4, 1, null, "VI", null, "Character", -1, null, null, true);
		verifyRevealAdd(runReveal(                                    // 14-086R Heidegger
				"Reveal the top 5 cards of your deck. Add 1 Forward among them to your hand and "
				+ "return the other cards to the bottom of your deck in any order."),
				5, 1, null, null, null, "Forward", -1, null, null, true);
		verifyRevealAdd(runReveal(                                    // 13-018C Quistis
				"reveal the top 4 cards of your deck. Add 1 Ice card among them to your hand and "
				+ "return the other cards to the bottom of your deck in any order."),
				4, 1, null, null, null, null, -1, "Ice", null, true);
		verifyRevealAdd(runReveal(                                    // 23-099C Urianger
				"reveal the top 4 cards of your deck. Add 1 Job Scion of the Seventh Dawn among them "
				+ "to your hand and return the other cards to the bottom of your deck in any order."),
				4, 1, "Scion of the Seventh Dawn", null, null, null, -1, null, null, true);
	}

	/**
	 * The two patterns that print both wordings are the ones that must read the group rather than
	 * hardcode: the other two have no "up to" arm at all, so there is nothing to read.
	 */
	@Test
	void anExplicitUpToStaysDeclinable() {
		verifyRevealAdd(runReveal(                                    // 19-121H Meia
				"reveal the top 5 cards of your deck. Add up to 2 Category MOBIUS cards among them to "
				+ "your hand and return the other cards to the bottom of your deck in any order."),
				5, 2, null, "MOBIUS", null, null, -1, null, null, false);
		verifyRevealAdd(runReveal(
				"Reveal the top 5 cards of your deck. Add up to 2 Forwards among them to your hand "
				+ "and return the other cards to the bottom of your deck in any order."),
				5, 2, null, null, null, "Forward", -1, null, null, false);
	}

	@Test
	void theTwoWordingsDifferOnlyInTheFlag() {
		// Same reveal, same cap, same filter — the flag is the entire difference, which is what
		// makes losing it so quiet a bug.
		String mandatory = "reveal the top 4 cards of your deck. Add 1 Category VI Character among "
				+ "them to your hand and return the other cards to the bottom of your deck in any order.";
		verifyRevealAdd(runReveal(mandatory), 4, 1, null, "VI", null, "Character", -1, null, null, true);
		verifyRevealAdd(runReveal(mandatory.replace("Add 1", "Add up to 1")),
				4, 1, null, "VI", null, "Character", -1, null, null, false);
	}

	/**
	 * "Add all …" stays on its own primitive. It is mandatory in a stronger sense — there is no cap
	 * and so nothing to choose — and routing it through the capped one would have let the player
	 * take a single match and stop.
	 */
	@Test
	void addAllKeepsItsOwnForcedPrimitive() {
		GameContext ctx = runReveal(                                  // 9-051R Fat Chocobo
				"reveal the top 5 cards of your deck. Add all Card Name Chocobo among them to your "
				+ "hand and return the other cards to the bottom of your deck in any order.");
		verify(ctx).revealTopAddAllMatchingRestBottom(5, null, null, "Chocobo", null);
		verify(ctx, never()).revealTopAddUpToMatchingRestBottom(anyInt(), anyInt(), any(), any(),
				any(), any(), anyInt(), any(), any(), anyBoolean());
	}

	/**
	 * The gate reads the same rule the toggles do. A card that does not qualify is never offered,
	 * so a reveal that turns up no match leaves nothing enabled and Confirm open — which is what
	 * keeps a mandatory add from stranding a player who cannot satisfy it.
	 */
	@Test
	void theOfferedRuleIsWhatBothTheTogglesAndTheGateRead() {
		CardData fwd = makeForward("Vaan", "Wind", 2, 5000);
		Predicate<CardData> anyCard = c -> true;
		Predicate<CardData> nothing = c -> false;

		assertTrue(LookAtDeckDialogs.revealTakeStillOffered(fwd, 0, 0, 1, -1, anyCard),
				"nothing taken yet and the card qualifies");
		assertFalse(LookAtDeckDialogs.revealTakeStillOffered(fwd, 1, 0, 1, -1, anyCard),
				"the cap is spent, so the gate opens");
		assertFalse(LookAtDeckDialogs.revealTakeStillOffered(fwd, 0, 0, 1, -1, nothing),
				"nothing revealed qualifies — a mandatory add must not strand the player");
	}

	// =========================================================================================
	// The peek catch-all, which was not a catch-all but a swallow.
	//
	// LOOK_TOP_DECK_PEEK's javadoc has always said "with no further action clause"; the regex never
	// enforced it, and the parser is dispatched last, so under find() it matched the opening
	// sentence of any look-at-top text and discarded the rest. The ability then resolved as a peek
	// that does nothing. It won eight abilities that way and not one was a bare peek — 16-094C
	// Palmer's add, 16-126R Leo's and 9-077L Rydia's free casts, 12-095R Keiss' two-deck look.
	//
	// Anchoring it is the fail-open repair: an ability that reports unparsed is a known gap, while
	// one that silently eats a free cast is a bug nobody is looking for.
	// =========================================================================================

	@Test
	void thePeekParserDeclinesATextThatSaysMoreThanPeek() {
		for (String text : List.of(
				"Look at the top 4 cards of your deck. Add 2 cards among them to your hand and put "
						+ "the rest of the cards into the Break Zone.",
				"look at the top 5 cards of your deck. Cast 1 card among them without paying the cost "
						+ "and return the other cards to the bottom of your deck in any order.",
				"look at the top card of your deck and your opponent's deck. Put them on the top or "
						+ "bottom of the respective decks.")) {
			assertNull(ActionResolverSearch.tryParseLookTopDeckPeek(text),
					"a peek must not swallow the clause after it: " + text);
		}
	}

	@Test
	void aBarePeekStillParses() {
		assertNotNull(ActionResolverSearch.tryParseLookTopDeckPeek(
				"Look at the top 3 cards of your deck."));
		assertNotNull(ActionResolverSearch.tryParseLookTopDeckPeek(
				"Look at the top card of your deck."));
		// 5-154S Yeul. A usage restriction is not a second effect, so the anchor must not reject it
		// — which is why the parser strips restrictions before matching rather than after.
		assertNotNull(ActionResolverSearch.tryParseLookTopDeckPeek(
				"Look at the top card of your deck. You can only use this ability once per turn."),
				"a usage restriction is not an action clause");
	}

	/**
	 * 21-043C Viera, the one card the anchoring would otherwise have turned into a fresh gap: its
	 * "put the other to the bottom" is the two-card spelling of "return the other cards to the
	 * bottom in any order" — one leftover, so nothing to order.
	 */
	@Test
	void theTwoCardSpellingOfReturnTheRestNowParses() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"look at the top 2 cards of your deck. Add 1 card among them to your hand and put "
				+ "the other to the bottom of your deck.", null);
		assertNotNull(fn, "used to fall through to the peek catch-all, which dropped the add");
		fn.accept(ctx);

		verify(ctx).lookAtTopDeck(new LookConfig(
				2, LookConfig.LookAction.ADD_TO_HAND_REST_BOTTOM, null, null, false));
	}

	@Test
	void theOriginalSpellingIsUnaffected() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(
				"look at the top 3 cards of your deck. Add 1 card among them to your hand and return "
				+ "the other cards to the bottom of your deck in any order.", null).accept(ctx);

		verify(ctx).lookAtTopDeck(new LookConfig(
				3, LookConfig.LookAction.ADD_TO_HAND_REST_BOTTOM, null, null, false));
	}

	// =========================================================================================
	// The five abilities the peek catch-all had been swallowing.
	//
	// Anchoring LOOK_TOP_DECK_PEEK stopped it claiming them, but four still reached it through
	// parse()'s compound-sentence fallback, which offers the opening sentence on its own — and
	// "Look at the top N cards of your deck." really is a bare peek. The fix is not a guard but a
	// reader: give each printing a parser that claims the whole sentence, so the fallback never
	// gets the chance to offer half of it.
	//
	//   16-094C Palmer      add 2 (not 1) to hand, rest to Break Zone
	//   16-126R Leo         cast 1 card of any type free, leftovers ordered rather than shuffled
	//   9-077L  Rydia       Summon restricted by Element instead of by cost
	//   21-109C Astrologian 1 to hand, 1 to the bottom, the remainder back on top
	//   12-095R Keiss       the top card of both decks, each back to its own
	// =========================================================================================

	@Test
	void palmerTakesTwoCardsNotOne() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"Look at the top 4 cards of your deck. Add 2 cards among them to your hand and put "
				+ "the rest of the cards into the Break Zone.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		ArgumentCaptor<LookConfig> cfg = ArgumentCaptor.forClass(LookConfig.class);
		verify(ctx).lookAtTopDeck(cfg.capture());
		assertEquals(LookConfig.LookAction.ADD_TO_HAND_REST_BREAK, cfg.getValue().action());
		assertEquals(4, cfg.getValue().count());
		assertEquals(2, cfg.getValue().handCount(), "the printed count, not a hardcoded 1");
	}

	@Test
	void theOneCardPrintingsKeepAHandCountOfOne() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(
				"Reveal the top 2 cards of your deck. Add 1 Fire card among them to your hand and "
				+ "put the rest of the cards into the Break Zone.", null).accept(ctx);

		ArgumentCaptor<LookConfig> cfg = ArgumentCaptor.forClass(LookConfig.class);
		verify(ctx).lookAtTopDeck(cfg.capture());
		assertEquals(1, cfg.getValue().handCount());
		assertEquals("Fire", cfg.getValue().handFilterLabel(), "the filter still applies");
	}

	@Test
	void leoCastsAnyCardAndOrdersWhatIsLeft() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"look at the top 5 cards of your deck. Cast 1 card among them without paying the "
				+ "cost and return the other cards to the bottom of your deck in any order.", null);
		assertNotNull(fn, "used to be eaten by the peek catch-all");
		fn.accept(ctx);

		// No cost cap, no Element exclusion, not Summons-only, and ordered rather than shuffled —
		// "in any order" is the player's arrangement, which is the whole of the last argument.
		verify(ctx).lookAtTopDeckCastFreeRestBottom(5, -1, null, false, true);
	}

	@Test
	void rydiasEntryRestrictsTheSummonByElement() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"look at the top 5 cards of your deck. Reveal 1 Summon other than Light and Dark "
				+ "among them and cast it without paying the cost. Then, shuffle the other cards "
				+ "and return them to the bottom of your deck.", null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).lookAtTopDeckCastFreeRestBottom(5, -1, "Light|Dark", true, false);
	}

	@Test
	void rydiasActionAbilityStillRestrictsByCost() {
		// The cost arm and the Element arm are alternatives on one pattern; adding the second must
		// not have disturbed the first, which is the printing that already worked.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(
				"Look at the top 4 cards of your deck. Reveal 1 Summon of cost 3 or less among them "
				+ "and cast it without paying the cost. Then, shuffle the other cards and return "
				+ "them to the bottom of your deck.", null).accept(ctx);

		verify(ctx).lookAtTopDeckCastFreeRestBottom(4, 3, null, true, false);
	}

	@Test
	void anUnrestrictedRevealOfASummonIsNotClaimed() {
		// One of the two restrictions must be present. Without that requirement the pattern would
		// read a sentence no printing spells, and would read it with no filter at all.
		assertNull(ActionResolverSearch.tryParseLookTopDeckCastSummonFreeRestBottom(
				"Look at the top 4 cards of your deck. Reveal 1 Summon among them and cast it "
				+ "without paying the cost. Then, shuffle the other cards and return them to the "
				+ "bottom of your deck.", 0));
	}

	@Test
	void astrologianSplitsTheLookThreeWays() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"look at the top 3 cards of your deck. Add 1 card among them to your hand and put 1 "
				+ "card at the bottom of your deck, then put the remaining card on top of your deck.",
				null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).lookAtTopDeck(new LookConfig(
				3, LookConfig.LookAction.ADD_TO_HAND_ONE_TO_BOTTOM_REST_TOP));
	}

	@Test
	void keissLooksAtBothDecksAndReturnsEachToItsOwn() {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"look at the top card of your deck and your opponent's deck. Put them on the top or "
				+ "bottom of the respective decks.", null);
		assertNotNull(fn, "the only effect in the corpus that looks at both decks");
		fn.accept(ctx);

		ArgumentCaptor<LookConfig> cfg = ArgumentCaptor.forClass(LookConfig.class);
		verify(ctx, times(2)).lookAtTopDeck(cfg.capture());
		List<LookConfig> looks = cfg.getAllValues();
		assertFalse(looks.get(0).opponentDeck(), "own deck first, as the sentence reads");
		assertTrue(looks.get(1).opponentDeck(), "then across the table");
		for (LookConfig l : looks) {
			assertEquals(1, l.count());
			assertEquals(LookConfig.LookAction.BOTTOM_OR_KEEP, l.action());
		}
	}

	/** Every other look stays on the controller's own deck — the flag is Keiss' alone. */
	@Test
	void anOrdinaryLookStaysOnItsOwnDeck() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Look at the top 3 cards of your deck.", null).accept(ctx);

		ArgumentCaptor<LookConfig> cfg = ArgumentCaptor.forClass(LookConfig.class);
		verify(ctx).lookAtTopDeck(cfg.capture());
		assertFalse(cfg.getValue().opponentDeck());
	}

    // =========================================================================================

	// =========================================================================================
	// Board behaviour — Zack PR-156: "When an active Forward opponent controls becomes dull due to
	// your Summon or ability, choose 1 Forward opponent controls. Deal it 5000 damage."
	//
	// The watcher form of the dull trigger, where every other printing is the self form ("When
	// Ra-la becomes dull"). Three things had to be true for it to fire at all, and each has a test
	// here because each failed in a different direction:
	//
	//   * classification — "due to your Summon or ability" contains "summon", so the trigger chain
	//     filed it as a cast-a-Summon trigger unless the dull branch was placed ahead of that one;
	//   * cause — dulling to declare an attack or to pay a 《Dull》 cost is not an ability effect,
	//     and only the two GameContext primitives route here;
	//   * side — the subject's "opponent controls" is read rather than assumed from the fact that
	//     the watcher sits on the causing player's field.
	// =========================================================================================

	private static final String ZACK_TEXT =
			"Haste[[br]]   When Zack attacks, choose 1 Forward opponent controls. Dull it.[[br]]   "
			+ "When an active Forward opponent controls becomes dull due to your Summon or ability, "
			+ "choose 1 Forward opponent controls. Deal it 5000 damage.";

	/**
	 * A watcher carrying Zack's trigger over an effect that needs no target dialog, so a test can
	 * assert the trigger was <em>reached</em> without driving a choice. What it does when it gets
	 * there is the resolver's business and is covered against a mock elsewhere.
	 */
	private static CardData makeDullWatcher(String subject) {
		return makeAutoAbilityForward("Watcher",
				"When " + subject + " becomes dull due to your Summon or ability, activate Watcher.");
	}

	/** P1 has a dull watcher; P2 has one plain active Forward for an effect to dull. */
	private static MainWindow dullWatcherSetUp(String subject) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeDullWatcher(subject));
		mw.p1ForwardStates.set(0, CardState.DULL);
		placeP2Forward(mw, makeForward("Victim", "Fire", 3, 7000));
		return mw;
	}

	@Test
	void zacksDullTriggerIsNotFiledAsASummonTrigger() {
		CardData zack = makeAutoAbilityForward("Zack", ZACK_TEXT);

		List<AutoAbility> autos = zack.autoAbilities();
		assertEquals(2, autos.size(), "both triggers are read; the dull one used to go missing entirely");
		AutoAbility dull = autos.get(1);
		assertEquals("becomes dull by effect", dull.trigger(),
				"\"due to your Summon or ability\" must not be claimed by the summon branch");
		assertEquals("an active Forward opponent controls", dull.triggerCard(),
				"the subject is kept whole — the side clause is read at dispatch");
		assertNotNull(ActionResolver.parse(dull.effectText(), zack), "and its effect still resolves");
	}

	@Test
	void yourAbilityDullingAnOpponentsForwardFiresTheWatcher() {
		MainWindow mw = dullWatcherSetUp("an active Forward opponent controls");

		mw.buildGameContext(true).dullP2Forward(0);

		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0),
				"P1's ability dulled an opponent's active Forward — the watcher fires");
	}

	@Test
	void dullingToAttackOrToPayACostDoesNotFireTheWatcher() {
		MainWindow mw = dullWatcherSetUp("an active Forward opponent controls");
		CardData victim = mw.p2ForwardCards.get(0);
		mw.p2ForwardStates.set(0, CardState.DULL);

		// The entry point every attack declaration and 《Dull》 cost uses.
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBecomesDull(victim, false);

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0),
				"a cost is not a Summon or an ability, so the watcher must not see it");
	}

	@Test
	void anAlreadyDullForwardDoesNotBecomeDullAgain() {
		MainWindow mw = dullWatcherSetUp("an active Forward opponent controls");
		mw.p2ForwardStates.set(0, CardState.DULL);

		mw.buildGameContext(true).dullP2Forward(0);

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0),
				"the printed \"active\" is carried by the primitive's already-dull guard");
	}

	@Test
	void theWatcherDoesNotFireOnYourOwnForwardBecomingDull() {
		MainWindow mw = dullWatcherSetUp("an active Forward opponent controls");
		placeP1Forward(mw, makeForward("Ally", "Fire", 3, 7000));

		mw.buildGameContext(true).dullP1Forward(1);

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0),
				"\"opponent controls\" excludes a Forward its own controller dulled");
	}

	/**
	 * Hope 13-109R prints "Freeze it." as her whole effect — the trigger already dulled the card,
	 * so only the freeze is left to say. She is the other half of this trigger family: Zack and
	 * Reno choose targets of their own, Hope points back at the one that dulled.
	 */
	@Test
	void hopeFreezesTheForwardHerControllersAbilityDulled() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeAutoAbilityForward("Hope", "When an active Character opponent "
				+ "controls becomes dull due to your Summons or abilities, Freeze it."));
		placeP2Forward(mw, makeForward("Victim", "Fire", 3, 7000));

		mw.buildGameContext(true).dullP2Forward(0);

		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "the ability dulled it");
		assertTrue(mw.p2ForwardFrozen.get(0), "and \"Freeze it.\" found the card the trigger dulled");
	}

	/**
	 * The gate that decides whether the dulled card is preloaded as the effect's target. Preloading
	 * unconditionally would hand Zack a target instead of letting him choose one.
	 */
	@Test
	void onlyAnEffectWhollyAboutTheDulledCardIsPreloaded() {
		assertTrue(ActionResolver.isTriggeredTargetAction("Freeze it."),
				"Hope's whole effect is about the card that dulled");
		assertFalse(ActionResolver.isTriggeredTargetAction(
				"choose 1 Forward opponent controls. Deal it 5000 damage."),
				"Zack names his own target and must reach the ordinary dispatch");
	}

	private static final String HOPE_13_109R_TEXT =
			"When an active Character opponent controls becomes dull due to your Summons or "
			+ "abilities, Freeze it.[[br]]   When a dull Character you control becomes active due to "
			+ "your Summons or abilities, choose up to 2 Characters you control. Activate them. "
			+ "This effect will trigger only once per turn.";

	/** Hope prints both halves of the family, one per segment, and neither used to be read. */
	@Test
	void hopeCarriesBothHalvesOfTheStateChangeFamily() {
		List<AutoAbility> autos = makeAutoAbilityForward("Hope", HOPE_13_109R_TEXT).autoAbilities();

		assertEquals(2, autos.size(), "one watcher per segment");
		assertEquals("becomes dull by effect", autos.get(0).trigger());
		assertEquals("becomes active by effect", autos.get(1).trigger());
		assertEquals("a dull Character you control", autos.get(1).triggerCard());
		assertTrue(autos.get(1).oncePerTurn(),
				"the trailing restriction sentence is lifted out rather than left in the effect");
		assertNotNull(ActionResolver.parse(autos.get(1).effectText(), null),
				"and what is left of the effect resolves");
	}

	/** P1 has a dull watcher for the activate half, plus a dull Ally for an effect to activate. */
	private static MainWindow activateWatcherSetUp() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeAutoAbilityForward("Watcher", "When a dull Character you control "
				+ "becomes active due to your Summons or abilities, activate Watcher."));
		mw.p1ForwardStates.set(0, CardState.DULL);
		placeP1Forward(mw, makeForward("Ally", "Fire", 3, 7000));
		mw.p1ForwardStates.set(1, CardState.DULL);
		return mw;
	}

	@Test
	void yourAbilityActivatingYourOwnDullCharacterFiresTheWatcher() {
		MainWindow mw = activateWatcherSetUp();

		mw.buildGameContext(true).activateTarget(fwd(true, 1));

		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0),
				"a dull Character P1 controls became active by P1's own ability");
	}

	@Test
	void activatingAnAlreadyActiveCharacterFiresNothing() {
		MainWindow mw = activateWatcherSetUp();
		mw.p1ForwardStates.set(1, CardState.ACTIVE);

		mw.buildGameContext(true).activateTarget(fwd(true, 1));

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0),
				"\"becomes active\" needs a transition; this primitive has no guard of its own");
	}

	@Test
	void theActivateWatcherIgnoresTheOpponentsCharacters() {
		MainWindow mw = activateWatcherSetUp();
		placeP2Forward(mw, makeForward("Theirs", "Fire", 3, 7000));
		mw.p2ForwardStates.set(0, CardState.DULL);

		mw.buildGameContext(true).activateTarget(fwd(false, 0));

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0),
				"the subject reads \"you control\"");
	}

	/**
	 * The dull half is Character-scoped too. The Forward row reaches its triggers through
	 * dullP1Forward/dullP2Forward; the Backup and Monster rows set their state inline in
	 * {@code dullTarget} and had no route to them at all.
	 */
	@Test
	void anOpponentsDullBackupFiresTheDullWatcher() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeDullWatcher("an active Character opponent controls"));
		mw.p1ForwardStates.set(0, CardState.DULL);
		CardData scholar = makeForward("Scholar", "Fire", 2, 0);
		mw.gameState.getIdentity().put(scholar, false);
		mw.placeP2CardInFirstBackupSlot(scholar);
		mw.p2BackupStates[0] = CardState.ACTIVE;

		mw.buildGameContext(true).dullTarget(
				new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP));

		assertEquals(CardState.DULL, mw.p2BackupStates[0], "the Backup dulled");
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0),
				"and a Backup is a Character, so the watcher saw it");
	}

	/**
	 * The same events reached through a mass sweep rather than a single-target effect. The sweep's
	 * Backup and Monster arms used to set the state themselves, so a "dull all the Backups your
	 * opponent controls" was invisible to the watchers that a one-card dull woke.
	 */
	@Test
	void aMassDullOfBackupsReachesTheDullWatcher() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeDullWatcher("an active Character opponent controls"));
		mw.p1ForwardStates.set(0, CardState.DULL);
		CardData scholar = makeForward("Scholar", "Fire", 2, 0);
		mw.gameState.getIdentity().put(scholar, false);
		mw.placeP2CardInFirstBackupSlot(scholar);
		mw.p2BackupStates[0] = CardState.ACTIVE;

		mw.buildGameContext(true).applyMassFieldEffect(GameContext.MassAction.DULL,
				false, true, false, true, false, null, -1, null, -1, null, null);

		assertEquals(CardState.DULL, mw.p2BackupStates[0], "the sweep dulled it");
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0),
				"and the sweep now goes through the same primitive a single-target dull does");
	}

	@Test
	void aMassActivateReachesTheActivateWatcher() {
		MainWindow mw = activateWatcherSetUp();

		mw.buildGameContext(true).applyMassFieldEffect(GameContext.MassAction.ACTIVATE,
				true, false, false, false, true, null, -1, null, -1, null, null);

		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(1), "Ally woke");
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0),
				"and the watcher saw it, having been woken by its own trigger");
	}

	/** "Character", not "Forward" — activateTarget is one primitive across all three rows. */
	@Test
	void aDullBackupBecomingActiveFiresTheWatcherToo() {
		MainWindow mw = activateWatcherSetUp();
		mw.placeCardInFirstBackupSlot(makeForward("Scholar", "Fire", 2, 0));
		mw.p1BackupStates[0] = CardState.DULL;

		mw.buildGameContext(true).activateTarget(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP));

		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0),
				"a Backup is a Character, and the same primitive activates it");
	}

	@Test
	void aYouControlSubjectReadsTheOtherWay() {
		MainWindow mw = dullWatcherSetUp("an active Forward you control");
		placeP1Forward(mw, makeForward("Ally", "Fire", 3, 7000));

		mw.buildGameContext(true).dullP1Forward(1);

		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0),
				"the side clause is read from the subject, not assumed from where the watcher sits");
	}

    // =========================================================================================

	// =========================================================================================
	// Board behaviour — Aerith PR-157: "The Characters you control cannot be returned to their
	// owner's hand by your opponent's Summons or abilities." plus an enters-the-field reveal.
	//
	// Both halves parse against machinery that already existed, so what is worth pinning is not
	// that they parse but that they mean the right thing: the protection is Character-wide rather
	// than Forward-only, and one-sided — it stops the opponent's effects, not its controller's own.
	// =========================================================================================

	private static final String AERITH_PR_157_TEXT =
			"The Characters you control cannot be returned to their owner's hand by your opponent's "
			+ "Summons or abilities. [[br]] When Aerith enters the field, reveal the top 3 cards of "
			+ "your deck. Play 1 Backup of cost 2 or less among them onto the field and return the "
			+ "other cards to the bottom of your deck in any order.";

	/** Aerith, with her field ability parsed off the printed text. */
	private static CardData makeAerith() {
		return makeFieldAbilityCard("Aerith", "Light", "Forward", AERITH_PR_157_TEXT);
	}

	@Test
	void aerithsRevealNamesEveryFilterThePrintingDoes() {
		AutoAbility etf = makeAutoAbilityForward("Aerith", AERITH_PR_157_TEXT).autoAbilities().get(0);
		assertEquals("enters the field", etf.trigger());

		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(etf.effectText(), null).accept(ctx);

		// mustPlay is true: the printing says "Play 1", not "Play up to 1", so the play is owed
		// whenever one of the three qualifies.
		verify(ctx).revealTopNPlayUpToElementTypeCostOntoField(
				3, 1, List.of(), "Backup", 2, "less", true, RevealRest.BOTTOM);
	}

	@Test
	void aerithStopsTheOpponentReturningAForwardYouControl() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeAerith());
		CardData ally = makeForward("Ally", "Light", 3, 7000);
		placeP1Forward(mw, ally);

		mw.buildGameContext(false).returnP1ForwardToHand(1);

		assertEquals(List.of(mw.p1ForwardCards.get(0), ally), mw.p1ForwardCards,
				"P2's ability cannot bounce a Character P1 controls");
		assertFalse(mw.gameState.getP1Hand().contains(ally), "and it did not reach the hand");
	}

	/** "your opponent's Summons or abilities" — the controller's own effects are untouched. */
	@Test
	void aerithDoesNotStopYouReturningYourOwnForward() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeAerith());
		CardData ally = makeForward("Ally", "Light", 3, 7000);
		placeP1Forward(mw, ally);

		mw.buildGameContext(true).returnP1ForwardToHand(1);

		assertFalse(mw.p1ForwardCards.contains(ally), "P1's own ability returns it normally");
		assertTrue(mw.gameState.getP1Hand().contains(ally), "and it lands in P1's hand");
	}

	/** "The Characters you control" — Backups and Monsters, not just the Forward row. */
	@Test
	void aerithProtectsBackupsAndMonstersToo() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeAerith());
		CardData scholar = makeForward("Scholar", "Light", 2, 0);
		mw.gameState.getIdentity().put(scholar, true);
		mw.placeCardInFirstBackupSlot(scholar);

		mw.buildGameContext(false).returnP1BackupToHand(0);

		assertEquals(scholar, mw.p1BackupCards[0], "a Backup is a Character the protection covers");
	}

	/**
	 * The control for the two tests above. Both assert that something did <em>not</em> happen, which
	 * is the shape that passes for the wrong reason if the opponent's return is inert to begin with
	 * — so this pins that the very same calls do move both cards once Aerith is off the field.
	 */
	@Test
	void withoutAerithTheOpponentReturnsBothFreely() {
		MainWindow mw = new MainWindow();
		CardData ally = makeForward("Ally", "Light", 3, 7000);
		placeP1Forward(mw, ally);
		CardData scholar = makeForward("Scholar", "Light", 2, 0);
		mw.gameState.getIdentity().put(scholar, true);
		mw.placeCardInFirstBackupSlot(scholar);

		mw.buildGameContext(false).returnP1ForwardToHand(0);
		mw.buildGameContext(false).returnP1BackupToHand(0);

		assertFalse(mw.p1ForwardCards.contains(ally), "the Forward bounces with no protector out");
		assertNull(mw.p1BackupCards[0], "and so does the Backup");
		assertTrue(mw.gameState.getP1Hand().containsAll(List.of(ally, scholar)),
				"both reached P1's hand, so the protected cases above were real refusals");
	}

	@Test
	void aerithDoesNotProtectTheOpponentsCharacters() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeAerith());
		CardData theirs = makeForward("Theirs", "Fire", 3, 7000);
		placeP2Forward(mw, theirs);

		mw.buildGameContext(true).returnP2ForwardToHand(0);

		assertFalse(mw.p2ForwardCards.contains(theirs),
				"\"you control\" is Aerith's controller, so P2's Forward is still bounceable");
	}

    // =========================================================================================

	// =========================================================================================
	// Effect wiring — "<base>. If <condition>, <upgrade> instead." (ConditionalInstead)
	//
	// Five printings, each of which was claimed by an ordinary find() parser off the base sentence
	// and had its replacement discarded: 16-140S Sin, 17-048C Thief, 17-111C Chemist, 11-113R
	// Famfrit (FFTA), 23-088L Serah. Sin is the one that shows what that costs — she broke her own
	// controller's Forwards at 6 damage, where the card says she should spare them.
	//
	// The parser replaces; it never appends. The tempting repair — letting the chain also run the
	// trailing sentence — is strictly worse, because that sentence parses alone only by dropping
	// the condition in front of it, so the upgrade would land on top of the base rather than in
	// place of it.
	//
	// It declines unless the condition and both halves are separately understood. That is what
	// keeps it off the two larger families sharing this wording — replacements pointing back at a
	// chosen target ("deal it 8000 damage instead") and modal ones ("select up to 2 of the 3
	// following actions instead") — and off the two traps the corpus sprang during the build, each
	// of which has a test below.
	// =========================================================================================

	private static final String THIEF_17_048C =
			"Your opponent puts the top 2 cards of their deck into the Break Zone. "
			+ "If you have received a point of damage this turn, your opponent puts the top 4 cards "
			+ "of their deck into the Break Zone instead.";

	@Test
	void thiefMillsTwoUndamagedAndFourAfterTakingDamage() {
		GameContext calm = mock(GameContext.class);
		when(calm.selfReceivedDamageThisTurn()).thenReturn(false);
		ActionResolver.parse(THIEF_17_048C, null).accept(calm);
		verify(calm).opponentMillCards(2);
		verify(calm, never()).opponentMillCards(4);

		GameContext hurt = mock(GameContext.class);
		when(hurt.selfReceivedDamageThisTurn()).thenReturn(true);
		ActionResolver.parse(THIEF_17_048C, null).accept(hurt);
		verify(hurt).opponentMillCards(4);
		verify(hurt, never()).opponentMillCards(2);
	}

	/** The replacement replaces. Running both halves would mill 6, which no printing says. */
	@Test
	void theUpgradeReplacesTheBaseRatherThanAddingToIt() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.selfReceivedDamageThisTurn()).thenReturn(true);
		ActionResolver.parse(THIEF_17_048C, null).accept(ctx);
		verify(ctx, times(1)).opponentMillCards(anyInt());
	}

	@Test
	void sinsSweepNarrowsToTheOpponentsRowAtSixDamage() {
		assertEquals("ConditionalInstead", ActionResolver.matchedPatternName(
				"break all the Forwards other than Sin. If you have received 6 points of damage, "
				+ "break all the Forwards opponent controls instead.",
				makeForward("Sin", "Dark", 9, 11000)),
				"the clause sparing her controller's own Forwards used to be discarded");
	}

	/**
	 * 16-122R Marche's "If you control 5 or more" borrows its noun from the clause before it
	 * ("3 or more Category FFTA Characters"). The control parser reads the bare count as five or
	 * more cards of any kind, so honouring it would fire the upgrade far more often than printed.
	 */
	@Test
	void anEllipticalControlConditionIsRefusedRatherThanGuessed() {
		assertEquals("DrawCards", ActionResolver.matchedPatternName(
				"draw 1 card. If you control 5 or more, draw 2 cards instead.", null),
				"refused here, so it keeps its old reading as the base draw alone");
	}

	private static final String MARCHE_16_122R =
			"if you control 3 or more Category FFTA Characters, draw 1 card. "
			+ "If you control 5 or more, draw 2 cards instead.";

	/**
	 * 16-122R Marche's second threshold counts the noun the first one named and does not repeat it.
	 * Read apart the clauses are unreadable — the bare "5 or more" parses as five or more cards of
	 * any kind — so both are matched in one pattern and the noun is applied to both counts.
	 *
	 * <p>Three bands, not two: the base clause is itself gated, so below the low threshold the
	 * ability does nothing at all.
	 */
	@Test
	void marcheDrawsOneAtThreeAndTwoAtFiveAndNothingBelow() {
		// { Characters controlled, times drawCards(1) runs, times drawCards(2) runs }
		for (int[] band : new int[][] { {2, 0, 0}, {3, 1, 0}, {5, 0, 1} }) {
			GameContext ctx = mock(GameContext.class);
			// Low threshold met from 3, high from 5.
			when(ctx.controlConditionMet(any())).thenAnswer(inv -> {
				ControlCondition cc = inv.getArgument(0);
				return band[0] >= cc.minCount();
			});
			Consumer<GameContext> fn = ActionResolver.parse(MARCHE_16_122R, null);
			assertNotNull(fn, "both clauses are read as one ability");
			fn.accept(ctx);
			verify(ctx, times(band[1])).drawCards(1);
			verify(ctx, times(band[2])).drawCards(2);
		}
	}

	@Test
	void marchesTwoThresholdsCountTheSameNoun() {
		assertEquals("IfControl(3+ Category FFTA Characters: DrawCards / 5+: DrawCards)",
				ActionResolver.fullDescription(MARCHE_16_122R, null),
				"the elided noun is carried across to the second threshold");
	}

	private static final String ERWIN_16_022R =
			"your opponent discards 1 card from their hand. If you control 4 or more "
			+ "Job Morze's Soiree Member, your opponent reveals their hand, and you select 1 "
			+ "card for your opponent to discard from their hand instead.";

	/**
	 * 16-022R Erwin and 23-020C Red Mage belong to the older {@code ControlGatedInsteadUpgrade},
	 * not to this parser — their condition is a control condition, and that parser sits four
	 * hundred lines earlier in {@code parse()}. What kept their replacement from resolving was its
	 * own half: "your opponent reveals their hand, and you select 1 card for your opponent to
	 * discard" had no parser of its own, so the reveal was all that ran and the discard was lost.
	 *
	 * <p>Both branches are asserted, because the failure this guards against is not a missing
	 * upgrade but an upgrade that quietly does less than the base it replaced.
	 */
	@Test
	void erwinsUpgradeExposesTheHandAndStillTakesACard() {
		GameContext below = mock(GameContext.class);
		when(below.controlConditionMet(any())).thenReturn(false);
		ActionResolver.parse(ERWIN_16_022R, null).accept(below);
		verify(below).forceOpponentDiscard(1);
		verify(below, never()).selectFromOpponentHandAndDiscard(anyInt(), any(), anyString());

		GameContext met = mock(GameContext.class);
		when(met.controlConditionMet(any())).thenReturn(true);
		ActionResolver.parse(ERWIN_16_022R, null).accept(met);
		verify(met).selectFromOpponentHandAndDiscard(eq(1), isNull(), anyString());
		verify(met, never()).forceOpponentDiscard(anyInt());
	}

	/** The clause on its own, which had no parser and so resolved as a bare reveal. */
	@Test
	void theRevealAndSelectClauseIsReadAsOneEffect() {
		assertEquals("RevealHandAndSelectDiscard", ActionResolver.matchedPatternName(
				"your opponent reveals their hand, and you select 1 card for your opponent "
				+ "to discard from their hand.", null),
				"reading it as OpponentRevealHand dropped the discard that is the point of it");
	}

    // =========================================================================================

	// =========================================================================================
	// Effect wiring — 14-101R Ultros: "you may remove Ultros from the game. If you do so, put the
	// top 5 cards of your deck into the Break Zone. Then, select 1 Card Name Ultros in your Break
	// Zone and play it onto the field."
	//
	// Two halves, both of which had to be fixed. SELF_MILL_PATTERN is unanchored on purpose — the
	// wording appears mid-sentence in a good many abilities — so it claimed the mill and discarded
	// the sentence the mill exists to set up. And that sentence had no parser of its own, so an
	// earlier attempt which only stopped the mill claiming it achieved nothing visible except that
	// the partial-parse detector stopped reporting the card.
	//
	// The golden file cannot see any of this: both halves sit behind a "When you do so" gate, so
	// parse outcome, pattern name and description are unchanged throughout. Only the calls move.
	// =========================================================================================

	private static final String ULTROS_14_101R_PAYOFF =
			"put the top 5 cards of your deck into the Break Zone. Then, select 1 Card Name Ultros "
			+ "in your Break Zone and play it onto the field.";

	@Test
	void ultrosLooksForHimselfInTheBreakZoneAfterMilling() {
		List<String> both     = callsMadeBy(ULTROS_14_101R_PAYOFF);
		List<String> millOnly = callsMadeBy("put the top 5 cards of your deck into the Break Zone.");

		assertEquals(List.of("millCards"), millOnly, "the mill alone is exactly one call");
		assertTrue(both.contains("millCards"), "the mill still happens");
		assertTrue(both.size() > millOnly.size(),
				"the \"Then, …\" half must contribute calls of its own; it used to contribute none");
	}

	/** The selection is by card name, across every row a name can be printed on. */
	@Test
	void theBreakZoneSelectionIsNamedAndPlaysWhatItFinds() {
		String tail = "select 1 Card Name Ultros in your Break Zone and play it onto the field.";
		assertEquals("SelectNamedFromBzPlay", ActionResolver.matchedPatternName(tail, null));
		assertFalse(callsMadeBy(tail).isEmpty(),
				"it resolves to real calls, not a parse that does nothing");
	}

	/** The mill guard is on the continuation, so a mill standing alone is untouched. */
	@Test
	void aSelfMillWithNoContinuationStillReadsAsOne() {
		assertEquals("SelfMill", ActionResolver.matchedPatternName(
				"Put the top 3 cards of your deck into the Break Zone.", null));
	}

    // =========================================================================================

	// =========================================================================================
	// Effect wiring — 27-068R Prompto: "At the beginning of the Attack Phase during each of your
	// turns, if you control a Card Name Noctis Forward, Card Name Ignis Forward, and Card Name
	// Gladiolus Forward, your opponent selects 1 Forward of the highest cost they control. Put it
	// into the Break Zone. Draw 1 card."
	//
	// Four separate failures, wrong in both directions at once. It fired on a Noctis alone, and
	// then did nothing but draw a card:
	//
	//   * the gate's condition group is reluctant and stopped at the first comma, so the condition
	//     read "a Card Name Noctis Forward" — a third of what the card demands;
	//   * CONTROL_NAMED_CARDS_PATTERN separated names on a bare conjunction, so even given the
	//     whole list it made a name of "Noctis Forward, Card Name Ignis Forward";
	//   * OPPONENT_SELECTS_PATTERN had no arm for a superlative cost, so the selection sentence did
	//     not match at all and the compound fallback kept only the trailing draw;
	//   * the put-to-Break-Zone followup matches with find(), so the draw after it was discarded.
	// =========================================================================================

	private static final String PROMPTO_27_068R =
			"if you control a Card Name Noctis Forward, Card Name Ignis Forward, and Card Name "
			+ "Gladiolus Forward, your opponent selects 1 Forward of the highest cost they control. "
			+ "Put it into the Break Zone. Draw 1 card.";

	/** Calls made with every boolean query answered {@code answer}. */
	private static List<String> callsWithBooleans(String text, boolean answer) {
		GameContext ctx = mock(GameContext.class, inv ->
				inv.getMethod().getReturnType() == boolean.class
						? Boolean.valueOf(answer)
						: Answers.RETURNS_DEFAULTS.answer(inv));
		when(ctx.highestFieldCost(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean()))
				.thenReturn(7);
		ActionResolver.parse(text, null).accept(ctx);
		return mockingDetails(ctx).getInvocations().stream()
				.map(i -> i.getMethod().getName())
				.filter(n -> !n.equals("logEntry") && !n.equals("logChooseHeader"))
				.toList();
	}

	@Test
	void promptoAsksForAllThreeNamesNotJustNoctis() {
		ControlCondition cc = CardData.parseControlCondition(
				"a Card Name Noctis Forward, Card Name Ignis Forward, and Card Name Gladiolus Forward");
		assertNotNull(cc);
		assertEquals(List.of("Noctis", "Ignis", "Gladiolus"), cc.requiredCardNames(),
				"all three names, with the \"Forward\" suffix stripped from each");
		assertFalse(cc.anyOf(), "\"and\" is every one of them, not any of them");
	}

	@Test
	void promptoDoesNothingAtAllWhileTheConditionIsUnmet() {
		// Asking the question is the gate doing its job; doing anything about the answer is not.
		assertEquals(List.of("controlConditionMet"), callsWithBooleans(PROMPTO_27_068R, false),
				"the draw is inside the gate, not beside it");
	}

	@Test
	void promptoTakesTheirDearestForwardAndThenDraws() {
		List<String> calls = callsWithBooleans(PROMPTO_27_068R, true);
		assertTrue(calls.contains("opponentSelectsOwnCharacters"), "the opponent makes the choice");
		assertTrue(calls.contains("drawCards"), "and the draw after the put is no longer discarded");
		assertTrue(calls.indexOf("opponentSelectsOwnCharacters") < calls.indexOf("drawCards"),
				"in printed order");
	}

	/** The superlative is read at resolution time — the dearest card is not knowable at parse. */
	@Test
	void theHighestCostFilterIsResolvedAgainstTheBoard() {
		List<String> calls = callsWithBooleans(PROMPTO_27_068R, true);
		assertTrue(calls.contains("highestFieldCost"),
				"an unresolved sentinel would wave every Forward they control through the filter");
	}

    // =========================================================================================

	// =========================================================================================
	// "Select N from the following" — 3-138H Ceodore and 2-109H Golbez
	//
	// The third spelling of the modal header, and the only one that prints no option count: the
	// menu underneath it is the count. Both printings parsed before this was read, and both were
	// resolving as something else entirely, because the options are quoted card text and every
	// branch downstream scans with find(). Golbez dulled a Forward and recurred an Archfiend on
	// every attack — options one and three, together, with no choice offered. Ceodore handed out
	// +1000 power, the first option, whatever the player would have picked.
	//
	// Golbez's menu is three whole abilities, so it goes through the existing standalone parser.
	// Ceodore's is three followups to a choose that already happened — "it" is the Forward the
	// sentence in front picked — so his goes through parseTargetAction against the chosen list,
	// and all three options must be readable or the ability is declined rather than half-run.
	// =========================================================================================

	private static final String CEODORE_3_138H_PRINTED =
			"When one of your Water Characters other than Ceodore enters the field, choose 1 "
			+ "Forward you control. Select 1 from the following. "
			+ "\"It gains +1000 power until the end of the turn.\" "
			+ "\"It gains First Strike until the end of the turn.\" "
			+ "\"It gains Brave until the end of the turn.\"";

	private static final String CEODORE_POWER_OPTION = "It gains +1000 power until the end of the turn.";
	private static final String CEODORE_FIRST_STRIKE_OPTION = "It gains First Strike until the end of the turn.";
	private static final String CEODORE_BRAVE_OPTION = "It gains Brave until the end of the turn.";

	/** Ceodore's effect text as the trigger parser hands it to the resolver, options and all. */
	private static String ceodoreEffectText() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(CEODORE_3_138H_PRINTED);
		assertEquals(1, autos.size(), "one triggered ability, with its menu still attached");
		return autos.get(0).effectText();
	}

	/**
	 * Runs Ceodore against a board offering {@code chosen} and a player picking {@code option}
	 * from the menu — {@code null} for a menu dismissed without a pick.
	 */
	private static GameContext runCeodore(String option, List<ForwardTarget> chosen) {
		CardData ceodore = makeForwardWithText("Ceodore", "Water", 4, 7000, "");
		GameContext ctx = mock(GameContext.class);
		stubChosenForwards(ctx, chosen);
		when(ctx.chooseActions(any(), any(), anyInt(), anyBoolean()))
				.thenReturn(option == null ? List.of() : List.of(option));
		Consumer<GameContext> fn = ActionResolver.parse(ceodoreEffectText(), ceodore);
		assertNotNull(fn, "Ceodore's modal followup should parse");
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void ceodoreOffersAllThreeOptionsAndAsksForExactlyOne() {
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = runCeodore(null, List.of(t));

		ArgumentCaptor<List<String>> actions = ArgumentCaptor.forClass(List.class);
		verify(ctx).chooseActions(any(), actions.capture(), eq(1), eq(false));
		assertEquals(List.of(CEODORE_POWER_OPTION, CEODORE_FIRST_STRIKE_OPTION, CEODORE_BRAVE_OPTION),
				actions.getValue(), "all three, in printed order");
	}

	@Test
	void ceodoreAppliesOnlyTheOptionThatWasPicked() {
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = runCeodore(CEODORE_FIRST_STRIKE_OPTION, List.of(t));

		verify(ctx).boostTarget(t, 0, EnumSet.of(CardData.Trait.FIRST_STRIKE));
		// The bug this section exists for: "+1000 power" sits inside the first quoted option, and
		// a find() branch downstream was taking it out of there and granting it unconditionally.
		verify(ctx, never()).boostTarget(eq(t), eq(1000), any());
		verify(ctx, never()).boostTarget(t, 0, EnumSet.of(CardData.Trait.BRAVE));
	}

	@Test
	void ceodoresPowerOptionStillPaysWhenItIsTheOneChosen() {
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = runCeodore(CEODORE_POWER_OPTION, List.of(t));

		verify(ctx).boostTarget(eq(t), eq(1000), any());
	}

	@Test
	void ceodoreAsksNothingWhenNoForwardCouldBeChosen() {
		// Every option acts on "it", so with nothing chosen there is nobody for the menu to act
		// on — and offering it anyway spends the choice on no one.
		GameContext ctx = runCeodore(CEODORE_BRAVE_OPTION, List.of());

		verify(ctx, never()).chooseActions(any(), any(), anyInt(), anyBoolean());
		verify(ctx, never()).boostTarget(any(), anyInt(), any());
	}

	@Test
	void ceodoreIsDescribedAsTheMenuRatherThanAsOneOfItsOptions() {
		CardData ceodore = makeForwardWithText("Ceodore", "Water", 4, 7000, "");
		assertEquals("ChooseCharacter / SelectFollowingActions(1 of 3: PowerBoost | KeywordGrant "
				+ "| KeywordGrant)",
				ActionResolver.fullDescription(ceodoreEffectText(), ceodore),
				"the count the header omits comes from the menu");
	}

	private static final String GOLBEZ_2_109H_PRINTED =
			"When Golbez attacks, select 1 from the following. "
			+ "\"Choose 1 Forward. Dull it.\" "
			+ "\"Deal all Forwards opponent controls 3000 damage.\" "
			+ "\"Choose 1 Job Archfiend from your Break Zone. Add it to your hand.\"";

	/** Golbez's effect text as the trigger parser hands it to the resolver. */
	private static String golbezEffectText() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(GOLBEZ_2_109H_PRINTED);
		assertEquals(1, autos.size());
		return autos.get(0).effectText();
	}

	@Test
	void golbezReadsTheUncountedHeaderAsAThreeOptionMenu() {
		CardData golbez = makeForwardWithText("Golbez", "Lightning", 8, 9000, "");
		GameContext ctx = mock(GameContext.class);
		when(ctx.chooseActions(any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());

		Consumer<GameContext> fn = ActionResolver.parse(golbezEffectText(), golbez);
		assertNotNull(fn, "Golbez's menu should parse");
		fn.accept(ctx);

		ArgumentCaptor<List<String>> actions = ArgumentCaptor.forClass(List.class);
		verify(ctx).chooseActions(any(), actions.capture(), eq(1), eq(false));
		assertEquals(3, actions.getValue().size(), "the menu supplies the count the header omits");
	}

	@Test
	void golbezNoLongerRunsTwoOfHisOptionsTogetherOnEveryAttack() {
		CardData golbez = makeForwardWithText("Golbez", "Lightning", 8, 9000, "");
		GameContext ctx = mock(GameContext.class);
		stubChosenForwards(ctx, List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		when(ctx.chooseActions(any(), any(), anyInt(), anyBoolean()))
				.thenReturn(List.of("Deal all Forwards opponent controls 3000 damage."));

		ActionResolver.parse(golbezEffectText(), golbez).accept(ctx);

		// The damage option was chosen, so neither of the other two may have happened.
		verify(ctx, never()).dullTarget(any());
		verify(ctx, never()).addTargetToHand(any());
	}

    // =========================================================================================

	// =========================================================================================
	// Reveal 5, then something different with them — 16-061R Yuri and 26-115H Mid Previa
	//
	// Both open "reveal the top 5 cards of your deck" and both were unparsed, and neither gap was
	// a missing reveal: the machinery for revealing N cards and arranging them is old, and what
	// each card needed was a filter the family could not yet say.
	//
	// Yuri joins the "add one to hand OR play one onto the field" family (17-031L Serah, 29-046L
	// Garuda (XVI)). Between those three every filter the engine has turns up on one side or the
	// other, so both branches became a RevealBranch: Serah names a Job on the right, Garuda an
	// Element on both, Yuri an Element and a cost on the right and nothing at all on the left —
	// "add 1 card", which includes a Summon. Garuda came along with the widening: his leftovers go
	// to the Break Zone, the one thing the old signature could not say.
	//
	// Mid Previa needed a quota per card type on top of a shared budget. The nearest parser reads
	// one filter over the whole budget (10-065L Warrior of Light, 22-097L Curilla), which would
	// have played three cheap Forwards where the card allows one — so it is asked first.
	// =========================================================================================

	private static final String YURI_16_061R =
			"reveal the top 5 cards of your deck. Add 1 card among them to your hand or play 1 "
			+ "Wind Character of cost 3 among them onto the field, and return the other cards to "
			+ "the bottom of your deck in any order.";

	private static final String GARUDA_29_046L =
			"reveal the top 2 cards of your deck. Add 1 Wind Character among them to your hand or "
			+ "play 1 Wind Character among them onto the field, and put the rest of the cards into "
			+ "the Break Zone.";

	private static final String SERAH_17_031L =
			"reveal the top 5 cards of your deck. Add 1 Backup among them to your hand or play 1 "
			+ "Job Moogle Backup among them onto the field, and return the other cards to the "
			+ "bottom of your deck in any order.";

	private static final String MID_PREVIA_26_115H =
			"reveal the top 5 cards of your deck. Play up to 1 Forward, up to 1 Backup and up to 1 "
			+ "Monster with a total cost of 8 or less among them onto the field and put the rest "
			+ "of the cards into the Break Zone.";

	/** Runs a reveal effect against a mock and hands the context back for verification. */
	private static GameContext runReveal(String effectText, CardData source) {
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(effectText, source);
		assertNotNull(fn, "the reveal should parse");
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void yuriOffersAnyCardToHandAndOnlyACostThreeWindCharacterToTheField() {
		CardData yuri = makeForwardWithText("Yuri", "Wind", 5, 8000, "");
		GameContext ctx = runReveal(YURI_16_061R, yuri);

		verify(ctx).revealTopNAddToHandOrPlayOntoField(5,
				new RevealBranch(1, null, "Card", null, -1, null),
				new RevealBranch(1, "Wind", "Character", null, 3, null),
				RevealRest.BOTTOM);
	}

	@Test
	void yurisFieldCostIsExactAndNotACeiling() {
		// "of cost 3" with no "or less" beside it. Read as a ceiling she would play a cost-2
		// Character the card does not allow.
		RevealBranch field = new RevealBranch(1, "Wind", "Character", null, 3, null);
		assertTrue(field.accepts(makeForward("On cost", "Wind", 3, 7000)));
		assertFalse(field.accepts(makeForward("Cheaper", "Wind", 2, 5000)),
				"cost 2 is not cost 3");
		assertFalse(field.accepts(makeForward("Wrong element", "Fire", 3, 7000)));
	}

	@Test
	void yurisHandBranchTakesAnyRevealedCardIncludingASummon() {
		// "Add 1 card among them", which names no type at all — the one branch in the family that
		// can reach a Summon, since nothing is being played onto the field.
		RevealBranch hand = new RevealBranch(1, null, "Card", null, -1, null);
		assertTrue(hand.accepts(makeForward("A Forward", "Fire", 2, 5000)));
		assertTrue(hand.accepts(makeSummon("A Summon", "Fire", 2, "")),
				"a Summon is a card, and the hand takes cards");
	}

	@Test
	void garudaSendsTheLeftoversToTheBreakZoneRatherThanTheDeck() {
		CardData garuda = makeForwardWithText("Garuda (XVI)", "Wind", 4, 8000, "");
		GameContext ctx = runReveal(GARUDA_29_046L, garuda);

		verify(ctx).revealTopNAddToHandOrPlayOntoField(2,
				new RevealBranch(1, "Wind", "Character", null, -1, null),
				new RevealBranch(1, "Wind", "Character", null, -1, null),
				RevealRest.BREAK_ZONE);
	}

	@Test
	void serahsJobFilteredFieldBranchSurvivedTheWidening() {
		CardData serah = makeForwardWithText("Serah", "Ice", 5, 7000, "");
		GameContext ctx = runReveal(SERAH_17_031L, serah);

		verify(ctx).revealTopNAddToHandOrPlayOntoField(5,
				new RevealBranch(1, null, "Backup", null, -1, null),
				new RevealBranch(1, null, "Backup", "Moogle", -1, null),
				RevealRest.BOTTOM);
	}

	@Test
	void midPreviaAsksForOneOfEachTypeInsideOneBudget() {
		CardData mid = makeForwardWithText("Mid Previa", "Water", 9, 10000, "");
		GameContext ctx = runReveal(MID_PREVIA_26_115H, mid);

		verify(ctx).revealTopNPlayPerTypeQuotaWithTotalCostOntoField(
				5, List.of("Forward", "Backup", "Monster"), 8, RevealRest.BREAK_ZONE);
	}

	@Test
	void midPreviaIsNotReadAsTheSingleFilterBudgetBesideHim() {
		// The parser that would otherwise claim this reads one filter over the whole budget, which
		// against "up to 1 Forward, up to 1 Backup and up to 1 Monster" would play three Forwards.
		CardData mid = makeForwardWithText("Mid Previa", "Water", 9, 10000, "");
		assertEquals("RevealPlayPerTypeQuotaTotalCost",
				ActionResolver.matchedPatternName(MID_PREVIA_26_115H, mid));
	}
}
