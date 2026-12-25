package shufflingway;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import shufflingway.ComputerPlayer.Fighter;

/**
 * {@link CombatTrick}: which wordings read as a trick the CPU may fight a battle with on P1's turn,
 * and {@link ComputerPlayer#battle}, the outcome it weighs one by.
 */
class CombatTrickTest {

	@Test
	void powerAndFirstStrikeAreReadInEitherOrderOfClauses() {
		CombatTrick plain = CombatTrick.of("Choose 1 Forward. It gains +2000 power until the end of the turn.");
		assertEquals(new CombatTrick("Choose 1 Forward.", 2000, false, false, false), plain);
		// 2-019R Belias: Haste rides along; the draw after it costs nothing.
		CombatTrick belias = CombatTrick.of("[[ex]]EX BURST[[/]] Choose 1 Forward. Until the end of the turn, it gains "
				+ "+1000 power, Haste and First Strike. Draw 1 card.");
		assertEquals(1000, belias.power());
		assertTrue(belias.firstStrike());
		// 19-073C Kain's arrival.
		CombatTrick kain = CombatTrick.of("choose 1 Forward. It gains First Strike until the end of the turn.");
		assertTrue(kain.firstStrike());
		assertEquals(0, kain.power());
	}

	@Test
	void aBoostACardGivesItselfIsReadByItsName() {
		// 1-020R Fang, 1-113C Delita, and a granted ability's "this Forward".
		CombatTrick fang = CombatTrick.ofSelf("Fang gains First Strike until the end of the turn.", "Fang");
		assertTrue(fang.firstStrike());
		assertNull(fang.subject());
		assertEquals(2000, CombatTrick.ofSelf("Delita gains +2000 power until the end of the turn.", "Delita").power());
		assertEquals(3000, CombatTrick.ofSelf("Until the end of the turn, this Forward gains +3000 power.", "Zack").power());
		assertEquals(2000, CombatTrick.ofSelf("Dragoon gains +2000 power until the end of the turn. You can only use this ability once per turn.",
				"Dragoon").power(), "when it can be used is asked elsewhere");
	}

	@Test
	void aSelfBoostItCannotCountOrThatNamesAnotherCardIsNone() {
		// 16-002H Ace: a rate, not an amount.
		assertNull(CombatTrick.ofSelf("Ace gains +1000 power for each different Element among Characters you control "
				+ "until the end of the turn.", "Ace"));
		// 13-079L Behemoth K: a second sentence this does not read.
		assertNull(CombatTrick.ofSelf("Behemoth K gains +3000 power until the end of the turn. Behemoth K deals your "
				+ "opponent 1 point of damage.", "Behemoth K"));
		assertNull(CombatTrick.ofSelf("Delita gains +2000 power until the end of the turn.", "Ramza"));
	}

	@Test
	void shieldsAreReadAndATrickThatDullsItsForwardSaysSo() {
		CombatTrick siren = CombatTrick.of("[[ex]]EX BURST[[/]] Choose 1 Forward. During this turn, the next damage dealt "
				+ "to it becomes 0 instead. Draw 1 card.");
		assertTrue(siren.shield());
		assertFalse(siren.dulls());
		CombatTrick titan = CombatTrick.of("Choose 1 Forward you control. Dull it. It cannot be broken this turn.");
		assertTrue(titan.shield());
		assertTrue(titan.dulls(), "no use to a Forward that has yet to block");
		assertTrue(titan.unbreakable());
	}

	@Test
	void aShieldAgainstPartOfTheNextDamageSaysHowMuch() {
		// 2-144C Rosa, 6-114C Templar, 13-041C White Mage.
		for (String shield : new String[] {"Reduce the next damage dealt to it this turn by 2000.",
				"During this turn, the next damage dealt to it is reduced by 2000 instead.",
				"During this turn, the next damage dealt to it is reduced by 2000 instead. You can only use this ability once per turn."}) {
			CombatTrick trick = CombatTrick.of("Choose 1 Forward. " + shield);
			assertEquals(2000, trick.reduces(), shield);
			assertFalse(trick.shield(), shield);
		}
		// 21-080R Runda's stops no damage a battle deals.
		assertNull(CombatTrick.of("Choose 1 Forward you control. During this turn, the next damage dealt to it by Summons or abilities is "
				+ "reduced by 3000 instead."));
	}

	@Test
	void aShieldACardPutsOnItselfIsReadForThatCardAlone() {
		// 7-077L Noctis, 3-051R Eight, 11-107C Izayoi.
		assertTrue(Protection.of("During this turn, the next damage dealt to Noctis becomes 0 instead.", "Noctis").inBattle().shield());
		assertTrue(Protection.of("During this turn, Eight cannot be chosen by your opponent's Summons or abilities and the next "
				+ "damage dealt to him becomes 0 instead.", "Eight").inBattle().shield());
		assertEquals(2000, Protection.of("During this turn, the next damage dealt to Izayoi is reduced by 2000 instead.", "Izayoi")
				.inBattle().reduces());
		assertNull(Protection.of("During this turn, the next damage dealt to Noctis becomes 0 instead.", "Prompto"));
		// 16-082H Mont Leonis's stops none from a battle.
		Protection montLeonis = Protection.of("During this turn, the next damage dealt to Mont Leonis by a Summon or an ability, "
				+ "becomes 0 instead.", "Mont Leonis");
		assertNull(montLeonis.inBattle());
		assertEquals(0, montLeonis.leftOf(9000, 1, true, 7000));
	}

	@Test
	void aGrantOfCannotBeBrokenIsAShieldWithWhateverPowerComesWithIt() {
		// 11-066C Antlion, as his ability is on the Stack: where it is used from is no part of the trick.
		CombatTrick antlion = CombatTrick.of("Choose 1 Forward you control. Dull it. Until the end of the turn, it gains +2000 power "
				+ "and \"This Forward cannot be broken.\" You can only use this ability if Antlion is in your hand.");
		assertEquals(new CombatTrick("Choose 1 Forward you control.", 2000, false, true, true, true), antlion);
		// 21-009C Warrior, 14-009R Gabranth, 25-056L Wol, 11-139S Aerith's first option.
		CombatTrick warrior = CombatTrick.of("Choose 1 Job Warrior Forward or Card Name Warrior Forward you control. Dull it and it "
				+ "gains \"This Forward cannot be broken.\" until the end of the turn.");
		assertTrue(warrior.unbreakable() && warrior.dulls());
		CombatTrick gabranth = CombatTrick.of("Choose 1 Forward. It gains \"This Forward cannot be broken.\" until the end of the turn.");
		assertEquals(new CombatTrick("Choose 1 Forward.", 0, false, true, false, true), gabranth);
		assertTrue(CombatTrick.of("Choose 1 Earth Forward you control. Dull it. Until the end of the turn, it gains "
				+ "\"This Forward cannot be broken.\"").unbreakable());
		assertTrue(CombatTrick.of("Choose 1 Category VII Forward you control. Dull it. It gains 'This Forward cannot be broken' "
				+ "until the end of the turn.").unbreakable());
		// 7-081C Flan.
		assertEquals(1000, CombatTrick.of("Choose 1 blocking Forward. It gains +1000 power until the end of the turn. You can only "
				+ "use this ability if Flan is in your hand.").power());
	}

	@Test
	void aGrantItDoesNotWhollyReadIsNoTrick() {
		assertNull(CombatTrick.of("Choose 1 Forward you control. Dull it. Until the end of the turn, it gains \"This Forward cannot be "
				+ "broken.\" and \"This Forward cannot be chosen by your opponent's Summons or abilities.\""));
		assertNull(CombatTrick.of("Choose 1 Forward. It gains \"This Forward cannot be broken.\" until the end of the turn. Break it at "
				+ "the end of the turn."));
	}

	@Test
	void aBoostToEveryForwardOfItsOwnHasNoChoice() {
		CombatTrick carbuncle = CombatTrick.of("[[ex]]EX BURST[[/]] All the Forwards you control gain +2000 power until "
				+ "the end of the turn. If all the Backups you control have Earth Element, draw 1 card.");
		assertNull(carbuncle.subject());
		assertEquals(2000, carbuncle.power());
	}

	@Test
	void anythingNotWhollyUnderstoodIsNoTrick() {
		assertNull(CombatTrick.of("Choose 1 Forward. It gains +2000 power until the end of the turn. If it is blocking, "
				+ "it gains +4000 power until the end of the turn instead."), "1-106C Golem: a sentence this does not read");
		assertNull(CombatTrick.of("choose 1 Forward other than Mid you control. Until the end of the turn, it gains "
				+ "+1000 power and \"This Forward cannot be blocked.\""), "13-050R Mid: a quoted grant");
		assertNull(CombatTrick.of("Choose 1 Forward opponent controls. It gains +2000 power until the end of the turn."),
				"aimed at the opponent's Forward");
		assertNull(CombatTrick.of("choose 1 Forward. During this turn, the next damage dealt to it by your opponent's "
				+ "Summons or abilities becomes 0 instead."), "22-001R Auron: no shield against battle damage");
		assertNull(CombatTrick.of("Choose 1 Forward. Deal it 7000 damage."), "removal, not a trick");
		assertNull(CombatTrick.of(null));
	}

	private static Fighter f(int power, int damage, boolean firstStrike, boolean shielded) {
		return new Fighter(power, damage, firstStrike, shielded);
	}

	@Test
	void aBattleIsWeighedByPowerFirstStrikeAndShields() {
		assertArrayEquals(new boolean[] { false, false }, ComputerPlayer.battle(f(7000, 0, false, false), f(7000, 0, false, false)),
				"equal power: both break");
		assertArrayEquals(new boolean[] { true, false }, ComputerPlayer.battle(f(9000, 0, false, false), f(7000, 0, false, false)));
		assertArrayEquals(new boolean[] { true, false }, ComputerPlayer.battle(f(7000, 0, true, false), f(7000, 0, false, false)),
				"First Strike breaks it before it strikes back");
		assertArrayEquals(new boolean[] { false, true }, ComputerPlayer.battle(f(5000, 0, true, false), f(7000, 0, false, false)),
				"too weak to break it first: it strikes back");
		assertArrayEquals(new boolean[] { true, true }, ComputerPlayer.battle(f(5000, 0, false, true), f(7000, 0, false, false)),
				"a shield keeps it whole, and 5000 does not break 7000");
		assertArrayEquals(new boolean[] { true, false }, ComputerPlayer.battle(f(9000, 0, false, false), f(7000, 2000, true, false)),
				"their First Strike does not break it, so its 9000 lands");
		assertArrayEquals(new boolean[] { false, true }, ComputerPlayer.battle(f(7000, 0, false, false), f(7000, 0, true, false)),
				"equal power, but theirs strikes first");
	}

	@Test
	void aShieldKeepsTheirForwardWholeToo() {
		assertArrayEquals(new boolean[] { true, true }, ComputerPlayer.battle(f(9000, 0, false, false), f(5000, 0, false, true)),
				"9000 does not break a Forward that cannot be broken");
		assertArrayEquals(new boolean[] { false, true }, ComputerPlayer.battle(f(5000, 0, true, false), f(5000, 0, false, true)),
				"First Strike breaks nothing it cannot break, and the blow comes back");
	}

	@Test
	void aFighterIsWeakenedByDamagePowerLossOrABreak() {
		Fighter blocker = f(7000, 1000, false, false);
		assertEquals(4000, blocker.weakenedBy(new Removal(Removal.Kind.DAMAGE, 3000)).damage());
		assertEquals(4000, blocker.weakenedBy(new Removal(Removal.Kind.POWER_LOSS, 3000)).power());
		assertFalse(blocker.weakenedBy(new Removal(Removal.Kind.DAMAGE, 3000)).gone());
		assertTrue(blocker.weakenedBy(new Removal(Removal.Kind.DAMAGE, 6000)).gone());
		assertTrue(blocker.weakenedBy(new Removal(Removal.Kind.BREAK, 0)).gone());

		Fighter wall = f(7000, 0, false, true);
		assertFalse(wall.weakenedBy(new Removal(Removal.Kind.BREAK, 0)).gone(), "it cannot be broken");
		assertFalse(wall.weakenedBy(new Removal(Removal.Kind.DAMAGE, 9000)).gone());
		assertTrue(wall.weakenedBy(new Removal(Removal.Kind.POWER_LOSS, 7000)).gone(), "no power left: into the Break Zone all the same");
	}

	@Test
	void aBreakGatedOnTheChosenCardsCostIsARemovalWhenTheGateCanBeCounted() {
		// 25-078H Seven's Sadistic Spikes. Which Forwards it reaches is ComputerPlayer.choiceReaches's
		// to say; the reading only has to know it is a break.
		assertEquals(new Removal(Removal.Kind.BREAK, 0), Removal.of("Choose 1 Forward. If its cost is equal "
				+ "to or less than the number of Job Class Zero Cadet you control, break it."));
		// A count the resolver refuses resolves as unread, so it breaks nothing and is no removal.
		assertNull(Removal.of("Choose 1 Forward. If its cost is equal to or less than the number of "
				+ "Job Class Zero Cadet or Job Ninja you control, break it."));
		// 28-080C Gurdy breaks itself too, which the resolver does not read: not a plain break.
		assertNull(Removal.of("Choose 1 Forward opponent controls. If its cost is equal to or less than "
				+ "the number of Category MBM Characters you control, break it and Gurdy."));
	}

	@Test
	void damageTurnedOntoAnOpposingForwardIsATrick() {
		// 22-037R Alexander.
		CombatTrick alexander = CombatTrick.of("Choose 1 Forward you control and 1 Forward opponent controls. During this "
				+ "turn, the next damage dealt to the former is dealt to the latter instead. If the CP paid to cast Alexander "
				+ "was only produced by Backups, also draw 1 card.");
		assertTrue(alexander.turns());
		assertEquals("Choose 1 Forward you control.", alexander.subject());
		assertArrayEquals(new boolean[] { true, false }, ComputerPlayer.battle(f(1000, 0, false, false).with(alexander),
				f(9000, 0, true, false)));
		assertArrayEquals(new boolean[] { false, true }, ComputerPlayer.battle(f(1000, 0, false, false).with(alexander),
				f(9000, 0, false, false).with(alexander)), "each undoes the other");
		// 8-121C Paladin's: the latter is his own side's.
		assertNull(CombatTrick.of("Choose 1 Forward you control and 1 other Forward you control. During this turn, the "
				+ "next damage dealt to the former is received by the latter instead."));
	}
}
