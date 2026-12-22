package shufflingway;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

import shufflingway.ComputerPlayer.Fighter;

/** {@link CombatMath}: the worst a block on a party can do, and whether a turn's attacks force lethal. */
class CombatMathTest {

	private static Fighter f(int power) { return new Fighter(power, 0, false, false); }
	private static Fighter firstStrike(int power) { return new Fighter(power, 0, true, false); }

	private static boolean[][] everyoneBlocks(int attackers, int blockers) {
		boolean[][] can = new boolean[attackers][blockers];
		for (boolean[] row : can) java.util.Arrays.fill(row, true);
		return can;
	}

	// ---- Party blocks ---------------------------------------------------------------------

	@Test
	void aPartyThatTradesOneMemberForItsBlockerIsNoLoss() {
		// 10000 breaks the 8000; its 8000 breaks one 5000, not both. 2 for 4.
		assertNull(CombatMath.partyLoss(List.of(f(5000), f(5000)), new int[] { 2, 2 }, f(8000), 4));
	}

	@Test
	void aBlockerThePartyCannotBreakBreaksItsMembers() {
		CombatMath.PartyLoss loss = CombatMath.partyLoss(List.of(f(3000), f(3000)), new int[] { 2, 2 }, f(8000), 4);
		assertEquals(List.of(0, 1), loss.broken());
		assertTrue(loss.blockerSurvives());
	}

	@Test
	void aTradeThatCostsThePartyTheDearerCardIsALoss() {
		CombatMath.PartyLoss loss = CombatMath.partyLoss(List.of(f(5000), f(5000)), new int[] { 5, 5 }, f(8000), 2);
		assertEquals(1, loss.broken().size());
		assertFalse(loss.blockerSurvives());
	}

	@Test
	void aFirstStrikeBlockerBreaksAMemberBeforeTheRestCanBreakIt() {
		// The 8000 strikes first, breaks one 5000, and the 5000 left cannot break it.
		CombatMath.PartyLoss loss = CombatMath.partyLoss(List.of(f(5000), f(5000)), new int[] { 2, 2 }, firstStrike(8000), 4);
		assertTrue(loss.blockerSurvives());
	}

	@Test
	void aPartyWithFirstStrikeThroughoutTakesNothingFromABlockerItBreaks() {
		assertNull(CombatMath.partyLoss(List.of(firstStrike(5000), firstStrike(5000)), new int[] { 5, 5 }, f(8000), 2));
	}

	@Test
	void aMemberThatCannotBeBrokenCannotBeLost() {
		Fighter wall = new Fighter(3000, 0, false, true);
		assertNull(CombatMath.partyLoss(List.of(wall, f(6000)), new int[] { 2, 2 }, f(5000), 3),
				"the 6000 is past the 5000's reach, and the Wall cannot be broken");
	}

	@Test
	void aFirstStrikePartyIsStillStruckBackWhenACoverTakesItsBlow() {
		// The 10000 breaks the cover, not the 8000 blocker, which then breaks a 5-cost member for it.
		List<Fighter> party = List.of(firstStrike(5000), firstStrike(5000));
		CombatMath.PartyLoss loss = CombatMath.partyLoss(party, new int[] { 5, 5 }, f(8000).coveredBy(f(9000)), 3);
		assertEquals(1, loss.broken().size());
		assertFalse(loss.blockerSurvives(), "its side lost the cover");
	}

	@Test
	void breakingACoverOutsideThePartyLeavesTheWholePartyToStrike() {
		// A First Strike 8000 breaks the 7000 cover; both members still deal their 10000.
		CombatMath.PartyLoss loss = CombatMath.partyLoss(List.of(f(5000).coveredBy(f(7000)), f(5000).coveredBy(f(7000))),
				List.of(new CombatMath.Breakable(f(7000), 6, -1)), firstStrike(8000), 4);
		assertEquals(List.of(0), loss.broken());
		assertFalse(loss.blockerSurvives());
	}

	@Test
	void aCoveredFighterStrikesBackAtAFirstStrikeAndItsSideLosesTheCover() {
		assertArrayEquals(new boolean[] { false, false },
				ComputerPlayer.battle(f(6000).coveredBy(f(5000)), firstStrike(6000)));
		assertArrayEquals(new boolean[] { true, false },
				ComputerPlayer.battle(f(6000).coveredBy(f(9000)), firstStrike(6000)));
	}

	// ---- Lethal ---------------------------------------------------------------------------

	@Test
	void oneCoverSharesTheDamageOfEveryBlockerItCovers() {
		// Two 2000 blockers behind a 9000 that cannot block: it takes 5000 once, and the second breaks it;
		// the third and fourth break the blockers, and the fifth is unblocked.
		List<Fighter> blockers = List.of(f(2000), f(2000), f(9000));
		int[] cover = { 2, 2, -1 };
		for (int attacks = 4; attacks <= 5; attacks++) {
			boolean[][] can = new boolean[attacks][3];
			for (boolean[] row : can) { row[0] = true; row[1] = true; }
			int a = CombatMath.lethalOpener(Collections.nCopies(attacks, f(5000)), blockers, can, cover, 1);
			assertEquals(attacks == 5, a >= 0, attacks + " attacks");
		}
	}

	@Test
	void threeAttackersWearDownTheOneBlockerThatBeatsEachOfThem() {
		// One hit from losing, P1 must block all three: 5000 leaves the 8000 on 3000, the second breaks it.
		assertTrue(CombatMath.lethalOpener(List.of(f(5000), f(5000), f(5000)), List.of(f(8000)), everyoneBlocks(3, 1), 1) >= 0);
	}

	@Test
	void twoAttackersAgainstThatBlockerAreNotEnough() {
		assertEquals(-1, CombatMath.lethalOpener(List.of(f(5000), f(5000)), List.of(f(8000)), everyoneBlocks(2, 1), 1));
	}

	@Test
	void aHitToSpareIsTakenRatherThanAFightLost() {
		// Two hits short, P1 takes the first and blocks the second.
		assertEquals(-1, CombatMath.lethalOpener(List.of(f(5000), f(5000)), List.of(f(8000)), everyoneBlocks(2, 1), 2));
	}

	@Test
	void withNothingToBlockEveryAttackLands() {
		assertEquals(0, CombatMath.lethalOpener(List.of(f(5000), f(5000)), List.of(), new boolean[2][0], 2));
		assertEquals(-1, CombatMath.lethalOpener(List.of(f(5000)), List.of(), new boolean[1][0], 2), "one attack, two hits short");
	}

	@Test
	void anAttackerItsBlockerMayNotBlockGetsThrough() {
		boolean[][] can = { { false } };
		assertEquals(0, CombatMath.lethalOpener(List.of(f(1000)), List.of(f(9000)), can, 1));
	}

	@Test
	void chipDamageFromAttackersOfAnySizeAddsUp() {
		// 3000 and 6000 together break the 8000 however they are blocked, and the 1000 then lands.
		assertTrue(CombatMath.lethalOpener(List.of(f(3000), f(6000), f(1000)), List.of(f(8000)), everyoneBlocks(3, 1), 1) >= 0);
		assertEquals(-1, CombatMath.lethalOpener(List.of(f(3000), f(4000), f(1000)), List.of(f(8000)), everyoneBlocks(3, 1), 1),
				"7000 between them leaves it standing for the 1000");
	}

	@Test
	void damageCarriedFromAnEarlierBlockCounts() {
		Fighter afterOne = CombatMath.afterBlocking(f(5000), f(8000));
		assertEquals(5000, afterOne.damage());
		assertNull(CombatMath.afterBlocking(f(5000), afterOne), "5000 more breaks it");
		assertEquals(0, CombatMath.afterBlocking(f(5000), firstStrike(8000)).damage(), "broken first, it deals nothing");
	}

	// ---- Damage dealt back to the other side (22-037R Alexander) ----------------------------

	private static Fighter turned(int power) { return f(power).turnedOnto(Fighter.FOE); }

	@Test
	void damageTurnedBackBreaksTheFighterDealingIt() {
		assertArrayEquals(new boolean[] { false, true }, ComputerPlayer.battle(f(9000), turned(1000)));
		assertArrayEquals(new boolean[] { true, false }, ComputerPlayer.battle(turned(1000), firstStrike(9000)),
				"struck first, and by its own blow");
		assertArrayEquals(new boolean[] { false, true }, ComputerPlayer.battle(f(9000).coveredBy(f(9500)), turned(1000)),
				"9000 and 1000 are both dealt to its cover");
		assertArrayEquals(new boolean[] { true, true }, ComputerPlayer.battle(f(9000).coveredBy(f(11000)), turned(1000)));
	}

	@Test
	void damageTurnedOntoAThirdCardIsALossToTheSideDealingIt() {
		assertArrayEquals(new boolean[] { false, true }, ComputerPlayer.battle(f(9000), f(1000).turnedOnto(f(8000))));
		assertArrayEquals(new boolean[] { true, true }, ComputerPlayer.battle(f(9000), f(1000).turnedOnto(f(10000))));
	}

	@Test
	void aPartysBlowTurnedBackBreaksTheMemberItLandsOn() {
		// 10000 comes back on the first 6000; the blocker's own 5000 breaks nothing, with or without it.
		List<Fighter> party = List.of(f(6000), f(4000).coveredBy(f(20000)));
		List<CombatMath.Breakable> breakable = List.of(new CombatMath.Breakable(f(6000), 3, 0));
		assertNull(CombatMath.partyLoss(party, breakable, f(5000), 3));
		CombatMath.PartyLoss loss = CombatMath.partyLoss(party, breakable, turned(5000), 3, 0);
		assertEquals(List.of(0), loss.broken());
		assertTrue(loss.blockerSurvives());
	}

	@Test
	void aBlockerWhoseNextDamageGoesElsewhereStopsOneAttackMore() {
		// Three attacks break through the 4000; spared the first, it stops the second as well.
		Fighter guard = f(4000);
		assertTrue(CombatMath.lethalOpener(List.of(f(5000), f(5000)), List.of(guard), everyoneBlocks(2, 1), 1) >= 0);
		assertEquals(-1, CombatMath.lethalOpener(List.of(f(5000), f(5000)), List.of(guard.turnedOnto(f(9000))),
				everyoneBlocks(2, 1), 1));
		assertTrue(CombatMath.lethalOpener(List.of(f(5000), f(5000), f(5000)), List.of(guard.turnedOnto(f(9000))),
				everyoneBlocks(3, 1), 1) >= 0);
	}
}
