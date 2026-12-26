package shufflingway.tutorial;

import static shufflingway.tutorial.TutorialGame.NO_BLOCK;
import static shufflingway.tutorial.TutorialStep.ask;
import static shufflingway.tutorial.TutorialStep.pay;
import static shufflingway.tutorial.TutorialStep.tell;
import static shufflingway.tutorial.TutorialStep.watch;

import java.util.List;

import shufflingway.GameState;

/**
 * What the tutorial teaches: its topics, in the order of its contents list. To add, drop, merge or
 * reorder topics, change {@link #all}; nothing else counts or names them.
 *
 * <p>The topics tell one game. Each deals its own board so it can be started alone, and that board is
 * the one the topic before it leaves behind, so that played in order nothing jumps. A step names cards
 * by the name printed on them and must point only at cards its board holds at that moment.
 */
final class TutorialTopics {

	// The player's cards, all from the [VII] starter's Elements.
	private static final String SQUIRE     = "1-025C";   // Forward, 2 CP, 5000
	private static final String SAMURAI    = "1-014C";   // Forward, 3 CP, 6000, Brave
	private static final String BLACK_BELT = "1-099C";   // Earth Forward, 4 CP, 8000
	private static final String TIFA       = "1-189S";   // Forward, 4 CP, 8000
	private static final String CLOUD      = "1-187S";   // Forward, 6 CP
	private static final String BLACK_MAGE = "1-010C";   // Backup, 2 CP
	private static final String EVOKER     = "1-011C";   // Backup, 1 CP
	private static final String IFRIT      = "1-004C";   // Summon, 1 CP

	// The CPU's: Water and Wind.
	private static final String CPU_EVOKER    = "1-068C";   // Backup, 1 CP
	private static final String CPU_KNIGHT    = "1-166C";   // Forward, 1 CP, 3000
	private static final String CPU_GEOMANCER = "1-168C";   // Forward, 3 CP, 6000
	private static final String CPU_VIKING    = "1-167C";   // Forward, 2 CP, 1000
	private static final String CPU_ARCHER    = "1-087C";   // Forward, 1 CP, 3000

	/** What the decks hold under the cards a topic draws. No EX Bursts, which would go off as damage. */
	private static final List<String> YOUR_DECK = List.of(SQUIRE, SAMURAI, BLACK_BELT, EVOKER);
	private static final List<String> CPU_DECK  = List.of(CPU_ARCHER, CPU_VIKING, CPU_EVOKER, CPU_GEOMANCER);

	private final TutorialBoard on;

	TutorialTopics(TutorialBoard board) { this.on = board; }

	List<TutorialTopic> all() {
		return List.of(payingWithCp(), playingBackups(), attacking());
	}

	private TutorialTopic payingWithCp() {
		return new TutorialTopic("Paying with CP",
				TutorialStage.onTurn(1).decks(YOUR_DECK, CPU_DECK)
						.hand(SQUIRE, IFRIT, BLACK_MAGE, CLOUD, SAMURAI, BLACK_BELT)
						.draws(EVOKER, TIFA)
						.cpuHand(CPU_EVOKER, CPU_KNIGHT, CPU_GEOMANCER, CPU_VIKING, CPU_ARCHER)
						.cpuDraws(CPU_ARCHER, CPU_VIKING),
				List.of(
				tell("This is Squire, a Forward. The number in its top left corner is its cost. "
						+ "Squire costs 2 CP, or Crystal Points.")
						.at(on.inHand("Squire")),
				tell("You make CP in two ways. Discarding a card from your hand makes 2 CP. Dulling a Backup, "
						+ "which means turning it sideways, makes 1 CP. You have no Backups yet, so your hand will pay.")
						.at(on.yourHand()),
				ask("Click Squire, then Play",
						"Play Squire.")
						.at(on.inHand("Squire")).until(on.paying()),
				pay("Click Ifrit",
						"Squire is a Fire card, so at least 1 CP has to be Fire. Ifrit is Fire too, "
						+ "and discarding it makes the 2 CP you need.")
						.at(on.payingWith("Ifrit")).until(on.chosenToPay("Ifrit")),
				pay("Click Confirm",
						"The bar at the top is full, so the cost is paid.")
						.at(on.confirmButton()).until(on.played("Squire")),
				tell("Squire is on the field. A Forward can't attack in the turn it is played, but it can block "
						+ "from now on.")
						.at(on.yours("Squire")),
				tell("Ifrit went to your Break Zone, where used and broken cards go. CP doesn't carry over: "
						+ "any you make beyond the cost is lost, so try to pay exactly.")
						.at(on.yourBreakZone())));
	}

	private TutorialTopic playingBackups() {
		return new TutorialTopic("Playing Backups",
				TutorialStage.onTurn(1).decks(YOUR_DECK, CPU_DECK)
						.hand(BLACK_MAGE, CLOUD, SAMURAI, BLACK_BELT)
						.draws(EVOKER, TIFA)
						.breakZone(IFRIT)
						.played(1, SQUIRE)
						.cpuHand(CPU_EVOKER, CPU_KNIGHT, CPU_GEOMANCER, CPU_VIKING, CPU_ARCHER)
						.cpuDraws(CPU_ARCHER, CPU_VIKING)
						.cpuPlays("Evoker", "Viking"),
				List.of(
				tell("Black Mage is a Backup. Backups don't fight. They stay on the field and make 1 CP each, "
						+ "turn after turn, so you discard fewer cards.")
						.at(on.inHand("Black Mage")),
				ask("Click Black Mage, then Play",
						"Play Black Mage. It costs 2 CP.")
						.at(on.inHand("Black Mage")).until(on.paying()),
				pay("Click Cloud",
						"Cloud costs too much to play any time soon, so it is a good card to pay with.")
						.at(on.payingWith("Cloud")).until(on.chosenToPay("Cloud")),
				pay("Click Confirm",
						"That covers it.")
						.at(on.confirmButton()).until(on.played("Black Mage")),
				tell("Backups enter the field dull, so Black Mage can't make CP yet. It will be ready when your "
						+ "next turn starts. You can have up to 5 Backups.")
						.at(on.yours("Black Mage")),
				ask("Click Next until your turn ends",
						"That is all for this turn. Next moves the game to the next phase. With no Forward able to "
						+ "attack yet, it goes straight to Main Phase 2, and then to the end of your turn.")
						.at(on.nextButton()).until(on.cpusTurn()),
				watch("Your opponent takes a turn. Everything they do is written in the game log.")
						.until(on.yourPhase(GameState.GamePhase.MAIN_1)),
				tell("It's your turn again. You drew 2 cards, and all your dull cards became active, "
						+ "so Black Mage is ready to make CP.")
						.at(on.yours("Black Mage")),
				ask("Click Samurai, then Play",
						"Samurai costs 3 CP. Play it.")
						.at(on.inHand("Samurai")).until(on.paying()),
				pay("Click Black Mage",
						"Start with Black Mage. Dulling it makes 1 Fire CP.")
						.at(on.payingWith("Black Mage")).until(on.chosenToPay("Black Mage")),
				pay("Click Black Belt",
						"The Fire CP is covered, so the other 2 CP can be any Element. Black Belt is Earth.")
						.at(on.payingWith("Black Belt")).until(on.chosenToPay("Black Belt")),
				pay("Click Confirm",
						"3 CP, with nothing wasted.")
						.at(on.confirmButton()).until(on.played("Samurai")),
				tell("Without a Backup, Samurai would have cost you two cards from your hand. With one, it cost "
						+ "one card. That is why most decks play Backups early.")
						.at(on.yours("Samurai"))));
	}

	private TutorialTopic attacking() {
		return new TutorialTopic("Attacking",
				TutorialStage.onTurn(5).decks(YOUR_DECK, CPU_DECK)
						.hand(EVOKER, TIFA, BLACK_BELT)
						.breakZone(IFRIT, CLOUD, BLACK_BELT)
						.played(1, SQUIRE, BLACK_MAGE)
						.played(3, SAMURAI)
						.played(2, CPU_EVOKER)
						.played(4, CPU_KNIGHT)
						.cpuHand(CPU_GEOMANCER, CPU_ARCHER, CPU_ARCHER, CPU_VIKING)
						.cpuDraws(CPU_ARCHER)
						.cpuBreakZone(CPU_VIKING)
						.cpuBlocks(NO_BLOCK, "Knight"),
				List.of(
				tell("A few turns have gone by. Squire and Samurai were on your field when this turn began, "
						+ "so both can attack. Attacks happen in the Attack Phase, after Main Phase 1.")
						.at(on.phaseTracker()),
				ask("Click Next twice",
						"The first click ends Main Phase 1. The second passes your chance to act before attackers "
						+ "are chosen.")
						.at(on.nextButton()).until(on.choosingAttacker()),
				ask("Click Samurai",
						"Attacks are made one at a time. Start with Samurai.")
						.at(on.yours("Samurai")).until(on.chosenToAttack("Samurai")),
				ask("Click Attack",
						"Samurai is chosen. Send it in.")
						.at(on.attackButton()).until(on.attackDeclared()),
				watch("Your opponent may block with one of their Forwards, or let the attack through.")
						.until(on.choosingAttacker()),
				tell("They didn't block, so they took 1 point of damage. The top card of their deck goes into "
						+ "their Damage Zone to count it. A player with 7 points of damage loses.")
						.at(on.cpuDamage(1)),
				tell("Attacking normally dulls a Forward. Samurai has Brave, so it stays active and can block on "
						+ "your opponent's turn.")
						.at(on.yours("Samurai")),
				ask("Click Squire",
						"Now attack with Squire.")
						.at(on.yours("Squire")).until(on.chosenToAttack("Squire")),
				ask("Click Attack",
						"Squire has 5000 power. Your opponent's Knight has 3000.")
						.at(on.attackButton()).until(on.attackDeclared()),
				watch("This time your opponent blocks with Knight.")
						.until(on.yourPhase(GameState.GamePhase.MAIN_2)),
				tell("In a battle, each Forward deals damage equal to its power. Knight took 5000, more than its "
						+ "3000 power, so it broke. Squire took 3000 and survived. Damage on a Forward goes away "
						+ "at the end of the turn.")
						.at(on.yours("Squire")),
				tell("Squire has no Brave, so it is dull and can't block until your next turn. Before you attack, "
						+ "think about who will be left to defend.")
						.at(on.yours("Squire")),
				tell("All your attackers are done, so the game moved to Main Phase 2. You can play more cards here "
						+ "before you end your turn.")
						.at(on.phaseTracker())));
	}
}
