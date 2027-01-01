package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Arrays;
import java.util.Deque;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import scraper.DeckDatabase.DeckCardDetail;

import shufflingway.dialog.StackOrderingDialog;
import shufflingway.dialog.NameSelectionDialogs;
import shufflingway.net.ChoiceKind;
import shufflingway.net.GameAction;

import org.mockito.InOrder;

/** Card behavior tests, one of CardBehaviorNNTest's numbered parts: {@link CardBehaviorSupport} says how they are laid out. */
public class CardBehavior12Test extends CardBehaviorSupport {

	// =========================================================================================
	// "Deals damage to a Forward" abilities in a party battle: each member that dealt damage acts
	// on the blocker, and the blocker on each member it dealt damage to.
	// =========================================================================================


	private static CardData brute(String name, int power) {
		return dealt(name, "Wind", "Forward", 3, power, null, null, "");
	}

	/** {@code party} on {@code partyIsP1}'s side is blocked by {@code blocker}, which answers {@code spread}. */
	private static MainWindow partyBattle(boolean partyIsP1, List<CardData> party, CardData blocker,
			Map<Integer, Integer> spread, Consumer<MainWindow> setUp) {
		MainWindow mw = new MainWindow();
		for (CardData c : party) if (partyIsP1) placeP1Forward(mw, c); else placeP2Forward(mw, c);
		if (partyIsP1) placeP2Forward(mw, blocker); else placeP1Forward(mw, blocker);
		setUp.accept(mw);
		mw.resolvePartyBlockDamage(partyIsP1, party, blocker, (live, power, onSpread) -> onSpread.accept(spread), s -> {});
		return mw;
	}

	@Test
	void aPartyMembersBreaktouchBreaksABlockerThePartyCouldNot() {
		for (boolean partyIsP1 : new boolean[] { true, false }) {
			CardData wall = brute("Wall", 10000);
			MainWindow mw = partyBattle(partyIsP1, List.of(brute("Ally", 2000), luso()), wall, Map.of(0, 1000), m -> {});
			assertTrue((partyIsP1 ? mw.gameState.getP2BreakZone() : mw.gameState.getP1BreakZone()).contains(wall));
		}
	}

	@Test
	void aPartyMembersBreaktouchStillAnswersWhenTheBlockerBreaksIt() {
		CardData wall = brute("Wall", 10000), luso = luso();
		MainWindow mw = partyBattle(true, List.of(brute("Ally", 2000), luso), wall, Map.of(1, 10000), m -> {});
		assertTrue(mw.gameState.getP1BreakZone().contains(luso));
		assertTrue(mw.gameState.getP2BreakZone().contains(wall));
	}

	@Test
	void aBlockersBreaktouchBreaksEveryMemberItDamages() {
		for (boolean partyIsP1 : new boolean[] { true, false }) {
			CardData a = brute("A", 9000), b = brute("B", 9000), c = brute("C", 9000);
			MainWindow mw = partyBattle(partyIsP1, List.of(a, b, c), luso(), Map.of(0, 1000, 2, 2000), m -> {});
			assertEquals(List.of(b), partyIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards, "only the one dealt nothing stays");
		}
	}

	@Test
	void aFirstStrikeBlockersBreaktouchWaitsForThePartyToStrikeBack() {
		CardData a = brute("A", 6000), b = brute("B", 6000);
		CardData luso = luso();
		MainWindow mw = partyBattle(true, List.of(a, b), luso, Map.of(0, 3000),
				m -> m.p2ForwardTempTraits.get(0).add(CardData.Trait.FIRST_STRIKE));
		assertTrue(mw.gameLogText().contains("Party deals 12000 damage to Luso"), mw.gameLogText());
		assertTrue(mw.gameState.getP2BreakZone().contains(luso));
		assertEquals(List.of(b), mw.p1ForwardCards);
	}

	@Test
	void theGrantsThatBreakOnBattleDamageReachAPartyBattle() {
		CardData ally = brute("Ally", 2000), other = brute("Other", 2000), wall = brute("Wall", 10000);
		MainWindow touched = partyBattle(true, List.of(ally, other), wall, Map.of(0, 1000),
				m -> m.breaktouchBattleSet.add(other));
		assertTrue(touched.gameState.getP2BreakZone().contains(wall), "15-089C Sky Soldier");
		CardData a2 = brute("Ally", 2000), o2 = brute("Other", 2000), w2 = brute("Wall", 10000);
		MainWindow brittle = partyBattle(true, List.of(a2, o2), w2, Map.of(0, 1000), m -> {
			m.breakWhenDealtDamageSet.add(w2);
			m.breakWhenDealtDamageSet.add(a2);
			m.breakWhenDealtDamageSet.add(o2);
		});
		assertTrue(brittle.gameState.getP2BreakZone().contains(w2), "22-020R Vallaide");
		assertEquals(List.of(o2), brittle.p1ForwardCards, "dealt nothing, so it stays");
	}

	@Test
	void roguesPartyDullsAndFreezesTheBlocker() {
		CardData rogue = dealt("Rogue", "Wind", "Forward", 2, 3000, null, null,
				"When Rogue deals damage to a Forward, dull it and Freeze it.");
		MainWindow mw = partyBattle(true, List.of(brute("Ally", 2000), rogue), brute("Wall", 10000), Map.of(0, 1000), m -> {});
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0));
		assertTrue(mw.p2ForwardFrozen.get(0));
	}

	@Test
	void guloolJaJaEchoesHisOwnPartOfThePartysDamage() {
		CardData gulool = dealt("Gulool Ja Ja", "Wind", "Forward", 5, 4000, null, null, "When Gulool Ja Ja deals damage to a "
				+ "Forward, choose 1 Forward opponent controls other than that Forward. Deal it the same amount of damage. "
				+ "This effect will trigger only once per turn.");
		CardData bystander = brute("Bystander", 9000);
		MainWindow mw = partyBattle(false, List.of(brute("Ally", 2000), gulool), brute("Wall", 10000), Map.of(0, 1000),
				m -> placeP1Forward(m, bystander));
		assertEquals(4000, mw.p1ForwardDamage.get(mw.p1ForwardCards.indexOf(bystander)));
	}

	@Test
	void aPartyMemberWhoseDamageBecomesZeroAddsNothingToTheBlow() {
		CardData luso = luso(), wall = brute("Wall", 10000);
		MainWindow mw = partyBattle(true, List.of(brute("Ally", 2000), luso), wall, Map.of(0, 1000),
				m -> m.allOutgoingDmgZeroThisTurnSet.add(luso));
		assertEquals(List.of(wall), mw.p2ForwardCards, "Luso dealt it nothing");
		assertEquals(2000, mw.p2ForwardDamage.get(0));
	}

	@Test
	void aPartyMembersOwnIncreaseCountsInTheBlow() {
		CardData gladiolus = dealt("Gladiolus", "Wind", "Forward", 4, 3000, null, null, GLADIOLUS_TEXT);
		MainWindow mw = partyBattle(true, List.of(brute("Ally", 2000), gladiolus), brute("Wall", 10000), Map.of(0, 1000), m -> {});
		assertEquals(7000, mw.p2ForwardDamage.get(0));
	}

	// =========================================================================================
	// Opus 17 sweep. (Board behaviour.) Conditions, prices and counts the resolver dropped (17-029L
	// Xezat, 17-041C Yotsuyu, 17-122C Miranda, 17-130L The Emperor), a draw that waits for the end of
	// the turn (17-037C Harley), a second clause of a reveal (17-059C Hope), abilities lost in parsing
	// (17-113L Glaciela Wezette, 17-066C Cardian, 11-011R Dadaluma), counters that take the last of a
	// Forward's power (17-045R Gargas), and what the CPU names, selects and chooses (17-133S
	// Scarmiglione, 17-079L Shadow Lord, 17-138S Rosa, 17-002L Edgar).
	// =========================================================================================

	@Test
	void xezatLooksAtAHandOfThreeOrMoreOnly() {
		String effect = "if your opponent has 3 or more cards in their hand, your opponent reveals their hand. Select 1 card in "
				+ "their hand other than a Backup. Your opponent discards this card.";
		for (int hand : new int[] {2, 3}) {
			MainWindow mw = new MainWindow();
			for (int i = 0; i < hand; i++) mw.gameState.getP1Hand().add(makeForward("Card " + i, "Fire", 1, 1000));
			p2Enters(mw, dealt("Xezat", "Ice", "Forward", 4, 8000, null, null, "When Xezat enters the field, " + effect));
			assertEquals(2, mw.gameState.getP1Hand().size(), "from a hand of " + hand);
		}
	}

	@Test
	void harleysDrawWaitsForTheEndOfTheTurn() {
		MainWindow mw = p2MainPhase();
		CardData harley = dealt("Harley", "Ice", "Backup", 1, 0, null, "MOBIUS", "《Dull》, put Harley into the Break Zone: Each player "
				+ "discards 1 card. At the end of the turn, each player draws 1 card. You can only use this ability during your turn.");
		placeBackup(mw, harley, false);
		java.util.Arrays.fill(mw.p2BackupStates, CardState.ACTIVE);
		mw.gameState.getP1Hand().clear();
		mw.gameState.getP2Hand().clear();
		CardData spare = makeForward("Spare", "Fire", 1, 1000), top = makeForward("Top", "Fire", 1, 1000);
		CardData p1Top = makeForward("P1 Top", "Fire", 1, 1000);
		mw.gameState.getIdentity().put(spare, false);
		mw.gameState.getIdentity().put(p1Top, true);
		mw.gameState.getP2Hand().add(spare);
		mw.gameState.getP1MainDeck().addFirst(p1Top);
		stackP2Deck(mw, top, makeForward("Under", "Fire", 1, 1000));
		assertTrue(p2Uses(mw, harley));
		resolveStack(mw);
		assertTrue(mw.gameState.getP2Hand().isEmpty(), "discarded, and nothing drawn yet");
		assertTrue(mw.gameState.getP1Hand().isEmpty());
		mw.fireEndOfTurnEffects(false);
		assertEquals(List.of(top), mw.gameState.getP2Hand());
		assertEquals(List.of(p1Top), mw.gameState.getP1Hand());
	}

	private static final String YOTSUYU_17_041C = "choose 1 Forward. If your opponent doesn't discard 1 card, break it.";

	@Test
	void yotsuyuBreaksOnlyWhenTheDiscardIsDeclined() {
		CardData yotsuyu = dealt("Yotsuyu", "Ice", "Forward", 3, 7000, null, "XIV", "When Yotsuyu enters the field, " + YOTSUYU_17_041C);
		assertEquals("ChooseCharacter / IfOpponentNotDiscard(1: Break)",
				ActionResolver.fullDescription(YOTSUYU_17_041C, yotsuyu));
		MainWindow mw = new MainWindow();
		mw.gameState.getP1Hand().clear();
		placeP1Forward(mw, makeForward("Foe", "Fire", 3, 7000));
		p2Enters(mw, yotsuyu);
		assertTrue(mw.p1ForwardCards.isEmpty(), "nothing to discard");
	}

	@Test
	void theCpuDiscardsToSaveItsOwnForwardAndNoOther() {
		for (boolean own : new boolean[] {true, false})
			for (int hand : new int[] {0, 1}) {
				MainWindow mw = new MainWindow();
				mw.gameState.getP2Hand().clear();
				for (int i = 0; i < hand; i++) mw.gameState.getP2Hand().add(makeForward("Spare", "Fire", 1, 1000));
				if (own) placeP2Forward(mw, makeForward("Mine", "Fire", 3, 7000));
				else     placeP1Forward(mw, makeForward("Theirs", "Fire", 3, 7000));
				boolean[] applied = {false};
				effectOf(mw, true, g -> g.opponentMayDiscardToPreventAction(1, "Yotsuyu",
						List.of(new ForwardTarget(!own, 0, ForwardTarget.CardZone.FORWARD)), () -> applied[0] = true));
				boolean paid = own && hand == 1;
				assertEquals(!paid, applied[0]);
				assertEquals(paid ? 0 : hand, mw.gameState.getP2Hand().size());
			}
	}

	@Test
	void hopeAlsoActivatesForACategoryXiiiCharacter() {
		for (String category : List.of("XIII", "VII")) {
			MainWindow mw = new MainWindow();
			mw.gameState.getP2Hand().clear();
			CardData top = dealt("Top", "Wind", "Forward", 2, 5000, null, category, "");
			stackP2Deck(mw, top, makeForward("Under", "Fire", 1, 1000));
			CardData hope = dealt("Hope", "Wind", "Backup", 2, 0, null, "XIII", "When Hope enters the field, reveal the top card of "
					+ "your deck. If it is a Character, add it to your hand. If it is a Category XIII Character, also activate Hope.");
			mw.gameState.getIdentity().put(hope, false);
			mw.placeP2CardInFirstBackupSlot(hope);
			resolveStack(mw);
			assertEquals(List.of(top), mw.gameState.getP2Hand());
			assertEquals(1, mw.gameState.getP2MainDeck().size(), "in the hand, and not also back on the deck");
			assertEquals(category.equals("XIII") ? CardState.ACTIVE : CardState.DULL, mw.p2BackupStates[0]);
		}
	}

	@Test
	void mirandasDamageCountsHerControllersHand() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		ForwardTarget foe = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.yourHandSize()).thenReturn(4);
		when(ctx.opponentHandSize()).thenReturn(1);
		String text = "Choose 1 Forward. Deal it 3000 damage for each card in your hand.";
		assertEquals("ChooseCharacter / DamageForEach", ActionResolver.fullDescription(text, null));
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(foe));
		ActionResolver.parse(text, null).accept(ctx);
		verify(ctx).damageTarget(foe, 12000);
	}

	@Test
	void theEmperorIsPaidPerCopyHeRemoves() {
		for (int copies = 0; copies <= 2; copies++) {
			MainWindow mw = new MainWindow();
			mw.gameState.getP2Hand().clear();
			CardData[] deck = new CardData[6];
			for (int i = 0; i < deck.length; i++)
				deck[i] = makeForward(i < copies ? "The Emperor" : "Deck " + i, "Dark", 6, 9000);
			stackP2Deck(mw, deck);
			CardData emperor = dealt("The Emperor", "Dark", "Forward", 6, 9000, null, "II", "When The Emperor enters the field, you may "
					+ "search for up to 2 Card Name The Emperor and remove them from the game. Then, draw 1 card and place 1 Palamecia "
					+ "Counter on The Emperor, for each card you removed due to this ability.");
			p2Enters(mw, emperor);
			assertEquals(copies, mw.gameState.getP2PermanentRfp().size());
			assertEquals(copies, mw.gameState.getP2Hand().size());
			assertEquals(copies, mw.gameState.getCounters(emperor, "Palamecia"));
		}
	}

	@Test
	void glacielasCrystalIsNotSwallowedByWhenPayingFor() {
		MainWindow mw = new MainWindow();
		p2Enters(mw, dealt("Glaciela Wezette", "Water", "Forward", 5, 9000, null, "FFBE", "You can pay with 《C》 instead of 《S》 when "
				+ "paying for the special abilities of Category FFBE Characters you control.[[br]]   When Glaciela Wezette enters the "
				+ "field, gain 《C》."));
		assertEquals(1, mw.gameState.getP2Crystals());
	}

	@Test
	void cardianGainsBraveAlongsideTheQuotedShield() {
		for (int damage : new int[] {4, 5}) {
			MainWindow mw = new MainWindow();
			p2Damage(mw, damage);
			placeP2Forward(mw, dealt("Cardian", "Wind", "Forward", 2, 5000, null, "XI", "Damage 5 -- Cardian gains Brave and \"Cardian "
					+ "cannot become dull by your opponent's Summons or abilities.\""));
			assertEquals(damage == 5, mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE));
			effectOf(mw, true, g -> g.dullP2Forward(0));
			assertEquals(damage == 5 ? CardState.ACTIVE : CardState.DULL, mw.p2ForwardStates.get(0));
		}
	}

	@Test
	void aCounterThatTakesTheLastPowerBreaksEachForwardItIsPlacedOn() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, dealt("Gargas", "Wind", "Forward", 4, 8000, null, null, GARGAS_DEBUFF));
		CardData a = makeForward("A", "Fire", 1, 2000), b = makeForward("B", "Fire", 1, 2000), big = makeForward("Big", "Fire", 5, 9000);
		for (CardData c : List.of(a, b, big)) placeP1Forward(mw, c);
		effectOf(mw, false, g -> g.placeCountersOnAllForwards("Poison", 1, true, false));
		assertEquals(List.of(big), mw.p1ForwardCards);
		effectOf(mw, false, g -> g.placeCounters(big, "Poison", 4));
		assertTrue(mw.p1ForwardCards.isEmpty());
	}

	@Test
	void scarmiglioneNamesAnElementTheOpponentsForwardsHave() {
		MainWindow mw = new MainWindow();
		CardData foe = makeForward("Foe", "Earth", 5, 9000);
		placeP1Forward(mw, foe);
		CardData scar = dealt("Scarmiglione", "Earth", "Forward", 2, 5000, null, "IV", "When Scarmiglione enters the field, name 1 "
				+ "Element. Scarmiglione gains \"If Scarmiglione deals damage to a Forward of the named Element, double the damage "
				+ "instead.\" (This effect does not end at the end of the turn.)");
		p2Enters(mw, scar);
		mw.resolveCombat(scar, false, 0, foe, true, 0);
		assertFalse(mw.p1ForwardCards.contains(foe), "5000 doubled, his own Element notwithstanding");
	}

	@Test
	void aJobNamedAgainstTheOpponentIsTheOneMostOfTheirForwardsHold() {
		CardData monk = dealt("Monk", "Fire", "Forward", 2, 5000, "Monk", null, "");
		List<CardData> forwards = List.of(monk, dealt("K1", "Fire", "Forward", 2, 5000, "Knight", null, ""),
				dealt("K2", "Fire", "Forward", 2, 5000, "Knight", null, ""));
		assertEquals(List.of("Knight"), NameSelectionDialogs.jobsToNameAgainstOpponent(
				List.of("Knight", "Monk", "Sage"), List.of(), List.of(), forwards));
		assertEquals(List.of("Monk"), NameSelectionDialogs.jobsToNameAgainstOpponent(
				List.of("Knight", "Monk", "Sage"), List.of("Knight"), List.of(), forwards), "one the CPU shares still comes last");
		assertEquals(List.of("Sage"), NameSelectionDialogs.jobsToNameAgainstOpponent(
				List.of(), List.of(), List.of("Sage"), List.of()));
	}

	@Test
	void theCpuTakesRosasActionsForItsOwnForwards() {
		MainWindow mw = p2MainPhase();
		CardData rosa = dealt("Rosa", "Light", "Forward", 3, 7000, null, "IV", "《0》: Select 1 of the 2 following actions. If you control a "
				+ "Card Name Cecil, select up to 2 of the 2 following actions instead. You can only use this ability once per turn.[[br]] "
				+ "\"Choose 1 Forward. Activate it.\"[[br]] \"Choose 1 Forward. It gains +1000 power until the end of the turn.\"");
		placeP2Forward(mw, dealt("Cecil", "Light", "Forward", 3, 5000, null, "IV", ""));
		placeP2Forward(mw, rosa);
		mw.p2ForwardStates.set(0, CardState.DULL);
		assertTrue(p2Uses(mw, rosa));
		resolveStack(mw);
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0));
		assertEquals(13000, mw.effectiveP2ForwardPower(0) + mw.effectiveP2ForwardPower(1));
	}

	@Test
	void theCpusEdgarFreesAForwardThatHasASpecialAbility() {
		MainWindow mw = p2MainPhase();
		CardData edgar = dealt("Edgar", "Fire", "Forward", 5, 9000, null, "VI", "《0》: Choose 1 Category VI Forward of cost 3 or more you "
				+ "control. The next time you use its special ability this turn, you can do so without paying 《S》.");
		CardData sabin = dealt("Sabin", "Fire", "Forward", 3, 5000, null, "VI",
				"[[s]]Blitz[[/]] 《S》: Choose 1 Forward. Deal it 5000 damage.");
		placeP2Forward(mw, edgar);
		placeP2Forward(mw, sabin);
		assertTrue(p2Uses(mw, edgar));
		resolveStack(mw);
		assertEquals(Set.of(sabin), mw.specialSCostWaivedThisTurn);
	}

	// =========================================================================================
	// Opus 16 sweep. (Board behaviour.) What a cost may be paid with and who may form a party (16-012R
	// Suzaku and the other Shijin, 21-090R Cloud, 16-075R Shinju, 12-001R Aigis), shields read wider or
	// narrower than printed (16-082H Mont Leonis, 8-089R Ark Angel EV, 16-080H Madam Edel), conditions
	// and bans the resolver dropped (16-081R Mira, 12-084C Vivi, 5-086L Cecil, 16-026L Cloud of
	// Darkness, 16-135S Lulu), keywords of a Monster turned Forward (16-010H Djinn, 4-088C Bangaa
	// Thief), a second trigger of one ability (16-130H Twintania), a Character cast for free (16-126R
	// Leo), and what the CPU pays with and aims (16-138S Wakka, 16-078C Demonolith, 6-075R Titan).
	// =========================================================================================

	private static CardData p2ForwardOf(MainWindow mw, String name, String element, String job) {
		CardData c = jobCard(name, element, "Forward", 1, job);
		placeP2Forward(mw, c);
		return c;
	}

	/** Damage an opposing {@code source}'s ability deals to P2's first Forward, on top of what it has. */
	private static int p2TakesFromAbilityOf(MainWindow mw, CardData source, int amount) {
		int before = mw.p2ForwardDamage.get(0);
		mw.currentAbilitySource     = source;
		mw.currentAbilitySourceIsP1 = true;
		try { mw.buildGameContext(true).damageTarget(p2At(ForwardTarget.CardZone.FORWARD), amount); }
		finally { mw.currentAbilitySource = null; }
		return mw.p2ForwardDamage.get(0) - before;
	}

	@Test
	void aShijinIsPaidForWithAnyElementOnceAnotherIsInTheBreakZone() {
		for (String name : List.of("Suzaku", "Seiryu", "Byakko", "Genbu")) {
			MainWindow mw = p2MainPhase();
			CardData shijin = dealt(name, "Fire", "Forward", 4, 7000, "Shijin", "XI", "If you have a Job Shijin in your Break "
					+ "Zone, the cost required to cast " + name + " can be paid with CP of any Element.");
			assertFalse(mw.isAnyElementCast(shijin, false), name + " with an empty Break Zone");
			buryP2(mw, makeForward("Other", "Fire", 1, 1000));
			assertFalse(mw.isAnyElementCast(shijin, false), name + " with another Job there");
			buryP2(mw, jobCard("Kirin", "Light", "Forward", 1, "Shijin"));
			assertTrue(mw.isAnyElementCast(shijin, false), name);
			assertFalse(mw.isAnyElementCast(makeForward("Bystander", "Ice", 1, 1000), false), "itself only");
		}
	}

	@Test
	void cloudIsPaidForWithAnyElementBesideLannOrReynn() {
		CardData cloud = dealt("Cloud", "Lightning", "Forward", 2, 5000, "Warrior", "WOFF", "If you control a Card Name Lann  or "
				+ "a Card Name Reynn , the cost required to cast Cloud can be paid with CP of any Element.");
		for (String partner : List.of("Lann", "Reynn", "Tama")) {
			MainWindow mw = p2MainPhase();
			assertFalse(mw.isAnyElementCast(cloud, false));
			placeP2Forward(mw, makeForward(partner, "Fire", 1, 1000));
			assertEquals(!partner.equals("Tama"), mw.isAnyElementCast(cloud, false), "beside " + partner);
		}
	}

	@Test
	void aPartyOfAnyElementIsWithTheNamedJobOnly() {
		record Grant(String name, String type, String job) {}
		for (Grant g : List.of(new Grant("Shinju", "Backup", "Morze's Soiree Member"),
				new Grant("Aigis", "Forward", "Warrior of Light"))) {
			MainWindow mw = p2MainPhase();
			CardData granter = dealt(g.name(), "Earth", g.type(), 2, g.type().equals("Backup") ? 0 : 9000, g.job(), null,
					"The Job " + g.job() + " Forwards you control can form a party with Job " + g.job()
							+ " Forwards of any Element.");
			p2ForwardOf(mw, "Fire Member", "Fire", g.job());
			p2ForwardOf(mw, "Ice Member", "Ice", g.job());
			p2ForwardOf(mw, "Ice Outsider", "Ice", "Dancer");
			p2ForwardOf(mw, "Fire Outsider", "Fire", "Dancer");
			assertFalse(mw.canFormValidParty(false, List.of(0, 1)), "without " + g.name());
			if (granter.isBackup()) placeBackup(mw, granter, false);
			else                    placeP2Forward(mw, granter);
			assertTrue(mw.canFormValidParty(false, List.of(0, 1)), g.name() + ": two of the Job");
			assertFalse(mw.canFormValidParty(false, List.of(0, 2)), g.name() + ": one of another Element without it");
			assertFalse(mw.canFormValidParty(false, List.of(0, 1, 2)), g.name() + ": nor as a third");
			assertTrue(mw.canFormValidParty(false, List.of(0, 3)), g.name() + ": one Element needs no leave");
		}
	}

	@Test
	void montLeonisShieldWaitsForASummonOrAnAbility() {
		MainWindow mw = p2MainPhase();
		CardData leonis = dealt("Mont Leonis", "Earth", "Forward", 4, 9000, "Prince/Lord", "FFBE", "《0》: During this turn, the next "
				+ "damage dealt to Mont Leonis by a Summon or an ability, becomes 0 instead. You can only use this ability once "
				+ "per turn.");
		CardData foe = makeForward("Foe", "Fire", 1, 1000);
		placeP2Forward(mw, leonis);
		placeP1Forward(mw, foe);
		assertTrue(p2Uses(mw, leonis, 0));
		mw.resolveCombat(foe, true, 0, leonis, false, 0);
		assertEquals(1000, mw.p2ForwardDamage.get(0), "battle damage passes it");
		CardData backup = makePlainBackup("Backup", "Fire", 1);
		assertEquals(0, p2TakesFromAbilityOf(mw, backup, 3000), "and leaves it for the first ability");
		assertEquals(3000, p2TakesFromAbilityOf(mw, backup, 3000), "but not the second");
	}

	@Test
	void arkAngelEvShieldWaitsForAForward() {
		CardData ev = dealt("Ark Angel EV", "Lightning", "Forward", 4, 8000, "Ark Angel", "XI",
				"《5》: During this turn, the next damage dealt to Ark Angel EV by a Forward becomes 0 instead.");
		CardData foe = makeForward("Foe", "Fire", 1, 1000), backup = makePlainBackup("Backup", "Fire", 1);
		for (boolean battle : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, ev);
			placeP1Forward(mw, foe);
			assertTrue(p2Uses(mw, ev, 0));
			assertEquals(2000, p2TakesFromAbilityOf(mw, backup, 2000), "a Backup's ability passes it");
			if (battle) mw.resolveCombat(foe, true, 0, ev, false, 0);
			else        assertEquals(0, p2TakesFromAbilityOf(mw, foe, 1000), "a Forward's ability");
			assertEquals(2000, mw.p2ForwardDamage.get(0), "the first damage by a Forward");
			assertEquals(1000, p2TakesFromAbilityOf(mw, foe, 1000), "is all it stops");
		}
	}

	@Test
	void madamEdelShieldsEveryCharacterOfTheJob() {
		MainWindow mw = p2MainPhase();
		String job = "Morze's Soiree Member";
		p2ForwardOf(mw, "Member", "Fire", job);
		CardData memberBackup = jobCard("Member Backup", "Fire", "Backup", 1, job);
		placeBackup(mw, memberBackup, false);
		placeBackup(mw, makePlainBackup("Outsider", "Fire", 1), false);
		CardData edel = dealt("Madam Edel", "Earth", "Forward", 4, 8000, "Adventurer", "FFBE", "The Job " + job + " you control gain "
				+ "\"If this Character is dealt damage by your opponent's Summons or abilities, the damage becomes 0 instead.\" and "
				+ "\"This Character cannot be broken by opposing Summons or abilities that don't deal damage.\"");
		placeP2Forward(mw, edel);
		assertEquals(0, p2TakesFromAbilityOf(mw, makePlainBackup("Source", "Fire", 1), 3000));
		effectOf(mw, true, ctx -> {
			ctx.breakTarget(p2At(ForwardTarget.CardZone.BACKUP));
			ctx.breakTarget(new ForwardTarget(false, 1, ForwardTarget.CardZone.BACKUP));
			ctx.breakTarget(p2At(ForwardTarget.CardZone.FORWARD));
		});
		assertSame(memberBackup, mw.p2BackupCards[0]);
		assertNull(mw.p2BackupCards[1], "a Backup of another Job is not covered");
		assertEquals(2, mw.p2ForwardCards.size());
		effectOf(mw, true, ctx -> ctx.breakTarget(new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD)));
		assertFalse(mw.p2ForwardCards.contains(edel), "nor is she herself");
	}

	@Test
	void miraPlaysAMonsterItsDamageAllows() {
		for (int damage : new int[] {1, 2, 3}) {
			MainWindow mw = p2MainPhase();
			p2Damage(mw, damage);
			buryP2(mw, dealt("Two", "Fire", "Monster", 2, 0, null, null, ""), dealt("Three", "Fire", "Monster", 3, 0, null, null, ""),
					dealt("Nine", "Fire", "Monster", 9, 0, null, null, ""));
			p2Enters(mw, dealt("Mira", "Earth", "Forward", 2, 5000, null, null, "When Mira enters the field, choose 1 Monster in "
					+ "your Break Zone. If its cost is equal to or less than the damage you have received, play it onto the field."));
			assertEquals(damage == 1 ? Set.of() : Set.of(damage == 2 ? "Two" : "Three"), namesOf(mw.p2MonsterCards),
					"at " + damage + " damage");
		}
	}

	@Test
	void viviAndCecilBreakNothingDearerThanTheDamageTheyHaveReceived() {
		for (String choice : List.of("1 active Forward", "1 dull Forward opponent controls")) {
			for (int damage : new int[] {2, 3}) {
				MainWindow mw = p2MainPhase();
				p2Damage(mw, damage);
				placeP1Forward(mw, makeForward("Foe", "Fire", 3, 7000));
				if (choice.contains("dull")) mw.p1ForwardStates.set(0, CardState.DULL);
				CardData breaker = dealt("Breaker", "Earth", "Forward", 9, 9000, null, null, "When Breaker enters the field, choose "
						+ choice + ". If its cost is equal to or less than the damage you have received, break it.");
				p2Enters(mw, breaker);
				assertEquals(damage == 3, mw.p1ForwardCards.isEmpty(), choice + " at " + damage + " damage");
			}
		}
	}

	@Test
	void cloudOfDarknessBarsCopiesWhileSheStays() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 9000));
		mw.gameState.addP2Crystals(2);
		CardData cloud = dealt("Cloud of Darkness", "Ice", "Forward", 3, 7000, "Wraith", "III", "When Cloud of Darkness enters the "
				+ "field, you may pay 《C》《C》. When you do so, choose 1 Forward opponent controls. Remove it from the game. As long as "
				+ "Cloud of Darkness is on the field, your opponent cannot play any copies of the removed card.");
		p2Enters(mw, cloud);
		assertTrue(mw.p1ForwardCards.isEmpty());
		assertEquals(Set.of("Foe"), namesOf(mw.gameState.getP1PermanentRfp()));
		CardData copy = makeForward("Foe", "Fire", 5, 9000), other = makeForward("Other", "Fire", 5, 9000);
		assertFalse(mw.castRestrictionMet(copy, true), "cast");
		assertFalse(mw.costs.playRestrictionMet(copy, true), "nor played by an effect");
		assertTrue(mw.castRestrictionMet(other, true), "another name");
		assertTrue(mw.castRestrictionMet(copy, false), "the opponent only");
		effectOf(mw, true, ctx -> ctx.breakTarget(p2At(ForwardTarget.CardZone.FORWARD)));
		assertTrue(mw.p2ForwardCards.isEmpty());
		assertTrue(mw.castRestrictionMet(copy, true), "it lifts when she leaves");
		assertTrue(mw.costs.playRestrictionMet(copy, true));
	}

	@Test
	void luluTakesBackYunaOrASummon() {
		for (CardData wanted : List.of(makeForward("Yuna", "Water", 1, 1000), makeSummon("Valefor", "Wind", 1, ""))) {
			MainWindow mw = p2MainPhase();
			mw.gameState.getP2Hand().clear();
			buryP2(mw, makeForward("Rikku", "Water", 9, 9000), wanted);
			p2Enters(mw, dealt("Lulu", "Wind", "Forward", 3, 5000, "Guardian", "X", "When Lulu enters the field, choose 1 Card Name "
					+ "Yuna or Summon in your Break Zone. You may add it to your hand."));
			assertEquals(List.of(wanted), mw.gameState.getP2Hand());
		}
	}

	@Test
	void aMonsterTurnedForwardHasThePrintedKeyword() {
		record Turned(String name, String keyword, CardData.Trait trait) {}
		for (Turned t : List.of(new Turned("Djinn", "First Strike", CardData.Trait.FIRST_STRIKE),
				new Turned("Bangaa Thief", "Brave", CardData.Trait.BRAVE))) {
			MainWindow mw = p2MainPhase();
			CardData monster = placeP2Monster(mw, dealt(t.name(), "Fire", "Monster", 2, 0, null, null, "《0》: Until the end of the "
					+ "turn, " + t.name() + " also becomes a Forward with 7000 power and " + t.keyword() + "."));
			assertFalse(mw.effectiveMonsterHasTrait(false, 0, t.trait()));
			assertTrue(p2Uses(mw, monster, 0));
			assertTrue(mw.actsAsForward(monster, false));
			assertEquals(7000, mw.p2MonsterForwardPower(0));
			assertTrue(mw.effectiveMonsterHasTrait(false, 0, t.trait()), t.name());
		}
	}

	@Test
	void twintaniaCountsEachTimeItBecomesDull() {
		MainWindow mw = p2MainPhase();
		CardData twintania = dealt("Twintania", "Dark", "Forward", 2, 8000, "Beast", "V", "Twintania enters the field dull.[[br]]   "
				+ "When Twintania enters the field, or active Twintania becomes dull, place 1 Gigaflare Counter on Twintania.");
		p2Enters(mw, twintania);
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0));
		assertEquals(1, mw.gameState.getCounters(twintania, "Gigaflare"), "entering dull is not becoming dull");
		for (int counters : new int[] {1, 2}) {
			effectOf(mw, true, ctx -> ctx.dullTarget(p2At(ForwardTarget.CardZone.FORWARD)));
			resolveStack(mw);
			assertEquals(counters, mw.gameState.getCounters(twintania, "Gigaflare"),
					counters == 1 ? "already dull" : "dulled while active");
			mw.p2ForwardStates.set(0, CardState.ACTIVE);
		}
	}

	private static final String LEO_16_126R = "When Leo enters the field, look at the top 5 cards of your deck. Cast 1 card among "
			+ "them without paying the cost and return the other cards to the bottom of your deck in any order.";

	@Test
	void leoCastsACharacterOntoTheField() {
		for (String type : List.of("Forward", "Backup", "Monster")) {
			MainWindow mw = p2MainPhase();
			CardData dear = dealt("Dear", "Fire", type, 9, type.equals("Forward") ? 9000 : 0, null, null, "");
			CardData barred = dealt("Barred", "Fire", "Forward", 10, 9000, null, null,
					"You must control 4 or more Forwards to cast Barred.");
			CardData deep = makeForward("Deep", "Fire", 1, 1000);
			stackP2Deck(mw, barred, dear, makeForward("A", "Fire", 1, 1000), makeForward("B", "Fire", 1, 1000),
					makeForward("C", "Fire", 1, 1000), deep);
			p2Enters(mw, dealt("Leo", "Water", "Forward", 1, 7000, "King", "FFCC", LEO_16_126R));
			List<CardData> zone = switch (type) {
				case "Backup"  -> Arrays.asList(mw.p2BackupCards);
				case "Monster" -> mw.p2MonsterCards;
				default        -> mw.p2ForwardCards;
			};
			assertTrue(zone.contains(dear), type);
			assertFalse(mw.p2ForwardCards.contains(barred), "its own restriction still holds");
			assertFalse(mw.turn(false).summonCastThisTurn, "no Summon was cast");
			assertTrue(mw.gameState.getStack().isEmpty());
			assertSame(deep, mw.gameState.getP2MainDeck().peekFirst(), "the rest go under");
			assertEquals(5, mw.gameState.getP2MainDeck().size());
		}
	}

	@Test
	void theCpuBuysWakkasSpecialWithHisCounters() {
		MainWindow mw = p2MainPhase();
		mw.gameState.getP2Hand().clear();
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 9000));
		CardData wakka = dealt("Wakka", "Water", "Forward", 2, 5000, "Guardian", "X", "You can remove 3 Reel Counters from Wakka to "
				+ "use Wakka's special ability without paying the cost.[[br]]   [[s]]Aurochs Spirit[[/]] 《S》《Water》: Choose 1 Forward. "
				+ "It loses all abilities until the end of the turn. Break it.");
		placeP2Forward(mw, wakka);
		mw.gameState.placeCounters(wakka, "Reel", 2);
		assertFalse(p2CanUse(mw, wakka, 0));
		mw.gameState.placeCounters(wakka, "Reel", 1);
		assertTrue(p2CanUse(mw, wakka, 0));
		assertTrue(p2Uses(mw, wakka, 0));
		assertEquals(0, mw.gameState.getCounters(wakka, "Reel"));
		assertTrue(mw.p1ForwardCards.isEmpty());
	}

	@Test
	void theCpuStrikesWithItsStrongestForward() {
		String strike = "The former deals damage equal to its power to the latter.";
		String titan  = "The former gains +2000 power until the end of the turn. Then, the former deals damage equal to its power "
				+ "to the latter.";
		// Several goes each: a pick made at random is right half the time.
		for (String followup : List.of(strike, titan, strike, titan, strike, titan, strike, titan, strike, titan, strike, titan)) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Fire", 5, 20000));
			placeP2Forward(mw, makeForward("Weak", "Fire", 1, 1000));
			placeP2Forward(mw, makeForward("Strong", "Fire", 1, 9000));
			placeP2Monster(mw, dealt("Demonolith", "Earth", "Monster", 3, 0, null, null, "When Demonolith enters the field, choose 1 "
					+ "Forward you control and 1 Forward opponent controls. " + followup));
			resolveStack(mw);
			assertEquals(List.of(followup.equals(titan) ? 11000 : 9000), mw.p1ForwardDamage);
			assertEquals(List.of(0, 0), mw.p2ForwardDamage);
		}
	}

	// =========================================================================================
	// Dull rotations. A card that leaves the row, or moves along it, before its rotation finishes.
	// =========================================================================================

	@Test
	void aDullRotationFinishesWhateverHasLeftTheRowMeanwhile() throws Exception {
		for (boolean isP1 : new boolean[] {true, false}) {
			for (int leaving : new int[] {0, 1}) {
				MainWindow mw = new MainWindow();
				for (String name : List.of("First", "Second")) {
					// Only a card with a picture is rotated; this address names none, so nothing is fetched.
					CardData c = MainWindow.buildCardData(new DeckCardDetail("no-such-picture", name, "Fire", 1, 1000, "Forward",
							false, 0, false, "", false, null, null, null));
					if (isP1) placeP1Forward(mw, c); else placeP2Forward(mw, c);
				}
				CountDownLatch done = new CountDownLatch(1);
				SwingUtilities.invokeAndWait(() -> {
					if (isP1) { mw.animateDullForward(1, done::countDown);   mw.breakP1Forward(leaving); }
					else      { mw.animateDullP2Forward(1, done::countDown); mw.breakP2Forward(leaving); }
				});
				assertTrue(done.await(10, TimeUnit.SECONDS),
						(isP1 ? "P1's " : "P2's ") + (leaving == 1 ? "dulled Forward left" : "dulled Forward moved along"));
				assertEquals(1, (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).size());
			}
		}
	}

	// =========================================================================================
	// Opus 15 sweep. (Board behaviour.) Power counted once or not at all (15-005R Guy, 15-039C Mime,
	// 15-057R Maria), the second half of a grant the resolver dropped (15-010R Vargas, 15-056R Filo,
	// 11-049R Chelinka), a loss of Categories (15-108C Dancer), and what the CPU aims and chooses
	// (15-007C Samurai, 15-012H Faris, 15-036H Celes).
	// =========================================================================================

	@Test
	void guyCountsAWarriorForwardByJobOrByName() {
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, dealt("Guy", "Fire", "Forward", 5, 6000, "Warrior/Rebel", "II", "For each Job Warrior Forward or "
				+ "Card Name Warrior Forward other than Guy you control, Guy gains +2000 power."));
		assertEquals(6000, mw.effectiveP2ForwardPower(0), "not himself");
		p2ForwardOf(mw, "Soldier", "Ice", "Warrior");
		assertEquals(8000, mw.effectiveP2ForwardPower(0), "by Job");
		p2ForwardOf(mw, "Warrior", "Ice", "Standard Unit");
		assertEquals(10000, mw.effectiveP2ForwardPower(0), "by name");
		p2ForwardOf(mw, "Outsider", "Ice", "Dancer");
		placeBackup(mw, jobCard("Trainer", "Fire", "Backup", 1, "Warrior"), false);
		assertEquals(10000, mw.effectiveP2ForwardPower(0), "Forwards, and of those only");
	}

	@Test
	void mimeTakesThePowerOfTheForwardThatEntered() {
		for (int power : new int[] {9000, 1000}) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, dealt("Mime", "Ice", "Forward", 2, 5000, "Standard Unit", "V", "When a Forward other than Mime "
					+ "enters your field, Mime's power becomes the same as that Forward's power until the end of the turn."));
			p2Enters(mw, makeForward("Newcomer", "Fire", 1, power));
			assertEquals(Set.of("Mime", "Newcomer"), namesOf(mw.p2ForwardCards));
			assertEquals(power, mw.effectiveP2ForwardPower(0));
		}
	}

	@Test
	void mariaGivesHerPowerOnceForEachRebelForward() {
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, dealt("Maria", "Wind", "Forward", 2, 5000, "Rebel", "II",
				"The Job Rebel Forwards you control gain +1000 power for each Job Rebel Forward you control."));
		assertEquals(6000, mw.effectiveP2ForwardPower(0));
		p2ForwardOf(mw, "Firion", "Fire", "Rebel");
		p2ForwardOf(mw, "Outsider", "Fire", "Dancer");
		placeBackup(mw, jobCard("Hilda", "Fire", "Backup", 1, "Rebel"), false);
		assertEquals(7000, mw.effectiveP2ForwardPower(0));
		assertEquals(9000, mw.effectiveP2ForwardPower(1));
		assertEquals(7000, mw.effectiveP2ForwardPower(2), "no Rebel");
		p2ForwardOf(mw, "Guy", "Fire", "Rebel");
		assertEquals(8000, mw.effectiveP2ForwardPower(0));
	}

	@Test
	void aFieldGrantForEachOfSomethingUncountedIsLeftUnread() {
		assertEquals(List.of(), dealt("Maria", "Wind", "Forward", 2, 5000, "Rebel", "II", "The Job Rebel Forwards you control "
				+ "gain +1000 power for each card in your hand.").fieldPowerGrants());
	}

	@Test
	void vargasReadiesAForwardAndMakesItBlock() {
		for (int power : new int[] {7000, 10000}) {
			MainWindow mw = p2MainPhase();
			CardData foe = makeForward("Foe", "Fire", 5, 20000);
			placeP1Forward(mw, foe);
			mw.p1ForwardStates.set(0, CardState.DULL);
			CardData vargas = dealt("Vargas", "Fire", "Forward", 3, power, "Monk", "VI", "When Vargas attacks, choose up to 1 "
					+ "Forward opponent controls. If Vargas has 10000 power or more, activate it and it gains \"If possible, this "
					+ "Forward must block.\" until the end of the turn.");
			placeP2Forward(mw, vargas);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(vargas, false);
			resolveStack(mw);
			assertEquals(power == 10000 ? CardState.ACTIVE : CardState.DULL, mw.p1ForwardStates.get(0));
			assertEquals(power == 10000, mw.p1MustBlock.contains(foe));
		}
	}

	@Test
	void aForwardGivenBraveAndASecondAttackGetsBoth() {
		String grant = "Until the end of the turn, it gains Brave and \"This Forward can attack twice in the same turn.\"";
		MainWindow mw = p2MainPhase();
		CardData pirate = p2ForwardOf(mw, "Vaan", "Wind", "Sky Pirate");
		p2Enters(mw, dealt("Chelinka", "Wind", "Backup", 3, 0, "Lay Crystal User", "FFCC",
				"When Chelinka enters the field, choose 1 Forward. " + grant));
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE));
		assertEquals(2, mw.grantedMaxAttacks.get(pirate));
		assertEquals("ChooseCharacter / KeywordGrantAndAttackTwice",
				ActionResolver.fullDescription("Choose 1 Job Sky Pirate Forward. " + grant, pirate));
		mw.fireEndOfTurnEffects(false);
		assertNull(mw.grantedMaxAttacks.get(pirate));
	}

	@Test
	void dancerTakesAwayAForwardsCategoriesAndAbilities() {
		MainWindow mw = p2MainPhase();
		CardData foe = dealt("Foe", "Water", "Forward", 1, 5000, null, "X", "Haste[[br]]Foe gains +2000 power.");
		placeP1Forward(mw, foe);
		CardData leader = dealt("Leader", "Water", "Backup", 4, 0, null, "X",
				"The Category X Forwards you control gain +1000 power.");
		placeBackup(mw, leader, true);
		assertEquals(8000, mw.effectiveP1ForwardPower(0));
		CardData dancer = dealt("Dancer", "Water", "Backup", 2, 0, "Standard Unit", "XI", "《Dull》, put Dancer into the Break "
				+ "Zone: Choose 1 Forward opponent controls. Until the end of the turn, it loses all its Categories and all its "
				+ "abilities.");
		placeBackup(mw, dancer, false);
		assertTrue(p2Uses(mw, dancer, 0));
		assertEquals(5000, mw.effectiveP1ForwardPower(0), "neither its own boost nor the Category's");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
		assertEquals(0, mw.buildGameContext(true).countSelfFieldCards(true, false, false, null, null, "X", null));
		assertFalse(mw.meetsCategoryFilter(foe, "X"));
		mw.fireEndOfTurnEffects(false);
		assertTrue(mw.meetsCategoryFilter(foe, "X"));
		assertEquals(8000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void theCpuGivesSamuraisDamageToItsOwnForward() {
		for (int run = 0; run < 6; run++) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Fire", 5, 20000));
			CardData own = makeForward("Own", "Fire", 1, 5000);
			placeP2Forward(mw, own);
			CardData samurai = dealt("Samurai", "Fire", "Backup", 2, 0, "Standard Unit", "V", "《Dull》, put Samurai into the Break "
					+ "Zone: Choose 1 Forward. If it deals damage to a Forward this turn, the damage increases by 1000 instead. You "
					+ "can only use this ability during your turn.");
			placeBackup(mw, samurai, false);
			assertTrue(p2Uses(mw, samurai, 0));
			mw.resolveCombat(own, false, 0, mw.p1ForwardCards.get(0), true, 0);
			assertEquals(List.of(6000), mw.p1ForwardDamage);
		}
	}

	@Test
	void theCpuChoosesForwardsWhosePowerTotalsWhatFarisAsks() {
		String text = "When Faris enters the field, choose up to 2 Forwards in your Break Zone. If the total of their power is "
				+ "3000, play them onto the field.";
		for (int run = 0; run < 6; run++) {
			MainWindow mw = p2MainPhase();
			buryP2(mw, makeForward("Dear", "Fire", 9, 9000), makeForward("One", "Fire", 1, 1000),
					makeForward("Same", "Fire", 1, 1000), makeForward("Two", "Fire", 2, 2000));
			p2Enters(mw, dealt("Faris", "Fire", "Forward", 6, 8000, "Pirate", "V", text));
			assertEquals(3, mw.p2ForwardCards.size());
			assertTrue(namesOf(mw.p2ForwardCards).containsAll(Set.of("Faris", "Two")));
		}
		MainWindow mw = p2MainPhase();
		buryP2(mw, makeForward("Dear", "Fire", 9, 9000), makeForward("One", "Fire", 1, 1000));
		p2Enters(mw, dealt("Faris", "Fire", "Forward", 6, 8000, "Pirate", "V", text));
		assertEquals(Set.of("Faris"), namesOf(mw.p2ForwardCards), "nothing adds up to 3000");
	}

	@Test
	void theCpuFreezesWithCelesOnlyWhenTheOpponentHasSomethingToFreeze() {
		for (boolean opposed : new boolean[] {true, false, true, false}) {
			MainWindow mw = p2MainPhase();
			if (opposed) placeP1Forward(mw, makeForward("Foe", "Fire", 5, 20000));
			CardData celes = dealt("Celes", "Ice", "Forward", 4, 7000, "Rune Knight", "VI", "When 1 or more Category VI Forwards "
					+ "you control form a party and attack, select 1 of the 2 following actions.[[br]]   \"Choose up to 2 "
					+ "Characters. Freeze them.\" \"Choose 1 Category VI Character in your Break Zone. Add it to your hand.\"");
			CardData ally = makeForward("Ally", "Ice", 1, 5000);
			placeP2Forward(mw, celes);
			placeP2Forward(mw, ally);
			if (!opposed) buryP2(mw, dealt("Locke", "Fire", "Forward", 1, 1000, null, "VI", ""));
			mw.autoAbilityTriggers.triggerAutoAbilitiesForPartyAttack(false, List.of(celes, ally));
			resolveStack(mw);
			assertEquals(List.of(false, false), mw.p2ForwardFrozen);
			if (opposed) assertEquals(List.of(true), mw.p1ForwardFrozen);
			else         assertEquals(Set.of("Locke"), namesOf(mw.gameState.getP2Hand()));
		}
	}

	// =========================================================================================
	// Opus 14 sweep. (Board behaviour.) Abilities that never took hold: the beast-tribe Backups
	// (14-001C Amalj'aa), boosts counted off the Break Zone (14-023L Gilgamesh (FFBE), 14-090R
	// Ramuh, 12-014R Bahamut), "3 or more Job X or Card Name X" (14-014C Samurai), 14-101R Ultros,
	// 14-108H Jecht Block, and 14-031R Good King Moggle Mog XII on P2's side. Abilities that reached
	// too far: 14-006R Ifrit in combat, 14-015R Zenos, 14-115L Shinryu; half of 14-059R Wol's and
	// 14-036L Shiva's; and what the CPU pays with (14-079R Aphmau) and aims at (14-050R Naja Salaheem).
	// =========================================================================================


	@Test
	void amaljaaIsActivatedByAPrimalOfItsElementAlone() {
		MainWindow mw = p2MainPhase();
		placeBackup(mw, dealt("Amalj'aa", "Fire", "Backup", 2, 0, "Beast Tribe", "XIV",
				"When a Fire Job Primal enters your field, activate Amalj'aa."), false);
		mw.p2BackupStates[0] = CardState.DULL;
		p2Enters(mw, jobCard("Shiva", "Ice", "Forward", 1, "Primal"));
		p2Enters(mw, jobCard("Soldier", "Fire", "Forward", 1, "Standard Unit"));
		assertEquals(CardState.DULL, mw.p2BackupStates[0]);
		p2Enters(mw, jobCard("Ifrit", "Fire", "Forward", 1, "Primal"));
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
	}

	@Test
	void ifritRaisesAbilityAndSummonDamageButNotCombatDamage() {
		MainWindow mw = p2MainPhase();
		CardData ifrit = dealt("Ifrit, Lord of the Inferno", "Fire", "Forward", 5, 8000, "Primal", "XIV", "If your Summon or an "
				+ "ability of a Character you control deals damage to a Forward, the damage increases by 1000 instead.");
		placeP2Forward(mw, ifrit);
		CardData foe = makeForward("Foe", "Fire", 5, 20000);
		placeP1Forward(mw, foe);
		CardData mage = dealt("Mage", "Fire", "Backup", 2, 0, null, null, "《Dull》: Choose 1 Forward. Deal it 3000 damage.");
		placeBackup(mw, mage, false);
		assertTrue(p2Uses(mw, mage, 0));
		assertEquals(List.of(4000), mw.p1ForwardDamage);
		mw.resolveCombat(ifrit, false, 0, foe, true, 0);
		assertEquals(List.of(12000), mw.p1ForwardDamage, "8000 in combat");
	}

	@Test
	void aBoostForThreeOfAJobOrANameCountsThem() {
		for (String name : List.of("Samurai", "Dragoon")) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, dealt(name, "Fire", "Forward", 3, 7000, "Standard Unit", "XIV", "If you control 3 or more Job "
					+ name + " or Card Name " + name + ", " + name + " gains +2000 power."));
			assertEquals(7000, mw.effectiveP2ForwardPower(0));
			placeBackup(mw, jobCard("Teacher", "Fire", "Backup", 1, name), false);
			assertEquals(7000, mw.effectiveP2ForwardPower(0), "two of them");
			p2ForwardOf(mw, "Student", "Ice", name);
			assertEquals(9000, mw.effectiveP2ForwardPower(0));
		}
	}

	@Test
	void zenosTakesOnlyForwardsOfTheCategory() {
		CardData forward = dealt("Fourteen", "Fire", "Forward", 1, 5000, null, "XIV", "");
		CardData backup  = dealt("Fourteen's Backup", "Fire", "Backup", 5, 0, null, "XIV", "");
		CardData other   = dealt("Fifteen", "Fire", "Forward", 7, 5000, null, "XV", "");
		List<CardData> revealed = List.of(backup, forward, other);
		assertEquals(List.of(1), LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBz(revealed, 2, "XIV", "Forward").toHand());
		assertEquals(Set.of(0, 1), Set.copyOf(
				LookAtDeckDialogs.cpuRevealAddUpToMatchingRestBz(revealed, 2, "XIV", null).toHand()));
	}

	@Test
	void gilgameshGrowsWithTheElementsInTheBreakZone() {
		String[] elements = {"Fire", "Ice", "Wind", "Earth", "Lightning", "Water", "Light"};
		for (int n : new int[] {2, 3, 6, 7}) {
			MainWindow mw = p2MainPhase();
			for (int i = 0; i < n; i++) buryP2(mw, makeForward("Buried " + i, elements[i], 1, 1000));
			buryP2(mw, makeForward("Same", "Fire", 1, 1000));
			CardData gilgamesh = dealt("Gilgamesh (FFBE)", "Ice", "Forward", 5, 9000, "Swordsman", "FFBE", "If you have 3 or more "
					+ "different Elements among cards in your Break Zone, Gilgamesh (FFBE) gains +1000 power, Haste and First "
					+ "Strike, and if you have 7 or more, Gilgamesh (FFBE) also gains Brave and \"Gilgamesh (FFBE) can attack 3 "
					+ "times in the same turn.\"");
			placeP2Forward(mw, gilgamesh);
			assertEquals(n >= 3 ? 10000 : 9000, mw.effectiveP2ForwardPower(0));
			assertEquals(n >= 3, mw.effectiveP2HasTrait(0, CardData.Trait.HASTE));
			assertEquals(n >= 3, mw.effectiveP2HasTrait(0, CardData.Trait.FIRST_STRIKE));
			assertEquals(n >= 7, mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE));
			assertEquals(n >= 7 ? 3 : 1, mw.maxAttacksPerTurn(gilgamesh));
			mw.lostAbilitiesCards.add(gilgamesh);
			assertEquals(1, mw.maxAttacksPerTurn(gilgamesh));
		}
	}

	@Test
	void ramuhAndBahamutCountTheSummonsOfTheirElementInTheBreakZone() {
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, dealt("Ramuh, Lord of Levin", "Lightning", "Forward", 4, 8000, "Primal", "XIV", "If you have 2 or more "
				+ "Lightning Summons in your Break Zone, Ramuh, Lord of Levin gains Haste."));
		buryP2(mw, dealt("Bolt", "Lightning", "Summon", 1, 0, null, null, ""), dealt("Flame", "Fire", "Summon", 1, 0, null, null, ""),
				makeForward("Buried", "Lightning", 1, 1000));
		assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE));
		buryP2(mw, dealt("Bolt", "Lightning", "Summon", 1, 0, null, null, ""));
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE));

		for (int n : new int[] {2, 3, 7}) {
			mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Fire", 5, 20000));
			CardData bahamut = dealt("Bahamut", "Fire", "Forward", 5, 8000, "Eidolon", null, "If you have 3 or more Fire Summons in "
					+ "your Break Zone, Bahamut gains +2000 power and if you have 7 or more, Bahamut also gains \"When Bahamut "
					+ "attacks, deal 5000 damage to all the Forwards opponent controls.\"");
			placeP2Forward(mw, bahamut);
			for (int i = 0; i < n; i++) buryP2(mw, dealt("Flame", "Fire", "Summon", 1, 0, null, null, ""));
			assertEquals(n >= 3 ? 10000 : 8000, mw.effectiveP2ForwardPower(0));
			mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(bahamut, false);
			resolveStack(mw);
			assertEquals(List.of(n == 7 ? 5000 : 0), mw.p1ForwardDamage);
		}
	}

	@Test
	void aTwoStepBoostWithAStepNobodyReadsIsLeftUnread() {
		assertEquals(List.of(), dealt("Bahamut", "Fire", "Forward", 5, 8000, null, null, "If you have 3 or more Fire Summons in your "
				+ "Break Zone, Bahamut gains +2000 power and if you have 7 or more, Bahamut also gains \"Bahamut hums a tune.\"")
				.ifControlBoosts());
	}

	@Test
	void goodKingMoggleReturnsToP2sHandForTwoDiscards() {
		MainWindow mw = p2MainPhase();
		CardData theirs = makeForward("Good King Moggle Mog XII", "Ice", 1, 5000);
		placeP1Forward(mw, theirs);
		CardData king = dealt("Good King Moggle Mog XII", "Ice", "Forward", 5, 9000, "Primal", "XIV", "When Good King Moggle Mog XII "
				+ "is put from the field into the Break Zone, you may discard 2 cards. If you do so, return Good King Moggle Mog "
				+ "XII to your hand.");
		placeP2Forward(mw, king);
		p2Holds(mw, makeForward("One", "Fire", 1, 1000), makeForward("Two", "Fire", 1, 1000));
		mw.breakP2Forward(0);
		resolveStack(mw);
		assertEquals(List.of(king), mw.gameState.getP2Hand());
		assertEquals(List.of(theirs), mw.p1ForwardCards, "nor is P1's of the name taken in its place");
	}

	@Test
	void shivaBarsTheOtherNameWhileSheIsControlled() {
		CardData shiva = dealt("Shiva, Lady of Frost", "Ice", "Forward", 5, 9000, "Primal", "XIV", "You cannot play Shiva, Lady of "
				+ "Frost or Card Name Ysayle while already in control of either Character.");
		CardData ysayle = makeForward("Ysayle", "Ice", 2, 5000);
		MainWindow mw = p2MainPhase();
		assertTrue(mw.castRestrictionMet(ysayle, false));
		placeP2Forward(mw, shiva);
		assertFalse(mw.castRestrictionMet(ysayle, false));
		assertTrue(mw.castRestrictionMet(ysayle, true), "her opponent's is another matter");
		assertTrue(mw.castRestrictionMet(makeForward("Estinien", "Ice", 2, 5000), false));
		mw.lostAbilitiesCards.add(shiva);
		assertTrue(mw.castRestrictionMet(ysayle, false));
	}

	@Test
	void wolGainsBraveWithTheRestOfHisDamageThree() {
		for (int damage : new int[] {2, 3}) {
			MainWindow mw = p2MainPhase();
			for (int i = 0; i < damage; i++) mw.gameState.getP2DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));
			placeP2Forward(mw, dealt("Wol", "Earth", "Forward", 4, 8000, "Warrior of Light", "MOBIUS", "Damage 3 -- Wol gains +1000 "
					+ "power, Brave and \"Wol cannot be broken by opposing Summons or abilities that don't deal damage.\""));
			assertEquals(damage == 3 ? 9000 : 8000, mw.effectiveP2ForwardPower(0));
			assertEquals(damage == 3, mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE));
			assertEquals(damage == 3, mw.effectiveP2HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG));
		}
	}

	@Test
	void ultrosMillsFiveAndBringsBackTheOtherUltros() {
		String text = "When Ultros is put from the field into the Break Zone, you may remove Ultros from the game. If you do so, put "
				+ "the top 5 cards of your deck into the Break Zone. Then, select 1 Card Name Ultros in your Break Zone and play it "
				+ "onto the field.";
		MainWindow mw = p2MainPhase();
		CardData first  = dealt("Ultros", "Water", "Forward", 4, 8000, "Octopus", "VI", text);
		CardData second = dealt("Ultros", "Water", "Forward", 4, 8000, "Octopus", "VI", text);
		mw.gameState.getP2MainDeck().clear();
		for (int i = 0; i < 12; i++) {
			CardData c = i == 2 ? second : makeForward("Card " + i, "Fire", 1, 1000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().addLast(c);
		}
		placeP2Forward(mw, first);
		mw.breakP2Forward(0);
		resolveStack(mw);
		assertEquals(7, mw.gameState.getP2MainDeck().size());
		assertEquals(List.of(second), mw.p2ForwardCards);
		assertEquals(4, mw.gameState.getP2BreakZone().size());
	}

	@Test
	void shinryuDamagesTheOpponentsForwardsOfTheThreeCosts() {
		MainWindow mw = p2MainPhase();
		for (int cost : new int[] {3, 4, 6, 9}) placeP1Forward(mw, makeForward("Cost " + cost, "Fire", cost, 9000));
		p2ForwardOf(mw, "Ally", "Fire", "Dancer");
		CardData own = makeForward("Own", "Fire", 3, 9000);
		placeP2Forward(mw, own);
		p2Enters(mw, dealt("Shinryu", "Light", "Forward", 9, 10000, null, "V", "When Shinryu enters the field, deal 10000 damage to "
				+ "all the Forwards of cost 3, 6 and 9 opponent controls."));
		assertEquals(Set.of("Cost 4"), namesOf(mw.p1ForwardCards));
		assertEquals(List.of(0, 0, 0), mw.p2ForwardDamage);
	}

	@Test
	void jechtBlockCancelsEverythingChosenOnTheStack() {
		MainWindow mw = p2MainPhase();
		CardData jecht = dealt("Jecht", "Water", "Forward", 5, 9000, "Guardian", "X", "[[s]]Jecht Block [[/]]《S》: Choose any number "
				+ "of Summons, auto-abilities, action abilities or special abilities. Cancel their effects.");
		placeP2Forward(mw, jecht);
		CardData kept = makeForward("Kept", "Fire", 1, 1000);
		p2Holds(mw, kept, dealt("Jecht", "Water", "Forward", 5, 9000, "Guardian", "X", ""));
		CardData watcher = dealt("Watcher", "Fire", "Forward", 1, 5000, null, null,
				"When Watcher enters the field, your opponent discards 1 card.");
		CardData summon = dealt("Mindflayer", "Fire", "Summon", 1, 0, null, null, "Your opponent discards 1 card.");
		mw.gameState.getIdentity().put(watcher, true);
		mw.gameState.getIdentity().put(summon, true);
		mw.gameState.pushStack(new StackEntry(watcher, null, watcher.autoAbilities().get(0), true, 0, false, null, false,
				false, 0, 0));
		mw.gameState.pushStack(new StackEntry(summon, null, true));
		assertTrue(p2Uses(mw, jecht, 0));
		assertEquals(0, mw.gameState.stackSize());
		assertEquals(List.of(kept), mw.gameState.getP2Hand(), "neither discard happened");
	}

	@Test
	void theCpuDoesNotPayForAphmauWithAphmau() {
		String text = "When Aphmau is added to your hand from the Break Zone, you may pay 《Lightning》. If you do so, play 1 Card Name "
				+ "Aphmau from your hand onto the field.";
		for (boolean backed : new boolean[] {false, true}) {
			MainWindow mw = p2MainPhase();
			CardData aphmau = dealt("Aphmau", "Lightning", "Forward", 4, 7000, "Empress", "XI", text);
			buryP2(mw, aphmau);
			if (backed) placeBackup(mw, jobCard("Amnaf", "Lightning", "Backup", 1, "Scientist"), false);
			p2Resolves(mw, "Choose 1 Forward in your Break Zone. Add it to your hand.");
			assertEquals(backed ? List.of(aphmau) : List.of(), mw.p2ForwardCards);
			assertEquals(backed ? List.of() : List.of(aphmau), mw.gameState.getP2Hand());
			assertEquals(List.of(), mw.gameState.getP2BreakZone());
		}
	}

	@Test
	void theCpuDoublesCountersWhereThereAreSome() {
		for (int run = 0; run < 6; run++) {
			MainWindow mw = p2MainPhase();
			CardData foe = makeForward("Foe", "Fire", 5, 20000);
			placeP1Forward(mw, foe);
			CardData naja = dealt("Naja Salaheem", "Wind", "Forward", 3, 7000, "President", "XI", "When Naja Salaheem deals damage to "
					+ "your opponent, choose 1 Character. Select 1 Counter placed on it. Double all Counters of the same type as the "
					+ "selected Counter on that Character.");
			placeP2Forward(mw, naja);
			CardData few = p2ForwardOf(mw, "Few", "Fire", "Dancer"), many = p2ForwardOf(mw, "Many", "Fire", "Dancer");
			mw.gameState.placeCounters(foe, "Monster", 5);
			mw.gameState.placeCounters(few, "Monster", 1);
			mw.gameState.placeCounters(many, "Monster", 3);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForDealsDamageToOpponent(naja, false);
			resolveStack(mw);
			assertEquals(6, mw.gameState.getCounters(many, "Monster"));
			assertEquals(1, mw.gameState.getCounters(few, "Monster"));
			assertEquals(5, mw.gameState.getCounters(foe, "Monster"));
		}
	}

	// =========================================================================================
	// Opus 13 sweep. (Board behaviour.) What is counted: boosts for each Job (13-003C Imaginary
	// Soldier, 13-047H Barbariccia), cost reductions for each Character (13-032H Rinoa, 30-057H
	// Kimahri), and damage for what a cost gave up (13-008R Caetuna, 13-026C Tellah, 4-015H Shadow).
	// Conditions and grants: 13-133S The Crystal Exarch, 12-055C Dark Knight, 13-073H Kain, 13-088H
	// Elle, 13-090L Ovelia, 13-114H Kunshira, 12-056H Galuf, 13-065R Rydia, 13-049C Counterfeit
	// Youth, 6-100C Ewen, 12-044R Shikaree X. What ends with P2's turn, and what the CPU picks
	// (13-107C Cater, 13-111C Delita, 13-118C Sarah) and pays with (13-120H Doga, 13-103L Materia).
	// =========================================================================================

	/** Uses the special ability at {@code index} of {@code user}, with a same-name card in hand for 《S》. */
	private static void p2UsesSpecial(MainWindow mw, CardData user, int index) {
		p2Holds(mw, makeForward(user.name(), "Fire", 1, 1000));
		assertTrue(p2Uses(mw, user, index));
	}

	/** Has {@code card} attack for P2, and resolves what that triggers. */
	private static void p2AttacksWith(MainWindow mw, CardData card) {
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(card, false);
		resolveStack(mw);
	}

	private static CardData summonOf(String name, int cost) {
		return dealt(name, "Fire", "Summon", cost, 0, null, null, "Draw 1 card.");
	}

	@Test
	void imaginarySoldierCountsManikinsOfEveryType() {
		MainWindow mw = p2MainPhase();
		CardData foe = makeForward("Foe", "Fire", 5, 20000);
		placeP1Forward(mw, foe);
		p2ForwardOf(mw, "Counterfeit A", "Ice", "Manikin");
		p2ForwardOf(mw, "Bystander", "Ice", "Dancer");
		placeBackup(mw, jobCard("Counterfeit B", "Ice", "Backup", 1, "Manikin"), false);
		p2Enters(mw, dealt("Imaginary Soldier", "Fire", "Forward", 2, 3000, "Manikin", "DFF",
				"For each Job Manikin you control, Imaginary Soldier gains +1000 power.[[br]] When Imaginary Soldier enters the "
				+ "field, choose 1 Forward opponent controls. Deal it 1000 damage for each Job Manikin you control."));
		assertEquals(6000, mw.effectiveP2ForwardPower(2), "itself, a Forward and a Backup");
		assertEquals(3000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void rinoaIsCheaperForAMonsterToo() {
		MainWindow mw = p2MainPhase();
		CardData rinoa = dealt("Rinoa", "Ice", "Forward", 4, 8000, "Resistance Fighter", "VIII",
				"The cost required to cast Rinoa is reduced by 1 for each Category VIII Character you control.");
		assertEquals(4, mw.castCostFor(rinoa, false));
		placeP2Forward(mw, dealt("Zell", "Fire", "Forward", 1, 5000, null, "VIII", ""));
		CardData monster = dealt("Grat", "Wind", "Monster", 1, 0, null, "VIII", "");
		mw.gameState.getIdentity().put(monster, false);
		mw.placeP2CardInMonsterZone(monster);
		placeP2Forward(mw, dealt("Vivi", "Fire", "Forward", 1, 5000, null, "IX", ""));
		assertEquals(2, mw.castCostFor(rinoa, false));
	}

	@Test
	void kimahriCountsRonsoForwardsAlone() {
		MainWindow mw = p2MainPhase();
		CardData kimahri = dealt("Kimahri", "Earth", "Forward", 5, 9000, "Guardian/Ronso", "X",
				"The cost required to cast Kimahri is reduced by 2 for each Job Ronso Forward you control.");
		placeBackup(mw, jobCard("Kelk", "Earth", "Backup", 1, "Ronso"), false);
		assertEquals(5, mw.castCostFor(kimahri, false), "a Backup is no Forward");
		p2ForwardOf(mw, "Biran", "Earth", "Ronso");
		assertEquals(3, mw.castCostFor(kimahri, false));
	}

	@Test
	void theCrystalExarchBreaksOnlyAWeakerForward() {
		String text = "Damage 5 -- The Crystal Exarch gains \"When The Crystal Exarch attacks, choose 1 Forward. If its power is "
				+ "less than The Crystal Exarch's power, break it.\"";
		for (int foe : new int[] {6000, 7000}) {
			MainWindow mw = p2MainPhase();
			p2Damage(mw, 5);
			placeP1Forward(mw, makeForward("Strong", "Fire", 5, 9000));
			placeP1Forward(mw, makeForward("Foe", "Fire", 2, foe));
			CardData exarch = dealt("The Crystal Exarch", "Earth", "Forward", 3, 7000, null, "XIV", text);
			placeP2Forward(mw, exarch);
			p2AttacksWith(mw, exarch);
			assertEquals(foe < 7000 ? Set.of("Strong") : Set.of("Strong", "Foe"), namesOf(mw.p1ForwardCards));
			assertEquals(List.of(exarch), mw.p2ForwardCards);
		}
	}

	@Test
	void darkKnightBreaksOnlyAWeakerForward() {
		String text = "Damage 5 -- When Dark Knight enters the field, choose 1 Forward opponent controls. If its power is less than "
				+ "Dark Knight's power, break it.";
		for (int foe : new int[] {5000, 6000}) {
			MainWindow mw = p2MainPhase();
			p2Damage(mw, 5);
			placeP1Forward(mw, makeForward("Foe", "Fire", 2, foe));
			p2Enters(mw, dealt("Dark Knight", "Earth", "Forward", 2, 6000, null, "XIV", text));
			assertEquals(foe < 6000 ? 0 : 1, mw.p1ForwardCards.size());
		}
	}

	@Test
	void caetunaCountsTheSummonsHerCostRemoved() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 20000));
		CardData kept = makeForward("Kept", "Fire", 1, 1000);
		buryP2(mw, summonOf("Ifrit", 1), summonOf("Shiva", 2), kept, summonOf("Ramuh", 3));
		CardData caetuna = dealt("Vermilion Bird l'Cie Caetuna", "Fire", "Backup", 7, 0, null, "TYPE-0", "《Dull》, remove all the "
				+ "Summons in your Break Zone from the game: Choose 1 Forward. Deal it 2000 damage for each Summon removed by this "
				+ "ability's cost.");
		placeBackup(mw, caetuna, false);
		assertTrue(p2Uses(mw, caetuna, 0));
		assertEquals(6000, mw.p1ForwardDamage.get(0));
		assertEquals(List.of(kept), mw.gameState.getP2BreakZone());
	}

	@Test
	void tellahCountsTheCpOfTheSummonDiscarded() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 20000));
		mw.p1ForwardStates.set(0, CardState.DULL);
		p2Holds(mw, summonOf("Meteor", 4));
		CardData tellah = dealt("Tellah", "Ice", "Backup", 4, 0, "Sage", "IV", "《Dull》, discard 1 Summon, put Tellah into the Break "
				+ "Zone: Choose 1 dull Forward. Deal it 3000 damage for each CP required to cast the discarded Summon.");
		placeBackup(mw, tellah, false);
		assertTrue(p2Uses(mw, tellah, 0));
		assertEquals(12000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void shadowCountsTheCpOfTheCardRemoved() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 20000));
		p2Holds(mw, makeForward("Thrown", "Ice", 6, 9000));
		CardData shadow = dealt("Shadow", "Fire", "Forward", 4, 7000, "Assassin", "VI", "Remove 1 card in your hand from the game: "
				+ "Choose 1 Forward. Deal it 1000 damage for each CP required to play the removed card.");
		placeP2Forward(mw, shadow);
		assertTrue(p2Uses(mw, shadow, 0));
		assertEquals(6000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void barbaricciaHitsEveryForwardForEachArchfiend() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 20000));
		placeP1Forward(mw, makeForward("Other", "Fire", 5, 20000));
		p2ForwardOf(mw, "Cagnazzo", "Water", "Archfiend");
		placeBackup(mw, jobCard("Rubicante", "Fire", "Backup", 1, "Archfiend"), false);
		p2Enters(mw, dealt("Barbariccia", "Wind", "Forward", 2, 5000, "Archfiend", "IV", "When Barbariccia enters the field, deal "
				+ "2000 damage to all the Forwards opponent controls for each Job Archfiend Forward you control."));
		assertEquals(List.of(4000, 4000), mw.p1ForwardDamage);
	}

	@Test
	void kainIsBrainwashedOnlyWhenHeComesFromTheHand() {
		String text = "When Kain enters the field from your hand, place 1 Brainwashing Counter on Kain.";
		MainWindow mw = p2MainPhase();
		CardData kain = dealt("Kain", "Lightning", "Forward", 2, 9000, "Dragoon", "IV", text);
		buryP2(mw, kain);
		p2Resolves(mw, "Choose 1 Forward in your Break Zone. Play it onto the field.");
		assertEquals(List.of(kain), mw.p2ForwardCards);
		assertEquals(0, mw.gameState.getCounters(kain, "Brainwashing"));

		mw = p2MainPhase();
		kain = dealt("Kain", "Lightning", "Forward", 2, 9000, "Dragoon", "IV", text);
		p2Holds(mw, kain);
		p2Resolves(mw, "Play 1 Forward of cost 2 or less from your hand onto the field.");
		assertEquals(List.of(kain), mw.p2ForwardCards);
		assertEquals(1, mw.gameState.getCounters(kain, "Brainwashing"));
	}

	@Test
	void elleGainsBothQuotedAbilitiesForAnFfbeDiscard() {
		for (String category : new String[] {"FFBE", "IV"}) {
			MainWindow mw = p2MainPhase();
			mw.gameState.getP2MainDeck().clear();
			for (String n : new String[] {"A", "B", "C", "D"}) {
				CardData c = dealt(n, "Fire", "Forward", 1, 1000, null, category, "");
				mw.gameState.getIdentity().put(c, false);
				mw.gameState.getP2MainDeck().addLast(c);
			}
			CardData elle = dealt("Elle", "Water", "Forward", 3, 7000, "Warrior", "FFBE", "When Elle attacks, draw 2 cards, then "
					+ "discard 2 cards from your hand. If 1 or more discarded cards were Category FFBE, until the end of the turn, "
					+ "Elle gains \"Elle cannot be blocked.\" and \"When Elle deals damage to your opponent, draw 1 card.\"");
			placeP2Forward(mw, elle);
			p2AttacksWith(mw, elle);
			boolean gained = category.equals("FFBE");
			assertEquals(gained, mw.p2CannotBeBlocked.contains(elle) || mw.attackerConditionallyUnblockable(elle, false));
			mw.autoAbilityTriggers.triggerAutoAbilitiesForDealsDamageToOpponent(elle, false);
			resolveStack(mw);
			assertEquals(gained ? 1 : 0, mw.gameState.getP2Hand().size());
		}
	}

	@Test
	void saraSearchesForAnyOfTheThreeJobs() {
		for (String job : new String[] {"King", "Prince", "Princess", "Knight"}) {
			MainWindow mw = p2MainPhase();
			mw.gameState.getP2MainDeck().clear();
			CardData found = jobCard("Royal", "Fire", "Backup", 1, job);
			for (CardData c : new CardData[] {makeForward("Top", "Fire", 1, 1000), found, makeForward("End", "Fire", 1, 1000)}) {
				mw.gameState.getIdentity().put(c, false);
				mw.gameState.getP2MainDeck().addLast(c);
			}
			p2Enters(mw, dealt("Sara", "Water", "Backup", 4, 0, "Princess", "III", "When Sara enters the field, you may search for "
					+ "1 Job King, Job Prince or Job Princess and add it to your hand."));
			assertEquals(job.equals("Knight") ? List.of() : List.of(found), mw.gameState.getP2Hand());
		}
	}

	@Test
	void oveliasAegisBringsTheForwardBackDull() {
		MainWindow mw = p2MainPhase();
		CardData ovelia = dealt("Ovelia", "Water", "Backup", 3, 0, "Princess", "FFT", "[[s]]Aegis[[/]] 《S》《Dull》: Choose 1 Forward "
				+ "you control. Until the end of the turn, it gains Haste and \"When this Forward is put from the field into the "
				+ "Break Zone, play this Forward from the Break Zone onto the field dull.\"");
		placeBackup(mw, ovelia, false);
		CardData guarded = makeForward("Agrias", "Water", 1, 5000);
		placeP2Forward(mw, guarded);
		p2UsesSpecial(mw, ovelia, 0);
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE));
		mw.breakP2Forward(0);
		resolveStack(mw);
		assertEquals(List.of(guarded), mw.p2ForwardCards);
		assertEquals(List.of(CardState.DULL), mw.p2ForwardStates);
		assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE), "a new card, without the grant");
	}

	@Test
	void kunshirasTempestSpellbladeDoesAllItPrints() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 9000));
		CardData kunshira = dealt("Kunshira", "Wind/Lightning", "Forward", 2, 9000, "Warrior", "FFBE", "[[s]]Tempest Spellblade"
				+ "[[/]] 《S》: Activate Kunshira. Until the end of the turn, all the Forwards opponent controls lose 4000 power and "
				+ "Kunshira gains First Strike and \"Kunshira can attack once more this turn.\"");
		placeP2Forward(mw, kunshira);
		mw.p2ForwardStates.set(0, CardState.DULL);
		mw.attacksMadeThisTurn.put(kunshira, 1);
		assertFalse(mw.hasAttackRemaining(kunshira));
		p2UsesSpecial(mw, kunshira, 0);
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0));
		assertEquals(5000, mw.effectiveP1ForwardPower(0));
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.FIRST_STRIKE));
		assertTrue(mw.hasAttackRemaining(kunshira));
	}

	@Test
	void galufsUnfalteringVolitionRaisesHisPowerAsWell() {
		MainWindow mw = p2MainPhase();
		CardData galuf = dealt("Galuf", "Earth", "Forward", 3, 7000, "Dawn Warrior", "V", "[[s]]Unfaltering Volition[[/]] 《S》: "
				+ "Activate Galuf. Until the end of the turn, Galuf gains +10000 power and \"Galuf can attack once more this turn.\"");
		placeP2Forward(mw, galuf);
		mw.p2ForwardStates.set(0, CardState.DULL);
		mw.attacksMadeThisTurn.put(galuf, 1);
		p2UsesSpecial(mw, galuf, 0);
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0));
		assertEquals(17000, mw.effectiveP2ForwardPower(0));
		assertTrue(mw.hasAttackRemaining(galuf));
	}

	@Test
	void rydiaAddsToTheChosenSummonsDamageAlone() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 20000));
		CardData rydia = dealt("Rydia", "Earth", "Backup", 6, 0, "Summoner", "IV",
				"《Dull》: Choose 1 Summon. If it deals damage to a Forward this turn, the damage increases by 1000 instead.");
		placeBackup(mw, rydia, false);
		assertFalse(mw.canActivateAbility(rydia.actionAbilities().get(0), false, CardState.ACTIVE, 0, rydia, false),
				"no Summon on the Stack to choose");
		String text = "Choose 1 Forward opponent controls. Deal it 3000 damage.";
		CardData summon = dealt("Ifrit", "Fire", "Summon", 3, 0, null, null, text);
		mw.gameState.getIdentity().put(summon, false);
		mw.gameState.pushStack(new StackEntry(summon, null, false));
		assertTrue(p2Uses(mw, rydia, 0));
		assertEquals(4000, mw.p1ForwardDamage.get(0));
		p2Resolves(mw, text);
		assertEquals(7000, mw.p1ForwardDamage.get(0), "an ability's damage is its own");
	}

	@Test
	void counterfeitYouthIsHardToBlockBesideThreeManikins() {
		for (int others : new int[] {2, 3}) {
			MainWindow mw = p2MainPhase();
			CardData youth = dealt("Counterfeit Youth", "Wind", "Forward", 2, 5000, "Manikin", "DFF", "If you control 4 or more Job "
					+ "Manikin, Counterfeit Youth gains +3000 power, Haste and \"Counterfeit Youth cannot be blocked by a Forward "
					+ "of cost 4 or more.\"");
			placeP1Forward(mw, youth);
			for (int i = 0; i < others; i++) placeP1Forward(mw, jobCard("Manikin " + i, "Fire", "Forward", 1, "Manikin"));
			assertEquals(others == 3 ? 8000 : 5000, mw.effectiveP1ForwardPower(0));
			assertEquals(others == 3, mw.p1AttackerCostFiltersExclude(youth, 4));
			assertFalse(mw.p1AttackerCostFiltersExclude(youth, 3));
		}
	}

	@Test
	void ewenCannotBeBlockedByThreeForwards() {
		MainWindow mw = p2MainPhase();
		CardData ewen = dealt("Ewen", "Lightning", "Forward", 3, 5000, "Nightfall", "FFTA2",
				"If your opponent controls 3 or more Forwards, Ewen gains Haste and \"Ewen cannot be blocked\".");
		placeP2Forward(mw, ewen);
		for (int i = 0; i < 3; i++) {
			assertFalse(mw.attackerConditionallyUnblockable(ewen, false));
			placeP1Forward(mw, makeForward("Foe " + i, "Fire", 1, 5000));
		}
		assertTrue(mw.attackerConditionallyUnblockable(ewen, false));
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE));
	}

	@Test
	void shikareeXSharesHerBlockLimitWithTheOtherSinHunters() {
		MainWindow mw = p2MainPhase();
		CardData x = dealt("Shikaree X", "Wind", "Forward", 2, 5000, "Sin Hunter", "XI", "The Job Sin Hunter Forwards other than "
				+ "Shikaree X you control gain Haste and \"This Forward cannot be blocked by a Forward of cost 4 or more.\"");
		CardData y = jobCard("Shikaree Y", "Wind", "Forward", 2, "Sin Hunter");
		CardData bystander = jobCard("Bystander", "Wind", "Forward", 2, "Dancer");
		for (CardData c : new CardData[] {x, y, bystander}) placeP1Forward(mw, c);
		assertTrue(mw.p1AttackerCostFiltersExclude(y, 4));
		assertFalse(mw.p1AttackerCostFiltersExclude(y, 3));
		assertFalse(mw.p1AttackerCostFiltersExclude(x, 4));
		assertFalse(mw.p1AttackerCostFiltersExclude(bystander, 4));
		assertTrue(mw.effectiveP1HasTrait(1, CardData.Trait.HASTE));
	}

	@Test
	void theCpuPlaysASecondLightCardOnlyBesideMateria() {
		for (boolean permitted : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, dealt("Materia", "Light", "Forward", 1, 2000, "Goddess", "DFF",
					permitted ? "You can play 2 or more Light Characters onto the field." : ""));
			placeBackup(mw, jobCard("Payer", "Fire", "Backup", 1, "Dancer"), false);
			p2Holds(mw, makeForward("Cosmos", "Light", 1, 5000));
			assertEquals(permitted, new ComputerPlayer(mw).hasLegalHandCast());
		}
	}

	@Test
	void theCpuPicksCatersActivationOnlyWithSomethingDull() {
		String text = "When Cater enters the field, select 1 of the 2 following actions.[[br]]\"Choose up to 3 Backups. Activate "
				+ "them.\"[[br]]\"Choose 1 Forward. Deal it 1000 damage for each Backup you control.\"";
		for (boolean dull : new boolean[] {false, true}) {
			MainWindow mw = p2MainPhase();
			if (!dull) placeP1Forward(mw, makeForward("Foe", "Fire", 5, 20000));
			for (int i = 0; i < 3; i++) {
				placeBackup(mw, jobCard("Backup " + i, "Fire", "Backup", 1, "Dancer"), false);
				if (dull) mw.p2BackupStates[i] = CardState.DULL;
			}
			p2Enters(mw, dealt("Cater", "Fire/Wind", "Forward", 2, 6000, null, "TYPE-0", text));
			for (int i = 0; i < 3; i++) assertEquals(CardState.ACTIVE, mw.p2BackupStates[i]);
			if (!dull) assertEquals(3000, mw.p1ForwardDamage.get(0));
		}
	}

	@Test
	void theCpuDoesNotBreakItsOwnCharacterForDelita() {
		MainWindow mw = p2MainPhase();
		CardData back = makeForward("Ovelia's Knight", "Fire", 1, 1000);
		buryP2(mw, back);
		CardData delita = p2Enters(mw, dealt("Delita", "Ice/Earth", "Forward", 2, 5000, "Knight", "FFT", "When Delita enters the "
				+ "field, select 1 of the 2 following actions.[[br]]\"Select 1 Character you control. Break it.\"[[br]]\"Choose 1 "
				+ "Character of cost 2 or less in your Break Zone. Add it to your hand.\""));
		assertEquals(List.of(delita), mw.p2ForwardCards);
		assertEquals(List.of(back), mw.gameState.getP2Hand());
	}

	@Test
	void theCpuHasSarahFightOnlyWhereItWins() {
		String text = "When Sarah (MOBIUS) enters the field, select 1 of the 2 following actions.[[br]]\"Choose 1 Forward you "
				+ "control and 1 Forward opponent controls. Each Forward deals damage equal to its power to the other.\"[[br]]"
				+ "\"Draw 1 card.\"";
		for (int strength : new int[] {12000, 7000}) {
			MainWindow mw = p2MainPhase();
			CardData foe = makeForward("Foe", "Fire", 3, 9000), fighter = makeForward("Fighter", "Fire", 1, strength);
			placeP1Forward(mw, foe);
			placeP2Forward(mw, fighter);
			CardData top = makeForward("Top", "Fire", 1, 1000);
			mw.gameState.getIdentity().put(top, false);
			mw.gameState.getP2MainDeck().addFirst(top);
			p2Enters(mw, dealt("Sarah (MOBIUS)", "Earth/Water", "Forward", 2, 5000, "Princess", "MOBIUS", text));
			boolean wins = strength > 9000;
			assertEquals(wins ? List.of() : List.of(foe), mw.p1ForwardCards);
			assertEquals(wins ? List.of() : List.of(top), mw.gameState.getP2Hand());
			assertEquals(2, mw.p2ForwardCards.size());
		}
	}

	@Test
	void theCpuDrawsForTheSummonsItDiscardedToCastDoga() {
		MainWindow mw = p2MainPhase();
		mw.gameState.getP2MainDeck().clear();
		for (int i = 0; i < 4; i++) {
			CardData c = makeForward("Deck " + i, "Fire", 1, 1000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().addLast(c);
		}
		CardData doga = dealt("Doga", "Water", "Forward", 4, 7000, "Magus", "III",
				"When Doga enters the field, draw 1 card for each Summon you discarded to cast Doga.");
		p2Holds(mw, doga, dealt("Leviathan", "Water", "Summon", 9, 0, null, null, "Draw 1 card."),
				dealt("Famfrit", "Water", "Summon", 9, 0, null, null, "Draw 1 card."));
		assertTrue(new ComputerPlayer(mw).castFromHandIfAble());
		resolveStack(mw);
		assertEquals(List.of(doga), mw.p2ForwardCards);
		assertEquals(2, mw.gameState.getP2BreakZone().size());
		assertEquals(2, mw.gameState.getP2Hand().size());
	}

	@Test
	void whatLastsUntilTheEndOfP2sTurnEndsWithIt() {
		MainWindow mw = p2MainPhase();
		CardData kunshira = dealt("Kunshira", "Wind/Lightning", "Forward", 2, 9000, "Warrior", "FFBE", "[[s]]Tempest Spellblade"
				+ "[[/]] 《S》: Activate Kunshira. Until the end of the turn, all the Forwards opponent controls lose 4000 power and "
				+ "Kunshira gains First Strike and \"Kunshira can attack once more this turn.\"");
		placeP2Forward(mw, kunshira);
		int printed = mw.attacksAllowed(kunshira);
		p2UsesSpecial(mw, kunshira, 0);
		assertEquals(printed + 1, mw.attacksAllowed(kunshira));
		mw.cannotBeChosenByAbilities.add(kunshira);
		mw.grantedFieldAbilities.put(kunshira, new ArrayList<>());
		mw.turnPhases().runEndPhase(false, () -> { });
		assertEquals(printed, mw.attacksAllowed(kunshira));
		assertFalse(mw.cannotBeChosenByAbilities.contains(kunshira));
		assertTrue(mw.grantedFieldAbilities.isEmpty());
	}

	@Test
	void aOncePerTurnAbilityUsedOnP2sTurnIsReadyOnP1s() {
		MainWindow mw = p2MainPhase();
		CardData user = makeForward("User", "Fire", 1, 1000);
		placeP1Forward(mw, user);
		mw.usedOncePerTurnAbilities.put(user, new HashSet<>(Set.of("Draw 1 card.")));
		mw.abilityUsesThisTurn.put(user, new HashMap<>(Map.of("Draw 1 card.", 1)));
		mw.turnPhases().runP1TurnStart();
		assertTrue(mw.usedOncePerTurnAbilities.isEmpty());
		assertTrue(mw.abilityUsesThisTurn.isEmpty());
	}

	// =========================================================================================
	// 13-122H Aldore Emperor and 13-065R Rydia in the CPU's hands. (Board behaviour.) The options a
	// menu declares are aimed together, since all of them choose before any acts; and the CPU adds to
	// its own Summon's damage where that is what breaks a Forward.
	// =========================================================================================

	private static final String ALDORE_EMPEROR = "When Aldore Emperor enters the field, select 1 of the 3 following actions. If you "
			+ "have received 5 points of damage or more, select up to 2 of the 3 following actions instead.[[br]]\"Choose 1 Forward. "
			+ "Deal it 7000 damage.\"[[br]]\"Choose 1 Forward of cost 3 or less. Break it.\"[[br]]\"Choose 1 active Forward. Deal it "
			+ "8000 damage.\"";

	/** P2 at 5 damage plays Aldore Emperor across from {@code foes}. */
	private static MainWindow aldoreEmperorAcrossFrom(CardData... foes) {
		MainWindow mw = p2MainPhase();
		p2Damage(mw, 5);
		for (CardData f : foes) placeP1Forward(mw, f);
		p2Enters(mw, dealt("Aldore Emperor", "Fire/Water", "Forward", 4, 8000, null, "FFBE", ALDORE_EMPEROR));
		return mw;
	}

	@Test
	void theCpuSpreadsHitsThatBreakNothing() {
		for (int run = 0; run < 8; run++) {
			MainWindow mw = aldoreEmperorAcrossFrom(makeForward("A", "Fire", 5, 20000), makeForward("B", "Fire", 5, 20000));
			assertEquals(Set.of(7000, 8000), Set.copyOf(mw.p1ForwardDamage));
		}
	}

	@Test
	void theCpuAimsTwoHitsAtTheForwardTheyBreakTogether() {
		for (int run = 0; run < 8; run++) {
			MainWindow mw = aldoreEmperorAcrossFrom(makeForward("A", "Fire", 5, 20000), makeForward("B", "Fire", 5, 15000),
					makeForward("C", "Fire", 5, 20000));
			assertEquals(Set.of("A", "C"), namesOf(mw.p1ForwardCards));
			assertEquals(List.of(0, 0), mw.p1ForwardDamage);
		}
	}

	@Test
	void theCpuDoesNotAimTwoHitsAtAForwardOneBreaks() {
		for (int run = 0; run < 8; run++) {
			// 7000 damage breaks either; 8000 breaks either too, and one of each is both.
			MainWindow mw = aldoreEmperorAcrossFrom(makeForward("A", "Fire", 5, 7000), makeForward("B", "Fire", 4, 6000));
			assertEquals(List.of(), mw.p1ForwardCards);
			// The break reaches only the cheap one, so the damage goes to the other, smaller as it is.
			mw = aldoreEmperorAcrossFrom(makeForward("Cheap", "Fire", 3, 7000), makeForward("Dear", "Fire", 5, 6000));
			assertEquals(List.of(), mw.p1ForwardCards);
		}
	}

	private static CardData rydiaTheSummoner() {
		return dealt("Rydia", "Earth", "Backup", 6, 0, "Summoner", "IV",
				"《Dull》: Choose 1 Summon. If it deals damage to a Forward this turn, the damage increases by 1000 instead.");
	}

	/** P2, played by the CPU with Rydia beside it, puts a Summon of {@code text} on the Stack; both sides then pass. */
	private static MainWindow cpuCastsBesideRydia(String text, CardData own, CardData... foes) {
		MainWindow mw = p2MainPhase();
		mw.opponent = new ComputerPlayer(mw);
		for (CardData f : foes) placeP1Forward(mw, f);
		if (own != null) placeP2Forward(mw, own);
		placeBackup(mw, rydiaTheSummoner(), false);
		CardData summon = dealt("Ifrit", "Fire", "Summon", 3, 0, null, null, text);
		mw.gameState.getIdentity().put(summon, false);
		mw.showSummonOnStack(summon, false);
		resolveStack(mw);
		return mw;
	}

	@Test
	void theCpuAddsToItsSummonOnlyWhereThatBreaksAForward() {
		String text = "Choose 1 Forward opponent controls. Deal it 5000 damage.";
		for (int power : new int[] {5000, 6000, 7000}) {
			MainWindow mw = cpuCastsBesideRydia(text, null, makeForward("Foe", "Fire", 3, power));
			assertEquals(power <= 6000 ? 0 : 1, mw.p1ForwardCards.size());
			assertEquals(power == 6000 ? CardState.DULL : CardState.ACTIVE, mw.p2BackupStates[0], "power " + power);
		}
	}

	@Test
	void theCpuAimsItsSummonAtWhatRydiaLetsItBreak() {
		for (int run = 0; run < 8; run++) {
			MainWindow mw = cpuCastsBesideRydia("Choose 1 Forward opponent controls. Deal it 5000 damage.", null,
					makeForward("Small", "Fire", 1, 3000), makeForward("Big", "Fire", 4, 6000), makeForward("Huge", "Fire", 6, 9000));
			assertEquals(Set.of("Small", "Huge"), namesOf(mw.p1ForwardCards));
		}
	}

	@Test
	void theCpuDoesNotAddToASummonThatCostsItMore() {
		CardData foe = makeForward("Foe", "Fire", 2, 6000);
		String all = "Deal 5000 damage to all the Forwards.", theirs = "Deal 5000 damage to all the Forwards opponent controls.";
		assertEquals(1, cpuCastsBesideRydia(all, makeForward("Mine", "Fire", 4, 6000), foe).p1ForwardCards.size());
		assertEquals(0, cpuCastsBesideRydia(all, makeForward("Mine", "Fire", 4, 7000), foe).p1ForwardCards.size());
		assertEquals(0, cpuCastsBesideRydia(theirs, makeForward("Mine", "Fire", 4, 6000), foe).p1ForwardCards.size());
	}

	@Test
	void theCpuLeavesYourSummonAlone() {
		MainWindow mw = p2MainPhase();
		mw.opponent = new ComputerPlayer(mw);
		placeP1Forward(mw, makeForward("Foe", "Fire", 3, 6000));
		placeBackup(mw, rydiaTheSummoner(), false);
		CardData summon = dealt("Ifrit", "Fire", "Summon", 3, 0, null, null, "Deal 5000 damage to all the Forwards.");
		mw.gameState.getIdentity().put(summon, true);
		mw.showSummonOnStack(summon, true);
		resolveStack(mw);
		assertEquals(List.of(5000), mw.p1ForwardDamage);
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
	}

	// =========================================================================================
	// Which options of a menu the CPU takes. (Board behaviour.) Among the options that harm P1's
	// cards, the ones that take the most off the field, a break ahead of a return to hand (30-117R
	// Tidus, 27-011C Jecht, 13-122H Aldore Emperor); damage that breaks nothing only when no other
	// option is any use (25-008C Security Officer); and anything else in printed order (10-136S
	// Shantotto). A break of a dull Forward needs one dull before the menu is declared (27-028H
	// Seymour), and an option printed twice may be taken twice (20-003H Ifrit).
	// =========================================================================================

	/** P2 plays a card of {@code text}, whose name is {@code name}, across from {@code foes}. */
	private static MainWindow cpuPlaysMenu(String name, String text, CardData... foes) {
		MainWindow mw = p2MainPhase();
		for (CardData f : foes) placeP1Forward(mw, f);
		p2Enters(mw, dealt(name, "Fire", "Forward", 4, 9000, null, null, text));
		return mw;
	}

	@Test
	void theCpuTakesTheAldoreEmperorOptionThatBreaksSomething() {
		MainWindow mw = cpuPlaysMenu("Aldore Emperor", ALDORE_EMPEROR, makeForward("Foe", "Fire", 5, 8000));
		assertEquals(List.of(), mw.p1ForwardCards, "8000 damage, not the 7000 printed first");
		for (int run = 0; run < 8; run++) {
			mw = aldoreEmperorAcrossFrom(makeForward("Foe", "Fire", 5, 8000), makeForward("Cheap", "Fire", 3, 7500));
			assertEquals(List.of(), mw.p1ForwardCards, "the break and the 8000, not the 7000 and the break");
		}
	}

	@Test
	void theCpuBreaksRatherThanReturnsWhereTidusCan() {
		String text = "When Tidus enters the field, select 1 of the 2 following actions.[[br]]\"Choose 1 Forward opponent controls. "
				+ "Return it to its owner's hand.\"[[br]]\"Choose 1 Forward opponent controls. Deal it 8000 damage.\"";
		CardData foe = makeForward("Foe", "Fire", 5, 8000);
		MainWindow mw = cpuPlaysMenu("Tidus", text, foe);
		assertEquals(List.of(foe), mw.gameState.getP1BreakZone());
		foe = makeForward("Foe", "Fire", 5, 9000);
		mw = cpuPlaysMenu("Tidus", text, foe);
		assertEquals(List.of(foe), mw.gameState.getP1Hand());
		// Returning something dear is worth more than breaking something slight, and that is what it returns.
		for (int run = 0; run < 8; run++) {
			foe = makeForward("Dear", "Fire", 7, 10000);
			mw = cpuPlaysMenu("Tidus", text, makeForward("Slight", "Fire", 1, 3000), foe);
			assertEquals(List.of(foe), mw.gameState.getP1Hand());
		}
	}

	@Test
	void theCpuCountsWhatJechtsDamageToAllWouldBreak() {
		String text = "When Jecht enters the field, select 1 of the 2 following actions.[[br]]\"Choose 1 Forward. Deal it 8000 "
				+ "damage.\"[[br]]\"Deal 5000 damage to all the Forwards opponent controls.\"";
		MainWindow mw = cpuPlaysMenu("Jecht", text, makeForward("A", "Fire", 2, 5000), makeForward("B", "Fire", 2, 5000),
				makeForward("C", "Fire", 2, 4000));
		assertEquals(List.of(), mw.p1ForwardCards);
		mw = cpuPlaysMenu("Jecht", text, makeForward("A", "Fire", 2, 5000), makeForward("B", "Fire", 6, 8000));
		assertEquals(Set.of("A"), namesOf(mw.p1ForwardCards));
	}

	@Test
	void theCpuDrawsRatherThanDamagesForNothing() {
		String text = "When Security Officer enters the field, select 1 of the 2 following actions.[[br]]\"Choose 1 Forward opponent "
				+ "controls. Deal it 5000 damage.\"[[br]]\"Draw 1 card.\"";
		for (int power : new int[] {5000, 9000}) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Fire", 5, power));
			CardData top = makeForward("Top", "Fire", 1, 1000);
			mw.gameState.getIdentity().put(top, false);
			mw.gameState.getP2MainDeck().addFirst(top);
			p2Enters(mw, dealt("Security Officer", "Fire", "Backup", 3, 0, null, "VII", text));
			assertEquals(power == 5000 ? 0 : 1, mw.p1ForwardCards.size());
			assertEquals(power == 5000 ? List.of() : List.of(top), mw.gameState.getP2Hand());
		}
	}

	@Test
	void theCpuStillPlaysItsOwnCardForShantotto() {
		MainWindow mw = p2MainPhase();
		CardData back = makeForward("Back", "Earth", 3, 7000);
		buryP2(mw, back);
		placeP1Forward(mw, makeForward("Foe", "Fire", 3, 7000));
		p2Enters(mw, dealt("Shantotto", "Earth", "Forward", 9, 9000, "Mage", "XI", "When Shantotto enters the field, select 1 of the "
				+ "2 following actions.[[br]]\"Choose 1 Character of cost 3 or less in your Break Zone. Play it onto the field.\""
				+ "[[br]]\"Choose 1 Character of cost 3 or less opponent controls. Break it.\""));
		assertTrue(mw.p2ForwardCards.contains(back));
		assertEquals(1, mw.p1ForwardCards.size());
	}

	private static final String SEYMOUR_27_028H = "When Seymour enters the field, select up to 2 of the 4 following actions."
			+ "[[br]]\"Choose 1 dull Forward. Break it.\"[[br]]\"Choose up to 2 Characters. Dull them and Freeze them.\"[[br]]"
			+ "\"During this turn, the cost required to cast your next Summon is reduced by 4.\"[[br]]\"Your opponent discards 1 "
			+ "card.\"";

	/** P2 plays Seymour across from {@code foes}, with one card in P1's hand. */
	private static MainWindow cpuPlaysSeymour(boolean firstIsDull, CardData... foes) {
		MainWindow mw = p2MainPhase();
		for (CardData f : foes) placeP1Forward(mw, f);
		if (firstIsDull) mw.p1ForwardStates.set(0, CardState.DULL);
		CardData held = makeForward("Held", "Fire", 2, 5000);
		mw.gameState.getIdentity().put(held, true);
		mw.gameState.getP1Hand().add(held);
		p2Enters(mw, dealt("Seymour", "Ice", "Forward", 5, 9000, "Summoner", "X", SEYMOUR_27_028H));
		return mw;
	}

	@Test
	void theCpuBreaksADullForwardWithSeymourAndDullsAnother() {
		for (int run = 0; run < 8; run++) {
			MainWindow mw = cpuPlaysSeymour(true, makeForward("Dull", "Fire", 5, 9000), makeForward("Active", "Fire", 6, 9000));
			assertEquals(Set.of("Active"), namesOf(mw.p1ForwardCards));
			assertEquals(List.of(CardState.DULL), mw.p1ForwardStates);
			assertEquals(List.of(true), mw.p1ForwardFrozen);
			assertEquals(1, mw.gameState.getP1Hand().size());
		}
	}

	@Test
	void theCpuHasP1DiscardWhereSeymourFindsNothingDullToBreak() {
		MainWindow mw = cpuPlaysSeymour(false, makeForward("Active", "Fire", 6, 9000));
		assertEquals(Set.of("Active"), namesOf(mw.p1ForwardCards));
		assertEquals(List.of(CardState.DULL), mw.p1ForwardStates);
		assertEquals(List.of(), mw.gameState.getP1Hand());
	}

	/** P2, with {@code fire} Fire Backups and a Forward of its own, casts 20-003H Ifrit across from {@code foes}. */
	private static MainWindow cpuCastsIfrit(int fire, CardData... foes) {
		MainWindow mw = p2MainPhase();
		mw.opponent = new ComputerPlayer(mw);
		for (CardData f : foes) placeP1Forward(mw, f);
		placeP2Forward(mw, makeForward("Mine", "Water", 5, 5000));
		for (int i = 0; i < fire; i++) placeBackup(mw, dealt("Fire " + i, "Fire", "Backup", 2, 0, null, null, ""), false);
		CardData ifrit = dealt("Ifrit", "Fire", "Summon", 1, 0, null, null, "Select 1 of the 2 following actions. If you control 5 "
				+ "or more Fire Characters, select up to 2 of the 2 following actions instead.[[br]]\"Choose 1 Forward. Deal it 5000 "
				+ "damage.\"[[br]]\"Choose 1 Forward. Deal it 5000 damage.\"");
		mw.gameState.getIdentity().put(ifrit, false);
		mw.showSummonOnStack(ifrit, false);
		resolveStack(mw);
		assertEquals(Set.of("Mine"), namesOf(mw.p2ForwardCards), "never its own");
		return mw;
	}

	@Test
	void theCpuTakesBothOfIfritsOptions() {
		assertEquals(List.of(5000), cpuCastsIfrit(4, makeForward("Foe", "Fire", 5, 10000)).p1ForwardDamage);
		assertEquals(List.of(), cpuCastsIfrit(5, makeForward("Foe", "Fire", 5, 10000)).p1ForwardCards);
		assertEquals(List.of(), cpuCastsIfrit(5, makeForward("Foe", "Fire", 5, 5000)).p1ForwardCards);
		for (int run = 0; run < 8; run++)
			assertEquals(Set.of("Huge"), namesOf(cpuCastsIfrit(5, makeForward("A", "Fire", 3, 5000),
					makeForward("Huge", "Fire", 6, 12000), makeForward("B", "Fire", 2, 4000)).p1ForwardCards));
	}

	// =========================================================================================
	// Opus 12 sweep. (Board behaviour.) Searches: two of one name with different costs (12-033R
	// Snow) and one from each of two kinds (12-126R Gawain). A play from hand whose cost is counted
	// off one kind of card (12-032R The Crystal Exarch, 26-014L Faris), and a party of any Element
	// for the turn only (12-047C Chocobo). In the CPU's hands: an ability granted to what is chosen
	// (12-013C Ninja, 12-057C Machinist), an Element given to it (12-021R Necron), Backups dulled for
	// damage (12-010C Warrior), a break gated on cost (12-124L Thancred), and a menu with an option
	// that breaks something (12-113C Leon, 12-116L Locke).
	// =========================================================================================

	private static final String SNOW_12_033R = "When Snow enters the field, you may search for 2 Card Name Serah, each with a "
			+ "different cost, and add them to your hand (Snow cannot search for 1 card).";

	private static List<CardData> snowFinds(CardData... deck) {
		MainWindow mw = p2MainPhase();
		mw.gameState.getP2Hand().clear();
		stackP2Deck(mw, deck);
		p2Enters(mw, dealt("Snow", "Ice", "Forward", 6, 7000, "L'Cie", "XIII", SNOW_12_033R));
		return mw.gameState.getP2Hand();
	}

	@Test
	void snowFindsTwoSerahsOfDifferentCostsOrNone() {
		CardData serah2 = makeForward("Serah", "Ice", 2, 5000), alsoTwo = makeForward("Serah", "Ice", 2, 5000);
		CardData serah3 = makeForward("Serah", "Ice", 3, 7000), other = makeForward("Other", "Ice", 4, 7000);
		List<CardData> found = snowFinds(other, serah2, alsoTwo, serah3);
		assertEquals(2, found.size());
		assertEquals(Set.of("Serah"), namesOf(found));
		assertNotEquals(found.get(0).cost(), found.get(1).cost());
		assertEquals(List.of(), snowFinds(other, serah2, alsoTwo), "one cost is not two");
		assertEquals(List.of(), snowFinds(other, serah3), "she cannot be searched for alone");
	}

	private static final String GAWAIN_12_126R = "When Gawain enters the field, you may search for up to 1 Fire Job Knight other "
			+ "than Card Name Gawain and up to 1 Water Job Knight other than Card Name Gawain and add them to your hand.";

	private static Set<String> gawainFinds(CardData... deck) {
		MainWindow mw = p2MainPhase();
		mw.gameState.getP2Hand().clear();
		stackP2Deck(mw, deck);
		p2Enters(mw, dealt("Gawain", "Water/Fire", "Forward", 4, 5000, "Knight", "FFL", GAWAIN_12_126R));
		return namesOf(mw.gameState.getP2Hand());
	}

	@Test
	void gawainFindsAFireKnightAndAWaterKnightButNoGawain() {
		CardData gawain = jobCard("Gawain", "Fire", "Forward", 4, "Knight"), ice = jobCard("Ice", "Ice", "Forward", 1, "Knight");
		CardData fire = jobCard("Fire", "Fire", "Forward", 1, "Knight"), water = jobCard("Water", "Water", "Backup", 1, "Knight");
		CardData noKnight = makeForward("None", "Fire", 1, 5000);
		assertEquals(Set.of("Fire", "Water"), gawainFinds(noKnight, gawain, ice, fire, water));
		assertEquals(Set.of("Water"), gawainFinds(noKnight, gawain, ice, water));
		assertEquals(Set.of("Fire"), gawainFinds(noKnight, gawain, ice, fire));
	}

	@Test
	void aSearchForTwoKindsReadsBothHalvesOrNeither() {
		assertNotNull(ActionResolverSearch.tryParseDualSearchAddToHand(
				"search for up to 1 Fire Job Knight and up to 1 Water Job Knight and add them to your hand.", null, 0));
		assertNull(ActionResolverSearch.tryParseDualSearchAddToHand("search for up to 1 Job Summoner and up to 1 Summon that don't "
				+ "share Elements, and add them to your hand.", null, 0), "19-068R Rydia's pair is constrained together");
	}

	private static final String EXARCH_12_032R = "At the beginning of Main Phase 2 during each of your turns, you may play 1 Forward "
			+ "of cost equal to or less than the number of Ice Backups you control from your hand onto the field.";
	private static final String FARIS_26_014L = "At the beginning of the Attack Phase during each of your turns, you may play 1 Fire "
			+ "or Water Forward of cost equal to or less than the number of Backups you control from your hand onto the field.";

	/** P2 with two Ice Backups, a Fire one and an Ice Forward beside {@code card}, holding Forwards of cost 2 to 5. */
	private static MainWindow countingBackups(CardData card) {
		MainWindow mw = p2MainPhase();
		mw.gameState.getP2Hand().clear();
		placeP2Forward(mw, card);
		placeP2Forward(mw, makeForward("Ice Forward", "Ice", 1, 5000));
		for (String e : List.of("Ice", "Ice", "Fire")) placeBackup(mw, dealt("Backup", e, "Backup", 2, 0, null, null, ""), false);
		for (int cost = 2; cost <= 5; cost++) giveP2Hand(mw, makeForward("Cost " + cost, "Fire", cost, 1000 * cost));
		return mw;
	}

	@Test
	void theCrystalExarchCountsIceBackupsAndNothingElse() {
		MainWindow mw = countingBackups(dealt("The Crystal Exarch", "Ice", "Forward", 4, 7000, "Overseer", "XIV", EXARCH_12_032R));
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase2(false);
		resolveStack(mw);
		assertEquals(Set.of("The Crystal Exarch", "Ice Forward", "Cost 2"), namesOf(mw.p2ForwardCards));
	}

	@Test
	void farisCountsBackupsOfAnyElement() {
		MainWindow mw = countingBackups(dealt("Faris", "Fire/Water", "Forward", 4, 8000, null, "V", FARIS_26_014L));
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfAttackPhase(false);
		resolveStack(mw);
		assertEquals(Set.of("Faris", "Ice Forward", "Cost 3"), namesOf(mw.p2ForwardCards));
	}

	@Test
	void aCountedCostThatCannotBeReadPlaysNothing() {
		assertNull(ActionResolverHand.bestPlayableFromHand("Play 1 Forward of cost equal to or less than the number of dull Ice "
				+ "Backups you control from your hand onto the field.", 0));
	}

	private static final String CHOCOBO_12_047C = "When Chocobo enters the field, the Forwards you control can form a party with "
			+ "Forwards of any Element this turn.[[br]]《Dull》: The Forwards you control can form a party with Forwards of any "
			+ "Element this turn.";

	@Test
	void chocoboLetsForwardsPartyForTheTurnOnly() {
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, makeForward("Fire", "Fire", 2, 5000));
		placeP2Forward(mw, makeForward("Ice", "Ice", 2, 5000));
		CardData chocobo = dealt("Chocobo", "Wind", "Backup", 2, 0, "Standard Unit", null, CHOCOBO_12_047C);
		placeBackup(mw, chocobo, false);
		assertFalse(mw.canFormValidParty(false, List.of(0, 1)), "standing there grants nothing");
		assertFalse(chocobo.canFormPartyAnyElement());
		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(chocobo, false);
		resolveStack(mw);
		assertTrue(mw.canFormValidParty(false, List.of(0, 1)));
	}

	@Test
	void anAbilityGrantedToTheChosenForwardIsAHelpAndACurseIsNot() {
		for (String help : List.of("When this Forward attacks, choose 1 Forward. Deal it 5000 damage.",
				"《Dull》: Choose 1 Forward. Deal it 4000 damage.", "When this Forward deals battle damage to a Forward, break that Forward.",
				"This Forward cannot be broken.", "This Forward can attack twice in the same turn."))
			assertTrue(ActionResolver.chooseEffectBenefitsTarget("Choose 1 Forward. It gains \"" + help + "\" until the end of the turn."), help);
		for (String curse : List.of("This Forward cannot attack or block.", "When this Forward is dealt damage, break this Forward.",
				"At the end of each of your turns, break this Forward."))
			assertFalse(ActionResolver.chooseEffectBenefitsTarget("Choose 1 Forward. It gains \"" + curse + "\" until the end of the turn."), curse);
		assertFalse(ActionResolver.chooseEffectBenefitsTarget("Choose 1 Forward. Deal it 3000 damage. It gains \"This Forward cannot be "
				+ "blocked.\" until the end of the turn."), "what is done to the pick itself still counts");
	}

	@Test
	void theCpuGivesNinjasAttackTriggerToItsOwnForward() {
		for (int run = 0; run < 8; run++) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Fire", 5, 20000));
			CardData own = makeForward("Own", "Fire", 2, 5000);
			placeP2Forward(mw, own);
			p2Enters(mw, dealt("Ninja", "Fire", "Backup", 2, 0, "Standard Unit", null, "When Ninja enters the field, choose 1 Forward. "
					+ "It gains \"When this Forward attacks, choose 1 Forward. Deal it 5000 damage.\" until the end of the turn."));
			mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(own, false);
			resolveStack(mw);
			assertEquals(List.of(5000), mw.p1ForwardDamage);
		}
	}

	@Test
	void theCpuGivesMachinistsAbilityToItsOwnForwards() {
		MainWindow mw = p2MainPhase();
		CardData foe = makeForward("Foe", "Fire", 5, 20000), own = makeForward("Own", "Fire", 2, 5000);
		placeP1Forward(mw, foe);
		placeP2Forward(mw, own);
		p2Enters(mw, dealt("Machinist", "Earth", "Backup", 2, 0, "Standard Unit", null, "When Machinist enters the field, choose up to 2 "
				+ "Forwards. Until the end of the turn, they gain \"《Dull》: Choose 1 Forward. Deal it 4000 damage.\""));
		assertEquals(1, mw.autoAbilityTriggers.abilityCatalogue(own, false).size());
		assertEquals(0, mw.autoAbilityTriggers.abilityCatalogue(foe, true).size());
	}

	@Test
	void theCpuTurnsACardDarkThatIsNotYet() {
		String text = "When Necron enters the field, choose 1 Character other than Necron you control. Its Element becomes Dark. "
				+ "(This effect does not end at the end of the turn.)";
		for (int run = 0; run < 8; run++) {
			MainWindow mw = p2MainPhase();
			CardData dark = makeForward("Dark", "Dark", 6, 9000), fire = makeForward("Fire", "Fire", 1, 2000);
			CardData backup = dealt("Backup", "Fire", "Backup", 2, 0, null, null, "");
			placeP2Forward(mw, dark);
			placeP2Forward(mw, fire);
			placeBackup(mw, backup, false);
			p2Enters(mw, dealt("Necron", "Ice", "Forward", 5, 9000, "Necron", "IX", text));
			assertEquals(List.of("Dark"), mw.effectiveElements(fire));
			assertEquals(List.of("Fire"), mw.effectiveElements(backup), "a Backup keeps the Element it pays with");
		}
	}

	/** How many of P2's three Backups are dull once Warrior has entered across from {@code foes}. */
	private static int dulledForWarrior(MainWindow mw, CardData... foes) {
		for (CardData f : foes) placeP1Forward(mw, f);
		for (int i = 0; i < 3; i++) placeBackup(mw, dealt("Backup " + i, "Fire", "Backup", 2, 0, null, null, ""), false);
		p2Enters(mw, dealt("Warrior", "Fire", "Forward", 3, 7000, "Standard Unit", "XIV", "When Warrior enters the field, you may dull "
				+ "any number of active Backups you control. When you do so, choose 1 Forward. Deal it 3000 damage for each Backup you "
				+ "dulled due to this ability."));
		return (int) Arrays.stream(mw.p2BackupStates).filter(s -> s == CardState.DULL).count();
	}

	@Test
	void theCpuDullsOnlyTheBackupsWarriorsDamageNeeds() {
		MainWindow mw = p2MainPhase();
		assertEquals(2, dulledForWarrior(mw, makeForward("Six", "Fire", 3, 6000)));
		assertEquals(Set.of(), namesOf(mw.p1ForwardCards));

		mw = p2MainPhase();
		assertEquals(3, dulledForWarrior(mw, makeForward("Three", "Fire", 2, 3000), makeForward("Nine", "Fire", 5, 9000)),
				"the dearest it can break is worth the third");
		assertEquals(Set.of("Three"), namesOf(mw.p1ForwardCards));

		mw = p2MainPhase();
		assertEquals(0, dulledForWarrior(mw, makeForward("Ten", "Fire", 5, 10000)), "damage that breaks nothing buys nothing");
	}

	@Test
	void theCpuBreaksTheDearestForwardThancredReaches() {
		for (int run = 0; run < 8; run++) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("One", "Fire", 1, 9000));
			placeP1Forward(mw, makeForward("Two", "Fire", 2, 5000));
			placeP1Forward(mw, makeForward("Three", "Fire", 3, 7000));
			placeBackup(mw, dealt("Backup", "Lightning", "Backup", 2, 0, null, null, ""), false);
			CardData thancred = dealt("Thancred", "Lightning/Water", "Forward", 7, 8000, null, "XIV", "When Thancred attacks, choose 1 active "
					+ "Forward opponent controls. If its cost is equal to or less than the number of Lightning Forwards and/or Lightning "
					+ "Backups you control, break it.");
			placeP2Forward(mw, thancred);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(thancred, false);
			resolveStack(mw);
			assertEquals(Set.of("One", "Three"), namesOf(mw.p1ForwardCards));
		}
	}

	private static final String LEON_12_113C = "When Leon enters the field, select 1 of the 2 following actions.[[br]]\"Choose 1 Forward. "
			+ "Dull it or Freeze it.\"[[br]]\"Choose 1 Forward. Deal it 3000 damage.\"";

	@Test
	void theCpuBreaksAForwardWithAMenuRatherThanDullIt() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Weak", "Fire", 2, 3000));
		p2Enters(mw, dealt("Leon", "Fire/Ice", "Forward", 2, 7000, null, "II", LEON_12_113C));
		assertEquals(List.of(), mw.p1ForwardCards);

		mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Strong", "Fire", 5, 9000));
		p2Enters(mw, dealt("Leon", "Fire/Ice", "Forward", 2, 7000, null, "II", LEON_12_113C));
		assertEquals(List.of(CardState.DULL), mw.p1ForwardStates, "damage that breaks nothing is worth less than the dull");
	}

	@Test
	void theCpuTakesBothOfLockesBreaksOverHisDull() {
		MainWindow mw = p2MainPhase();
		mw.gameState.getP1Hand().clear();
		placeP1Forward(mw, makeForward("Six", "Fire", 6, 9000));
		CardData monster = dealt("Monster", "Fire", "Monster", 2, 0, null, null, "");
		mw.gameState.getIdentity().put(monster, true);
		mw.placeCardInMonsterZone(monster);
		p2Enters(mw, dealt("Locke", "Ice/Wind", "Forward", 8, 9000, null, "VI", "When Locke enters the field, select up to 2 of the 4 "
				+ "following actions. \"Your opponent discards 1 card.\" \"Choose up to 2 Characters. Dull them and Freeze them.\" "
				+ "\"Choose 1 Forward of cost 6 or more. Break it.\" \"Choose 1 Monster. Break it.\""));
		assertEquals(List.of(), mw.p1ForwardCards);
		assertEquals(List.of(), mw.p1MonsterCards);
	}

	// =========================================================================================
	// Opus 11 sweep. (Board behaviour.) Searches: a name or a type (11-053H Doned) and a Job within
	// a Category (11-058H Bel Dat). Windows and costs: an opponent's Attack Phase (11-028R Edward), a
	// use limit behind a delayed trigger (11-044H Warrior of Light), a play gated on what the cost
	// removed (11-089C Gadgeteer), and Summons priced by a Forward (11-123R Yunalesca). A card that
	// means itself (11-012C Mootie, 11-075C Biran), and a Forward held only while its taker stands
	// (11-134S Don Corneo). In the CPU's hands: counters and damage aimed where they finish a
	// Forward (11-025H Orphan, 11-037L Barthandelus), and a deck not spent to its last cards.
	// =========================================================================================

	private static final String DONED_11_053H = "When Doned enters the field, you may search for 1 Card Name Marche or Monster and "
			+ "add it to your hand.";

	private static Set<String> donedFinds(CardData... deck) {
		MainWindow mw = p2MainPhase();
		mw.gameState.getP2Hand().clear();
		stackP2Deck(mw, deck);
		p2Enters(mw, dealt("Doned", "Wind", "Backup", 4, 0, "Clan Leader", "FFTA", DONED_11_053H));
		return namesOf(mw.gameState.getP2Hand());
	}

	@Test
	void donedFindsMarcheOfAnyTypeOrAnyMonster() {
		CardData other = makeForward("Other", "Fire", 1, 5000), marche = makeForward("Marche", "Fire", 1, 5000);
		assertEquals(Set.of("Marche"), donedFinds(other, marche));
		assertEquals(Set.of("Monster"), donedFinds(other, dealt("Monster", "Fire", "Monster", 1, 0, null, null, "")));
		assertEquals(Set.of(), donedFinds(other));
	}

	@Test
	void belDatFindsOnlyAStandardUnitOfItsCategory() {
		String text = "When Bel Dat enters the field, you may search 1 Job Standard Unit Category FFCC Forward and add it to your hand.";
		MainWindow mw = p2MainPhase();
		mw.gameState.getP2Hand().clear();
		stackP2Deck(mw, dealt("Category", "Fire", "Forward", 1, 5000, "Thief", "FFCC", ""),
				dealt("Job", "Fire", "Forward", 1, 5000, "Standard Unit", "XIV", ""),
				dealt("Both", "Fire", "Forward", 1, 5000, "Standard Unit", "FFCC", ""));
		p2Enters(mw, dealt("Bel Dat", "Wind", "Forward", 4, 8000, "Thief", "FFCC", text));
		assertEquals(Set.of("Both"), namesOf(mw.gameState.getP2Hand()));
	}

	private static final String EDWARD_11_028R = "During your opponent's Attack Phase, when a Forward you control is put from the "
			+ "field into the Break Zone, your opponent discards 1 card from their hand.";

	/** P1's hand size once a P2 Forward has broken beside Edward in {@code player}'s {@code phase}. */
	private static int p1HandAfterBreakBesideEdward(GameState.Player player, GameState.GamePhase phase) {
		MainWindow mw = new MainWindow();
		advanceTo(mw, player, phase);
		mw.gameState.getP1Hand().clear();
		CardData held = makeForward("Held", "Fire", 1, 1000);
		mw.gameState.getIdentity().put(held, true);
		mw.gameState.getP1Hand().add(held);
		placeBackup(mw, dealt("Edward", "Ice", "Backup", 4, 0, "King", "IV", EDWARD_11_028R), false);
		placeP2Forward(mw, makeForward("Broken", "Fire", 1, 1000));
		mw.breakP2Forward(0);
		resolveStack(mw);
		return mw.gameState.getP1Hand().size();
	}

	@Test
	void edwardAnswersOnlyInTheOpponentsAttackPhase() {
		assertEquals(0, p1HandAfterBreakBesideEdward(GameState.Player.P1, GameState.GamePhase.ATTACK));
		assertEquals(1, p1HandAfterBreakBesideEdward(GameState.Player.P1, GameState.GamePhase.MAIN_1));
		assertEquals(1, p1HandAfterBreakBesideEdward(GameState.Player.P2, GameState.GamePhase.ATTACK));
	}

	private static final String WARRIOR_11_044H = "《0》: Choose 1 Forward other than Warrior of Light. It gains +2000 power until the "
			+ "end of the turn. During this turn, when that Forward is put from the field into the Break Zone, Warrior of Light deals "
			+ "you 1 point of damage. You can only use this ability once per turn.";

	@Test
	void warriorOfLightIsHurtOnlyWhenHisPickIsBrokenAndOnlyThisTurn() {
		for (boolean nextTurn : new boolean[] {false, true}) {
			MainWindow mw = p2MainPhase();
			CardData warrior = dealt("Warrior of Light", "Wind", "Forward", 3, 7000, "Warrior of Light", "I", WARRIOR_11_044H);
			placeP2Forward(mw, warrior);
			placeP2Forward(mw, makeForward("Pick", "Fire", 1, 5000));
			stackP2Deck(mw, makeForward("Damage 1", "Fire", 1, 1000), makeForward("Damage 2", "Fire", 1, 1000));
			int before = mw.gameState.getP2DamageZone().size();
			assertTrue(p2Uses(mw, warrior, 0));
			assertEquals(7000, mw.effectiveP2ForwardPower(1));
			assertEquals(before, mw.gameState.getP2DamageZone().size(), "nothing is dealt as it resolves");
			assertFalse(p2CanUse(mw, warrior, 0), "once per turn");
			if (nextTurn) mw.turnPhases().runEndPhase(false, () -> { });
			mw.breakP2Forward(1);
			resolveStack(mw);
			assertEquals(before + (nextTurn ? 0 : 1), mw.gameState.getP2DamageZone().size());
		}
	}

	@Test
	void biranResistsTheOpponentsDullForTheTurnOnly() {
		MainWindow mw = p2MainPhase();
		CardData biran = dealt("Biran", "Earth", "Forward", 3, 7000, "Ronso", "PICTLOGICA", "《0》: Until the end of the turn, Biran gains "
				+ "Brave and \"Biran cannot become dull by your opponent's Summons or abilities.\"");
		placeP2Forward(mw, biran);
		assertTrue(p2Uses(mw, biran, 0));
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE));
		Consumer<GameContext> dullTheirs = ActionResolver.parse("Dull all the Forwards opponent controls.", null);
		dullTheirs.accept(mw.buildGameContext(true));
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0));
		mw.turnPhases().runEndPhase(false, () -> { });
		assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE));
		dullTheirs.accept(mw.buildGameContext(true));
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0));
	}

	private static final String GADGETEER_11_089C = "《Dull》, remove Gadgeteer and 1 Backup from the game: Choose 1 Backup in your Break "
			+ "Zone. If its cost is equal to the total cost of the 2 cards removed from the game, play it onto the field. You can only "
			+ "use this ability during your turn.";

	/** The Backups P2 has once Gadgeteer (cost 2) and a cost-1 Backup have been removed for {@code buried}. */
	private static List<String> gadgeteerPlays(CardData... buried) {
		MainWindow mw = p2MainPhase();
		CardData gadgeteer = dealt("Gadgeteer", "Lightning", "Backup", 2, 0, "Standard Unit", "FFTA", GADGETEER_11_089C);
		placeBackup(mw, gadgeteer, false);
		buryP2(mw, buried);
		assertFalse(p2CanUse(mw, gadgeteer, 0), "he is not the 1 Backup removed with him");
		placeBackup(mw, jobCard("Other", "Fire", "Backup", 1, null), false);
		assertTrue(p2CanUse(mw, gadgeteer, 0));
		assertTrue(p2Uses(mw, gadgeteer, 0));
		return Arrays.stream(mw.p2BackupCards).filter(Objects::nonNull).map(CardData::name).toList();
	}

	@Test
	void gadgeteerPlaysABackupOfExactlyTheRemovedCost() {
		CardData five = jobCard("Five", "Fire", "Backup", 5, null), three = jobCard("Three", "Fire", "Backup", 3, null);
		assertEquals(List.of("Three"), gadgeteerPlays(five, three), "the CPU takes the one that is played");
		assertEquals(List.of(), gadgeteerPlays(jobCard("Five", "Fire", "Backup", 5, null)));
	}

	@Test
	void meiaIsLiftedByAWarriorOfLightForwardOrALightOne() {
		String text = "If you control a Job Warrior of Light Forward or Light Forward, Meia gains +2000 power.";
		for (CardData ally : List.of(jobCard("Warrior", "Fire", "Forward", 1, "Warrior of Light"), makeForward("Light", "Light", 1, 5000))) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, dealt("Meia", "Lightning", "Forward", 3, 7000, "Witch", "MOBIUS", text));
			placeBackup(mw, jobCard("Backup", "Fire", "Backup", 1, "Warrior of Light"), false);
			placeP2Forward(mw, makeForward("Neither", "Fire", 1, 5000));
			assertEquals(7000, mw.effectiveP2ForwardPower(0));
			placeP2Forward(mw, ally);
			assertEquals(9000, mw.effectiveP2ForwardPower(0), ally.name());
		}
	}

	@Test
	void yunalescaPricesSummonsAndNotHerself() {
		CardData yunalesca = dealt("Yunalesca", "Water", "Forward", 4, 8000, "Summoner", "MOBIUS", "The cost required to cast your Summons is "
				+ "reduced by 1 for each Job Summoner Forward you control (it cannot become 0).");
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, jobCard("Summoner", "Fire", "Forward", 1, "Summoner"));
		assertEquals(4, mw.castCostFor(yunalesca, false));
		assertEquals(5, mw.castCostFor(summonOf("Summon", 5), false));
		placeP2Forward(mw, yunalesca);
		assertEquals(3, mw.castCostFor(summonOf("Summon", 5), false), "the Summoner and Yunalesca herself");
		assertEquals(1, mw.castCostFor(summonOf("Cheap", 1), false), "it cannot become 0");
	}

	@Test
	void eachOfTwoMootiesActivatesHerself() {
		String text = "When you cast a Card Name Bahamut, activate Mootie.";
		MainWindow mw = p2MainPhase();
		for (int i = 0; i < 2; i++) {
			placeBackup(mw, dealt("Mootie", "Fire", "Backup", 3, 0, "Eidolon", "FFL", text), false);
			mw.p2BackupStates[i] = CardState.DULL;
		}
		mw.noteCardCast(summonOf("Bahamut", 1), false);
		resolveStack(mw);
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[1]);
	}

	@Test
	void miraMakesABackupAForwardUntilTheEndOfTheTurn() {
		MainWindow mw = p2MainPhase();
		CardData mira = dealt("Mira", "Water", "Forward", 2, 5000, "Dark Lord", "FFCC", "《Dull》: Choose 1 Category FFCC Character other than "
				+ "Forward you control. Activate it. Until the end of the turn, it also becomes a Forward with 8000 power.");
		CardData backup = dealt("Backup", "Fire", "Backup", 1, 0, null, "FFCC", "");
		placeP2Forward(mw, mira);
		assertFalse(p2CanUse(mw, mira, 0), "a Forward is not one");
		placeBackup(mw, backup, false);
		mw.p2BackupStates[0] = CardState.DULL;
		assertTrue(p2Uses(mw, mira, 0));
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
		assertTrue(mw.isFieldForward(backup, false));
		assertEquals(8000, mw.fieldForwardPower(false, ForwardTarget.CardZone.BACKUP, 0));
		mw.turnPhases().runEndPhase(false, () -> { });
		assertFalse(mw.isFieldForward(backup, false));
	}

	@Test
	void aerithDoesNotReturnAnAerith() {
		MainWindow mw = p2MainPhase();
		mw.gameState.getP2Hand().clear();
		buryP2(mw, dealt("Aerith", "Fire", "Forward", 9, 9000, null, "VII", ""), dealt("Tifa", "Fire", "Forward", 1, 5000, null, "VII", ""),
				dealt("Barret", "Fire", "Backup", 1, 0, null, "VII", ""), dealt("Vivi", "Fire", "Forward", 8, 5000, null, "IX", ""));
		p2Enters(mw, dealt("Aerith", "Light", "Forward", 4, 5000, "Ancient", "VII", "When Aerith enters the field, choose up to 2 Category "
				+ "VII Characters in your Break Zone other than Card Name Aerith. Add them to your hand."));
		assertEquals(Set.of("Tifa", "Barret"), namesOf(mw.gameState.getP2Hand()));
	}

	private static final String CORNEO_11_134S = "《Dull》: Choose 1 Forward. You gain control of it for as long as Don Corneo is on the field.";

	@Test
	void donCorneoKeepsAForwardOnlyWhileHeStands() {
		MainWindow mw = p2MainPhase();
		CardData foe = makeForward("Foe", "Fire", 5, 9000);
		CardData corneo = dealt("Don Corneo", "Ice", "Forward", 2, 5000, "Boss", "VII", CORNEO_11_134S);
		placeP1Forward(mw, foe);
		placeP2Forward(mw, corneo);
		assertTrue(p2Uses(mw, corneo, 0));
		assertEquals(List.of(corneo, foe), mw.p2ForwardCards);
		mw.breakP2Forward(0);
		resolveStack(mw);
		assertEquals(List.of(), mw.p2ForwardCards);
		assertEquals(List.of(foe), mw.p1ForwardCards);
	}

	@Test
	void donCorneoGoneBeforeHisAbilityResolvesTakesNothing() {
		MainWindow mw = p2MainPhase();
		CardData foe = makeForward("Foe", "Fire", 5, 9000);
		placeP1Forward(mw, foe);
		CardData corneo = dealt("Don Corneo", "Ice", "Forward", 2, 5000, "Boss", "VII", CORNEO_11_134S);
		ActionResolver.parse("Choose 1 Forward. You gain control of it for as long as Don Corneo is on the field.", corneo)
				.accept(mw.buildGameContext(false));
		assertEquals(List.of(foe), mw.p1ForwardCards);
		assertEquals(List.of(), mw.p2ForwardCards);
	}

	@Test
	void aChoiceOfOneFromEachSideNeedsBoth() {
		String text = "Choose 1 Backup you control and 1 Forward opponent controls. Return them to their owners' hands.";
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 9000));
		p2Resolves(mw, text);
		assertEquals(Set.of("Foe"), namesOf(mw.p1ForwardCards), "no Backup, so nothing is chosen");
		placeBackup(mw, jobCard("Backup", "Fire", "Backup", 1, null), false);
		p2Resolves(mw, text);
		assertEquals(List.of(), mw.p1ForwardCards);
		assertNull(mw.p2BackupCards[0]);
	}

	@Test
	void theCpuPilesOrphansCountersOnTheSameCards() {
		for (int run = 0; run < 8; run++) {
			MainWindow mw = p2MainPhase();
			for (int i = 0; i < 4; i++) placeP1Forward(mw, makeForward("Foe " + i, "Fire", 3, 9000 + 1000 * i));
			CardData orphan = dealt("Orphan", "Ice", "Forward", 5, 9000, "Fal'Cie", "MOBIUS", "When Orphan enters the field or at the "
					+ "beginning of the Attack Phase during each of your turns, choose up to 2 Forwards or Monsters opponent controls. Place "
					+ "1 Doom Counter on them. Then, break all Characters with 3 or more Doom Counters placed on them.");
			p2Enters(mw, orphan);
			for (int turn = 0; turn < 2; turn++) {
				assertEquals(4, mw.p1ForwardCards.size());
				mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfAttackPhase(false);
				resolveStack(mw);
			}
			assertEquals(Set.of("Foe 0", "Foe 1"), namesOf(mw.p1ForwardCards), "the strongest two, each of the three times");
		}
	}

	@Test
	void theCpuAimsBarthandelusAtTheForwardHeBreaks() {
		for (int run = 0; run < 8; run++) {
			MainWindow mw = p2MainPhase();
			CardData hurt = makeForward("Hurt", "Fire", 2, 5000);
			placeP1Forward(mw, hurt);
			placeP1Forward(mw, makeForward("Strong", "Fire", 5, 9000));
			placeP1Forward(mw, makeForward("Middle", "Fire", 3, 7000));
			mw.p1ForwardDamage.set(0, 2000);
			p2Enters(mw, dealt("Barthandelus", "Ice", "Forward", 4, 8000, "Fal'Cie", "MOBIUS", "When Barthandelus enters the field, choose "
					+ "up to 2 Forwards opponent controls. Deal each of them damage equal to its power minus 2000."));
			assertEquals(Set.of("Strong", "Middle"), namesOf(mw.p1ForwardCards));
			assertEquals(List.of(7000, 0), mw.p1ForwardDamage, "and the second at the strongest");
		}
	}

	@Test
	void theCpuNamesTheElementMostOfItsForwardsHave() {
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, makeForward("Fire", "Fire", 1, 5000));
		placeP2Forward(mw, makeForward("Water 1", "Water", 1, 5000));
		placeP2Forward(mw, makeForward("Water 2", "Water", 1, 5000));
		CardData sarah = p2Enters(mw, dealt("Princess Sarah", "Light", "Backup", 1, 0, "Princess", "I", "When Princess Sarah enters the "
				+ "field, name 1 Element. Princess Sarah becomes that Element. (This effect does not end at the end of the turn.)"));
		assertEquals(List.of("Water"), mw.effectiveElements(sarah));
	}

	/** Gives P2 a deck of exactly {@code n} cards. */
	private static void p2DeckOf(MainWindow mw, int n) {
		CardData[] deck = new CardData[n];
		for (int i = 0; i < n; i++) deck[i] = makeForward("Deck " + i, "Fire", 1, 1000);
		stackP2Deck(mw, deck);
	}

	@Test
	void aMillCostNeedsThatManyCardsInTheDeck() {
		MainWindow mw = p2MainPhase();
		CardData foe = makeForward("Foe", "Fire", 5, 9000);
		CardData corneo = dealt("Don Corneo", "Ice", "Forward", 2, 5000, "Boss", "VII", "《Dull》, put the top 7 cards of your deck into the "
				+ "Break Zone: Choose 1 dull Forward. Break it.");
		placeP1Forward(mw, foe);
		mw.p1ForwardStates.set(0, CardState.DULL);
		placeP2Forward(mw, corneo);

		p2DeckOf(mw, 6);
		assertFalse(p2CanUse(mw, corneo, 0));
		assertFalse(p2Uses(mw, corneo, 0), "nor paid for if it is asked for anyway");
		assertEquals(6, mw.gameState.getP2MainDeck().size());
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "nothing was spent");
		assertEquals(List.of(foe), mw.p1ForwardCards);

		p2DeckOf(mw, 7);
		assertTrue(p2CanUse(mw, corneo, 0), "the last card can be part of the cost");
		assertTrue(p2Uses(mw, corneo, 0));
		assertEquals(0, mw.gameState.getP2MainDeck().size());
		assertEquals(List.of(), mw.p1ForwardCards);
	}

	@Test
	void aMillCostIsCheckedForAnAbilityUsedFromHandOrTheBreakZone() {
		MainWindow mw = p2MainPhase();
		CardData card = dealt("Card", "Fire", "Forward", 1, 5000, null, null, "Put the top 2 cards of your deck into the Break Zone: Draw 1 card.");
		ActionAbility ability = card.actionAbilities().get(0);
		p2DeckOf(mw, 1);
		assertFalse(mw.autoAbilityTriggers.canActivateHandAbility(ability, card, false));
		assertFalse(mw.autoAbilityTriggers.canActivateBzAbility(ability, card, false));
		p2DeckOf(mw, 2);
		assertTrue(mw.autoAbilityTriggers.canActivateHandAbility(ability, card, false));
		assertTrue(mw.autoAbilityTriggers.canActivateBzAbility(ability, card, false));
	}

	@Test
	void theCpuDoesNotMillItsLastCardsAsACost() {
		CardData corneo = dealt("Don Corneo", "Ice", "Forward", 2, 5000, "Boss", "VII", "《Dull》, put the top 2 cards of your deck into the "
				+ "Break Zone: Choose 1 Forward. Break it.");
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 9000));
		placeP2Forward(mw, corneo);
		ComputerPlayer cpu = new ComputerPlayer(mw);
		p2DeckOf(mw, 10);
		assertFalse(cpu.p2HoldsAbility(corneo.actionAbilities().get(0), corneo, CardState.ACTIVE, 0), "eight cards are left");
		p2DeckOf(mw, 9);
		assertTrue(cpu.p2HoldsAbility(corneo.actionAbilities().get(0), corneo, CardState.ACTIVE, 0));
	}

	// =========================================================================================
	// "Choose 1 … and 1 …": both, or it cannot be used (rules 11.3.3 and 11.6.5). (Board behaviour.) The
	// "former/latter" Summons (15-105C Remora), two states of one side (10-030H Shiva), "1 other
	// Forward" (8-121C Paladin), a Break Zone half (14-080R Exdeath); an EX Burst that resolves with a
	// half missing does nothing (6-092C Quezacotl).
	// =========================================================================================

	private static final String REMORA_15_105C = "Choose 1 Forward you control and 1 Forward opponent controls. Until the end "
			+ "of the turn, the former gains +7000 power and the latter loses 7000 power.";

	@Test
	void aSummonThatChoosesOneFromEachSideNeedsBothToBeCast() {
		CardData remora = dealt("Remora", "Lightning", "Summon", 4, 0, null, "XII", REMORA_15_105C);
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, makeForward("Own", "Fire", 2, 5000));
		assertTrue(mw.summonCastBlocked(remora, false), "nothing of the opponent's to choose");
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 9000));
		assertFalse(mw.summonCastBlocked(remora, false));
		mw.breakP2Forward(0);
		assertTrue(mw.summonCastBlocked(remora, false), "nothing of its own to choose");
	}

	@Test
	void aSummonThatChoosesAnActiveAndADullForwardNeedsOneOfEach() {
		CardData shiva = dealt("Shiva", "Ice", "Summon", 4, 0, null, "III",
				"Choose 1 active Forward and 1 dull Forward. Dull the former and deal the latter 9000 damage.");
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 9000));
		placeP1Forward(mw, makeForward("Foe Two", "Fire", 5, 9000));
		assertTrue(mw.summonCastBlocked(shiva, false), "two active Forwards");
		mw.p1ForwardStates.set(1, CardState.DULL);
		assertFalse(mw.summonCastBlocked(shiva, false));
	}

	@Test
	void anUpToHalfAsksForNothing() {
		CardData alexander = dealt("Alexander", "Earth", "Summon", 2, 0, null, null, "Choose 1 Forward you control and up to 1 "
				+ "Forward opponent controls. Until the end of the turn, the former gains +3000 power. Break the latter.");
		MainWindow mw = p2MainPhase();
		assertTrue(mw.summonCastBlocked(alexander, false));
		placeP2Forward(mw, makeForward("Own", "Fire", 2, 5000));
		assertFalse(mw.summonCastBlocked(alexander, false));
	}

	@Test
	void anAbilityThatChoosesAForwardAndAnotherNeedsTwo() {
		CardData paladin = dealt("Paladin", "Water", "Backup", 2, 0, "Standard Unit", "III", "《Dull》: Choose 1 Forward you control and "
				+ "1 other Forward you control. During this turn, the next damage dealt to the former is received by the latter instead.");
		MainWindow mw = p2MainPhase();
		placeBackup(mw, paladin, false);
		placeP2Forward(mw, makeForward("Own", "Fire", 2, 5000));
		assertFalse(p2CanUse(mw, paladin, 0), "one Forward cannot be both");
		placeP2Forward(mw, makeForward("Own Two", "Fire", 2, 5000));
		assertTrue(p2CanUse(mw, paladin, 0));
	}

	@Test
	void anAbilityThatChoosesAForwardAndABackupNeedsBoth() {
		CardData folka = dealt("Folka", "Water", "Forward", 3, 7000, "Sworn Six of Paladia", "FFBE", "Discard 1 Water Summon: Choose 1 "
				+ "Forward and 1 Backup. Activate them.");
		MainWindow mw = p2MainPhase();
		giveP2Hand(mw, makeSummon("Leviathan", "Water", 2, "Draw 1 card."));
		placeP2Forward(mw, folka);
		assertFalse(p2CanUse(mw, folka, 0), "Folka is a Forward; there is no Backup");
		placeBackup(mw, jobCard("Backup", "Fire", "Backup", 1, null), false);
		assertTrue(p2CanUse(mw, folka, 0));
	}

	@Test
	void anAutoAbilityWithNothingToPlayFromTheBreakZoneBreaksNothing() {
		String exdeath = "Choose 1 Forward opponent controls and 1 Forward of cost 4 or less in your Break Zone. Break the former "
				+ "and play the latter onto the field.";
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 9000));
		p2Resolves(mw, exdeath);
		assertEquals(Set.of("Foe"), namesOf(mw.p1ForwardCards));
		CardData buried = makeForward("Buried", "Fire", 4, 7000);
		mw.gameState.getIdentity().put(buried, false);
		mw.gameState.getP2BreakZone().add(buried);
		p2Resolves(mw, exdeath);
		assertEquals(List.of(), mw.p1ForwardCards);
		assertEquals(Set.of("Buried"), namesOf(mw.p2ForwardCards));
	}

	/** P2 uses the EX Burst of a Quezacotl it took as damage; Foe stands only {@code withFoe}. */
	private static MainWindow quezacotlBursts(boolean withFoe) {
		MainWindow mw = new MainWindow();
		if (withFoe) placeP1Forward(mw, makeForward("Foe", "Fire", 5, 9000));
		placeP2Forward(mw, makeForward("Own", "Fire", 2, 5000));
		mw.autoAbilityTriggers.triggerExBurst(MainWindow.buildCardData(new DeckCardDetail(null, "Quezacotl", "Lightning", 2, 0, "Summon", false, 0, true,
				"[[ex]]EX BURST[[/]] Choose 1 Forward you control and 1 Forward opponent controls. Until the end of the turn, the "
				+ "former gains +2000 power and the latter loses 2000 power.", false, null, "VIII", null)), false);
		resolveStack(mw);
		return mw;
	}

	@Test
	void anExBurstWithHalfItsChoiceMissingDoesNothing() {
		assertEquals(5000, quezacotlBursts(false).effectiveP2ForwardPower(0));
		MainWindow mw = quezacotlBursts(true);
		assertEquals(7000, mw.effectiveP2ForwardPower(0));
		assertEquals(7000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void aPairThatLosesACardOnTheStackStillActsOnTheOther() {
		CardData user = dealt("User", "Lightning", "Backup", 2, 0, null, null, "《Dull》: " + REMORA_15_105C);
		MainWindow mw = p2MainPhase();
		placeBackup(mw, user, false);
		placeP2Forward(mw, makeForward("Own", "Fire", 2, 5000));
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 9000));
		assertTrue(mw.autoAbilityTriggers.executeP2AbilityActivation(user.actionAbilities().get(0), user, () -> {},
				new ArrayList<>(), new ArrayList<>(), 0));
		assertEquals(1, mw.gameState.getStack().size(), "both chosen, waiting to resolve");
		mw.breakP2Forward(0);
		resolveStack(mw);
		assertEquals(2000, mw.effectiveP1ForwardPower(0));
	}

	// =========================================================================================
	// The CPU under a pick rider takes as many as the rider allows (11-061L Yuna, "each of a different
	// Element and cost"), though a card taken first can rule out two others. (Board behaviour.)
	// =========================================================================================

	private static CardData summonOf(String name, String element, int cost) {
		return dealt(name, element, "Summon", cost, 0, null, null, "Draw 1 card.");
	}

	@Test
	void theCpusYunaFindsAsManySummonsAsTheRiderAllows() {
		for (int run = 0; run < 20; run++) {
			MainWindow mw = p2MainPhase();
			stackP2Deck(mw, summonOf("Fire One", "Fire", 1), summonOf("Fire Two", "Fire", 2), summonOf("Ice Two", "Ice", 2),
					summonOf("Wind Three", "Wind", 3), summonOf("Wind Four", "Wind", 4), makeForward("Forward", "Water", 5, 8000));
			p2Resolves(mw, "Search for up to 6 Summons, each of a different Element and cost, and add them to your hand.");
			Set<String> found = namesOf(mw.gameState.getP2Hand());
			assertEquals(3, found.size(), "a Fire, an Ice and a Wind: " + found);
			assertTrue(found.containsAll(Set.of("Fire One", "Ice Two")), "Fire Two would rule out both: " + found);
		}
	}

	@Test
	void theLargestPickIsNeverStrandedByAnEarlierCard() {
		CardData fireIce = summonOf("Fire/Ice", "Fire/Ice", 1), fire = summonOf("Fire", "Fire", 2), ice = summonOf("Ice", "Ice", 3);
		List<CardData> pool = List.of(fireIce, fire, ice);
		assertEquals(List.of(1, 2), PickGate.DISTINCT_ELEMENTS.largestPick(pool, 3));
		assertEquals(2, PickGate.DISTINCT_ELEMENTS.maxSelectable(pool, 3));
		assertEquals(1, PickGate.DISTINCT_ELEMENTS.largestPick(pool, 1).size(), "no more than the count");
		assertEquals(List.of(0, 1, 2), PickGate.DISTINCT_COSTS.largestPick(pool, 3));
		assertEquals(List.of(0, 1), PickGate.ANY.largestPick(pool, 2));
		assertEquals(List.of(0, 2), PickGate.DISTINCT_NAMES.largestPick(List.of(fire, summonOf("FIRE", "Wind", 1), ice), 3));
	}

	@Test
	void theCpuRemovesAsManyOfDifferentElementsFromABreakZoneAsItCan() {
		MainWindow mw = p2MainPhase();
		for (CardData c : List.of(makeForward("Both", "Fire/Ice", 2, 5000), makeForward("Fire", "Fire", 2, 5000),
				makeForward("Ice", "Ice", 2, 5000))) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2BreakZone().add(c);
		}
		TargetSpec four = new TargetSpec(4, true, false, false, null, null, 2, null, -1, null, true, false, false,
				null, null, null, null, false, null, false, null, false, false);
		assertEquals(List.of(1, 2), mw.buildGameContext(false).selectCharactersFromBreakZone(four, PickGate.DISTINCT_ELEMENTS)
				.stream().map(ForwardTarget::idx).sorted().toList(), "Both would have ruled the other two out");

		p2Resolves(mw, "Remove 2 Forwards of cost 2, each of a different Element in your Break Zone from the game.");
		assertEquals(Set.of("Fire", "Ice"), namesOf(mw.gameState.getP2PermanentRfp()));
	}

	// =========================================================================================
	// Opus 10 sweep. (Board behaviour.) "Choose 1 Summon" is a Summon on the Stack (10-040R Qun'mi,
	// 1-053C Summoner and seven more), and "choosing a Backup you control" is a Backup (10-063C
	// Y'shtola). A card that means itself beside a second copy (10-038C and 10-096C Knight, 10-084C
	// Monk). Conditions: a Forward "other than Elza" (10-109C), Backups "all of different Elements"
	// (10-010C Onion Knight), attacking with 2 or more Forwards (10-137S Lightning), "an Earth
	// Forward" (10-070H Sieghard). Whose points of damage (10-052L Cid) and a put that is no break
	// (10-088H Garland). In the CPU's hands: 10-131S Ace, 10-028L Cloud of Darkness, 10-004H Caius,
	// 10-129L Hein, 10-024R Eald'narche.
	// =========================================================================================

	/** P2's Backup whose ability is {@code cancel}, for the price of the Backup itself. */
	private static CardData p2Canceller(MainWindow mw, String cancel) {
		CardData c = dealt("Canceller", "Ice", "Backup", 2, 0, null, null, "Put Canceller into the Break Zone: " + cancel);
		placeBackup(mw, c, false);
		return c;
	}

	@Test
	void aSummonCancelIsUsedAgainstASummonItReachesAndNothingElse() {
		record Card(String cancel, boolean reachesCost2) {}
		for (Card c : List.of(
				new Card("Choose 1 Summon. Cancel its effect.", true),                                 // 1-053C, 23-043R
				new Card("Choose 1 Summon. Cancel its effect. Draw 1 card.", true),                    // 4-038L's shape
				new Card("Choose 1 Summon of cost 2 or less. Cancel its effect.", true),               // 4-136C, 8-088C
				new Card("Choose 1 Summon of cost 1 or less. Cancel its effect.", false),
				new Card("Choose 1 Summon. If your opponent doesn't pay 《3》, cancel its effect.", true))) { // 10-040R, 19-053C
			MainWindow mw = p2MainPhase();
			CardData canceller = p2Canceller(mw, c.cancel());
			assertFalse(p2CanUse(mw, canceller, 0), c.cancel() + " with an empty Stack");
			CardData owner = makeForward("Owner", "Fire", 1, 5000);
			mw.gameState.getIdentity().put(owner, true);
			mw.gameState.pushStack(new StackEntry(owner, null, AutoAbility.whenYouDoSo("Draw 1 card."), true, 0, false, null,
					false, false, 0, 0));
			assertFalse(p2CanUse(mw, canceller, 0), c.cancel() + " against an auto-ability");
			p1SummonWaits(mw, "Bolt", "Draw 1 card.", null);                                           // cost 2
			assertEquals(c.reachesCost2(), p2CanUse(mw, canceller, 0), c.cancel() + " against a cost-2 Summon");
		}
	}

	@Test
	void aSummonCancelChoosesItsSummonAsItGoesOnTheStack() {
		for (String text : List.of("choose 1 Summon. Cancel its effect.", "choose 1 Summon of cost 3 or less. Cancel its effect.")) {
			MainWindow mw = new MainWindow();
			StackEntry bolt = p1SummonWaits(mw, "Bolt", "Draw 1 card.", null);
			StackEntry cancel = p2Answers(mw, "Judge", text);
			assertSame(bolt, picksOf(mw, cancel).get(0).entry(), text);
			assertFalse(mw.hasNoTargetLeft(cancel), text);
			resolveStack(mw);
			assertTrue(mw.gameState.getP1Hand().isEmpty(), text + ": Bolt was cancelled");
		}
	}

	private static final List<String> OWN_TYPE_CANCELS = List.of(
			"Choose 1 Summon or ability choosing a %s you control. Cancel its effect.",   // 10-063C Y'shtola
			"Choose 1 Summon choosing a %s you control. Cancel its effect.",              // Cait Sith (XIV), 2-080C Carbuncle
			"Choose 1 Summon or ability choosing a %s you control. Cancel its effect. Draw 1 card.");

	@Test
	void aCancelOfWhatChoosesYourBackupLetsWhatChoosesYourForwardThrough() {
		ForwardTarget forward = p2At(ForwardTarget.CardZone.FORWARD), backup = p2At(ForwardTarget.CardZone.BACKUP);
		ForwardTarget theirs = new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP);
		for (String cancel : OWN_TYPE_CANCELS)
			for (String type : List.of("Backup", "Forward", "Character"))
				for (ForwardTarget chosen : Arrays.asList(forward, backup, theirs, null)) {
					MainWindow mw = p2MainPhase();
					CardData canceller = p2Canceller(mw, cancel.formatted(type));
					placeP2Forward(mw, makeForward("Mine", "Fire", 1, 5000));
					placeBackup(mw, makePlainBackup("Theirs", "Fire", 1), true);
					StackEntry bolt = p1SummonWaits(mw, "Bolt", "Choose 1 Character. Dull it.", chosen == null ? List.of() : List.of(chosen));
					boolean reached = chosen == forward ? !type.equals("Backup") : chosen == backup && !type.equals("Forward");
					String what = cancel.formatted(type) + " against " + chosen;
					assertEquals(reached, p2CanUse(mw, canceller, 0), what);
					abilityOf(mw, canceller, false, cancel.formatted(type));
					assertEquals(reached, mw.cancelledStackEntries.contains(bolt), what);
				}
	}

	@Test
	void minwuAnswersAnAbilityChoosingAForwardAlone() {
		for (boolean atForward : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			CardData minwu = dealt("Minwu", "Light", "Forward", 4, 7000, "White Mage", "II",
					"《0》: Choose 1 ability that is choosing a Forward you control. Cancel its effect.");
			placeP2Forward(mw, minwu);
			placeBackup(mw, makePlainBackup("Backup", "Fire", 1), false);
			CardData caster = makeForward("Caster", "Fire", 3, 7000);
			mw.gameState.getIdentity().put(caster, true);
			mw.gameState.pushStack(new StackEntry(caster, CardData.parseActionAbilities("《1》: Choose 1 Character. Dull it.").get(0), true, 0,
					List.of(p2At(atForward ? ForwardTarget.CardZone.FORWARD : ForwardTarget.CardZone.BACKUP))));
			assertEquals(atForward, p2CanUse(mw, minwu, 0));
		}
	}

	@Test
	void aMonsterActingAsAForwardIsAForwardYouControl() {
		for (boolean promoted : new boolean[] {false, true}) {
			CardData jenova = jenovaDreamweaver();
			MainWindow mw = p2MonsterFacing7000(jenova);
			if (promoted) promoteForP2(mw, jenova);
			CardData canceller = p2Canceller(mw, "Choose 1 Summon choosing a Forward you control. Cancel its effect.");
			p1SummonWaits(mw, "Bolt", "Choose 1 Character. Dull it.", List.of(p2At(ForwardTarget.CardZone.MONSTER)));
			assertEquals(promoted, p2CanUse(mw, canceller, 0));
		}
	}

	@Test
	void aSummonThatCancelsWhatChoosesYourCharacterNeedsOneToCast() {
		CardData carbuncle = makeSummon("Carbuncle", "Earth", 3, "Choose 1 Summon targeting a Character you control. Cancel its effect.");
		for (boolean atMine : new boolean[] {false, true}) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, makeForward("Mine", "Fire", 1, 5000));
			placeP1Forward(mw, makeForward("Theirs", "Fire", 1, 5000));
			assertFalse(mw.summonHasCastTarget(carbuncle, false));
			p1SummonWaits(mw, "Bolt", "Choose 1 Character. Dull it.", List.of(atMine ? p2At(ForwardTarget.CardZone.FORWARD) : p1Fwd(0)));
			assertEquals(atMine, mw.summonHasCastTarget(carbuncle, false));
		}
	}

	@Test
	void cidsSpineshatterDiveHurtsTheControllerOfWhatItHits() {
		String dive = "Choose 1 Forward. Deal it 10000 damage and 1 point of damage to that Forward's controller.";
		for (boolean mine : new boolean[] {false, true}) {
			MainWindow mw = p2MainPhase();
			for (boolean p1 : new boolean[] {true, false})
				for (int i = 0; i < 3; i++) {
					CardData c = makeForward("Deck " + i, "Fire", 1, 1000);
					mw.gameState.getIdentity().put(c, p1);
					(p1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).add(c);
				}
			int p1Before = mw.gameState.getP1DamageZone().size(), p2Before = mw.gameState.getP2DamageZone().size();
			if (mine) placeP2Forward(mw, makeForward("Hit", "Fire", 1, 12000));
			else      placeP1Forward(mw, makeForward("Hit", "Fire", 1, 12000));
			abilityOf(mw, makePlainBackup("Cid (FFBE)", "Wind", 3), false, dive);
			assertEquals(p1Before + (mine ? 0 : 1), mw.gameState.getP1DamageZone().size(), "P1, " + mine);
			assertEquals(p2Before + (mine ? 1 : 0), mw.gameState.getP2DamageZone().size(), "P2, " + mine);
		}
	}

	@Test
	void sieghardLessensDamageToAnEarthForwardOtherThanHimself() {
		MainWindow mw = p2MainPhase();
		CardData sieghard = dealt("Sieghard", "Earth", "Forward", 4, 8000, "Warrior", "FFBE", "If Sieghard receives damage, reduce the damage "
				+ "by 2000 instead.[[br]]If an Earth Forward other than Sieghard you control is dealt damage, reduce the damage by 1000 instead.");
		placeP2Forward(mw, makeForward("Earthen", "Earth", 1, 9000));
		placeP2Forward(mw, sieghard);
		placeP2Forward(mw, makeForward("Fiery", "Fire", 1, 9000));
		effectOf(mw, true, ctx -> { for (int i = 0; i < 3; i++) ctx.damageTarget(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD), 3000); });
		assertEquals(List.of(2000, 1000, 3000), mw.p2ForwardDamage);
	}

	@Test
	void aKnightEnteringBesideAnotherGivesEachItsOwnBoost() {
		MainWindow mw = p2MainPhase();
		p2Enters(mw, knight());
		assertEquals(7000, mw.effectiveP2ForwardPower(0));
		p2Enters(mw, knight());
		assertEquals(9000, mw.effectiveP2ForwardPower(0), "itself, then the second Knight");
		assertEquals(7000, mw.effectiveP2ForwardPower(1), "the second Knight's own arrival");
	}

	@Test
	void anEffectOnItselfReachesTheCopyThatPrintsIt() {
		EnumSet<CardData.Trait> none = EnumSet.noneOf(CardData.Trait.class);
		Map<String, BiConsumer<GameContext, CardData>> effects = new LinkedHashMap<>();
		effects.put("boost",            (ctx, c) -> ctx.boostSourceForward(c, 1000, none));
		effects.put("permanent boost",  (ctx, c) -> ctx.boostSourceForwardPermanently(c, 1000, none));
		effects.put("double",           (ctx, c) -> ctx.doubleSourceForwardPower(c, none));
		effects.put("base power",       (ctx, c) -> ctx.setSourceForwardBasePower(c, 9000, none));
		effects.put("kept base power",  (ctx, c) -> ctx.setSourceForwardBasePowerPermanently(c, 9000, none));
		effects.put("loss",             (ctx, c) -> ctx.reduceSourceForward(c, 1000, none));
		effects.put("dull",             (ctx, c) -> ctx.dullSourceForward(c));
		effects.put("cannot be broken", (ctx, c) -> ctx.shieldSourceForward(c));
		effects.put("kept shield",      (ctx, c) -> ctx.shieldSourceForwardUntilOpponentTurnEnd(c));
		for (Map.Entry<String, BiConsumer<GameContext, CardData>> e : effects.entrySet())
			for (boolean stillThere : new boolean[] {true, false}) {
				MainWindow mw = p2MainPhase();
				CardData first = dealtMulticard("Monk", 3, 5000, ""), second = dealtMulticard("Monk", 3, 5000, "");
				placeP2Forward(mw, first);
				if (stillThere) placeP2Forward(mw, second);
				else            mw.gameState.getIdentity().put(second, false);
				effectOf(mw, false, ctx -> e.getValue().accept(ctx, second));
				assertEquals("5000 ACTIVE false", monkState(mw, 0), e.getKey() + ": the first Monk");
				if (stillThere) assertNotEquals("5000 ACTIVE false", monkState(mw, 1), e.getKey() + ": the second, whose effect it is");
			}
	}

	private static String monkState(MainWindow mw, int idx) {
		return mw.effectiveP2ForwardPower(idx) + " " + mw.p2ForwardStates.get(idx) + " "
				+ mw.effectiveP2HasTrait(idx, CardData.Trait.CANNOT_BE_BROKEN);
	}

	@Test
	void lightningIsCheaperOnceTwoForwardsHaveAttackedOnHerControllersTurn() {
		CardData lightning = dealt("Lightning", "Lightning", "Forward", 4, 7000, "Knight", "XIII", "During this turn, if you attacked with 2 "
				+ "or more Forwards you controlled, the cost for playing Lightning onto the field is reduced by 3.");
		MainWindow mw = p2MainPhase();
		assertEquals(4, mw.castCostFor(lightning, false));
		CardData one = makeForward("One", "Fire", 1, 5000), two = makeForward("Two", "Fire", 1, 5000);
		mw.attacksMadeThisTurn.put(one, 2);
		assertEquals(4, mw.castCostFor(lightning, false), "one Forward attacking twice is one Forward");
		mw.attacksMadeThisTurn.put(two, 1);
		assertEquals(1, mw.castCostFor(lightning, false));
		assertEquals(4, mw.castCostFor(lightning, true), "they are not P1's attackers");
	}

	/** How many cards Elza draws P2 as she enters beside {@code beside}. */
	private static int elzaDraws(CardData... beside) {
		MainWindow mw = p2MainPhase();
		stackP2Deck(mw, makeForward("Top", "Fire", 1, 1000), makeForward("Next", "Fire", 1, 1000));
		for (CardData c : beside) if (c.isBackup()) placeBackup(mw, c, false); else placeP2Forward(mw, c);
		mw.gameState.getP2Hand().clear();
		p2Enters(mw, elza());
		return mw.gameState.getP2Hand().size();
	}

	private static CardData elza() {
		return dealtMulti("Elza", "Water", 2, 5000, "Sky Pirate", "FFBE",
				"When Elza enters the field, if you control a Job Sky Pirate Forward other than Elza, draw 1 card.");
	}

	@Test
	void elzaDrawsBesideAnotherSkyPirateForward() {
		assertEquals(1, elzaDraws(jobCard("Vaan", "Wind", "Forward", 2, "Sky Pirate")));
		assertEquals(0, elzaDraws(), "she does not count herself");
		assertEquals(0, elzaDraws(jobCard("Fran", "Wind", "Backup", 2, "Sky Pirate")), "a Forward");
		assertEquals(0, elzaDraws(jobCard("Thief", "Wind", "Forward", 2, "Thief")));
		assertEquals(1, elzaDraws(elza()), "a second Elza is a card other than this one");
	}

	@Test
	void aConditionOtherThanItselfIsAskedAsTheAbilityTriggers() {
		// Rikken 29-113C, Zack 30-077R, Bel Dat 11-058H: the shapes one job name, or nothing, was read from.
		for (String cond : List.of("a Job Sky Pirate other than Rikken", "a Job Sky Pirate Forward other than Rikken",
				"a Category FFT Forward other than Rikken", "2 or more Category FFT Characters other than Rikken")) {
			MainWindow mw = p2MainPhase();
			stackP2Deck(mw, makeForward("Top", "Fire", 1, 1000), makeForward("Next", "Fire", 1, 1000));
			String text = "When Rikken enters the field, if you control " + cond + ", draw 1 card.";
			p2Enters(mw, dealt("Rikken", "Water", "Forward", 1, 5000, "Sky Pirate", "FFT", text));
			assertTrue(mw.gameLogText().contains("its condition is not met, so it does not trigger"), cond);
			mw = p2MainPhase();
			stackP2Deck(mw, makeForward("Top", "Fire", 1, 1000), makeForward("Next", "Fire", 1, 1000));
			placeP2Forward(mw, dealt("Mate", "Water", "Forward", 1, 5000, "Sky Pirate", "FFT", ""));
			placeBackup(mw, dealt("Crew", "Water", "Backup", 1, 0, "Sky Pirate", "FFT", ""), false);
			int before = mw.gameState.getP2Hand().size();
			p2Enters(mw, dealt("Rikken", "Water", "Forward", 1, 5000, "Sky Pirate", "FFT", text));
			assertEquals(before + 1, mw.gameState.getP2Hand().size(), cond);
		}
	}

	@Test
	void onionKnightNeedsBackupsThatShareNoElement() {
		String text = "If you control 4 or more Backups and if the Backups you control are all of different Elements, Onion Knight (III) "
				+ "gains +6000 power.";
		for (String fourth : List.of("Earth", "Ice", "Ice/Earth", "Earth/Ice", "Earth/Water")) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, dealt("Onion Knight (III)", "Fire", "Forward", 1, 1000, "Warrior of Light", "III", text));
			for (String e : List.of("Fire", "Ice", "Wind")) placeBackup(mw, makePlainBackup(e, e, 1), false);
			assertEquals(1000, mw.effectiveP2ForwardPower(0), "three Backups");
			placeBackup(mw, makePlainBackup("Fourth", fourth, 1), false);
			assertEquals(fourth.contains("Ice") ? 1000 : 7000, mw.effectiveP2ForwardPower(0), fourth);
		}
	}

	@Test
	void garlandPutsHisCheapestCompanionIntoTheBreakZoneWithoutBreakingIt() {
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, makeForward("Three", "Fire", 3, 7000));
		placeP2Forward(mw, dealt("Unbreakable", "Fire", "Forward", 1, 2000, null, null, "Unbreakable cannot be broken."));
		placeP2Forward(mw, makeForward("Dear", "Fire", 4, 7000));
		p2Enters(mw, dealt("Garland", "Lightning", "Forward", 3, 8000, "Knight", "I", "When Garland enters the field, select 1 Character of cost 3 "
				+ "or less other than Garland you control. Put it into the Break Zone."));
		assertEquals(Set.of("Three", "Dear", "Garland"), namesOf(mw.p2ForwardCards));
	}

	private static MainWindow aceArrives(int fireBackups, int foePower) {
		MainWindow mw = p2MainPhase();
		mw.gameState.getP2Hand().clear();
		for (int i = 0; i < fireBackups; i++) placeBackup(mw, makePlainBackup("Fire " + i, "Fire", 1), false);
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, foePower));
		p2Enters(mw, dealt("Ace", "Fire", "Forward", 2, 5000, "Class Zero Cadet", "TYPE-0", "When Ace enters the field, " + ACE_10_131S));
		return mw;
	}

	@Test
	void theCpuTakesAcesPaidOptionOnlyWhenItCanPayAndNeedsTo() {
		assertEquals(List.of(5000), aceArrives(0, 9500).p1ForwardDamage, "nothing to pay with");
		assertEquals(List.of(5000), aceArrives(2, 9500).p1ForwardDamage, "one Fire CP short");
		assertEquals(List.of(), aceArrives(3, 9000).p1ForwardCards, "paid for, and broken");
		MainWindow mw = aceArrives(3, 5000);
		assertEquals(List.of(), mw.p1ForwardCards);
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0], "the free option was enough");
	}

	@Test
	void theCpuPaysForCloudOfDarknessOnlyAgainstADullForward() {
		String text = "When Cloud of Darkness enters the field, you may put 1 Character you control into the Break Zone. When you do so, your "
				+ "opponent selects 1 dull Forward he/she controls. Put it into the Break Zone.";
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Active", "Fire", 5, 9000));
		placeBackup(mw, makePlainBackup("Spare", "Fire", 1), false);
		p2Enters(mw, dealt("Cloud of Darkness", "Ice", "Forward", 4, 8000, "Boss", "III", text));
		assertNotNull(mw.p2BackupCards[0], "no dull Forward to take, so nothing is given up");
		for (boolean dull : new boolean[] {false, true}) {
			mw.p1ForwardStates.set(0, dull ? CardState.DULL : CardState.ACTIVE);
			String why = mw.autoAbilityTriggers.nothingToActOn("your opponent selects 1 dull Forward he/she controls. Put it into the Break "
					+ "Zone.", null, false);
			assertEquals(dull ? null : "its payoff has no dull opposing Forward to reach", why);
		}
	}

	@Test
	void theCpuGivesUpItsCheapestCharacterOfAnyType() {
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, makeForward("Dear", "Fire", 5, 9000));
		placeBackup(mw, makePlainBackup("Middling", "Fire", 3), false);
		placeBackup(mw, makePlainBackup("Cheap", "Fire", 1), false);
		CardData caius = dealt("Caius", "Fire", "Forward", 4, 8000, "Guardian", "XIII", "When Caius is put from the field into the Break Zone, "
				+ "select 1 Character you control. Put it into the Break Zone.");
		placeP2Forward(mw, caius);
		mw.breakP2Forward(1);
		resolveStack(mw);
		assertEquals(Set.of("Caius", "Cheap"), namesOf(mw.gameState.getP2BreakZone()));
	}

	@Test
	void theCpuNamesTheElementHeinFaces() {
		String text = "Discard 1 card: Name 1 Element. During this turn, Hein cannot be chosen by Summons or abilities of the named Element and "
				+ "if Hein is dealt damage by a Summon or an ability of the named Element, the damage becomes 0 instead.";
		for (boolean summonWaits : new boolean[] {false, true}) {
			MainWindow mw = p2MainPhase();
			CardData hein = dealt("Hein", "Dark", "Forward", 4, 8000, "Boss", "VIII", text);
			placeP2Forward(mw, hein);
			placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
			if (summonWaits) p1SummonWaits(mw, "Bolt", "Draw 1 card.", null);                          // Fire
			abilityOf(mw, hein, false, hein.actionAbilities().get(0).effectText());
			for (String e : List.of("Fire", "Water")) {
				CardData source = makeForward("Source", e, 1, 1000);
				boolean named = e.equals(summonWaits ? "Fire" : "Water");
				assertEquals(named ? 0 : 1000, p2TakesFromAbilityOf(mw, source, 1000), e);
			}
		}
	}

	@Test
	void theCpusTwoDullsWaitingTogetherTakeDifferentCharacters() {
		String text = "When Eald'narche enters the field, choose 1 Character opponent controls. Dull it.[[br]]Damage 5 -- When Eald'narche enters "
				+ "the field, choose up to 3 Characters opponent controls. Dull them.";
		for (int run = 0; run < 4; run++) {
			MainWindow mw = p2MainPhase();
			p2Damage(mw, 5);
			for (int i = 0; i < 4; i++) placeP1Forward(mw, makeForward("Foe " + i, "Fire", 5, 9000));
			p2Enters(mw, dealt("Eald'narche", "Ice", "Forward", 5, 8000, "Zilart Prince", "XI", text));
			assertEquals(Collections.nCopies(4, CardState.DULL), mw.p1ForwardStates);
		}
	}

	// =========================================================================================
	// Opus 9 sweep. (Board behaviour.) What Wol 9-121L is paid with; "any Element other than"
	// (9-091H Nero (XIV)); the card type of a "Category X" dig (9-023R Quistis and 35 more); damage
	// boosts "to a Forward" that name no side (9-029C Terra and her family); a printed "cannot
	// attack" once its abilities are lost (9-024C Airborne Trooper). In the CPU's hands: "[Name]
	// cannot attack" (9-005H King of Eblan, 10-011R Naji), 9-022L Vayne's price, 9-075R Yang's
	// boost, and 9-100R Ravus's two dulls. Rhitahtyn 9-020R's test is with the other delayed effects.
	// =========================================================================================


	@Test
	void wolIsPaidWithTwoOfHisFourElements() {
		assertEquals(List.of("Fire", "Wind", "Earth", "Water"), wol().castElementsAllowed());
		assertEquals(2, wol().castMinPaidElements());
		assertNull(wol().castElementOnly());
		record Pay(boolean enough, String... elements) {}
		for (Pay p : List.of(new Pay(true, "Fire", "Wind", "Earth", "Water"), new Pay(true, "Fire", "Fire", "Fire", "Wind"),
				new Pay(true, "Ice", "Fire", "Fire", "Wind", "Water"), new Pay(true, "Fire/Wind", "Fire/Wind", "Fire", "Fire"),
				new Pay(false, "Fire", "Fire", "Fire", "Fire"), new Pay(false, "Fire", "Wind", "Earth"),
				new Pay(false, "Fire", "Wind", "Earth", "Ice"), new Pay(false, "Ice", "Lightning", "Fire", "Wind"))) {
			String what = String.join(",", p.elements());
			for (boolean isP1 : new boolean[] {true, false}) {
				MainWindow mw = isP1 ? new MainWindow() : p2MainPhase();
				for (String e : p.elements()) placeBackup(mw, makePlainBackup("B" + e, e, 1), isP1);
				CardData wol = wol();
				mw.playerHand(isP1).add(wol);
				List<Integer> dulled = new ArrayList<>();
				boolean can = isP1 ? mw.canAffordCard(wol, 0) : new ComputerPlayer(mw).p2PlanPayment(wol, 4, 0, -1,
						dulled, new LinkedHashMap<>(), new ArrayList<>(), new LinkedHashMap<>());
				assertEquals(p.enough(), can, what + (isP1 ? ", P1" : ", P2"));
				if (!isP1 && can) assertEquals(4, dulled.size(), what);
			}
		}
	}

	@Test
	void wolIsPaidByDiscardsOfTwoElements() {
		for (boolean second : new boolean[] {true, false}) {
			MainWindow mw = new MainWindow();
			CardData wol = wol();
			mw.gameState.getP1Hand().addAll(List.of(wol, makeForward("F", "Fire", 1, 1000), makeForward("F2", "Fire", 1, 1000)));
			if (second) mw.gameState.getP1Hand().add(makeForward("W", "Water", 1, 1000));
			assertEquals(second, mw.canAffordCard(wol, 0), "two Fire cards and " + (second ? "a Water one" : "nothing else"));
		}
	}

	@Test
	void theCpuDullsNoBackupTheSecondElementPaidFor() {
		MainWindow mw = p2MainPhase();
		for (int i = 0; i < 4; i++) placeBackup(mw, makePlainBackup("Fire " + i, "Fire", 1), false);
		CardData wol = wol();
		mw.gameState.getP2Hand().addAll(List.of(wol, makeForward("Wind", "Wind", 1, 1000)));
		List<Integer> dulled = new ArrayList<>(), discarded = new ArrayList<>();
		assertTrue(new ComputerPlayer(mw).p2PlanPayment(wol, 4, 0, -1, dulled, new LinkedHashMap<>(), discarded, new LinkedHashMap<>()));
		assertEquals(List.of(1), discarded);
		assertEquals(2, dulled.size(), "2 CP of Fire beside the 2 of Wind");
	}

	@Test
	void neroNeedsAForwardOfAnotherElement() {
		String text = "When Nero (XIV) enters the field, if you control a Forward of any Element other than Lightning, until the end of the "
				+ "turn, Nero (XIV) gains +2000 power, Haste and Brave.";
		for (String other : Arrays.asList(null, "Lightning", "Fire")) {
			MainWindow mw = p2MainPhase();
			if (other != null) placeP2Forward(mw, makeForward("Other", other, 1, 1000));
			placeP1Forward(mw, makeForward("Foe", "Water", 1, 1000));
			CardData nero = dealt("Nero (XIV)", "Lightning", "Forward", 4, 7000, "Tribunus", "XIV", text);
			mw.gameState.getIdentity().put(nero, false);
			mw.placeP2CardInForwardZone(nero);
			resolveStack(mw);
			int at = mw.p2ForwardCards.indexOf(nero);
			boolean gains = "Fire".equals(other);
			assertEquals(gains ? 9000 : 7000, mw.effectiveP2ForwardPower(at), "beside " + other);
			assertEquals(gains, mw.effectiveP2HasTrait(at, CardData.Trait.HASTE), "beside " + other);
			assertEquals(gains, mw.effectiveP2HasTrait(at, CardData.Trait.BRAVE), "beside " + other);
		}
	}

	@Test
	void aCategoryDigTakesOnlyThePrintedType() {
		for (String rest : List.of("and return the other cards to the bottom of your deck in any order.",
				"and put the rest of the cards into the Break Zone."))
			for (Map.Entry<String, Set<String>> dig : Map.of(
					"Forward", Set.of("Forward"),                                                         // 9-023R Quistis, 14-015R Zenos
					"Character", Set.of("Forward", "Backup", "Monster"),                                  // 9-122H Locke, 30-028H Fina
					"card", Set.of("Forward", "Backup", "Monster", "Summon")).entrySet())                 // 8-079H Noctis, 25-112H Sarah
				for (String type : List.of("Forward", "Backup", "Monster", "Summon")) {
					MainWindow mw = p2MainPhase();
					CardData hit = dealt("Hit", "Fire", type, 1, 1000, null, "VIII", "");
					stackP2Deck(mw, makeForward("Plain", "Fire", 9, 9000), hit);
					String text = "Reveal the top 2 cards of your deck. Add up to 1 Category VIII " + dig.getKey() + " among them to your hand " + rest;
					abilityOf(mw, makeForward("Source", "Ice", 1, 1000), false, text);
					assertEquals(dig.getValue().contains(type) ? List.of(hit) : List.of(), mw.gameState.getP2Hand(), type + ": " + text);
				}
	}

	@Test
	void aDamageBoostToAForwardReachesYourOwn() {
		record Boost(String text, String source, boolean summon, int taken) {}
		for (Boost b : List.of(
				new Boost("If a Forward is dealt damage by your Summon, the damage increases by 2000 instead.", null, true, 3000),          // 9-029C Terra
				new Boost("If a Forward is dealt damage by your Fire Summon, the damage increases by 1000 instead.", null, true, 2000),     // 6-010H Caetuna
				new Boost("If a Fire Character you control deals damage to a Forward, the damage increases by 1000 instead.", null, false, 2000), // 8-004R Iroha
				new Boost("If a Job SOLDIER Forward you control deals damage to a Forward, the damage increases by 2000 instead.", null, false, 3000), // 22-004H Angeal
				new Boost("If Dealer deals damage to a Forward or your opponent, double the damage instead.", "Dealer", false, 2000),       // 17-099C Jack
				new Boost("If Dealer deals damage to a Forward, increase the damage by 2000 instead.", "Dealer", false, 3000)))             // 4-097H Ark Angel EV
			for (boolean own : new boolean[] {true, false})
				for (boolean mine : new boolean[] {true, false}) {
					MainWindow mw = new MainWindow();
					CardData dealer = dealt("Dealer", "Fire", b.summon() ? "Summon" : "Forward", 1, 1000, "SOLDIER", null,
							"Dealer".equals(b.source()) ? b.text() : "");
					if (b.source() == null) placeP2Forward(mw, dealt("Booster", "Fire", "Forward", 1, 9000, null, null, b.text()));
					CardData hit = makeForward("Hit", "Water", 5, 9000);
					if (own) placeP2Forward(mw, hit); else placeP1Forward(mw, hit);
					if (b.source() != null && !mine) continue;     // its own text goes wherever it goes
					int at = (own ? mw.p2ForwardCards : mw.p1ForwardCards).indexOf(hit);
					Runnable deal = () -> mw.buildGameContext(!mine).damageTarget(new ForwardTarget(!own, at, ForwardTarget.CardZone.FORWARD), 1000);
					if (b.summon()) {
						mw.currentResolutionIsSummon = true;
						mw.currentSummonSource = dealer;
						mw.currentSummonSourceIsP1 = !mine;
						deal.run();
					} else asAbilityOf(mw, dealer, !mine, deal);
					assertEquals(mine ? b.taken() : 1000, (own ? mw.p2ForwardDamage : mw.p1ForwardDamage).get(at),
							b.text() + (own ? " — on P2's own Forward" : " — on P1's Forward") + (mine ? "" : ", dealt by P1"));
				}
	}

	@Test
	void aCardThatLostItsAbilitiesHasLostItsBans() {
		record Ban(String text, boolean attack, boolean block) {}
		for (Ban b : List.of(new Ban("Bound cannot attack.", true, false),                                 // 9-024C, 10-011R, 19-087R
				new Ban("Bound cannot attack or block.", true, true),                                      // 13-056R Vanille
				new Ban("Bound cannot block.", false, true),
				new Ban("If your opponent doesn't control any Forwards, Bound cannot attack.", true, false),   // 9-006H Queen of Eblan
				new Ban("If you don't control a Card Name Noctis Forward, Bound cannot attack or block.", true, true)))  // 15-125R Lunafreya
			for (boolean lost : new boolean[] {false, true}) {
				MainWindow mw = p2MainPhase();
				CardData bound = dealt("Bound", "Fire", "Forward", 3, 7000, null, null, b.text());
				placeP2Forward(mw, bound);
				if (lost) mw.lostAbilitiesCards.add(bound);
				String what = b.text() + (lost ? " — lost" : "");
				assertEquals(b.attack() && !lost, mw.barredFromAttacking(bound, false), what);
				mw.p2ForwardPlayedOnTurn.set(0, -1);
				assertEquals(b.attack() && !lost, new ComputerPlayer(mw).p2AttackSlots().isEmpty(), what + ", the CPU attacking");
				boolean canBlock = !mw.stillPrints(bound, CardData::cannotBlockAtAll) && !mw.stillPrints(bound, CardData::cannotAttackOrBlock)
						&& !mw.isFieldAbilityCannotAttackOrBlock(bound, false);
				assertEquals(b.block() && !lost, !canBlock, what + ", blocking");
			}
	}

	@Test
	void aPetrificationCounterStillBindsACardWithoutAbilities() {
		MainWindow mw = p2MainPhase();
		CardData stone = makeForward("Stone", "Earth", 3, 7000);
		placeP2Forward(mw, stone);
		mw.gameState.placeCounters(stone, "Petrification", 1);
		mw.lostAbilitiesCards.add(stone);
		assertTrue(mw.barredFromAttacking(stone, false), "Medusa's grant is not the card's own ability");
	}

	@Test
	void theCpusBackupThatBecameAForwardWaitsATurnToAttack() {
		MainWindow mw = p2MainPhase();
		CardData golem = makePlainBackup("Golem", "Earth", 3);
		placeBackup(mw, golem, false);
		mw.p2BackupTempForwardPower.put(golem, 5000);
		mw.p2BackupPlayedOnTurn[0] = mw.gameState.getTurnNumber();
		assertFalse(mw.p2BackupCanAttackAsForward(0), "it came onto the field this turn");
		mw.p2BackupPlayedOnTurn[0]--;
		assertTrue(mw.p2BackupCanAttackAsForward(0));
	}

	@Test
	void theCpuPaysVayneForItsDearestForward() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeVayne());
		CardData dear = makeForward("Dear", "Fire", 5, 9000);
		placeP2Forward(mw, makeForward("Cheap", "Fire", 1, 1000));
		placeP2Forward(mw, dear);
		placeBackup(mw, makePlainBackup("Payer", "Fire", 1), false);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
		assertEquals(List.of(dear), mw.p2ForwardCards);
	}

	@Test
	void theCpuGivesYangsBoostToItsOwnForward() {
		String text = "choose 1 Forward. Until the end of the turn, it gains +2000 power and Brave. If it is a Job Monk or a Card Name Monk, until the "
				+ "end of the turn, it also gains \"When this Forward attacks, choose 1 Forward opponent controls. Deal it damage equal to this "
				+ "Forward's power.\"";
		for (int run = 0; run < 4; run++) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Water", 9, 20000));
			CardData own = dealt("Own", "Fire", "Forward", 1, 5000, "Monk", null, "");
			placeP2Forward(mw, own);
			abilityOf(mw, makeForward("Yang", "Earth", 4, 8000), false, text);
			assertEquals(7000, mw.effectiveP2ForwardPower(0));
			mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(own, false);
			resolveStack(mw);
			assertEquals(7000, mw.p1ForwardDamage.get(0), "the Monk's gained ability");
		}
	}

	@Test
	void theCpusConditionalDullTakesAForwardItsFirstDullDoesNot() {
		String text = "When Ravus enters the field, choose 1 Forward opponent controls. Dull it.[[br]]When Ravus enters the field, choose 1 Forward "
				+ "opponent controls. If the number of Forwards your opponent controls is greater than the number of Forwards you control, dull it.";
		for (int run = 0; run < 6; run++) {
			MainWindow mw = p2MainPhase();
			for (int i = 0; i < 2; i++) placeP1Forward(mw, makeForward("Foe " + i, "Fire", 5, 9000));
			p2Enters(mw, dealt("Ravus", "Lightning", "Forward", 4, 7000, "High Commander", "XV", text));
			assertEquals(List.of(CardState.DULL, CardState.DULL), mw.p1ForwardStates);
		}
	}

	// =========================================================================================
	// Open items of the Opus 9 sweep. "Before paying the cost …, reduce the cost" (9-084H Kain and
	// its family), as both sides price it and as the CPU buys it; effects that put a card onto a field
	// that may not take it; and what the sweep's shared code did to cards of other sets: conditions on
	// the chosen card (8-043H Lasswell, 10-033L Squall, 30-058C Gladiator), damage raised for or by one
	// card (3-016H Palom, 5-056H Cid Pollendina, 20-091C Illusionist, 5-010C Manasvin Warmech), and a
	// lone Freeze.
	// =========================================================================================

	private static CardData kainForABackup() {
		return dealt("Kain", "Lightning", "Forward", 8, 8000, "Dragoon", "LOV", "Before paying the cost to play Kain onto the field, you "
				+ "may put 1 active Lightning Backup you control into the Break Zone. If you do so, the cost for playing Kain onto the field "
				+ "is reduced by 5.");
	}

	private static CardData bahamutForACrystal() {
		return dealt("Bahamut", "Fire", "Summon", 4, 0, null, "XIII", "Before paying the cost to cast Bahamut, you can pay 《C》 to reduce the "
				+ "cost required to cast Bahamut by 2.[[br]]Choose 1 Forward. Deal it 9000 damage.");
	}

	private static CardData ifritForABackup() {
		return dealt("Ifrit", "Fire", "Summon", 4, 0, null, "IX", "Before paying the cost to cast Ifrit, you can remove 1 Fire Backup you "
				+ "control from the game to reduce the cost required to cast Ifrit by 2.[[br]]Choose 1 Forward. Deal it 9000 damage.");
	}

	private static CardData vayneForBackups() {
		return dealt("Vayne", "Lightning", "Forward", 8, 8000, "Consul", "DFF", "Before paying the cost to cast Vayne, you can remove any number "
				+ "of active Backups you control from the game to reduce the cost required to cast Vayne by 4 for each Backup you removed this way.");
	}

	private static CardData uneiForSummons() {
		return dealt("Unei", "Earth/Water", "Forward", 6, 9000, "Magus", "III", "Before paying the cost to cast Unei, you can remove a total of 2 "
				+ "Earth and/or Water Summons in your Break Zone from the game to reduce the cost required to cast Unei by 2.");
	}

	/** Whether {@code isP1} can cast {@code card} from its hand at a discounted price. */
	private static boolean castsAtADiscount(MainWindow mw, CardData card, boolean isP1) {
		if (!isP1) { p2Holds(mw, card); return new ComputerPlayer(mw).hasLegalHandCast(); }
		mw.gameState.getIdentity().put(card, true);
		mw.gameState.getP1Hand().add(card);
		return mw.costs.canAffordAltCost(card, 0);
	}

	private static MainWindow mainPhaseOf(boolean isP1) {
		MainWindow mw = new MainWindow();
		advanceTo(mw, isP1 ? GameState.Player.P1 : GameState.Player.P2, GameState.GamePhase.MAIN_1);
		return mw;
	}

	@Test
	void aDiscountedCostTakesAnyCpBesideOneOfTheCardsElement() {
		record Row(boolean can, String... backups) {}
		for (Row row : List.of(
				new Row(true, "Lightning", "Lightning", "Ice", "Ice"),
				new Row(false, "Lightning", "Ice", "Ice", "Ice"),          // the Backup handed over makes no CP
				new Row(false, "Lightning", "Lightning", "Ice"),           // 2 CP of the 3
				new Row(false, "Ice", "Ice", "Ice", "Ice", "Ice")))        // nothing to hand over
			for (boolean isP1 : new boolean[] {true, false}) {
				MainWindow mw = mainPhaseOf(isP1);
				payers(mw, isP1, row.backups());
				assertEquals(row.can(), castsAtADiscount(mw, kainForABackup(), isP1), String.join(",", row.backups()) + (isP1 ? ", P1" : ", the CPU"));
			}
	}

	@Test
	void aFieldDiscountComesOffADiscountedCostToo() {
		for (boolean isP1 : new boolean[] {true, false}) {
			MainWindow mw = mainPhaseOf(isP1);
			CardData cheaper = dealt("Cheaper", "Light", "Forward", 1, 1000, null, null, "The cost required to cast your Forwards is reduced by 1.");
			if (isP1) placeP1Forward(mw, cheaper); else placeP2Forward(mw, cheaper);
			payers(mw, isP1, "Lightning", "Lightning", "Ice");
			CardData kain = kainForABackup();
			assertEquals(2, mw.costs.altReducedCost(kain, isP1, 1));
			assertTrue(castsAtADiscount(mw, kain, isP1), isP1 ? "P1" : "the CPU");
		}
	}

	@Test
	void theCpuPutsABackupIntoTheBreakZoneForKain() {
		MainWindow mw = p2MainPhase();
		payers(mw, false, "Lightning", "Lightning", "Ice", "Ice");
		CardData kain = kainForABackup();
		p2Holds(mw, kain);
		assertTrue(new ComputerPlayer(mw).castFromHandIfAble());
		assertEquals(List.of(kain), mw.p2ForwardCards);
		assertEquals(List.of("Lightning"), mw.gameState.getP2BreakZone().stream().map(CardData::element).toList());
		assertEquals(3, Arrays.stream(mw.p2BackupCards).filter(Objects::nonNull).count());
	}

	@Test
	void theCpuPaysEachOtherKindOfDiscount() {
		MainWindow mw = p2MainPhase();                                             // a Crystal
		placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
		payers(mw, false, "Fire", "Ice");
		mw.gameState.addP2Crystals(1);
		p2Holds(mw, bahamutForACrystal());
		assertTrue(new ComputerPlayer(mw).castFromHandIfAble());
		assertEquals(0, mw.gameState.getP2Crystals());

		mw = p2MainPhase();                                                        // a Backup out of the game
		placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
		payers(mw, false, "Fire", "Fire", "Ice");
		p2Holds(mw, ifritForABackup());
		assertTrue(new ComputerPlayer(mw).castFromHandIfAble());
		assertEquals(List.of("Fire"), mw.gameState.getP2PermanentRfp().stream().map(CardData::element).toList());

		mw = p2MainPhase();                                                        // cards out of the Break Zone
		payers(mw, false, "Earth", "Water", "Ice", "Ice");
		buryP2(mw, makeSummon("Golem", "Earth", 1, "Draw 1 card."), makeSummon("Leviathan", "Water", 1, "Draw 1 card."));
		CardData unei = uneiForSummons();
		p2Holds(mw, unei);
		assertTrue(new ComputerPlayer(mw).castFromHandIfAble());
		assertEquals(List.of(unei), mw.p2ForwardCards);
		assertEquals(2, mw.gameState.getP2PermanentRfp().size());

		mw = p2MainPhase();                                                        // as many Backups as it takes
		payers(mw, false, "Fire", "Fire");
		CardData vayne = vayneForBackups();
		p2Holds(mw, vayne);
		assertTrue(new ComputerPlayer(mw).castFromHandIfAble());
		assertEquals(List.of(vayne), mw.p2ForwardCards);
		assertEquals(2, mw.gameState.getP2PermanentRfp().size());
	}

	@Test
	void theCpuPaysInFullWhenItsBackupsCan() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
		payers(mw, false, "Fire", "Fire", "Fire", "Fire");
		mw.gameState.addP2Crystals(1);
		p2Holds(mw, bahamutForACrystal());
		assertTrue(new ComputerPlayer(mw).castFromHandIfAble());
		assertEquals(1, mw.gameState.getP2Crystals());

		mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
		payers(mw, false, "Fire", "Fire", "Fire", "Fire");
		p2Holds(mw, ifritForABackup());
		assertTrue(new ComputerPlayer(mw).castFromHandIfAble());
		assertEquals(List.of(), mw.gameState.getP2PermanentRfp());
	}

	@Test
	void aCardThatMayNotEnterTheFieldStaysWhereItWas() {
		record From(String effect, Function<MainWindow, List<CardData>> zone) {}
		Function<MainWindow, List<CardData>> deck = mw -> new ArrayList<>(mw.gameState.getP2MainDeck());
		for (From from : List.of(
				new From("Choose 1 %s in your Break Zone. Play it onto the field.", mw -> mw.gameState.getP2BreakZone()),
				new From("Search for 1 %s of cost 2 and play it onto the field.", deck),
				new From("Reveal the top card of your deck. If it is a %s, play it onto the field.", deck),
				new From("Play 1 %s from your hand onto the field.", mw -> mw.gameState.getP2Hand())))
			for (int i = 0; i < 3; i++)
				for (boolean bar : new boolean[] {true, false}) {
					Barred b = barred().get(i);
					MainWindow mw = p2MainPhase();
					if (bar) b.seat().accept(mw);
					if (from.effect().contains("Break Zone")) buryP2(mw, b.card());
					else if (from.effect().contains("deck") || from.effect().startsWith("Search")) stackP2Deck(mw, b.card());
					else p2Holds(mw, b.card());
					p2Resolves(mw, String.format(from.effect(), b.card().type()));
					String what = from.effect() + " — " + (bar ? b.why() : "nothing in its way");
					assertEquals(bar, from.zone().apply(mw).contains(b.card()), what);
					assertEquals(!bar, mw.p2ForwardCards.contains(b.card()) || Arrays.asList(mw.p2BackupCards).contains(b.card()), what);
				}
	}

	@Test
	void aCardPlayingItselfStaysWhereItWasTheSame() {
		for (Barred b : barred()) {
			MainWindow mw = p2MainPhase();
			b.seat().accept(mw);
			buryP2(mw, b.card());
			mw.buildGameContext(false).returnSourceFromBreakZoneToField(b.card(), false);
			assertTrue(mw.gameState.getP2BreakZone().contains(b.card()), "Break Zone — " + b.why());

			mw = p2MainPhase();
			b.seat().accept(mw);
			p2Holds(mw, b.card());
			asAbilityOf(mw, b.card(), false, () -> { });
			mw.buildGameContext(false).playSourceFromHandOntoField(b.card());
			assertTrue(mw.gameState.getP2Hand().contains(b.card()), "hand — " + b.why());

			mw = p2MainPhase();
			b.seat().accept(mw);
			mw.gameState.getIdentity().put(b.card(), false);
			mw.gameState.addToPermanentRfp(b.card(), false);
			mw.buildGameContext(false).playSourceFromRfpOntoField(b.card());
			assertTrue(mw.gameState.getP2PermanentRfp().contains(b.card()), "removed from the game — " + b.why());
		}
	}

	@Test
	void aSearchForTwoTakesOnlyWhatMayEnterTogether() {
		record Pair(int in, int freeSlots, CardData a, CardData b) {}
		for (Pair p : List.of(
				new Pair(1, 1, makePlainBackup("A", "Fire", 2), makePlainBackup("B", "Ice", 2)),
				new Pair(2, 2, makePlainBackup("A", "Fire", 2), makePlainBackup("B", "Ice", 2)),
				new Pair(0, 0, makePlainBackup("A", "Fire", 2), makePlainBackup("B", "Ice", 2)),
				new Pair(1, 5, makeForward("A", "Fire", 2, 5000), makeForward("A", "Ice", 2, 5000)),
				new Pair(1, 5, makeForward("A", "Light", 2, 5000), makeForward("B", "Dark", 2, 5000)),
				new Pair(2, 5, makeForward("A", "Fire", 2, 5000), makeForward("B", "Dark", 2, 5000)))) {
			MainWindow mw = p2MainPhase();
			for (int i = p.freeSlots(); i < 5; i++) placeBackup(mw, makePlainBackup("Row " + i, "Water", 1), false);
			stackP2Deck(mw, p.a(), p.b());
			p2Resolves(mw, "Search for up to 2 " + p.a().type() + "s of cost 2 or less and play them onto the field.");
			assertEquals(2 - p.in(), mw.gameState.getP2MainDeck().size(), p.a().element() + " and " + p.b().element() + ", " + p.freeSlots() + " free");
		}
	}

	@Test
	void aBackupPlacedWithNoSlotFreeGoesToTheBreakZone() {
		for (boolean isP1 : new boolean[] {true, false}) {
			MainWindow mw = new MainWindow();
			payers(mw, isP1, "Water", "Water", "Water", "Water", "Water");
			CardData late = makePlainBackup("Late", "Fire", 1);
			mw.gameState.getIdentity().put(late, isP1);
			if (isP1) mw.placeCardInFirstBackupSlot(late); else mw.placeP2CardInFirstBackupSlot(late);
			assertTrue((isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()).contains(late));
		}
	}

	@Test
	void lasswellDullsAndFreezesOnlyADamagedForward() {
		String text = "When Lasswell enters the field or attacks, choose 1 Forward. If it has received damage this turn, dull it and Freeze it.";
		for (boolean damaged : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			for (int power : new int[] {9000, 8000, 9500}) placeP1Forward(mw, makeForward("Foe " + power, "Wind", 5, power));
			if (damaged) mw.p1ForwardDamage.set(1, 1000);
			p2Enters(mw, dealt("Lasswell", "Ice", "Forward", 4, 8000, "Knight", "FFBE", text));
			assertEquals(List.of(CardState.ACTIVE, damaged ? CardState.DULL : CardState.ACTIVE, CardState.ACTIVE), mw.p1ForwardStates);
			assertEquals(List.of(false, damaged, false), mw.p1ForwardFrozen);
		}
	}

	@Test
	void squallDamagesOnlyADullForward() {
		String text = "When Squall enters the field, choose 1 Forward. If it is dull, deal it 8000 damage.";       // 10-033L, PR-155 Laguna
		for (boolean dull : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			for (int power : new int[] {7000, 9000, 6000}) placeP1Forward(mw, makeForward("Foe " + power, "Fire", 5, power));
			if (dull) mw.p1ForwardStates.set(1, CardState.DULL);
			p2Enters(mw, dealt("Squall", "Ice", "Forward", 5, 9000, "SeeD", "VIII", text));
			assertEquals(List.of(0, dull ? 8000 : 0, 0), mw.p1ForwardDamage, dull ? "the dull one" : "all active");
		}
	}

	@Test
	void gladiatorBreaksOnlyAForwardThatBlocked() {
		for (boolean blocked : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			CardData dear = makeForward("Dear", "Fire", 9, 9000), blocker = makeForward("Blocker", "Fire", 2, 5000);
			placeP1Forward(mw, dear);
			placeP1Forward(mw, blocker);
			if (blocked) mw.autoAbilityTriggers.triggerAutoAbilitiesForBlock(blocker, true);
			abilityOf(mw, gladiator(), false, "Choose 1 Forward. If it blocked a Forward this turn, break it.");
			assertEquals(blocked ? List.of(dear) : List.of(dear, blocker), mw.p1ForwardCards);
		}
	}

	@Test
	void theCpuKeepsAnEffectNoForwardMeetsTheConditionOf() {
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, makeForward("Own", "Fire", 2, 5000));
		CardData foe = makeForward("Foe", "Fire", 5, 9000), gladiator = gladiator();
		placeP1Forward(mw, foe);
		CardData moomba = makeSummon("Moomba", "Ice", 2, "Choose 1 Forward. If it is dull or has received damage, break it.");      // 27-031H
		ComputerPlayer cpu = new ComputerPlayer(mw);
		assertTrue(cpu.harmWouldOnlyHitP2(gladiator.actionAbilities().get(0), gladiator));
		assertFalse(cpu.summonHasSomethingToHit(moomba));
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBlock(foe, true);
		mw.p1ForwardStates.set(0, CardState.DULL);
		assertFalse(cpu.harmWouldOnlyHitP2(gladiator.actionAbilities().get(0), gladiator));
		assertTrue(cpu.summonHasSomethingToHit(moomba));
	}

	/** Damage taken by a P1 and a P2 Forward of {@code cost}, each dealt 1000 by an ability of P2's {@code dealer}. */
	private static List<Integer> thousandDealtBy(MainWindow mw, CardData dealer, int cost) {
		List<Integer> taken = new ArrayList<>();
		for (boolean onP1 : new boolean[] {true, false}) {
			CardData hit = makeForward("Hit " + cost, "Water", cost, 9000);
			if (onP1) placeP1Forward(mw, hit); else placeP2Forward(mw, hit);
			int at = (onP1 ? mw.p1ForwardCards : mw.p2ForwardCards).indexOf(hit);
			asAbilityOf(mw, dealer, false, () -> mw.buildGameContext(false)
					.damageTarget(new ForwardTarget(onP1, at, ForwardTarget.CardZone.FORWARD), 1000));
			taken.add((onP1 ? mw.p1ForwardDamage : mw.p2ForwardDamage).get(at));
		}
		return taken;
	}

	@Test
	void palomRaisesDamageDealtToAnyForward() {
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, dealt("Palom", "Fire", "Forward", 4, 7000, "Black Mage", "IV",
				"If a Forward is dealt damage, the damage increases by 1000 instead."));
		assertEquals(List.of(2000, 2000), thousandDealtBy(mw, makeForward("Dealer", "Ice", 1, 1000), 3));
	}

	@Test
	void cidPollendinasDamageIsRaisedAgainstADearForward() {
		String text = "If Cid Pollendina deals damage to a Forward of cost 5 or more, increase the damage by 4000 instead.";
		for (int cost : new int[] {5, 4}) {
			MainWindow mw = p2MainPhase();
			CardData cid = dealt("Cid Pollendina", "Wind", "Forward", 4, 8000, "Engineer", "IV", text);
			placeP2Forward(mw, cid);
			int taken = cost == 5 ? 5000 : 1000;
			assertEquals(List.of(taken, taken), thousandDealtBy(mw, cid, cost));
		}
	}

	@Test
	void aBoostToTheChosenCardsDamageIsGivenToItsOwn() {
		record Boost(String text, List<Integer> taken) {}
		for (Boost b : List.of(
				new Boost("Choose 1 Forward. If it deals damage to a Forward opponent controls this turn, the damage increases by 2000 instead.",
						List.of(3000, 1000)),                                                                            // 20-091C Illusionist
				new Boost("Choose 1 Character. If it deals damage to a Forward this turn, increase the damage by 2000 instead.",
						List.of(3000, 3000)))) {                                                                         // 5-010C Manasvin Warmech
			for (int run = 0; run < 4; run++) {
				MainWindow mw = p2MainPhase();
				placeP1Forward(mw, makeForward("Foe", "Fire", 9, 9000));
				CardData dealer = makeForward("Dealer", "Ice", 1, 1000);
				placeP2Forward(mw, dealer);
				abilityOf(mw, makeForward("Source", "Fire", 1, 1000), false, b.text());
				assertEquals(b.taken(), thousandDealtBy(mw, dealer, 3), b.text());
			}
		}
	}

	@Test
	void theCpusLoneFreezePassesOverAFrozenForward() {
		for (int run = 0; run < 4; run++) {
			MainWindow mw = p2MainPhase();
			for (int power : new int[] {9000, 5000, 8000}) placeP1Forward(mw, makeForward("Foe " + power, "Fire", 5, power));
			mw.p1ForwardStates.set(0, CardState.DULL);
			mw.p1ForwardFrozen.set(0, true);
			mw.p1ForwardStates.set(1, CardState.DULL);
			abilityOf(mw, makeForward("Source", "Ice", 1, 1000), false, "Choose 1 Forward opponent controls. Freeze it.");
			assertEquals(List.of(true, true, false), mw.p1ForwardFrozen);
		}
	}

	// =========================================================================================
	// Costs printed "(instead of paying the CP cost)", as the CPU pays them: Crystals and CP (24-010C
	// Cetia, 27-027L Kefka, 20-075L Cecil), active cards dulled (9-043R Vaan, 26-027R Kujata, 30-085R
	// Lucielle Ovis), cards out of its Break Zone (21-123H Darkness Manifest) and Backups removed from
	// the game (18-123L Sonon).
	// =========================================================================================

	private static CardData cetiaForACrystal() {
		return dealt("Cetia", "Fire", "Forward", 4, 8000, "Warrior of the Crystal", "FFBE", "You can pay 《2》《C》 (instead of paying the CP cost) to cast "
				+ "Cetia.");
	}

	private static CardData kefkaForThreeBackups() {
		return dealt("Kefka", "Ice", "Forward", 8, 9000, "Mage", "VI", "You can pay 《Ice》《Earth》《Lightning》 (instead of paying the CP cost) to cast "
				+ "Kefka. You can only pay this cost with CP produced by Backups.");
	}

	private static CardData cecilForAPointOfDamage() {
		return dealt("Cecil", "Earth", "Forward", 5, 9000, "Dark Knight", "IV", "You can pay 《Earth》《Water》 (instead of paying the CP cost) to cast "
				+ "Cecil. If you do so, when Cecil enters the field, Cecil deals you 1 point of damage.");
	}

	private static CardData vaanForTwoSkyPirates() {
		return dealt("Vaan", "Wind", "Forward", 3, 7000, "Sky Pirate", "XII", "You can dull 2 active Job Sky Pirate Forwards you control (instead of "
				+ "paying the CP cost) to play Vaan from your hand onto the field.");
	}

	private static CardData kujataForTwoIceForwards() {
		return dealt("Kujata", "Ice", "Summon", 3, 0, null, "VII", "During your turn, you can dull 2 active Ice Forwards you control (instead of paying "
				+ "the CP cost) to cast Kujata.[[br]]Choose 1 dull Forward. Break it.");
	}

	private static CardData odinForTwoLightningForwards() {
		return dealt("Odin", "Lightning", "Summon", 3, 0, null, "IX", "During your turn, you can dull 2 active Lightning Forwards you control (instead of "
				+ "paying the CP cost) to cast Odin.[[br]]Select 1 of the 2 following actions.[[br]]\"Choose 1 Forward of cost 4 or less. Break it.\""
				+ "[[br]]\"Choose 1 Forward with 《LB》 of cost 6 or less. Break it.\"");
	}

	private static CardData lucielleForAKing() {
		return dealt("Lucielle Ovis", "Lightning", "Forward", 3, 7000, "Princess", "FFBE", "You can dull 1 active Job King you control (instead of paying "
				+ "the CP cost) to cast Lucielle Ovis.");
	}

	private static CardData darknessManifestForFour() {
		return dealt("Darkness Manifest", "Dark", "Forward", 7, 9000, "Chaos", "SOPFFO", "You can pay 《2》 and remove 1 Fire, 1 Wind, 1 Earth and 1 Water "
				+ "Character in your Break Zone from the game (instead of paying the CP cost) to cast Darkness Manifest.");
	}

	private static CardData sononForTwoBackups() {
		return dealt("Sonon", "Earth/Lightning", "Forward", 4, 8000, "Warrior", "VII", "You can remove 1 Earth Backup you control and 1 Lightning Backup "
				+ "you control from the game (instead of paying the CP cost) to cast Sonon.[[br]]When Sonon enters the field, choose 1 Forward and up to "
				+ "1 other Forward. Until the end of the turn, the former gains +5000 power and the latter loses 5000 power.");
	}

	/** Forwards of {@code element} on P2's side, free to attack this turn if {@code ready}. */
	private static void p2Forwards(MainWindow mw, String job, String element, int n, int power, boolean ready) {
		for (int i = 0; i < n; i++) {
			placeP2Forward(mw, dealt(element + " Forward " + i, element, "Forward", 1, power, job, null, ""));
			mw.p2ForwardPlayedOnTurn.set(mw.p2ForwardCards.size() - 1, ready ? 0 : mw.gameState.getTurnNumber());
		}
	}

	private static void p2HasTaken(MainWindow mw, int damage) {
		for (int i = 0; i < damage; i++) mw.gameState.getP2DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));
	}

	private static boolean cpuCasts(MainWindow mw, CardData... hand) {
		p2Holds(mw, hand);
		return new ComputerPlayer(mw).castFromHandIfAble();
	}

	@Test
	void theCpuPaysCrystalsInsteadOfACpCost() {
		MainWindow mw = p2MainPhase();
		payers(mw, false, "Ice", "Ice");                                          // 《2》 of any Element
		mw.gameState.addP2Crystals(1);
		CardData cetia = cetiaForACrystal();
		assertTrue(cpuCasts(mw, cetia));
		assertEquals(List.of(cetia), mw.p2ForwardCards);
		assertEquals(0, mw.gameState.getP2Crystals());

		mw = p2MainPhase();                                                        // no Crystal
		payers(mw, false, "Ice", "Ice");
		assertFalse(cpuCasts(mw, cetiaForACrystal()));

		mw = p2MainPhase();                                                        // Backups for the full price keep it
		payers(mw, false, "Fire", "Fire", "Fire", "Fire");
		mw.gameState.addP2Crystals(1);
		assertTrue(cpuCasts(mw, cetiaForACrystal()));
		assertEquals(1, mw.gameState.getP2Crystals());
	}

	@Test
	void theCpuPaysKefkaWithOneBackupOfEachElementAndNoDiscard() {
		MainWindow mw = p2MainPhase();
		payers(mw, false, "Ice", "Earth", "Lightning");
		CardData kefka = kefkaForThreeBackups();
		assertTrue(cpuCasts(mw, kefka));
		assertEquals(List.of(kefka), mw.p2ForwardCards);

		mw = p2MainPhase();
		payers(mw, false, "Ice", "Earth", "Earth");
		assertFalse(cpuCasts(mw, kefkaForThreeBackups(), makeForward("Spare", "Lightning", 9, 9000)));
	}

	@Test
	void theCpuTakesCecilsDamageUnlessItCouldLoseByIt() {
		record Row(boolean can, int damage, String attackerText) {}
		for (Row row : List.of(
				new Row(true, 0, ""),
				new Row(true, 5, ""),                                              // Cecil blocks the attacker
				new Row(false, 5, "Foe cannot be blocked."),
				new Row(false, 6, ""))) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, dealt("Foe", "Water", "Forward", 5, 9000, null, null, row.attackerText()));
			payers(mw, false, "Earth", "Water");
			p2HasTaken(mw, row.damage());
			assertEquals(row.can(), cpuCasts(mw, cecilForAPointOfDamage()), row.toString());
		}
	}

	@Test
	void theCpuDullsOnlyForwardsWithNoAttackToMake() {
		for (boolean ready : new boolean[] {false, true}) {
			MainWindow mw = p2MainPhase();
			p2Forwards(mw, "Sky Pirate", "Fire", 2, 5000, ready);
			CardData vaan = vaanForTwoSkyPirates();
			p2Holds(mw, vaan);
			assertEquals(!ready, new ComputerPlayer(mw).hasLegalHandCast(), "Main Phase 1, able to attack: " + ready);
			advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_2);
			assertTrue(new ComputerPlayer(mw).castFromHandIfAble());
			assertEquals(List.of(CardState.DULL, CardState.DULL), mw.p2ForwardStates.subList(0, 2));
			assertTrue(mw.p2ForwardCards.contains(vaan));
		}
	}

	@Test
	void theCpuKeepsTheBlockersItNeedsToLive() {
		for (int damage : new int[] {0, 6}) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
			mw.p1ForwardStates.set(0, CardState.DULL);
			p2Forwards(mw, null, "Ice", 2, 5000, false);
			p2HasTaken(mw, damage);
			assertEquals(damage == 0, cpuCasts(mw, kujataForTwoIceForwards()), damage + " damage");
		}
	}

	@Test
	void theCpuDullsAKingBackupBeforeAForwardAndBeforeThreeForCp() {
		MainWindow mw = p2MainPhase();
		p2Forwards(mw, "King", "Fire", 1, 5000, false);
		placeBackup(mw, dealt("Regis", "Fire", "Backup", 1, 0, "King", null, ""), false);
		payers(mw, false, "Lightning", "Lightning", "Lightning");
		assertTrue(cpuCasts(mw, lucielleForAKing()));
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0));
		assertEquals(CardState.DULL, mw.p2BackupStates[0]);
		assertEquals(1, Arrays.stream(mw.p2BackupStates).filter(s -> s == CardState.DULL).count());
	}

	@Test
	void theCpuDullsNothingForASummonThatReachesOnlyItsOwn() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Active", "Water", 5, 9000));
		p2Forwards(mw, null, "Ice", 3, 5000, false);
		mw.p2ForwardStates.set(2, CardState.DULL);
		assertFalse(cpuCasts(mw, kujataForTwoIceForwards()));

		for (int cost : new int[] {4, 9}) {                                        // neither of Odin's options takes a cost 9
			mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Water", cost, 9000));
			p2Forwards(mw, null, "Lightning", 2, 5000, false);
			assertEquals(cost == 4, cpuCasts(mw, odinForTwoLightningForwards()), "a Forward of cost " + cost);
		}
	}

	@Test
	void aTwoElementCardInTheBreakZonePaysForOneElementOfDarknessManifest() {
		for (boolean isP1 : new boolean[] {true, false})
			for (String fourth : new String[] {"Ice", "Fire", "Wind"}) {
				MainWindow mw = mainPhaseOf(isP1);
				payers(mw, isP1, "Ice", "Ice");
				List<CardData> breakZone = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				for (String e : List.of("Fire/Wind", "Earth", "Water", fourth)) breakZone.add(makeForward(e, e, 1, 1000));
				assertEquals(!fourth.equals("Ice"), castsAtADiscount(mw, darknessManifestForFour(), isP1), fourth + ", " + (isP1 ? "P1" : "the CPU"));
			}
	}

	@Test
	void theCpuRemovesTwoBackupsForSononOnlyToTakeAForward() {
		for (int power : new int[] {5000, 9000}) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Water", 3, power));
			payers(mw, false, "Earth", "Lightning");
			mw.p2BackupStates[0] = mw.p2BackupStates[1] = CardState.DULL;
			assertEquals(power == 5000, cpuCasts(mw, sononForTwoBackups()), power + " power");
			assertEquals(power == 5000 ? 2 : 0, mw.gameState.getP2PermanentRfp().size());
		}
	}

	private static CardData moombaForTwoOfCategoryVIII() {
		return dealt("Moomba", "Ice", "Summon", 3, 0, null, "VIII", "You can dull 2 active Category VIII Forwards you control (instead of paying the CP "
				+ "cost) to cast Moomba.[[br]]Choose 1 Forward. If it is dull or has received damage, break it.");
	}

	/** P1's turn at {@code phase}, with a dull "Attacker" and an active "Resting" of P1's. */
	private static MainWindow p1HasAttackedAt(GameState.GamePhase phase) {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, phase);
		placeP1Forward(mw, makeForward("Attacker", "Water", 4, 9000));
		placeP1Forward(mw, makeForward("Resting", "Water", 6, 9000));
		mw.p1ForwardStates.set(0, CardState.DULL);
		return mw;
	}

	@Test
	void theCpuDullsForMoombaOnceYourAttacksAreOver() {
		record Row(boolean plays, GameState.GamePhase phase, PriorityWindow window, boolean frozen) {}
		for (Row row : List.of(
				new Row(true, GameState.GamePhase.MAIN_2, PriorityWindow.MAIN_2_END, false),
				new Row(false, GameState.GamePhase.MAIN_2, PriorityWindow.MAIN_2_END, true),       // it would stay dull
				new Row(false, GameState.GamePhase.ATTACK, PriorityWindow.ATTACK_DECLARED, false))) {
			MainWindow mw = p1HasAttackedAt(row.phase());
			mw.p1DeclaredAttackers.add(mw.p1ForwardCards.get(0));
			for (int i = 0; i < 2; i++) placeP2Forward(mw, dealt("Student " + i, "Fire", "Forward", 1, 1000, null, "VIII", ""));
			mw.p2ForwardFrozen.set(0, row.frozen());
			p2Holds(mw, moombaForTwoOfCategoryVIII());

			assertEquals(row.plays(), new ComputerPlayer(mw).playInWindow(row.window(), null), row.toString());
			resolveStack(mw);

			assertEquals(row.plays() ? List.of("Resting") : List.of("Attacker", "Resting"), mw.p1ForwardCards.stream().map(CardData::name).toList());
			assertEquals(row.plays() ? 2 : 0, mw.p2ForwardStates.stream().filter(s -> s == CardState.DULL).count());
		}
	}

	@Test
	void aSummonForYourTurnDullsNothingOnTheOpponents() {
		MainWindow mw = p1HasAttackedAt(GameState.GamePhase.MAIN_2);
		p2Forwards(mw, null, "Ice", 2, 1000, false);
		p2Holds(mw, kujataForTwoIceForwards());
		assertFalse(new ComputerPlayer(mw).playInWindow(PriorityWindow.MAIN_2_END, null));
	}

	@Test
	void theCpuAmbushesWithSononWhereHisArrivalTakesAForward() {
		for (int power : new int[] {5000, 6000}) {
			MainWindow mw = p1HasAttackedAt(GameState.GamePhase.ATTACK);
			CardData target = makeForward("Target", "Water", 3, power);
			placeP1Forward(mw, target);
			payers(mw, false, "Earth", "Lightning");
			mw.p2BackupStates[0] = mw.p2BackupStates[1] = CardState.DULL;
			CardData sonon = dealt("Sonon", "Earth/Lightning", "Forward", 4, 8000, "Warrior", "VII", "Back Attack[[br]]" + sononForTwoBackups().textEn());
			p2Holds(mw, sonon);

			assertEquals(power == 5000, new ComputerPlayer(mw).playInWindow(PriorityWindow.ATTACK_PREPARATION, null), power + " power");
			resolveStack(mw);

			assertEquals(power == 5000, mw.p2ForwardCards.contains(sonon));
			assertEquals(power != 5000, mw.p1ForwardCards.contains(target));
			assertEquals(2, mw.p1ForwardCards.stream().filter(c -> c.power() == 9000).count());
		}
	}

	// =========================================================================================
	// Opus 8 sweep. (Board behaviour.) A burst whose options are printed on lines of their own
	// (8-010H Amarant and nine more); "if your opponent controls any dull Forwards" (8-035H Squall);
	// "your opponent's next turn" (8-067R Ark Angel TT); a toll on "it cannot attack or block"
	// (8-071H Undead Princess, 5-088C, 7-081C); "Card Name X or Job Y" with no type (8-108R Rude,
	// 4-013C Zack); "When Rufus or a Job Y" as Rufus breaks (8-109L, B-048); damage to a party's
	// others (8-086C Moogle Knight, 1-165C Knight); "a Job X or a Card Name X" (8-126H Freya,
	// 21-044C Dancer). In the CPU's hands: 8-052C Thief's Element, 8-097H Jake's Haste.
	// =========================================================================================

	@Test
	void aBurstTakesTheOptionsPrintedBelowIt() {
		String menu = "[[ex]]EX BURST[[/]] When Bursting enters the field, select 1 of the 2 following actions.[[br]] \"Choose 1 Forward "
				+ "opponent controls. Deal it 7000 damage.\"[[br]]   \"Choose 1 Monster of cost 3 or less opponent controls. Break it.\"";
		for (String after : List.of("", "[[br]]   At the end of each of your turns, draw 1 card.")) {     // 15-048L Kain goes on
			CardData c = dealt("Bursting", "Fire", "Forward", 4, 8000, null, null, menu + after);
			assertEquals("select 1 of the 2 following actions. \"Choose 1 Forward opponent controls. Deal it 7000 damage.\" \"Choose 1 Monster "
					+ "of cost 3 or less opponent controls. Break it.\"", c.exBurstEffect());
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
			mw.gameState.getIdentity().put(c, false);
			mw.autoAbilityTriggers.triggerExBurst(c, false);
			resolveStack(mw);
			assertEquals(7000, mw.p1ForwardDamage.get(0));
		}
		assertEquals("draw 1 card.", dealt("Plain", "Fire", "Forward", 4, 8000, null, null,
				"[[ex]]EX BURST[[/]] When Plain enters the field, draw 1 card.[[br]] \"Quoted.\"").exBurstEffect());
	}

	@Test
	void squallMakesAnOpponentWithADullForwardDiscard() {
		String text = "When Squall enters the field, if your opponent controls any dull Forwards, your opponent discards 1 card from his/her hand.";
		for (int dull : new int[] {0, 1, 2}) {
			// The CPU is the one to discard, so nobody is asked.
			MainWindow mw = new MainWindow();
			for (int i = 0; i < 2; i++) {
				placeP2Forward(mw, makeForward("Foe " + i, "Fire", 1, 5000));
				mw.p2ForwardStates.set(i, i < dull ? CardState.DULL : CardState.ACTIVE);
			}
			p2Holds(mw, makeForward("Held", "Fire", 1, 1000));
			CardData squall = dealt("Squall", "Ice", "Forward", 4, 8000, "SeeD", "VIII", text);
			abilityOf(mw, squall, true, squall.autoAbilities().get(0).effectText());
			assertEquals(dull > 0 ? 0 : 1, mw.gameState.getP2Hand().size(), dull + " dull");
		}
	}

	@Test
	void aConditionNobodyReadsKeepsTheDiscardFromHappening() {
		CardData source = makeForward("Source", "Ice", 1, 1000);
		assertNull(ActionResolver.parse("if the moon is full, your opponent discards 1 card.", source));
		assertNotNull(ActionResolver.parse("your opponent discards 1 card.", source));
	}

	private static final String ARK_ANGEL_TT = "choose 1 dull Forward opponent controls. At the end of your opponent's next turn, break it.";

	/** P2's queue for the end of P1's turn, run. */
	private static void p1TurnEnds(MainWindow mw) {
		mw.fireEndOfTurnEffects(true);
		resolveStack(mw);
	}

	@Test
	void arkAngelTtBreaksAtTheEndOfTheNextTurnOfItsOpponent() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Active", "Fire", 9, 20000));
		placeP1Forward(mw, makeForward("Dull", "Fire", 1, 1000));
		mw.p1ForwardStates.set(1, CardState.DULL);
		CardData active = mw.p1ForwardCards.get(0);
		abilityOf(mw, makeForward("Ark Angel TT", "Wind", 4, 7000), false, ARK_ANGEL_TT);
		mw.fireEndOfTurnEffects(false);
		assertEquals(2, mw.p1ForwardCards.size(), "still P2's turn");
		mw.p1ForwardStates.set(1, CardState.ACTIVE);
		p1TurnEnds(mw);
		assertEquals(List.of(active), mw.p1ForwardCards);

		mw = p2MainPhase();                                                        // nothing dull to choose
		placeP1Forward(mw, active);
		abilityOf(mw, makeForward("Ark Angel TT", "Wind", 4, 7000), false, ARK_ANGEL_TT);
		p1TurnEnds(mw);
		assertEquals(List.of(active), mw.p1ForwardCards);
	}

	@Test
	void arkAngelTtOnItsOpponentsTurnWaitsForTheOneAfter() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		placeP1Forward(mw, makeForward("Dull", "Fire", 1, 1000));
		mw.p1ForwardStates.set(0, CardState.DULL);
		abilityOf(mw, makeForward("Ark Angel TT", "Wind", 4, 7000), false, ARK_ANGEL_TT);
		p1TurnEnds(mw);
		assertEquals(1, mw.p1ForwardCards.size(), "the turn under way is not the next one");
		mw.fireEndOfTurnEffects(false);
		p1TurnEnds(mw);
		assertEquals(List.of(), mw.p1ForwardCards);
	}

	@Test
	void theTollOnAttackingAndBlockingCanBePaid() {
		record Toll(int price, String text) {}
		for (Toll toll : List.of(new Toll(3, "choose 1 Forward. If your opponent doesn't pay 《3》, it cannot attack or block this turn."),
				new Toll(1, "Choose 1 Forward opponent controls. If your opponent doesn't pay 《1》, it cannot attack or block this turn.")))
			for (boolean able : new boolean[] {true, false}) {
				MainWindow mw = new MainWindow();                              // P1's ability, so the CPU is asked to pay
				CardData target = makeForward("Target", "Fire", 5, 9000), source = makeForward("Undead Princess", "Earth", 3, 7000);
				placeP2Forward(mw, target);
				payers(mw, false, Collections.nCopies(able ? toll.price() : toll.price() - 1, "Fire").toArray(String[]::new));
				asAbilityOf(mw, source, true, () -> {
					GameContext ctx = mw.buildGameContext(true);
					ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
					ActionResolver.parse(toll.text(), source).accept(ctx);
				});
				assertEquals(!able, mw.p2CannotAttack.contains(target), toll + ", able to pay: " + able);
				assertEquals(!able, mw.p2CannotBlock.contains(target), toll + ", able to pay: " + able);
				assertEquals(able ? toll.price() : 0, Arrays.stream(mw.p2BackupStates).filter(s -> s == CardState.DULL).count());
			}
	}

	@Test
	void aNameOrAJobWithNoTypeIsAnyCharacter() {
		String rude = "Choose 1 Card Name Rufus or Job Member of the Turks you control. It gains +1000 power until the end of the turn.";
		for (int hit : new int[] {0, 1}) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, makeForward(hit == 0 ? "Rufus" : "Other", "Fire", 1, 5000));
			placeP2Forward(mw, dealt("Second", "Fire", "Forward", 9, 5000, hit == 1 ? "Member of the Turks" : null, null, ""));
			abilityOf(mw, makePlainBackup("Rude", "Lightning", 2), false, rude);
			assertEquals(6000, mw.effectiveP2ForwardPower(hit));
			assertEquals(5000, mw.effectiveP2ForwardPower(1 - hit));
		}
		String zack = "choose 1 Card Name Cloud or Job SOLDIER in your Break Zone. Add it to your hand.";
		for (CardData in : List.of(makeForward("Cloud", "Fire", 1, 1000), dealt("Kunsel", "Fire", "Forward", 1, 1000, "SOLDIER", null, ""),
				dealt("Lazard", "Fire", "Backup", 1, 0, "SOLDIER", null, ""), makeForward("Tifa", "Fire", 1, 1000))) {
			MainWindow mw = p2MainPhase();
			mw.gameState.getIdentity().put(in, false);
			mw.gameState.getP2BreakZone().add(in);
			abilityOf(mw, makePlainBackup("Zack", "Fire", 3), false, zack);
			assertEquals(in.name().equals("Tifa") ? List.of() : List.of(in), mw.gameState.getP2Hand());
		}
	}

	@Test
	void rufusAnswersHisOwnBreakAsWellAsATurks() {
		record Row(String broken, int damage) {}
		for (Row row : List.of(new Row("Rufus", 5000), new Row("Reno", 5000), new Row("Other", 0))) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Water", 9, 20000));
			placeP2Forward(mw, dealt("Rufus", "Lightning", "Forward", 4, 7000, "President of Shinra", "VII", "When Rufus or a Job Member of the Turks "
					+ "you control is put from the field into the Break Zone, choose 1 active Forward opponent controls. Deal it 5000 damage."));
			placeP2Forward(mw, dealt("Reno", "Lightning", "Forward", 2, 5000, "Member of the Turks", "VII", ""));
			placeP2Forward(mw, makeForward("Other", "Lightning", 2, 5000));
			mw.breakP2Forward(mw.p2ForwardCards.stream().map(CardData::name).toList().indexOf(row.broken()));
			resolveStack(mw);
			assertEquals(row.damage(), mw.p1ForwardDamage.get(0), row.broken());
		}
	}

	@Test
	void aPartyShieldCoversTheOthersInTheParty() {
		record Shield(String text, int self, int partner) {}
		for (Shield shield : List.of(
				new Shield("If a Forward forming a party with Guard receives damage, reduce the damage by 3000 instead.", 4000, 1000),
				new Shield("If Guard or a Forward forming a party with Guard receives damage, the damage decreases by 3000 instead.", 1000, 1000),
				new Shield("If a Forward forming a party with Guard is dealt damage, the damage becomes 0 instead.", 4000, 0)))
			for (boolean party : new boolean[] {true, false}) {
				MainWindow mw = p2MainPhase();
				CardData guard = dealt("Guard", "Water", "Forward", 3, 9000, null, null, shield.text());
				CardData partner = makeForward("Partner", "Water", 1, 9000);
				for (CardData c : List.of(guard, partner, makeForward("Bystander", "Water", 1, 9000))) placeP2Forward(mw, c);
				if (party) mw.p2DeclaredAttackers.addAll(List.of(guard, partner));
				asAbilityOf(mw, makePlainBackup("Dealer", "Fire", 1), true, () -> {
					for (int i = 0; i < 3; i++) mw.buildGameContext(true).damageTarget(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD), 4000);
				});
				assertEquals(List.of(shield.self(), party ? shield.partner() : 4000, 4000), mw.p2ForwardDamage, shield + ", in a party: " + party);
			}
	}

	@Test
	void aJobOrACardNameIsMetByEither() {
		for (String beside : Arrays.asList(null, "job", "name", "other")) {
			MainWindow mw = p2MainPhase();
			CardData freya = dealt("Freya", "Water", "Forward", 4, 8000, "Dragoon", "IX", "If you control a Job Dragoon or a Card Name Dragoon other "
					+ "than Freya, Freya gains Haste.");
			placeP2Forward(mw, freya);
			if (beside != null) placeP2Forward(mw, dealt(beside.equals("name") ? "Dragoon" : "Beside", "Fire", "Forward", 1, 1000,
					beside.equals("job") ? "Dragoon" : null, null, ""));
			boolean met = beside != null && !beside.equals("other");
			assertEquals(met, mw.effectiveP2HasTrait(0, CardData.Trait.HASTE), "beside " + beside);
		}
	}

	@Test
	void theCpuNamesThiefsElementFromTheForwardsItFaces() {
		String text = "Name 1 Element. Your opponent randomly reveals 2 cards from his/her hand. Select 1 card of the same Element as named among "
				+ "them. Your opponent discards this card.";
		GameContext ctx = mock(GameContext.class);
		when(ctx.selectElement(anyString())).thenReturn("Water");
		ActionResolver.parse(text, makeForward("Thief", "Wind", 2, 5000)).accept(ctx);
		InOrder order = inOrder(ctx);
		order.verify(ctx).adviseElementOfOpposingForwards();
		order.verify(ctx).selectElement(anyString());
		order.verify(ctx).opponentRandomRevealsSelectElementDiscard(2, "Water");
	}

	@Test
	void theCpuReadiesADullCardWhateverTheConditionInFront() {
		for (String text : List.of("choose up to 1 Backup you control. If you control Card Name Rikku, activate it.",     // 1-199S and its family
				"choose up to 1 Backup you control. Activate it.")) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, makeForward("Rikku", "Wind", 1, 1000));
			payers(mw, false, "Wind", "Wind", "Wind");
			mw.p2BackupStates[1] = CardState.DULL;
			abilityOf(mw, makeForward("Source", "Wind", 1, 1000), false, text);
			assertEquals(CardState.ACTIVE, mw.p2BackupStates[1], text);
		}
	}

	@Test
	void theCpuGivesHasteToAForwardThatCanStillAttack() {
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, makeForward("Jake", "Wind", 4, 8000));
		placeP2Forward(mw, makeForward("Ready", "Wind", 1, 1000));
		mw.p2ForwardStates.set(0, CardState.DULL);
		abilityOf(mw, mw.p2ForwardCards.get(0), false, "Choose 1 Forward. It gains Haste until the end of the turn.");
		assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE));
		assertTrue(mw.effectiveP2HasTrait(1, CardData.Trait.HASTE));
	}

	// =========================================================================================
	// Extra costs ("If you cast X, you may pay … as an extra cost"), as the CPU pays them: out of its
	// Break Zone (18-084C Ramuh, 18-136S Titan, 18-096C Leviathan), a card in hand (24-065H Fenrir),
	// CP (17-090R Ixion, 27-037C Red Mage, 14-128H Prishe, 24-038H Valefor) or Crystals (28-087H
	// Bahamut SIN); and a Backup put into the Break Zone for CP (8-053H Sherlotta).
	// =========================================================================================

	private static CardData ramuhForTenLightning() {
		return dealt("Ramuh", "Lightning", "Summon", 2, 0, null, null, "If you cast Ramuh, you may remove 10 Lightning cards in your Break Zone from the "
				+ "game as an extra cost.[[br]]   Choose 1 Forward. Deal it 7000 damage. If you paid the extra cost, deal it 15000 damage instead.");
	}

	private static CardData titanForAForward() {
		return dealt("Titan", "Earth", "Summon", 3, 0, null, null, "If you cast Titan, you may remove 1 Forward in your Break Zone from the game as an "
				+ "extra cost.[[br]]   Choose 1 Forward. Deal it damage equal to the power of the Forward removed by the extra cost.");
	}

	private static CardData fenrirForADiscard() {
		return dealt("Fenrir", "Earth", "Summon", 2, 0, null, null, "If you cast Fenrir, you may discard 1 card as an extra cost.[[br]]Choose 1 Forward "
				+ "opponent controls. If its cost is equal to the cost of the card discarded by the extra cost, break it and draw 1 card.");
	}

	private static CardData ixionForThreeMore() {
		return dealt("Ixion", "Lightning", "Summon", 2, 0, null, null, "If you cast Ixion, you may pay an extra 《Lightning》《2》.[[br]]   Break all the "
				+ "Forwards of cost 2 or less. If you paid the extra cost, break all the Forwards of cost 3 or less instead.");
	}

	private static CardData bahamutSin() {
		return dealt("Bahamut SIN", "Lightning", "Summon", 4, 0, null, null, "Select up to 2 of the 2 following actions. If you selected 2 actions, the "
				+ "cost required to cast Bahamut SIN is increased by 《C》《C》.[[br]]\"Choose 1 active Forward. Break it.\"[[br]]\"Choose 1 Forward of cost 3 "
				+ "or less. Break it.\"");
	}

	private static CardData sherlottaForACp() {
		return dealt("Sherlotta", "Wind", "Backup", 2, 0, null, null, "If you pay a CP, you may put Sherlotta into the Break Zone to produce 1 CP of any "
				+ "Element. (You can dull Sherlotta to pay the CP.)");
	}

	/** A Summon P2 cannot cast, with no Monster on the board to choose. */
	private static CardData uncastable(int cost) { return makeSummon("Cost " + cost, "Fire", cost, "Choose 1 Monster. Break it."); }

	private static void p2BreakZone(MainWindow mw, CardData... cards) {
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2BreakZone().add(c);
		}
	}

	/** Leaves P2's deck {@code n} Forwards of {@code element} and {@code cost}. */
	private static void p2Deck(MainWindow mw, int n, String element, int cost) {
		mw.gameState.getP2MainDeck().clear();
		for (int i = 0; i < n; i++) {
			CardData c = makeForward("Deck " + i, element, cost, 5000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().addLast(c);
		}
	}

	@Test
	void theCpuPaysAFreeExtraCostOnlyWhereItBreaksMore() {
		record Row(int power, int inBreakZone, boolean casts, int removed) {}
		for (boolean ownTurn : new boolean[] {true, false})
			for (Row row : List.of(new Row(9000, 10, true, 10), new Row(7000, 10, true, 0), new Row(9000, 9, false, 0))) {
				MainWindow mw = ownTurn ? p2MainPhase() : new MainWindow();
				if (!ownTurn) advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_2);
				placeP1Forward(mw, makeForward("Foe", "Water", 5, row.power()));
				payers(mw, false, "Lightning", "Lightning");
				for (int i = 0; i < row.inBreakZone(); i++) p2BreakZone(mw, makeForward("Spent " + i, "Lightning", 1, 1000));
				p2Holds(mw, ramuhForTenLightning());

				ComputerPlayer cpu = new ComputerPlayer(mw);
				String at = row + (ownTurn ? ", its own turn" : ", P1's turn");
				assertEquals(row.casts(), ownTurn ? cpu.castFromHandIfAble() : cpu.playInWindow(PriorityWindow.MAIN_2_END, null), at);
				resolveStack(mw);
				assertEquals(row.casts(), mw.p1ForwardCards.isEmpty(), at);
				assertEquals(row.removed(), mw.gameState.getP2PermanentRfp().size(), at);
			}
	}

	@Test
	void theCpuRemovesTheWeakestForwardThatLetsTitanBreakOne() {
		for (int spent : new int[] {5000, 3000}) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Big", "Water", 5, 9000));
			placeP1Forward(mw, makeForward("Weak", "Water", 3, 5000));
			payers(mw, false, "Earth", "Earth", "Earth");
			p2BreakZone(mw, makeForward("Strong", "Fire", 4, 8000), makeForward("Enough", "Fire", 6, spent), makeForward("Feeble", "Fire", 1, 1000));

			assertTrue(cpuCasts(mw, titanForAForward()));
			resolveStack(mw);
			assertEquals(List.of("Big"), names(mw.p1ForwardCards));
			assertEquals(List.of(spent == 5000 ? "Enough" : "Strong"), names(mw.gameState.getP2PermanentRfp()));
		}
		MainWindow mw = p2MainPhase();                                             // nothing it could remove breaks Big
		placeP1Forward(mw, makeForward("Big", "Water", 5, 9000));
		payers(mw, false, "Earth", "Earth", "Earth");
		p2BreakZone(mw, makeForward("Strong", "Fire", 4, 8000));
		assertFalse(cpuCasts(mw, titanForAForward()));
	}

	@Test
	void fenrirBreaksAForwardOfTheCostDiscardedForEitherPlayer() {
		for (boolean isP1 : new boolean[] {true, false})
			for (int cost : new int[] {3, 4}) {
				MainWindow mw = mainPhaseOf(isP1);
				CardData foe = makeForward("Foe", "Water", 3, 9000), fenrir = fenrirForADiscard(), given = uncastable(cost);
				if (isP1) placeP2Forward(mw, foe); else placeP1Forward(mw, foe);
				payers(mw, isP1, "Earth", "Earth");
				for (CardData c : List.of(fenrir, given)) {
					mw.gameState.getIdentity().put(c, isP1);
					(isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).add(c);
				}
				mw.executePlay(isP1, fenrir, 0, List.of(), List.of(0, 1), Map.of(),
						List.of(new ForwardTarget(!isP1, 0, ForwardTarget.CardZone.FORWARD)), true, Map.of(), ExtraPayment.handDiscards(List.of(1)));
				resolveStack(mw);
				assertEquals(cost == 3, (isP1 ? mw.p2ForwardCards : mw.p1ForwardCards).isEmpty(), (isP1 ? "P1" : "P2") + " discards a cost " + cost);
			}
	}

	@Test
	void theCpuDiscardsACardOfTheDearestForwardsCostForFenrir() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Three", "Water", 3, 9000));
		placeP1Forward(mw, makeForward("Five", "Water", 5, 9000));
		payers(mw, false, "Earth", "Earth");
		assertTrue(cpuCasts(mw, fenrirForADiscard(), uncastable(3), uncastable(5)));
		resolveStack(mw);
		assertEquals(List.of("Three"), names(mw.p1ForwardCards));
		assertTrue(names(mw.gameState.getP2Hand()).contains("Cost 3"));

		mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Three", "Water", 3, 9000));
		payers(mw, false, "Earth", "Earth");
		assertFalse(cpuCasts(mw, fenrirForADiscard(), uncastable(5)));
	}

	@Test
	void aCrystalMenuGivesTwoActionsOnlyToTheCastThatPaidForThem() {
		MainWindow mw = p2MainPhase();
		for (boolean paid : new boolean[] {true, false}) {                         // the unpaid cast after one that did pay
			for (int i = 0; i < 2; i++) placeP1Forward(mw, makeForward("Foe " + i, "Water", 3, 9000));
			CardData bahamut = bahamutSin();
			mw.gameState.getIdentity().put(bahamut, false);
			mw.pushSummonOnStack(bahamut, false, 0, 0, paid, null, false);
			resolveStack(mw);
			assertEquals(paid ? 0 : 1, mw.p1ForwardCards.size(), paid ? "two actions, one Forward each" : "one action");
		}
	}

	@Test
	void theCpuPaysCrystalsOnlyWhereTheSecondActionHasItsOwnTarget() {
		record Row(int crystals, int foes, int left, int crystalsLeft) {}
		for (Row row : List.of(new Row(2, 2, 0, 0), new Row(1, 2, 1, 1), new Row(2, 1, 0, 2))) {
			MainWindow mw = p2MainPhase();
			for (int i = 0; i < row.foes(); i++) placeP1Forward(mw, makeForward("Foe " + i, "Water", 3, 9000));
			payers(mw, false, "Lightning", "Lightning", "Lightning", "Lightning");
			mw.gameState.addP2Crystals(row.crystals());
			assertTrue(cpuCasts(mw, bahamutSin()));
			resolveStack(mw);
			assertEquals(row.left(), mw.p1ForwardCards.size(), row.toString());
			assertEquals(row.crystalsLeft(), mw.gameState.getP2Crystals(), row.toString());
		}
	}

	@Test
	void theCpuPaysExtraCpForWhatItIsWorth() {
		record Row(int backups, boolean own, boolean other, List<String> left) {}
		for (Row row : List.of(
				new Row(5, false, false, List.of()),
				new Row(4, false, false, List.of("Three")),                        // 5 CP in all
				new Row(5, true, false, List.of("Three")),                         // it would break one of its own as well
				new Row(5, false, true, List.of()))) {                             // the CP is worth less than the Forward
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Two", "Water", 2, 9000));
			placeP1Forward(mw, makeForward("Three", "Water", 3, 9000));
			if (row.own()) placeP2Forward(mw, makeForward("Own", "Water", 3, 9000));
			payers(mw, false, Collections.nCopies(row.backups(), "Lightning").toArray(String[]::new));
			if (row.other()) p2Holds(mw, makeSummon("Other", "Fire", 2, "Draw 1 card."));
			assertTrue(cpuCasts(mw, ixionForThreeMore()));
			resolveStack(mw);
			assertEquals(row.left(), names(mw.p1ForwardCards), row.toString());
		}
	}

	@Test
	void theCpuPaysAnExtraCostInTheElementsItNames() {
		for (String second : new String[] {"Lightning", "Wind"}) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Water", 4, 9000));
			payers(mw, false, "Wind", "Wind", second, "Wind");
			CardData redMage = dealt("Red Mage", "Wind", "Backup", 1, 0, null, null, "If you cast Red Mage, you may pay 《Lightning》《3》 as an extra "
					+ "cost.[[br]]When Red Mage enters the field, choose 1 Forward of cost 4 or less. If you paid the extra cost, break it.");
			assertTrue(cpuCasts(mw, redMage, uncastable(9)));
			resolveStack(mw);
			assertEquals(second.equals("Lightning"), mw.p1ForwardCards.isEmpty(), "paid with " + second);
			assertTrue(names(Arrays.stream(mw.p2BackupCards).filter(Objects::nonNull).toList()).contains("Red Mage"));
		}
	}

	@Test
	void theCpuPaysToBringACharacterOutOfADeckThatHoldsOne() {
		String prisheText = "If you cast Prishe, you may pay an extra 《Wind》《Earth》《1》.[[br]]   When Prishe enters the field, if you paid the extra cost, "
				+ "reveal the top 5 cards of your deck. Play up to 1 Wind Character or Earth Character of cost 5 or less among them onto the field and return "
				+ "the other cards to the bottom of your deck in any order.";
		record Row(String deck, String thirdBackup, int forwards) {}
		for (Row row : List.of(new Row("Wind", "Wind", 2), new Row("Fire", "Wind", 1), new Row("Wind", "Earth", 1))) {   // 《Wind》 twice in all
			MainWindow mw = p2MainPhase();
			p2Deck(mw, 12, row.deck(), 4);
			payers(mw, false, "Wind", "Earth", row.thirdBackup(), "Earth", "Earth");
			assertTrue(cpuCasts(mw, dealt("Prishe", "Wind/Earth", "Forward", 4, 9000, null, null, prisheText), uncastable(9)));
			resolveStack(mw);
			assertEquals(row.forwards(), mw.p2ForwardCards.size(), row.toString());
		}
	}

	@Test
	void theCpuCastsValeforForTheCostItsDeckHolds() {
		String text = "You can only cast Valefor during your Main Phase.[[br]]If you cast Valefor, you may pay 《X》 as an extra cost.[[br]]Reveal the top 7 cards "
				+ "of your deck. Play 1 Wind Character of cost X or less among them onto the field. Then, shuffle the other cards revealed and return them to the "
				+ "bottom of your deck.";
		for (String deck : new String[] {"Wind", "Fire"}) {
			MainWindow mw = p2MainPhase();
			p2Deck(mw, 12, deck, 3);
			payers(mw, false, "Wind", "Wind", "Wind", "Wind", "Wind");
			assertEquals(deck.equals("Wind"), cpuCasts(mw, dealt("Valefor", "Wind", "Summon", 1, 0, null, null, text)), deck);
			resolveStack(mw);
			assertEquals(deck.equals("Wind") ? 1 : 0, mw.p2ForwardCards.size());
			assertEquals(deck.equals("Wind") ? 4 : 0, Arrays.stream(mw.p2BackupStates).filter(s -> s == CardState.DULL).count());
		}
	}

	@Test
	void theCpuReturnsTheForwardWhoseTriggerItCancels() {
		for (int inBreakZone : new int[] {10, 9}) {
			MainWindow mw = new MainWindow();
			advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
			placeP2Forward(mw, makeForward("Ally", "Water", 5, 5000));
			CardData trigger = dealt("Trigger", "Fire", "Forward", 5, 9000, null, null, "When Trigger attacks, choose 1 Forward opponent controls. Break it.");
			placeP1Forward(mw, trigger);
			payers(mw, false, "Water", "Water", "Water");
			for (int i = 0; i < inBreakZone; i++) p2BreakZone(mw, makeForward("Spent " + i, "Water", 1, 1000));
			p2Holds(mw, dealt("Leviathan", "Water", "Summon", 3, 0, null, null, "If you cast Leviathan, you may remove 10 Water cards in your Break Zone from the "
					+ "game as an extra cost.[[br]]   Choose 1 auto-ability triggered from a Forward. Cancel its effect. If you paid the extra cost and that Forward "
					+ "is on the field, return that Forward to its owner's hand."));
			StackEntry entry = new StackEntry(trigger, null, trigger.autoAbilities().get(0), true, 0, false,
					List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)), false, false, 0, 0);
			mw.gameState.pushStack(entry);
			mw.opponent = new ComputerPlayer(mw);
			mw.showStackWindow();                                                    // the CPU answers it there
			resolveStack(mw);
			assertEquals(List.of("Ally"), names(mw.p2ForwardCards));
			assertEquals(inBreakZone == 10 ? List.of("Trigger") : List.of(), names(mw.gameState.getP1Hand()), inBreakZone + " Water cards");
		}
	}

	@Test
	void theCpuBreaksSherlottaForCpOnlyWhereNothingElsePays() {
		record Row(int cost, List<String> backups, List<CardData> alsoInHand, String cast, boolean broken) {}
		for (Row row : List.of(
				new Row(5, List.of("Fire", "Fire", "Fire"), List.of(), "Dear", true),
				new Row(5, List.of("Ice", "Ice", "Ice", "Ice"), List.of(), "Dear", true),                               // and for its Element
				new Row(5, List.of("Fire", "Fire", "Fire"), List.of(uncastable(9)), "Dear", false),                     // a discard pays
				new Row(5, List.of("Fire", "Fire", "Fire"), List.of(makeForward("Cheap", "Dark", 3, 5000)), "Cheap", false),
				new Row(3, List.of("Fire"), List.of(), null, false))) {                                                 // not worth her
			MainWindow mw = p2MainPhase();
			CardData sherlotta = sherlottaForACp();
			placeBackup(mw, sherlotta, false);
			payers(mw, false, row.backups().toArray(String[]::new));
			p2Holds(mw, row.alsoInHand().toArray(CardData[]::new));
			assertEquals(row.cast() != null, cpuCasts(mw, makeForward("Dear", "Fire", row.cost(), 9000)), row.toString());
			assertEquals(row.cast() == null ? List.of() : List.of(row.cast()), names(mw.p2ForwardCards), row.toString());
			assertEquals(row.broken(), mw.gameState.getP2BreakZone().contains(sherlotta), row.toString());
		}
	}

	@Test
	void theCpuBreaksSherlottaForASummonOnlyToTakeAForward() {
		for (int damage : new int[] {9000, 5000}) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
			CardData sherlotta = sherlottaForACp();
			placeBackup(mw, sherlotta, false);
			payers(mw, false, "Fire", "Fire", "Fire");
			assertEquals(damage == 9000, cpuCasts(mw, makeSummon("Bolt", "Fire", 5, "Choose 1 Forward. Deal it " + damage + " damage.")));
			assertEquals(damage == 9000, mw.gameState.getP2BreakZone().contains(sherlotta));
		}
	}

	// -----------------------------------------------------------------------------------------
	// The same for cards cast from outside the hand, tricks, LB cards and abilities.
	// -----------------------------------------------------------------------------------------

	private static CardData salamanderForTenFire() {
		return dealt("Salamander", "Fire", "Summon", 3, 0, null, null, "If you cast Salamander, you may remove 10 Fire cards in your Break Zone from the game "
				+ "as an extra cost.[[br]]   Deal 5000 damage to all the Forwards opponent controls. If you paid the extra cost, deal 7000 damage to all the "
				+ "Forwards opponent controls instead.");
	}

	private static CardData hashmalForTenEarth() {
		return dealt("Hashmal", "Earth", "Summon", 1, 0, null, null, "If you cast Hashmal, you may remove 10 Earth cards in your Break Zone from the game as an "
				+ "extra cost.[[br]]   Choose 1 Forward you control. It gains +7000 power until the end of the turn. If you paid the extra cost, all the "
				+ "Forwards you control gain +7000 power until the end of the turn instead.");
	}

	private static PlayableEntry borrowedFree() {
		return new PlayableEntry(PlayableEntry.SourceZone.BREAK_ZONE, 0, false, true, false, true);
	}

	/** Puts {@code card} in P2's Break Zone, to be cast from there under {@code entry}. */
	private static void p2Borrows(MainWindow mw, CardData card, PlayableEntry entry) {
		p2BreakZone(mw, card);
		mw.registerBorrowedPlayable(false, card, entry);
	}

	/** {@code n} Forwards of cost 3 and {@code element} in P2's Break Zone. */
	private static void p2Spent(MainWindow mw, int n, String element) {
		for (int i = 0; i < n; i++) p2BreakZone(mw, makeForward("Spent " + i, element, 3, 1000));
	}

	/** A Summon P2 cannot pay for, which fetches a Forward of cost 2 or less out of its Break Zone. */
	private static CardData fetcher() {
		return dealt("Fetcher", "Water", "Summon", 9, 0, null, null, "Choose 1 Forward of cost 2 or less in your Break Zone. Add it to your hand.");
	}

	@Test
	void aBorrowedCastPaysItsExtraCostForEitherPlayer() {
		for (boolean isP1 : new boolean[] {true, false})
			for (boolean pays : new boolean[] {true, false}) {
				MainWindow mw = mainPhaseOf(isP1);
				CardData foe = makeForward("Foe", "Water", 5, 7000), salamander = salamanderForTenFire();
				if (isP1) placeP2Forward(mw, foe); else placeP1Forward(mw, foe);
				payers(mw, isP1, "Fire", "Fire", "Fire");
				List<CardData> zone = isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone();
				for (int i = 0; i < 11; i++) zone.add(i == 4 ? salamander : makeForward("Spent " + i, "Fire", 1, 1000));
				zone.forEach(c -> mw.gameState.getIdentity().put(c, isP1));
				mw.registerBorrowedPlayable(isP1, salamander, PlayableEntry.bzThisTurn(0));

				ExtraPayment extra = pays ? ExtraPayment.bzRemovals(IntStream.range(0, 11).filter(i -> i != 4).boxed().toList()) : null;
				mw.executePlayFromBz(isP1, salamander, List.of(), List.of(0, 1, 2), Map.of(), Map.of(), extra);
				resolveStack(mw);

				String at = (isP1 ? "P1" : "P2") + (pays ? " pays" : " does not pay");
				assertEquals(pays, (isP1 ? mw.p2ForwardCards : mw.p1ForwardCards).isEmpty(), at);
				assertEquals(pays ? 10 : 0, (isP1 ? mw.gameState.getP1PermanentRfp() : mw.gameState.getP2PermanentRfp()).size(), at);
				assertTrue(zone.contains(salamander), "back in the Break Zone once it has resolved");
			}
	}

	@Test
	void anOpponentsBorrowedCastArrivesWithItsExtraCost() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Foe", "Water", 5, 7000));
		payers(mw, false, "Fire", "Fire", "Fire");
		CardData salamander = salamanderForTenFire();
		p2Borrows(mw, salamander, PlayableEntry.bzThisTurn(0));
		p2Spent(mw, 10, "Fire");
		inboundOnly(mw).onActionReceived(RemoteOpponent.borrowedPlayAction(salamander,
				new MainWindow.BorrowedSource(PlayableEntry.SourceZone.BREAK_ZONE, true, 0), List.of(), List.of(0, 1, 2), Map.of(), Map.of(),
				ExtraPayment.bzRemovals(IntStream.rangeClosed(1, 10).boxed().toList())));
		resolveStack(mw);
		assertTrue(mw.p1ForwardCards.isEmpty(), "7000, not 5000");
		assertEquals(10, mw.gameState.getP2PermanentRfp().size());
	}

	@Test
	void theCpuPaysTheExtraCostOfACardItCastsFromItsBreakZone() {
		record Row(int power, int others, boolean free, boolean casts, int removed) {}
		for (boolean ownTurn : new boolean[] {true, false})
			for (Row row : List.of(
					new Row(9000, 10, false, true, 10),
					new Row(7000, 10, false, true, 0),
					new Row(9000, 9, false, false, 0),                                  // it cannot pay with itself
					new Row(7000, 10, true, true, 0))) {                                // nor for a cast without paying the cost
				MainWindow mw = ownTurn ? p2MainPhase() : new MainWindow();
				if (!ownTurn) advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_2);
				placeP1Forward(mw, makeForward("Foe", "Water", 5, row.power()));
				payers(mw, false, "Lightning", "Lightning");
				p2Spent(mw, row.others(), "Lightning");
				p2Borrows(mw, ramuhForTenLightning(), row.free() ? borrowedFree()
						: new PlayableEntry(PlayableEntry.SourceZone.BREAK_ZONE, 0, false, false, false, false));

				ComputerPlayer cpu = new ComputerPlayer(mw);
				String at = row + (ownTurn ? ", its own turn" : ", P1's turn");
				assertEquals(row.casts(), ownTurn ? cpu.tryP2BzPlay() : cpu.playInWindow(PriorityWindow.MAIN_2_END, null), at);
				resolveStack(mw);
				assertEquals(row.casts(), mw.p1ForwardCards.isEmpty(), at);
				assertEquals(row.removed(), mw.gameState.getP2PermanentRfp().size(), at);
			}
	}

	@Test
	void aCastWithoutPayingTheCostStillSelectsBothActionsOfACrystalMenu() {
		for (boolean borrowed : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			for (int i = 0; i < 2; i++) placeP1Forward(mw, makeForward("Foe " + i, "Water", 3, 9000));
			if (borrowed) {
				p2Borrows(mw, bahamutSin(), borrowedFree());
				assertTrue(new ComputerPlayer(mw).tryP2BzPlay());
			} else {                                                                       // Doublecast (11-061L Yuna)
				mw.p2DoublecastFreeSummons   = true;
				mw.p2DoublecastLastSummonCost = 5;
				assertTrue(cpuCasts(mw, bahamutSin()));
			}
			resolveStack(mw);
			assertTrue(mw.p1ForwardCards.isEmpty(), borrowed ? "borrowed" : "Doublecast");
			assertEquals(0, mw.gameState.getP2Crystals());
		}
	}

	@Test
	void theCpuKeepsASummonThatOnlyItsExtraCostGivesAnEffectFromAFreeCast() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Water", 5, 5000));
		p2BreakZone(mw, makeForward("Strong", "Fire", 4, 8000));
		mw.p2DoublecastFreeSummons   = true;
		mw.p2DoublecastLastSummonCost = 5;
		assertFalse(cpuCasts(mw, titanForAForward()));
		p2Borrows(mw, titanForAForward(), borrowedFree());
		assertFalse(new ComputerPlayer(mw).tryP2BzPlay());
	}

	@Test
	void theCpuPaysHashmalsExtraCostInABattleWhereItReachesAnotherForward() {
		record Row(boolean ally, int inBreakZone, boolean fetches, int removed) {}
		for (boolean borrowed : new boolean[] {true, false})
			for (Row row : List.of(
					new Row(true, 10, false, 10),
					new Row(false, 10, false, 0),                                          // the blocker alone gains by either
					new Row(true, 9, false, 0),
					new Row(true, 10, true, 0))) {                                         // it would cost a card it can have back
				MainWindow mw = new MainWindow();
				advanceTo(mw, GameState.Player.P1, GameState.GamePhase.ATTACK);
				CardData attacker = makeForward("Attacker", "Water", 5, 9000), blocker = makeForward("Blocker", "Earth", 3, 5000);
				placeP1Forward(mw, attacker);
				placeP2Forward(mw, blocker);
				if (row.ally()) placeP2Forward(mw, makeForward("Ally", "Earth", 3, 5000));
				mw.p2BlockingIdx       = 0;
				mw.p2BlockedByAttacker = attacker;
				payers(mw, false, "Earth");
				p2Spent(mw, row.inBreakZone() - 1, "Earth");
				p2BreakZone(mw, makeForward("Small", "Earth", 2, 1000));
				if (row.fetches()) p2Holds(mw, fetcher());
				if (borrowed) p2Borrows(mw, hashmalForTenEarth(), PlayableEntry.bzThisTurn(0)); else p2Holds(mw, hashmalForTenEarth());

				assertTrue(new ComputerPlayer(mw).playInWindow(PriorityWindow.BLOCK_DECLARED, null), row.toString());
				resolveStack(mw);
				assertEquals(12000, mw.fieldForwardPower(false, ForwardTarget.CardZone.FORWARD, 0), row.toString());
				if (row.ally()) assertEquals(row.removed() > 0 ? 12000 : 5000, mw.fieldForwardPower(false, ForwardTarget.CardZone.FORWARD, 1), row.toString());
				assertEquals(row.removed(), mw.gameState.getP2PermanentRfp().size(), row.toString());
			}
	}

	@Test
	void theCpuBreaksSherlottaForAnLbCardOrABorrowedOne() {
		record Row(boolean lb, int cost, int fireBackups, boolean plays) {}
		for (Row row : List.of(new Row(true, 5, 3, true), new Row(true, 5, 2, false), new Row(true, 3, 1, false),
				new Row(false, 5, 3, true), new Row(false, 5, 2, false), new Row(false, 3, 1, false))) {
			MainWindow mw = p2MainPhase();
			CardData sherlotta = sherlottaForACp(), dear = lbForward("Dear", "Fire", row.cost(), 1);
			placeBackup(mw, sherlotta, false);
			payers(mw, false, Collections.nCopies(row.fireBackups(), "Fire").toArray(String[]::new));
			if (row.lb()) {
				mw.gameState.getP2LbDeck().add(dear);
				mw.gameState.getP2LbDeck().add(lbForward("Pays", "Fire", 9, 5));
			} else {
				dear = makeForward("Dear", "Fire", row.cost(), 9000);
				p2Borrows(mw, dear, PlayableEntry.bzThisTurn(0));
			}
			ComputerPlayer cpu = new ComputerPlayer(mw);
			assertNull(cpu.findLbPlayPlan(), "not without her");
			assertFalse(cpu.tryP2BzPlay(), "not without her");
			assertEquals(row.plays(), cpu.castFromElsewhereBreakingABackup(), row.toString());
			assertEquals(row.plays(), mw.p2ForwardCards.contains(dear), row.toString());
			assertEquals(row.plays(), mw.gameState.getP2BreakZone().contains(sherlotta), row.toString());
		}
	}

	@Test
	void theCpuBreaksSherlottaToAffordAnExtraCostWorthMoreThanHer() {
		for (int cost : new int[] {3, 1}) {                                            // what the 《Lightning》《2》 adds a break of
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Two", "Water", 2, 9000));
			placeP1Forward(mw, makeForward("Other", "Water", cost, 9000));
			CardData sherlotta = sherlottaForACp();
			placeBackup(mw, sherlotta, false);
			payers(mw, false, "Lightning", "Lightning", "Lightning");
			assertTrue(cpuCasts(mw, ixionForThreeMore()));
			resolveStack(mw);
			assertTrue(mw.p1ForwardCards.isEmpty());
			assertEquals(cost == 3, mw.gameState.getP2BreakZone().contains(sherlotta), "cost " + cost);
		}
	}

	@Test
	void theCpuBreaksSherlottaForAnAbilityThatTakesMoreThanSheIsWorth() {
		record Row(int foe, String cost, int fireBackups, boolean uses) {}
		for (boolean ownTurn : new boolean[] {true, false})
			for (Row row : List.of(
					new Row(7, "《Fire》《2》", 1, true),
					new Row(2, "《Fire》《2》", 1, false),                                  // she is worth more
					new Row(7, "《Fire》《3》", 1, false),                                  // not enough even so
					new Row(7, "《Fire》《2》, put 1 Backup into the Break Zone", 1, false))) {   // which might be her
				MainWindow mw = ownTurn ? p2MainPhase() : new MainWindow();
				if (!ownTurn) advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_2);
				placeP1Forward(mw, makeForward("Foe", "Water", row.foe(), 9000));
				CardData sherlotta = sherlottaForACp();
				CardData user = dealt("User", "Fire", "Forward", 3, 5000, null, null, row.cost() + ": Choose 1 Forward. Break it.");
				placeP2Forward(mw, user);
				placeBackup(mw, sherlotta, false);
				payers(mw, false, Collections.nCopies(row.fireBackups(), "Fire").toArray(String[]::new));

				ComputerPlayer cpu = new ComputerPlayer(mw);
				String at = row + (ownTurn ? ", its own turn" : ", P1's turn");
				assertEquals(row.uses(), ownTurn ? cpu.tryP2UseAbility(user, false, CardState.ACTIVE, 0, () -> {}, () -> {})
						: cpu.playInWindow(PriorityWindow.MAIN_2_END, null), at);
				resolveStack(mw);
				assertEquals(row.uses(), mw.p1ForwardCards.isEmpty(), at);
				assertEquals(row.uses(), mw.gameState.getP2BreakZone().contains(sherlotta), at);
			}
	}

	@Test
	void theCpuBreaksSherlottaToRemoveACardWithWarp() {
		record Row(String type, int cost, String warpCost, boolean warps) {}
		for (Row row : List.of(
				new Row("Forward", 5, "《Ice》《1》", true),
				new Row("Forward", 3, "《Ice》《1》", false),                                // she is worth as much
				new Row("Forward", 5, "《Ice》《2》", false),                                // not enough even so
				new Row("Summon", 5, "《Ice》《1》", false))) {
			MainWindow mw = p2MainPhase();
			CardData sherlotta = sherlottaForACp();
			placeBackup(mw, sherlotta, false);
			mw.p2BackupStates[0] = CardState.DULL;
			payers(mw, false, "Fire");
			assertEquals(row.warps(), cpuCasts(mw, dealt("Warper", "Ice", row.type(), row.cost(), row.type().equals("Forward") ? 8000 : 0, null, null,
					"Warp 2 -- " + row.warpCost() + "[[br]]Draw 1 card.")), row.toString());
			resolveStack(mw);
			assertEquals(row.warps() ? 1 : 0, mw.gameState.getP2WarpZone().size(), row.toString());
			assertEquals(row.warps(), mw.gameState.getP2BreakZone().contains(sherlotta), row.toString());
		}
	}

	@Test
	void theCpuBreaksSherlottaForAnXThatBuysMoreThanSheIsWorth() {
		record Row(int cost, int fireBackups, boolean uses, boolean breaksHer) {}
		for (Row row : List.of(
				new Row(6, 4, true, true),                                                 // 4 Backups, her CP and her own dull
				new Row(5, 4, true, false),                                                // paid for without breaking her
				new Row(6, 3, false, false))) {                                            // out of reach
			MainWindow mw = p2MainPhase();
			CardData sherlotta = sherlottaForACp(), bolt = makeForward("Bolt", "Lightning", row.cost(), 9000);
			CardData zemus = dealt("Zemus", "Lightning", "Forward", 4, 7000, null, null, "《X》《Dull》: Choose 1 Lightning Forward in your Break Zone. "
					+ "If its cost is X, play it onto the field. You can only use this ability during your Main Phase.");
			placeBackup(mw, sherlotta, false);
			payers(mw, false, Collections.nCopies(row.fireBackups(), "Fire").toArray(String[]::new));
			placeP2Forward(mw, zemus);
			p2BreakZone(mw, bolt);
			assertEquals(row.uses(), new ComputerPlayer(mw).tryP2UseAbility(zemus, false, CardState.ACTIVE, 0, () -> {}, () -> {}), row.toString());
			resolveStack(mw);
			assertEquals(row.uses(), mw.p2ForwardCards.contains(bolt), row.toString());
			assertEquals(row.breaksHer(), mw.gameState.getP2BreakZone().contains(sherlotta), row.toString());
		}
	}

	@Test
	void theCpuBreaksSherlottaForAnAbilityUsedFromTheBreakZone() {
		for (int cost : new int[] {7, 1}) {
			MainWindow mw = p2MainPhase();
			CardData sherlotta = sherlottaForACp();
			placeBackup(mw, sherlotta, false);
			mw.p2BackupStates[0] = CardState.DULL;
			placeP1Forward(mw, makeForward("Foe", "Water", cost, 9000));
			mw.p1ForwardStates.set(0, CardState.DULL);
			for (int i = 0; i < 3; i++) p2BreakZone(mw, dealt("Flan", "Ice", "Monster", 1, 0, null, null, "《Ice》, remove 3 Card Name Flan in the Break "
					+ "Zone from the game: Choose 1 dull Forward. Break it. You can only use this ability during your Main Phase and if Flan is in the Break Zone."));
			new ComputerPlayer(mw).tryP2BzActionAbilities(() -> {}, () -> {});
			resolveStack(mw);
			assertEquals(cost == 7, mw.p1ForwardCards.isEmpty(), "cost " + cost);
			assertEquals(cost == 7, mw.gameState.getP2BreakZone().contains(sherlotta), "cost " + cost);
			assertEquals(cost == 7 ? 3 : 0, mw.gameState.getP2PermanentRfp().size(), "cost " + cost);
		}
	}

	/** P2's dull Forward, and what it takes to activate it: "《Water》《Water》《Dull》" with 1 Water Backup and a dull Sherlotta. */
	private static CardData p2CouldReadyWithSherlotta(MainWindow mw, CardData sherlotta) {
		CardData fighter = makeForward("Fighter", "Fire", 5, 9000);
		placeP2Forward(mw, fighter);
		mw.p2ForwardPlayedOnTurn.set(0, -1);
		mw.p2ForwardStates.set(0, CardState.DULL);
		placeBackup(mw, sherlotta, false);
		mw.p2BackupStates[0] = CardState.DULL;
		placeBackup(mw, dealt("Astrologian", "Water", "Backup", 2, 0, null, null, "《Water》《Water》《Dull》: Choose 1 Forward. Activate it."), false);
		payers(mw, false, "Water");
		return fighter;
	}

	@Test
	void theCpuBreaksSherlottaToReadyAForwardOnlyForTheGame() {
		for (boolean attacks : new boolean[] {true, false})
			for (int dealt : new int[] {6, 3}) {                                             // to P1 for the attack, to P2 for the block
				MainWindow mw = p2MainPhase();
				CardData sherlotta = sherlottaForACp();
				p2CouldReadyWithSherlotta(mw, sherlotta);
				List<CardData> damage = attacks ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone();
				for (int i = 0; i < dealt; i++) damage.add(makeForward("Damage " + i, "Fire", 1, 1000));
				if (!attacks) placeP1Forward(mw, makeForward("Foe", "Water", 3, 7000));
				ComputerPlayer cpu = new ComputerPlayer(mw);
				String at = (attacks ? "to attack, P1 on " : "to block, P2 on ") + dealt;
				assertEquals(dealt == 6, attacks ? cpu.readyAnAttacker() : cpu.readyABlockerAsTurnEnds(), at);
				resolveStack(mw);
				assertEquals(dealt == 6 ? CardState.ACTIVE : CardState.DULL, mw.p2ForwardStates.get(0), at);
				assertEquals(dealt == 6, mw.gameState.getP2BreakZone().contains(sherlotta), at);
			}
	}

	// =========================================================================================
	// Priming, as the CPU does it: its own Main Phase, for CP its next cast does not want or where the
	// Eikon is worth more than the cast loses by it, and into the printing worth most.
	// =========================================================================================

	/** A Forward of cost 4 and 8000 power that primes into Titan for {@code cost}. */
	private static CardData hugo(String cost) {
		return dealt("Hugo", "Earth", "Forward", 4, 8000, null, null, "Priming \"Titan\" -- " + cost);
	}

	private static CardData titanThatBreaksOne() {
		return eikon("Titan", 5, 9000, "When Hugo primes into Titan, choose 1 Forward opponent controls. Break it.");
	}

	/** P2's Main Phase with {@code primer} on its field since an earlier turn and {@code tops} among the 10 other cards of its deck. */
	private static MainWindow p2CouldPrime(CardData primer, CardData... tops) {
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, primer);
		mw.p2ForwardPlayedOnTurn.set(0, 0);
		p2Deck(mw, 10, "Fire", 9);
		for (CardData top : tops) {
			mw.gameState.getIdentity().put(top, false);
			mw.gameState.getP2MainDeck().addLast(top);
		}
		return mw;
	}

	private static boolean cpuPrimes(MainWindow mw) {
		boolean primed = new ComputerPlayer(mw).primeIfWorthIt();
		resolveStack(mw);
		return primed;
	}

	private static List<CardState> p2Backups(MainWindow mw, int n) { return Arrays.asList(mw.p2BackupStates).subList(0, n); }

	@Test
	void theCpuPrimesOutOfItsDeck() {
		CardData titan = titanThatBreaksOne();
		MainWindow mw = p2CouldPrime(hugo("《Earth》《1》"), titan);
		CardData foe = makeForward("Foe", "Water", 5, 9000);
		placeP1Forward(mw, foe);
		payers(mw, false, "Fire", "Earth", "Fire");
		assertTrue(cpuPrimes(mw));
		assertSame(titan, mw.p2ForwardCards.get(0));
		assertEquals(9000, mw.effectiveP2ForwardPower(0));
		assertEquals(10, mw.gameState.getP2MainDeck().size());
		assertFalse(mw.gameState.getP2MainDeck().contains(titan));
		assertEquals(List.of(CardState.DULL, CardState.DULL, CardState.ACTIVE), p2Backups(mw, 3));
		assertEquals(0, mw.gameState.getP2CpForElement("Earth"));
		assertTrue(mw.gameState.getP1BreakZone().contains(foe), "what the Priming triggers");
		assertFalse(cpuPrimes(mw), "it is primed already");
	}

	@Test
	void theCpuPrimesOnlyWhereItMay() {
		Map<String, Consumer<MainWindow>> boards = new LinkedHashMap<>();
		boards.put("no Titan in its deck", mw -> p2Deck(mw, 10, "Fire", 9));
		boards.put("a Titan on its field", mw -> placeP2Forward(mw, eikon("Titan", 5, 9000, "")));
		boards.put("no Earth CP", mw -> mw.p2BackupStates[0] = CardState.DULL);
		boards.put("the Attack Phase", mw -> advanceTo(mw, GameState.Player.P2, GameState.GamePhase.ATTACK));
		boards.put("P1's turn", mw -> advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1));
		boards.put("no searching this turn", mw -> mw.p2Turn.cannotSearchThisTurn = true);
		boards.put("a deck the search would leave with 1 card", mw -> {
			while (mw.gameState.getP2MainDeck().size() > 2) mw.gameState.getP2MainDeck().removeFirst();
		});
		boards.put("nothing against it", mw -> { });
		boards.forEach((what, board) -> {
			MainWindow mw = p2CouldPrime(hugo("《Earth》"), titanThatBreaksOne());
			payers(mw, false, "Earth", "Fire");
			board.accept(mw);
			assertEquals(what.equals("nothing against it"), cpuPrimes(mw), what);
		});
	}

	@Test
	void theCpuWeighsAPrimingAgainstWhatItsCpWouldCast() {
		record Row(int castCost, int foe, int earthBackups, boolean primes) {}
		for (Row row : List.of(
				new Row(4, 0, 4, false),                                                   // the cast wants every Backup: 1000 power is worth less
				new Row(4, 6, 4, true),                                                    // a Forward of cost 6 is worth more
				new Row(4, 0, 5, true),                                                    // the CP reaches both
				new Row(9, 0, 4, true))) {                                                 // nothing to cast
			MainWindow mw = p2CouldPrime(hugo("《Earth》"), titanThatBreaksOne());
			if (row.foe() > 0) placeP1Forward(mw, makeForward("Foe", "Water", row.foe(), 9000));
			payers(mw, false, Collections.nCopies(row.earthBackups(), "Earth").toArray(String[]::new));
			p2Holds(mw, makeForward("Cast", "Earth", row.castCost(), 9000));
			assertEquals(row.primes(), cpuPrimes(mw), row.toString());
			if (row.earthBackups() == 5) assertTrue(new ComputerPlayer(mw).castFromHandIfAble(), "with the other 4");
		}
	}

	@Test
	void theCpuDiscardsToPrimeOnlyForMoreThanTheCard() {
		for (boolean foe : new boolean[] {true, false}) {
			MainWindow mw = p2CouldPrime(hugo("《Earth》"), titanThatBreaksOne());
			if (foe) placeP1Forward(mw, makeForward("Foe", "Water", 4, 9000));
			p2Holds(mw, makeForward("Spare", "Earth", 9, 9000));
			assertEquals(foe, cpuPrimes(mw));
			assertEquals(foe, mw.gameState.getP2Hand().isEmpty());
		}
	}

	@Test
	void theCpuPrimesIntoThePrintingWorthMost() {
		for (boolean foe : new boolean[] {true, false}) {
			// Told apart by their images, as printings are.
			CardData bigger = MainWindow.buildCardData(new DeckCardDetail("bigger", "Titan", "Earth", 7, 10000, "Forward",
					false, 0, false, "", false, null, null, null));
			MainWindow mw = p2CouldPrime(hugo("《Earth》"), titanThatBreaksOne(), bigger);
			if (foe) placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
			payers(mw, false, "Earth");
			assertTrue(cpuPrimes(mw));
			assertEquals(foe ? 5 : 7, mw.p2ForwardCards.get(0).cost());
		}
	}

	@Test
	void aPrimingThatActivatesBackupsWaitsForTheCastThatDullsThem() {
		// 24-042R Garuda (XVI).
		MainWindow mw = p2CouldPrime(hugo("《Earth》"), eikon("Titan", 5, 9000, "When Hugo primes into Titan, activate all the Backups you control."));
		payers(mw, false, "Earth", "Earth", "Earth");
		p2Holds(mw, makeForward("Cast", "Earth", 2, 5000), uncastable(9));
		assertFalse(cpuPrimes(mw), "the cast first");
		assertTrue(new ComputerPlayer(mw).castFromHandIfAble());
		assertTrue(cpuPrimes(mw));
		assertEquals(Collections.nCopies(3, CardState.ACTIVE), p2Backups(mw, 3));
	}

	@Test
	void theCpuCastsABlockerItNeedsAheadOfPriming() {
		for (int damage : new int[] {6, 0}) {
			MainWindow mw = p2CouldPrime(hugo("《Earth》"), titanThatBreaksOne());
			mw.p2ForwardStates.set(0, CardState.DULL);
			mw.p2ForwardFrozen.set(0, true);
			for (int i = 0; i < 2; i++) placeP1Forward(mw, makeForward("Foe " + i, "Water", 6, 9000));
			for (int i = 0; i < damage; i++) mw.gameState.getP2DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));
			payers(mw, false, "Earth", "Earth");
			p2Holds(mw, makeForward("Cast", "Earth", 2, 9000));
			assertEquals(damage == 0, cpuPrimes(mw), damage + " damage");
		}
	}

	@Test
	void aForwardNewThisTurnKeepsTheHasteItAttacksWith() {
		for (String text : new String[] {"", "Haste[[br]]Brave"}) {
			CardData primer = dealt("Hugo", "Earth", "Forward", 4, 8000, null, null, "Haste[[br]]Priming \"Titan\" -- 《Earth》");
			MainWindow mw = p2CouldPrime(primer, eikon("Titan", 5, 9000, text));
			mw.p2ForwardPlayedOnTurn.set(0, mw.gameState.getTurnNumber());
			payers(mw, false, "Earth");
			assertEquals(!text.isEmpty(), cpuPrimes(mw), "in Main Phase 1");
			advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_2);
			assertEquals(text.isEmpty(), cpuPrimes(mw), "in Main Phase 2");
		}
	}

	@Test
	void aPrimingCostIsPaidWithAnyElementBesideTorgal() {
		// 24-031R Torgal, 26-084H Vivian.
		String torgal = "The Priming cost of the Forwards you control can be paid with CP of any Element.";
		for (boolean isP1 : new boolean[] {true, false})
			for (boolean helped : new boolean[] {true, false}) {
				CardData primer = hugo("《Earth》《1》");
				MainWindow mw = isP1 ? mainPhaseOf(true) : p2CouldPrime(primer, titanThatBreaksOne());
				if (isP1) placeP1Forward(mw, primer);
				placeBackup(mw, dealt("Torgal", "Ice", "Backup", 2, 0, null, null, helped ? torgal : "Draw 1 card."), isP1);
				payers(mw, isP1, "Fire");
				assertEquals(helped ? List.of("", "") : List.of("Earth", ""), mw.effectivePrimingCost(primer, isP1));
				assertEquals(helped, isP1 ? mw.costs.canAffordPrimingCost(primer) : cpuPrimes(mw), (isP1 ? "P1" : "P2") + helped);
				if (!isP1) assertEquals(helped, mw.p2BackupStates[0] == CardState.DULL && mw.p2BackupStates[1] == CardState.DULL);
			}
	}

	@Test
	void aPrimingFindsNothingWhileItsPlayerCannotSearch() {
		MainWindow mw = mainPhaseOf(true);
		placeP1Forward(mw, hugo("《0》"));
		mw.gameState.getP1MainDeck().add(titanThatBreaksOne());
		mw.p1Turn.cannotSearchThisTurn = true;
		mw.priming.executePriming(mw.p1ForwardCards.get(0), 0, List.of(), List.of(), Map.of());
		assertFalse(mw.isPrimedForward(true, 0));
	}

	@Test
	void theCpuBreaksSherlottaToPrimeOnlyForMoreThanSheIsWorth() {
		for (boolean foe : new boolean[] {true, false}) {
			MainWindow mw = p2CouldPrime(hugo("《Earth》"), titanThatBreaksOne());
			CardData sherlotta = sherlottaForACp();
			placeBackup(mw, sherlotta, false);
			mw.p2BackupStates[0] = CardState.DULL;
			if (foe) placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
			assertEquals(foe, cpuPrimes(mw));
			assertEquals(foe, mw.gameState.getP2BreakZone().contains(sherlotta));
		}
	}

	@Test
	void breakingSherlottaPaysAPrimingCostForEitherPlayer() {
		for (boolean isP1 : new boolean[] {true, false}) {
			MainWindow mw = mainPhaseOf(isP1);
			CardData sherlotta = sherlottaForACp();
			CardData primer = dealt("Primer", "Fire", "Forward", 3, 7000, null, null, "Priming \"Ifrit\" -- 《Fire》《1》");
			assertEquals(List.of("Fire", ""), primer.primingCost());
			if (isP1) placeP1Forward(mw, primer); else placeP2Forward(mw, primer);
			placeBackup(mw, sherlotta, isP1);
			payers(mw, isP1, "Ice");
			CardData ifrit = makeForward("Ifrit", "Fire", 6, 9000);
			Deque<CardData> deck = isP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
			deck.clear();
			deck.add(ifrit);
			mw.gameState.getIdentity().put(ifrit, isP1);
			(isP1 ? mw.p1BackupStates : mw.p2BackupStates)[0] = CardState.DULL;

			if (isP1) mw.priming.executePriming(primer, 0, List.of(), List.of(1), Map.of(0, "Fire"));
			else      mw.priming.executeRemotePriming(primer, 0, List.of(), List.of(1), Map.of(0, "Fire"), ifrit, List.of());

			assertSame(ifrit, (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).get(0));
			assertTrue((isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()).contains(sherlotta), isP1 ? "P1's" : "P2's");
			assertEquals(CardState.DULL, (isP1 ? mw.p1BackupStates : mw.p2BackupStates)[1]);
			for (String element : List.of("Fire", "Ice"))
				assertEquals(0, isP1 ? mw.gameState.getP1CpForElement(element) : mw.gameState.getP2CpForElement(element), "none left over");
		}
	}

	@Test
	void theCpusTwoChoicesOnOneArrivalTakeTwoForwards() {
		// 8-082R Prompto: one trigger removes its choice only against 4 or more Forwards, the other breaks its choice.
		for (int foes : new int[] {4, 3})
			for (int run = 0; run < 4; run++) {
				MainWindow mw = p2MainPhase();
				for (int i = 0; i < foes; i++) placeP1Forward(mw, makeForward("Foe " + i, "Water", 1 + i, 9000));
				CardData prompto = dealt("Prompto", "Earth", "Backup", 6, 0, null, null, "When Prompto enters the field, choose 1 Forward opponent controls. "
						+ "If your opponent controls 4 or more Forwards, remove it from the game.[[br]]When Prompto enters the field, choose 1 Forward "
						+ "opponent controls. Break it.");
				placeBackup(mw, prompto, false);
				mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(prompto, false);
				resolveStack(mw);
				List<String> gone = new ArrayList<>(names(mw.gameState.getP1PermanentRfp()));
				gone.addAll(names(mw.gameState.getP1BreakZone()));
				gone.sort(null);
				assertEquals(foes == 4 ? List.of("Foe 2", "Foe 3") : List.of("Foe 2"), gone, "against " + foes + ": the dearest");
			}
	}

	@Test
	void theCpuKeepsWhatItCouldFetchOutOfItsBreakZone() {
		for (String where : new String[] {"nowhere", "hand", "deck", "field"}) {
			MainWindow mw = p2MainPhase();
			CardData wanted = makeForward("Wanted", "Lightning", 2, 5000), user = dealt("User", "Fire", "Backup", 1, 0, null, null,
					"Remove 2 cards in your Break Zone from the game: Draw 1 card.");
			placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
			payers(mw, false, "Lightning", "Lightning");
			placeBackup(mw, user, false);
			p2BreakZone(mw, wanted);
			p2Spent(mw, 12, "Lightning");
			mw.gameState.getP2MainDeck().clear();
			for (int i = 0; i < 20; i++) mw.gameState.getP2MainDeck().addLast(makeForward("Deck " + i, "Fire", 9, 5000));
			switch (where) {
				case "hand"  -> p2Holds(mw, fetcher());
				case "deck"  -> mw.gameState.getP2MainDeck().addLast(fetcher());
				case "field" -> placeP2Forward(mw, dealt("Digger", "Water", "Forward", 3, 5000, null, null,
						"《Water》《9》: Choose 1 Forward of cost 2 or less in your Break Zone. Add it to your hand."));
				default      -> { }
			}
			assertTrue(cpuCasts(mw, ramuhForTenLightning()), where);
			resolveStack(mw);
			assertEquals(10, mw.gameState.getP2PermanentRfp().size(), where);
			assertEquals(!where.equals("nowhere"), mw.gameState.getP2BreakZone().contains(wanted), where + ", an extra cost");

			if (where.equals("nowhere")) continue;
			assertTrue(mw.autoAbilityTriggers.executeP2AbilityActivation(user.actionAbilities().get(0), user, () -> {}, List.of(), List.of(), 0));
			assertEquals(12, mw.gameState.getP2PermanentRfp().size(), where);
			assertTrue(mw.gameState.getP2BreakZone().contains(wanted), where + ", an ability's cost");
		}
	}

	@Test
	void theCpuKnowsAFetchHoweverItIsWorded() {
		Map<String, Boolean> texts = new LinkedHashMap<>();
		texts.put("When Digger enters the field, choose 1 Forward opponent controls and 1 Forward of cost 4 or less in your Break Zone. "
				+ "Break the former and play the latter onto the field.", true);
		texts.put("When Digger enters the field, choose 1 Lightning Character in your Break Zone and up to 1 Forward opponent controls. "
				+ "Add the former to your hand.", true);
		texts.put("When you cast a Summon, choose 1 Character in your Break Zone. Add it to your hand. "
				+ "This effect will trigger only during your turn and only once per turn.", true);
		texts.put("When Digger enters the field, choose up to 2 Characters in your Break Zone other than Card Name Digger. Add them to your hand.", true);
		texts.put("During your turn, Digger also becomes a Forward with 7000 power, \"When Digger deals damage to a Forward, break it.\" and \"When "
				+ "Digger deals damage to your opponent, put Digger into the Break Zone. When you do so, choose 1 card in your Break Zone. Add it "
				+ "to your hand.\"", true);                                                                                                // 26-080C
		texts.put("When Digger enters the field, choose 1 Backup in your Break Zone. Add it to your hand.", false);
		texts.put("When Digger enters the field, choose 1 Forward in your Break Zone. Remove it from the game.", false);
		texts.put("When Digger enters the field, choose 1 Forward in your opponent's Break Zone. Remove it from the game.", false);
		texts.forEach((text, fetches) -> {
			MainWindow mw = p2MainPhase();
			CardData wanted = makeForward("Wanted", "Lightning", 2, 5000);
			placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
			p2BreakZone(mw, wanted);
			p2Holds(mw, dealt("Digger", "Water", text.startsWith("During") ? "Monster" : "Forward", 5, 8000, null, null, text));
			assertEquals(fetches, new BreakZoneWants(mw).lostWith(List.of(wanted)) > 0, text);
		});
	}

	/** The cards in P2's Break Zone that {@code fetcher}, in its hand, has P2 keep. */
	private static List<String> keptFor(MainWindow mw, CardData fetcher) {
		p2Holds(mw, fetcher);
		BreakZoneWants wants = new BreakZoneWants(mw);
		return mw.gameState.getP2BreakZone().stream().filter(c -> wants.lostWith(List.of(c)) > 0).map(CardData::name).toList();
	}

	@Test
	void theCpuKeepsOnlyWhatAFetchsOwnConditionTakes() {
		Map<String, List<String>> texts = new LinkedHashMap<>();
		texts.put("When Digger enters the field, choose 1 Card with Warp in your Break Zone. Add it to your hand.", List.of("Warper"));      // 25-044C
		texts.put("When Digger enters the field due to your cast, choose 1 Forward opponent controls and up to 1 Backup with a cost equal to or "
				+ "less than that Forward in your Break Zone. Break the former and play the latter onto the field.", List.of("Backup 4"));   // 27-027L
		texts.put("When Digger enters the field, choose 1 Forward you control. Remove it from the game. When you do so, choose 1 Forward in "
				+ "your Break Zone with a cost inferior to that of the removed Forward. Play it onto the field.", List.of("Turk 3"));       // 14-072R
		texts.put("When Digger enters the field, choose 1 Character without 《Multicard》 you control. Select 1 Character with the same name in "
				+ "your Break Zone and add it to your hand.", List.of("Own"));                                                              // 5-076C
		texts.put("When Digger is put from the field into the Break Zone, you may remove Digger from the game. If you do so, put the top 5 cards "
				+ "of your deck into the Break Zone. Then, select 1 Card Name Turk 2 in your Break Zone and play it onto the field.", List.of("Turk 2"));   // 14-101R
		texts.put("When Digger enters the field, choose any number of Job Member of the Turks with different names in your Break Zone. Play them "
				+ "onto the field.", List.of("Turk 2", "Turk 3"));                                                                          // 15-140S
		texts.put("When Digger enters the field due to your cast, play all the Card Name Own from your Break Zone onto the field dull.", List.of("Own"));   // 27-047H
		texts.put("《Dull》, put Digger into the Break Zone: Choose 1 Forward of cost 4 or less from your Break Zone. Play it onto the field. You can "
				+ "only use this ability during your turn.", List.of("Turk 3"));                                                            // 1-048C
		texts.put("Choose up to 1 Forward from your Break Zone of cost equal to or less than the damage you have been dealt. Return it to your hand.",
				List.of("Turk 2"));                                                                                                         // 3-087H
		texts.forEach((text, kept) -> {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
			placeP2Forward(mw, makeForward("Own", "Fire", 4, 7000));
			p2HasTaken(mw, 2);
			p2BreakZone(mw, dealt("Warper", "Wind", "Forward", 5, 8000, null, null, "Warp 2 -- 《Wind》《1》"),
					dealt("Turk 2", "Ice", "Forward", 2, 5000, "Member of the Turks", null, ""),
					dealt("Turk 3", "Ice", "Forward", 3, 5000, "Member of the Turks", null, ""),
					makePlainBackup("Backup 4", "Earth", 4), makePlainBackup("Backup 9", "Earth", 9), makePlainBackup("Own", "Earth", 1));
			assertEquals(kept, keptFor(mw, dealt("Digger", "Water", text.startsWith("Choose") ? "Summon" : "Backup", 9, 0, null, null, text)), text);
		});
	}

	@Test
	void theCpuDoesNotTradeAForwardItCouldPlayBackForLess() {
		record Row(int foe, int others, int removed) {}
		for (Row row : List.of(new Row(5, 9, 0), new Row(9, 9, 10), new Row(5, 10, 10))) {   // with 10 others it keeps the Forward
			MainWindow mw = p2MainPhase();
			CardData lost = makeForward("Lost", "Lightning", 6, 9000);
			placeP1Forward(mw, makeForward("Foe", "Water", row.foe(), 9000));
			payers(mw, false, "Lightning", "Lightning");
			p2BreakZone(mw, lost);
			p2Spent(mw, row.others(), "Lightning");
			assertEquals(row.removed() > 0, cpuCasts(mw, ramuhForTenLightning(), dealt("Raise", "Water", "Summon", 9, 0, null, null,
					"Choose 1 Forward in your Break Zone. Play it onto the field.")), row.toString());
			resolveStack(mw);
			assertEquals(row.removed(), mw.gameState.getP2PermanentRfp().size(), row.toString());
			assertEquals(row.foe() == 5, mw.gameState.getP2BreakZone().contains(lost), row.toString());
		}
	}

	@Test
	void theCpusCastUsesUpADiscountOnItsNextOne() {
		MainWindow mw = p2MainPhase();
		payers(mw, false, "Fire", "Fire", "Fire", "Fire");
		CardData first = makeForward("First", "Fire", 3, 9000), second = makeForward("Second", "Fire", 3, 9000);
		abilityOf(mw, makeForward("Source", "Fire", 1, 1000), false,
				"During this turn, the cost required to cast your next Forward is reduced by 2 (it cannot become 0).");
		assertEquals(1, mw.castCostFor(first, false));
		assertTrue(cpuCasts(mw, first, second));
		assertEquals(3, mw.castCostFor(second, false));
	}

	// =========================================================================================
	// Opus 7 sweep. (Board behaviour.) A Forward's attack as a Backup sees it (7-033R Snow, 4-066R
	// Nono); "your opponent selects 1 Forward he/she controls. Dull it and Freeze it." (7-025H Cu
	// Chaspel); Forwards that are Monsters too (7-004C Fritt and its family, 12-096H Quacho Queen);
	// a Monster turned Forward for good with a trait (7-006R Varuna); triggers on battle damage wait
	// for what the battle breaks (7-018L Lann); an EX Burst that offers a discard (7-063C Rem,
	// 17-003C, 19-007C) or is printed without its tag (10-053C Sylph and fourteen more); "when a
	// Forward opponent controls becomes dull" (7-091H The Emperor); discards counted by the board
	// (7-032R Jihl Nabaat, 22-024L Kurasame); "Return Ninja to your hand" beside another Ninja
	// (7-118C); a revealed Summon cast for its cost, or that and its extra cost (7-127L Yuna).
	// =========================================================================================

	@Test
	void aBackupSeesAForwardOfItsPlayerAttack() {
		String text = "When a Forward you control attacks, choose 1 Forward opponent controls. Dull it.";
		for (String type : List.of("Backup", "Monster", "Forward"))
			for (boolean own : new boolean[] {true, false}) {
				MainWindow mw = p2MainPhase();
				CardData foe = makeForward("Foe", "Fire", 5, 9000), mine = makeForward("Mine", "Fire", 1, 1000);
				placeP1Forward(mw, foe);
				placeP2Forward(mw, mine);
				CardData snow = dealt("Snow", "Ice", type, 4, 5000, "Commando", "XIII", text);
				switch (type) {
					case "Backup"  -> placeBackup(mw, snow, false);
					case "Monster" -> placeP2Monster(mw, snow);
					default        -> placeP2Forward(mw, snow);
				}
				mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(own ? mine : foe, !own);
				resolveStack(mw);
				assertEquals(own ? CardState.DULL : CardState.ACTIVE, mw.p1ForwardStates.get(0), type + ", its own side's attack: " + own);
			}
	}

	@Test
	void cuChaspelsOpponentPicksTheForwardDulledAndFrozen() {
		MainWindow mw = new MainWindow();                                          // P1's ability, so the CPU picks
		placeP2Forward(mw, makeForward("Cheap", "Fire", 1, 1000));
		placeP2Forward(mw, makeForward("Dear", "Fire", 9, 9000));
		abilityOf(mw, makePlainBackup("Cu Chaspel", "Ice", 2), true, "your opponent selects 1 Forward he/she controls. Dull it and Freeze it.");
		int dulled = mw.p2ForwardStates.indexOf(CardState.DULL);
		assertEquals(1, Collections.frequency(mw.p2ForwardStates, CardState.DULL));
		assertEquals(1, Collections.frequency(mw.p2ForwardFrozen, true));
		assertTrue(mw.p2ForwardFrozen.get(dulled), "the one dulled is the one frozen");
	}

	@Test
	void aForwardThatIsAMonsterTooIsChosenAsEither() {
		for (String type : List.of("Monster", "Forward", "Backup")) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, alsoAMonster("Fritt", 2));
			abilityOf(mw, makeForward("Source", "Fire", 1, 1000), false, "Choose 1 " + type + " opponent controls. Dull it.");
			assertEquals(type.equals("Backup") ? CardState.ACTIVE : CardState.DULL, mw.p1ForwardStates.get(0), type);
		}
		assertTrue(alsoAMonster("Fritt", 2).countsAsMonster());
		assertFalse(makeForward("Fritt", "Fire", 2, 4000).countsAsMonster());
	}

	@Test
	void aForwardThatIsAMonsterTooIsOneOffTheFieldAsWell() {
		for (boolean also : new boolean[] {true, false}) {
			CardData card = also ? alsoAMonster("Fritt", 2) : makeForward("Fritt", "Fire", 2, 4000);
			MainWindow mw = p2MainPhase();
			p2BreakZone(mw, card);
			abilityOf(mw, makeForward("Source", "Fire", 1, 1000), false, "Choose 1 Monster in your Break Zone. Add it to your hand.");
			assertEquals(also ? List.of(card) : List.of(), mw.gameState.getP2Hand());

			mw = p2MainPhase();
			placeP2Forward(mw, dealt("Watcher", "Fire", "Forward", 9, 5000, null, null, "If you control a Monster, Watcher gains +1000 power."));
			placeP2Forward(mw, card);
			assertEquals(also ? 6000 : 5000, mw.effectiveP2ForwardPower(0));
		}
	}

	@Test
	void varunaKeepsItsPowerAndBraveAsAForward() {
		MainWindow mw = p2MainPhase();
		CardData varuna = placeP2Monster(mw, dealt("Varuna", "Fire", "Monster", 2, 8000, "Varuna", "XI", "When a Forward you control deals "
				+ "damage to your opponent, if Varuna is not a Forward, Varuna also becomes a Forward with 8000 power and Brave. (This effect does "
				+ "not end at the end of the turn. This ability will not trigger if Varuna is a Forward.)"));
		CardData hitter = makeForward("Hitter", "Fire", 1, 1000);
		placeP2Forward(mw, hitter);
		assertFalse(mw.actsAsForward(varuna, false));
		mw.autoAbilityTriggers.triggerWatchersForDamageToOpponent(List.of(hitter), false, false);
		resolveStack(mw);
		for (int turn = 0; turn < 2; turn++) {
			assertTrue(mw.actsAsForward(varuna, false));
			assertEquals(8000, mw.p2MonsterForwardPower(0));
			assertTrue(mw.effectiveMonsterHasTrait(false, 0, CardData.Trait.BRAVE));
			mw.fireEndOfTurnEffects(false);
		}
	}

	@Test
	void lannAimsPastTheForwardHisBattleBreaks() {
		for (int run = 0; run < 4; run++) {                                        // the CPU breaks ties at random
			MainWindow mw = p2MainPhase();
			CardData blocker = makeForward("Blocker", "Fire", 1, 1000), other = makeForward("Other", "Fire", 5, 8000);
			placeP1Forward(mw, blocker);
			placeP1Forward(mw, other);
			CardData lann = dealt("Lann", "Fire", "Forward", 4, 8000, "Mirage Keeper", "WOFF", "When Lann deals damage to your opponent or to a "
					+ "Forward, choose 1 Forward. You may pay 《Fire》《Fire》《Fire》《1》. If you do so, deal it damage equal to Lann's power.");
			placeP2Forward(mw, lann);
			payers(mw, false, "Fire", "Fire", "Fire", "Fire");
			mw.resolveCombat(lann, false, 0, blocker, true, 0);
			resolveStack(mw);
			assertEquals(List.of(), mw.p1ForwardCards);
			assertEquals(List.of(lann), mw.p2ForwardCards);
		}
	}

	@Test
	void anArrivalThatAsksForADiscardFirstAsksOnItsBurstToo() {
		String rem = "[[ex]]EX BURST[[/]] When Rem enters the field, you may discard 1 card. If you do so, search for 1 Job Class Zero Cadet and "
				+ "add it to your hand.";
		for (boolean burst : new boolean[] {false, true})
			for (boolean holding : new boolean[] {false, true}) {
				MainWindow mw = p2MainPhase();
				p2Deck(mw, 3, "Fire", 1);
				CardData cadet = dealt("Ace", "Fire", "Forward", 1, 1000, "Class Zero Cadet", null, ""), held = makeForward("Held", "Fire", 1, 1000);
				mw.gameState.getIdentity().put(cadet, false);
				mw.gameState.getP2MainDeck().addLast(cadet);
				if (holding) p2Holds(mw, held);
				CardData card = dealt("Rem", "Wind", "Forward", 2, 5000, "Class Zero Cadet", "TYPE-0", rem);
				mw.gameState.getIdentity().put(card, false);
				if (burst) mw.autoAbilityTriggers.triggerExBurst(card, false);
				else       placeP2Forward(mw, card);
				resolveStack(mw);
				String row = "as a burst: " + burst + ", holding a card: " + holding;
				assertEquals(holding ? List.of(cadet) : List.of(), mw.gameState.getP2Hand(), row);
				assertEquals(holding ? List.of(held) : List.of(), mw.gameState.getP2BreakZone(), row);
			}
	}

	@Test
	void aBurstPrintedWithoutItsTagIsRead() {
		record Row(String type, String text, String burst) {}
		for (Row row : List.of(
				new Row("Summon", "EX BURST Choose 1 Forward. Deal it 3000 damage. Draw 1 card.", "Choose 1 Forward. Deal it 3000 damage. Draw 1 card."),
				new Row("Backup", "EX BURST When Card enters the field, draw 1 card.[[br]]   《Dull》: Draw 2 cards.", "draw 1 card."),
				new Row("Backup", "[[ex]]EX BURST[[/]] When Card enters the field, draw 1 card.", "draw 1 card."),
				new Row("Backup", "When Card enters the field, draw 1 card.", ""))) {
			CardData c = dealt("Card", "Wind", row.type(), 2, 0, null, null, row.text());
			assertEquals(row.burst(), c.exBurstEffect(), row.text());
			assertEquals(0, c.exBurstDamageThreshold());
		}
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
		CardData sylph = dealt("Sylph", "Wind", "Summon", 2, 0, null, null, "EX BURST Choose 1 Forward. Deal it 3000 damage. Draw 1 card.");
		mw.gameState.getIdentity().put(sylph, false);
		p2Deck(mw, 3, "Fire", 1);
		int held = mw.gameState.getP2Hand().size();
		mw.autoAbilityTriggers.triggerExBurst(sylph, false);
		resolveStack(mw);
		assertEquals(3000, mw.p1ForwardDamage.get(0));
		assertEquals(held + 1, mw.gameState.getP2Hand().size());
	}

	@Test
	void theEmperorAnswersAnOpposingForwardDulledOnHisTurn() {
		String text = "During your turn, when a Forward opponent controls becomes dull, choose 1 active Forward opponent controls. Deal it 3000 damage.";
		record Row(boolean onHisTurn, boolean theirs, int damage) {}
		for (Row row : List.of(new Row(true, true, 3000), new Row(true, false, 0), new Row(false, true, 0))) {
			MainWindow mw = row.onHisTurn() ? p2MainPhase() : new MainWindow();
			if (!row.onHisTurn()) advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
			placeP1Forward(mw, makeForward("Dulled", "Fire", 1, 1000));
			placeP1Forward(mw, makeForward("Active", "Fire", 5, 9000));
			placeP2Forward(mw, dealt("The Emperor", "Lightning", "Forward", 5, 9000, "Emperor", "II", text));
			placeP2Forward(mw, makeForward("Ally", "Fire", 1, 1000));
			asAbilityOf(mw, makePlainBackup("Duller", "Ice", 1), false, () -> mw.buildGameContext(false)
					.dullTarget(new ForwardTarget(row.theirs(), row.theirs() ? 0 : 1, ForwardTarget.CardZone.FORWARD)));
			resolveStack(mw);
			assertEquals(row.damage(), mw.p1ForwardDamage.get(1), row.toString());
		}
	}

	@Test
	void aDiscardCountedByTheBoardTakesThatMany() {
		record Row(String text, int held, int left) {}
		for (Row row : List.of(
				new Row("For each Job PSICOM you control, your opponent discards 1 card from his/her hand.", 4, 2),
				new Row("Your opponent discards 1 card for each Ice Backup you control.", 4, 1),
				new Row("Your opponent discards 1 card for each Ice Backup you control.", 2, 0),
				new Row("Your opponent discards 1 card for each Wind Backup you control.", 4, 4),
				new Row("Your opponent discards 1 card.", 4, 3))) {
			MainWindow mw = new MainWindow();                                      // P1's ability, so the CPU discards
			payers(mw, true, "Ice", "Ice", "Ice", "Fire");
			for (int i = 0; i < 2; i++) placeP1Forward(mw, dealt("Psicom " + i, "Ice", "Forward", 1, 1000, "PSICOM", "XIII", ""));
			for (int i = 0; i < row.held(); i++) p2Holds(mw, makeForward("Held " + i, "Fire", 1, 1000));
			abilityOf(mw, makePlainBackup("Source", "Ice", 4), true, row.text());
			assertEquals(row.left(), mw.gameState.getP2Hand().size(), row.toString());
		}
	}

	@Test
	void theCpuPicksJihlsDamageWhenThereIsNoHandToDiscardFrom() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Dull", "Fire", 5, 9000));
		mw.p1ForwardStates.set(0, CardState.DULL);
		p2Enters(mw, dealt("Jihl Nabaat", "Ice", "Backup", 4, 0, "PSICOM", "XIII", "When Jihl Nabaat enters the field, select 1 of the 2 following "
				+ "actions.[[br]] \"For each Job PSICOM you control, your opponent discards 1 card from his/her hand.\"[[br]] \"Deal 4000 damage to all "
				+ "the dull Forwards opponent controls.\""));
		assertEquals(4000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void aCardThatReturnsItselfIsTheOneReturned() {
		for (String text : List.of("Return Ninja to your hand.", "Return Ninja to its owner's hand."))
			for (int user : new int[] {0, 1}) {
				MainWindow mw = p2MainPhase();
				CardData[] ninjas = { makePlainBackup("Ninja", "Water", 2), makePlainBackup("Ninja", "Water", 2) };
				for (CardData c : ninjas) placeBackup(mw, c, false);
				abilityOf(mw, ninjas[user], false, text);
				assertSame(ninjas[user], mw.gameState.getP2Hand().get(0), text);
				assertEquals(1, mw.gameState.getP2Hand().size(), text);
				assertSame(ninjas[1 - user], mw.p2BackupCards[1 - user], text);
			}
	}

	private static final String YUNA_7_127L = "Reveal the top card of your deck. If it is a Summon, you may pay the cost and cast it.";

	/** P2 with {@code top} on its deck and {@code backups} Ice Backups, after Yuna's reveal has resolved. */
	private static MainWindow yunaReveals(CardData top, int backups) {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
		p2Deck(mw, 9, "Fire", 1);
		mw.gameState.getIdentity().put(top, false);
		mw.gameState.getP2MainDeck().addFirst(top);
		mw.gameState.getP2Hand().clear();
		payers(mw, false, Collections.nCopies(backups, "Ice").toArray(String[]::new));
		abilityOf(mw, makeForward("Yuna", "Light", 2, 6000), false, YUNA_7_127L);
		resolveStack(mw);
		return mw;
	}

	@Test
	void yunaCastsTheRevealedSummonForItsCost() {
		for (int backups : new int[] {2, 3, 4}) {
			CardData summon = dealt("Shiva", "Ice", "Summon", 3, 0, null, null, "Choose 1 Forward. Deal it 5000 damage.");
			MainWindow mw = yunaReveals(summon, backups);
			boolean paid = backups >= 3;
			assertEquals(paid ? 5000 : 0, mw.p1ForwardDamage.get(0), backups + " Backups");
			assertEquals(paid ? 3 : 0, Arrays.stream(mw.p2BackupStates).filter(s -> s == CardState.DULL).count(), backups + " Backups");
			assertEquals(!paid, mw.gameState.getP2MainDeck().peekFirst() == summon, "unpaid, it goes back on top");
			assertEquals(paid, mw.gameState.getP2BreakZone().contains(summon));
		}
		CardData forward = makeForward("Forward", "Ice", 1, 1000);
		assertSame(forward, yunaReveals(forward, 4).gameState.getP2MainDeck().peekFirst(), "not a Summon");
	}

	/** The two answers to "you may pay the cost and cast it" for a Summon with an extra cost, as the reveal offers them. */
	private static final int CAST = 0, CAST_WITH_EXTRA = 1;

	/** P1's Yuna reveals {@code top}, beside {@code backups} Ice Backups; P1 gives {@code answers} in order, then takes nothing. */
	private static MainWindow p1YunaReveals(CardData top, int backups, List<ChoiceKind> asked, Consumer<MainWindow> board, List<List<Integer>> answers) {
		Deque<List<Integer>> script = new ArrayDeque<>(answers);
		MainWindow mw = new MainWindow() {
			@Override List<Integer> decide(PlayerChoice choice) {
				if (!choice.chooserIsP1()) return super.decide(choice);
				asked.add(choice.kind());
				List<Integer> answer = script.isEmpty() ? List.of() : script.poll();
				assertTrue(choice.legal().test(answer), choice.kind() + " " + answer);
				return answer;
			}
		};
		mw.gameState.getIdentity().put(top, true);
		mw.gameState.getP1MainDeck().clear();
		mw.gameState.getP1MainDeck().addFirst(top);
		mw.gameState.getP1Hand().clear();
		payers(mw, true, Collections.nCopies(backups, "Ice").toArray(String[]::new));
		board.accept(mw);
		abilityOf(mw, makeForward("Yuna", "Light", 2, 6000), true, YUNA_7_127L);
		resolveStack(mw);
		return mw;
	}

	private static CardData extraCostSummon(String extra, String text) {
		return dealt("Shiva", "Ice", "Summon", 2, 0, null, null, "If you cast Shiva, " + extra + "[[br]] " + text);
	}

	@Test
	void yunaOffersTheRevealedSummonsExtraCost() {
		String text = "Deal 1000 damage to all the Forwards opponent controls. If you paid the extra cost, deal 7000 damage to all the "
				+ "Forwards opponent controls instead.";
		String price = "you may pay an extra 《Ice》《1》.", fromBz = "you may remove 2 Ice cards in your Break Zone from the game as an extra cost.";
		CardData ice = makeForward("Ice1", "Ice", 1, 1000), fire = makeForward("Fire1", "Fire", 1, 1000), ice2 = makeForward("Ice2", "Ice", 1, 1000);
		Consumer<MainWindow> foe = mw -> placeP2Forward(mw, makeForward("Foe", "Water", 5, 9000));
		Consumer<MainWindow> zone = foe.andThen(mw -> mw.gameState.getP1BreakZone().addAll(List.of(ice, fire, ice2)));
		for (int way : new int[] {CAST, CAST_WITH_EXTRA}) {
			boolean extra = way == CAST_WITH_EXTRA;
			List<ChoiceKind> asked = new ArrayList<>();
			MainWindow mw = p1YunaReveals(extraCostSummon(price, text), 5, asked, foe, List.of(List.of(way), payment(extra ? 4 : 2)));
			assertEquals(extra ? 7000 : 1000, mw.p2ForwardDamage.get(0));
			assertEquals(extra ? 4 : 2, Arrays.stream(mw.p1BackupStates).filter(s -> s == CardState.DULL).count());
			assertEquals(List.of(ChoiceKind.OPTION, ChoiceKind.CAST_PAYMENT), asked);

			mw = p1YunaReveals(extraCostSummon(fromBz, text), 2, new ArrayList<>(), zone,
					extra ? List.of(List.of(way), List.of(0, 2), payment(2)) : List.of(List.of(way), payment(2)));
			assertEquals(extra ? 7000 : 1000, mw.p2ForwardDamage.get(0));
			assertEquals(extra ? List.of(ice, ice2) : List.of(), mw.gameState.getP1PermanentRfp());
		}
	}

	@Test
	void backingOutOfYunasPaymentPutsTheOfferAgain() {
		CardData summon = extraCostSummon("you may pay an extra 《Ice》《1》.", "Deal 1000 damage to all the Forwards opponent controls. "
				+ "If you paid the extra cost, deal 7000 damage to all the Forwards opponent controls instead.");
		Consumer<MainWindow> foe = mw -> placeP2Forward(mw, makeForward("Foe", "Water", 5, 9000));
		MainWindow mw = p1YunaReveals(summon, 5, new ArrayList<>(), foe, List.of(List.of(CAST_WITH_EXTRA), List.of(), List.of(CAST), payment(2)));
		assertEquals(1000, mw.p2ForwardDamage.get(0));
		mw = p1YunaReveals(summon, 5, new ArrayList<>(), foe, List.of(List.of(CAST_WITH_EXTRA), List.of(), List.of()));
		assertEquals(0, mw.p2ForwardDamage.get(0));
		assertSame(summon, mw.gameState.getP1MainDeck().peekFirst(), "declined, it goes back on top");
		assertEquals(0, Arrays.stream(mw.p1BackupStates).filter(s -> s == CardState.DULL).count(), "and nothing was spent");
	}

	@Test
	void theCardYunasSummonDiscardsForItsExtraCostPaysNoCp() {
		CardData fenrir = extraCostSummon("you may discard 1 card as an extra cost.", "Choose 1 Forward opponent controls. If its cost is "
				+ "equal to the cost of the card discarded by the extra cost, break it and draw 1 card.");
		CardData five = makeForward("Five", "Ice", 5, 1000), other = makeForward("Other", "Ice", 1, 1000), foe = makeForward("Foe", "Water", 5, 9000);
		Consumer<MainWindow> board = mw -> { placeP2Forward(mw, foe); mw.gameState.getP1Hand().addAll(List.of(five, other)); };
		int aim = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD).choiceCode();
		MainWindow mw = p1YunaReveals(fenrir, 0, new ArrayList<>(), board,
				List.of(List.of(CAST_WITH_EXTRA), List.of(0), payment(0, 1), List.of(aim)));
		assertEquals(List.of(foe), mw.gameState.getP2BreakZone());
		assertEquals(Set.of(five, other, fenrir), Set.copyOf(mw.gameState.getP1BreakZone()));
		assertThrows(AssertionError.class, () -> p1YunaReveals(fenrir, 0, new ArrayList<>(), board,
				List.of(List.of(CAST_WITH_EXTRA), List.of(0), payment(0, 0))), "the same card twice");
	}

	@Test
	void theCpusYunaPaysTheExtraCostWhereItIsWorthIt() {
		String text = "Choose 1 Forward. Deal it 9000 damage. If you paid the extra cost, also draw 1 card.";
		for (int backups : new int[] {2, 4}) {
			MainWindow mw = yunaReveals(extraCostSummon("you may pay an extra 《Ice》《1》.", text), backups);
			assertTrue(mw.p1ForwardCards.isEmpty());
			assertEquals(backups == 4 ? 1 : 0, mw.gameState.getP2Hand().size(), backups + " Backups");
			assertEquals(backups, Arrays.stream(mw.p2BackupStates).filter(s -> s == CardState.DULL).count());
		}
	}

	@Test
	void aSummonCastFromHandByAnEffectOffersItsExtraCostToo() {
		String text = "Choose 1 Forward. Deal it 9000 damage. If you paid the extra cost, also draw 1 card.";
		for (int backups : new int[] {1, 3}) {                                                         // the Summon costs 1 less, and 2 more with the extra
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
			p2Deck(mw, 9, "Fire", 1);
			mw.gameState.getP2Hand().clear();
			payers(mw, false, Collections.nCopies(backups, "Ice").toArray(String[]::new));
			p2Holds(mw, extraCostSummon("you may pay an extra 《Ice》《1》.", text));
			abilityOf(mw, makeForward("Mystic Knight", "Wind", 2, 6000), false, "Cast 1 Summon from your hand. The cost required to cast it is "
					+ "reduced by 1 (it cannot become 0).");
			resolveStack(mw);
			assertTrue(mw.p1ForwardCards.isEmpty());
			assertEquals(backups == 3 ? 1 : 0, mw.gameState.getP2Hand().size(), backups + " Backups");
			assertEquals(backups, Arrays.stream(mw.p2BackupStates).filter(s -> s == CardState.DULL).count());
		}
	}

	@Test
	void aRevealedSummonIsCastAsAnyOtherIs() {
		String perElement = "Choose 1 Forward. Deal it 4000 damage for each CP of a different Element you paid to cast Cactuar.";
		MainWindow mw = yunaReveals(dealt("Cactuar", "Ice", "Summon", 2, 0, null, null, perElement), 2);
		assertEquals(4000, mw.p1ForwardDamage.get(0), "the CP it was paid with is counted");
		assertEquals(1, mw.p2Turn.cardsCastThisTurn);
		assertTrue(mw.p2Turn.summonCastThisTurn);
		mw = yunaReveals(dealt("Bahamut", "Ice", "Summon", 2, 0, null, null, "You can only pay with CP produced by Backups to cast Bahamut.[[br]] "
				+ "Choose 1 Forward. Deal it 5000 damage."), 1);
		assertEquals(0, mw.p1ForwardDamage.get(0), "one Backup short");

		mw = p2MainPhase();
		CardData free = makeSummon("Ifrit", "Fire", 1, "Draw 1 card.");
		p2Deck(mw, 2, "Fire", 1);
		mw.gameState.getIdentity().put(free, false);
		mw.gameState.getP2MainDeck().addFirst(free);
		abilityOf(mw, makeForward("Seymour", "Lightning", 2, 6000), false,
				"Reveal the top card of your deck. If it is a Summon, you may cast it without paying the cost.");
		resolveStack(mw);
		assertEquals(1, mw.p2Turn.cardsCastThisTurn, "a free cast is a cast too");
	}

	@Test
	void aRevealedCardIsPlayedOnlyIfItsPlayerSaysSo() {
		for (boolean yes : new boolean[] {true, false}) {
			List<Boolean> asked = new ArrayList<>();
			MainWindow mw = new MainWindow() {
				@Override boolean decideYesNo(boolean chooserIsP1, String waitPrompt, BooleanSupplier localAsk, BooleanSupplier cpuAnswer) {
					asked.add(chooserIsP1);
					return yes;
				}
			};
			CardData top = makeForward("Top", "Fire", 1, 1000);
			mw.gameState.getIdentity().put(top, false);
			mw.gameState.getP2MainDeck().clear();
			mw.gameState.getP2MainDeck().addFirst(top);
			abilityOf(mw, makeForward("Source", "Fire", 1, 1000), false,
					"Reveal the top card of your deck. If it is a Forward, you may play it onto the field.");
			assertEquals(List.of(false), asked, "P2 is asked, once");
			assertEquals(yes ? List.of(top) : List.of(), mw.p2ForwardCards);
			assertEquals(yes ? 0 : 1, mw.gameState.getP2MainDeck().size());
		}
	}

	// =========================================================================================
	// Opus 6 sweep. (Board behaviour.) A card removed from its Battle (6-062R Rikku); a shield
	// against breaks that deal no damage, when everything is broken (6-083H Y'shtola and eighteen
	// more); "the next damage it deals to a Forward becomes 0" spent by an ability (6-060H Lezaford,
	// 4-070C Archer); a play from hand or a search (6-124L Yuna); and the CPU's side of a free cast
	// on a menu (6-064H Ajido-Marujido, 8-042L Dark Fina), of "the first … the other" (6-107R
	// Ultimecia) and of an exact number to choose (13-009H Selphie), made up with a card
	// of its own where that is a fair trade (20-029C Jihl Nabaat, 23-028L Cecil).
	// =========================================================================================


	/** P2's attack, with {@code rikku} on its field and another Rikku in its hand to discard. */
	private static MainWindow rikkusAttackPhase(CardData rikku, CardData foe) {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P2, GameState.GamePhase.ATTACK);
		placeP1Forward(mw, foe);
		placeP2Forward(mw, rikku);
		p2Holds(mw, makeForward("Rikku", "Wind", 1, 1000));
		return mw;
	}

	@Test
	void rikkuEscapesOnlyABattleSheIsIn() {
		CardData foe = makeForward("Foe", "Fire", 5, 9000);
		for (boolean attacks : new boolean[] {true, false}) {
			CardData rikku = rikku(), ally = makeForward("Ally", "Fire", 1, 1000);
			MainWindow mw = rikkusAttackPhase(rikku, foe);
			placeP2Forward(mw, ally);
			assertFalse(p2CanUse(mw, rikku, 0), "no battle");
			mw.attackSubStep = 1;
			mw.p2DeclaredAttackers.add(attacks ? rikku : ally);
			assertFalse(p2CanUse(mw, rikku, 0), "attacking, not blocked yet: " + attacks);
			mw.attackSubStep = 2;
			mw.p1BlockingIdx = 0;
			mw.p1BlockedByAttacker = attacks ? rikku : ally;
			assertEquals(attacks, p2CanUse(mw, rikku, 0), "blocked: " + attacks);
		}
		CardData rikku = rikku();                                                  // she blocks
		MainWindow mw = rikkusAttackPhase(rikku, foe);
		mw.attackSubStep = 2;
		mw.p1DeclaredAttackers.add(foe);
		mw.p2BlockingIdx = 0;
		mw.p2BlockedByAttacker = foe;
		assertTrue(p2CanUse(mw, rikku, 0));
	}

	@Test
	void rikkusEscapeEndsOneBattle() {
		CardData rikku = rikku(), foe = makeForward("Foe", "Fire", 5, 9000), theirs = rikku();
		MainWindow mw = rikkusAttackPhase(rikku, foe);
		placeP1Forward(mw, theirs);
		mw.attackSubStep = 2;
		mw.p2DeclaredAttackers.add(rikku);
		mw.p1BlockingIdx = 0;
		mw.p1BlockedByAttacker = rikku;
		assertTrue(p2Uses(mw, rikku, 0));
		assertEquals(Set.of(rikku), mw.escapedFromBattle, "not the Rikku across the table");
		mw.resolveCombat(rikku, false, 0, foe, true, 0);
		assertEquals(List.of(rikku), mw.p2ForwardCards);
		assertEquals(0, mw.p1ForwardDamage.get(0));
		mw.resolvePostCombatBreaks();
		mw.resolveCombat(rikku, false, 0, foe, true, 0);
		assertEquals(List.of(), mw.p2ForwardCards, "the next battle is fought");
	}

	@Test
	void rikkusEscapeEndsABattleWithAMonsterToo() {
		CardData rikku = rikku(), foe = makeForward("Foe", "Fire", 5, 9000), monster = dealt("Behemoth", "Fire", "Monster", 1, 0, null, null, "");
		MainWindow mw = rikkusAttackPhase(rikku, foe);
		placeP1MonsterForward(mw, monster, 9000);
		mw.escapedFromBattle.add(rikku);
		mw.resolveActingCombat(rikku, false, monster, true);
		assertEquals(List.of(rikku), mw.p2ForwardCards);
		mw.resolvePostCombatBreaks();
		mw.resolveActingCombat(rikku, false, monster, true);
		assertEquals(List.of(), mw.p2ForwardCards);
	}

	@Test
	void aPartyFightsOnWithoutTheMemberThatEscaped() {
		for (int gone = 0; gone < 3; gone++) {                                     // neither, one, both
			CardData rikku = rikku(), ally = makeForward("Ally", "Wind", 1, 2000), foe = makeForward("Foe", "Fire", 5, 9000);
			MainWindow mw = rikkusAttackPhase(rikku, foe);
			placeP2Forward(mw, ally);
			List<CardData> party = List.of(rikku, ally);
			mw.escapedFromBattle.addAll(party.subList(0, gone));
			List<Integer> spreadOver = new ArrayList<>();
			mw.resolvePartyBlockDamage(false, party, foe, (members, power, then) -> {
				spreadOver.addAll(members);
				then.accept(Map.of(members.get(members.size() - 1), power));
			}, spread -> {});
			assertEquals(gone == 0 ? 9000 : gone == 1 ? 2000 : 0, mw.p1ForwardCards.isEmpty() ? 9000 : mw.p1ForwardDamage.get(0), gone + " escaped");
			assertFalse(gone > 0 && spreadOver.contains(0), "no damage is offered to the one gone");
			assertEquals(gone == 2 ? party : List.of(rikku), mw.p2ForwardCards, gone + " escaped");
		}
	}

	@Test
	void aShieldAgainstBreaksThatDealNoDamageStandsThroughAMassBreak() {
		record Row(String text, boolean theirAbility, boolean theirSummon, boolean ownAbility) {}
		for (Row row : List.of(
				new Row("Shielded cannot be broken by opposing Summons or abilities that don't deal damage.", true, true, false),
				new Row("Shielded cannot be broken by opposing abilities that don't deal damage.", true, false, false),
				new Row("Shielded cannot be broken by abilities that don't deal damage.", true, false, true),
				new Row("Shielded cannot be broken.", true, true, true),
				new Row("", false, false, false)))
			for (int by = 0; by < 3; by++) {
				MainWindow mw = p2MainPhase();
				CardData shielded = dealt("Shielded", "Fire", "Forward", 5, 8000, null, null, row.text()), other = makeForward("Other", "Fire", 5, 8000);
				placeP2Forward(mw, shielded);
				placeP2Forward(mw, other);
				if (by == 1) {
					CardData zodiark = makeSummon("Zodiark", "Dark", 9, "Break all the Forwards.");
					mw.gameState.getIdentity().put(zodiark, true);
					mw.gameState.pushStack(new StackEntry(zodiark, null, null, true, 0, false, List.of(), false, false, 0, 0));
					resolveStack(mw);
				} else {
					abilityOf(mw, makePlainBackup("Source", "Fire", 1), by == 0, "Break all the Forwards.");
				}
				boolean stands = by == 0 ? row.theirAbility() : by == 1 ? row.theirSummon() : row.ownAbility();
				assertEquals(stands ? List.of(shielded) : List.of(), mw.p2ForwardCards, row.text() + " " + by);
			}
	}

	@Test
	void theNextDamageAForwardDealsIsZeroWhetherByItsAbilityOrInBattle() {
		String text = "Choose 1 Forward. During this turn, the next damage it deals to a Forward becomes 0 instead.";
		CardData foe = makeForward("Foe", "Fire", 5, 3000);
		for (boolean abilityFirst : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			CardData mine = makeForward("Mine", "Fire", 5, 9000);
			placeP1Forward(mw, foe);
			placeP2Forward(mw, mine);
			abilityOf(mw, makePlainBackup("Lezaford", "Wind", 7), false, text);
			for (int hit = 0; hit < 2; hit++) {
				if ((hit == 0) == abilityFirst)
					asAbilityOf(mw, foe, true, () -> mw.buildGameContext(true).damageTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD), 2000));
				else
					mw.resolveCombat(mine, false, 0, foe, true, 0);
				resolveStack(mw);
				assertEquals(hit == 0 ? 0 : abilityFirst ? 3000 : 2000, mw.p2ForwardDamage.get(0), "ability first: " + abilityFirst + ", hit " + hit);
			}
		}
	}

	private static final String YUNA_6_124L = "When Yuna enters the field, play 1 Job Gullwings Forward from your hand onto the field or search for "
			+ "1 Job Gullwings Forward other than Card Name Yuna and add it to your hand.";

	private static CardData gullwing(String name) {
		return dealt(name, "Water", "Forward", 1, 1000, "Gullwings", "X", "");
	}

	@Test
	void yunaPlaysAGullwingOrSearchesForOne() {
		for (int pick : new int[] {0, 1}) {
			CardData held = gullwing("Rikku"), found = gullwing("Paine"), yuna = dealt("Yuna", "Water", "Forward", 6, 8000, "Gullwings", "X", YUNA_6_124L);
			List<Integer> options = new ArrayList<>();
			MainWindow mw = new MainWindow() {
				@Override List<Integer> decideOptions(boolean chooserIsP1, int n, int count, String wait,
						Supplier<List<Integer>> local, Supplier<List<Integer>> cpu) {
					options.add(n);
					return List.of(pick);
				}
			};
			advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
			p2Deck(mw, 5, "Fire", 1);
			for (CardData c : List.of(gullwing("Yuna"), found)) {
				mw.gameState.getIdentity().put(c, false);
				mw.gameState.getP2MainDeck().addLast(c);
			}
			mw.gameState.getP2Hand().clear();
			p2Holds(mw, held);
			placeP2Forward(mw, yuna);
			resolveStack(mw);
			assertEquals(2, options.get(0), "two to pick from");
			assertEquals(pick == 0 ? List.of(yuna, held) : List.of(yuna), mw.p2ForwardCards);
			assertEquals(pick == 0 ? List.of() : List.of(held, found), mw.gameState.getP2Hand(), "never another Yuna");
		}
	}

	@Test
	void theCpusYunaSearchesWithNoGullwingInHand() {
		for (boolean holds : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			p2Deck(mw, 5, "Fire", 1);
			CardData found = gullwing("Paine"), held = holds ? gullwing("Rikku") : makeForward("Other", "Water", 1, 1000);
			mw.gameState.getIdentity().put(found, false);
			mw.gameState.getP2MainDeck().addLast(found);
			mw.gameState.getP2Hand().clear();
			p2Holds(mw, held);
			CardData yuna = p2Enters(mw, dealt("Yuna", "Water", "Forward", 6, 8000, "Gullwings", "X", YUNA_6_124L));
			assertEquals(holds ? List.of(yuna, held) : List.of(yuna), mw.p2ForwardCards);
			assertEquals(holds ? List.of() : List.of(held, found), mw.gameState.getP2Hand());
		}
	}

	@Test
	void theCpuCastsFreeFromAMenuOnlyASummonWorthCasting() {
		String cast = "\"Cast 1 Summon of cost 7 or less from your hand without paying the cost.\"", search = "\"Search for 1 Summon and add it to your hand.\"";
		String hits = "Choose 1 Forward opponent controls. Deal it 8000 damage.";
		record Row(int cost, boolean foe, boolean casts) {}
		for (Row row : List.of(new Row(7, true, true), new Row(8, true, false), new Row(7, false, false)))
			for (String menu : List.of(search + "[[br]] " + cast, cast + "[[br]] " + search)) {
				MainWindow mw = p2MainPhase();
				if (row.foe()) placeP1Forward(mw, makeForward("Foe", "Water", 5, 9000));
				p2Deck(mw, 5, "Fire", 1);
				CardData held = makeSummon("Shiva", "Ice", row.cost(), hits), found = makeSummon("Ifrit", "Fire", 1, "Draw 1 card.");
				mw.gameState.getIdentity().put(found, false);
				mw.gameState.getP2MainDeck().addLast(found);
				mw.gameState.getP2Hand().clear();
				p2Holds(mw, held);
				p2Enters(mw, dealt("Dark Fina", "Ice", "Forward", 7, 9000, null, "FFBE",
						"When Dark Fina enters the field, select 1 of the 2 following actions.[[br]] " + menu));
				if (row.foe()) assertEquals(row.casts() ? 8000 : 0, mw.p1ForwardDamage.get(0), row + " " + menu);
				assertEquals(row.casts() ? List.of() : List.of(held, found), mw.gameState.getP2Hand(), row + " " + menu);
			}
	}

	@Test
	void theCpuDullsTheFirstForwardAndActivatesItsOwn() {
		MainWindow mw = p2MainPhase();
		CardData dull = makeForward("Dull", "Fire", 9, 9000), active = makeForward("Active", "Fire", 1, 1000);
		placeP1Forward(mw, dull);
		placeP1Forward(mw, active);
		mw.p1ForwardStates.set(0, CardState.DULL);
		placeP2Forward(mw, makeForward("Mine", "Fire", 5, 8000));
		mw.p2ForwardStates.set(0, CardState.DULL);
		abilityOf(mw, makePlainBackup("Ultimecia", "Water", 1), false, "Choose 2 Forwards. Dull the first Forward and activate the other.");
		assertEquals(List.of(CardState.DULL, CardState.DULL), mw.p1ForwardStates);
		assertEquals(List.of(CardState.ACTIVE), mw.p2ForwardStates);
	}

	@Test
	void theCpuMeetsAnExactNumberToChooseWithItsOwnCards() {
		record Row(String text, int theirs, int own) {}
		for (Row row : List.of(new Row("Choose 2 Forwards. Break them.", 0, 1), new Row("Choose up to 2 Forwards. Break them.", 0, 2))) {
			MainWindow mw = p2MainPhase();
			CardData dear = makeForward("Dear", "Fire", 5, 8000);
			placeP1Forward(mw, makeForward("Foe", "Fire", 5, 8000));
			placeP2Forward(mw, dear);
			placeP2Forward(mw, makeForward("Cheap", "Fire", 1, 1000));
			abilityOf(mw, makePlainBackup("Source", "Fire", 1), false, row.text());
			assertEquals(row.theirs(), mw.p1ForwardCards.size(), row.text());
			assertEquals(row.own(), mw.p2ForwardCards.size(), row.text());
			assertSame(dear, mw.p2ForwardCards.get(0), "the one it misses least");
		}
	}

	@Test
	void theCpuHoldsAHarmThatWouldHaveToTakeItsOwnCardsToo() {
		record Row(String text, int needs) {}
		for (Row row : List.of(
				new Row("《Dull》: Choose 2 Forwards. Break them.", 2),
				new Row("《Dull》: Choose up to 2 Forwards. Break them.", 1),
				new Row("《Dull》: Choose 2 Forwards opponent controls. Dull them.", 1),
				new Row("《Dull》: Choose 2 Forwards. Dull the first Forward and activate the other.", 1),
				new Row("《Dull》: Choose 2 Forwards. Deal 8000 damage to the first Forward and dull and Freeze the other.", 2))) {
			MainWindow mw = p2MainPhase();
			CardData source = dealt("Source", "Fire", "Forward", 2, 5000, null, null, row.text());
			placeP2Forward(mw, source);
			placeP2Forward(mw, makeForward("Mine", "Fire", 1, 1000));
			ComputerPlayer cpu = new ComputerPlayer(mw);
			for (int foes = 0; foes < 3; foes++) {
				if (foes > 0) placeP1Forward(mw, makeForward("Foe " + foes, "Fire", 5, 8000));
				assertEquals(foes < row.needs(), cpu.harmWouldOnlyHitP2(source.actionAbilities().get(0), source), row.text() + " against " + foes);
			}
		}
	}

	private static final String HOLDS_TWO = "When you do so, choose 2 Characters. Dull them and Freeze them.";

	/** Whether P2's CPU pays 《Ice》《Ice》 to Dull and Freeze two, as Jihl Nabaat is put into the Break Zone. */
	private static boolean jihlPays(MainWindow mw) {
		CardData jihl = dealt("Jihl Nabaat", "Ice", "Forward", 3, 7000, "PSICOM", "XIII",
				"When Jihl Nabaat is put from the field into the Break Zone, you may pay 《Ice》《Ice》. " + HOLDS_TWO);
		placeP2Forward(mw, jihl);
		mw.breakP2Forward(mw.p2ForwardCards.indexOf(jihl));
		resolveStack(mw);
		boolean paid = Arrays.stream(mw.p2BackupStates).filter(s -> s == CardState.DULL).count() == 2;
		assertEquals(paid, mw.p1ForwardFrozen.contains(true), "paid for, it lands");
		return paid;
	}

	/** Whether P2's CPU takes a point of damage to Dull and Freeze two, as Cecil arrives. */
	private static boolean cecilTakesThePoint(MainWindow mw) {
		p2Deck(mw, 5, "Fire", 1);
		int damage = mw.gameState.getP2DamageZone().size();
		p2Enters(mw, dealt("Cecil", "Ice", "Forward", 3, 9000, "Dark Knight", "IV",
				"When Cecil enters the field, you may receive 1 point of damage. " + HOLDS_TWO));
		boolean taken = mw.gameState.getP2DamageZone().size() > damage;
		assertEquals(taken, mw.p1ForwardFrozen.contains(true), "paid for, it lands");
		return taken;
	}

	/** A P2 Forward that has been out since before this turn. */
	private static void placeP2Attacker(MainWindow mw, CardData card) {
		placeP2Forward(mw, card);
		mw.p2ForwardPlayedOnTurn.set(mw.p2ForwardCards.indexOf(card), 0);
	}

	@Test
	void theCpuGivesUpACardOfItsOwnToHoldDownADearOne() {
		assertFalse(jihlPays(facing()), "nothing to hold down");
		assertFalse(jihlPays(facing(2)), "a cheap Forward");
		assertTrue(jihlPays(facing(5)), "a dear one, for Backups it has no other use for");
		assertTrue(jihlPays(facing(2, 2)), "none of its own to give up");
		MainWindow mw = facing(5);
		p2Holds(mw, makeForward("Castable", "Ice", 2, 5000));
		assertFalse(jihlPays(mw), "the Backups would cast this");
	}

	@Test
	void theCpuGivesUpTheCardItMissesLeast() {
		MainWindow mw = facing(7);
		CardData dear = makeForward("Dear", "Ice", 6, 9000);
		placeP2Attacker(mw, dear);
		mw.p2ForwardStates.set(0, CardState.DULL);
		assertTrue(jihlPays(mw));
		assertEquals(List.of(false), mw.p2ForwardFrozen, "not the Forward, dull as it is");
		assertTrue(mw.p2BackupFrozen[0] ^ mw.p2BackupFrozen[1], "one of the Backups that paid");
	}

	@Test
	void theCpuCountsAPointOfDamageAsACard() {
		assertFalse(cecilTakesThePoint(facing(5)), "a dear Forward for a Backup and a point");
		for (int cost : new int[] {5, 2}) {
			MainWindow mw = facing(cost);
			placeP2Attacker(mw, makeForward("Attacker", "Fire", 1, 1000));
			assertEquals(cost == 5, cecilTakesThePoint(mw), "with an attack it could block, cost " + cost);
		}
		assertTrue(cecilTakesThePoint(facing(2, 2)), "none of its own to give up");
	}

	@Test
	void theCpuHoldsDownTheOneBlockerBetweenItAndTheGame() {
		for (int damage : new int[] {5, 6}) {
			MainWindow mw = facing(1);
			damaged(mw, true, damage);
			placeP2Attacker(mw, makeForward("Attacker", "Fire", 1, 1000));
			assertEquals(damage == 6, cecilTakesThePoint(mw), "P1 at " + damage);
		}
	}

	@Test
	void theCpuHoldsDownTheAttackerThatWouldFinishIt() {
		for (int damage : new int[] {5, 6}) {
			MainWindow mw = facing(1);
			damaged(mw, false, damage);
			assertEquals(damage == 6, jihlPays(mw), "P2 at " + damage);
		}
	}

	@Test
	void theCpuTakesNoPointThatLetsItsOpponentFinishIt() {
		for (int damage : new int[] {3, 5}) {
			MainWindow mw = p2MainPhase();
			placeP1Forward(mw, makeForward("Dear", "Fire", 9, 9000));
			placeP1Forward(mw, dealt("Safe", "Fire", "Forward", 1, 1000, null, null, "Safe cannot be chosen by your opponent's abilities."));
			mw.gameState.getP2Hand().clear();
			damaged(mw, false, damage);
			assertEquals(damage == 3, cecilTakesThePoint(mw), "at " + damage + ", with only Cecil to block or be held down");
		}
	}

	// =========================================================================================
	// Opus 5 sweep. (Board behaviour.) What a choice made on the way to the Stack knows of its chooser,
	// and what being chosen does to it (5-099H Illua, 12-024H Emet-Selch); costs, names and shields
	// read too widely or not at all (5-024H Luneth, 5-045H Barnabas, 5-057C White Mage, 5-138C Moogle
	// Knight, 5-122R Vossler); half an ability run without the rest (5-115C Dark Knight, 5-076C
	// Botanist); an answer from outside the Stack (5-090R Hill Gigas); limits on Monsters acting as
	// Forwards; and the CPU's aim with evasion, "cannot block", Haste and shields.
	// =========================================================================================

	private static final List<String> WAYS_TO_CHOOSE = List.of("Summon", "action", "auto");

	/** P2, in its Main Phase, breaks one of P1's Forwards by a card of {@code element} and {@code cost}, chosen on the way to the Stack. */
	private static void p2BreaksOne(MainWindow mw, String how, String element, int cost) {
		String effect = "hoose 1 Forward opponent controls. Break it.";
		mw.gameState.getP2Hand().clear();
		switch (how) {
			case "Summon" -> {
				payers(mw, false, Collections.nCopies(cost, element).toArray(String[]::new));
				assertTrue(cpuCasts(mw, makeSummon("Chooser", element, cost, "C" + effect)));
				resolveStack(mw);
			}
			case "action" -> {
				CardData user = dealt("Chooser", element, "Forward", cost, 1000, null, null, "《0》: C" + effect);
				placeP2Forward(mw, user);
				assertTrue(p2Uses(mw, user, 0));
			}
			default -> p2Enters(mw, dealt("Chooser", element, "Forward", cost, 1000, null, null, "When Chooser enters the field, c" + effect));
		}
	}

	private static MainWindow p2MainPhaseAgainst(CardData... foes) {
		MainWindow mw = p2MainPhase();
		for (CardData c : foes) {
			mw.suppressAutoAbilityForNextCards = 1;
			placeP1Forward(mw, c);
			mw.suppressAutoAbilityForNextCards = 0;
		}
		return mw;
	}

	@Test
	void anEffectCancelledForWhatItChoseIsCancelledHoweverItWasUsed() {
		String owe = "During each turn, when Owe is chosen by your opponent's Summon or ability for the first time in that turn, cancel its effect.";
		for (String how : WAYS_TO_CHOOSE) {
			CardData chosen = dealt("Owe", "Lightning", "Forward", 4, 8000, null, null, owe);
			MainWindow mw = p2MainPhaseAgainst(chosen);
			if (how.equals("Summon")) {   // the CPU would not cast it to have it cancelled
				CardData chooser = makeSummon("Chooser", "Fire", 1, "Choose 1 Forward opponent controls. Break it.");
				mw.gameState.getIdentity().put(chooser, false);
				mw.showFreeSummonOnStack(chooser, false);
				resolveStack(mw);
				assertTrue(mw.gameLogText().contains("effect cancelled"), mw.gameLogText());
			} else p2BreaksOne(mw, how, "Fire", 1);
			assertEquals(List.of(chosen), mw.p1ForwardCards, how + ", the first time");
			p2BreaksOne(mw, "action", "Fire", 1);
			assertEquals(List.of(), mw.p1ForwardCards, how + ", the second time");
		}
	}

	@Test
	void anAnswerToSummonsOrToAbilitiesAnswersOnlyThose() {
		for (String how : WAYS_TO_CHOOSE)
			for (String to : List.of("Summon", "ability")) {
				CardData chosen = dealt("Chosen", "Ice", "Forward", 4, 8000, null, null,
						"When Chosen is chosen by your opponent's " + to + ", if your opponent doesn't pay 《9》, cancel its effect.");
				MainWindow mw = p2MainPhaseAgainst(chosen);
				p2BreaksOne(mw, how, "Fire", 1);
				boolean answers = how.equals("Summon") == to.equals("Summon");
				assertEquals(answers ? List.of(chosen) : List.of(), mw.p1ForwardCards, how + " against an answer to a " + to);
			}
	}

	@Test
	void whatCannotBeChosenAsksWhoIsChoosing() {
		record Row(String text, String element, int cost, boolean safeFromSummon, boolean safeFromAbility) {}
		String sameElement = "Chosen cannot be chosen by your opponent's Summons or abilities that share its Element.";
		for (Row row : List.of(
				new Row("Chosen cannot be chosen by your opponent's Summons.", "Fire", 1, true, false),
				new Row("Chosen cannot be chosen by your opponent's abilities.", "Fire", 1, false, true),
				new Row(sameElement, "Ice", 1, true, true), new Row(sameElement, "Fire", 1, false, false)))
			for (String how : WAYS_TO_CHOOSE) {
				CardData chosen = dealt("Chosen", "Ice", "Forward", 4, 8000, null, null, row.text()), other = makeForward("Other", "Ice", 1, 1000);
				MainWindow mw = p2MainPhaseAgainst(chosen, other);
				p2BreaksOne(mw, how, row.element(), row.cost());
				boolean safe = how.equals("Summon") ? row.safeFromSummon() : row.safeFromAbility();
				assertEquals(List.of(safe ? chosen : other), mw.p1ForwardCards, row + " " + how);
			}
	}

	@Test
	void adelIsSafeFromTheAbilitiesOfCheapCharactersOnly() {
		for (int cost : new int[] {4, 5})
			for (String how : WAYS_TO_CHOOSE) {
				CardData adel = makeForward("Adel (VIII)", "Ice", 4, 8000), other = makeForward("Other", "Ice", 1, 1000);
				MainWindow mw = p2MainPhaseAgainst(adel, other);
				mw.buildGameContext(true).shieldSelfCannotBeChosenByCheapCharacterAbilitiesPermanently(adel, 4);
				p2BreaksOne(mw, how, "Fire", cost);
				assertEquals(List.of(cost == 4 && !how.equals("Summon") ? adel : other), mw.p1ForwardCards, how + " of cost " + cost);
			}
	}

	@Test
	void aChoiceThatLeftTheFieldIsNotMadeAgain() {
		String text = "When Emet-Selch is chosen by your opponent's Summons or abilities, remove Emet-Selch from the game. "
				+ "If you do so, play Emet-Selch onto the field at the end of the turn.";
		for (String how : WAYS_TO_CHOOSE) {
			CardData emet = dealt("Emet-Selch", "Ice", "Forward", 4, 9000, "Ascian", "XIV", text), other = makeForward("Other", "Ice", 1, 1000);
			MainWindow mw = p2MainPhaseAgainst(emet, other);
			mw.aiAimedTarget = emet;   // left to itself, P2 would choose the other
			p2BreaksOne(mw, how, "Fire", 1);
			assertEquals(List.of(other), mw.p1ForwardCards, how);
			assertTrue(mw.gameState.getP1RemovedFromGame().contains(emet) || mw.gameState.getP1PermanentRfp().contains(emet), how);
		}
	}

	private static final String OWE_CANCELS = "When Owe is chosen by your opponent's Summon or ability, cancel its effect.";

	@Test
	void aRemotePlayersSummonIsAnsweredByTheCardItChose() {
		CardData owe = dealt("Owe", "Lightning", "Forward", 4, 8000, null, null, OWE_CANCELS);
		MainWindow mw = p2MainPhaseAgainst(owe);
		RemoteOpponent remote = seatAgainstRemote(mw);
		mw.gameState.getP2Hand().clear();
		CardData summon = makeSummon("Chooser", "Fire", 0, "Choose 1 Forward opponent controls. Break it.");
		p2Holds(mw, summon);
		// Packed from their seat, where this player is the opponent.
		remote.onActionReceived(RemoteOpponent.playCardAction(summon, 0, List.of(), List.of(), Map.of(),
				List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)), Map.of()));
		StackEntry entry = mw.gameState.getStack().stream().filter(e -> e.source() == summon).findFirst().orElse(null);
		assertTrue(entry == null || mw.cancelledStackEntries.contains(entry), "cancelled on this client as on theirs");
		resolveStack(mw);
		assertEquals(List.of(owe), mw.p1ForwardCards);
	}

	/** The other client answers whatever being chosen sets off, so it has to be running the cast by then. */
	@Test
	void aSummonsCastIsSentBeforeWhatItsChoiceSetsOff() {
		List<String> order = new ArrayList<>();
		MainWindow mw = new MainWindow() {
			@Override void sendToOpponent(GameAction action) { order.add(action.type() + " " + action.payload().optJSONArray("summonTargets").length()); }
			@Override boolean cancelsStackChoice() { order.add("answered"); return super.cancelsStackChoice(); }
			@Override List<Integer> decide(PlayerChoice choice) {
				return choice.kind() == ChoiceKind.CHOSEN_TARGETS
						? List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD).choiceCode()) : super.decide(choice);
			}
		};
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		CardData owe = dealt("Owe", "Lightning", "Forward", 4, 8000, null, null, OWE_CANCELS);
		placeP2Forward(mw, owe);
		CardData summon = makeSummon("Chooser", "Fire", 0, "Choose 1 Forward opponent controls. Break it.");
		mw.gameState.getIdentity().put(summon, true);
		mw.gameState.getP1Hand().clear();
		mw.gameState.getP1Hand().add(summon);
		mw.executePlay(summon, 0, List.of(), List.of(), Map.of(), Map.of());
		resolveStack(mw);
		assertEquals(List.of("PLAY_CARD 1", "answered"), order);
		assertEquals(List.of(owe), mw.p2ForwardCards);
	}

	private static final String LUNETH_5_024H = "Dull a total of 3 active Fire Forwards or Fire Backups: Choose 1 Forward. Deal it 2000 damage.";

	@Test
	void aForwardsOrBackupsDullCostTakesNoMonster() {
		CardData luneth = dealt("Luneth", "Fire", "Forward", 3, 7000, "Warrior of Light", "III", LUNETH_5_024H);
		MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Ice", 5, 9000));
		placeP2Forward(mw, luneth);
		placeBackup(mw, makePlainBackup("Fire Backup", "Fire", 1), false);
		placeBackup(mw, makePlainBackup("Ice Backup", "Ice", 1), false);
		CardData monster = placeP2Monster(mw, dealt("Bomb", "Fire", "Monster", 1, 0, null, null, ""));
		assertFalse(p2CanUse(mw, luneth, 0), "Luneth, a Fire Backup, and a Monster that is neither");
		placeP2Forward(mw, makeForward("Fire Forward", "Fire", 1, 1000));
		assertTrue(p2CanUse(mw, luneth, 0));
		assertTrue(p2Uses(mw, luneth, 0));
		assertEquals(List.of(CardState.DULL, CardState.DULL), mw.p2ForwardStates);
		assertEquals(List.of(CardState.DULL, CardState.ACTIVE), Arrays.asList(mw.p2BackupStates).subList(0, 2));
		assertEquals(CardState.ACTIVE, mw.p2MonsterStates.get(mw.p2MonsterCards.indexOf(monster)));
		assertEquals(List.of(2000), mw.p1ForwardDamage);
	}

	@Test
	void aMonsterThatIsAlsoAForwardPaysAForwardsOrBackupsDullCost() {
		CardData luneth = dealt("Luneth", "Fire", "Forward", 3, 7000, "Warrior of Light", "III", LUNETH_5_024H);
		MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Ice", 5, 9000));
		placeP2Forward(mw, luneth);
		placeBackup(mw, makePlainBackup("Fire Backup", "Fire", 1), false);
		CardData monster = placeP2Monster(mw, dealt("Bomb", "Fire", "Monster", 1, 0, null, null, ""));
		assertFalse(p2CanUse(mw, luneth, 0), "only a Monster");
		mw.p2MonsterTempForwardPower.put(monster, 3000);
		assertTrue(p2CanUse(mw, luneth, 0), "a Forward as well");
		assertTrue(p2Uses(mw, luneth, 0));
		assertEquals(List.of(CardState.DULL, CardState.DULL, CardState.DULL),
				List.of(mw.p2ForwardStates.get(0), mw.p2BackupStates[0], mw.p2MonsterStates.get(0)));
		assertEquals(List.of(2000), mw.p1ForwardDamage);
	}

	@Test
	void barnabasAnswersOnlyToLugae() {
		String text = "At the beginning of your Main Phase 1, if you don't control Card Name Lugae, dull Barnabas.[[br]] "
				+ "When Card Name Lugae enters your field, activate Barnabas.";
		for (String arrival : List.of("Lugae", "Other")) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, dealt("Barnabas", "Ice", "Forward", 1, 9000, "Mech", "IV", text));
			mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1(false);
			resolveStack(mw);
			assertEquals(CardState.DULL, mw.p2ForwardStates.get(0));
			p2Enters(mw, makeForward(arrival, "Ice", 1, 1000));
			assertEquals(arrival.equals("Lugae") ? CardState.ACTIVE : CardState.DULL, mw.p2ForwardStates.get(0), arrival);
		}
	}

	private static final String BOTANIST_5_076C = "When Botanist enters the field, choose 1 Character without 《Multicard》 you control. "
			+ "Select 1 Character with the same name in your Break Zone and add it to your hand.";

	@Test
	void botanistTakesBackACharacterOfTheChosenName() {
		MainWindow mw = p2MainPhase();
		mw.gameState.getP2Hand().clear();
		CardData twin = makeForward("Twin", "Earth", 1, 1000), summon = makeSummon("Twin", "Earth", 1, "Draw 1 card."),
				dear = makeForward("Dear", "Earth", 9, 9000);
		p2BreakZone(mw, dear, summon, twin);
		placeP2Forward(mw, makeForward("Strong", "Earth", 6, 9000));
		CardData match = makeForward("Twin", "Earth", 1, 1000);
		placeP2Forward(mw, match);
		p2Enters(mw, dealt("Botanist", "Earth", "Backup", 3, 0, "Standard Unit", "XIV", BOTANIST_5_076C));
		assertEquals(List.of(twin), mw.gameState.getP2Hand(), "the CPU chooses the one with a match, and it is a Character that comes back");
		assertTrue(mw.p2ForwardCards.contains(match), "the chosen card stays");

		MainWindow none = p2MainPhase();                                           // nothing of that name
		none.gameState.getP2Hand().clear();
		p2BreakZone(none, dear);
		placeP2Forward(none, match);
		p2Enters(none, dealt("Botanist", "Earth", "Backup", 3, 0, "Standard Unit", "XIV", BOTANIST_5_076C));
		assertEquals(List.of(), none.gameState.getP2Hand());
	}

	@Test
	void theCpusHillGigasCancelsAnAbilityAlreadyOnTheStack() {
		MainWindow mw = p2MainPhase();
		CardData gigas = makeMonsterWithAutos("Hill Gigas", "Earth", HILL_GIGAS_5_090R), mine = makeForward("Mine", "Earth", 5, 8000);
		placeP2Monster(mw, gigas);
		placeP2Forward(mw, mine);
		CardData user = dealt("User", "Fire", "Forward", 1, 9000, null, null, "《0》: Choose 1 Forward. Break it.");
		placeP1Forward(mw, user);
		StackEntry used = new StackEntry(user, user.actionAbilities().get(0), null, true, 0, false,
				List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)), false, false, 0, 0);
		mw.gameState.pushStack(used);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForOpponentUsesActionAbility(used, user, true);
		resolveStack(mw);
		assertEquals(List.of(), mw.p1ForwardCards, "its user is broken");
		assertEquals(List.of(mine), mw.p2ForwardCards, "and it did nothing");
		assertTrue(mw.gameState.getP2BreakZone().contains(gigas));
	}

	/** Damages the P2 Forward {@code idx} by an ability, or by a Summon, of that side; what it took. */
	private static int dealtToP2(MainWindow mw, int idx, boolean bySummon, boolean byP1, int damage) {
		int before = mw.p2ForwardDamage.get(idx);
		CardData source = bySummon ? makeSummon("Source", "Fire", 1, "") : makeForward("Source", "Fire", 1, 1000);
		mw.currentResolutionIsSummon = bySummon;
		mw.currentSummonSource       = bySummon ? source : null;
		mw.currentSummonSourceIsP1   = byP1;
		mw.currentAbilitySource      = bySummon ? null : source;
		mw.currentAbilitySourceIsP1  = byP1;
		try {
			mw.buildGameContext(byP1).damageTarget(new ForwardTarget(false, idx, ForwardTarget.CardZone.FORWARD), damage);
		} finally {
			mw.currentResolutionIsSummon = false;
			mw.currentSummonSource = null;
			mw.currentAbilitySource = null;
		}
		return mw.p2ForwardDamage.get(idx) - before;
	}

	@Test
	void aShieldOverForwardsYouControlCoversThoseThatArriveLater() {
		for (boolean summonsOnly : new boolean[] {false, true}) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, makeForward("Here", "Wind", 5, 9000));
			abilityOf(mw, makeForward("White Mage", "Wind", 1, 3000), false, "During this turn, if a Forward you control is dealt damage by a Summon"
					+ (summonsOnly ? "" : " or an ability") + ", the damage becomes 0 instead.");
			placeP2Forward(mw, makeForward("Later", "Wind", 5, 9000));
			for (int i = 0; i < 2; i++) {
				assertEquals(0, dealtToP2(mw, i, true, true, 1000), "a Summon, " + i);
				assertEquals(summonsOnly ? 1000 : 0, dealtToP2(mw, i, false, true, 1000), "an ability, " + i);
			}
			CardData foe = makeForward("Foe", "Fire", 5, 2000);
			placeP1Forward(mw, foe);
			mw.resolveCombat(foe, true, 0, mw.p2ForwardCards.get(1), false, 1);
			assertEquals(summonsOnly ? 3000 : 2000, mw.p2ForwardDamage.get(1), "battle damage is dealt");
			mw.turnPhases().runEndPhase(false, () -> { });
			assertEquals(1000, dealtToP2(mw, 0, true, true, 1000), "over with the turn");
		}
	}

	@Test
	void aShieldNamingItsOwnCardCoversThatCardFromTheOpponentOnly() {
		String text = "《0》: During this turn, if Moogle Knight is dealt damage by your opponent's Summons or abilities, the damage becomes 0 instead.";
		CardData knight = dealt("Moogle Knight", "Water", "Forward", 3, 7000, "Standard Unit", "FFTA2", text),
				theirs = dealt("Moogle Knight", "Water", "Forward", 3, 7000, "Standard Unit", "FFTA2", text);
		MainWindow mw = p2MainPhaseAgainst(theirs);
		placeP2Forward(mw, knight);
		assertTrue(p2Uses(mw, knight, 0));
		assertEquals(0, dealtToP2(mw, 0, false, true, 1000));
		assertEquals(0, dealtToP2(mw, 0, true, true, 1000));
		assertEquals(1000, dealtToP2(mw, 0, false, false, 1000), "his own side's ability");
		abilityOf(mw, makeForward("Source", "Fire", 1, 1000), false, "Deal 2000 damage to all the Forwards opponent controls.");
		assertEquals(List.of(2000), mw.p1ForwardDamage, "the opponent's Moogle Knight has no shield");
	}

	private static final String DARK_KNIGHT_5_115C = "《Lightning》: Deal 1000 damage to all the Forwards opponent controls and 2000 damage to Dark Knight.";

	@Test
	void darkKnightHurtsHimselfToo() {
		CardData knight = dealt("Dark Knight", "Lightning", "Forward", 2, 4000, "Standard Unit", "III", DARK_KNIGHT_5_115C);
		MainWindow mw = p2MainPhaseAgainst(makeForward("One", "Fire", 5, 8000), makeForward("Two", "Fire", 5, 8000));
		placeP2Forward(mw, makeForward("Ally", "Fire", 5, 8000));
		placeP2Forward(mw, knight);
		abilityOf(mw, knight, false, knight.actionAbilities().get(0).effectText());
		assertEquals(List.of(1000, 1000), mw.p1ForwardDamage);
		assertEquals(List.of(0, 2000), mw.p2ForwardDamage);
		abilityOf(mw, knight, false, knight.actionAbilities().get(0).effectText());
		assertFalse(mw.p2ForwardCards.contains(knight));
		assertNull(ActionResolver.parse("Deal 1000 damage to all the Forwards opponent controls and something unread.", knight), "half of it is not the card's");
	}

	@Test
	void theCpuUsesDarkKnightOnlyForMoreThanItCosts() {
		record Row(int foeCost, int foePower, int damageOnHim, boolean uses) {}
		for (Row row : List.of(new Row(1, 1000, 0, true), new Row(5, 8000, 0, false),   // breaks it, or nothing
				new Row(1, 1000, 2000, false), new Row(3, 1000, 2000, true))) {          // at the price of himself
			CardData knight = dealt("Dark Knight", "Lightning", "Forward", 2, 4000, "Standard Unit", "III", DARK_KNIGHT_5_115C);
			MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", row.foeCost(), row.foePower()));
			mw.gameState.getP2Hand().clear();
			placeP2Forward(mw, knight);
			mw.p2ForwardDamage.set(0, row.damageOnHim());
			payers(mw, false, "Lightning");
			assertEquals(row.uses(), cpuUses(mw, knight), row.toString());
		}
	}

	@Test
	void vosslerReducesDamageToHisOwnAshe() {
		String text = "If Vossler receives damage, reduce the damage by 1000 instead.[[br]] "
				+ "If the Card Name Ashe you control receives damage, reduce the damage by 2000 instead.";
		MainWindow mw = p2MainPhaseAgainst(makeForward("Ashe", "Water", 1, 9000));
		placeP2Forward(mw, dealt("Vossler", "Water", "Forward", 5, 8000, "Captain", "XII", text));
		placeP2Forward(mw, makeForward("Ashe", "Water", 1, 9000));
		placeP2Forward(mw, makeForward("Other", "Water", 1, 9000));
		assertEquals(List.of(2000, 1000, 3000), IntStream.range(0, 3).mapToObj(i -> dealtToP2(mw, i, false, true, 3000)).toList());
		abilityOf(mw, makeForward("Source", "Fire", 1, 1000), false, "Deal 3000 damage to all the Forwards opponent controls.");
		assertEquals(List.of(3000), mw.p1ForwardDamage, "the opponent's Ashe");
	}

	@Test
	void lightningGoesHomeAtTheEndOfEitherPlayersTurn() {
		for (boolean ownTurn : new boolean[] {true, false}) {
			MainWindow mw = mainPhaseOf(!ownTurn);
			mw.gameState.getP2Hand().clear();
			CardData lightning = dealt("Lightning", "Lightning", "Forward", 2, 5000, "Commando", "XIII",
					"Haste[[br]] At the end of the turn, return Lightning to its owner's hand.");
			placeP2Forward(mw, lightning);
			assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE));
			assertEquals(1, lightning.autoAbilities().size());
			assertEquals(List.of(), lightning.fieldAbilities(), "read once, as an auto ability");
			mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(!ownTurn);
			resolveStack(mw);
			assertEquals(List.of(lightning), mw.gameState.getP2Hand(), "own turn: " + ownTurn);
		}
	}

	@Test
	void aJobSweepWithNoTypeReachesMonstersToo() {
		MainWindow mw = p2MainPhase();
		CardData moogle = placeP2Monster(mw, dealt("Moogle", "Ice", "Monster", 1, 0, "Moogle", null, "")),
				other = placeP2Monster(mw, dealt("Other", "Ice", "Monster", 1, 0, null, null, ""));
		mw.p2MonsterStates.set(0, CardState.DULL);
		mw.p2MonsterStates.set(1, CardState.DULL);
		CardData serah = dealt("Serah", "Ice", "Forward", 5, 7000, "Commando", "XIII", "When Serah attacks, activate all the Job Moogle you control.");
		placeP2Forward(mw, serah);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(serah, false);
		resolveStack(mw);
		assertEquals(List.of(moogle, other), mw.p2MonsterCards);
		assertEquals(List.of(CardState.ACTIVE, CardState.DULL), mw.p2MonsterStates);
	}

	@Test
	void schrodingerTakesBackNoSummon() {
		String text = "When Schrodinger enters the field, reveal the top card of your deck. If it is a Forward, draw 1 card. If it is a Backup, "
				+ "select 1 Character in your Break Zone and add it to your hand. If it is a Monster, your opponent selects 1 Forward he/she controls "
				+ "and return it to its owner's hand. If it is a Summon, draw 2 cards.";
		for (boolean character : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			mw.gameState.getP2Hand().clear();
			p2Deck(mw, 5, "Fire", 1);
			CardData top = makePlainBackup("Top", "Water", 1), taken = makeForward("Taken", "Water", 1, 1000);
			mw.gameState.getIdentity().put(top, false);
			mw.gameState.getP2MainDeck().addFirst(top);
			p2BreakZone(mw, makeSummon("Dear", "Water", 9, "Draw 1 card."));
			if (character) p2BreakZone(mw, taken);
			placeP2Monster(mw, dealt("Schrodinger", "Water", "Monster", 2, 0, "Potcat", "XIII", text));
			resolveStack(mw);
			assertEquals(character ? List.of(taken) : List.of(), mw.gameState.getP2Hand());
		}
	}

	/** Resolves {@code text} for P2 on the card already chosen. */
	private static void p2ResolvesOn(MainWindow mw, ForwardTarget chosen, String text) {
		GameContext ctx = mw.buildGameContext(false);
		ctx.preloadTargets(List.of(chosen));
		ActionResolver.parse(text, null).accept(ctx);
	}

	@Test
	void aMonsterActingAsAForwardIsBarredLikeOne() {
		for (boolean isP1 : new boolean[] {true, false})
			for (String limit : List.of("cannot block", "cannot be blocked", "cannot attack", "cannot attack or block")) {
				MainWindow mw = p2MainPhase();
				CardData monster = dealt("Behemoth", "Fire", "Monster", 3, 0, null, null, "");
				if (isP1) placeP1MonsterForward(mw, monster, 5000);
				else { placeP2Monster(mw, monster); mw.p2MonsterTempForwardPower.put(monster, 5000); }
				p2ResolvesOn(mw, new ForwardTarget(isP1, 0, ForwardTarget.CardZone.MONSTER), "Choose 1 Forward. It " + limit + " this turn.");
				String at = (isP1 ? "P1's " : "P2's ") + limit;
				assertEquals(limit.contains("attack"), (isP1 ? mw.p1CannotAttack : mw.p2CannotAttack).contains(monster), at);
				assertEquals(limit.endsWith("block"), (isP1 ? mw.p1CannotBlock : mw.p2CannotBlock).contains(monster), at);
				assertEquals(limit.endsWith("blocked"), (isP1 ? mw.p1CannotBeBlocked : mw.p2CannotBeBlocked).contains(monster), at);
			}
	}

	@Test
	void aMonsterActingAsAForwardIsHardToBlockByCost() {
		for (String rest : List.of("can only be blocked by a Forward of cost equal or inferior to its own", "cannot be blocked by a Forward of cost 4 or more")) {
			MainWindow mw = p2MainPhase();
			CardData monster = placeP2Monster(mw, dealt("Behemoth", "Fire", "Monster", 3, 0, null, null, ""));
			mw.p2MonsterTempForwardPower.put(monster, 5000);
			p2ResolvesOn(mw, new ForwardTarget(false, 0, ForwardTarget.CardZone.MONSTER), "Choose 1 Forward. It " + rest + " this turn.");
			assertEquals(4, mw.p2CannotBeBlockedByCost.get(monster)[0], rest);
		}
	}

	/** The name of the one card the CPU chooses for {@code text}, as it goes on the Stack. */
	private static String cpuChooses(MainWindow mw, String text) {
		List<ForwardTarget> chosen = ActionResolver.preSelectTargets(text, makeForward("Source", "Fire", 1, 1000), 0, mw.buildGameContext(false));
		assertEquals(1, chosen.size(), text);
		return mw.autoAbilityTriggers.fieldCardData(chosen.get(0)).name();
	}

	@Test
	void theCpuKeepsEvasionAndShieldsForItsOwn() {
		for (String rest : List.of("It cannot be blocked this turn.", "It cannot be blocked by a Forward of cost 3 or more this turn.",
				"It can only be blocked by a Forward of cost equal or inferior to its own this turn.",
				"During this turn, if it is dealt damage less than its power, the damage becomes 0 instead.")) {
			MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", 5, 9000));
			placeP2Forward(mw, makeForward("Own", "Fire", 2, 3000));
			assertEquals("Own", cpuChooses(mw, "Choose 1 Forward. " + rest), rest);
		}
	}

	@Test
	void theCpuBarsTheStrongestForwardThatCouldStillBlock() {
		String text = "Choose 1 Forward. It cannot block this turn.";
		MainWindow mw = p2MainPhaseAgainst(makeForward("Dull", "Fire", 5, 9000), makeForward("Strong", "Fire", 3, 7000), makeForward("Weak", "Fire", 2, 2000));
		mw.p1ForwardStates.set(0, CardState.DULL);
		placeP2Forward(mw, makeForward("Own", "Fire", 2, 3000));
		assertEquals("Strong", cpuChooses(mw, text));
		p2ResolvesOn(mw, new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD), text);
		assertEquals("Weak", cpuChooses(mw, text), "the next one takes another");
	}

	@Test
	void theCpuGivesHasteToTheForwardThatNeedsIt() {
		String text = "Choose 1 Forward you control. It gains Haste until the end of the turn.";
		for (boolean arrived : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			placeP2Attacker(mw, makeForward("Old", "Fire", 6, 9000));
			CardData small = makeForward("Small", "Fire", 2, 3000);
			placeP2Forward(mw, small);
			mw.p2ForwardPlayedOnTurn.set(1, arrived ? mw.gameState.getTurnNumber() : 0);
			assertEquals(arrived ? "Small" : "Old", cpuChooses(mw, text), "arrived this turn: " + arrived);
		}
	}

	@Test
	void theCpusCecilCountsThePointDarkDeals() {
		String dark = "Choose 1 Forward. Cecil deals you 1 point of damage. If the cost of the Forward is equal to or less than the damage you have received, break it.";
		for (int damage : new int[] {2, 3}) {
			MainWindow mw = p2MainPhaseAgainst(makeForward("Three", "Fire", 3, 9000), makeForward("Four", "Fire", 4, 9000));
			damaged(mw, false, damage);
			assertEquals(damage == 2 ? "Three" : "Four", cpuChooses(mw, dark), "at " + damage);
		}
	}

	// =========================================================================================
	// Freeze. (Rule 15.2.4.2.) It keeps a card from activating in its controller's next Active Phase
	// and does nothing else: while active, a frozen card attacks, blocks, pays CP and uses its
	// abilities. The CPU dulls a frozen Backup after the others, since it stays dull through that phase.
	// =========================================================================================

	@Test
	void aFrozenCardMissesOneActivePhaseAndThaws() {
		for (CardState state : List.of(CardState.DULL, CardState.ACTIVE)) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, makeForward("Forward", "Fire", 3, 7000));
			payers(mw, false, "Fire");
			placeP2Monster(mw, dealt("Monster", "Fire", "Monster", 1, 0, null, null, ""));
			mw.p2ForwardStates.set(0, state);
			mw.p2BackupStates[0] = state;
			mw.p2MonsterStates.set(0, state);
			mw.p2ForwardFrozen.set(0, true);
			mw.p2BackupFrozen[0] = true;
			mw.p2MonsterFrozen.set(0, true);
			for (CardState after : List.of(state, CardState.ACTIVE)) {
				mw.turnPhases().runP2ActivePhase();
				assertEquals(List.of(after, after, after), List.of(mw.p2ForwardStates.get(0), mw.p2BackupStates[0], mw.p2MonsterStates.get(0)));
				assertEquals(List.of(false, false, false), List.of(mw.p2ForwardFrozen.get(0), mw.p2BackupFrozen[0], mw.p2MonsterFrozen.get(0)));
			}
		}
	}

	@Test
	void aLoneFrozenAttackerKeepsTheAttackPhaseOpen() {
		for (CardState state : List.of(CardState.ACTIVE, CardState.DULL)) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForwardWithTraits("Frozen", "Fire", 9000, Set.of(CardData.Trait.HASTE)));
			mw.p1ForwardFrozen.set(0, true);
			mw.p1ForwardStates.set(0, state);
			assertEquals(state == CardState.ACTIVE, mw.hasAttackableForward(), state.toString());
		}
	}

	@Test
	void aFrozenMonsterOrBackupActingAsAForwardBlocksWhileActive() {
		for (boolean isP1 : new boolean[] {true, false}) for (boolean monster : new boolean[] {true, false})
			for (CardState state : List.of(CardState.ACTIVE, CardState.DULL)) {
				MainWindow mw = p2MainPhase();
				CardData blocker = dealt("Blocker", "Fire", monster ? "Monster" : "Backup", 2, 0, null, null, "");
				if (!monster) {
					placeBackup(mw, blocker, isP1);
					(isP1 ? mw.p1BackupTempForwardPower : mw.p2BackupTempForwardPower).put(blocker, 5000);
					(isP1 ? mw.p1BackupFrozen : mw.p2BackupFrozen)[0] = true;
					(isP1 ? mw.p1BackupStates : mw.p2BackupStates)[0] = state;
				} else {
					if (isP1) placeP1MonsterForward(mw, blocker, 5000);
					else { placeP2Monster(mw, blocker); mw.p2MonsterTempForwardPower.put(blocker, 5000); }
					(isP1 ? mw.p1MonsterFrozen : mw.p2MonsterFrozen).set(0, true);
					(isP1 ? mw.p1MonsterStates : mw.p2MonsterStates).set(0, state);
				}
				String row = blocker.type() + ", P1's: " + isP1 + ", " + state;
				boolean active = state == CardState.ACTIVE;
				if (!isP1) {
					assertEquals(active, monster ? mw.p2MonsterCanBlockAsForward(0) : mw.p2BackupCanBlockAsForward(0), row);
					continue;
				}
				assertEquals(active, mw.hasEligibleP1Blocker(), row);
				placeP2Attacker(mw, makeForward("Attacker", "Ice", 3, 7000));
				mw.pendingP2Attacker    = mw.p2ForwardCards.get(0);
				mw.pendingP2AttackerIdx = 0;
				assertEquals(active, monster ? mw.isMonsterBlockSelectable(0) : mw.isBackupBlockSelectable(0), row);
			}
	}

	@Test
	void aFrozenBackupUsesItsOwnDullAbility() {
		CardData mage = dealt("Mage", "Fire", "Backup", 2, 0, null, null, "《Dull》: Choose 1 Forward. Deal it 1000 damage.");
		for (CardState state : List.of(CardState.ACTIVE, CardState.DULL))
			assertEquals(state == CardState.ACTIVE, p2MainPhaseAgainst(makeForward("Foe", "Ice", 2, 5000))
					.canActivateAbility(mage.actionAbilities().get(0), true, state, 0, mage, false), state.toString());
	}

	/** P2's Main Phase 1 with {@code n} active Fire Backups, the first of them frozen, and an empty hand. */
	private static MainWindow p2WithAFrozenBackup(int n) {
		MainWindow mw = p2MainPhase();
		payers(mw, false, Collections.nCopies(n, "Fire").toArray(String[]::new));
		mw.p2BackupFrozen[0] = true;
		mw.gameState.getP2Hand().clear();
		return mw;
	}

	@Test
	void theCpuCastsWithAFrozenBackupOnceTheOthersAreDull() {
		for (int cost : new int[] {2, 3}) {
			MainWindow mw = p2WithAFrozenBackup(3);
			assertTrue(cpuCasts(mw, makeForward("Cast", "Fire", cost, 7000)), "cost " + cost);
			assertEquals(List.of(cost == 3 ? CardState.DULL : CardState.ACTIVE, CardState.DULL, CardState.DULL), p2Backups(mw, 3), "cost " + cost);
		}
	}

	@Test
	void theCpuPaysForAnAbilityWithAFrozenBackupOnceTheOthersAreDull() {
		for (String cost : List.of("《Fire》", "《1》", "《Fire》《Fire》", "《Fire》《1》")) {
			boolean both = cost.indexOf('《', 1) > 0;
			MainWindow mw = p2WithAFrozenBackup(2);
			mw.suppressAutoAbilityForNextCards = 1;
			placeP1Forward(mw, makeForward("Foe", "Ice", 5, 8000));
			mw.suppressAutoAbilityForNextCards = 0;
			CardData user = dealt("User", "Fire", "Forward", 3, 7000, null, null, cost + ": Choose 1 Forward. Deal it 8000 damage. You can only use this ability once per turn.");
			placeP2Forward(mw, user);
			assertTrue(cpuUses(mw, user), cost);
			assertEquals(List.of(both ? CardState.DULL : CardState.ACTIVE, CardState.DULL), p2Backups(mw, 2), cost);
			assertTrue(mw.p1ForwardCards.isEmpty(), cost);
		}
	}

	@Test
	void aCostAnEffectAsksOfTheCpuTakesAFrozenBackupLast() {
		for (Map<String, Integer> needs : List.of(Map.<String, Integer>of(), Map.of("Fire", 1)))
			for (int cp : new int[] {1, 2}) {
				MainWindow mw = p2WithAFrozenBackup(2);
				assertEquals(cp, mw.autoAbilityTriggers.aiPayCp(false, cp, needs));
				assertEquals(List.of(cp == 2 ? CardState.DULL : CardState.ACTIVE, CardState.DULL), p2Backups(mw, 2), cp + " CP, " + needs);
			}
	}

	@Test
	void aFrozenBackupCountsTowardABorrowedSummonsExtraCost() {
		CardData valefor = dealt("Valefor", "Wind", "Summon", 1, 0, null, "X", "If you cast Valefor, you may pay 《X》 as an extra cost.[[br]]Draw 1 card.");
		for (CardState state : List.of(CardState.ACTIVE, CardState.DULL)) {
			MainWindow mw = new MainWindow();
			mw.gameState.getP1Hand().clear();
			payers(mw, true, "Wind", "Wind");
			mw.p1BackupFrozen[0] = true;
			mw.p1BackupStates[0] = state;
			mw.bzPlayableP1.put(valefor, PlayableEntry.bzThisTurn(0));
			assertEquals(state == CardState.ACTIVE, mw.canPayBorrowedExtraCost(valefor, 1), state.toString());
		}
	}

	@Test
	void theCpuExpectsABlockFromAnActiveFrozenForward() {
		for (CardState state : List.of(CardState.ACTIVE, CardState.DULL)) {
			MainWindow mw = new MainWindow();
			CardData firion = seatFirionReadyToAttack(mw);
			placeP1Forward(mw, makeForward("Blocker", "Ice", 3, 7000));
			mw.p1ForwardFrozen.set(0, true);
			mw.p1ForwardStates.set(0, state);
			assertEquals(state == CardState.DULL,
					new ComputerPlayer(mw).p2ShouldHoldSelfBoost(firionAbility(firion, "First Strike"), firion), state.toString());
		}
	}

	@Test
	void theCpuDullsAnActiveForwardThatIsFrozen() {
		for (String effect : List.of("Dull it.", "Dull it and Freeze it."))
			for (CardState state : List.of(CardState.ACTIVE, CardState.DULL)) {
				CardData shiva = dealt("Shiva", "Ice", "Summon", 1, 0, null, null, "If you cast Shiva, you may remove 2 Ice cards in your Break Zone from "
						+ "the game as an extra cost.[[br]]Choose 1 Forward opponent controls. " + effect + " If you paid the extra cost, also draw 1 card.");
				MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", 5, 9000));
				mw.p1ForwardFrozen.set(0, true);
				mw.p1ForwardStates.set(0, state);
				payers(mw, false, "Ice");
				mw.gameState.getP2Hand().clear();
				assertEquals(state == CardState.ACTIVE, cpuCasts(mw, shiva), effect + " " + state);
				resolveStack(mw);
				assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
			}
	}

	@Test
	void theCpuActivatesAFrozenForwardToBlockWithIt() {
		MainWindow mw = firionSetUp(CardState.DULL, 4000, 5000, List.of(makeForward("Water Fodder", "Water", 1, 1000)));
		mw.p2ForwardFrozen.set(0, true);
		assertNotNull(new ComputerPlayer(mw).chooseBlocker(5000, new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)));
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0));
	}

	// =========================================================================================
	// Opus 4 sweep. (Board behaviour.) "When [X] deals damage to a Forward" is said of its abilities'
	// damage and of its half of a fight as much as of battle's (4-039R Rogue, 27-125S Luso, 27-007H
	// Gulool Ja Ja, 20-014R Tifa); a break waiting for the next Main Phase 1 (4-007H Cyan); the other
	// half of a reveal (4-109H Hildibrand); and two triggers worded as no other printing words them
	// (4-089R Barret, 4-111H Behemoth).
	// =========================================================================================

	private static final String BREAKS_IT = "When Striker deals damage to a Forward, break it.";

	private static ForwardTarget p2Fwd(int idx) { return new ForwardTarget(false, idx, ForwardTarget.CardZone.FORWARD); }

	/** {@code source}'s ability deals {@code amount} to {@code to}, and what that sets off resolves. */
	private static void abilityDamages(MainWindow mw, CardData source, boolean sourceIsP1, ForwardTarget to, int amount) {
		asAbilityOf(mw, source, sourceIsP1, () -> mw.buildGameContext(sourceIsP1).damageTarget(to, amount));
		resolveStack(mw);
	}

	/** P2's Summon has P2's first Forward and P1's first Forward each deal the other its power. */
	private static void p2HasThemFight(MainWindow mw) {
		CardData summon = makeSummon("Hecatoncheir", "Earth", 2,
				"Choose 1 Forward you control and 1 Forward opponent controls. Each Forward deals damage equal to its power to the other.");
		mw.gameState.getIdentity().put(summon, false);
		mw.gameState.pushStack(new StackEntry(summon, null, null, false, 0, false, List.of(p2Fwd(0), p1Fwd(0)), false, false, 0, 0));
		resolveStack(mw);
	}

	@Test
	void aForwardsAbilityDamageBreaksWhatItBreaksInBattle() {
		for (String text : List.of(BREAKS_IT, "")) {
			CardData foe = makeForward("Foe", "Fire", 5, 20000);
			MainWindow mw = p2MainPhaseAgainst(foe);
			abilityDamages(mw, striker(mw, "Earth", 5000, text), false, p1Fwd(0), 1000);
			assertEquals(text.isEmpty() ? List.of(foe) : List.of(), mw.p1ForwardCards, text);
		}
	}

	@Test
	void rogueDullsAndFreezesWhatHisAbilityDamages() {
		MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", 5, 20000));
		abilityDamages(mw, striker(mw, "Ice", 5000, "When Striker deals damage to a Forward, dull it and Freeze it."), false, p1Fwd(0), 1000);
		assertEquals(List.of(CardState.DULL), mw.p1ForwardStates);
		assertEquals(List.of(true), mw.p1ForwardFrozen);
	}

	@Test
	void breakingWhatItDamagesInBattleIsSaidOfBattleOnly() {
		CardData foe = makeForward("Foe", "Fire", 5, 20000);
		MainWindow mw = p2MainPhaseAgainst(foe);
		CardData striker = striker(mw, "Earth", 5000, "");
		p2ResolvesOn(mw, p2Fwd(0), "Choose 1 Forward. It gains \"When this Forward deals battle damage to a Forward, break that Forward.\" until the end of the turn.");
		abilityDamages(mw, striker, false, p1Fwd(0), 1000);
		assertEquals(List.of(foe), mw.p1ForwardCards);
	}

	@Test
	void aMonsterBreaksWhatItDamagesOnlyWhileItIsAForward() {
		String text = "Discard 1 card: Until the end of the turn, Tonberry also becomes a Forward with 2000 power and "
				+ "\"When Tonberry deals damage to a Forward, break it.\"";
		CardData foe = makeForward("Foe", "Fire", 5, 20000);
		MainWindow mw = p2MainPhaseAgainst(foe);
		CardData tonberry = placeP2Monster(mw, dealt("Tonberry", "Water", "Monster", 2, 2000, "Tonberry", "IX", text));
		abilityDamages(mw, tonberry, false, p1Fwd(0), 1000);
		assertEquals(List.of(foe), mw.p1ForwardCards);
		p2Holds(mw, makeForward("Discard", "Fire", 1, 1000));
		p2Uses(mw, tonberry, 0);
		abilityDamages(mw, tonberry, false, p1Fwd(0), 1000);
		assertEquals(List.of(), mw.p1ForwardCards);
	}

	@Test
	void aMonsterActingAsAForwardIsBrokenByWhatBreaksForwards() {
		for (boolean acting : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			CardData monster = dealt("Foe", "Fire", "Monster", 3, 0, null, null, "");
			placeP1MonsterForward(mw, monster, 9000);
			if (!acting) mw.p1MonsterTempForwardPower.clear();
			abilityDamages(mw, striker(mw, "Earth", 5000, BREAKS_IT), false, new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER), 1000);
			assertEquals(acting ? List.of() : List.of(monster), mw.p1MonsterCards, "acting " + acting);
		}
	}

	private static final String ECHOES = "When Striker deals damage to a Forward, choose 1 Forward opponent controls other than that Forward. "
			+ "Deal it the same amount of damage. This effect will trigger only once per turn.";

	@Test
	void guloolJaJasAbilityDamagePassesOnToAnother() {
		MainWindow mw = p2MainPhaseAgainst(makeForward("One", "Fire", 5, 20000), makeForward("Two", "Fire", 5, 20000));
		CardData gulool = striker(mw, "Fire", 8000, ECHOES);
		abilityDamages(mw, gulool, false, p1Fwd(0), 7000);
		assertEquals(List.of(7000, 7000), mw.p1ForwardDamage);
		abilityDamages(mw, gulool, false, p1Fwd(0), 1000);
		assertEquals(List.of(8000, 7000), mw.p1ForwardDamage, "once per turn");
	}

	@Test
	void theDamagePassesOnWhenItBrokeTheForwardItWasDealtTo() {
		CardData left = makeForward("Two", "Fire", 5, 20000);
		MainWindow mw = p2MainPhaseAgainst(makeForward("One", "Fire", 5, 5000), left);
		abilityDamages(mw, striker(mw, "Fire", 8000, ECHOES), false, p1Fwd(0), 7000);
		assertEquals(List.of(left), mw.p1ForwardCards, "by an ability");
		assertEquals(List.of(7000), mw.p1ForwardDamage, "by an ability");

		CardData stays = makeForward("Two", "Fire", 5, 20000);
		mw = p2MainPhaseAgainst(makeForward("One", "Fire", 5, 5000), stays);
		CardData gulool = striker(mw, "Fire", 8000, ECHOES);
		mw.resolveCombat(gulool, false, 0, mw.p1ForwardCards.get(0), true, 0);
		resolveStack(mw);
		assertEquals(List.of(stays), mw.p1ForwardCards, "in battle");
		assertEquals(List.of(8000), mw.p1ForwardDamage, "in battle");
	}

	@Test
	void tifaWatchesTheAbilityDamageOfHerOwnSide() {
		String tifa = "When a Category VII Character you control deals damage to a Forward opponent controls, choose 1 Forward. "
				+ "It gains \"This Forward cannot block.\" until the end of the turn.";
		record Row(String category, String type, boolean toOwn, boolean watched) {}
		for (Row row : List.of(new Row("VII", "Forward", false, true), new Row("VII", "Backup", false, true),
				new Row("VI", "Forward", false, false), new Row("VII", "Forward", true, false))) {
			MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", 5, 20000));
			placeP2Forward(mw, dealt("Tifa", "Fire", "Forward", 2, 50000, null, "VII", tifa));
			CardData dealer = dealt("Dealer", "Fire", row.type(), 2, 5000, null, row.category(), "");
			if (dealer.isBackup()) placeBackup(mw, dealer, false);
			else placeP2Forward(mw, dealer);
			abilityDamages(mw, dealer, false, row.toOwn() ? p2Fwd(0) : p1Fwd(0), 1000);
			assertEquals(row.watched(), !mw.p1CannotBlock.isEmpty() || !mw.p2CannotBlock.isEmpty(), row.toString());
		}
	}

	@Test
	void eachForwardOfAFightDealsItsOwnDamage() {
		for (boolean p2Breaks : new boolean[] {true, false}) {
			CardData foe = dealt("Foe", "Fire", "Forward", 5, 20000, null, null, p2Breaks ? "" : "Foe cannot be broken.[[br]]When Foe deals damage to a Forward, break it.");
			MainWindow mw = p2MainPhaseAgainst(foe);
			striker(mw, "Earth", p2Breaks ? 3000 : 50000, p2Breaks ? BREAKS_IT : "");
			p2HasThemFight(mw);
			assertEquals(p2Breaks ? List.of() : List.of(foe), mw.p1ForwardCards);
			assertEquals(List.of(), mw.p2ForwardCards);
		}
	}

	@Test
	void theFightersBoostsRaiseAFightAndTheSummonsDoNot() {
		for (Map.Entry<String, Integer> row : Map.of(
				"If your Fire Summon or a Fire Character you control deals damage to a Forward, the damage increases by 2000 instead.", 7000,
				"If a Fire Forward you control deals damage to a Forward, the damage increases by 1000 instead.", 6000,
				"If a Forward is dealt damage by your Summon, the damage increases by 2000 instead.", 5000,
				"If your Summon or an ability of a Character you control deals damage to a Forward, the damage increases by 1000 instead.", 5000).entrySet()) {
			MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Ice", 5, 20000));
			striker(mw, "Fire", 5000, "");
			placeBackup(mw, dealt("Booster", "Fire", "Backup", 1, 0, null, null, row.getKey()), false);
			p2HasThemFight(mw);
			assertEquals(List.of(row.getValue()), mw.p1ForwardDamage, row.getKey());
		}
	}

	@Test
	void rydiasChosenSummonDealsMoreOnlyWithItsOwnDamage() {
		for (boolean itsOwn : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Ice", 5, 20000));
			striker(mw, "Fire", 5000, "");
			CardData summon = makeSummon("Chosen", "Earth", 2, itsOwn ? "Choose 1 Forward opponent controls. Deal it 5000 damage."
					: "Choose 1 Forward you control and 1 Forward opponent controls. Each Forward deals damage equal to its power to the other.");
			mw.gameState.getIdentity().put(summon, false);
			mw.summonDmgToForwardBoostThisTurn.put(summon, 1000);
			mw.gameState.pushStack(new StackEntry(summon, null, null, false, 0, false,
					itsOwn ? List.of(p1Fwd(0)) : List.of(p2Fwd(0), p1Fwd(0)), false, false, 0, 0));
			resolveStack(mw);
			assertEquals(List.of(itsOwn ? 6000 : 5000), mw.p1ForwardDamage, "its own damage: " + itsOwn);
		}
	}

	@Test
	void damageReducedForBeingACharactersIsReducedInAFight() {
		MainWindow mw = p2MainPhaseAgainst(dealt("Foe", "Ice", "Forward", 5, 20000, null, null, "If Foe is dealt damage by a Character, reduce the damage by 2000 instead."));
		striker(mw, "Fire", 5000, "");
		p2HasThemFight(mw);
		assertEquals(List.of(3000), mw.p1ForwardDamage);
	}

	@Test
	void theArrivingForwardDealsTheDamageNoctisHasItDeal() {
		MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", 5, 20000));
		placeP2Forward(mw, dealt("Noctis", "Earth", "Forward", 4, 7000, "Prince", "XV", "When a Wind or Earth Forward other than Noctis enters your field, "
				+ "choose 1 Forward opponent controls. The Forward that entered the field deals damage equal to its power to the chosen Forward."));
		striker(mw, "Earth", 3000, BREAKS_IT);
		resolveStack(mw);
		assertEquals(List.of(), mw.p1ForwardCards);
	}

	@Test
	void aStrippedRamuhBreaksNothingForHisSummons() {
		for (boolean stripped : new boolean[] {true, false}) {
			CardData foe = makeForward("Foe", "Fire", 5, 20000);
			MainWindow mw = p2MainPhaseAgainst(foe);
			CardData ramuh = dealt("Ramuh", "Lightning", "Forward", 5, 9000, null, null, "When Ramuh or your Lightning Summon deals damage to a Forward, break it.");
			placeP2Forward(mw, ramuh);
			if (stripped) mw.lostAbilitiesCards.add(ramuh);
			CardData bolt = makeSummon("Bolt", "Lightning", 1, "Choose 1 Forward. Deal it 1000 damage.");
			mw.gameState.getIdentity().put(bolt, false);
			mw.gameState.pushStack(new StackEntry(bolt, null, null, false, 0, false, List.of(p1Fwd(0)), false, false, 0, 0));
			resolveStack(mw);
			assertEquals(stripped ? List.of(foe) : List.of(), mw.p1ForwardCards, "stripped " + stripped);
		}
	}

	@Test
	void theCpuAimsABreakersDamageAtTheDearestForward() {
		for (String text : List.of(BREAKS_IT + "[[br]]", ""))
			for (int go = 0; go < 4; go++) {   // a pick made at random is right half the time
				CardData weak = makeForward("Weak", "Fire", 1, 3000), big = makeForward("Big", "Fire", 6, 20000);
				MainWindow mw = p2MainPhaseAgainst(weak, big);
				CardData striker = striker(mw, "Earth", 5000, text + "《0》: Choose 1 Forward opponent controls. Deal it 3000 damage.");
				assertTrue(p2Uses(mw, striker, 0));
				assertEquals(List.of(text.isEmpty() ? big : weak), mw.p1ForwardCards, text);
			}
	}

	private static final String CYAN_4_007H =
			"《0》: Choose 1 Forward. At the beginning of your next Main Phase 1, if Cyan is on your field, break it.";

	@Test
	void cyansBreakWaitsForHisPlayersNextMainPhase() {
		CardData foe = makeForward("Foe", "Fire", 5, 20000);
		MainWindow mw = p2MainPhaseAgainst(foe);
		CardData cyan = dealt("Cyan", "Fire", "Forward", 3, 90000, "Samurai", "VI", CYAN_4_007H);
		placeP2Forward(mw, cyan);
		p2Uses(mw, cyan, 0);
		assertEquals(List.of(foe), mw.p1ForwardCards, "at once");
		mw.firePendingMainPhase1(true);
		assertEquals(List.of(foe), mw.p1ForwardCards, "the opponent's Main Phase");
		mw.firePendingMainPhase1(false);
		assertEquals(List.of(), mw.p1ForwardCards);
	}

	@Test
	void cyansBreakNeedsHimAndTheForwardItChose() {
		for (String gone : List.of("Cyan", "the Forward")) {
			CardData foe = makeForward("Foe", "Fire", 5, 20000);
			MainWindow mw = p2MainPhaseAgainst(foe);
			CardData cyan = dealt("Cyan", "Fire", "Forward", 3, 90000, "Samurai", "VI", CYAN_4_007H);
			placeP2Forward(mw, cyan);
			p2Uses(mw, cyan, 0);
			if (gone.equals("Cyan")) mw.breakP2Forward(0);
			else {
				p2ResolvesOn(mw, p1Fwd(0), "Choose 1 Forward. Return it to its owner's hand.");
				mw.gameState.getP1Hand().remove(foe);
				placeP1Forward(mw, foe);
			}
			mw.firePendingMainPhase1(false);
			assertEquals(List.of(foe), mw.p1ForwardCards, gone);
		}
	}

	@Test
	void theCpuTakesTheDearestForwardWithABreakThatComesLater() {
		for (String when : List.of("At the beginning of your next Main Phase 1, if Cyan is on your field, break it.",
				"At the beginning of the next Main Phase 1, put it into the Break Zone.", "At the end of your opponent's turn, break it."))
			for (int go = 0; go < 4; go++) {   // a pick made at random is right half the time
				MainWindow mw = p2MainPhaseAgainst(makeForward("Small", "Fire", 1, 9000), makeForward("Big", "Fire", 6, 3000));
				assertEquals("Big", cpuChooses(mw, "Choose 1 Forward. " + when), when);
			}
	}

	@Test
	void hildibrandPutsWhatIsNotAForwardIntoTheBreakZone() {
		for (String type : List.of("Forward", "Backup")) {
			MainWindow mw = p2MainPhase();
			CardData top = dealt("Top", "Fire", type, 1, type.equals("Forward") ? 1000 : 0, null, null, "");
			mw.gameState.getIdentity().put(top, false);
			mw.gameState.getP2MainDeck().addFirst(top);
			p2ResolvesText(mw, "Reveal the top card of your deck. If it is a Forward, play it onto the field dull. If not, put it into the Break Zone.");
			assertEquals(type.equals("Forward") ? List.of(top) : List.of(), mw.p2ForwardCards, type);
			assertEquals(type.equals("Forward") ? List.of() : List.of(top), mw.gameState.getP2BreakZone(), type);
			if (type.equals("Forward")) assertEquals(List.of(CardState.DULL), mw.p2ForwardStates);
		}
	}

	private static void p2ResolvesText(MainWindow mw, String text) {
		ActionResolver.parse(text, null).accept(mw.buildGameContext(false));
		resolveStack(mw);
	}

	@Test
	void barretAnswersTheOtherOperativesOfHisSide() {
		for (String broken : List.of("Forward", "Backup", "Barret", "opponent's", "other Job")) {
			MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", 5, 20000), dealt("Theirs", "Earth", "Forward", 1, 9000, "AVALANCHE Operative", "VII", ""));
			placeP2Forward(mw, dealt("Barret", "Earth", "Forward", 4, 8000, "AVALANCHE Operative", "VII", "When a Job AVALANCHE Operative you control other "
					+ "than Barret is put from the field into the Break Zone, deal 2000 damage to all the Forwards opponent controls."));
			placeP2Forward(mw, dealt("Biggs", "Earth", "Forward", 1, 1000, broken.equals("other Job") ? "Soldier" : "AVALANCHE Operative", "VII", ""));
			placeBackup(mw, dealt("Wedge", "Earth", "Backup", 1, 0, "AVALANCHE Operative", "VII", ""), false);
			switch (broken) {
				case "Backup"     -> mw.breakP2BackupSlot(0);
				case "Barret"     -> mw.breakP2Forward(0);
				case "opponent's" -> mw.breakP1Forward(1);
				default           -> mw.breakP2Forward(1);
			}
			resolveStack(mw);
			assertEquals(broken.equals("Forward") || broken.equals("Backup") ? 2000 : 0, mw.p1ForwardDamage.get(0), broken);
		}
	}

	@Test
	void behemothDealsBackHalfOfWhatAForwardDealtIt() {
		String text = "《0》: Until the end of the turn, Behemoth also becomes a Forward with 8000 power and \"When Behemoth receives damage from a "
				+ "Forward, deal that Forward damage equal to half of the received damage (round up to the nearest 1000).\"";
		for (int amount : new int[] {4000, 5000, 9000})
			for (boolean fromForward : new boolean[] {true, false}) {
				CardData foe = makeForward("Foe", "Fire", 5, 20000);
				MainWindow mw = p2MainPhaseAgainst(foe);
				CardData behemoth = placeP2Monster(mw, dealt("Behemoth", "Lightning", "Monster", 3, 0, "Behemoth", null, text));
				p2Uses(mw, behemoth, 0);
				abilityDamages(mw, fromForward ? foe : makePlainBackup("Backup", "Fire", 1), true, new ForwardTarget(false, 0, ForwardTarget.CardZone.MONSTER), amount);
				int half = amount == 4000 ? 2000 : amount == 5000 ? 3000 : 5000;
				assertEquals(List.of(fromForward ? half : 0), mw.p1ForwardDamage, amount + ", from a Forward " + fromForward);
				assertEquals(amount > 8000 ? List.of() : List.of(behemoth), mw.p2MonsterCards);
			}
	}

	// =========================================================================================
	// Opus 3 sweep. (Board behaviour.) Unions written "1 X or 1 Card Name Y" (3-010R Gekkou, 3-059H
	// King Tycoon), a card found that may go to the hand or the field (3-012L Zack), Forwards that
	// cannot block when the CPU looks for a blocker (3-111H Jack), a second Card Name wherever a name is
	// asked for (PR-196 Balthier & Fran), the Jobs of the Forwards beside a card (3-065L Bartz), and
	// single wordings: 3-025C Emina, 3-035R Shelke, 3-051R Eight, 3-084C WRO Member, 3-101R Enuo,
	// 3-118H Lightning, 3-133C Quina, 3-138H Ceodore, 3-154S Zidane, 30-041R Fat Chocobo.
	// =========================================================================================

	/** P2's deck is {@code cards}, the first on top. */
	private static void p2DeckHolds(MainWindow mw, CardData... cards) {
		mw.gameState.getP2MainDeck().clear();
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().addLast(c);
		}
	}

	/** A Forward of cost 1 that is also called {@code second}. */
	private static CardData alsoNamed(String second) {
		return dealt("Two Names", "Wind", "Forward", 1, 1000, null, null, "Two Names is also Card Name " + second + " in all situations.");
	}

	/** Whether P1's Summon, and P1's Backup's ability, are kept from choosing P2's {@code c}. */
	private static List<Boolean> shieldedFrom(MainWindow mw, CardData c) {
		CardData backup = makePlainBackup("Theirs", "Fire", 1);
		return List.of(mw.isProtectedFromChoice(c, false, true, true, backup), mw.isProtectedFromChoice(c, false, true, false, backup));
	}

	@Test
	void aSearchForOneNameOrOneOtherFindsEither() {
		for (String name : List.of("Faris", "Lenna", "Galuf")) {
			MainWindow mw = p2MainPhase();
			p2DeckHolds(mw, plain("Top"), plain(name), plain("Bottom"));
			p2Enters(mw, dealt("King Tycoon", "Wind", "Backup", 3, 0, null, null,
					"When King Tycoon enters the field, you may search for 1 Card Name Faris or 1 Card Name Lenna and add it to your hand."));
			assertEquals(name.equals("Galuf") ? List.of() : List.of(name), names(mw.gameState.getP2Hand()));
		}
	}

	@Test
	void gekkouPlaysAJobOrAName() {
		for (CardData held : List.of(withJob("Edge", "Ninja"), plain("Ninja"), plain("Edge"))) {
			MainWindow mw = p2MainPhase();
			p2Holds(mw, held);
			p2Enters(mw, dealt("Gekkou", "Fire", "Forward", 5, 7000, "Ninja", "IV", "When Gekkou enters the field, you may play 1 Job Ninja "
					+ "or 1 Card Name Ninja of cost 4 or less from your hand onto the field."));
			boolean ninja = held.name().equals("Ninja") || held.hasJob("Ninja");
			assertEquals(ninja ? List.of() : List.of(held), mw.gameState.getP2Hand(), held.name() + " " + held.job());
			assertEquals(ninja, mw.p2ForwardCards.contains(held));
		}
	}

	@Test
	void byronPlaysEitherOfTheNamesHeLists() {
		for (String name : List.of("Clive", "Joshua", "Jill")) {
			MainWindow mw = p2MainPhase();
			p2Holds(mw, plain(name));
			p2Resolves(mw, "Play 1 Card Name Clive or Card Name Joshua of cost 3 or less from your hand onto the field.");
			assertEquals(name.equals("Jill") ? List.of() : List.of(name), names(mw.p2ForwardCards));
		}
	}

	private static final String ZACK = "When Zack is put from the field into the Break Zone, you may search for 1 Card Name Cloud of cost 4 or less, "
			+ "and add it to your hand or play it onto the field dull.";

	@Test
	void zacksCloudIsPlayedDull() {
		MainWindow mw = p2MainPhase();
		CardData zack = dealt("Zack", "Fire", "Forward", 5, 8000, "SOLDIER", "VII", ZACK), cloud = makeForward("Cloud", "Ice", 4, 8000);
		placeP2Forward(mw, zack);
		p2DeckHolds(mw, makeForward("Cloud", "Ice", 5, 9000), cloud);
		mw.breakP2Forward(0);
		resolveStack(mw);
		assertEquals(List.of(cloud), mw.p2ForwardCards);
		assertEquals(List.of(CardState.DULL), mw.p2ForwardStates);
		assertEquals(List.of(zack), mw.gameState.getP2BreakZone(), "Zack stays where he is");
	}

	@Test
	void zacksCloudGoesToTheHandWhereItCannotStandBesideAnother() {
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, dealt("Zack", "Fire", "Forward", 5, 8000, "SOLDIER", "VII", ZACK));
		CardData standing = makeForward("Cloud", "Ice", 4, 8000), found = makeForward("Cloud", "Ice", 4, 8000);
		placeP2Forward(mw, standing);
		p2DeckHolds(mw, found);
		mw.breakP2Forward(0);
		resolveStack(mw);
		assertEquals(List.of(standing), mw.p2ForwardCards);
		assertEquals(List.of(found), mw.gameState.getP2Hand());
	}

	@Test
	void eminasReductionLeavesACostOfOne() {
		MainWindow mw = p2MainPhase();
		placeBackup(mw, dealt("Emina", "Ice", "Backup", 2, 0, null, "TYPE-0", "The cost required to play Card Name Kazusa or Card Name Kurasame "
				+ "onto the field is reduced by 1[[br]] (it cannot become 0)."), false);
		assertEquals(1, mw.castCostFor(makeForward("Kazusa", "Ice", 1, 1000), false));
		assertEquals(2, mw.castCostFor(makeForward("Kurasame", "Ice", 3, 1000), false));
	}

	@Test
	void zidaneTakesOneOfHisThreeActions() {
		MainWindow mw = p2MainPhase();
		p2Deck(mw, 5, "Fire", 1);
		CardData held = plain("Held");
		mw.gameState.getIdentity().put(held, true);
		mw.gameState.getP1Hand().add(held);
		p2Enters(mw, dealt("Zidane", "Light", "Forward", 3, 7000, "Genome", "IX", "When Zidane enters the field, select 1 of the following actions. "
				+ "\"Draw 1 card.\" \"Your opponent discards 1 card from his/her hand.\" \"Activate all Category IX Characters you control.\""));
		// Nothing of his is dull, so activating would do nothing: he draws or has the card discarded.
		assertEquals(1, mw.gameState.getP2Hand().size() + mw.gameState.getP1BreakZone().size());
	}

	@Test
	void shelkeActivatesWhenHerOpponentIsDealtDamage() {
		for (boolean toP1 : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			placeBackup(mw, dealt("Shelke", "Ice", "Backup", 3, 0, null, "VII", "When your opponent is dealt damage, activate Shelke."), false);
			mw.p2BackupStates[0] = CardState.DULL;
			mw.autoAbilityTriggers.triggerAutoAbilitiesForYouReceiveDamage(toP1);
			resolveStack(mw);
			assertEquals(toP1 ? CardState.ACTIVE : CardState.DULL, mw.p2BackupStates[0], "damage to P1 " + toP1);
		}
	}

	@Test
	void aCountOfOneNameNeedsThatMany() {
		String text = "If you control 2 or more Card Name WRO Member, WRO Member gains +1000 power and Brave.";
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, dealtMulticard("WRO Member", 2, 6000, text));
		placeP2Forward(mw, plain("Reeve"));
		assertEquals(6000, mw.effectiveP2ForwardPower(0));
		assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE));
		placeP2Forward(mw, dealtMulticard("WRO Member", 2, 6000, text));
		assertEquals(7000, mw.effectiveP2ForwardPower(0));
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE));
	}

	@Test
	void ceodoreAnswersHisWaterCharactersEntering() {
		record Row(String element, String type, boolean answered) {}
		for (Row row : List.of(new Row("Water", "Forward", true), new Row("Water", "Backup", true), new Row("Fire", "Forward", false))) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, dealt("Ceodore", "Water", "Forward", 4, 8000, "Red Wing", "IV", "When one of your Water Characters other than Ceodore enters "
					+ "the field, choose 1 Forward you control. It gains +1000 power until the end of the turn."));
			p2Enters(mw, dealt("Arrival", row.element(), row.type(), 1, row.type().equals("Forward") ? 1000 : 0, null, null, ""));
			int boost = 0;
			for (int i = 0; i < mw.p2ForwardCards.size(); i++) boost += mw.effectiveP2ForwardPower(i) - mw.p2ForwardCards.get(i).power();
			assertEquals(row.answered() ? 1000 : 0, boost, row.toString());
		}
	}

	/** What the CPU, bound to block, puts in front of P1's first Forward; {@code null} for nothing. */
	private static ForwardTarget boundBlocker(MainWindow mw) {
		return new ComputerPlayer(mw).chooseBlocker(mw.effectiveP1ForwardPower(0), p1Fwd(0), true);
	}

	/** The same in front of P1's first two Forwards attacking as a party. */
	private static Integer boundPartyBlocker(MainWindow mw) {
		Integer[] blocker = {null};
		new ComputerPlayer(mw).requestPartyBlocker(List.of(0, 1), 2000, true, i -> blocker[0] = i);
		return blocker[0];
	}

	@Test
	void theCpuBlocksOnlyWithForwardsThatMayBlock() {
		for (String text : List.of("Wall cannot block.", "Wall cannot attack or block.", "")) {
			MainWindow mw = p2MainPhaseAgainst(plain("One"), plain("Two"));
			placeP2Forward(mw, dealt("Wall", "Earth", "Forward", 4, 9000, null, null, text));
			assertEquals(text.isEmpty() ? p2Fwd(0) : null, boundBlocker(mw), text);
			assertEquals(text.isEmpty() ? Integer.valueOf(0) : null, boundPartyBlocker(mw), text);
		}
		MainWindow mw = p2MainPhaseAgainst(plain("One"), plain("Two"));
		placeP2Forward(mw, makeForward("Wall", "Earth", 4, 9000));
		mw.p2CannotBlock.add(mw.p2ForwardCards.get(0));
		assertNull(boundPartyBlocker(mw), "for this turn");
	}

	@Test
	void theCpuDoesNotBlockAHigherPowerWithLann() {
		for (int power : new int[] {7000, 8000}) {
			MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", 1, power));
			placeP2Forward(mw, dealt("Lann", "Fire", "Forward", 3, 7000, null, "WOFF", "Lann cannot block a Forward with a power greater than his."));
			assertEquals(power == 7000 ? p2Fwd(0) : null, boundBlocker(mw), "" + power);
		}
	}

	@Test
	void oneMembersBarOnBlockersHoldsForItsWholeParty() {
		for (String text : List.of("Two cannot be blocked.", "Two cannot be blocked by a Forward of cost 4 or more.", "")) {
			MainWindow mw = p2MainPhaseAgainst(plain("One"), dealt("Two", "Fire", "Forward", 1, 1000, null, null, text));
			placeP2Forward(mw, makeForward("Wall", "Earth", 4, 9000));
			assertEquals(text.isEmpty() ? Integer.valueOf(0) : null, boundPartyBlocker(mw), text);
		}
	}

	@Test
	void eightIsShieldedFromBeingChosenAndFromTheNextDamage() {
		MainWindow mw = p2MainPhase();
		CardData eight = dealt("Eight", "Wind", "Forward", 3, 7000, "Class Zero Cadet", "TYPE-0", "《0》: During this turn, Eight cannot be chosen by "
				+ "your opponent's Summons or abilities and the next damage dealt to him becomes 0 instead.");
		placeP2Forward(mw, eight);
		p2Uses(mw, eight, 0);
		assertEquals(List.of(true, true), shieldedFrom(mw, eight));
		abilityDamages(mw, plain("Foe"), true, p2Fwd(0), 4000);
		assertEquals(0, mw.p2ForwardDamage.get(0));
		abilityDamages(mw, plain("Foe"), true, p2Fwd(0), 1000);
		assertEquals(1000, mw.p2ForwardDamage.get(0), "only the next");
	}

	@Test
	void aBackupShieldsItselfByName() {
		MainWindow mw = p2MainPhase();
		CardData edward = dealt("Edward", "Ice", "Backup", 3, 0, "King of Damcyan", "IV",
				"《0》: Edward cannot be chosen by your opponent's Summons or abilities this turn.");
		placeBackup(mw, edward, false);
		p2Uses(mw, edward, 0);
		assertEquals(List.of(true, true), shieldedFrom(mw, edward));
	}

	@Test
	void bartzHasTheJobsOfTheForwardsBesideHim() {
		MainWindow mw = p2MainPhase();
		CardData bartz = dealt("Bartz", "Wind", "Forward", 3, 6000, "Freelancer", "V", "Bartz has the Jobs of the Forwards you control.");
		placeP2Forward(mw, bartz);
		assertFalse(mw.meetsJobFilterEffective(bartz, "Ninja"));
		placeP2Forward(mw, withJob("Edge", "Ninja"));
		assertTrue(mw.meetsJobFilterEffective(bartz, "Ninja"));
		assertEquals(Set.of("freelancer", "ninja"), mw.effectiveJobs(bartz));
		placeP2Forward(mw, dealt("Mime", "Wind", "Forward", 3, 6000, "Mime", "V", "Mime has the Jobs of the Forwards you control."));
		assertFalse(mw.meetsJobFilterEffective(bartz, "Mime"), "read off the Forwards that borrow none");
		mw.breakP2Forward(1);
		assertFalse(mw.meetsJobFilterEffective(bartz, "Ninja"));
	}

	@Test
	void aSecondNameLowersTheCostSaidOfIt() {
		MainWindow mw = p2MainPhase();
		placeBackup(mw, dealt("Lady of Antiquity", "Earth", "Backup", 2, 0, "Manikin", "DFF",
				"The cost required to cast your Lightning Card Name Exdeath Forward is reduced by 1 (it cannot become 0)."), false);
		for (String element : List.of("Lightning", "Dark"))
			assertEquals(element.equals("Lightning") ? 5 : 6, mw.castCostFor(dealt("Neo Exdeath", element, "Forward", 6, 10000, null, null,
					"Neo Exdeath is also Card Name Exdeath in all situations."), false), element);
	}

	@Test
	void aSecondNameAnswersWhatAsksForIt() {
		MainWindow mw = p2MainPhase();
		CardData fran = dealt("Fran", "Wind", "Forward", 3, 8000, "Sky Pirate", "XII", "If you control a Card Name Balthier, Fran gains +1000 power and Brave."
				+ "[[br]]The Card Name Balthier you control cannot be chosen by your opponent's abilities.");
		placeP2Forward(mw, fran);
		assertEquals(8000, mw.effectiveP2ForwardPower(0));
		CardData both = alsoNamed("Balthier");
		placeP2Forward(mw, both);
		assertEquals(9000, mw.effectiveP2ForwardPower(0));
		assertEquals(List.of(false, true), shieldedFrom(mw, both));
		assertEquals(List.of(false, false), shieldedFrom(mw, fran));
	}

	@Test
	void theBreakZoneIsEitherPlayers() {
		String text = "Choose 1 card in the Break Zone. Remove it from the game.";
		for (String cost : List.of("《0》", "《1》, put Source into the Break Zone")) {                // 3-101R Enuo, 30-044L Fickblix
			CardData theirs = plain("Theirs"), ours = makeForward("Ours", "Fire", 9, 9000);
			MainWindow mw = p2MainPhase();
			payers(mw, false, "Fire");
			CardData source = dealt("Source", "Wind", "Forward", 4, 4000, null, null, cost + ": " + text);
			placeP2Forward(mw, source);
			assertFalse(p2CanUse(mw, source, 0), cost + ", both are empty");
			mw.gameState.getIdentity().put(theirs, true);
			mw.gameState.getP1BreakZone().add(theirs);
			assertTrue(p2CanUse(mw, source, 0), cost + ", only the opponent's has a card");
			buryP2(mw, ours);
			p2Uses(mw, source, 0);
			assertEquals(List.of(), mw.gameState.getP1BreakZone(), cost + ", the CPU removes its opponent's");
			assertTrue(mw.gameState.getP2BreakZone().contains(ours), cost);
		}
	}

	@Test
	void aBareCardNameInTheBreakZoneMayBeASummons() {
		MainWindow mw = p2MainPhase();
		CardData odin = makeSummon("Odin", "Lightning", 5, "Choose 1 Forward. Break it.");
		buryP2(mw, plain("Other"), odin);
		p2Deck(mw, 3, "Fire", 1);
		p2Enters(mw, dealt("Lightning", "Lightning", "Forward", 5, 8000, "Warrior", "DFF",
				"When Lightning enters the field, choose 1 Card Name Odin in your Break Zone. You may put it on top of your deck."));
		assertEquals(odin, mw.gameState.getP2MainDeck().peekFirst(), "and the CPU takes what costs it nothing");
		assertEquals(List.of("Other"), names(mw.gameState.getP2BreakZone()));
	}

	private static final String EAT = "《0》: Choose 1 Forward opponent controls which has been dealt damage this turn. "
			+ "If that Forward has a special ability or an action ability, break it.";

	@Test
	void quinasChoiceNeedsADamagedForward() {
		CardData able = dealt("Able", "Fire", "Forward", 1, 9000, null, null, "《Dull》: Draw 1 card."), other = makeForward("Other", "Fire", 5, 9000);
		MainWindow mw = p2MainPhaseAgainst(other, able);
		CardData quina = dealt("Quina", "Water", "Forward", 4, 5000, "Blue Mage", "IX", EAT);
		placeP2Forward(mw, quina);
		assertFalse(p2CanUse(mw, quina, 0));
		mw.p1ForwardDamage.set(0, 1000);
		mw.p1ForwardDamage.set(1, 1000);
		assertTrue(p2CanUse(mw, quina, 0));
		p2Uses(mw, quina, 0);
		assertEquals(List.of(other), mw.p1ForwardCards, "the CPU chooses the one it breaks");
	}

	@Test
	void fatChocoboPlaysAJobOrANameAmongTheCardsRevealed() {
		for (CardData top : List.of(withJob("Boko", "Chocobo"), plain("Chocobo"), plain("Boko"))) {
			MainWindow mw = p2MainPhase();
			p2DeckHolds(mw, plain("First"), top, plain("Last"));
			p2Resolves(mw, "Reveal the top 2 cards of your deck. Play up to 1 Job Chocobo or Card Name Chocobo among them onto the field and return the "
					+ "other cards to the bottom of your deck in any order.");
			boolean chocobo = top.name().equals("Chocobo") || top.hasJob("Chocobo");
			assertEquals(chocobo ? List.of(top) : List.of(), mw.p2ForwardCards, top.name() + " " + top.job());
		}
	}

	@Test
	void theCpuKeepsTheElementItsOtherAbilityWillAskFor() {
		CardData kuja = dealt("Kuja", "Ice", "Forward", 3, 7000, "Genome", "LOV", "When Kuja attacks, choose 1 Forward. You may pay 《1》. If you do so, dull it."
				+ "[[br]]When Kuja attacks, choose 1 Forward. You may pay 《Ice》. If you do so, Freeze it.");
		MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", 5, 20000));
		payers(mw, false, "Ice", "Fire");
		placeP2Forward(mw, kuja);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(kuja, false);
		resolveStack(mw);
		assertEquals(List.of(CardState.DULL), mw.p1ForwardStates);
		assertEquals(List.of(true), mw.p1ForwardFrozen, "the Ice Backup is left for 《Ice》");
	}

	@Test
	void quNmiTaxesTheSummonThatChoosesAForward() {
		for (int cp : new int[] {1, 4}) {
			CardData qunmi = dealt("Qun'mi", "Ice", "Forward", 3, 6000, "L'Cie", "TYPE-0", "When 1 or more Forwards you control are chosen by your "
					+ "opponent's Summon, its effect is cancelled if your opponent doesn't pay 《3》.");
			MainWindow mw = p2MainPhaseAgainst(qunmi);
			payers(mw, false, Collections.nCopies(cp, "Fire").toArray(String[]::new));
			assertTrue(cpuCasts(mw, makeSummon("Chooser", "Fire", 1, "Choose 1 Forward opponent controls. Break it.")));
			resolveStack(mw);
			assertEquals(cp == 1 ? List.of(qunmi) : List.of(), mw.p1ForwardCards, cp + " Backups");
		}
	}

	// =========================================================================================
	// Opus 2 sweep. (Board behaviour.) Bans on attacking or blocking that hold for the whole turn (2-011L
	// Tifa, 2-033C Black Mage, 3-113R Nine, 5-028C Arcanist), the Jobs a card has on the board as its Job's
	// boosts see them (2-138L Yuna, 2-087R Hashmal), and single wordings: 2-016R Palom, 2-026L Vayne,
	// 2-065L Balthier, 2-074C Warrior of Antiquity, 2-077L Vincent, 2-086C Sorbet, 2-092C Phantasmal
	// Harlequin, 2-103H Kain, 2-109H Golbez, 2-113R Drace, 2-124H Cagnazzo, 2-129L Cecil. Then the
	// abilities the CPU keeps for the moment they do something.
	// =========================================================================================

	/** Which of P1's Forwards may block P2's attacker {@code c}. */
	private static List<Boolean> mayBlock(MainWindow mw, CardData c) {
		mw.pendingP2Attacker    = c;
		mw.pendingP2AttackerIdx = mw.p2ForwardCards.indexOf(c);
		List<Boolean> may = new ArrayList<>();
		for (int i = 0; i < mw.p1ForwardCards.size(); i++) may.add(mw.isForwardBlockSelectable(i));
		mw.pendingP2Attacker    = null;
		mw.pendingP2AttackerIdx = -1;
		return may;
	}

	@Test
	void aBanOnBlockingHoldsForForwardsThatArriveLater() {
		for (String text : List.of("All Forwards of cost 3 or less cannot block this turn.", "All Forwards cannot block this turn.")) {
			boolean all = !text.contains("cost");
			MainWindow mw = p2MainPhaseAgainst(makeForward("Three", "Fire", 3, 9000), makeForward("Four", "Fire", 4, 9000));
			CardData attacker = plain("Attacker");
			placeP2Forward(mw, attacker);
			p2Resolves(mw, text);
			placeP1Forward(mw, makeForward("Late", "Fire", 2, 9000));
			assertEquals(List.of(false, !all, false), mayBlock(mw, attacker), text);
			mw.turnPhases().runEndPhase(false, () -> { });
			assertEquals(List.of(true, true, true), mayBlock(mw, attacker), text);
		}
	}

	@Test
	void aBanOnAttackingHoldsForForwardsThatArriveLater() {
		MainWindow mw = p2MainPhaseAgainst(makeForward("Three", "Fire", 3, 9000), makeForward("Four", "Fire", 4, 9000));
		p2Resolves(mw, "No Forward of cost 3 or less can attack this turn.");
		placeP1Forward(mw, makeForward("Late", "Fire", 2, 9000));
		assertEquals(List.of(true, false, true), mw.p1ForwardCards.stream().map(c -> mw.barredFromAttacking(c, true)).toList());
		mw.turnPhases().runEndPhase(false, () -> { });
		assertFalse(mw.barredFromAttacking(mw.p1ForwardCards.get(0), true));
	}

	@Test
	void palomSearchesForAnotherPalom() {
		for (boolean isThere : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			CardData big = makeForward("Palom", "Fire", 5, 9000);
			p2DeckHolds(mw, plain("Top"), isThere ? big : plain("Porom"));
			p2Resolves(mw, "Search for 1 Card Name Palom, and play it onto the field.");
			assertEquals(isThere ? List.of(big) : List.of(), mw.p2ForwardCards);
		}
	}

	@Test
	void vayneHoldsHisOpponentsForwardsDull() {
		for (String text : List.of("The Forwards of cost 5 or more opponent controls won't activate at the controller's Active Phase.",
				"The Forwards opponent controls won't activate at the controller's Active Phase.")) {                    // 2-026L, B-022
			MainWindow mw = p2MainPhaseAgainst(dealt("Vayne", "Ice", "Forward", 4, 8000, "Consul", "XII", text));
			placeP2Forward(mw, makeForward("Five", "Fire", 5, 9000));
			placeP2Forward(mw, makeForward("Four", "Fire", 4, 9000));
			placeBackup(mw, makePlainBackup("Backup", "Fire", 6), false);
			Collections.fill(mw.p2ForwardStates, CardState.DULL);
			mw.p2BackupStates[0] = CardState.DULL;
			mw.turnPhases().runP2ActivePhase();
			assertEquals(List.of(CardState.DULL, text.contains("cost") ? CardState.ACTIVE : CardState.DULL), mw.p2ForwardStates, text);
			assertEquals(CardState.ACTIVE, mw.p2BackupStates[0], text);
			mw.breakP1Forward(0);
			mw.turnPhases().runP2ActivePhase();
			assertEquals(List.of(CardState.ACTIVE, CardState.ACTIVE), mw.p2ForwardStates, text + " Once he is gone");
		}
	}

	@Test
	void balthierIsActivatedByABackupOfYours() {
		for (String type : List.of("Backup", "Forward")) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, dealt("Balthier", "Wind", "Forward", 4, 8000, "Sky Pirate", "XII",
					"Whenever one of your Backups enters the field, activate Balthier."));
			mw.p2ForwardStates.set(0, CardState.DULL);
			p2Enters(mw, dealt("Arrival", "Fire", type, 1, type.equals("Forward") ? 1000 : 0, null, null, ""));
			assertEquals(type.equals("Backup") ? CardState.ACTIVE : CardState.DULL, mw.p2ForwardStates.get(0), type);
		}
	}

	@Test
	void aForwardThatFallsAtSixDamageFallsAsItArrives() {
		for (int damage : new int[] {5, 6}) {
			MainWindow mw = p2MainPhase();
			p2HasTaken(mw, damage);
			p2Enters(mw, dealt("Warrior of Antiquity", "Earth", "Forward", 3, 5000, "Manikin", "DFF",
					"If you have received 6 points of damage, put Warrior of Antiquity into the Break Zone."));
			assertEquals(damage == 5 ? 1 : 0, mw.p2ForwardCards.size(), damage + " damage");
			assertEquals(damage == 5 ? 0 : 1, mw.gameState.getP2BreakZone().size(), damage + " damage");
		}
	}

	@Test
	void theCpuBreaksTheMostATotalCostAllows() {
		for (int i = 0; i < 4; i++) {
			MainWindow mw = p2MainPhaseAgainst(makeForward("Three", "Fire", 3, 9000), makeForward("Five", "Fire", 5, 9000),
					makeForward("Four", "Fire", 4, 9000));
			p2Resolves(mw, "Choose as many Forwards as you want with a total cost of 7 or less. Break them.");
			assertEquals(List.of("Five"), names(mw.p1ForwardCards), "3 and 4 come to more than 5");
		}
	}

	@Test
	void sorbetRaisesABlockerByHerMoogles() {
		MainWindow mw = p2MainPhaseAgainst(plain("Attacker"));
		CardData sorbet = dealt("Sorbet", "Earth", "Backup", 2, 0, "Moogle", "XII", "《0》: Choose 1 blocking Forward. For each Job Moogle you "
				+ "control, it gains +1000 power until the end of the turn.");
		placeBackup(mw, sorbet, false);
		placeP2Forward(mw, withJob("Nono", "Moogle"));
		placeP2Forward(mw, plain("Other"));
		assertFalse(p2CanUse(mw, sorbet, 0), "nothing is blocking");
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.ATTACK);
		mw.p1DeclaredAttackers.add(mw.p1ForwardCards.get(0));
		mw.p2BlockingIdx       = 1;
		mw.p2BlockedByAttacker = mw.p1ForwardCards.get(0);
		p2Uses(mw, sorbet, 0);
		assertEquals(3000, mw.effectiveP2ForwardPower(1), "herself and Nono");
	}

	@Test
	void theCpuGivesHarlequinsPowerToItsOwnManikin() {
		for (int i = 0; i < 6; i++) {
			MainWindow mw = p2MainPhaseAgainst(withJob("Theirs", "Manikin"));
			placeP2Forward(mw, withJob("Ours", "Manikin"));
			p2Resolves(mw, "Choose 1 Job Manikin. It gains +2000 power until the end of the turn. When it is put from the field into the Break Zone "
					+ "this turn, break all the Card Name Phantasmal Harlequin you control.");
			assertEquals(mw.p2ForwardCards.get(0).power() + 2000, mw.effectiveP2ForwardPower(0));
		}
	}

	@Test
	void kainsShieldLastsThroughTheOpponentsTurn() {
		MainWindow mw = p2MainPhase();
		CardData kain = dealt("Kain", "Lightning", "Forward", 3, 5000, "Dragoon", "DFF", "《0》: Kain cannot be chosen by your opponent's Summons or "
				+ "abilities until the beginning of your next turn. At the beginning of your next turn's Main Phase 1 and until the end of the "
				+ "same turn, Kain's power will double.");
		placeP2Forward(mw, kain);
		p2Uses(mw, kain, 0);
		assertEquals(List.of(true, true), shieldedFrom(mw, kain));
		mw.turnPhases().runEndPhase(false, () -> { });
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		assertEquals(List.of(true, true), shieldedFrom(mw, kain), "on the opponent's turn");
		advanceTo(mw, GameState.Player.P2, GameState.GamePhase.ACTIVE);
		mw.turnPhases().runP2ActivePhase();
		assertEquals(List.of(false, false), shieldedFrom(mw, kain), "on its controller's next");
	}

	@Test
	void golbezCostsLessForEachArchfiendOfADifferentName() {
		MainWindow mw = p2MainPhase();
		CardData golbez = dealt("Golbez", "Lightning", "Forward", 8, 9000, "Warlock", "IV", "The cost to play Golbez onto the field is reduced by 2 "
				+ "for each Job Archfiend of different name put into your Break Zone.");
		assertEquals(8, mw.castCostFor(golbez, false));
		buryP2(mw, withJob("Rubicante", "Archfiend"), withJob("Rubicante", "Archfiend"), withJob("Cecil", "Paladin"));
		assertEquals(6, mw.castCostFor(golbez, false));
		buryP2(mw, withJob("Scarmiglione", "Archfiend"));
		assertEquals(4, mw.castCostFor(golbez, false));
	}

	@Test
	void aDiscountMayLeaveOutTheWordRequired() {
		MainWindow mw = p2MainPhase();
		CardData drace = dealt("Drace", "Lightning", "Forward", 3, 6000, "Judge", "XII",
				"If you control Card Name Larsa, the cost to play Drace onto the field is reduced by 2 (it cannot become 0).");
		CardData ultima = dealt("Ultima, the High Seraph", "Light", "Summon", 7, 0, null, "XII", "If you control a Light Forward, the cost to cast Ultima, The High "
				+ "Seraph is reduced by 2. [[br]] Remove from the game all the Forwards on the field other than Light and Dark.");
		assertEquals(List.of(3, 7), List.of(mw.castCostFor(drace, false), mw.castCostFor(ultima, false)));
		placeP2Forward(mw, makeForward("Larsa", "Light", 1, 1000));
		assertEquals(List.of(1, 5), List.of(mw.castCostFor(drace, false), mw.castCostFor(ultima, false)));
	}

	@Test
	void cagnazzoDealsAndTakesNothingWhileDull() {
		for (CardState state : List.of(CardState.ACTIVE, CardState.DULL)) {
			boolean dull = state == CardState.DULL;
			MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", 5, 20000));
			CardData cagnazzo = dealt("Cagnazzo", "Water", "Forward", 2, 5000, "Archfiend", "IV",
					"If Cagnazzo deals damage or is dealt damage while dull, the damage becomes 0 instead (this includes player damage).");
			placeP2Forward(mw, cagnazzo);
			mw.p2ForwardStates.set(0, state);
			abilityDamages(mw, cagnazzo, false, p1Fwd(0), 3000);
			assertEquals(dull ? 0 : 3000, mw.p1ForwardDamage.get(0), "dealt " + state);
			abilityDamages(mw, plain("Theirs"), true, p2Fwd(0), 3000);
			assertEquals(dull ? 0 : 3000, mw.p2ForwardDamage.get(0), "taken " + state);
		}
	}

	@Test
	void cecilShieldsHisAlliesFromSummonsAndAbilities() {
		MainWindow mw = p2MainPhase();
		placeP2Forward(mw, dealt("Cecil", "Water", "Forward", 5, 9000, "Paladin", "DFF", "If Cecil is dealt damage by a Summon or an ability, the "
				+ "damage becomes 0 instead.[[br]]All the Forwards other than Cecil you control gain +1000 power, and if they are dealt damage by a "
				+ "Summon or an ability, the damage becomes 0 instead."));
		placeP2Forward(mw, makeForward("Ally", "Fire", 3, 7000));
		assertEquals(List.of(9000, 8000), List.of(mw.effectiveP2ForwardPower(0), mw.effectiveP2ForwardPower(1)));
		for (int i = 0; i < 2; i++) {
			abilityDamages(mw, plain("Theirs"), true, p2Fwd(i), 3000);
			assertEquals(0, mw.p2ForwardDamage.get(i), "slot " + i);
		}
		mw.breakP2Forward(0);
		abilityDamages(mw, plain("Theirs"), true, p2Fwd(0), 3000);
		assertEquals(3000, mw.p2ForwardDamage.get(0), "once he is gone");
	}

	@Test
	void yunaTradesHerJobForTheNamedOne() {
		MainWindow mw = p2MainPhase();
		CardData yuna = dealt("Yuna", "Water", "Forward", 3, 7000, "Songstress", "X", "");
		placeP2Forward(mw, yuna);
		mw.buildGameContext(false).changeSourceCardElementAndJobUntilEOT(yuna, "Fire", "Ninja");
		assertEquals(Set.of("ninja"), mw.effectiveJobs(yuna));
		assertEquals(List.of(false, true), List.of(mw.meetsJobFilterEffective(yuna, "Songstress"), mw.meetsJobFilterEffective(yuna, "Ninja")));
		mw.turnPhases().runEndPhase(false, () -> { });
		assertEquals(Set.of("songstress"), mw.effectiveJobs(yuna));
	}

	@Test
	void aJobsBoostFollowsTheJobsACardHasNow() {
		MainWindow mw = p2MainPhase();
		CardData yuna = dealt("Yuna", "Water", "Forward", 3, 7000, "Songstress", "X", "");
		placeP2Forward(mw, yuna);
		placeP2Forward(mw, dealt("Luneth", "Fire", "Forward", 3, 7000, "Warrior of Light", "III", "The Job Standard Unit Forwards you control gain Haste."));
		placeP2Forward(mw, dealt("Gaffgarion", "Fire", "Forward", 3, 7000, "Knight", "FFT", "The Job Songstress Forwards you control gain +1000 power."));
		assertEquals(8000, mw.effectiveP2ForwardPower(0));
		assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE));
		mw.buildGameContext(false).changeSourceCardElementAndJobUntilEOT(yuna, "Fire", "Standard Unit");
		assertEquals(7000, mw.effectiveP2ForwardPower(0), "no Songstress any more");
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE), "a Standard Unit");
		mw.turnPhases().runEndPhase(false, () -> { });
		mw.buildGameContext(false).grantAllControlledForwardsJobUntilEOT("Standard Unit");
		assertEquals(8000, mw.effectiveP2ForwardPower(0), "a Songstress still");
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE), "and a Standard Unit too");
	}

	/** Whether the CPU uses {@code c}'s ability in its Main Phase 1 with everything it needs to pay for it. */
	private static boolean cpuWouldUse(MainWindow mw, CardData c) {
		placeOnP2sSide(mw, c);
		payers(mw, false, c.elements()[0], c.elements()[0], c.elements()[0], c.elements()[0]);
		p2Holds(mw, plain(c.name()), plain("Other card"));
		boolean uses = new ComputerPlayer(mw).tryP2UseAbility(c, false, CardState.ACTIVE, 0, () -> {}, () -> {});
		resolveStack(mw);
		return uses;
	}

	private static void placeOnP2sSide(MainWindow mw, CardData c) {
		if (c.isBackup()) placeBackup(mw, c, false); else placeP2Forward(mw, c);
	}

	@Test
	void theCpuKeepsAnAbilityWithNothingToDoYet() {
		record Row(String name, String type, String text) {}
		for (Row row : List.of(
				new Row("Ninja", "Forward", "《0》: Break Ninja as well as the Forward that blocks or is blocked by Ninja."),
				new Row("Shalua", "Backup", "《Dull》, put Shalua into the Break Zone: The next damage dealt to Card Name Shelke becomes 0 this turn."),
				new Row("Black Mage", "Backup", "Put Black Mage into the Break Zone: No Forward of cost 3 or less can attack this turn."),
				new Row("Time Mage", "Backup", "《Fire》《Dull》: Choose 1 Forward. It cannot attack this turn."),
				new Row("Rosa", "Forward", "《Dull》: Choose 1 Forward. Reduce the next damage dealt to it this turn by 1000."),
				new Row("Rosa", "Backup", "[[s]]Protect[[/]] 《S》《Dull》: During this turn, if a Forward you control is dealt damage less than its power, "
						+ "the damage becomes 0 instead."),
				new Row("Tyro", "Backup", "《Dull》, put Tyro into the Break Zone: Choose 1 Forward. During this turn, the next damage dealt to it becomes 0 "
						+ "instead."),
				new Row("Summoner", "Backup", "《Dull》, put Summoner into the Break Zone: If a Forward receives damage this turn, the damage increases by "
						+ "1000 instead."),
				new Row("Monk", "Backup", "《Fire》《Dull》, put Monk into the Break Zone: Choose 1 Forward. It gains +3000 power and Brave until the end of "
						+ "the turn."),
				new Row("Rubicante", "Forward", "[[s]]Barrier Shift[[/]] 《S》《Fire》: Name 1 Element. Rubicante cannot be chosen by Summons or abilities of "
						+ "the named Element this turn."),
				new Row("Yuna", "Forward", "[[s]]Spherechange[[/]] 《S》: Name 1 Element and 1 Job. Yuna becomes the named Element and Job until the end of "
						+ "the turn."))) {
			MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", 4, 7000));
			placeP2Forward(mw, makeForward("Ally", "Fire", 3, 7000));
			assertFalse(cpuWouldUse(mw, dealt(row.name(), "Fire", row.type(), 2, row.type().equals("Forward") ? 7000 : 0, null, null, row.text())), row.text());
		}
	}

	@Test
	void theCpuSearchesOnlyForWhatItsDeckHolds() {
		for (boolean isThere : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			p2DeckHolds(mw, plain("Top"), plain(isThere ? "Xande" : "Garland"), plain("Bottom"));
			assertEquals(isThere, cpuWouldUse(mw, dealt("Seeker", "Fire", "Backup", 2, 0, null, null,
					"《Fire》《Dull》, put Seeker into the Break Zone: Search for 1 Card Name Xande and add it to your hand.")));
			assertEquals(isThere, names(mw.gameState.getP2Hand()).contains("Xande"));
		}
	}

	@Test
	void theCpuCastsAFreeSummonOnlyWithOneInHand() {
		for (int cost : new int[] {0, 6, 7}) {
			CardData foe = makeForward("Foe", "Fire", 4, 7000);
			MainWindow mw = p2MainPhaseAgainst(foe);
			if (cost > 0) p2Holds(mw, makeSummon("Bolt", "Lightning", cost, "Choose 1 Forward. Break it."));
			assertEquals(cost == 6, cpuWouldUse(mw, dealt("Summoner", "Lightning", "Backup", 3, 0, "Standard Unit", "III",
					"《Dull》, put Summoner into the Break Zone: Cast 1 Summon of cost 6 or less from your hand without paying its cost.")), cost + "");
			assertEquals(cost == 6 ? List.of() : List.of(foe), mw.p1ForwardCards, cost + "");
		}
	}

	@Test
	void theCpuDoesNotLookAtAnEmptyHand() {
		for (boolean empty : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhase();
			if (!empty) {
				CardData card = plain("Theirs");
				mw.gameState.getIdentity().put(card, true);
				mw.gameState.getP1Hand().add(card);
			}
			assertEquals(!empty, cpuWouldUse(mw, dealt("Blue Mage", "Ice", "Backup", 2, 0, "Standard Unit", null, "《Dull》, put Blue Mage into the Break "
					+ "Zone: Your opponent reveals their hand. Select 1 card from their hand. Your opponent discards this card.")));
			assertEquals(0, mw.gameState.getP1Hand().size());
		}
	}

	@Test
	void theCpuTakesFirstStrikeFromABlockerThatHasIt() {
		for (boolean striker : new boolean[] {true, false}) for (int i = 0; i < 3; i++) {
			MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", 4, 7000), dealt("Quick", "Fire", "Forward", 3, 7000, null, null,
					striker ? "First Strike[[br]]When Quick attacks, draw 1 card." : ""), makeForward("Third", "Fire", 5, 9000));
			placeP2Forward(mw, makeForward("Ally", "Ice", 3, 7000));
			mw.p2ForwardPlayedOnTurn.set(0, -1);
			assertEquals(striker, cpuWouldUse(mw, dealt("Time Mage", "Ice", "Backup", 2, 0, "Standard Unit", "FFT",
					"《Dull》: Choose 1 Forward. It loses Haste and First Strike until the end of the turn.")));
			assertFalse(mw.effectiveP1HasTrait(1, CardData.Trait.FIRST_STRIKE));
		}
	}

	@Test
	void theCpuDullsAllOnlyAheadOfAnAttack() {
		String mass = "《Dull》, put Noel into the Break Zone: Dull all the Forwards opponent controls.";
		for (boolean ally : new boolean[] {true, false}) {
			MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", 4, 7000), makeForward("Two", "Fire", 3, 7000));
			if (ally) {
				placeP2Forward(mw, makeForward("Ally", "Ice", 3, 7000));
				mw.p2ForwardPlayedOnTurn.set(0, -1);
			}
			assertEquals(ally, cpuWouldUse(mw, dealt("Noel", "Lightning", "Forward", 5, 9000, "Commando", "XIII", mass)), "with an ally to attack " + ally);
			assertEquals(Collections.nCopies(2, ally ? CardState.DULL : CardState.ACTIVE), mw.p1ForwardStates);
		}
	}

	@Test
	void theCpuShieldsItsBlockerFromPartOfTheDamage() {
		record Row(String name, String text, boolean itself) {}
		for (Row row : List.of(new Row("Rosa", "《0》: Choose 1 Forward. Reduce the next damage dealt to it this turn by 1000.", false),
				new Row("White Mage", "《0》: Choose 1 Forward. During this turn, the next damage dealt to it is reduced by 1000 instead. "
						+ "You can only use this ability once per turn.", false),
				new Row("Izayoi", "《0》: During this turn, the next damage dealt to Izayoi is reduced by 1000 instead.", true)))
			for (int power : new int[] {7000, 8000}) {
				CardData attacker = makeForward("Attacker", "Water", 5, power);
				MainWindow mw = new MainWindow();
				advanceTo(mw, GameState.Player.P1, GameState.GamePhase.ATTACK);
				placeP1Forward(mw, attacker);
				CardData shield = dealt(row.name(), "Water", "Forward", 1, 7000, null, null, row.text());
				if (!row.itself()) placeP2Forward(mw, makeForward("Blocker", "Earth", 3, 7000));
				placeP2Forward(mw, shield);
				mw.p2BlockingIdx       = 0;
				mw.p2BlockedByAttacker = attacker;
				assertEquals(power == 7000, new ComputerPlayer(mw).playInWindow(PriorityWindow.BLOCK_DECLARED, null), row.name() + " against " + power);
				resolveStack(mw);
				abilityDamages(mw, plain("Theirs"), true, p2Fwd(0), 3000);
				assertEquals(power == 7000 ? 2000 : 3000, mw.p2ForwardDamage.get(0), row.name() + " against " + power);
			}
	}

	// =========================================================================================
	// Opus 1
	// =========================================================================================

	@Test
	void fangMakesBahamutCheaperButNeverFree() {
		for (int cost : new int[] {5, 2, 1}) {
			MainWindow mw = p2MainPhase();
			CardData bahamut = makeSummon("Bahamut", "Fire", cost, "Choose 1 Forward. Break it."), ifrit = makeSummon("Ifrit", "Fire", 5, "Choose 1 Forward. Break it.");
			placeP2Forward(mw, dealt("Fang", "Fire", "Forward", 4, 7000, "Commando", "XIII",
					"The cost required to cast Card Name Bahamut is reduced by 2 (it cannot become 0)."));
			assertEquals(cost == 5 ? 3 : 1, mw.castCostFor(bahamut, false), "a Bahamut of cost " + cost);
			assertEquals(5, mw.castCostFor(ifrit, false));
			assertEquals(cost == 5 ? 3 : 1, mw.castCostFor(bahamut, true), "whoever casts it");
		}
	}

	@Test
	void zanganGivesHasteToHisCheaperTifasOnly() {
		record Row(String name, int cost) {}
		for (Row row : List.of(new Row("Tifa", 4), new Row("Tifa", 5), new Row("Cloud", 3))) {
			MainWindow mw = p2MainPhaseAgainst(makeForward("Tifa", "Fire", 3, 5000));
			placeP2Forward(mw, makeForward(row.name(), "Fire", row.cost(), 7000));
			placeBackup(mw, dealt("Zangan", "Fire", "Backup", 4, 0, "Martial Arts Master", "VII", "The Card Name Tifa of cost 4 or less you control gains Haste."), false);
			assertEquals(row.name().equals("Tifa") && row.cost() == 4, mw.effectiveP2HasTrait(0, CardData.Trait.HASTE), row.toString());
			assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "not the opponent's");
		}
	}

	@Test
	void aShieldThatNamesNoPlayerKeepsItsOwnControllerOutToo() {
		record Row(String by, boolean own, boolean opponent) {}
		for (Row row : List.of(new Row("Summons or abilities", true, true), new Row("your opponent's Summons or abilities", false, true))) {
			MainWindow mw = p2MainPhase();
			CardData mine = makeForward("Mine", "Fire", 3, 7000), source = makeForward("Source", "Fire", 1, 1000);
			placeP2Forward(mw, mine);
			mw.p2ForwardStates.set(0, CardState.DULL);
			p2ResolvesText(mw, "Activate all Forwards you control. They cannot be chosen by " + row.by() + " this turn.");
			assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0));
			for (boolean summon : new boolean[] {true, false}) {
				assertEquals(row.opponent(), mw.isProtectedFromChoice(mine, false, true, summon, source), row + " chosen by P1");
				assertEquals(row.own(), mw.isProtectedFromChoice(mine, false, false, summon, source), row + " chosen by P2");
			}
		}
	}

	private static final String RONSO_RAGE = "[[s]]Ronso Rage[[/]] 《S》《Earth》《Earth》: Choose 1 Forward opponent controls. Kimahri gains its Special Ability "
			+ "until the end of the turn. You can use this ability without paying any cost but only once.";

	private static CardData ronsoKimahri() { return dealt("Kimahri", "Earth", "Forward", 4, 8000, "Guardian", "X", RONSO_RAGE); }

	private static CardData withSpecial(String name, int cost, int damage) {
		return dealt(name, "Fire", "Forward", cost, 7000, null, null, "[[s]]Burst[[/]] 《S》《Fire》: Choose 1 Forward. Deal it " + damage + " damage.");
	}

	@Test
	void theCpusKimahriPicksAForwardThatHasASpecial() {
		for (int i = 0; i < 6; i++) {
			MainWindow mw = p2MainPhaseAgainst(makeForward("Big", "Fire", 9, 9000), withSpecial("Special", 2, 5000), makeForward("Bigger", "Fire", 8, 9000));
			assertEquals("Special", cpuChooses(mw, ronsoKimahri().actionAbilities().get(0).effectText()));
		}
	}

	@Test
	void theCpuUsesTheSpecialItsKimahriBorrows() {
		CardData foe = makeForward("Foe", "Fire", 2, 5000);
		MainWindow mw = p2MainPhaseAgainst(withSpecial("Donor", 3, 6000), foe);
		CardData kimahri = ronsoKimahri();
		placeP2Forward(mw, kimahri);
		payers(mw, false, "Earth", "Earth");
		p2Holds(mw, plain("Kimahri"));
		assertTrue(cpuUses(mw, kimahri), "borrows it");
		assertTrue(cpuUses(mw, kimahri), "and uses it");
		assertFalse(mw.p1ForwardCards.contains(foe));
		assertFalse(cpuUses(mw, kimahri), "but only once");
	}

	@Test
	void theCpusKimahriBorrowsNothingItCannotUse() {
		for (CardData donor : List.of(withSpecial("Donor", 3, 1000), makeForward("Plain", "Fire", 3, 7000), ronsoKimahri())) {
			MainWindow mw = p2MainPhaseAgainst(donor);
			CardData kimahri = ronsoKimahri();
			placeP2Forward(mw, kimahri);
			payers(mw, false, "Earth", "Earth");
			p2Holds(mw, plain("Kimahri"));
			assertFalse(cpuUses(mw, kimahri), donor.name());
			assertEquals(1, mw.gameState.getP2Hand().size(), donor.name());
		}
	}

	@Test
	void aSpecialBorrowedTwiceInATurnMayBeUsedTwice() {
		MainWindow mw = p2MainPhaseAgainst(withSpecial("Donor", 3, 1000));
		CardData kimahri = ronsoKimahri();
		placeP2Forward(mw, kimahri);
		for (int i = 0; i < 2; i++) {
			ActionResolver.parse(kimahri.actionAbilities().get(0).effectText(), kimahri).accept(mw.buildGameContext(false));
			List<ActionAbility> borrowed = mw.p2TempGrantedAbilities.get(kimahri);
			assertEquals(1, borrowed.size(), "one to use at a time");
			assertTrue(mw.canActivateAbility(borrowed.get(0), false, CardState.ACTIVE, 0, kimahri, false), "time " + (i + 1));
			mw.autoAbilityTriggers.executeP2AbilityActivation(borrowed.get(0), kimahri, () -> {}, new ArrayList<>(), new ArrayList<>(), 0);
			resolveStack(mw);
			assertFalse(mw.canActivateAbility(borrowed.get(0), false, CardState.ACTIVE, 0, kimahri, false), "used up, time " + (i + 1));
		}
		assertEquals(2000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void theCpuUsesASpecialItsCliveHasFromAnEikon() {
		CardData foe = makeForward("Foe", "Fire", 4, 5000);
		MainWindow mw = p2MainPhaseAgainst(foe);
		CardData clive = dealt("Clive", "Fire", "Forward", 3, 7000, "Dominant", "XVI",
				"Clive gains all the special abilities of the Job Eikon you own removed from the game.");
		CardData ifrit = dealt("Ifrit (XVI)", "Fire", "Forward", 5, 9000, "Eikon", "XVI", "[[s]]Hellfire[[/]] 《S》: Choose 1 Forward. Deal it 8000 damage.");
		placeP2Forward(mw, clive);
		mw.gameState.getIdentity().put(ifrit, false);
		mw.gameState.addToPermanentRfp(ifrit);
		p2Holds(mw, plain("Clive"));
		assertTrue(cpuUses(mw, clive));
		assertFalse(mw.p1ForwardCards.contains(foe));
	}

	@Test
	void whatAForwardsBreakTriggersNeverChoosesThatForward() {
		CardData broken = makeForward("Broken", "Fire", 5, 9000), other = makeForward("Other", "Fire", 2, 3000);
		MainWindow mw = p2MainPhaseAgainst(broken);
		p2Enters(mw, dealt("Rygdea", "Lightning", "Forward", 2, 5000, "The Cavalry", "XIII", "When Rygdea enters the field, choose 1 active Forward. "
				+ "Deal it 3000 damage. When it is put from the field into the Break Zone this turn, choose 1 Forward opponent controls. Dull it."));
		assertEquals(3000, mw.p1ForwardDamage.get(0));
		placeP1Forward(mw, other);
		mw.buildGameContext(false).breakTarget(p1Fwd(0));
		resolveStack(mw);
		assertEquals(List.of(other), mw.p1ForwardCards);
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
	}

	@Test
	void theCpuKeepsWhatHelpsForItsOwn() {
		for (String text : List.of("Choose 1 Forward. It cannot be broken this turn.",
				"Choose 1 Forward. During this turn, the next damage dealt to it by your opponent's Summons or abilities becomes 0 instead.",
				"Choose 1 Forward. During this turn, the next damage it deals to a Forward becomes double the damage instead.",
				"Choose 1 Forward. Place 2 EXP Counters on it.",
				"Choose 1 Forward. Place 1 Guardian Counter on it and Tidus."))
			for (int i = 0; i < 3; i++) {
				MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", 5, 9000));
				placeP2Forward(mw, makeForward("Own", "Fire", 2, 3000));
				assertEquals("Own", cpuChooses(mw, text), text);
			}
	}

	@Test
	void theCpuTurnsItsOwnMonsterIntoAForward() {
		for (int i = 0; i < 3; i++) {
			MainWindow mw = p2MainPhase();
			TestCards.placeP1Monster(mw, dealt("Theirs", "Fire", "Monster", 5, 0, null, null, ""));
			placeP2Monster(mw, dealt("Own", "Fire", "Monster", 1, 0, null, null, ""));
			assertEquals("Own", cpuChooses(mw, "Choose 1 Monster. Until the end of the turn, it also becomes a Forward with 7000 power."));
		}
	}

	@Test
	void tidusPutsACounterOnAnotherForwardAndOnHimself() {
		for (int i = 0; i < 4; i++) {
			MainWindow mw = p2MainPhaseAgainst(makeForward("Foe", "Fire", 5, 9000));
			CardData ally = makeForward("Ally", "Fire", 2, 3000);
			placeP2Forward(mw, ally);
			CardData tidus = dealt("Tidus", "Water", "Forward", 4, 8000, "Guardian", "X", "When Tidus enters the field, choose 1 Forward. Place 1 Guardian Counter on it and Tidus.");
			p2Enters(mw, tidus);
			GameContext ctx = mw.buildGameContext(false);
			assertEquals(List.of(1, 1), List.of(ctx.getCounters(ally, "Guardian"), ctx.getCounters(tidus, "Guardian")));
		}
	}

	@Test
	void theCpuSendsBackTheDearerOfTwo() {
		record Row(String text, boolean toHand) {}
		for (Row row : List.of(new Row("Choose 2 Forwards opponent controls. Return the first Forward to its owner's hand, dull and Freeze the other.", true),
				new Row("Choose up to 2 Forwards opponent controls. Remove the first Forward from the game, and break the other.", false)))
			for (int i = 0; i < 6; i++) {
				CardData strong = makeForward("Strong", "Fire", 2, 9000), dear = makeForward("Dear", "Fire", 5, 6000);
				MainWindow mw = p2MainPhaseAgainst(strong, dear);
				p2ResolvesText(mw, row.text());
				if (row.toHand()) assertEquals(List.of(dear), mw.gameState.getP1Hand());
				else assertEquals(List.of(strong), List.copyOf(mw.gameState.getP1BreakZone()));
			}
	}

	// =========================================================================================
	// Cards that watch cards leave the field, as they leave it themselves
	// =========================================================================================


	/** P2's Main Phase, with a P1 Forward nothing here breaks. */
	private static MainWindow withAWall() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Wall", "Fire", 5, 90000));
		return mw;
	}

	@Test
	void aWatcherOfItsOwnKindCountsItself() {
		MainWindow mw = withAWall();
		placeP2Forward(mw, cecil());
		mw.breakP2Forward(0);
		resolveStack(mw);
		assertEquals(List.of(7000), mw.p1ForwardDamage, "Cecil is a Forward you control");

		mw = withAWall();
		placeBackup(mw, dealt("Biggs", "Earth", "Backup", 2, 0, null, "VII", "When a Backup you control is put from the field into the "
				+ "Break Zone, deal 1000 damage to all the Forwards opponent controls."), false);
		mw.breakP2BackupSlot(0);
		resolveStack(mw);
		assertEquals(List.of(1000), mw.p1ForwardDamage, "and Biggs a Backup");
	}

	@Test
	void aWatcherOfOthersDoesNotCountItself() {
		MainWindow mw = withAWall();
		placeP2Forward(mw, dealt("Nyx", "Fire", "Forward", 4, 8000, "Kingsglaive", "XV", "When a Job Kingsglaive other than Nyx you "
				+ "control is put from the field into the Break Zone, choose 1 Forward opponent controls. Deal it 7000 damage."));
		mw.breakP2Forward(0);
		resolveStack(mw);
		assertEquals(List.of(0), mw.p1ForwardDamage);
	}

	@Test
	void cardsLeavingTogetherAnswerForEachOther() {
		for (boolean cecilFirst : new boolean[] { true, false })
			for (String effect : List.of("Break all the Forwards opponent controls.",
					"Deal 10000 damage to all the Forwards opponent controls.",
					"All the Forwards opponent controls lose 10000 power until the end of the turn.")) {
				MainWindow mw = withAWall();
				if (cecilFirst) placeP2Forward(mw, cecil());
				placeP2Forward(mw, makeForward("Ally", "Water", 3, 5000));
				if (!cecilFirst) placeP2Forward(mw, cecil());
				ActionResolver.parse(effect, makeForward("Caster", "Fire", 1, 1000)).accept(mw.buildGameContext(true));
				resolveStack(mw);
				assertEquals(List.of(), mw.p2ForwardCards);
				assertEquals(List.of(14000), mw.p1ForwardDamage, effect + (cecilFirst ? " (Cecil first)" : " (Cecil last)"));
			}
	}

	@Test
	void aForwardThatTradesSeesTheForwardItDamagedBreak() {
		for (boolean attacks : new boolean[] { true, false }) {
			MainWindow mw = p2MainPhase();
			CardData galuf = dealt("Galuf", "Earth", "Forward", 5, 9000, "Dawn Warrior", "V", "When a Forward damaged by Galuf is put "
					+ "from the field into the Break Zone on the same turn, gain 《C》.");
			CardData foe = makeForward("Foe", "Fire", 4, 9000);
			placeP2Forward(mw, galuf);
			placeP1Forward(mw, foe);
			if (attacks) mw.resolveCombat(galuf, false, 0, foe, true, 0);
			else         mw.resolveCombat(foe, true, 0, galuf, false, 0);
			resolveStack(mw);
			assertEquals(List.of(), mw.p2ForwardCards);
			assertEquals(List.of(), mw.p1ForwardCards);
			assertEquals(1, mw.gameState.getP2Crystals(), attacks ? "attacking" : "blocking");
		}
	}

	@Test
	void twoCopiesOfOneCardTriggerAsTheRulePutsThemAway() {
		MainWindow mw = withAWall();
		placeP2Forward(mw, cecil());
		placeP2Forward(mw, cecil());
		resolveStack(mw);
		assertEquals(List.of(), mw.p2ForwardCards);
		assertEquals(List.of(28000), mw.p1ForwardDamage, "each Cecil sees both of them go");
	}

	@Test
	void aCardRemovedInsteadIsNotPutIntoTheBreakZone() {
		for (boolean cecilHimself : new boolean[] { true, false }) {
			MainWindow mw = withAWall();
			placeP2Forward(mw, cecil());
			placeP2Forward(mw, makeForward("Ally", "Water", 3, 5000));
			ForwardTarget at = new ForwardTarget(false, cecilHimself ? 0 : 1, ForwardTarget.CardZone.FORWARD);
			mw.buildGameContext(true).markTargetRfgInsteadOfBzThisTurn(at);
			mw.breakP2Forward(at.idx());
			resolveStack(mw);
			assertEquals(1, mw.p2ForwardCards.size());
			assertEquals(List.of(), mw.gameState.getP2BreakZone());
			assertEquals(List.of(0), mw.p1ForwardDamage, "rule 11.8.15: what is replaced does not trigger");
		}
	}

	@Test
	void oneAbilityTriggeredTwiceIsNotPutInOrder() {
		CardData cecil = cecil(), twin = cecil();
		StackOrderingDialog.Item his = new StackOrderingDialog.Item(cecil.autoAbilities().get(0), cecil, true, false, cecil);
		StackOrderingDialog.Item again = new StackOrderingDialog.Item(cecil.autoAbilities().get(0), cecil, true, false, twin);
		assertFalse(AutoAbilityTriggers.orderMatters(List.of(his, again)));
		assertTrue(AutoAbilityTriggers.orderMatters(List.of(his,
				new StackOrderingDialog.Item(twin.autoAbilities().get(0), twin, true, false, cecil))), "two cards");
		CardData bartz = dealt("Bartz", "Wind", "Forward", 4, 8000, "Warrior of Light", "V", "When a Job Warrior of Light you control is put "
				+ "from the field into the Break Zone, you may pay 《C》《C》《C》. When you do so, play it onto the field.");
		AutoAbility plays = bartz.autoAbilities().get(0);
		assertTrue(AutoAbilityTriggers.orderMatters(List.of(new StackOrderingDialog.Item(plays, bartz, true, false, bartz),
				new StackOrderingDialog.Item(plays, bartz, true, false, twin))), "it says which card comes back");
	}

	// =========================================================================================
	// Cards that break what they damage, and damage made 0
	// =========================================================================================

	private static CardData bulwark(int power, String who) {
		return dealt("Bulwark", "Water", "Forward", 5, power, null, null, "Bulwark cannot be broken" + who + ".");
	}

	@Test
	void whatCannotBeBrokenStandsAgainstAForwardThatBreaksWhatItDamages() {
		for (String text : List.of("When Luso deals damage to a Forward, break it.",
				"When Luso deals damage to a Forward or is dealt damage by a Forward, break that Forward."))
			for (String who : List.of("", " by opposing Summons or abilities that don't deal damage", " by opposing Summons"))
				for (boolean attacks : new boolean[] { true, false }) {
					MainWindow mw = p2MainPhase();
					CardData luso = dealt("Luso", "Lightning", "Forward", 1, 3000, null, null, text);
					CardData wall = bulwark(20000, who);
					placeP2Forward(mw, luso);
					placeP1Forward(mw, wall);
					if (attacks) mw.resolveCombat(luso, false, 0, wall, true, 0);
					else         mw.resolveCombat(wall, true, 0, luso, false, 0);
					resolveStack(mw);
					assertEquals(!who.equals(" by opposing Summons"), mw.p1ForwardCards.contains(wall), text + who);
				}
	}

	@Test
	void ramuhsLightningSummonsBreakNothingThatCannotBeBroken() {
		for (boolean stands : new boolean[] { true, false }) {
			MainWindow mw = p2MainPhase();
			placeP2Forward(mw, dealt("Ramuh, Lord of Levin", "Lightning", "Forward", 5, 9000, null, null, "When Ramuh, Lord of Levin or your "
					+ "Lightning Summon deals damage to a Forward, break that Forward."));
			placeP1Forward(mw, stands ? bulwark(9000, " by opposing Summons or abilities that don't deal damage") : makeForward("Plain", "Water", 5, 9000));
			CardData bolt = makeSummon("Bolt", "Lightning", 1, "Choose 1 Forward. Deal it 1000 damage.");
			mw.gameState.getIdentity().put(bolt, false);
			mw.gameState.pushStack(new StackEntry(bolt, null, null, false, 0, false, List.of(p1Fwd(0)), false, false, 0, 0));
			resolveStack(mw);
			assertEquals(stands ? 1 : 0, mw.p1ForwardCards.size());
		}
	}

	@Test
	void runicMakesWhatASummonDealsZero() {
		String runic = "Choose 1 Summon or auto-ability. During this turn, if it deals damage to a Forward or a player, the damage becomes 0 instead.";
		for (String text : List.of("Choose 1 Forward opponent controls. Deal it 7000 damage.", "Deal 7000 damage to all the Forwards opponent controls.",
				"Bolt deals your opponent 1 point of damage."))
			for (boolean blanked : new boolean[] { true, false }) {
				MainWindow mw = p2MainPhase();
				placeP2Forward(mw, makeForward("Mine", "Water", 3, 5000));
				CardData bolt = makeSummon("Bolt", "Fire", 1, text);
				mw.gameState.getIdentity().put(bolt, true);
				mw.gameState.getP2MainDeck().addLast(makeForward("Top", "Fire", 1, 1000));
				int points = mw.gameState.getP2DamageZone().size();
				mw.gameState.pushStack(new StackEntry(bolt, null, null, true, 0, false, text.startsWith("Choose") ? List.of(p2Fwd(0)) : List.of(), false, false, 0, 0));
				if (blanked) ActionResolver.parse(runic, makeForward("Neon", "Water", 3, 7000)).accept(mw.buildGameContext(false));
				resolveStack(mw);
				if (text.contains("point")) assertEquals(blanked ? points : points + 1, mw.gameState.getP2DamageZone().size(), text);
				else assertEquals(blanked ? List.of(0) : List.of(), mw.p2ForwardDamage, text);
			}
	}

	@Test
	void theCpuPicksTheFightItWins() {
		String each = "Choose 1 Forward you control and 1 Forward opponent controls. Each Forward deals damage equal to its power to the other.";
		String former = "Choose 1 Forward you control and 1 Forward opponent controls. The former deals damage equal to its power to the latter.";
		for (String text : List.of(each, former)) {
			// Luso breaks the big one, whatever he deals it.
			CardData big = makeForward("Big", "Fire", 6, 20000), small = makeForward("Small", "Fire", 2, 5000);
			MainWindow mw = p2MainPhaseAgainst(big, small);
			placeP2Forward(mw, makeForward("Strong", "Water", 5, 9000));
			placeP2Forward(mw, dealt("Luso", "Lightning", "Forward", 1, 3000, null, null, "When Luso deals damage to a Forward, break it."));
			p2ResolvesText(mw, text);
			assertEquals(List.of(small), mw.p1ForwardCards, text);

			// Without him, the strong one takes what it breaks.
			mw = p2MainPhaseAgainst(big = makeForward("Big", "Fire", 6, 20000), makeForward("Small", "Fire", 2, 5000));
			placeP2Forward(mw, makeForward("Weak", "Water", 1, 1000));
			placeP2Forward(mw, makeForward("Strong", "Water", 5, 9000));
			p2ResolvesText(mw, text);
			assertEquals(List.of(big), mw.p1ForwardCards, text);
			assertEquals(2, mw.p2ForwardCards.size(), text);
		}
	}

	@Test
	void theCpusForwardDeclinesAFightItLoses() {
		for (int power : new int[] { 9000, 4000 }) {
			CardData foe = makeForward("Foe", "Fire", 5, power);
			MainWindow mw = p2MainPhaseAgainst(foe);
			CardData ursula = dealt("Ursula", "Earth", "Forward", 2, 5000, null, null, "When Ursula attacks, choose up to 1 Forward opponent controls. "
					+ "Ursula and the chosen Forward deal damage equal to their respective power to the other.");
			placeP2Forward(mw, ursula);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(ursula, false);
			resolveStack(mw);
			assertEquals(List.of(ursula), mw.p2ForwardCards);
			assertEquals(power == 9000, mw.p1ForwardCards.contains(foe));
		}
	}
}
