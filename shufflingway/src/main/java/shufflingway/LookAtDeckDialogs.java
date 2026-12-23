package shufflingway;

import java.awt.AlphaComposite;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JToggleButton;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;

import shufflingway.dialog.CardGridPane;
import shufflingway.graphics.CardAnimation;
import static shufflingway.graphics.CardAnimation.CARD_H;
import static shufflingway.graphics.CardAnimation.CARD_W;
import shufflingway.net.ChoiceKind;

/**
 * Modal dialogs that implement the "Look at the top N cards of your deck" family of effects.
 *
 * <p>Constructed by {@code MainWindow} and invoked through the
 * {@link GameContext#lookAtTopDeck(LookConfig)} bridge.  All callbacks into the
 * main window (logging, zoom, UI refreshes) are supplied via the {@link Callbacks} record.
 */
class LookAtDeckDialogs {

    /**
     * Callbacks into MainWindow for UI side-effects.
     *
     * @param log           append a line to the game log
     * @param showZoom      show the card-zoom overlay for the given image URL
     * @param hideZoom      dismiss the card-zoom overlay
     * @param refreshP1Deck refresh P1's deck-count label
     * @param refreshP2Deck refresh P2's deck-count label
     * @param refreshP1Hand refresh P1's hand label / count
     * @param refreshP2Hand refresh P2's hand count label
     * @param refreshP1Break refresh P1's break-zone label
     * @param refreshP2Break refresh P2's break-zone label
     * @param cardbackImage supplier for the current cardback image
     * @param animateDraw   triggers a deck→hand slide animation for the given player (isP1)
     * @param animateMill   triggers a deck→break-zone slide animation for the given player (isP1)
     * @param decide        puts a question to a seat and returns the answer — {@code MainWindow.decide}.
     *                      These dialogs ask the local player; who else might be sitting in the
     *                      seat, and how their answer gets here, is not their business
     * @param deckToBreakZone puts a card taken off its owner's deck into the Break Zone —
     *                      {@code MainWindow.addToBreakZoneFromDeck}, so the replacements on that
     *                      move (15-127H Ace's "remove it from the game instead") apply to a look's
     *                      discards as to any other card
     * @param mayEnterField whether a revealed card may be played onto a seat's field beside the cards
     *                      already picked to enter with it — {@code MainWindow.effectMayPlayAlongside}
     */
    record Callbacks(
            Consumer<String>  log,
            Consumer<String>  showZoom,
            Runnable          hideZoom,
            Runnable          refreshP1Deck,
            Runnable          refreshP2Deck,
            Runnable          refreshP1Hand,
            Runnable          refreshP2Hand,
            Runnable          refreshP1Break,
            Runnable          refreshP2Break,
            Supplier<Image>   cardbackImage,
            Consumer<Boolean> animateDraw,
            Consumer<Boolean> animateMill,
            Function<PlayerChoice, List<Integer>> decide,
            Consumer<CardData> deckToBreakZone,
            FieldEntry        mayEnterField
    ) {}

    /** Whether {@code card} may enter {@code isP1}'s field together with {@code alongside}. */
    @FunctionalInterface
    interface FieldEntry {
        boolean admits(CardData card, List<CardData> alongside, boolean isP1);
    }

    private final JFrame     frame;
    private final GameState  gameState;
    private final Callbacks  cb;
    /**
     * The card the last look put into the Break Zone, or {@code null} when it put none there —
     * 30-074C Garland's "If the card put into the Break Zone is a Job Princess".
     */
    private CardData lastPutIntoBreakZone;

    CardData lastPutIntoBreakZone() { return lastPutIntoBreakZone; }

    LookAtDeckDialogs(JFrame frame, GameState gameState, Callbacks cb) {
        this.frame     = frame;
        this.gameState = gameState;
        this.cb        = cb;
    }

    // ── Convenience forwarders ──────────────────────────────────────────────────

    private void log(String msg)      { cb.log().accept(msg); }

    /**
     * Component text with any glyph the pixel font lacks — the "→" on the destination toggles —
     * drawn from a fallback font. Plain text is returned untouched, so only the arrow-bearing
     * labels pay for Swing's HTML rendering.
     */
    private static String txt(String s) { return FontLoader.htmlWithFallback(s); }

    /**
     * A centred label that draws its text over a 1px black shadow, so light colours stay legible
     * against the dialog's default background.
     */
    private static JLabel shadowedLabel(String text, float fontSize, Color fg) {
        JLabel label = new JLabel(text, SwingConstants.CENTER) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                        RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.setFont(getFont());
                FontMetrics fm = g2.getFontMetrics();
                String s = getText();
                int x = (getWidth() - fm.stringWidth(s)) / 2;
                int y = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
                g2.setColor(new Color(0, 0, 0, 190));
                g2.drawString(s, x + 1, y + 1);
                g2.setColor(getForeground());
                g2.drawString(s, x, y);
                g2.dispose();
            }
        };
        label.setFont(FontLoader.loadPixelFont(fontSize));
        label.setForeground(fg);
        return label;
    }
    private void showZoom(String url) { cb.showZoom().accept(url); }
    private void hideZoom()           { cb.hideZoom().run(); }

    // ── Public entry point ──────────────────────────────────────────────────────

    /**
     * Resolves the effect described by {@code config} for the player at seat {@code isP1}, and
     * returns the card it put into their hand — {@code null} when it adds none, and when the deck
     * was empty. Riders that act on what was taken — Lunafreya 23-129H's "if the card added to
     * your hand has an EX Burst" — need to know which card that was.
     *
     * @param p2IsCpu whether the opposing seat is the built-in AI. Only the top/bottom ordering
     *                dialog cares: it runs a countdown so a human opponent is not left waiting,
     *                and the AI is not waiting for anything
     */
    CardData show(LookConfig config, boolean isP1, boolean p2IsCpu) {
        // Whose deck is looked at, which is not always whose seat is deciding: Keiss 12-095R looks
        // at the opponent's deck and its controller still makes the choice. Everything downstream
        // already takes the deck as an argument, so pointing it across the table changes nothing
        // else — the arrangement is still indices into the cards that were peeked.
        boolean lookAtP1Deck = config.opponentDeck() != isP1;
        Deque<CardData> deck = lookAtP1Deck ? gameState.getP1MainDeck() : gameState.getP2MainDeck();
        int n = Math.min(config.count(), deck.size());
        lastPutIntoBreakZone = null;
        if (n == 0) { log("Look at top: deck is empty."); return null; }

        List<CardData> peeked = new ArrayList<>();
        for (CardData c : deck) { peeked.add(c); if (peeked.size() >= n) break; }

        // "Reveal" is public — both players are entitled to see the cards, so they go to the
        // shared log whoever is looking. "Look at" is private to the controller, so P2's cards
        // never reach the log the human at P1's seat reads. The same distinction decides whether
        // the moves themselves are logged card by card or only counted.
        boolean namesArePublic = isP1 || config.reveal();
        if (namesArePublic)
            log((config.reveal() ? "Reveal" : "Look at") + " top " + n + " card(s): " +
                    peeked.stream().map(CardData::name)
                          .collect(java.util.stream.Collectors.joining(", ")));

        // The choice belongs to whoever controls the effect, and all three kinds of player answer
        // it the same way from here: as a DeckLookDecision over the peeked cards. Which is why the
        // dialogs below only build one and never move a card themselves — a decision made at this
        // seat has to be transmittable, and one made elsewhere has to be applicable.
        List<Integer> answer = cb.decide().apply(
                PlayerChoice.by(isP1, ChoiceKind.DECK_LOOK)
                        .prompting("Waiting for your opponent to look at the top " + n
                                + " card(s) of their deck...")
                        .locally(() -> askDeckLook(config, peeked, p2IsCpu).toAnswer())
                        .byCpu(()   -> cpuDeckLook(config, peeked).toAnswer())
                        .legalWhen(a -> DeckLookDecision.fromAnswer(a, n) != null,
                                "that is not an arrangement of the " + n
                                + " card(s) on top of their deck here"));

        DeckLookDecision decision = DeckLookDecision.fromAnswer(answer, n);
        // Nothing usable came back — a remote answer already reported as a desync, or a seat that
        // declined. Leaving the cards on top is the one outcome that changes nothing.
        if (decision == null) decision = DeckLookDecision.keepOnTop(n);
        CardData taken = applyDeckLook(decision, peeked, deck, isP1, namesArePublic,
                config.reveal(), config.action(), null);
        // applyDeckLook refreshes the decider's own deck label, which is the looked-at one in every
        // case but this: a look across the table put its cards back into the other player's deck.
        if (config.opponentDeck()) {
            if (lookAtP1Deck) cb.refreshP1Deck().run(); else cb.refreshP2Deck().run();
        }
        return taken;
    }

    /**
     * Asks the local player what to do with the cards they just looked at, <em>without moving any
     * of them</em>. Every branch returns an arrangement for {@link #applyDeckLook} to carry out,
     * because the same answer may have to be sent to the other client and applied there too.
     */
    private DeckLookDecision askDeckLook(LookConfig config, List<CardData> peeked, boolean p2IsCpu) {
        return switch (config.action()) {
            case PEEK               -> showPeek(peeked);
            case BREAK_OR_KEEP      -> showBreakOrKeep(peeked.get(0));
            case BOTTOM_OR_KEEP     -> showBottomOrKeep(peeked.get(0));
            case RETURN_TOP_ORDERED -> showReturnTopOrdered(peeked);
            case ADD_TO_HAND_REST_BOTTOM              -> showOneRestBottom(peeked, false);
            case ONE_TO_BREAK_REST_BOTTOM             -> showOneRestBottom(peeked, true);
            case ADD_TO_HAND_ONE_TO_BREAK_REST_BOTTOM -> showAddToHandOneToBreakRestBottom(peeked);
            case ADD_TO_HAND_ONE_TO_BOTTOM_REST_TOP   -> showAddToHandSlotted(peeked, config.action());
            case ADD_TO_HAND_REST_BREAK               -> showAddToHandRestBreak(peeked, config);
            case TOP_OR_BOTTOM_ORDERED                -> showTopOrBottom(peeked, !p2IsCpu);
            case PICK_ONE_TOP_REST_BOTTOM             -> showPickOneTopRestBottom(peeked);
        };
    }

    /**
     * The AI's answer: simple, safe defaults — keep private looks on top in the order they came,
     * and for effects that pull a card to hand, take the topmost one the ability allows.
     *
     * <p>Pure, and deliberately so. It used to be written as deck mutations inside a P2-only
     * branch, which is how the multiplayer case ended up with nothing to fall back to but a
     * placeholder that left the cards where they were.
     */
    private static DeckLookDecision cpuDeckLook(LookConfig config, List<CardData> peeked) {
        int n = peeked.size();
        return switch (config.action()) {
            // Keep them on top, in the order they were peeked — no deck change at all.
            case PEEK, RETURN_TOP_ORDERED, TOP_OR_BOTTOM_ORDERED, BREAK_OR_KEEP, BOTTOM_OR_KEEP ->
                    DeckLookDecision.keepOnTop(n);

            case PICK_ONE_TOP_REST_BOTTOM ->
                    new DeckLookDecision(List.of(), List.of(), List.of(0), range(1, n));

            case ADD_TO_HAND_REST_BOTTOM ->
                    new DeckLookDecision(List.of(0), List.of(), List.of(), range(1, n));

            // The first card of the Job the payoff asks for (30-074C Garland's Job Princess draws a
            // card), else the topmost: the rest all go to the bottom, so which one is broken matters
            // only to the payoff.
            case ONE_TO_BREAK_REST_BOTTOM -> {
                int pick = 0;
                if (config.breakJob() != null)
                    for (int i = 0; i < n; i++)
                        if (CardFilters.meetsJobFilter(peeked.get(i), config.breakJob())) { pick = i; break; }
                List<Integer> bottom = new ArrayList<>();
                for (int i = 0; i < n; i++) if (i != pick) bottom.add(i);
                yield new DeckLookDecision(List.of(), List.of(pick), List.of(), bottom);
            }

            case ADD_TO_HAND_ONE_TO_BREAK_REST_BOTTOM ->
                    new DeckLookDecision(List.of(0), n > 1 ? List.of(1) : List.of(),
                            List.of(), range(2, n));

            // Topmost to hand, the next to the bottom, the remainder back on top — the same
            // take-the-top default the other add actions use, over Astrologian's destinations.
            case ADD_TO_HAND_ONE_TO_BOTTOM_REST_TOP ->
                    new DeckLookDecision(List.of(0), List.of(), range(2, n),
                            n > 1 ? List.of(1) : List.of());

            case ADD_TO_HAND_REST_BREAK -> {
                // The topmost cards the ability qualifies, not simply the topmost — a filtered
                // effect ("Add 1 Category VII card among them") may not reach the first one, and
                // may not reach any of them. Takes handCount of them (16-094C Palmer takes 2),
                // stopping early when too few qualify rather than padding with ineligible cards.
                List<Integer> keep = new ArrayList<>();
                for (int i = 0; i < n && keep.size() < config.handCount(); i++)
                    if (config.eligibleForHand(peeked.get(i))) keep.add(i);
                List<Integer> broken = new ArrayList<>();
                for (int i = 0; i < n; i++) if (!keep.contains(i)) broken.add(i);
                yield new DeckLookDecision(keep, broken, List.of(), List.of());
            }
        };
    }

    /** {@code [from, to)} as a list, for the fixed AI arrangements above. */
    private static List<Integer> range(int from, int to) {
        List<Integer> out = new ArrayList<>(Math.max(0, to - from));
        for (int i = from; i < to; i++) out.add(i);
        return out;
    }

    /**
     * Moves the peeked cards where {@code decision} says, and returns the one that reached hand.
     *
     * <p>The single place a look-at-deck effect touches the game state, whoever decided it. The
     * cards come off the top first and go back in destination order, so an arrangement that
     * returns them all to the top in their original order is genuinely a no-op.
     *
     * @param namesArePublic false for a private look the opponent controls — the moves are then
     *                       logged by count, because naming the cards would show the human at this
     *                       seat cards they are not entitled to see
     * @param revealed       the cards were revealed to both players, not looked at. Unlike
     *                       {@code namesArePublic}, which is true for every look of this seat's own,
     *                       it reads the same on both clients
     * @param playOntoField  puts a card into play for the seat at {@code isP1}; required only when
     *                       the decision names one, and it is the caller's because which zone a
     *                       card enters is the effect's business, not this one's
     */
    private CardData applyDeckLook(DeckLookDecision decision, List<CardData> peeked,
            Deque<CardData> deck, boolean isP1, boolean namesArePublic, boolean revealed,
            LookConfig.LookAction action, Consumer<CardData> playOntoField) {
        return applyDeckLook(decision, peeked, deck, isP1, namesArePublic, revealed, action,
                playOntoField, RevealTake.FIELD);
    }

    private CardData applyDeckLook(DeckLookDecision decision, List<CardData> peeked,
            Deque<CardData> deck, boolean isP1, boolean namesArePublic, boolean revealed,
            LookConfig.LookAction action, Consumer<CardData> playOntoField, RevealTake take) {
        int n = peeked.size();
        // An arrangement that puts every card back on top in the order it was found moved nothing,
        // and saying so would only repeat the "Look at top N" line already in the log.
        boolean moved = !decision.equals(DeckLookDecision.keepOnTop(n));
        boolean name  = namesArePublic && moved;
        // Asked before the cards come off: putting them back forgets what was known of them.
        boolean loneCardWasKnown = n == 1 && gameState.isKnownInDeck(peeked.get(0));

        for (int i = 0; i < n; i++) deck.pollFirst();

        CardData handCard = null;
        for (int i : decision.toHand()) {
            CardData c = peeked.get(i);
            if (handCard == null) handCard = c;
            if (isP1) gameState.getP1Hand().add(c); else gameState.getP2Hand().add(c);
            if (name) log(c.name() + " → hand");
        }
        lastPutIntoBreakZone = null;
        for (int i : decision.toBreak()) {
            CardData c = peeked.get(i);
            if (lastPutIntoBreakZone == null) lastPutIntoBreakZone = c;
            // A card in a deck belongs to that deck's player, which is where the Break Zone send
            // finds its owner.
            gameState.getIdentity().putIfAbsent(c, isP1);
            cb.deckToBreakZone().accept(c);
            if (name) log(c.name() + " → Break Zone");
        }
        // toTop is topmost first, so it is pushed back in reverse.
        List<Integer> top = decision.toTop();
        for (int k = top.size() - 1; k >= 0; k--) deck.addFirst(peeked.get(top.get(k)));
        // What both players know of the cards back on top. A reveal showed them all, and the shared
        // log names the order they went back in. A look at one card cannot rearrange it out of
        // sight, so if it was known and went back on top, it is still known. A look at several may
        // have reordered them unseen, so whatever was known of them is forgotten.
        for (int i : top)
            if (revealed || loneCardWasKnown) gameState.noteKnownInDeck(peeked.get(i));
        if (name && !top.isEmpty()) log("→ Top of deck (topmost first): " + names(peeked, top));
        for (int i : decision.toBottom()) {
            deck.addLast(peeked.get(i));
            if (name) log(peeked.get(i).name() + " → bottom of deck");
        }

        if (!namesArePublic) log(privateSummary(decision, n));

        if (!decision.toHand().isEmpty()) {
            if (isP1) cb.refreshP1Hand().run(); else cb.refreshP2Hand().run();
        }
        if (!decision.toBreak().isEmpty()) {
            if (isP1) cb.refreshP1Break().run(); else cb.refreshP2Break().run();
        }
        // Only this one action has ever animated the cards it moves. Left as it was rather than
        // made uniform: an animation is not free here — it runs against the turn-flow gate — and
        // spreading it to eight more effects is a change to make deliberately, not in passing.
        if (action == LookConfig.LookAction.ADD_TO_HAND_ONE_TO_BREAK_REST_BOTTOM) {
            if (!decision.toHand().isEmpty())  cb.animateDraw().accept(isP1);
            if (!decision.toBreak().isEmpty()) cb.animateMill().accept(isP1);
        }
        if (isP1) cb.refreshP1Deck().run(); else cb.refreshP2Deck().run();

        // Played last, and after the deck has been put back together: entering play can fire an
        // entry trigger, and one that looks at the deck has to see the arrangement just made
        // rather than a deck still missing its top N cards.
        // Named unconditionally: a card that enters play is on the board for both players to see,
        // so withholding it from a private look's log would hide nothing.
        for (int i : decision.toField()) {
            CardData c = peeked.get(i);
            log(c.name() + " " + take.logVerb());
            if (playOntoField != null) playOntoField.accept(c);
        }
        return handCard;
    }

    /**
     * What the opponent did with a private look, said without naming any of the cards — the human
     * at this seat is not entitled to see them, and the log is shared.
     */
    private static String privateSummary(DeckLookDecision decision, int n) {
        List<String> parts = new ArrayList<>();
        if (!decision.toHand().isEmpty())
            parts.add("takes " + decision.toHand().size() + " to hand");
        if (!decision.toBreak().isEmpty())
            parts.add("sends " + decision.toBreak().size() + " to the Break Zone");
        if (!decision.toBottom().isEmpty())
            parts.add("returns " + decision.toBottom().size() + " to the bottom");
        // A card played onto the field is public the moment it lands, so it is not summarised
        // here — applyDeckLook logs it by name whatever the look's privacy was.
        String looks = "[P2] looks at the top " + n + " card(s) of their deck";
        return parts.isEmpty() ? looks + "." : looks + " and " + String.join(", ", parts) + ".";
    }

    private static String names(List<CardData> peeked, List<Integer> indices) {
        return indices.stream().map(i -> peeked.get(i).name())
                .collect(java.util.stream.Collectors.joining(", "));
    }

    /** Position of {@code card} in {@code peeked} by identity — two copies are distinct here. */
    private static int peekIndexOf(List<CardData> peeked, CardData card) {
        for (int i = 0; i < peeked.size(); i++) if (peeked.get(i) == card) return i;
        return -1;
    }

    /** The peek indices of {@code cards}, in the order given, skipping anything not peeked. */
    private static List<Integer> peekIndices(List<CardData> peeked, List<CardData> cards) {
        List<Integer> out = new ArrayList<>(cards.size());
        for (CardData c : cards) {
            int i = peekIndexOf(peeked, c);
            if (i >= 0) out.add(i);
        }
        return out;
    }

    /**
     * Membership by identity, for the selections these dialogs build up.
     *
     * <p>Two copies of the same card are two cards — a selection that merged them would
     * silently hold one of them and report the other as already selected.
     * That matters more than it used to: a decision has to be a permutation of the peeked cards,
     * and a lost copy is now a rejected answer rather than a slightly odd dialog.
     */
    private static boolean holdsIdentity(List<CardData> list, CardData card) {
        for (CardData c : list) if (c == card) return true;
        return false;
    }

    /** Removes {@code card} by identity; a value-equal second copy stays. */
    private static void dropIdentity(List<CardData> list, CardData card) {
        for (int i = 0; i < list.size(); i++)
            if (list.get(i) == card) { list.remove(i); return; }
    }

    // ── Dialog implementations ──────────────────────────────────────────────────

    private DeckLookDecision showBreakOrKeep(CardData top) {
        JDialog dlg = new JDialog(frame, "Top of Deck — " + top.name(), true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JLabel cardLbl = makeCardLabel(top.imageUrl());
        cardLbl.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { showZoom(top.imageUrl()); }
            @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
        });

        boolean[] sendToBreak = { false };
        JButton breakBtn = new JButton("Break Zone");
        breakBtn.setFont(FontLoader.loadPixelFont(11));
        breakBtn.addActionListener(ae -> { sendToBreak[0] = true; hideZoom(); dlg.dispose(); });
        JButton keepBtn = new JButton("Keep on Top");
        keepBtn.setFont(FontLoader.loadPixelFont(11));
        keepBtn.addActionListener(ae -> { hideZoom(); dlg.dispose(); });

        JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        south.add(breakBtn); south.add(keepBtn);
        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(cardLbl, BorderLayout.CENTER);
        dlg.getContentPane().add(south,   BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        dlg.setVisible(true);

        return sendToBreak[0]
                ? new DeckLookDecision(List.of(), List.of(0), List.of(), List.of())
                : DeckLookDecision.keepOnTop(1);
    }

    private DeckLookDecision showBottomOrKeep(CardData top) {
        JDialog dlg = new JDialog(frame, "Top of Deck — " + top.name(), true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JLabel cardLbl = makeCardLabel(top.imageUrl());
        cardLbl.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { showZoom(top.imageUrl()); }
            @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
        });

        boolean[] moveToBottom = { false };
        JButton bottomBtn = new JButton("Move to Bottom");
        bottomBtn.setFont(FontLoader.loadPixelFont(11));
        bottomBtn.addActionListener(ae -> { moveToBottom[0] = true; hideZoom(); dlg.dispose(); });
        JButton keepBtn = new JButton("Keep on Top");
        keepBtn.setFont(FontLoader.loadPixelFont(11));
        keepBtn.addActionListener(ae -> { hideZoom(); dlg.dispose(); });

        JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        south.add(bottomBtn); south.add(keepBtn);
        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(cardLbl, BorderLayout.CENTER);
        dlg.getContentPane().add(south,   BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        dlg.setVisible(true);

        return moveToBottom[0]
                ? new DeckLookDecision(List.of(), List.of(), List.of(), List.of(0))
                : DeckLookDecision.keepOnTop(1);
    }

    private DeckLookDecision showPeek(List<CardData> cards) {
        String title = cards.size() == 1
                ? "Top of Deck — " + cards.get(0).name()
                : "Top " + cards.size() + " Cards of Deck";
        JDialog dlg = new JDialog(frame, title, true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JPanel cardsPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 8));
        for (CardData c : cards) {
            JLabel lbl = makeCardLabel(c.imageUrl());
            lbl.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { showZoom(c.imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
            });
            cardsPanel.add(lbl);
        }

        JButton okBtn = new JButton("OK");
        okBtn.setFont(FontLoader.loadPixelFont(11));
        okBtn.addActionListener(ae -> { hideZoom(); dlg.dispose(); });
        JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        south.add(okBtn);

        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(cardsPanel, BorderLayout.CENTER);
        dlg.getContentPane().add(south,      BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        dlg.setVisible(true);
        // A peek decides nothing — the cards go back exactly as they were found.
        return DeckLookDecision.keepOnTop(cards.size());
    }

    private DeckLookDecision showReturnTopOrdered(List<CardData> cards) {
        int n = cards.size();
        JDialog dlg = new JDialog(frame, "Order Cards — Return to Top of Deck", true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        List<CardData> order = new ArrayList<>(cards);
        Map<CardData, ImageIcon> imgCache = new LinkedHashMap<>();
        JLabel[] cardLabels = new JLabel[n];
        int[] selectedIdx = { -1 };

        Runnable updateLabels = () -> {
            for (int j = 0; j < n; j++) {
                ImageIcon ic = imgCache.get(order.get(j));
                if (ic != null) { cardLabels[j].setIcon(ic); cardLabels[j].setText(null); }
            }
        };

        JPanel cardsPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 8));
        for (int i = 0; i < n; i++) {
            final int idx = i;
            JLabel lbl = makeCardLabel(null);
            lbl.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { showZoom(order.get(idx).imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
                @Override public void mousePressed(MouseEvent e) {
                    if (selectedIdx[0] == -1) {
                        selectedIdx[0] = idx;
                        cardLabels[idx].setBorder(BorderFactory.createLineBorder(Color.YELLOW, 3));
                    } else if (selectedIdx[0] == idx) {
                        selectedIdx[0] = -1;
                        cardLabels[idx].setBorder(BorderFactory.createLineBorder(new Color(160, 110, 220), 1));
                    } else {
                        int other = selectedIdx[0];
                        CardData tmp = order.get(idx); order.set(idx, order.get(other)); order.set(other, tmp);
                        updateLabels.run();
                        cardLabels[idx].setBorder(BorderFactory.createLineBorder(new Color(160, 110, 220), 1));
                        cardLabels[other].setBorder(BorderFactory.createLineBorder(new Color(160, 110, 220), 1));
                        selectedIdx[0] = -1;
                    }
                }
            });
            cardLabels[i] = lbl;
            cardsPanel.add(lbl);
        }

        for (CardData c : cards) {
            new SwingWorker<ImageIcon, Void>() {
                @Override protected ImageIcon doInBackground() throws Exception {
                    Image img = ImageCache.load(c.imageUrl());
                    return img == null ? null
                            : CardAnimation.cardIcon(img, CARD_W, CARD_H);
                }
                @Override protected void done() {
                    try { ImageIcon ic = get(); if (ic != null) { imgCache.put(c, ic); updateLabels.run(); } }
                    catch (InterruptedException | ExecutionException ignored) {}
                }
            }.execute();
        }

        JLabel instructions = new JLabel(
                "Click to select, click another to swap. Left = top of deck.", SwingConstants.CENTER);
        instructions.setFont(FontLoader.loadPixelFont(9));
        JButton confirmBtn = new JButton("Confirm Order");
        confirmBtn.setFont(FontLoader.loadPixelFont(11));
        confirmBtn.addActionListener(ae -> { hideZoom(); dlg.dispose(); });

        JPanel south = new JPanel(new BorderLayout(0, 2));
        south.add(instructions, BorderLayout.NORTH);
        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        btnRow.add(confirmBtn);
        south.add(btnRow, BorderLayout.SOUTH);

        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(cardsPanel, BorderLayout.CENTER);
        dlg.getContentPane().add(south,      BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        dlg.setVisible(true);

        return new DeckLookDecision(List.of(), List.of(), peekIndices(cards, order), List.of());
    }

    /**
     * One card picked out, the rest ordered to the bottom: into hand, or with {@code toBreak} into
     * the Break Zone (30-074C Garland).
     *
     * @return the arrangement chosen; its {@code toHand} or {@code toBreak} is the card picked
     */
    private DeckLookDecision showOneRestBottom(List<CardData> cards, boolean toBreak) {
        int n = cards.size();
        String dest = toBreak ? "Break Zone" : "Hand";
        JDialog dlg = new JDialog(frame, toBreak ? "Look — Put 1 into the Break Zone, Return Rest to Bottom"
                : "Look — Add to Hand, Return Rest to Bottom", true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        List<CardData> order = new ArrayList<>(cards);
        Map<CardData, ImageIcon> imgCache = new LinkedHashMap<>();
        JLabel[] cardLabels = new JLabel[n];
        int[] handLblIdx    = { -1 };
        int[] selectedForSwap = { -1 };

        JButton confirmBtn = new JButton("Confirm");
        confirmBtn.setFont(FontLoader.loadPixelFont(11));
        confirmBtn.setEnabled(false);

        Runnable updateLabels = () -> {
            for (int j = 0; j < n; j++) {
                ImageIcon ic = imgCache.get(order.get(j));
                if (ic != null) { cardLabels[j].setIcon(ic); cardLabels[j].setText(null); }
            }
        };
        Runnable refreshBorders = () -> {
            for (int j = 0; j < n; j++) {
                if (j == handLblIdx[0])
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(new Color(0, 200, 80), 3));
                else if (j == selectedForSwap[0])
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(Color.YELLOW, 3));
                else
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(new Color(160, 110, 220), 1));
            }
        };

        JToggleButton[] handBtns = new JToggleButton[n];
        JPanel cardsPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 8));
        for (int i = 0; i < n; i++) {
            final int idx = i;
            JLabel lbl = makeCardLabel(null);
            lbl.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { showZoom(order.get(idx).imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
                @Override public void mousePressed(MouseEvent e) {
                    if (idx == handLblIdx[0]) return;
                    if (selectedForSwap[0] == -1) {
                        selectedForSwap[0] = idx;
                    } else if (selectedForSwap[0] == idx) {
                        selectedForSwap[0] = -1;
                    } else {
                        int other = selectedForSwap[0];
                        if (other == handLblIdx[0]) { selectedForSwap[0] = idx; refreshBorders.run(); return; }
                        CardData tmp = order.get(idx); order.set(idx, order.get(other)); order.set(other, tmp);
                        updateLabels.run();
                        selectedForSwap[0] = -1;
                    }
                    refreshBorders.run();
                }
            });
            cardLabels[i] = lbl;

            JToggleButton handBtn = new JToggleButton(txt("→ " + dest));
            handBtn.setFont(FontLoader.loadPixelFont(9));
            handBtns[i] = handBtn;
            handBtn.addItemListener(ie -> {
                if (ie.getStateChange() == java.awt.event.ItemEvent.SELECTED) {
                    for (int j = 0; j < n; j++) if (j != idx && handBtns[j].isSelected()) handBtns[j].setSelected(false);
                    handLblIdx[0] = idx;
                    selectedForSwap[0] = -1;
                    confirmBtn.setEnabled(true);
                } else {
                    handLblIdx[0] = -1;
                    confirmBtn.setEnabled(false);
                }
                refreshBorders.run();
            });

            JPanel wrapper = new JPanel(new BorderLayout(0, 2));
            wrapper.setOpaque(false);
            wrapper.add(lbl,     BorderLayout.CENTER);
            wrapper.add(handBtn, BorderLayout.SOUTH);
            cardsPanel.add(wrapper);
        }

        for (CardData c : cards) {
            new SwingWorker<ImageIcon, Void>() {
                @Override protected ImageIcon doInBackground() throws Exception {
                    Image img = ImageCache.load(c.imageUrl());
                    return img == null ? null
                            : CardAnimation.cardIcon(img, CARD_W, CARD_H);
                }
                @Override protected void done() {
                    try { ImageIcon ic = get(); if (ic != null) { imgCache.put(c, ic); updateLabels.run(); } }
                    catch (InterruptedException | ExecutionException ignored) {}
                }
            }.execute();
        }

        JLabel instructions = new JLabel(
                txt(toBreak ? "Click '→ Break Zone' to pick the card to put into the Break Zone. Swap the rest to order them (left = first at bottom)."
                        : "Click '→ Hand' to pick the card for your hand. Swap the rest to order them (left = first at bottom)."),
                SwingConstants.CENTER);
        instructions.setFont(FontLoader.loadPixelFont(9));
        confirmBtn.addActionListener(ae -> { hideZoom(); dlg.dispose(); });

        JPanel south = new JPanel(new BorderLayout(0, 2));
        south.add(instructions, BorderLayout.NORTH);
        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        btnRow.add(confirmBtn);
        south.add(btnRow, BorderLayout.SOUTH);

        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(cardsPanel, BorderLayout.CENTER);
        dlg.getContentPane().add(south,      BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        dlg.setVisible(true);

        // Closing the dialog without choosing still takes a card: the first in the chosen order.
        CardData picked = handLblIdx[0] >= 0 ? order.get(handLblIdx[0]) : order.get(0);
        List<CardData> bottom = new ArrayList<>();
        for (CardData c : order) if (c != picked) bottom.add(c);
        List<Integer> pickedIdx = List.of(peekIndexOf(cards, picked));
        return toBreak
                ? new DeckLookDecision(List.of(), pickedIdx, List.of(), peekIndices(cards, bottom))
                : new DeckLookDecision(pickedIdx, List.of(), List.of(), peekIndices(cards, bottom));
    }

    /** @return the arrangement chosen; {@code toHand} may be empty if the player placed none there */
    private DeckLookDecision showAddToHandOneToBreakRestBottom(List<CardData> cards) {
        return showAddToHandSlotted(cards, LookConfig.LookAction.ADD_TO_HAND_ONE_TO_BREAK_REST_BOTTOM);
    }

    /**
     * The slot-assignment look: one card to hand, one to a second named destination, and whatever
     * is left to a third. Two printings share the layout and differ only in where the cards go —
     * 27-058R Karaha-Baruha sends the second to the Break Zone and the rest to the bottom, 21-109C
     * Astrologian sends the second to the bottom and the rest back on top — so the destinations are
     * read off {@code action} rather than the dialog being written twice.
     */
    private DeckLookDecision showAddToHandSlotted(List<CardData> cards, LookConfig.LookAction action) {
        boolean toTopRest = action == LookConfig.LookAction.ADD_TO_HAND_ONE_TO_BOTTOM_REST_TOP;
        int n = cards.size();
        // dest slot 0 = Hand, slot 1 = the second destination, slots 2..n-1 = the remainder
        // (left = placed first = deeper, for the bottom-of-deck case).
        String[] destLabels = new String[n];
        destLabels[0] = "Hand";
        if (n > 1) destLabels[1] = toTopRest ? "Deck Bottom" : "Break Zone";
        for (int i = 2; i < n; i++) destLabels[i] = toTopRest ? "Deck Top" : "Deck Bottom";

        CardData[] destCards = new CardData[n];
        boolean[]  placed    = new boolean[n];
        int[]      selTop    = { -1 };

        JButton okBtn = new JButton("OK");
        okBtn.setFont(FontLoader.loadPixelFont(11));
        okBtn.setEnabled(false);

        Map<CardData, ImageIcon> imgCache = new LinkedHashMap<>();
        JLabel[] topLabels = new JLabel[n];
        JLabel[] botLabels = new JLabel[n];

        Runnable checkOk = () -> {
            for (CardData d : destCards) if (d == null) { okBtn.setEnabled(false); return; }
            okBtn.setEnabled(true);
        };

        Runnable refreshTopBorders = () -> {
            for (int j = 0; j < n; j++) {
                if (placed[j])
                    topLabels[j].setBorder(BorderFactory.createLineBorder(Color.GRAY, 1));
                else if (j == selTop[0])
                    topLabels[j].setBorder(BorderFactory.createLineBorder(Color.YELLOW, 3));
                else
                    topLabels[j].setBorder(BorderFactory.createLineBorder(new Color(160, 110, 220), 1));
        }};

        // build top row (source cards)
        JPanel topRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 8));
        for (int i = 0; i < n; i++) {
            final int idx = i;
            JLabel lbl = makeCardLabel(null);
            lbl.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { if (!placed[idx]) showZoom(cards.get(idx).imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
                @Override public void mousePressed(MouseEvent e) {
                    if (placed[idx]) return;
                    selTop[0] = (selTop[0] == idx) ? -1 : idx;
                    refreshTopBorders.run();
                }
            });
            topLabels[i] = lbl;
            topRow.add(lbl);
        }

        // build bottom row (destination slots)
        JPanel botRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 8));
        for (int i = 0; i < n; i++) {
            final int slotIdx = i;
            Color labelColor = slotIdx == 0 ? new Color(0, 200, 80)
                             : slotIdx == 1 ? new Color(220, 80, 80)
                             : new Color(100, 180, 255);

            JLabel slotCard = makeCardLabel(null);
            slotCard.setText("?");
            slotCard.setBackground(new Color(40, 40, 40));
            slotCard.setBorder(BorderFactory.createLineBorder(labelColor.darker(), 1));
            slotCard.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { if (destCards[slotIdx] != null) showZoom(destCards[slotIdx].imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
                @Override public void mousePressed(MouseEvent e) {
                    if (selTop[0] != -1) {
                        // place selected card into this slot
                        if (destCards[slotIdx] != null) {
                            // return the evicted card to top row
                            int evictIdx = cards.indexOf(destCards[slotIdx]);
                            if (evictIdx >= 0) placed[evictIdx] = false;
                        }
                        int topIdx = selTop[0];
                        destCards[slotIdx] = cards.get(topIdx);
                        placed[topIdx] = true;
                        selTop[0] = -1;
                        ImageIcon ic = imgCache.get(cards.get(topIdx));
                        slotCard.setIcon(ic);
                        slotCard.setText(ic != null ? null : cards.get(topIdx).name());
                        slotCard.setBorder(BorderFactory.createLineBorder(labelColor, 3));
                        refreshTopBorders.run();
                        checkOk.run();
                    } else if (destCards[slotIdx] != null) {
                        // unassign: return card to top row
                        int evictIdx = cards.indexOf(destCards[slotIdx]);
                        if (evictIdx >= 0) placed[evictIdx] = false;
                        destCards[slotIdx] = null;
                        slotCard.setIcon(null);
                        slotCard.setText("?");
                        slotCard.setBorder(BorderFactory.createLineBorder(labelColor.darker(), 1));
                        refreshTopBorders.run();
                        checkOk.run();
                    }
                }
            });
            botLabels[i] = slotCard;

            JLabel destNameLbl = new JLabel(destLabels[i], SwingConstants.CENTER);
            destNameLbl.setFont(FontLoader.loadPixelFont(9));
            destNameLbl.setForeground(labelColor);

            JPanel wrapper = new JPanel(new BorderLayout(0, 2));
            wrapper.setOpaque(false);
            wrapper.add(slotCard,    BorderLayout.CENTER);
            wrapper.add(destNameLbl, BorderLayout.SOUTH);
            botRow.add(wrapper);
        }

        // async image loading
        for (CardData c : cards) {
            new SwingWorker<ImageIcon, Void>() {
                @Override protected ImageIcon doInBackground() throws Exception {
                    Image img = ImageCache.load(c.imageUrl());
                    return img == null ? null
                            : CardAnimation.cardIcon(img, CARD_W, CARD_H);
                }
                @Override protected void done() {
                    try {
                        ImageIcon ic = get();
                        if (ic == null) return;
                        imgCache.put(c, ic);
                        int j = cards.indexOf(c);
                        topLabels[j].setIcon(ic);
                        topLabels[j].setText(null);
                        for (int s = 0; s < n; s++) {
                            if (destCards[s] == c) { botLabels[s].setIcon(ic); botLabels[s].setText(null); }
                        }
                    } catch (InterruptedException | ExecutionException ignored) {}
                }
            }.execute();
        }

        JDialog dlg = new JDialog(frame, "Look — Assign Cards to Destinations", true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JLabel instructions = new JLabel(
                "Select a card in the top row, then click a destination. Click it again to return it.",
                SwingConstants.CENTER);
        instructions.setFont(FontLoader.loadPixelFont(9));
        okBtn.addActionListener(ae -> { hideZoom(); dlg.dispose(); });

        JPanel centerPanel = new JPanel(new BorderLayout(0, 8));
        centerPanel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        centerPanel.add(topRow, BorderLayout.NORTH);
        centerPanel.add(botRow, BorderLayout.SOUTH);

        JPanel south = new JPanel(new BorderLayout(0, 2));
        south.add(instructions, BorderLayout.NORTH);
        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        btnRow.add(okBtn);
        south.add(btnRow, BorderLayout.SOUTH);

        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(centerPanel, BorderLayout.CENTER);
        dlg.getContentPane().add(south,       BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        dlg.setVisible(true);

        // apply results — fill any unassigned slots with remaining unplaced cards (safety fallback)
        List<CardData> unplaced = new ArrayList<>();
        for (int i = 0; i < n; i++) if (!placed[i]) unplaced.add(cards.get(i));
        int ui = 0;
        for (int s = 0; s < n; s++) if (destCards[s] == null && ui < unplaced.size()) destCards[s] = unplaced.get(ui++);

        CardData handCard   = destCards[0];
        CardData secondCard = n > 1 ? destCards[1] : null;
        List<CardData> rest = new ArrayList<>();
        for (int i = 2; i < n; i++) if (destCards[i] != null) rest.add(destCards[i]);
        List<Integer> handIdx   = handCard   == null ? List.of() : List.of(peekIndexOf(cards, handCard));
        List<Integer> secondIdx = secondCard == null ? List.of() : List.of(peekIndexOf(cards, secondCard));
        List<Integer> restIdx   = peekIndices(cards, rest);
        // Astrologian's second slot is the bottom and its remainder the top; Karaha-Baruha's are
        // the Break Zone and the bottom. Same two picks, different columns of the decision.
        return toTopRest
                ? new DeckLookDecision(handIdx, List.of(), restIdx, secondIdx)
                : new DeckLookDecision(handIdx, secondIdx, List.of(), restIdx);
    }

    /**
     * Lets the player take 1 of the revealed cards into hand; everything else goes to the Break
     * Zone.  {@code config} may restrict which card qualifies ("Add 1 Category VII card among
     * them") — an ineligible card cannot be chosen, and when none of the revealed cards qualifies
     * there is nothing to decide, so no dialog is shown and all of them are broken.
     *
     * @return the arrangement chosen; {@code toHand} is empty when nothing qualified
     */
    private DeckLookDecision showAddToHandRestBreak(List<CardData> cards, LookConfig config) {
        int n = cards.size();
        String filterLabel = config.handFilterLabel();

        boolean[] eligible = new boolean[n];
        boolean   anyEligible = false;
        for (int i = 0; i < n; i++) {
            eligible[i] = config.eligibleForHand(cards.get(i));
            anyEligible |= eligible[i];
        }

        // Nothing qualifies, so there is nothing to decide and no dialog to show. Both clients
        // reach this from the same revealed cards, so they agree without being told.
        if (!anyEligible) {
            log("No " + filterLabel + " card among them — nothing added to hand.");
            return new DeckLookDecision(List.of(), range(0, n), List.of(), List.of());
        }

        JDialog dlg = new JDialog(frame, "Look — Add to Hand, Rest to Break Zone", true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        // How many go to hand, and how many the revealed cards can actually supply — a 2-card add
        // off a 4-card look that turned up one eligible card takes the one, which is also what
        // stops the gate below from demanding a second that does not exist.
        int eligibleCount = 0;
        for (boolean b : eligible) if (b) eligibleCount++;
        final int wanted = Math.min(Math.max(1, config.handCount()), eligibleCount);

        List<Integer> handIdxs = new ArrayList<>();
        JLabel[] cardLabels = new JLabel[n];
        JButton confirmBtn = new JButton("Confirm");
        confirmBtn.setFont(FontLoader.loadPixelFont(11));
        confirmBtn.setEnabled(false);

        JToggleButton[] handBtns = new JToggleButton[n];
        JPanel cardsPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 8));
        for (int i = 0; i < n; i++) {
            final int idx = i;
            final CardData c = cards.get(i);
            JLabel lbl = makeCardLabel(c.imageUrl());
            lbl.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { showZoom(c.imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
            });
            cardLabels[i] = lbl;

            JToggleButton handBtn = new JToggleButton(txt("→ Hand"));
            handBtn.setFont(FontLoader.loadPixelFont(9));
            // A card the ability does not qualify cannot be the one taken, so its button never
            // arms — the restriction is enforced here rather than left to the player to honour.
            handBtn.setEnabled(eligible[i]);
            if (!eligible[i]) handBtn.setToolTipText("Not a " + filterLabel + " card");
            handBtns[i] = handBtn;
            handBtn.addItemListener(ie -> {
                if (ie.getStateChange() == java.awt.event.ItemEvent.SELECTED) {
                    if (!handIdxs.contains(idx)) handIdxs.add(idx);
                    // Oldest pick gives way once the allowance is spent, so a player who changes
                    // their mind on the last card does not have to clear the selection first.
                    while (handIdxs.size() > wanted) handBtns[handIdxs.remove(0)].setSelected(false);
                } else {
                    handIdxs.remove(Integer.valueOf(idx));
                }
                for (int j = 0; j < n; j++)
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(
                            handIdxs.contains(j) ? new Color(0, 200, 80) : new Color(160, 110, 220),
                            handIdxs.contains(j) ? 3 : 1));
                // The add is an instruction, so Confirm waits until the player has taken as many
                // as the card gives them — "as many as they are able", which is what `wanted`
                // already accounts for when too few qualify.
                confirmBtn.setEnabled(handIdxs.size() == wanted);
            });

            JPanel wrapper = new JPanel(new BorderLayout(0, 2));
            wrapper.setOpaque(false);
            wrapper.add(lbl,     BorderLayout.CENTER);
            wrapper.add(handBtn, BorderLayout.SOUTH);
            cardsPanel.add(wrapper);
        }

        String pick = wanted == 1 ? "a" + (filterLabel == null ? "" : " " + filterLabel) + " card"
                : wanted + (filterLabel == null ? "" : " " + filterLabel) + " cards";
        JLabel instructions = new JLabel(
                txt("Click '→ Hand' to choose " + pick + ". The rest go to the Break Zone."),
                SwingConstants.CENTER);
        instructions.setFont(FontLoader.loadPixelFont(9));
        confirmBtn.addActionListener(ae -> { hideZoom(); dlg.dispose(); });

        JPanel south = new JPanel(new BorderLayout(0, 2));
        south.add(instructions, BorderLayout.NORTH);
        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        btnRow.add(confirmBtn);
        south.add(btnRow, BorderLayout.SOUTH);

        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(cardsPanel, BorderLayout.CENTER);
        dlg.getContentPane().add(south,      BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        dlg.setVisible(true);

        // Closing the dialog without choosing still takes the cards — but they have to be ones the
        // ability allows, so the fallback fills from the eligible cards rather than from the front.
        List<Integer> hand = new ArrayList<>(handIdxs);
        for (int i = 0; i < n && hand.size() < wanted; i++)
            if (eligible[i] && !hand.contains(i)) hand.add(i);
        List<Integer> broken = new ArrayList<>();
        for (int i = 0; i < n; i++) if (!hand.contains(i)) broken.add(i);
        return new DeckLookDecision(hand, broken, List.of(), List.of());
    }

    /**
     * Top/bottom ordering dialog — custom drag-and-drop canvas.
     *
     * @param timed when true, a 20-second countdown auto-resolves any cards still unassigned to the
     *              top of the deck. It exists so a live opponent is not left waiting, so it is off
     *              against the CPU, which has nothing to wait for
     */
    private DeckLookDecision showTopOrBottom(List<CardData> cards, boolean timed) {
        final int TW = 80, TH = 117, GAP = 8, SEP_H = 30;
        final int n      = cards.size();
        final int panelW = Math.max(600, 2 * n * (TW + GAP) + TW + 4 * GAP);
        final int panelH = TH + GAP * 2 + SEP_H + TH + GAP;

        final List<CardData>              stagingList = new ArrayList<>(cards);
        final List<CardData>              topCards    = new ArrayList<>();
        final List<CardData>              bottomCards = new ArrayList<>();
        final Map<CardData, Rectangle>    cardBounds  = new LinkedHashMap<>();
        final Map<CardData, BufferedImage> thumbs     = new LinkedHashMap<>();
        final CardData[] dragging = { null };
        final int[] dragX = { 0 }, dragY = { 0 };
        final Image deckBack = cb.cardbackImage().get();

        final Runnable computeLayout = () -> {
            cardBounds.clear();
            int deckX = panelW / 2 - TW / 2;
            int zoneY = TH + GAP * 2 + SEP_H;

            int stagingVisible = 0;
            for (CardData c : stagingList) if (c != dragging[0]) stagingVisible++;
            int stagW = stagingVisible * TW + Math.max(0, stagingVisible - 1) * GAP;
            int sx0   = (panelW - stagW) / 2;
            int si    = 0;
            for (CardData c : stagingList) {
                if (c == dragging[0]) continue;
                cardBounds.put(c, new Rectangle(sx0 + si * (TW + GAP), GAP, TW, TH));
                si++;
            }

            int topVisible = 0;
            for (CardData c : topCards) if (c != dragging[0]) topVisible++;
            int ti = 0;
            for (CardData c : topCards) {
                if (c == dragging[0]) continue;
                cardBounds.put(c, new Rectangle(deckX - GAP - (topVisible - ti) * (TW + GAP), zoneY, TW, TH));
                ti++;
            }

            int bi = 0;
            for (CardData c : bottomCards) {
                if (c == dragging[0]) continue;
                cardBounds.put(c, new Rectangle(deckX + TW + GAP + bi * (TW + GAP), zoneY, TW, TH));
                bi++;
            }
        };

        JButton confirmBtn = new JButton("Confirm");
        confirmBtn.setFont(FontLoader.loadPixelFont(11));
        confirmBtn.setEnabled(false);

        // Shadowed so the yellow stays readable against the dialog's default background.
        JLabel timerLabel = shadowedLabel("20s", 12, new Color(255, 220, 0));
        timerLabel.setVisible(timed);

        JDialog dlg = new JDialog(frame, "Order Cards — Top or Bottom of Deck", true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JPanel canvas = new JPanel(null) {
            @Override public Dimension getPreferredSize() { return new Dimension(panelW, panelH); }
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                computeLayout.run();
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,  RenderingHints.VALUE_ANTIALIAS_ON);

                int deckX = panelW / 2 - TW / 2;
                int zoneY = TH + GAP * 2 + SEP_H;

                g2.setColor(new Color(35, 35, 55));
                g2.fillRect(0, 0, panelW, TH + GAP * 2);
                g2.setColor(new Color(25, 45, 25));
                g2.fillRect(0, zoneY - 4, deckX - GAP / 2, TH + 8);
                g2.setColor(new Color(45, 25, 25));
                g2.fillRect(deckX + TW + GAP / 2, zoneY - 4, panelW - deckX - TW - GAP / 2, TH + 8);

                // The arrows below have no glyph in the pixel fonts, so these labels are drawn and
                // measured with a per-character fallback rather than through FontMetrics.
                Font lblFont  = FontLoader.loadPixelFont(9);
                Font lblAlt   = FontLoader.fallbackFont(9);
                g2.setFont(lblFont);

                g2.setColor(Color.LIGHT_GRAY);
                String stageLbl = stagingList.isEmpty() ? "All cards placed!" : "Drag cards to the Top or Bottom zone";
                float stageW = FontLoader.widthWithFallback(g2, stageLbl, lblFont, lblAlt);
                FontLoader.drawWithFallback(g2, stageLbl, (panelW - stageW) / 2,
                        TH + GAP * 2 + SEP_H / 2, lblFont, lblAlt);

                g2.setColor(new Color(140, 210, 140));
                String topLbl = "← Top of Deck (left = topmost)";
                float topW = FontLoader.widthWithFallback(g2, topLbl, lblFont, lblAlt);
                FontLoader.drawWithFallback(g2, topLbl, Math.max(4, (deckX - topW) / 2),
                        zoneY - 6, lblFont, lblAlt);

                g2.setColor(new Color(210, 140, 140));
                String botLbl = "Bottom of Deck (left = first below) →";
                int bZoneX = deckX + TW + GAP;
                float botW = FontLoader.widthWithFallback(g2, botLbl, lblFont, lblAlt);
                FontLoader.drawWithFallback(g2, botLbl, bZoneX + (panelW - bZoneX - botW) / 2,
                        zoneY - 6, lblFont, lblAlt);

                if (deckBack != null) {
                    g2.drawImage(deckBack, deckX, zoneY, TW, TH, null);
                    g2.setColor(new Color(0, 0, 0, 70));
                    g2.fillRect(deckX, zoneY, TW, TH);
                } else {
                    g2.setColor(Color.GRAY); g2.fillRect(deckX, zoneY, TW, TH);
                }
                g2.setColor(new Color(160, 110, 220));
                g2.drawRect(deckX, zoneY, TW - 1, TH - 1);

                for (Map.Entry<CardData, Rectangle> entry : cardBounds.entrySet()) {
                    Rectangle r = entry.getValue();
                    BufferedImage img = thumbs.get(entry.getKey());
                    if (img != null) g2.drawImage(img, r.x, r.y, r.width, r.height, null);
                    else { g2.setColor(Color.DARK_GRAY); g2.fillRect(r.x, r.y, r.width, r.height); }
                    g2.setColor(new Color(160, 110, 220));
                    g2.drawRect(r.x, r.y, r.width - 1, r.height - 1);
                }

                if (dragging[0] != null) {
                    int gx = dragX[0] - TW / 2, gy = dragY[0] - TH / 2;
                    g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.75f));
                    BufferedImage img = thumbs.get(dragging[0]);
                    if (img != null) g2.drawImage(img, gx, gy, TW, TH, null);
                    else { g2.setColor(new Color(160, 110, 220, 150)); g2.fillRect(gx, gy, TW, TH); }
                    g2.setComposite(AlphaComposite.SrcOver);
                }
                g2.dispose();
            }
        };
        canvas.setBackground(new Color(30, 30, 30));

        for (CardData c : cards) {
            new SwingWorker<BufferedImage, Void>() {
                @Override protected BufferedImage doInBackground() throws Exception {
                    Image img = ImageCache.load(c.imageUrl());
                    // Drawn at TW x TH, so a canvas at the screen's resolution goes on pixel for pixel.
                    return img == null ? null : CardAnimation.dialogCard(img, TW, TH);
                }
                @Override protected void done() {
                    try { BufferedImage bi = get(); if (bi != null) { thumbs.put(c, bi); canvas.repaint(); } }
                    catch (InterruptedException | ExecutionException ignored) {}
                }
            }.execute();
        }

        canvas.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                computeLayout.run();
                for (Map.Entry<CardData, Rectangle> entry : cardBounds.entrySet()) {
                    if (entry.getValue().contains(e.getX(), e.getY())) {
                        dragging[0] = entry.getKey();
                        dragX[0] = e.getX(); dragY[0] = e.getY();
                        canvas.repaint(); return;
                    }
                }
            }
            @Override public void mouseReleased(MouseEvent e) {
                if (dragging[0] == null) return;
                CardData card = dragging[0];
                dragging[0] = null;
                stagingList.remove(card); topCards.remove(card); bottomCards.remove(card);

                int deckX = panelW / 2 - TW / 2;
                int ex = e.getX(), ey = e.getY();

                if (ey < TH + GAP * 2) {
                    int sz = stagingList.size();
                    int tw = sz * TW + Math.max(0, sz - 1) * GAP;
                    int sx = (panelW - tw) / 2, idx = sz;
                    for (int i = 0; i < sz; i++) { if (ex < sx + i * (TW + GAP) + TW / 2) { idx = i; break; } }
                    stagingList.add(idx, card);
                } else if (ex < deckX) {
                    int sz = topCards.size(), idx = sz;
                    for (int i = 0; i < sz; i++) {
                        if (ex < deckX - GAP - (sz - i) * (TW + GAP) + TW / 2) { idx = i; break; }
                    }
                    topCards.add(idx, card);
                } else if (ex > deckX + TW) {
                    int bZoneX = deckX + TW + GAP, sz = bottomCards.size(), idx = sz;
                    for (int i = 0; i < sz; i++) {
                        if (ex < bZoneX + i * (TW + GAP) + TW / 2) { idx = i; break; }
                    }
                    bottomCards.add(idx, card);
                } else {
                    stagingList.add(card);
                }
                confirmBtn.setEnabled(stagingList.isEmpty());
                canvas.repaint();
            }
        });
        canvas.addMouseMotionListener(new MouseAdapter() {
            @Override public void mouseDragged(MouseEvent e) {
                if (dragging[0] != null) { dragX[0] = e.getX(); dragY[0] = e.getY(); canvas.repaint(); }
            }
            @Override public void mouseMoved(MouseEvent e) {
                computeLayout.run();
                for (Map.Entry<CardData, Rectangle> entry : cardBounds.entrySet()) {
                    if (entry.getValue().contains(e.getX(), e.getY())) {
                        showZoom(entry.getKey().imageUrl()); return;
                    }
                }
                hideZoom();
            }
        });

        int[] timeLeft = { 20 };
        javax.swing.Timer[] timerHolder = { null };
        javax.swing.Timer countdown = !timed ? null : new javax.swing.Timer(1000, ae -> {
            int t = --timeLeft[0];
            timerLabel.setText(t + "s");
            if (t <= 5) timerLabel.setForeground(Color.RED);
            if (t <= 0) {
                timerHolder[0].stop();
                topCards.addAll(stagingList);
                stagingList.clear();
                hideZoom();
                dlg.dispose();
            }
        });
        timerHolder[0] = countdown;

        confirmBtn.addActionListener(ae -> {
            if (countdown != null) countdown.stop();
            hideZoom();
            dlg.dispose();
        });

        JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 16, 6));
        south.add(timerLabel);
        south.add(confirmBtn);

        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(canvas, BorderLayout.CENTER);
        dlg.getContentPane().add(south,  BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        if (countdown != null) countdown.start();
        dlg.setVisible(true);
        if (countdown != null) countdown.stop();

        return new DeckLookDecision(List.of(), List.of(),
                peekIndices(cards, topCards), peekIndices(cards, bottomCards));
    }

    /**
     * Resolves a "reveal the top N and choose among them" effect for the seat at {@code isP1}, from
     * cards already peeked off the top of {@code deck}.
     *
     * <p>The same ask/apply split {@link #show} uses, for the reveal effects that live outside the
     * {@link LookConfig} family: {@code ask} runs the dialog at the local seat and moves nothing,
     * {@code cpu} is the AI holding that seat, and a remote player's arrangement arrives off the
     * wire — all three land in {@link #applyDeckLook}.
     *
     * @param playOntoField how a card the decision sends to the field enters play, or {@code null}
     *                      for a reveal that cannot put one there
     */
    private void resolveReveal(List<CardData> cards, Deque<CardData> deck, boolean isP1,
            Supplier<DeckLookDecision> ask, Supplier<DeckLookDecision> cpu,
            Consumer<CardData> playOntoField) {
        resolveReveal(cards, deck, isP1, ask, cpu, playOntoField, RevealTake.FIELD);
    }

    private void resolveReveal(List<CardData> cards, Deque<CardData> deck, boolean isP1,
            Supplier<DeckLookDecision> ask, Supplier<DeckLookDecision> cpu,
            Consumer<CardData> playOntoField, RevealTake take) {
        int n = cards.size();
        List<Integer> answer = cb.decide().apply(
                PlayerChoice.by(isP1, ChoiceKind.DECK_LOOK)
                        .prompting("Waiting for your opponent to choose from the " + n
                                + " card(s) they revealed...")
                        .locally(() -> ask.get().toAnswer())
                        .byCpu(()   -> cpu.get().toAnswer())
                        .legalWhen(a -> DeckLookDecision.fromAnswer(a, n) != null,
                                "that is not an arrangement of the " + n
                                + " card(s) revealed here"));

        DeckLookDecision decision = DeckLookDecision.fromAnswer(answer, n);
        // Nothing usable came back — a remote answer already reported as a desync, or a seat that
        // declined. Leaving the cards on top is the one outcome that changes nothing.
        if (decision == null) decision = DeckLookDecision.keepOnTop(n);
        // A reveal is public, so the moves are named in the shared log whoever made them; and none
        // of these effects is the one that animates.
        applyDeckLook(decision, cards, deck, isP1, true, true, null, playOntoField, take);
    }

    /**
     * "Reveal the top N cards of your deck. Add up to {@code maxAdd} of them matching the filters
     * to your hand; return the rest to the bottom of your deck in any order."
     */
    void revealAddUpToMatchingRestBottom(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxAdd, String jobFilter, String categoryFilter, String cardNameFilter,
            String typeFilter, int maxCost, String elementFilter, String orElementFilter) {
        revealAddUpToMatchingRestBottom(cards, deck, isP1, maxAdd, jobFilter, categoryFilter,
                cardNameFilter, typeFilter, maxCost, elementFilter, orElementFilter, false);
    }

    /**
     * As above, but with {@code mandatoryAll} the take is not a choice: every revealed card that
     * matches goes to hand, and the player only orders what is left. "Add <b>all</b> Card Name
     * Chocobo among them" (9-051R Fat Chocobo) reads that way — reveal none and you take none,
     * reveal five and you take all five.
     */
    void revealAddUpToMatchingRestBottom(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxAdd, String jobFilter, String categoryFilter, String cardNameFilter,
            String typeFilter, int maxCost, String elementFilter, String orElementFilter,
            boolean mandatoryAll) {
        revealAddUpToMatchingRestBottom(cards, deck, isP1, maxAdd, jobFilter, categoryFilter,
                cardNameFilter, typeFilter, maxCost, elementFilter, orElementFilter,
                mandatoryAll, false);
    }

    /**
     * As above; {@code mustAdd} makes the take an instruction rather than an offer — the player
     * chooses which cards to take but cannot confirm while one they qualify for is still on the
     * table. "Add 1 Forward among them to your hand" reads that way; only "Add <b>up to</b> 1"
     * is declinable.
     *
     * <p>Separate from {@code mandatoryAll}, and the two never combine. That one settles the take
     * before the window opens — every match is already in hand and locked — because "add all"
     * leaves nothing to decide. This one leaves the decision and closes only the exit.
     */
    void revealAddUpToMatchingRestBottom(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxAdd, String jobFilter, String categoryFilter, String cardNameFilter,
            String typeFilter, int maxCost, String elementFilter, String orElementFilter,
            boolean mandatoryAll, boolean mustAdd) {
        revealAddUpToMatchingRestBottom(cards, deck, isP1, maxAdd, jobFilter, categoryFilter,
                cardNameFilter, typeFilter, maxCost, -1, elementFilter, orElementFilter,
                mandatoryAll, mustAdd);
    }

    /**
     * As above, with a cost floor beside the ceiling — "Add up to 3 Characters of cost 5 or more"
     * (11-023H Verstael). {@code minCost} of {@code -1} is no floor.
     */
    void revealAddUpToMatchingRestBottom(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxAdd, String jobFilter, String categoryFilter, String cardNameFilter,
            String typeFilter, int maxCost, int minCost, String elementFilter, String orElementFilter,
            boolean mandatoryAll, boolean mustAdd) {
        resolveReveal(cards, deck, isP1,
                () -> askRevealAddUpToMatchingRestBottom(cards, maxAdd, jobFilter, categoryFilter,
                        cardNameFilter, typeFilter, maxCost, minCost, elementFilter, orElementFilter,
                        mandatoryAll, null, mustAdd),
                () -> cpuRevealAddUpToMatchingRestBottom(cards, maxAdd, jobFilter, categoryFilter,
                        cardNameFilter, typeFilter, maxCost, minCost, elementFilter, orElementFilter,
                        mandatoryAll),
                null);
    }

    /**
     * Whether {@code c} is one of the cards this reveal lets a player take.
     *
     * <p>{@code elementFilter} and {@code maxCost} gate every card; the rest are alternatives, and
     * with none of them given every card qualifies. Shared so the AI takes exactly what the dialog
     * would have offered a human — they used to disagree, and only the human was ever restricted.
     */
    private static boolean eligibleForReveal(CardData c, String jobFilter, String categoryFilter,
            String cardNameFilter, String typeFilter, int maxCost, int minCost,
            String elementFilter, String orElementFilter) {
        if (maxCost >= 0 && c.cost() > maxCost) return false;
        if (minCost >= 0 && c.cost() < minCost) return false;
        if (elementFilter != null && !CardFilters.meetsElementFilter(c, elementFilter)) return false;
        if (needsCharacter(jobFilter, categoryFilter, cardNameFilter, typeFilter, orElementFilter)
                && !(c.isForward() || c.isBackup() || c.isMonster())) return false;
        boolean noFilters = jobFilter == null && categoryFilter == null
                && cardNameFilter == null && typeFilter == null && orElementFilter == null;
        return noFilters
                || (jobFilter       != null && CardFilters.meetsJobFilter(c, jobFilter))
                || (categoryFilter  != null && CardFilters.meetsCategoryFilter(c, categoryFilter))
                || (cardNameFilter  != null && CardFilters.meetsCardNameFilter(c, cardNameFilter))
                || (typeFilter      != null && meetsRevealTypeFilter(c, typeFilter))
                || (orElementFilter != null && CardFilters.meetsElementFilter(c, orElementFilter));
    }

    /**
     * Whether this reveal is one that only a Character satisfies.
     *
     * <p>It has to be inferred, because the card text says so in a word the parser drops. All three
     * of "Add 1 Category VII <b>Forward</b>", "…VII <b>card</b>" and a bare "…VII" reach here as
     * the same category filter, so the noun is gone by the time anyone asks. Selecting by Job or
     * Category and nothing else is the case where it was reliably a Character noun — the effect's
     * own log line calls them "matching Characters" — so the gate stays there and nowhere else.
     *
     * <p>What it must <em>not</em> do is override a filter that speaks for itself. This gate used
     * to be unconditional on the dialog side, which meant a reveal that explicitly said "Summon",
     * or one restricted by cost alone ("add up to 1 card of cost 2 or less"), offered a human
     * nothing it turned up. Closing that off is why the AI and the dialog can now share one filter.
     *
     * <p>The real repair is upstream: capture the noun and pass it as a type filter. That needs the
     * alternatives above to become a proper AND-gate first, since a type would otherwise widen the
     * selection rather than narrow it.
     */
    private static boolean needsCharacter(String jobFilter, String categoryFilter,
            String cardNameFilter, String typeFilter, String orElementFilter) {
        return typeFilter == null && cardNameFilter == null && orElementFilter == null
                && (jobFilter != null || categoryFilter != null);
    }

    /**
     * The AI's answer: the most expensive cards it is allowed, the rest to the bottom.
     *
     * <p>Package-private, and pure, so it can be asserted on — every other path through this class
     * needs a real window. It has to produce a legal arrangement of the revealed cards for the same
     * reason a remote player's does: {@link #resolveReveal} rejects anything else and the reveal
     * then does nothing at all.
     */
    static DeckLookDecision cpuRevealAddUpToMatchingRestBottom(List<CardData> cards,
            int maxAdd, String jobFilter, String categoryFilter, String cardNameFilter,
            String typeFilter, int maxCost, String elementFilter, String orElementFilter) {
        return cpuRevealAddUpToMatchingRestBottom(cards, maxAdd, jobFilter, categoryFilter,
                cardNameFilter, typeFilter, maxCost, elementFilter, orElementFilter, false);
    }

    /** As above; {@code mandatoryAll} takes every eligible card rather than at most {@code maxAdd}. */
    static DeckLookDecision cpuRevealAddUpToMatchingRestBottom(List<CardData> cards,
            int maxAdd, String jobFilter, String categoryFilter, String cardNameFilter,
            String typeFilter, int maxCost, String elementFilter, String orElementFilter,
            boolean mandatoryAll) {
        return cpuRevealAddUpToMatchingRestBottom(cards, maxAdd, jobFilter, categoryFilter,
                cardNameFilter, typeFilter, maxCost, -1, elementFilter, orElementFilter, mandatoryAll);
    }

    /** As above, with a cost floor ({@code -1} for none). */
    static DeckLookDecision cpuRevealAddUpToMatchingRestBottom(List<CardData> cards,
            int maxAdd, String jobFilter, String categoryFilter, String cardNameFilter,
            String typeFilter, int maxCost, int minCost, String elementFilter, String orElementFilter,
            boolean mandatoryAll) {
        List<Integer> eligible = new ArrayList<>();
        for (int i = 0; i < cards.size(); i++)
            if (eligibleForReveal(cards.get(i), jobFilter, categoryFilter, cardNameFilter,
                    typeFilter, maxCost, minCost, elementFilter, orElementFilter)) eligible.add(i);
        eligible.sort(java.util.Comparator.comparingInt((Integer i) -> cards.get(i).cost()).reversed());

        int take = mandatoryAll ? eligible.size() : Math.min(maxAdd, eligible.size());
        List<Integer> toHand = new ArrayList<>(eligible.subList(0, take));
        List<Integer> toBottom = new ArrayList<>();
        for (int i = 0; i < cards.size(); i++) if (!toHand.contains(i)) toBottom.add(i);
        return new DeckLookDecision(toHand, List.of(), List.of(), toBottom);
    }

    /**
     * @param quotas when non-null, the selection rule instead of {@code maxAdd} and the filters:
     *     several separate allowances rather than one count over one filter. See
     *     {@link RevealQuota}. The two rules are alternatives; no printing states both, and none
     *     combines quotas with {@code mandatoryAll}.
     */
    private DeckLookDecision askRevealAddUpToMatchingRestBottom(List<CardData> cards,
            int maxAdd, String jobFilter, String categoryFilter, String cardNameFilter,
            String typeFilter, int maxCost, int minCost, String elementFilter, String orElementFilter,
            boolean mandatoryAll, List<RevealQuota> quotas, boolean mustAdd) {
        int n = cards.size();
        JDialog dlg = new JDialog(frame, "Reveal — Add to Hand, Rest to Bottom", true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        List<CardData> order = new ArrayList<>(cards);
        Map<CardData, ImageIcon> imgCache = new LinkedHashMap<>();
        JLabel[] cardLabels = new JLabel[n];
        List<CardData> handSel = new ArrayList<>();
        // A mandatory "add all" is settled before the window opens: every match is already in
        // hand and its toggle is locked below, leaving the player only the ordering of the rest.
        if (mandatoryAll)
            for (CardData c : cards)
                if (eligibleForReveal(c, jobFilter, categoryFilter, cardNameFilter,
                        typeFilter, maxCost, minCost, elementFilter, orElementFilter)) handSel.add(c);
        int[] selectedForSwap = { -1 };
        boolean[] updating = { false };

        JButton confirmBtn = new JButton("Confirm");
        confirmBtn.setFont(FontLoader.loadPixelFont(11));
        confirmBtn.setEnabled(true);

        Runnable updateLabels = () -> {
            for (int j = 0; j < n; j++) {
                ImageIcon ic = imgCache.get(order.get(j));
                if (ic != null) { cardLabels[j].setIcon(ic); cardLabels[j].setText(null); }
            }
        };

        JToggleButton[] handBtns = new JToggleButton[n];

        Predicate<CardData> addEligible = c -> eligibleForReveal(c, jobFilter, categoryFilter,
                cardNameFilter, typeFilter, maxCost, minCost, elementFilter, orElementFilter);

        Runnable refreshHandButtons = () -> {
            int count = handSel.size();
            for (int j = 0; j < n; j++) {
                CardData c = order.get(j);
                boolean inHand = holdsIdentity(handSel, c);
                if (quotas != null) {
                    // Under quotas the question is about the haul, not the card: a second Wind card
                    // is refused because the one Wind allowance is spent, though the card qualifies.
                    handBtns[j].setEnabled(inHand || quotasAdmit(handSel, c, quotas));
                    continue;
                }
                // An already-picked card stays enabled whatever room is left, or a full selection
                // could never be undone. The same rule the Confirm gate below reads, and the same
                // one askRevealPlayOntoField uses — no cost budget applies to a take into hand.
                handBtns[j].setEnabled(!mandatoryAll && (inHand
                        ? addEligible.test(c)
                        : revealTakeStillOffered(c, count, 0, maxAdd, -1, addEligible)));
            }
            // "Add 1 Forward among them to your hand" is an instruction, not an offer, so Confirm
            // stays shut while the player could still take a card they are obliged to take. Read
            // off the buttons rather than off a count, exactly as the play/remove gate is: whatever
            // closed the last one — the maxAdd cap or simply nothing else qualifying among the
            // revealed cards — is the point at which the player has done all the card asks, which
            // is what makes the gate impossible to soft-lock on a reveal that turns up no match.
            if (mustAdd && quotas == null) {
                boolean canAddMore = false;
                for (int j = 0; j < n; j++)
                    if (!holdsIdentity(handSel, order.get(j)) && handBtns[j].isEnabled()) canAddMore = true;
                confirmBtn.setEnabled(!canAddMore);
                confirmBtn.setToolTipText(canAddMore
                        ? "You must add a revealed card to your hand for this effect."
                        : null);
            }
        };

        Runnable refreshBorders = () -> {
            for (int j = 0; j < n; j++) {
                CardData c = order.get(j);
                if (holdsIdentity(handSel, c))
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(new Color(0, 200, 80), 3));
                else if (j == selectedForSwap[0])
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(Color.YELLOW, 3));
                else
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(new Color(160, 110, 220), 1));
            }
        };

        JPanel cardsPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 8));
        for (int i = 0; i < n; i++) {
            final int idx = i;
            JLabel lbl = makeCardLabel(null);
            lbl.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { showZoom(order.get(idx).imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
                @Override public void mousePressed(MouseEvent e) {
                    CardData c = order.get(idx);
                    if (holdsIdentity(handSel, c)) return;
                    if (selectedForSwap[0] == -1) {
                        selectedForSwap[0] = idx;
                    } else if (selectedForSwap[0] == idx) {
                        selectedForSwap[0] = -1;
                    } else {
                        int other = selectedForSwap[0];
                        if (holdsIdentity(handSel, order.get(other))) { selectedForSwap[0] = idx; refreshBorders.run(); return; }
                        CardData tmp = order.get(idx); order.set(idx, order.get(other)); order.set(other, tmp);
                        updateLabels.run();
                        updating[0] = true;
                        for (int j = 0; j < n; j++) handBtns[j].setSelected(holdsIdentity(handSel, order.get(j)));
                        updating[0] = false;
                        refreshHandButtons.run();
                        selectedForSwap[0] = -1;
                    }
                    refreshBorders.run();
                }
            });
            cardLabels[i] = lbl;

            JToggleButton handBtn = new JToggleButton(txt("→ Hand"));
            handBtn.setFont(FontLoader.loadPixelFont(9));
            handBtns[i] = handBtn;
            handBtn.addItemListener(ie -> {
                if (updating[0]) return;
                CardData c = order.get(idx);
                if (ie.getStateChange() == java.awt.event.ItemEvent.SELECTED) {
                    if (!holdsIdentity(handSel, c)) handSel.add(c);
                } else {
                    dropIdentity(handSel, c);
                }
                selectedForSwap[0] = -1;
                refreshHandButtons.run();
                refreshBorders.run();
            });

            JPanel wrapper = new JPanel(new BorderLayout(0, 2));
            wrapper.setOpaque(false);
            wrapper.add(lbl,     BorderLayout.CENTER);
            wrapper.add(handBtn, BorderLayout.SOUTH);
            cardsPanel.add(wrapper);
        }

        // Reflect a forced selection on the toggles themselves, so a locked button still reads
        // as "going to hand" rather than as an unavailable choice. Guarded, or the item
        // listener would re-add each card to handSel as it is set.
        updating[0] = true;
        for (int j = 0; j < n; j++) handBtns[j].setSelected(holdsIdentity(handSel, order.get(j)));
        updating[0] = false;

        // Initial button enabled state
        refreshHandButtons.run();
        refreshBorders.run();

        for (CardData c : cards) {
            new SwingWorker<ImageIcon, Void>() {
                @Override protected ImageIcon doInBackground() throws Exception {
                    Image img = ImageCache.load(c.imageUrl());
                    return img == null ? null
                            : CardAnimation.cardIcon(img, CARD_W, CARD_H);
                }
                @Override protected void done() {
                    try { ImageIcon ic = get(); if (ic != null) { imgCache.put(c, ic); updateLabels.run(); } }
                    catch (InterruptedException | ExecutionException ignored) {}
                }
            }.execute();
        }

        String filterDesc = typeFilter     != null ? typeFilter + "s"
                : jobFilter      != null ? "Job [" + jobFilter + "] Characters"
                : categoryFilter != null ? "Category [" + categoryFilter + "] Characters"
                : cardNameFilter != null ? "Card Name [" + cardNameFilter + "] cards"
                : "Characters";
        if (elementFilter != null) filterDesc = elementFilter + " " + filterDesc;
        if (orElementFilter != null) filterDesc = orElementFilter + " or " + filterDesc;
        if (maxCost >= 0) filterDesc += " of cost " + maxCost + " or less";
        JLabel instructions = new JLabel(
                txt(quotas != null
                        ? "Toggle '→ Hand' to add " + RevealQuota.describeAll(quotas)
                                + ". Swap the rest to order (left = first at bottom)."
                        : mandatoryAll
                        ? "All " + filterDesc + " go to your hand. Swap the rest to order "
                                + "(left = first at bottom)."
                        : "Toggle '→ Hand' on " + filterDesc + " (up to " + maxAdd
                                + "). Swap the rest to order (left = first at bottom)."),
                SwingConstants.CENTER);
        instructions.setFont(FontLoader.loadPixelFont(9));
        confirmBtn.addActionListener(ae -> { hideZoom(); dlg.dispose(); });

        JPanel south = new JPanel(new BorderLayout(0, 2));
        south.add(instructions, BorderLayout.NORTH);
        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        btnRow.add(confirmBtn);
        south.add(btnRow, BorderLayout.SOUTH);

        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(cardsPanel, BorderLayout.CENTER);
        dlg.getContentPane().add(south,      BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        dlg.setVisible(true);

        // The cards not taken reach the bottom in the order the player arranged them, so the
        // arrangement is read off `order` rather than off the peeked list.
        List<CardData> bottom = new ArrayList<>();
        for (CardData c : order) if (!holdsIdentity(handSel, c)) bottom.add(c);
        return new DeckLookDecision(peekIndices(cards, handSel), List.of(),
                List.of(), peekIndices(cards, bottom));
    }

    /**
     * Reveals {@code cards} (already peeked from the top of {@code deck}). The player takes
     * up to {@code maxAdd} of them to hand; any card whose name equals {@code excludeName} cannot
     * be chosen. All non-hand cards go to the Break Zone.
     */
    void revealAddUpToExcludingNameRestBz(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxAdd, String excludeName) {
        revealAddUpToRestBz(cards, deck, isP1, maxAdd,
                c -> !c.name().equalsIgnoreCase(excludeName),
                "Card Name " + excludeName + " (red) must go to Break Zone.");
    }

    /**
     * "Reveal the top N cards of your deck. Add up to M [Category X] [Type] among them to your
     * hand and put the rest of the cards into the Break Zone." — Nael 9-014L and its family.
     *
     * <p>The sibling of {@link #revealAddUpToExcludingNameRestBz}: same take-up-to-M-then-bin-the-
     * rest shape, but the cards it will let you take are named by what they <em>are</em> rather
     * than by what they are not. Eligibility is {@link #restBzFilter}.
     */
    void revealAddUpToMatchingRestBz(List<CardData> cards, Deque<CardData> deck, boolean isP1,
            int maxAdd, String categoryFilter, String typeFilter) {
        revealAddUpToRestBz(cards, deck, isP1, maxAdd,
                restBzFilter(categoryFilter, typeFilter),
                restBzFilterNote(categoryFilter, typeFilter));
    }

    /**
     * Eligibility for the reveal above. "Category XIV Forwards" (14-015R Zenos) asks for both halves,
     * where {@link #eligibleForReveal} treats its filters as alternatives; a lone filter is that
     * method's to read.
     */
    private static Predicate<CardData> restBzFilter(String categoryFilter, String typeFilter) {
        if (categoryFilter != null && typeFilter != null)
            return shuffledBottomFilter(null, categoryFilter, typeFilter, null);
        return c -> eligibleForReveal(c, null, categoryFilter, null, typeFilter, -1, -1, null, null);
    }

    /** The instruction line's description of what may be taken; empty when anything may be. */
    private static String restBzFilterNote(String categoryFilter, String typeFilter) {
        if (categoryFilter == null && typeFilter == null) return "";
        StringBuilder sb = new StringBuilder("Only ");
        if (categoryFilter != null) sb.append("Category ").append(categoryFilter).append(' ');
        sb.append(typeFilter != null ? typeFilter + "s" : "cards");
        return sb.append(" may be taken; anything else (red) goes to the Break Zone.").toString();
    }

    /**
     * "Reveal the top N cards of your deck. Add up to M [filtered] among them to your hand. Then
     * shuffle the other cards and return them to the bottom of your deck." — Bartz 27-110H,
     * Ace 9-003L.
     *
     * <p>What is shuffled is the <em>revealed remainder</em>, not the deck: the cards nobody took
     * go under the deck in an order neither player knows. That is the point of the wording, and it
     * is what separates this from the "return the other cards to the bottom of your deck in any
     * order" forms, where the player picks the order and therefore knows it.
     *
     * <p>Eligibility is {@link #shuffledBottomFilter}, not the shared {@link #eligibleForReveal} —
     * see that method for why this family cannot reuse it.
     */
    void revealAddUpToMatchingRestShuffledBottom(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxAdd, String jobFilter, String categoryFilter, String typeFilter,
            String excludeName) {
        revealAddUpTo(cards, deck, isP1, maxAdd,
                shuffledBottomFilter(jobFilter, categoryFilter, typeFilter, excludeName),
                shuffledBottomNote(jobFilter, categoryFilter, typeFilter, excludeName),
                RestGoes.SHUFFLED_BOTTOM);
    }

    /**
     * Eligibility for the reveal above: every stated filter must hold, and the excluded name must
     * not.
     *
     * <p>Deliberately not {@link #eligibleForReveal}. That helper ORs its filters and, for a bare
     * Job or Category with no type, narrows the result to Characters — both of which are
     * compensation for older patterns that dropped the printed noun. This pattern keeps the noun,
     * so inheriting either would be wrong: Bartz 27-110H takes "Category V <em>cards</em>", and
     * under the Character narrowing a Category V Summon would have been unselectable.
     */
    private static Predicate<CardData> shuffledBottomFilter(String jobFilter, String categoryFilter,
            String typeFilter, String excludeName) {
        return c -> (jobFilter      == null || CardFilters.meetsJobFilter(c, jobFilter))
                 && (categoryFilter == null || CardFilters.meetsCategoryFilter(c, categoryFilter))
                 && (typeFilter     == null || meetsRevealTypeFilter(c, typeFilter))
                 && (excludeName    == null || !c.name().equalsIgnoreCase(excludeName));
    }

    private static String shuffledBottomNote(String jobFilter, String categoryFilter,
            String typeFilter, String excludeName) {
        StringBuilder sb = new StringBuilder();
        if (jobFilter != null || categoryFilter != null || typeFilter != null) {
            sb.append("Only ");
            if (jobFilter      != null) sb.append("Job ").append(jobFilter).append(" ");
            if (categoryFilter != null) sb.append("Category ").append(categoryFilter).append(" ");
            sb.append(typeFilter != null ? typeFilter + "s" : "cards").append(" may be taken. ");
        }
        if (excludeName != null) sb.append("Card Name ").append(excludeName).append(" may not. ");
        return sb.append("The rest are shuffled and go under your deck.").toString();
    }

    /** Where the cards a reveal did not take end up. */
    private enum RestGoes { BREAK_ZONE, SHUFFLED_BOTTOM }

    /** Shared body: take up to {@code maxAdd} cards {@code eligible} accepts, route what is left. */
    /**
     * "Add all the [matching] among them to your hand and put the rest of the cards into the Break
     * Zone." — 29-095H Ramuh (XVI). No choice to make, so no prompt: the split is computed and
     * applied the way an answered reveal is, which every client arrives at identically.
     */
    void revealAddAllMatchingRestBz(List<CardData> cards, Deque<CardData> deck, boolean isP1,
            Predicate<CardData> matches) {
        List<CardData> taken = new ArrayList<>();
        for (CardData c : cards) if (matches.test(c)) taken.add(c);
        applyDeckLook(splitDecision(cards, taken, RestGoes.BREAK_ZONE), cards, deck, isP1, true, true, null,
                null, RevealTake.FIELD);
    }

    private void revealAddUpToRestBz(List<CardData> cards, Deque<CardData> deck, boolean isP1,
            int maxAdd, Predicate<CardData> eligible, String note) {
        revealAddUpTo(cards, deck, isP1, maxAdd, eligible, note, RestGoes.BREAK_ZONE);
    }

    private void revealAddUpTo(List<CardData> cards, Deque<CardData> deck, boolean isP1,
            int maxAdd, Predicate<CardData> eligible, String note, RestGoes goes) {
        resolveReveal(cards, deck, isP1,
                () -> askRevealAddUpToRestBz(cards, maxAdd, eligible, note, goes, null),
                () -> cpuRevealAddUpToRestBz(cards, maxAdd, eligible, goes),
                null);
    }

    /**
     * Packs a taken/left-over split into the answer, sending the leftovers where {@code goes} says.
     *
     * <p>A shuffle happens <b>here</b>, while the answer is being built, and never while it is
     * being applied. The answer travels as indices, so shuffling at this point puts one agreed
     * order on the wire; shuffling at apply time would have each client roll its own and the two
     * decks would silently diverge.
     */
    private static DeckLookDecision splitDecision(List<CardData> cards, List<CardData> taken,
            RestGoes goes) {
        List<CardData> rest = new ArrayList<>();
        for (CardData c : cards) if (!holdsIdentity(taken, c)) rest.add(c);
        List<Integer> restIdx = new ArrayList<>(peekIndices(cards, rest));
        if (goes == RestGoes.BREAK_ZONE)
            return new DeckLookDecision(peekIndices(cards, taken), restIdx, List.of(), List.of());
        java.util.Collections.shuffle(restIdx);
        return new DeckLookDecision(peekIndices(cards, taken), List.of(), List.of(), restIdx);
    }

    /** The AI's answer: the most expensive cards it is allowed, the rest to the Break Zone. */
    static DeckLookDecision cpuRevealAddUpToExcludingNameRestBz(List<CardData> cards,
            int maxAdd, String excludeName) {
        return cpuRevealAddUpToRestBz(cards, maxAdd, c -> !c.name().equalsIgnoreCase(excludeName));
    }

    /** As above, for a reveal whose take is restricted by category and/or type rather than name. */
    static DeckLookDecision cpuRevealAddUpToMatchingRestBz(List<CardData> cards, int maxAdd,
            String categoryFilter, String typeFilter) {
        return cpuRevealAddUpToRestBz(cards, maxAdd, restBzFilter(categoryFilter, typeFilter),
                RestGoes.BREAK_ZONE);
    }

    /** As above, for the reveals whose leftovers are shuffled under the deck instead. */
    static DeckLookDecision cpuRevealAddUpToMatchingRestShuffledBottom(List<CardData> cards,
            int maxAdd, String jobFilter, String categoryFilter, String typeFilter,
            String excludeName) {
        return cpuRevealAddUpToRestBz(cards, maxAdd,
                shuffledBottomFilter(jobFilter, categoryFilter, typeFilter, excludeName),
                RestGoes.SHUFFLED_BOTTOM);
    }

    private static DeckLookDecision cpuRevealAddUpToRestBz(List<CardData> cards, int maxAdd,
            Predicate<CardData> test) {
        return cpuRevealAddUpToRestBz(cards, maxAdd, test, RestGoes.BREAK_ZONE);
    }

    /** Shared body for all of them: the dearest cards {@code test} allows, the rest per {@code goes}. */
    private static DeckLookDecision cpuRevealAddUpToRestBz(List<CardData> cards, int maxAdd,
            Predicate<CardData> test, RestGoes goes) {
        List<Integer> eligible = new ArrayList<>();
        for (int i = 0; i < cards.size(); i++)
            if (test.test(cards.get(i))) eligible.add(i);
        eligible.sort(java.util.Comparator.comparingInt((Integer i) -> cards.get(i).cost()).reversed());

        List<Integer> toHand = new ArrayList<>(eligible.subList(0, Math.min(maxAdd, eligible.size())));
        List<CardData> taken = new ArrayList<>();
        for (int i : toHand) taken.add(cards.get(i));
        return splitDecision(cards, taken, goes);
    }

    /**
     * @param quotas when non-null, the selection rule instead of {@code maxAdd}/{@code eligible}:
     *     several separate allowances rather than one count over one filter, so a card taken
     *     against one of them does not close the others. See {@link RevealQuota}. The two rules are
     *     alternatives and no printing states both.
     */
    private DeckLookDecision askRevealAddUpToRestBz(List<CardData> cards,
            int maxAdd, Predicate<CardData> eligible, String note, RestGoes goes,
            List<RevealQuota> quotas) {
        int n = cards.size();
        JDialog dlg = new JDialog(frame,
                "Reveal — Add to Hand ("
                + (quotas != null ? RevealQuota.describeAll(quotas) : "up to " + maxAdd) + "), "
                + (goes == RestGoes.BREAK_ZONE ? "Rest to Break Zone"
                                               : "Rest Shuffled Under Your Deck"), true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        Map<CardData, ImageIcon> imgCache = new LinkedHashMap<>();
        JLabel[] cardLabels = new JLabel[n];
        List<CardData> handSel = new ArrayList<>();

        JButton confirmBtn = new JButton("Confirm");
        confirmBtn.setFont(FontLoader.loadPixelFont(11));

        JToggleButton[] handBtns = new JToggleButton[n];

        Runnable refreshHandButtons = () -> {
            int count = handSel.size();
            for (int j = 0; j < n; j++) {
                CardData c = cards.get(j);
                boolean inHand = holdsIdentity(handSel, c);
                // Under quotas the question is about the haul, not the card: a second Wind card is
                // refused because the one Wind allowance is spent, even though the card qualifies.
                handBtns[j].setEnabled(quotas != null
                        ? inHand || quotasAdmit(handSel, c, quotas)
                        : eligible.test(c) && (inHand || count < maxAdd));
            }
        };

        Runnable refreshBorders = () -> {
            for (int j = 0; j < n; j++) {
                CardData c = cards.get(j);
                boolean excluded = !eligible.test(c);
                if (holdsIdentity(handSel, c))
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(new Color(0, 200, 80), 3));
                else if (excluded)
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(Color.RED, 2));
                else
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(new Color(160, 110, 220), 1));
            }
        };

        JPanel cardsPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 8));
        for (int i = 0; i < n; i++) {
            final int idx = i;
            JLabel lbl = makeCardLabel(null);
            lbl.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { showZoom(cards.get(idx).imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
            });
            cardLabels[i] = lbl;

            JToggleButton handBtn = new JToggleButton(txt("→ Hand"));
            handBtn.setFont(FontLoader.loadPixelFont(9));
            handBtns[i] = handBtn;
            handBtn.addItemListener(ie -> {
                CardData c = cards.get(idx);
                if (ie.getStateChange() == java.awt.event.ItemEvent.SELECTED) {
                    if (!holdsIdentity(handSel, c)) handSel.add(c);
                } else {
                    dropIdentity(handSel, c);
                }
                refreshHandButtons.run();
                refreshBorders.run();
            });

            JPanel wrapper = new JPanel(new BorderLayout(0, 2));
            wrapper.setOpaque(false);
            wrapper.add(lbl,     BorderLayout.CENTER);
            wrapper.add(handBtn, BorderLayout.SOUTH);
            cardsPanel.add(wrapper);
        }

        refreshHandButtons.run();
        refreshBorders.run();

        for (CardData c : cards) {
            new SwingWorker<ImageIcon, Void>() {
                @Override protected ImageIcon doInBackground() throws Exception {
                    Image img = ImageCache.load(c.imageUrl());
                    return img == null ? null
                            : CardAnimation.cardIcon(img, CARD_W, CARD_H);
                }
                @Override protected void done() {
                    try {
                        ImageIcon ic = get();
                        int j = cards.indexOf(c);
                        if (ic != null && j >= 0) { imgCache.put(c, ic); cardLabels[j].setIcon(ic); cardLabels[j].setText(null); }
                    } catch (InterruptedException | ExecutionException ignored) {}
                }
            }.execute();
        }

        JLabel instructions = new JLabel(
                txt("Toggle '→ Hand' to add cards (up to " + maxAdd + ")."
                        + (note.isEmpty() ? "" : " " + note)),
                SwingConstants.CENTER);
        instructions.setFont(FontLoader.loadPixelFont(9));
        confirmBtn.addActionListener(ae -> { hideZoom(); dlg.dispose(); });

        JPanel south = new JPanel(new BorderLayout(0, 2));
        south.add(instructions, BorderLayout.NORTH);
        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        btnRow.add(confirmBtn);
        south.add(btnRow, BorderLayout.SOUTH);

        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(cardsPanel, BorderLayout.CENTER);
        dlg.getContentPane().add(south,      BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        dlg.setVisible(true);

        return splitDecision(cards, handSel, goes);
    }

    /**
     * Reveals {@code cards} (already peeked from the top of {@code deck}). The player takes up to
     * one card of each type in {@code types} to hand — "Add 1 Forward, 1 Backup, and 1 Summon
     * among them to your hand" (10-138S Ramza). Everything not taken goes to the Break Zone.
     *
     * <p>A quota per type rather than one count over all of them, which is the whole of what
     * separates this from {@link #revealAddUpToExcludingNameRestBz}: revealing two Forwards and a
     * Backup takes one of each, and the spare Forward is broken. Card types are mutually
     * exclusive, so each revealed card answers to at most one quota and the quotas never compete.
     *
     * <p>{@code types} arrives as printed, so a type named twice asks for two of it.
     */
    void revealAddOnePerTypeToHandRestBz(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, List<String> types) {
        resolveReveal(cards, deck, isP1,
                () -> askRevealAddOnePerTypeToHandRestBz(cards, types),
                () -> cpuRevealAddOnePerTypeToHandRestBz(cards, types),
                null);
    }

    /** How many of {@code types} name {@code type} — the quota for that row. */
    private static int quotaFor(List<String> types, String type) {
        int q = 0;
        for (String t : types) if (t.equalsIgnoreCase(type)) q++;
        return q;
    }

    /**
     * The AI's answer: for each quota, the most expensive card of that type it has not already
     * taken; everything else to the Break Zone.
     *
     * <p>Package-private and pure, so it can be asserted on without a window — the same reason
     * its siblings in this class are.
     */
    static DeckLookDecision cpuRevealAddOnePerTypeToHandRestBz(List<CardData> cards,
            List<String> types) {
        List<Integer> toHand = new ArrayList<>();
        for (String type : types) {
            int best = -1;
            for (int i = 0; i < cards.size(); i++) {
                if (toHand.contains(i)) continue;
                if (!meetsRevealTypeFilter(cards.get(i), type)) continue;
                if (best < 0 || cards.get(i).cost() > cards.get(best).cost()) best = i;
            }
            if (best >= 0) toHand.add(best);
        }
        List<Integer> toBreak = new ArrayList<>();
        for (int i = 0; i < cards.size(); i++) if (!toHand.contains(i)) toBreak.add(i);
        return new DeckLookDecision(toHand, toBreak, List.of(), List.of());
    }

    private DeckLookDecision askRevealAddOnePerTypeToHandRestBz(List<CardData> cards,
            List<String> types) {
        int n = cards.size();
        JDialog dlg = new JDialog(frame,
                "Reveal — Add 1 " + String.join(", 1 ", types) + " to Hand, Rest to Break Zone", true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        Map<CardData, ImageIcon> imgCache = new LinkedHashMap<>();
        JLabel[] cardLabels = new JLabel[n];
        List<CardData> handSel = new ArrayList<>();

        JButton confirmBtn = new JButton("Confirm");
        confirmBtn.setFont(FontLoader.loadPixelFont(11));

        JToggleButton[] handBtns = new JToggleButton[n];

        // A card is offered while its own type still has room. Counting the selection by type is
        // what makes the three quotas independent: filling the Forward slot must not close the
        // Backup one, which a single running total would do.
        Runnable refreshHandButtons = () -> {
            for (int j = 0; j < n; j++) {
                CardData c = cards.get(j);
                String type = revealTypeOf(c, types);
                boolean inHand = holdsIdentity(handSel, c);
                if (type == null) { handBtns[j].setEnabled(false); continue; }
                int taken = 0;
                for (CardData sel : handSel) if (type.equalsIgnoreCase(revealTypeOf(sel, types))) taken++;
                handBtns[j].setEnabled(inHand || taken < quotaFor(types, type));
            }
        };

        Runnable refreshBorders = () -> {
            for (int j = 0; j < n; j++) {
                CardData c = cards.get(j);
                if (holdsIdentity(handSel, c))
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(new Color(0, 200, 80), 3));
                else if (revealTypeOf(c, types) == null)
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(Color.RED, 2));
                else
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(new Color(160, 110, 220), 1));
            }
        };

        JPanel cardsPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 8));
        for (int i = 0; i < n; i++) {
            final int idx = i;
            JLabel lbl = makeCardLabel(null);
            lbl.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { showZoom(cards.get(idx).imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
            });
            cardLabels[i] = lbl;

            JToggleButton handBtn = new JToggleButton(txt("→ Hand"));
            handBtn.setFont(FontLoader.loadPixelFont(9));
            handBtns[i] = handBtn;
            handBtn.addItemListener(ie -> {
                CardData c = cards.get(idx);
                if (ie.getStateChange() == java.awt.event.ItemEvent.SELECTED) {
                    if (!holdsIdentity(handSel, c)) handSel.add(c);
                } else {
                    dropIdentity(handSel, c);
                }
                refreshHandButtons.run();
                refreshBorders.run();
            });

            JPanel wrapper = new JPanel(new BorderLayout(0, 2));
            wrapper.setOpaque(false);
            wrapper.add(lbl,     BorderLayout.CENTER);
            wrapper.add(handBtn, BorderLayout.SOUTH);
            cardsPanel.add(wrapper);
        }

        refreshHandButtons.run();
        refreshBorders.run();

        for (CardData c : cards) {
            new SwingWorker<ImageIcon, Void>() {
                @Override protected ImageIcon doInBackground() throws Exception {
                    Image img = ImageCache.load(c.imageUrl());
                    return img == null ? null
                            : CardAnimation.cardIcon(img, CARD_W, CARD_H);
                }
                @Override protected void done() {
                    try {
                        ImageIcon ic = get();
                        int j = cards.indexOf(c);
                        if (ic != null && j >= 0) { imgCache.put(c, ic); cardLabels[j].setIcon(ic); cardLabels[j].setText(null); }
                    } catch (InterruptedException | ExecutionException ignored) {}
                }
            }.execute();
        }

        JLabel instructions = new JLabel(
                txt("Toggle '→ Hand' to add up to 1 " + String.join(", 1 ", types)
                        + ". Everything else (red is ineligible) goes to your Break Zone."),
                SwingConstants.CENTER);
        instructions.setFont(FontLoader.loadPixelFont(9));
        confirmBtn.addActionListener(ae -> { hideZoom(); dlg.dispose(); });

        JPanel south = new JPanel(new BorderLayout(0, 2));
        south.add(instructions, BorderLayout.NORTH);
        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        btnRow.add(confirmBtn);
        south.add(btnRow, BorderLayout.SOUTH);

        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(cardsPanel, BorderLayout.CENTER);
        dlg.getContentPane().add(south,      BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        dlg.setVisible(true);

        List<CardData> broken = new ArrayList<>();
        for (CardData c : cards) if (!holdsIdentity(handSel, c)) broken.add(c);
        return new DeckLookDecision(peekIndices(cards, handSel), peekIndices(cards, broken),
                List.of(), List.of());
    }

    // ---------------------------------------------------------------- per-Element quotas

    /**
     * "Reveal the top N cards of your deck. Add up to 1 [Element] card and up to 1 [Element] card
     * among them to your hand, and [put the rest into the Break Zone | return the other cards to
     * the bottom of your deck in any order]." — Shantotto 14-067H, Terra 27-014H, Cindy 27-063H.
     *
     * <p>Routes to whichever of the two reveal dialogs matches the destination, handing each the
     * quota list in place of its usual count-and-filter rule: only the selection differs between
     * these and their flat-filter siblings, and the leftovers behave exactly as they do there —
     * which for the bottom-of-deck arm means the player still orders them.
     */
    void revealAddPerElementQuota(List<CardData> cards, Deque<CardData> deck, boolean isP1,
            List<RevealQuota> quotas, boolean restToBreakZone) {
        if (restToBreakZone) {
            resolveReveal(cards, deck, isP1,
                    () -> askRevealAddUpToRestBz(cards, 0, c -> false, "", RestGoes.BREAK_ZONE, quotas),
                    () -> cpuRevealAddPerQuotaRestBz(cards, quotas),
                    null);
        } else {
            resolveReveal(cards, deck, isP1,
                    () -> askRevealAddUpToMatchingRestBottom(cards, 0, null, null, null, null, -1, -1,
                            null, null, false, quotas, false),
                    () -> cpuRevealAddPerQuotaRestBottom(cards, quotas),
                    null);
        }
    }

    /**
     * Whether {@code taken} plus {@code candidate} is a legal haul under {@code quotas} — that is,
     * whether every card in it can be charged to a distinct allowance it fills.
     *
     * <p>Not a per-card test, because Elements are not mutually exclusive the way card types are.
     * Shantotto 14-067H offers "up to 1 Wind card and up to 1 Earth card"; a Wind/Earth multicard
     * fills either one but spends only one. Ask each card in isolation and two such cards look
     * legal when only one may be taken, so the question has to be put about the haul as a whole.
     *
     * <p>Settled by augmenting paths — the standard bipartite matching, cards on one side and
     * allowance <em>slots</em> on the other (a quota of 2 contributing two slots). The haul is
     * legal exactly when every card can be matched. The corpus never exceeds three cards and two
     * allowances, so the cost of this is irrelevant and its being obviously right is not.
     */
    static boolean quotasAdmit(List<CardData> taken, CardData candidate, List<RevealQuota> quotas) {
        List<CardData> haul = new ArrayList<>(taken);
        if (candidate != null) haul.add(candidate);
        if (haul.size() > RevealQuota.totalCount(quotas)) return false;

        // Slot i belongs to the quota named here, so a quota of 2 offers two interchangeable slots.
        List<RevealQuota> slots = new ArrayList<>();
        for (RevealQuota q : quotas) for (int i = 0; i < q.count(); i++) slots.add(q);

        int[] slotOwner = new int[slots.size()];
        java.util.Arrays.fill(slotOwner, -1);
        for (int card = 0; card < haul.size(); card++)
            if (!assignToSlot(card, haul, slots, slotOwner, new boolean[slots.size()])) return false;
        return true;
    }

    /**
     * One augmenting step: seat {@code card} in some slot it fills, displacing an earlier card only
     * where that card can be re-seated elsewhere. {@code seen} keeps the walk from revisiting a
     * slot within this step, which is what makes it terminate.
     */
    private static boolean assignToSlot(int card, List<CardData> haul, List<RevealQuota> slots,
            int[] slotOwner, boolean[] seen) {
        for (int s = 0; s < slots.size(); s++) {
            if (seen[s] || !slots.get(s).accepts(haul.get(card))) continue;
            seen[s] = true;
            if (slotOwner[s] < 0 || assignToSlot(slotOwner[s], haul, slots, slotOwner, seen)) {
                slotOwner[s] = card;
                return true;
            }
        }
        return false;
    }

    /**
     * The AI's answer to a per-quota reveal: the dearest cards the allowances can be made to cover,
     * everything else where {@code goes} says.
     *
     * <p>Greedy by descending cost, keeping a card only while the haul stays legal. That is optimal
     * and not merely reasonable: what {@link #quotasAdmit} accepts is the independent sets of a
     * transversal matroid, and greedy by weight is exact on a matroid. So the AI takes the most
     * expensive legal haul, never painting itself into a corner by spending an allowance a later
     * card needed.
     *
     * <p>Package-private and pure, so it can be asserted on without a window — the same reason its
     * siblings in this class are.
     */
    static DeckLookDecision cpuRevealAddPerQuotaRestBz(List<CardData> cards,
            List<RevealQuota> quotas) {
        return cpuRevealAddPerQuota(cards, quotas, RestGoes.BREAK_ZONE);
    }

    /** Shared body; {@code goes} is private, so the two destinations get their own entry points. */
    private static DeckLookDecision cpuRevealAddPerQuota(List<CardData> cards,
            List<RevealQuota> quotas, RestGoes goes) {
        List<Integer> byCost = new ArrayList<>();
        for (int i = 0; i < cards.size(); i++) byCost.add(i);
        byCost.sort(java.util.Comparator.comparingInt((Integer i) -> cards.get(i).cost()).reversed());

        List<CardData> taken = new ArrayList<>();
        List<Integer>  toHand = new ArrayList<>();
        for (int i : byCost) {
            if (!quotasAdmit(taken, cards.get(i), quotas)) continue;
            taken.add(cards.get(i));
            toHand.add(i);
        }
        // Restored to reveal order: the answer travels as indices and the two clients must build
        // the same list, and cost order is not the order anyone saw the cards in.
        java.util.Collections.sort(toHand);
        List<CardData> takenInOrder = new ArrayList<>();
        for (int i : toHand) takenInOrder.add(cards.get(i));
        return splitDecision(cards, takenInOrder, goes);
    }

    /**
     * The AI's answer when the leftovers go to the <em>bottom of the deck</em> in a chosen order
     * rather than to the Break Zone — Shantotto 14-067H against Terra 27-014H and Cindy 27-063H.
     *
     * <p>Same take, different destination. The leftovers keep the order they were revealed in,
     * which is the AI's standing answer to "in any order" everywhere else in this class.
     */
    static DeckLookDecision cpuRevealAddPerQuotaRestBottom(List<CardData> cards,
            List<RevealQuota> quotas) {
        DeckLookDecision taken = cpuRevealAddPerQuotaRestBz(cards, quotas);
        return new DeckLookDecision(taken.toHand(), List.of(), List.of(), taken.toBreak());
    }

    /** Which of {@code types} {@code c} answers to, or {@code null} when it answers to none. */
    private static String revealTypeOf(CardData c, List<String> types) {
        for (String t : types) if (meetsRevealTypeFilter(c, t)) return t;
        return null;
    }

    /**
     * "Reveal N cards. Play up to {@code maxPlay} matching {@code typeFilter} onto the field;
     * return the rest to the bottom of the deck in any order."
     *
     * <p>The player clicks "→ Field" to select up to {@code maxPlay} eligible cards.
     * Clicking two non-selected cards swaps their bottom-of-deck order.
     */
    void revealPlayTypeOntoFieldRestBottom(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxPlay, String typeFilter, String categoryFilter, String jobFilter,
            boolean mustPlay, Consumer<CardData> playOntoField) {
        // The label reads in the order the cards print their filters: "Category FFTA2 Character",
        // "Job Dawn Warrior Character".
        String typeLabel = (categoryFilter != null ? "Category " + categoryFilter + " " : "")
                + (jobFilter != null ? "Job " + jobFilter + " " : "") + typeFilter;
        Predicate<CardData> eligible = c ->
                meetsRevealTypeFilter(c, typeFilter) && CardFilters.meetsCategoryFilter(c, categoryFilter)
                && CardFilters.meetsJobFilter(c, jobFilter);
        resolveRevealPlayOntoField(cards, deck, isP1, maxPlay, typeLabel, eligible,
                RevealRest.BOTTOM, playOntoField, RevealTake.FIELD, mustPlay);
    }

    /**
     * {@code elements} is the element filter, empty meaning "any element". A card satisfies it by
     * carrying any one of them, so a Multi-Element card matching either half of Prishe 14-128H's
     * "Wind Character or Earth Character" qualifies once — the reading {@code containsElement}
     * already gives the single-element printings.
     *
     * <p>The list is joined in its printed order to label the picker, which is why the caller hands
     * over an ordered list rather than a set.
     */
    void revealPlayElementTypeCostOntoField(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxPlay, List<String> elements, String typeFilter,
            int costVal, String costCmp, boolean mustPlay,
            RevealRest rest, Consumer<CardData> playOntoField) {
        String typeLabel = (elements.isEmpty() ? "" : String.join(" or ", elements) + " ") + typeFilter
                + CardFilters.formatCostFilterLabel(costVal, costCmp);
        Predicate<CardData> eligible = c ->
                meetsRevealTypeFilter(c, typeFilter)
                && (elements.isEmpty() || elements.stream().anyMatch(c::containsElement))
                && CardFilters.meetsCostConstraint(c.cost(), costVal, costCmp);
        resolveRevealPlayOntoField(cards, deck, isP1, maxPlay, typeLabel, eligible,
                rest, playOntoField, mustPlay);
    }

    /**
     * "Play up to {@code maxPlay} Card Name {@code cardName} or Job {@code job} of cost
     * {@code maxCost} or less among them onto the field; rest to the bottom of the deck in any
     * order." — combined Card-Name-or-Job filter (e.g. "Card Name Moogle (XIV) or Job Moogle").
     */
    void revealPlayNamedOrJobMaxCostOntoFieldRestBottom(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxPlay, String cardName, String job, int maxCost, Consumer<CardData> playOntoField) {
        String typeLabel = "Card Name " + cardName + " or Job " + job
                + (maxCost >= 0 ? " of cost " + maxCost + " or less" : "");
        Predicate<CardData> eligible = c ->
                (CardFilters.meetsCardNameFilter(c, cardName) || CardFilters.meetsJobFilter(c, job))
                && (maxCost < 0 || c.cost() <= maxCost);
        // 14-031R Good King Moggle Mog XII prints "up to 1", the only card here.
        resolveRevealPlayOntoField(cards, deck, isP1, maxPlay, typeLabel, eligible,
                RevealRest.BOTTOM, playOntoField, false);
    }

    /**
     * "Play up to {@code maxPlay} Job {@code job} {@code typeFilter}s with a total cost of
     * {@code totalCost} or less among them onto the field; rest to the bottom of the deck in any
     * order." — Warrior of Light 10-065L and Curilla 22-097L.
     *
     * <p>The only member of this family carrying a budget as well as a count. Warrior of Light
     * prints no count ("as many as you want") and passes {@link Integer#MAX_VALUE}, leaving
     * {@code totalCost} to do all the work; Curilla prints both and both bind.
     */
    void revealPlayUpToJobTypeTotalCostOntoFieldRestBottom(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxPlay, String job, String typeFilter, int totalCost,
            Consumer<CardData> playOntoField) {
        String typeLabel = "Job " + job + " " + typeFilter;
        Predicate<CardData> eligible = c ->
                meetsRevealTypeFilter(c, typeFilter) && CardFilters.meetsJobFilter(c, job);
        // Both printings are optional: Curilla's "up to 2" and Warrior of Light 10-065L's
        // "as many as you want", which says so in words rather than with "up to".
        resolveRevealPlayOntoField(cards, deck, isP1, maxPlay, totalCost, typeLabel,
                eligible, RevealRest.BOTTOM, playOntoField, RevealTake.FIELD, false);
    }

    /**
     * "Play up to 1 {@code type}, up to 1 {@code type} and up to 1 {@code type} with a total cost
     * of {@code totalCost} or less among them onto the field; the rest go where {@code rest}
     * says." — Mid Previa 26-115H.
     *
     * <p>A quota per card type <em>and</em> a shared budget, which is what separates it from
     * {@link #revealPlayUpToJobTypeTotalCostOntoFieldRestBottom}: there one filter admits every
     * pick and only the budget and the count bind, here each type has its own slot. Revealing
     * three cheap Forwards plays one of them, however much budget is left over.
     *
     * <p>{@code types} arrives as printed and holds one entry per card allowed, so a type named
     * twice asks for two of it.
     */
    void revealPlayPerTypeQuotaTotalCostOntoField(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, List<String> types, int totalCost, RevealRest rest,
            Consumer<CardData> playOntoField) {
        String typeLabel = describeTypeQuotas(types)
                + " with a total cost of " + totalCost + " or less";
        // The quota check below decides which of the named types a card may still fill; this only
        // has to keep everything else out of the dialog.
        Predicate<CardData> eligible = c -> revealTypeOf(c, types) != null;
        // Every printing is an "up to", so taking nothing is a legal answer.
        resolveRevealPlayOntoField(cards, deck, isP1, types.size(), totalCost, typeLabel,
                eligible, rest, playOntoField, RevealTake.FIELD, false, typeQuotaRule(types));
    }

    /**
     * "Play up to 1 [quota] and up to 1 [quota] among them onto the field. Then, shuffle the other
     * cards and return them to the bottom of your deck." — Jayden Rundall 30-104H, whose two quotas
     * are "Category FFBE Character of cost 2 or less" and "… of cost 4 or less".
     *
     * <p>The quotas overlap — a cost-1 FFBE Character fills either — so a haul is admitted by
     * {@link #quotasAdmit}, the matching the add-to-hand quotas already use, rather than by type.
     * Two cost-4 Characters are not a legal haul; a cost-4 and a cost-1 are.
     */
    void revealPlayPerQuotaOntoField(List<CardData> cards, Deque<CardData> deck, boolean isP1,
            List<RevealQuota> quotas, RevealRest rest, Consumer<CardData> playOntoField) {
        Predicate<CardData> eligible = c -> quotas.stream().anyMatch(q -> q.accepts(c));
        // "Play up to": taking nothing is a legal answer.
        resolveRevealPlayOntoField(cards, deck, isP1, RevealQuota.totalCount(quotas), -1,
                RevealQuota.describeAll(quotas), eligible, rest, playOntoField, RevealTake.FIELD, false,
                (taken, c) -> quotasAdmit(taken, c, quotas));
    }

    /** Mid Previa 26-115H's per-type quotas as a haul rule: room left in the quota {@code c} fills. */
    static BiPredicate<List<CardData>, CardData> typeQuotaRule(List<String> types) {
        return (taken, c) -> typeQuotaHasRoom(c, taken, types);
    }

    /** The printed quota list as one phrase: "up to 1 Forward, up to 1 Backup, up to 1 Monster". */
    private static String describeTypeQuotas(List<String> types) {
        List<String> parts = new ArrayList<>();
        List<String> seen  = new ArrayList<>();
        for (String t : types) {
            if (seen.stream().anyMatch(s -> s.equalsIgnoreCase(t))) continue;
            seen.add(t);
            int quota = quotaFor(types, t);
            parts.add("up to " + quota + " " + t + (quota == 1 ? "" : "s"));
        }
        return String.join(", ", parts);
    }

    /**
     * "Play 1 {@code typeFilter} of cost {@code typeMaxCost} or less [other than Multi-Element] or
     * 1 Card Name {@code cardName} of cost {@code nameMaxCost} or less among them onto the field;
     * rest to the bottom of the deck in any order." (Syldra 29-101H.)
     *
     * <p>Two alternatives with separate ceilings, collapsed into the one predicate the rest of this
     * family already takes — a card qualifies by satisfying either branch, and only one card is
     * played whichever branch supplied it.
     */
    void revealPlayTypeCostOrNamedCostOntoFieldRestBottom(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, String typeFilter, int typeMaxCost, boolean excludeMultiElement,
            String cardName, int nameMaxCost, Consumer<CardData> playOntoField) {
        String typeLabel = typeFilter + " of cost " + typeMaxCost + " or less"
                + (excludeMultiElement ? " other than Multi-Element" : "")
                + " or Card Name " + cardName + " of cost " + nameMaxCost + " or less";
        Predicate<CardData> eligible = c ->
                (meetsRevealTypeFilter(c, typeFilter)
                        && c.cost() <= typeMaxCost
                        && !(excludeMultiElement && c.containsElement("Multi-Element")))
                || (CardFilters.meetsCardNameFilter(c, cardName) && c.cost() <= nameMaxCost);
        // Syldra 29-101H prints "Play 1 …", so the pick is owed once either branch is met.
        resolveRevealPlayOntoField(cards, deck, isP1, 1, typeLabel, eligible,
                RevealRest.BOTTOM, playOntoField, true);
    }

    /**
     * "Reveal the top N cards of your deck. Remove 1 [Category X] card among them from the game and
     * return the other cards to the bottom of your deck in any order." — Snow 18-109C and Warrior
     * of Light 20-004C, which prints the same sentence with no filter.
     *
     * <p>The same interaction as its play-onto-field siblings and so the same dialog: pick one of
     * the revealed cards, order the leftovers into the bottom of the deck. Only the destination
     * differs, and {@code takeCard} is what carries it — this class moves nothing but the leftovers.
     *
     * <p>{@code categoryFilter} may be null, which offers every revealed card.
     */
    void revealRemoveOneFromGameRestBottom(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, String categoryFilter, Consumer<CardData> takeCard) {
        String typeLabel = (categoryFilter != null ? "Category " + categoryFilter + " " : "") + "card";
        Predicate<CardData> eligible = c -> CardFilters.meetsCategoryFilter(c, categoryFilter);
        // "Remove 1 [Category X] card among them from the game" — an instruction, so the take is
        // owed once the reveal turns up something that satisfies it. 18-109C Snow, 20-004C Warrior
        // of Light and 22-052H Helena Leonis all print it that way, and the pattern behind this
        // admits no "up to" arm at all, so a future optional printing would go unparsed rather
        // than arrive here mislabelled.
        resolveRevealPlayOntoField(cards, deck, isP1, 1, typeLabel, eligible,
                RevealRest.BOTTOM, takeCard, RevealTake.RFG_CASTABLE, true);
    }

    /**
     * "Reveal the top N cards of your deck. Play up to M Category C [Type] among them onto the
     * field. Then, shuffle the other cards revealed and return them to the bottom of your deck."
     * — Chaos Advent 27-006R.
     *
     * <p>What the played card then becomes is {@code playOntoField}'s business, not this class's:
     * Chaos Advent's Element and Job grant rides on the same consumer that puts it into play.
     */
    void revealPlayCategoryTypeRestShuffledBottom(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxPlay, String category, String type,
            Consumer<CardData> playOntoField) {
        String typeLabel = "Category " + category + " " + type;
        Predicate<CardData> eligible = c -> CardFilters.meetsCategoryFilter(c, category)
                && meetsRevealTypeFilter(c, type);
        // Chaos Advent 27-006R prints "up to 1".
        resolveRevealPlayOntoField(cards, deck, isP1, maxPlay, typeLabel, eligible,
                RevealRest.SHUFFLED_BOTTOM, playOntoField, RevealTake.FIELD, false);
    }

    /**
     * "Reveal the top N cards of your deck. Remove 1 card with Warp among them from the game and
     * place 1 Warp Counter on it. Then shuffle the other cards and return them to the bottom of
     * your deck." — Setzer 29-103H.
     *
     * <p>"A card with Warp" is one that prints a Warp value; what the counter placed on it is
     * worth is the card's business, and {@code takeCard} is what puts it there.
     */
    void revealRemoveWarpCardRestShuffledBottom(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, Consumer<CardData> takeCard) {
        // 29-103H Setzer's "Remove 1 card with Warp among them from the game", likewise an
        // instruction and likewise the only wording its pattern accepts.
        resolveRevealPlayOntoField(cards, deck, isP1, 1, "card with Warp",
                c -> c.warpValue() > 0, RevealRest.SHUFFLED_BOTTOM, takeCard,
                RevealTake.RFG_WARP_COUNTER, true);
    }

    /** Routes the choice these three effects share to whoever is sitting in the seat. */
    private void resolveRevealPlayOntoField(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxPlay, String typeLabel, Predicate<CardData> eligible,
            RevealRest rest, Consumer<CardData> playOntoField, boolean mustPlay) {
        resolveRevealPlayOntoField(cards, deck, isP1, maxPlay, typeLabel, eligible, rest,
                playOntoField, RevealTake.FIELD, mustPlay);
    }

    /**
     * As above, for a reveal whose picks go somewhere other than the field. Only the words change
     * here — {@code take} names the destination for the dialog and the log, while what actually
     * happens to a picked card is {@code takeCard}'s business, as it already was.
     */
    private void resolveRevealPlayOntoField(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxPlay, String typeLabel, Predicate<CardData> eligible,
            RevealRest rest, Consumer<CardData> takeCard, RevealTake take, boolean mustPlay) {
        resolveRevealPlayOntoField(cards, deck, isP1, maxPlay, -1, typeLabel, eligible, rest,
                takeCard, take, mustPlay);
    }

    /**
     * As above, with a shared budget the picks have to fit inside: Warrior of Light 10-065L
     * plays "as many ... as you want with a total cost of 5 or less", which caps the sum of the
     * chosen costs rather than how many are chosen.
     *
     * <p>{@code costBudget} of {@code -1} means no budget, which is every other caller.
     */
    /**
     * {@code mustPlay} is the printed "up to" — or rather its absence. "Play 1 Forward … among
     * them" is an instruction, so the player has to take it if the reveal turned one up, while
     * "Play up to 1" leaves taking none a legal answer. Only the human seat needs telling: the AI
     * below already fills to the cap, so it satisfies either reading without knowing which it is.
     */
    private void resolveRevealPlayOntoField(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxPlay, int costBudget, String typeLabel,
            Predicate<CardData> eligible, RevealRest rest, Consumer<CardData> takeCard,
            RevealTake take, boolean mustPlay) {
        resolveRevealPlayOntoField(cards, deck, isP1, maxPlay, costBudget, typeLabel, eligible,
                rest, takeCard, take, mustPlay, null);
    }

    /**
     * As above, for an effect printing quotas as well — Mid Previa 26-115H's one per card type,
     * Jayden Rundall 30-104H's overlapping two. {@code haulRule} answers whether the cards taken so
     * far plus one more are still a legal haul. Every other caller passes {@code null} and is
     * bounded by {@code maxPlay} alone.
     *
     * <p>A take onto the field also asks whether each card may enter, beside the ones already
     * picked ({@link Callbacks#mayEnterField}): a card that cannot is not offered, to either seat.
     */
    private void resolveRevealPlayOntoField(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, int maxPlay, int costBudget, String typeLabel,
            Predicate<CardData> eligible, RevealRest rest, Consumer<CardData> takeCard,
            RevealTake take, boolean mustPlay, BiPredicate<List<CardData>, CardData> haulRule) {
        Predicate<CardData> offered = eligible;
        BiPredicate<List<CardData>, CardData> haul = haulRule;
        if (take == RevealTake.FIELD) {
            offered = c -> eligible.test(c) && cb.mayEnterField().admits(c, List.of(), isP1);
            haul = (taken, c) -> (haulRule == null || haulRule.test(taken, c))
                    && cb.mayEnterField().admits(c, taken, isP1);
        }
        Predicate<CardData> offeredFinal = offered;
        BiPredicate<List<CardData>, CardData> haulFinal = haul;
        resolveReveal(cards, deck, isP1,
                () -> askRevealPlayOntoField(cards, maxPlay, costBudget, typeLabel, offeredFinal, rest, take, mustPlay, haulFinal),
                () -> cpuRevealPlayOntoField(cards, maxPlay, costBudget, offeredFinal, rest, haulFinal),
                takeCard, take);
    }

    /**
     * The AI's answer: the dearest cards it is allowed to play, and the rest wherever the effect
     * sends them. Takes the same {@code eligible} predicate the dialog offers a human, so the two
     * seats are choosing from the same cards.
     */
    static DeckLookDecision cpuRevealPlayOntoField(List<CardData> cards, int maxPlay,
            Predicate<CardData> eligible, RevealRest rest) {
        return cpuRevealPlayOntoField(cards, maxPlay, -1, eligible, rest);
    }

    /**
     * As above, refusing any card that would push the picks past {@code costBudget}.
     *
     * <p>Still dearest-first, as the unbudgeted form is. Cheapest-first would fit more cards
     * into the same budget, but "the dearest it is allowed to play" is the choice this seat
     * already makes everywhere else, and the two should not disagree by accident.
     */
    static DeckLookDecision cpuRevealPlayOntoField(List<CardData> cards, int maxPlay,
            int costBudget, Predicate<CardData> eligible, RevealRest rest) {
        return cpuRevealPlayOntoField(cards, maxPlay, costBudget, eligible, rest, null);
    }

    /**
     * As above, honouring the effect's quotas when it prints them — the same rule the dialog offers
     * a human, so the two seats are choosing from the same cards. Dearest-first stays exact under
     * overlapping quotas for the reason {@link #cpuRevealAddPerQuotaRestBz} gives.
     */
    static DeckLookDecision cpuRevealPlayOntoField(List<CardData> cards, int maxPlay,
            int costBudget, Predicate<CardData> eligible, RevealRest rest,
            BiPredicate<List<CardData>, CardData> haulRule) {
        List<Integer> playable = new ArrayList<>();
        for (int i = 0; i < cards.size(); i++)
            if (eligible.test(cards.get(i))) playable.add(i);
        playable.sort(java.util.Comparator.comparingInt((Integer i) -> cards.get(i).cost()).reversed());

        List<Integer> toField = new ArrayList<>();
        List<CardData> taken = new ArrayList<>();
        int spent = 0;
        for (int i : playable) {
            if (toField.size() >= maxPlay) break;
            CardData c = cards.get(i);
            if (costBudget >= 0 && spent + c.cost() > costBudget) continue;
            if (haulRule != null && !haulRule.test(taken, c)) continue;
            toField.add(i);
            taken.add(c);
            spent += c.cost();
        }
        List<Integer> leftover = new ArrayList<>();
        for (int i = 0; i < cards.size(); i++) if (!toField.contains(i)) leftover.add(i);
        return arrangeRest(leftover, toField, rest);
    }

    /**
     * The one arrangement both seats build: the played cards, and the leftovers in their pile.
     *
     * <p>A shuffled bottom is randomised here, as the answer is built, for the same reason
     * {@link #splitDecision} does it: the answer travels as indices, so one agreed order goes on
     * the wire. Randomising at apply time would have the two clients disagree about the deck.
     */
    private static DeckLookDecision arrangeRest(List<Integer> leftover, List<Integer> toField,
            RevealRest rest) {
        return switch (rest) {
            case HAND       -> new DeckLookDecision(leftover, List.of(), List.of(), List.of(), toField);
            case BREAK_ZONE -> new DeckLookDecision(List.of(), leftover, List.of(), List.of(), toField);
            case BOTTOM     -> new DeckLookDecision(List.of(), List.of(), List.of(), leftover, toField);
            case SHUFFLED_BOTTOM -> {
                List<Integer> shuffled = new ArrayList<>(leftover);
                java.util.Collections.shuffle(shuffled);
                yield new DeckLookDecision(List.of(), List.of(), List.of(), shuffled, toField);
            }
        };
    }

    /**
     * @param rest where the revealed cards that were not played go. Bottom-of-deck order is the
     *             player's to set, so the swap controls only matter for {@link RevealRest#BOTTOM};
     *             cards going to hand or the Break Zone have no order to choose.
     */
    /**
     * Whether a revealed card the player has not taken is still on offer, given what they have
     * taken already: it has to match the filter, leave room under {@code maxPlay}, and fit in
     * whatever is left of {@code costBudget} ({@code -1} for no budget).
     *
     * <p>One rule, read twice. The dialog enables each card's toggle by it, and a mandatory reveal
     * keeps Confirm shut while any card still answers yes — so the two cannot disagree and strand
     * a player who is required to take something with nothing left to click. Static and separate
     * only because the dialog it lives in is modal and cannot be exercised by a test.
     */
    static boolean revealTakeStillOffered(CardData c, int taken, int spent, int maxPlay,
            int costBudget, Predicate<CardData> eligible) {
        return eligible.test(c)
                && taken < maxPlay
                && (costBudget < 0 || spent + c.cost() <= costBudget);
    }

    /**
     * As above, for an effect that also prints quotas — Mid Previa 26-115H's "up to 1 Forward, up
     * to 1 Backup and up to 1 Monster", Jayden Rundall 30-104H's two FFBE cost bands.
     *
     * <p>Needs the cards taken rather than how many, because a quota is spent by what the picks
     * are and not by their number: filling the Forward slot must leave the Backup one open, which a
     * running total cannot express. {@code haulRule} of {@code null} is an effect printing no
     * quotas, where this is the rule above and nothing more.
     */
    static boolean revealTakeStillOffered(CardData c, List<CardData> taken, int maxPlay,
            int costBudget, Predicate<CardData> eligible, BiPredicate<List<CardData>, CardData> haulRule) {
        int spent = taken.stream().mapToInt(CardData::cost).sum();
        return revealTakeStillOffered(c, taken.size(), spent, maxPlay, costBudget, eligible)
                && (haulRule == null || haulRule.test(taken, c));
    }

    /**
     * Whether the quota {@code c} would be taken against still has room. Card types are mutually
     * exclusive, so each card answers to exactly one quota and the quotas never compete — which is
     * what lets this be a per-card test where {@link #quotasAdmit}, over Elements, cannot be.
     */
    static boolean typeQuotaHasRoom(CardData c, List<CardData> taken, List<String> typeQuotas) {
        if (typeQuotas == null) return true;
        String type = revealTypeOf(c, typeQuotas);
        if (type == null) return false;
        int used = 0;
        for (CardData sel : taken) if (type.equalsIgnoreCase(revealTypeOf(sel, typeQuotas))) used++;
        return used < quotaFor(typeQuotas, type);
    }

    private DeckLookDecision askRevealPlayOntoField(List<CardData> cards,
            int maxPlay, int costBudget, String typeLabel, Predicate<CardData> eligible,
            RevealRest rest, RevealTake take, boolean mustPlay,
            BiPredicate<List<CardData>, CardData> haulRule) {
        int n = cards.size();
        JDialog dlg = new JDialog(frame, take.title(maxPlay, typeLabel, rest), true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        List<CardData> order     = new ArrayList<>(cards);
        Map<CardData, ImageIcon> imgCache = new LinkedHashMap<>();
        JLabel[] cardLabels      = new JLabel[n];
        List<CardData> fieldSel  = new ArrayList<>();
        int[] selectedForSwap    = { -1 };
        boolean[] updating       = { false };

        JButton confirmBtn = new JButton("Confirm");
        confirmBtn.setFont(FontLoader.loadPixelFont(11));

        Runnable updateLabels = () -> {
            for (int j = 0; j < n; j++) {
                ImageIcon ic = imgCache.get(order.get(j));
                if (ic != null) { cardLabels[j].setIcon(ic); cardLabels[j].setText(null); }
            }
        };

        JToggleButton[] fieldBtns = new JToggleButton[n];

        Runnable refreshFieldButtons = () -> {
            for (int j = 0; j < n; j++) {
                CardData c = order.get(j);
                boolean inField = holdsIdentity(fieldSel, c);
                // An already-picked card stays enabled whatever the room left, or a full
                // selection could never be undone.
                fieldBtns[j].setEnabled(inField
                        ? eligible.test(c)
                        : revealTakeStillOffered(c, fieldSel, maxPlay, costBudget, eligible, haulRule));
            }
            // "Play 1 Forward …" is an instruction, not an offer, so Confirm stays shut while the
            // player could still add a card they are obliged to play. Read off the buttons rather
            // than off a count: whatever closes the last one — the maxPlay cap, a cost budget, or
            // simply nothing else eligible being revealed — is exactly the point at which the
            // player has done as much as they are able, which is all a mandatory play asks. That
            // also makes the gate impossible to soft-lock.
            if (mustPlay) {
                boolean canAddMore = false;
                for (int j = 0; j < n; j++)
                    if (!holdsIdentity(fieldSel, order.get(j)) && fieldBtns[j].isEnabled()) canAddMore = true;
                confirmBtn.setEnabled(!canAddMore);
                // The verb comes from the take, not from the word "play": this dialog also serves
                // "Remove 1 … from the game", where telling the player to play something would
                // name an action the card never mentions.
                confirmBtn.setToolTipText(canAddMore
                        ? "You must " + take.takeVerb() + " " + typeLabel + " revealed by this effect."
                        : null);
            }
        };

        Runnable refreshBorders = () -> {
            for (int j = 0; j < n; j++) {
                CardData c = order.get(j);
                if (holdsIdentity(fieldSel, c))
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(new Color(0, 200, 80), 3));
                else if (j == selectedForSwap[0])
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(Color.YELLOW, 3));
                else
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(new Color(160, 110, 220), 1));
            }
        };

        List<JPanel> cells = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            final int idx = i;
            JLabel lbl = makeCardLabel(null);
            lbl.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { showZoom(order.get(idx).imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
                @Override public void mousePressed(MouseEvent e) {
                    CardData c = order.get(idx);
                    if (holdsIdentity(fieldSel, c)) return;
                    // Nothing to arrange when the leftovers are shuffled — offering the swap would
                    // invite the player to set an order that arrangeRest then throws away.
                    if (rest == RevealRest.SHUFFLED_BOTTOM) return;
                    if (selectedForSwap[0] == -1) {
                        selectedForSwap[0] = idx;
                    } else if (selectedForSwap[0] == idx) {
                        selectedForSwap[0] = -1;
                    } else {
                        int other = selectedForSwap[0];
                        if (holdsIdentity(fieldSel, order.get(other))) { selectedForSwap[0] = idx; refreshBorders.run(); return; }
                        CardData tmp = order.get(idx); order.set(idx, order.get(other)); order.set(other, tmp);
                        updateLabels.run();
                        updating[0] = true;
                        for (int j = 0; j < n; j++) fieldBtns[j].setSelected(holdsIdentity(fieldSel, order.get(j)));
                        updating[0] = false;
                        refreshFieldButtons.run();
                        selectedForSwap[0] = -1;
                    }
                    refreshBorders.run();
                }
            });
            cardLabels[i] = lbl;

            JToggleButton fieldBtn = new JToggleButton(txt(take.buttonLabel()));
            fieldBtn.setFont(FontLoader.loadPixelFont(9));
            fieldBtns[i] = fieldBtn;
            fieldBtn.addItemListener(ie -> {
                if (updating[0]) return;
                CardData c = order.get(idx);
                if (ie.getStateChange() == java.awt.event.ItemEvent.SELECTED) {
                    if (!holdsIdentity(fieldSel, c)) fieldSel.add(c);
                } else {
                    dropIdentity(fieldSel, c);
                }
                selectedForSwap[0] = -1;
                refreshFieldButtons.run();
                refreshBorders.run();
            });

            JPanel wrapper = new JPanel(new BorderLayout(0, 2));
            wrapper.setOpaque(false);
            wrapper.add(lbl,      BorderLayout.CENTER);
            wrapper.add(fieldBtn, BorderLayout.SOUTH);
            cells.add(wrapper);
        }

        refreshFieldButtons.run();

        for (CardData c : cards) {
            new SwingWorker<ImageIcon, Void>() {
                @Override protected ImageIcon doInBackground() throws Exception {
                    Image img = ImageCache.load(c.imageUrl());
                    return img == null ? null
                            : CardAnimation.cardIcon(img, CARD_W, CARD_H);
                }
                @Override protected void done() {
                    try { ImageIcon ic = get(); if (ic != null) { imgCache.put(c, ic); updateLabels.run(); } }
                    catch (InterruptedException | ExecutionException ignored) {}
                }
            }.execute();
        }

        JLabel instructions = new JLabel(
                txt("Click '" + take.buttonLabel() + "' on " + (costBudget >= 0
                                ? "any number of " + typeLabel + "(s) totalling cost "
                                        + costBudget + " or less"
                                : "up to " + maxPlay + " " + typeLabel + "(s)")
                        + " to " + take.takeVerb() + ". "
                        + switch (rest) {
                            case HAND       -> "The rest go to your hand.";
                            case BREAK_ZONE -> "The rest go to your Break Zone.";
                            case BOTTOM     -> "Swap the rest to set bottom-of-deck order (left = first).";
                            case SHUFFLED_BOTTOM -> "The rest are shuffled and go under your deck.";
                        }),
                SwingConstants.CENTER);
        instructions.setFont(FontLoader.loadPixelFont(9));
        confirmBtn.addActionListener(ae -> { hideZoom(); dlg.dispose(); });

        JPanel south = new JPanel(new BorderLayout(0, 2));
        south.add(instructions, BorderLayout.NORTH);
        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        btnRow.add(confirmBtn);
        south.add(btnRow, BorderLayout.SOUTH);

        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(CardGridPane.of(cells), BorderLayout.CENTER);
        dlg.getContentPane().add(south, BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        dlg.setVisible(true);

        // The cards not played reach the bottom in the order the player arranged them, so the
        // leftovers are read off `order`; the other destinations have no order to set.
        List<CardData> leftover = new ArrayList<>();
        for (CardData c : order) if (!holdsIdentity(fieldSel, c)) leftover.add(c);
        return arrangeRest(peekIndices(cards, leftover), peekIndices(cards, fieldSel), rest);
    }

    /**
     * "Reveal N cards. Add cards the {@code hand} branch accepts to your hand, OR play cards the
     * {@code field} branch accepts onto the field. Only one branch fires; the rest go where
     * {@code rest} says." — Serah 17-031L, Garuda (XVI) 29-046L and Yuri 16-061R.
     *
     * <p>Each revealed card shows two toggle buttons. Selecting any button disables every
     * other button across all cards — only one card can be sent to one destination, which is what
     * all three printings ask for.
     */
    void revealAddToHandOrPlayOntoField(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, RevealBranch hand, RevealBranch field, RevealRest rest,
            Consumer<CardData> playOntoField) {
        revealAddToHandOrPlayOntoField(cards, deck, isP1, hand, field, rest, false, playOntoField);
    }

    /**
     * As above; with {@code both} the two branches are not alternatives but separate allowances,
     * each taken on its own card — "Play up to 1 … onto the field, add up to 1 … to your hand"
     * (26-002R Ayame).
     */
    void revealAddToHandOrPlayOntoField(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, RevealBranch hand, RevealBranch field, RevealRest rest, boolean both,
            Consumer<CardData> playOntoField) {
        // The field branch plays one card at most, so only whether it may enter on its own is asked.
        Predicate<CardData> fieldOk = c -> field.accepts(c) && cb.mayEnterField().admits(c, List.of(), isP1);
        resolveReveal(cards, deck, isP1,
                () -> askRevealAddToHandOrPlayOntoField(cards, hand, field, fieldOk, rest, both),
                () -> cpuRevealAddToHandOrPlayOntoField(cards, hand, fieldOk, rest, both),
                playOntoField);
    }

    /**
     * The AI's answer: it would rather have the card in play than in hand, so it looks for a
     * playable one first and only falls back to the hand branch when there is none.
     */
    static DeckLookDecision cpuRevealAddToHandOrPlayOntoField(List<CardData> cards,
            RevealBranch hand, RevealBranch field, RevealRest rest) {
        return cpuRevealAddToHandOrPlayOntoField(cards, hand, field, rest, false);
    }

    /** As above; with {@code both} it takes the dearest playable card and then the dearest other one for hand. */
    static DeckLookDecision cpuRevealAddToHandOrPlayOntoField(List<CardData> cards,
            RevealBranch hand, RevealBranch field, RevealRest rest, boolean both) {
        return cpuRevealAddToHandOrPlayOntoField(cards, hand, field::accepts, rest, both);
    }

    /** As above, with the field branch read as {@code fieldOk}: what it accepts and may enter. */
    private static DeckLookDecision cpuRevealAddToHandOrPlayOntoField(List<CardData> cards,
            RevealBranch hand, Predicate<CardData> fieldOk, RevealRest rest, boolean both) {
        if (both) {
            int toField = dearestMatching(cards, fieldOk);
            int toHand  = dearestMatching(cards, c -> hand.accepts(c)
                    && (toField < 0 || c != cards.get(toField)));
            List<Integer> leftover = new ArrayList<>();
            for (int i = 0; i < cards.size(); i++) if (i != toField && i != toHand) leftover.add(i);
            return arrangeRestAfterBothPicks(leftover, toHand < 0 ? List.of() : List.of(toHand),
                    toField < 0 ? List.of() : List.of(toField), rest);
        }
        int pick = dearestMatching(cards, fieldOk);
        boolean ontoField = pick >= 0;
        if (!ontoField) pick = dearestMatching(cards, hand::accepts);

        final int taken = pick;
        List<Integer> chosen = taken < 0 ? List.of() : List.of(taken);
        List<Integer> leftover = new ArrayList<>();
        for (int i = 0; i < cards.size(); i++) if (i != taken) leftover.add(i);
        return ontoField ? arrangeRest(leftover, chosen, rest)
                         : arrangeRestAfterHandPick(leftover, chosen, rest);
    }

    /**
     * The arrangement when the hand branch was taken: the pick joins the hand and the leftovers go
     * to the pile {@code rest} names.
     *
     * <p>{@link #arrangeRest} cannot answer for this one. There the hand slot is free to hold the
     * leftovers — that is what its {@link RevealRest#HAND} case uses it for — and here the pick is
     * already in it.
     */
    private static DeckLookDecision arrangeRestAfterHandPick(List<Integer> leftover,
            List<Integer> toHand, RevealRest rest) {
        return switch (rest) {
            case BREAK_ZONE -> new DeckLookDecision(toHand, leftover, List.of(), List.of());
            case SHUFFLED_BOTTOM -> {
                List<Integer> shuffled = new ArrayList<>(leftover);
                java.util.Collections.shuffle(shuffled);
                yield new DeckLookDecision(toHand, List.of(), List.of(), shuffled);
            }
            // No printing in this family sends its leftovers to the hand the pick just went to,
            // and the deck is where both remaining spellings put them.
            case BOTTOM, HAND -> new DeckLookDecision(toHand, List.of(), List.of(), leftover);
        };
    }

    /** {@link #arrangeRestAfterHandPick} with a card played onto the field as well. */
    private static DeckLookDecision arrangeRestAfterBothPicks(List<Integer> leftover,
            List<Integer> toHand, List<Integer> toField, RevealRest rest) {
        return switch (rest) {
            case BREAK_ZONE -> new DeckLookDecision(toHand, leftover, List.of(), List.of(), toField);
            case SHUFFLED_BOTTOM -> {
                List<Integer> shuffled = new ArrayList<>(leftover);
                java.util.Collections.shuffle(shuffled);
                yield new DeckLookDecision(toHand, List.of(), List.of(), shuffled, toField);
            }
            case BOTTOM, HAND -> new DeckLookDecision(toHand, List.of(), List.of(), leftover, toField);
        };
    }

    /** Index of the most expensive card {@code eligible} accepts, ties going to the topmost, or -1. */
    private static int dearestMatching(List<CardData> cards, Predicate<CardData> eligible) {
        int best = -1;
        for (int i = 0; i < cards.size(); i++) {
            CardData c = cards.get(i);
            if (eligible.test(c) && (best < 0 || c.cost() > cards.get(best).cost())) best = i;
        }
        return best;
    }

    private DeckLookDecision askRevealAddToHandOrPlayOntoField(List<CardData> cards,
            RevealBranch hand, RevealBranch field, Predicate<CardData> fieldOk, RevealRest rest,
            boolean both) {
        int n = cards.size();
        String title = "Reveal — Add " + hand.describe() + " to Hand  " + (both ? "AND" : "OR")
                + "  Play " + field.describe() + " onto Field";
        JDialog dlg = new JDialog(frame, title, true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        List<CardData> order            = new ArrayList<>(cards);
        Map<CardData, ImageIcon> imgCache = new LinkedHashMap<>();
        JLabel[]  cardLabels            = new JLabel[n];
        // One pick per destination. Without `both` at most one of the two is ever set.
        CardData[] handPick             = { null };
        CardData[] fieldPick            = { null };
        int[]      selectedForSwap      = { -1 };
        boolean[]  updating             = { false };

        JButton confirmBtn = new JButton("Confirm");
        confirmBtn.setFont(FontLoader.loadPixelFont(11));

        Runnable updateLabels = () -> {
            for (int j = 0; j < n; j++) {
                ImageIcon ic = imgCache.get(order.get(j));
                if (ic != null) { cardLabels[j].setIcon(ic); cardLabels[j].setText(null); }
            }
        };

        JToggleButton[] handBtns  = new JToggleButton[n];
        JToggleButton[] fieldBtns = new JToggleButton[n];

        Runnable refreshButtons = () -> {
            for (int j = 0; j < n; j++) {
                CardData c = order.get(j);
                handBtns[j].setEnabled(hand.accepts(c) && (c == handPick[0]
                        || (handPick[0] == null && c != fieldPick[0] && (both || fieldPick[0] == null))));
                fieldBtns[j].setEnabled(fieldOk.test(c) && (c == fieldPick[0]
                        || (fieldPick[0] == null && c != handPick[0] && (both || handPick[0] == null))));
            }
        };

        Runnable refreshBorders = () -> {
            for (int j = 0; j < n; j++) {
                CardData c = order.get(j);
                if (c == handPick[0] || c == fieldPick[0])
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(new Color(0, 200, 80), 3));
                else if (j == selectedForSwap[0])
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(Color.YELLOW, 3));
                else
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(new Color(160, 110, 220), 1));
            }
        };

        JPanel cardsPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 8));
        for (int i = 0; i < n; i++) {
            final int idx = i;
            JLabel lbl = makeCardLabel(null);
            lbl.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { showZoom(order.get(idx).imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
                @Override public void mousePressed(MouseEvent e) {
                    CardData c = order.get(idx);
                    if (c == handPick[0] || c == fieldPick[0]) return;     // a picked card is locked
                    if (selectedForSwap[0] == -1) {
                        selectedForSwap[0] = idx;
                    } else if (selectedForSwap[0] == idx) {
                        selectedForSwap[0] = -1;
                    } else {
                        int other = selectedForSwap[0];
                        CardData o = order.get(other);
                        if (o == handPick[0] || o == fieldPick[0]) { selectedForSwap[0] = idx; refreshBorders.run(); return; }
                        CardData tmp = order.get(idx); order.set(idx, order.get(other)); order.set(other, tmp);
                        updateLabels.run();
                        updating[0] = true;
                        for (int j = 0; j < n; j++) {
                            handBtns[j].setSelected(order.get(j) == handPick[0]);
                            fieldBtns[j].setSelected(order.get(j) == fieldPick[0]);
                        }
                        updating[0] = false;
                        refreshButtons.run();
                        selectedForSwap[0] = -1;
                    }
                    refreshBorders.run();
                }
            });
            cardLabels[i] = lbl;

            JToggleButton handBtn  = new JToggleButton(txt("→ Hand"));
            JToggleButton fieldBtn = new JToggleButton(txt("→ Field"));
            handBtn.setFont(FontLoader.loadPixelFont(9));
            fieldBtn.setFont(FontLoader.loadPixelFont(9));
            handBtns[i]  = handBtn;
            fieldBtns[i] = fieldBtn;

            handBtn.addItemListener(ie -> {
                if (updating[0]) return;
                CardData c = order.get(idx);
                if (ie.getStateChange() == java.awt.event.ItemEvent.SELECTED) {
                    handPick[0] = c;
                    if (fieldPick[0] == c) fieldPick[0] = null;
                    updating[0] = true; fieldBtns[idx].setSelected(false); updating[0] = false;
                } else {
                    if (c == handPick[0]) handPick[0] = null;
                }
                selectedForSwap[0] = -1;
                refreshButtons.run(); refreshBorders.run();
            });

            fieldBtn.addItemListener(ie -> {
                if (updating[0]) return;
                CardData c = order.get(idx);
                if (ie.getStateChange() == java.awt.event.ItemEvent.SELECTED) {
                    fieldPick[0] = c;
                    if (handPick[0] == c) handPick[0] = null;
                    updating[0] = true; handBtns[idx].setSelected(false); updating[0] = false;
                } else {
                    if (c == fieldPick[0]) fieldPick[0] = null;
                }
                selectedForSwap[0] = -1;
                refreshButtons.run(); refreshBorders.run();
            });

            JPanel btnRow = new JPanel(new java.awt.GridLayout(1, 2, 2, 0));
            btnRow.setOpaque(false);
            btnRow.add(handBtn);
            btnRow.add(fieldBtn);

            JPanel wrapper = new JPanel(new BorderLayout(0, 2));
            wrapper.setOpaque(false);
            wrapper.add(lbl,    BorderLayout.CENTER);
            wrapper.add(btnRow, BorderLayout.SOUTH);
            cardsPanel.add(wrapper);
        }

        refreshButtons.run();

        for (CardData c : cards) {
            new SwingWorker<ImageIcon, Void>() {
                @Override protected ImageIcon doInBackground() throws Exception {
                    Image img = ImageCache.load(c.imageUrl());
                    return img == null ? null
                            : CardAnimation.cardIcon(img, CARD_W, CARD_H);
                }
                @Override protected void done() {
                    try { ImageIcon ic = get(); if (ic != null) { imgCache.put(c, ic); updateLabels.run(); } }
                    catch (InterruptedException | ExecutionException ignored) {}
                }
            }.execute();
        }

        JLabel instructions = new JLabel(
                txt((both ? "Select up to 1 card for each: '→ Hand' (" : "Select 1 card: '→ Hand' (")
                + hand.describe() + ")" + (both ? " and" : " or") + " '→ Field' ("
                + field.describe() + "). " + switch (rest) {
                    case BOTTOM -> "Swap others to set bottom-of-deck order (left = first).";
                    case SHUFFLED_BOTTOM -> "The rest are shuffled and go under your deck.";
                    case BREAK_ZONE -> "The rest go to your Break Zone.";
                    case HAND -> "The rest go to your hand.";
                }),
                SwingConstants.CENTER);
        instructions.setFont(FontLoader.loadPixelFont(9));
        confirmBtn.addActionListener(ae -> { hideZoom(); dlg.dispose(); });

        JPanel south = new JPanel(new BorderLayout(0, 2));
        south.add(instructions, BorderLayout.NORTH);
        JPanel btnRowPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        btnRowPanel.add(confirmBtn);
        south.add(btnRowPanel, BorderLayout.SOUTH);

        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(cardsPanel, BorderLayout.CENTER);
        dlg.getContentPane().add(south,      BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        dlg.setVisible(true);

        // Read off `order`, not `cards`: with the leftovers bound for the bottom of the deck the
        // arrangement the player made is the order they land in.
        List<CardData> untaken = new ArrayList<>();
        for (CardData c : order) if (c != handPick[0] && c != fieldPick[0]) untaken.add(c);
        List<Integer> leftover = peekIndices(cards, untaken);
        List<Integer> toHand  = handPick[0]  == null ? List.of() : List.of(peekIndexOf(cards, handPick[0]));
        List<Integer> toField = fieldPick[0] == null ? List.of() : List.of(peekIndexOf(cards, fieldPick[0]));
        if (both) return arrangeRestAfterBothPicks(leftover, toHand, toField, rest);
        if (!toField.isEmpty()) return arrangeRest(leftover, toField, rest);
        if (!toHand.isEmpty())  return arrangeRestAfterHandPick(leftover, toHand, rest);
        return arrangeRest(leftover, List.of(), rest);
    }

    void revealPlayNamedOntoFieldRestBottom(List<CardData> cards, Deque<CardData> deck,
            boolean isP1, String cardName, int maxCost, Consumer<CardData> playOntoField) {
        Predicate<CardData> eligible = c -> c.name().equalsIgnoreCase(cardName)
                && (maxCost < 0 || c.cost() <= maxCost)
                && cb.mayEnterField().admits(c, List.of(), isP1);
        resolveReveal(cards, deck, isP1,
                () -> askRevealPlayNamedOntoField(cards, cardName, maxCost, eligible),
                () -> cpuRevealPlayNamedOntoField(cards, eligible),
                playOntoField);
    }

    /**
     * The AI's answer: the topmost card of the named kind, not the dearest. Copies of one card name
     * differ only by printing, so there is nothing to weigh — unlike every other reveal here.
     */
    static DeckLookDecision cpuRevealPlayNamedOntoField(List<CardData> cards,
            Predicate<CardData> eligible) {
        int pick = -1;
        for (int i = 0; i < cards.size() && pick < 0; i++)
            if (eligible.test(cards.get(i))) pick = i;

        List<Integer> bottom = new ArrayList<>();
        for (int i = 0; i < cards.size(); i++) if (i != pick) bottom.add(i);
        return new DeckLookDecision(List.of(), List.of(), List.of(), bottom,
                pick < 0 ? List.of() : List.of(pick));
    }

    private DeckLookDecision askRevealPlayNamedOntoField(List<CardData> cards,
            String cardName, int maxCost, Predicate<CardData> eligible) {
        String costSuffix = maxCost >= 0 ? " of cost " + maxCost + " or less" : "";
        int n = cards.size();
        JDialog dlg = new JDialog(frame, "Reveal — Play " + cardName + costSuffix + " onto Field, Rest to Bottom", true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        List<CardData> order    = new ArrayList<>(cards);
        Map<CardData, ImageIcon> imgCache = new LinkedHashMap<>();
        JLabel[] cardLabels     = new JLabel[n];
        CardData[] chosenToPlay = { null };
        int[] selectedForSwap   = { -1 };
        boolean[] updating      = { false };

        JButton confirmBtn = new JButton("Confirm");
        confirmBtn.setFont(FontLoader.loadPixelFont(11));

        Runnable updateLabels = () -> {
            for (int j = 0; j < n; j++) {
                ImageIcon ic = imgCache.get(order.get(j));
                if (ic != null) { cardLabels[j].setIcon(ic); cardLabels[j].setText(null); }
            }
        };

        JToggleButton[] fieldBtns = new JToggleButton[n];

        Runnable refreshFieldButtons = () -> {
            for (int j = 0; j < n; j++) {
                CardData c     = order.get(j);
                boolean chosen = chosenToPlay[0] == c;
                fieldBtns[j].setEnabled(eligible.test(c) && (chosen || chosenToPlay[0] == null));
            }
            // Every card reaching this dialog prints "Play 1 Card Name X …" with no "up to"
            // (15-109R Ultros, 13-097C Viking), so the pick is owed whenever the reveal turned a
            // copy up. Same gate as the shared dialog, read off the buttons for the same reason.
            boolean canAddMore = false;
            for (int j = 0; j < n; j++)
                if (chosenToPlay[0] != order.get(j) && fieldBtns[j].isEnabled()) canAddMore = true;
            confirmBtn.setEnabled(!canAddMore);
            confirmBtn.setToolTipText(canAddMore
                    ? "You must play " + cardName + " revealed by this effect." : null);
        };

        Runnable refreshBorders = () -> {
            for (int j = 0; j < n; j++) {
                CardData c = order.get(j);
                if (chosenToPlay[0] == c)
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(new Color(0, 200, 80), 3));
                else if (j == selectedForSwap[0])
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(Color.YELLOW, 3));
                else
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(new Color(160, 110, 220), 1));
            }
        };

        JPanel cardsPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 8));
        for (int i = 0; i < n; i++) {
            final int idx = i;
            JLabel lbl = makeCardLabel(null);
            lbl.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { showZoom(order.get(idx).imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
                @Override public void mousePressed(MouseEvent e) {
                    CardData c = order.get(idx);
                    if (chosenToPlay[0] == c) return;
                    if (selectedForSwap[0] == -1) {
                        selectedForSwap[0] = idx;
                    } else if (selectedForSwap[0] == idx) {
                        selectedForSwap[0] = -1;
                    } else {
                        int other = selectedForSwap[0];
                        if (chosenToPlay[0] == order.get(other)) { selectedForSwap[0] = idx; refreshBorders.run(); return; }
                        CardData tmp = order.get(idx); order.set(idx, order.get(other)); order.set(other, tmp);
                        updateLabels.run();
                        updating[0] = true;
                        for (int j = 0; j < n; j++) fieldBtns[j].setSelected(chosenToPlay[0] == order.get(j));
                        updating[0] = false;
                        refreshFieldButtons.run();
                        selectedForSwap[0] = -1;
                    }
                    refreshBorders.run();
                }
            });
            cardLabels[i] = lbl;

            JToggleButton fieldBtn = new JToggleButton(txt("→ Field"));
            fieldBtn.setFont(FontLoader.loadPixelFont(9));
            fieldBtns[i] = fieldBtn;
            fieldBtn.addItemListener(ie -> {
                if (updating[0]) return;
                CardData c = order.get(idx);
                if (ie.getStateChange() == java.awt.event.ItemEvent.SELECTED) {
                    chosenToPlay[0] = c;
                } else {
                    if (chosenToPlay[0] == c) chosenToPlay[0] = null;
                }
                selectedForSwap[0] = -1;
                refreshFieldButtons.run();
                refreshBorders.run();
            });

            JPanel wrapper = new JPanel(new BorderLayout(0, 2));
            wrapper.setOpaque(false);
            wrapper.add(lbl,      BorderLayout.CENTER);
            wrapper.add(fieldBtn, BorderLayout.SOUTH);
            cardsPanel.add(wrapper);
        }

        refreshFieldButtons.run();

        for (CardData c : cards) {
            new SwingWorker<ImageIcon, Void>() {
                @Override protected ImageIcon doInBackground() throws Exception {
                    Image img = ImageCache.load(c.imageUrl());
                    return img == null ? null
                            : CardAnimation.cardIcon(img, CARD_W, CARD_H);
                }
                @Override protected void done() {
                    try { ImageIcon ic = get(); if (ic != null) { imgCache.put(c, ic); updateLabels.run(); } }
                    catch (InterruptedException | ExecutionException ignored) {}
                }
            }.execute();
        }

        JLabel instructions = new JLabel(
                txt("Click '→ Field' on 1 Card Name " + cardName + costSuffix
                        + " to play. Swap the rest to order (left = first at bottom)."),
                SwingConstants.CENTER);
        instructions.setFont(FontLoader.loadPixelFont(9));
        confirmBtn.addActionListener(ae -> { hideZoom(); dlg.dispose(); });

        JPanel south = new JPanel(new BorderLayout(0, 2));
        south.add(instructions, BorderLayout.NORTH);
        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        btnRow.add(confirmBtn);
        south.add(btnRow, BorderLayout.SOUTH);

        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(cardsPanel, BorderLayout.CENTER);
        dlg.getContentPane().add(south,      BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        dlg.setVisible(true);

        CardData played = chosenToPlay[0];
        List<CardData> rest = new ArrayList<>();
        for (CardData c : order) if (c != played) rest.add(c);
        return new DeckLookDecision(List.of(), List.of(), List.of(), peekIndices(cards, rest),
                played == null ? List.of() : List.of(peekIndexOf(cards, played)));
    }

    /**
     * "Look at N cards. Put 1 on top of your deck and the other(s) to the bottom."
     *
     * <p>Player picks exactly one card to remain on top.  All other peeked cards go to the
     * bottom of the deck in the order they were peeked.  For the canonical N=2 form there is
     * one binary choice; for N=1 the only card stays on top with no UI prompt.
     */
    private DeckLookDecision showPickOneTopRestBottom(List<CardData> cards) {
        int n = cards.size();

        // Trivial case: only one card peeked — it just stays on top, nothing to decide.
        if (n == 1) return DeckLookDecision.keepOnTop(1);

        JDialog dlg = new JDialog(frame, "Look — Pick 1 for Top of Deck", true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JButton confirmBtn = new JButton("Confirm");
        confirmBtn.setFont(FontLoader.loadPixelFont(11));
        confirmBtn.setEnabled(false);

        int[] topIdx = { -1 };
        JToggleButton[] topBtns = new JToggleButton[n];
        JLabel[] cardLabels = new JLabel[n];

        JPanel cardsPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 8));
        for (int i = 0; i < n; i++) {
            final int idx = i;
            JLabel lbl = makeCardLabel(cards.get(i).imageUrl());
            lbl.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { showZoom(cards.get(idx).imageUrl()); }
                @Override public void mouseExited(MouseEvent e)  { hideZoom(); }
            });
            cardLabels[i] = lbl;

            JToggleButton btn = new JToggleButton(txt("→ Top"));
            btn.setFont(FontLoader.loadPixelFont(9));
            topBtns[i] = btn;
            btn.addItemListener(ie -> {
                if (ie.getStateChange() == java.awt.event.ItemEvent.SELECTED) {
                    for (int j = 0; j < n; j++) if (j != idx && topBtns[j].isSelected()) topBtns[j].setSelected(false);
                    topIdx[0] = idx;
                    confirmBtn.setEnabled(true);
                } else if (topIdx[0] == idx) {
                    topIdx[0] = -1;
                    confirmBtn.setEnabled(false);
                }
                for (int j = 0; j < n; j++) {
                    cardLabels[j].setBorder(BorderFactory.createLineBorder(
                            j == topIdx[0] ? new Color(0, 200, 80) : new Color(160, 110, 220),
                            j == topIdx[0] ? 3 : 1));
                }
            });

            JPanel wrapper = new JPanel(new BorderLayout(0, 2));
            wrapper.setOpaque(false);
            wrapper.add(lbl, BorderLayout.CENTER);
            wrapper.add(btn, BorderLayout.SOUTH);
            cardsPanel.add(wrapper);
        }

        JLabel instructions = new JLabel(
                "Pick exactly 1 card to put on top of your deck. The rest go to the bottom.",
                SwingConstants.CENTER);
        instructions.setFont(FontLoader.loadPixelFont(9));

        confirmBtn.addActionListener(ae -> { hideZoom(); dlg.dispose(); });

        JPanel south = new JPanel(new BorderLayout(0, 2));
        south.add(instructions, BorderLayout.NORTH);
        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        btnRow.add(confirmBtn);
        south.add(btnRow, BorderLayout.SOUTH);

        dlg.getContentPane().setLayout(new BorderLayout(0, 4));
        dlg.getContentPane().add(cardsPanel, BorderLayout.CENTER);
        dlg.getContentPane().add(south,      BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);
        dlg.setVisible(true);

        int chosen = topIdx[0] >= 0 ? topIdx[0] : 0;
        List<Integer> bottom = new ArrayList<>();
        for (int i = 0; i < n; i++) if (i != chosen) bottom.add(i);
        return new DeckLookDecision(List.of(), List.of(), List.of(chosen), bottom);
    }

    // ── Shared helpers ──────────────────────────────────────────────────────────

    /** Creates a standard card-image label with placeholder styling. Pass {@code null} url to skip async load. */
    private JLabel makeCardLabel(String imageUrl) {
        JLabel lbl = new JLabel("...", SwingConstants.CENTER);
        lbl.setPreferredSize(new Dimension(CARD_W, CARD_H));
        lbl.setMinimumSize(new Dimension(CARD_W, CARD_H));
        lbl.setOpaque(true);
        lbl.setBackground(Color.DARK_GRAY);
        lbl.setBorder(BorderFactory.createLineBorder(new Color(160, 110, 220), 1));
        if (imageUrl != null) {
            new SwingWorker<ImageIcon, Void>() {
                @Override protected ImageIcon doInBackground() throws Exception {
                    Image img = ImageCache.load(imageUrl);
                    return img == null ? null
                            : CardAnimation.cardIcon(img, CARD_W, CARD_H);
                }
                @Override protected void done() {
                    try { ImageIcon ic = get(); if (ic != null) { lbl.setIcon(ic); lbl.setText(null); } }
                    catch (InterruptedException | ExecutionException ignored) {}
                }
            }.execute();
        }
        return lbl;
    }

    private static boolean meetsRevealTypeFilter(CardData c, String type) {
        return switch (type.toLowerCase()) {
            case "monster"   -> c.isMonster();
            case "forward"   -> c.isForward();
            case "backup"    -> c.isBackup();
            case "character" -> c.isForward() || c.isBackup() || c.isMonster();
            case "summon"    -> c.isSummon();
            default          -> false;
        };
    }
}
