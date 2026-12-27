package shufflingway;

import java.awt.Shape;
import java.awt.Window;
import java.util.Arrays;
import java.util.List;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JWindow;

import scraper.DeckDatabase.DeckCardDetail;
import shufflingway.dialog.StandardPaymentDialog;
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
		ScriptedOpponent cpu = new ScriptedOpponent(mw, deal.script());
		mw.opponent = cpu;

		gs.getP1MainDeck().addAll(owned(deal.you().deck(), true));
		gs.getP2MainDeck().addAll(owned(deal.cpu().deck(), false));
		gs.getP1LbDeck().addAll(owned(deal.you().limitDeck(), true));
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
		gs.getP1DamageZone().addAll(owned(deal.you().damage(), true));
		gs.getP2DamageZone().addAll(owned(deal.cpu().damage(), false));
		mw.p2DamageCount = deal.cpu().damage().size();
		gs.addP1Crystals(deal.you().crystals());
		while (gs.getCurrentPhase() != deal.phase()) gs.advancePhase();
		readyBackups(deal.turn());
		dull(deal.you().dull());
		for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
			String name = mw.p2ForwardCards.get(i).name();
			if (deal.cpu().dull().contains(name)) mw.p2ForwardStates.set(i, CardState.DULL);
			mw.p2ForwardDamage.set(i, deal.cpu().hurt().getOrDefault(name, 0));
		}

		mw.refreshP1DeckLabel();
		mw.refreshP1LimitLabel();
		mw.refreshP1HandLabel();
		mw.refreshP1BreakLabel();
		mw.refreshP2DeckLabel();
		mw.refreshP2HandCountLabel();
		mw.refreshP2BreakLabel();
		mw.refreshDamageZoneSlots(true);
		mw.refreshDamageZoneSlots(false);
		mw.refreshCrystalDisplays();
		mw.refreshAllForwardSlots();
		mw.refreshAllP2ForwardSlots();
		mw.refreshPhaseTracker();
		mw.startSlotButtonSync();
		mw.startMainPhaseAutoAdvance();   // passes priority on once the player has used it
		mw.frame.validate();   // puts the new cards in their places now, for the coach to keep clear of
		boolean yourTurn = gs.getCurrentPlayer() == GameState.Player.P1;
		mw.nextPhaseButton.setEnabled(yourTurn);
		if (!yourTurn) cpu.enterP2AttackPhase();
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
		} else if (card.isMonster()) {
			if (isP1) mw.placeCardInMonsterZone(card); else mw.placeP2CardInMonsterZone(card);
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

	/** Dulls the player's Forwards and Backups of these names. */
	private void dull(List<String> names) {
		for (int i = 0; i < mw.p1ForwardCards.size(); i++)
			if (names.contains(mw.p1ForwardCards.get(i).name())) mw.p1ForwardStates.set(i, CardState.DULL);
		for (int i = 0; i < mw.p1BackupCards.length; i++) {
			if (mw.p1BackupCards[i] == null || !names.contains(mw.p1BackupCards[i].name())) continue;
			mw.p1BackupStates[i] = CardState.DULL;
			mw.refreshP1BackupSlot(i);
		}
	}

	// -------------------------------------------------------------------------
	// What is on screen
	// -------------------------------------------------------------------------

	@Override public JFrame     frame()           { return mw.frame; }
	@Override public JButton    nextButton()      { return mw.nextPhaseButton; }
	@Override public JButton    attackButton()    { return mw.attackButton; }
	@Override public JButton    skipButton()      { return mw.skipAttackButton; }
	@Override public JComponent phaseTracker()    { return mw.phaseTracker; }
	@Override public JComponent cardPreview()     { return mw.cardPreviewPanel; }
	@Override public JComponent gameLog()         { return mw.gameLog; }
	@Override public JComponent yourSide()        { return mw.p1ZonesPanel; }
	@Override public JComponent yourForwardZone() { return mw.p1ForwardPanel; }
	@Override public JComponent yourBackupZone()  { return (JComponent) mw.p1BackupLabels[0].getParent(); }
	@Override public JComponent yourDamageZone()  { return mw.p1DamageSlotPanel; }
	@Override public JComponent yourDeck()        { return mw.p1DeckLabel; }
	@Override public JComponent yourBreakZone()   { return mw.p1BreakLabel; }
	@Override public JComponent yourCornerBar()   { return (JComponent) mw.p1LimitButton.getParent(); }
	@Override public JComponent yourLimitDeck()   { return mw.p1LimitButton; }
	@Override public JComponent yourCrystals()    { return mw.p1CrystalDisplay; }
	@Override public JComponent yourRemovedCards() { return mw.p1RemoveButton; }
	@Override public JComponent cpuDeck()         { return mw.p2DeckLabel; }
	@Override public JComponent cpuBreakZone()    { return mw.p2BreakLabel; }
	@Override public JComponent yourDamage(int n) { return mw.p1DamageSlots[n - 1]; }
	@Override public JComponent cpuDamage(int n)  { return mw.p2DamageSlots[n - 1]; }
	@Override public PlayerHandFanPanel yourHand() { return mw.p1HandFan; }

	@Override
	public JWindow stackWindow() {
		return mw.stackWindow != null && mw.stackWindow.window().isShowing() ? mw.stackWindow.window() : null;
	}

	@Override public JButton respondButton() { return stackWindow() == null ? null : mw.stackWindow.respondButton(); }
	@Override public JButton letHappenButton() { return stackWindow() == null ? null : mw.stackWindow.okButton(); }

	@Override
	public JButton useExBurstButton() {
		for (Window w : mw.frame.getOwnedWindows())
			if (w.isShowing() && w instanceof JDialog d
					&& StandardPaymentDialog.part(d.getContentPane(), AutoAbilityTriggers.EX_BURST_OK) instanceof JButton ok) return ok;
		return null;
	}

	@Override
	public JDialog effectPrompt() {
		for (Window w : mw.frame.getOwnedWindows())
			if (w.isShowing() && w instanceof JDialog d && MainWindow.EFFECT_PROMPT.equals(d.getName())) return d;
		return null;
	}

	@Override
	public FieldSlotLabel slotOf(CardData card, boolean isP1) {
		return mw.findFieldSlotLabel(card, isP1) instanceof FieldSlotLabel slot ? slot : null;
	}

	@Override public Shape keywordIconsOf(FieldSlotLabel slot) { return MainWindow.traitTabsShape(slot); }

	@Override
	public int liftOf(FieldSlotLabel slot) { return mw.slotLift == null ? 0 : mw.slotLift.offset(slot); }

	// -------------------------------------------------------------------------
	// What has happened
	// -------------------------------------------------------------------------

	@Override public GameState state() { return mw.gameState; }

	@Override public boolean isSettled() { return mw.isBoardSettled() && !mw.damageNumbers.isBusy(); }

	@Override public boolean isResponding()     { return mw.p1IsRespondingToStack; }
	@Override public boolean isChoosingTarget() { return mw.fieldTargetingActive; }

	@Override
	public boolean isAsking() {
		return (stackWindow() != null || isChoosingTarget() || useExBurstButton() != null || effectPrompt() != null)
				&& !mw.damageNumbers.isBusy();
	}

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

	@Override
	public boolean isAnsweringAttack() {
		return mw.gameState.getCurrentPlayer() == GameState.Player.P2 && mw.p1IsHoldingCombatPriority();
	}

	@Override public boolean isChoosingBlocker() { return mw.p1InBlockDeclaration(); }

	@Override
	public boolean isChosenToBlock(CardData forward) {
		int i = mw.p1ForwardCards.indexOf(forward);
		return i >= 0 && mw.p1ChosenBlockerCode() == ForwardTarget.slotCode(ForwardTarget.CardZone.FORWARD, i);
	}

	@Override public boolean isCpuWaiting() { return mw.opponent instanceof ScriptedOpponent cpu && cpu.isWaiting(); }
	@Override public void    letCpuGoOn()   { if (mw.opponent instanceof ScriptedOpponent cpu) cpu.goOn(); }
}
