package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import shufflingway.net.ChoiceKind;

import org.mockito.InOrder;

/** Card behavior tests, one of CardBehaviorNNTest's numbered parts: {@link CardBehaviorSupport} says how they are laid out. */
public class CardBehavior09Test extends CardBehaviorSupport {

    // =========================================================================================

	// =========================================================================================
	// 4-024R Llednar: "if your opponent doesn't pay 《2》, Llednar cannot be broken this turn."
	//
	// Two gaps, one card, and they sat on opposite sides of the resolver.
	//
	// The effect: an "if your opponent doesn't pay 《N》" whose payoff lands on the printing card
	// rather than on a target. The family's existing parser sends its payoff through
	// parseTargetAction against the targets the trigger preloaded, and this sentence has neither —
	// Llednar's trigger is his own combat. Both halves it needs were already here
	// (opponentMayPayToPreventAction, shieldSourceForward); only the sentence joining them was not.
	//
	// The trigger: his second printing of the same ability was being dropped before the resolver
	// ever saw it. AUTO_ABILITY_PATTERN knew "chosen by your opponent's Summon or ability" and not
	// the other word order, "chosen by a Summon or an ability of your opponent" — so the sentence
	// produced no ability at all. Six printings write it that way, and four of them (Kuja 1-037H,
	// Ashe 2-121H, Porom 2-136R and Llednar) had no auto-abilities whatsoever as a result.
	// =========================================================================================

	private static final String LLEDNAR_4_024R_PRINTED =
			"When Llednar blocks or is blocked, if your opponent doesn't pay 《2》, Llednar "
			+ "cannot be broken this turn.[[br]] When Llednar is chosen by a Summon or an ability "
			+ "of your opponent, if your opponent doesn't pay 《2》, Llednar cannot be "
			+ "broken this turn.";

	private static final String LLEDNAR_EFFECT =
			"if your opponent doesn't pay 《2》, Llednar cannot be broken this turn.";

	/**
	 * Runs Llednar's payoff with the opponent either declining to pay or paying, and hands the
	 * context back. {@code declines} false leaves the prevent-action Runnable uncalled, which is
	 * what a payment in full means to this primitive.
	 */
	private static GameContext runLlednar(CardData llednar, boolean declines) {
		GameContext ctx = mock(GameContext.class);
		if (declines)
			doAnswer(inv -> { ((Runnable) inv.getArgument(1)).run(); return null; })
					.when(ctx).opponentMayPayToPreventAction(eq(2), any());
		Consumer<GameContext> fn = ActionResolver.parse(LLEDNAR_EFFECT, llednar);
		assertNotNull(fn, "Llednar's payoff should parse");
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void llednarShieldsHimselfWhenTheOpponentWillNotPayTheTwo() {
		CardData llednar = makeForwardWithText("Llednar", "Fire", 2, 7000, "");
		GameContext ctx = runLlednar(llednar, true);

		verify(ctx).opponentMayPayToPreventAction(eq(2), any());
		verify(ctx).shieldSourceForward(llednar);
	}

	@Test
	void llednarGoesUnshieldedWhenTheOpponentPays() {
		// Paying in full is what buys the prevention, so the offer is made and nothing follows it.
		CardData llednar = makeForwardWithText("Llednar", "Fire", 2, 7000, "");
		GameContext ctx = runLlednar(llednar, false);

		verify(ctx).opponentMayPayToPreventAction(eq(2), any());
		verify(ctx, never()).shieldSourceForward(any());
	}

	@Test
	void aShieldSentenceNamingSomeOtherCardIsLeftUnread() {
		// The guard every self-naming clause in this engine carries: the shield lands on the
		// printing card, so a sentence naming a different one is not this ability and is declined
		// rather than shielding whatever Forward happens to be resolving.
		CardData llednar = makeForwardWithText("Llednar", "Fire", 2, 7000, "");
		assertNull(ActionResolver.parse(
				"if your opponent doesn't pay 《2》, Shantotto cannot be broken this turn.",
				llednar));
		assertNull(ActionResolver.parse(LLEDNAR_EFFECT, null),
				"and with no source there is nothing to check the name against");
	}

	@Test
	void llednarCarriesBothOfHisTriggersAndTheSamePayoffOnEach() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(LLEDNAR_4_024R_PRINTED);

		assertEquals(2, autos.size(), "the second sentence used to produce no ability at all");
		assertEquals(List.of("blocks or is blocked", "chosen by opponent's summon or ability"),
				autos.stream().map(AutoAbility::trigger).toList());
		for (AutoAbility fa : autos) {
			assertEquals("Llednar", fa.triggerCard());
			assertNotNull(ActionResolver.parse(fa.effectText(),
					makeForwardWithText("Llednar", "Fire", 2, 7000, "")),
					"both triggers share one payoff, and it reads the same on each");
		}
	}

	@Test
	void theSummonOnlySpellingDoesNotWidenToAbilities() {
		// 3-088L Delita and 26-066L Vincent name a Summon and nothing else. Reading their trigger
		// as the Summon-or-ability one would fire them on targeting they do not watch.
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"When Delita is chosen by a Summon of your opponent, deal 1 point of damage to "
				+ "your opponent.");

		assertEquals(1, autos.size());
		assertEquals("chosen by opponent's summon", autos.get(0).trigger());
	}

	@Test
	void thePossessiveSpellingOfTheSameTriggerStillReadsAsItDid() {
		// The arm added for the "of your opponent" word order must not have disturbed the one the
		// rest of the corpus writes.
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"When Emet-Selch is chosen by your opponent's Summon or ability, draw 1 card.");

		assertEquals(1, autos.size());
		assertEquals("chosen by opponent's summon or ability", autos.get(0).trigger());
	}

    // =========================================================================================

	// =========================================================================================
	// 2-136R Porom and 3-088L Delita: the two chosen-by watchers left over from Llednar's trigger
	//
	// Both had their trigger read for the first time by the "of your opponent" arm added for
	// Llednar, and both then sat with an effect the resolver could not run. They failed for
	// opposite reasons, and neither was really an effect-parsing gap.
	//
	// Porom's "you may return it to its owner's hand" is a pronoun with no antecedent in its own
	// sentence: "it" is whatever the opponent chose. Her subject is a disjunction — herself *or*
	// the Palom beside her — so the chosen card is not always the watcher, which is what the
	// chosen-by dispatch used to assume. It now says which chosen card satisfied the subject and
	// preloads that one, the way the enters-field and becomes-dull watchers already did. She is
	// also the first optional ability to take that inline path, so the offer had to be made there
	// or a "you may" would have been compulsory.
	//
	// Delita's first ability is the only printing whose chosen-by trigger names the card doing the
	// choosing rather than the kind of effect, because his payoff is "break that Character". Read
	// as the plain ability watcher it would have had nothing to break, so it is a trigger of its
	// own whose dispatch carries the acting card — the same shape 5-130R Tonberry's identical
	// payoff already used for searches. His second ability was a plain wording gap: the engine knew
	// "deal your opponent 1 point of damage" and not the same sentence with the recipient last.
	// =========================================================================================

	private static final String POROM_2_136R =
			"When Porom or the Card Name Palom you control is chosen by a Summon or an ability of "
			+ "your opponent, you may return it to its owner's hand.";

	private static final String DELITA_3_088L =
			"When Delita is chosen by an ability of a Character your opponent controls, break that "
			+ "Character.[[br]] When Delita is chosen by a Summon of your opponent, deal 1 point of "
			+ "damage to your opponent.";

	@Test
	void poromWatchesHerselfAndPalomAndTheReturnIsOptional() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(POROM_2_136R);

		assertEquals(1, autos.size());
		assertEquals("chosen by opponent's summon or ability", autos.get(0).trigger());
		assertTrue(autos.get(0).youMay(), "\"you may\" — declining is a legal answer");
		assertEquals("return it to its owner's hand.", autos.get(0).effectText());
	}

	@Test
	void poromBouncesTheCardThatWasChosenAndNotHerself() {
		// The point of the whole change: her subject is a disjunction, so "it" is Palom when Palom
		// is the one targeted. Run on P2's side, where the AI seat takes the optional effect without
		// a dialog this test cannot answer.
		MainWindow mw = new MainWindow();
		CardData porom = makeAutoAbilityForward("Porom", "Water", 5000, POROM_2_136R);
		CardData palom = makeForward("Palom", "Water", 1, 5000);
		placeP2Forward(mw, porom);
		placeP2Forward(mw, palom);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentSummonOrAbility(
				false, List.of(palom));

		assertFalse(mw.p2ForwardCards.contains(palom), "Palom was the chosen card, so Palom bounces");
		assertTrue(mw.p2ForwardCards.contains(porom), "Porom stays — she is not what was chosen");
	}

	@Test
	void poromBouncesHerselfWhenSheIsTheOneChosen() {
		MainWindow mw = new MainWindow();
		CardData porom = makeAutoAbilityForward("Porom", "Water", 5000, POROM_2_136R);
		CardData palom = makeForward("Palom", "Water", 1, 5000);
		placeP2Forward(mw, porom);
		placeP2Forward(mw, palom);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentSummonOrAbility(
				false, List.of(porom));

		assertFalse(mw.p2ForwardCards.contains(porom));
		assertTrue(mw.p2ForwardCards.contains(palom));
	}

	@Test
	void theBareReturnToHandNeverClaimsAChooseSentence() {
		// The arm admitting Porom's sentence is the Choose family's own followup wording, so the
		// anchors are what keep 92 other printings out of it. Asserted rather than assumed.
		assertTrue(ActionResolver.isTriggeredTargetAction("return it to its owner's hand."));
		assertFalse(ActionResolver.isTriggeredTargetAction(
				"choose 1 Forward. Return it to its owner's hand."),
				"a choose names its own target and must keep reaching the choose chain");
		assertEquals("ChooseCharacter", ActionResolver.matchedPatternName(
				"choose 1 Forward opponent controls. Return it to its owner's hand.", null));
	}

	@Test
	void delitaCarriesBothTriggersAndTheNarrowOneIsNotThePlainAbilityWatcher() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(DELITA_3_088L);

		assertEquals(2, autos.size(), "both sentences used to produce nothing at all");
		assertEquals(List.of("chosen by opponent's character ability", "chosen by opponent's summon"),
				autos.stream().map(AutoAbility::trigger).toList(),
				"the first names the card choosing, the second only the kind of effect");
	}

	@Test
	void delitaBreaksTheCharacterWhoseAbilityChoseHim() {
		MainWindow mw = new MainWindow();
		CardData delita = makeAutoAbilityForward("Delita", "Earth", 8000, DELITA_3_088L);
		CardData actor  = makeForward("Meddler", "Fire", 3, 7000);
		placeP1Forward(mw, delita);
		placeP2Forward(mw, actor);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentCharacterAbility(
				true, List.of(delita), actor, false);

		assertFalse(mw.p2ForwardCards.contains(actor), "\"that Character\" is the one that chose him");
		assertTrue(mw.p1ForwardCards.contains(delita), "and Delita is untouched");
	}

	@Test
	void delitaBreaksNothingWhenTheChooserIsNotOnTheField() {
		// "a Character your opponent controls" — an ability resolving from hand, from the Break
		// Zone or off a Summon leaves no Character on the board, and the trigger declines rather
		// than reaching for something else.
		MainWindow mw = new MainWindow();
		CardData delita  = makeAutoAbilityForward("Delita", "Earth", 8000, DELITA_3_088L);
		CardData bystander = makeForward("Bystander", "Fire", 3, 7000);
		placeP1Forward(mw, delita);
		placeP2Forward(mw, bystander);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentCharacterAbility(
				true, List.of(delita), makeForward("Off-board", "Fire", 2, 5000), false);

		assertTrue(mw.p2ForwardCards.contains(bystander), "nothing on the board is broken");
	}

	@Test
	void delitaPingsTheOpponentWhenASummonChoosesHim() {
		CardData delita = makeAutoAbilityForward("Delita", "Earth", 8000, DELITA_3_088L);
		GameContext ctx = mock(GameContext.class);

		Consumer<GameContext> fn = ActionResolver.parse("deal 1 point of damage to your opponent.", delita);
		assertNotNull(fn, "the recipient-last word order is Delita's alone in the corpus");
		fn.accept(ctx);

		verify(ctx).dealDamageToOpponent(1);
	}

	@Test
	void bothWordOrdersOfThePlayerDamageSentenceReadTheSameAmount() {
		GameContext first  = mock(GameContext.class);
		GameContext second = mock(GameContext.class);

		ActionResolver.parse("Deal your opponent 2 points of damage.", null).accept(first);
		ActionResolver.parse("Deal 2 points of damage to your opponent.", null).accept(second);

		verify(first).dealDamageToOpponent(2);
		verify(second).dealDamageToOpponent(2);
	}

    // =========================================================================================

	// =========================================================================================
	// 29-068L Titan (XVI): "choose up to 3 Forwards. They gain "At the beginning of your
	// opponent's Attack Phase, if you don't pay 《1》, break this Forward." until the end of the
	// turn."
	//
	// Almost all of this card was already built, and by three separate earlier efforts: the
	// quoted-ability grant that hands a chosen Forward a trigger for the turn, the
	// "beginning of your opponent's Attack Phase" trigger (Ardyn 8-068L) and its dispatch, and the
	// "if you don't pay 《1》, break this Forward" tax (Vayne 9-022L prints the same sentence under
	// an end-of-turn trigger). CardData's pass for that trigger even names this card, skipping the
	// wording where it appears inside quotes so the printing card does not claim its own grant.
	//
	// What stopped it was one word. The grant pattern read "it gains", and Titan chooses up to
	// three Forwards, so he prints "They gain" — leaving the whole followup unread and the ability
	// resolving as a choose that did nothing.
	//
	// The direction of the tax is worth stating, because it reads backwards at first: "you" in the
	// granted ability is the *holder's* controller, and "your opponent's Attack Phase" is therefore
	// Titan's controller's own. Priming in during Main Phase 1 and granting this to the opponent's
	// Forwards bills them before blockers matter, in the same turn the grant expires.
	// =========================================================================================

	private static final String TITAN_XVI_PRIMED_GRANT =
			"choose up to 3 Forwards. They gain \"At the beginning of your opponent's Attack Phase, "
			+ "if you don't pay 《1》, break this Forward.\" until the end of the turn.";

	private static final String TITAN_GRANTED_ABILITY =
			"At the beginning of your opponent's Attack Phase, if you don't pay 《1》, "
			+ "break this Forward.";

	private static final String TITAN_GRANTED_EFFECT =
			"if you don't pay 《1》, break this Forward.";

	@Test
	void titanHandsEveryChosenForwardTheQuotedAbility() {
		CardData titan = makeForwardWithText("Titan (XVI)", "Earth", 4, 8000, "");
		ForwardTarget a = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		ForwardTarget b = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(a, b));

		Consumer<GameContext> fn = ActionResolver.parse(TITAN_XVI_PRIMED_GRANT, titan);
		assertNotNull(fn, "the plural \"They gain\" is what used to leave this unread");
		fn.accept(ctx);

		verify(ctx).grantAutoAbilityUntilEndOfTurn(a, TITAN_GRANTED_ABILITY);
		verify(ctx).grantAutoAbilityUntilEndOfTurn(b, TITAN_GRANTED_ABILITY);
	}

	@Test
	void theGrantedTextIsATriggerTheEngineActuallyFires() {
		// The grant branch only claims a quotation that reads as an auto-ability, so this is the
		// condition under which Titan's followup is honoured rather than reported unhandled.
		List<AutoAbility> granted = CardData.parseAutoAbilities(TITAN_GRANTED_ABILITY);

		assertEquals(1, granted.size());
		assertEquals("beginning of opponent's attack phase", granted.get(0).trigger(),
				"the same trigger 8-068L Ardyn prints, and the one the Attack Phase dispatch fires");
		assertEquals(TITAN_GRANTED_EFFECT, granted.get(0).effectText());
	}

	@Test
	void theHolderPaysTheOneAndTheHolderIsWhatBreaks() {
		// "you" is the Forward carrying the grant, not Titan's controller — the ability resolves
		// from the holder's seat, so the bill and the break both land there.
		CardData holder = makeForward("Victim", "Fire", 3, 7000);
		GameContext ctx = mock(GameContext.class);
		doAnswer(inv -> { ((Runnable) inv.getArgument(3)).run(); return null; })
				.when(ctx).mayPayCostOrElse(eq(1), isNull(), eq(0), any());

		ActionResolver.parse(TITAN_GRANTED_EFFECT, holder).accept(ctx);

		verify(ctx).breakSourceCard(holder);
	}

	@Test
	void payingTheOneKeepsTheForward() {
		// Leaving the runnable uncalled is what a payment in full means to this primitive.
		CardData holder = makeForward("Victim", "Fire", 3, 7000);
		GameContext ctx = mock(GameContext.class);

		ActionResolver.parse(TITAN_GRANTED_EFFECT, holder).accept(ctx);

		verify(ctx).mayPayCostOrElse(eq(1), isNull(), eq(0), any());
		verify(ctx, never()).breakSourceCard(any());
	}

	@Test
	void titansGrantBreaksAnOpponentForwardThatCannotAffordTheTax() {
		// End to end on a real board: the grant is applied, and the Attack Phase dispatch finds it
		// through effectiveAutoAbilities exactly as it would a printed trigger. P2 has no CP on a
		// fresh board, so the tax goes unpaid.
		MainWindow mw = new MainWindow();
		CardData titan  = makeForwardWithText("Titan (XVI)", "Earth", 4, 8000, "");
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		placeP1Forward(mw, titan);
		placeP2Forward(mw, victim);

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse(TITAN_XVI_PRIMED_GRANT, titan).accept(ctx);

		// P1's Attack Phase is "your opponent's Attack Phase" from the grantee's side. The granted
		// trigger reaches the Stack like a printed one, which is the point — so it is drained here.
		fireAndResolve(mw, () ->
				mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfOppAttackPhase(true));

		assertFalse(mw.p2ForwardCards.contains(victim), "unpaid, so the granted ability breaks it");
		assertTrue(mw.p1ForwardCards.contains(titan), "Titan is not what the grant bills");
	}

	@Test
	void anUngrantedForwardIsUntouchedByTheAttackPhaseSweep() {
		// The grant is per chosen card, so a Forward that was not chosen carries no trigger at all.
		MainWindow mw = new MainWindow();
		CardData titan     = makeForwardWithText("Titan (XVI)", "Earth", 4, 8000, "");
		CardData chosen    = makeForward("Chosen", "Fire", 3, 7000);
		CardData bystander = makeForward("Bystander", "Fire", 3, 7000);
		placeP1Forward(mw, titan);
		placeP2Forward(mw, chosen);
		placeP2Forward(mw, bystander);

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse(TITAN_XVI_PRIMED_GRANT, titan).accept(ctx);

		fireAndResolve(mw, () ->
				mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfOppAttackPhase(true));

		assertFalse(mw.p2ForwardCards.contains(chosen));
		assertTrue(mw.p2ForwardCards.contains(bystander), "nothing was granted to it");
	}

	@Test
	void theSingularSpellingOfTheGrantStillReads() {
		// The widening must not have disturbed the printings this branch already served —
		// 27-104C Ninja's "It gains ... until the end of the turn."
		CardData ninja = makeForwardWithText("Ninja", "Wind", 3, 7000, "");
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));

		ActionResolver.parse("choose 1 Forward. It gains \"When this Forward deals damage to your "
				+ "opponent, draw 1 card.\" until the end of the turn.", ninja).accept(ctx);

		verify(ctx).grantAutoAbilityUntilEndOfTurn(t,
				"When this Forward deals damage to your opponent, draw 1 card.");
	}

    // =========================================================================================

	// =========================================================================================
	// 11-122H Mira and 16-107R Ezel: two searches whose filter is not in the text
	//
	// Both print a filter the sentence cannot supply, and both were unparsed because every search
	// pattern in the file reads its filter off the printed words.
	//
	// Mira takes her *card type* from the event: whichever Category FFCC Character just left her
	// field decides whether she fetches a Forward, a Backup or a Monster. That makes her the fourth
	// of the trigger-card family and the mirror of 4-137L Mira, who takes a name from the same
	// place and keeps her printed type. The two are the same character and the opposite parser.
	//
	// Ezel takes his *cost* from the payment record: the cards discarded from hand for CP to pay
	// for him, added up. The engine already counted those discards for 26-073C Dyne, but a count is
	// not a total — a discard is worth 2 CP whatever it cost, so Dyne's number and Ezel's move
	// independently and are recorded separately.
	// =========================================================================================

	private static final String MIRA_11_122H_PRINTED =
			"When a Category FFCC Character other than Mira you control is put from the field into "
			+ "the Break Zone, you may search for 1 Category FFCC Character of the same card type "
			+ "and add it to your hand. This effect will trigger only once per turn.";

	private static final String MIRA_EFFECT =
			"search for 1 Category FFCC Character of the same card type and add it to your hand";

	@Test
	void miraWatchesHerAlliesAndOnlyOncePerTurn() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(MIRA_11_122H_PRINTED);

		assertEquals(1, autos.size());
		assertEquals("put into break zone", autos.get(0).trigger());
		assertTrue(autos.get(0).youMay(), "\"you may\" — the search is an offer");
		assertTrue(autos.get(0).oncePerTurn(), "\"This effect will trigger only once per turn.\"");
	}

	@Test
	void miraKeepsHerPrintedCategoryAndTakesOnlyTheTypeFromTheEvent() {
		CardData mira = makeForwardWithText("Mira", "Water", 2, 5000, "");
		GameContext ctx = mock(GameContext.class);

		Consumer<GameContext> fn = ActionResolver.parse(MIRA_EFFECT, mira);
		assertNotNull(fn, "the same-card-type search should parse");
		fn.accept(ctx);

		verify(ctx).searchDeckMatchingTriggeringBrokenCardType("FFCC", "hand", 1);
	}

	/**
	 * Runs Mira's search on P2's side with {@code broken} standing as the card that left, and
	 * reports P2's hand afterwards. P2 so the AI picks without a dialog this test cannot answer.
	 */
	private static List<CardData> miraSearchWith(CardData broken, CardData... deck) {
		MainWindow mw = new MainWindow();
		for (CardData c : deck) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().addLast(c);
		}
		mw.gameState.getP2Hand().clear();
		mw.triggeringBrokenCard = broken;

		ActionResolver.parse(MIRA_EFFECT, makeForwardWithText("Mira", "Water", 2, 5000, ""))
				.accept(mw.buildGameContext(false));
		return mw.gameState.getP2Hand();
	}

	@Test
	void aBackupLeavingFetchesABackupAndNotTheForwardBesideIt() {
		CardData deckFwd = makeCategoryForward("FFCC Forward", "Water", "FFCC");
		CardData deckBkp = makeCategoryBackup("FFCC Backup", "Water", "FFCC");

		List<CardData> hand = miraSearchWith(
				makeCategoryBackup("Departed", "Water", "FFCC"), deckFwd, deckBkp);

		assertEquals(List.of(deckBkp), hand, "the same card type as what left");
	}

	@Test
	void aForwardLeavingFetchesAForward() {
		CardData deckFwd = makeCategoryForward("FFCC Forward", "Water", "FFCC");
		CardData deckBkp = makeCategoryBackup("FFCC Backup", "Water", "FFCC");

		List<CardData> hand = miraSearchWith(
				makeCategoryForward("Departed", "Water", "FFCC"), deckFwd, deckBkp);

		assertEquals(List.of(deckFwd), hand, "the mirror of the case above");
	}

	@Test
	void miraStillHonoursHerPrintedCategory() {
		// The type is inherited; the Category is not. A Forward of the wrong Category is no match
		// however well its type lines up.
		CardData wrongCategory = makeCategoryForward("XIV Forward", "Water", "XIV");

		assertTrue(miraSearchWith(makeCategoryForward("Departed", "Water", "FFCC"), wrongCategory)
				.isEmpty(), "right card type, wrong Category");
	}

	@Test
	void miraFindsNothingWhenNoDepartureIsResolving() {
		// The filter comes from the event, so with no event there is no search to run — declined
		// rather than widened to every card type.
		assertTrue(miraSearchWith(null, makeCategoryForward("FFCC Forward", "Water", "FFCC"))
				.isEmpty());
	}

	private static final String EZEL_16_107R =
			"search for 1 Forward of the same cost as the total cost of discarded cards to cast "
			+ "Ezel and add it to your hand.";

	@Test
	void ezelSearchesForAForwardCostingWhatHisDiscardsCost() {
		CardData ezel = makeCategoryBackup("Ezel", "Water", "FFTA");
		GameContext ctx = mock(GameContext.class);
		when(ctx.totalCostOfCardsDiscardedToCast(ezel)).thenReturn(5);

		Consumer<GameContext> fn = ActionResolver.parse(EZEL_16_107R, ezel);
		assertNotNull(fn, "the cost is read at resolution, not parsed out of the text");
		fn.accept(ctx);

		// costCmp null is an exact cost: "the same cost" is not a ceiling.
		verify(ctx).searchDeckForCard(true, false, false, false, 5, null, null, null, null, null,
				null, null, "hand", 1, false, null);
	}

	@Test
	void ezelSearchesForNothingWhenHeWasPaidForWithoutDiscarding() {
		// A total of 0 names a cost no Forward in the corpus has, so there is nothing to look for
		// and the picker is not opened over an empty pool.
		CardData ezel = makeCategoryBackup("Ezel", "Water", "FFTA");
		GameContext ctx = mock(GameContext.class);
		when(ctx.totalCostOfCardsDiscardedToCast(ezel)).thenReturn(0);

		ActionResolver.parse(EZEL_16_107R, ezel).accept(ctx);

		verify(ctx, never()).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(),
				anyBoolean(), anyInt(), any(), any(), any(), any(), any(), any(), any(), any(),
				anyInt(), anyBoolean(), any());
	}

	@Test
	void aDiscardCostSentenceNamingAnotherCardIsLeftUnread() {
		// The payment record is per-card, so a sentence naming a different printing is asking about
		// a cast this one did not make.
		CardData ezel = makeCategoryBackup("Ezel", "Water", "FFTA");
		assertNull(ActionResolver.parse(
				"search for 1 Forward of the same cost as the total cost of discarded cards to "
				+ "cast Shantotto and add it to your hand.", ezel));
	}

	@Test
	void theDiscardTotalBelongsToTheCardThatWasPaidFor() {
		// Identity, not name: nothing clears the payment record when a card reaches the field some
		// other way, so a second copy must not inherit what paid for the first.
		MainWindow mw = new MainWindow();
		CardData ezel = makeCategoryBackup("Ezel", "Water", "FFTA");
		CardData twin = makeCategoryBackup("Ezel", "Water", "FFTA");
		assertNotEquals(ezel, twin, "two copies of one printing are two cards");

		mw.lastCastPaymentCard = ezel;
		mw.lastCastPaymentDiscardTotalCost = 7;
		GameContext ctx = mw.buildGameContext(true);

		assertEquals(7, ctx.totalCostOfCardsDiscardedToCast(ezel));
		assertEquals(0, ctx.totalCostOfCardsDiscardedToCast(twin),
				"an Ezel that was not the one paid for is owed nothing");
		assertEquals(0, ctx.totalCostOfCardsDiscardedToCast(null));
	}

    // =========================================================================================

	// =========================================================================================
	// Kimahri 24-093R — handing yourself a field-wide damage shield for the turn
	//
	// "When Kimahri enters the field, Kimahri gains "If a Forward you control other than Kimahri
	// is dealt damage, reduce the damage by 2000 instead." until the end of the turn." beside a
	// printed field ability that says the same thing narrowed to Category X.
	//
	// The printed half already worked: FA_FIELD_DAMAGE_MODIFIER reads the category filter and the
	// "other than" exclusion, and DamageResolver walks it off the damaged card's own side. What
	// had no reader was the grant. grantedSelfFieldAbilityEffect knew every damage clause whose
	// subject is the carrier — "If [Self] is dealt damage …" — and this one's subject is the
	// Forwards around it, so the dispatcher returned null and the whole ability went unparsed.
	//
	// Granted verbatim rather than translated into a primitive, which is what makes the granted
	// copy and the printed one the same thing to every reader: the turn's unfiltered shield and
	// the standing Category X shield stack because DamageResolver finds two field abilities, not
	// because anything was taught to add them.
	// =========================================================================================

	private static final String KIMAHRI_24_093R_GRANT =
			"Kimahri gains \"If a Forward you control other than Kimahri is dealt damage, "
			+ "reduce the damage by 2000 instead.\" until the end of the turn.";

	private static final String KIMAHRI_24_093R_FIELD =
			"If a Category X Forward you control other than Kimahri is dealt damage, "
			+ "reduce the damage by 2000 instead.";

	@Test
	void kimahrisSelfGrantOfAFieldWideShieldIsRead() {
		CardData kimahri = makeForward("Kimahri", "Water", 4, 8000);
		assertEquals("GainsQuotedFieldAbilityUntilEot",
				ActionResolver.fullDescription(KIMAHRI_24_093R_GRANT, kimahri));
	}

	@Test
	void theGrantedShieldReducesDamageToTheOthersButNotToKimahri() {
		MainWindow mw = new MainWindow();
		CardData kimahri = makeForward("Kimahri", "Water", 4, 8000);
		CardData ally    = makeForward("Ally", "Water", 3, 7000);
		placeP1Forward(mw, kimahri);   // index 0
		placeP1Forward(mw, ally);      // index 1

		Consumer<GameContext> fn = ActionResolver.parse(KIMAHRI_24_093R_GRANT, kimahri);
		assertNotNull(fn, "Kimahri's self-grant should parse");
		fn.accept(mw.buildGameContext(true));

		assertEquals(3000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 5000, false, false),
				"the ally is a Forward you control other than Kimahri");
		assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false),
				"the clause excludes Kimahri himself");
	}

	@Test
	void theGrantedShieldDoesNotReachAcrossTheTable() {
		MainWindow mw = new MainWindow();
		CardData kimahri = makeForward("Kimahri", "Water", 4, 8000);
		placeP1Forward(mw, kimahri);
		mw.placeP2CardInForwardZone(makeForward("Opposing Ally", "Fire", 3, 7000));

		ActionResolver.parse(KIMAHRI_24_093R_GRANT, kimahri).accept(mw.buildGameContext(true));

		assertEquals(5000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false),
				"\"you control\" is Kimahri's side, and a protector is only read off the damaged card's own");
	}

	@Test
	void theGrantIsUnfilteredWhileThePrintedAbilityKeepsItsCategory() {
		// The two halves differ by exactly the Category X filter, which is the whole reason the
		// card grants itself a second copy. Stacked on a Category X Forward, dropped to the
		// printed one alone on anything else.
		MainWindow mw = new MainWindow();
		CardData kimahri = makeFieldAbilityCard("Kimahri", "Water", "Forward", KIMAHRI_24_093R_FIELD);
		CardData catX    = makeCategoryForward("Yuna", "Water", "X");
		CardData other   = makeCategoryForward("Vaan", "Wind", "XII");
		placeP1Forward(mw, kimahri);   // index 0
		placeP1Forward(mw, catX);      // index 1
		placeP1Forward(mw, other);     // index 2

		assertEquals(3000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 5000, false, false),
				"the printed half alone covers a Category X Forward");
		assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 2, 5000, false, false),
				"and passes over everything else");

		ActionResolver.parse(KIMAHRI_24_093R_GRANT, kimahri).accept(mw.buildGameContext(true));

		assertEquals(1000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 5000, false, false),
				"both shields are live field abilities now, so both apply");
		assertEquals(3000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 2, 5000, false, false),
				"the granted copy carries no category, which is what it was granted for");
	}

    // =========================================================================================

	// =========================================================================================
	// Chocobo 20-050C — the warden grant with its two ends swapped
	//
	// "When Chocobo enters the field, choose 1 Forward other than Job Chocobo or Card Name Chocobo
	// you control. As long as it is on the field, Chocobo gains +4000 power."
	//
	// Two separate things were wrong with it, and each was silent on its own.
	//
	// The followup is the mirror of Heretical Knight Garland 16-066R's standing grant — there the
	// source sustains the buff and the chosen Forward takes it, here the chosen Forward sustains
	// it and the source takes it. FOLLOWUP_GAINS_WHILE_NAMED_ON_FIELD is anchored on "As long as
	// <name>", so this sentence reached neither it nor anything else, and the choice resolved to
	// no effect at all.
	//
	// The exclusion is the other half. "other than Job Chocobo or Card Name Chocobo" arrives as
	// one phrase, and the selection layer compared it to a card name — which nothing is called —
	// so the clause excluded nobody and the choice offered the Chocobos it forbids. Read now the
	// same way meetsJobOrCardNameFilter reads the inclusion spelling of those words: as
	// alternatives, and only when every prong is qualified.
	// =========================================================================================

	private static final String CHOCOBO_20_050C_EFFECT =
			"choose 1 Forward other than Job Chocobo or Card Name Chocobo you control. "
			+ "As long as it is on the field, Chocobo gains +4000 power.";

	@Test
	void chocobosMirroredGrantIsNamedApartFromTheWardenGrant() {
		CardData chocobo = makeForward("Chocobo", "Wind", 2, 5000);
		assertEquals("ChooseCharacter / SourceGainsWhileChosenOnField",
				ActionResolver.fullDescription(CHOCOBO_20_050C_EFFECT, chocobo));
		assertEquals("ChooseCharacter / GainsWhileSourceOnField",
				ActionResolver.fullDescription(
						"choose 1 Forward other than Chocobo you control. As long as Chocobo is on "
						+ "the field, it gains +4000 power.", chocobo),
				"the sentence that names the source as the warden still reaches its own branch");
	}

	@Test
	void chocobosGrantIsDeclinedWhenTheClauseNamesAnotherCard() {
		// The power lands on the printing that resolved the trigger, so a sentence naming some
		// other card would be silently rewired to this one.
		CardData tifa = makeForward("Tifa", "Wind", 2, 4000);
		assertNotEquals("SourceGainsWhileChosenOnField",
				ActionResolver.matchedFollowupName(
						"As long as it is on the field, Chocobo gains +4000 power.", tifa));
	}

	@Test
	void chocoboTakesThePowerAndTheChosenForwardHoldsIt() {
		CardData chocobo = makeForward("Chocobo", "Wind", 2, 5000);
		ForwardTarget t = fwd(true, 1);

		Consumer<GameContext> fn = ActionResolver.parse(CHOCOBO_20_050C_EFFECT, chocobo);
		assertNotNull(fn, "Chocobo's standing grant should parse");
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
		fn.accept(ctx);

		verify(ctx).boostSourceWhileWardenOnField(chocobo, t, 4000,
				EnumSet.noneOf(CardData.Trait.class));
	}

	@Test
	void theBoostStandsUntilTheChosenForwardLeaves() {
		MainWindow mw = new MainWindow();
		CardData chocobo = makeForward("Chocobo", "Wind", 2, 5000);
		CardData ally    = makeForward("Ally", "Wind", 3, 7000);
		placeP1Forward(mw, chocobo);   // index 0
		placeP1Forward(mw, ally);      // index 1

		mw.buildGameContext(true).boostSourceWhileWardenOnField(
				chocobo, fwd(true, 1), 4000, EnumSet.noneOf(CardData.Trait.class));

		assertEquals(9000, mw.effectiveP1ForwardPower(0), "Chocobo holds the power, not the ally");
		assertEquals(7000, mw.effectiveP1ForwardPower(1));

		mw.breakP1Forward(1);
		assertEquals(5000, mw.effectiveP1ForwardPower(0),
				"the Forward that sustained it left, so the power goes with it");
	}

	@Test
	void chocoboLeavingDropsTheRecordToo() {
		MainWindow mw = new MainWindow();
		CardData chocobo = makeForward("Chocobo", "Wind", 2, 5000);
		CardData ally    = makeForward("Ally", "Wind", 3, 7000);
		placeP1Forward(mw, chocobo);
		placeP1Forward(mw, ally);

		mw.buildGameContext(true).boostSourceWhileWardenOnField(
				chocobo, fwd(true, 1), 4000, EnumSet.noneOf(CardData.Trait.class));
		mw.breakP1Forward(0);
		assertTrue(mw.wardenHeldGrants.isEmpty(),
				"the grantee took every granted thing with it, so nothing is left to withdraw");
	}

	@Test
	void theQualifiedExclusionKeepsBothKindsOfChocoboOutOfTheChoice() {
		MainWindow mw = new MainWindow();
		// Job Chocobo under another name, and a card named Chocobo with another Job — the split
		// the two prongs exist to cover.
		CardData strayChocobo = makeJobCategoryForward("Stray Chocobo", "Chocobo", "V");
		CardData namedChocobo = makeJobCategoryForward("Chocobo", "Standard Unit", "V");
		CardData eligible     = makeJobCategoryForward("Bartz", "Warrior", "V");

		assertTrue(mw.excludedByOtherThanClause(strayChocobo, "Job Chocobo or Card Name Chocobo"),
				"the Job prong covers it");
		assertTrue(mw.excludedByOtherThanClause(namedChocobo, "Job Chocobo or Card Name Chocobo"),
				"the Card Name prong covers it");
		assertFalse(mw.excludedByOtherThanClause(eligible, "Job Chocobo or Card Name Chocobo"),
				"neither prong does, so it is choosable");
	}

	@Test
	void anUnqualifiedExclusionIsStillReadAsAPlainCardName() {
		// Every other printing spells the clause as a bare name, and a name must not be re-read as
		// a Job — that would exclude the wrong cards rather than none, which is the worse failure.
		MainWindow mw = new MainWindow();
		CardData garland = makeJobCategoryForward("Heretical Knight Garland", "Knight", "I");
		CardData other   = makeJobCategoryForward("Garland", "Knight", "I");

		assertTrue(mw.excludedByOtherThanClause(garland, "Heretical Knight Garland"));
		assertFalse(mw.excludedByOtherThanClause(other, "Heretical Knight Garland"),
				"a different card of the same Job is not excluded by a name clause");
		assertFalse(mw.excludedByOtherThanClause(garland, null), "no clause excludes nobody");
	}

    // =========================================================================================

	// =========================================================================================
	// Samurai 29-006C — a former/latter recursion whose payoff asks what came back
	//
	// "choose 1 Fire Character in your Break Zone and up to 1 Forward opponent controls. Add the
	// former to your hand. If the card added to your hand is a Job Samurai or Card Name Samurai,
	// also deal the latter 3000 damage."
	//
	// The recursion is unconditional; only the damage is gated, and on a property of the card the
	// recursion just took. Nothing needs remembering across the effect — the former is read before
	// the move, because adding it to hand empties the Break Zone slot its target names.
	//
	// The generic former/latter split could not reach it. That split takes the last " and " before
	// "the latter", and this sentence has none, so it fell back to the first comma after "the
	// former" — the one in "…or Card Name Samurai, also deal…". The former half came out as "Add
	// it to your hand. If the card added to your hand is a Job Samurai or Card Name Samurai",
	// which is no action at all, so the parser declined and the whole sentence fell through to the
	// plain choose chain. That read the opening selection and dropped everything after it.
	// =========================================================================================

	private static final String SAMURAI_29_006C_EFFECT =
			"choose 1 Fire Character in your Break Zone and up to 1 Forward opponent controls. "
			+ "Add the former to your hand. If the card added to your hand is a Job Samurai or "
			+ "Card Name Samurai, also deal the latter 3000 damage.";

	@Test
	void samuraiIsReadAsAFormerLatterEffectByBothChains() {
		CardData samurai = makeForward("Samurai", "Fire", 4, 0);
		assertEquals("ChooseFormerLatter",
				ActionResolver.fullDescription(SAMURAI_29_006C_EFFECT, samurai));
		// parse() reaches tryParseChooseFormerLatter hundreds of lines before ChooseCharacter, so
		// a name chain still answering ChooseCharacter would be reporting code that did not run.
		assertEquals("ChooseFormerLatter",
				ActionResolver.matchedPatternName(SAMURAI_29_006C_EFFECT, samurai));
	}

	/** Resolves Samurai's effect with {@code added} coming back and one opposing Forward chosen. */
	private static GameContext resolveSamurai(CardData added, ForwardTarget latter) {
		Consumer<GameContext> fn = ActionResolver.parse(
				SAMURAI_29_006C_EFFECT, makeForward("Samurai", "Fire", 4, 0));
		assertNotNull(fn, "Samurai's former/latter effect should parse");
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharactersFromBreakZone(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE)));
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(latter == null ? List.of() : List.of(latter));
		when(ctx.p1BreakZoneCard(0)).thenReturn(added);
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void theJobProngPaysOffAndTheRecursionHappensEitherWay() {
		ForwardTarget latter = fwd(false, 0);
		GameContext ctx = resolveSamurai(makeJobCategoryForward("Ronin", "Samurai", "T"), latter);
		verify(ctx).addTargetToHand(new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE));
		verify(ctx).damageTarget(latter, 3000);
	}

	@Test
	void theCardNameProngPaysOffToo() {
		ForwardTarget latter = fwd(false, 0);
		GameContext ctx = resolveSamurai(makeJobCategoryForward("Samurai", "Standard Unit", "T"), latter);
		verify(ctx).damageTarget(latter, 3000);
	}

	@Test
	void aCardMatchingNeitherProngComesBackWithoutTheDamage() {
		ForwardTarget latter = fwd(false, 0);
		GameContext ctx = resolveSamurai(makeJobCategoryForward("Ramza", "Squire", "T"), latter);
		verify(ctx).addTargetToHand(new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE));
		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	@Test
	void theLatterIsUpToOneSoTheRecursionStandsAlone() {
		// "up to 1 Forward opponent controls" — an empty opposing board still gets the card back.
		GameContext ctx = resolveSamurai(makeJobCategoryForward("Ronin", "Samurai", "T"), null);
		verify(ctx).addTargetToHand(new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE));
		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	@Test
	void theCardIsReadBeforeTheMoveEmptiesItsSlot() {
		// The ordering is the thing under test, so it is asserted as an ordering. Adding the
		// former to hand empties the Break Zone slot its target names, and a condition asked
		// after the move would read whatever slid into that index, or nothing.
		ForwardTarget latter = fwd(false, 0);
		GameContext ctx = resolveSamurai(makeJobCategoryForward("Ronin", "Samurai", "T"), latter);
		InOrder order = inOrder(ctx);
		order.verify(ctx).p1BreakZoneCard(0);
		order.verify(ctx).addTargetToHand(new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE));
		order.verify(ctx).damageTarget(latter, 3000);
	}

    // =========================================================================================

	// =========================================================================================
	// Ramza 13-121R — you name the pair, your opponent says which half each one takes
	//
	// "When Ramza enters the field, choose 2 Forwards opponent controls. Your opponent puts one of
	// the chosen Forwards into the Break Zone and returns the other to its owner's hand."
	//
	// Two players decide, in the shape 13-110H Unei has: the controller's choose is an ordinary
	// choose and answers to the "cannot be chosen" shields, and what the opponent then does is a
	// select, so no shield and no chosen-by-opponent watcher narrows it.
	//
	// The followup had to be read whole and ahead of its neighbours. Both fates are spelled out in
	// one sentence, and the Break Zone and return-to-hand followups scan with find() for the very
	// words it is built out of — either would have taken its own half, applied that one fate to
	// both chosen Forwards, and dropped the opponent's decision without saying so. That is the
	// failure nobody is looking for: the card still does something, and it is strictly wrong.
	// =========================================================================================

	private static final String RAMZA_13_121R_EFFECT =
			"choose 2 Forwards opponent controls. Your opponent puts one of the chosen Forwards "
			+ "into the Break Zone and returns the other to its owner's hand.";

	@Test
	void ramzasSplitIsNamedRatherThanClaimedByEitherHalf() {
		CardData ramza = makeForward("Ramza", "Lightning", 7, 9000);
		assertEquals("ChooseCharacter / OpponentSplitsChosenBreakAndBounce",
				ActionResolver.fullDescription(RAMZA_13_121R_EFFECT, ramza));
	}

	@Test
	void bothChosenForwardsReachTheEngineTogether() {
		// The decision needs the pair; handing them over one at a time would be the bug the
		// anchored read exists to prevent.
		Consumer<GameContext> fn = ActionResolver.parse(
				RAMZA_13_121R_EFFECT, makeForward("Ramza", "Lightning", 7, 9000));
		assertNotNull(fn, "Ramza's split effect should parse");
		List<ForwardTarget> chosen = List.of(fwd(false, 0), fwd(false, 1));
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(chosen);
		fn.accept(ctx);

		verify(ctx).opponentSplitsChosenBreakAndReturnToHand(chosen);
		verify(ctx, never()).breakTarget(any());
		verify(ctx, never()).returnP2ForwardToHand(anyInt());
	}

	/** Seats {@code card} on P2's Forward row with its owner recorded, as a real game would. */
	private static void placeP2ForwardOwned(MainWindow mw, CardData card) {
		mw.gameState.getIdentity().put(card, false);
		mw.placeP2CardInForwardZone(card);
	}

	@Test
	void theOpponentBreaksTheCheaperAndKeepsTheDearer() {
		// The AI answers as the card's owner would: bounced is recoverable and broken is gone, so
		// what it can most afford to lose outright is the cheapest body it was offered.
		MainWindow mw = new MainWindow();
		CardData cheap = makeForward("Squire", "Lightning", 2, 3000);
		CardData dear  = makeForward("Holy Knight", "Lightning", 6, 9000);
		placeP2ForwardOwned(mw, cheap);   // P2 idx 0
		placeP2ForwardOwned(mw, dear);    // P2 idx 1

		mw.buildGameContext(true).opponentSplitsChosenBreakAndReturnToHand(
				List.of(fwd(false, 0), fwd(false, 1)));

		assertTrue(mw.gameState.getP2BreakZone().contains(cheap), "the cheaper one is broken");
		assertTrue(mw.gameState.getP2Hand().contains(dear), "the dearer one goes back to hand");
		assertTrue(mw.p2ForwardCards.isEmpty(), "and neither is left on the field");
	}

	@Test
	void theSurvivorIsRelocatedByIdentityAfterTheBreakShiftsTheRow() {
		// The break removes a Forward ahead of the other in the row, so the second target's index
		// is stale by the time it is used. Reading it back by identity is what keeps the right
		// card going to hand — with a third Forward present, an index-based second step would
		// bounce the bystander.
		MainWindow mw = new MainWindow();
		CardData cheap     = makeForward("Squire", "Lightning", 2, 3000);
		CardData dear      = makeForward("Holy Knight", "Lightning", 6, 9000);
		CardData bystander = makeForward("Bystander", "Lightning", 4, 8000);
		placeP2ForwardOwned(mw, cheap);       // P2 idx 0
		placeP2ForwardOwned(mw, dear);        // P2 idx 1
		placeP2ForwardOwned(mw, bystander);   // P2 idx 2

		mw.buildGameContext(true).opponentSplitsChosenBreakAndReturnToHand(
				List.of(fwd(false, 0), fwd(false, 1)));

		assertTrue(mw.gameState.getP2Hand().contains(dear), "the chosen survivor went to hand");
		assertFalse(mw.gameState.getP2Hand().contains(bystander),
				"the Forward that shifted into its slot was never chosen");
		assertEquals(List.of(bystander), mw.p2ForwardCards, "and is still on the field");
	}

	@Test
	void aLoneChosenForwardIsBrokenWithNothingLeftToBeTheOther() {
		// All the opponent's board could offer. The clauses are applied in printed order, which is
		// the only reading that does not require inventing a second card.
		MainWindow mw = new MainWindow();
		CardData only = makeForward("Squire", "Lightning", 2, 3000);
		placeP2ForwardOwned(mw, only);

		mw.buildGameContext(true).opponentSplitsChosenBreakAndReturnToHand(List.of(fwd(false, 0)));

		assertTrue(mw.gameState.getP2BreakZone().contains(only));
		assertTrue(mw.gameState.getP2Hand().isEmpty(), "nothing was left over to return");
	}

	@Test
	void anEmptySelectionDoesNothing() {
		MainWindow mw = new MainWindow();
		placeP2ForwardOwned(mw, makeForward("Squire", "Lightning", 2, 3000));

		mw.buildGameContext(true).opponentSplitsChosenBreakAndReturnToHand(List.of());

		assertEquals(1, mw.p2ForwardCards.size(), "an unchosen board is untouched");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

    // =========================================================================================

	// =========================================================================================
	// Arciela 18-128H — two thresholds measured against one reveal
	//
	// "At the beginning of the Attack Phase during each of your turns, you may reveal any number
	// of cards from your hand. When you reveal 3 or more Fire cards, choose 1 Forward. Deal it
	// 7000 damage. When you reveal 3 or more Water cards, draw 1 card. (If you reveal 3 or more
	// cards of each Element, both effects will be triggered.)"
	//
	// This was a fail-open, not a gap. The choose parser found "choose 1 Forward. Deal it 7000
	// damage." in the middle of the ability with find() and ran it unconditionally — no reveal,
	// no Fire count, and the draw dropped. 7000 damage every Attack Phase for free, which is
	// strictly stronger than the printed card and is exactly what nobody goes looking for.
	//
	// One reveal, not one per threshold. The card's own reminder text settles it, and the sharing
	// is why the arms are parsed together and declined together: an unread arm here is not a
	// sentence missed elsewhere but a payoff dropped from a price already paid.
	// =========================================================================================

	private static final String ARCIELA_18_128H_EFFECT =
			"you may reveal any number of cards from your hand. When you reveal 3 or more Fire "
			+ "cards, choose 1 Forward. Deal it 7000 damage. When you reveal 3 or more Water "
			+ "cards, draw 1 card. (If you reveal 3 or more cards of each Element, both effects "
			+ "will be triggered.)";

	@Test
	void arcielaIsNamedForTheWholeAbilityByBothChains() {
		assertEquals("RevealHandElementThresholds",
				ActionResolver.matchedPatternName(ARCIELA_18_128H_EFFECT, arciela()));
		assertEquals("RevealHandElementThresholds(3+ Fire: ChooseCharacter / Damage | 3+ Water: DrawCards)",
				ActionResolver.fullDescription(ARCIELA_18_128H_EFFECT, arciela()));
	}

	/** Resolves Arciela against a mock whose reveal answers {@code counts}. */
	private static GameContext resolveArciela(Map<String, Integer> counts) {
		Consumer<GameContext> fn = ActionResolver.parse(ARCIELA_18_128H_EFFECT, arciela());
		assertNotNull(fn, "Arciela's thresholds should parse");
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.revealAnyNumberFromHandElementCounts()).thenReturn(counts);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(fwd(false, 0)));
		resolvingPayoffsAtOnce(ctx);
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void revealingNothingBuysNeitherEffect() {
		// The regression guard. Before this parser the damage fired every Attack Phase with no
		// reveal behind it at all.
		GameContext ctx = resolveArciela(Map.of());
		verify(ctx).revealAnyNumberFromHandElementCounts();
		verify(ctx, never()).damageTarget(any(), anyInt());
		verify(ctx, never()).drawCards(anyInt());
	}

	@Test
	void shortOfTheThresholdIsStillNothing() {
		GameContext ctx = resolveArciela(Map.of("fire", 2, "water", 2));
		verify(ctx, never()).damageTarget(any(), anyInt());
		verify(ctx, never()).drawCards(anyInt());
	}

	@Test
	void threeFireCardsBuyTheDamageAlone() {
		GameContext ctx = resolveArciela(Map.of("fire", 3, "water", 1));
		verify(ctx).damageTarget(fwd(false, 0), 7000);
		verify(ctx, never()).drawCards(anyInt());
	}

	@Test
	void threeWaterCardsBuyTheDrawAlone() {
		GameContext ctx = resolveArciela(Map.of("fire", 1, "water", 3));
		verify(ctx).drawCards(1);
		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	@Test
	void bothThresholdsFireOffASingleReveal() {
		// The reminder text in parentheses is a rule, not a flourish: both effects trigger, and
		// the player is asked once. A second reveal would let the two arms disagree about what
		// was shown, and would charge a "you may" decision twice.
		GameContext ctx = resolveArciela(Map.of("fire", 4, "water", 3));
		verify(ctx).damageTarget(fwd(false, 0), 7000);
		verify(ctx).drawCards(1);
		verify(ctx, times(1)).revealAnyNumberFromHandElementCounts();
	}

	@Test
	void theArmsFireInPrintedOrder() {
		GameContext ctx = resolveArciela(Map.of("fire", 3, "water", 3));
		InOrder order = inOrder(ctx);
		order.verify(ctx).revealAnyNumberFromHandElementCounts();
		order.verify(ctx).damageTarget(fwd(false, 0), 7000);
		order.verify(ctx).drawCards(1);
	}

	@Test
	void anArmWithNoReadableEffectDeclinesTheWholeAbility() {
		// Fail closed, all arms or none: they share a reveal, so claiming the readable half would
		// run the reveal and then drop a payoff the player has already paid for.
		//
		// Asserted against this parser rather than against parse(), which is the honest contract.
		// Declining hands the text back to the chain, and ChooseCharacter downstream still finds
		// the Fire arm's choose in the middle of it — the very fail-open this parser exists to
		// beat, still live for a text this one turns down. Nothing in the corpus has that shape
		// today (both of Arciela's arms parse) and stopping it for good needs the chain to know a
		// text is spoken for, which is registry work, not a guard.
		String oneArmUnreadable =
				"you may reveal any number of cards from your hand. When you reveal 3 or more "
				+ "Fire cards, choose 1 Forward. Deal it 7000 damage. When you reveal 3 or more "
				+ "Water cards, do something this engine has never heard of.";
		assertNull(ActionResolverHand.tryParseRevealHandElementThresholds(oneArmUnreadable, arciela()),
				"an unreadable arm takes the whole ability with it");
		assertNotNull(ActionResolverHand.tryParseRevealHandElementThresholds(
				ARCIELA_18_128H_EFFECT, arciela()),
				"while the printed card, whose arms both parse, is claimed");
	}

	@Test
	void aMultiElementCardIsCountedUnderEachOfItsElements() {
		// How Arciela reaches both thresholds off a hand that is short of either on its own — and
		// she is Water/Fire herself, so her own printing is the case.
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 3; i++)
			mw.gameState.getP2Hand().add(makeForward("Dual " + i, "Water/Fire", 3, 5000));

		// P2's seat reveals its whole hand without a dialog, which is the headless path.
		Map<String, Integer> counts =
				mw.buildGameContext(false).revealAnyNumberFromHandElementCounts();

		assertEquals(3, counts.get("fire"), "three Water/Fire cards are three Fire cards");
		assertEquals(3, counts.get("water"), "and three Water cards at the same time");
	}

	@Test
	void anEmptyHandAnswersNothingRatherThanAskingForOne() {
		MainWindow mw = new MainWindow();
		assertTrue(mw.buildGameContext(false).revealAnyNumberFromHandElementCounts().isEmpty());
	}

    // =========================================================================================

	// =========================================================================================
	// Thief 8-052C — the random sibling of Don Corneo's reveal
	//
	// "When Thief enters the field, name 1 Element. Your opponent randomly reveals 2 cards from
	// his/her hand. Select 1 card of the same Element as named among them. Your opponent discards
	// this card."
	//
	// Don Corneo 14-035C 's machinery was most of it: the opponent reveals, the ability user picks
	// one of the revealed, that card is discarded, and the whole exchange is already wire-synced.
	// Two things are different. The reveal is random rather than the opponent's choice — so a
	// well-played hand cannot hide behind its worst cards, and the risk sits with the ability user
	// instead, who names the Element before anything is shown. And the selection is filtered to
	// that Element.
	//
	// The subtlety is in the rolls. RandomPicks.roll answers against a pool that shrinks by one
	// per roll, which is the convention its existing callers rely on because they remove each pick
	// as they take it. Nothing is removed here until the discard, so the rolls have to be walked
	// back into absolute hand indices. Taken as-is, two "different" reveals can be the same card.
	// =========================================================================================

	private static final String THIEF_8_052C_EFFECT =
			"name 1 Element. Your opponent randomly reveals 2 cards from his/her hand. "
			+ "Select 1 card of the same Element as named among them. "
			+ "Your opponent discards this card.";

	@Test
	void thiefIsReadAsOneExchangeRatherThanAsItsMiddleSentence() {
		CardData thief = makeForward("Thief", "Wind", 4, 0);
		assertEquals("NameElementOppRandomRevealDiscard",
				ActionResolver.matchedPatternName(THIEF_8_052C_EFFECT, thief));
		assertEquals("Name 1 Element; opponent randomly reveals cards and discards a named one",
				ActionResolver.fullDescription(THIEF_8_052C_EFFECT, thief));
	}

	@Test
	void donCorneoStillReadsAsHimself() {
		// His text also has a reveal sentence, and the new parser sits ahead of his in all three
		// chains. It must not have taken him with it.
		assertEquals("OpponentRevealNSelectOneDiscard", ActionResolver.matchedPatternName(
				"your opponent reveals 3 cards from their hand. Select 1 card among them. "
				+ "Your opponent discards this card.", null));
	}

	@Test
	void theNamedElementIsChosenBeforeAnythingIsRevealed() {
		Consumer<GameContext> fn = ActionResolver.parse(
				THIEF_8_052C_EFFECT, makeForward("Thief", "Wind", 4, 0));
		assertNotNull(fn, "Thief's exchange should parse");
		GameContext ctx = mock(GameContext.class);
		when(ctx.selectElement(any())).thenReturn("Wind");
		fn.accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).selectElement(any());
		order.verify(ctx).opponentRandomRevealsSelectElementDiscard(2, "Wind");
	}

	@Test
	void namingNothingRevealsNothing() {
		// Cancelling must not fall back to some default Element: the reveal it would trigger
		// cannot be taken back, and the guess would be this code's rather than the player's.
		Consumer<GameContext> fn = ActionResolver.parse(
				THIEF_8_052C_EFFECT, makeForward("Thief", "Wind", 4, 0));
		GameContext ctx = mock(GameContext.class);
		when(ctx.selectElement(any())).thenReturn(null);
		fn.accept(ctx);
		verify(ctx, never()).opponentRandomRevealsSelectElementDiscard(anyInt(), any());
	}

	/** A board where P2 holds Thief's ability and P1's hand is {@code hand}. */
	private static MainWindow thiefBoard(CardData... hand) {
		MainWindow mw = new MainWindow();
		for (CardData c : hand) {
			mw.gameState.getIdentity().put(c, true);
			mw.gameState.getP1Hand().add(c);
		}
		return mw;
	}

	@Test
	void everyCardIsRevealedWhenTheHandIsNoBiggerThanTheReveal() {
		// The index-conversion guard, and the reason it is run repeatedly: with a two-card hand
		// and a two-card reveal, both cards are revealed on every possible roll, so the Wind card
		// is always the one discarded. Reading the rolls as absolute indices instead makes the
		// second reveal collide with the first about half the time, which shows up here as the
		// Wind card surviving — but only on some runs, so one trial would let it through.
		for (int trial = 0; trial < 25; trial++) {
			CardData plain = makeForward("Ice Card", "Ice", 1, 1000);
			CardData windy = makeForward("Wind Card", "Wind", 3, 7000);
			MainWindow mw = thiefBoard(plain, windy);   // Wind sits at index 1

			mw.buildGameContext(false).opponentRandomRevealsSelectElementDiscard(2, "Wind");

			assertTrue(mw.gameState.getP1BreakZone().contains(windy),
					"trial " + trial + ": both cards are revealed, so the Wind one is takeable");
			assertTrue(mw.gameState.getP1Hand().contains(plain), "the Ice card is not Wind");
		}
	}

	@Test
	void nothingIsDiscardedWhenNoRevealedCardMatches() {
		CardData a = makeForward("Ice Card", "Ice", 1, 1000);
		CardData b = makeForward("Fire Card", "Fire", 3, 7000);
		MainWindow mw = thiefBoard(a, b);

		mw.buildGameContext(false).opponentRandomRevealsSelectElementDiscard(2, "Wind");

		assertTrue(mw.gameState.getP1BreakZone().isEmpty(),
				"the reveal happened, but nothing shown was Wind");
		assertEquals(2, mw.gameState.getP1Hand().size());
	}

	@Test
	void aMultiElementCardAnswersToEitherOfItsElements() {
		for (String named : new String[] { "Wind", "Water" }) {
			CardData dual  = makeForward("Dual Card", "Wind/Water", 3, 7000);
			CardData plain = makeForward("Ice Card", "Ice", 1, 1000);
			MainWindow mw = thiefBoard(plain, dual);

			mw.buildGameContext(false).opponentRandomRevealsSelectElementDiscard(2, named);

			assertTrue(mw.gameState.getP1BreakZone().contains(dual),
					"a Wind/Water card is a " + named + " card");
		}
	}

	@Test
	void anEmptyOpponentHandRevealsAndDiscardsNothing() {
		MainWindow mw = thiefBoard();
		mw.buildGameContext(false).opponentRandomRevealsSelectElementDiscard(2, "Wind");
		assertTrue(mw.gameState.getP1BreakZone().isEmpty());
	}

	@Test
	void anUnnamedElementIsDeclinedByThePrimitiveToo() {
		// The parser already refuses to call with a blank Element; the primitive does not rely on
		// that, because a reveal is not something to perform on the strength of a caller's promise.
		CardData windy = makeForward("Wind Card", "Wind", 3, 7000);
		MainWindow mw = thiefBoard(windy);

		mw.buildGameContext(false).opponentRandomRevealsSelectElementDiscard(2, null);
		mw.buildGameContext(false).opponentRandomRevealsSelectElementDiscard(2, "  ");

		assertTrue(mw.gameState.getP1Hand().contains(windy), "nothing was revealed or taken");
	}

    // =========================================================================================

	// =========================================================================================
	// Man in Black 21-092R — a grant behind a toll, and the toll three cards were not charging
	//
	// "choose up to 2 Forwards opponent controls. If your opponent doesn't pay 《3》, they gain
	// "This Forward cannot attack or block." until the end of the turn."
	//
	// The pay-or-else gate branch was already here for Arkasodara 20-064C, and it only claims a
	// followup whose inner action parseTargetAction can read. Man in Black's inner action is a
	// quoted grant with a *plural* verb — "they gain" — which nothing in that vocabulary knew, so
	// the gate declined and the whole followup fell through unread.
	//
	// The fix is deliberately not "teach FOLLOWUP_CANNOT_ATTACK_OR_BLOCK the plural verb". Its
	// own javadoc warns against exactly that, and it is right: both of that pattern's readers
	// scan the unsplit followup with find(), so the widening would let them lift the grant off
	// the tail of this sentence and apply it however the toll went. The new pattern is anchored
	// and reached only through parseTargetAction, which sees the effect clause already cut away
	// from its gate.
	//
	// Wiring it turned up worse. parseTargetAction did not know "deal it N damage" either, so
	// every card in this family whose inner action was damage had its gate decline and a find()
	// damage branch run the damage *unconditionally*: Hugo 24-064R and both of Titan (XVI)
	// 24-058R's abilities dealt their 8000/9000 with no chance to pay. They were named
	// "ChooseCharacter / Damage" throughout, which reads exactly like a card that does that.
	// =========================================================================================

	private static final String MAN_IN_BLACK_21_092R_EFFECT =
			"choose up to 2 Forwards opponent controls. If your opponent doesn't pay 《3》, "
			+ "they gain \"This Forward cannot attack or block.\" until the end of the turn.";
	private static final String HUGO_24_064R_EFFECT =
			"choose 1 Forward opponent controls. If your opponent doesn't pay 《2》, "
			+ "deal it 8000 damage.";
	private static final String ARKASODARA_20_064C_EFFECT =
			"choose 1 dull Forward. If your opponent doesn't pay 《3》, break it.";

	@Test
	void thePayOrElseGateIsNamedAsAGateRatherThanAsItsAction() {
		assertEquals("ChooseCharacter / IfOpponentNotPay(3: CannotAttackOrBlock)",
				ActionResolver.fullDescription(MAN_IN_BLACK_21_092R_EFFECT, null));
		assertEquals("ChooseCharacter / IfOpponentNotPay(2: Damage)",
				ActionResolver.fullDescription(HUGO_24_064R_EFFECT, null),
				"\"Damage\" alone described something Hugo does unconditionally");
		assertEquals("ChooseCharacter / IfOpponentNotPay(3: Break)",
				ActionResolver.fullDescription(ARKASODARA_20_064C_EFFECT, null));
	}

	/** Resolves a pay-or-else choose against a mock that selects {@code chosen}. */
	private static GameContext resolvePayOrElse(String effect, List<ForwardTarget> chosen) {
		Consumer<GameContext> fn = ActionResolver.parse(effect, null);
		assertNotNull(fn, "the pay-or-else effect should parse");
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(chosen);
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void manInBlackOffersTheTollRatherThanGrantingOutright() {
		GameContext ctx = resolvePayOrElse(MAN_IN_BLACK_21_092R_EFFECT,
				List.of(fwd(false, 0), fwd(false, 1)));
		verify(ctx).opponentMayPayToPreventAction(eq(3), any());
		// The grant is inside the callback, so nothing is applied until the toll goes unpaid.
		verify(ctx, never()).setP2ForwardCannotAttack(anyInt());
		verify(ctx, never()).setP2ForwardCannotBlock(anyInt());
	}

	@Test
	void theUnpaidTollLocksEveryChosenForward() {
		Consumer<GameContext> fn = ActionResolver.parse(MAN_IN_BLACK_21_092R_EFFECT, null);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(fwd(false, 0), fwd(false, 1)));
		// Declining to pay runs the callback, which is what "doesn't pay" means.
		doAnswer(inv -> { ((Runnable) inv.getArgument(1)).run(); return null; })
				.when(ctx).opponentMayPayToPreventAction(anyInt(), any());
		fn.accept(ctx);

		verify(ctx).setP2ForwardCannotAttack(0);
		verify(ctx).setP2ForwardCannotBlock(0);
		verify(ctx).setP2ForwardCannotAttack(1);
		verify(ctx).setP2ForwardCannotBlock(1);
	}

	@Test
	void hugosDamageNoLongerEscapesItsToll() {
		// The regression guard for the family. Before "deal it N damage" was in
		// parseTargetAction's vocabulary, the gate declined and the damage ran outright.
		GameContext ctx = resolvePayOrElse(HUGO_24_064R_EFFECT, List.of(fwd(false, 0)));
		verify(ctx).opponentMayPayToPreventAction(eq(2), any());
		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	@Test
	void theUnpaidTollDealsHugosDamage() {
		Consumer<GameContext> fn = ActionResolver.parse(HUGO_24_064R_EFFECT, null);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(fwd(false, 0)));
		doAnswer(inv -> { ((Runnable) inv.getArgument(1)).run(); return null; })
				.when(ctx).opponentMayPayToPreventAction(anyInt(), any());
		fn.accept(ctx);

		verify(ctx).damageTarget(fwd(false, 0), 8000);
	}

	@Test
	void theSingularQuotedLockStillReadsThroughItsOwnPattern() {
		// The find()-based pattern must not have learned the plural verb — that is the widening
		// its javadoc warns about, and it would let the grant be lifted off Man in Black's tail.
		assertFalse(ActionResolverPatterns.FOLLOWUP_CANNOT_ATTACK_OR_BLOCK
						.matcher(MAN_IN_BLACK_21_092R_EFFECT).find(),
				"the unsplit sentence must stay invisible to the find() reader");
		assertTrue(ActionResolverPatterns.FOLLOWUP_CANNOT_ATTACK_OR_BLOCK
						.matcher("it gains \"This Forward cannot attack or block.\" until the end of the turn.").find(),
				"while the singular printing it was written for still matches");
	}

    // =========================================================================================

	// =========================================================================================
	// The Demon 20-007L — three options, two of them quietly burning the whole board
	//
	// "select 1 of the 3 following actions.
	//   "Choose 1 Forward. Remove all the cards in your opponent's Break Zone from the game.
	//    Deal it 1000 damage for each card removed by this effect."
	//   "Name 1 Element. Deal 7000 damage to all Forwards of the named Element."
	//   "Name 1 Job. Deal 8000 damage to all Forwards with the named Job.""
	//
	// Option 1 was a benign gap — it chose a Forward and logged both of its sentences as
	// unimplemented. Options 2 and 3 were not. DEAL_DAMAGE_TO_FORWARDS carries only *exclusive*
	// filters ("other than Job Y") and scans with find(), so it took the prefix "Deal N damage to
	// all Forwards" and swept every Forward on both boards with the qualifier dropped.
	//
	// Option 3 is the one worth remembering: it was named "NameJob + DealDamageToForwards" in the
	// report the entire time it was doing that. tryParseIndependentSentences split it in two, and
	// both halves parse on their own — the naming really does just name, and the sweep really
	// does sweep. A name on each half, a name on the whole, and the wrong board state.
	// =========================================================================================

	private static final String DEMON_OPTION_RFG =
			"Choose 1 Forward. Remove all the cards in your opponent's Break Zone from the game. "
			+ "Deal it 1000 damage for each card removed by this effect.";
	private static final String DEMON_OPTION_ELEMENT =
			"Name 1 Element. Deal 7000 damage to all Forwards of the named Element.";
	private static final String DEMON_OPTION_JOB =
			"Name 1 Job. Deal 8000 damage to all Forwards with the named Job.";

	@Test
	void allThreeOfTheDemonsOptionsAreRead() {
		CardData demon = makeForward("The Demon", "Fire", 7, 9000);
		assertEquals("ChooseCharacter / RfgOppBzDamagePerCardRemoved",
				ActionResolver.fullDescription(DEMON_OPTION_RFG, demon));
		assertEquals("NameJobOrElementThenDamageMatching",
				ActionResolver.fullDescription(DEMON_OPTION_ELEMENT, demon));
		assertEquals("NameJobOrElementThenDamageMatching",
				ActionResolver.fullDescription(DEMON_OPTION_JOB, demon),
				"and the Job option is no longer named for the unfiltered sweep it was running");
	}

	/** Resolves a named-Job/Element sweep over a fixed board, returning the mock it ran against. */
	private static GameContext resolveDemonSweep(String text, String named, boolean job,
			List<CardData> p1, List<CardData> p2) {
		Consumer<GameContext> fn = ActionResolver.parse(text, makeForward("The Demon", "Fire", 7, 9000));
		assertNotNull(fn, "the named sweep should parse");
		GameContext ctx = mock(GameContext.class);
		stubPrintedJobAndElement(ctx);
		if (job) when(ctx.selectJobNamedAgainstOpponent()).thenReturn(named);
		else     when(ctx.selectElement(any())).thenReturn(named);
		when(ctx.p1ForwardCount()).thenReturn(p1.size());
		when(ctx.p2ForwardCount()).thenReturn(p2.size());
		for (int i = 0; i < p1.size(); i++) when(ctx.p1Forward(i)).thenReturn(p1.get(i));
		for (int i = 0; i < p2.size(); i++) when(ctx.p2Forward(i)).thenReturn(p2.get(i));
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void theElementOptionBurnsOnlyTheNamedElement() {
		List<CardData> mine = List.of(makeForward("Ice One", "Ice", 3, 7000),
				makeForward("Fire One", "Fire", 3, 7000));
		List<CardData> theirs = List.of(makeForward("Ice Two", "Ice", 4, 8000));
		GameContext ctx = resolveDemonSweep(DEMON_OPTION_ELEMENT, "Ice", false, mine, theirs);

		verify(ctx).damageP1Forward(0, 7000);
		verify(ctx).damageP2Forward(0, 7000);
		verify(ctx, never()).damageP1Forward(eq(1), anyInt());
	}

	@Test
	void theJobOptionBurnsOnlyTheNamedJob() {
		List<CardData> mine = List.of(makeJobCategoryForward("Knightly", "Knight", "I"),
				makeJobCategoryForward("Maged", "Mage", "I"));
		GameContext ctx = resolveDemonSweep(DEMON_OPTION_JOB, "Knight", true, mine, List.of());

		verify(ctx).damageP1Forward(0, 8000);
		verify(ctx, never()).damageP1Forward(eq(1), anyInt());
	}

	@Test
	void theSweepNoLongerBurnsForwardsTheQualifierExcludes() {
		// The regression guard for both options. Before this, every Forward on both boards took
		// the damage regardless of Job or Element.
		List<CardData> mine = List.of(makeForward("Wind One", "Wind", 3, 7000));
		List<CardData> theirs = List.of(makeForward("Earth One", "Earth", 3, 7000));
		GameContext ctx = resolveDemonSweep(DEMON_OPTION_ELEMENT, "Fire", false, mine, theirs);

		verify(ctx, never()).damageP1Forward(anyInt(), anyInt());
		verify(ctx, never()).damageP2Forward(anyInt(), anyInt());
	}

	@Test
	void aMultiElementForwardAnswersToEitherHalf() {
		List<CardData> mine = List.of(makeForward("Dual", "Fire/Ice", 3, 7000));
		verify(resolveDemonSweep(DEMON_OPTION_ELEMENT, "Ice", false, mine, List.of()))
				.damageP1Forward(0, 7000);
	}

	// --- Effective Job and Element ---------------------------------------------------------
	//
	// The filters above ask the context what a card's Job and Element are *now*, not what the
	// CardData prints. Nothing in the golden file or either report can see the difference — the
	// sweep parses, names and describes identically either way, and only the set of Forwards it
	// burns moves — so these are the only tests that hold the conversion in place.
	//
	// The mock supplies the board plumbing and the naming; the two accessors are wired to a real
	// MainWindow carrying the mutation, which is the part that cannot be faked. Mutations are
	// applied to the instance on the field: MainWindow.jobsLostCards is identity-keyed and
	// CardData is a record, so an equal copy would miss.

	/** Resolves a named sweep over {@code p1}, answering Job/Element questions from {@code mw}. */
	private static GameContext resolveSweepAgainstBoard(MainWindow mw, String text, String named,
			boolean job, List<CardData> p1) {
		GameContext live = mw.buildGameContext(true);
		Consumer<GameContext> fn = ActionResolver.parse(text, makeForward("The Demon", "Fire", 7, 9000));
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		when(ctx.effectiveHasElement(any(), any())).thenAnswer(inv ->
				live.effectiveHasElement(inv.getArgument(0), inv.getArgument(1)));
		when(ctx.effectiveHasJob(any(), any())).thenAnswer(inv ->
				live.effectiveHasJob(inv.getArgument(0), inv.getArgument(1)));
		if (job) when(ctx.selectJobNamedAgainstOpponent()).thenReturn(named);
		else     when(ctx.selectElement(any())).thenReturn(named);
		when(ctx.p1ForwardCount()).thenReturn(p1.size());
		when(ctx.p2ForwardCount()).thenReturn(0);
		for (int i = 0; i < p1.size(); i++) when(ctx.p1Forward(i)).thenReturn(p1.get(i));
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void theElementSweepCatchesAForwardThatBecameTheNamedElement() {
		MainWindow mw = new MainWindow();
		CardData windling = makeForward("Windling", "Wind", 3, 7000);
		placeP1Forward(mw, windling);
		CardData onField = mw.p1ForwardCards.get(0);
		mw.elementOverrideMap.put(onField, "Fire");

		verify(resolveSweepAgainstBoard(mw, DEMON_OPTION_ELEMENT, "Fire", false, List.of(onField)))
				.damageP1Forward(0, 7000);
	}

	@Test
	void thatSameForwardIsSparedWithoutTheOverride() {
		// The control for the test above: printed Wind, nothing standing on it, Fire named.
		MainWindow mw = new MainWindow();
		CardData windling = makeForward("Windling", "Wind", 3, 7000);
		placeP1Forward(mw, windling);

		verify(resolveSweepAgainstBoard(mw, DEMON_OPTION_ELEMENT, "Fire", false,
				List.of(mw.p1ForwardCards.get(0))), never()).damageP1Forward(anyInt(), anyInt());
	}

	@Test
	void anOverriddenForwardNoLongerAnswersToItsPrintedElement() {
		// "Becomes" replaces: a Wind Forward whose Element becomes Fire is Fire, not Wind and Fire,
		// so naming Wind misses it. "Gains" is the additive wording, and it has its own record
		// (MainWindow.tempGainedElements, 2-087R Hashmal). Asserted so the reader's contract is
		// written down somewhere a change to it would trip.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Windling", "Wind", 3, 7000));
		CardData onField = mw.p1ForwardCards.get(0);
		mw.elementOverrideMap.put(onField, "Fire");

		verify(resolveSweepAgainstBoard(mw, DEMON_OPTION_ELEMENT, "Wind", false, List.of(onField)), never())
				.damageP1Forward(anyInt(), anyInt());
	}

	@Test
	void theJobSweepPassesOverAForwardWhoseJobsWereStripped() {
		// Exdeath 3-100L. A card with no Job satisfies no Job filter, so naming its printed Job
		// must now miss it — the one case where the effective answer is strictly narrower.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeJobCategoryForward("Knightly", "Knight", "I"));
		CardData onField = mw.p1ForwardCards.get(0);
		mw.jobsLostCards.add(onField);

		verify(resolveSweepAgainstBoard(mw, DEMON_OPTION_JOB, "Knight", true, List.of(onField)),
				never()).damageP1Forward(anyInt(), anyInt());
	}

	@Test
	void theJobSweepCatchesAForwardGrantedThatJob() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeJobCategoryForward("Maged", "Mage", "I"));
		CardData onField = mw.p1ForwardCards.get(0);
		mw.permanentExtraJobMap.put(onField, "Knight");

		verify(resolveSweepAgainstBoard(mw, DEMON_OPTION_JOB, "Knight", true, List.of(onField)))
				.damageP1Forward(0, 8000);
	}

	@Test
	void theOtherThanJobExclusionSparesAForwardGrantedThatJob() {
		// The oldest of the converted filters, and the one most printings use.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeJobCategoryForward("Maged", "Mage", "I"));
		CardData onField = mw.p1ForwardCards.get(0);
		mw.permanentExtraJobMap.put(onField, "Knight");
		GameContext live = mw.buildGameContext(true);

		Consumer<GameContext> fn = ActionResolver.parse(
				"Deal 5000 damage to all Forwards other than Job Knight.", null);
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		when(ctx.effectiveHasJob(any(), any())).thenAnswer(inv ->
				live.effectiveHasJob(inv.getArgument(0), inv.getArgument(1)));
		when(ctx.p1ForwardCount()).thenReturn(1);
		when(ctx.p2ForwardCount()).thenReturn(0);
		when(ctx.p1Forward(0)).thenReturn(onField);
		when(ctx.p1ForwardState(0)).thenReturn(CardState.ACTIVE);
		fn.accept(ctx);

		verify(ctx, never()).damageP1Forward(anyInt(), anyInt());
	}

	@Test
	void namingNothingDealsNoDamage() {
		GameContext ctx = resolveDemonSweep(DEMON_OPTION_ELEMENT, null, false,
				List.of(makeForward("Fire One", "Fire", 3, 7000)), List.of());
		verify(ctx, never()).damageP1Forward(anyInt(), anyInt());
	}

	@Test
	void aSentenceThatNamesOneThingAndFiltersOnTheOtherIsDeclined() {
		// Not something to guess at. Asserted against this parser rather than against parse(),
		// which is the honest contract: declining hands the text back to the chain, where the
		// sentence splitter still takes it and runs the unfiltered sweep. No printing has this
		// shape, and closing it for good needs the chain to know a text is spoken for.
		assertNull(ActionResolverDamage.tryParseNameJobOrElementThenDamageMatching(
				"Name 1 Job. Deal 8000 damage to all Forwards of the named Element."));
		assertNotNull(ActionResolverDamage.tryParseNameJobOrElementThenDamageMatching(DEMON_OPTION_JOB),
				"while the printed pairing is claimed");
	}

	@Test
	void theUnqualifiedSweepStillReadsAsItself() {
		// The sibling that really does hit everything must be untouched by the guard in front of it.
		assertEquals("DealDamageToForwards",
				ActionResolver.matchedPatternName("Deal 9000 damage to all Forwards.", null));
	}

	@Test
	void theRemovalScalesTheDamageAndHappensEvenWithNoTarget() {
		ForwardTarget victim = fwd(false, 0);
		Consumer<GameContext> fn = ActionResolver.parse(DEMON_OPTION_RFG, null);
		assertNotNull(fn, "the removal option should parse");
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(victim));
		when(ctx.removeAllOpponentBzFromGame()).thenReturn(6);
		fn.accept(ctx);

		verify(ctx).removeAllOpponentBzFromGame();
		verify(ctx).damageTarget(victim, 6000);
	}

	@Test
	void anEmptyOpponentBreakZoneDealsNoDamageButStillEmptiesIt() {
		ForwardTarget victim = fwd(false, 0);
		Consumer<GameContext> fn = ActionResolver.parse(DEMON_OPTION_RFG, null);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(victim));
		when(ctx.removeAllOpponentBzFromGame()).thenReturn(0);
		fn.accept(ctx);

		verify(ctx).removeAllOpponentBzFromGame();
		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	@Test
	void theRemovalOptionDoesNotRunItsDamageSentenceTwice() {
		// The branch reads both sentences, so the split's second half must not also resolve as a
		// secondary — it would be a second helping of the same damage.
		ForwardTarget victim = fwd(false, 0);
		Consumer<GameContext> fn = ActionResolver.parse(DEMON_OPTION_RFG, null);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(victim));
		when(ctx.removeAllOpponentBzFromGame()).thenReturn(2);
		fn.accept(ctx);

		verify(ctx, times(1)).damageTarget(victim, 2000);
		verify(ctx, times(1)).damageTarget(any(), anyInt());
	}

    // =========================================================================================

	// =========================================================================================
	// Meia 9-095L / Dark Lord 6-016H — a trigger spelled short, and mis-filed for it
	//
	// "At the beginning of your Attack Phase, [effect]" is the same trigger as "At the beginning
	// of the Attack Phase during each of your turns, [effect]" — the controller's own Attack
	// Phase, every turn. 48 printings use the long spelling and two use the short one.
	//
	// Reading only the long one did not leave those two unparsed, which would have been visible
	// in the report. It left them mis-filed. AT_BEGINNING_OF_ATTACK_PHASE_PATTERN is what
	// parseFieldAbilities consults to keep a triggered clause out of the continuous abilities, so
	// a trigger it did not recognise fell through into fieldAbilities — and a field ability that
	// is really a trigger has nothing to fire it. Both cards' abilities simply never happened.
	//
	// Meia hid it best: run through parse() for display she came back as
	// "ChooseCharacter / PowerBoostUntil + ChooseCharacter / KeywordGrant + ?", which reads like
	// a card that does all three of its options at once rather than one that does nothing.
	// =========================================================================================

	private static final String MEIA_9_095L_TEXT =
			"At the beginning of your Attack Phase, select 1 of the 3 following actions. "
			+ "If you have received 5 points of damage or more, select up to 2 of the 3 following "
			+ "actions instead.[[br]] \"Choose 1 Forward. Until the end of the turn, it gains "
			+ "+1000 power and First Strike.\"[[br]] \"Choose 1 Forward. Dull it.\"[[br]] "
			+ "\"Choose 1 Category MOBIUS Forward other than Meia. It gains Haste until the end "
			+ "of the turn. \"";

	private static final String DARK_LORD_6_016H_TEXT =
			"At the beginning of your Attack Phase, choose up to 1 Forward. Deal it 3000 damage.";

	@Test
	void theShortAttackPhaseSpellingIsATriggerNotAFieldAbility() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(MEIA_9_095L_TEXT);
		assertEquals(1, autos.size(), "one triggered ability");
		assertEquals("beginning of attack phase", autos.get(0).trigger());
		assertTrue(CardData.parseFieldAbilities(MEIA_9_095L_TEXT, "Forward").isEmpty(),
				"and nothing left behind as a continuous ability");
	}

	@Test
	void meiasThreeOptionsAreReadAsASelection() {
		CardData meia = makeForward("Meia", "Lightning", 3, 7000);
		String effect = CardData.parseAutoAbilities(MEIA_9_095L_TEXT).get(0).effectText();
		assertEquals("SelectFollowingActions(1 of 3: ChooseCharacter / PowerBoostUntil "
				+ "| ChooseCharacter / Dull | ChooseCharacter / KeywordGrant)",
				ActionResolver.fullDescription(effect, meia),
				"one of three, not all three run in a row");
	}

	@Test
	void darkLordCarriesTheSameShortSpelling() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(DARK_LORD_6_016H_TEXT);
		assertEquals(1, autos.size());
		assertEquals("beginning of attack phase", autos.get(0).trigger());
		assertTrue(CardData.parseFieldAbilities(DARK_LORD_6_016H_TEXT, "Forward").isEmpty());
	}

	@Test
	void theLongSpellingIsUntouched() {
		// 48 printings depend on it, so the widening has to be additive.
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"At the beginning of the Attack Phase during each of your turns, all the Earth "
				+ "Forwards you control gain +2000 power until the end of the turn.");
		assertEquals(1, autos.size());
		assertEquals("beginning of attack phase", autos.get(0).trigger());
	}

	@Test
	void theOpponentsAttackPhaseIsADifferentTriggerAndStaysOne() {
		// "your opponent's Attack Phase" must not be swept up by the short arm, which is why that
		// arm requires "your" immediately before "Attack".
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"At the beginning of your opponent's Attack Phase, choose 1 Forward. Dull it.");
		assertFalse(autos.stream().anyMatch(a -> "beginning of attack phase".equals(a.trigger())),
				"the opponent's phase is not the controller's");
	}

    // =========================================================================================

	// =========================================================================================
	// Exdeath B-026 — the plural reprint of 7-087R
	//
	// "choose up to 3 Forwards among all Break Zones. Play all the Forwards among them of cost
	// equal to or less than the number of Backups you control onto your field."
	//
	// 7-087R says the same thing about one card: "choose 1 Forward from either player's Break
	// Zone. If its cost is equal to or less than the number of Backups you control, play it onto
	// your field." Two wordings differ and both are B-026's alone in the corpus — "among all
	// Break Zones" for the both-zones scope, and the plural payoff that names the set and folds
	// the cost gate in as a qualifier rather than stating it as a separate sentence.
	//
	// Nothing in the executor needed changing. It already walked the whole selection and gated
	// each card on its own cost, because that was the honest way to write it even while no
	// printing chose more than one.
	// =========================================================================================

	private static final String EXDEATH_B_026_EFFECT =
			"choose up to 3 Forwards among all Break Zones. Play all the Forwards among them of "
			+ "cost equal to or less than the number of Backups you control onto your field.";

	@Test
	void exdeathsPluralSpellingIsRead() {
		CardData exdeath = makeForward("Exdeath", "Lightning", 6, 0);
		assertEquals("ChooseCharacter / PlayAllAmongThemCostLeFieldCount",
				ActionResolver.fullDescription(EXDEATH_B_026_EFFECT, exdeath));
	}

	@Test
	void theSingularPrintingsStillReadAsThemselves() {
		assertEquals("ChooseCharacter / PlayIfCostLeFieldCount", ActionResolver.fullDescription(
				"choose 1 Forward from either player's Break Zone. If its cost is equal to or "
				+ "less than the number of Backups you control, play it onto your field.", null));
		assertEquals("ChooseCharacter / CostLeFieldCount(PlayOntoField)", ActionResolver.fullDescription(
				"choose 1 Category II Forward other than Card Name Minwu in your Break Zone. If "
				+ "its cost is equal to or less than the number of Backups you control, play it "
				+ "onto the field.", null));
	}

	@Test
	void exdeathReachesBothBreakZonesAndTakesUpToThree() {
		Consumer<GameContext> fn = ActionResolver.parse(EXDEATH_B_026_EFFECT, null);
		assertNotNull(fn, "Exdeath's selection should parse");
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharactersFromBreakZone(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of());
		fn.accept(ctx);

		// maxCount 3, upTo true, bothZones true — the fourth argument is the both-zones flag.
		verify(ctx).selectCharactersFromBreakZone(
				eq(3), eq(true), anyBoolean(), eq(true), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void onlyTheAffordableOnesArePlayedAndTheyLandOnYourField() {
		// Three chosen, two Backups controlled: the cost-1 and cost-2 Forwards come back and the
		// cost-5 does not. The one taken from the opponent's Break Zone still arrives on ours,
		// which is what "onto your field" means on a card that reaches across the table.
		ForwardTarget cheapMine  = new ForwardTarget(true,  0, ForwardTarget.CardZone.BREAK_ZONE);
		ForwardTarget cheapTheirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE);
		ForwardTarget dear       = new ForwardTarget(true,  1, ForwardTarget.CardZone.BREAK_ZONE);

		Consumer<GameContext> fn = ActionResolver.parse(EXDEATH_B_026_EFFECT, null);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharactersFromBreakZone(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(cheapMine, dear, cheapTheirs));
		when(ctx.p1BreakZoneCard(0)).thenReturn(makeForward("Cheap", "Lightning", 1, 3000));
		when(ctx.p1BreakZoneCard(1)).thenReturn(makeForward("Dear",  "Lightning", 5, 9000));
		when(ctx.p2BreakZoneCard(0)).thenReturn(makeForward("Theirs", "Fire", 2, 5000));
		when(ctx.countSelfFieldCards(anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any())).thenReturn(2);
		fn.accept(ctx);

		verify(ctx).playTargetOntoOwnField(cheapMine);
		verify(ctx).playTargetOntoOwnField(cheapTheirs);
		verify(ctx, never()).playTargetOntoOwnField(dear);
		verify(ctx, never()).playTargetOntoField(any());
	}

	@Test
	void noBackupsMeansNothingComesBack() {
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE);
		Consumer<GameContext> fn = ActionResolver.parse(EXDEATH_B_026_EFFECT, null);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharactersFromBreakZone(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(t));
		when(ctx.p1BreakZoneCard(0)).thenReturn(makeForward("Cheap", "Lightning", 1, 3000));
		when(ctx.countSelfFieldCards(anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any())).thenReturn(0);
		fn.accept(ctx);

		verify(ctx, never()).playTargetOntoOwnField(any());
	}

    // =========================================================================================

	// =========================================================================================
	// Snovlinka 27-112H — a keyword and a quoted ability handed over together, for keeps
	//
	// "select 1 of the 2 following actions. If you have received 5 points of damage or more,
	// select up to 2 of the 2 following actions instead.
	//   "Snovlinka gains Haste and 'If Snovlinka deals damage to your opponent or a Forward,
	//    double the damage instead.' (This effect does not end at the end of the turn.)"
	//   "Choose 1 Forward. Deal it 8000 damage.""
	//
	// Most of this was already standing. The select framework reads the two options and the
	// damage-threshold upgrade, and the second option parsed on its own. Two small things stopped
	// the first one.
	//
	// The doubler clause is printed with its targets the other way round from every other card
	// that has it — "to your opponent or a Forward" where Caius 18-108H and the rest say "to a
	// Forward or your opponent" — so FA_OUTGOING_DAMAGE_DOUBLER did not recognise it. And the
	// grant pairs a keyword with a quoted ability permanently, a combination none of the existing
	// grant patterns spelled.
	//
	// Both payloads or neither: granting the Haste while dropping the doubler would be a weaker
	// effect reported as the whole one.
	// =========================================================================================

	private static final String SNOVLINKA_27_112H_EFFECT =
			"select 1 of the 2 following actions. If you have received 5 points of damage or more, "
			+ "select up to 2 of the 2 following actions instead. "
			+ "\"Snovlinka gains Haste and 'If Snovlinka deals damage to your opponent or a "
			+ "Forward, double the damage instead.' (This effect does not end at the end of the "
			+ "turn.)\" \"Choose 1 Forward. Deal it 8000 damage.\"";

	private static final String SNOVLINKA_OPTION_ONE =
			"Snovlinka gains Haste and 'If Snovlinka deals damage to your opponent or a Forward, "
			+ "double the damage instead.' (This effect does not end at the end of the turn.)";

	@Test
	void bothOfSnovlinkasOptionsAreRead() {
		CardData snov = makeForward("Snovlinka", "Dark", 3, 7000);
		assertEquals("SelectFollowingActions(1 of 2: GainsKeywordsAndQuotedAbilityPermanent "
				+ "| ChooseCharacter / Damage)",
				ActionResolver.fullDescription(SNOVLINKA_27_112H_EFFECT, snov));
	}

	@Test
	void theReversedDoublerWordingIsRecognisedAndCoversBothTargets() {
		// Snovlinka is the corpus's only printing with the halves this way round. Every reader
		// tests the target group with contains(), so the arm has to answer both questions.
		Matcher m = AutoAbilityTriggers.FA_OUTGOING_DAMAGE_DOUBLER.matcher(
				"If Snovlinka deals damage to your opponent or a Forward, double the damage instead.");
		assertTrue(m.matches(), "the reversed order should be read");
		assertEquals("Snovlinka", m.group("card"));
		String target = m.group("target").toLowerCase(Locale.ROOT);
		assertTrue(target.contains("forward"), "the combat readers ask for this");
		assertTrue(target.contains("opponent"), "the damage-to-player readers ask for this");
	}

	@Test
	void theOriginalDoublerWordingStillReads() {
		Matcher m = AutoAbilityTriggers.FA_OUTGOING_DAMAGE_DOUBLER.matcher(
				"If Caius deals damage to a Forward or your opponent, double the damage instead.");
		assertTrue(m.matches(), "the widening must not have cost the spelling every other card uses");
		assertTrue(m.group("target").toLowerCase(Locale.ROOT).contains("forward"));
		assertTrue(m.group("target").toLowerCase(Locale.ROOT).contains("opponent"));
	}

	@Test
	void theFirstOptionGrantsHasteAndTheDoublerAndKeepsBoth() {
		MainWindow mw = new MainWindow();
		CardData snov = makeForward("Snovlinka", "Dark", 3, 7000);
		placeP1Forward(mw, snov);
		CardData victim = makeForward("Victim", "Fire", 4, 8000);
		mw.gameState.getIdentity().put(victim, false);
		mw.placeP2CardInForwardZone(victim);

		Consumer<GameContext> fn = ActionResolver.parse(SNOVLINKA_OPTION_ONE, snov);
		assertNotNull(fn, "the paired grant should parse");
		fn.accept(mw.buildGameContext(true));

		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "the keyword half");
		assertEquals(2, mw.fieldAbilityCombatOutgoingMult(snov, victim),
				"the quoted half, against a Forward");
		assertTrue(mw.sourceHasOutgoingDmgToOpponentDoubler(snov),
				"and against the opponent — the reversed wording names both");
	}

	@Test
	void anUnreadableQuotedHalfTakesTheKeywordWithIt() {
		// Fail closed. The keyword alone is a real effect, so claiming it would look like success
		// while quietly delivering less than the card says.
		CardData snov = makeForward("Snovlinka", "Dark", 3, 7000);
		assertNull(ActionResolver.parse(
				"Snovlinka gains Haste and 'Snovlinka does something this engine cannot read.' "
				+ "(This effect does not end at the end of the turn.)", snov));
	}

	@Test
	void theGrantIsDeclinedWhenItNamesAnotherCard() {
		CardData other = makeForward("Tifa", "Wind", 2, 4000);
		assertNull(ActionResolver.parse(SNOVLINKA_OPTION_ONE, other),
				"the grant is keyed to the printing that resolved it");
	}

	/** Resolves Snovlinka's select against a mock whose controller has taken {@code damage}. */
	private static GameContext resolveSnovlinka(int damage) {
		CardData snov = makeForward("Snovlinka", "Dark", 3, 7000);
		Consumer<GameContext> fn = ActionResolver.parse(SNOVLINKA_27_112H_EFFECT, snov);
		assertNotNull(fn, "Snovlinka's select should parse");
		GameContext ctx = mock(GameContext.class);
		when(ctx.selfDamageCount()).thenReturn(damage);
		when(ctx.chooseActions(any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void theDamageThresholdWidensTheSelectionToBoth() {
		// Pre-existing machinery, locked for this card: the description prints the base count, so
		// nothing in it would show the upgrade being dropped.
		verify(resolveSnovlinka(4)).chooseActions(any(), any(), eq(1), eq(false));
		verify(resolveSnovlinka(5)).chooseActions(any(), any(), eq(2), eq(true));
		verify(resolveSnovlinka(7)).chooseActions(any(), any(), eq(2), eq(true));
	}

    // =========================================================================================

	// =========================================================================================
	// Graff 13-057H — two filters joined by "and", meaning a union
	//
	// "At the beginning of the Attack Phase during each of your turns, all the Earth Forwards and
	// Category MOBIUS Forwards you control gain +2000 power until the end of the turn."
	//
	// ALL_FIELD_POWER_BOOST_PATTERN already carries an element group and a category group, and
	// hands both to a primitive that ANDs them. That is the right reading of its own printings —
	// "all the Earth Category MOBIUS Forwards" is one narrowed set — and the wrong one here,
	// where "and" joins two separate sets. Reusing it would have boosted only the Forwards that
	// are both, which is a strictly smaller effect than the card.
	//
	// So this goes through its own pattern and its own primitive, the Element/Category twin of
	// the Job/card-name union Tenzen 24-115R already had. The sweep itself is now shared between
	// the two: only the predicate differs, and a second copy of four row walks is where an
	// exclusion ends up applied to three of them.
	// =========================================================================================

	private static final String GRAFF_13_057H_EFFECT =
			"all the Earth Forwards and Category MOBIUS Forwards you control gain +2000 power "
			+ "until the end of the turn.";

	@Test
	void graffIsNamedApartFromTheConjunctiveSweep() {
		assertEquals("AllElementAndCategoryPowerBoost",
				ActionResolver.matchedPatternName(GRAFF_13_057H_EFFECT, null));
		assertEquals("AllElementAndCategoryPowerBoost",
				ActionResolver.fullDescription(GRAFF_13_057H_EFFECT, null));
		// The conjunctive spelling is a different sentence and keeps its own parser.
		assertEquals("AllFieldPowerBoost", ActionResolver.matchedPatternName(
				"All the Earth Category MOBIUS Forwards you control gain +2000 power "
				+ "until the end of the turn.", null));
	}

	@Test
	void graffBoostsEitherHalfOfTheUnionAndNothingElse() {
		MainWindow mw = new MainWindow();
		CardData earthOnly  = makeCategoryForward("Earthy",  "Earth", "XI");
		CardData mobiusOnly = makeCategoryForward("Mobiusy", "Fire",  "MOBIUS");
		CardData neither    = makeCategoryForward("Bystander", "Fire", "XI");
		placeP1Forward(mw, earthOnly);    // idx 0
		placeP1Forward(mw, mobiusOnly);   // idx 1
		placeP1Forward(mw, neither);      // idx 2

		ActionResolver.parse(GRAFF_13_057H_EFFECT, null).accept(mw.buildGameContext(true));

		assertEquals(9000, mw.effectiveP1ForwardPower(0), "Earth alone qualifies");
		assertEquals(9000, mw.effectiveP1ForwardPower(1), "Category MOBIUS alone qualifies");
		assertEquals(7000, mw.effectiveP1ForwardPower(2), "neither half covers it");
	}

	@Test
	void aForwardInBothHalvesIsStillBoostedOnlyOnce() {
		// The reason this is one sweep over a union rather than two sweeps run back to back.
		MainWindow mw = new MainWindow();
		CardData both = makeCategoryForward("Graff", "Earth", "MOBIUS");
		placeP1Forward(mw, both);

		ActionResolver.parse(GRAFF_13_057H_EFFECT, null).accept(mw.buildGameContext(true));

		assertEquals(9000, mw.effectiveP1ForwardPower(0),
				"Earth and Category MOBIUS is one Forward, so it gains 2000 and not 4000");
	}

	@Test
	void graffLeavesTheOpponentsBoardAlone() {
		MainWindow mw = new MainWindow();
		CardData mine   = makeCategoryForward("Mine",  "Earth", "XI");
		CardData theirs = makeCategoryForward("Yours", "Earth", "MOBIUS");
		placeP1Forward(mw, mine);
		mw.gameState.getIdentity().put(theirs, false);
		mw.placeP2CardInForwardZone(theirs);

		ActionResolver.parse(GRAFF_13_057H_EFFECT, null).accept(mw.buildGameContext(true));

		assertEquals(9000, mw.effectiveP1ForwardPower(0));
		assertEquals(7000, mw.effectiveP2ForwardPower(0), "\"you control\" stops at the table edge");
	}

	@Test
	void tenzenStillReachesItsOwnParserAfterTheNewOneWasInsertedAhead() {
		// The Job/card-name union has a richer payoff and its own parser; the new guard sits
		// ahead of the mass power readers and must not have taken it.
		assertEquals("UntilEotAllJobCardNameGainPowerTraitsAbility", ActionResolver.matchedPatternName(
				"until the end of the turn, all the Job Samurai Forwards and Card Name Samurai "
				+ "Forwards you control gain +3000 power, Brave and \"This Forward can attack "
				+ "twice in the same turn.\"", null));
	}

	// =========================================================================================
	// Sweep filters the pattern could not read — five board wipes.
	//
	// ALL_FIELD_EFFECT_PATTERN makes every filter group optional and does not anchor its end, so
	// a filter word it could not read ended the match early at "all the ": no target type, and —
	// because "control" trails "targets" — no side restriction either. Five printings were
	// therefore sweeping both players' entire boards:
	//
	//   12-023H  "Break all the dull Backups."                        broke every Character
	//   15-097H  "break all the active Forwards."                     broke every Character
	//   11-037L  "dull and Freeze all the active Backups opponent controls."   hit everything
	//   2-092C   "break all the Card Name Phantasmal Harlequin you control."   broke everything
	//   11-035R  "break all the dull Forwards opponent controls"      broke everything
	//
	// Two arms were added to the pattern (a dull/active state filter and a Card Name filter) and
	// both now reach applyMassFieldEffect. The general guard is the point, though: the parser
	// declines any match naming no card type, job, category or card name, so the next filter word
	// it cannot read fails closed instead of becoming the sixth wipe.
	//
	// None of this moves the characterization golden file. All five still parse, still report
	// AllFieldEffect and still describe the same — only the set they touch changed, which is
	// exactly the blind spot that file has. These are call-list and real-board tests for that
	// reason; the golden run passes either way and proves nothing here.
	// =========================================================================================

	@Test
	void theDullFilterReachesTheMassEffect() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Break all the dull Backups.", null).accept(ctx);
		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.BREAK),
				eq(false), eq(true), eq(false), eq(false), eq(false),
				isNull(), eq(-1), isNull(), eq(-1), isNull(), isNull(), any(), isNull(),
				isNull(), eq("dull"), isNull(), isNull());
	}

	@Test
	void theActiveFilterReachesTheMassEffect() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("break all the active Forwards.", null).accept(ctx);
		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.BREAK),
				eq(true), eq(false), eq(false), eq(false), eq(false),
				isNull(), eq(-1), isNull(), eq(-1), isNull(), isNull(), any(), isNull(),
				isNull(), eq("active"), isNull(), isNull());
	}

	@Test
	void theStateFilterDoesNotCostTheSideRestriction() {
		// The regression that made these wipes so wide: "control" trails "targets", so a filter
		// word the pattern could not read left the position short of "opponent controls" too.
		// 11-037L is the printing that carries a state filter and a side together.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("dull and Freeze all the active Backups opponent controls.", null)
				.accept(ctx);
		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.DULL_AND_FREEZE),
				eq(false), eq(true), eq(false), eq(true), eq(false),
				isNull(), eq(-1), isNull(), eq(-1), isNull(), isNull(), any(), isNull(),
				isNull(), eq("active"), isNull(), isNull());
	}

	@Test
	void theCardNameFilterReachesTheMassEffectAndKeepsItsSide() {
		// 2-092C Phantasmal Harlequin. The Card Name arm must not swallow the space in front of
		// "you control": "targets" has no leading \s+ of its own but "control" does, so consuming
		// it unconditionally read the name correctly and then swept both players' Harlequins.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("break all the Card Name Phantasmal Harlequin you control.", null)
				.accept(ctx);
		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.BREAK),
				eq(true), eq(true), eq(true), eq(false), eq(true),
				isNull(), eq(-1), isNull(), eq(-1), isNull(), isNull(), any(), isNull(),
				isNull(), isNull(), eq("Phantasmal Harlequin"), isNull());
	}

	@Test
	void aSweepThatNamesNothingItSweepsIsDeclined() {
		// The guard, stated directly. No target type, job, category or card name is not a sweep
		// of everything — it is a filter the pattern could not read, and the only honest answer
		// is to leave the ability unparsed.
		assertNull(ActionResolver.parse("Break all the bouncy Forwards.", null),
				"an unreadable filter word must fail closed, not widen the sweep");
	}

	@Test
	void theFamiliarUnfilteredSweepsStillParse() {
		// The guard must not have taken the ordinary wordings with it.
		assertNotNull(ActionResolver.parse("Break all the Forwards.", null));
		assertNotNull(ActionResolver.parse("Activate all the Forwards you control.", null));
		assertNotNull(ActionResolver.parse("dull and Freeze all the Characters opponent controls.", null));
		assertNotNull(ActionResolver.parse("Break all the Job Dragoon Forwards.", null));
	}

	// End to end on a real board: the state filter spares the cards not in that state, and the
	// side restriction still holds.
	@Test
	void onlyDullBackupsAreBroken() {
		MainWindow mw = new MainWindow();
		CardData dozing = makePlainBackup("Dozing", "Fire", 2);
		CardData awake  = makePlainBackup("Awake",  "Fire", 2);
		// Breaking a card reads its owner out of the identity map, so a Backup dropped straight
		// into the slot array has to be registered the way placeP1Forward registers a Forward.
		mw.gameState.getIdentity().put(dozing, true);
		mw.gameState.getIdentity().put(awake,  true);
		mw.p1BackupCards[0] = dozing;
		mw.p1BackupCards[1] = awake;
		mw.p1BackupStates[0] = CardState.DULL;
		mw.p1BackupStates[1] = CardState.ACTIVE;

		ActionResolver.parse("Break all the dull Backups.", null).accept(mw.buildGameContext(true));

		assertNull(mw.p1BackupCards[0], "the dull Backup is broken");
		assertNotNull(mw.p1BackupCards[1], "the active Backup is untouched");
	}

	@Test
	void onlyActiveForwardsAreBroken() {
		MainWindow mw = new MainWindow();
		CardData awake  = makeForward("Awake",  "Fire", 3, 7000);
		CardData dozing = makeForward("Dozing", "Fire", 3, 7000);
		placeP1Forward(mw, awake);
		placeP1Forward(mw, dozing);
		mw.p1ForwardStates.set(1, CardState.DULL);

		ActionResolver.parse("break all the active Forwards.", null).accept(mw.buildGameContext(true));

		assertEquals(List.of(dozing), mw.p1ForwardCards,
				"only the active Forward breaks; the dull one stays");
	}

	@Test
	void theHarlequinSweepTakesOnlyItsOwnPrintingAndOnlyYourSide() {
		MainWindow mw = new MainWindow();
		CardData mine   = makeForward("Phantasmal Harlequin", "Dark", 2, 5000);
		CardData other  = makeForward("Bystander",            "Dark", 2, 5000);
		CardData theirs = makeForward("Phantasmal Harlequin", "Dark", 2, 5000);
		placeP1Forward(mw, mine);
		placeP1Forward(mw, other);
		placeP2Forward(mw, theirs);

		ActionResolver.parse("break all the Card Name Phantasmal Harlequin you control.", null)
				.accept(mw.buildGameContext(true));

		assertEquals(List.of(other), mw.p1ForwardCards,
				"your own Harlequin breaks, the card beside it does not");
		assertEquals(List.of(theirs), mw.p2ForwardCards,
				"\"you control\" stops at the table edge");
	}

    // =========================================================================================

	// =========================================================================================
	// "other than <name>" on a sweep — 15 printings, every one of them sweeping too wide.
	//
	// The sparing clause a sweep carries so it does not take its own source with it. The pattern
	// had no arm for it, so the match ended at the target type and the clause was dropped — and
	// because "control" sits past this position, the side restriction went with it. "Activate all
	// the Forwards other than Sabin you control" activated every Forward on the table, the
	// opponent's included, and Sabin along with them.
	//
	// applyMassFieldEffect already had excludeName; only the pattern could not feed it.
	// =========================================================================================

	@Test
	void theSparingClauseReachesTheMassEffect() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Activate all the Forwards other than Sabin you control.", null).accept(ctx);
		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.ACTIVATE),
				eq(true), eq(false), eq(false), eq(false), eq(true),
				isNull(), eq(-1), isNull(), eq(-1), isNull(), isNull(), any(), isNull(),
				eq("Sabin"), isNull(), isNull(), isNull());
	}

	@Test
	void aSparedNameDoesNotEatTheJobInFrontOfIt() {
		// "Activate all the Job Moogle other than Nono you control" — the Job arm ran straight
		// through the sparing clause and read its job as "Moogle other than Nono", which matches
		// no card, so the sweep did nothing and Nono was spared only by accident.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Activate all the Job Moogle other than Nono you control.", null).accept(ctx);
		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.ACTIVATE),
				eq(true), eq(true), eq(true), eq(false), eq(true),
				isNull(), eq(-1), isNull(), eq(-1), eq("Moogle"), isNull(), any(), isNull(),
				eq("Nono"), isNull(), isNull(), isNull());
	}

	@Test
	void sparingByJobGoesToItsOwnParameterNotToTheNameOne() {
		// 29-027L Shantotto spares a job, not a card name. Routed to excludeName it would spare
		// only a card actually called "Job Mage" — nothing — and sweep every Mage she protects.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("dull and Freeze all the Characters other than Job Mage.", null).accept(ctx);
		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.DULL_AND_FREEZE),
				eq(true), eq(true), eq(true), eq(false), eq(false),
				isNull(), eq(-1), isNull(), eq(-1), isNull(), isNull(), any(), isNull(),
				isNull(), isNull(), isNull(), eq("Mage"));
	}

	@Test
	void theCostSparingClauseStillReachesItsOwnParameter() {
		// The name arm is ordered after the cost twin and must not have taken it.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Break all the Forwards other than cost 3.", null).accept(ctx);
		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.BREAK),
				eq(true), eq(false), eq(false), eq(false), eq(false),
				isNull(), eq(-1), isNull(), eq(3), isNull(), isNull(), any(), isNull(),
				isNull(), isNull(), isNull(), isNull());
	}

	// End to end: the source survives its own sweep, and so does the other side.
	@Test
	void sabinsSweepSparesSabinAndTheOpponent() {
		MainWindow mw = new MainWindow();
		CardData sabin = makeForward("Sabin", "Fire", 4, 8000);
		CardData ally  = makeForward("Ally",  "Fire", 3, 7000);
		CardData enemy = makeForward("Enemy", "Fire", 3, 7000);
		placeP1Forward(mw, sabin);
		placeP1Forward(mw, ally);
		placeP2Forward(mw, enemy);
		mw.p1ForwardStates.set(0, CardState.DULL);
		mw.p1ForwardStates.set(1, CardState.DULL);
		mw.p2ForwardStates.set(0, CardState.DULL);

		ActionResolver.parse("Activate all the Forwards other than Sabin you control.", null)
				.accept(mw.buildGameContext(true));

		assertEquals(CardState.DULL,   mw.p1ForwardStates.get(0), "Sabin spares himself");
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(1), "the Forward beside him wakes");
		assertEquals(CardState.DULL,   mw.p2ForwardStates.get(0), "\"you control\" stops at the table edge");
	}

	// =========================================================================================
	// "[sweep] and draw N cards" — 11-035R Setzer's even branch and 17-102L Hooded Man.
	//
	// A sweep and a draw joined by a plain "and", with no threshold counting what the sweep did
	// (which is the separate ALL_FIELD_ACTIVATE_THEN_DRAW shape 19-102L Refia prints). Under
	// find() the sweep parser claimed the first half of both printings and dropped the draw.
	// =========================================================================================

	@Test
	void theDrawJoinedToASweepIsNotDropped() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("activate all the Backups you control and draw 1 card.", null).accept(ctx);
		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.ACTIVATE),
				eq(false), eq(true), eq(false), eq(false), eq(true),
				isNull(), eq(-1), isNull(), eq(-1), isNull(), isNull(), any(), isNull(),
				isNull(), isNull(), isNull(), isNull());
		verify(ctx).drawCards(1);
	}

	@Test
	void theSweepAndTheDrawAreOneAbilityOrNeither() {
		// The sweep half is delegated, so a sweep the parser declines must not resolve as a bare
		// draw — the fail-closed half of the compound.
		assertNull(ActionResolver.parse("Break all the bouncy Forwards and draw 2 cards.", null));
	}

	@Test
	void refiasThresholdDrawStillReachesItsOwnParser() {
		// The unconditional compound is dispatched near the threshold one and shares its prefix.
		assertEquals("AllFieldActivateThenDraw", ActionResolver.matchedPatternName(
				"Activate all the Characters you control. When 4 or more dull Characters are "
				+ "activated by this effect, draw 1 card.", null));
	}

    // =========================================================================================

	// =========================================================================================
	// 17-136S Kain / 9-101R Adel (VIII): "If you don't control a Forward other than [Self],
	// [Self] gains …" — the own-side twin of the "if your opponent doesn't control Forwards"
	// condition, and the only shape whose "other than" narrows the *count* rather than the
	// target.
	//
	// Reported from playtesting: Kain alone on P2's side did not gain +1000 power or Haste. The
	// sentence parsed — ActionResolver named it IfControlCondOtherThan — but it only ever landed
	// in fieldAbilities, and nothing that computes power or traits reads that list. It needed to
	// be an IfControlBoost, where the exclusion rides on exceptCardName and icbConditionsMet
	// hands it to controlConditionMetExcluding.
	//
	// Both printings ask whether they stand alone. Neither can ever satisfy the condition read
	// without its exclusion — each is itself a Forward on the field being counted.
	// =========================================================================================

	private static final String KAIN_17_136S_ALONE =
			"If you don't control a Forward other than Kain, Kain gains +1000 power and Haste.";

	private static final String ADEL_9_101R_ALONE =
			"If you don't control a Forward other than Adel (VIII), Adel (VIII) gains +1000 power "
			+ "and \"When Adel (VIII) attacks, you may discard 1 card. When you do so, choose 1 "
			+ "Forward opponent controls. Return it to its owner's hand.\"";

	@Test
	void kainsSolitudeConditionBecomesAnIfControlBoost() {
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(KAIN_17_136S_ALONE, "Forward");
		assertEquals(1, boosts.size(), "the sentence used to stop at fieldAbilities");

		IfControlBoost icb = boosts.get(0);
		assertEquals("Kain", icb.exceptCardName(), "the exclusion narrows the count, not the target");
		assertEquals(1000, icb.powerBonus());
		assertTrue(icb.grantedTraits().contains(CardData.Trait.HASTE));

		ControlCondition cond = icb.conditions().get(0);
		assertEquals(0, cond.minCount());
		assertTrue(cond.exactCount(), "\"don't control\" is exactly zero, not \"zero or more\"");
		assertEquals("Forward", cond.cardType());
		assertFalse(cond.opponentControls(), "it asks about your own field");
	}

	// The reported scenario, on a real board and on P2's side, which is where it was seen.
	@Test
	void kainAloneOnP2sSideGainsThePowerAndHaste() {
		MainWindow mw = new MainWindow();
		CardData kain = makeIfControlForward("Kain", "Lightning", 3, 7000, KAIN_17_136S_ALONE);
		placeP2Forward(mw, kain);

		assertEquals(8000, mw.effectiveP2ForwardPower(0), "+1000 while he stands alone");
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE), "and Haste with it");
	}

	@Test
	void aSecondForwardTakesItBackAway() {
		MainWindow mw = new MainWindow();
		CardData kain = makeIfControlForward("Kain", "Lightning", 3, 7000, KAIN_17_136S_ALONE);
		placeP2Forward(mw, kain);
		placeP2Forward(mw, makeForward("Company", "Lightning", 2, 5000));

		assertEquals(7000, mw.effectiveP2ForwardPower(0), "he is no longer alone");
		assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE));
	}

	@Test
	void theOpponentsForwardsAreNotCompany() {
		// "you don't control" reads the holder's own field. Kain on P2's side is unaffected by
		// what P1 has out, which is the half controlConditionMetExcluding picks by side.
		MainWindow mw = new MainWindow();
		CardData kain = makeIfControlForward("Kain", "Lightning", 3, 7000, KAIN_17_136S_ALONE);
		placeP2Forward(mw, kain);
		placeP1Forward(mw, makeForward("Across the table", "Fire", 2, 5000));

		assertEquals(8000, mw.effectiveP2ForwardPower(0));
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE));
	}

	@Test
	void theSameConditionWorksOnP1sSide() {
		MainWindow mw = new MainWindow();
		CardData kain = makeIfControlForward("Kain", "Lightning", 3, 7000, KAIN_17_136S_ALONE);
		placeP1Forward(mw, kain);

		assertEquals(8000, mw.effectiveP1ForwardPower(0));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
	}

	@Test
	void adelCarriesHerQuotedAbilityThroughTheSameCondition() {
		// Her payload is a quoted attack trigger rather than a keyword. IfControlBoost.specialText
		// carries it and AutoAbilityTriggers fires it for "When [name] attacks", so the condition
		// has to admit a grant whose only effect is that text.
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(ADEL_9_101R_ALONE, "Forward");
		assertEquals(1, boosts.size());

		IfControlBoost icb = boosts.get(0);
		assertEquals("Adel (VIII)", icb.exceptCardName(), "a parenthesised name survives the split");
		assertEquals(1000, icb.powerBonus());
		assertTrue(icb.specialText().startsWith("When Adel (VIII) attacks"),
				"the quoted trigger is kept, not dropped for the power alone");
	}

	// =========================================================================================
	// 17-140S Golbez: a discounted cast of a Dark card is payable with CP of any Element.
	//
	// Reported from playtesting: the 4 CP option never became selectable. The discount path built
	// its remaining CP out of the card's own Elements, so a 6-cost Dark card reduced by 2 asked
	// for four *Dark* CP — a cost no board can meet, because there is no way to produce Light or
	// Dark CP. canAffordCard already had this right for the full-price cast; only the discounted
	// path disagreed with it.
	// =========================================================================================


	@Test
	void golbezOwesHisReducedCostAsGenericCp() {
		CardData g = golbez();
		assertTrue(g.isLightOrDark());
		assertEquals(4, g.altCpCost(), "6 reduced by 2");
		assertEquals(List.of("", "", "", ""), g.altCpElements(),
				"generic, not Dark — any Element's CP pays for a Light or Dark card");
	}

	@Test
	void fourBackupsOfAnyElementCoverTheDiscountedCast() {
		MainWindow mw = new MainWindow();
		CardData g = golbez();
		for (int i = 0; i < 4; i++) {
			CardData b = makePlainBackup("Source " + i, "Fire", 2);
			mw.gameState.getIdentity().put(b, true);
			mw.p1BackupCards[i] = b;
			mw.p1BackupStates[i] = CardState.ACTIVE;
		}

		assertTrue(mw.costs.canAffordAltCost(g, -1),
				"four Fire Backups pay a Dark card's four CP");
	}

	@Test
	void threeSourcesAreStillShort() {
		MainWindow mw = new MainWindow();
		CardData g = golbez();
		for (int i = 0; i < 3; i++) {
			CardData b = makePlainBackup("Source " + i, "Fire", 2);
			mw.gameState.getIdentity().put(b, true);
			mw.p1BackupCards[i] = b;
			mw.p1BackupStates[i] = CardState.ACTIVE;
		}

		assertFalse(mw.costs.canAffordAltCost(g, -1),
				"the any-Element allowance is not a discount on the count");
	}

	@Test
	void aNonLightDarkDiscountKeepsItsElementRequirement() {
		// The allowance is a property of Light and Dark, not of discounted casts generally — an
		// Earth card reduced the same way still owes 1 Earth CP, as at its full price.
		CardData earth = makeForwardWithText("Grounded", "Earth", 6, 9000,
				"You may reduce the cost required to cast Grounded by 2. If you do so, when "
				+ "Grounded enters the field, put Grounded into the Break Zone.");

		assertFalse(earth.isLightOrDark());
		assertEquals(List.of("Earth", "", "", ""), earth.altCpElements());
	}

    // =========================================================================================

	// =========================================================================================
	// Tier two of the sweep guard: a sweep that names a target type and then drops a qualifier
	// standing after it. The earlier guard refuses a sweep naming nothing at all; these name
	// something and still take the board, because ALL_FIELD_EFFECT_PATTERN does not anchor its
	// end and find() discards whatever it could not read — including, since "control" trails the
	// filter position, the side restriction.
	//
	// The golden file sees these as parse-outcome changes because they now decline outright. What
	// it cannot see is the reason, so the printings are named here one per assertion.
	// =========================================================================================

	// 11-138S, 2-043C, 5-063H, 15-097H and 3-037H Zalera were refused here too until their
	// qualifiers were given arms of their own; see aSweepQualifierThatUsedToBeRefusedIsNowRead.
	// Shadow Lord's sweep is still refused on its own: it is read, with its naming, by
	// tryParseNameJobBreakNamedOrJob.
	@Test
	void aSweepThatLeavesAnUnreadQualifierIsDeclined() {
		// 17-079L Shadow Lord — the filter is the answer to the naming sentence in front of it,
		// which nothing reads, so the sweep ran with no Job filter and broke every Forward on the
		// table, both sides.
		assertNull(ActionResolverFieldAbility.tryParseAllFieldEffect(
				"Break all the Forwards with named Job and Job Standard Unit."),
				"an unread Job filter must fail closed");
	}

	@Test
	void aSweepFollowedByAnotherSentenceIsNotRefused() {
		// The guard keys on reaching a sentence terminator, which is what keeps it off the two
		// families that legitimately carry a following sentence. A trailing use-restriction is a
		// CardData concern (11-046R Killer Bee), and a "They gain …" back-reference is a payoff
		// this family still owes (17-017H Sabin) — neither is an unread qualifier of the sweep,
		// and both lie beyond a period the match already consumed.
		assertNotNull(ActionResolverFieldAbility.tryParseAllFieldEffect(
				"Activate all Characters you control. You can only use this ability if 3 or more "
				+ "Monster Counters are placed on Killer Bee."),
				"a trailing use-restriction is not a dropped filter");
		assertNotNull(ActionResolverFieldAbility.tryParseAllFieldEffect(
				"Activate all the Forwards other than Sabin you control. They gain +2000 power "
				+ "until the end of the turn."),
				"a trailing back-reference is not a dropped filter");
	}

	@Test
	void aTrailingInsteadIsNotAnUnreadQualifier() {
		// 1-082R Alexander, and 8-050C and 23-081C the same way: "instead" belongs to the
		// replacement construction around the sweep, not to the sweep, whose filters are read
		// correctly. Refusing it would take the upgrade off all three.
		assertNotNull(ActionResolverFieldAbility.tryParseAllFieldEffect(
				"activate all the Backups you control instead."),
				"a trailing \"instead\" is the enclosing construction, not a dropped filter");
	}

	@Test
	void anExplicitTargetTypeAfterAJobIsRead() {
		// The Job arm was missing the space-consuming lookahead its Card Name twin carries, so
		// the match stopped on the space before "Forwards", read no target type, and swept as a
		// job-only filter — which includes Backups. Caught by the tier-two guard, which saw the
		// dropped word as an unread qualifier, because that is exactly what it was.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Break all the Job Dragoon Forwards.", null).accept(ctx);
		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.BREAK),
				eq(true), eq(false), eq(false), eq(false), eq(false),
				isNull(), eq(-1), isNull(), eq(-1), eq("Dragoon"), isNull(), any(), isNull(),
				isNull(), isNull(), isNull(), isNull());
	}

	// =========================================================================================
	// Two fail-opens the tier-two guard exposed by declining the sweep in front of them.
	// =========================================================================================

	@Test
	void theSelfDamageSubjectCannotSpanASentence() {
		// DEAL_PLAYER_DAMAGE_TO_SELF's parser uses matches(), which reads as an anchor, but its
		// subject group was ".+?" — and that matches periods, so the anchor bought nothing and a
		// whole multi-sentence ability was claimed off its last clause. 17-079L Shadow Lord
		// resolved to the damage rider alone once his sweep stopped claiming him.
		assertFalse(ActionResolverPatterns.DEAL_PLAYER_DAMAGE_TO_SELF.matcher(
				"Break all the Forwards. Shadow Lord deals you 1 point of damage.").matches(),
				"the subject may not span a sentence boundary");
		assertTrue(ActionResolverPatterns.DEAL_PLAYER_DAMAGE_TO_SELF.matcher(
				"Shadow Lord deals you 1 point of damage.").matches(),
				"the ordinary one-sentence wording still reads");
	}

	@Test
	void shadowLordNamesHisJobAndStopsThere() {
		// The end state for 17-079L until his sweep is wired: the naming is printed and happens,
		// the sweep is unread, and the payoff that counts what the sweep broke is withheld rather
		// than paid out against nothing. Before the tier-two guard he broke every Forward on the
		// table; between that guard and this one he dealt himself the damage every time instead.
		List<String> calls = callsMadeBy(
				"name 1 Job. Break all the Forwards with named Job and Job Standard Unit. "
				+ "When 3 or more Forwards are put from the field into the Break Zone by this "
				+ "effect, Shadow Lord deals you 1 point of damage.");
		assertEquals(List.of("selectJobNamedAgainstOpponent"), calls,
				"the naming is all that is implemented, and all that may run");
	}

	@Test
	void aBackReferenceIsNotComposedPastADroppedSentence() {
		// The compound-sentence fallback drops sentences it cannot parse so the implemented parts
		// still fire, which is safe only while the sentences are independent. A sentence that
		// refers back to one just dropped has lost its referent, so composing it runs a payoff
		// measured against nothing — the same argument as the "When you do so, …" break beside it.
		List<String> calls = callsMadeBy(
				"Draw 1 card. Break all the bouncy Forwards. When 3 or more Forwards are put "
				+ "from the field into the Break Zone by this effect, Rancour deals you 1 point "
				+ "of damage.");
		assertTrue(calls.contains("drawCards"), "the sentence ahead of the drop still fires");
		assertFalse(calls.contains("dealDamageToSelf"),
				"the rider counts what the dropped sweep broke, so it may not run");
	}

    // =========================================================================================

	// =========================================================================================
	// Qualifiers the sweep guard used to refuse, now read: 11-138S Sephiroth's power ceiling,
	// 11-025H Orphan's Doom Counter threshold, 5-063H Deathgaze's pair of costs, 2-043C Hurdy's
	// cost read off the board, and 15-097H Feolthanos's two-sided compound. Each is checked on a
	// real board, with a card on each side of the line the qualifier draws.
	// =========================================================================================


	@Test
	void aSweepQualifierThatUsedToBeRefusedIsNowRead() {
		for (String text : List.of(
				"dull all the Forwards opponent controls with 8000 power or less.",
				"Break all Characters with 3 or more Doom Counters placed on them.",
				"Break all the Characters of cost 5 and 10 opponent controls.",
				"Dull all the Forwards with a cost equal to the number of Job Moogle you control.",
				"break all the Forwards opponent controls and all the Backups you control.",
				"Break all the dull Forwards of costs 2, 3, 5, 7, 11, and 13 opponent controls."))
			assertNotNull(ActionResolverFieldAbility.tryParseAllFieldEffect(text), text);
	}

	@Test
	void zaleraBreaksOnlyTheOpponentsDullForwardsOfTheListedCosts() {
		MainWindow mw = new MainWindow();
		CardData two      = makeForward("Two", "Dark", 2, 7000);
		CardData four     = makeForward("Four", "Dark", 4, 7000);
		CardData thirteen = makeForward("Thirteen", "Dark", 13, 7000);
		CardData activeThree = makeForward("ActiveThree", "Dark", 3, 7000);
		CardData ownTwo   = makeForward("OwnTwo", "Dark", 2, 7000);
		for (CardData c : List.of(two, four, thirteen, activeThree)) placeP2Forward(mw, c);
		placeP1Forward(mw, ownTwo);
		for (CardData c : List.of(two, four, thirteen))
			mw.p2ForwardStates.set(mw.p2ForwardCards.indexOf(c), CardState.DULL);
		mw.p1ForwardStates.set(0, CardState.DULL);

		ActionResolverFieldAbility.tryParseAllFieldEffect(
				"Break all the dull Forwards of costs 2, 3, 5, 7, 11, and 13 opponent controls.")
				.accept(mw.buildGameContext(true));

		assertEquals(List.of(four, activeThree), mw.p2ForwardCards,
				"4 is not on the list, and 3 is on it but active");
		assertEquals(List.of(ownTwo), mw.p1ForwardCards);
	}

	// =========================================================================================
	// 17-079L Shadow Lord: "name 1 Job. Break all the Forwards with named Job and Job Standard
	// Unit. When 3 or more Forwards are put from the field into the Break Zone by this effect,
	// Shadow Lord deals you 1 point of damage." Read sentence by sentence it named a Job and did
	// nothing else.
	// =========================================================================================


	@Test
	void shadowLordBreaksBothJobsOnBothSidesAndPaysForThree() {
		MainWindow mw = new MainWindow();
		CardData shadowLord = makeForward("Shadow Lord", "Earth", 7, 9000);
		CardData oppWarrior = makeJobCard("OppWarrior", "Fire", "Forward", "Warrior");
		CardData oppUnit    = makeJobCard("OppUnit", "Fire", "Forward", "Standard Unit");
		CardData oppMage    = makeJobCard("OppMage", "Fire", "Forward", "Mage");
		CardData ownWarrior = makeJobCard("OwnWarrior", "Earth", "Forward", "Warrior");
		placeP1Forward(mw, shadowLord);
		placeP1Forward(mw, ownWarrior);
		for (CardData c : List.of(oppWarrior, oppUnit, oppMage)) placeP2Forward(mw, c);

		GameContext ctx = namingContext(mw, "Warrior");
		ActionResolver.parse(SHADOW_LORD_ETB, shadowLord).accept(ctx);

		assertEquals(List.of(oppMage), mw.p2ForwardCards, "the named Job and Standard Unit both go");
		assertEquals(List.of(shadowLord), mw.p1ForwardCards, "the sweep names no side");
		verify(ctx).dealDamageToSelf(1);
	}

	@Test
	void shadowLordDealsNoDamageWhenFewerThanThreeBreak() {
		MainWindow mw = new MainWindow();
		CardData shadowLord = makeForward("Shadow Lord", "Earth", 7, 9000);
		CardData oppWarrior = makeJobCard("OppWarrior", "Fire", "Forward", "Warrior");
		CardData oppUnit    = makeJobCard("OppUnit", "Fire", "Forward", "Standard Unit");
		placeP1Forward(mw, shadowLord);
		placeP2Forward(mw, oppWarrior);
		placeP2Forward(mw, oppUnit);

		GameContext ctx = namingContext(mw, "Warrior");
		ActionResolver.parse(SHADOW_LORD_ETB, shadowLord).accept(ctx);

		assertTrue(mw.p2ForwardCards.isEmpty());
		verify(ctx, never()).dealDamageToSelf(anyInt());
	}

	@Test
	void shadowLordBreaksNothingWhenNoJobIsNamed() {
		MainWindow mw = new MainWindow();
		CardData shadowLord = makeForward("Shadow Lord", "Earth", 7, 9000);
		CardData oppUnit    = makeJobCard("OppUnit", "Fire", "Forward", "Standard Unit");
		placeP1Forward(mw, shadowLord);
		placeP2Forward(mw, oppUnit);

		GameContext ctx = namingContext(mw, null);
		ActionResolver.parse(SHADOW_LORD_ETB, shadowLord).accept(ctx);

		assertEquals(List.of(oppUnit), mw.p2ForwardCards,
				"the sweep hangs on the naming; with no answer it does not run half-filtered");
		verify(ctx, never()).dealDamageToSelf(anyInt());
	}

	@Test
	void sephirothDullsOnlyTheOpponentsForwardsAtOrBelowTheCeiling() {
		MainWindow mw = new MainWindow();
		CardData small = makeForward("Small", "Fire", 3, 8000);
		CardData big   = makeForward("Big", "Fire", 3, 9000);
		CardData mine  = makeForward("Mine", "Fire", 3, 5000);
		placeP2Forward(mw, small);
		placeP2Forward(mw, big);
		placeP1Forward(mw, mine);

		ActionResolverFieldAbility.tryParseAllFieldEffect(
				"dull all the Forwards opponent controls with 8000 power or less.")
				.accept(mw.buildGameContext(true));

		assertEquals(CardState.DULL,   mw.p2ForwardStates.get(mw.p2ForwardCards.indexOf(small)),
				"8000 is \"8000 or less\"");
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(mw.p2ForwardCards.indexOf(big)));
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0),
				"the sweep is the opponent's side only, however small its own Forwards are");
	}

	@Test
	void orphanBreaksOnlyCharactersAtTheDoomThreshold() {
		MainWindow mw = new MainWindow();
		CardData three = makeForward("Three", "Dark", 3, 7000);
		CardData two   = makeForward("Two", "Dark", 3, 7000);
		CardData ownThree = makeForward("OwnThree", "Dark", 3, 7000);
		placeP2Forward(mw, three);
		placeP2Forward(mw, two);
		placeP1Forward(mw, ownThree);
		mw.gameState.placeCounters(three, "Doom", 3);
		mw.gameState.placeCounters(two, "Doom", 2);
		mw.gameState.placeCounters(ownThree, "Doom", 3);

		ActionResolverFieldAbility.tryParseAllFieldEffect(
				"Break all Characters with 3 or more Doom Counters placed on them.")
				.accept(mw.buildGameContext(true));

		assertEquals(List.of(two), mw.p2ForwardCards,
				"two counters is short of three; the presence test would have broken it too");
		assertTrue(mw.p1ForwardCards.isEmpty(),
				"\"all Characters\" names no side, so the controller's own counts as well");
	}

	@Test
	void deathgazeBreaksBothCostsAndNothingBetweenOnTheOpponentsSideOnly() {
		MainWindow mw = new MainWindow();
		CardData five  = makeForward("Five", "Wind", 5, 7000);
		CardData ten   = makeForward("Ten", "Wind", 10, 7000);
		CardData seven = makeForward("Seven", "Wind", 7, 7000);
		CardData ownFive = makeForward("OwnFive", "Wind", 5, 7000);
		placeP2Forward(mw, five);
		placeP2Forward(mw, ten);
		placeP2Forward(mw, seven);
		placeP1Forward(mw, ownFive);

		ActionResolverFieldAbility.tryParseAllFieldEffect(
				"Break all the Characters of cost 5 and 10 opponent controls.")
				.accept(mw.buildGameContext(true));

		assertEquals(List.of(seven), mw.p2ForwardCards, "\"5 and 10\" is two costs, not a range");
		assertEquals(List.of(ownFive), mw.p1ForwardCards);
	}

	@Test
	void hurdyReadsTheCostOffTheNumberOfMooglesItsControllerHas() {
		MainWindow mw = new MainWindow();
		placeBackup(mw, makeJobCard("Mog", "Wind", "Backup", "Moogle"), true);
		placeBackup(mw, makeJobCard("Mog Two", "Wind", "Backup", "Moogle"), true);
		CardData oppTwo   = makeForward("OppTwo", "Fire", 2, 7000);
		CardData oppThree = makeForward("OppThree", "Fire", 3, 7000);
		CardData ownTwo   = makeForward("OwnTwo", "Fire", 2, 7000);
		placeP2Forward(mw, oppTwo);
		placeP2Forward(mw, oppThree);
		placeP1Forward(mw, ownTwo);

		ActionResolverFieldAbility.tryParseAllFieldEffect(
				"Dull all the Forwards with a cost equal to the number of Job Moogle you control.")
				.accept(mw.buildGameContext(true));

		assertEquals(CardState.DULL,   mw.p2ForwardStates.get(mw.p2ForwardCards.indexOf(oppTwo)));
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(mw.p2ForwardCards.indexOf(oppThree)));
		assertEquals(CardState.DULL,   mw.p1ForwardStates.get(0),
				"the \"you control\" belongs to the count, so the sweep itself takes both sides");
	}

	@Test
	void feolthanosBreaksTheOpponentsForwardsAndItsControllersBackups() {
		MainWindow mw = new MainWindow();
		CardData oppFwd = makeForward("OppFwd", "Earth", 3, 7000);
		CardData ownFwd = makeForward("OwnFwd", "Earth", 3, 7000);
		CardData oppBackup = makePlainBackup("OppBackup", "Earth", 2);
		CardData ownBackup = makePlainBackup("OwnBackup", "Earth", 2);
		placeP2Forward(mw, oppFwd);
		placeP1Forward(mw, ownFwd);
		placeBackup(mw, oppBackup, false);
		placeBackup(mw, ownBackup, true);

		ActionResolverFieldAbility.tryParseAllFieldEffect(
				"break all the Forwards opponent controls and all the Backups you control.")
				.accept(mw.buildGameContext(true));

		assertTrue(mw.p2ForwardCards.isEmpty(), "the first half: the opponent's Forwards");
		assertEquals(List.of(ownFwd), mw.p1ForwardCards);
		assertNull(mw.p1BackupCards[0], "the second half: the controller's own Backups");
		assertEquals(oppBackup, mw.p2BackupCards[0]);
	}

	@Test
	void aTypeListJoinedByAndIsStillOneSweep() {
		// The two-sided split keys on a control clause ending each half. "Forwards and Monsters
		// opponent controls" has none before its "and", so it must stay one opponent-side sweep.
		GameContext ctx = mock(GameContext.class);
		ActionResolverFieldAbility.tryParseAllFieldEffect(
				"Break all the Forwards and Monsters opponent controls.").accept(ctx);
		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.BREAK),
				eq(true), eq(false), eq(true), eq(true), eq(false),
				isNull(), eq(-1), isNull(), eq(-1), isNull(), isNull(), any(), isNull(),
				isNull(), isNull(), isNull(), isNull());
	}

	// =========================================================================================
	// "[sweep]. They gain …" — 17-017H Sabin, 5-099H Illua. The sweep parsed and the grant after
	// it was dropped. "They" is re-derived by applying the sweep's own filter to the grant.
	// =========================================================================================

	@Test
	void sabinsForwardsGainTheBoostAndSabinIsStillSpared() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Activate all the Forwards other than Sabin you control. "
				+ "They gain +2000 power until the end of the turn.").accept(ctx);
		verify(ctx).applyMassFieldPowerBoost(2000, true, false, false, true, null, -1, null, null, "Sabin");
	}

	@Test
	void illuasForwardsGainHasteAndHerSecondSweepRuns() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Activate all the Forwards you control. They gain Haste until the end of the "
				+ "turn. All the Forwards opponent controls lose 2000 power until the end of the turn.").accept(ctx);
		verify(ctx).applyMassFieldKeywordGrant(EnumSet.of(CardData.Trait.HASTE), true, false, false, true,
				null, -1, null, null);
		verify(ctx).applyMassFieldPowerBoost(eq(-2000), eq(true), eq(false), eq(true), eq(false),
				isNull(), eq(-1), isNull(), isNull(), isNull(), any());
	}

	@Test
	void aSweepFilterTheGrantCannotCarryDeclinesTheGrantReading() {
		// A Job filter has no slot on the power boost, so the grant would reach past the sweep.
		assertNull(ActionResolverFieldAbility.tryParseAllFieldEffectThenTheyGain(
				"Activate all the Job Moogle you control. They gain +1000 power until the end of the turn.", null));
		// The keyword grant takes no exclusion, so a spared card cannot be matched.
		assertNull(ActionResolverFieldAbility.tryParseAllFieldEffectThenTheyGain(
				"Activate all the Forwards other than Sabin you control. They gain Haste until the end of the turn.", null));
		// A quotation other than the attack-twice permission is not guessed at.
		assertNull(ActionResolverFieldAbility.tryParseAllFieldEffectThenTheyGain(
				"Activate all the Forwards you control. Until the end of the turn, they gain "
				+ "\"This Forward cannot be blocked.\"", null));
	}

	@Test
	void hiensCategoryForwardsMayAttackTwice() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("activate all the Category XIV Forwards you control. Until the end of the turn, "
				+ "they gain \"This Forward can attack twice in the same turn.\"").accept(ctx);
		verify(ctx).applyMassFieldMaxAttacks(2, false, true, null, -1, null, "XIV", null);
	}

	@Test
	void theMassAttackTwiceGrantReachesOnlyTheMatchingForwards() {
		MainWindow mw = new MainWindow();
		CardData xiv   = makeCategoryForward("Warrior of XIV", "Fire", "XIV");
		CardData other = makeForward("Bystander", "Fire", 3, 7000);
		mw.placeCardInForwardZone(xiv);
		mw.placeCardInForwardZone(other);

		mw.buildGameContext(true).applyMassFieldMaxAttacks(2, false, true, null, -1, null, "XIV", null);

		assertEquals(2, mw.grantedMaxAttacks.get(xiv));
		assertNull(mw.grantedMaxAttacks.get(other), "not Category XIV");
	}

	// 23-121L Cait Sith: "if you control 5 or more Ice Backups, Freeze all the Backups opponent
	// controls and your opponent discards 1 card." The discard took the text and the freeze was lost.
	@Test
	void caitSithFreezesAndTheOpponentDiscards() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.controlConditionMet(any())).thenReturn(true);
		ActionResolver.parse("if you control 5 or more Ice Backups, Freeze all the Backups opponent controls "
				+ "and your opponent discards 1 card.").accept(ctx);
		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.FREEZE), eq(false), eq(true), eq(false),
				eq(true), eq(false), isNull(), eq(-1), isNull(), eq(-1), isNull(), isNull(), any(), isNull(),
				isNull(), isNull(), isNull(), isNull());
		verify(ctx).forceOpponentDiscard(1);
	}

	@Test
	void aSweepWhoseAndJoinsItsOwnTargetsIsLeftToTheSweep() {
		// 15-097H's "and all the Backups you control" is the sweep's second half, not a new clause.
		assertNull(ActionResolverFieldAbility.tryParseAllFieldEffectAndThen(
				"break all the Forwards opponent controls and all the Backups you control.", null));
	}

	@Test
	void aTailThatDoesNotParseLeavesTheWholeUnclaimed() {
		// 22-105H: "negate all damage dealt to them" has no reading of its own.
		assertNull(ActionResolverFieldAbility.tryParseAllFieldEffectAndThen(
				"activate all the Forwards you control and negate all damage dealt to them.", null));
	}

	@Test
	void aSweepThatMovesCardsIsNotReadBackAsTheSameSet() {
		assertNull(ActionResolverFieldAbility.tryParseAllFieldEffectThenTheyGain(
				"Break all the Forwards opponent controls. They gain +1000 power until the end of the turn.", null));
	}

	// =========================================================================================
	// 27-048R Seven and 16-058R Fina: "Choose 1 auto-ability triggered from a Forward [of cost 5
	// or less]. Cancel its effect." The compound fallback used to read the second sentence alone.
	// =========================================================================================

	private static StackEntry autoEntryFrom(CardData from, boolean isP1) {
		AutoAbility aa = CardData.parseAutoAbilities(
				"When " + from.name() + " enters the field, draw 1 card.").get(0);
		return new StackEntry(from, null, aa, isP1, 0, false, null, false, false, 0, 0);
	}

	@SuppressWarnings("unchecked")
	private static Predicate<StackEntry> cancelFilterOf(String text) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(true);
		Consumer<GameContext> effect = ActionResolver.parse(text);
		assertNotNull(effect, text);
		effect.accept(ctx);
		ArgumentCaptor<Predicate<StackEntry>> filter = ArgumentCaptor.forClass(Predicate.class);
		verify(ctx).cancelFilteredAbilityOnStack(filter.capture(), any(), eq(false));
		return filter.getValue();
	}

	@Test
	void sevenCancelsOnlyAnAutoAbilityFromACheapEnoughForward() {
		Predicate<StackEntry> eligible = cancelFilterOf(
				"Choose 1 auto-ability triggered from a Forward of cost 5 or less. Cancel its effect.");
		assertTrue(eligible.test(autoEntryFrom(makeForward("Cheap", "Fire", 5, 7000), false)));
		assertFalse(eligible.test(autoEntryFrom(makeForward("Dear", "Fire", 6, 7000), false)),
				"cost 6 is over the ceiling");
		assertFalse(eligible.test(autoEntryFrom(makePlainBackup("Backup", "Fire", 2), false)),
				"a Backup's auto-ability is not one triggered from a Forward");
		assertFalse(eligible.test(new StackEntry(makeForward("Caster", "Fire", 2, 7000),
						CardData.parseActionAbilities("《1》: Draw 1 card.").get(0), false)),
				"an action ability is not an auto-ability");
	}

	@Test
	void finaCancelsAnyForwardsAutoAbilityAndKeepsHerUseRestriction() {
		String text = "Choose 1 auto-ability triggered from a Forward. Cancel its effect. "
				+ "You can only use this ability if you control 4 or more Wind Backups and if Fina is in your hand.";
		Predicate<StackEntry> eligible = cancelFilterOf(text);
		assertTrue(eligible.test(autoEntryFrom(makeForward("Any", "Fire", 9, 7000), false)));

		ActionAbility ab = CardData.parseActionAbilities("《Wind》《Wind》: " + text).get(0);
		assertTrue(ab.whileCardInHand());
		assertNotNull(ab.controlCondition(),
				"the Wind Backup requirement used to be dropped for an in-hand ability");
	}

	@Test
	void finaCannotBeUsedFromHandWithoutHerWindBackups() {
		MainWindow mw = new MainWindow();
		String text = "《Wind》《Wind》: Choose 1 auto-ability triggered from a Forward. Cancel its effect. "
				+ "You can only use this ability if you control 4 or more Wind Backups and if Fina is in your hand.";
		ActionAbility ab = CardData.parseActionAbilities(text).get(0);
		assertFalse(mw.controlConditionMet(ab.controlCondition(), true), "no Backups at all");
		for (int i = 0; i < 4; i++) placeBackup(mw, makePlainBackup("Wind" + i, "Wind", 2), true);
		assertTrue(mw.controlConditionMet(ab.controlCondition(), true), "four Wind Backups");
	}

	// =========================================================================================
	// 16-089H Zack: "play 1 Category VII Character from your hand onto the field. If its cost is 5
	// or more, Zack deals you 1 point of damage." The play used to be read alone and the drawback
	// dropped, leaving him stronger than his printing.
	// =========================================================================================

	private static final String ZACK_16_089H =
			"play 1 Category VII Character from your hand onto the field. "
			+ "If its cost is 5 or more, Zack deals you 1 point of damage.";

	/** Resolves Zack's text against a mock whose play puts down {@code played} (or nothing). */
	private static GameContext resolveZackPlaying(CardData played) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.playCharacterFromHand(anyBoolean(), anyBoolean(), anyBoolean(), anyInt(), any(),
				anyInt(), any(), any(), any(), any(), any(), anyBoolean(), any(), anyBoolean(), any()))
				.thenReturn(played);
		Consumer<GameContext> effect = ActionResolver.parse(ZACK_16_089H, makeForward("Zack", "Earth", 3, 7000));
		assertNotNull(effect);
		effect.accept(ctx);
		return ctx;
	}

	@Test
	void zackTakesTheDamageWhenThePlayedCardCostsFiveOrMore() {
		verify(resolveZackPlaying(makeForward("Dear", "Earth", 5, 9000))).dealDamageToSelf(1);
	}

	@Test
	void zackTakesNoDamageForACheaperCard() {
		verify(resolveZackPlaying(makeForward("Cheap", "Earth", 4, 7000)), never()).dealDamageToSelf(anyInt());
	}

	@Test
	void zackTakesNoDamageWhenNothingWasPlayed() {
		// The play is optional; declining it leaves no card whose cost could be measured.
		verify(resolveZackPlaying(null), never()).dealDamageToSelf(anyInt());
	}

	@Test
	void zackPlaysWithTheCategoryFilterStillApplied() {
		GameContext ctx = resolveZackPlaying(null);
		verify(ctx).playCharacterFromHand(eq(true), eq(true), eq(true), eq(-1), isNull(), eq(-1),
				isNull(), isNull(), eq("VII"), isNull(), isNull(), eq(false), isNull(), eq(false), isNull());
	}

	@Test
	void theRealPlayReportsTheCardItPutDown() {
		MainWindow mw = new MainWindow();
		CardData inHand = makeForward("Hand Card", "Earth", 5, 7000);
		// P2's seat is the AI's, which plays the first eligible card without a dialog.
		mw.gameState.getP2Hand().add(inHand);
		CardData played = mw.buildGameContext(false).playCharacterFromHand(true, true, true, -1, null, -1,
				null, null, null, null, null, false, null, false, null);
		assertSame(inHand, played);
		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c == inHand));
		assertNull(mw.buildGameContext(false).playCharacterFromHand(true, true, true, -1, null, -1,
				null, null, null, null, null, false, null, false, null), "nothing left to play");
	}

	// =========================================================================================
	// A Summon's leading casting rule ("the cost to cast X is reduced by …", "You can only cast X
	// during your turn", …) is enforced when it is cast, and summonEffect() now leaves it out.
	// In front of the effect it defeated anchored parsers: Zalera and Alexander never offered their
	// choice, Hecatoncheir resolved nothing, and Zodiark's board wipe needed its cost condition.
	// =========================================================================================

	@Test
	void aLeadingCastRuleIsNotPartOfTheSummonsEffect() {
		CardData zalera = makeSummon("Zalera, the Death Seraph", "Ice", 4,
				"You can only cast Zalera, the Death Seraph during your turn.[[br]]Select 1 of the 2 following "
				+ "actions. [[br]]\"Choose 1 Forward. Break it.\" [[br]]\"Draw 1 card.\"");
		assertTrue(zalera.summonEffect().startsWith("Select 1 of the 2 following actions."), zalera.summonEffect());
		assertEquals("SelectFollowingActions", ActionResolver.matchedPatternName(zalera.summonEffect(), zalera));
	}

	@Test
	void everyLeadingCastRuleIsStripped() {
		CardData madeen = makeSummon("Madeen", "Light", 6, "You can only cast Madeen during your turn.[[br]]"
				+ "If you have received 5 points of damage or more, the cost required to cast Madeen is reduced by 2."
				+ "[[br]]Deal 8000 damage to all the Forwards opponent controls.");
		assertEquals("Deal 8000 damage to all the Forwards opponent controls.", madeen.summonEffect());
	}

	@Test
	void aCostConditionNoLongerGatesTheEffect() {
		CardData zodiark = makeSummon("Zodiark, Keeper of Precepts", "Dark", 6, "If you control a Dark Forward, "
				+ "the cost to cast Zodiark, Keeper of Precepts is reduced by 3.[[br]] Break all the Forwards "
				+ "opponent controls.");
		assertEquals("Break all the Forwards opponent controls.", zodiark.summonEffect());
	}

	@Test
	void anEffectThatMentionsCastingIsKept() {
		// Past tense, and after the effect: this is the Summon's own payoff, not a casting rule.
		String text = "Choose 1 Forward. Deal it 9000 damage. If the cost to cast Bahamut was paid with CP of 3 "
				+ "or more different Elements, deal it 12000 damage instead.";
		assertEquals(text, makeSummon("Bahamut", "Fire", 6, text).summonEffect());
	}

	@Test
	void theDiscardNoLongerTakesTheEffectInFrontOfIt() {
		// 24-026H Zalera's options and 23-117L Chaos's payoff ran the discard alone.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Your opponent selects 1 Forward of cost 5 or more they control. Put it into the "
				+ "Break Zone. Your opponent discards 1 card.").accept(ctx);
		verify(ctx).opponentSelectsOwnCharacters(eq(1), eq(false), isNull(), isNull(), isNull(), eq(5), eq("more"),
				eq(true), eq(false), eq(false), any());
		verify(ctx).forceOpponentDiscard(1);
	}

	// =========================================================================================
	// "If you paid the extra cost, … instead" where "instead" does not close the text. The paid
	// branch was read as an addition, so the base ran and the upgrade was dropped: 24-106H
	// Leviathan's opponent put 1 card into the Break Zone, not up to 2, and 8-060L Fina still
	// selected 1 action, not 2.
	// =========================================================================================

	@Test
	void aMidTextInsteadReplacesTheBase() {
		assertEquals("Your opponent selects up to 2 Forwards and/or Monsters they control "
				+ "(select as many as possible). Put them into the Break Zone.",
				ActionResolver.applyExtraCostPaid("Your opponent selects 1 Forward or Monster they control. "
						+ "Put it into the Break Zone. If you paid the extra cost, your opponent selects up to 2 "
						+ "Forwards and/or Monsters they control instead (select as many as possible). "
						+ "Put them into the Break Zone."));
	}

	@Test
	void finasPaidBranchSelectsBothActions() {
		String paid = ActionResolver.applyExtraCostPaid("select 1 of the 2 following actions. If you paid the "
				+ "extra cost, select 2 of the 2 following actions instead. \"Deal 5000 damage to all the "
				+ "Forwards opponent controls.\" \"Activate all the Characters you control.\"");
		assertTrue(paid.startsWith("Select 2 of the 2 following actions."), paid);
		assertFalse(paid.toLowerCase().contains("select 1"), "the base count is replaced, not kept");
	}

	@Test
	void anInsteadThatClosesTheTextIsUnchanged() {
		assertEquals("Break all the Forwards of cost 3 or less.",
				ActionResolver.applyExtraCostPaid("Break all the Forwards of cost 2 or less. If you paid the "
						+ "extra cost, break all the Forwards of cost 3 or less instead."));
	}

	// =========================================================================================
	// 28-001R Ursula: "When Ursula enters the field, you may pay 《Fire》. When you do so, choose 1
	// Forward. Deal it 4000 damage." The payment dialog was told only "1 CP" and took any Element;
	// every optional element cost paid through it (mayPayElementCpToEffect, mayPayCostToEffect,
	// mayPayCostOrElse, mayPayToReplayAbility) had the same hole, and so did the AI's payment.
	// =========================================================================================

	@Test
	void aPayRunNamesTheElementsItInsistsOn() {
		assertEquals(Map.of("Fire", 1), AutoAbilityTriggers.payRunElementNeeds("《Fire》"));
		assertEquals(Map.of("Wind", 3), AutoAbilityTriggers.payRunElementNeeds("《Wind》《Wind》《Wind》《2》"));
		assertTrue(AutoAbilityTriggers.payRunElementNeeds("《2》").isEmpty());
		assertTrue(AutoAbilityTriggers.payRunElementNeeds("《X》").isEmpty());
	}

	@Test
	void anOffElementCardDoesNotPayAnElementCost() {
		Map<String, Integer> fire = Map.of("Fire", 1);
		CardData water = makePlainBackup("Water Backup", "Water", 2);
		CardData flame = makePlainBackup("Fire Backup", "Fire", 2);
		assertFalse(CpPaymentUtils.elementNeedsMet(List.of(water), List.of(), fire), "Water is not Fire");
		assertTrue(CpPaymentUtils.elementNeedsMet(List.of(flame), List.of(), fire));
		assertTrue(CpPaymentUtils.elementNeedsMet(List.of(), List.of(makeForward("Fire Card", "Fire", 3, 7000)), fire),
				"a discarded Fire card pays it too");
		assertTrue(CpPaymentUtils.elementNeedsMet(List.of(water), List.of(), Map.of()), "no element named");
	}

	@Test
	void aMultiElementCardFillsWhicheverNeedIsShort() {
		Map<String, Integer> needs = Map.of("Fire", 1, "Ice", 1);
		CardData both = makePlainBackup("Both", "Fire/Ice", 2);
		CardData fire = makePlainBackup("Fire", "Fire", 2);
		assertTrue(CpPaymentUtils.elementNeedsMet(List.of(fire, both), List.of(), needs),
				"the Fire/Ice card goes to Ice once Fire is covered");
	}

	@Test
	void theAiWillNotPayAnElementCostOffElement() {
		MainWindow mw = new MainWindow();
		CardData water = makePlainBackup("Water Backup", "Water", 2);
		placeBackup(mw, water, false);

		assertEquals(0, mw.autoAbilityTriggers.aiPayCp(false, 1, Map.of("Fire", 1)));
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0], "nothing spent on a cost it cannot finish");
	}

	@Test
	void theAiPaysAnElementCostWithTheMatchingBackup() {
		MainWindow mw = new MainWindow();
		placeBackup(mw, makePlainBackup("Water Backup", "Water", 2), false);
		placeBackup(mw, makePlainBackup("Fire Backup", "Fire", 2), false);

		assertEquals(1, mw.autoAbilityTriggers.aiPayCp(false, 1, Map.of("Fire", 1)));
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0], "the Water Backup is left alone");
		assertEquals(CardState.DULL, mw.p2BackupStates[1], "the Fire Backup pays");
	}

	// =========================================================================================
	// 15-052C Chocobo: "Choose 1 Forward forming a party."
	// =========================================================================================

	@Test
	void onlyAForwardAttackingInAPartyIsOffered() {
		MainWindow mw = new MainWindow();
		CardData a = makeForward("A", "Wind", 2, 5000);
		CardData b = makeForward("B", "Wind", 2, 5000);
		CardData idle = makeForward("Idle", "Wind", 2, 5000);
		placeP1Forward(mw, a);
		placeP1Forward(mw, b);
		placeP1Forward(mw, idle);
		String text = "Choose 1 Forward forming a party. It gains +2000 power until the end of the turn.";
		TargetSpec spec = ActionResolver.targetSpec(text, null);
		assertNotNull(spec);

		GameContextImpl ctx = new GameContextImpl(mw, true, false);
		assertTrue(ctx.eligibleCharacters(spec).isEmpty(), "no attack, so no party");

		mw.p1DeclaredAttackers.add(a);
		assertTrue(ctx.eligibleCharacters(spec).isEmpty(), "a lone attacker is not a party");

		mw.p1DeclaredAttackers.add(b);
		assertEquals(Set.of(0, 1), ctx.eligibleCharacters(spec).stream()
				.map(ForwardTarget::idx).collect(java.util.stream.Collectors.toSet()),
				"the two party members, and not the Forward standing back");
	}

	// =========================================================================================
	// 3-082R Scarmiglione: "When Scarmiglione is put from the field into the Break Zone during
	// this turn, return Scarmiglione to the field. It gains +2000 power until the end of the turn."
	// =========================================================================================

	private static final String SCARMIGLIONE_EFFECT =
			"When Scarmiglione is put from the field into the Break Zone during this turn, "
			+ "return Scarmiglione to the field. It gains +2000 power until the end of the turn.";

	@Test
	void scarmiglioneComesBackOnceWhenBrokenAfterUsingTheAbility() {
		MainWindow mw = new MainWindow();
		CardData scar = makeForward("Scarmiglione", "Earth", 4, 7000);
		placeP1Forward(mw, scar);

		Consumer<GameContext> effect = ActionResolver.parse(SCARMIGLIONE_EFFECT, scar);
		assertNotNull(effect);
		effect.accept(mw.buildGameContext(true));
		assertEquals(List.of(scar), mw.p1ForwardCards, "using the ability changes nothing yet");
		assertEquals(0, mw.p1ForwardPowerBoost.get(0), "\"It\" is the returned card, not this one");

		mw.breakP1Forward(0);
		assertEquals(List.of(scar), mw.p1ForwardCards, "broken, and returned by its own trigger");
		assertEquals(2000, mw.p1ForwardPowerBoost.get(0));
		assertFalse(mw.gameState.getP1BreakZone().contains(scar));

		mw.breakP1Forward(0);
		assertTrue(mw.p1ForwardCards.isEmpty(), "one activation, one return");
		assertTrue(mw.gameState.getP1BreakZone().contains(scar));
	}

	@Test
	void scarmiglioneStaysInTheBreakZoneWhenTheAbilityWasNotUsed() {
		MainWindow mw = new MainWindow();
		CardData scar = makeForward("Scarmiglione", "Earth", 4, 7000);
		placeP1Forward(mw, scar);
		mw.breakP1Forward(0);
		assertTrue(mw.p1ForwardCards.isEmpty());
	}

	@Test
	void scarmiglionesReturnWaitsOnTheStackAfterHeBreaks() {
		MainWindow mw = new MainWindow();
		CardData scar = makeForward("Scarmiglione", "Earth", 4, 7000);
		placeP2Forward(mw, scar);
		ActionResolver.parse(SCARMIGLIONE_EFFECT, scar).accept(mw.buildGameContext(false));

		mw.breakP2Forward(0);
		assertTrue(mw.p2ForwardCards.isEmpty(), "the return waits on the Stack");
		assertTrue(mw.gameState.getP2BreakZone().contains(scar));
		assertEquals(1, mw.gameState.getStack().size());
		StackEntry entry = mw.gameState.getStack().get(0);
		assertSame(scar, entry.source());
		assertFalse(entry.isP1(), "controlled by the player who used the ability");
		assertEquals("return Scarmiglione to the field. It gains +2000 power until the end of the turn.",
				entry.autoAbility().effectText());

		resolveStack(mw);
		assertEquals(List.of(scar), mw.p2ForwardCards);
		assertEquals(2000, mw.p2ForwardPowerBoost.get(0));
	}

	@Test
	void scarmiglioneStaysGoneWhenHeLeavesTheBreakZoneBeforeHisReturnResolves() {
		MainWindow mw = new MainWindow();
		CardData scar = makeForward("Scarmiglione", "Earth", 4, 7000);
		placeP2Forward(mw, scar);
		ActionResolver.parse(SCARMIGLIONE_EFFECT, scar).accept(mw.buildGameContext(false));

		mw.breakP2Forward(0);
		mw.gameState.getP2BreakZone().remove(scar);
		mw.gameState.addToPermanentRfp(scar, false);
		resolveStack(mw);
		assertTrue(mw.p2ForwardCards.isEmpty(), "nothing left in the Break Zone to return");
	}

    // =========================================================================================

	// =========================================================================================
	// 17-084C Lorenzo: "When Lorenzo attacks, until the end of the turn, Lorenzo doubles its power
	// and gains "When Lorenzo deals damage to your opponent, choose 1 Character in your Break
	// Zone. Add it to your hand."" The Choose chain used to claim the quotation and salvage a card
	// on every attack; the doubling and the damage condition were both dropped.
	// =========================================================================================

	private static final String LORENZO_ATTACK_EFFECT =
			"until the end of the turn, Lorenzo doubles its power and gains \"When Lorenzo deals damage "
			+ "to your opponent, choose 1 Character in your Break Zone. Add it to your hand.\"";

	@Test
	void lorenzoDoublesAndGainsTheDamageTriggerInsteadOfSalvagingOnAttack() {
		MainWindow mw = new MainWindow();
		CardData lorenzo = makeForward("Lorenzo", "Earth", 4, 7000);
		placeP1Forward(mw, lorenzo);
		CardData buried = makeForward("Buried", "Earth", 2, 5000);
		mw.gameState.getIdentity().put(buried, true);
		mw.gameState.getP1BreakZone().add(buried);

		Consumer<GameContext> effect = ActionResolver.parse(LORENZO_ATTACK_EFFECT, lorenzo);
		assertNotNull(effect);
		assertEquals("UntilEotDoublesPowerAndQuoted",
				ActionResolver.fullDescription(LORENZO_ATTACK_EFFECT, lorenzo));
		effect.accept(mw.buildGameContext(true));

		assertEquals(14000, mw.effectiveP1ForwardPower(0), "7000 doubled");
		assertTrue(mw.gameState.getP1BreakZone().contains(buried),
				"attacking alone salvages nothing: that waits on damage to the opponent");
		AutoAbility granted = mw.effectiveAutoAbilities(lorenzo).stream()
				.filter(fa -> fa.trigger().equals("deals damage to opponent"))
				.findFirst().orElse(null);
		assertNotNull(granted, "the quoted trigger is Lorenzo's until the end of the turn");
		assertNotNull(ActionResolver.parse(granted.effectText(), lorenzo),
				"and what it does when it fires is readable");
	}

	@Test
	void lorenzosPrintedAttackAbilitiesBothParse() {
		CardData lorenzo = makeForward("Lorenzo", "Earth", 4, 7000);
		List<AutoAbility> autos = CardData.parseAutoAbilities(
				"When Lorenzo attacks, Lorenzo will not activate during your next Active Phase.[[br]]   "
				+ "When Lorenzo attacks, " + LORENZO_ATTACK_EFFECT);
		assertEquals(2, autos.size());
		for (AutoAbility fa : autos) {
			assertEquals("attacks", fa.trigger());
			assertNotNull(ActionResolver.parse(fa.effectText(), lorenzo), fa.effectText());
		}
		assertEquals("UntilEotDoublesPowerAndQuoted",
				ActionResolver.fullDescription(autos.get(1).effectText(), lorenzo));
	}

    // =========================================================================================

	// =========================================================================================
	// Warp cards whose counter-removal ability triggers "only if [Self] is removed from the game
	// and if a Warp Counter is placed on [Self]" — 23-050H Noel, 23-060L Vincent, 24-048L Tidus,
	// 29-086H Shadow. Three gaps stacked: the restriction was left in the effect text, where
	// tryParseRemoveNamedFromGame read it as a card to remove; nothing walked the Warp zone for
	// triggers, so the abilities never fired from the one place they work; and Tidus's subject,
	// "any player's card other than Card Name Tidus", matched nothing.
	// =========================================================================================

	private static final String WARP_NOEL_TEXT =
			"Warp 3 -- 《Wind》[[br]]   Haste First Strike[[br]]   At the beginning of the Attack Phase "
			+ "during each of your turns, remove 1 Warp Counter from Noel for each Category XIII "
			+ "Character you control. This effect will trigger only if Noel is removed from the game "
			+ "and if a Warp Counter is placed on Noel.";
	private static final String WARP_VINCENT_TEXT =
			"Warp 6 -- 《Earth》[[br]]   When a Category VII Forward enters your field, remove 1 Warp "
			+ "Counter from Vincent. This effect will trigger only if Vincent is removed from the game "
			+ "and if a Warp Counter is placed on Vincent.[[br]]   When Vincent enters the field, "
			+ "choose up to 1 Forward and up to 1 Backup. Break the former. If Vincent enters the "
			+ "field due to Warp, also break the latter.";
	private static final String WARP_TIDUS_TEXT =
			"Warp 5 -- 《0》[[br]]When a Warp Counter is removed from any player's card other than Card "
			+ "Name Tidus, remove 1 Warp Counter from Tidus. This effect will trigger only if Tidus is "
			+ "removed from the game and if a Warp Counter is placed on Tidus.";
	private static final String SHADOW_WARP_TEXT =
			"Warp 3 -- 《Lightning》[[br]]At the beginning of Main Phase 1 during each of your turns, you "
			+ "may remove 2 Warp Counters from Shadow. If you do so, you cannot cast any cards during "
			+ "this turn and you skip Attack Phase in this turn. This effect will trigger only if "
			+ "Shadow is removed from the game and if a Warp Counter is placed on Shadow.";

	/** A Forward carrying the auto abilities {@code text} prints, in {@code category}. */
	private static CardData makeWarpCard(String name, String category, String text) {
		return new CardData(null, name, "Wind", 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, category, null, text);
	}

	private static CardData warpIn(MainWindow mw, CardData card, boolean isP1, int counters) {
		mw.gameState.getIdentity().put(card, isP1);
		if (isP1) mw.gameState.addToP1WarpZone(card, counters);
		else      mw.gameState.addToP2WarpZone(card, counters);
		return card;
	}

	@Test
	void theWarpRestrictionIsLiftedOutOfTheEffectText() {
		for (String text : List.of(WARP_NOEL_TEXT, WARP_VINCENT_TEXT, WARP_TIDUS_TEXT, SHADOW_WARP_TEXT)) {
			AutoAbility fa = CardData.parseAutoAbilities(text).stream()
					.filter(a -> !a.rfpConditionCard().isEmpty()).findFirst().orElse(null);
			assertNotNull(fa, text);
			assertFalse(fa.effectText().contains("trigger only"), fa.effectText());
			assertNotEquals("RemoveNamedFromGame",
					ActionResolver.matchedPatternName(fa.effectText(), makeWarpCard(fa.rfpConditionCard(), null, "")));
		}
	}

	@Test
	void noelThawsFromTheWarpZoneOnePerCategoryThirteenCharacter() {
		MainWindow mw = new MainWindow();
		CardData noel = warpIn(mw, makeWarpCard("Noel", "XIII", WARP_NOEL_TEXT), true, 3);
		placeP1Forward(mw, makeCategoryForward("Serah", "Wind", "XIII"));
		placeP1Forward(mw, makeCategoryForward("Hope", "Wind", "XIII"));
		placeP1Forward(mw, makeCategoryForward("Other", "Wind", "X"));

		fireAndResolve(mw, () -> mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfAttackPhase(true));

		assertEquals(1, warpCounters(mw, noel, true), "two Category XIII Characters, two counters");
	}

	@Test
	void noelsWarpAbilityIsSilentOnceHeIsOnTheField() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeWarpCard("Noel", "XIII", WARP_NOEL_TEXT));
		int before = mw.gameState.getStack().size();
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfAttackPhase(true);
		assertEquals(before, mw.gameState.getStack().size());
	}

	@Test
	void vincentThawsWhenACategorySevenForwardEntersHisOwnersField() {
		MainWindow mw = new MainWindow();
		CardData vincent = warpIn(mw, makeWarpCard("Vincent", "VII", WARP_VINCENT_TEXT), true, 6);

		// Placing the Forward is what fires its entry triggers; the watchers ride along.
		CardData tifa = makeCategoryForward("Tifa", "Earth", "VII");
		fireAndResolve(mw, () -> placeP1Forward(mw, tifa));
		assertEquals(5, warpCounters(mw, vincent, true));

		CardData other = makeCategoryForward("Other", "Earth", "X");
		fireAndResolve(mw, () -> placeP1Forward(mw, other));
		assertEquals(5, warpCounters(mw, vincent, true), "not Category VII");
	}

	@Test
	void tidusAnswersAnyPlayersWarpRemovalButNotHisOwn() {
		MainWindow mw = new MainWindow();
		CardData tidus = warpIn(mw, makeWarpCard("Tidus", "X", WARP_TIDUS_TEXT), true, 5);
		CardData theirs = warpIn(mw, makeWarpCard("Theirs", null, ""), false, 3);

		fireAndResolve(mw, () -> mw.buildGameContext(false).removeWarpCountersFromNamed("Theirs", 1));
		assertEquals(2, warpCounters(mw, theirs, false));
		assertEquals(4, warpCounters(mw, tidus, true), "the opponent's card counts: \"any player's\"");

		int before = mw.gameState.getStack().size();
		mw.buildGameContext(true).removeWarpCountersFromNamed("Tidus", 1);
		assertEquals(3, warpCounters(mw, tidus, true));
		assertEquals(before, mw.gameState.getStack().size(),
				"\"other than Card Name Tidus\": his own removal must not trigger him again");
	}

	/** P1's real context, answering Shadow's "you may" with {@code accept} rather than a dialog. */
	private static GameContext mayContext(MainWindow mw, boolean accept) {
		GameContext ctx = mock(GameContext.class,
				org.mockito.AdditionalAnswers.delegatesTo(mw.buildGameContext(true)));
		doReturn(accept).when(ctx).promptYouMay(anyString());
		return ctx;
	}

	private static Consumer<GameContext> shadowWarpEffect(CardData shadow) {
		AutoAbility fa = CardData.parseAutoAbilities(SHADOW_WARP_TEXT).get(0);
		Consumer<GameContext> effect = ActionResolver.parse(fa.effectText(), shadow);
		assertNotNull(effect, fa.effectText());
		return effect;
	}

	@Test
	void shadowPaysForTwoCountersWithItsCastsAndItsAttackPhase() {
		MainWindow mw = new MainWindow();
		CardData shadow = warpIn(mw, makeWarpCard("Shadow", null, SHADOW_WARP_TEXT), true, 3);

		shadowWarpEffect(shadow).accept(mayContext(mw, true));

		assertEquals(1, warpCounters(mw, shadow, true));
		assertTrue(mw.p1Turn.cannotCastThisTurn);
		assertTrue(mw.consumePhaseSkip(true, GameState.GamePhase.ATTACK),
				"this turn's Attack Phase is marked to be skipped");
	}

	@Test
	void shadowDecliningCostsNothing() {
		MainWindow mw = new MainWindow();
		CardData shadow = warpIn(mw, makeWarpCard("Shadow", null, SHADOW_WARP_TEXT), true, 3);

		shadowWarpEffect(shadow).accept(mayContext(mw, false));

		assertEquals(3, warpCounters(mw, shadow, true));
		assertFalse(mw.p1Turn.cannotCastThisTurn);
		assertFalse(mw.consumePhaseSkip(true, GameState.GamePhase.ATTACK));
	}

	@Test
	void shadowIsNotOfferedTheBargainWithOneCounterLeft() {
		MainWindow mw = new MainWindow();
		CardData shadow = warpIn(mw, makeWarpCard("Shadow", null, SHADOW_WARP_TEXT), true, 1);
		GameContext ctx = mayContext(mw, true);

		shadowWarpEffect(shadow).accept(ctx);

		verify(ctx, never()).promptYouMay(anyString());
		assertEquals(1, warpCounters(mw, shadow, true));
		assertFalse(mw.p1Turn.cannotCastThisTurn);
	}

    // =========================================================================================

	// =========================================================================================
	// Field cost reductions on borrowed casts. 29-008L Zidane's two removed cards are cast out of
	// the removed-from-game zone, priced by their PlayableEntry — which knew only its own discount,
	// so Sterne Leonis's "The cost required to cast your Forwards is reduced by 1" never reached
	// them. MainWindow.borrowedCastCost applies the field's reductions on top, as a hand cast gets.
	// =========================================================================================

	private static final String STERNE_LEONIS_TEXT =
			"The cost required to cast your Forwards is reduced by 1 (it cannot become 0).[[br]]   "
			+ "Remove 4 Forwards in the Break Zone from the game: Select 1 of the 3 following actions."
			+ "[[br]]   \"Choose 1 Forward. Deal it 7000 damage.\" \"Choose 1 Monster. Break it.\" "
			+ "\"Until the end of the turn, all the Forwards you control gain +4000 power and Brave.\"";

	/** Zidane's removal for {@code isP1}, with {@code deck} on top of their deck in order. */
	private static void zidaneRemoves(MainWindow mw, boolean isP1, List<CardData> deck) {
		for (CardData c : deck) {
			mw.gameState.getIdentity().put(c, isP1);
			(isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).add(c);
		}
		mw.buildGameContext(isP1).removeTopCardsOfDeckFromGameCastableThisTurn(deck.size(), null, 0, false);
	}

	@Test
	void sterneLeonisDiscountsZidanesRemovedForwards() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeCostTextForward("Sterne Leonis", "Fire", 5, STERNE_LEONIS_TEXT));
		CardData forward = makeForward("Removed Forward", "Fire", 3, 7000);
		CardData summon  = makeJobCard("Removed Summon", "Fire", "Summon", null);
		zidaneRemoves(mw, true, List.of(forward, summon));

		assertEquals(2, mw.borrowedCastCost(forward, mw.bzPlayableP1.get(forward), true),
				"3, reduced by 1 — as it would be from hand");
		assertEquals(3, mw.borrowedCastCost(summon, mw.bzPlayableP1.get(summon), true),
				"\"your Forwards\": a Summon is not discounted");
	}

	@Test
	void sterneLeonisCannotTakeABorrowedForwardToZero() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeCostTextForward("Sterne Leonis", "Fire", 5, STERNE_LEONIS_TEXT));
		CardData one = makeForward("One", "Fire", 1, 3000);
		zidaneRemoves(mw, true, List.of(one));

		assertEquals(1, mw.borrowedCastCost(one, mw.bzPlayableP1.get(one), true), "(it cannot become 0)");
	}

	@Test
	void theOpponentsSterneLeonisDoesNotDiscountYourBorrowedForwards() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeCostTextForward("Sterne Leonis", "Fire", 5, STERNE_LEONIS_TEXT));
		CardData forward = makeForward("Removed Forward", "Fire", 3, 7000);
		zidaneRemoves(mw, true, List.of(forward));

		assertEquals(3, mw.borrowedCastCost(forward, mw.bzPlayableP1.get(forward), true));
	}

	@Test
	void theCpusBorrowedForwardsGetItsOwnSterneLeonisDiscount() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeCostTextForward("Sterne Leonis", "Fire", 5, STERNE_LEONIS_TEXT));
		CardData forward = makeForward("Removed Forward", "Fire", 3, 7000);
		zidaneRemoves(mw, false, List.of(forward));

		assertEquals(2, mw.borrowedCastCost(forward, mw.bzPlayableP2.get(forward), false));
	}

	// =========================================================================================

	// The CPU's own hand casts had the same gap from a different direction: it planned and paid the
	// printed cost, so no field reduction ever reached a P2 cast. CostCalculator.castCostFor prices
	// them the way P1's hand is priced.

	@Test
	void theCpusHandForwardsGetItsOwnSterneLeonisDiscountOnly() {
		MainWindow mw = new MainWindow();
		CardData forward = makeForward("Hand Forward", "Wind", 3, 7000);
		CardData summon  = makeJobCard("Hand Summon", "Wind", "Summon", null);
		assertEquals(3, mw.castCostFor(forward, false), "no reduction on the field");

		placeP1Forward(mw, makeCostTextForward("Sterne Leonis", "Fire", 5, STERNE_LEONIS_TEXT));
		assertEquals(3, mw.castCostFor(forward, false), "P1's Sterne Leonis discounts P1's Forwards");

		placeP2Forward(mw, makeCostTextForward("Sterne Leonis", "Fire", 5, STERNE_LEONIS_TEXT));
		assertEquals(2, mw.castCostFor(forward, false));
		assertEquals(3, mw.castCostFor(summon, false), "a Summon is not one of \"your Forwards\"");
	}

	@Test
	void theCpuCastsAForwardOnlyItsSterneLeonisMakesAffordable() {
		// Two Wind Backups and nothing else to discard: 2 CP, for a Forward printed at 3.
		MainWindow mw = new MainWindow();
		placeBackup(mw, makePlainBackup("Wind A", "Wind", 2), false);
		placeBackup(mw, makePlainBackup("Wind B", "Wind", 2), false);
		mw.gameState.getP2Hand().add(makeForward("Hand Forward", "Wind", 3, 7000));
		ComputerPlayer cpu = new ComputerPlayer(mw);
		assertFalse(cpu.hasLegalHandCast(), "3 CP needed, 2 available");

		placeP2Forward(mw, makeCostTextForward("Sterne Leonis", "Fire", 5, STERNE_LEONIS_TEXT));
		assertTrue(cpu.hasLegalHandCast(), "the discount brings it to 2, which the Backups cover");
	}

    // =========================================================================================

	// =========================================================================================
	// Choices a remote player makes as their effect resolves. Deck searches and Break Zone choices
	// asked the local player in a dialog and told nobody, while the other client answered for the
	// remote seat with the AI's random pick — so a search, or a "choose 1 … in your Break Zone",
	// could move one card on the searching player's screen and a different one on the other.
	// Each now goes through decide(): these deliver the remote answer first, as the wire would,
	// and check that exactly that card moved.
	// =========================================================================================

	private static void remoteAnswered(RemoteOpponent remote, ChoiceKind kind, Integer... answer) {
		remote.onActionReceived(RemoteOpponent.choiceAction(kind, List.of(answer)));
	}

	@Test
	void aRemoteBreakZoneChoiceTakesTheCardTheyPicked() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		List<CardData> bz = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			CardData c = makeForward("Salvage " + i, "Earth", 2, 5000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2BreakZone().add(c);
			bz.add(c);
		}
		// Packed from their seat, where their Break Zone is their own side.
		remoteAnswered(remote, ChoiceKind.BREAK_ZONE_TARGETS,
				new ForwardTarget(true, 4, ForwardTarget.CardZone.BREAK_ZONE).choiceCode());

		ActionResolver.parse("Choose 1 Forward or Backup in your Break Zone. Add it to your hand.", null)
				.accept(mw.buildGameContext(false));

		assertEquals(List.of(bz.get(4)), mw.gameState.getP2Hand(), "the fifth, as they chose");
		assertFalse(mw.gameState.getP2BreakZone().contains(bz.get(4)));
	}

	@Test
	void aRemoteDeckSearchTakesTheCardTheyPicked() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		CardData alisaie   = makeForward("Alisaie", "Fire", 3, 7000);
		CardData filler    = makeForward("Filler", "Fire", 3, 7000);
		CardData alphinaud = makeForward("Alphinaud", "Wind", 3, 7000);
		for (CardData c : List.of(alisaie, filler, alphinaud)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}
		// The matches, in deck order, are Alisaie then Alphinaud: they took the second.
		remoteAnswered(remote, ChoiceKind.DECK_SEARCH, 1);

		ActionResolver.parse("search for 1 Card Name Alisaie or Card Name Alphinaud and add it to your hand.",
				makeForward("Louisoix", "Fire", 4, 7000)).accept(mw.buildGameContext(false));

		assertEquals(List.of(alphinaud), mw.gameState.getP2Hand());
		assertTrue(mw.gameState.getP2MainDeck().contains(alisaie), "the one they left stays in the deck");
	}

	@Test
	void aRemoteSummonSearchFollowsTheirPickAndTheirChoiceNotToCast() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		CardData first  = makeJobCard("First Summon", "Ice", "Summon", null);
		CardData second = makeJobCard("Second Summon", "Ice", "Summon", null);
		for (CardData c : List.of(first, second)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}
		remoteAnswered(remote, ChoiceKind.DECK_SEARCH, 1);
		remoteAnswered(remote, ChoiceKind.OPTION, 1);   // "Put into Break Zone"

		mw.buildGameContext(false).searchAndCastSummonFreeFromDeck(-1, null);

		assertTrue(mw.gameState.getP2BreakZone().contains(second),
				"their pick, and not cast: the other seat used to be assumed to cast");
		assertTrue(mw.gameState.getP2MainDeck().contains(first));
	}

	// =========================================================================================
	// Partial-parse singles: Luso 16-020L, Cindy 18-078R, Golbez 14-106H, Porom 20-113R and
	// Black Mage 11-032C. Each ran part of its text, or the wrong text, because a find() parser
	// claimed it first. "Play it onto the field" after a reveal or a search is the found card,
	// never the ability's source.
	// =========================================================================================

	private static final String LUSO_16_020L =
			"if you have received 5 points of damage or less, shuffle your deck, then reveal the top "
			+ "card of your deck. If it is a Fire Character, you may play it onto the field.";

	@Test
	void lusoShufflesAndRevealsOnlyAtFiveDamageOrLess() {
		CardData luso = makeForward("Luso", "Fire", 6, 9000);
		Consumer<GameContext> fn = ActionResolver.parse(LUSO_16_020L, luso);
		assertNotNull(fn);

		GameContext ok = mock(GameContext.class);
		when(ok.ownDamageCount()).thenReturn(5);
		fn.accept(ok);
		InOrder order = inOrder(ok);
		order.verify(ok).shuffleDeck();
		order.verify(ok).revealTopDeckCard(argThat(cs -> cs.size() == 1
				&& "mayPlayOntoField".equals(cs.get(0).cardOp())), eq(false));
		verify(ok, never()).playAllByNameFromOwnBreakZoneDull(anyString(), anyBoolean());

		GameContext hurt = mock(GameContext.class);
		when(hurt.ownDamageCount()).thenReturn(6);
		fn.accept(hurt);
		verify(hurt, never()).shuffleDeck();
		verify(hurt, never()).revealTopDeckCard(any(), anyBoolean());
	}

	@Test
	void cindyDealsHerControllerDamageOnlyAtFourOrLess() {
		CardData cindy = makeForward("Cindy", "Lightning", 2, 5000);
		Consumer<GameContext> fn = ActionResolver.parse(
				"If you have received 4 points of damage or less, Cindy deals you 1 point of damage.", cindy);
		assertNotNull(fn);

		GameContext low = mock(GameContext.class);
		when(low.ownDamageCount()).thenReturn(4);
		fn.accept(low);
		verify(low).dealDamageToSelf(1);

		GameContext high = mock(GameContext.class);
		when(high.ownDamageCount()).thenReturn(5);
		fn.accept(high);
		verify(high, never()).dealDamageToSelf(anyInt());
	}

	@Test
	void aRevealConditionReadsACostBound() {
		Predicate<CardData> cond = ActionResolver.parseRevealCondition("a Forward of cost 3 or less");
		assertNotNull(cond);
		assertTrue(cond.test(makeForward("Small", "Water", 3, 5000)));
		assertFalse(cond.test(makeForward("Big", "Water", 4, 8000)), "over the bound");
		assertFalse(cond.test(makeJobCard("Aide", "Water", "Backup", null)), "not a Forward");
	}

	@Test
	void golbezRevealsRatherThanReturningHimselfFromTheBreakZone() {
		CardData golbez = makeForward("Golbez", "Water", 5, 9000);
		Consumer<GameContext> fn = ActionResolver.parse("reveal the top card of your deck. If it is a "
				+ "Forward of cost 3 or less, you may play it onto the field.", golbez);
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);
		verify(ctx).revealTopDeckCard(any(), eq(false));
		verify(ctx, never()).playAllByNameFromOwnBreakZoneDull(anyString(), anyBoolean());
	}

	@Test
	void aSearchThenPlayItIsNotReadAsTheSourceReturning() {
		// 4-094R's wording. An old reading played the source back from the Break Zone; "it" is the
		// searched card, named after the Forward paid as the cost.
		CardData source = makeForward("Searcher", "Fire", 3, 6000);
		Consumer<GameContext> fn = ActionResolver.parse("Search for 1 Forward with the same name as the "
				+ "Forward you put into the Break Zone and play it onto the field.", source);
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		when(ctx.bzCostForwards()).thenReturn(List.of(makeForward("Goblin", "Fire", 1, 2000)));
		fn.accept(ctx);
		verify(ctx).searchDeckForCard(eq(true), eq(false), eq(false), eq(false), eq(-1), isNull(),
				eq("Goblin"), isNull(), isNull(), isNull(), isNull(), isNull(), eq("field"), eq(1),
				eq(false), isNull());
		verify(ctx, never()).playAllByNameFromOwnBreakZoneDull(anyString(), anyBoolean());
	}

	@Test
	void aRevealedCardYouMayPlayIsPlayedByTheAi() {
		MainWindow mw = new MainWindow();
		CardData top = makeForward("Top Card", "Fire", 2, 5000);
		mw.gameState.getIdentity().put(top, false);
		mw.gameState.getP2MainDeck().addFirst(top);

		ActionResolver.parse(LUSO_16_020L.substring(LUSO_16_020L.indexOf("reveal")),
				makeForward("Luso", "Fire", 6, 9000)).accept(mw.buildGameContext(false));

		assertTrue(mw.p2ForwardCards.contains(top));
		assertFalse(mw.gameState.getP2MainDeck().contains(top));
	}

	private static final String POROM_20_113R =
			"draw 1 card, then discard 1 card. If the discarded card is Category IV, also gain 《C》.";

	@Test
	void poromGainsACrystalOnlyForACategoryIvDiscard() {
		CardData porom = makeForward("Porom", "Water", 2, 5000);
		Consumer<GameContext> fn = ActionResolver.parse(POROM_20_113R, porom);
		assertNotNull(fn);

		GameContext iv = mock(GameContext.class);
		when(iv.effectMadeProgress()).thenReturn(true);
		when(iv.lastDiscardedCardIsCategory("IV")).thenReturn(true);
		fn.accept(iv);
		InOrder order = inOrder(iv);
		order.verify(iv).drawCards(1);
		order.verify(iv).selfDiscard(1);
		order.verify(iv).gainCrystal(1);

		GameContext other = mock(GameContext.class);
		fn.accept(other);
		verify(other).selfDiscard(1);
		verify(other, never()).gainCrystal(anyInt());
	}

	@Test
	void blackMageCastsASummonFreeAndGetsItBack() {
		CardData blackMage = makeJobCard("Black Mage", "Ice", "Backup", null);
		Consumer<GameContext> fn = ActionResolver.parse("Cast 1 Summon of cost X or less from your hand "
				+ "without paying the cost. Then, return that Summon to your hand after use instead of "
				+ "putting it in the Break Zone.", blackMage, 3);
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);
		verify(ctx).castSummonFromHandFree(3, true, null);
		verify(ctx, never()).returnNamedCardToYourHand(anyString());
	}

	// =========================================================================================
	// "discard 1 card. If/When you do so, <payoff> of the same cost / card type as the discarded
	// card" — 7-017H Meeth, 8-039C Time Mage, 11-125C Alchemist, 27-067C Pictomancer (XIV). The
	// sentence-splitting fallback ran the discard and dropped the payoff. All on P2's seat, so no
	// discard or search dialog opens.
	// =========================================================================================

	/** A fresh board whose P2 hand holds exactly {@code discard}, the only card it can discard. */
	private static MainWindow boardWithP2Discarding(CardData discard) {
		MainWindow mw = new MainWindow();
		mw.gameState.getP2Hand().clear();
		mw.gameState.getIdentity().put(discard, false);
		mw.gameState.getP2Hand().add(discard);
		return mw;
	}

	@Test
	void timeMageDullsAndFreezesOnlyForwardsOfTheDiscardedCost() {
		CardData timeMage = makeForward("Time Mage", "Ice", 3, 7000);
		MainWindow mw = boardWithP2Discarding(makeForward("Fodder", "Ice", 3, 7000));
		placeP1Forward(mw, makeForward("Three", "Fire", 3, 7000));   // idx 0
		placeP1Forward(mw, makeForward("Two", "Fire", 2, 5000));     // idx 1

		ActionResolver.parse("discard 1 card from your hand. If you do so, dull and Freeze all the "
				+ "Forwards of the same cost as the discarded card opponent controls.", timeMage)
				.accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP2Hand().isEmpty());
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertTrue(mw.p1ForwardFrozen.get(0));
		assertNotEquals(CardState.DULL, mw.p1ForwardStates.get(1), "cost 2, not the discarded 3");
		assertFalse(mw.p1ForwardFrozen.get(1));
	}

	@Test
	void timeMageWithNothingToDiscardDoesNothing() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP2Hand().clear();
		placeP1Forward(mw, makeForward("Three", "Fire", 3, 7000));

		ActionResolver.parse("discard 1 card from your hand. If you do so, dull and Freeze all the "
				+ "Forwards of the same cost as the discarded card opponent controls.",
				makeForward("Time Mage", "Ice", 3, 7000)).accept(mw.buildGameContext(false));

		assertNotEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertFalse(mw.p1ForwardFrozen.get(0));
	}

	@Test
	void meethSearchesForAForwardOfTheDiscardedCost() {
		MainWindow mw = boardWithP2Discarding(makeSummon("Fire", "Fire", 2, ""));
		CardData two = makeForward("Two", "Fire", 2, 5000);
		CardData four = makeForward("Four", "Fire", 4, 8000);
		for (CardData c : List.of(four, two)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}

		ActionResolver.parse("discard 1 card. If you do so, search for 1 Forward of the same cost as "
				+ "the discarded card and add it to your hand.", makeJobCard("Meeth", "Fire", "Backup", null))
				.accept(mw.buildGameContext(false));

		assertEquals(List.of(two), mw.gameState.getP2Hand());
		assertTrue(mw.gameState.getP2MainDeck().contains(four));
	}

	@Test
	void alchemistSearchesForTheDiscardedCardType() {
		MainWindow mw = boardWithP2Discarding(makeJobCard("Old Backup", "Water", "Backup", null));
		CardData forward = makeForward("Fwd", "Water", 2, 5000);
		CardData backup = makeJobCard("New Backup", "Water", "Backup", null);
		for (CardData c : List.of(forward, backup)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}

		ActionResolver.parse("Discard 1 card from your hand. If you do so, search for 1 card of the same "
				+ "card type as the discarded card and add it to your hand.",
				makeJobCard("Alchemist", "Water", "Backup", null)).accept(mw.buildGameContext(false));

		assertEquals(List.of(backup), mw.gameState.getP2Hand());
		assertTrue(mw.gameState.getP2MainDeck().contains(forward));
	}

	@Test
	void pictomancerBreaksAForwardOfTheDiscardedCost() {
		MainWindow mw = boardWithP2Discarding(makeForward("Fodder", "Earth", 5, 9000));
		CardData three = makeForward("Three", "Fire", 3, 7000);
		CardData five = makeForward("Five", "Fire", 5, 9000);
		placeP1Forward(mw, three);
		placeP1Forward(mw, five);

		ActionResolver.parse("discard 1 card. When you do so, choose 1 Forward of the same cost as the "
				+ "discarded card. Break it.", makeForward("Pictomancer (XIV)", "Earth", 3, 7000))
				.accept(mw.buildGameContext(false));
		resolveStack(mw);   // the payoff, its own entry on the Stack

		assertFalse(mw.p1ForwardCards.contains(five), "cost 5, the discarded card's cost");
		assertTrue(mw.p1ForwardCards.contains(three));
	}

	// =========================================================================================
	// 12-029L The Emperor: "When The Emperor is put from the field into the Break Zone, search for
	// 1 Card Name The Emperor and put it into the Break Zone. If you do so, play The Emperor from
	// your Break Zone onto the field dull at the end of the turn." The search ran and the return
	// was dropped.
	// =========================================================================================

	private static final String EMPEROR_12_029L_BZ =
			"search for 1 Card Name The Emperor and put it into the Break Zone. If you do so, play The "
			+ "Emperor from your Break Zone onto the field dull at the end of the turn.";

	/** P2's Emperor already in its Break Zone, as its trigger finds it; {@code deckCopy} in the deck. */
	private static MainWindow boardWithEmperorInP2BreakZone(CardData emperor, CardData deckCopy) {
		MainWindow mw = new MainWindow();
		mw.gameState.getIdentity().put(emperor, false);
		mw.gameState.getP2BreakZone().add(emperor);
		if (deckCopy != null) {
			mw.gameState.getIdentity().put(deckCopy, false);
			mw.gameState.getP2MainDeck().add(deckCopy);
		}
		return mw;
	}

	@Test
	void theEmperorReturnsDullAtTheEndOfTheTurnAfterFindingACopy() {
		CardData emperor = makeForward("The Emperor", "Ice", 2, 5000);
		CardData copy = makeForward("The Emperor", "Ice", 2, 5000);
		MainWindow mw = boardWithEmperorInP2BreakZone(emperor, copy);

		ActionResolver.parse(EMPEROR_12_029L_BZ, emperor).accept(mw.buildGameContext(false));
		assertFalse(mw.gameState.getP2MainDeck().contains(copy), "the copy was searched out");
		assertFalse(mw.p2ForwardCards.contains(emperor), "not until the end of the turn");

		mw.fireEndOfTurnEffects(false);
		int idx = mw.p2ForwardCards.indexOf(emperor);
		assertTrue(idx >= 0, "by identity: the Emperor that died");
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(idx));
		assertEquals(1, mw.p2ForwardCards.size(), "one Emperor, not every copy in the Break Zone");
		assertTrue(mw.gameState.getP2BreakZone().stream().anyMatch(c -> c == copy));
	}

	@Test
	void theEmperorStaysInTheBreakZoneWhenNoCopyIsFound() {
		CardData emperor = makeForward("The Emperor", "Ice", 2, 5000);
		MainWindow mw = boardWithEmperorInP2BreakZone(emperor, null);

		ActionResolver.parse(EMPEROR_12_029L_BZ, emperor).accept(mw.buildGameContext(false));
		mw.fireEndOfTurnEffects(false);

		assertTrue(mw.p2ForwardCards.isEmpty());
		assertTrue(mw.gameState.getP2BreakZone().contains(emperor));
	}

	// =========================================================================================
	// 25-007R Glenn and B-036 Shinra Soldier: "search for up to 2 … and add them to your hand.
	// Then, you may play … from your hand onto the field." The search parser took the first
	// sentence and the play was dropped.
	// =========================================================================================

	private static final String GLENN_25_007R =
			"search for up to 2 Job SOLDIER and add them to your hand. Then, you may play up to 2 Job "
			+ "SOLDIER Forwards of cost 2 or less from your hand onto the field.";

	private static CardData glennPlays(GameContext ctx) {
		return ctx.playCharacterFromHand(eq(true), eq(false), eq(false), eq(2), eq("less"), anyInt(),
				eq("SOLDIER"), isNull(), isNull(), isNull(), isNull(), eq(false), isNull(),
				eq(false), isNull());
	}

	@Test
	void glennSearchesThenOffersUpToTwoSoldierPlays() {
		Consumer<GameContext> fn = ActionResolver.parse(GLENN_25_007R, makeForward("Glenn", "Fire", 8, 9000));
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		CardData soldier = makeJobCard("Grunt", "Fire", "Forward", "SOLDIER");
		when(glennPlays(ctx)).thenReturn(soldier);
		fn.accept(ctx);
		InOrder order = inOrder(ctx);
		order.verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(), eq("hand"), eq(2), anyBoolean(), any());
		glennPlays(order.verify(ctx, times(2)));
	}

	@Test
	void glennStopsOfferingOnceAPlayIsDeclined() {
		GameContext ctx = mock(GameContext.class);
		when(glennPlays(ctx)).thenReturn(null);
		ActionResolver.parse(GLENN_25_007R, makeForward("Glenn", "Fire", 8, 9000)).accept(ctx);
		glennPlays(verify(ctx, times(1)));
	}

	@Test
	void shinraSoldierPlaysEveryShinraSoldierFromHand() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP2Hand().clear();
		// Multicard, as printed: two copies may share the field without the same-name rule.
		CardData a = makeShinraSoldier();
		CardData b = makeShinraSoldier();
		CardData other = makeForward("Someone Else", "Lightning", 3, 7000);
		for (CardData c : List.of(a, b, other)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}

		ActionResolver.parse("search for up to 2 Card Name Shinra Soldier and add them to your hand. Then, "
				+ "you may play any number of Card Name Shinra Soldier from your hand onto the field.",
				makeForward("Shinra Soldier", "Lightning", 3, 7000)).accept(mw.buildGameContext(false));

		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c == a));
		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c == b));
		assertEquals(List.of(other), mw.gameState.getP2Hand(), "the name filter holds");
	}

	// =========================================================================================
	// 28-113R Leonora: "draw 1 card, then discard 1 card. If the discarded card is a Summon, your
	// opponent selects 1 Forward they control. Put it into the Break Zone." DrawCards took "draw 1
	// card" off the front: she drew without discarding, and the payoff never ran.
	// =========================================================================================

	private static final String LEONORA_28_113R = "draw 1 card, then discard 1 card. If the discarded "
			+ "card is a Summon, your opponent selects 1 Forward they control. Put it into the Break Zone.";

	/** Method names the payoff calls on its own, so the tests below can look for exactly those. */
	private static Set<String> leonoraPayoffCalls() {
		GameContext alone = mock(GameContext.class);
		ActionResolver.parse("Your opponent selects 1 Forward they control. Put it into the Break Zone.",
				makeForward("Leonora", "Water", 3, 7000)).accept(alone);
		Set<String> names = new HashSet<>();
		mockingDetails(alone).getInvocations().forEach(i -> names.add(i.getMethod().getName()));
		names.remove("logEntry");
		return names;
	}

	private static Set<String> leonoraCallsAfterDiscarding(CardData discarded) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.effectMadeProgress()).thenReturn(true);
		when(ctx.lastDiscardedCard()).thenReturn(discarded);
		ActionResolver.parse(LEONORA_28_113R, makeForward("Leonora", "Water", 3, 7000)).accept(ctx);
		InOrder order = inOrder(ctx);
		order.verify(ctx).drawCards(1);
		order.verify(ctx).selfDiscard(1);
		Set<String> names = new HashSet<>();
		mockingDetails(ctx).getInvocations().forEach(i -> names.add(i.getMethod().getName()));
		return names;
	}

	@Test
	void leonoraDiscardingASummonMakesTheOpponentBinAForward() {
		Set<String> payoff = leonoraPayoffCalls();
		assertFalse(payoff.isEmpty());
		assertTrue(leonoraCallsAfterDiscarding(makeSummon("Shiva", "Ice", 3, "")).containsAll(payoff));
	}

	@Test
	void leonoraDiscardingAnythingElseStopsAfterTheDiscard() {
		Set<String> payoff = leonoraPayoffCalls();
		Set<String> calls = leonoraCallsAfterDiscarding(makeForward("Fodder", "Fire", 2, 5000));
		calls.retainAll(payoff);
		calls.removeAll(Set.of("resetEffectProgress", "effectMadeProgress"));
		assertEquals(Set.of(), calls);
	}

	// =========================================================================================
	// 13-088H Elle: "draw 2 cards, then discard 2 cards from your hand. If 1 or more discarded
	// cards were Category FFBE, until the end of the turn, Elle gains "Elle cannot be blocked."
	// and "When Elle deals damage to your opponent, draw 1 card."" The grant was dropped.
	// =========================================================================================

	private static final String ELLE_13_088H_ATTACK = "draw 2 cards, then discard 2 cards from your hand. If 1 or "
			+ "more discarded cards were Category FFBE, until the end of the turn, Elle gains \"Elle cannot "
			+ "be blocked.\" and \"When Elle deals damage to your opponent, draw 1 card.\"";

	private static Set<String> elleGrantCalls() {
		GameContext alone = mock(GameContext.class);
		ActionResolver.parse("Until the end of the turn, Elle gains \"Elle cannot be blocked.\" and \"When "
				+ "Elle deals damage to your opponent, draw 1 card.\"", makeForward("Elle", "Water", 3, 7000))
				.accept(alone);
		Set<String> names = new HashSet<>();
		mockingDetails(alone).getInvocations().forEach(i -> names.add(i.getMethod().getName()));
		names.remove("logEntry");
		return names;
	}

	/** Elle resolved with the running discard list reading {@code before}, then {@code after}. */
	private static Set<String> elleCalls(List<CardData> before, List<CardData> after) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.cardsDiscardedByEffect()).thenReturn(before, after);
		ActionResolver.parse(ELLE_13_088H_ATTACK, makeForward("Elle", "Water", 3, 7000)).accept(ctx);
		InOrder order = inOrder(ctx);
		order.verify(ctx).drawCards(2);
		order.verify(ctx).selfDiscard(2);
		Set<String> names = new HashSet<>();
		mockingDetails(ctx).getInvocations().forEach(i -> names.add(i.getMethod().getName()));
		return names;
	}

	@Test
	void elleGainsHerGrantsWhenEitherDiscardIsFfbe() {
		Set<String> grant = elleGrantCalls();
		assertFalse(grant.isEmpty());
		CardData ffbe = makeCategoryForward("Rain", "Fire", "FFBE");
		CardData other = makeForward("Other", "Fire", 2, 5000);
		assertTrue(elleCalls(List.of(), List.of(other, ffbe)).containsAll(grant));
	}

	@Test
	void elleGainsNothingWhenNeitherDiscardIsFfbe() {
		Set<String> calls = elleCalls(List.of(),
				List.of(makeForward("A", "Fire", 2, 5000), makeForward("B", "Fire", 2, 5000)));
		calls.retainAll(elleGrantCalls());
		assertEquals(Set.of(), calls);
	}

	@Test
	void anFfbeCardDiscardedEarlierInTheChainDoesNotCountForElle() {
		CardData earlier = makeCategoryForward("Rain", "Fire", "FFBE");
		Set<String> calls = elleCalls(List.of(earlier),
				List.of(earlier, makeForward("A", "Fire", 2, 5000), makeForward("B", "Fire", 2, 5000)));
		calls.retainAll(elleGrantCalls());
		assertEquals(Set.of(), calls);
	}

	@Test
	void everyEffectDiscardIsRecordedInOrder() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP2Hand().clear();
		CardData a = makeForward("A", "Fire", 2, 5000);
		CardData b = makeForward("B", "Fire", 2, 5000);
		for (CardData c : List.of(a, b)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
		GameContext ctx = mw.buildGameContext(false);
		ctx.selfDiscard(2);
		assertEquals(Set.of(a, b), new HashSet<>(ctx.cardsDiscardedByEffect()));
	}

	// =========================================================================================
	// 14-038H Lugae: "When a Forward enters your field, you may remove Lugae from the game. If you
	// do so, that Forward gains +2000 power and Brave. (This effect does not end at the end of the
	// turn.)" RemoveNamedFromGame read the removal and dropped the grant.
	// =========================================================================================


	@Test
	void lugaeGrantsTheEnteringForwardPowerAndBravePermanently() {
		MainWindow mw = new MainWindow();
		CardData lugae = makeLugae();
		mw.gameState.getIdentity().put(lugae, false);
		mw.p2BackupCards[0] = lugae;
		CardData other = makeForward("Bystander", "Ice", 2, 5000);
		CardData arrival = makeForward("Arrival", "Ice", 3, 7000);
		placeP2Forward(mw, other);    // idx 0
		placeP2Forward(mw, arrival);  // idx 1
		mw.triggeringEnteredCard = arrival;

		ActionResolver.parse("remove Lugae from the game. If you do so, that Forward gains +2000 power and "
				+ "Brave. (This effect does not end at the end of the turn.)", lugae)
				.accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP2RemovedFromGame().contains(lugae));
		assertEquals(9000, mw.effectiveP2ForwardPower(1));
		assertTrue(mw.effectiveP2HasTrait(1, CardData.Trait.BRAVE));
		assertEquals(5000, mw.effectiveP2ForwardPower(0), "only that Forward");
		mw.fireEndOfTurnEffects(false);
		assertEquals(9000, mw.effectiveP2ForwardPower(1), "does not end at the end of the turn");
	}

	@Test
	void lugaeGrantsNothingWhenSheCannotBeRemoved() {
		MainWindow mw = new MainWindow();
		CardData lugae = makeLugae();
		CardData arrival = makeForward("Arrival", "Ice", 3, 7000);
		placeP2Forward(mw, arrival);
		mw.triggeringEnteredCard = arrival;   // Lugae herself is nowhere on the board

		ActionResolver.parse("remove Lugae from the game. If you do so, that Forward gains +2000 power and "
				+ "Brave. (This effect does not end at the end of the turn.)", lugae)
				.accept(mw.buildGameContext(false));

		assertEquals(7000, mw.effectiveP2ForwardPower(0));
		assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE));
	}

	@Test
	void lugaesTriggerCarriesTheEnteringForwardThroughTheStack() {
		// Placing the Forward fires the enters-field dispatch itself. The watcher is pushed, and the
		// dispatcher unwinds triggeringEnteredCard as soon as it returns; the entry has to carry the
		// card, or at resolution "that Forward" is nobody and the grant is lost.
		MainWindow mw = new MainWindow();
		CardData lugae = makeLugae();
		mw.gameState.getIdentity().put(lugae, false);
		mw.p2BackupCards[0] = lugae;
		CardData arrival = makeForward("Arrival", "Ice", 3, 7000);
		placeP2Forward(mw, arrival);

		assertEquals(1, mw.gameState.getStack().size(), "one arrival, one trigger");
		StackEntry entry = mw.gameState.getStack().get(0);
		assertSame(arrival, entry.enteredCard());
		assertNull(mw.triggeringEnteredCard, "the dispatcher has already unwound it");

		// resolveTopOfStack is private and drives the UI; re-establish what it re-establishes
		// from the entry, and run the effect.
		mw.triggeringEnteredCard = entry.enteredCard();
		ActionResolver.parse(entry.effectText(), lugae).accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP2RemovedFromGame().contains(lugae));
		assertEquals(9000, mw.effectiveP2ForwardPower(0));
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE));
	}

	@Test
	void aRedirectedStackEntryKeepsItsTriggeringCards() {
		CardData broken = makeForward("Broken", "Fire", 2, 5000);
		CardData entered = makeForward("Entered", "Fire", 2, 5000);
		StackEntry e = new StackEntry(makeForward("Src", "Fire", 2, 5000), null, null, false, 0, false,
				null, false, false, 0, 0, broken, entered);
		StackEntry moved = e.withPreSelectedTargets(List.of());
		assertSame(broken, moved.triggerCard());
		assertSame(entered, moved.enteredCard());
	}

	// =========================================================================================
	// 1-131R Cait Sith: "Remove the top card of your deck from the game. If it's a Forward, deal
	// 7000 damage to all the active Forwards opponent controls." The removal ran; the damage never.
	// =========================================================================================

	private static final String CAIT_SITH_1_131R = "Remove the top card of your deck from the game. If "
			+ "it's a Forward, deal 7000 damage to all the active Forwards opponent controls.";

	/** P2's deck topped with {@code top}; P1 has an active and a dull Forward. */
	private static MainWindow boardForCaitSith(CardData top) {
		MainWindow mw = new MainWindow();
		mw.gameState.getIdentity().put(top, false);
		mw.gameState.getP2MainDeck().addFirst(top);
		placeP1Forward(mw, makeForward("Active", "Fire", 3, 9000));   // idx 0
		placeP1Forward(mw, makeForward("Dull", "Fire", 3, 9000));     // idx 1
		mw.p1ForwardStates.set(1, CardState.DULL);
		ActionResolver.parse(CAIT_SITH_1_131R, makeForward("Cait Sith", "Lightning", 3, 7000))
				.accept(mw.buildGameContext(false));
		assertTrue(mw.gameState.getP2RemovedFromGame().contains(top));
		return mw;
	}

	@Test
	void caitSithHitsTheActiveForwardsWhenAForwardIsRemoved() {
		MainWindow mw = boardForCaitSith(makeForward("Top", "Ice", 2, 5000));
		assertEquals(7000, mw.p1ForwardDamage.get(0));
		assertEquals(0, mw.p1ForwardDamage.get(1), "the dull Forward is not active");
	}

	@Test
	void caitSithDealsNothingWhenTheRemovedCardIsNotAForward() {
		MainWindow mw = boardForCaitSith(makeJobCard("Top", "Ice", "Backup", null));
		assertEquals(0, mw.p1ForwardDamage.get(0));
		assertEquals(0, mw.p1ForwardDamage.get(1));
	}

	// =========================================================================================
	// "Element or Element" subjects on triggers other than enters-field: 13-105R Lasswell ("When a
	// Fire or Ice Forward you control attacks") and 11-101H Meia ("When a Light or Dark Character
	// either player controls is put from the field into the Break Zone"). Checked after the
	// enters-field matcher split 18-139S Noctis's "a Wind or Earth Forward" into nothing.
	// =========================================================================================

	@Test
	void lasswellWatchesFireAndIceAttackersButNotOthers() {
		for (String element : List.of("Fire", "Ice", "Wind")) {
			MainWindow mw = new MainWindow();
			placeP2Forward(mw, makeAutoAbilityForward("Lasswell", "Fire", 8000,
					"When a Fire or Ice Forward you control attacks, choose 1 Forward opponent controls. "
					+ "Deal it 3000 damage."));
			placeP1Forward(mw, makeForward("Victim", "Water", 3, 9000));
			CardData attacker = makeForward("Attacker", element, 3, 7000);
			placeP2Forward(mw, attacker);
			int before = mw.gameState.getStack().size();

			mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(attacker, false);
			assertEquals(element.equals("Wind") ? 0 : 1, mw.gameState.getStack().size() - before,
					element + ": the watcher goes on the Stack");
			assertEquals(0, mw.p1ForwardDamage.get(0), "nothing is dealt until it resolves");
			resolveStack(mw);

			assertEquals(element.equals("Wind") ? 0 : 3000, mw.p1ForwardDamage.get(0),
					element + ": " + mw.gameLogText());
		}
	}

	@Test
	void meiaWatchesLightAndDarkCharactersButNotOthers() {
		for (String element : List.of("Light", "Dark", "Fire")) {
			MainWindow mw = new MainWindow();
			placeP2Forward(mw, makeAutoAbilityForward("Meia", "Lightning", 7000,
					"When a Light or Dark Character either player controls is put from the field into the "
					+ "Break Zone, choose 1 Character other than Light or Dark in your Break Zone. Add it to "
					+ "your hand."));
			CardData salvage = makeForward("Salvage", "Fire", 2, 5000);
			mw.gameState.getIdentity().put(salvage, false);
			mw.gameState.getP2BreakZone().add(salvage);
			CardData broken = makeForward("Broken", element, 3, 7000);
			mw.gameState.getIdentity().put(broken, true);
			mw.gameState.getP1BreakZone().add(broken);
			int before = mw.gameState.getStack().size();

			mw.autoAbilityTriggers.triggerAutoAbilitiesForBreakZone(broken, true, Set.of());

			assertEquals(element.equals("Fire") ? 0 : 1, mw.gameState.getStack().size() - before,
					element + " (stack " + (mw.gameState.getStack().size() - before) + "): " + mw.gameLogText());
		}
	}

	// =========================================================================================
	// 12-019R Amidatelion: "Remove the top card of your deck from the game. If that card's cost is
	// 4 or less, you may cast it without paying the cost this turn." The removal ran alone.
	// =========================================================================================

	private static MainWindow boardForAmidatelion(CardData top) {
		MainWindow mw = new MainWindow();
		mw.gameState.getIdentity().put(top, false);
		mw.gameState.getP2MainDeck().addFirst(top);
		ActionResolver.parse("Remove the top card of your deck from the game. If that card's cost is 4 or "
				+ "less, you may cast it without paying the cost this turn.",
				makeJobCard("Amidatelion", "Ice", "Backup", null)).accept(mw.buildGameContext(false));
		assertTrue(mw.gameState.getP2RemovedFromGame().contains(top));
		return mw;
	}

	@Test
	void amidatelionLetsACheapRemovedCardBeCastFreeThisTurn() {
		CardData top = makeForward("Cheap", "Ice", 4, 7000);
		MainWindow mw = boardForAmidatelion(top);
		PlayableEntry entry = mw.bzPlayableP2.get(top);
		assertNotNull(entry, "castable this turn");
		assertTrue(entry.freeCast());
		assertTrue(entry.expiresThisTurn());
		assertEquals(PlayableEntry.SourceZone.RFP, entry.source());
		assertEquals(0, entry.effectiveCost(top));
	}

	@Test
	void amidatelionOffersNothingForACardOverTheBound() {
		CardData top = makeForward("Dear", "Ice", 5, 9000);
		MainWindow mw = boardForAmidatelion(top);
		assertNull(mw.bzPlayableP2.get(top));
	}

	// =========================================================================================
	// 27-015R Bakool Ja Ja: "When Bakool Ja Ja enters the field or leaves the field, remove the top
	// card of your deck from the game. During this game, you can cast it at any time you could
	// normally cast it." Two faults: the compound trigger classified as its "leaves" half alone
	// (21-022H Astos shares it), and the cast permission was dropped.
	// =========================================================================================

	private static final String BAKOOL_JA_JA_27_015R = "When Bakool Ja Ja enters the field or leaves the "
			+ "field, remove the top card of your deck from the game. During this game, you can cast it "
			+ "at any time you could normally cast it.";

	@Test
	void anEntersOrLeavesTriggerIsOneAbilityOnBothEvents() {
		List<AutoAbility> bakool = CardData.parseAutoAbilities(BAKOOL_JA_JA_27_015R);
		assertEquals(1, bakool.size());
		assertEquals("enters the field or leaves the field", bakool.get(0).trigger());
		List<AutoAbility> astos = CardData.parseAutoAbilities(
				"When Astos enters the field or leaves the field, gain 《C》.");
		assertEquals(1, astos.size());
		assertEquals("enters the field or leaves the field", astos.get(0).trigger());
	}

	/** Runs the one entry Bakool's trigger pushed, the way resolveTopOfStack would. */
	private static void resolveOnlyEntry(MainWindow mw, CardData source) {
		assertEquals(1, mw.gameState.getStack().size());
		StackEntry e = mw.gameState.getStack().get(0);
		assertSame(source, e.source());
		ActionResolver.parse(e.effectText(), source).accept(mw.buildGameContext(false));
	}

	@Test
	void bakoolJaJaFiresOnEnteringAndMakesTheRemovedCardCastableAllGame() {
		MainWindow mw = new MainWindow();
		CardData top = makeForward("Top", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(top, false);
		mw.gameState.getP2MainDeck().addFirst(top);
		CardData bakool = makeAutoAbilityForward("Bakool Ja Ja", BAKOOL_JA_JA_27_015R);

		placeP2Forward(mw, bakool);
		resolveOnlyEntry(mw, bakool);

		assertTrue(mw.gameState.getP2RemovedFromGame().contains(top));
		PlayableEntry entry = mw.bzPlayableP2.get(top);
		assertNotNull(entry);
		assertFalse(entry.expiresThisTurn(), "during this game, not this turn");
		assertFalse(entry.freeCast(), "the cost is paid as normal");
		assertEquals(3, entry.effectiveCost(top));
	}

	@Test
	void bakoolJaJaFiresOnLeavingTheFieldToo() {
		MainWindow mw = new MainWindow();
		CardData top = makeForward("Top", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(top, false);
		mw.gameState.getP2MainDeck().addFirst(top);
		CardData bakool = makeAutoAbilityForward("Bakool Ja Ja", BAKOOL_JA_JA_27_015R);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForLeavesField(bakool, false);
		resolveOnlyEntry(mw, bakool);

		assertTrue(mw.gameState.getP2RemovedFromGame().contains(top));
		assertNotNull(mw.bzPlayableP2.get(top));
	}

	// =========================================================================================
	// 18-074L Gilgamesh: "you may remove any number of cards in your Break Zone from the game. When
	// you do so, choose 1 Forward of cost equal to or less than the number of Elements among removed
	// cards. Break it." The removal ran; the break was dropped. Its sibling 12-076R Exdeath sizes by
	// how many cards were removed, which the removal reports; this one needs which.
	// =========================================================================================

	private static final String GILGAMESH_18_074L = "remove any number of cards in your Break Zone from "
			+ "the game. When you do so, choose 1 Forward of cost equal to or less than the number of "
			+ "Elements among removed cards. Break it.";

	@Test
	void gilgameshBreaksUpToTheNumberOfElementsRemoved() {
		MainWindow mw = new MainWindow();
		List<CardData> bz = List.of(makeForward("Fire One", "Fire", 2, 5000),
				makeForward("Fire Earth", "Fire/Earth", 3, 6000),
				makeForward("Water One", "Water", 2, 5000));
		for (CardData c : bz) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2BreakZone().add(c);
		}
		CardData three = makeForward("Three", "Ice", 3, 7000);
		CardData four  = makeForward("Four", "Ice", 4, 8000);
		placeP1Forward(mw, three);
		placeP1Forward(mw, four);

		ActionResolver.parse(GILGAMESH_18_074L, makeForward("Gilgamesh", "Lightning", 4, 8000))
				.accept(mw.buildGameContext(false));
		resolveStack(mw);   // the payoff, its own entry on the Stack

		assertTrue(mw.gameState.getP2RemovedFromGame().containsAll(bz), "the AI took every card");
		// Fire, Earth, Water: three Elements, the Fire/Earth card counting for both and Fire once.
		assertFalse(mw.p1ForwardCards.contains(three), "cost 3 is within 3 Elements");
		assertTrue(mw.p1ForwardCards.contains(four), "cost 4 is not");
	}

	@Test
	void gilgameshGainsBraveAndASecondAttackAtDamageThree() throws Exception {
		// His printed record, so the field ability is read exactly as the game reads it:
		// "Damage 3 -- Gilgamesh gains Brave and "Gilgamesh can attack twice in the same turn.""
		CardData gilgamesh = CardCorpus.bySerial("18-074L");
		Assumptions.assumeTrue(gilgamesh != null, "needs shufflingway.db");
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, gilgamesh);
		int idx = mw.p2ForwardCards.indexOf(gilgamesh);
		for (int i = 0; i < 2; i++) mw.gameState.getP2DamageZone().add(makeForward("Dmg" + i, "Fire", 1, 1000));
		assertFalse(mw.effectiveP2HasTrait(idx, CardData.Trait.BRAVE), "2 damage: not yet");
		assertEquals(1, mw.maxAttacksPerTurn(gilgamesh));

		mw.gameState.getP2DamageZone().add(makeForward("Dmg2", "Fire", 1, 1000));
		assertTrue(mw.effectiveP2HasTrait(idx, CardData.Trait.BRAVE), "3 damage: Brave");
		assertEquals(2, mw.maxAttacksPerTurn(gilgamesh), "and a second attack");
	}

	// =========================================================================================
	// 17-079L Shadow Lord: "Damage 5 -- Shadow Lord gains +1000 power and Brave. Shadow Lord's
	// Element becomes Dark." Nothing read the Element sentence.
	// =========================================================================================

	@Test
	void shadowLordBecomesDarkWithPowerAndBraveAtDamageFive() throws Exception {
		CardData lord = CardCorpus.bySerial("17-079L");
		Assumptions.assumeTrue(lord != null, "needs shufflingway.db");
		MainWindow mw = new MainWindow();
		// His enters-the-field "name 1 Job" would put a modal naming dialog in front of P1 and
		// hold the test JVM; it is not what this test is about, so it does not fire.
		mw.suppressAutoAbilityForNextCards = 1;
		placeP1Forward(mw, lord);
		int idx = mw.p1ForwardCards.indexOf(lord);
		int printed = lord.power();
		for (int i = 0; i < 4; i++) mw.gameState.getP1DamageZone().add(makeForward("Dmg" + i, "Fire", 1, 1000));
		assertEquals(printed, mw.effectiveP1ForwardPower(idx));
		assertFalse(mw.effectiveP1HasTrait(idx, CardData.Trait.BRAVE));
		assertEquals(List.of("Earth"), mw.effectiveElements(lord));

		mw.gameState.getP1DamageZone().add(makeForward("Dmg4", "Fire", 1, 1000));
		assertEquals(printed + 1000, mw.effectiveP1ForwardPower(idx), "+1000 at 5 damage");
		assertTrue(mw.effectiveP1HasTrait(idx, CardData.Trait.BRAVE), "Brave at 5 damage");
		assertEquals(List.of("Dark"), mw.effectiveElements(lord), "becomes, not gains");
		assertTrue(mw.effectiveContainsElement(lord, "Dark"), "Dark at 5 damage");
		assertFalse(mw.effectiveContainsElement(lord, "Earth"));
	}

	@Test
	void gilgameshBreaksNothingWhenNothingIsRemoved() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.ownRemovedFromGame()).thenReturn(List.of());
		ActionResolver.parse(GILGAMESH_18_074L, makeForward("Gilgamesh", "Lightning", 4, 8000)).accept(ctx);
		verify(ctx, never()).breakTarget(any());
	}

	// =========================================================================================
	// 23-070H Hythlodaeus: "Shuffle your deck. Then, reveal the top 4 cards of your deck. Play any
	// number of Characters among them onto the field and put the rest of the cards into the Break
	// Zone." After a cost of Hythlodaeus and an Emet-Selch, only the shuffle ran: the shuffle joiner
	// wanted "deck, then", and the reveal-play pattern wanted a count and a cost.
	// =========================================================================================

	@Test
	void hythlodaeusPlaysRevealedCharactersAndBinsTheRest() {
		MainWindow mw = new MainWindow();
		CardData f1 = makeForward("F1", "Earth", 3, 7000);
		CardData f2 = makeForward("F2", "Earth", 5, 9000);
		CardData bk = makeJobCard("Bk", "Earth", "Backup", null);
		CardData sm = makeSummon("Sm", "Earth", 2, "Draw 1 card.");
		List<CardData> four = List.of(f1, f2, bk, sm);   // exactly four, so the shuffle cannot hide one
		for (CardData c : four) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().addLast(c);
		}

		ActionResolver.parse("Shuffle your deck. Then, reveal the top 4 cards of your deck. Play any number "
				+ "of Characters among them onto the field and put the rest of the cards into the Break Zone.",
				makeForward("Hythlodaeus", "Earth", 6, 9000)).accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP2MainDeck().isEmpty(), "all four revealed");
		assertTrue(mw.gameState.getP2BreakZone().contains(sm), "a Summon is not a Character");
		boolean anyPlayed = false;
		for (CardData c : List.of(f1, f2, bk)) {
			boolean onField = mw.p2ForwardCards.contains(c);
			for (CardData b : mw.p2BackupCards) onField |= b == c;
			assertTrue(onField ^ mw.gameState.getP2BreakZone().contains(c), c.name() + ": field or Break Zone");
			anyPlayed |= onField;
		}
		assertTrue(anyPlayed, "the reveal played something: " + mw.gameLogText());
	}

	@Test
	void aPayoffKeyedOnTheDiscardedCardFailsClosedWhenItDoesNotParse() {
		// This parser declines rather than claim the discard alone. (The sentence-splitting fallback
		// behind it still runs the discard by itself: the partial-parse report's general hole.)
		assertNull(ActionResolverHand.tryParseDiscardThenSameAsDiscarded("discard 1 card. If you do so, "
				+ "frobnicate all the Forwards of the same cost as the discarded card.",
				makeForward("Src", "Ice", 3, 7000)));
	}

	// =========================================================================================
	// Aerith 16-067L: removed from the game with 3 Reraise Counters, she loses one at each of her
	// controller's Main Phase 1s and returns when none are left. The countdown used to read as
	// "play Aerith onto the field" from the Break Zone -- which she is not in -- and could never
	// fire anyway, because only Warp-zone cards were walked for abilities used while removed.
	// =========================================================================================


	@Test
	void aerithTicksDownWhileRemovedAndReturnsAtZero() {
		MainWindow mw = new MainWindow();
		CardData aerith = removedAerith(mw, true, 2);
		CardData theirs = removedAerith(mw, false, 0);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1(true);
		assertEquals(1, mw.gameState.getCounters(aerith, "Reraise"));
		assertTrue(mw.gameState.getP1PermanentRfp().contains(aerith), "one counter left: still removed");

		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1(true);
		assertTrue(mw.p1ForwardCards.stream().anyMatch(c -> c == aerith), "the last counter brings her back");
		assertFalse(mw.gameState.getP1PermanentRfp().contains(aerith));
		assertTrue(mw.gameState.getP2PermanentRfp().contains(theirs),
				"the other side's removed Aerith is a different card and stays put");
	}

	@Test
	void aerithInTheBreakZoneDoesNotTick() {
		MainWindow mw = new MainWindow();
		CardData aerith = makeJobForwardWithAutos("Aerith", "Earth", 5000, null, AERITH_16_067L_COUNTDOWN);
		mw.gameState.getIdentity().put(aerith, true);
		mw.gameState.getP1BreakZone().add(aerith);
		mw.gameState.placeCounters(aerith, "Reraise", 1);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1(true);

		assertEquals(1, mw.gameState.getCounters(aerith, "Reraise"));
		assertTrue(mw.gameState.getP1BreakZone().contains(aerith));
		assertTrue(mw.p1ForwardCards.isEmpty());
	}

	@Test
	void aerithsCountdownDoesNothingWithoutACounter() {
		CardData aerith = makeForward("Aerith", "Earth", 2, 5000);
		Consumer<GameContext> fn = ActionResolver.parse("if 1 or more Reraise Counters are placed on "
				+ "Aerith, remove 1 Reraise Counter from Aerith. Then, if there are no Reraise Counters "
				+ "on Aerith, play Aerith onto the field", aerith);
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);
		verify(ctx, never()).removeCounters(any(), anyString(), anyInt());
		verify(ctx, never()).playSourceFromRfpOntoField(any());
		verify(ctx, never()).playAllByNameFromOwnBreakZoneDull(anyString(), anyBoolean());
	}

	// =========================================================================================
	// Payoffs claimed without their price. "X. When/If you do so, Y" with an X nothing reads, and
	// a leading "reveal any number … When you reveal N or more" count gate, are declined: every
	// find() parser below them took Y and ran it free. A cost the trigger layer charges itself
	// (AutoAbilityTriggers.inlineShapeOf) is exempt, as are the whole-text readings hoisted
	// above the guard. Also here: drawbacks that were dropped (Zodiark, Berserker).
	// =========================================================================================

	@Test
	void anUnreadCostDeclinesItsPayoff() {
		CardData flamingo = makeForward("Flowering Cactoid", "Earth", 3, 0);
		assertNull(ActionResolver.parse("you may put Flowering Cactoid into the Break Zone. When you do "
				+ "so, choose 1 Forward opponent controls. Deal it 10000 damage.", flamingo),
				"28-068R: a free 10000 before");
		// 25-010H's CP-or-Crystals price is charged by the trigger layer, which is what exempts it.
		assertEquals("PayOrCrystalsWhenDoSo", AutoAbilityTriggers.inlineShapeOf("pay 《Fire》《Fire》《Fire》"
				+ "《2》 or 《C》《C》. When you do so, choose up to 2 Forwards. Deal them 9000 damage."));
	}

	@Test
	void aCostTheTriggerLayerChargesIsNotDeclined() {
		String text = "pay 《Fire》《1》. When you do so, choose 1 Forward. Deal it 8000 damage.";
		assertEquals("PayWhenDoSo", AutoAbilityTriggers.inlineShapeOf(text));
		assertNotNull(ActionResolver.parse(text, makeForward("Samurai", "Fire", 3, 7000)));
	}

	@Test
	void aWholeTextDoSoReadingSurvivesTheGuard() {
		// 1-093H Vanille: its search is readable only together with its payoff.
		assertNotNull(ActionResolver.parse("search for 1 Card Name Hecatoncheir and remove it from the "
				+ "game. If you do so, return Vanille onto the field dull.",
				makeForward("Vanille", "Earth", 3, 7000)));
	}

	@Test
	void aRevealCountGateDeclinesItsPayoff() {
		// A kind the counted reveal cannot read is still declined rather than paid out free.
		assertNull(ActionResolver.parse("reveal any number of Category XIV cards from your hand. When you "
				+ "reveal 1 or more, Dragoon gains Haste until the end of the turn. In addition, when you "
				+ "reveal 4 or more, choose 1 Forward. Break it.",
				makeForward("Dragoon", "Lightning", 3, 7000)), "an unread count gate breaks nothing");
		// 12-089C itself is read whole, its tiers gated on the count (see dragoonBreaksOnlyAtFour).
		assertEquals("RevealAnyFromHandThresholds", ActionResolver.matchedPatternName("reveal any number "
				+ "of Job Dragoon or Card Name Dragoon from your hand. When you reveal 1 or more, Dragoon "
				+ "gains Haste until the end of the turn. In addition, when you reveal 4 or more, choose 1 "
				+ "Forward. Break it.", makeForward("Dragoon", "Lightning", 3, 7000)));
	}

	@Test
	void aPickAmongRevealedCardsIsNotACardName() {
		// Both are read by the parsers of their own family now, not by a card-name reader.
		assertEquals("RevealTopNTypeToHand", ActionResolver.matchedPatternName("reveal the top 5 cards of "
				+ "your deck. Add up to 3 Characters of cost 5 or more among them to your hand and return the "
				+ "other cards to the bottom of your deck in any order.", makeForward("Gau", "Wind", 3, 7000)));
		assertEquals("RemoveFromBreakZoneFromGame", ActionResolver.matchedPatternName("remove any number of "
				+ "Forwards in your Break Zone, each of a different cost, from the game.",
				makeForward("Leo", "Earth", 3, 7000)));
	}

	@Test
	void berserkerBreaksAtTheEndOfTheTurn() {
		CardData berserker = makeForward("Berserker", "Fire", 2, 5000);
		Consumer<GameContext> fn = ActionResolver.parse("Berserker gains +3000 power until the end of the "
				+ "turn. At the end of the turn, break Berserker.", berserker);
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);
		assertTrue(mockingDetails(ctx).getInvocations().stream()
				.anyMatch(i -> i.getMethod().getName().equals("boostSourceForward")), "the boost still runs");
		verify(ctx).breakSourceAtEndOfTurn(berserker);
	}

	// =========================================================================================
	// Declined abilities wired back up. 11-136S Cloud and 4-094R Magic Pot search off the Forward
	// paid as the ability's cost (MainWindow.lastBzCostForwards); 4-054L Onion Knight's "Place
	// [self] at the bottom of your deck" opener now reads, so WhenYouDoSo gates the search on it;
	// 16-123L Meia casts from hand with any-Element payment and removal after use.
	// =========================================================================================

	private static final String CLOUD_11_136S = "Search for 1 Forward that costs 1 CP more than the "
			+ "Forward put into the Break Zone and play it onto the field. You can only use this "
			+ "ability during your Main Phase.";
	private static final String MAGIC_POT_4_094R = "Search for 1 Forward with the same name as the "
			+ "Forward you put into the Break Zone and play it onto the field. You can only use this "
			+ "ability during your turn.";
	private static final String ONION_KNIGHT_4_054L = "Place Onion Knight at the bottom of your deck. "
			+ "If you do so, search for 1 Card Name Onion Knight with Job Sage and play it onto the field.";
	private static final String MEIA_16_123L = "Cast 1 Summon from your hand. The cost required to "
			+ "cast it is reduced by 3 and can be paid using CP of any Element (it cannot become 0). "
			+ "Remove that Summon from the game after use instead of putting it in the Break Zone.";

	@Test
	void cloudPlaysAForwardCostingOneMoreThanTheOnePaid() {
		MainWindow mw = new MainWindow();
		CardData three = makeForward("Tifa", "Earth", 3, 7000);
		CardData four  = makeForward("Barret", "Earth", 4, 8000);
		for (CardData c : List.of(three, four)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}
		mw.lastBzCostForwards.add(makeForward("Aerith", "Earth", 2, 5000));

		ActionResolver.parse(CLOUD_11_136S, makeForward("Cloud", "Earth", 2, 5000))
				.accept(mw.buildGameContext(false));

		assertTrue(mw.p2ForwardCards.contains(three), "cost 2 + 1");
		assertFalse(mw.p2ForwardCards.contains(four));
		assertTrue(mw.gameState.getP2MainDeck().contains(four));
	}

	@Test
	void magicPotPlaysTheForwardNamedLikeTheOnePaidNotItself() {
		MainWindow mw = new MainWindow();
		CardData magicPot = makeJobCard("Magic Pot", "Earth", "Monster", null);
		CardData goblin = makeForward("Goblin", "Earth", 1, 2000);
		CardData other  = makeForward("Bomb", "Fire", 1, 2000);
		for (CardData c : List.of(goblin, other)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}
		mw.lastBzCostForwards.add(makeForward("Goblin", "Earth", 1, 2000));

		ActionResolver.parse(MAGIC_POT_4_094R, magicPot).accept(mw.buildGameContext(false));

		assertEquals(List.of(goblin), mw.p2ForwardCards.stream().filter(Objects::nonNull).toList());
		assertTrue(mw.gameState.getP2MainDeck().contains(other));
	}

	@Test
	void aCostKeyedSearchWithNoForwardPaidFetchesNothing() {
		MainWindow mw = new MainWindow();
		CardData any = makeForward("Tifa", "Earth", 3, 7000);
		mw.gameState.getIdentity().put(any, false);
		mw.gameState.getP2MainDeck().add(any);

		ActionResolver.parse(CLOUD_11_136S, makeForward("Cloud", "Earth", 2, 5000))
				.accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP2MainDeck().contains(any));
		assertFalse(mw.p2ForwardCards.contains(any));
	}

	@Test
	void onionKnightLeavesThenFetchesTheSage() {
		MainWindow mw = new MainWindow();
		CardData ninja = makeJobCard("Onion Knight", "Wind", "Forward", "Ninja");
		CardData sage  = makeJobCard("Onion Knight", "Wind", "Forward", "Sage");
		CardData knight = makeJobCard("Onion Knight", "Wind", "Forward", "Knight");
		mw.gameState.getIdentity().put(ninja, false);
		mw.placeP2CardInForwardZone(ninja);
		for (CardData c : List.of(knight, sage)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}

		ActionResolver.parse(ONION_KNIGHT_4_054L, ninja).accept(mw.buildGameContext(false));

		assertTrue(mw.p2ForwardCards.contains(sage), "the Sage is played");
		assertFalse(mw.p2ForwardCards.contains(ninja), "Onion Knight left the field");
		assertTrue(mw.gameState.getP2MainDeck().contains(ninja));
		assertTrue(mw.gameState.getP2MainDeck().contains(knight), "the name alone is not enough");
	}

	@Test
	void onionKnightOffTheFieldSearchesNothing() {
		MainWindow mw = new MainWindow();
		CardData ninja = makeJobCard("Onion Knight", "Wind", "Forward", "Ninja");
		CardData sage  = makeJobCard("Onion Knight", "Wind", "Forward", "Sage");
		mw.gameState.getIdentity().put(sage, false);
		mw.gameState.getP2MainDeck().add(sage);

		ActionResolver.parse(ONION_KNIGHT_4_054L, ninja).accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP2MainDeck().contains(sage), "\"If you do so\" was not satisfied");
		assertFalse(mw.p2ForwardCards.contains(sage));
	}

	@Test
	void meiaCastsWithBothRiders() {
		Consumer<GameContext> fn = ActionResolver.parse(MEIA_16_123L, makeForward("Meia", "Water", 1, 1000));
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);
		verify(ctx).castSummonFromHandDiscountedAnyElement(3, true);
		verify(ctx, never()).castSummonFromHandDiscounted(anyInt());
	}

	@Test
	void meiasSummonIsRemovedFromTheGameAfterUse() {
		MainWindow mw = new MainWindow();
		CardData summon = makeSummon("Ifrit", "Fire", 3, "");
		mw.gameState.getIdentity().put(summon, false);
		mw.gameState.getP2Hand().add(summon);
		// 3 off a cost of 3 floors at 1, and the CPU pays what its cast costs.
		CardData payer = makePlainBackup("Payer", "Water", 2);
		mw.gameState.getIdentity().put(payer, false);
		mw.p2BackupCards[0]  = payer;
		mw.p2BackupStates[0] = CardState.ACTIVE;

		mw.buildGameContext(false).castSummonFromHandDiscountedAnyElement(3, true);

		assertTrue(mw.gameState.getP2Hand().isEmpty());
		assertTrue(mw.rfgAfterUseSummons.contains(summon), "removed after use, not Break Zoned");
		assertTrue(mw.activeCostReductions.isEmpty(), "the discount does not outlive the cast");
	}

	// =========================================================================================
	// Auto abilities wired back up. Each was declined by the partial-parse work because nothing
	// read the cost or count in front of its "When/If you do so" payoff. The phase triggers now
	// lift a leading "you may" when the inline layer claims the rest (CardData), 15-061H Lehko's
	// cast-count gate is its own inline shape, and a mandatory "select … Put it into the Break
	// Zone" joins the select-then-put rewrite. Driven as P2, where the AI accepts. The two LB cards
	// this wired, 29-120R Seymour and 22-122L Tidus's count gate, are in LimitBehaviorTest.
	// =========================================================================================


	@Test
	void paineTradesHerselfForAnotherPaineFromHand() {
		MainWindow mw = new MainWindow();
		CardData paine = makeTextCard("Paine", "Wind", "Forward", 2, 5000, null,
				"At the end of each of your turns, you may put Paine into the Break Zone. If you do so, "
				+ "play 1 Card Name Paine from your hand onto the field.");
		CardData next = makeForward("Paine", "Wind", 4, 8000);
		mw.gameState.getIdentity().put(paine, false);
		mw.gameState.getIdentity().put(next, false);
		mw.placeP2CardInForwardZone(paine);
		mw.gameState.getP2Hand().add(next);
		assertTrue(paine.autoAbilities().get(0).youMay(), "the phase trigger's \"you may\" is lifted");

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
		resolveStack(mw);

		assertTrue(mw.gameState.getP2BreakZone().contains(paine));
		assertTrue(mw.p2ForwardCards.contains(next));
		assertTrue(mw.gameState.getP2Hand().isEmpty());
	}

	@Test
	void floweringCactoidSacrificesItselfForTenThousand() {
		MainWindow mw = new MainWindow();
		CardData cactoid = makeTextCard("Flowering Cactoid", "Earth", "Monster", 2, 0, null,
				"At the end of each of your turns, you may put Flowering Cactoid into the Break Zone. "
				+ "When you do so, choose 1 Forward opponent controls. Deal it 10000 damage.");
		CardData victim = makeForward("Victim", "Fire", 5, 9000);
		mw.gameState.getIdentity().put(cactoid, false);
		mw.gameState.getIdentity().put(victim, true);
		mw.placeCardInForwardZone(victim);
		mw.placeP2CardInMonsterZone(cactoid);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
		resolveStack(mw);

		assertTrue(mw.gameState.getP2BreakZone().contains(cactoid), "the price is paid");
		assertFalse(mw.p1ForwardCards.contains(victim), "and 10000 breaks a 9000 Forward");
	}

	private static final String LEHKO_3_OR_4 = "At the end of each of your turns, if you have cast 3 or 4 "
			+ "cards this turn, you may put Lehko Habhoka into the Break Zone. If you do so, search for 1 "
			+ "Character of cost 4 or less and play it onto the field.";

	@Test
	void lehkoSearchesWhenTheCastCountFits() {
		MainWindow mw = new MainWindow();
		CardData lehko = makeTextCard("Lehko Habhoka", "Wind", "Backup", 4, 0, null, LEHKO_3_OR_4);
		CardData four = makeForward("Fran", "Wind", 4, 8000);
		mw.gameState.getIdentity().put(lehko, false);
		mw.gameState.getIdentity().put(four, false);
		mw.gameState.getP2MainDeck().add(four);
		mw.placeP2CardInFirstBackupSlot(lehko);
		mw.turn(false).cardsCastThisTurn = 3;

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
		resolveStack(mw);

		assertTrue(mw.gameState.getP2BreakZone().contains(lehko));
		assertTrue(mw.p2ForwardCards.contains(four));
	}

	@Test
	void lehkoStaysPutOutsideTheCastCount() {
		for (int cast : new int[]{ 2, 5 }) {
			MainWindow mw = new MainWindow();
			CardData lehko = makeTextCard("Lehko Habhoka", "Wind", "Backup", 4, 0, null, LEHKO_3_OR_4);
			CardData four = makeForward("Fran", "Wind", 4, 8000);
			mw.gameState.getIdentity().put(lehko, false);
			mw.gameState.getIdentity().put(four, false);
			mw.gameState.getP2MainDeck().add(four);
			mw.placeP2CardInFirstBackupSlot(lehko);
			mw.turn(false).cardsCastThisTurn = cast;

			mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);

			assertFalse(mw.gameState.getP2BreakZone().contains(lehko), cast + " casts: Lehko stays");
			assertTrue(mw.gameState.getP2MainDeck().contains(four), cast + " casts: nothing searched");
		}
	}

	@Test
	void warriorOfLightPaysXForAStandardUnitOfCostX() {
		MainWindow mw = new MainWindow();
		CardData wol = makeTextCard("Warrior of Light", "Earth", "Forward", 4, 8000, null,
				"At the beginning of the Attack Phase during each of your turns, you may pay 《X》. When "
				+ "you do so, choose 1 Job Standard Unit of cost X in your Break Zone. Play it onto the field.");
		CardData unit = makeTextCard("Soldier", "Earth", "Forward", 1, 3000, "Standard Unit", "");
		CardData dearer = makeTextCard("Knight", "Earth", "Forward", 2, 5000, "Standard Unit", "");
		mw.gameState.getIdentity().put(wol, false);
		mw.gameState.getIdentity().put(unit, false);
		mw.gameState.getIdentity().put(dearer, false);
		mw.gameState.getP2BreakZone().add(unit);
		mw.gameState.getP2BreakZone().add(dearer);
		mw.p2BackupCards[0]  = makePlainBackup("Backup", "Earth", 1);
		mw.p2BackupStates[0] = CardState.ACTIVE;
		mw.placeP2CardInForwardZone(wol);
		assertTrue(wol.autoAbilities().get(0).youMay());

		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfAttackPhase(false);
		resolveStack(mw);

		// The AI buys one unit of X, so only the cost-1 unit qualifies.
		assertTrue(mw.p2ForwardCards.contains(unit), "cost 1 = X");
		assertTrue(mw.gameState.getP2BreakZone().contains(dearer));
		assertEquals(CardState.DULL, mw.p2BackupStates[0], "X was paid");
	}

	@Test
	void verstaelTakesCharactersOfCostFiveOrMore() {
		MainWindow mw = new MainWindow();
		CardData five  = makeForward("Ravus", "Ice", 5, 9000);
		CardData three = makeForward("Aranea", "Ice", 3, 7000);
		CardData six   = makePlainBackup("Ardyn", "Ice", 6);
		CardData summon = makeSummon("Shiva", "Ice", 7, "");
		stackP2Deck(mw, five, three, six, summon);

		ActionResolver.parse("reveal the top 5 cards of your deck. Add up to 3 Characters of cost 5 or "
				+ "more among them to your hand and return the other cards to the bottom of your deck in "
				+ "any order.", makeForward("Verstael", "Ice", 5, 8000)).accept(mw.buildGameContext(false));

		assertEquals(Set.of(five, six), Set.copyOf(mw.gameState.getP2Hand()),
				"cost 5 or more, and a Summon is not a Character");
		assertTrue(mw.gameState.getP2MainDeck().containsAll(List.of(three, summon)));
	}

	@Test
	void phoenixTakesFireOrCategoryXviCards() {
		MainWindow mw = new MainWindow();
		CardData fire   = makeForward("Ifrit", "Fire", 3, 7000);
		CardData xvi    = makeCategoryForward("Jill", "Ice", "XVI");
		CardData neither = makeForward("Shiva", "Ice", 3, 7000);
		stackP2Deck(mw, fire, xvi, neither);

		ActionResolver.parse("reveal the top 4 cards of your deck. Add up to 2 Fire cards and/or "
				+ "Category XVI cards among them to your hand and return the other cards to the bottom of "
				+ "your deck in any order.", makeForward("Phoenix (XVI)", "Fire", 3, 7000))
				.accept(mw.buildGameContext(false));

		assertEquals(Set.of(fire, xvi), Set.copyOf(mw.gameState.getP2Hand()));
		assertTrue(mw.gameState.getP2MainDeck().contains(neither));
	}

	@Test
	void ayamePlaysOneSamuraiAndAddsAnother() {
		MainWindow mw = new MainWindow();
		CardData cheap = makeTextCard("Kotetsu", "Fire", "Forward", 3, 6000, "Samurai", "");
		CardData named = makeTextCard("Samurai", "Fire", "Forward", 7, 9000, null, "");
		stackP2Deck(mw, cheap, named);

		ActionResolver.parse("reveal the top 2 cards of your deck. Play up to 1 Job Samurai or Card Name "
				+ "Samurai of cost 3 or less among them onto the field, add up to 1 Job Samurai or Card "
				+ "Name Samurai of cost 9 or less among them to your hand, and return the other cards to "
				+ "the bottom of your deck in any order.", makeForward("Ayame", "Fire", 5, 8000))
				.accept(mw.buildGameContext(false));

		assertTrue(mw.p2ForwardCards.contains(cheap), "the cost-3 Samurai is played");
		assertEquals(List.of(named), mw.gameState.getP2Hand(), "the Card Name Samurai goes to hand");
	}

	@Test
	void avalancheMemberDiscardsOnlyACategoryViiCharacter() {
		CardData vii   = makeCategoryForward("Barret", "Fire", "VII");
		CardData other = makeCategoryForward("Squall", "Ice", "VIII");
		CardData summon = makeSummon("Ifrit", "Fire", 3, "");
		assertTrue(CardFilters.matchesDiscardType(vii, "Category VII Character"));
		assertFalse(CardFilters.matchesDiscardType(other, "Category VII Character"));
		assertFalse(CardFilters.matchesDiscardType(summon, "Category VII Character"), "not a Character");

		Consumer<GameContext> fn = ActionResolver.parse("discard 1 Category VII Character. When you do so, "
				+ "choose 1 Forward. Deal it 7000 damage.", makeForward("AVALANCHE Member", "Fire", 2, 5000));
		assertNotNull(fn);
		MainWindow mw = new MainWindow();
		mw.gameState.getIdentity().put(other, false);
		mw.gameState.getP2Hand().add(other);
		CardData victim = makeForward("Victim", "Ice", 3, 7000);
		mw.gameState.getIdentity().put(victim, true);
		mw.placeCardInForwardZone(victim);

		fn.accept(mw.buildGameContext(false));

		assertEquals(List.of(other), mw.gameState.getP2Hand(), "no Category VII card, no discard");
		assertTrue(mw.p1ForwardCards.contains(victim), "and no payoff");

		mw.gameState.getIdentity().put(vii, false);
		mw.gameState.getP2Hand().add(vii);
		fn.accept(mw.buildGameContext(false));
		resolveStack(mw);

		assertEquals(List.of(other), mw.gameState.getP2Hand(), "the Category VII card is the one discarded");
		assertFalse(mw.p1ForwardCards.contains(victim), "7000 breaks the 7000 Forward");
	}

	/** A P1 Forward owned by P1 at slot 0, the one target the P2 payoffs below can aim at. */
	private static CardData p1Target(MainWindow mw, int power) {
		CardData t = makeForward("Target", "Ice", 3, power);
		mw.gameState.getIdentity().put(t, true);
		mw.placeCardInForwardZone(t);
		return t;
	}

	@Test
	void warriorDealsThreeThousandPerBackupDulled() {
		MainWindow mw = new MainWindow();
		activeP2Backups(mw, "Fire", 2);
		p1Target(mw, 6000);

		ActionResolver.parse("dull any number of active Backups you control. When you do so, choose 1 "
				+ "Forward. Deal it 3000 damage for each Backup you dulled due to this ability.",
				makeForward("Warrior", "Fire", 3, 7000)).accept(mw.buildGameContext(false));
		resolveStack(mw);   // the payoff, its own entry on the Stack

		assertEquals(2, dullP2Backups(mw));
		assertEquals(List.of(), mw.p1ForwardCards, "3000 for each of 2");
	}

	@Test
	void illuaCountsOnlyFireBackupsAndGrowsWithThem() {
		MainWindow mw = new MainWindow();
		CardData illua = makeForward("Illua", "Fire", 1, 5000);
		mw.gameState.getIdentity().put(illua, false);
		mw.placeP2CardInForwardZone(illua);
		activeP2Backups(mw, "Fire", 2);
		CardData ice = makePlainBackup("Ice Backup", "Ice", 1);
		mw.gameState.getIdentity().put(ice, false);
		mw.placeP2CardInFirstBackupSlot(ice);
		java.util.Arrays.fill(mw.p2BackupStates, CardState.ACTIVE);
		p1Target(mw, 9000);

		ActionResolver.parse("dull any number of active Fire Backups you control. When you do so, choose 1 "
				+ "Forward. Deal it 3000 damage for each Backup you dulled due to this ability and Illua gains "
				+ "+3000 power for each Backup you dulled due to this ability until the end of the turn.",
				illua).accept(mw.buildGameContext(false));
		resolveStack(mw);   // the payoff, its own entry on the Stack

		assertEquals(2, dullP2Backups(mw), "the Ice Backup is not a Fire Backup");
		assertEquals(6000, (int) mw.p1ForwardDamage.get(0));
		assertEquals(11000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(illua)), "+3000 for each of 2");
	}

	@Test
	void warriorWithNothingToDullDoesNothing() {
		MainWindow mw = new MainWindow();
		p1Target(mw, 9000);

		ActionResolver.parse("dull any number of active Backups you control. When you do so, choose 1 "
				+ "Forward. Deal it 3000 damage for each Backup you dulled due to this ability.",
				makeForward("Warrior", "Fire", 3, 7000)).accept(mw.buildGameContext(false));

		assertEquals(0, (int) mw.p1ForwardDamage.get(0));
	}

	@Test
	void viviDealsTwoThousandPerLightningCardRevealed() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP2Hand().addAll(List.of(makeForward("L1", "Lightning", 1, 1000),
				makeForward("L2", "Lightning", 1, 1000), makeForward("F1", "Fire", 1, 1000)));
		p1Target(mw, 9000);

		ActionResolver.parse("reveal any number of Lightning cards from your hand. When you do so, choose 1 "
				+ "Forward. Deal it 2000 damage for each card you revealed.",
				makeForward("Vivi", "Lightning", 1, 3000)).accept(mw.buildGameContext(false));
		resolveStack(mw);   // the payoff, its own entry on the Stack

		assertEquals(4000, (int) mw.p1ForwardDamage.get(0), "2 Lightning cards, the Fire one not offered");
		assertEquals(3, mw.gameState.getP2Hand().size(), "revealing keeps the cards in hand");
	}

	private static final String DRAGOON_12_089C = "reveal any number of Job Dragoon or Card Name Dragoon "
			+ "from your hand. When you reveal 1 or more, Dragoon gains Haste until the end of the turn. In "
			+ "addition, when you reveal 4 or more, choose 1 Forward. Break it.";

	@Test
	void dragoonBreaksOnlyAtFour() {
		for (int held : new int[]{ 3, 4 }) {
			MainWindow mw = new MainWindow();
			for (int i = 0; i < held; i++)
				mw.gameState.getP2Hand().add(makeTextCard("Kain" + i, "Wind", "Forward", 3, 7000, "Dragoon", ""));
			CardData target = p1Target(mw, 9000);

			ActionResolver.parse(DRAGOON_12_089C, makeForward("Dragoon", "Lightning", 3, 7000))
					.accept(mw.buildGameContext(false));
			resolveStack(mw);

			assertEquals(held < 4, mw.p1ForwardCards.contains(target), held + " revealed");
		}
	}

	@Test
	void exdeathRemovesOnePerCostThenBreaksUpToThatCost() {
		MainWindow mw = new MainWindow();
		for (int cost : new int[]{ 2, 2, 3 }) {
			CardData f = makeForward("Dead" + cost, "Lightning", cost, 5000);
			mw.gameState.getIdentity().put(f, false);
			mw.gameState.getP2BreakZone().add(f);
		}
		CardData cheap = makeForward("Cheap", "Ice", 2, 5000);
		CardData dear  = makeForward("Dear", "Ice", 5, 9000);
		for (CardData c : List.of(cheap, dear)) {
			mw.gameState.getIdentity().put(c, true);
			mw.placeCardInForwardZone(c);
		}

		ActionResolver.parse("remove any number of Forwards in your Break Zone, each of a different cost, "
				+ "from the game. When you do so, choose 1 Forward of cost equal to or less than the number "
				+ "of cards you removed. Break it.", makePlainBackup("Exdeath", "Lightning", 4))
				.accept(mw.buildGameContext(false));
		resolveStack(mw);   // the payoff, its own entry on the Stack

		assertEquals(1, mw.gameState.getP2BreakZone().size(), "one of each cost removed, the second 2 left");
		assertFalse(mw.p1ForwardCards.contains(cheap), "2 removed, so a cost-2 Forward can be broken");
		assertTrue(mw.p1ForwardCards.contains(dear));
	}

	@Test
	void selhteusPlaysAForwardCostingNoMoreThanTheRemovedCount() {
		MainWindow mw = new MainWindow();
		for (String elem : new String[]{ "Fire", "Ice", "Wind" }) {
			CardData f = makeForward("Old " + elem, elem, 3, 5000);
			mw.gameState.getIdentity().put(f, false);
			mw.gameState.getP2BreakZone().add(f);
		}
		CardData two  = makeForward("Two", "Fire", 2, 5000);
		CardData four = makeForward("Four", "Fire", 4, 8000);
		stackP2Deck(mw, four, two);

		ActionResolver.parse("remove up to 5 Fire Forwards and/or Ice Forwards in your Break Zone from the "
				+ "game. Then, reveal the top 5 cards of your deck. Play 1 Forward of cost equal to or less "
				+ "than the number of removed cards among them onto the field and return the other cards to "
				+ "the bottom of your deck in any order.", makeForward("Selh'teus", "Fire", 4, 8000))
				.accept(mw.buildGameContext(false));

		assertEquals(1, mw.gameState.getP2BreakZone().size(), "the Wind Forward is not Fire or Ice");
		assertTrue(mw.p2ForwardCards.contains(two), "2 removed: cost 2 fits");
		assertFalse(mw.p2ForwardCards.contains(four));
	}

	private static final String SALAMANDER_25_010H = "When Salamander (III) enters the field or attacks, you "
			+ "may pay 《Fire》《Fire》《Fire》《2》 or 《C》《C》. When you do so, choose up to 2 Forwards. Deal them "
			+ "9000 damage.";

	@Test
	void salamanderPaysWithCrystalsWhenItHasNoCp() {
		MainWindow mw = new MainWindow();
		CardData salamander = makeTextCard("Salamander (III)", "Fire", "Forward", 3, 7000, null, SALAMANDER_25_010H);
		mw.gameState.getIdentity().put(salamander, false);
		mw.placeP2CardInForwardZone(salamander);
		mw.gameState.addP2Crystals(2);
		CardData a = p1Target(mw, 8000);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(salamander, false);
		resolveStack(mw);

		assertEquals(0, mw.gameState.getP2Crystals(), "《C》《C》 was paid");
		assertFalse(mw.p1ForwardCards.contains(a), "9000 breaks the 8000 Forward");
	}

	@Test
	void salamanderPrefersCpAndKeepsItsCrystals() {
		MainWindow mw = new MainWindow();
		CardData salamander = makeTextCard("Salamander (III)", "Fire", "Forward", 3, 7000, null, SALAMANDER_25_010H);
		mw.gameState.getIdentity().put(salamander, false);
		mw.placeP2CardInForwardZone(salamander);
		activeP2Backups(mw, "Fire", 5);
		mw.gameState.addP2Crystals(2);
		p1Target(mw, 8000);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(salamander, false);
		resolveStack(mw);

		assertEquals(2, mw.gameState.getP2Crystals());
		assertEquals(5, dullP2Backups(mw), "《Fire》《Fire》《Fire》《2》 is five CP");
	}

	@Test
	void salamanderWithNeitherPriceDoesNothing() {
		MainWindow mw = new MainWindow();
		CardData salamander = makeTextCard("Salamander (III)", "Fire", "Forward", 3, 7000, null, SALAMANDER_25_010H);
		mw.gameState.getIdentity().put(salamander, false);
		mw.placeP2CardInForwardZone(salamander);
		mw.gameState.addP2Crystals(1);
		CardData a = p1Target(mw, 8000);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(salamander, false);

		assertEquals(1, mw.gameState.getP2Crystals());
		assertTrue(mw.p1ForwardCards.contains(a));
	}

	@Test
	void gumbahsCorrectedTextSearches() {
		assertEquals("SearchDeck", ActionResolver.matchedPatternName(
				"search for 1 Card Name Gumbah and play it onto the field dull.", makePlainBackup("Gumbah", "Ice", 2)));
	}

	@Test
	void theOrFormStillTakesOnlyOneBranch() {
		RevealBranch any = new RevealBranch(1, null, "Character", null, -1, null);
		List<CardData> cards = List.of(makeForward("A", "Fire", 3, 5000), makeForward("B", "Fire", 2, 5000));
		DeckLookDecision or = LookAtDeckDialogs.cpuRevealAddToHandOrPlayOntoField(
				cards, any, any, RevealRest.BOTTOM);
		assertEquals(1, or.toHand().size() + or.toField().size());
		DeckLookDecision and = LookAtDeckDialogs.cpuRevealAddToHandOrPlayOntoField(
				cards, any, any, RevealRest.BOTTOM, true);
		assertEquals(List.of(0), and.toField());
		assertEquals(List.of(1), and.toHand());
	}

	// =========================================================================================
	// 24-070L Lightning. Her action ability is used from the hand and plays her from there, at a
	// cost of 《1》 and a Lightning removed from the Break Zone; her auto removes an attacking or
	// blocking Forward and then returns her to hand.
	// =========================================================================================

	private static final String LIGHTNING_24_070L = "When Lightning blocks or is blocked, choose 1 attacking or "
			+ "blocking Forward opponent controls. Remove it from the game and return Lightning to its owner's "
			+ "hand.[[br]]《1》, reveal Lightning from your hand, remove 1 Card Name Lightning in the Break Zone "
			+ "from the game: Play Lightning onto the field. You can only use this ability if Lightning is in "
			+ "your hand.";

	@Test
	void lightningsHandAbilityReadsItsWholeCost() {
		List<ActionAbility> abilities = CardData.parseActionAbilities(LIGHTNING_24_070L);
		assertEquals(1, abilities.size());
		ActionAbility ab = abilities.get(0);
		assertTrue(ab.whileCardInHand());
		assertEquals(List.of(""), ab.cpCost(), "《1》");
		assertEquals(List.of(new RemoveFromGameCost("BREAK_ZONE", 1, "Lightning", null, null, null)),
				ab.removeFromGameCosts(), "the auto's \"Remove it from the game\" is not this cost");
	}

	@Test
	void aRemoveCostDoesNotStartInThePreviousAbility() {
		List<ActionAbility> lenne = CardData.parseActionAbilities("At the beginning of the Attack Phase during "
				+ "each of your turns, remove the top card of your deck from the game. You can cast it at any time "
				+ "you could normally cast it this turn.[[br]]《1》, remove Lenne from the game: Choose 1 Summon in "
				+ "your Break Zone. Remove it from the game. During this game, you can cast it at any time you "
				+ "could normally cast it.");
		assertEquals(1, lenne.size());
		assertEquals(List.of(""), lenne.get(0).cpCost());
		assertEquals("Lenne", lenne.get(0).removeFromGameCosts().get(0).cardName());

		List<ActionAbility> lightning = CardData.parseActionAbilities("When Lightning in any zone is removed "
				+ "from the game, you may pay 《4》. When you do so, choose 1 Forward opponent controls. Remove it "
				+ "from the game.[[br]]《6》, remove Lightning in your Break Zone from the game: Search for 1 Card "
				+ "Name Lightning of cost 6 or less and play it onto the field. You can only use this ability "
				+ "during your turn and if Lightning is in the Break Zone.");
		assertEquals(1, lightning.size());
		assertEquals(6, lightning.get(0).cpCost().size(), "《6》 used to be swallowed with the auto's text");
		assertEquals(List.of(new RemoveFromGameCost("BREAK_ZONE", 1, "Lightning", null, null, null, true)),
				lightning.get(0).removeFromGameCosts());
	}

	@Test
	void meiasRemovalCostTakesAnyMobiusCardFromTheBreakZone() {
		List<ActionAbility> meia = CardData.parseActionAbilities("《Dull》, remove 1 Category MOBIUS card in the "
				+ "Break Zone from the game: During this turn, the cost required to cast your next Summon is "
				+ "reduced by 1 (it cannot become 0).");
		assertEquals(1, meia.size());
		RemoveFromGameCost rfg = meia.get(0).removeFromGameCosts().get(0);
		assertEquals(new RemoveFromGameCost("BREAK_ZONE", 1, null, null, "Category MOBIUS card", null), rfg);

		MainWindow mw = new MainWindow();
		mw.gameState.getP1BreakZone().add(makeForward("Other", "Fire", 3, 5000));
		assertFalse(mw.autoAbilityTriggers.rfgCostSatisfied(rfg, true), "no MOBIUS card to remove");
		mw.gameState.getP1BreakZone().add(makeCategoryCard("Wol", "MOBIUS", "Backup"));
		assertTrue(mw.autoAbilityTriggers.rfgCostSatisfied(rfg, true));
	}

	@Test
	void aRevealFromHandCostIsOnlyReadOnAHandAbility() {
		assertTrue(CardData.parseActionAbilities("《1》, reveal Foo from your hand: Draw 1 card.").isEmpty(),
				"nothing guarantees Foo is in hand, and the reveal is not enforced");
	}

	@Test
	void lightningPlaysHerselfFromHandNotFromTheBreakZone() {
		MainWindow mw = new MainWindow();
		CardData inHand = makeTextCard("Lightning", "Earth", "Forward", 2, 7000, null, LIGHTNING_24_070L);
		CardData inBz   = makeTextCard("Lightning", "Earth", "Forward", 2, 7000, null, LIGHTNING_24_070L);
		mw.gameState.getIdentity().put(inHand, true);
		mw.gameState.getIdentity().put(inBz, true);
		mw.gameState.getP1Hand().add(inHand);
		mw.gameState.getP1BreakZone().add(inBz);

		ActionResolver.parse(inHand.actionAbilities().get(0).effectText(), inHand)
				.accept(mw.buildGameContext(true));

		assertTrue(mw.p1ForwardCards.contains(inHand));
		assertTrue(mw.gameState.getP1Hand().isEmpty());
		assertEquals(1, mw.gameState.getP1BreakZone().size(), "the Break Zone copy stays put");
	}

	@Test
	void lightningRemovesTheAttackingOrBlockingForwardAndReturnsToHand() {
		CardData lightning = makeTextCard("Lightning", "Earth", "Forward", 2, 7000, null, LIGHTNING_24_070L);
		GameContext ctx = mock(GameContext.class);
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		stubChosenForwards(ctx, List.of(t));

		ActionResolver.parse(lightning.autoAbilities().get(0).effectText(), lightning).accept(ctx);

		verify(ctx).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				eq("attacking or blocking"), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx).removeTargetFromGame(t);
		verify(ctx).returnNamedCardToOwnersHand("Lightning");
	}

	@Test
	void attackingOrBlockingAdmitsEitherButNotNeither() {
		assertTrue(CardFilters.meetsTargetCondition(CardState.DULL, 0, true, false, "attacking or blocking"));
		assertTrue(CardFilters.meetsTargetCondition(CardState.ACTIVE, 0, false, true, "attacking or blocking"));
		assertFalse(CardFilters.meetsTargetCondition(CardState.ACTIVE, 0, false, false, "attacking or blocking"));
	}

	// =========================================================================================
	// Self-sacrifice watchers of an arriving Forward. "Put [Self] into the Break Zone. If you do so,
	// deal it 8000 damage" — "it" is the Forward that entered. The payoff used to be unread, so the
	// card was put into the Break Zone for nothing; it is now read against the arrival, and read
	// before anything is paid.
	// =========================================================================================

	/** P1's Forward arrives on P1's field and fires P2's watchers. */
	private static CardData arriveOnP1(MainWindow mw, int power) {
		CardData foe = makeForward("Foe", "Ice", 3, power);
		mw.gameState.getIdentity().put(foe, true);
		mw.placeCardInForwardZone(foe);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(foe, true);
		resolveStack(mw);
		return foe;
	}

	@Test
	void grenadeBreaksItselfToDamageTheArrival() {
		MainWindow mw = new MainWindow();
		CardData grenade = makeTextCard("Grenade", "Fire", "Monster", 2, 0, null, "When a Forward of your "
				+ "opponent with 8000 power or less enters the field, put Grenade into the Break Zone. If you "
				+ "do so, deal it 8000 damage.");
		mw.gameState.getIdentity().put(grenade, false);
		mw.placeP2CardInMonsterZone(grenade);

		CardData foe = arriveOnP1(mw, 8000);

		assertTrue(mw.gameState.getP2BreakZone().contains(grenade));
		assertFalse(mw.p1ForwardCards.contains(foe), "8000 damage breaks the 8000 Forward");
	}

	@Test
	void grenadeIgnoresAnArrivalOverItsPowerBound() {
		MainWindow mw = new MainWindow();
		CardData grenade = makeTextCard("Grenade", "Fire", "Monster", 2, 0, null, "When a Forward of your "
				+ "opponent with 8000 power or less enters the field, put Grenade into the Break Zone. If you "
				+ "do so, deal it 8000 damage.");
		mw.gameState.getIdentity().put(grenade, false);
		mw.placeP2CardInMonsterZone(grenade);

		CardData foe = arriveOnP1(mw, 9000);

		assertTrue(mw.p2MonsterCards.contains(grenade), "\"with 8000 power or less\" is a bound");
		assertTrue(mw.p1ForwardCards.contains(foe));
	}

	@Test
	void buffasaurDealsItsDamageAndThenItsDrawback() {
		MainWindow mw = new MainWindow();
		CardData buffasaur = makeTextCard("Buffasaur", "Fire", "Monster", 2, 0, null, "When a Forward of "
				+ "your opponent enters the field, you may put Buffasaur into the Break Zone. When you do so, "
				+ "deal it 8000 damage. Buffasaur deals you 1 point of damage.");
		mw.gameState.getIdentity().put(buffasaur, false);
		mw.placeP2CardInMonsterZone(buffasaur);
		stackP2Deck(mw, makeForward("Top", "Fire", 1, 1000));

		CardData foe = arriveOnP1(mw, 7000);

		assertTrue(mw.gameState.getP2BreakZone().contains(buffasaur));
		assertFalse(mw.p1ForwardCards.contains(foe), "the 8000 used to be dropped");
		assertEquals(1, mw.gameState.getP2DamageZone().size());
	}

	@Test
	void selphiesGrantReachesTheArrivalThroughTheTriggerBatch() {
		// The enters-field watchers are collected into a batch and resolved after the watcher has
		// cleared the arriving card, so it has to travel on the batch item.
		MainWindow mw = new MainWindow();
		CardData selphie = makeAutoAbilityForward("Selphie", "Fire", 5000,
				"When a Multi-Element Forward enters your field, " + SELPHIE_13_009H);
		mw.gameState.getIdentity().put(selphie, false);
		mw.placeP2CardInForwardZone(selphie);
		activeP2Backups(mw, "Fire", 1);
		CardData arrival = makeForward("Arriving", "Fire/Ice", 4, 7000);
		mw.gameState.getIdentity().put(arrival, false);
		mw.placeP2CardInForwardZone(arrival);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(arrival, false);
		resolveStack(mw);

		assertEquals(2000, mw.p2ForwardPowerBoost.get(mw.p2ForwardCards.indexOf(arrival)));
	}

	// =========================================================================================
	// Use conditions shared by the field, Break Zone and hand. Six restrictions were enforced
	// nowhere: 11-130L, 18-040H, 26-057C and 29-011H had no field to hold them, 25-017R and 21-134S
	// lost their control condition on a Break Zone ability, and 21-057R Fran's "a Card Name Balthier
	// has entered your field this turn" was parsed and never read.
	// =========================================================================================

	private static ActionAbility soleAction(String text) {
		List<ActionAbility> abs = CardData.parseActionAbilities(text);
		assertEquals(1, abs.size(), text);
		return abs.get(0);
	}

	@Test
	void eachPlayersDamageGatesTheAbility() {
		MainWindow mw = new MainWindow();
		CardData src = makeForward("Src", "Fire", 3, 7000);
		ActionAbility ab = soleAction("《1》: Draw 1 card. You can only use this ability if each player has "
				+ "received 5 points of damage or more.");
		for (int i = 0; i < 5; i++) mw.gameState.getP1DamageZone().add(makeForward("D" + i, "Fire", 1, 1000));
		assertFalse(UseConditions.met(mw, ab, src, true), "only one player is at 5");
		for (int i = 0; i < 5; i++) mw.gameState.getP2DamageZone().add(makeForward("E" + i, "Fire", 1, 1000));
		assertTrue(UseConditions.met(mw, ab, src, true));
	}

	@Test
	void castCountAndBreakZoneElementCountGateTheirAbilities() {
		MainWindow mw = new MainWindow();
		CardData src = makeForward("Src", "Fire", 3, 7000);
		ActionAbility cast = soleAction("《1》: Draw 1 card. You can only use this ability if you have cast 2 or "
				+ "more cards this turn and only once per turn.");
		mw.turn(true).cardsCastThisTurn = 1;
		assertFalse(UseConditions.met(mw, cast, src, true));
		mw.turn(true).cardsCastThisTurn = 2;
		assertTrue(UseConditions.met(mw, cast, src, true));

		ActionAbility wind = soleAction("《1》: Draw 1 card. You can only use this ability if there are 15 or "
				+ "more Wind cards in your Break Zone.");
		for (int i = 0; i < 14; i++) mw.gameState.getP1BreakZone().add(makeForward("W" + i, "Wind", 1, 1000));
		mw.gameState.getP1BreakZone().add(makeForward("F", "Fire", 1, 1000));
		assertFalse(UseConditions.met(mw, wind, src, true), "14 Wind and a Fire");
		mw.gameState.getP1BreakZone().add(makeForward("W14", "Wind", 1, 1000));
		assertTrue(UseConditions.met(mw, wind, src, true));
	}

	@Test
	void upToThreeTimesPerTurnStopsAtThree() {
		MainWindow mw = new MainWindow();
		CardData src = makeForward("Src", "Fire", 3, 7000);
		ActionAbility ab = soleAction("《1》: Draw 1 card. You can only use this ability up to 3 times per turn.");
		mw.abilityUsesThisTurn.put(src, new java.util.HashMap<>(Map.of(ab.effectText(), 2)));
		assertTrue(UseConditions.met(mw, ab, src, true));
		mw.abilityUsesThisTurn.get(src).put(ab.effectText(), 3);
		assertFalse(UseConditions.met(mw, ab, src, true));
	}

	@Test
	void franNeedsABalthierToHaveEnteredThisTurn() {
		MainWindow mw = new MainWindow();
		CardData fran = makeForward("Fran", "Wind", 3, 7000);
		ActionAbility ab = soleAction("Remove 1 card in your hand from the game: Play Fran onto the field dull. "
				+ "You can only use this ability if a Card Name Balthier has entered your field this turn and "
				+ "if Fran is in the Break Zone.");
		assertEquals("Balthier", ab.requiresCardNameEnteredThisTurn());
		assertFalse(UseConditions.met(mw, ab, fran, true));
		mw.turn(true).charactersEnteredThisTurn.add(makePlainBackup("Balthier", "Wind", 2));
		assertTrue(UseConditions.met(mw, ab, fran, true), "a Backup Balthier counts");
	}

	@Test
	void aBreakZoneAbilityReadsItsControlCondition() {
		ActionAbility ab = soleAction("《1》: Play Red XIII onto the field. You can only use this ability during "
				+ "your Main Phase, if you control 2 or more Category VII Forwards and if Red XIII is in the "
				+ "Break Zone.");
		assertEquals("Red XIII", ab.breakZoneOnly());
		assertNotNull(ab.controlCondition());
		assertEquals(2, ab.controlCondition().minCount());
	}

	@Test
	void louiseIsAHandAbility() {
		ActionAbility ab = soleAction("Discard Louise: Gain 《C》. You can only use this ability during your Main "
				+ "Phase and if Louise is in your hand.");
		assertTrue(ab.whileCardInHand());
		assertTrue(ab.mainPhaseOnly());
	}

	// =========================================================================================
	// 15-088H Vayne: "Before paying the cost to cast Vayne, you can remove any number of active
	// Backups you control from the game to reduce the cost required to cast Vayne by 4 for each
	// Backup you removed this way." Read as a field ability that did nothing; now an alternate cast.
	// =========================================================================================


	@Test
	void vaynesReductionIsReadAndIsNotAFieldAbility() {
		CardData.AltFieldRemovalPerCard r = vayne().altFieldRemovalPerCard();
		assertNotNull(r);
		assertTrue(r.activeOnly());
		assertEquals("Backups", r.type());
		assertEquals(4, r.reductionEach());
		assertTrue(vayne().fieldAbilities().stream().noneMatch(f -> f.effectText().contains("Before paying")));
		MainWindow mw = new MainWindow();
		assertEquals(4, mw.costs.altReducedCost(vayne(), true, 1), "8, less 4 for the one Backup");
		assertEquals(0, mw.costs.altReducedCost(vayne(), true, 3), "floored at 0");
	}

	@Test
	void vayneIsAffordableWithTwoActiveBackupsAndNothingElse() {
		MainWindow mw = new MainWindow();
		activeP1Backups(mw, 2);
		assertTrue(mw.costs.canAffordAltCost(vayne(), -1), "two removed take all 8");
	}

	@Test
	void vayneCannotCountARemovedBackupAsCpToo() {
		MainWindow mw = new MainWindow();
		activeP1Backups(mw, 1);
		assertFalse(mw.costs.canAffordAltCost(vayne(), -1), "one removed leaves 4 CP and nothing to pay it");
		assertFalse(new MainWindow().costs.canAffordAltCost(vayne(), -1), "no Backup, no reduction");
	}

	@Test
	void vaynesBackupsLeaveWhenHeIsPlayed() {
		MainWindow mw = new MainWindow();
		activeP1Backups(mw, 2);
		CardData b0 = mw.p1BackupCards[0], b1 = mw.p1BackupCards[1];
		CardData v = vayne();
		mw.gameState.getIdentity().put(v, true);
		mw.gameState.getP1Hand().add(v);

		mw.executeAltPlay(true, v, 0, new AltPayment(0, List.of(), List.of(0, 1), List.of(), List.of()),
				List.of(), List.of(), Map.of(), null, false);

		assertTrue(mw.p1ForwardCards.contains(v));
		assertNull(mw.p1BackupCards[0]);
		assertNull(mw.p1BackupCards[1]);
		assertTrue(mw.gameState.getP1PermanentRfp().containsAll(List.of(b0, b1)), "removed from the game");
		assertNull(mw.afterCastPayment, "the step is spent");
	}

	// ---- Stronger than printed: 2-134C Horne, 3-111H Jack ---------------------------------------

	@Test
	void horneDrawsPerMoogleAndPutsTheSameNumberBack() {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 2; i++) {
			CardData moogle = makeJobCard("Moogle " + i, "Water", "Backup", "Moogle");
			mw.gameState.getIdentity().put(moogle, false);
			mw.placeP2CardInFirstBackupSlot(moogle);
		}
		stackP2Deck(mw, makeForward("D1", "Fire", 1, 1000), makeForward("D2", "Fire", 1, 1000),
				makeForward("D3", "Fire", 1, 1000), makeForward("D4", "Fire", 1, 1000));
		CardData held = makeForward("Held", "Ice", 2, 5000);
		mw.gameState.getIdentity().put(held, false);
		mw.gameState.getP2Hand().add(held);

		ActionResolver.parse("Draw 1 card for each Job Moogle you control. Then, place as many cards as drawn "
				+ "from your hand at the bottom of your deck in any order.", makePlainBackup("Horne", "Water", 2))
				.accept(mw.buildGameContext(false));

		assertEquals(1, mw.gameState.getP2Hand().size(), "drew 2, put 2 back");
		assertEquals(4, mw.gameState.getP2MainDeck().size());
	}

	@Test
	void jackLosesHisAbilitiesAfterActivating() {
		CardData jack = makeForward("Jack", "Lightning", 1, 7000);
		GameContext ctx = mock(GameContext.class);
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		stubChosenForwards(ctx, List.of(t));

		ActionResolver.parse("Activate Jack. Jack loses all his abilities until the end of the turn.", jack)
				.accept(ctx);

		verify(ctx).activateTarget(t);
		verify(ctx).selfLoseAllAbilitiesUntilEndOfTurn(jack);
	}

	// ---- "Choose … . If <game-state condition>, <followup>" — the general gate ---------------------

	@Test
	void kamlanautBreaksOnlyWithADarkForward() {
		CardData kam = makeForward("Kam'lanaut", "Dark", 5, 9000);
		Consumer<GameContext> fn = ActionResolver.parse("choose 1 Forward. If you control a Dark Forward, break it.", kam);
		for (boolean met : new boolean[]{false, true}) {
			GameContext ctx = mock(GameContext.class);
			ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
			stubChosenForwards(ctx, List.of(t));
			when(ctx.controlConditionMet(any())).thenReturn(met);
			fn.accept(ctx);
			if (met) verify(ctx).breakTarget(t); else verify(ctx, never()).breakTarget(any());
		}
	}

	@Test
	void aBreakZoneCountGatesTheBreak() {
		Consumer<GameContext> fn = ActionResolver.parse("choose 1 Forward opponent controls. If there are 10 or more "
				+ "cards in your Break Zone, break it.", makeForward("Seifer", "Fire", 5, 9000));
		GameContext ctx = mock(GameContext.class);
		stubChosenForwards(ctx, List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		when(ctx.countSelfBreakZoneCardsByType(true, true, true, true)).thenReturn(9);
		fn.accept(ctx);
		verify(ctx, never()).breakTarget(any());
	}

	@Test
	void aTrailingSentenceRunsWhateverTheGateSays() {
		Consumer<GameContext> fn = ActionResolver.parse("choose 1 Forward opponent controls. If you control a Category "
				+ "SOPFFO Character other than Jed, return it to its owner's hand. Draw 1 card.",
				makeForward("Jed", "Water", 3, 7000));
		GameContext ctx = mock(GameContext.class);
		stubChosenForwards(ctx, List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		fn.accept(ctx);
		verify(ctx, never()).returnP2ForwardToHand(anyInt());
		verify(ctx).drawCards(1);
	}

	@Test
	void aPowerConditionMustNameTheSource() {
		String text = "choose 1 Forward opponent controls. If Zell has 10000 power or more, deal it 8000 damage.";
		GameContext ctx = mock(GameContext.class);
		stubChosenForwards(ctx, List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		CardData zell = makeForward("Zell", "Fire", 4, 8000);
		when(ctx.powerOf(zell)).thenReturn(9000);
		ActionResolver.parse(text, zell).accept(ctx);
		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	@Test
	void aJobOrNameBreakZoneCountCountsEachCardOnce() {
		Consumer<GameContext> fn = ActionResolver.parse("choose 1 Forward opponent controls. If you have a total of 7 "
				+ "or more Job Samurai and/or Card Name Samurai in your Break Zone, deal it 9000 damage.",
				makeForward("Ashina", "Fire", 3, 7000));
		// 4 named Samurai, 4 with the Job, 1 of them both: 7 distinct cards.
		for (int both : new int[]{1, 2}) {
			GameContext ctx = mock(GameContext.class);
			stubChosenForwards(ctx, List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
			when(ctx.countSelfBreakZoneCards("Samurai", null)).thenReturn(4);
			when(ctx.countSelfBreakZoneCards(null, "Samurai")).thenReturn(4);
			when(ctx.countSelfBreakZoneCards("Samurai", "Samurai")).thenReturn(both);
			fn.accept(ctx);
			if (both == 1) verify(ctx).damageTarget(any(), eq(9000));
			else verify(ctx, never()).damageTarget(any(), anyInt());
		}
	}

	@Test
	void leslieReadsAnElementExclusionNotACardNamedEarth() {
		DamageInsteadCondition c = ActionResolver.parseDamageInsteadCondition(
				"you control a Forward of an Element other than Earth");
		assertInstanceOf(DamageInsteadCondition.YouControl.class, c);
		DamageInsteadCondition.YouControl yc = (DamageInsteadCondition.YouControl) c;
		assertNull(yc.excludeName());
		assertEquals("Earth", yc.cond().excludeElement());
	}

	@Test
	void lightningBreaksHerTargetAndHerself() {
		MainWindow mw = new MainWindow();
		CardData lightning = makeForward("Lightning", "Lightning", 5, 9000);
		mw.gameState.getIdentity().put(lightning, false);
		mw.placeP2CardInForwardZone(lightning);
		CardData foe = makeForward("Foe", "Fire", 3, 5000);
		mw.gameState.getIdentity().put(foe, true);
		mw.placeCardInForwardZone(foe);

		ActionResolver.parse("Choose 1 Forward opponent controls. Break it and Lightning.", lightning)
				.accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP1BreakZone().contains(foe));
		assertTrue(mw.gameState.getP2BreakZone().contains(lightning), "she breaks herself too");
	}

	@Test
	void aBackupCanBreakItselfByName() {
		MainWindow mw = new MainWindow();
		CardData gurdy = makePlainBackup("Gurdy", "Lightning", 3);
		mw.gameState.getIdentity().put(gurdy, false);
		mw.placeP2CardInFirstBackupSlot(gurdy);
		mw.buildGameContext(false).breakOwnFieldCardNamed("Gurdy");
		assertTrue(mw.gameState.getP2BreakZone().contains(gurdy));
	}

	// ---- Reveal-gated Shantottos: 28-029C, 10-072L ----------------------------------------------

	private static final String SHANTOTTO_28_029C = "reveal the top card of your deck. If it is an Ice card, "
			+ "your opponent discards 1 card. If it has an Element other than Ice, draw 1 card.";

	/** The clauses 28-029C hands to the reveal, captured off a mock. */
	@SuppressWarnings("unchecked")
	private static List<RevealClause> shantottoClauses() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(SHANTOTTO_28_029C, makeForward("Shantotto", "Ice", 2, 5000)).accept(ctx);
		org.mockito.ArgumentCaptor<List<RevealClause>> captor = org.mockito.ArgumentCaptor.forClass(List.class);
		verify(ctx).revealTopDeckCard(captor.capture(), eq(false));
		return captor.getValue();
	}

	@Test
	void shantottosClausesSplitIceFromOtherElements() {
		List<RevealClause> clauses = shantottoClauses();
		assertEquals(2, clauses.size());
		CardData ice = makeForward("Ice", "Ice", 3, 5000), fire = makeForward("Fire", "Fire", 3, 5000),
				dual = makeForward("Dual", "Ice/Fire", 3, 5000);
		assertTrue(clauses.get(0).condition().test(ice));
		assertFalse(clauses.get(1).condition().test(ice), "no Element other than Ice");
		assertFalse(clauses.get(0).condition().test(fire));
		assertTrue(clauses.get(1).condition().test(fire));
		assertTrue(clauses.get(0).condition().test(dual) && clauses.get(1).condition().test(dual));
	}

	@Test
	void anIceAndFireRevealResolvesBothClauses() {
		// Revealed by P2, so no dialog; P1's hand is empty, so the discard asks nobody anything. The
		// draw is the second clause, which used to be skipped once the first had matched.
		MainWindow mw = new MainWindow();
		stackP2Deck(mw, makeForward("Dual", "Ice/Fire", 3, 5000), makeForward("Under", "Fire", 1, 1000));
		ActionResolver.parse(SHANTOTTO_28_029C, makeForward("Shantotto", "Ice", 2, 5000))
				.accept(mw.buildGameContext(false));
		assertEquals(1, mw.gameState.getP2Hand().size(), "the draw resolved after the discard");
	}

	@Test
	void shantottosTiersReadTheRevealedCost() {
		assertTrue(ActionResolver.parseRevealCondition("cost 2 or less").test(makeForward("A", "Fire", 2, 1000)));
		assertFalse(ActionResolver.parseRevealCondition("cost 2 or less").test(makeForward("A", "Fire", 3, 1000)));
		assertTrue(ActionResolver.parseRevealCondition("cost 4 or 5").test(makeForward("A", "Fire", 5, 1000)));
		assertFalse(ActionResolver.parseRevealCondition("cost 4 or 5").test(makeForward("A", "Fire", 6, 1000)));
		assertTrue(ActionResolver.parseRevealCondition("cost 6 or more").test(makeForward("A", "Fire", 7, 1000)));
		assertEquals("RevealTopDeck", ActionResolver.matchedPatternName("reveal the top card of your deck. When the "
				+ "revealed card's cost is 2 or less, choose 1 Summon in your Break Zone. Add it to your hand. When "
				+ "the revealed card's cost is 6 or more, choose 1 Forward opponent controls. Break it.", null));
	}

	// ---- Who may pay 《X》: 17-020R Montblanc, 26-040R Menphina --------------------------------

	private static final String MONTBLANC_17_020R = "When Montblanc enters the field, you may pay 《X》. "
			+ "When you do so, search for 1 Card Name Hurdy of cost X and play it onto the field. You can only "
			+ "use Ice CP to pay 《X》.";

	@Test
	void xPaymentSourceReadsBothRestrictions() {
		Predicate<CardData> ice = AutoAbilityTriggers.xPaymentSource("You can only use Ice CP to pay 《X》.");
		assertTrue(ice.test(makePlainBackup("I", "Ice", 1)));
		assertFalse(ice.test(makePlainBackup("F", "Fire", 1)));

		Predicate<CardData> twelve = AutoAbilityTriggers.xPaymentSource("You can only pay 《X》 with CP produced "
				+ "by Job The Twelve Backups and/or discarding Job The Twelve cards.");
		assertTrue(twelve.test(makeJobCard("Nald'thal", "Fire", "Backup", "The Twelve")));
		assertFalse(twelve.test(makePlainBackup("Other", "Fire", 1)));

		assertNull(AutoAbilityTriggers.xPaymentSource("search for 1 Forward of cost X."));
	}

	@Test
	void theRestrictionSentenceIsNotLeftInThePayoff() {
		assertEquals("search for 1 Card Name Hurdy of cost X and play it onto the field.",
				AutoAbilityTriggers.withoutXPaymentSource("search for 1 Card Name Hurdy of cost X and play it "
						+ "onto the field. You can only use Ice CP to pay 《X》."));
	}

	@Test
	void theAiPaysMontblancsXOnlyWithIce() {
		MainWindow mw = new MainWindow();
		activeP2Backups(mw, "Fire", 1);
		activeP2Backups(mw, "Ice", 1);
		CardData montblanc = makeTextCard("Montblanc", "Ice", "Backup", 2, 0, null, MONTBLANC_17_020R);
		mw.gameState.getIdentity().put(montblanc, false);
		// A Hurdy the one Ice CP reaches: with none in the deck the AI pays nothing at all.
		CardData hurdy = makeTextCard("Hurdy", "Ice", "Forward", 1, 5000, null, "");
		stackP2Deck(mw, hurdy);

		mw.placeP2CardInFirstBackupSlot(montblanc);   // fires its enters-the-field trigger
		resolveStack(mw);

		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c == hurdy), "X = 1 finds the cost-1 Hurdy");
		for (int i = 0; i < mw.p2BackupCards.length; i++) {
			CardData b = mw.p2BackupCards[i];
			if (b == null || b == montblanc) continue;
			assertEquals(b.containsElement("Ice") ? CardState.DULL : CardState.ACTIVE, mw.p2BackupStates[i],
					b.name());
		}
	}

	@Test
	void aMillOrAnyNumberSacrificeIsNotReadAsSelfSacrifice() {
		// The self-sacrifice shape took these and then refused them as not naming the source, so
		// all five did nothing. They belong to parse(), which reads each one whole.
		for (String text : List.of(
				"put the top 2 cards of your deck into the Break Zone. When you do so, choose 1 Forward. "
						+ "It loses 5000 power until the end of the turn.",
				"put any number of Forwards and/or Monsters you control into the Break Zone. When you do "
						+ "so, your opponent selects 1 Forward they control for each Character you put into the "
						+ "Break Zone by this effect (select as many as possible). Put them into the Break Zone. "
						+ "Your opponent discards 1 card for each Character you put into the Break Zone by this "
						+ "effect."))
			assertNull(AutoAbilityTriggers.inlineShapeOf(text), text);
		assertEquals("PutSelfIntoBzIfDoSo", AutoAbilityTriggers.inlineShapeOf(
				"put Grenade into the Break Zone. If you do so, deal it 8000 damage."));
	}

	@Test
	void aMillTriggerNowReachesTheStack() {
		MainWindow mw = new MainWindow();
		CardData miller = makeTextCard("Miller", "Fire", "Forward", 3, 7000, null, "When Miller enters the "
				+ "field, put the top 2 cards of your deck into the Break Zone. When you do so, choose 1 "
				+ "Forward. It loses 5000 power until the end of the turn.");
		mw.gameState.getIdentity().put(miller, false);
		mw.placeP2CardInForwardZone(miller);   // fires its enters-the-field trigger

		assertEquals(1, mw.gameState.getStack().size());
		assertSame(miller, mw.gameState.getStack().get(0).source());
	}

	@Test
	void aSelfSacrificeWithAnUnreadPayoffKeepsTheCard() {
		MainWindow mw = new MainWindow();
		CardData bomb = makeTextCard("Bomb", "Fire", "Monster", 2, 0, null, "When a Forward of your "
				+ "opponent enters the field, put Bomb into the Break Zone. If you do so, frobnicate it.");
		mw.gameState.getIdentity().put(bomb, false);
		mw.placeP2CardInMonsterZone(bomb);

		arriveOnP1(mw, 7000);

		assertTrue(mw.p2MonsterCards.contains(bomb), "not paid for an effect nothing reads");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

	@Test
	void aRemovalJoinedToAnUnreadEffectDeclines() {
		assertNull(ActionResolver.parse("Choose 1 Forward. Remove it from the game and frobnicate the moon.", null));
	}

	// =========================================================================================
	// 19-138S Lightning — "When 1 or more Category XIII Forwards you control attack, all the
	// Forwards you control gain +1000 power until the end of the turn. If 2 or more Category XIII
	// Forwards were attacking this turn, also draw 1 card. If 3 or more Category XIII Forwards were
	// attacking this turn, Lightning also deals your opponent 1 point of damage."
	//
	// The draw was dropped and the damage ran on every attack: its sentence find()s as a plain
	// DealPlayerDamageToOpponent with the threshold in front of it discarded.
	// =========================================================================================

	private static final String LIGHTNING_19_138S_EFFECT =
			"all the Forwards you control gain +1000 power until the end of the turn. If 2 or more "
			+ "Category XIII Forwards were attacking this turn, also draw 1 card. If 3 or more Category "
			+ "XIII Forwards were attacking this turn, Lightning also deals your opponent 1 point of damage.";

	/** Resolves Lightning's payoff for P1 with the given attackers recorded this turn. */
	private static MainWindow resolveLightningAttack(CardData... attackers) {
		MainWindow mw = new MainWindow();
		mw.gameState.getP1MainDeck().addLast(makeForward("Drawn", "Fire", 1, 1000));
		mw.gameState.getP2MainDeck().addLast(makeForward("Damage", "Fire", 1, 1000));
		for (CardData a : attackers) mw.recordAttackDeclared(a);
		Consumer<GameContext> parsed = ActionResolver.parse(LIGHTNING_19_138S_EFFECT, null);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(true));
		return mw;
	}

	@Test
	void lightningOneCategoryXiiiAttackerOnlyBoosts() {
		MainWindow mw = resolveLightningAttack(makeCategoryForward("L", "Light", "XIII"));
		assertTrue(mw.gameState.getP1Hand().isEmpty(), "no draw below 2");
		assertTrue(mw.gameState.getP2DamageZone().isEmpty(), "no damage below 3");
	}

	@Test
	void lightningTwoCategoryXiiiAttackersAlsoDraw() {
		MainWindow mw = resolveLightningAttack(makeCategoryForward("L", "Light", "XIII"),
				makeCategoryForward("Snow", "Ice", "XIII"),
				makeCategoryForward("Outsider", "Fire", "VII"));
		assertEquals(1, mw.gameState.getP1Hand().size(), "two Category XIII attackers draw");
		assertTrue(mw.gameState.getP2DamageZone().isEmpty(), "the Category VII attacker does not count toward 3");
	}

	@Test
	void lightningThreeCategoryXiiiAttackersDrawAndDealDamage() {
		MainWindow mw = resolveLightningAttack(makeCategoryForward("L", "Light", "XIII"),
				makeCategoryForward("Snow", "Ice", "XIII"),
				makeCategoryForward("Hope", "Wind", "XIII"));
		assertEquals(1, mw.gameState.getP1Hand().size());
		assertEquals(1, mw.gameState.getP2DamageZone().size(), "the third tier deals 1 point");
	}

	// =========================================================================================
	// 4-083L Shantotto — "When Shantotto is dealt damage, deal the same amount of damage to all the
	// Forwards other than Shantotto. If a Forward damaged by this ability is put into the Break Zone
	// this turn, remove it from the game instead."
	//
	// The rider was matched and thrown away. It is armed on each Forward before the damage lands,
	// because a lethal hit breaks the Forward inside the damage call.
	// =========================================================================================

	@Test
	void shantottoRemovesTheForwardsHerDamageBreaks() {
		MainWindow mw = new MainWindow();
		CardData shantotto = makeForward("Shantotto", "Earth", 6, 9000);
		CardData small = makeForward("Small", "Fire", 2, 3000);
		CardData big = makeForward("Big", "Fire", 5, 9000);
		placeP2Forward(mw, small);
		placeP2Forward(mw, big);
		String effect = "deal the same amount of damage to all the Forwards other than Shantotto. If a "
				+ "Forward damaged by this ability is put into the Break Zone this turn, remove it from the "
				+ "game instead.";
		Consumer<GameContext> parsed = ActionResolver.parse(effect, shantotto, 4000);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(true));

		assertFalse(mw.p2ForwardCards.contains(small), "4000 breaks the 3000 Forward");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty(), "and it does not reach the Break Zone");
		assertTrue(mw.gameState.getP2PermanentRfp().contains(small), "it is removed from the game instead");
		assertTrue(mw.p2ForwardCards.contains(big), "the 9000 Forward survives the hit");
	}

	// =========================================================================================
	// 27-010L Xande — "When Xande enters the field, name 1 Job. All the Forwards with the named Job
	// opponent controls lose all their abilities until the end of the turn."
	//
	// The Job was named and then nothing read it: the named-Job substitution produces "All the Job
	// <X> Forwards opponent controls …", which the Forward sweep had no Job arm for.
	// =========================================================================================

	@Test
	void xandeSilencesOnlyTheOpposingForwardsOfTheNamedJob() {
		needsJobNames();
		MainWindow mw = new MainWindow();
		CardData xande = makeForward("Xande", "Fire", 5, 9000);
		CardData knight = makeJobCard("Knight One", "Water", "Forward", "Knight");
		CardData plain = makeForward("Plain", "Water", 3, 7000);
		placeP1Forward(mw, knight);
		placeP1Forward(mw, plain);
		// P2 names the Job, so the naming runs without a dialog; P2 shortlists P1's Jobs.
		Consumer<GameContext> parsed = ActionResolver.parse("name 1 Job. All the Forwards with the named "
				+ "Job opponent controls lose all their abilities until the end of the turn.", xande);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(false));

		assertTrue(mw.lostAbilitiesCards.contains(knight), "the Knight loses its abilities");
		assertFalse(mw.lostAbilitiesCards.contains(plain), "a Forward without the Job keeps them");
	}

	// =========================================================================================
	// 8-055C Selkie — "your opponent puts the top 2 cards of his/her deck into the Break Zone. If
	// both cards are of the same type, draw 1 card." The Element sibling's parser, by card type.
	// =========================================================================================

	private static MainWindow resolveSelkie(CardData top, CardData second) {
		MainWindow mw = new MainWindow();
		mw.gameState.getP1MainDeck().addLast(makeForward("Drawn", "Fire", 1, 1000));
		mw.gameState.getP2MainDeck().addLast(top);
		mw.gameState.getP2MainDeck().addLast(second);
		Consumer<GameContext> parsed = ActionResolver.parse("your opponent puts the top 2 cards of his/her "
				+ "deck into the Break Zone. If both cards are of the same type, draw 1 card.", null);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(true));
		return mw;
	}

	@Test
	void selkieDrawsWhenBothMilledCardsShareAType() {
		MainWindow mw = resolveSelkie(makeForward("A", "Fire", 2, 5000), makeForward("B", "Ice", 3, 6000));
		assertEquals(2, mw.gameState.getP2BreakZone().size());
		assertEquals(1, mw.gameState.getP1Hand().size(), "two Forwards: draw 1");
	}

	@Test
	void selkieDoesNotDrawForMixedTypes() {
		MainWindow mw = resolveSelkie(makeForward("A", "Fire", 2, 5000), makePlainBackup("B", "Fire", 2));
		assertEquals(2, mw.gameState.getP2BreakZone().size());
		assertTrue(mw.gameState.getP1Hand().isEmpty(), "a Forward and a Backup: no draw");
	}

	// =========================================================================================
	// 25-096L Tidus — "you may return 1 Backup you control to its owner's hand. If you do so,
	// during this turn, the cost required to cast your next Category X Character is reduced by 3."
	//
	// The discount's pattern had no "Character" type word, so only the return ran.
	// =========================================================================================

	private static final String TIDUS_25_096L_EFFECT = "return 1 Backup you control to its owner's hand. "
			+ "If you do so, during this turn, the cost required to cast your next Category X Character is "
			+ "reduced by 3.";

	@Test
	void tidusDiscountsTheNextCategoryXCharacterOnceABackupReturns() {
		MainWindow mw = new MainWindow();
		CardData backup = makePlainBackup("Helper", "Water", 2);
		placeBackup(mw, backup, false);
		Consumer<GameContext> parsed = ActionResolver.parse(TIDUS_25_096L_EFFECT, null);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP2Hand().contains(backup), "the Backup goes back to hand");
		assertTrue(mw.activeCostReductions.isEmpty(), "the discount is P2's");
		assertEquals(1, mw.p2ActiveCostReductions.size());
		CostReductionModifier mod = mw.p2ActiveCostReductions.get(0);
		assertEquals(3, mod.amount());
		assertEquals("X", mod.categoryFilter());
		assertTrue(mod.inclForwards() && mod.inclBackups() && mod.inclMonsters() && !mod.inclSummons(),
				"a Character: any of the three field types, never a Summon");
	}

	@Test
	void tidusGrantsNoDiscountWithoutABackupToReturn() {
		MainWindow mw = new MainWindow();
		Consumer<GameContext> parsed = ActionResolver.parse(TIDUS_25_096L_EFFECT, null);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(false));
		assertTrue(mw.p2ActiveCostReductions.isEmpty(), "nothing returned, so no discount");
	}

	// "return 1 Backup you control" was read as a card named "1 Backup you control": nothing
	// returned, progress stayed true, and every "When/If you do so" payoff behind it ran free.
	// 10-117H Tidus bounced a Forward for nothing; 6-119C Chime too, by a second route — the
	// sequence parser split off the choose, so "the chosen Forward" became a card name as well.

	@Test
	void tidus10117hBouncesNothingWithoutABackupToReturn() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		placeP1Forward(mw, victim);
		Consumer<GameContext> parsed = ActionResolver.parse("return 1 Backup you control to its owner's "
				+ "hand. When you do so, choose 1 Forward. Return it to its owner's hand.", null);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(false));
		assertTrue(mw.p1ForwardCards.contains(victim), "no Backup returned, so no bounce");
	}

	private static final String CHIME_6_119C_EFFECT = "choose 1 Forward opponent controls. You may return "
			+ "1 Forward you control to its owner's hand. If you do so, return the chosen Forward to its "
			+ "owner's hand.";

	@Test
	void chimeBouncesNothingWithoutAForwardOfHerOwnToReturn() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		placeP1Forward(mw, victim);
		Consumer<GameContext> parsed = ActionResolver.parse(CHIME_6_119C_EFFECT, null);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(false));
		assertTrue(mw.p1ForwardCards.contains(victim));
		assertTrue(mw.gameState.getP1Hand().isEmpty());
	}

	@Test
	void chimeBouncesTheChosenForwardOnceHerOwnReturns() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		CardData own = makeForward("Own", "Water", 2, 5000);
		placeP1Forward(mw, victim);
		placeP2Forward(mw, own);
		Consumer<GameContext> parsed = ActionResolver.parse(CHIME_6_119C_EFFECT, null);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(false));
		assertTrue(mw.gameState.getP2Hand().contains(own), "P2 returns its own Forward");
		assertTrue(mw.gameState.getP1Hand().contains(victim), "and the chosen Forward follows it");
	}

	@Test
	void asuraReturnsAnotherCharacterNeverHerself() {
		MainWindow mw = new MainWindow();
		CardData asura = makeForward("Asura, Manusya of War", "Water", 8, 9000);
		CardData backup = makePlainBackup("Helper", "Water", 2);
		placeP2Forward(mw, asura);
		placeBackup(mw, backup, false);
		Consumer<GameContext> parsed = ActionResolver.parse("return 1 Character other than Asura, Manusya of "
				+ "War you control to its owner's hand. When you do so, all the Forwards other than Asura, "
				+ "Manusya of War lose 8000 power until the end of the turn.", asura);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(false));
		assertTrue(mw.p2ForwardCards.contains(asura), "Asura is excluded from her own return");
		assertTrue(mw.gameState.getP2Hand().contains(backup));
	}

	// =========================================================================================
	// 8-016H Vivi — "choose 1 Forward opponent controls. Deal it 2000 damage. If you control 4 or
	// more Category IX Characters, deal it 7000 damage instead. If you control 7 or more Category
	// IX Characters, deal it 10000 damage instead." The third tier was dropped.
	// =========================================================================================

	private static int vividDamage(int categoryIxCount) {
		MainWindow mw = new MainWindow();
		CardData target = makeForward("Target", "Fire", 6, 11000);
		placeP1Forward(mw, target);
		for (int i = 0; i < categoryIxCount; i++) placeP2Forward(mw, makeCategoryForward("IX " + i, "Fire", "IX"));
		Consumer<GameContext> parsed = ActionResolver.parse("choose 1 Forward opponent controls. Deal it 2000 "
				+ "damage. If you control 4 or more Category IX Characters, deal it 7000 damage instead. If "
				+ "you control 7 or more Category IX Characters, deal it 10000 damage instead.", null);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(false));
		return mw.p1ForwardDamage.get(mw.p1ForwardCards.indexOf(target));
	}

	@Test
	void viviDealsEachTierOfHerDamage() {
		assertEquals(2000, vividDamage(3));
		assertEquals(7000, vividDamage(4));
		assertEquals(10000, vividDamage(7));
	}

	// =========================================================================================
	// Clauses the resolver used to drop, and "select … instead" upgrades it used to ignore —
	// 20-110H Hippokampos, 17-138S and 5-142H Rosa, 14-127H Zidane, 15-128L Noctis, 20-027C
	// Genesis, 8-060L Fina, 9-038R Rinoa, 26-035R Snow and 26-007R Sazh — and the per-card memory
	// two of those conditions read (entered by Warp; entered by a Category's ability).
	// 9-002H Ifrita and 21-054H Pandemonium, found alongside these, are in SummonBehaviorTest.
	// =========================================================================================

	// 20-110H Hippokampos — "Deal 1000 damage for every 2 Characters you control to all the
	// Forwards opponent controls." Dropped; only the become-a-Forward sentence ran.
	@Test
	void hippokamposDealsDamagePerPairOfCharacters() {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 4; i++) placeP1Forward(mw, makeForward("Mine " + i, "Water", 2, 5000));
		placeBackup(mw, makePlainBackup("Helper", "Water", 2), true);   // 5 Characters: 2 pairs
		placeP2Forward(mw, makeForward("Theirs", "Fire", 3, 7000));
		Consumer<GameContext> parsed = ActionResolver.parse("Deal 1000 damage for every 2 Characters you "
				+ "control to all the Forwards opponent controls.", null);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(true));
		assertEquals(2000, (int) mw.p2ForwardDamage.get(0));
		assertTrue(mw.p1ForwardDamage.stream().allMatch(d -> d == 0), "only the opponent's Forwards");
	}

	// 17-138S Rosa — "Select 1 of the 2 following actions. If you control a Card Name Cecil, select
	// up to 2 of the 2 following actions instead." The upgrade was dropped.
	@Test
	void rosaSelectsUpToTwoWithCecil() {
		String text = "Select 1 of the 2 following actions. If you control a Card Name Cecil, select up to 2 "
				+ "of the 2 following actions instead. \"Choose 1 Forward. Activate it.\" \"Choose 1 Forward. "
				+ "It gains +1000 power until the end of the turn.\"";
		CardData rosa = makeForward("Rosa", "Water", 4, 8000);
		for (boolean cecil : new boolean[] { false, true }) {
			GameContext ctx = mock(GameContext.class);
			when(ctx.controlConditionMet(any())).thenReturn(cecil);
			Consumer<GameContext> parsed = ActionResolver.parse(text, rosa);
			assertNotNull(parsed);
			parsed.accept(ctx);
			if (cecil) verify(ctx).chooseActions(eq(rosa), anyList(), eq(2), eq(true));
			else       verify(ctx).chooseActions(eq(rosa), anyList(), eq(1), eq(false));
		}
	}

	// 14-127H Zidane — "… Your opponent removes it from the game. You can cast it as though you
	// owned it this turn." The removal ran; the cast permission was dropped.
	@Test
	void zidaneCanCastTheCardHeTookFromTheOpponentsHand() {
		MainWindow mw = new MainWindow();
		CardData cheap = makeForward("Cheap", "Fire", 1, 1000);
		CardData dear = makeForward("Dear", "Ice", 6, 9000);
		mw.gameState.getIdentity().put(cheap, true);
		mw.gameState.getIdentity().put(dear, true);
		mw.gameState.getP1Hand().add(cheap);
		mw.gameState.getP1Hand().add(dear);
		Consumer<GameContext> parsed = ActionResolver.parse("Your opponent reveals their hand. Select 1 card in "
				+ "their hand. Your opponent removes it from the game. You can cast it as though you owned it this "
				+ "turn. You can only use this ability during your turn.", null);
		assertNotNull(parsed);
		parsed.accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP1PermanentRfp().contains(dear), "removed from its owner's hand");
		assertTrue(mw.bzPlayableP2.containsKey(dear), "and castable by the player who took it");
		assertFalse(mw.bzPlayableP2.containsKey(cheap));
	}

	@Test
	void selectActionUpgradesReadTheirConditions() {
		assertSelectUpgrade("select 1 of the 5 following actions. If 3 or more Forwards form the party, select "
				+ "up to 2 of the 5 following actions instead. \"Choose 1 Forward. Deal it 8000 damage.\" \"Draw "
				+ "1 card.\"", makeForward("Noctis", "Light", 2, 6000),
				ctx -> when(ctx.currentPartyAttackerCount()).thenReturn(3), 2, true);
		assertSelectUpgrade("select 1 of the 2 following actions. If Genesis enters the field due to Warp, select "
				+ "up to 2 of the 2 following actions instead. \"Choose up to 2 Characters. Freeze them.\" \"Your "
				+ "opponent randomly discards 1 card.\"", makeForward("Genesis", "Ice", 5, 9000),
				ctx -> when(ctx.sourceEnteredViaWarp()).thenReturn(true), 2, true);
		assertSelectUpgrade("Select 1 of the 2 following actions. If you have cast 2 or more cards other than "
				+ "Pandemonium this turn, select up to 2 of the 2 following actions instead. \"Choose 1 Forward of "
				+ "cost 5 or more. Deal it 8000 damage.\" \"Draw 1 card.\"", makeSummon("Pandemonium", "Wind", 4, ""),
				ctx -> {
					when(ctx.selfCardsCastThisTurn()).thenReturn(3);
					when(ctx.countCardsNamedCastThisTurn("Pandemonium")).thenReturn(1);
				}, 2, true);
		assertSelectUpgrade("select 1 of the 2 following actions. If you paid the extra cost, select 2 of the 2 "
				+ "following actions instead. \"Deal 5000 damage to all the Forwards opponent controls.\" "
				+ "\"Activate all the Characters you control.\"", makeForward("Leviathan", "Water", 5, 9000),
				ctx -> when(ctx.wasExtraCostPaid()).thenReturn(true), 2, false);
	}

	// 9-038R Rinoa — "If the Forward is Card Name Squall": the card whose arrival fired her.
	@Test
	void rinoaUpgradesWhenTheArrivingForwardIsSquall() {
		CardData rinoa = makeForward("Rinoa", "Ice", 2, 5000);
		assertSelectUpgrade("select 1 of the 3 following actions. If the Forward is Card Name Squall, select up "
				+ "to 3 of the 3 following actions instead. \"Choose 1 Forward. Dull it.\" \"Choose 1 Forward. "
				+ "Freeze it.\" \"Draw 1 card.\"", rinoa,
				ctx -> when(ctx.triggeringEnteredCard()).thenReturn(makeForward("Squall", "Ice", 4, 8000)), 3, true);
	}

	// 26-035R Snow — "If Snow entered the field due to an ability of a Category XIII Character".
	@Test
	void snowUpgradesWhenACategoryXiiiAbilityPutHimOut() {
		CardData snow = makeForward("Snow", "Ice", 4, 8000);
		assertSelectUpgrade("select 1 of the 2 following actions. If Snow entered the field due to an ability of "
				+ "a Category XIII Character, select up to 2 of the 2 following actions instead. \"Draw 1 card.\" "
				+ "\"Your opponent discards 1 card.\"", snow,
				ctx -> when(ctx.enteredFieldByAbilityOfCategory(snow, "XIII")).thenReturn(true), 2, true);
	}

	// 26-007R Sazh — "Deal it 4000 damage. If Sazh entered the field due to an ability of a Category
	// XIII Character, deal it 8000 damage instead." The unread condition split off and both hits ran.
	@Test
	void sazhDealsOneOfHisTwoAmountsNeverBoth() {
		CardData sazh = makeForward("Sazh", "Fire", 3, 7000);
		String text = "choose 1 Forward opponent controls. Deal it 4000 damage. If Sazh entered the field due "
				+ "to an ability of a Category XIII Character, deal it 8000 damage instead.";
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		for (boolean met : new boolean[] { false, true }) {
			GameContext ctx = mock(GameContext.class);
			when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));
			when(ctx.enteredFieldByAbilityOfCategory(sazh, "XIII")).thenReturn(met);
			ActionResolver.parse(text, sazh).accept(ctx);
			verify(ctx).damageTarget(t, met ? 8000 : 4000);
			verify(ctx, never()).damageTarget(t, met ? 4000 : 8000);
		}
	}

	// 5-142H Rosa — "Choose 1 Forward. During this turn, the next damage dealt to it is reduced by 1000
	// instead. If the Forward is Card Name Cecil, … reduced by 3000 instead." "The Forward" is the
	// chosen one; the upgrade had been left to a secondary nothing read.
	@Test
	void rosaShieldsCecilForThreeThousand() {
		String text = "Choose 1 Forward. During this turn, the next damage dealt to it is reduced by 1000 instead. "
				+ "If the Forward is Card Name Cecil, during this turn, the next damage dealt to it is reduced by "
				+ "3000 instead.";
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		for (String chosen : new String[] { "Cecil", "Kain" }) {
			GameContext ctx = mock(GameContext.class);
			when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));
			when(ctx.p1Forward(0)).thenReturn(makeForward(chosen, "Light", 3, 7000));
			ActionResolver.parse(text, makeForward("Rosa", "Water", 2, 5000)).accept(ctx);
			int expected = chosen.equals("Cecil") ? 3000 : 1000;
			verify(ctx).shieldNextIncomingDamageReduction(t, expected);
			verify(ctx, never()).shieldNextIncomingDamageReduction(t, 4000 - expected);
		}
	}

	// "If Genesis enters the field due to Warp" read the placement flag, which is down again by the
	// time a trigger resolves off the Stack — so the answer was always no. It is kept on the card now.
	@Test
	void aWarpedInCardStillAnswersWarpWhenItsTriggerResolvesLater() {
		MainWindow mw = new MainWindow();
		CardData genesis = makeForward("Genesis", "Ice", 5, 9000);
		CardData other = makeForward("Other", "Ice", 2, 5000);
		mw.lastCardWarpedIn = true;
		placeP2Forward(mw, genesis);
		mw.lastCardWarpedIn = false;
		placeP2Forward(mw, other);

		GameContext ctx = mw.buildGameContext(false);
		mw.currentAbilitySource = genesis;
		assertTrue(ctx.sourceEnteredViaWarp(), "Genesis's trigger, resolved after the placement finished");
		mw.currentAbilitySource = other;
		assertFalse(ctx.sourceEnteredViaWarp(), "a card that did not warp in");

		mw.breakP2Forward(mw.p2ForwardCards.indexOf(genesis));
		placeP2Forward(mw, genesis);
		mw.currentAbilitySource = genesis;
		assertFalse(ctx.sourceEnteredViaWarp(), "back on the field some other way");
		mw.currentAbilitySource = null;
	}

	@Test
	void aCardRemembersWhoseAbilityPutItOnTheField() {
		MainWindow mw = new MainWindow();
		CardData lightning = makeCategoryForward("Lightning", "Light", "XIII");
		CardData snow = makeForward("Snow", "Ice", 4, 8000);
		CardData cast = makeForward("Cast", "Ice", 2, 5000);
		mw.currentAbilitySource = lightning;
		placeP2Forward(mw, snow);
		mw.currentAbilitySource = null;
		placeP2Forward(mw, cast);
		GameContext ctx = mw.buildGameContext(false);
		assertTrue(ctx.enteredFieldByAbilityOfCategory(snow, "XIII"), "put out by Lightning's ability");
		assertFalse(ctx.enteredFieldByAbilityOfCategory(snow, "X"), "and Lightning is not Category X");
		assertFalse(ctx.enteredFieldByAbilityOfCategory(cast, "XIII"), "nothing was resolving");
	}

	@Test
	void anUnreadAttackersGatePayoffLeavesTheSentenceUnparsed() {
		assertNull(ActionResolver.parse(
				"If 2 or more Forwards were attacking this turn, frobnicate the moon.", null));
	}

	// =========================================================================================
	// "is dealt damage by <dealer>" — 15-077H Dadaluma, 20-024H Calbrena, 21-073R Zazarg,
	// 25-024H / 5-037R Zeid, 26-083H Elena, 17-082R Lich, and 9-072H Baigan's size floor.
	//
	// The trigger arm read a bare "is dealt damage" and required a comma straight after, so every
	// printing with a dealer clause or a size floor produced no ability at all. The clause now
	// rides on the subject and the dispatch checks it against the dealer: the other combatant in
	// battle, else the Summon or the card whose ability is resolving. A payoff about the dealer
	// ("deal that Forward 5000 damage") goes on the Stack with the dealer preloaded.
	//
	// Watchers sit on P2's side, so any choice their payoff makes is the AI's, not a dialog.
	// =========================================================================================

	private static final String DADALUMA_15_077H = "When Dadaluma is dealt damage by a Forward opponent "
			+ "controls, choose up to 1 Forward opponent controls. Deal it 8000 damage.";
	private static final String ZAZARG_21_073R = "Brave[[br]]   When Stoneserpent General Zazarg is dealt "
			+ "damage by your opponent's Summons or abilities, choose up to 1 Forward. Deal it 8000 damage.";
	private static final String ZEID_25_024H = "Back Attack[[br]]When Zeid is dealt damage by a Character "
			+ "opponent controls, your opponent selects 1 dull Character they control. Put it into the Break Zone.";
	private static final String ZEID_5_037R = "When Zeid is dealt damage by a Character, that Character's "
			+ "controller discards 1 card from his/her hand.";
	private static final String ELENA_26_083H = "Haste[[br]]Damage 3 -- When Elena is dealt damage by a Forward "
			+ "opponent controls, deal that Forward 5000 damage.";
	private static final String BAIGAN_9_072H_FULL = "If Baigan is dealt 3000 damage or less, the damage becomes 0 "
			+ "instead.[[br]] When Baigan is dealt 4000 damage or more, you may put Baigan into the Break Zone. "
			+ "When you do so, deal 7000 damage to all the Forwards opponent controls.";

	/** P2 fields {@code watcher}; P1 fields a Forward to deal the damage. Returns the P1 Forward. */
	private static CardData dealtDamageBoard(MainWindow mw, CardData watcher) {
		CardData striker = makeForward("Striker", "Fire", 3, 7000);
		placeP1Forward(mw, striker);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, watcher);
		return striker;
	}

	/** Deals {@code amount} to P2's Forward 0 as {@code source}'s ability (a Summon when it is one). */
	private static void dealAbilityDamage(MainWindow mw, CardData source, boolean sourceIsP1, int amount) {
		if (source.isSummon()) { mw.currentSummonSource = source; mw.currentSummonSourceIsP1 = sourceIsP1; }
		else                   { mw.currentAbilitySource = source; mw.currentAbilitySourceIsP1 = sourceIsP1; }
		try {
			mw.applyDamageToForward(false, 0, amount, true, false);
		} finally {
			mw.currentSummonSource = null;
			mw.currentAbilitySource = null;
		}
	}

	/** Runs the one waiting entry the way resolveTopOfStack would: preloaded targets, then the effect. */
	private static void resolveDealtDamageEntry(MainWindow mw, CardData source) {
		assertEquals(1, mw.gameState.getStack().size());
		StackEntry e = mw.gameState.getStack().get(0);
		assertSame(source, e.source());
		GameContext ctx = mw.buildGameContext(e.isP1());
		if (e.preSelectedTargets() != null) ctx.preloadTargets(e.preSelectedTargets());
		mw.currentAbilitySource = source;
		try {
			ActionResolver.parse(e.effectText(), source, e.xValue()).accept(ctx);
		} finally {
			mw.currentAbilitySource = null;
		}
	}

	@Test
	void dealtDamageByClausesParseIntoTheSubject() {
		AutoAbility dadaluma = CardData.parseAutoAbilities(DADALUMA_15_077H).get(0);
		assertEquals("is dealt damage", dadaluma.trigger());
		assertEquals("Dadaluma by a forward opponent controls", dadaluma.triggerCard());

		AutoAbility baigan = CardData.parseAutoAbilities(BAIGAN_9_072H_FULL).get(0);
		assertEquals("is dealt damage", baigan.trigger());
		assertEquals("Baigan 4000 damage or more", baigan.triggerCard());
		assertTrue(baigan.youMay());

		List<AutoAbility> lich = CardData.parseAutoAbilities(LICH_17_082R);
		assertEquals(2, lich.size(), "one sentence, two triggers");
		assertEquals("deals damage to forward", lich.get(0).trigger());
		assertEquals("is dealt damage", lich.get(1).trigger());
		assertEquals("Lich by a forward", lich.get(1).triggerCard());
	}

	@Test
	void dadalumaAnswersAnOpposingForwardsAbilityDamage() {
		MainWindow mw = new MainWindow();
		CardData dadaluma = makeForwardWithText("Dadaluma", "Earth", 5, 7000, DADALUMA_15_077H);
		CardData striker = dealtDamageBoard(mw, dadaluma);

		dealAbilityDamage(mw, striker, true, 1000);

		assertEquals(List.of(dadaluma), triggerSources(mw));
	}

	@Test
	void dadalumaIgnoresSummonDamageAndHisOwnSidesForwards() {
		MainWindow mw = new MainWindow();
		CardData dadaluma = makeForwardWithText("Dadaluma", "Earth", 5, 7000, DADALUMA_15_077H);
		dealtDamageBoard(mw, dadaluma);

		dealAbilityDamage(mw, makeSummon("Ifrit", "Fire", 2, ""), true, 1000);
		assertTrue(mw.gameState.getStack().isEmpty(), "a Summon is not a Forward");

		CardData ally = makeForward("Ally", "Earth", 2, 5000);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, ally);
		dealAbilityDamage(mw, ally, false, 1000);
		assertTrue(mw.gameState.getStack().isEmpty(), "his own Forward is not one opponent controls");
	}

	@Test
	void dadalumaAnswersBattleDamage() {
		MainWindow mw = new MainWindow();
		CardData dadaluma = makeForwardWithText("Dadaluma", "Earth", 5, 7000, DADALUMA_15_077H);
		CardData striker = dealtDamageBoard(mw, dadaluma);

		mw.resolveCombat(striker, true, 0, dadaluma, false, 0);

		assertEquals(List.of(dadaluma), triggerSources(mw));
	}

	@Test
	void calbrenaHitsBackForHerPowerWhenAnOpposingForwardDamagesHer() {
		MainWindow mw = new MainWindow();
		CardData calbrena = makeForwardWithText("Calbrena", "Water", 4, 7000, "Back Attack[[br]]   When Calbrena "
				+ "enters the field, choose 1 ability that is choosing only 1 Character either player controls. The "
				+ "ability is now choosing Calbrena instead, if possible.[[br]]   When Calbrena is dealt damage by a "
				+ "Forward opponent controls, choose 1 Forward opponent controls. Deal it damage equal to Calbrena's power.");
		assertEquals(2, calbrena.autoAbilities().size(), "the dealt-damage sentence is read beside the enters one");
		CardData striker = dealtDamageBoard(mw, calbrena);

		dealAbilityDamage(mw, striker, true, 1000);
		assertEquals(List.of(calbrena), triggerSources(mw));

		resolveDealtDamageEntry(mw, calbrena);
		assertTrue(mw.gameState.getP1BreakZone().contains(striker), "7000 to the only Forward P1 controls");
	}

	@Test
	void zazargAnswersOpposingSummonsButNotBattle() {
		MainWindow mw = new MainWindow();
		CardData zazarg = makeForwardWithText("Stoneserpent General Zazarg", "Earth", 5, 8000, ZAZARG_21_073R);
		CardData striker = dealtDamageBoard(mw, zazarg);

		mw.resolveCombat(striker, true, 0, zazarg, false, 0);
		assertTrue(mw.gameState.getStack().isEmpty(), "battle damage is not a Summon or ability");

		dealAbilityDamage(mw, makeSummon("Ifrit", "Fire", 2, ""), true, 1000);
		assertEquals(List.of(zazarg), triggerSources(mw));
	}

	@Test
	void zeidAnswersAnOpposingBackupsAbilityButNotASummon() {
		MainWindow mw = new MainWindow();
		CardData zeid = makeForwardWithText("Zeid", "Ice", 5, 8000, ZEID_25_024H);
		dealtDamageBoard(mw, zeid);
		CardData backup = makePlainBackup("Scholar", "Ice", 2);
		mw.gameState.getIdentity().put(backup, true);
		mw.placeCardInFirstBackupSlot(backup);

		dealAbilityDamage(mw, makeSummon("Shiva", "Ice", 2, ""), true, 1000);
		assertTrue(mw.gameState.getStack().isEmpty(), "a Summon is not a Character");

		dealAbilityDamage(mw, backup, true, 1000);
		assertEquals(List.of(zeid), triggerSources(mw), "a Backup is a Character");
	}

	@Test
	void zeidMakesTheDealersControllerDiscard() {
		MainWindow mw = new MainWindow();
		CardData zeid = makeForwardWithText("Zeid", "Ice", 5, 9000, ZEID_5_037R);
		CardData striker = dealtDamageBoard(mw, zeid);

		dealAbilityDamage(mw, striker, true, 1000);

		assertEquals(List.of(zeid), triggerSources(mw));
		assertEquals("your opponent discards 1 card from his/her hand.",
				mw.gameState.getStack().get(0).effectText(), "the dealer is P1's, so P1 discards");
	}

	@Test
	void elenaDealsFiveThousandToTheForwardThatDamagedHer() {
		MainWindow mw = new MainWindow();
		CardData elena = makeForwardWithText("Elena", "Lightning", 4, 7000, ELENA_26_083H);
		CardData striker = dealtDamageBoard(mw, elena);
		for (int i = 0; i < 3; i++) mw.gameState.getP2DamageZone().add(makeForward("Filler", "Fire", 1, 1000));

		dealAbilityDamage(mw, striker, true, 1000);
		assertEquals(List.of(elena), triggerSources(mw));
		assertEquals(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)),
				mw.gameState.getStack().get(0).preSelectedTargets(), "the dealer is preloaded");

		resolveDealtDamageEntry(mw, elena);
		assertEquals(5000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void elenaNeedsThreeDamage() {
		MainWindow mw = new MainWindow();
		CardData elena = makeForwardWithText("Elena", "Lightning", 4, 7000, ELENA_26_083H);
		CardData striker = dealtDamageBoard(mw, elena);

		dealAbilityDamage(mw, striker, true, 1000);

		assertTrue(mw.gameState.getStack().isEmpty());
	}

	@Test
	void lichBreaksTheForwardThatDamagedHim() {
		MainWindow mw = new MainWindow();
		CardData lich = makeForwardWithText("Lich", "Earth", 5, 9000, LICH_17_082R);
		CardData striker = dealtDamageBoard(mw, lich);

		dealAbilityDamage(mw, striker, true, 1000);
		assertEquals("break that Character.", mw.gameState.getStack().get(0).effectText(),
				"Breaktouch's own sentence stays out of the triggered-target form");

		resolveDealtDamageEntry(mw, lich);
		assertFalse(mw.p1ForwardCards.contains(striker));
		assertTrue(mw.gameState.getP1BreakZone().contains(striker));
	}

	// =========================================================================================
	// "When you receive damage" (1-108H Cecil, 7-077L Noctis) and "When you receive a fifth point
	// of damage" (17-019R Marilith, 17-054R Tiamat, 17-082R Lich, 17-112R Kraken — each from the
	// Break Zone). The trigger arm read only "receive a point of damage", so neither parsed.
	// Driven through p2TakeDamage, the per-point entry both dispatchers hang off.
	// =========================================================================================

	private static final String CECIL_1_108H =
			"When you receive damage, choose 1 Forward opponent controls. You may deal it 5000 damage.";
	private static final String NOCTIS_7_077L = "[[ex]]EX BURST[[/]] When you receive damage, choose up to 1 "
			+ "Forward. If you have received 6 points of damage, break it.[[br]] When you receive damage, choose up "
			+ "to 1 Forward opponent controls. Noctis and the chosen Forward deal damage equal to their respective "
			+ "power to the other.[[br]] 《Earth》《Earth》《2》: During this turn, the next damage dealt to Noctis "
			+ "becomes 0 instead.";
	private static final String MARILITH_17_019R = "First Strike[[br]]   When you receive a fifth point of damage, "
			+ "you may pay 《Fire》. When you do so, play Marilith onto the field dull. This effect will trigger "
			+ "only if Marilith is in the Break Zone.";

	/** P2 takes one point of damage off a plain top card, after {@code already} points. */
	private static void p2TakesAPoint(MainWindow mw, int already) {
		for (int i = 0; i < already; i++) mw.gameState.getP2DamageZone().add(makeForward("Filler", "Fire", 1, 1000));
		CardData top = makeForward("Top", "Fire", 1, 1000);
		mw.gameState.getIdentity().put(top, false);
		mw.gameState.getP2MainDeck().addFirst(top);
		mw.p2TakeDamage();
	}

	@Test
	void cecilAnswersHisControllerReceivingDamage() {
		assertEquals("you receive damage", CardData.parseAutoAbilities(CECIL_1_108H).get(0).trigger());
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Genesis", "Ice", 3, 9000));
		CardData cecil = makeForwardWithText("Cecil", "Water", 5, 8000, CECIL_1_108H);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, cecil);

		p2TakesAPoint(mw, 0);

		assertEquals(List.of(cecil), triggerSources(mw));
	}

	@Test
	void noctisAnswersEachPointWithBothAbilities() {
		CardData noctis = makeForwardWithText("Noctis", "Earth", 5, 9000, NOCTIS_7_077L);
		assertEquals(2, noctis.autoAbilities().size());
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Genesis", "Ice", 3, 9000));
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, noctis);

		p2TakesAPoint(mw, 0);

		assertEquals(List.of(noctis, noctis), triggerSources(mw));
	}

	@Test
	void theFifthPointTriggersFromTheBreakZoneOnly() {
		for (String text : List.of(MARILITH_17_019R, LICH_17_082R + "[[br]]   When you receive a fifth point of "
				+ "damage, you may pay 《Earth》. When you do so, play Lich onto the field dull. This effect will "
				+ "trigger only if Lich is in the Break Zone.")) {
			AutoAbility fifth = CardData.parseAutoAbilities(text).stream()
					.filter(a -> a.trigger().equals("you receive fifth damage")).findFirst().orElseThrow();
			assertFalse(fifth.bzConditionCard().isEmpty(), text);
			assertTrue(fifth.youMay());
		}
	}

	@Test
	void marilithPlaysHerselfFromTheBreakZoneOnTheFifthPoint() {
		MainWindow mw = new MainWindow();
		CardData marilith = makeForwardWithText("Marilith", "Fire", 3, 7000, MARILITH_17_019R);
		mw.gameState.getIdentity().put(marilith, false);
		mw.gameState.getP2BreakZone().add(marilith);
		CardData backup = makePlainBackup("Fire Backup", "Fire", 2);
		mw.gameState.getIdentity().put(backup, false);
		mw.placeP2CardInFirstBackupSlot(backup);
		mw.p2BackupStates[0] = CardState.ACTIVE;   // Backups enter dull; this one pays the 《Fire》

		p2TakesAPoint(mw, 3);
		assertTrue(mw.gameState.getP2BreakZone().contains(marilith), "the fourth point is not the fifth");

		p2TakesAPoint(mw, 0);
		resolveStack(mw);
		assertTrue(mw.p2ForwardCards.contains(marilith), "played from the Break Zone");
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(mw.p2ForwardCards.indexOf(marilith)));
		assertFalse(mw.gameState.getP2BreakZone().contains(marilith));
	}

	@Test
	void baiganAnswersOnlyFourThousandOrMore() {
		MainWindow mw = new MainWindow();
		CardData baigan = makeForwardWithText("Baigan", "Water", 5, 7000, BAIGAN_9_072H_FULL);
		CardData striker = dealtDamageBoard(mw, baigan);

		dealAbilityDamage(mw, striker, true, 3500);
		assertTrue(mw.p2ForwardCards.contains(baigan), "3500 is under the floor");
		assertTrue(mw.p1ForwardCards.contains(striker));

		// The self-sacrifice goes on the Stack as the damage lands, and the AI takes the offer as it
		// resolves. The 3500 is cleared first, as a later turn would: on top of it the 4000 would
		// break him before his ability resolved (see the test below).
		mw.p2ForwardDamage.set(0, 0);
		dealAbilityDamage(mw, striker, true, 4000);
		resolveStack(mw);
		assertTrue(mw.gameState.getP2BreakZone().contains(baigan));
		assertTrue(mw.gameState.getP1BreakZone().contains(striker), "7000 to every Forward opponent controls");
	}

	@Test
	void aHitThatBreaksBaiganLeavesHisAbilityNothingToPutIntoTheBreakZone() {
		// 3500 and then 4000 breaks a 7000 Forward as the second hit lands. His ability goes on the
		// Stack and resolves afterwards, when "put Baigan into the Break Zone" can no longer be done,
		// so "When you do so" never happens.
		MainWindow mw = new MainWindow();
		CardData baigan = makeForwardWithText("Baigan", "Water", 5, 7000, BAIGAN_9_072H_FULL);
		CardData striker = dealtDamageBoard(mw, baigan);

		dealAbilityDamage(mw, striker, true, 3500);
		dealAbilityDamage(mw, striker, true, 4000);
		resolveStack(mw);

		assertTrue(mw.gameState.getP2BreakZone().contains(baigan), "broken by the damage");
		assertTrue(mw.p1ForwardCards.contains(striker), "and nothing paid for the 7000");
	}

	// =========================================================================================
	// Three more unrecognised triggers, each a phrase the trigger arm did not know:
	//   "deals damage to your opponent or to a Forward" — 10-001H Ignacio, 7-013R Berserker,
	//     7-018L Lann. One trigger for both events, run on the Stack whether or not the damaged
	//     Forward survived (not Breaktouch's "deals damage to forward").
	//   "is discarded from your hand due to an ability / your opponent's Summons or abilities" —
	//     16-027C / 16-007R / 16-088L Black Waltz 1-3, 19-039R Emerald Weapon. Fired for the
	//     discarded card itself, from the Break Zone it lands in.
	//   "is put from the deck / your opponent's deck into the Break Zone" — 22-084R Fujin,
	//     22-087R Raijin, 10-050C Thief. Fired per milled card.
	// Watchers sit on P2's side, so any choice their payoff makes is the AI's.
	// =========================================================================================

	private static final String BERSERKER_7_013R =
			"When Berserker deals damage to your opponent or to a Forward, break Berserker.";
	private static final String LANN_7_018L = "If you control Card Name Reynn, Lann gains +1000 power.[[br]] When "
			+ "Lann deals damage to your opponent or to a Forward, choose 1 Forward. You may pay "
			+ "《Fire》《Fire》《Fire》《1》. If you do so, deal it damage equal to Lann's power.";
	private static final String BLACK_WALTZ_2_16_007R = "When Black Waltz 2 is discarded from your hand due to an "
			+ "ability, choose 1 Forward. Deal it 4000 damage.[[br]]   《0》: Discard 1 Job Black Mage from your hand. "
			+ "When you do so, choose 1 Forward opponent controls. Deal it 5000 damage.";
	private static final String EMERALD_WEAPON_19_039R = "When Emerald Weapon is discarded from your hand due to "
			+ "your opponent's Summons or abilities, you may pay 《1》. If you do so, play Emerald Weapon from your "
			+ "Break Zone onto the field.";
	private static final String FUJIN_22_084R = "When Fujin enters the field, put the top 2 cards of your deck "
			+ "into the Break Zone.[[br]]   When Fujin is put from the deck into the Break Zone, you may play Fujin "
			+ "from your Break Zone onto the field.";
	private static final String RAIJIN_22_087R = "When Raijin enters the field, put the top 2 cards of your deck "
			+ "into the Break Zone.[[br]]   When Raijin is put from the deck into the Break Zone, you may play Raijin "
			+ "from your Break Zone onto the field.";

	@Test
	void theThreeNewTriggerPhrasesClassify() {
		assertEquals("deals damage to opponent or forward", CardData.parseAutoAbilities(IGNACIO_10_001H).get(0).trigger());
		assertEquals("deals damage to opponent or forward", CardData.parseAutoAbilities(BERSERKER_7_013R).get(0).trigger());
		assertEquals("deals damage to opponent or forward", CardData.parseAutoAbilities(LANN_7_018L).get(0).trigger());
		assertEquals("discarded by ability", CardData.parseAutoAbilities(BLACK_WALTZ_2_16_007R).get(0).trigger());
		AutoAbility emerald = CardData.parseAutoAbilities(EMERALD_WEAPON_19_039R).get(0);
		assertEquals("discarded by opponent's effect", emerald.trigger(),
				"not the opponent-discard watcher, although \"due to your opponent's\" contains \"due to your\"");
		assertTrue(emerald.youMay());
		assertEquals("milled", CardData.parseAutoAbilities(FUJIN_22_084R).get(1).trigger());
		assertEquals("milled", CardData.parseAutoAbilities(RAIJIN_22_087R).get(1).trigger());
		assertEquals("opponent card milled", CardData.parseAutoAbilities(THIEF_10_050C).get(0).trigger());
	}

	/** P2 fields {@code dealer}; P1 fields a 3000-power blocker it can hit. Returns the blocker. */
	private static CardData dealsDamageBoard(MainWindow mw, CardData dealer) {
		CardData blocker = makeForward("Blocker", "Ice", 1, 3000);
		placeP1Forward(mw, blocker);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, dealer);
		return blocker;
	}

	@Test
	void ignacioDrawsForBattleDamageToAForwardEvenOneItBreaks() {
		MainWindow mw = new MainWindow();
		CardData ignacio = makeForwardWithText("Ignacio", "Fire", 5, 9000, IGNACIO_10_001H);
		CardData blocker = dealsDamageBoard(mw, ignacio);

		mw.resolveCombat(ignacio, false, 0, blocker, true, 0);

		assertTrue(mw.gameState.getP1BreakZone().contains(blocker));
		assertEquals(List.of(ignacio), triggerSources(mw));
		assertEquals("draw 1 card.", mw.gameState.getStack().get(0).effectText());
	}

	@Test
	void ignacioDrawsForDamageToTheOpponentToo() {
		MainWindow mw = new MainWindow();
		CardData ignacio = makeForwardWithText("Ignacio", "Fire", 5, 9000, IGNACIO_10_001H);
		dealsDamageBoard(mw, ignacio);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForDealsDamageToOpponent(ignacio, false);

		assertEquals(List.of(ignacio), triggerSources(mw));
	}

	@Test
	void berserkerBreaksHimselfAfterDealingDamage() {
		MainWindow mw = new MainWindow();
		CardData berserker = makeForwardWithText("Berserker", "Fire", 2, 8000, BERSERKER_7_013R);
		CardData blocker = dealsDamageBoard(mw, berserker);

		mw.resolveCombat(berserker, false, 0, blocker, true, 0);
		resolveDealtDamageEntry(mw, berserker);

		assertTrue(mw.gameState.getP2BreakZone().contains(berserker));
	}

	@Test
	void lannsPayoffIsGatedOnHisFullCost() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		CardData lann = makeForwardWithText("Lann", "Fire", 4, 8000, LANN_7_018L);
		AutoAbility trigger = lann.autoAbilities().get(0);

		ActionResolver.parse(trigger.effectText(), lann).accept(ctx);

		verify(ctx).mayPayElementAndGenericCpToEffect(eq("Fire"), eq(3), eq(1), any());
		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	@Test
	void lannDealsHisPowerOncePaid() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));
		when(ctx.powerOf(any())).thenReturn(9000);
		doAnswer(inv -> { inv.<Consumer<GameContext>>getArgument(3).accept(ctx); return null; })
				.when(ctx).mayPayElementAndGenericCpToEffect(anyString(), anyInt(), anyInt(), any());
		CardData lann = makeForwardWithText("Lann", "Fire", 4, 8000, LANN_7_018L);

		ActionResolver.parse(lann.autoAbilities().get(0).effectText(), lann).accept(ctx);

		verify(ctx).damageTarget(t, 9000);
	}

	@Test
	void blackWaltzAnswersBeingDiscardedByAnAbility() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Genesis", "Ice", 3, 9000));
		CardData waltz = makeForwardWithText("Black Waltz 2", "Fire", 3, 7000, BLACK_WALTZ_2_16_007R);

		p2DiscardsDuring(mw, waltz, makeForward("Caster", "Fire", 2, 5000), false);

		assertTrue(mw.gameState.getP2BreakZone().contains(waltz));
		assertEquals(List.of(waltz), triggerSources(mw), "resolved from the Break Zone");
	}

	@Test
	void blackWaltzIgnoresSummonsAndPlainDiscards() {
		MainWindow mw = new MainWindow();
		p2DiscardsDuring(mw, makeForwardWithText("Black Waltz 2", "Fire", 3, 7000, BLACK_WALTZ_2_16_007R),
				makeSummon("Ifrit", "Fire", 2, ""), false);
		assertTrue(mw.gameState.getStack().isEmpty(), "\"due to an ability\" — a Summon is not one");

		p2DiscardsDuring(mw, makeForwardWithText("Black Waltz 2", "Fire", 3, 7000, BLACK_WALTZ_2_16_007R), null, false);
		assertTrue(mw.gameState.getStack().isEmpty(), "a discard paid as a cost is not due to an ability");
	}

	@Test
	void emeraldWeaponAnswersOnlyTheOpponentsEffects() {
		MainWindow mw = new MainWindow();
		CardData backup = makePlainBackup("Wind Backup", "Wind", 2);
		mw.gameState.getIdentity().put(backup, false);
		mw.placeP2CardInFirstBackupSlot(backup);
		mw.p2BackupStates[0] = CardState.ACTIVE;   // pays the 《1》

		CardData own = makeForwardWithText("Emerald Weapon", "Wind", 5, 9000, EMERALD_WEAPON_19_039R);
		p2DiscardsDuring(mw, own, makeForward("Ally", "Wind", 2, 5000), false);
		assertTrue(mw.gameState.getP2BreakZone().contains(own), "his own side's ability");
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);

		// The pay-if-you-do-so ability goes on the Stack as the discard lands, and pays as it resolves.
		CardData weapon = makeForwardWithText("Emerald Weapon", "Wind", 5, 9000, EMERALD_WEAPON_19_039R);
		p2DiscardsDuring(mw, weapon, makeSummon("Shiva", "Ice", 2, ""), true);
		resolveStack(mw);
		assertTrue(mw.p2ForwardCards.contains(weapon), "an opposing Summon counts; he pays and returns");
		assertEquals(CardState.DULL, mw.p2BackupStates[0]);
		// Only this copy: the first one, discarded earlier, stays put. Both used to come out and
		// both were then sent back by the unique-name rule.
		assertEquals(1, mw.p2ForwardCards.size());
		assertTrue(mw.gameState.getP2BreakZone().stream().anyMatch(c -> c == own));
	}

	@Test
	void ardynPlaysOnlyHimselfFromTheBreakZone() {
		MainWindow mw = new MainWindow();
		CardData ardyn = makeForwardWithText("Ardyn", "Dark", 4, 8000, ARDYN_26_122H);
		CardData twin  = makeForwardWithText("Ardyn", "Dark", 4, 8000, ARDYN_26_122H);
		for (CardData c : List.of(twin, ardyn)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2BreakZone().add(c);
		}

		ActionResolver.parse("Play Ardyn onto the field.", ardyn).accept(mw.buildGameContext(false));

		// By name both came out, and the unique-name rule then sent both back.
		assertEquals(1, mw.p2ForwardCards.size());
		assertSame(ardyn, mw.p2ForwardCards.get(0));
		assertTrue(mw.gameState.getP2BreakZone().stream().anyMatch(c -> c == twin), "the twin stays");
	}

	@Test
	void blackWaltzOnesAbilityDiscardsBlackWaltzTwoAndBothPayOff() {
		MainWindow mw = new MainWindow();
		CardData dullTarget = makeForward("Genesis", "Ice", 3, 9000);
		placeP1Forward(mw, dullTarget);
		mw.p1ForwardStates.set(0, CardState.DULL);
		CardData waltz1 = makeForwardWithText("Black Waltz 1", "Ice", 3, 7000, "When Black Waltz 1 is discarded "
				+ "from your hand due to an ability, choose 1 Forward. Deal it 4000 damage.[[br]]   《0》: Discard 1 "
				+ "Job Black Mage from your hand. When you do so, choose 1 dull Forward opponent controls. Deal it 7000 damage.");
		CardData waltz2 = makeJobForwardWithAutos("Black Waltz 2", "Fire", 7000, "Black Mage", BLACK_WALTZ_2_16_007R);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, waltz1);
		mw.gameState.getIdentity().put(waltz2, false);
		mw.gameState.getP2Hand().add(waltz2);

		// Resolve Black Waltz 1's action ability the way the Stack does: its card is the source.
		mw.currentAbilitySource = waltz1;
		mw.currentAbilitySourceIsP1 = false;
		try {
			ActionResolver.parse(waltz1.actionAbilities().get(0).effectText(), waltz1)
					.accept(mw.buildGameContext(false));
		} finally {
			mw.currentAbilitySource = null;
		}
		// The payoff went on the Stack as the discard was made, above Black Waltz 2's answer to it
		// (listed bottom first).
		assertEquals(List.of(waltz2, waltz1), triggerSources(mw));
		mw.resolveTopOfStack();

		assertTrue(mw.gameState.getP2BreakZone().contains(waltz2), "the cost of the payoff");
		assertEquals(7000, mw.p1ForwardDamage.get(0), "Black Waltz 1's payoff hit the dull Forward");
		assertEquals(List.of(waltz2), triggerSources(mw), "and Black Waltz 2 answers being discarded by an ability");
	}

	@Test
	void discardingAWholeHandFiresTheDiscardedCardsOwnTriggers() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Genesis", "Ice", 3, 9000));
		CardData waltz = makeForwardWithText("Black Waltz 2", "Fire", 3, 7000, BLACK_WALTZ_2_16_007R);
		mw.gameState.getIdentity().put(waltz, false);
		mw.gameState.getP2Hand().add(waltz);

		mw.currentAbilitySource = makeForward("Caster", "Fire", 2, 5000);
		mw.currentAbilitySourceIsP1 = false;
		try {
			mw.buildGameContext(false).selfDiscardEntireHand();
		} finally {
			mw.currentAbilitySource = null;
		}

		assertTrue(mw.gameState.getP2BreakZone().contains(waltz));
		assertEquals(List.of(waltz), triggerSources(mw), "the whole-hand discard used to skip every discard trigger");
	}

	// =========================================================================================
	// Where a card came from: "enters the field from the Break Zone / from the deck" (20-130L
	// Zenos, 25-093C Corsair, 3-082R Scarmiglione, 7-101H Mid Previa, 15-109R Ultros) and "is
	// added to your hand from the Break Zone / from the deck due to a search effect" (14-079R
	// Aphmau, 9-091H Nero (XIV), 16-140S Sin, 27-059C Galuf). The entry origin is recorded on the
	// card by the moves out of those zones (MainWindow.entryOrigin); the hand arrivals are
	// announced per card (MainWindow.noteAddedToHand). Everything on P2's side.
	// =========================================================================================

	private static final String CORSAIR_25_093C = "When Corsair enters the field from the Break Zone, draw 1 card.";
	private static final String MID_PREVIA_7_101H = "When Mid Previa enters the field, choose 1 active Forward. Deal "
			+ "it 3000 damage.[[br]] When Mid Previa enters the field from the Break Zone, choose 1 active Forward. "
			+ "Deal it 6000 damage.";
	private static final String ULTROS_15_109R = "When Ultros enters the field from the deck, choose 1 Forward. "
			+ "Put it at the bottom of its owner's deck.";
	private static final String NERO_9_091H = "When Nero (XIV) is added to your hand from the Break Zone, choose 1 "
			+ "Forward. Deal it 2000 damage.";
	private static final String SIN_16_140S = "When Sin is added to your hand from the deck due to a search effect, you "
			+ "may pay 《3》. When you do so, choose 1 Forward. Break it.";
	private static final String GALUF_27_059C = "When Galuf is added to your hand from the Break Zone or from the deck "
			+ "due to a search effect, you may pay 《2》. When you do so, you may play 1 Card Name Galuf of cost 4 or "
			+ "less from your hand onto the field. This effect will trigger only during your turn.";

	@Test
	void theOriginTriggersClassify() {
		assertEquals("enters the field from break zone", CardData.parseAutoAbilities(ZENOS_20_130L).get(0).trigger());
		assertEquals("enters the field from break zone", CardData.parseAutoAbilities(CORSAIR_25_093C).get(0).trigger());
		assertEquals("enters the field from deck", CardData.parseAutoAbilities(ULTROS_15_109R).get(0).trigger());
		assertEquals("added to hand from break zone", CardData.parseAutoAbilities(NERO_9_091H).get(0).trigger());
		assertEquals("added to hand by search", CardData.parseAutoAbilities(SIN_16_140S).get(0).trigger());
		AutoAbility galuf = CardData.parseAutoAbilities(GALUF_27_059C).get(0);
		assertEquals("added to hand from break zone or search", galuf.trigger());
		assertTrue(galuf.yourTurnOnly());
	}

	@Test
	void corsairDrawsOnlyWhenHeComesBackFromTheBreakZone() {
		MainWindow mw = new MainWindow();
		CardData fromHand = makeForwardWithText("Corsair", "Water", 3, 7000, CORSAIR_25_093C);
		mw.gameState.getIdentity().put(fromHand, false);
		mw.placeP2CardInForwardZone(fromHand);
		assertTrue(mw.gameState.getStack().isEmpty(), "an ordinary arrival is not from the Break Zone");

		MainWindow mw2 = new MainWindow();
		CardData corsair = makeForwardWithText("Corsair", "Water", 3, 7000, CORSAIR_25_093C);
		p2PlaysFromBreakZone(mw2, corsair);
		assertEquals(List.of(corsair), triggerSources(mw2));
		assertEquals("draw 1 card.", mw2.gameState.getStack().get(0).effectText());
	}

	@Test
	void midPreviaFiresBothArrivalsFromTheBreakZone() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Genesis", "Ice", 3, 9000));
		CardData previa = makeForwardWithText("Mid Previa", "Water", 4, 0, MID_PREVIA_7_101H);

		p2PlaysFromBreakZone(mw, previa);

		assertEquals(List.of(previa, previa), triggerSources(mw), "enters the field, and enters it from the Break Zone");
	}

	@Test
	void scarmiglioneAnswersReturningFromTheBreakZone() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Genesis", "Ice", 3, 9000));
		CardData scarmiglione = makeForwardWithText("Scarmiglione", "Earth", 4, 8000, "When Scarmiglione enters the "
				+ "field from the Break Zone, choose 1 Forward. Deal it damage equal to half of Scarmiglione's power "
				+ "(round up to the nearest 1000).");

		p2PlaysFromBreakZone(mw, scarmiglione);

		assertEquals(List.of(scarmiglione), triggerSources(mw));
	}

	@Test
	void aphmauPaysToPlayHerselfWhenSalvaged() {
		MainWindow mw = new MainWindow();
		CardData aphmau = makeForwardWithText("Aphmau", "Lightning", 3, 7000, "When Aphmau is added to your hand from "
				+ "the Break Zone, you may pay 《Lightning》. If you do so, play 1 Card Name Aphmau from your hand onto "
				+ "the field.");
		assertEquals("added to hand from break zone", aphmau.autoAbilities().get(0).trigger());
		mw.gameState.getIdentity().put(aphmau, false);
		mw.gameState.getP2BreakZone().add(aphmau);
		CardData backup = makePlainBackup("Lightning Backup", "Lightning", 2);
		mw.gameState.getIdentity().put(backup, false);
		mw.placeP2CardInFirstBackupSlot(backup);
		mw.p2BackupStates[0] = CardState.ACTIVE;

		mw.buildGameContext(false).addTargetToHand(new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE));
		resolveStack(mw);

		assertTrue(mw.p2ForwardCards.contains(aphmau), "salvaged, paid 《Lightning》, played from hand");
	}

	@Test
	void zenosFromTheBreakZoneLeavesOnlyAtTheEndOfTheTurn() {
		assertEquals("RemoveSelfAtEndOfTurn", ActionResolver.matchedPatternName(
				"at the end of the turn, remove Zenos from the game.", makeForward("Zenos", "Dark", 4, 8000)));
		MainWindow mw = new MainWindow();
		CardData zenos = makeForwardWithText("Zenos", "Dark", 4, 8000, ZENOS_20_130L);
		p2PlaysFromBreakZone(mw, zenos);
		assertEquals(List.of(zenos), triggerSources(mw));

		resolveDealtDamageEntry(mw, zenos);

		assertTrue(mw.p2ForwardCards.contains(zenos), "queued for the end of the turn, not done now");
	}

	@Test
	void theRemovalAtTheEndOfTheTurnIsQueuedNotImmediate() {
		GameContext ctx = mock(GameContext.class);
		CardData zenos = makeForward("Zenos", "Dark", 4, 8000);
		ArgumentCaptor<Consumer<GameContext>> later = ArgumentCaptor.forClass(Consumer.class);

		ActionResolver.parse("at the end of the turn, remove Zenos from the game.", zenos).accept(ctx);

		verify(ctx, never()).removeSourceCardFromGame(any());
		verify(ctx).addEndOfTurnEffect(later.capture());
		later.getValue().accept(ctx);
		verify(ctx).removeSourceCardFromGame(zenos);
	}

	@Test
	void ultrosAnswersArrivingFromTheDeck() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Genesis", "Ice", 3, 9000));
		CardData ultros = makeForwardWithText("Ultros", "Water", 3, 7000, ULTROS_15_109R);
		mw.gameState.getIdentity().put(ultros, false);
		mw.gameState.getP2MainDeck().addFirst(ultros);

		mw.searchDeckForCard(false, true, false, false, false, -1, null, "Ultros", null, null, null, null, null,
				"field", 1, false, null);

		assertTrue(mw.p2ForwardCards.contains(ultros));
		assertEquals(List.of(ultros), triggerSources(mw));
	}

	@Test
	void neroAnswersSalvageIntoHisOwnersHandOnly() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Genesis", "Ice", 3, 9000));
		CardData nero = makeForwardWithText("Nero (XIV)", "Lightning", 3, 7000, NERO_9_091H);
		mw.gameState.getIdentity().put(nero, false);
		mw.gameState.getP2BreakZone().add(nero);
		ForwardTarget inBz = new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE);

		// P1's effect taking it into P1's hand: not "your hand" for Nero.
		mw.buildGameContext(true).addTargetToHand(inBz);
		assertTrue(mw.gameState.getP1Hand().contains(nero));
		assertTrue(mw.gameState.getStack().isEmpty());

		MainWindow mw2 = new MainWindow();
		placeP1Forward(mw2, makeForward("Genesis", "Ice", 3, 9000));
		CardData nero2 = makeForwardWithText("Nero (XIV)", "Lightning", 3, 7000, NERO_9_091H);
		mw2.gameState.getIdentity().put(nero2, false);
		mw2.gameState.getP2BreakZone().add(nero2);
		mw2.buildGameContext(false).addTargetToHand(inBz);
		assertEquals(List.of(nero2), triggerSources(mw2));
	}

	@Test
	void sinBreaksAForwardWhenSearchedOutAndPaidFor() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Genesis", "Ice", 3, 9000);
		placeP1Forward(mw, victim);
		for (int i = 0; i < 3; i++) {
			CardData b = makePlainBackup("Backup " + i, "Dark", 2);
			mw.gameState.getIdentity().put(b, false);
			mw.placeP2CardInFirstBackupSlot(b);
			mw.p2BackupStates[i] = CardState.ACTIVE;
		}
		CardData sin = makeForwardWithText("Sin", "Dark", 10, 12000, SIN_16_140S);
		mw.gameState.getIdentity().put(sin, false);
		mw.gameState.getP2MainDeck().addFirst(sin);

		mw.searchDeckForCard(false, true, false, false, false, -1, null, "Sin", null, null, null, null, null,
				"hand", 1, false, null);
		resolveStack(mw);

		assertTrue(mw.gameState.getP2Hand().contains(sin));
		assertTrue(mw.gameState.getP1BreakZone().contains(victim), "paid 《3》 and broke the only Forward");
	}

	@Test
	void galufTriggersOnlyDuringHisControllersTurn() {
		for (GameState.Player turn : List.of(GameState.Player.P1, GameState.Player.P2)) {
			MainWindow mw = new MainWindow();
			mw.gameState.startFirstTurn(turn);
			CardData galuf = makeForwardWithText("Galuf", "Earth", 4, 8000, GALUF_27_059C);
			mw.gameState.getIdentity().put(galuf, false);
			mw.gameState.getP2BreakZone().add(galuf);
			CardData backup = makePlainBackup("Earth Backup", "Earth", 2);
			mw.gameState.getIdentity().put(backup, false);
			mw.placeP2CardInFirstBackupSlot(backup);
			mw.p2BackupStates[0] = CardState.ACTIVE;
			CardData backup2 = makePlainBackup("Earth Backup 2", "Earth", 2);
			mw.gameState.getIdentity().put(backup2, false);
			mw.placeP2CardInFirstBackupSlot(backup2);
			mw.p2BackupStates[1] = CardState.ACTIVE;

			mw.buildGameContext(false).addTargetToHand(new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE));
			resolveStack(mw);

			// P2's Galuf: a P2 "your turn" trigger used to never fire, on any turn.
			assertEquals(turn == GameState.Player.P2, mw.p2ForwardCards.contains(galuf), "turn " + turn);
		}
	}

	// "When you draw a card" (15-063C Romaa Mihgo) and "When your opponent draws a card outside of
	// his/her Draw Phase" (5-036L The Emperor) — once per card, from the one draw choke point
	// (MainWindow.drawP1Cards / drawP2Cards).

	@Test
	void romaaMihgoAnswersEachCardHerControllerDraws() {
		MainWindow mw = new MainWindow();
		CardData romaa = makeForwardWithText("Romaa Mihgo", "Wind", 2, 5000,
				"When you draw a card, Romaa Mihgo gains +1000 power until the end of the turn.");
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, romaa);
		for (int i = 0; i < 3; i++) {
			CardData c = makeForward("Deck " + i, "Wind", 1, 1000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().addFirst(c);
		}

		mw.buildGameContext(false).drawCards(2);

		assertEquals(List.of(romaa, romaa), triggerSources(mw), "two cards, two triggers");
	}

	@Test
	void theEmperorAnswersOnlyDrawsOutsideTheDrawPhase() {
		MainWindow mw = new MainWindow();
		CardData emperor = makeForwardWithText("The Emperor", "Wind", 5, 8000, "When your opponent draws a card outside "
				+ "of his/her Draw Phase, choose 1 Forward opponent controls. Dull it and Freeze it.");
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, emperor);
		placeP1Forward(mw, makeForward("Genesis", "Ice", 3, 9000));
		for (int i = 0; i < 4; i++) {
			CardData c = makeForward("Deck " + i, "Fire", 1, 1000);
			mw.gameState.getIdentity().put(c, true);
			mw.gameState.getP1MainDeck().addFirst(c);
		}

		mw.gameState.startFirstTurn(GameState.Player.P1);
		mw.gameState.advancePhase();   // ACTIVE → DRAW
		mw.drawP1Cards(2);
		assertTrue(mw.gameState.getStack().isEmpty(), "the Draw Phase draw is exempt");

		mw.gameState.advancePhase();   // DRAW → MAIN_1
		mw.drawP1Cards(1);
		assertEquals(List.of(emperor), triggerSources(mw));
	}

	// =========================================================================================
	// Fourth batch of unrecognised triggers: activated by your effects (19-043C Zu, 12-114R
	// Baralai), a Forward opponent controls put into the Break Zone "from the field" (27-073R
	// Ardyn), discard due to an ability (29-040H Adelle), a Monster entering either field
	// (23-103C Quina), a Forward entering by Warp (21-025R Kiros), a named Forward leaving your field
	// (1-213S Tidus), removal from the game (28-115L Lightning, 29-063R Exdeath), and a Break Zone
	// trigger with a cause (11-065H Ardyn). Plus: removing a Forward from the game no longer breaks it.
	// =========================================================================================


	@Test
	void zuBecomesAForwardWhenYourEffectActivatesADullCharacter() {
		MainWindow mw = new MainWindow();
		// A Forward stand-in with power: a 0-power Forward would be broken by the rule process.
		CardData zu = makeForwardWithText("Zu", "Wind", 3, 1000, "When a dull Character you control is activated due to "
				+ "your Summons or abilities, until the end of the turn, Zu also becomes a Forward with 8000 power. "
				+ "This effect will trigger only once per turn.");
		assertEquals("becomes active by effect", zu.autoAbilities().get(0).trigger(),
				"\"is activated\" is the passive wording of Hope's \"becomes active\"");
		mw.suppressAutoAbilityForNextCards = 2;
		placeP2Forward(mw, zu);
		CardData tired = makeForward("Tired", "Wind", 2, 5000);
		placeP2Forward(mw, tired);
		mw.p2ForwardStates.set(1, CardState.DULL);

		asAbilityOf(mw, makeForward("Caster", "Wind", 2, 5000), false,
				() -> mw.buildGameContext(false).activateTarget(new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD)));

		assertEquals(List.of(zu), triggerSources(mw));
	}

	@Test
	void baralaiFiresOncePerEffectHoweverManyBackupsWake() {
		MainWindow mw = new MainWindow();
		CardData baralai = makeForwardWithText("Baralai", "Water", 5, 8000, "When 1 or more dull Backups you control "
				+ "is activated due to your Summons or abilities, deal 3000 damage to all the Forwards opponent controls.");
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, baralai);
		for (int i = 0; i < 3; i++) {
			CardData b = makePlainBackup("Backup " + i, "Water", 2);
			mw.gameState.getIdentity().put(b, false);
			mw.placeP2CardInFirstBackupSlot(b);
			mw.p2BackupStates[i] = CardState.DULL;
		}
		GameContext ctx = mw.buildGameContext(false);

		asAbilityOf(mw, makeForward("Caster", "Water", 2, 5000), false, () -> {
			ctx.activateTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP));
			ctx.activateTarget(new ForwardTarget(false, 1, ForwardTarget.CardZone.BACKUP));
		});
		assertEquals(List.of(baralai), triggerSources(mw), "two Backups, one effect, one trigger");

		mw.resolutionSerial = mw.nextResolutionSerial();
		asAbilityOf(mw, makeForward("Caster", "Water", 2, 5000), false,
				() -> ctx.activateTarget(new ForwardTarget(false, 2, ForwardTarget.CardZone.BACKUP)));
		assertEquals(List.of(baralai, baralai), triggerSources(mw), "a second effect is a second event");
	}

	@Test
	void ardynWatchesAnOpposingForwardPutIntoTheBreakZoneFromTheField() {
		MainWindow mw = new MainWindow();
		CardData ardyn = makeForwardWithText("Ardyn", "Dark", 5, 8000, "When a Forward opponent controls is put into "
				+ "the Break Zone from the field, reveal the top card of your deck. If it is a Lightning card, add it to "
				+ "your hand.");
		assertEquals("put into break zone", ardyn.autoAbilities().get(0).trigger());
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, ardyn);
		placeP1Forward(mw, makeForward("Genesis", "Ice", 3, 9000));

		mw.breakP1Forward(0);

		assertEquals(List.of(ardyn), triggerSources(mw));
	}

	@Test
	void adelleAnswersAbilityDiscardsButNotSummonOnes() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Genesis", "Ice", 3, 9000));
		CardData adelle = makeForwardWithText("Adelle", "Earth", 3, 7000, "When you discard 1 or more cards due to an "
				+ "ability, choose 1 Category FFTA2 Forward. It gains +2000 power until the end of the turn.");
		assertEquals("you discard by ability", adelle.autoAbilities().get(0).trigger());
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, adelle);

		p2DiscardsDuring(mw, makeForward("Chaff", "Earth", 1, 1000), makeSummon("Titan", "Earth", 3, ""), true);
		assertTrue(mw.gameState.getStack().isEmpty(), "a Summon is not an ability");

		mw.resolutionSerial = mw.nextResolutionSerial();
		p2DiscardsDuring(mw, makeForward("Chaff", "Earth", 1, 1000), makeForward("Caster", "Fire", 2, 5000), true);
		assertEquals(List.of(adelle), triggerSources(mw));
	}

	@Test
	void quinaWatchesMonstersEnteringEitherField() {
		MainWindow mw = new MainWindow();
		CardData quina = makeForwardWithText("Quina", "Water", 3, 7000,
				"When a Monster enters either player's field, draw 1 card. This effect will trigger only once per turn.");
		assertEquals("enters either player's field", quina.autoAbilities().get(0).trigger());
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, quina);

		CardData oppMonster = makeFieldAbilityCard("Goblin", "Fire", "Monster", "");
		mw.gameState.getIdentity().put(oppMonster, true);
		mw.placeCardInMonsterZone(oppMonster);

		assertEquals(List.of(quina), triggerSources(mw), "the opponent's Monster counts");
	}

	@Test
	void kirosAnswersOnlyAWarpArrival() {
		MainWindow mw = new MainWindow();
		CardData kiros = makeForwardWithText("Kiros", "Ice", 3, 7000, "When Kiros or a Forward enters your field due to "
				+ "Warp, choose 1 Character. Dull it and Freeze it.");
		AutoAbility trigger = kiros.autoAbilities().get(0);
		assertEquals("enters your field", trigger.trigger());
		assertTrue(trigger.warpOnly());
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, kiros);
		placeP1Forward(mw, makeForward("Genesis", "Ice", 3, 9000));

		placeP2Forward(mw, makeForward("Cast", "Ice", 2, 5000));
		assertTrue(mw.gameState.getStack().isEmpty(), "an ordinary arrival");

		mw.lastCardWarpedIn = true;
		try { placeP2Forward(mw, makeForward("Warped", "Ice", 2, 5000)); } finally { mw.lastCardWarpedIn = false; }
		assertEquals(List.of(kiros), triggerSources(mw));
	}

	@Test
	void tidusWatchesYunaLeavingHisOwnField() {
		String text = "When the Forward Card Name Yuna is put from your field into the Break Zone, draw 2 cards.";
		MainWindow mw = new MainWindow();
		CardData tidus = makeForwardWithText("Tidus", "Water", 3, 7000, text);
		assertEquals("a Card Name Yuna Forward you control", tidus.autoAbilities().get(0).triggerCard());
		mw.suppressAutoAbilityForNextCards = 2;
		placeP2Forward(mw, tidus);
		placeP2Forward(mw, makeForward("Yuna", "Water", 3, 5000));
		placeP1Forward(mw, makeForward("Yuna", "Water", 3, 5000));

		mw.breakP1Forward(0);
		assertTrue(mw.gameState.getStack().isEmpty(), "the opponent's Yuna is not on his field");

		mw.breakP2Forward(1);
		assertEquals(List.of(tidus), triggerSources(mw));
	}

	@Test
	void removingAForwardFromTheGameIsNotABreak() {
		MainWindow mw = new MainWindow();
		CardData probe = makeForwardWithText("Probe", "Fire", 2, 5000,
				"When Probe is put from the field into the Break Zone, draw 1 card.");
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, probe);

		mw.buildGameContext(true).removeP2ForwardFromGame(0);

		assertTrue(mw.gameState.getP2PermanentRfp().contains(probe));
		assertFalse(mw.gameState.getP2BreakZone().contains(probe));
		assertTrue(mw.gameState.getStack().isEmpty(), "it never reached the Break Zone, so its own trigger does not fire");
		assertFalse(mw.p1Turn.turnOpponentFwdBroken, "and it was not broken");
	}

	@Test
	void exdeathSearchesOnlyWhenRemovedFromTheField() {
		String text = "When Exdeath on the field is removed from the game, you may search for 1 Card Name Neo Exdeath "
				+ "and add it to your hand.";
		MainWindow mw = new MainWindow();
		CardData exdeath = makeForwardWithText("Exdeath", "Dark", 5, 9000, text);
		assertEquals("removed from game from field", exdeath.autoAbilities().get(0).trigger());
		assertEquals("Exdeath", exdeath.autoAbilities().get(0).triggerCard());
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, exdeath);

		mw.buildGameContext(true).removeP2ForwardFromGame(0);
		assertEquals(List.of(exdeath), triggerSources(mw));

		MainWindow mw2 = new MainWindow();
		CardData inBz = makeForwardWithText("Exdeath", "Dark", 5, 9000, text);
		mw2.gameState.getIdentity().put(inBz, false);
		mw2.gameState.getP2BreakZone().add(inBz);
		mw2.buildGameContext(true).removeTargetFromGame(new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE));
		assertTrue(mw2.gameState.getStack().isEmpty(), "removed from the Break Zone, not the field");
	}

	@Test
	void lightningAnswersBeingRemovedFromAnyZone() {
		MainWindow mw = new MainWindow();
		CardData lightning = makeForwardWithText("Lightning", "Lightning", 5, 9000, "When Lightning in any zone is "
				+ "removed from the game, you may pay 《4》. When you do so, choose 1 Forward opponent controls. Remove it "
				+ "from the game.");
		assertEquals("removed from game", lightning.autoAbilities().get(0).trigger());
		CardData victim = makeForward("Genesis", "Ice", 3, 9000);
		placeP1Forward(mw, victim);
		for (int i = 0; i < 4; i++) {
			CardData b = makePlainBackup("Backup " + i, "Lightning", 2);
			mw.gameState.getIdentity().put(b, false);
			mw.placeP2CardInFirstBackupSlot(b);
			mw.p2BackupStates[i] = CardState.ACTIVE;
		}
		mw.gameState.getIdentity().put(lightning, false);
		mw.gameState.getP2BreakZone().add(lightning);

		mw.buildGameContext(false).removeTargetFromGame(new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE));
		resolveStack(mw);

		assertTrue(mw.gameState.getP2PermanentRfp().contains(lightning));
		assertTrue(mw.gameState.getP1PermanentRfp().contains(victim), "paid 《4》 and removed the only Forward");
	}

	@Test
	void ardynComesBackOnlyFromTheOpponentsEffect() {
		String text = "When Ardyn is put from the field into the Break Zone by your opponent's Summons or abilities, play "
				+ "Ardyn onto the field at the end of the turn.";
		MainWindow mw = new MainWindow();
		CardData ardyn = makeForwardWithText("Ardyn", "Dark", 5, 8000, text);
		assertEquals("put into break zone by opponent's effect", ardyn.autoAbilities().get(0).trigger());
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, ardyn);
		mw.breakP2Forward(0);
		assertTrue(mw.gameState.getStack().isEmpty(), "nothing resolving — battle, a cost, a rule");

		MainWindow mw2 = new MainWindow();
		CardData ardyn2 = makeForwardWithText("Ardyn", "Dark", 5, 8000, text);
		mw2.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw2, ardyn2);
		asAbilityOf(mw2, makeForward("Caster", "Fire", 2, 5000), true, () -> mw2.breakP2Forward(0));
		assertEquals(List.of(ardyn2), triggerSources(mw2));
	}

	@Test
	void aSelfNamedEndOfTurnPlayBringsBackThatCopyOnly() {
		GameContext ctx = mock(GameContext.class);
		CardData ardyn = makeForward("Ardyn", "Dark", 5, 8000);
		ArgumentCaptor<Consumer<GameContext>> later = ArgumentCaptor.forClass(Consumer.class);

		ActionResolver.parse("play Ardyn onto the field at the end of the turn.", ardyn).accept(ctx);

		verify(ctx).addEndOfTurnEffect(later.capture());
		later.getValue().accept(ctx);
		verify(ctx).playSourceFromRfpOntoField(ardyn);
		verify(ctx).returnSourceFromBreakZoneToField(ardyn, false);
		verify(ctx, never()).playNamedFromHoldingZoneOntoField(anyString());
	}

	// =========================================================================================
	// Fifth batch: 2-004C Ephemeral Phantom (a static boost printed with "When"), 17-080R Ewen (a
	// "Damage 3 --" EX Burst that ignored its gate), 20-014R Tifa, 16-116L Tidus (field → deck),
	// 12-074H Argy ("in any situation" by the opponent's effects, and an end-of-turn add that ran at
	// once), 29-043R Aerith, 1-173C Mime, 10-074C Suzuhisa.
	// =========================================================================================

	@Test
	void ephemeralPhantomsWhenIsAStaticBoost() {
		String text = "When your opponent controls 2 or more Forwards, Ephemeral Phantom gains +2000 power.";
		List<IfControlBoost> icbs = CardData.parseIfControlBoosts(text, "Forward");
		assertEquals(1, icbs.size(), "read as the \"If your opponent controls …\" boost it describes");
		assertTrue(CardData.parseAutoAbilities(text).isEmpty(), "no event, so no trigger");
	}

	@Test
	void ewensExBurstNeedsThreePointsOfDamage() {
		CardData ewen = makeForwardWithText("Ewen", "Earth", 1, 5000, "When Ewen is put from the field into the Break "
				+ "Zone, you may put Ewen on top of its owner's deck.[[br]]   Damage 3 -- [[ex]]EX BURST[[/]] When Ewen is "
				+ "put into the Damage Zone, choose 1 Forward. Break it. (This ability may only be used as an EX Burst.)");
		assertEquals(3, ewen.exBurstDamageThreshold());
		assertEquals("choose 1 Forward. Break it.", ewen.exBurstEffect(), "the reminder is not part of the effect");

		for (int damage : new int[] { 2, 3 }) {
			MainWindow mw = new MainWindow();
			CardData victim = makeForward("Genesis", "Ice", 3, 9000);
			placeP1Forward(mw, victim);
			mw.gameState.getIdentity().put(ewen, false);
			for (int i = 0; i < damage; i++) mw.gameState.getP2DamageZone().add(makeForward("Filler", "Fire", 1, 1000));

			mw.autoAbilityTriggers.triggerExBurst(ewen, false);

			assertEquals(damage >= 3, mw.gameState.getP1BreakZone().contains(victim), "at " + damage + " damage");
		}
	}

	/**
	 * A window that answers every question yes, or with the first option, and records what was
	 * asked: the way to see a prompt was never put, where a real one would block on a dialog.
	 */
	private static final class AskedWindow extends MainWindow {
		final List<ChoiceKind> asked = new ArrayList<>();

		@Override List<Integer> decide(PlayerChoice choice) {
			asked.add(choice.kind());
			return List.of(choice.kind() == ChoiceKind.DECK_SEARCH ? 0 : 1);
		}
	}

	/** The whole card: {@link #PAPALYMO_5_159S} is its second sentence alone. */
	private static final String PAPALYMO_5_159S_FULL = "[[ex]]EX BURST[[/]] When Papalymo enters the field, you may "
			+ "search for 1 Card Name Yda and add it to your hand.[[br]] If the Card Name Yda you control deals "
			+ "damage to a Forward, increase the damage by 2000 instead. ";

	// Accepting an EX Burst that is "you may search …" already said yes to the search; asking
	// "Search your deck?" next could only repeat the answer.
	@Test
	void acceptingAnExBurstThatOpensWithYouMaySearchSearchesWithoutAskingAgain() {
		AskedWindow mw = new AskedWindow();
		CardData papalymo = makeForwardWithText("Papalymo", "Earth", 3, 5000, PAPALYMO_5_159S_FULL);
		CardData yda = makeForward("Yda", "Earth", 2, 5000);
		mw.gameState.getIdentity().put(papalymo, true);
		mw.gameState.getIdentity().put(yda, true);
		mw.gameState.getP1DamageZone().add(papalymo);
		mw.gameState.getP1MainDeck().add(yda);

		mw.autoAbilityTriggers.triggerExBurst(papalymo, true);

		assertTrue(mw.gameState.getP1Hand().contains(yda), "the search ran");
		assertEquals(List.of(ChoiceKind.EX_BURST, ChoiceKind.DECK_SEARCH), mw.asked,
				"asked whether to use the EX Burst, then which card; never whether to search");
	}

	// The same search as an ordinary "you may" still asks: no EX Burst answered it.
	@Test
	void anOptionalSearchOutsideAnExBurstIsStillAsked() {
		AskedWindow mw = new AskedWindow();
		assertTrue(mw.buildGameContext(true).promptYouMay(ActionResolverSearch.MAY_SEARCH_PROMPT));
		assertEquals(List.of(ChoiceKind.MAY), mw.asked);
	}

	// The acceptance answers the effect's opening search, nothing else: a different "you may"
	// reached first is asked, and spends the answer, so a later search is asked too.
	@Test
	void theAcceptedExBurstAnswersOnlyAnOpeningSearchPrompt() {
		AskedWindow mw = new AskedWindow();
		GameContext ctx = mw.buildAcceptedExBurstContext(true, true);
		assertTrue(ctx.promptYouMay("Draw 1 card?"));
		assertTrue(ctx.promptYouMay(ActionResolverSearch.MAY_SEARCH_PROMPT));
		assertEquals(List.of(ChoiceKind.MAY, ChoiceKind.MAY), mw.asked);

		AskedWindow notOpening = new AskedWindow();
		assertTrue(notOpening.buildAcceptedExBurstContext(true, false)
				.promptYouMay(ActionResolverSearch.MAY_SEARCH_PROMPT));
		assertEquals(List.of(ChoiceKind.MAY), notOpening.asked, "an effect that does not open with the search");
	}

	@Test
	void tifaWatchesHerCategoryVIICharactersHitOpposingForwards() {
		MainWindow mw = new MainWindow();
		CardData tifa = makeForwardWithText("Tifa", "Fire", 2, 5000, "Haste[[br]]   When a Category VII Character you "
				+ "control deals damage to a Forward opponent controls, choose 1 Forward. It gains \"This Forward cannot "
				+ "block.\" until the end of the turn.");
		assertEquals("watched character deals damage to forward", tifa.autoAbilities().get(0).trigger());
		CardData cloud = makeCategoryForward("Cloud", "Wind", "VII");
		CardData other = makeCategoryForward("Squall", "Ice", "VIII");
		mw.suppressAutoAbilityForNextCards = 3;
		placeP2Forward(mw, tifa);
		placeP2Forward(mw, cloud);
		placeP2Forward(mw, other);
		CardData blocker = makeForward("Blocker", "Ice", 1, 3000);
		placeP1Forward(mw, blocker);

		mw.resolveCombat(other, false, 2, blocker, true, 0);
		assertTrue(mw.gameState.getStack().isEmpty(), "a Category VIII Forward is not one she watches");

		CardData blocker2 = makeForward("Blocker", "Ice", 1, 3000);
		placeP1Forward(mw, blocker2);
		mw.resolveCombat(cloud, false, 1, blocker2, true, 0);
		assertEquals(List.of(tifa), triggerSources(mw));
	}

	@Test
	void tidusDrawsWhenHeGoesToTheBottomOfHisDeck() {
		MainWindow mw = new MainWindow();
		CardData tidus = makeForwardWithText("Tidus", "Water", 3, 7000,
				"When Tidus is put from the field into its owner's deck, draw 3 cards.");
		assertEquals("put from field into deck", tidus.autoAbilities().get(0).trigger());
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, tidus);

		mw.returnP2ForwardToDeck(0, true);

		assertTrue(mw.gameState.getP2MainDeck().contains(tidus));
		assertEquals(List.of(tidus), triggerSources(mw));
	}

	private static final String ARGY_12_074H = "When Argy is put into the Break Zone in any situation by your "
			+ "opponent's Summons or abilities, add Argy to your hand at the end of the turn.";

	@Test
	void argysReturnIsQueuedForTheEndOfTheTurnAndTakesOnlyHim() {
		GameContext ctx = mock(GameContext.class);
		CardData argy = makeForward("Argy", "Lightning", 3, 7000);
		ArgumentCaptor<Consumer<GameContext>> later = ArgumentCaptor.forClass(Consumer.class);

		ActionResolver.parse("add Argy to your hand at the end of the turn.", argy).accept(ctx);

		verify(ctx, never()).returnNamedCardToYourHand(anyString());
		verify(ctx).addEndOfTurnEffect(later.capture());
		later.getValue().accept(ctx);
		verify(ctx).returnSourceFromBreakZoneToHand(argy);
	}

	@Test
	void argyAnswersTheOpponentsEffectsFromTheFieldTheHandAndTheDeck() {
		// The field.
		MainWindow mw = new MainWindow();
		CardData onField = makeForwardWithText("Argy", "Lightning", 3, 7000, ARGY_12_074H);
		assertEquals("put into break zone any way by opponent's effect", onField.autoAbilities().get(0).trigger());
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, onField);
		asAbilityOf(mw, makeForward("Caster", "Fire", 2, 5000), true, () -> mw.breakP2Forward(0));
		assertEquals(List.of(onField), triggerSources(mw));

		// The hand — and not by his own side's effect.
		MainWindow mw2 = new MainWindow();
		p2DiscardsDuring(mw2, makeForwardWithText("Argy", "Lightning", 3, 7000, ARGY_12_074H),
				makeForward("Ally", "Fire", 2, 5000), false);
		assertTrue(mw2.gameState.getStack().isEmpty(), "his own side's effect");
		CardData inHand = makeForwardWithText("Argy", "Lightning", 3, 7000, ARGY_12_074H);
		p2DiscardsDuring(mw2, inHand, makeForward("Caster", "Fire", 2, 5000), true);
		assertEquals(List.of(inHand), triggerSources(mw2));

		// The deck.
		MainWindow mw3 = new MainWindow();
		CardData inDeck = makeForwardWithText("Argy", "Lightning", 3, 7000, ARGY_12_074H);
		mw3.gameState.getIdentity().put(inDeck, false);
		mw3.gameState.getP2MainDeck().addFirst(inDeck);
		asAbilityOf(mw3, makeForward("Caster", "Fire", 2, 5000), true,
				() -> mw3.buildGameContext(true).opponentMillCards(1));
		assertEquals(List.of(inDeck), triggerSources(mw3));
	}

	@Test
	void aerithReturnsACategoryVIICharacterDiscardedByAnEffect() {
		MainWindow mw = new MainWindow();
		CardData aerith = makeForwardWithText("Aerith", "Wind", 3, 7000, "When a Category VII Character is put from your "
				+ "hand or your deck into the Break Zone due to Summons or abilities, add it to your hand. This effect will "
				+ "trigger only once per turn.");
		assertEquals("own card to break zone from hand or deck by effect", aerith.autoAbilities().get(0).trigger());
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, aerith);
		CardData cloud = makeCategoryForward("Cloud", "Wind", "VII");

		p2DiscardsDuring(mw, cloud, makeSummon("Ifrit", "Fire", 2, ""), true);
		assertEquals(List.of(aerith), triggerSources(mw));

		StackEntry e = mw.gameState.getStack().get(0);
		assertSame(cloud, e.triggerCard(), "the discarded card travels with the trigger");
		mw.triggeringBrokenCard = e.triggerCard();
		try {
			resolveDealtDamageEntry(mw, aerith);
		} finally {
			mw.triggeringBrokenCard = null;
		}
		assertTrue(mw.gameState.getP2Hand().contains(cloud), "added back to her controller's hand");
	}

	@Test
	void mimeNamesHerElementWhenHerAttackPhaseStarts() {
		CardData mime = makeForwardWithText("Mime", "Water", 2, 5000, "When your Attack Phase starts, name 1 Element other "
				+ "than Light and Dark. Until the end of the turn, the Element of Mime becomes the named one.");
		AutoAbility trigger = mime.autoAbilities().get(0);
		assertEquals("beginning of attack phase", trigger.trigger());

		GameContext ctx = mock(GameContext.class);
		when(ctx.selectElement(anyString(), anySet())).thenReturn("Fire");
		ActionResolver.parse(trigger.effectText(), mime).accept(ctx);

		verify(ctx).selectElement(anyString(), eq(Set.of("Light", "Dark")));
		verify(ctx).setSourceElementUntilEndOfTurn(mime, "Fire");
	}

	@Test
	void suzuhisaAnswersTheOpponentsAutoAbilityGoingOnTheStack() {
		MainWindow mw = new MainWindow();
		CardData suzuhisa = makeForwardWithText("Suzuhisa", "Earth", 1, 3000, "When your opponent's auto-ability is put "
				+ "on the stack, put Suzuhisa into the Break Zone. When you do so, draw 2 cards. This effect will trigger "
				+ "only once per turn.");
		assertEquals("opponent auto-ability put on stack", suzuhisa.autoAbilities().get(0).trigger());
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, suzuhisa);
		for (int i = 0; i < 3; i++) {
			CardData c = makeForward("Deck " + i, "Earth", 1, 1000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().addFirst(c);
		}

		// P1's Forward whose enters-the-field ability goes on the Stack, and Suzuhisa's answer above it.
		placeP1Forward(mw, makeForwardWithText("Drawer", "Fire", 2, 5000, "When Drawer enters the field, draw 1 card."));
		assertEquals(2, mw.gameState.stackSize());
		mw.resolveTopOfStack();
		assertTrue(mw.gameState.getP2BreakZone().contains(suzuhisa), "resolved ahead of the opponent's trigger");
		// "When you do so": the draw is its own ability, put above the opponent's trigger in turn.
		assertEquals(2, mw.gameState.stackSize());
		mw.resolveTopOfStack();

		assertEquals(2, mw.gameState.getP2Hand().size());
	}

	// =========================================================================================
	// The cancel pair. 10-098L Feolthanos cancels a cheap effect that chooses him (through the
	// chosen-by selection handshake); 5-090R Hill Gigas sacrifices himself to cancel an opposing
	// Character's action ability and break its user (through MainWindow.cancelStackEntry).
	// =========================================================================================

	private static final String FEOLTHANOS_10_098L = "Summons and abilities of your opponent must choose Feolthanos if "
			+ "possible.[[br]]   When Feolthanos is chosen by your opponent's Summon of cost 5 or less or an ability of "
			+ "their Character of cost 5 or less, cancel its effect.";

	/** P1 fields Feolthanos; P2 resolves {@code summon}'s "choose 1 Forward opponent controls. Deal it 5000 damage." */
	private static MainWindow feolthanosChosenBySummonOfCost(int cost) {
		MainWindow mw = new MainWindow();
		CardData feolthanos = makeForwardWithText("Feolthanos", "Lightning", 7, 9000, FEOLTHANOS_10_098L);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP1Forward(mw, feolthanos);
		String text = "Choose 1 Forward opponent controls. Deal it 5000 damage.";
		CardData summon = makeSummon("Bolt", "Lightning", cost, text);
		mw.currentSummonSource = summon;
		mw.currentSummonSourceIsP1 = false;
		mw.currentResolutionIsSummon = true;
		try {
			ActionResolver.parse(text, summon).accept(mw.buildGameContext(false));
		} finally {
			mw.currentSummonSource = null;
			mw.currentResolutionIsSummon = false;
		}
		return mw;
	}

	@Test
	void feolthanosClassifiesWithHisCostCap() {
		AutoAbility trigger = CardData.parseAutoAbilities(FEOLTHANOS_10_098L).get(0);
		assertEquals("chosen by opponent's summon or ability of cost 5 or less", trigger.trigger());
		assertEquals("Feolthanos", trigger.triggerCard());
	}

	@Test
	void feolthanosCancelsACheapSummonThatChoosesHim() {
		MainWindow mw = feolthanosChosenBySummonOfCost(3);
		assertEquals(0, mw.p1ForwardDamage.get(0), "the selection was cancelled, so nothing is dealt");
	}

	@Test
	void feolthanosLetsADearSummonThrough() {
		MainWindow mw = feolthanosChosenBySummonOfCost(6);
		assertEquals(5000, mw.p1ForwardDamage.get(0), "cost 6 is over his cap");
	}

	@Test
	void feolthanosCancelsACheapCharactersAbilityButNotADearOnes() {
		for (int cost : new int[] { 5, 6 }) {
			MainWindow mw = new MainWindow();
			CardData feolthanos = makeForwardWithText("Feolthanos", "Lightning", 7, 9000, FEOLTHANOS_10_098L);
			mw.suppressAutoAbilityForNextCards = 1;
			placeP1Forward(mw, feolthanos);
			CardData user = makeForward("User", "Fire", cost, 8000);
			mw.suppressAutoAbilityForNextCards = 1;
			placeP2Forward(mw, user);

			asAbilityOf(mw, user, false, () -> ActionResolver.parse(
					"Choose 1 Forward opponent controls. Deal it 5000 damage.", user).accept(mw.buildGameContext(false)));

			assertEquals(cost <= 5 ? 0 : 5000, mw.p1ForwardDamage.get(0), "a cost " + cost + " Character's ability");
		}
	}

	@Test
	void hillGigasCancelsTheAbilityAndBreaksItsUser() {
		MainWindow mw = new MainWindow();
		CardData gigas = makeMonsterWithAutos("Hill Gigas", "Earth", HILL_GIGAS_5_090R);
		assertEquals("opponent character uses action ability", gigas.autoAbilities().get(0).trigger());
		mw.gameState.getIdentity().put(gigas, true);
		mw.suppressAutoAbilityForNextCards = 1;
		mw.placeCardInMonsterZone(gigas);
		CardData user = makeForwardWithText("Drawer", "Fire", 2, 5000, "《0》: Draw 1 card.");
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, user);
		CardData top = makeForward("Top", "Fire", 1, 1000);
		mw.gameState.getIdentity().put(top, false);
		mw.gameState.getP2MainDeck().addFirst(top);

		assertTrue(mw.autoAbilityTriggers.executeP2AbilityActivation(user.actionAbilities().get(0), user,
				() -> {}, new ArrayList<>(), new ArrayList<>(), 0));

		assertTrue(mw.gameState.getP1BreakZone().contains(gigas), "the price");
		assertTrue(mw.gameState.getP2BreakZone().contains(user), "the user is broken");
		// Breaking the user runs the Stack in this harness, so the ability has resolved — cancelled.
		assertTrue(mw.gameState.getStack().stream().noneMatch(e -> e.source() == user), "the ability has resolved");
		assertFalse(mw.gameState.getP2Hand().contains(top), "and it drew nothing: its effect was cancelled");
	}

	@Test
	void hillGigasIgnoresHisOwnSidesAbilities() {
		MainWindow mw = new MainWindow();
		CardData gigas = makeMonsterWithAutos("Hill Gigas", "Earth", HILL_GIGAS_5_090R);
		mw.gameState.getIdentity().put(gigas, false);
		mw.suppressAutoAbilityForNextCards = 1;
		mw.placeP2CardInMonsterZone(gigas);
		CardData user = makeForwardWithText("Drawer", "Fire", 2, 5000, "《0》: Draw 1 card.");
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, user);
		CardData top = makeForward("Top", "Fire", 1, 1000);
		mw.gameState.getIdentity().put(top, false);
		mw.gameState.getP2MainDeck().addFirst(top);

		mw.autoAbilityTriggers.executeP2AbilityActivation(user.actionAbilities().get(0), user,
				() -> {}, new ArrayList<>(), new ArrayList<>(), 0);

		assertTrue(mw.p2MonsterCards.contains(gigas));
		StackEntry ability = mw.gameState.getStack().stream().filter(e -> e.source() == user).findFirst().orElseThrow();
		assertFalse(mw.cancelledStackEntries.contains(ability), "his controller's own ability is left alone");
	}

	@Test
	void fujinAndRaijinAnswerBeingMilledFromTheirOwnersDeck() {
		MainWindow mw = new MainWindow();
		CardData fujin  = makeForwardWithText("Fujin", "Lightning", 2, 5000, FUJIN_22_084R);
		CardData raijin = makeForwardWithText("Raijin", "Lightning", 2, 5000, RAIJIN_22_087R);
		CardData p1Top  = makeForward("P1 Top", "Fire", 1, 1000);
		mw.gameState.getIdentity().put(p1Top, true);
		mw.gameState.getP1MainDeck().addFirst(p1Top);
		for (CardData c : List.of(raijin, fujin)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().addFirst(c);
		}

		mw.buildGameContext(false).millCards(2);

		assertTrue(mw.gameState.getP2BreakZone().containsAll(List.of(fujin, raijin)));
		assertTrue(mw.gameState.getP1MainDeck().contains(p1Top), "P2's \"your deck\" is P2's, not P1's");
		assertEquals(List.of(fujin, raijin), triggerSources(mw));
	}

	@Test
	void thiefAnswersEachCardMilledFromTheOpponentsDeck() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Genesis", "Ice", 3, 9000));
		CardData thief = makeForwardWithText("Thief", "Wind", 4, 7000, THIEF_10_050C);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, thief);
		CardData p1Top = makeForward("P1 Top", "Fire", 1, 1000);
		mw.gameState.getIdentity().put(p1Top, true);
		mw.gameState.getP1MainDeck().addFirst(p1Top);

		mw.buildGameContext(false).opponentMillCards(1);

		assertTrue(mw.gameState.getP1BreakZone().contains(p1Top), "P2's opponent is P1");
		assertEquals(List.of(thief), triggerSources(mw));
	}

	// =========================================================================================
	// The last three unrecognised triggers. 23-029R Zenos watches the opponent's Break Zone
	// (GameState.setBreakZoneLeftListener); 2-041H Doctor Cid watches a Backup broken by the
	// opponent; 15-028H Gogo repeats an action ability a Forward or Monster of his uses.
	// =========================================================================================

	private static final String ZENOS_23_029R = "When Zenos enters the field, choose up to 2 Forwards in your "
			+ "opponent's Break Zone. Remove them from the game.[[br]]   When a card in your opponent's Break Zone "
			+ "leaves the Break Zone, your opponent discards 1 card. This effect will trigger only once per turn.";

	/** P2 fields Zenos; P1's and P2's Break Zones each hold two Forwards. */
	private static MainWindow zenosWatchingP1sBreakZone(CardData zenos) {
		MainWindow mw = new MainWindow();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, zenos);
		for (boolean p1 : new boolean[] { true, false })
			for (int i = 0; i < 2; i++) {
				CardData c = makeForward((p1 ? "P1 " : "P2 ") + i, "Fire", 2, 5000);
				mw.gameState.getIdentity().put(c, p1);
				(p1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()).add(c);
			}
		return mw;
	}

	@Test
	void zenosClassifiesTheBreakZoneWatcher() {
		AutoAbility watcher = CardData.parseAutoAbilities(ZENOS_23_029R).get(1);
		assertEquals("opponent card leaves break zone", watcher.trigger());
		assertTrue(watcher.oncePerTurn());
		assertEquals("your opponent discards 1 card", watcher.effectText());
	}

	@Test
	void zenosAnswersACardLeavingTheOpponentsBreakZoneOncePerTurn() {
		CardData zenos = makeForwardWithText("Zenos", "Ice", 4, 7000, ZENOS_23_029R);
		MainWindow mw = zenosWatchingP1sBreakZone(zenos);

		mw.gameState.getP2BreakZone().remove(0);
		assertTrue(triggerSources(mw).isEmpty(), "his own controller's Break Zone is not watched");

		mw.gameState.getP1BreakZone().remove(0);
		assertEquals(List.of(zenos), triggerSources(mw));

		mw.gameState.getP1BreakZone().removeIf(c -> true);
		assertEquals(List.of(zenos), triggerSources(mw), "once per turn");
	}

	@Test
	void zenosSeesEveryWayOutOfTheBreakZone() {
		for (int route = 0; route < 3; route++) {
			CardData zenos = makeForwardWithText("Zenos", "Ice", 4, 7000, ZENOS_23_029R);
			MainWindow mw = zenosWatchingP1sBreakZone(zenos);
			List<CardData> bz = mw.gameState.getP1BreakZone();
			switch (route) {
				case 0 -> { Iterator<CardData> it = bz.iterator(); it.next(); it.remove(); }
				case 1 -> bz.removeAll(List.of(bz.get(0)));
				default -> bz.clear();
			}
			assertEquals(List.of(zenos), triggerSources(mw), "route " + route);
		}
	}

	@Test
	void aNewGameEmptiesTheBreakZonesSilently() {
		MainWindow mw = zenosWatchingP1sBreakZone(makeForward("Zenos", "Ice", 4, 7000));
		List<CardData> left = new ArrayList<>();
		mw.gameState.setBreakZoneLeftListener((c, p1) -> left.add(c));
		mw.gameState.reset();
		assertTrue(mw.gameState.getP1BreakZone().isEmpty());
		assertTrue(left.isEmpty());
	}

	private static final String DOCTOR_CID_2_041H = "When a Backup you control is broken by your opponent's Summon "
			+ "or ability, your opponent puts 1 Character from his field into the Break Zone.";

	/** P2 holds Doctor Cid in Backup slot 0 and another Backup in slot 1; P1 fields a Forward. */
	private static MainWindow doctorCidBoard(CardData cid, CardData other, CardData breaker) {
		MainWindow mw = new MainWindow();
		for (CardData b : List.of(cid, other)) {
			mw.gameState.getIdentity().put(b, false);
			mw.placeP2CardInFirstBackupSlot(b);
		}
		mw.suppressAutoAbilityForNextCards = 1;
		placeP1Forward(mw, breaker);
		return mw;
	}

	@Test
	void doctorCidClassifiesTheBrokenBackupWatcher() {
		AutoAbility watcher = CardData.parseAutoAbilities(DOCTOR_CID_2_041H).get(0);
		assertEquals("broken by opponent's effect", watcher.trigger());
		assertEquals("a Backup you control", watcher.triggerCard());
	}

	@Test
	void doctorCidAnswersABackupTheOpponentBreaks() {
		CardData cid = makeTextBackup("Doctor Cid", "Ice", DOCTOR_CID_2_041H);
		CardData other = makePlainBackup("Other", "Ice", 2);
		CardData breaker = makeForward("Breaker", "Fire", 3, 7000);
		MainWindow mw = doctorCidBoard(cid, other, breaker);

		asAbilityOf(mw, breaker, true, () -> mw.buildGameContext(true).breakTarget(p2Backup(1)));

		assertTrue(mw.gameState.getP2BreakZone().contains(other));
		assertEquals(List.of(cid), triggerSources(mw));
	}

	@Test
	void doctorCidAnswersHisOwnBreakFromTheBreakZone() {
		CardData cid = makeTextBackup("Doctor Cid", "Ice", DOCTOR_CID_2_041H);
		CardData breaker = makeForward("Breaker", "Fire", 3, 7000);
		MainWindow mw = doctorCidBoard(cid, makePlainBackup("Other", "Ice", 2), breaker);

		asAbilityOf(mw, breaker, true, () -> mw.buildGameContext(true).breakTarget(p2Backup(0)));

		assertTrue(mw.gameState.getP2BreakZone().contains(cid));
		assertEquals(List.of(cid), triggerSources(mw));
	}

	@Test
	void doctorCidIgnoresAPutAnOwnEffectAndABareBreak() {
		CardData cid = makeTextBackup("Doctor Cid", "Ice", DOCTOR_CID_2_041H);
		CardData breaker = makeForward("Breaker", "Fire", 3, 7000);

		MainWindow put = doctorCidBoard(cid, makePlainBackup("Other", "Ice", 2), breaker);
		asAbilityOf(put, breaker, true, () -> put.buildGameContext(true).forceTargetToBreakZone(p2Backup(1)));
		assertTrue(triggerSources(put).isEmpty(), "put into the Break Zone is not a break");

		MainWindow own = doctorCidBoard(cid, makePlainBackup("Other", "Ice", 2), breaker);
		asAbilityOf(own, cid, false, () -> own.buildGameContext(false).breakTarget(p2Backup(1)));
		assertTrue(triggerSources(own).isEmpty(), "his controller's own ability");

		MainWindow bare = doctorCidBoard(cid, makePlainBackup("Other", "Ice", 2), breaker);
		bare.buildGameContext(true).breakTarget(p2Backup(1));
		assertTrue(triggerSources(bare).isEmpty(), "nothing resolving: not a Summon or ability");
	}

	@Test
	void doctorCidsPayoffIsTheOpponentsChoiceOfAnyCharacter() {
		MainWindow mw = new MainWindow();
		CardData cid = makeTextBackup("Doctor Cid", "Ice", DOCTOR_CID_2_041H);
		CardData lone = makePlainBackup("Lone Backup", "Fire", 2);
		mw.gameState.getIdentity().put(lone, false);
		mw.placeP2CardInFirstBackupSlot(lone);

		ActionResolver.parse(cid.autoAbilities().get(0).effectText(), cid).accept(mw.buildGameContext(true));

		assertTrue(mw.gameState.getP2BreakZone().contains(lone), "a Backup is a Character");
	}

	private static final String GOGO_15_028H = "When a Forward or Monster you control uses an action ability, Gogo "
			+ "uses the same action ability without paying the cost. This effect will trigger only once per turn.[[br]]   "
			+ "[[s]]Mimic [[/]]《S》《Dull》: Use 1 special ability that a Character has used this turn other than Ability "
			+ "Name Mimic without paying the cost.";

	/** P2 fields Gogo and {@code user}. */
	private static MainWindow gogoCopyBoard(CardData gogo, CardData user) {
		MainWindow mw = new MainWindow();
		for (CardData c : List.of(gogo, user)) {
			mw.suppressAutoAbilityForNextCards = 1;
			placeP2Forward(mw, c);
		}
		return mw;
	}

	@Test
	void gogoClassifiesHisCopyTrigger() {
		AutoAbility trigger = CardData.parseAutoAbilities(GOGO_15_028H).get(0);
		assertEquals("own character uses action ability", trigger.trigger());
		assertEquals("a Forward or Monster you control", trigger.triggerCard());
		assertTrue(trigger.oncePerTurn());
		assertEquals("opponent character uses action ability", CardData.parseAutoAbilities(HILL_GIGAS_5_090R).get(0).trigger(),
				"Hill Gigas keeps his");
	}

	@Test
	void gogoUsesTheSameAbilityOnTopOfTheOriginalOncePerTurn() {
		CardData gogo = makeForwardWithText("Gogo", "Ice", 3, 7000, GOGO_15_028H);
		CardData user = makeForwardWithText("Setzer", "Wind", 2, 5000,
				"《0》: Choose 1 Forward. Setzer deals it 1000 damage.");
		MainWindow mw = gogoCopyBoard(gogo, user);

		assertTrue(p2Uses(mw, user));

		List<StackEntry> stack = mw.gameState.getStack();
		assertEquals(List.of(user, gogo), triggerSources(mw), "the copy is above the original");
		assertEquals("Choose 1 Forward. Gogo deals it 1000 damage.", stack.get(1).ability().effectText(),
				"the user's name reads as Gogo's");

		assertTrue(p2Uses(mw, user));
		assertEquals(List.of(user, gogo, user), triggerSources(mw), "once per turn");
	}

	@Test
	void gogoIgnoresABackupsAbilityAndTheOpponents() {
		CardData gogo = makeForwardWithText("Gogo", "Ice", 3, 7000, GOGO_15_028H);
		CardData backup = makeActionAbilityBackup("Drawer", "Wind", "《0》: Draw 1 card.");
		MainWindow mw = gogoCopyBoard(gogo, makeForward("Filler", "Ice", 1, 1000));
		mw.gameState.getIdentity().put(backup, false);
		mw.placeP2CardInFirstBackupSlot(backup);

		assertTrue(p2Uses(mw, backup));
		assertEquals(List.of(backup), triggerSources(mw), "a Backup is not a Forward or Monster");

		MainWindow opp = new MainWindow();
		opp.suppressAutoAbilityForNextCards = 1;
		placeP1Forward(opp, gogo);
		CardData p2User = makeForwardWithText("Drawer", "Fire", 2, 5000, "《0》: Draw 1 card.");
		opp.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(opp, p2User);
		assertTrue(p2Uses(opp, p2User));
		assertEquals(List.of(p2User), triggerSources(opp), "the opponent's Forward is not his");
	}
}
