package shufflingway;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Parsed "You can only use this ability if you control [X]" restriction on an action ability.
 *
 * <p>Two modes:
 * <ul>
 *   <li><b>Named mode</b> ({@link #isNamedMode()}): every card name in {@link #requiredCardNames}
 *       must be present on the controlling player's field.</li>
 *   <li><b>Count mode</b>: at least {@link #minCount} field cards that satisfy all of the
 *       optional {@link #element}, {@link #job}, {@link #category}, {@link #cardType},
 *       {@link #minPower} and {@link #maxCost} filters must be present.  When {@link #exactCount} is {@code true}
 *       the count must be exactly {@link #minCount}, not "or more".  {@link #orCardNames} lists
 *       card-name alternatives that each individual card may satisfy instead of the job/element
 *       filters (e.g. "Job Samurai or Card Name Samurai").</li>
 *   <li><b>Crystal mode</b>: {@link #requiresCrystal} is {@code true} — condition is met when
 *       the controlling player has at least 1 Crystal, or, with {@link #exactCount} set, exactly
 *       {@link #minCount} of them ({@link #forNoCrystal()}).</li>
 *   <li><b>Named-state mode</b>: {@link #stateCardName} is non-null — condition is met when the
 *       named card is on the controlling player's field in the state {@link #namedState} gives
 *       (dull, active, or attacking).</li>
 *   <li><b>Damage-zone mode</b> ({@link #isDamageZoneMode()}): every name in
 *       {@link #damageZoneCardNames} is matched by a different card in the controlling player's
 *       Damage Zone ({@link #forDamageZoneCardNames}).</li>
 *   <li><b>Zone-count mode</b> ({@link #isZoneCountMode()}): a count read off a zone rather than
 *       the field reaches {@link ZoneCount#min} — the cards the controlling player owns removed from
 *       the game ({@link #forOwnRemovedFromGame}), or either player's damage
 *       ({@link #forEitherPlayerDamage}).</li>
 * </ul>
 */
public record ControlCondition(
        List<String> requiredCardNames, // named mode: must be present on controlling player's field
        int          minCount,          // count mode: minimum matching cards (1 = "a/an")
        boolean      exactCount,        // true = exactly minCount ("only N"), not "N or more"
        String       cardType,          // null | "Forward" | "Monster" | "Backup" | "Character"
        String       element,           // null or element name the card must have (e.g. "Fire")
        String       job,               // null or job name (e.g. "Scion of the Seventh Dawn")
        String       category,          // null or category name (e.g. "DFF")
        int          minPower,          // 0 = no power filter; > 0 = card power must be ≥ this
        List<String> orCardNames,       // per-card OR alternative: also matches if name is in this list
        boolean      anyOf,             // named mode: true = ANY required name suffices; false = ALL required
        String       excludeElement,    // null or element name the card must NOT have (e.g. "Ice")
        String       stateCardName,     // non-null: the named card must be on the field in namedState
        boolean      requiresCrystal,   // true: condition requires the player to have ≥1 Crystal
        boolean      allHave,           // true: ALL controlled cards of cardType must satisfy element/job (not "N or more")
        boolean      opponentControls,  // true: check opponent's field instead of activating player's field
        int          minCost,           // 0 = no cost filter; > 0 = card cost must be ≥ this
        List<ControlCondition> orAlternatives, // per-card OR filters; a card counts if it matches ANY
        boolean      bothFields,        // true: count across BOTH players' fields ("neither player controls…")
        int          maxCost,           // 0 = no cost ceiling; > 0 = card cost must be <= this
        NamedCardState namedState,      // which state stateCardName must be in; DULL when unset
        List<ControlCondition> andConditions, // whole-condition AND: every one must hold, each on its own card
        List<String> damageZoneCardNames, // damage-zone mode: each name on a different card in the Damage Zone
        ZoneCount    zoneCount          // zone-count mode: non-null = a count read off a zone, not the field
) {
    /** The state a named card has to be in for a named-state condition to hold. */
    public enum NamedCardState { DULL, ACTIVE, ATTACKING }

    /** What a {@link ZoneCount} counts. */
    public enum Zone {
        /** The cards the controlling player owns that are removed from the game, Warp zone included. */
        OWN_REMOVED_FROM_GAME,
        /** The points of damage received by whichever player has received more. */
        EITHER_PLAYER_DAMAGE,
        /** The cards in the controlling player's Break Zone. */
        OWN_BREAK_ZONE,
        /** The different Elements among the cards in the controlling player's Break Zone. */
        OWN_BREAK_ZONE_ELEMENTS
    }

    /**
     * A condition met when the count of {@code zone} is at least {@code min}.
     *
     * @param job     a bar-separated Job filter the counted cards must meet ("Eikon|Dominant"), or
     *                {@code null}; read only for the cards removed from the game
     * @param element the Element the counted cards must be, or {@code null}; read only for the cards
     *                in the Break Zone, as is {@code type}
     * @param type    the card type they must be ("Summon"), or {@code null} for any card
     */
    public record ZoneCount(Zone zone, int min, String job, String element, String type) {
        public ZoneCount(Zone zone, int min, String job) { this(zone, min, job, null, null); }
    }

    public ControlCondition {
        requiredCardNames   = List.copyOf(requiredCardNames);
        orCardNames         = List.copyOf(orCardNames);
        orAlternatives      = List.copyOf(orAlternatives);
        andConditions       = List.copyOf(andConditions);
        damageZoneCardNames = List.copyOf(damageZoneCardNames);
        // Dull was the only named-state wording the parser read before the other two were added,
        // so it is the default the older constructors keep getting without spelling it out.
        if (namedState == null) namedState = NamedCardState.DULL;
    }

    /**
     * A condition on one named card's state — "If Trey is active, …", "If Trey is dull, …",
     * "If Queen is attacking, …".
     *
     * <p>Read against the field rather than against the printing card, like every other condition
     * here: the name is looked up on the controlling player's side, so a second copy of the card in
     * the right state satisfies it. Every printing in the corpus names its own carrier, which makes
     * that indistinguishable from asking the carrier directly until two copies are out at once.
     */
    public static ControlCondition forNamedCardState(String cardName, NamedCardState state) {
        return new ControlCondition(List.of(), 0, false, null, null, null, null, 0,
                List.of(), false, null, cardName, false, false, false, 0, List.of(), false, 0, state);
    }

    /**
     * A condition met only when every one of {@code parts} is — "If you control a Job Chocobo or
     * Card Name Chocobo <b>and</b> a Job Moogle or Card Name Moogle" (14-047R Choco/Mog), "a Job
     * Father and a Job Mother" (7-062R Hope).
     *
     * <p>Distinct from {@link #orAlternatives}, which is a disjunction <em>within</em> one card:
     * these each want a card of their own, so one Character that is both a Chocobo and a Moogle
     * does not satisfy both halves.
     */
    public static ControlCondition forAll(List<ControlCondition> parts) {
        return new ControlCondition(List.of(), 0, false, null, null, null, null, 0,
                List.of(), false, null, null, false, false, false, 0, List.of(), false, 0, null,
                List.copyOf(parts));
    }

    /**
     * "If you have at least 1 Card Name A, 1 Card Name B, … among N different cards in your Damage
     * Zone" (PR-085 Clan Gully). Met when the Damage Zone can supply a different card for each
     * name. A card counts under its printed name or any "is also Card Name" alias, but only once:
     * a Clan Gully in the zone, which is all four names, still covers just one of them.
     */
    public static ControlCondition forDamageZoneCardNames(List<String> names) {
        return new ControlCondition(List.of(), 0, false, null, null, null, null, 0,
                List.of(), false, null, null, false, false, false, 0, List.of(), false, 0, null,
                List.of(), names);
    }

    /**
     * "If any cards you own are removed from the game" (30-094R Midgardsormr), "If 10 or more cards
     * you own are …" (30-052R Ardbert), "If any Job Eikon or Job Dominant you own are …" (24-006C
     * Clive). Counts the controlling player's own removed cards, Warp zone included; the opponent
     * filling theirs does not count.
     *
     * @param jobFilter bar-separated Jobs a counted card must have one of, or {@code null} for any card
     */
    public static ControlCondition forOwnRemovedFromGame(int min, String jobFilter) {
        return forZoneCount(new ZoneCount(Zone.OWN_REMOVED_FROM_GAME, min, jobFilter));
    }

    /** "If either player has received N points of damage or more" — 30-020R Omega. */
    public static ControlCondition forEitherPlayerDamage(int min) {
        return forZoneCount(new ZoneCount(Zone.EITHER_PLAYER_DAMAGE, min, null));
    }

    /**
     * "If you have N or more [Element] [type]s in your Break Zone" — 14-090R Ramuh, Lord of Levin's
     * Lightning Summons, 12-014R Bahamut's Fire ones. {@code null} for an Element or type not named.
     */
    public static ControlCondition forOwnBreakZone(int min, String element, String type) {
        return forZoneCount(new ZoneCount(Zone.OWN_BREAK_ZONE, min, null, element, type));
    }

    /** "If you have N or more different Elements among cards in your Break Zone" — 14-023L Gilgamesh (FFBE). */
    public static ControlCondition forOwnBreakZoneElements(int min) {
        return forZoneCount(new ZoneCount(Zone.OWN_BREAK_ZONE_ELEMENTS, min, null));
    }

    private static ControlCondition forZoneCount(ZoneCount zoneCount) {
        return new ControlCondition(List.of(), 0, false, null, null, null, null, 0,
                List.of(), false, null, null, false, false, false, 0, List.of(), false, 0, null,
                List.of(), List.of(), zoneCount);
    }

    /** Compatibility constructor preserving the prior 22-arg signature; defaults {@code zoneCount} to {@code null}. */
    public ControlCondition(List<String> requiredCardNames, int minCount, boolean exactCount,
            String cardType, String element, String job, String category, int minPower,
            List<String> orCardNames, boolean anyOf, String excludeElement, String stateCardName,
            boolean requiresCrystal, boolean allHave, boolean opponentControls, int minCost,
            List<ControlCondition> orAlternatives, boolean bothFields, int maxCost,
            NamedCardState namedState, List<ControlCondition> andConditions,
            List<String> damageZoneCardNames) {
        this(requiredCardNames, minCount, exactCount, cardType, element, job, category, minPower,
                orCardNames, anyOf, excludeElement, stateCardName, requiresCrystal, allHave,
                opponentControls, minCost, orAlternatives, bothFields, maxCost, namedState,
                andConditions, damageZoneCardNames, null);
    }

    /** Compatibility constructor preserving the prior 21-arg signature; defaults {@code damageZoneCardNames} to empty. */
    public ControlCondition(List<String> requiredCardNames, int minCount, boolean exactCount,
            String cardType, String element, String job, String category, int minPower,
            List<String> orCardNames, boolean anyOf, String excludeElement, String stateCardName,
            boolean requiresCrystal, boolean allHave, boolean opponentControls, int minCost,
            List<ControlCondition> orAlternatives, boolean bothFields, int maxCost,
            NamedCardState namedState, List<ControlCondition> andConditions) {
        this(requiredCardNames, minCount, exactCount, cardType, element, job, category, minPower,
                orCardNames, anyOf, excludeElement, stateCardName, requiresCrystal, allHave,
                opponentControls, minCost, orAlternatives, bothFields, maxCost, namedState,
                andConditions, List.of());
    }

    /** Compatibility constructor preserving the prior 20-arg signature; defaults {@code andConditions} to empty. */
    public ControlCondition(List<String> requiredCardNames, int minCount, boolean exactCount,
            String cardType, String element, String job, String category, int minPower,
            List<String> orCardNames, boolean anyOf, String excludeElement, String stateCardName,
            boolean requiresCrystal, boolean allHave, boolean opponentControls, int minCost,
            List<ControlCondition> orAlternatives, boolean bothFields, int maxCost,
            NamedCardState namedState) {
        this(requiredCardNames, minCount, exactCount, cardType, element, job, category, minPower,
                orCardNames, anyOf, excludeElement, stateCardName, requiresCrystal, allHave,
                opponentControls, minCost, orAlternatives, bothFields, maxCost, namedState,
                List.of());
    }

    /** Compatibility constructor preserving the prior 16-arg signature; defaults {@code orAlternatives} to empty. */
    public ControlCondition(List<String> requiredCardNames, int minCount, boolean exactCount,
            String cardType, String element, String job, String category, int minPower,
            List<String> orCardNames, boolean anyOf, String excludeElement, String stateCardName,
            boolean requiresCrystal, boolean allHave, boolean opponentControls, int minCost) {
        this(requiredCardNames, minCount, exactCount, cardType, element, job, category, minPower,
                orCardNames, anyOf, excludeElement, stateCardName, requiresCrystal, allHave,
                opponentControls, minCost, List.of(), false);
    }

    /**
     * Compatibility constructor preserving the prior 19-arg canonical form; defaults
     * {@code maxCost} to 0 (no ceiling). Only Garland 17-004C prints one, so every other caller
     * keeps the shorter form.
     */
    public ControlCondition(List<String> requiredCardNames, int minCount, boolean exactCount,
            String cardType, String element, String job, String category, int minPower,
            List<String> orCardNames, boolean anyOf, String excludeElement, String stateCardName,
            boolean requiresCrystal, boolean allHave, boolean opponentControls, int minCost,
            List<ControlCondition> orAlternatives, boolean bothFields) {
        this(requiredCardNames, minCount, exactCount, cardType, element, job, category, minPower,
                orCardNames, anyOf, excludeElement, stateCardName, requiresCrystal, allHave,
                opponentControls, minCost, orAlternatives, bothFields, 0, null);
    }

    /**
     * Count-mode condition whose members may satisfy any one of {@code alternatives} — the
     * "N or more X and/or Y" wording (Hien 17-016L: "5 or more Fire Characters and/or Category XIV
     * Characters"). It is a union over a single pool, so a card matching several alternatives is
     * still only counted once.
     */
    public static ControlCondition forAnyOfFilters(int minCount, List<ControlCondition> alternatives) {
        return new ControlCondition(List.of(), minCount, false, null, null, null, null, 0,
                List.of(), false, null, null, false, false, false, 0, alternatives, false);
    }

    /**
     * "Neither player controls [type]" — exactly zero of {@code cardType} across both fields.
     *
     * <p>Distinct from a plain exact-zero condition, which only inspects one player's field:
     * {@link #opponentControls} chooses a side, and this condition has to hold on both at once.
     */
    public static ControlCondition forNeitherPlayerControls(String cardType) {
        return new ControlCondition(List.of(), 0, true, cardType, null, null, null, 0,
                List.of(), false, null, null, false, false, false, 0, List.of(), true);
    }

    /** Compatibility constructor preserving the prior 15-arg signature; defaults {@code minCost} to 0. */
    public ControlCondition(List<String> requiredCardNames, int minCount, boolean exactCount,
            String cardType, String element, String job, String category, int minPower,
            List<String> orCardNames, boolean anyOf, String excludeElement, String stateCardName,
            boolean requiresCrystal, boolean allHave, boolean opponentControls) {
        this(requiredCardNames, minCount, exactCount, cardType, element, job, category, minPower,
                orCardNames, anyOf, excludeElement, stateCardName, requiresCrystal, allHave,
                opponentControls, 0);
    }

    /** Convenience constructor without {@code opponentControls}; defaults it to {@code false}. */
    public ControlCondition(List<String> requiredCardNames, int minCount, boolean exactCount,
            String cardType, String element, String job, String category, int minPower,
            List<String> orCardNames, boolean anyOf, String excludeElement, String stateCardName,
            boolean requiresCrystal, boolean allHave) {
        this(requiredCardNames, minCount, exactCount, cardType, element, job, category, minPower,
                orCardNames, anyOf, excludeElement, stateCardName, requiresCrystal, allHave, false);
    }

    /** Convenience constructor without {@code allHave} or {@code opponentControls}; defaults both to {@code false}. */
    public ControlCondition(List<String> requiredCardNames, int minCount, boolean exactCount,
            String cardType, String element, String job, String category, int minPower,
            List<String> orCardNames, boolean anyOf, String excludeElement, String stateCardName,
            boolean requiresCrystal) {
        this(requiredCardNames, minCount, exactCount, cardType, element, job, category, minPower,
                orCardNames, anyOf, excludeElement, stateCardName, requiresCrystal, false, false);
    }

    /** Convenience constructor without {@code requiresCrystal}, {@code allHave}, or {@code opponentControls}. */
    public ControlCondition(List<String> requiredCardNames, int minCount, boolean exactCount,
            String cardType, String element, String job, String category, int minPower,
            List<String> orCardNames, boolean anyOf, String excludeElement, String stateCardName) {
        this(requiredCardNames, minCount, exactCount, cardType, element, job, category, minPower,
                orCardNames, anyOf, excludeElement, stateCardName, false, false, false);
    }

    /** Convenience constructor without {@code stateCardName}, {@code requiresCrystal}, {@code allHave}, or {@code opponentControls}. */
    public ControlCondition(List<String> requiredCardNames, int minCount, boolean exactCount,
            String cardType, String element, String job, String category, int minPower,
            List<String> orCardNames, boolean anyOf, String excludeElement) {
        this(requiredCardNames, minCount, exactCount, cardType, element, job, category, minPower,
                orCardNames, anyOf, excludeElement, null, false, false, false);
    }

    /** Convenience constructor without {@code excludeElement}, {@code stateCardName}, {@code requiresCrystal}, or {@code allHave}. */
    public ControlCondition(List<String> requiredCardNames, int minCount, boolean exactCount,
            String cardType, String element, String job, String category, int minPower,
            List<String> orCardNames, boolean anyOf) {
        this(requiredCardNames, minCount, exactCount, cardType, element, job, category, minPower,
                orCardNames, anyOf, null, null, false, false, false);
    }

    /** Convenience constructor preserving the prior 9-arg signature; defaults {@code anyOf} to {@code false} (AND semantics). */
    public ControlCondition(List<String> requiredCardNames, int minCount, boolean exactCount,
            String cardType, String element, String job, String category, int minPower,
            List<String> orCardNames) {
        this(requiredCardNames, minCount, exactCount, cardType, element, job, category, minPower,
                orCardNames, false, null, null, false, false, false);
    }

    /** Factory method for a crystal condition. */
    public static ControlCondition forCrystal() {
        return new ControlCondition(List.of(), 0, false, null, null, null, null, 0,
                List.of(), false, null, null, true, false, false);
    }

    /**
     * "If you don't have any 《C》" — PR-171 Warrior of Light. Crystal mode with an exact count of
     * zero, the same spelling {@link #forNeitherPlayerControls} uses for "none".
     */
    public static ControlCondition forNoCrystal() {
        return new ControlCondition(List.of(), 0, true, null, null, null, null, 0,
                List.of(), false, null, null, true, false, false);
    }

    /**
     * Factory method for an all-have condition: ALL controlled cards of {@code cardType} must
     * satisfy the given {@code element} and/or {@code jobFilter}.
     */
    public static ControlCondition forAllHave(String cardType, String element, String jobFilter) {
        return new ControlCondition(List.of(), 0, false, cardType, element, jobFilter, null, 0,
                List.of(), false, null, null, false, true, false);
    }

    /** Factory method for an opponent-controls condition. */
    public static ControlCondition forOpponentCount(int count, String cardType) {
        return new ControlCondition(List.of(), count, false, cardType, null, null, null, 0,
                List.of(), false, null, null, false, false, true);
    }

    /** Returns {@code true} when this condition checks for specific named cards rather than a count. */
    public boolean isNamedMode() { return !requiredCardNames.isEmpty(); }

    /**
     * Whether {@link #orCardNames} is the whole filter — "2 or more Card Name WRO Member" (3-084C) —
     * rather than an alternative to a Job or a type.
     */
    public boolean countsNamesOnly() {
        return !orCardNames.isEmpty() && cardType == null && element == null && job == null && category == null
                && excludeElement == null && minPower == 0 && minCost == 0 && maxCost == 0;
    }

    /** Returns {@code true} when this condition reads the Damage Zone rather than the field. */
    public boolean isDamageZoneMode() { return !damageZoneCardNames.isEmpty(); }

    /** Returns {@code true} when this condition is a count read off a zone ({@link #zoneCount}). */
    public boolean isZoneCountMode() { return zoneCount != null; }

    /**
     * Whether this condition, or any part it is built from, asks about a card's power — "a Forward
     * of power 9000 or more". Power moves with the boosts such a condition can switch on, so a
     * boost gated on one is settled together with the others rather than read on its own
     * ({@code MainWindow.settledPowerGates}).
     */
    public boolean readsPower() {
        if (minPower > 0) return true;
        for (ControlCondition alt : orAlternatives) if (alt.readsPower()) return true;
        for (ControlCondition part : andConditions) if (part.readsPower()) return true;
        return false;
    }

    @Override
    public String toString() {
        if (isDamageZoneMode()) return "damageZone(" + String.join(" & ", damageZoneCardNames) + ")";
        if (isZoneCountMode())
            return switch (zoneCount.zone()) {
                case OWN_REMOVED_FROM_GAME -> "ownRfg>=" + zoneCount.min()
                        + (zoneCount.job() != null ? " job=" + zoneCount.job() : "");
                case EITHER_PLAYER_DAMAGE  -> "eitherDmg>=" + zoneCount.min();
                case OWN_BREAK_ZONE        -> "ownBz>=" + zoneCount.min()
                        + (zoneCount.element() != null ? " " + zoneCount.element() : "")
                        + (zoneCount.type() != null ? " " + zoneCount.type() : "");
                case OWN_BREAK_ZONE_ELEMENTS -> "ownBzElems>=" + zoneCount.min();
            };
        if (!andConditions.isEmpty())
            return andConditions.stream().map(ControlCondition::toString)
                    .collect(Collectors.joining(" & "));
        if (requiresCrystal) return exactCount ? "crystals=" + minCount : "hasCrystal";
        if (isNamedMode()) return String.join(anyOf ? " | " : " & ", requiredCardNames);
        if (allHave) {
            StringBuilder ah = new StringBuilder("allHave(").append(cardType != null ? cardType : "any");
            if (element != null) ah.append(" elem=").append(element);
            if (job     != null) ah.append(" job=").append(job);
            return ah.append(')').toString();
        }
        StringBuilder sb = new StringBuilder();
        if (opponentControls) sb.append("opp:");
        if (exactCount) sb.append('=');
        sb.append(minCount).append('+');
        if (element        != null) sb.append(' ').append(element);
        if (job            != null) sb.append(' ').append(job);
        if (category       != null) sb.append(' ').append(category);
        if (minPower        > 0   ) sb.append(" pow>=").append(minPower);
        if (minCost         > 0   ) sb.append(" cost>=").append(minCost);
        if (maxCost         > 0   ) sb.append(" cost<=").append(maxCost);
        if (cardType       != null) sb.append(' ').append(cardType);
        if (excludeElement != null) sb.append(" !").append(excludeElement);
        if (!orCardNames.isEmpty()) sb.append('/').append(String.join("|", orCardNames));
        if (!orAlternatives.isEmpty()) sb.append(" any(").append(orAlternatives.stream()
                .map(ControlCondition::toString).collect(Collectors.joining(" | "))).append(')');
        if (stateCardName  != null) sb.append(' ').append(namedState.name().toLowerCase(Locale.ROOT))
                                      .append(':').append(stateCardName);
        return sb.toString();
    }
}
