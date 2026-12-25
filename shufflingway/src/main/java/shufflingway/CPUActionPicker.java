package shufflingway;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How the AI picks from a "select N of the following actions" menu it controls — Seymour 27-028H's
 * "select up to 2 of the 4 following actions", and every menu like it.
 *
 * <p>The picks resolve in the order they are returned, so the picker decides two things: which
 * options are worth taking on the current board, and in what order. An option is judged by its
 * wording against a {@link Board} snapshot:
 * <ul>
 *   <li>"Choose … dull Forward …" needs an opposing target that is dull already. Every option picked
 *       chooses its targets as the menu goes on the Stack, before any of them acts, so another
 *       option's "Choose up to 2 Characters. Dull them …" cannot supply one.</li>
 *   <li>A dulling option needs an active opposing Character of the kind it names.</li>
 *   <li>"Your opponent discards …" or "… reveals their hand …" needs cards in the opponent's hand,
 *       also when the number is counted ("For each Job PSICOM you control, your opponent discards 1
 *       card from his/her hand." 7-032R Jihl Nabaat).</li>
 *   <li>"… your next Summon is reduced …" needs a Summon in the AI's own hand.</li>
 *   <li>Removing from the opponent's Break Zone is preferred when it holds cards and dropped when
 *       it is empty, since then it could only hit the AI's own.</li>
 *   <li>Taking a chosen Character off the field — "Choose 1 Backup. Put it on top of its owner's
 *       deck." (22-122L Tidus), or returned, broken, removed from the game — needs an opposing
 *       Character of the kind it names. With none, the only target left is the AI's own.</li>
 *   <li>Choosing a Forward by its state or cost — "Choose 1 active Forward of cost 3 or less."
 *       (24-125H Tonberry &amp; Cactuar), "Choose 1 damaged Forward." (24-123H Vajradhara Wu) —
 *       needs an opposing Forward meeting every qualifier, whatever is then done to it.</li>
 *   <li>"Play 1 Card Name Lightning of cost 4 or less from your hand onto the field." (26-130H
 *       Lightning) needs a card in the AI's own hand that the play would take.</li>
 *   <li>Any other option that chooses cards needs one it may choose, on the side of the board the
 *       effect is meant for: "Choose 1 Forward in your Break Zone. Add it to your hand." with no
 *       Forward there would do nothing.</li>
 *   <li>"Cast 1 Summon of cost 7 or less from your hand without paying the cost." (8-042L Dark Fina)
 *       needs a Summon the AI would cast, and then is the one to take where only one is.</li>
 *   <li>Where only one is taken, a free play from hand comes before an option printed ahead of it that
 *       only fetches a card — "Draw 1 card." (29-102C Cecil), "Search for 1 Card Name Wakka and add it
 *       to your hand." (30-016H Lulu).</li>
 *   <li>An option that breaks a card of the AI's own for something — "Choose 1 Monster of cost 2 or
 *       less you control. Break it. Draw 1 card." (30-090C Quina) — comes after every other.</li>
 *   <li>An option that only gives up a card of the AI's own — "Select 1 Character you control. Break
 *       it." (13-111C Delita) — is taken last of all, and only to make up an exact count.</li>
 * </ul>
 * Anything else is taken at face value. Live options keep their printed order; dead ones are taken
 * only when the menu demands an exact count.
 */
final class CPUActionPicker {

    private CPUActionPicker() {}

    /** A Forward the opponent controls, as much of it as a printed target filter asks about. */
    record OpposingForward(int cost, boolean dull, boolean damaged) {}

    /**
     * What the picker needs to know about the board, seen from the AI's seat.
     *
     * @param oppForwards         the Forwards the opponent controls
     * @param oppActiveCharacters active Characters (Forwards, Backups, Monsters) the opponent controls
     * @param oppDullCharacters   dull Characters the opponent controls
     * @param oppBackups          Backups the opponent controls, active or dull
     * @param hasTarget           whether an option that chooses cards, given its text, has a card to
     *                            choose; {@code true} of one that chooses none
     * @param ownHandCanPlay      whether a "Play … from your hand" option, given its text, would
     *                            find a card in the AI's own hand
     * @param costsOwn            whether an option, given its text, would only cost the AI a card of its own
     * @param damageToWin         how many points of damage the opponent has yet to receive to lose the game
     */
    record Board(boolean oppBreakZoneEmpty, List<OpposingForward> oppForwards,
                 int oppActiveCharacters, int oppDullCharacters, int oppBackups, int oppHandSize,
                 boolean ownHandHasSummon, Predicate<String> ownHandCanPlay, Predicate<String> hasTarget,
                 Predicate<String> costsOwn, int damageToWin) {
        Board { oppForwards = List.copyOf(oppForwards); }

        /** A board on which every "Play … from your hand" option is taken at face value. */
        Board(boolean oppBreakZoneEmpty, List<OpposingForward> oppForwards, int oppActiveCharacters,
              int oppDullCharacters, int oppBackups, int oppHandSize, boolean ownHandHasSummon) {
            this(oppBreakZoneEmpty, oppForwards, oppActiveCharacters, oppDullCharacters, oppBackups,
                    oppHandSize, ownHandHasSummon, option -> true);
        }

        /** A board on which every option that chooses cards is taken to have one to choose. */
        Board(boolean oppBreakZoneEmpty, List<OpposingForward> oppForwards, int oppActiveCharacters,
              int oppDullCharacters, int oppBackups, int oppHandSize, boolean ownHandHasSummon,
              Predicate<String> ownHandCanPlay) {
            this(oppBreakZoneEmpty, oppForwards, oppActiveCharacters, oppDullCharacters, oppBackups,
                    oppHandSize, ownHandHasSummon, ownHandCanPlay, option -> true);
        }

        /** A board on which no option costs the AI a card of its own, and no damage would win it the game. */
        Board(boolean oppBreakZoneEmpty, List<OpposingForward> oppForwards, int oppActiveCharacters,
              int oppDullCharacters, int oppBackups, int oppHandSize, boolean ownHandHasSummon,
              Predicate<String> ownHandCanPlay, Predicate<String> hasTarget) {
            this(oppBreakZoneEmpty, oppForwards, oppActiveCharacters, oppDullCharacters, oppBackups,
                    oppHandSize, ownHandHasSummon, ownHandCanPlay, hasTarget, option -> false, Integer.MAX_VALUE);
        }

        int oppActiveForwards() { return (int) oppForwards.stream().filter(f -> !f.dull()).count(); }

        int oppDullForwards() { return (int) oppForwards.stream().filter(OpposingForward::dull).count(); }
    }

    /** "Choose 1 dull Forward." — group {@code kind} is Forward or Character. */
    private static final Pattern NEEDS_DULL = Pattern.compile(
            "(?i)^Choose\\b[^.]*?\\bdull\\s+(?<kind>Forward|Character)s?\\b");

    /** "Choose up to 2 Characters. Dull them …" — group {@code what} is the chosen set. */
    private static final Pattern DULLS = Pattern.compile(
            "(?i)^Choose\\b(?<what>[^.]*)\\.\\s*Dull\\s+(?:them|it)\\b");

    /**
     * "Choose 1 Backup. Put it on top of its owner's deck." — a chosen Character taken off the field.
     * Group {@code kind} is Forward, Backup or Character.
     */
    private static final Pattern REMOVES = Pattern.compile(
            "(?i)^Choose\\s+(?:up\\s+to\\s+)?\\d+\\s+(?<kind>Forward|Backup|Character)s?"
            + "(?:\\s+(?:your\\s+)?opponent\\s+controls)?\\.\\s*"
            + "(?:Put\\s+(?:it|them)\\s+(?:on\\s+top|at\\s+the\\s+bottom)\\s+of\\s+(?:its|their)\\s+owner"
            + "|Return\\s+(?:it|them)\\s+to\\s+(?:its|their)\\s+owner"
            + "|Break\\s+(?:it|them)\\b"
            + "|Remove\\s+(?:it|them)\\s+from\\s+the\\s+game)");

    /**
     * "Choose 1 active Forward of cost 3 or less. Break it." — a chosen Forward named by the
     * qualifiers a target has to meet. Groups: {@code state} (active, dull or damaged), {@code cost}
     * and {@code cmp} (less or more; absent for exactly that cost).
     */
    private static final Pattern CHOOSES_FORWARD = Pattern.compile(
            "(?i)^Choose\\s+(?:up\\s+to\\s+)?\\d+\\s+(?:(?<state>active|dull|damaged)\\s+)?Forwards?"
            + "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)(?:\\s+or\\s+(?<cmp>less|more))?)?"
            + "(?:\\s+(?:your\\s+)?opponent\\s+controls)?\\.");

    /** "Dull all the Backups opponent controls." — groups {@code verb}, {@code state} (dull or active) and {@code kind}. */
    private static final Pattern HITS_ALL = Pattern.compile(
            "(?i)^(?<verb>Dull|Freeze|Break|Return|Deal\\s+\\d+\\s+damage\\s+to)\\s+all\\s+the\\s+(?:(?<state>dull|active)\\s+)?"
            + "(?<kind>Forward|Backup|Character)s\\s+(?:your\\s+)?opponent\\s+controls\\b");

    /** "Your opponent selects 1 Forward they control. Put it into the Break Zone." (26-120L Lenna) — group {@code kind}. */
    private static final Pattern OPP_SELECTS = Pattern.compile(
            "(?i)^Your\\s+opponent\\s+selects\\s+(?:up\\s+to\\s+)?\\d+\\s+(?<kind>Forward|Backup|Character)s?\\s+they\\s+control\\b");

    /** Also "Each player discards 1 card." (8-041H Palom): with the opponent's hand empty, only the AI pays. */
    private static final Pattern OPP_DISCARDS = Pattern.compile(
            "(?i)^(?:For\\s+each\\s+[^.,]+,\\s*)?(?:Your\\s+opponent\\s+(?:(?:randomly\\s+)?discards|reveals\\s+their\\s+hand)"
            + "|Each\\s+player\\s+discards)\\b");

    private static final Pattern SUMMON_DISCOUNT = Pattern.compile(
            "(?i)\\bcost\\s+required\\s+to\\s+cast\\s+your\\s+next\\s+Summon\\s+is\\s+reduced\\b");

    /** "Play 1 Card Name Lightning of cost 4 or less from your hand onto the field." */
    private static final Pattern PLAYS_FROM_HAND = Pattern.compile("(?i)^Play\\b[^.]*\\bfrom\\s+your\\s+hand\\b");

    /** "Cast 1 Summon of cost 7 or less from your hand without paying the cost." */
    private static final Pattern CASTS_FREE = Pattern.compile(
            "(?i)^Cast\\s+1\\s+Summon\\b[^.]*\\bfrom\\s+your\\s+hand\\s+without\\s+paying\\s+the\\s+cost\\b");

    /** "Select 1 Character you control. Break it." and nothing more: a card of the AI's own for nothing. */
    private static final Pattern GIVES_UP_OWN = Pattern.compile(
            "(?i)^(?:Choose|Select)\\s+\\d+\\s+[^.]*?\\byou\\s+control\\.\\s*"
            + "(?:Break\\s+(?:it|them)|Put\\s+(?:it|them)\\s+into\\s+the\\s+Break\\s+Zone|Remove\\s+(?:it|them)\\s+from\\s+the\\s+game)[.!]?$");

    /** "Choose 1 Monster of cost 2 or less you control. Break it. Draw 1 card." (30-090C Quina): a card of the AI's own as the price. */
    private static final Pattern SELLS_OWN = Pattern.compile(
            "(?i)^(?:Choose|Select)\\s+\\d+\\s+[^.]*?\\byou\\s+control\\.\\s*"
            + "(?:Break\\s+(?:it|them)|Put\\s+(?:it|them)\\s+into\\s+the\\s+Break\\s+Zone|Remove\\s+(?:it|them)\\s+from\\s+the\\s+game)\\.\\s+\\S");

    /** An option that puts cards into the AI's hand and does nothing more. */
    private static final Pattern FETCHES = Pattern.compile(
            "(?i)^(?:Draw\\s+\\d+\\s+cards?|Search\\s+for\\s[^.]*\\badd\\s+(?:it|them)\\s+to\\s+your\\s+hand)\\.?$");

    /** "Astrius deals your opponent 1 point of damage." (24-091L) */
    private static final Pattern DAMAGES_OPPONENT = Pattern.compile("(?i)^[^.]+?\\s+deals\\s+your\\s+opponent\\s+(?<n>\\d+)\\s+points?\\s+of\\s+damage\\b");

    /** "Gain 《C》." and nothing more. */
    private static final Pattern GAINS_CRYSTALS = Pattern.compile("(?i)^Gain\\s+(?:《C》)+\\.?$");
    /** "You may pay 《C》. When you do so, …" */
    private static final Pattern SPENDS_CRYSTALS = Pattern.compile("(?i)^You\\s+may\\s+pay\\s+(?:《C》)+\\.");

    private enum Kind { NEEDS_DULL_FORWARD, NEEDS_DULL_CHARACTER, DULLS_FORWARD, DULLS_CHARACTER,
                        REMOVES_FORWARD, REMOVES_BACKUP, REMOVES_CHARACTER, CHOOSES_FORWARD,
                        OPP_DISCARDS, SUMMON_DISCOUNT, PLAYS_FROM_HAND, GIVES_UP_OWN, OTHER }

    /**
     * The options the AI takes, in the order they should resolve: one that wins the game ahead of all others.
     *
     * @param upTo when false the menu demands exactly {@code selectCount}, so dead options are
     *             taken to make up the count, those that cost the AI a card of its own last
     */
    static List<String> pick(List<String> actions, int selectCount, boolean upTo, Board board) {
        for (String a : actions) {
            Matcher damage = DAMAGES_OPPONENT.matcher(a.trim());
            if (selectCount < 1 || !damage.find() || Integer.parseInt(damage.group("n")) < board.damageToWin()) continue;
            List<String> rest = new ArrayList<>(actions);
            rest.remove(a);
            List<String> wins = new ArrayList<>(List.of(a));
            if (selectCount > 1) wins.addAll(pick(rest, selectCount - 1, upTo, board));
            return wins;
        }
        if (selectCount == 1)
            for (String a : actions)
                if (CASTS_FREE.matcher(a.trim()).find() && isLive(a, kindOf(a), board)) return new ArrayList<>(List.of(a));

        if (selectCount == 1)
            for (String a : actions) {
                if (!isLive(a, kindOf(a), board) || FETCHES.matcher(a.trim()).matches()) continue;
                if (kindOf(a) == Kind.PLAYS_FROM_HAND) return new ArrayList<>(List.of(a));
                break;
            }

        List<String> ordered = new ArrayList<>(actions.size());
        for (String a : actions) if (removesFromOpponentBreakZone(a) && !board.oppBreakZoneEmpty()) ordered.add(a);
        // Crystals to spend now come ahead of more of them (26-074C Tama).
        boolean spends = actions.stream().anyMatch(a -> SPENDS_CRYSTALS.matcher(a.trim()).find() && isLive(a, kindOf(a), board));
        for (boolean gains : new boolean[] { false, true })
            for (String a : actions)
                if (!removesFromOpponentBreakZone(a) && !sellsOwn(a) && gains == (spends && GAINS_CRYSTALS.matcher(a.trim()).matches())) ordered.add(a);
        for (String a : actions) if (!removesFromOpponentBreakZone(a) && sellsOwn(a)) ordered.add(a);

        // By place rather than by wording: 20-003H Ifrit prints one option twice, and may take both.
        List<String> chosen = new ArrayList<>();
        boolean[]    taken  = new boolean[ordered.size()];
        for (int i = 0; i < taken.length && chosen.size() < selectCount; i++) {
            String a = ordered.get(i);
            if (!isLive(a, kindOf(a), board)) continue;
            chosen.add(a);
            taken[i] = true;
        }
        if (!upTo)
            for (boolean givingUp : new boolean[] { false, true })
                for (int i = 0; i < taken.length && chosen.size() < selectCount; i++) {
                    String a = ordered.get(i);
                    if (taken[i] || (kindOf(a) == Kind.GIVES_UP_OWN || board.costsOwn().test(a.trim())) != givingUp) continue;
                    chosen.add(a);
                    taken[i] = true;
                }
        return chosen;
    }

    /** Whether any of {@code actions} has something to do on {@code board}. */
    static boolean anyLive(List<String> actions, Board board) { return actions.stream().anyMatch(a -> isLive(a, kindOf(a), board)); }

    private static boolean isLive(String action, Kind k, Board board) {
        if (!board.hasTarget().test(action.trim())) return false;
        return switch (k) {
            case CHOOSES_FORWARD      -> {
                Matcher m = CHOOSES_FORWARD.matcher(action.trim());
                if (!m.find()) yield false;
                String state = m.group("state"), cost = m.group("cost"), cmp = m.group("cmp");
                yield board.oppForwards().stream().anyMatch(f -> meets(f, state, cost, cmp));
            }
            case NEEDS_DULL_FORWARD   -> board.oppDullForwards() > 0;
            case NEEDS_DULL_CHARACTER -> board.oppDullCharacters() > 0;
            case DULLS_FORWARD        -> board.oppActiveForwards() > 0;
            case DULLS_CHARACTER      -> board.oppActiveCharacters() > 0;
            case REMOVES_FORWARD      -> board.oppActiveForwards() + board.oppDullForwards() > 0;
            case REMOVES_BACKUP       -> board.oppBackups() > 0;
            case REMOVES_CHARACTER    -> board.oppActiveCharacters() + board.oppDullCharacters() > 0;
            case OPP_DISCARDS         -> board.oppHandSize() > 0;
            case SUMMON_DISCOUNT      -> board.ownHandHasSummon();
            case PLAYS_FROM_HAND      -> board.ownHandCanPlay().test(action.trim());
            case GIVES_UP_OWN         -> false;
            case OTHER                -> true;
        };
    }

    /** Whether {@code f} meets a {@link #CHOOSES_FORWARD} filter's qualifiers; a null one asks nothing. */
    private static boolean meets(OpposingForward f, String state, String cost, String cmp) {
        if (state != null) {
            String s = state.toLowerCase(Locale.ROOT);
            if (s.equals("active") && f.dull())   return false;
            if (s.equals("dull") && !f.dull())    return false;
            if (s.equals("damaged") && !f.damaged()) return false;
        }
        if (cost != null) {
            int c = Integer.parseInt(cost);
            if (cmp == null ? f.cost() != c
                    : cmp.equalsIgnoreCase("less") ? f.cost() > c : f.cost() < c) return false;
        }
        return true;
    }

    private static Kind kindOf(String action) {
        String a = action.trim();
        // About the AI's own hand rather than a target, so ahead of the own-side shortcut below: a
        // play whose cost is counted ("… equal to the number of Job X you control") is still a play.
        if (PLAYS_FROM_HAND.matcher(a).find()) return Kind.PLAYS_FROM_HAND;
        if (GIVES_UP_OWN.matcher(a).matches()) return Kind.GIVES_UP_OWN;
        // Likewise a discard counted by what the AI controls: it is the opponent's hand that has to hold a card.
        if (OPP_DISCARDS.matcher(a).find())    return Kind.OPP_DISCARDS;
        // Options aimed at the AI's own side are not about opposing targets; take them at face value. What is
        // only counted there is another matter: 23-107L Frimelda's "it loses 2000 power for each different
        // Element among Characters you control" is aimed at the opponent's.
        if (a.toLowerCase(Locale.ROOT).split("\\.", 2)[0].contains("you control")) return Kind.OTHER;
        // So are the ones that only help what they choose (17-138S Rosa's "Choose 1 Forward. Activate
        // it."): Board.hasTarget has already asked for a card of the AI's own to aim them at.
        if (ActionResolver.chooseEffectBenefitsTarget(a)) return Kind.OTHER;
        Matcher m = OPP_SELECTS.matcher(a);
        if (m.find())
            return switch (m.group("kind").toLowerCase(Locale.ROOT)) {
                case "forward" -> Kind.REMOVES_FORWARD;
                case "backup"  -> Kind.REMOVES_BACKUP;
                default        -> Kind.REMOVES_CHARACTER;
            };
        m = NEEDS_DULL.matcher(a);
        if (m.find())
            return m.group("kind").equalsIgnoreCase("Forward") ? Kind.NEEDS_DULL_FORWARD : Kind.NEEDS_DULL_CHARACTER;
        m = DULLS.matcher(a);
        if (m.find()) {
            String what = m.group("what").toLowerCase(Locale.ROOT);
            if (what.contains("character")) return Kind.DULLS_CHARACTER;
            if (what.contains("forward"))   return Kind.DULLS_FORWARD;
            return Kind.OTHER;
        }
        m = REMOVES.matcher(a);
        if (m.find())
            return switch (m.group("kind").toLowerCase(Locale.ROOT)) {
                case "forward" -> Kind.REMOVES_FORWARD;
                case "backup"  -> Kind.REMOVES_BACKUP;
                default        -> Kind.REMOVES_CHARACTER;
            };
        if (CHOOSES_FORWARD.matcher(a).find()) return Kind.CHOOSES_FORWARD;
        m = HITS_ALL.matcher(a);
        if (m.find()) return kindHitting(m);
        if (SUMMON_DISCOUNT.matcher(a).find()) return Kind.SUMMON_DISCOUNT;
        return Kind.OTHER;
    }

    /** What has to be on the opponent's side for a matched {@link #HITS_ALL} option to do anything. */
    private static Kind kindHitting(Matcher m) {
        String kind = m.group("kind").toLowerCase(Locale.ROOT);
        if (kind.equals("backup")) return Kind.REMOVES_BACKUP;
        boolean forwards = kind.equals("forward");
        if ("dull".equalsIgnoreCase(m.group("state")))
            return forwards ? Kind.NEEDS_DULL_FORWARD : Kind.NEEDS_DULL_CHARACTER;
        if ("active".equalsIgnoreCase(m.group("state")) || m.group("verb").equalsIgnoreCase("Dull"))
            return forwards ? Kind.DULLS_FORWARD : Kind.DULLS_CHARACTER;
        return forwards ? Kind.REMOVES_FORWARD : Kind.REMOVES_CHARACTER;
    }

    /** Whether {@code action} breaks a card of the AI's own for something in return. */
    private static boolean sellsOwn(String action) { return SELLS_OWN.matcher(action.trim()).find(); }

    /** Whether {@code action} removes cards from a Break Zone the opponent's cards can be in. */
    static boolean removesFromOpponentBreakZone(String action) {
        String a = action.toLowerCase(Locale.ROOT);
        if (!a.contains("break zone") || !a.contains("remove")) return false;
        return a.contains("either player") || a.contains("any player") || a.contains("opponent");
    }
}
