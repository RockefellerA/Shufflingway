package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Matcher;

import javax.swing.SwingUtilities;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;

import shufflingway.dialog.NameSelectionDialogs;

import org.mockito.InOrder;

/** Card behavior tests, one of CardBehaviorNNTest's numbered parts: {@link CardBehaviorSupport} says how they are laid out. */
public class CardBehavior05Test extends CardBehaviorSupport {

	// =========================================================================================
	// Discard costs narrowed by an Element and a type, or by a Category alone: 10-120L Folka's
	// "Discard 1 Water Summon", and the "Category VII card(s)" / "Category XIII card" of 14-065L
	// Cloud, 26-126R Yuffie and 28-095L Lumina. The cost pattern knew "Water card" and "Category
	// VII Forwards" but not these, so all six abilities parsed with no discard at all — Folka's
	// three and Cloud's were free, and Yuffie's and Lumina's cost only the 《Dull》.
	// =========================================================================================

	private static final String FOLKA_WATER_SUMMON_COST =
			"Discard 1 Water Summon: Choose 1 Forward and 1 Backup. Activate them.";
	private static final String YUFFIE_CATEGORY_CARDS_COST =
			"《Dull》, discard 2 Category VII cards: Choose 1 Forward. Break it.";

	private static DiscardCost onlyDiscardCost(String text) {
		List<ActionAbility> parsed = CardData.parseActionAbilities(text);
		assertEquals(1, parsed.size(), "one action ability");
		assertEquals(1, parsed.get(0).discardCosts().size(), "the discard is read as a cost");
		return parsed.get(0).discardCosts().get(0);
	}

	@Test
	void folkasCostIsOneWaterSummon() {
		assertTrue(CardData.parseActionAbilities(FOLKA_WATER_SUMMON_COST).get(0).cpCost().isEmpty(),
				"no CP: the discard is the whole cost");
		DiscardCost dc = onlyDiscardCost(FOLKA_WATER_SUMMON_COST);
		assertEquals(1, dc.count());
		assertEquals("Water", dc.element());
		assertEquals("Summon", dc.cardType(), "the type is read beside the Element, not instead of it");
	}

	// Both halves bind: a Water Forward is not a Summon, and Ifrit is not Water.
	@Test
	void aWaterSummonCostTakesNeitherAnotherWaterCardNorAnotherSummon() {
		MainWindow mw = new MainWindow();
		DiscardCost dc = onlyDiscardCost(FOLKA_WATER_SUMMON_COST);
		mw.gameState.getP2Hand().add(makeCostedTraitCard("Undine Knight", "Water", "Forward", 2, ""));
		mw.gameState.getP2Hand().add(makeCostedTraitCard("Ifrit", "Fire", "Summon", 2, ""));
		assertFalse(mw.autoAbilityTriggers.discardCostSatisfied(dc, false),
				"a Water card and a Summon, but no Water Summon");

		mw.gameState.getP2Hand().add(makeCostedTraitCard("Leviathan", "Water", "Summon", 2, ""));
		assertTrue(mw.autoAbilityTriggers.discardCostSatisfied(dc, false));
	}

	@Test
	void aCategoryCardsCostParsesWithNoTypeFilter() {
		DiscardCost dc = onlyDiscardCost(YUFFIE_CATEGORY_CARDS_COST);
		assertEquals(2, dc.count());
		assertEquals("VII", dc.category());
		assertNull(dc.cardType(), "\"cards\" is any type");
		assertTrue(CardData.parseActionAbilities(YUFFIE_CATEGORY_CARDS_COST).get(0).requiresDull(),
				"and the 《Dull》 before it is still there");

		// The singular, with and without a 《Dull》 ahead of it (Cloud 14-065L, Lumina 28-095L).
		assertEquals("VII", onlyDiscardCost("Discard 1 Category VII card: Cloud gains +1000 power.").category());
		assertEquals("XIII", onlyDiscardCost(
				"《Dull》, discard 1 Category XIII card: Choose 1 Category XIII card in your Break Zone. "
				+ "Add it to your hand.").category());
	}

	@Test
	void aCategoryCardsCostTakesAnyTypeFromThatCategory() {
		MainWindow mw = new MainWindow();
		DiscardCost dc = onlyDiscardCost(YUFFIE_CATEGORY_CARDS_COST);
		mw.gameState.getP2Hand().add(makeCategoryCard("Tifa", "VII", "Forward"));
		mw.gameState.getP2Hand().add(makeCategoryCard("Squall", "VIII", "Forward"));
		assertFalse(mw.autoAbilityTriggers.discardCostSatisfied(dc, false), "only one Category VII card");

		mw.gameState.getP2Hand().add(makeCategoryCard("Bahamut", "VII", "Summon"));
		assertTrue(mw.autoAbilityTriggers.discardCostSatisfied(dc, false),
				"a Category VII Summon pays it as well as a Forward");
	}

	// =========================================================================================
	// Titan (XVI) 29-068L: "During your turn, the Backups opponent controls cannot produce CP."
	//
	// The payment dialogs have always read the row through MainWindow.cpPayableBackupCards, which
	// hands back an all-null copy while the suppression holds. P2's planners read the live row
	// instead, so the CPU went on dulling Backups for CP that Titan had barred — on P1's turn,
	// which is the only turn the suppression can reach P2, and where the CPU's one CP spend is the
	// reactive shield it activates before passing priority.
	// =========================================================================================

	private static final String TITAN_XVI =
			"During your turn, the Backups opponent controls cannot produce CP.";

	/** A P2 Backup ability that needs 1 Fire CP and does not dull its source. */
	private static final String FIRE_CP_ABILITY = "《Fire》: Deal 1000 damage to all the Forwards.";

	@Test
	void titanStopsTheAiDullingBackupsForCpOnItsControllersTurn() {
		MainWindow mw = new MainWindow();                          // P1 holds the turn by default
		placeP1Forward(mw, makeFieldAbilityCard("Titan (XVI)", "Earth", "Forward", TITAN_XVI));
		CardData source = makeTraitCard("Firestarter", "Fire", "Backup", FIRE_CP_ABILITY);
		placeP2Backup(mw, 0, source);
		placeP2Backup(mw, 1, makeFieldAbilityCard("Chocobo Rider", "Fire", "Backup", ""));
		assertTrue(mw.backupCpSuppressed(false), "Titan is P1's, and it is P1's turn");

		assertNull(planAbilityPayment(mw, source.actionAbilities().get(0), source),
				"neither Backup may produce the 《Fire》 while Titan is binding");
	}

	@Test
	void withoutTitanTheSameBoardPays() {
		MainWindow mw = new MainWindow();
		CardData source = makeTraitCard("Firestarter", "Fire", "Backup", FIRE_CP_ABILITY);
		placeP2Backup(mw, 0, source);
		placeP2Backup(mw, 1, makeFieldAbilityCard("Chocobo Rider", "Fire", "Backup", ""));
		assertFalse(mw.backupCpSuppressed(false));

		// Slot 0 is the source and this ability has no 《Dull》 cost, so it funds itself.
		assertEquals(List.of(0), planAbilityPayment(mw, source.actionAbilities().get(0), source));
	}

	@Test
	void titanDoesNotReachAcrossIntoTheAisOwnTurn() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Titan (XVI)", "Earth", "Forward", TITAN_XVI));
		CardData source = makeTraitCard("Firestarter", "Fire", "Backup", FIRE_CP_ABILITY);
		placeP2Backup(mw, 0, source);
		advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);

		assertFalse(mw.backupCpSuppressed(false), "\"During your turn\" is Titan's controller's turn");
		assertEquals(List.of(0), planAbilityPayment(mw, source.actionAbilities().get(0), source),
				"P2's own turn is untouched by it");
	}

	@Test
	void theCastPlannerHonoursTheSuppressionToo() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Titan (XVI)", "Earth", "Forward", TITAN_XVI));
		placeP2Backup(mw, 0, makeFieldAbilityCard("Chocobo Rider", "Fire", "Backup", ""));
		CardData cast = makeForward("Ifrit", "Fire", 1, 5000);
		mw.gameState.getP2Hand().add(cast);                        // idx 0 — the card being cast

		List<Integer>        backups      = new ArrayList<>();
		Map<Integer, String> backupElems  = new LinkedHashMap<>();
		List<Integer>        discards     = new ArrayList<>();
		Map<Integer, String> discardElems = new LinkedHashMap<>();
		ComputerPlayer cpu = new ComputerPlayer(mw);
		assertFalse(cpu.p2PlanPayment(cast, 1, 0, -1, backups, backupElems, discards, discardElems),
				"the one Backup cannot produce the CP, and the hand holds only the card being cast");

		// The cast path is only reachable on P2's own turn anyway; prove the board itself is fine.
		mw.p1ForwardCards.clear();
		backups.clear(); backupElems.clear(); discards.clear(); discardElems.clear();
		assertTrue(cpu.p2PlanPayment(cast, 1, 0, -1, backups, backupElems, discards, discardElems));
		assertEquals(List.of(0), backups);
	}

	// =========================================================================================
	// Shinra Soldier 10-093C: "For each Job Shinra Soldier or Card Name Shinra Soldier in your
	// Break Zone, Shinra Soldier gains +1000 power."
	//
	// The Break Zone scaling parser read a Card Name and nothing else, so the Job half of this
	// printing was invisible and only the copies sharing his name counted. Job and name are
	// alternatives rather than both-required, and a Break Zone card satisfying either is one card,
	// not two — which is how matchesScalingFilter already reads a filter pair, so the count runs
	// through it.
	// =========================================================================================

	private static final String SHINRA_SOLDIER_TEXT =
			"For each Job Shinra Soldier or Card Name Shinra Soldier in your Break Zone, "
			+ "Shinra Soldier gains +1000 power.";

	@Test
	void shinraSoldierCountsTheJobAndTheNameAsAlternatives() {
		CardData soldier = makeJobScalingForward("Shinra Soldier", "Standard Unit", 7000, SHINRA_SOLDIER_TEXT);
		List<ScalingSelfPowerBoost> boosts = soldier.scalingSelfPowerBoosts();
		assertEquals(1, boosts.size(), "one boost, not one per filter");
		assertEquals(ScalingSelfPowerBoost.Source.CARD_NAME_IN_BREAK_ZONE, boosts.get(0).source());
		assertEquals("Shinra Soldier", boosts.get(0).jobFilter());
		assertEquals("Shinra Soldier", boosts.get(0).cardNameFilter());
		assertEquals(1000, boosts.get(0).perUnit());
	}

	@Test
	void shinraSoldierGainsPowerForEitherKindOfBreakZoneCard() {
		MainWindow mw = new MainWindow();
		CardData soldier = makeJobScalingForward("Shinra Soldier", "Standard Unit", 7000, SHINRA_SOLDIER_TEXT);
		placeP1Forward(mw, soldier);
		assertEquals(7000, mw.effectiveP1ForwardPower(0), "an empty Break Zone adds nothing");

		// A copy of him by name, then a different card carrying the Job.
		mw.gameState.getP1BreakZone().add(
				makeJobScalingForward("Shinra Soldier", "Standard Unit", 7000, SHINRA_SOLDIER_TEXT));
		assertEquals(8000, mw.effectiveP1ForwardPower(0), "the name half");
		mw.gameState.getP1BreakZone().add(makeJobCard("Shinra Guard", "Lightning", "Forward", "Shinra Soldier"));
		assertEquals(9000, mw.effectiveP1ForwardPower(0), "the Job half, on a card of another name");
	}

	@Test
	void shinraSoldierCountsNeitherStrangersNorTheOpponentsBreakZone() {
		MainWindow mw = new MainWindow();
		CardData soldier = makeJobScalingForward("Shinra Soldier", "Standard Unit", 7000, SHINRA_SOLDIER_TEXT);
		placeP1Forward(mw, soldier);
		mw.gameState.getP1BreakZone().add(makeJobCard("Rufus", "Lightning", "Forward", "Shinra"));
		mw.gameState.getP2BreakZone().add(makeJobCard("Shinra Guard", "Lightning", "Forward", "Shinra Soldier"));

		assertEquals(7000, mw.effectiveP1ForwardPower(0),
				"neither an unrelated Job nor the opponent's Break Zone counts — the text says your");
	}

	@Test
	void aBreakZoneNameScalerWithNoJobHalfIsUnchanged() {
		// Gilgamesh 7-088L and SOLDIER: 3rd Class 20-032C print the same shape without the Job
		// clause, and the widened pattern must leave them counting names alone.
		CardData gilgamesh = makeJobScalingForward("Gilgamesh", "Praetorian", 9000,
				"For each Card Name Gilgamesh in your Break Zone, Gilgamesh gains +1000 power.");
		assertEquals(1, gilgamesh.scalingSelfPowerBoosts().size());
		assertNull(gilgamesh.scalingSelfPowerBoosts().get(0).jobFilter(), "no Job clause, no Job filter");

		MainWindow mw = new MainWindow();
		placeP1Forward(mw, gilgamesh);
		mw.gameState.getP1BreakZone().add(makeJobCard("Enkidu", "Wind", "Forward", "Praetorian"));
		assertEquals(9000, mw.effectiveP1ForwardPower(0),
				"sharing his Job is not sharing his name, and only the name was printed");
	}

	// =========================================================================================
	// Lakshmi, Lady of Bliss 14-111R: "If you have 5 or more cards in your hand, Lakshmi, Lady of
	// Bliss gains "If Lakshmi, Lady of Bliss is dealt damage, reduce the damage by 2000 instead.""
	//
	// Both halves already had a reader: DamageResolver applies a quoted self-granted damage
	// modifier (Charlotte 13-023R), and IfControlBoost gates power and traits on hand size (Galuf
	// 3-077H). What was missing was the join — a hand-size gate in front of a quoted grant. It is
	// stripped and re-read per lookup like Machina 15-017H's Forward-count gate, because a hand
	// empties mid-turn, and the remainder is published as a field ability so every reader sees the
	// shape an ungated printing has.
	//
	// Her name is also the first to reach parseSelfGainsQuotedGrant carrying a comma.
	// =========================================================================================

	private static final String LAKSHMI_TEXT =
			"If you have 5 or more cards in your hand, Lakshmi, Lady of Bliss gains "
			+ "\"If Lakshmi, Lady of Bliss is dealt damage, reduce the damage by 2000 instead.\"";

	@Test
	void theHandSizeGateSplitsOffItsGrant() {
		CardData.MinHandSizeGatedGrant gate = CardData.parseMinHandSizeGatedGrant(LAKSHMI_TEXT);
		assertNotNull(gate, "the hand-size clause is a gate, not part of the grant");
		assertEquals(5, gate.minCards());
		assertNotNull(CardData.parseSelfGainsQuotedGrant(gate.remainder(), "Lakshmi, Lady of Bliss"),
				"and what is left is an ordinary self grant — including for a name carrying a comma");
	}

	@Test
	void lakshmiReducesDamageOnlyWhileTheHandIsBigEnough() {
		MainWindow mw = new MainWindow();
		CardData lakshmi = makeFieldAbilityCard("Lakshmi, Lady of Bliss", "Water", "Forward", LAKSHMI_TEXT);
		placeP1Forward(mw, lakshmi);

		fillP1Hand(mw, 5);
		assertEquals(6000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 8000, true, false),
				"5 cards in hand — the granted modifier takes 2000 off");
		assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 7000, false, false),
				"the grant names no damage source, so battle damage is reduced too");

		fillP1Hand(mw, 4);
		assertEquals(8000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 8000, true, false),
				"one card short — the gate is shut and the damage lands whole");
	}

	@Test
	void lakshmisGrantIsPublishedAsAFieldAbilityWhileTheGateHolds() {
		MainWindow mw = new MainWindow();
		CardData lakshmi = makeFieldAbilityCard("Lakshmi, Lady of Bliss", "Water", "Forward", LAKSHMI_TEXT);
		placeP1Forward(mw, lakshmi);

		fillP1Hand(mw, 4);
		assertEquals(1, mw.effectiveFieldAbilities(lakshmi).size(), "the printing alone");
		fillP1Hand(mw, 5);
		List<FieldAbility> live = mw.effectiveFieldAbilities(lakshmi);
		assertEquals(2, live.size(), "the printing, plus the grant it is now making");
		assertEquals("Lakshmi, Lady of Bliss gains \"If Lakshmi, Lady of Bliss is dealt damage, "
				+ "reduce the damage by 2000 instead.\"", live.get(1).effectText(),
				"published with the gate stripped, which is the shape an ungated printing has");
	}

	@Test
	void aCardOffTheFieldMakesNoHandSizeGrant() {
		// The gate asks about its controller's hand, and a card that is nowhere has no controller
		// to ask about — reading one anyway would hand the ability to a card in a Break Zone.
		MainWindow mw = new MainWindow();
		CardData lakshmi = makeFieldAbilityCard("Lakshmi, Lady of Bliss", "Water", "Forward", LAKSHMI_TEXT);
		fillP1Hand(mw, 7);
		assertEquals(1, mw.effectiveFieldAbilities(lakshmi).size(), "off the field, nothing is granted");
	}

	// =========================================================================================
	// Glaciela Wezette 17-113L: "You can pay with C instead of S when paying for the special
	// abilities of Category FFBE Characters you control."
	//
	// The third way the corpus widens an S cost, and the only one that leaves the hand out of it:
	// the other two substitute a different card to discard (SpecialAbilityProxy), while this one
	// spends a Crystal. It also names its beneficiaries by Category rather than by card name, so it
	// covers every FFBE Character its controller controls — Glaciela included.
	// =========================================================================================

	private static final String GLACIELA_TEXT =
			"You can pay with 《C》 instead of 《S》 when paying for the special abilities of "
			+ "Category FFBE Characters you control.";

	private static final String FFBE_SPECIAL =
			"[[s]]Surefire Burst[[/]] 《S》: Choose 1 Forward. Deal it 2000 damage.";

	/** A Forward of {@code category} whose field and action abilities are parsed from {@code text}. */
	private static CardData makeCategorySpecialForward(String name, String category, String text) {
		return new CardData(null, name, "Water", 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(text), List.of(), CardData.parseFieldAbilities(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, category, null, text);
	}

	@Test
	void theCrystalPermissionNamesTheCategoryItCovers() {
		assertEquals("FFBE", CardData.parseCrystalPaysSpecialCostCategory(GLACIELA_TEXT));
		assertNull(CardData.parseCrystalPaysSpecialCostCategory(
				"When Glaciela Wezette enters the field, gain 《C》."),
				"a sentence that merely mentions a Crystal is not the permission");
	}

	@Test
	void aCrystalPaysTheSCostOfAnFfbeCharacter() {
		MainWindow mw = new MainWindow();
		CardData glaciela = makeCategorySpecialForward("Glaciela Wezette", "FFBE",
				GLACIELA_TEXT + "[[br]]" + FFBE_SPECIAL);
		placeP1Forward(mw, glaciela);
		ActionAbility special = glaciela.actionAbilities().get(0);
		assertTrue(special.isSpecial(), "the S half of the cost");

		assertFalse(mw.canActivateAbility(special, false, CardState.ACTIVE, 0, glaciela, true),
				"no copy in hand and no Crystal — nothing pays the S cost");

		mw.gameState.addP1Crystals(1);
		assertTrue(mw.canPaySpecialCostWithCrystal(glaciela, true), "she covers her own Category");
		assertTrue(mw.canActivateAbility(special, false, CardState.ACTIVE, 0, glaciela, true),
				"the Crystal pays it instead");
	}

	@Test
	void theCrystalPermissionReachesEveryFfbeCharacterAndStopsThere() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeCategorySpecialForward("Glaciela Wezette", "FFBE", GLACIELA_TEXT));
		mw.gameState.addP1Crystals(1);

		CardData ally     = makeCategorySpecialForward("Rain", "FFBE", FFBE_SPECIAL);
		CardData stranger = makeCategorySpecialForward("Cloud", "VII", FFBE_SPECIAL);
		placeP1Forward(mw, ally);
		placeP1Forward(mw, stranger);

		assertTrue(mw.canPaySpecialCostWithCrystal(ally, true), "another Character of the Category");
		assertFalse(mw.canPaySpecialCostWithCrystal(stranger, true), "a Character of another Category");
		assertFalse(mw.canPaySpecialCostWithCrystal(ally, false),
				"you control — the permission does not cross the table");
	}

	@Test
	void thePermissionIsNotTheMeansToUseIt() {
		MainWindow mw = new MainWindow();
		CardData glaciela = makeCategorySpecialForward("Glaciela Wezette", "FFBE", GLACIELA_TEXT);
		placeP1Forward(mw, glaciela);

		assertTrue(mw.crystalMayPaySpecialCost(glaciela, true), "the permission stands with no Crystal");
		assertFalse(mw.canPaySpecialCostWithCrystal(glaciela, true), "but there is nothing to spend");
		mw.gameState.addP1Crystals(1);
		assertTrue(mw.canPaySpecialCostWithCrystal(glaciela, true));
	}

	@Test
	void theCrystalPermissionLapsesWithItsCarrier() {
		MainWindow mw = new MainWindow();
		CardData glaciela = makeCategorySpecialForward("Glaciela Wezette", "FFBE", GLACIELA_TEXT);
		CardData ally     = makeCategorySpecialForward("Rain", "FFBE", FFBE_SPECIAL);
		placeP1Forward(mw, glaciela);
		placeP1Forward(mw, ally);
		mw.gameState.addP1Crystals(1);
		assertTrue(mw.canPaySpecialCostWithCrystal(ally, true));

		// A card that has lost its abilities takes the permission with it, exactly as it would take
		// a printed one.
		mw.lostAbilitiesCards.add(glaciela);
		assertFalse(mw.canPaySpecialCostWithCrystal(ally, true),
				"the grant is her ability, so a Glaciela without abilities grants nothing");
	}

	// =========================================================================================
	// Reks 27-054C: "At the beginning of Main Phase 1 during each of your turns, put Reks into the
	// Break Zone. When you do so, draw 2 cards."
	//
	// The recurring Main Phase trigger had a parser, but only for the "At the beginning of your
	// Main Phase 1," spelling — five printings. Ten more say "At the beginning of Main Phase [1|2]
	// during each of your turns," and every one of them fell through to the field-ability list, the
	// trigger never firing. Both wordings name the same event, so the second produces the same
	// trigger key rather than one of its own.
	//
	// The effect itself needed nothing: a self-break with a "When you do so" rider is a shape the
	// auto-ability executor already pays and resolves.
	// =========================================================================================

	private static final String REKS_TEXT =
			"At the beginning of Main Phase 1 during each of your turns, put Reks into the "
			+ "Break Zone. When you do so, draw 2 cards.";

	/** A Forward whose auto abilities and field abilities are both parsed from {@code text}. */
	private static CardData makeAutoForward(String name, String element, int power, String text) {
		return new CardData(null, name, element, 3, power, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text), CardData.parseFieldAbilities(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	@Test
	void theDuringEachOfYourTurnsWordingIsTheSameTriggerAsYourMainPhase1() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(REKS_TEXT);
		assertEquals(1, autos.size());
		assertEquals("beginning of main phase 1", autos.get(0).trigger());
		assertEquals("put Reks into the Break Zone. When you do so, draw 2 cards.",
				autos.get(0).effectText());
		assertTrue(CardData.parseFieldAbilities(REKS_TEXT, "Forward").isEmpty(),
				"and it is no longer also a field ability");

		// The Main Phase 2 twin of the same wording — The Crystal Exarch 12-032R.
		List<AutoAbility> mp2 = CardData.parseAutoAbilities(
				"At the beginning of Main Phase 2 during each of your turns, draw 1 card.");
		assertEquals(1, mp2.size());
		assertEquals("beginning of main phase 2", mp2.get(0).trigger());
	}

	@Test
	void reksBreaksHimselfAndDrawsTwoAtTheStartOfMainPhase1() {
		MainWindow mw = new MainWindow();
		CardData reks = makeAutoForward("Reks", "Wind", 6000, REKS_TEXT);
		mw.gameState.getIdentity().put(reks, false);
		mw.placeP2CardInForwardZone(reks);
		for (int i = 0; i < 5; i++) mw.gameState.getP2MainDeck().add(makeForward("Deck" + i, "Wind", 2, 5000));

		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1(false);
		resolveStack(mw);

		assertTrue(mw.p2ForwardCards.isEmpty(), "Reks put himself into the Break Zone");
		assertEquals(1, mw.gameState.getP2BreakZone().size());
		assertSame(reks, mw.gameState.getP2BreakZone().get(0));
		assertEquals(2, mw.gameState.getP2Hand().size(), "and the rider drew 2 cards");
	}

	@Test
	void aGrantedCopyOfTheTriggerIsNotAStandingOneOfItsOwn() {
		// Sabin 15-018C hands himself this very trigger inside a quotation, for a turn. Read as his
		// own, the trigger fired forever and its effect was the quotation's tail — closing quote,
		// duration clause and all.
		String sabin = "When Sabin enters the field, Sabin gains \"At the beginning of Main Phase 1 "
				+ "during each of your turns, choose 1 Forward opponent controls. Deal it 9000 damage.\" "
				+ "until the end of your next turn.";
		List<AutoAbility> autos = CardData.parseAutoAbilities(sabin);
		assertEquals(1, autos.size(), "the grant is one ability: entering the field");
		assertEquals("enters the field", autos.get(0).trigger());
		assertTrue(autos.get(0).effectText().contains("\"At the beginning of Main Phase 1"),
				"with the quoted ability handed on intact");
	}

	// =========================================================================================
	// "…put in your Break Zone from the field during this turn" — Rydia 17-083C, Maenad 25-032C,
	// Muraga Fennes 14-073R and Regis 12-122L, the whole family of it.
	//
	// A Break Zone choice narrowed to what arrived there from the field on this turn. A card in the
	// Break Zone carries no record of how or when it got there, so the answer is a per-turn arrival
	// set filled at MainWindow.addToBreakZone — the one point every field-to-Break-Zone route
	// converges on, and the one that knows the card actually arrived rather than being redirected
	// to the RFG zone on the way.
	//
	// Until this existed the phrase matched nothing: the choice ran as far as "Break Zone", the
	// leftover "from the field during this turn" met no followup separator, and the whole selection
	// failed — which handed the trailing sentence to a find()-based parser and resolved it with the
	// selection silently dropped. Rydia and Maenad replayed a Forward nobody had chosen.
	// =========================================================================================

	private static final String BZ_FIELD_THIS_TURN_PLAY =
			"choose 1 Forward put in your Break Zone from the field during this turn. "
			+ "Play it onto the field.";

	private static final String BZ_FIELD_THIS_TURN_HAND =
			"choose 1 Forward put in your Break Zone from the field during this turn. "
			+ "Add it to your hand.";

	@Test
	void onlyTheForwardThatLeftTheFieldThisTurnIsOffered() {
		MainWindow mw = new MainWindow();
		CardData stale = makeForward("Stale", "Ice", 3, 7000);
		mw.gameState.getIdentity().put(stale, false);
		mw.gameState.getP2BreakZone().add(stale);       // has been sitting there, never on the field
		CardData fresh = makeForward("Fresh", "Ice", 3, 7000);
		placeP2Forward(mw, fresh);
		mw.breakP2Forward(0);

		resolveAsP2(mw, BZ_FIELD_THIS_TURN_PLAY, fresh);

		assertEquals(1, mw.p2ForwardCards.size());
		assertSame(fresh, mw.p2ForwardCards.get(0), "the Forward that broke this turn came back");
		assertEquals(List.of(stale), mw.gameState.getP2BreakZone(),
				"and the one that was already in the Break Zone was never eligible");
	}

	@Test
	void aCardThatReachedTheBreakZoneAnyOtherWayIsNotOffered() {
		MainWindow mw = new MainWindow();
		CardData discarded = makeForward("Discarded", "Ice", 3, 7000);
		mw.gameState.getIdentity().put(discarded, false);
		mw.addToBreakZone(discarded);                   // from hand, not from the field

		resolveAsP2(mw, BZ_FIELD_THIS_TURN_PLAY, discarded);

		assertTrue(mw.p2ForwardCards.isEmpty(), "nothing was eligible, so nothing was played");
		assertEquals(1, mw.gameState.getP2BreakZone().size());
	}

	@Test
	void theArrivalIsRecordedByIdentityNotByName() {
		MainWindow mw = new MainWindow();
		CardData olderCopy = makeForward("Rydia", "Ice", 3, 7000);
		mw.gameState.getIdentity().put(olderCopy, false);
		mw.gameState.getP2BreakZone().add(olderCopy);
		CardData brokenCopy = makeForward("Rydia", "Ice", 3, 7000);
		placeP2Forward(mw, brokenCopy);
		mw.breakP2Forward(0);

		resolveAsP2(mw, BZ_FIELD_THIS_TURN_PLAY, brokenCopy);

		assertSame(brokenCopy, mw.p2ForwardCards.get(0),
				"two copies share the name; only the one that left the field this turn qualifies");
		assertEquals(List.of(olderCopy), mw.gameState.getP2BreakZone());
	}

	@Test
	void theRecordEndsWithTheTurn() {
		MainWindow mw = new MainWindow();
		CardData fwd = makeForward("Fresh", "Ice", 3, 7000);
		placeP2Forward(mw, fwd);
		mw.breakP2Forward(0);
		assertTrue(mw.turn(false).putToBzFromFieldThisTurn.contains(fwd));

		mw.turnPhases().runP1TurnStart();

		assertFalse(mw.turn(false).putToBzFromFieldThisTurn.contains(fwd),
				"\"during this turn\" ends when the turn does, whoever owns the Break Zone");
		resolveAsP2(mw, BZ_FIELD_THIS_TURN_PLAY, fwd);
		assertTrue(mw.p2ForwardCards.isEmpty(), "so a Forward broken last turn is no longer offered");
	}

	@Test
	void theSameSelectionCanSalvageToHandInstead() {
		MainWindow mw = new MainWindow();
		CardData fwd = makeForward("Muraga Fennes", "Wind", 3, 7000);
		placeP2Forward(mw, fwd);
		mw.breakP2Forward(0);

		resolveAsP2(mw, BZ_FIELD_THIS_TURN_HAND, fwd);

		assertEquals(List.of(fwd), mw.gameState.getP2Hand());
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

	// =========================================================================================
	// Selkie 13-044C: two "enters the field" triggers, each gated on which CP paid for the cast —
	// "if the cost paid to cast Selkie included Fire CP, …" and "… included Earth CP, …".
	//
	// The gate is a prefix and every parser matches with find(), so the Earth clause was already
	// being claimed off its tail by the board-wide power grant: every Forward got +2000 and Brave
	// whatever the cast was paid with. Reading the gate first is what stops that.
	//
	// Sixteen more abilities print the same gate as a choose *followup* ("choose up to 2
	// Forwards. If the cost paid to cast Clavat included Ice CP, Freeze them."); those go through
	// the followup chain, and are covered by the section below.
	// =========================================================================================

	private static final String SELKIE_EARTH =
			"if the cost paid to cast Selkie included Earth CP, until the end of the turn, "
			+ "all the Forwards you control gain +2000 power and Brave.";

	private static final String SELKIE_FIRE =
			"if the cost paid to cast Selkie included Fire CP, Selkie gains Haste until the end of the turn.";

	/** Selkie plus one ally on P2's field, with {@code paidElements} recorded as the cast payment. */
	private static MainWindow selkieBoard(String... paidElements) {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Selkie", "Wind", 4, 7000));
		placeP2Forward(mw, makeForward("Ally", "Wind", 3, 7000));
		mw.lastCastPaymentElements.addAll(List.of(paidElements));
		return mw;
	}

	@Test
	void selkieDoesNothingWhenTheCastWasPaidWithNeitherElement() {
		MainWindow mw = selkieBoard("Wind");
		CardData selkie = mw.p2ForwardCards.get(0);

		resolveAsP2(mw, SELKIE_EARTH, selkie);
		resolveAsP2(mw, SELKIE_FIRE, selkie);

		assertEquals(0, mw.p2ForwardPowerBoost.get(1), "the Earth clause never fired");
		assertFalse(mw.p2ForwardTempTraits.get(1).contains(CardData.Trait.BRAVE));
		assertFalse(mw.p2ForwardTempTraits.get(0).contains(CardData.Trait.HASTE),
				"nor the Fire one");
	}

	@Test
	void earthCpTurnsOnTheBoardWideGrant() {
		MainWindow mw = selkieBoard("Earth");
		CardData selkie = mw.p2ForwardCards.get(0);

		resolveAsP2(mw, SELKIE_EARTH, selkie);

		assertEquals(2000, mw.p2ForwardPowerBoost.get(1));
		assertTrue(mw.p2ForwardTempTraits.get(1).contains(CardData.Trait.BRAVE),
				"the grant is power and Brave, not power alone");
		assertFalse(mw.p2ForwardTempTraits.get(0).contains(CardData.Trait.HASTE),
				"Earth CP says nothing about the Fire clause");
	}

	@Test
	void fireCpTurnsOnTheHasteClauseAlone() {
		MainWindow mw = selkieBoard("Fire");
		CardData selkie = mw.p2ForwardCards.get(0);

		resolveAsP2(mw, SELKIE_EARTH, selkie);
		resolveAsP2(mw, SELKIE_FIRE, selkie);

		assertTrue(mw.p2ForwardTempTraits.get(0).contains(CardData.Trait.HASTE));
		assertEquals(0, mw.p2ForwardPowerBoost.get(1), "and the Earth clause stays shut");
	}

	@Test
	void theCastPaymentGateOnlyAnswersForTheCardThatPrintsIt() {
		assertNull(ActionResolver.parse(
				"if the cost paid to cast Selkie included Earth CP, draw 1 card.",
				makeForward("Someone Else", "Wind", 4, 7000)),
				"the gate asks about its own carrier's cast, so a text naming another card is not this");
	}

	// =========================================================================================
	// The same gate printed as a choose *followup*, which is how two whole cycles print it —
	// Opus 7's "cost paid to play" (7-011C Summoner, 7-058C Ninja, 7-105C Dragoon, …) and Opus
	// 13's "cost paid to cast" (13-004C Clavat, 13-099C Yuke, …), sixteen abilities between them,
	// plus 9-123L Chaos (MOBIUS), who chains three gates in one ability.
	//
	// "choose up to 2 Forwards. If the cost paid to cast Clavat included Ice CP, Freeze them."
	// Every followup parser matches with find(), so each of them found its own verb inside the
	// gate clause and ran it: Clavat froze two Forwards whatever the cost was paid with.
	//
	// The choose is not gated, only the effect. Targets are chosen whatever the cost was paid
	// with, and being chosen is an event of its own — 1-037H Kuja and 12-024H Emet-Selch trigger
	// on it — so skipping the selection would swallow their triggers.
	// =========================================================================================

	private static final String CLAVAT_FREEZE =
			"choose up to 2 Forwards. If the cost paid to cast Clavat included Ice CP, Freeze them.";

	private static final String SUMMONER_DULL =
			"choose 1 Forward opponent controls. "
			+ "If the cost paid to play Summoner included Lightning CP, dull it.";

	private static final String CHAOS_MOBIUS =
			"if the cost paid to play Chaos (MOBIUS) included Fire CP, deal 5000 damage to all the "
			+ "Forwards opponent controls. If the cost paid to play Chaos (MOBIUS) included Ice CP, "
			+ "your opponent discards 1 card from his/her hand. If the cost paid to play "
			+ "Chaos (MOBIUS) included Lightning CP, your opponent selects 1 Monster he/she "
			+ "controls. Put it into the Break Zone.";

	/**
	 * P1 resolves {@code text} against P2's only Forward, with {@code paid} recorded as the cast
	 * payment. Returns the context so the selection it made can be read back.
	 */
	private static GameContext resolveGatedChoose(MainWindow mw, String text, CardData source,
			String... paid) {
		mw.lastCastPaymentElements.addAll(List.of(paid));
		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		Consumer<GameContext> effect = ActionResolver.parse(text, source);
		assertNotNull(effect, "the printed wording has to parse for the rest of this to mean anything");
		effect.accept(ctx);
		return ctx;
	}

	private static MainWindow boardWithOneOpposingForward() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Victim", "Fire", 3, 7000));
		return mw;
	}

	@Test
	void theGatedFollowupDoesNotRunWhenThatElementWasNotPaid() {
		MainWindow mw = boardWithOneOpposingForward();

		resolveGatedChoose(mw, CLAVAT_FREEZE, makeForward("Clavat", "Fire", 4, 7000), "Fire");

		assertFalse(mw.p2ForwardFrozen.get(0),
				"Ice CP bought the Freeze, and the cast was paid with Fire");
	}

	@Test
	void butTheChooseItselfStillHappens() {
		MainWindow mw = boardWithOneOpposingForward();

		GameContext ctx = resolveGatedChoose(mw, CLAVAT_FREEZE,
				makeForward("Clavat", "Fire", 4, 7000), "Fire");

		assertEquals(1, ctx.lastChosenTargets().size(),
				"the choose is unconditional; only the effect is gated");
	}

	@Test
	void theGatedFollowupRunsWhenTheElementWasPaid() {
		MainWindow mw = boardWithOneOpposingForward();

		resolveGatedChoose(mw, CLAVAT_FREEZE, makeForward("Clavat", "Fire", 4, 7000), "Fire", "Ice");

		assertTrue(mw.p2ForwardFrozen.get(0));
	}

	@Test
	void theOlderPlayWordingIsTheSameGate() {
		MainWindow unpaid = boardWithOneOpposingForward();
		resolveGatedChoose(unpaid, SUMMONER_DULL, makeForward("Summoner", "Lightning", 3, 5000), "Wind");
		assertNotEquals(CardState.DULL, unpaid.p2ForwardStates.get(0),
				"\"the cost paid to play\" is Opus 7 saying what Opus 13 says with \"to cast\"");

		MainWindow paid = boardWithOneOpposingForward();
		resolveGatedChoose(paid, SUMMONER_DULL, makeForward("Summoner", "Lightning", 3, 5000), "Lightning");
		assertEquals(CardState.DULL, paid.p2ForwardStates.get(0));
	}

	@Test
	void aGateNamingAnotherCardIsRefusedRatherThanDropped() {
		assertNull(ActionResolver.parse(CLAVAT_FREEZE, makeForward("Someone Else", "Fire", 4, 7000)),
				"a gate on another card's cast cannot be answered, and falling through would hand "
				+ "the Freeze back to the matchers below and run it unconditionally");
	}

	@Test
	void chaosFiresOnlyTheClausesWhoseElementWasPaid() {
		CardData chaos = makeForward("Chaos (MOBIUS)", "Fire", 9, 11000);

		MainWindow fire = boardWithOneOpposingForward();
		fire.gameState.getP2Hand().add(makeForward("Held", "Ice", 2, 5000));
		resolveGatedChoose(fire, CHAOS_MOBIUS, chaos, "Fire");
		assertEquals(5000, fire.p2ForwardDamage.get(0), "Fire CP bought the damage");
		assertEquals(1, fire.gameState.getP2Hand().size(), "and nothing else in the chain fired");

		MainWindow ice = boardWithOneOpposingForward();
		ice.gameState.getP2Hand().add(makeForward("Held", "Ice", 2, 5000));
		resolveGatedChoose(ice, CHAOS_MOBIUS, chaos, "Ice");
		assertEquals(0, ice.p2ForwardDamage.get(0));
		assertTrue(ice.gameState.getP2Hand().isEmpty(), "Ice CP bought the discard");
	}

	@Test
	void allThreeOfChaosGatesAreRead() {
		// The anchored gate pattern's inner group is greedy, so it reads the second and third
		// clauses as part of the first one's effect. Before the split, the whole ability resolved
		// as an unconditional discard — the middle clause, found by find() and run every time.
		assertEquals("IfCastPaidFireCp(DealDamageToForwards) + IfCastPaidIceCp(OpponentDiscard)"
				+ " + IfCastPaidLightningCp(OpponentSelects / PutToBreakZone)",
				ActionResolver.fullDescription(CHAOS_MOBIUS,
						makeForward("Chaos (MOBIUS)", "Fire", 9, 11000)));
	}

	// =========================================================================================
	// Jack Garland 27-111L: "When Jack Garland enters the field, name 1 Job." / "At the end of
	// each of your turns, choose 1 Forward with the named Job. Remove it from the game."
	//
	// The only printing that separates naming a Job from spending it. The other seven name and
	// use it in one sentence — Shadow Lord breaks with it, Xande strips abilities with it — so
	// nothing had ever needed to remember a named Job, and "name 1 Job" prompted, logged the
	// answer and threw it away. The end-of-turn ability had nothing to refer to and did not parse.
	//
	// The Job is now recorded against the card that named it, by identity, so two Jack Garlands
	// name their own and neither reads the other's; it is dropped when he leaves the field.
	// At resolution the Job is substituted into the text and the rewritten sentence goes through
	// the ordinary chain, which is what makes every filter and followup the choose grammar
	// already knows work here for free.
	// =========================================================================================

	private static final String JACK_GARLAND_TEXT =
			"When Jack Garland enters the field, name 1 Job.[[br]]"
			+ "At the end of each of your turns, choose 1 Forward with the named Job. "
			+ "Remove it from the game.";

	private static final String NAMED_JOB_REMOVE =
			"choose 1 Forward with the named Job. Remove it from the game.";

	/** Jack Garland on P2's field, with two P1 Forwards to pick between: a Knight and a Thief. */
	private static MainWindow jackGarlandBoard() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeJobForwardWithAutos("Jack Garland", "Dark", 9000, "Stranger",
				JACK_GARLAND_TEXT));
		placeP1Forward(mw, makeJobCard("Cecil", "Light", "Forward", "Knight"));
		placeP1Forward(mw, makeJobCard("Locke", "Fire", "Forward", "Thief"));
		return mw;
	}

	@Test
	void theJobJackGarlandNamesIsRememberedAgainstHim() {
		needsJobNames();
		MainWindow mw = new MainWindow();
		CardData jg = makeJobForwardWithAutos("Jack Garland", "Dark", 9000, "Stranger",
				JACK_GARLAND_TEXT);
		placeP2Forward(mw, jg);
		placeP1Forward(mw, makeJobCard("Cecil", "Light", "Forward", "Knight"));

		fireAndResolve(mw, () -> mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(jg, false));

		assertEquals("Knight", mw.gameState.getNamedJob(jg),
				"naming a Job used to prompt, log the answer and throw it away");
	}

	@Test
	void theAiNamesAJobFromAcrossTheTable() {
		needsJobNames();
		// The default shortlist is the naming player's own field — right for Bartz, who gains the
		// named Job, and exactly backwards here: it had Jack Garland naming a Job he controlled
		// and removing one of his own Forwards at the end of every turn.
		MainWindow mw = new MainWindow();
		CardData jg = makeJobForwardWithAutos("Jack Garland", "Dark", 9000, "Stranger",
				JACK_GARLAND_TEXT);
		placeP2Forward(mw, jg);
		placeP2Forward(mw, makeJobCard("Ally", "Dark", "Forward", "Knight"));
		placeP1Forward(mw, makeJobCard("Cecil", "Light", "Forward", "Knight"));
		placeP1Forward(mw, makeJobCard("Locke", "Fire", "Forward", "Thief"));

		fireAndResolve(mw, () -> mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(jg, false));

		assertEquals("Thief", mw.gameState.getNamedJob(jg),
				"Knight is on both fields, so naming it would put his own ally in reach");
	}

	@Test
	void withAnEmptyBoardAcrossTheTableTheAiNamesFromTheOpponentsBreakZone() {
		needsJobNames();
		MainWindow mw = new MainWindow();
		CardData jg = makeJobForwardWithAutos("Jack Garland", "Dark", 9000, "Stranger",
				JACK_GARLAND_TEXT);
		placeP2Forward(mw, jg);
		CardData buried = makeJobCard("Cecil", "Light", "Forward", "Knight");
		mw.gameState.getIdentity().put(buried, true);
		mw.gameState.getP1BreakZone().add(buried);

		fireAndResolve(mw, () -> mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(jg, false));

		assertEquals("Knight", mw.gameState.getNamedJob(jg),
				"nothing to remove now, but the protection still names what they are likely to play");
	}

	@Test
	void theShortlistPrefersJobsTheNamingPlayerDoesNotShare() {
		assertEquals(List.of("Thief"), NameSelectionDialogs.jobsToNameAgainstOpponent(
				List.of("Knight", "Thief"), List.of("Knight", "Stranger"), List.of()));
	}

	@Test
	void whenEveryJobIsSharedTheShortlistIsStillTheirField() {
		// Worth taking a Forward of theirs at the price of exposing one of yours; naming a Job
		// nobody has would take nothing at all.
		assertEquals(List.of("Knight"), NameSelectionDialogs.jobsToNameAgainstOpponent(
				List.of("Knight"), List.of("Knight"), List.of("Thief")));
	}

	@Test
	void anEmptyOpposingBoardFallsBackToTheirBreakZone() {
		assertEquals(List.of("Thief"), NameSelectionDialogs.jobsToNameAgainstOpponent(
				List.of(), List.of("Knight"), List.of("Knight", "Thief")));
	}

	@Test
	void withNothingToGoOnTheShortlistIsEmptyAndTheWholeVocabularyIsOffered() {
		assertTrue(NameSelectionDialogs.jobsToNameAgainstOpponent(
				List.of(), List.of("Knight"), List.of()).isEmpty());
	}

	@Test
	void theEndOfTurnAbilityRemovesAForwardWithTheJobHeNamed() {
		MainWindow mw = jackGarlandBoard();
		mw.gameState.setNamedJob(mw.p2ForwardCards.get(0), "Knight");

		fireAndResolve(mw, () -> mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false));

		assertTrue(mw.gameState.getP1PermanentRfp().stream().anyMatch(c -> c.name().equals("Cecil")),
				"the Job Knight Forward is the one the named Job points at");
		assertTrue(mw.p1ForwardCards.stream().anyMatch(c -> c.name().equals("Locke")),
				"and the Thief is not eligible to be chosen at all");
	}

	@Test
	void namingADifferentJobPointsTheSameSentenceSomewhereElse() {
		// The whole of "contextually": one text, two boards, and the Job decides the target.
		MainWindow mw = jackGarlandBoard();
		mw.gameState.setNamedJob(mw.p2ForwardCards.get(0), "Thief");

		fireAndResolve(mw, () -> mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false));

		assertTrue(mw.gameState.getP1PermanentRfp().stream().anyMatch(c -> c.name().equals("Locke")));
		assertTrue(mw.p1ForwardCards.stream().anyMatch(c -> c.name().equals("Cecil")));
	}

	@Test
	void withNoJobNamedTheEndOfTurnAbilityTakesNothing() {
		MainWindow mw = jackGarlandBoard();

		fireAndResolve(mw, () -> mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false));

		assertTrue(mw.gameState.getP1PermanentRfp().isEmpty(),
				"an unresolved naming leaves nothing to refer to, and a choose with no filter "
				+ "would take a Forward the card never pointed at");
		assertEquals(2, mw.p1ForwardCards.size());
	}

	@Test
	void theNamedJobDoesNotSurviveLeavingTheField() {
		MainWindow mw = jackGarlandBoard();
		CardData jg = mw.p2ForwardCards.get(0);
		mw.gameState.setNamedJob(jg, "Knight");

		mw.breakP2Forward(0);

		assertNull(mw.gameState.getNamedJob(jg),
				"the named Job is a property of this copy's stay on the field, like its counters");
	}

	@Test
	void theNamedJobIsPerCopyNotPerPlayer() {
		MainWindow mw = new MainWindow();
		CardData first  = makeJobForwardWithAutos("Jack Garland", "Dark", 9000, "Stranger", JACK_GARLAND_TEXT);
		CardData second = makeJobForwardWithAutos("Jack Garland", "Dark", 9000, "Stranger", JACK_GARLAND_TEXT);
		placeP2Forward(mw, first);
		placeP2Forward(mw, second);

		mw.gameState.setNamedJob(first, "Knight");
		mw.gameState.setNamedJob(second, "Thief");

		assertEquals("Knight", mw.gameState.getNamedJob(first));
		assertEquals("Thief", mw.gameState.getNamedJob(second));
	}

	@Test
	void anAbilityThatNamesAJobItselfIsNotAReadBack() {
		// Shadow Lord 17-079L and Xande 27-010L name a Job and spend it in the same sentence.
		// There is nothing recorded to read back at the point those resolve, so the read-back
		// parser has to leave them to the parsers that handle them.
		CardData xande = makeJobForwardWithAutos("Xande", "Dark", 9000, "Mage", "");
		assertNull(ActionResolverState.tryParseNamedJobReference(
				"name 1 Job. All the Forwards with the named Job opponent controls lose all their "
				+ "abilities until the end of the turn.", xande, 0));
	}

	@Test
	void theEndOfTurnAbilityIsNamedAndDescribedByTheJobItReads() {
		CardData jg = makeJobForwardWithAutos("Jack Garland", "Dark", 9000, "Stranger", JACK_GARLAND_TEXT);
		assertEquals("NamedJobReference", ActionResolver.matchedPatternName(NAMED_JOB_REMOVE, jg));
		assertEquals("NamedJob(ChooseCharacter / RemoveFromGame)",
				ActionResolver.fullDescription(NAMED_JOB_REMOVE, jg));
	}

	// =========================================================================================
	// Cloud of Darkness 10-028L: "When Cloud of Darkness attacks, each player selects up to 2
	// active Characters he/she controls (select as many as possible). Dull them and Freeze them."
	//
	// Symmetric, and it costs its own controller too. "(select as many as possible)" is what makes
	// the count mandatory: neither player may decline by selecting none, so the prompt asks for
	// exactly min(2, what they have active) rather than offering an "up to" bar.
	// =========================================================================================

	private static final String CLOUD_OF_DARKNESS_ATTACK =
			"each player selects up to 2 active Characters he/she controls "
			+ "(select as many as possible). Dull them and Freeze them.";

	@Test
	void theAttackTriggerCostsTheAttackersOwnSideToo() {
		// Asserted from the AI's half of the selection. The other half goes through the in-place
		// board selection every "each player" effect uses, which needs a click to answer and so
		// cannot run headless — the opposing Forward here is left dull to keep it out of the pool.
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Cloud of Darkness", "Ice", 4, 8000));
		placeP2Forward(mw, makeForward("Ally", "Ice", 3, 7000));
		placeP1Forward(mw, makeForward("Theirs", "Fire", 3, 7000));
		mw.p1ForwardStates.set(0, CardState.DULL);
		mw.p2ForwardStates.set(0, CardState.ACTIVE);
		mw.p2ForwardStates.set(1, CardState.ACTIVE);

		resolveAsP2(mw, CLOUD_OF_DARKNESS_ATTACK, mw.p2ForwardCards.get(0));

		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "his own side pays too");
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(1));
		assertTrue(mw.p2ForwardFrozen.get(0), "dull and Freeze, not dull alone");
		assertTrue(mw.p2ForwardFrozen.get(1));
		assertFalse(mw.p1ForwardFrozen.get(0), "and the dull Forward across the table was never eligible");
	}

	@Test
	void alreadyDullCharactersAreNotInThePool() {
		// "active" is a filter on the pool, not decoration: a second attack in the same turn must
		// not find the Characters the first one already dulled.
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Cloud of Darkness", "Ice", 4, 8000));
		placeP2Forward(mw, makeForward("Ally", "Ice", 3, 7000));
		mw.p2ForwardStates.set(0, CardState.DULL);
		mw.p2ForwardStates.set(1, CardState.ACTIVE);

		resolveAsP2(mw, CLOUD_OF_DARKNESS_ATTACK, mw.p2ForwardCards.get(0));

		assertFalse(mw.p2ForwardFrozen.get(0), "the dull one was never eligible to be selected");
		assertTrue(mw.p2ForwardFrozen.get(1));
	}

	@Test
	void backupsCountAsCharactersHere() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Cloud of Darkness", "Ice", 4, 8000));
		mw.p2ForwardStates.set(0, CardState.DULL);          // attacking, so out of the pool
		mw.p2BackupCards[0]  = makePlainBackup("Sage", "Ice", 2);
		mw.p2BackupStates[0] = CardState.ACTIVE;

		resolveAsP2(mw, CLOUD_OF_DARKNESS_ATTACK, mw.p2ForwardCards.get(0));

		assertEquals(CardState.DULL, mw.p2BackupStates[0], "\"Characters\"" + " reaches the Backup row");
	}

	// =========================================================================================
	// Xande 10-008L: "When Xande enters the field, choose up to 1 Fire Forward of cost 1 and up to
	// 1 Fire Forward of cost 3 in your Break Zone. Play them onto the field."
	//
	// Two pools out of one Break Zone, each with its own cost. The choose grammar reads one filter
	// per sentence, so it took the first pick and left the second's cost with nothing to attach
	// to: Xande played the cost-1 Forward and the cost-3 pick was never offered.
	// =========================================================================================

	private static final String XANDE_REVIVE =
			"choose up to 1 Fire Forward of cost 1 and up to 1 Fire Forward of cost 3 "
			+ "in your Break Zone. Play them onto the field.";

	/** A Fire Forward of {@code cost} in P2's Break Zone. */
	private static CardData buriedFireForward(MainWindow mw, String name, int cost) {
		CardData c = makeForward(name, "Fire", cost, 5000);
		mw.gameState.getIdentity().put(c, false);
		mw.gameState.getP2BreakZone().add(c);
		return c;
	}

	@Test
	void xandeTakesOneOfEachCost() {
		MainWindow mw = new MainWindow();
		CardData one   = buriedFireForward(mw, "Cheap", 1);
		CardData three = buriedFireForward(mw, "Dear", 3);

		resolveAsP2(mw, XANDE_REVIVE, makeForward("Xande", "Fire", 8, 9000));

		assertEquals(2, mw.p2ForwardCards.size(), "both picks are played, not just the first");
		assertTrue(mw.p2ForwardCards.contains(one));
		assertTrue(mw.p2ForwardCards.contains(three));
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

	@Test
	void aCostTheSentenceDoesNotNameStaysBuried() {
		MainWindow mw = new MainWindow();
		buriedFireForward(mw, "Cheap", 1);
		CardData two = buriedFireForward(mw, "Middling", 2);

		resolveAsP2(mw, XANDE_REVIVE, makeForward("Xande", "Fire", 8, 9000));

		assertEquals(1, mw.p2ForwardCards.size());
		assertTrue(mw.gameState.getP2BreakZone().contains(two), "cost 1 and cost 3, and nothing else");
	}

	@Test
	void eitherHalfMayComeUpEmpty() {
		// Both picks are "up to", so a Break Zone answering only one of them still plays that one.
		MainWindow mw = new MainWindow();
		CardData three = buriedFireForward(mw, "Dear", 3);

		resolveAsP2(mw, XANDE_REVIVE, makeForward("Xande", "Fire", 8, 9000));

		assertEquals(List.of(three), mw.p2ForwardCards);
	}

	// =========================================================================================
	// Rufus 15-140S: "When Rufus enters the field, you may pay 《Ice》《Ice》《Lightning》《Lightning》
	// 《2》. When you do so, choose any number of Job Member of the Turks with different names in
	// your Break Zone. Play them onto the field."
	//
	// "with different names" says which cards may be taken together, not which are eligible. It
	// is lifted off the choose header and carried to the Break Zone picker as
	// PickGate.DISTINCT_NAMES. Read in place, the Choose pattern's lazy Job arm took it as the
	// tail of the Job name, which no card has, so Rufus's 6 CP played nothing.
	// =========================================================================================

	private static final String RUFUS_PAYOFF =
			"choose any number of Job Member of the Turks with different names in your Break Zone. "
			+ "Play them onto the field.";

	private static CardData rufus15140S() { return makeForward("Rufus", "Ice/Lightning", 4, 8000); }

	@Test
	void rufusChoosesByTheJobAloneUnderADistinctNamesGate() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharactersFromBreakZone(any(TargetSpec.class), any(PickGate.class)))
				.thenReturn(List.of());

		ActionResolver.parse(RUFUS_PAYOFF, rufus15140S()).accept(ctx);

		ArgumentCaptor<TargetSpec> spec = ArgumentCaptor.forClass(TargetSpec.class);
		verify(ctx).selectCharactersFromBreakZone(spec.capture(), eq(PickGate.DISTINCT_NAMES));
		assertEquals("Member of the Turks", spec.getValue().jobFilter(), "the rider is not part of the Job");
		assertEquals(Integer.MAX_VALUE, spec.getValue().maxCount(), "any number");
		assertTrue(spec.getValue().upTo(), "any number is an up-to with no ceiling: none is an answer too");
		assertFalse(spec.getValue().opponentZone(), "your Break Zone");
	}

	@Test
	void anyNumberIsAnUpToOnTheFieldToo() {
		// 11-126R Rosa. Read as a fixed count, "any number" was one the field picker met by taking
		// every eligible card without asking, so her return emptied her controller's field.
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);

		ActionResolver.parse("Choose any number of Characters you control. Return them to their owners' hands. "
				+ "You can only use this ability once per turn.", makeForward("Rosa", "Light", 3, 7000)).accept(ctx);

		verify(ctx).selectCharacters(eq(Integer.MAX_VALUE), eq(true), eq(false), eq(true), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	/** The printed ability, threshold and all. */
	private static final String RUFUS_15_140S_ETF = "Damage 5 -- When Rufus enters the field, you may pay "
			+ "《Ice》《Ice》《Lightning》《Lightning》《2》. When you do so, choose any number of Job Member of the "
			+ "Turks with different names in your Break Zone. Play them onto the field.";

	private static CardData rufus15140SWithAbility() {
		return makeJobForwardWithAutos("Rufus", "Ice/Lightning", 8000, "President", RUFUS_15_140S_ETF);
	}

	/**
	 * Rufus entering P2's field after {@code damage} points, with the 6 CP his offer costs on hand:
	 * four Backups for the Element CP and a card to discard for the rest. Resolves what he queues.
	 */
	private static void rufusEntersP2Field(MainWindow mw, int damage) {
		takeDamage(mw, false, damage);
		for (String e : new String[] {"Ice", "Ice", "Lightning", "Lightning"})
			TestCards.placeP2Backup(mw, makePlainBackup(e + " Aide", e, 2));
		CardData spare = makeForward("Spare", "Fire", 3, 5000);
		mw.gameState.getIdentity().put(spare, false);
		mw.gameState.getP2Hand().add(spare);
		placeP2Forward(mw, rufus15140SWithAbility());
		resolveStack(mw);
	}

	private static boolean anyP2BackupDull(MainWindow mw) {
		for (CardState s : mw.p2BackupStates) if (s == CardState.DULL) return true;
		return false;
	}

	@Test
	void rufusCarriesHisDamageFiveThreshold() {
		assertEquals(5, rufus15140SWithAbility().autoAbilities().get(0).damageThreshold());
	}

	@Test
	void rufusPaysAndPlaysOneOfEachNameThroughTheTrigger() {
		MainWindow mw = new MainWindow();
		CardData rude = makeJobForward("Rude", "Earth", "Member of the Turks");
		seedP2BreakZone(mw,
				makeJobForward("Reno", "Lightning", "Member of the Turks"),
				makeJobForward("Reno", "Lightning", "Member of the Turks"),
				rude);

		rufusEntersP2Field(mw, 5);

		assertTrue(anyP2BackupDull(mw), "the offer was made and paid");
		assertTrue(mw.p2ForwardCards.contains(rude));
		assertEquals(1, mw.p2ForwardCards.stream().filter(c -> c.name().equals("Reno")).count());
	}

	@Test
	void anEmptyBreakZoneMakesNoOffer() {
		// The same board as above save the Break Zone, which holds no Member of the Turks. The AI
		// took the offer above, so what keeps it from paying here is that it was never made.
		MainWindow mw = new MainWindow();
		seedP2BreakZone(mw, makeJobForward("Cloud", "Wind", "SOLDIER"));

		rufusEntersP2Field(mw, 5);

		assertFalse(anyP2BackupDull(mw), "nothing paid");
		assertEquals(1, mw.gameState.getP2Hand().size(), "nothing discarded");
		assertEquals(1, mw.p2ForwardCards.size(), "Rufus alone");
	}

	@Test
	void belowFiveDamageRufusOffersNothing() {
		MainWindow mw = new MainWindow();
		seedP2BreakZone(mw, makeJobForward("Reno", "Lightning", "Member of the Turks"));

		rufusEntersP2Field(mw, 4);

		assertFalse(anyP2BackupDull(mw));
		assertEquals(1, mw.gameState.getP2BreakZone().size(), "Reno stays buried");
	}

	@Test
	void onlyAPayoffThatIsAllEmptyBreakZoneChoiceFindsNothing() {
		MainWindow mw = new MainWindow();
		CardData rufus = rufus15140S();
		AutoAbilityTriggers triggers = mw.autoAbilityTriggers;
		assertTrue(triggers.payoffFindsNothingInBreakZone(RUFUS_PAYOFF, rufus, false), "an empty Break Zone");
		assertFalse(triggers.payoffFindsNothingInBreakZone("draw 1 card", rufus, false),
				"a payoff that is not a Break Zone choice keeps its offer");
		assertFalse(triggers.payoffFindsNothingInBreakZone(RUFUS_PAYOFF + " Draw 1 card.", rufus, false),
				"nor does one with a part that does not need the choice");

		seedP2BreakZone(mw, makeJobForward("Reno", "Lightning", "Member of the Turks"));
		assertFalse(triggers.payoffFindsNothingInBreakZone(RUFUS_PAYOFF, rufus, false));
		assertTrue(triggers.payoffFindsNothingInBreakZone(RUFUS_PAYOFF, rufus, true),
				"P1's own Break Zone is still empty");
	}

	@Test
	void rufusPlaysOneOfEachNameAndLeavesTheSecondCopy() {
		MainWindow mw = new MainWindow();
		CardData cloud = makeJobForward("Cloud", "Wind", "SOLDIER");
		CardData rude  = makeJobForward("Rude", "Earth", "Member of the Turks");
		seedP2BreakZone(mw,
				makeJobForward("Reno", "Lightning", "Member of the Turks"),
				makeJobForward("Reno", "Lightning", "Member of the Turks"),
				rude, cloud);

		resolveAsP2(mw, RUFUS_PAYOFF, rufus15140S());

		assertEquals(2, mw.p2ForwardCards.size(), "one Reno and Rude");
		assertEquals(1, mw.p2ForwardCards.stream().filter(c -> c.name().equals("Reno")).count(),
				"a second Reno shares a name already taken");
		assertTrue(mw.p2ForwardCards.contains(rude));
		assertEquals(2, mw.gameState.getP2BreakZone().size());
		assertTrue(mw.gameState.getP2BreakZone().contains(cloud), "not a Member of the Turks");
	}

	@Test
	void targetSpecReadsRufusesHeaderAsTheChooseChainDoes() {
		TargetSpec spec = ActionResolver.targetSpec(RUFUS_PAYOFF, rufus15140S());
		assertNotNull(spec);
		assertEquals("Member of the Turks", spec.jobFilter());
		assertNotNull(spec.zone());
	}

	@Test
	void theRiderIsDeclinedWhereNoPickerCanHonourIt() {
		// Only the plain play out of one Break Zone threads the gate. Anywhere else the rider would
		// be dropped and the cards chosen unconstrained, which is stronger than printed.
		CardData src = rufus15140S();
		assertNull(ActionResolverChoose.tryParseChooseCharacter("choose up to 2 Job Member of the Turks "
				+ "with different names in your Break Zone. Add them to your hand.", src, 0), "another followup");
		assertNull(ActionResolverChoose.tryParseChooseCharacter(
				"choose 2 Job Member of the Turks with different names. Dull them.", src, 0), "the field");
		assertNull(ActionResolver.targetSpec(
				"choose 2 Job Member of the Turks with different names. Dull them.", src),
				"a field spec cannot carry the rider, so it is not stated without it");
	}

	// =========================================================================================
	// Leslie 16-084R: "At the end of each of your turns, you may give control of Leslie to your
	// opponent." — the drawback half of a Backup whose other ability breaks two of your Forwards.
	//
	// Control transfer existed for the Forward row only, and Leslie is a Backup. A control change
	// is not a zone change, so she keeps her state and her grants; what moves is which side's row
	// she stands in. With the opponent's five slots full there is nowhere to put her, and the
	// transfer is refused rather than dropping her off the board.
	// =========================================================================================

	private static final String LESLIE_GIVE_CONTROL =
			"you may give control of Leslie to your opponent.";

	@Test
	void leslieCrossesToTheOtherBackupRow() {
		MainWindow mw = new MainWindow();
		CardData leslie = makePlainBackup("Leslie", "Earth", 6);
		mw.gameState.getIdentity().put(leslie, true);
		mw.p1BackupCards[0]  = leslie;
		mw.p1BackupStates[0] = CardState.DULL;

		assertTrue(mw.giveBackupControlToOpponent(leslie));

		assertNull(mw.p1BackupCards[0], "she leaves the row she was in");
		assertEquals(leslie, mw.p2BackupCards[0]);
		assertEquals(CardState.DULL, mw.p2BackupStates[0],
				"a control change is not a zone change, so she arrives as she left");
	}

	@Test
	void withNoRoomAcrossTheTableSheStaysPut() {
		MainWindow mw = new MainWindow();
		CardData leslie = makePlainBackup("Leslie", "Earth", 6);
		mw.gameState.getIdentity().put(leslie, true);
		mw.p1BackupCards[0] = leslie;
		for (int i = 0; i < mw.p2BackupCards.length; i++)
			mw.p2BackupCards[i] = makePlainBackup("Filler " + i, "Ice", 1);

		assertFalse(mw.giveBackupControlToOpponent(leslie),
				"five Backups is the cap, and dropping her would be a silent removal");
		assertEquals(leslie, mw.p1BackupCards[0]);
	}

	@Test
	void theOfferIsDeclinable() {
		// The AI declines every optional effect, which is what the P2 seat answers here.
		MainWindow mw = new MainWindow();
		CardData leslie = makePlainBackup("Leslie", "Earth", 6);
		mw.gameState.getIdentity().put(leslie, false);
		mw.p2BackupCards[0] = leslie;

		resolveAsP2(mw, LESLIE_GIVE_CONTROL, leslie);

		assertEquals(leslie, mw.p2BackupCards[0], "declined, so she has not moved");
		assertNull(mw.p1BackupCards[0]);
	}

	@Test
	void theOfferOnlyAnswersForTheCardThatPrintsIt() {
		assertNull(ActionResolver.parse(LESLIE_GIVE_CONTROL, makePlainBackup("Someone Else", "Earth", 2)),
				"the card offers itself, so a text naming another card is not this");
	}

	// =========================================================================================
	// Gogo 27-099H: "When Gogo enters the field due to your cast, choose 1 auto-ability triggered
	// from your opponent's Forward of cost 4 or less. Gogo triggers the same auto-ability."
	//
	// Gogo has Back Attack and can only be cast during the opponent's turn, which is what puts
	// something on the Stack for him to find. The copy is a second entry above the original, so it
	// resolves first, and the original still resolves for its own controller — he copies, he does
	// not steal.
	//
	// The controller and cost filters are enforced, where the cancel family this borrows its shape
	// from captures the same qualifier and lets it go: a cancel offered too widely only ever
	// removes something, while a copy offered too widely hands its controller an ability the card
	// never reached.
	// =========================================================================================

	private static final String GOGO_MIMIC_TRIGGER =
			"choose 1 auto-ability triggered from your opponent's Forward of cost 4 or less. "
			+ "Gogo triggers the same auto-ability.";

	private static final String THEIR_TRIGGER = "When Theirs attacks, draw 1 card.";

	/** A Forward of {@code cost} carrying the auto abilities parsed from {@code text}. */
	private static CardData makeCostedAutoForward(String name, String element, int cost, String text) {
		return new CardData(null, name, element, cost, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	/** P1's Forward of {@code theirCost} with its trigger already on the Stack, and Gogo on P2's field. */
	private static MainWindow gogoBoard(int theirCost) {
		MainWindow mw = new MainWindow();
		CardData theirs = makeCostedAutoForward("Theirs", "Fire", theirCost, THEIR_TRIGGER);
		placeP1Forward(mw, theirs);
		placeP2Forward(mw, makeForward("Gogo", "Water", 4, 5000));
		mw.gameState.pushStack(new StackEntry(theirs, null, theirs.autoAbilities().get(0), true,
				0, false, null, false, false, 0, 0));
		return mw;
	}

	@Test
	void gogoPutsASecondCopyOfTheirTriggerOnTheStack() {
		MainWindow mw = gogoBoard(4);

		resolveAsP2(mw, GOGO_MIMIC_TRIGGER, mw.p2ForwardCards.get(0));

		assertEquals(2, mw.gameState.getStack().size(), "the original is left alone");
		StackEntry copy = mw.gameState.getStack().get(1);
		assertEquals("Gogo", copy.source().name(), "triggered from Gogo, not from their Forward");
		assertFalse(copy.isP1(), "and controlled by Gogo's controller");
		assertEquals(mw.gameState.getStack().get(0).autoAbility().effectText(),
				copy.autoAbility().effectText());
	}

	@Test
	void aForwardOverTheCostIsNotOffered() {
		MainWindow mw = gogoBoard(5);

		resolveAsP2(mw, GOGO_MIMIC_TRIGGER, mw.p2ForwardCards.get(0));

		assertEquals(1, mw.gameState.getStack().size(), "cost 5 is past " + "\"cost 4 or less\"");
	}

	@Test
	void gogoWillNotCopyHisOwnSidesTrigger() {
		MainWindow mw = new MainWindow();
		CardData mine = makeCostedAutoForward("Mine", "Water", 3, THEIR_TRIGGER);
		placeP2Forward(mw, mine);
		placeP2Forward(mw, makeForward("Gogo", "Water", 4, 5000));
		mw.gameState.pushStack(new StackEntry(mine, null, mine.autoAbilities().get(0), false,
				0, false, null, false, false, 0, 0));

		resolveAsP2(mw, GOGO_MIMIC_TRIGGER, mw.p2ForwardCards.get(1));

		assertEquals(1, mw.gameState.getStack().size(), "\"your opponent's\"" + " is enforced, not decorative");
	}

	@Test
	void withAnEmptyStackGogoFindsNothingToCopy() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Gogo", "Water", 4, 5000));

		resolveAsP2(mw, GOGO_MIMIC_TRIGGER, mw.p2ForwardCards.get(0));

		assertTrue(mw.gameState.getStack().isEmpty());
	}

	// =========================================================================================
	// Lann 10-017R: "When Lann enters the field, choose 1 Monster that is also a Forward. Until the
	// end of the turn, it gains +5000 power and Brave."
	//
	// "Monster that is also a Forward" is a pool, not a card kind — a Monster only belongs to it
	// while some effect has made it a Forward for the turn. The choose grammar could not read the
	// phrase at all, so the choice failed and the trailing sentence was left for a find()-based
	// parser to claim: Relm 24-107L's "It gains +2000 power until the end of the turn" was read as a
	// self-boost, and lent the power to Relm instead of to the Monster she chose.
	// =========================================================================================

	private static final String LANN_ETF =
			"choose 1 Monster that is also a Forward. "
			+ "Until the end of the turn, it gains +5000 power and Brave.";

	@Test
	void lannBoostsAMonsterThatIsAlsoAForward() {
		MainWindow mw = new MainWindow();
		placeP2Monster(mw, "Chocobo", true);

		resolveAsP2(mw, LANN_ETF, makeForward("Lann", "Fire", 2, 5000));

		assertEquals(5000, mw.p2MonsterPowerBoost.get(mw.p2MonsterCards.get(0)),
				"the boost goes to the Monster the choice named");
	}

	@Test
	void aPlainMonsterIsNotInThePool() {
		// The qualifier is the whole filter: a Monster nothing has made a Forward is not one.
		MainWindow mw = new MainWindow();
		CardData mon = placeP2Monster(mw, "Chocobo", false);

		resolveAsP2(mw, LANN_ETF, makeForward("Lann", "Fire", 2, 5000));

		assertNull(mw.p2MonsterPowerBoost.get(mon), "nothing was eligible, so nothing was boosted");
	}

	@Test
	void theSameSentenceNoLongerLendsThePowerToTheCardThatPrintsIt() {
		// Relm 24-107L's action ability, the shape this fix was found through.
		MainWindow mw = new MainWindow();
		placeP2Monster(mw, "Chocobo", true);
		CardData relm = makeForward("Relm", "Water", 3, 5000);
		placeP2Forward(mw, relm);

		resolveAsP2(mw, "Choose 1 Monster that is also a Forward. "
				+ "It gains +2000 power until the end of the turn.", relm);

		assertEquals(2000, mw.p2MonsterPowerBoost.get(mw.p2MonsterCards.get(0)));
		assertEquals(0, mw.p2ForwardPowerBoost.get(0), "Relm kept the power she was lending out");
	}

	// =========================================================================================
	// Airborne Trooper 9-024C: "When a Forward other than Airborne Trooper enters your field,
	// Airborne Trooper loses all its abilities until the end of the turn."
	//
	// Every other printing of the sentence is a choose followup whose "it" is the card the choice
	// named. This one names its own card and has no choice in front of it, so it needs the
	// self-addressed form — and the followup printings must keep reaching the followup chain.
	// =========================================================================================

	private static final String TROOPER_SELF_STRIP =
			"Airborne Trooper loses all its abilities until the end of the turn.";

	@Test
	void theTrooperStripsItself() {
		MainWindow mw = new MainWindow();
		CardData trooper = makeForward("Airborne Trooper", "Ice", 3, 8000);
		placeP2Forward(mw, trooper);

		resolveAsP2(mw, TROOPER_SELF_STRIP, trooper);

		assertTrue(mw.lostAbilitiesCards.contains(trooper));
	}

	@Test
	void theSelfStripOnlyAnswersForTheCardThatPrintsIt() {
		assertNull(ActionResolver.parse(TROOPER_SELF_STRIP, makeForward("Someone Else", "Ice", 3, 7000)),
				"a text naming another card is a followup pronoun's business, not this");
	}

	// =========================================================================================
	// Exdeath 3-100L: "When Exdeath attacks, all Characters opponent controls lose their Jobs until
	// the end of the turn." — the corpus's only Job removal.
	//
	// A card with no Job answers no Job filter, which is what Job removal is for: the Job-gated
	// buffs, searches and counts across the table stop seeing their subjects for the turn.
	// =========================================================================================

	private static final String EXDEATH_ATTACK =
			"all Characters opponent controls lose their Jobs until the end of the turn.";

	@Test
	void exdeathStripsTheJobsAcrossTheTable() {
		MainWindow mw = new MainWindow();
		CardData theirs = makeJobCard("Cecil", "Light", "Forward", "Knight");
		placeP1Forward(mw, theirs);
		CardData mine = makeJobCard("Ally", "Lightning", "Forward", "Knight");
		placeP2Forward(mw, mine);
		assertTrue(mw.meetsJobOrCardNameFilter(theirs, "Knight", null));

		resolveAsP2(mw, EXDEATH_ATTACK, makeForward("Exdeath", "Lightning", 5, 9000));

		assertFalse(mw.meetsJobOrCardNameFilter(theirs, "Knight", null),
				"a Job filter passes over a card that has lost its Jobs");
		assertTrue(mw.meetsJobOrCardNameFilter(mine, "Knight", null),
				"and his own side keeps theirs");
	}

	// =========================================================================================
	// Man in Black 17-096H: "choose 1 Summon in your Break Zone. Remove it from the game. You can
	// cast it at any time you could normally cast it."
	//
	// The reprint adds "During this game," where the original leaves the duration unsaid, and the
	// pattern required the phrase — so the original dropped the permission and only removed the
	// Summon. Both mean the same thing: a permission with no end lasts the game.
	// =========================================================================================

	@Test
	void bothPrintingsOfManInBlackReadTheSame() {
		CardData mib = makeForward("Man in Black", "Lightning", 5, 9000);
		String original = "choose 1 Summon in your Break Zone. Remove it from the game. "
				+ "You can cast it at any time you could normally cast it.";
		String reprint = "choose 1 Summon in your Break Zone. Remove it from the game. "
				+ "During this game, you can cast it at any time you could normally cast it.";

		assertEquals("ChooseSummonsFromBzCastable", ActionResolver.fullDescription(reprint, mib));
		assertEquals("ChooseSummonsFromBzCastable", ActionResolver.fullDescription(original, mib));
	}

	@Test
	void aTurnScopedPermissionIsStillTurnScoped() {
		// The safeguard on making the duration optional: "this turn" is a different card's effect,
		// and only the end anchor keeps the game-long reading off it.
		assertFalse(ActionResolverPatterns.CHOOSE_SUMMONS_FROM_BZ_GAME_IMPLICIT.matcher(
				"choose 1 Summon in your Break Zone. Remove it from the game. "
				+ "You can cast it at any time you could normally cast it this turn.").matches(),
				"a game-long reading must not swallow a turn-scoped permission");
	}

	// =========================================================================================
	// Kain 15-048L: "At the end of each of your turns, if you don't have a 《C》, your opponent
	// gains control of Kain." — the drawback on a 2-cost 8000-power Forward.
	// =========================================================================================


	@Test
	void kainChangesHandsWithNoCrystalHeld() {
		MainWindow mw = new MainWindow();
		CardData kain = makeForward("Kain", "Wind", 2, 8000);
		placeP2Forward(mw, kain);

		resolveAsP2(mw, KAIN_CRYSTAL_CHECK, kain);

		assertTrue(mw.p1ForwardCards.contains(kain), "he crosses the table");
		assertTrue(mw.p2ForwardCards.isEmpty());
	}

	@Test
	void aCrystalKeepsHim() {
		MainWindow mw = new MainWindow();
		CardData kain = makeForward("Kain", "Wind", 2, 8000);
		placeP2Forward(mw, kain);
		mw.gameState.addP2Crystals(1);

		resolveAsP2(mw, KAIN_CRYSTAL_CHECK, kain);

		assertTrue(mw.p2ForwardCards.contains(kain));
		assertTrue(mw.p1ForwardCards.isEmpty());
	}

	// =========================================================================================
	// Number 24 20-036H: "At the end of each of your turns, if 3 or more Barrier Counters are
	// placed on Number 24, dull Number 24." — the cost of the shield his other abilities build.
	//
	// Counters are held per copy, so the count is asked of the card that printed the sentence
	// rather than of its name.
	// =========================================================================================

	private static final String NUMBER_24_BARRIER_DULL =
			"if 3 or more Barrier Counters are placed on Number 24, dull Number 24.";

	@Test
	void theThirdBarrierCounterDullsHim() {
		MainWindow mw = new MainWindow();
		CardData n24 = makeForward("Number 24", "Ice", 3, 9000);
		placeP2Forward(mw, n24);
		mw.p2ForwardStates.set(0, CardState.ACTIVE);
		mw.gameState.placeCounters(n24, "Barrier", 3);

		resolveAsP2(mw, NUMBER_24_BARRIER_DULL, n24);

		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0));
	}

	@Test
	void twoBarrierCountersAreNotEnough() {
		MainWindow mw = new MainWindow();
		CardData n24 = makeForward("Number 24", "Ice", 3, 9000);
		placeP2Forward(mw, n24);
		mw.p2ForwardStates.set(0, CardState.ACTIVE);
		mw.gameState.placeCounters(n24, "Barrier", 2);

		resolveAsP2(mw, NUMBER_24_BARRIER_DULL, n24);

		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0));
	}

	@Test
	void theCounterGateReadsTheCopyThatPrintsIt() {
		// Counters are held by identity, so a second Number 24's three Barriers are not this
		// one's. The uniqueness rule keeps two copies off one field, so the other copy is simply
		// a card that is not on it — which is the same question asked more cheaply.
		MainWindow mw = new MainWindow();
		CardData onField  = makeForward("Number 24", "Ice", 3, 9000);
		CardData elsewhere = makeForward("Number 24", "Ice", 3, 9000);
		placeP2Forward(mw, onField);
		mw.p2ForwardStates.set(0, CardState.ACTIVE);
		mw.gameState.placeCounters(elsewhere, "Barrier", 3);

		resolveAsP2(mw, NUMBER_24_BARRIER_DULL, onField);

		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0),
				"the counters belong to the other copy, not to the one resolving");
	}

	// =========================================================================================
	// Exdeath's Job removal, read at the points that do not go through the board's Job filter.
	//
	// Roughly a dozen places ask "does this card have Job X?" by calling CardFilters.meetsJobFilter
	// straight, rather than through MainWindow's wrapper — the field grants among them, which are
	// records holding a filter with no way to reach the board. Each is now handed the fact, the way
	// each was already handed the resolved trait set for the same reason: what a card is printed
	// with is not what it currently has, and only the caller can tell the two apart.
	// =========================================================================================

	/** P2's Exdeath, and P1 holding a Job Knight Forward plus whatever {@code theirs} adds. */
	private static MainWindow exdeathBoard(CardData... theirs) {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Exdeath", "Lightning", 5, 9000));
		for (CardData c : theirs) {
			if (c.isBackup()) {
				mw.gameState.getIdentity().put(c, true);
				for (int i = 0; i < mw.p1BackupCards.length; i++)
					if (mw.p1BackupCards[i] == null) { mw.p1BackupCards[i] = c; break; }
			} else {
				placeP1Forward(mw, c);
			}
		}
		return mw;
	}

	private static void exdeathAttacks(MainWindow mw) {
		resolveAsP2(mw, EXDEATH_ATTACK, mw.p2ForwardCards.get(0));
	}

	@Test
	void aJobKeyedFieldGrantStopsApplyingToAStrippedForward() {
		// Ovelia 1-156C: "The Job Knight Forwards you control gain +1000 power." Their own Backup,
		// their own Knight — and Exdeath attacking is exactly when that 1000 decides a trade.
		CardData knight = makeJobCard("Cecil", "Light", "Forward", "Knight");
		MainWindow mw = exdeathBoard(knight,
				makeBackupWithPowerGrant("Ovelia", "Light",
						"The Job Knight Forwards you control gain +1000 power."));
		assertEquals(8000, mw.effectiveP1ForwardPower(0), "the grant is live to begin with");

		exdeathAttacks(mw);

		assertEquals(7000, mw.effectiveP1ForwardPower(0),
				"no Job, so the Job-keyed grant no longer reaches it");
	}

	@Test
	void aGrantKeyedOnSomethingElseIsUntouched() {
		// The counterweight: Job removal is not ability removal. A grant that never asked about
		// Jobs keeps applying.
		CardData knight = makeJobCard("Cecil", "Light", "Forward", "Knight");
		MainWindow mw = exdeathBoard(knight,
				makeBackupWithPowerGrant("Anonymous", "Light",
						"The Forwards you control gain +1000 power."));

		exdeathAttacks(mw);

		assertEquals(8000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void aJobKeyedCpGrantStopsCoveringAStrippedBackup() {
		// BackupCpGrant is the one that reaches the payment dialogs, which hold no board at all and
		// are handed a lookup instead.
		CardData knightBackup = makeJobCard("Agrias", "Light", "Backup", "Knight");
		MainWindow mw = exdeathBoard(knightBackup);
		BackupCpGrant grant = new BackupCpGrant("Knight", null, null, null);
		assertTrue(grant.appliesTo(knightBackup, mw.jobsNow(knightBackup)));

		exdeathAttacks(mw);

		assertFalse(grant.appliesTo(knightBackup, mw.jobsNow(knightBackup)),
				"a stripped Backup is outside a Job-keyed CP grant");
	}

	@Test
	void theStrippingLastsOnlyTheTurn() {
		CardData knight = makeJobCard("Cecil", "Light", "Forward", "Knight");
		MainWindow mw = exdeathBoard(knight,
				makeBackupWithPowerGrant("Ovelia", "Light",
						"The Job Knight Forwards you control gain +1000 power."));
		exdeathAttacks(mw);
		assertEquals(7000, mw.effectiveP1ForwardPower(0));

		mw.turnPhases().runEndPhase(false, () -> { });

		assertFalse(mw.jobsStripped(knight), "the Jobs come back when the turn ends");
		assertEquals(8000, mw.effectiveP1ForwardPower(0));
	}

	// =========================================================================================
	// Vayne 28-117H: "When Vayne is put from the field into the Break Zone, during this turn, your
	// opponent cannot cast any cards."
	//
	// The corpus's only total cast prohibition, and turn-scoped state rather than a field ability
	// for a reason the wording forces: Vayne states it on his way into the Break Zone, so the card
	// is gone before the ban applies and there is nothing on the field left to read it off.
	//
	// Enforced at the cast gate every path already consults — the one that answers the two-card cap
	// — ahead of the count, because a ban applies whether or not anything has been cast yet.
	// =========================================================================================

	private static final String VAYNE_CAST_BAN =
			"During this turn, your opponent cannot cast any cards.";

	@Test
	void vayneShutsTheOpponentOutOfCastingForTheTurn() {
		MainWindow mw = new MainWindow();
		assertFalse(mw.p1CastLimitReached(), "nothing bars P1 to begin with");

		resolveAsP2(mw, VAYNE_CAST_BAN, makeForward("Vayne", "Dark", 4, 9000));

		assertTrue(mw.p1CastLimitReached(), "the ban binds the resolving player's opponent");
		assertFalse(mw.p2CastLimitReached(), "and only them — Vayne's own controller still may cast");
	}

	@Test
	void theBanAppliesBeforeAnythingHasBeenCast() {
		MainWindow mw = new MainWindow();
		resolveAsP2(mw, VAYNE_CAST_BAN, makeForward("Vayne", "Dark", 4, 9000));

		assertEquals(0, mw.p1Turn.cardsCastThisTurn);
		assertTrue(mw.p1CastLimitReached(),
				"it is a ban, not a cap — the two-card count never enters into it");
	}

	@Test
	void theBanEndsWithTheTurn() {
		MainWindow mw = new MainWindow();
		resolveAsP2(mw, VAYNE_CAST_BAN, makeForward("Vayne", "Dark", 4, 9000));

		mw.turnPhases().runEndPhase(false, () -> { });

		assertFalse(mw.p1CastLimitReached(), "\"during this turn\" ends when the turn does");
	}

	@Test
	void theNarrowerSummonOnlyBanIsNotReadAsThisOne() {
		// 18-106H bans one card type and has a gate of its own; reading it here would ban
		// everything. The two are asserted apart in Sol's own section.
		MainWindow mw = new MainWindow();
		resolveAsP2(mw, "During this turn, your opponent cannot cast Summons.",
				makeForward("Probe", "Dark", 4, 9000));

		assertFalse(mw.p1CastLimitReached(), "the Summon ban must not reach the total-ban gate");
	}

	// =========================================================================================
	// Auron 22-001R: "When Auron enters the field, choose 1 Forward. During this turn, the next
	// damage dealt to it by your opponent's Summons or abilities becomes 0 instead."
	//
	// The unqualified shield already existed; this one is scoped to the opposing player's effects,
	// which means combat damage neither is stopped by it nor spends it. Its own set rather than a
	// flag on the existing one: a shield spent by the wrong kind of damage is a shield that was
	// never there.
	// =========================================================================================

	private static final String AURON_SHIELD =
			"choose 1 Forward. During this turn, the next damage dealt to it by your opponent's "
			+ "Summons or abilities becomes 0 instead.";

	/** One P2 Forward carrying Auron's shield, with P1 set up as the resolving opponent. */
	private static MainWindow auronShielded() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Guarded", "Fire", 3, 7000));
		resolveAsP2(mw, AURON_SHIELD, makeForward("Auron", "Fire", 2, 0));
		return mw;
	}

	@Test
	void auronsShieldStopsTheOpponentsAbilityDamage() {
		MainWindow mw = auronShielded();
		mw.currentAbilitySource = makeForward("Attacker", "Fire", 3, 7000);
		mw.currentAbilitySourceIsP1 = true;

		assertEquals(0, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 9000, true, false),
				"ability damage from across the table is what it answers");
		assertEquals(9000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 9000, true, false),
				"and it is a one-shot");
	}

	@Test
	void combatDamageNeitherPassesThroughItNorSpendsIt() {
		MainWindow mw = auronShielded();

		assertEquals(9000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 9000, false, false),
				"combat damage is not what the printing names");

		mw.currentAbilitySource = makeForward("Attacker", "Fire", 3, 7000);
		mw.currentAbilitySourceIsP1 = true;
		assertEquals(0, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 9000, true, false),
				"so the shield is still there for the ability that follows");
	}

	@Test
	void theShieldIgnoresItsOwnControllersAbilities() {
		MainWindow mw = auronShielded();
		mw.currentAbilitySource = makeForward("Friendly", "Fire", 3, 7000);
		mw.currentAbilitySourceIsP1 = false;   // same side as the shielded Forward

		assertEquals(9000, mw.modifyIncomingDamage(false, ForwardTarget.CardZone.FORWARD, 0, 9000, true, false),
				"\"your opponent's\" is half the sentence");
	}

	@Test
	void theUnqualifiedShieldIsStillReadAsItsOwnThing() {
		assertEquals("ChooseCharacter / ShieldNextDmgZero",
				ActionResolver.fullDescription(
						"choose 1 Forward. During this turn, the next damage dealt to it becomes 0 instead.",
						makeForward("Probe", "Fire", 2, 0)),
				"the source-scoped pattern must not swallow the printing it was split off from");
	}

	// =========================================================================================
	// Behemoth 24-084R: "When Behemoth is put from the field into the Break Zone, choose 1 Forward
	// you control. Until the end of the turn, it gains "If this Forward deals damage to your
	// opponent other than by its ability, the damage becomes 2 instead.""
	//
	// The choose half already worked; the grant behind it was read as "?" and did nothing. The
	// quoted ability is stored verbatim, so the reader sees exactly what a printing of it would
	// say — including the "this Forward" self-reference, which is how a granted ability names its
	// holder.
	//
	// "other than by its ability" is the half that needed new machinery: every other printing of
	// this replacement covers ability damage as well as combat, so the qualifier had to become
	// something the reader reports rather than something the caller could infer.
	// =========================================================================================

	private static final String BEHEMOTH_GRANT =
			"choose 1 Forward you control. Until the end of the turn, it gains \"If this Forward "
			+ "deals damage to your opponent other than by its ability, the damage becomes 2 instead.\"";

	@Test
	void behemothsGrantDoublesTheChosenForwardsCombatDamage() {
		MainWindow mw = new MainWindow();
		CardData ally = makeForward("Ally", "Lightning", 3, 7000);
		placeP2Forward(mw, ally);
		assertEquals(1, mw.combatDamagePointsToOpponent(ally), "one point before the grant");

		resolveAsP2(mw, BEHEMOTH_GRANT, makeForward("Behemoth", "Lightning", 2, 0));

		assertEquals(2, mw.combatDamagePointsToOpponent(ally),
				"the granted replacement is read off the holder, which spells itself \"this Forward\"");
	}

	@Test
	void theGrantLeavesTheChosenForwardsOwnAbilityDamageAlone() {
		MainWindow mw = new MainWindow();
		CardData ally = makeForward("Ally", "Lightning", 3, 7000);
		placeP2Forward(mw, ally);

		resolveAsP2(mw, BEHEMOTH_GRANT, makeForward("Behemoth", "Lightning", 2, 0));

		assertNull(mw.abilityDamageToOpponentOverride(ally),
				"\"other than by its ability\" is what keeps this off the ability path");
	}

	@Test
	void theGrantEndsWithTheTurn() {
		MainWindow mw = new MainWindow();
		CardData ally = makeForward("Ally", "Lightning", 3, 7000);
		placeP2Forward(mw, ally);
		resolveAsP2(mw, BEHEMOTH_GRANT, makeForward("Behemoth", "Lightning", 2, 0));

		mw.turnPhases().runEndPhase(false, () -> { });

		assertEquals(1, mw.combatDamagePointsToOpponent(ally));
	}

	@Test
	void aGrantOfAnAbilityNothingReadsIsNotClaimed() {
		String unread = "choose 1 Forward you control. Until the end of the turn, it gains "
				+ "\"This Forward wins the game on the spot.\"";
		assertEquals("ChooseCharacter / ?",
				ActionResolver.fullDescription(unread, makeForward("Probe", "Lightning", 2, 0)),
				"only a quotation the engine honours is claimed; the rest stays visibly unhandled");
	}

	// =========================================================================================
	// Gulool Ja Ja 27-007H: "When Gulool Ja Ja deals damage to a Forward, choose 1 Forward opponent
	// controls other than that Forward. Deal it the same amount of damage. This effect will trigger
	// only once per turn."
	//
	// Two bugs in one card. The "deals damage to a Forward" dispatcher treated Breaktouch as its
	// *fallback* — anything the damaged-card path did not claim was read as "break it" — so Gulool
	// Ja Ja was breaking every Forward he damaged, a Breaktouch he does not print. And the echo
	// itself did nothing: neither of the things the sentence points at is in the text, since "that
	// Forward" is the card just damaged and "the same amount" is how much it took.
	//
	// Both facts belong to the event, so they are substituted into the sentence and the result goes
	// through the ordinary chain — the exclusion becomes a card-name filter, which is the only
	// exclusion the choose grammar has.
	// =========================================================================================


	@Test
	void guloolPassesTheDamageOnInsteadOfBreaking() {
		MainWindow mw = gulool();

		boolean broke = mw.fireBreaktouchForDamage(mw.p1ForwardCards.get(0), true, false,
				ForwardTarget.CardZone.FORWARD, 0, 5000);

		assertFalse(broke, "he prints no Breaktouch");
		assertEquals(2, mw.p2ForwardCards.size(), "so the Forward he damaged is still there");
		assertEquals(0, mw.p2ForwardDamage.get(0), "and takes nothing further");
		assertEquals(5000, mw.p2ForwardDamage.get(1), "the echo lands on the other Forward");
	}

	@Test
	void theEchoFiresOnlyOncePerTurn() {
		MainWindow mw = gulool();
		CardData gulool = mw.p1ForwardCards.get(0);

		mw.fireBreaktouchForDamage(gulool, true, false, ForwardTarget.CardZone.FORWARD, 0, 5000);
		mw.fireBreaktouchForDamage(gulool, true, false, ForwardTarget.CardZone.FORWARD, 0, 5000);

		assertEquals(5000, mw.p2ForwardDamage.get(1), "the second trigger is past the cap");
	}

	@Test
	void realBreaktouchStillBreaks() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeAutoAbilityForward("Tonberry",
				"When Tonberry deals damage to a Forward, break it."));
		placeP2Forward(mw, makeForward("Victim", "Fire", 3, 7000));

		assertTrue(mw.fireBreaktouchForDamage(mw.p1ForwardCards.get(0), true, false,
				ForwardTarget.CardZone.FORWARD, 0, 1000),
				"confining the break to the printings that say so must not lose them");
		assertTrue(mw.p2ForwardCards.isEmpty());
	}

	@Test
	void theEchoIsNamedByTheAmountItDoesNotCarry() {
		// Naming only: the effect has worked since the echo was wired, but the amount is not in
		// the text — it is however much the trigger dealt — so no damage followup claimed the
		// sentence and the ability reported as "ChooseCharacter / ?" in every coverage report.
		assertEquals("ChooseCharacter / DamageSameAmount",
				ActionResolver.fullDescription(
						"choose 1 Forward opponent controls other than that Forward. "
						+ "Deal it the same amount of damage.",
						makeAutoAbilityForward("Gulool Ja Ja", GULOOL_JA_JA_TEXT)));
	}

	@Test
	void theSameFollowupWithoutTheExclusionIsNowResolvedInTheChooseChain() {
		// 23-077H Azul prints the echo off "is dealt damage" and without the exclusion. That used
		// to resolve to nothing and the "?" was the signal; the choose chain now reads it, taking
		// the amount off the entry's xValue the way the excluded form takes it off the trigger.
		//
		// The two stay separate on purpose: the excluded form above is dispatched by
		// AutoAbilityTriggers and resolved by DamageResolver, and is named off the whole sentence
		// because the exclusion is what identifies it. This one is an ordinary choose followup.
		assertEquals("ChooseCharacter / DamageSameAmountDealt",
				ActionResolver.fullDescription(
						"choose up to 1 Forward opponent controls. Deal it the same amount of damage.",
						makeAutoAbilityForward("Azul", "")));
	}

	// =========================================================================================
	// Warrior of Light 10-065L: "When Warrior of Light enters the field, reveal the top 5 cards of
	// your deck. Play as many Job Standard Unit Forwards as you want with a total cost of 5 or less
	// among them onto the field and return the other cards to the bottom of your deck in any order."
	//
	// The only member of the reveal-and-play family capped by a budget rather than a count, so the
	// count cap is left open and the running total does the work — in the dialog's enable rule and
	// in the AI's greedy pick alike.
	// =========================================================================================

	/** A Job Standard Unit Forward of the given cost — what Warrior of Light's budget picks from. */
	private static CardData makeStandardUnitForward(String name, int cost) {
		return new CardData(null, name, "Earth", cost, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				"Standard Unit", null, null, "");
	}

	@Test
	void warriorOfLightsBudgetCapsWhatThePicksAddUpTo() {
		List<CardData> revealed = List.of(
				makeStandardUnitForward("Cheap", 2), makeStandardUnitForward("Mid", 3), makeStandardUnitForward("Dear", 5));
		// The AI takes the dearest that fit, so 5 alone rather than 2 + 3.
		DeckLookDecision d = LookAtDeckDialogs.cpuRevealPlayOntoField(revealed, Integer.MAX_VALUE, 5,
				c -> true, RevealRest.BOTTOM);

		assertEquals(List.of(2), d.toField(), "only the cost-5 card fits the budget");
	}

	@Test
	void thePicksMayBeSeveralCardsWhileTheyFit() {
		List<CardData> revealed = List.of(
				makeStandardUnitForward("Two", 2), makeStandardUnitForward("Three", 3), makeStandardUnitForward("Nine", 9));
		DeckLookDecision d = LookAtDeckDialogs.cpuRevealPlayOntoField(revealed, Integer.MAX_VALUE, 5,
				c -> true, RevealRest.BOTTOM);

		assertEquals(List.of(1, 0), d.toField(),
				"3 then 2 exactly fills the budget; the cost-9 card never could");
	}

	@Test
	void anUnbudgetedRevealIsUnchanged() {
		List<CardData> revealed = List.of(makeStandardUnitForward("A", 9), makeStandardUnitForward("B", 9));
		DeckLookDecision d = LookAtDeckDialogs.cpuRevealPlayOntoField(revealed, 1,
				c -> true, RevealRest.BOTTOM);

		assertEquals(List.of(0), d.toField(), "the count cap still governs where there is no budget");
	}

	// =========================================================================================
	// Curilla 22-097L: "When Curilla enters the field, reveal the top 5 cards of your deck. Play
	// up to 2 Job Knight with a total cost of 4 or less among them onto the field and return the
	// other cards to the bottom of your deck in any order."
	//
	// Warrior of Light's sentence with both caps printed instead of one, so it reads through the
	// same parser and the same primitive rather than a second copy of either. Two things about
	// the wording are what needed widening: the quantifier ("up to 2" beside "as many ... as you
	// want"), and the missing type noun — Curilla says "Job Knight" and stops, where every
	// sibling in this family names a Forward or a Backup.
	//
	// The absent noun is read as "Character". Playing onto the field is what settles it: that is
	// where Forwards, Backups and Monsters go and where a Summon cannot, so "Character" is the
	// narrowest filter faithful to the printed card. Reading it as no filter at all would be the
	// strictly stronger effect, which is the failure this corpus keeps having.
	// =========================================================================================

	private static final String CURILLA_TEXT =
			"If a Job Knight Forward other than Curilla you control is dealt damage less than its "
			+ "power, the damage becomes 0 instead.[[br]]When Curilla enters the field, reveal the "
			+ "top 5 cards of your deck. Play up to 2 Job Knight with a total cost of 4 or less "
			+ "among them onto the field and return the other cards to the bottom of your deck in "
			+ "any order.";

	@Test
	void curillaRevealPlaysUpToTwoKnightsInsideACostBudget() {
		String effectText = CardData.parseAutoAbilities(CURILLA_TEXT).get(0).effectText();

		Consumer<GameContext> fn = ActionResolver.parse(effectText, null);
		assertNotNull(fn, "Expected \"" + effectText + "\" to parse");

		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		verify(ctx).revealTopNPlayUpToJobTypeWithTotalCostOntoFieldRestBottom(5, 2, "Knight", "Character", 4);
	}

	@Test
	void warriorOfLightStillReachesTheSamePrimitiveUncapped() {
		String effectText =
				"reveal the top 5 cards of your deck. Play as many Job Standard Unit Forwards as "
				+ "you want with a total cost of 5 or less among them onto the field and return "
				+ "the other cards to the bottom of your deck in any order.";

		Consumer<GameContext> fn = ActionResolver.parse(effectText, null);
		assertNotNull(fn, "Expected \"" + effectText + "\" to parse");

		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		// The type noun is still read where the card prints one, and "as many as you want" is the
		// absence of a count rather than a count of its own.
		verify(ctx).revealTopNPlayUpToJobTypeWithTotalCostOntoFieldRestBottom(
				5, Integer.MAX_VALUE, "Standard Unit", "Forward", 5);
	}

	@Test
	void curillasCountCapBindsWhereTheBudgetAloneWouldNot() {
		List<CardData> revealed = List.of(
				makeForward("One", "Water", 1, 7000),
				makeForward("Another", "Water", 1, 7000),
				makeForward("Two", "Water", 2, 7000));
		DeckLookDecision d = LookAtDeckDialogs.cpuRevealPlayOntoField(revealed, 2, 4,
				c -> true, RevealRest.BOTTOM);

		assertEquals(List.of(2, 0), d.toField(),
				"all three cost 4 together and would fit the budget; 'up to 2' is what stops the third");
	}

	@Test
	void curillasBudgetStillBindsInsideTheCountCap() {
		List<CardData> revealed = List.of(
				makeForward("Three", "Water", 3, 7000),
				makeForward("AlsoThree", "Water", 3, 7000));
		DeckLookDecision d = LookAtDeckDialogs.cpuRevealPlayOntoField(revealed, 2, 4,
				c -> true, RevealRest.BOTTOM);

		assertEquals(List.of(0), d.toField(),
				"two cards are allowed by count, but 3 + 3 overruns the budget of 4");
	}

	// -----------------------------------------------------------------------------------------
	// Curilla 22-097L's other half: "If a Job Knight Forward other than Curilla you control is
	// dealt damage less than its power, the damage becomes 0 instead."
	//
	// A continuous field ability, so it never reaches ActionResolver.parse() — the field-wide
	// scan in DamageResolver reads it off the board at damage time instead, and a probe reporting
	// parse=false for it says nothing either way. FA_FIELD_DAMAGE_MODIFIER already carried every
	// clause this sentence uses: the Job arm, the "other than <name>" self-exclusion, the "less
	// than its power" source clause and the "becomes 0" outcome. These pin that it is really
	// assembled, since nothing else in the corpus combines all four.
	// -----------------------------------------------------------------------------------------

	private static final String CURILLA_FIELD_TEXT =
			"If a Job Knight Forward other than Curilla you control is dealt damage less than its "
			+ "power, the damage becomes 0 instead.";

	/** A Forward carrying both a Job and the field abilities parsed from {@code text}. */
	private static CardData makeJobFieldAbilityForward(String name, String element, String job, String text) {
		return new CardData(null, name, element, 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				job, null, null, text);
	}

	/** Curilla herself, a fellow Knight, and a Forward of another Job to hold the filter honest. */
	private static MainWindow curillaBoard() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeJobFieldAbilityForward("Curilla", "Water", "Knight", CURILLA_FIELD_TEXT));
		placeP1Forward(mw, makeJobCard("Rosa", "Water", "Forward", "Knight"));
		placeP1Forward(mw, makeJobCard("Bystander", "Water", "Forward", "Thief"));
		return mw;
	}

	@Test
	void curillaNullifiesNonLethalDamageToAFellowKnight() {
		MainWindow mw = curillaBoard();

		assertEquals(0, mw.damageResolver.applyFieldWideDamageModifiers(
				5000, mw.p1ForwardCards.get(1), true, ForwardTarget.CardZone.FORWARD, 1, false),
				"5000 is less than the Knight's 7000 power, so it becomes 0");
	}

	@Test
	void curillaLetsLethalDamageThrough() {
		MainWindow mw = curillaBoard();

		// "less than its power" is the whole condition: damage that would break the Forward is
		// outside it, which is what keeps this a shield rather than an immunity.
		assertEquals(7000, mw.damageResolver.applyFieldWideDamageModifiers(
				7000, mw.p1ForwardCards.get(1), true, ForwardTarget.CardZone.FORWARD, 1, false),
				"damage equal to power is not less than it");
	}

	@Test
	void curillaDoesNotShieldHerself() {
		MainWindow mw = curillaBoard();

		assertEquals(5000, mw.damageResolver.applyFieldWideDamageModifiers(
				5000, mw.p1ForwardCards.get(0), true, ForwardTarget.CardZone.FORWARD, 0, false),
				"'other than Curilla' excludes the printing card from her own protection");
	}

	@Test
	void curillaShieldsKnightsOnly() {
		MainWindow mw = curillaBoard();

		assertEquals(5000, mw.damageResolver.applyFieldWideDamageModifiers(
				5000, mw.p1ForwardCards.get(2), true, ForwardTarget.CardZone.FORWARD, 2, false),
				"a Thief is no Knight");
	}

	// =========================================================================================
	// Noctis 20-078H: "When Noctis is put from the field into the Break Zone, you may put 1
	// Character you control into the Break Zone. When you do so, play Noctis from the Break Zone
	// onto the field dull. Noctis gains +2000 power. (This effect does not end at the end of the
	// turn.)"
	//
	// Dispatched by AutoAbilityTriggers rather than through parse(), because the cost is paid
	// before the payoff resolves — and it worked, except on one side: the Break Zone replay set
	// the dull state for P1 and not for P2, so the same sentence meant two different things
	// depending on who read it.
	// =========================================================================================

	private static final String NOCTIS_20_078H_TEXT =
			"When Noctis enters the field, choose 1 Forward. Until the end of the turn, it gains "
			+ "+2000 power and Brave.[[br]]When Noctis is put from the field into the Break Zone, "
			+ "you may put 1 Character you control into the Break Zone. When you do so, play Noctis "
			+ "from the Break Zone onto the field dull. Noctis gains +2000 power. "
			+ "(This effect does not end at the end of the turn.)";

	@Test
	void noctisTradesACharacterToComeBackDull() {
		MainWindow mw = new MainWindow();
		CardData noctis = makeAutoAbilityForward("Noctis", NOCTIS_20_078H_TEXT);
		placeP2Forward(mw, noctis);
		placeP2Forward(mw, makeForward("Ally", "Earth", 3, 7000));
		resolveStack(mw);   // Noctis's own arrival

		mw.breakP2Forward(0);
		resolveStack(mw);

		assertEquals(1, mw.p2ForwardCards.size());
		assertSame(noctis, mw.p2ForwardCards.get(0), "Noctis came back");
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0),
				"dull, as the text says — the P2 branch used to drop the state");
		assertEquals(2000, mw.permanentPowerBoost.get(noctis),
				"and the boost outlives the turn, so it is the permanent map");
		assertEquals(List.of("Ally"),
				mw.gameState.getP2BreakZone().stream().map(CardData::name).toList(),
				"the Character put into the Break Zone paid for it");
	}

	// =========================================================================================
	// Gogo 24-022H: "When a Category VI Forward other than Gogo you control is put from the field
	// into the Break Zone, add it to your hand. This effect will trigger only once per turn."
	//
	// The salvage twin of Lunafreya 8-132L below, riding the same trigger-card plumbing: "it" is
	// the card whose arrival in the Break Zone fired the trigger, so the effect names no target.
	//
	// The pattern is anchored end to end, and that alone is not what keeps it safe. The sentence is
	// three common words, and parse()'s compound-sentence fallback re-enters parse() with each
	// sentence of a longer ability in turn — so an earlier attempt at this card silently gave
	// 10-127H Citra and 14-073R Muraga Fennes a salvage of the wrong card, with the "choose … in
	// your Break Zone" in front of it dropped. Two things keep it honest now: Citra's selection is
	// read (the choose grammar had no "Summon or Monster" union), and the fallback refuses this
	// sentence outright, which leaves Muraga visibly unimplemented rather than quietly wrong.
	// =========================================================================================

	private static final String GOGO_24_022H_TEXT =
			"When a Category VI Forward other than Gogo you control is put from the field into the "
			+ "Break Zone, add it to your hand. This effect will trigger only once per turn.";

	/** Gogo on P1's Forward row with {@code allies} Category VI Forwards beside him. */
	private static MainWindow gogoBoard(CardData... allies) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeAutoAbilityForward("Gogo", GOGO_24_022H_TEXT));
		for (CardData a : allies) placeP1Forward(mw, a);
		return mw;
	}

	@Test
	void gogoSalvagesTheCategoryVIForwardThatJustBroke() {
		MainWindow mw = gogoBoard(makeCategoryForward("Terra", "Ice", "VI"));

		mw.breakP1Forward(1);

		assertEquals(1, mw.gameState.getP1Hand().size(), "the broken Forward went to hand");
		assertEquals("Terra", mw.gameState.getP1Hand().get(0).name());
		assertTrue(mw.gameState.getP1BreakZone().isEmpty(), "and did not stay in the Break Zone");
	}

	@Test
	void gogoTriggersOnlyOncePerTurn() {
		MainWindow mw = gogoBoard(makeCategoryForward("Terra", "Ice", "VI"),
				makeCategoryForward("Locke", "Ice", "VI"));

		mw.breakP1Forward(1);
		mw.breakP1Forward(1);   // Locke has slid down into the vacated slot

		assertEquals(1, mw.gameState.getP1Hand().size(), "the second break is past the once-per-turn cap");
		assertEquals(1, mw.gameState.getP1BreakZone().size());
		assertEquals("Locke", mw.gameState.getP1BreakZone().get(0).name());
	}

	@Test
	void gogoIgnoresAForwardOutsideHisCategory() {
		MainWindow mw = gogoBoard(makeCategoryForward("Vaan", "Wind", "XII"));

		mw.breakP1Forward(1);

		assertTrue(mw.gameState.getP1Hand().isEmpty(), "the subject names Category VI");
		assertEquals(1, mw.gameState.getP1BreakZone().size());
	}

	@Test
	void aTrailingAddItToYourHandIsNotReadAsGogos() {
		CardData src = makeAutoAbilityForward("Probe", "");

		assertNotNull(ActionResolver.parse("add it to your hand.", src),
				"Gogo's own text is the whole sentence and resolves");
		// Invented wording, deliberately: every printed selection this sentence follows is read
		// now, so the guard has to be shown against a choice the chain genuinely cannot take.
		assertNull(ActionResolver.parse(
				"choose 1 card in the Damage Zone of the player to your left. "
				+ "Add it to your hand.", src),
				"but as the tail of a choose nothing can read, the ability stays unimplemented "
				+ "rather than salvaging the wrong card");
		assertNotNull(ActionResolver.parse(
				"choose 1 Summon or Monster in your Break Zone. Add it to your hand.", src),
				"a choose the chain can read keeps the whole ability, selection included");
		assertNotNull(ActionResolver.parse(
				"choose 1 Forward put in your Break Zone from the field during this turn. "
				+ "Add it to your hand.", src),
				"Muraga Fennes 14-073R was the second half of that: her selection is read now too");
	}

	// =========================================================================================
	// Lunafreya 8-132L: "During your opponent's turn, when a Forward other than Light and Dark you
	// control is put from the field into the Break Zone, you may put Lunafreya into the Break Zone.
	// If you do so, play the Forward placed in the Break Zone onto the field dull."
	//
	// Three gaps. The sentence opens on "During", so it read as a field ability as well as an auto
	// ability; the turn restriction it states up front had no counterpart to yourTurnOnly, which is
	// stated after the effect; and the payoff names the card whose departure fired the trigger,
	// which nothing carried as far as the effect. The trigger card now travels on the batch item —
	// per item rather than in a field, because one break can fire another inside the same batch.
	// =========================================================================================

	private static final String LUNAFREYA_8_132L_TEXT =
			"During your opponent's turn, when a Forward other than Light and Dark you control is "
			+ "put from the field into the Break Zone, you may put Lunafreya into the Break Zone. "
			+ "If you do so, play the Forward placed in the Break Zone onto the field dull.";

	/** A Backup whose auto abilities and field abilities are both parsed from {@code text}. */
	private static CardData makeAutoBackup(String name, String element, String text) {
		return new CardData(null, name, element, 4, 0, "Backup", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text), CardData.parseFieldAbilities(text, "Backup"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	/** Lunafreya on P2's Backup row with a Water Forward beside her, on the turn named by {@code turn}. */
	private static MainWindow lunafreyaBoard(GameState.Player turn) {
		MainWindow mw = new MainWindow();
		advanceTo(mw, turn, GameState.GamePhase.MAIN_1);
		CardData luna = makeAutoBackup("Lunafreya", "Water", LUNAFREYA_8_132L_TEXT);
		mw.gameState.getIdentity().put(luna, false);
		mw.placeP2CardInFirstBackupSlot(luna);
		CardData ally = makeForward("Noctis", "Water", 3, 7000);
		mw.gameState.getIdentity().put(ally, false);
		mw.placeP2CardInForwardZone(ally);
		return mw;
	}

	@Test
	void theTurnRestrictionIsLiftedOffAheadOfTheTrigger() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(LUNAFREYA_8_132L_TEXT);
		assertEquals(1, autos.size());
		AutoAbility aa = autos.get(0);
		assertEquals("put into break zone", aa.trigger());
		assertEquals("a Forward other than Light and Dark you control", aa.triggerCard());
		assertTrue(aa.opponentTurnOnly(), "the \"During your opponent's turn,\" prefix");
		assertTrue(aa.youMay(), "and the offer inside the effect");
		assertTrue(CardData.parseFieldAbilities(LUNAFREYA_8_132L_TEXT, "Backup").isEmpty(),
				"the segment is the auto ability, not also a standing one");
	}

	@Test
	void lunafreyaTradesHerselfForTheBrokenForwardOnTheOpponentsTurn() {
		MainWindow mw = lunafreyaBoard(GameState.Player.P1);
		CardData ally = mw.p2ForwardCards.get(0);

		mw.breakP2Forward(0);
		resolveStack(mw);

		assertEquals(1, mw.p2ForwardCards.size(), "the Forward came straight back");
		assertSame(ally, mw.p2ForwardCards.get(0));
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "dull, as the text says");
		assertNull(mw.p2BackupCards[0], "Lunafreya paid for it with herself");
		assertEquals(1, mw.gameState.getP2BreakZone().size());
		assertEquals("Lunafreya", mw.gameState.getP2BreakZone().get(0).name());
	}

	@Test
	void lunafreyaDoesNothingOnHerControllersOwnTurn() {
		MainWindow mw = lunafreyaBoard(GameState.Player.P2);

		mw.breakP2Forward(0);

		assertTrue(mw.p2ForwardCards.isEmpty(), "the Forward stays broken");
		assertNotNull(mw.p2BackupCards[0], "and Lunafreya is untouched");
		assertEquals(1, mw.gameState.getP2BreakZone().size(), "only the Forward went to the Break Zone");
	}

	@Test
	void lunafreyaIgnoresALightOrDarkForward() {
		MainWindow mw = lunafreyaBoard(GameState.Player.P1);
		CardData light = makeForward("Cecil", "Light", 3, 7000);
		mw.gameState.getIdentity().put(light, false);
		mw.placeP2CardInForwardZone(light);   // idx 1

		mw.breakP2Forward(1);

		assertEquals(1, mw.p2ForwardCards.size(), "the Light Forward is not brought back");
		assertSame(mw.gameState.getP2BreakZone().get(0), light);
		assertNotNull(mw.p2BackupCards[0], "so Lunafreya is not spent either");
	}

	@Test
	void lunafreyaIgnoresTheOpponentsForward() {
		MainWindow mw = lunafreyaBoard(GameState.Player.P1);
		CardData theirs = makeForward("Ardyn", "Water", 3, 7000);
		mw.gameState.getIdentity().put(theirs, true);
		mw.placeCardInForwardZone(theirs);

		mw.breakP1Forward(0);

		assertTrue(mw.p1ForwardCards.isEmpty(), "it stays in its owner's Break Zone");
		assertNotNull(mw.p2BackupCards[0], "\"you control\" — not the Forwards across the table");
	}

	// =========================================================================================
	// Queen 25-037H: "《0》: Choose up to 2 Job Class Zero Cadet Backups. Activate them."
	//
	// A job phrase can name the card type it filters, and the written-job pattern reads only the
	// Forward spelling of that. So "Job Class Zero Cadet Backups" fell through to the bare-job
	// split with the type word still stuck on the end of the Job name — a Job nobody has — and the
	// selection searched the Forward row for it. Nothing was ever chosen and the ability did
	// nothing at all. The type word now comes off the name and decides the rows instead.
	//
	// Eight 3-051R prints the same effect with a control clause after it, which the target
	// alternation ran straight past for the same reason: it stopped only at a full stop.
	// =========================================================================================

	private static final String QUEEN_ABILITY =
			"《0》: Choose up to 2 Job Class Zero Cadet Backups. Activate them. "
			+ "You can only use this ability during your turn and only once per turn.";

	/** A Backup of the given Job on P2's row, dull. */
	private static CardData dullP2JobBackup(MainWindow mw, int slot, String name, String job) {
		CardData c = makeJobCard(name, "Wind", "Backup", job);
		mw.gameState.getIdentity().put(c, false);
		mw.placeP2CardInFirstBackupSlot(c);
		mw.p2BackupStates[slot] = CardState.DULL;
		return c;
	}

	/** Resolves {@code effect} for P2 with two dull Job Class Zero Cadet Backups on the row. */
	private static MainWindow runJobBackupActivation(String effect, String backupJob) {
		MainWindow mw = new MainWindow();
		CardData queen = makeJobCard("Queen", "Wind", "Forward", "Class Zero Cadet");
		mw.gameState.getIdentity().put(queen, false);
		mw.placeP2CardInForwardZone(queen);
		dullP2JobBackup(mw, 0, "Ace",   backupJob);
		dullP2JobBackup(mw, 1, "Cater", backupJob);
		Consumer<GameContext> fn = ActionResolver.parse(effect, queen);
		assertNotNull(fn, "effect should parse: " + effect);
		fn.accept(mw.buildGameContext(false));
		return mw;
	}

	@Test
	void queensAbilityCostsNothingAndIsBoundToHerOwnTurn() {
		ActionAbility ability = CardData.parseActionAbilities(QUEEN_ABILITY).get(0);
		assertEquals(List.of(), ability.cpCost(), "《0》 is a printed cost of nothing");
		assertTrue(ability.yourTurnOnly());
		assertTrue(ability.oncePerTurn());
	}

	@Test
	void queenActivatesTheJobFilteredBackups() {
		MainWindow mw = runJobBackupActivation(
				"Choose up to 2 Job Class Zero Cadet Backups. Activate them.", "Class Zero Cadet");
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[1]);
	}

	@Test
	void theJobStillHasToMatch() {
		MainWindow mw = runJobBackupActivation(
				"Choose up to 2 Job Class Zero Cadet Backups. Activate them.", "Dragoon");
		assertEquals(CardState.DULL, mw.p2BackupStates[0], "a Backup of another Job is not hers to activate");
		assertEquals(CardState.DULL, mw.p2BackupStates[1]);
	}

	@Test
	void theTypeWordInAJobPhraseChoosesTheRow() {
		// The Forward spelling must keep searching the Forward row — the Backups stay dull.
		MainWindow mw = runJobBackupActivation(
				"Choose up to 2 Job Class Zero Cadet Forwards. Activate them.", "Class Zero Cadet");
		assertEquals(CardState.DULL, mw.p2BackupStates[0], "a Forward phrase does not reach the Backup row");
		assertEquals(CardState.DULL, mw.p2BackupStates[1]);

		// "Characters" reaches every row, which is Eight 3-051R's wording.
		MainWindow chars = runJobBackupActivation(
				"Choose up to 3 Job Class Zero Cadet Characters you control. Activate them.", "Class Zero Cadet");
		assertEquals(CardState.ACTIVE, chars.p2BackupStates[0], "and a control clause ends the job phrase");
		assertEquals(CardState.ACTIVE, chars.p2BackupStates[1]);
	}

	// =========================================================================================
	// Lightning 26-098L: "If Lightning forming a party deals damage to your opponent, the damage
	// becomes 2 instead."
	//
	// The damage replacement had a reader, but the subject group absorbs a qualifier whole, so the
	// name check that keeps unread qualifiers out also kept this one out — deliberately, until
	// somebody read it. The party clause is a board state at the moment the damage lands, not a
	// property of the card, so it is taken off the subject and asked of the board.
	// =========================================================================================

	private static final String LIGHTNING_PARTY_DAMAGE =
			"If Lightning forming a party deals damage to your opponent, the damage becomes 2 instead.";

	@Test
	void lightningDealsTwoOnlyWhileSheIsInAParty() {
		MainWindow mw = new MainWindow();
		CardData lightning = makeFieldAbilityCard("Lightning", "Lightning", "Forward", LIGHTNING_PARTY_DAMAGE);
		CardData ally      = makeForward("Snow", "Lightning", 3, 7000);
		placeP1Forward(mw, lightning);
		placeP1Forward(mw, ally);

		assertEquals(1, mw.combatDamagePointsToOpponent(lightning), "attacking alone is not a party");

		mw.p1DeclaredAttackers.add(lightning);
		assertEquals(1, mw.combatDamagePointsToOpponent(lightning), "one declared attacker is still not a party");

		mw.p1DeclaredAttackers.add(ally);
		assertEquals(2, mw.combatDamagePointsToOpponent(lightning), "two of them are");
		assertEquals(1, mw.combatDamagePointsToOpponent(ally), "and the ability is hers, not the party's");
	}

	// =========================================================================================
	// Ifrit, Lord of the Inferno 14-006R: "If your Summon or an ability of a Character you control
	// deals damage to a Forward, the damage increases by 1000 instead."
	//
	// The widest printing of a shape whose every other version names an Element: it filters neither
	// half. Both arms of the pattern now carry their Element optionally, and each is recognised by
	// its own marker group rather than by that Element — reading a missing Element as a missing arm
	// is what would have made this printing boost nothing at all.
	// =========================================================================================

	private static final String IFRIT_LORD_TEXT =
			"If your Summon or an ability of a Character you control deals damage to a Forward, "
			+ "the damage increases by 1000 instead.";

	/** Ifrit on P2's field with a P2 ability resolving against P1's Forward at index 0. */
	private static MainWindow ifritBoardWithP2AbilityResolving(CardData dealer) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Target", "Fire", 3, 9000));
		CardData ifrit = makeFieldAbilityCard("Ifrit, Lord of the Inferno", "Fire", "Forward", IFRIT_LORD_TEXT);
		mw.gameState.getIdentity().put(ifrit, false);
		mw.placeP2CardInForwardZone(ifrit);
		mw.currentAbilitySource    = dealer;
		mw.currentAbilitySourceIsP1 = false;
		return mw;
	}

	@Test
	void ifritBoostsAnyOfHisControllersCharactersAbilities() {
		// A Backup's ability counts: the printing says Character, not Forward.
		MainWindow mw = ifritBoardWithP2AbilityResolving(makeJobCard("Some Backup", "Ice", "Backup", "Scholar"));
		assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 4000, true, false),
				"any Character of his controller's, of any Element");
	}

	@Test
	void ifritDoesNotBoostTheOpponentsAbilities() {
		MainWindow mw = ifritBoardWithP2AbilityResolving(makeForward("Their Caster", "Ice", 3, 7000));
		mw.currentAbilitySourceIsP1 = true;   // P1's own ability, resolving against P1's Forward
		assertEquals(4000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 4000, true, false),
				"the boost is for its controller's side only");
	}

	@Test
	void ifritBoostsHisControllersSummonsToo() {
		MainWindow mw = ifritBoardWithP2AbilityResolving(null);
		mw.currentAbilitySource     = null;
		mw.currentResolutionIsSummon = true;
		mw.currentSummonSource       = makeSummon("Shiva", "Ice", 2, "");
		mw.currentSummonSourceIsP1   = false;

		assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 4000, true, false),
				"the Summon arm names no Element either, so every Summon of his controller's counts");
	}

	// =========================================================================================
	// Meltigemini 8-128R: "The power of Forwards cannot be increased by Summons or abilities."
	//
	// The unscoped twin of a suppression the engine already had. That one names the opponent's
	// Forwards and so is searched for on the opposing side only; this one names no controller at
	// all, so it binds both sides — its own controller's Forwards included — and has to be searched
	// for on both.
	// =========================================================================================

	private static final String MELTIGEMINI_TEXT =
			"The power of Forwards cannot be increased by Summons or abilities.";

	@Test
	void meltigeminiSuppressesPowerBoostsOnBothSides() {
		MainWindow mw = new MainWindow();
		CardData melti = makeFieldAbilityCard("Meltigemini", "Water", "Monster", MELTIGEMINI_TEXT);
		mw.gameState.getIdentity().put(melti, false);
		mw.placeP2CardInMonsterZone(melti);

		assertTrue(mw.oppForwardPowerBoostSuppressedFor(true), "the Forwards across the table");
		assertTrue(mw.oppForwardPowerBoostSuppressedFor(false),
				"and its own controller's, which the opponent-scoped printing never touches");
	}

	@Test
	void aBoostedForwardKeepsItsPrintedPowerWhileMeltigeminiIsOut() {
		MainWindow mw = new MainWindow();
		CardData target = makeForward("Vivi", "Fire", 3, 7000);
		placeP1Forward(mw, target);
		Consumer<GameContext> boost = ActionResolver.parse(
				"Choose 1 Forward. It gains +2000 power until the end of the turn.", target);
		assertNotNull(boost);

		CardData melti = makeFieldAbilityCard("Meltigemini", "Water", "Monster", MELTIGEMINI_TEXT);
		mw.gameState.getIdentity().put(melti, false);
		mw.placeP2CardInMonsterZone(melti);
		boost.accept(mw.buildGameContext(false));
		assertEquals(7000, mw.effectiveP1ForwardPower(0), "the ability cannot increase it");

		// With Meltigemini gone the very same effect lands.
		mw.p2MonsterCards.clear();
		boost.accept(mw.buildGameContext(false));
		assertEquals(9000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void meltigeminiStopsFieldAbilityPowerGrantsToo() {
		// "Summons or abilities" includes field abilities: the official FAQ says so for 25-086R Abzu,
		// which prints the same phrase scoped to the opponent's Forwards.
		MainWindow mw = new MainWindow();
		CardData granter = makeBackupWithPowerGrant("Grantor", "Fire",
				"The Forwards you control gain +1000 power.");
		mw.gameState.getIdentity().put(granter, true);
		mw.placeCardInFirstBackupSlot(granter);
		placeP1Forward(mw, makeForward("Vivi", "Fire", 3, 7000));
		assertEquals(8000, mw.effectiveP1ForwardPower(0), "the grant applies to begin with");

		CardData melti = makeFieldAbilityCard("Meltigemini", "Water", "Monster", MELTIGEMINI_TEXT);
		mw.gameState.getIdentity().put(melti, false);
		mw.placeP2CardInMonsterZone(melti);
		assertEquals(7000, mw.effectiveP1ForwardPower(0), "and does not land with Meltigemini out");

		// With Meltigemini gone the grant applies again.
		mw.p2MonsterCards.clear();
		assertEquals(8000, mw.effectiveP1ForwardPower(0));
	}

	// =========================================================================================
	// 9-014L Nael against 25-086R Abzu's "The power of Forwards opponent controls cannot be increased
	// by Summons or abilities." (Board behaviour.)
	//
	// Found in playtesting: "Remove 1 Backup from the game: Until the end of the turn, Nael gains
	// +2000 power and Haste." lost the Haste along with the power. Abzu stops the increase and
	// nothing else — rule 2.3: "If the effects of text on a card are impossible to carry out, that
	// part of the text should be ignored." The boosts of the source itself returned before granting
	// the traits beside the power.
	// =========================================================================================

	private static final String ABZU_SUPPRESSION =
			"The power of Forwards opponent controls cannot be increased by Summons or abilities.";

	/** P1's {@code forward} on the field across from a P2 Abzu. */
	private static MainWindow facingAbzu(CardData forward) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, forward);
		CardData abzu = makeFieldAbilityCard("Abzu", "Water", "Monster", ABZU_SUPPRESSION);
		mw.gameState.getIdentity().put(abzu, false);
		mw.placeP2CardInMonsterZone(abzu);
		return mw;
	}

	@Test
	void naelStillGainsHasteWhenAbzuStopsItsPowerBoost() {
		CardData nael = makeForward("Nael", "Lightning", 6, 9000);
		MainWindow mw = facingAbzu(nael);
		Consumer<GameContext> boost = ActionResolver.parse(
				"Until the end of the turn, Nael gains +2000 power and Haste.", nael);
		assertNotNull(boost);

		boost.accept(mw.buildGameContext(true));

		assertEquals(9000, mw.effectiveP1ForwardPower(0), "Abzu stops the increase");
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "and only the increase");
	}

	@Test
	void aPermanentSelfBoostUnderAbzuKeepsItsTraitToo() {
		CardData nael = makeForward("Nael", "Lightning", 6, 9000);
		MainWindow mw = facingAbzu(nael);

		mw.buildGameContext(true).boostSourceForwardPermanently(nael, 2000, EnumSet.of(CardData.Trait.HASTE));

		assertEquals(9000, mw.effectiveP1ForwardPower(0));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
	}

	@Test
	void aPermanentBoostToAChosenForwardUnderAbzuKeepsItsTraitToo() {
		MainWindow mw = facingAbzu(makeForward("Vivi", "Fire", 3, 7000));

		mw.buildGameContext(true).boostTargetPermanently(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
				2000, EnumSet.of(CardData.Trait.BRAVE));

		assertEquals(7000, mw.effectiveP1ForwardPower(0));
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
	}

	@Test
	void aMonsterActingAsAForwardIsKeptFromARaiseByAbzu() {
		// A Monster that is a Forward is one of "the Forwards opponent controls". Its field-grant half
		// already read it so; a resolved boost did not ask.
		CardData redCap = riderMonster("Red Cap", "Fire", "During your turn, Red Cap also becomes a Forward with 7000 power.");
		MainWindow mw = monsterOnTurnOf(redCap, true, GameState.Player.P1);
		CardData abzu = makeFieldAbilityCard("Abzu", "Water", "Monster", ABZU_SUPPRESSION);
		mw.gameState.getIdentity().put(abzu, false);
		mw.placeP2CardInMonsterZone(abzu);

		mw.buildGameContext(true).boostTarget(new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER),
				2000, EnumSet.of(CardData.Trait.HASTE));

		assertEquals(7000, mw.p1MonsterForwardPower(0), "Abzu stops the increase");
		assertTrue(mw.effectiveMonsterHasTrait(true, 0, CardData.Trait.HASTE), "and only the increase");
	}

	// =========================================================================================
	// Dion 29-106H: "If you control 7 or more Characters, Dion can prime to pay 《Water》《1》
	// instead of paying the Priming cost."
	//
	// The only printing in the corpus that discounts a Priming cost, and a replacement rather than
	// a reduction: what it names is the whole cost to pay in place of the printed 《Water》《3》.
	// The three readers of a Priming cost — the menu gate, the payment dialog and the payment —
	// now all ask for the effective one, so a discount cannot be offered by one and refused by
	// another.
	// =========================================================================================

	private static final String DION_TEXT =
			"Priming \"Bahamut (XVI)\" -- 《Water》《3》[[br]]If you control 7 or more Characters, "
			+ "Dion can prime to pay 《Water》《1》 instead of paying the Priming cost.";

	/** Dion on P1's field, plus {@code others} more P1 Characters filling the Backup row and beyond. */
	private static MainWindow dionBoard(int extraCharacters) {
		MainWindow mw = new MainWindow();
		CardData dion = new CardData(null, "Dion", "Water", 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), CardData.parsePrimingTarget(DION_TEXT),
				CardData.parsePrimingCost(DION_TEXT),
				List.of(), List.of(), CardData.parseFieldAbilities(DION_TEXT, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				"Dominant", "XVI", null, DION_TEXT);
		placeP1Forward(mw, dion);
		for (int i = 0; i < extraCharacters; i++)
			placeP1Forward(mw, makeForward("Ally " + i, "Water", 2, 5000));
		return mw;
	}

	@Test
	void dionPrintsTheFullPrimingCostUntilTheBoardFills() {
		MainWindow mw = dionBoard(5);   // Dion + 5 = 6 Characters
		CardData dion = mw.p1ForwardCards.get(0);
		assertEquals(List.of("Water", "", "", ""), dion.primingCost(), "printed 《Water》《3》");
		assertEquals(dion.primingCost(), mw.effectivePrimingCost(dion, true),
				"6 Characters is one short of the discount");
	}

	@Test
	void dionPrimesForLessWithSevenCharacters() {
		MainWindow mw = dionBoard(6);   // Dion + 6 = 7 Characters
		CardData dion = mw.p1ForwardCards.get(0);
		assertEquals(List.of("Water", ""), mw.effectivePrimingCost(dion, true),
				"《Water》《1》 replaces the printed cost outright");
	}

	@Test
	void theDiscountCountsEveryCharacterRowAndLapsesWithTheBoard() {
		MainWindow mw = dionBoard(4);   // Dion + 4 Forwards = 5
		CardData dion = mw.p1ForwardCards.get(0);
		mw.placeCardInFirstBackupSlot(makeJobCard("Terence", "Water", "Backup", "Dominant"));
		mw.placeCardInMonsterZone(makeJobCard("Sleipnir", "Water", "Monster", "Beast"));
		assertEquals(List.of("Water", ""), mw.effectivePrimingCost(dion, true),
				"a Backup and a Monster are Characters too");

		mw.p1MonsterCards.clear();
		assertEquals(dion.primingCost(), mw.effectivePrimingCost(dion, true),
				"and the discount lapses the moment the count drops");
	}

	// =========================================================================================
	// Garland 17-004C: "If you control a Forward of cost 2 or less, Garland gains +1000 power and
	// Brave."
	//
	// The condition parser reads a power floor ("of power N or more") but had no cost clause at
	// all, and its pattern is anchored: "a Forward of cost 2 or less" matched as far as "a Forward"
	// and then failed on the anchor, so the condition came back null and the whole boost was
	// dropped. A cost ceiling is now a filter of its own, the mirror of the cost floor the
	// condition already carried for other readers.
	// =========================================================================================

	private static final String GARLAND_TEXT =
			"If you control a Forward of cost 2 or less, Garland gains +1000 power and Brave.";

	@Test
	void garlandsConditionCarriesACostCeiling() {
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(GARLAND_TEXT, "Forward");
		assertEquals(1, boosts.size(), "the condition parses at all now");
		ControlCondition cond = boosts.get(0).conditions().get(0);
		assertEquals("Forward", cond.cardType());
		assertEquals(2, cond.maxCost(), "cost 2 or less is a ceiling");
		assertEquals(0, cond.minCost(), "and not a floor");
		assertEquals(1000, boosts.get(0).powerBonus());
		assertEquals(Set.of(CardData.Trait.BRAVE), boosts.get(0).grantedTraits());
	}

	@Test
	void garlandNeedsACheapForwardBesideHim() {
		MainWindow mw = new MainWindow();
		CardData garland = makeIfControlForward("Garland", "Fire", 5, 9000, GARLAND_TEXT);
		placeP1Forward(mw, garland);
		assertEquals(9000, mw.effectiveP1ForwardPower(0), "alone, he is 9000");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));

		placeP1Forward(mw, makeForward("Expensive", "Fire", 3, 8000));
		assertEquals(9000, mw.effectiveP1ForwardPower(0), "a cost 3 Forward is over the ceiling");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));

		placeP1Forward(mw, makeForward("Cheap", "Fire", 2, 5000));
		assertEquals(10000, mw.effectiveP1ForwardPower(0), "cost 2 is within it");
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE), "and Brave comes with the power");
	}

	@Test
	void garlandCountsOnlyHisOwnSideOfTheTable() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIfControlForward("Garland", "Fire", 5, 9000, GARLAND_TEXT));
		CardData theirs = makeForward("Their Cheap One", "Fire", 1, 3000);
		mw.gameState.getIdentity().put(theirs, false);
		mw.placeP2CardInForwardZone(theirs);

		assertEquals(9000, mw.effectiveP1ForwardPower(0), "\"you control\" is his controller's field");
	}

	// =========================================================================================
	// "If you control a Forward of power 9000 or more other than [Self], [Self] gains +N power." —
	// Prishe 10-081R (+3000), Yenke 30-054C and Biran 30-063C (+2000).
	//
	// The condition reads the other Forward's current power, so a boost or a reduction on it
	// counts. When that Forward is another of these three, its power depends on its own condition,
	// which asks for this card's power back; read one boost at a time, the two never finish.
	// MainWindow.settledPowerGates settles them together, switching each on only once something
	// other than itself holds it up.
	// =========================================================================================

	private static final String PRISHE_10_081R_BOOST =
			"If you control a Forward of power 9000 or more other than Prishe, Prishe gains +3000 power.";
	private static final String YENKE_30_054C_BOOST =
			"If you control a Forward of power 9000 or more other than Yenke, Yenke gains +2000 power.";

	/** Prishe and then Yenke on P1's field, at slots 0 and 1, both 5000 as printed. */
	private static MainWindow prisheBesideYenke() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIfControlForward("Prishe", "Earth", 2, 5000, PRISHE_10_081R_BOOST));
		placeP1Forward(mw, makeIfControlForward("Yenke", "Earth", 3, 5000, YENKE_30_054C_BOOST));
		return mw;
	}

	@Test
	void prisheCountsAForwardBoostedTo9000() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIfControlForward("Prishe", "Earth", 2, 5000, PRISHE_10_081R_BOOST));
		placeP1Forward(mw, makeForward("Big", "Earth", 4, 8000));
		assertEquals(5000, mw.effectiveP1ForwardPower(0), "8000 is under 9000");

		mw.p1ForwardPowerBoost.set(1, 1000);
		assertEquals(8000, mw.effectiveP1ForwardPower(0), "boosted to 9000, it counts");
	}

	@Test
	void prisheStopsCountingAForwardReducedBelow9000() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIfControlForward("Prishe", "Earth", 2, 5000, PRISHE_10_081R_BOOST));
		placeP1Forward(mw, makeForward("Big", "Earth", 5, 10000));
		assertEquals(8000, mw.effectiveP1ForwardPower(0));

		mw.p1ForwardPowerReduction.set(1, 2000);
		assertEquals(5000, mw.effectiveP1ForwardPower(0), "printed 10000, but 8000 now");
	}

	@Test
	void prisheAndYenkeAskingAboutEachOtherSettleWithNeitherOn() {
		MainWindow mw = prisheBesideYenke();

		assertEquals(5000, mw.effectiveP1ForwardPower(0), "neither is 9000, so neither boost is on");
		assertEquals(5000, mw.effectiveP1ForwardPower(1));
	}

	@Test
	void aPowerGateSwitchedOnCanSwitchTheNextOneOn() {
		MainWindow mw = prisheBesideYenke();
		mw.p1ForwardPowerBoost.set(0, 4000);
		assertEquals(9000, mw.effectiveP1ForwardPower(0), "Yenke is 7000, under Prishe's threshold");
		assertEquals(7000, mw.effectiveP1ForwardPower(1), "Prishe at 9000 switches Yenke's +2000 on");

		mw.p1ForwardPowerBoost.set(1, 2000);
		assertEquals(9000, mw.effectiveP1ForwardPower(1), "5000 + 2000 pumped + 2000 from her own boost");
		assertEquals(12000, mw.effectiveP1ForwardPower(0), "and Yenke at 9000 switches Prishe's +3000 on");
	}

	@Test
	void twoPowerGatesCannotHoldEachOtherOn() {
		// Both on would make Prishe 9000 and Yenke 9000, each meeting the other's condition; but
		// neither gets there without the other already being on, so both stay off.
		MainWindow mw = prisheBesideYenke();
		mw.p1ForwardPowerBoost.set(0, 1000);
		mw.p1ForwardPowerBoost.set(1, 2000);

		assertEquals(6000, mw.effectiveP1ForwardPower(0));
		assertEquals(7000, mw.effectiveP1ForwardPower(1));
	}

	@Test
	void aPowerGateOnTheOtherSideDoesNotCount() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIfControlForward("Prishe", "Earth", 2, 5000, PRISHE_10_081R_BOOST));
		CardData theirs = makeForward("Their Big", "Earth", 5, 10000);
		mw.gameState.getIdentity().put(theirs, false);
		mw.placeP2CardInForwardZone(theirs);

		assertEquals(5000, mw.effectiveP1ForwardPower(0), "\"you control\"");
	}

	// =========================================================================================
	// Black Chocobo 3-054C: "If Black Chocobo forms a party, that party cannot be blocked."
	//
	// What it shields is the party, not himself, which is why it is not the ordinary self-named
	// "cannot be blocked" restriction. It is answered by the same per-attacker reader all the same:
	// a party is one attack, and every caller already reads a restriction on any one member as
	// gating the block for all of them. The board is what says whether a party exists, so the
	// shield is off until two or more attackers are declared.
	// =========================================================================================

	private static final String BLACK_CHOCOBO_TEXT =
			"If Black Chocobo forms a party, that party cannot be blocked.";

	/** P2 declares {@code attackers} as one attack; P1 has a Forward that could block. */
	private static MainWindow p2AttackWith(CardData... attackers) {
		MainWindow mw = new MainWindow();
		enterAttackDeclarationStep(mw, false);
		CardData blocker = makeForward("Blocker", "Ice", 3, 9000);
		mw.gameState.getIdentity().put(blocker, true);
		mw.placeCardInForwardZone(blocker);
		List<Integer> party = new ArrayList<>();
		for (int i = 0; i < attackers.length; i++) {
			mw.gameState.getIdentity().put(attackers[i], false);
			mw.placeP2CardInForwardZone(attackers[i]);
			mw.p2DeclaredAttackers.add(attackers[i]);
			party.add(i);
		}
		if (attackers.length > 1) mw.pendingP2PartyIndices = party;
		else { mw.pendingP2Attacker = attackers[0]; mw.pendingP2AttackerIdx = 0; }
		return mw;
	}

	@Test
	void blackChocobosPartyCannotBeBlocked() {
		MainWindow mw = p2AttackWith(
				makeFieldAbilityCard("Black Chocobo", "Wind", "Forward", BLACK_CHOCOBO_TEXT),
				makeForward("Party Mate", "Wind", 3, 7000));

		assertFalse(mw.isForwardBlockSelectable(0),
				"a party he is part of cannot be blocked at all");
	}

	@Test
	void blackChocoboAttackingAloneCanBeBlocked() {
		MainWindow mw = p2AttackWith(
				makeFieldAbilityCard("Black Chocobo", "Wind", "Forward", BLACK_CHOCOBO_TEXT));

		assertTrue(mw.isForwardBlockSelectable(0),
				"attacking alone is not forming a party, and the shield is the party's");
	}

	@Test
	void aPartyWithoutHimIsBlockedNormally() {
		MainWindow mw = p2AttackWith(
				makeForward("Chocobo", "Wind", 2, 5000),
				makeForward("Party Mate", "Wind", 3, 7000));

		assertTrue(mw.isForwardBlockSelectable(0), "no Black Chocobo, no shield");
	}

	// =========================================================================================
	// Ardyn 28-002R: "Damage 3 -- If Ardyn deals damage to a player, double the damage instead."
	//
	// Two things kept this one off. The doubler's target alternation named a Forward and "your
	// opponent" but not "a player" — the widest of the three wordings, and the one Ardyn needs
	// because his other ability damages whichever player failed to pay it. And the readers, holding
	// the FieldAbility that carries the "Damage 3 --" gate, never consulted it, so the printing
	// would have doubled from the first turn.
	// =========================================================================================

	private static final String ARDYN_DOUBLER =
			"Damage 3 -- If Ardyn deals damage to a player, double the damage instead.";

	@Test
	void ardynDoublesHisPlayerDamageOnlyPastThreePoints() {
		MainWindow mw = new MainWindow();
		CardData ardyn = makeFieldAbilityCard("Ardyn", "Fire", "Forward", ARDYN_DOUBLER);
		placeP1Forward(mw, ardyn);
		assertEquals(3, ardyn.fieldAbilities().get(0).damageThreshold(), "the Damage 3 gate is on the printing");

		giveP1Damage(mw, 2);
		assertEquals(1, mw.combatDamagePointsToOpponent(ardyn), "two points is short of the gate");

		giveP1Damage(mw, 1);   // 3 points in total now
		assertEquals(2, mw.combatDamagePointsToOpponent(ardyn), "at three it opens");
	}

	@Test
	void theDoublerReadsAPlayerAsWidelyAsYourOpponent() {
		// The narrower wording keeps working, and neither reaches a Forward: "a player" is not one.
		MainWindow mw = new MainWindow();
		CardData ardyn  = makeFieldAbilityCard("Ardyn", "Fire", "Forward", ARDYN_DOUBLER);
		CardData target = makeForward("Target", "Ice", 3, 9000);
		placeP1Forward(mw, ardyn);
		giveP1Damage(mw, 3);

		assertEquals(1, mw.fieldAbilityCombatOutgoingMult(ardyn, target),
				"his doubler names players, so combat damage to a Forward is untouched");
	}

	// =========================================================================================
	// Steiner 4-129L: "Dull 1 active Water Forward other than Steiner: Steiner gains +1000 power
	// until the end of the turn."
	//
	// The dull cost had no exclusion clause, and the cost group is anchored on the colon that ends
	// it — so "other than Steiner" ran past the end of the cost and the whole ability failed to
	// match, leaving the line in the field-ability list. The exclusion is now read for every branch
	// of the cost, which also unpicks Penelo 17-057H: her Job branch was swallowing "other than
	// Penelo" into the card name it accepts, leaving a name no card has.
	// =========================================================================================

	private static final String STEINER_ABILITY =
			"Dull 1 active Water Forward other than Steiner: Steiner gains +1000 power until the end of the turn.";

	/** A Forward whose action abilities are parsed from {@code text}. */
	private static CardData makeActionForward(String name, String element, int power, String text) {
		return new CardData(null, name, element, 4, power, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(text), List.of(), CardData.parseFieldAbilities(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				"Knight", "IX", null, text);
	}

	@Test
	void steinersDullCostExcludesHimself() {
		List<ActionAbility> abilities = CardData.parseActionAbilities(STEINER_ABILITY);
		assertEquals(1, abilities.size(), "the ability parses at all now");
		DullForwardCost cost = abilities.get(0).dullForwardCosts().get(0);
		assertEquals(1, cost.count());
		assertEquals("active", cost.condition());
		assertEquals("Water", cost.element());
		assertEquals("Steiner", cost.exceptCardName());
		assertEquals("Steiner gains +1000 power until the end of the turn.", abilities.get(0).effectText());
		assertTrue(CardData.parseFieldAbilities(STEINER_ABILITY, "Forward").isEmpty(),
				"and it is no longer also a field ability");
	}

	@Test
	void steinerCannotPayHisOwnCostWithHimselfOrAnotherCopy() {
		MainWindow mw = new MainWindow();
		CardData steiner = makeActionForward("Steiner", "Water", 8000, STEINER_ABILITY);
		ActionAbility ability = steiner.actionAbilities().get(0);
		placeP1Forward(mw, steiner);
		assertFalse(mw.canActivateAbility(ability, false, CardState.ACTIVE, 0, steiner, true),
				"alone, the only active Water Forward is the one the cost excludes");

		// A second copy is excluded too: the bar is by name, not by instance.
		placeP1Forward(mw, makeActionForward("Steiner", "Water", 8000, STEINER_ABILITY));
		assertFalse(mw.canActivateAbility(ability, false, CardState.ACTIVE, 0, steiner, true));

		placeP1Forward(mw, makeForward("Zidane", "Water", 2, 5000));
		assertTrue(mw.canActivateAbility(ability, false, CardState.ACTIVE, 0, steiner, true),
				"another Water Forward can pay it");
	}

	@Test
	void steinersCostStillFiltersOnElementAndState() {
		MainWindow mw = new MainWindow();
		CardData steiner = makeActionForward("Steiner", "Water", 8000, STEINER_ABILITY);
		ActionAbility ability = steiner.actionAbilities().get(0);
		placeP1Forward(mw, steiner);
		placeP1Forward(mw, makeForward("Vivi", "Fire", 2, 5000));
		assertFalse(mw.canActivateAbility(ability, false, CardState.ACTIVE, 0, steiner, true),
				"a Fire Forward is the wrong Element");

		placeP1Forward(mw, makeForward("Zidane", "Water", 2, 5000));
		mw.p1ForwardStates.set(2, CardState.DULL);
		assertFalse(mw.canActivateAbility(ability, false, CardState.ACTIVE, 0, steiner, true),
				"and a dull one is not active");
	}

	@Test
	void penelosJobCostKeepsItsCardNameAndItsExclusion() {
		DullForwardCost cost = CardData.parseActionAbilities(
				"Dull 1 active Job Dancer or Card Name Dancer other than Penelo: "
				+ "Choose 1 Forward. Its power becomes 4000 until the end of the turn.")
				.get(0).dullForwardCosts().get(0);
		assertEquals("Dancer", cost.job());
		assertEquals("Dancer", cost.orCardName(), "the card-name alternative, without the exclusion glued on");
		assertEquals("Penelo", cost.exceptCardName());
	}

	// =========================================================================================
	// Ardyn 28-002R: "At the beginning of Main Phase 1 during each player's turn, if that player
	// doesn't put 1 Character they control into the Break Zone, Ardyn deals that player 1 point of
	// damage."
	//
	// The trigger is the both-turns Main Phase 1 event under a third spelling, so it feeds the key
	// that event already has. The effect is what needed a reader: "that player" is the turn player,
	// which is neither "you" nor "your opponent" — on Ardyn's own turn it is his controller, and on
	// the other turn it is not. Both the offer and the damage go to that one seat.
	// =========================================================================================

	private static final String ARDYN_TOLL =
			"At the beginning of Main Phase 1 during each player's turn, if that player doesn't put "
			+ "1 Character they control into the Break Zone, Ardyn deals that player 1 point of damage.";

	/** Ardyn on P1's field, with {@code turn} the player whose Main Phase 1 is starting. */
	private static MainWindow ardynBoard(GameState.Player turn) {
		MainWindow mw = new MainWindow();
		advanceTo(mw, turn, GameState.GamePhase.MAIN_1);
		placeP1Forward(mw, makeAutoForward("Ardyn", "Fire", 9000, ARDYN_TOLL));
		for (int i = 0; i < 8; i++) mw.gameState.getP2MainDeck().add(makeForward("Deck" + i, "Fire", 1, 1000));
		return mw;
	}

	private static void resolveArdynToll(MainWindow mw) {
		CardData ardyn = mw.p1ForwardCards.get(0);
		AutoAbility toll = ardyn.autoAbilities().get(0);
		assertEquals("beginning of main phase 1 each turn", toll.trigger(),
				"the same event as the \"Each turn, at the beginning of Main Phase 1\" spelling");
		Consumer<GameContext> fn = ActionResolver.parse(toll.effectText(), ardyn);
		assertNotNull(fn, "the toll should parse");
		fn.accept(mw.buildGameContext(true));
	}

	@Test
	void ardynsTollFallsOnTheTurnPlayer() {
		// P2's turn: the CPU is the one offered the choice, and it would rather take the point than
		// give up a Character while the damage is survivable.
		MainWindow mw = ardynBoard(GameState.Player.P2);
		CardData theirs = makeForward("Their Backup Plan", "Ice", 2, 5000);
		mw.gameState.getIdentity().put(theirs, false);
		mw.placeP2CardInForwardZone(theirs);

		resolveArdynToll(mw);

		assertEquals(1, mw.gameState.getP2DamageZone().size(), "the turn player took the point");
		assertEquals(1, mw.p2ForwardCards.size(), "and kept the Character");
	}

	@Test
	void theTurnPlayerPaysWithACharacterWhenTheDamageWouldEndIt() {
		MainWindow mw = ardynBoard(GameState.Player.P2);
		CardData cheap = makeForward("Cheap", "Ice", 1, 3000);
		CardData dear  = makeForward("Dear",  "Ice", 5, 9000);
		mw.gameState.getIdentity().put(cheap, false);
		mw.gameState.getIdentity().put(dear, false);
		mw.placeP2CardInForwardZone(cheap);
		mw.placeP2CardInForwardZone(dear);
		// One more point ends the game. Seeded through the damage zone, which is what every damage
		// threshold in the engine counts.
		for (int i = 0; i < 6; i++)
			mw.gameState.getP2DamageZone().add(makeForward("Dmg" + i, "Fire", 1, 1000));

		resolveArdynToll(mw);

		assertEquals(6, mw.gameState.getP2DamageZone().size(), "no point was taken");
		assertEquals(1, mw.p2ForwardCards.size(), "a Character paid instead");
		assertSame(dear, mw.p2ForwardCards.get(0), "and it was the cheapest one that went");
	}

	@Test
	void aTurnPlayerWithNoCharactersJustTakesIt() {
		MainWindow mw = ardynBoard(GameState.Player.P2);
		resolveArdynToll(mw);
		assertEquals(1, mw.gameState.getP2DamageZone().size(), "nothing to offer, so nothing to decide");
	}

	// =========================================================================================
	// Setzer 21-031H: "Once per turn, you can cast a card removed by Setzer's abilities at any time
	// you could normally cast it." — paired with his own "When Setzer enters the field, choose up
	// to 2 Forwards in your Break Zone. Remove them from the game."
	//
	// The borrowed-cast machinery already models a card castable from the removed-from-game zone;
	// what was missing was the permission that opens one. It is re-evaluated rather than recorded
	// at removal time, because it is a field ability: a Setzer who leaves the field takes it with
	// him, and the pile it opens is whatever his abilities have removed and not yet returned.
	// =========================================================================================

	private static final String SETZER_TEXT =
			"Once per turn, you can cast a card removed by Setzer's abilities at any time you could "
			+ "normally cast it.[[br]]When Setzer enters the field, choose up to 2 Forwards in your "
			+ "Break Zone. Remove them from the game.";

	/** Setzer on P2's field with two Forwards of theirs already removed from the game by his ability. */
	private static MainWindow setzerBoard() {
		MainWindow mw = new MainWindow();
		CardData setzer = new CardData(null, "Setzer", "Ice", 3, 5000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(SETZER_TEXT),
				CardData.parseFieldAbilities(SETZER_TEXT, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				"Gambler", "VI", null, SETZER_TEXT);
		for (String name : List.of("Ally A", "Ally B")) {
			CardData c = makeForward(name, "Ice", 2, 5000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2BreakZone().add(c);
		}
		mw.gameState.getIdentity().put(setzer, false);
		mw.placeP2CardInForwardZone(setzer);

		mw.currentAbilitySource     = setzer;
		mw.currentAbilitySourceIsP1 = false;
		Consumer<GameContext> etf = ActionResolver.parse(setzer.autoAbilities().get(0).effectText(), setzer);
		assertNotNull(etf, "his enter-the-field removal should parse");
		etf.accept(mw.buildGameContext(false));
		return mw;
	}

	@Test
	void setzerOpensTheCardsHisAbilityRemoved() {
		MainWindow mw = setzerBoard();
		assertEquals(2, mw.gameState.getP2PermanentRfp().size(), "both Forwards left the Break Zone");

		mw.syncRfgRemovedPlayables(false);
		assertEquals(2, mw.bzPlayableP2.size());
		for (PlayableEntry entry : mw.bzPlayableP2.values()) {
			assertEquals(PlayableEntry.SourceZone.RFP, entry.source(), "cast from where they were removed to");
			assertFalse(entry.expiresThisTurn(), "\"at any time you could normally cast it\" is a standing permission");
			assertEquals(0, entry.costReduction(), "and at full price");
		}
	}

	@Test
	void theOncePerTurnPrintingIsSpentAgainstItsOwnCard() {
		MainWindow mw = setzerBoard();
		CardData setzer = mw.p2ForwardCards.get(0);
		mw.syncRfgRemovedPlayables(false);
		assertEquals(2, mw.bzPlayableP2.size());

		mw.p2Turn.castRemovedUsedThisTurn.add(setzer);
		mw.syncRfgRemovedPlayables(false);
		assertTrue(mw.bzPlayableP2.isEmpty(), "once per turn — the rest of the pile closes behind it");

		mw.p2Turn.castRemovedUsedThisTurn.clear();
		mw.syncRfgRemovedPlayables(false);
		assertEquals(2, mw.bzPlayableP2.size(), "and opens again next turn");
	}

	@Test
	void thePermissionLeavesWithSetzer() {
		MainWindow mw = setzerBoard();
		mw.syncRfgRemovedPlayables(false);
		assertEquals(2, mw.bzPlayableP2.size());

		mw.p2ForwardCards.clear();
		mw.syncRfgRemovedPlayables(false);
		assertTrue(mw.bzPlayableP2.isEmpty(),
				"it is his field ability, and the cards stay removed once he is gone");
	}

	// =========================================================================================
	// Rinoa 21-038R: "You can cast Summons removed by Rinoa's abilities at any time you could
	// normally cast them." — the same permission as Setzer's, with the two things such a printing
	// can vary set the other way: it names a card type, and it does not cap itself.
	//
	// So neither card carries a mechanism of its own. One pattern reads both halves off the text,
	// one board sweep registers whatever the permissions on that side currently open, and the
	// per-turn cap — the half only Setzer prints — is recorded against the remover, so spending his
	// cast cannot close hers.
	// =========================================================================================

	private static final String RINOA_TEXT =
			"You can cast Summons removed by Rinoa's abilities at any time you could normally cast "
			+ "them.[[br]]When Rinoa enters the field, choose 1 Summon in your Break Zone. Remove it "
			+ "from the game.";

	/** A card of {@code type} whose auto and field abilities are parsed from {@code text}. */
	private static CardData makePermissionCard(String name, String type, String text) {
		return new CardData(null, name, "Ice", 3, type.equals("Backup") ? 0 : 5000, type,
				false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text), CardData.parseFieldAbilities(text, type),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, "VIII", null, text);
	}

	@Test
	void thePermissionRecordsWhatItOpensAndWhetherItCapsItself() {
		AutoAbilityTriggers.CastRemovedPermission setzer =
				AutoAbilityTriggers.castRemovedPermission(makePermissionCard("Setzer", "Forward", SETZER_TEXT));
		assertNotNull(setzer);
		assertEquals("card", setzer.cardType(), "\"a card\" is every type");
		assertTrue(setzer.oncePerTurn());

		AutoAbilityTriggers.CastRemovedPermission rinoa =
				AutoAbilityTriggers.castRemovedPermission(makePermissionCard("Rinoa", "Backup", RINOA_TEXT));
		assertNotNull(rinoa);
		assertEquals("Summon", rinoa.cardType());
		assertFalse(rinoa.oncePerTurn(), "hers carries no cap");

		assertNull(AutoAbilityTriggers.castRemovedPermission(
				makePermissionCard("Somebody Else", "Forward", RINOA_TEXT)),
				"the sentence names the card whose removals it opens, so it is name-checked");
	}

	@Test
	void rinoaOpensOnlyTheSummonsSheRemoved() {
		MainWindow mw = new MainWindow();
		CardData rinoa = makePermissionCard("Rinoa", "Backup", RINOA_TEXT);
		mw.gameState.getIdentity().put(rinoa, false);
		mw.placeP2CardInFirstBackupSlot(rinoa);

		// Her own ability removed one Summon; a Forward removed by something else is not hers to open.
		CardData summon  = makeSummon("Shiva", "Ice", 2, "");
		CardData forward = makeForward("Squall", "Ice", 3, 7000);
		for (CardData c : List.of(summon, forward)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.addToPermanentRfp(c);
		}
		mw.cardsRemovedBySource.computeIfAbsent(rinoa, k -> new ArrayList<>()).add(summon);
		mw.cardsRemovedBySource.get(rinoa).add(forward);

		mw.syncRfgRemovedPlayables(false);
		assertEquals(1, mw.bzPlayableP2.size(), "the Forward is not a Summon");
		assertSame(summon, mw.bzPlayableP2.keySet().iterator().next());
		assertEquals(PlayableEntry.SourceZone.RFP, mw.bzPlayableP2.get(summon).source());
	}

	@Test
	void rinoaKeepsCastingAfterSetzerHasSpentHisTurn() {
		MainWindow mw = setzerBoard();
		CardData setzer = mw.p2ForwardCards.get(0);
		CardData rinoa  = makePermissionCard("Rinoa", "Backup", RINOA_TEXT);
		mw.gameState.getIdentity().put(rinoa, false);
		mw.placeP2CardInFirstBackupSlot(rinoa);
		CardData summon = makeSummon("Shiva", "Ice", 2, "");
		mw.gameState.getIdentity().put(summon, false);
		mw.gameState.addToPermanentRfp(summon);
		mw.cardsRemovedBySource.computeIfAbsent(rinoa, k -> new ArrayList<>()).add(summon);

		mw.syncRfgRemovedPlayables(false);
		assertEquals(3, mw.bzPlayableP2.size(), "his two Forwards and her Summon");

		// Setzer's cap is his own: spending it closes his pile and leaves hers open.
		mw.p2Turn.castRemovedUsedThisTurn.add(setzer);
		mw.syncRfgRemovedPlayables(false);
		assertEquals(1, mw.bzPlayableP2.size());
		assertSame(summon, mw.bzPlayableP2.keySet().iterator().next());
	}

	// =========================================================================================
	// Sephiroth 11-130L: "You can only play Sephiroth if either player has received 4 points of
	// damage or more."  A cast gate, not a field ability — and the only one in the corpus measured
	// against the larger of the two damage zones rather than the caster's own.
	// =========================================================================================

	private static final String SEPHIROTH_11_130L =
			"You can only play Sephiroth if either player has received 4 points of damage or more.";

	@Test
	void sephirothsGateIsACastRestrictionRatherThanAFieldAbility() {
		assertTrue(CardData.parseFieldAbilities(SEPHIROTH_11_130L, "Forward").isEmpty(),
				"cast restrictions are static properties, not standing abilities");
		CastRestriction cr = makeFieldAbilityCard("Sephiroth", "Dark", "Forward", SEPHIROTH_11_130L)
				.castRestriction();
		assertNotNull(cr);
		assertEquals(4, cr.minEitherPlayerDamage());
		assertFalse(cr.castProhibited(), "the gate opens; it is not a prohibition");
	}

	@Test
	void sephirothOpensOnWhicheverPlayerHasTakenFour() {
		MainWindow mw = new MainWindow();
		CardData sephiroth = makeFieldAbilityCard("Sephiroth", "Dark", "Forward", SEPHIROTH_11_130L);
		assertFalse(mw.castRestrictionMet(sephiroth), "neither player has taken any damage");

		giveP1Damage(mw, 3);
		assertFalse(mw.castRestrictionMet(sephiroth), "three is short of four");
		giveP1Damage(mw, 1);
		assertTrue(mw.castRestrictionMet(sephiroth), "the caster's own four opens it");
	}

	@Test
	void sephirothOpensOnTheOpponentsDamageToo() {
		// "Either player" is the whole point of the wording: a caster who has taken nothing may still
		// play him once the opponent has taken four.
		MainWindow mw = new MainWindow();
		CardData sephiroth = makeFieldAbilityCard("Sephiroth", "Dark", "Forward", SEPHIROTH_11_130L);
		for (int i = 0; i < 4; i++)
			mw.gameState.getP2DamageZone().add(makeForward("Dmg" + i, "Fire", 1, 1000));
		assertTrue(mw.castRestrictionMet(sephiroth, true), "P1 casts off P2's damage");
		assertTrue(mw.castRestrictionMet(sephiroth, false), "and P2 off their own");
	}

	// =========================================================================================
	// Yang 2-090R: "If the power of Yang is 10000 or more, Yang gains Brave."  The same conditional
	// trait grant Ramza 7-104H prints, with subject and power the other way round — read against
	// current power, which on Yang is what his own Monk-counting boost is there to raise.
	// =========================================================================================

	private static final String YANG_2_090R =
			"If the power of Yang is 10000 or more, Yang gains Brave.";

	@Test
	void yangsInvertedPowerGateReadsTheSameAsRamzas() {
		assertEquals(10000, CardData.parseIfSelfPowerTraitGrantThreshold(YANG_2_090R, "Yang"));
		assertEquals(EnumSet.of(CardData.Trait.BRAVE),
				CardData.parseIfSelfPowerTraitGrantTraits(YANG_2_090R));
		// The printed spelling still reads, and neither claims another card's sentence.
		assertEquals(4000, CardData.parseIfSelfPowerTraitGrantThreshold(
				"If Ramza has 4000 power or more, Ramza gains Haste.", "Ramza"));
		assertEquals(-1, CardData.parseIfSelfPowerTraitGrantThreshold(YANG_2_090R, "Somebody Else"),
				"a grant naming another card is not this card's");
	}

	@Test
	void yangGainsBraveOnlyOnceHisPowerReachesTheThreshold() {
		MainWindow shortOf = new MainWindow();
		shortOf.placeCardInForwardZone(makeForwardWithPowerGrant("Yang", "Earth", 9000, YANG_2_090R));
		assertFalse(shortOf.effectiveP1HasTrait(0, CardData.Trait.BRAVE), "9000 is short of 10000");

		MainWindow at = new MainWindow();
		at.placeCardInForwardZone(makeForwardWithPowerGrant("Yang", "Earth", 10000, YANG_2_090R));
		assertTrue(at.effectiveP1HasTrait(0, CardData.Trait.BRAVE), "the threshold is inclusive");
	}

	// =========================================================================================
	// Lion 10-123R: "Damage 5 -- Lion gains +1000 power and \"If Lion receives damage, the damage
	// is reduced by 1000 instead.\""  The quoted half is the passive-voice spelling of a modifier
	// DamageResolver already applies, so it is rewritten into the canonical wording rather than
	// given a reader of its own.
	// =========================================================================================

	private static final String LION_10_123R =
			"Damage 5 -- Lion gains +1000 power and "
			+ "\"If Lion receives damage, the damage is reduced by 1000 instead.\"";

	@Test
	void lionsPassiveVoiceShieldIsRewrittenIntoTheCanonicalWording() {
		FieldAbility fa = makeFieldAbilityCard("Lion", "Water", "Forward", LION_10_123R)
				.fieldAbilities().get(0);
		assertEquals(5, fa.damageThreshold());
		CardData.SelfGainsQuotedGrant g = CardData.parseSelfGainsQuotedGrant(fa.effectText(), "Lion");
		assertNotNull(g, "the grant used to decline over the passive spelling");
		assertEquals(1000, CardData.parseSelfPowerGrant(fa.effectText(), "Lion"));
		assertEquals(List.of("If Lion is dealt damage, reduce the damage by 1000 instead."),
				g.passiveTexts());
	}

	@Test
	void lionsShieldAndPowerBothWaitForTheDamageGate() {
		MainWindow mw = new MainWindow();
		CardData lion = makeForwardWithPowerGrant("Lion", "Water", 7000, LION_10_123R);
		placeP1Forward(mw, lion);

		assertEquals(7000, mw.effectiveP1ForwardPower(0), "below Damage 5 nothing applies");
		mw.applyDamageToForward(true, 0, 3000, true, false);
		assertEquals(3000, mw.p1ForwardDamage.get(0), "and the damage lands in full");

		giveP1Damage(mw, 5);
		assertEquals(8000, mw.effectiveP1ForwardPower(0), "at Damage 5 the power grant is live");
		mw.applyDamageToForward(true, 0, 3000, true, false);
		assertEquals(5000, mw.p1ForwardDamage.get(0), "and the next 3000 arrives as 2000");
	}

    // =========================================================================================

	// =========================================================================================
	// 17-133S Scarmiglione: "name 1 Element. Scarmiglione gains \"If Scarmiglione deals damage to
	// a Forward of the named Element, double the damage instead.\" (This effect does not end at
	// the end of the turn.)"
	//
	// The Element is written into the clause when the ability resolves, so what is granted is
	// ordinary field-ability text and the doubler's existing readers need no notion of "which
	// Element did this card name". The gate that makes it faithful is the telem group: a reader
	// that doubles to a Forward and ignores it doubles against every Element, which is strictly
	// stronger than the card.
	// =========================================================================================

	private static final String SCARMIGLIONE_NAME_ELEMENT =
			"name 1 Element. Scarmiglione gains \"If Scarmiglione deals damage to a Forward of "
			+ "the named Element, double the damage instead.\" "
			+ "(This effect does not end at the end of the turn.)";

	@Test
	void scarmiglioneGrantsTheDoublerWithTheNamedElementWrittenIn() {
		CardData scarmiglione = makeForward("Scarmiglione", "Earth", 2, 5000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.selectElement(any())).thenReturn("Fire");

		ActionResolver.parse(SCARMIGLIONE_NAME_ELEMENT, scarmiglione).accept(ctx);

		verify(ctx).grantSelfFieldAbilityPermanently(scarmiglione,
				"If Scarmiglione deals damage to a Fire Forward, double the damage instead.");
	}

	@Test
	void scarmiglionesGrantedClauseTakesTheRightArticle() {
		// The clause is logged to the player and read back as printed text, so "a Ice Forward"
		// would be visible. Ice and Earth are the two that need it.
		CardData scarmiglione = makeForward("Scarmiglione", "Earth", 2, 5000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.selectElement(any())).thenReturn("Ice");

		ActionResolver.parse(SCARMIGLIONE_NAME_ELEMENT, scarmiglione).accept(ctx);

		verify(ctx).grantSelfFieldAbilityPermanently(scarmiglione,
				"If Scarmiglione deals damage to an Ice Forward, double the damage instead.");
	}

	@Test
	void scarmiglioneGrantsNothingWhenNoElementIsNamed() {
		CardData scarmiglione = makeForward("Scarmiglione", "Earth", 2, 5000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.selectElement(any())).thenReturn(null);

		ActionResolver.parse(SCARMIGLIONE_NAME_ELEMENT, scarmiglione).accept(ctx);

		verify(ctx, never()).grantSelfFieldAbilityPermanently(any(), any());
	}

	@Test
	void theNamedElementDoublerAppliesOnlyToThatElement() {
		// The fail-open this wiring had to avoid: the reader gates on "forward", and the Element
		// sits inside that same group, so ignoring it would double against every Forward.
		MainWindow mw = new MainWindow();
		CardData scarmiglione = makeForwardWithFieldAbility("Scarmiglione", 2,
				"If Scarmiglione deals damage to a Fire Forward, double the damage instead.");
		placeP1Forward(mw, scarmiglione);

		assertEquals(2, mw.fieldAbilityCombatOutgoingMult(
						scarmiglione, makeForward("Torch", "Fire", 3, 9000)),
				"a Fire Forward is the named Element");
		assertEquals(1, mw.fieldAbilityCombatOutgoingMult(
						scarmiglione, makeForward("Shiva", "Ice", 3, 9000)),
				"an Ice Forward is not, and must not be doubled");
	}

	@Test
	void anUnqualifiedDoublerStillAppliesToEveryElement() {
		// Backward compatibility for the printings that name no Element: telem is null and the
		// reader must not start filtering on it.
		MainWindow mw = new MainWindow();
		CardData plain = makeForwardWithFieldAbility("Plain", 2,
				"If Plain deals damage to a Forward, double the damage instead.");
		placeP1Forward(mw, plain);

		assertEquals(2, mw.fieldAbilityCombatOutgoingMult(plain, makeForward("A", "Fire", 3, 9000)));
		assertEquals(2, mw.fieldAbilityCombatOutgoingMult(plain, makeForward("B", "Ice", 3, 9000)));
	}

	// Kefka 23-004R: "Damage 5 -- Kefka gains +2000 power, Haste and \"If Kefka deals damage to a
	// Forward or your opponent, double the damage instead.\""  The doubler is printed inside the
	// grant, so every reader of it takes the clause list rather than the sentence alone — and the
	// gate the grant carries has to shut it until his controller has taken 5.
	// =========================================================================================

	private static final String KEFKA_23_004R =
			"Damage 5 -- Kefka gains +2000 power, Haste and "
			+ "\"If Kefka deals damage to a Forward or your opponent, double the damage instead.\"";

	@Test
	void kefkasGrantedDoublerWaitsForItsDamageGate() {
		MainWindow mw = new MainWindow();
		CardData kefka  = makeForwardWithPowerGrant("Kefka", "Fire", 7000, KEFKA_23_004R);
		CardData victim = makeForward("Victim", "Ice", 3, 9000);
		placeP1Forward(mw, kefka);

		assertEquals(1, mw.fieldAbilityCombatOutgoingMult(kefka, victim),
				"below Damage 5 the doubler is not live");
		assertFalse(mw.sourceHasOutgoingDmgToOpponentDoubler(kefka), "nor is its other half");

		giveP1Damage(mw, 5);
		assertEquals(2, mw.fieldAbilityCombatOutgoingMult(kefka, victim),
				"the granted clause doubles exactly as a printed one would");
		assertTrue(mw.sourceHasOutgoingDmgToOpponentDoubler(kefka),
				"and the same clause covers his damage to the opponent");
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "Haste comes with it");
		assertEquals(9000, mw.effectiveP1ForwardPower(0), "as does the +2000");
	}

	// =========================================================================================
	// Shikaree G 15-051C: "During each turn, when you cast the second card you've cast, Shikaree G
	// gains \"Shikaree G cannot be blocked.\" until the end of the turn."  An ordinal cast trigger,
	// counted per player per turn — the same trigger Atomos 16-043H and Rosa 14-057H print, the
	// latter spelling its window as a trailing "this turn" instead of a leading "During each turn".
	// =========================================================================================

	private static final String SHIKAREE_G_15_051C =
			"During each turn, when you cast the second card you've cast, Shikaree G gains "
			+ "\"Shikaree G cannot be blocked.\" until the end of the turn.";

	@Test
	void theOrdinalCastTriggerIsAnAutoAbilityRatherThanAFieldAbility() {
		List<AutoAbility> parsed = CardData.parseAutoAbilities(SHIKAREE_G_15_051C);
		assertEquals(1, parsed.size());
		assertEquals("cast nth card 2", parsed.get(0).trigger());
		assertTrue(CardData.parseFieldAbilities(SHIKAREE_G_15_051C, "Forward").isEmpty(),
				"the segment no longer doubles as a standing ability");
	}

	@Test
	void bothSpellingsOfTheOrdinalCastTriggerAreTheSameTrigger() {
		// Rosa 14-057H states the window at the end; Belgemine 24-052L counts Summons rather than
		// cards, which is a different counter and so a different key.
		assertEquals("cast nth card 3", CardData.parseAutoAbilities(
				"When you cast the third card you've cast this turn, activate all the Backups you control.")
				.get(0).trigger());
		assertEquals("cast nth summon 2", CardData.parseAutoAbilities(
				"During each turn, when you cast the second Summon you've cast, choose up to 2 Forwards. "
				+ "Deal them 4000 damage.").get(0).trigger());
	}

	@Test
	void shikareeGsTriggerFiresOnHisControllersSecondCastAndNoOther() {
		// A triggered ability goes on the Stack rather than resolving where it fires, so what this
		// asserts is that it was put there — with Shikaree G as its source and his controller as its
		// owner. Resolution is the Stack's job and is exercised where the Stack is.
		MainWindow mw = new MainWindow();
		CardData shikaree = makeAutoAbilityForward("Shikaree G", "Wind", 8000, SHIKAREE_G_15_051C);
		placeP1Forward(mw, shikaree);

		mw.noteCardCast(makeForward("First", "Wind", 2, 5000), true);
		assertEquals(0, mw.gameState.stackSize(), "one cast is not two");

		mw.noteCardCast(makeForward("Second", "Wind", 2, 5000), true);
		assertEquals(1, mw.gameState.stackSize(), "the second cast fires it");
		StackEntry fired = mw.gameState.peekStack();
		assertSame(shikaree, fired.source());
		assertTrue(fired.isP1(), "it belongs to the player who did the casting");
		assertEquals("cast nth card 2", fired.autoAbility().trigger());
		assertNotNull(ActionResolver.parse(fired.autoAbility().effectText(), shikaree),
				"and the effect it will resolve is one the resolver knows");

		// A third cast is not a second one, so nothing fires again — and the opponent's casts are
		// counted against their own total, never his.
		mw.noteCardCast(makeForward("Third", "Wind", 2, 5000), true);
		mw.noteCardCast(makeForward("Theirs", "Wind", 2, 5000), false);
		mw.noteCardCast(makeForward("TheirSecond", "Wind", 2, 5000), false);
		assertEquals(1, mw.gameState.stackSize(), "the count that matters is his controller's own");
	}

	@Test
	void theEffectShikareeGResolvesIsTheStandingUnblockableShield() {
		// The quoted clause is a self grant the resolver already applies; this is the half the
		// trigger delivers, checked directly so the Stack is not in the way.
		MainWindow mw = new MainWindow();
		CardData shikaree = makeAutoAbilityForward("Shikaree G", "Wind", 8000, SHIKAREE_G_15_051C);
		placeP1Forward(mw, shikaree);
		mw.currentAbilitySource = shikaree;

		ActionResolver.parse(shikaree.autoAbilities().get(0).effectText(), shikaree)
				.accept(mw.buildGameContext(true));
		assertTrue(mw.p1CannotBeBlocked.contains(shikaree), "he cannot be blocked for the turn");
	}

	// =========================================================================================
	// Turn-scoped incoming damage shields: "During your turn, if Garland receives damage, reduce
	// the damage by 2000 instead." (Garland 3-004H) and "If Cagnazzo receives damage during your
	// opponent's turn, reduce the damage by 4000 instead." (Cagnazzo 3-130R).  One modifier with
	// its window printed at either end of the sentence, so both spellings land on FA_DAMAGE_MODIFIER
	// and DamageResolver reads whichever group carried it.
	// =========================================================================================

	private static final String GARLAND_3_004H =
			"During your turn, if Garland receives damage, reduce the damage by 2000 instead.";
	private static final String CAGNAZZO_3_130R =
			"If Cagnazzo receives damage during your opponent's turn, reduce the damage by 4000 instead.";

	/** Seats a self-shielding Forward on P1 and deals it {@code amount}, on {@code turnPlayer}'s turn. */
	private static int damageTakenOnTurnOf(String text, String name, GameState.Player turnPlayer,
			int amount) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard(name, "Fire", "Forward", text));
		mw.gameState.startFirstTurn(turnPlayer);
		mw.applyDamageToForward(true, 0, amount, true, false);
		return mw.p1ForwardDamage.get(0);
	}

	@Test
	void garlandsShieldIsOpenOnlyOnHisControllersOwnTurn() {
		assertEquals(3000, damageTakenOnTurnOf(GARLAND_3_004H, "Garland", GameState.Player.P1, 5000),
				"on his controller's turn the 5000 lands as 3000");
		assertEquals(5000, damageTakenOnTurnOf(GARLAND_3_004H, "Garland", GameState.Player.P2, 5000),
				"on the opponent's turn the shield is shut");
	}

	@Test
	void cagnazzosShieldIsTheMirrorOfGarlandsAndPrintsItsWindowAtTheOtherEnd() {
		assertEquals(1000, damageTakenOnTurnOf(CAGNAZZO_3_130R, "Cagnazzo", GameState.Player.P2, 5000),
				"on the opponent's turn the 5000 lands as 1000");
		assertEquals(5000, damageTakenOnTurnOf(CAGNAZZO_3_130R, "Cagnazzo", GameState.Player.P1, 5000),
				"on his controller's own turn the shield is shut");
	}

	@Test
	void theTurnWindowIsReadOffWhicheverEndItWasPrintedAt() {
		// The two groups are alternatives, never both, and an unqualified printing sets neither —
		// which is what keeps every existing modifier unrestricted.
		Matcher pre = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(GARLAND_3_004H);
		assertTrue(pre.matches());
		assertEquals("your", pre.group("turnpre").trim());
		assertNull(pre.group("turnpost"));

		Matcher post = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(CAGNAZZO_3_130R);
		assertTrue(post.matches());
		assertEquals("your opponent's", post.group("turnpost").trim());
		assertNull(post.group("turnpre"));
		assertNull(post.group("sourceclause"),
				"the window is not offered to the source-clause chain, which reads what dealt the damage");

		Matcher plain = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(
				"If Thancred is dealt damage by a Forward, reduce the damage by 1000 instead.");
		assertTrue(plain.matches());
		assertNull(plain.group("turnpre"));
		assertNull(plain.group("turnpost"));
	}

	// =========================================================================================
	// Yoran-Oran 29-075H: "Auto-abilities, action abilities and special abilities of your Job Mage
	// cannot be cancelled."  The three kinds it lists are every kind of ability there is, so the
	// line it actually draws is between abilities and Summons.  Read per cancellation attempt, and
	// every cancelling effect now funnels through one door so the shield has one place to be honoured.
	// =========================================================================================

	private static final String YORAN_ORAN_29_075H =
			"Auto-abilities, action abilities and special abilities of your Job Mage cannot be cancelled.";

	/** A Stack entry for {@code source}'s auto ability, owned by {@code isP1}. */
	private static StackEntry autoEntryFor(CardData source, boolean isP1) {
		AutoAbility aa = CardData.parseAutoAbilities(
				"When " + source.name() + " enters the field, draw 1 card.").get(0);
		return new StackEntry(source, null, aa, isP1, 0, false, null, false, false, 0, 0);
	}

	/** Seats Yoran-Oran in P1's first Backup slot, where a Backup's field ability is read from. */
	private static MainWindow yoranOranBoard() {
		MainWindow mw = new MainWindow();
		CardData yoran = makeFieldAbilityCard("Yoran-Oran", "Earth", "Backup", YORAN_ORAN_29_075H);
		mw.gameState.getIdentity().put(yoran, true);
		mw.placeCardInFirstBackupSlot(yoran);
		return mw;
	}

	@Test
	void yoranOranShieldsHisJobMagesAbilitiesButNotEveryonesElse() {
		MainWindow mw = yoranOranBoard();
		CardData mage  = makeJobCard("Vivi",   "Fire", "Forward", "Mage");
		CardData thief = makeJobCard("Zidane", "Wind", "Forward", "Thief");

		assertTrue(mw.stackEntryProtectedFromCancel(autoEntryFor(mage, true)),
				"his controller's Job Mage is shielded");
		assertFalse(mw.stackEntryProtectedFromCancel(autoEntryFor(thief, true)),
				"a Job the sentence does not name is not");
		assertFalse(mw.stackEntryProtectedFromCancel(autoEntryFor(mage, false)),
				"\"your\" is his controller's, so the opponent's Job Mage is not");
	}

	@Test
	void yoranOransShieldCoversEveryKindOfAbilityAndNoSummon() {
		MainWindow mw = yoranOranBoard();
		CardData mage = makeJobCard("Vivi", "Fire", "Forward", "Mage");
		ActionAbility action = CardData.parseActionAbilities("《1》: Draw 1 card.").get(0);

		assertTrue(mw.stackEntryProtectedFromCancel(autoEntryFor(mage, true)), "auto ability");
		assertTrue(mw.stackEntryProtectedFromCancel(new StackEntry(mage, action, true)),
				"action ability");
		// A Summon its controller cast is not an ability, however the Job filter reads.
		assertFalse(mw.stackEntryProtectedFromCancel(new StackEntry(mage, null, true)),
				"a Summon is not one of the three kinds the sentence names");
	}

	@Test
	void aProtectedAbilitySurvivesTheCancelDoorItWouldHaveGoneThrough() {
		MainWindow mw = yoranOranBoard();
		StackEntry shielded = autoEntryFor(makeJobCard("Vivi", "Fire", "Forward", "Mage"), true);
		StackEntry exposed  = autoEntryFor(makeJobCard("Zidane", "Wind", "Forward", "Thief"), true);

		assertFalse(mw.cancelStackEntry(shielded), "the cancellation is refused");
		assertFalse(mw.cancelledStackEntries.contains(shielded), "and nothing is recorded");
		assertTrue(mw.cancelStackEntry(exposed));
		assertTrue(mw.cancelledStackEntries.contains(exposed));
	}

	// =========================================================================================
	// Kimahri 7-108H: "The Job Guardian other than Kimahri you control cannot be chosen by your
	// opponent's abilities." and "The Category X Characters other than Kimahri you control cannot
	// be chosen by your opponent's Summons."  The direct spelling of a shield the corpus more often
	// prints as a quoted grant, and the first two printings to filter the set by Job and by Category.
	// Each names one half of the question, so neither covers the other's.
	// =========================================================================================

	private static final String KIMAHRI_7_108H =
			"The Job Guardian other than Kimahri you control cannot be chosen by your opponent's abilities."
			+ "[[br]]The Category X Characters other than Kimahri you control cannot be chosen by "
			+ "your opponent's Summons.";

	/** Kimahri himself: Job Guardian, Category X, with his two shields parsed into IfControlBoosts. */
	private static CardData makeKimahri() {
		return new CardData(null, "Kimahri", "Water", 6, 9000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(KIMAHRI_7_108H, "Forward"),
				CardData.parseIfControlBoosts(KIMAHRI_7_108H, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				"Guardian", "X", null, KIMAHRI_7_108H);
	}

	@Test
	void kimahrisTwoShieldsEachCoverOnlyTheHalfTheyName() {
		MainWindow mw = new MainWindow();
		CardData kimahri  = makeKimahri();
		CardData guardian = makeJobCard("Auron", "Fire", "Forward", "Guardian");
		CardData catX     = makeCategoryForward("Yuna", "Water", "X");
		placeP1Forward(mw, kimahri);
		placeP1Forward(mw, guardian);
		placeP1Forward(mw, catX);
		CardData oppSource = makeForward("Opp Caster", "Wind", 3, 5000);

		// The Job half answers for abilities only.
		assertTrue(mw.isProtectedFromChoice(guardian, true, false, false, oppSource),
				"a Job Guardian is shielded from the opponent's abilities");
		assertFalse(mw.isProtectedFromChoice(guardian, true, false, true, oppSource),
				"but the Job half says nothing about Summons");

		// The Category half answers for Summons only.
		assertTrue(mw.isProtectedFromChoice(catX, true, false, true, oppSource),
				"a Category X Character is shielded from the opponent's Summons");
		assertFalse(mw.isProtectedFromChoice(catX, true, false, false, oppSource),
				"and the Category half says nothing about abilities");
	}

	@Test
	void kimahriShieldsEveryoneButHimselfAndOnlyAgainstHisOpponent() {
		MainWindow mw = new MainWindow();
		CardData kimahri  = makeKimahri();
		CardData guardian = makeJobCard("Auron", "Fire", "Forward", "Guardian");
		placeP1Forward(mw, kimahri);
		placeP1Forward(mw, guardian);
		CardData oppSource = makeForward("Opp Caster", "Wind", 3, 5000);

		// "other than Kimahri" — he is a Job Guardian and a Category X Character himself, and both
		// sentences exclude him by name.
		assertFalse(mw.isProtectedFromChoice(kimahri, true, false, false, oppSource),
				"Kimahri does not shield himself from abilities");
		assertFalse(mw.isProtectedFromChoice(kimahri, true, false, true, oppSource),
				"nor from Summons");
		// "your opponent's" — his controller may still choose their own Forwards.
		assertFalse(mw.isProtectedFromChoice(guardian, true, true, false, kimahri),
				"the shield is opponent-scoped");
	}

	@Test
	void theWidenedFilterDoesNotClaimTheTwoBranchPrinting() {
		// Mayakov 15-121R's "Job Dancer and Card Name Dancer" is two alternative filters, not one,
		// and has its own pattern producing a boost per branch. A lazy Job group would swallow the
		// whole phrase into a filter no card can meet, so the widened one refuses the shape outright.
		List<IfControlBoost> mayakov = CardData.parseIfControlBoosts(
				"The Job Dancer and Card Name Dancer you control cannot be chosen by your opponent's abilities.",
				"Backup");
		assertEquals(2, mayakov.size(), "one boost per branch, and no third from the filtered pattern");
	}

	// =========================================================================================
	// Monk 10-084C: "Dull 1 active Card Name Monk: Monk gains +1000 power until the end of the
	// turn." — a dull cost whose named card carries no "Forward" after it.
	//
	// ACTION_ABILITY_PATTERN required that word, so the whole ability failed to match and the
	// sentence fell through to parseFieldAbilities, where it surfaced as an unrecognised field
	// ability. Making the card-type suffix optional moved six printings back onto the action
	// path: this one, Palom 2-015H, Porom 2-135H, Raijin 27-088C, Cloud 29-005L and Luca 3-023C.
	// =========================================================================================

	private static final String MONK_TEXT =
			"Dull 1 active Card Name Monk: Monk gains +1000 power until the end of the turn.";

	@Test
	void aNamedDullCostParsesWithoutTheForwardSuffix() {
		List<ActionAbility> abilities = CardData.parseActionAbilities(MONK_TEXT);
		assertEquals(1, abilities.size(), "the ability must reach the action path at all");

		List<DullForwardCost> costs = abilities.get(0).dullForwardCosts();
		assertEquals(1, costs.size());
		assertEquals("Monk", costs.get(0).cardName(), "the bare name is the whole filter");
		assertEquals("Character", costs.get(0).cardType(), "no type printed: any card of that name");
		assertEquals("active", costs.get(0).condition());
		assertEquals(1, costs.get(0).count());
		assertEquals("Monk gains +1000 power until the end of the turn.",
				abilities.get(0).effectText());
	}

	@Test
	void theSentenceNoLongerReachesTheFieldAbilitySplitter() {
		assertTrue(CardData.parseFieldAbilities(MONK_TEXT, "Forward").isEmpty(),
				"a cost-and-colon ability is not a field ability");
	}

	@Test
	void theSuffixedFormKeepsWorkingAndStillSplitsTwoNamedCosts() {
		// Ceodore 11-117R prints the suffix on both halves; making it optional must not let the
		// lazy name run through " and " into a card nobody has.
		List<ActionAbility> abilities = CardData.parseActionAbilities(
				"Dull 1 active Card Name Cecil Forward and 1 active Card Name Rosa Forward: "
				+ "Play Ceodore onto the field.");
		assertEquals(1, abilities.size());
		List<DullForwardCost> costs = abilities.get(0).dullForwardCosts();
		assertEquals(2, costs.size(), "two named Forwards, two costs");
		assertEquals("Cecil", costs.get(0).cardName());
		assertEquals("Rosa",  costs.get(1).cardName());
		assertEquals("Forward", costs.get(0).cardType(), "the printed suffix keeps the cost to Forwards");
		assertEquals("Forward", costs.get(1).cardType());
	}

	// A name with no type is any card of that name — 3-023C Luca's "dull 1 active Card Name Rydia"
	// takes a Rydia Backup as readily as a Rydia Forward. The Forward-row default belongs to the
	// unnamed form ("Dull 2 active Forwards"), and a printed "Forward" after the name still holds.
	@Test
	void aNamedDullCostWithNoTypeTakesABackupOfThatName() {
		MainWindow mw = new MainWindow();
		DullForwardCost monk = CardData.parseActionAbilities(MONK_TEXT).get(0).dullForwardCosts().get(0);
		TestCards.placeP1Backup(mw, TestCards.makeBackup("Monk", "Earth", 2));
		assertTrue(mw.autoAbilityTriggers.dullForwardCostSatisfied(monk, true), "a Monk Backup is a Monk");

		DullForwardCost cecil = CardData.parseActionAbilities(
				"Dull 1 active Card Name Cecil Forward and 1 active Card Name Rosa Forward: Play Ceodore onto the field.")
				.get(0).dullForwardCosts().get(0);
		TestCards.placeP1Backup(mw, TestCards.makeBackup("Cecil", "Light", 3));
		assertFalse(mw.autoAbilityTriggers.dullForwardCostSatisfied(cecil, true),
				"Ceodore asks for a Cecil Forward, which a Cecil Backup is not");
	}

	@Test
	void anActiveMonkOnTheFieldCanPayTheCost() {
		MainWindow mw = new MainWindow();
		DullForwardCost cost = CardData.parseActionAbilities(MONK_TEXT).get(0).dullForwardCosts().get(0);

		assertFalse(mw.autoAbilityTriggers.dullForwardCostSatisfied(cost, true),
				"an empty board pays nothing");
		placeP1Forward(mw, makeForward("Monk", "Earth", 2, 5000));
		assertTrue(mw.autoAbilityTriggers.dullForwardCostSatisfied(cost, true));

		mw.p1ForwardStates.set(0, CardState.DULL);
		assertFalse(mw.autoAbilityTriggers.dullForwardCostSatisfied(cost, true),
				"the cost names an active Monk");
	}

	@Test
	void aDifferentlyNamedForwardCannotPayIt() {
		MainWindow mw = new MainWindow();
		DullForwardCost cost = CardData.parseActionAbilities(MONK_TEXT).get(0).dullForwardCosts().get(0);
		placeP1Forward(mw, makeForward("Black Mage", "Earth", 2, 5000));
		assertFalse(mw.autoAbilityTriggers.dullForwardCostSatisfied(cost, true));
	}

	@Test
	void theTwoNameAlternativeIsPayableByEitherName() {
		// Cloud 29-005L: "dull 1 active Card Name Tifa or Card Name Aerith". Only reachable now
		// that the suffix is optional, and the alternative needs its own capture — without it the
		// lazy name grew into "Tifa or Card Name Aerith", which no card is named.
		List<ActionAbility> abilities = CardData.parseActionAbilities(
				"[[s]]Power Cleave[[/]] 《S》《Dull》, dull 1 active Card Name Tifa or Card Name Aerith: "
				+ "Choose 2 Forwards. Break them.");
		assertEquals(1, abilities.size());
		DullForwardCost cost = abilities.get(0).dullForwardCosts().get(0);
		assertEquals("Tifa",   cost.cardName());
		assertEquals("Aerith", cost.orCardName());

		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Aerith", "Fire", 2, 5000));
		assertTrue(mw.autoAbilityTriggers.dullForwardCostSatisfied(cost, true),
				"the alternative name pays it too");
	}

	@Test
	void theImperativeOpponentDamageWordingParses() {
		// Palom 2-015H's Comet reads "Deal your opponent 1 point of damage." with no subject — a
		// record that only became visible once his ability stopped being read as a field ability.
		assertNotNull(ActionResolver.parse("Deal your opponent 1 point of damage.", null));
		assertEquals("DealPlayerDamageToOpponent",
				ActionResolver.matchedPatternName("Deal your opponent 1 point of damage.", null));
	}

	// =========================================================================================
	// Prompto 27-068R: "The Card Name Noctis Forward you control gains Brave and \"This Forward
	// can attack twice per turn.\""
	//
	// A multi-attack permission handed out by a card other than the one that attacks, to a card it
	// names. Its two halves travel separately: the keyword as an ordinary FieldPowerGrant
	// filtered by card name, the permission through MainWindow.maxAttacksPerTurn, which scans the
	// controller's field rather than the attacker's own text. Both are read, so the sentence is
	// only claimed where it is honoured.
	// =========================================================================================

	private static final String PROMPTO_GRANT =
			"The Card Name Noctis Forward you control gains Brave and "
			+ "\"This Forward can attack twice per turn.\"";

	/** Prompto on P1 idx 0, with {@code allies} seated after him. */
	private static MainWindow boardWithPrompto(CardData... allies) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeGrantingForward("Prompto", PROMPTO_GRANT));
		for (CardData ally : allies) placeP1Forward(mw, ally);
		return mw;
	}

	/** A Forward carrying both the FieldAbility and the FieldPowerGrant parsed from {@code text}. */
	private static CardData makeGrantingForward(String name, String text) {
		return new CardData(null, name, "Fire", 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"), List.of(),
				CardData.parseFieldPowerGrants(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false,
				CardData.parseMaxAttacksPerTurn(text, name),
				null, null, null, text);
	}

	@Test
	void promptoGrantParsesAsANameFilteredTraitGrant() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(PROMPTO_GRANT, "Forward");
		assertEquals(1, grants.size(), "the trait half is an ordinary field grant");
		FieldPowerGrant g = grants.get(0);
		assertEquals("Noctis", g.inclCardName());
		assertEquals(Set.of(CardData.Trait.BRAVE), g.grantedTraits());
		assertEquals(0, g.powerBonus(), "the sentence grants no power");
		assertFalse(g.affectsOpponent());
	}

	@Test
	void theQuotedHalfIsReadAsAMultiAttackPermission() {
		CardData.NamedMaxAttacksGrant g = CardData.parseNamedMaxAttacksGrant(PROMPTO_GRANT);
		assertNotNull(g);
		assertEquals("Noctis", g.cardName());
		assertEquals(2, g.maxAttacks());
	}

	@Test
	void aQuotationTheEngineCannotHonourIsNotClaimedAtAll() {
		// The grant is only taken where both halves land. A quotation that is not a permission
		// leaves the trait half unparsed too, rather than granting Brave and dropping the rest.
		String unknown = "The Card Name Noctis Forward you control gains Brave and "
				+ "\"This Forward wins the game.\"";
		assertNull(CardData.parseNamedMaxAttacksGrant(unknown));
		assertTrue(CardData.parseFieldPowerGrants(unknown, "Forward").isEmpty());
	}

	@Test
	void promptoHandsNoctisBraveAndASecondAttack() {
		MainWindow mw = boardWithPrompto(makeForward("Noctis", "Fire", 5, 9000));
		CardData noctis = mw.p1ForwardCards.get(1);

		assertTrue(mw.effectiveP1HasTrait(1, CardData.Trait.BRAVE), "the keyword half");
		assertEquals(2, mw.maxAttacksPerTurn(noctis), "the quoted half");
	}

	@Test
	void theGrantIsNameFilteredOnBothHalves() {
		MainWindow mw = boardWithPrompto(makeForward("Ignis", "Fire", 4, 8000));
		CardData ignis = mw.p1ForwardCards.get(1);

		assertFalse(mw.effectiveP1HasTrait(1, CardData.Trait.BRAVE));
		assertEquals(1, mw.maxAttacksPerTurn(ignis), "and no second attack either");
	}

	@Test
	void thePermissionLapsesWithTheGranter() {
		MainWindow mw = boardWithPrompto(makeForward("Noctis", "Fire", 5, 9000));
		CardData noctis = mw.p1ForwardCards.get(1);
		assertEquals(2, mw.maxAttacksPerTurn(noctis));

		mw.lostAbilitiesCards.add(mw.p1ForwardCards.get(0));
		assertEquals(1, mw.maxAttacksPerTurn(noctis),
				"a granter that has lost its abilities grants nothing");
	}

	@Test
	void aNoctisAcrossTheTableIsUnaffected() {
		MainWindow mw = boardWithPrompto();
		CardData oppNoctis = makeForward("Noctis", "Fire", 5, 9000);
		mw.gameState.getIdentity().put(oppNoctis, false);
		mw.placeP2CardInForwardZone(oppNoctis);

		assertEquals(1, mw.maxAttacksPerTurn(oppNoctis), "the grant reads \"you control\"");
	}

	// =========================================================================================
	// Yuna & Tidus PR-111: "The Category Anniversary Forwards other than Yuna & Tidus you control
	// gain \"This Forward can attack 3 times in the same turn.\""
	//
	// The same permission Prompto hands one named card, handed instead to a filtered set. The
	// sentence grants nothing else, so there is no FieldPowerGrant to carry half of it and
	// MainWindow.maxAttacksPerTurn is the whole of its wiring. The filter is a zero-power
	// FieldPowerGrant used as a predicate, so the Category and the "other than" exclusion are
	// resolved by the same engine every other field grant goes through.
	//
	// "Other than Yuna & Tidus" can only ever exclude the granter itself: the unique-name rule
	// breaks both copies the moment a second one arrives, so no board can hold a second card of
	// that name to test the filter against.
	// =========================================================================================

	private static final String YUNA_TIDUS_GRANT =
			"The Category Anniversary Forwards other than Yuna & Tidus you control gain "
			+ "\"This Forward can attack 3 times in the same turn.\"";

	/** Yuna & Tidus on P1 idx 0, with {@code allies} seated after her. */
	private static MainWindow boardWithYunaAndTidus(CardData... allies) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeAnniversaryGranter("Yuna & Tidus"));
		for (CardData ally : allies) placeP1Forward(mw, ally);
		return mw;
	}

	/** A Category Anniversary Forward carrying the PR-111 field ability. */
	private static CardData makeAnniversaryGranter(String name) {
		return new CardData(null, name, "Wind/Water", 2, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(YUNA_TIDUS_GRANT, "Forward"),
				List.of(), CardData.parseFieldPowerGrants(YUNA_TIDUS_GRANT, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false,
				CardData.parseMaxAttacksPerTurn(YUNA_TIDUS_GRANT, name),
				null, "Anniversary", null, YUNA_TIDUS_GRANT);
	}

	@Test
	void theFilteredGrantReadsItsCategoryExclusionAndCount() {
		CardData.FilteredMaxAttacksGrant g =
				CardData.parseFilteredMaxAttacksGrant(YUNA_TIDUS_GRANT);
		assertNotNull(g);
		assertEquals(3, g.maxAttacks());
		assertEquals("Anniversary", g.filter().categoryFilter());
		assertEquals("Yuna & Tidus", g.filter().exceptCardName());
		assertTrue(g.filter().inclForwards(), "the sentence names Forwards");
		assertFalse(g.filter().inclBackups());
		assertFalse(g.filter().inclMonsters());
	}

	@Test
	void theSentenceGrantsNoPowerOrKeyword() {
		// Nothing else travels with the permission, so no ordinary field grant is parsed off it.
		assertTrue(CardData.parseFieldPowerGrants(YUNA_TIDUS_GRANT, "Forward").isEmpty());
	}

	@Test
	void aQuotationThatIsNotAPermissionIsDeclined() {
		// Vaan 15-044L's sentence opens identically and is read by the unblockability branch; this
		// parser must not claim it on the strength of the target filter alone.
		String vaan = "The Job Sky Pirate Forwards other than Vaan you control gain "
				+ "\"This Forward cannot be blocked by a Forward of cost 3 or more.\"";
		assertNull(CardData.parseFilteredMaxAttacksGrant(vaan));
	}

	@Test
	void anAnniversaryAllyGetsThreeAttacks() {
		MainWindow mw = boardWithYunaAndTidus(
				makeCategoryForward("Snow & Lightning", "Ice", "Anniversary"));
		CardData ally = mw.p1ForwardCards.get(1);

		assertEquals(3, mw.maxAttacksPerTurn(ally));
	}

	@Test
	void theGranterExcludesItselfByName() {
		MainWindow mw = boardWithYunaAndTidus();
		CardData granter = mw.p1ForwardCards.get(0);

		assertEquals(1, mw.maxAttacksPerTurn(granter), "\"other than Yuna & Tidus\"");
	}

	@Test
	void aForwardOfAnotherCategoryIsUnaffected() {
		MainWindow mw = boardWithYunaAndTidus(makeCategoryForward("Ally", "Wind", "X"));
		assertEquals(1, mw.maxAttacksPerTurn(mw.p1ForwardCards.get(1)));
	}

	@Test
	void theFilteredPermissionLapsesWithItsGranter() {
		MainWindow mw = boardWithYunaAndTidus(
				makeCategoryForward("Snow & Lightning", "Ice", "Anniversary"));
		CardData ally = mw.p1ForwardCards.get(1);
		assertEquals(3, mw.maxAttacksPerTurn(ally));

		mw.lostAbilitiesCards.add(mw.p1ForwardCards.get(0));
		assertEquals(1, mw.maxAttacksPerTurn(ally),
				"a granter that has lost its abilities grants nothing");
	}

	@Test
	void anAnniversaryForwardAcrossTheTableIsUnaffected() {
		MainWindow mw = boardWithYunaAndTidus();
		CardData oppAlly = makeCategoryForward("Snow & Lightning", "Ice", "Anniversary");
		mw.gameState.getIdentity().put(oppAlly, false);
		mw.placeP2CardInForwardZone(oppAlly);

		assertEquals(1, mw.maxAttacksPerTurn(oppAlly), "the grant reads \"you control\"");
	}

	@Test
	void theThirdAttackIsActuallyAllowed() {
		MainWindow mw = boardWithYunaAndTidus(
				makeCategoryForward("Snow & Lightning", "Ice", "Anniversary"));
		CardData ally = mw.p1ForwardCards.get(1);

		for (int i = 0; i < 3; i++) {
			assertTrue(mw.hasAttackRemaining(ally), "attack " + (i + 1) + " of 3");
			mw.recordAttackDeclared(ally);
		}
		assertFalse(mw.hasAttackRemaining(ally), "and no fourth");
	}

	// =========================================================================================
	// Snow & Lightning PR-158: "The Category Anniversary Forwards other than Snow & Lightning you
	// control gain Haste and \"When this Forward attacks, choose 1 Character. Dull it and Freeze
	// it.\""
	//
	// The same filtered target as Yuna & Tidus above, handing out a keyword and a triggered
	// ability rather than a permission. The halves travel separately — Haste as an ordinary
	// FieldPowerGrant, the quotation through MainWindow.effectiveAutoAbilities, which every
	// trigger dispatcher reads — and neither is claimed unless both land.
	//
	// The resolver used to describe this as "ChooseCharacter / DullAndFreeze": find() reached
	// inside the quotation, claimed the dull-and-freeze, and dropped the grant, its filter and the
	// attack trigger that gates it. The guard that stops that is dispatched ahead of the choose
	// chain, so a name assertion here is the regression test for it.
	// =========================================================================================

	private static final String SNOW_LIGHTNING_GRANT =
			"The Category Anniversary Forwards other than Snow & Lightning you control gain Haste "
			+ "and \"When this Forward attacks, choose 1 Character. Dull it and Freeze it.\"";

	/** Snow & Lightning on P1 idx 0, with {@code allies} seated after them. */
	private static MainWindow boardWithSnowAndLightning(CardData... allies) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeAnniversaryAbilityGranter());
		for (CardData ally : allies) placeP1Forward(mw, ally);
		return mw;
	}

	/** A Category Anniversary Forward carrying the PR-158 field ability and the grant it produces. */
	private static CardData makeAnniversaryAbilityGranter() {
		return new CardData(null, "Snow & Lightning", "Ice/Lightning", 4, 10000, "Forward",
				false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(),
				CardData.parseFieldAbilities(SNOW_LIGHTNING_GRANT, "Forward"), List.of(),
				CardData.parseFieldPowerGrants(SNOW_LIGHTNING_GRANT, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false,
				CardData.parseMaxAttacksPerTurn(SNOW_LIGHTNING_GRANT, "Snow & Lightning"),
				null, "Anniversary", null, SNOW_LIGHTNING_GRANT);
	}

	@Test
	void theFilteredAbilityGrantReadsItsFilterAndItsQuotation() {
		CardData.FilteredAbilityGrant g =
				CardData.parseFilteredAbilityGrant(SNOW_LIGHTNING_GRANT);
		assertNotNull(g);
		assertEquals("Anniversary", g.filter().categoryFilter());
		assertEquals("Snow & Lightning", g.filter().exceptCardName());
		assertEquals(Set.of(CardData.Trait.HASTE), g.filter().grantedTraits());
		assertEquals(1, g.abilities().size());
		AutoAbility granted = g.abilities().get(0);
		assertEquals("attacks", granted.trigger());
		assertEquals("this Forward", granted.triggerCard(),
				"kept as printed — every dispatcher accepts the self-reference");
	}

	@Test
	void theKeywordHalfIsAnOrdinaryFieldGrant() {
		List<FieldPowerGrant> grants =
				CardData.parseFieldPowerGrants(SNOW_LIGHTNING_GRANT, "Forward");
		assertEquals(1, grants.size());
		FieldPowerGrant g = grants.get(0);
		assertEquals(Set.of(CardData.Trait.HASTE), g.grantedTraits());
		assertEquals("Anniversary", g.categoryFilter());
		assertEquals(0, g.powerBonus(), "the sentence grants no power");
	}

	@Test
	void theChooseChainNoLongerClaimsTheQuotation() {
		assertEquals("FilteredForwardsGrant",
				ActionResolver.matchedPatternName(SNOW_LIGHTNING_GRANT, null));
		assertEquals("FilteredForwardsGrant",
				ActionResolver.fullDescription(SNOW_LIGHTNING_GRANT, null));
	}

	@Test
	void aQuotationNeitherGrantParserAcceptsIsLeftUnread() {
		// Vaan 15-044L opens identically and is read by the unblockability branch instead. Claiming
		// it here would hand out a keyword off a quotation nothing acts on.
		String vaan = "The Job Sky Pirate Forwards other than Vaan you control gain "
				+ "\"This Forward cannot be blocked by a Forward of cost 3 or more.\"";
		assertNull(CardData.parseFilteredAbilityGrant(vaan));
		assertNull(ActionResolver.matchedPatternName(vaan, null));
	}

	@Test
	void anAnniversaryAllyGainsHasteAndTheAttackTrigger() {
		MainWindow mw = boardWithSnowAndLightning(
				makeCategoryForward("Yuna & Tidus", "Wind", "Anniversary"));
		CardData ally = mw.p1ForwardCards.get(1);

		assertTrue(mw.effectiveP1HasTrait(1, CardData.Trait.HASTE), "the keyword half");
		assertTrue(mw.effectiveAutoAbilities(ally).stream()
						.anyMatch(a -> a.trigger().equals("attacks")),
				"the quoted half");
	}

	@Test
	void theAbilityGranterExcludesItself() {
		MainWindow mw = boardWithSnowAndLightning();
		CardData granter = mw.p1ForwardCards.get(0);

		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
		assertTrue(mw.effectiveAutoAbilities(granter).isEmpty(),
				"\"other than Snow & Lightning\" covers both halves");
	}

	@Test
	void aForwardOutsideTheCategoryGetsNeitherHalf() {
		MainWindow mw = boardWithSnowAndLightning(makeCategoryForward("Ally", "Ice", "XIII"));
		CardData ally = mw.p1ForwardCards.get(1);

		assertFalse(mw.effectiveP1HasTrait(1, CardData.Trait.HASTE));
		assertTrue(mw.effectiveAutoAbilities(ally).isEmpty());
	}

	@Test
	void theGrantedTriggerLapsesWithItsGranter() {
		MainWindow mw = boardWithSnowAndLightning(
				makeCategoryForward("Yuna & Tidus", "Wind", "Anniversary"));
		CardData ally = mw.p1ForwardCards.get(1);
		assertFalse(mw.effectiveAutoAbilities(ally).isEmpty());

		mw.lostAbilitiesCards.add(mw.p1ForwardCards.get(0));
		assertTrue(mw.effectiveAutoAbilities(ally).isEmpty(),
				"a granter that has lost its abilities grants nothing");
	}

	@Test
	void anAnniversaryForwardAcrossTheTableGetsNoTrigger() {
		MainWindow mw = boardWithSnowAndLightning();
		CardData oppAlly = makeCategoryForward("Yuna & Tidus", "Wind", "Anniversary");
		mw.gameState.getIdentity().put(oppAlly, false);
		mw.placeP2CardInForwardZone(oppAlly);

		assertTrue(mw.effectiveAutoAbilities(oppAlly).isEmpty(), "the grant reads \"you control\"");
	}

	// The same target prefix also has to read the job-and-card-name union, which Ilmatalle 27-021C
	// and Gilgamesh 27-079H print. A lazy job capture swallows the whole phrase — "Warrior Forwards
	// and Card Name Warrior" — which matches no card, so the grant parses and is then silently
	// inert; that is the trap FIELD_GRANT_JOB_AND_CARD_NAME_PATTERN was split out to avoid, and
	// these two reach the engine through the filtered-grant parsers instead.

	@Test
	void theJobAndCardNameUnionFillsBothFiltersRatherThanOneLongJob() {
		CardData.FilteredMaxAttacksGrant g = CardData.parseFilteredMaxAttacksGrant(
				"The Job Warrior Forwards and Card Name Warrior Forwards you control gain Brave "
				+ "and \"This Forward can attack twice in the same turn.\"");
		assertNotNull(g);
		assertEquals("Warrior", g.filter().jobFilter());
		assertEquals("Warrior", g.filter().inclCardName());
		assertEquals(Set.of(CardData.Trait.BRAVE), g.filter().grantedTraits());
		assertEquals(2, g.maxAttacks());
	}

	@Test
	void eitherBranchOfTheUnionQualifies() {
		// appliesToCard reads two filled filters as alternatives, so a card satisfying one is
		// covered. ANDing them — which the swallowed-job reading amounted to — covered nobody.
		CardData.FilteredMaxAttacksGrant g = CardData.parseFilteredMaxAttacksGrant(
				"The Job Warrior Forwards and Card Name Warrior Forwards you control gain Brave "
				+ "and \"This Forward can attack twice in the same turn.\"");
		CardData byJob  = makeJobForward("Bartz", "Wind", "Warrior");
		CardData byName = makeForward("Warrior", "Fire", 2, 5000);
		CardData neither = makeJobForward("Vaan", "Wind", "Sky Pirate");

		assertTrue(g.filter().appliesToCard(byJob, null),  "matched on Job");
		assertTrue(g.filter().appliesToCard(byName, null), "matched on Card Name");
		assertFalse(g.filter().appliesToCard(neither, null));
	}

	// =========================================================================================
	// Clive 26-005H: "Clive gains all the special abilities of the Job Eikon you own removed from
	// the game."
	//
	// A continuous grant over a zone that keeps moving, so the borrowed abilities are recomputed
	// per query rather than copied once. They are handed back as printed and activated against
	// Clive as their source, which is what makes their 《S》 cost ask for a card named Clive rather
	// than one named after the Eikon that printed the ability.
	// =========================================================================================

	private static final String CLIVE_GRANT =
			"Clive gains all the special abilities of the Job Eikon you own removed from the game.";

	private static final String SPITFLARE_TEXT =
			"[[s]]Spitflare[[/]] 《S》: Choose 1 Forward. Deal it 10000 damage.";

	/** A Forward with the given Job, whose action abilities are parsed from {@code text}. */
	private static CardData makeJobForwardWithAbilities(String name, String job, String text) {
		return new CardData(null, name, "Fire", 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(text), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				job, null, null, text);
	}

	/** Clive on P1 idx 0, with {@code removed} sitting in P1's removed-from-game zone. */
	private static MainWindow boardWithClive(CardData... removed) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityForward("Clive", CLIVE_GRANT));
		for (CardData card : removed) {
			mw.gameState.getIdentity().put(card, true);
			mw.gameState.addToPermanentRfp(card);
		}
		return mw;
	}

	@Test
	void theCliveGrantParsesToItsJob() {
		assertEquals("Eikon", CardData.parseRfgJobSpecialAbilityGrant(CLIVE_GRANT, "Clive"));
	}

	@Test
	void theGrantIsNameCheckedAgainstItsCarrier() {
		assertNull(CardData.parseRfgJobSpecialAbilityGrant(CLIVE_GRANT, "Joshua"),
				"the sentence names who gains the abilities");
	}

	@Test
	void cliveBorrowsTheSpecialsOfARemovedEikon() {
		CardData ifrit = makeJobForwardWithAbilities("Ifrit (XVI)", "Eikon", SPITFLARE_TEXT);
		assertEquals(1, ifrit.actionAbilities().size(), "Spitflare must parse for the test to mean anything");

		MainWindow mw = boardWithClive(ifrit);
		List<ActionAbility> borrowed = mw.rfgJobSpecialAbilities(mw.p1ForwardCards.get(0), true);

		assertEquals(1, borrowed.size());
		assertEquals("Spitflare", borrowed.get(0).abilityName());
		assertTrue(borrowed.get(0).isSpecial());
		assertEquals("Choose 1 Forward. Deal it 10000 damage.", borrowed.get(0).effectText());
	}

	@Test
	void anEmptyRemovedZoneLendsNothing() {
		MainWindow mw = boardWithClive();
		assertTrue(mw.rfgJobSpecialAbilities(mw.p1ForwardCards.get(0), true).isEmpty());
	}

	@Test
	void onlyTheNamedJobIsBorrowedFrom() {
		CardData notAnEikon = makeJobForwardWithAbilities("Torgal", "Wolf", SPITFLARE_TEXT);
		MainWindow mw = boardWithClive(notAnEikon);
		assertTrue(mw.rfgJobSpecialAbilities(mw.p1ForwardCards.get(0), true).isEmpty(),
				"the grant names Job Eikon");
	}

	@Test
	void onlySpecialAbilitiesAreBorrowed() {
		CardData eikon = makeJobForwardWithAbilities("Garuda (XVI)", "Eikon",
				"《Wind》《Dull》: Choose 1 Forward. Deal it 3000 damage.");
		assertEquals(1, eikon.actionAbilities().size());
		assertFalse(eikon.actionAbilities().get(0).isSpecial(), "an ordinary action ability");

		MainWindow mw = boardWithClive(eikon);
		assertTrue(mw.rfgJobSpecialAbilities(mw.p1ForwardCards.get(0), true).isEmpty(),
				"the sentence says special abilities");
	}

	@Test
	void theBorrowedListFollowsTheZoneAndTheCarrier() {
		CardData ifrit = makeJobForwardWithAbilities("Ifrit (XVI)", "Eikon", SPITFLARE_TEXT);
		MainWindow mw = boardWithClive(ifrit);
		CardData clive = mw.p1ForwardCards.get(0);
		assertEquals(1, mw.rfgJobSpecialAbilities(clive, true).size());

		mw.gameState.removeFromPermanentRfp(ifrit);
		assertTrue(mw.rfgJobSpecialAbilities(clive, true).isEmpty(),
				"the pile is re-read per query, not copied once");

		mw.gameState.addToPermanentRfp(ifrit);
		mw.lostAbilitiesCards.add(clive);
		assertTrue(mw.rfgJobSpecialAbilities(clive, true).isEmpty(),
				"and a Clive with no abilities borrows none");
	}

	@Test
	void theOpponentsRemovedEikonsAreNotYours() {
		CardData ifrit = makeJobForwardWithAbilities("Ifrit (XVI)", "Eikon", SPITFLARE_TEXT);
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityForward("Clive", CLIVE_GRANT));
		mw.gameState.getIdentity().put(ifrit, false);
		mw.gameState.addToPermanentRfp(ifrit);

		assertTrue(mw.rfgJobSpecialAbilities(mw.p1ForwardCards.get(0), true).isEmpty(),
				"the grant reads \"you own\"");
	}

	@Test
	void aBorrowedSpecialThatNamesItsOwnCardIsRePointedAtTheCarrier() {
		// Odin (XVI) 24-112L. Both halves of Iron Flash resolve by name at runtime, so left as
		// printed they would activate an Odin that is not on the field.
		CardData odin = makeJobForwardWithAbilities("Odin (XVI)", "Eikon",
				"[[s]]Iron Flash[[/]] 《S》: Activate Odin (XVI). Odin (XVI) can attack once more this turn.");
		MainWindow mw = boardWithClive(odin);
		CardData clive = mw.p1ForwardCards.get(0);

		ActionAbility borrowed = mw.rfgJobSpecialAbilities(clive, true).get(0);
		assertEquals("Activate Clive. Clive can attack once more this turn.", borrowed.effectText());
		assertNotNull(ActionResolver.parse(borrowed.effectText(), clive),
				"and the rewritten text still resolves");
	}

	@Test
	void theRewriteLeavesTheCostsAndRestrictionsAlone() {
		// Garuda (XVI) 29-046L's Aerial Blast — the other Eikon special that names itself, and the
		// one that carries costs and restrictions worth checking survive the copy.
		CardData garuda = makeJobForwardWithAbilities("Garuda (XVI)", "Eikon",
				"[[s]]Aerial Blast[[/]] 《S》《5》《Dull》: Garuda (XVI) deals your opponent 1 point of damage. "
				+ "You can only use this ability during your turn and only once per turn.");
		MainWindow mw = boardWithClive(garuda);

		ActionAbility borrowed = mw.rfgJobSpecialAbilities(mw.p1ForwardCards.get(0), true).get(0);
		// The restriction sentence stays in the text alongside the flags parsed out of it; what
		// matters here is that only the name moved.
		assertEquals("Clive deals your opponent 1 point of damage. "
				+ "You can only use this ability during your turn and only once per turn.",
				borrowed.effectText());
		assertEquals("Aerial Blast", borrowed.abilityName());
		assertTrue(borrowed.isSpecial());
		assertTrue(borrowed.requiresDull());
		assertEquals(5, borrowed.cpCost().size(), "the 《5》 is paid as printed");
		assertTrue(borrowed.yourTurnOnly());
		assertTrue(borrowed.oncePerTurn());
	}

	@Test
	void aSpecialThatNamesNobodyIsHandedBackVerbatim() {
		CardData ifrit = makeJobForwardWithAbilities("Ifrit (XVI)", "Eikon", SPITFLARE_TEXT);
		MainWindow mw = boardWithClive(ifrit);

		assertEquals("Choose 1 Forward. Deal it 10000 damage.",
				mw.rfgJobSpecialAbilities(mw.p1ForwardCards.get(0), true).get(0).effectText());
	}

	@Test
	void theRewriteIsANoOpWhenBorrowerAndPrinterShareAName() {
		assertEquals("Activate Clive.",
				ActionResolver.substituteSourceName("Activate Clive.", "Clive", "Clive"));
		assertEquals("Activate Clive.",
				ActionResolver.substituteSourceName("Activate Odin (XVI).", "Odin (XVI)", "Clive"),
				"and a parenthesised name is replaced literally, parentheses and all");
	}

	// =========================================================================================
	// Rydia 28-072L: "During your opponent's turn, all the Forwards you control gain +2000 power."
	//
	// The mirror of the "during your turn" window FieldPowerGrant already carried. A real record
	// component rather than an ANY_PARTY-style sentinel: yourTurnOnly is a boolean with no spare
	// value to overload, and both sites that gate on a window now read the two together through
	// MainWindow.fpgTurnWindowOpen.
	// =========================================================================================

	private static final String RYDIA_GRANT =
			"During your opponent's turn, all the Forwards you control gain +2000 power.";

	/** Rydia on P1 idx 0 with an ally behind her, and the turn set to the named player. */
	private static MainWindow boardWithRydia(boolean p1sTurn) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeGrantingForward("Rydia", RYDIA_GRANT));
		placeP1Forward(mw, makeForward("Ally", "Earth", 3, 7000));
		advanceTo(mw, p1sTurn ? GameState.Player.P1 : GameState.Player.P2, GameState.GamePhase.MAIN_1);
		return mw;
	}

	@Test
	void theOpponentTurnWindowIsCapturedRatherThanDropped() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(RYDIA_GRANT, "Forward");
		assertEquals(1, grants.size());
		FieldPowerGrant g = grants.get(0);
		assertTrue(g.oppTurnOnly(), "the window the sentence names");
		assertFalse(g.yourTurnOnly(), "and not the other one");
		assertEquals(2000, g.powerBonus());
		assertTrue(g.inclForwards());
		assertFalse(g.inclBackups());
	}

	@Test
	void theSameSentenceWithoutAWindowCarriesNeitherFlag() {
		FieldPowerGrant g = CardData.parseFieldPowerGrants(
				"The Forwards you control gain +2000 power.", "Forward").get(0);
		assertFalse(g.oppTurnOnly());
		assertFalse(g.yourTurnOnly(), "an unqualified grant is always open");
	}

	@Test
	void theYourTurnSpellingLandsOnTheOtherFlag() {
		FieldPowerGrant g = CardData.parseFieldPowerGrants(
				"During your turn, all the Forwards you control gain +2000 power.", "Forward").get(0);
		assertTrue(g.yourTurnOnly());
		assertFalse(g.oppTurnOnly());
	}

	@Test
	void rydiaBoostsOnlyDuringTheOpponentsTurn() {
		assertEquals(7000, boardWithRydia(true).effectiveP1ForwardPower(1),
				"her controller's turn — the window is shut");
		assertEquals(9000, boardWithRydia(false).effectiveP1ForwardPower(1),
				"the opponent's turn — the window is open");
	}

	@Test
	void theWindowIsReadAgainstTheGrantsOwnSide() {
		// "Your" in a card's own text is its controller's, so a Rydia the CPU controls opens on
		// P1's turn — the same sentence, the other way round.
		MainWindow mw = new MainWindow();
		CardData rydia = makeGrantingForward("Rydia", RYDIA_GRANT);
		CardData ally  = makeForward("Ally", "Earth", 3, 7000);
		mw.gameState.getIdentity().put(rydia, false);
		mw.gameState.getIdentity().put(ally, false);
		mw.placeP2CardInForwardZone(rydia);
		mw.placeP2CardInForwardZone(ally);

		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		assertEquals(9000, mw.effectiveP2ForwardPower(1), "P1's turn is P2's opponent's turn");
		advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
		assertEquals(7000, mw.effectiveP2ForwardPower(1));
	}

	// =========================================================================================
	// Ghis 2-126R: "If Ghis is dealt damage by abilities other than special abilities, the damage
	// becomes 0 instead."
	//
	// The only printing in the corpus that draws the line between the two kinds of ability — rule
	// 6-1-1 makes a special ability a kind of its own, and this shield lets it through while
	// stopping every other ability. Answering it needs to know what kind is resolving, which is
	// what MainWindow.currentAbilityIsSpecial records alongside currentAbilitySource.
	// =========================================================================================

	private static final String GHIS_SHIELD =
			"If Ghis is dealt damage by abilities other than special abilities, "
			+ "the damage becomes 0 instead.";

	/** Ghis alone on P1 idx 0. */
	private static MainWindow boardWithGhis() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldAbilityCard("Ghis", "Water", "Forward", GHIS_SHIELD));
		return mw;
	}

	private static int damageGhis(MainWindow mw, boolean fromAbility, boolean special, boolean summon) {
		mw.currentAbilityIsSpecial  = special;
		mw.currentResolutionIsSummon = summon;
		try {
			return mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 8000, fromAbility, false);
		} finally {
			mw.currentAbilityIsSpecial   = false;
			mw.currentResolutionIsSummon = false;
		}
	}

	@Test
	void theGhisShieldParsesWithItsSourceClause() {
		Matcher m = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(GHIS_SHIELD);
		assertTrue(m.matches(), "the clause used to run past the comma and fail the whole sentence");
		assertEquals("Ghis", m.group("card").trim());
		assertEquals("0", m.group("setsto"));
		assertTrue(m.group("sourceclause").toLowerCase().contains("other than special abilit"));
	}

	@Test
	void ghisZeroesOrdinaryAbilityDamage() {
		assertEquals(0, damageGhis(boardWithGhis(), true, false, false));
	}

	@Test
	void aSpecialAbilityGetsThrough() {
		assertEquals(8000, damageGhis(boardWithGhis(), true, true, false),
				"the one kind the sentence names as an exception");
	}

	@Test
	void aSummonAndBattleDamageBothGetThrough() {
		assertEquals(8000, damageGhis(boardWithGhis(), true, false, true),
				"a Summon is not an ability");
		assertEquals(8000, damageGhis(boardWithGhis(), false, false, false),
				"nor is battle damage");
	}

	// =========================================================================================
	// Aerith 3-050L: "The Forwards you control cannot be chosen by your opponent's Backup
	// abilities."
	//
	// The only printing that narrows a chosen-immunity by the *source's* card type. It rides the
	// existing IfControlBoost shield — the pattern already reads "The [filter] you control cannot
	// be chosen by your opponent's [scope]" — with one added field naming the type, and the
	// choosing card threaded down to the check that reads it.
	// =========================================================================================

	private static final String AERITH_SHIELD =
			"The Forwards you control cannot be chosen by your opponent's Backup abilities.";

	/** A Backup carrying the IfControlBoosts parsed from {@code text}, in P1 slot 0. */
	private static CardData placeP1IcbBackup(MainWindow mw, String name, String text) {
		CardData backup = new CardData(null, name, "Wind", 3, 0, "Backup", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Backup"),
				CardData.parseIfControlBoosts(text, "Backup"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
		mw.gameState.getIdentity().put(backup, true);
		mw.p1BackupCards[0]  = backup;
		mw.p1BackupStates[0] = CardState.ACTIVE;
		return backup;
	}

	@Test
	void theAerithShieldRecordsItsSourceType() {
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(AERITH_SHIELD, "Backup");
		assertEquals(1, boosts.size());
		IfControlBoost icb = boosts.get(0);
		assertEquals("Backup", icb.chosenImmunitySourceType());
		assertTrue(icb.cannotBeChosenByAbilities());
		assertFalse(icb.cannotBeChosenBySummons(), "a Summon has no card type to match");
		assertTrue(icb.chosenImmunityOpponentOnly());
	}

	@Test
	void aShieldNamingNoTypeStillCoversEverySource() {
		IfControlBoost icb = CardData.parseIfControlBoosts(
				"The Forwards you control cannot be chosen by your opponent's abilities.", "Backup").get(0);
		assertNull(icb.chosenImmunitySourceType());
		assertTrue(icb.admitsChooserSource(makeForward("Anyone", "Fire", 3, 7000)),
				"no type named means no narrowing");
	}

	@Test
	void anUnknownChoosingCardIsAdmitted() {
		IfControlBoost icb = CardData.parseIfControlBoosts(AERITH_SHIELD, "Backup").get(0);
		assertTrue(icb.admitsChooserSource(null),
				"unknown is not \"not a Backup\" — refusing it would narrow every existing grant");
	}

	@Test
	void onlyAnOpposingBackupsAbilityIsTurnedAway() {
		MainWindow mw = new MainWindow();
		placeP1IcbBackup(mw, "Aerith", AERITH_SHIELD);
		CardData cloud = makeForward("Cloud", "Fire", 3, 7000);
		placeP1Forward(mw, cloud);

		CardData oppBackup  = makeJobCard("Chocobo", "Fire", "Backup", "Chocobo");
		CardData oppForward = makeForward("Sephiroth", "Fire", 5, 9000);
		CardData oppSummon  = makeSummon("Firaga", "Fire", 2, "");
		mw.gameState.getIdentity().put(oppBackup,  false);
		mw.gameState.getIdentity().put(oppForward, false);
		mw.gameState.getIdentity().put(oppSummon,  false);

		assertTrue(mw.isProtectedFromChoice(cloud, true, false, false, oppBackup),
				"a Backup's ability is what the sentence names");
		assertFalse(mw.isProtectedFromChoice(cloud, true, false, false, oppForward),
				"a Forward's ability is not");
		assertFalse(mw.isProtectedFromChoice(cloud, true, false, true, oppSummon),
				"and a Summon is not an ability at all");
	}

	@Test
	void aerithDoesNotShieldAgainstHerOwnControllersBackups() {
		MainWindow mw = new MainWindow();
		placeP1IcbBackup(mw, "Aerith", AERITH_SHIELD);
		CardData cloud = makeForward("Cloud", "Fire", 3, 7000);
		placeP1Forward(mw, cloud);

		CardData ownBackup = makeJobCard("Chocobo", "Fire", "Backup", "Chocobo");
		mw.gameState.getIdentity().put(ownBackup, true);
		assertFalse(mw.isProtectedFromChoice(cloud, true, true, false, ownBackup),
				"the sentence reads \"your opponent's\"");
	}

	@Test
	void theShieldReachesOnlyForwards() {
		MainWindow mw = new MainWindow();
		CardData aerith = placeP1IcbBackup(mw, "Aerith", AERITH_SHIELD);
		CardData oppBackup = makeJobCard("Chocobo", "Fire", "Backup", "Chocobo");
		mw.gameState.getIdentity().put(oppBackup, false);

		assertFalse(mw.isProtectedFromChoice(aerith, true, false, false, oppBackup),
				"Aerith is a Backup, and the grant names Forwards");
	}

	// =========================================================================================
	// Sherlotta 8-053H (and her reprint Re-066H): "You may put Sherlotta into the Break Zone to
	// produce 1 CP of any Element in order to pay a CP cost. (This can be in addition to dulling
	// Sherlotta for CP.)"
	//
	// A second, independent way for one Backup to pay: the payment dialog offers her twice, once
	// to dull and once — captioned "Break" — to put into the Break Zone for CP of a chosen
	// Element. Both may be taken in the same payment, which is why the break selections travel in
	// their own map rather than as more entries in the dull one, all the way out to the wire.
	// =========================================================================================

	private static final String SHERLOTTA_REPRINT =
			"You may put Sherlotta into the Break Zone to produce 1 CP of any Element "
			+ "in order to pay a CP cost. (This can be in addition to dulling Sherlotta for CP.)";

	private static final String SHERLOTTA_ORIGINAL =
			"If you pay a CP, you may put Sherlotta into the Break Zone to produce 1 CP of any "
			+ "Element. (You can dull Sherlotta to pay the CP.)";

	/** Sherlotta in P1 Backup slot 0, in the given state. */
	private static MainWindow boardWithSherlotta(String text, CardState state) {
		MainWindow mw = new MainWindow();
		CardData s = makeFieldAbilityCard("Sherlotta", "Wind", "Backup", text);
		mw.gameState.getIdentity().put(s, true);
		mw.p1BackupCards[0]  = s;
		mw.p1BackupStates[0] = state;
		return mw;
	}

	@Test
	void bothPrintingsOfTheBreakForCpPermissionReadTheSame() {
		assertEquals(1, CardData.parseBreakSelfForCpAmount(SHERLOTTA_REPRINT,  "Sherlotta"));
		assertEquals(1, CardData.parseBreakSelfForCpAmount(SHERLOTTA_ORIGINAL, "Sherlotta"));
	}

	@Test
	void thePermissionIsSelfNamed() {
		assertEquals(0, CardData.parseBreakSelfForCpAmount(SHERLOTTA_REPRINT, "Cid"),
				"the sentence spends the card it is printed on");
	}

	@Test
	void aDulledSherlottaCanStillBeBroken() {
		// The whole point of the reminder text: the break is a payment of its own, so the slot is
		// offered whatever state the Backup is in.
		assertEquals(Map.of(0, 1),
				boardWithSherlotta(SHERLOTTA_REPRINT, CardState.ACTIVE).breakForCpBackupSlots(true));
		assertEquals(Map.of(0, 1),
				boardWithSherlotta(SHERLOTTA_REPRINT, CardState.DULL).breakForCpBackupSlots(true));
	}

	@Test
	void aBackupWithoutThePermissionIsNotOffered() {
		MainWindow mw = new MainWindow();
		CardData plain = makeJobCard("Chocobo", "Wind", "Backup", "Chocobo");
		mw.gameState.getIdentity().put(plain, true);
		mw.p1BackupCards[0] = plain;
		assertTrue(mw.breakForCpBackupSlots(true).isEmpty());
	}

	@Test
	void aSherlottaWhoHasLostHerAbilitiesPaysNothing() {
		MainWindow mw = boardWithSherlotta(SHERLOTTA_REPRINT, CardState.ACTIVE);
		mw.lostAbilitiesCards.add(mw.p1BackupCards[0]);
		assertTrue(mw.breakForCpBackupSlots(true).isEmpty());
	}

	@Test
	void breakingHerBanksTheChosenElementAndEmptiesTheSlot() {
		MainWindow mw = boardWithSherlotta(SHERLOTTA_REPRINT, CardState.DULL);
		CardData sherlotta = mw.p1BackupCards[0];

		mw.breakBackupsForCp(true, Map.of(0, "Fire"));

		assertEquals(1, mw.gameState.getP1CpForElement("Fire"), "1 CP of the chosen Element");
		assertNull(mw.p1BackupCards[0], "and the slot is empty");
		assertTrue(mw.gameState.getP1BreakZone().contains(sherlotta));
	}

	@Test
	void theBreakReportsTheCpItProducedToItsCaller() {
		// executePlay merges this into its own accumulator, which is what lets the clear step
		// reach an off-Element CP the cast did not need.
		MainWindow mw = boardWithSherlotta(SHERLOTTA_REPRINT, CardState.ACTIVE);
		assertEquals(Map.of("Water", 1), mw.breakBackupsForCp(true, Map.of(0, "Water")));
	}

	@Test
	void theBreakCrossesTheWireWithThePlay() {
		CardData card = makeForward("Cast Me", "Wind", 2, 5000);
		JSONObject payload = RemoteOpponent.playCardAction(card, 0, List.of(), List.of(0),
				Map.of(), List.of(), Map.of(0, "Water")).payload();
		assertEquals("Water", payload.getJSONObject("backupBreaks").getString("0"));
		assertEquals(0, payload.getJSONArray("backups").getInt(0),
				"the same slot may be dulled and broken, so the two travel separately");
	}

	@Test
	void aSherlottaDulledAndBrokenInOnePaymentPaysTwice() {
		// The reminder text's whole point. The dull step has to see her on the field and the break
		// step has to follow it, which is why the break is spent inside executePlay rather than
		// before it.
		MainWindow mw = new MainWindow();
		CardData sherlotta = makeFieldAbilityCard("Sherlotta", "Wind", "Backup", SHERLOTTA_REPRINT);
		mw.gameState.getIdentity().put(sherlotta, true);
		mw.p1BackupCards[0]  = sherlotta;
		mw.p1BackupStates[0] = CardState.ACTIVE;
		CardData cast = makeForward("Cast Me", "Wind", 2, 5000);
		mw.gameState.getP1Hand().add(cast);

		mw.executePlay(true, cast, 0, List.of(), List.of(0), Map.of(), null, false, Map.of(0, "Wind"));

		assertNull(mw.p1BackupCards[0], "she was broken as well as dulled");
		assertTrue(mw.gameState.getP1BreakZone().contains(sherlotta));
		assertEquals(1, mw.p1ForwardCards.size(), "and the 2 CP covered the cost");
		assertEquals(cast, mw.p1ForwardCards.get(0));
	}

	@Test
	void anOpponentsBreakRunsAgainstTheirOwnBoard() {
		MainWindow mw = new MainWindow();
		CardData s = makeFieldAbilityCard("Sherlotta", "Wind", "Backup", SHERLOTTA_REPRINT);
		mw.gameState.getIdentity().put(s, false);
		mw.p2BackupCards[0]  = s;
		mw.p2BackupStates[0] = CardState.ACTIVE;

		mw.breakBackupsForCp(false, Map.of(0, "Ice"));

		assertEquals(1, mw.gameState.getP2CpForElement("Ice"));
		assertNull(mw.p2BackupCards[0]);
		assertTrue(mw.gameState.getP2BreakZone().contains(s));
	}

	@Test
	void anOffElementBreakCpDoesNotLingerInTheBank() {
		// The reason the break reports what it produced: a Fire CP made to help pay for a Wind
		// card is still CP, and the clear step only reaches Elements it knows about.
		MainWindow mw = new MainWindow();
		CardData sherlotta = makeFieldAbilityCard("Sherlotta", "Wind", "Backup", SHERLOTTA_REPRINT);
		CardData helper    = makeJobCard("Chocobo", "Wind", "Backup", "Chocobo");
		mw.gameState.getIdentity().put(sherlotta, true);
		mw.gameState.getIdentity().put(helper, true);
		mw.p1BackupCards[0]  = sherlotta;  mw.p1BackupStates[0] = CardState.ACTIVE;
		mw.p1BackupCards[1]  = helper;     mw.p1BackupStates[1] = CardState.ACTIVE;
		CardData cast = makeForward("Cast Me", "Wind", 2, 5000);
		mw.gameState.getP1Hand().add(cast);

		// Wind from the Chocobo, Fire from breaking Sherlotta — 2 CP for a cost of 2.
		mw.executePlay(true, cast, 0, List.of(), List.of(1), Map.of(), null, false, Map.of(0, "Fire"));

		assertEquals(1, mw.p1ForwardCards.size(), "the cast went through");
		assertEquals(0, mw.gameState.getP1CpForElement("Fire"), "and the off-Element CP was cleared with it");
		assertEquals(0, mw.gameState.getP1CpForElement("Wind"));
	}

	@Test
	void everyPaymentWindowIsOfferedTheBreakCopies() {
		// Her text says "in order to pay a CP cost", which is any of them. This is the shared
		// reader all seven payment paths are handed; a window that stopped asking for it would
		// silently drop the payment, and there is no headless way to open one and look.
		MainWindow mw = boardWithSherlotta(SHERLOTTA_REPRINT, CardState.ACTIVE);
		assertEquals(Map.of(0, 1), mw.breakForCpBackupSlots(true));
		assertTrue(mw.breakForCpBackupSlots(false).isEmpty(), "and only on her own controller's side");
	}

	@Test
	void whatOnlySherlottaCanPayForIsOfferedToHerPlayer() {
		for (boolean sherlotta : new boolean[] {true, false}) {
			MainWindow mw = boardWithSherlotta(sherlotta ? SHERLOTTA_REPRINT : "Draw 1 card.", CardState.DULL);
			CardData one = makeForward("One", "Fire", 1, 3000), two = makeForward("Two", "Fire", 2, 5000);
			assertEquals(sherlotta, mw.canAffordCard(one, -1), "a cast");
			assertFalse(mw.canAffordCard(two, -1), "she makes 1 CP");
			assertEquals(sherlotta, mw.costs.canAffordWarpCost(
					dealt("Warper", "Ice", "Forward", 5, 8000, null, null, "Warp 2 -- 《Ice》"), -1), "a Warp cost");
			assertEquals(sherlotta, mw.costs.canAffordPrimingCost(
					dealt("Primer", "Fire", "Forward", 5, 8000, null, null, "Priming \"Ifrit\" -- 《Fire》")), "a Priming cost");
			assertFalse(mw.costs.canAffordPrimingCost(
					dealt("Primer", "Fire", "Forward", 5, 8000, null, null, "Priming \"Ifrit\" -- 《Fire》《1》")), "a Priming cost of 2 CP");
			CardData user = dealt("User", "Ice", "Forward", 5, 8000, null, null, "《Ice》: Draw 1 card.[[br]]《Ice》《1》: Draw 2 cards.");
			assertEquals(sherlotta, mw.canAffordAbilityCost(user.actionAbilities().get(0), true), "an ability");
			assertFalse(mw.canAffordAbilityCost(user.actionAbilities().get(1), true), "an ability of 2 CP");
			assertFalse(mw.canAffordCpTokens(List.of("Ice"), 1, true), "a cost paid at resolution, whose payment does not offer her");
		}
	}

	// =========================================================================================
	// Warrior of Light 1-005R: "If Warrior of Light deals damage to a Forward of cost 4 or more,
	// double the damage instead."
	//
	// The doubler itself was already read on both damage paths; what was missing was that the
	// ability-damage reader consulted the printed field-ability list rather than the effective
	// one, so a granted copy doubled nothing and a source that had lost its abilities doubled
	// anyway. Both readers now ask the same three questions the combat one always did.
	// =========================================================================================

	private static final String WOL_DOUBLER =
			"If Warrior of Light deals damage to a Forward of cost 4 or more, double the damage instead.";

	@Test
	void theCostGatedDoublerParsesWithItsThreshold() {
		Matcher m = AutoAbilityTriggers.FA_DOUBLE_DAMAGE_VS_COST_THRESHOLD.matcher(WOL_DOUBLER);
		assertTrue(m.find());
		assertEquals("Warrior of Light", m.group("name").trim());
		assertEquals("4", m.group("cost"));
	}

	@Test
	void theDoublerAppliesOnlyAtOrAboveTheNamedCost() {
		MainWindow mw = new MainWindow();
		CardData wol = makeFieldAbilityCard("Warrior of Light", "Fire", "Forward", WOL_DOUBLER);
		placeP1Forward(mw, wol);

		assertEquals(2, mw.fieldAbilityCombatOutgoingMult(wol, makeForward("Big", "Ice", 4, 9000)),
				"cost 4 clears the threshold");
		assertEquals(2, mw.fieldAbilityCombatOutgoingMult(wol, makeForward("Bigger", "Ice", 7, 9000)));
		assertEquals(1, mw.fieldAbilityCombatOutgoingMult(wol, makeForward("Small", "Ice", 3, 5000)),
				"cost 3 does not");
	}

	@Test
	void aWarriorOfLightWithNoAbilitiesDoublesNothing() {
		MainWindow mw = new MainWindow();
		CardData wol = makeFieldAbilityCard("Warrior of Light", "Fire", "Forward", WOL_DOUBLER);
		placeP1Forward(mw, wol);
		mw.lostAbilitiesCards.add(wol);
		assertEquals(1, mw.fieldAbilityCombatOutgoingMult(wol, makeForward("Big", "Ice", 5, 9000)));
	}

	@Test
	void theDoublerIsNameCheckedAgainstItsCarrier() {
		// The sentence names who deals the damage. A card carrying a copy that names somebody else
		// doubles nothing — the same check both engine readers make.
		MainWindow mw = new MainWindow();
		CardData impostor = makeFieldAbilityCard("Firion", "Fire", "Forward", WOL_DOUBLER);
		placeP1Forward(mw, impostor);
		assertEquals(1, mw.fieldAbilityCombatOutgoingMult(impostor, makeForward("Big", "Ice", 5, 9000)));
	}

	// =========================================================================================
	// Bahamut (XVI) 29-115L: "During each turn, when an auto-ability triggered from your
	// opponent's Forward is put on the stack for the first time in that turn, cancel its effect"
	//
	// Read as the entry goes on the Stack rather than as it resolves — the sentence counts what is
	// put on, so an entry cancelled by something else has still spent the reply. Its once-per-turn
	// record is per carrier and clears at every turn boundary, since "during each turn" covers the
	// opponent's turns too; that is the shape Edge 15-045H's shield already uses.
	// =========================================================================================

	private static final String BAHAMUT_CANCEL =
			"During each turn, when an auto-ability triggered from your opponent's Forward is put "
			+ "on the stack for the first time in that turn, cancel its effect";

	/** An auto-ability stack entry from a Forward on {@code isP1}'s side. */
	private static StackEntry oppAutoEntry(CardData source, boolean isP1) {
		return new StackEntry(source, null,
				CardData.parseAutoAbilities("When " + source.name() + " enters the field, draw 1 card.").get(0),
				isP1, 0, false, null, false, false, 0, 0);
	}

	/** Bahamut on P2's field, facing a P1 Forward whose auto abilities are about to trigger. */
	private static MainWindow boardWithBahamut() {
		MainWindow mw = new MainWindow();
		CardData bahamut = makeFieldAbilityCard("Bahamut (XVI)", "Light", "Forward", BAHAMUT_CANCEL);
		mw.gameState.getIdentity().put(bahamut, false);
		mw.placeP2CardInForwardZone(bahamut);
		return mw;
	}

	@Test
	void theStackCancelParsesDespiteItsMissingPeriod() {
		assertTrue(AutoAbilityTriggers.FA_CANCEL_FIRST_OPP_FORWARD_AUTO
				.matcher(BAHAMUT_CANCEL.trim()).matches(),
				"the printing ends mid-clause with no period, which is how it scrapes");
	}

	@Test
	void bahamutCancelsTheFirstOpposingForwardAutoOfTheTurn() {
		MainWindow mw = boardWithBahamut();
		CardData attacker = makeForward("Cloud", "Fire", 3, 7000);
		placeP1Forward(mw, attacker);

		StackEntry first = oppAutoEntry(attacker, true);
		mw.gameState.pushStack(first);
		mw.cancelFirstOppForwardAuto(first);
		assertTrue(mw.cancelledStackEntries.contains(first));
	}

	@Test
	void onlyTheFirstOneEachTurnIsCancelled() {
		MainWindow mw = boardWithBahamut();
		CardData attacker = makeForward("Cloud", "Fire", 3, 7000);
		placeP1Forward(mw, attacker);

		StackEntry first  = oppAutoEntry(attacker, true);
		StackEntry second = oppAutoEntry(attacker, true);
		mw.cancelFirstOppForwardAuto(first);
		mw.cancelFirstOppForwardAuto(second);

		assertTrue(mw.cancelledStackEntries.contains(first));
		assertFalse(mw.cancelledStackEntries.contains(second), "the reply is spent for the turn");
	}

	@Test
	void bahamutLeavesHisOwnSidesAutoAbilitiesAlone() {
		MainWindow mw = boardWithBahamut();
		CardData ally = makeForward("Dion", "Light", 4, 8000);
		mw.gameState.getIdentity().put(ally, false);
		mw.placeP2CardInForwardZone(ally);

		StackEntry own = oppAutoEntry(ally, false);
		mw.cancelFirstOppForwardAuto(own);
		assertFalse(mw.cancelledStackEntries.contains(own), "the sentence reads \"your opponent's\"");
	}

	@Test
	void aBackupsAutoAbilityIsNotAForwards() {
		MainWindow mw = boardWithBahamut();
		CardData backup = makeJobCard("Chocobo", "Fire", "Backup", "Chocobo");
		mw.gameState.getIdentity().put(backup, true);
		mw.p1BackupCards[0] = backup;

		StackEntry fromBackup = oppAutoEntry(backup, true);
		mw.cancelFirstOppForwardAuto(fromBackup);
		assertFalse(mw.cancelledStackEntries.contains(fromBackup));
	}

	@Test
	void anActionAbilityOnTheStackIsNotAnAutoAbility() {
		MainWindow mw = boardWithBahamut();
		CardData attacker = makeForward("Cloud", "Fire", 3, 7000);
		placeP1Forward(mw, attacker);

		ActionAbility aa = CardData.parseActionAbilities("《1》: Draw 1 card.").get(0);
		StackEntry action = new StackEntry(attacker, aa, true);
		mw.cancelFirstOppForwardAuto(action);
		assertFalse(mw.cancelledStackEntries.contains(action));
	}

	@Test
	void aBahamutWithNoAbilitiesCancelsNothing() {
		MainWindow mw = boardWithBahamut();
		CardData attacker = makeForward("Cloud", "Fire", 3, 7000);
		placeP1Forward(mw, attacker);
		mw.lostAbilitiesCards.add(mw.p2ForwardCards.get(0));

		StackEntry first = oppAutoEntry(attacker, true);
		mw.cancelFirstOppForwardAuto(first);
		assertFalse(mw.cancelledStackEntries.contains(first));
	}

	// =========================================================================================
	// Wakka 16-138S: "You can remove 3 Reel Counters from Wakka to use Wakka's special ability
	// without paying the cost."
	//
	// A third way to pay a Special, alongside the same-named discard and Glaciela Wezette
	// 17-113L's Crystal — and the widest of the three, since "without paying the cost" waives the
	// whole cost rather than standing in for the 《S》. The activation is handed a cost-stripped
	// copy of the ability, which is what stops it going back to ask for a discard.
	// =========================================================================================

	private static final String WAKKA_WAIVER =
			"You can remove 3 Reel Counters from Wakka to use Wakka's special ability "
			+ "without paying the cost.";

	private static final String WAKKA_SPECIAL =
			"[[s]]Aurochs Spirit[[/]] 《S》《Water》: Choose 1 Forward. "
			+ "It loses all abilities until the end of the turn. Break it.";

	/** Wakka on P1 idx 0 carrying {@code counters} Reel Counters. */
	private static MainWindow boardWithWakka(int counters) {
		MainWindow mw = new MainWindow();
		String text = WAKKA_WAIVER + "[[br]]" + WAKKA_SPECIAL;
		CardData wakka = new CardData(null, "Wakka", "Water", 4, 8000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(text), List.of(),
				CardData.parseFieldAbilities(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				"Guardian", "X", null, text);
		placeP1Forward(mw, wakka);
		if (counters > 0) mw.gameState.placeCounters(wakka, "Reel", counters);
		return mw;
	}

	@Test
	void theWaiverParsesToItsCounterAndCount() {
		CardData.SpecialCostCounterWaiver w =
				CardData.parseSpecialCostCounterWaiver(WAKKA_WAIVER, "Wakka");
		assertNotNull(w);
		assertEquals("Reel", w.counterName());
		assertEquals(3, w.count());
	}

	@Test
	void theWaiverIsSelfNamedOnBothHalves() {
		assertNull(CardData.parseSpecialCostCounterWaiver(WAKKA_WAIVER, "Tidus"),
				"the counters come off the carrier and the ability is the carrier's");
	}

	@Test
	void theWaiverOpensOnlyOnceTheCountersAreThere() {
		assertNull(boardWithWakka(2).specialCostCounterWaiver(
				boardWithWakka(2).p1ForwardCards.get(0), true));

		MainWindow ready = boardWithWakka(3);
		CardData.SpecialCostCounterWaiver w =
				ready.specialCostCounterWaiver(ready.p1ForwardCards.get(0), true);
		assertNotNull(w);
		assertEquals(3, w.count());
	}

	@Test
	void aWakkaWithNoAbilitiesOffersNoWaiver() {
		MainWindow mw = boardWithWakka(3);
		mw.lostAbilitiesCards.add(mw.p1ForwardCards.get(0));
		assertNull(mw.specialCostCounterWaiver(mw.p1ForwardCards.get(0), true));
	}

	@Test
	void theWaiverOpensTheActivationGateWithAnEmptyHand() {
		// Without it the Special is unusable: its 《S》 wants a card named Wakka discarded, and
		// there is none in hand.
		MainWindow mw = boardWithWakka(3);
		CardData wakka = mw.p1ForwardCards.get(0);
		ActionAbility special = wakka.actionAbilities().stream()
				.filter(ActionAbility::isSpecial).findFirst().orElse(null);
		assertNotNull(special, "the fixture has to carry the Special for this to mean anything");

		assertTrue(mw.canActivateAbility(special, false, CardState.ACTIVE, 0, wakka, true),
				"3 Reel Counters are a way to pay");

		MainWindow poor = boardWithWakka(2);
		assertFalse(poor.canActivateAbility(special, false, CardState.ACTIVE, 0,
						poor.p1ForwardCards.get(0), true),
				"2 are not, and nothing else can pay either");
	}

	@Test
	void theWaivedCopyKeepsItsRestrictionsAndDropsOnlyItsCosts() {
		ActionAbility special = CardData.parseActionAbilities(
				"[[s]]Name[[/]] 《S》《Water》《Dull》: Draw 1 card. "
				+ "You can only use this ability during your turn and only once per turn.").get(0);
		assertTrue(special.isSpecial());
		assertTrue(special.requiresDull());
		assertEquals(1, special.cpCost().size(), "《S》 and 《Dull》 are flags; only 《Water》 is CP");

		ActionAbility waived = special.withCostsWaived();
		assertFalse(waived.isSpecial(), "the 《S》 is a cost like the rest");
		assertFalse(waived.requiresDull());
		assertTrue(waived.cpCost().isEmpty());
		assertEquals(0, waived.crystalCost());
		assertTrue(waived.dullForwardCosts().isEmpty());
		assertTrue(waived.discardCosts().isEmpty());
		// The clauses that say when it may be used are not costs and stay put.
		assertTrue(waived.yourTurnOnly(), "a waived ability is no more usable than it was");
		assertTrue(waived.oncePerTurn());
		assertEquals(special.effectText(), waived.effectText());
		assertEquals(special.abilityName(), waived.abilityName());
	}

	// =========================================================================================
	// Cloud 19-114L: effect wiring for a two-clause choose whose halves carry different cost
	// bands — "choose up to 1 Forward of cost 4 or less and up to 1 Forward of cost 5 or more.
	// Break them." Every generic two-clause parser reads a bare card type on each side, so this
	// text used to fall through to ChooseCharacter, which matches the first clause, breaks that
	// Forward and silently discards the second choice. tryParseChooseTwoJointAction reads each
	// half as its own TargetDesc, so both selections happen and both cost bands are honoured.
	// =========================================================================================

	private static final String CLOUD_ETF_EFFECT =
			"choose up to 1 Forward of cost 4 or less and up to 1 Forward of cost 5 or more. Break them.";

	@Test
	void cloudChoosesBothCostBandsAndBreaksBoth() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);

		ForwardTarget cheap = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		ForwardTarget dear  = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
		ArgumentCaptor<Integer> costVal = ArgumentCaptor.forClass(Integer.class);
		ArgumentCaptor<String>  costCmp = ArgumentCaptor.forClass(String.class);
		when(ctx.selectCharacters(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), costVal.capture(), costCmp.capture(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
		)).thenReturn(List.of(cheap), List.of(dear));

		Consumer<GameContext> fn = ActionResolver.parse(CLOUD_ETF_EFFECT, null);
		assertNotNull(fn, "Cloud's enters-the-field effect should parse");
		fn.accept(ctx);

		// Two selections, not one — the bug was that only the first ever ran.
		assertEquals(List.of(4, 5), costVal.getAllValues(), "one prompt per cost band, in text order");
		assertEquals(List.of("less", "more"), costCmp.getAllValues());

		verify(ctx).breakTarget(cheap);
		verify(ctx).breakTarget(dear);
	}

	/**
	 * The second clause is optional in its own right: "up to 1" means the player may decline it,
	 * and declining must not cost them the first break.
	 */
	@Test
	void cloudBreaksTheOneChosenWhenTheOtherBandIsDeclined() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);

		ForwardTarget cheap = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.selectCharacters(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
		)).thenReturn(List.of(cheap), List.of());

		ActionResolver.parse(CLOUD_ETF_EFFECT, null).accept(ctx);

		verify(ctx).breakTarget(cheap);
		verify(ctx, times(1)).breakTarget(any());
	}

	/** Both halves are chosen "up to", so an empty board breaks nothing rather than failing. */
	@Test
	void cloudBreaksNothingWhenNeitherBandHasATarget() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
		)).thenReturn(List.of());

		ActionResolver.parse(CLOUD_ETF_EFFECT, null).accept(ctx);

		verify(ctx, never()).breakTarget(any());
	}

	/**
	 * The same shape with qualifiers other than a cost band. Prishe 19-111L splits by card type
	 * and Unei 19-119L by controller; both were losing their second choice the same way.
	 */
	@Test
	void theTwoClauseChooseAlsoCoversTypeAndControllerSplits() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		ForwardTarget a = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		ForwardTarget b = new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP);
		ArgumentCaptor<Boolean> inclFwd = ArgumentCaptor.forClass(Boolean.class);
		ArgumentCaptor<Boolean> inclBkp = ArgumentCaptor.forClass(Boolean.class);
		when(ctx.selectCharacters(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				inclFwd.capture(), inclBkp.capture(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()
		)).thenReturn(List.of(a), List.of(b));

		ActionResolver.parse(
				"choose up to 1 Forward and up to 1 Backup. Dull them and Freeze them.", null)
			.accept(ctx);

		assertEquals(List.of(true, false), inclFwd.getAllValues(), "Forward prompt, then Backup prompt");
		assertEquals(List.of(false, true), inclBkp.getAllValues());
		verify(ctx).dullAndFreezeTarget(a);
		verify(ctx).dullAndFreezeTarget(b);
	}

	/**
	 * Cloud's text reaches the resolver with the trigger clause already stripped, so the parser
	 * that claims it has to be the one that reads both clauses — not ChooseCharacter, which would
	 * report the same "parses" verdict while doing half the work.
	 */
	@Test
	void cloudReportsTheTwoClauseParserRatherThanChooseCharacter() {
		assertEquals("ChooseTwoJointAction",
				ActionResolver.matchedPatternName(CLOUD_ETF_EFFECT, null));
		assertEquals("ChooseTwoJointAction / Break",
				ActionResolver.fullDescription(CLOUD_ETF_EFFECT, null));
	}

	/**
	 * The two-clause parser sits last, immediately ahead of ChooseCharacter, so the narrower
	 * two-clause parsers keep their texts. Mont Leonis 22-113L is the one its descriptors would
	 * otherwise fit: two Break Zone Forwards with element and cost qualifiers.
	 */
	@Test
	void theNarrowerTwoClauseParsersStillWinTheirOwnTexts() {
		String montLeonis =
				"Choose 1 Fire Forward of cost 3 or less in your Break Zone and 1 Ice Forward of cost 3 "
				+ "or less in your Break Zone. If you control 3 or more Backups, play them onto the field. "
				+ "They gain Haste until the end of the turn.";
		assertEquals("ChooseTwoBzFwdPlayIfControl",
				ActionResolver.matchedPatternName(montLeonis, null));

		// "Choose 1 Forward and 1 Backup. Break them." stays with ChooseTwoMixedTypes, which is
		// called ~80 sites earlier in parse() and already reads both of its clauses.
		String sephiroth = "choose 1 Forward and 1 Backup. Break them.";
		assertNotNull(ActionResolverChoose.tryParseChooseTwoMixedTypes(sephiroth, null));
		assertNotEquals("ChooseTwoJointAction",
				ActionResolver.matchedPatternName(sephiroth, null),
				"the name must follow whichever parser parse() actually dispatches to");
	}

	// =========================================================================================
	// Four auto-abilities wired together, each blocked by a different kind of gap.
	//
	//   Shadow 21-007L   "if 1 or more Warp Counters are placed on Shadow, remove 1 Warp Counter
	//                     from Shadow for each Category VI Forward you control" - did not parse.
	//   Necron 12-021R   "choose 1 Character other than Necron you control. Its Element becomes
	//                     Dark." - the choose half parsed, the element change was dropped.
	//   Cyan 11-003R     the "or" printing worked; the Re-007C reprint's "and/or" did not.
	//   Reddas 2-072C    "the Forwards other than Reddas you control gain +1000 power" - the
	//                     mass-boost pattern required a leading "All", which Reddas does not print.
	// =========================================================================================


	// --- Shadow 21-007L -------------------------------------------------------------------

	private static final String SHADOW_EOT_EFFECT =
			"if 1 or more Warp Counters are placed on Shadow, remove 1 Warp Counter from Shadow "
			+ "for each Category VI  Forward you control";

	/** The doubled space before "Forward" is what the card database holds; it must not matter. */
	@Test
	void shadowRemovesOneWarpCounterPerCategorySixForward() {
		GameContext ctx = quietContext();
		when(ctx.warpCountersOnNamed("Shadow")).thenReturn(3);
		when(ctx.countSelfFieldCards(true, false, false, null, null, "VI", null)).thenReturn(2);

		Consumer<GameContext> fn = ActionResolver.parse(SHADOW_EOT_EFFECT, shadow());
		assertNotNull(fn, "Shadow's end-of-turn ability should parse");
		fn.accept(ctx);

		verify(ctx).removeWarpCountersFromNamed("Shadow", 2);
	}

	/** No Category VI Forwards means no counters come off - not even a single free one. */
	@Test
	void shadowRemovesNothingWithNoCategorySixForwards() {
		GameContext ctx = quietContext();
		when(ctx.warpCountersOnNamed("Shadow")).thenReturn(3);
		when(ctx.countSelfFieldCards(true, false, false, null, null, "VI", null)).thenReturn(0);

		ActionResolver.parse(SHADOW_EOT_EFFECT, shadow()).accept(ctx);

		verify(ctx, never()).removeWarpCountersFromNamed(any(), anyInt());
	}

	/**
	 * The gate is checked again at resolution: with no Warp Counters left on Shadow the ability does
	 * nothing, however wide the board is.
	 */
	@Test
	void shadowSkipsEntirelyWhenNoWarpCountersRemain() {
		GameContext ctx = quietContext();
		when(ctx.warpCountersOnNamed("Shadow")).thenReturn(0);
		when(ctx.countSelfFieldCards(true, false, false, null, null, "VI", null)).thenReturn(4);

		ActionResolver.parse(SHADOW_EOT_EFFECT, shadow()).accept(ctx);

		verify(ctx, never()).removeWarpCountersFromNamed(any(), anyInt());
	}

	/**
	 * The removal clause must not reach {@code tryParseRemoveNamedFromGame}, whose lazy name group
	 * reads "1 Warp Counter from Shadow for each ..." as the thing being removed from the game.
	 */
	@Test
	void shadowsCounterRemovalIsNotReadAsRemovingShadowFromTheGame() {
		GameContext ctx = quietContext();
		when(ctx.warpCountersOnNamed("Shadow")).thenReturn(1);
		when(ctx.countSelfFieldCards(true, false, false, null, null, "VI", null)).thenReturn(1);

		ActionResolver.parse(SHADOW_EOT_EFFECT, shadow()).accept(ctx);

		verify(ctx, never()).removeNamedCardFromGame(any());
		assertEquals("WarpCounterCountGate",
				ActionResolver.matchedPatternName(SHADOW_EOT_EFFECT, shadow()));
	}

	// --- Necron 12-021R -------------------------------------------------------------------

	private static final String NECRON_ETF_EFFECT =
			"choose 1 Character other than Necron you control. Its Element becomes Dark. "
			+ "(This effect does not end at the end of the turn.)";

	@Test
	void necronTurnsTheChosenCharacterDark() {
		GameContext ctx = quietContext();
		ForwardTarget chosen = new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD);
		ArgumentCaptor<String>  excludeName  = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<Boolean> opponentOnly = ArgumentCaptor.forClass(Boolean.class);
		ArgumentCaptor<Boolean> selfOnly     = ArgumentCaptor.forClass(Boolean.class);
		when(ctx.selectCharacters(
				anyInt(), anyBoolean(), opponentOnly.capture(), selfOnly.capture(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), excludeName.capture(), anyBoolean(), any(), anyBoolean()
		)).thenReturn(List.of(chosen));

		Consumer<GameContext> fn = ActionResolver.parse(NECRON_ETF_EFFECT, makeForward("Necron", "Dark", 5, 9000));
		assertNotNull(fn, "Necron's enters-the-field ability should parse");
		fn.accept(ctx);

		verify(ctx).setTargetElement(chosen, "Dark");
		// "other than Necron you control" — the exclusion ends at the name, and the control
		// clause after it still binds. Read as one blob, the exclusion matched nobody and the
		// choice was unrestricted, so Necron could recolour a Character across the table.
		assertEquals("Necron", excludeName.getValue(), "Necron cannot choose itself");
		assertTrue(selfOnly.getValue(), "only Characters Necron's controller controls");
		assertFalse(opponentOnly.getValue());
	}

	/**
	 * The trailing-control word order is not Necron's alone — 17 cards print it, and every one of
	 * them was reading its own name plus the control clause as the excluded card name. Nothing in
	 * the characterization golden file can see this: the exclusion is an argument to the selection
	 * call, and the golden file records only parse outcome, pattern name and description.
	 */
	@Test
	void theExclusionStopsAtTheNameInBothPrintedWordOrders() {
		for (String clause : List.of(
				"choose 1 Forward other than Rinoa you control",
				"choose 1 Forward you control other than Rinoa")) {
			GameContext ctx = quietContext();
			ArgumentCaptor<String>  excludeName = ArgumentCaptor.forClass(String.class);
			ArgumentCaptor<Boolean> selfOnly    = ArgumentCaptor.forClass(Boolean.class);
			when(ctx.selectCharacters(
					anyInt(), anyBoolean(), anyBoolean(), selfOnly.capture(),
					any(), any(), anyInt(), any(), anyInt(), any(),
					anyBoolean(), anyBoolean(), anyBoolean(),
					any(), any(), any(), excludeName.capture(), anyBoolean(), any(), anyBoolean()
			)).thenReturn(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)));

			ActionResolver.parse(clause + ". Break it.", makeForward("Rinoa", "Ice", 4, 8000)).accept(ctx);

			assertEquals("Rinoa", excludeName.getValue(), "exclusion for: " + clause);
			assertTrue(selfOnly.getValue(), "self-only for: " + clause);
		}
	}

	/**
	 * The trailing "(This effect does not end at the end of the turn.)" is a reminder, not a second
	 * effect. It is what the ability's description used to trail a dangling "+ ?" over.
	 */
	@Test
	void necronsPermanenceReminderIsNotTreatedAsASecondEffect() {
		CardData necron = makeForward("Necron", "Dark", 5, 9000);
		assertEquals("ChooseCharacter / ElementBecomes",
				ActionResolver.fullDescription(NECRON_ETF_EFFECT, necron));
		// The same sentence without the reminder reads identically - the reminder adds nothing.
		assertEquals("ChooseCharacter / ElementBecomes",
				ActionResolver.fullDescription(
						"choose 1 Character other than Necron you control. Its Element becomes Dark.", necron));
	}

	// --- Cyan 11-003R ---------------------------------------------------------------------

	/**
	 * 11-003R prints "or" between the two Samurai filters and its Re-007C reprint prints "and/or".
	 * Both are the same effect, and only the first used to parse.
	 */
	@Test
	void cyanScalesSamuraiDamageIdenticallyForBothPrintings() {
		for (String conjunction : List.of("or", "and/or")) {
			String effect = "deal 1000 damage for each Job Samurai " + conjunction
					+ " Card Name Samurai you control to all the Forwards opponent controls.";
			GameContext ctx = quietContext();
			when(ctx.isP1()).thenReturn(true);
			when(ctx.p2ForwardCount()).thenReturn(2);
			when(ctx.countSelfFieldCards(true, true, true, "Samurai", null)).thenReturn(2);
			when(ctx.countSelfFieldCards(true, true, true, null, "Samurai")).thenReturn(1);

			Consumer<GameContext> fn = ActionResolver.parse(effect, null);
			assertNotNull(fn, "both printings should parse: " + conjunction);
			fn.accept(ctx);

			// 2 Job Samurai + 1 Card Name Samurai = 3 units of 1000, dealt to each opposing Forward.
			verify(ctx).damageP2Forward(1, 3000);
			verify(ctx).damageP2Forward(0, 3000);
		}
	}

	// --- Reddas 2-072C --------------------------------------------------------------------

	@Test
	void reddasBoostsTheRestOfTheBoardButNotItself() {
		String effect = "the Forwards other than Reddas you control gain +1000 power until the end of the turn.";
		GameContext ctx = quietContext();

		Consumer<GameContext> fn = ActionResolver.parse(effect, makeForward("Reddas", "Wind", 3, 7000));
		assertNotNull(fn, "Reddas' attack trigger should parse");
		fn.accept(ctx);

		verify(ctx).applyMassFieldPowerBoost(1000, true, false, false, true,
				null, -1, null, null, "Reddas", EnumSet.noneOf(CardData.Trait.class));
	}

	/**
	 * Requiring an article rather than making the whole "All the" lead-in optional is what keeps
	 * {@code find()} from starting on a bare noun mid-sentence.
	 */
	@Test
	void theMassBoostStillNeedsAnArticleBeforeItsNoun() {
		assertNotNull(ActionResolver.parse(
				"All the Forwards you control gain +1000 power until the end of the turn.", null));
		assertNotNull(ActionResolver.parse(
				"The Forwards you control gain +1000 power until the end of the turn.", null));
		assertNull(ActionResolver.parse(
				"Forwards you control gain +1000 power until the end of the turn.", null),
				"a bare noun is not a printed wording and must not match");
	}

	// =========================================================================================
	// Three Summons whose "if you do so / if not" shape the followup chain could not read.
	//
	//   Ifrit 5-003C     "You may discard 1 Card Name Ifrit ... If you do so, deal it 10000
	//                     damage. If not, deal it 5000 damage." - the pattern stopped at the
	//                     "if you do so" half, so the whole followup matched nothing and the card
	//                     did nothing at all: no prompt, no damage on either branch.
	//   Cuchulainn 10-110C  the hand-scaled power reduction worked; the "If its power has become
	//                     0 or less by the previous effect, draw 1 card" payoff was dropped.
	//   Ark 29-117H      "You may search for 1 Dark Forward and remove it from the game. If you
	//                     do so, break the chosen Forwards. If not, deal 8000 damage to the chosen
	//                     Forwards." - the split fed "remove it from the game" to the generic
	//                     chain, which removed the CHOSEN Forwards from the game outright, free.
	// =========================================================================================


	// --- Ifrit 5-003C ---------------------------------------------------------------------

	private static final String IFRIT_EFFECT =
			"Choose 1 Forward. You may discard 1 Card Name Ifrit from your hand. "
			+ "If you do so, deal it 10000 damage. If not, deal it 5000 damage.";

	/** Answers the optional discard by running one of its two branches. */
	private static void answerDiscard(GameContext ctx, boolean accepted) {
		doAnswer(inv -> {
			int branch = accepted ? 1 : 2;
			inv.<Consumer<GameContext>>getArgument(branch).accept(ctx);
			return null;
		}).when(ctx).mayDiscardCardNameFromHandOrElse(any(), any(), any());
	}

	@Test
	void ifritDealsTheLargerDamageWhenTheCopyIsDiscarded() {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));
		answerDiscard(ctx, true);

		Consumer<GameContext> fn = ActionResolver.parse(IFRIT_EFFECT, makeForward("Ifrit", "Fire", 2, 0));
		assertNotNull(fn, "Ifrit should parse");
		fn.accept(ctx);

		verify(ctx).damageTarget(t, 10000);
		verify(ctx, never()).damageTarget(t, 5000);
	}

	@Test
	void ifritStillDealsTheSmallerDamageWhenTheDiscardIsDeclined() {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));
		answerDiscard(ctx, false);

		ActionResolver.parse(IFRIT_EFFECT, makeForward("Ifrit", "Fire", 2, 0)).accept(ctx);

		verify(ctx).damageTarget(t, 5000);
		verify(ctx, never()).damageTarget(t, 10000);
	}

	/**
	 * The discard has to be offered by name. Before the "If not" sentence was admitted, the whole
	 * followup matched nothing and neither branch — nor the prompt — ever happened.
	 */
	@Test
	void ifritOffersTheDiscardByName() {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));
		ArgumentCaptor<String> name = ArgumentCaptor.forClass(String.class);

		ActionResolver.parse(IFRIT_EFFECT, makeForward("Ifrit", "Fire", 2, 0)).accept(ctx);

		verify(ctx).mayDiscardCardNameFromHandOrElse(name.capture(), any(), any());
		assertEquals("Ifrit", name.getValue());
	}

	/** The older printing without an "If not" sentence must keep doing nothing on a decline. */
	@Test
	void theDiscardFollowupWithoutAnIfNotSentenceStillDoesNothingOnDecline() {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));
		answerDiscard(ctx, false);

		ActionResolver.parse(
				"Choose 1 Forward. You may discard 1 Card Name Ifrit from your hand. "
				+ "If you do so, deal it 10000 damage.",
				makeForward("Ifrit", "Fire", 2, 0)).accept(ctx);

		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	// --- Cuchulainn 10-110C ---------------------------------------------------------------

	private static final String CUCHULAINN_EFFECT =
			"Choose 1 Forward. Until the end of the turn, it loses 1000 power for each card in your hand. "
			+ "If its power has become 0 or less by the previous effect, draw 1 card.";

	@Test
	void cuchulainnDrawsWhenTheReductionTakesTheForwardToZero() {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));
		when(ctx.yourHandSize()).thenReturn(5);
		when(ctx.effectiveTargetPower(t)).thenReturn(5000);

		Consumer<GameContext> fn = ActionResolver.parse(CUCHULAINN_EFFECT, makeForward("Cuchulainn", "Earth", 3, 0));
		assertNotNull(fn, "Cuchulainn should parse");
		fn.accept(ctx);

		verify(ctx).reduceTarget(eq(t), eq(5000), any());
		verify(ctx).drawCards(1);
	}

	@Test
	void cuchulainnDrawsNothingWhenTheForwardSurvives() {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));
		when(ctx.yourHandSize()).thenReturn(2);
		when(ctx.effectiveTargetPower(t)).thenReturn(8000);

		ActionResolver.parse(CUCHULAINN_EFFECT, makeForward("Cuchulainn", "Earth", 3, 0)).accept(ctx);

		verify(ctx).reduceTarget(eq(t), eq(2000), any());
		verify(ctx, never()).drawCards(anyInt());
	}

	/**
	 * The power test is taken before the reduction is applied, not after. {@code reduceTarget} runs
	 * the 0-power rule process as it goes, so a Forward reduced to nothing is already in the Break
	 * Zone by the time anything downstream could read its power — and would read 0 for a Forward
	 * that never dropped at all.
	 */
	@Test
	void cuchulainnReadsThePowerBeforeTheReductionBreaksTheForward() {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));
		when(ctx.yourHandSize()).thenReturn(3);
		when(ctx.effectiveTargetPower(t)).thenReturn(3000);

		ActionResolver.parse(CUCHULAINN_EFFECT, makeForward("Cuchulainn", "Earth", 3, 0)).accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).effectiveTargetPower(t);
		order.verify(ctx).reduceTarget(eq(t), eq(3000), any());
		order.verify(ctx).drawCards(1);
	}

	/** 3-105C Black Waltz 3 prints the reduction with no draw clause and must be unaffected. */
	@Test
	void theBareHandScaledReductionStillResolvesWithoutADrawClause() {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));
		when(ctx.yourHandSize()).thenReturn(4);
		when(ctx.effectiveTargetPower(t)).thenReturn(1000);

		ActionResolver.parse(
				"choose 1 Forward opponent controls. Until of the end of turn, it loses 1000 power "
				+ "for each card in your hand.", makeForward("Black Waltz 3", "Ice", 4, 7000)).accept(ctx);

		verify(ctx).reduceTarget(eq(t), eq(4000), any());
		verify(ctx, never()).drawCards(anyInt());
	}

	// --- Ark 29-117H ----------------------------------------------------------------------

	private static final String ARK_EFFECT =
			"Choose up to 2 Forwards opponent controls. You may search for 1 Dark Forward and "
			+ "remove it from the game. If you do so, break the chosen Forwards. "
			+ "If not, deal 8000 damage to the chosen Forwards.";

	private static void stubSearch(GameContext ctx, boolean found) {
		when(ctx.searchDeckForCard(
				anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(),
				any(), anyInt(), anyBoolean(), any())).thenReturn(found);
	}

	@Test
	void arkBreaksTheChosenForwardsOnlyWhenADarkForwardIsActuallyRemoved() {
		ForwardTarget a = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		ForwardTarget b = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(a, b));
		when(ctx.promptYouMay(any())).thenReturn(true);
		stubSearch(ctx, true);

		Consumer<GameContext> fn = ActionResolver.parse(ARK_EFFECT, makeForward("Ark", "Dark", 5, 0));
		assertNotNull(fn, "Ark should parse");
		fn.accept(ctx);

		verify(ctx).breakTarget(a);
		verify(ctx).breakTarget(b);
		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	/** Declining the optional search is an "if not" — 8000 damage, and no search at all. */
	@Test
	void arkDealsDamageWhenTheSearchIsDeclined() {
		ForwardTarget a = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(a));
		when(ctx.promptYouMay(any())).thenReturn(false);
		stubSearch(ctx, true);

		ActionResolver.parse(ARK_EFFECT, makeForward("Ark", "Dark", 5, 0)).accept(ctx);

		verify(ctx).damageTarget(a, 8000);
		verify(ctx, never()).breakTarget(any());
		verify(ctx, never()).searchDeckForCard(
				anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(),
				any(), anyInt(), anyBoolean(), any());
	}

	/** Accepting but finding nothing is also an "if not" — the deck may simply hold no Dark Forward. */
	@Test
	void arkDealsDamageWhenTheSearchFindsNothing() {
		ForwardTarget a = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(a));
		when(ctx.promptYouMay(any())).thenReturn(true);
		stubSearch(ctx, false);

		ActionResolver.parse(ARK_EFFECT, makeForward("Ark", "Dark", 5, 0)).accept(ctx);

		verify(ctx).damageTarget(a, 8000);
		verify(ctx, never()).breakTarget(any());
	}

	/** The search is for a Dark Forward, and the card it finds leaves the game rather than the deck. */
	@Test
	void arkSearchesForADarkForwardAndRemovesItFromTheGame() {
		GameContext ctx = contextChoosing(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		when(ctx.promptYouMay(any())).thenReturn(true);
		stubSearch(ctx, true);
		ArgumentCaptor<String>  elementFilter = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String>  destination   = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<Boolean> inclForwards  = ArgumentCaptor.forClass(Boolean.class);
		ArgumentCaptor<Boolean> inclBackups   = ArgumentCaptor.forClass(Boolean.class);

		ActionResolver.parse(ARK_EFFECT, makeForward("Ark", "Dark", 5, 0)).accept(ctx);

		verify(ctx).searchDeckForCard(
				inclForwards.capture(), inclBackups.capture(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), elementFilter.capture(), any(), any(),
				destination.capture(), anyInt(), anyBoolean(), any());
		assertEquals("Dark", elementFilter.getValue());
		assertEquals("removedFromGame", destination.getValue());
		assertTrue(inclForwards.getValue(), "Forwards only");
		assertFalse(inclBackups.getValue());
	}

	/**
	 * The regression that matters most: Ark used to remove the chosen Forwards themselves from the
	 * game, skipping the search entirely, which is strictly better than what the card prints.
	 */
	@Test
	void arkNeverRemovesTheChosenForwardsFromTheGame() {
		for (boolean searchFound : List.of(true, false)) {
			ForwardTarget a = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
			GameContext ctx = contextChoosing(List.of(a));
			when(ctx.promptYouMay(any())).thenReturn(true);
			stubSearch(ctx, searchFound);

			ActionResolver.parse(ARK_EFFECT, makeForward("Ark", "Dark", 5, 0)).accept(ctx);

			verify(ctx, never()).removeTargetFromGame(any());
		}
	}

	// =========================================================================================
	// The rest of the "if you do so / if not" family, worked down the list after the three
	// Summons above.
	//
	//   Gilgamesh 1-129C     already resolved correctly - only its description said "? + Damage",
	//                        which is why it looked broken from the coverage report.
	//   Vanille 1-093H       did not parse at all.
	//
	// Bahamut Fury 1-190S and Madeen 29-116H, the two Summons of the family, are tested in
	// SummonBehaviorTest. Bahamut Fury's wording stays here as the "you may" sibling Zack's
	// section checks itself against.
	// =========================================================================================


	private static void answerAnyDiscard(GameContext ctx, boolean accepted) {
		doAnswer(inv -> {
			inv.<Consumer<GameContext>>getArgument(accepted ? 1 : 2).accept(ctx);
			return null;
		}).when(ctx).mayDiscardCardOfTypeFromHandOrElse(any(), any(), any());
	}

	// --- Zack 11-007R ---------------------------------------------------------------------

	// "At the end of each of your turns, choose 1 Forward opponent controls. Discard 1 card from
	// your hand. If you do so, deal it 5000 damage."
	//
	// Bahamut Fury's sentence with the "you may" taken off, which makes it a different effect
	// rather than a variant spelling: the discard is an instruction, so the only way out of it is
	// an empty hand, and that is all "If you do so" is guarding. It reached no followup branch at
	// all before this, so the ability did nothing — the coverage report's "? + Damage" was the
	// description of a card that logged "followup not yet implemented" twice and stopped.

	private static final String ZACK_EFFECT =
			"choose 1 Forward opponent controls. Discard 1 card from your hand. "
			+ "If you do so, deal it 5000 damage.";

	/** Answers the mandatory discard as having happened ({@code true}) or been impossible. */
	private static void answerMandatoryDiscard(GameContext ctx, boolean discarded) {
		doAnswer(inv -> {
			if (discarded) inv.<Consumer<GameContext>>getArgument(1).accept(ctx);
			return null;
		}).when(ctx).discardCardOfTypeFromHandThenIfDidSo(any(), any());
	}

	@Test
	void zackDealsFiveThousandWhenTheDiscardHappens() {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));
		answerMandatoryDiscard(ctx, true);

		Consumer<GameContext> fn = ActionResolver.parse(ZACK_EFFECT, makeForward("Zack", "Fire", 1, 7000));
		assertNotNull(fn, "Zack should parse");
		fn.accept(ctx);

		verify(ctx).damageTarget(t, 5000);
	}

	@Test
	void zackDealsNoDamageWhenNothingCouldBeDiscarded() {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));
		answerMandatoryDiscard(ctx, false);

		ActionResolver.parse(ZACK_EFFECT, makeForward("Zack", "Fire", 1, 7000)).accept(ctx);

		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	/**
	 * The discard is not an offer, so it must not go through the route that puts a "Discard /
	 * Pass" prompt to the player — taking Bahamut Fury's path would hand Zack a decline his
	 * printing does not give, and route the damage through an "if not" branch he has none of.
	 */
	@Test
	void zacksDiscardIsMandatoryRatherThanAnOffer() {
		GameContext ctx = contextChoosing(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		ArgumentCaptor<String> type = ArgumentCaptor.forClass(String.class);
		answerMandatoryDiscard(ctx, true);

		ActionResolver.parse(ZACK_EFFECT, makeForward("Zack", "Fire", 1, 7000)).accept(ctx);

		verify(ctx).discardCardOfTypeFromHandThenIfDidSo(type.capture(), any());
		assertEquals("card", type.getValue(), "the CardFilters vocabulary for 'any card'");
		verify(ctx, never()).mayDiscardCardOfTypeFromHandOrElse(any(), any(), any());
	}

	/**
	 * An empty board costs no card. The choose is printed first, so nothing to choose ends the
	 * ability there — and since this discard cannot be declined, demanding it anyway would pay a
	 * card into an effect that has already fizzled.
	 */
	@Test
	void zackDemandsNoDiscardWhenThereIsNothingToChoose() {
		GameContext ctx = contextChoosing(List.of());

		ActionResolver.parse(ZACK_EFFECT, makeForward("Zack", "Fire", 1, 7000)).accept(ctx);

		verify(ctx, never()).discardCardOfTypeFromHandThenIfDidSo(any(), any());
		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	/** The "you may" sibling still takes the offer route, and neither branch claims the other. */
	@Test
	void bahamutFuryIsUnaffectedByZacksBranch() {
		GameContext ctx = contextChoosing(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		answerAnyDiscard(ctx, true);

		ActionResolver.parse(BAHAMUT_FURY_EFFECT, makeForward("Bahamut Fury", "Fire", 6, 0)).accept(ctx);

		verify(ctx).mayDiscardCardOfTypeFromHandOrElse(any(), any(), any());
		verify(ctx, never()).discardCardOfTypeFromHandThenIfDidSo(any(), any());
	}

	// =========================================================================================
	// Imaginary Brawler 3-005C: "When Imaginary Brawler attacks, choose 1 Forward of the highest
	// cost opponent controls. It cannot block this turn."
	//
	// The corpus's only superlative selector — "of the highest cost" names no number, so there was
	// nothing for the choose chain's cost filter to hold and the whole sentence went unread. It is
	// resolved as a sentinel rather than a new selection path: the parser puts "highest" in the
	// costCmp slot beside the "or_…" sentinel already there for multi-value costs, and
	// selectTargets swaps it for the board's actual ceiling before anyone downstream looks. Every
	// existing followup — CannotBlock here — keeps working unchanged as a result.
	//
	// Resolving it is also what keeps it safe. meetsCostConstraint short-circuits to true on a
	// negative cost value, so a sentinel that reached the filter unresolved would have offered
	// every Forward on the board rather than the dearest.
	// =========================================================================================

	private static final String BRAWLER_EFFECT =
			"choose 1 Forward of the highest cost opponent controls. It cannot block this turn.";

	@Test
	void brawlerFiltersOnTheCeilingReadOffTheBoard() {
		GameContext ctx = contextChoosing(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		when(ctx.highestFieldCost(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean()))
				.thenReturn(5);

		Consumer<GameContext> fn = ActionResolver.parse(BRAWLER_EFFECT, makeForward("Imaginary Brawler", "Fire", 3, 7000));
		assertNotNull(fn, "Imaginary Brawler should parse");
		fn.accept(ctx);

		// The board's ceiling arrives as an ordinary exact-cost filter: cost == 5, no comparison.
		verify(ctx).selectCharacters(eq(1), eq(false), eq(true), eq(false), any(), any(),
				eq(5), isNull(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx).setP2ForwardCannotBlock(0);
	}

	@Test
	void brawlerReadsTheCeilingFromTheOpponentsSideOnly() {
		GameContext ctx = contextChoosing(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		when(ctx.highestFieldCost(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean()))
				.thenReturn(4);

		ActionResolver.parse(BRAWLER_EFFECT, makeForward("Imaginary Brawler", "Fire", 3, 7000)).accept(ctx);

		// opponentOnly, and Forwards only — "1 Forward opponent controls" says both.
		verify(ctx).highestFieldCost(true, false, true, false, false);
	}

	/** No Forwards to read a ceiling from means no selection at all, rather than a free choice. */
	@Test
	void brawlerChoosesNothingOnAnEmptyBoard() {
		GameContext ctx = contextChoosing(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		when(ctx.highestFieldCost(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean()))
				.thenReturn(-1);

		ActionResolver.parse(BRAWLER_EFFECT, makeForward("Imaginary Brawler", "Fire", 3, 7000)).accept(ctx);

		verify(ctx, never()).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx, never()).setP2ForwardCannotBlock(anyInt());
	}

	/** A plain "choose 1 Forward" must not pick up a cost filter it never printed. */
	@Test
	void anOrdinaryChooseIsUnaffectedByTheSuperlativeClause() {
		GameContext ctx = contextChoosing(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));

		ActionResolver.parse("choose 1 Forward opponent controls. It cannot block this turn.",
				makeForward("Someone", "Fire", 3, 7000)).accept(ctx);

		verify(ctx, never()).highestFieldCost(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean());
		verify(ctx).selectCharacters(eq(1), eq(false), eq(true), eq(false), any(), any(),
				eq(-1), isNull(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	// --- highestFieldCost against a real board ---------------------------------------------

	@Test
	void theCeilingIsTheDearestForwardTheOpponentControls() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Mine", "Fire", 9, 7000));     // the ability user's own
		placeP2Forward(mw, makeForward("Cheap", "Water", 2, 7000));
		placeP2Forward(mw, makeForward("Dear", "Water", 6, 7000));

		assertEquals(6, mw.buildGameContext(true).highestFieldCost(true, false, true, false, false),
				"the cost-9 Forward is the ability user's own, so it is not the opponent's ceiling");
	}

	@Test
	void theCeilingIgnoresTypesTheChooseDidNotAskFor() {
		MainWindow mw = new MainWindow();
		mw.placeP2CardInFirstBackupSlot(makeForward("Pricey Backup", "Water", 8, 0));
		placeP2Forward(mw, makeForward("Forward", "Water", 3, 7000));

		GameContext ctx = mw.buildGameContext(true);
		assertEquals(3, ctx.highestFieldCost(true, false, true, false, false),
				"Forwards only, so the cost-8 Backup does not raise the ceiling");
		assertEquals(8, ctx.highestFieldCost(true, false, true, true, false),
				"and it does once Backups are asked for");
	}

	@Test
	void theCeilingIsMinusOneWhenThereIsNothingToRead() {
		MainWindow mw = new MainWindow();

		assertEquals(-1, mw.buildGameContext(true).highestFieldCost(true, false, true, false, false),
				"there is no highest cost among no cards");
	}

	// =========================================================================================
	// SOLDIER Candidate 25-063C: "When SOLDIER Candidate attacks, all the Card Name SOLDIER
	// Candidate Forwards you control gain +1000 power until the end of the turn."
	//
	// The Card Name twin of the Job-filtered mass boost. Both feed one primitive that takes the
	// two filters as a disjunction and ignores a null one, so this needed the pattern and parser
	// that spell the name half and nothing underneath them.
	// =========================================================================================

	@Test
	void soldierCandidateBoostsItsOwnCopiesOnly() {
		GameContext ctx = mock(GameContext.class);

		Consumer<GameContext> fn = ActionResolver.parse(
				"all the Card Name SOLDIER Candidate Forwards you control gain +1000 power "
				+ "until the end of the turn.", null);
		assertNotNull(fn, "SOLDIER Candidate should parse");
		fn.accept(ctx);

		// Null job, name filled: the disjunction then selects on the name alone.
		verify(ctx).applyMassFieldJobCardNamePowerBoost(1000, true, false, false, true, null, "SOLDIER Candidate", null);
	}

	@Test
	void theCardNameBoostStillReadsItsControlAndVerb() {
		GameContext ctx = mock(GameContext.class);

		ActionResolver.parse("All the Card Name Shadow Forwards opponent controls lose 2000 power "
				+ "until the end of the turn.", null).accept(ctx);

		verify(ctx).applyMassFieldJobCardNamePowerBoost(-2000, true, false, true, false, null, "Shadow", null);
	}

	// --- Gilgamesh 1-129C -----------------------------------------------------------------

	private static final String GILGAMESH_EFFECT =
			"Choose 1 Forward. Remove the top card of your deck from the game. "
			+ "If the removed card is a Forward, break it. If not, deal it 3000 damage.";

	/**
	 * This card was resolving correctly all along — the parser branch for it has always existed.
	 * Only the description chain lacked an entry, which reported it as "? + Damage" and made it
	 * read like a card doing half its text. Both halves are pinned here so the behaviour that was
	 * never covered stays covered.
	 */
	@Test
	void gilgameshBreaksOnAForwardOffTheTopAndBurnsOtherwise() {
		for (boolean topIsForward : List.of(true, false)) {
			ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
			GameContext ctx = contextChoosing(List.of(t));
			when(ctx.removeTopCardOfDeckFromGameIsForward()).thenReturn(topIsForward);

			ActionResolver.parse(GILGAMESH_EFFECT, makeForward("Gilgamesh", "Wind", 3, 7000)).accept(ctx);

			if (topIsForward) {
				verify(ctx).breakTarget(t);
				verify(ctx, never()).damageTarget(any(), anyInt());
			} else {
				verify(ctx).damageTarget(t, 3000);
				verify(ctx, never()).breakTarget(any());
			}
		}
	}

	@Test
	void gilgameshNoLongerReportsAnUndescribedFollowup() {
		assertEquals("ChooseCharacter / RfpTopDeckIfForwardBreakElseDamage",
				ActionResolver.fullDescription(GILGAMESH_EFFECT, makeForward("Gilgamesh", "Wind", 3, 7000)));
	}

	// --- Vanille 1-093H -------------------------------------------------------------------

	private static final String VANILLE_EFFECT =
			"search for 1 Card Name Hecatoncheir and remove it from the game. "
			+ "If you do so, return Vanille onto the field dull.";

	@Test
	void vanilleReturnsHerselfDullWhenHecatoncheirIsFound() {
		// By identity, not by name. The by-name sweep this used to call returns every copy in the
		// Break Zone, and the sentence is a leaves-field trigger about the one that just died —
		// two Vanilles down there and she was bringing both back.
		GameContext ctx = mock(GameContext.class);
		stubSearch(ctx, true);
		CardData vanille = makeForward("Vanille", "Light", 2, 5000);

		Consumer<GameContext> fn = ActionResolver.parse(VANILLE_EFFECT, vanille);
		assertNotNull(fn, "Vanille should parse");
		fn.accept(ctx);

		verify(ctx).returnSourceFromBreakZoneToField(vanille, true);
	}

	/** The search is mandatory but can come up empty — that is exactly what "if you do so" gates on. */
	@Test
	void vanilleStaysInTheBreakZoneWhenTheDeckHasNoHecatoncheir() {
		GameContext ctx = mock(GameContext.class);
		stubSearch(ctx, false);

		ActionResolver.parse(VANILLE_EFFECT, makeForward("Vanille", "Light", 2, 5000)).accept(ctx);

		verify(ctx, never()).returnSourceFromBreakZoneToField(any(), anyBoolean());
	}

	@Test
	void vanilleSearchesByNameAndRemovesTheFindFromTheGame() {
		GameContext ctx = mock(GameContext.class);
		stubSearch(ctx, true);
		ArgumentCaptor<String> nameFilter  = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> destination = ArgumentCaptor.forClass(String.class);

		ActionResolver.parse(VANILLE_EFFECT, makeForward("Vanille", "Light", 2, 5000)).accept(ctx);

		verify(ctx).searchDeckForCard(
				anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), nameFilter.capture(), any(), any(), any(), any(), any(),
				destination.capture(), anyInt(), anyBoolean(), any());
		assertEquals("Hecatoncheir", nameFilter.getValue());
		assertEquals("removedFromGame", destination.getValue());
	}

	/**
	 * 9-106R Ghis prints the same "return Ghis onto the field dull" wording but has just removed
	 * itself from the game, so it must not be replayed out of the Break Zone. That is why the
	 * wording is read inside the search parser rather than added to the shared play-onto-field
	 * pattern; Ghis is read whole as a self-blink, which replays the removed card itself.
	 */
	@Test
	void ghisIsNotDivertedByVanillesReturnWording() {
		CardData ghis = makeForward("Ghis", "Ice", 4, 7000);
		assertEquals("RemoveSelfThenPlaySelfOntoField", ActionResolver.fullDescription(GHIS_9_106R_EFFECT, ghis));
	}

	// =========================================================================================
	// Self-blinks behind "If you do so": 17-056L Noel and 9-106R Ghis.
	//
	// Both used to leave and never come back. Noel's return — "at the beginning of your next Main
	// Phase 1, play Noel onto the field." — was claimed by PlaySourceOntoField with its delay
	// dropped; Ghis's "return Ghis onto the field dull, then remove the top 3 …" by
	// RemoveTopOfDeckFromGame, which kept only the tail. They are now read whole, by the
	// RemoveSelfReturnNextMainPhase1 and RemoveSelfThenPlaySelfOntoField parsers that already read
	// 23-051L Hope and 4-115L Lightning. "If you do so" gates the return on the removal, which only
	// happens while the card is still on the field. Driven as P2, where the CPU takes both.
	// =========================================================================================

	private static final String GHIS_9_106R_EFFECT = "remove Ghis from the game. If you do so, return Ghis onto the "
			+ "field dull, then remove the top 3 cards of your deck from the game.";

	private static final String NOEL_17_056L = "When Noel attacks, you may remove Noel from the game. If you do so, at "
			+ "the beginning of your next Main Phase 1, play Noel onto the field.[[br]]When Noel enters the field due "
			+ "to an ability of Card Name Noel, select 1 of the 3 following actions. \"Choose 1 Character of cost 4 or "
			+ "more. Break it.\" \"Noel deals your opponent 1 point of damage.\" \"Search for 1 Forward and add it to "
			+ "your hand.\"";

	private static final String GHIS_9_106R = "When Ghis enters the field, all the Forwards opponent controls lose 1000 "
			+ "power until the end of the turn.[[br]]When Ghis is dealt damage, you may " + GHIS_9_106R_EFFECT;

	@Test
	void noelReturnsAtHisNextMainPhase1AndActsOnTheWayIn() throws Exception {
		MainWindow mw = new MainWindow();
		CardData big = makeForward("Big", "Fire", 5, 9000);
		placeP1Forward(mw, big);
		CardData noel = makeTextCard("Noel", "Wind", "Forward", 2, 5000, "Commando", NOEL_17_056L);
		placeP2Forward(mw, noel);
		resolveStack(mw);
		assertTrue(mw.p1ForwardCards.contains(big), "his arrival from the hand is not due to his ability");

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(noel, false);
		resolveStack(mw);
		assertTrue(mw.gameState.getP2RemovedFromGame().contains(noel));
		assertFalse(mw.p2ForwardCards.contains(noel));

		// On the EDT, as in the game: the return from the removed zone holds his enter triggers
		// until its animation has run, which the second pass lets it do.
		SwingUtilities.invokeAndWait(() -> mw.firePendingMainPhase1(false));
		SwingUtilities.invokeAndWait(() -> { });
		resolveStack(mw);
		assertTrue(mw.p2ForwardCards.contains(noel), "back on the field");
		assertFalse(mw.gameState.getP2RemovedFromGame().contains(noel));
		assertFalse(mw.p1ForwardCards.contains(big), "his return is due to Noel's ability: the cost-5 Forward is broken");
	}

	@Test
	void noelDoesNotReturnAtTheOpponentsMainPhase1() {
		MainWindow mw = new MainWindow();
		CardData noel = makeTextCard("Noel", "Wind", "Forward", 2, 5000, "Commando", NOEL_17_056L);
		placeP2Forward(mw, noel);
		resolveStack(mw);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(noel, false);
		resolveStack(mw);
		mw.firePendingMainPhase1(true);
		assertFalse(mw.p2ForwardCards.contains(noel), "\"your next Main Phase 1\" is his controller's");
	}

	/** A CPU Ghis on the field with a six-card deck, after {@code damage} is dealt to him. */
	private static MainWindow cpuGhisTakes(int damage) {
		return cpuGhisTakes(damage, 6);
	}

	/** A CPU Ghis on the field with a {@code deckSize}-card deck, after {@code damage} is dealt to him. */
	private static MainWindow cpuGhisTakes(int damage, int deckSize) {
		MainWindow mw = new MainWindow();
		CardData[] deck = new CardData[deckSize];
		for (int i = 0; i < deckSize; i++) deck[i] = makeForward("D" + (i + 1), "Fire", 1, 1000);
		stackP2Deck(mw, deck);
		placeP2Forward(mw, makeTextCard("Ghis", "Water", "Forward", 4, 8000, "Judge", GHIS_9_106R));
		resolveStack(mw);
		mw.applyDamageToForward(false, 0, damage, true, false);
		resolveStack(mw);
		return mw;
	}

	@Test
	void ghisComesBackDullWithHisDamageGoneForTheTopThreeCards() {
		MainWindow mw = cpuGhisTakes(3000);
		assertEquals(1, mw.p2ForwardCards.size());
		assertEquals("Ghis", mw.p2ForwardCards.get(0).name());
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "onto the field dull");
		assertEquals(0, (int) mw.p2ForwardDamage.get(0), "a new object: the damage is gone");
		assertEquals(3, mw.gameState.getP2MainDeck().size());
		assertEquals(List.of("D1", "D2", "D3"),
				mw.gameState.getP2RemovedFromGame().stream().map(CardData::name).toList(), "the top 3 — and not Ghis");
	}

	@Test
	void aCpuGhisKeepsHisDamageWhenTheDeckCannotSpareThreeCards() {
		MainWindow mw = cpuGhisTakes(3000, 4);
		assertEquals(3000, (int) mw.p2ForwardDamage.get(0), "not blinked");
		assertEquals(4, mw.gameState.getP2MainDeck().size());
		assertTrue(mw.gameLogText().contains(
				"[CPU] declines (the deck cannot spare 3 of its 4 cards and still cover the next draw phase)"));
	}

	@Test
	void ghisBrokenByTheDamageIsOutOfHisAbilitysReach() {
		MainWindow mw = cpuGhisTakes(9000);
		assertTrue(mw.gameState.getP2BreakZone().stream().anyMatch(c -> c.name().equals("Ghis")), "stays broken");
		assertTrue(mw.gameState.getP2RemovedFromGame().isEmpty(), "nothing removed: not Ghis, not the deck");
		assertEquals(6, mw.gameState.getP2MainDeck().size());
	}

	// =========================================================================================
	// Five action abilities, each blocked by a different thing.
	//
	//   Ninja 2-114C       needed the Battle pairing read from either side of it.
	//   Amidatelion 15-022C  a whole-board trait strip that moves no power at all.
	//   Hope 23-051L       the independent-sentence rule split it and resolved only the removal,
	//                      so Hope left the game and never came back.
	//   Chocobo 7-055R     the +3000 lend worked; the promise to follow the borrower off the
	//                      field was dropped, making it a free boost.
	//   Terra 1-047R       the only printing of the damage doubler that omits "instead".
	// =========================================================================================

	// --- Ninja 2-114C ---------------------------------------------------------------------

	private static final String NINJA_EFFECT =
			"Break Ninja as well as the Forward that blocks or is blocked by Ninja.";

	@Test
	void ninjaBreaksItselfAndItsBattlePartner() {
		CardData ninja = makeForward("Ninja", "Lightning", 3, 7000);
		ForwardTarget partner = new ForwardTarget(false, 2, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.combatBattlePartnersOf(ninja)).thenReturn(List.of(partner));

		Consumer<GameContext> fn = ActionResolver.parse(NINJA_EFFECT, ninja);
		assertNotNull(fn, "Ninja should parse");
		fn.accept(ctx);

		verify(ctx).breakTarget(partner);
		verify(ctx).breakSourceCard(ninja);
	}

	/**
	 * The partner is broken first. Breaking Ninja first would shift the indices the partner target
	 * was resolved against whenever both sit on the same side of the field.
	 */
	@Test
	void ninjaBreaksThePartnerBeforeItself() {
		CardData ninja = makeForward("Ninja", "Lightning", 3, 7000);
		ForwardTarget partner = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.combatBattlePartnersOf(ninja)).thenReturn(List.of(partner));

		ActionResolver.parse(NINJA_EFFECT, ninja).accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).breakTarget(partner);
		order.verify(ctx).breakSourceCard(ninja);
	}

	/** Out of Battle there is no partner, and "Break Ninja" is unconditional either way. */
	@Test
	void ninjaStillBreaksItselfOutsideABattle() {
		CardData ninja = makeForward("Ninja", "Lightning", 3, 7000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.combatBattlePartnersOf(ninja)).thenReturn(List.of());

		ActionResolver.parse(NINJA_EFFECT, ninja).accept(ctx);

		verify(ctx).breakSourceCard(ninja);
		verify(ctx, never()).breakTarget(any());
	}

	// --- Duke Snakeheart 17-068R ----------------------------------------------------------
	//
	// The same trade, printed as a "when this blocks" auto ability rather than an action one, and
	// worded for the one role it can be in: Ninja may be activated from either side of a Battle
	// and names both, Duke Snakeheart only ever blocks. The Forward meant is the same Forward
	// either way, which is why one pattern reads both and no second primitive was needed.

	private static final String DUKE_SNAKEHEART_EFFECT =
			"break Duke Snakeheart and any Forwards that are blocked by Duke Snakeheart.";

	@Test
	void dukeSnakeheartBreaksItselfAndTheForwardItBlocks() {
		CardData duke = makeForward("Duke Snakeheart", "Earth", 2, 3000);
		ForwardTarget attacker = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = mock(GameContext.class);
		when(ctx.combatBattlePartnersOf(duke)).thenReturn(List.of(attacker));

		Consumer<GameContext> fn = ActionResolver.parse(DUKE_SNAKEHEART_EFFECT, duke);
		assertNotNull(fn, "Duke Snakeheart should parse");
		fn.accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).breakTarget(attacker);
		order.verify(ctx).breakSourceCard(duke);
	}

	@Test
	void dukeSnakeheartIsNamedRatherThanReportedUnread() {
		assertEquals("BreakSelfAndBattlePartner",
				ActionResolver.matchedPatternName(DUKE_SNAKEHEART_EFFECT,
						makeForward("Duke Snakeheart", "Earth", 2, 3000)));
	}

	@Test
	void bothHalvesOfTheSentenceMustNameTheSourceCard() {
		// The guard that keeps this pattern off a text describing somebody else's Battle. Widening
		// it to a second wording widened what could reach that guard, so both printings are checked.
		CardData duke = makeForward("Duke Snakeheart", "Earth", 2, 3000);
		assertNull(ActionResolver.parse(
				"break Duke Snakeheart and any Forwards that are blocked by Gilgamesh.", duke));
		assertNull(ActionResolver.parse(
				"Break Gilgamesh as well as the Forward that blocks or is blocked by Gilgamesh.", duke));
	}

	@Test
	void amidatelionStripsTheThreeKeywordsFromEveryOpposingForward() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(true);
		when(ctx.forwardsOf(false)).thenReturn(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD),
				new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD), new ForwardTarget(false, 0, ForwardTarget.CardZone.MONSTER)));
		ArgumentCaptor<ForwardTarget> targets = ArgumentCaptor.forClass(ForwardTarget.class);
		@SuppressWarnings("unchecked")
		ArgumentCaptor<EnumSet<CardData.Trait>> traits =
				(ArgumentCaptor<EnumSet<CardData.Trait>>) (ArgumentCaptor<?>) ArgumentCaptor.forClass(EnumSet.class);

		Consumer<GameContext> fn = ActionResolver.parse(AMIDATELION_EFFECT, makeForward("Amidatelion", "Water", 2, 0));
		assertNotNull(fn, "Amidatelion should parse");
		fn.accept(ctx);

		verify(ctx, times(3)).reduceTarget(targets.capture(), eq(0), traits.capture());
		assertEquals(EnumSet.of(CardData.Trait.HASTE, CardData.Trait.FIRST_STRIKE, CardData.Trait.BRAVE),
				traits.getValue(), "all three keywords, and no power change");
		for (ForwardTarget t : targets.getAllValues())
			assertFalse(t.isP1(), "only the opponent's Forwards");
	}

	/** Reads the opponent off isP1(), so a P2 caster strips P1's board rather than its own. */
	@Test
	void amidatelionStripsTheOtherSideWhenP2CastsIt() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(false);
		when(ctx.forwardsOf(true)).thenReturn(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
				new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD)));
		ArgumentCaptor<ForwardTarget> targets = ArgumentCaptor.forClass(ForwardTarget.class);

		ActionResolver.parse(AMIDATELION_EFFECT, makeForward("Amidatelion", "Water", 2, 0)).accept(ctx);

		verify(ctx, times(2)).reduceTarget(targets.capture(), eq(0), any());
		for (ForwardTarget t : targets.getAllValues()) assertTrue(t.isP1());
	}

	// --- Hope 23-051L ---------------------------------------------------------------------

	private static final String HOPE_EFFECT =
			"Remove Hope from the game. At the beginning of your next Main Phase 1, play Hope onto the field. "
			+ "You can only use this ability during your turn.";

	@Test
	void hopeRemovesItselfAndComesBackAtTheNextMainPhase1() {
		GameContext ctx = mock(GameContext.class);
		CardData hope = makeForward("Hope", "Water", 3, 7000);
		when(ctx.locateOnField(hope)).thenReturn(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));
		ArgumentCaptor<Consumer<GameContext>> queued = captorForConsumer();

		Consumer<GameContext> fn = ActionResolver.parse(HOPE_EFFECT, hope);
		assertNotNull(fn, "Hope should parse");
		fn.accept(ctx);

		verify(ctx).removeSourceCardFromGame(hope);
		verify(ctx).addPendingMainPhase1Effect(queued.capture());

		// The queued half is the part that used to be dropped entirely; it brings back this Hope.
		GameContext later = mock(GameContext.class);
		queued.getValue().accept(later);
		verify(later).playSourceFromRfpOntoField(hope);
	}

	@Test
	void hopeThatHasAlreadyLeftTheFieldQueuesNoReturn() {
		// Nothing was removed, so nothing comes back: not another Hope, nor this one from elsewhere.
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(HOPE_EFFECT, makeForward("Hope", "Water", 3, 7000)).accept(ctx);

		verify(ctx, never()).removeSourceCardFromGame(any());
		verify(ctx, never()).addPendingMainPhase1Effect(any());
	}

	/**
	 * The independent-sentence rule is what claimed this text: both sentences name Hope outright,
	 * so neither refers back to the other and the splitter resolved them separately — the removal
	 * happened and the return was discarded. This pins the ability to the parser that reads both.
	 */
	@Test
	void hopeIsNotSplitIntoTwoIndependentSentences() {
		assertEquals("RemoveSelfReturnNextMainPhase1",
				ActionResolver.fullDescription(HOPE_EFFECT, makeForward("Hope", "Water", 3, 7000)));
	}

	/** The trailing restriction is a flag on the ability, gated at activation, not an effect. */
	@Test
	void hopesTurnRestrictionDoesNotBlockTheEffectFromParsing() {
		String withoutRestriction =
				"Remove Hope from the game. At the beginning of your next Main Phase 1, play Hope onto the field.";
		assertNotNull(ActionResolver.parse(withoutRestriction, makeForward("Hope", "Water", 3, 7000)));
		assertEquals("RemoveSelfReturnNextMainPhase1",
				ActionResolver.fullDescription(withoutRestriction, makeForward("Hope", "Water", 3, 7000)));
	}

	@Test
	void chocoboLendsPowerAndMarksTheBorrowerToTakeItDown() {
		CardData chocobo = makeForward("Chocobo", "Wind", 2, 5000);
		ForwardTarget borrower = new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(borrower));
		when(ctx.lastChosenTargets()).thenReturn(List.of(borrower));

		Consumer<GameContext> fn = ActionResolver.parse(CHOCOBO_EFFECT, chocobo);
		assertNotNull(fn, "Chocobo should parse");
		fn.accept(ctx);

		verify(ctx).boostTarget(eq(borrower), eq(3000), any());
		verify(ctx).markTargetLeavesFieldTriggerThisTurn(borrower, chocobo,
				AutoAbility.delayed("that Forward", "leaves the field", "put Chocobo into the Break Zone."));
	}

	/** Chocobo cannot lend to itself — the exclusion has to reach the selection call. */
	@Test
	void chocoboCannotChooseItself() {
		CardData chocobo = makeForward("Chocobo", "Wind", 2, 5000);
		ForwardTarget borrower = new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(borrower));
		when(ctx.lastChosenTargets()).thenReturn(List.of(borrower));
		ArgumentCaptor<String> excludeName = ArgumentCaptor.forClass(String.class);

		ActionResolver.parse(CHOCOBO_EFFECT, chocobo).accept(ctx);

		verify(ctx).selectCharacters(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), excludeName.capture(), anyBoolean(), any(), anyBoolean());
		assertEquals("Chocobo", excludeName.getValue());
	}

	/** The drawback names the source, so a text naming some other card must not arm the mark. */
	@Test
	void theLeavesFieldMarkOnlyArmsForItsOwnSource() {
		CardData chocobo = makeForward("Chocobo", "Wind", 2, 5000);
		ForwardTarget borrower = new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(borrower));
		when(ctx.lastChosenTargets()).thenReturn(List.of(borrower));

		ActionResolver.parse(
				"Choose 1 Forward other than Chocobo. It gains +3000 power until the end of the turn. "
				+ "When that Forward leaves the field this turn, put Bahamut into the Break Zone.",
				chocobo).accept(ctx);

		verify(ctx, never()).markTargetLeavesFieldTriggerThisTurn(any(), any(), any());
	}

	@Test
	void chocobosDebtWaitsOnTheStackOnceTheBorrowerLeaves() {
		MainWindow mw = new MainWindow();
		CardData chocobo = makeForward("Chocobo", "Wind", 2, 5000);
		chocoboLendsOnP2(mw, chocobo);

		mw.buildGameContext(true).removeTargetFromGame(new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD));
		assertEquals(List.of(chocobo), mw.p2ForwardCards, "the debt waits on the Stack");
		assertEquals(1, mw.gameState.getStack().size());
		StackEntry entry = mw.gameState.getStack().get(0);
		assertSame(chocobo, entry.source());
		assertFalse(entry.isP1(), "controlled by the player who lent the power");
		assertEquals("put Chocobo into the Break Zone.", entry.autoAbility().effectText());

		resolveStack(mw);
		assertTrue(mw.p2ForwardCards.isEmpty());
		assertTrue(mw.gameState.getP2BreakZone().contains(chocobo));
	}

	@Test
	void chocoboIsNotPutIntoTheBreakZoneAfterLeavingWhileHisDebtWaits() {
		MainWindow mw = new MainWindow();
		CardData chocobo = makeForward("Chocobo", "Wind", 2, 5000);
		chocoboLendsOnP2(mw, chocobo);

		mw.buildGameContext(true).removeTargetFromGame(new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD));
		assertEquals(1, mw.gameState.getStack().size());
		mw.buildGameContext(true).removeTargetFromGame(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD));
		resolveStack(mw);
		assertFalse(mw.gameState.getP2BreakZone().contains(chocobo), "it left the field another way first");
	}

	@Test
	void aReplayedChocoboDoesNotPayTheDebtWaitingOnTheStack() {
		// Rule 11.8.17.3: the debt refers to the Chocobo that lent. Replayed, he is a new card.
		MainWindow mw = new MainWindow();
		CardData chocobo = makeForward("Chocobo", "Wind", 2, 5000);
		chocoboLendsOnP2(mw, chocobo);

		mw.buildGameContext(true).removeTargetFromGame(new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD));
		assertEquals(1, mw.gameState.getStack().size(), "the debt waits on the Stack");
		leaveAndReplay(mw, chocobo, false);
		resolveStack(mw);

		assertEquals(List.of(chocobo), mw.p2ForwardCards, "the Chocobo there now owes nothing");
		assertFalse(mw.gameState.getP2BreakZone().contains(chocobo));
	}

	@Test
	void aChocoboReplayedBeforeTheBorrowerLeavesOwesNothing() {
		MainWindow mw = new MainWindow();
		CardData chocobo = makeForward("Chocobo", "Wind", 2, 5000);
		CardData ally = chocoboLendsOnP2(mw, chocobo);

		leaveAndReplay(mw, chocobo, false);
		assertSame(ally, mw.p2ForwardCards.get(0));
		mw.buildGameContext(true).removeTargetFromGame(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD));
		resolveStack(mw);

		assertEquals(List.of(chocobo), mw.p2ForwardCards, "the lender left the field before the debt came due");
		assertFalse(mw.gameState.getP2BreakZone().contains(chocobo));
	}

	// --- Terra 1-047R ---------------------------------------------------------------------

	private static final String TERRA_EFFECT =
			"Terra gains \"If Terra deals damage to a Forward, double the damage\" until the end of the turn.";

	@Test
	void terraGrantsHerselfTheDamageDoublerForTheTurn() {
		CardData terra = makeForward("Terra", "Ice", 4, 8000);
		GameContext ctx = mock(GameContext.class);
		ArgumentCaptor<String> granted = ArgumentCaptor.forClass(String.class);

		Consumer<GameContext> fn = ActionResolver.parse(TERRA_EFFECT, terra);
		assertNotNull(fn, "Terra's Special should parse");
		fn.accept(ctx);

		verify(ctx).grantSelfFieldAbilityUntilEndOfTurn(eq(terra), granted.capture());
		assertTrue(granted.getValue().contains("double the damage"));
	}

	/**
	 * Terra's is the only printing of this doubler that omits "instead"; requiring it left the
	 * grant matching nothing at all. Both spellings must read as the same ability, since the damage
	 * paths recognise it through this one pattern.
	 */
	@Test
	void theDamageDoublerReadsBothPrintings() {
		assertTrue(AutoAbilityTriggers.FA_OUTGOING_DAMAGE_DOUBLER
				.matcher("If Terra deals damage to a Forward, double the damage").matches());
		assertTrue(AutoAbilityTriggers.FA_OUTGOING_DAMAGE_DOUBLER
				.matcher("If Jack deals damage to a Forward or your opponent, double the damage instead.").matches());
		// Still anchored: a sentence that merely ends this way is not a doubler.
		assertFalse(AutoAbilityTriggers.FA_OUTGOING_DAMAGE_DOUBLER
				.matcher("When Terra attacks, if Terra deals damage to a Forward, double the damage").matches());
	}

	// =========================================================================================
	// Four more action abilities. Three of the four already "parsed" while doing the wrong
	// thing, which is the failure mode the coverage report cannot see:
	//
	//   Neon 29-012H     did not parse at all.
	//   Biggs 4-090R     gave +1000 and dropped the upgrade, so controlling Wedge did nothing.
	//   Terra 29-033L    read as ChooseCharacter over a Break Zone Summon plus a stray
	//                    remove-from-game - it never made the Summon castable.
	//   Seer 29-107C     dealt its power and ignored the Summon discard that doubles it.
	// =========================================================================================

	// --- Neon 29-012H ---------------------------------------------------------------------

	private static final String NEON_EFFECT =
			"Choose 1 Summon or auto-ability. During this turn, if it deals damage to a Forward "
			+ "or a player, the damage becomes 0 instead.";

	@Test
	void neonBlanksTheDamageOfTheChosenEffect() {
		GameContext ctx = mock(GameContext.class);

		Consumer<GameContext> fn = ActionResolver.parse(NEON_EFFECT, makeForward("Neon", "Wind", 4, 8000));
		assertNotNull(fn, "Neon's Runic should parse");
		fn.accept(ctx);

		verify(ctx).chooseStackEntryZeroItsDamageThisTurn();
	}

	/**
	 * Runic shares its first sentence with Y'shtola 5-068L's cancel, and that parser matches with
	 * find(). Left alone it claimed this text and cancelled the effect outright — strictly better
	 * than what Neon prints, which lets the effect resolve and only blanks its damage.
	 */
	@Test
	void neonDoesNotCancelTheChosenEffect() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(NEON_EFFECT, makeForward("Neon", "Wind", 4, 8000)).accept(ctx);
		verify(ctx, never()).cancelStackEntry();

		// Y'shtola's own wording still cancels.
		GameContext y = mock(GameContext.class);
		ActionResolver.parse("Choose 1 Summon or auto-ability. Cancel its effect.",
				makeForward("Y'shtola", "Water", 5, 8000)).accept(y);
		verify(y).cancelStackEntry();
		verify(y, never()).chooseStackEntryZeroItsDamageThisTurn();
	}

	// --- Biggs 4-090R ---------------------------------------------------------------------

	private static final String BIGGS_EFFECT =
			"Choose 1 Job AVALANCHE Operative. It gains +1000 power until the end of the turn. "
			+ "If you control Card Name Wedge, it gains +2000 power until the end of the turn instead.";

	@Test
	void biggsGivesTheSmallerBoostWithoutWedge() {
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));
		when(ctx.controlConditionMet(any())).thenReturn(false);

		Consumer<GameContext> fn = ActionResolver.parse(BIGGS_EFFECT, makeForward("Biggs", "Earth", 2, 0));
		assertNotNull(fn, "Biggs should parse");
		fn.accept(ctx);

		verify(ctx).boostTarget(eq(t), eq(1000), any());
	}

	/**
	 * "Instead" means one figure or the other, never both — the upgrade replaces the base boost
	 * rather than stacking with it, so a Forward next to Wedge ends at +2000 and not +3000.
	 */
	@Test
	void biggsGivesTheUpgradeInsteadOfBothWhenItControlsWedge() {
		ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));
		when(ctx.controlConditionMet(any())).thenReturn(true);

		ActionResolver.parse(BIGGS_EFFECT, makeForward("Biggs", "Earth", 2, 0)).accept(ctx);

		verify(ctx).boostTarget(eq(t), eq(2000), any());
		verify(ctx, never()).boostTarget(eq(t), eq(1000), any());
		verify(ctx, times(1)).boostTarget(any(), anyInt(), any());
	}

	/** The choice is restricted to the Job named in the first sentence. */
	@Test
	void biggsChoosesOnlyAvalancheOperatives() {
		GameContext ctx = contextChoosing(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)));
		ArgumentCaptor<String> jobFilter = ArgumentCaptor.forClass(String.class);

		ActionResolver.parse(BIGGS_EFFECT, makeForward("Biggs", "Earth", 2, 0)).accept(ctx);

		verify(ctx).selectCharacters(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				jobFilter.capture(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		assertEquals("AVALANCHE Operative", jobFilter.getValue());
	}

	// --- Terra 29-033L --------------------------------------------------------------------

	private static final String TERRA_BZ_EFFECT =
			"Choose 1 Summon of cost 5 or less other than Light or Dark in your Break Zone. "
			+ "Cast it without paying the cost. If you cast it, remove that Summon from the game "
			+ "after use instead of putting it in the Break Zone.";

	@Test
	void terraCastsABreakZoneSummonFreeWithTheElementsSheExcludes() {
		GameContext ctx = mock(GameContext.class);
		@SuppressWarnings("unchecked")
		ArgumentCaptor<Set<String>> excluded =
				(ArgumentCaptor<Set<String>>) (ArgumentCaptor<?>) ArgumentCaptor.forClass(Set.class);

		Consumer<GameContext> fn = ActionResolver.parse(TERRA_BZ_EFFECT, makeForward("Terra", "Ice", 5, 0));
		assertNotNull(fn, "Terra's Break Zone cast should parse");
		fn.accept(ctx);

		// The third argument is the zone, added when 22-048H Nanaa Mihgo taught this family to
		// reach across the table. Terra reads her own Break Zone, so it is false.
		verify(ctx).chooseSummonInBzByMaxCostFreeCastRfgAfterUse(eq(5), excluded.capture(), eq(false), isNull(), eq(false));
		assertEquals(Set.of("Light", "Dark"), excluded.getValue());
	}

	// 12-029L The Emperor. The passive-grant guard used to claim every sentence opening "If you
	// have N or more … in your Break Zone," on the strength of the condition alone, and resolves
	// what it claims to a no-op — so this discard reported as parsed and never happened.
	@Test
	void theEmperorDiscardsOnlyWhenTheBreakZoneConditionHolds() {
		GameContext met = mock(GameContext.class);
		when(met.countSelfBreakZoneCards("The Emperor", null)).thenReturn(2);

		Consumer<GameContext> fn = ActionResolver.parse(EMPEROR_12_029L, null);
		assertNotNull(fn);
		fn.accept(met);
		verify(met).forceOpponentDiscard(1);
	}

	// And the other half, which is what the narrowing alone would have got wrong: dropping the
	// guard without adding the gate leaves the payoff to a find() parser that runs it every time.
	@Test
	void theEmperorDiscardsNothingBelowTheThreshold() {
		GameContext unmet = mock(GameContext.class);
		when(unmet.countSelfBreakZoneCards("The Emperor", null)).thenReturn(1);

		ActionResolver.parse(EMPEROR_12_029L, null).accept(unmet);
		verify(unmet, never()).forceOpponentDiscard(anyInt());
	}

	// 13-120H Doga is the same bug with a type filter rather than a card name. Summons are counted
	// as cards, never as Characters.
	@Test
	void dogaOffersTheFreeCastOnlyOnNineSummons() {
		GameContext met = mock(GameContext.class);
		when(met.countSelfBreakZoneMatching(false, false, false, true, null, -1)).thenReturn(9);
		ActionResolver.parse(DOGA_13_120H, null).accept(met);
		verify(met).castSummonFromHandFree(anyInt(), anyBoolean(), any());

		GameContext unmet = mock(GameContext.class);
		when(unmet.countSelfBreakZoneMatching(false, false, false, true, null, -1)).thenReturn(8);
		ActionResolver.parse(DOGA_13_120H, null).accept(unmet);
		verify(unmet, never()).castSummonFromHandFree(anyInt(), anyBoolean(), any());
	}

	// The description names the gate and what it guards, so a regression that drops the condition
	// again shows up in the golden file rather than only at the table.
	@Test
	void theBreakZoneGateNamesTheEffectItGuards() {
		assertEquals("IfBreakZoneCount(OpponentDiscard)",
				ActionResolver.fullDescription(EMPEROR_12_029L, null));
		assertEquals("IfBreakZoneCount(CastSummonFromHandFree)",
				ActionResolver.fullDescription(DOGA_13_120H, null));
	}

	// A genuine passive grant behind the same condition keeps its own handling — it is applied out
	// of fieldPowerGrants(), so the guard must still claim it ahead of this gate.
	@Test
	void aRealGrantBehindTheSameConditionIsStillAFieldPowerGrant() {
		assertEquals("FieldPowerGrant", ActionResolver.matchedPatternName(
				"If you have 2 or more Lightning Summons in your Break Zone, "
				+ "Ramuh, Lord of Levin gains Haste.",
				makeForward("Ramuh, Lord of Levin", "Lightning", 5, 9000)));
		assertEquals("FieldPowerGrant", ActionResolver.matchedPatternName(
				"If there are 10 or more cards in your Break Zone, the Job Disciplinary Committee "
				+ "Member Forwards you control gain +2000 power and First Strike.",
				makeForward("Fujin", "Lightning", 2, 5000)));
	}

	private static final String EDEA_22_075H =
			"Choose 1 Forward. It loses 4000 power until the end of the turn. If there are 10 or "
			+ "more cards in your Break Zone, it loses 8000 power until the end of the turn instead.";

	// 22-075H Edea. "Instead" is one figure or the other, never both — and the upgrade's figure was
	// being found in the middle of the sentence by the plain reduce arm, so it had to be read off
	// the whole followup like its control-gated sibling 4-090R Biggs.
	@Test
	void edeaReducesByTheBaseFigureBelowTenCardsInTheBreakZone() {
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));
		when(ctx.countSelfBreakZoneMatching(true, true, true, true, null, -1)).thenReturn(9);

		Consumer<GameContext> fn = ActionResolver.parse(EDEA_22_075H, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).reduceTarget(theirs, 4000, EnumSet.noneOf(CardData.Trait.class));
		verify(ctx, never()).reduceTarget(any(), eq(8000), any());
	}

	@Test
	void edeaReducesByTheUpgradedFigureAtTenCardsAndNotBoth() {
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));
		when(ctx.countSelfBreakZoneMatching(true, true, true, true, null, -1)).thenReturn(10);

		ActionResolver.parse(EDEA_22_075H, null).accept(ctx);

		verify(ctx).reduceTarget(theirs, 8000, EnumSet.noneOf(CardData.Trait.class));
		verify(ctx, never()).reduceTarget(any(), eq(4000), any());
	}

	// As printed, the ability ends in a use restriction. The two tests above leave it off, and with
	// it on the anchored upgrade reader missed and the split ran the base figure alone.
	@Test
	void edeaUpgradesWithHerPrintedUseRestrictionStillAttached() {
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));
		when(ctx.countSelfBreakZoneMatching(true, true, true, true, null, -1)).thenReturn(10);

		ActionResolver.parse(EDEA_22_075H + " You can only use this ability during your turn and only "
				+ "once per turn.", null).accept(ctx);

		verify(ctx).reduceTarget(theirs, 8000, EnumSet.noneOf(CardData.Trait.class));
		verify(ctx, never()).reduceTarget(any(), eq(4000), any());
	}

	private static final String MELO_30_095C =
			"choose 1 Forward opponent controls. It loses 4000 power until the end of the turn. If you have 10 "
			+ "or more Category FFBE cards in your Break Zone, it loses 8000 power until the end of the turn instead.";

	// 30-095C Melo: Edea's wording with the count narrowed to a Category, which the shared Break Zone
	// counter did not read — so the upgrade fell to the secondary split, which ran the base alone.
	@Test
	void meloReducesByTheBaseFigureBelowTenFfbeCards() {
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));
		when(ctx.countSelfBreakZoneCardsOfCategory("FFBE", true, true, true, true)).thenReturn(9);

		ActionResolver.parse(MELO_30_095C, null).accept(ctx);

		verify(ctx).reduceTarget(theirs, 4000, EnumSet.noneOf(CardData.Trait.class));
		verify(ctx, never()).reduceTarget(any(), eq(8000), any());
	}

	@Test
	void meloReducesByTheUpgradedFigureAtTenFfbeCardsAndNotBoth() {
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));
		when(ctx.countSelfBreakZoneCardsOfCategory("FFBE", true, true, true, true)).thenReturn(10);

		ActionResolver.parse(MELO_30_095C, null).accept(ctx);

		verify(ctx).reduceTarget(theirs, 8000, EnumSet.noneOf(CardData.Trait.class));
		verify(ctx, never()).reduceTarget(any(), eq(4000), any());
	}

	// The count behind Melo's gate, on a real board: either Category slot, every type for "cards",
	// Characters only when the filter says so, and only the ability user's own Break Zone.
	@Test
	void theCategoryBreakZoneCountReadsOnlyTheUsersOwnCardsOfThatCategory() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP1BreakZone().add(makeCategoryCard("Brave Forward", "FFBE", "Forward"));
		mw.gameState.getP1BreakZone().add(makeCategoryCard("Brave Backup", "FFBE", "Backup"));
		mw.gameState.getP1BreakZone().add(makeCategoryCard("Brave Summon", "FFBE", "Summon"));
		mw.gameState.getP1BreakZone().add(makeCategoryCard("Other Forward", "VII", "Forward"));
		mw.gameState.getP2BreakZone().add(makeCategoryCard("Their Forward", "FFBE", "Forward"));

		GameContext p1 = mw.buildGameContext(true);
		assertEquals(3, p1.countSelfBreakZoneCardsOfCategory("FFBE", true, true, true, true));
		assertEquals(2, p1.countSelfBreakZoneCardsOfCategory("FFBE", true, true, true, false));
		assertEquals(0, p1.countSelfBreakZoneCardsOfCategory("FF", true, true, true, true));
		assertEquals(1, mw.buildGameContext(false).countSelfBreakZoneCardsOfCategory("FFBE", true, true, true, true));
	}

	// The general upgrade (stateGatedInsteadUpgrade): a base, then "If <condition>, <alt> instead."
	// with no dedicated reader. Unread, the base ran and the upgrade sentence was a logged gap.

	private static final String WARRIOR_17_069C =
			"Choose 1 Forward. It gains +2000 power until the end of the turn. If you have received a "
			+ "point of damage this turn, it gains +10000 power until the end of the turn instead.";

	private static final String CAGNAZZO_25_089R =
			"choose 1 Forward opponent controls. Return it to its owner's hand. If you control a Card "
			+ "Name Golbez, put it into the Break Zone instead.";

	@Test
	void warriorGainsTheUpgradedBoostAloneWhenDamagedThisTurn() {
		ForwardTarget mine = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(mine));
		when(ctx.selfReceivedDamageThisTurn()).thenReturn(true);

		ActionResolver.parse(WARRIOR_17_069C, null).accept(ctx);

		verify(ctx).boostTarget(mine, 10000, EnumSet.noneOf(CardData.Trait.class));
		verify(ctx, never()).boostTarget(any(), eq(2000), any());
	}

	@Test
	void warriorGainsTheBaseBoostWhenUndamaged() {
		ForwardTarget mine = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(mine));
		when(ctx.selfReceivedDamageThisTurn()).thenReturn(false);

		ActionResolver.parse(WARRIOR_17_069C, null).accept(ctx);

		verify(ctx).boostTarget(mine, 2000, EnumSet.noneOf(CardData.Trait.class));
		verify(ctx, never()).boostTarget(any(), eq(10000), any());
		verify(ctx, never()).logEntry(contains("not yet implemented"));
	}

	@Test
	void cagnazzoBreaksInsteadOfReturningWithGolbez() {
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));
		when(ctx.controlConditionMet(any())).thenReturn(true);

		ActionResolver.parse(CAGNAZZO_25_089R, makeForward("Cagnazzo", "Water", 4, 8000)).accept(ctx);

		verify(ctx).forceTargetToBreakZone(theirs);
		verify(ctx, never()).returnP2ForwardToHand(anyInt());
	}

	@Test
	void cagnazzoReturnsItWithoutGolbez() {
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));
		when(ctx.controlConditionMet(any())).thenReturn(false);

		ActionResolver.parse(CAGNAZZO_25_089R, makeForward("Cagnazzo", "Water", 4, 8000)).accept(ctx);

		verify(ctx).returnP2ForwardToHand(0);
		verify(ctx, never()).forceTargetToBreakZone(any());
	}

	// Upgrade conditions parseDamageInsteadCondition did not read, which left the upgrade a logged gap.

	@Test
	void palomUpgradesOnHisOwnExpCounters() {
		CardData palom = makeForward("Palom", "Fire", 2, 4000);
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));
		when(ctx.getCounters(palom, "EXP")).thenReturn(3);

		ActionResolver.parse("Choose 1 Forward. Deal it 2000 damage. If there are 3 or more EXP Counters "
				+ "placed on Palom, deal it 8000 damage instead. You can only use this ability once per turn.",
				palom).accept(ctx);

		verify(ctx).damageTarget(theirs, 8000);
		verify(ctx, never()).damageTarget(any(), eq(2000));
	}

	@Test
	void countersOnACardOtherThanTheSourceAreNotRead() {
		assertNull(ActionResolver.bindConditionToSource(ActionResolver.parseDamageInsteadCondition(
				"there are 3 or more EXP Counters placed on Porom"), makeForward("Palom", "Fire", 2, 4000)));
	}

	@Test
	void warriorOfLightUpgradesWithACrystal() {
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));
		when(ctx.crystalCount()).thenReturn(1);

		ActionResolver.parse("choose 1 Forward. Deal it 5000 damage. If you have a 《C》, deal it 8000 damage "
				+ "instead.", null).accept(ctx);

		verify(ctx).damageTarget(theirs, 8000);
	}

	@Test
	void onionKnightUpgradesOnTheDiscardedCardsElement() {
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		String text = "Choose 1 Forward. Deal it 3000 damage. If the discarded card is of Earth Element, "
				+ "deal it 6000 damage instead.";

		GameContext earth = ctxChoosing(List.of(theirs));
		when(earth.lastDiscardedCostCardElements()).thenReturn(List.of("Water", "Earth"));
		ActionResolver.parse(text, null).accept(earth);
		verify(earth).damageTarget(theirs, 6000);

		GameContext fire = ctxChoosing(List.of(theirs));
		when(fire.lastDiscardedCostCardElements()).thenReturn(List.of("Fire"));
		ActionResolver.parse(text, null).accept(fire);
		verify(fire).damageTarget(theirs, 3000);
	}

	@Test
	void gladiatorUpgradesTheBoostOnTheDiscardedCardsElement() {
		ForwardTarget mine = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(mine));
		when(ctx.lastDiscardedCostCardElements()).thenReturn(List.of("Fire"));

		ActionResolver.parse("Choose 1 Forward. It gains +1000 power until the end of the turn. If the "
				+ "discarded card is of Fire Element, it gains +3000 power until the end of the turn instead.",
				null).accept(ctx);

		verify(ctx).boostTarget(mine, 3000, EnumSet.noneOf(CardData.Trait.class));
		verify(ctx, never()).boostTarget(any(), eq(1000), any());
	}

	@Test
	void crayClawReadsTheOrLessCardsWordOrder() {
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		String text = "choose 1 Forward opponent controls. Deal it 5000 damage. If your opponent has 2 or "
				+ "less cards in their hand, deal it 8000 damage instead.";

		GameContext two = ctxChoosing(List.of(theirs));
		when(two.opponentHandSize()).thenReturn(2);
		ActionResolver.parse(text, null).accept(two);
		verify(two).damageTarget(theirs, 8000);

		GameContext three = ctxChoosing(List.of(theirs));
		when(three.opponentHandSize()).thenReturn(3);
		ActionResolver.parse(text, null).accept(three);
		verify(three).damageTarget(theirs, 5000);
	}

	// 16-137S Rikku. The upgrade joins a second action, which targetActionAndEffect reads whole —
	// the put branch alone would have put the Forward on top of the deck and not drawn.
	@Test
	void rikkuPutsOnTopAndDrawsWithASummoner() {
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));
		when(ctx.controlConditionMet(any())).thenReturn(true);

		ActionResolver.parse("choose 1 Forward opponent controls. Return it to its owner's hand. If you "
				+ "control a Job Summoner Forward, put it on top of its owner's deck and draw 1 card instead.",
				null).accept(ctx);

		verify(ctx).returnP2ForwardToDeckTop(0);
		verify(ctx).drawCards(1);
		verify(ctx, never()).returnP2ForwardToHand(anyInt());
	}

	// A join nothing reads whole stays a logged gap rather than half an upgrade: "break it" points
	// back at the chosen card, so it is neither a standalone effect nor a second subject-first action.
	@Test
	void anUpgradeJoiningAnUnreadSecondActionIsLeftAsAGap() {
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));
		when(ctx.controlConditionMet(any())).thenReturn(true);

		ActionResolver.parse("choose 1 Forward opponent controls. Return it to its owner's hand. If you "
				+ "control a Job Summoner Forward, activate it and break it instead.", null).accept(ctx);

		verify(ctx).logEntry(contains("not yet implemented"));
		verify(ctx, never()).breakTarget(any());
	}

	// "If <cond>, <alt> instead." is never a second effect after the base. 25-075C broke after
	// dulling, whatever it controlled: the split's break arm found the verb in the sentence.
	@Test
	void anInsteadSentenceIsNotRunAfterTheBase() {
		String text = "choose 1 Forward opponent controls. Dull it. If you control 5 or more Job Class Zero "
				+ "Cadet, break it instead.";
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);

		GameContext unmet = ctxChoosing(List.of(theirs));
		when(unmet.controlConditionMet(any())).thenReturn(false);
		ActionResolver.parse(text, null).accept(unmet);
		verify(unmet).dullTarget(theirs);
		verify(unmet, never()).breakTarget(any());

		GameContext met = ctxChoosing(List.of(theirs));
		when(met.controlConditionMet(any())).thenReturn(true);
		ActionResolver.parse(text, null).accept(met);
		verify(met).breakTarget(theirs);
		verify(met, never()).dullTarget(any());
	}

	// 3-151S: a base behind a board-state gate goes back through the chain's state gate whole.
	@Test
	void aGatedBaseKeepsItsGateUnderTheUpgrade() {
		String text = "choose 1 Forward opponent controls. If you control 2 or more Job Class Zero Cadet "
				+ "Forwards, dull it. If you control 5 or more Job Class Zero Cadet Forwards, break it instead.";
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));
		when(ctx.controlConditionMet(any())).thenReturn(false);   // and the mock counts no Cadets

		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx, never()).dullTarget(any());
		verify(ctx, never()).breakTarget(any());
	}

	// An alt that never mentions the chosen card is run on its own after the choice: 8-050C's
	// sweep had run unconditionally after the base.
	@Test
	void aStandaloneAltRunsOnItsOwnAndOnlyWhenMet() {
		String text = "choose up to 2 Backups you control. If you have received 3 points of damage or more, "
				+ "activate them. If you have received 5 points of damage or more, activate all the Backups "
				+ "you control instead.";
		GameContext unmet = ctxChoosing(List.of());
		when(unmet.selfDamageCount()).thenReturn(3);
		ActionResolver.parse(text, null).accept(unmet);
		verify(unmet, never()).logEntry(contains("Activate all Backups"));

		GameContext met = ctxChoosing(List.of());
		when(met.selfDamageCount()).thenReturn(5);
		ActionResolver.parse(text, null).accept(met);
		verify(met).logEntry(contains("Activate all Backups"));
		verify(met, never()).activateTarget(any());
	}

	// "<action on it>, and <effect of its own>": both parts, where the Activate branch read the
	// first alone. 11-055R Pandemonium's base, on a real board.
	@Test
	void pandemoniumActivatesTheBackupAndSweepsTheOpponentsForwards() {
		MainWindow mw = new MainWindow();
		mw.p1BackupCards[0]  = makeForward("Scholar", "Wind", 2, 0);
		mw.p1BackupStates[0] = CardState.DULL;
		CardData weak = makeForward("Weak", "Fire", 1, 2000);
		placeP2Forward(mw, weak);

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP)));
		ActionResolver.parse("Choose up to 1 Backup you control. Activate it, and deal 2000 damage to all "
				+ "the Forwards opponent controls.", makeForward("Pandemonium", "Wind", 5, 0)).accept(ctx);

		assertEquals(CardState.ACTIVE, mw.p1BackupStates[0], "the Backup is activated");
		assertTrue(mw.gameState.getP2BreakZone().contains(weak), "and the sweep deals its 2000");
	}

	@Test
	void shockTrooperBreaksTheChosenForwardAndItself() {
		CardData trooper = makeForward("Shock Trooper", "Ice", 4, 8000);
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));

		ActionResolver.parse("choose 1 Forward opponent controls. Break it and break Shock Trooper.", trooper)
				.accept(ctx);

		verify(ctx).breakTarget(theirs);
		verify(ctx).breakSourceCard(trooper);
	}

	// A right part whose subject is the chosen cards acts on them, not on the source: 21-107R
	// Mihli's "they gain +1000 power", parsed standalone, boosted Mihli.
	@Test
	void mihliActivatesAndBoostsTheChosenForwards() {
		CardData mihli = makeForward("Springserpent General Mihli Aliapoh", "Water", 4, 8000);
		ForwardTarget a = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		ForwardTarget b = new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(a, b));

		ActionResolver.parse("Choose 2 Forwards other than Springserpent General Mihli Aliapoh. Activate them "
				+ "and they gain +1000 power until the end of the turn.", mihli).accept(ctx);

		verify(ctx).activateTarget(a);
		verify(ctx).activateTarget(b);
		verify(ctx).boostTarget(a, 1000, EnumSet.noneOf(CardData.Trait.class));
		verify(ctx).boostTarget(b, 1000, EnumSet.noneOf(CardData.Trait.class));
		verify(ctx, never()).boostSourceForward(any(), anyInt(), any());
	}

	// "At the end of the turn, <return | remove | break> it." after a choose: delayed, by identity.
	// Unread, 9-110C King of Concordia kept the +2000 and the Forward; 1-104H's break arm broke the
	// Forward at once, wasting the +5000 it had just given.

	@Test
	void kingOfConcordiaReturnsTheBoostedForwardAtTheEndOfTheTurn() {
		MainWindow mw = new MainWindow();
		CardData ally = makeForward("Ally", "Wind", 3, 7000);
		mw.gameState.getIdentity().put(ally, true);
		mw.placeCardInForwardZone(ally);

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse("Choose 1 Forward you control. It gains +2000 power until the end of the turn. "
				+ "At the end of the turn, return it to its owner's hand.",
				makeForward("King of Concordia", "Wind", 3, 0)).accept(ctx);

		assertEquals(9000, mw.effectiveP1ForwardPower(0), "boosted for the turn");
		assertTrue(mw.p1ForwardCards.contains(ally), "and still on the field until the turn ends");

		mw.fireEndOfTurnEffects(true);
		assertFalse(mw.p1ForwardCards.contains(ally));
		assertTrue(mw.gameState.getP1Hand().contains(ally), "back in its owner's hand");
	}

	@Test
	void aDelayedBreakWaitsForTheEndOfTheTurn() {
		MainWindow mw = new MainWindow();
		CardData ally = makeForward("Ally", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(ally, true);
		mw.placeCardInForwardZone(ally);

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse("Choose 1 Forward you control. It gains +5000 power until the end of the turn. "
				+ "At the end of the turn, break it.", makeForward("Firion", "Fire", 3, 7000)).accept(ctx);

		assertTrue(mw.p1ForwardCards.contains(ally), "not broken yet");
		mw.fireEndOfTurnEffects(true);
		assertTrue(mw.gameState.getP1BreakZone().contains(ally), "broken at the end of the turn");
	}

	// "Remove it from the game. Play it onto the field at the end of the turn." 15-047R Kytes: the
	// card was removed and never came back.
	@Test
	void kytesPlaysTheRemovedForwardBackAtTheEndOfTheTurn() {
		MainWindow mw = new MainWindow();
		CardData theirs = makeForward("Theirs", "Fire", 3, 7000);
		placeP2Forward(mw, theirs);

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse("Choose 1 Forward. Remove it from the game. Play it onto the field at the end of "
				+ "the turn.", makeForward("Kytes", "Lightning", 3, 5000)).accept(ctx);

		assertTrue(mw.gameState.getP2PermanentRfp().contains(theirs), "removed");
		mw.fireEndOfTurnEffects(true);
		assertFalse(mw.gameState.getP2PermanentRfp().contains(theirs));
		assertTrue(mw.p2ForwardCards.contains(theirs), "and back on its owner's field");
	}

	// "attacking" and "blocking" filters read the combat in progress. The selector passed
	// p1AttackSelection — emptied when the attack is declared — for P1 and false for P2, and false
	// for blocking on both sides, so "Choose 1 attacking/blocking Forward" found nothing mid-combat.
	// Driven through P2's context, whose choice is the CPU's and needs no dialog.

	@Test
	void anAttackingFilterFindsTheDeclaredAttacker() {
		MainWindow mw = new MainWindow();
		CardData attacker  = makeForward("Attacker", "Fire", 3, 5000);
		CardData bystander = makeForward("Bystander", "Fire", 3, 5000);
		mw.gameState.getIdentity().put(attacker, true);
		mw.gameState.getIdentity().put(bystander, true);
		mw.placeCardInForwardZone(bystander);
		mw.placeCardInForwardZone(attacker);
		mw.p1DeclaredAttackers.add(attacker);
		assertEquals(1, mw.buildGameContext(false).countOppFieldCardsWithCondition(true, false, false, "attacking"));

		ActionResolver.parse("Choose 1 attacking Forward. Deal it 5000 damage.", null)
				.accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP1BreakZone().contains(attacker), "the attacker is chosen and broken");
		assertTrue(mw.p1ForwardCards.contains(bystander), "the Forward standing back is not attacking");
	}

	@Test
	void aBlockingFilterFindsTheBlocker() {
		MainWindow mw = new MainWindow();
		CardData idle    = makeForward("Idle", "Ice", 3, 7000);
		CardData blocker = makeForward("Blocker", "Ice", 3, 7000);
		mw.gameState.getIdentity().put(idle, true);
		mw.gameState.getIdentity().put(blocker, true);
		mw.placeCardInForwardZone(idle);     // idx 0
		mw.placeCardInForwardZone(blocker);  // idx 1
		mw.p1BlockingIdx = 1;

		ActionResolver.parse("Choose 1 blocking Forward. Break it.", null).accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP1BreakZone().contains(blocker));
		assertTrue(mw.p1ForwardCards.contains(idle));
	}

	// "N or more Job X and/or Card Name Y" counts cards that are either. Named-card mode used to
	// find the "Card Name Y" inside it, so 29-056R drew for one card named Chocobo.
	@Test
	void aJobAndOrNameCountCountsEachCardOnce() {
		ControlCondition three = CardData.parseControlCondition("3 or more Job Chocobo and/or Card Name Chocobo");
		MainWindow mw = new MainWindow();
		// Distinct names: a second Card Name Chocobo would be sent away by the uniqueness rule.
		CardData named = makeJobCard("Chocobo", "Wind", "Forward", "Chocobo");   // both — counts once
		CardData boco  = makeJobCard("Boco", "Wind", "Forward", "Chocobo");      // by Job
		CardData third = makeJobCard("Koko", "Wind", "Forward", "Chocobo");      // by Job
		for (CardData c : List.of(named, boco, third)) mw.gameState.getIdentity().put(c, true);
		mw.placeCardInForwardZone(named);
		mw.placeCardInForwardZone(boco);
		assertFalse(mw.buildGameContext(true).controlConditionMet(three), "two cards are not three");

		mw.placeCardInForwardZone(third);
		assertTrue(mw.buildGameContext(true).controlConditionMet(three));

		// And a card counts by its name alone.
		MainWindow byName = new MainWindow();
		CardData nameOnly = makeJobCard("Chocobo", "Wind", "Forward", "Warrior");
		for (CardData c : List.of(nameOnly, boco, third)) {
			byName.gameState.getIdentity().put(c, true);
			byName.placeCardInForwardZone(c);
		}
		assertTrue(byName.buildGameContext(true).controlConditionMet(three));
	}

	// "If <cond>, also <action>." after a choose: the payoff only when the condition holds. Unread,
	// each logged a gap; the find() arms behind would have taken the verb without the condition.

	@Test
	void lightningDrawsOnlyWhenTheDiscardedCardIsLightning() {
		String text = "choose 1 Forward. Break it. If the discarded card is a Card Name Lightning, also draw 1 card.";
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);

		GameContext hit = ctxChoosing(List.of(theirs));
		when(hit.lastDiscardedCard()).thenReturn(makeForward("Lightning", "Lightning", 5, 9000));
		ActionResolver.parse(text, null).accept(hit);
		verify(hit).breakTarget(theirs);
		verify(hit).drawCards(1);

		GameContext miss = ctxChoosing(List.of(theirs));
		when(miss.lastDiscardedCard()).thenReturn(makeForward("Snow", "Ice", 5, 9000));
		ActionResolver.parse(text, null).accept(miss);
		verify(miss).breakTarget(theirs);
		verify(miss, never()).drawCards(anyInt());
	}

	@Test
	void klaraAlsoFreezesTheChosenCharactersWithThreeWarriors() {
		String text = "choose up to 2 Characters. Dull them. If you control 3 or more Job Warrior and/or Card "
				+ "Name Warrior, also Freeze them.";
		ForwardTarget a = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		ForwardTarget b = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);

		GameContext met = ctxChoosing(List.of(a, b));
		when(met.controlConditionMet(any())).thenReturn(true);
		ActionResolver.parse(text, null).accept(met);
		verify(met).freezeTarget(a);
		verify(met).freezeTarget(b);

		GameContext unmet = ctxChoosing(List.of(a, b));
		ActionResolver.parse(text, null).accept(unmet);
		verify(unmet, never()).freezeTarget(any());
	}

	@Test
	void soldierCandidateReadsANamedCardInTheBreakZone() {
		String text = "choose 1 Character opponent controls. Dull it. If you have a Card Name SOLDIER Candidate "
				+ "in your Break Zone, also Freeze it.";
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(theirs));
		when(ctx.countSelfBreakZoneCards("SOLDIER Candidate", null)).thenReturn(1);

		ActionResolver.parse(text, null).accept(ctx);

		verify(ctx).dullTarget(theirs);
		verify(ctx).freezeTarget(theirs);
	}

	// An upgrade gated on the chosen card is settled per card, after the choice.

	@Test
	void chocoboSamGivesTheLargerBoostToAChocobo() {
		String sam = "Choose 1 Forward. It gains +1000 power until the end of the turn. If it is a Job Chocobo "
				+ "or a Card Name Chocobo, it gains +3000 power until the end of the turn instead.";
		ForwardTarget mine = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);

		GameContext chocobo = ctxChoosing(List.of(mine));
		when(chocobo.targetCard(mine)).thenReturn(makeJobCard("Boco", "Wind", "Forward", "Chocobo"));
		ActionResolver.parse(sam, null).accept(chocobo);
		verify(chocobo).boostTarget(mine, 3000, EnumSet.noneOf(CardData.Trait.class));

		GameContext other = ctxChoosing(List.of(mine));
		when(other.targetCard(mine)).thenReturn(makeJobCard("Zidane", "Wind", "Forward", "Thief"));
		ActionResolver.parse(sam, null).accept(other);
		verify(other).boostTarget(mine, 1000, EnumSet.noneOf(CardData.Trait.class));
	}

	// 15-122L Mog (VI): two draw-count tiers, the higher one replacing the lower. The return ran
	// whatever had been drawn — "During this turn, if …" hid the gate from the gate readers.
	@Test
	void mogReturnsOrBreaksByHowManyCardsWereDrawn() {
		String mog = "choose up to 1 Forward other than Mog (VI). During this turn, if you have drawn 4 or more "
				+ "cards, return it to its owner's hand. If you have drawn 6 or more cards, put it into the Break "
				+ "Zone instead.";
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		for (int drawn : new int[]{3, 4, 6}) {
			GameContext ctx = ctxChoosing(List.of(theirs));
			when(ctx.selfCardsDrawnThisTurn()).thenReturn(drawn);
			ActionResolver.parse(mog, makeForward("Mog (VI)", "Earth", 3, 7000)).accept(ctx);
			verify(ctx, times(drawn == 4 ? 1 : 0)).returnP2ForwardToHand(0);
			verify(ctx, times(drawn == 6 ? 1 : 0)).forceTargetToBreakZone(theirs);
		}
	}

	// 29-037C MAI: "If its cost is 2 or less, break it. If its cost is 3 or more, return it to its
	// owner's hand." The plain break branch found "break it" and broke any Monster, cost unread.
	@Test
	void maiBreaksACheapMonsterAndReturnsADearOne() {
		String mai = "choose 1 Monster opponent controls. If its cost is 2 or less, break it. If its cost is 3 "
				+ "or more, return it to its owner's hand.";
		for (int cost : new int[]{2, 4}) {
			MainWindow mw = new MainWindow();
			CardData monster = new CardData(null, "Beast", "Water", cost, 5000, "Monster",
					false, 0, false, false, Set.of(), 0, List.of(), null, List.of(),
					List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
					List.of(), List.of(), false, false, null, false, false, false, false, false, 1,
					null, null, null, "");
			mw.gameState.getIdentity().put(monster, true);
			mw.placeCardInMonsterZone(monster);

			ActionResolver.parse(mai, makeForward("MAI", "Water", 3, 7000)).accept(mw.buildGameContext(false));

			if (cost == 2) assertTrue(mw.gameState.getP1BreakZone().contains(monster), "cost 2 is broken");
			else {
				assertTrue(mw.gameState.getP1Hand().contains(monster), "cost 4 returns to hand");
				assertFalse(mw.gameState.getP1BreakZone().contains(monster), "and is not broken");
			}
		}
	}

	// Upgrades whose condition was unread: what was discarded to cast the card, and what the
	// ability's cost removed. Each alt is "<action> and draw 1 card", read by targetActionAndEffect.

	@Test
	void ramuhUpgradesWhenARamuhWasDiscardedToCastIt() {
		String text = "Choose 1 Forward opponent controls. Deal it 5000 damage. If you discarded a Card Name "
				+ "Ramuh to cast Ramuh, deal it 7000 damage and draw 1 card instead.";
		CardData ramuh = makeSummon("Ramuh", "Lightning", 2, text);
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);

		GameContext paidWithRamuh = ctxChoosing(List.of(theirs));
		when(paidWithRamuh.cardsDiscardedToCastList(ramuh)).thenReturn(List.of(makeSummon("Ramuh", "Lightning", 2, text)));
		ActionResolver.parse(text, ramuh).accept(paidWithRamuh);
		verify(paidWithRamuh).damageTarget(theirs, 7000);
		verify(paidWithRamuh).drawCards(1);
		verify(paidWithRamuh, never()).damageTarget(any(), eq(5000));

		GameContext paidOtherwise = ctxChoosing(List.of(theirs));
		when(paidOtherwise.cardsDiscardedToCastList(ramuh)).thenReturn(List.of(makeForward("Snow", "Ice", 3, 7000)));
		ActionResolver.parse(text, ramuh).accept(paidOtherwise);
		verify(paidOtherwise).damageTarget(theirs, 5000);
		verify(paidOtherwise, never()).drawCards(anyInt());
	}

	// Doga 13-120H: "When Doga enters the field, draw 1 card for each Summon you discarded to cast
	// Doga." DrawCards used to take the "Draw 1 card" off the front and draw one whatever was paid.
	private static final String DOGA_13_120H_DRAW = "draw 1 card for each Summon you discarded to cast Doga.";

	@Test
	void dogaDrawsOneForEachSummonDiscardedToCastIt() {
		CardData doga = makeForward("Doga", "Water", 5, 8000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.cardsDiscardedToCastList(doga)).thenReturn(List.of(
				makeSummon("Shiva", "Ice", 2, ""), makeForward("Snow", "Ice", 3, 7000), makeSummon("Ramuh", "Water", 3, "")));

		assertEquals("DrawPerTypeDiscardedToCast", ActionResolver.matchedPatternName(DOGA_13_120H_DRAW, doga));
		ActionResolver.parse(DOGA_13_120H_DRAW, doga).accept(ctx);
		verify(ctx).drawCards(2);
	}

	@Test
	void dogaPaidForWithoutSummonsDrawsNothing() {
		CardData doga = makeForward("Doga", "Water", 5, 8000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.cardsDiscardedToCastList(doga)).thenReturn(List.of(makeForward("Snow", "Ice", 3, 7000)));

		ActionResolver.parse(DOGA_13_120H_DRAW, doga).accept(ctx);
		verify(ctx, never()).drawCards(anyInt());
	}

	// Scholar 12-093C: "When Scholar enters the field, choose up to 2 active Forwards you control.
	// Dull them. Then, draw 1 card for each Forward you have dulled due to this ability."
	private static final String SCHOLAR_12_093C_EFFECT = "choose up to 2 active Forwards you control. Dull them. "
			+ "Then, draw 1 card for each Forward you have dulled due to this ability.";

	@Test
	void scholarDrawsOneForEachForwardItDulled() {
		ForwardTarget a = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
		ForwardTarget b = new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = ctxChoosing(List.of(a, b));
		when(ctx.lastChosenTargets()).thenReturn(List.of(a, b));

		ActionResolver.parse(SCHOLAR_12_093C_EFFECT, makeForward("Scholar", "Water", 2, 5000)).accept(ctx);
		verify(ctx).drawCards(2);
		assertEquals("ChooseCharacter / Dull + DrawPerChosenDulled",
				ActionResolver.fullDescription(SCHOLAR_12_093C_EFFECT, null));
	}

	@Test
	void scholarDullingNothingDrawsNothing() {
		GameContext ctx = ctxChoosing(List.of());
		when(ctx.lastChosenTargets()).thenReturn(List.of());

		ActionResolver.parse(SCHOLAR_12_093C_EFFECT, makeForward("Scholar", "Water", 2, 5000)).accept(ctx);
		verify(ctx, never()).drawCards(anyInt());
	}

	@Test
	void aDrawScaledForEachSomethingIsNeverReadAsAFlatDraw() {
		// The fail-closed half: a "for each" the dedicated readers do not know stays unclaimed.
		assertNull(ActionResolverHand.tryParseDrawCards("Draw 1 card for each Forward you control."));
		assertNotNull(ActionResolverHand.tryParseDrawCards("Draw 2 cards, then discard 1 card."));
	}

	@Test
	void quinaUpgradesWhenTheCostRemovedACategoryIxCard() {
		String text = "Choose 1 Forward opponent controls. It loses 2000 power until the end of the turn. If a "
				+ "Category IX card is removed by this ability's cost, it loses 5000 power until the end of the "
				+ "turn and draw 1 card instead.";
		ForwardTarget theirs = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);

		GameContext ix = ctxChoosing(List.of(theirs));
		when(ix.cardsRemovedByThisAbilitysCost()).thenReturn(List.of(makeCategoryForward("Vivi", "Fire", "IX")));
		ActionResolver.parse(text, null).accept(ix);
		verify(ix).reduceTarget(theirs, 5000, EnumSet.noneOf(CardData.Trait.class));
		verify(ix).drawCards(1);

		GameContext other = ctxChoosing(List.of(theirs));
		when(other.cardsRemovedByThisAbilitysCost()).thenReturn(List.of(makeCategoryForward("Cloud", "Wind", "VII")));
		ActionResolver.parse(text, null).accept(other);
		verify(other).reduceTarget(theirs, 2000, EnumSet.noneOf(CardData.Trait.class));
		verify(other, never()).drawCards(anyInt());
	}

	// "choose …. You may put 1 <what> into the Break Zone | return 1 <what> to its owner's hand. If you
	// do so, <action on the chosen card>." Unread, Lulu and Delita chose and did nothing; Vaan's
	// payoff ran alone, unpaid, against a card named "the Forward". Driven from P2, whose price the
	// AI pays with its cheapest eligible card.

	@Test
	void luluPaysWithAnotherBackupToDealTheDamage() {
		String lulu = "choose 1 Forward. You may put 1 Backup other than Lulu you control into the Break Zone. "
				+ "If you do so, deal it 7000 damage.";
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(victim, true);
		mw.placeCardInForwardZone(victim);
		CardData self  = makePlainBackup("Lulu", "Ice", 2);
		CardData spare = makePlainBackup("Spare", "Ice", 2);
		for (CardData b : List.of(self, spare)) {
			mw.gameState.getIdentity().put(b, false);
			mw.placeP2CardInFirstBackupSlot(b);
		}

		ActionResolver.parse(lulu, self).accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP2BreakZone().contains(spare), "paid with the other Backup");
		assertFalse(mw.gameState.getP2BreakZone().contains(self), "never with Lulu");
		assertTrue(mw.gameState.getP1BreakZone().contains(victim), "and the 7000 is dealt");
	}

	@Test
	void luluWithNoOtherBackupPaysNothingAndDealsNothing() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(victim, true);
		mw.placeCardInForwardZone(victim);
		CardData self = makePlainBackup("Lulu", "Ice", 2);
		mw.gameState.getIdentity().put(self, false);
		mw.placeP2CardInFirstBackupSlot(self);

		ActionResolver.parse("choose 1 Forward. You may put 1 Backup other than Lulu you control into the Break "
				+ "Zone. If you do so, deal it 7000 damage.", self).accept(mw.buildGameContext(false));

		assertTrue(mw.p1ForwardCards.contains(victim));
		assertEquals(0, (int) mw.p1ForwardDamage.get(0));
	}

	@Test
	void delitaPaysWithAForwardOfTheChosenForwardsCost() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Fire", 3, 9000);
		mw.gameState.getIdentity().put(victim, true);
		mw.placeCardInForwardZone(victim);
		CardData delita = makeForward("Delita", "Lightning", 3, 7000);
		CardData dearer = makeForward("Dearer", "Lightning", 4, 7000);
		CardData same   = makeForward("Same", "Lightning", 3, 7000);
		for (CardData f : List.of(delita, dearer, same)) placeP2Forward(mw, f);

		ActionResolver.parse("choose 1 Forward opponent controls. You may put 1 of your Forwards of the same cost "
				+ "other than Delita into the Break Zone. If you do so, break the chosen Forward.", delita)
				.accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP2BreakZone().contains(same), "the cost-3 Forward pays");
		assertFalse(mw.gameState.getP2BreakZone().contains(dearer), "not the cost-4 one");
		assertFalse(mw.gameState.getP2BreakZone().contains(delita), "and never Delita herself");
		assertTrue(mw.gameState.getP1BreakZone().contains(victim), "and the chosen Forward is broken");
	}

	@Test
	void vaanReturnsACheapBackupToActivateTheChosenForward() {
		MainWindow mw = new MainWindow();
		CardData vaan = makeForward("Vaan", "Wind", 3, 7000);
		placeP2Forward(mw, vaan);
		mw.p2ForwardStates.set(0, CardState.DULL);
		CardData cheap = makePlainBackup("Cheap", "Wind", 2);
		mw.gameState.getIdentity().put(cheap, false);
		mw.placeP2CardInFirstBackupSlot(cheap);

		ActionResolver.parse("choose 1 Forward you control. You may return 1 Backup of cost 2 or less you control "
				+ "to its owner's hand. If you do so, activate the Forward.", vaan).accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP2Hand().contains(cheap), "the Backup goes back to hand");
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "and the Forward is activated");
	}

	// A later sentence about the chosen card goes back through the choose chain on the same card
	// (secondaryOnChosen). On its own it had nothing to read "it" as: unread, or read as the card
	// that printed the ability.

	@Test
	void valigarmandaDoesAllThreeThingsToTheOneForwardItChose() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Fire", 5, 20000);
		placeP1Forward(mw, victim);

		ActionResolver.parse("Choose 1 Forward. Dull it and Freeze it. It loses 9000 power until the end of the "
				+ "turn. Deal it 9000 damage.", makeSummon("Valigarmanda", "Water", 7, ""))
				.accept(mw.buildGameContext(false));

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertTrue(mw.p1ForwardFrozen.get(0), "frozen");
		assertEquals(9000, (int) mw.p1ForwardPowerReduction.get(0), "loses 9000");
		assertEquals(9000, (int) mw.p1ForwardDamage.get(0), "and is dealt 9000");
	}

	@Test
	void midsGrantProtectsTheChosenForwardFromAbilitiesOnly() {
		MainWindow mw = new MainWindow();
		CardData mid  = makeForward("Mid", "Water", 3, 6000);
		CardData ally = makeForward("Ally", "Water", 3, 7000);
		placeP2Forward(mw, mid);
		placeP2Forward(mw, ally);

		ActionResolver.parse("choose 1 Forward other than Mid you control. Until the end of the turn, it gains "
				+ "+1000 power and \"This Forward cannot be chosen by your opponent's abilities.\"", mid)
				.accept(mw.buildGameContext(false));

		assertEquals(1000, (int) mw.p2ForwardPowerBoost.get(1), "the chosen Forward gets the power");
		assertTrue(mw.cannotBeChosenByAbilities.contains(ally), "and the grant");
		assertFalse(mw.cannotBeChosenBySummons.contains(ally), "which says abilities, not Summons");
		assertFalse(mw.cannotBeChosenByAbilities.contains(mid), "Mid is not the one protected");
	}

	@Test
	void antlionsForwardGetsThePowerAndCannotBeBroken() {
		MainWindow mw = new MainWindow();
		CardData ally = makeForward("Ally", "Earth", 3, 7000);
		placeP2Forward(mw, ally);

		ActionResolver.parse("Choose 1 Forward you control. Dull it. Until the end of the turn, it gains +2000 "
				+ "power and \"This Forward cannot be broken.\"", makeForward("Antlion", "Earth", 2, 5000))
				.accept(mw.buildGameContext(false));

		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0));
		assertEquals(2000, (int) mw.p2ForwardPowerBoost.get(0));
		assertTrue(mw.p2ForwardTempTraits.get(0).contains(CardData.Trait.CANNOT_BE_BROKEN), "cannot be broken");
	}

	// 14-029R Shivalry grants "When a Forward opponent controls is put from the field into the Break
	// Zone on the same turn that the chosen Forward has dealt it damage, your opponent discards 1 card
	// from their hand." — the damaged-card Break Zone trigger, with the grantee as the damager.
	@Test
	void shivalrysGrantDiscardsWhenAForwardTheChosenOneDamagedIsBroken() {
		MainWindow mw = new MainWindow();
		CardData grantee = makeForward("Grantee", "Fire", 3, 7000);
		placeP1Forward(mw, grantee);
		CardData victim = makeForward("Victim", "Ice", 3, 7000);
		CardData bystander = makeForward("Bystander", "Ice", 3, 7000);
		placeP2Forward(mw, victim);
		placeP2Forward(mw, bystander);
		mw.gameState.getP2Hand().add(makeForward("Held", "Ice", 2, 5000));
		mw.gameState.getP2Hand().add(makeForward("Held too", "Ice", 2, 5000));

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse("Choose 1 Forward. Until the end of the turn, it gains +3000 power and \"When a "
				+ "Forward opponent controls is put from the field into the Break Zone on the same turn that the "
				+ "chosen Forward has dealt it damage, your opponent discards 1 card from their hand.\"",
				makeSummon("Shivalry", "Fire", 4, "")).accept(ctx);
		assertEquals(3000, (int) mw.p1ForwardPowerBoost.get(0));

		ctx.breakTarget(new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD));
		assertEquals(2, mw.gameState.getP2Hand().size(), "a Forward it did not damage: no discard");

		mw.recordDamagedBy(victim, grantee);
		ctx.breakTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD));
		assertEquals(1, mw.gameState.getP2Hand().size(), "one it damaged: the opponent discards 1");
	}

	// The last eleven runtime gaps, and the fail-opens a choose inside a quotation had been causing.

	@Test
	void angealsBoostOutlastsTheTurn() {
		MainWindow mw = new MainWindow();
		CardData ally = makeForward("Ally", "Earth", 3, 7000);
		placeP2Forward(mw, ally);

		ActionResolver.parse("choose 1 Forward. It gains +3000 power. (This effect does not end at the end of the "
				+ "turn.)", makeForward("Angeal", "Earth", 3, 7000)).accept(mw.buildGameContext(false));

		assertEquals(3000, (int) mw.permanentPowerBoost.getOrDefault(ally, 0));
		assertEquals(0, (int) mw.p2ForwardPowerBoost.get(0), "not the until-end-of-turn boost");
	}

	@Test
	void necronsReminderIsNotRunAsASecondEffect() {
		ForwardTarget mine = fwd(true, 0);
		GameContext ctx = ctxChoosing(List.of(mine));
		ActionResolver.parse("choose 1 Character other than Necron you control. Its Element becomes Dark. (This "
				+ "effect does not end at the end of the turn.)", makeForward("Necron", "Dark", 6, 9000)).accept(ctx);
		verify(ctx).setTargetElement(mine, "Dark");
		verify(ctx, never()).logEntry(contains("not yet implemented"));
	}

	@Test
	void rydiaShieldsHerselfAndTheChosenForwardUntilHerNextTurn() {
		MainWindow mw = new MainWindow();
		CardData rydia = makeForward("Rydia", "Earth", 5, 5000);
		CardData cecil = makeCategoryForward("Cecil", "Dark", "IV");
		placeP2Forward(mw, rydia);
		placeP2Forward(mw, cecil);

		ActionResolver.parse("Choose 1 Category IV Forward you control. Rydia and it gain \"This Forward cannot be "
				+ "chosen by your opponent's Summons or abilities.\" until the end of your opponent's turn.", rydia)
				.accept(mw.buildGameContext(false));

		for (CardData c : List.of(rydia, cecil)) {
			assertTrue(mw.cannotBeChosenBySummonsUntilNextTurn.contains(c), c.name() + " vs Summons");
			assertTrue(mw.cannotBeChosenByAbilitiesUntilNextTurn.contains(c), c.name() + " vs abilities");
		}
	}

	@Test
	void chaosSearchesForTheNameOfTheCardItRemoved() {
		MainWindow mw = new MainWindow();
		CardData onField = makeForward("Twin", "Wind", 3, 7000);
		placeP2Forward(mw, onField);
		CardData inDeck = makeForward("Twin", "Wind", 3, 7000);
		mw.gameState.getP2MainDeck().add(makeForward("Other", "Wind", 3, 7000));
		mw.gameState.getP2MainDeck().add(inDeck);

		ActionResolver.parse("Choose 1 Character you control. Remove it from the game. Search for 1 Character with "
				+ "the same name and add it to your hand.", makeSummon("Chaos, Walker of the Wheel", "Wind", 1, ""))
				.accept(mw.buildGameContext(false));

		assertFalse(mw.p2ForwardCards.contains(onField), "removed");
		assertTrue(mw.gameState.getP2Hand().contains(inDeck), "and the other Twin is found");
	}

	@Test
	void edgarsForwardUsesItsNextSpecialWithoutTheSameNamedDiscard() {
		MainWindow mw = new MainWindow();
		CardData sabin = makeForwardWithText("Sabin", "Earth", 4, 8000, "[[s]]Blitz[[/]] 《S》: Draw 1 card.");
		placeP2Forward(mw, sabin);
		ActionAbility blitz = sabin.actionAbilities().get(0);
		assertTrue(blitz.isSpecial());
		assertFalse(mw.canActivateAbility(blitz, false, CardState.ACTIVE, 0, sabin, false),
				"no same-named card in hand: the 《S》 cannot be paid");

		ActionResolver.parse("Choose 1 Forward you control. The next time you use its special ability this turn, you "
				+ "can do so without paying 《S》.", makeForward("Edgar", "Wind", 3, 7000))
				.accept(mw.buildGameContext(false));
		assertTrue(mw.canActivateAbility(blitz, false, CardState.ACTIVE, 0, sabin, false), "waived");

		CardData copy = makeForward("Sabin", "Earth", 4, 8000);
		mw.gameState.getP2Hand().add(copy);
		mw.autoAbilityTriggers.showActionAbilityPaymentDialog(blitz, sabin, () -> {}, false);
		assertTrue(mw.gameState.getP2Hand().contains(copy), "the same-named copy is not discarded");
		assertFalse(mw.specialSCostWaivedThisTurn.contains(sabin), "and the waiver is spent");
	}

	@Test
	void minwusCardIsCastableOnlyWithAnEmptyHand() {
		MainWindow mw = new MainWindow();
		CardData summon = makeSummon("Cure", "Light", 2, "Draw 1 card.");
		mw.gameState.getP1BreakZone().add(summon);
		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE)));

		ActionResolver.parse("Choose 1 card in your Break Zone. During this turn, you can cast it at any time you "
				+ "could normally cast it as long as you have no cards in hand.", makeForward("Minwu", "Light", 3, 7000))
				.accept(ctx);

		assertTrue(mw.bzPlayableP1.get(summon).requiresEmptyHand());
		mw.gameState.getP1Hand().add(makeForward("Held", "Fire", 2, 5000));
		assertFalse(mw.borrowedHandConditionMet(summon, true), "a card in hand: not castable");
		mw.gameState.getP1Hand().clear();
		assertTrue(mw.borrowedHandConditionMet(summon, true), "an empty hand: castable");
	}

	@Test
	void ignisDealsTheTotalPowerOfTheForwardsItDulled() {
		ForwardTarget a = fwd(false, 0), b = fwd(false, 1), victim = fwd(true, 0);
		GameContext ctx = resolvingPayoffsAtOnce(mock(GameContext.class));
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(eq(2), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(), anyInt(), any(),
				anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(), any(), any(), anyBoolean(),
				any(), anyBoolean())).thenReturn(List.of(a, b));
		when(ctx.selectCharacters(eq(1), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(), anyInt(), any(),
				anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(), any(), any(), anyBoolean(),
				any(), anyBoolean())).thenReturn(List.of(victim));
		when(ctx.lastChosenTargets()).thenReturn(List.of(victim));
		when(ctx.effectiveTargetPower(a)).thenReturn(7000);
		when(ctx.effectiveTargetPower(b)).thenReturn(5000);

		ActionResolver.parse("dull 2 active Forwards you control. When you do so, choose 1 Forward. Deal it damage "
				+ "equal to the total power of the Forwards you dulled due to this ability.",
				makeForward("Ignis", "Fire", 3, 7000)).accept(ctx);

		verify(ctx).dullTarget(a);
		verify(ctx).dullTarget(b);
		verify(ctx).damageTarget(victim, 12000);
	}

	@Test
	void farisCountsHerCheapForwardsAndSetzerCountsHisBreakZoneBeforeEmptyingIt() {
		ForwardTarget victim = fwd(true, 0);
		GameContext faris = ctxChoosing(List.of(victim));
		when(faris.countSelfFieldCards(true, false, false, null, null, null, null, 2)).thenReturn(1);
		when(faris.countSelfFieldCards(true, false, false, null, null, null, null, 3)).thenReturn(1);
		ActionResolver.parse("Choose any number of Forwards. Deal them a total amount of damage equal to 5000 "
				+ "multiplied by each Forward of cost 3 or less you control, split as you wish among the chosen "
				+ "Forwards (damage must be in increments of 1000).", makeForward("Faris", "Fire", 3, 7000)).accept(faris);
		verify(faris).damageTarget(victim, 10000);

		GameContext setzer = ctxChoosing(List.of(victim));
		when(setzer.countSelfBreakZoneCards(null, null)).thenReturn(4);
		ActionResolver.parse("Choose any number of Forwards. Deal them a total amount of damage equal to 1000 "
				+ "multiplied by each card in your Break Zone, split as you wish among the chosen Forwards (damage "
				+ "must be in increments of 1000). Remove all the cards in your Break Zone from the game.",
				makeForward("Setzer", "Wind", 3, 7000)).accept(setzer);
		InOrder order = inOrder(setzer);
		order.verify(setzer).damageTarget(victim, 4000);
		order.verify(setzer).removeCardsFromBreakZoneFromGame(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(), any(), any());
	}

	// A choose printed inside a quotation is the granted ability's, not this one's. ChooseCharacter
	// found it with find() and ran it on the spot: Vincent broke a Character when he should have
	// gained "When Vincent attacks, …".
	@Test
	void vincentGainsTheTriggerRatherThanBreakingSomethingNow() {
		CardData vincent = makeForward("Vincent", "Earth", 3, 7000);
		GameContext ctx = ctxChoosing(List.of(fwd(false, 0)));
		ActionResolver.parse("Vincent gains +3000 power, First Strike and \"When Vincent attacks, choose 1 "
				+ "Character. Break it.\" (This effect does not end at the end of the turn.)", vincent).accept(ctx);
		verify(ctx, never()).breakTarget(any());
		verify(ctx).boostSourceForwardPermanently(vincent, 3000, EnumSet.of(CardData.Trait.FIRST_STRIKE));
	}

	@Test
	void yangsGrantedTriggerDealsItsCarriersPower() {
		MainWindow mw = new MainWindow();
		CardData monk = makeForward("Monk", "Earth", 3, 9000);
		placeP2Forward(mw, monk);
		CardData victim = makeForward("Victim", "Fire", 3, 20000);
		placeP1Forward(mw, victim);

		ActionResolver.parse("choose 1 Forward opponent controls. Deal it damage equal to this Forward's power.", monk)
				.accept(mw.buildGameContext(false));

		assertEquals(9000, (int) mw.p1ForwardDamage.get(0));
	}

	// 15-018C Sabin: "Sabin gains "At the beginning of Main Phase 1 during each of your turns, …" until
	// the end of your next turn." Granted on his own turn, it outlasts this turn and the opponent's.
	@Test
	void sabinsGrantLastsUntilTheEndOfHisNextTurn() {
		MainWindow mw = new MainWindow();
		CardData sabin = makeForward("Sabin", "Fire", 5, 9000);
		placeP2Forward(mw, sabin);
		ActionResolver.parse("Sabin gains \"At the beginning of Main Phase 1 during each of your turns, choose 1 "
				+ "Forward opponent controls. Deal it 9000 damage.\" until the end of your next turn.", sabin)
				.accept(mw.buildGameContext(false));
		Predicate<MainWindow> granted = w -> w.effectiveAutoAbilities(sabin).stream()
				.anyMatch(a -> a.trigger().equals("beginning of main phase 1"));

		assertTrue(granted.test(mw), "granted");
		mw.fireEndOfTurnEffects(false);
		assertTrue(granted.test(mw), "survives the end of this turn");
		mw.fireEndOfTurnEffects(true);
		assertTrue(granted.test(mw), "and the opponent's");
		mw.fireEndOfTurnEffects(false);
		assertFalse(granted.test(mw), "and ends with his next turn");
	}

	// Two quoted grants in one sentence, read one per sentence. The cannot-be-broken arm had found the
	// first and dropped everything after it — Carbuncle's second grant and its Backup-CP draw.
	@Test
	void carbuncleGrantsBothProtectionsAndDrawsWhenPaidOnlyByBackups() {
		ForwardTarget mine = fwd(true, 0);
		GameContext ctx = ctxChoosing(List.of(mine));
		when(ctx.castWasPaidByBackupsOnly()).thenReturn(true);
		ActionResolver.parse("Choose 1 Character you control. Dull it. Until the end of the turn, it gains \"This "
				+ "Character cannot be broken.\" and \"This Character cannot be chosen by your opponent's Summons or "
				+ "abilities.\" If the CP paid to cast Carbuncle was only produced by Backups, also draw 1 card.",
				makeSummon("Carbuncle", "Light", 3, "")).accept(ctx);
		verify(ctx).dullTarget(mine);
		verify(ctx).shieldCannotBeBroken(mine);
		verify(ctx).shieldCannotBeChosen(mine, true, true);
		verify(ctx).drawCards(1);
	}

	@Test
	void cloudsForwardCannotBeBrokenOrReturned() {
		ForwardTarget mine = fwd(true, 0);
		GameContext ctx = ctxChoosing(List.of(mine));
		ActionResolver.parse("choose 1 Forward you control. Until the end of the turn, it gains \"This Forward cannot "
				+ "be broken.\" and \"This Forward cannot be returned to its owner's hand by your opponent's Summons or "
				+ "abilities.\"", makeForward("Cloud", "Wind", 5, 9000)).accept(ctx);
		verify(ctx).shieldCannotBeBroken(mine);
		verify(ctx).boostTarget(mine, 0, EnumSet.of(CardData.Trait.CANNOT_BE_RETURNED_TO_HAND_BY_OPP));
	}

	// The divided-damage note sits before its sentence's period. Stripped with the period, 29-103H
	// Setzer's Break Zone removal merged into the damage sentence and went undescribed.
	@Test
	void setzersDescriptionNamesTheBreakZoneRemoval() {
		assertEquals("ChooseCharacter / DivideDamageAmongChosen + RemoveFromBreakZoneFromGame",
				ActionResolver.fullDescription("Choose any number of Forwards. Deal them a total amount of damage "
						+ "equal to 1000 multiplied by each card in your Break Zone, split as you wish among the chosen "
						+ "Forwards (damage must be in increments of 1000). Remove all the cards in your Break Zone from "
						+ "the game.", makeForward("Setzer", "Wind", 3, 7000)));
	}

	// 17-098R Cissnei: "Deal it 1000 damage for each CP required to cast the discarded card." The
	// flat damage branch took "Deal it 1000 damage" and dropped the multiplier.
	@Test
	void cissneiDealsDamagePerCpOfTheDiscardedCardAndTheTurksBonus() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Victim", "Fire", 5, 10000);
		mw.gameState.getIdentity().put(victim, true);
		mw.placeCardInForwardZone(victim);
		CardData turk = makeJobCard("Reno", "Lightning", "Forward", "Member of the Turks");   // cost 3
		mw.gameState.getP2Hand().add(turk);

		ActionResolver.parse("discard 1 card. When you do so, choose 1 Forward. Deal it 1000 damage for each "
				+ "CP required to cast the discarded card. If the discarded card is a Job Member of the Turks, "
				+ "also deal it 5000 damage.", makeForward("Cissnei", "Lightning", 3, 7000))
				.accept(mw.buildGameContext(false));
		resolveStack(mw);

		assertTrue(mw.gameState.getP2BreakZone().contains(turk), "the Turk is discarded");
		assertEquals(3000 + 5000, (int) mw.p1ForwardDamage.get(0), "3 CP x 1000, and 5000 for a Turk");
	}

	// 21-085H Emperor Gestahl. The dedicated branch read both sentences and then also ran the split's
	// copy of the second, which logged the draw as unread. It draws only when all four match.
	@Test
	void gestahlDrawsOnlyWhenTheRemovedCardsShareACardType() {
		String gestahl = "Choose 4 cards in your opponent's Break Zone. Remove them from the game. If these "
				+ "cards are of the same card type, also draw 1 card.";
		for (boolean mixed : new boolean[]{false, true}) {
			MainWindow mw = new MainWindow();
			for (int i = 0; i < 4; i++)
				mw.gameState.getP1BreakZone().add(mixed && i == 3 ? makeSummon("Spell", "Fire", 2, "Draw 1 card.")
						: makeForward("Fwd" + i, "Fire", 2, 5000));
			mw.gameState.getP2MainDeck().add(makeForward("Top", "Ice", 1, 1000));
			int hand = mw.gameState.getP2Hand().size();

			ActionResolver.parse(gestahl, makeForward("Emperor Gestahl", "Dark", 5, 0))
					.accept(mw.buildGameContext(false));

			assertTrue(mw.gameState.getP1BreakZone().isEmpty(), "all four are removed");
			assertEquals(hand + (mixed ? 0 : 1), mw.gameState.getP2Hand().size(),
					mixed ? "a Summon among Forwards is not one card type" : "four Forwards draw");
		}
	}

	// "At the beginning of the next Main Phase 1" is whichever player's comes first. The queue was
	// drained only at P1's, and only by the button-driven route: 17-109R Cú Chulainn EX Burst by
	// the AI during P1's turn put nothing away until a turn later, if ever.

	@Test
	void cuChulainnPutsTheChosenForwardAwayAtTheNextMainPhase1() {
		MainWindow mw = new MainWindow();
		CardData theirs = makeForward("Theirs", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(theirs, true);
		mw.placeCardInForwardZone(theirs);
		for (int i = 0; i < 2; i++) mw.gameState.getP1MainDeck().add(makeForward("Draw" + i, "Fire", 1, 1000));

		ActionResolver.parse("Choose 1 Forward. At the beginning of the next Main Phase 1, put it into the "
				+ "Break Zone.", makeForward("Cú Chulainn", "Earth", 4, 0)).accept(mw.buildGameContext(false));
		assertTrue(mw.p1ForwardCards.contains(theirs), "not yet");

		mw.turnPhases().runP1TurnStart();
		assertTrue(mw.gameState.getP1BreakZone().contains(theirs), "at P1's Main Phase 1, the next one");
	}

	@Test
	void yourNextMainPhase1WaitsForItsOwnersTurn() {
		MainWindow mw = new MainWindow();
		boolean[] fired = { false };
		mw.buildGameContext(false).addPendingMainPhase1Effect(ctx -> fired[0] = true);

		mw.firePendingMainPhase1(true);
		assertFalse(fired[0], "P1's Main Phase 1 is not P2's");
		mw.firePendingMainPhase1(false);
		assertTrue(fired[0]);
	}

	// runP1TurnStart — how every P1 turn after the first begins against the AI or a remote player —
	// went straight to Main Phase 1 without firing its auto abilities.
	@Test
	void p1sMainPhase1AbilitiesFireOnTheTurnStartRoute() {
		MainWindow mw = boardWithScions(9);
		for (int i = 0; i < 2; i++) mw.gameState.getP1MainDeck().add(makeForward("Draw" + i, "Fire", 1, 1000));

		mw.turnPhases().runP1TurnStart();
		assertTrue(mw.gameState.isP1GameOver(), "10 Scions standing at Main Phase 1");
	}

	// The left part must not carry a gate: "If its cost is …, break it" is a condition around the
	// break, and reading it as a plain break drew and broke whatever 24-065H Fenrir discarded.
	@Test
	void aGatedLeftPartIsNotReadAsAPlainAction() {
		assertNull(ActionResolverChoose.targetActionAndEffect("If its cost is equal to the cost of the card "
				+ "discarded, break it and draw 1 card", null, 0));
	}

	// Its control-gated sibling keeps its own reading — the two branches are anchored end to end.
	@Test
	void biggsControlGatedInsteadIsUnaffected() {
		assertEquals("ChooseCharacter / PowerBoostControlGatedInstead",
				ActionResolver.fullDescription(
						"Choose 1 Job AVALANCHE Operative. It gains +1000 power until the end of "
						+ "the turn. If you control Card Name Wedge, it gains +2000 power until "
						+ "the end of the turn instead.", null));
	}

	// A filter the gate cannot read declines the whole ability rather than letting the payoff run
	// unconditioned — the failure this gate exists to prevent.
	@Test
	void theBreakZoneGateDeclinesAFilterItCannotCount() {
		assertNull(ActionResolver.parse(
				"if you have 2 or more cards of the same name as a Chocobo in your Break Zone, "
				+ "your opponent discards 1 card from their hand.", null));
	}

	private static final String KEFKA_19_057L =
			"choose 1 Summon of cost 4 or less in your Break Zone. You may cast it without paying "
			+ "the cost. If you cast it, remove that Summon from the game after use instead of "
			+ "putting it in the Break Zone.";
	private static final String MAN_IN_BLACK_11_093H =
			"choose 1 Lightning Summon of cost 3 or less in your Break Zone. You may cast it "
			+ "without paying the cost. If you do so, remove that Summon from the game after use "
			+ "instead of putting it in the Break Zone.";

	// 19-057L Kefka prints "You may cast it". Unread, that would leave him to the generic
	// when-you-do-so split, which resolves the choose with nothing cast and sends the removal
	// sentence to the remove-a-named-card parser.
	@Test
	void kefkaMayCastTheChosenBreakZoneSummon() {
		GameContext ctx = mock(GameContext.class);

		Consumer<GameContext> fn = ActionResolver.parse(KEFKA_19_057L,
				makeForward("Kefka", "Earth", 5, 9000));
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).chooseSummonInBzByMaxCostFreeCastRfgAfterUse(eq(4), any(), eq(false), isNull(), eq(true));
		// The stray removal the split produces, hunting a card called "that Summon".
		verify(ctx, never()).removeNamedCardFromGame(any());
	}

	// 11-093H Man in Black is the same wording with an Element named up front — the one piece of
	// this family's filter that had no home before. It was resolving as a bare choose.
	@Test
	void manInBlackRestrictsTheBorrowedSummonToItsElement() {
		GameContext ctx = mock(GameContext.class);

		ActionResolver.parse(MAN_IN_BLACK_11_093H,
				makeForward("Man in Black", "Lightning", 5, 9000)).accept(ctx);

		verify(ctx).chooseSummonInBzByMaxCostFreeCastRfgAfterUse(eq(3), any(), eq(false),
				eq("Lightning"), eq(true));
		verify(ctx, never()).removeNamedCardFromGame(any());
	}

	@Test
	void bothPermissiveWordingsReadAsTheBorrowedCastFamily() {
		assertEquals("ChooseSummonInBzMaxCostFreeCastRfg",
				ActionResolver.fullDescription(KEFKA_19_057L, null));
		assertEquals("ChooseSummonInBzMaxCostFreeCastRfg",
				ActionResolver.fullDescription(MAN_IN_BLACK_11_093H, null));
	}

	// The Element filter actually narrows the Break Zone, rather than only reaching the primitive.
	@Test
	void theElementFilterPicksOnlyMatchingSummonsOutOfTheBreakZone() {
		MainWindow mw = new MainWindow();
		CardData lightning = makeSummon("Ramuh", "Lightning", 3, "");
		CardData fire      = makeSummon("Ifrit", "Fire", 3, "");
		for (CardData c : List.of(lightning, fire)) {
			mw.gameState.getIdentity().put(c, true);
			mw.gameState.getP1BreakZone().add(c);
		}

		// P2's seat picks automatically, so the filter is what decides — and P2 reads its own zone,
		// which is why the cards go in on the side the context is not built for.
		mw.gameState.getIdentity().put(lightning, false);
		mw.gameState.getIdentity().put(fire, false);
		mw.gameState.getP1BreakZone().clear();
		mw.gameState.getP2BreakZone().addAll(List.of(fire, lightning));

		mw.buildGameContext(false)
				.chooseSummonInBzByMaxCostFreeCastRfgAfterUse(3, Set.of(), false, "Lightning", false);

		assertSame(lightning, mw.gameState.peekStack().source(), "the Lightning Summon is the only pick");
		assertEquals(List.of(fire), mw.gameState.getP2BreakZone(), "the Fire Summon is filtered out");
	}

	/** 9-103R Iedolas prints the same ability with no exclusion and must keep excluding nothing. */
	@Test
	void theUnrestrictedPrintingStillExcludesNoElement() {
		GameContext ctx = mock(GameContext.class);
		@SuppressWarnings("unchecked")
		ArgumentCaptor<Set<String>> excluded =
				(ArgumentCaptor<Set<String>>) (ArgumentCaptor<?>) ArgumentCaptor.forClass(Set.class);

		ActionResolver.parse(
				"Choose 1 Summon of cost 4 or less in your Break Zone. Cast it without paying the cost. "
				+ "Remove that Summon from the game after use instead of putting it in the Break Zone.",
				makeForward("Iedolas", "Lightning", 3, 0)).accept(ctx);

		verify(ctx).chooseSummonInBzByMaxCostFreeCastRfgAfterUse(eq(4), excluded.capture(), eq(false), isNull(), eq(false));
		assertTrue(excluded.getValue().isEmpty());
	}

	/** It used to read as a Forward choice plus a stray removal, never making anything castable. */
	@Test
	void terraDoesNotFallBackToChoosingAForward() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(TERRA_BZ_EFFECT, makeForward("Terra", "Ice", 5, 0)).accept(ctx);

		verify(ctx, never()).selectCharacters(
				anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx, never()).removeNamedCardFromGame(any());
	}

	// --- Seer (FFTA2) 29-107C -------------------------------------------------------------

	private static final String SEER_EFFECT =
			"Choose 1 Forward opponent controls. Deal it damage equal to Seer (FFTA2)'s power. "
			+ "If you discarded a Summon to pay this ability's cost, deal it double the damage "
			+ "of the power of Seer (FFTA2) instead.";

	private static GameContext seerBoard(int seerPower, boolean discardedSummon) {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));
		when(ctx.powerOf(any())).thenReturn(seerPower);
		when(ctx.lastDiscardedCostCardIsSummon()).thenReturn(discardedSummon);
		return ctx;
	}

	@Test
	void seerDealsItsPowerWhenTheDiscardWasNotASummon() {
		GameContext ctx = seerBoard(7000, false);

		Consumer<GameContext> fn = ActionResolver.parse(SEER_EFFECT, makeForward("Seer (FFTA2)", "Wind", 4, 7000));
		assertNotNull(fn, "Seer should parse");
		fn.accept(ctx);

		verify(ctx).damageTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD), 7000);
	}

	@Test
	void seerDoublesTheDamageWhenTheDiscardWasASummon() {
		GameContext ctx = seerBoard(7000, true);

		ActionResolver.parse(SEER_EFFECT, makeForward("Seer (FFTA2)", "Wind", 4, 7000)).accept(ctx);

		verify(ctx).damageTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD), 14000);
	}

	/**
	 * The figure is Seer's power on the field, not its printed power — a boosted Seer hits harder,
	 * and both halves of the sentence scale with it.
	 */
	@Test
	void seerReadsItsCurrentPowerRatherThanItsPrintedOne() {
		GameContext ctx = seerBoard(9000, true);

		ActionResolver.parse(SEER_EFFECT, makeForward("Seer (FFTA2)", "Wind", 4, 7000)).accept(ctx);

		verify(ctx).damageTarget(any(), eq(18000));
	}
}
