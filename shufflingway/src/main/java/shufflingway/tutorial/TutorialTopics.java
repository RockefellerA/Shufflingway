package shufflingway.tutorial;

import static shufflingway.tutorial.TutorialGame.NO_BLOCK;
import static shufflingway.tutorial.TutorialStep.ask;
import static shufflingway.tutorial.TutorialStep.pause;
import static shufflingway.tutorial.TutorialStep.pay;
import static shufflingway.tutorial.TutorialStep.tell;
import static shufflingway.tutorial.TutorialStep.watch;

import java.util.List;

import shufflingway.GameState;

/**
 * What the tutorial teaches: its topics, in the order and sections of its contents list. To add, drop,
 * merge or reorder topics, change {@link #sections}; nothing else counts or names them.
 *
 * <p>The introduction shows a game that is a few turns in, so that the zones it names have cards in
 * them. The topics after it tell that game from its first turn. Each deals its own board so it can be
 * started alone, and that board is the one the topic before it leaves behind, or one some turns later,
 * which its first step says. Those of the last section stand alone. A step names cards by the name printed
 * on them and must point only at cards its board holds at that moment.
 */
final class TutorialTopics {

	// The player's cards, all from the [VII] starter's Elements.
	private static final String SQUIRE     = "1-025C";   // Forward, 2 CP, 5000
	private static final String SAMURAI    = "1-014C";   // Forward, 3 CP, 6000, Brave
	private static final String BLACK_BELT = "1-099C";   // Earth Forward, 4 CP, 8000
	private static final String TIFA       = "1-189S";   // Forward, 4 CP, 8000; S and Fire: dull a Forward, 6000 damage to it
	private static final String CLOUD      = "15-139S";  // Fire and Earth Forward, 6 CP
	private static final String YOUNG_CLOUD = "1-009C";  // Forward, 2 CP, 5000 (7000 with Tifa); enters: 2000 damage to a Forward
	private static final String BLACK_MAGE = "1-010C";   // Backup, 2 CP; Fire, dull, break itself: 4000 damage to a Forward
	private static final String EVOKER     = "1-011C";   // Backup, 1 CP
	private static final String RED_MAGE   = "1-003C";   // Backup, 2 CP
	private static final String IFRIT      = "1-004C";   // Summon, 1 CP, EX Burst: 4000 damage to a Forward
	private static final String KAIN       = "23-003C";  // Forward, 4 CP, 7000, Haste, First Strike; attacks: those with either gain 2000

	// Of other Elements and decks, for what the starter's cards don't show.
	private static final String BOMB         = "29-018C";  // Fire Monster, 1 CP; Fire, dull, break itself: 4000 damage to a Forward, draw a card
	private static final String RED_CAP      = "11-021C";  // Fire Monster, 3 CP; also a Forward with 7000 during the player's turn
	private static final String BACKUP_CLOUD = "10-006R";  // Fire Backup, 2 CP: another Cloud, for the player who has one
	private static final String OTHER_RED_MAGE = "4-002C";  // Fire Backup, 2 CP: another Red Mage, and a Multicard
	private static final String ATLAS        = "10-064R";  // Earth Forward, 3 CP, 7000; 1000 more at 2 damage, 2000 more at 5
	private static final String SCARMIGLIONE = "2-085H";   // Earth Forward, 2 CP, 5000, Back Attack
	private static final String EARTH_EVOKER = "1-105C";   // Backup, 1 CP
	private static final String BARD         = "14-024C";  // Ice Backup, 2 CP; Ice, dull, break itself: dull a Forward and Freeze it
	private static final String SUMMONER     = "1-040C";   // Ice Backup, 1 CP
	private static final String CLAVAT       = "28-006C";  // Fire Backup, 2 CP; enters: a Crystal; Fire, dull, break itself: a Crystal
	private static final String GUNBREAKER   = "28-005C";  // Fire Forward, 3 CP, 7000; enters: may pay a Crystal for 8000 damage to a Forward
	private static final String LUNETH       = "30-015R";  // Fire Forward, 2 CP, 5000; a Crystal, dull: 5000 damage to a Forward
	private static final String KUJATA       = "26-027R";  // Ice Summon, 3 CP, or dull 2 active Ice Forwards: breaks a dull Forward
	private static final String LAGUNA       = "9-037C";   // Ice Forward, 5 CP, 8000
	private static final String TERRA        = "9-029C";   // Ice Forward, 4 CP, 8000
	private static final String EXTRA_BARD   = "27-024C";  // Ice Backup, 1 CP; extra cost Earth and 3: enters: breaks a dull Forward
	private static final String KIROS        = "21-025R";  // Ice Forward, 3 CP, 7000, Warp 1 for Ice; enters by Warp: dull a Character and Freeze it
	private static final String CLIVE        = "24-005L";  // Fire Forward, 4 CP, 8000, Haste, Priming "Ifrit (XVI)" for Fire and 1
	private static final String IFRIT_XVI    = "24-001L";  // Fire Forward, 7 CP, 10000, Haste; when primed into: 10000 damage to a Forward

	// The Limit Break deck, in the player's own Elements.
	private static final String ZACK      = "22-112R";  // Forward, 3 CP, LB 1, 7000; enters: 3000 damage to a Forward
	private static final String MACHINA   = "25-106R";  // Forward, 2 CP, LB 1; only while the player has no Forwards
	private static final String VINCENT   = "23-119R";  // Forward, 5 CP, LB 2
	private static final String RED_XIII  = "25-107H";  // Forward, 4 CP, LB 2
	private static final String AMARANT   = "26-124R";  // Forward, 7 CP, LB 1
	private static final String MAAT      = "22-119R";  // Earth Forward, 4 CP, LB 1
	private static final String YANG      = "25-113R";  // Earth Forward, 5 CP, LB 1
	private static final String SELHTEUS  = "24-118R";  // Earth Forward, 5 CP, LB 1

	// The CPU's: Water and Wind.
	private static final String CPU_EVOKER    = "1-068C";   // Backup, 1 CP
	private static final String CPU_KNIGHT    = "1-166C";   // Forward, 1 CP, 3000
	private static final String CPU_GEOMANCER = "1-168C";   // Forward, 3 CP, 6000
	private static final String CPU_VIKING    = "1-167C";   // Forward, 2 CP, 1000
	private static final String CPU_ARCHER    = "1-087C";   // Forward, 1 CP, 3000
	private static final String CPU_NINJA     = "1-078C";   // Forward, 3 CP, 6000
	private static final String CPU_BARTZ     = "1-081R";   // Forward, 4 CP, 8000
	private static final String CPU_PALADIN   = "2-131C";   // Forward, 3 CP, 7000
	private static final String CPU_LEVIATHAN = "2-140C";   // Summon, 1 CP: Water Forwards gain 2000
	private static final String CPU_VALEFOR   = "1-198S";   // Summon, 2 CP, EX Burst: 3000 damage to every Forward against it
	private static final String CPU_TRION     = "28-105C";  // Forward, 5 CP, 9000
	private static final String CPU_CECIL     = "25-095C";  // Forward, 5 CP, 9000

	/** What the decks hold under the cards a topic draws. No EX Bursts, which would go off as damage. */
	private static final List<String> YOUR_DECK = List.of(SQUIRE, SAMURAI, BLACK_BELT, EVOKER);
	private static final List<String> CPU_DECK  = List.of(CPU_ARCHER, CPU_VIKING, CPU_EVOKER, CPU_GEOMANCER);

	private final TutorialBoard on;

	TutorialTopics(TutorialBoard board) { this.on = board; }

	/**
	 * The game is told from start to finish in the first two sections. The last is for what a player can
	 * do without, and its topics need not follow from one another.
	 */
	List<TutorialSection> sections() {
		return List.of(
				new TutorialSection("Basic",
						List.of(introduction(), payingWithCp(), playingBackups(), attacking(), blocking())),
				new TutorialSection("Intermediate",
						List.of(summons(), abilities(), exBursts(), monsters(), partyAttacks(), finishTheGame())),
				new TutorialSection("Advanced",
						List.of(keywords(), crystalTokens(), alternateCosts(), limitBreak(), priming())));
	}

	/** Every topic, one section after another. */
	List<TutorialTopic> all() { return sections().stream().flatMap(s -> s.topics().stream()).toList(); }

	/** The player's third turn, with Forwards and Backups on both fields. */
	private static TutorialStage aFewTurnsIn() {
		return TutorialStage.onTurn(5).decks(YOUR_DECK, CPU_DECK)
				.hand(EVOKER, TIFA, BLACK_BELT)
				.breakZone(IFRIT, CLOUD, BLACK_BELT)
				.played(1, SQUIRE, BLACK_MAGE)
				.played(3, SAMURAI)
				.played(2, CPU_EVOKER)
				.played(4, CPU_KNIGHT)
				.cpuHand(CPU_GEOMANCER, CPU_ARCHER, CPU_ARCHER, CPU_VIKING)
				.cpuDraws(CPU_ARCHER)
				.cpuBreakZone(CPU_VIKING);
	}

	private TutorialTopic introduction() {
		return new TutorialTopic("Introduction", aFewTurnsIn(),
				List.of(
				tell("Welcome to Shufflingway, an unofficial tool that allows you to play the Final Fantasy Trading "
						+ "Card Game.\n"
						+ "Two players take turns playing cards from their decks and attacking each other. The first to "
						+ "take 7 points of damage loses."),
				tell("Click here at any time to see every topic in the tutorial. You can jump to any of them, in "
						+ "any order, or leave the tutorial.")
						.at(on.contents()),
				tell("This is an example of a game in-progress. The bottom half of the board is yours. The top half is "
						+ "your opponent's, with the same zones laid out facing them.")
						.at(on.yourSide()),
				tell("This is your hand. You play cards from here, and you can also discard them to pay for others.")
						.at(on.yourHand()),
				tell("This is your deck. You draw 2 cards from it each turn, or just 1 if you are taking the first "
						+ "turn of the game. If you try to draw from your deck and it's empty, you lose.")
						.at(on.yourDeck()),
				tell("Your Forwards go in this row, nearest your opponent. They can attack, and they can block your "
						+ "opponent's attacks.")
						.at(on.yourForwardZone()),
				tell("Your Backups go behind your Forwards, up to 5 of them. Each can make 1 Crystal Point, or CP, "
						+ "each turn. You spend CP to play cards.")
						.at(on.yourBackupZone()),
				tell("Your Damage Zone counts the damage you have taken. When an attack gets through, the top card of "
						+ "your deck goes here. If 7 cards end up here, you lose.")
						.at(on.yourDamageZone()),
				tell("This is your Break Zone. Forwards and Backups that break, Summons you have used and cards you "
						+ "discard all go here. In a normal game you can click it to look through the cards.")
						.at(on.yourBreakZone()),
				tell("LIMIT opens your Limit Break deck, RFP shows your cards that were removed from play, and the "
						+ "crystal badge counts Crystal tokens. You'll learn about them later.")
						.at(on.yourCornerBar()),
				tell("Hold the mouse over any face-up card to see it here, large enough to read.\n"
						+ "Note: You can move this sidebar to the opposite side of the screen in Preferences.")
						.at(on.cardPreview()),
				tell("Each turn goes through these phases from left to right:\n"
						+ "Active Phase\nDraw Phase\nMain Phase 1\nAttack Phase\nMain Phase 2\nEnd Phase")
						.at(on.phaseTracker()),
				tell("The game log lists everything that happens, so look here if you miss something. In the next "
						+ "topic you will play this game from its first turn.")
						.at(on.gameLog())));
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
				tell("Every card has one or more Elements, shown by the color of the crystal behind its cost:\n"
						+ "《Fire》 Fire\t《Ice》 Ice\t《Wind》 Wind\t《Earth》 Earth\n"
						+ "《Lightning》 Lightning\t《Water》 Water\t《Light》 Light\t《Dark》 Dark\n"
						+ "Light and Dark cards are different. CP of any Element can pay for them, but you can't discard them "
						+ "for CP, and you can only have one Light or Dark card on your field at a time.")
						.at(on.inHand("Squire")),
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
						.at(on.yourBreakZone()),
				tell("Some cards have more than one Element. The red and yellow dots on Cloud's crystal show that it is "
						+ "both 《Fire》 Fire and 《Earth》 Earth.\n"
						+ "To play a Multi-Element card, you need at least 1 CP of each of its Elements. Cloud costs 6 CP, so "
						+ "at least 1 has to be Fire and at least 1 has to be Earth. The other 4 can be any Element.")
						.at(on.inHand("Cloud")),
				tell("You can also discard a Multi-Element card for CP, but both CP have to be the same Element. Cloud "
						+ "can make 2 《Fire》 Fire CP or 2 《Earth》 Earth CP, but not 1 of each.\n"
						+ "A Multi-Element Backup can make 1 CP of any one of its Elements.")
						.at(on.inHand("Cloud"))));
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
				tell("Black Mage is a Backup. Backups don't fight. They stay on the field and can make 1 CP "
						+ "each turn, so you discard fewer cards.")
						.at(on.inHand("Black Mage")),
				ask("Click Black Mage, then Play",
						"Play Black Mage. It costs 2 CP.")
						.at(on.inHand("Black Mage")).until(on.paying()),
				pay("Click Cloud",
						"Cloud costs too much to play any time soon, so it is a good card to pay with. It can make the "
						+ "Fire CP that Black Mage needs.")
						.at(on.payingWith("Cloud")).until(on.chosenToPay("Cloud")),
				pay("Click Confirm",
						"The payment cost is satisfied.")
						.at(on.confirmButton()).until(on.played("Black Mage")),
				tell("Backups enter the field dull, so Black Mage can't make CP yet. It will be ready when your "
						+ "next turn starts. You can have up to 5 Backups.")
						.at(on.yours("Black Mage")),
				ask("Click Next or press the Spacebar until your turn ends",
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
						+ "one card. Playing Backups early is often the right choice.")
						.at(on.yours("Samurai"))));
	}

	private TutorialTopic attacking() {
		return new TutorialTopic("Attacking",
				aFewTurnsIn().cpuBlocks(NO_BLOCK, "Knight"),
				List.of(
				tell("A few turns have gone by. Squire and Samurai were on your field when this turn began, "
						+ "so both can attack. Attacks happen in the Attack Phase, after Main Phase 1.")
						.at(on.phaseTracker()),
				ask("Click Next or press the Spacebar twice",
						"The first press ends Main Phase 1. The second passes your chance to act before attackers "
						+ "are chosen.")
						.at(on.nextButton()).until(on.choosingAttacker()),
				ask("Click Samurai",
						"Attacks are made one at a time. Start with Samurai.")
						.at(on.yours("Samurai")).until(on.chosenToAttack("Samurai")),
				ask("Click Attack",
						"Samurai is chosen. Send it in.")
						.at(on.attackButton()).until(on.attackDeclared()),
				pause("Your opponent may block with one of their Forwards, or let the attack through. They could "
						+ "block with Knight, but this time they don't.")
						.at(on.cpus("Knight")).until(on.choosingAttacker()),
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
				pause("This time your opponent blocks with Knight, so Squire and Knight will battle.")
						.at(on.cpus("Knight")).until(on.yourPhase(GameState.GamePhase.MAIN_2)),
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

	/**
	 * The CPU's turn, three after {@link #attacking}. The player has since played Evoker, and Tifa with both
	 * Backups and a Black Belt, and attacked with Squire; the CPU has played Ninja and Bartz with its Backup
	 * and three cards, and Knight with a Viking.
	 */
	private TutorialTopic blocking() {
		return new TutorialTopic("Blocking",
				TutorialStage.onTurn(8).decks(YOUR_DECK, CPU_DECK)
						.hand(SQUIRE, SAMURAI)
						.draws(SQUIRE, IFRIT, RED_MAGE)
						.breakZone(IFRIT, CLOUD, BLACK_BELT, BLACK_BELT)
						.played(1, SQUIRE, BLACK_MAGE)
						.played(3, SAMURAI)
						.played(5, EVOKER)
						.played(7, TIFA)
						.dull("Squire", "Black Mage", "Evoker")
						.played(2, CPU_EVOKER)
						.played(6, CPU_NINJA, CPU_BARTZ)
						.played(8, CPU_KNIGHT)
						.cpuHand(CPU_LEVIATHAN)
						.cpuBreakZone(CPU_VIKING, CPU_KNIGHT, CPU_ARCHER, CPU_ARCHER, CPU_GEOMANCER, CPU_VIKING)
						.cpuDamage(CPU_ARCHER, CPU_VIKING)
						.cpuAttacks("Ninja", "Bartz"),
				List.of(
				tell("A few more turns have gone by, and now your opponent is attacking with Ninja. You can block it "
						+ "with one Forward, and the two will battle. If you don't block, you take 1 point of damage.")
						.at(on.cpus("Ninja")).when(on.choosingBlocker()),
				ask("Click Tifa",
						"Ninja has 6000 power and Tifa has 8000, so Tifa can break Ninja and survive. Block with Tifa.")
						.at(on.yours("Tifa")).until(on.chosenToBlock("Tifa")),
				ask("Click Block",
						"Tifa is chosen. Declare the block.")
						.at(on.attackButton()).until(on.attackAnswered()),
				pause("Tifa broke Ninja and survived. The 6000 damage it took stays on it until the end of the turn. "
						+ "Blocking doesn't dull a Forward, so Tifa can block again.")
						.at(on.yours("Tifa")).until(on.choosingBlocker()),
				tell("Now your opponent attacks with Bartz, which has 8000 power. Samurai has 6000 power, so it would "
						+ "break. Tifa can only take 2000 more damage this turn, so it would break too.")
						.at(on.cpus("Bartz")),
				ask("Click Take Damage",
						"You haven't taken any damage yet, so you can afford 1 point. Keep your Forwards and don't block.")
						.at(on.attackButton()).until(on.attackAnswered()),
				pause("The top card of your deck went to your Damage Zone as 1 point of damage. Taking a point early "
						+ "can be better than losing a Forward, but remember that you lose at 7.")
						.at(on.yourDamage(1)).until(on.yourPhase(GameState.GamePhase.MAIN_1)),
				tell("It's your turn again. The damage on Tifa is gone, and Squire is active again. All three of "
						+ "your Forwards can attack this turn.")
						.at(on.yours("Tifa"))));
	}

	/**
	 * Later in the turn {@link #blocking} ends in. The player has attacked with Squire and Tifa, and played
	 * Red Mage with a Squire. In the CPU's turn they answer its Summon with their own.
	 */
	private TutorialTopic summons() {
		return new TutorialTopic("Summons and the Stack",
				TutorialStage.onTurn(9).inMainPhase2().decks(YOUR_DECK, CPU_DECK)
						.hand(IFRIT, SAMURAI)
						.breakZone(IFRIT, CLOUD, BLACK_BELT, BLACK_BELT, SQUIRE)
						.damage(SQUIRE)
						.played(1, SQUIRE, BLACK_MAGE)
						.played(3, SAMURAI)
						.played(5, EVOKER)
						.played(7, TIFA)
						.played(9, RED_MAGE)
						.dull("Squire", "Tifa")
						.played(2, CPU_EVOKER)
						.played(6, CPU_BARTZ)
						.played(8, CPU_KNIGHT)
						.cpuHand(CPU_LEVIATHAN)
						.cpuDraws(CPU_VIKING, CPU_ARCHER)
						.cpuBreakZone(CPU_VIKING, CPU_KNIGHT, CPU_ARCHER, CPU_ARCHER, CPU_GEOMANCER, CPU_VIKING, CPU_NINJA)
						.cpuDamage(CPU_ARCHER, CPU_VIKING, CPU_EVOKER, CPU_GEOMANCER)
						.cpuPlays("Leviathan", "Viking"),
				List.of(
				tell("Ifrit is a Summon. Summons don't stay on the field. You cast one for its effect, and then it goes "
						+ "to your Break Zone. Ifrit deals 4000 damage to 1 Forward.")
						.at(on.inHand("Ifrit")),
				tell("You can normally play Forwards and Backups only in your own Main Phases. Summons can be cast during "
						+ "those and also whenever you have priority, even on your opponent's turn.")
						.at(on.phaseTracker()),
				tell("Summons cost CP like your other cards. Evoker is still active, so it can pay for Ifrit on your "
						+ "opponent's turn.")
						.at(on.yours("Evoker")),
				ask("Click Next or press the Spacebar",
						"End your turn with Ifrit still in your hand.")
						.at(on.nextButton()).until(on.cpusTurn()),
				watch("Your opponent is taking their turn.")
						.until(on.stackShown()),
				tell("Your opponent cast a Summon, Leviathan. Its effect doesn't happen right away. It waits on the Stack "
						+ "first, and this window shows you what is waiting.")
						.at(on.stackWindow()),
				ask("Click Respond",
						"You now have priority, which means it's your chance to act. Respond lets you cast a Summon or use an "
						+ "ability before the effect happens. OK lets it happen.")
						.at(on.respondButton()).until(on.responding()),
				tell("Knight is a Water Forward with 3000 power, so Leviathan would raise it to 5000 this turn. Ifrit's 4000 "
						+ "damage can break Knight now, but not after that.")
						.at(on.cpus("Knight")),
				ask("Click Ifrit, then Play",
						"Your response goes on top of the Stack. The Stack is cleared from the top down, so the last effect "
						+ "added happens first. Cast Ifrit.")
						.at(on.inHand("Ifrit")).until(on.paying()),
				pay("Click Evoker",
						"Ifrit costs 1 CP. Evoker is a Fire card like Ifrit, so it can pay for all of it.")
						.at(on.payingWith("Evoker")).until(on.chosenToPay("Evoker")),
				pay("Click Confirm",
						"When you have paid, you choose the Forward that Ifrit will damage.")
						.at(on.confirmButton()).until(on.choosingTarget()),
				ask("Click Knight",
						"The glowing Forwards are the ones you can choose. Choose Knight.")
						.at(on.cpus("Knight")).until(on.broken("Knight")),
				tell("Ifrit was on top of the Stack, so it happened first and broke Knight. Leviathan is still waiting.")
						.at(on.stackWindow()),
				ask("Click OK or press the Spacebar",
						"You could respond again, but there is no need to. OK lets Leviathan's effect happen.")
						.at(on.letHappenButton()).until(on.stackEmpty()),
				tell("Leviathan only helps Water Forwards. Bartz is a Wind Forward, so its power is still 8000, and your "
						+ "opponent's Summon was wasted.")
						.at(on.cpus("Bartz")),
				tell("Ifrit is now in your Break Zone. Your opponent can respond to your Summons in the same way, so think "
						+ "about what they could do before you cast one.")
						.at(on.yourBreakZone())));
	}

	/**
	 * The player's turn after {@link #summons}. The CPU went on to play Ninja and Archer. Cloud has a field
	 * and an auto ability, Black Mage an action ability and Tifa a special one.
	 */
	private TutorialTopic abilities() {
		return new TutorialTopic("Abilities",
				TutorialStage.onTurn(11).decks(YOUR_DECK, CPU_DECK)
						.hand(SAMURAI, YOUNG_CLOUD, TIFA)
						.breakZone(IFRIT, CLOUD, BLACK_BELT, BLACK_BELT, SQUIRE, IFRIT)
						.damage(SQUIRE)
						.played(1, SQUIRE, BLACK_MAGE)
						.played(3, SAMURAI)
						.played(5, EVOKER)
						.played(7, TIFA)
						.played(9, RED_MAGE)
						.played(2, CPU_EVOKER)
						.played(6, CPU_BARTZ)
						.played(10, CPU_NINJA, CPU_ARCHER)
						.cpuHand(CPU_GEOMANCER)
						.cpuBreakZone(CPU_VIKING, CPU_KNIGHT, CPU_ARCHER, CPU_ARCHER, CPU_GEOMANCER, CPU_VIKING, CPU_NINJA,
								CPU_VIKING, CPU_KNIGHT, CPU_LEVIATHAN)
						.cpuDamage(CPU_ARCHER, CPU_VIKING, CPU_EVOKER, CPU_GEOMANCER),
				List.of(
				tell("Most cards have abilities, printed in the text box at the bottom. There are four kinds: field, auto, "
						+ "action and special. Cloud has a field ability and an auto ability.")
						.at(on.inHand("Cloud")),
				tell("A field ability works for as long as the card is on the field, and costs nothing. Cloud's gives it "
						+ "2000 more power while you control another Category VII Forward. Tifa is one.")
						.at(on.yours("Tifa")),
				tell("An auto ability happens by itself whenever its condition is met. When Cloud enters the field, you "
						+ "choose 1 of your opponent's Forwards and Cloud deals it 2000 damage.")
						.at(on.inHand("Cloud")),
				ask("Click Cloud, then Play",
						"Play Cloud to see both.")
						.at(on.inHand("Cloud")).until(on.paying()),
				pay("Click Samurai",
						"Cloud costs 2 CP. Discard Samurai for it, and keep your Backups to pay for the other abilities.")
						.at(on.payingWith("Samurai")).until(on.chosenToPay("Samurai")),
				pay("Click Confirm",
						"Samurai is a Fire card like Cloud, so the cost is paid.")
						.at(on.confirmButton()).until(on.played("Cloud")),
				tell("Cloud entered the field, so its auto ability is asking you to choose a Forward. Its field ability is "
						+ "working too: Cloud has 7000 power instead of the 5000 printed on it.")
						.at(on.yours("Cloud")),
				ask("Click Ninja",
						"Choose Ninja. It has 6000 power, so 2000 damage won't break it, but the damage stays on it until the "
						+ "end of the turn.")
						.at(on.cpus("Ninja")).until(on.targetChosen()),
				tell("Black Mage has an action ability, which you use by paying its cost. This one costs 1 Fire CP, and you "
						+ "also have to dull Black Mage and put it into the Break Zone. It deals 4000 damage to 1 Forward.")
						.at(on.yours("Black Mage")),
				ask("Click Black Mage's button",
						"The round button beside a card uses its ability. It glows while you can use it. Ninja has 4000 power "
						+ "left, so Black Mage can break it.")
						.at(on.abilityOf("Black Mage")).until(on.paying()),
				pay("Click Evoker",
						"Black Mage can't make the CP, because dulling it is already part of the cost. Use Evoker.")
						.at(on.payingWith("Evoker")).until(on.chosenToPay("Evoker")),
				pay("Click Confirm",
						"Confirming also dulls Black Mage and puts it into the Break Zone.")
						.at(on.confirmButton()).until(on.choosingTarget()),
				ask("Click Ninja",
						"Choose Ninja again to finish it off.")
						.at(on.cpus("Ninja")).until(on.broken("Ninja")),
				tell("The two abilities dealt Ninja 6000 damage in total, so it broke. Abilities like these wait on the "
						+ "Stack as Summons do, so players can respond to them.")
						.at(on.cpuBreakZone()),
				tell("Tifa has a special ability called Waterkick. It costs 1 Fire CP and an 《S》, which you pay by discarding "
						+ "a card with the same name. You have another Tifa in your hand.")
						.at(on.inHand("Tifa")),
				ask("Click Tifa's button",
						"Waterkick dulls a Forward and deals it 6000 damage.")
						.at(on.abilityOf("Tifa")).until(on.paying()),
				pay("Click Tifa",
						"Discard Tifa to pay the 《S》.")
						.at(on.payingWith("Tifa")).until(on.chosenToPay("Tifa")),
				pay("Click Red Mage",
						"Red Mage can make the Fire CP.")
						.at(on.payingWith("Red Mage")).until(on.chosenToPay("Red Mage")),
				pay("Click Confirm",
						"Both parts of the cost are paid.")
						.at(on.confirmButton()).until(on.choosingTarget()),
				ask("Click Bartz",
						"Bartz has 8000 power, so it will survive, but a dull Forward can't block. Choose Bartz.")
						.at(on.cpus("Bartz")).until(on.targetChosen()),
				tell("Bartz is dull, so Archer is the only Forward your opponent can block with this turn. Abilities can "
						+ "clear the way before you attack.")
						.at(on.cpus("Bartz"))));
	}

	/**
	 * Goes on from {@link #abilities} in the same turn. The top card of each deck has an EX Burst: the CPU's
	 * goes off in the player's attack, and the player's in the CPU's next turn.
	 */
	private TutorialTopic exBursts() {
		return new TutorialTopic("EX Bursts",
				TutorialStage.onTurn(11).decks(YOUR_DECK, CPU_DECK)
						.draws(IFRIT)
						.breakZone(IFRIT, CLOUD, BLACK_BELT, BLACK_BELT, SQUIRE, IFRIT, SAMURAI, BLACK_MAGE, TIFA)
						.damage(SQUIRE)
						.played(1, SQUIRE)
						.played(3, SAMURAI)
						.played(5, EVOKER)
						.played(7, TIFA)
						.played(9, RED_MAGE)
						.played(11, YOUNG_CLOUD)
						.dull("Evoker", "Red Mage")
						.played(2, CPU_EVOKER)
						.played(6, CPU_BARTZ)
						.played(10, CPU_ARCHER)
						.cpuDull("Bartz")
						.cpuHurt("Bartz", 6000)
						.cpuHand(CPU_GEOMANCER)
						.cpuDraws(CPU_VALEFOR)
						.cpuBreakZone(CPU_VIKING, CPU_KNIGHT, CPU_ARCHER, CPU_ARCHER, CPU_GEOMANCER, CPU_VIKING, CPU_NINJA,
								CPU_VIKING, CPU_KNIGHT, CPU_LEVIATHAN, CPU_NINJA)
						.cpuDamage(CPU_ARCHER, CPU_VIKING, CPU_EVOKER, CPU_GEOMANCER)
						.cpuBlocks(NO_BLOCK)
						.cpuAttacks("Bartz"),
				List.of(
				tell("Some cards have an ability marked EX BURST. When you take damage and the card that goes to your "
						+ "Damage Zone is one of them, you can use that ability right away for free.")
						.at(on.yourDamageZone()),
				ask("Click Next or press the Spacebar twice",
						"Your opponent's cards can have EX Bursts too. Go to the Declare Attackers step of your "
						+ "Attack Phase.")
						.at(on.nextButton()).until(on.choosingAttacker()),
				ask("Click Tifa",
						"Bartz is dull, so only Archer can block. Attack with Tifa.")
						.at(on.yours("Tifa")).until(on.chosenToAttack("Tifa")),
				ask("Click Attack",
						"Send Tifa in to attack.")
						.at(on.attackButton()).until(on.attackDeclared()),
				pause("Your opponent doesn't block, so they will take 1 point of damage.")
						.at(on.cpus("Archer")).until(on.choosingAttacker()),
				tell("The damage was Valefor, which has an EX Burst. Your opponent used it to deal 3000 damage to each of "
						+ "your Forwards.")
						.at(on.cpuDamage(5)),
				tell("Squire has 2000 power left and Samurai has 3000. Archer has 3000 power, so it would break either of "
						+ "them if it blocked. Keep them back to defend you instead.")
						.at(on.yours("Squire")),
				ask("Click Skip",
						"You don't have to attack with every Forward. Skip ends your Attack Phase.")
						.at(on.skipButton()).until(on.yourPhase(GameState.GamePhase.MAIN_2)),
				ask("Click Next or press the Spacebar",
						"You have nothing left to play, so end your turn.")
						.at(on.nextButton()).until(on.cpusTurn()),
				watch("Your opponent is taking their turn.")
						.until(on.choosingBlocker()),
				tell("Bartz attacks with 8000 power. Tifa is dull, and Bartz would break any of your other Forwards.")
						.at(on.cpus("Bartz")),
				ask("Click Take Damage",
						"You have only taken 1 point of damage so far, so let this attack through.")
						.at(on.attackButton()).until(on.attackAnswered()),
				ask("Click OK",
						"The top card of your deck was Ifrit, and it has an EX Burst. You can decline it, but it's free, so "
						+ "use it.")
						.at(on.useExBurstButton()).until(on.choosingTarget()),
				ask("Click Archer",
						"Ifrit deals 4000 damage to 1 Forward. That is enough to break Archer.")
						.at(on.cpus("Archer")).until(on.broken("Archer")),
				tell("Ifrit broke Archer at no cost, and stays in your Damage Zone as your second point of damage. EX Bursts "
						+ "don't wait on the Stack, so nobody can respond to them.")
						.at(on.yourDamage(2))));
	}

	/**
	 * Four turns after {@link #exBursts} began. The player took no more damage, and has played Red Cap with
	 * Evoker and a Squire; the CPU has played Knight, and keeps Bartz back. The two cards left in hand at the
	 * end cost the same and could each pay for the other, so only its name keeps Cloud from being played.
	 */
	private TutorialTopic monsters() {
		return new TutorialTopic("Monsters & Multicards",
				TutorialStage.onTurn(15).decks(YOUR_DECK, CPU_DECK)
						.hand(BOMB, BACKUP_CLOUD)
						.draws(OTHER_RED_MAGE)
						.breakZone(IFRIT, CLOUD, BLACK_BELT, BLACK_BELT, SQUIRE, IFRIT, SAMURAI, BLACK_MAGE, TIFA, SQUIRE)
						.damage(SQUIRE, IFRIT)
						.played(1, SQUIRE)
						.played(3, SAMURAI)
						.played(5, EVOKER)
						.played(7, TIFA)
						.played(9, RED_MAGE)
						.played(11, YOUNG_CLOUD)
						.played(13, RED_CAP)
						.played(2, CPU_EVOKER)
						.played(6, CPU_BARTZ)
						.played(14, CPU_KNIGHT)
						.cpuHand(CPU_GEOMANCER, CPU_VIKING, CPU_ARCHER, CPU_VIKING)
						.cpuBreakZone(CPU_VIKING, CPU_KNIGHT, CPU_ARCHER, CPU_ARCHER, CPU_GEOMANCER, CPU_VIKING, CPU_NINJA,
								CPU_VIKING, CPU_KNIGHT, CPU_LEVIATHAN, CPU_NINJA, CPU_ARCHER)
						.cpuDamage(CPU_ARCHER, CPU_VIKING, CPU_EVOKER, CPU_GEOMANCER, CPU_VALEFOR),
				List.of(
				tell("A few more turns have gone by, and you have drawn Bomb. It's a Monster. Monsters stay on the field like "
						+ "Forwards and Backups, but they can't attack, block or make CP. You play them for their abilities.")
						.at(on.inHand("Bomb")),
				ask("Click Bomb, then Play",
						"You can normally play Monsters only in your own Main Phases, the same as Forwards and Backups. Bomb "
						+ "costs 1 CP.")
						.at(on.inHand("Bomb")).until(on.paying()),
				pay("Click Evoker",
						"Evoker can make the Fire CP that Bomb needs.")
						.at(on.payingWith("Evoker")).until(on.chosenToPay("Evoker")),
				pay("Click Confirm",
						"The payment cost is satisfied.")
						.at(on.confirmButton()).until(on.played("Bomb")),
				tell("Monsters sit apart from your Forwards. They enter the field active, and you can have any number of them.")
						.at(on.yours("Bomb")),
				ask("Click Bomb's button",
						"Bomb's ability deals 4000 damage to a Forward and lets you draw a card. Part of its cost is to dull Bomb. "
						+ "Most Forwards can't use an ability like that on the turn you play them, but Monsters can.")
						.at(on.abilityOf("Bomb")).until(on.paying()),
				pay("Click Red Mage",
						"The ability also costs 1 Fire CP.")
						.at(on.payingWith("Red Mage")).until(on.chosenToPay("Red Mage")),
				pay("Click Confirm",
						"Confirming also dulls Bomb and puts it into the Break Zone.")
						.at(on.confirmButton()).until(on.choosingTarget()),
				ask("Click Knight",
						"Knight has 3000 power, so Bomb can break it.")
						.at(on.cpus("Knight")).until(on.targetChosen()),
				tell("Some Monsters can become Forwards, and then the rules for Forwards apply to them. During your turn, Red "
						+ "Cap is also a Forward with 7000 power, so it can attack. On your opponent's turn it's only a "
						+ "Monster, so it can't block.")
						.at(on.yours("Red Cap")).when(on.broken("Knight")),
				tell("Forwards, Backups and Monsters are all Characters. Every card that isn't a Summon is one, so an ability "
						+ "that says \"Character\" can mean any of the three.")
						.at(on.yourSide()),
				tell("Each player can only have one Character of each name on their field. You already have a Cloud, so you "
						+ "can't play this one, even though it's a different card and a Backup.")
						.at(on.inHand("Cloud")),
				tell("Multicards are the exception. They have a symbol of three stacked cards beside their name, and you can "
						+ "have any number with the same name on your field.")
						.at(on.inHand("Red Mage")),
				ask("Click Red Mage, then Play",
						"You already have a Red Mage on the field, so let's play a second one.")
						.at(on.inHand("Red Mage")).until(on.paying()),
				pay("Click Cloud",
						"You can't play this Cloud, but you can still discard it for 2 CP.")
						.at(on.payingWith("Cloud")).until(on.chosenToPay("Cloud")),
				pay("Click Confirm",
						"Cloud is a Fire card like Red Mage, so the cost is paid.")
						.at(on.confirmButton()).until(on.played("Red Mage", 2)),
				tell("You now have two Red Mages, and each of them can make CP and use its own ability. Many Multicards are "
						+ "named after a job, such as Squire, Samurai and Evoker.")
						.at(on.yourBackupZone())));
	}

	/**
	 * Two turns after {@link #monsters}. The player took no more damage, and lost Red Cap; the CPU has played
	 * Trion with its Backup, Geomancer and a Viking, and still keeps Bartz back.
	 */
	private TutorialTopic partyAttacks() {
		return new TutorialTopic("Party Attacks",
				TutorialStage.onTurn(17).decks(YOUR_DECK, CPU_DECK)
						.hand(SAMURAI, BLACK_MAGE)
						.breakZone(IFRIT, CLOUD, BLACK_BELT, BLACK_BELT, SQUIRE, IFRIT, SAMURAI, BLACK_MAGE, TIFA, SQUIRE, BOMB,
								BACKUP_CLOUD, RED_CAP)
						.damage(SQUIRE, IFRIT)
						.played(1, SQUIRE)
						.played(3, SAMURAI)
						.played(5, EVOKER)
						.played(7, TIFA)
						.played(9, RED_MAGE)
						.played(11, YOUNG_CLOUD)
						.played(15, OTHER_RED_MAGE)
						.played(2, CPU_EVOKER)
						.played(6, CPU_BARTZ)
						.played(16, CPU_TRION)
						.cpuHand(CPU_ARCHER, CPU_VIKING, CPU_EVOKER)
						.cpuBreakZone(CPU_VIKING, CPU_KNIGHT, CPU_ARCHER, CPU_ARCHER, CPU_GEOMANCER, CPU_VIKING, CPU_NINJA,
								CPU_VIKING, CPU_KNIGHT, CPU_LEVIATHAN, CPU_NINJA, CPU_ARCHER, CPU_KNIGHT, CPU_GEOMANCER,
								CPU_VIKING)
						.cpuDamage(CPU_ARCHER, CPU_VIKING, CPU_EVOKER, CPU_GEOMANCER, CPU_VALEFOR)
						.cpuBlocks("Trion"),
				List.of(
				tell("A few more turns have gone by, and your opponent has played Trion. It has 9000 power, so none of your "
						+ "Forwards can break it alone.")
						.at(on.cpus("Trion")),
				tell("Forwards that share an Element can attack together as a party, and their power is added together. All "
						+ "of your Forwards are Fire.")
						.at(on.yourForwardZone()),
				ask("Click Next or press the Spacebar twice",
						"Go to the Declare Attackers step of your Attack Phase.")
						.at(on.nextButton()).until(on.choosingAttacker()),
				ask("Click Squire",
						"Form a party of Squire and Samurai. Choose Squire first.")
						.at(on.yours("Squire")).until(on.chosenToAttack("Squire")),
				ask("Click Samurai",
						"Squire has 5000 power and Samurai has 6000, so together they have 11000.")
						.at(on.yours("Samurai")).until(on.chosenToAttack("Samurai")),
				ask("Click Party Attack",
						"Send them in to attack together.")
						.at(on.attackButton()).until(on.attackDeclared()),
				pause("Your opponent blocks with Trion. A party is blocked by a single Forward, which battles all of it.")
						.at(on.cpus("Trion")).until(on.choosingAttacker()),
				tell("The party dealt 11000 damage and broke Trion.")
						.at(on.cpuBreakZone()),
				tell("Trion dealt its 9000 damage to the party, and your opponent chose how to split it. Squire took 5000 and "
						+ "broke. Samurai took the other 4000 and survived.")
						.at(on.yours("Samurai")),
				tell("An unblocked party still deals 1 point of damage, regardless of how many Forwards are in it.")
						.at(on.cpuDamage(5))));
	}

	/**
	 * Two turns after {@link #partyAttacks}, with most Forwards broken on both sides. The CPU has one more point
	 * of damage, and Cecil, its last Forward.
	 */
	private TutorialTopic finishTheGame() {
		return new TutorialTopic("Finish the Game",
				TutorialStage.onTurn(19).decks(YOUR_DECK, CPU_DECK)
						.hand(SAMURAI, BLACK_MAGE, KAIN)
						.breakZone(IFRIT, CLOUD, BLACK_BELT, BLACK_BELT, SQUIRE, IFRIT, SAMURAI, BLACK_MAGE, TIFA, SQUIRE, BOMB,
								BACKUP_CLOUD, RED_CAP, SQUIRE, YOUNG_CLOUD, SAMURAI)
						.damage(SQUIRE, IFRIT, BLACK_BELT)
						.played(5, EVOKER)
						.played(7, TIFA)
						.played(9, RED_MAGE)
						.played(15, OTHER_RED_MAGE)
						.played(2, CPU_EVOKER)
						.played(18, CPU_CECIL)
						.cpuHand(CPU_VIKING)
						.cpuBreakZone(CPU_VIKING, CPU_KNIGHT, CPU_ARCHER, CPU_ARCHER, CPU_GEOMANCER, CPU_VIKING, CPU_NINJA,
								CPU_VIKING, CPU_KNIGHT, CPU_LEVIATHAN, CPU_NINJA, CPU_ARCHER, CPU_KNIGHT, CPU_GEOMANCER,
								CPU_VIKING, CPU_TRION, CPU_BARTZ, CPU_ARCHER, CPU_EVOKER)
						.cpuDamage(CPU_ARCHER, CPU_VIKING, CPU_EVOKER, CPU_GEOMANCER, CPU_VALEFOR, CPU_EVOKER)
						.cpuBlocks("Cecil"),
				List.of(
				tell("The game is nearly over. Your opponent has 6 points of damage, so 1 more wins you the game.")
						.at(on.cpuDamage(6)),
				tell("Cecil is your opponent's last Forward. If you attack with only Tifa, Cecil can block it, so you need a "
						+ "second attacker.")
						.at(on.cpus("Cecil")),
				ask("Click Kain, then Play",
						"Kain has Haste, so it can attack on the turn you play it.")
						.at(on.inHand("Kain")).until(on.paying()),
				pay("Click Samurai",
						"Kain costs 4 CP. You can win this turn, so there is no need to save your cards.")
						.at(on.payingWith("Samurai")).until(on.chosenToPay("Samurai")),
				pay("Click Black Mage",
						"Discard Black Mage for the other 2 CP.")
						.at(on.payingWith("Black Mage")).until(on.chosenToPay("Black Mage")),
				pay("Click Confirm",
						"Both cards are Fire like Kain, so the cost is paid.")
						.at(on.confirmButton()).until(on.played("Kain")),
				ask("Click Next or press the Spacebar twice",
						"Go to the Declare Attackers step of your Attack Phase.")
						.at(on.nextButton()).until(on.choosingAttacker()),
				ask("Click Kain",
						"Kain has an auto ability that gives it 2000 more power when it attacks. Attack with Kain first.")
						.at(on.yours("Kain")).until(on.chosenToAttack("Kain")),
				ask("Click Attack",
						"Kain will have 9000 power, as much as Cecil.")
						.at(on.attackButton()).until(on.attackDeclared()),
				pause("Cecil blocks. Two Forwards with the same power normally break each other, but Kain has First Strike, "
						+ "so it deals its damage first.")
						.at(on.yours("Kain")).until(on.choosingAttacker()),
				tell("Cecil broke before it could deal any damage, so Kain survived.")
						.at(on.yours("Kain")),
				ask("Click Tifa",
						"Your opponent has no Forwards left to block with.")
						.at(on.yours("Tifa")).until(on.chosenToAttack("Tifa")),
				ask("Click Attack",
						"Send Tifa in to win the game.")
						.at(on.attackButton()).until(on.attackDeclared()),
				tell("That was your opponent's seventh point of damage, so you win! You can learn more of the rules in the "
						+ "Advanced topics. To play a full game, choose New Game from the File menu, or jump into a game with "
						+ "a friend using the Multiplayer menu!")
						.at(on.cpuDamage(7)).when(on.won())));
	}

	/**
	 * The end of the player's turn, with both Forwards dull from attacking, and the CPU's turn after it. The
	 * CPU's first attack turns on Atlas's Damage 5; Scarmiglione comes in to block the second.
	 */
	private TutorialTopic keywords() {
		return new TutorialTopic("Keywords",
				TutorialStage.onTurn(15).inMainPhase2().decks(YOUR_DECK, CPU_DECK)
						.hand(SAMURAI, SCARMIGLIONE)
						.breakZone(SQUIRE, IFRIT, BLACK_BELT, TIFA, CLOUD, BLACK_MAGE, SQUIRE)
						.damage(SQUIRE, IFRIT, BLACK_BELT, SAMURAI)
						.played(5, SUMMONER, EARTH_EVOKER)
						.played(7, BARD)
						.played(9, RED_MAGE)
						.played(11, ATLAS)
						.played(13, KAIN)
						.dull("Atlas", "Kain")
						.played(2, CPU_EVOKER)
						.played(10, CPU_BARTZ)
						.played(12, CPU_NINJA)
						.played(14, CPU_KNIGHT)
						.cpuHand(CPU_VIKING)
						.cpuBreakZone(CPU_VIKING, CPU_ARCHER, CPU_GEOMANCER, CPU_KNIGHT, CPU_LEVIATHAN, CPU_ARCHER, CPU_VIKING,
								CPU_NINJA)
						.cpuDamage(CPU_ARCHER, CPU_VIKING, CPU_EVOKER, CPU_GEOMANCER, CPU_ARCHER)
						.cpuAttacks("Ninja", "Knight")
						.answer("Knight", "Scarmiglione"),
				List.of(
				tell("Keywords are abilities that many cards share, printed as just a name. Kain has two: Haste lets it "
						+ "attack on the turn you play it, and First Strike lets it deal its battle damage first.")
						.at(on.yours("Kain")),
				tell("The icons beside a Forward show which keywords it has. Hold the mouse over one to see what it does. "
						+ "Another you will often see is Brave, which means that attacking doesn't dull the Forward.")
						.at(on.keywordIconsOf("Kain")),
				tell("Damage X - The ability after it only works once you have taken that many points of damage. Atlas "
						+ "gains 1000 power at Damage 2, and 2000 more at Damage 5.")
						.at(on.yours("Atlas")),
				tell("You have taken 4 points, so Atlas has 8000 power instead of the 7000 printed on it.")
						.at(on.yourDamage(4)),
				tell("Both of your Forwards attacked this turn, so they will still be dull on your opponent's turn and "
						+ "can't block. Bartz is your opponent's strongest attacker.")
						.at(on.cpus("Bartz")),
				tell("Bard has an action ability that dulls a Forward and Freezes it. A frozen card doesn't become active "
						+ "in its player's next Active Phase, so it can't attack that turn.")
						.at(on.yours("Bard")),
				ask("Click Bard's button",
						"Use Bard to keep Bartz from attacking you.")
						.at(on.abilityOf("Bard")).until(on.paying()),
				pay("Click Summoner",
						"The ability costs 1 Ice CP, and Summoner is an Ice Backup.")
						.at(on.payingWith("Summoner")).until(on.chosenToPay("Summoner")),
				pay("Click Confirm",
						"Confirming also dulls Bard and puts it into the Break Zone.")
						.at(on.confirmButton()).until(on.choosingTarget()),
				ask("Click Bartz",
						"Choose Bartz. It will turn blue to show that it is frozen.")
						.at(on.cpus("Bartz")).until(on.targetChosen()),
				ask("Click Next or press the Spacebar",
						"End your turn, and keep Evoker and Red Mage active. You can use their CP on your opponent's turn.")
						.at(on.nextButton()).until(on.cpusTurn()),
				watch("Your opponent is taking their turn.")
						.until(on.tookDamage(5)),
				pause("Ninja attacked, and you had no active Forward to block it with. That was your fifth point of damage, "
						+ "so Atlas now has 10000 power.")
						.at(on.yours("Atlas")).until(on.answeringAttack()),
				tell("Bartz is still dull because it was frozen, so your opponent attacks with Knight next.")
						.at(on.cpus("Knight")),
				ask("Click Scarmiglione, then Play",
						"Scarmiglione has Back Attack, so you can play it whenever you have priority, even on your opponent's "
						+ "turn. You have priority now, before you choose a blocker.")
						.at(on.inHand("Scarmiglione")).until(on.paying()),
				pay("Click Evoker",
						"Scarmiglione costs 2 CP. Evoker is an Earth card like Scarmiglione.")
						.at(on.payingWith("Evoker")).until(on.chosenToPay("Evoker")),
				pay("Click Red Mage",
						"Red Mage can make the other CP.")
						.at(on.payingWith("Red Mage")).until(on.chosenToPay("Red Mage")),
				pay("Click Confirm",
						"The payment cost is satisfied.")
						.at(on.confirmButton()).until(on.played("Scarmiglione")),
				ask("Click Scarmiglione",
						"A Forward can block on the turn it is played. Scarmiglione has 5000 power and Knight has 3000, so "
						+ "block with Scarmiglione.")
						.at(on.yours("Scarmiglione")).when(on.choosingBlocker())
						.until(on.chosenToBlock("Scarmiglione")),
				ask("Click Block",
						"Scarmiglione is chosen. Declare the block.")
						.at(on.attackButton()).until(on.attackAnswered()),
				tell("Scarmiglione broke Knight. With Back Attack, you can surprise your opponent with a blocker after they "
						+ "attack.")
						.at(on.yours("Scarmiglione")).when(on.broken("Knight"))));
	}

	private TutorialTopic crystalTokens() {
		return new TutorialTopic("Crystal Tokens",
				TutorialStage.onTurn(9).decks(YOUR_DECK, CPU_DECK)
						.hand(GUNBREAKER, SQUIRE, SAMURAI)
						.crystals(1)
						.breakZone(IFRIT, BLACK_BELT, CLOUD, SQUIRE)
						.damage(BLACK_BELT, SQUIRE)
						.played(3, EVOKER)
						.played(5, RED_MAGE, SAMURAI)
						.played(7, CLAVAT, LUNETH)
						.played(2, CPU_EVOKER)
						.played(6, CPU_KNIGHT)
						.played(8, CPU_BARTZ)
						.cpuHand(CPU_VIKING, CPU_ARCHER)
						.cpuBreakZone(CPU_VIKING, CPU_ARCHER, CPU_GEOMANCER)
						.cpuDamage(CPU_ARCHER, CPU_VIKING),
				List.of(
				tell("Crystals are tokens that some cards give you and others let you spend. This badge counts yours, and the "
						+ "one on your opponent's side counts theirs.")
						.at(on.yourCrystals()),
				tell("You gained this Crystal when you played Clavat on an earlier turn. Crystals can't be used as CP, but you "
						+ "keep the ones you haven't spent from turn to turn.")
						.at(on.yours("Clavat")),
				ask("Click Clavat's button",
						"Clavat also has an action ability that gives you another Crystal. Use it now.")
						.at(on.abilityOf("Clavat")).until(on.paying()),
				pay("Click Evoker",
						"The ability costs 1 Fire CP, and Evoker is a Fire Backup.")
						.at(on.payingWith("Evoker")).until(on.chosenToPay("Evoker")),
				pay("Click Confirm",
						"Confirming also dulls Clavat and puts it into the Break Zone.")
						.at(on.confirmButton()).until(on.gone("Clavat")),
				tell("You have 2 Crystals now. Cards show a Crystal as 《C》.")
						.at(on.yourCrystals()),
				ask("Click Gunbreaker, then Play",
						"When Gunbreaker enters the field, you may pay 《C》. When you do so, you choose a Forward and deal it "
						+ "8000 damage.")
						.at(on.inHand("Gunbreaker")).until(on.paying()),
				pay("Click Red Mage",
						"Gunbreaker costs 3 CP. Red Mage can make the Fire CP it needs.")
						.at(on.payingWith("Red Mage")).until(on.chosenToPay("Red Mage")),
				pay("Click Squire",
						"Discard Squire for the other 2 CP.")
						.at(on.payingWith("Squire")).until(on.chosenToPay("Squire")),
				pay("Click Confirm",
						"The payment cost is satisfied.")
						.at(on.confirmButton()).until(on.played("Gunbreaker")),
				ask("Click Pay",
						"Gunbreaker is on the field, and you can pay a Crystal now. If you decline, you keep the Crystal and "
						+ "Gunbreaker deals no damage.")
						.at(on.promptButton("Pay")).until(on.choosingTarget()),
				ask("Click Bartz",
						"Bartz has 8000 power, so 8000 damage is enough to break it.")
						.at(on.cpus("Bartz")).until(on.targetChosen()),
				ask("Click Luneth's button",
						"A Crystal can also be part of an action ability's cost. Luneth can pay 《C》 and dull to deal 5000 damage "
						+ "to a Forward.")
						.at(on.abilityOf("Luneth")).when(on.broken("Bartz")).until(on.prompted()),
				ask("Click Ok",
						"This ability costs no CP, so you don't choose any cards to pay with. Ok dulls Luneth and spends your "
						+ "last Crystal.")
						.at(on.promptButton("Ok")).until(on.choosingTarget()),
				ask("Click Knight",
						"Knight has 3000 power, so 5000 damage breaks it.")
						.at(on.cpus("Knight")).until(on.targetChosen()),
				tell("You have spent both Crystals, and your opponent has no Forwards left. Only cards can give you Crystals, so a "
						+ "deck with cards like Gunbreaker and Luneth needs cards like Clavat too.")
						.at(on.yourCrystals()).when(on.broken("Knight"))));
	}

	/**
	 * Bartz stays the CPU's one active Forward throughout, so that Kujata and Bard have only the two that
	 * attacked to choose from, and Kiros has it to dull a turn later.
	 */
	private TutorialTopic alternateCosts() {
		return new TutorialTopic("Alternate Costs",
				TutorialStage.onTurn(11).decks(YOUR_DECK, CPU_DECK)
						.hand(KUJATA, EXTRA_BARD, KIROS, LAGUNA, SQUIRE, BLACK_BELT)
						.draws(SAMURAI, EVOKER)
						.breakZone(IFRIT, SAMURAI, BLACK_BELT, CLOUD, SQUIRE, TIFA)
						.damage(SQUIRE, BLACK_BELT, SAMURAI)
						.played(3, SUMMONER)
						.played(5, EARTH_EVOKER)
						.played(7, LAGUNA)
						.played(9, TERRA)
						.played(2, CPU_EVOKER)
						.played(6, CPU_CECIL)
						.played(8, CPU_TRION)
						.played(10, CPU_BARTZ)
						.cpuDull("Trion", "Cecil")
						.cpuHand(CPU_VIKING, CPU_ARCHER)
						.cpuBreakZone(CPU_VIKING, CPU_ARCHER, CPU_GEOMANCER, CPU_KNIGHT, CPU_ARCHER, CPU_VIKING, CPU_NINJA,
								CPU_KNIGHT, CPU_GEOMANCER)
						.cpuDamage(CPU_ARCHER, CPU_VIKING),
				List.of(
				tell("Kujata is a Summon that breaks a dull Forward. It costs 3 CP, but it also has an alternate cost: during "
						+ "your turn, you can dull 2 active Ice Forwards instead of paying the CP.")
						.at(on.inHand("Kujata")),
				tell("Trion and Cecil attacked you on your opponent's last turn, so they are still dull and Kujata can choose "
						+ "either of them. It can't choose Bartz, which is active.")
						.at(on.cpus("Trion")),
				ask("Click Kujata, then Play (Alt: dull 2 active Ice Forwards)",
						"When you can pay for a card in more than one way, each way has its own line in the card's menu.")
						.at(on.inHand("Kujata")).until(on.choosingTarget()),
				ask("Click Laguna",
						"Choose the Forwards to dull. Laguna and Terra are your only Ice Forwards, so choosing one dulls both.")
						.at(on.yours("Laguna")).until(on.dulled("Laguna")),
				ask("Click Trion",
						"Both Forwards are dull, so Kujata's cost is paid. Choose Trion for it to break.")
						.at(on.cpus("Trion")).when(on.choosingTarget()).until(on.targetChosen()),
				tell("Kujata broke Trion without costing you any CP. In return, Laguna and Terra can't attack or block until "
						+ "your next turn.\n"
						+ "Other alternate costs include paying 《C》 or discarding certain cards.")
						.at(on.yours("Laguna")).when(on.broken("Trion")),
				tell("Bard is a Backup that costs 1 CP. It also has an extra cost of 4 CP, 1 of them Earth, which you can pay on "
						+ "top of the 1 CP. If you do, Bard breaks a dull Forward when it enters the field.")
						.at(on.inHand("Bard")),
				ask("Click Bard, then Play (Extra Cost: Pay Earth CP + 3 CP extra)",
						"Played for just 1 CP, Bard wouldn't break anything, so choose the line with the extra cost.")
						.at(on.inHand("Bard")).until(on.paying()),
				pay("Click Evoker",
						"You pay both costs together, so you need 5 CP: 1 Ice for Bard, 1 Earth for the extra cost and 3 of any "
						+ "Element. Evoker is an Earth Backup.")
						.at(on.payingWith("Evoker")).until(on.chosenToPay("Evoker")),
				pay("Click Laguna",
						"Laguna is an Ice card. You can't play it while another Laguna is on your field, so it is a good card to "
						+ "discard.")
						.at(on.payingWith("Laguna")).until(on.chosenToPay("Laguna")),
				pay("Click Squire",
						"Discard Squire for the last 2 CP.")
						.at(on.payingWith("Squire")).until(on.chosenToPay("Squire")),
				pay("Click Confirm",
						"The payment cost is satisfied.")
						.at(on.confirmButton()).until(on.played("Bard")),
				ask("Click Cecil",
						"Bard entered the field with its extra cost paid. Choose Cecil for it to break.")
						.at(on.cpus("Cecil")).when(on.choosingTarget()).until(on.targetChosen()),
				tell("Kiros costs 3 CP, but it also has Warp 1. You can pay its Warp cost of 1 Ice CP instead, and it will enter "
						+ "the field on a later turn.")
						.at(on.inHand("Kiros")).when(on.broken("Cecil")),
				ask("Click Kiros, then Play (Warp 1)",
						"Play Kiros for its Warp cost.")
						.at(on.inHand("Kiros")).until(on.paying()),
				pay("Click Summoner",
						"Summoner is your last active Backup, and it can make the Ice CP.")
						.at(on.payingWith("Summoner")).until(on.chosenToPay("Summoner")),
				pay("Click Confirm Warp",
						"The payment cost is satisfied.")
						.at(on.confirmButton()).until(on.warping("Kiros")),
				tell("Kiros was removed from play with 1 Warp Counter on it, the number after Warp. One counter comes off "
						+ "at the start of your Main Phase 1 each turn, and Kiros enters the field when the last one is gone.")
						.at(on.yourRemovedCards()),
				ask("Click Next or press the Spacebar until your turn ends",
						"Kiros has only 1 counter, so it will enter the field on your next turn. End this one.")
						.at(on.nextButton()).until(on.cpusTurn()),
				watch("Your opponent is taking their turn.")
						.until(on.choosingTarget()),
				tell("Your Main Phase 1 began and Kiros's last Warp Counter came off, so Kiros entered the field. When it enters "
						+ "this way, it dulls a Character and Freezes it.")
						.at(on.yours("Kiros")),
				ask("Click Bartz",
						"Choose Bartz. It is your opponent's only Forward, so once it is dull they have nothing to block with.")
						.at(on.cpus("Bartz")).until(on.targetChosen()),
				tell("Laguna and Terra are active again, so both can attack this turn without being blocked. Paying the Warp cost "
						+ "saved you 2 CP, but you had to wait a turn for Kiros.")
						.at(on.yours("Laguna")).when(on.dulledOfCpus("Bartz"))));
	}

	/**
	 * Played from the LB deck, Zack breaks Knight, and a turn later breaks with Paladin, which has the same
	 * power, to show where it goes. Black Belt on the field is what keeps Machina from being played.
	 */
	private TutorialTopic limitBreak() {
		return new TutorialTopic("Limit Break",
				TutorialStage.onTurn(9).inMainPhase2().decks(YOUR_DECK, CPU_DECK)
						.hand(SQUIRE, SAMURAI)
						.limitDeck(ZACK, VINCENT, RED_XIII, MACHINA, MAAT, YANG, SELHTEUS, AMARANT)
						.breakZone(IFRIT, SQUIRE, CLOUD, BLACK_BELT, SQUIRE, TIFA, BLACK_MAGE, SAMURAI, EVOKER)
						.damage(BLACK_BELT, SQUIRE)
						.played(3, EVOKER)
						.played(5, RED_MAGE)
						.played(7, BLACK_BELT)
						.dull("Black Belt")
						.played(2, CPU_EVOKER)
						.played(6, CPU_KNIGHT)
						.played(8, CPU_PALADIN)
						.cpuHand(CPU_VIKING, CPU_ARCHER, CPU_GEOMANCER)
						.cpuBreakZone(CPU_VIKING, CPU_ARCHER, CPU_GEOMANCER, CPU_NINJA, CPU_ARCHER, CPU_VIKING)
						.cpuDamage(CPU_ARCHER, CPU_VIKING, CPU_EVOKER)
						.cpuAttacks("Paladin"),
				List.of(
				tell("This button opens your Limit Break (LB) deck. It holds up to 8 cards, separate from your main deck, "
						+ "and you can play any of them without drawing it first. The number shows how many you can still "
						+ "use.")
						.at(on.yourLimitDeck()),
				ask("Click LIMIT",
						"You can play a card from your LB deck whenever you could play it from your hand.")
						.at(on.yourLimitDeck()).until(on.paying()),
				pay("Click Zack",
						"Zack costs 3 CP. It also has an LB cost of 1, shown under the card.")
						.at(on.inLimitDeck("Zack")).until(on.chosenInLimitDeck("Zack")),
				pay("Click Machina",
						"To pay an LB cost of 1, turn 1 other card here face up. You can't use a face-up card again for the "
						+ "rest of the game. Machina can only be played while you have no Forwards, so it is a good card to "
						+ "give up.")
						.at(on.inLimitDeck("Machina")).until(on.chosenInLimitDeck("Machina")),
				pay("Click Confirm Cast",
						"The LB cost is satisfied. Next, you pay the 3 CP.")
						.at(on.confirmButton()).until(on.askedForCp("Red Mage")),
				pay("Click Red Mage",
						"Red Mage can make the Fire CP that Zack needs.")
						.at(on.payingWith("Red Mage")).until(on.chosenToPay("Red Mage")),
				pay("Click Squire",
						"Discard Squire for the other 2 CP.")
						.at(on.payingWith("Squire")).until(on.chosenToPay("Squire")),
				pay("Click Confirm",
						"The payment cost is satisfied.")
						.at(on.confirmButton()).until(on.played("Zack")),
				ask("Click Knight",
						"When Zack enters the field, it deals 3000 damage to a Forward. That is enough to break Knight.")
						.at(on.cpus("Knight")).when(on.choosingTarget()).until(on.targetChosen()),
				tell("You can still use 6 of your LB cards. Zack and Machina are both face up now, so playing Zack cost you "
						+ "2 of your 8.")
						.at(on.yourLimitDeck()).when(on.broken("Knight")),
				ask("Click Next or press the Spacebar",
						"Black Belt is dull because it attacked this turn. Zack can't attack on the turn you play it, but it "
						+ "can block on your opponent's turn. End your turn.")
						.at(on.nextButton()).until(on.cpusTurn()),
				watch("Your opponent is taking their turn.")
						.until(on.choosingBlocker()),
				ask("Click Zack",
						"Paladin is attacking with 7000 power, the same as Zack. If Zack blocks it, they will break each "
						+ "other.")
						.at(on.yours("Zack")).until(on.chosenToBlock("Zack")),
				ask("Click Block",
						"Zack is chosen. Declare the block.")
						.at(on.attackButton()).until(on.attackAnswered()),
				pause("Zack and Paladin broke each other. When a card from your LB deck leaves the field, it goes back to that "
						+ "deck face up instead of staying in your Break Zone.")
						.at(on.yourLimitDeck()).until(on.yourPhase(GameState.GamePhase.MAIN_1)),
				ask("Click LIMIT",
						"It's your turn again. Open your LB deck to see which cards you have left.")
						.at(on.yourLimitDeck()).until(on.paying()),
				pay("Click Close",
						"Zack and Machina are gray because they are face up. Your opponent can look at your face-up cards, but "
						+ "not at the others.")
						.at(on.closeLimitDeckButton()).until(() -> on.paymentDialog() == null),
				tell("With 6 cards left, you can play 3 more with an LB cost of 1, or 2 with an LB cost of 2. Plan which ones "
						+ "you want most, because you can't play them all.")
						.at(on.yourLimitDeck())));
	}

	/** Clive has been on the field since the turn before, so what it primes into could attack. */
	private TutorialTopic priming() {
		return new TutorialTopic("Priming",
				TutorialStage.onTurn(11).decks(YOUR_DECK, CPU_DECK)
						.hand(SQUIRE, SAMURAI)
						.draws(SQUIRE, BLACK_BELT, IFRIT_XVI)
						.breakZone(IFRIT, SQUIRE, CLOUD, BLACK_BELT, TIFA, SAMURAI, BLACK_MAGE)
						.damage(BLACK_BELT, SQUIRE)
						.played(3, EVOKER)
						.played(5, SUMMONER)
						.played(9, CLIVE)
						.played(2, CPU_EVOKER)
						.played(6, CPU_KNIGHT)
						.played(10, CPU_TRION)
						.cpuHand(CPU_VIKING, CPU_ARCHER)
						.cpuBreakZone(CPU_VIKING, CPU_ARCHER, CPU_GEOMANCER, CPU_NINJA, CPU_ARCHER, CPU_VIKING, CPU_BARTZ)
						.cpuDamage(CPU_ARCHER, CPU_VIKING, CPU_EVOKER),
				List.of(
				tell("Clive has Priming, followed by the name Ifrit (XVI) and a cost. You can pay that cost to search your deck "
						+ "for a card with that name and put it on top of Clive.")
						.at(on.yours("Clive")),
				tell("You have an Ifrit (XVI) in your deck. Playing it from your hand would cost 7 CP, but Clive's Priming cost is "
						+ "only 2 CP, and you don't have to draw Ifrit (XVI) first.")
						.at(on.yourDeck()),
				ask("Click Clive's button",
						"You can prime Clive in either of your Main Phases, as long as you don't already control an "
						+ "Ifrit (XVI).")
						.at(on.abilityOf("Clive")).until(on.paying()),
				pay("Click Evoker",
						"The Priming cost is 1 Fire CP and 1 CP of any Element. Evoker can make the Fire CP.")
						.at(on.payingWith("Evoker")).until(on.chosenToPay("Evoker")),
				pay("Click Summoner",
						"Summoner is an Ice Backup, so it can make the other CP but not the Fire CP.")
						.at(on.payingWith("Summoner")).until(on.chosenToPay("Summoner")),
				pay("Click Confirm (Prime)",
						"The payment cost is satisfied.")
						.at(on.confirmButton()).until(on.played("Ifrit (XVI)")),
				ask("Click Trion",
						"When Clive primes into Ifrit (XVI), you deal 10000 damage to one of your opponent's Forwards. Trion has "
						+ "9000 power, so choose Trion.")
						.at(on.cpus("Trion")).when(on.choosingTarget()).until(on.targetChosen()),
				tell("Clive and Ifrit (XVI) are now a single Forward with both names. Its power, abilities and everything else "
						+ "come from the card on top, so it has 10000 power.")
						.at(on.yours("Ifrit (XVI)")).when(on.broken("Trion")),
				tell("A primed Forward keeps any damage it has taken, and stays dull if it was dull. Clive was able to attack this "
						+ "turn, so Ifrit (XVI) can attack too.")
						.at(on.yours("Ifrit (XVI)")),
				tell("When a primed Forward leaves the field, both cards go to the same place, such as your Break Zone. Then the "
						+ "card that was on top is removed from play.")
						.at(on.yourBreakZone())));
	}
}
