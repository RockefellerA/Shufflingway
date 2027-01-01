package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import scraper.DeckDatabase.DeckCardDetail;

import org.mockito.InOrder;

/** Card behavior tests, one of CardBehaviorNNTest's numbered parts: {@link CardBehaviorSupport} says how they are laid out. */
public class CardBehavior11Test extends CardBehaviorSupport {

	// =========================================================================================
	// 30-037H Aerith: "When Aerith enters the field, during this turn, the cost required to cast your
	// next Category VII Character can be paid with CP of any Element." (Board behaviour.)
	//
	// Kept against the player: "your next" is that player's cast, and the cast it covers spends it.
	// =========================================================================================

	@Test
	void aerithLetsHerPlayersNextCategoryViiCharacterBePaidWithAnyElement() {
		MainWindow mw = new MainWindow();
		CardData aerith = makeTextCard("Aerith", "Wind", "Forward", 1, 4000, "Ancient",
				"When Aerith enters the field, during this turn, the cost required to cast your next Category VII "
				+ "Character can be paid with CP of any Element.");
		CardData cloud = makeCategoryForward("Cloud", "Fire", "VII");
		CardData other = makeCategoryForward("Squall", "Ice", "VIII");
		assertFalse(mw.isAnyElementCast(cloud, true), "before Aerith");

		resolveAutoAs(mw, true, aerith, 0);

		assertTrue(mw.isAnyElementCast(cloud, true));
		assertFalse(mw.isAnyElementCast(other, true), "Category VII only");
		assertFalse(mw.isAnyElementCast(cloud, false), "your next, not your opponent's");

		mw.turn(true).spendNextCastAnyElement(cloud);
		assertFalse(mw.isAnyElementCast(makeCategoryForward("Tifa", "Earth", "VII"), true), "spent by that cast");
	}

	// =========================================================================================
	// 30-011R Blank, second ability: "When a card is removed from your opponent's deck from the
	// game, choose 1 Forward opponent controls. Deal it 3000 damage for each Job Thief you control."
	// (Board behaviour.)
	//
	// Fired from GameState.addToPermanentRfpFromDeck, the one route every deck-to-removed move takes
	// — the deck-top removals, removal costs, reveals and searches that remove what they find — so
	// whose effect or cost made the removal does not matter, the deck's own player's included. One
	// trigger per card removed.
	// =========================================================================================

	private static final String BLANK_30_011R_FULL = BLANK_30_011R + "[[br]]When a card is removed from your "
			+ "opponent's deck from the game, choose 1 Forward opponent controls. Deal it 3000 damage for each Job "
			+ "Thief you control.";

	private static CardData makeBlank() {
		return makeTextCard("Blank", "Fire", "Forward", 3, 7000, "Thief", BLANK_30_011R_FULL);
	}

	/** Blank and one more Job Thief on P2's field, their own arrivals suppressed; P1 has a 20000 Forward. */
	private static MainWindow blankBesideAThief() {
		MainWindow mw = new MainWindow();
		fillP1Deck(mw, 4);
		for (int i = 0; i < 4; i++) {
			CardData c = makeForward("P2 Deck " + i, "Fire", 2, 5000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, makeBlank());
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, makeJobCard("Zidane", "Wind", "Forward", "Thief"));
		placeP1Forward(mw, makeForward("Big", "Water", 9, 20000));
		return mw;
	}

	/** {@code text} resolved as an ability of {@code isP1}'s, then the Stack it fed. */
	private static void resolveThenStack(MainWindow mw, boolean isP1, String text) {
		CardData src = makeForward("Remover", "Dark", 3, 7000);
		mw.currentAbilitySource = src;
		mw.currentAbilitySourceIsP1 = isP1;
		try {
			ActionResolver.parse(text, src).accept(mw.buildGameContext(isP1));
		} finally {
			mw.currentAbilitySource = null;
		}
		resolveStack(mw);
	}

	@Test
	void blanksSecondAbilityIsAWatcherOfTheOpponentsDeck() {
		CardData blank = makeBlank();
		assertEquals(2, blank.autoAbilities().size(), "the second ability is read at all now");
		AutoAbility watcher = blank.autoAbilities().get(1);
		assertEquals("card removed from opponent's deck", watcher.trigger());
		assertNotNull(ActionResolver.parse(watcher.effectText(), blank));
	}

	@Test
	void blanksOwnArrivalRemovesACardAndThatRemovalPaysOff() {
		MainWindow mw = new MainWindow();
		fillP1Deck(mw, 3);
		CardData theirs = makeForward("Theirs", "Water", 5, 9000);
		placeP1Forward(mw, theirs);

		placeP2Forward(mw, makeBlank());
		resolveStack(mw);

		assertEquals(1, mw.gameState.getP1RemovedFromGame().size());
		assertEquals(3000, mw.p1ForwardDamage.get(0), "Blank is the one Job Thief");
	}

	@Test
	void theOpponentRemovingFromTheirOwnDeckTriggersBlankToo() {
		MainWindow mw = blankBesideAThief();
		resolveThenStack(mw, true, "Remove the top card of your deck from the game.");
		assertEquals(6000, mw.p1ForwardDamage.get(0), "3000 for each of the two Job Thieves");
	}

	@Test
	void eachCardRemovedIsItsOwnTrigger() {
		MainWindow mw = blankBesideAThief();
		resolveThenStack(mw, false, "Your opponent removes the top 3 cards of their deck from the game.");
		assertEquals(18000, mw.p1ForwardDamage.get(0), "three cards, three triggers of 6000");
	}

	@Test
	void removingFromYourOwnDeckDoesNotTriggerYourBlank() {
		MainWindow mw = blankBesideAThief();
		resolveThenStack(mw, false, "Remove the top card of your deck from the game.");
		assertEquals(1, mw.gameState.getP2RemovedFromGame().size());
		assertEquals(0, mw.p1ForwardDamage.get(0), "your own deck is not your opponent's");
	}

	@Test
	void aDeckTopRemovalCostIsReportedAsRemovedFromTheDeck() {
		MainWindow mw = new MainWindow();
		List<CardData> seen = new ArrayList<>();
		List<Boolean> decks = new ArrayList<>();
		mw.gameState.setRemovedFromDeckListener((c, p1) -> { seen.add(c); decks.add(p1); });
		for (int i = 0; i < 4; i++) {
			CardData c = makeForward("Deck " + i, "Fire", 2, 5000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}
		CardData top = mw.gameState.getP2MainDeck().peekFirst();
		CardData user = makeTextCard("Ninja", "Fire", "Forward", 2, 5000, "Ninja",
				"Remove the top 2 cards of your deck from the game: Draw 1 card.");
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, user);

		assertTrue(mw.autoAbilityTriggers.executeP2AbilityActivation(user.actionAbilities().get(0), user,
				() -> {}, new ArrayList<>(), new ArrayList<>(), 0));

		assertEquals(2, seen.size(), "both cards of the cost");
		assertSame(top, seen.get(0));
		assertEquals(List.of(false, false), decks, "out of P2's deck");
	}

	@Test
	void aCardRemovedIntoWarpFromTheDeckIsReportedToo() {
		// 29-103H Setzer's "Remove 1 card with Warp among them from the game": a Warp card is removed
		// from the game, so it leaves the deck the same way.
		MainWindow mw = new MainWindow();
		List<Boolean> decks = new ArrayList<>();
		mw.gameState.setRemovedFromDeckListener((c, p1) -> decks.add(p1));
		mw.gameState.addToWarpZoneFromDeck(makeForward("Warp One", "Fire", 3, 7000), 1, true);
		assertEquals(List.of(true), decks);
		assertEquals(1, mw.gameState.getP1WarpZone().size());
	}

	// =========================================================================================
	// 30-104H Jayden Rundall: "The Category FFBE Forwards you control other than Jayden Rundall gain
	// +1000 power." (Board behaviour.) The exclusion is printed after "you control", where the other
	// printings of the grant put it ahead of the type.
	// =========================================================================================

	private static final String JAYDEN_30_104H_GRANT =
			"The Category FFBE Forwards you control other than Jayden Rundall gain +1000 power.";

	@Test
	void jaydenRaisesYourOtherFfbeForwardsOnly() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, dealt("Jayden Rundall", "Light", "Forward", 6, 8000, "King", "FFBE", JAYDEN_30_104H_GRANT));
		placeP1Forward(mw, categoryCard("Lasswell", "Fire", "Forward", 3, "FFBE"));
		placeP1Forward(mw, makeForward("Outsider", "Fire", 3, 7000));
		placeP2Forward(mw, categoryCard("Rain", "Fire", "Forward", 3, "FFBE"));

		assertEquals(8000, mw.effectiveP1ForwardPower(0), "other than Jayden Rundall");
		assertEquals(8000, mw.effectiveP1ForwardPower(1), "a Category FFBE Forward you control");
		assertEquals(7000, mw.effectiveP1ForwardPower(2), "not Category FFBE");
		assertEquals(7000, mw.effectiveP2ForwardPower(0), "you control — not the opponent's");
	}

	// =========================================================================================
	// 30-068L Rikku: "The power of the Category X Forwards you control cannot be decreased by your
	// opponent's Summons or abilities." (Board behaviour.) Shelke 16-029R's grant, narrowed to a
	// Category.
	// =========================================================================================

	private static final String RIKKU_30_068L_GRANT = "The power of the Category X Forwards you control "
			+ "cannot be decreased by your opponent's Summons or abilities.";

	/** Rikku, a Category X Forward and an outsider on P1's field, in that order. */
	private static MainWindow rikkuBesideTwoForwards() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, dealt("Rikku", "Earth", "Forward", 8, 9000, "Al Bhed/Guardian", "X", RIKKU_30_068L_GRANT));
		placeP1Forward(mw, categoryCard("Tidus", "Water", "Forward", 3, "X"));
		placeP1Forward(mw, makeForward("Outsider", "Fire", 3, 7000));
		return mw;
	}

	@Test
	void rikkuShieldsYourCategoryXForwardsFromTheOpponent() {
		MainWindow mw = rikkuBesideTwoForwards();
		GameContext theirs = mw.buildGameContext(false);
		for (int i = 0; i < 3; i++)
			theirs.boostTarget(fwd(true, i), -3000, EnumSet.noneOf(CardData.Trait.class));

		assertEquals(9000, mw.effectiveP1ForwardPower(0), "Rikku is Category X herself");
		assertEquals(7000, mw.effectiveP1ForwardPower(1));
		assertEquals(4000, mw.effectiveP1ForwardPower(2), "not Category X");
	}

	@Test
	void rikkusShieldDoesNotStopYourOwnEffects() {
		MainWindow mw = rikkuBesideTwoForwards();
		mw.buildGameContext(true).boostTarget(fwd(true, 1), -3000, EnumSet.noneOf(CardData.Trait.class));
		assertEquals(4000, mw.effectiveP1ForwardPower(1), "\"your opponent's\" Summons or abilities only");
	}

	// =========================================================================================
	// 30-083H Ravana, Savior of the Gnath: "Ravana, Savior of the Gnath cannot be chosen by EX
	// Bursts." (Board behaviour.) The printed self form of Wol 5-075L's turn-long shield.
	// =========================================================================================

	private static CardData ravana30() {
		return dealt("Ravana, Savior of the Gnath", "Lightning", "Forward", 5, 9000, "Primal", "XIV",
				"Ravana, Savior of the Gnath cannot be chosen by EX Bursts.");
	}

	@Test
	void ravanaIsOutOfAnExBurstsReachOnly() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, ravana30());
		assertFalse(aChooseFindsAForward(mw, true), "an EX Burst cannot choose him");
		assertTrue(aChooseFindsAForward(mw, false), "an ordinary choose can");
	}

	@Test
	void ravanasShieldIsHisAlone() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, ravana30());
		placeP1Forward(mw, makeForward("Beside", "Fire", 3, 7000));

		assertTrue(aChooseFindsAForward(mw, true));
		assertEquals(0, mw.p1ForwardDamage.get(0), "not Ravana");
		assertEquals(1000, mw.p1ForwardDamage.get(1), "the Forward beside him is fair game");
	}

	// =========================================================================================
	// 30-088R Garnet: "If you control a Card Name Zidane Forward, you can cast Garnet from your
	// Break Zone." (Board behaviour.) Zenos's self-cast permission behind a control gate, which is
	// re-read at each sync: the registration lapses when the gate shuts.
	// =========================================================================================

	private static CardData garnetInP1BreakZone(MainWindow mw) {
		CardData garnet = dealt("Garnet", "Water", "Backup", 2, 0, "Princess", "IX",
				"If you control a Card Name Zidane Forward, you can cast Garnet from your Break Zone.");
		mw.gameState.getIdentity().put(garnet, true);
		mw.gameState.getP1BreakZone().add(garnet);
		return garnet;
	}

	@Test
	void garnetIsCastableFromTheBreakZoneOnlyWhileYouControlZidane() {
		MainWindow mw = new MainWindow();
		CardData garnet = garnetInP1BreakZone(mw);
		mw.syncBzForwardPlayables(true);
		assertFalse(mw.bzPlayableP1.containsKey(garnet), "no Zidane");

		placeP1Forward(mw, makeForward("Zidane", "Wind", 3, 7000));
		mw.syncBzForwardPlayables(true);
		assertTrue(mw.bzPlayableP1.containsKey(garnet));

		mw.putP1ForwardIntoBreakZone(0);
		mw.syncBzForwardPlayables(true);
		assertFalse(mw.bzPlayableP1.containsKey(garnet), "the gate shut when Zidane left");
	}

	@Test
	void aZidaneBackupDoesNotOpenGarnetsGate() {
		// Zidane is printed as a Backup too; "a Card Name Zidane Forward" names the type.
		MainWindow mw = new MainWindow();
		CardData garnet = garnetInP1BreakZone(mw);
		TestCards.placeP1Backup(mw, TestCards.makeBackup("Zidane", "Wind", 3));
		mw.syncBzForwardPlayables(true);
		assertFalse(mw.bzPlayableP1.containsKey(garnet));
	}

	@Test
	void anUntypedNamedConditionStillTakesAnyType() {
		ControlCondition typed = CardData.parseControlCondition("a Card Name Zidane Forward");
		assertEquals(List.of("Zidane"), typed.requiredCardNames());
		assertEquals("Forward", typed.cardType());
		assertNull(CardData.parseControlCondition("a Card Name Zidane").cardType());
	}

	// =========================================================================================
	// 30-105L Sephiroth: "You can remove 2 Card Name Sephiroth in your Break Zone from the game
	// (instead of paying the CP cost) to cast Sephiroth." (Board behaviour.) The Break Zone
	// removal reduction (King 23-082H), its reduction the whole printed cost.
	// =========================================================================================

	private static CardData sephiroth30() {
		return dealt("Sephiroth", "Dark", "Forward", 9, 9000, "One-Winged Angel", "VII",
				"You can remove 2 Card Name Sephiroth in your Break Zone from the game (instead of paying the "
				+ "CP cost) to cast Sephiroth.");
	}

	private static CardData toP1BreakZone(MainWindow mw, CardData card) {
		mw.gameState.getIdentity().put(card, true);
		mw.gameState.getP1BreakZone().add(card);
		return card;
	}

	@Test
	void sephirothsAlternateCostIsTwoSephirothsAndNoCp() {
		CardData.AltBzRemovalReduction r = sephiroth30().altBzRemovalReduction();
		assertNotNull(r);
		assertEquals(2, r.count());
		assertEquals(9, r.reduction(), "instead of paying the CP cost: all nine");
		assertTrue(sephiroth30().altCpElements().isEmpty());
		assertTrue(sephiroth30().fieldAbilities().isEmpty(), "a cost, not a field ability");
	}

	@Test
	void sephirothIsAffordableOnlyWithTwoSephirothsInTheBreakZone() {
		MainWindow mw = new MainWindow();
		toP1BreakZone(mw, makeForward("Sephiroth", "Dark", 5, 8000));
		toP1BreakZone(mw, makeForward("Cloud", "Wind", 5, 8000));
		assertFalse(mw.costs.canAffordAltCost(sephiroth30(), -1), "one Sephiroth is short of two");

		toP1BreakZone(mw, makeForward("Sephiroth", "Dark", 6, 9000));
		assertTrue(mw.costs.canAffordAltCost(sephiroth30(), -1), "with no CP at all");
	}

	@Test
	void sephirothsAlternateCastRemovesBothAndPlaysHim() {
		MainWindow mw = new MainWindow();
		CardData first  = toP1BreakZone(mw, makeForward("Sephiroth", "Dark", 5, 8000));
		CardData cloud  = toP1BreakZone(mw, makeForward("Cloud", "Wind", 5, 8000));
		CardData second = toP1BreakZone(mw, makeForward("Sephiroth", "Dark", 6, 9000));
		CardData seph = sephiroth30();
		mw.gameState.getIdentity().put(seph, true);
		mw.gameState.getP1Hand().add(seph);

		mw.executeAltPlay(true, seph, 0, new AltPayment(0, List.of(), List.of(), List.of(), List.of(0, 2)),
				List.of(), List.of(), Map.of(), null, false);

		assertTrue(mw.p1ForwardCards.contains(seph));
		assertEquals(List.of(cloud), mw.gameState.getP1BreakZone());
		assertTrue(mw.gameState.getP1PermanentRfp().containsAll(List.of(first, second)), "removed from the game");
	}

	// =========================================================================================
	// 30-085R Lucielle Ovis: "You can dull 1 active Job King you control (instead of paying the CP
	// cost) to cast Lucielle Ovis." (Board behaviour.) Nine 13-123L's dull alternate cost with no
	// card type printed, so the King is any Character — and a King is as often a Backup as a Forward.
	// =========================================================================================

	private static final String LUCIELLE_30_085R = "You can dull 1 active Job King you control (instead of paying "
			+ "the CP cost) to cast Lucielle Ovis.[[br]]《Dull》: Choose 1 Category FFBE Forward. It gains Haste until "
			+ "the end of the turn.";

	private static CardData lucielle30() {
		return dealt("Lucielle Ovis", "Lightning", "Forward", 3, 7000, "Princess", "FFBE", LUCIELLE_30_085R);
	}

	private static CardData kingBackup() {
		return makeJobCard("King Tycoon", "Wind", "Backup", "King");
	}

	@Test
	void luciellesAlternateCostIsOneActiveKingOfAnyCardType() {
		CardData lucielle = lucielle30();
		List<DullForwardCost> costs = lucielle.altDullCosts();
		assertEquals(1, costs.size());
		assertEquals(1, costs.get(0).count());
		assertEquals("King", costs.get(0).job(), "the Job runs to \"you control\" when no type follows it");
		assertEquals("Character", costs.get(0).cardType());
		assertNull(costs.get(0).element());
		assertTrue(lucielle.altCpElements().isEmpty(), "instead of paying the CP cost: no CP at all");
		assertTrue(lucielle.fieldAbilities().isEmpty(), "a cost, not a field ability");
		assertEquals(1, lucielle.actionAbilities().size(), "her 《Dull》 ability is read beside it");
	}

	@Test
	void anActiveKingOnEitherRowPaysForLucielle() {
		MainWindow forward = new MainWindow();
		placeP1Forward(forward, makeJobCard("Roghza Ovis", "Lightning", "Forward", "King"));
		assertTrue(forward.canPayAltDullCost(lucielle30()));

		MainWindow backup = new MainWindow();
		TestCards.placeP1Backup(backup, kingBackup());
		assertTrue(backup.canPayAltDullCost(lucielle30()), "no type is printed, so a King Backup counts");
	}

	@Test
	void aDullKingOrAnotherJobDoesNotPayForLucielle() {
		assertFalse(new MainWindow().canPayAltDullCost(lucielle30()), "no King at all");

		MainWindow dull = new MainWindow();
		TestCards.placeP1Backup(dull, kingBackup());
		dull.p1BackupStates[0] = CardState.DULL;
		assertFalse(dull.canPayAltDullCost(lucielle30()), "the cost names an active King");

		MainWindow offJob = new MainWindow();
		placeP1Forward(offJob, makeJobCard("Nyx", "Lightning", "Forward", "Kingsglaive"));
		TestCards.placeP1Backup(offJob, makeJobCard("Sarah", "Light", "Backup", "Princess"));
		assertFalse(offJob.canPayAltDullCost(lucielle30()), "a Kingsglaive is not a King");
	}

	@Test
	void lucielleIsAffordableWithAKingAndNoCp() {
		MainWindow mw = new MainWindow();
		assertFalse(mw.costs.canAffordAltCost(lucielle30(), -1));
		TestCards.placeP1Backup(mw, kingBackup());
		assertTrue(mw.costs.canAffordAltCost(lucielle30(), -1));
	}

	@Test
	void luciellesAlternateCastDullsTheKingAndPlaysHer() {
		MainWindow mw = new MainWindow();
		TestCards.placeP1Backup(mw, kingBackup());
		CardData lucielle = lucielle30();
		mw.gameState.getIdentity().put(lucielle, true);
		mw.gameState.getP1Hand().add(lucielle);

		mw.executeAltPlay(true, lucielle, 0,
				new AltPayment(0, List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP)),
						List.of(), List.of(), List.of()),
				List.of(), List.of(), Map.of(), null, false);

		assertTrue(mw.p1ForwardCards.contains(lucielle));
		assertEquals(CardState.DULL, mw.p1BackupStates[0], "the King paid for her");
		assertTrue(mw.gameState.getP1Hand().isEmpty());
	}

	@Test
	void anOpponentsLucielleDullsTheKingOnTheRowThePaymentNames() {
		// Slot 0 is a Forward on one row and the King on the other: the payment carries the row.
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Bystander", "Fire", 2, 5000));
		TestCards.placeP2Backup(mw, kingBackup());
		CardData lucielle = lucielle30();
		mw.gameState.getIdentity().put(lucielle, false);
		mw.gameState.getP2Hand().add(lucielle);

		AltPayment paid = new AltPayment(0, List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP)),
				List.of(), List.of(), List.of());
		inboundOnly(mw).onActionReceived(RemoteOpponent.playCardAction(lucielle, 0, List.of(),
				List.of(), Map.of(), List.of(), Map.of(), paid));

		assertEquals(CardState.DULL, mw.p2BackupStates[0]);
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "the Forward in slot 0 was not the payment");
		assertTrue(mw.p2ForwardCards.contains(lucielle));
	}

	// =========================================================================================
	// 30-111H Gau: "You can dull 1 active Wind Monster you control and 1 active Earth Monster you
	// control (instead of paying the CP cost) to cast Gau." (Board behaviour.) Nine 13-123L's two
	// clauses, paid off the Monster row.
	// =========================================================================================

	private static final String GAU_30_111H_ALT_COST = "You can dull 1 active Wind Monster you control and 1 active "
			+ "Earth Monster you control (instead of paying the CP cost) to cast Gau.";

	private static CardData gau30() {
		return dealt("Gau", "Wind/Earth", "Forward", 5, 8000, "Wild Child", "VI", GAU_30_111H_ALT_COST);
	}

	private static CardData p1Monster(MainWindow mw, String name, String element) {
		CardData monster = TestCards.makeMonster(name, element, 2);
		TestCards.placeP1Monster(mw, monster);
		return monster;
	}

	@Test
	void gausAlternateCostIsAWindMonsterAndAnEarthMonster() {
		List<DullForwardCost> costs = gau30().altDullCosts();
		assertEquals(2, costs.size(), "one clause per Element");
		assertEquals("Wind", costs.get(0).element());
		assertEquals("Earth", costs.get(1).element());
		assertTrue(costs.stream().allMatch(c -> c.count() == 1 && "Monster".equals(c.cardType())));
		assertTrue(gau30().altCpElements().isEmpty(), "instead of paying the CP cost: no CP at all");
	}

	@Test
	void gauNeedsAnActiveMonsterOfEachElement() {
		MainWindow both = new MainWindow();
		p1Monster(both, "Ahriman", "Wind");
		p1Monster(both, "Goblin", "Earth");
		assertTrue(both.canPayAltDullCost(gau30()));

		MainWindow windOnly = new MainWindow();
		p1Monster(windOnly, "Ahriman", "Wind");
		p1Monster(windOnly, "Zu", "Wind");
		assertFalse(windOnly.canPayAltDullCost(gau30()), "two Wind Monsters leave the Earth clause unpaid");

		MainWindow earthForward = new MainWindow();
		p1Monster(earthForward, "Ahriman", "Wind");
		placeP1Forward(earthForward, makeForward("Golem", "Earth", 3, 7000));
		assertFalse(earthForward.canPayAltDullCost(gau30()), "an Earth Forward is not an Earth Monster");

		MainWindow dull = new MainWindow();
		p1Monster(dull, "Ahriman", "Wind");
		p1Monster(dull, "Goblin", "Earth");
		dull.p1MonsterStates.set(1, CardState.DULL);
		assertFalse(dull.canPayAltDullCost(gau30()), "the cost names active Monsters");
	}

	@Test
	void oneWindEarthMonsterCannotPayBothOfGausClauses() {
		MainWindow mw = new MainWindow();
		p1Monster(mw, "Chimera", "Wind/Earth");
		assertFalse(mw.canPayAltDullCost(gau30()), "it matches either clause, but it can only be dulled once");

		p1Monster(mw, "Ahriman", "Wind");
		assertTrue(mw.canPayAltDullCost(gau30()), "the Wind Monster frees it for Earth");
	}

	@Test
	void gausAlternateCastDullsBothMonstersAndPlaysHim() {
		MainWindow mw = new MainWindow();
		p1Monster(mw, "Ahriman", "Wind");
		p1Monster(mw, "Goblin", "Earth");
		CardData gau = gau30();
		mw.gameState.getIdentity().put(gau, true);
		mw.gameState.getP1Hand().add(gau);

		mw.executeAltPlay(true, gau, 0, new AltPayment(0, List.of(
						new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER),
						new ForwardTarget(true, 1, ForwardTarget.CardZone.MONSTER)),
						List.of(), List.of(), List.of()),
				List.of(), List.of(), Map.of(), null, false);

		assertTrue(mw.p1ForwardCards.contains(gau));
		assertEquals(List.of(CardState.DULL, CardState.DULL), mw.p1MonsterStates);
	}

	@Test
	void anOpponentsGauDullsTheMonstersOnTheirOwnRow() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Bystander", "Fire", 2, 5000));
		for (CardData m : List.of(TestCards.makeMonster("Ahriman", "Wind", 2), TestCards.makeMonster("Goblin", "Earth", 2))) {
			mw.gameState.getIdentity().put(m, false);
			mw.placeP2CardInMonsterZone(m);
		}
		CardData gau = gau30();
		mw.gameState.getIdentity().put(gau, false);
		mw.gameState.getP2Hand().add(gau);

		AltPayment paid = new AltPayment(0, List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER),
				new ForwardTarget(true, 1, ForwardTarget.CardZone.MONSTER)), List.of(), List.of(), List.of());
		inboundOnly(mw).onActionReceived(RemoteOpponent.playCardAction(gau, 0, List.of(),
				List.of(), Map.of(), List.of(), Map.of(), paid));

		assertEquals(List.of(CardState.DULL, CardState.DULL), mw.p2MonsterStates);
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "the Forward in slot 0 was not the payment");
		assertTrue(mw.p2ForwardCards.contains(gau));
	}

	// =========================================================================================
	// 30-081R Don Tonberry: "If Don Tonberry has received 20000 damage or more, put Don Tonberry
	// into the Break Zone." (Board behaviour.) Read with the rest of his text: he becomes a 5000
	// Forward for a turn, and at Damage 5 cannot be broken, so the cap is what ends him then.
	//
	// The cap is a rule-process check (MainWindow.sweepSelfDamageCaps), run with the break sweep,
	// so it applies whichever row holds him and whatever put the damage there.
	// =========================================================================================

	private static final String DON_TONBERRY_30_081R = "If Don Tonberry has received 20000 damage or more, "
			+ "put Don Tonberry into the Break Zone.[[br]]《0》: Until the end of the turn, Don Tonberry also "
			+ "becomes a Forward with 5000 power. You can only use this ability once per turn.[[br]]"
			+ "Damage 5 -- Don Tonberry cannot be broken.";

	/** Don Tonberry on P1's field acting as a 5000 Forward, with {@code damage} cards in P1's Damage Zone. */
	private static CardData donActingAsAForward(MainWindow mw, int damage) {
		CardData don = dealt("Don Tonberry", "Lightning", "Monster", 2, 5000, "Tonberry", "XIII", DON_TONBERRY_30_081R);
		TestCards.placeP1Monster(mw, don);
		mw.p1MonsterTempForwardPower.put(don, 5000);
		for (int i = 0; i < damage; i++) mw.gameState.getP1DamageZone().add(makeForward("Dmg " + i, "Fire", 1, 1000));
		return don;
	}

	@Test
	void donsCapIsReadOnlyWhenTheSentenceNamesHim() {
		String cap = "If Don Tonberry has received 20000 damage or more, put Don Tonberry into the Break Zone.";
		assertEquals(20000, CardData.parseSelfDamageCapPut(cap, "Don Tonberry"));
		assertEquals(-1, CardData.parseSelfDamageCapPut(cap, "Tonberry"), "a cap on some other card");
	}

	@Test
	void atDamageFiveDonKeepsLethalDamageUntilTheCap() {
		MainWindow mw = new MainWindow();
		CardData don = donActingAsAForward(mw, 5);

		mw.applyDamageToMonster(true, 0, 6000, false);
		assertTrue(mw.p1MonsterCards.contains(don), "cannot be broken at Damage 5");
		assertEquals(6000, mw.p1MonsterDamage.get(0), "and the damage stays on him");

		mw.applyDamageToMonster(true, 0, 14000, false);
		assertFalse(mw.p1MonsterCards.contains(don), "20000 received");
		assertTrue(mw.gameState.getP1BreakZone().contains(don));
	}

	@Test
	void atDamageFiveABreakEffectCannotTouchDonEither() {
		MainWindow mw = new MainWindow();
		CardData don = donActingAsAForward(mw, 5);
		mw.buildGameContext(false).breakTarget(new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER));
		assertTrue(mw.p1MonsterCards.contains(don));
	}

	@Test
	void belowDamageFiveDonBreaksAsAnyForwardWould() {
		MainWindow mw = new MainWindow();
		CardData don = donActingAsAForward(mw, 4);
		mw.applyDamageToMonster(true, 0, 5000, false);
		assertFalse(mw.p1MonsterCards.contains(don));
		assertTrue(mw.gameState.getP1BreakZone().contains(don));
	}

	// =========================================================================================
	// "Cannot be broken" in battle. (Board behaviour.) Every combat resolver asks
	// MainWindow.combatBlowBreaks, so a Forward that cannot be broken keeps its battle damage until
	// the end of the turn rather than being broken by it — and, since it was not broken, a First
	// Strike against it still takes the return blow.
	// =========================================================================================

	@Test
	void aCannotBeBrokenBlockerSurvivesLethalBattleDamage() {
		MainWindow mw = new MainWindow();
		CardData attacker = makeForward("Attacker", "Fire", 4, 8000);                       // P2
		CardData wall = makeForwardWithTraits("Wall", "Earth", 5000,
				Set.of(CardData.Trait.CANNOT_BE_BROKEN));                                      // P1
		placeDamagedP2Forward(mw, attacker, 0);
		placeDamagedP1Forward(mw, wall, 0);

		mw.resolveCombat(attacker, false, 0, wall, true, 0);

		assertEquals(List.of(wall), mw.p1ForwardCards);
		assertEquals(8000, mw.p1ForwardDamage.get(0), "the damage stays on it");
		assertEquals(5000, mw.p2ForwardDamage.get(0), "and it strikes back");
	}

	@Test
	void aFirstStrikeAgainstACannotBeBrokenBlockerStillTakesTheReturnBlow() {
		MainWindow mw = new MainWindow();
		CardData striker = makeForwardWithTraits("Striker", "Water", 8000,
				Set.of(CardData.Trait.FIRST_STRIKE));                                          // P1
		CardData wall = makeForwardWithTraits("Wall", "Earth", 5000,
				Set.of(CardData.Trait.CANNOT_BE_BROKEN));                                      // P2
		placeDamagedP1Forward(mw, striker, 0);
		placeDamagedP2Forward(mw, wall, 0);

		mw.resolveCombat(striker, true, 0, wall, false, 0);

		assertEquals(List.of(wall), mw.p2ForwardCards);
		assertEquals(5000, mw.p1ForwardDamage.get(0), "the first strike broke nothing");
	}

	// =========================================================================================
	// 30-001H Auron: "You can discard 2 Category X cards (instead of paying the CP cost) to cast
	// Auron." (Board behaviour.) King 9-010R's discard cost, named by Category and two cards long.
	// =========================================================================================

	private static CardData auron30() {
		return dealt("Auron", "Fire", "Backup", 5, 0, "Guardian", "X",
				"You can discard 2 Category X cards (instead of paying the CP cost) to cast Auron.");
	}

	private static CardData toP1Hand(MainWindow mw, CardData card) {
		mw.gameState.getIdentity().put(card, true);
		mw.gameState.getP1Hand().add(card);
		return card;
	}

	@Test
	void auronsCostIsTwoCategoryXCards() {
		MainWindow mw = new MainWindow();
		CardData auron = toP1Hand(mw, auron30());
		List<MainWindow.FieldDiscardCastEntry> grants = mw.findDiscardCastGrants(auron, true);
		assertEquals(1, grants.size());
		assertEquals(2, grants.get(0).count());
		assertEquals("Category X", grants.get(0).label());
	}

	@Test
	void auronCountsOnlyOtherCategoryXCardsInHand() {
		MainWindow mw = new MainWindow();
		CardData auron = toP1Hand(mw, auron30());
		toP1Hand(mw, categoryCard("Wakka", "Water", "Forward", 3, "X"));
		toP1Hand(mw, categoryCard("Vaan", "Wind", "Forward", 3, "XII"));
		MainWindow.FieldDiscardCastEntry grant = mw.findDiscardCastGrants(auron, true).get(0);
		assertEquals(List.of(1), mw.discardCastEligible(grant, 0),
				"Auron is Category X himself, but he is the card being cast");

		toP1Hand(mw, categoryCard("Lulu", "Ice", "Forward", 3, "X"));
		assertEquals(List.of(1, 3), mw.discardCastEligible(grant, 0));
	}

	@Test
	void auronsTwoDiscardsPayForHimOutright() {
		MainWindow mw = new MainWindow();
		CardData wakka = toP1Hand(mw, categoryCard("Wakka", "Water", "Forward", 3, "X"));
		CardData auron = toP1Hand(mw, auron30());
		CardData vaan  = toP1Hand(mw, categoryCard("Vaan", "Wind", "Forward", 3, "XII"));
		CardData lulu  = toP1Hand(mw, categoryCard("Lulu", "Ice", "Forward", 3, "X"));

		mw.discardThenCastFree(auron, 1, List.of(0, 3));

		assertTrue(Arrays.asList(mw.p1BackupCards).contains(auron), "cast with no CP paid");
		assertEquals(List.of(vaan), mw.gameState.getP1Hand());
		assertTrue(mw.gameState.getP1BreakZone().containsAll(List.of(wakka, lulu)));
	}

	// =========================================================================================
	// 30-034L Locke: "If your opponent discards any number of cards due to your Summons or
	// abilities, your opponent randomly discards that number of cards instead." (Board behaviour.)
	// A replacement on which cards go: the count stands, the choice — the opponent's or the
	// controller's own — becomes a roll.
	// =========================================================================================

	private static CardData locke30() {
		return dealt("Locke", "Ice", "Forward", 4, 8000, "Treasure Hunter", "VI",
				"If your opponent discards any number of cards due to your Summons or abilities, your opponent "
				+ "randomly discards that number of cards instead.");
	}

	/** {@code n} cards in P2's hand. */
	private static void p2HandOf(MainWindow mw, int n) {
		for (int i = 0; i < n; i++) {
			CardData c = makeForward("P2 Hand " + i, "Fire", 2 + i, 5000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
	}

	@Test
	void withLockeTheOpponentsDiscardIsRandom() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, locke30());
		p2HandOf(mw, 4);

		mw.buildGameContext(true).forceOpponentDiscard(2);

		assertEquals(2, mw.gameState.getP2Hand().size(), "the count stands");
		assertEquals(2, mw.gameState.getP2BreakZone().size());
		assertTrue(mw.gameLogText().contains("(at random, Locke)"));
		assertTrue(mw.turn(true).causedOpponentDiscardThisTurn, "still a discard your ability caused");
	}

	@Test
	void withoutLockeTheOpponentStillChooses() {
		MainWindow mw = new MainWindow();
		p2HandOf(mw, 4);
		mw.buildGameContext(true).forceOpponentDiscard(1);
		assertEquals(3, mw.gameState.getP2Hand().size());
		assertFalse(mw.gameLogText().contains("at random"));
	}

	@Test
	void aSelectionFromTheirHandBecomesRandomToo() {
		// "Select 1 card in your opponent's hand. Your opponent discards it." is still your opponent
		// discarding due to your ability — no dialog opens, because nobody chooses.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, locke30());
		p2HandOf(mw, 3);

		mw.buildGameContext(true).selectFromOpponentHandAndDiscard(1, null, "card");

		assertEquals(2, mw.gameState.getP2Hand().size());
		assertTrue(mw.gameLogText().contains("(at random, Locke)"));
	}

	@Test
	void lockeDoesNotChangeTheDiscardsYourOpponentMakesYouTake() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, locke30());
		CardData only = makeForward("Only", "Fire", 2, 5000);
		toP1Hand(mw, only);

		mw.buildGameContext(false).forceOpponentDiscard(1);

		assertTrue(mw.gameState.getP1BreakZone().contains(only));
		assertFalse(mw.gameLogText().contains("at random"), "\"your opponent\" — Locke's controller is not");
	}

	// =========================================================================================
	// 30-060H Daisy: "If a Category FFBE Forward you control other than Daisy is dealt damage, the
	// damage is dealt to Daisy instead." (Board behaviour.) Daisy 18-060H's redirect, narrowed to
	// a Category.
	// =========================================================================================

	@Test
	void daisyTakesOnlyHerCategoryFfbeAlliesDamage() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, categoryCard("Rain", "Fire", "Forward", 3, "FFBE"));          // idx 0
		placeP1Forward(mw, makeForward("Outsider", "Fire", 3, 7000));                     // idx 1
		placeP1Forward(mw, dealt("Daisy", "Earth", "Forward", 2, 5000, "Actress of Wohlstok", "FFBE",
				"If a Category FFBE Forward you control other than Daisy is dealt damage, the damage is dealt to "
				+ "Daisy instead."));                                                       // idx 2

		mw.applyDamageToForward(true, 0, 3000, true, false);
		assertEquals(0, mw.p1ForwardDamage.get(0));
		assertEquals(3000, mw.p1ForwardDamage.get(2), "Daisy took it");

		mw.applyDamageToForward(true, 1, 2000, true, false);
		assertEquals(2000, mw.p1ForwardDamage.get(1), "not Category FFBE");
		assertEquals(3000, mw.p1ForwardDamage.get(2));
	}

	// =========================================================================================
	// 30-094R Midgardsormr: "If Midgardsormr is dealt damage by Elements other than Ice, reduce the
	// damage by 3000 instead." (Board behaviour.) Ozma 5-124H's "by a Dark card", turned around:
	// any route, judged on the dealer's current Elements.
	// =========================================================================================

	private static final String MIDGARDSORMR_REDUCTION =
			"If Midgardsormr is dealt damage by Elements other than Ice, reduce the damage by 3000 instead.";

	/** Midgardsormr on P1's field acting as an 8000 Forward, hit for 5000 by an ability of {@code dealer}. */
	private static int midgardsormrTakes(CardData dealer) {
		MainWindow mw = new MainWindow();
		CardData mid = dealt("Midgardsormr", "Water", "Monster", 2, 8000, "Giant Serpent", "VII", MIDGARDSORMR_REDUCTION);
		TestCards.placeP1Monster(mw, mid);
		mw.p1MonsterTempForwardPower.put(mid, 8000);
		mw.currentAbilitySource = dealer;
		mw.currentAbilitySourceIsP1 = false;
		mw.applyDamageToMonster(true, 0, 5000, false);
		return mw.p1MonsterDamage.get(0);
	}

	@Test
	void midgardsormrShrugsOffAllButIce() {
		assertEquals(2000, midgardsormrTakes(makeForward("Fire Mage", "Fire", 3, 7000)));
		assertEquals(5000, midgardsormrTakes(makeForward("Ice Mage", "Ice", 3, 7000)), "Ice is the exception");
		assertEquals(2000, midgardsormrTakes(makeForward("Frost Flame", "Fire/Ice", 3, 7000)),
				"a Fire/Ice dealer is of an Element other than Ice");
	}

	@Test
	void midgardsormrsReductionCoversBattleDamage() {
		// The same sentence on a Forward, to put it in a battle: the clause names what dealt the
		// damage, not how, so a Forward's blow is in scope.
		MainWindow mw = new MainWindow();
		CardData attacker = makeForward("Attacker", "Fire", 4, 8000);                     // P2
		CardData mid = makeTextCard("Midgardsormr", "Water", "Forward", 2, 9000, null, MIDGARDSORMR_REDUCTION); // P1
		placeDamagedP2Forward(mw, attacker, 0);
		placeDamagedP1Forward(mw, mid, 0);

		mw.resolveCombat(attacker, false, 0, mid, true, 0);

		assertEquals(5000, mw.p1ForwardDamage.get(0), "8000 reduced by 3000");
	}

	// =========================================================================================
	// "If [condition], [Monster] also becomes a Forward with N power." (Board behaviour.) The
	// conditions beyond "you control N or more Monsters", read as an IfControlBoost's are
	// (MainWindow.printedPromotionHolds): 30-094R Midgardsormr's removed cards, 30-020R Omega's
	// damage, 14-017H Mom Bomb's Fire Backups, 29-003R Chimera's Backups, 30-004R Scorpion
	// Sentinel's lone stand.
	// =========================================================================================

	private static final String MIDGARDSORMR_30_094R = "If any cards you own are removed from the game, "
			+ "Midgardsormr also becomes a Forward with 8000 power.[[br]]" + MIDGARDSORMR_REDUCTION
			+ "[[br]]When Midgardsormr attacks, choose 1 Forward opponent controls. It loses 3000 power until "
			+ "the end of the turn.";

	/** {@code text}'s Monster on P1's field, built as the database builds it. */
	private static MainWindow p1Monster(String name, String element, int cost, int power, String text) {
		MainWindow mw = new MainWindow();
		TestCards.placeP1Monster(mw, dealt(name, element, "Monster", cost, power, null, null, text));
		return mw;
	}

	/** A plain card owned by {@code isP1}, filed in its removed-from-game zone. */
	private static void removeOwnedCard(MainWindow mw, boolean isP1) {
		CardData gone = makeForward("Gone", "Fire", 2, 5000);
		mw.gameState.getIdentity().put(gone, isP1);
		mw.gameState.addToPermanentRfp(gone);
	}

	@Test
	void midgardsormrBecomesAForwardOnceACardItsControllerOwnsIsRemoved() {
		MainWindow mw = p1Monster("Midgardsormr", "Water", 2, 8000, MIDGARDSORMR_30_094R);
		assertFalse(mw.isP1MonsterTemporarilyForward(0), "nothing removed");

		removeOwnedCard(mw, false);
		assertFalse(mw.isP1MonsterTemporarilyForward(0), "cards you own: the opponent's do not count");

		removeOwnedCard(mw, true);
		assertTrue(mw.isP1MonsterTemporarilyForward(0));
		assertEquals(8000, mw.p1MonsterForwardPower(0));
	}

	@Test
	void midgardsormrCountsAWarpedCardAsRemoved() {
		MainWindow mw = p1Monster("Midgardsormr", "Water", 2, 8000, MIDGARDSORMR_30_094R);
		CardData warped = makeForward("Warped", "Fire", 2, 5000);
		mw.gameState.getIdentity().put(warped, true);
		mw.gameState.addToP1WarpZone(warped, 2);

		assertTrue(mw.isP1MonsterTemporarilyForward(0), "a card in the Warp zone is removed from the game");
	}

	@Test
	void omegaBecomesAForwardOnceEitherPlayerHasFivePointsOfDamage() {
		MainWindow mw = p1Monster("Omega", "Ice", 2, 10000, "If either player has received 5 points of damage "
				+ "or more, Omega also becomes a Forward with 10000 power.");
		for (int i = 0; i < 4; i++) mw.gameState.getP1DamageZone().add(makeForward("D" + i, "Fire", 2, 5000));
		assertFalse(mw.isP1MonsterTemporarilyForward(0), "4 points");

		for (int i = 0; i < 5; i++) mw.gameState.getP2DamageZone().add(makeForward("E" + i, "Fire", 2, 5000));
		assertTrue(mw.isP1MonsterTemporarilyForward(0), "either player: the opponent's 5 count");
		assertEquals(10000, mw.p1MonsterForwardPower(0));
	}

	@Test
	void momBombBecomesAForwardWithThreeFireBackups() {
		MainWindow mw = p1Monster("Mom Bomb", "Fire", 2, 8000, "If you control 3 or more Fire Backups, Mom Bomb "
				+ "also becomes a Forward with 8000 power.");
		TestCards.placeP1Backup(mw, TestCards.makeBackup("Fire 1", "Fire", 2));
		TestCards.placeP1Backup(mw, TestCards.makeBackup("Fire 2", "Fire", 2));
		TestCards.placeP1Backup(mw, TestCards.makeBackup("Ice", "Ice", 2));
		assertFalse(mw.isP1MonsterTemporarilyForward(0), "two Fire Backups and an Ice one");

		TestCards.placeP1Backup(mw, TestCards.makeBackup("Fire 3", "Fire", 2));
		assertTrue(mw.isP1MonsterTemporarilyForward(0));
	}

	@Test
	void chimeraBecomesAForwardWithFiveBackups() {
		MainWindow mw = p1Monster("Chimera", "Fire", 3, 8000, "If you control 5 or more Backups, Chimera also "
				+ "becomes a Forward with 8000 power.");
		for (int i = 0; i < 4; i++) TestCards.placeP1Backup(mw, TestCards.makeBackup("B" + i, "Water", 2));
		assertFalse(mw.isP1MonsterTemporarilyForward(0));

		TestCards.placeP1Backup(mw, TestCards.makeBackup("B4", "Water", 2));
		assertTrue(mw.isP1MonsterTemporarilyForward(0));
	}

	@Test
	void scorpionSentinelBecomesAForwardOnlyWithNoOtherForward() {
		MainWindow mw = p1Monster("Scorpion Sentinel", "Fire", 2, 9000, "If you don't control a Forward other "
				+ "than Scorpion Sentinel, Scorpion Sentinel also becomes a Forward with 9000 power.");
		placeP2Forward(mw, makeForward("Theirs", "Fire", 3, 7000));
		assertTrue(mw.isP1MonsterTemporarilyForward(0), "the opponent's Forward is not one you control");

		placeP1Forward(mw, makeForward("Mine", "Fire", 3, 7000));
		assertFalse(mw.isP1MonsterTemporarilyForward(0));
	}

	private static final String SCORPION_SENTINEL_30_004R = "If you don't control a Forward other than "
			+ "Scorpion Sentinel, Scorpion Sentinel also becomes a Forward with 9000 power.";

	@Test
	void scorpionSentinelCountsAMonsterPromotedByItsOwnText() {
		MainWindow mw = p1Monster("Scorpion Sentinel", "Fire", 2, 9000, SCORPION_SENTINEL_30_004R);
		TestCards.placeP1Monster(mw, dealt("Gogmagog", "Earth", "Monster", 3, 9000, null, null,
				"If you control 2 or more Monsters, Gogmagog also becomes a Forward with 9000 power."));
		assertTrue(mw.isP1MonsterTemporarilyForward(1), "two Monsters: Gogmagog is a Forward");
		assertFalse(mw.isP1MonsterTemporarilyForward(0), "so Scorpion Sentinel does not stand alone");
	}

	@Test
	void scorpionSentinelCountsAMonsterOrBackupMadeAForwardByAnEffect() {
		MainWindow mw = p1Monster("Scorpion Sentinel", "Fire", 2, 9000, SCORPION_SENTINEL_30_004R);
		CardData bat = dealt("Bat", "Fire", "Monster", 1, 0, null, null, "");
		TestCards.placeP1Monster(mw, bat);
		assertTrue(mw.isP1MonsterTemporarilyForward(0), "a Monster is not a Forward");

		mw.p1MonsterTempForwardPower.put(bat, 5000);
		assertFalse(mw.isP1MonsterTemporarilyForward(0), "until something makes it one");

		mw.p1MonsterTempForwardPower.remove(bat);
		CardData ally = TestCards.makeBackup("Ally", "Fire", 2);
		TestCards.placeP1Backup(mw, ally);
		assertTrue(mw.isP1MonsterTemporarilyForward(0), "nor is a Backup");
		mw.p1BackupTempForwardPower.put(ally, 5000);
		assertFalse(mw.isP1MonsterTemporarilyForward(0));
	}

	@Test
	void kainLosesHisBoostBesideAMonsterActingAsAForward() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, dealt("Kain", "Water", "Forward", 3, 7000, "Dragoon", "IV",
				"If you don't control a Forward other than Kain, Kain gains +1000 power and Haste."));
		CardData bat = dealt("Bat", "Fire", "Monster", 1, 0, null, null, "");
		TestCards.placeP1Monster(mw, bat);
		assertEquals(8000, mw.effectiveP1ForwardPower(0), "a Monster is not a Forward");

		mw.p1MonsterTempForwardPower.put(bat, 5000);
		assertEquals(7000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void twoLoneStandPromotionsDoNotAskEachOtherForever() {
		MainWindow mw = p1Monster("Scorpion Sentinel", "Fire", 2, 9000, SCORPION_SENTINEL_30_004R);
		TestCards.placeP1Monster(mw, dealt("Sentry", "Fire", "Monster", 2, 9000, null, null,
				"If you don't control a Forward other than Sentry, Sentry also becomes a Forward with 9000 power."));
		assertDoesNotThrow(() -> mw.isP1MonsterTemporarilyForward(0));
		assertDoesNotThrow(() -> mw.isP1MonsterTemporarilyForward(1));
	}

	@Test
	void anUnreadPromotionConditionLeavesTheMonsterAMonster() {
		CardData odd = dealt("Odd", "Fire", "Monster", 2, 8000, null, null,
				"If the moon is full, Odd also becomes a Forward with 8000 power.");
		assertNull(odd.becomeForwardAbility(), "promoted without its condition it would always be a Forward");
	}

	// =========================================================================================
	// 30-052R Ardbert: "If 10 or more cards you own are removed from the game, Ardbert gains +4000
	// power." 24-006C Clive: "If any Job Eikon or Job Dominant you own are removed from the game, Clive
	// gains +4000 power and Brave." (Board behaviour.) IfControlBoosts on a zone count.
	// =========================================================================================

	@Test
	void ardbertGainsPowerOnceTenCardsHisControllerOwnsAreRemoved() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, dealt("Ardbert", "Earth", "Forward", 2, 5000, "Warrior", "XIV",
				"If 10 or more cards you own are removed from the game, Ardbert gains +4000 power."));
		for (int i = 0; i < 10; i++) removeOwnedCard(mw, false);
		for (int i = 0; i < 9; i++) removeOwnedCard(mw, true);
		assertEquals(5000, mw.effectiveP1ForwardPower(0), "9 of his own; the opponent's 10 do not count");

		removeOwnedCard(mw, true);
		assertEquals(9000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void cliveGainsPowerAndBraveWithARemovedEikonOrDominant() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, dealt("Clive", "Fire", "Forward", 2, 5000, "Dominant", "XVI",
				"If any Job Eikon or Job Dominant you own are removed from the game, Clive gains +4000 power "
				+ "and Brave."));
		removeOwnedCard(mw, true);
		assertEquals(5000, mw.effectiveP1ForwardPower(0), "a card of neither Job");
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));

		CardData dominant = makeJobCard("Joshua", "Fire", "Forward", "Dominant");
		mw.gameState.getIdentity().put(dominant, true);
		mw.gameState.addToPermanentRfp(dominant);
		assertEquals(9000, mw.effectiveP1ForwardPower(0), "a Job Dominant is either Job");
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
	}

	// =========================================================================================
	// 30-096L Yuna: "If you control 2 or more Job Guardian Forwards, Yuna cannot be broken."
	// (Board behaviour.) An IfControlBoost whose whole grant is the shield.
	// =========================================================================================

	private static MainWindow yunaBesideGuardians(int guardians) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, dealt("Yuna", "Water", "Forward", 5, 7000, "Summoner", "X",
				"If you control 2 or more Job Guardian Forwards, Yuna cannot be broken."));
		for (int i = 0; i < guardians; i++) placeP1Forward(mw, makeJobCard("Guardian " + i, "Water", "Forward", "Guardian"));
		return mw;
	}

	@Test
	void yunaCannotBeBrokenBesideTwoGuardians() {
		MainWindow mw = yunaBesideGuardians(2);
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN));

		mw.buildGameContext(false).breakTarget(fwd(true, 0));
		mw.applyDamageToForward(true, 0, 9000, true, false);

		assertTrue(mw.p1ForwardCards.get(0).name().equals("Yuna"), "neither the break nor lethal damage");
		assertEquals(9000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void oneGuardianIsNotEnough() {
		MainWindow mw = yunaBesideGuardians(1);
		assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN));
		mw.buildGameContext(false).breakTarget(fwd(true, 0));
		assertTrue(mw.p1ForwardCards.stream().noneMatch(c -> c.name().equals("Yuna")));
	}

	// =========================================================================================
	// A Backup or Monster acting as a Forward is a Forward for the field's grants. (Board
	// behaviour.) A grant to "the Forwards you control" used to test the printed type, so it passed
	// over both; and a Backup's trait lookup read none of the field's grants at all.
	// =========================================================================================

	private static final String RALLY_PLUS_1000 = "The Forwards you control gain +1000 power.";
	private static final String RALLY_HASTE     = "The Forwards you control gain Haste.";

	/** A Backup in P1's first slot that an effect has made a 5000 Forward. */
	private static CardData backupActingAsForward(MainWindow mw) {
		CardData b = TestCards.makeBackup("Stand-in", "Fire", 2);
		TestCards.placeP1Backup(mw, b);
		mw.p1BackupTempForwardPower.put(b, 5000);
		return b;
	}

	@Test
	void aGrantToYourForwardsReachesABackupActingAsOne() {
		MainWindow mw = new MainWindow();
		backupActingAsForward(mw);
		placeP1Forward(mw, dealt("Rally", "Fire", "Forward", 3, 7000, null, null, RALLY_PLUS_1000));
		placeP1Forward(mw, dealt("Hurry", "Fire", "Forward", 3, 7000, null, null, RALLY_HASTE));

		assertEquals(6000, mw.p1BackupForwardPower(0));
		assertTrue(mw.effectiveBackupHasTrait(true, 0, CardData.Trait.HASTE));
	}

	@Test
	void anOrdinaryBackupIsStillNotAForward() {
		MainWindow mw = new MainWindow();
		TestCards.placeP1Backup(mw, TestCards.makeBackup("Plain", "Fire", 2));
		placeP1Forward(mw, dealt("Hurry", "Fire", "Forward", 3, 7000, null, null, RALLY_HASTE));
		assertFalse(mw.effectiveBackupHasTrait(true, 0, CardData.Trait.HASTE));
	}

	@Test
	void aMonsterActingAsAForwardTakesTheBoostToo() {
		MainWindow mw = new MainWindow();
		CardData mon = TestCards.makeMonster("Beast", "Fire", 2);
		TestCards.placeP1Monster(mw, mon);
		mw.p1MonsterTempForwardPower.put(mon, 5000);
		placeP1Forward(mw, dealt("Rally", "Fire", "Forward", 3, 7000, null, null, RALLY_PLUS_1000));
		assertEquals(6000, mw.p1MonsterForwardPower(0));
	}

	// =========================================================================================
	// "Other than [its own name]" means the card printing it. (Board behaviour.) The same-name rule
	// keeps a second copy off the field almost always, so the difference shows with a Multicard —
	// 18-087C False Hero, 2-112C Fleeting Flash, 2-020C Imitation Liegeman — where by name each copy
	// left the other out as well as itself.
	// =========================================================================================


	private static CardData fleetingFlash() {
		return manikinMulticard("Fleeting Flash", "Lightning", 4, 6000,
				"If you control a Job Manikin other than Fleeting Flash, Fleeting Flash gains +2000 power.");
	}

	@Test
	void twoFalseHeroesEachBoostTheOther() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, falseHero());
		placeP1Forward(mw, falseHero());
		assertEquals(9000, mw.effectiveP1ForwardPower(0));
		assertEquals(9000, mw.effectiveP1ForwardPower(1));
	}

	@Test
	void falseHeroStillLeavesHimselfOut() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, falseHero());
		placeP1Forward(mw, makeJobCard("Manikin", "Water", "Forward", "Manikin"));
		assertEquals(7000, mw.effectiveP1ForwardPower(0));
		assertEquals(9000, mw.effectiveP1ForwardPower(1));
	}

	@Test
	void twoFleetingFlashesSatisfyEachOtherAndBoostOnlyThemselves() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, fleetingFlash());
		assertEquals(6000, mw.effectiveP1ForwardPower(0), "alone, it is not a Manikin other than itself");

		placeP1Forward(mw, fleetingFlash());
		assertEquals(8000, mw.effectiveP1ForwardPower(0), "+2000 once — its own boost, not the other's too");
		assertEquals(8000, mw.effectiveP1ForwardPower(1));
	}

	@Test
	void anAbilitysOtherThanClauseReadsItsOwnCard() {
		MainWindow mw = new MainWindow();
		CardData first  = manikinMulticard("Imitation Liegeman", "Fire", 3, 6000, "");
		CardData second = manikinMulticard("Imitation Liegeman", "Fire", 3, 6000, "");
		placeP1Forward(mw, first);
		placeP1Forward(mw, second);
		ControlCondition manikin = CardData.parseControlCondition("a Job Manikin");

		assertTrue(mw.controlConditionMetExcluding(manikin, "Imitation Liegeman", true, first),
				"the other copy is a Job Manikin other than this one");
		assertFalse(mw.controlConditionMetExcluding(manikin, "Imitation Liegeman", true, null),
				"read by name, as when the printer is unknown");
	}

	// =========================================================================================
	// "Of power N or less / or more" reads power as it is now. (Board behaviour.)
	// =========================================================================================

	@Test
	void aPowerFilterReadsTheForwardsCurrentPower() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Boosted", "Fire", 3, 5000));    // idx 0
		placeP1Forward(mw, makeForward("Weakened", "Fire", 3, 7000));   // idx 1
		GameContext mine = mw.buildGameContext(true);
		mine.boostTarget(fwd(true, 0), 3000, EnumSet.noneOf(CardData.Trait.class));
		mine.boostTarget(fwd(true, 1), -3000, EnumSet.noneOf(CardData.Trait.class));

		ActionResolver.parse("Choose 1 Forward of power 5000 or less. Deal it 1000 damage.", null)
				.accept(mw.buildGameContext(false));

		assertEquals(0, mw.p1ForwardDamage.get(0), "printed 5000, but 8000 now");
		assertEquals(1000, mw.p1ForwardDamage.get(1), "printed 7000, but 4000 now");
	}

	// =========================================================================================
	// 17-127H Engelbert: "Choose 1 Forward. It gains "If this Forward is dealt damage by your
	// opponent's abilities, the damage becomes 0 instead." until the end of the turn." (Board
	// behaviour.) Its own shield now, rather than White Mage 30-091C's any-player one.
	// =========================================================================================

	private static final String ENGELBERT_SHIELD = "Choose 1 Forward. It gains \"If this Forward is dealt "
			+ "damage by your opponent's abilities, the damage becomes 0 instead.\" until the end of the turn.";

	@Test
	void engelbertGrantsTheOpponentScopedShield() {
		ForwardTarget t = fwd(true, 0);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));

		ActionResolver.parse(ENGELBERT_SHIELD, makeForward("Engelbert", "Light", 5, 9000)).accept(ctx);

		verify(ctx).shieldOpponentAbilityOnlyDamage(t);
		verify(ctx, never()).shieldAbilityOnlyDamage(any());
	}

	@Test
	void theShieldStopsOnlyItsControllersOpponent() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Shielded", "Light", 3, 9000));
		mw.buildGameContext(true).shieldOpponentAbilityOnlyDamage(fwd(true, 0));

		mw.currentAbilitySource = makeForward("Theirs", "Fire", 3, 7000);
		mw.currentAbilitySourceIsP1 = false;
		mw.applyDamageToForward(true, 0, 3000, true, false);
		assertEquals(0, mw.p1ForwardDamage.get(0), "your opponent's ability");

		mw.currentAbilitySource = makeForward("Mine", "Fire", 3, 7000);
		mw.currentAbilitySourceIsP1 = true;
		mw.applyDamageToForward(true, 0, 3000, true, false);
		assertEquals(3000, mw.p1ForwardDamage.get(0), "its own controller's ability still lands");
	}

	// =========================================================================================
	// 30-011R Blank's removed-from-deck trigger, through the two replacements that take a card
	// straight from a deck to the removed zone. (Board behaviour.)
	// =========================================================================================

	private static final String ACE_BZ_REPLACEMENT =
			"If a card is put into your Break Zone in any situation, remove it from the game instead.";

	/** Records which deck each card the listener hears about was removed from. */
	private static List<Boolean> listenForDeckRemovals(MainWindow mw) {
		List<Boolean> decks = new ArrayList<>();
		mw.gameState.setRemovedFromDeckListener((c, p1) -> decks.add(p1));
		return decks;
	}

	@Test
	void aMillTheOwnersAceRemovesInsteadIsARemovalFromTheDeck() {
		MainWindow mw = new MainWindow();
		List<Boolean> decks = listenForDeckRemovals(mw);
		placeP1Forward(mw, dealt("Ace", "Fire", "Forward", 3, 7000, null, null, ACE_BZ_REPLACEMENT));
		fillP1Deck(mw, 3);

		mw.buildGameContext(false).opponentMillCards(1);

		assertEquals(List.of(true), decks, "out of P1's deck");
		assertEquals(1, mw.gameState.getP1PermanentRfp().size());
		assertTrue(mw.gameState.getP1BreakZone().isEmpty());
	}

	@Test
	void anOrdinaryMillIsNotARemoval() {
		MainWindow mw = new MainWindow();
		List<Boolean> decks = listenForDeckRemovals(mw);
		fillP1Deck(mw, 3);
		mw.buildGameContext(false).opponentMillCards(1);
		assertTrue(decks.isEmpty());
		assertEquals(1, mw.gameState.getP1BreakZone().size());
	}

	@Test
	void aCardPlayedFromTheDeckIntoAlhanalemIsRemovedFromTheDeck() {
		MainWindow mw = new MainWindow();
		List<Boolean> decks = listenForDeckRemovals(mw);
		mw.turn(true).oppFieldEntryBecomesRfg = true;                 // P1 used 18-018R Alhanalem
		CardData card = makeForward("Off the Deck", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(card, false);
		mw.currentAbilitySource = makeForward("P2 Source", "Fire", 3, 7000);
		mw.currentAbilitySourceIsP1 = false;
		mw.entryOrigin.put(card, MainWindow.EntryOrigin.DECK);

		assertTrue(mw.fieldEntryBecomesRfg(card, false));
		assertEquals(List.of(false), decks, "out of P2's deck");
	}

	@Test
	void oneComingFromTheBreakZoneIsRemovedButNotFromADeck() {
		MainWindow mw = new MainWindow();
		List<Boolean> decks = listenForDeckRemovals(mw);
		mw.turn(true).oppFieldEntryBecomesRfg = true;
		CardData card = makeForward("Off the Break Zone", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(card, false);
		mw.currentAbilitySource = makeForward("P2 Source", "Fire", 3, 7000);
		mw.currentAbilitySourceIsP1 = false;
		mw.entryOrigin.put(card, MainWindow.EntryOrigin.BREAK_ZONE);

		assertTrue(mw.fieldEntryBecomesRfg(card, false));
		assertTrue(decks.isEmpty());
		assertTrue(mw.gameState.getP2PermanentRfp().contains(card));
	}

	// =========================================================================================
	// The AI takes a discard-to-cast cost when it cannot raise the CP. (Board behaviour.)
	// =========================================================================================

	private static CardData toP2Hand(MainWindow mw, CardData card) {
		mw.gameState.getIdentity().put(card, false);
		mw.gameState.getP2Hand().add(card);
		return card;
	}

	@Test
	void theAiPicksItsDiscardsFromTheCardsTheCostNames() {
		MainWindow mw = new MainWindow();
		CardData king = toP2Hand(mw, makeTextCard("King", "Fire", "Forward", 5, 8000, null, KING_9_010R_ALT_COST));
		toP2Hand(mw, makeForward("Outsider", "Fire", 3, 7000));
		toP2Hand(mw, makeJobCard("Cadet", "Fire", "Forward", "Class Zero Cadet"));

		assertEquals(List.of(2), new ComputerPlayer(mw).p2PlanDiscardCast(king, 0));
	}

	@Test
	void theAiHasNoDiscardCastWithoutTheCards() {
		MainWindow mw = new MainWindow();
		CardData king = toP2Hand(mw, makeTextCard("King", "Fire", "Forward", 5, 8000, null, KING_9_010R_ALT_COST));
		toP2Hand(mw, makeForward("Outsider", "Fire", 3, 7000));
		assertNull(new ComputerPlayer(mw).p2PlanDiscardCast(king, 0));
	}

	@Test
	void theP2SeatsDiscardCastPaysAndPlays() {
		MainWindow mw = new MainWindow();
		CardData cadet = toP2Hand(mw, makeJobCard("Cadet", "Fire", "Forward", "Class Zero Cadet"));
		CardData king  = toP2Hand(mw, makeTextCard("King", "Fire", "Forward", 5, 8000, null, KING_9_010R_ALT_COST));
		CardData other = toP2Hand(mw, makeForward("Outsider", "Fire", 3, 7000));

		mw.discardThenCastFree(false, king, 1, List.of(0));

		assertTrue(mw.p2ForwardCards.contains(king));
		assertEquals(List.of(other), mw.gameState.getP2Hand());
		assertTrue(mw.gameState.getP2BreakZone().contains(cadet));
	}

	// =========================================================================================
	// "Put from the deck into the Break Zone" triggers fire wherever a deck card lands there, and
	// only if it does. (Board behaviour.) MainWindow.addToBreakZoneFromDeck is the one route every
	// mill, look and reveal takes, so 10-050C Thief, 22-084R Fujin, 29-043R Aerith and 12-074H Argy
	// hear all of them — and none of a card 15-127H Ace removes from the game instead.
	// =========================================================================================

	/** Thief on P2's field, watching P1's deck. */
	private static MainWindow thiefWatchingP1sDeck() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeTextCard("Thief", "Wind", "Forward", 2, 5000, "Thief", THIEF_10_050C));
		fillP1Deck(mw, 3);
		return mw;
	}

	@Test
	void aMillOfTheOpposingDeckTriggersThief() {
		MainWindow mw = thiefWatchingP1sDeck();
		mw.buildGameContext(false).opponentMillCards(1);
		resolveStack(mw);
		assertEquals(7000, mw.effectiveP2ForwardPower(0));
	}

	@Test
	void aCardAceRemovesInsteadTriggersNothing() {
		MainWindow mw = thiefWatchingP1sDeck();
		placeP1Forward(mw, dealt("Ace", "Fire", "Forward", 3, 7000, null, null, ACE_BZ_REPLACEMENT));

		mw.buildGameContext(false).opponentMillCards(1);
		resolveStack(mw);

		assertEquals(5000, mw.effectiveP2ForwardPower(0), "the card never reached the Break Zone");
		assertEquals(1, mw.gameState.getP1PermanentRfp().size());
	}

	@Test
	void aMillOutsideMillTopTriggersThiefToo() {
		// "Put the top card of your deck into the Break Zone. If it is not a Forward, cancel …" —
		// a mill that fired no "from the deck" trigger at all before it shared the route.
		MainWindow mw = thiefWatchingP1sDeck();
		mw.buildGameContext(true).millTopDeckCancelChosenIfNotType("Forward");
		resolveStack(mw);
		assertEquals(7000, mw.effectiveP2ForwardPower(0));
	}

	@Test
	void aRevealedCardSentToTheBreakZoneTriggersThief() {
		// What a look or reveal does with the cards it sends to the Break Zone.
		MainWindow mw = thiefWatchingP1sDeck();
		CardData revealed = mw.gameState.getP1MainDeck().pollFirst();
		mw.addToBreakZoneFromDeck(revealed);
		resolveStack(mw);
		assertEquals(7000, mw.effectiveP2ForwardPower(0));
		assertTrue(mw.gameState.getP1BreakZone().contains(revealed));
	}

	// =========================================================================================
	// 30-036L Bismarck, Lord of the Mists: "When Bismarck, Lord of the Mists enters the field,
	// choose 1 Character opponent controls. If your opponent controls 4 or more Characters, return
	// it to its owner's hand." and "When a Character is returned from the field to its owner's hand,
	// draw 1 card. This effect will trigger only once per turn." (Board behaviour.) On P2's side so
	// the AI does the choosing.
	// =========================================================================================

	private static final String BISMARCK_30_036L = "When Bismarck, Lord of the Mists enters the field, choose 1 "
			+ "Character opponent controls. If your opponent controls 4 or more Characters, return it to its "
			+ "owner's hand.[[br]]When a Character is returned from the field to its owner's hand, draw 1 card. "
			+ "This effect will trigger only once per turn.";

	/** Bismarck on P2's field, his arrival held back, facing {@code forwards} P1 Forwards and one P1 Backup. */
	private static CardData bismarckFacing(MainWindow mw, int forwards) {
		for (int i = 0; i < 4; i++) {
			CardData c = makeForward("P2 Deck " + i, "Wind", 2, 5000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}
		CardData bismarck = makeTextCard("Bismarck, Lord of the Mists", "Wind", "Forward", 5, 9000, "Primal",
				BISMARCK_30_036L);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, bismarck);
		for (int i = 0; i < forwards; i++) placeP1Forward(mw, makeForward("Mine " + i, "Fire", 3, 7000));
		TestCards.placeP1Backup(mw, TestCards.makeBackup("My Backup", "Fire", 2));
		return bismarck;
	}

	@Test
	void bismarckReturnsAnOpposingCharacterWhenTheyControlFour() {
		MainWindow mw = new MainWindow();
		CardData bismarck = bismarckFacing(mw, 3);                     // 3 Forwards + 1 Backup = 4
		int handBefore = mw.gameState.getP2Hand().size();

		resolveAutoAs(mw, false, bismarck, 0);
		resolveStack(mw);

		assertEquals(1, mw.gameState.getP1Hand().size(), "returned to its owner's hand");
		long left = mw.p1ForwardCards.size() + Arrays.stream(mw.p1BackupCards).filter(Objects::nonNull).count();
		assertEquals(3, left);
		assertEquals(handBefore + 1, mw.gameState.getP2Hand().size(), "and the return draws Bismarck's controller 1");
	}

	@Test
	void bismarckReturnsNothingBelowFour() {
		MainWindow mw = new MainWindow();
		CardData bismarck = bismarckFacing(mw, 2);                     // 2 Forwards + 1 Backup = 3
		int handBefore = mw.gameState.getP2Hand().size();

		resolveAutoAs(mw, false, bismarck, 0);
		resolveStack(mw);

		assertTrue(mw.gameState.getP1Hand().isEmpty(), "3 Characters is short of 4");
		assertEquals(2, mw.p1ForwardCards.size());
		assertEquals(handBefore, mw.gameState.getP2Hand().size(), "nothing returned, nothing drawn");
	}

	@Test
	void bismarcksDrawTriggersOnlyOncePerTurn() {
		MainWindow mw = new MainWindow();
		bismarckFacing(mw, 3);
		int handBefore = mw.gameState.getP2Hand().size();
		GameContext theirs = mw.buildGameContext(false);

		ActionResolver.returnTargetsToOwnersHand(theirs, List.of(fwd(true, 0)));
		resolveStack(mw);
		ActionResolver.returnTargetsToOwnersHand(theirs, List.of(fwd(true, 0)));
		resolveStack(mw);

		assertEquals(2, mw.gameState.getP1Hand().size());
		assertEquals(handBefore + 1, mw.gameState.getP2Hand().size(), "only once per turn");
	}

	// =========================================================================================
	// 30-083H Ravana, Savior of the Gnath: "When a card with EX Burst is put into your opponent's
	// Damage Zone or a Character is put from the field into the Break Zone, activate Ravana,
	// Savior of the Gnath." (Board behaviour.) Two events sharing one effect, read as two abilities
	// (CardData.expandAlternativeTriggers); the first watches the other player's Damage Zone and
	// asks the card that lands there for its EX Burst.
	// =========================================================================================

	private static final String RAVANA_30_083H_ACTIVATE = "When a card with EX Burst is put into your opponent's "
			+ "Damage Zone or a Character is put from the field into the Break Zone, activate Ravana, Savior of the "
			+ "Gnath.";

	/** A dull Ravana on P1's field, with {@code top} on top of P2's deck. */
	private static MainWindow dullRavanaOver(CardData top) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeTextCard("Ravana, Savior of the Gnath", "Lightning", "Forward", 5, 9000, "Primal",
				RAVANA_30_083H_ACTIVATE));
		mw.p1ForwardStates.set(0, CardState.DULL);
		if (top != null) {
			mw.gameState.getIdentity().put(top, false);
			mw.gameState.getP2MainDeck().addFirst(top);
		}
		return mw;
	}

	/** A Forward with the EX Burst mark and no EX Burst effect to resolve. */
	private static CardData exBurstMarked(String name) {
		return MainWindow.buildCardData(new DeckCardDetail(null, name, "Fire", 2, 5000, "Forward",
				false, 0, true, "", false, null, null, null));
	}

	@Test
	void ravanasSentenceIsTwoAbilities() {
		CardData ravana = makeTextCard("Ravana, Savior of the Gnath", "Lightning", "Forward", 5, 9000, "Primal",
				RAVANA_30_083H_ACTIVATE);
		assertEquals(List.of("card into opponent damage zone", "put into break zone"),
				ravana.autoAbilities().stream().map(AutoAbility::trigger).toList());
		assertEquals("a card with EX Burst", ravana.autoAbilities().get(0).triggerCard());
		assertEquals("a Character", ravana.autoAbilities().get(1).triggerCard());
	}

	@Test
	void anExBurstCardInTheOpponentsDamageZoneActivatesRavana() {
		MainWindow mw = dullRavanaOver(exBurstMarked("Burst"));
		mw.p2TakeDamage(null);
		resolveStack(mw);
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0));
	}

	@Test
	void aCardWithoutExBurstDoesNot() {
		MainWindow mw = dullRavanaOver(makeForward("Plain", "Fire", 2, 5000));
		mw.p2TakeDamage(null);
		resolveStack(mw);
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0), "\"a card with EX Burst\"");
	}

	@Test
	void anExBurstCardInHerOwnControllersDamageZoneDoesNot() {
		MainWindow mw = dullRavanaOver(null);
		CardData burst = exBurstMarked("Own Burst");
		mw.gameState.getIdentity().put(burst, true);
		mw.gameState.getP1MainDeck().addFirst(burst);

		mw.p1TakeDamage(null);
		resolveStack(mw);

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0), "\"your opponent's\" Damage Zone");
	}

	@Test
	void aCharacterPutIntoTheBreakZoneFromEitherFieldActivatesRavana() {
		MainWindow mw = dullRavanaOver(null);
		placeP2Forward(mw, makeForward("Theirs", "Fire", 3, 7000));
		mw.buildGameContext(true).breakTarget(fwd(false, 0));
		resolveStack(mw);
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0), "the opponent's Character");

		mw.p1ForwardStates.set(0, CardState.DULL);
		placeP1Forward(mw, makeForward("Mine", "Fire", 3, 7000));
		mw.buildGameContext(false).breakTarget(fwd(true, 1));
		resolveStack(mw);
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0), "and her own side's");
	}

	// The same sideless subject on the other printings that use it — before, every one of them fell
	// through to a card-name comparison and never fired.

	@Test
	void vargasGainsPowerWhenAnotherForwardOnEitherSideIsBroken() {
		// 15-010R Vargas: "When a Forward other than Vargas is put from the field into the Break Zone,
		// Vargas gains +3000 power until the end of the turn."
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeTextCard("Vargas", "Fire", "Forward", 5, 9000, null, "When a Forward other than "
				+ "Vargas is put from the field into the Break Zone, Vargas gains +3000 power until the end of the turn."));
		placeP2Forward(mw, makeForward("Theirs", "Fire", 3, 7000));
		TestCards.placeP2Backup(mw, TestCards.makeBackup("Their Backup", "Fire", 2));

		mw.buildGameContext(true).breakTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP));
		resolveStack(mw);
		assertEquals(9000, mw.effectiveP1ForwardPower(0), "a Backup is not a Forward");

		mw.buildGameContext(true).breakTarget(fwd(false, 0));
		resolveStack(mw);
		assertEquals(12000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void garlandDrawsWhenABackupOnEitherSideIsBroken() {
		// 14-007L Garland: "When a Backup is put from the field into the Break Zone, draw 1 card."
		MainWindow mw = new MainWindow();
		fillP1Deck(mw, 3);
		placeP1Forward(mw, makeTextCard("Garland", "Fire", "Forward", 5, 9000, null,
				"When a Backup is put from the field into the Break Zone, draw 1 card."));
		TestCards.placeP2Backup(mw, TestCards.makeBackup("Their Backup", "Fire", 2));

		mw.buildGameContext(true).breakTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP));
		resolveStack(mw);

		assertEquals(1, mw.gameState.getP1Hand().size());
	}

	// =========================================================================================
	// Monsters whose "During your turn, X also becomes a Forward with 7000 power, …" hands that
	// Forward more than a body — 26-019C Behemoth's Haste, 26-028C Cripshay's First Strike, 26-056C
	// Gorger's block restriction, and the quoted triggers of 26-080C Mandragora, 26-090C Xiphos,
	// 26-116C Malboro and 25-086R Abzu. (Board behaviour.) The rider is part of the promotion and
	// lasts exactly as long: its controller's turn. The "When X deals damage to your opponent, put
	// X into the Break Zone. When you do so, …" the six Opus 26 cards share is checked against the
	// FAQ in OfficialFaqBehaviorTest.
	// =========================================================================================

	private static final String BEHEMOTH_26_019C = "During your turn, Behemoth also becomes a Forward with "
			+ "7000 power, Haste and \"When Behemoth deals damage to your opponent, put Behemoth into the Break "
			+ "Zone. When you do so, choose 1 Forward opponent controls. Deal it 8000 damage.\"";
	private static final String CRIPSHAY_26_028C = "During your turn, Cripshay also becomes a Forward with "
			+ "7000 power, First Strike and \"When Cripshay deals damage to your opponent, put Cripshay into the "
			+ "Break Zone. When you do so, your opponent discards 2 cards.\"";
	private static final String GORGER_26_056C = "During your turn, Gorger also becomes a Forward with 7000 "
			+ "power, \"Gorger cannot be blocked by a Forward of cost 3 or more.\" and \"When Gorger deals damage "
			+ "to your opponent, put Gorger into the Break Zone. When you do so, choose up to 3 Backups. Activate "
			+ "them. Draw 1 card.\"";
	private static final String MANDRAGORA_26_080C = "During your turn, Mandragora also becomes a Forward with "
			+ "7000 power, \"When Mandragora deals damage to a Forward, break it.\" and \"When Mandragora deals "
			+ "damage to your opponent, put Mandragora into the Break Zone. When you do so, choose 1 card in your "
			+ "Break Zone. Add it to your hand.\"";
	private static final String XIPHOS_26_090C = "During your turn, Xiphos also becomes a Forward with 7000 "
			+ "power, \"When Xiphos is blocked, all the Forwards opponent controls lose 3000 power until the end "
			+ "of the turn.\" and \"When Xiphos deals damage to your opponent, put Xiphos into the Break Zone. When "
			+ "you do so, choose 1 Forward of cost 4 or less opponent controls. Break it.\"";
	private static final String MALBORO_26_116C = "During your turn, Malboro also becomes a Forward with 7000 "
			+ "power, \"When Malboro attacks, choose 1 Forward opponent controls. It loses 2000 power until the "
			+ "end of the turn.\" and \"When Malboro deals damage to your opponent, put Malboro into the Break "
			+ "Zone. When you do so, all the Forwards opponent controls lose 4000 power until the end of the turn.\"";
	/** 25-086R Abzu's promotion alone; its other field ability is not what these tests are about. */
	private static final String ABZU_25_086R = "During your turn, Abzu also becomes a Forward with 7000 power "
			+ "and \"When Abzu attacks, choose 1 Forward. It loses 5000 power until the end of the turn.\"";

	@Test
	void behemothHasHasteAndCripshayFirstStrikeOnlyOnTheirControllersTurn() {
		CardData behemoth = riderMonster("Behemoth", "Fire", BEHEMOTH_26_019C);
		MainWindow mine = monsterOnTurnOf(behemoth, false, GameState.Player.P2);
		assertTrue(mine.effectiveMonsterHasTrait(false, 0, CardData.Trait.HASTE));
		assertTrue(mine.p2MonsterCanAttackAsForward(0), "Haste: it attacks the turn it arrives");
		assertFalse(monsterOnTurnOf(behemoth, false, GameState.Player.P1)
				.effectiveMonsterHasTrait(false, 0, CardData.Trait.HASTE), "no Forward, so no Haste");

		CardData plain = riderMonster("Red Cap", "Fire", "During your turn, Red Cap also becomes a Forward with 7000 power.");
		assertFalse(monsterOnTurnOf(plain, false, GameState.Player.P2).p2MonsterCanAttackAsForward(0),
				"a bare promotion hands no Haste");

		CardData cripshay = riderMonster("Cripshay", "Ice", CRIPSHAY_26_028C);
		assertTrue(monsterOnTurnOf(cripshay, true, GameState.Player.P1)
				.effectiveMonsterHasTrait(true, 0, CardData.Trait.FIRST_STRIKE));
		assertFalse(monsterOnTurnOf(cripshay, true, GameState.Player.P2)
				.effectiveMonsterHasTrait(true, 0, CardData.Trait.FIRST_STRIKE));
	}

	@Test
	void gorgerCannotBeBlockedByCostThreeOrMoreWhileItIsAForward() {
		CardData gorger = riderMonster("Gorger", "Wind", GORGER_26_056C);
		MainWindow mw = monsterOnTurnOf(gorger, true, GameState.Player.P1);
		assertTrue(mw.p1AttackerCostFiltersExclude(gorger, 3));
		assertFalse(mw.p1AttackerCostFiltersExclude(gorger, 2));
		assertFalse(monsterOnTurnOf(gorger, true, GameState.Player.P2).p1AttackerCostFiltersExclude(gorger, 3));
	}

	@Test
	void mandragoraBreaksAForwardItDealsDamageToOnItsControllersTurn() {
		CardData mandragora = riderMonster("Mandragora", "Earth", MANDRAGORA_26_080C);
		MainWindow mw = monsterOnTurnOf(mandragora, true, GameState.Player.P1);
		placeP2Forward(mw, makeForward("Victim", "Fire", 2, 9000));
		assertTrue(mw.damageResolver.fireBreaktouchForDamage(mandragora, true, false, 0, 2000));

		MainWindow off = monsterOnTurnOf(mandragora, true, GameState.Player.P2);
		placeP2Forward(off, makeForward("Victim", "Fire", 2, 9000));
		assertFalse(off.damageResolver.fireBreaktouchForDamage(mandragora, true, false, 0, 2000));
	}

	@Test
	void xiphosShrinksEveryOpposingForwardWhenItIsBlocked() {
		CardData xiphos = riderMonster("Xiphos", "Lightning", XIPHOS_26_090C);
		MainWindow mw = monsterOnTurnOf(xiphos, false, GameState.Player.P2);
		placeP1Forward(mw, makeForward("A", "Fire", 3, 7000));
		placeP1Forward(mw, makeForward("B", "Fire", 3, 5000));

		mw.autoAbilityTriggers.triggerAutoAbilitiesForIsBlocked(xiphos, false);
		resolveStack(mw);

		assertEquals(4000, mw.effectiveP1ForwardPower(0));
		assertEquals(2000, mw.effectiveP1ForwardPower(1));
	}

	@Test
	void malboroAndAbzuShrinkAForwardWhenTheyAttack() {
		CardData malboro = riderMonster("Malboro", "Water", MALBORO_26_116C);
		MainWindow mw = monsterOnTurnOf(malboro, false, GameState.Player.P2);
		placeP1Forward(mw, makeForward("A", "Fire", 3, 7000));
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(malboro, false);
		resolveStack(mw);
		assertEquals(5000, mw.effectiveP1ForwardPower(0));

		CardData abzu = riderMonster("Abzu", "Water", ABZU_25_086R);
		MainWindow mw2 = monsterOnTurnOf(abzu, false, GameState.Player.P2);
		placeP1Forward(mw2, makeForward("A", "Fire", 3, 9000));
		mw2.autoAbilityTriggers.triggerAutoAbilitiesForAttack(abzu, false);
		resolveStack(mw2);
		assertEquals(4000, mw2.effectiveP1ForwardPower(0));
	}

	@Test
	void theRiderGoesWithThePromotionAndWithTheMonstersAbilities() {
		CardData behemoth = riderMonster("Behemoth", "Fire", BEHEMOTH_26_019C);
		assertTrue(behemoth.autoAbilities().isEmpty(), "the quoted trigger is not one Behemoth prints outright");

		MainWindow on = monsterOnTurnOf(behemoth, false, GameState.Player.P2);
		assertEquals(1, on.effectiveAutoAbilities(behemoth).size());
		assertTrue(monsterOnTurnOf(behemoth, false, GameState.Player.P1).effectiveAutoAbilities(behemoth).isEmpty(),
				"on the opponent's turn it is no Forward, and the trigger is gone with the body");

		on.lostAbilitiesCards.add(behemoth);
		assertTrue(on.effectiveAutoAbilities(behemoth).isEmpty());
		assertFalse(on.effectiveMonsterHasTrait(false, 0, CardData.Trait.HASTE));
	}

	// =========================================================================================
	// A promotion behind a damage gate is standing only when the sentence opens on the card. One
	// that opens on a cost is an action ability — 16-010H Djinn, 16-038H Byblos, 16-043H Atomos,
	// 16-079H Hades, 16-098H Spectral Keeper and 16-117H Tros all print "Damage 3 -- 《0》: Until the
	// end of the turn, X also becomes a Forward …" — and read as standing, each was a Forward on
	// both turns, unpaid, for as long as its controller held 3 damage. (Board behaviour.)
	// =========================================================================================

	private static final String BYBLOS_16_038H = "Damage 3 -- 《0》: Until the end of the turn, Byblos also "
			+ "becomes a Forward with 7000 power and \"When Byblos attacks, your opponent discards 1 card from "
			+ "their hand.\" You can only use this ability once per turn.";

	/** {@code monster} on P1's Monster row on P1's turn, with P1 holding {@code damage} points. */
	private static MainWindow p1MonsterAtDamage(CardData monster, int damage) {
		MainWindow mw = monsterOnTurnOf(monster, true, GameState.Player.P1);
		for (int i = 0; i < damage; i++) mw.gameState.getP1DamageZone().add(makeForward("D" + i, "Fire", 1, 1000));
		return mw;
	}

	@Test
	void aDamageGatedActionAbilityIsNoStandingPromotion() {
		CardData byblos = riderMonster("Byblos", "Wind", BYBLOS_16_038H);
		assertNull(byblos.becomeForwardAbility());
		assertFalse(p1MonsterAtDamage(byblos, 3).isP1MonsterTemporarilyForward(0),
				"at Damage 3 it can pay for the promotion; it does not have it for free");
	}

	@Test
	void aDamageGatedStandingPromotionStillHolds() {
		CardData ironGiant = riderMonster("Iron Giant", "Fire",
				"Damage 3 -- Iron Giant also becomes a Forward with 7000 power.");
		CardData.BecomeForwardAbility bfa = ironGiant.becomeForwardAbility();
		assertNotNull(bfa);
		assertEquals(3, bfa.damageThreshold());
		assertFalse(p1MonsterAtDamage(ironGiant, 2).isP1MonsterTemporarilyForward(0));
		assertTrue(p1MonsterAtDamage(ironGiant, 3).isP1MonsterTemporarilyForward(0));
	}

	@Test
	void byblosBecomesAForwardWhenItsAbilityIsPaidFor() {
		CardData byblos = riderMonster("Byblos", "Wind", BYBLOS_16_038H);
		MainWindow mw = p1MonsterAtDamage(byblos, 3);
		Consumer<GameContext> effect = ActionResolver.parse(
				"Until the end of the turn, Byblos also becomes a Forward with 7000 power and \"When Byblos "
				+ "attacks, your opponent discards 1 card from their hand.\"", byblos);
		assertNotNull(effect);
		effect.accept(mw.buildGameContext(true));
		assertTrue(mw.isP1MonsterTemporarilyForward(0));
		assertEquals(7000, mw.p1MonsterForwardPower(0));
	}

	// =========================================================================================
	// 6-030C Militesi Coeurl: "《0》: Until the end of the turn, Militesi Coeurl also becomes a
	// Forward with 5000 power and "When Militesi Coeurl attacks, choose 1 Forward. Dull it." You can
	// only use this ability once per turn."
	//
	// The "choose" is the granted trigger's, made when the Coeurl attacks. Read as the ability's own,
	// it was asked for as the ability was used, and with no Forward to choose the whole ability was
	// cancelled (rule 11.11.2), so the Coeurl never became a Forward. The trigger itself ran where it
	// fired instead of going on the Stack. (Board behaviour.)
	// =========================================================================================

	private static final String MILITESI_COEURL_6_030C = "《0》: Until the end of the turn, Militesi Coeurl also "
			+ "becomes a Forward with 5000 power and \"When Militesi Coeurl attacks, choose 1 Forward. Dull it.\" "
			+ "You can only use this ability once per turn.";

	private static CardData militesiCoeurl() {
		return dealt("Militesi Coeurl", "Ice", "Monster", 3, 0, "Lesser Coeurl", "TYPE-0", MILITESI_COEURL_6_030C);
	}

	/** Uses the Coeurl's ability for {@code isP1} as the board's button does: paid, then onto the Stack. */
	private static void useCoeurl(MainWindow mw, CardData coeurl, boolean isP1) {
		mw.autoAbilityTriggers.showActionAbilityPaymentDialog(coeurl.actionAbilities().get(0), coeurl, () -> {}, isP1);
	}

	// With no opponent seated, P2 passes on P1's entry at once, so P1's use resolves before the call
	// returns. Its Stack-time choice is asked of chooseForStack directly.

	@Test
	void militesiCoeurlBecomesAForwardWithNoForwardOnTheBoard() {
		CardData coeurl = militesiCoeurl();
		MainWindow mw = monsterOnTurnOf(coeurl, true, GameState.Player.P1);

		useCoeurl(mw, coeurl, true);
		resolveStack(mw);

		assertTrue(mw.isP1MonsterTemporarilyForward(0), "nothing to choose is no reason to cancel it");
		assertEquals(5000, mw.p1MonsterForwardPower(0));
	}

	@Test
	void militesiCoeurlChoosesNothingAsItIsUsed() {
		CardData coeurl = militesiCoeurl();
		MainWindow mw = monsterOnTurnOf(coeurl, true, GameState.Player.P1);
		placeP2Forward(mw, makeForward("Theirs", "Fire", 3, 7000));

		ActionResolver.StackChoices choices = ActionResolver.chooseForStack(
				coeurl.actionAbilities().get(0).effectText(), coeurl, 0, mw.buildGameContext(true));
		assertNull(choices.targets(), "the Forward is chosen by the granted trigger when the Coeurl attacks, not now");

		useCoeurl(mw, coeurl, true);
		resolveStack(mw);
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "nothing is dulled until it attacks");
		assertTrue(mw.isP1MonsterTemporarilyForward(0));
	}

	@Test
	void militesiCoeurlsAttackPutsItsDullOnTheStack() {
		CardData coeurl = militesiCoeurl();
		MainWindow mw = monsterOnTurnOf(coeurl, false, GameState.Player.P2);
		placeP1Forward(mw, makeForward("Mine", "Fire", 3, 7000));
		useCoeurl(mw, coeurl, false);
		resolveStack(mw);
		assertTrue(mw.isP2MonsterTemporarilyForward(0));
		assertEquals(5000, mw.p2MonsterForwardPower(0));

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(coeurl, false);
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0),
				"an auto ability goes on the Stack, where it can be answered, rather than resolving as it fires");
		StackEntry trigger = mw.gameState.peekStack();
		assertNotNull(trigger);
		assertSame(coeurl, trigger.source());
		assertEquals("choose 1 Forward. Dull it.", trigger.autoAbility().effectText());

		resolveStack(mw);
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0), "the CPU dulls the opponent's Forward");
	}

	@Test
	void militesiCoeurlIsAMonsterAgainOnceTheTurnEnds() {
		CardData coeurl = militesiCoeurl();
		MainWindow mw = monsterOnTurnOf(coeurl, true, GameState.Player.P1);
		useCoeurl(mw, coeurl, true);
		resolveStack(mw);
		assertEquals(1, mw.effectiveAutoAbilities(coeurl).size(), "the Forward carries the granted trigger");

		mw.fireEndOfTurnEffects(true);

		assertFalse(mw.isP1MonsterTemporarilyForward(0), "until the end of the turn");
		assertTrue(mw.effectiveAutoAbilities(coeurl).isEmpty(), "and the trigger goes with the body");
	}

	@Test
	void militesiCoeurlsAbilityIsOncePerTurn() {
		CardData coeurl = militesiCoeurl();
		MainWindow mw = monsterOnTurnOf(coeurl, true, GameState.Player.P1);
		ActionAbility ability = coeurl.actionAbilities().get(0);
		assertTrue(ability.oncePerTurn());
		assertTrue(mw.canActivateAbility(ability, false, CardState.ACTIVE, 0, coeurl, true));

		useCoeurl(mw, coeurl, true);
		resolveStack(mw);

		assertFalse(mw.canActivateAbility(ability, false, CardState.ACTIVE, 0, coeurl, true));
	}

	@Test
	void theCpuUsesMilitesiCoeurlWithNothingToDullAndNoOtherAttacker() {
		CardData coeurl = militesiCoeurl();
		MainWindow mw = monsterOnTurnOf(coeurl, false, GameState.Player.P2);
		ComputerPlayer cpu = new ComputerPlayer(mw);
		assertFalse(cpu.p2HoldsAbility(coeurl.actionAbilities().get(0), coeurl, CardState.ACTIVE, 0),
				"the dull is the granted trigger's: an empty board is where a new attacker is worth most");

		// The gate still holds a dull of the ability's own with no attacker to walk past it.
		placeP1Forward(mw, makeForward("Blocker", "Fire", 3, 7000));
		CardData dadaluma = makeTextCard("Dadaluma", "Earth", "Backup", 3, 0, null, "《Dull》: Choose 1 Forward. Dull it.");
		assertTrue(cpu.p2HoldsAbility(dadaluma.actionAbilities().get(0), dadaluma, CardState.ACTIVE, 0));
	}

	@Test
	void aChoiceInsideAGrantedClauseIsNotMadeAsTheAbilityGoesOnTheStack() {
		CardData coeurl = militesiCoeurl();
		String effect = coeurl.actionAbilities().get(0).effectText();
		assertNull(ActionResolver.targetTextAfterDeclaring(effect, null, coeurl));

		CardData blackMage = makeForward("Black Mage", "Fire", 2, 5000);
		assertNull(ActionResolver.targetTextAfterDeclaring("Until the end of the turn, Black Mage gains +1000 power "
				+ "and \"When Black Mage attacks, choose 1 Forward. Deal it 5000 damage.\"", null, blackMage),
				"21-005C Black Mage's boost chooses nothing either");

		// The opposite case: the ability chooses for itself and hands the grant to what it chose.
		CardData ninja = makeForward("Ninja", "Wind", 2, 5000);
		String outer = "Choose 1 Forward. It gains \"When this Forward attacks, choose 1 Forward. "
				+ "Deal it 5000 damage.\" until the end of the turn.";
		assertEquals(outer, ActionResolver.targetTextAfterDeclaring(outer, null, ninja));
	}

	// =========================================================================================
	// Three more Monsters that become a Forward with a quoted trigger (board behaviour, P2 as the
	// CPU so its picks and its "you may" answers run without a dialog):
	//  - 20-047H Jenova Dreamweaver: the "When you do so" inside her grant was read as her own, so
	//    her promotion was the price and "deal 7000 damage to all the Forwards opponent controls"
	//    ran as she was promoted, every time, without a search.
	//  - 18-089H Echidna: "When Echidna attacks or blocks" was read as a block trigger alone.
	//  - 16-079H Hades: the single-quoted grant inside his came apart, cutting his attack trigger
	//    off at "It gains '" and handing Hades himself "When this Forward is dealt damage, break
	//    this Forward."
	// =========================================================================================


	private static final String ECHIDNA_18_089H = "Discard 1 Summon: Until the end of the turn, Echidna also "
			+ "becomes a Forward with 8000 power and \"When Echidna attacks or blocks, draw 1 card.\" You can only "
			+ "use this ability once per turn.";

	private static final String HADES_16_079H = "Damage 3 -- 《0》: Until the end of the turn, Hades also becomes "
			+ "a Forward with 7000 power and \"When Hades attacks, choose 1 Forward opponent controls. It gains "
			+ "'When this Forward is dealt damage, break this Forward.' until the end of the turn.\" You can only "
			+ "use this ability once per turn.";

	@Test
	void jenovaDreamweaverDealsNoDamageAsSheBecomesAForward() {
		CardData jenova = jenovaDreamweaver();
		MainWindow mw = p2MonsterFacing7000(jenova);
		CardData copy = jenovaDreamweaver();
		mw.gameState.getP2MainDeck().add(copy);

		promoteForP2(mw, jenova);

		assertEquals(7000, mw.p2MonsterForwardPower(0));
		assertEquals(1, mw.p1ForwardCards.size(), "the damage waits for her attack");
		assertEquals(0, mw.p1ForwardDamage.get(0));
		assertTrue(mw.gameState.getP2MainDeck().contains(copy), "and so does the search");
	}

	@Test
	void jenovaDreamweaversAttackRemovesACopyThenDamagesTheirForwards() {
		CardData jenova = jenovaDreamweaver();
		MainWindow mw = p2MonsterFacing7000(jenova);
		CardData copy = jenovaDreamweaver();
		mw.gameState.getP2MainDeck().add(copy);
		promoteForP2(mw, jenova);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(jenova, false);
		assertSame(jenova, mw.gameState.peekStack().source(), "the CPU takes the offer: there is a Forward to hit");
		mw.resolveTopOfStack();

		assertTrue(mw.gameState.getP2RemovedFromGame().stream().anyMatch(c -> c == copy), "the copy is removed");
		assertEquals(1, mw.p1ForwardCards.size(), "\"When you do so\": the damage is its own entry on the Stack");
		assertFalse(mw.gameState.getStack().isEmpty());

		resolveStack(mw);
		assertTrue(mw.p1ForwardCards.isEmpty(), "7000 damage breaks the 7000-power Forward");
	}

	@Test
	void jenovaDreamweaverDamagesNothingWithNoCopyToFind() {
		CardData jenova = jenovaDreamweaver();
		MainWindow mw = p2MonsterFacing7000(jenova);
		promoteForP2(mw, jenova);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(jenova, false);
		resolveStack(mw);

		assertEquals(1, mw.p1ForwardCards.size());
		assertEquals(0, mw.p1ForwardDamage.get(0));
	}

	@Test
	void echidnaDrawsWhenSheAttacksAndWhenSheBlocks() {
		CardData echidna = dealt("Echidna", "Water", "Monster", 2, 0, "Echidna", "IV", ECHIDNA_18_089H);
		MainWindow mw = monsterOnTurnOf(echidna, false, GameState.Player.P2);
		for (int i = 0; i < 4; i++) mw.gameState.getP2MainDeck().add(makeForward("Deck" + i, "Water", 2, 5000));
		promoteForP2(mw, echidna);
		int hand = mw.gameState.getP2Hand().size();

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(echidna, false);
		resolveStack(mw);
		assertEquals(hand + 1, mw.gameState.getP2Hand().size(), "the attack half");

		mw.autoAbilityTriggers.triggerAutoAbilitiesForBlock(echidna, false);
		resolveStack(mw);
		assertEquals(hand + 2, mw.gameState.getP2Hand().size(), "and the block half");
	}

	@Test
	void hadesHandsTheBreakToTheForwardHeChoosesAndKeepsNoneHimself() {
		CardData hades = dealt("Hades", "Earth", "Monster", 2, 0, "Hades", "XIV", HADES_16_079H);
		MainWindow mw = p2MonsterFacing7000(hades);
		CardData mine = mw.p1ForwardCards.get(0);
		promoteForP2(mw, hades);

		List<AutoAbility> granted = mw.effectiveAutoAbilities(hades);
		assertEquals(1, granted.size(), "one trigger, not the inner grant split off as a second: " + granted);
		assertEquals("attacks", granted.get(0).trigger());

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(hades, false);
		resolveStack(mw);

		assertTrue(mw.breakWhenDealtDamageSet.contains(mine), "the Forward he chose breaks when it is dealt damage");
		assertFalse(mw.breakWhenDealtDamageSet.contains(hades));
	}

	// =========================================================================================
	// Opus 30 sweep: abilities that read more than their text allowed. 30-018C Blue Mage's discard
	// waits on an empty hand; 30-032L Roca's menu takes each option once a turn; 30-118H Freya's
	// discount is her own, never one she hands the other Freya from the field.
	// =========================================================================================

	private static final String BLUE_MAGE_30_018C =
			"When Blue Mage enters the field, if you have no cards in your hand, your opponent discards 1 card.";

	@Test
	void blueMageMakesTheOpponentDiscardOnlyFromAnEmptyHand() {
		CardData blueMage = dealt("Blue Mage", "Wind", "Backup", 2, 0, "Standard Unit", "XI", BLUE_MAGE_30_018C);
		String effect = blueMage.autoAbilities().get(0).effectText();
		assertEquals("IfSelfEmptyHand", ActionResolver.matchedPatternName(effect, blueMage));
		Consumer<GameContext> fn = ActionResolver.parse(effect, blueMage);

		GameContext holding = mock(GameContext.class);
		when(holding.yourHandSize()).thenReturn(1);
		fn.accept(holding);
		verify(holding, never()).forceOpponentDiscard(anyInt());

		GameContext empty = mock(GameContext.class);
		when(empty.yourHandSize()).thenReturn(0);
		fn.accept(empty);
		verify(empty).forceOpponentDiscard(1);
	}

	private static final String ROCA_30_032L = "When an Earth Character enters your field, select 1 of the 3 "
			+ "following actions that you have not selected this turn.[[br]]\"Choose 1 dull Forward. Break it.\""
			+ "[[br]]\"Choose up to 2 Characters. Dull them and Freeze them.\"[[br]]\"Choose 1 Character other "
			+ "than Card Name Roca in your Break Zone. Add it to your hand.\"";

	/** A mocked context that keeps Roca's picks the way the turn state does, and always takes the first option offered. */
	private static GameContext rocaContext(CardData roca, List<List<String>> offered) {
		GameContext ctx = mock(GameContext.class);
		Set<String> taken = new HashSet<>();
		when(ctx.menuActionsSelectedThisTurn(roca)).thenAnswer(i -> Set.copyOf(taken));
		doAnswer(i -> taken.addAll(i.getArgument(1))).when(ctx).noteMenuActionsSelectedThisTurn(eq(roca), anyList());
		when(ctx.chooseActions(eq(roca), anyList(), anyInt(), anyBoolean())).thenAnswer(i -> {
			List<String> options = i.getArgument(1);
			offered.add(List.copyOf(options));
			return List.of(options.get(0));
		});
		return ctx;
	}

	@Test
	void rocaOffersOnlyTheActionsSheHasNotSelectedThisTurn() {
		CardData roca = dealt("Roca", "Earth", "Forward", 4, 8000, "Time Mage", "FFBE", ROCA_30_032L);
		String effect = roca.autoAbilities().get(0).effectText();
		Consumer<GameContext> fn = ActionResolver.parse(effect, roca);
		assertNotNull(fn);
		List<List<String>> offered = new ArrayList<>();
		GameContext ctx = rocaContext(roca, offered);

		for (int i = 0; i < 4; i++) fn.accept(ctx);

		assertEquals(3, offered.size(), "the fourth trigger has nothing left to offer, so nothing is asked");
		assertEquals(List.of(3, 2, 1), offered.stream().map(List::size).toList());
		assertFalse(offered.get(1).contains(offered.get(0).get(0)), "the first pick is off the second menu");
		assertFalse(offered.get(2).contains(offered.get(1).get(0)));
	}

	@Test
	void rocaResolvesTheActionSheDeclaredOnTheStackWithoutRecordingItTwice() {
		CardData roca = dealt("Roca", "Earth", "Forward", 4, 8000, "Time Mage", "FFBE", ROCA_30_032L);
		String effect = roca.autoAbilities().get(0).effectText();
		List<List<String>> offered = new ArrayList<>();
		GameContext ctx = rocaContext(roca, offered);

		List<String> declared = ActionResolver.declareForStack(effect, roca, ctx);
		assertEquals(1, declared.size());
		verify(ctx).noteMenuActionsSelectedThisTurn(roca, declared);

		// The resolution is answered from the declaration: the whole menu goes to the context, which
		// returns what was preloaded, and the pick is not noted again.
		when(ctx.hasPreloadedSelectedActions()).thenReturn(true);
		ActionResolver.parse(effect, roca).accept(ctx);
		assertEquals(3, offered.get(1).size());
		verify(ctx, times(1)).noteMenuActionsSelectedThisTurn(eq(roca), anyList());
	}

	@Test
	void eachRocaKeepsHerOwnPicksAndTheTurnClearsThem() {
		MainWindow mw = new MainWindow();
		CardData roca = dealt("Roca", "Earth", "Forward", 4, 8000, "Time Mage", "FFBE", ROCA_30_032L);
		CardData other = dealt("Roca", "Earth", "Forward", 4, 8000, "Time Mage", "FFBE", ROCA_30_032L);
		GameContextImpl ctx = new GameContextImpl(mw, true, false);

		ctx.noteMenuActionsSelectedThisTurn(roca, List.of("Choose 1 dull Forward. Break it."));
		assertEquals(Set.of("Choose 1 dull Forward. Break it."), ctx.menuActionsSelectedThisTurn(roca));
		assertTrue(ctx.menuActionsSelectedThisTurn(other).isEmpty(), "a second copy is its own card");
		assertTrue(new GameContextImpl(mw, false, false).menuActionsSelectedThisTurn(roca).isEmpty(),
				"kept on its controller's side");
	}

	private static final String FREYA_30_118H = "If you control 3 or more Category IX Characters, the cost "
			+ "required to cast Freya is reduced by 3.[[br]]Haste[[br]]When Freya attacks, choose 1 Forward "
			+ "opponent controls. Until the end of the turn, it loses 2000 power for each Category IX Forward "
			+ "you control.";

	@Test
	void freyaDiscountsOnlyHerOwnCastAndOnlyWithThreeCategoryIxCharacters() {
		CardData freya = dealt("Freya", "Lightning", "Forward", 5, 9000, "Dragoon", "IX", FREYA_30_118H);
		assertTrue(freya.fieldCostReductions().isEmpty(), "on the field she discounts nothing");
		assertFalse(freya.selfCostModifiers().isEmpty());

		MainWindow mw = new MainWindow();
		CardData theirs = dealt("Freya", "Lightning", "Forward", 5, 9000, "Dragoon", "IX", FREYA_30_118H);
		placeP2Forward(mw, theirs);
		for (int i = 0; i < 3; i++)
			placeP2Forward(mw, dealt("Nine" + i, "Lightning", "Forward", 2, 5000, null, "IX", ""));
		assertEquals(5, mw.castCostFor(freya, true), "the opponent's Freya and Characters are not yours");
		assertEquals(2, mw.castCostFor(freya, false), "her controller's own Freya, with three IX Characters");

		for (int i = 0; i < 2; i++)
			placeP1Forward(mw, dealt("Mine" + i, "Lightning", "Forward", 2, 5000, null, "IX", ""));
		assertEquals(5, mw.castCostFor(freya, true), "two is short of three");
		placeP1Forward(mw, dealt("Mine2", "Lightning", "Forward", 2, 5000, null, "IX", ""));
		assertEquals(2, mw.castCostFor(freya, true));
	}

	// =========================================================================================
	// Opus 30 sweep: abilities that read less than their text. Attack watchers named by keyword,
	// power or Category (30-022C Glenn, 30-098H Lucia (XIV)); 30-038R Gordon's "2 or more … are
	// activated"; 30-099H Leila's Job cost; 30-046C Firion activating himself; 30-008C Zidane's
	// Category IX rider; 30-031C Mog (XIII-2)'s Category XIII cast; 30-074C Garland's look; 30-007L
	// Jecht answering the opponent's Forward.
	// =========================================================================================

	/** P1's board with three cards in the deck to draw. */
	private static MainWindow p1BoardWithDeck() {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 3; i++) mw.gameState.getP1MainDeck().addLast(makeForward("Deck" + i, "Fire", 1, 1000));
		return mw;
	}

	@Test
	void glennAndLuciaWatchAttackersByKeywordAndPower() {
		CardData glenn = dealt("Glenn", "Fire", "Forward", 3, 7000, "Wutai Interim Government Leader", "VII",
				"First Strike[[br]]When a Forward with First Strike you control attacks, choose 1 Character. "
				+ "Dull it and Freeze it.");
		CardData lucia = dealt("Lucia (XIV)", "Ice", "Forward", 4, 8000, "Temple Knight", "XIV",
				"When a Forward of power 9000 or more you control attacks, draw 1 card.");
		assertEquals("filtered forward attacks", glenn.autoAbilities().get(0).trigger());
		assertEquals("filtered forward attacks", lucia.autoAbilities().get(0).trigger());
	}

	@Test
	void aFirstStrikeWatcherFiresOnlyForAnAttackerWithFirstStrike() {
		MainWindow mw = p1BoardWithDeck();
		CardData watcher = dealt("Watcher", "Fire", "Forward", 3, 7000, null, null,
				"First Strike[[br]]When a Forward with First Strike you control attacks, draw 1 card.");
		CardData plain = dealt("Plain", "Fire", "Forward", 3, 7000, null, null, "");
		placeP1Forward(mw, watcher);
		placeP1Forward(mw, plain);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(plain, true);
		resolveStack(mw);
		assertTrue(mw.gameState.getP1Hand().isEmpty(), "no First Strike, no trigger");

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(watcher, true);
		resolveStack(mw);
		assertEquals(1, mw.gameState.getP1Hand().size(), "Glenn's own attack is a First Strike Forward's");
	}

	@Test
	void aPowerWatcherReadsTheAttackersPowerAsItAttacks() {
		MainWindow mw = p1BoardWithDeck();
		placeP1Forward(mw, dealt("Lucia (XIV)", "Ice", "Forward", 4, 8000, null, null,
				"When a Forward of power 9000 or more you control attacks, draw 1 card."));
		CardData small = dealt("Small", "Ice", "Forward", 2, 5000, null, null, "");
		CardData big = dealt("Big", "Ice", "Forward", 5, 9000, null, null, "");
		placeP1Forward(mw, small);
		placeP1Forward(mw, big);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(small, true);
		resolveStack(mw);
		assertTrue(mw.gameState.getP1Hand().isEmpty());

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(big, true);
		resolveStack(mw);
		assertEquals(1, mw.gameState.getP1Hand().size(), "9000 is \"9000 or more\"");
	}

	@Test
	void aCategoryWatcherFiresForAnAttackerOfThatCategory() {
		CardData reynn = dealt("Reynn", "Wind", "Forward", 3, 7000, null, "WOFF",
				"When a Category WOFF Forward you control attacks, draw 1 card.");
		assertEquals("filtered forward attacks", reynn.autoAbilities().get(0).trigger());
		MainWindow mw = p1BoardWithDeck();
		placeP1Forward(mw, reynn);
		CardData outsider = dealt("Outsider", "Wind", "Forward", 3, 7000, null, "VII", "");
		placeP1Forward(mw, outsider);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(outsider, true);
		resolveStack(mw);
		assertTrue(mw.gameState.getP1Hand().isEmpty());

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(reynn, true);
		resolveStack(mw);
		assertEquals(1, mw.gameState.getP1Hand().size());
	}

	@Test
	void gordonsWatcherFiresAsOneEffectActivatesItsSecondDullCharacter() {
		MainWindow mw = p1BoardWithDeck();
		placeP1Forward(mw, dealt("Gordon", "Wind", "Forward", 4, 8000, "Prince", "II",
				"When 2 or more dull Characters you control are activated due to your Summons or abilities, "
				+ "draw 1 card."));
		for (int i = 0; i < 3; i++) placeP1Forward(mw, dealt("Ally" + i, "Wind", "Forward", 2, 5000, null, null, ""));
		for (int i = 1; i <= 3; i++) mw.p1ForwardStates.set(i, CardState.DULL);
		GameContextImpl ctx = new GameContextImpl(mw, true, false);

		mw.resolutionSerial = mw.nextResolutionSerial();
		ctx.activateTarget(new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD));
		ctx.activateTarget(new ForwardTarget(true, 2, ForwardTarget.CardZone.FORWARD));
		ctx.activateTarget(new ForwardTarget(true, 3, ForwardTarget.CardZone.FORWARD));
		resolveStack(mw);
		assertEquals(1, mw.gameState.getP1Hand().size(), "once for the second, not again for the third");

		mw.p1ForwardStates.set(1, CardState.DULL);
		mw.resolutionSerial = mw.nextResolutionSerial();
		ctx.activateTarget(new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD));
		resolveStack(mw);
		assertEquals(1, mw.gameState.getP1Hand().size(), "one alone is short of 2");
	}

	@Test
	void leilasCostTakesARebelOtherThanLeila() {
		CardData leila = dealt("Leila", "Earth", "Forward", 4, 8000, "Pirate/Rebel", "II",
				"When Leila enters the field, draw 1 card.[[br]]Put 1 Job Rebel other than Leila into the "
				+ "Break Zone: Your opponent selects 1 Forward they control. Put it into the Break Zone. "
				+ "You can only use this ability once per turn.");
		BreakZoneCost cost = leila.actionAbilities().get(0).breakZoneCosts().get(0);
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, leila);
		assertFalse(mw.autoAbilityTriggers.bzCostSatisfied(cost, true), "Leila cannot pay with herself");

		placeP1Forward(mw, dealt("Pirate", "Earth", "Forward", 2, 5000, "Pirate", "II", ""));
		assertFalse(mw.autoAbilityTriggers.bzCostSatisfied(cost, true), "nor with a Forward of another Job");

		placeP1Forward(mw, dealt("Firion", "Fire", "Forward", 3, 7000, "Warrior/Rebel", "II", ""));
		assertTrue(mw.autoAbilityTriggers.bzCostSatisfied(cost, true));
	}

	@Test
	void aJobOrNameCostTakesEitherAndAJobCostTakesTheJob() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, dealt("Ursula", "Fire", "Forward", 3, 7000, "Monk", null, ""));
		BreakZoneCost monk = new BreakZoneCost("", 1, "Job Monk or Card Name Monk other than Ursula");
		BreakZoneCost psicom = new BreakZoneCost("", 1, "Job PSICOM");
		assertFalse(mw.autoAbilityTriggers.bzCostSatisfied(monk, true));
		assertFalse(mw.autoAbilityTriggers.bzCostSatisfied(psicom, true));

		placeP1Forward(mw, dealt("Monk", "Fire", "Forward", 2, 5000, null, null, ""));
		assertTrue(mw.autoAbilityTriggers.bzCostSatisfied(monk, true), "Card Name Monk, with no Job");
		TestCards.placeP1Backup(mw, dealt("Soldier", "Lightning", "Backup", 2, 0, "PSICOM", null, ""));
		assertTrue(mw.autoAbilityTriggers.bzCostSatisfied(psicom, true), "a Backup of the Job");
	}

	@Test
	void firionActivatesTheCharacterHeChoosesAndHimself() {
		MainWindow mw = new MainWindow();
		CardData firion = dealt("Firion", "Fire", "Forward", 3, 7000, "Warrior/Rebel", "PICTLOGICA", "");
		placeP1Forward(mw, firion);
		placeP1Forward(mw, dealt("Ally", "Fire", "Forward", 2, 5000, null, null, ""));
		mw.p1ForwardStates.set(0, CardState.DULL);
		mw.p1ForwardStates.set(1, CardState.DULL);
		Consumer<GameContext> fn = ActionResolver.parse("Choose 1 Character you control. Activate it and Firion.", firion);
		assertNotNull(fn);
		assertNull(ActionResolver.parse("Choose 1 Character you control. Activate it and Firion.",
				dealt("Not Firion", "Fire", "Forward", 3, 7000, null, null, "")), "a name not its own is left unread");

		GameContextImpl ctx = new GameContextImpl(mw, true, false);
		ctx.preloadTargets(List.of(new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD)));
		fn.accept(ctx);
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(1), "the chosen Character");
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0), "and Firion");
	}

	private static final String ZIDANE_30_008C_PAYOFF = "draw 1 card. If the discarded card is a Category IX "
			+ "card, until the end of the turn, Zidane also gains +3000 power and Haste.";

	@Test
	void zidaneGainsPowerAndHasteOnlyForACategoryIxDiscard() {
		CardData zidane = dealt("Zidane", "Wind", "Forward", 2, 5000, "Tantalus Member/Thief", "IX", "");
		Consumer<GameContext> fn = ActionResolver.parse(ZIDANE_30_008C_PAYOFF, zidane);
		assertEquals("EffectThenIfDiscardedCategory", ActionResolver.matchedPatternName(ZIDANE_30_008C_PAYOFF, zidane));

		MainWindow other = p1BoardWithDeck();
		placeP1Forward(other, zidane);
		other.lastDiscardedCard = dealt("Seven", "Fire", "Forward", 2, 5000, null, "VII", "");
		fn.accept(other.buildGameContext(true));
		assertEquals(1, other.gameState.getP1Hand().size(), "the draw is not gated");
		assertEquals(5000, other.effectiveP1ForwardPower(0));

		MainWindow nine = p1BoardWithDeck();
		placeP1Forward(nine, zidane);
		nine.lastDiscardedCard = dealt("Vivi", "Fire", "Forward", 2, 5000, null, "IX", "");
		fn.accept(nine.buildGameContext(true));
		assertEquals(1, nine.gameState.getP1Hand().size());
		assertEquals(8000, nine.effectiveP1ForwardPower(0));
		assertTrue(nine.effectiveP1HasTrait(0, CardData.Trait.HASTE));
	}

	private static final String MOG_30_031C_EFFECT = "Remove the top card of your deck from the game. If it is a "
			+ "Category XIII card, you can cast it at any time you could normally cast it this turn.";

	@Test
	void mogXiii2MakesOnlyACategoryXiiiCardCastable() {
		CardData mog = dealt("Mog (XIII-2)", "Wind", "Backup", 2, 0, "Moogle", "XIII", "");
		Consumer<GameContext> fn = ActionResolver.parse(MOG_30_031C_EFFECT, mog);
		assertNotNull(fn);

		MainWindow mw = new MainWindow();
		CardData serah = dealt("Serah", "Wind", "Forward", 2, 5000, null, "XIII", "");
		CardData other = dealt("Other", "Wind", "Forward", 2, 5000, null, "VII", "");
		mw.gameState.getP1MainDeck().addLast(serah);
		mw.gameState.getP1MainDeck().addLast(other);

		fn.accept(mw.buildGameContext(true));
		assertTrue(mw.gameState.getP1RemovedFromGame().stream().anyMatch(c -> c == serah));
		assertTrue(mw.bzPlayableP1.containsKey(serah), "a Category XIII card can be cast");

		fn.accept(mw.buildGameContext(true));
		assertTrue(mw.gameState.getP1RemovedFromGame().stream().anyMatch(c -> c == other), "removed either way");
		assertFalse(mw.bzPlayableP1.containsKey(other));
	}

	private static final String GARLAND_30_074C_EFFECT = "look at the top 5 cards of your deck. Put 1 card among "
			+ "them into the Break Zone and return the other cards to the bottom of your deck in any order. If the "
			+ "card put into the Break Zone is a Job Princess, draw 1 card.";

	@Test
	void garlandDrawsWhenTheCardHePutsIntoTheBreakZoneIsAPrincess() {
		CardData garland = dealt("Garland", "Fire", "Forward", 3, 7000, "Knight", "I", "");
		Consumer<GameContext> fn = ActionResolver.parse(GARLAND_30_074C_EFFECT, garland);
		assertEquals("LookTopDeckOneToBreakRestBottom", ActionResolver.matchedPatternName(GARLAND_30_074C_EFFECT, garland));

		// P2's, so the CPU decides the look: the top card goes to the Break Zone.
		MainWindow mw = new MainWindow();
		CardData sarah = dealt("Sarah", "Light", "Backup", 2, 0, "Princess", "I", "");
		mw.gameState.getP2MainDeck().addLast(sarah);
		for (int i = 0; i < 6; i++) mw.gameState.getP2MainDeck().addLast(makeForward("Deck" + i, "Fire", 1, 1000));
		fn.accept(mw.buildGameContext(false));
		assertTrue(mw.gameState.getP2BreakZone().contains(sarah));
		assertEquals(1, mw.gameState.getP2Hand().size(), "a Job Princess draws");
		assertEquals(5, mw.gameState.getP2MainDeck().size(), "4 to the bottom, 1 drawn off the top");
		assertNotSame(sarah, mw.gameState.getP2MainDeck().peekLast());

		fn.accept(mw.buildGameContext(false));
		assertEquals(1, mw.gameState.getP2Hand().size(), "anyone else does not");
		assertEquals(2, mw.gameState.getP2BreakZone().size());
	}

	@Test
	void theCpuGarlandPutsAPrincessFromAnywhereInTheFiveIntoTheBreakZone() {
		CardData garland = dealt("Garland", "Fire", "Forward", 3, 7000, "Knight", "I", "");
		Consumer<GameContext> fn = ActionResolver.parse(GARLAND_30_074C_EFFECT, garland);
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 3; i++) mw.gameState.getP2MainDeck().addLast(makeForward("Top" + i, "Fire", 1, 1000));
		CardData sarah = dealt("Sarah", "Light", "Backup", 2, 0, "Princess", "I", "");
		mw.gameState.getP2MainDeck().addLast(sarah);
		for (int i = 0; i < 3; i++) mw.gameState.getP2MainDeck().addLast(makeForward("Deck" + i, "Fire", 1, 1000));

		fn.accept(mw.buildGameContext(false));
		assertEquals(List.of(sarah), mw.gameState.getP2BreakZone(), "the fourth card, not the top one");
		assertEquals(1, mw.gameState.getP2Hand().size(), "and so a draw");
		List<String> deck = mw.gameState.getP2MainDeck().stream().map(CardData::name).toList();
		assertEquals(List.of("Top0", "Top1", "Top2", "Deck0"), deck.subList(deck.size() - 4, deck.size()),
				"the other four go to the bottom in the order they were found");
	}

	@Test
	void jechtDamagesTheOpponentsForwardThatChoseHim() {
		CardData jecht = dealt("Jecht", "Water", "Forward", 5, 9000, "Guardian", "X",
				"When Jecht is chosen by your opponent's ability of a Forward, deal that Forward 10000 damage.");
		assertEquals("chosen by opponent's forward ability", jecht.autoAbilities().get(0).trigger());
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, jecht);
		CardData ally = dealt("Ally", "Water", "Forward", 3, 9000, null, null, "");
		placeP1Forward(mw, ally);
		CardData foe = dealt("Foe", "Fire", "Forward", 3, 9000, null, null, "");
		placeP2Forward(mw, foe);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByAnyone(true, List.of(jecht), false, ally, true);
		resolveStack(mw);
		assertEquals(0, mw.p1ForwardDamage.get(1), "his own Forward's ability is not the opponent's");

		mw.autoAbilityTriggers.triggerAutoAbilitiesForChosenByAnyone(true, List.of(jecht), false, foe, false);
		resolveStack(mw);
		assertTrue(mw.p2ForwardCards.isEmpty(), "10000 damage breaks the 9000-power Forward that chose him");
	}

	// =========================================================================================
	// Opus 29 sweep: 29-067C Krile's two-branch play; 29-082R Kelger's "Card Name Bartz or a Job
	// Dawn Warrior" discount; 29-099H Jed's ability and power loss (27-098L The Emperor prints the
	// same sentence); 29-093L Meia's Wol-only crystal and her Haste for the Forward that entered
	// (26-006C Zack's boost is the same shape); 29-030H Celes's and 8-091H Alba's dull-Forward gate.
	// =========================================================================================

	private static final String KRILE_29_067C = "《Earth》《Dull》, put Krile into the Break Zone: Play 1 Card Name "
			+ "Galuf of cost 6 or less or 1 Earth Forward of cost 4 or less from your hand onto the field. You can "
			+ "only use this ability during your turn.";

	/** Resolves Krile's play for P2, whose choices the CPU makes, with {@code hand} as P2's hand. */
	private static MainWindow krilePlaysFrom(CardData... hand) {
		MainWindow mw = new MainWindow();
		CardData krile = dealt("Krile", "Earth", "Backup", 2, 0, "Warrior of Light", "V", KRILE_29_067C);
		for (CardData card : hand) {
			mw.gameState.getIdentity().put(card, false);
			mw.gameState.getP2Hand().add(card);
		}
		String effect = krile.actionAbilities().get(0).effectText();
		assertEquals("PlayFromHandEither", ActionResolver.matchedPatternName(effect, krile));
		ActionResolver.parse(effect, krile).accept(mw.buildGameContext(false));
		resolveStack(mw);
		return mw;
	}

	@Test
	void krilePlaysAGalufOfCostSixOrLessOrAnEarthForwardOfCostFourOrLess() {
		CardData galuf = dealt("Galuf", "Earth", "Forward", 5, 8000, "Dawn Warrior", "V", "");
		assertSame(galuf, krilePlaysFrom(galuf).p2ForwardCards.get(0), "cost 5 is within the Galuf branch's 6");
		CardData earth = makeForward("Ignis", "Earth", 4, 7000);
		assertSame(earth, krilePlaysFrom(earth).p2ForwardCards.get(0), "the Earth Forward branch");
	}

	@Test
	void krilePlaysNothingThatFitsNeitherBranch() {
		MainWindow mw = krilePlaysFrom(makeForward("Earth Five", "Earth", 5, 8000), makeForward("Fire Two", "Fire", 2, 5000));
		assertTrue(mw.p2ForwardCards.isEmpty());
		assertEquals(2, mw.gameState.getP2Hand().size());
	}

	@Test
	void gekkousJobOrCardNameNinjaStaysOneFilter() {
		assertEquals("PlayFromHand", ActionResolver.matchedPatternName(
				"play 1 Job Ninja or 1 Card Name Ninja of cost 4 or less from your hand onto the field.", null));
	}

	private static final String KELGER_29_082R = "If you control a Card Name Bartz or a Job Dawn Warrior, the cost "
			+ "required to cast Kelger is reduced by 3.[[br]]When Kelger enters the field, gain 《C》. If you control "
			+ "a Job Dawn Warrior other than Kelger, also gain 《C》.";

	@Test
	void kelgerIsDiscountedByACardNameBartzOrAJobDawnWarrior() {
		CardData kelger = dealt("Kelger", "Lightning", "Forward", 3, 6000, "Dawn Warrior", "V", KELGER_29_082R);

		MainWindow neither = new MainWindow();
		placeP1Forward(neither, makeForward("Bystander", "Wind", 2, 5000));
		assertEquals(3, neither.castCostFor(kelger, true));

		MainWindow bartz = new MainWindow();
		placeP1Forward(bartz, makeForward("Bartz", "Wind", 5, 7000));
		assertEquals(0, bartz.castCostFor(kelger, true), "the Card Name half");

		MainWindow galuf = new MainWindow();
		placeP1Forward(galuf, TestCards.makeForwardWithJob("Galuf", "Earth", 5, 8000, "Dawn Warrior"));
		assertEquals(0, galuf.castCostFor(kelger, true), "the Job half");
	}

	private static final String JED_29_099H = "When Jed enters the field, choose 1 Forward opponent controls. If you "
			+ "control a Category SOPFFO Character other than Jed, return it to its owner's hand. Draw 1 card.[[br]]"
			+ "When a Job Ninja or a Card Name Ninja you control attacks, choose 1 Forward opponent controls. Until "
			+ "the end of the turn, it loses all its abilities and 2000 power. ";

	@Test
	void jedsNinjaAttackTakesTheChosenForwardsAbilitiesAndTwoThousandPower() {
		MainWindow mw = new MainWindow();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, dealt("Jed", "Water", "Forward", 4, 8000, "Ninja", "SOPFFO", JED_29_099H));
		CardData ninja = TestCards.makeForwardWithJob("Shinobi", "Water", 2, 5000, "Ninja");
		placeP2Forward(mw, ninja);
		CardData victim = makeTraitForward("Victim", "Fire", 3, 9000, CardData.Trait.BRAVE);
		placeP1Forward(mw, victim);
		assertTrue(mw.effectiveHasTrait(true, 0, CardData.Trait.BRAVE));

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(ninja, false);
		resolveStack(mw);

		assertEquals(7000, mw.effectiveP1ForwardPower(0));
		assertTrue(mw.lostAbilitiesCards.contains(victim));
		assertFalse(mw.effectiveHasTrait(true, 0, CardData.Trait.BRAVE), "its printed Brave goes with its abilities");
	}

	private static final String THE_EMPEROR_27_098L = "When The Emperor is put from the field into the Break Zone, "
			+ "draw 1 card. Then, you may play 1 Card Name The Emperor of cost 5 or less from your hand onto the "
			+ "field.[[br]]《Dull》, put The Emperor into the Break Zone: Choose 1 Forward opponent controls. Until "
			+ "the end of the turn, it loses all its abilities and 8000 power.";

	@Test
	void theEmperorsAbilityLossCarriesItsPowerLoss() {
		MainWindow mw = new MainWindow();
		CardData emperor = dealt("The Emperor", "Water", "Forward", 2, 4000, "Emperor", "MOBIUS", THE_EMPEROR_27_098L);
		placeP1Forward(mw, emperor);
		CardData victim = dealt("Victim", "Fire", "Forward", 5, 10000, null, null, "Haste");
		placeP2Forward(mw, victim);

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(fwd(false, 0)));
		ActionResolver.parse(emperor.actionAbilities().get(0).effectText(), emperor).accept(ctx);

		assertEquals(2000, mw.effectiveP2ForwardPower(0));
		assertTrue(mw.lostAbilitiesCards.contains(victim));
	}

	/** P2's Meia enters with {@code inDeck} the one card in P2's deck; returns P2's crystals after. */
	private static int meiaCrystalsFinding(CardData inDeck) {
		MainWindow mw = new MainWindow();
		mw.gameState.getIdentity().put(inDeck, false);
		mw.gameState.getP2MainDeck().add(inDeck);
		placeP2Forward(mw, meia());
		resolveStack(mw);
		assertEquals(1, mw.gameState.getP2Hand().size());
		assertSame(inDeck, mw.gameState.getP2Hand().get(0), "the search finds it either way");
		return mw.gameState.getP2Crystals();
	}

	@Test
	void meiaGainsACrystalOnlyWhenHerSearchFindsAWol() {
		assertEquals(1, meiaCrystalsFinding(dealt("Wol", "Water", "Forward", 3, 5000, "Viking", "MOBIUS", "")));
		assertEquals(0, meiaCrystalsFinding(
				dealt("Diamond Weapon", "Lightning", "Forward", 5, 9000, "Weapon", "MOBIUS", "")));
	}

	@Test
	void meiaGivesHasteToTheMobiusForwardThatEnteredOncePerTurn() {
		MainWindow mw = new MainWindow();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, meia());
		placeP2Forward(mw, dealt("Wol", "Water", "Forward", 3, 5000, "Viking", "MOBIUS", ""));
		resolveStack(mw);
		assertTrue(mw.effectiveHasTrait(false, 1, CardData.Trait.HASTE), "\"it\" is the Forward that entered");
		assertFalse(mw.effectiveHasTrait(false, 0, CardData.Trait.HASTE), "not Meia");

		placeP2Forward(mw, dealt("Second", "Water", "Forward", 2, 5000, null, "MOBIUS", ""));
		resolveStack(mw);
		assertFalse(mw.effectiveHasTrait(false, 2, CardData.Trait.HASTE), "once per turn");
	}

	@Test
	void zackBoostsTheForwardThatEnteredRatherThanHimself() {
		MainWindow mw = new MainWindow();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP1Forward(mw, dealt("Zack", "Fire", "Forward", 4, 7000, "SOLDIER", "VII",
				"When Zack enters the field, you may play 1 Fire Forward of cost 3 or less from your hand onto the "
				+ "field.[[br]]When a Forward other than Zack enters your field, it gains +2000 power until the end "
				+ "of the turn."));
		placeP1Forward(mw, makeForward("Arrival", "Fire", 2, 5000));
		resolveStack(mw);

		assertEquals(7000, mw.effectiveP1ForwardPower(0));
		assertEquals(7000, mw.effectiveP1ForwardPower(1));
	}

	private static final String CELES_29_030H = "If your opponent controls 2 or more dull Forwards, Celes cannot be "
			+ "chosen by your opponent's Summons or abilities.[[br]]When Celes enters the field, you may play 1 Ice "
			+ "Character of cost 3 or less from your hand onto the field.[[br]]Dull 2 active Forwards: Choose 1 "
			+ "Forward. Dull it.";
	private static final String ALBA_8_091H = "[[ex]]EX BURST[[/]] When Alba enters the field, choose as many Forwards "
			+ "opponent controls as the Job Warrior of Darkness you control. Dull them.[[br]] If your opponent controls 2 "
			+ "or more dull Forwards, Alba gains Haste and \"Alba cannot be chosen by your opponent's Summons or "
			+ "abilities\".";

	/** {@code card} alone on P1's field, facing two P2 Forwards with {@code dull} of them dull and a dull P2 Backup. */
	private static MainWindow facingDullForwards(CardData card, int dull) {
		MainWindow mw = new MainWindow();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP1Forward(mw, card);
		for (int i = 0; i < 2; i++) {
			placeP2Forward(mw, makeForward("Foe" + i, "Fire", 2, 5000));
			if (i < dull) mw.p2ForwardStates.set(i, CardState.DULL);
		}
		TestCards.placeP2Backup(mw, TestCards.makeBackup("Dull Backup", "Fire", 1));
		mw.p2BackupStates[0] = CardState.DULL;
		return mw;
	}

	@Test
	void celesCannotBeChosenByTheOpponentWhileTwoOfTheirForwardsAreDull() {
		CardData celes = dealt("Celes", "Ice", "Forward", 4, 7000, "Rune Knight", "VI", CELES_29_030H);

		MainWindow one = facingDullForwards(celes, 1);
		assertFalse(one.isProtectedFromChoice(celes, true, false, true, null), "a dull Backup is not a dull Forward");
		assertFalse(one.isProtectedFromChoice(celes, true, false, false, null));

		MainWindow two = facingDullForwards(celes, 2);
		assertTrue(two.isProtectedFromChoice(celes, true, false, true, null));
		assertTrue(two.isProtectedFromChoice(celes, true, false, false, null));
		assertFalse(two.isProtectedFromChoice(celes, true, true, false, null), "her own side may still choose her");
	}

	@Test
	void anOpponentsChoosingAbilityPassesOverAShieldedCeles() {
		CardData celes = dealt("Celes", "Ice", "Forward", 4, 7000, "Rune Knight", "VI", CELES_29_030H);
		MainWindow mw = facingDullForwards(celes, 2);

		ActionResolver.parse("Choose 1 Forward opponent controls. Break it.", mw.p2ForwardCards.get(0))
				.accept(mw.buildGameContext(false));

		assertSame(celes, mw.p1ForwardCards.get(0));
	}

	@Test
	void albaGainsHasteAndHerQuotedShieldBehindTheSameGate() {
		CardData alba = dealt("Alba", "Lightning", "Forward", 3, 6000, "Warrior of Darkness", "FFL", ALBA_8_091H);

		MainWindow one = facingDullForwards(alba, 1);
		assertFalse(one.effectiveHasTrait(true, 0, CardData.Trait.HASTE));
		assertFalse(one.isProtectedFromChoice(alba, true, false, false, null));

		MainWindow two = facingDullForwards(alba, 2);
		assertTrue(two.effectiveHasTrait(true, 0, CardData.Trait.HASTE));
		assertTrue(two.isProtectedFromChoice(alba, true, false, true, null));
		assertTrue(two.isProtectedFromChoice(alba, true, false, false, null));
	}

	// =========================================================================================
	// Opus 29 sweep, siblings in other sets: self-cost conditions that name a card type after the
	// card (8-144S Tifa, 9-055C Fran) or the Job (6-019L Firion), and 21-044C Dancer's "or a Card
	// Name", all of which read as one longer name or Job no card has.
	// =========================================================================================

	@Test
	void dancerIsDiscountedByAJobDancerOrACardNameDancer() {
		CardData dancer = dealt("Dancer", "Wind", "Forward", 4, 7000, "Dancer", "XIV",
				"If you control a Job Dancer  or a Card Name Dancer , the cost required to cast Dancer is reduced by "
				+ "2.[[br]]   When Dancer enters the field, choose up to 2 Characters. Activate them.");

		MainWindow neither = new MainWindow();
		placeP1Forward(neither, makeForward("Bystander", "Wind", 2, 5000));
		assertEquals(4, neither.castCostFor(dancer, true));

		MainWindow job = new MainWindow();
		TestCards.placeP1Backup(job, TestCards.makeJobCard("Lyse", "Wind", "Backup", "Dancer"));
		assertEquals(2, job.castCostFor(dancer, true), "the Job half");

		MainWindow name = new MainWindow();
		placeP1Forward(name, makeForward("Dancer", "Wind", 2, 5000));
		assertEquals(2, name.castCostFor(dancer, true), "the Card Name half");
	}

	@Test
	void firionIsDiscountedOnlyByAJobRebelForward() {
		CardData firion = dealt("Firion", "Fire", "Forward", 4, 8000, "Rebel", "II",
				"If you control a Job Rebel Forward, the cost required to cast Firion is reduced by 2.[[br]]   If your "
				+ "opponent controls 3 or more Forwards, Firion gains +1000 power and Haste.[[br]]   Put 1 Backup into "
				+ "the Break Zone: Until the end of the turn, Firion gains First Strike and Brave.");

		MainWindow none = new MainWindow();
		assertEquals(4, none.castCostFor(firion, true));

		MainWindow backup = new MainWindow();
		TestCards.placeP1Backup(backup, TestCards.makeJobCard("Minwu", "Fire", "Backup", "Rebel"));
		assertEquals(4, backup.castCostFor(firion, true), "a Rebel Backup is not a Rebel Forward");

		MainWindow forward = new MainWindow();
		placeP1Forward(forward, TestCards.makeForwardWithJob("Guy", "Earth", 3, 7000, "Rebel"));
		assertEquals(2, forward.castCostFor(firion, true));
	}

	@Test
	void tifaAndFranAreDiscountedOnlyByTheNamedForward() {
		CardData tifa = dealt("Tifa", "Earth", "Forward", 4, 7000, "Martial Artist", "VII",
				"If you control a Card Name Cloud Forward, the cost for playing Tifa onto the field is reduced by "
				+ "2.[[br]] Brave");
		CardData fran = dealt("Fran", "Wind", "Forward", 3, 7000, "Sky Pirate", "XII",
				"If you control a Card Name Balthier Forward, the cost required to cast Fran is reduced by 1.");

		MainWindow none = new MainWindow();
		assertEquals(4, none.castCostFor(tifa, true));
		assertEquals(3, none.castCostFor(fran, true));

		MainWindow backups = new MainWindow();
		TestCards.placeP1Backup(backups, TestCards.makeBackup("Cloud", "Wind", 3));
		TestCards.placeP1Backup(backups, TestCards.makeBackup("Balthier", "Wind", 3));
		assertEquals(4, backups.castCostFor(tifa, true), "a Backup named Cloud is not a Cloud Forward");
		assertEquals(3, backups.castCostFor(fran, true));

		MainWindow forwards = new MainWindow();
		placeP1Forward(forwards, makeForward("Cloud", "Wind", 5, 8000));
		placeP1Forward(forwards, makeForward("Balthier", "Wind", 4, 7000));
		assertEquals(2, forwards.castCostFor(tifa, true));
		assertEquals(2, forwards.castCostFor(fran, true));
	}

	// =========================================================================================
	// Attack and arrival watchers go on the Stack. "When a Forward you control attacks" (1-187S
	// Cloud, 29-052H Bartz) and the arrival watchers whose effect acts on the card that arrived
	// (8-097H Jake, 10-052L Cid (FFBE)) used to resolve the moment they triggered. The card their
	// effect is about goes on the Stack as the entry's target, so one that leaves in response takes
	// the effect with it.
	// =========================================================================================

	private static final String CLOUD_1_187S_WATCHER =
			"Each time a Forward you control attacks, it gains +1000 power until the end of the turn.";

	@Test
	void cloudBoostsTheForwardThatAttackedOnceHisTriggerResolves() {
		MainWindow mw = new MainWindow();
		CardData cloud = makeAutoAbilityForward("Cloud", "Fire", 9000, CLOUD_1_187S_WATCHER);
		placeP2Forward(mw, cloud);
		CardData attacker = makeForward("Attacker", "Fire", 3, 7000);
		placeP2Forward(mw, attacker);
		int before = mw.gameState.getStack().size();

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(attacker, false);
		assertEquals(1, mw.gameState.getStack().size() - before, "the watcher goes on the Stack");
		assertEquals(7000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(attacker)));
		resolveStack(mw);

		assertEquals(8000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(attacker)), "the attacker");
		assertEquals(9000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(cloud)), "not Cloud");
	}

	@Test
	void cloudGrantsNothingOnceTheAttackerHasLeft() {
		MainWindow mw = new MainWindow();
		CardData cloud = makeAutoAbilityForward("Cloud", "Fire", 9000, CLOUD_1_187S_WATCHER);
		placeP2Forward(mw, cloud);
		CardData attacker = makeForward("Attacker", "Fire", 3, 7000);
		placeP2Forward(mw, attacker);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(attacker, false);
		mw.buildGameContext(true).breakTarget(
				new ForwardTarget(false, mw.p2ForwardCards.indexOf(attacker), ForwardTarget.CardZone.FORWARD));
		resolveStack(mw);

		assertTrue(mw.gameState.getP2BreakZone().contains(attacker));
		assertEquals(9000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(cloud)), "Cloud is not the fallback");
	}

	@Test
	void bartzsAttackWatcherDealsItsDamageWhenItResolves() {
		MainWindow mw = new MainWindow();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, makeAutoAbilityForward("Bartz", "Wind", 7000,
				"When a Forward you control attacks, choose 1 Forward opponent controls. Deal it 4000 damage."));
		placeP1Forward(mw, makeForward("Victim", "Water", 3, 9000));
		CardData attacker = makeForward("Attacker", "Wind", 3, 7000);
		placeP2Forward(mw, attacker);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(attacker, false);
		assertEquals(0, mw.p1ForwardDamage.get(0), "nothing is dealt until it resolves");
		resolveStack(mw);

		assertEquals(4000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void jakesBoostWaitsOnTheStackAndMissesAForwardThatLeft() {
		MainWindow mw = new MainWindow();
		mw.suppressAutoAbilityForNextCards = 1;
		CardData jake = makeAutoAbilityForward("Jake", "Lightning", 8000,
				"When a Forward other than Jake enters your field, that Forward gains +4000 power until the end of the turn.");
		placeP2Forward(mw, jake);

		CardData ally = makeForward("Ally", "Lightning", 3, 7000);
		placeP2Forward(mw, ally);
		assertEquals(7000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(ally)), "the boost waits on the Stack");
		resolveStack(mw);
		assertEquals(11000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(ally)));

		CardData gone = makeForward("Gone", "Lightning", 3, 7000);
		placeP2Forward(mw, gone);
		mw.buildGameContext(true).breakTarget(
				new ForwardTarget(false, mw.p2ForwardCards.indexOf(gone), ForwardTarget.CardZone.FORWARD));
		resolveStack(mw);

		assertTrue(mw.gameState.getP2BreakZone().contains(gone));
		assertEquals(8000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(jake)), "Jake is not the fallback");
		assertEquals(11000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(ally)), "nor the earlier arrival");
	}

	@Test
	void cidFfbeSettlesHisDamageAsTheForwardArrives() {
		for (boolean cast : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			mw.suppressAutoAbilityForNextCards = 1;
			placeP2Forward(mw, makeAutoAbilityForward("Cid (FFBE)", "Wind", 7000,
					"When a Forward of your opponent enters the field, deal it 2000 damage. If the Forward entered "
					+ "play without paying for its CP cost, deal it 9000 damage instead."));
			CardData arrival = makeForward("Arrival", "Fire", 3, 12000);
			mw.lastCardWasCast = cast;
			try {
				placeP1Forward(mw, arrival);
			} finally {
				mw.lastCardWasCast = false;
			}
			assertEquals(0, mw.p1ForwardDamage.get(0), "the damage waits on the Stack");
			resolveStack(mw);

			assertEquals(cast ? 2000 : 9000, mw.p1ForwardDamage.get(0), cast ? "cast" : "not cast");
		}
	}

	// =========================================================================================
	// Granted attack and block triggers go on the Stack too: a clause an action ability hands its
	// own card for the turn (9-061R Heretical Knight Garland, 4-142R Malboro) is granted whole and
	// fires as that card's auto ability, and a conditional field boost's "When [Self] attacks"
	// (19-099R Josef) fires the same way. All three used to resolve the moment they triggered.
	// =========================================================================================

	@Test
	void garlandsGrantedAttackTriggerWaitsOnTheStack() {
		MainWindow mw = new MainWindow();
		CardData garland = makeForward("Heretical Knight Garland", "Earth", 8, 9000);
		placeP2Forward(mw, garland);
		placeP1Forward(mw, makeForward("Victim", "Water", 3, 9000));
		ActionResolver.parse("Until the end of the turn, Heretical Knight Garland gains \"When Heretical Knight "
				+ "Garland attacks, deal 6000 damage to all the Forwards opponent controls.\"", garland)
				.accept(mw.buildGameContext(false));
		int before = mw.gameState.getStack().size();

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(garland, false);
		assertEquals(1, mw.gameState.getStack().size() - before, "the granted trigger goes on the Stack");
		assertEquals(0, mw.p1ForwardDamage.get(0), "nothing is dealt until it resolves");
		resolveStack(mw);

		assertEquals(6000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void malborosGrantedTriggerWaitsOnTheStackWhenHeBlocksAndWhenHeIsBlocked() {
		MainWindow mw = new MainWindow();
		CardData malboro = TestCards.makeMonster("Malboro", "Water", 3);
		mw.gameState.getIdentity().put(malboro, false);
		mw.placeP2CardInMonsterZone(malboro);
		placeP1Forward(mw, makeForward("Victim", "Fire", 3, 9000));
		ActionResolver.parse("Until the end of the turn, Malboro also becomes a Forward with 6000 power and \"When "
				+ "Malboro blocks or is blocked, all the Forwards opponent controls lose 2000 power until the end of "
				+ "the turn.\"", malboro).accept(mw.buildGameContext(false));
		int before = mw.gameState.getStack().size();

		mw.autoAbilityTriggers.triggerAutoAbilitiesForBlock(malboro, false);
		assertEquals(1, mw.gameState.getStack().size() - before, "blocking");
		mw.autoAbilityTriggers.triggerAutoAbilitiesForIsBlocked(malboro, false);
		assertEquals(2, mw.gameState.getStack().size() - before, "being blocked");
		assertEquals(9000, mw.effectiveP1ForwardPower(0), "nothing is lost until they resolve");
		resolveStack(mw);

		assertEquals(5000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void josefsFieldGrantedAttackTriggerWaitsOnTheStack() {
		String josefText = "If you control a Card Name Firion, Josef gains +2000 power and \"When Josef attacks, "
				+ "draw 1 card.\"";
		MainWindow alone = new MainWindow();
		CardData lone = makeIcbCard("Josef", "Water", "Forward", josefText);
		placeP2Forward(alone, lone);
		alone.autoAbilityTriggers.triggerAutoAbilitiesForAttack(lone, false);
		assertTrue(alone.gameState.getStack().isEmpty(), "no Firion, no trigger");

		MainWindow mw = new MainWindow();
		CardData josef = makeIcbCard("Josef", "Water", "Forward", josefText);
		placeP2Forward(mw, josef);
		placeP2Forward(mw, makeForward("Firion", "Fire", 5, 8000));
		mw.gameState.getP2MainDeck().addFirst(makeForward("Drawn", "Water", 2, 5000));
		int hand = mw.gameState.getP2Hand().size();

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(josef, false);
		assertEquals(1, mw.gameState.getStack().size(), "the granted trigger goes on the Stack");
		assertEquals(hand, mw.gameState.getP2Hand().size(), "nothing is drawn until it resolves");
		resolveStack(mw);

		assertEquals(hand + 1, mw.gameState.getP2Hand().size());
	}

	// =========================================================================================
	// Delayed auto abilities read by their text, and "put [Self]" as a put. 7-055R Chocobo's debt
	// and the "When it is put from the field into the Break Zone this turn, …" marks (1-192S Cid
	// Raines, 20-062R Ritz, 29-013H Bahamut, …) go on the Stack as a printed trigger does
	// (rule 11.8.17), and "put [Self] into the Break Zone" is not a break.
	// =========================================================================================

	@Test
	void puttingItselfIntoTheBreakZoneIsNotABreak() {
		MainWindow mw = new MainWindow();
		CardData golbez = makeForward("Golbez", "Dark", 6, 9000);
		placeP1Forward(mw, golbez);
		mw.p1ForwardTempTraits.get(0).add(CardData.Trait.CANNOT_BE_BROKEN);

		ActionResolver.parse("put Golbez into the Break Zone.", golbez).accept(mw.buildGameContext(true));

		assertTrue(mw.p1ForwardCards.isEmpty(), "\"cannot be broken\" does not stop a put");
		assertTrue(mw.gameState.getP1BreakZone().contains(golbez));
		assertFalse(mw.turn(false).turnOpponentFwdBroken, "nor is it a Forward broken this turn");
	}

	@Test
	void chocobosDebtIsStillOwedAfterHeLosesHisAbilities() {
		MainWindow mw = new MainWindow();
		CardData chocobo = makeForward("Chocobo", "Wind", 2, 5000);
		chocoboLendsOnP2(mw, chocobo);
		mw.lostAbilitiesCards.add(chocobo);

		mw.buildGameContext(true).removeTargetFromGame(new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD));
		assertEquals(1, mw.gameState.getStack().size(), "the debt is not one of Chocobo's abilities");
		resolveStack(mw);
		assertTrue(mw.gameState.getP2BreakZone().contains(chocobo));
	}

	@Test
	void aBreakZoneMarkWaitsOnTheStackForThePlayerWhoSetItUp() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Victim", "Fire", 3, 7000));
		for (int i = 0; i < 3; i++) mw.gameState.getP2MainDeck().addFirst(makeForward("Deck " + i, "Wind", 1, 1000));
		int hand = mw.gameState.getP2Hand().size();
		mw.buildGameContext(false).markTargetEffectOnFieldToBzThisTurn(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD), ritzDrawMark());

		mw.breakP1Forward(0);
		assertEquals(1, mw.gameState.getStack().size());
		StackEntry entry = mw.gameState.getStack().get(0);
		assertFalse(entry.isP1(), "controlled by the player who marked the Forward");
		assertEquals("Ritz", entry.source().name());
		assertEquals("draw 1 card.", entry.autoAbility().effectText());
		assertEquals(hand, mw.gameState.getP2Hand().size(), "nothing is drawn until it resolves");

		resolveStack(mw);
		assertEquals(hand + 1, mw.gameState.getP2Hand().size());
	}

	/** P2's 29-013H Bahamut mark on P1's only Forward, with P1 on {@code damage} points. */
	private static MainWindow bahamutMarkedWithP1On(int damage) {
		String ping = "if your opponent has received 5 points of damage or less, "
				+ "Bahamut deals your opponent 1 point of damage.";
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Victim", "Fire", 3, 7000));
		for (int i = 0; i < damage; i++) mw.gameState.getP1DamageZone().add(makeForward("Dmg " + i, "Fire", 1, 1000));
		for (int i = 0; i < 3; i++) mw.gameState.getP1MainDeck().addFirst(makeForward("Deck " + i, "Fire", 1, 1000));
		mw.buildGameContext(false).markTargetEffectOnFieldToBzThisTurn(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
				new GameContext.DelayedBzEffect("ping", makeSummon("Bahamut", "Fire", 6, ""),
						AutoAbility.delayed("it", "put into break zone", ping)));
		return mw;
	}

	@Test
	void bahamutsMarkDoesNotTriggerPastItsDamageCeiling() {
		// 29-013H's delayed half is a conditional auto ability (rule 11.8.13): its condition is
		// checked as it triggers, so on 6 damage nothing goes on the Stack at all.
		MainWindow five = bahamutMarkedWithP1On(5);
		five.breakP1Forward(0);
		assertEquals(1, five.gameState.getStack().size(), "5 or less: it triggers");
		assertEquals(5, five.gameState.getP1DamageZone().size(), "nothing until it resolves");
		resolveStack(five);
		assertEquals(6, five.gameState.getP1DamageZone().size());

		MainWindow six = bahamutMarkedWithP1On(6);
		six.breakP1Forward(0);
		assertTrue(six.gameState.getStack().isEmpty(), "past the ceiling it does not trigger");
		assertEquals(6, six.gameState.getP1DamageZone().size());
	}

	@Test
	void bahamutsPingChecksItsCeilingAgainAsItResolves() {
		// Rule 11.11.3: the condition is checked a second time on resolution.
		MainWindow mw = bahamutMarkedWithP1On(5);
		mw.breakP1Forward(0);
		assertEquals(1, mw.gameState.getStack().size());
		mw.gameState.getP1DamageZone().add(makeForward("Sixth", "Fire", 1, 1000));
		resolveStack(mw);
		assertEquals(6, mw.gameState.getP1DamageZone().size(), "6 by the time it resolves: no ping");
	}

	@Test
	void acesEndOfTurnPingDoesNotTriggerPastItsDamageCeiling() {
		// 25-005H Ace: "At the end of each of your turns, if your opponent has received 5 points of
		// damage or less, Ace deals your opponent 1 point of damage."
		for (int damage : new int[] { 5, 6 }) {
			MainWindow mw = new MainWindow();
			placeP2Forward(mw, makeTextCard("Ace", "Fire", "Forward", 3, 7000, "Class Zero Cadet",
					"At the end of each of your turns, if your opponent has received 5 points of damage or less, "
					+ "Ace deals your opponent 1 point of damage."));
			for (int i = 0; i < damage; i++) mw.gameState.getP1DamageZone().add(makeForward("Dmg " + i, "Fire", 1, 1000));
			for (int i = 0; i < 3; i++) mw.gameState.getP1MainDeck().addFirst(makeForward("Deck " + i, "Fire", 1, 1000));

			mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
			assertEquals(damage <= 5 ? 1 : 0, mw.gameState.getStack().size(), damage + " damage");
			resolveStack(mw);
			assertEquals(damage <= 5 ? damage + 1 : damage, mw.gameState.getP1DamageZone().size(), damage + " damage");
		}
	}

	// =========================================================================================
	// A card that has left the field and come back is a new card. A Stack entry refers to the
	// object its source and its targets were as it went on: one replayed in the meantime is not
	// the card its own "put [Self]" reaches, nor the card it chose.
	// =========================================================================================

	private static final String SELF_PUT_ON_ATTACK = "When Golbez attacks, put Golbez into the Break Zone.";

	@Test
	void aPrintedSelfPutDoesNotReachItsCardReplayedSinceItTriggered() {
		MainWindow stays = new MainWindow();
		CardData golbez = makeTextCard("Golbez", "Dark", "Forward", 6, 9000, "Knight", SELF_PUT_ON_ATTACK);
		placeP2Forward(stays, golbez);
		stays.autoAbilityTriggers.triggerAutoAbilitiesForAttack(golbez, false);
		assertEquals(1, stays.gameState.getStack().size());
		resolveStack(stays);
		assertTrue(stays.gameState.getP2BreakZone().contains(golbez), "left alone, it puts itself away");

		MainWindow mw = new MainWindow();
		CardData replayed = makeTextCard("Golbez", "Dark", "Forward", 6, 9000, "Knight", SELF_PUT_ON_ATTACK);
		placeP2Forward(mw, replayed);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(replayed, false);
		assertEquals(1, mw.gameState.getStack().size());
		leaveAndReplay(mw, replayed, false);
		resolveStack(mw);
		assertEquals(1, mw.p2ForwardCards.size());
		assertSame(replayed, mw.p2ForwardCards.get(0), "the Golbez there now is a new card");
		assertFalse(mw.gameState.getP2BreakZone().contains(replayed));
	}

	private static final String BREAK_ON_ATTACK = "When Breaker attacks, choose 1 Forward opponent controls. Break it.";

	/** P2's Breaker attacks with P1's {@code victim} the only Forward it can choose; returns the board with the entry waiting. */
	private static MainWindow breakerChooses(CardData victim) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, victim);
		CardData breaker = makeTextCard("Breaker", "Fire", "Forward", 4, 8000, "Warrior", BREAK_ON_ATTACK);
		placeP2Forward(mw, breaker);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(breaker, false);
		assertEquals(1, mw.gameState.getStack().size());
		return mw;
	}

	@Test
	void aTargetReplayedSinceItWasChosenIsNoLongerTheTarget() {
		CardData broken = makeForward("Victim", "Water", 3, 7000);
		MainWindow control = breakerChooses(broken);
		resolveStack(control);
		assertTrue(control.gameState.getP1BreakZone().contains(broken), "left alone, the choice is broken");

		CardData victim = makeForward("Victim", "Water", 3, 7000);
		MainWindow mw = breakerChooses(victim);
		leaveAndReplay(mw, victim, true);
		resolveStack(mw);
		assertSame(victim, mw.p1ForwardCards.get(0), "the Victim there now was never chosen");
		assertFalse(mw.gameState.getP1BreakZone().contains(victim));
	}

	private static final String REMOVE_ON_ATTACK =
			"When Remover attacks, choose 1 card in your opponent's Break Zone. Remove it from the game.";

	/** P2's Remover attacks with P1's {@code chosen} the only card in P1's Break Zone; returns the board with the entry waiting. */
	private static MainWindow removerChooses(CardData chosen) {
		MainWindow mw = new MainWindow();
		mw.gameState.getIdentity().put(chosen, true);
		mw.gameState.getP1BreakZone().add(chosen);
		CardData remover = makeTextCard("Remover", "Water", "Forward", 3, 7000, "Scholar", REMOVE_ON_ATTACK);
		placeP2Forward(mw, remover);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(remover, false);
		assertEquals(1, mw.gameState.getStack().size());
		return mw;
	}

	@Test
	void aBreakZoneChoiceThatWentToHandAndBackIsNoLongerTheTarget() {
		// 17-025C Edward's "Choose 1 card in your opponent's Break Zone. Remove it from the game.",
		// answered with 10-068C Cu Sith (back to hand) and a discard cost (back to the Break Zone).
		CardData removed = makeForward("Saved", "Fire", 3, 7000);
		MainWindow control = removerChooses(removed);
		resolveStack(control);
		assertFalse(control.gameState.getP1BreakZone().contains(removed), "left alone, the choice is removed");

		CardData saved = makeForward("Saved", "Fire", 3, 7000);
		MainWindow mw = removerChooses(saved);
		assertTrue(mw.gameState.getP1BreakZone().remove(saved));
		mw.gameState.getP1Hand().add(saved);
		assertTrue(mw.gameState.getP1Hand().remove(saved));
		mw.gameState.getP1BreakZone().add(saved);
		resolveStack(mw);
		assertTrue(mw.gameState.getP1BreakZone().contains(saved), "the card there now was never chosen");
	}

	private static final String MARAUDER_4_017R = "When Marauder attacks, Marauder gains +8000 power until the end of the turn.";

	@Test
	void anAttackBoostDoesNotReachItsCardPlayedBackFromTheBreakZone() {
		// 4-017R Marauder's trigger waits; Marauder is broken and 3-020H Phoenix plays it back.
		MainWindow control = new MainWindow();
		CardData boosted = makeTextCard("Marauder", "Fire", "Forward", 2, 5000, "Marauder", MARAUDER_4_017R);
		placeP2Forward(control, boosted);
		control.autoAbilityTriggers.triggerAutoAbilitiesForAttack(boosted, false);
		resolveStack(control);
		assertEquals(13000, control.effectiveP2ForwardPower(0), "left alone, it boosts itself");

		MainWindow mw = new MainWindow();
		CardData marauder = makeTextCard("Marauder", "Fire", "Forward", 2, 5000, "Marauder", MARAUDER_4_017R);
		placeP2Forward(mw, marauder);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(marauder, false);
		assertEquals(1, mw.gameState.getStack().size());
		mw.breakP2Forward(0);
		assertTrue(mw.gameState.getP2BreakZone().remove(marauder));
		placeP2Forward(mw, marauder);
		resolveStack(mw);
		assertSame(marauder, mw.p2ForwardCards.get(0));
		assertEquals(5000, mw.effectiveP2ForwardPower(0), "the Marauder there now did not attack");
	}

	// =========================================================================================
	// Delayed effects reach the card as it was when they were set up. One that has left its zone
	// (the field, a hand, the removed-from-game zone) and come back before the effect is due is a
	// new card.
	// =========================================================================================

	private static final String LEAVES_AT_END_OF_TURN = "When Zed attacks, at the end of the turn, remove Zed from the game.";

	/** P2's Zed attacks and its trigger resolves, queueing its own removal; returns the board. */
	private static MainWindow zedQueuesItsRemoval(CardData zed) {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, zed);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(zed, false);
		assertEquals(1, mw.gameState.getStack().size());
		resolveStack(mw);
		assertTrue(mw.p2ForwardCards.contains(zed), "queued, not done yet");
		return mw;
	}

	@Test
	void aDelayedSelfRemovalDoesNotReachItsCardReplayedBeforeTheEndOfTheTurn() {
		// 20-130L Zenos's "at the end of the turn, remove Zenos from the game.", from an attack.
		CardData removed = makeTextCard("Zed", "Dark", "Forward", 4, 8000, "Warrior", LEAVES_AT_END_OF_TURN);
		MainWindow control = zedQueuesItsRemoval(removed);
		control.fireEndOfTurnEffects(false);
		assertTrue(control.p2ForwardCards.isEmpty(), "left alone, it removes itself");

		CardData zed = makeTextCard("Zed", "Dark", "Forward", 4, 8000, "Warrior", LEAVES_AT_END_OF_TURN);
		MainWindow mw = zedQueuesItsRemoval(zed);
		leaveAndReplay(mw, zed, false);
		mw.fireEndOfTurnEffects(false);
		assertEquals(1, mw.p2ForwardCards.size());
		assertSame(zed, mw.p2ForwardCards.get(0), "the Zed there now did not attack");
	}

	@Test
	void aDelayedBreakDoesNotReachItsChoiceReplayedBeforeTheEndOfTheTurn() {
		// 1-104H Kefka; the left-alone case is aDelayedBreakWaitsForTheEndOfTheTurn.
		MainWindow mw = new MainWindow();
		CardData ally = makeForward("Ally", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(ally, true);
		mw.placeCardInForwardZone(ally);

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse("Choose 1 Forward you control. It gains +5000 power until the end of the turn. "
				+ "At the end of the turn, break it.", makeForward("Kefka", "Earth", 4, 0)).accept(ctx);
		leaveAndReplay(mw, ally, true);

		mw.fireEndOfTurnEffects(true);
		assertSame(ally, mw.p1ForwardCards.get(0), "the Ally there now was never chosen");
		assertFalse(mw.gameState.getP1BreakZone().contains(ally));
	}

	@Test
	void kytesDoesNotPlayACardThatLeftTheRemovedZoneAndCameBack() {
		// The left-alone case is kytesPlaysTheRemovedForwardBackAtTheEndOfTheTurn.
		MainWindow mw = new MainWindow();
		CardData theirs = makeForward("Theirs", "Fire", 3, 7000);
		placeP2Forward(mw, theirs);

		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse("Choose 1 Forward. Remove it from the game. Play it onto the field at the end of "
				+ "the turn.", makeForward("Kytes", "Wind", 1, 3000)).accept(ctx);
		assertTrue(mw.gameState.removeFromPermanentRfp(theirs));
		mw.gameState.addToPermanentRfp(theirs);

		mw.fireEndOfTurnEffects(true);
		assertTrue(mw.p2ForwardCards.isEmpty(), "the card there now is not the one Kytes removed");
		assertTrue(mw.gameState.getP2PermanentRfp().contains(theirs));
	}

	@Test
	void aCardThatLeavesAHandIsANewCardButAReorderedHandIsNot() {
		MainWindow mw = new MainWindow();
		CardData held = makeForward("Held", "Fire", 3, 7000);
		CardData other = makeForward("Other", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(held, false);
		mw.gameState.getIdentity().put(other, false);
		mw.gameState.getP2Hand().add(held);
		mw.gameState.getP2Hand().add(other);
		CardRef ref = mw.gameState.refTo(held);

		assertTrue(mw.gameState.reorderP2Hand(List.of(1, 0)));
		assertSame(held, mw.gameState.getP2Hand().get(1));
		assertTrue(mw.gameState.isCurrent(ref), "a reorder takes nothing out of the hand");

		assertTrue(mw.gameState.getP2Hand().remove(held));
		mw.gameState.getP2Hand().add(held);
		assertFalse(mw.gameState.isCurrent(ref), "out and back is a new card");
	}

	@Test
	void aHandRemovedFaceDownComesBackWithoutACardThatLeftAndReturned() {
		MainWindow mw = new MainWindow();
		CardData kept = makeForward("Kept", "Fire", 3, 7000);
		CardData moved = makeForward("Moved", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(kept, false);
		mw.gameState.getIdentity().put(moved, false);
		mw.gameState.getP2Hand().add(kept);
		mw.gameState.getP2Hand().add(moved);

		mw.buildGameContext(true).opponentRemovesHandFaceDownUntilEndOfTurn();
		assertTrue(mw.gameState.getP2Hand().isEmpty());
		assertTrue(mw.gameState.removeFromPermanentRfp(moved));
		mw.gameState.addToPermanentRfp(moved);

		mw.fireEndOfTurnEffects(true);
		assertEquals(List.of(kept), mw.gameState.getP2Hand());
		assertTrue(mw.gameState.getP2PermanentRfp().contains(moved), "the Moved there now was never taken");
	}

	// =========================================================================================
	// What a card built up on the field belongs to that stay: a card that left and came back
	// arrives with none of it.
	// =========================================================================================

	/** P2's Forward with a sample of the per-card state a turn can give it. */
	private static void markUp(MainWindow mw, CardData card) {
		mw.cannotBeChosenBySummons.add(card);
		mw.nextIncomingDmgZeroSet.add(card);
		mw.attacksMadeThisTurn.put(card, 1);
		mw.usedOncePerTurnAbilities.put(card, new HashSet<>(Set.of("Draw 1 card.")));
		mw.elementOverrideMap.put(card, "Ice");
		mw.breakWhenDealtDamageSet.add(card);
		mw.p2Turn.firstOppEffectDamageZeroedThisTurn.add(card);
	}

	private static void assertMarkedUp(MainWindow mw, CardData card, boolean expected) {
		assertEquals(expected, mw.cannotBeChosenBySummons.contains(card), "cannot be chosen by Summons");
		assertEquals(expected, mw.nextIncomingDmgZeroSet.contains(card), "damage shield");
		assertEquals(expected, mw.attacksMadeThisTurn.containsKey(card), "attacks made this turn");
		assertEquals(expected, mw.usedOncePerTurnAbilities.containsKey(card), "once-per-turn uses");
		assertEquals(expected, mw.elementOverrideMap.containsKey(card), "element change");
		assertEquals(expected, mw.breakWhenDealtDamageSet.contains(card), "granted break");
		assertEquals(expected, mw.p2Turn.firstOppEffectDamageZeroedThisTurn.contains(card), "first-time shield spent");
	}

	@Test
	void aCardThatLeavesTheFieldAndComesBackHasNoneOfItsOldStayState() {
		MainWindow control = new MainWindow();
		CardData stays = makeForward("Stays", "Fire", 3, 7000);
		placeP2Forward(control, stays);
		markUp(control, stays);
		assertMarkedUp(control, stays, true);

		MainWindow mw = new MainWindow();
		CardData back = makeForward("Back", "Fire", 3, 7000);
		placeP2Forward(mw, back);
		markUp(mw, back);
		leaveAndReplay(mw, back, false);
		assertMarkedUp(mw, back, false);
	}

	// ---- Chosen now, acted on later: held by the card, not the slot -------------------------

	private static final String GI_NATTAK_EFFECT =
			"choose 1 Forward opponent controls. At the end of your opponent's turn, break it";

	/**
	 * P2's Gi Nattak chooses P1's {@code chosen}, the second of P1's two Forwards: {@code left} cannot
	 * be chosen, so the CPU's pick is the one the test means. Driven through P2's context because
	 * this parser asks {@code selectCharacters} directly, which on P1's side opens the in-place
	 * picker and waits for a click.
	 */
	private static MainWindow giNattakChooses(CardData left, CardData chosen) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, left);
		placeP1Forward(mw, chosen);
		mw.cannotBeChosenByAbilities.add(left);
		ActionResolver.parse(GI_NATTAK_EFFECT, makeForward("Gi Nattak", "Water", 3, 7000))
				.accept(mw.buildGameContext(false));
		return mw;
	}

	@Test
	void giNattaksBreakFindsItsChoiceAfterTheRowClosesUp() {
		// 28-043R Gi Nattak. The Forward to its left leaves during the opponent's turn: by slot,
		// the break found nothing where the chosen Forward used to sit.
		CardData left = makeForward("Left", "Fire", 3, 7000);
		CardData chosen = makeForward("Chosen", "Fire", 3, 7000);
		MainWindow mw = giNattakChooses(left, chosen);
		mw.breakP1Forward(0);
		assertSame(chosen, mw.p1ForwardCards.get(0));

		mw.fireEndOfTurnEffects(true);
		assertTrue(mw.p1ForwardCards.isEmpty());
		assertTrue(mw.gameState.getP1BreakZone().contains(chosen), "the Forward it chose, wherever it sits now");
	}

	@Test
	void giNattaksBreakDoesNotReachItsChoiceReplayedSince() {
		CardData left = makeForward("Left", "Fire", 3, 7000);
		CardData chosen = makeForward("Chosen", "Fire", 3, 7000);
		MainWindow mw = giNattakChooses(left, chosen);
		leaveAndReplay(mw, chosen, true);

		mw.fireEndOfTurnEffects(true);
		assertEquals(2, mw.p1ForwardCards.size(), "the Chosen there now was never chosen");
		assertSame(left, mw.p1ForwardCards.get(0));
		assertSame(chosen, mw.p1ForwardCards.get(1));
	}

	@Test
	void rhitahtynsDamageFindsItsChoiceAfterTheRowClosesUp() {
		// 9-020R Rhitahtyn's Magitek Missile.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Rhitahtyn", "Water", 4, 8000));
		CardData left = makeForward("Left", "Fire", 3, 7000);
		CardData chosen = makeForward("Chosen", "Fire", 3, 9000);
		placeP2Forward(mw, left);
		placeP2Forward(mw, chosen);
		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse("Choose 1 Forward. At the end of this turn, if you control Rhitahtyn, deal it 10000 damage.",
				makeForward("Rhitahtyn", "Water", 4, 8000)).accept(ctx);
		assertEquals(List.of(0, 0), mw.p2ForwardDamage, "nothing until the end of the turn");
		mw.breakP2Forward(0);

		mw.fireEndOfTurnEffects(true);
		assertTrue(mw.gameState.getP2BreakZone().contains(chosen), "10000 damage to the Forward it chose");
	}

	@Test
	void kadajComesBackByIdentity() {
		// 26-025C Kadaj: "At the end of your opponent's turn, play Kadaj onto the field." By name,
		// another Kadaj in the removed-from-game zone would do.
		CardData kadaj = makeForward("Kadaj", "Water", 3, 7000);
		GameContext ctx = mock(GameContext.class);
		ArgumentCaptor<Consumer<GameContext>> queued = captorForConsumer();
		ActionResolver.parse("At the end of your opponent's turn, play Kadaj onto the field.", kadaj).accept(ctx);
		verify(ctx).addEndOfOpponentTurnEffect(queued.capture());

		GameContext later = mock(GameContext.class);
		queued.getValue().accept(later);
		verify(later).playSourceFromRfpOntoField(kadaj);
		verify(later, never()).playNamedFromRfpOntoField(anyString());
	}

	@Test
	void aDelayedSelfEffectFromAnAbilityOffTheStackStillKnowsItsCard() {
		// An ability resolved inline names its card through currentAbilitySource.
		CardData zed = makeTextCard("Zed", "Dark", "Forward", 4, 8000, "Warrior", LEAVES_AT_END_OF_TURN);
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, zed);
		mw.currentAbilitySource = zed;
		try {
			ActionResolver.parse("at the end of the turn, remove Zed from the game.", zed).accept(mw.buildGameContext(false));
		} finally {
			mw.currentAbilitySource = null;
		}
		leaveAndReplay(mw, zed, false);

		mw.fireEndOfTurnEffects(false);
		assertSame(zed, mw.p2ForwardCards.get(0), "the Zed there now did not queue its removal");
	}

	// ---- Records of a stay in another zone -----------------------------------------------------

	@Test
	void aCardPutFromTheFieldThisTurnIsNoLongerOneOnceItLeavesTheBreakZoneAndComesBack() {
		// "1 Forward put in your Break Zone from the field during this turn" (Rydia 17-083C).
		MainWindow mw = new MainWindow();
		CardData broken = makeForward("Broken", "Fire", 3, 7000);
		placeP1Forward(mw, broken);
		mw.breakP1Forward(0);
		assertTrue(mw.inBreakZoneSincePutFromFieldThisTurn(true, broken));

		assertTrue(mw.gameState.getP1BreakZone().remove(broken));
		mw.gameState.getP1Hand().add(broken);
		assertTrue(mw.gameState.getP1Hand().remove(broken));
		mw.gameState.getP1BreakZone().add(broken);
		assertFalse(mw.inBreakZoneSincePutFromFieldThisTurn(true, broken), "discarded back, it was not put from the field");
		assertTrue(mw.p1Turn.putToBzFromFieldThisTurn.contains(broken), "though it still happened, for the counts");
	}

	@Test
	void leaveToCastFromTheBreakZoneEndsWhenTheCardLeavesIt() {
		MainWindow mw = new MainWindow();
		CardData summon = makeSummon("Shiva", "Ice", 3, "Deal 5000 damage to all the Forwards opponent controls.");
		mw.gameState.getIdentity().put(summon, true);
		mw.gameState.getP1BreakZone().add(summon);
		mw.registerBorrowedPlayable(true, summon, PlayableEntry.bzThisTurn(0));
		assertTrue(mw.bzPlayableP1.containsKey(summon));

		assertTrue(mw.gameState.getP1BreakZone().remove(summon));
		mw.gameState.getP1BreakZone().add(summon);
		assertFalse(mw.bzPlayableP1.containsKey(summon), "the Shiva there now was given no leave");
	}

	@Test
	void leavingTheDeckOrTheDamageZoneMakesANewCardButAShuffleDoesNot() {
		MainWindow mw = new MainWindow();
		CardData drawn = makeForward("Drawn", "Fire", 3, 7000);
		CardData other = makeForward("Other", "Fire", 3, 7000);
		mw.gameState.getP1MainDeck().addLast(drawn);
		mw.gameState.getP1MainDeck().addLast(other);
		CardRef inDeck = mw.gameState.refTo(drawn);
		CardRef stillInDeck = mw.gameState.refTo(other);
		assertSame(drawn, mw.gameState.getP1MainDeck().pollFirst());
		assertFalse(mw.gameState.isCurrent(inDeck), "drawn");
		assertTrue(mw.gameState.isCurrent(stillInDeck));

		CardData damage = makeForward("Damage", "Fire", 3, 7000);
		mw.gameState.getP1DamageZone().add(damage);
		CardRef inDamage = mw.gameState.refTo(damage);
		assertTrue(mw.gameState.getP1DamageZone().remove(damage));
		assertFalse(mw.gameState.isCurrent(inDamage), "out of the Damage Zone");
	}

	@Test
	void necronBringsBackNoCardThatLeftTheRemovedZoneAndReturned() {
		// "Removed from the game for as long as Necron is on the field" (Necron 25-019C).
		MainWindow mw = new MainWindow();
		CardData necron = makeForward("Necron", "Dark", 5, 9000);
		CardData exiled = makeForward("Exiled", "Fire", 3, 7000);
		placeP1Forward(mw, necron);
		placeP2Forward(mw, exiled);
		mw.buildGameContext(true).removeTargetFromGameWhileNamedCardOnField(
				new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD), "Necron");
		assertTrue(mw.gameState.getP2PermanentRfp().contains(exiled));
		assertSame(necron, mw.tempExiledCards.get(exiled), "held while Necron is on the field");

		assertTrue(mw.gameState.removeFromPermanentRfp(exiled));
		mw.gameState.addToPermanentRfp(exiled, false);
		mw.returnTempExiledOnLeave(necron, true);
		assertTrue(mw.gameState.getP2PermanentRfp().contains(exiled), "the Exiled there now was never held");
		assertTrue(mw.p2ForwardCards.isEmpty());
	}

	// ---- Two copies of one printing ------------------------------------------------------------

	@Test
	void aLookupFindsTheCopyItIsGivenAndNeverItsTwin() {
		MainWindow mw = new MainWindow();
		CardData first = makeForward("Twin", "Fire", 3, 7000);
		CardData second = makeForward("Twin", "Fire", 3, 7000);
		List<CardData> bz = mw.gameState.getP1BreakZone();
		bz.add(first);
		bz.add(second);
		assertEquals(1, bz.indexOf(second));
		assertTrue(bz.remove(second));
		assertSame(first, bz.get(0), "the copy asked for left, not the first one alike");
		assertEquals(2, new HashSet<>(List.of(first, second)).size(), "a set holds both copies");
		assertFalse(Map.of(first, 1).containsKey(second));
	}

	// =========================================================================================
	// Opus 28 sweep. Compound triggers read as two: "When X enters the field or is blocked / forms
	// a party and attacks / deals damage to your opponent" (28-037H Yoshikiri, 28-057R Red XIII,
	// 26-092H Serah; 9-031R Hundlegs's repeated subject). "Damage N --" on phase triggers
	// (15-097H Feolthanos, 28-068R Flowering Cactoid, 16-020L Luso). 28-056C Leon's two
	// conditions, 28-077R Wicked Thunder's break,
	// 28-114L Rosa's budget, 28-069L Prishe in a mirror match, 28-111H Yuna's two dull costs,
	// 28-122R Rufus's two Elements.
	// =========================================================================================

	private static final String RUFUS_28_122R = "When Rufus enters the field, you may pay 《Earth》《Lightning》. "
			+ "When you do so, choose 1 Category VII Forward of cost 3 or less in your Break Zone. Play it onto the field.";

	/** P2's Rufus enters with Backups of {@code e1} and {@code e2} and a Category VII Forward in its Break Zone. */
	private static MainWindow rufusEntersWithBackups(String e1, String e2) {
		MainWindow mw = new MainWindow();
		TestCards.placeBackup(mw, TestCards.makeBackup("B1", e1, 2), false);
		TestCards.placeBackup(mw, TestCards.makeBackup("B2", e2, 2), false);
		CardData seven = TestCards.makeCategoryForward("Seven", "Earth", "VII");
		mw.gameState.getIdentity().put(seven, false);
		mw.gameState.getP2BreakZone().add(seven);
		placeP2Forward(mw, dealt("Rufus", "Earth/Lightning", "Forward", 5, 8000, "President of Shinra", "VII", RUFUS_28_122R));
		resolveStack(mw);
		return mw;
	}

	@Test
	void rufusPaysEarthAndLightningForItsBreakZonePlay() {
		MainWindow mw = rufusEntersWithBackups("Earth", "Lightning");
		assertEquals(List.of("Rufus", "Seven"), mw.p2ForwardCards.stream().map(CardData::name).toList());
		assertEquals(CardState.DULL, mw.p2BackupStates[0]);
		assertEquals(CardState.DULL, mw.p2BackupStates[1]);
	}

	@Test
	void rufusPlaysNothingWithoutTheElementsToPay() {
		MainWindow mw = rufusEntersWithBackups("Fire", "Fire");
		assertEquals(1, mw.p2ForwardCards.size());
		assertEquals(1, mw.gameState.getP2BreakZone().size(), "Seven stays where it was");
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
	}

	@Test
	void rufusIsNamedForItsPaymentNotItsPayoff() {
		CardData rufus = dealt("Rufus", "Earth/Lightning", "Forward", 5, 8000, "President of Shinra", "VII", RUFUS_28_122R);
		assertEquals("PayMixedElementsWhenDoSo", ActionResolver.matchedPatternName(rufus.autoAbilities().get(0).effectText(), rufus));
	}

	private static final String LEON_28_056C = "When Leon enters the field, if you don't control a Card Name Maria "
			+ "and if you don't pay 《2》, put Leon into the Break Zone.";

	/** P2's Leon enters, with Maria beside it or not and {@code backups} Wind Backups to pay with. */
	private static MainWindow leonEnters(boolean maria, int backups) {
		MainWindow mw = new MainWindow();
		if (maria) {
			mw.suppressAutoAbilityForNextCards = 1;
			placeP2Forward(mw, makeForward("Maria", "Wind", 2, 5000));
		}
		for (int i = 0; i < backups; i++) TestCards.placeBackup(mw, TestCards.makeBackup("B" + i, "Wind", 2), false);
		placeP2Forward(mw, dealt("Leon", "Wind", "Forward", 2, 8000, "Warrior", "II", LEON_28_056C));
		resolveStack(mw);
		return mw;
	}

	@Test
	void leonStaysBesideMariaWithoutPaying() {
		MainWindow mw = leonEnters(true, 2);
		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c.name().equals("Leon")));
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0], "nothing is asked for");
	}

	@Test
	void leonWithoutMariaStaysWhenItsControllerPays() {
		MainWindow mw = leonEnters(false, 2);
		assertEquals("Leon", mw.p2ForwardCards.get(0).name());
		assertEquals(CardState.DULL, mw.p2BackupStates[0]);
		assertEquals(CardState.DULL, mw.p2BackupStates[1]);
	}

	@Test
	void leonWithoutMariaGoesWhenItsControllerCannotPay() {
		MainWindow mw = leonEnters(false, 0);
		assertTrue(mw.p2ForwardCards.isEmpty());
		assertEquals("Leon", mw.gameState.getP2BreakZone().get(0).name());
	}

	@Test
	void leonsSecondConditionGatesTheEffectInsideTheFirst() {
		assertArrayEquals(new String[] { "a Card Name Maria", "if you don't pay 《2》, put Leon into the Break Zone." },
				ActionResolverGate.splitControlGate(
						"if you don't control a Card Name Maria and if you don't pay 《2》, put Leon into the Break Zone."));
	}

	private static final String YOSHIKIRI_28_037H = "When Yoshikiri enters the field or is blocked, you may pay 《C》. "
			+ "When you do so, your opponent randomly discards 1 card.";

	@Test
	void yoshikiriReadsAsAnEnterTheFieldAndAnIsBlockedTrigger() {
		CardData y = dealt("Yoshikiri", "Ice", "Forward", 4, 9000, "Ninja", "FFBE", YOSHIKIRI_28_037H);
		assertEquals(List.of("enters the field", "is blocked"), y.autoAbilities().stream().map(AutoAbility::trigger).toList());
		assertTrue(y.autoAbilities().stream().allMatch(fa -> fa.triggerCard().equals("Yoshikiri")));
	}

	@Test
	void yoshikiriBeingBlockedMakesTheOpponentDiscardForACrystal() {
		MainWindow mw = new MainWindow();
		CardData y = dealt("Yoshikiri", "Ice", "Forward", 4, 9000, "Ninja", "FFBE", YOSHIKIRI_28_037H);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, y);
		mw.gameState.addP2Crystals(1);
		for (int i = 0; i < 2; i++) {
			CardData h = makeForward("Held" + i, "Fire", 1, 1000);
			mw.gameState.getIdentity().put(h, true);
			mw.gameState.getP1Hand().add(h);
		}
		mw.autoAbilityTriggers.triggerAutoAbilitiesForIsBlocked(y, false);
		resolveStack(mw);
		assertEquals(1, mw.gameState.getP1Hand().size());
		assertEquals(0, mw.playerCrystals(false));
	}

	private static final String RED_XIII_28_057R = "When Red XIII enters the field or forms a party and attacks, "
			+ "reveal the top 3 cards of your deck. Add 1 Category VII Character among them to your hand and return "
			+ "the other cards to the bottom of your deck in any order.";

	@Test
	void redXiiiRevealsWhenItFormsAPartyAndAttacks() {
		MainWindow mw = new MainWindow();
		CardData red = dealt("Red XIII", "Wind", "Forward", 2, 5000, "Warrior", "VII", RED_XIII_28_057R);
		assertEquals(List.of("enters the field", "party attacks"), red.autoAbilities().stream().map(AutoAbility::trigger).toList());
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, red);
		CardData ally = makeForward("Ally", "Wind", 2, 5000);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, ally);
		CardData seven = TestCards.makeCategoryForward("Seven", "Wind", "VII");
		mw.gameState.getIdentity().put(seven, false);
		mw.gameState.getP2MainDeck().add(seven);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForPartyAttack(false, List.of(red, ally));
		resolveStack(mw);
		assertTrue(mw.gameState.getP2Hand().contains(seven));
	}

	private static final String SERAH_26_092H = "When Serah enters the field or deals damage to your opponent, "
			+ "choose 1 Forward of cost 4 or less opponent controls. If you control 2 or more Category XIII Forwards, "
			+ "break it.";

	@Test
	void serahBreaksWhenSheDealsTheOpponentDamage() {
		MainWindow mw = new MainWindow();
		CardData serah = dealt("Serah", "Lightning", "Forward", 4, 8000, "L'Cie", "XIII", SERAH_26_092H);
		assertEquals(List.of("enters the field", "deals damage to opponent"),
				serah.autoAbilities().stream().map(AutoAbility::trigger).toList());
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, serah);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, TestCards.makeCategoryForward("Snow", "Lightning", "XIII"));
		placeP1Forward(mw, makeForward("Target", "Fire", 3, 7000));
		mw.autoAbilityTriggers.triggerAutoAbilitiesForDealsDamageToOpponent(serah, false);
		resolveStack(mw);
		assertTrue(mw.p1ForwardCards.isEmpty());
	}

	@Test
	void hundlegsRepeatingItsNameReadsAsTwoTriggers() {
		CardData hundlegs = dealt("Hundlegs", "Ice", "Monster", 2, 0, "Hundlegs", "IX",
				"When Hundlegs enters the field or when Hundlegs is put from the field into the Break Zone, choose 1 "
				+ "Forward opponent controls. Dull it.");
		assertEquals(List.of("enters the field", "put into break zone"),
				hundlegs.autoAbilities().stream().map(AutoAbility::trigger).toList());
	}

	private static final String FEOLTHANOS_15_097H = "When Feolthanos enters the field, break all the active "
			+ "Forwards.[[br]]   Damage 6 -- At the end of each of your turns, break all the Forwards opponent "
			+ "controls and all the Backups you control.";

	@Test
	void phaseTriggersKeepTheirDamagePrefix() {
		CardData feol = dealt("Feolthanos", "Lightning", "Backup", 6, 0, "Aegyl", "XII", FEOLTHANOS_15_097H);
		assertEquals(List.of(0, 6), feol.autoAbilities().stream().map(AutoAbility::damageThreshold).toList());
		CardData cactoid = dealt("Flowering Cactoid", "Earth", "Monster", 2, 6000, "Cactus", "MBM",
				"Damage 5 -- At the end of each of your turns, you may put Flowering Cactoid into the Break Zone. "
				+ "When you do so, choose 1 Forward opponent controls. Deal it 10000 damage.");
		assertEquals(5, cactoid.autoAbilities().get(0).damageThreshold());
		CardData luso = dealt("Luso", "Fire", "Forward", 6, 5000, "Clan Gully Member", "FFTA2",
				"At the beginning of the Attack Phase during each of your turns, if you have received 5 points of "
				+ "damage or less, shuffle your deck, then reveal the top card of your deck. If it is a Fire "
				+ "Character, you may play it onto the field.[[br]]   Damage 6 -- At the beginning of the Attack "
				+ "Phase during each of your turns, you may search for 1 Fire Character and play it onto the field.");
		assertEquals(List.of(0, 6), luso.autoAbilities().stream().map(AutoAbility::damageThreshold).toList());
	}

	@Test
	void feolthanosSweepsAtTheEndOfTheTurnOnlyAtDamageSix() {
		for (int damage : new int[] { 5, 6 }) {
			MainWindow mw = new MainWindow();
			for (int i = 0; i < damage; i++) mw.gameState.getP2DamageZone().add(makeForward("Dmg" + i, "Fire", 1, 1000));
			TestCards.placeBackup(mw, dealt("Feolthanos", "Lightning", "Backup", 6, 0, "Aegyl", "XII", FEOLTHANOS_15_097H), false);
			placeP1Forward(mw, makeForward("Target", "Fire", 3, 7000));
			mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
			resolveStack(mw);
			assertEquals(damage < 6, !mw.p1ForwardCards.isEmpty(), "damage " + damage);
			assertEquals(damage < 6, mw.p2BackupCards[0] != null, "damage " + damage);
		}
	}

	private static final String WICKED_THUNDER_TEXT_28_077R = "When Wicked Thunder enters the field, each player "
			+ "selects 1 Forward of cost 3 or more they control. Break them.[[br]]Damage 3 -- Wicked Thunder gains "
			+ "\"Wicked Thunder cannot be broken by abilities that don't deal damage.\"";

	@Test
	void wickedThunderBreaksItselfOnlyBeforeDamageThree() {
		for (int damage : new int[] { 0, 3 }) {
			MainWindow mw = new MainWindow();
			for (int i = 0; i < damage; i++) mw.gameState.getP2DamageZone().add(makeForward("Dmg" + i, "Fire", 1, 1000));
			placeP1Forward(mw, makeForward("Cheap", "Fire", 2, 7000));   // P1 has nothing of cost 3 or more
			placeP2Forward(mw, dealt("Wicked Thunder", "Lightning", "Forward", 4, 9000, "Arcadion Fighter", "XIV",
					WICKED_THUNDER_TEXT_28_077R));
			resolveStack(mw);
			assertEquals(damage >= 3, !mw.p2ForwardCards.isEmpty(), "damage " + damage);
		}
	}

	@Test
	void famfritsPutIgnoresCannotBeBroken() {
		MainWindow mw = new MainWindow();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, TestCards.makeForwardWithTraits("Shielded", "Water", 7000, Set.of(CardData.Trait.CANNOT_BE_BROKEN)));
		mw.buildGameContext(false).eachPlayerSelectForwardAndBreak(-1, null, false);
		assertTrue(mw.p2ForwardCards.isEmpty(), "a put is not a break");
	}

	private static final String ROSA_28_114L = "When Rosa enters the field, you may search for 1 Category IV Forward "
			+ "other than Card Name Rosa and add it to your hand. Then, you may play up to 2 Category IV Forwards with "
			+ "a total cost of 4 or less from your hand onto the field.";

	/** P2's Rosa enters with {@code hand} in P2's hand and no Category IV Forward in the deck. */
	private static MainWindow rosaEntersHolding(CardData... hand) {
		MainWindow mw = new MainWindow();
		for (CardData card : hand) {
			mw.gameState.getIdentity().put(card, false);
			mw.gameState.getP2Hand().add(card);
		}
		placeP2Forward(mw, dealt("Rosa", "Water", "Forward", 6, 6000, "White Mage", "IV", ROSA_28_114L));
		resolveStack(mw);
		return mw;
	}

	@Test
	void rosaPlaysTwoForwardsWithinHerTotalCost() {
		CardData a = dealt("Two A", "Water", "Forward", 2, 5000, "Knight", "IV", "");
		CardData b = dealt("Two B", "Water", "Forward", 2, 5000, "Knight", "IV", "");
		MainWindow mw = rosaEntersHolding(a, b);
		assertEquals(3, mw.p2ForwardCards.size(), "2 + 2 is within 4");
		assertTrue(mw.gameState.getP2Hand().isEmpty());
	}

	@Test
	void rosaStopsWhenTheBudgetCannotCoverTheNext() {
		CardData three = dealt("Three", "Water", "Forward", 3, 7000, "Knight", "IV", "");
		CardData two = dealt("Two", "Water", "Forward", 2, 5000, "Knight", "IV", "");
		MainWindow mw = rosaEntersHolding(three, two);
		assertEquals(2, mw.p2ForwardCards.size(), "3 + 2 is past 4, so only one is played");
		assertEquals(1, mw.gameState.getP2Hand().size());
	}

	@Test
	void rosasBudgetIsNotTheSearchsCap() {
		CardData rosa = dealt("Rosa", "Water", "Forward", 6, 6000, "White Mage", "IV", ROSA_28_114L);
		assertEquals("SearchDeck + PlayUpToNFromHand",
				ActionResolver.matchedPatternName(rosa.autoAbilities().get(0).effectText(), rosa));
	}

	private static final String PRISHE_ETB_28_069L = "When Prishe enters the field, choose 1 Forward opponent "
			+ "controls. Prishe and the chosen Forward deal damage equal to their respective power to the other.";

	@Test
	void prisheInAMirrorTakesTheDamageHerself() {
		MainWindow mw = new MainWindow();
		CardData mine = dealt("Prishe", "Earth", "Forward", 6, 9000, "Monk", "XI", PRISHE_ETB_28_069L);
		CardData theirs = dealt("Prishe", "Earth", "Forward", 6, 9000, "Monk", "XI", PRISHE_ETB_28_069L);
		placeP1Forward(mw, mine);
		placeP1Forward(mw, makeForward("Weak", "Fire", 2, 3000));
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, theirs);
		GameContext ctx = mw.buildGameContext(false);
		ctx.preloadTargets(List.of(new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse(theirs.autoAbilities().get(0).effectText(), theirs).accept(ctx);
		resolveStack(mw);
		assertEquals(0, mw.p1ForwardDamage.get(0), "P1's Prishe is not the one exchanging");
		assertEquals(3000, mw.p2ForwardDamage.get(0));
	}

	// ---- "[Self]" is this very card, not the first of its name ---------------------------------

	private static final String SOLDIER_CANDIDATE_ETB_23_068C = "When SOLDIER Candidate enters the field, choose 1 "
			+ "Forward opponent controls. SOLDIER Candidate and the chosen Forward deal damage equal to their "
			+ "respective power to the other.";

	/** Resolves {@code source}'s first auto ability for P2 against P1's Forward at {@code target}. */
	private static void resolveForP2Against(MainWindow mw, CardData source, int target) {
		GameContext ctx = mw.buildGameContext(false);
		ctx.preloadTargets(List.of(new ForwardTarget(true, target, ForwardTarget.CardZone.FORWARD)));
		ActionResolver.parse(source.autoAbilities().get(0).effectText(), source).accept(ctx);
		resolveStack(mw);
	}

	@Test
	void theSecondSoldierCandidateTakesItsOwnShareOfTheExchange() {
		MainWindow mw = new MainWindow();
		CardData older = dealtMulticard("SOLDIER Candidate", 2, 5000, SOLDIER_CANDIDATE_ETB_23_068C);
		CardData newer = dealtMulticard("SOLDIER Candidate", 2, 5000, SOLDIER_CANDIDATE_ETB_23_068C);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, older);
		mw.p2ForwardDamage.set(0, 2000);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, newer);
		placeP1Forward(mw, makeForward("Target", "Fire", 3, 4000));

		resolveForP2Against(mw, newer, 0);

		assertTrue(mw.p1ForwardCards.isEmpty(), "5000 breaks the 4000 Forward");
		assertEquals(List.of(older, newer), mw.p2ForwardCards, "the copy already there is not the one hit");
		assertEquals(List.of(2000, 4000), mw.p2ForwardDamage);
	}

	@Test
	void aSelfAndChosenDamageHitsTheCopyResolvingIt() {
		String masterMonk = "When Master Monk enters the field, choose up to 2 Forwards. Deal them and Master Monk "
				+ "4000 damage.";
		MainWindow mw = new MainWindow();
		CardData older = dealtMulticard("Master Monk", 3, 9000, masterMonk);
		CardData newer = dealtMulticard("Master Monk", 3, 9000, masterMonk);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, older);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, newer);
		placeP1Forward(mw, makeForward("Target", "Fire", 3, 9000));

		resolveForP2Against(mw, newer, 0);

		assertEquals(List.of(0, 4000), mw.p2ForwardDamage);
	}

	@Test
	void aPrisheThatHasLeftExchangesNothingThoughTheOpponentHasOne() {
		MainWindow mw = new MainWindow();
		CardData mine = dealt("Prishe", "Earth", "Forward", 6, 9000, "Monk", "XI", PRISHE_ETB_28_069L);
		CardData theirs = dealt("Prishe", "Earth", "Forward", 6, 9000, "Monk", "XI", PRISHE_ETB_28_069L);
		placeP1Forward(mw, mine);
		placeP1Forward(mw, makeForward("Weak", "Fire", 2, 3000));
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, theirs);
		mw.buildGameContext(true).forceTargetToBreakZone(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD));

		resolveForP2Against(mw, theirs, 1);

		assertEquals(List.of(mine, mw.p1ForwardCards.get(1)), mw.p1ForwardCards, "the Weak Forward survives");
		assertEquals(List.of(0, 0), mw.p1ForwardDamage, "neither P1 Forward takes any damage");
	}

	@Test
	void aPrishePlayedBackBeforeHerExchangeResolvesIsNotTheOneExchanging() {
		MainWindow control = new MainWindow();
		placeP1Forward(control, makeForward("Target", "Fire", 3, 4000));
		placeP2Forward(control, dealt("Prishe", "Earth", "Forward", 6, 9000, "Monk", "XI", PRISHE_ETB_28_069L));
		assertEquals(1, control.gameState.getStack().size());
		resolveStack(control);
		assertTrue(control.p1ForwardCards.isEmpty(), "left alone, she breaks the Target");
		assertEquals(List.of(4000), control.p2ForwardDamage);

		MainWindow mw = new MainWindow();
		CardData target = makeForward("Target", "Fire", 3, 4000);
		placeP1Forward(mw, target);
		CardData prishe = dealt("Prishe", "Earth", "Forward", 6, 9000, "Monk", "XI", PRISHE_ETB_28_069L);
		placeP2Forward(mw, prishe);
		assertEquals(1, mw.gameState.getStack().size());
		mw.breakP2Forward(0);
		assertTrue(mw.gameState.getP2BreakZone().remove(prishe));
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, prishe);
		resolveStack(mw);
		assertEquals(List.of(target), mw.p1ForwardCards, "the Prishe there now deals nothing");
		assertEquals(List.of(0), mw.p1ForwardDamage);
		assertEquals(List.of(0), mw.p2ForwardDamage, "nor takes anything");
	}

	@Test
	void aPowerReadForACardPlayedBackIsItsPowerWhenItLeft() {
		String striker = "When Striker attacks, choose 1 Forward opponent controls. Deal it damage equal to "
				+ "Striker's power.";
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Target", "Fire", 3, 10000));
		CardData card = makeTextCard("Striker", "Fire", "Forward", 3, 5000, "Warrior", striker);
		placeP2Forward(mw, card);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(card, false);
		assertEquals(1, mw.gameState.getStack().size());
		mw.p2ForwardPowerBoost.set(0, 3000);
		mw.breakP2Forward(0);
		assertTrue(mw.gameState.getP2BreakZone().remove(card));
		placeP2Forward(mw, card);
		resolveStack(mw);
		assertEquals(5000, mw.effectiveP2ForwardPower(0));
		assertEquals(List.of(8000), mw.p1ForwardDamage, "the 8000 it had as it left, not the new card's 5000");
	}

	private static final String YUNA_ACTION_28_111H = "Dull active Yuna and 1 active Category X Character: Search "
			+ "for 1 Job Gullwings Forward and play it onto the field. You can only use this ability during your turn "
			+ "and only once per turn.";

	@Test
	void yunaCannotPayBothDullCostsAlone() {
		for (boolean partner : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			mw.gameState.startFirstTurn(GameState.Player.P2);
			while (mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1) mw.gameState.advancePhase();
			CardData yuna = dealt("Yuna", "Water", "Forward", 4, 8000, "Gullwings", "X", YUNA_ACTION_28_111H);
			mw.suppressAutoAbilityForNextCards = 1;
			placeP2Forward(mw, yuna);
			if (partner) {
				mw.suppressAutoAbilityForNextCards = 1;
				placeP2Forward(mw, TestCards.makeCategoryForward("Paine", "Water", "X"));
			}
			assertEquals(partner, mw.canActivateAbility(yuna.actionAbilities().get(0), false, CardState.ACTIVE, -1, yuna, false),
					"partner " + partner);
		}
	}

	// =========================================================================================
	// Opus 27 sweep. 27-101L Sin's "(select as many as possible)" was read as "up to", and so were
	// 29-080C Chaos's and 24-033L Bhunivelze's (their tests above now pin min(N, eligible)).
	// 27-067C Pictomancer (XIV) dropped ", then discard 1 card"; 27-032R Laguna's "due to the ability
	// of Card Name Squall" went unread; 27-095H Gau's "Dull 2 active Characters of cost 2 or less"
	// was not a cost at all; 27-055R Ignis cancelled anything choosing a card of his controller's;
	// 27-062L Krile (XIV) played from hand whatever her payment's Elements. And the quoted passive a
	// card's own "If you control …" hands it was dropped: 27-072R Riddar and 27-122S Wuk Lamat, with
	// 4-135R Beatrix, 22-031H Squall, 17-062C Ricard and 10-087R Willis beside them. 27-083R
	// Seifer's missing closing quote is fixed in the ETL.
	// =========================================================================================

	@Test
	void aSelectionThatCannotFallShortIsNotAskedWhenTheBoardHoldsNoMore() {
		// P1 selects for P2's effect. Nothing is left to decide, so the picker never opens — an
		// exact-count picker would have waited for a second Forward that is not there.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Only", "Fire", 3, 7000));
		GameContext p2 = mw.buildGameContext(false);
		List<ForwardTarget> picks = assertTimeoutPreemptively(Duration.ofSeconds(30),
				() -> p2.opponentSelectsOwnCharacters(2, false, null, null, null, -1, null,
						true, false, false, "2 Forwards"));
		assertEquals(List.of(p1Fwd(0)), picks);
	}

	private static final String PICTOMANCER_27_067C_ADD = "choose 1 card in your Break Zone. If you control a "
			+ "Multi-Element Forward, add it to your hand, then discard 1 card.";

	@Test
	void pictomancerDiscardsAfterTheAddAndOnlyUnderItsCondition() {
		ForwardTarget relic = new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE);
		CardData pictomancer = makeForward("Pictomancer (XIV)", "Earth", 3, 7000);
		for (boolean met : new boolean[] { false, true }) {
			GameContext ctx = mock(GameContext.class);
			when(ctx.consumePreloadedTargets()).thenReturn(List.of(relic));
			when(ctx.controlConditionMet(any())).thenReturn(met);
			ActionResolver.parse(PICTOMANCER_27_067C_ADD, pictomancer).accept(ctx);
			if (met) {
				InOrder order = inOrder(ctx);
				order.verify(ctx).addTargetToHand(relic);
				order.verify(ctx).selfDiscard(1);
			} else {
				verify(ctx, never()).addTargetToHand(any());
				verify(ctx, never()).selfDiscard(anyInt());
			}
		}
	}

	@Test
	void anAddWhoseTrailingEffectDoesNotReadIsLeftUnread() {
		assertNull(ActionResolver.parse(
				"Choose 1 card in your Break Zone. Add it to your hand, then frobnicate the moon.", null));
	}

	private static final String LAGUNA_27_032R = "select 1 of the 2 following actions. If Laguna entered the field "
			+ "due to the ability of Card Name Squall, select up to 2 of the 2 following actions instead. "
			+ "\"Choose 1 dull Forward. Break it.\" \"Your opponent discards 1 card.\"";

	@Test
	void lagunaUpgradesWhenSquallsAbilityPutHimOut() {
		CardData laguna = makeForward("Laguna", "Ice", 4, 8000);
		assertSelectUpgrade(LAGUNA_27_032R, laguna,
				ctx -> when(ctx.enteredFieldByAbilityOfCardName(laguna, "Squall")).thenReturn(true), 2, true);
	}

	@Test
	void aCardRemembersTheNameOfWhoseAbilityPutItOut() {
		MainWindow mw = new MainWindow();
		CardData laguna = makeForward("Laguna", "Ice", 4, 8000);
		CardData cast = makeForward("Cast", "Ice", 2, 5000);
		mw.currentAbilitySource = makeForward("Squall", "Ice", 2, 5000);
		placeP2Forward(mw, laguna);
		mw.currentAbilitySource = null;
		placeP2Forward(mw, cast);
		GameContext ctx = mw.buildGameContext(false);
		assertTrue(ctx.enteredFieldByAbilityOfCardName(laguna, "Squall"), "put out by Squall's ability");
		assertFalse(ctx.enteredFieldByAbilityOfCardName(laguna, "Rinoa"), "and Squall is not Rinoa");
		assertFalse(ctx.enteredFieldByAbilityOfCardName(cast, "Squall"), "nothing was resolving");
	}

	private static final String GAU_27_095H_ACTION = "Dull 2 active Characters of cost 2 or less: Until the end "
			+ "of the turn, Gau gains +5000 power and Brave.";

	@Test
	void gausDullCostIsAnActionAbilityWithACostCeiling() {
		List<ActionAbility> abilities = CardData.parseActionAbilities(GAU_27_095H_ACTION);
		assertEquals(1, abilities.size(), "a cost, not a field ability");
		DullForwardCost dfc = abilities.get(0).dullForwardCosts().get(0);
		assertEquals(2, dfc.count());
		assertEquals(2, dfc.maxCost());
		MainWindow mw = new MainWindow();
		assertTrue(mw.autoAbilityTriggers.dullForwardCostMatches(dfc, makeForward("Two", "Water", 2, 5000)));
		assertFalse(mw.autoAbilityTriggers.dullForwardCostMatches(dfc, makeForward("Three", "Water", 3, 5000)));
	}

	private static final String IGNIS_27_055R_ACTION = "Dull 2 active Job Retainer: Choose 1 ability that is "
			+ "choosing a Card Name Noctis or Job Retainer you control. Cancel its effect.";

	@Test
	void ignisCancelsOnlyAnAbilityChoosingNoctisOrARetainer() {
		for (boolean noctis : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			CardData ignis = makeForward("Ignis", "Earth", 4, 8000, CardData.parseActionAbilities(IGNIS_27_055R_ACTION));
			placeP1Forward(mw, ignis);                                                         // P1 idx 0
			placeP1Forward(mw, noctis ? makeForward("Noctis", "Light", 5, 9000)
					: TestCards.makeForwardWithJob("Gladiolus", "Earth", 4, 8000, "Retainer"));  // P1 idx 1
			placeP1Forward(mw, makeForward("Bystander", "Fire", 2, 5000));                     // P1 idx 2

			StackEntry atBystander = p2AbilityChoosing(mw, p1Fwd(2));
			StackEntry atProtected = p2AbilityChoosing(mw, p1Fwd(1));
			// One entry in reach, so the pick is made without a dialog.
			ActionResolver.parse(ignis.actionAbilities().get(0).effectText(), ignis)
					.accept(mw.buildGameContext(true));

			assertTrue(mw.cancelledStackEntries.contains(atProtected), noctis ? "Noctis" : "a Retainer");
			assertFalse(mw.cancelledStackEntries.contains(atBystander), "neither Noctis nor a Retainer");
		}
	}

	@Test
	void ignisCannotBeUsedWhileNothingOfHisIsBeingChosen() {
		MainWindow mw = new MainWindow();
		CardData ignis = makeForward("Ignis", "Earth", 4, 8000, CardData.parseActionAbilities(IGNIS_27_055R_ACTION));
		placeP1Forward(mw, ignis);                                                                 // idx 0
		placeP1Forward(mw, TestCards.makeForwardWithJob("Retainer A", "Earth", 3, 7000, "Retainer")); // idx 1
		placeP1Forward(mw, TestCards.makeForwardWithJob("Retainer B", "Earth", 3, 7000, "Retainer")); // idx 2
		placeP1Forward(mw, makeForward("Bystander", "Fire", 2, 5000));                             // idx 3

		p2AbilityChoosing(mw, p1Fwd(3));
		assertFalse(canUseOnlyAbility(mw, ignis), "the only entry is choosing a Forward he does not protect");
		p2AbilityChoosing(mw, p1Fwd(1));
		assertTrue(canUseOnlyAbility(mw, ignis));
	}

	@Test
	void theCancelsCardFilterDecodesOnlyWhenItNamesCards() {
		Predicate<CardData> filter = ActionResolver.cancelChoosingOwnMatching(IGNIS_27_055R_ACTION.split(": ", 2)[1]);
		assertNotNull(filter);
		assertTrue(filter.test(makeForward("Noctis", "Light", 5, 9000)));
		assertTrue(filter.test(TestCards.makeForwardWithJob("Gladiolus", "Earth", 4, 8000, "Retainer")));
		assertFalse(filter.test(makeForward("Prompto", "Fire", 2, 5000)));
		assertNull(ActionResolver.cancelChoosingOwnMatching(
				"Choose 1 ability that is choosing a Forward you control. Cancel its effect."),
				"17-123L Minwu names a card type, not cards");
	}

	private static final String KRILE_27_062L_ACTION = "《3》《Dull》: If the cost to use this ability was paid with "
			+ "CP of 3 or more different Elements, play 1 Character of cost 5 or less from your hand onto the "
			+ "field. You can only use this ability during your Main Phase.";

	@Test
	void anAbilityPaymentCountsTheElementsItsCardsCanCover() {
		MainWindow mw = new MainWindow();
		TestCards.placeBackup(mw, TestCards.makeBackup("Two-Tone", "Fire/Ice", 2), false); // slot 0
		TestCards.placeBackup(mw, TestCards.makeBackup("Fire A", "Fire", 2), false);       // slot 1
		TestCards.placeBackup(mw, TestCards.makeBackup("Fire B", "Fire", 2), false);       // slot 2
		CardData held = makeForward("Held", "Earth", 3, 7000);
		mw.gameState.getIdentity().put(held, false);
		mw.gameState.getP2Hand().add(held);
		AutoAbilityTriggers t = mw.autoAbilityTriggers;

		assertEquals(2, t.paidCpElementCount(false, List.of(0, 1, 2), List.of(), Map.of()),
				"the Fire/Ice Backup pays in Ice, so the two Fires make one Element between them");
		assertEquals(3, t.paidCpElementCount(false, List.of(0, 1), List.of(0), Map.of()),
				"Ice, Fire and the discarded Earth card");
		assertEquals(1, t.paidCpElementCount(false, List.of(1, 2), List.of(), Map.of()));
		assertEquals(2, t.paidCpElementCount(false, List.of(1), List.of(), Map.of(3, "Water")),
				"a Backup broken for CP pays in the Element it was broken for");
	}

	/** P2's Krile (XIV) pays her 《3》 by dulling Backups of {@code elements}, with a cost-3 Forward in hand. */
	private static MainWindow krileUsesHerAbility(String... elements) {
		MainWindow mw = new MainWindow();
		CardData krile = makeForward("Krile (XIV)", "Earth", 2, 5000, CardData.parseActionAbilities(KRILE_27_062L_ACTION));
		placeP2Forward(mw, krile);
		List<Integer> dulls = new ArrayList<>();
		for (int i = 0; i < elements.length; i++) {
			TestCards.placeBackup(mw, TestCards.makeBackup("B" + i, elements[i], 2), false);
			dulls.add(i);
		}
		CardData held = makeForward("Held", "Earth", 3, 7000);
		mw.gameState.getIdentity().put(held, false);
		mw.gameState.getP2Hand().add(held);
		assertTrue(mw.autoAbilityTriggers.executeP2AbilityActivation(krile.actionAbilities().get(0), krile,
				() -> {}, dulls, new ArrayList<>(), 0));
		return mw;
	}

	@Test
	void krilePlaysFromHandWhenHerCostCameInThreeElements() {
		MainWindow mw = krileUsesHerAbility("Fire", "Ice", "Wind");
		assertEquals(3, mw.abilityPaymentElementCounts.get(mw.gameState.peekStack()),
				"counted as it was paid and carried on the entry");
		resolveStack(mw);
		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c.name().equals("Held")));
		assertTrue(mw.abilityPaymentElementCounts.isEmpty(), "spent by the resolution");
	}

	@Test
	void krilePlaysNothingWhenHerCostCameInTwoElements() {
		MainWindow mw = krileUsesHerAbility("Fire", "Fire", "Ice");
		resolveStack(mw);
		assertTrue(mw.p2ForwardCards.stream().noneMatch(c -> c.name().equals("Held")));
		assertEquals(1, mw.gameState.getP2Hand().size());
	}

	@Test
	void krilesConditionGuardsHerPlayRatherThanBeingDropped() {
		CardData krile = makeForward("Krile (XIV)", "Earth", 2, 5000, CardData.parseActionAbilities(KRILE_27_062L_ACTION));
		assertEquals("IfAbilityPaidWithNElements",
				ActionResolver.matchedPatternName(krile.actionAbilities().get(0).effectText(), krile));
	}

	private static final String RIDDAR_27_072R = "If you control 3 or more Forwards, Riddar gains \"If Riddar is "
			+ "dealt damage by your opponent's abilities, the damage becomes 0 instead.\"";

	@Test
	void riddarsShieldHoldsOnlyWithThreeForwards() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, dealt("Riddar", "Earth", "Forward", 3, 7000, "Knight", "XIV", RIDDAR_27_072R));
		placeP1Forward(mw, makeForward("Ally", "Earth", 2, 5000));
		mw.currentAbilitySource = makeForward("Caster", "Wind", 3, 5000);
		mw.currentAbilitySourceIsP1 = false;
		try {
			assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false),
					"two Forwards: the grant is not his");
			placeP1Forward(mw, makeForward("Ally 2", "Earth", 2, 5000));
			assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false),
					"three Forwards: an opposing ability's damage becomes 0");
			assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false),
					"battle damage is no ability's");
		} finally {
			mw.currentAbilitySource = null;
		}
	}

	private static final String BEATRIX_4_135R = "If you control Card Name Steiner, Beatrix gains +1000 power and "
			+ "\"If Beatrix is dealt damage by your opponent's abilities, the damage becomes 0 instead.\"";
	private static final String RICARD_17_062C = "If you control a Category II Forward other than Ricard, Ricard "
			+ "gains +1000 power and \"Summons and abilities of your opponent must choose Ricard if possible.\"";
	private static final String WILLIS_10_087R = "If you control a Card Name Judge of Wings, Willis gains +3000 "
			+ "power, \"Willis must attack once per turn if possible.\" and \"When Willis is put from the field into "
			+ "the Break Zone, choose 1 Forward of cost 4 or less opponent controls. Break it.\"";

	@Test
	void aConditionalSelfGrantIsTheCardsOwnAbilityOnlyWhileItsConditionHolds() {
		MainWindow mw = new MainWindow();
		CardData beatrix = dealt("Beatrix", "Lightning", "Forward", 4, 7000, "Knight", "IX", BEATRIX_4_135R);
		CardData ricard  = dealt("Ricard", "Lightning", "Forward", 2, 5000, "Dragoon", "II", RICARD_17_062C);
		CardData willis  = dealt("Willis", "Wind", "Forward", 3, 7000, "Sky Pirate", "V", WILLIS_10_087R);
		placeP1Forward(mw, beatrix);
		placeP1Forward(mw, ricard);
		placeP1Forward(mw, willis);
		mw.currentAbilitySource = makeForward("Caster", "Wind", 3, 5000);
		mw.currentAbilitySourceIsP1 = false;
		try {
			assertEquals(5000, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false));
			assertFalse(mw.mustBeChosenByOpponent(ricard, false));
			assertFalse(mw.selfMustAttackOncePerTurn(willis));

			placeP1Forward(mw, makeForward("Steiner", "Ice", 3, 7000));
			placeP1Forward(mw, makeCategoryForward("Firion", "Fire", "II"));
			placeP1Forward(mw, makeForward("Judge of Wings", "Wind", 2, 5000));
			assertEquals(0, mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false),
					"4-135R Beatrix beside Steiner");
			assertTrue(mw.mustBeChosenByOpponent(ricard, false), "17-062C Ricard beside a Category II Forward");
			assertTrue(mw.selfMustAttackOncePerTurn(willis), "10-087R Willis beside the Judge of Wings");
		} finally {
			mw.currentAbilitySource = null;
		}
	}

	private static final String WUK_LAMAT_27_122S = "If you control 7 or more Characters, Wuk Lamat gains \"If a "
			+ "Forward you control deals damage to a Forward, the damage increases by 2000 instead.\"";

	/** P1's Wuk Lamat — her field ability alone, so nothing triggers — and {@code others} Forwards beside her. */
	private static MainWindow wukLamatWith(int others) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, dealt("Wuk Lamat", "Earth", "Forward", 5, 9000, "Warrior", "XIV", WUK_LAMAT_27_122S));
		for (int i = 0; i < others; i++) placeP1Forward(mw, makeForward("Ally " + i, "Earth", 2, 5000));
		return mw;
	}

	@Test
	void wukLamatsTeamBoostNeedsSevenCharacters() {
		MainWindow six = wukLamatWith(5);
		assertEquals(0, six.friendlyElementForwardCombatBoost(six.p1ForwardCards.get(1), true));
		MainWindow seven = wukLamatWith(6);
		assertEquals(2000, seven.friendlyElementForwardCombatBoost(seven.p1ForwardCards.get(1), true));
	}

	@Test
	void wukLamatsBoostReachesAForwardsAbilityDamageButNotABackups() {
		MainWindow mw = wukLamatWith(6);
		mw.currentAbilitySourceIsP1 = true;
		try {
			mw.currentAbilitySource = mw.p1ForwardCards.get(1);
			assertEquals(7000, mw.damageResolver.applyCasterSideElementForwardDamageBoosts(5000));
			mw.currentAbilitySource = TestCards.makeBackup("Helper", "Earth", 2);
			assertEquals(5000, mw.damageResolver.applyCasterSideElementForwardDamageBoosts(5000));
		} finally {
			mw.currentAbilitySource = null;
		}
	}

	// Jack Garland 27-111L: "Jack Garland cannot be chosen by your opponent's abilities of Characters
	// with the named Job." The Job is the one he named as he entered, held against him on the board.
	private static final String JACK_GARLAND_27_111L_SHIELD = "Jack Garland cannot be chosen by your "
			+ "opponent's abilities of Characters with the named Job.";

	private static CardData jackGarlandNaming(MainWindow mw, String job) {
		CardData jack = makeForwardWithText("Jack Garland", "Dark", 4, 9000, JACK_GARLAND_27_111L_SHIELD);
		placeP1Forward(mw, jack);
		if (job != null) mw.gameState.setNamedJob(jack, job);
		return jack;
	}

	@Test
	void jackGarlandTurnsAsideOnlyAbilitiesOfTheJobHeNamed() {
		MainWindow mw = new MainWindow();
		CardData jack = jackGarlandNaming(mw, "Warrior");
		CardData warrior = TestCards.makeForwardWithJob("Galuf", "Earth", 3, 7000, "Warrior");
		CardData knight = TestCards.makeForwardWithJob("Cecil", "Dark", 3, 7000, "Knight");

		assertTrue(mw.isProtectedFromChoice(jack, true, false, false, warrior), "a Warrior's ability cannot choose him");
		assertFalse(mw.isProtectedFromChoice(jack, true, false, false, knight), "another Job's can");
		assertFalse(mw.isProtectedFromChoice(jack, true, false, true, makeSummon("Odin", "Dark", 3, "")),
				"a Summon is not a Character");
		assertFalse(mw.isProtectedFromChoice(jack, true, true, false, warrior), "his own controller's Warriors can");
	}

	@Test
	void jackGarlandWithNoNamedJobIsChosenFreely() {
		MainWindow mw = new MainWindow();
		CardData jack = jackGarlandNaming(mw, null);
		assertFalse(mw.isProtectedFromChoice(jack, true, false, false,
				TestCards.makeForwardWithJob("Galuf", "Earth", 3, 7000, "Warrior")));
	}

	@Test
	void jackGarlandsShieldHoldsWhenTheOpponentSelects() {
		for (String job : new String[] { "Warrior", "Knight" }) {
			MainWindow mw = new MainWindow();
			jackGarlandNaming(mw, job);
			placeP1Forward(mw, makeForward("Bystander", "Fire", 2, 5000));
			mw.currentAbilitySource = TestCards.makeForwardWithJob("Galuf", "Earth", 3, 7000, "Warrior");
			mw.currentAbilitySourceIsP1 = false;
			TargetSpec spec = ActionResolver.targetSpec("Choose 1 Forward opponent controls. Break it.", null);
			List<ForwardTarget> eligible = new GameContextImpl(mw, false, false).eligibleCharacters(spec);
			assertEquals(job.equals("Warrior") ? Set.of(p1Fwd(1)) : Set.of(p1Fwd(0), p1Fwd(1)),
					Set.copyOf(eligible), "Jack named " + job);
		}
	}

	@Test
	void jackGarlandsShieldIsNotReadAsABlanketOne() {
		CardData jack = makeForwardWithText("Jack Garland", "Dark", 4, 9000, JACK_GARLAND_27_111L_SHIELD);
		assertFalse(ActionResolver.hasCannotBeChosenByOppFieldAbility(jack, false, 0));
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(JACK_GARLAND_27_111L_SHIELD, jack).accept(ctx);
		verify(ctx, never()).shieldNamedCardCannotBeChosen(any(), anyBoolean(), anyBoolean());
	}

	// 10-087R Willis and 21-051R Tiamat: an "If you control …" boost that hands over two quoted
	// abilities. Only the first was kept, so Willis's break trigger and Tiamat's damage shield were lost.
	private static final String TIAMAT_21_051R_GRANT = "If you control 7 or more Wind Characters, Tiamat gains "
			+ "\"Tiamat cannot be chosen by your opponent's Summons or abilities.\" and \"If Tiamat is dealt damage "
			+ "by your opponent's Summons or abilities, the damage becomes 0 instead.\"";

	@Test
	void eachQuotedGrantOfAConditionalBoostIsABoostOfItsOwn() {
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(WILLIS_10_087R, "Forward");
		assertEquals(2, boosts.size());
		assertEquals(3000, boosts.get(0).powerBonus());
		assertEquals("Willis must attack once per turn if possible.", boosts.get(0).specialText());
		assertEquals(0, boosts.get(1).powerBonus(), "the power is granted once");
		assertTrue(boosts.get(1).specialText().startsWith("When Willis is put from the field"));
		assertEquals(boosts.get(0).conditions(), boosts.get(1).conditions(), "under the same condition");
	}

	@Test
	void willisBreaksAForwardAsHeLeavesOnlyWithAJudgeOfWings() {
		for (boolean judge : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData victim = makeForward("Victim", "Fire", 3, 7000);
			placeP1Forward(mw, victim);
			CardData willis = makeFieldTextForward("Willis", "Lightning", 5000, WILLIS_10_087R);
			placeP2Forward(mw, willis);
			if (judge) placeP2Forward(mw, makeForward("Judge of Wings", "Wind", 2, 5000));
			mw.breakP2Forward(mw.p2ForwardCards.indexOf(willis));
			resolveStack(mw);
			assertEquals(!judge, mw.p1ForwardCards.contains(victim), "Judge of Wings: " + judge);
		}
	}

	@Test
	void tiamatTakesNoAbilityDamageOnlyAtSevenWindCharacters() {
		for (int others : new int[] { 5, 6 }) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeFieldTextForward("Tiamat", "Wind", 8000, TIAMAT_21_051R_GRANT));
			for (int i = 0; i < others; i++) placeP1Forward(mw, makeForward("Wind " + i, "Wind", 2, 5000));
			mw.currentAbilitySource = makeForward("Caster", "Fire", 3, 5000);
			mw.currentAbilitySourceIsP1 = false;
			assertEquals(others == 6 ? 0 : 5000,
					mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false),
					(others + 1) + " Wind Characters");
		}
	}

	// Capricious Thief 2-059C and Folka 22-104R: "cannot be chosen by your opponent's Summons or
	// abilities" held to one player's turn. Neither was honoured; read without its window, either would
	// be a standing shield.
	private static final String CAPRICIOUS_THIEF_2_059C = "Capricious Thief cannot be chosen by your "
			+ "opponent's Summons or abilities during your opponent's turn.";
	private static final String FOLKA_22_104R = "Damage 3 -- Folka gains \"During your turn, Folka cannot be "
			+ "chosen by your opponent's Summons or abilities.\" and \"During your turn, if Folka is dealt "
			+ "damage, the damage becomes 0 instead.\"";

	/** {@code card} alone on P1's field, {@code damage} points in P1's Damage Zone, on {@code turnIsP1}'s turn. */
	private static MainWindow turnHeldShieldBoard(CardData card, int damage, boolean turnIsP1) {
		MainWindow mw = boardWithP1Damage(damage, 0);
		mw.gameState.startFirstTurn(turnIsP1 ? GameState.Player.P1 : GameState.Player.P2);
		placeP1Forward(mw, card);
		return mw;
	}

	@Test
	void capriciousThiefIsShieldedOnlyDuringTheOpposingTurn() {
		CardData caster = makeForward("Caster", "Fire", 3, 5000);
		for (boolean p1Turn : new boolean[] { true, false }) {
			CardData thief = makeFieldTextForward("Capricious Thief", "Wind", 5000, CAPRICIOUS_THIEF_2_059C);
			MainWindow mw = turnHeldShieldBoard(thief, 0, p1Turn);
			String when = p1Turn ? "on his own turn" : "on the opposing turn";
			assertEquals(!p1Turn, mw.isProtectedFromChoice(thief, true, false, false, caster), "abilities " + when);
			assertEquals(!p1Turn, mw.isProtectedFromChoice(thief, true, false, true, null), "Summons " + when);
			assertFalse(mw.isProtectedFromChoice(thief, true, true, false, caster), "his own side " + when);
		}
	}

	@Test
	void capriciousThiefsShieldHoldsWhenTheOpponentSelects() {
		for (boolean p1Turn : new boolean[] { true, false }) {
			MainWindow mw = turnHeldShieldBoard(
					makeFieldTextForward("Capricious Thief", "Wind", 5000, CAPRICIOUS_THIEF_2_059C), 0, p1Turn);
			placeP1Forward(mw, makeForward("Bystander", "Fire", 2, 5000));
			mw.currentAbilitySource = makeForward("Caster", "Fire", 3, 5000);
			mw.currentAbilitySourceIsP1 = false;
			TargetSpec spec = ActionResolver.targetSpec("Choose 1 Forward opponent controls. Break it.", null);
			assertEquals(p1Turn ? Set.of(p1Fwd(0), p1Fwd(1)) : Set.of(p1Fwd(1)),
					Set.copyOf(new GameContextImpl(mw, false, false).eligibleCharacters(spec)),
					p1Turn ? "his controller's turn" : "the opposing turn");
		}
	}

	@Test
	void folkaIsShieldedOnlyOnHerOwnTurnAtThreeDamage() {
		CardData caster = makeForward("Caster", "Fire", 3, 5000);
		for (int damage : new int[] { 2, 3 }) {
			for (boolean p1Turn : new boolean[] { true, false }) {
				CardData folka = makeFieldTextForward("Folka", "Water", 7000, FOLKA_22_104R);
				MainWindow mw = turnHeldShieldBoard(folka, damage, p1Turn);
				mw.currentAbilitySource = caster;
				mw.currentAbilitySourceIsP1 = false;
				boolean held = damage >= 3 && p1Turn;
				String when = damage + " damage, " + (p1Turn ? "her turn" : "the opposing turn");
				assertEquals(held, mw.isProtectedFromChoice(folka, true, false, false, caster), "chosen, " + when);
				assertEquals(held, mw.isProtectedFromChoice(folka, true, false, true, null), "by a Summon, " + when);
				assertEquals(held ? 0 : 5000,
						mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, true, false),
						"ability damage, " + when);
				assertEquals(held ? 0 : 5000,
						mw.modifyIncomingDamage(true, ForwardTarget.CardZone.FORWARD, 0, 5000, false, false),
						"battle damage, " + when);
			}
		}
	}

	@Test
	void aTurnHeldShieldNeedsExactlyOneWindowAndItsOwnName() {
		CardData.TurnHeldChosenShield pre = CardData.selfCannotBeChosenByOppInTurn(
				"During your turn, Folka cannot be chosen by your opponent's Summons or abilities.", "Folka");
		assertNotNull(pre);
		assertTrue(pre.ownTurn());
		CardData.TurnHeldChosenShield post = CardData.selfCannotBeChosenByOppInTurn(CAPRICIOUS_THIEF_2_059C,
				"Capricious Thief");
		assertNotNull(post);
		assertFalse(post.ownTurn());
		assertNull(CardData.selfCannotBeChosenByOppInTurn(
				"Folka cannot be chosen by your opponent's Summons or abilities.", "Folka"),
				"no window: the standing shield's reader takes it");
		assertNull(CardData.selfCannotBeChosenByOppInTurn("During your turn, Folka cannot be chosen by your "
				+ "opponent's abilities during your opponent's turn.", "Folka"), "two windows are no reading");
		assertNull(CardData.selfCannotBeChosenByOppInTurn(CAPRICIOUS_THIEF_2_059C, "Folka"), "someone else's");
	}

	@Test
	void capriciousThiefsShieldIsNotReadAsAStandingOne() {
		CardData thief = makeFieldTextForward("Capricious Thief", "Wind", 5000, CAPRICIOUS_THIEF_2_059C);
		assertFalse(ActionResolver.hasCannotBeChosenByOppFieldAbility(thief, false, 0));
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(CAPRICIOUS_THIEF_2_059C, thief).accept(ctx);
		verify(ctx, never()).shieldNamedCardCannotBeChosen(any(), anyBoolean(), anyBoolean());
	}

	// =========================================================================================
	// Opus 26 sweep. A "Damage N --" printed ahead of an EX Burst was lost to the markup between it
	// and the trigger, so 12-054C Moogle (Crystal Hunt), 26-025C Kadaj and five others ran their
	// enters-the-field ability at any damage. "Sonon and the Card Name Yuffie you control gain Haste"
	// (26-052H; 6-115H Scott, 18-079R Fujin, 18-083R Raijin, 19-132S Snow) aimed at a card of that
	// whole name and reached neither. 26-109R Johnny's "activate Johnny and draw 1 card" took the draw
	// for part of a card name; 26-117R Yuna's "for every 10 cards in your Break Zone" was read flat;
	// 26-085L Vrtra's and 26-103L Azdaja's shield lost "until the end of your opponent's turn".
	// Fujin's and Raijin's "Damage 3 --" spelling of the two-recipient grant was not read at all.
	// =========================================================================================

	private static final String MOOGLE_12_054C = "Damage 3 -- [[ex]]EX BURST[[/]] When Moogle (Crystal Hunt) "
			+ "enters the field, draw 1 card.";
	private static final String GRAMPS_19_047C = "Damage 5 -- [[ex]]EX BURST[[/]] When Gramps enters the field, "
			+ "choose 1 Forward of cost 4 or more. Break it.";
	private static final String KADAJ_26_025C = "At the end of each of your turns, remove Kadaj from the game. At "
			+ "the end of your opponent's turn, play Kadaj onto the field.[[br]]Damage 3 -- [[ex]]EX BURST[[/]] When "
			+ "Kadaj enters the field, choose 1 Forward. Dull it.";

	@Test
	void aDamageGatedExBurstsArrivalIsGatedToo() {
		for (String[] c : new String[][] {
				{ "Moogle (Crystal Hunt)", MOOGLE_12_054C, "3" },
				{ "Gramps", GRAMPS_19_047C, "5" },
				{ "Kadaj", KADAJ_26_025C, "3" } }) {
			AutoAbility etf = CardData.parseAutoAbilities(c[1]).stream()
					.filter(a -> a.trigger().equals("enters the field")).findFirst().orElseThrow();
			assertEquals(Integer.parseInt(c[2]), etf.damageThreshold(), c[0]);
		}
	}

	@Test
	void moogleDrawsOnArrivalOnlyAtThreeDamage() {
		for (int damage : new int[] { 2, 3 }) {
			MainWindow mw = new MainWindow();
			for (int i = 0; i < 3; i++) {
				CardData d = makeForward("Deck " + i, "Fire", 2, 5000);
				mw.gameState.getIdentity().put(d, false);
				mw.gameState.getP2MainDeck().add(d);
			}
			for (int i = 0; i < damage; i++) mw.gameState.getP2DamageZone().add(makeForward("Dmg " + i, "Fire", 1, 1000));
			placeP2Forward(mw, dealt("Moogle (Crystal Hunt)", "Wind", "Forward", 3, 7000, "Moogle", "Crystal Hunt",
					MOOGLE_12_054C));
			resolveStack(mw);
			assertEquals(damage >= 3 ? 1 : 0, mw.gameState.getP2Hand().size(), damage + " damage");
		}
	}

	private static final String SONON_26_052H = "If you control a Card Name Yuffie, Sonon and the Card Name Yuffie "
			+ "you control gain Haste.[[br]]When Sonon forms a party with Card Name Yuffie and attacks, activate all "
			+ "the Backups you control. Draw 1 card.";

	@Test
	void sononAndYuffieGainHasteTogether() {
		for (boolean yuffie : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, dealt("Sonon", "Wind", "Forward", 4, 9000, "Warrior", "VII", SONON_26_052H));
			placeP1Forward(mw, makeForward("Bystander", "Wind", 2, 5000));
			if (yuffie) placeP1Forward(mw, makeForward("Yuffie", "Wind", 2, 5000));
			assertEquals(yuffie, mw.effectiveHasTrait(true, 0, CardData.Trait.HASTE), "Sonon, Yuffie: " + yuffie);
			assertFalse(mw.effectiveHasTrait(true, 1, CardData.Trait.HASTE), "another Forward, Yuffie: " + yuffie);
			if (yuffie) assertTrue(mw.effectiveHasTrait(true, 2, CardData.Trait.HASTE), "Yuffie");
		}
	}

	@Test
	void fujinAndTheSeiferForwardEachGainTheBoost() {
		MainWindow mw = new MainWindow();
		CardData fujin = makeFieldTextForward("Fujin", "Lightning", 5000, "If you control a Card Name Seifer, "
				+ "Fujin and the Card Name Seifer Forward you control gain +2000 power.");
		placeP1Forward(mw, fujin);
		placeP1Forward(mw, makeForward("Seifer", "Lightning", 3, 7000));
		placeP1Forward(mw, makeForward("Raijin", "Lightning", 2, 5000));
		assertEquals(7000, mw.effectiveP1ForwardPower(0), "Fujin");
		assertEquals(9000, mw.effectiveP1ForwardPower(1), "Seifer");
		assertEquals(5000, mw.effectiveP1ForwardPower(2), "neither");
		FieldPowerGrant partner = fujin.ifControlBoosts().get(1).targetFilter();
		assertTrue(partner.inclForwards() && !partner.inclBackups() && !partner.inclMonsters(), "Forwards only");
	}

	private static final String FUJIN_18_079R = "If you control a Card Name Seifer, Fujin and the Card Name Seifer "
			+ "Forward you control gain +2000 power.[[br]]   Damage 3 -- Fujin and the Card Name Seifer Forward you "
			+ "control gain +2000 power and \"This Forward cannot be chosen by your opponent's Summons.\"";
	private static final String RAIJIN_18_083R = "If you control a Card Name Seifer, Raijin and the Card Name Seifer "
			+ "Forward you control gain +2000 power.[[br]]   Damage 3 -- Raijin and the Card Name Seifer Forward you "
			+ "control gain +2000 power and \"This Forward cannot be chosen by your opponent's abilities.\"";

	/** {@code name} printing {@code text}, with a Seifer Forward beside it when {@code seifer}, at {@code damage}. */
	private static MainWindow seiferPairBoard(String name, String text, int damage, boolean seifer) {
		MainWindow mw = boardWithP1Damage(damage, 0);
		placeP1Forward(mw, dealt(name, "Lightning", "Forward", 2, 5000, "Disciplinary Committee Member", "VIII", text));
		if (seifer) placeP1Forward(mw, makeForward("Seifer", "Lightning", 3, 7000));
		return mw;
	}

	@Test
	void fujinAndSeiferGainTheDamageThreeGrantTogether() {
		for (int damage : new int[] { 2, 3 }) {
			for (boolean seifer : new boolean[] { false, true }) {
				MainWindow mw = seiferPairBoard("Fujin", FUJIN_18_079R, damage, seifer);
				boolean gated = damage >= 3;
				String when = damage + " damage, Seifer: " + seifer;
				CardData fujin = mw.p1ForwardCards.get(0);
				assertEquals(5000 + (seifer ? 2000 : 0) + (gated ? 2000 : 0), mw.effectiveP1ForwardPower(0), "Fujin, " + when);
				assertEquals(gated, mw.isProtectedFromChoice(fujin, true, false, true, null), "Fujin vs a Summon, " + when);
				assertFalse(mw.isProtectedFromChoice(fujin, true, true, true, null), "her own Summons, " + when);
				if (!seifer) continue;
				CardData s = mw.p1ForwardCards.get(1);
				assertEquals(9000 + (gated ? 2000 : 0), mw.effectiveP1ForwardPower(1), "Seifer, " + when);
				assertEquals(gated, mw.isProtectedFromChoice(s, true, false, true, null), "Seifer vs a Summon, " + when);
			}
		}
	}

	@Test
	void raijinsDamageThreeShieldHoldsWhenTheOpponentSelects() {
		for (int damage : new int[] { 2, 3 }) {
			MainWindow mw = seiferPairBoard("Raijin", RAIJIN_18_083R, damage, true);
			placeP1Forward(mw, makeForward("Bystander", "Fire", 2, 5000));
			mw.currentAbilitySource = makeForward("Caster", "Fire", 3, 5000);
			mw.currentAbilitySourceIsP1 = false;
			TargetSpec spec = ActionResolver.targetSpec("Choose 1 Forward opponent controls. Break it.", null);
			assertEquals(damage >= 3 ? Set.of(p1Fwd(2)) : Set.of(p1Fwd(0), p1Fwd(1), p1Fwd(2)),
					Set.copyOf(new GameContextImpl(mw, false, false).eligibleCharacters(spec)), damage + " damage");
		}
	}

	@Test
	void aDamageGatedPairGrantCarryingMoreIsLeftUnread() {
		assertEquals(List.of(), CardData.parseIfControlBoosts("Damage 3 -- Fujin and the Card Name Seifer Forward "
				+ "you control gain +2000 power and Brave.", "Forward"));
	}

	@Test
	void snowsShieldCoversTheLightningSheProtects() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldTextForward("Snow", "Ice", 8000, "If you control a Card Name Lightning, Snow and "
				+ "the Card Name Lightning you control gain \"This Character cannot be chosen by your opponent's "
				+ "Summons.\""));
		CardData lightning = makeForward("Lightning", "Lightning", 3, 7000);
		placeP1Forward(mw, lightning);
		CardData caster = makeForward("Caster", "Fire", 3, 5000);
		assertTrue(mw.isProtectedFromChoice(lightning, true, false, true, null), "by a Summon");
		assertFalse(mw.isProtectedFromChoice(lightning, true, false, false, caster), "by an ability");
		assertTrue(mw.isProtectedFromChoice(mw.p1ForwardCards.get(0), true, false, true, null), "Snow herself");
	}

	private static final String JOHNNY_26_109R = "When a Card Name Tifa enters your field, activate Johnny and draw "
			+ "1 card. This effect will trigger only once per turn.";

	@Test
	void johnnyActivatesAndDrawsWhenTifaArrives() {
		MainWindow mw = new MainWindow();
		CardData deck = makeForward("Deck", "Water", 2, 5000);
		mw.gameState.getIdentity().put(deck, false);
		mw.gameState.getP2MainDeck().add(deck);
		CardData johnny = makeTextCard("Johnny", "Water", "Backup", 3, 0, "Bartender", JOHNNY_26_109R);
		mw.gameState.getIdentity().put(johnny, false);
		placeP2Backup(mw, 0, johnny);
		mw.p2BackupStates[0] = CardState.DULL;
		placeP2Forward(mw, makeForward("Tifa", "Earth", 3, 7000));
		resolveStack(mw);
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0], "Johnny activated");
		assertEquals(List.of(deck), mw.gameState.getP2Hand(), "and drew");
	}

	@Test
	void anActivateWithAnUnreadEffectJoinedOnIsLeftUnread() {
		CardData johnny = makeTextCard("Johnny", "Water", "Backup", 3, 0, "Bartender", "");
		assertNull(ActionResolverState.tryParseActivateNamedCard("activate Johnny and draw 1 card.", johnny),
				"the plain activate does not take the draw for a name");
		assertNull(ActionResolverState.tryParseActivateNamedCardAndEffect(
				"activate Johnny and juggle 1 card.", johnny), "the joined effect must read");
		assertNotNull(ActionResolverState.tryParseActivateNamedCard(
				"Activate Card Name Tidus and Card Name Yuna you control.", johnny), "a Card Name list is still one target");
	}

	private static final String YUNA_26_117R_GATED = "Damage 6 -- When Yuna attacks, until the end of the turn, all "
			+ "the Forwards opponent controls lose 5000 power for every 10 cards in your Break Zone.";

	@Test
	void yunasLossScalesWithEveryTenCardsInHerBreakZone() {
		AutoAbility attack = CardData.parseAutoAbilities(YUNA_26_117R_GATED).get(0);
		assertEquals(6, attack.damageThreshold());
		for (int[] row : new int[][] { { 9, 0 }, { 10, -5000 }, { 25, -10000 } }) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Target", "Fire", 3, 30000));
			placeP2Forward(mw, makeForward("Own", "Water", 3, 7000));
			for (int i = 0; i < row[0]; i++) {
				CardData b = makeForward("BZ " + i, "Water", 1, 1000);
				mw.gameState.getIdentity().put(b, false);
				mw.gameState.getP2BreakZone().add(b);
			}
			CardData yuna = makeForward("Yuna", "Water", 3, 7000);
			ActionResolver.parse(attack.effectText(), yuna).accept(mw.buildGameContext(false));
			assertEquals(row[1], (int) mw.p1ForwardPowerBoost.get(0), row[0] + " cards");
			assertEquals(0, (int) mw.p2ForwardPowerBoost.get(0), "her own side, " + row[0] + " cards");
		}
		assertNull(ActionResolverPower.tryParseUntilEotAllFieldPowerBoost(attack.effectText()),
				"the flat reader leaves the scaled sentence alone");
	}

	@Test
	void cagnazzosLossScalesWithEveryTwoWaterCharacters() {
		// 3-130R Cagnazzo, read flat until the scaled reader took it: 1000 off at any count.
		String text = "until the end of the turn, all the Forwards opponent controls lose 1000 power for every 2 "
				+ "Water Characters you control.";
		for (int[] row : new int[][] { { 0, 0 }, { 1, -1000 }, { 3, -2000 } }) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Target", "Fire", 3, 30000));
			CardData backup = TestCards.makeBackup("Water Backup", "Water", 2);
			mw.gameState.getIdentity().put(backup, false);
			placeP2Backup(mw, 0, backup);
			placeP2Forward(mw, makeForward("Fire Forward", "Fire", 2, 5000));
			for (int i = 0; i < row[0]; i++) placeP2Forward(mw, makeForward("Water " + i, "Water", 2, 5000));
			ActionResolver.parse(text, makeForward("Cagnazzo", "Water", 4, 8000)).accept(mw.buildGameContext(false));
			assertEquals(row[1], (int) mw.p1ForwardPowerBoost.get(0), (row[0] + 1) + " Water Characters");
		}
	}

	private static final String VRTRA_26_085L = "Vrtra cannot be chosen by your opponent's Summons.[[br]]When Vrtra "
			+ "enters the field, Vrtra gains \"Vrtra cannot be chosen by your opponent's abilities.\" until the end of "
			+ "your opponent's turn.";

	@Test
	void vrtrasArrivalShieldLastsThroughTheOpposingTurn() {
		MainWindow mw = new MainWindow();
		CardData vrtra = dealt("Vrtra", "Lightning", "Forward", 5, 9000, "Dragon", "FFL", VRTRA_26_085L);
		placeP2Forward(mw, vrtra);
		resolveStack(mw);
		CardData caster = makeForward("Caster", "Fire", 3, 5000);
		assertTrue(mw.isProtectedFromChoice(vrtra, false, true, false, caster), "the turn she arrives");
		assertFalse(mw.isProtectedFromChoice(vrtra, false, false, false, caster), "her own side may choose her");
		mw.clearNextTurnChoiceShields(true);
		assertTrue(mw.isProtectedFromChoice(vrtra, false, true, false, caster), "the opposing turn");
		mw.clearNextTurnChoiceShields(false);
		assertFalse(mw.isProtectedFromChoice(vrtra, false, true, false, caster), "her next turn");
		assertTrue(mw.isProtectedFromChoice(vrtra, false, true, true, null), "the printed Summon shield stands");
	}

	@Test
	void vrtrasShieldIsNotReadAsATurnScopedOne() {
		CardData vrtra = makeForward("Vrtra", "Lightning", 5, 9000);
		ForwardTarget own = fwd(false, 0);
		GameContext ctx = mock(GameContext.class);
		when(ctx.fieldSlotOf(vrtra)).thenReturn(own);
		ActionResolver.parse("Vrtra gains \"Vrtra cannot be chosen by your opponent's abilities.\" until the end of "
				+ "your opponent's turn.", vrtra).accept(ctx);
		verify(ctx).shieldCannotBeChosenUntilYourNextTurn(own, false, true);
		verify(ctx, never()).shieldNamedCardCannotBeChosen(any(), anyBoolean(), anyBoolean());
		assertNull(ActionResolverRestriction.tryParseSelfGainsCannotBeChosenUntilOppTurnEnd(
				"Vrtra gains \"Vrtra cannot be chosen by your opponent's abilities.\" until the end of your opponent's "
						+ "turn.", makeForward("Azdaja", "Water", 5, 9000)), "someone else's shield");
	}

	// =========================================================================================
	// Opus 25 sweep. "Deal it N damage and dull it" (25-069C Varghidpolis; 13-124C Noel, 23-084C
	// G'raha Tia, 29-023C Goblin) dropped the dull. 25-102C Rosa's Shell shielded Rosa and not the
	// Cecil and Ceodore it names. 25-061R Scarmiglione's Golbez-gated shield fell to a reader that
	// found the quotation alone and shielded Scarmiglione whatever was chosen. 25-100R Matt's grant
	// to the other Job SOLDIER, printed with no type noun, was not read. 25-065R Tifa's "for each
	// Category VII Forward that has entered your field this turn" dealt a flat 3000. 25-021R Chimera
	// Brain ignored "if your opponent controls any dull Forwards". A second-seat search's "play it
	// onto the field dull" (25-105L Vegnagun) played it active. A grant to the printing card's own
	// name behind a Break Zone condition (25-063C SOLDIER Candidate and eight more printings) reached
	// every copy of the name, so two copies boosted each other. A Job dull cost with no type noun
	// (25-078H Seven, 25-050R Lucia, Matt and thirteen more printings) took Forwards only, and a
	// Monster in a Character cost's pool was counted whether or not it was active and never dulled.
	// =========================================================================================

	private static final String VARGHIDPOLIS_25_069C = "《Dull》, discard 1 Lightning card: Choose 1 Forward. Deal it "
			+ "1000 damage and dull it.[[br]]《Lightning》, put Varghidpolis into the Break Zone: Choose 1 Forward. Deal "
			+ "it 1000 damage and dull it.";

	@Test
	void varghidpolisDamagesAndDullsItsTarget() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Target", "Fire", 3, 8000));
		CardData varghidpolis = makeTextCard("Varghidpolis", "Lightning", "Monster", 1, 0, "Artificial Life",
				VARGHIDPOLIS_25_069C);
		GameContext ctx = mw.buildGameContext(false);
		ctx.preloadTargets(List.of(fwd(true, 0)));
		ActionResolver.parse(varghidpolis.actionAbilities().get(0).effectText(), varghidpolis).accept(ctx);
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertEquals(1000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void goblinDamagesDullsAndThenDraws() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Target", "Fire", 3, 8000));
		CardData drawn = makeForward("Drawn", "Ice", 1, 1000);
		mw.gameState.getIdentity().put(drawn, false);
		mw.gameState.getP2MainDeck().add(drawn);
		CardData goblin = makeForward("Goblin", "Ice", 1, 3000);
		GameContext ctx = mw.buildGameContext(false);
		ctx.preloadTargets(List.of(fwd(true, 0)));
		ActionResolver.parse("Choose 1 Forward. Deal it 3000 damage and dull it. Draw 1 card.", goblin).accept(ctx);
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertEquals(3000, mw.p1ForwardDamage.get(0));
		assertEquals(List.of(drawn), mw.gameState.getP2Hand());
	}

	/** Noel's two targets: the one the damage breaks frees its slot, and the survivor is still the one dulled. */
	@Test
	void noelDullsTheSurvivorAfterItsPartnerBreaks() {
		MainWindow mw = new MainWindow();
		CardData weak = makeForward("Weak", "Fire", 1, 2000);
		CardData strong = makeForward("Strong", "Fire", 3, 8000);
		CardData bystander = makeForward("Bystander", "Fire", 3, 8000);
		placeP1Forward(mw, weak);
		placeP1Forward(mw, strong);
		placeP1Forward(mw, bystander);
		GameContext ctx = mw.buildGameContext(false);
		ctx.preloadTargets(List.of(fwd(true, 0), fwd(true, 1)));
		ActionResolver.parse("Choose up to 2 Forwards. Deal them 2000 damage and dull them.",
				makeForward("Noel", "Lightning", 3, 7000)).accept(ctx);
		assertTrue(mw.gameState.getP1BreakZone().contains(weak));
		assertEquals(List.of(strong, bystander), mw.p1ForwardCards);
		assertEquals(List.of(CardState.DULL, CardState.ACTIVE), mw.p1ForwardStates);
	}

	@Test
	void aDamageAndDullFollowedByMoreIsNotReadAsTheBareShape() {
		assertFalse(ActionResolverPatterns.FOLLOWUP_DAMAGE_AND_DULL
				.matcher("Deal it 1000 damage and dull it if it is a Job Warrior.").matches());
	}

	private static final String ROSA_25_102C_SHELL = "Until the end of the turn, Rosa and the Card Name Cecil and Card "
			+ "Name Ceodore you control gain \"This Character cannot be chosen by your opponent's Summons or "
			+ "abilities.\"";

	@Test
	void rosasShellCoversHerCecilAndCeodore() {
		MainWindow mw = new MainWindow();
		CardData rosa = makeForward("Rosa", "Water", 4, 5000);
		CardData cecil = makeForward("Cecil", "Water", 4, 7000);
		CardData ceodore = makeJobCard("Ceodore", "Wind", "Backup", "Knight");
		CardData other = makeForward("Other", "Water", 4, 7000);
		CardData theirCecil = makeForward("Cecil", "Dark", 4, 7000);
		placeP2Forward(mw, rosa);
		placeP2Forward(mw, cecil);
		placeBackup(mw, ceodore, false);
		placeP2Forward(mw, other);
		placeP1Forward(mw, theirCecil);
		ActionResolver.parse(ROSA_25_102C_SHELL, rosa).accept(mw.buildGameContext(false));

		CardData caster = makeForward("Caster", "Fire", 3, 5000);
		for (CardData c : List.of(rosa, cecil, ceodore)) {
			assertTrue(mw.isProtectedFromChoice(c, false, true, false, caster), c.name() + " by an ability");
			assertTrue(mw.isProtectedFromChoice(c, false, true, true, null), c.name() + " by a Summon");
		}
		assertFalse(mw.isProtectedFromChoice(other, false, true, false, caster), "a Forward the Shell does not name");
		assertFalse(mw.isProtectedFromChoice(theirCecil, true, false, false, makeForward("Caster", "Fire", 3, 5000)),
				"a Cecil the opponent controls");
	}

	@Test
	void aShellNamingSomeoneElseFirstIsLeftUnread() {
		assertNull(ActionResolverRestriction.tryParseSelfAndOthersGainCannotBeChosenUntilEot(ROSA_25_102C_SHELL,
				makeForward("Cecil", "Water", 4, 7000)));
	}

	private static final String SCARMIGLIONE_25_061R_ETF = "choose 1 Forward. During this turn, the next damage dealt "
			+ "to it is reduced by 2000 instead. If it is a Card Name Golbez, it also gains \"This Forward cannot be "
			+ "chosen by your opponent's Summons or abilities.\" until the end of the turn.";

	@Test
	void scarmiglioneShieldsTheChosenGolbezAndNobodyElse() {
		for (String chosen : new String[] { "Golbez", "Other" }) {
			MainWindow mw = new MainWindow();
			CardData scarmiglione = makeForward("Scarmiglione", "Earth", 1, 3000);
			CardData target = makeForward(chosen, "Earth", 3, 7000);
			placeP2Forward(mw, scarmiglione);
			placeP2Forward(mw, target);
			GameContext ctx = mw.buildGameContext(false);
			ctx.preloadTargets(List.of(fwd(false, 1)));
			ActionResolver.parse(SCARMIGLIONE_25_061R_ETF, scarmiglione).accept(ctx);

			CardData caster = makeForward("Caster", "Fire", 3, 5000);
			assertEquals(chosen.equals("Golbez"), mw.isProtectedFromChoice(target, false, true, false, caster), chosen);
			assertFalse(mw.isProtectedFromChoice(scarmiglione, false, true, false, caster),
					"Scarmiglione himself, " + chosen + " chosen");
		}
	}

	private static final String MATT_25_100R = "First Strike[[br]]The Job SOLDIER other than Matt you control gain "
			+ "\"This Character cannot be chosen by your opponent's abilities.\"[[br]]Dull 1 active Job SOLDIER: Choose "
			+ "1 Forward. It loses 2000 power until the end of the turn.";

	@Test
	void mattShieldsTheOtherSoldiersOfEveryTypeFromAbilities() {
		MainWindow mw = new MainWindow();
		CardData matt = dealt("Matt", "Water", "Forward", 2, 5000, "SOLDIER", "VII", MATT_25_100R);
		CardData zack = makeJobCard("Zack", "Water", "Forward", "SOLDIER");
		CardData kunsel = makeJobCard("Kunsel", "Water", "Backup", "SOLDIER");
		CardData cadet = makeJobCard("Cadet", "Water", "Forward", "Standard Unit");
		placeP2Forward(mw, matt);
		placeP2Forward(mw, zack);
		placeBackup(mw, kunsel, false);
		placeP2Forward(mw, cadet);

		CardData caster = makeForward("Caster", "Fire", 3, 5000);
		assertTrue(mw.isProtectedFromChoice(zack, false, true, false, caster), "a SOLDIER Forward");
		assertTrue(mw.isProtectedFromChoice(kunsel, false, true, false, caster), "a SOLDIER Backup");
		assertFalse(mw.isProtectedFromChoice(matt, false, true, false, caster), "other than Matt");
		assertFalse(mw.isProtectedFromChoice(cadet, false, true, false, caster), "not a SOLDIER");
		assertFalse(mw.isProtectedFromChoice(zack, false, true, true, null), "Summons are not named");
	}

	@Test
	void aTypelessJobGrantCarryingADealtDamageTriggerIsLeftUnread() {
		assertEquals(List.of(), CardData.parseIfControlBoosts("The Job SOLDIER other than Matt you control gain "
				+ "\"When this Character is dealt damage, draw 1 card.\"", "Forward"));
	}

	private static final String TIFA_25_065R_ATTACK_PHASE = "choose 1 Forward opponent controls. Deal it 3000 damage "
			+ "for each Category VII Forward that has entered your field this turn.";

	@Test
	void tifaCountsEveryCategoryVIIForwardThatArrivedThisTurn() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Target", "Fire", 5, 10000));
		placeP2Forward(mw, categoryCard("Cloud", "Wind", "Forward", 3, "VII"));
		placeP2Forward(mw, categoryCard("Barret", "Earth", "Forward", 3, "VII"));
		placeP2Forward(mw, categoryCard("Tidus", "Water", "Forward", 3, "X"));
		placeBackup(mw, categoryCard("Marlene", "Earth", "Backup", 1, "VII"), false);
		mw.buildGameContext(false).breakTarget(fwd(false, 1));
		assertTrue(mw.gameState.getP2BreakZone().stream().anyMatch(c -> c.name().equals("Barret")));

		GameContext ctx = mw.buildGameContext(false);
		ctx.preloadTargets(List.of(fwd(true, 0)));
		ActionResolver.parse(TIFA_25_065R_ATTACK_PHASE, categoryCard("Tifa", "Earth", "Forward", 4, "VII")).accept(ctx);
		assertEquals(6000, mw.p1ForwardDamage.get(0),
				"Cloud, and Barret who has since left; not the Category X Forward or the Backup");
	}

	@Test
	void tifaDealsNothingOnATurnNoCategoryVIIForwardArrived() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Target", "Fire", 5, 10000));
		GameContext ctx = mw.buildGameContext(false);
		ctx.preloadTargets(List.of(fwd(true, 0)));
		ActionResolver.parse(TIFA_25_065R_ATTACK_PHASE, categoryCard("Tifa", "Earth", "Forward", 4, "VII")).accept(ctx);
		assertEquals(0, mw.p1ForwardDamage.get(0));
	}

	private static final String CHIMERA_BRAIN_25_021R = "《0》: Until the end of the turn, Chimera Brain also becomes a "
			+ "Forward with 9000 power and \"When Chimera Brain attacks, choose 1 Forward opponent controls. Freeze "
			+ "it.\" You can only use this ability if your opponent controls any dull Forwards and only once per turn.";

	@Test
	void chimeraBrainWakesOnlyWhileTheOpponentHasADullForward() {
		MainWindow mw = new MainWindow();
		CardData brain = makeTextCard("Chimera Brain", "Ice", "Monster", 3, 0, "Chimera", CHIMERA_BRAIN_25_021R);
		mw.gameState.getIdentity().put(brain, true);
		mw.placeCardInMonsterZone(brain);
		placeP2Forward(mw, makeForward("Opposing", "Fire", 3, 7000));
		ActionAbility wake = brain.actionAbilities().get(0);

		assertFalse(mw.canActivateAbility(wake, false, CardState.ACTIVE, 0, brain, true), "every opposing Forward active");
		mw.p2ForwardStates.set(0, CardState.DULL);
		assertTrue(mw.canActivateAbility(wake, false, CardState.ACTIVE, 0, brain, true), "one dull");
	}

	/** The second seat, where the dull was lost; P1's search asks its player through a picker. */
	@Test
	void vegnagunsSearchPlaysTheCopyDullForTheSecondSeat() {
		MainWindow mw = new MainWindow();
		CardData copy = makeForward("Vegnagun", "Dark", 4, 10000);
		mw.gameState.getIdentity().put(copy, false);
		mw.gameState.getP2MainDeck().add(copy);
		ActionResolver.parse("search for 1 Card Name Vegnagun and play it onto the field dull.",
				makeForward("Vegnagun", "Dark", 4, 10000)).accept(mw.buildGameContext(false));
		assertEquals(List.of(copy), mw.p2ForwardCards);
		assertEquals(List.of(CardState.DULL), mw.p2ForwardStates);
	}

	private static final String SOLDIER_CANDIDATE_25_063C = "Brave[[br]]If you have a Card Name SOLDIER Candidate in "
			+ "your Break Zone, SOLDIER Candidate gains +2000 power.[[br]]When SOLDIER Candidate attacks, all the Card "
			+ "Name SOLDIER Candidate Forwards you control gain +1000 power until the end of the turn.";

	@Test
	void eachSoldierCandidateBoostsOnlyItself() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, dealtMulti("SOLDIER Candidate", "Earth", 2, 5000, "Standard Unit", "VII",
				SOLDIER_CANDIDATE_25_063C));
		placeP1Forward(mw, dealtMulti("SOLDIER Candidate", "Earth", 2, 5000, "Standard Unit", "VII",
				SOLDIER_CANDIDATE_25_063C));
		// 25-026C, a printing without the grant.
		placeP1Forward(mw, dealtMulti("SOLDIER Candidate", "Ice", 2, 5000, "Standard Unit", "VII", ""));
		assertEquals(List.of(5000, 5000, 5000), List.of(mw.effectiveP1ForwardPower(0), mw.effectiveP1ForwardPower(1),
				mw.effectiveP1ForwardPower(2)), "no SOLDIER Candidate in the Break Zone");

		CardData fallen = makeForward("SOLDIER Candidate", "Earth", 2, 5000);
		mw.gameState.getIdentity().put(fallen, true);
		mw.gameState.getP1BreakZone().add(fallen);
		assertEquals(List.of(7000, 7000, 5000), List.of(mw.effectiveP1ForwardPower(0), mw.effectiveP1ForwardPower(1),
				mw.effectiveP1ForwardPower(2)));
	}

	@Test
	void eachStandardUnitSoldierCandidateBoostsOnlyItself() {
		MainWindow mw = new MainWindow();
		String text = "First Strike[[br]]   If you have 2 or more Job Standard Unit Forwards in your Break Zone, "
				+ "SOLDIER Candidate gains +3000 power.";
		placeP1Forward(mw, dealtMulti("SOLDIER Candidate", "Fire", 2, 5000, "Standard Unit", "VII", text));
		placeP1Forward(mw, dealtMulti("SOLDIER Candidate", "Fire", 2, 5000, "Standard Unit", "VII", text));
		for (int i = 0; i < 2; i++) {
			CardData fallen = makeJobCard("Fallen " + i, "Fire", "Forward", "Standard Unit");
			mw.gameState.getIdentity().put(fallen, true);
			mw.gameState.getP1BreakZone().add(fallen);
		}
		assertEquals(8000, mw.effectiveP1ForwardPower(0));
		assertEquals(8000, mw.effectiveP1ForwardPower(1));
	}

	@Test
	void sononStillGainsPowerAndBraveFromMelphieInTheBreakZone() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, dealt("Sonon", "Wind", "Forward", 3, 7000, "Warrior", "MOBIUS",
				"If you have a Card Name Melphie in your Break Zone, Sonon gains +1000 power and Brave."));
		CardData melphie = makeForward("Melphie", "Wind", 2, 5000);
		mw.gameState.getIdentity().put(melphie, true);
		mw.gameState.getP1BreakZone().add(melphie);
		assertEquals(8000, mw.effectiveP1ForwardPower(0));
		assertTrue(mw.effectiveHasTrait(true, 0, CardData.Trait.BRAVE));
	}

	private static final String SEVEN_25_078H = "Dull 2 active Job Class Zero Cadet: Choose 1 Job Class Zero Cadet "
			+ "Forward. It gains Haste until the end of the turn.";
	private static final String LUCIA_25_050R = "At the end of each of your turns, activate all the Job SOLDIER you "
			+ "control.[[br]]Dull 3 active Job SOLDIER: Draw 1 card. You can only use this ability during your turn.";

	@Test
	void aJobDullCostWithNoTypeTakesAnyCharacterAndATypedOneItsType() {
		assertEquals("Character", CardData.parseActionAbilities(SEVEN_25_078H).get(0).dullForwardCosts().get(0)
				.cardType());
		assertEquals("Character", CardData.parseActionAbilities("Dull 1 active Job Dancer or Card Name Dancer other "
				+ "than Penelo: Draw 1 card.").get(0).dullForwardCosts().get(0).cardType());
		assertEquals("Forward", CardData.parseActionAbilities("Dull 8 active Job Sky Pirate Category XII Forwards: "
				+ "Draw 1 card.").get(0).dullForwardCosts().get(0).cardType());
		assertEquals("Forward", CardData.parseActionAbilities("Dull 1 active Job Scion of the Seventh Dawn Forward: "
				+ "Draw 1 card.").get(0).dullForwardCosts().get(0).cardType());
	}

	@Test
	void sevenIsPaidByClassZeroCadetBackups() {
		MainWindow mw = new MainWindow();
		CardData seven = makeTextCard("Seven", "Lightning", "Backup", 2, 0, "Class Zero Cadet", SEVEN_25_078H);
		placeBackup(mw, seven, false);
		mw.p2BackupStates[0] = CardState.DULL;
		placeBackup(mw, makeJobCard("Cater", "Fire", "Backup", "Class Zero Cadet"), false);
		placeBackup(mw, makeJobCard("Cinque", "Earth", "Backup", "Class Zero Cadet"), false);
		DullForwardCost dfc = seven.actionAbilities().get(0).dullForwardCosts().get(0);
		assertTrue(mw.autoAbilityTriggers.dullForwardCostSatisfied(dfc, false, seven));
	}

	@Test
	void luciasCostDullsAForwardABackupAndAMonster() {
		MainWindow mw = new MainWindow();
		CardData lucia = dealt("Lucia", "Wind", "Forward", 2, 5000, "SOLDIER", "VII", LUCIA_25_050R);
		placeP2Forward(mw, lucia);
		mw.p2ForwardStates.set(0, CardState.DULL);
		CardData zack = makeJobCard("Zack", "Wind", "Forward", "SOLDIER");
		CardData kunsel = makeJobCard("Kunsel", "Wind", "Backup", "SOLDIER");
		CardData beast = makeJobCard("Beast", "Wind", "Monster", "SOLDIER");
		placeP2Forward(mw, zack);
		placeBackup(mw, kunsel, false);
		mw.gameState.getIdentity().put(beast, false);
		mw.placeP2CardInMonsterZone(beast);
		CardData drawn = makeForward("Drawn", "Wind", 1, 1000);
		mw.gameState.getIdentity().put(drawn, false);
		mw.gameState.getP2MainDeck().add(drawn);

		assertTrue(mw.autoAbilityTriggers.executeP2AbilityActivation(lucia.actionAbilities().get(0), lucia,
				() -> {}, new ArrayList<>(), new ArrayList<>(), 0));
		resolveStack(mw);
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(1), "Zack");
		assertEquals(CardState.DULL, mw.p2BackupStates[0], "Kunsel");
		assertEquals(CardState.DULL, mw.p2MonsterStates.get(0), "the Monster");
		assertEquals(List.of(drawn), mw.gameState.getP2Hand());
	}

	@Test
	void aDullMonsterDoesNotPayACharacterCost() {
		MainWindow mw = new MainWindow();
		CardData lucia = dealt("Lucia", "Wind", "Forward", 2, 5000, "SOLDIER", "VII", LUCIA_25_050R);
		placeP2Forward(mw, lucia);
		mw.p2ForwardStates.set(0, CardState.DULL);
		placeP2Forward(mw, makeJobCard("Zack", "Wind", "Forward", "SOLDIER"));
		placeBackup(mw, makeJobCard("Kunsel", "Wind", "Backup", "SOLDIER"), false);
		CardData beast = makeJobCard("Beast", "Wind", "Monster", "SOLDIER");
		mw.gameState.getIdentity().put(beast, false);
		mw.placeP2CardInMonsterZone(beast);
		mw.p2MonsterStates.set(0, CardState.DULL);
		DullForwardCost dfc = lucia.actionAbilities().get(0).dullForwardCosts().get(0);
		assertFalse(mw.autoAbilityTriggers.dullForwardCostSatisfied(dfc, false, lucia));
	}

	// =========================================================================================
	// Quoted shields handed to others, and what read them as the source's own. A reader that found
	// "This Forward cannot be chosen …" anywhere in a text shielded the source alone: 16-044L Wol's
	// grant to the Forwards of cost 5 or more, 18-133S Ignis's to Noctis, Gladiolus and Prompto,
	// 24-048L Tidus's to the Forwards with Warp (whose Haste went unread beside it), and 21-121L
	// Warrior of Light's Ultimate Shield for the Forwards of cost 3. 18-050L Yuffie's "+1000 power
	// and "Yuffie cannot be chosen …"" lasted the turn, without the power, where it should last
	// until the end of the opponent's. And 25-085L Reno's AI, having aimed his Haste mode at
	// himself, aimed his damage mode at himself too.
	// =========================================================================================


	@Test
	void wolShieldsTheOtherForwardsOfCostFiveOrMore() {
		MainWindow mw = new MainWindow();
		CardData wol = dealt("Wol", "Ice", "Forward", 5, 9000, "Warrior of Light", "MOBIUS", WOL_16_044L);
		CardData six = makeForward("Six", "Ice", 6, 9000);
		CardData five = makeForward("Five", "Ice", 5, 8000);
		CardData three = makeForward("Three", "Ice", 3, 7000);
		for (CardData c : List.of(wol, six, five, three)) placeP2Forward(mw, c);

		CardData caster = makeForward("Caster", "Fire", 3, 5000);
		for (CardData c : List.of(six, five)) {
			assertTrue(mw.isProtectedFromChoice(c, false, true, false, caster), c.name() + " by an ability");
			assertTrue(mw.isProtectedFromChoice(c, false, true, true, null), c.name() + " by a Summon");
		}
		assertFalse(mw.isProtectedFromChoice(three, false, true, true, null), "a Forward of cost 3");
		assertFalse(mw.isProtectedFromChoice(wol, false, true, true, null), "\"other than Wol\"");
	}

	private static final String IGNIS_18_133S = "The Card Name Noctis, Card Name Gladiolus and Card Name Prompto you "
			+ "control gain \"This Character cannot be chosen by your opponent's abilities.\"[[br]]   When Ignis or a "
			+ "Card Name Noctis you control attacks, activate all the Characters you control.";

	@Test
	void ignisShieldsNoctisGladiolusAndPromptoFromAbilities() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, dealt("Ignis", "Water", "Forward", 4, 8000, "Advisor", "XV", IGNIS_18_133S));
		List<CardData> named = List.of(makeForward("Noctis", "Fire", 3, 7000), makeForward("Gladiolus", "Earth", 3, 7000),
				makeForward("Prompto", "Lightning", 3, 7000));
		named.forEach(c -> placeP2Forward(mw, c));
		CardData other = makeForward("Other", "Water", 3, 7000);
		placeP2Forward(mw, other);

		CardData caster = makeForward("Caster", "Fire", 3, 5000);
		for (CardData c : named) {
			assertTrue(mw.isProtectedFromChoice(c, false, true, false, caster), c.name() + " by an ability");
			assertFalse(mw.isProtectedFromChoice(c, false, true, true, null), c.name() + " is open to a Summon");
		}
		assertFalse(mw.isProtectedFromChoice(other, false, true, false, caster), "a name the grant does not list");
	}

	@Test
	void aNameListWithAnExclusionIsLeftUnread() {
		assertEquals(List.of(), CardData.quotedGrantsToOthers("The Card Name Noctis and Card Name Prompto other than "
				+ "Ignis you control gain \"This Character cannot be chosen by your opponent's abilities.\""));
	}

	private static final String TIDUS_24_048L = "Warp 5 -- 《0》[[br]]When a Warp Counter is removed from any player's "
			+ "card other than Card Name Tidus, remove 1 Warp Counter from Tidus. This effect will trigger only if "
			+ "Tidus is removed from the game and if a Warp Counter is placed on Tidus.[[br]]The Forwards with Warp "
			+ "you control gain Haste and \"This Forward cannot be chosen by your opponent's Summons.\"";

	@Test
	void tidusGivesHisWarpForwardsHasteAndASummonShield() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, dealt("Tidus", "Water", "Forward", 5, 9000, "Blitzball Player", "X", TIDUS_24_048L));
		CardData warper = dealt("Warper", "Water", "Forward", 3, 7000, "Guardian", "X", "Warp 2 -- 《Water》");
		CardData plain = makeForward("Plain", "Water", 3, 7000);
		placeP2Forward(mw, warper);
		placeP2Forward(mw, plain);

		assertTrue(mw.effectiveHasTrait(false, 1, CardData.Trait.HASTE), "the Forward with Warp has Haste");
		assertTrue(mw.isProtectedFromChoice(warper, false, true, true, null), "and cannot be chosen by a Summon");
		assertFalse(mw.isProtectedFromChoice(warper, false, true, false, makeForward("Caster", "Fire", 3, 5000)),
				"but can by an ability");
		assertFalse(mw.effectiveHasTrait(false, 2, CardData.Trait.HASTE), "a Forward without Warp");
		assertFalse(mw.isProtectedFromChoice(plain, false, true, true, null), "a Forward without Warp");
	}

	@Test
	void keywordsBesideAnUnreadQuotationAreLeftUnreadToo() {
		assertNull(CardData.quotedGrantKeywordLead("The Forwards with Warp you control gain Haste and \"This Forward "
				+ "gains +1000 power for each Warp Counter.\""));
	}

	private static final String WOL_21_121L_SHIELD = "Until the end of the turn, Warrior of Light and the Forwards of "
			+ "cost 3 you control gain \"This Forward cannot be chosen by your opponent's Summons or abilities.\"";

	@Test
	void ultimateShieldCoversWarriorOfLightAndHisCostThreeForwards() {
		MainWindow mw = new MainWindow();
		CardData wol = makeForward("Warrior of Light", "Light", 7, 9000);
		CardData three = makeForward("Three", "Earth", 3, 7000);
		CardData four = makeForward("Four", "Earth", 4, 7000);
		CardData backup = makeJobCard("Backup Three", "Earth", "Backup", "Knight");
		CardData theirs = makeForward("Theirs", "Fire", 3, 7000);
		placeP2Forward(mw, wol);
		placeP2Forward(mw, three);
		placeP2Forward(mw, four);
		placeBackup(mw, backup, false);
		placeP1Forward(mw, theirs);
		ActionResolver.parse(WOL_21_121L_SHIELD, wol).accept(mw.buildGameContext(false));

		CardData caster = makeForward("Caster", "Fire", 3, 5000);
		for (CardData c : List.of(wol, three)) {
			assertTrue(mw.isProtectedFromChoice(c, false, true, false, caster), c.name() + " by an ability");
			assertTrue(mw.isProtectedFromChoice(c, false, true, true, null), c.name() + " by a Summon");
		}
		assertFalse(mw.isProtectedFromChoice(four, false, true, true, null), "a Forward of cost 4");
		assertFalse(mw.isProtectedFromChoice(backup, false, true, true, null), "a cost-3 Backup is no Forward");
		assertFalse(mw.isProtectedFromChoice(theirs, true, false, true, null), "the opponent's cost-3 Forward");
	}

	@Test
	void theSelfShieldReaderDeclinesAQuotationHandedToOthers() {
		CardData wol = makeForward("Wol", "Ice", 5, 9000);
		assertNull(ActionResolverRestriction.tryParseCannotBeChosenStandalone("The Forwards of cost 5 or more other "
				+ "than Wol you control gain \"This Forward cannot be chosen by your opponent's Summons or abilities.\"",
				wol));
		assertNotNull(ActionResolverRestriction.tryParseCannotBeChosenStandalone(
				"This Forward cannot be chosen by your opponent's Summons.", wol), "the bare sentence is still its own");
	}

	private static final String YUFFIE_18_050L = "Haste[[br]]   When Yuffie attacks, activate all the Forwards you "
			+ "control. Until the end of your opponent's turn, Yuffie gains +1000 power and \"Yuffie cannot be chosen "
			+ "by your opponent's Summons or abilities.\"";

	@Test
	void yuffiesPowerAndShieldLastThroughTheOpponentsTurn() {
		MainWindow mw = new MainWindow();
		CardData yuffie = dealt("Yuffie", "Wind", "Forward", 5, 9000, "Ninja", "VII", YUFFIE_18_050L);
		placeP2Forward(mw, yuffie);
		ActionResolver.parse(yuffie.autoAbilities().get(0).effectText(), yuffie).accept(mw.buildGameContext(false));
		CardData caster = makeForward("Caster", "Fire", 3, 5000);
		assertEquals(10000, mw.effectiveP2ForwardPower(0));
		assertTrue(mw.isProtectedFromChoice(yuffie, false, true, false, caster));

		mw.clearNextTurnChoiceShields(true);   // the opponent's turn begins
		assertEquals(10000, mw.effectiveP2ForwardPower(0), "through the opponent's turn");
		assertTrue(mw.isProtectedFromChoice(yuffie, false, true, true, null));

		mw.clearNextTurnChoiceShields(false);  // and Yuffie's controller's next one
		assertEquals(9000, mw.effectiveP2ForwardPower(0), "gone by her controller's next turn");
		assertFalse(mw.isProtectedFromChoice(yuffie, false, true, true, null));
	}

	private static final String RENO_25_085L = "When an active Forward opponent controls becomes dull due to your "
			+ "Summon or ability, select up to 2 of the 2 following actions.[[br]]\"Choose 1 Job Member of the Turks. "
			+ "It gains Haste until the end of the turn.\"[[br]]\"Choose 1 Forward. Deal it 4000 damage.\"";

	@Test
	void renosDamageModeGoesToTheOpponentAfterHisHasteModeWentToHim() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, dealt("Reno", "Lightning", "Forward", 2, 5000, "Member of the Turks", "VII", RENO_25_085L));
		placeP1Forward(mw, makeForward("Target", "Fire", 3, 7000));
		placeP1Forward(mw, makeForward("Other", "Fire", 3, 9000));

		mw.buildGameContext(false).dullP1Forward(0);
		resolveStack(mw);

		assertTrue(mw.effectiveHasTrait(false, 0, CardData.Trait.HASTE), "the Haste mode found Reno");
		assertEquals(0, mw.p2ForwardDamage.get(0), "and the damage mode did not");
		assertEquals(4000, mw.p1ForwardDamage.stream().mapToInt(Integer::intValue).sum(),
				"it found one of the opponent's Forwards");
	}

	// =========================================================================================
	// Opus 24 sweep. 24-005L Clive's grant to "the Job Eikon Forwards and Job Dominant Forwards" read
	// as a single Job no card has, so neither got the +1000. 24-092R Gau's search was claimed by a
	// reader that looked for a card called "that Monster" and did nothing. 24-090L Leon's "if you
	// control 1 or less Job Rebel" fell to the self-damage reader, which hurt him whatever he
	// controlled. 24-050C Bartz activated his Backups whether or not any card he owns had been
	// removed from the game. 24-077H The Emperor's "If your opponent has a 《C》, also gain 《C》"
	// gained the second crystal regardless, and the same reader dropped 20-129H Spiritus's "if you
	// have paid 2 or more 《C》 this turn", a condition nothing could answer: no count was kept of the
	// Crystals a player paid.
	// =========================================================================================

	private static final String CLIVE_24_005L = "Haste[[br]]Priming \"Ifrit (XVI)\" -- 《Fire》《1》[[br]]The Job Eikon "
			+ "Forwards and Job Dominant Forwards other than Clive you control gain +1000 power.[[br]]When Clive deals "
			+ "damage to your opponent, discard your hand. Then, draw 2 cards.";

	@Test
	void cliveBoostsBothTheJobsHeNames() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, dealt("Clive", "Fire", "Forward", 4, 8000, "Dominant", "XVI", CLIVE_24_005L));
		placeP2Forward(mw, dealt("Eikon", "Fire", "Forward", 3, 7000, "Eikon", null, ""));
		placeP2Forward(mw, dealt("Dominant", "Fire", "Forward", 3, 7000, "Dominant", null, ""));
		placeP2Forward(mw, dealt("Knight", "Fire", "Forward", 3, 7000, "Knight", null, ""));
		assertEquals(8000, mw.effectiveP2ForwardPower(0), "not Clive himself");
		assertEquals(8000, mw.effectiveP2ForwardPower(1), "a Job Eikon Forward");
		assertEquals(8000, mw.effectiveP2ForwardPower(2), "a Job Dominant Forward");
		assertEquals(7000, mw.effectiveP2ForwardPower(3), "a Forward of neither Job");
	}

	private static final String GAU_24_092R_SEARCH = "Search for up to 1 Card Name Gau of cost X and up to 1 Monster of "
			+ "cost X, play that Card Name Gau onto the field and add that Monster to your hand.";

	@Test
	void gauPlaysAGauAndAddsAMonsterBothOfCostX() {
		MainWindow mw = new MainWindow();
		CardData gau2 = makePlainBackup("Gau", "Water", 2), gau3 = makePlainBackup("Gau", "Water", 3);
		CardData monster2 = dealt("Two", "Water", "Monster", 2, 0, null, null, ""), monster3 = dealt("Three", "Water", "Monster", 3, 0, null, null, "");
		CardData forward2 = makeForward("Forward", "Water", 2, 5000);
		for (CardData c : List.of(gau3, monster3, forward2, gau2, monster2)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}
		ActionResolver.parse(GAU_24_092R_SEARCH, makePlainBackup("Gau", "Water", 2), 2).accept(mw.buildGameContext(false));
		List<CardData> backups = Arrays.asList(mw.p2BackupCards);
		assertTrue(backups.contains(gau2), "the Gau of cost X is played");
		assertFalse(backups.contains(gau3), "not the one of another cost");
		assertEquals(List.of(monster2), mw.gameState.getP2Hand(), "and the Monster of cost X goes to the hand");
	}

	@Test
	void gausSearchIsNotReadAsReturningACardCalledThatMonster() {
		assertNull(ActionResolverHand.tryParseReturnNamedToHand("add that Monster to your hand."));
	}

	private static final String LEON_24_090L = "When Leon enters the field, choose 1 damaged Forward. Deal it 4000 "
			+ "damage.[[br]]When Leon is chosen by your opponent's ability, your opponent gains control of Leon.[[br]]At "
			+ "the end of each of your turns, if you control 1 or less Job Rebel, Leon deals you 1 point of damage.";

	@Test
	void leonDealsYouDamageOnlyWhenHeIsTheOnlyRebel() {
		for (int otherRebels : new int[] { 0, 1 }) {
			MainWindow mw = new MainWindow();
			mw.suppressAutoAbilityForNextCards = 1;
			placeP2Forward(mw, dealt("Leon", "Lightning", "Forward", 1, 9000, "Warrior/Rebel", "II", LEON_24_090L));
			if (otherRebels > 0) placeP2Forward(mw, dealt("Rebel", "Fire", "Forward", 2, 5000, "Rebel", null, ""));
			for (int i = 0; i < 3; i++) {
				CardData d = makeForward("Deck" + i, "Fire", 1, 1000);
				mw.gameState.getIdentity().put(d, false);
				mw.gameState.getP2MainDeck().add(d);
			}
			mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
			resolveStack(mw);
			assertEquals(otherRebels == 0 ? 1 : 0, mw.gameState.getP2DamageZone().size(),
					otherRebels == 0 ? "Leon alone is 1 Job Rebel" : "Leon and another Rebel are 2");
		}
	}

	private static final String BARTZ_24_050C = "When Bartz enters the field, choose up to 2 Backups. If any cards you "
			+ "own are removed from the game, activate them.";

	@Test
	void bartzActivatesOnlyOnceACardHeOwnsIsRemovedFromTheGame() {
		// null: nothing removed; false: one of his own; true: one of the opponent's.
		for (Boolean removedOwnerIsP1 : new Boolean[] { null, false, true }) {
			MainWindow mw = new MainWindow();
			placeBackup(mw, makePlainBackup("First", "Wind", 2), false);
			placeBackup(mw, makePlainBackup("Second", "Wind", 2), false);
			mw.p2BackupStates[0] = CardState.DULL;
			mw.p2BackupStates[1] = CardState.DULL;
			if (removedOwnerIsP1 != null) {
				CardData gone = makeForward("Gone", "Wind", 2, 5000);
				mw.gameState.getIdentity().put(gone, removedOwnerIsP1);
				mw.gameState.addToPermanentRfp(gone, removedOwnerIsP1);
			}
			CardData bartz = dealt("Bartz", "Wind", "Backup", 2, 0, "Wanderer/Warrior of Light", "THEATRHYTHM",
					BARTZ_24_050C);
			placeBackup(mw, bartz, false);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(bartz, false);
			resolveStack(mw);
			boolean activates = Boolean.FALSE.equals(removedOwnerIsP1);
			String why = removedOwnerIsP1 == null ? "nothing is removed"
					: removedOwnerIsP1 ? "only the opponent's card is removed" : "a card he owns is removed";
			CardState expected = activates ? CardState.ACTIVE : CardState.DULL;
			assertEquals(expected, mw.p2BackupStates[0], why);
			assertEquals(expected, mw.p2BackupStates[1], why);
		}
	}

	private static final String EMPEROR_24_077H = "When The Emperor enters the field, gain 《C》. If your opponent has a "
			+ "《C》, also gain 《C》.[[br]]《C》《Dull》: Choose 1 Forward of cost 4 or less. Break it.[[br]]《C》《C》《C》"
			+ "《Dull》: Break all the Forwards and Monsters opponent controls.";

	@Test
	void theEmperorGainsTheSecondCrystalOnlyIfTheOpponentHasOne() {
		for (int theirs : new int[] { 0, 1 }) {
			MainWindow mw = new MainWindow();
			if (theirs > 0) mw.buildGameContext(true).gainCrystal(theirs);
			placeP2Forward(mw, dealt("The Emperor", "Lightning", "Forward", 3, 5000, "Emperor", "SOPFFO",
					EMPEROR_24_077H));
			resolveStack(mw);
			assertEquals(theirs > 0 ? 2 : 1, mw.playerCrystals(false), "opponent's crystals: " + theirs);
		}
	}

	@Test
	void spiritusGainsACrystalOnlyOnceTwoArePaidThatTurn() {
		for (int paid : new int[] { 0, 1, 2 }) {
			MainWindow mw = new MainWindow();
			placeBackup(mw, dealt("Spiritus", "Dark", "Backup", 5, 0, null, null, SPIRITUS_20_129H_END_OF_TURN), false);
			mw.buildGameContext(false).gainCrystal(3);
			for (int i = 0; i < paid; i++) mw.playerSpendCrystals(false, 1);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
			resolveStack(mw);
			assertEquals(3 - paid + (paid >= 2 ? 1 : 0), mw.playerCrystals(false), "paid " + paid + " one at a time");
		}
	}

	@Test
	void crystalsPaidAreCountedPerPlayerAndStartAgainEachTurn() {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 2; i++) mw.gameState.getP1MainDeck().add(makeForward("Draw" + i, "Fire", 1, 1000));
		mw.buildGameContext(true).gainCrystal(2);
		mw.playerSpendCrystals(true, 2);
		assertEquals(2, mw.buildGameContext(true).selfCrystalsPaidThisTurn());
		assertEquals(0, mw.buildGameContext(false).selfCrystalsPaidThisTurn(), "the opponent paid none");

		mw.turnPhases().runP1TurnStart();
		assertEquals(0, mw.buildGameContext(true).selfCrystalsPaidThisTurn(), "a new turn of P1's starts the count");
	}

	@Test
	void anUnaffordableCrystalPaymentIsNotCounted() {
		MainWindow mw = new MainWindow();
		mw.playerSpendCrystals(false, 2);
		assertEquals(0, mw.buildGameContext(false).selfCrystalsPaidThisTurn());
	}

	// =========================================================================================
	// Opus 23 sweep. 23-023H Anima's "if both you and your opponent have no cards in hand" was not
	// read as the gate it is, so she dulled and froze the opponent's Characters whatever the hands
	// held. 23-074C Wrieg drew 2 with no Monster to put into the Break Zone. Power losses "for each"
	// of something were read as one flat loss: Monsters either player controls (23-103C Quina), the
	// Elements among your Characters (23-107L Frimelda), your damage (19-093H Strago), Counters on
	// the card (14-083C Fachan), and a Job, a Job or Card Name, a Category or your 《C》 (13-123L
	// Nine, 14-092C Dragoon, 24-114H Raph, 30-118H Freya and five more). 23-088L Serah's standing
	// loss on the opponent's Forwards was never applied, at either size. 23-054C Yuffie's "When 1
	// or more Job Ninja … you control deal damage to your opponent" was read as entering the field,
	// and nothing fired a watcher of the damage a player's own Characters deal: neither her nor the
	// party watchers (5-121R Andoria, 12-053C Boko, 17-081H Lyse) nor 7-006R Varuna. Damage a card
	// deals through an ability that names it fired nothing at all, though it is that card's damage,
	// and its party's while it forms one (rule 15.1.1.9.10): Lyse's own point never reached Andoria,
	// and 29-046L Garuda (XVI)'s Aerial Blast never reached its own "When Garuda (XVI) deals damage".
	// =========================================================================================

	private static final String ANIMA_23_023H = "When Anima, Eikon of Eikons enters the field, if both you and your "
			+ "opponent have no cards in hand, dull and Freeze all the Characters opponent controls.";

	@Test
	void animaDullsTheOpponentsCharactersOnlyWhenBothHandsAreEmpty() {
		for (boolean theyHoldACard : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Theirs", "Fire", 3, 7000));
			if (theyHoldACard) mw.gameState.getP1Hand().add(makeForward("In Hand", "Fire", 1, 1000));
			placeP2Forward(mw, dealt("Anima, Eikon of Eikons", "Ice", "Forward", 5, 9000, "Primal", "XIV", ANIMA_23_023H));
			resolveStack(mw);
			assertEquals(theyHoldACard ? CardState.ACTIVE : CardState.DULL, mw.p1ForwardStates.get(0),
					theyHoldACard ? "the opponent holds a card" : "both hands are empty");
		}
	}

	private static final String WRIEG_23_074C = "When Wrieg enters the field, select 1 Monster you control. Put it into "
			+ "the Break Zone. If you do so, draw 2 cards.";

	@Test
	void wriegDrawsOnlyIfAMonsterIsPutIntoTheBreakZone() {
		for (boolean monster : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			for (int i = 0; i < 2; i++) {
				CardData d = makeForward("Deck" + i, "Earth", 1, 1000);
				mw.gameState.getIdentity().put(d, false);
				mw.gameState.getP2MainDeck().add(d);
			}
			if (monster) placeP2Monster(mw, "Monster", false);
			placeP2Forward(mw, dealt("Wrieg", "Earth", "Forward", 4, 8000, "Adventurer", "PICTLOGICA", WRIEG_23_074C));
			resolveStack(mw);
			assertEquals(monster ? 2 : 0, mw.gameState.getP2Hand().size(), monster ? "a Monster went" : "none to put there");
		}
	}

	@Test
	void quinasFrogDropCountsTheMonstersEitherPlayerControls() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Theirs", "Fire", 3, 9000));
		CardData theirs = dealt("Their Monster", "Fire", "Monster", 1, 0, null, null, "");
		mw.gameState.getIdentity().put(theirs, true);
		mw.placeCardInMonsterZone(theirs);
		placeP2Monster(mw, "Own Monster", false);
		ActionResolver.parse("Choose 1 Forward. Until the end of the turn, it loses 3000 power for each Monster either "
				+ "player controls.", dealt("Quina", "Water", "Forward", 4, 8000, "Blue Mage", "DFF", ""))
				.accept(mw.buildGameContext(false));
		assertEquals(3000, mw.effectiveP1ForwardPower(0), "2 Monsters, one on each side");
	}

	@Test
	void frimeldaCountsTheElementsAmongHerCharacters() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Theirs", "Fire", 3, 9000));
		placeBackup(mw, makePlainBackup("Fire Backup", "Fire", 2), false);
		placeBackup(mw, makePlainBackup("Ice Backup", "Ice", 2), false);
		placeBackup(mw, makePlainBackup("Ice Backup 2", "Ice", 2), false);
		ActionResolver.parse("Choose 1 Forward. Until the end of the turn, it loses 2000 power for each different Element "
				+ "among Characters you control.", dealt("Frimelda", "Water", "Forward", 4, 8000, "Sword Saint", "FFTA2", ""))
				.accept(mw.buildGameContext(false));
		assertEquals(5000, mw.effectiveP1ForwardPower(0), "Fire and Ice are 2 Elements, however many cards");
	}

	@Test
	void stragosRevengeBlastCountsHisDamage() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Theirs", "Fire", 3, 9000));
		for (int i = 0; i < 3; i++) mw.gameState.getP2DamageZone().add(makeForward("Damage" + i, "Fire", 1, 1000));
		ActionResolver.parse("Choose 1 Forward. Until the end of the turn, it loses 2000 power for each point of damage "
				+ "you have received.", dealt("Strago", "Water", "Forward", 3, 7000, "Blue Mage", "VI", ""))
				.accept(mw.buildGameContext(false));
		assertEquals(3000, mw.effectiveP1ForwardPower(0), "3 damage");
	}

	@Test
	void fachanCountsTheCountersItCarriedIntoTheBreakZone() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Theirs", "Fire", 3, 9000));
		CardData fachan = placeP2Monster(mw, "Fachan", false);
		mw.buildGameContext(false).placeCounters(fachan, "Monster", 2);
		mw.breakP2MonsterSlot(0);   // its cost, paid before the effect resolves
		ActionResolver.parse("Choose 1 active Forward. Until the end of the turn, it loses 2000 power for each Monster "
				+ "Counter placed on Fachan.", fachan).accept(mw.buildGameContext(false));
		assertEquals(5000, mw.effectiveP1ForwardPower(0), "the 2 Counters it left the field with");
	}

	@Test
	void perCountLossesCountAJobACardNameACategoryAndCrystals() {
		record Case(String what, String sentence, List<CardData> own, int crystals, int expected) {}
		// Multi-playable, or the second Card Name Dragoon would put the first into the Break Zone.
		CardData dragoon = MainWindow.buildCardData(new DeckCardDetail(null, "Dragoon", "Lightning", 5, 8000, "Forward",
				false, 0, false, "", true, "Standard Unit", "FFEX", null));
		CardData kain = dealt("Kain", "Lightning", "Forward", 3, 7000, "Dragoon", "IV", "");
		CardData both = MainWindow.buildCardData(new DeckCardDetail(null, "Dragoon", "Lightning", 2, 5000, "Forward",
				false, 0, false, "", true, "Dragoon", "FFEX", null));
		for (Case c : List.of(
				new Case("Job, every card type", "Choose 1 Forward. Until the end of the turn, it loses 2000 power for each "
						+ "Job Class Zero Cadet you control.",
						List.of(dealt("Cadet Forward", "Lightning", "Forward", 2, 5000, "Class Zero Cadet", "TYPE-0", ""),
								dealt("Cadet Backup", "Lightning", "Backup", 2, 0, "Class Zero Cadet", "TYPE-0", "")), 0, 6000),
				new Case("Job or Card Name, each card once", "Choose 1 Forward. Until the end of the turn, it loses 3000 "
						+ "power for each Job Dragoon or Card Name Dragoon you control.", List.of(dragoon, kain, both), 0, 1000),
				new Case("Category, Forwards only", "Choose 1 Forward opponent controls. Until the end of the turn, it loses "
						+ "2000 power for each Category IX Forward you control.",
						List.of(dealt("Freya", "Water", "Forward", 3, 7000, "Dragoon", "IX", ""),
								dealt("Vivi", "Fire", "Backup", 2, 0, "Black Mage", "IX", "")), 0, 8000),
				new Case("Crystals", "Choose 1 Forward opponent controls. Until the end of the turn, it loses 4000 power "
						+ "for each 《C》 you have.", List.of(), 2, 2000))) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Theirs", "Fire", 3, 10000));
			for (CardData card : c.own()) {
				if (card.type().equals("Backup")) placeBackup(mw, card, false);
				else placeP2Forward(mw, card);
			}
			if (c.crystals() > 0) mw.buildGameContext(false).gainCrystal(c.crystals());
			ActionResolver.parse(c.sentence(), makeForward("Source", "Lightning", 3, 5000))
					.accept(mw.buildGameContext(false));
			assertEquals(c.expected(), mw.effectiveP1ForwardPower(0), c.what());
		}
	}

	@Test
	void aPerCountLossWithNothingToCountIsLeftUnread() {
		CardData source = makeForward("Ifrit", "Fire", 3, 5000);
		String twoJobs = "Choose 1 Forward. Until the end of the turn, it loses 2000 power for each Job Warrior or Job "
				+ "Knight you control.";
		assertEquals("ChooseCharacter / ?", ActionResolver.fullDescription(twoJobs, source),
				"two Jobs, which the Job reader would take as one nobody has");
		assertEquals("ChooseCharacter / ?", ActionResolver.fullDescription("Choose 1 Forward. Until the end of the turn, "
				+ "it loses 2000 power for each Monster Counter placed on Fachan.", source),
				"Counters on a card other than its own");

		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Theirs", "Fire", 3, 9000));
		placeP2Forward(mw, dealt("Warrior", "Fire", "Forward", 2, 5000, "Warrior", null, ""));
		placeP2Forward(mw, dealt("Knight", "Fire", "Forward", 2, 5000, "Knight", null, ""));
		ActionResolver.parse(twoJobs, source).accept(mw.buildGameContext(false));
		assertEquals(9000, mw.effectiveP1ForwardPower(0), "and no flat loss stands in for it");
	}

	private static final String SERAH_23_088L = "The Forwards opponent controls lose 2000 power. If you control 3 or more "
			+ "Category XIII Forwards, the Forwards opponent controls lose 5000 power instead.";

	@Test
	void serahWeakensTheOpponentsForwardsMoreWithThreeCategoryXiii() {
		for (int others : new int[] { 0, 2 }) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Theirs", "Fire", 3, 9000));
			placeP2Forward(mw, dealt("Serah", "Lightning", "Forward", 4, 8000, "Saboteur", "XIII", SERAH_23_088L));
			for (int i = 0; i < others; i++) placeP2Forward(mw, dealt("XIII " + i, "Ice", "Forward", 2, 5000, null, "XIII", ""));
			resolveStack(mw);
			assertEquals(others == 0 ? 7000 : 4000, mw.effectiveP1ForwardPower(0), others + " other Category XIII");
			assertEquals(8000, mw.effectiveP2ForwardPower(0), "her own side is untouched");
			if (others > 0) assertEquals(5000, mw.effectiveP2ForwardPower(1), "her own side is untouched");
		}
	}

	/** A board whose players both have decks, for damage to be dealt from. */
	private static MainWindow decksForBothPlayers() {
		MainWindow mw = new MainWindow();
		List<CardData> p1 = new ArrayList<>(), p2 = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			p1.add(makeForward("P1 Deck " + i, "Fire", 2, 5000));
			p2.add(makeForward("P2 Deck " + i, "Ice", 2, 5000));
		}
		mw.gameState.initializeDeck(p1, List.of());
		mw.gameState.initializeP2MainDeck(p2, new Random());
		return mw;
	}

	/**
	 * Runs an unblocked hit and waits out the damage card's reveal, which plays on a Swing timer
	 * before the "deals damage" abilities fire, then resolves what they put on the Stack.
	 */
	private static void landHit(MainWindow mw, Consumer<Runnable> hit) throws Exception {
		CountDownLatch done = new CountDownLatch(1);
		SwingUtilities.invokeAndWait(() -> hit.accept(done::countDown));
		assertTrue(done.await(10, TimeUnit.SECONDS), "the damage resolves and combat carries on");
		SwingUtilities.invokeAndWait(() -> resolveStack(mw));
	}

	private static final String YUFFIE_23_054C = "When 1 or more Job Ninja or Card Name Ninja you control deal damage to "
			+ "your opponent, draw 1 card.[[br]]   《Wind》《Wind》: Yuffie gains \"Yuffie cannot be blocked.\" until the end "
			+ "of the turn.";

	@Test
	void yuffieDrawsWhenANinjaDealsDamageNotWhenSheEnters() throws Exception {
		for (String hitter : new String[] { "a Ninja", "Yuffie herself", "a Samurai" }) {
			MainWindow mw = decksForBothPlayers();
			CardData yuffie = dealt("Yuffie", "Wind", "Forward", 2, 5000, "Ninja", "VII", YUFFIE_23_054C);
			placeP2Forward(mw, yuffie);
			resolveStack(mw);
			assertEquals(0, mw.gameState.getP2Hand().size(), "entering the field is not her trigger");
			CardData attacker = hitter.equals("Yuffie herself") ? yuffie
					: dealt("Hitter", "Wind", "Forward", 2, 5000, hitter.equals("a Ninja") ? "Ninja" : "Samurai", null, "");
			if (attacker != yuffie) placeP2Forward(mw, attacker);
			landHit(mw, k -> mw.unblockedAttackerHits(attacker, false, k));
			assertEquals(1, mw.gameState.getP1DamageZone().size(), hitter);
			assertEquals(hitter.equals("a Samurai") ? 0 : 1, mw.gameState.getP2Hand().size(), hitter);
		}
	}

	@Test
	void aPartyWatcherDrawsWhenAPartyDealsDamageNotASingleAttacker() throws Exception {
		for (boolean party : new boolean[] { true, false }) {
			MainWindow mw = decksForBothPlayers();
			placeBackup(mw, dealt("Andoria", "Water", "Backup", 2, 0, "Queen", "TYPE-0",
					"When a party you control deals damage to your opponent, draw 1 card."), false);
			CardData a = makeForward("A", "Water", 2, 5000);
			placeP2Forward(mw, a);
			placeP2Forward(mw, makeForward("B", "Water", 2, 5000));
			if (party) landHit(mw, k -> mw.unblockedPartyHits(false, mw.partyMemberBaseCards(false, List.of(0, 1)), k));
			else landHit(mw, k -> mw.unblockedAttackerHits(a, false, k));
			assertEquals(1, mw.gameState.getP1DamageZone().size(), party ? "the party's point" : "the attacker's point");
			assertEquals(party ? 1 : 0, mw.gameState.getP2Hand().size(), party ? "a party hit" : "one attacker is no party");
		}
	}

	@Test
	void varunaBecomesAForwardWhenAForwardYouControlDealsDamage() throws Exception {
		MainWindow mw = decksForBothPlayers();
		CardData varuna = dealt("Varuna", "Fire", "Monster", 2, 8000, "Varuna", "X", "When a Forward you control deals "
				+ "damage to your opponent, if Varuna is not a Forward, Varuna also becomes a Forward with 8000 power and "
				+ "Brave. (This effect does not end at the end of the turn. This ability will not trigger if Varuna is a "
				+ "Forward.)");
		mw.gameState.getIdentity().put(varuna, false);
		mw.placeP2CardInMonsterZone(varuna);
		CardData attacker = makeForward("Attacker", "Fire", 2, 5000);
		placeP2Forward(mw, attacker);
		assertFalse(mw.isP2MonsterTemporarilyForward(0));
		landHit(mw, k -> mw.unblockedAttackerHits(attacker, false, k));
		assertTrue(mw.isP2MonsterTemporarilyForward(0));
	}

	private static final String LYSE_17_081H = "You cannot play Lyse or Card Name Yda while already in control of either "
			+ "Character.[[br]]   If a Forward forming a party you control is dealt damage, the damage becomes 0 "
			+ "instead.[[br]]   When a party you control deals damage to your opponent, draw 1 card. Lyse deals your "
			+ "opponent 1 point of damage. This effect will trigger only once per turn.";

	@Test
	void lysesOwnPointIsHerPartysDamageOnlyWhileSheFormsIt() throws Exception {
		for (boolean lyseAttacks : new boolean[] { true, false }) {
			MainWindow mw = decksForBothPlayers();
			placeBackup(mw, dealt("Andoria", "Water", "Backup", 2, 0, "Queen", "TYPE-0",
					"When a party you control deals damage to your opponent, draw 1 card."), false);
			mw.suppressAutoAbilityForNextCards = 1;
			CardData lyse = dealt("Lyse", "Earth", "Forward", 4, 8000, "Fighter", "XIV", LYSE_17_081H);
			placeP2Forward(mw, lyse);
			CardData a = makeForward("A", "Earth", 2, 5000), b = makeForward("B", "Earth", 2, 5000);
			placeP2Forward(mw, a);
			placeP2Forward(mw, b);
			List<CardData> party = lyseAttacks ? List.of(lyse, a) : List.of(a, b);
			mw.p2DeclaredAttackers.addAll(party);
			landHit(mw, k -> mw.unblockedPartyHits(false, party, k));
			assertEquals(2, mw.gameState.getP1DamageZone().size(), "the party's point and Lyse's");
			// Andoria and Lyse draw for the party's point; Andoria again for Lyse's while she is in it.
			assertEquals(lyseAttacks ? 3 : 2, mw.gameState.getP2Hand().size(),
					lyseAttacks ? "Lyse's point is the party's" : "Lyse at home deals hers alone");
		}
	}

	private static final String GARUDA_29_046L_FULL = "When Garuda (XVI) deals damage to your opponent or when Benedikta "
			+ "primes into Garuda (XVI), reveal the top 2 cards of your deck. Add 1 Wind Character among them to your hand "
			+ "or play 1 Wind Character among them onto the field, and put the rest of the cards into the Break Zone."
			+ "[[br]][[s]]Aerial Blast[[/]] 《S》《5》《Dull》: Garuda (XVI) deals your opponent 1 point of damage. You can "
			+ "only use this ability during your turn and only once per turn.";

	@Test
	void garudasAerialBlastIsDamageItDealsWhileItIsOnTheField() {
		for (boolean onField : new boolean[] { true, false }) {
			MainWindow mw = decksForBothPlayers();
			mw.gameState.getP2MainDeck().clear();
			CardData wind = makeForward("Wind Forward", "Wind", 2, 5000), fire = makePlainBackup("Fire Backup", "Fire", 2);
			for (CardData c : List.of(wind, fire)) {
				mw.gameState.getIdentity().put(c, false);
				mw.gameState.getP2MainDeck().add(c);
			}
			CardData garuda = dealt("Garuda (XVI)", "Wind", "Forward", 4, 9000, "Eikon", "XVI", GARUDA_29_046L_FULL);
			placeP2Forward(mw, garuda);
			if (!onField) mw.breakP2Forward(0);
			ActionResolver.parse("Garuda (XVI) deals your opponent 1 point of damage.", garuda)
					.accept(mw.buildGameContext(false));
			resolveStack(mw);
			assertEquals(1, mw.gameState.getP1DamageZone().size());
			assertEquals(onField ? 0 : 2, mw.gameState.getP2MainDeck().size(),
					onField ? "it dealt the damage, and revealed the top 2" : "a card off the field triggers nothing");
			assertEquals(onField, mw.gameState.getP2BreakZone().contains(fire), "the rest go to the Break Zone");
		}
	}

	// =========================================================================================
	// Opus 22 sweep. A Break Zone cost printed after a discard or a dull — the six Standard Units
	// (22-002C Red Mage and friends), 13-026C Tellah, 15-069C Cu Sith, 16-106R Andrea Rhodea,
	// 20-098R Chadley — was swallowed by the cost in front of it, so the card stayed on the field.
	// "Remove N Job X" (22-049H Bartz, 15-094L Nyx) and "1 Card Name Jecht or Card Name Sin"
	// (30-007L) looked for a card of that whole name and could never be paid. 22-039C Epiornis's
	// second blocking limit, behind Damage 3, was not read, and a printed limit outlived the loss of
	// its card's abilities. Boosts for "the Card Name Yuri you control" (22-046R Chelinka, 20-048R
	// Stiltzkin), "the Earth Forwards you control" (2-081L Gabranth, 28-112C Lion) and "then Yang"
	// (2-091C) went to a card of that literal name, as did 4-071R Raya-O-Senna's second shield. The
	// CPU paid "Put the top N cards of your deck into the Break Zone" (22-075H Edea) from its
	// opponent's deck, and answered every "select 1 number" (22-077H Garuda (III)) with 11.
	// =========================================================================================


	@Test
	void aBreakZoneCostPrintedAfterADiscardIsPaid() {
		MainWindow mw = new MainWindow();
		CardData redMage = dealt("Red Mage", "Fire", "Backup", 2, 0, "Standard Unit", "V",
				"《Dull》, discard 1 Fire card, put Red Mage into the Break Zone: Choose 1 Forward. Deal it 8000 damage.");
		placeBackup(mw, redMage, false);
		placeP1Forward(mw, makeForward("Theirs", "Fire", 3, 9000));
		CardData fodder = makeForward("Fodder", "Fire", 1, 1000);
		mw.gameState.getIdentity().put(fodder, false);
		mw.gameState.getP2Hand().add(fodder);
		assertTrue(p2Uses(mw, redMage, 0));
		assertEquals(Set.of(fodder, redMage), Set.copyOf(mw.gameState.getP2BreakZone()), "the discard and Red Mage");
		assertNull(mw.p2BackupCards[0]);
		assertEquals(8000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void theBreakZoneCostLeavesTheCostInFrontOfItAsPrinted() {
		ActionAbility cuSith = CardData.parseActionAbilities("《Dull》, discard 3 cards, each of a different card type, "
				+ "put Cu Sith into the Break Zone: Draw 4 cards.").get(0);
		assertEquals(List.of(new BreakZoneCost("Cu Sith", 1, "")), cuSith.breakZoneCosts());
		assertEquals(CardData.parseActionAbilities("《Dull》, discard 3 cards, each of a different card type: Draw 4 cards.")
				.get(0).discardCosts(), cuSith.discardCosts());

		ActionAbility andrea = CardData.parseActionAbilities("《Dull》, dull 1 active Card Name Cloud, put Andrea Rhodea "
				+ "into the Break Zone: Choose 1 Forward. Put it at the bottom of its owner's deck.").get(0);
		assertEquals(List.of(new BreakZoneCost("Andrea Rhodea", 1, "")), andrea.breakZoneCosts());
		assertEquals(CardData.parseActionAbilities("《Dull》, dull 1 active Card Name Cloud: Draw 1 card.")
				.get(0).dullForwardCosts(), andrea.dullForwardCosts());
	}

	@Test
	void bartzRemovesThreeWarriorsOfLightFromTheBreakZone() {
		CardData bartz = dealt("Bartz", "Wind", "Forward", 4, 8000, "Warrior of Light", "V",
				"Remove 3 Job Warrior of Light in the Break Zone from the game: Draw 1 card.");
		RemoveFromGameCost cost = bartz.actionAbilities().get(0).removeFromGameCosts().get(0);
		assertEquals(3, cost.count());
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, bartz);
		mw.gameState.getP2BreakZone().add(makeForward("Not One", "Wind", 1, 1000));
		for (int i = 1; i <= 3; i++) {
			assertFalse(mw.autoAbilityTriggers.rfgCostSatisfied(cost, false), "only " + (i - 1));
			CardData warrior = dealt("Warrior" + i, "Wind", "Forward", 1, 1000, "Warrior of Light", null, "");
			mw.gameState.getIdentity().put(warrior, false);
			mw.gameState.getP2BreakZone().add(warrior);
		}
		assertTrue(mw.autoAbilityTriggers.rfgCostSatisfied(cost, false));
		p2Uses(mw, bartz, 0);
		assertEquals(List.of("Not One"), mw.gameState.getP2BreakZone().stream().map(CardData::name).toList());
	}

	@Test
	void jechtRemovesAJechtOrASin() {
		RemoveFromGameCost cost = CardData.parseActionAbilities("Remove 1 Card Name Jecht or Card Name Sin in your Break "
				+ "Zone from the game: Choose 1 Forward. Deal it 10000 damage.").get(0).removeFromGameCosts().get(0);
		for (String name : List.of("Jecht", "Sin", "Tidus")) {
			MainWindow mw = new MainWindow();
			mw.gameState.getP2BreakZone().add(makeForward(name, "Fire", 1, 1000));
			assertEquals(!name.equals("Tidus"), mw.autoAbilityTriggers.rfgCostSatisfied(cost, false), name);
		}
	}

	@Test
	void epiornisSecondBlockingLimitNeedsThreeDamage() {
		for (int damage : new int[] { 2, 3 }) {
			MainWindow mw = new MainWindow();
			for (int i = 0; i < damage; i++) mw.gameState.getP1DamageZone().add(makeForward("D" + i, "Fire", 1, 1000));
			CardData epiornis = dealt("Epiornis", "Wind", "Monster", 2, 0, null, "IX",
					"During your turn, Epiornis also becomes a Forward with 5000 power.[[br]]Epiornis cannot be blocked by a "
					+ "Forward of cost 4 or more.[[br]]Damage 3 -- Epiornis cannot be blocked by a Forward of cost 3 or less.");
			mw.gameState.getIdentity().put(epiornis, true);
			mw.placeCardInMonsterZone(epiornis);
			assertTrue(mw.p1AttackerCostFiltersExclude(epiornis, 4));
			assertEquals(damage == 3, mw.p1AttackerCostFiltersExclude(epiornis, 3), damage + " damage");
		}
	}

	@Test
	void aPrintedBlockingLimitGoesWithTheCardsAbilities() {
		MainWindow mw = new MainWindow();
		CardData thief = dealt("Thief", "Wind", "Forward", 2, 5000, null, null,
				"Thief cannot be blocked by a Forward of cost 4 or more.");
		placeP1Forward(mw, thief);
		assertTrue(mw.p1AttackerCostFiltersExclude(thief, 4));
		mw.lostAbilitiesCards.add(thief);
		assertFalse(mw.p1AttackerCostFiltersExclude(thief, 4));
	}

	@Test
	void chelinkaGivesYuriHasteWithThreeFfccCharacters() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, dealt("Chelinka", "Wind", "Forward", 3, 7000, null, "FFCC",
				"If you control 3 or more Category FFCC Characters, the Card Name Yuri you control gains Haste."));
		placeP2Forward(mw, dealt("Yuri", "Water", "Forward", 3, 7000, null, "FFCC", ""));
		assertFalse(mw.effectiveP2HasTrait(1, CardData.Trait.HASTE), "2 of them");
		placeP2Forward(mw, dealt("Third", "Wind", "Forward", 3, 7000, null, "FFCC", ""));
		assertTrue(mw.effectiveP2HasTrait(1, CardData.Trait.HASTE));
		assertFalse(mw.effectiveP2HasTrait(2, CardData.Trait.HASTE), "Yuri alone");
	}

	@Test
	void stiltzkinBoostsBothTheNamesHeLists() {
		MainWindow mw = new MainWindow();
		placeBackup(mw, dealt("Stiltzkin", "Wind", "Backup", 2, 0, null, "FFCC", "If you control a Card Name Chelinka and "
				+ "Card Name Yuri, the Card Name Chelinka and Card Name Yuri you control gain +2000 power."), false);
		placeP2Forward(mw, makeForward("Chelinka", "Wind", 3, 7000));
		assertEquals(7000, mw.effectiveP2ForwardPower(0), "no Yuri");
		placeP2Forward(mw, makeForward("Yuri", "Water", 3, 7000));
		placeP2Forward(mw, makeForward("Other", "Water", 3, 7000));
		assertEquals(List.of(9000, 9000, 7000), List.of(mw.effectiveP2ForwardPower(0), mw.effectiveP2ForwardPower(1),
				mw.effectiveP2ForwardPower(2)));
	}

	@Test
	void aConditionalBoostReachesTheForwardsOfTheElementItNames() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, dealt("Gabranth", "Earth", "Forward", 5, 8000, "Judge", "XII",
				"If you have received 6 points of damage or more, the Earth Forwards you control gain Brave."));
		placeP2Forward(mw, makeForward("Earth One", "Earth", 3, 7000));
		placeP2Forward(mw, makeForward("Fire One", "Fire", 3, 7000));
		for (int i = 0; i < 6; i++) {
			assertFalse(mw.effectiveP2HasTrait(1, CardData.Trait.BRAVE), i + " damage");
			mw.gameState.getP2DamageZone().add(makeForward("D" + i, "Fire", 1, 1000));
		}
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE));
		assertTrue(mw.effectiveP2HasTrait(1, CardData.Trait.BRAVE));
		assertFalse(mw.effectiveP2HasTrait(2, CardData.Trait.BRAVE));

		MainWindow lions = new MainWindow();
		placeP2Forward(lions, dealt("Lion", "Water", "Forward", 5, 8000, null, "XI",
				"If you control 5 or more Water Forwards, the Water Forwards you control gain +1000 power."));
		for (int i = 0; i < 3; i++) placeP2Forward(lions, makeForward("Water" + i, "Water", 2, 5000));
		assertEquals(5000, lions.effectiveP2ForwardPower(1), "4 of them");
		placeP2Forward(lions, makeForward("Water3", "Water", 2, 5000));
		placeP2Forward(lions, makeForward("Fire", "Fire", 2, 5000));
		assertEquals(6000, lions.effectiveP2ForwardPower(1));
		assertEquals(5000, lions.effectiveP2ForwardPower(5));
	}

	@Test
	void yangWantsAMonkByNameOrByJob() {
		for (String partner : List.of("name", "job", "neither")) {
			MainWindow mw = new MainWindow();
			placeP2Forward(mw, dealt("Yang", "Earth", "Forward", 3, 6000, "Monk", "IV",
					"If you control a Card Name Monk or a Job Monk other than Yang, then Yang gains +2000 power and Brave."));
			placeP2Forward(mw, dealt(partner.equals("name") ? "Monk" : "Partner", "Earth", "Forward", 2, 5000,
					partner.equals("job") ? "Monk" : "Standard Unit", null, ""));
			boolean boosted = !partner.equals("neither");
			assertEquals(boosted ? 8000 : 6000, mw.effectiveP2ForwardPower(0), partner);
			assertEquals(boosted, mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE), partner);
		}
	}

	@Test
	void rayaShieldsBothTheNamesSheLists() {
		MainWindow mw = new MainWindow();
		placeBackup(mw, dealt("Raya-O-Senna", "Wind", "Backup", 2, 0, null, "XIV", "The Card Name A-Ruhn-Senna and Card "
				+ "Name Kan-E-Senna you control cannot be chosen by your opponent's abilities."), false);
		assertTrue(mw.icbGrantsImmunity(makeForward("A-Ruhn-Senna", "Ice", 3, 7000), false, false));
		assertTrue(mw.icbGrantsImmunity(makeForward("Kan-E-Senna", "Ice", 3, 7000), false, false));
		assertFalse(mw.icbGrantsImmunity(makeForward("Kan-E-Senna", "Ice", 3, 7000), false, true), "Summons still may");
		assertFalse(mw.icbGrantsImmunity(makeForward("Raya-O-Senna", "Ice", 3, 7000), false, false));
	}

	@Test
	void theCpuPaysAMillCostFromItsOwnDeck() {
		MainWindow mw = decksForBothPlayers();
		placeP1Forward(mw, makeForward("Theirs", "Fire", 3, 9000));
		CardData edea = dealt("Edea", "Lightning", "Forward", 5, 8000, "Witch", "VIII", "Put the top 2 cards of your deck "
				+ "into the Break Zone: Choose 1 Forward. It loses 4000 power until the end of the turn. If there are 10 or "
				+ "more cards in your Break Zone, it loses 8000 power until the end of the turn instead.");
		placeP2Forward(mw, edea);
		for (int i = 0; i < 8; i++) mw.gameState.getP2BreakZone().add(makeForward("Z" + i, "Fire", 1, 1000));
		int own = mw.gameState.getP2MainDeck().size(), theirs = mw.gameState.getP1MainDeck().size();
		assertTrue(p2Uses(mw, edea, 0));
		assertEquals(own - 2, mw.gameState.getP2MainDeck().size());
		assertEquals(theirs, mw.gameState.getP1MainDeck().size());
		assertEquals(1000, mw.effectiveP1ForwardPower(0), "the 2 paid make 10");
	}

	@Test
	void theCpuSelectsTheCostMostOpposingForwardsShare() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Cost2", "Fire", 2, 8000));
		for (int i = 0; i < 2; i++) placeP1Forward(mw, makeForward("Cost3 " + i, "Fire", 3, 8000));
		placeP2Forward(mw, dealt("Garuda (III)", "Lightning", "Forward", 5, 8000, "Garuda", "III", "When Garuda (III) enters "
				+ "the field, select 1 number. Deal 8000 damage to all the Forwards of the same cost as the selected number "
				+ "opponent controls."));
		resolveStack(mw);
		assertEquals(List.of("Cost2"), mw.p1ForwardCards.stream().map(CardData::name).toList());
	}

	@Test
	void theCpuSparesItsOwnForwardsWhenTheNumberReachesBothSides() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Cost2", "Fire", 2, 8000));
		for (int i = 0; i < 2; i++) placeP1Forward(mw, makeForward("Cost3 " + i, "Fire", 3, 8000));
		for (int i = 0; i < 2; i++) placeP2Forward(mw, makeForward("Own" + i, "Ice", 3, 8000));
		ActionResolver.parse("Select 1 number. Dull all the Forwards of that cost.",
				makePlainBackup("Arithmetician", "Ice", 2)).accept(mw.buildGameContext(false));
		assertEquals(List.of(CardState.DULL, CardState.ACTIVE, CardState.ACTIVE), mw.p1ForwardStates);
		assertEquals(List.of(CardState.ACTIVE, CardState.ACTIVE), mw.p2ForwardStates);
	}

	@Test
	void theCpuNamesTheCommonestCostInItsDeckForVanille() {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 3; i++) mw.gameState.getP2MainDeck().add(makeForward("Deck" + i, "Earth", 4, 7000));
		GameContext ctx = mw.buildGameContext(false);
		ctx.adviseNumberUse(GameContext.NumberUse.COST_OF_OWN_DECK_TOP);
		assertEquals(4, ctx.selectNumber(0, 11, "Select a number:"));
		assertEquals(11, ctx.selectNumber(0, 11, "Select a number:"), "the hint is spent");
	}

	@Test
	void minwusChosenCardIsCastableOnlyWithAnEmptyHand() {
		MainWindow mw = new MainWindow();
		CardData chosen = makeForward("Chosen", "Fire", 1, 1000);
		mw.gameState.getIdentity().put(chosen, false);
		mw.gameState.getP2BreakZone().add(chosen);
		ActionResolver.parse("Choose 1 card in your Break Zone. During this turn, you can cast it at any time you could "
				+ "normally cast it as long as you have no cards in hand.", dealt("Minwu (FFBE)", "Fire", "Forward", 3, 7000,
				"White Mage", "FFBE", "")).accept(mw.buildGameContext(false));
		assertTrue(mw.bzPlayableP2.containsKey(chosen));
		assertTrue(mw.borrowedHandConditionMet(chosen, false));
		mw.gameState.getP2Hand().add(makeForward("In Hand", "Fire", 1, 1000));
		assertFalse(mw.borrowedHandConditionMet(chosen, false));
	}

	// =========================================================================================
	// Opus 21 sweep. (Board behaviour.) A chosen Forward that is only marked "remove it from the game
	// instead" (21-008R Vermilion Bird l'Cie Caetuna); "Dull it and it gains …" (21-009C Warrior), and a
	// Job choice whose type noun was read into the Job (also 25-037H Queen, 3-051R Eight); power
	// beside a quoted "cannot be chosen" shield (21-131S Warrior of Light and four older cards); what
	// follows a declined search (21-134S Bartz); Break Zone costs by plural, Character, Category and
	// the other printed types (21-008R, 14-106H Golbez), and what the CPU will give up for them; damage
	// shields over two subjects (21-106H Jed, 21-113R Bikke); a P2 Monster entering dull (21-078C Ram).
	// =========================================================================================


	private static final String VERMILION_21_008R = "《Dull》: Choose 1 Forward. If it is put from the field into the Break "
			+ "Zone this turn, remove it from the game instead.[[br]]《Dull》, put 3 Backups into the Break Zone: Choose 2 "
			+ "Forwards. Deal them 10000 damage.";

	@Test
	void vermilionBirdOnlyMarksTheForwardItChooses() {
		MainWindow mw = new MainWindow();
		CardData bird = dealt("Vermilion Bird l'Cie Caetuna", "Fire", "Backup", 3, 0, "l'Cie", "TYPE-0", VERMILION_21_008R);
		placeBackup(mw, bird, false);
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		placeP1Forward(mw, victim);
		assertTrue(p2Uses(mw, bird, 0));
		assertEquals(List.of(victim), mw.p1ForwardCards, "still on the field");
		abilityOf(mw, bird, false, "Choose 1 Forward. Break it.");
		assertTrue(mw.p1ForwardCards.isEmpty());
		assertTrue(mw.gameState.getP1BreakZone().isEmpty());
		assertTrue(mw.gameState.getP1RemovedFromGame().contains(victim));
	}

	@Test
	void warriorDullsAndShieldsTheForwardItChooses() {
		MainWindow mw = new MainWindow();
		CardData warrior = dealt("Warrior", "Fire", "Forward", 2, 5000, "Warrior", "I", "Put Warrior into the Break Zone: Choose "
				+ "1 Job Warrior Forward or Card Name Warrior Forward you control. Dull it and it gains \"This Forward cannot be "
				+ "broken.\" until the end of the turn.");
		CardData ally = makeJobForward("Ally", "Fire", "Warrior");
		placeP2Forward(mw, warrior);
		placeP2Forward(mw, ally);
		assertTrue(p2Uses(mw, warrior, 0));
		assertEquals(List.of(ally), mw.p2ForwardCards);
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0));
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.CANNOT_BE_BROKEN));
	}

	@Test
	void theTargetsOfAJobChoiceStopAtItsTypeNoun() {
		CardData src = makeForward("Source", "Fire", 3, 7000);
		for (String[] c : new String[][] {
				{"1 Job Warrior  Forward or Card Name Warrior  Forward you control. Dull it.", "Warrior", "Warrior", "F"},
				{"up to 2 Job Chocobo and/or Card Name Chocobo Characters in your Break Zone. Add them to your hand.",
						"Chocobo", "Chocobo", "FBM"},
				{"up to 2 Job Class Zero Cadet Backups. Activate them.", "Class Zero Cadet", null, "B"},
				{"up to 3 Job Class Zero Cadet Characters you control. Activate them.", "Class Zero Cadet", null, "FBM"},
				{"1 Job Warrior Forward you control. Dull it.", "Warrior", null, "F"},
				{"1 Job Warrior you control. Dull it.", "Warrior", null, "FBM"}}) {
			TargetSpec spec = ActionResolver.targetSpec("Choose " + c[0], src);
			assertEquals(c[1], spec.jobFilter(), c[0]);
			assertEquals(c[2], spec.cardNameFilter(), c[0]);
			assertEquals(c[3], (spec.inclForwards() ? "F" : "") + (spec.inclBackups() ? "B" : "")
					+ (spec.inclMonsters() ? "M" : ""), c[0]);
		}
	}

	@Test
	void powerBesideAQuotedShieldIsGivenWithIt() {
		record Card(String name, String text, int power, CardData.Trait trait) {}
		for (Card c : List.of(
				new Card("Warrior of Light", "gains +1000 power and \"Warrior of Light cannot be chosen by your opponent's abilities.\"", 1000, null),
				new Card("Cloud", "gains +1000 power and \"Cloud cannot be chosen by your opponent's abilities.\"", 1000, null),
				new Card("Nyx", "gains +1000 power, First Strike and \"Nyx cannot be chosen by your opponent's abilities.\"", 1000,
						CardData.Trait.FIRST_STRIKE),
				new Card("Dorando", "gains +4000 power, Brave and \"Dorando cannot be chosen by your opponent's abilities.\"", 4000,
						CardData.Trait.BRAVE),
				new Card("Vincent", "gains +2000 power, \"Vincent cannot be chosen by your opponent's Summons or abilities.\" and \"If "
						+ "Vincent is dealt damage by a Summon or an ability, the damage becomes 0 instead.\"", 2000, null))) {
			MainWindow mw = new MainWindow();
			CardData self = makeForward(c.name(), "Fire", 5, 7000);
			placeP1Forward(mw, self);
			CardData decoy = makeForward("Decoy", "Fire", 1, 1000);
			placeP1Forward(mw, decoy);
			CardData caster = makeForward("Caster", "Fire", 3, 7000);
			placeP2Forward(mw, caster);
			abilityOf(mw, self, true, "Until the end of the turn, " + c.name() + " " + c.text());
			assertEquals(7000 + c.power(), mw.effectiveP1ForwardPower(0), c.name());
			if (c.trait() != null) assertTrue(mw.effectiveP1HasTrait(0, c.trait()), c.name());
			abilityOf(mw, caster, false, "Choose 1 Forward opponent controls. Dull it.");
			assertEquals(List.of(CardState.ACTIVE, CardState.DULL), mw.p1ForwardStates, c.name());
			abilityOf(mw, caster, false, "Deal 3000 damage to all the Forwards opponent controls.");
			assertEquals(c.name().equals("Vincent") ? 0 : 3000, mw.p1ForwardDamage.get(0), c.name());
		}
	}

	@Test
	void aSecondQuotationThatCannotBeReadLeavesTheGrantUnclaimed() {
		CardData self = makeForward("Vincent", "Fire", 5, 7000);
		assertNull(ActionResolverPower.tryParseSelfGainsPowerAndCannotBeChosenUntilEot("Until the end of the turn, Vincent gains "
				+ "+2000 power, \"Vincent cannot be chosen by your opponent's abilities.\" and \"Vincent hums a tune.\"", self));
	}

	private static final String BARTZ_21_134S = "When Bartz enters the field, you may search for 1 Category DFF Character other than "
			+ "Light or Dark and add it to your hand. Gain 《C》.";

	@Test
	void decliningBartzsSearchStillGainsTheCrystal() {
		for (boolean accepts : List.of(true, false)) {
			MainWindow mw = new MainWindow() {
				@Override boolean decideYesNo(boolean chooserIsP1, String waitPrompt, BooleanSupplier localAsk,
						BooleanSupplier cpuAnswer) {
					return accepts;
				}
			};
			mw.gameState.initializeP2MainDeck(new ArrayList<>(List.of(categoryCard("Found", "Wind", "Forward", 3, "DFF"),
					makeForward("Other", "Fire", 1, 1000))), new Random(1));
			placeP2Forward(mw, dealt("Bartz", "Wind", "Forward", 4, 8000, "Adventurer", "DFF", BARTZ_21_134S));
			resolveStack(mw);
			assertEquals(1, mw.playerCrystals(false), "accepts=" + accepts);
			assertEquals(accepts ? 1 : 0, mw.gameState.getP2Hand().size());
		}
	}

	@Test
	void onlyWhatStandsAloneSurvivesADeclinedSearch() {
		CardData src = makeForward("Source", "Fire", 3, 7000);
		assertEquals("Gain 《C》.", AutoAbilityTriggers.afterDeclinedSearch(
				"search for 1 Category DFF Character and add it to your hand. Gain 《C》.", src));
		assertEquals("Activate all the Backups you control.", AutoAbilityTriggers.afterDeclinedSearch("search for 1 Job Sky Pirate "
				+ "of cost 2 or less and play it onto the field. Then, activate all the Backups you control.", src));
		assertEquals("During this turn, the cost required to cast your next Card Name Bahamut is reduced by 5.",
				AutoAbilityTriggers.afterDeclinedSearch("search for 1 Card Name Bahamut and add it to your hand. During this turn, the "
						+ "cost required to cast your next Card Name Bahamut is reduced by 5.", src));
		for (String tied : List.of(
				"search for 1 Summon and remove it from the game. You can cast it without paying the cost this turn.",
				"search for 1 Summon and put it into the Break Zone. When you do so, choose up to 2 Characters. Dull them and Freeze them.",
				"search for up to 2 Card Name The Emperor and remove them from the game. Then, draw 1 card and place 1 Palamecia "
						+ "Counter on The Emperor, for each card you removed due to this ability.",
				"search for 1 Category MOBIUS Character and add it to your hand. If it is a Card Name Wol, also gain 《C》.",
				"search for 1 Fire Summon and add it to your hand.",
				"draw 1 card. Gain 《C》."))
			assertNull(AutoAbilityTriggers.afterDeclinedSearch(tied, src), tied);
	}

	@Test
	void breakZoneCostsArePaidByTheTypesTheyPrint() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, categoryCard("Seven", "Fire", "Forward", 3, "VII"));
		CardData twin = MainWindow.buildCardData(new DeckCardDetail(null, "Twin", "Fire", 2, 5000, "Forward",
				false, 0, false, "", true, "Standard Unit", "IX", null));
		placeP2Forward(mw, twin);
		CardData stolen = makeForward("Stolen", "Fire", 4, 8000);
		placeP2Forward(mw, stolen);
		mw.gameState.getIdentity().put(stolen, true);
		placeP2Forward(mw, makeForward("Logos", "Earth", 2, 5000));
		placeBackup(mw, makePlainBackup("Cannoneer", "Lightning", 2), false);
		placeBackup(mw, makePlainBackup("Icy", "Ice", 2), false);
		placeBackup(mw, makePlainBackup("Cold", "Ice", 2), false);
		Map<String, Set<String>> paidBy = Map.of(
				"Backups", Set.of("Cannoneer", "Icy", "Cold"),
				"Ice Backups", Set.of("Icy", "Cold"),
				"Backup other than Cannoneer", Set.of("Icy", "Cold"),
				"Category VII Forward", Set.of("Seven"),
				"Forward without 《Multicard》", Set.of("Seven", "Stolen", "Logos"),
				"Character you control owned by your opponent", Set.of("Stolen"),
				"Card Name Ormi or 1 Card Name Logos", Set.of("Logos"),
				"Characters", Set.of("Seven", "Twin", "Stolen", "Logos", "Cannoneer", "Icy", "Cold"));
		CardData src = makeForward("Elsewhere", "Fire", 1, 1000);
		paidBy.forEach((type, names) -> {
			BreakZoneCost all = new BreakZoneCost("", names.size(), type);
			assertTrue(mw.autoAbilityTriggers.bzCostSatisfied(all, false), type);
			assertFalse(mw.autoAbilityTriggers.bzCostSatisfied(new BreakZoneCost("", names.size() + 1, type), false), type);
			assertEquals(names, mw.autoAbilityTriggers.autoResolveBzTargets(src, List.of(all), false).stream()
					.map(t -> mw.fieldCardDataOrNull(t).name()).collect(Collectors.toSet()), type);
		});
		assertFalse(mw.autoAbilityTriggers.bzCostSatisfied(new BreakZoneCost("", 1, "Monster"), false));
	}

	private static final String GOLBEZ_14_106H =
			"《Dull》, put 4 Characters into the Break Zone: Choose 1 Forward. You gain control of it.";

	@Test
	void golbezPaysFourCharactersForAForward() {
		MainWindow mw = new MainWindow();
		CardData golbez = dealt("Golbez", "Water", "Forward", 5, 8000, null, "IV", GOLBEZ_14_106H);
		placeP2Forward(mw, golbez);
		for (int i = 0; i < 4; i++) placeBackup(mw, makePlainBackup("Backup" + i, "Water", 1), false);
		CardData prize = makeForward("Prize", "Fire", 6, 9000);
		placeP1Forward(mw, prize);
		assertTrue(mw.canActivateAbility(golbez.actionAbilities().get(0), false, CardState.ACTIVE, -1, golbez, false));
		assertTrue(p2Uses(mw, golbez, 0));
		assertEquals(4, mw.gameState.getP2BreakZone().size());
		assertEquals(List.of(golbez, prize), mw.p2ForwardCards);
		assertTrue(mw.p1ForwardCards.isEmpty());
	}

	@Test
	void theCpuGivesUpSeveralCardsOnlyForAsMuchInReturn() {
		for (int prizeCost : List.of(3, 6)) {
			MainWindow mw = new MainWindow();
			CardData golbez = dealt("Golbez", "Water", "Forward", 5, 8000, null, "IV", GOLBEZ_14_106H);
			placeP2Forward(mw, golbez);
			for (int i = 0; i < 4; i++) placeBackup(mw, makePlainBackup("Backup" + i, "Water", 1), false);
			placeP1Forward(mw, makeForward("Prize", "Fire", prizeCost, 9000));
			assertEquals(prizeCost < 4, new ComputerPlayer(mw).p2ShouldHoldCostlySacrifice(golbez.actionAbilities().get(0), golbez));
		}
		MainWindow mw = new MainWindow();
		CardData bird = dealt("Vermilion Bird l'Cie Caetuna", "Fire", "Backup", 3, 0, "l'Cie", "TYPE-0", VERMILION_21_008R);
		placeBackup(mw, bird, false);
		for (int i = 0; i < 3; i++) placeBackup(mw, makePlainBackup("Backup" + i, "Fire", 2), false);
		placeP1Forward(mw, makeForward("Small", "Fire", 4, 9000));
		placeP1Forward(mw, makeForward("Too Big", "Fire", 9, 11000));
		ComputerPlayer cpu = new ComputerPlayer(mw);
		assertTrue(cpu.p2ShouldHoldCostlySacrifice(bird.actionAbilities().get(1), bird), "it breaks the cost-4 one alone");
		placeP1Forward(mw, makeForward("Second", "Fire", 4, 9000));
		assertFalse(cpu.p2ShouldHoldCostlySacrifice(bird.actionAbilities().get(1), bird));
		assertFalse(cpu.p2ShouldHoldCostlySacrifice(bird.actionAbilities().get(0), bird), "a Dull is no sacrifice");
	}

	@Test
	void jedShieldsWaterAndSopffoForwardsOnce() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, dealt("Jed", "Water", "Forward", 3, 7000, null, "SOPFFO", "If a Water Forward or a Category SOPFFO  Forward "
				+ "you control is dealt damage, reduce the damage by 1000 instead."));
		placeP2Forward(mw, categoryCard("Jack", "Fire", "Forward", 3, "SOPFFO"));
		placeP2Forward(mw, makeForward("Wet", "Water", 3, 7000));
		placeP2Forward(mw, makeForward("Dry", "Fire", 3, 7000));
		CardData caster = makeForward("Caster", "Fire", 3, 7000);
		placeP1Forward(mw, caster);
		abilityOf(mw, caster, true, "Deal 3000 damage to all the Forwards opponent controls.");
		assertEquals(List.of(2000, 2000, 2000, 3000), mw.p2ForwardDamage);
	}

	@Test
	void bikkeShieldsOtherPiratesAndVikingsFromOpposingAbilities() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, dealt("Bikke", "Water", "Forward", 7, 8000, "Pirate", "I", "The Job Pirate  Forwards and Card Name Viking  "
				+ "Forwards other than Bikke you control gain \"If this Forward is dealt damage by your opponent's abilities, the "
				+ "damage becomes 0 instead.\""));
		placeP2Forward(mw, makeJobForward("Mate", "Water", "Pirate"));
		placeP2Forward(mw, makeForward("Viking", "Water", 3, 7000));
		placeP2Forward(mw, makeForward("Landsman", "Water", 3, 7000));
		CardData caster = makeForward("Caster", "Fire", 3, 7000);
		placeP1Forward(mw, caster);
		abilityOf(mw, caster, true, "Deal 3000 damage to all the Forwards opponent controls.");
		assertEquals(List.of(3000, 0, 0, 3000), mw.p2ForwardDamage);
	}

	@Test
	void ramEntersDullOnEitherSide() {
		MainWindow mw = new MainWindow();
		mw.placeP2CardInMonsterZone(makeMonsterWithText("Ram", "Earth", "Ram enters the field dull."));
		mw.placeP2CardInMonsterZone(makeMonsterWithText("Other", "Earth", ""));
		assertEquals(List.of(CardState.DULL, CardState.ACTIVE), mw.p2MonsterStates);
	}

	// =========================================================================================
	// The choice made for the Stack is the choice the effect acts on. (Board behaviour.) Every card
	// here goes through its trigger or activation and the Stack, beside a card its own words leave
	// out: a condition in the choice, a type noun after a Job or a Card Name, "opponent controls" or
	// "in your Break Zone" printed after a second set, and effects that make their choice whole.
	// =========================================================================================


	@Test
	void queenActivatesOnlyCadetBackups() {
		MainWindow mw = new MainWindow();
		CardData queen = dealt("Queen", "Wind", "Forward", 3, 7000, "Class Zero Cadet", "TYPE-0", "《0》: Choose up to 2 Job Class Zero "
				+ "Cadet Backups. Activate them. You can only use this ability during your turn and only once per turn.");
		placeP2Forward(mw, queen);
		placeBackup(mw, jobCard("Other", "Wind", "Backup", 2, "Scholar"), false);
		placeBackup(mw, jobCard("Deuce", "Wind", "Backup", 2, "Class Zero Cadet"), false);
		mw.p2BackupStates[0] = CardState.DULL;
		mw.p2BackupStates[1] = CardState.DULL;
		assertTrue(p2Uses(mw, queen, 0));
		assertEquals(CardState.DULL, mw.p2BackupStates[0]);
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[1]);
	}

	@Test
	void eightActivatesCadetsOfEveryType() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, jobCard("Nine", "Wind", "Forward", 3, "Class Zero Cadet"));
		placeP2Forward(mw, jobCard("Stranger", "Wind", "Forward", 3, "Scholar"));
		placeBackup(mw, jobCard("Deuce", "Wind", "Backup", 2, "Class Zero Cadet"), false);
		mw.p2ForwardStates.set(0, CardState.DULL);
		mw.p2ForwardStates.set(1, CardState.DULL);
		mw.p2BackupStates[0] = CardState.DULL;
		p2Enters(mw, dealt("Eight", "Wind", "Forward", 3, 7000, "Class Zero Cadet", "TYPE-0",
				"When Eight enters the field, choose up to 3 Job Class Zero Cadet Characters you control. Activate them."));
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0));
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(1));
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
	}

	private static final String BARTZ_29_052H = "When Bartz enters the field, choose up to 2 Job Chocobo and/or Card Name Chocobo "
			+ "Characters in your Break Zone. Add them to your hand.[[br]]When a Forward you control attacks, choose 1 Forward "
			+ "opponent controls. Deal it 4000 damage.[[br]]Dull 1 active Job Chocobo or Card Name Chocobo: Until the end of the "
			+ "turn, Bartz gains Haste and Bartz's power becomes 9000.";

	@Test
	void bartzFetchesChocobosAndHitsWhenAForwardAttacks() {
		MainWindow mw = new MainWindow();
		buryP2(mw, jobCard("Boko", "Wind", "Backup", 1, "Chocobo"), jobCard("Chocobo", "Wind", "Forward", 1, null),
				jobCard("Moogle", "Wind", "Backup", 1, "Moogle"));
		CardData bartz = p2Enters(mw, dealt("Bartz", "Wind", "Forward", 5, 7000, "Wanderer/Warrior of Light", "V", BARTZ_29_052H));
		assertEquals(Set.of("Boko", "Chocobo"), namesOf(mw.gameState.getP2Hand()));
		assertEquals(Set.of("Moogle"), namesOf(mw.gameState.getP2BreakZone()));
		placeP1Forward(mw, makeForward("Victim", "Fire", 5, 9000));
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(bartz, false);
		resolveStack(mw);
		assertEquals(List.of(4000), mw.p1ForwardDamage);
	}

	@Test
	void dancerFetchesOnlyADancerForward() {
		for (boolean forward : List.of(true, false)) {
			MainWindow mw = new MainWindow();
			buryP2(mw, jobCard("Stepper", "Lightning", "Backup", 2, "Dancer"), jobCard("Bystander", "Lightning", "Forward", 2, "Knight"));
			if (forward) buryP2(mw, jobCard("Penelo", "Lightning", "Forward", 2, "Dancer"));
			p2Enters(mw, dealt("Dancer", "Lightning", "Backup", 3, 0, "Standard Unit", "FFTS", "When Dancer enters the field, choose 1 "
					+ "Job Dancer Forward or Card Name Dancer Forward in your Break Zone. Add it to your hand."));
			assertEquals(forward ? Set.of("Penelo") : Set.of(), namesOf(mw.gameState.getP2Hand()));
		}
	}

	@Test
	void monkFightsBesideEitherOfItsPrintings() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Weak", "Fire", 3, 5000));
		p2Enters(mw, dealt("Monk", "Earth", "Forward", 3, 6000, "Standard Unit", "III", "When Monk enters the field, choose 1 Job Monk "
				+ "Forward or Card Name Monk Forward you control and 1 Forward opponent controls. Each Forward deals damage equal to "
				+ "its power to the other."));
		assertTrue(mw.p1ForwardCards.isEmpty());
		assertEquals(List.of(5000), mw.p2ForwardDamage);

		mw = new MainWindow();
		placeP1Forward(mw, makeForward("Weak", "Fire", 3, 5000));
		placeP2Forward(mw, makeForward("Knight", "Earth", 3, 9000));
		placeP2Forward(mw, jobCard("Yang", "Earth", "Forward", 3, "Monk"));
		CardData monk = dealt("Monk", "Earth", "Backup", 3, 0, "Standard Unit", "XIV", "《Earth》《Dull》, put Monk into the Break Zone: "
				+ "Choose 1 Job Monk Forward or Card Name Monk Forward you control and 1 Forward opponent controls. Each Forward deals "
				+ "damage equal to its power to the other. You can only use this ability during your turn.");
		placeBackup(mw, monk, false);
		assertTrue(p2Uses(mw, monk, 0));
		assertTrue(mw.p1ForwardCards.isEmpty());
		assertEquals(List.of(0, 5000), mw.p2ForwardDamage);
	}

	@Test
	void aCardNameChoiceStopsAtItsTypeNoun() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Barret", "Fire", 3, 7000));
		placeP2Forward(mw, makeForward("Cloud", "Fire", 3, 7000));
		CardData jessie = dealt("Jessie", "Fire", "Backup", 2, 0, null, "VII",
				"《Dull》: Choose 1 Card Name Cloud Forward. It gains +2000 power until the end of the turn.");
		placeBackup(mw, jessie, false);
		assertTrue(p2Uses(mw, jessie, 0));
		assertEquals(7000, mw.effectiveP2ForwardPower(0));
		assertEquals(9000, mw.effectiveP2ForwardPower(1));

		mw = new MainWindow();
		buryP2(mw, jobCard("Waltrill", "Ice", "Forward", 3, null));
		mw.aiDeclaredActions = List.of("Choose 1 Card Name Waltrill Forward in your Break Zone. Play it onto the field.");
		p2Enters(mw, dealt("Norschtalen", "Ice", "Forward", 5, 7000, null, "FFCC", "When Norschtalen enters the field, select 1 of the 2 "
				+ "following actions.[[br]]\"Choose 1 Category FFCC Forward other than Card Name Norschtalen in your Break Zone. Add it "
				+ "to your hand.\"[[br]]\"Choose 1 Card Name Waltrill Forward in your Break Zone. Play it onto the field.\""));
		assertEquals(Set.of("Norschtalen", "Waltrill"), namesOf(mw.p2ForwardCards));
	}

	@Test
	void miraChoosesACharacterThatIsNoForward() {
		MainWindow mw = new MainWindow();
		CardData mira = dealt("Mira", "Water", "Forward", 4, 8000, null, "FFCC", "《Dull》: Choose 1 Category FFCC Character other than "
				+ "Forward you control. Activate it. Until the end of the turn, it also becomes a Forward with 8000 power.");
		placeP2Forward(mw, mira);
		placeP2Forward(mw, categoryCard("Ally", "Water", "Forward", 3, "FFCC"));
		placeBackup(mw, categoryCard("Shop", "Water", "Backup", 2, "FFCC"), false);
		mw.p2ForwardStates.set(1, CardState.DULL);
		mw.p2BackupStates[0] = CardState.DULL;
		assertTrue(p2Uses(mw, mira, 0));
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(1));
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
	}

	@Test
	void aMonsterThatIsAlsoAForwardIsNotJustAnyMonster() {
		MainWindow mw = new MainWindow();
		CardData relm = dealt("Relm", "Water", "Forward", 3, 5000, "Pictomancer", "VI",
				"《Dull》: Choose 1 Monster that is also a Forward. It gains +2000 power until the end of the turn.");
		placeP2Forward(mw, relm);
		CardData still = makeMonsterWithText("Still", "Water", ""), moving = makeMonsterWithText("Moving", "Water", "");
		for (CardData c : List.of(still, moving)) {
			mw.gameState.getIdentity().put(c, false);
			mw.placeP2CardInMonsterZone(c);
		}
		abilityOf(mw, moving, false, "Until the end of the turn, Moving also becomes a Forward with 5000 power.");
		assertTrue(p2Uses(mw, relm, 0));
		assertEquals(List.of(3000, 5000), List.of(mw.effectiveP2MonsterPower(0), mw.effectiveP2MonsterPower(1)));
	}

	@Test
	void jokerShieldsAForwardWithBrave() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Plain", "Earth", 3, 9000));
		placeP2Forward(mw, makeTraitForward("Bold", "Earth", 3, 9000, CardData.Trait.BRAVE));
		CardData joker = dealt("Joker", "Earth", "Backup", 2, 0, "Cardian", "XI", "《Earth》《Dull》: Choose 1 Forward with Brave. During "
				+ "this turn, the next damage dealt to it is reduced by 2000 instead.");
		placeBackup(mw, joker, false);
		assertTrue(p2Uses(mw, joker, 0));
		CardData caster = makeForward("Caster", "Fire", 3, 7000);
		placeP1Forward(mw, caster);
		abilityOf(mw, caster, true, "Deal 3000 damage to all the Forwards opponent controls.");
		assertEquals(List.of(3000, 1000), mw.p2ForwardDamage);
	}

	@Test
	void aLimitBreakForwardIsChosenForItsPrinting() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Plain", "Fire", 6, 9000));
		placeP1Forward(mw, MainWindow.buildCardData(new DeckCardDetail(null, "Limit", "Fire", 5, 7000, "Forward",
				true, 2, false, "", false, null, null, null)));
		p2Enters(mw, dealt("Odin", "Lightning", "Forward", 3, 7000, null, "IX",
				"When Odin enters the field, choose 1 Forward with 《LB》 of cost 6 or less. Break it."));
		assertEquals(Set.of("Plain"), namesOf(mw.p1ForwardCards));
	}

	@Test
	void onlyWhatLeftTheFieldThisTurnIsTakenBack() {
		record Card(String name, String type, String text, boolean toField) {}
		for (Card c : List.of(
				new Card("Muraga Fennes", "Forward", "When Muraga Fennes enters the field, choose 1 Forward put in your Break Zone from the "
						+ "field during this turn. Add it to your hand.", false),
				new Card("Rydia", "Backup", "When Rydia enters the field, choose 1 Forward put in your Break Zone from the field during this "
						+ "turn. Play it onto the field.", true),
				new Card("Regis", "Forward", "When Regis enters the field, choose up to 2 Forwards other than Card Name Regis, Light or Dark "
						+ "put in your Break Zone from the field during this turn. Play them onto the field.", true),
				new Card("Sphene", "Forward", "《0》: Choose 1 Forward other than Card Name Sphene put in your Break Zone from the field "
						+ "during this turn. Add it to your hand. You can only use this ability during your turn and only once per turn.",
						false))) {
			MainWindow mw = new MainWindow();
			buryP2(mw, makeForward("Old", "Earth", 7, 10000));
			placeP2Forward(mw, makeForward("Fresh", "Earth", 3, 7000));
			placeP2Forward(mw, makeForward("Standing", "Earth", 7, 10000));
			mw.buildGameContext(false).breakTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD));
			resolveStack(mw);
			assertEquals(Set.of("Old", "Fresh"), namesOf(mw.gameState.getP2BreakZone()), c.name());
			CardData src = p2Enters(mw, dealt(c.name(), "Earth", c.type(), 5, c.type().equals("Backup") ? 0 : 8000, null, null, c.text()));
			if (!src.actionAbilities().isEmpty()) assertTrue(p2Uses(mw, src, 0));
			assertEquals(Set.of("Old"), namesOf(mw.gameState.getP2BreakZone()), c.name());
			assertEquals(c.toField(), namesOf(mw.p2ForwardCards).contains("Fresh"), c.name());
			assertEquals(c.toField() ? Set.of() : Set.of("Fresh"), namesOf(mw.gameState.getP2Hand()), c.name());
		}
	}

	@Test
	void imaginaryBrawlerStopsTheDearestForwardFromBlocking() {
		MainWindow mw = new MainWindow();
		CardData cheap = makeForward("Cheap", "Fire", 2, 10000), dear = makeForward("Dear", "Fire", 7, 1000);
		placeP1Forward(mw, cheap);
		placeP1Forward(mw, dear);
		CardData brawler = p2Enters(mw, dealt("Imaginary Brawler", "Fire", "Forward", 3, 7000, "Manikin", "DFF", "When Imaginary Brawler "
				+ "attacks, choose 1 Forward of the highest cost opponent controls. It cannot block this turn."));
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(brawler, false);
		resolveStack(mw);
		assertTrue(mw.p1CannotBlock.contains(dear));
		assertFalse(mw.p1CannotBlock.contains(cheap));
	}

	private static final String DRAGOON_26_099C = "When Dragoon enters the field, choose 1 Job Standard Unit Forward of cost 3 or less in "
			+ "your Break Zone. Add it to your hand. If you control 3 or more Job Dragoon and/or Card Name Dragoon, play it onto the "
			+ "field instead.";

	@Test
	void dragoonPlaysTheChosenForwardOnceThreeDragoonsStand() {
		for (int others : List.of(1, 2)) {
			MainWindow mw = new MainWindow();
			for (int i = 0; i < others; i++) placeBackup(mw, jobCard("Kain" + i, "Lightning", "Backup", 2, "Dragoon"), false);
			buryP2(mw, jobCard("Archer", "Lightning", "Forward", 3, "Standard Unit"), jobCard("Hero", "Lightning", "Forward", 3, "Hero"));
			p2Enters(mw, dealt("Dragoon", "Lightning", "Backup", 4, 0, "Standard Unit", "V", DRAGOON_26_099C));
			assertEquals(others == 2 ? Set.of("Archer") : Set.of(), namesOf(mw.p2ForwardCards));
			assertEquals(others == 2 ? Set.of() : Set.of("Archer"), namesOf(mw.gameState.getP2Hand()));
			assertEquals(Set.of("Hero"), namesOf(mw.gameState.getP2BreakZone()));
		}
	}

	@Test
	void giNattakBreaksTheForwardChosenAsItsAbilityWentOnTheStack() {
		MainWindow mw = new MainWindow();
		CardData caster = makeForward("Caster", "Fire", 3, 7000);
		placeP1Forward(mw, caster);
		placeP1Forward(mw, makeForward("Second", "Fire", 3, 7000));
		p2Enters(mw, dealt("Gi Nattak", "Wind", "Forward", 4, 8000, "Gi", "VII", "When Gi Nattak is dealt damage, choose 1 Forward opponent "
				+ "controls. At the end of your opponent's turn, break it. This effect will trigger only once per turn."));
		abilityOf(mw, caster, true, "Deal 3000 damage to all the Forwards opponent controls.");
		resolveStack(mw);
		assertEquals(2, mw.p1ForwardCards.size());
		mw.fireEndOfTurnEffects(true);
		resolveStack(mw);
		assertEquals(1, mw.p1ForwardCards.size());
	}

	@Test
	void anEffectThatChoosesWholeIsNotAskedForItsFirstPartAlone() {
		CardData any = makeForward("Any", "Fire", 3, 7000);
		assertNull(ActionResolver.preSelectTargets("choose any number of Forwards and Monsters opponent controls. Return them to their "
				+ "owners' hands.", any, 0, mock(GameContext.class)));
		String palom = "Choose up to 3 Forwards opponent controls. Deal 1 of them 6000 damage, 1 of them 4000 damage, and 1 of them 2000 damage.";
		assertNull(ActionResolver.preSelectTargets(palom, any, 0, mock(GameContext.class)));

		MainWindow mw = new MainWindow();
		for (int i = 0; i < 3; i++) placeP1Forward(mw, makeForward("P" + i, "Fire", 3, 9000));
		p2Enters(mw, dealt("Palom", "Fire", "Forward", 4, 7000, null, "IV", "When Palom enters the field, c" + palom.substring(1)));
		assertEquals(List.of(2000, 4000, 6000), mw.p1ForwardDamage.stream().sorted().toList());

		mw = new MainWindow();
		placeP1Forward(mw, makeForward("Big", "Fire", 6, 9000));
		CardData monster = makeMonsterWithText("Beast", "Fire", "");
		mw.gameState.getIdentity().put(monster, true);
		mw.placeCardInMonsterZone(monster);
		p2Enters(mw, dealt("King Tycoon", "Wind", "Backup", 5, 0, "King", "V", "When King Tycoon enters the field, choose any number of "
				+ "Forwards and Monsters opponent controls. Return them to their owners' hands."));
		assertEquals(Set.of("Big", "Beast"), namesOf(mw.gameState.getP1Hand()));
	}

	@Test
	void whatFollowsTheSecondSetSpeaksOfBoth() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Mine", "Ice", 7, 10000));
		placeBackup(mw, makePlainBackup("MyShop", "Ice", 5), false);
		placeP1Forward(mw, makeForward("Theirs", "Fire", 2, 5000));
		placeBackup(mw, makePlainBackup("TheirShop", "Fire", 2), true);
		CardData hades = p2Enters(mw, dealt("Hades", "Ice", "Forward", 5, 7000, null, "VII", "When Hades enters the field, choose 1 Forward and "
				+ "1 Backup opponent controls. Dull the Forward and return the Backup to its owner's hand."));
		assertEquals(List.of(CardState.DULL), mw.p1ForwardStates);
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0));
		assertNull(mw.p1BackupCards[0]);
		assertNotNull(mw.p2BackupCards[0]);
		assertTrue(mw.p2ForwardCards.contains(hades));

		mw = new MainWindow();
		placeP2Forward(mw, makeForward("Standing", "Fire", 1, 1000));
		buryP2(mw, makeForward("One", "Fire", 1, 3000), makeForward("Three", "Fire", 3, 7000), makeForward("Two", "Fire", 2, 5000));
		p2Enters(mw, dealt("Xande", "Fire", "Forward", 8, 9000, "Dark Lord", "III", "When Xande enters the field, choose up to 1 Fire Forward of "
				+ "cost 1 and up to 1 Fire Forward of cost 3 in your Break Zone. Play them onto the field."));
		assertEquals(Set.of("Standing", "Xande", "One", "Three"), namesOf(mw.p2ForwardCards));
		assertEquals(Set.of("Two"), namesOf(mw.gameState.getP2BreakZone()));
	}

	// =========================================================================================
	// A declined "you may search for …" and the sentence after it, card by card. (Board behaviour.)
	// =========================================================================================

	/** A board whose P2 declines the first thing it is asked, the search, and accepts the rest. */
	private static MainWindow p2DeclinesItsSearch(CardData... deck) {
		boolean[] asked = { false };
		MainWindow mw = new MainWindow() {
			@Override boolean decideYesNo(boolean chooserIsP1, String waitPrompt, BooleanSupplier localAsk,
					BooleanSupplier cpuAnswer) {
				boolean first = !asked[0];
				asked[0] = true;
				return !first;
			}
		};
		List<CardData> cards = new ArrayList<>(List.of(deck));
		cards.add(makeForward("Filler", "Fire", 9, 1000));
		mw.gameState.initializeP2MainDeck(cards, new Random(1));
		return mw;
	}

	private static void handP2(MainWindow mw, CardData... cards) {
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
	}

	@Test
	void decliningVaansSearchStillActivatesTheBackups() {
		MainWindow mw = p2DeclinesItsSearch(jobCard("Penelo", "Wind", "Forward", 2, "Sky Pirate"));
		placeBackup(mw, makePlainBackup("Shop", "Wind", 2), false);
		mw.p2BackupStates[0] = CardState.DULL;
		p2Enters(mw, dealt("Vaan", "Wind/Water", "Forward", 6, 8000, "Sky Pirate", "DFF", "When Vaan enters the field, you may search for 1 "
				+ "Job Sky Pirate of cost 2 or less and play it onto the field. Then, activate all the Backups you control."));
		assertEquals(Set.of("Vaan"), namesOf(mw.p2ForwardCards));
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
	}

	@Test
	void decliningTheSearchStillDiscountsTheNextCast() {
		record Card(String name, String text, CardData next, int off) {}
		for (Card c : List.of(
				new Card("Caius", "When Caius enters the field, you may search for 1 Card Name Bahamut and add it to your hand. During this "
						+ "turn, the cost required to cast your next Card Name Bahamut is reduced by 5.",
						jobCard("Bahamut", "Fire", "Forward", 8, null), 5),
				new Card("Volker", "When Volker enters the field, you may search for up to 2 Job Warrior and/or Card Name Warrior and add them "
						+ "to your hand. During this turn, the cost required to cast your next Job Warrior or Card Name Warrior is reduced by 3.",
						jobCard("Naji", "Fire", "Forward", 8, "Warrior"), 3),
				new Card("Fang", "When Fang enters the field, you may search for 1 Job L'Cie and add it to your hand. During this turn, the cost "
						+ "required to cast your next Job L'Cie is reduced by 1.", jobCard("Vanille", "Fire", "Forward", 8, "L'Cie"), 1))) {
			MainWindow mw = p2DeclinesItsSearch(c.next());
			p2Enters(mw, dealt(c.name(), "Fire", "Forward", 5, 9000, null, null, c.text()));
			assertTrue(mw.gameState.getP2Hand().isEmpty(), c.name());
			assertEquals(8 - c.off(), mw.castCostFor(c.next(), false), c.name());
			assertEquals(8, mw.castCostFor(makeForward("Else", "Fire", 8, 9000), false), c.name());
			assertEquals(8, mw.effectiveCastCost(c.next()), c.name() + ": the discount is its controller's");
		}
	}

	@Test
	void decliningTheSearchStillOffersThePlayFromHand() {
		record Card(String name, String type, String text, List<CardData> hand, Set<String> played) {}
		for (Card c : List.of(
				new Card("Glenn", "Forward", "you may search for up to 2 Job SOLDIER and add them to your hand. Then, you may play up to 2 Job "
						+ "SOLDIER Forwards of cost 2 or less from your hand onto the field.",
						List.of(jobCard("Kunsel", "Fire", "Forward", 2, "SOLDIER"), jobCard("Luxiere", "Fire", "Forward", 2, "SOLDIER"),
								jobCard("Angeal", "Fire", "Forward", 5, "SOLDIER")), Set.of("Kunsel", "Luxiere")),
				new Card("Rosa", "Forward", "you may search for 1 Category IV Forward other than Card Name Rosa and add it to your hand. Then, "
						+ "you may play up to 2 Category IV Forwards with a total cost of 4 or less from your hand onto the field.",
						List.of(categoryCard("Edward", "Water", "Forward", 2, "IV"), categoryCard("Porom", "Water", "Forward", 2, "IV"),
								categoryCard("Locke", "Water", "Forward", 1, "VI")), Set.of("Edward", "Porom")),
				new Card("Sylvestre", "Backup", "you may search for 1 Light Forward and add it to your hand. Then, you may play 1 Forward of cost "
						+ "3 or less from your hand onto the field.",
						List.of(makeForward("Small", "Water", 3, 7000), makeForward("Large", "Water", 4, 8000)), Set.of("Small")),
				new Card("Ash", "Forward", "you may search for 1 Job Monk or Card Name Monk and add it to your hand. Then, if you control a "
						+ "Category SOPFFO Character other than Ash, you may play 1 Job Monk or Card Name Monk of cost 3 or less from your hand "
						+ "onto the field.", List.of(jobCard("Yang", "Earth", "Forward", 3, "Monk")), Set.of("Yang")),
				new Card("Golbez", "Forward", "you may search for up to 3 cards of cost 2 and add them to your hand. Then, you may play any number "
						+ "of Job Archfiend from your hand onto the field.",
						List.of(jobCard("Rubicante", "Fire", "Forward", 5, "Archfiend"), jobCard("Barbariccia", "Fire", "Forward", 5, "Archfiend")),
						Set.of("Rubicante", "Barbariccia")),
				new Card("Shinra Soldier", "Forward", "you may search for up to 2 Card Name Shinra Soldier and add them to your hand. Then, you may "
						+ "play any number of Card Name Shinra Soldier from your hand onto the field.",
						List.of(makeShinraSoldier()), Set.of("Shinra Soldier")))) {
			CardData wanted = dealt("Wanted", "Light", "Forward", 2, 5000, "SOLDIER/Monk", "IV", "");
			MainWindow mw = p2DeclinesItsSearch(wanted);
			placeBackup(mw, categoryCard("Jack", "Earth", "Backup", 2, "SOPFFO"), false);
			handP2(mw, c.hand().toArray(new CardData[0]));
			CardData src = MainWindow.buildCardData(new DeckCardDetail(null, c.name(), "Fire", 5, c.type().equals("Backup") ? 0 : 8000,
					c.type(), false, 0, false, "When " + c.name() + " enters the field, " + c.text(), true, null, null, null));
			p2Enters(mw, src);
			List<CardData> arrived = mw.p2ForwardCards.stream().filter(f -> f != src).toList();
			assertEquals(c.played(), namesOf(arrived), c.name());
			assertEquals(c.hand().size() - c.played().size(), mw.gameState.getP2Hand().size(), c.name());
			assertTrue(mw.gameState.getP2MainDeck().contains(wanted), c.name() + ": nothing was searched for");
		}
	}

	// =========================================================================================
	// Choices a single target spec cannot state are made as the effect goes on the Stack (rule
	// 11.8.9): two sets of cards, two pools, a total cost, cards in a Break Zone. (Board behaviour.)
	// The board changes while each waits, so a choice made at resolution, or asked again there, shows.
	// =========================================================================================

	/** P2's card enters the field and its ability waits on the Stack. */
	private static StackEntry p2Triggers(MainWindow mw, String name, String text) {
		placeP2Forward(mw, dealt(name, "Ice", "Forward", 5, 7000, null, null, "When " + name + " enters the field, " + text));
		assertEquals(1, mw.gameState.stackSize(), name);
		return mw.gameState.peekStack();
	}

	/** The names of the cards {@code entry} is choosing, as an opponent asked to respond sees them. */
	private static Set<String> chosenBy(MainWindow mw, StackEntry entry) {
		assertNotNull(entry.preSelectedTargets(), entry.source().name() + " chose nothing on the Stack");
		return entry.preSelectedTargets().stream().map(t -> mw.stackTargetCardOrNull(t).name()).collect(Collectors.toSet());
	}

	private static void buryP1(MainWindow mw, CardData... cards) {
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, true);
			mw.gameState.getP1BreakZone().add(c);
		}
	}

	@Test
	void aChoiceFromTwoPoolsIsMadeOnTheStackAndNotAgain() {
		record Card(String name, String text) {}
		for (Card c : List.of(
				new Card("Zenos", "choose 1 Forward you control or 1 Job Warrior of Light Forward opponent controls. Break it."),
				new Card("Ace", "choose 1 Forward of cost 4 opponent controls or 1 Monster of cost 2 or less opponent controls. Break it."))) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, jobCard("Hero", "Fire", "Forward", 4, "Warrior of Light"));
			StackEntry entry = p2Triggers(mw, c.name(), c.text());
			assertEquals(Set.of("Hero"), chosenBy(mw, entry), c.name());
			placeP1Forward(mw, jobCard("Late", "Fire", "Forward", 4, "Warrior of Light"));
			resolveStack(mw);
			assertEquals(Set.of("Late"), namesOf(mw.p1ForwardCards), c.name());
			assertEquals(Set.of(c.name()), namesOf(mw.p2ForwardCards), c.name());
		}
	}

	@Test
	void aTwoPoolChoiceWhoseTargetLeavesDoesNothing() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, jobCard("Hero", "Fire", "Forward", 4, "Warrior of Light"));
		p2Triggers(mw, "Zenos", "choose 1 Forward you control or 1 Job Warrior of Light Forward opponent controls. Break it.");
		mw.buildGameContext(false).returnP1ForwardToHand(0);
		placeP1Forward(mw, jobCard("Late", "Fire", "Forward", 4, "Warrior of Light"));
		resolveStack(mw);
		assertEquals(Set.of("Late"), namesOf(mw.p1ForwardCards));
		assertEquals(Set.of("Zenos"), namesOf(mw.p2ForwardCards));
	}

	@Test
	void bothSetsOfATwoSetChoiceAreOnTheStack() {
		String hades = "choose 1 Forward and 1 Backup opponent controls. Dull the Forward and return the Backup to its owner's hand.";
		for (boolean forwardLeaves : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Soldier", "Fire", 2, 5000));
			placeBackup(mw, makePlainBackup("Shop", "Fire", 2), true);
			StackEntry entry = p2Triggers(mw, "Hades", hades);
			assertEquals(Set.of("Soldier", "Shop"), chosenBy(mw, entry));
			if (forwardLeaves) mw.buildGameContext(false).returnP1ForwardToHand(0);
			placeP1Forward(mw, makeForward("Late", "Fire", 9, 9000));
			resolveStack(mw);
			assertEquals(forwardLeaves ? List.of(CardState.ACTIVE) : List.of(CardState.DULL, CardState.ACTIVE), mw.p1ForwardStates,
					"the Forward that was not chosen is left alone");
			assertNull(mw.p1BackupCards[0], "the Backup answers for itself");
		}
	}

	@Test
	void aTwoSetChoiceWithBothTargetsGoneIsCancelled() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Soldier", "Fire", 2, 5000));
		placeBackup(mw, makePlainBackup("Shop", "Fire", 2), true);
		StackEntry entry = p2Triggers(mw, "Hades",
				"choose 1 Forward and 1 Backup opponent controls. Dull the Forward and return the Backup to its owner's hand.");
		assertFalse(mw.hasNoTargetLeft(entry));
		mw.buildGameContext(false).returnP1ForwardToHand(0);
		assertFalse(mw.hasNoTargetLeft(entry));
		mw.buildGameContext(false).returnP1BackupToHand(0);
		assertTrue(mw.hasNoTargetLeft(entry));
	}

	@Test
	void eachSetIsHeldToItsOwnState() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Awake", "Fire", 2, 5000));
		placeP1Forward(mw, makeForward("Asleep", "Fire", 2, 5000));
		mw.p1ForwardStates.set(1, CardState.DULL);
		StackEntry entry = p2Triggers(mw, "Shiva", "choose 1 active Forward and 1 dull Forward. Dull the former and Freeze the latter.");
		// Shiva's own body is active too, so which active Forward goes with the dull one is the CPU's choice.
		assertEquals(2, entry.preSelectedTargets().size());
		assertTrue(chosenBy(mw, entry).contains("Asleep"));
		mw.p1ForwardStates.set(1, CardState.ACTIVE);
		assertEquals(1, mw.liveTargets(entry, false).size(), "the dull one is no longer dull");
		assertFalse(mw.liveTargets(entry, false).contains(fwd(true, 1)));
	}

	@Test
	void aRedirectTakesThePlaceOfTheOneTargetLeft() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Soldier", "Fire", 2, 5000));
		placeBackup(mw, makePlainBackup("Shop", "Fire", 2), true);
		placeBackup(mw, makePlainBackup("Inn", "Fire", 2), true);
		StackEntry entry = p2Triggers(mw, "Hades",
				"choose 1 Forward and 1 Backup opponent controls. Dull the Forward and return the Backup to its owner's hand.");
		int chosen = entry.preSelectedTargets().get(1).idx();
		mw.buildGameContext(false).returnP1ForwardToHand(0);
		mw.redirectStackEntryTargets(entry, List.of(new ForwardTarget(true, 1 - chosen, ForwardTarget.CardZone.BACKUP)));
		resolveStack(mw);
		assertNotNull(mw.p1BackupCards[chosen]);
		assertNull(mw.p1BackupCards[1 - chosen]);
	}

	@Test
	void kefkasBackupEntersEvenAfterTheForwardHasGone() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Soldier", "Fire", 4, 5000));
		buryP2(mw, makePlainBackup("Tower", "Ice", 3));
		StackEntry entry = p2Triggers(mw, "Kefka", "choose 1 Forward opponent controls and up to 1 Backup with a cost equal to or less than "
				+ "that Forward in your Break Zone. Break the former and play the latter onto the field.");
		assertEquals(Set.of("Soldier", "Tower"), chosenBy(mw, entry));
		mw.buildGameContext(false).returnP1ForwardToHand(0);
		resolveStack(mw);
		assertEquals("Tower", mw.p2BackupCards[0].name());
	}

	@Test
	void breakZoneChoicesAreOnTheStack() {
		record Card(String name, String text, Set<String> chosen) {}
		for (Card c : List.of(
				new Card("Quistis", "choose 1 Character in your opponent's Break Zone. Remove it from the game. During this game, you can cast it "
						+ "as though you owned it at any time you could normally cast it.", Set.of("Theirs")),
				new Card("Shantotto", "choose 2 Summons from your and/or your opponent's Break Zone. Remove them from the game. During this game, "
						+ "you can cast them as though you owned them and at any time you could normally cast them.", Set.of("Ifrit", "Ramuh")),
				new Card("Krile", "choose 4 Summons in your Break Zone. Add 1 of them to your hand, and remove the rest from the game.",
						Set.of("Ifrit")),
				new Card("Xande", "choose up to 1 Fire Forward of cost 1 and up to 1 Fire Forward of cost 3 in your Break Zone. Play them onto "
						+ "the field.", Set.of("One", "Three")))) {
			MainWindow mw = new MainWindow();
			buryP2(mw, makeSummon("Ifrit", "Fire", 3, "Draw 1 card."), makeForward("One", "Fire", 1, 3000), makeForward("Three", "Fire", 3, 7000));
			buryP1(mw, makeForward("Theirs", "Fire", 3, 7000), makeSummon("Ramuh", "Wind", 3, "Draw 1 card."));
			StackEntry entry = p2Triggers(mw, c.name(), c.text());
			assertEquals(c.chosen(), chosenBy(mw, entry), c.name());
			assertEquals(3, mw.gameState.getP2BreakZone().size(), c.name() + ": chosen, and nothing done yet");
			assertEquals(2, mw.gameState.getP1BreakZone().size(), c.name() + ": chosen, and nothing done yet");
			resolveStack(mw);
			Set<String> left = new HashSet<>(namesOf(mw.gameState.getP2BreakZone()));
			left.addAll(namesOf(mw.gameState.getP1BreakZone()));
			assertTrue(Collections.disjoint(left, c.chosen()), c.name() + " leaves " + left);
			assertEquals(5 - c.chosen().size(), left.size(), c.name());
		}
	}

	@Test
	void aPairFromTheBreakZoneThatLosesOneStillPlaysTheOther() {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 5; i++) placeBackup(mw, makePlainBackup("Shop" + i, "Fire", 2), false);
		CardData cheap = makeForward("Cheap", "Fire", 3, 7000), dear = makeForward("Dear", "Fire", 5, 9000);
		buryP2(mw, cheap, dear);
		StackEntry entry = p2Triggers(mw, "Brynhildr", "choose 1 Fire Forward of cost 3 or less in your Break Zone and 1 Fire Forward of cost "
				+ "5 or less in your Break Zone. If you control 5 or more Fire Backups, play them onto the field. They gain Haste until the end "
				+ "of the turn. Then, put 1 Backup you control into the Break Zone.");
		assertEquals(Set.of("Cheap", "Dear"), chosenBy(mw, entry));
		mw.gameState.getP2BreakZone().remove(cheap);
		resolveStack(mw);
		assertEquals(Set.of("Brynhildr", "Dear"), namesOf(mw.p2ForwardCards));
	}

	@Test
	void aBreakZoneCardRemovedInResponseIsNotReplaced() {
		MainWindow mw = new MainWindow();
		buryP1(mw, makeForward("Theirs", "Fire", 3, 7000));
		p2Triggers(mw, "Quistis", "choose 1 Character in your opponent's Break Zone. Remove it from the game. During this game, you can cast it "
				+ "as though you owned it at any time you could normally cast it.");
		mw.gameState.getP1BreakZone().clear();
		buryP1(mw, makeForward("Late", "Fire", 3, 7000));
		resolveStack(mw);
		assertEquals(Set.of("Late"), namesOf(mw.gameState.getP1BreakZone()));
	}

	@Test
	void aSummonChoosingByTotalCostChoosesAsItIsCast() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Four", "Fire", 4, 5000));
		placeP1Forward(mw, makeForward("Three", "Fire", 3, 5000));
		CardData exodus = makeSummon("Exodus", "Earth", 7, "Choose as many Forwards as you want with a total cost of 7 or less. Break them.");
		mw.gameState.getIdentity().put(exodus, false);
		castSummon(mw, exodus);
		assertEquals(Set.of("Four", "Three"), chosenBy(mw, mw.gameState.peekStack()));
		placeP1Forward(mw, makeForward("Late", "Fire", 7, 5000));
		resolveStack(mw);
		assertEquals(Set.of("Late"), namesOf(mw.p1ForwardCards));
	}

	@Test
	void ultimeciasChoiceIsADelayedAbilityOnTheStack() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Soldier", "Fire", 2, 5000));
		buryP2(mw, makeForward("Dear", "Fire", 6, 9000));
		p2Triggers(mw, "Ultimecia", ULTIMECIA_RFG_THEN_CHOOSE);
		mw.resolveTopOfStack();
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
		StackEntry payoff = mw.gameState.peekStack();
		assertNotNull(payoff, "the choice waits on the Stack");
		assertEquals(Set.of("Soldier"), chosenBy(mw, payoff));
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0));
		resolveStack(mw);
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
	}

	@Test
	void theCpuTakesTheMenuOptionThatHasATarget() {
		String hand = "\"Choose 1 Category FFCC Forward other than Card Name Norschtalen in your Break Zone. Add it to your hand.\"";
		String play = "\"Choose 1 Card Name Waltrill Forward in your Break Zone. Play it onto the field.\"";
		for (boolean waltrill : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			buryP2(mw, waltrill ? jobCard("Waltrill", "Ice", "Forward", 3, null) : categoryCard("Yuri", "Ice", "Forward", 3, "FFCC"));
			p2Enters(mw, dealt("Norschtalen", "Ice", "Forward", 5, 7000, null, "FFCC",
					"When Norschtalen enters the field, select 1 of the 2 following actions.[[br]]" + hand + "[[br]]" + play));
			assertEquals(waltrill ? Set.of("Norschtalen", "Waltrill") : Set.of("Norschtalen"), namesOf(mw.p2ForwardCards));
			assertEquals(waltrill ? Set.of() : Set.of("Yuri"), namesOf(mw.gameState.getP2Hand()));
		}
	}

	// =========================================================================================
	// Choices that are no card on the field or in a Break Zone — another entry on the Stack, a card in
	// a Damage Zone, a card removed from the game — are made as the effect goes on the Stack too.
	// (Board behaviour.)
	// =========================================================================================


	@Test
	void aCancelChoosesItsEntryAsItGoesOnTheStack() {
		// 5-068L, 16-029R, and 25-104L — whose payment is P1's to decide, so only its choice is looked at.
		for (String text : List.of("choose 1 Summon or auto-ability. Cancel its effect.",
				"choose any number of auto-abilities. Cancel their effects.",
				"choose 1 Summon or auto-ability. If your opponent doesn't pay 《1》, cancel its effect.")) {
			MainWindow mw = new MainWindow();
			p1SummonWaits(mw, "First", "Draw 1 card.", null);
			mw.gameState.popStack();
			CardData owner = makeForward("Owner", "Fire", 2, 5000);
			mw.gameState.getIdentity().put(owner, true);
			StackEntry first = new StackEntry(owner, null, AutoAbility.whenYouDoSo("Draw 1 card."), true, 0, false, null, false, false, 0, 0);
			mw.gameState.pushStack(first);
			StackEntry cancel = p2Answers(mw, "Judge", text);
			List<StackPick> picks = picksOf(mw, cancel);
			assertEquals(1, picks.size(), text);
			assertSame(first, picks.get(0).entry(), text);
			assertFalse(mw.cancelledStackEntries.contains(first), text + ": chosen, and nothing done yet");
			assertFalse(mw.hasNoTargetLeft(cancel), text);
			if (text.contains("pay")) continue;
			resolveStack(mw);
			assertTrue(mw.gameState.getP1Hand().isEmpty(), text + ": First was cancelled");
		}
	}

	@Test
	void aCancelKeepsToTheEntryItChoseWhenSeveralWait() {
		MainWindow mw = new MainWindow();
		StackEntry first = p1SummonWaits(mw, "First", "Draw 1 card.", null);
		StackEntry cancel = p2Answers(mw, "Judge", "choose 1 Summon or auto-ability. Cancel its effect.");
		CardData second = makeSummon("Second", "Fire", 2, "Draw 2 cards."), third = makeSummon("Third", "Fire", 2, "Draw 4 cards.");
		mw.gameState.getIdentity().put(second, true);
		mw.gameState.getIdentity().put(third, true);
		mw.gameState.insertStack(0, new StackEntry(second, null, true));
		mw.gameState.insertStack(2, new StackEntry(third, null, true));
		assertSame(first, picksOf(mw, cancel).get(0).entry());
		resolveStack(mw);
		assertEquals(6, mw.gameState.getP1Hand().size(), "only First's 1 card is not drawn");
	}

	@Test
	void aRedirectedEntryIsStillTheOneChosen() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Mine", "Ice", 3, 7000));
		placeP2Forward(mw, makeForward("Other", "Ice", 3, 7000));
		StackEntry bolt = p1SummonWaits(mw, "Bolt", "Choose 1 Forward. Deal it 1000 damage.", List.of(fwd(false, 0)));
		StackEntry cancel = p2Answers(mw, "Judge", "choose 1 Summon choosing a Forward you control. Cancel its effect.");
		assertSame(bolt, picksOf(mw, cancel).get(0).entry());
		mw.redirectStackEntryTargets(bolt, List.of(fwd(false, 1)));
		assertSame(mw.gameState.getStack().get(0), picksOf(mw, cancel).get(0).entry());
		resolveStack(mw);
		assertEquals(0, mw.p2ForwardDamage.get(1), "Bolt was cancelled where it now stood");
	}

	@Test
	void aChosenEntryThatNoLongerQualifiesTakesTheRestOfTheEffectWithIt() {
		MainWindow mw = new MainWindow();
		mw.gameState.initializeP2MainDeck(new ArrayList<>(List.of(makeForward("Top", "Fire", 1, 1000))), new Random(1));
		placeBackup(mw, makePlainBackup("Shop", "Ice", 2), false);
		placeBackup(mw, makePlainBackup("Inn", "Fire", 2), true);
		StackEntry quake = p1SummonWaits(mw, "Quake", "Choose 1 Backup. Break it.",
				List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP)));
		StackEntry cancel = p2Answers(mw, "Mist", "choose 1 Summon or ability choosing a Backup you control. Cancel its effect. Draw 1 card.");
		assertSame(quake, picksOf(mw, cancel).get(0).entry());
		mw.redirectStackEntryTargets(quake, List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP)));
		assertTrue(mw.hasNoTargetLeft(cancel));
		resolveStack(mw);
		assertNull(mw.p1BackupCards[0], "Quake was not cancelled");
		assertTrue(mw.gameState.getP2Hand().isEmpty(), "no card is drawn (rule 11.11.2)");
	}

	@Test
	void aDamageZoneCardIsChosenOnTheStack() {
		String swap = "choose 1 card in your Damage Zone. Add it to your hand. Put 1 card from your hand into the Damage Zone "
				+ "(its EX Burst effect will not trigger).";
		for (boolean leaves : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData cheap = makeForward("Cheap", "Fire", 1, 1000), dear = makeForward("Dear", "Fire", 7, 9000);
			for (CardData c : List.of(dear, cheap)) {
				mw.gameState.getIdentity().put(c, false);
				mw.gameState.getP2DamageZone().add(c);
			}
			handP2(mw, makeForward("Held", "Fire", 1, 1000));
			StackEntry entry = p2Answers(mw, "Sage", swap);
			CardData chosen = picksOf(mw, entry).get(0).card().card();
			assertEquals(2, mw.gameState.getP2DamageZone().size(), "chosen, and nothing done yet");
			if (leaves) {
				mw.gameState.getP2DamageZone().removeIf(c -> c == chosen);
				mw.gameState.newIncarnation(chosen);
			} else {
				CardData later = makeForward("Later", "Fire", 0, 1000);
				mw.gameState.getIdentity().put(later, false);
				mw.gameState.getP2DamageZone().add(0, later);
			}
			resolveStack(mw);
			assertEquals(!leaves, !mw.gameState.getP2DamageZone().contains(chosen) && mw.gameState.getP2DamageZone().size() == 3);
			if (leaves) assertEquals(Set.of("Held"), namesOf(mw.gameState.getP2Hand()), "nothing else is taken instead");
		}
	}

	@Test
	void anExBurstInTheDamageZoneIsChosenOnTheStack() {
		MainWindow mw = new MainWindow();
		CardData burst = MainWindow.buildCardData(new DeckCardDetail(null, "Burst", "Fire", 2, 0, "Summon", false, 0, true,
				"[[ex]]EX BURST[[/]] Draw 1 card.", true, null, null, null));
		mw.gameState.getIdentity().put(burst, false);
		mw.gameState.getP2DamageZone().add(burst);
		mw.gameState.getP2MainDeck().add(makeForward("Top", "Fire", 1, 1000));   // the CPU draws from no empty deck
		StackEntry entry = p2Answers(mw, "Sage", "choose 1 card with EX Burst in your Damage Zone. You may trigger its EX Burst effect. "
				+ "(This effect is put on the stack.)");
		assertSame(burst, picksOf(mw, entry).get(0).card().card());
		assertEquals(1, mw.gameState.stackSize());
		mw.resolveTopOfStack();
		assertSame(burst, mw.gameState.peekStack().source());
	}

	@Test
	void aWarpingCardIsChosenOnTheStack() {
		for (String text : List.of("choose 1 card removed from the game. Remove 1 Warp Counter from it.",
				"choose 1 card removed from the game with a Warp Counter on it. You may remove 1 Warp Counter from it.")) {
			MainWindow mw = new MainWindow();
			CardData one = makeForward("One", "Fire", 3, 7000), two = makeForward("Two", "Fire", 3, 7000);
			for (CardData c : List.of(one, two)) mw.gameState.getIdentity().put(c, false);
			mw.gameState.addToP2WarpZone(one, 3);
			StackEntry entry = p2Answers(mw, "Seer", text);
			assertSame(one, picksOf(mw, entry).get(0).card().card(), text);
			mw.gameState.addToP2WarpZone(two, 3);
			if (text.contains("may")) continue;   // the CPU declines what it may do
			resolveStack(mw);
			Map<String, Integer> left = new LinkedHashMap<>();
			mw.gameState.getP2WarpZone().forEach(w -> left.put(w.card.name(), w.counters));
			assertEquals(Map.of("One", 2, "Two", 3), left, text);
		}
	}

	@Test
	void aCardRemovedByNecronIsChosenOnTheStack() {
		MainWindow mw = new MainWindow();
		CardData necron = dealt("Necron", "Dark", "Forward", 5, 9000, null, "IX", "When Necron attacks, choose 1 card removed by Necron's "
				+ "ability. Put it into the Break Zone.");
		CardData held = makeForward("Held", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(held, true);
		mw.gameState.addToPermanentRfp(held);
		placeP2Forward(mw, necron);
		mw.tempExiledCards.put(held, necron);
		ActionResolver.StackChoices made = ActionResolver.chooseForStack(necron.autoAbilities().get(0).effectText(), necron, 0,
				mw.buildGameContext(false));
		assertSame(held, made.selections().get(0).picks().get(0).card().card());
		assertTrue(mw.tempExiledCards.containsKey(held), "chosen, and nothing done yet");
	}

	// =========================================================================================
	// Choices past an effect's opening words: a menu's second option, a delayed ability, a condition
	// =========================================================================================

	/** 27-125S's menu. */
	private static final String STRIKE_AND_FETCH = "select up to 2 of the 2 following actions. \"Choose 1 Forward. Deal it "
			+ "3000 damage.\" \"Choose 1 Character in your Break Zone. Add it to your hand.\"";

	@Test
	void everyDeclaredOptionChoosesAsTheMenuGoesOnTheStack() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Victim", "Fire", 2, 3000));
		buryP2(mw, makeForward("Fetched", "Fire", 2, 3000));
		StackEntry entry = p2Triggers(mw, "Cloud", STRIKE_AND_FETCH);
		assertEquals(Set.of("Victim", "Fetched"), chosenBy(mw, entry));
		// Better picks that arrive in response are not chosen instead.
		placeP1Forward(mw, makeForward("Late", "Fire", 9, 3000));
		buryP2(mw, makeForward("LateToo", "Fire", 9, 9000));
		resolveStack(mw);
		assertEquals(Set.of("Late"), namesOf(mw.p1ForwardCards));
		assertEquals(Set.of("Fetched"), namesOf(mw.gameState.getP2Hand()));
	}

	@Test
	void anOptionWhoseTargetIsGoneLeavesTheOtherToResolve() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Victim", "Fire", 2, 3000));
		buryP2(mw, makeForward("Fetched", "Fire", 2, 3000));
		p2Triggers(mw, "Cloud", STRIKE_AND_FETCH);
		mw.gameState.getP2BreakZone().clear();
		buryP2(mw, makeForward("LateToo", "Fire", 9, 9000));
		assertFalse(mw.hasNoTargetLeft(mw.gameState.peekStack()));
		resolveStack(mw);
		assertTrue(mw.p1ForwardCards.isEmpty());
		assertTrue(mw.gameState.getP2Hand().isEmpty(), "the card it chose is gone, and it does not choose another");
	}

	@Test
	void aMenuIsCancelledOnceEveryOptionHasLostItsTarget() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Victim", "Fire", 2, 3000));
		buryP2(mw, makeForward("Fetched", "Fire", 2, 3000));
		StackEntry entry = p2Triggers(mw, "Cloud", STRIKE_AND_FETCH);
		mw.gameState.getP2BreakZone().clear();
		assertFalse(mw.hasNoTargetLeft(entry));
		mw.returnP1ForwardToHand(0);
		assertTrue(mw.hasNoTargetLeft(entry), "rule 11.11.2");
	}

	@Test
	void aCpuDoesNotBreakOneForwardWithTwoOptions() {
		// 28-087H's options on a menu without its surcharge.
		for (int run = 0; run < 8; run++) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("One", "Fire", 3, 7000));
			placeP1Forward(mw, makeForward("Two", "Fire", 2, 5000));
			CardData summon = makeSummon("Bahamut SIN", "Fire", 5, "Select up to 2 of the 2 following actions. "
					+ "\"Choose 1 active Forward. Break it.\" \"Choose 1 Forward of cost 3 or less. Break it.\"");
			mw.gameState.getIdentity().put(summon, false);
			castSummon(mw, summon);
			assertEquals(Set.of("One", "Two"), chosenBy(mw, mw.gameState.peekStack()));
			resolveStack(mw);
			assertTrue(mw.p1ForwardCards.isEmpty());
		}
	}

	/** Resolves the top entry, which must leave a delayed ability of its own waiting; returns that. */
	private static StackEntry delayedAbilityOf(MainWindow mw, StackEntry parent) {
		assertNull(parent.preSelectedTargets(), "it chooses nothing until its event has happened");
		mw.resolveTopOfStack();
		assertEquals(1, mw.gameState.stackSize(), parent.source().name());
		return mw.gameState.peekStack();
	}

	@Test
	void frimeldaChoosesOnceAForwardIsDiscarded() {
		// 20-112C
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Victim", "Fire", 2, 3000));
		mw.gameState.getP2MainDeck().clear();
		stackP2Deck(mw, makeForward("Drawn", "Water", 2, 3000), makeForward("Under", "Water", 2, 3000));
		StackEntry payoff = delayedAbilityOf(mw, p2Triggers(mw, "Frimelda", "draw 1 card, then discard 1 card. When you discard a "
				+ "Forward by this effect, choose 1 Forward. Until the end of the turn, it loses 3000 power and Frimelda gains "
				+ "+3000 power."));
		assertEquals(Set.of("Victim"), chosenBy(mw, payoff));
		resolveStack(mw);
		assertTrue(mw.p1ForwardCards.isEmpty());
	}

	@Test
	void shantottoChoosesForTheTierSheRevealed() {
		// 10-072L
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Victim", "Fire", 2, 3000));
		buryP2(mw, makeSummon("Buried", "Fire", 2, "Draw 1 card."));
		stackP2Deck(mw, makeForward("Dear", "Earth", 7, 9000));
		StackEntry payoff = delayedAbilityOf(mw, p2Triggers(mw, "Shantotto", "reveal the top card of your deck. When the revealed "
				+ "card's cost is 2 or less, choose 1 Summon in your Break Zone. Add it to your hand. When the revealed card's cost "
				+ "is 4 or 5, choose 1 Character in your Break Zone. Add it to your hand. When the revealed card's cost is 6 or more, "
				+ "choose 1 Forward opponent controls. Break it."));
		assertEquals(Set.of("Victim"), chosenBy(mw, payoff));
		resolveStack(mw);
		assertTrue(mw.p1ForwardCards.isEmpty());
		assertTrue(mw.gameState.getP2Hand().isEmpty(), "the Summon's tier was not the one revealed");
	}

	@Test
	void levnatoChoosesOnceTwoSummonsAreRevealed() {
		// 13-033R
		String text = "reveal any number of Summons from your hand. When you reveal no Summons, put Levnato into the Break Zone. "
				+ "When you reveal 2 or more Summons, choose 1 dull Forward. Break it.";
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Victim", "Fire", 2, 3000));
		mw.p1ForwardStates.set(0, CardState.DULL);
		handP2(mw, makeSummon("A", "Ice", 2, "Draw 1 card."), makeSummon("B", "Ice", 2, "Draw 1 card."));
		StackEntry payoff = delayedAbilityOf(mw, p2Triggers(mw, "Levnato", text));
		assertEquals(Set.of("Victim"), chosenBy(mw, payoff));
		resolveStack(mw);
		assertTrue(mw.p1ForwardCards.isEmpty());

		MainWindow none = new MainWindow();
		placeP1Forward(none, makeForward("Victim", "Fire", 2, 3000));
		none.p1ForwardStates.set(0, CardState.DULL);
		p2Triggers(none, "Levnato", text);
		resolveStack(none);
		assertEquals(Set.of("Victim"), namesOf(none.p1ForwardCards));
		assertTrue(none.p2ForwardCards.isEmpty(), "with no Summon to reveal he goes himself");
	}

	/** Kefka 7-029H entering on P2's side, paid for with {@code elements} different Elements. */
	private static MainWindow kefkaEnters(int elements) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Victim", "Fire", 2, 3000));
		placeBackup(mw, makePlainBackup("Shop", "Fire", 2), true);
		CardData kefka = dealt("Kefka", "Ice", "Forward", 5, 8000, null, null, "When Kefka enters the field, if the cost to play "
				+ "Kefka was paid with CP of exactly 3 different Elements, choose up to 1 Forward, up to 1 Backup and up to 1 "
				+ "Monster. Dull them and Freeze them.");
		Set<String> paid = Set.copyOf(List.of("Ice", "Fire", "Wind", "Earth").subList(0, elements));
		new CastPaymentRecord(kefka, elements, paid, paid, 0, 0, List.of(), false, List.of()).restore(mw);
		mw.lastCardWasCast = true;
		placeP2Forward(mw, kefka);
		return mw;
	}

	@Test
	void kefkasConditionIsReadAsHeTriggersAndHisChoiceMadeThen() {
		assertEquals(0, kefkaEnters(2).gameState.stackSize(), "rule 11.8.13: he does not trigger");

		MainWindow mw = kefkaEnters(3);
		assertEquals(Set.of("Victim", "Shop"), chosenBy(mw, mw.gameState.peekStack()));
		// A cast in response replaces the payment on record.
		CastPaymentRecord.unpaid(makeForward("Response", "Fire", 1, 1000)).restore(mw);
		resolveStack(mw);
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertEquals(CardState.DULL, mw.p1BackupStates[0]);
	}

	@Test
	void fusoyasActionsAndTheirTargetsAreSettledAsHeGoesOnTheStack() {
		FusoyaBoard b = fusoyaBoard(true, "Water", "Fire", "Ice", "Wind", "Earth");
		b.mw().autoAbilityTriggers.triggerAutoAbilitiesForEntersField(b.fusoya(), false);
		assertEquals(1, b.mw().gameState.stackSize());
		assertEquals(Set.of("Leviathan", "Cecil", "Kain"), chosenBy(b.mw(), b.mw().gameState.peekStack()));
		CastPaymentRecord.unpaid(makeForward("Response", "Fire", 1, 1000)).restore(b.mw());
		resolveStack(b.mw());
		assertEquals(2, b.mw().gameState.getP2Hand().size());
		assertTrue(b.mw().p1ForwardCards.isEmpty());
	}

	@Test
	void aCpuFusoyaStopsAtTheLastActionWithATarget() {
		FusoyaBoard b = fusoyaBoard(true, "Water", "Fire", "Ice");
		b.mw().gameState.getP2BreakZone().clear();
		b.enter();
		assertEquals(1, b.mw().gameState.getP2Hand().size(), "the draw is not lost to a Summon that is not there");
	}

	// =========================================================================================
	// "When N or more … by this effect" and "When it enters the field" payoffs: delayed auto
	// abilities (rule 11.8.17), each on the Stack by itself
	// =========================================================================================

	/** Resolves the top entry and returns the payoff it must leave waiting, which reads {@code text}. */
	private static StackEntry payoffLeftBy(MainWindow mw, String text) {
		mw.resolveTopOfStack();
		assertEquals(1, mw.gameState.stackSize(), "the payoff waits on the Stack: " + text);
		assertEquals(text, mw.gameState.peekStack().effectText());
		return mw.gameState.peekStack();
	}

	@Test
	void titansDamageWaitsOnTheStack() {
		// 14-062L
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 8; i++) {
			CardData deck = makeForward("Deck" + i, "Fire", 1, 1000);
			mw.gameState.getIdentity().put(deck, true);
			mw.gameState.getP1MainDeck().add(deck);
		}
		for (int i = 0; i < 5; i++) placeP1Forward(mw, makeForward("Victim" + i, "Fire", 2, 3000));
		placeP2Forward(mw, dealt("Titan, Lord of Crags", "Earth", "Forward", 7, 9000, null, null,
				"When Titan, Lord of Crags enters the field, " + TITAN_ETF));
		payoffLeftBy(mw, "Titan, Lord of Crags deals your opponent 1 point of damage.");
		assertTrue(mw.p1ForwardCards.isEmpty(), "the sweep is done");
		assertEquals(0, mw.gameState.getP1DamageZone().size());
		resolveStack(mw);
		assertEquals(1, mw.gameState.getP1DamageZone().size());
	}

	@Test
	void refiasDrawWaitsOnTheStack() {
		// 19-102L
		MainWindow mw = new MainWindow();
		stackP2Deck(mw, makeForward("Drawn", "Water", 2, 3000), makeForward("Under", "Water", 2, 3000));
		for (int i = 0; i < 4; i++) {
			placeP2Forward(mw, jobCard("Ally" + i, "Water", "Forward", 2, "Warrior of Light"));
			mw.p2ForwardStates.set(i, CardState.DULL);
		}
		p2Triggers(mw, "Refia", "activate all the Job Warrior of Light you control. When 4 or more dull Characters are "
				+ "activated by this effect, draw 1 card.");
		payoffLeftBy(mw, "draw 1 card.");
		assertTrue(mw.gameState.getP2Hand().isEmpty());
		resolveStack(mw);
		assertEquals(Set.of("Drawn"), namesOf(mw.gameState.getP2Hand()));
	}

	@Test
	void shadowLordHandsHisDamageToTheStack() {
		// 17-079L. The naming is stubbed, so the handover is looked at rather than the board.
		MainWindow mw = new MainWindow();
		CardData lord = makeForward("Shadow Lord", "Earth", 7, 9000);
		placeP1Forward(mw, lord);
		for (int i = 0; i < 3; i++) placeP2Forward(mw, makeJobCard("Unit" + i, "Fire", "Forward", "Standard Unit"));
		GameContext ctx = namingContext(mw, "Warrior");
		ActionResolver.parse(SHADOW_LORD_ETB, lord).accept(ctx);
		verify(ctx).triggerWhenYouDoSo(eq(lord), eq("Shadow Lord deals you 1 point of damage."), eq(0), any());
	}

	@Test
	void samuraisDamageWaitsOnTheStackForAForwardThatArrived() {
		// 16-009C
		String text = CardData.parseActionAbilities(SAMURAI_16_009C).get(0).effectText();
		for (String job : List.of("Samurai", "Warrior")) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Victim", "Fire", 2, 2000));
			buryP2(mw, jobCard("Hero", "Fire", "Forward", 3, job));
			CardData samurai = makePlainBackup("Samurai", "Fire", 4);
			mw.gameState.getIdentity().put(samurai, false);
			ActionResolver.parse(text, samurai).accept(mw.buildGameContext(false));
			assertEquals(Set.of("Hero"), namesOf(mw.p2ForwardCards));
			assertEquals(job.equals("Samurai") ? 1 : 0, mw.gameState.stackSize(), job);
			assertEquals(1, mw.p1ForwardCards.size(), "no damage yet");
			resolveStack(mw);
			assertEquals(job.equals("Samurai") ? 0 : 1, mw.p1ForwardCards.size(), job);
		}
	}

	@Test
	void ardynsDamageWaitsOnTheStackAndNeedsHimToArrive() {
		// 26-122H
		MainWindow mw = new MainWindow();
		stackP2Deck(mw, makeForward("A", "Fire", 1, 1000), makeForward("B", "Fire", 1, 1000), makeForward("C", "Fire", 1, 1000));
		CardData ardyn = makeForwardWithText("Ardyn", "Dark", 4, 8000, ARDYN_26_122H);
		buryP2(mw, ardyn);
		Consumer<GameContext> effect = ActionResolver.parse(ardynBreakZoneAbility().effectText(), ardyn);
		effect.accept(mw.buildGameContext(false));
		assertEquals(List.of(ardyn), mw.p2ForwardCards);
		assertEquals(1, mw.gameState.stackSize());
		assertEquals(0, mw.gameState.getP2DamageZone().size());
		resolveStack(mw);
		assertEquals(1, mw.gameState.getP2DamageZone().size());

		// No longer in the Break Zone, he does not enter and nothing triggers.
		effect.accept(mw.buildGameContext(false));
		assertEquals(0, mw.gameState.stackSize());
	}

	// =========================================================================================
	// Opus 20 sweep. (Board behaviour.) Costs that name what may pay them: counters removed from other
	// Characters (20-028R Cissnei, 15-020R Rinok, 15-079R Ba'Gamnan), CP limited to Backups or Elements
	// (20-077L Tifa, 10-129L Hein), and a Break Zone card that is part of its own price (20-069H Chaos,
	// 20-076C Sonon, 18-126L Lightning). "If [name] was cast" (20-044L Edge). A granted "put into the
	// Break Zone" ability, and one an effect took away (20-104R Ramza). Another card leaving the field
	// (20-065H Antlion (IV), 25-097H Doctor Cid, 19-136S Noel), and what a Monster acting as a Forward
	// is dealt. Draws counted by the Break Zone (20-120C Fisher), Job with Category (20-090H G'raha Tia),
	// an effect waiting on the opponent's end of turn (20-057L The Goddess), and the Element the CPU
	// names (20-007L The Demon).
	// =========================================================================================


	private static boolean p2CanUseFromBreakZone(MainWindow mw, CardData src) {
		return mw.autoAbilityTriggers.canActivateBzAbility(src.actionAbilities().get(0), src, false);
	}

	@Test
	void cissneiRemovesACounterFromACharacterHerControllerHas() {
		MainWindow mw = p2MainPhase();
		CardData foe = makeForward("Foe", "Fire", 6, 9000);
		placeP1Forward(mw, foe);
		CardData cissnei = dealt("Cissnei", "Ice", "Backup", 2, 0, "Turks", "VII", "《Dull》, remove 1 Shuriken Counter from a "
				+ "Character you control: Choose 1 Character. Dull it and Freeze it.");
		placeBackup(mw, cissnei, false);
		CardData holder = makeForward("Holder", "Ice", 1, 1000);
		placeP2Forward(mw, holder);
		assertFalse(p2CanUse(mw, cissnei, 0), "no counter anywhere");
		mw.gameState.placeCounters(foe, "Shuriken", 1);
		assertFalse(p2CanUse(mw, cissnei, 0), "only the opponent's Character has one");
		mw.gameState.placeCounters(holder, "Shuriken", 1);
		assertTrue(p2CanUse(mw, cissnei, 0));
		assertTrue(p2Uses(mw, cissnei, 0));
		assertEquals(0, mw.gameState.getCounters(holder, "Shuriken"));
		assertEquals(1, mw.gameState.getCounters(foe, "Shuriken"));
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
	}

	@Test
	void rinokMayRemoveACounterFromAnyCharacter() {
		MainWindow mw = p2MainPhase();
		CardData foe = makeForward("Foe", "Fire", 6, 9000);
		placeP1Forward(mw, foe);
		CardData rinok = dealt("Rinok", "Fire", "Forward", 3, 7000, "Hunter", "XII",
				"《Dull》, remove 1 Bounty Counter from a Character: Choose 1 Forward opponent controls. Deal it 5000 damage.");
		placeP2Forward(mw, rinok);
		assertFalse(p2CanUse(mw, rinok, 0));
		mw.gameState.placeCounters(foe, "Bounty", 1);
		assertTrue(p2CanUse(mw, rinok, 0));
		assertTrue(p2Uses(mw, rinok, 0));
		assertEquals(0, mw.gameState.getCounters(foe, "Bounty"));
		assertEquals(5000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void baGamnanGathersItsCountersFromSeveralCharacters() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Fire", 6, 9000));
		mw.p1ForwardStates.set(0, CardState.DULL);
		CardData hunter = dealt("Ba'Gamnan", "Fire", "Forward", 3, 7000, "Hunter", "XII", "《Dull》, remove 4 Bounty Counters "
				+ "from any number of Characters: Choose 1 dull Character opponent controls. Break it.");
		CardData mate = makeForward("Mate", "Fire", 1, 1000);
		placeP2Forward(mw, hunter);
		placeP2Forward(mw, mate);
		mw.gameState.placeCounters(hunter, "Bounty", 2);
		mw.gameState.placeCounters(mate, "Bounty", 1);
		assertFalse(p2CanUse(mw, hunter, 0), "three in all");
		mw.gameState.placeCounters(mate, "Bounty", 1);
		assertTrue(p2CanUse(mw, hunter, 0));
		assertTrue(p2Uses(mw, hunter, 0));
		assertEquals(0, mw.gameState.getCounters(hunter, "Bounty") + mw.gameState.getCounters(mate, "Bounty"));
		assertTrue(mw.p1ForwardCards.isEmpty());
	}

	@Test
	void tifasExtraAttackIsPaidByBackupsOnly() {
		MainWindow mw = p2MainPhase();
		CardData tifa = dealt("Tifa", "Earth", "Forward", 4, 8000, "AVALANCHE Operative", "VII", "《2》: Tifa can attack once more "
				+ "this turn. You can only pay with CP produced by Backups to use this ability.");
		placeP2Forward(mw, tifa);
		giveP2Hand(mw, makeForward("H1", "Earth", 1, 1000), makeForward("H2", "Earth", 1, 1000));
		assertFalse(p2CanUse(mw, tifa, 0), "a hand is no payment");
		assertNull(planAbilityPayment(mw, tifa.actionAbilities().get(0), tifa));
		activeP2Backups(mw, "Water", 2);
		assertTrue(p2CanUse(mw, tifa, 0));
		assertEquals(2, planAbilityPayment(mw, tifa.actionAbilities().get(0), tifa).size());
	}

	@Test
	void heinsAbilityIsPaidByItsThreeElementsOnly() {
		MainWindow mw = p2MainPhase();
		CardData hein = dealt("Hein", "Dark", "Forward", 5, 9000, "Archmage", "III", "《3》《Dull》: Choose up to 2 Characters. Dull "
				+ "them. You can only pay with Fire CP, Ice CP, or Lightning CP to use this ability.");
		placeP2Forward(mw, hein);
		giveP2Hand(mw, makeForward("W1", "Water", 1, 1000), makeForward("W2", "Water", 1, 1000));
		activeP2Backups(mw, "Water", 3);
		assertFalse(p2CanUse(mw, hein, 0));
		giveP2Hand(mw, makeForward("I1", "Ice", 1, 1000), makeForward("F1", "Fire", 1, 1000));
		assertTrue(p2CanUse(mw, hein, 0));
	}

	private static final String CHAOS_20_069H = "《Earth》《Earth》, remove Chaos and 2 Dark Characters in the Break Zone from the "
			+ "game: Choose 1 Forward opponent controls. Break it. You can only use this ability during your turn and if Chaos is "
			+ "in the Break Zone.";

	@Test
	void chaosIsRemovedWithTwoOtherDarkCharacters() {
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Fire", 6, 9000));
		CardData chaos = dealt("Chaos", "Dark", "Forward", 5, 9000, null, "I", CHAOS_20_069H);
		activeP2Backups(mw, "Earth", 2);
		buryP2(mw, chaos, makeForward("Dark One", "Dark", 3, 7000));
		assertFalse(p2CanUseFromBreakZone(mw, chaos), "Chaos does not count towards the two");
		buryP2(mw, makeForward("Dark Two", "Dark", 3, 7000));
		assertTrue(p2CanUseFromBreakZone(mw, chaos));
		assertTrue(p2Uses(mw, chaos, 0));
		assertTrue(mw.p1ForwardCards.isEmpty());
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
		assertTrue(mw.gameState.getP2RemovedFromGame().contains(chaos));
	}

	@Test
	void sononPaysWithHimselfInTheBreakZoneNotWithACopyOnTheField() {
		MainWindow mw = p2MainPhase();
		String text = "《Earth》《1》, remove Sonon and 1 Card Name Melphie in the Break Zone from the game: Draw 1 card. You can "
				+ "only use this ability if Sonon is in the Break Zone.";
		CardData sonon = dealt("Sonon", "Earth", "Forward", 2, 5000, "Ninja", "VII", text);
		CardData fielded = dealt("Sonon", "Earth", "Forward", 2, 5000, "Ninja", "VII", text);
		placeP2Forward(mw, fielded);
		activeP2Backups(mw, "Earth", 2);
		stackP2Deck(mw, makeForward("Drawn", "Fire", 1, 1000));
		buryP2(mw, sonon);
		assertFalse(p2CanUseFromBreakZone(mw, sonon), "no Melphie");
		buryP2(mw, makeForward("Melphie", "Ice", 2, 5000));
		assertTrue(p2CanUseFromBreakZone(mw, sonon));
		assertTrue(p2Uses(mw, sonon, 0));
		assertEquals(List.of(fielded), mw.p2ForwardCards);
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
		assertEquals(Set.of("Drawn"), namesOf(mw.gameState.getP2Hand()));
	}

	@Test
	void lightningIsNotThePaymentForHerOwnReturn() {
		// 18-126L
		MainWindow mw = p2MainPhase();
		String text = "《Lightning》《Water》, remove 1 Card Name Lightning and 1 Card Name Odin in the Break Zone from the game: Play "
				+ "Lightning onto the field. You can only use this ability during your turn and if Lightning is in the Break Zone.";
		CardData returning = dealt("Lightning", "Lightning", "Forward", 5, 9000, null, "XIII", text);
		CardData spare     = dealt("Lightning", "Lightning", "Forward", 5, 9000, null, "XIII", text);
		activeP2Backups(mw, "Lightning", 1);
		activeP2Backups(mw, "Water", 1);
		buryP2(mw, returning, makeForward("Odin", "Lightning", 3, 7000));
		assertFalse(p2CanUseFromBreakZone(mw, returning), "she would have to pay with herself");
		buryP2(mw, spare);
		assertTrue(p2CanUseFromBreakZone(mw, returning));
		assertTrue(p2Uses(mw, returning, 0));
		assertEquals(1, mw.p2ForwardCards.size());
		assertSame(returning, mw.p2ForwardCards.get(0));
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

	private static final String EDGE_20_044L = "When Edge enters the field, select 1 of the 3 following actions. If Edge was "
			+ "cast, select up to 3 of the 3 following actions instead. \"Choose 1 Forward. It gains +2000 power until the end of "
			+ "the turn.\" \"Choose up to 2 cards from either player's Break Zone. Remove them from the game.\" \"Edge gains Haste "
			+ "until the end of the turn.\"";

	@Test
	void edgeTakesEveryActionOnlyWhenCast() {
		for (boolean cast : new boolean[] {false, true}) {
			MainWindow mw = new MainWindow();
			mw.lastCardWasCast = cast;
			placeP1Forward(mw, makeForward("Foe", "Fire", 6, 9000));
			buryP1(mw, makeForward("Z1", "Fire", 1, 1000), makeForward("Z2", "Fire", 1, 1000));
			placeP2Forward(mw, dealt("Edge", "Wind", "Forward", 4, 7000, "Ninja", "IV", EDGE_20_044L));
			resolveStack(mw);
			int taken = (mw.effectiveP2HasTrait(0, CardData.Trait.HASTE) ? 1 : 0)
					+ (mw.effectiveP2ForwardPower(0) == 9000 ? 1 : 0)
					+ (mw.gameState.getP1BreakZone().isEmpty() ? 1 : 0);
			assertEquals(cast ? 3 : 1, taken, "cast: " + cast);
		}
	}

	@Test
	void ramzasGrantedBreakZoneAbilityIsReadAsHeLeaves() {
		for (boolean crystal : new boolean[] {false, true}) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Foe", "Fire", 6, 9000));
			if (crystal) mw.buildGameContext(false).gainCrystal(1);
			placeP2Forward(mw, dealt("Ramza", "Lightning", "Forward", 4, 8000, "Squire", "FFT", "When Ramza enters the field, if "
					+ "you have a 《C》, Ramza gains Haste and \"When Ramza is put from the field into the Break Zone, choose 1 "
					+ "Forward opponent controls. Break it.\" (These effects do not end at the end of the turn.)"));
			resolveStack(mw);
			assertEquals(crystal, mw.effectiveP2HasTrait(0, CardData.Trait.HASTE));
			mw.fireEndOfTurnEffects(false);
			mw.breakP2Forward(0);
			resolveStack(mw);
			assertEquals(crystal ? 0 : 1, mw.p1ForwardCards.size(), "crystal: " + crystal);
		}
	}

	@Test
	void aMonstersGrantedBreakZoneAbilityIsReadAsItLeaves() {
		// 25-048R Mandragoras
		MainWindow mw = p2MainPhase();
		placeP1Forward(mw, makeForward("Foe", "Fire", 6, 9000));
		CardData monster = placeP2Monster(mw, dealt("The Mandragoras", "Wind", "Monster", 2, 0, null, null, ""));
		abilityOf(mw, monster, false, "Until the end of the turn, The Mandragoras also becomes a Forward with 5000 power, \"When "
				+ "The Mandragoras deals damage to a Forward, break it.\" and \"When The Mandragoras is put from the field into the "
				+ "Break Zone, choose 1 Forward opponent controls. Break it.\"");
		mw.breakP2MonsterSlot(0);
		resolveStack(mw);
		assertTrue(mw.p1ForwardCards.isEmpty());
	}

	@Test
	void aCardThatLostItsAbilitiesTriggersNothingAsItIsBroken() {
		for (boolean lost : new boolean[] {false, true}) {
			MainWindow mw = new MainWindow();
			stackP2Deck(mw, makeForward("Drawn", "Fire", 1, 1000));
			CardData drawer = dealt("Drawer", "Fire", "Forward", 3, 7000, null, null,
					"When Drawer is put from the field into the Break Zone, draw 1 card.");
			placeP2Forward(mw, drawer);
			if (lost) mw.lostAbilitiesCards.add(drawer);
			mw.breakP2Forward(0);
			resolveStack(mw);
			assertEquals(lost ? 0 : 1, mw.gameState.getP2Hand().size(), "lost: " + lost);
		}
	}

	@Test
	void antlionWakesToABackupArrivingOrLeavingAndEchoesDamage() {
		for (boolean leaves : new boolean[] {false, true}) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Foe", "Fire", 6, 9500));
			CardData antlion = placeP2Monster(mw, antlion());
			CardData backup = makePlainBackup("Helper", "Fire", 1);
			placeBackup(mw, backup, false);
			assertFalse(mw.actsAsForward(antlion, false));
			if (leaves) mw.breakP2BackupSlot(0);
			else        mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(backup, false);
			resolveStack(mw);
			assertTrue(mw.actsAsForward(antlion, false), "leaves: " + leaves);
			mw.buildGameContext(true).damageTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.MONSTER), 3000);
			resolveStack(mw);
			assertEquals(3000, mw.p1ForwardDamage.get(0), "leaves: " + leaves);
		}
	}

	@Test
	void antlionEchoesTheDamageOfCombat() {
		MainWindow mw = new MainWindow();
		CardData foe = makeForward("Foe", "Fire", 3, 4000);
		placeP1Forward(mw, foe);
		CardData antlion = placeP2Monster(mw, antlion());
		placeBackup(mw, makePlainBackup("Helper", "Fire", 1), false);
		mw.breakP2BackupSlot(0);
		resolveStack(mw);
		assertEquals(0, mw.gameState.stackSize());
		mw.resolveActingCombat(foe, true, antlion, false);
		assertEquals(1, mw.gameState.stackSize(), "the echo waits on the Stack");
		assertSame(antlion, mw.gameState.peekStack().source());
		resolveStack(mw);
		assertTrue(mw.p1ForwardCards.isEmpty());
		assertEquals(List.of(antlion), mw.p2MonsterCards);
	}

	@Test
	void doctorCidSeesAnOpponentsForwardLeaveInAnyWayOncePerTurn() {
		// 25-097H
		for (boolean broken : new boolean[] {false, true}) {
			MainWindow mw = new MainWindow();
			stackP2Deck(mw, makeForward("D1", "Fire", 1, 1000), makeForward("D2", "Fire", 1, 1000));
			placeP2Forward(mw, dealt("Doctor Cid", "Lightning", "Forward", 4, 8000, null, "XII", "When a Forward opponent controls "
					+ "leaves the field, draw 1 card, then discard 1 card. This effect will trigger only once per turn."));
			CardData own = makeForward("Own", "Fire", 1, 1000);
			placeP2Forward(mw, own);
			placeP1Forward(mw, makeForward("Foe One", "Fire", 6, 9000));
			placeP1Forward(mw, makeForward("Foe Two", "Fire", 6, 9000));
			mw.breakP2Forward(1);
			resolveStack(mw);
			assertEquals(List.of(own), mw.gameState.getP2BreakZone(), "its controller's own Forward is not watched");
			for (int i = 0; i < 2; i++) {
				if (broken) mw.breakP1Forward(0);
				else        mw.buildGameContext(false).returnP1ForwardToHand(0);
				resolveStack(mw);
				assertEquals(2, mw.gameState.getP2BreakZone().size(), "broken: " + broken + ", leaver " + i);
			}
		}
	}

	@Test
	void noelDullsAForwardAsAnotherLeaves() {
		// 19-136S
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, dealt("Noel", "Water", "Forward", 4, 8000, null, "XIII",
				"When a Forward opponent controls leaves the field, choose 1 Forward opponent controls. Dull it."));
		placeP1Forward(mw, makeForward("Foe One", "Fire", 6, 9000));
		placeP1Forward(mw, makeForward("Foe Two", "Fire", 6, 9000));
		mw.buildGameContext(false).returnP1ForwardToHand(0);
		resolveStack(mw);
		assertEquals(List.of(CardState.DULL), mw.p1ForwardStates);
	}

	@Test
	void fisherDrawsForEveryTenWaterCards() {
		// Fisher is a Water card, in the Break Zone by the time the ability resolves.
		for (int[] c : new int[][] {{8, 0}, {9, 1}, {18, 1}, {19, 2}}) {
			MainWindow mw = p2MainPhase();
			stackP2Deck(mw, makeForward("D1", "Fire", 1, 1000), makeForward("D2", "Fire", 1, 1000), makeForward("D3", "Fire", 1, 1000));
			for (int i = 0; i < c[0]; i++) buryP2(mw, makeForward("W" + i, "Water", 1, 1000));
			buryP2(mw, makeForward("Not Water", "Fire", 1, 1000));
			CardData fisher = dealt("Fisher", "Water", "Backup", 2, 0, "Standard Unit", "XIV",
					"《Dull》, put Fisher into the Break Zone: Draw 1 card for every 10 Water cards in your Break Zone.");
			placeBackup(mw, fisher, false);
			assertTrue(p2Uses(mw, fisher, 0));
			assertEquals(c[1], mw.gameState.getP2Hand().size(), c[0] + " others");
		}
	}

	@Test
	void grahaTiaNeedsTheJobAndTheCategoryOnOneCharacter() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, dealt("G'raha Tia", "Lightning", "Forward", 4, 7000, "Scion of the Seventh Dawn", "XIV",
				"If you control a Job Standard Unit Category XIV Character, G'raha Tia gains +3000 power."));
		assertEquals(7000, mw.effectiveP2ForwardPower(0));
		placeBackup(mw, dealt("Other Unit", "Fire", "Backup", 2, 0, "Standard Unit", "V", ""), false);
		assertEquals(7000, mw.effectiveP2ForwardPower(0), "a Standard Unit of another Category");
		placeBackup(mw, dealt("Unit", "Fire", "Backup", 2, 0, "Standard Unit", "XIV", ""), false);
		assertEquals(10000, mw.effectiveP2ForwardPower(0));
	}

	@Test
	void theGoddessBreaksTheDoomedForwardsOfHerOpponentAndNotHerOwn() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Doomed", "Fire", 3, 9000));
		CardData goddess = dealt("The Goddess", "Wind", "Forward", 6, 9000, null, "VI", "When The Goddess enters the field, place "
				+ "1 Doom Counter on all the Forwards opponent controls.[[br]]When The Goddess enters the field, at the end of "
				+ "your opponent's turn, break all the Forwards opponent controls with a Doom Counter on them.");
		placeP2Forward(mw, goddess);
		resolveStack(mw);
		CardData late = makeForward("Late", "Fire", 3, 9000);
		placeP1Forward(mw, late);
		mw.fireEndOfTurnEffects(true);
		resolveStack(mw);
		assertEquals(List.of(late), mw.p1ForwardCards);
		assertEquals(List.of(goddess), mw.p2ForwardCards);
	}

	@Test
	void theCpuNamesTheElementOfItsOpponentsForwards() {
		MainWindow mw = new MainWindow();
		CardData demon = makeForward("The Demon", "Fire", 6, 9000);
		placeP2Forward(mw, demon);
		placeP2Forward(mw, makeForward("Own Ice", "Ice", 3, 8000));
		placeP1Forward(mw, makeForward("Ice Foe", "Ice", 3, 9000));
		placeP1Forward(mw, makeForward("Water Foe", "Water", 3, 9000));
		abilityOf(mw, demon, false, "Name 1 Element. Deal 7000 damage to all Forwards of the named Element.");
		assertEquals(List.of(0, 7000), mw.p1ForwardDamage);
		assertEquals(List.of(0, 0), mw.p2ForwardDamage);
	}

	// =========================================================================================
	// What the CPU pays for 《X》, and what it takes for it. (Board behaviour.) Action abilities
	// (20-067R Ifalna, 5-108L Zemus, 8-078L Nacht's 《X》《X》, 25-118H Golbez, 11-032C Black Mage),
	// counters removed as X (13-067L Leo), an 《X》 paid as the effect resolves (17-115R Maquis), and a
	// limit on what may pay it (26-040R Menphina). With them, "your opponent selects" (20-121C
	// Lunafreya, 20-106R Alphinaud), where the CPU is the opponent selecting.
	// =========================================================================================

	private static final String IFALNA_20_067R = "《X》《Dull》, put Ifalna into the Break Zone: Choose 1 Earth Forward in your "
			+ "Break Zone. If its cost is X, play it onto the field. You can only use this ability during your turn.";

	@Test
	void ifalnaIsPaidTheCostOfTheForwardTheCpuPlays() {
		// Repeated, since a pick at random is right now and then.
		for (int run = 0; run < 8; run++) {
			MainWindow mw = p2MainPhase();
			mw.gameState.getP2Hand().clear();
			CardData ifalna = dealt("Ifalna", "Earth", "Backup", 2, 0, "Cetra", "VII", IFALNA_20_067R);
			placeBackup(mw, ifalna, false);
			for (int i = 0; i < 4; i++) placeBackup(mw, makePlainBackup("Payer" + i, "Fire", 1), false);
			CardData three = makeForward("Three", "Earth", 3, 7000);
			buryP2(mw, makeForward("One", "Earth", 1, 1000), three, makeForward("Five", "Earth", 5, 9000),
					makeForward("Off Element", "Fire", 4, 8000));
			assertTrue(cpuUses(mw, ifalna));
			assertEquals(List.of(three), mw.p2ForwardCards);
			assertEquals(3, dullP2Backups(mw), "X = 3 is paid, and the fourth Backup is kept");
			assertTrue(mw.gameState.getP2BreakZone().contains(ifalna));
		}
	}

	@Test
	void ifalnaIsKeptWhenNoXPaysOff() {
		MainWindow mw = p2MainPhase();
		mw.gameState.getP2Hand().clear();
		CardData ifalna = dealt("Ifalna", "Earth", "Backup", 2, 0, "Cetra", "VII", IFALNA_20_067R);
		placeBackup(mw, ifalna, false);
		buryP2(mw, makeForward("One", "Earth", 1, 1000));
		assertFalse(cpuUses(mw, ifalna), "she is dulled for the cost and cannot pay the X as well");
		placeBackup(mw, makePlainBackup("Payer", "Fire", 1), false);
		mw.gameState.getP2BreakZone().clear();
		buryP2(mw, makeForward("Five", "Earth", 5, 9000));
		assertFalse(cpuUses(mw, ifalna), "out of reach");
		mw.gameState.getP2BreakZone().clear();
		buryP2(mw, makeForward("Twin", "Earth", 1, 1000));
		placeP2Forward(mw, makeForward("Twin", "Earth", 1, 1000));
		assertFalse(cpuUses(mw, ifalna), "its copy on the field would take both to the Break Zone");
		assertEquals(0, dullP2Backups(mw));
	}

	@Test
	void zemusPaysForTheForwardHeBringsBack() {
		MainWindow mw = p2MainPhase();
		mw.gameState.getP2Hand().clear();
		CardData zemus = dealt("Zemus", "Lightning", "Forward", 4, 8000, null, "IV", "《X》《Dull》: Choose 1 Lightning Forward in your "
				+ "Break Zone. If its cost is X, play it onto the field. You can only use this ability during your Main Phase.");
		placeP2Forward(mw, zemus);
		activeP2Backups(mw, "Fire", 4);
		CardData two = makeForward("Two", "Lightning", 2, 5000);
		buryP2(mw, two, makeForward("Six", "Lightning", 6, 9000));
		assertTrue(cpuUses(mw, zemus));
		assertEquals(List.of(zemus, two), mw.p2ForwardCards);
		assertEquals(2, dullP2Backups(mw));
	}

	private static final String NACHT_8_078L = "《X》《X》: Choose 1 Forward or Monster. If its cost is X, break it. You can only use "
			+ "this ability during your turn and only once per turn.";

	@Test
	void nachtPaysTwiceForXAndBreaksOnlyThatCost() {
		ActionAbility ability = CardData.parseActionAbilities(NACHT_8_078L).get(0);
		assertEquals(2, ability.xCost());
		assertEquals(2, ability.xBoughtBy(5));
		assertEquals(2, ability.withEffectText("Draw 1 card.").xCost(), "kept by a copy");
		for (int run = 0; run < 8; run++) {
			MainWindow mw = p2MainPhase();
			mw.gameState.getP2Hand().clear();
			CardData nacht = dealt("Nacht", "Earth", "Forward", 4, 8000, "Warrior of Darkness", null, NACHT_8_078L);
			placeP2Forward(mw, nacht);
			activeP2Backups(mw, "Fire", 5);
			CardData one = makeForward("One", "Fire", 1, 1000);
			CardData four = makeForward("Four", "Fire", 4, 8000);
			for (CardData c : List.of(one, makeForward("Two", "Fire", 2, 5000), four)) placeP1Forward(mw, c);
			assertTrue(cpuUses(mw, nacht));
			assertEquals(List.of(one, four), mw.p1ForwardCards);
			assertEquals(4, dullP2Backups(mw));
		}
	}

	@Test
	void nachtLeavesAForwardOfAnotherCost() {
		MainWindow mw = p2MainPhase();
		CardData nacht = dealt("Nacht", "Earth", "Forward", 4, 8000, "Warrior of Darkness", null, NACHT_8_078L);
		placeP2Forward(mw, nacht);
		placeP1Forward(mw, makeForward("Four", "Fire", 4, 8000));
		Consumer<GameContext> effect = ActionResolver.parse(nacht.actionAbilities().get(0).effectText(), nacht, 3);
		effect.accept(mw.buildGameContext(false));
		assertEquals(1, mw.p1ForwardCards.size());
	}

	@Test
	void golbezPaysHisFixedPartAndTheCostHeSearchesFor() {
		MainWindow mw = p2MainPhase();
		mw.gameState.getP2Hand().clear();
		CardData golbez = dealt("Golbez", "Dark", "Forward", 5, 9000, null, "IV", "《1》《X》: Search for 1 Job Archfiend of cost X and "
				+ "play it onto the field. You can only use this ability once per turn.");
		placeP2Forward(mw, golbez);
		activeP2Backups(mw, "Fire", 5);
		stackP2Deck(mw, jobCard("Two", "Fire", "Forward", 2, "Archfiend"), jobCard("Three", "Fire", "Forward", 3, "Archfiend"),
				jobCard("Six", "Fire", "Forward", 6, "Archfiend"));
		assertTrue(cpuUses(mw, golbez));
		assertEquals(Set.of("Golbez", "Three"), namesOf(mw.p2ForwardCards));
		assertEquals(4, dullP2Backups(mw));
	}

	@Test
	void blackMageIsKeptWithoutASummonInReach() {
		MainWindow mw = p2MainPhase();
		mw.gameState.getP2Hand().clear();
		CardData mage = dealt("Black Mage", "Ice", "Backup", 2, 0, "Standard Unit", "V", "《X》《Dull》, put Black Mage into the Break "
				+ "Zone: Cast 1 Summon of cost X or less from your hand without paying the cost. Then, return that Summon to your "
				+ "hand after use instead of putting it in the Break Zone.");
		placeBackup(mw, mage, false);
		placeBackup(mw, makePlainBackup("Payer", "Fire", 1), false);
		giveP2Hand(mw, dealt("Dear Summon", "Water", "Summon", 5, 0, null, null, "Draw 1 card."));
		assertFalse(cpuUses(mw, mage));
		assertEquals(0, dullP2Backups(mw));
	}

	@Test
	void leosCountersGoOnAForwardHeCanChoose() {
		for (int run = 0; run < 8; run++) {
			MainWindow mw = p2MainPhase();
			CardData leo = dealt("Leo", "Wind", "Forward", 5, 9000, null, "FFCC", LEO_13_067L_ABILITY);
			placeP2Forward(mw, leo);
			mw.gameState.placeCounters(leo, "Kingdom", 5);
			CardData three = makeForward("Three", "Fire", 3, 7000);
			buryP2(mw, makeForward("One", "Fire", 1, 1000), three, makeForward("Holy", "Light", 5, 9000));
			assertTrue(p2Uses(mw, leo, 0));
			assertEquals(List.of(leo, three), mw.p2ForwardCards, "the Light Forward of cost 5 is not his to choose");
			assertEquals(2, mw.gameState.getCounters(leo, "Kingdom"));
		}
	}

	@Test
	void maquisChoosesAMemberOfDuelhornTheCpuCanPayFor() {
		for (int run = 0; run < 8; run++) {
			MainWindow mw = p2MainPhase();
			mw.gameState.getP2Hand().clear();
			activeP2Backups(mw, "Fire", 3);
			CardData two = jobCard("Two", "Fire", "Forward", 2, "Duelhorn");
			buryP2(mw, two, jobCard("Six", "Fire", "Forward", 6, "Duelhorn"));
			placeP2Forward(mw, dealt("Maquis the Phantasm", "Water", "Forward", 4, 8000, "Duelhorn", null, "When Maquis the Phantasm "
					+ "enters the field, choose 1 Job Duelhorn in your Break Zone. You may pay 《X》. If its cost is X, play it onto "
					+ "the field."));
			resolveStack(mw);
			assertTrue(mw.p2ForwardCards.contains(two));
			assertEquals(2, dullP2Backups(mw));
		}
	}

	private static final String MENPHINA_26_040R = "When Menphina enters the field, you may pay 《X》. When you do so, search for 1 "
			+ "Job The Twelve of cost X or less and play it onto the field. You can only pay 《X》 with CP produced by Job The Twelve "
			+ "Backups and/or discarding Job The Twelve cards.";

	@Test
	void menphinaIsPaidByTheTwelveOnlyAndTakesTheDearestInReach() {
		for (int run = 0; run < 8; run++) {
			for (boolean twelve : new boolean[] {false, true}) {
				MainWindow mw = p2MainPhase();
				mw.gameState.getP2Hand().clear();
				CardData other = makeForward("Other", "Ice", 1, 1000);
				CardData discard = jobCard("Discard", "Ice", "Forward", 1, "The Twelve");
				giveP2Hand(mw, other);
				placeBackup(mw, jobCard("B1", "Fire", "Backup", 2, twelve ? "The Twelve" : "Scholar"), false);
				placeBackup(mw, jobCard("B2", "Fire", "Backup", 2, twelve ? "The Twelve" : "Scholar"), false);
				if (twelve) giveP2Hand(mw, discard);
				stackP2Deck(mw, jobCard("One", "Ice", "Forward", 1, "The Twelve"), jobCard("Four", "Ice", "Forward", 4, "The Twelve"),
						jobCard("Six", "Ice", "Forward", 6, "The Twelve"));
				CardData menphina = dealt("Menphina", "Ice", "Backup", 3, 0, "The Twelve", "XIV", MENPHINA_26_040R);
				placeBackup(mw, menphina, false);
				mw.p2BackupStates[2] = CardState.DULL;
				mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(menphina, false);
				resolveStack(mw);
				assertEquals(twelve ? Set.of("Four") : Set.of(), namesOf(mw.p2ForwardCards));
				assertEquals(List.of(other), mw.gameState.getP2Hand(), "a card of another Job is never spent");
				assertEquals(twelve ? 3 : 1, dullP2Backups(mw), "Menphina herself entered dull");
			}
		}
	}

	@Test
	void theCpuSelectsWhatLunafreyaTakes() {
		MainWindow mw = new MainWindow();
		CardData cheap = makeForward("Cheap", "Fire", 1, 9000);
		CardData dear  = makeForward("Dear", "Fire", 5, 9000);
		placeP2Forward(mw, dear);
		placeP2Forward(mw, cheap);
		CardData luna = dealt("Lunafreya", "Water", "Forward", 4, 8000, null, "XV", "Warp 3 -- 《Water》[[br]]When Lunafreya enters the "
				+ "field, your opponent selects 1 Forward they control. Put it into the Break Zone.[[br]]When Lunafreya enters the "
				+ "field due to Warp, choose 1 Forward opponent controls. Return it to its owner's hand.");
		assertEquals(List.of(false, true), luna.autoAbilities().stream().map(AutoAbility::warpOnly).toList());
		placeP1Forward(mw, luna);
		resolveStack(mw);
		assertEquals(List.of(dear), mw.p2ForwardCards, "the bounce is for a Warp entry");
		assertEquals(List.of(cheap), mw.gameState.getP2BreakZone());
	}

	@Test
	void lunafreyaReturnsAForwardWhenSheWarpsIn() {
		// The Warp ability alone, on P2's side: her other one would ask P1.
		for (boolean warped : new boolean[] {false, true}) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Foe", "Fire", 5, 9000));
			mw.lastCardWarpedIn = warped;
			placeP2Forward(mw, dealt("Lunafreya", "Water", "Forward", 4, 8000, null, "XV", "When Lunafreya enters the field due to Warp, "
					+ "choose 1 Forward opponent controls. Return it to its owner's hand."));
			resolveStack(mw);
			assertEquals(warped ? 0 : 1, mw.p1ForwardCards.size());
		}
	}

	@Test
	void alphinaudTakesADullForwardOnly() {
		for (boolean dull : new boolean[] {false, true}) {
			MainWindow mw = new MainWindow();
			CardData cheap = makeForward("Cheap", "Fire", 1, 9000);
			CardData dear  = makeForward("Dear", "Fire", 5, 9000);
			placeP2Forward(mw, cheap);
			placeP2Forward(mw, dear);
			if (dull) mw.p2ForwardStates.set(1, CardState.DULL);
			placeP1Forward(mw, dealt("Alphinaud", "Water", "Forward", 3, 6000, "Scion of the Seventh Dawn", "XIV", "When Alphinaud "
					+ "enters the field, your opponent selects 1 dull Forward they control. Put it into the Break Zone.[[br]]"
					+ "Damage 3 -- Alphinaud gains +2000 power."));
			resolveStack(mw);
			assertEquals(dull ? List.of(cheap) : List.of(cheap, dear), mw.p2ForwardCards);
		}
	}

	// =========================================================================================
	// Opus 19 sweep. (Board behaviour.) Leaving the field: a card that goes elsewhere instead (19-106H
	// Sin, 25-017R Red XIII, 5-147L Eald'narche, 4-109H Hildibrand) and abilities a card held only while
	// it stood there (19-009C Bomb, 19-097C Tonberry). How a Character was paid for, kept with the card
	// (19-013C Lilty). Warp: either player's counters (19-036L Vayne), and an arrival due to an ability
	// (19-110H The Emperor, 21-018R Rain). Counter-granted attack triggers and power (19-115H Veriaulde),
	// a card put back into the deck (19-089H Gau), a discard cost paid from the Break Zone (19-020H
	// Umaro), a "you may" at a phase (19-086R Ashe, 16-079H Hades), and the CPU's order for one card's
	// abilities (19-067C Monk, 19-120C Garnet).
	// =========================================================================================

	private static final String SIN_LEAVES_19_106H = "If Sin leaves the field, remove Sin from the game instead.";
	private static final String EALDNARCHE_5_147L = "If Eald'narche leaves the field, return Eald'narche to your hand instead.";
	private static final String HILDIBRAND_4_109H = "If Hildibrand leaves the field due to your opponent's Summons or "
			+ "abilities, return him to your hand instead. (Hildibrand does not return to your hand if he receives damage "
			+ "equal or higher than his power or if his power is reduced to 0.)";

	/** Every way P1's effects or a rule can take P2's Forward 0 off the field, bar removal from the game. */
	private static List<Consumer<MainWindow>> waysOffTheField() {
		return List.of(
				mw -> mw.breakP2Forward(0),
				mw -> mw.putP2ForwardIntoBreakZone(0),
				mw -> mw.buildGameContext(true).returnP2ForwardToHand(0),
				mw -> mw.buildGameContext(true).returnP2ForwardToDeckTop(0),
				mw -> mw.buildGameContext(true).returnP2ForwardToDeckBottom(0));
	}

	@Test
	void sinIsRemovedFromTheGameHoweverSheLeaves() {
		for (Consumer<MainWindow> way : waysOffTheField()) {
			MainWindow mw = new MainWindow();
			mw.gameState.getP2MainDeck().clear();
			CardData watcher = dealt("Watcher", "Fire", "Forward", 2, 5000, null, null,
					"When a Forward you control is put from the field into the Break Zone, draw 1 card.");
			CardData sin = dealt("Sin", "Dark", "Forward", 9, 10000, null, "X", SIN_LEAVES_19_106H);
			placeP2Forward(mw, sin);
			placeP2Forward(mw, watcher);
			way.accept(mw);
			assertEquals(List.of(watcher), mw.p2ForwardCards);
			assertEquals(List.of(sin), mw.gameState.getP2PermanentRfp());
			assertTrue(mw.gameState.getP2BreakZone().isEmpty());
			assertTrue(mw.gameState.getP2Hand().isEmpty());
			assertTrue(mw.gameState.getP2MainDeck().isEmpty());
			assertEquals(0, mw.gameState.stackSize(), "she was never put into the Break Zone");
		}
	}

	@Test
	void sinLeavesAsAnyForwardOnceHerAbilitiesAreLost() {
		MainWindow mw = new MainWindow();
		CardData sin = dealt("Sin", "Dark", "Forward", 9, 10000, null, "X", SIN_LEAVES_19_106H);
		placeP2Forward(mw, sin);
		mw.lostAbilitiesCards.add(sin);
		mw.breakP2Forward(0);
		assertEquals(List.of(sin), mw.gameState.getP2BreakZone());
	}

	@Test
	void ealdnarcheReturnsToHandHoweverHeLeaves() {
		List<Consumer<MainWindow>> ways = new ArrayList<>(waysOffTheField());
		ways.add(mw -> mw.removeP2ForwardToRfg(0));
		for (Consumer<MainWindow> way : ways) {
			MainWindow mw = new MainWindow();
			mw.gameState.getP2MainDeck().clear();
			CardData eald = dealt("Eald'narche", "Dark", "Forward", 7, 9000, null, "XI", EALDNARCHE_5_147L);
			placeP2Forward(mw, eald);
			way.accept(mw);
			assertTrue(mw.p2ForwardCards.isEmpty());
			assertEquals(List.of(eald), mw.gameState.getP2Hand());
			assertTrue(mw.gameState.getP2BreakZone().isEmpty());
			assertTrue(mw.gameState.getP2PermanentRfp().isEmpty());
			assertTrue(mw.gameState.getP2MainDeck().isEmpty());
		}
	}

	@Test
	void hildibrandReturnsOnlyFromTheOpponentsEffects() {
		for (String how : List.of("effect", "own", "battle", "damage")) {
			MainWindow mw = new MainWindow();
			CardData hildi = dealt("Hildibrand", "Lightning", "Forward", 3, 7000, null, "XIV", HILDIBRAND_4_109H);
			placeP2Forward(mw, hildi);
			CardData cause = makeForward("Cause", "Fire", 3, 7000);
			if (how.equals("own")) placeP2Forward(mw, cause); else placeP1Forward(mw, cause);
			if (!how.equals("battle")) {
				mw.currentAbilitySource     = cause;
				mw.currentAbilitySourceIsP1 = !how.equals("own");
			}
			if (how.equals("damage")) mw.buildGameContext(true).damageTarget(
					new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD), 9000);
			else mw.breakP2Forward(0);
			mw.currentAbilitySource = null;
			assertEquals(how.equals("effect") ? List.of(hildi) : List.of(), mw.gameState.getP2Hand(), how);
			assertEquals(how.equals("effect") ? List.of() : List.of(hildi), mw.gameState.getP2BreakZone(), how);
		}
	}

	@Test
	void bombsGrantedTriggerAnswersItsOwnDeparture() {
		for (int fire : new int[] {2, 3}) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Foe", "Fire", 1, 2000));
			for (int i = 0; i < fire; i++) placeBackup(mw, makePlainBackup("B" + i, "Fire", 1), false);
			CardData bomb = dealt("Bomb", "Fire", "Monster", 2, 0, "Bomb", "IX", "If you control 3 or more Fire Backups, Bomb "
					+ "also becomes a Forward with 5000 power and \"When Bomb is put from the field into the Break Zone, choose 1 "
					+ "Forward. Deal it 2000 damage.\"");
			placeP2Monster(mw, bomb);
			assertEquals(fire == 3, mw.actsAsForward(bomb, false));
			mw.breakP2MonsterSlot(0);
			resolveStack(mw);
			assertEquals(fire == 3 ? 0 : 1, mw.p1ForwardCards.size());
		}
	}

	@Test
	void aDyingCombatantsGrantedBreaktouchStillBreaks() {
		for (boolean granted : new boolean[] {false, true}) {
			MainWindow mw = new MainWindow();
			CardData foe = makeForward("Foe", "Fire", 6, 9000);
			placeP1Forward(mw, foe);
			CardData tonberry = makeForward("Tonberry", "Lightning", 2, 2000);
			placeP2Forward(mw, tonberry);
			if (granted) mw.grantedAutoAbilities.put(tonberry, new ArrayList<>(CardData.parseAutoAbilities(
					"When Tonberry deals damage to a Forward, break it.")));
			mw.resolveActingCombat(foe, true, tonberry, false);
			resolveStack(mw);
			assertTrue(mw.p2ForwardCards.isEmpty());
			assertEquals(granted ? 0 : 1, mw.p1ForwardCards.size());
		}
	}

	private static final String LILTY_19_013C = "When Lilty enters the field, choose 1 Forward. If the cost to cast Lilty was paid "
			+ "with CP of 3 or more different Elements, deal it 8000 damage.";

	/** Records {@code card} as cast with three Elements. */
	private static void paidWithThreeElements(MainWindow mw, CardData card) {
		Set<String> paid = Set.of("Fire", "Ice", "Wind");
		new CastPaymentRecord(card, 3, paid, paid, 0, 0, List.of(), false, List.of()).restore(mw);
	}

	@Test
	void aCharacterPutOntoTheFieldPaidNothing() {
		for (boolean cast : new boolean[] {false, true}) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Foe", "Fire", 3, 7000));
			CardData lilty = dealt("Lilty", "Fire", "Forward", 4, 8000, null, "FFCC", LILTY_19_013C);
			// Cast, her own payment is on record; played by an effect, the last card cast's is.
			paidWithThreeElements(mw, cast ? lilty : makeForward("Earlier", "Fire", 3, 7000));
			mw.lastCardWasCast = cast;
			placeP2Forward(mw, lilty);
			mw.lastCardWasCast = false;
			// A cast in response replaces the payment on record.
			CastPaymentRecord response = CastPaymentRecord.unpaid(makeForward("Response", "Fire", 1, 1000));
			response.restore(mw);
			resolveStack(mw);
			assertEquals(cast ? 0 : 1, mw.p1ForwardCards.size());
			assertEquals(response, CastPaymentRecord.capture(mw), "the last cast is still the response");
		}
	}

	@Test
	void aCardThatComesBackByAnEffectNoLongerCountsAsPaid() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Foe", "Fire", 3, 7000));
		CardData lilty = dealt("Lilty", "Fire", "Forward", 4, 8000, null, "FFCC", LILTY_19_013C);
		paidWithThreeElements(mw, lilty);
		placeP2Forward(mw, lilty);
		resolveStack(mw);
		assertEquals(1, mw.p1ForwardCards.size());
	}

	private static final String VAYNE_19_036L = "When Vayne enters the field or at the beginning of your Main Phase 1 during each of "
			+ "your turns, choose 1 card removed from the game with a Warp Counter on it. You may remove 1 Warp Counter from it."
			+ "[[br]]When a Warp Counter is removed from any player's card, draw 1 card. This effect will trigger only once per turn.";

	@Test
	void theCpusVayneHurriesItsOwnWarpCardAndSparesTheOpponents() {
		MainWindow mw = new MainWindow();
		stackP2Deck(mw, makeForward("Drawn", "Fire", 1, 1000));
		CardData theirs = makeForward("Theirs", "Fire", 3, 5000);
		CardData later  = makeForward("Later", "Fire", 3, 5000);
		CardData sooner = makeForward("Sooner", "Fire", 3, 5000);
		mw.gameState.addToP1WarpZone(theirs, 1);
		mw.gameState.addToP2WarpZone(later, 4);
		mw.gameState.addToP2WarpZone(sooner, 3);
		placeP2Forward(mw, dealt("Vayne", "Wind", "Forward", 4, 8000, "Consul", "XII", VAYNE_19_036L));
		resolveStack(mw);
		assertEquals(1, mw.gameState.getP1WarpZone().get(0).counters);
		assertEquals(List.of(4, 2), mw.gameState.getP2WarpZone().stream().map(e -> e.counters).toList());
		assertEquals(Set.of("Drawn"), namesOf(mw.gameState.getP2Hand()));
	}

	@Test
	void aWarpCounterCanComeOffTheOpponentsCard() {
		// 21-046C Cid (II) and 26-055H Fina: "choose 1 card removed from the game", with no "you may".
		MainWindow mw = new MainWindow();
		mw.gameState.addToP1WarpZone(makeForward("Theirs", "Fire", 3, 5000), 3);
		Consumer<GameContext> fn = ActionResolver.parse("Choose 1 card removed from the game. Remove 1 Warp Counter from it.", null);
		fn.accept(mw.buildGameContext(false));
		assertEquals(2, mw.gameState.getP1WarpZone().get(0).counters);
	}

	@Test
	void vayneDrawsAsTheOpponentsCountersComeOff() {
		MainWindow mw = new MainWindow();
		stackP2Deck(mw, makeForward("Drawn", "Fire", 1, 1000), makeForward("Second", "Fire", 1, 1000));
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, dealt("Vayne", "Wind", "Forward", 4, 8000, "Consul", "XII", VAYNE_19_036L));
		mw.gameState.addToP1WarpZone(makeForward("One", "Fire", 3, 5000), 3);
		mw.gameState.addToP1WarpZone(makeForward("Two", "Fire", 3, 5000), 3);
		mw.processWarpCounters(true);
		resolveStack(mw);
		assertEquals(1, mw.gameState.getP2Hand().size(), "once per turn");
	}

	@Test
	void aWarpArrivalIsDueToAnAbility() {
		for (String text : List.of("When Rain enters the field due to an ability, draw 1 card.",
				"When Rain enters the field due to a Summon or an ability, draw 1 card.")) {
			for (boolean warped : new boolean[] {false, true}) {
				MainWindow mw = new MainWindow();
				stackP2Deck(mw, makeForward("Drawn", "Fire", 1, 1000));
				mw.lastCardWarpedIn = warped;
				placeP2Forward(mw, dealt("Rain", "Fire", "Forward", 5, 9000, null, "FFBE", text));
				mw.lastCardWarpedIn = false;
				resolveStack(mw);
				assertEquals(warped ? 1 : 0, mw.gameState.getP2Hand().size(), text);
			}
		}
	}

	@Test
	void veriauldesCounterGivesHerPowerAndAnAttackTrigger() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Foe", "Fire", 3, 7000));
		CardData veri = dealt("Veriaulde", "Wind", "Forward", 2, 7000, "Yuke", "FFCC", "If a Guinea Pig Counter is placed on Veriaulde, "
				+ "Veriaulde gains \"When Veriaulde attacks, dull all the Forwards opponent controls.\" and Veriaulde's power "
				+ "becomes 9000.");
		CardData other = makeForward("Other", "Wind", 2, 7000);
		placeP2Forward(mw, veri);
		placeP2Forward(mw, other);
		mw.gameState.placeCounters(other, "Guinea Pig", 1);
		assertEquals(7000, mw.effectiveP2ForwardPower(0));
		assertTrue(mw.effectiveAutoAbilities(veri).isEmpty());

		mw.gameState.placeCounters(veri, "Guinea Pig", 1);
		assertEquals(9000, mw.effectiveP2ForwardPower(0));
		assertEquals(7000, mw.effectiveP2ForwardPower(1), "the grant is Veriaulde's alone");
		assertEquals(List.of("attacks"), mw.effectiveAutoAbilities(veri).stream().map(AutoAbility::trigger).toList());
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(veri, false);
		resolveStack(mw);
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
	}

	@Test
	void gauGoesBackIntoTheDeckBeforeTheDraw() {
		MainWindow mw = p2MainPhase();
		CardData only = makeForward("Only", "Fire", 1, 1000);
		stackP2Deck(mw, only);
		CardData gau = dealt("Gau", "Water", "Forward", 2, 4000, "Wild Child", "VI",
				"《0》: Put Gau on top of its owner's deck and shuffle your deck. Draw 1 card.");
		placeP2Forward(mw, gau);
		assertTrue(p2Uses(mw, gau, 0));
		assertTrue(mw.p2ForwardCards.isEmpty());
		List<CardData> both = new ArrayList<>(mw.gameState.getP2MainDeck());
		both.addAll(mw.gameState.getP2Hand());
		assertEquals(1, mw.gameState.getP2Hand().size());
		assertEquals(Set.of("Only", "Gau"), namesOf(both));
	}

	@Test
	void umarosDiscardIsAskedForBeforeHeIsOffered() {
		MainWindow mw = p2MainPhase();
		CardData umaro = dealt("Umaro", "Ice", "Forward", 4, 8000, "Yeti", "VI", "Discard 2 Category VI Characters: Play Umaro onto "
				+ "the field dull. You can only use this ability during your Main Phase and if Umaro is in the Break Zone.");
		buryP2(mw, umaro);
		giveP2Hand(mw, dealt("Terra", "Fire", "Forward", 1, 1000, null, "VI", ""),
				dealt("Ifrit", "Fire", "Summon", 1, 0, null, "VI", "Draw 1 card."));
		assertFalse(p2CanUseFromBreakZone(mw, umaro), "a Summon is not a Character");
		giveP2Hand(mw, dealt("Locke", "Fire", "Backup", 1, 0, null, "VI", ""));
		assertTrue(p2CanUseFromBreakZone(mw, umaro));
	}

	@Test
	void aPhaseTriggersYouMayIsAsked() {
		AutoAbility ashe = CardData.parseAutoAbilities("At the beginning of the Attack Phase during each of your turns, you may "
				+ "return Ashe to its owner's hand.").get(0);
		assertTrue(ashe.youMay());
		assertEquals("return Ashe to its owner's hand.", ashe.effectText());
		AutoAbility hades = CardData.parseAutoAbilities("At the end of each of your turns, you may discard 1 Backup. If you do so, "
				+ "draw 1 card.").get(0);
		assertTrue(hades.youMay());
		assertEquals("discard 1 Backup. If you do so, draw 1 card.", hades.effectText());
	}

	@Test
	void theCpuKeepsAsheOnTheField() {
		MainWindow mw = new MainWindow();
		placeBackup(mw, dealt("Ashe", "Water", "Backup", 2, 0, "Princess", "XII", "At the beginning of the Attack Phase during each "
				+ "of your turns, you may return Ashe to its owner's hand."), false);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfAttackPhase(false);
		resolveStack(mw);
		assertTrue(mw.gameState.getP2Hand().isEmpty());
	}

	@Test
	void theCpuResolvesOneCardsAbilitiesAsPrinted() {
		MainWindow mw = new MainWindow();
		stackP2Deck(mw, makeForward("Top", "Fire", 1, 1000), makeForward("Next", "Fire", 1, 1000));
		CardData monk = dealt("Monk", "Earth", "Forward", 4, 7000, null, null, "When Monk enters the field, draw 1 card.[[br]]When Monk "
				+ "enters the field, choose 1 Forward you control. It gains +2000 power until the end of the turn.");
		placeP2Forward(mw, monk);
		List<StackEntry> stack = mw.gameState.getStack();
		assertEquals(2, stack.size());
		assertEquals("draw 1 card.", mw.gameState.peekStack().effectText());
	}

	@Test
	void theCpuChoosesEachSummonOnce() {
		for (int i = 0; i < 8; i++) {
			MainWindow mw = new MainWindow();
			buryP2(mw, makeSummon("Ramuh", "Lightning", 2, "Draw 1 card."), makeSummon("Shiva", "Ice", 2, "Draw 1 card."));
			mw.lastCardWarpedIn = true;
			placeP2Forward(mw, dealt("Garnet", "Water", "Forward", 3, 8000, "Summoner", "IX", "When Garnet enters the field, choose 1 "
					+ "Summon in your Break Zone. Add it to your hand.[[br]]When Garnet enters the field due to Warp, choose 1 "
					+ "Summon in your Break Zone. Add it to your hand."));
			mw.lastCardWarpedIn = false;
			resolveStack(mw);
			assertEquals(Set.of("Ramuh", "Shiva"), namesOf(mw.gameState.getP2Hand()));
		}
	}

	// =========================================================================================
	// Opus 18 sweep. (Board behaviour.) What a Backup can produce CP of, one answer for either seat
	// (18-056C Cait Sith (XI), 24-044H Zidane, 18-068R Rikku, 18-076C Cid Kramer). Forwards leaving
	// together (18-011R Paine), narrow shields (18-029R Hein, 18-053C Delusory Knight, 18-090R Kalmia,
	// 18-047H Bartz), conditions and exclusions by Element (18-009H Tidus, 22-005R Ignacio, 18-052H
	// Ahriman), attack, block and chosen-by subjects that never fired (18-008H Two-Headed Dragon,
	// 18-133S Ignis, 8-143S Cloud, 18-032C Phantasmal Girl), Warp (18-018R Alhanalem, 18-115L Melvien),
	// and what the CPU aims at, names and selects.
	// =========================================================================================

	private static final String WATER_ACTION = "《Water》: Choose 1 Forward. Deal it 1000 damage.";

	/** Whether P2's Forward printing {@code shield} survives a break by a Summon or ability of {@code byP1}'s side. */
	private static boolean survivesBreak(String name, String shield, boolean bySummon, boolean byP1) {
		MainWindow mw = new MainWindow();
		p2Damage(mw, 3);
		placeP2Forward(mw, dealt(name, "Wind", "Forward", 4, 9000, "Job", "IV", shield));
		Consumer<GameContext> breakIt = ctx -> ctx.breakTarget(p2At(ForwardTarget.CardZone.FORWARD));
		if (bySummon) {
			mw.currentResolutionIsSummon = true;
			mw.currentSummonSource       = makeSummon("Odin", "Lightning", 7, "Choose 1 Forward. Break it.");
			mw.currentSummonSourceIsP1   = byP1;
			breakIt.accept(mw.buildGameContext(byP1));
		} else effectOf(mw, byP1, breakIt);
		return !mw.p2ForwardCards.isEmpty();
	}

	@Test
	void eachNonDamageShieldStopsOnlyWhatItPrints() {
		// 25-044C Ceodore, 18-029R Hein and 28-077R Wicked Thunder, each against an opposing ability,
		// an opposing Summon, its controller's ability and its controller's Summon.
		record Case(String name, String text, List<Boolean> survives) {}
		for (Case c : List.of(
				new Case("Ceodore", "Ceodore cannot be broken by opposing abilities that don't deal damage.",
						List.of(true, false, false, false)),
				new Case("Hein", "Hein cannot be broken by opposing Summons or abilities that don't deal damage.",
						List.of(true, true, false, false)),
				new Case("Wicked Thunder", "Damage 3 -- Wicked Thunder gains \"Wicked Thunder cannot be broken by "
						+ "abilities that don't deal damage.\"", List.of(true, false, true, false))))
			assertEquals(c.survives(), List.of(
					survivesBreak(c.name(), c.text(), false, true), survivesBreak(c.name(), c.text(), true, true),
					survivesBreak(c.name(), c.text(), false, false), survivesBreak(c.name(), c.text(), true, false)), c.name());
	}

	@Test
	void ceodoresShieldTabNamesAbilitiesAlone() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, dealt("Ceodore", "Wind", "Forward", 4, 9000, "Job", "IV",
				"Ceodore cannot be broken by opposing abilities that don't deal damage."));
		assertEquals(List.of("Cannot be broken by opposing abilities that don't deal damage.", "Damage still breaks it."),
				mw.forwardStatusDetails(false, 0).get(CardData.Trait.CANNOT_BE_BROKEN));
	}

	@Test
	void backupCpOfAnyElementWaitsForItsDamage() {
		for (int damage : new int[] {2, 3}) {
			MainWindow mw = p2MainPhase();
			p2Damage(mw, damage);
			CardData cait = dealt("Cait Sith (XI)", "Earth", "Backup", 4, 0, "Guide", "XI", "Damage 3 -- If Cait Sith (XI) is on "
					+ "the field, Cait Sith (XI) can produce CP of any Element.");
			placeBackup(mw, cait, false);
			java.util.Arrays.fill(mw.p2BackupStates, CardState.ACTIVE);
			CardData user = dealt("User", "Fire", "Forward", 2, 5000, null, null, WATER_ACTION);
			placeP2Forward(mw, user);
			assertEquals(damage == 3, mw.cpElementsOf(cait, false, null).contains("Water"));
			assertTrue(mw.cpElementsOf(cait, false, null).contains("Earth"));
			assertEquals(damage == 3, p2CanUse(mw, user, 0));
		}
	}

	@Test
	void backupCpGrantedByAForwardReachesItsControllersSeatOnly() {
		String rikku = "The Earth Backups you control can produce CP of any Element.";
		String zidane = "Damage 5 -- The Backups you control can produce CP of any Element.";
		for (String text : List.of(rikku, zidane))
			for (boolean own : new boolean[] {true, false}) {
				MainWindow mw = p2MainPhase();
				CardData granter = dealt("Granter", "Earth", "Forward", 3, 7000, null, null, text);
				if (own) placeP2Forward(mw, granter); else placeP1Forward(mw, granter);
				CardData earth = makePlainBackup("Earth", "Earth", 1), fire = makePlainBackup("Fire", "Fire", 1);
				placeBackup(mw, earth, false);
				placeBackup(mw, fire, false);
				boolean gated = text.equals(zidane);
				assertEquals(own && !gated, mw.cpElementsOf(earth, false, null).contains("Water"));
				p2Damage(mw, 5);
				assertEquals(own, mw.cpElementsOf(earth, false, null).contains("Water"));
				assertEquals(own && gated, mw.cpElementsOf(fire, false, null).contains("Water"), "Rikku's are Earth Backups");
				mw.lostAbilitiesCards.add(granter);
				assertFalse(mw.cpElementsOf(earth, false, null).contains("Water"));
			}
	}

	@Test
	void cidKramersAnyElementIsForCategoryCastsOnly() {
		MainWindow mw = new MainWindow();
		CardData kramer = dealt("Cid Kramer", "Lightning", "Backup", 2, 0, "Headmaster", "VIII", "While paying the cost to cast a "
				+ "Category VIII card, if Cid Kramer is on the field, Cid Kramer can produce CP of any Element.");
		placeBackup(mw, kramer, false);
		assertTrue(mw.cpElementsOf(kramer, false, dealt("S", "Ice", "Forward", 2, 5000, null, "VIII", "")).contains("Ice"));
		assertEquals(List.of("Lightning"), mw.cpElementsOf(kramer, false, dealt("O", "Ice", "Forward", 2, 5000, null, "VII", "")));
		assertEquals(List.of("Lightning"), mw.cpElementsOf(kramer, false, null));
	}

	private static final String PAINE_18_011R = "If a damaged Forward opponent controls is put from the field into the Break "
			+ "Zone, remove it from the game instead.";

	@Test
	void paineRemovesTheForwardSheBreaksInBattle() {
		for (int foePower : new int[] {5000, 9000}) {
			MainWindow mw = new MainWindow();
			CardData paine = dealt("Paine", "Fire", "Forward", 6, 9000, "Gullwings", "X", PAINE_18_011R);
			placeP2Forward(mw, paine);
			CardData foe = makeForward("Foe", "Fire", 5, foePower);
			placeP1Forward(mw, foe);
			mw.resolveCombat(paine, false, 0, foe, true, 0);
			assertEquals(List.of(foe), mw.gameState.getP1PermanentRfp());
			assertTrue(mw.gameState.getP1BreakZone().isEmpty());
			assertEquals(foePower < 9000, mw.p2ForwardCards.contains(paine), "leaving at the same time as she does, at 9000");
		}
	}

	@Test
	void heinsShieldStopsOnlyTheOpponentsBreaks() {
		String text = "Hein cannot be broken by opposing Summons or abilities that don't deal damage.";
		for (String how : List.of("break", "own break", "damage")) {
			MainWindow mw = new MainWindow();
			CardData hein = dealt("Hein", "Ice", "Forward", 5, 8000, "Mage", "III", text);
			placeP2Forward(mw, hein);
			effectOf(mw, !how.startsWith("own"), g -> {
				if (how.equals("damage")) g.damageTarget(p2At(ForwardTarget.CardZone.FORWARD), 9000);
				else g.breakTarget(p2At(ForwardTarget.CardZone.FORWARD));
			});
			assertEquals(how.equals("break"), mw.p2ForwardCards.contains(hein), how);
		}
	}

	@Test
	void delusoryKnightShieldsACharacterOfAnyType() {
		for (String type : List.of("Forward", "Backup", "Monster")) {
			MainWindow mw = new MainWindow();
			CardData knight = dealt("Delusory Knight", "Earth", "Forward", 1, 3000, "Knight", "DFF", "Put Delusory Knight into the "
					+ "Break Zone: Choose 1 Job Manikin. It gains \"This Character cannot be broken.\" until the end of the turn.");
			CardData mate = dealt("Mate", "Earth", type, 2, type.equals("Backup") ? 0 : 5000, "Manikin", null, "");
			placeP2Forward(mw, knight);
			switch (type) {
				case "Forward" -> placeP2Forward(mw, mate);
				case "Backup"  -> placeBackup(mw, mate, false);
				default        -> placeP2Monster(mw, mate);
			}
			assertTrue(p2Uses(mw, knight, 0));
			effectOf(mw, true, g -> g.breakTarget(p2At(ForwardTarget.CardZone.valueOf(type.toUpperCase(java.util.Locale.ROOT)))));
			assertNotNull(mw.fieldSideOf(mate), type);
		}
	}

	@Test
	void kalmiaKeepsTheOpponentsStandingDecreaseOff() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Mate", "Fire", 2, 5000));
		placeP1Forward(mw, dealt("Tchakka", "Water", "Forward", 4, 8000, "Naakual", "XI",
				"The Forwards opponent controls lose 1000 power."));
		assertEquals(4000, mw.effectiveP2ForwardPower(0));
		placeBackup(mw, dealt("Kalmia", "Water", "Backup", 3, 0, "Illumian Doctor", "FFBE", "The power of Forwards you control cannot "
				+ "be decreased by your opponent's Summons or abilities."), false);
		assertEquals(5000, mw.effectiveP2ForwardPower(0));
		effectOf(mw, true, g -> g.reduceTarget(p2At(ForwardTarget.CardZone.FORWARD), 1000, EnumSet.noneOf(CardData.Trait.class)));
		assertEquals(5000, mw.effectiveP2ForwardPower(0));
		effectOf(mw, false, g -> g.reduceTarget(p2At(ForwardTarget.CardZone.FORWARD), 1000, EnumSet.noneOf(CardData.Trait.class)));
		assertEquals(4000, mw.effectiveP2ForwardPower(0), "her controller's own effects still do");
	}

	@Test
	void aMonsterActingAsAForwardLosesItsOwnPower() {
		MainWindow mw = new MainWindow();
		CardData mate = makeForward("Mate", "Fire", 2, 5000);
		placeP2Forward(mw, mate);
		CardData monster = placeP2Monster(mw, "Monster", true);
		effectOf(mw, true, g -> g.reduceTarget(p2At(ForwardTarget.CardZone.MONSTER), 1000, EnumSet.noneOf(CardData.Trait.class)));
		assertEquals(2000, mw.p2MonsterForwardPower(0));
		assertEquals(5000, mw.effectiveP2ForwardPower(0), "the Forward standing at the same place in its row keeps its power");
		effectOf(mw, true, g -> g.reduceTarget(p2At(ForwardTarget.CardZone.MONSTER), 2000, EnumSet.noneOf(CardData.Trait.class)));
		assertFalse(mw.p2MonsterCards.contains(monster), "at 0 power");
	}

	@Test
	void bartzGainsAJobHisForwardsHaveAndAnElementToHideFrom() {
		needsJobNames();
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Foe", "Water", 2, 5000));
		placeP2Forward(mw, dealt("Knight 1", "Fire", "Forward", 5, 5000, "Knight", null, ""));
		placeP2Forward(mw, dealt("Knight 2", "Fire", "Forward", 5, 5000, "Knight", null, ""));
		placeP2Forward(mw, dealt("Mage", "Fire", "Forward", 5, 5000, "Mage", null, ""));
		CardData bartz = dealt("Bartz", "Wind", "Forward", 2, 5000, "Wanderer/Warrior of Light", "V", BARTZ_TEXT);
		placeP2Forward(mw, bartz);
		resolveStack(mw);
		assertEquals(List.of("Wind", "Water"), mw.effectiveElements(bartz), "gained beside his own");
		assertEquals(9000, mw.effectiveP2ForwardPower(3));

		for (String element : List.of("Wind", "Water", "Fire")) {
			CardData bolt = makeSummon("Bolt", element, 1, "");
			assertEquals(!element.equals("Fire"), mw.isProtectedFromChoice(bartz, false, true, true, bolt), element);
			assertFalse(mw.isProtectedFromChoice(bartz, false, false, true, bolt), "his controller may still choose him");
			mw.currentSummonSource = bolt;
			mw.currentSummonSourceIsP1 = true;
			mw.currentResolutionIsSummon = true;
			TargetSpec spec = ActionResolver.targetSpec("Choose 1 Forward of cost 2 opponent controls. Deal it 1000 damage.", bolt);
			assertEquals(element.equals("Fire") ? 1 : 0,
					((GameContextImpl) mw.buildGameContext(true)).eligibleCharacters(spec).size(), element);
			mw.currentSummonSource = null;
			mw.currentResolutionIsSummon = false;
		}
	}

	@Test
	void everyCardMilledHasToBeOfTheElement() {
		String entry = "When %1$s enters the field, put the top %2$d cards of your deck into the Break Zone. When you do so, choose "
				+ "up to 1 Forward. If all the cards put into the Break Zone are of Fire Element, deal it %3$d damage.";
		for (String last : List.of("Fire", "Fire/Ice", "Ice")) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Foe", "Fire", 5, 10000));
			stackP2Deck(mw, makeForward("A", "Fire", 1, 1000), makeForward("B", "Fire", 1, 1000), makeForward("C", last, 1, 1000),
					makeForward("D", "Ice", 1, 1000));
			placeP2Forward(mw, dealt("Ignacio", "Fire", "Forward", 4, 8000, null, null, String.format(entry, "Ignacio", 3, 9000)));
			resolveStack(mw);
			assertEquals(last.equals("Ice") ? 0 : 9000, mw.p1ForwardDamage.get(0), last);
			assertEquals(3, mw.gameState.getP2BreakZone().size());
		}
	}

	@Test
	void ahrimanLeavesMultiElementForwardsAlone() {
		MainWindow mw = new MainWindow();
		CardData multi = makeForward("Multi", "Fire/Ice", 6, 10000), mono = makeForward("Mono", "Fire", 1, 1000);
		placeP1Forward(mw, multi);
		placeP1Forward(mw, mono);
		placeP2Monster(mw, dealt("Ahriman", "Earth", "Monster", 4, 8000, "Ahriman", "III",
				"When Ahriman enters the field, choose 1 Forward other than Multi-Element. Break it."));
		resolveStack(mw);
		assertEquals(List.of(multi), mw.p1ForwardCards);
	}

	@Test
	void anActingForwardsAttackCountsAsAForwards() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Foe", "Fire", 5, 9000));
		CardData dragon = dealt("Two-Headed Dragon", "Fire", "Monster", 4, 9000, "Dragon", "III",
				"When a Fire Forward you control attacks, choose 1 Forward opponent controls. Deal it 4000 damage.");
		placeP2Monster(mw, dragon);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(dragon, false);
		resolveStack(mw);
		assertEquals(0, mw.p1ForwardDamage.get(0), "no Forward yet");
		mw.p2MonsterTempForwardPower.put(dragon, 9000);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(dragon, false);
		resolveStack(mw);
		assertEquals(4000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void ignisAnswersHisOwnAttackAndNoctiss() {
		for (String who : List.of("Ignis", "Noctis", "Gladiolus")) {
			MainWindow mw = new MainWindow();
			placeP2Forward(mw, dealt("Ignis", "Wind", "Forward", 4, 8000, "Retainer", "XV",
					"When Ignis or a Card Name Noctis you control attacks, activate all the Characters you control."));
			placeP2Forward(mw, dealt("Noctis", "Wind", "Forward", 4, 7000, null, "XV", ""));
			placeP2Forward(mw, dealt("Gladiolus", "Earth", "Forward", 5, 9000, null, "XV", ""));
			placeBackup(mw, makePlainBackup("Dulled", "Wind", 1), false);
			mw.p2BackupStates[0] = CardState.DULL;
			CardData attacker = mw.p2ForwardCards.stream().filter(c -> c.name().equals(who)).findFirst().orElseThrow();
			mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(attacker, false);
			resolveStack(mw);
			assertEquals(who.equals("Gladiolus") ? CardState.DULL : CardState.ACTIVE, mw.p2BackupStates[0], who);
		}
	}

	@Test
	void cloudStrengthensTheCategoryViiForwardThatBlocks() {
		MainWindow mw = new MainWindow();
		CardData tifa = dealt("Tifa", "Fire", "Forward", 2, 5000, null, "VII", ""), other = makeForward("Other", "Fire", 2, 5000);
		placeP2Forward(mw, tifa);
		placeP2Forward(mw, other);
		placeP2Forward(mw, dealt("Cloud", "Fire", "Forward", 5, 9000, null, "VII",
				"When a Category VII Forward you control blocks, it gains +1000 power until the end of the turn."));
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBlock(other, false);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBlock(tifa, false);
		resolveStack(mw);
		assertEquals(6000, mw.effectiveP2ForwardPower(0));
		assertEquals(5000, mw.effectiveP2ForwardPower(1));
		assertEquals(9000, mw.effectiveP2ForwardPower(2));
	}

	@Test
	void phantasmalGirlPaysToSaveAManikin() {
		for (String job : List.of("Manikin", "Knight")) {
			MainWindow mw = new MainWindow();
			placeP2Forward(mw, dealt("Phantasmal Girl", "Ice", "Forward", 2, 5000, "Manikin", "DFF", "When 1 or more Job Manikin "
					+ "Forwards you control are chosen by your opponent's Summons or abilities, you may pay 《2》. When you do so, "
					+ "cancel their effects."));
			placeP2Forward(mw, dealt("Mate", "Ice", "Forward", 5, 9000, job, null, ""));
			activeP2Backups(mw, "Ice", 2);
			String text = "Choose 1 Forward of cost 5 opponent controls. Deal it 4000 damage.";
			CardData bolt = makeSummon("Bolt", "Lightning", 3, text);
			mw.currentSummonSource = bolt;
			mw.currentSummonSourceIsP1 = true;
			mw.currentResolutionIsSummon = true;
			try {
				ActionResolver.parse(text, bolt).accept(mw.buildGameContext(true));
			} finally {
				mw.currentSummonSource = null;
				mw.currentResolutionIsSummon = false;
			}
			boolean manikin = job.equals("Manikin");
			assertEquals(manikin ? 0 : 4000, mw.p2ForwardDamage.get(1), job);
			assertEquals(manikin ? CardState.DULL : CardState.ACTIVE, mw.p2BackupStates[0], job);
		}
	}

	@Test
	void alhanalemCatchesAWarpArrivalOfTheOpponents() {
		for (boolean cast : new boolean[] {false, true}) {
			MainWindow mw = p2MainPhase();
			CardData mage = dealt("Alhanalem", "Ice", "Backup", 2, 0, "Mage", "FFCC", "《Dull》, put Alhanalem into the Break Zone: "
					+ "During this turn, if a Character enters the field by your opponent's Summons or abilities, remove it from the "
					+ "game instead.");
			placeBackup(mw, mage, false);
			assertTrue(p2Uses(mw, mage, 0));
			CardData arrival = makeForward("Arrival", "Fire", 3, 7000);
			mw.gameState.getIdentity().put(arrival, true);
			mw.lastCardWasCast = cast;
			if (cast) mw.placeCardInForwardZone(arrival); else mw.resolveWarpCard(arrival, true);
			mw.lastCardWasCast = false;
			assertEquals(cast ? List.of(arrival) : List.of(), mw.p1ForwardCards);
			assertEquals(cast ? List.of() : List.of(arrival), mw.gameState.getP1PermanentRfp());
		}
	}

	@Test
	void melvienWarpsHimselfOnceRemoved() {
		MainWindow mw = new MainWindow();
		CardData melvien = dealt("Melvien", "Ice/Wind", "Forward", 4, 8000, "Minister of Finance", "XI", "Warp 1 -- 《Ice》《Wind》[[br]]"
				+ "When Melvien is put from the field into the Break Zone, you may remove Melvien from the game. When you do so, place "
				+ "2 Warp Counters on Melvien.");
		placeP2Forward(mw, melvien);
		mw.breakP2Forward(0);
		resolveStack(mw);
		assertEquals(1, mw.gameState.getP2WarpZone().size());
		assertSame(melvien, mw.gameState.getP2WarpZone().get(0).card);
		assertEquals(2, mw.gameState.getP2WarpZone().get(0).counters);
		assertFalse(mw.gameState.getP2PermanentRfp().contains(melvien), "in one place only");
	}

	@Test
	void theCpuAimsEachHalfOfAFormerLatterChoiceAtItsOwnSide() {
		for (int i = 0; i < 6; i++) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Foe", "Fire", 5, 9000));
			placeP2Forward(mw, dealt("Sonon", "Earth/Lightning", "Forward", 4, 8000, "Warrior", "VII", "When Sonon enters the field, "
					+ "choose 1 Forward and up to 1 other Forward. Until the end of the turn, the former gains +5000 power and the "
					+ "latter loses 5000 power."));
			resolveStack(mw);
			assertEquals(13000, mw.effectiveP2ForwardPower(0));
			assertEquals(4000, mw.effectiveP1ForwardPower(0));
		}
	}

	@Test
	void theCpuTakesPowerFromTheForwardItBreaks() {
		for (int i = 0; i < 6; i++) {
			MainWindow mw = new MainWindow();
			CardData small = makeForward("Small", "Fire", 3, 4000), big = makeForward("Big", "Fire", 5, 7000);
			placeP1Forward(mw, small);
			placeP1Forward(mw, big);
			placeP2Forward(mw, dealt("Rune Fencer", "Water", "Forward", 4, 8000, "Standard Unit", "XI",
					"When Rune Fencer enters the field, choose 1 Forward. It loses 4000 power until the end of the turn."));
			resolveStack(mw);
			assertEquals(List.of(big), mw.p1ForwardCards);
		}
	}

	@Test
	void theCpuReadiesItselfWhenTheOpponentHasNoHandToReveal() {
		for (boolean hand : new boolean[] {false, true}) {
			MainWindow mw = new MainWindow();
			CardData held = makeForward("Held", "Fire", 2, 5000);
			mw.gameState.getP1Hand().clear();
			if (hand) { mw.gameState.getIdentity().put(held, true); mw.gameState.getP1Hand().add(held); }
			placeP2Forward(mw, dealt("Maria", "Ice/Wind", "Forward", 2, 6000, "Warrior/Rebel", "DFF", "When Maria is put from the field "
					+ "into the Break Zone, select 1 of the 2 following actions.[[br]]\"Your opponent reveals their hand. Select 1 card "
					+ "from their hand. Your opponent discards this card.\"[[br]]\"Activate all the Characters you control.\""));
			placeBackup(mw, makePlainBackup("Dulled", "Wind", 1), false);
			mw.p2BackupStates[0] = CardState.DULL;
			mw.breakP2Forward(0);
			resolveStack(mw);
			assertEquals(hand ? CardState.DULL : CardState.ACTIVE, mw.p2BackupStates[0]);
			assertTrue(mw.gameState.getP1Hand().isEmpty());
		}
	}
}
