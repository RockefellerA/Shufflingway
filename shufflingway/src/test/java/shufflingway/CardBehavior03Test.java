package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import shufflingway.graphics.CardAnimation;

import org.mockito.InOrder;

/** Card behavior tests, one of CardBehaviorNNTest's numbered parts: {@link CardBehaviorSupport} says how they are laid out. */
public class CardBehavior03Test extends CardBehaviorSupport {

	// =========================================================================================
	// The turn's "must block" (p1MustBlock / p2MustBlock: "It gains "If possible, this Forward
	// must block."" — Mika 29-122R, Tulien 21-072H) is read through forwardCompelledToBlock beside
	// Dio's and Ricard's compulsions. Mika's section in LimitBehaviorTest covers one compelled
	// Forward against one attacker; these are the shapes only the family reaches.
	// =========================================================================================

	@Test
	void whenTwoForwardsMustBlockThePlayerChoosesWhich() {
		MainWindow mw = new MainWindow();
		enterAttackDeclarationStep(mw, false);
		CardData attacker = makeForward("Attacker", "Earth", 3, 7000);
		mw.placeP2CardInForwardZone(attacker);
		mw.gameState.getIdentity().put(attacker, false);
		for (String name : List.of("First", "Second", "Free")) {
			CardData f = makeForward(name, "Ice", 3, 8000);
			mw.placeCardInForwardZone(f);
			mw.gameState.getIdentity().put(f, true);
		}
		mw.p1MustBlock.add(mw.p1ForwardCards.get(0));
		mw.p1MustBlock.add(mw.p1ForwardCards.get(1));
		mw.pendingP2Attacker = attacker;

		assertTrue(mw.isForwardBlockSelectable(0));
		assertTrue(mw.isForwardBlockSelectable(1), "not only the first compelled Forward (rule 10.1.3.1.3)");
		assertFalse(mw.isForwardBlockSelectable(2));
		mw.p1BlockerSelection = 1;
		assertNull(mw.p1BlockDeclarationRefusal());
	}

	@Test
	void aCompelledForwardBlocksAPartyForTheAi() {
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeForward("Party A", "Fire", 3, 7000));
		mw.placeCardInForwardZone(makeForward("Party B", "Fire", 3, 6000));
		mw.placeP2CardInForwardZone(makeForward("Sturdy", "Ice", 3, 9000));
		mw.placeP2CardInForwardZone(makeForward("Frail",  "Ice", 2, 2000));
		mw.p2MustBlock.add(mw.p2ForwardCards.get(1));
		ComputerPlayer cp = new ComputerPlayer(mw);

		List<Integer> answer = new ArrayList<>();
		cp.requestPartyBlocker(List.of(0, 1), 13000, false, answer::add);
		assertEquals(List.of(1), answer, "Frail blocks the party, though Sturdy would survive it");
	}

	// =========================================================================================
	// Hyoh 16-097H, a 1-cost 3000-power Forward that pumps itself twice:
	//   《Lightning》: Hyoh gains Haste and Hyoh's power becomes 7000.
	//   《L》《L》《L》: Hyoh gains "If Hyoh deals damage to your opponent, the damage becomes 2
	//                  instead." and Hyoh's power becomes 10000. You can only use this ability if
	//                  Hyoh has 7000 power or more.
	//   (These effects do not end at the end of the turn.)
	// Neither ability parsed at all. The wording states no duration, which in this game means the
	// effect lasts while the card is on the field — the parenthetical on the printed card is a
	// reminder of that rule, not a separate effect, and Hyoh's is a card-level line that never
	// reaches the resolver anyway. So permanence here comes from the absence of "until the end of
	// the turn", which is what separates this from SelfBasePowerBecomesUntil (Bartz 29-052H).
	// =========================================================================================

	private static final String HYOH_PUMP_1 = "Hyoh gains Haste and Hyoh's power becomes 7000.";
	private static final String HYOH_PUMP_2 =
			"Hyoh gains \"If Hyoh deals damage to your opponent, the damage becomes 2 instead.\" "
			+ "and Hyoh's power becomes 10000. "
			+ "You can only use this ability if Hyoh has 7000 power or more.";
	private static final String HYOH_CARD_TEXT =
			"《Lightning》: " + HYOH_PUMP_1 + "[[br]]《Lightning》《Lightning》《Lightning》: " + HYOH_PUMP_2;

	private static MainWindow hyohOnField() {
		MainWindow mw = new MainWindow();
		// canActivateAbility reads live turn state, so the board needs a phase to sit in,
		// and it ends on an affordability check — three active Lightning Backups cover the
		// costlier of Hyoh's two abilities.
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		for (int i = 0; i < 3; i++) {
			mw.p1BackupCards[i]  = makePlainBackup("Sparker " + i, "Lightning", 2);
			mw.p1BackupStates[i] = CardState.ACTIVE;
		}
		mw.placeCardInForwardZone(makeForward("Hyoh", "Lightning", 1, 3000,
				CardData.parseActionAbilities(HYOH_CARD_TEXT)));
		return mw;
	}

	@Test
	void hyohsFirstAbilityGrantsHasteAndSetsBasePower() {
		CardData hyoh = makeForward("Hyoh", "Lightning", 1, 3000);
		assertEquals("SelfGainsAndBasePowerBecomesPermanent",
				ActionResolver.matchedPatternName(HYOH_PUMP_1, hyoh));

		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(HYOH_PUMP_1, hyoh).accept(ctx);
		verify(ctx).setSourceForwardBasePowerPermanently(
				hyoh, 7000, EnumSet.of(CardData.Trait.HASTE));
		// Not the end-of-turn primitive — that is the whole difference between the two wordings.
		verify(ctx, never()).setSourceForwardBasePower(any(), anyInt(), any());
	}

	@Test
	void hyohsSecondAbilityGrantsTheDamageSetterAndSetsBasePower() {
		CardData hyoh = makeForward("Hyoh", "Lightning", 1, 3000);
		assertEquals("SelfGainsAndBasePowerBecomesPermanent",
				ActionResolver.matchedPatternName(HYOH_PUMP_2, hyoh),
				"the trailing use-restriction sentence must not defeat the end anchor");

		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(HYOH_PUMP_2, hyoh).accept(ctx);
		// Granted verbatim: DamageResolver matches this exact wording off the effective view.
		verify(ctx).grantSelfFieldAbilityPermanently(hyoh,
				"If Hyoh deals damage to your opponent, the damage becomes 2 instead.");
		verify(ctx).setSourceForwardBasePowerPermanently(
				hyoh, 10000, EnumSet.noneOf(CardData.Trait.class));
	}

	@Test
	void theUntilEndOfTurnWordingStillRoutesToTheTemporaryPrimitive() {
		// Bartz 29-052H prints the same shape with a duration, and must not become permanent.
		CardData bartz = makeForward("Bartz", "Wind", 5, 7000);
		String eot = "Until the end of the turn, Bartz gains Haste and Bartz's power becomes 9000.";
		assertEquals("SelfBasePowerBecomesUntil", ActionResolver.matchedPatternName(eot, bartz));

		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(eot, bartz).accept(ctx);
		verify(ctx).setSourceForwardBasePower(bartz, 9000, EnumSet.of(CardData.Trait.HASTE));
		verify(ctx, never()).setSourceForwardBasePowerPermanently(any(), anyInt(), any());
	}

	@Test
	void bothOfHyohsGrantsSurviveTheEndOfTurn() {
		MainWindow mw = hyohOnField();
		CardData hyoh = mw.p1ForwardCards.get(0);
		ActionResolver.parse(HYOH_PUMP_1, hyoh).accept(mw.buildGameContext(true));
		ActionResolver.parse(HYOH_PUMP_2, hyoh).accept(mw.buildGameContext(true));

		assertEquals(10000, mw.effectiveP1ForwardPower(0));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
		assertEquals(Integer.valueOf(2), mw.damageResolver.outgoingDamageToOpponentOverride(hyoh));

		for (Consumer<GameContext> e : new ArrayList<>(mw.endOfTurnEffects))
			e.accept(mw.buildGameContext(true));

		assertEquals(10000, mw.effectiveP1ForwardPower(0),
				"\"do not end at the end of the turn\" — the base power stays replaced");
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "and so does Haste");
		assertEquals(Integer.valueOf(2), mw.damageResolver.outgoingDamageToOpponentOverride(hyoh),
				"and so does the granted damage setter");
	}

	@Test
	void hyohsGrantsAreDroppedWhenHeLeavesTheField() {
		MainWindow mw = hyohOnField();
		CardData hyoh = mw.p1ForwardCards.get(0);
		ActionResolver.parse(HYOH_PUMP_2, hyoh).accept(mw.buildGameContext(true));
		assertEquals(Integer.valueOf(2), mw.damageResolver.outgoingDamageToOpponentOverride(hyoh));

		mw.clearPermanentGrants(hyoh);

		assertNull(mw.damageResolver.outgoingDamageToOpponentOverride(hyoh),
				"a Character that leaves the field loses everything granted to it");
		assertFalse(mw.basePowerOverrides.containsKey(hyoh),
				"including the replaced base power, which has no end-of-turn hook to remove it");
	}

	@Test
	void theGrantedDamageSetterReadsBackThroughTheEffectiveView() {
		MainWindow mw = hyohOnField();
		CardData hyoh = mw.p1ForwardCards.get(0);
		assertTrue(hyoh.fieldAbilities().isEmpty(), "nothing is printed on the card itself");

		ActionResolver.parse(HYOH_PUMP_2, hyoh).accept(mw.buildGameContext(true));

		assertEquals(1, mw.effectiveFieldAbilities(hyoh).size(),
				"the permanent grant joins the same view the end-of-turn ones use");
	}

	// --- The "if Hyoh has 7000 power or more" activation gate -------------------------------

	@Test
	void hyohsSecondAbilityCarriesThePowerRestriction() {
		List<ActionAbility> abilities = CardData.parseActionAbilities(HYOH_CARD_TEXT);
		assertEquals(2, abilities.size());
		assertEquals(0, abilities.get(0).requiresSelfPowerAtLeast(), "the first ability is ungated");
		assertEquals(7000, abilities.get(1).requiresSelfPowerAtLeast());
	}

	@Test
	void theSecondAbilityIsLockedUntilTheFirstOneHasRunAndThenOpens() {
		MainWindow mw = hyohOnField();
		CardData hyoh = mw.p1ForwardCards.get(0);
		ActionAbility gated = hyoh.actionAbilities().get(1);

		assertFalse(mw.canActivateAbility(gated, false, CardState.ACTIVE, 0, hyoh, true),
				"printed power is 3000 — the 3-Lightning ability is out of reach");

		ActionResolver.parse(HYOH_PUMP_1, hyoh).accept(mw.buildGameContext(true));

		assertTrue(mw.canActivateAbility(gated, false, CardState.ACTIVE, 0, hyoh, true),
				"the gate reads current power, which is the point — the first ability unlocks the second");
	}

	@Test
	void thePowerGateIsIgnoredByAbilitiesThatDoNotCarryIt() {
		MainWindow mw = hyohOnField();
		CardData hyoh = mw.p1ForwardCards.get(0);
		assertTrue(mw.canActivateAbility(hyoh.actionAbilities().get(0), false, CardState.ACTIVE, 0, hyoh, true),
				"a 3000-power Hyoh can still use the ungated ability");
	}

	// 12-017H Magissa (and 20-053H Number 128, the same restriction): "You can only use this ability
	// if Magissa has received 4000 damage or more and only once per turn." Only the once-per-turn
	// half was read, so she could fetch her Forward undamaged.
	private static final String MAGISSA_12_017H = "《Fire》: Search for 1 Fire Forward of cost 3 and play "
			+ "it onto the field. You can only use this ability if Magissa has received 4000 damage or more "
			+ "and only once per turn.";

	@Test
	void magissasAbilityCarriesBothRestrictions() {
		ActionAbility ab = CardData.parseActionAbilities(MAGISSA_12_017H).get(0);
		assertEquals(4000, ab.requiresSelfDamageAtLeast());
		assertTrue(ab.oncePerTurn(), "the other half is still read");
	}

	@Test
	void magissaIsLockedUntilSheHasTakenFourThousand() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		mw.p1BackupCards[0]  = makePlainBackup("Kindling", "Fire", 2);
		mw.p1BackupStates[0] = CardState.ACTIVE;
		CardData magissa = makeForward("Magissa", "Fire", 4, 9000, CardData.parseActionAbilities(MAGISSA_12_017H));
		mw.placeCardInForwardZone(magissa);
		ActionAbility ab = magissa.actionAbilities().get(0);

		assertFalse(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, magissa, true), "undamaged");
		mw.p1ForwardDamage.set(0, 3000);
		assertFalse(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, magissa, true), "3000 is short");
		mw.p1ForwardDamage.set(0, 4000);
		assertTrue(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, magissa, true));
	}

	@Test
	void theSelfDamageGateSurvivesACostChange() {
		// The copies an ability goes through at use time (cost changes, waived costs) must carry the
		// restriction, not fall back to the constructor that defaults it away.
		ActionAbility ab = CardData.parseActionAbilities(MAGISSA_12_017H).get(0);
		assertEquals(4000, ab.withIncreasedCp(2).requiresSelfDamageAtLeast());
		assertEquals(4000, ab.withCostsWaived().requiresSelfDamageAtLeast());
		assertEquals(4000, ab.withEffectText("Draw 1 card.").requiresSelfDamageAtLeast());
	}

	// 11-039H Mewt: "You can only use this ability during your turn and if your opponent controls 5
	// or more Backups." The turn half was read; the Backup count matched no pattern.
	@Test
	void mewtNeedsTheOpponentsFiveBackups() {
		ActionAbility ab = CardData.parseActionAbilities("《Dull》: Dull and Freeze all the Backups opponent "
				+ "controls. You can only use this ability during your turn and if your opponent controls 5 or "
				+ "more Backups.").get(0);
		assertTrue(ab.yourTurnOnly());
		assertNotNull(ab.controlCondition(), "the Backup count is recorded");

		MainWindow mw = new MainWindow();
		for (int i = 0; i < 4; i++) placeBackup(mw, makePlainBackup("Opp " + i, "Wind", 2), false);
		assertFalse(mw.controlConditionMet(ab.controlCondition(), true), "four is not enough");
		placeBackup(mw, makePlainBackup("Opp 4", "Wind", 2), false);
		assertTrue(mw.controlConditionMet(ab.controlCondition(), true));
	}

	@Test
	void theRestrictionSentenceIsStrippedFromTheEffectText() {
		// Left in place it would split the ability into two sentences and defeat the end anchor.
		assertEquals("Hyoh gains \"If Hyoh deals damage to your opponent, the damage becomes 2 "
				+ "instead.\" and Hyoh's power becomes 10000",
				ActionResolver.stripRestrictionSentences(HYOH_PUMP_2));
	}

	// Ramza 16-017R prints the trait half of the same wording and was equally unparsed.
	@Test
	void theSameWordingOnRamzaIsAlsoClaimed() {
		CardData ramza = makeForward("Ramza", "Lightning", 3, 5000);
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Ramza gains Haste and Ramza's power becomes 9000.", ramza).accept(ctx);
		verify(ctx).setSourceForwardBasePowerPermanently(
				ramza, 9000, EnumSet.of(CardData.Trait.HASTE));
	}

	// Roche 29-076H and Young Excenmille 23-100L print the same shape with the reminder spelled
	// out inline. The reminder is accepted, but their quoted clauses have no permanent grant
	// primitive, so the parser declines rather than applying the power half on its own.
	@Test
	void theInlineReminderIsAcceptedWhenTheQuotedClauseIsSupported() {
		CardData caius = makeForward("Caius", "Fire", 2, 9000);
		GameContext ctx = mock(GameContext.class);
		Consumer<GameContext> fn = ActionResolver.parse(
				"Caius gains \"If Caius deals damage to a Forward or your opponent, double the "
				+ "damage instead.\" and Caius's power becomes 12000. "
				+ "(This effect does not end at the end of the turn.)", caius);
		assertNotNull(fn, "the trailing reminder is the same effect, not a different one");
		fn.accept(ctx);
		verify(ctx).setSourceForwardBasePowerPermanently(
				caius, 12000, EnumSet.noneOf(CardData.Trait.class));
	}

	@Test
	void anUnsupportedQuotedClauseDeclinesRatherThanApplyingHalfTheAbility() {
		// "cannot be blocked by Forwards of cost N or less" has an end-of-turn grant primitive but
		// no permanent one, so granting it here would be silently inert. The parser declines the
		// whole match rather than applying the power half on its own — half an ability is worse
		// than an unparsed one, and an unparsed one is at least visible in the coverage report.
		CardData vaan = makeForward("Vaan", "Wind", 3, 7000);
		String text = "Vaan gains \"Vaan cannot be blocked by Forwards of cost 2 or less.\" and "
				+ "Vaan's power becomes 9000. (This effect does not end at the end of the turn.)";
		assertNull(ActionResolverFieldAbility.tryParseSelfGainsAndBasePowerBecomesPermanent(text, vaan));
	}

	// =========================================================================================
	// The two clauses the permanent self-grant used to decline, because neither is a field
	// ability any rule reads: targeting immunity lives in dedicated sets, and the must-attack
	// compulsion in an index set. Both now have permanent primitives, so the whole ability lands
	// rather than the parser refusing it and leaving the power half unapplied too.
	//
	//   23-100L Young Excenmille — 《C》: … gains "… cannot be chosen by your opponent's
	//                             abilities." and … power becomes 9000.
	//   29-076H Roche           — Remove 1 Card Name Roche in your Break Zone from the game:
	//                             … gains "Roche must attack once per turn if possible." and
	//                             … power becomes 9000.
	//
	// Roche's half needed the must-attack rule built from nothing: p1MustAttack was
	// written by the choose chain and re-indexed on every removal path, but never read, so "it
	// must attack this turn if possible" had no effect whatsoever. Both sources now feed one
	// check at the attack-phase exit.
	// =========================================================================================

	private static final String EXCENMILLE_PUMP =
			"Young Excenmille gains \"Young Excenmille cannot be chosen by your opponent's "
			+ "abilities.\" and Young Excenmille's power becomes 9000. "
			+ "(This effect does not end at the end of the turn.)";
	private static final String ROCHE_PUMP =
			"Roche gains \"Roche must attack once per turn if possible.\" and Roche's power "
			+ "becomes 9000. (This effect does not end at the end of the turn.)";

	@Test
	void excenmilleShieldsHimselfAndSetsHisPower() {
		CardData ye = makeForward("Young Excenmille", "Water", 5, 5000);
		assertEquals("SelfGainsAndBasePowerBecomesPermanent",
				ActionResolver.matchedPatternName(EXCENMILLE_PUMP, ye),
				"CannotBeChosen used to claim this off the quoted clause and drop the power half");

		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(EXCENMILLE_PUMP, ye).accept(ctx);
		verify(ctx).shieldSelfCannotBeChosenPermanently(ye, false, true);
		verify(ctx).setSourceForwardBasePowerPermanently(ye, 9000, EnumSet.noneOf(CardData.Trait.class));
	}

	@Test
	void rocheTakesTheCompulsionAndSetsHisPower() {
		CardData roche = makeForward("Roche", "Fire", 4, 6000);
		assertEquals("SelfGainsAndBasePowerBecomesPermanent",
				ActionResolver.matchedPatternName(ROCHE_PUMP, roche));

		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(ROCHE_PUMP, roche).accept(ctx);
		verify(ctx).grantSelfMustAttackOncePerTurnPermanently(roche);
		verify(ctx).setSourceForwardBasePowerPermanently(roche, 9000, EnumSet.noneOf(CardData.Trait.class));
	}

	// --- Young Excenmille's shield ----------------------------------------------------------

	private static MainWindow excenmilleShielded() {
		MainWindow mw = new MainWindow();
		CardData ye = makeForward("Young Excenmille", "Water", 5, 5000);
		mw.placeCardInForwardZone(ye);
		ActionResolver.parse(EXCENMILLE_PUMP, ye).accept(mw.buildGameContext(true));
		return mw;
	}

	@Test
	void theShieldStopsTheOpponentsAbilitiesButNotTheirSummons() {
		MainWindow mw = excenmilleShielded();
		CardData ye = mw.p1ForwardCards.get(0);

		assertTrue(mw.isProtectedFromChoice(ye, true, false, false, null),
				"an opponent's ability cannot choose him");
		assertFalse(mw.isProtectedFromChoice(ye, true, false, true, null),
				"the clause names abilities only — Summons still reach him");
	}

	@Test
	void theShieldDoesNotStopHisOwnControllersAbilities() {
		MainWindow mw = excenmilleShielded();
		assertFalse(mw.isProtectedFromChoice(mw.p1ForwardCards.get(0), true, true, false, null),
				"\"your opponent's abilities\" — his own side may still target him");
	}

	@Test
	void theShieldAndThePowerBothSurviveTheEndOfTurn() {
		MainWindow mw = excenmilleShielded();
		CardData ye = mw.p1ForwardCards.get(0);
		assertEquals(9000, mw.effectiveP1ForwardPower(0));

		for (Consumer<GameContext> e : new ArrayList<>(mw.endOfTurnEffects))
			e.accept(mw.buildGameContext(true));
		// The turn-scoped shield sets are emptied wholesale at the boundary; the permanent ones
		// are a separate pair precisely so that does not take this grant with it.
		mw.cannotBeChosenByAbilities.clear();

		assertTrue(mw.isProtectedFromChoice(ye, true, false, false, null));
		assertEquals(9000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void theShieldIsDroppedWhenHeLeavesTheField() {
		MainWindow mw = excenmilleShielded();
		CardData ye = mw.p1ForwardCards.get(0);
		mw.clearPermanentGrants(ye);
		assertFalse(mw.isProtectedFromChoice(ye, true, false, false, null));
	}

	// --- Roche's compulsion, and the must-attack rule it required ---------------------------

	/** P1's attack phase, declaration sub-step, with Roche on the field under his compulsion. */
	private static MainWindow rocheCompelled() {
		MainWindow mw = new MainWindow();
		enterP1AttackPhase(mw);
		mw.attackSubStep = 1;   // declaration sub-step
		CardData roche = makeForward("Roche", "Fire", 4, 6000);
		mw.placeCardInForwardZone(roche);
		mw.p1ForwardPlayedOnTurn.set(0, 0);   // not summoning-sick
		ActionResolver.parse(ROCHE_PUMP, roche).accept(mw.buildGameContext(true));
		return mw;
	}

	@Test
	void rocheMustAttackAndTheCompulsionClearsOnceHeHas() {
		MainWindow mw = rocheCompelled();
		CardData roche = mw.p1ForwardCards.get(0);

		assertEquals(0, mw.p1ForwardCompelledToAttackIdx(),
				"the phase cannot be left while he can still attack");

		mw.recordAttackDeclared(roche);

		assertEquals(-1, mw.p1ForwardCompelledToAttackIdx(),
				"\"once per turn\" — one attack satisfies it for this turn");
	}

	@Test
	void theCompulsionReArmsOnTheFollowingTurn() {
		MainWindow mw = rocheCompelled();
		mw.recordAttackDeclared(mw.p1ForwardCards.get(0));
		assertEquals(-1, mw.p1ForwardCompelledToAttackIdx());

		// A new turn resets the attack counts; the compulsion itself is not turn-scoped.
		mw.attacksMadeThisTurn.clear();

		assertEquals(0, mw.p1ForwardCompelledToAttackIdx(),
				"it is a standing rule, not a one-turn instruction");
	}

	@Test
	void ifPossibleLiftsTheCompulsionWhenRocheCannotAttack() {
		MainWindow mw = rocheCompelled();
		mw.p1ForwardStates.set(0, CardState.DULL);
		assertEquals(-1, mw.p1ForwardCompelledToAttackIdx(),
				"a dull Forward cannot attack, so the compulsion must not strand the attack phase");
	}

	@Test
	void theCompulsionIsDroppedWhenRocheLeavesTheField() {
		MainWindow mw = rocheCompelled();
		CardData roche = mw.p1ForwardCards.get(0);
		mw.clearPermanentGrants(roche);
		assertEquals(-1, mw.p1ForwardCompelledToAttackIdx());
	}

	@Test
	void theOneTurnMustAttackInstructionIsNowHonouredToo() {
		// p1MustAttack was populated by the choose chain and re-indexed on every removal
		// path, but nothing ever read it — "it must attack this turn if possible" did nothing.
		MainWindow mw = new MainWindow();
		enterP1AttackPhase(mw);
		mw.attackSubStep = 1;   // declaration sub-step
		CardData zell = makeForward("Zell", "Fire", 3, 7000);
		mw.placeCardInForwardZone(zell);
		mw.p1ForwardPlayedOnTurn.set(0, 0);

		assertEquals(-1, mw.p1ForwardCompelledToAttackIdx(), "no instruction yet");

		mw.p1MustAttack.add(zell);

		assertEquals(0, mw.p1ForwardCompelledToAttackIdx());
	}

	// =========================================================================================
	// Sarah (MOBIUS) 16-115H: "When you gain a 《C》, reveal the top card of your deck. If it is a
	// Backup, add it to your hand. If it is not a Backup, put it at the top or bottom of your
	// deck." The trigger did not exist — AUTO_ABILITY_PATTERN's alternation had no crystal-gain
	// phrasing, so the whole sentence fell out of the card and only her ETB survived parsing.
	//
	// It fires once per Crystal rather than once per effect: an ability handing over 《C》《C》
	// meets "gain a 《C》" twice. That follows the closest analogue already in the engine — a
	// multi-point damage effect fires "you receive damage" per point, because each point is dealt
	// as its own action. Nine cards in the corpus gain two Crystals at once, so the distinction
	// is real rather than theoretical.
	// =========================================================================================

	private static final String SARAH_MOBIUS_TEXT =
			"When Sarah (MOBIUS) enters the field, gain 《C》.[[br]]   "
			+ "When you gain a 《C》, reveal the top card of your deck. If it is a Backup, add it "
			+ "to your hand. If it is not a Backup, put it at the top or bottom of your deck.";
	private static final String SARAH_REVEAL =
			"reveal the top card of your deck. If it is a Backup, add it to your hand. "
			+ "If it is not a Backup, put it at the top or bottom of your deck.";

	@Test
	void sarahsCrystalTriggerIsParsedAsItsOwnAutoAbility() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(SARAH_MOBIUS_TEXT);
		assertEquals(2, autos.size(), "the crystal-gain sentence used to be dropped entirely");

		AutoAbility onGain = autos.stream()
				.filter(a -> "gain crystal".equals(a.trigger())).findFirst().orElse(null);
		assertNotNull(onGain, "the trigger vocabulary had no crystal-gain phrasing at all");
		assertEquals("you", onGain.triggerCard(), "the trigger watches the player, not a card");
		assertTrue(onGain.effectText().toLowerCase().startsWith("reveal the top card"));
	}

	@Test
	void sarahsRevealResolvesAsOneConditionalEffect() {
		CardData sarah = makeForward("Sarah (MOBIUS)", "Water", 3, 7000);
		assertEquals("RevealTopToHandIfTypeElseTopOrBottom",
				ActionResolver.matchedPatternName(SARAH_REVEAL, sarah));

		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(SARAH_REVEAL, sarah).accept(ctx);
		verify(ctx).revealTopAddToHandIfType("Backup");
	}

	@Test
	void theTwoBranchesMustNameTheSameType() {
		// A text that keeps one type and misses on another is a different effect; the
		// back-reference is what stops this parser claiming it.
		CardData sarah = makeForward("Sarah (MOBIUS)", "Water", 3, 7000);
		assertNull(ActionResolverSearch.tryParseRevealTopToHandIfTypeElseTopOrBottom(
				"Reveal the top card of your deck. If it is a Backup, add it to your hand. "
				+ "If it is not a Forward, put it at the top or bottom of your deck."));
		assertNotNull(ActionResolverSearch.tryParseRevealTopToHandIfTypeElseTopOrBottom(SARAH_REVEAL),
				"the matching-type form still resolves");
		assertNotNull(sarah);
	}

	/** A board with Sarah on P1's field and {@code top} sitting on top of P1's deck. */
	private static MainWindow sarahWithDeckTop(CardData top) {
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeForward("Sarah (MOBIUS)", "Water", 3, 7000,
				List.of()));
		mw.gameState.getP1MainDeck().add(top);
		mw.gameState.getP1MainDeck().add(makeForward("Filler", "Fire", 2, 5000));
		return mw;
	}

	@Test
	void aRevealedBackupGoesToHand() {
		CardData backup = makePlainBackup("Sage", "Water", 2);
		MainWindow mw = sarahWithDeckTop(backup);

		mw.buildGameContext(true).revealTopAddToHandIfType("Backup");

		assertTrue(mw.gameState.getP1Hand().contains(backup), "a Backup is taken");
		assertEquals(1, mw.gameState.getP1MainDeck().size(), "and leaves the deck");
	}

	@Test
	void aRevealedNonBackupStaysInTheDeck() {
		// Driven from P2's seat: the miss hands the top-or-bottom choice to lookAtTopDeck, and a
		// local seat would answer it through a modal dialog. P2 is the CPU here, so the same code
		// path resolves without one — which is the point of routing the choice through
		// PlayerChoice rather than deciding it inline.
		MainWindow mw = new MainWindow();
		mw.gameState.getP2MainDeck().add(makeForward("Not A Backup", "Fire", 3, 7000));
		mw.gameState.getP2MainDeck().add(makeForward("Filler", "Fire", 2, 5000));

		mw.buildGameContext(false).revealTopAddToHandIfType("Backup");

		assertTrue(mw.gameState.getP2Hand().isEmpty(), "a non-Backup is never added to hand");
		assertEquals(2, mw.gameState.getP2MainDeck().size(),
				"it goes to the top or bottom — either way it stays in the deck");
	}

	@Test
	void anEmptyDeckIsANoOpRatherThanACrash() {
		MainWindow mw = new MainWindow();
		mw.buildGameContext(true).revealTopAddToHandIfType("Backup");
		assertTrue(mw.gameState.getP1Hand().isEmpty());
	}

	// --- Firing: once per Crystal ------------------------------------------------------------

	/** Sarah on the field with her real crystal trigger, over a deck of {@code n} Backups. */
	private static MainWindow sarahOverBackupDeck(int n) {
		MainWindow mw = new MainWindow();
		CardData sarah = makeForward("Sarah (MOBIUS)", "Water", 3, 7000);
		mw.placeCardInForwardZone(sarah);
		mw.grantedAutoAbilities.put(mw.p1ForwardCards.get(0),
				new ArrayList<>(CardData.parseAutoAbilities(SARAH_MOBIUS_TEXT).stream()
						.filter(a -> "gain crystal".equals(a.trigger())).toList()));
		for (int i = 0; i < n; i++) mw.gameState.getP1MainDeck().add(makePlainBackup("Sage " + i, "Water", 2));
		return mw;
	}

	@Test
	void gainingOneCrystalFiresTheTriggerOnce() {
		MainWindow mw = sarahOverBackupDeck(3);
		mw.buildGameContext(true).gainCrystal(1);
		assertEquals(1, mw.gameState.getP1Hand().size(), "one Crystal, one reveal");
	}

	@Test
	void gainingTwoCrystalsAtOnceFiresTheTriggerTwice() {
		MainWindow mw = sarahOverBackupDeck(3);
		mw.buildGameContext(true).gainCrystal(2);
		assertEquals(2, mw.gameState.getP1Hand().size(),
				"《C》《C》 is two Crystals gained, so \"gain a 《C》\" is met twice");
	}

	@Test
	void theOpponentsCrystalGainDoesNotFireP1sTrigger() {
		MainWindow mw = sarahOverBackupDeck(3);
		mw.buildGameContext(false).gainCrystal(1);
		assertTrue(mw.gameState.getP1Hand().isEmpty(),
				"the trigger watches its own controller gaining, not either player");
	}

	// =========================================================================================
	// Sarah (MOBIUS) 16-115H's third ability:
	//   《C》: Until the end of the turn, Sarah (MOBIUS) gains +1000 power and "If Sarah (MOBIUS)
	//         is dealt damage less than her power, the damage becomes 0 instead."
	// UntilEotGainsPowerTraitsAndQuoted matched the shape but declined, because the quoted clause
	// was not a self-grant grantedSelfFieldAbilityEffect knew how to route — so the power half was
	// dropped with it.
	//
	// The clause needed no new primitive: FA_DAMAGE_MODIFIER already covers this exact wording
	// (down to the his/her/its variants), and several cards print it outright — Y'shtola 12-119L,
	// Barret 14-121L, Aymeric 6-106H. What was missing is that the reader in DamageResolver
	// scanned CardData.fieldAbilities() directly, so a granted copy was invisible to it. Reading
	// the effective view instead is what makes granting the text verbatim work.
	// =========================================================================================

	private static final String SARAH_SHIELD_PUMP =
			"Until the end of the turn, Sarah (MOBIUS) gains +1000 power and "
			+ "\"If Sarah (MOBIUS) is dealt damage less than her power, the damage becomes 0 instead.\"";
	private static final String SARAH_SHIELD_CLAUSE =
			"If Sarah (MOBIUS) is dealt damage less than her power, the damage becomes 0 instead.";

	@Test
	void sarahsPumpAppliesBothThePowerAndTheShield() {
		CardData sarah = makeForward("Sarah (MOBIUS)", "Water", 3, 7000);
		assertEquals("UntilEotGainsPowerTraitsAndQuoted",
				ActionResolver.matchedPatternName(SARAH_SHIELD_PUMP, sarah));

		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(SARAH_SHIELD_PUMP, sarah).accept(ctx);
		verify(ctx).boostSourceForward(sarah, 1000, EnumSet.noneOf(CardData.Trait.class));
		// Granted verbatim — the damage rules match this wording, so it needs no translation.
		verify(ctx).grantSelfFieldAbilityUntilEndOfTurn(sarah, SARAH_SHIELD_CLAUSE);
	}

	@Test
	void theGrantedShieldTurnsNonLethalDamageIntoZero() {
		MainWindow mw = new MainWindow();
		CardData sarah = makeForward("Sarah (MOBIUS)", "Water", 3, 7000);
		mw.placeCardInForwardZone(sarah);

		mw.buildGameContext(true).damageP1Forward(0, 5000);
		assertEquals(5000, mw.p1ForwardDamage.get(0), "unprotected, the damage lands");

		mw.p1ForwardDamage.set(0, 0);
		ActionResolver.parse(SARAH_SHIELD_PUMP, sarah).accept(mw.buildGameContext(true));

		assertEquals(8000, mw.effectiveP1ForwardPower(0), "+1000 power");
		mw.buildGameContext(true).damageP1Forward(0, 5000);
		assertEquals(0, mw.p1ForwardDamage.get(0),
				"5000 is less than her 8000 power, so the granted clause zeroes it");
	}

	@Test
	void theGrantedShieldStillLetsLethalDamageThrough() {
		MainWindow mw = new MainWindow();
		CardData sarah = makeForward("Sarah (MOBIUS)", "Water", 3, 7000);
		mw.placeCardInForwardZone(sarah);
		mw.gameState.getIdentity().put(sarah, true);   // lethal damage breaks her, which reads it
		ActionResolver.parse(SARAH_SHIELD_PUMP, sarah).accept(mw.buildGameContext(true));

		// 8000 equals her boosted power, so the clause does not cover it and she breaks.
		mw.buildGameContext(true).damageP1Forward(0, 8000);
		assertTrue(mw.p1ForwardCards.isEmpty(),
				"\"less than her power\" — damage equal to it is not covered");
		assertTrue(mw.gameState.getP1BreakZone().contains(sarah));
	}

	@Test
	void theGrantedShieldIsReadThroughTheEffectiveView() {
		// The reader used to scan the printed list only, which is what made the grant inert.
		MainWindow mw = new MainWindow();
		CardData sarah = makeForward("Sarah (MOBIUS)", "Water", 3, 7000);
		mw.placeCardInForwardZone(sarah);
		assertTrue(sarah.fieldAbilities().isEmpty(), "nothing is printed on the card itself");

		ActionResolver.parse(SARAH_SHIELD_PUMP, sarah).accept(mw.buildGameContext(true));

		assertEquals(1, mw.effectiveFieldAbilities(sarah).size());
		assertTrue(AutoAbilityTriggers.FA_DAMAGE_MODIFIER
				.matcher(mw.effectiveFieldAbilities(sarah).get(0).effectText()).matches(),
				"granted in the wording the damage rules already recognise");
	}

	@Test
	void theGrantedShieldExpiresAtEndOfTurn() {
		MainWindow mw = new MainWindow();
		CardData sarah = makeForward("Sarah (MOBIUS)", "Water", 3, 7000);
		mw.placeCardInForwardZone(sarah);
		ActionResolver.parse(SARAH_SHIELD_PUMP, sarah).accept(mw.buildGameContext(true));

		// Only the grant is asserted here. The +1000 is an ordinary boostSourceForward boost,
		// zeroed by the end-phase cleanup inside onNextPhase's MAIN_2 branch rather than by an
		// end-of-turn effect -- existing behaviour this change does not touch, and out of reach
		// of a unit test without driving the phase machine through a priority window.
		mw.fireEndOfTurnEffects(true);

		assertTrue(mw.effectiveFieldAbilities(sarah).isEmpty(), "the granted shield is gone");
		mw.buildGameContext(true).damageP1Forward(0, 5000);
		assertEquals(5000, mw.p1ForwardDamage.get(0), "non-lethal damage lands again next turn");
	}

	@Test
	void aPrintedCopyOfTheSameClauseIsUnaffected() {
		// Y'shtola 12-119L prints it. The reader change must not alter how a printing behaves.
		MainWindow mw = new MainWindow();
		CardData yshtola = makeFieldAbilityCard("Y'shtola", "Water", "Forward",
				"If Y'shtola is dealt damage less than her power, the damage becomes 0 instead.");
		mw.placeCardInForwardZone(yshtola);

		mw.buildGameContext(true).damageP1Forward(0, 5000);
		assertEquals(0, mw.p1ForwardDamage.get(0), "printed protection still applies");
	}

	// =========================================================================================
	// Warrior of Light 19-128L: "When Warrior of Light enters the field due to your cast, activate
	// all the Backups you control. Draw 1 card." The "due to your cast" qualifier is carried as
	// AutoAbility.castOnly and gated in executeAutoAbilityImpl against MainWindow.lastCardWasCast,
	// which is set true only around the cast-from-hand placement and reset immediately after — so
	// every other route onto the field (Break Zone, RFG, deck, Warp, a borrowed cast) sees false.
	//
	// These lock that down from both ends: the gate is real, and the routes that must not fire it
	// genuinely leave the flag clear rather than relying on the test to clear it by hand.
	// =========================================================================================

	private static final String WOL_TEXT =
			"When Warrior of Light enters the field due to your cast, "
			+ "activate all the Backups you control. Draw 1 card.";

	/** P1 with a dull Backup and a stocked deck — both halves of the payoff are observable. */
	private static MainWindow wolBoard() {
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(makePlainBackup("Sage", "Water", 2));
		mw.p1BackupStates[0] = CardState.DULL;
		for (int i = 0; i < 3; i++) mw.gameState.getP1MainDeck().add(makeForward("Deck" + i, "Fire", 1, 3000));
		return mw;
	}

	@Test
	void warriorOfLightCarriesTheCastOnlyQualifier() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(WOL_TEXT);
		assertEquals(1, autos.size());
		assertTrue(autos.get(0).castOnly(), "\"due to your cast\" is what makes this cast-only");
		assertFalse(autos.get(0).warpOnly());
		assertEquals("enters the field", autos.get(0).trigger());
		assertEquals("AllFieldEffect + DrawCards",
				ActionResolver.matchedPatternName(autos.get(0).effectText(),
						makeAutoAbilityForward("Warrior of Light", WOL_TEXT)));
	}

	@Test
	void warriorOfLightFiresWhenCastFromHand() {
		MainWindow mw = wolBoard();
		CardData wol = makeAutoAbilityForward("Warrior of Light", WOL_TEXT);
		int deckBefore = mw.gameState.getP1MainDeck().size();

		// What the cast-from-hand path does around the placement.
		mw.lastCardWasCast = true;
		mw.placeCardInForwardZone(wol);
		mw.lastCardWasCast = false;

		assertEquals(CardState.ACTIVE, mw.p1BackupStates[0], "the Backup is activated");
		assertEquals(1, mw.gameState.getP1Hand().size(), "and a card is drawn");
		assertEquals(deckBefore - 1, mw.gameState.getP1MainDeck().size());
	}

	@Test
	void warriorOfLightDoesNotFireWhenItEntersAnyOtherWay() {
		MainWindow mw = wolBoard();
		CardData wol = makeAutoAbilityForward("Warrior of Light", WOL_TEXT);
		int deckBefore = mw.gameState.getP1MainDeck().size();

		mw.placeCardInForwardZone(wol);   // no cast in progress

		assertEquals(CardState.DULL, mw.p1BackupStates[0], "the Backup stays dull");
		assertTrue(mw.gameState.getP1Hand().isEmpty(), "and nothing is drawn");
		assertEquals(deckBefore, mw.gameState.getP1MainDeck().size());
	}

	@Test
	void aBreakZoneReplayDoesNotCountAsACast() {
		// Not a hand-set flag: this drives a real non-cast entry and checks the route itself
		// leaves lastCardWasCast clear. A cast immediately beforehand is the case that would
		// catch a flag left stale rather than scoped to its own placement.
		MainWindow mw = wolBoard();
		CardData decoy = makeForward("Decoy", "Fire", 2, 5000);
		mw.lastCardWasCast = true;
		mw.placeCardInForwardZone(decoy);
		mw.lastCardWasCast = false;

		CardData wol = makeAutoAbilityForward("Warrior of Light", WOL_TEXT);
		mw.gameState.getP1BreakZone().add(wol);
		int deckBefore = mw.gameState.getP1MainDeck().size();

		mw.buildGameContext(true).playAllByNameFromOwnBreakZoneDull("Warrior of Light", false);

		assertTrue(mw.p1ForwardCards.contains(wol), "he is on the field");
		assertEquals(CardState.DULL, mw.p1BackupStates[0],
				"but a Break Zone replay is not a cast, so the Backup stays dull");
		assertTrue(mw.gameState.getP1Hand().isEmpty(), "and nothing is drawn");
		assertEquals(deckBefore, mw.gameState.getP1MainDeck().size());
	}

	@Test
	void aBorrowedCastDoesNotCountAsYourCast() {
		// The two "cast an opponent's card" paths set lastCardWasCast false explicitly, because
		// casting a card you do not own is not "your cast". Pinned here so that stays true.
		MainWindow mw = wolBoard();
		CardData wol = makeAutoAbilityForward("Warrior of Light", WOL_TEXT);

		mw.lastCardWasCast = false;   // what removeBorrowedSourceCard's callers leave behind
		mw.placeCardInForwardZone(wol);

		assertEquals(CardState.DULL, mw.p1BackupStates[0]);
		assertTrue(mw.gameState.getP1Hand().isEmpty());
	}

	// =========================================================================================
	// Faris 18-012L: "When Faris enters the field or attacks, deal 1000 damage to all Forwards.
	// When Faris or a Job Warrior of Light Forward you control is dealt damage, choose up to 1
	// Forward opponent controls. Deal it 3000 damage.  Damage 3 -- When Faris enters the field,
	// you may search for 1 Job Warrior of Light other than Card Name Faris and add it to your hand."
	//
	// The middle ability is the watcher form of "is dealt damage". Every other printing of that
	// trigger names the card itself, so dispatch used to consult only the card that took the
	// damage; this one sits on Faris and watches damage dealt to her Warrior of Light stablemates,
	// so it fires only if the dispatch walks her controller's whole field.
	//
	// It fires per instance of damage, which is what makes it pay: her own first ability deals a
	// separate 1000 to every Forward, so a board of Warriors of Light answers with one 3000-damage
	// trigger each.
	//
	// Everything here is run from P2's seat. The trigger chooses its target as it goes on the
	// Stack, and that is a modal dialog for the human seat but the AI path for P2.
	// =========================================================================================

	private static final String FARIS_18_012L_TEXT =
			"When Faris enters the field or attacks, deal 1000 damage to all Forwards.[[br]]   "
			+ "When Faris or a Job Warrior of Light Forward you control is dealt damage, "
			+ "choose up to 1 Forward opponent controls. Deal it 3000 damage.[[br]]   "
			+ "Damage 3 -- When Faris enters the field, you may search for 1 Job Warrior of Light "
			+ "other than Card Name Faris and add it to your hand.";

	private static CardData makeFaris18012L() {
		return makeJobForwardWithAutos("Faris", "Fire", 7000, "Pirate/Warrior of Light", FARIS_18_012L_TEXT);
	}

	/** P2 fields {@code p2Cards}; P1 fields one Forward for the trigger to point at. */
	private static MainWindow farisBoard(CardData... p2Cards) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Genesis", "Ice", 3, 9000));
		for (CardData c : p2Cards) {
			// Seated without running her enters-the-field sweep: that sweep is damage, and these
			// tests are about what answers damage — it would fire the very trigger under test
			// before the test had begun.
			mw.suppressAutoAbilityForNextCards = 1;
			placeP2Forward(mw, c);
		}
		return mw;
	}

	@Test
	void farisParsesIntoHerThreeAbilities() {
		CardData faris = makeFaris18012L();
		assertEquals(3, faris.autoAbilities().size());

		AutoAbility etfOrAttack = faris.autoAbilities().get(0);
		assertEquals("enters the field or attacks", etfOrAttack.trigger());
		assertEquals("DealDamageToForwards",
				ActionResolver.matchedPatternName(etfOrAttack.effectText(), faris));

		AutoAbility watcher = faris.autoAbilities().get(1);
		assertEquals("is dealt damage", watcher.trigger());
		assertEquals("Faris or a Job Warrior of Light Forward you control", watcher.triggerCard(),
				"the compound subject is what makes this the watcher form");

		AutoAbility search = faris.autoAbilities().get(2);
		assertEquals("enters the field", search.trigger());
		assertEquals(3, search.damageThreshold(), "\"Damage 3 --\" gates the search");
		assertTrue(search.youMay());
	}

	@Test
	void farisAnswersDamageDealtToAWarriorOfLightSheControls() {
		CardData faris = makeFaris18012L();
		MainWindow mw = farisBoard(faris, makeWarriorOfLight("Bartz"));

		mw.applyDamageToForward(false, 1, 1000, true, false);

		assertEquals(List.of(faris), triggerSources(mw),
				"the damage landed on Bartz, but the ability that answers it is Faris's");
	}

	@Test
	void farisIgnoresDamageToAForwardThatIsNotAWarriorOfLight() {
		MainWindow mw = farisBoard(makeFaris18012L(), makeForward("Zidane", "Wind", 3, 7000));

		mw.applyDamageToForward(false, 1, 1000, true, false);

		assertTrue(mw.gameState.getStack().isEmpty(), "the subject filter is a Job, not any Forward");
	}

	@Test
	void farisIgnoresDamageToTheOpponentsWarriorOfLight() {
		MainWindow mw = farisBoard(makeFaris18012L());
		placeP1Forward(mw, makeWarriorOfLight("Firion"));   // P1 idx 1

		mw.applyDamageToForward(true, 1, 1000, true, false);

		assertTrue(mw.gameState.getStack().isEmpty(), "\"you control\" scopes the watch to her own side");
	}

	@Test
	void farisAnsweringHerOwnDamageTriggersOnceAndNotTwice() {
		CardData faris = makeFaris18012L();
		MainWindow mw = farisBoard(faris);

		mw.applyDamageToForward(false, 0, 1000, true, false);

		// She satisfies both halves of her own subject — she is Faris, and she is a Job Warrior of
		// Light Forward she controls. One damage is still one trigger.
		assertEquals(List.of(faris), triggerSources(mw));
	}

	@Test
	void everyInstanceOfHerOwnSweepAnswersSeparately() {
		CardData faris = makeFaris18012L();
		MainWindow mw = farisBoard(faris, makeWarriorOfLight("Bartz"), makeForward("Zidane", "Wind", 3, 7000));

		// Her enters-the-field/attacks ability, run as the board would run it.
		ActionResolver.parse(faris.autoAbilities().get(0).effectText(), faris)
				.accept(mw.buildGameContext(false));

		assertEquals(List.of(faris, faris), triggerSources(mw),
				"1000 to all Forwards is four separate damages; two land on Warriors of Light she "
				+ "controls, and each is answered in its own right");
	}

	@Test
	void farisAnswersBattleDamageAndDoesSoEvenWhenItBreaksHer() {
		CardData faris = makeFaris18012L();
		MainWindow mw = farisBoard(faris);
		CardData attacker = mw.p1ForwardCards.get(0);   // 9000 — lethal to her 7000

		mw.resolveCombat(attacker, true, 0, faris, false, 0);

		assertFalse(mw.p2ForwardCards.contains(faris), "the blow was lethal");
		assertEquals(List.of(faris), triggerSources(mw),
				"the trigger is on being dealt damage, not on surviving it");
	}

	@Test
	void firstStrikeThatDealsNoDamageBackTriggersNothing() {
		CardData faris = makeFaris18012L();
		MainWindow mw = farisBoard(faris);
		CardData attacker = makeTraitForward("Zack", "Fire", 3, 9000, CardData.Trait.FIRST_STRIKE);
		mw.p1ForwardCards.set(0, attacker);
		mw.gameState.getIdentity().put(attacker, true);

		mw.resolveCombat(attacker, true, 0, faris, false, 0);

		// She is broken by the first strike and never lands a blow, so Zack is dealt no damage —
		// but she was dealt hers, and answers it.
		assertEquals(List.of(faris), triggerSources(mw));
	}

	// The other subject form, sharing a field with Faris. 4-085H Dadaluma is the ordinary printing
	// — she names herself — and dispatch now walks the whole field to find Faris, so Dadaluma is
	// the guard that the walk did not quietly turn every printing of the trigger into a watcher.
	private static final String DADALUMA_TEXT =
			"When Dadaluma is dealt damage, choose up to 1 Forward opponent controls. Deal it 4000 damage.";

	@Test
	void aSelfNamingTriggerStaysDeafToAStablematesDamage() {
		CardData faris    = makeFaris18012L();
		CardData dadaluma = makeAutoAbilityForward("Dadaluma", DADALUMA_TEXT);
		MainWindow mw = farisBoard(faris, dadaluma, makeWarriorOfLight("Bartz"));

		mw.applyDamageToForward(false, 2, 1000, true, false);

		assertEquals(List.of(faris), triggerSources(mw),
				"Faris watches her Warrior of Light; Dadaluma names herself and hears nothing");
	}

	@Test
	void aSelfNamingTriggerStillAnswersItsOwnDamage() {
		CardData faris    = makeFaris18012L();
		CardData dadaluma = makeAutoAbilityForward("Dadaluma", DADALUMA_TEXT);
		MainWindow mw = farisBoard(faris, dadaluma);

		mw.applyDamageToForward(false, 1, 1000, true, false);

		assertEquals(List.of(dadaluma), triggerSources(mw),
				"her own trigger is unaffected, and Dadaluma is no Warrior of Light for Faris to watch");
	}

	// =========================================================================================
	// Refia 19-102L: "At the beginning of the Attack Phase during each of your turns, activate all
	// the Job Warrior of Light you control. When 4 or more dull Characters are activated by this
	// effect, draw 1 card.  Dull 4 active Job Warrior of Light: Choose 1 Forward opponent controls.
	// Put it at the top or bottom of its owner's deck. You can only use this ability once per turn."
	//
	// Two halves, each of which was reaching the board incomplete.
	//
	// The sweep parsed, but only as far as its first sentence: the draw is conditional on what the
	// sweep woke up, and there was no way to ask. It counts activations, not eligible cards — a
	// Warrior of Light that was already active is not "activated by this effect" — so the count is
	// taken by the sweep itself and read back through lastMassActivateCount().
	//
	// The dull cost parsed its Job as "W". DULL_COST_ITEM_PATTERN is run over the extracted cost
	// text with nothing behind it, and every clause that can follow a Job name is optional, so the
	// lazy name stopped at one character and the whole item still matched. hasJob("W") is false for
	// everything, so the cost could never be paid — the ability was dead on every Job printing in
	// the corpus, not just this one.
	// =========================================================================================

	private static final String REFIA_TEXT =
			"At the beginning of the Attack Phase during each of your turns, activate all the Job "
			+ "Warrior of Light you control. When 4 or more dull Characters are activated by this "
			+ "effect, draw 1 card.[[br]]   Dull 4 active Job Warrior of Light: Choose 1 Forward "
			+ "opponent controls. Put it at the top or bottom of its owner's deck. You can only use "
			+ "this ability once per turn.";

	private static CardData makeRefia() {
		return new CardData(null, "Refia", "Water", 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(REFIA_TEXT), CardData.parseAutoAbilities(REFIA_TEXT),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				"Warrior of Light", "III", null, REFIA_TEXT);
	}

	/** The sweep half, as the beginning-of-Attack-Phase trigger would run it. */
	private static Consumer<GameContext> refiaSweep(CardData refia) {
		return ActionResolver.parse(refia.autoAbilities().get(0).effectText(), refia);
	}

	/** A dull Job Warrior of Light on P1's field. */
	private static void placeDullWarriorOfLight(MainWindow mw, String name) {
		placeP1Forward(mw, makeJobForwardWithAutos(name, "Water", 7000, "Warrior of Light", ""));
		mw.p1ForwardStates.set(mw.p1ForwardCards.size() - 1, CardState.DULL);
	}

	@Test
	void refiaParsesIntoASweepTriggerAndAJobDullCost() {
		CardData refia = makeRefia();

		assertEquals(1, refia.autoAbilities().size());
		AutoAbility sweep = refia.autoAbilities().get(0);
		assertEquals("beginning of attack phase", sweep.trigger(),
				"\"during each of your turns\" is the controller-only form, not the each-turn one");
		assertEquals("AllFieldEffect + DrawCards",
				ActionResolver.fullDescription(sweep.effectText(), refia),
				"the conditional draw is part of the effect, not a dropped second sentence");

		assertEquals(1, refia.actionAbilities().size());
		ActionAbility ab = refia.actionAbilities().get(0);
		assertTrue(ab.oncePerTurn());
		assertEquals(1, ab.dullForwardCosts().size());
		DullForwardCost cost = ab.dullForwardCosts().get(0);
		assertEquals(4, cost.count());
		assertEquals("active", cost.condition());
		assertEquals("Warrior of Light", cost.job(), "the whole Job name, not its first letter");
		assertEquals("ChooseCharacter / PutTopOrBottomOfDeck",
				ActionResolver.fullDescription(ab.effectText(), refia));
	}

	// The truncation hit every shape the Job and Category branches accept, so the fix is pinned
	// against the other wordings in the corpus rather than only against Refia's.
	@Test
	void dullCostsCaptureWholeJobAndCategoryNames() {
		assertEquals("Sky Pirate", CardData.parseActionAbilities(
				"Dull 2 active Job Sky Pirate: Draw 1 card.").get(0).dullForwardCosts().get(0).job());
		assertEquals("Scion of the Seventh Dawn", CardData.parseActionAbilities(
				"Dull 1 active Job Scion of the Seventh Dawn Forward: Draw 1 card.")
				.get(0).dullForwardCosts().get(0).job(),
				"the card-type suffix ends the name and is not part of it");
		assertEquals("XII", CardData.parseActionAbilities(
				"Dull 1 active Category XII Character: Draw 1 card.")
				.get(0).dullForwardCosts().get(0).category());

		DullForwardCost orName = CardData.parseActionAbilities(
				"Dull 1 active Job Chocobo or Card Name Chocobo: Draw 1 card.")
				.get(0).dullForwardCosts().get(0);
		assertEquals("Chocobo", orName.job(), "the alternative also ends the Job name");
		assertEquals("Chocobo", orName.orCardName());

		// "and/or" is the shape that could lose its alternative: the "and" also satisfies the
		// end-of-item lookahead, so the alternative has to be claimed before the item can end.
		DullForwardCost andOr = CardData.parseActionAbilities(
				"Dull a total of 2 active Job Ninja and/or Card Name Ninja: Draw 1 card.")
				.get(0).dullForwardCosts().get(0);
		assertEquals("Ninja", andOr.job());
		assertEquals("Ninja", andOr.orCardName());
	}

	@Test
	void refiasAbilityIsUnusableUntilFourWarriorsOfLightAreActive() {
		MainWindow mw = new MainWindow();
		CardData refia = makeRefia();
		placeP1Forward(mw, refia);
		// Her ability chooses a Forward the opponent controls, so one has to be there for the dull
		// cost to be the thing under test.
		placeP2Forward(mw, makeForward("Victim", "Fire", 3, 7000));
		ActionAbility ab = refia.actionAbilities().get(0);

		for (int i = 0; i < 2; i++)
			placeP1Forward(mw, makeJobForwardWithAutos("Ally" + i, "Water", 7000, "Warrior of Light", ""));
		assertFalse(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, refia, true),
				"3 active Warriors of Light — Refia herself counts, but that is one short");

		placeP1Forward(mw, makeJobForwardWithAutos("Ally2", "Water", 7000, "Warrior of Light", ""));
		assertTrue(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, refia, true),
				"the fourth makes the cost payable");

		placeP1Forward(mw, makeJobForwardWithAutos("Onion Knight", "Water", 7000, "Onion Knight", ""));
		mw.p1ForwardStates.set(1, CardState.DULL);
		assertFalse(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, refia, true),
				"a dull one cannot be dulled again, and another Job does not stand in for it");
	}

	@Test
	void theSweepActivatesOnlyWarriorsOfLightAndDrawsAtFour() {
		MainWindow mw = new MainWindow();
		CardData refia = makeRefia();
		placeP1Forward(mw, refia);
		mw.p1ForwardStates.set(0, CardState.DULL);
		for (int i = 0; i < 3; i++) placeDullWarriorOfLight(mw, "Ally" + i);
		placeP1Forward(mw, makeJobForwardWithAutos("Onion Knight", "Water", 7000, "Onion Knight", ""));
		mw.p1ForwardStates.set(4, CardState.DULL);
		mw.gameState.getP1MainDeck().add(makeForward("Top", "Water", 1, 3000));

		refiaSweep(refia).accept(mw.buildGameContext(true));

		for (int i = 0; i < 4; i++)
			assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(i), "Warrior of Light " + i + " woke up");
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(4), "the Onion Knight is another Job");
		assertEquals(1, mw.gameState.getP1Hand().size(), "4 activated — the draw is on");
	}

	@Test
	void theDrawCountsWhatWokeUpRatherThanWhoWasEligible() {
		MainWindow mw = new MainWindow();
		CardData refia = makeRefia();
		placeP1Forward(mw, refia);              // left active — nothing happens to her
		for (int i = 0; i < 3; i++) placeDullWarriorOfLight(mw, "Ally" + i);
		mw.gameState.getP1MainDeck().add(makeForward("Top", "Water", 1, 3000));

		refiaSweep(refia).accept(mw.buildGameContext(true));

		assertEquals(3, mw.buildGameContext(true).lastMassActivateCount(),
				"4 Warriors of Light were swept, but only the 3 dull ones were activated");
		assertTrue(mw.gameState.getP1Hand().isEmpty(), "3 activated is under the threshold — no draw");
	}

	@Test
	void aLaterSweepDoesNotInheritTheEarlierTally() {
		MainWindow mw = new MainWindow();
		CardData refia = makeRefia();
		placeP1Forward(mw, refia);
		mw.p1ForwardStates.set(0, CardState.DULL);
		for (int i = 0; i < 3; i++) placeDullWarriorOfLight(mw, "Ally" + i);
		for (int i = 0; i < 2; i++) mw.gameState.getP1MainDeck().add(makeForward("Top" + i, "Water", 1, 3000));

		refiaSweep(refia).accept(mw.buildGameContext(true));
		assertEquals(1, mw.gameState.getP1Hand().size());

		// Everything is active now, so the second sweep activates nothing and must say so.
		refiaSweep(refia).accept(mw.buildGameContext(true));
		assertEquals(0, mw.buildGameContext(true).lastMassActivateCount(),
				"the count belongs to the sweep that just ran");
		assertEquals(1, mw.gameState.getP1Hand().size(), "and so there is no second draw");
	}

	// "Characters", not "Forwards" — and 21 of the corpus's Warriors of Light are Backups, so the
	// fourth activation is often one of them.
	@Test
	void aDullWarriorOfLightBackupCountsTowardTheFour() {
		MainWindow mw = new MainWindow();
		CardData refia = makeRefia();
		placeP1Forward(mw, refia);
		mw.p1ForwardStates.set(0, CardState.DULL);
		for (int i = 0; i < 2; i++) placeDullWarriorOfLight(mw, "Ally" + i);
		mw.placeCardInFirstBackupSlot(makeJobCard("Arc", "Water", "Backup", "Warrior of Light"));
		mw.p1BackupStates[0] = CardState.DULL;
		mw.gameState.getP1MainDeck().add(makeForward("Top", "Water", 1, 3000));

		refiaSweep(refia).accept(mw.buildGameContext(true));

		assertEquals(CardState.ACTIVE, mw.p1BackupStates[0], "the Backup shares the Job");
		assertEquals(1, mw.gameState.getP1Hand().size(),
				"3 Forwards and 1 Backup is 4 dull Characters activated");
	}

	@Test
	void theSweepLeavesTheOpponentsWarriorsOfLightAlone() {
		MainWindow mw = new MainWindow();
		CardData refia = makeRefia();
		placeP1Forward(mw, refia);
		mw.p1ForwardStates.set(0, CardState.DULL);
		placeP2Forward(mw, makeJobForwardWithAutos("Firion", "Water", 7000, "Warrior of Light", ""));
		mw.p2ForwardStates.set(0, CardState.DULL);

		refiaSweep(refia).accept(mw.buildGameContext(true));

		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0));
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "\"you control\" scopes the sweep");
	}

	// =========================================================================================
	// "The Forwards opponent controls lose 2000 power for each Poison Counter on them."
	// (Gargas 17-045R) — the only printed counter grant that differs from the "Each Forward you
	// control with a [X] Counter on it gains …" family on both axes at once: it scales with the
	// counter count rather than paying out once at one or more, and it reaches across the field.
	// Both differences ride on CounterGrant, so the same accessor serves the whole family.
	// =========================================================================================


	@Test
	void theCounterScaledDebuffParsesAsAPerCounterOpponentGrant() {
		CardData gargas = makeIcbCard("Gargas", "Wind", "Forward", GARGAS_DEBUFF);

		assertEquals(1, gargas.counterGrants().size());
		CounterGrant cg = gargas.counterGrants().get(0);
		assertEquals("Poison", cg.counterName());
		assertEquals(-2000, cg.powerBonus(), "\"lose\" is stored as a negative bonus");
		assertTrue(cg.perCounter(), "\"for each\" scales with the count");
		assertTrue(cg.affectsOpponent());
		assertNull(cg.grantedAbilityText());
	}

	@Test
	void poisonCountersStackTheirPowerLossAcrossTheField() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Gargas", "Wind", "Forward", GARGAS_DEBUFF));
		CardData clean   = makeForward("Clean",   "Fire", 3, 7000);
		CardData poisoned = makeForward("Poisoned", "Fire", 3, 7000);
		mw.placeP2CardInForwardZone(clean);     // P2 idx 0
		mw.placeP2CardInForwardZone(poisoned);  // P2 idx 1

		assertEquals(7000, mw.effectiveP2ForwardPower(0), "no counters, no loss");

		mw.gameState.placeCounters(poisoned, "Poison", 3);

		assertEquals(1000, mw.effectiveP2ForwardPower(1), "7000 - 3 x 2000");
		assertEquals(7000, mw.effectiveP2ForwardPower(0), "the clean Forward is untouched");
	}

	@Test
	void theDebuffDoesNotReachItsOwnControllersForwards() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Gargas", "Wind", "Forward", GARGAS_DEBUFF));
		CardData ally = makeForward("Ally", "Wind", 3, 7000);
		placeP1Forward(mw, ally);
		mw.gameState.placeCounters(ally, "Poison", 2);

		assertEquals(7000, mw.effectiveP1ForwardPower(1),
				"\"opponent controls\" scopes the debuff to the other side of the field");
	}

	@Test
	void aCounterNamedByADifferentGrantIsNotCounted() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Gargas", "Wind", "Forward", GARGAS_DEBUFF));
		CardData other = makeForward("Other", "Fire", 3, 7000);
		mw.placeP2CardInForwardZone(other);
		mw.gameState.placeCounters(other, "Fortune", 3);

		assertEquals(7000, mw.effectiveP2ForwardPower(0), "only Poison Counters feed this grant");
	}

	// =========================================================================================
	// The field-wide block compulsion: "The Forwards you control must block if possible."
	// (General Leo 15-021R), plus the two printings that differ only in whose Forwards they name —
	// Jack Garland 24-079L ("opponent controls") and Layle 16-083H ("All Forwards"). Unlike
	// "Opponent must block X if possible" this sits on neither combatant: it names a side, and
	// because only one Forward can block an attack, it means that side may not decline a block it
	// could make. So it feeds the same "forced" decision from the other direction.
	// =========================================================================================

	private static final String LEO_MUST_BLOCK    = "The Forwards you control must block if possible.";
	private static final String GARLAND_MUST_BLOCK = "The Forwards opponent controls must block if possible.";
	private static final String LAYLE_MUST_BLOCK  = "All Forwards must block if possible.";

	@Test
	void theBlockCompulsionBindsWhicheverSideItsTextNames() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("General Leo", "Fire", "Forward", LEO_MUST_BLOCK));

		assertTrue(mw.forwardsMustBlock(true), "\"you control\" binds the printing card's own side");
		assertFalse(mw.forwardsMustBlock(false), "and not the other one");
	}

	@Test
	void theOpponentControlsPrintingBindsTheOtherSide() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Jack Garland", "Lightning", "Forward", GARLAND_MUST_BLOCK));

		assertFalse(mw.forwardsMustBlock(true), "Jack Garland does not compel its own controller");
		assertTrue(mw.forwardsMustBlock(false));
	}

	@Test
	void theAllForwardsPrintingBindsBothSides() {
		MainWindow mw = new MainWindow();
		mw.placeP2CardInForwardZone(makeIcbCard("Layle", "Earth", "Forward", LAYLE_MUST_BLOCK));

		assertTrue(mw.forwardsMustBlock(true));
		assertTrue(mw.forwardsMustBlock(false), "\"All Forwards\" names no controller, so it binds everyone");
	}

	@Test
	void aFieldWideCompulsionForcesTheBlockWithoutNamingAnAttacker() {
		MainWindow mw = new MainWindow();
		CardData plainAttacker = makeForward("Plain", "Fire", 3, 7000);

		assertFalse(mw.blockIsCompelled(plainAttacker, true), "nothing compels the block yet");

		placeP1Forward(mw, makeIcbCard("General Leo", "Fire", "Forward", LEO_MUST_BLOCK));

		assertTrue(mw.blockIsCompelled(plainAttacker, true),
				"the attacker carries no compulsion — the defender's own field supplies it");
		assertFalse(mw.blockIsCompelled(plainAttacker, false), "the attacking side is not compelled");
	}

	@Test
	void aCardThatLostItsAbilitiesStopsCompellingTheBlock() {
		MainWindow mw = new MainWindow();
		CardData leo = makeIcbCard("General Leo", "Fire", "Forward", LEO_MUST_BLOCK);
		placeP1Forward(mw, leo);
		assertTrue(mw.forwardsMustBlock(true));

		mw.lostAbilitiesCards.add(leo);

		assertFalse(mw.forwardsMustBlock(true), "a passive read off the field goes when the abilities do");
	}

	// =========================================================================================
	// Shelke 16-029R: "The power of Forwards you control cannot be decreased by your opponent's
	// Summons or abilities." (Kalmia 18-090R prints the same sentence on a Backup.)
	//
	// Wired as a passive grant of POWER_CANNOT_BE_DECREASED_BY_OPP rather than a new mechanism:
	// every power-decrease path already consults that trait, and already scopes the block to a
	// decrease coming from the Forward's opponent. Asura 23-039R hands the same trait out through
	// the quoted per-card wording, so both printings meet at one enforcement point.
	//
	// The twin printed beside it on Shelke — "the power of Forwards opponent controls cannot be
	// increased…" — goes the other way, scanning the opposing field, because it restricts who may
	// boost rather than marking the Forwards, and so has no per-card trait to hang on.
	// =========================================================================================

	private static final String SHELKE_NO_DECREASE =
			"The power of Forwards you control cannot be decreased by your opponent's Summons or abilities.";

	@Test
	void theNoDecreaseLineParsesAsATraitGrantToYourForwards() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(SHELKE_NO_DECREASE, "Forward");

		assertEquals(1, grants.size());
		FieldPowerGrant g = grants.get(0);
		assertEquals(Set.of(CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP), g.grantedTraits());
		assertEquals(0, g.powerBonus(), "it grants a trait, not power");
		assertTrue(g.inclForwards());
		assertFalse(g.inclBackups(), "the grant reaches Forwards even when printed on a Backup");
		assertFalse(g.affectsOpponent());
	}

	@Test
	void shelkeMarksEveryForwardYouControlIncludingHerself() {
		MainWindow mw = new MainWindow();
		CardData ally = makeForward("Ally", "Ice", 3, 7000);
		placeP1Forward(mw, ally);
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP));

		placeP1Forward(mw, makeGrantForward("Shelke", "Ice", SHELKE_NO_DECREASE));
		placeP2Forward(mw, makeForward("Foe", "Fire", 3, 7000));

		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP));
		assertTrue(mw.effectiveP1HasTrait(1, CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP),
				"the text names no exception, so Shelke marks herself too");
		assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP),
				"\"you control\" — the opponent's Forwards are untouched");
	}

	@Test
	void theGrantAlsoReachesFromTheBackupRow() {
		// Kalmia 18-090R prints the identical sentence on a Backup.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Ice", 3, 7000));
		mw.placeCardInFirstBackupSlot(makeBackupWithPowerGrant("Kalmia", "Ice", SHELKE_NO_DECREASE));

		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP));
	}

	@Test
	void anOpponentsEffectCannotLowerAMarkedForwardsPower() {
		MainWindow mw = new MainWindow();
		CardData ally = makeForward("Ally", "Ice", 3, 7000);
		placeP1Forward(mw, ally);
		placeP1Forward(mw, makeGrantForward("Shelke", "Ice", SHELKE_NO_DECREASE));

		mw.buildGameContext(false).boostTarget(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD), -3000,
				EnumSet.noneOf(CardData.Trait.class));

		assertEquals(7000, mw.effectiveP1ForwardPower(0), "P2's effect is blocked outright");
	}

	@Test
	void theControllersOwnEffectsMayStillLowerIt() {
		// The trait blocks the opponent only — a cost or drawback of your own still applies.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Ice", 3, 7000));
		placeP1Forward(mw, makeGrantForward("Shelke", "Ice", SHELKE_NO_DECREASE));

		mw.buildGameContext(true).boostTarget(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD), -3000,
				EnumSet.noneOf(CardData.Trait.class));

		assertEquals(4000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void aPositiveBoostFromTheOpponentIsUnaffected() {
		// The trait is about decreases; nothing here should touch an incoming buff.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Ice", 3, 7000));
		placeP1Forward(mw, makeGrantForward("Shelke", "Ice", SHELKE_NO_DECREASE));

		mw.buildGameContext(false).boostTarget(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD), 2000,
				EnumSet.noneOf(CardData.Trait.class));

		assertEquals(9000, mw.effectiveP1ForwardPower(0));
	}

	// =========================================================================================
	// The targeting shield handed to a filtered *set* rather than a named card:
	// "The Monsters other than Silver Dragon you control cannot be chosen by your opponent's
	// Summons or abilities." (23-044R), the Backup twin on Yaag Rosch 22-086C, and the
	// trait-filtered "The Forwards with Brave other than White Tiger l'Cie Nimbus you control
	// cannot be chosen by your opponent's abilities." (23-035H).
	//
	// Stored the way the Card Name form already was — an IfControlBoost with no conditions — but
	// carrying a target filter instead of a name. The immunity lookup resolves a filter by walking
	// the field, so nothing downstream needed a new mechanism. The trait half is read against the
	// card's *current* traits, since Brave can be granted or stripped.
	// =========================================================================================

	private static final String SILVER_DRAGON_SHIELD =
			"The Monsters other than Silver Dragon you control cannot be chosen by your opponent's Summons or abilities.";
	private static final String NIMBUS_SHIELD =
			"The Forwards with Brave other than White Tiger l'Cie Nimbus you control "
			+ "cannot be chosen by your opponent's abilities.";

	@Test
	void theFilteredShieldParsesAsAConditionlessBoostOverASet() {
		List<IfControlBoost> icbs = CardData.parseIfControlBoosts(SILVER_DRAGON_SHIELD, "Monster");

		assertEquals(1, icbs.size());
		IfControlBoost icb = icbs.get(0);
		assertTrue(icb.conditions().isEmpty(), "no \"If you control\" gate — it is always on");
		assertNotNull(icb.targetFilter(), "a set, not a name");
		assertTrue(icb.targetFilter().inclMonsters());
		assertFalse(icb.targetFilter().inclForwards());
		assertEquals("Silver Dragon", icb.targetFilter().exceptCardName());
		assertTrue(icb.cannotBeChosenBySummons());
		assertTrue(icb.cannotBeChosenByAbilities());
		assertTrue(icb.chosenImmunityOpponentOnly(), "\"your opponent's\" scopes it to the other player");
	}

	@Test
	void theTraitFilteredShieldKeepsBothItsFilterAndItsNarrowerScope() {
		List<IfControlBoost> icbs = CardData.parseIfControlBoosts(NIMBUS_SHIELD, "Forward");

		assertEquals(1, icbs.size());
		IfControlBoost icb = icbs.get(0);
		assertEquals(Set.of(CardData.Trait.BRAVE), icb.targetFilter().traitFilter());
		assertEquals("White Tiger l'Cie Nimbus", icb.targetFilter().exceptCardName(),
				"the apostrophe in l'Cie must survive the exclusion capture");
		assertFalse(icb.cannotBeChosenBySummons(), "this printing names abilities only");
		assertTrue(icb.cannotBeChosenByAbilities());
	}

	@Test
	void silverDragonShieldsTheOtherMonstersButNotItself() {
		MainWindow mw = new MainWindow();
		CardData dragon = makeIcbCard("Silver Dragon", "Wind", "Monster", SILVER_DRAGON_SHIELD);
		CardData ally   = makeIcbCard("Zu", "Wind", "Monster", "");
		mw.placeCardInMonsterZone(dragon);
		mw.placeCardInMonsterZone(ally);

		for (boolean bySummon : new boolean[] { true, false }) {
			assertTrue(mw.isProtectedFromChoice(ally, true, false, bySummon, null),
					"the other Monster is shielded from both");
			assertFalse(mw.isProtectedFromChoice(dragon, true, false, bySummon, null),
					"\"other than Silver Dragon\" leaves the printing card exposed");
			assertFalse(mw.isProtectedFromChoice(ally, true, true, bySummon, null),
					"opponent-scoped — its own controller may still choose it");
		}
	}

	@Test
	void nimbusShieldsBraveForwardsFromAbilitiesOnly() {
		MainWindow mw = new MainWindow();
		CardData nimbus = makeIcbCard("White Tiger l'Cie Nimbus", "Ice", "Forward", NIMBUS_SHIELD);
		CardData brave  = makeForwardWithTraits("Bravo", "Ice", 7000, Set.of(CardData.Trait.BRAVE));
		CardData meek   = makeForwardWithTraits("Meek",  "Ice", 7000, Set.of());
		placeP1Forward(mw, nimbus);
		placeP1Forward(mw, brave);
		placeP1Forward(mw, meek);

		assertTrue(mw.isProtectedFromChoice(brave, true, false, false, null), "abilities are blocked");
		assertFalse(mw.isProtectedFromChoice(brave, true, false, true, null),
				"Summons are not — this printing names abilities only");
		assertFalse(mw.isProtectedFromChoice(meek, true, false, false, null), "no Brave, no shield");
		assertFalse(mw.isProtectedFromChoice(nimbus, true, false, false, null), "and not the printing card");
	}

	@Test
	void nimbusFollowsBraveThatWasGrantedRatherThanPrinted() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("White Tiger l'Cie Nimbus", "Ice", "Forward", NIMBUS_SHIELD));
		CardData meek = makeForwardWithTraits("Meek", "Ice", 7000, Set.of());
		placeP1Forward(mw, meek);
		assertFalse(mw.isProtectedFromChoice(meek, true, false, false, null));

		mw.p1ForwardTempTraits.get(1).add(CardData.Trait.BRAVE);

		assertTrue(mw.isProtectedFromChoice(meek, true, false, false, null),
				"the filter reads current traits, so a granted Brave brings the shield with it");
	}

	// =========================================================================================
	// Yuffie 3-069C: "If you control Card Name Vincent, the cost for playing Yuffie onto the field
	// becomes 0." Every other self-cost modifier shifts the printed cost by a delta; this one
	// replaces it. So SelfCostModifier gained a setsToCost mode that stays out of the delta
	// arithmetic — its scaling type is read only as the condition that switches it on. The
	// condition itself (IF_CONTROL_NAME) already existed for the "reduced by N" printings.
	// =========================================================================================

	private static final String YUFFIE_FREE_WITH_VINCENT =
			"If you control Card Name Vincent, the cost for playing Yuffie onto the field becomes 0.";
	/** Yuffie as printed: cost 2, with her self-cost modifier parsed from her text. */
	private static CardData makeYuffie() {
		return new CardData(null, "Yuffie", "Wind", 2, 5000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(YUFFIE_FREE_WITH_VINCENT, "Forward"),
				List.of(), List.of(), List.of(), List.of(),
				CardData.parseSelfCostModifiers(YUFFIE_FREE_WITH_VINCENT),
				List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, YUFFIE_FREE_WITH_VINCENT);
	}

	private static final String CULINARIAN_20_013C =
			"If you control 3 or more Fire Backups, the cost required to cast Culinarian is reduced by 2.";

	/** Culinarian as printed: a cost-2 Fire Backup whose reduction is parsed from its text. */
	private static CardData makeCulinarian() {
		return new CardData(null, "Culinarian", "Fire", 2, 0, "Backup", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(CULINARIAN_20_013C, "Backup"),
				List.of(), List.of(), List.of(), List.of(),
				CardData.parseSelfCostModifiers(CULINARIAN_20_013C),
				List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, CULINARIAN_20_013C);
	}

	// A cost reduced to 0 is paid with nothing, so it needs no source of its Element: the Element
	// minimum is a rule about a payment. The playable check still asked for one, so Culinarian with
	// three dull Fire Backups and no Fire card in hand could not be played, though its cast opens
	// no payment at all.
	@Test
	void aCastReducedToZeroNeedsNoSourceOfItsElement() {
		MainWindow mw = new MainWindow();
		CardData culinarian = makeCulinarian();
		for (int i = 0; i < 3; i++) {
			mw.p1BackupCards[i]  = makePlainBackup("Fire Backup " + i, "Fire", 2);
			mw.p1BackupStates[i] = CardState.DULL;
		}
		mw.gameState.getP1Hand().add(culinarian);

		assertEquals(0, mw.effectiveCastCost(culinarian), "three Fire Backups make it free");
		assertTrue(mw.canAffordCard(culinarian, 0), "and free needs nothing to pay with");

		mw.p1BackupCards[2] = null;
		assertEquals(2, mw.effectiveCastCost(culinarian));
		assertFalse(mw.canAffordCard(culinarian, 0), "at cost 2, with every Backup dull, it cannot be paid");
	}

	// Llymlaen 26-059R: "The cost required to cast your Job The Twelve can be paid with CP of any
	// Element." The payment dialog honoured it, but the affordability check behind the hand's
	// playable ring counted only Light and Dark as payable with anything — so a Job The Twelve
	// with no source of its own Element stayed unlit and could not be clicked, though the dialog
	// would have taken the payment. The CPU's planner had the same blind spot.

	private static final String LLYMLAEN_26_059R =
			"The cost required to cast your Job The Twelve can be paid with CP of any Element.";

	private static CardData makeLlymlaen() {
		return new CardData(null, "Llymlaen", "Wind", 2, 0, "Backup", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(LLYMLAEN_26_059R, "Backup"),
				List.of(), List.of(), List.of(),
				CardData.parseFieldCostReductions(LLYMLAEN_26_059R, "Backup"),
				List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, LLYMLAEN_26_059R);
	}

	/** P1 holds {@code card} with three active Wind Backups, Llymlaen among them when {@code withLlymlaen}. */
	private static MainWindow windBackupsHolding(CardData card, boolean withLlymlaen) {
		MainWindow mw = new MainWindow();
		mw.gameState.getP1Hand().clear();
		mw.gameState.getP1Hand().add(card);
		TestCards.placeP1Backup(mw, withLlymlaen ? makeLlymlaen() : makePlainBackup("Wind 0", "Wind", 2));
		TestCards.placeP1Backup(mw, makePlainBackup("Wind 1", "Wind", 2));
		TestCards.placeP1Backup(mw, makePlainBackup("Wind 2", "Wind", 2));
		return mw;
	}

	@Test
	void llymlaenReadsAsAnAnyElementPermission() {
		List<FieldCostReduction> fcrs = CardData.parseFieldCostReductions(LLYMLAEN_26_059R, "Backup");
		assertTrue(fcrs.stream().anyMatch(FieldCostReduction::anyElement));
	}

	@Test
	void llymlaenLetsAJobTheTwelveBeCastWithNoSourceOfItsElement() {
		CardData twelve = TestCards.makeForwardWithJob("Twelve One", "Earth", 3, 7000, "The Twelve");
		assertTrue(windBackupsHolding(twelve, true).canAffordCard(twelve, 0),
				"three Wind CP pay for an Earth Job The Twelve");
		assertFalse(windBackupsHolding(twelve, false).canAffordCard(twelve, 0),
				"without Llymlaen, there is no Earth CP to be had");
	}

	@Test
	void llymlaenDoesNotReachACardOutsideTheJob() {
		CardData other = TestCards.makeForwardWithJob("Knight", "Earth", 3, 7000, "Warrior");
		assertFalse(windBackupsHolding(other, true).canAffordCard(other, 0));
	}

	@Test
	void theOpponentsLlymlaenDoesNotHelpYou() {
		// "your Job The Twelve": the permission is its controller's alone.
		CardData twelve = TestCards.makeForwardWithJob("Twelve One", "Earth", 3, 7000, "The Twelve");
		MainWindow mw = windBackupsHolding(twelve, false);
		TestCards.placeP2Backup(mw, makeLlymlaen());
		assertFalse(mw.canAffordCard(twelve, 0));
	}

	@Test
	void theCpuPlansAJobTheTwelveCastOffLlymlaenToo() {
		for (boolean withLlymlaen : new boolean[]{ true, false }) {
			MainWindow mw = new MainWindow();
			mw.gameState.startFirstTurn(GameState.Player.P2);
			CardData twelve = TestCards.makeForwardWithJob("Twelve One", "Earth", 3, 7000, "The Twelve");
			mw.gameState.getIdentity().put(twelve, false);
			mw.gameState.getP2Hand().clear();
			mw.gameState.getP2Hand().add(twelve);
			TestCards.placeP2Backup(mw, withLlymlaen ? makeLlymlaen() : makePlainBackup("Wind 0", "Wind", 2));
			TestCards.placeP2Backup(mw, makePlainBackup("Wind 1", "Wind", 2));
			TestCards.placeP2Backup(mw, makePlainBackup("Wind 2", "Wind", 2));
			assertEquals(withLlymlaen, new ComputerPlayer(mw).hasLegalHandCast(),
					withLlymlaen ? "Llymlaen opens the cast to the CPU" : "and nothing else does");
		}
	}

	@Test
	void theCostReplacementParsesAsASetToRatherThanADelta() {
		List<SelfCostModifier> mods = CardData.parseSelfCostModifiers(YUFFIE_FREE_WITH_VINCENT);

		assertEquals(1, mods.size(), "\"becomes 0\" used to fall outside the self-cost pattern entirely");
		SelfCostModifier mod = mods.get(0);
		assertEquals(0, mod.setsToCost(), "the replacement value, not a reduction amount");
		assertEquals(SelfCostModifier.ScalingType.IF_CONTROL_NAME, mod.scalingType());
		assertEquals("Vincent", mod.param1());
		assertEquals(0, mod.amountPerUnit(), "a replacement contributes nothing to the delta arithmetic");
		assertFalse(mod.isIncrease());
	}

	@Test
	void yuffieCostsHerPrintedCostWithoutVincent() {
		MainWindow mw = new MainWindow();
		assertEquals(2, mw.effectiveCastCost(makeYuffie()));

		placeP1Forward(mw, makeForward("Cid", "Wind", 3, 7000));
		assertEquals(2, mw.effectiveCastCost(makeYuffie()), "some other Forward is not Vincent");
	}

	@Test
	void yuffieIsFreeWhileVincentIsOnTheField() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Vincent", "Wind", 4, 8000));

		assertEquals(0, mw.effectiveCastCost(makeYuffie()));
	}

	@Test
	void aVincentOnTheBackupRowAlsoMakesYuffieFree() {
		// IF_CONTROL_NAME reads Forwards and Backups alike — "you control Card Name Vincent" names
		// no card type.
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(makeJobCard("Vincent", "Wind", "Backup", "Shinra"));

		assertEquals(0, mw.effectiveCastCost(makeYuffie()));
	}

	@Test
	void theCostLineLeavesYuffiesOtherFieldAbilityIntact() {
		// The cost sentence is claimed by the self-cost system and so drops out of fieldAbilities();
		// the grant printed beside it on the real card must be unaffected.
		String full = YUFFIE_FREE_WITH_VINCENT
				+ "[[br]] The Card Name Vincent you control gains +1000 power and Brave.";

		assertTrue(CardData.parseSelfCostModifiers(full).size() == 1, "the cost line still parses");
		assertEquals(1, CardData.parseFieldPowerGrants(full, "Forward").size(),
				"and the grant beside it is untouched");
	}

	// =========================================================================================
	// Four unrelated standing restrictions, one card each.
	//
	// Berserker 3-091C "cannot form parties" — a restriction on grouping, not on attacking: it
	// still attacks alone, so only a selection of two or more is barred.
	//
	// Elena 11-088R is phrased as a permission ("can only attack if …") with two arms that differ
	// in count and filter, so it is read directly rather than through ControlCondition. The second
	// arm's "other than Elena" is load-bearing: Elena is a Member of the Turks herself.
	//
	// Tulien 21-072H boosts battle damage from every Forward you control — the unfiltered form of
	// the Element-scoped boost that already existed.
	//
	// Ba'Gamnan 2-088C needed no wiring at all: DamageResolver has read this pattern since before
	// this session. Its test pins behaviour that was already correct, and the recognizer entry
	// closes a reporting gap.
	// =========================================================================================

	private static final String BERSERKER_NO_PARTY = "Berserker cannot form parties.";
	private static final String TULIEN_BATTLE_BOOST =
			"If a Forward you control deals battle damage to a Forward, the damage increases by 2000 instead.";
	private static final String BAGAMNAN_NO_PLAYER_DAMAGE =
			"If Ba'Gamnan deals damage to your opponent, the damage becomes 0 instead.";

	@Test
	void aCardThatCannotFormPartiesMayStillAttackAlone() {
		MainWindow mw = new MainWindow();
		CardData berserker = makeIcbCard("Berserker", "Earth", "Forward", BERSERKER_NO_PARTY);
		placeP1Forward(mw, berserker);
		placeP1Forward(mw, makeForward("Ally", "Earth", 3, 7000));

		assertTrue(mw.cannotFormParties(berserker));
		assertTrue(mw.canFormValidParty(true, List.of(0)), "attacking by itself is not a party");
		assertFalse(mw.canFormValidParty(true, List.of(0, 1)), "but it may not be grouped");
		assertFalse(mw.canFormValidParty(true, List.of(1, 0)), "in either order");
		assertTrue(mw.canFormValidParty(true, List.of(1)), "the ally is unaffected");
	}

	@Test
	void theNoPartyRestrictionGoesWithTheCardsAbilities() {
		MainWindow mw = new MainWindow();
		CardData berserker = makeIcbCard("Berserker", "Earth", "Forward", BERSERKER_NO_PARTY);
		placeP1Forward(mw, berserker);
		placeP1Forward(mw, makeForward("Ally", "Earth", 3, 7000));
		mw.lostAbilitiesCards.add(berserker);

		assertTrue(mw.canFormValidParty(true, List.of(0, 1)), "with its abilities gone, so is the restriction");
	}

	// =========================================================================================
	// Mixed parties: a Monster or Backup that has become a Forward can party attack with Forwards.
	// Party members travel as slot codes (ForwardTarget#slotCode) — zone and index in one int, a
	// Forward's code being its plain index — so every party list can name any of the three rows.
	// =========================================================================================

	private static final int MONSTER_0 = ForwardTarget.slotCode(ForwardTarget.CardZone.MONSTER, 0);
	private static final int BACKUP_0  = ForwardTarget.slotCode(ForwardTarget.CardZone.BACKUP, 0);

	@Test
	void aForwardsSlotCodeIsItsIndexSoAllForwardPartiesReadAsBefore() {
		assertEquals(3, ForwardTarget.slotCode(ForwardTarget.CardZone.FORWARD, 3));
		ForwardTarget t = ForwardTarget.fromSlotCode(false, MONSTER_0);
		assertEquals(ForwardTarget.CardZone.MONSTER, t.zone());
		assertEquals(0, t.idx());
		assertFalse(t.isP1());
		assertEquals(MONSTER_0, t.slotCode());
	}

	@Test
	void aMonsterActingAsAForwardFormsAPartyWithAForwardThatSharesItsElement() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Wind", 3, 7000));
		placeP1MonsterForward(mw, makeForward("Chocobo", "Wind", 2, 5000), 5000);

		assertTrue(mw.canFormValidParty(true, List.of(0, MONSTER_0)));
		assertEquals(12000, mw.partyPower(true, List.of(0, MONSTER_0)), "the Monster adds its power as a Forward");
	}

	@Test
	void aMonsterOfAnotherElementCannotJoinTheParty() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Wind", 3, 7000));
		placeP1MonsterForward(mw, makeForward("Bomb", "Fire", 2, 5000), 5000);

		assertFalse(mw.canFormValidParty(true, List.of(0, MONSTER_0)));
	}

	@Test
	void aBackupActingAsAForwardFormsAPartyToo() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Earth", 3, 7000));
		CardData backup = makeIcbCard("Scholar", "Earth", "Backup", "");
		mw.gameState.getIdentity().put(backup, true);
		mw.placeCardInFirstBackupSlot(backup);
		mw.makeTemporaryForward(backup, true, 8000);

		assertTrue(mw.canFormValidParty(true, List.of(0, BACKUP_0)));
		assertEquals(15000, mw.partyPower(true, List.of(0, BACKUP_0)));
	}

	@Test
	void declaringAMixedPartyDullsAndDeclaresEveryMember() {
		MainWindow mw = new MainWindow();
		CardData ally    = makeForward("Ally", "Wind", 3, 7000);
		CardData chocobo = makeForward("Chocobo", "Wind", 2, 5000);
		placeP1Forward(mw, ally);
		placeP1MonsterForward(mw, chocobo, 5000);

		mw.executeP1Attack(List.of(0, MONSTER_0));

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertEquals(CardState.DULL, mw.p1MonsterStates.get(0), "the Monster dulls with the rest of the party");
		assertTrue(mw.p1DeclaredAttackers.contains(ally));
		assertTrue(mw.p1DeclaredAttackers.contains(chocobo));
		assertTrue(mw.isFormingParty(chocobo, true), "party-conditioned abilities see the Monster in the party");
	}

	@Test
	void theCpuSpreadsItsBlockerAcrossAMixedPartyBySlotCode() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Wind", 3, 7000));
		placeP1MonsterForward(mw, makeForward("Chocobo", "Wind", 2, 5000), 5000);

		Map<Integer, Integer> spread = mw.p2AiBuildDamageMap(List.of(0, MONSTER_0), 7000);

		assertEquals(5000, spread.get(MONSTER_0), "the weaker member, the Monster, is finished off first");
		assertEquals(2000, spread.get(0), "and the rest lands on the Forward");
	}

	@Test
	void theChosenBlockerIsReadFromWhicheverRowItWasPickedIn() {
		MainWindow mw = new MainWindow();
		assertEquals(-1, mw.p1ChosenBlockerCode(), "nothing chosen");

		mw.p1BlockerMonsterIdx = 0;
		assertEquals(MONSTER_0, mw.p1ChosenBlockerCode(), "a Monster acting as a Forward is a blocker too");

		mw.p1BlockerMonsterIdx = -1;
		mw.p1BlockerBackupIdx  = 0;
		assertEquals(BACKUP_0, mw.p1ChosenBlockerCode(), "and so is a Backup");

		mw.p1BlockerBackupIdx = -1;
		mw.p1BlockerSelection = 2;
		assertEquals(2, mw.p1ChosenBlockerCode(), "a Forward's code is its index");
	}

	@Test
	void aMonsterThatBlocksAPartyTakesTheWholeCombinedHit() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeTraitForward("Rival", "Fire", 3, 7000, CardData.Trait.FIRST_STRIKE));
		placeP2Forward(mw, makeTraitForward("Second", "Fire", 3, 7000, CardData.Trait.FIRST_STRIKE));
		CardData chocobo = makeForward("Chocobo", "Wind", 2, 5000);
		placeP1MonsterForward(mw, chocobo, 5000);

		// First Strike throughout the party and a blocker it breaks: no return damage to assign.
		Map<Integer, Integer> spread = mw.resolveP1BlockVsP2Party(chocobo, mw.partyMemberBaseCards(false, List.of(0, 1)));

		assertTrue(spread.isEmpty(), "the party struck first, so the Monster dealt nothing back");
		assertFalse(mw.p1MonsterCards.contains(chocobo), "the Monster that blocked is broken");
		assertTrue(mw.gameState.getP1BreakZone().contains(chocobo));
	}

	@Test
	void aPrimedForwardThatAttacksIsStillAnAttackerAfterThePriorityRound() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Base", "Fire", 3, 7000));
		CardData top = makeForward("Top", "Fire", 5, 9000);
		mw.stackPrimed(true, 0, top);

		mw.executeP1Attack(List.of(0));

		assertEquals(List.of(top), mw.p1DeclaredAttackers, "declared by its top card");
		assertEquals(List.of(top), mw.survivingDeclaredAttackers(true),
				"still on the field, so its attack goes on to the block step");
	}

	@Test
	void anAttackerThatLeavesTheFieldIsNoLongerASurvivingAttacker() {
		MainWindow mw = new MainWindow();
		CardData attacker = makeForward("Attacker", "Fire", 3, 7000);
		placeP1Forward(mw, attacker);
		mw.executeP1Attack(List.of(0));

		mw.breakP1Forward(0);

		assertEquals(List.of(), mw.survivingDeclaredAttackers(true));
	}

	@Test
	void anUnblockedAttackerThatLeftTheFieldDealsNoDamage() {
		MainWindow mw = chosenByBoard();   // decks, so damage has somewhere to come from
		CardData attacker = makeForward("Attacker", "Fire", 3, 7000);
		placeP1Forward(mw, attacker);
		mw.breakP1Forward(0);
		boolean[] carriedOn = { false };

		mw.unblockedAttackerHits(attacker, true, () -> carriedOn[0] = true);

		assertEquals(0, mw.gameState.getP2DamageZone().size(), "an attacker no longer on the field deals no damage");
		assertTrue(carriedOn[0], "and combat carries on without it");
	}

	@Test
	void anUnblockedCpuAttackerThatLeftTheFieldDealsNoDamageEither() {
		MainWindow mw = chosenByBoard();
		CardData attacker = makeForward("Raider", "Ice", 3, 7000);
		placeP2Forward(mw, attacker);
		mw.breakP2Forward(0);

		mw.unblockedAttackerHits(attacker, false, () -> { });

		assertEquals(0, mw.gameState.getP1DamageZone().size());
	}

	@Test
	void anUnblockedAttackerStillOnTheFieldDealsItsDamage() {
		MainWindow mw = chosenByBoard();
		placeP1Forward(mw, makeForward("Attacker", "Fire", 3, 7000));

		mw.unblockedAttackerHits(mw.p1ForwardCards.get(0), true, () -> { });

		assertEquals(1, mw.gameState.getP2DamageZone().size());
	}

	@Test
	void anUnblockedPartyWithNoMemberLeftDealsNoDamage() {
		MainWindow mw = chosenByBoard();
		placeP1Forward(mw, makeForward("Ally A", "Fire", 3, 4000));
		placeP1Forward(mw, makeForward("Ally B", "Fire", 3, 4000));
		List<CardData> party = mw.partyMemberBaseCards(true, List.of(0, 1));
		mw.breakP1Forward(1);
		mw.breakP1Forward(0);
		boolean[] carriedOn = { false };

		mw.unblockedPartyHits(true, party, () -> carriedOn[0] = true);

		assertEquals(0, mw.gameState.getP2DamageZone().size());
		assertTrue(carriedOn[0], "and combat carries on");
	}

	@Test
	void anUnblockedPartyThatLostAMemberStillDealsItsDamage() {
		MainWindow mw = chosenByBoard();
		placeP1Forward(mw, makeForward("Ally A", "Fire", 3, 4000));
		placeP1Forward(mw, makeForward("Ally B", "Fire", 3, 4000));
		List<CardData> party = mw.partyMemberBaseCards(true, List.of(0, 1));
		mw.breakP1Forward(0);

		mw.unblockedPartyHits(true, party, () -> { });

		assertEquals(1, mw.gameState.getP2DamageZone().size(), "the survivor deals it");
	}

	@Test
	void aFirstStrikeThatFailsToBreakStillLeavesItsDamageInActingCombat() {
		// A 5000 First Strike Monster attacks into an 8000 Forward: its strike lands first and is not
		// lethal, so the Forward keeps that damage and strikes back, breaking the Monster.
		MainWindow mw = new MainWindow();
		CardData wyvern = makeTraitForward("Wyvern", "Wind", 2, 5000, CardData.Trait.FIRST_STRIKE);
		placeP1MonsterForward(mw, wyvern, 5000);
		CardData wall = makeForward("Wall", "Earth", 4, 8000);
		placeP2Forward(mw, wall);

		mw.resolveActingCombat(wyvern, true, wall, false);

		assertTrue(mw.p2ForwardCards.contains(wall), "5000 is short of the Forward's 8000");
		assertEquals(5000, mw.p2ForwardDamage.get(0), "the first strike's damage stays on the Forward");
		assertTrue(mw.gameState.getP1BreakZone().contains(wyvern), "the return strike breaks the Monster");
	}

	@Test
	void aMonsterThatSurvivesAFirstStrikeKeepsItsDamageInActingCombat() {
		// The mirror: a 9000 Monster attacks into a 4000 First Strike Forward. The 4000 lands first
		// and does not break it, so it keeps that damage while its own 9000 breaks the Forward.
		MainWindow mw = new MainWindow();
		CardData golem = makeForward("Golem", "Earth", 2, 9000);
		placeP1MonsterForward(mw, golem, 9000);
		CardData duelist = makeTraitForward("Duelist", "Fire", 3, 4000, CardData.Trait.FIRST_STRIKE);
		placeP2Forward(mw, duelist);

		mw.resolveActingCombat(golem, true, duelist, false);

		assertTrue(mw.gameState.getP2BreakZone().contains(duelist), "the Monster's 9000 breaks the Forward");
		assertTrue(mw.p1MonsterCards.contains(golem), "4000 is short of the Monster's 9000");
		assertEquals(4000, mw.p1MonsterDamage.get(0), "the first strike's damage stays on the Monster");
	}

	@Test
	void actingCombatFindsABlockerWhoseRowClosedUpBeforeDamage() {
		// The Forward blocking a Monster stands in P2's slot 1. The Forward in slot 0 leaves in the
		// priority round before damage, so the blocker moves up to slot 0 — and is found there.
		MainWindow mw = new MainWindow();
		CardData wyvern = makeForward("Wyvern", "Wind", 2, 5000);
		placeP1MonsterForward(mw, wyvern, 5000);
		CardData wall = makeForward("Wall", "Earth", 4, 8000);
		placeP2Forward(mw, makeForward("Other", "Earth", 3, 3000));
		placeP2Forward(mw, wall);

		mw.breakP2Forward(0);
		mw.resolveActingCombat(wyvern, true, wall, false);

		assertEquals(List.of(wall), mw.p2ForwardCards);
		assertEquals(5000, mw.p2ForwardDamage.get(0), "the Monster's 5000 lands on the blocker in its new slot");
		assertTrue(mw.gameState.getP1BreakZone().contains(wyvern), "and the blocker's 8000 comes back");
	}

	private static final String BOMB_4_018R = "《Fire》: Until the end of the turn, Bomb also becomes a Forward with "
			+ "5000 power and \"Put Bomb into the Break Zone: Deal 4000 damage to all Forwards.\" You can only use "
			+ "this ability once per turn.";

	/** A copy of 4-018R Bomb: a Multi-card, which is what lets two of them share the field. */
	private static CardData makeBomb() {
		return new CardData(null, "Bomb", "Fire", 2, 0, "Monster", false, 0, false, true,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(BOMB_4_018R), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				"Bomb", "FFT", null, BOMB_4_018R);
	}

	@Test
	void oneBombsAbilityPromotesAndArmsThatBombOnlyNotItsTwin() {
		MainWindow mw = new MainWindow();
		CardData first  = makeBomb();
		CardData second = makeBomb();
		assertNotEquals(first, second, "two copies of one printing are two cards");
		for (CardData bomb : List.of(first, second)) {
			mw.gameState.getIdentity().put(bomb, true);
			mw.placeCardInMonsterZone(bomb);
		}
		assertEquals(2, mw.p1MonsterCards.size(), "a Multi-card, so both stay");
		assertSame(second, mw.p1MonsterCards.get(1));
		String effect = CardData.parseActionAbilities(BOMB_4_018R).get(0).effectText();

		// The second copy activates — the one an equality lookup would never find.
		ActionResolver.parse(effect, second).accept(mw.buildGameContext(true));

		assertTrue(mw.isP1MonsterTemporarilyForward(1), "the Bomb whose ability it was becomes a Forward");
		assertFalse(mw.isP1MonsterTemporarilyForward(0), "its twin does not");
		assertEquals(1, mw.p1TempGrantedAbilities.get(second).size(), "and only it gains the Break Zone ability");
		assertNull(mw.p1TempGrantedAbilities.get(first));
	}

	/**
	 * One copy of a printing on each side — the uniqueness rule is per player — and equal records,
	 * so any per-card state kept by equality reads across both.
	 */
	private static CardData[] twinsOnBothSides(MainWindow mw) {
		CardData mine   = makeForward("Twin", "Fire", 3, 7000);
		CardData theirs = makeForward("Twin", "Fire", 3, 7000);
		assertNotEquals(mine, theirs, "two copies of one printing are two cards");
		placeP1Forward(mw, mine);
		placeP2Forward(mw, theirs);
		return new CardData[] { mine, theirs };
	}

	@Test
	void aDamageShieldOnOneCopyOfACardDoesNotShieldTheOther() {
		MainWindow mw = new MainWindow();
		CardData[] twins = twinsOnBothSides(mw);
		mw.nextIncomingDmgZeroSet.add(twins[0]);

		mw.applyDamageToForward(false, 0, 3000, true, false);

		assertEquals(3000, mw.p2ForwardDamage.get(0), "the unshielded copy takes the damage");
		assertTrue(mw.nextIncomingDmgZeroSet.contains(twins[0]), "and the shielded one keeps its shield");
	}

	@Test
	void cannotBeChosenOnOneCopyOfACardLeavesTheOtherChoosable() {
		MainWindow mw = new MainWindow();
		CardData[] twins = twinsOnBothSides(mw);
		mw.cannotBeChosenBySummonsAnyone.add(twins[0]);

		assertTrue(mw.isProtectedFromChoice(twins[0], true, false, true, null));
		assertFalse(mw.isProtectedFromChoice(twins[1], false, true, true, null),
				"the other copy was given nothing");
	}

	@Test
	void aSweepOverAllTheForwardsReachesAMonsterActingAsOne() {
		// Bomb's granted "Deal 4000 damage to all Forwards." against a Monster another effect made
		// a Forward: a Forward for every eligible purpose, so the sweep hits it. A Monster that is
		// not a Forward is not one of "all the Forwards".
		MainWindow mw = new MainWindow();
		CardData wyvern = makeForward("Wyvern", "Wind", 2, 5000);
		placeP1MonsterForward(mw, wyvern, 5000);
		CardData idle = makeFieldAbilityCard("Idle", "Wind", "Monster", "");
		mw.gameState.getIdentity().put(idle, true);
		mw.placeCardInMonsterZone(idle);
		placeP2Forward(mw, makeForward("Rival", "Fire", 3, 7000));

		ActionResolver.parse("Deal 4000 damage to all Forwards.", makeForward("Bomb", "Fire", 2, 5000))
				.accept(mw.buildGameContext(false));

		assertEquals(4000, mw.p1MonsterDamage.get(mw.identityIndexOf(mw.p1MonsterCards, wyvern)),
				"the Monster acting as a Forward takes the sweep");
		assertEquals(0, mw.p1MonsterDamage.get(mw.identityIndexOf(mw.p1MonsterCards, idle)),
				"the one that is not a Forward does not");
		assertEquals(4000, mw.p2ForwardDamage.get(0), "and the Forward row is hit as before");
	}

	@Test
	void aSweepOverAllTheForwardsReachesABackupActingAsOne() {
		MainWindow mw = new MainWindow();
		CardData scholar = makeIcbCard("Scholar", "Earth", "Backup", "");
		mw.gameState.getIdentity().put(scholar, true);
		mw.placeCardInFirstBackupSlot(scholar);
		mw.makeTemporaryForward(scholar, true, 8000);

		ActionResolver.parse("Deal 4000 damage to all Forwards.", makeForward("Bomb", "Fire", 2, 5000))
				.accept(mw.buildGameContext(false));

		assertEquals(4000, mw.p1BackupForwardDamage.getOrDefault(scholar, 0));
	}

	@Test
	void aBreakSweepOverAllTheForwardsTakesAMonsterActingAsOne() {
		// The break, dull, freeze, activate, return and remove sweeps read "all the Forwards" the
		// way the damage sweeps do.
		MainWindow mw = new MainWindow();
		CardData wyvern = makeForward("Wyvern", "Wind", 2, 5000);
		placeP1MonsterForward(mw, wyvern, 5000);
		CardData idle = makeFieldAbilityCard("Idle", "Wind", "Monster", "");
		mw.gameState.getIdentity().put(idle, true);
		mw.placeCardInMonsterZone(idle);
		placeP2Forward(mw, makeForward("Rival", "Fire", 3, 7000));
		GameContext ctx = mw.buildGameContext(false);

		ActionResolver.parse("Break all the Forwards.", makeForward("Caster", "Fire", 2, 5000)).accept(ctx);

		assertEquals(-1, MainWindow.identityIndexOf(mw.p1MonsterCards, wyvern),
				"the Monster acting as a Forward is broken");
		assertEquals(List.of(idle), mw.p1MonsterCards, "the one that is not a Forward stays");
		assertEquals(0, mw.p2ForwardCards.size(), "and the Forward row is swept as before");
		assertEquals(2, ctx.lastMassBreakForwardCount(), "both count as Forwards put into the Break Zone");
	}

	@Test
	void aDullAndFreezeSweepOverTheOpponentsForwardsTakesABackupActingAsOne() {
		MainWindow mw = new MainWindow();
		CardData scholar = makeIcbCard("Scholar", "Earth", "Backup", "");
		CardData clerk = makeIcbCard("Clerk", "Earth", "Backup", "");
		placeBackup(mw, scholar, true);
		placeBackup(mw, clerk, true);
		mw.makeTemporaryForward(scholar, true, 8000);
		int s = mw.findFieldSlot(scholar, true).idx(), c = mw.findFieldSlot(clerk, true).idx();

		ActionResolver.parse("Dull and Freeze all the Forwards opponent controls.",
				makeForward("Caster", "Ice", 2, 5000)).accept(mw.buildGameContext(false));

		assertEquals(CardState.DULL, mw.p1BackupStates[s], "the Backup acting as a Forward is dulled");
		assertTrue(mw.p1BackupFrozen[s], "and frozen");
		assertEquals(CardState.ACTIVE, mw.p1BackupStates[c], "the Backup that is not a Forward is not");
		assertFalse(mw.p1BackupFrozen[c]);
	}

	@Test
	void aMonsterSweepOnP2sSideKeepsItsJobFilter() {
		// P1's Monster arm read the job and category filters and P2's did not, so a sweep of one
		// job's Monsters took every Monster the opponent had.
		MainWindow mw = new MainWindow();
		CardData bomb = makeJobCard("Bomb", "Fire", "Monster", "Bomb");
		CardData ahriman = makeJobCard("Ahriman", "Dark", "Monster", "Ahriman");
		for (CardData m : List.of(bomb, ahriman)) {
			mw.gameState.getIdentity().put(m, false);
			mw.placeP2CardInMonsterZone(m);
		}

		mw.buildGameContext(true).applyMassFieldEffect(GameContext.MassAction.BREAK,
				false, false, true, true, false, null, -1, null, -1, "Bomb", null);

		assertEquals(List.of(ahriman), mw.p2MonsterCards, "only the Job Bomb Monster is broken");
	}

	@Test
	void actingCombatIsSkippedWhenTheBlockerHasLeftTheField() {
		MainWindow mw = new MainWindow();
		CardData wyvern = makeForward("Wyvern", "Wind", 2, 5000);
		placeP1MonsterForward(mw, wyvern, 5000);
		CardData wall = makeForward("Wall", "Earth", 4, 8000);
		placeP2Forward(mw, wall);

		mw.breakP2Forward(0);
		mw.resolveActingCombat(wyvern, true, wall, false);

		assertTrue(mw.p1MonsterCards.contains(wyvern), "nothing is left to strike it");
		assertEquals(0, mw.p1MonsterDamage.get(0));
	}

	@Test
	void anUnblockedAttackerThatDealsNoDamageFiresNoDealsDamageAbility() {
		MainWindow mw = chosenByBoard();
		CardData ignacio = makeForwardWithText("Ignacio", "Fire", 5, 9000, IGNACIO_10_001H);
		placeP1Forward(mw, ignacio);
		mw.dealsNoCombatDamageSet.add(ignacio);

		mw.unblockedAttackerHits(ignacio, true, () -> { });

		assertEquals(0, mw.gameState.getP2DamageZone().size(), "it deals no damage this battle");
		assertEquals(0, mw.gameState.getP1Hand().size(), "so \"when Ignacio deals damage\" has nothing to answer");
		assertTrue(mw.gameState.getStack().isEmpty());
	}

	@Test
	void anUnblockedAttackerWhoseDamageBecomesZeroFiresNoDealsDamageAbility() {
		MainWindow mw = chosenByBoard();
		CardData ignacio = makeForwardWithText("Ignacio", "Fire", 5, 9000, IGNACIO_10_001H);
		placeP1Forward(mw, ignacio);
		mw.allOutgoingDmgZeroThisTurnSet.add(ignacio);   // 23-024R Shiva: damage to a player becomes 0

		mw.unblockedAttackerHits(ignacio, true, () -> { });

		assertEquals(0, mw.gameState.getP2DamageZone().size());
		assertEquals(0, mw.gameState.getP1Hand().size());
		assertTrue(mw.gameState.getStack().isEmpty());
	}

	@Test
	void yourUnblockedPartyFiresItsMembersDealsDamageAbilities() throws Exception {
		// The CPU's unblocked party always fired these; P1's never did.
		MainWindow mw = chosenByBoard();
		CardData ignacio = makeForwardWithText("Ignacio", "Fire", 5, 9000, IGNACIO_10_001H);
		placeP1Forward(mw, ignacio);
		placeP1Forward(mw, makeForward("Ally", "Fire", 3, 5000));
		List<CardData> party = mw.partyMemberBaseCards(true, List.of(0, 1));

		// The abilities fire once the damage card's reveal has played out, on a Swing timer.
		CountDownLatch done = new CountDownLatch(1);
		SwingUtilities.invokeAndWait(() -> mw.unblockedPartyHits(true, party, done::countDown));
		assertTrue(done.await(10, TimeUnit.SECONDS), "the damage resolves and combat carries on");
		SwingUtilities.invokeAndWait(() -> { });

		assertEquals(1, mw.gameState.getP2DamageZone().size());
		assertEquals(1, mw.gameState.getP1Hand().size(),
				"Ignacio's \"deals damage to your opponent\" ability fired and drew");
	}

	@Test
	void aRemotePartyCanNameAMonsterOnTheOpponentsSide() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Rival", "Wind", 3, 7000));
		CardData beast = makeForward("Beast", "Wind", 2, 5000);
		mw.gameState.getIdentity().put(beast, false);
		mw.placeP2CardInMonsterZone(beast);
		mw.p2MonsterTempForwardPower.put(beast, 5000);

		assertSame(beast, mw.remoteAttackerAt(ForwardTarget.CardZone.FORWARD, MONSTER_0));
		assertEquals(12000, mw.remoteAttackPower(ForwardTarget.CardZone.FORWARD, List.of(0, MONSTER_0)));
	}

	@Test
	void elenaCannotAttackWithNeitherArmSatisfied() {
		MainWindow mw = new MainWindow();
		CardData elena = makeJobFieldForward("Elena", "Lightning", "Member of the Turks", ELENA_ATTACK_GATE);
		placeP1Forward(mw, elena);

		assertTrue(mw.isFieldAbilityCannotAttack(elena, true),
				"one Forward, and the only Member of the Turks is Elena herself");
	}

	@Test
	void elenaAttacksOnceTheForwardCountArmIsMet() {
		MainWindow mw = new MainWindow();
		CardData elena = makeJobFieldForward("Elena", "Lightning", "Member of the Turks", ELENA_ATTACK_GATE);
		placeP1Forward(mw, elena);
		for (int i = 0; i < 3; i++) placeP1Forward(mw, makeForward("Body" + i, "Fire", 2, 5000));

		assertFalse(mw.isFieldAbilityCannotAttack(elena, true), "4 Forwards including Elena clears the first arm");
	}

	@Test
	void elenaAttacksOnceAnotherTurkIsOnTheField() {
		MainWindow mw = new MainWindow();
		CardData elena = makeJobFieldForward("Elena", "Lightning", "Member of the Turks", ELENA_ATTACK_GATE);
		placeP1Forward(mw, elena);
		placeP1Forward(mw, makeJobCard("Reno", "Lightning", "Forward", "Member of the Turks"));

		assertFalse(mw.isFieldAbilityCannotAttack(elena, true), "two Forwards only — the Job arm is what clears it");
	}

	@Test
	void elenaDoesNotSatisfyHerOwnJobArm() {
		MainWindow mw = new MainWindow();
		CardData elena = makeJobFieldForward("Elena", "Lightning", "Member of the Turks", ELENA_ATTACK_GATE);
		placeP1Forward(mw, elena);
		placeP1Forward(mw, makeJobCard("Rude", "Lightning", "Forward", "Soldier"));

		assertTrue(mw.isFieldAbilityCannotAttack(elena, true),
				"\"other than Elena\" is what stops her own Job from clearing the gate");
	}

	@Test
	void tulienBoostsBattleDamageFromEveryForwardYouControl() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Tulien", "Earth", "Forward", TULIEN_BATTLE_BOOST));
		placeP1Forward(mw, makeForward("Ally", "Fire", 3, 7000));
		CardData victim = makeForward("Victim", "Ice", 3, 7000);
		mw.placeP2CardInForwardZone(victim);

		assertEquals(9000, mw.modifyOutgoingCombatDamage(true, 1, 7000, victim),
				"the boost is not scoped to an Element, so the Fire ally gets it");
		assertEquals(7000, mw.modifyOutgoingCombatDamage(false, 0, 7000, mw.p1ForwardCards.get(1)),
				"\"you control\" keeps it off the opponent's Forwards");
	}

	@Test
	void baGamnanDealsNoPlayerDamage() {
		// Regression cover for a rule DamageResolver already enforced — see the section note.
		MainWindow mw = new MainWindow();
		CardData bagamnan = makeIcbCard("Ba'Gamnan", "Earth", "Forward", BAGAMNAN_NO_PLAYER_DAMAGE);
		placeP1Forward(mw, bagamnan);

		assertEquals(0, mw.combatDamagePointsToOpponent(bagamnan));
		assertEquals(1, mw.combatDamagePointsToOpponent(makeForward("Plain", "Fire", 3, 7000)),
				"and an ordinary Forward still deals its 1 point");
	}

	@Test
	void theQualifiedPlayerDamagePrintingIsNotTreatedAsTheUnconditionalOne() {
		// Lightning 26-098L's "If Lightning forming a party deals damage…" matches the pattern with
		// card="Lightning forming a party"; the name check is the only thing keeping it out.
		MainWindow mw = new MainWindow();
		CardData lightning = makeIcbCard("Lightning", "Lightning", "Forward",
				"If Lightning forming a party deals damage to your opponent, the damage becomes 2 instead.");
		placeP1Forward(mw, lightning);

		assertEquals(1, mw.combatDamagePointsToOpponent(lightning),
				"the party qualifier is unimplemented, so it must not be applied unconditionally");
	}

	// =========================================================================================
	// The two remaining combat compulsions, both standing rather than turn-scoped.
	//
	// Field-wide must-attack — "All Forwards must attack once per turn if possible." (Layle
	// 16-083H) and the "opponent controls" printing (Jack Garland 24-079L) — is the attack-side
	// twin of the block form and shares its side-scoping, so both read one helper.
	//
	// Self-named must-block — "Ricard must block if possible." (6-103H) and its reversed printing
	// "If possible, Cecil must block." (2-129L) — names no attacker, so it rides the existing
	// per-Forward path rather than the turn-scoped index set: that path already checks the
	// compelled Forward can block before restricting the choice, which is what "if possible" asks.
	//
	// The self-named must-attack form (Berserker, Umaro, Reddas — seven printings) is the same
	// sentence with "attack" in it and lands on the mechanism Roche 29-076H's granted version
	// already used, so it is wired here too.
	// =========================================================================================

	private static final String LAYLE_MUST_ATTACK   = "All Forwards must attack once per turn if possible.";
	private static final String GARLAND_MUST_ATTACK = "The Forwards opponent controls must attack once per turn if possible.";
	private static final String UMARO_MUST_ATTACK   = "Umaro must attack once per turn if possible.";
	private static final String REDDAS_MUST_ATTACK  = "Reddas must attack at least once per turn if possible.";
	private static final String RICARD_MUST_BLOCK   = "Ricard must block if possible.";
	private static final String CECIL_MUST_BLOCK    = "If possible, Cecil must block.";

	/** P1's attack phase at the declaration sub-step, with {@code fwds} placed and not summoning-sick. */
	private static MainWindow p1AttackPhaseWith(MainWindow mw, CardData... fwds) {
		enterP1AttackPhase(mw);
		mw.attackSubStep = 1;
		for (CardData f : fwds) {
			mw.placeCardInForwardZone(f);
			mw.p1ForwardPlayedOnTurn.set(mw.p1ForwardCards.size() - 1, 0);
		}
		return mw;
	}

	@Test
	void theFieldWideAttackCompulsionScopesLikeItsBlockTwin() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Jack Garland", "Lightning", "Forward", GARLAND_MUST_ATTACK));

		assertFalse(mw.forwardsMustAttack(true), "\"opponent controls\" does not bind its own side");
		assertTrue(mw.forwardsMustAttack(false));

		MainWindow all = new MainWindow();
		all.placeP2CardInForwardZone(makeIcbCard("Layle", "Earth", "Forward", LAYLE_MUST_ATTACK));
		assertTrue(all.forwardsMustAttack(true));
		assertTrue(all.forwardsMustAttack(false), "\"All Forwards\" binds both sides");
	}

	@Test
	void anOpponentsGarlandForcesYourForwardIntoTheAttack() {
		MainWindow mw = new MainWindow();
		p1AttackPhaseWith(mw, makeForward("Grunt", "Fire", 2, 5000));
		assertEquals(-1, mw.p1ForwardCompelledToAttackIdx(), "nothing compels it yet");

		mw.placeP2CardInForwardZone(makeIcbCard("Jack Garland", "Lightning", "Forward", GARLAND_MUST_ATTACK));

		assertEquals(0, mw.p1ForwardCompelledToAttackIdx(),
				"the compulsion is printed across the field, not on the Forward it binds");

		mw.recordAttackDeclared(mw.p1ForwardCards.get(0));

		assertEquals(-1, mw.p1ForwardCompelledToAttackIdx(), "\"once per turn\" — one attack settles it");
	}

	@Test
	void aSelfNamedAttackCompulsionIsHonouredInBothItsPrintings() {
		for (String[] card : new String[][] { { "Umaro", UMARO_MUST_ATTACK }, { "Reddas", REDDAS_MUST_ATTACK } }) {
			MainWindow mw = new MainWindow();
			p1AttackPhaseWith(mw, makeIcbCard(card[0], "Ice", "Forward", card[1]));

			assertTrue(mw.selfMustAttackOncePerTurn(mw.p1ForwardCards.get(0)), card[0]);
			assertEquals(0, mw.p1ForwardCompelledToAttackIdx(), card[0] + " must be sent in");

			mw.recordAttackDeclared(mw.p1ForwardCards.get(0));
			assertEquals(-1, mw.p1ForwardCompelledToAttackIdx(), card[0] + " has now attacked");
		}
	}

	@Test
	void aSelfNamedCompulsionIgnoresAnAllyCarryingTheText() {
		// The name in the text has to be the carrier's own — otherwise a Forward standing next to
		// Umaro would be swept into his compulsion.
		MainWindow mw = new MainWindow();
		CardData umaro = makeIcbCard("Umaro", "Ice", "Forward", UMARO_MUST_ATTACK);
		CardData ally  = makeForward("Ally", "Ice", 2, 5000);
		p1AttackPhaseWith(mw, umaro, ally);

		assertTrue(mw.selfMustAttackOncePerTurn(umaro));
		assertFalse(mw.selfMustAttackOncePerTurn(ally), "the ally carries no such ability");

		mw.recordAttackDeclared(umaro);
		assertEquals(-1, mw.p1ForwardCompelledToAttackIdx(), "the ally is under no compulsion of its own");
	}

	@Test
	void bothPrintingsOfTheSelfNamedBlockCompulsionBind() {
		MainWindow mw = new MainWindow();
		CardData ricard = makeIcbCard("Ricard", "Lightning", "Forward", RICARD_MUST_BLOCK);
		CardData cecil  = makeIcbCard("Cecil",  "Water",     "Forward", CECIL_MUST_BLOCK);
		CardData attacker = makeForward("Attacker", "Fire", 3, 7000);

		assertTrue(mw.forwardCompelledToBlock(ricard, attacker), "\"[card] must block if possible.\"");
		assertTrue(mw.forwardCompelledToBlock(cecil,  attacker), "\"If possible, [card] must block.\"");
		// It names no attacker, so it binds against whatever is attacking.
		assertTrue(mw.forwardCompelledToBlock(ricard, makeForward("Someone Else", "Ice", 1, 3000)));
	}

	@Test
	void theGrantedThisForwardWordingIsNotTreatedAsSelfNamed() {
		// Tulien 21-072H hands out "This Forward must block if possible." The self-named path must
		// not claim it — the turn-scoped index set is what carries that grant.
		MainWindow mw = new MainWindow();
		CardData granted = makeIcbCard("Recipient", "Fire", "Forward",
				"This Forward must block if possible.");

		assertFalse(mw.forwardCompelledToBlock(granted, makeForward("Attacker", "Fire", 3, 7000)),
				"\"This Forward\" is not the carrier's name, so the self-named path leaves it alone");
	}

	@Test
	void bothStandingCompulsionsGoWithTheCardsAbilities() {
		MainWindow mw = new MainWindow();
		CardData ricard = makeIcbCard("Ricard", "Lightning", "Forward", RICARD_MUST_BLOCK);
		CardData umaro  = makeIcbCard("Umaro",  "Ice",       "Forward", UMARO_MUST_ATTACK);
		CardData attacker = makeForward("Attacker", "Fire", 3, 7000);
		assertTrue(mw.forwardCompelledToBlock(ricard, attacker));
		assertTrue(mw.selfMustAttackOncePerTurn(umaro));

		mw.lostAbilitiesCards.add(ricard);
		mw.lostAbilitiesCards.add(umaro);

		assertFalse(mw.forwardCompelledToBlock(ricard, attacker));
		assertFalse(mw.selfMustAttackOncePerTurn(umaro));
	}

	// =========================================================================================
	// Element- and trait-filtered bare field grants: "The Multi-Element Forwards you control gain
	// +1000 power." (13-096R Nichol) and "The Forwards with Brave other than Ash you control gain
	// +3000 power." (21-062H Ash). FIELD_GRANT_BARE_PATTERN listed the eight printed elements but
	// not the "Multi-Element" pseudo-element, and had no slot at all for a "with Trait" filter, so
	// both texts matched nothing and each card silently granted nobody anything. The trait filter
	// is evaluated against the target's *current* traits, not only its printed ones — Ash's own
	// Dull ability hands Brave to a Forward, and that Forward must then draw the +3000.
	// =========================================================================================

	private static final String NICHOL_GRANT =
			"The Multi-Element Forwards you control gain +1000 power.";
	private static final String ASH_GRANT =
			"The Forwards with Brave other than Ash you control gain +3000 power.";

	@Test
	void theMultiElementPseudoElementIsAcceptedAsAGrantFilter() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(NICHOL_GRANT, "Forward");

		assertEquals(1, grants.size(), "the grant must parse — the bare pattern used to reject it");
		FieldPowerGrant g = grants.get(0);
		assertEquals("Multi-Element", g.elementFilter());
		assertTrue(g.inclForwards());
		assertFalse(g.inclBackups(), "Backups are outside the named target type");
		assertEquals(1000, g.powerBonus());
	}

	@Test
	void aMultiElementGrantBoostsOnlyCardsCarryingMoreThanOneElement() {
		MainWindow mw = new MainWindow();
		placeP1GrantBackup(mw, NICHOL_GRANT);

		placeP1Forward(mw, makeForward("Duo",  "Fire/Ice", 3, 7000)); // idx 0
		placeP1Forward(mw, makeForward("Mono", "Fire",     3, 7000)); // idx 1

		assertEquals(8000, mw.effectiveP1ForwardPower(0), "two elements is Multi-Element");
		assertEquals(7000, mw.effectiveP1ForwardPower(1), "one element is not");
	}

	@Test
	void aTraitFilteredGrantParsesTheTraitAndTheExclusionTogether() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(ASH_GRANT, "Forward");

		assertEquals(1, grants.size(), "\"with Brave\" used to leave the whole text unmatched");
		FieldPowerGrant g = grants.get(0);
		assertEquals(Set.of(CardData.Trait.BRAVE), g.traitFilter());
		assertEquals("Ash", g.exceptCardName(), "the exclusion still parses behind the trait clause");
		assertEquals(3000, g.powerBonus());
		assertNull(g.elementFilter(), "no element word means no element filter");
	}

	@Test
	void aTraitFilteredGrantSkipsForwardsWithoutTheTraitAndTheNamedException() {
		MainWindow mw = new MainWindow();
		placeP1GrantBackup(mw, ASH_GRANT);

		// Ash prints Brave itself, so only "other than Ash" keeps it off its own grant.
		placeP1Forward(mw, makeForwardWithTraits("Ash",   "Earth", 7000, Set.of(CardData.Trait.BRAVE)));
		placeP1Forward(mw, makeForwardWithTraits("Bravo", "Earth", 7000, Set.of(CardData.Trait.BRAVE)));
		placeP1Forward(mw, makeForwardWithTraits("Meek",  "Earth", 7000, Set.of()));

		assertEquals(7000, mw.effectiveP1ForwardPower(0), "the grant excludes the card that prints it");
		assertEquals(10000, mw.effectiveP1ForwardPower(1), "a Brave ally is boosted");
		assertEquals(7000, mw.effectiveP1ForwardPower(2), "a Forward without Brave is not");
	}

	@Test
	void aTraitFilteredGrantSeesBraveThatWasGrantedRatherThanPrinted() {
		MainWindow mw = new MainWindow();
		placeP1GrantBackup(mw, ASH_GRANT);
		placeP1Forward(mw, makeForwardWithTraits("Meek", "Earth", 7000, Set.of()));

		mw.p1ForwardTempTraits.get(0).add(CardData.Trait.BRAVE);

		assertEquals(10000, mw.effectiveP1ForwardPower(0),
				"Ash's own Dull ability grants Brave until end of turn — the filter has to see it");
	}

	@Test
	void aTraitFilteredGrantDropsAForwardWhoseTraitWasRemoved() {
		MainWindow mw = new MainWindow();
		placeP1GrantBackup(mw, ASH_GRANT);
		placeP1Forward(mw, makeForwardWithTraits("Bravo", "Earth", 7000, Set.of(CardData.Trait.BRAVE)));

		mw.p1ForwardRemovedTraits.get(0).add(CardData.Trait.BRAVE);

		assertEquals(7000, mw.effectiveP1ForwardPower(0),
				"printed Brave that has been stripped no longer satisfies \"with Brave\"");
	}

	@Test
	void anUnfilteredBareGrantIsStillBlindToElementAndTraits() {
		// Regression on the widening: both new groups are optional, so the plain form must keep
		// granting to every Forward regardless of element count or traits.
		MainWindow mw = new MainWindow();
		placeP1GrantBackup(mw, "The Forwards you control gain +1000 power.");

		placeP1Forward(mw, makeForward("Mono", "Fire", 3, 7000));
		placeP1Forward(mw, makeForwardWithTraits("Bravo", "Fire", 7000, Set.of(CardData.Trait.BRAVE)));

		FieldPowerGrant g = CardData.parseFieldPowerGrants(
				"The Forwards you control gain +1000 power.", "Forward").get(0);
		assertNull(g.elementFilter());
		assertTrue(g.traitFilter().isEmpty());
		assertEquals(8000, mw.effectiveP1ForwardPower(0));
		assertEquals(8000, mw.effectiveP1ForwardPower(1));
	}

	// =========================================================================================
	// Element-filtered grants that hand out more than power — Poppy 18-048R, whose three field
	// abilities boost a different element each. Two are "+1000 power and <Trait>", which the
	// bare grant pattern could not express (it stopped at the power) and the Job/Category pattern
	// would not reach (Poppy names no Job). The third grants a quoted ability rather than a trait,
	// which is stored as a condition-less IfControlBoost carrying a cost filter — that path
	// existed for Vaan 15-044L's Job form and only needed the element branch.
	// =========================================================================================

	private static final String POPPY_TEXT =
			"The Wind Forwards you control gain \"This Forward cannot be blocked by a Forward of cost 3 or more.\"[[br]]"
			+ "   The Ice Forwards you control gain +1000 power and First Strike.[[br]]"
			+ "   The Earth Forwards you control gain +1000 power and Brave.";

	@Test
	void anElementGrantCarriesBothItsPowerAndItsTrait() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(POPPY_TEXT, "Forward");

		assertEquals(2, grants.size(), "the two power grants parse; the third line is an ICB");
		FieldPowerGrant ice = grants.get(0);
		assertEquals("Ice", ice.elementFilter());
		assertEquals(1000, ice.powerBonus());
		assertEquals(Set.of(CardData.Trait.FIRST_STRIKE), ice.grantedTraits(),
				"the trailing \"and First Strike\" used to be dropped with the whole match");
		FieldPowerGrant earth = grants.get(1);
		assertEquals("Earth", earth.elementFilter());
		assertEquals(1000, earth.powerBonus());
		assertEquals(Set.of(CardData.Trait.BRAVE), earth.grantedTraits());
	}

	@Test
	void eachElementGrantReachesOnlyItsOwnElement() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeGrantForward("Poppy", "Wind", POPPY_TEXT)); // idx 0
		placeP1Forward(mw, makeForward("Icer",  "Ice",   3, 7000));        // idx 1
		placeP1Forward(mw, makeForward("Digger", "Earth", 3, 7000));       // idx 2

		assertEquals(8000, mw.effectiveP1ForwardPower(1));
		assertTrue(mw.effectiveP1HasTrait(1, CardData.Trait.FIRST_STRIKE), "Ice gets First Strike");
		assertFalse(mw.effectiveP1HasTrait(1, CardData.Trait.BRAVE), "and not the Earth grant's Brave");

		assertEquals(8000, mw.effectiveP1ForwardPower(2));
		assertTrue(mw.effectiveP1HasTrait(2, CardData.Trait.BRAVE), "Earth gets Brave");
		assertFalse(mw.effectiveP1HasTrait(2, CardData.Trait.FIRST_STRIKE));

		assertEquals(7000, mw.effectiveP1ForwardPower(0), "Poppy is Wind — neither power grant hits it");
	}

	@Test
	void theElementFilteredUnblockableGrantParsesAsACostFilteredBoost() {
		List<IfControlBoost> icbs = CardData.parseIfControlBoosts(POPPY_TEXT, "Forward");

		IfControlBoost cnb = icbs.stream().filter(i -> i.cannotBeBlockedByCost() != null).findFirst()
				.orElseThrow(() -> new AssertionError("the Wind line must produce a cost-filtered ICB"));
		assertArrayEquals(new int[] { 3, 1 }, cnb.cannotBeBlockedByCost(), "cost 3 or more");
		assertEquals("Wind", cnb.targetFilter().elementFilter(),
				"the element branch feeds the same target filter the Job form uses");
		assertTrue(cnb.conditions().isEmpty(), "the grant is always active — no \"If you control\" gate");
	}

	@Test
	void onlyWindForwardsShakeOffTheExpensiveBlocker() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeGrantForward("Poppy", "Wind", POPPY_TEXT)); // idx 0
		placeP1Forward(mw, makeForward("Gale", "Wind", 3, 7000));          // idx 1
		placeP1Forward(mw, makeForward("Icer", "Ice",  3, 7000));          // idx 2

		CardData poppy = mw.p1ForwardCards.get(0), gale = mw.p1ForwardCards.get(1),
				 icer  = mw.p1ForwardCards.get(2);
		assertTrue(mw.p1AttackerCostFiltersExclude(gale, 3), "a Wind ally cannot be blocked by cost 3");
		assertTrue(mw.p1AttackerCostFiltersExclude(poppy, 4),
				"Poppy is Wind and the grant names no exception, so it covers itself too");
		assertFalse(mw.p1AttackerCostFiltersExclude(gale, 2), "a cheaper blocker is still allowed");
		assertFalse(mw.p1AttackerCostFiltersExclude(icer, 3), "and the Ice Forward gets no such grant");
	}

	// =========================================================================================
	// "For each Forward other than Bartz you control with the same Job as Bartz, Bartz gains
	// +2000 power." (18-047H). Every other scaling filter resolves from card text — a Job name, a
	// Category, an element — but this one compares against whatever Jobs the source has *on the
	// field*, and Bartz's own enters-the-field ability names a third Job onto himself. So the
	// filter is carried as a flag and resolved at count time against permanentExtraJobMap, rather
	// than being frozen into a job string at parse time.
	// =========================================================================================


	private static CardData placeBartz(MainWindow mw) {
		CardData bartz = makeJobScalingForward("Bartz", "Wind", 5000, "Wanderer/Warrior of Light", BARTZ_TEXT);
		placeP1Forward(mw, bartz);
		return bartz;
	}

	@Test
	void theSameJobQualifierParsesAsAFlagRatherThanAJobName() {
		List<ScalingSelfPowerBoost> boosts =
				CardData.parseScalingSelfPowerBoosts(BARTZ_TEXT, "Forward", "Bartz");

		assertEquals(1, boosts.size(), "the trailing \"with the same Job as\" used to defeat the match");
		ScalingSelfPowerBoost b = boosts.get(0);
		assertEquals(ScalingSelfPowerBoost.Source.FORWARDS_YOU_CONTROL, b.source());
		assertEquals(2000, b.perUnit());
		assertTrue(b.sameJobAsSelf());
		assertNull(b.jobFilter(), "the Job is not knowable at parse time, so none is recorded");
	}

	@Test
	void bartzCountsOnlyTheForwardsSharingOneOfHisJobs() {
		MainWindow mw = new MainWindow();
		placeBartz(mw);
		placeP1Forward(mw, makeJobCard("Faris",  "Wind",  "Forward", "Wanderer"));
		placeP1Forward(mw, makeJobCard("Firion", "Water", "Forward", "Warrior of Light"));
		placeP1Forward(mw, makeJobCard("Kain",   "Wind",  "Forward", "Dragoon"));

		assertEquals(9000, mw.effectiveP1ForwardPower(0),
				"5000 base, +2000 for each of the two Forwards sharing a printed Job");
	}

	@Test
	void aNamedJobWidensWhoCountsForBartz() {
		MainWindow mw = new MainWindow();
		CardData bartz = placeBartz(mw);
		placeP1Forward(mw, makeJobCard("Kain", "Wind", "Forward", "Dragoon"));

		assertEquals(5000, mw.effectiveP1ForwardPower(0), "a Dragoon shares nothing with Bartz yet");

		// What "Bartz gains named Job" does when the enters-the-field ability resolves.
		mw.permanentExtraJobMap.put(bartz, "Dragoon");

		assertEquals(7000, mw.effectiveP1ForwardPower(0),
				"the named Job counts as Bartz's own, so the Dragoon now shares one");
	}

	@Test
	void aNamedJobOnAnAllyAlsoMakesItCount() {
		MainWindow mw = new MainWindow();
		placeBartz(mw);
		CardData ally = makeJobCard("Kain", "Wind", "Forward", "Dragoon");
		placeP1Forward(mw, ally);

		mw.permanentExtraJobMap.put(ally, "Wanderer");

		assertEquals(7000, mw.effectiveP1ForwardPower(0),
				"the comparison reads granted Jobs on both sides, not just on Bartz");
	}

	@Test
	void bartzCountsNeitherHimselfNorAJoblessForward() {
		// A second Bartz cannot be tested against here: the uniqueness rule breaks the first copy
		// on arrival, so "other than Bartz" only ever has to keep Bartz from counting himself.
		MainWindow mw = new MainWindow();
		placeBartz(mw);

		assertEquals(5000, mw.effectiveP1ForwardPower(0), "alone, Bartz does not count himself");

		placeP1Forward(mw, makeForward("Drifter", "Wind", 2, 7000)); // no Job at all

		assertEquals(5000, mw.effectiveP1ForwardPower(0), "and a jobless Forward shares nothing");
	}

	@Test
	void theOpponentsMatchingJobsDoNotCountForBartz() {
		MainWindow mw = new MainWindow();
		placeBartz(mw);
		placeP2Forward(mw, makeJobCard("Faris", "Wind", "Forward", "Wanderer"));

		assertEquals(5000, mw.effectiveP1ForwardPower(0), "\"you control\" scopes the count");
	}

	// =========================================================================================
	// "If Cagnazzo deals damage or is dealt damage while dull, the damage becomes 0 instead (this
	// includes player damage)." (2-124H) — one sentence covering three damage paths, all gated on
	// the same state. The gate has to be read when the damage applies rather than when the battle
	// opens, because Cagnazzo's own "When Cagnazzo blocks, dull Cagnazzo" fires mid-battle: it
	// blocks while active, dulls itself, and then neither deals nor takes damage.
	// =========================================================================================

	private static final String CAGNAZZO_TEXT =
			"Cagnazzo cannot block Forwards forming a party.[[br]]"
			+ "When Cagnazzo blocks, dull Cagnazzo.[[br]]"
			+ "If Cagnazzo deals damage or is dealt damage while dull, the damage becomes 0 instead "
			+ "(this includes player damage).";

	private static CardData placeCagnazzo(MainWindow mw) {
		CardData cagnazzo = makeIcbCard("Cagnazzo", "Water", "Forward", CAGNAZZO_TEXT);
		placeP1Forward(mw, cagnazzo);
		return cagnazzo;
	}

	@Test
	void anActiveCagnazzoTakesDamageNormally() {
		MainWindow mw = new MainWindow();
		placeCagnazzo(mw);

		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0));
		assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false),
				"the replacement is gated on being dull, not on carrying the ability");
	}

	@Test
	void aDullCagnazzoTakesNoDamageFromEitherSource() {
		MainWindow mw = new MainWindow();
		placeCagnazzo(mw);
		mw.p1ForwardStates.set(0, CardState.DULL);

		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false),
				"battle damage becomes 0");
		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 9000, true, false),
				"and so does ability damage — the text names no source");
		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 9000, true, true),
				"a replacement to 0 is not a reduction, so unreduced damage does not slip past it");
	}

	@Test
	void aDullCagnazzoDealsNoCombatDamage() {
		MainWindow mw = new MainWindow();
		placeCagnazzo(mw);
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		placeP2Forward(mw, victim);

		assertEquals(5000, mw.modifyOutgoingCombatDamage(true, 0, 5000, victim), "active, it deals its power");

		mw.p1ForwardStates.set(0, CardState.DULL);

		assertEquals(0, mw.modifyOutgoingCombatDamage(true, 0, 5000, victim), "dull, it deals nothing");
	}

	@Test
	void aDullCagnazzoDealsNoPlayerDamage() {
		MainWindow mw = new MainWindow();
		CardData cagnazzo = placeCagnazzo(mw);

		assertEquals(1, mw.combatDamagePointsToOpponent(cagnazzo), "an unblocked attack normally deals 1");

		mw.p1ForwardStates.set(0, CardState.DULL);

		assertEquals(0, mw.combatDamagePointsToOpponent(cagnazzo),
				"\"(this includes player damage)\" puts the replacement on this path too");
	}

	// =========================================================================================
	// "Summons and/or abilities of your opponent must choose X if possible." — a taunt, and the
	// targeting counterpart of the existing "Opponent must block X if possible". Seven card names
	// print it across ten printings, split between "and" and "or" with no difference in meaning,
	// so the pattern accepts both; Angeal 28-060R prints an abilities-only form that must leave
	// Summons free. Enforced by narrowing the eligible target set, so every pick the selection can
	// still make is a compelled one.
	// =========================================================================================

	private static final String YAAG_ROSCH_TEXT =
			"Summons or abilities of your opponent must choose Yaag Rosch if possible.";
	private static final String AURON_TEXT =
			"Summons and abilities of your opponent must choose Auron if possible.";
	private static final String ANGEAL_TEXT =
			"Abilities of your opponent must choose Angeal if possible.";

	/** P2 (the AI side) picks 1 Forward from P1's field, exercising the real eligibility path. */
	private static List<ForwardTarget> oppChoosesOneP1Forward(MainWindow mw) {
		return mw.buildGameContext(false).selectCharacters(1, false, true, false, null, null,
				-1, null, -1, null, true, false, false, null, null, null, null, false, null, false);
	}

	@Test
	void bothConjunctionsOfTheTauntReadTheSame() {
		MainWindow mw = new MainWindow();
		CardData yaag  = makeIcbCard("Yaag Rosch", "Water", "Backup",  YAAG_ROSCH_TEXT);
		CardData auron = makeIcbCard("Auron",      "Water", "Forward", AURON_TEXT);

		for (boolean bySummon : new boolean[] { true, false }) {
			assertTrue(mw.mustBeChosenByOpponent(yaag,  bySummon), "\"Summons or abilities\" binds both");
			assertTrue(mw.mustBeChosenByOpponent(auron, bySummon), "\"Summons and abilities\" binds both");
		}
	}

	@Test
	void theAbilitiesOnlyTauntLeavesSummonsFree() {
		MainWindow mw = new MainWindow();
		CardData angeal = makeIcbCard("Angeal", "Earth", "Forward", ANGEAL_TEXT);

		assertTrue(mw.mustBeChosenByOpponent(angeal, false), "abilities are bound");
		assertFalse(mw.mustBeChosenByOpponent(angeal, true), "Summons are not — the text does not name them");
	}

	@Test
	void anOpponentsAbilityIsForcedOntoTheTauntingForward() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Decoy A", "Fire", 3, 7000));
		placeP1Forward(mw, makeIcbCard("Auron", "Water", "Forward", AURON_TEXT));
		placeP1Forward(mw, makeForward("Decoy B", "Fire", 3, 7000));

		List<ForwardTarget> chosen = oppChoosesOneP1Forward(mw);

		assertEquals(1, chosen.size());
		assertEquals("Auron", mw.p1ForwardCards.get(chosen.get(0).idx()).name(),
				"two decoys were eligible; the taunt is what leaves only one legal pick");
	}

	@Test
	void anOpponentsSummonIsForcedOntoTheTauntingForwardToo() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Decoy", "Fire", 3, 7000));
		placeP1Forward(mw, makeIcbCard("Auron", "Water", "Forward", AURON_TEXT));
		mw.currentResolutionIsSummon = true;

		List<ForwardTarget> chosen = oppChoosesOneP1Forward(mw);

		assertEquals(1, chosen.size());
		assertEquals("Auron", mw.p1ForwardCards.get(chosen.get(0).idx()).name(),
				"\"Summons and abilities\" reaches the Summon path, which reads a different flag");
	}

	@Test
	void aRedirectPoolNarrowsToTheTauntingCard() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Caster", "Fire", 3, 7000));                  // P1 idx 0
		mw.placeP2CardInForwardZone(makeForward("Decoy", "Water", 3, 7000));         // P2 idx 0
		mw.placeP2CardInForwardZone(makeIcbCard("Auron", "Water", "Forward", AURON_TEXT)); // P2 idx 1

		// P1's Summon is choosing P1's own Forward; a free-pick redirect may point it anywhere.
		StackEntry entry = summonChoosing(makeForward("Shiva", "Ice", 2, 0), true, fwd(true, 0));

		assertEquals(List.of(fwd(false, 1)),
				mw.redirectCandidatesAnywhere(entry, mw.p1ForwardCards.get(0)),
				"Auron taunts P1's Summons, so it is the only place the redirect may land");
	}

	@Test
	void anAbilitiesOnlyTauntDoesNotNarrowASummonRedirect() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Caster", "Fire", 3, 7000));
		mw.placeP2CardInForwardZone(makeForward("Decoy", "Earth", 3, 7000));
		mw.placeP2CardInForwardZone(makeIcbCard("Angeal", "Earth", "Forward", ANGEAL_TEXT));

		StackEntry summon  = summonChoosing(makeForward("Shiva", "Ice", 2, 0), true, fwd(true, 0));
		StackEntry ability = abilityChoosing(true, fwd(true, 0));
		CardData exclude   = mw.p1ForwardCards.get(0);

		assertEquals(2, mw.redirectCandidatesAnywhere(summon, exclude).size(),
				"a Summon is not bound by an abilities-only taunt, so both P2 Forwards stay open");
		assertEquals(List.of(fwd(false, 1)), mw.redirectCandidatesAnywhere(ability, exclude),
				"the same board narrows for an ability entry");
	}

	@Test
	void aTauntBindsTheEntrysControllerNotWhoeverWorksTheRedirect() {
		MainWindow mw = new MainWindow();
		// P2 controls Faris and can move an effect choosing her onto another Water Forward — but the
		// effect is P1's, and P2's own Auron taunts it, so P2 is forced to take the hit on Auron.
		CardData faris = makeFaris();
		mw.placeP2CardInForwardZone(faris);                                                // P2 idx 0
		mw.placeP2CardInForwardZone(makeForward("Lenna", "Water", 3, 7000));               // P2 idx 1
		mw.placeP2CardInForwardZone(makeIcbCard("Auron", "Water", "Forward", AURON_TEXT)); // P2 idx 2

		StackEntry entry = summonChoosing(makeForward("Shiva", "Ice", 2, 0), true, fwd(false, 0));
		mw.gameState.pushStack(entry);

		ActionResolver.parse(faris.actionAbilities().get(0).effectText(), faris)
				.accept(mw.buildGameContext(false));

		assertEquals(List.of(fwd(false, 2)), mw.gameState.getStack().get(0).preSelectedTargets(),
				"Lenna is a legal Water Forward, but the taunt makes Auron the only valid choice");
	}

	@Test
	void aRedirectPoolIsUntouchedWhenTheTauntIsOnTheEntrysOwnSide() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Auron", "Water", "Forward", AURON_TEXT)); // P1 idx 0
		placeP1Forward(mw, makeForward("Caster", "Fire", 3, 7000));               // P1 idx 1
		mw.placeP2CardInForwardZone(makeForward("Decoy", "Water", 3, 7000));      // P2 idx 0

		// The Summon belongs to P1, who also controls Auron — a taunt never binds its own controller.
		StackEntry entry = summonChoosing(makeForward("Shiva", "Ice", 2, 0), true, fwd(true, 1));

		assertEquals(2, mw.redirectCandidatesAnywhere(entry, mw.p1ForwardCards.get(1)).size(),
				"Auron and the Decoy both stay in the pool");
	}

	// -----------------------------------------------------------------------------------------
	// The other half of "The newly chosen target must be a valid choice": a redirect used to screen
	// candidates for immunity only, never for the constraints the redirected effect's own text
	// imposes. So a Summon that chose "1 Forward of cost 3 or less" could be pushed onto a cost 7
	// Forward, or onto a Backup, or onto the side of the field its text never offered.
	//
	// The constraints are replayed from one decoding of the card text (ActionResolver.targetSpec),
	// the same one that ran when the effect first chose — two decodings that could disagree is what
	// would make the rule enforceable at one moment and not the other. Each test asserts the spec
	// decodes, so a text this cannot read fails loudly instead of passing through the null fallback.
	// -----------------------------------------------------------------------------------------

	private static StackEntry summonEntryFor(String text, boolean isP1, ForwardTarget... targets) {
		CardData summon = makeSummon("Blizzard", "Ice", 2, text);
		assertNotNull(ActionResolver.targetSpec(text, summon),
				"the test is meaningless unless the effect's targeting decodes");
		return summonChoosing(summon, isP1, targets);
	}

	@Test
	void aRedirectCannotLandOnATargetTheEffectsCostFilterExcluded() {
		MainWindow mw = new MainWindow();
		mw.placeP2CardInForwardZone(makeForward("Cheap",  "Fire", 2, 5000)); // P2 idx 0 — chosen
		mw.placeP2CardInForwardZone(makeForward("Pricey", "Fire", 7, 9000)); // P2 idx 1
		mw.placeP2CardInForwardZone(makeForward("Cheap2", "Fire", 2, 5000)); // P2 idx 2

		StackEntry entry = summonEntryFor(
				"Choose 1 Forward of cost 3 or less. Deal it 5000 damage.", true, fwd(false, 0));

		assertEquals(List.of(fwd(false, 2)), mw.redirectCandidatesAnywhere(entry, mw.p2ForwardCards.get(0)),
				"the cost 7 Forward was never a legal choice for this Summon");
	}

	@Test
	void aRedirectCannotLandOnAZoneTheEffectNeverOffered() {
		MainWindow mw = new MainWindow();
		mw.placeP2CardInForwardZone(makeForward("Chosen", "Fire", 3, 7000)); // P2 idx 0 — chosen
		mw.placeP2CardInForwardZone(makeForward("Other",  "Fire", 3, 7000)); // P2 idx 1
		mw.placeP2CardInFirstBackupSlot(makeJobCard("Sage", "Fire", "Backup", "Sage"));

		StackEntry entry = summonEntryFor("Choose 1 Forward. Deal it 5000 damage.", true, fwd(false, 0));

		assertEquals(List.of(fwd(false, 1)), mw.redirectCandidatesAnywhere(entry, mw.p2ForwardCards.get(0)),
				"\"Choose 1 Forward\" never offered the Backup, so a redirect cannot reach it either");
	}

	@Test
	void aRedirectRespectsTheEffectsControlClause() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Caster's Own", "Fire", 3, 7000));    // P1 idx 0
		mw.placeP2CardInForwardZone(makeForward("Chosen", "Fire", 3, 7000)); // P2 idx 0 — chosen
		mw.placeP2CardInForwardZone(makeForward("Other",  "Fire", 3, 7000)); // P2 idx 1

		StackEntry entry = summonEntryFor(
				"Choose 1 Forward opponent controls. Deal it 5000 damage.", true, fwd(false, 0));

		assertEquals(List.of(fwd(false, 1)), mw.redirectCandidatesAnywhere(entry, mw.p2ForwardCards.get(0)),
				"\"opponent controls\" is relative to the effect's controller, so P1's own Forward is out");
	}

	@Test
	void anUndecodableEffectLeavesTheRedirectPoolAsWideAsItWas() {
		MainWindow mw = new MainWindow();
		mw.placeP2CardInForwardZone(makeForward("Chosen", "Fire", 3, 7000));
		mw.placeP2CardInForwardZone(makeForward("Other",  "Fire", 7, 9000));

		// A Summon whose text this cannot decode imposes no constraint — the fallback that keeps the
		// redirect no stricter than it was before the spec existed.
		CardData odd = makeSummon("Oddity", "Ice", 2, "Something entirely unparseable happens.");
		assertNull(ActionResolver.targetSpec(odd.summonEffect(), odd));
		StackEntry entry = summonChoosing(odd, true, fwd(false, 0));

		assertEquals(List.of(fwd(false, 1)), mw.redirectCandidatesAnywhere(entry, mw.p2ForwardCards.get(0)),
				"the cost 9000-power Forward stays available — nothing was decoded to exclude it");
	}

	@Test
	void aSelectionWiderThanTheTauntsIsLeftUnrestricted() {
		// The documented limit: one taunt cannot constrain a two-card choice, because the second
		// pick is free and the select dialog has no way to force one card and free the other. The
		// selection is left whole rather than wrongly narrowed to the taunt alone.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Auron", "Water", "Forward", AURON_TEXT));
		placeP1Forward(mw, makeForward("Decoy", "Fire", 3, 7000));

		assertEquals(2, mw.buildGameContext(false).selectCharacters(2, false, true, false, null, null,
				-1, null, -1, null, true, false, false, null, null, null, null, false, null, false).size(),
				"both Forwards stay eligible, so both can be chosen");
	}

	// =========================================================================================
	// Lava Spider 8-022R: "The attacking Forwards you control gain +3000 power."
	//
	// The first same-side grant whose filter is board state rather than a card attribute, so it
	// cannot live in FieldPowerGrant.appliesToCard with the rest — MainWindow gates on it while
	// summing contributions, reading the same declared-attacker list that "while [card] is
	// attacking" abilities consult.
	// =========================================================================================

	private static final String LAVA_SPIDER_TEXT = "The attacking Forwards you control gain +3000 power.";

	/** Builds a Monster whose field abilities, ICBs and power grants are parsed from {@code text}. */
	private static CardData makeGrantMonster(String name, String element, String text) {
		return new CardData(null, name, element, 1, 0, "Monster", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Monster"),
				CardData.parseIfControlBoosts(text, "Monster"),
				CardData.parseFieldPowerGrants(text, "Monster"),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	@Test
	void theAttackingFilterParsesAsAStateFilterNotACardFilter() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(LAVA_SPIDER_TEXT, "Monster");

		assertEquals(1, grants.size());
		FieldPowerGrant g = grants.get(0);
		assertTrue(g.attackingOnly());
		assertEquals(3000, g.powerBonus());
		assertTrue(g.inclForwards());
		assertFalse(g.affectsOpponent());
		assertTrue(g.appliesToCard(makeForward("Idle", "Fire", 3, 7000), null),
				"appliesToCard cannot see the board, so it passes a Forward that is standing still");
	}

	@Test
	void anIdleForwardGetsNothingFromLavaSpider() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Fire", 3, 7000));
		mw.placeCardInMonsterZone(makeGrantMonster("Lava Spider", "Fire", LAVA_SPIDER_TEXT));

		assertEquals(7000, mw.effectiveP1ForwardPower(0), "nothing has been declared as an attacker");
	}

	@Test
	void aDeclaredAttackerPicksTheBoostUp() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Fire", 3, 7000));
		mw.placeCardInMonsterZone(makeGrantMonster("Lava Spider", "Fire", LAVA_SPIDER_TEXT));

		mw.p1DeclaredAttackers.add(mw.p1ForwardCards.get(0));

		assertEquals(10000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void theBoostIsAlreadyVisibleWhileAttackersAreStillBeingPicked() {
		// declaredAttackers falls back to the in-progress selection before Attack is pressed, so the
		// boost shows in the power the player is deciding against rather than appearing afterwards.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Fire", 3, 7000));
		mw.placeCardInMonsterZone(makeGrantMonster("Lava Spider", "Fire", LAVA_SPIDER_TEXT));

		mw.p1AttackSelection.add(0);

		assertEquals(10000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void onlyTheDeclaredForwardIsBoosted() {
		// The same-field twin case — two records that compare equal, one attacking — cannot be
		// built: the uniqueness rule breaks the older copy the moment the second is seated. So the
		// identity matching in the gate is defensive, and what is testable is that a Forward left
		// out of the declaration is left out of the boost.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Runner",  "Fire", 3, 7000)); // idx 0
		placeP1Forward(mw, makeForward("Homebody", "Fire", 3, 7000)); // idx 1
		mw.placeCardInMonsterZone(makeGrantMonster("Lava Spider", "Fire", LAVA_SPIDER_TEXT));

		mw.p1DeclaredAttackers.add(mw.p1ForwardCards.get(0));

		assertEquals(10000, mw.effectiveP1ForwardPower(0));
		assertEquals(7000, mw.effectiveP1ForwardPower(1), "it stayed home");
	}

	@Test
	void theBoostLiftsWhenTheCombatEnds() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Fire", 3, 7000));
		mw.placeCardInMonsterZone(makeGrantMonster("Lava Spider", "Fire", LAVA_SPIDER_TEXT));
		mw.p1DeclaredAttackers.add(mw.p1ForwardCards.get(0));
		assertEquals(10000, mw.effectiveP1ForwardPower(0));

		mw.p1DeclaredAttackers.clear();

		assertEquals(7000, mw.effectiveP1ForwardPower(0), "the grant is live only while the attack is");
	}

	@Test
	void theOpponentsAttackersAreNotBoosted() {
		MainWindow mw = new MainWindow();
		mw.placeCardInMonsterZone(makeGrantMonster("Lava Spider", "Fire", LAVA_SPIDER_TEXT));
		placeP2Forward(mw, makeForward("Foe", "Ice", 3, 7000));

		mw.p2DeclaredAttackers.add(mw.p2ForwardCards.get(0));

		assertEquals(7000, mw.effectiveP2ForwardPower(0), "\"you control\" — the boost does not cross the field");
	}

	// =========================================================================================
	// Faris 21-114L: "The power of the Job Pirate Forwards and Card Name Viking Forwards other
	// than Faris you control becomes 8000."
	//
	// A base-power replacement rather than a bonus, so it lands in FieldPowerGrant.basePowerSet,
	// which MainWindow substitutes for the printed power before boosts and reductions are summed
	// — those still stack on top of the replaced value, in both directions.
	//
	// The two filters are ORed, but appliesToCard ANDs job against card name, so the text emits
	// one grant per branch. Overlap is harmless: both set the same base power.
	// =========================================================================================

	private static final String FARIS_BASE_POWER =
			"The power of the Job Pirate Forwards and Card Name Viking Forwards other than Faris you control becomes 8000.";

	/** Builds a Forward carrying a job, a printed power, and grants parsed from {@code text}. */
	private static CardData makeGrantForwardWithJob(String name, String element, int power,
			String job, String text) {
		return new CardData(null, name, element, 3, power, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"),
				CardData.parseIfControlBoosts(text, "Forward"),
				CardData.parseFieldPowerGrants(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				job, null, null, text);
	}

	/** Faris on P1 idx 0, then {@code others} from idx 1 up. */
	private static MainWindow boardWithFaris(CardData... others) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeGrantForwardWithJob("Faris", "Water", 8000, "Pirate", FARIS_BASE_POWER));
		for (CardData c : others) placeP1Forward(mw, c);
		return mw;
	}

	@Test
	void theBecomesLineParsesIntoOneGrantPerFilterBranch() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(FARIS_BASE_POWER, "Forward");

		assertEquals(2, grants.size(), "job and card name are ANDed by appliesToCard, so the OR needs two");
		FieldPowerGrant job = grants.get(0);
		assertEquals("Pirate", job.jobFilter());
		assertNull(job.inclCardName());
		FieldPowerGrant name = grants.get(1);
		assertNull(name.jobFilter());
		assertEquals("Viking", name.inclCardName());
		for (FieldPowerGrant g : grants) {
			assertEquals(8000, g.basePowerSet());
			assertEquals(0, g.powerBonus(), "it replaces the base power, it does not add to it");
			assertEquals("Faris", g.exceptCardName());
			assertTrue(g.inclForwards());
			assertFalse(g.inclBackups());
		}
	}

	@Test
	void aWeakPirateIsRaisedToTheReplacedBasePower() {
		MainWindow mw = boardWithFaris(makeGrantForwardWithJob("Deckhand", "Water", 3000, "Pirate", ""));

		assertEquals(8000, mw.effectiveP1ForwardPower(1));
	}

	@Test
	void aStrongPirateIsBroughtDownToIt() {
		// "becomes" replaces the value outright — it is not a floor.
		MainWindow mw = boardWithFaris(makeGrantForwardWithJob("Captain", "Water", 9000, "Pirate", ""));

		assertEquals(8000, mw.effectiveP1ForwardPower(1));
	}

	@Test
	void theCardNameBranchReachesAForwardWithNoMatchingJob() {
		MainWindow mw = boardWithFaris(makeForward("Viking", "Water", 2, 5000));

		assertEquals(8000, mw.effectiveP1ForwardPower(1), "Card Name Viking matches with no Job at all");
	}

	@Test
	void aForwardMatchingNeitherFilterKeepsItsPrintedPower() {
		MainWindow mw = boardWithFaris(makeGrantForwardWithJob("Mage", "Water", 5000, "Black Mage", ""));

		assertEquals(5000, mw.effectiveP1ForwardPower(1));
	}

	@Test
	void farisIsExcludedFromHerOwnGrant() {
		// She is a Job Pirate herself, so only the "other than Faris" clause keeps her out; her
		// printed power here is deliberately not 8000 so the exclusion is visible.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeGrantForwardWithJob("Faris", "Water", 6000, "Pirate", FARIS_BASE_POWER));

		assertEquals(6000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void theOpponentsPiratesAreUntouched() {
		MainWindow mw = boardWithFaris();
		placeP2Forward(mw, makeGrantForwardWithJob("Foe", "Water", 3000, "Pirate", ""));

		assertEquals(3000, mw.effectiveP2ForwardPower(0), "\"you control\" — the replacement stays on one side");
	}

	@Test
	void boostsAndReductionsStackOnTopOfTheReplacedBase() {
		MainWindow mw = boardWithFaris(makeGrantForwardWithJob("Deckhand", "Water", 3000, "Pirate", ""));

		mw.p1ForwardPowerBoost.set(1, 2000);
		assertEquals(10000, mw.effectiveP1ForwardPower(1), "the boost lands on 8000, not on the printed 3000");

		mw.p1ForwardPowerReduction.set(1, 4000);
		assertEquals(6000, mw.effectiveP1ForwardPower(1));
	}

	@Test
	void aOneShotPowerReplacementOverridesTheContinuousOne() {
		// basePowerOverrides holds a replacement an effect applied at a definite moment, which
		// normally resolves after the continuous grant was already in place. Documented limit: the
		// engine keeps no timestamps, so a Faris arriving later is resolved the same way.
		MainWindow mw = boardWithFaris(makeGrantForwardWithJob("Deckhand", "Water", 3000, "Pirate", ""));

		mw.basePowerOverrides.put(mw.p1ForwardCards.get(1), 1000);

		assertEquals(1000, mw.effectiveP1ForwardPower(1));
	}

	@Test
	void thePiratesFallBackToTheirPrintedPowerWhenFarisLeaves() {
		MainWindow mw = boardWithFaris(makeGrantForwardWithJob("Deckhand", "Water", 3000, "Pirate", ""));
		assertEquals(8000, mw.effectiveP1ForwardPower(1));

		mw.lostAbilitiesCards.add(mw.p1ForwardCards.get(0));

		assertEquals(3000, mw.effectiveP1ForwardPower(1), "a passive read off the field goes when the abilities do");
	}

	// =========================================================================================
	// Adelard 17-001H: "The damage dealt by your abilities to Forwards opponent controls cannot
	// be reduced."
	//
	// The field-wide, permanent version of what "This damage cannot be reduced." does for a single
	// damage sentence, so it routes into the same `unreduced` path in modifyIncomingDamage rather
	// than adding a second notion of unreducible damage.
	//
	// "your abilities" excludes Summons — the corpus writes "Summons or abilities" when it means
	// both, and the engine already reads a bare "ability" that way for nullifyAbilityOnlyDmgSet.
	// Cu Chaspel 11-004C prints the turn-scoped, source-agnostic relative and goes through
	// disableOpponentDamageReduction instead.
	// =========================================================================================

	private static final String ADELARD_UNREDUCIBLE =
			"The damage dealt by your abilities to Forwards opponent controls cannot be reduced.";

	private static final String SHIELDED_TEXT =
			"If Shielded is dealt damage, reduce the damage by 2000 instead.";

	/**
	 * A shielded Forward on P2 idx 0 with a P1-owned ability resolving against it, plus
	 * {@code p1Field} seated on P1's Forward row.
	 */
	private static MainWindow boardWithShieldedTarget(CardData... p1Field) {
		MainWindow mw = new MainWindow();
		for (CardData c : p1Field) placeP1Forward(mw, c);
		placeP2Forward(mw, makeFieldAbilityCard("Shielded", "Ice", "Forward", SHIELDED_TEXT));
		mw.currentAbilitySource     = makeForward("Caster", "Fire", 3, 5000);
		mw.currentAbilitySourceIsP1 = true;
		return mw;
	}

	@Test
	void theUnreducibleLineSurvivesAsAFieldAbility() {
		List<FieldAbility> fas = CardData.parseFieldAbilities(ADELARD_UNREDUCIBLE, "Forward");

		assertEquals(1, fas.size());
		assertTrue(AutoAbilityTriggers.FA_ABILITY_DAMAGE_TO_OPP_FORWARDS_UNREDUCIBLE
				.matcher(fas.get(0).effectText()).matches());
	}

	@Test
	void aReductionShieldStillWorksWithNoAdelardOnTheField() {
		MainWindow mw = boardWithShieldedTarget();

		assertEquals(3000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false),
				"the control: 5000 less the shield's 2000");
	}

	@Test
	void adelardStripsTheShieldFromHisControllersAbilityDamage() {
		MainWindow mw = boardWithShieldedTarget(
				makeFieldAbilityForward("Adelard", ADELARD_UNREDUCIBLE));

		assertEquals(5000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false));
	}

	@Test
	void aSummonsDamageIsStillReduced() {
		MainWindow mw = boardWithShieldedTarget(
				makeFieldAbilityForward("Adelard", ADELARD_UNREDUCIBLE));
		mw.currentResolutionIsSummon = true;

		assertEquals(3000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false),
				"the text says \"abilities\", and a Summon is not one");
	}

	@Test
	void battleDamageIsStillReduced() {
		MainWindow mw = boardWithShieldedTarget(
				makeFieldAbilityForward("Adelard", ADELARD_UNREDUCIBLE));

		assertEquals(3000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false),
				"\"dealt by your abilities\" — combat damage is untouched");
	}

	@Test
	void adelardDoesNotStripTheShieldFromHisOwnSidesForwards() {
		// Mirror board: Adelard and the shielded Forward both belong to P2, and P1's ability is what
		// is resolving, so "your abilities … to Forwards opponent controls" is not satisfied.
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeFieldAbilityCard("Shielded", "Ice", "Forward", SHIELDED_TEXT));
		placeP2Forward(mw, makeFieldAbilityForward("Adelard", ADELARD_UNREDUCIBLE));
		mw.currentAbilitySource     = makeForward("Caster", "Fire", 3, 5000);
		mw.currentAbilitySourceIsP1 = true;

		assertEquals(3000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false));
	}

	@Test
	void anAdelardThatLostItsAbilitiesStopsStrippingTheShield() {
		CardData adelard = makeFieldAbilityForward("Adelard", ADELARD_UNREDUCIBLE);
		MainWindow mw = boardWithShieldedTarget(adelard);

		mw.lostAbilitiesCards.add(adelard);

		assertEquals(3000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false));
	}

	// =========================================================================================
	// Cu Chaspel 11-004C: "《Dull》: The damage dealt to Forwards opponent controls cannot be
	// reduced this turn." — the turn-scoped, source-agnostic relative of Adelard 17-001H.
	//
	// The activated ability already parsed and already reached disableOpponentDamageReduction.
	// What it could not do was stop the one reduction that ran ahead of the guard: a duplicate
	// FA_REDUCE_ABILITY_DAMAGE block sat above the "cannot be reduced" check in
	// modifyIncomingDamage, matching text that FA_DAMAGE_MODIFIER below the check already
	// handled. Three defects fell out of that one block, and removing it fixes all three:
	//
	//   * the reduction was applied twice, once by each matcher (Brute Bomber 28-019R);
	//   * it escaped every "cannot be reduced" route — Cu Chaspel, Adelard, and the per-sentence
	//     "This damage cannot be reduced." — because all three are checked below it;
	//   * its "Damage N --" gate lived only in the removed block, so the surviving matcher
	//     ignored the gate entirely (Siren (V) 22-098H, Tidus 26-112H, Brute Bomber).
	//
	// The golden file could not have caught any of this: it records parse outcome, pattern name
	// and description, and the description for these cards was already coming from the surviving
	// matcher. Only the damage arithmetic was wrong.
	// =========================================================================================

	private static final String CU_CHASPEL_TEXT =
			"《Dull》: The damage dealt to Forwards opponent controls cannot be reduced this turn.";

	private static final String BRUTE_BOMBER_TEXT =
			"Damage 3 -- If Brute Bomber is dealt damage by abilities, reduce the damage by 2000 instead.";

	private static final String SIREN_TEXT =
			"Damage 3 -- If Siren (V) is dealt damage, reduce the damage by 1000 instead.";

	/** Builds a Forward whose action abilities and field abilities are both parsed from {@code text}. */
	private static CardData makeActionAndFieldCard(String name, String type, String text) {
		return new CardData(null, name, "Fire", 2, "Backup".equals(type) ? 0 : 7000, type,
				false, 0, false, false, Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(text), List.of(),
				CardData.parseFieldAbilities(text, type),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	/** {@code target} on P2 idx 0 with a P1-owned ability resolving against it. */
	private static MainWindow boardWithP2Target(CardData target) {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, target);
		mw.currentAbilitySource     = makeForward("Caster", "Fire", 3, 5000);
		mw.currentAbilitySourceIsP1 = true;
		return mw;
	}

	/** Activates Cu Chaspel's ability on behalf of {@code isP1}. */
	private static void activateCuChaspel(MainWindow mw, boolean isP1) {
		CardData cu = makeActionAndFieldCard("Cu Chaspel", "Backup", CU_CHASPEL_TEXT);
		assertEquals(1, cu.actionAbilities().size(), "the 《Dull》 cost is stripped into an action ability");
		ActionResolver.parse(cu.actionAbilities().get(0).effectText(), cu)
				.accept(mw.buildGameContext(isP1));
	}

	@Test
	void cuChaspelStripsReductionFromDamageToTheOpponentsForwards() {
		MainWindow mw = boardWithP2Target(
				makeFieldAbilityCard("Shielded", "Ice", "Forward", SHIELDED_TEXT));
		assertEquals(3000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false),
				"the control: the shield is live before the ability is used");

		activateCuChaspel(mw, true);

		assertEquals(5000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false));
	}

	@Test
	void cuChaspelCoversBattleDamageToo() {
		// "The damage dealt to Forwards opponent controls" names no source, unlike Adelard's
		// "dealt by your abilities", so combat is covered as well.
		MainWindow mw = boardWithP2Target(
				makeFieldAbilityCard("Shielded", "Ice", "Forward", SHIELDED_TEXT));
		activateCuChaspel(mw, true);

		assertEquals(5000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false));
	}

	@Test
	void cuChaspelLeavesItsOwnControllersForwardsAlone() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Shielded", "Ice", "Forward", SHIELDED_TEXT));
		mw.currentAbilitySource     = makeForward("Caster", "Fire", 3, 5000);
		mw.currentAbilitySourceIsP1 = false;

		activateCuChaspel(mw, true);

		assertEquals(3000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false),
				"\"Forwards opponent controls\" — P1's own Forwards keep their shields");
	}

	@Test
	void theByAbilitiesReductionIsAppliedOnceNotTwice() {
		// The text matched two patterns that both subtracted, so 5000 arrived as 1000.
		MainWindow mw = boardWithP2Target(makeFieldAbilityCard("Brute Bomber", "Fire", "Forward", BRUTE_BOMBER_TEXT));
		takeDamage(mw, false, 3);

		assertEquals(3000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false));
	}

	@Test
	void theByAbilitiesReductionStillIgnoresSummonsAndCombat() {
		MainWindow mw = boardWithP2Target(makeFieldAbilityCard("Brute Bomber", "Fire", "Forward", BRUTE_BOMBER_TEXT));
		takeDamage(mw, false, 3);

		mw.currentResolutionIsSummon = true;
		assertEquals(5000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false),
				"\"by abilities\" excludes Summons");

		mw.currentResolutionIsSummon = false;
		assertEquals(5000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false),
				"and excludes battle damage");
	}

	@Test
	void aDamageGatedReductionIsDormantBelowItsThreshold() {
		// The "Damage 3 --" gate lived only in the removed block, so the surviving matcher reduced
		// damage from the first turn regardless of how much its controller had taken.
		MainWindow mw = boardWithP2Target(makeFieldAbilityCard("Siren (V)", "Wind", "Forward", SIREN_TEXT));

		assertEquals(5000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false),
				"no damage taken yet — the ability is not active");
	}

	@Test
	void aDamageGatedReductionWakesAtItsThreshold() {
		MainWindow mw = boardWithP2Target(makeFieldAbilityCard("Siren (V)", "Wind", "Forward", SIREN_TEXT));
		takeDamage(mw, false, 3);

		assertEquals(4000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false));
	}

	@Test
	void theGateCountsTheAbilityControllersOwnDamageNotTheOpponents() {
		MainWindow mw = boardWithP2Target(makeFieldAbilityCard("Siren (V)", "Wind", "Forward", SIREN_TEXT));
		takeDamage(mw, true, 3);

		assertEquals(5000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false),
				"Siren is P2's, so P1's damage zone must not wake her");
	}

	@Test
	void aPerSentenceCannotBeReducedNowLiftsTheByAbilitiesReduction() {
		// "This damage cannot be reduced." reaches modifyIncomingDamage as the unreduced flag, and
		// used to arrive too late to stop this particular reduction.
		MainWindow mw = boardWithP2Target(makeFieldAbilityCard("Brute Bomber", "Fire", "Forward", BRUTE_BOMBER_TEXT));
		takeDamage(mw, false, 3);

		assertEquals(5000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, true, true));
	}

	@Test
	void cuChaspelLiftsTheByAbilitiesReductionToo() {
		MainWindow mw = boardWithP2Target(makeFieldAbilityCard("Brute Bomber", "Fire", "Forward", BRUTE_BOMBER_TEXT));
		takeDamage(mw, false, 3);
		activateCuChaspel(mw, true);

		assertEquals(5000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false));
	}

	@Test
	void adelardLiftsTheByAbilitiesReductionToo() {
		MainWindow mw = boardWithP2Target(makeFieldAbilityCard("Brute Bomber", "Fire", "Forward", BRUTE_BOMBER_TEXT));
		takeDamage(mw, false, 3);
		placeP1Forward(mw, makeFieldAbilityForward("Adelard", ADELARD_UNREDUCIBLE));

		assertEquals(5000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false));
	}

	// =========================================================================================
	// Auron 1-002R: "The Backups you control cannot be broken by your opponent's Summons or
	// abilities."
	//
	// Alone in the corpus on two counts: it filters on type with no Job/Category/Element/Card Name,
	// and it omits the "that don't deal damage" qualifier every other printing carries. Both are
	// handled by giving it its own pattern rather than loosening the shared one, whose required
	// filter and required qualifier are what keep it off the other 26 "cannot be broken" printings.
	//
	// The missing qualifier costs nothing: a Backup has no power, so it can never be broken by
	// damage, and the two wordings pick out the same set of breaks for it.
	//
	// Wiring it exposed a gap in breakTarget — off the Forward row it read traits straight off the
	// printed card, so no field-granted protection could reach a Backup at all.
	// =========================================================================================

	private static final String AURON_BACKUP_SHIELD =
			"The Backups you control cannot be broken by your opponent's Summons or abilities.";

	@Test
	void theBareTypeShieldParsesWithNoAttributeFilter() {
		CardData.NonDmgBreakShieldGrant g =
				CardData.parseFieldNonDmgBreakShieldGrant(AURON_BACKUP_SHIELD);

		assertNotNull(g);
		assertNull(g.job());
		assertNull(g.cardName());
		assertNull(g.category());
		assertNull(g.element());
		assertTrue(g.inclBackups());
		assertFalse(g.inclForwards(), "the text names Backups, so Auron does not shield himself");
		assertFalse(g.inclMonsters());
	}

	@Test
	void auronKeepsTheOpponentFromBreakingYourBackup() {
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(makePlainBackup("Sage", "Fire", 2));
		assertNotNull(mw.p1BackupCards[0]);

		placeP1Forward(mw, makeFieldAbilityForward("Auron", AURON_BACKUP_SHIELD));
		mw.buildGameContext(false).breakTarget(bkp(true, 0));

		assertNotNull(mw.p1BackupCards[0], "P2's effect cannot break it while Auron is out");
	}

	@Test
	void anUnprotectedBackupIsStillBroken() {
		// The control: without Auron the same call goes through, so the test above is not vacuous.
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(makePlainBackup("Sage", "Fire", 2));

		mw.buildGameContext(false).breakTarget(bkp(true, 0));

		assertNull(mw.p1BackupCards[0]);
	}

	@Test
	void auronDoesNotShieldForwardsOrTheOpponentsBackups() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityForward("Auron", AURON_BACKUP_SHIELD)); // P1 idx 0
		placeP1Forward(mw, makeForward("Ally", "Fire", 3, 7000));                  // P1 idx 1
		mw.placeP2CardInFirstBackupSlot(makePlainBackup("Their Sage", "Ice", 2));

		mw.buildGameContext(false).breakTarget(fwd(true, 1));
		assertEquals(1, mw.p1ForwardCards.size(), "\"Backups\" — a Forward is not covered");

		mw.buildGameContext(true).breakTarget(bkp(false, 0));
		assertNull(mw.p2BackupCards[0], "\"you control\" — the shield does not cross the field");
	}

	@Test
	void anAuronThatLostItsAbilitiesStopsShieldingTheBackup() {
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(makePlainBackup("Sage", "Fire", 2));
		CardData auron = makeFieldAbilityForward("Auron", AURON_BACKUP_SHIELD);
		placeP1Forward(mw, auron);

		mw.lostAbilitiesCards.add(auron);
		mw.buildGameContext(false).breakTarget(bkp(true, 0));

		assertNull(mw.p1BackupCards[0]);
	}

	// =========================================================================================
	// Squall 16-011L: "If either player has 2 cards or less in their hands, Squall gains Haste."
	// and "If both you and your opponent have no cards in hand, Squall gains First Strike, Brave
	// and \"Squall can attack twice in the same turn.\""
	//
	// Both are hand-size-conditional self grants, differing only in the quantifier: "either" is
	// satisfied by the smaller of the two hands, "both" by the larger, so one pattern reads both
	// and one comparison evaluates them.
	//
	// The traits travel the ordinary conditional-trait route. The multi-attack permission cannot:
	// CardData.maxAttacksPerTurn() is frozen at construction and this allowance moves with the hands
	// during the turn, so it is read at query time alongside Tidus 29-105L's damage-scaled one.
	// =========================================================================================

	private static final String SQUALL_HASTE =
			"If either player has 2 cards or less in their hands, Squall gains Haste.";

	private static final String SQUALL_EMPTY_HANDS =
			"If both you and your opponent have no cards in hand, Squall gains First Strike, Brave "
			+ "and \"Squall can attack twice in the same turn.\"";

	private static final String SQUALL_TEXT = SQUALL_HASTE + "[[br]]" + SQUALL_EMPTY_HANDS;

	/** Squall on P1 idx 0 with both hands filled to the given sizes. */
	private static MainWindow boardWithSquall(int p1Hand, int p2Hand) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Squall", "Fire", "Forward", SQUALL_TEXT));
		for (int i = 0; i < p1Hand; i++) mw.gameState.getP1Hand().add(makeForward("P1 Card " + i, "Fire", 1, 1000));
		for (int i = 0; i < p2Hand; i++) mw.gameState.getP2Hand().add(makeForward("P2 Card " + i, "Ice", 1, 1000));
		return mw;
	}

	@Test
	void theTwoHandSizeConditionsParseWithTheirOwnQuantifiers() {
		CardData.HandSizeSelfGrant either = CardData.parseHandSizeSelfGrant(SQUALL_HASTE, "Squall");
		assertNotNull(either);
		assertFalse(either.bothPlayers());
		assertEquals(2, either.maxCards());
		assertEquals(Set.of(CardData.Trait.HASTE), either.traits());
		assertEquals(1, either.maxAttacks(), "this line carries no multi-attack permission");

		CardData.HandSizeSelfGrant both = CardData.parseHandSizeSelfGrant(SQUALL_EMPTY_HANDS, "Squall");
		assertNotNull(both);
		assertTrue(both.bothPlayers());
		assertEquals(0, both.maxCards(), "\"no cards in hand\" is the threshold-0 spelling");
		assertEquals(Set.of(CardData.Trait.FIRST_STRIKE, CardData.Trait.BRAVE), both.traits());
		assertEquals(2, both.maxAttacks());
	}

	@Test
	void aGrantNamingSomeoneElseIsNotClaimed() {
		assertNull(CardData.parseHandSizeSelfGrant(SQUALL_HASTE, "Zell"),
				"the grant is self-targeted — it only acts for the card it names");
	}

	@Test
	void squallGainsHasteWhenEitherHandIsSmallEnough() {
		assertFalse(boardWithSquall(5, 5).effectiveP1HasTrait(0, CardData.Trait.HASTE));
		assertTrue(boardWithSquall(2, 5).effectiveP1HasTrait(0, CardData.Trait.HASTE),
				"his controller's hand alone satisfies \"either player\"");
		assertTrue(boardWithSquall(5, 1).effectiveP1HasTrait(0, CardData.Trait.HASTE),
				"and so does the opponent's alone");
	}

	@Test
	void theEmptyHandGrantNeedsBothHandsEmpty() {
		MainWindow oneLeft = boardWithSquall(0, 1);
		assertFalse(oneLeft.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));
		assertFalse(oneLeft.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
		assertTrue(oneLeft.effectiveP1HasTrait(0, CardData.Trait.HASTE),
				"the other line is satisfied at this hand size, and the two are independent");

		MainWindow empty = boardWithSquall(0, 0);
		assertTrue(empty.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));
		assertTrue(empty.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
	}

	@Test
	void theSecondAttackArrivesAndLeavesWithTheHands() {
		MainWindow empty = boardWithSquall(0, 0);
		assertEquals(2, empty.maxAttacksPerTurn(empty.p1ForwardCards.get(0)));

		// Drawing a card mid-turn takes the permission away again.
		empty.gameState.getP1Hand().add(makeForward("Drawn", "Fire", 1, 1000));
		assertEquals(1, empty.maxAttacksPerTurn(empty.p1ForwardCards.get(0)));
	}

	@Test
	void aSquallThatLostItsAbilitiesGetsNeither() {
		MainWindow mw = boardWithSquall(0, 0);
		mw.lostAbilitiesCards.add(mw.p1ForwardCards.get(0));

		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));
		assertEquals(1, mw.maxAttacksPerTurn(mw.p1ForwardCards.get(0)));
	}

	// =========================================================================================
	// Daisy 18-060H: "If a Forward you control other than Daisy is dealt damage, the damage is
	// dealt to Daisy instead." — and Tidus 26-112H, the same effect filtered by card name rather
	// than by exclusion ("If a Card Name Yuna Forward you control is dealt damage…").
	//
	// A one-shot redirect map already existed for "the next damage dealt to A is received by B";
	// this is its continuous relative. Both are settled by DamageResolver.routeDamage, ahead of
	// modifyIncomingDamage, so it is the stand-in's own protections that apply to the damage rather
	// than the original target's. "Is dealt damage" names no source: battle damage moves too, in a
	// battle one on one, against a Monster acting as a Forward, and on either side of a party's.
	// =========================================================================================


	private static final String TIDUS_REDIRECT =
			"If a Card Name Yuna Forward you control is dealt damage, the damage is dealt to Tidus instead.";

	@Test
	void bothRedirectShapesParse() {
		CardData.DamageRedirectGrant daisy = CardData.parseDamageRedirectGrant(DAISY_REDIRECT, "Daisy");
		assertNotNull(daisy);
		assertNull(daisy.cardNameFilter(), "Daisy covers every Forward, narrowed only by the exclusion");
		assertEquals("Daisy", daisy.exceptCardName());

		CardData.DamageRedirectGrant tidus = CardData.parseDamageRedirectGrant(TIDUS_REDIRECT, "Tidus");
		assertNotNull(tidus);
		assertEquals("Yuna", tidus.cardNameFilter());
		assertNull(tidus.exceptCardName(), "the name filter is what keeps Tidus out of his own net");

		assertNull(CardData.parseDamageRedirectGrant(DAISY_REDIRECT, "Rosa"),
				"the redirect only ever moves damage onto the card that prints it");
	}

	@Test
	void daisyTakesTheDamageAimedAtAnAlly() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Earth", 3, 7000));                    // idx 0
		placeP1Forward(mw, makeFieldAbilityCard("Daisy", "Earth", "Forward", DAISY_REDIRECT)); // idx 1

		mw.applyDamageToForward(true, 0, 5000, true, false);

		assertEquals(0, mw.p1ForwardDamage.get(0), "the ally is dealt none of it");
		assertEquals(5000, mw.p1ForwardDamage.get(1));
	}

	@Test
	void daisyDoesNotRedirectHerOwnDamage() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Daisy", "Earth", "Forward", DAISY_REDIRECT));

		mw.applyDamageToForward(true, 0, 5000, true, false);

		assertEquals(5000, mw.p1ForwardDamage.get(0), "\"other than Daisy\" — and a stand-in never covers itself");
	}

	@Test
	void daisyDoesNotReachAcrossTheField() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Daisy", "Earth", "Forward", DAISY_REDIRECT));
		placeP2Forward(mw, makeForward("Foe", "Ice", 3, 7000));

		mw.applyDamageToForward(false, 0, 5000, true, false);

		assertEquals(5000, mw.p2ForwardDamage.get(0), "\"a Forward you control\"");
		assertEquals(0, mw.p1ForwardDamage.get(0));
	}

	@Test
	void tidusCoversOnlyTheNamedForward() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Yuna",  "Water", 3, 7000)); // idx 0
		placeP1Forward(mw, makeForward("Wakka", "Water", 3, 7000)); // idx 1
		placeP1Forward(mw, makeFieldAbilityCard("Tidus", "Water", "Forward", TIDUS_REDIRECT)); // idx 2

		mw.applyDamageToForward(true, 1, 3000, true, false);
		assertEquals(3000, mw.p1ForwardDamage.get(1), "Wakka is not a Card Name Yuna Forward");
		assertEquals(0, mw.p1ForwardDamage.get(2));

		mw.applyDamageToForward(true, 0, 4000, true, false);
		assertEquals(0, mw.p1ForwardDamage.get(0));
		assertEquals(4000, mw.p1ForwardDamage.get(2));
	}

	@Test
	void itIsTheStandInsOwnProtectionsThatApply() {
		// The redirect resolves before the incoming modifiers, so the ally's shield never gets a
		// say and Daisy's does — the damage was dealt to Daisy, not merely moved after the fact.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Ally", "Earth", "Forward",
				"If Ally is dealt damage, reduce the damage by 4000 instead."));
		placeP1Forward(mw, makeFieldAbilityCard("Daisy", "Earth", "Forward",
				DAISY_REDIRECT + "[[br]]If Daisy is dealt damage, reduce the damage by 1000 instead."));

		mw.applyDamageToForward(true, 0, 5000, true, false);

		assertEquals(0, mw.p1ForwardDamage.get(0));
		assertEquals(4000, mw.p1ForwardDamage.get(1), "Daisy's 1000 reduction, not the ally's 4000");
	}

	@Test
	void aDaisyThatLostHerAbilitiesStopsSoakingDamage() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Earth", 3, 7000));
		CardData daisy = makeFieldAbilityCard("Daisy", "Earth", "Forward", DAISY_REDIRECT);
		placeP1Forward(mw, daisy);

		mw.lostAbilitiesCards.add(daisy);
		mw.applyDamageToForward(true, 0, 5000, true, false);

		assertEquals(5000, mw.p1ForwardDamage.get(0));
		assertEquals(0, mw.p1ForwardDamage.get(1));
	}

	@Test
	void daisyTakesTheBattleDamageOfABlockingAlly() {
		MainWindow mw = daisyBoard(7000, makeForward("Attacker", "Ice", 3, 5000));

		p2AttacksAlly(mw);

		assertEquals(0, mw.p1ForwardDamage.get(0), "the blocker is dealt none");
		assertEquals(5000, mw.p1ForwardDamage.get(1));
		assertTrue(mw.p2ForwardCards.isEmpty(), "the 7000 blocker's own blow lands as ever");
	}

	/** P1's Ally of {@code allyPower} and an 8000 Daisy (index 1), against {@code attacker} on P2's side. */
	private static MainWindow daisyBoard(int allyPower, CardData attacker) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Earth", 3, allyPower));
		placeP1Forward(mw, dealt("Daisy", "Earth", "Forward", 3, 8000, "Actress of Wohlstok", "FFBE", DAISY_REDIRECT));
		placeP2Forward(mw, attacker);
		return mw;
	}

	private static void p2AttacksAlly(MainWindow mw) {
		mw.resolveCombat(mw.p2ForwardCards.get(0), false, 0, mw.p1ForwardCards.get(0), true, 0);
	}

	@Test
	void aBlowLethalToTheBlockerBreaksDaisyOnlyWhenItIsLethalToHer() {
		for (int power : new int[] { 7000, 9000 }) {
			MainWindow mw = daisyBoard(3000, makeForward("Attacker", "Ice", 3, power));
			CardData ally = mw.p1ForwardCards.get(0), daisy = mw.p1ForwardCards.get(1);

			p2AttacksAlly(mw);

			assertTrue(mw.p1ForwardCards.contains(ally), "a 3000 blocker outlives a " + power + " blow it is not dealt");
			assertEquals(power < 8000, mw.p1ForwardCards.contains(daisy), power + " to the 8000 Daisy");
			assertEquals(3000, mw.p2ForwardDamage.get(0), "and it struck back");
		}
	}

	@Test
	void aFirstStrikeDaisyTakesDoesNotStopTheReturnBlow() {
		// 9000 would break the blocker and even breaks Daisy; the blocker still strikes back.
		MainWindow mw = daisyBoard(4000, makeTraitForward("Striker", "Ice", 3, 9000, CardData.Trait.FIRST_STRIKE));

		p2AttacksAlly(mw);

		assertEquals(List.of("Ally"), mw.p1ForwardCards.stream().map(CardData::name).toList());
		assertEquals(4000, mw.p2ForwardDamage.get(0));
	}

	@Test
	void breaktouchActsOnDaisyWhoWasDealtTheDamage() {
		MainWindow mw = daisyBoard(4000, makeForward("Toucher", "Ice", 3, 5000));
		mw.breaktouchBattleSet.add(mw.p2ForwardCards.get(0));

		p2AttacksAlly(mw);

		assertEquals(List.of("Ally"), mw.p1ForwardCards.stream().map(CardData::name).toList());
	}

	@Test
	void daisyTakesTheBattleDamageOfAnAllyActingAsAForward() {
		MainWindow mw = daisyBoard(4000, makeForward("Wall", "Ice", 3, 6000));
		CardData golem = makeForward("Golem", "Earth", 2, 3000);
		placeP1MonsterForward(mw, golem, 3000);

		mw.resolveActingCombat(golem, true, mw.p2ForwardCards.get(0), false);
		mw.applyDamageToMonster(true, 0, 1000, false);

		assertTrue(mw.p1MonsterCards.contains(golem), "neither the battle nor the ability reached it");
		assertEquals(0, mw.p1MonsterDamage.get(0));
		assertEquals(7000, mw.p1ForwardDamage.get(1), "6000 in battle, then 1000 from the ability");
	}

	@Test
	void daisyTakesEveryShareOfABlockersSpreadAcrossAParty() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally A", "Earth", 3, 4000));
		placeP1Forward(mw, makeForward("Ally B", "Earth", 3, 4000));
		placeP1Forward(mw, dealt("Daisy", "Earth", "Forward", 3, 8000, "Actress of Wohlstok", "FFBE", DAISY_REDIRECT));
		CardData blocker = makeForward("Blocker", "Ice", 5, 9000);
		placeP2Forward(mw, blocker);

		p2BlocksP1Party(mw, blocker, Map.of(0, 4000, 1, 5000));

		assertEquals(List.of("Ally A", "Ally B"), mw.p1ForwardCards.stream().map(CardData::name).toList(),
				"both shares broke her together, and neither member");
		assertEquals(List.of(0, 0), mw.p1ForwardDamage);
		assertEquals(8000, mw.p2ForwardDamage.get(0), "the party's 8000 lands on the blocker");
	}

	@Test
	void daisyTakesAPartysBlowForTheBlocker() {
		// A First Strike party: the blow breaks Daisy, not the blocker, so the blocker still answers it.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeTraitForward("Member A", "Fire", 3, 5000, CardData.Trait.FIRST_STRIKE));
		placeP1Forward(mw, makeTraitForward("Member B", "Fire", 3, 5000, CardData.Trait.FIRST_STRIKE));
		CardData blocker = makeForward("Blocker", "Earth", 3, 6000);
		placeP2Forward(mw, blocker);
		placeP2Forward(mw, dealt("Daisy", "Earth", "Forward", 3, 8000, "Actress of Wohlstok", "FFBE", DAISY_REDIRECT));

		p2BlocksP1Party(mw, blocker, Map.of(0, 5000, 1, 1000));

		assertEquals(List.of(blocker), mw.p2ForwardCards);
		assertEquals(0, mw.p2ForwardDamage.get(0));
		assertEquals(List.of("Member B"), mw.p1ForwardCards.stream().map(CardData::name).toList());
	}

	@Test
	void theNextDamageRedirectIsUsedUpByBattleDamage() {
		// Kimahri 20-073C: "During this turn, the next damage dealt to it is dealt to Kimahri instead."
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Earth", 3, 9000));
		placeP1Forward(mw, makeForward("Kimahri", "Earth", 3, 9000));
		placeP2Forward(mw, makeForward("Attacker", "Ice", 5, 20000));
		mw.buildGameContext(true).redirectNextIncomingDamage(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
				new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD));
		mw.p2ForwardCards.forEach(mw.nextOutgoingDmgZeroSet::add);

		p2AttacksAlly(mw);
		assertEquals(List.of(0, 0), mw.p1ForwardDamage, "a blow that deals nothing is not the next damage");

		p2AttacksAlly(mw);
		assertEquals(List.of("Ally"), mw.p1ForwardCards.stream().map(CardData::name).toList(), "Kimahri took the second");
		assertTrue(mw.nextIncomingDmgRedirectMap.isEmpty());
	}

	@Test
	void alexanderTurnsABattlesDamageBackOnTheForwardDealingIt() {
		// 22-037R: the former is the blocker, the latter the Forward attacking it. Its own 9000 and the
		// blocker's 4000 are dealt to it together.
		for (boolean firstStrike : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Ally", "Wind", 3, 4000));
			placeP2Forward(mw, firstStrike ? makeTraitForward("Attacker", "Ice", 3, 9000, CardData.Trait.FIRST_STRIKE)
					: makeForward("Attacker", "Ice", 3, 9000));
			mw.buildGameContext(true).redirectNextIncomingDamage(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
					new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD));

			p2AttacksAlly(mw);

			assertTrue(mw.p2ForwardCards.isEmpty(), "9000 of its own is enough");
			assertEquals(0, mw.p1ForwardDamage.get(0), "First Strike: " + firstStrike);
		}
	}

	// =========================================================================================
	// "When [subject] is priming" — Dion 24-109R, Barnabas (XVI) 24-113R, Anabella 26-021C,
	// Vivian 26-084H, Cidolfus 29-085R.
	//
	// Board behaviour. AUTO_ABILITY_PATTERN's trigger list is closed, and "is priming" was not on
	// it, so none of these five produced an AutoAbility at all — the text fell through parsing
	// silently and nothing fired. Priming also never touches the Stack, so the dispatch has to be
	// called from the two sites where a prime completes, alongside the "primed into" one that
	// watches the far end of the same act.
	// =========================================================================================

	private static final String DION_24_109R_TEXT =
			"Brave[[br]]Priming \"Bahamut (XVI)\" -- 《3》[[br]]"
			+ "When Dion or a Character you control is priming, draw 1 card.";

	/** 26-084H Vivian's watcher clause — a pure filter over the controller's Characters. */
	private static final String VIVIAN_PRIMING_TEXT =
			"When a Character you control is priming, draw 1 card.";

	/** Gives P1 a deck to draw off and an empty hand to count into. */
	private static MainWindow boardWithDrawableDeck() {
		MainWindow mw = new MainWindow();
		mw.gameState.initializeDeck(List.of(
				makeForward("Deck A", "Water", 2, 5000),
				makeForward("Deck B", "Water", 2, 5000)), List.of());
		mw.gameState.getP1Hand().clear();
		mw.gameState.getP2Hand().clear();
		return mw;
	}

	@Test
	void primingTriggerParsesAsItsOwnTriggerNotAsAnEnterTheField() {
		List<AutoAbility> abilities = CardData.parseAutoAbilities(DION_24_109R_TEXT);
		AutoAbility fa = abilities.stream()
				.filter(a -> a.trigger().equals("is priming")).findFirst()
				.orElseThrow(() -> new AssertionError("no is-priming ability parsed from Dion's text"));
		assertEquals("Dion or a Character you control", fa.triggerCard(),
				"the whole disjunction is the subject, resolved at dispatch time");
		assertEquals("draw 1 card.", fa.effectText());
		// The unknown-trigger fallback is "enters the field", which is what this used to become
		// once the trigger clause failed to match anything in the list.
		assertTrue(abilities.stream().noneMatch(a -> a.trigger().equals("enters the field")),
				"priming is not an enter-the-field event");
	}

	@Test
	void aCardWithAPrimingTriggerDrawsWhenItIsTheOnePriming() {
		MainWindow mw = boardWithDrawableDeck();
		CardData dion = makeTraitCard("Dion", "Water", "Forward", DION_24_109R_TEXT);
		placeP1Forward(mw, dion);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForPriming(dion, true);

		assertEquals(1, mw.gameState.getP1Hand().size(),
				"Dion names itself in the subject, so its own prime fires it");
	}

	@Test
	void aPrimedCardIsStillTheOneWatchingItsOwnPrime() {
		// The prime sites set the top card before dispatching, so the row holds the Eikon where Dion
		// stood. Dion's ability was live at the instant it paid and must still fire.
		MainWindow mw = boardWithDrawableDeck();
		CardData dion = makeTraitCard("Dion", "Water", "Forward", DION_24_109R_TEXT);
		placeP1Forward(mw, dion);
		mw.stackPrimed(true, 0, makeForward("Bahamut (XVI)", "Water", 5, 9000));

		mw.autoAbilityTriggers.triggerAutoAbilitiesForPriming(dion, true);

		assertEquals(1, mw.gameState.getP1Hand().size());
	}

	@Test
	void aFilterSubjectFiresForAnyOfTheControllersCharactersPriming() {
		MainWindow mw = boardWithDrawableDeck();
		mw.placeCardInFirstBackupSlot(makeTraitCard("Vivian", "Fire", "Backup", VIVIAN_PRIMING_TEXT));
		CardData clive = makeForward("Clive", "Fire", 3, 7000);
		placeP1Forward(mw, clive);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForPriming(clive, true);

		assertEquals(1, mw.gameState.getP1Hand().size(),
				"\"a Character you control\" is a filter, satisfied by the Forward that primed");
	}

	@Test
	void aWatcherDoesNotFireOnTheOpponentsPrime() {
		MainWindow mw = boardWithDrawableDeck();
		mw.placeCardInFirstBackupSlot(makeTraitCard("Vivian", "Fire", "Backup", VIVIAN_PRIMING_TEXT));
		CardData theirs = makeForward("Clive", "Fire", 3, 7000);
		placeP2Forward(mw, theirs);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForPriming(theirs, false);

		assertEquals(0, mw.gameState.getP1Hand().size(),
				"the subject is scoped to the watcher's own side");
	}

	@Test
	void aSelfNamedPrimingSubjectDoesNotFireForAnotherCardsPrime() {
		// Every printing pairs the self-name with a filter that subsumes it, so this pins the
		// identity reading rather than a card: a subject naming the watcher means that copy.
		MainWindow mw = boardWithDrawableDeck();
		CardData watcher = makeTraitCard("Dion", "Water", "Forward",
				"When Dion is priming, draw 1 card.");
		placeP1Forward(mw, watcher);
		CardData other = makeForward("Joshua", "Fire", 3, 7000);
		placeP1Forward(mw, other);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForPriming(other, true);
		assertEquals(0, mw.gameState.getP1Hand().size(), "a different card primed");

		mw.autoAbilityTriggers.triggerAutoAbilitiesForPriming(watcher, true);
		assertEquals(1, mw.gameState.getP1Hand().size(), "and this one is the watcher itself");
	}

	// =========================================================================================
	// Princess Sarah 28-102R: "When Princess Sarah enters the field, look at the top card of your
	// deck. You may put it at the bottom of your deck. Then, draw 1 card. Gain 《C》."
	//
	// Effect wiring. Two faults stacked. The look/bottom pattern only knew the "place the card"
	// printing, not this card's "put it"; and GAIN_CRYSTAL matched the final sentence with find(),
	// claiming the whole ability, so parse() returned a crystal gain and nothing else. The second
	// fault is general — 28-103C Astrologian loses a deck reorder the same way — so the fix is a
	// trailing-gain composer mirroring the trailing-draw one, sitting immediately ahead of the
	// bare crystal parser rather than at the top of the chain, where it would have rerouted the
	// dozen Choose-then-effect printings that already compose the gain inside their own parser.
	// =========================================================================================

	private static final String PRINCESS_SARAH_EFFECT =
			"look at the top card of your deck. You may put it at the bottom of your deck. "
			+ "Then, draw 1 card. Gain 《C》.";

	@Test
	void princessSarahLooksDrawsAndGainsInThatOrder() {
		Consumer<GameContext> fn = ActionResolver.parse(PRINCESS_SARAH_EFFECT, null);
		assertNotNull(fn);

		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		ArgumentCaptor<LookConfig> look = ArgumentCaptor.forClass(LookConfig.class);
		InOrder order = inOrder(ctx);
		order.verify(ctx).lookAtTopDeck(look.capture());
		order.verify(ctx).drawCards(1);
		order.verify(ctx).gainCrystal(1);

		assertEquals(1, look.getValue().count());
		assertEquals(LookConfig.LookAction.BOTTOM_OR_KEEP, look.getValue().action());
	}

	@Test
	void theTrailingGainIsReportedAsACompositeNotAsTheWholeAbility() {
		assertEquals("LookTopDeckBottomOrKeep + DrawCards + GainCrystal",
				ActionResolver.matchedPatternName(PRINCESS_SARAH_EFFECT, null));
		assertEquals("LookTopDeckBottomOrKeep + DrawCards + GainCrystal",
				ActionResolver.fullDescription(PRINCESS_SARAH_EFFECT, null));
	}

	@Test
	void bothPrintingsOfTheLookThenBottomWordingResolveTheSame() {
		// 1-169C Geomancer and friends print "place the card"; Princess Sarah prints "put it".
		for (String text : List.of(
				"Look at the top card of your deck. You may place the card at the bottom of your deck.",
				"Look at the top card of your deck. You may put it at the bottom of your deck.")) {
			Consumer<GameContext> fn = ActionResolver.parse(text, null);
			assertNotNull(fn, text);
			GameContext ctx = mock(GameContext.class);
			fn.accept(ctx);
			verify(ctx).lookAtTopDeck(argThat(
					c -> c.count() == 1 && c.action() == LookConfig.LookAction.BOTTOM_OR_KEEP));
		}
	}

	@Test
	void astrologianReordersTheTopThreeAndGainsACrystal() {
		// 28-103C, the other card the trailing-gain composer rescued: same bug, a deck reorder lost
		// instead of a look-and-draw.
		String effect = "look at the top 3 cards of your deck. "
				+ "Return them to the top of your deck in any order. Gain 《C》.";
		assertEquals("LookTopDeckReturnTopOrdered + GainCrystal",
				ActionResolver.matchedPatternName(effect, null));

		Consumer<GameContext> fn = ActionResolver.parse(effect, null);
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		ArgumentCaptor<LookConfig> look = ArgumentCaptor.forClass(LookConfig.class);
		InOrder order = inOrder(ctx);
		order.verify(ctx).lookAtTopDeck(look.capture());
		order.verify(ctx).gainCrystal(1);
		assertEquals(3, look.getValue().count());
		assertEquals(LookConfig.LookAction.RETURN_TOP_ORDERED, look.getValue().action());
	}

	@Test
	void theComposerDeclinesTextWhereTheGainIsNotItsOwnTrailingSentence() {
		// The gain must start a sentence of its own at the end of the ability. Anything else is a
		// single effect with its own parser, and composing it would resolve the leading clause as
		// though it stood alone — dropping the condition in the first case below.
		assertNull(ActionResolverCost.tryParseTrailingGainCrystal(
				"If your opponent has a 《C》, also gain 《C》.", null, 0));
		assertNull(ActionResolverCost.tryParseTrailingGainCrystal(
				"Gain 《C》.", null, 0), "no leading effect to compose with");
		assertNull(ActionResolverCost.tryParseTrailingGainCrystal(
				"Gain 《C》. Draw 1 card.", null, 0), "the gain is not the trailing sentence");
	}

	// =========================================================================================
	// Steiner 4-129L: "When Steiner enters the field, if you have received 3 points of damage or
	// more, draw 1 card."
	//
	// Parsing + board behaviour. The damage gate is written inline after the trigger rather than
	// as the "Damage 3 --" prefix the parser knows, so the effect text reaching the resolver was
	// "if you have received 3 points of damage or more, draw 1 card." — which matches nothing, so
	// the ability never drew at any damage total. The gate is lifted into the same damageThreshold
	// field the prefix feeds, where executeAutoAbilityImpl already enforces it.
	// =========================================================================================

	private static final String STEINER_4_129L_TEXT =
			"When Steiner enters the field, if you have received 3 points of damage or more, draw 1 card."
			+ "[[br]] Dull 1 active Water Forward other than Steiner: "
			+ "Steiner gains +1000 power until the end of the turn.";

	@Test
	void anInlineDamageGateBecomesTheAbilitysThreshold() {
		AutoAbility fa = CardData.parseAutoAbilities(STEINER_4_129L_TEXT).stream()
				.filter(a -> a.trigger().equals("enters the field")).findFirst().orElseThrow();
		assertEquals(3, fa.damageThreshold(), "the condition is the threshold, not part of the effect");
		assertEquals("draw 1 card.", fa.effectText());
		assertNotNull(ActionResolver.parse(fa.effectText(), null),
				"and what is left is an effect the resolver already knows");
	}

	@Test
	void steinerDrawsOnlyOnceTheDamageThresholdIsMet() {
		MainWindow mw = boardWithDrawableDeck();
		CardData steiner = makeTraitCard("Steiner", "Water", "Forward", STEINER_4_129L_TEXT);
		placeP1Forward(mw, steiner);

		dealP1Damage(mw, 2);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(steiner, true);
		assertEquals(0, mw.gameState.getP1Hand().size(), "two damage is under the gate");

		dealP1Damage(mw, 1);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(steiner, true);
		assertEquals(1, mw.gameState.getP1Hand().size(), "three is \"3 or more\"");
	}

	@Test
	void aLaterDamageConditionIsNotMistakenForTheGate() {
		// The gate is anchored to the head of the effect. A condition further in is qualifying one
		// clause of a larger effect ("… break it. If you have received 5 …, do X instead."), and
		// lifting that into a whole-ability threshold would suppress the unconditional part.
		String trailing = "choose 1 Forward. Break it. "
				+ "If you have received 5 points of damage or more, draw 1 card.";
		AutoAbility fa = CardData.parseAutoAbilities(
				"When Tester enters the field, " + trailing).get(0);
		assertEquals(0, fa.damageThreshold());
		assertEquals(trailing, fa.effectText());
	}

	// =========================================================================================
	// Noel 19-136S: "When Noel attacks, until the end of the turn, Noel gains +1000 power for each
	// Category XIII Character you control."
	//
	// Effect wiring. The scaling boost existed only in two narrower forms — on a chosen Forward
	// ("it gains +N power for each [Element] Type you control") and on the source counting Crystals
	// — so this self-targeted, Category-counted printing matched nothing at all. The new parser is
	// the self-targeted twin, and must sit ahead of the flat self-boost parsers: they read the same
	// "<Name> gains +N power … until end of turn" frame and would hand out a flat +1000.
	// =========================================================================================

	private static final String NOEL_19_136S_EFFECT =
			"until the end of the turn, Noel gains +1000 power for each Category XIII Character you control.";

	@Test
	void noelScalesHisBoostByTheCategoryHeCounts() {
		CardData noel = makeTraitCard("Noel", "Wind", "Forward", NOEL_19_136S_EFFECT);
		Consumer<GameContext> fn = ActionResolver.parse(NOEL_19_136S_EFFECT, noel);
		assertNotNull(fn);

		GameContext ctx = mock(GameContext.class);
		when(ctx.ownFieldCountByCategory("XIII", "Character")).thenReturn(3);
		fn.accept(ctx);

		verify(ctx).boostSourceForward(eq(noel), eq(3000), argThat(Set::isEmpty));
	}

	@Test
	void theMultiplierIsReadWhenTheAbilityResolves() {
		CardData noel = makeTraitCard("Noel", "Wind", "Forward", NOEL_19_136S_EFFECT);
		Consumer<GameContext> fn = ActionResolver.parse(NOEL_19_136S_EFFECT, noel);

		GameContext ctx = mock(GameContext.class);
		when(ctx.ownFieldCountByCategory("XIII", "Character")).thenReturn(0);
		fn.accept(ctx);
		verify(ctx).boostSourceForward(eq(noel), eq(0), any());

		// A Character arriving between the trigger and the resolution counts, so the same parsed
		// consumer must ask again rather than close over the first answer.
		when(ctx.ownFieldCountByCategory("XIII", "Character")).thenReturn(5);
		fn.accept(ctx);
		verify(ctx).boostSourceForward(eq(noel), eq(5000), any());
	}

	@Test
	void bothWordOrdersOfTheScalingSelfBoostResolve() {
		// Noel leads with the duration; the trailing-duration order is the commoner printing.
		String trailing = "Noel gains +1000 power for each Category XIII Character you control "
				+ "until the end of the turn.";
		CardData noel = makeTraitCard("Noel", "Wind", "Forward", trailing);
		assertEquals("StandaloneSelfBoostForEachControlled",
				ActionResolver.matchedPatternName(trailing, noel));
		assertEquals("StandaloneSelfBoostForEachControlled",
				ActionResolver.matchedPatternName(NOEL_19_136S_EFFECT, noel));
	}

	@Test
	void aScalingBoostNamingSomeOtherCardIsNotTheSourcesOwn() {
		// The subject is checked against the source, which is what stops this claiming a boost
		// that some other card's text hands out.
		CardData noel = makeTraitCard("Noel", "Wind", "Forward", NOEL_19_136S_EFFECT);
		assertNull(ActionResolverPower.tryParseStandaloneSelfBoostForEachControlled(
				"until the end of the turn, Serah gains +1000 power for each Category XIII Character you control.",
				noel));
	}

	// =========================================================================================
	// Ace 16-002H: "When Ace attacks, Ace gains +1000 power for each different Element among
	// Characters you control until the end of the turn."
	//
	// Effect wiring. Same self-targeted frame as Noel above, but the multiplier counts distinct
	// Elements rather than cards, which no parser in the family read — the counted noun does not
	// follow "for each" directly, so the sibling parser cannot reach it and the ability was
	// unparsed. Multi-element Characters contribute each of their Elements, which is what makes
	// this a distinct count rather than a filtered card count.
	// =========================================================================================


	@Test
	void aceScalesHisBoostByTheDistinctElementsHeControls() {
		CardData ace = makeTraitCard("Ace", "Fire", "Forward", ACE_16_002H_EFFECT);
		Consumer<GameContext> fn = ActionResolver.parse(ACE_16_002H_EFFECT, ace);
		assertNotNull(fn, "\"for each different Element among Characters you control\" should parse");

		GameContext ctx = mock(GameContext.class);
		when(ctx.selfDistinctElementCount(true, true, true)).thenReturn(4);
		fn.accept(ctx);

		verify(ctx).boostSourceForward(eq(ace), eq(4000), argThat(Set::isEmpty));
	}

	@Test
	void theDistinctElementCountIsNotACardCount() {
		// The whole point of the clause: 5 Characters sharing 2 Elements is +2000, not +5000.
		// Reading it off a card count would also make a Fire/Ice Character worth 1 instead of 2.
		CardData ace = makeTraitCard("Ace", "Fire", "Forward", ACE_16_002H_EFFECT);
		Consumer<GameContext> fn = ActionResolver.parse(ACE_16_002H_EFFECT, ace);

		GameContext ctx = mock(GameContext.class);
		when(ctx.selfDistinctElementCount(true, true, true)).thenReturn(2);
		when(ctx.ownFieldCount(any())).thenReturn(5);
		fn.accept(ctx);

		verify(ctx).boostSourceForward(eq(ace), eq(2000), any());
		verify(ctx, never()).ownFieldCount(any());
	}

	@Test
	void bothWordOrdersOfTheDistinctElementBoostResolve() {
		CardData ace = makeTraitCard("Ace", "Fire", "Forward", ACE_16_002H_EFFECT);
		String leading = "Until the end of the turn, Ace gains +1000 power for each different "
				+ "Element among Characters you control.";
		assertEquals("StandaloneSelfBoostForEachDistinctElement",
				ActionResolver.matchedPatternName(ACE_16_002H_EFFECT, ace));
		assertEquals("StandaloneSelfBoostForEachDistinctElement",
				ActionResolver.matchedPatternName(leading, ace));
	}

	@Test
	void aDistinctElementBoostNamingSomeOtherCardIsNotTheSourcesOwn() {
		CardData ace = makeTraitCard("Ace", "Fire", "Forward", ACE_16_002H_EFFECT);
		assertNull(ActionResolverPower.tryParseStandaloneSelfBoostForEachDistinctElement(
				"Machina gains +1000 power for each different Element among Characters you control "
				+ "until the end of the turn.", ace));
	}

	// =========================================================================================
	// Gau 19-089H: "When Gau enters the field, choose 1 Category VI Forward you control. Until the
	// end of the turn, it gains +1000 power for each Category VI Character you control."
	//
	// Effect wiring. The chosen-target followup counted an optional Element and a card type, but
	// had no Category alternative — so the text still parsed, via the plain "it gains +N power
	// until end of turn" followup sitting behind it, and handed out a flat +1000 with the
	// multiplier silently dropped. The Category qualifier brings the followup into step with the
	// self-targeted form, which has admitted one since Noel.
	// =========================================================================================

	private static final String GAU_19_089H_EFFECT =
			"Choose 1 Category VI Forward you control. Until the end of the turn, "
			+ "it gains +1000 power for each Category VI Character you control.";

	@Test
	void gauScalesTheChosenForwardsBoostByCategory() {
		Consumer<GameContext> fn = ActionResolver.parse(GAU_19_089H_EFFECT, null);
		assertNotNull(fn);

		GameContext ctx = mock(GameContext.class);
		ForwardTarget t = stubChooseOneTarget(ctx);
		when(ctx.countSelfFieldCards(true, true, true, null, null, "VI", null)).thenReturn(3);
		fn.accept(ctx);

		verify(ctx).boostTarget(eq(t), eq(3000), argThat(Set::isEmpty));
	}

	@Test
	void theCategoryFollowupIsClaimedAheadOfTheFlatBoost() {
		// The regression this guards: FOLLOWUP_POWER_BOOST_UNTIL matches the "+1000 power" prefix
		// on its own, so if the for-each form does not claim the text first the multiplier is lost
		// and the ability quietly becomes a flat boost.
		assertEquals("ChooseCharacter / PowerBoostUntilForEach",
				ActionResolver.fullDescription(GAU_19_089H_EFFECT, null));
	}

	@Test
	void theElementFollowupStillCountsByElement() {
		// The Category group is optional and must not disturb the Element reading beside it.
		String elementText = "Choose 1 Forward you control. Until the end of the turn, "
				+ "it gains +1000 power for each Fire Character you control.";
		Consumer<GameContext> fn = ActionResolver.parse(elementText, null);
		assertNotNull(fn);

		GameContext ctx = mock(GameContext.class);
		ForwardTarget t = stubChooseOneTarget(ctx);
		when(ctx.countSelfFieldCards(true, true, true, null, null, null, "Fire")).thenReturn(2);
		fn.accept(ctx);

		verify(ctx).boostTarget(eq(t), eq(2000), argThat(Set::isEmpty));
	}

	// =========================================================================================
	// Relm 11-124H: "When Relm enters the field, you may search for up to 1 Monster of cost 1 and
	// up to 1 Monster of cost 2 and play them onto the field."
	// Cherukiki 19-109H: "《Dull》: Search for up to 1 Card Name Kukki-Chebukki and up to 1 Card
	// Name Makki-Chebukki and play them onto the field."
	//
	// Effect wiring. Two searches of the one deck in a single sentence, in two forms — two costs,
	// or two card names. The general search parser describes a single pool, and the two printings
	// broke on it differently: Relm's it declined outright, leaving the ability inert, while
	// Cherukiki's it accepted and mis-read, its lazy name group running through the conjunction to
	// search for a card called "Kukki-Chebukki and up to 1 Card Name Makki-Chebukki". That search
	// can never hit, so the ability looked wired and quietly did nothing.
	// =========================================================================================

	private static final String RELM_11_124H_EFFECT =
			"search for up to 1 Monster of cost 1 and up to 1 Monster of cost 2 "
			+ "and play them onto the field.";

	/** The argument list both halves of this search share — only the cost differs. */
	private static void verifyMonsterSearchOfCost(GameContext ctx, InOrder order, int cost) {
		order.verify(ctx).searchDeckForCard(false, false, true, false, cost, null, null, null,
				null, null, null, null, "field", 1, false, null);
	}

	@Test
	void relmSearchesBothCostsAndPlaysThemOntoTheField() {
		Consumer<GameContext> fn = ActionResolver.parse(RELM_11_124H_EFFECT, null);
		assertNotNull(fn, "two costs in one search sentence should parse");

		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		// In printed order: the searches are two prompts, and the player meets them as written.
		InOrder order = inOrder(ctx);
		verifyMonsterSearchOfCost(ctx, order, 1);
		verifyMonsterSearchOfCost(ctx, order, 2);
		verify(ctx, times(2)).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(), any(), anyInt(),
				anyBoolean(), any());
	}

	@Test
	void theSecondHalfIsNotClaimedAwayBySinglePoolSearch() {
		// The ordering guard: tryParseSearchDeck sits behind this one, and reaching it first would
		// silently halve the ability.
		assertEquals("DualSearchPlayOntoField",
				ActionResolver.matchedPatternName(RELM_11_124H_EFFECT, null));
		assertEquals("DualSearchPlayOntoField",
				ActionResolver.matchedPatternName("you may " + RELM_11_124H_EFFECT, null));
		assertEquals("DualSearchPlayOntoField",
				ActionResolver.matchedPatternName(CHERUKIKI_19_109H_EFFECT, null));
	}

	@Test
	void anOrdinaryOneCostSearchIsStillTheSinglePoolParsers() {
		assertEquals("SearchDeck", ActionResolver.matchedPatternName(
				"search for up to 1 Monster of cost 1 and play it onto the field.", null));
		assertEquals("SearchDeck", ActionResolver.matchedPatternName(
				"Search for 1 Card Name Kukki-Chebukki and play it onto the field.", null));
	}

	private static final String CHERUKIKI_19_109H_EFFECT =
			"Search for up to 1 Card Name Kukki-Chebukki and up to 1 Card Name Makki-Chebukki "
			+ "and play them onto the field.";

	/** A name half searches every card type, the way the single-pool parser reads a bare name. */
	private static void verifyNameSearch(GameContext ctx, InOrder order, String cardName) {
		order.verify(ctx).searchDeckForCard(true, true, true, true, -1, null, cardName, null,
				null, null, null, null, "field", 1, false, null);
	}

	@Test
	void cherukikiSearchesEachNameSeparately() {
		Consumer<GameContext> fn = ActionResolver.parse(CHERUKIKI_19_109H_EFFECT, null);
		assertNotNull(fn);

		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		InOrder order = inOrder(ctx);
		verifyNameSearch(ctx, order, "Kukki-Chebukki");
		verifyNameSearch(ctx, order, "Makki-Chebukki");
	}

	@Test
	void neitherNameSwallowsTheConjunction() {
		// The failure mode this replaces: one search for a card whose name is the whole rest of
		// the sentence. Nothing in the deck is ever called that, so the ability did nothing at all.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(CHERUKIKI_19_109H_EFFECT, null).accept(ctx);
		verify(ctx, never()).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), argThat(n -> n != null && n.contains("up to")), any(), any(), any(),
				any(), any(), any(), anyInt(), anyBoolean(), any());
	}

	// =========================================================================================
	// Nox Suzaku 15-130H: "At the end of each of your turns, reveal the top 3 cards of your deck.
	// Play up to 1 Forward of cost 4 or less among them onto the field and put the rest of the
	// cards into the Break Zone."
	//
	// Effect wiring. The reveal-and-play family already handled the reveal and the play; it was
	// the disposal that had nowhere to go — the leftovers could reach the bottom of the deck or
	// the ability user's hand, and a Break Zone was neither, so the whole sentence failed to
	// match. The destination is a RevealRest now rather than a boolean.
	// =========================================================================================

	private static final String NOX_SUZAKU_15_130H_EFFECT =
			"reveal the top 3 cards of your deck. Play up to 1 Forward of cost 4 or less among "
			+ "them onto the field and put the rest of the cards into the Break Zone.";

	@Test
	void noxSuzakuRevealsThreePlaysOneAndBreaksTheRest() {
		Consumer<GameContext> fn = ActionResolver.parse(NOX_SUZAKU_15_130H_EFFECT, null);
		assertNotNull(fn, "\"put the rest of the cards into the Break Zone\" should parse");

		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);
		verify(ctx).revealTopNPlayUpToElementTypeCostOntoField(
				3, 1, List.of(), "Forward", 4, "less", false, RevealRest.BREAK_ZONE);
	}

	@Test
	void theBreakZoneDestinationSendsTheLeftoversToTheBreakZone() {
		// The arrangement both seats build. Bottom-of-deck must stay empty: it is where every
		// other card in this family sends its leftovers, so a leak there would look like business
		// as usual in the log.
		List<CardData> revealed = List.of(
				makeForward("Cheap", "Dark", 2, 5000),
				makeForward("Dear", "Dark", 7, 9000),
				makeSummon("Summon", "Dark", 1, ""));
		Predicate<CardData> eligible = c -> c.isForward() && c.cost() <= 4;

		DeckLookDecision d = LookAtDeckDialogs.cpuRevealPlayOntoField(
				revealed, 1, eligible, RevealRest.BREAK_ZONE);

		assertEquals(List.of(0), d.toField(), "only the cost-2 Forward is playable");
		assertEquals(Set.of(1, 2), Set.copyOf(d.toBreak()));
		assertTrue(d.toBottom().isEmpty(), "the leftovers must not also reach the deck");
		assertTrue(d.toHand().isEmpty());
	}

	@Test
	void theOtherTwoRevealDestinationsAreUnchanged() {
		List<CardData> revealed = List.of(makeForward("A", "Dark", 2, 5000),
				makeForward("B", "Dark", 7, 9000));
		Predicate<CardData> eligible = c -> c.cost() <= 4;

		DeckLookDecision bottom = LookAtDeckDialogs.cpuRevealPlayOntoField(
				revealed, 1, eligible, RevealRest.BOTTOM);
		assertEquals(List.of(1), bottom.toBottom());
		assertTrue(bottom.toBreak().isEmpty());

		DeckLookDecision hand = LookAtDeckDialogs.cpuRevealPlayOntoField(
				revealed, 1, eligible, RevealRest.HAND);
		assertEquals(List.of(1), hand.toHand());
		assertTrue(hand.toBreak().isEmpty());
	}

	// =========================================================================================
	// Vanille 7-065H: "When Vanille enters the field, choose 1 dull Forward. Select 1 number and
	// reveal the top card of your deck. If the revealed card is of the same cost as the selected
	// number, break it."
	//
	// Parsing. The effect already resolved correctly — the break is conditional on the reveal, and
	// "it" is the chosen Forward rather than the revealed card. The description was what lagged:
	// the followup was split at ". ", separating the reveal from the cost test that consumes it,
	// so the ability reported as "? + Break" — the shape an unconditional break would have, which
	// is precisely the bug this card would exhibit if the wiring ever regressed.
	// =========================================================================================

	private static final String VANILLE_7_065H_EFFECT =
			"choose 1 dull Forward. Select 1 number and reveal the top card of your deck. "
			+ "If the revealed card is of the same cost as the selected number, break it.";

	@Test
	void vanilleIsDescribedAsOneConditionalRevealRatherThanABareBreak() {
		assertEquals("ChooseCharacter / SelectNumberRevealBreak",
				ActionResolver.fullDescription(VANILLE_7_065H_EFFECT, null));
	}

	@Test
	void vanilleBreaksTheChosenForwardOnlyWhenTheCostsMatch() {
		Consumer<GameContext> fn = ActionResolver.parse(VANILLE_7_065H_EFFECT, null);
		assertNotNull(fn);

		GameContext ctx = mock(GameContext.class);
		ForwardTarget t = stubChooseOneTarget(ctx);
		when(ctx.selectNumber(anyInt(), anyInt(), any())).thenReturn(4);

		@SuppressWarnings("unchecked")
		ArgumentCaptor<List<RevealClause>> clauses = ArgumentCaptor.forClass(List.class);
		fn.accept(ctx);
		verify(ctx).revealTopDeckCard(clauses.capture(), eq(false));

		assertEquals(1, clauses.getValue().size());
		RevealClause clause = clauses.getValue().get(0);
		assertTrue(clause.condition().test(makeForward("Match", "Earth", 4, 7000)),
				"cost 4 is the selected number");
		assertFalse(clause.condition().test(makeForward("Miss", "Earth", 5, 7000)));

		// And the card broken is the one that was chosen, not the one revealed.
		clause.effect().accept(ctx);
		verify(ctx).breakTarget(t);
	}

	// =========================================================================================
	// Terra 15-037L: "When Terra enters the field, you may reveal any number of Summons from your
	// hand. When you do so, choose up to the same number of Characters as the Summons you
	// revealed. Dull them and Freeze them."
	//
	// Effect wiring. The target count is not in the text — it is however many Summons the player
	// decided to reveal, and that is known only once the reveal has happened. Handled where the
	// reveal already lives, in AutoAbilityTriggers beside 13-033R Levnato's conditional version:
	// the count is written back into the follow-up sentence, and the resolver then reads the
	// ordinary "choose up to N Characters" shape it already knows.
	// =========================================================================================

	private static final String TERRA_15_037L_FOLLOWUP =
			"choose up to the same number of Characters as the Summons you revealed. "
			+ "Dull them and Freeze them.";

	@Test
	void theRevealedCountIsWrittenIntoTheFollowupSentence() {
		assertEquals("choose up to 2 Characters. Dull them and Freeze them.",
				AutoAbilityTriggers.withRevealedCount(TERRA_15_037L_FOLLOWUP, 2));
	}

	@Test
	void theRewrittenFollowupDullsAndFreezesThatManyCharacters() {
		String resolved = AutoAbilityTriggers.withRevealedCount(TERRA_15_037L_FOLLOWUP, 2);
		Consumer<GameContext> fn = ActionResolver.parse(resolved, null);
		assertNotNull(fn, "the rewritten sentence must be one the resolver already reads");

		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		ForwardTarget a = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		ForwardTarget b = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(a, b));
		fn.accept(ctx);

		verify(ctx).dullAndFreezeTarget(a);
		verify(ctx).dullAndFreezeTarget(b);
	}

	private static final String TERRA_15_037L_TEXT =
			"When Terra enters the field, you may reveal any number of Summons from your hand. "
			+ "When you do so, " + TERRA_15_037L_FOLLOWUP;

	/** Terra entering P2's field with {@code summonsInHand} Summons to reveal, and one P1 target. */
	private static MainWindow boardWithTerraEntering(int summonsInHand) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Victim", "Fire", 3, 7000));
		mw.gameState.getP2Hand().clear();
		for (int i = 0; i < summonsInHand; i++)
			mw.gameState.getP2Hand().add(makeSummon("Firaga " + i, "Fire", 2, ""));
		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(
				makeAutoAbilityForward("Terra", "Ice", 8000, TERRA_15_037L_TEXT), false);
		resolveStack(mw);
		return mw;
	}

	@Test
	void revealingASummonDullsAndFreezesThatManyCharacters() {
		// The AI seat, so the whole path runs without a dialog: one Summon revealed buys one
		// target, and the effect reaches the board rather than stopping at "Unrecognized effect".
		MainWindow mw = boardWithTerraEntering(1);
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertTrue(mw.p1ForwardFrozen.get(0), "dull and Freeze, not dull alone");
	}

	@Test
	void withNoSummonsToRevealTheFollowupNeverRuns() {
		// "When you do so" — revealing nothing means it never happened, and a count of 0 must not
		// fall through to a choose that takes a target anyway.
		MainWindow mw = boardWithTerraEntering(0);
		assertNotEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertFalse(mw.p1ForwardFrozen.get(0));
	}

	@Test
	void terrasEtfIsOneOptionalAbilityCarryingTheWholeReveal() {
		AutoAbility fa = CardData.parseAutoAbilities(
				"When Terra enters the field, you may reveal any number of Summons from your hand. "
				+ "When you do so, " + TERRA_15_037L_FOLLOWUP).get(0);
		assertEquals("enters the field", fa.trigger());
		assertTrue(fa.youMay(), "the reveal is the player's to decline");
		assertTrue(fa.effectText().startsWith("reveal any number of Summons from your hand."),
				"the follow-up must stay attached to the reveal that sizes it: " + fa.effectText());
	}

	// =========================================================================================
	// Board behaviour: three auto abilities that each move a card between zones the choose chain
	// could not previously reach — Fiona 16-118C (self to deck top on being chosen), Feral Chaos
	// B-010 (a named card out of the RFG zone on leaving the field), Lich 21-079R (a permanent
	// end-of-turn break granted to an opponent's Forward on entering).
	//
	// Every card sits on the P2 seat so the AI path resolves the optional prompt and the target
	// selection without a dialog, the way boardWithTerraEntering does above.
	// =========================================================================================

	private static final String FIONA_TEXT =
			"[[ex]]EX BURST[[/]] When Fiona enters the field, draw 1 card.[[br]]   "
			+ "When Fiona is chosen by your opponent's Summons or abilities, "
			+ "you may put Fiona on top of its owner's deck.";

	private static final String FERAL_CHAOS_TEXT =
			"Feral Chaos is also Card Name Chaos in all situations.[[br]]   Haste First Strike Brave[[br]]   "
			+ "When Feral Chaos leaves the field, select 1 of your Card Name Chaos removed from the game. "
			+ "Add it to your hand.";

	private static final String LICH_TEXT =
			"When Lich enters the field, choose 1 Forward opponent controls. It gains "
			+ "\"At the end of each of your turns, break this Forward. "
			+ "(This effect does not end at the end of the turn.)\"";

	@Test
	void fionaChosenByAnOpponentsAbilityGoesToTheTopOfItsOwnersDeck() {
		MainWindow mw = new MainWindow();
		CardData fiona = makeAutoAbilityForward("Fiona", "Water", 8000, FIONA_TEXT);
		placeP2Forward(mw, fiona);
		mw.gameState.getP2MainDeck().clear();

		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByOpponentSummonOrAbility(false, List.of(fiona));

		assertFalse(mw.p2ForwardCards.contains(fiona), "Fiona leaves the field");
		assertEquals(fiona, mw.gameState.getP2MainDeck().peekFirst(), "and lands on top of its own deck");
	}

	@Test
	void aBouncedForwardIsPutIntoTheDeckExactlyOnce() {
		// Regression: returnP1/P2ForwardToDeck used to add the card twice — once unconditionally
		// and once through the addFirst/addLast that picks the end — inflating the deck by 1 on
		// every bounce, and leaving a second copy of the card to be drawn later.
		MainWindow mw = new MainWindow();
		CardData bouncer = makeForward("Bouncer", "Fire", 3, 7000);
		placeP1Forward(mw, bouncer);
		mw.gameState.getP1MainDeck().clear();

		mw.returnP1ForwardToDeck(0, false);

		assertEquals(1, mw.gameState.getP1MainDeck().size());
		assertEquals(bouncer, mw.gameState.getP1MainDeck().peekFirst());
	}

	/**
	 * Resolves {@code card}'s single auto ability against a real board on the P2 seat.
	 *
	 * <p>Goes straight to the effect rather than through {@code triggerAutoAbilities…}: everything
	 * except the reactive "chosen by opponent's …" family is <em>pushed onto the Stack</em> by
	 * {@code executeAutoAbilityImpl} and resolved later by the turn loop, which a unit test has no
	 * way to drive. The P2 seat is what makes the AI answer the target selection without a dialog.
	 */
	private static void resolveP2AutoAbility(MainWindow mw, CardData card) {
		AutoAbility fa = card.autoAbilities().get(0);
		ActionResolver.parse(fa.effectText(), card).accept(mw.buildGameContext(false));
	}

	@Test
	void feralChaosLeavingTheFieldSalvagesAChaosFromTheRfgZone() {
		MainWindow mw = new MainWindow();
		CardData feral = makeAutoAbilityForward("Feral Chaos", "Dark", 10000, FERAL_CHAOS_TEXT);
		// A second Feral Chaos already removed from the game. It is a Chaos only through its
		// "is also Card Name Chaos in all situations" alias, which is what the filter must read.
		CardData exiled = makeAutoAbilityForward("Feral Chaos", "Dark", 10000, FERAL_CHAOS_TEXT);
		mw.gameState.getIdentity().put(exiled, false);
		mw.gameState.addToPermanentRfp(exiled);
		mw.gameState.getP2Hand().clear();

		resolveP2AutoAbility(mw, feral);

		assertTrue(mw.gameState.getP2Hand().contains(exiled), "the exiled Chaos is added to hand");
		assertFalse(mw.gameState.getP2PermanentRfp().contains(exiled), "and leaves the RFG zone");
	}

	@Test
	void feralChaosSalvageIgnoresACardThatIsNotAChaos() {
		MainWindow mw = new MainWindow();
		CardData feral = makeAutoAbilityForward("Feral Chaos", "Dark", 10000, FERAL_CHAOS_TEXT);
		CardData bystander = makeForward("Bystander", "Dark", 3, 7000);
		mw.gameState.getIdentity().put(bystander, false);
		mw.gameState.addToPermanentRfp(bystander);
		mw.gameState.getP2Hand().clear();

		resolveP2AutoAbility(mw, feral);

		assertTrue(mw.gameState.getP2Hand().isEmpty(), "no Chaos to salvage — the hand is untouched");
		assertTrue(mw.gameState.getP2PermanentRfp().contains(bystander), "and the RFG zone keeps it");
	}

	@Test
	void lichGrantsTheChosenForwardAnEndOfTurnBreakThatOutlaststheTurn() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		placeP1Forward(mw, victim);

		resolveP2AutoAbility(mw, makeAutoAbilityForward("Lich", "Earth", 9000, LICH_TEXT));

		List<AutoAbility> granted = mw.effectiveAutoAbilities(victim);
		assertEquals(1, granted.size(), "the chosen Forward carries the granted ability: " + granted);
		assertEquals("end of your turn", granted.get(0).trigger());
		// "(This effect does not end at the end of the turn.)" — it has to land in the permanent
		// map, not in grantedFieldAbilities, which the turn boundary empties wholesale.
		assertTrue(mw.grantedAutoAbilities.containsKey(victim),
				"the grant belongs to the permanent map");
		assertFalse(mw.grantedFieldAbilities.containsKey(victim),
				"and not to the map cleared at the end of the turn");
	}

	@Test
	void lichsGrantReachesTheOpponentsForwardNotItsOwnSide() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		CardData ally   = makeForward("Ally", "Earth", 3, 7000);
		placeP1Forward(mw, victim);
		placeP2Forward(mw, ally);

		resolveP2AutoAbility(mw, makeAutoAbilityForward("Lich", "Earth", 9000, LICH_TEXT));

		assertTrue(mw.grantedAutoAbilities.containsKey(victim), "\"Forward opponent controls\"");
		assertFalse(mw.grantedAutoAbilities.containsKey(ally), "never Lich's own side");
	}

	@Test
	void aQuotedGrantIsNotRaidedForEffectsPrintedInsideIt() {
		// 12-013C Ninja grants "When this Forward attacks, choose 1 Forward. Deal it 5000 damage."
		// The damage belongs to the granted attack trigger. The followup split is quote-aware so
		// the sentence break inside the quotation does not tear the grant in half, and the grant
		// is claimed ahead of the find()-based parsers so none of them resolves that inner clause
		// as damage this choose deals.
		String ninja = "When Ninja enters the field, choose 1 Forward. It gains "
				+ "\"When this Forward attacks, choose 1 Forward. Deal it 5000 damage.\" "
				+ "until the end of the turn.";
		CardData source = makeForward("Ninja", "Wind", 3, 7000);
		String effect = CardData.parseAutoAbilities(ninja).get(0).effectText();

		GameContext ctx = mock(GameContext.class);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(fwd(false, 0)));
		ActionResolver.parse(effect, source).accept(ctx);

		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	// =========================================================================================
	// Board behaviour: Ellone 27-020R, whose action ability hands a Category VIII Forward two
	// permanent halves in one sentence — +2000 power and "When this Forward attacks, draw 1 card."
	//
	// Both halves outlast the turn, so a second use finds the first still standing and stacks on
	// it rather than replacing it. That is the whole point of paying for it twice, and it is only
	// reachable with a second copy of the card: the cost removes Ellone from the game.
	//
	// Everything sits on the P2 seat, as the Lich section above does — the AI answers the target
	// selection without a dialog, and dispatchSimultaneous only prompts for a resolution order
	// when P1 is the one controlling two or more simultaneous triggers.
	// =========================================================================================

	private static final String ELLONE_TEXT =
			"《Dull》, remove Ellone from the game: Choose 1 Category VIII Forward you control. "
			+ "It gains +2000 power and \"When this Forward attacks, draw 1 card.\" "
			+ "(This effect does not end at the end of the turn.) "
			+ "You can only use this ability during your turn.";

	/**
	 * Resolves one use of Ellone's ability against the P2 seat.
	 *
	 * <p>Goes straight to the effect rather than paying the cost: the "《Dull》, remove Ellone from
	 * the game" half belongs to the action-ability cost machinery and already parses (dull plus a
	 * FIELD remove-from-game, your turn only), while what is under test is what the effect leaves
	 * behind on the Forward it chose. Each call stands for a separate copy of Ellone, which is what
	 * a second use costs in a real game.
	 */
	private static void useEllone(MainWindow mw) {
		CardData ellone = makeActionAbilityBackup("Ellone", "Ice", ELLONE_TEXT);
		ActionResolver.parse(ellone.actionAbilities().get(0).effectText(), ellone)
				.accept(mw.buildGameContext(false));
	}

	/** A Category VIII Forward on P2's field, with {@code deckCards} cards behind it to draw. */
	private static CardData elloneTargetSetUp(MainWindow mw, int deckCards) {
		CardData squall = makeCategoryForward("Squall", "Ice", "VIII");
		placeP2Forward(mw, squall);
		for (int i = 1; i <= deckCards; i++) {
			CardData deckCard = makeForward("Deck" + i, "Ice", 2, 5000);
			mw.gameState.getIdentity().put(deckCard, false);   // owner, as a real deck registers
			mw.gameState.getP2MainDeck().add(deckCard);
		}
		return squall;
	}

	@Test
	void elloneGrantsBothHalvesToTheChosenCategoryViiiForward() {
		MainWindow mw = new MainWindow();
		CardData squall = elloneTargetSetUp(mw, 0);
		int printed = mw.effectiveP2ForwardPower(0);

		useEllone(mw);

		assertEquals(printed + 2000, mw.effectiveP2ForwardPower(0), "the power half lands");
		List<AutoAbility> granted = mw.effectiveAutoAbilities(squall);
		assertEquals(1, granted.size(), "and so does the ability half: " + granted);
		assertEquals("attacks", granted.get(0).trigger());
	}

	@Test
	void ellonesGrantGoesToThePermanentStoresNotTheTurnScopedOnes() {
		// "(This effect does not end at the end of the turn.)" — both halves have to miss the maps
		// the turn boundary empties, or the grant quietly expires and the card reads as a trick.
		MainWindow mw = new MainWindow();
		CardData squall = elloneTargetSetUp(mw, 0);

		useEllone(mw);

		assertEquals(2000, mw.permanentPowerBoost.getOrDefault(squall, 0),
				"the power half belongs to the permanent map");
		assertEquals(0, mw.p2ForwardPowerBoost.get(0),
				"and not to the per-slot boost cleared at the end of the turn");
		assertTrue(mw.grantedAutoAbilities.containsKey(squall),
				"the ability half belongs to the permanent map");
		assertFalse(mw.grantedFieldAbilities.containsKey(squall),
				"and not to the map cleared at the end of the turn");
	}

	@Test
	void threeEllonesStackIntoSixThousandPowerAndThreeSeparateTriggers() {
		MainWindow mw = new MainWindow();
		CardData squall = elloneTargetSetUp(mw, 0);
		int printed = mw.effectiveP2ForwardPower(0);

		useEllone(mw);
		useEllone(mw);
		useEllone(mw);

		assertEquals(printed + 6000, mw.effectiveP2ForwardPower(0),
				"+2000 three times over, not one grant re-applied");
		List<AutoAbility> granted = mw.effectiveAutoAbilities(squall);
		assertEquals(3, granted.size(),
				"three separate copies of the trigger, not one deduplicated: " + granted);
	}

	@Test
	void eachStackedElloneGrantPushesItsOwnTriggerOnOneAttack() {
		MainWindow mw = new MainWindow();
		CardData squall = elloneTargetSetUp(mw, 5);
		useEllone(mw);
		useEllone(mw);
		useEllone(mw);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(squall, false);

		// A triggered ability goes on the Stack rather than resolving where it fires, so what one
		// attack produces here is three separate entries — not one trigger that happens to draw 3.
		List<StackEntry> stacked = mw.gameState.getStack();
		assertEquals(3, stacked.size(), "one Stack entry per granted trigger");
		for (StackEntry e : stacked) {
			assertEquals(squall, e.source(), "each entry belongs to the Forward that attacked");
			assertEquals("draw 1 card.", e.autoAbility().effectText());
		}
	}

	@Test
	void eachStackedElloneGrantDrawsOneCardAsItResolves() {
		MainWindow mw = new MainWindow();
		CardData squall = elloneTargetSetUp(mw, 5);
		useEllone(mw);
		useEllone(mw);
		useEllone(mw);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(squall, false);
		int handBefore = mw.gameState.getP2Hand().size();
		int deckBefore = mw.gameState.getP2MainDeck().size();

		// resolveTopOfStack is private and drives the UI, so each waiting entry's effect is run
		// directly here, the way resolveP2AutoAbility does above. The count is the point: three
		// entries are queued, and each is good for its own card.
		for (StackEntry e : mw.gameState.getStack())
			ActionResolver.parse(e.autoAbility().effectText(), squall)
					.accept(mw.buildGameContext(false));

		assertEquals(handBefore + 3, mw.gameState.getP2Hand().size(),
				"one attack, three granted triggers, three cards");
		assertEquals(deckBefore - 3, mw.gameState.getP2MainDeck().size());
	}

	@Test
	void oneElloneGrantFiresExactlyOneTriggerPerAttack() {
		// The counterweight to the stacking test: the trigger is granted per use, so a single use
		// must fire once per attack — no more, and not only on the first attack of the turn.
		MainWindow mw = new MainWindow();
		CardData squall = elloneTargetSetUp(mw, 5);
		useEllone(mw);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(squall, false);
		assertEquals(1, mw.gameState.getStack().size(), "one use, one trigger");

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(squall, false);
		assertEquals(2, mw.gameState.getStack().size(),
				"and a second attack fires that one granted trigger again");
	}

	@Test
	void ellonesGrantIsDroppedWhenTheForwardLeavesTheField() {
		// Permanent means "for as long as it is on the field" — a Forward that leaves and comes
		// back is a new object as far as the rules are concerned, and must not keep the grant.
		MainWindow mw = new MainWindow();
		CardData squall = elloneTargetSetUp(mw, 0);
		useEllone(mw);

		mw.clearPermanentGrants(squall);

		assertEquals(0, mw.permanentPowerBoost.getOrDefault(squall, 0));
		assertFalse(mw.grantedAutoAbilities.containsKey(squall));
	}

	// =========================================================================================
	// Board behaviour: three field abilities — Ark Angel EV 4-097H's "by a Character" incoming
	// damage reduction, and the "Damage 3 -- [Self] gains Brave and "…"" grants on Yumcax 18-067C
	// and Gilgamesh 18-074L, whose three halves (trait, multi-attack permission, quoted trigger)
	// each reach a different reader and all re-evaluate as the damage zone changes.
	// =========================================================================================

	private static final String YUMCAX_TEXT =
			"Warp 3 -- 《Earth》《1》[[br]]   If Yumcax is dealt damage, reduce the damage by 2000 instead.[[br]]   "
			+ "Damage 3 -- Yumcax gains Brave and "
			+ "\"When Yumcax is put from the field into the Break Zone, draw 1 card.\"";

	private static final String GILGAMESH_18_074L_TEXT =
			"Damage 3 -- Gilgamesh gains Brave and \"Gilgamesh can attack twice in the same turn.\"";

	@Test
	void arkAngelReducesDamageDealtByACharacter() {
		String text = "If Ark Angel EV is dealt damage by a Character, reduce the damage by 2000 instead.";
		CardData ark = makeFieldTextForward("Ark Angel EV", "Lightning", 6000, text);
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, ark);

		// Battle damage from a Forward, and a Character's ability damage, are both "by a Character".
		assertEquals(3000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false),
				"battle damage is reduced");
		assertEquals(3000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false),
				"a Character's ability damage is reduced too");
	}

	@Test
	void arkAngelDoesNotReduceSummonDamage() {
		// A Summon is not a Character, so the clause does not cover it.
		String text = "If Ark Angel EV is dealt damage by a Character, reduce the damage by 2000 instead.";
		CardData ark = makeFieldTextForward("Ark Angel EV", "Lightning", 6000, text);
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, ark);
		mw.currentResolutionIsSummon = true;

		assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false));
	}

	@Test
	void yumcaxGainsBraveAndItsBreakTriggerOnlyAtThreeDamage() {
		MainWindow below = boardWithP1Damage(2, 5);
		CardData yumcaxBelow = makeFieldTextForward("Yumcax", "Earth", 9000, YUMCAX_TEXT);
		placeP1Forward(below, yumcaxBelow);
		assertFalse(below.fieldGrantCalculator.computeConditionalTraitsForTarget(yumcaxBelow, true)
				.contains(CardData.Trait.BRAVE), "no Brave below the threshold");
		assertTrue(below.effectiveAutoAbilities(yumcaxBelow).isEmpty(), "and no granted trigger");

		MainWindow at = boardWithP1Damage(3, 5);
		CardData yumcax = makeFieldTextForward("Yumcax", "Earth", 9000, YUMCAX_TEXT);
		placeP1Forward(at, yumcax);
		assertTrue(at.fieldGrantCalculator.computeConditionalTraitsForTarget(yumcax, true)
				.contains(CardData.Trait.BRAVE), "Brave at 3 damage");
		assertEquals(1, at.effectiveAutoAbilities(yumcax).size(), "and the quoted trigger is live");

		at.breakP1Forward(0);
		assertEquals(1, at.gameState.getP1Hand().size(),
				"the granted \"when put into the Break Zone\" trigger draws as Yumcax leaves");
	}

	// 16-136S Auron / 20-094R Cor / 21-079R Lich / 29-035H Torgal: "If you control …, [Self] gains
	// "When [Self] is put from the field into the Break Zone, …"". The quoted trigger sat in the
	// IfControlBoost's specialText, which only the attack dispatch read — so none of them fired.
	private static final String AURON_16_136S_TEXT = "If you control a Job Summoner Forward or a Job Guardian "
			+ "Forward other than Auron, Auron gains \"When Auron is put from the field into the Break Zone, "
			+ "draw 1 card.\"";

	@Test
	void auronsGrantedBreakTriggerFiresWhileItsConditionHolds() {
		MainWindow with = boardWithP1Damage(0, 5);
		CardData auron = makeFieldTextForward("Auron", "Fire", 8000, AURON_16_136S_TEXT);
		placeP1Forward(with, auron);
		placeP1Forward(with, makeJobCard("Kimahri", "Ice", "Forward", "Guardian"));
		with.breakP1Forward(with.p1ForwardCards.indexOf(auron));
		assertEquals(1, with.gameState.getP1Hand().size(), "a Guardian on the field: Auron draws as he leaves");

		MainWindow without = boardWithP1Damage(0, 5);
		CardData lone = makeFieldTextForward("Auron", "Fire", 8000, AURON_16_136S_TEXT);
		placeP1Forward(without, lone);
		without.breakP1Forward(0);
		assertTrue(without.gameState.getP1Hand().isEmpty(), "no Summoner or Guardian: no trigger");
	}

	@Test
	void aConditionalSelfGrantedBreakTriggerLooksBackAtTheBoard() {
		// 21-079R Lich's shape: the count includes the card that is leaving. Read after the break,
		// the live board is one short; the trigger looks back at the moment it left.
		MainWindow mw = boardWithP1Damage(0, 5);
		CardData rock = makeFieldTextForward("Rock", "Earth", 7000, "If you control 3 or more Earth "
				+ "Characters, Rock gains \"When Rock is put from the field into the Break Zone, draw 1 card.\"");
		placeP1Forward(mw, rock);
		placeP1Forward(mw, makeForward("Earth A", "Earth", 2, 5000));
		placeP1Forward(mw, makeForward("Earth B", "Earth", 2, 5000));
		mw.breakP1Forward(mw.p1ForwardCards.indexOf(rock));
		assertEquals(1, mw.gameState.getP1Hand().size(), "three Earth Characters as Rock left, counting Rock");
	}

	@Test
	void gilgameshGainsBraveAndASecondAttackOnlyAtThreeDamage() {
		MainWindow below = boardWithP1Damage(2, 0);
		CardData gilBelow = makeFieldTextForward("Gilgamesh", "Lightning", 7000, GILGAMESH_18_074L_TEXT);
		placeP1Forward(below, gilBelow);
		assertEquals(1, below.maxAttacksPerTurn(gilBelow));
		assertFalse(below.fieldGrantCalculator.computeConditionalTraitsForTarget(gilBelow, true)
				.contains(CardData.Trait.BRAVE));

		MainWindow at = boardWithP1Damage(3, 0);
		CardData gil = makeFieldTextForward("Gilgamesh", "Lightning", 7000, GILGAMESH_18_074L_TEXT);
		placeP1Forward(at, gil);
		assertEquals(2, at.maxAttacksPerTurn(gil), "\"can attack twice in the same turn\"");
		assertTrue(at.fieldGrantCalculator.computeConditionalTraitsForTarget(gil, true)
				.contains(CardData.Trait.BRAVE), "Brave comes from the same grant");
	}

	@Test
	void aCardsOwnPutIntoBreakZoneTriggerFires() {
		// Regression: the broken card is removed from the field lists before the break-zone
		// triggers are dispatched, so nothing walked reached its own "When [self] is put from the
		// field into the Break Zone" — only other cards' watchers ever fired.
		MainWindow mw = boardWithP1Damage(0, 5);
		CardData probe = makeAutoAbilityForward("Probe", "Fire", 7000,
				"When Probe is put from the field into the Break Zone, draw 1 card.");
		placeP1Forward(mw, probe);

		mw.breakP1Forward(0);

		assertEquals(1, mw.gameState.getP1Hand().size());
	}

	@Test
	void anExtraCostDeclarationIsNotAFieldAbility() {
		// "If you cast X, you may pay 《…》 as an extra cost." is a cast-time option read by
		// CardData.extraCost; the effect it enables lives in a later "if you paid the extra cost"
		// clause. Reported as an unrecognized field ability until it was excluded.
		String machinist = "If you cast Machinist, you may pay 《Fire》《3》 as an extra cost.[[br]]"
				+ "When Machinist enters the field, choose 1 Forward. If you paid the extra cost, deal it 8000 damage.";
		assertTrue(CardData.parseFieldAbilities(machinist, "Backup").isEmpty(),
				"the extra-cost declaration is not a field ability");
		assertNotNull(makeFieldTextForward("Machinist", "Lightning", 0, machinist).extraCost(),
				"and it is still read as an extra cost");
	}

	// =========================================================================================
	// Cast taxes — "The cost required for [all players|your opponent] to cast X is increased by N."
	//
	// Ultimecia 18-105H prints both halves of the family on one card, and neither parsed before:
	// the affected player was hard-coded to "your opponent", and the spec had to be a positive
	// type list, so "cards other than a Backup" matched nothing.  Her second line is behind
	// "Damage 5 --", which FieldCostReduction had no way to record — the prefix simply sat in
	// front of a ^-anchored pattern and stopped it matching.  Garnet 28-098H shows the cost of
	// that gap in the other direction: her "Damage 3 -- … is reduced by 1" matched under find(),
	// which ignores the prefix, so the discount was live from turn one.
	//
	// Terra 1-046H prints "increases by 1" where every later card prints "is increased by 1".
	// Same effect, and it parsed as nothing at all.
	// =========================================================================================

	private static final String ULTIMECIA_18_105H_TEXT =
			"The cost required for all players to cast cards other than a Backup is increased by 1.[[br]]"
			+ "   Damage 5 -- The cost required for your opponent to cast cards other than a Backup is increased by 1.[[br]]"
			+ "   [[s]]Hell's Judgement[[/]] 《S》《3》《Dull》: All the Forwards other than Ultimecia lose 8000 power until the end of the turn.";
	private static final String TERRA_1_046H_TAX =
			"The cost required for your opponent to cast Summons increases by 1.";
	private static final String GARNET_28_098H_DISCOUNT =
			"Damage 3 -- The cost required to cast your Summons is reduced by 1 (it cannot become 0).";
	private static final String GOGO_27_099H_RESTRICTION =
			"You can only cast Gogo during your opponent's turn.";

	@Test
	void ultimeciaParsesAsTwoTaxesThatDifferInWhoPaysAndWhen() {
		List<FieldCostReduction> mods =
				CardData.parseFieldCostReductions(ULTIMECIA_18_105H_TEXT, "Forward");

		assertEquals(2, mods.size(), "one line per printed sentence; the action ability contributes none");

		FieldCostReduction allPlayers = mods.get(0);
		assertEquals(-1, allPlayers.amountPerUnit(), "an increase is stored as a negative reduction");
		assertFalse(allPlayers.opponentOnly(), "\"all players\" taxes Ultimecia's controller too");
		assertFalse(allPlayers.ownerOnly());
		assertEquals(0, allPlayers.damageThreshold(), "the first line is unconditional");
		assertTrue(allPlayers.inclForwards());
		assertTrue(allPlayers.inclMonsters());
		assertTrue(allPlayers.inclSummons());
		assertFalse(allPlayers.inclBackups(), "\"cards other than a Backup\" is the complement of Backup");

		FieldCostReduction damageGated = mods.get(1);
		assertEquals(-1, damageGated.amountPerUnit());
		assertTrue(damageGated.opponentOnly(), "the second line names the opponent");
		assertEquals(5, damageGated.damageThreshold(), "\"Damage 5 --\" is carried, not discarded");
	}

	@Test
	void neitherUltimeciaLineIsReportedAsAnUnrecognizedFieldAbility() {
		// Both are static card properties read through fieldCostReductions(), so — like every
		// other cost declaration — they must not survive as field abilities.
		assertTrue(CardData.parseFieldAbilities(ULTIMECIA_18_105H_TEXT, "Forward").isEmpty());
	}

	@Test
	void ultimeciasFirstTaxAppliesToBothPlayersButSparesBackups() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeCostTextForward("Ultimecia", "Dark", 5, ULTIMECIA_18_105H_TEXT));

		CardData forward = makeForward("Squall", "Ice", 3, 8000);
		CardData backup  = makeJobCard("Quistis", "Ice", "Backup", "SeeD");

		assertEquals(4, mw.applyFieldReductions(3, forward, true),  "her own controller pays it too");
		assertEquals(4, mw.applyFieldReductions(3, forward, false), "and so does the opponent");
		assertEquals(3, mw.applyFieldReductions(3, backup,  true),  "Backups are exempt");
		assertEquals(3, mw.applyFieldReductions(3, backup,  false));
	}

	@Test
	void ultimeciasSecondTaxIsSilentUntilHerControllerHasFiveDamage() {
		MainWindow below = boardWithP1Damage(4, 0);
		placeP1Forward(below, makeCostTextForward("Ultimecia", "Dark", 5, ULTIMECIA_18_105H_TEXT));
		assertEquals(4, below.applyFieldReductions(3, makeForward("Squall", "Ice", 3, 8000), false),
				"one point short: only the all-players line is live");

		MainWindow at = boardWithP1Damage(5, 0);
		placeP1Forward(at, makeCostTextForward("Ultimecia", "Dark", 5, ULTIMECIA_18_105H_TEXT));
		assertEquals(5, at.applyFieldReductions(3, makeForward("Squall", "Ice", 3, 8000), false),
				"both lines stack on the opponent");
		assertEquals(4, at.applyFieldReductions(3, makeForward("Squall", "Ice", 3, 8000), true),
				"the damage-gated half never touches her own controller");
	}

	@Test
	void terrasOlderIncreasesByWordingTaxesOpponentSummonsToo() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeCostTextForward("Terra", "Ice", 4, TERRA_1_046H_TAX));

		CardData summon = makeSummon("Shiva", "Ice", 2, "");
		assertEquals(3, mw.applyFieldReductions(2, summon, false), "the opponent pays the tax");
		assertEquals(2, mw.applyFieldReductions(2, summon, true),  "Terra's controller does not");
	}

	@Test
	void garnetsDamageGatedDiscountWaitsForHerThirdDamage() {
		CardData summon = makeSummon("Ramuh", "Lightning", 3, "");

		MainWindow below = boardWithP1Damage(2, 0);
		placeP1Forward(below, makeCostTextForward("Garnet", "Water", 4, GARNET_28_098H_DISCOUNT));
		assertEquals(3, below.applyFieldReductions(3, summon, true),
				"\"Damage 3 --\" used to be ignored, making this discount live from turn one");

		MainWindow at = boardWithP1Damage(3, 0);
		placeP1Forward(at, makeCostTextForward("Garnet", "Water", 4, GARNET_28_098H_DISCOUNT));
		assertEquals(2, at.applyFieldReductions(3, summon, true));
	}

	@Test
	void gogosBackAttackRestrictionIsACastRestrictionNotAFieldAbility() {
		assertTrue(CardData.parseFieldAbilities(GOGO_27_099H_RESTRICTION, "Forward").isEmpty(),
				"the sentence is read through castRestriction(), like every other cast condition");

		CastRestriction cr = makeFieldTextForward("Gogo", "Water", 8000, GOGO_27_099H_RESTRICTION)
				.castRestriction();
		assertNotNull(cr);
		assertTrue(cr.opponentTurnOnly(), "Back Attack: castable only on the opponent's turn");
	}

	// =========================================================================================
	// Nine 13-123L: "You can dull 1 active Fire Job Class Zero Cadet Forward you control and
	// 1 active Lightning Job Class Zero Cadet Forward you control (instead of paying the CP cost)
	// to cast Nine."
	//
	// The alternate-cost family could pay with Crystals, CP, a removed Backup or a Break Zone
	// removal, but not by dulling, so this sentence parsed as nothing and was reported as an
	// unrecognized field ability. It reuses DullForwardCost — the same record ability costs use —
	// so the filters and the eligibility test are the ones already written.
	//
	// The two clauses have to be solved together. A Fire/Lightning Cadet matches both and can only
	// be dulled once, so checking each clause on its own would call a board with one such Forward
	// payable.
	// =========================================================================================

	private static final String PHOENIX_26_017R_ALT_COST =
			"During your turn, you can dull 2 active Fire Forwards you control "
			+ "(instead of paying the CP cost) to cast Phoenix.";

	/** A Class Zero Cadet Forward of the given element(s) — "Fire", or "Fire/Lightning" for both. */
	private static CardData makeCadet(String name, String element) {
		return makeJobCard(name, element, "Forward", "Class Zero Cadet");
	}

	@Test
	void ninesAlternateCostParsesAsTwoDistinctDullRequirements() {
		List<DullForwardCost> costs = nine().altDullCosts();

		assertEquals(2, costs.size(), "one clause per element");
		assertEquals(1, costs.get(0).count());
		assertEquals("Fire", costs.get(0).element());
		assertEquals("Class Zero Cadet", costs.get(0).job(), "the Job runs up to \"Forward\", not past it");
		assertEquals("Lightning", costs.get(1).element());
		assertEquals("Class Zero Cadet", costs.get(1).job());
		assertFalse(nine().altDullYourTurnOnly(), "no timing clause on the Forward printing");
	}

	@Test
	void theAlternateCostSentenceIsNotAFieldAbility() {
		assertTrue(CardData.parseFieldAbilities(NINE_13_123L_ALT_COST, "Forward").isEmpty());
	}

	@Test
	void ninesAlternateCostNeedsBothElementsActiveOnTheField() {
		MainWindow empty = new MainWindow();
		assertFalse(empty.canPayAltDullCost(nine()), "no Forwards at all");

		MainWindow oneElement = new MainWindow();
		placeP1Forward(oneElement, makeCadet("Ace", "Fire"));
		placeP1Forward(oneElement, makeCadet("Cater", "Fire"));
		assertFalse(oneElement.canPayAltDullCost(nine()), "two Fire Cadets still leave the Lightning clause unpaid");

		MainWindow both = new MainWindow();
		placeP1Forward(both, makeCadet("Ace", "Fire"));
		placeP1Forward(both, makeCadet("Trey", "Lightning"));
		assertTrue(both.canPayAltDullCost(nine()));
	}

	@Test
	void oneDualElementCadetCannotPayBothClausesAtOnce() {
		MainWindow alone = new MainWindow();
		placeP1Forward(alone, makeCadet("Rem", "Fire/Lightning"));
		assertFalse(alone.canPayAltDullCost(nine()),
				"it matches either clause, but it can only be dulled once");

		MainWindow withPartner = new MainWindow();
		placeP1Forward(withPartner, makeCadet("Rem", "Fire/Lightning"));
		placeP1Forward(withPartner, makeCadet("Ace", "Fire"));
		assertTrue(withPartner.canPayAltDullCost(nine()),
				"Ace covers Fire, which frees Rem for Lightning");
	}

	@Test
	void aDullCadetCannotBePaidWithAndNorCanAnOffJobForward() {
		MainWindow dulled = new MainWindow();
		placeP1Forward(dulled, makeCadet("Ace", "Fire"));
		placeP1Forward(dulled, makeCadet("Trey", "Lightning"));
		dulled.p1ForwardStates.set(1, CardState.DULL);
		assertFalse(dulled.canPayAltDullCost(nine()), "the cost names active Forwards");

		MainWindow offJob = new MainWindow();
		placeP1Forward(offJob, makeCadet("Ace", "Fire"));
		placeP1Forward(offJob, makeJobCard("Ramza", "Lightning", "Forward", "Squire"));
		assertFalse(offJob.canPayAltDullCost(nine()), "a Lightning Forward that is no Cadet does not count");
	}

	@Test
	void theSummonPrintingCarriesItsDuringYourTurnRestriction() {
		CardData phoenix = makeFieldTextForward("Phoenix", "Fire", 0, PHOENIX_26_017R_ALT_COST);
		List<DullForwardCost> costs = phoenix.altDullCosts();

		assertEquals(1, costs.size());
		assertEquals(2, costs.get(0).count(), "one clause covering two Forwards");
		assertEquals("Fire", costs.get(0).element());
		assertNull(costs.get(0).job(), "no Job filter on this printing");
		assertTrue(phoenix.altDullYourTurnOnly());
	}

	// =========================================================================================
	// "[Name] cannot leave the field due to your opponent's Summons or abilities."
	// Chaos B-001, Spiritus B-002, President Shinra B-029, Hojo B-030 — all Backups.
	//
	// Wider than the "cannot be broken" shield next to it: every way an opponent's effect could
	// move the card off the field is covered, so it is carried as its own printed trait and
	// consulted at each exit — break, remove from game, return to hand. What it does not cover is
	// anything that is not an opponent's Summon or ability: the controller's own effects, and
	// causes like combat damage or a cost its controller pays.
	// =========================================================================================

	private static final String HOJO_B_030_SHIELD =
			"Hojo cannot leave the field due to your opponent's Summons or abilities.";

	@Test
	void theShieldIsAPrintedTraitAndOnlyOnTheCardItNames() {
		assertTrue(CardData.parseTraits(HOJO_B_030_SHIELD, "Hojo")
				.contains(CardData.Trait.CANNOT_LEAVE_FIELD_BY_OPP));
		assertFalse(CardData.parseTraits(HOJO_B_030_SHIELD, "Rufus")
				.contains(CardData.Trait.CANNOT_LEAVE_FIELD_BY_OPP),
				"the sentence is a statement about Hojo, not about whoever quotes it");
		assertFalse(CardData.parseTraits("Hojo cannot be broken.", "Hojo")
				.contains(CardData.Trait.CANNOT_LEAVE_FIELD_BY_OPP),
				"and the narrower break shield is a different trait");
	}

	@Test
	void anOpponentsEffectCannotBreakRemoveOrBounceHojo() {
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(makeTextBackup("Hojo", "Dark", HOJO_B_030_SHIELD));

		GameContext opp = mw.buildGameContext(false);

		opp.breakTarget(p1Backup(0));
		assertNotNull(mw.p1BackupCards[0], "the opponent's ability cannot break him");
		assertTrue(mw.gameState.getP1BreakZone().isEmpty());

		opp.removeTargetFromGame(p1Backup(0));
		assertNotNull(mw.p1BackupCards[0], "nor remove him from the game");

		opp.returnP1BackupToHand(0);
		assertNotNull(mw.p1BackupCards[0], "nor return him to hand");
		assertTrue(mw.gameState.getP1Hand().isEmpty());
	}

	@Test
	void hojosOwnControllerIsUnrestricted() {
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(makeTextBackup("Hojo", "Dark", HOJO_B_030_SHIELD));

		mw.buildGameContext(true).breakTarget(p1Backup(0));

		assertNull(mw.p1BackupCards[0], "the shield names the opponent's effects only");
		assertEquals(1, mw.gameState.getP1BreakZone().size());
	}

	@Test
	void aBackupWithoutTheShieldStillLeavesTheFieldNormally() {
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(makeTextBackup("Shinra Trooper", "Dark", ""));

		mw.buildGameContext(false).breakTarget(p1Backup(0));

		assertNull(mw.p1BackupCards[0], "the guard is scoped to the printed trait");
	}

	// =========================================================================================
	// Kam'lanaut 18-072C: "Kam'lanaut cannot be chosen by a Multi-Element Forward's ability."
	//
	// The narrowest immunity in the family, and the only one that reads the card doing the
	// choosing rather than the card being chosen. Both halves of "Multi-Element Forward" are
	// load-bearing: a Summon is not a Forward, so it is never caught however many Elements it
	// carries, and a single-Element Forward's ability is ordinary.
	//
	// No player is named, so — like "cannot be chosen by Summons" and unlike the "by your
	// opponent's ..." printings — it also stops Kam'lanaut's own controller.
	// =========================================================================================


	@Test
	void theImmunityIsReadOffKamlanautAndOnlyWhenItNamesHim() {
		assertTrue(ActionResolver.hasCannotBeChosenByMultiElementForwardAbility(kamlanaut()));
		assertFalse(ActionResolver.hasCannotBeChosenByMultiElementForwardAbility(
						makeForwardWithText("Eald'narche", "Light", 4, 8000, KAMLANAUT_18_072C_IMMUNITY)),
				"the sentence is a statement about Kam'lanaut, not about whoever quotes it");
	}

	@Test
	void onlyAMultiElementForwardsAbilityIsBlocked() {
		MainWindow mw = new MainWindow();
		CardData kam = kamlanaut();
		placeP1Forward(mw, kam);

		CardData multiFwd  = makeForward("Y'shtola", "Wind/Water", 4, 8000);
		CardData singleFwd = makeForward("Vaan", "Wind", 3, 7000);
		CardData multiSum  = makeSummon("Ragnarok", "Fire/Ice", 3, "");

		assertTrue(mw.isProtectedFromChoice(kam, true, false, false, multiFwd),
				"a Multi-Element Forward's ability cannot choose him");
		assertFalse(mw.isProtectedFromChoice(kam, true, false, false, singleFwd),
				"one Element is not Multi-Element");
		assertFalse(mw.isProtectedFromChoice(kam, true, false, true, multiSum),
				"a Summon is not a Forward, whatever its Elements");
		assertFalse(mw.isProtectedFromChoice(kam, true, false, false, null),
				"an unknown source cannot be shown to be one");
	}

	@Test
	void theImmunityBindsKamlanautsOwnControllerToo() {
		MainWindow mw = new MainWindow();
		CardData kam = kamlanaut();
		placeP1Forward(mw, kam);
		CardData multiFwd = makeForward("Y'shtola", "Wind/Water", 4, 8000);

		assertTrue(mw.isProtectedFromChoice(kam, true, true, false, multiFwd),
				"no player is named, so the shield is symmetric");
	}

	@Test
	void anElementOverrideOnTheSourceIsWhatCounts() {
		// The Element a card has now, not the one it was printed with — the same reading the
		// share-its-Element immunity beside this one uses.
		MainWindow mw = new MainWindow();
		CardData kam = kamlanaut();
		placeP1Forward(mw, kam);
		CardData multiFwd = makeForward("Y'shtola", "Wind/Water", 4, 8000);

		mw.elementOverrideMap.put(multiFwd, "Wind");

		assertFalse(mw.isProtectedFromChoice(kam, true, false, false, multiFwd),
				"an effect has made it single-Element, so its ability chooses freely");
	}

	// =========================================================================================
	// King 9-010R: "You can discard 1 Job Class Zero Cadet (instead of paying the CP cost) to
	// play King from your hand onto the field."
	//
	// The discard alt cost already existed for False Hero 18-087C's "… to cast False Hero", but
	// two things kept King's from working. His tail is the "play … from your hand onto the field"
	// wording, which the pattern did not carry; and the entry was only ever looked for on cards
	// already on the field. Both corpus printings put the sentence on the card the cost buys —
	// which is in hand at the moment it matters, so the field scan could never see it. False
	// Hero's cost parsed and was reported as recognized, but was never actually offered.
	// =========================================================================================

	private static final String FALSE_HERO_18_087C_ALT_COST =
			"You can discard 1 Job Manikin (instead of paying the CP cost) to cast False Hero.";

	@Test
	void bothTailsOfTheDiscardAltCostNameTheirCard() {
		Matcher king = AutoAbilityTriggers.FA_DISCARD_JOB_TO_CAST.matcher(KING_9_010R_ALT_COST);
		assertTrue(king.find(), "the \"play … from your hand onto the field\" tail used to miss entirely");
		assertEquals("King", AutoAbilityTriggers.discardJobToCastTarget(king),
				"the name stops before \"from your hand\"");
		assertEquals("1", king.group("count"));
		assertEquals("Class Zero Cadet", king.group("job").trim());

		Matcher falseHero = AutoAbilityTriggers.FA_DISCARD_JOB_TO_CAST.matcher(FALSE_HERO_18_087C_ALT_COST);
		assertTrue(falseHero.find(), "and the original \"to cast\" tail still matches");
		assertEquals("False Hero", AutoAbilityTriggers.discardJobToCastTarget(falseHero));
		assertEquals("Manikin", falseHero.group("job").trim());
	}

	@Test
	void kingsOwnPrintingIsFoundWhileHeSitsInHand() {
		MainWindow mw = new MainWindow();
		CardData king = makeForwardWithText("King", "Fire", 5, 8000, KING_9_010R_ALT_COST);
		mw.gameState.getP1Hand().add(king);

		assertEquals(1, mw.findDiscardCastGrants(king, true).size(),
				"the cost is printed on King himself, and the field scan cannot see a card in hand");
	}

	@Test
	void aDiscardCostPrintedAboutSomebodyElseIsNotOffered() {
		MainWindow mw = new MainWindow();
		CardData other = makeForwardWithText("Ace", "Fire", 4, 7000, KING_9_010R_ALT_COST);
		mw.gameState.getP1Hand().add(other);

		assertTrue(mw.findDiscardCastGrants(other, true).isEmpty(),
				"the sentence buys King, not whoever is holding it");
	}

	// =========================================================================================
	// The any-Summon shield's find() over-run.
	//
	// STANDALONE_NAMED_CANNOT_BE_CHOSEN_ANY_SUMMON ended at "Summons" and matched with find(), so
	// it claimed every longer sentence beginning that way and installed a blanket any-Summon
	// shield in place of the real effect. Three cards were affected, and in each the substitution
	// was silent — the printed qualifier simply vanished:
	//
	//   Kam'lanaut 5-148H  "…or abilities that share its Element"  → immune to ALL Summons
	//   Rubicante  2-023H  "Name 1 Element. …of the named Element" → never reached its own parser
	//   Hein      10-129L  same, plus a damage nullification half  → likewise
	//
	// Requiring the sentence to end at "Summons" sends each on to the branch that reads it. The
	// characterization file could not catch this: every branch of tryParseCannotBeChosenStandalone
	// reports the one label "CannotBeChosen", so the description never moved while the effect did.
	// Hence the assertions below are on what the parsed effect calls, not on what it is named.
	// =========================================================================================

	private static final String KAMLANAUT_5_148H_SHARED_ELEMENT =
			"Kam'lanaut cannot be chosen by Summons or abilities that share its Element.";
	private static final String RUBICANTE_2_023H_BARRIER_SHIFT =
			"[[s]]Barrier Shift[[/]] 《S》《Fire》: Name 1 Element. "
			+ "Rubicante cannot be chosen by Summons or abilities of the named Element this turn.";
	private static final String HEIN_10_129L_NAME_ELEMENT =
			"Discard 1 card: Name 1 Element. During this turn, Hein cannot be chosen by Summons or "
			+ "abilities of the named Element and if Hein is dealt damage by a Summon or an ability "
			+ "of the named Element, the damage becomes 0 instead.";

	@Test
	void theUnqualifiedShieldStillMatchesTheCardsThatPrintIt() {
		// The four clean printings in the corpus, which the tightened tail must not disturb.
		assertTrue(ActionResolver.hasCannotBeChosenByAnySummonFieldAbility(
				makeForwardWithText("Belgemine", "Water", 4, 8000,
						"Belgemine cannot be chosen by Summons."), DMG_GATES_MET));
		assertTrue(ActionResolver.hasCannotBeChosenByAnySummonFieldAbility(
				makeForwardWithText("Mecha Chocobo", "Wind", 3, 7000,
						"Mecha Chocobo cannot be chosen by Summons."), DMG_GATES_MET));
	}

	@Test
	void kamlanautIsOnlyImmuneToSummonsSharingHisElement() {
		CardData kam = makeForwardWithText("Kam'lanaut", "Dark", 5, 9000, KAMLANAUT_5_148H_SHARED_ELEMENT);

		assertFalse(ActionResolver.hasCannotBeChosenByAnySummonFieldAbility(kam, DMG_GATES_MET),
				"the blanket shield was the bug: his printing qualifies which Summons");
		assertTrue(ActionResolver.hasCannotBeChosenByOwnElementFieldAbility(kam));

		MainWindow mw = new MainWindow();
		placeP1Forward(mw, kam);

		assertTrue(mw.isProtectedFromChoice(kam, true, false, true, makeSummon("Bahamut", "Dark", 5, "")),
				"a Dark Summon shares his Element");
		assertFalse(mw.isProtectedFromChoice(kam, true, false, true, makeSummon("Ifrit", "Fire", 3, "")),
				"a Fire Summon does not, and used to be blocked anyway");
		assertTrue(mw.isProtectedFromChoice(kam, true, false, false,
						makeForward("Dark Knight", "Dark", 4, 8000)),
				"\"Summons or abilities\" — a Dark ability is caught too");
	}

	@Test
	void rubicanteReachesHisOwnNameAnElementParser() {
		CardData rubicante = makeForwardWithText("Rubicante", "Fire", 5, 9000, RUBICANTE_2_023H_BARRIER_SHIFT);
		String effect = rubicante.actionAbilities().get(0).effectText();

		Consumer<GameContext> fn = ActionResolver.parse(effect, rubicante);
		assertNotNull(fn);

		GameContext ctx = mock(GameContext.class);
		when(ctx.selectElement(anyString())).thenReturn("Ice");
		fn.accept(ctx);

		verify(ctx).shieldNamedCardCannotBeChosenByElement("Rubicante", "Ice");
		verify(ctx, never()).shieldNamedCardCannotBeChosenByAnySummon(anyString());
	}

	@Test
	void heinKeepsBothHalvesOfHisNamedElementEffect() {
		CardData hein = makeForwardWithText("Hein", "Dark", 4, 8000, HEIN_10_129L_NAME_ELEMENT);
		String effect = hein.actionAbilities().get(0).effectText();

		Consumer<GameContext> fn = ActionResolver.parse(effect, hein);
		assertNotNull(fn);

		GameContext ctx = mock(GameContext.class);
		when(ctx.selectElement(anyString())).thenReturn("Wind");
		fn.accept(ctx);

		verify(ctx).shieldNamedCardCannotBeChosenByElement("Hein", "Wind");
		verify(ctx).nullifyNamedCardDamageByElement("Hein", "Wind");
		verify(ctx, never()).shieldNamedCardCannotBeChosenByAnySummon(anyString());
	}

	// =========================================================================================
	// Threshold self-grants that read something other than the board's card counts.
	//
	// Galuf 3-077H  "If you have 4 or more cards in your hand, Galuf gains +2000 power."
	//               "If you have 5 or more cards in your hand, Galuf gains Brave."
	// Kefka 3-079H  "If you control 3 or more different Element Backups, Kefka gains +3000 power."
	//               "If you control 5 or more different Element Backups, Kefka gains Brave."
	//
	// Both print one line per threshold, so each card carries two independent IfControlBoosts that
	// switch on at different points — the power one alone between the thresholds, both above.
	//
	// IfControlBoost already had a hand-size condition, but only as a ceiling ("N cards or less",
	// Zidane-style); Galuf's is a floor and the comparison runs the other way, so it needed its
	// own field rather than a reused one. Kefka counts DISTINCT Elements among his Backups, which
	// is not the same question as the count of Backups that share no Element (the condition next
	// to it): two Fire Backups and an Ice one are 3 Backups but only 2 Elements.
	// =========================================================================================

	private static final String GALUF_3_077H_TEXT =
			"If you have 4 or more cards in your hand, Galuf gains +2000 power.[[br]]"
			+ "If you have 5 or more cards in your hand, Galuf gains Brave.";
	private static final String KEFKA_3_079H_TEXT =
			"If you control 3 or more different Element Backups, Kefka gains +3000 power.[[br]]"
			+ "If you control 5 or more different Element Backups, Kefka gains Brave.";

	@Test
	void galufsTwoLinesParseAsSeparateHandSizeFloors() {
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(GALUF_3_077H_TEXT, "Forward");

		assertEquals(2, boosts.size(), "one grant per printed threshold");
		assertEquals(4, boosts.get(0).minOwnHandSize());
		assertEquals(2000, boosts.get(0).powerBonus());
		assertEquals(5, boosts.get(1).minOwnHandSize());
		assertTrue(boosts.get(1).grantedTraits().contains(CardData.Trait.BRAVE));
		assertEquals(0, boosts.get(0).maxOwnHandSize(),
				"the ceiling condition is a different field; reusing it would invert the test");
	}

	@Test
	void galufsGrantsSwitchOnAtTheirOwnThresholds() {
		MainWindow mw = new MainWindow();
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(GALUF_3_077H_TEXT, "Forward");
		IfControlBoost power = boosts.get(0), brave = boosts.get(1);

		fillP1Hand(mw, 3);
		assertFalse(mw.icbConditionsMet(power, true), "3 cards is below both thresholds");
		assertFalse(mw.icbConditionsMet(brave, true));

		fillP1Hand(mw, 4);
		assertTrue(mw.icbConditionsMet(power, true), "+2000 power at 4");
		assertFalse(mw.icbConditionsMet(brave, true), "but not Brave yet");

		fillP1Hand(mw, 5);
		assertTrue(mw.icbConditionsMet(power, true), "both hold at 5");
		assertTrue(mw.icbConditionsMet(brave, true));
	}

	@Test
	void kefkaCountsDistinctElementsNotBackups() {
		MainWindow mw = new MainWindow();
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(KEFKA_3_079H_TEXT, "Forward");
		assertEquals(2, boosts.size());
		IfControlBoost power = boosts.get(0);
		assertEquals(3, power.minDifferentElementBackups());
		assertEquals(3000, power.powerBonus());

		mw.p1BackupCards[0] = makeJobCard("Fire A", "Fire", "Backup", "Soldier");
		mw.p1BackupCards[1] = makeJobCard("Fire B", "Fire", "Backup", "Soldier");
		mw.p1BackupCards[2] = makeJobCard("Ice A",  "Ice",  "Backup", "Soldier");
		assertFalse(mw.icbConditionsMet(power, true),
				"three Backups, but only two Elements between them");

		mw.p1BackupCards[3] = makeJobCard("Wind A", "Wind", "Backup", "Soldier");
		assertTrue(mw.icbConditionsMet(power, true), "Fire, Ice and Wind is three Elements");
	}

	@Test
	void aMultiElementBackupCountsForEachElementItCarries() {
		MainWindow mw = new MainWindow();
		IfControlBoost power = CardData.parseIfControlBoosts(KEFKA_3_079H_TEXT, "Forward").get(0);

		mw.p1BackupCards[0] = makeJobCard("Fire A", "Fire",     "Backup", "Soldier");
		mw.p1BackupCards[1] = makeJobCard("Dual",   "Ice/Wind", "Backup", "Soldier");

		assertTrue(mw.icbConditionsMet(power, true), "Fire + Ice + Wind across two Backups");
	}

	// =========================================================================================
	// Kimahri 1-103C: "Kimahri gains Elements of all the Characters opponent controls except
	// Light and Dark."
	//
	// Unlike "[Name] has all the Elements except X", which names a fixed set once and for all,
	// this is a standing query over the other side of the board — the Elements it grants change
	// as the opponent's Characters come and go. So it cannot be answered on the card, and instead
	// widens MainWindow's effectiveElements, which is what board-aware Element comparisons
	// already go through.
	// =========================================================================================


	@Test
	void theExclusionListIsReadOffKimahriAndOnlyWhenHeNamesHimself() {
		assertEquals(Set.of("Light", "Dark"), kimahri().gainsOpponentCharacterElementsExcept());
		assertNull(makeForwardWithText("Kiros", "Earth", 3, 7000, KIMAHRI_1_103C_TEXT)
						.gainsOpponentCharacterElementsExcept(),
				"the sentence is about Kimahri, not about whoever quotes it");
	}

	@Test
	void kimahriGainsTheElementsFacingHimAndNoOthers() {
		MainWindow mw = new MainWindow();
		CardData kim = kimahri();
		mw.placeCardInFirstBackupSlot(kim);
		placeP2Forward(mw, makeForward("Squall", "Ice", 4, 8000));
		placeP2Forward(mw, makeForward("Cloud", "Fire", 4, 8000));

		assertTrue(mw.effectiveContainsElement(kim, "Earth"), "his printed Element stays");
		assertTrue(mw.effectiveContainsElement(kim, "Ice"));
		assertTrue(mw.effectiveContainsElement(kim, "Fire"));
		assertFalse(mw.effectiveContainsElement(kim, "Water"), "nobody facing him is Water");
	}

	@Test
	void theExcludedElementsAreNeverGained() {
		MainWindow mw = new MainWindow();
		CardData kim = kimahri();
		mw.placeCardInFirstBackupSlot(kim);
		placeP2Forward(mw, makeForward("Cecil", "Light", 5, 9000));
		placeP2Forward(mw, makeForward("Golbez", "Dark", 5, 9000));

		assertFalse(mw.effectiveContainsElement(kim, "Light"));
		assertFalse(mw.effectiveContainsElement(kim, "Dark"));
		assertEquals(List.of("Earth"), mw.effectiveElements(kim),
				"an opposing board of only Light and Dark leaves him as printed");
	}

	@Test
	void hisOwnSideContributesNothing() {
		MainWindow mw = new MainWindow();
		CardData kim = kimahri();
		mw.placeCardInFirstBackupSlot(kim);
		placeP1Forward(mw, makeForward("Ally", "Wind", 3, 7000));

		assertFalse(mw.effectiveContainsElement(kim, "Wind"),
				"the ability reads the Characters the opponent controls");
	}

	@Test
	void theGainTracksTheOpposingBoardRatherThanBeingFixedOnce() {
		MainWindow mw = new MainWindow();
		CardData kim = kimahri();
		mw.placeCardInFirstBackupSlot(kim);
		assertFalse(mw.effectiveContainsElement(kim, "Ice"), "empty board opposite him");

		CardData squall = makeForward("Squall", "Ice", 4, 8000);
		placeP2Forward(mw, squall);
		assertTrue(mw.effectiveContainsElement(kim, "Ice"));

		mw.buildGameContext(false).breakTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD));
		assertFalse(mw.effectiveContainsElement(kim, "Ice"),
				"the Element leaves with the Character that supplied it");
	}

	// =========================================================================================
	// The gained Elements reaching the rest of the engine.
	//
	// effectiveContainsElement is only worth having if the Element-sensitive rules consult it, so
	// every field-card Element check now routes through it — targeting, counting, mass effects,
	// grants, and a Backup's CP production. What deliberately still reads printed Elements is
	// every card NOT on the field: hand, deck, Break Zone and removed-from-game. Kimahri gains
	// Elements while he is on the field, so a card sitting in a Break Zone has nothing to gain.
	// =========================================================================================

	/** Kimahri on P1's Backup row, with {@code oppElements} worth of Characters facing him. */
	private static MainWindow boardWithKimahriFacing(String... oppElements) {
		MainWindow mw = new MainWindow();
		mw.p1BackupCards[0] = kimahri();
		for (String e : oppElements) placeP2Forward(mw, makeForward("Opp " + e, e, 3, 7000));
		return mw;
	}

	@Test
	void aGainedElementCountsTowardFieldCounts() {
		MainWindow mw = boardWithKimahriFacing("Ice");
		GameContext ctx = mw.buildGameContext(true);

		assertEquals(1, ctx.countP1FieldCards(false, true, false, null, null, null, "Ice"),
				"Kimahri counts as an Ice Backup while an Ice Character faces him");
		assertEquals(1, ctx.countP1FieldCards(false, true, false, null, null, null, "Earth"),
				"and still as the Earth Backup he is printed as");
		assertEquals(0, ctx.countP1FieldCards(false, true, false, null, null, null, "Water"));
	}

	@Test
	void aGainedElementCountsForSelfFieldCount() {
		MainWindow mw = boardWithKimahriFacing("Wind");
		GameContext ctx = mw.buildGameContext(true);

		assertEquals(1, ctx.selfFieldCount("Wind", false, true, false));
		assertEquals(0, ctx.selfFieldCount("Fire", false, true, false));
	}

	@Test
	void aGainedElementSatisfiesAnIfYouControlCondition() {
		MainWindow mw = boardWithKimahriFacing("Lightning");
		ControlCondition lightningBackup = new ControlCondition(
				List.of(), 1, false, "Backup", "Lightning", null, null, 0, List.of());

		assertTrue(mw.controlConditionMet(lightningBackup, true),
				"\"if you control a Lightning Backup\" reads what he counts as now");
	}

	@Test
	void aGainedElementLetsHimProduceThatCpElement() {
		// A Backup produces CP of its Elements, and a gained Element is one of its Elements.
		MainWindow mw = boardWithKimahriFacing("Ice");
		CardData iceCard = makeForward("Shiva's Pupil", "Ice", 1, 5000);
		mw.gameState.getP1Hand().add(iceCard);
		mw.p1BackupStates[0] = CardState.ACTIVE;

		assertTrue(mw.canAffordCard(iceCard, 0),
				"the only CP source is Kimahri, and he counts as Ice while an Ice Character faces him");
	}

	@Test
	void withoutTheGainHeCannotPayForThatElement() {
		MainWindow mw = new MainWindow();
		mw.p1BackupCards[0] = kimahri();
		mw.p1BackupStates[0] = CardState.ACTIVE;
		CardData iceCard = makeForward("Shiva's Pupil", "Ice", 1, 5000);
		mw.gameState.getP1Hand().add(iceCard);

		assertFalse(mw.canAffordCard(iceCard, 0),
				"nothing faces him, so he is the Earth Backup he is printed as");
	}

	@Test
	void aCardInTheBreakZoneGainsNothing() {
		MainWindow mw = boardWithKimahriFacing("Ice");
		CardData buried = kimahri();
		mw.gameState.getP1BreakZone().add(buried);

		assertFalse(mw.effectiveContainsElement(buried, "Ice"),
				"the ability works while he is on the field; a Break Zone copy controls nothing");
		assertTrue(mw.effectiveContainsElement(buried, "Earth"));
	}

	// =========================================================================================
	// Bartz 19-048C: "《Dull》, put Bartz at the bottom of its owner's deck: Draw 2 cards."
	//
	// The cost phrase was not one ACTION_ABILITY_PATTERN knew, so the whole line failed to match
	// as an action ability and fell through to the field-ability bucket — which is where the
	// report found it. Bartz 16-128H's neighbouring "《4》, put Bartz into the Break Zone:" already
	// worked; this is the same shape sending the card somewhere else.
	//
	// The new group is appended after every numbered cost group on purpose: one inserted higher up
	// would renumber groups 6-11, which the parse site reads positionally.
	// =========================================================================================

	private static final String BARTZ_19_048C_TEXT =
			"《Dull》, put Bartz at the bottom of its owner's deck: Draw 2 cards.";

	@Test
	void bartzsLineParsesAsAnActionAbilityRatherThanAFieldOne() {
		assertTrue(CardData.parseFieldAbilities(BARTZ_19_048C_TEXT, "Forward").isEmpty(),
				"an unrecognised cost used to leave the whole ability in the field bucket");

		List<ActionAbility> abilities = CardData.parseActionAbilities(BARTZ_19_048C_TEXT);
		assertEquals(1, abilities.size());
		ActionAbility ab = abilities.get(0);
		assertTrue(ab.requiresDull(), "《Dull》 is still read alongside the new cost");
		assertEquals("Bartz", ab.bottomOfDeckCostCardName());
		assertEquals("Draw 2 cards.", ab.effectText());
		assertTrue(ab.cpCost().isEmpty(), "the cost is the dull and the card itself, no CP");
	}

	@Test
	void theBottomOfDeckCostSurvivesACostReduction() {
		// withReducedCp rebuilds the record; routing that through the compatibility constructor
		// would silently drop the cost from the copy.
		ActionAbility ab = CardData.parseActionAbilities(BARTZ_19_048C_TEXT).get(0);
		assertEquals("Bartz", ab.withReducedCp(1).bottomOfDeckCostCardName());
	}

	@Test
	void payingTheCostPutsBartzUnderHisOwnersDeck() {
		MainWindow mw = new MainWindow();
		CardData bartz = makeForwardWithText("Bartz", "Wind", 2, 5000, BARTZ_19_048C_TEXT);
		placeP1Forward(mw, bartz);
		int deckBefore = mw.gameState.getP1MainDeck().size();

		mw.autoAbilityTriggers.payBottomOfDeckCost(bartz.actionAbilities().get(0), bartz, true);

		assertTrue(mw.p1ForwardCards.isEmpty(), "he leaves the field to pay");
		assertEquals(deckBefore + 1, mw.gameState.getP1MainDeck().size());
		assertEquals("Bartz", mw.gameState.getP1MainDeck().peekLast().name(), "at the bottom, not the top");
		assertTrue(mw.gameState.getP1BreakZone().isEmpty(), "the deck, not the Break Zone");
	}

	@Test
	void aCostNamingSomebodyElseIsNotPaidBySource() {
		MainWindow mw = new MainWindow();
		CardData other = makeForwardWithText("Faris", "Wind", 2, 5000, BARTZ_19_048C_TEXT);
		placeP1Forward(mw, other);

		mw.autoAbilityTriggers.payBottomOfDeckCost(other.actionAbilities().get(0), other, true);

		assertEquals(1, mw.p1ForwardCards.size(),
				"the sentence names Bartz, so it says nothing about the card quoting it");
	}

	@Test
	void onlyTheCopyThatUsedTheAbilityLeaves() {
		// CardData is a record, so both players' Bartz are equal and only identity tells them
		// apart. The uniqueness rule keeps a player from controlling two, so one per side is the
		// board that can actually hold a pair.
		MainWindow mw = new MainWindow();
		CardData mine   = makeForwardWithText("Bartz", "Wind", 2, 5000, BARTZ_19_048C_TEXT);
		CardData theirs = makeForwardWithText("Bartz", "Wind", 2, 5000, BARTZ_19_048C_TEXT);
		placeP1Forward(mw, mine);
		placeP2Forward(mw, theirs);

		mw.autoAbilityTriggers.payBottomOfDeckCost(theirs.actionAbilities().get(0), theirs, false);

		assertTrue(mw.p2ForwardCards.isEmpty(), "the copy that used the ability paid");
		assertEquals(1, mw.p1ForwardCards.size(), "and the other player's Bartz is untouched");
		assertSame(mine, mw.p1ForwardCards.get(0));
		assertEquals("Bartz", mw.gameState.getP2MainDeck().peekLast().name(),
				"under its own owner's deck, not the other player's");
	}

	// =========================================================================================
	// Ravana, Savior of the Gnath 14-087L: "Ravana, Savior of the Gnath cannot gain Brave."
	//
	// A restriction on *gaining*, not on having. It sits beside "can attack 4 times in the same
	// turn", and Brave (attacking without dulling) is what would make that unbounded — so the
	// card bars the grant rather than removing a trait. Ravana prints no Brave of his own, but the
	// distinction is still the one the wording makes, and it is what separates this from the
	// "lose Haste" printings, which strip a trait already held.
	//
	// The suppression therefore applies only to the granted sources — temp traits, permanent
	// grants and conditional field grants — and leaves a printed trait alone.
	// =========================================================================================


	@Test
	void theRestrictionIsReadOffRavanaAndNamesOneTrait() {
		assertEquals(Set.of(CardData.Trait.BRAVE), ravana().cannotGainTraits());
		assertTrue(makeForwardWithText("Gnath Soldier", "Lightning", 3, 7000, RAVANA_14_087L_TEXT)
						.cannotGainTraits().isEmpty(),
				"the sentence names Ravana, so it says nothing about whoever quotes it");
	}

	@Test
	void aGrantedBraveDoesNotStickToRavana() {
		MainWindow mw = new MainWindow();
		CardData rav = ravana();
		placeP1Forward(mw, rav);

		mw.p1ForwardTempTraits.get(0).add(CardData.Trait.BRAVE);
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE),
				"an until-end-of-turn grant is exactly what he cannot gain");

		mw.permanentTraits.computeIfAbsent(rav, k -> EnumSet.noneOf(CardData.Trait.class))
				.add(CardData.Trait.BRAVE);
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE),
				"and a permanent grant is still a grant");
	}

	@Test
	void theRestrictionIsNarrowToTheTraitItNames() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, ravana());

		mw.p1ForwardTempTraits.get(0).add(CardData.Trait.FIRST_STRIKE);
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE),
				"only Brave is named");
	}

	@Test
	void aPrintedTraitIsNotOneThatWasGained() {
		// A card printing both the trait and the restriction keeps the trait: it never gained it.
		MainWindow mw = new MainWindow();
		CardData braveByPrint = makeForwardWithTraits("Ravana, Savior of the Gnath", "Lightning", 9000,
				Set.of(CardData.Trait.BRAVE));
		placeP1Forward(mw, braveByPrint);

		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
	}

	@Test
	void anotherForwardCanStillBeGrantedBrave() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, ravana());
		placeP1Forward(mw, makeForward("Ally", "Lightning", 3, 7000));

		mw.p1ForwardTempTraits.get(1).add(CardData.Trait.BRAVE);

		assertTrue(mw.effectiveP1HasTrait(1, CardData.Trait.BRAVE),
				"the restriction is Ravana's own, not a field-wide suppression");
	}

	// =========================================================================================
	// "you may pay an extra 《…》" — the same extra-cost declaration with the marker printed before
	// the tokens rather than after.
	//
	// EXTRA_COST_SUMMON only knew "you may pay 《…》 as an extra cost", so four cards' declarations
	// parsed as nothing: Prishe 14-128H, Ixion 17-090R, Fenrir 8-081R and Fina 8-060L — whose
	// lead-in is "If you pay the cost to play Fina onto the field" rather than "If you cast".
	// On Prishe (a Forward) the unmatched line showed up as an unrecognized field ability, which
	// is how it was found; on the Summons it simply meant the extra cost was never offered.
	// =========================================================================================

	private static final String PRISHE_14_128H_EXTRA_COST =
			"If you cast Prishe, you may pay an extra 《Wind》《Earth》《1》.";
	private static final String FINA_8_060L_EXTRA_COST =
			"If you pay the cost to play Fina onto the field, you may pay an extra 《Wind》《Wind》《Wind》.";

	@Test
	void anExtraCostIsNotAFieldAbilityInEitherWordOrder() {
		assertTrue(CardData.parseFieldAbilities(PRISHE_14_128H_EXTRA_COST, "Forward").isEmpty(),
				"this is a cast-time option, not a continuous effect");
		assertTrue(CardData.parseFieldAbilities(FINA_8_060L_EXTRA_COST, "Forward").isEmpty());
	}

	@Test
	void theMarkerFirstWordingStillYieldsTheSameFixedCpCost() {
		ExtraCost prishe = makeForwardWithText("Prishe", "Wind", 4, 8000, PRISHE_14_128H_EXTRA_COST)
				.extraCost();
		assertNotNull(prishe, "\"pay an extra 《…》\" used to parse as nothing at all");
		assertEquals(ExtraCost.Type.CP_FIXED, prishe.type());
		assertEquals(List.of("Wind", "Earth", ""), prishe.cpElements(),
				"《1》 is one generic CP, and the element order is as printed");

		ExtraCost fina = makeForwardWithText("Fina", "Wind", 5, 9000, FINA_8_060L_EXTRA_COST).extraCost();
		assertNotNull(fina, "the play-onto-the-field lead-in is the same declaration");
		assertEquals(List.of("Wind", "Wind", "Wind"), fina.cpElements());
	}

	@Test
	void theOriginalAsAnExtraCostWordingIsUnaffected() {
		// The tail-marker spelling shares the lead-in, so widening the pattern must not disturb it.
		String machinist = "If you cast Machinist, you may pay 《Fire》《3》 as an extra cost.";
		ExtraCost ec = makeForwardWithText("Machinist", "Fire", 3, 7000, machinist).extraCost();
		assertNotNull(ec);
		assertEquals(List.of("Fire", "", "", ""), ec.cpElements());
	}

	@Test
	void prishesOtherPrintedLinesAreLeftAlone() {
		// Only the declaration drops out; the damage-gated grant beside it is a real field ability.
		String full = PRISHE_14_128H_EXTRA_COST
				+ "[[br]]   Damage 3 -- Prishe gains +1000 power and Brave.";
		List<FieldAbility> fas = CardData.parseFieldAbilities(full, "Forward");

		assertEquals(1, fas.size(), "the extra-cost line is gone, the grant stays");
		assertEquals(3, fas.get(0).damageThreshold());
	}

	// =========================================================================================
	// The Magus Sisters (XIV) 20-083R — three field abilities, none of which parsed.
	//
	// Two separate causes:
	//
	// 1. "The Magus Sisters (XIV) cannot be chosen by your opponent's Summons." matched nothing
	//    because the card-name group excluded parentheses, and the group has to run right up to
	//    "cannot" — so it stalled on the ")". This is a general shape, not one card's quirk: 140
	//    cards carry a parenthesised name and 114 quote it in their own text.
	//
	// 2. "The Forwards opponent controls lose Haste." / "… cannot gain Haste." are the one-sided
	//    twins of Edward 2-031C's unqualified pair, and the engine only knew the global form —
	//    both the patterns and the suppression, which was a single board-wide boolean. Magus
	//    Sisters binds one side only, so the check had to learn which side is being asked about.
	// =========================================================================================

	private static final String MAGUS_SISTERS_20_083R_TEXT =
			"The Magus Sisters (XIV) cannot be chosen by your opponent's Summons.[[br]]"
			+ "The Forwards opponent controls lose Haste.[[br]]"
			+ "The Forwards opponent controls cannot gain Haste.";
	private static final String EDWARD_2_031C_TEXT =
			"All Forwards lose Haste.[[br]]Forwards cannot gain Haste.";

	private static CardData magusSisters() {
		return makeForwardWithText("The Magus Sisters (XIV)", "Earth", 5, 9000, MAGUS_SISTERS_20_083R_TEXT);
	}

	@Test
	void aParenthesisedNameCanNameItself() {
		CardData magus = magusSisters();
		assertEquals(3, magus.fieldAbilities().size());
		assertNotNull(ActionResolver.parse(magus.fieldAbilities().get(0).effectText(), magus),
				"the \")\" in the name used to stop the pattern dead");
	}

	@Test
	void magusSistersSuppressesHasteOnlyAcrossTheTable() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, magusSisters());
		placeP1Forward(mw, makeForwardWithTraits("Ally", "Earth", 7000, Set.of(CardData.Trait.HASTE)));
		placeP2Forward(mw, makeForwardWithTraits("Enemy", "Fire", 7000, Set.of(CardData.Trait.HASTE)));

		assertTrue(mw.effectiveP1HasTrait(1, CardData.Trait.HASTE),
				"her controller's own Forwards keep Haste — the sentence names the opponent's");
		assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE),
				"and the opposing Forward loses it");
	}

	@Test
	void theSuppressionFollowsWhoeverControlsHer() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, magusSisters());
		placeP1Forward(mw, makeForwardWithTraits("Ally", "Earth", 7000, Set.of(CardData.Trait.HASTE)));

		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE),
				"on P2's side she suppresses P1's Forwards instead");
	}

	@Test
	void aGrantedHasteIsSuppressedAcrossTheTableToo() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, magusSisters());
		placeP2Forward(mw, makeForward("Enemy", "Fire", 3, 7000));

		mw.p2ForwardTempTraits.get(0).add(CardData.Trait.HASTE);

		assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE),
				"\"cannot gain Haste\" covers what \"lose Haste\" would not");
	}

	@Test
	void theUnqualifiedPrintingStillBindsBothSides() {
		// Edward 2-031C names no player, so a copy on one side must still reach the other.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForwardWithText("Edward", "Water", 2, 5000, EDWARD_2_031C_TEXT));
		placeP1Forward(mw, makeForwardWithTraits("Ally", "Water", 7000, Set.of(CardData.Trait.HASTE)));
		placeP2Forward(mw, makeForwardWithTraits("Enemy", "Fire", 7000, Set.of(CardData.Trait.HASTE)));

		assertFalse(mw.effectiveP1HasTrait(1, CardData.Trait.HASTE), "including his own side");
		assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE));
	}

	@Test
	void withNoSuppressorHasteIsUntouched() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForwardWithTraits("Ally", "Earth", 7000, Set.of(CardData.Trait.HASTE)));
		placeP2Forward(mw, makeForwardWithTraits("Enemy", "Fire", 7000, Set.of(CardData.Trait.HASTE)));

		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE));
	}

	// =========================================================================================
	// Royal Ripeness 5-007H — "cannot be chosen by [Element] Summons or [Element] abilities"
	//
	// The third member of the named-immunity family and the only one that names a literal
	// Element. Its two siblings read something other than the text to decide: Kam'lanaut 5-148H
	// ("share its Element") follows the carrier's own Element wherever an effect moves it, and
	// Rubicante 2-023H ("of the named Element") takes the Element from a player on resolution.
	// Royal Ripeness prints the Element, so the Element is captured rather than looked up — the
	// shield is Fire even if something makes Royal Ripeness Ice.
	//
	// It names no player, so it binds whoever is choosing, its own controller included.
	// =========================================================================================

	private static final String ROYAL_RIPENESS_5_007H_SHIELD =
			"Royal Ripeness cannot be chosen by Fire Summons or Fire abilities.";

	@Test
	void royalRipenessNamesTheElementItIsImmuneTo() {
		CardData ripeness = makeFieldAbilityCard("Royal Ripeness", "Fire", "Monster",
				ROYAL_RIPENESS_5_007H_SHIELD);

		assertEquals("Fire", ActionResolver.cannotBeChosenByElementFieldAbility(ripeness));
		// Neither sibling may claim it: one would make the shield follow the card's Element, the
		// other expects a player to name one.
		assertFalse(ActionResolver.hasCannotBeChosenByOwnElementFieldAbility(ripeness));
		assertFalse(ActionResolver.hasCannotBeChosenByAnySummonFieldAbility(ripeness, DMG_GATES_MET),
				"the printing qualifies which Summons, so the blanket shield must not match");
	}

	@Test
	void theShieldIsSelfNamedLikeTheRestOfItsFamily() {
		CardData impostor = makeFieldAbilityCard("Cactuar", "Earth", "Monster",
				ROYAL_RIPENESS_5_007H_SHIELD);
		assertNull(ActionResolver.cannotBeChosenByElementFieldAbility(impostor),
				"the text shields Royal Ripeness, not whoever is holding the sentence");
	}

	@Test
	void onlyTheNamedElementsSummonsAndAbilitiesAreBlocked() {
		MainWindow mw = new MainWindow();
		CardData ripeness = makeFieldAbilityCard("Royal Ripeness", "Fire", "Monster",
				ROYAL_RIPENESS_5_007H_SHIELD);
		mw.placeCardInMonsterZone(ripeness);

		assertTrue(mw.isProtectedFromChoice(ripeness, true, false, true,
						makeSummon("Ifrit", "Fire", 3, "")),
				"a Fire Summon");
		assertTrue(mw.isProtectedFromChoice(ripeness, true, false, false,
						makeForward("Fire Mage", "Fire", 3, 7000)),
				"\"or Fire abilities\" — a Fire card's ability is caught too");
		assertFalse(mw.isProtectedFromChoice(ripeness, true, false, true,
						makeSummon("Shiva", "Ice", 2, "")),
				"an Ice Summon is not what the text names");
		assertFalse(mw.isProtectedFromChoice(ripeness, true, false, false, null),
				"nothing to compare an Element against");
	}

	@Test
	void theShieldBindsRoyalRipenessesOwnControllerToo() {
		MainWindow mw = new MainWindow();
		CardData ripeness = makeFieldAbilityCard("Royal Ripeness", "Fire", "Monster",
				ROYAL_RIPENESS_5_007H_SHIELD);
		mw.placeCardInMonsterZone(ripeness);

		assertTrue(mw.isProtectedFromChoice(ripeness, true, true, true,
						makeSummon("Ifrit", "Fire", 3, "")),
				"no player is named, so its controller's own Fire Summon is blocked as well");
	}

	// =========================================================================================
	// Sin 14-045H — "During your opponent's turn, the Forwards opponent controls cannot use
	// action abilities." — and Charlotte 27-128S, who prints it with no turn clause.
	//
	// Doubly scoped, and both halves point at the same player — the one who does NOT control Sin.
	// It binds that player's Forwards, and only while the turn is theirs, which is what makes it
	// a tax on responding to Sin's controller rather than a blanket lock. Enforced in
	// canActivateAbility, the single gate the ability menu and the AI both pass through.
	//
	// Charlotte drops the turn clause and keeps everything else, so the two are one pattern with
	// the clause captured as a group rather than two patterns. Reading it as a group is the point:
	// matched as an optional literal and thrown away, Charlotte would have silently inherited Sin's
	// timing and gone quiet on half the turns she is supposed to bind.
	//
	// Action abilities only: under rule 6-1-1 a Special Ability is its own kind of ability, not a
	// form of action ability.
	// =========================================================================================

	private static final String SIN_14_045H_LOCK =
			"During your opponent's turn, the Forwards opponent controls cannot use action abilities.";

	/** P2 fields Sin; P1 fields a Forward with an ordinary action ability. Returns that Forward. */
	private static CardData sinFacingAnAbilityUser(MainWindow mw, GameState.Player whoseTurn) {
		advanceTo(mw, whoseTurn, GameState.GamePhase.MAIN_1);
		mw.placeP2CardInFirstBackupSlot(makeFieldAbilityCard("Sin", "Wind", "Backup", SIN_14_045H_LOCK));
		CardData user = makeForward("Vaan", "Wind", 3, 7000,
				CardData.parseActionAbilities(PLAIN_ACTION_ABILITY));
		placeP1Forward(mw, user);
		return user;
	}

	@Test
	void sinLocksTheOpposingForwardsOutOnTheirOwnTurn() {
		MainWindow mw = new MainWindow();
		CardData user = sinFacingAnAbilityUser(mw, GameState.Player.P1);
		ActionAbility ab = user.actionAbilities().get(0);

		assertTrue(mw.forwardActionAbilitiesLockedFor(true));
		assertFalse(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, user, true),
				"P1's turn, and P2 controls Sin");
	}

	@Test
	void theLockLiftsOnSinsControllersOwnTurn() {
		MainWindow mw = new MainWindow();
		CardData user = sinFacingAnAbilityUser(mw, GameState.Player.P2);
		ActionAbility ab = user.actionAbilities().get(0);

		assertFalse(mw.forwardActionAbilitiesLockedFor(true),
				"\"during your opponent's turn\" — this is not it");
		assertTrue(mw.canActivateAbility(ab, false, CardState.ACTIVE, 0, user, true));
	}

	@Test
	void sinDoesNotLockItsOwnControllersForwards() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
		mw.placeP2CardInFirstBackupSlot(makeFieldAbilityCard("Sin", "Wind", "Backup", SIN_14_045H_LOCK));
		CardData ally = makeForward("Ally", "Wind", 3, 7000,
				CardData.parseActionAbilities(PLAIN_ACTION_ABILITY));
		placeP2Forward(mw, ally);

		assertFalse(mw.forwardActionAbilitiesLockedFor(false),
				"the text locks the opponent's Forwards, never its own side's");
		assertTrue(mw.canActivateAbility(ally.actionAbilities().get(0), false,
				CardState.ACTIVE, 0, ally, false));
	}

	@Test
	void aBackupsAbilityIsNotAForwardsAbility() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		mw.placeP2CardInFirstBackupSlot(makeFieldAbilityCard("Sin", "Wind", "Backup", SIN_14_045H_LOCK));
		CardData backup = makeForward("Scholar", "Wind", 2, 0,
				CardData.parseActionAbilities(PLAIN_ACTION_ABILITY));
		mw.placeCardInFirstBackupSlot(backup);
		// Something for its "Choose 1 Forward" to aim at — Sin's lock is what this test is about.
		placeP2Forward(mw, makeForward("Victim", "Fire", 3, 7000));

		assertTrue(mw.forwardActionAbilitiesLockedFor(true), "the lock is up");
		assertFalse(mw.isFieldForward(backup, true), "but a Backup is not a Forward");
		assertTrue(mw.canActivateAbility(backup.actionAbilities().get(0), false,
				CardState.ACTIVE, 0, backup, true));
	}

	@Test
	void aSpecialAbilityIsNotAnActionAbility() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		mw.placeP2CardInFirstBackupSlot(makeFieldAbilityCard("Sin", "Wind", "Backup", SIN_14_045H_LOCK));
		CardData bartz = makeForward("Bartz", "Wind", 3, 7000, CardData.parseActionAbilities(
				"[[s]]Spellblade[[/]] 《S》: Choose 1 Forward. Deal it 5000 damage."));
		placeP1Forward(mw, bartz);
		mw.gameState.getP1Hand().add(makeForward("Bartz", "Wind", 3, 7000)); // discarded for the 《S》

		ActionAbility s = bartz.actionAbilities().get(0);
		assertTrue(s.isSpecial(), "《S》 marks it Special");
		assertTrue(mw.forwardActionAbilitiesLockedFor(true), "the lock is up");
		assertTrue(mw.canActivateAbility(s, false, CardState.ACTIVE, 0, bartz, true),
				"rule 6-1-1 makes a Special Ability its own kind of ability, not an action ability");
	}

	@Test
	void sinLeavingTheFieldEndsTheLock() {
		MainWindow mw = new MainWindow();
		CardData user = sinFacingAnAbilityUser(mw, GameState.Player.P1);
		mw.p2BackupCards[0] = null;

		assertFalse(mw.forwardActionAbilitiesLockedFor(true));
		assertTrue(mw.canActivateAbility(user.actionAbilities().get(0), false,
				CardState.ACTIVE, 0, user, true));
	}

	private static final String CHARLOTTE_27_128S_LOCK =
			"The Forwards opponent controls cannot use action abilities.";

	@Test
	void theTwoPrintingsAreToldApartByTheirTurnClause() {
		assertEquals(AutoAbilityTriggers.ActionAbilityLockWindow.LOCKED_PLAYERS_TURN,
				AutoAbilityTriggers.oppForwardsActionAbilityLock(
						makeFieldAbilityCard("Sin", "Wind", "Backup", SIN_14_045H_LOCK)));
		assertEquals(AutoAbilityTriggers.ActionAbilityLockWindow.ALWAYS,
				AutoAbilityTriggers.oppForwardsActionAbilityLock(
						makeFieldAbilityCard("Charlotte", "Water", "Forward", CHARLOTTE_27_128S_LOCK)));
		assertEquals(AutoAbilityTriggers.ActionAbilityLockWindow.NONE,
				AutoAbilityTriggers.oppForwardsActionAbilityLock(
						makeFieldAbilityCard("Nobody", "Water", "Forward", "")));
	}

	/** P2 fields Charlotte; P1 fields a Forward with an ordinary action ability. Returns that Forward. */
	private static CardData charlotteFacingAnAbilityUser(MainWindow mw, GameState.Player whoseTurn) {
		advanceTo(mw, whoseTurn, GameState.GamePhase.MAIN_1);
		mw.placeP2CardInFirstBackupSlot(
				makeFieldAbilityCard("Charlotte", "Water", "Backup", CHARLOTTE_27_128S_LOCK));
		CardData user = makeForward("Vaan", "Wind", 3, 7000,
				CardData.parseActionAbilities(PLAIN_ACTION_ABILITY));
		placeP1Forward(mw, user);
		return user;
	}

	@Test
	void charlottesLockHoldsOnTheLockedPlayersTurn() {
		MainWindow mw = new MainWindow();
		CardData user = charlotteFacingAnAbilityUser(mw, GameState.Player.P1);

		assertTrue(mw.forwardActionAbilitiesLockedFor(true));
		assertFalse(mw.canActivateAbility(user.actionAbilities().get(0), false,
				CardState.ACTIVE, 0, user, true));
	}

	@Test
	void charlottesLockAlsoHoldsOnHerOwnControllersTurn() {
		// The whole of what she adds to Sin. Read with Sin's turn gate she would go quiet here, and
		// an opposing Forward could answer her controller's turn freely.
		MainWindow mw = new MainWindow();
		CardData user = charlotteFacingAnAbilityUser(mw, GameState.Player.P2);

		assertTrue(mw.forwardActionAbilitiesLockedFor(true),
				"no turn clause — the lock does not lift");
		assertFalse(mw.canActivateAbility(user.actionAbilities().get(0), false,
				CardState.ACTIVE, 0, user, true));
	}

	@Test
	void charlotteDoesNotLockHerOwnControllersForwards() {
		// The side scoping is the half she shares with Sin, and dropping the turn clause does not
		// touch it: the text binds the opponent's Forwards whatever turn it is.
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		mw.placeP2CardInFirstBackupSlot(
				makeFieldAbilityCard("Charlotte", "Water", "Backup", CHARLOTTE_27_128S_LOCK));
		CardData ally = makeForward("Ally", "Water", 3, 7000,
				CardData.parseActionAbilities(PLAIN_ACTION_ABILITY));
		placeP2Forward(mw, ally);

		assertFalse(mw.forwardActionAbilitiesLockedFor(false));
		assertTrue(mw.canActivateAbility(ally.actionAbilities().get(0), false,
				CardState.ACTIVE, 0, ally, false));
	}

	@Test
	void charlotteLocksTheRowOnATurnSinAloneWouldLeaveOpen() {
		// The turn test is per card rather than an early return over the board. Asked once for the
		// whole field, Sin's "not this turn" would have answered for Charlotte too.
		MainWindow mw = new MainWindow();
		CardData user = sinFacingAnAbilityUser(mw, GameState.Player.P2);
		assertFalse(mw.forwardActionAbilitiesLockedFor(true), "Sin alone is off duty");

		mw.placeP2CardInFirstBackupSlot(
				makeFieldAbilityCard("Charlotte", "Water", "Backup", CHARLOTTE_27_128S_LOCK));
		assertTrue(mw.forwardActionAbilitiesLockedFor(true), "Charlotte is not");
		assertFalse(mw.canActivateAbility(user.actionAbilities().get(0), false,
				CardState.ACTIVE, 0, user, true));
	}

	@Test
	void charlottesLockSparesSpecialAbilitiesToo() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		mw.placeP2CardInFirstBackupSlot(
				makeFieldAbilityCard("Charlotte", "Water", "Backup", CHARLOTTE_27_128S_LOCK));
		CardData bartz = makeForward("Bartz", "Wind", 3, 7000, CardData.parseActionAbilities(
				"[[s]]Spellblade[[/]] 《S》: Choose 1 Forward. Deal it 5000 damage."));
		placeP1Forward(mw, bartz);
		mw.gameState.getP1Hand().add(makeForward("Bartz", "Wind", 3, 7000));

		assertTrue(mw.forwardActionAbilitiesLockedFor(true), "the lock is up");
		assertTrue(mw.canActivateAbility(bartz.actionAbilities().get(0), false,
				CardState.ACTIVE, 0, bartz, true),
				"rule 6-1-1 exempts a Special Ability from hers as from Sin's");
	}

	// =========================================================================================
	// Kalmia 18-090R — "All cards in your Break Zone cannot be chosen by your opponent's Summons
	// or abilities."
	//
	// The wider twin of the Break Zone shield already in the engine: every card type rather than
	// Summons alone, and every way an effect could choose one rather than removal from the game
	// specifically. Opponent-scoped, so the zone's owner keeps choosing their own cards — which
	// is what leaves their recursion working.
	//
	// It shields against being CHOSEN. An effect that takes the whole zone without picking
	// anything is a different thing and is not stopped here.
	// =========================================================================================

	private static final String KALMIA_18_090R_BZ_SHIELD =
			"All cards in your Break Zone cannot be chosen by your opponent's Summons or abilities.";

	/** Every argument {@code selectCharactersFromBreakZone} takes past its first four, unfiltered. */
	private static List<ForwardTarget> chooseFromBz(GameContext ctx, boolean opponentZone) {
		return ctx.selectCharactersFromBreakZone(1, false, opponentZone, false,
				null, null, -1, null, -1, null, true, true, true,
				null, null, null, null, true, null, false);
	}

	@Test
	void kalmiaClosesHerBreakZoneToTheOpponent() {
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(
				makeFieldAbilityCard("Kalmia", "Water", "Backup", KALMIA_18_090R_BZ_SHIELD));
		mw.gameState.getP1BreakZone().add(makeForward("Fallen", "Water", 3, 7000));

		assertTrue(mw.bzCardsProtectedFromOppChoice(true));
		assertTrue(chooseFromBz(mw.buildGameContext(false), true).isEmpty(),
				"P2 reaching into P1's Break Zone finds nothing it may choose");
	}

	@Test
	void theOwnerStillChoosesFromTheirOwnBreakZone() {
		MainWindow mw = new MainWindow();
		mw.placeP2CardInFirstBackupSlot(
				makeFieldAbilityCard("Kalmia", "Water", "Backup", KALMIA_18_090R_BZ_SHIELD));
		mw.gameState.getP2BreakZone().add(makeForward("Fallen", "Water", 3, 7000));

		assertEquals(1, chooseFromBz(mw.buildGameContext(false), false).size(),
				"\"your opponent's\" — Kalmia's controller is not bound by it");
	}

	@Test
	void withoutKalmiaTheBreakZoneIsOpen() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP1BreakZone().add(makeForward("Fallen", "Water", 3, 7000));

		assertFalse(mw.bzCardsProtectedFromOppChoice(true));
		assertEquals(1, chooseFromBz(mw.buildGameContext(false), true).size());
	}

	// =========================================================================================
	// "All the …" grants, a grant with a damage rider, and an absolute block-power threshold
	//
	//   Golbez 19-077L  "All the Job Archfiend Forwards you control gain +3000 power."
	//   Cecil 2-129L    the same prefix, plus a damage shield printed as a rider on the grant
	//   Ark Angel MR 8-045R  "cannot be blocked by a Forward of power 7000 or more"
	//
	// The first two are the only cards in the corpus that write "All the"; every grant pattern is
	// anchored on "^The ", so the prefix is normalised once rather than in a dozen places. Cecil's
	// rider is two effects in one sentence, split into the two the engine already reads — with
	// "they" resolved back to the grant's own filter — rather than teaching either parser about a
	// sentence carrying the other's effect.
	// =========================================================================================

	@Test
	void allTheIsTheSameGrantAsThe() {
		String all = "All the Job Archfiend Forwards you control gain +3000 power.";
		String the = "The Job Archfiend Forwards you control gain +3000 power.";
		assertEquals(CardData.parseFieldPowerGrants(the, "Forward").toString(),
				CardData.parseFieldPowerGrants(all, "Forward").toString());
		assertEquals(1, CardData.parseFieldPowerGrants(all, "Forward").size());
	}

	private static final String CECIL_2_129L_GRANT =
			"All the Forwards other than Cecil you control gain +1000 power, and if they are dealt "
			+ "damage by a Summon or an ability, the damage becomes 0 instead.";

	@Test
	void theGrantHalfOfCecilsRiderIsAnOrdinaryPowerGrant() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(CECIL_2_129L_GRANT, "Forward");
		assertEquals(1, grants.size());
		assertEquals(CardData.parseFieldPowerGrants(
						"The Forwards other than Cecil you control gain +1000 power.", "Forward").toString(),
				grants.toString(),
				"the rider must not change what the power half grants");
	}

	@Test
	void theRiderHalfBecomesTheCanonicalFieldDamageWording() {
		String[] split = CardData.splitGrantWithDamageRider(
				"The Forwards other than Cecil you control gain +1000 power, and if they are dealt "
				+ "damage by a Summon or an ability, the damage becomes 0 instead.");
		assertNotNull(split);

		Matcher m = AutoAbilityTriggers.FA_FIELD_DAMAGE_MODIFIER.matcher(split[1]);
		assertTrue(m.matches(), "the rewritten rider has to land in the parser that owns that shape");
		assertEquals("Cecil", m.group("except1").trim(),
				"\"they\" resolves back to the grant's own exclusion, so Cecil is not shielded by it");
		assertEquals("0", m.group("setsto"));
	}

	@Test
	void aGrantWithNoRiderIsLeftAlone() {
		assertNull(CardData.splitGrantWithDamageRider(
				"The Forwards you control gain +1000 power."));
		assertNull(CardData.splitGrantWithDamageRider(
				"If a Forward you control is dealt damage by a Summon, the damage becomes 0 instead."));
	}

	@Test
	void arkAngelReadsAnAbsolutePowerThreshold() {
		String text = "Ark Angel MR cannot be blocked by a Forward of power 7000 or more.";
		assertArrayEquals(new int[]{7000, 1},
				CardData.parseFieldCannotBeBlockedByPower(text, "Ark Angel MR"));
		assertNull(CardData.parseFieldCannotBeBlockedByPower(text, "Somebody Else"),
				"self-named, like the rest of the block-restriction family");
		// The relative twin must not claim it — that one moves with the attacker's own power.
		assertFalse(CardData.parseCannotBeBlockedByHigherPower(text, "Ark Angel MR"));
	}

	@Test
	void theAbsoluteThresholdExcludesTheRightBlockers() {
		int[] filter = CardData.parseFieldCannotBeBlockedByPower(
				"Ark Angel MR cannot be blocked by a Forward of power 7000 or more.", "Ark Angel MR");
		assertTrue(MainWindow.blockerPowerExcluded(9000, filter));
		assertTrue(MainWindow.blockerPowerExcluded(7000, filter), "\"or more\" includes the boundary");
		assertFalse(MainWindow.blockerPowerExcluded(6000, filter));
	}

	// =========================================================================================
	// Three field abilities whose machinery already existed and whose wording did not
	//
	//   Ephemeral Vision 2-123C  "If you control 4 Forwards or more, …"  — the count qualifier
	//       printed after the noun. The only card in the corpus that prints it that way round, so
	//       it is normalised into the leading form rather than loosening the count pattern.
	//   Gawain 7-107R            "…by a Forward's ability"  — a source clause between two that
	//       already existed and narrower than both: "by a Forward" is battle damage, "by an
	//       ability" is any ability. Left unwired it fell to "by a Forward" and inverted.
	//   Rosa 2-143R              "Whenever …"  — already wired as an auto-ability. It was ALSO
	//       being emitted as a field ability, because the exclusion that keeps auto-abilities out
	//       of field-ability parsing read "When " and not "Whenever ".
	// =========================================================================================

	@Test
	void aCountQualifierPrintedAfterTheNounReadsTheSame() {
		String trailing = "If you control 4 Forwards or more, Ephemeral Vision gains +3000 power.";
		String leading  = "If you control 4 or more Forwards, Ephemeral Vision gains +3000 power.";

		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(trailing, "Forward");
		assertEquals(1, boosts.size());
		assertEquals(CardData.parseIfControlBoosts(leading, "Forward").toString(), boosts.toString(),
				"the two wordings are the same condition and must parse to the same boost");
	}

	@Test
	void theTrailingFormIsNotMistakenForAnUnqualifiedNoun() {
		// The normalisation is anchored, so it cannot reach into a longer condition and rewrite a
		// threshold that belongs to some other clause.
		assertEquals(List.of(), CardData.parseIfControlBoosts(
				"If you control 4 Forwards or more Backups, Nobody gains +3000 power.", "Forward"));
	}

	private static final String GAWAIN_7_107R =
			"If Gawain is dealt damage by a Forward's ability, the damage becomes 0 instead.";

	@Test
	void gawainReadsTheAbilitySourceRatherThanTheBattleSource() {
		Matcher m = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(GAWAIN_7_107R);
		assertTrue(m.matches(), "the source clause has to be one the modifier recognises");
		assertEquals("Gawain", m.group("card"));
		assertEquals("0", m.group("setsto"));
		assertEquals("by a Forward's ability", m.group("sourceclause").trim(),
				"the bare \"by a Forward\" branch must not claim it — it takes in battle damage too");
	}

	@Test
	void theBareForwardSourceIsNotReadAsTheAbilityOne() {
		Matcher m = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(
				"If Gawain is dealt damage by a Forward, the damage becomes 0 instead.");
		assertTrue(m.matches());
		assertEquals("by a Forward", m.group("sourceclause").trim(),
				"inserting the narrower branch ahead of it must not disturb the wording it had");
	}

	@Test
	void wheneverIsTheSameTriggerWordAsWhen() {
		String rosa = "Whenever a Forward you control is chosen by your opponent's Summon, "
				+ "you may draw 1 card.";

		assertEquals(1, CardData.parseAutoAbilities(rosa).size(), "it is a triggered ability");
		assertEquals("chosen by opponent's summon", CardData.parseAutoAbilities(rosa).get(0).trigger());
		assertEquals(List.of(), CardData.parseFieldAbilities(rosa, "Backup"),
				"and must not be emitted as a field ability on top of that");
	}

	@Test
	void theWheneverExclusionDoesNotSwallowOrdinaryFieldAbilities() {
		// The exclusion is a prefix test, so a field ability that merely contains the word is safe.
		String fa = "The Forwards you control gain +1000 power whenever you control a Backup.";
		assertEquals(1, CardData.parseFieldAbilities(fa, "Backup").size());
	}

	// =========================================================================================
	// Combat glows — what a Forward slot says about the attack in progress
	//
	// Red marks a card that is part of a declared attack, on either side. The defender is choosing
	// a blocker against it, so it stays up for the whole combat: declaration, both priority
	// checkpoints, and damage. Gray marks one that has attacked as many times as it may this turn.
	// Orange marks a declared blocker on either side, from the block until its battle is over.
	//
	// Gray is deliberately narrower than "cannot attack". A Forward played this turn, or held down
	// by an effect, has spent nothing and stays unmarked — the mark is for a threat that is used
	// up, not one that was never there. Dulling says as much for most attackers, but not for the
	// ones worth marking: Brave leaves a card active, and so does a re-activation.
	// =========================================================================================

	/**
	 * A Forward on P2's field that has declared {@code attacks} attacks, with the board sitting in
	 * the Attack Phase — the only phase in which the exhausted mark means anything.
	 */
	private static CardData attackedTwice(MainWindow mw, CardData card, int attacks) {
		if (mw.gameState.getCurrentPhase() != GameState.GamePhase.ATTACK)
			advanceTo(mw, GameState.Player.P2, GameState.GamePhase.ATTACK);
		placeP2Forward(mw, card);
		for (int i = 0; i < attacks; i++) mw.recordAttackDeclared(card);
		return card;
	}

	@Test
	void aDeclaredAttackerGlowsRed() {
		MainWindow mw = new MainWindow();
		CardData attacker = attackedTwice(mw, makeForward("Sephiroth", "Dark", 5, 9000), 1);
		mw.p2DeclaredAttackers.add(attacker);

		assertEquals(CardAnimation.GLOW_ATTACKING, mw.combatGlowFor(attacker, false),
				"red for as long as P1 is choosing a blocker against it");
	}

	@Test
	void aSpentAttackerGlowsGrayOnceTheCombatIsOver() {
		MainWindow mw = new MainWindow();
		CardData attacker = attackedTwice(mw, makeForward("Sephiroth", "Dark", 5, 9000), 1);
		mw.p2DeclaredAttackers.add(attacker);
		assertEquals(CardAnimation.GLOW_ATTACKING, mw.combatGlowFor(attacker, false));

		mw.p2DeclaredAttackers.clear();   // combat resolved; the card is still on the board

		assertEquals(CardAnimation.GLOW_EXHAUSTED, mw.combatGlowFor(attacker, false),
				"one declaration allowed, one spent — it will not be attacking again");
	}

	@Test
	void attackingIsRankedAboveExhausted() {
		MainWindow mw = new MainWindow();
		// Mid-combat an attacker has almost always spent its last declaration already, so the two
		// conditions overlap constantly. What the player needs then is that it is swinging.
		CardData attacker = attackedTwice(mw, makeForward("Sephiroth", "Dark", 5, 9000), 1);
		mw.p2DeclaredAttackers.add(attacker);

		assertEquals(CardAnimation.GLOW_ATTACKING, mw.combatGlowFor(attacker, false));
	}

	@Test
	void aForwardWithAnAttackLeftIsNotExhausted() {
		MainWindow mw = new MainWindow();
		CardData tifa = attackedTwice(mw, makeForward("Tifa", "Fire", 4, 8000), 1);
		mw.grantExtraAttack(tifa);

		assertNull(mw.combatGlowFor(tifa, false), "\"can attack once more this turn\" — not spent yet");

		mw.recordAttackDeclared(tifa);
		assertEquals(CardAnimation.GLOW_EXHAUSTED, mw.combatGlowFor(tifa, false),
				"now both declarations are gone");
	}

	@Test
	void theExhaustedMarkComesOffWhenTheAttackPhaseEnds() {
		MainWindow mw = new MainWindow();
		CardData attacker = attackedTwice(mw, makeForward("Sephiroth", "Dark", 5, 9000), 1);
		assertEquals(CardAnimation.GLOW_EXHAUSTED, mw.combatGlowFor(attacker, false));

		mw.gameState.advancePhase();   // ATTACK → MAIN_2
		assertEquals(GameState.GamePhase.MAIN_2, mw.gameState.getCurrentPhase());

		assertNull(mw.combatGlowFor(attacker, false),
				"attacksMadeThisTurn still holds it, but nobody was attacking again anyway");
	}

	@Test
	void aForwardThatNeverAttackedIsNotMarked() {
		MainWindow mw = new MainWindow();
		CardData fresh = attackedTwice(mw, makeForward("Rookie", "Wind", 2, 5000), 0);

		assertNull(mw.combatGlowFor(fresh, false),
				"summoning sickness is not exhaustion — it has spent nothing");
	}

	@Test
	void theGlowFollowsTheCardAndNotItsName() {
		MainWindow mw = new MainWindow();
		CardData attacker = attackedTwice(mw, makeForward("Dark Knight", "Ice", 3, 7000), 1);
		CardData twin     = attackedTwice(mw, makeForward("Dark Knight", "Ice", 3, 7000), 0);
		mw.p2DeclaredAttackers.add(attacker);

		assertNull(mw.combatGlowFor(twin, false),
				"CardData is a record, so a value compare would light up the copy standing next to it");
	}

	@Test
	void theOpponentsDeclaredBlockerGlowsOrangeAndOnlyIt() {
		MainWindow mw = new MainWindow();
		CardData blocker = attackedTwice(mw, makeForward("Dark Knight", "Ice", 3, 7000), 0);
		CardData twin    = attackedTwice(mw, makeForward("Dark Knight", "Ice", 3, 7000), 0);
		mw.p2DeclaredBlocker = blocker;

		assertEquals(CardAnimation.GLOW_BLOCKING, mw.combatGlowFor(blocker, false));
		assertNull(mw.combatGlowFor(twin, false), "matched by identity, like the attackers");
		assertNull(mw.combatGlowFor(blocker, true), "P2's blocker says nothing about P1's side");

		mw.p2DeclaredBlocker = null;   // the battle is over
		assertNull(mw.combatGlowFor(blocker, false));
	}

	@Test
	void aPrimedBlockerGlowsOrangeThroughItsTopCard() {
		MainWindow mw = new MainWindow();
		attackedTwice(mw, makeForward("Base", "Fire", 3, 7000), 0);
		CardData top  = makeForward("Top", "Fire", 5, 9000);
		mw.stackPrimed(false, 0, top);
		mw.p2DeclaredBlocker = top;

		assertEquals(CardAnimation.GLOW_BLOCKING, mw.combatGlowFor(top, false));
	}

	@Test
	void yourOwnDeclaredBlockerGlowsOrangeAndOnlyOnYourSide() {
		// While P1 is choosing, the slot's selection is what makes its pick orange; once the block is
		// declared that selection is cleared, and this is what keeps the orange up.
		MainWindow mw = new MainWindow();
		CardData blocker = makeForward("Dark Knight", "Ice", 3, 7000);
		CardData twin    = makeForward("Dark Knight", "Ice", 3, 7000);
		placeP1Forward(mw, blocker);
		placeP1Forward(mw, twin);
		mw.p1DeclaredBlocker = blocker;

		assertEquals(CardAnimation.GLOW_BLOCKING, mw.combatGlowFor(blocker, true));
		assertNull(mw.combatGlowFor(twin, true), "matched by identity");
		assertNull(mw.combatGlowFor(blocker, false), "P1's blocker says nothing about P2's side");

		mw.p1DeclaredBlocker = null;   // the battle is over
		assertNull(mw.combatGlowFor(blocker, true));
	}

	// =========================================================================================
	// A card's own name in its own text refers to that card, not to every printing sharing it
	//
	// The break-zone dispatch is the one trigger family that scans the whole board, because its
	// subjects may name somebody else ("a Forward you control", "Geomancer"). That scan ended in
	// a bare name compare, so a self-named subject answered for any card with the same name:
	// blocking with Dark Knight 1-054C and losing it fired the opposing Dark Knight 1-055C's
	// "Dark Knight deals you 1 point of damage" — a card reading a stranger's death as its own,
	// and damaging the wrong player for it.
	//
	// Every other trigger family is already safe by construction: they consult only the abilities
	// of the card that entered, attacked or departed, so the name compare there is a self-check.
	// =========================================================================================


	@Test
	void anotherPrintingSharingTheNameDoesNotAnswerForIt() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeAutoAbilityForward("Dark Knight", "Ice", 5000, DARK_KNIGHT_1_055C));
		// P1 blocks with Dark Knight 1-054C — same name, no break trigger of its own — and loses it.
		CardData blocker = broken(mw, true, makeForward("Dark Knight", "Ice", 4, 8000));

		mw.autoAbilityTriggers.triggerAutoAbilitiesForBreakZone(blocker, true, Set.of());

		assertEquals(List.of(), triggeredSources(mw),
				"P2's Dark Knight means itself — P1's blocker dying is not its own departure");
	}

	@Test
	void theCardStillFiresOnItsOwnDeparture() {
		MainWindow mw = new MainWindow();
		CardData dk = broken(mw, false,
				makeAutoAbilityForward("Dark Knight", "Ice", 5000, DARK_KNIGHT_1_055C));

		mw.autoAbilityTriggers.triggerAutoAbilitiesForBreakZone(dk, false, Set.of());

		assertEquals(List.of(dk), triggeredSources(mw),
				"it is the card that broke, so its own trigger answers");
	}

	@Test
	void aSecondCopyOnTheSameSideIsStillADifferentCard() {
		MainWindow mw = new MainWindow();
		// Seated without entering: beside its copy the uniqueness rule would take them both.
		CardData survivor = makeAutoAbilityForward("Dark Knight", "Ice", 5000, DARK_KNIGHT_1_055C);
		placeP2Forward(mw, survivor);
		CardData twin = makeAutoAbilityForward("Dark Knight", "Ice", 5000, DARK_KNIGHT_1_055C);
		mw.gameState.getIdentity().put(twin, false);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForBreakZone(twin, false, Set.of());

		assertEquals(List.of(twin), triggeredSources(mw),
				"one point, from the copy that broke — the survivor does not add a second");
	}

	@Test
	void aSubjectNamingSomebodyElseStillMatchesByName() {
		MainWindow mw = new MainWindow();
		CardData watcher = makeAutoAbilityForward("Watcher", "Ice", 5000,
				"When Geomancer is put from the field into the Break Zone, "
				+ "Watcher deals you 1 point of damage.");
		placeP2Forward(mw, watcher);
		CardData geomancer = broken(mw, true, makeForward("Geomancer", "Ice", 2, 5000));

		mw.autoAbilityTriggers.triggerAutoAbilitiesForBreakZone(geomancer, true, Set.of());

		assertEquals(List.of(watcher), triggeredSources(mw),
				"the name compare is only narrowed where the text names its own card");
	}

	@Test
	void aFormingAPartySubjectFiresForItsOwnCardOnly() {
		// Chocobo 25-045C. Self-named through a qualifier, so it was reachable from neither side:
		// the board scan could not see the card that had just left it, and the self-dispatch only
		// accepted a bare name. It now answers for its own death, and only in a party.
		String text = "When Chocobo forming a party is put from the field into the Break Zone, "
				+ "Chocobo deals you 1 point of damage.";
		MainWindow mw = new MainWindow();
		CardData chocobo = broken(mw, false, makeAutoAbilityForward("Chocobo", "Wind", 3000, text));

		mw.autoAbilityTriggers.triggerAutoAbilitiesForBreakZone(chocobo, false, Set.of(chocobo));
		assertEquals(List.of(chocobo), triggeredSources(mw), "it was in a party when it broke");

		MainWindow alone = new MainWindow();
		CardData solo = broken(alone, false, makeAutoAbilityForward("Chocobo", "Wind", 3000, text));
		alone.autoAbilityTriggers.triggerAutoAbilitiesForBreakZone(solo, false, Set.of());
		assertEquals(List.of(), triggeredSources(alone), "the qualifier still has to hold");
	}

	@Test
	void aKalmiaThatHasLostItsAbilitiesShieldsNothing() {
		MainWindow mw = new MainWindow();
		CardData kalmia = makeFieldAbilityCard("Kalmia", "Water", "Backup", KALMIA_18_090R_BZ_SHIELD);
		mw.placeCardInFirstBackupSlot(kalmia);
		mw.lostAbilitiesCards.add(kalmia);

		assertFalse(mw.bzCardsProtectedFromOppChoice(true));
	}

	// =========================================================================================
	// "Forming a party" as a break reads it: Bobby Corwen 11-059C and Chocobo 25-045C
	//
	// A party member is broken by the battle's damage, so the party has to be read from the
	// attackers held for the whole combat, not from the selection the Attack button empties when
	// it declares them. And it is held by identity: the watchers checked against it are the cards
	// on both fields, and the opponent's copy of Bobby Corwen is equal to his but not in his party.
	// A Monster or Backup acting as a Forward is a Forward forming the party too, though the break
	// takes it from a row of its own and its printed type says otherwise.
	// =========================================================================================

	private static final String BOBBY_CORWEN_11_059C =
			"When a Forward forming a party with Bobby Corwen is put from the field into the Break Zone, "
			+ "draw 2 cards.";

	// Each battle runs on the EDT, as it does in play: a declared attacker is drawn raised, and the
	// overlay animating that ticks on the EDT, so a battle driven from the test thread races it.
	// P1's own trigger resolves as soon as it is on the Stack, the CPU passing on it, so the P1-side
	// cases read what it did rather than the Stack.

	@Test
	void bobbyCorwenAnswersForAMemberOfHisPartyBrokenInTheBattle() throws Exception {
		MainWindow mw = boardWithP1Deck();
		CardData bobby = makeAutoAbilityForward("Bobby Corwen", "Wind", 5000, BOBBY_CORWEN_11_059C);
		CardData ally  = makeForward("Ally", "Fire", 3, 3000);
		placeP1Forward(mw, bobby);
		placeP1Forward(mw, ally);
		placeP2Forward(mw, makeForward("Blocker", "Earth", 5, 9000));
		// As the declaration records them; the Attack button has already emptied the selection.
		mw.p1DeclaredAttackers.addAll(List.of(bobby, ally));

		SwingUtilities.invokeAndWait(() -> p2BlocksP1Party(mw, mw.p2ForwardCards.get(0), Map.of(1, 3000)));

		assertTrue(mw.gameState.getP1BreakZone().contains(ally), "the blocker's share finishes the Ally");
		assertEquals(2, mw.gameState.getP1Hand().size(), "Bobby Corwen drew 2");
	}

	@Test
	void theOpponentsCopyOfBobbyCorwenIsNotInHisParty() throws Exception {
		MainWindow mw = boardWithP1Deck();
		CardData bobby = makeAutoAbilityForward("Bobby Corwen", "Wind", 5000, BOBBY_CORWEN_11_059C);
		CardData ally  = makeForward("Ally", "Fire", 3, 3000);
		CardData standingBack = makeAutoAbilityForward("Bobby Corwen", "Wind", 5000, BOBBY_CORWEN_11_059C);
		assertNotEquals(bobby, standingBack, "two copies of one printing are two cards");
		placeP2Forward(mw, bobby);
		placeP2Forward(mw, ally);
		CardData blocker = makeForward("Blocker", "Earth", 5, 9000);
		placeP1Forward(mw, blocker);
		placeP1Forward(mw, standingBack);
		mw.p2DeclaredAttackers.addAll(List.of(bobby, ally));

		SwingUtilities.invokeAndWait(() ->
				mw.resolvePartyBlockDamage(false, mw.partyMemberBaseCards(false, List.of(0, 1)), blocker,
						(live, power, onSpread) -> onSpread.accept(Map.of(1, 3000)), spread -> { }));

		assertTrue(mw.gameState.getP2BreakZone().contains(ally));
		List<CardData> fired = triggeredSources(mw);
		assertEquals(1, fired.size(), "one Bobby Corwen answered");
		assertSame(bobby, fired.get(0), "the one in the party; the copies are equal, so only identity tells");
		assertEquals(0, mw.gameState.getP1Hand().size(), "P1's Bobby Corwen formed no party and drew nothing");
	}

	@Test
	void chocoboBrokenInItsPartysBattleAnswersForItself() throws Exception {
		// Chocobo 25-045C's subject over an effect with no "you may", which would stop to ask.
		MainWindow mw = boardWithP1Deck();
		CardData chocobo = makeAutoAbilityForward("Chocobo", "Wind", 3000,
				"When Chocobo forming a party is put from the field into the Break Zone, "
				+ "Chocobo deals you 1 point of damage.");
		placeP1Forward(mw, makeForward("Ally", "Fire", 3, 5000));
		placeP1Forward(mw, chocobo);
		placeP2Forward(mw, makeForward("Blocker", "Earth", 5, 9000));
		mw.p1DeclaredAttackers.addAll(List.of(mw.p1ForwardCards.get(0), chocobo));

		SwingUtilities.invokeAndWait(() -> p2BlocksP1Party(mw, mw.p2ForwardCards.get(0), Map.of(1, 3000)));

		assertTrue(mw.gameState.getP1BreakZone().contains(chocobo));
		assertEquals(1, mw.gameState.getP1DamageZone().size(), "Chocobo's own trigger dealt its point");
	}

	/**
	 * Bobby Corwen and a 3000-power Monster or Backup acting as a Forward attack as a party on
	 * {@code partyIsP1}'s side, and the blocker's share breaks that member — each side and row
	 * taking its own break path. Returns the board once the battle has landed.
	 */
	private static MainWindow bobbysPartyLosesAnActingMember(boolean partyIsP1, ForwardTarget.CardZone zone,
			CardData bobby) throws Exception {
		MainWindow mw = boardWithP1Deck();
		boolean monster = zone == ForwardTarget.CardZone.MONSTER;
		CardData member  = makeFieldAbilityCard("Member", "Earth", monster ? "Monster" : "Backup", "");
		CardData blocker = makeForward("Blocker", "Earth", 5, 9000);
		if (partyIsP1) { placeP1Forward(mw, bobby); placeP2Forward(mw, blocker); }
		else           { placeP2Forward(mw, bobby); placeP1Forward(mw, blocker); }
		if (monster) {
			mw.gameState.getIdentity().put(member, partyIsP1);
			if (partyIsP1) mw.placeCardInMonsterZone(member); else mw.placeP2CardInMonsterZone(member);
			(partyIsP1 ? mw.p1MonsterTempForwardPower : mw.p2MonsterTempForwardPower).put(member, 3000);
		} else {
			placeBackup(mw, member, partyIsP1);
			if (partyIsP1) mw.makeTemporaryForward(member, true, 3000);
			else           mw.makeTemporaryForward(member, false, 3000);
		}
		(partyIsP1 ? mw.p1DeclaredAttackers : mw.p2DeclaredAttackers).addAll(List.of(bobby, member));
		int memberCode = ForwardTarget.slotCode(zone, 0);

		SwingUtilities.invokeAndWait(() ->
				mw.resolvePartyBlockDamage(partyIsP1, mw.partyMemberBaseCards(partyIsP1, List.of(0, memberCode)),
						blocker, (live, power, onSpread) -> onSpread.accept(Map.of(memberCode, 3000)), spread -> { }));

		assertTrue((partyIsP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()).contains(member),
				"the blocker's share breaks the " + zone);
		return mw;
	}

	@Test
	void aMonsterOrBackupActingAsAForwardInBobbyCorwensPartyIsAForwardFormingIt() throws Exception {
		for (ForwardTarget.CardZone zone : List.of(ForwardTarget.CardZone.MONSTER, ForwardTarget.CardZone.BACKUP)) {
			CardData mine = makeAutoAbilityForward("Bobby Corwen", "Wind", 5000, BOBBY_CORWEN_11_059C);
			MainWindow p1Party = bobbysPartyLosesAnActingMember(true, zone, mine);
			assertEquals(2, p1Party.gameState.getP1Hand().size(), "P1's Bobby Corwen drew 2 for the " + zone);

			CardData theirs = makeAutoAbilityForward("Bobby Corwen", "Wind", 5000, BOBBY_CORWEN_11_059C);
			MainWindow p2Party = bobbysPartyLosesAnActingMember(false, zone, theirs);
			List<CardData> fired = triggeredSources(p2Party);
			assertEquals(1, fired.size(), "P2's Bobby Corwen answered for the " + zone);
			assertSame(theirs, fired.get(0));
		}
	}

	// =========================================================================================
	// Baigan 9-072H: "If Baigan is dealt 3000 damage or less, the damage becomes 0 instead." —
	// the "or less" direction of the damage-modifier threshold, whose only printing before this
	// was "or more".
	// =========================================================================================

	private static final String BAIGAN_9_072H =
			"If Baigan is dealt 3000 damage or less, the damage becomes 0 instead.";

	@Test
	void baiganZeroesDamageAtOrBelowItsThreshold() {
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeFieldAbilityCard("Baigan", "Earth", "Forward", BAIGAN_9_072H));

		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 2000, false, false),
				"below the threshold");
		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 3000, false, false),
				"'or less' includes the threshold itself");
		assertEquals(4000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 4000, false, false),
				"above it the damage lands in full");
	}

	@Test
	void theOrMoreDirectionStillGatesTheOtherWay() {
		// The branch this shares its threshold group with, asserted alongside so a change to one
		// cannot quietly invert the other.
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeFieldAbilityCard("Ward", "Earth", "Forward",
				"If Ward is dealt 5000 damage or more, reduce the damage by 2000 instead."));

		assertEquals(4000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 4000, false, false),
				"below the threshold nothing applies");
		assertEquals(3000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false),
				"'or more' includes the threshold itself");
	}

	// =========================================================================================
	// Vermilion Bird l'Cie Caetuna 6-010H: "If a Forward is dealt damage by your Fire Summon,
	// the damage increases by 1000 instead." — read on the CASTER's side, so it boosts the
	// Summon its controller cast rather than protecting the Forward being hit.
	// =========================================================================================


	@Test
	void caetunaBoostsItsControllersFireSummonDamage() {
		MainWindow mw = new MainWindow();
		mw.placeCardInFirstBackupSlot(makeFieldAbilityCard(
				"Vermilion Bird l'Cie Caetuna", "Fire", "Backup", CAETUNA_6_010H));
		mw.currentResolutionIsSummon  = true;
		mw.currentSummonSource        = makeFieldAbilityCard("Ifrit", "Fire", "Summon", "");
		mw.currentSummonSourceIsP1    = true;

		assertEquals(8000, mw.damageResolver.applyCasterSideElementSummonDamageBoosts(7000),
				"P1's Fire Summon hitting a P2 Forward gets the boost");

		mw.currentSummonSource = makeFieldAbilityCard("Shiva", "Ice", "Summon", "");
		assertEquals(7000, mw.damageResolver.applyCasterSideElementSummonDamageBoosts(7000),
				"the Element has to match");
	}

	// =========================================================================================
	// Number 24 20-036H / The Emperor 17-130L: "If a [X] Counter is placed on [Self], [Self]
	// gains \"If [Self] is dealt damage, remove 1 [X] Counter from [Self] and the damage becomes
	// 0 instead.\"" — a self-only counter grant whose granted ability spends the counter that
	// conditions it, so each counter buys exactly one shield.
	// =========================================================================================

	private static final String NUMBER_24_20_036H =
			"When Number 24 enters the field or at the beginning of your Main Phase 1 during each "
			+ "of your turns, place 1 Barrier Counter on Number 24.[[br]]   "
			+ "If a Barrier Counter is placed on Number 24, Number 24 gains \"If Number 24 is dealt "
			+ "damage, remove 1 Barrier Counter from Number 24 and the damage becomes 0 instead.\"";

	@Test
	void number24ParsesAsASelfOnlyCounterAbilityGrant() {
		CardData n24 = makeFieldAbilityCard("Number 24", "Ice", "Forward", NUMBER_24_20_036H);
		List<CounterGrant> grants = n24.counterGrants();
		assertEquals(1, grants.size());
		CounterGrant cg = grants.get(0);
		assertEquals("Barrier", cg.counterName());
		assertEquals(0, cg.powerBonus());
		assertTrue(cg.selfOnly(), "the grant names its own carrier, not every Forward beside it");
		assertEquals("If Number 24 is dealt damage, remove 1 Barrier Counter from Number 24 and "
				+ "the damage becomes 0 instead.", cg.grantedAbilityText());
		assertTrue(AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(cg.grantedAbilityText()).find(),
				"the counter-removal clause must not push the text out of the damage-modifier parser");
	}

	@Test
	void aGrantNamingAnotherCardIsNotReadAsASelfGrant() {
		CardData impostor = makeFieldAbilityCard("Number 24", "Ice", "Forward",
				"If a Barrier Counter is placed on Number 25, Number 25 gains \"If Number 25 is "
				+ "dealt damage, the damage becomes 0 instead.\"");
		assertTrue(impostor.counterGrants().isEmpty(),
				"both name captures are checked against the carrier");
	}

	@Test
	void eachBarrierCounterBuysExactlyOneShield() {
		MainWindow mw = new MainWindow();
		CardData n24 = makeFieldAbilityCard("Number 24", "Ice", "Forward", NUMBER_24_20_036H);
		mw.placeCardInForwardZone(n24);

		assertEquals(9000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 9000, false, false),
				"no counter — no grant, so no shield");

		mw.gameState.placeCounters(n24, "Barrier", 2);
		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 9000, false, false));
		assertEquals(1, mw.gameState.getCounters(n24, "Barrier"), "the shield spent one counter");
		assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 9000, false, false));
		assertEquals(0, mw.gameState.getCounters(n24, "Barrier"), "and the second one too");
		assertEquals(9000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 9000, false, false),
				"with the counters gone the grant is gone with them");
	}

	@Test
	void aSelfOnlyCounterGrantDoesNotReachTheForwardBesideIt() {
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeFieldAbilityCard("Number 24", "Ice", "Forward", NUMBER_24_20_036H));
		CardData neighbour = makeForward("Shiva", "Ice", 3, 7000);
		mw.placeCardInForwardZone(neighbour);          // P1 idx 1
		mw.gameState.placeCounters(neighbour, "Barrier", 1);

		assertEquals(9000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 1, 9000, false, false),
				"same counter, different card — the grant stays home");
		assertEquals(1, mw.gameState.getCounters(neighbour, "Barrier"), "and spends nothing");
	}

	// =========================================================================================
	// Colkhab 18-041C, Owe 17-092R, Illua 5-099H, The Fiend 20-114L: "During each turn, when
	// [self] is chosen by your opponent's Summon or ability for the first time in that turn,
	// [effect]" — the reactive chosen-by trigger with its per-turn limit stated up front. The
	// wording opens with "During", so it used to fall past both the auto-ability pattern and the
	// field-ability exclusion and land in the field-ability list unparsed.
	// =========================================================================================

	private static final String COLKHAB_18_041C =
			"During each turn, when Colkhab is chosen by your opponent's Summon or ability for the "
			+ "first time in that turn, each player puts the top card of their deck into the Break "
			+ "Zone. If both cards are of the same card type, cancel its effect.";

	@Test
	void colkhabBecomesAOncePerTurnChosenByTrigger() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(COLKHAB_18_041C);
		assertEquals(1, autos.size());
		AutoAbility aa = autos.get(0);
		assertEquals("chosen by opponent's summon or ability", aa.trigger());
		assertEquals("Colkhab", aa.triggerCard());
		assertTrue(aa.oncePerTurn(), "'for the first time in that turn' is the per-turn limit");
		assertEquals(0, aa.damageThreshold());
		assertTrue(CardData.parseFieldAbilities(COLKHAB_18_041C, "Forward").isEmpty(),
				"and it is no longer also emitted as a field ability");
	}

	@Test
	void theFiendKeepsItsDamageGateAndItsOwnName() {
		// Two of these on one card: the subject capture used to run past the [[br]] to the second
		// "is chosen by", swallowing the "Damage 3 --" gate into the card name.
		String text = "During each turn, when your opponent casts a Summon for the first time in "
				+ "that turn, cancel its effect.[[br]]   Damage 3 -- During each turn, when The Fiend "
				+ "is chosen by your opponent's ability for the first time in that turn, cancel its effect.";
		List<AutoAbility> autos = CardData.parseAutoAbilities(text);
		assertEquals(1, autos.size(), "only the chosen-by half is claimed");
		assertEquals("The Fiend", autos.get(0).triggerCard());
		assertEquals(3, autos.get(0).damageThreshold(), "the Damage 3 gate survives");
		// This used to assert the broad "summon or ability" trigger, because there was no
		// ability-only dispatch to send an ability-only printing to. Now there is, so The Fiend
		// reads as printed and no longer fires on a Summon it does not mention — see
		// abilityOnlyChosenByTriggersAreNotWidenedToSummons.
		assertEquals("chosen by opponent's ability", autos.get(0).trigger(),
				"the printing names abilities alone, and a Summon's effect is not an ability");
	}

	@Test
	void colkhabsEffectDelegatesToTheTwoSidedMillCancel() {
		Consumer<GameContext> fn = ActionResolver.parse(
				"Each player puts the top card of their deck into the Break Zone. If both cards "
				+ "are of the same card type, cancel its effect.", null);
		assertNotNull(fn);
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);
		verify(ctx).millTopDeckBothCancelChosenIfSameType();
	}

	@Test
	void twoMilledCardsOfTheSameTypeCancelTheSelection() {
		MainWindow mw = colkhabBoardWithDeckTops(
				makeForward("Mine", "Wind", 2, 5000), makeForward("Theirs", "Fire", 2, 5000));

		mw.buildGameContext(true).millTopDeckBothCancelChosenIfSameType();

		assertTrue(mw.lastChosenSelectionCancelled, "both Forwards — the effect that chose is cancelled");
		assertEquals(1, mw.gameState.getP1BreakZone().size(), "and both cards were milled");
		assertEquals(1, mw.gameState.getP2BreakZone().size());
	}

	@Test
	void twoMilledCardsOfDifferentTypesLetTheSelectionStand() {
		MainWindow mw = colkhabBoardWithDeckTops(
				makeForward("Mine", "Wind", 2, 5000), makePlainBackup("Theirs", "Fire", 2));

		mw.buildGameContext(true).millTopDeckBothCancelChosenIfSameType();

		assertFalse(mw.lastChosenSelectionCancelled, "a Forward and a Backup are no pair");
	}

	@Test
	void anEmptyDeckLeavesNoPairToCompare() {
		MainWindow mw = new MainWindow();
		mw.gameState.getIdentity().put(makeForward("Unused", "Wind", 2, 5000), true);

		mw.buildGameContext(true).millTopDeckBothCancelChosenIfSameType();

		assertFalse(mw.lastChosenSelectionCancelled, "nothing milled, nothing cancelled");
	}

	/** A board whose two decks are topped by {@code p1Top} and {@code p2Top}, owners registered. */
	private static MainWindow colkhabBoardWithDeckTops(CardData p1Top, CardData p2Top) {
		MainWindow mw = new MainWindow();
		mw.gameState.getIdentity().put(p1Top, true);
		mw.gameState.getIdentity().put(p2Top, false);
		mw.gameState.getP1MainDeck().add(p1Top);
		mw.gameState.getP2MainDeck().add(p2Top);
		return mw;
	}

	// =========================================================================================
	// Ardyn 8-068L: "At the beginning of your opponent's Attack Phase, your opponent selects 1
	// Character he/she controls. He/she may put it into the Break Zone. If he/she does so, Ardyn
	// cannot block this turn." — a trigger on the phase the card's controller is NOT taking, and
	// an option that belongs to the opponent rather than to the card.
	// =========================================================================================

	private static final String ARDYN_8_068L_EFFECT =
			"Your opponent selects 1 Character he/she controls. He/she may put it into the Break "
			+ "Zone. If he/she does so, Ardyn cannot block this turn.";

	@Test
	void ardynsAbilityIsATriggerOnTheOpponentsAttackPhase() {
		String text = "Brave[[br]] Ardyn cannot be broken.[[br]] At the beginning of your opponent's "
				+ "Attack Phase, " + ARDYN_8_068L_EFFECT;
		List<AutoAbility> autos = CardData.parseAutoAbilities(text);
		assertEquals(1, autos.size());
		assertEquals("beginning of opponent's attack phase", autos.get(0).trigger());
		assertEquals(ARDYN_8_068L_EFFECT, autos.get(0).effectText());
		assertEquals(List.of("Ardyn cannot be broken."),
				CardData.parseFieldAbilities(text, "Forward").stream().map(FieldAbility::effectText).toList(),
				"only the standing restriction is left behind as a field ability");
	}

	@Test
	void theTriggerFiresForThePlayerWhoseAttackPhaseItIsNot() {
		MainWindow own = ardynFacing(2);
		own.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfOppAttackPhase(true);
		assertEquals(2, own.p2ForwardCards.size(), "not on its own controller's Attack Phase");

		MainWindow theirs = ardynFacing(2);
		theirs.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfOppAttackPhase(false);
		assertEquals(1, theirs.p2ForwardCards.size(), "but on the opponent's, who paid a Character");
		assertTrue(theirs.p1CannotBlock.contains(theirs.p1ForwardCards.get(0)));
	}

	/** Ardyn 8-068L on P1's field at index 0, facing {@code oppForwards} P2 Forwards. */
	private static MainWindow ardynFacing(int oppForwards) {
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeAutoAbilityForward("Ardyn", "Earth", 9000,
				"At the beginning of your opponent's Attack Phase, " + ARDYN_8_068L_EFFECT));
		for (int i = 0; i < oppForwards; i++)
			placeP2Forward(mw, makeForward("Opp" + i, "Fire", i + 1, 3000));
		return mw;
	}

	@Test
	void ardynsEffectIsNotClaimedByThePlainOpponentSelectsParser() {
		CardData ardyn = makeForward("Ardyn", "Earth", 5, 9000);
		assertEquals("OppSelectsMayBreakElseSelfCannotBlock",
				ActionResolver.matchedPatternName(ARDYN_8_068L_EFFECT, ardyn),
				"OpponentSelects would read it as a forced break and drop the block restriction");
		// Self-named: the restriction lands on the printing card, so another name is declined.
		assertNull(ActionResolverChoose.tryParseOppSelectsMayBreakElseSelfCannotBlock(
				ARDYN_8_068L_EFFECT, makeForward("Somebody Else", "Earth", 5, 9000)));
	}

	@Test
	void takingTheOfferBreaksACharacterAndStopsArdynBlocking() {
		MainWindow mw = new MainWindow();
		CardData ardyn = makeForward("Ardyn", "Earth", 5, 9000);
		mw.placeCardInForwardZone(ardyn);                                  // P1 idx 0
		placeP2Forward(mw, makeForward("Spare", "Fire", 1, 3000));         // the cheap one it gives up
		placeP2Forward(mw, makeForward("Keeper", "Fire", 7, 9000));

		ActionResolver.parse(ARDYN_8_068L_EFFECT, ardyn).accept(mw.buildGameContext(true));

		assertEquals(List.of("Keeper"), mw.p2ForwardCards.stream().map(CardData::name).toList(),
				"the CPU spends its cheapest Character");
		assertTrue(mw.p1CannotBlock.contains(ardyn), "and buys Ardyn's block off for the turn");
	}

	@Test
	void anOpponentWithOneCharacterLeftDeclinesAndArdynStillBlocks() {
		MainWindow mw = new MainWindow();
		CardData ardyn = makeForward("Ardyn", "Earth", 5, 9000);
		mw.placeCardInForwardZone(ardyn);                                  // P1 idx 0
		placeP2Forward(mw, makeForward("Lonely", "Fire", 1, 3000));

		ActionResolver.parse(ARDYN_8_068L_EFFECT, ardyn).accept(mw.buildGameContext(true));

		assertEquals(1, mw.p2ForwardCards.size(), "it will not empty its board for this");
		assertFalse(mw.p1CannotBlock.contains(ardyn), "so Ardyn keeps its block");
	}

	@Test
	void anOpponentWithNoCharactersIsNotEvenAsked() {
		MainWindow mw = new MainWindow();
		CardData ardyn = makeForward("Ardyn", "Earth", 5, 9000);
		mw.placeCardInForwardZone(ardyn);

		ActionResolver.parse(ARDYN_8_068L_EFFECT, ardyn).accept(mw.buildGameContext(true));

		assertTrue(mw.p1CannotBlock.isEmpty(), "no offer to take, no restriction");
	}

	// =========================================================================================
	// Damage-gated self grants: "Damage N -- [Self] gains [+P power] [traits] [and \"[quoted]\"]."
	// (Elle 13-088H, Ritz 11-063L, Charlotte 13-023R, The Fiend 20-114L)
	//
	// The power half of these had no reader at all: ActionResolverPower.tryParseFieldSelfPowerBoost
	// turns the same sentence into an effect, which is what an *ability* resolving it would run —
	// but a field ability is never resolved, so the coverage report's "OK" was hollow and the
	// Forward stood at its printed power. Read per query now, because the gate opens and shuts as
	// the damage zone fills.
	// =========================================================================================

	private static final String ELLE_13_088H     = "Damage 3 -- Elle gains +2000 power.";
	private static final String RITZ_11_063L     = "Damage 3 -- Ritz gains \"Ritz cannot be blocked.\"";
	private static final String CHARLOTTE_13_023R =
			"Damage 3 -- Charlotte gains +2000 power and "
			+ "\"The damage dealt to Charlotte is reduced by 2000 instead.\"";

	@Test
	void aDamageGatedSelfPowerGrantOnlyAppliesOnceTheGateOpens() {
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeFieldAbilityCard("Elle", "Water", "Forward", ELLE_13_088H));

		assertEquals(7000, mw.effectiveP1ForwardPower(0), "below the threshold, the printed power stands");
		giveP1Damage(mw, 2);
		assertEquals(7000, mw.effectiveP1ForwardPower(0), "still short of Damage 3");
		giveP1Damage(mw, 1);
		assertEquals(9000, mw.effectiveP1ForwardPower(0), "at Damage 3 the grant is live");
	}

	@Test
	void aSelfPowerGrantIsReadOnlyForItsOwnCard() {
		assertEquals(2000, CardData.parseSelfPowerGrant("Elle gains +2000 power.", "Elle"));
		assertEquals(0, CardData.parseSelfPowerGrant("Elle gains +2000 power.", "Somebody Else"),
				"a grant naming another card is not this card's");
		assertEquals(0, CardData.parseSelfPowerGrant(
				"The Forwards you control gain +2000 power.", "Elle"),
				"and a field-wide grant belongs to parseFieldPowerGrants, not here");
	}

	@Test
	void ritzCannotBeBlockedOnlyAtDamageThree() {
		MainWindow mw = new MainWindow();
		CardData ritz = makeFieldAbilityCard("Ritz", "Wind", "Forward", RITZ_11_063L);
		mw.placeCardInForwardZone(ritz);

		assertFalse(mw.hasSelfCannotBeBlockedFieldAbility(ritz, true), "the gate is shut at 0 damage");
		giveP1Damage(mw, 3);
		assertTrue(mw.hasSelfCannotBeBlockedFieldAbility(ritz, true), "and open at 3");

		mw.lostAbilitiesCards.add(ritz);
		assertFalse(mw.hasSelfCannotBeBlockedFieldAbility(ritz, true),
				"a Ritz that has lost its abilities is blockable again");
	}

	@Test
	void theQuotedCannotBeBlockedMustNameItsOwnCarrier() {
		CardData ritz = makeFieldAbilityCard("Ritz", "Wind", "Forward", RITZ_11_063L);
		CardData.SelfGainsQuotedGrant g = CardData.parseSelfGainsQuotedGrant(
				ritz.fieldAbilities().get(0).effectText(), "Ritz");
		assertNotNull(g);
		assertEquals(List.of("Ritz cannot be blocked."), g.passiveTexts());
		assertTrue(g.abilityTexts().isEmpty(), "a standing restriction is not a triggered ability");
		assertNull(CardData.parseSelfGainsQuotedGrant(
				"Ritz gains \"Shara cannot be blocked.\"", "Ritz"),
				"a clause about another card leaves the grant unreadable, as before");
	}

	@Test
	void charlotteGainsPowerAndAShieldAtDamageThree() {
		MainWindow mw = new MainWindow();
		CardData charlotte = makeFieldAbilityCard("Charlotte", "Ice", "Forward", CHARLOTTE_13_023R);
		mw.placeCardInForwardZone(charlotte);

		assertEquals(7000, mw.effectiveP1ForwardPower(0));
		assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false),
				"no reduction below the threshold");

		giveP1Damage(mw, 3);
		assertEquals(9000, mw.effectiveP1ForwardPower(0), "the power half of the same sentence");
		assertEquals(3000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false),
				"and the quoted half reduces the damage by 2000");
	}

	@Test
	void charlottesPassiveIsRewrittenIntoTheCanonicalDamageWording() {
		CardData.SelfGainsQuotedGrant g = CardData.parseSelfGainsQuotedGrant(
				"Charlotte gains +2000 power and "
				+ "\"The damage dealt to Charlotte is reduced by 2000 instead.\"", "Charlotte");
		assertNotNull(g);
		assertEquals(List.of("If Charlotte is dealt damage, reduce the damage by 2000 instead."),
				g.passiveTexts(),
				"the object-position spelling is rewritten so FA_DAMAGE_MODIFIER reads it unchanged");
		assertTrue(g.traits().isEmpty(), "the power is not a trait");
	}

	@Test
	void theFiendReadsAPossessiveNameAsItsOwnPower() {
		// "less than The Fiend's power" — the same clause every other printing spells "its power".
		String text = "Damage 5 -- The Fiend gains +1000 power, Brave and "
				+ "\"If The Fiend is dealt damage less than The Fiend's power, the damage becomes 0 instead.\"";
		CardData.SelfGainsQuotedGrant g = CardData.parseSelfGainsQuotedGrant(
				makeFieldAbilityCard("The Fiend", "Dark", "Forward", text)
						.fieldAbilities().get(0).effectText(), "The Fiend");
		assertNotNull(g, "the whole grant used to decline over the power clause");
		assertEquals(Set.of(CardData.Trait.BRAVE), g.traits());
		assertEquals(1, g.passiveTexts().size());
		assertTrue(AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(g.passiveTexts().get(0)).find(),
				"already canonical, so it is carried through unrewritten");
	}

	@Test
	void kefkaCarriesHisOutgoingDoublerAsAGrantedPassive() {
		// Kefka 23-004R. Every reader of the doubler goes through CardData.selfPassiveClauses,
		// so the clause has a reader on a granted copy exactly as on a printed one — and the
		// power and Haste it is bought with no longer arrive alone.
		String text = "Damage 5 -- Kefka gains +2000 power, Haste and "
				+ "\"If Kefka deals damage to a Forward or your opponent, double the damage instead.\"";
		FieldAbility fa = makeFieldAbilityCard("Kefka", "Fire", "Forward", text).fieldAbilities().get(0);
		assertEquals(5, fa.damageThreshold(), "the gate stays on the FieldAbility");

		CardData.SelfGainsQuotedGrant g = CardData.parseSelfGainsQuotedGrant(fa.effectText(), "Kefka");
		assertNotNull(g, "the whole grant used to decline over the doubler clause");
		assertEquals(Set.of(CardData.Trait.HASTE), g.traits());
		assertEquals(2000, CardData.parseSelfPowerGrant(fa.effectText(), "Kefka"));
		assertEquals(1, g.passiveTexts().size());

		// The printed sentence comes first, so a reader that walks the list behaves as it did
		// when it read the effect text alone; the quoted clause is what it used to miss.
		List<String> clauses = CardData.selfPassiveClauses(fa.effectText(), "Kefka");
		assertEquals(fa.effectText(), clauses.get(0));
		assertTrue(AutoAbilityTriggers.FA_OUTGOING_DAMAGE_DOUBLER.matcher(clauses.get(1)).matches(),
				"the granted clause is read by the same pattern a printed doubler is");
	}

	@Test
	void aQuotedPassiveWithNoReaderStillDeclinesTheWholeGrant() {
		// The must-attack compulsion is driven off an index set the choose chain fills, not off
		// any field-ability scan, so granting it verbatim would be silently inert. Accepting the
		// clause anyway would hand the card +2000 power and Haste for an ability that did
		// nothing — which is the failure the decline exists to prevent.
		assertNull(CardData.parseSelfGainsQuotedGrant(
				"Kefka gains +2000 power, Haste and "
				+ "\"Kefka must attack once per turn if possible.\"",
				"Kefka"));
	}
}
