package shufflingway.dialog;

import shufflingway.*;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Image;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

import shufflingway.graphics.CardAnimation;
import static shufflingway.graphics.CardAnimation.CARD_H;
import static shufflingway.graphics.CardAnimation.CARD_W;
import static shufflingway.CpPaymentUtils.contributingElement;
import static shufflingway.CpPaymentUtils.matchesAnyElement;
import static shufflingway.CpPaymentUtils.requiredCpByElement;
import static shufflingway.CpPaymentUtils.elementsPaid;
import static shufflingway.CpPaymentUtils.requiredCpMet;

/** CP payment dialog for a standard (non-LB, non-alt-cost) card play. */
public class StandardPaymentDialog {

    // The names and property below are used by AbilityPaymentDialog, WarpPaymentDialog, LbDialog, LbPaymentDialog and Priming too.

    /** Names the button that pays, for {@link #part}. */
    public static final String CONFIRM = "confirm";
    /** Client property of a card offered as payment: {@code true} while it is chosen. */
    public static final String CHOSEN  = "payment.chosen";

    /** The component name of the Backup in {@code slot}, offered for CP. */
    public static String backupPart(int slot)     { return "backup " + slot; }
    /** The component name of the hand card at {@code handIdx}, offered to be discarded. */
    public static String discardPart(int handIdx) { return "discard " + handIdx; }

    /** The component called {@code name} under {@code root}, or {@code null}: how the tutorial finds what to point at. */
    public static JComponent part(Container root, String name) {
        for (Component c : root.getComponents()) {
            if (name.equals(c.getName()) && c instanceof JComponent j) return j;
            JComponent within = c instanceof Container k ? part(k, name) : null;
            if (within != null) return within;
        }
        return null;
    }

    private final JFrame        owner;
    private final CardData      card;
    private final int           handIdx;
    private final int           cost;
    private final List<CardData> hand;
    private final CardData[]    backupCards;
    private final CardState[]   backupStates;
    private final String[]      backupUrls;
    private final Consumer<String>  onZoom;
    private final Runnable          onZoomHide;

    /** Callback invoked on payment confirmation. */
    @FunctionalInterface
    public interface ConfirmCallback {
        /**
         * @param breakElements backup slots the player chose to put into the Break Zone for CP,
         *     mapped to the Element each produces (Sherlotta 8-053H). A slot may appear here and
         *     in {@code backups} at once — breaking is a payment of its own, additional to dulling.
         */
        void accept(List<Integer> discards, List<Integer> backups, Map<Integer, String> elementOverrides,
                Map<Integer, String> breakElements);
    }
    /** Called on Confirm with (discardIndices, backupSlots, elementOverrides, breakElements). */
    private final ConfirmCallback onConfirm;
    /**
     * Backup slots that may be put into the Break Zone for CP, mapped to how much each produces —
     * Sherlotta 8-053H. Each appears in the Backups row a second time, captioned "Break".
     */
    private final Map<Integer, Integer> breakForCpSlots;
    private final boolean        anyElementCast;
    private final String[]       extraRequiredElements;
    private final java.util.Set<String> ldDiscardGrants;
    /** Every Element a Backup can produce CP of here; see {@code MainWindow.cpElementsOf}. */
    private final Function<CardData, List<String>> cpElements;
    /** Hand indices that cannot be discarded here; see {@link #notDiscarding}. */
    private List<Integer> spokenFor = List.of();

    /**
     * @param extraRequiredElements a fixed-CP extra cost's named Element tokens, one entry per token,
     *     each owing 1 more CP of that Element on top of the card's own casting cost — Fina 8-060L's
     *     《Wind》《Wind》《Wind》 is three entries, taking her Wind requirement from 1 to 4. The
     *     tokens are already counted in {@code cost}. Nullable/empty when not applicable.
     * @param ldDiscardGrants Light/Dark elements the player may discard from hand for CP via a
     *     field grant (see {@code MainWindow.lightDarkDiscardGrants}); empty when none apply.
     * @param cpElements every Element a Backup can produce CP of here (see
     *     {@code MainWindow.cpElementsOf})
     * @param breakForCpSlots backup slots that may be broken for CP, mapped to how much each
     *     produces; empty when none apply.
     */
    public StandardPaymentDialog(JFrame owner, CardData card, int handIdx, int cost,
            List<CardData> hand, CardData[] backupCards, CardState[] backupStates,
            String[] backupUrls, Consumer<String> onZoom, Runnable onZoomHide,
            ConfirmCallback onConfirm,
            boolean anyElementCast, String[] extraRequiredElements,
            java.util.Set<String> ldDiscardGrants,
            Function<CardData, List<String>> cpElements,
            Map<Integer, Integer> breakForCpSlots) {
        this.owner              = owner;
        this.card               = card;
        this.handIdx            = handIdx;
        this.cost               = cost;
        this.hand               = hand;
        this.backupCards        = backupCards;
        this.backupStates       = backupStates;
        this.backupUrls         = backupUrls;
        this.onZoom             = onZoom;
        this.onZoomHide         = onZoomHide;
        this.onConfirm          = onConfirm;
        this.anyElementCast     = anyElementCast;
        this.extraRequiredElements = extraRequiredElements;
        this.ldDiscardGrants    = ldDiscardGrants;
        this.cpElements         = cpElements;
        this.breakForCpSlots    = breakForCpSlots == null ? Map.of() : breakForCpSlots;
    }

    /** Leaves the hand cards at {@code handIdxs} out of the discards: they pay for something else, an extra cost's discard. */
    public StandardPaymentDialog notDiscarding(List<Integer> handIdxs) {
        spokenFor = List.copyOf(handIdxs);
        return this;
    }

    /** Unions {@code baseElems} with {@link #extraRequiredElements}, deduplicated, base order first. */
    private String[] mergeExtraElements(String[] baseElems) {
        if (extraRequiredElements == null || extraRequiredElements.length == 0) return baseElems;
        java.util.LinkedHashSet<String> merged = new java.util.LinkedHashSet<>(java.util.Arrays.asList(baseElems));
        merged.addAll(java.util.Arrays.asList(extraRequiredElements));
        return merged.toArray(String[]::new);
    }

    public void show() {
        JDialog dlg = new JDialog(owner, "Play " + card.name(), true);
        dlg.setResizable(false);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        boolean backupCpOnly = card.castBackupCpOnly();

        // "You can only pay with [Element] CP to cast [Name]" — overrides element and disables wildcards.
        final String castElemOnly = card.castElementOnly();
        // The Elements such a line allows: that one, or the four of Wol 9-121L, who wants 2 of them used.
        final List<String> castElems = card.castElementsAllowed();
        final int castMinElems = card.castMinPaidElements();
        final String   elem  = castElemOnly != null ? castElemOnly : castElems.isEmpty() ? card.element()
                : String.join("/", castElems);
        final String[] elems = !castElems.isEmpty() ? castElems.toArray(String[]::new) : mergeExtraElements(card.elements());
        final boolean  isLD  = castElems.isEmpty() && (card.isLightOrDark() || anyElementCast);
        // What the texts say is owed: the card's own Elements and an extra cost's.
        final String   named = castElems.isEmpty() && !isLD ? String.join("/", elems) : elem;

        Map<String, Integer> bankCpByElem = new LinkedHashMap<>();
        if (isLD) bankCpByElem.put(elem, 0);
        else      for (String e : elems) bankCpByElem.put(e, 0);

        List<Integer> selectedBackups      = new ArrayList<>();
        List<Integer> selectedDiscards     = new ArrayList<>();
        Map<Integer, String> backupElementOverrides = new LinkedHashMap<>();
        // The break-for-CP copies (Sherlotta 8-053H). Their selection is kept apart from
        // backupElementOverrides because the same slot can be dulled and broken in one payment,
        // each producing its own CP.
        BreakForCpEntries breaks = new BreakForCpEntries(breakForCpSlots, backupCards, backupUrls,
                onZoom, onZoomHide);

        // "… only pay with CP produced by Lightning Backups …" (24-083H Firion): a Backup of that
        // Element, whatever CP it then produces. Empty when any Backup may pay.
        final String backupElemOnly = card.cpBackupElement();
        List<Integer> eligibleBackupSlots = new ArrayList<>();
        for (int i = 0; i < backupCards.length; i++) {
            if (backupCards[i] != null && backupStates[i] == CardState.ACTIVE) {
                if (backupElemOnly != null && !backupElemOnly.isEmpty()
                        && !cpElements.apply(backupCards[i]).contains(backupElemOnly))
                    continue;
                if (castElems.isEmpty() || !java.util.Collections.disjoint(cpElements.apply(backupCards[i]), castElems))
                    eligibleBackupSlots.add(i);
            }
        }

        Map<String, Integer> costByElem = isLD || castElems.size() > 1 ? new LinkedHashMap<>()
                : castElemOnly != null ? requiredCpByElement(elems, null)
                : requiredCpByElement(card.elements(), extraRequiredElements);

        // An Element-locked cast pins every cell to that Element; a Light/Dark cast pins none.
        CpPaymentBar cpBar = new CpPaymentBar(cost,
                castElemOnly != null ? Map.of(castElemOnly, cost) : costByElem);
        JButton confirmBtn = new JButton("Confirm");
        confirmBtn.setFont(FontLoader.loadPixelFont(11));
        confirmBtn.setName(CONFIRM);

        List<JLabel>  backupLbls  = new ArrayList<>();
        List<Integer> backupSlots = new ArrayList<>();
        List<JLabel>  discardLbls = new ArrayList<>();
        List<Integer> discardIdxs = new ArrayList<>();
        boolean[] canAddDiscard   = {false};

        Runnable updateAll = () -> {
            Map<String, Integer> cpByElem = new LinkedHashMap<>(bankCpByElem);
            int extraCp = 0;
            // The Element each source's CP is drawn in on the gauge; the accounting is unaffected.
            List<CpPaymentBar.Contribution> paid = new ArrayList<>();
            List<Integer> sortedBackups = new ArrayList<>(selectedBackups);
            if (!isLD) sortedBackups.sort(Comparator.comparingInt(s ->
                    (int) java.util.Arrays.stream(elems)
                            .filter(e -> backupCards[s].containsElement(e)).count()));
            for (int slot : sortedBackups) {
                String produced = backupElementOverrides.getOrDefault(slot, backupCards[slot].element());
                if (isLD) {
                    cpByElem.merge(elem, 1, Integer::sum);
                } else if (backupElementOverrides.containsKey(slot)) {
                    String overElem = backupElementOverrides.get(slot);
                    if (cpByElem.containsKey(overElem))
                        cpByElem.merge(overElem, 1, Integer::sum);
                    else
                        extraCp++;
                } else if (matchesAnyElement(backupCards[slot], elems)) {
                    produced = contributingElement(backupCards[slot], elems, cpByElem, costByElem);
                    cpByElem.merge(produced, 1, Integer::sum);
                } else {
                    extraCp++;
                }
                paid.add(new CpPaymentBar.Contribution("b" + slot, produced, 1));
            }
            extraCp += breaks.contribute(cpByElem, isLD ? elem : null);
            breaks.forEachChoice((slot, picked, amount) ->
                    paid.add(new CpPaymentBar.Contribution("x" + slot, picked, amount)));
            List<Integer> sortedDiscards = new ArrayList<>(selectedDiscards);
            if (!isLD) sortedDiscards.sort(Comparator.comparingInt(i ->
                    (int) java.util.Arrays.stream(elems)
                            .filter(e -> hand.get(i).containsElement(e)).count()));
            for (int idx : sortedDiscards) {
                String produced = hand.get(idx).element();
                if (isLD)
                    cpByElem.merge(elem, 2, Integer::sum);
                else if (matchesAnyElement(hand.get(idx), elems)) {
                    produced = contributingElement(hand.get(idx), elems, cpByElem, costByElem);
                    cpByElem.merge(produced, 2, Integer::sum);
                } else
                    extraCp += 2;
                paid.add(new CpPaymentBar.Contribution("d" + idx, produced, 2));
            }
            int total          = cpByElem.values().stream().mapToInt(Integer::intValue).sum() + extraCp;
            // A player may produce any amount of CP when paying a cost; only the per-element
            // minimums below constrain the payment.  CP produced beyond the cost is wasted.
            boolean canAddBkp  = true;
            canAddDiscard[0]   = !backupCpOnly;
            boolean allElems   = isLD || requiredCpMet(cpByElem, costByElem) && elementsPaid(cpByElem) >= castMinElems;
            confirmBtn.setEnabled(total >= cost && allElems);
            cpBar.update(paid, total >= cost && allElems);
            if (elems.length == 1) {
                cpBar.setToolTipText("CP: " + total + " / " + cost + "  (" + elem + ")");
            } else {
                StringBuilder sb = new StringBuilder("CP: " + total + " / " + cost + "  (");
                boolean first = true;
                for (Map.Entry<String, Integer> e : cpByElem.entrySet()) {
                    if (!first) sb.append(", ");
                    sb.append(e.getKey()).append(": ").append(e.getValue());
                    first = false;
                }
                cpBar.setToolTipText(sb.append(")").toString());
            }
            for (int i = 0; i < backupLbls.size(); i++) {
                JLabel lbl = backupLbls.get(i); boolean sel = selectedBackups.contains(backupSlots.get(i));
                lbl.putClientProperty(CHOSEN, sel);
                lbl.setBorder(sel ? CardAnimation.createCardGlowBorder(Color.YELLOW)
                        : BorderFactory.createLineBorder(canAddBkp ? Color.GRAY : new Color(80, 80, 80), 1));
                lbl.setBackground(sel || canAddBkp ? Color.DARK_GRAY : new Color(50, 50, 50));
                lbl.setCursor(sel || canAddBkp ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
            }
            breaks.refresh();
            for (int i = 0; i < discardLbls.size(); i++) {
                JLabel lbl = discardLbls.get(i); boolean sel = selectedDiscards.contains(discardIdxs.get(i));
                lbl.putClientProperty(CHOSEN, sel);
                lbl.setBorder(sel ? CardAnimation.createCardGlowBorder(Color.YELLOW)
                        : BorderFactory.createLineBorder(canAddDiscard[0] ? Color.GRAY : new Color(80, 80, 80), 1));
                lbl.setBackground(sel || canAddDiscard[0] ? Color.DARK_GRAY : new Color(50, 50, 50));
                lbl.setCursor(sel || canAddDiscard[0] ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
            }
        };
        updateAll.run();

        JPanel centerPanel = new JPanel();
        centerPanel.setLayout(new BoxLayout(centerPanel, BoxLayout.Y_AXIS));

        if (!eligibleBackupSlots.isEmpty() || !breaks.isEmpty()) {
            JLabel hdr = new JLabel("Backups — dull for 1 CP each"
                    + (breaks.isEmpty() ? "" : BreakForCpEntries.headerSuffix()) + ":");
            hdr.setFont(FontLoader.loadPixelFont(9)); hdr.setAlignmentX(Component.LEFT_ALIGNMENT);
            JPanel bp = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6)); bp.setAlignmentX(Component.LEFT_ALIGNMENT);
            for (int slot : eligibleBackupSlots) {
                JLabel lbl = makeCardLabel();
                lbl.setName(backupPart(slot));
                final String url = backupUrls[slot];
                lbl.addMouseListener(new MouseAdapter() {
                    @Override public void mousePressed(MouseEvent e) {
                        if (selectedBackups.remove(Integer.valueOf(slot))) {
                            backupElementOverrides.remove(slot);
                            updateAll.run();
                            return;
                        }
                        CardData bkp = backupCards[slot];
                        List<String> makes = new ArrayList<>(cpElements.apply(bkp));
                        if (!castElems.isEmpty()) makes.retainAll(castElems);
                        chooseElement(lbl, e, bkp, makes, castElemOnly, picked -> {
                            if (picked != null) backupElementOverrides.put(slot, picked);
                            selectedBackups.add(slot);
                            updateAll.run();
                        });
                    }
                    @Override public void mouseEntered(MouseEvent e) { if (lbl.getIcon() != null) onZoom.accept(url); }
                    @Override public void mouseExited(MouseEvent e)  { onZoomHide.run(); }
                });
                loadImage(lbl, url, false);
                backupLbls.add(lbl); backupSlots.add(slot); bp.add(lbl);
            }
            breaks.addTo(bp, castElems.isEmpty() ? ALL_ELEMENTS : elems, updateAll);
            centerPanel.add(hdr); centerPanel.add(bp);
        }

        if (!backupCpOnly) {
            JLabel discHdr = new JLabel("Hand — discard for 2 CP each:");
            discHdr.setFont(FontLoader.loadPixelFont(9)); discHdr.setAlignmentX(Component.LEFT_ALIGNMENT);
            JPanel dp = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6)); dp.setAlignmentX(Component.LEFT_ALIGNMENT);
            for (int i = 0; i < hand.size(); i++) {
                if (i == handIdx || spokenFor.contains(i)) continue;
                final int hi = i; CardData hc = hand.get(i);
                boolean payable = CpPaymentUtils.canDiscardForCp(hc, ldDiscardGrants)
                        && (castElems.isEmpty() || castElems.stream().anyMatch(hc::containsElement));
                JLabel lbl = makeCardLabel();
                lbl.setName(discardPart(i));
                lbl.setBackground(payable ? Color.DARK_GRAY : new Color(50, 50, 50));
                lbl.setBorder(BorderFactory.createLineBorder(payable ? Color.GRAY : new Color(80, 80, 80), 1));
                lbl.setCursor(payable ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
                final String imgUrl = hc.imageUrl();
                if (payable) {
                    lbl.addMouseListener(new MouseAdapter() {
                        @Override public void mousePressed(MouseEvent e) {
                            if (!selectedDiscards.remove(Integer.valueOf(hi)) && canAddDiscard[0])
                                selectedDiscards.add(hi);
                            updateAll.run();
                        }
                        @Override public void mouseEntered(MouseEvent e) { if (lbl.getIcon() != null) onZoom.accept(imgUrl); }
                        @Override public void mouseExited(MouseEvent e)  { onZoomHide.run(); }
                    });
                    discardLbls.add(lbl); discardIdxs.add(hi);
                } else {
                    lbl.addMouseListener(new MouseAdapter() {
                        @Override public void mouseEntered(MouseEvent e) { if (lbl.getIcon() != null) onZoom.accept(imgUrl); }
                        @Override public void mouseExited(MouseEvent e)  { onZoomHide.run(); }
                    });
                }
                loadImage(lbl, imgUrl, !payable);
                dp.add(lbl);
            }
            centerPanel.add(discHdr); centerPanel.add(dp);
        }

        JLabel hint = new JLabel(
                backupCpOnly
                ? "<html><center>" + (backupElemOnly.isEmpty() ? "Backups" : backupElemOnly + " Backups")
                        + " only: dull for 1 CP each.<br>Hand discards are not allowed for this card.</center></html>"
                : "<html><center>Backups: dull for 1 CP. Hand cards ("
                        + CpPaymentUtils.discardEligibility(named, isLD, !castElems.isEmpty(), ldDiscardGrants)
                        + "): discard for 2 CP." + (castMinElems > 1 ? "<br>Use CP of " + castMinElems
                                + " or more different Elements." : "") + "</center></html>",
                SwingConstants.CENTER);
        hint.setFont(FontLoader.loadPixelFont(9));

        boolean showMultiElemNote = !isLD && castElems.isEmpty() && elems.length > 1 && cost < elems.length;
        JLabel multiElemNote = null;
        if (showMultiElemNote) {
            multiElemNote = new JLabel(
                    "<html><center>Multi-element cards still require 1 CP of each of their elements.</center></html>",
                    SwingConstants.CENTER);
            multiElemNote.setFont(FontLoader.loadPixelFont(9));
            multiElemNote.setForeground(new Color(255, 200, 80));
        }

        JButton cancelBtn = new JButton("Cancel");
        cancelBtn.setFont(FontLoader.loadPixelFont(11));
        cancelBtn.addActionListener(e -> dlg.dispose());
        confirmBtn.addActionListener(e -> {
            dlg.dispose();
            onConfirm.accept(new ArrayList<>(selectedDiscards), new ArrayList<>(selectedBackups),
                    new LinkedHashMap<>(backupElementOverrides), breaks.selection());
        });

        JPanel south = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 6));
        south.add(confirmBtn); south.add(cancelBtn);

        JLabel title = new JLabel("Pay for: " + card.name() + "  (Cost " + cost + " " + named + " CP)",
                SwingConstants.CENTER);
        title.setFont(FontLoader.loadPixelFont(11));

        JPanel hintPanel = new JPanel();
        hintPanel.setLayout(new BoxLayout(hintPanel, BoxLayout.Y_AXIS));
        hint.setAlignmentX(Component.CENTER_ALIGNMENT);
        hintPanel.add(hint);
        if (multiElemNote != null) {
            multiElemNote.setAlignmentX(Component.CENTER_ALIGNMENT);
            hintPanel.add(multiElemNote);
        }

        JPanel topPanel = new JPanel(new java.awt.BorderLayout(0, 4));
        topPanel.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
        topPanel.add(title,     java.awt.BorderLayout.NORTH);
        topPanel.add(cpBar,     java.awt.BorderLayout.CENTER);
        topPanel.add(hintPanel, java.awt.BorderLayout.SOUTH);

        JPanel mainPanel = new JPanel(new java.awt.BorderLayout(0, 4));
        mainPanel.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
        mainPanel.add(new JScrollPane(centerPanel), java.awt.BorderLayout.CENTER);
        mainPanel.add(south,                        java.awt.BorderLayout.SOUTH);

        dlg.getContentPane().setLayout(new java.awt.BorderLayout());
        dlg.getContentPane().add(topPanel,  java.awt.BorderLayout.NORTH);
        dlg.getContentPane().add(mainPanel, java.awt.BorderLayout.CENTER);
        dlg.pack(); dlg.setLocationRelativeTo(owner); dlg.setVisible(true);
    }

    /**
     * Settles the Element {@code backup} is dulled for and hands it to {@code onPick}. A Backup that
     * makes only its printed Elements is passed on as {@code null}, for the caller to credit where
     * the cost is most short; one that makes others offers a picker of all it {@code makes}, unless
     * {@code locked} already names the one Element the cost takes.
     */
    static void chooseElement(java.awt.Component anchor, MouseEvent trigger, CardData backup,
            List<String> makes, String locked, Consumer<String> onPick) {
        if (Set.copyOf(makes).equals(Set.of(backup.elements()))) onPick.accept(null);
        else if (locked != null) onPick.accept(locked);
        else if (makes.size() == 1) onPick.accept(makes.get(0));
        else showElementPicker(anchor, trigger, backup.name(), makes.toArray(String[]::new), onPick);
    }

    static final String[] ALL_ELEMENTS =
            {"Fire", "Ice", "Wind", "Earth", "Lightning", "Water", "Light", "Dark"};

    static void showElementPicker(java.awt.Component anchor, MouseEvent trigger,
            String backupName, String[] elements, Consumer<String> onPick) {
        JPopupMenu popup = new JPopupMenu();
        JMenuItem header = new JMenuItem(backupName + " — choose element:");
        header.setFont(FontLoader.loadPixelFont(9));
        header.setEnabled(false);
        popup.add(header);
        popup.addSeparator();
        for (String elem : elements) {
            JMenuItem item = new JMenuItem(elem);
            item.setFont(FontLoader.loadPixelFont(10));
            ElementColor ec = ElementColor.fromName(elem);
            if (ec != null) {
                item.setBackground(ec.color);
                item.setForeground(Color.WHITE);
                item.setOpaque(true);
            }
            item.addActionListener(ae -> onPick.accept(elem));
            popup.add(item);
        }
        popup.show(anchor, trigger.getX(), trigger.getY());
    }

    private static JLabel makeCardLabel() {
        JLabel lbl = new JLabel("...", SwingConstants.CENTER);
        lbl.setPreferredSize(new Dimension(CARD_W, CARD_H));
        lbl.setMinimumSize(new Dimension(CARD_W, CARD_H));
        lbl.setOpaque(true);
        lbl.setBackground(Color.DARK_GRAY);
        lbl.setForeground(Color.WHITE);
        lbl.setFont(FontLoader.loadPixelFont(10));
        lbl.setBorder(BorderFactory.createLineBorder(Color.GRAY, 1));
        lbl.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return lbl;
    }

    private static void loadImage(JLabel lbl, String url, boolean greyscale) {
        new SwingWorker<ImageIcon, Void>() {
            @Override protected ImageIcon doInBackground() throws Exception {
                Image img = ImageCache.load(url);
                if (img == null) return null;
                return greyscale ? CardAnimation.greyCardIcon(img, CARD_W, CARD_H)
                        : CardAnimation.cardIcon(img, CARD_W, CARD_H);
            }
            @Override protected void done() {
                try { ImageIcon ic = get(); if (ic != null) { lbl.setIcon(ic); lbl.setText(null); } }
                catch (InterruptedException | ExecutionException ignored) {}
            }
        }.execute();
    }
}
