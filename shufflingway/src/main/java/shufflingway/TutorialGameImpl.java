package shufflingway;

import java.util.Arrays;
import java.util.List;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;

import scraper.DeckDatabase.DeckCardDetail;
import shufflingway.graphics.FieldSlotLabel;
import shufflingway.graphics.PlayerHandFanPanel;
import shufflingway.tutorial.TutorialGame;

/** {@link TutorialGame} on a {@link MainWindow}. */
final class TutorialGameImpl implements TutorialGame {

	private final MainWindow mw;

	TutorialGameImpl(MainWindow mw) { this.mw = mw; }

	// -------------------------------------------------------------------------
	// Dealing
	// -------------------------------------------------------------------------

	@Override public void leave(Runnable next) { mw.leaveGame(next); }
	@Override public void reset()              { mw.resetForNewGame(); }

	@Override public CardData print(DeckCardDetail card) { return MainWindow.buildCardData(card); }

	@Override public void tutorialClosed()        { mw.tutorial = null; }
	@Override public int  cpuPassMs()             { return mw.p2AutoPassMs; }
	@Override public void setCpuPassMs(int ms)    { mw.p2AutoPassMs = ms; }

	@Override
	public void deal(Deal deal) {
		mw.resetForNewGame();
		GameState gs = mw.gameState;
		mw.opponent = new ScriptedOpponent(mw, deal.plays(), deal.blocks());

		gs.getP1MainDeck().addAll(owned(deal.you().deck(), true));
		gs.getP2MainDeck().addAll(owned(deal.cpu().deck(), false));
		gs.keepHand(owned(deal.you().hand(), true));
		gs.getP2Hand().addAll(owned(deal.cpu().hand(), false));

		gs.startFirstTurn(GameState.Player.P1);
		for (int t = 1; t <= deal.turn(); t++) {
			while (gs.getTurnNumber() < t || gs.getCurrentPhase() != GameState.GamePhase.MAIN_1) gs.advancePhase();
			boolean isP1 = t % 2 == 1;
			Seat whose = isP1 ? deal.you() : deal.cpu();
			for (CardData c : owned(whose.field().getOrDefault(t, List.of()), isP1)) seat(c, isP1);
		}
		for (CardData c : owned(deal.you().breakZone(), true))  mw.addToBreakZone(c);
		for (CardData c : owned(deal.cpu().breakZone(), false)) mw.addToBreakZone(c);
		readyBackups(deal.turn());

		mw.refreshP1DeckLabel();
		mw.refreshP1HandLabel();
		mw.refreshP1BreakLabel();
		mw.refreshP2DeckLabel();
		mw.refreshP2HandCountLabel();
		mw.refreshP2BreakLabel();
		mw.refreshAllForwardSlots();
		mw.refreshAllP2ForwardSlots();
		mw.refreshPhaseTracker();
		mw.startSlotButtonSync();
		mw.nextPhaseButton.setEnabled(true);
	}

	private List<CardData> owned(List<CardData> cards, boolean isP1) {
		for (CardData c : cards) mw.gameState.getIdentity().put(c, isP1);
		return cards;
	}

	/** Seats a card without the abilities its arrival would trigger: it arrived turns ago. */
	private void seat(CardData card, boolean isP1) {
		mw.suppressAutoAbilityForNextCards = 1;
		if (card.isBackup()) {
			if (isP1) mw.placeCardInFirstBackupSlot(card); else mw.placeP2CardInFirstBackupSlot(card);
		} else {
			if (isP1) mw.placeCardInForwardZone(card); else mw.placeP2CardInForwardZone(card);
		}
	}

	/** A Backup enters dull and is ready by its player's next turn, which for all but this turn's has come. */
	private void readyBackups(int turn) {
		for (int i = 0; i < mw.p1BackupCards.length; i++)
			if (mw.p1BackupCards[i] != null && mw.p1BackupPlayedOnTurn[i] != turn) mw.p1BackupStates[i] = CardState.ACTIVE;
		for (int i = 0; i < mw.p2BackupCards.length; i++)
			if (mw.p2BackupCards[i] != null) mw.p2BackupStates[i] = CardState.ACTIVE;
		for (int i = 0; i < mw.p1BackupCards.length; i++) mw.refreshP1BackupSlot(i);
		for (int i = 0; i < mw.p2BackupCards.length; i++) mw.refreshP2BackupSlot(i);
	}

	// -------------------------------------------------------------------------
	// What is on screen
	// -------------------------------------------------------------------------

	@Override public JFrame     frame()          { return mw.frame; }
	@Override public JButton    nextButton()     { return mw.nextPhaseButton; }
	@Override public JButton    attackButton()   { return mw.attackButton; }
	@Override public JComponent phaseTracker()   { return mw.phaseTracker; }
	@Override public JComponent yourBreakZone()  { return mw.p1BreakLabel; }
	@Override public JComponent cpuDeck()        { return mw.p2DeckLabel; }
	@Override public JComponent cpuDamage(int n) { return mw.p2DamageSlots[n - 1]; }
	@Override public PlayerHandFanPanel yourHand() { return mw.p1HandFan; }

	@Override
	public FieldSlotLabel slotOf(CardData card, boolean isP1) {
		return mw.findFieldSlotLabel(card, isP1) instanceof FieldSlotLabel slot ? slot : null;
	}

	@Override
	public int liftOf(FieldSlotLabel slot) { return mw.slotLift == null ? 0 : mw.slotLift.offset(slot); }

	// -------------------------------------------------------------------------
	// What has happened
	// -------------------------------------------------------------------------

	@Override public GameState state() { return mw.gameState; }

	@Override public boolean isSettled() { return mw.isBoardSettled() && !mw.damageNumbers.isBusy(); }

	@Override public List<CardData> fieldCards(boolean isP1) { return mw.fieldCards(isP1); }
	@Override public List<CardData> yourBackups()            { return Arrays.asList(mw.p1BackupCards); }

	@Override
	public boolean isDull(CardData card, boolean isP1) { return mw.fieldSlotState(card, isP1) == CardState.DULL; }

	@Override
	public boolean isChosenToAttack(CardData forward) {
		int i = mw.p1ForwardCards.indexOf(forward);
		return i >= 0 && mw.p1AttackSelection.contains(ForwardTarget.slotCode(ForwardTarget.CardZone.FORWARD, i));
	}

	@Override public boolean isDeclaringAttacks() { return mw.attackSubStep == 1; }
	@Override public boolean isAttackUnderWay()   { return !mw.p1DeclaredAttackers.isEmpty(); }
}
