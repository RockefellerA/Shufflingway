package shufflingway;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure static predicates used throughout the targeting and payment systems. */
public final class CardFilters {
    private CardFilters() {}

    /** "Category X [type]" in the discard-type vocabulary; groups: category, base type. */
    private static final Pattern DISCARD_CATEGORY_TYPE =
            Pattern.compile("(?i)^Category\\s+(\\S+)\\s+(\\w+?)s?$");

    // -------------------------------------------------------------------------
    // Card-type matching
    // -------------------------------------------------------------------------

    public static boolean matchesAltBzType(CardData c, String type) {
        return switch (type.toLowerCase(java.util.Locale.ROOT)) {
            case "forward"  -> c.isForward();
            case "backup"   -> c.isBackup();
            case "monster"  -> c.isMonster() || c.alsoCountsAsMonster();
            default         -> !c.isSummon(); // "Character" and empty = any non-Summon
        };
    }

    public static boolean matchesDiscardType(CardData c, String cardType) {
        // "Category VII Character" (25-003C AVALANCHE Member): a category gate on a base type.
        // Read here so every discard path — the picker, the eligibility check and the AI — agrees.
        Matcher cat = DISCARD_CATEGORY_TYPE.matcher(cardType);
        if (cat.matches())
            return meetsCategoryFilter(c, cat.group(1)) && matchesDiscardType(c, cat.group(2));
        // "Summon or Job Eikon" (29-095H Ramuh): any one alternative will do.
        String[] alternatives = cardType.split("(?i)\\s+or\\s+");
        if (alternatives.length > 1) {
            for (String alt : alternatives) if (matchesDiscardType(c, alt.trim())) return true;
            return false;
        }
        if (cardType.regionMatches(true, 0, "Job ", 0, 4))
            return meetsJobFilter(c, cardType.substring(4).trim());
        return switch (cardType.toLowerCase()) {
            case "summon"    -> c.isSummon();
            case "forward"   -> c.isForward();
            case "backup"    -> c.isBackup();
            case "monster"   -> c.isMonster() || c.alsoCountsAsMonster();
            case "character" -> !c.isSummon();
            // Explicit rather than left to the default: Tifa 26-076H's S-cost substitution names
            // "1 card" and means exactly that, so the widest filter is one a reader can find.
            case "card"      -> true;
            default          -> true;
        };
    }

    public static String discardTypeKey(CardData c) {
        if (c.isSummon())  return "summon";
        if (c.isForward()) return "forward";
        if (c.isBackup())  return "backup";
        if (c.isMonster()) return "monster";
        return "other";
    }

    // -------------------------------------------------------------------------
    // Cost / power constraints
    // -------------------------------------------------------------------------

    public static boolean meetsCostConstraint(int cardCost, int costVal, String costCmp) {
        if (costVal < 0) return true;
        if (costCmp == null) return cardCost == costVal;
        // "or_N[,M,…]" encodes a multi-value exact filter: cost == costVal OR cost == any listed value
        if (costCmp.startsWith("or_")) {
            if (cardCost == costVal) return true;
            for (String v : costCmp.substring(3).split(",")) {
                if (v.isEmpty()) continue;
                if (cardCost == Integer.parseInt(v.trim())) return true;
            }
            return false;
        }
        return switch (costCmp.toLowerCase()) {
            case "less" -> cardCost <= costVal;
            case "more" -> cardCost >= costVal;
            default     -> cardCost == costVal;
        };
    }

    /**
     * Renders {@code costVal}/{@code costCmp} as a human-readable filter suffix, e.g.
     * " of cost 3", " of cost 3 or less", " of cost 2 or 7", " of cost 2, 3, 5 or 7".
     * Returns {@code ""} when {@code costVal < 0}.
     */
    public static String formatCostFilterLabel(int costVal, String costCmp) {
        if (costVal < 0) return "";
        if (costCmp == null) return " of cost " + costVal;
        if (costCmp.startsWith("or_")) {
            String[] parts = costCmp.substring(3).split(",");
            StringBuilder sb = new StringBuilder(" of cost ").append(costVal);
            for (int i = 0; i < parts.length - 1; i++) sb.append(", ").append(parts[i].trim());
            sb.append(" or ").append(parts[parts.length - 1].trim());
            return sb.toString();
        }
        return " of cost " + costVal + " or " + costCmp;
    }

    public static boolean meetsPowerConstraint(int cardPower, int powerVal, String powerCmp) {
        if (powerVal < 0) return true;
        if (powerCmp == null)             return cardPower == powerVal;
        return switch (powerCmp.toLowerCase()) {
            case "less" -> cardPower <= powerVal;
            case "more" -> cardPower >= powerVal;
            default     -> cardPower == powerVal;
        };
    }

    // -------------------------------------------------------------------------
    // Card-attribute filters
    // -------------------------------------------------------------------------

    /** Returns {@code true} if the card's job matches any job in the bar-separated {@code jobFilter}, or if the filter is {@code null}. */
    public static boolean meetsJobFilter(CardData card, String jobFilter) {
        if (jobFilter == null) return true;
        if (card.hasAllJobs()) return true;
        for (String j : jobFilter.split("\\|")) {
            if (card.hasJob(j.trim())) return true;
        }
        return false;
    }

    /**
     * Like {@link #meetsJobFilter(CardData, String)}, but for a card whose Jobs on the board may not be
     * the printed ones — stripped (Exdeath 3-100L), gained (2-087R Hashmal, 3-065L Bartz) or replaced
     * (2-138L Yuna). {@code jobsNow} is {@code MainWindow#jobsNow}: {@code null} for the printed ones,
     * otherwise all it has, in lower case.
     *
     * <p>The board holds that fact, not the card, so the caller supplies it. This is the same
     * arrangement {@link FieldPowerGrant#appliesToCard(CardData, Set, Set)} makes
     * for a trait filter: what the card is printed with is not what it currently has, and only
     * the caller can tell the two apart.
     *
     * <p>A null filter is "any Job, or none", which a card with no Jobs left still answers.
     */
    public static boolean meetsJobFilter(CardData card, String jobFilter, Set<String> jobsNow) {
        if (jobsNow == null || jobFilter == null) return meetsJobFilter(card, jobFilter);
        for (String j : jobFilter.split("\\|")) if (jobsNow.contains(j.trim().toLowerCase(Locale.ROOT))) return true;
        return false;
    }

    /**
     * Like {@link #meetsJobFilter(CardData, String)}, but also considers {@code extraJob} as an
     * additional job the card has (e.g., granted permanently at runtime).
     */
    public static boolean meetsJobFilter(CardData card, String jobFilter, String extraJob) {
        if (meetsJobFilter(card, jobFilter)) return true;
        if (extraJob == null || jobFilter == null) return false;
        for (String j : jobFilter.split("\\|"))
            if (extraJob.equalsIgnoreCase(j.trim())) return true;
        return false;
    }

    /**
     * Like {@link #meetsJobFilter(CardData, String)}, but also matches when the card has
     * "has the Jobs of the Forwards you control" and any Forward in {@code controlledForwards}
     * carries the required job.
     */
    public static boolean meetsJobFilter(CardData card, String jobFilter,
            java.util.List<CardData> controlledForwards) {
        if (jobFilter == null) return true;
        if (card.hasAllJobs()) return true;
        if (card.hasJobsOfControlledForwards() && controlledForwards != null) {
            for (CardData fwd : controlledForwards) {
                for (String j : jobFilter.split("\\|")) {
                    if (fwd.hasJob(j.trim())) return true;
                }
            }
        }
        for (String j : jobFilter.split("\\|")) {
            if (card.hasJob(j.trim())) return true;
        }
        return false;
    }

    /**
     * Whether an "other than {@code except}" clause printed on {@code source} names {@code source}
     * itself. A card that refers to its own name refers to itself, so such a clause leaves out that
     * one card rather than every card sharing the name — the difference shows with a Multicard
     * (18-087C False Hero, 2-112C Fleeting Flash), an "is also Card Name" alias, or a copy whose
     * control has changed. {@code false} when either is {@code null}.
     */
    public static boolean namesSource(String except, CardData source) {
        return except != null && source != null && except.trim().equalsIgnoreCase(source.name());
    }

    private static final String OR_SUMMON = " or Summon";

    /**
     * Returns {@code true} if the card's primary name or any of its "is also Card Name X"
     * aliases match {@code cardNameFilter} (case-insensitive), or if the filter is {@code null}.
     * Pipe-separated values (e.g. {@code "Ovjang|Mnejing"}) are treated as OR, and a filter ending
     * "or Summon" — "1 Card Name Yuna or Summon in your Break Zone" (Lulu 16-135S) — takes any
     * Summon as well.
     */
    public static boolean meetsCardNameFilter(CardData card, String cardNameFilter) {
        if (cardNameFilter == null) return true;
        if (cardNameFilter.endsWith(OR_SUMMON)) {
            if (card.isSummon()) return true;
            cardNameFilter = cardNameFilter.substring(0, cardNameFilter.length() - OR_SUMMON.length());
        }
        for (String name : cardNameFilter.split("\\|")) {
            name = name.trim();
            if (name.equalsIgnoreCase(card.name())) return true;
            for (String alias : card.alsoCardNames())
                if (name.equalsIgnoreCase(alias)) return true;
        }
        return false;
    }

    /**
     * Returns {@code true} if the card belongs to {@code categoryFilter} (case-insensitive exact
     * match on either category), or if the filter is {@code null}.
     *
     * <p>Exact, not "contains" — the categories are Roman numerals, so a substring test would make
     * "VII" match VIII, XVII and XXVII.
     */
    public static boolean meetsCategoryFilter(CardData card, String categoryFilter) {
        if (categoryFilter == null) return true;
        String cf = categoryFilter.trim().toLowerCase();
        return card.category1().toLowerCase().equals(cf)
            || card.category2().toLowerCase().equals(cf);
    }

    /**
     * Returns {@code true} if {@code c} meets every filter on {@code dc} and may therefore pay it.
     *
     * <p>One rule, four readers: the availability check that lets an ability be offered at all
     * ({@code AutoAbilityTriggers.discardCostSatisfied}), P1's pre-selection and P2's auto-selection
     * inside the payment, and {@code ComputerPlayer.p2PlanAbilityPayment}, which reserves hand slots
     * against it before the CP planner spends the hand. They have to agree — a slot the planner sets
     * aside that the payment then rejects is a cost planned for and never payable.
     *
     * <p>Says nothing about {@link DiscardCost#eachDifferentType()}, which constrains a set rather
     * than a card and so belongs to whoever assembles the set.
     */
    public static boolean meetsDiscardCost(CardData c, DiscardCost dc) {
        // "Job Ninja or Card Name Ninja" (17-103R Yugiri) is a union of the two name filters, not
        // an intersection — a card satisfying either one may pay. Mirrors
        // CostReductionModifier.matches, which reads the same phrase off a cast.
        if (dc.jobOrName()) {
            if (!meetsJobFilter(c, dc.job()) && !meetsCardNameFilter(c, dc.cardName())) return false;
        } else {
            if (dc.cardName() != null && !meetsCardNameFilter(c, dc.cardName())) return false;
            if (dc.job()      != null && !meetsJobFilter(c, dc.job()))           return false;
        }
        if (dc.element()  != null && !c.containsElement(dc.element()))       return false;
        if (dc.cardType() != null && !matchesDiscardType(c, dc.cardType()))  return false;
        if (dc.category() != null && !meetsCategoryFilter(c, dc.category())) return false;
        return true;
    }

    /** Returns {@code true} if the card contains at least one element from the bar-separated {@code elementFilter}, or if the filter is {@code null}. */
    public static boolean meetsElementFilter(CardData card, String elementFilter) {
        if (elementFilter == null) return true;
        for (String e : elementFilter.split("\\|")) {
            if (card.containsElement(e.trim())) return true;
        }
        return false;
    }

    /**
     * Returns {@code false} if the card contains any element listed in {@code excludeElement}
     * (an "and"-separated list such as {@code "Ice"} or {@code "Ice and Water"}).
     * Returns {@code true} when {@code excludeElement} is {@code null} (no exclusion).
     */
    public static boolean meetsElementExclusion(CardData card, String excludeElement) {
        if (excludeElement == null) return true;
        for (String e : excludeElement.split("(?i)\\s+(?:and|or)\\s+")) {
            if (card.containsElement(e.trim())) return false;
        }
        return true;
    }

    // -------------------------------------------------------------------------
    // Target-state conditions
    // -------------------------------------------------------------------------

    public static boolean meetsTargetCondition(CardState state, int damage,
            boolean isAttacking, boolean isBlocking, String condition) {
        if (condition == null) return true;
        String lower = condition.toLowerCase();
        // "blocking:Name" and "blocking-job:Job" are handled by meetsBlockingTargetFilter;
        // if they reach here they should pass (the forward loop already applied the filter).
        if (lower.startsWith("blocking:") || lower.startsWith("blocking-job:")) return true;
        return switch (lower) {
            case "active"                   -> state == CardState.ACTIVE;
            case "dull"                     -> state == CardState.DULL;
            case "damaged"                  -> damage > 0;
            case "attacking"                -> isAttacking;
            case "blocking"                 -> isBlocking;
            case "attacking or blocking"    -> isAttacking || isBlocking;
            // Handled inline by caller (requires turn-tracking state not available here)
            case "entered the field this turn" -> false;
            default                         -> true;
        };
    }

    /**
     * Whether {@code condition} is the Limit Break filter — "Choose 1 Forward with 《LB》 of cost 6
     * or less" (26-087R Odin, the only printing).
     *
     * <p>Carried in the condition string rather than as another flag on the twenty-argument
     * selection call, and read beside the Multicard exclusion in each eligibility quadrant: like
     * that one it asks about the printing rather than about the card's state, so
     * {@link #meetsTargetCondition} — which answers about state — passes it through on its
     * {@code default} arm and the real test is made where the card itself is in hand.
     */
    public static boolean isLimitBreakCondition(String condition) {
        return LIMIT_BREAK_CONDITION.equalsIgnoreCase(condition);
    }

    /** The condition string {@link #isLimitBreakCondition} recognises. */
    public static final String LIMIT_BREAK_CONDITION = "limit break";

    /** Returns true when {@code condition} is a blocking-target filter ("blocking:..." or "blocking-job:..."). */
    public static boolean isBlockingTargetFilter(String condition) {
        if (condition == null) return false;
        String lower = condition.toLowerCase();
        return lower.startsWith("blocking:") || lower.startsWith("blocking-job:");
    }

    /** Returns true when {@code condition} requires checking which turn a card entered the field. */
    /**
     * Whether {@code condition} asks for a Forward forming a party — 15-052C Chocobo's "Choose 1
     * Forward forming a party". Answered by the selection layer against the declared attackers,
     * since {@link #meetsTargetCondition} sees only a card's state; that method passes it through
     * on its {@code default} arm, and the real test is made beside it.
     */
    public static boolean isFormingPartyCondition(String condition) {
        return FORMING_PARTY_CONDITION.equals(condition);
    }

    /** The condition string {@link #isFormingPartyCondition} recognises. */
    public static final String FORMING_PARTY_CONDITION = "forming a party";

    public static boolean isEnteredThisTurnCondition(String condition) {
        return "entered the field this turn".equals(condition);
    }

    /**
     * The condition string a "Monster that is also a Forward" choice carries — Lann 10-017R.
     *
     * <p>Answered against the temporary-Forward state rather than off the card, which is what
     * "also a Forward" means here: a Monster is one only while some effect has made it one.
     */
    public static final String MONSTER_ALSO_FORWARD = "monster that is also a forward";

    /** Returns true when {@code condition} restricts a choice to Monsters currently also Forwards. */
    public static boolean isMonsterAlsoForwardCondition(String condition) {
        return MONSTER_ALSO_FORWARD.equals(condition);
    }

    /** The condition string a "put in your Break Zone from the field during this turn" choice carries. */
    public static final String PUT_TO_BZ_FROM_FIELD_THIS_TURN = "put into the break zone from the field this turn";

    /**
     * Returns true when {@code condition} restricts a Break Zone choice to the cards that arrived
     * there from the field during the current turn — Rydia 17-083C, Maenad 25-032C, Muraga Fennes
     * 14-073R and Regis 12-122L.
     *
     * <p>Answered against {@code PlayerTurnState.putToBzFromFieldThisTurn} rather than off the card,
     * which carries no record of how or when it reached the zone.
     */
    public static boolean isPutToBzFromFieldThisTurnCondition(String condition) {
        return PUT_TO_BZ_FROM_FIELD_THIS_TURN.equals(condition);
    }

    /** Returns true when {@code condition} is a trait filter ("trait:BRAVE", "trait:HASTE", etc.). */
    public static boolean isTraitCondition(String condition) {
        if (condition == null) return false;
        return condition.toLowerCase().startsWith("trait:");
    }

    /**
     * Extracts the {@link CardData.Trait} from a "trait:NAME" condition string.
     * Returns {@code null} if the condition is not a trait condition or the trait is unrecognised.
     */
    public static CardData.Trait parseTraitFromCondition(String condition) {
        if (!isTraitCondition(condition)) return null;
        String name = condition.substring("trait:".length()).trim();
        try {
            return CardData.Trait.valueOf(name.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // Card-name overlap (uniqueness rule)
    // -------------------------------------------------------------------------

    /** Every name {@code card} has, as "A or B". */
    public static String anyOfItsNames(CardData card) {
        Set<String> names = new LinkedHashSet<>(List.of(card.name()));
        names.addAll(card.alsoCardNames());
        return String.join(" or ", names);
    }

    /**
     * Returns {@code true} if cards {@code a} and {@code b} share any card name (including
     * "is also Card Name X" aliases), meaning they would trigger the uniqueness rule.
     */
    public static boolean cardNamesOverlap(CardData a, CardData b) {
        if (a.name().equalsIgnoreCase(b.name())) return true;
        for (String alias : a.alsoCardNames())
            if (alias.equalsIgnoreCase(b.name())) return true;
        for (String alias : b.alsoCardNames())
            if (alias.equalsIgnoreCase(a.name())) return true;
        for (String aa : a.alsoCardNames())
            for (String ba : b.alsoCardNames())
                if (aa.equalsIgnoreCase(ba)) return true;
        return false;
    }

    /**
     * The number {@code card} is printed with — "11-130L" — read off its image, whose file is
     * named for it ("11-130L_FL_eg.jpg"). Every copy of a card shares one image, a reprint's
     * printings included, so this tells copies of one card from other cards of the same name.
     * Null when the card has no image to read.
     */
    public static String cardNumber(CardData card) {
        String url = card.imageUrl();
        if (url == null || url.isBlank()) return null;
        String file = url.substring(url.lastIndexOf('/') + 1);
        int cut = file.indexOf('_');
        if (cut < 0) cut = file.indexOf('.');
        String number = cut < 0 ? file : file.substring(0, cut);
        return number.isBlank() ? null : number;
    }

    /**
     * Whether {@code a} and {@code b} are copies of the same card number — Title's uniqueness
     * rule, under which two cards of one name but different numbers may share a field. Cards with
     * no image to read a number from compare as the same card when everything printed on them
     * matches.
     */
    public static boolean sameCardNumber(CardData a, CardData b) {
        String na = cardNumber(a), nb = cardNumber(b);
        if (na == null || nb == null) return samePrinting(a, b);
        return na.equalsIgnoreCase(nb);
    }

    private static boolean samePrinting(CardData a, CardData b) {
        return a == b || (a.name().equalsIgnoreCase(b.name()) && a.element().equals(b.element())
                && a.type().equals(b.type()) && a.cost() == b.cost() && a.power() == b.power()
                && Objects.equals(a.textEn(), b.textEn()) && Objects.equals(a.job(), b.job()));
    }
}
