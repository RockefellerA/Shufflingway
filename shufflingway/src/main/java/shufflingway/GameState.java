package shufflingway;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Holds all mutable game state for an in-progress FFTCG match.
 * Pure data/logic — no Swing dependencies.
 */
public class GameState {

    /** A card sitting in the Removed-From-Play zone via the Warp trait, with its remaining counter. */
    public static class WarpEntry {
        public final CardData card;
        public int counters;
        public WarpEntry(CardData card, int counters) {
            this.card     = card;
            this.counters = counters;
        }
    }

    // --- Named counters on field cards (e.g. Shuriken Counters on Character) ---
    // IdentityHashMap so different CardData instances with the same name don't alias each other.
    //
    // Each name keeps its counters as a stack of who placed them, newest on top. The rules never
    // ask whose a counter is, and everything the engine reads is by name; the placer is kept for
    // the board, which draws each player's counters in that player's color. Removal takes the
    // newest first, so the two clients, applying the same removals, agree on whose are left.
    private final Map<CardData, Map<String, Deque<Boolean>>> cardCounters = new StayMap<>();

    /**
     * The counters of one name that one player placed on a card: what the board draws as one orb.
     * {@code byP1} is from this client's seat, so the same pile reads the other way on the
     * opponent's client.
     */
    public record CounterPile(String name, boolean byP1, int count) {}

    /**
     * Places {@code count} counters named {@code name} on {@code card} as P1's. For tests and
     * setups where who placed them does not matter; the engine says, through
     * {@link #placeCounters(CardData, String, int, boolean)}.
     */
    public void placeCounters(CardData card, String name, int count) {
        placeCounters(card, name, count, true);
    }

    /** Places {@code count} counters named {@code name} on {@code card}, placed by P1 when {@code byP1}. */
    public void placeCounters(CardData card, String name, int count, boolean byP1) {
        if (count <= 0) return;
        Deque<Boolean> stack = cardCounters.computeIfAbsent(card, k -> new LinkedHashMap<>())
                .computeIfAbsent(name, k -> new ArrayDeque<>());
        for (int i = 0; i < count; i++) stack.push(byP1);
    }

    /** Returns how many counters named {@code name} are currently on {@code card} (0 if none). */
    public int getCounters(CardData card, String name) {
        Map<String, Deque<Boolean>> m = cardCounters.get(card);
        Deque<Boolean> stack = m == null ? null : m.get(name);
        return stack == null ? 0 : stack.size();
    }

    /**
     * Removes up to {@code count} counters named {@code name} from {@code card}, newest first.
     * @return the number actually removed (may be less than {@code count})
     */
    public int removeCounters(CardData card, String name, int count) {
        Map<String, Deque<Boolean>> m = cardCounters.get(card);
        Deque<Boolean> stack = m == null ? null : m.get(name);
        if (stack == null) return 0;
        int removed = Math.min(stack.size(), Math.max(0, count));
        for (int i = 0; i < removed; i++) stack.pop();
        if (stack.isEmpty()) m.remove(name);
        if (m.isEmpty()) cardCounters.remove(card);
        return removed;
    }

    /**
     * The counters on {@code card} pile by pile — each name in the order it was first placed, and
     * within a name each placer in the order their first counter went on — for the board to draw.
     */
    public List<CounterPile> getCounterPiles(CardData card) {
        Map<String, Deque<Boolean>> m = cardCounters.get(card);
        if (m == null) return List.of();
        List<CounterPile> out = new ArrayList<>();
        m.forEach((name, stack) -> {
            int byP1 = 0;
            for (Boolean b : stack) if (Boolean.TRUE.equals(b)) byP1++;
            int byP2 = stack.size() - byP1;
            boolean p1First = Boolean.TRUE.equals(stack.peekLast());   // the bottom of the stack: who placed first
            if (p1First  && byP1 > 0) out.add(new CounterPile(name, true,  byP1));
            if (byP2 > 0)             out.add(new CounterPile(name, false, byP2));
            if (!p1First && byP1 > 0) out.add(new CounterPile(name, true,  byP1));
        });
        return out;
    }

    /**
     * What {@code card} had on it the last time it left the field, kept by identity for the same
     * reason {@link #cardCounters} is. Written by {@link #clearCounters} and read by
     * {@link #getLastKnownCounters}.
     */
    private final java.util.IdentityHashMap<CardData, Map<String, Integer>> countersWhenLeftField =
            new java.util.IdentityHashMap<>();

    /**
     * Removes all counters from {@code card} (called when it leaves the field), keeping a copy of
     * what was on it for {@link #getLastKnownCounters}.
     *
     * <p>The copy is written on every departure, empty pile included. An ability that asks about a
     * card already gone reads the state of its <em>last</em> stay on the field and nothing older —
     * a Kain 13-073H replayed without a Brainwashing Counter and broken again must not still be
     * answering for the counter he carried two stays ago.
     */
    public void clearCounters(CardData card) {
        Map<String, Integer> had = totals(cardCounters.remove(card));
        countersWhenLeftField.put(card, Map.copyOf(had));
    }

    /** How many counters of each name are in {@code byName}, in its order; empty for {@code null}. */
    private static Map<String, Integer> totals(Map<String, Deque<Boolean>> byName) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (byName != null) byName.forEach((name, stack) -> out.put(name, stack.size()));
        return out;
    }

    /**
     * How many counters named {@code name} {@code card} had on it as it last left the field.
     *
     * <p>The rules' "last known information": an ability that triggers on a card leaving the field
     * and then asks about that card is asking about the card as it stood there, since everything
     * about its stay is gone by the time the ability resolves. Kain 13-073H's "When Kain is put
     * from the field into the Break Zone, if a Brainwashing Counter is placed on Kain" is the
     * corpus's one printing that needs it — every other counter question is asked of a card still
     * on the field, which is why {@link #getCounters} is what the rest of the engine reads.
     *
     * <p>Only ever the right answer for a card that is <em>not</em> on the field: one standing
     * there now has live counters, and this would answer for a previous stay. The caller that
     * picks between the two is {@code GameContextImpl.lastKnownCounters}.
     */
    public int getCountersWhenLeftField(CardData card, String name) {
        Map<String, Integer> had = countersWhenLeftField.get(card);
        return had == null ? 0 : had.getOrDefault(name, 0);
    }

    /**
     * How many counters of each name {@code card} carries, whoever placed them, in the order each
     * name was first placed. A snapshot: it does not follow later placements and removals.
     */
    public Map<String, Integer> getCountersMap(CardData card) {
        Map<String, Deque<Boolean>> m = cardCounters.get(card);
        return m == null ? Map.of() : Collections.unmodifiableMap(totals(m));
    }

    // --- The Job a card has named (Jack Garland 27-111L) ---
    // Held by identity for the same reason the counters above are: the named Job belongs to the
    // copy that named it, so two Jack Garlands name their own Jobs and neither reads the other's.
    //
    // Every other "name 1 Job" printing spends the Job in the sentence that names it — Shadow Lord
    // breaks with it, Xande strips abilities with it — and so never needs it stored. Jack Garland
    // names it in one ability and reads it back in two others, which is what this is for. It lasts
    // as long as his stay on the field: naming again on a later entry replaces it, and leaving
    // clears it, so a Jack Garland replayed from the Break Zone starts with no Job named.
    private final Map<CardData, String> namedJobs = new StayMap<>();

    /** What this holds about each card on the field, for a Forward to keep as it primes ({@link MainWindow#stackPrimed}). */
    List<Object> stayState() { return List.of(cardCounters, namedJobs); }

    /** Records that {@code card} has named {@code job}, replacing any Job it named before. */
    public void setNamedJob(CardData card, String job) {
        if (card == null || job == null || job.isBlank()) return;
        namedJobs.put(card, job.trim());
    }

    /** The Job {@code card} named, or {@code null} if it has named none. */
    public String getNamedJob(CardData card) { return namedJobs.get(card); }

    /** Forgets the Job {@code card} named (called when it leaves the field). */
    public void clearNamedJob(CardData card) { namedJobs.remove(card); }

    // --- Crystals (persistent resource; does not expire like CP) ---
    private int p1Crystals = 0;
    private int p2Crystals = 0;

    // --- P1 ---
    private final MainDeck                 p1MainDeck        = new MainDeck();
    private final List<CardData>           p1LbDeck          = new ArrayList<>();
    private final HandList                 p1Hand            = new HandList(true);
    private final BreakZoneList            p1BreakZone       = new BreakZoneList(true);
    private final DamageZoneList           p1DamageZone      = new DamageZoneList(true);
    private final List<WarpEntry>          p1WarpZone        = new ArrayList<>();
    private final List<WarpEntry>          p2WarpZone        = new ArrayList<>();
    private final List<CardData>           p1PermanentRfp    = new ArrayList<>();
    private final List<CardData>           p2PermanentRfp    = new ArrayList<>();
    /**
     * The cards in either permanent RFG zone that were removed face down -- Aemo 23-022R. Held by
     * identity, so two copies of the same card removed by different effects are tracked apart.
     * Membership is a property of the card's stay in the zone and ends with it: leaving the zone
     * clears the flag, so a card that comes back and is removed again starts face up.
     */
    private final Set<CardData>            faceDownRfp       =
            Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<String, Integer>     p1CpByElement     = new HashMap<>();
    private boolean p1OpeningHandPending  = false;
    private boolean p1MulliganUsed        = false;
    private boolean p1GameOver            = false;

    // --- Shared ---
    private final List<StackEntry>         stack        = new ArrayList<>();
    private final IdentityHashMap<CardData, Boolean> identity = new IdentityHashMap<>();

    // --- P2 ---
    private final MainDeck                 p2MainDeck    = new MainDeck();
    private final List<CardData>           p2LbDeck      = new ArrayList<>();
    private final DamageZoneList           p2DamageZone  = new DamageZoneList(false);
    private final HandList                 p2Hand        = new HandList(false);
    private final BreakZoneList            p2BreakZone   = new BreakZoneList(false);
    private final Map<String, Integer>     p2CpByElement = new HashMap<>();

    // -------------------------------------------------------------------------
    // Player tracking
    // -------------------------------------------------------------------------

    public enum Player { P1, P2 }
    private Player currentPlayer = Player.P1;

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    // -------------------------------------------------------------------------
    // Crystals
    // -------------------------------------------------------------------------

    public int  getP1Crystals()           { return p1Crystals; }
    public void addP1Crystals(int n)      { p1Crystals += n; }
    public boolean spendP1Crystals(int n) { if (p1Crystals < n) return false; p1Crystals -= n; return true; }

    public int  getP2Crystals()           { return p2Crystals; }
    public void addP2Crystals(int n)      { p2Crystals += n; }
    public boolean spendP2Crystals(int n) { if (p2Crystals < n) return false; p2Crystals -= n; return true; }

    // -------------------------------------------------------------------------

    /** Resets all state for a new game. */
    public void reset() {
        p1MainDeck.clear();
        p1LbDeck.clear();
        p1Hand.clearSilently();
        p1BreakZone.clearSilently();
        p1DamageZone.clearSilently();
        p1WarpZone.clear();
        p2WarpZone.clear();
        p1PermanentRfp.clear();
        p2PermanentRfp.clear();
        faceDownRfp.clear();
        p1CpByElement.clear();
        p1Crystals    = 0;
        p2Crystals    = 0;
        p1OpeningHandPending = false;
        p1MulliganUsed       = false;
        p1GameOver           = false;
        stack.clear();
        stackTargetCards.clear();
        stackTargetRefs.clear();
        stackSources.clear();
        p2MainDeck.clear();
        p2LbDeck.clear();
        p2DamageZone.clearSilently();
        p2Hand.clearSilently();
        p2BreakZone.clearSilently();
        p2CpByElement.clear();
        currentPhase  = null;
        turnNumber    = 0;
        currentPlayer = Player.P1;
        p1LatestTurn  = 0;
        p2LatestTurn  = 0;
    }

    // -------------------------------------------------------------------------
    // Warp zone
    // -------------------------------------------------------------------------

    /** Moves a card into P1's Removed-From-Play zone with {@code counters} Warp counters. */
    public void addToP1WarpZone(CardData card, int counters) {
        p1WarpZone.add(new WarpEntry(card, counters));
    }

    /** Returns an unmodifiable view of P1's Warp zone. */
    public List<WarpEntry> getP1WarpZone() {
        return Collections.unmodifiableList(p1WarpZone);
    }

    /**
     * Decrements the Warp counter of every card in P1's Warp zone by 1.
     * Removes and returns any cards whose counter reached zero.
     */
    public List<CardData> tickP1WarpCounters() {
        return tickWarpCounters(p1WarpZone);
    }

    /** Moves a card into P2's Removed-From-Play zone with {@code counters} Warp counters. */
    public void addToP2WarpZone(CardData card, int counters) {
        p2WarpZone.add(new WarpEntry(card, counters));
    }

    /**
     * Places {@code count} Warp Counters on {@code card}, which is removed from the game: added to
     * the ones it has, or, for a card with none, moving it from the plain removed pile into its
     * Warp zone (18-115L Melvien, 24-041C Onion Knight). False when the card is not removed.
     */
    public boolean placeWarpCounters(CardData card, int count) {
        for (List<WarpEntry> zone : List.of(p1WarpZone, p2WarpZone))
            for (WarpEntry e : zone)
                if (e.card == card) { e.counters += count; return true; }
        boolean onP1 = p1PermanentRfp.stream().anyMatch(c -> c == card);
        if (!onP1 && p2PermanentRfp.stream().noneMatch(c -> c == card)) return false;
        (onP1 ? p1PermanentRfp : p2PermanentRfp).removeIf(c -> c == card);
        (onP1 ? p1WarpZone : p2WarpZone).add(new WarpEntry(card, count));
        return true;
    }

    /** Returns an unmodifiable view of P2's Warp zone. */
    public List<WarpEntry> getP2WarpZone() {
        return Collections.unmodifiableList(p2WarpZone);
    }

    /**
     * Decrements the Warp counter of every card in P2's Warp zone by 1.
     * Removes and returns any cards whose counter reached zero.
     */
    public List<CardData> tickP2WarpCounters() {
        return tickWarpCounters(p2WarpZone);
    }

    /**
     * Decrements the Warp counter on {@code card} in the given player's zone by 1,
     * removing the entry when the counter reaches zero.
     * @return the remaining counter value, or -1 if {@code card} was not found in the zone
     */
    public int removeOneWarpCounterFrom(CardData card, boolean isP1) {
        List<WarpEntry> zone = isP1 ? p1WarpZone : p2WarpZone;
        for (java.util.Iterator<WarpEntry> it = zone.iterator(); it.hasNext(); ) {
            WarpEntry entry = it.next();
            if (entry.card == card) {
                entry.counters--;
                if (entry.counters <= 0) { it.remove(); newIncarnation(card); return 0; }
                return entry.counters;
            }
        }
        return -1;
    }

    private List<CardData> tickWarpCounters(List<WarpEntry> zone) {
        List<CardData> resolved = new ArrayList<>();
        java.util.Iterator<WarpEntry> it = zone.iterator();
        while (it.hasNext()) {
            WarpEntry entry = it.next();
            entry.counters--;
            if (entry.counters <= 0) {
                resolved.add(entry.card);
                it.remove();
                newIncarnation(entry.card);
            }
        }
        return resolved;
    }

    // -------------------------------------------------------------------------
    // Permanent Removed-From-Game zone (Primed top cards, etc.)
    // -------------------------------------------------------------------------

    /**
     * Whether {@code card} is owned by P1, for a caller that has no better answer of its own.
     *
     * <p>{@link #identity} is written when a deck is dealt, so every card that reached play by the
     * ordinary route is in it. One that is not used to be fatal here: {@code identity.get(card)}
     * returns {@code null} and unboxing it inside a ternary throws, which stranded the card
     * mid-move — already gone from the zone it was leaving, never filed in the one it was headed
     * for, and still drawn on the board. An unknown owner answers P1 instead, which keeps the move
     * whole; {@link #addToPermanentRfp(CardData, boolean)} lets a caller that knows better say so.
     */
    private boolean ownedByP1(CardData card)
    {
        return identity.getOrDefault(card, Boolean.TRUE);
    }

    /**
     * Told of every card filed into a removed-from-game zone, after it lands — the one place all
     * of them converge. {@link MainWindow} fires "When [Self] in any zone is removed from the game"
     * (28-115L Lightning) off it.
     */
    private java.util.function.Consumer<CardData> removedFromGameListener = c -> {};

    public void setRemovedFromGameListener(java.util.function.Consumer<CardData> listener)
    {
        removedFromGameListener = listener != null ? listener : c -> {};
    }

    /**
     * Told of every card removed from the game out of a deck, after it lands, with whose deck it
     * was. {@link MainWindow} fires "When a card is removed from your opponent's deck from the
     * game" (30-011R Blank) off it. Reached only through {@link #addToPermanentRfpFromDeck}.
     */
    private BiConsumer<CardData, Boolean> removedFromDeckListener = (c, p1) -> {};

    public void setRemovedFromDeckListener(BiConsumer<CardData, Boolean> listener)
    {
        removedFromDeckListener = listener != null ? listener : (c, p1) -> {};
    }

    /**
     * Told of every card that leaves a Break Zone, after it has gone, with whose Break Zone it was.
     * {@link MainWindow} fires "When a card in your opponent's Break Zone leaves the Break Zone"
     * (23-029R Zenos) off it.
     */
    private java.util.function.BiConsumer<CardData, Boolean> breakZoneLeftListener = (c, p1) -> {};

    public void setBreakZoneLeftListener(java.util.function.BiConsumer<CardData, Boolean> listener)
    {
        breakZoneLeftListener = listener != null ? listener : (c, p1) -> {};
    }

    /**
     * Told of every card that leaves a hand, after it has gone, with whose hand it was.
     * {@link MainWindow} reads it for "entered the field other than from any player's hand"
     * (28-064H Cactuar).
     */
    private java.util.function.BiConsumer<CardData, Boolean> handLeftListener = (c, p1) -> {};

    public void setHandLeftListener(java.util.function.BiConsumer<CardData, Boolean> listener)
    {
        handLeftListener = listener != null ? listener : (c, p1) -> {};
    }

    /**
     * A Break Zone; see {@link ZoneList}. A card that leaves one is a new card wherever it goes
     * ({@link #newIncarnation}), so a choice made from the Break Zone no longer reaches it should it
     * come back.
     */
    private final class BreakZoneList extends ZoneList {
        BreakZoneList(boolean p1) { super(p1); }

        @Override void report(CardData c) {
            newIncarnation(c);
            breakZoneLeftListener.accept(c, p1);
        }
    }

    /**
     * A hand; see {@link ZoneList}. A card that leaves one is a new card wherever it goes
     * ({@link #newIncarnation}). A reorder is not a departure, and goes through
     * {@link ZoneList#replaceSilently}.
     */
    private final class HandList extends ZoneList {
        HandList(boolean p1) { super(p1); }

        @Override void report(CardData c) {
            newIncarnation(c);
            handLeftListener.accept(c, p1);
        }
    }

    /**
     * A Damage Zone; see {@link ZoneList}. A card that leaves one — added to a hand, cast, put into
     * the Break Zone — is a new card wherever it goes ({@link #newIncarnation}).
     */
    private final class DamageZoneList extends ZoneList {
        DamageZoneList(boolean p1) { super(p1); }

        @Override void report(CardData c) { newIncarnation(c); }
    }

    /**
     * A zone that reports its departures. Cards leave a Break Zone or a hand from some thirty
     * places — casts, costs, discards, recoveries, removals — each removing from the list
     * directly, so the list itself is the one place every departure passes through. Each removal
     * route reports the cards it took after they are out. Iterator removal is covered too:
     * {@code ArrayList}'s iterator removes through {@link #remove(int)}.
     */
    private abstract class ZoneList extends ArrayList<CardData> {
        final boolean p1;

        ZoneList(boolean p1) { this.p1 = p1; }

        abstract void report(CardData c);

        private void left(Collection<CardData> gone) {
            for (CardData c : gone) report(c);
        }

        /** Empties the zone for a new game, which no card "leaves". */
        void clearSilently() { super.clear(); }

        /** Puts the same cards back in {@code order}, which no card "leaves" either. */
        void replaceSilently(List<CardData> order) {
            super.clear();
            super.addAll(order);
        }

        @Override public CardData remove(int index) {
            CardData c = super.remove(index);
            left(List.of(c));
            return c;
        }

        @Override public boolean remove(Object o) {
            int i = indexOf(o);
            if (i < 0) return false;
            remove(i);
            return true;
        }

        // ArrayList's own removeFirst and removeLast take the card out without going through
        // remove(int), so they are routed through it here.
        @Override public CardData removeFirst() {
            if (isEmpty()) throw new java.util.NoSuchElementException();
            return remove(0);
        }

        @Override public CardData removeLast() {
            if (isEmpty()) throw new java.util.NoSuchElementException();
            return remove(size() - 1);
        }

        @Override public boolean removeIf(java.util.function.Predicate<? super CardData> filter) {
            List<CardData> gone = new ArrayList<>();
            for (CardData c : this) if (filter.test(c)) gone.add(c);
            if (gone.isEmpty()) return false;
            super.removeIf(filter);
            left(gone);
            return true;
        }

        @Override public boolean removeAll(Collection<?> c) { return removeIf(c::contains); }

        @Override public boolean retainAll(Collection<?> c) { return removeIf(x -> !c.contains(x)); }

        @Override public void clear() {
            List<CardData> gone = new ArrayList<>(this);
            super.clear();
            left(gone);
        }

        @Override protected void removeRange(int from, int to) {
            List<CardData> gone = new ArrayList<>(subList(from, to));
            super.removeRange(from, to);
            left(gone);
        }
    }

    // -------------------------------------------------------------------------
    // Main Deck cards both players know
    // -------------------------------------------------------------------------

    /**
     * A Main Deck that remembers which of its cards both players know although they lie face down:
     * a Forward put back on top of it from the field, a top card revealed and left where it was.
     * Held by identity: of two copies of one printing, only the one seen is known.
     *
     * <p>Cards go into a deck from a dozen places, each adding to the deque directly, so the deque
     * is where knowledge is lost. A card comes in unknown, and whoever put it in face up marks it
     * after it lands. {@code ArrayDeque} routes every insertion ({@code push}, {@code add},
     * {@code offer*}, {@code addAll}) through {@link #addFirst} or {@link #addLast}. Emptying the deck
     * forgets every card, and a shuffle empties it and refills it. A card that leaves keeps its mark,
     * but nothing reads it: only cards in the deck are asked about, and it comes back in unknown.
     */
    private final class MainDeck extends ArrayDeque<CardData> {
        private final Set<CardData> known = Collections.newSetFromMap(new IdentityHashMap<>());

        @Override public void addFirst(CardData c) { known.remove(c); super.addFirst(c); }
        @Override public void addLast(CardData c)  { known.remove(c); super.addLast(c); }
        @Override public void clear()              { known.clear();   super.clear(); }

        // A card that leaves the deck is a new card wherever it goes (newIncarnation). Every way
        // out of an ArrayDeque passes through one of the overrides below: removeFirst, poll, pop
        // and remove() reach pollFirst, removeLast reaches pollLast, and remove(Object) reaches
        // removeFirstOccurrence. A shuffle empties the deck through clear and refills it, which
        // moves no card out of it.
        @Override public CardData pollFirst() { return left(super.pollFirst()); }
        @Override public CardData pollLast()  { return left(super.pollLast()); }

        @Override public boolean removeFirstOccurrence(Object o) {
            boolean removed = super.removeFirstOccurrence(o);
            if (removed && o instanceof CardData c) newIncarnation(c);
            return removed;
        }

        @Override public boolean removeLastOccurrence(Object o) {
            boolean removed = super.removeLastOccurrence(o);
            if (removed && o instanceof CardData c) newIncarnation(c);
            return removed;
        }

        @Override public boolean removeIf(java.util.function.Predicate<? super CardData> filter) {
            List<CardData> gone = new ArrayList<>();
            for (CardData c : this) if (filter.test(c)) gone.add(c);
            if (gone.isEmpty()) return false;
            super.removeIf(filter);
            for (CardData c : gone) newIncarnation(c);
            return true;
        }

        @Override public boolean removeAll(Collection<?> c) { return removeIf(c::contains); }
        @Override public boolean retainAll(Collection<?> c) { return removeIf(x -> !c.contains(x)); }

        // ArrayDeque's iterators remove through a private method, so they are wrapped.
        @Override public Iterator<CardData> iterator()           { return reporting(super.iterator()); }
        @Override public Iterator<CardData> descendingIterator() { return reporting(super.descendingIterator()); }

        private Iterator<CardData> reporting(Iterator<CardData> in) {
            return new Iterator<>() {
                private CardData last;
                @Override public boolean hasNext() { return in.hasNext(); }
                @Override public CardData next()   { return last = in.next(); }
                @Override public void remove()     { in.remove(); newIncarnation(last); }
            };
        }

        private CardData left(CardData c) {
            if (c != null) newIncarnation(c);
            return c;
        }

        boolean holds(CardData c) {
            for (CardData d : this) if (d == c) return true;
            return false;
        }

        boolean markKnown(CardData c) {
            if (c == null || !holds(c)) return false;
            known.add(c);
            return true;
        }

        boolean isKnown(CardData c) { return c != null && known.contains(c) && holds(c); }
    }

    /**
     * Records that both players know {@code card}, now face down in a Main Deck: it went in face up,
     * or it was revealed there and stayed. Returns false and records nothing when no deck holds it.
     * Both clients reach this off the same move, so it needs no sync.
     */
    public boolean noteKnownInDeck(CardData card) {
        return p1MainDeck.markKnown(card) || p2MainDeck.markKnown(card);
    }

    /** Whether {@code card} is in a Main Deck and both players know it there. */
    public boolean isKnownInDeck(CardData card) {
        return p1MainDeck.isKnown(card) || p2MainDeck.isKnown(card);
    }

    /** The top card of {@code deckIsP1}'s Main Deck when both players know what it is, else {@code null}. */
    public CardData knownDeckTop(boolean deckIsP1) {
        MainDeck deck = deckIsP1 ? p1MainDeck : p2MainDeck;
        CardData top = deck.peekFirst();
        return deck.isKnown(top) ? top : null;
    }

    public void addToPermanentRfp(CardData card)
    {
        (ownedByP1(card) ? p1PermanentRfp : p2PermanentRfp).add(card);
        removedFromGameListener.accept(card);
    }

    /**
     * Files {@code card} in its owner's removed-from-game zone, with {@code fallbackOwnerIsP1} used
     * only when the card has no recorded owner.
     *
     * <p>The recorded owner always wins, because a card can be removed from a field that is not its
     * owner's — control changes hands, ownership does not — and the zone is kept by owner. The
     * fallback is for the card the map has never heard of, where the side doing the removing is a
     * better guess than a fixed default. Such a card is adopted into the map on the way through, so
     * that whatever moves it next agrees with where this call put it.
     */
    public void addToPermanentRfp(CardData card, boolean fallbackOwnerIsP1)
    {
        Boolean known = identity.get(card);
        boolean isP1  = known != null ? known : fallbackOwnerIsP1;
        if (known == null) identity.put(card, isP1);
        (isP1 ? p1PermanentRfp : p2PermanentRfp).add(card);
        removedFromGameListener.accept(card);
    }

    /**
     * Files {@code card}, just taken out of {@code deckIsP1}'s deck, in its owner's removed-from-game
     * zone, and reports it as removed from that deck.
     *
     * <p>A deck is not a reporting zone the way a hand or a Break Zone is — cards leave it for a
     * dozen destinations, and only the removed-from-game one is an event anything watches — so the
     * report is made here, by the one call every deck-to-removed move goes through: the deck-top
     * removals, the removal costs, the reveals and searches that remove what they find. A deck holds
     * its owner's cards, so {@code deckIsP1} is also the fallback owner.
     */
    public void addToPermanentRfpFromDeck(CardData card, boolean deckIsP1)
    {
        addToPermanentRfp(card, deckIsP1);
        removedFromDeckListener.accept(card, deckIsP1);
    }

    /**
     * Puts {@code card}, just taken out of {@code deckIsP1}'s deck, into that player's Warp zone with
     * {@code counters} Warp Counters, and reports it as removed from that deck — a Warp card is
     * removed from the game. 29-103H Setzer's "Remove 1 card with Warp among them from the game and
     * place 1 Warp Counter on it".
     */
    public void addToWarpZoneFromDeck(CardData card, int counters, boolean deckIsP1)
    {
        if (deckIsP1) addToP1WarpZone(card, counters);
        else          addToP2WarpZone(card, counters);
        removedFromDeckListener.accept(card, deckIsP1);
    }

    /**
     * Removes {@code card} from the game face down, so that only its owner may look at it.
     *
     * <p>Face down is a matter of who may see the card, not of where it sits: it goes into the
     * same zone as every other removed card and is subject to everything that reads that zone.
     * What the flag changes is presentation, and it is read wherever the zone is rendered for the
     * player who does not own it.
     */
    public void addToPermanentRfpFaceDown(CardData card)
    {
        addToPermanentRfp(card);
        faceDownRfp.add(card);
    }

    /** Whether {@code card} is currently in a permanent RFG zone face down. */
    public boolean isFaceDownInRfp(CardData card)
    {
        return faceDownRfp.contains(card);
    }

    public boolean removeFromPermanentRfp(CardData card)
    {
        // Its owner's zone first, then the other one. The second look costs nothing and covers a
        // card filed under a fallback owner by an earlier call that did not know better either.
        return removeFromRfpZone(ownedByP1(card) ? p1PermanentRfp : p2PermanentRfp, card)
            || removeFromRfpZone(ownedByP1(card) ? p2PermanentRfp : p1PermanentRfp, card);
    }

    private boolean removeFromRfpZone(List<CardData> zone, CardData card)
    {
        for (int i = 0; i < zone.size(); i++) {
            if(zone.get(i) == card) {
                zone.remove(i);
                faceDownRfp.remove(card);
                newIncarnation(card);
                return true;
            }
        }

        return false;
    }

    /** Returns an unmodifiable view of P1's permanently removed cards. */
    public List<CardData> getP1PermanentRfp() {
        return Collections.unmodifiableList(p1PermanentRfp);
    }

    /** Returns an unmodifiable view of P2's permanently removed cards. */
    public List<CardData> getP2PermanentRfp() {
        return Collections.unmodifiableList(p2PermanentRfp);
    }

    /**
     * Every card P1 owns that is removed from the game — the permanent zone <em>plus</em> the
     * Warp zone.
     *
     * <p>A warped card is removed from the game; it merely has counters on it saying when it
     * comes back. So every effect that asks whether something "is removed from the game", or
     * counts what is, has to see both halves. {@code AutoAbilityTriggers} already read them
     * together for its {@code rfpConditionCard} check; the cost-side and count-side readers did
     * not, which is what left 29-087L Sephiroth's discount blind to a warped Sephiroth.
     *
     * <p>Both halves are keyed by owner: a card is warped out of its owner's own hand, and the
     * permanent zone is filed by {@code ownedByP1}. That is what makes this the right answer to
     * "cards <em>you own</em> removed from the game".
     *
     * <p>Read-only, and a copy rather than a view — callers only ever scan it, and building it
     * per call keeps it from going stale as either half changes.
     *
     * <p>Not for the effects that <em>take</em> a card back out of the removed-from-game zone
     * ({@code chooseNamedFromOwnRfgToHand}, {@code playNamedFromRfpOntoField} and the rest).
     * Those still read {@link #getP1PermanentRfp()} alone on purpose: lifting a card out of the
     * Warp zone this way would strand its Warp counters and rob it of the return that is the
     * whole point of having been warped.
     */
    public List<CardData> getP1RemovedFromGame() {
        return removedFromGame(p1PermanentRfp, p1WarpZone);
    }

    /** P2's side of {@link #getP1RemovedFromGame()}. */
    public List<CardData> getP2RemovedFromGame() {
        return removedFromGame(p2PermanentRfp, p2WarpZone);
    }

    /** The permanent zone and the Warp zone of one player, as one read-only list. */
    private static List<CardData> removedFromGame(List<CardData> permanent, List<WarpEntry> warp) {
        List<CardData> all = new ArrayList<>(permanent.size() + warp.size());
        all.addAll(permanent);
        for (WarpEntry e : warp) all.add(e.card);
        return Collections.unmodifiableList(all);
    }

    // -------------------------------------------------------------------------
    // Deck search
    // -------------------------------------------------------------------------

    /**
     * Returns all cards in P1's main deck whose name matches {@code name}
     * (case-insensitive), without removing them.
     */
    public List<CardData> findMatchingNamesInP1MainDeck(String name) {
        List<CardData> result = new ArrayList<>();
        for (CardData c : p1MainDeck)
            if (name.equalsIgnoreCase(c.name())) result.add(c);
        return result;
    }

    /**
     * Removes the first occurrence of {@code card} (by record equality) from
     * P1's main deck.  Returns {@code true} if the card was found and removed.
     * The caller is responsible for shuffling after searching.
     */
    public boolean removeFromP1MainDeck(CardData card) {
        java.util.Iterator<CardData> it = p1MainDeck.iterator();
        while (it.hasNext()) {
            if (it.next().equals(card)) { it.remove(); return true; }
        }
        return false;
    }

    /**
     * Searches P1's main deck for the first card whose name matches {@code name}
     * (case-insensitive), removes it, and returns it.  Returns {@code null} if
     * no match is found.  The caller is responsible for shuffling after searching.
     */
    public CardData searchAndRemoveFromP1MainDeck(String name) {
        java.util.Iterator<CardData> it = p1MainDeck.iterator();
        while (it.hasNext()) {
            CardData c = it.next();
            if (name.equalsIgnoreCase(c.name())) {
                it.remove();
                return c;
            }
        }
        return null;
    }

    public List<CardData> findMatchingNamesInP2MainDeck(String name) {
        List<CardData> result = new ArrayList<>();
        for (CardData c : p2MainDeck)
            if (name.equalsIgnoreCase(c.name())) result.add(c);
        return result;
    }

    public boolean removeFromP2MainDeck(CardData card) {
        java.util.Iterator<CardData> it = p2MainDeck.iterator();
        while (it.hasNext()) {
            if (it.next().equals(card)) { it.remove(); return true; }
        }
        return false;
    }

    /**
     * Populates decks from lists of CardData (already separated into main / LB).
     * Shuffles the main deck before loading it.
     */
    public void initializeDeck(List<CardData> mainCards, List<CardData> lbCards) {
        initializeDeck(mainCards, lbCards, new Random());
    }

    /**
     * As {@link #initializeDeck(List, List)} but shuffling from {@code rng}.
     * Multiplayer passes a seeded stream so both clients deal the same deck order.
     */
    public void initializeDeck(List<CardData> mainCards, List<CardData> lbCards, Random rng) {
        List<CardData> shuffled = new ArrayList<>(mainCards);
        Collections.shuffle(shuffled, rng);
        for (CardData c : shuffled) identity.put(c, true);
        for (CardData c : lbCards) identity.put(c, true);
        p1MainDeck.addAll(shuffled);
        p1LbDeck.addAll(lbCards);
        p1OpeningHandPending = true;
    }

    // -------------------------------------------------------------------------
    // Opening hand
    // -------------------------------------------------------------------------

    /**
     * Draws up to 5 cards from the top of the main deck.
     *
     * @return the drawn cards in draw order (index 0 = first card drawn)
     */
    public List<CardData> drawOpeningHand() {
        List<CardData> drawn = new ArrayList<>();
        for (int i = 0; i < 5 && !p1MainDeck.isEmpty(); i++) {
            drawn.add(p1MainDeck.poll());
        }
        return drawn;
    }

    /**
     * Mulligan: places {@code bottomOrder} on the bottom of the main deck in
     * that order, marks the mulligan as used, then draws a fresh 5 cards.
     *
     * @param bottomOrder the opening-hand cards in the order the player wants
     *                    them placed on the bottom (index 0 goes first / deepest)
     * @return the newly drawn 5 cards
     */
    public List<CardData> mulligan(List<CardData> bottomOrder) {
        for (CardData card : bottomOrder) {
            p1MainDeck.addLast(card);
        }
        p1MulliganUsed = true;
        return drawOpeningHand();
    }

    /**
     * Finalises the opening hand: moves the given cards into p1Hand and
     * clears the opening-hand-pending flag.
     *
     * @param cards the cards in the order they were kept
     */
    public void keepHand(List<CardData> cards) {
        p1Hand.addAll(cards);
        p1OpeningHandPending = false;
    }

    // -------------------------------------------------------------------------
    // Draw
    // -------------------------------------------------------------------------

    /**
     * Draws {@code count} cards from the top of the main deck into the hand.
     *
     * @return the cards actually drawn (may be fewer than {@code count} if the deck runs out)
     */
    public List<CardData> drawToHand(int count) {
        List<CardData> drawn = new ArrayList<>();
        for (int i = 0; i < count && !p1MainDeck.isEmpty(); i++) {
            CardData card = p1MainDeck.poll();
            p1Hand.add(card);
            drawn.add(card);
        }
        return drawn;
    }

    // -------------------------------------------------------------------------
    // Damage zone
    // -------------------------------------------------------------------------

    /**
     * Draws the top card of the main deck into the damage zone.
     *
     * @return the card placed in the damage zone, or {@code null} if the deck is empty
     */
    public CardData drawToDamageZone() {
        if (p1MainDeck.isEmpty()) return null;
        CardData card = p1MainDeck.poll();
        p1DamageZone.add(card);
        return card;
    }

    /** Draws the top card of P2's deck into P2's damage zone. */
    public CardData drawToP2DamageZone() {
        if (p2MainDeck.isEmpty()) return null;
        CardData card = p2MainDeck.poll();
        p2DamageZone.add(card);
        return card;
    }

    /** Loads P2's LB deck (not shuffled — order is preserved as the hidden zone). */
    public void initializeP2LbDeck(List<CardData> lbCards) {
        p2LbDeck.addAll(lbCards);
        for (CardData c : lbCards) identity.put(c, false);
    }

    public List<CardData> getP2LbDeck() { return p2LbDeck; }

    /**
     * Shuffles {@code mainCards} from {@code rng} and loads them as P2's main deck, without
     * drawing. {@link #drawP2OpeningHand()} is separate so multiplayer can compare both decks'
     * shuffled order across clients before any card leaves a deck.
     */
    public void initializeP2MainDeck(List<CardData> mainCards, Random rng) {
        List<CardData> shuffled = new ArrayList<>(mainCards);
        Collections.shuffle(shuffled, rng);
        for (CardData c : shuffled) identity.put(c, false);
        p2MainDeck.addAll(shuffled);
    }

    /** Draws P2's 5-card opening hand off the top of their main deck. */
    public void drawP2OpeningHand() {
        for (int i = 0; i < 5 && !p2MainDeck.isEmpty(); i++) {
            p2Hand.add(p2MainDeck.poll());
        }
    }

    /**
     * Reorders P2's hand into {@code order}, a permutation of its current indices.
     *
     * <p>Multiplayer only: a remote opponent settles their opening hand in an order of their
     * choosing, and later actions address it by index, so the two clients have to agree on it.
     *
     * @return false if {@code order} is not a permutation of the hand, leaving it untouched
     */
    public boolean reorderP2Hand(List<Integer> order) {
        if (!isPermutationOf(order, p2Hand.size())) return false;
        List<CardData> reordered = new ArrayList<>(order.size());
        for (int idx : order) reordered.add(p2Hand.get(idx));
        p2Hand.replaceSilently(reordered);
        return true;
    }

    /**
     * P2's mulligan: places the cards at {@code bottomOrder} on the bottom of P2's main deck in
     * that order, then draws a fresh opening hand. Mirrors {@link #mulligan(List)} for the
     * opponent's side of a networked game.
     *
     * @param bottomOrder indices into P2's current hand, deepest first
     * @return false if {@code bottomOrder} is not a permutation of the hand, leaving it untouched
     */
    public boolean mulliganP2(List<Integer> bottomOrder) {
        if (!isPermutationOf(bottomOrder, p2Hand.size())) return false;
        for (int idx : bottomOrder) p2MainDeck.addLast(p2Hand.get(idx));
        p2Hand.clear();
        drawP2OpeningHand();
        return true;
    }

    /** True when {@code order} contains each index in [0, size) exactly once. */
    private static boolean isPermutationOf(List<Integer> order, int size) {
        if (order == null || order.size() != size) return false;
        boolean[] seen = new boolean[size];
        for (Integer idx : order) {
            if (idx == null || idx < 0 || idx >= size || seen[idx]) return false;
            seen[idx] = true;
        }
        return true;
    }

    // -------------------------------------------------------------------------
    // Hand actions
    // -------------------------------------------------------------------------

    /**
     * Discards a card from the player's hand to the Break Zone and awards 2 CP
     * of the card's element.  Light and Dark cards cannot be discarded for CP
     * (they are still moved to the Break Zone but grant 0 CP).
     *
     * @param idx index into p1Hand
     * @return the discarded CardData, or {@code null} if idx is invalid
     */
    public CardData discardFromHand(int idx) {
        if (idx < 0 || idx >= p1Hand.size()) return null;
        CardData card = p1Hand.remove(idx);
        p1BreakZone.add(card);
        if (!card.isLightOrDark()) {
            addP1Cp(card.element(), 2);
        }
        return card;
    }

    /**
     * Removes a card from the player's hand without sending it to the Break Zone
     * and without granting CP.  Used when playing a card (the card goes to a zone
     * via separate logic).
     *
     * @param idx index into p1Hand
     * @return the removed CardData, or {@code null} if idx is invalid
     */
    public CardData removeFromHand(int idx) {
        if (idx < 0 || idx >= p1Hand.size()) return null;
        return p1Hand.remove(idx);
    }

    // -------------------------------------------------------------------------
    // Crystal Points
    // -------------------------------------------------------------------------

    /**
     * Returns the current CP for the given element (0 if never accumulated).
     */
    public int getP1CpForElement(String element) {
        return p1CpByElement.getOrDefault(element, 0);
    }

    /** Returns an unmodifiable view of all CP buckets. */
    public Map<String, Integer> getP1CpByElement() {
        return Collections.unmodifiableMap(p1CpByElement);
    }

    /** Adds {@code amount} CP to the given element bucket. */
    public void addP1Cp(String element, int amount) {
        p1CpByElement.merge(element, amount, Integer::sum);
    }

    /**
     * Spends {@code amount} CP from the given element bucket if available.
     *
     * @return {@code true} if the spend succeeded, {@code false} if insufficient CP
     */
    public boolean spendP1Cp(String element, int amount) {
        int current = getP1CpForElement(element);
        if (current < amount) return false;
        p1CpByElement.put(element, current - amount);
        return true;
    }

    /** Zeroes the CP bucket for the given element. */
    public void clearP1Cp(String element) {
        p1CpByElement.put(element, 0);
    }

    /** Zeroes the P2 CP bucket for the given element. */
    public void clearP2Cp(String element) {
        p2CpByElement.put(element, 0);
    }

    // -------------------------------------------------------------------------
    // Accessors
    // -------------------------------------------------------------------------

    /** Pushes an entry onto the top of the Stack. */
    public void pushStack(StackEntry entry) {
        stack.add(entry);
        stackTopSerial++;
        recordTargetCards(entry);
        recordSourceRef(entry);
    }

    /** Removes and returns the top entry of the Stack, or {@code null} if empty. */
    public StackEntry popStack() {
        if (stack.isEmpty()) return null;
        stackTopSerial++;
        return stack.remove(stack.size() - 1);
    }

    private int stackTopSerial = 0;

    /**
     * Counts what comes to the top of the Stack: a new number each time another entry does, the same one while that
     * entry stays there. An entry uncovered as the one above it leaves has come to the top again. Never starts over,
     * so a number kept from an earlier game matches nothing in this one.
     */
    public int stackTopSerial()                     { return stackTopSerial; }

    /**
     * The card each of {@code entry}'s pre-selected targets held when it went onto the Stack, index
     * for index, or {@code null} when nothing was recorded for it; an element is {@code null} for
     * a target that named no card. A Break Zone pick records the card at that place in the Break
     * Zone, which shifts like a field row does.
     *
     * <p>A {@link ForwardTarget} is a slot, and slots move while an entry waits: a Forward that
     * leaves shifts every one after it down, so the slot an entry chose can hold a different card
     * by the time it resolves. Recorded here, at the only two ways onto the Stack, so the resolver
     * can follow the card rather than the slot — {@code MainWindow.liveTargets}.
     *
     * <p>Kept past the pop, because an entry is popped before it resolves and its targets are read
     * during resolution; dropped with the Stack when a game is reset.
     */
    public List<CardData> stackTargetCards(StackEntry entry) { return stackTargetCards.get(entry); }

    /** Tells the Stack how to read the card a target names; set once by the board that owns the field. */
    public void setStackTargetLookup(Function<ForwardTarget, CardData> lookup) {
        stackTargetLookup = lookup;
    }

    /**
     * The incarnation of each card {@link #stackTargetCards} recorded for {@code entry}, index for
     * index ({@code null} for a target that named no card), or {@code null} when nothing was
     * recorded. One that no longer {@link #isCurrent resolves} has changed zones since it was
     * chosen, and is no longer the card chosen — {@code MainWindow.followTargets}.
     */
    public List<CardRef> stackTargetRefs(StackEntry entry) { return stackTargetRefs.get(entry); }

    /**
     * {@code entry}'s source as it went onto the Stack — or, for a delayed auto ability, as the
     * ability that set it up was used — or {@code null} when nothing was recorded. An effect on the
     * ability's own card refers to that incarnation only.
     */
    public CardRef stackSourceRef(StackEntry entry) {
        StackSource source = stackSources.get(entry);
        return source == null ? null : source.ref();
    }

    /**
     * Whether {@code entry}'s source was on the field as it went onto the Stack. One that was, and no
     * longer is as the entry resolves, is a new card where it now lies (rule 7.4), though
     * {@link #isCurrent} still holds: leaving the field is not counted, so that a "when put from the
     * field into the Break Zone" trigger, which goes on the Stack after the move, reaches its card.
     */
    public boolean stackSourceWasOnField(StackEntry entry) {
        StackSource source = stackSources.get(entry);
        return source != null && source.onField();
    }

    /**
     * Tells the Stack what an entry's source reference is, when it is not simply its source now (a
     * delayed auto ability's), and whether a card is on the field; set once by the board that owns it.
     */
    public void setStackSourceLookup(Function<StackEntry, CardRef> lookup, Predicate<CardData> onField) {
        stackSourceLookup = lookup != null ? lookup : e -> refTo(e.source());
        fieldLookup = onField != null ? onField : c -> false;
    }

    private void recordTargetCards(StackEntry entry) {
        if (entry.preSelectedTargets() == null || stackTargetLookup == null) return;
        List<CardData> cards = new ArrayList<>();
        List<CardRef> refs = new ArrayList<>();
        for (ForwardTarget t : entry.preSelectedTargets()) {
            CardData card = stackTargetLookup.apply(t);
            cards.add(card);
            refs.add(card == null ? null : refTo(card));
        }
        stackTargetCards.put(entry, cards);
        stackTargetRefs.put(entry, refs);
    }

    private void recordSourceRef(StackEntry entry) {
        if (entry.source() != null)
            stackSources.put(entry, new StackSource(stackSourceLookup.apply(entry), fieldLookup.test(entry.source())));
    }

    /** See {@link #stackTargetCards}; identity-keyed, because two entries can be equal records. */
    private final Map<StackEntry, List<CardData>> stackTargetCards = new IdentityHashMap<>();
    /** See {@link #stackTargetRefs}; kept and dropped with {@link #stackTargetCards}. */
    private final Map<StackEntry, List<CardRef>> stackTargetRefs = new IdentityHashMap<>();
    /** An entry's source as it went onto the Stack: {@link #stackSourceRef}, {@link #stackSourceWasOnField}. */
    private record StackSource(CardRef ref, boolean onField) {}
    /** See {@link StackSource}; kept past the pop, as {@link #stackTargetCards} is. */
    private final Map<StackEntry, StackSource> stackSources = new IdentityHashMap<>();
    private Function<ForwardTarget, CardData> stackTargetLookup;
    private Function<StackEntry, CardRef> stackSourceLookup = e -> refTo(e.source());
    private Predicate<CardData> fieldLookup = c -> false;

    // -------------------------------------------------------------------------
    // Card incarnations (rule 7.4)
    // -------------------------------------------------------------------------

    /**
     * How many times each card has become a new card, by identity — see {@link CardRef}. Raised
     * when a card enters the field ({@link #newIncarnation}, from the board's seating) and when it
     * leaves a Break Zone, a hand or a removed-from-game zone ({@link ZoneList}, {@link
     * #removeFromPermanentRfp} and the Warp zone's exits). A reference points at a card in one of
     * those zones, and a card that has left one can be found there again only by one of those
     * moves, so they are the ones that have to count. A deck and a Damage Zone go uncounted:
     * nothing refers into them.
     */
    private final Map<CardData, Integer> incarnations = new IdentityHashMap<>();

    /** How many times {@code card} has become a new card; 0 for one that has made none of those moves. */
    public int incarnationOf(CardData card) {
        return incarnations.getOrDefault(card, 0);
    }

    /**
     * {@code card} has become a new card: it has entered the field, or left a Break Zone, a hand, a
     * removed-from-game zone, a Main Deck or a Damage Zone. Whatever belonged to its stay in the zone
     * it left goes with it ({@link #setIncarnationListener}).
     */
    public void newIncarnation(CardData card) {
        incarnations.merge(card, 1, Integer::sum);
        incarnationListener.accept(card);
    }

    private java.util.function.Consumer<CardData> incarnationListener = c -> {};

    /** Told of each card that becomes a new card ({@link #newIncarnation}), after the count moves. */
    public void setIncarnationListener(java.util.function.Consumer<CardData> listener) {
        incarnationListener = listener != null ? listener : c -> {};
    }

    /** A reference to {@code card} as it is now. */
    public CardRef refTo(CardData card) {
        return new CardRef(card, incarnationOf(card));
    }

    /** Whether {@code ref}'s card is still the card it was taken from: it has not changed zones since. */
    public boolean isCurrent(CardRef ref) {
        return incarnationOf(ref.card()) == ref.incarnation();
    }

    /** Returns the top entry of the Stack without removing it, or {@code null} if empty. */
    public StackEntry peekStack()                   { return stack.isEmpty() ? null : stack.get(stack.size() - 1); }

    /** Returns an unmodifiable view of the Stack (index 0 = bottom, last = top). */
    public List<StackEntry> getStack()              { return Collections.unmodifiableList(stack); }

    /** Number of entries currently on the Stack. */
    public int stackSize()                          { return stack.size(); }

    /**
     * Inserts {@code entry} at {@code index} counted from the bottom, so anything pushed at or
     * above that position stays above it and therefore resolves first.
     *
     * <p>Exists because a Summon or ability chooses its targets <em>before</em> its own entry is
     * pushed, and that choice can trigger "when this is chosen by your opponent's Summons or
     * abilities" auto-abilities.  Those resolve ahead of the effect that chose, so anything they
     * put on the Stack has to stay above it: the chooser records the Stack depth before selecting
     * and inserts itself back at that depth.  A plain {@link #pushStack} would bury them and let
     * the choosing effect resolve first.
     */
    public void insertStack(int index, StackEntry entry) {
        if (index >= stack.size()) stackTopSerial++;
        stack.add(Math.max(0, Math.min(index, stack.size())), entry);
        recordTargetCards(entry);
        recordSourceRef(entry);
    }

    /**
     * Swaps {@code oldEntry} for {@code newEntry} in place, keeping its position in the
     * resolution order, and returns whether it was found.  Matching is by identity: two entries
     * for the same card and ability are distinct effects and only the one handed in is replaced.
     *
     * <p>Exists for target redirection, which has to alter an entry already on the Stack.
     * {@link StackEntry} is a record, so "altering" it means substituting a copy — callers
     * holding the old instance in an identity-keyed collection must re-key it themselves (see
     * {@code MainWindow.redirectStackEntryTargets}).
     */
    public boolean replaceStackEntry(StackEntry oldEntry, StackEntry newEntry) {
        for (int i = 0; i < stack.size(); i++) {
            if (stack.get(i) == oldEntry) {
                stack.set(i, newEntry);
                stackTargetCards.remove(oldEntry);
                stackTargetRefs.remove(oldEntry);
                recordTargetCards(newEntry);
                // The same ability, redirected: its source is the object it always was.
                StackSource source = stackSources.remove(oldEntry);
                if (source != null) stackSources.put(newEntry, source);
                return true;
            }
        }
        return false;
    }

    /** Returns IdentityHashMap, Boolean = True: Belongs to P1, False: Belongs to P2/CPU */
    public IdentityHashMap<CardData, Boolean> getIdentity() { return identity; }

    public Deque<CardData> getP1MainDeck()          { return p1MainDeck; }
    public List<CardData>  getP1LbDeck()            { return p1LbDeck; }
    public List<CardData>  getP1Hand()              { return p1Hand; }
    public List<CardData>  getP1BreakZone()         { return p1BreakZone; }
    public List<CardData>  getP1DamageZone()        { return p1DamageZone; }
    public boolean         isP1OpeningHandPending() { return p1OpeningHandPending; }
    public boolean         isP1MulliganUsed()       { return p1MulliganUsed; }
    public boolean         isP1GameOver()           { return p1GameOver; }
    public void            setP1GameOver(boolean v) { p1GameOver = v; }
    public Deque<CardData> getP2MainDeck()          { return p2MainDeck; }
    public List<CardData>  getP2DamageZone()        { return p2DamageZone; }

    // -------------------------------------------------------------------------
    // Phase / turn tracking
    // -------------------------------------------------------------------------

    /**
     * The six phases of a FFTCG turn, in order.
     * Calling {@link #next()} wraps END back to ACTIVE.
     */
    public enum GamePhase {
        ACTIVE ("Active Phase"),
        DRAW   ("Draw Phase"),
        MAIN_1 ("Main Phase 1"),
        ATTACK ("Attack Phase"),
        MAIN_2 ("Main Phase 2"),
        END    ("End Phase");

        public final String displayName;
        GamePhase(String displayName) { this.displayName = displayName; }

        /** Returns the phase that follows this one in turn order. */
        public GamePhase next() {
            GamePhase[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }
    }

    private GamePhase currentPhase = null;  // null ⇒ game not yet started
    private int       turnNumber   = 0;
    /** The number of the turn each player most recently began; 0 before their first. */
    private int       p1LatestTurn = 0;
    private int       p2LatestTurn = 0;

    /** Begins the very first turn: sets phase to Active, turn 1, {@code firstPlayer} to move. */
    public void startFirstTurn(Player firstPlayer) {
        currentPhase  = GamePhase.ACTIVE;
        turnNumber    = 1;
        currentPlayer = firstPlayer;
        p1LatestTurn  = 0;
        p2LatestTurn  = 0;
        turnBegan();
    }

    /** Records that {@link #currentPlayer} has just begun turn {@link #turnNumber}. */
    private void turnBegan() {
        if (currentPlayer == Player.P1) p1LatestTurn = turnNumber;
        else                            p2LatestTurn = turnNumber;
    }

    /**
     * The number of the turn {@code player} most recently began — the current turn when it is
     * theirs — or 0 if they have not had one yet. What "controlled since the beginning of their
     * most recent turn" (CR 15.2.2.3) is measured from; an extra turn is a turn like any other.
     */
    public int latestTurnOf(Player player) {
        return player == Player.P1 ? p1LatestTurn : p2LatestTurn;
    }

    /**
     * Advances to the next phase in turn order.
     * When {@link GamePhase#END} wraps back to {@link GamePhase#ACTIVE}
     * the turn number is incremented.
     *
     * @return the newly entered phase
     */
    public GamePhase advancePhase() {
        if (currentPhase == null) {
            startFirstTurn(Player.P1);
        } else {
            if (currentPhase == GamePhase.END) {
                turnNumber++;
                currentPlayer = (currentPlayer == Player.P1) ? Player.P2 : Player.P1;
                turnBegan();
            }
            currentPhase = currentPhase.next();
        }
        return currentPhase;
    }

    /**
     * Advances the phase from END to ACTIVE for an extra-turn grant: increments the
     * turn number but keeps the current player unchanged.  Only valid when the current
     * phase is {@link GamePhase#END}.
     */
    public GamePhase advancePhaseExtraTurn() {
        turnNumber++;
        turnBegan();
        currentPhase = currentPhase.next(); // END → ACTIVE
        return currentPhase;
    }

    public GamePhase getCurrentPhase()   { return currentPhase; }
    public int       getTurnNumber()     { return turnNumber; }
    public Player    getCurrentPlayer()  { return currentPlayer; }

    // -------------------------------------------------------------------------
    // P2 hand / draw
    // -------------------------------------------------------------------------

    public List<CardData> drawP2ToHand(int count) {
        List<CardData> drawn = new ArrayList<>();
        for (int i = 0; i < count && !p2MainDeck.isEmpty(); i++) {
            CardData card = p2MainDeck.poll();
            p2Hand.add(card);
            drawn.add(card);
        }
        return drawn;
    }

    public CardData discardP2FromHand(int idx) {
        if (idx < 0 || idx >= p2Hand.size()) return null;
        CardData card = p2Hand.remove(idx);
        p2BreakZone.add(card);
        if (!card.isLightOrDark()) {
            addP2Cp(card.element(), 2);
        }
        return card;
    }

    public CardData removeP2FromHand(int idx) {
        if (idx < 0 || idx >= p2Hand.size()) return null;
        return p2Hand.remove(idx);
    }

    // -------------------------------------------------------------------------
    // P2 Crystal Points
    // -------------------------------------------------------------------------

    public int getP2CpForElement(String element) {
        return p2CpByElement.getOrDefault(element, 0);
    }

    public Map<String, Integer> getP2CpByElement() {
        return Collections.unmodifiableMap(p2CpByElement);
    }

    public void addP2Cp(String element, int amount) {
        p2CpByElement.merge(element, amount, Integer::sum);
    }

    public boolean spendP2Cp(String element, int amount) {
        int current = getP2CpForElement(element);
        if (current < amount) return false;
        p2CpByElement.put(element, current - amount);
        return true;
    }

    // -------------------------------------------------------------------------
    // P2 accessors
    // -------------------------------------------------------------------------

    public List<CardData> getP2Hand()      { return p2Hand; }
    public List<CardData> getP2BreakZone() { return p2BreakZone; }
}
