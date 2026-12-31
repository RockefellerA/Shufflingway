package shufflingway;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

public class ActionAbilityParsingTest {

    /** How many sampled cards each of the three coverage buckets prints. */
    private static final int EXAMPLES_PER_CATEGORY = 5;

    @Test
    void reportActionAbilityParsingCoverage() throws Exception {
        File dbFile = new File("shufflingway.db");
        if (!dbFile.exists()) {
            System.out.println("[ActionAbilityParsingTest] shufflingway.db not found — skipping.");
            return;
        }

        int totalCards      = 0;
        int noAbilities     = 0;
        int fullyParsed     = 0;
        int partiallyParsed = 0;
        int noneParsed      = 0;

        List<String> examplesFully   = new ArrayList<>();
        List<String> examplesPartial = new ArrayList<>();
        List<String> examplesNone    = new ArrayList<>();
        java.util.Random rng         = new java.util.Random();
        List<Card> cards             = new ArrayList<>();

        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
             Statement  stmt = conn.createStatement();
             ResultSet  rs   = stmt.executeQuery(
                     "SELECT serial, name_en, element, cost, power, type_en, ex_burst, multicard, " +
                     "limit_break, lb_cost, image_url, text_en, job_en, category_1, category_2 " +
                     "FROM cards ORDER BY serial")) {

            while (rs.next()) {
                totalCards++;
                String textEn = rs.getString("text_en");

                if (textEn == null || textEn.isBlank()) {
                    noAbilities++;
                    continue;
                }

                List<ActionAbility> abilities = CardData.parseActionAbilities(textEn);
                if (abilities.isEmpty()) {
                    noAbilities++;
                    continue;
                }

                CardData source = new CardData(
                        rs.getString("image_url"),
                        rs.getString("name_en"),
                        rs.getString("element"),
                        rs.getInt("cost"),
                        rs.getInt("power"),
                        rs.getString("type_en"),
                        rs.getInt("limit_break") != 0,
                        rs.getObject("lb_cost") != null ? rs.getInt("lb_cost") : 0,
                        rs.getInt("ex_burst") != 0,
                        rs.getInt("multicard") != 0,
                        CardData.parseTraits(textEn, rs.getString("name_en")),
                        CardData.parseWarpValue(textEn),
                        CardData.parseWarpCost(textEn),
                        CardData.parsePrimingTarget(textEn),
                        CardData.parsePrimingCost(textEn),
                        abilities, CardData.parseAutoAbilities(textEn),
                        CardData.parseFieldAbilities(textEn, rs.getString("type_en")),
                        CardData.parseIfControlBoosts(textEn, rs.getString("type_en")),
                        CardData.parseFieldPowerGrants(textEn, rs.getString("type_en")),
                        CardData.parseScalingSelfPowerBoosts(textEn, rs.getString("type_en"), rs.getString("name_en")),
                        CardData.parseFieldCostReductions(textEn, rs.getString("type_en")),
                        CardData.parseSelfCostModifiers(textEn),
                        CardData.parseFieldPrimingAnyElements(textEn, rs.getString("type_en")),
                        CardData.parseFieldPartyAnyElements(textEn, rs.getString("type_en")),
                        CardData.parseWarpCostAnyElement(textEn),
                        CardData.parseCanFormPartyAnyElement(textEn),
                        CardData.parseFieldCannotBeBlockedByCost(textEn, rs.getString("name_en")),
                        CardData.parseCannotBeBlockedByHigherPower(textEn, rs.getString("name_en")),
                        CardData.parseCannotBlockAtAll(textEn, rs.getString("name_en")),
                        CardData.parseCannotBlockHigherPower(textEn, rs.getString("name_en")),
                        CardData.parseCannotBlockParty(textEn, rs.getString("name_en")),
                        CardData.parseCannotAttackOrBlock(textEn, rs.getString("name_en")),
                        CardData.parseMaxAttacksPerTurn(textEn, rs.getString("name_en")),
                        rs.getString("job_en"),
                        rs.getString("category_1"), rs.getString("category_2"), textEn);

                cards.add(new Card(rs.getString("serial"), abilities, source));
            }
        }

        // Reading the abilities is nearly all of the work and each card's is independent of the
        // rest, so it is spread over the cores; the tally and the sampling stay in serial order.
        List<Reading> readings = cards.parallelStream().map(ActionAbilityParsingTest::read).toList();
        for (int i = 0; i < cards.size(); i++) {
            Card card = cards.get(i);
            Reading r = readings.get(i);
            Supplier<String> example = () -> formatExample(card.serial(), card.abilities(), card.source());
            if (r.parsed() == card.abilities().size() && !r.hasPartialDesc()) {
                fullyParsed++;
                reservoirAdd(examplesFully, example, fullyParsed, rng);
            } else if (r.parsed() > 0 || r.hasPartialDesc()) {
                partiallyParsed++;
                reservoirAdd(examplesPartial, example, partiallyParsed, rng);
            } else {
                noneParsed++;
                reservoirAdd(examplesNone, example, noneParsed, rng);
            }
        }

        int withAbilities = fullyParsed + partiallyParsed + noneParsed;
        System.out.printf("%n=== Action Ability Parsing Coverage ===%n");
        System.out.printf("Total cards:          %5d%n", totalCards);
        System.out.printf("No action abilities:  %5d%n", noAbilities);
        System.out.printf("With action abilities:%5d%n", withAbilities);
        System.out.printf("  Fully parsed:       %5d  (%.1f%%)%n", fullyParsed,      pct(fullyParsed,      withAbilities));
        System.out.printf("  Partially parsed:   %5d  (%.1f%%)%n", partiallyParsed,  pct(partiallyParsed,  withAbilities));
        System.out.printf("  Nothing parsed:     %5d  (%.1f%%)%n", noneParsed,       pct(noneParsed,       withAbilities));
        System.out.println();
        printExamples("Fully parsed",    examplesFully);
        printExamples("Partially parsed", examplesPartial);
        printExamples("Unrecognized",     examplesNone);
    }

    /** A card that prints action abilities, as read from the database. */
    private record Card(String serial, List<ActionAbility> abilities, CardData source) {}

    /** How many of a card's abilities parse, and whether any description still carries a {@code ?}. */
    private record Reading(int parsed, boolean hasPartialDesc) {}

    private static Reading read(Card card) {
        int parsed = 0;
        boolean hasPartialDesc = false;
        for (ActionAbility ab : card.abilities()) {
            if (ActionResolver.parse(ab.effectText(), card.source()) != null) parsed++;
            String desc = ActionResolver.fullDescription(ab.effectText(), card.source());
            if (desc != null && desc.contains("?")) hasPartialDesc = true;
        }
        return new Reading(parsed, hasPartialDesc);
    }

    /** One card's abilities as the report prints them, led by its serial — see AutoAbilityParsingTest. */
    private static String formatExample(String serial, List<ActionAbility> abilities, CardData source) {
        StringBuilder sb = new StringBuilder();
        sb.append("  Card: ").append(serial).append("  ").append(source.name()).append('\n');
        for (ActionAbility ab : abilities) {
            String desc = ActionResolver.fullDescription(ab.effectText(), source);
            sb.append("  [").append(abilityStatus(ab, source)).append("] ")
              .append(ab.effectText()).append(dmgTag(ab.damageThreshold())).append('\n');
            sb.append("       ").append(desc != null ? desc : "(none)").append(restrictionTags(ab)).append('\n');
        }
        return sb.toString();
    }

    /**
     * Per-ability status, matching {@code AutoAbilityParsingTest}: {@code --} when nothing parses,
     * {@code ??} when it parses but the description still carries an unresolved {@code ?}, and
     * {@code OK} otherwise.
     *
     * <p>Without the middle state an ability listed under "Partially parsed" showed {@code OK},
     * contradicting the section it sat in — the card-level bucket has always accounted for the
     * {@code ?}, only the per-line tag did not.
     */
    private static String abilityStatus(ActionAbility ab, CardData source) {
        if (ActionResolver.parse(ab.effectText(), source) == null) return "--";
        String desc = ActionResolver.fullDescription(ab.effectText(), source);
        return (desc != null && desc.contains("?")) ? "??" : "OK";
    }

    private static String dmgTag(int threshold) {
        return threshold > 0 ? "  [Damage ≥" + threshold + "]" : "";
    }

    private static String restrictionTags(ActionAbility ab) {
        StringBuilder sb = new StringBuilder();
        if (ab.whileCardAttacking() != null)  sb.append("  [While ").append(ab.whileCardAttacking()).append(" attacking]");
        if (ab.whileCardBlocking() != null)   sb.append("  [While ").append(ab.whileCardBlocking()).append(" blocking]");
        if (ab.whilePartyAttacking())         sb.append("  [While party attacking]");
        if (ab.whileCardInHand())             sb.append("  [While in hand]");
        if (ab.sourceInBattle())              sb.append("  [While in battle]");
        if (ab.yourTurnOnly())                sb.append("  [Your turn only]");
        if (ab.oncePerTurn())                 sb.append("  [Once per turn]");
        if (ab.mainPhaseOnly())               sb.append("  [Main phase only]");
        if (ab.controlCondition() != null) {
            ControlCondition cc = ab.controlCondition();
            StringBuilder tag = new StringBuilder("  [If ");
            if (cc.opponentControls()) tag.append("opp ");
            if (cc.requiresCrystal()) {
                tag.append("has Crystal");
            } else if (cc.stateCardName() != null) {
                tag.append(cc.stateCardName()).append(" dull");
            } else if (!cc.requiredCardNames().isEmpty()) {
                tag.append("controls: ").append(String.join(cc.anyOf() ? " or " : " + ", cc.requiredCardNames()));
            } else {
                if (cc.exactCount()) tag.append("exactly ");
                if (cc.minCount() > 1) tag.append(cc.minCount()).append("+ ");
                if (cc.allHave()) tag.append("all ");
                if (cc.element() != null) tag.append(cc.element()).append(" ");
                if (cc.excludeElement() != null) tag.append("non-").append(cc.excludeElement()).append(" ");
                if (cc.job() != null) tag.append("Job ").append(cc.job()).append(" ");
                if (cc.category() != null) tag.append("Cat. ").append(cc.category()).append(" ");
                tag.append(cc.cardType() != null ? cc.cardType() : "Character");
                if (!cc.orCardNames().isEmpty()) tag.append(" or ").append(String.join("/", cc.orCardNames()));
                if (cc.minPower() > 0) tag.append(" ≥").append(cc.minPower()).append("power");
            }
            tag.append("]");
            sb.append(tag);
        }
        return sb.toString();
    }

    /**
     * Reservoir sampling: keeps up to {@link #EXAMPLES_PER_CATEGORY} uniformly random items of the
     * {@code seen} seen so far, so each category's sample is drawn evenly across the whole corpus
     * rather than from wherever the scan happened to stop. {@code item} is only built when it is
     * kept: formatting one describes the whole card over again.
     */
    private static void reservoirAdd(List<String> reservoir, Supplier<String> item, int seen, java.util.Random rng) {
        if (reservoir.size() < EXAMPLES_PER_CATEGORY) {
            reservoir.add(item.get());
        } else {
            int j = rng.nextInt(seen);
            if (j < EXAMPLES_PER_CATEGORY) reservoir.set(j, item.get());
        }
    }

    private static void printExamples(String label, List<String> examples) {
        System.out.printf("--- %s ---%n", label);
        if (examples.isEmpty()) {
            System.out.println("(none)");
        } else {
            for (int i = 0; i < examples.size(); i++) {
                if (i > 0) System.out.println();
                System.out.print(examples.get(i));
            }
        }
        System.out.println();
    }

    private static double pct(int n, int total) {
        return total == 0 ? 0.0 : n * 100.0 / total;
    }
}
