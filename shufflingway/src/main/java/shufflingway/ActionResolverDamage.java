package shufflingway;

import static shufflingway.ActionResolverPatterns.*;

import static shufflingway.ActionResolver.*;
import static shufflingway.ActionResolverChoose.dealDivided;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import shufflingway.ActionResolverChoose.DamageDivision;

/**
 * Damage parsers split out of {@link ActionResolver}.
 *
 * <p>Bodies only: {@code ActionResolver} keeps every dispatch chain and calls these
 * through a wildcard static import, so call order -- which is load-bearing, because
 * matchers use {@code find()} -- is unchanged.
 */
final class ActionResolverDamage {

	private ActionResolverDamage() {}

    /**
     * Parses "Choose up to N Forwards opponent controls. Deal 1 of them A damage, 1 of them B
     * damage, and 1 of them C damage." — Palom 3-016H's Meteor.
     *
     * <p>Not a Choose-with-followup, which is why it is its own parser rather than a branch of
     * {@code tryParseChooseCharacter}: that parser makes the whole selection in one dialog and
     * hands the followup a set of targets, and this text needs each pick tied to its own amount.
     * The general followup chain had no branch for the wording either, so the ability reached the
     * "followup not yet implemented" fallback — it logged, chose nothing and dealt nothing.
     *
     * <p>The selection is delegated whole to {@link GameContext#selectOppForwardsForTieredDamage},
     * one prompt per amount. Damage is applied only once every pick is in, highest slot first, so
     * a break cannot shift the index a later pick was recorded at.
     *
     * <p>Returns {@code null} when the printed count and the number of amounts disagree, leaving
     * such a text to the regular matchers rather than guessing which of the two to believe.
     */
    static Consumer<GameContext> tryParseChooseTieredDamage(String text) {
        Matcher m = CHOOSE_TIERED_DAMAGE.matcher(text.trim());
        if (!m.matches()) return null;

        List<Integer> tiers = new ArrayList<>();
        Matcher tm = TIERED_DAMAGE_ONE_OF_THEM.matcher(m.group("tiers"));
        while (tm.find()) tiers.add(Integer.parseInt(tm.group("amount")));
        if (tiers.size() != Integer.parseInt(m.group("count"))) return null;

        int[] amounts = tiers.stream().mapToInt(Integer::intValue).toArray();
        String logLabel = tiers.stream().map(String::valueOf).reduce((a, b) -> a + "/" + b).orElse("");
        return ctx -> {
            ctx.logEntry("Effect: Choose up to " + amounts.length
                    + " Forwards opponent controls — deal " + logLabel + " damage");
            List<GameContext.TieredDamagePick> picks = ctx.selectOppForwardsForTieredDamage(amounts);
            if (picks.isEmpty()) {
                ctx.markEffectFizzled();
                return;
            }
            List<ForwardTarget> targets = picks.stream().map(GameContext.TieredDamagePick::target).toList();
            for (boolean side : new boolean[] { true, false })
                sortedByIdxDesc(targets, side).forEach(t -> picks.stream()
                        .filter(p -> p.target().equals(t))
                        .forEach(p -> ctx.damageTarget(p.target(), p.damage())));
        };
    }

    /** Parses "Divide N damage equally among all the [type] [you control|opponent controls]." — no target choice. */
    static Consumer<GameContext> tryParseDivideDamageEquallyAmongAll(String text) {
        Matcher m = DIVIDE_DAMAGE_EQUALLY_AMONG_ALL.matcher(text.trim());
        if (!m.find()) return null;

        int    damage    = Integer.parseInt(m.group("amount"));
        String control    = m.group("control");
        boolean opponentOnly = control != null && !control.equalsIgnoreCase("you control");
        boolean selfOnly     = control != null && control.equalsIgnoreCase("you control");
        boolean unreduced    = CANNOT_BE_REDUCED_PATTERN.matcher(text).find();

        return ctx -> {
            boolean oppIsP2  = opponentOnly && ctx.isP1();
            boolean oppIsP1  = opponentOnly && !ctx.isP1();
            boolean selfIsP1 = selfOnly && ctx.isP1();
            boolean selfIsP2 = selfOnly && !ctx.isP1();
            boolean inclP2   = (!opponentOnly && !selfOnly) || oppIsP2 || selfIsP2;
            boolean inclP1   = (!opponentOnly && !selfOnly) || oppIsP1 || selfIsP1;

            List<ForwardTarget> ts = new ArrayList<>();
            if (inclP2) for (int i = 0; i < ctx.p2ForwardCount(); i++) ts.add(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD));
            if (inclP1) for (int i = 0; i < ctx.p1ForwardCount(); i++) ts.add(new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD));
            if (inclP2) for (GameContext.ActingForward af : ctx.actingForwards(false)) ts.add(af.slot());
            if (inclP1) for (GameContext.ActingForward af : ctx.actingForwards(true)) ts.add(af.slot());
            if (ts.isEmpty()) return;

            int perTarget = roundUpToThousand(damage, ts.size());
            ctx.logEntry("Effect: Divide " + damage + " damage equally among all Forwards ("
                    + perTarget + " each, rounded up to the nearest 1000)");
            eachAtOnce(ctx, ts, t -> damageTargetMaybeUnreduced(ctx, t, perTarget, unreduced));
        };
    }
    /**
     * The Demon 20-007L: "Name 1 [Job|Element]. Deal N damage to all Forwards [of|with] the named
     * [Job|Element]."
     *
     * <p>One parser over both sentences. {@link ActionResolverPatterns#DEAL_DAMAGE_TO_FORWARDS}
     * has only exclusive filters and scans with {@code find()}, so left to it the second sentence
     * swept every Forward on both boards and the naming in front of it bought nothing — the Job
     * option carried a name in the report the whole time it was doing that.
     *
     * <p>The Job and the Element are the <em>effective</em> ones, through
     * {@link GameContext#effectiveHasJob} and {@link GameContext#effectiveHasElement}, as the
     * exclusive filter beside it is: naming an Element has to catch Yuna 12-105L, which became
     * that Element this turn, and naming a Job has to pass over a Forward Exdeath 3-100L stripped.
     * Both sweeps read cards straight off the field, which is the only zone those accessors may
     * be asked about.
     *
     * <p>Sweeps both sides: the text says "all Forwards" with no side named. Highest index first
     * within each side, because a Forward broken by the damage compacts its row.
     */
    static Consumer<GameContext> tryParseNameJobOrElementThenDamageMatching(String text) {
        Matcher m = NAME_JOB_OR_ELEMENT_THEN_DAMAGE_MATCHING_FORWARDS.matcher(text.trim());
        if (!m.matches()) return null;
        String kind = m.group("kind").toLowerCase(Locale.ROOT);
        // A text that names one thing and filters on the other is declined rather than guessed.
        if (!kind.equalsIgnoreCase(m.group("kind2"))) return null;
        final boolean byJob = "job".equals(kind);
        final int damage = Integer.parseInt(m.group("amount"));

        return atOnce(ctx -> {
            if (!byJob) ctx.adviseElementHurtsForwards(damage);
            String named = byJob ? ctx.selectJobNamedAgainstOpponent()
                                 : ctx.selectElement("Name 1 Element (deal " + damage
                                         + " damage to all Forwards of it):");
            if (named == null || named.isBlank()) {
                ctx.logEntry("Effect: no " + (byJob ? "Job" : "Element") + " named — no damage");
                return;
            }
            ctx.logEntry("Effect: named " + named + " — deal " + damage
                    + " damage to all Forwards " + (byJob ? "with that Job" : "of that Element"));
            for (boolean p1 : new boolean[] { false, true }) {
                int count = p1 ? ctx.p1ForwardCount() : ctx.p2ForwardCount();
                List<Integer> hits = new ArrayList<>();
                for (int i = 0; i < count; i++) {
                    CardData c = p1 ? ctx.p1Forward(i) : ctx.p2Forward(i);
                    if (c == null) continue;
                    if (byJob ? ctx.effectiveHasJob(c, named)
                              : ctx.effectiveHasElement(c, named)) hits.add(i);
                }
                for (int i = hits.size() - 1; i >= 0; i--) {
                    int idx = hits.get(i);
                    if (p1) { if (idx < ctx.p1ForwardCount()) ctx.damageP1Forward(idx, damage); }
                    else    { if (idx < ctx.p2ForwardCount()) ctx.damageP2Forward(idx, damage); }
                }
                damageActingForwards(ctx, p1, damage, false, af -> byJob
                        ? ctx.effectiveHasJob(af.card(), named) : ctx.effectiveHasElement(af.card(), named));
            }
        });
    }

    static Consumer<GameContext> tryParseDealDamageToForwards(String text, CardData source) {
        Matcher m = DEAL_DAMAGE_TO_FORWARDS.matcher(text);
        if (!m.find() || m.start() != 0) {
            m = DEAL_DAMAGE_TO_FORWARDS_ALT.matcher(text);
            if (!m.find() || m.start() != 0) return null;
        }

        int    damage        = Integer.parseInt(m.group("amount"));
        String condition     = m.group("condition");   // nullable
        String costStr       = m.group("cost");
        int    costVal       = costStr != null ? Integer.parseInt(costStr) : -1;
        String costCmp       = m.group("costcmp");
        // "cost 3, 6 and 9" (14-115L Shinryu): any one of them.
        String costList      = m.group("costlist");
        Set<Integer> costs   = costList == null ? Set.of() : Stream.concat(Stream.of(costStr),
                        Pattern.compile("\\d+").matcher(costList).results().map(MatchResult::group))
                .map(Integer::valueOf).collect(Collectors.toSet());
        IntPredicate costOk  = costList == null ? c -> meetsCostFilter(c, costVal, costCmp) : costs::contains;
        String excludeJob    = m.group("excludejob") != null ? m.group("excludejob").trim() : null;
        // Exclusion by card name, not by Job — 14-011H Susano, Lord of the Revel spares itself and
        // 4-083L Shantotto spares herself. Matched by name, so a second copy is spared too, which
        // is what "all the Forwards other than Shantotto" says.
        String excludeName   = m.group("excludename") != null ? m.group("excludename").trim() : null;
        boolean opponentOnly = m.group("opponent") != null;
        boolean unreduced    = CANNOT_BE_REDUCED_PATTERN.matcher(text).find();

        // Chain any text after the damage clause (e.g. "Philia deals you 1 point of damage.")
        String remainingText = text.substring(m.end()).trim();
        // A count this pattern does not read scales the damage: a flat hit would not be the card's.
        if (remainingText.toLowerCase(Locale.ROOT).startsWith("for each")) return null;
        Consumer<GameContext> afterDamage;
        Matcher ownM = AND_DAMAGE_TO_SELF.matcher(remainingText);
        if (ownM.matches()) {
            // "… and 2000 damage to Dark Knight." (5-115C): its own card, wherever it stands by then.
            if (source == null || !ownM.group("name").trim().equalsIgnoreCase(source.name())) return null;
            int own = Integer.parseInt(ownM.group("amount"));
            afterDamage = ctx -> {
                ForwardTarget self = ctx.fieldSlotOf(source);
                if (self != null) ctx.damageTarget(self, own);
            };
        } else {
            afterDamage = remainingText.isEmpty() ? null : parse(remainingText, null);
            if (afterDamage == null && !remainingText.isEmpty()) return null;
        }

        return atOnce(ctx -> {
            String condLabel   = condition  != null ? (condition + " ")   : "";
            String costLabel   = costVal < 0 ? "" : " of cost " + costVal
                    + (costList != null ? costList : costCmp != null ? " or " + costCmp : "");
            String exclLabel   = excludeJob != null ? " [not Job " + excludeJob + "]"
                    : excludeName != null ? " [not " + excludeName + "]" : "";
            boolean oppIsP2    = opponentOnly && ctx.isP1();   // ability owner is P1 → opponent is P2
            boolean oppIsP1    = opponentOnly && !ctx.isP1();  // ability owner is P2 → opponent is P1
            String scopeLabel  = opponentOnly ? "opponent's " : "all ";
            String unredLabel  = unreduced ? " (cannot be reduced)" : "";
            ctx.logEntry("Effect: Deal " + damage + " damage to "
                    + scopeLabel + condLabel + "Forwards" + costLabel + exclLabel + unredLabel);
            // The Forward row's filters, for the Monsters and Backups acting as Forwards.
            Predicate<GameContext.ActingForward> acting = meeting(condition).and(af ->
                    costOk.test(af.card().cost())
                    && !(excludeJob != null && ctx.effectiveHasJob(af.card(), excludeJob))
                    && !(excludeName != null && excludeName.equalsIgnoreCase(af.card().name())));

            // --- P2 forwards (included when not opponent-only, or when opponent IS P2) ---
            if (!opponentOnly || oppIsP2) {
                List<Integer> p2Targets = new ArrayList<>();
                for (int i = 0; i < ctx.p2ForwardCount(); i++) {
                    CardData c = ctx.p2Forward(i);
                    if (c == null) continue;
                    if (!costOk.test(c.cost())) continue;
                    if (excludeJob != null && ctx.effectiveHasJob(c, excludeJob)) continue;
                    if (excludeName != null && excludeName.equalsIgnoreCase(c.name())) continue;
                    if (meetsCondition(ctx.p2ForwardState(i), ctx.p2ForwardCurrentDamage(i),
                            ctx.isP2ForwardAttacking(i), ctx.isP2ForwardBlocking(i), condition))
                        p2Targets.add(i);
                }
                for (int i = p2Targets.size() - 1; i >= 0; i--) {
                    int idx = p2Targets.get(i);
                    if (idx < ctx.p2ForwardCount()) {
                        if (unreduced) ctx.damageP2ForwardUnreduced(idx, damage);
                        else           ctx.damageP2Forward(idx, damage);
                    }
                }
                damageActingForwards(ctx, false, damage, unreduced, acting);
            }

            // --- P1 forwards (included when not opponent-only, or when opponent IS P1) ---
            if (!opponentOnly || oppIsP1) {
                List<Integer> p1Targets = new ArrayList<>();
                for (int i = 0; i < ctx.p1ForwardCount(); i++) {
                    CardData c = ctx.p1Forward(i);
                    if (c == null) continue;
                    if (!costOk.test(c.cost())) continue;
                    if (excludeJob != null && ctx.effectiveHasJob(c, excludeJob)) continue;
                    if (excludeName != null && excludeName.equalsIgnoreCase(c.name())) continue;
                    if (meetsCondition(ctx.p1ForwardState(i), ctx.p1ForwardCurrentDamage(i),
                            ctx.isP1ForwardAttacking(i), ctx.isP1ForwardBlocking(i), condition))
                        p1Targets.add(i);
                }
                for (int i = p1Targets.size() - 1; i >= 0; i--) {
                    int idx = p1Targets.get(i);
                    if (idx < ctx.p1ForwardCount()) {
                        if (unreduced) ctx.damageP1ForwardUnreduced(idx, damage);
                        else           ctx.damageP1Forward(idx, damage);
                    }
                }
                damageActingForwards(ctx, true, damage, unreduced, acting);
            }
            if (afterDamage != null) afterDamage.accept(ctx);
        });
    }

    /**
     * The rest of an "all the Forwards" damage sweep on one side, after its Forward row: the
     * Monsters and Backups acting as Forwards there, each a Forward for every eligible purpose
     * ({@link GameContext#actingForwards}). Each one {@code include} admits is dealt
     * {@code damageFor} of it. Taken from the end of the list back, so breaking a Monster does not
     * shift the slot of one still to be hit.
     */
    private static void damageActingForwards(GameContext ctx, boolean p1Side, boolean unreduced,
            Predicate<GameContext.ActingForward> include, ToIntFunction<GameContext.ActingForward> damageFor) {
        List<GameContext.ActingForward> acting = ctx.actingForwards(p1Side);
        for (int i = acting.size() - 1; i >= 0; i--) {
            GameContext.ActingForward af = acting.get(i);
            if (!include.test(af)) continue;
            int dmg = damageFor.applyAsInt(af);
            if (unreduced) ctx.damageTargetUnreduced(af.slot(), dmg);
            else           ctx.damageTarget(af.slot(), dmg);
        }
    }

    /** {@link #damageActingForwards} dealing each the same {@code damage}. */
    static void damageActingForwards(GameContext ctx, boolean p1Side, int damage, boolean unreduced,
            Predicate<GameContext.ActingForward> include) {
        damageActingForwards(ctx, p1Side, unreduced, include, af -> damage);
    }

    /** Admits an acting Forward meeting a sweep's state condition — "dull", "damaged", … — or any, for none. */
    private static Predicate<GameContext.ActingForward> meeting(String condition) {
        return af -> meetsCondition(af.state(), af.damage(), af.attacking(), af.blocking(), condition);
    }

    static final Predicate<GameContext.ActingForward> ANY_ACTING_FORWARD = af -> true;

    /**
     * {@link #tryParseDealSameAmountToAllForwardsExcept}'s sweep over the acting Forwards on one
     * side, each copy of the excepted card spared, and each armed for the removal rider before its
     * hit — as the Forward row is, since a lethal hit breaks it inside the call.
     */
    private static void sameAmountToActingForwards(GameContext ctx, boolean p1Side, int amount,
            String excluded, boolean rfgRider) {
        List<GameContext.ActingForward> acting = ctx.actingForwards(p1Side);
        for (int i = acting.size() - 1; i >= 0; i--) {
            GameContext.ActingForward af = acting.get(i);
            if (excluded.equalsIgnoreCase(af.card().name())) continue;
            if (rfgRider) ctx.markTargetRfgInsteadOfBzThisTurn(af.slot());
            ctx.damageTarget(af.slot(), amount);
        }
    }
    /**
     * Parses Shantotto 4-083L: "deal the same amount of damage to all the Forwards other than
     * Shantotto." — the retaliation half of "When Shantotto is dealt damage".
     *
     * <p>Self-named, and the amount comes from {@code xValue}: the dispatcher puts the size of the
     * damage instance that fired the trigger on the stack entry, because the card's text names it
     * rather than stating it. An entry carrying nothing there resolves to no damage rather than to
     * a guess.
     *
     * <p>Sweeps both sides, sparing every copy of the named card — "all the Forwards other than
     * Shantotto", not "all the Forwards opponent controls". Highest index first within each side,
     * because a Forward broken by the damage compacts its row.
     */
    static Consumer<GameContext> tryParseDealSameAmountToAllForwardsExcept(
            String text, CardData source, int xValue) {
        if (source == null) return null;
        Matcher m = DEAL_SAME_AMOUNT_TO_ALL_FORWARDS_EXCEPT.matcher(text.trim());
        if (!m.matches()) return null;
        String excluded = m.group("card").trim();
        if (!excluded.equalsIgnoreCase(source.name())) return null;
        final boolean rfgRider = m.group("rider") != null;

        return atOnce(ctx -> {
            if (xValue <= 0) {
                ctx.logEntry("Effect: " + source.name()
                        + " — no damage recorded for this trigger, nothing dealt");
                return;
            }
            ctx.logEntry("Effect: Deal " + xValue + " damage to all Forwards other than " + excluded);
            for (int i = ctx.p2ForwardCount() - 1; i >= 0; i--) {
                CardData c = ctx.p2Forward(i);
                if (c == null || excluded.equalsIgnoreCase(c.name())) continue;
                // Armed before the damage: a lethal hit breaks the Forward inside the call.
                if (rfgRider) ctx.markTargetRfgInsteadOfBzThisTurn(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD));
                ctx.damageP2Forward(i, xValue);
            }
            sameAmountToActingForwards(ctx, false, xValue, excluded, rfgRider);
            for (int i = ctx.p1ForwardCount() - 1; i >= 0; i--) {
                CardData c = ctx.p1Forward(i);
                if (c == null || excluded.equalsIgnoreCase(c.name())) continue;
                if (rfgRider) ctx.markTargetRfgInsteadOfBzThisTurn(new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD));
                ctx.damageP1Forward(i, xValue);
            }
            sameAmountToActingForwards(ctx, true, xValue, excluded, rfgRider);
        });
    }

    /** "Deal N damage for every M &lt;type&gt; you control to all the Forwards opponent controls." */
    static Consumer<GameContext> tryParseDealDamagePerGroupToAllOppForwards(String text) {
        Matcher m = DEAL_DAMAGE_PER_GROUP_TO_ALL_OPP_FORWARDS.matcher(text.trim());
        if (!m.matches()) return null;
        final int per   = Integer.parseInt(m.group("per"));
        final int group = Integer.parseInt(m.group("group"));
        final String type = m.group("type");
        return atOnce(ctx -> {
            int damage = per * (ctx.ownFieldCount(type) / group);
            ctx.logEntry("Effect: Deal " + per + " damage for every " + group + " " + type
                    + " you control (" + damage + ") to all Forwards opponent controls");
            if (damage <= 0) return;
            boolean oppIsP1 = !ctx.isP1();
            for (int i = (oppIsP1 ? ctx.p1ForwardCount() : ctx.p2ForwardCount()) - 1; i >= 0; i--) {
                if (oppIsP1) ctx.damageP1Forward(i, damage); else ctx.damageP2Forward(i, damage);
            }
            damageActingForwards(ctx, oppIsP1, damage, false, ANY_ACTING_FORWARD);
        });
    }

    static Consumer<GameContext> tryParseDealDamageToForwardsExceptElement(String text) {
        Matcher m = DEAL_DAMAGE_TO_FORWARDS_EXCEPT_ELEMENT.matcher(text);
        if (!m.find() || m.start() != 0) return null;
        int    damage      = Integer.parseInt(m.group("amount"));
        String excludeElem = m.group("excludeelem").trim();
        return atOnce(ctx -> {
            ctx.logEntry("Effect: Deal " + damage + " damage to all Forwards of all Elements except " + excludeElem);
            for (int i = ctx.p2ForwardCount() - 1; i >= 0; i--) {
                if (ctx.fieldCardHasElement(ctx.p2Forward(i), excludeElem)) continue;
                ctx.damageP2Forward(i, damage);
            }
            damageActingForwards(ctx, false, damage, false, af -> !ctx.fieldCardHasElement(af.card(), excludeElem));
            for (int i = ctx.p1ForwardCount() - 1; i >= 0; i--) {
                if (ctx.fieldCardHasElement(ctx.p1Forward(i), excludeElem)) continue;
                ctx.damageP1Forward(i, damage);
            }
            damageActingForwards(ctx, true, damage, false, af -> !ctx.fieldCardHasElement(af.card(), excludeElem));
        });
    }
    static Consumer<GameContext> tryParseDealDamageToForwardsForEach(String text) {
        Matcher trailing = DEAL_DAMAGE_TO_FORWARDS_TRAILING_FOR_EACH.matcher(text.trim());
        if (trailing.matches())
            text = "Deal " + trailing.group("amount") + " damage " + trailing.group("each") + " "
                    + trailing.group("scope") + ".";
        Matcher m = DEAL_DAMAGE_TO_FORWARDS_FOR_EACH.matcher(text);
        if (!m.find()) return null;

        int    baseDmg       = Integer.parseInt(m.group("base"));
        String element       = m.group("element");
        String category      = m.group("category");
        String job           = m.group("job");
        String charType      = m.group("chartype");
        String condition     = m.group("condition");
        boolean countOpp     = m.group("oppcount") != null;
        boolean opponentOnly = m.group("opponent") != null;
        boolean unreduced    = CANNOT_BE_REDUCED_PATTERN.matcher(text).find();
        // 17-057H Penelo scales by what was cast this turn rather than by what is on the field, so
        // the board-count groups are all null on her arm — every read of charType below has to sit
        // behind this flag.
        boolean byCast       = m.group("cast") != null;

        boolean fwd = !byCast && charType.matches("(?i)Forwards?|Characters?");
        boolean bkp = !byCast && charType.matches("(?i)Backups?|Characters?");
        boolean mon = !byCast && charType.matches("(?i)Monsters?|Characters?");
        String elementFilter = element != null ? element.toLowerCase(java.util.Locale.ROOT) : null;
        String excludeName   = m.group("excludename") != null ? m.group("excludename").trim() : null;
        Predicate<CardData> spared = c -> excludeName != null && CardFilters.meetsCardNameFilter(c, excludeName);

        return atOnce(ctx -> {
            // Read at resolution, not at parse: the parsed Consumer is reused for every
            // activation, and the count is a different turn's by the next one.
            int n = byCast ? ctx.selfCardsCastThisTurn()
                    : countOpp
                    ? ctx.countOppFieldCards(fwd, bkp, mon, job, null, category, elementFilter)
                    : ctx.countSelfFieldCards(fwd, bkp, mon, job, null, category, elementFilter);
            int damage = baseDmg * n;
            String controller = countOpp ? "opponent controls" : "you control";
            String multLabel = byCast ? "card(s) cast this turn"
                    : (element != null ? element + " " : "")
                    + (category != null ? "Category " + category + " " : "")
                    + (job != null ? "Job " + job + " " : "")
                    + charType + " " + controller;
            String condLabel = condition != null ? (condition + " ") : "";
            String scopeLabel = opponentOnly ? "opponent's " : "all ";
            String unredLabel = (excludeName != null ? " other than " + excludeName : "") + (unreduced ? " (cannot be reduced)" : "");
            ctx.logEntry("Effect: Deal " + damage + " damage (" + baseDmg + " x " + n + " "
                    + multLabel + ") to " + scopeLabel + condLabel + "Forwards" + unredLabel);
            if (damage <= 0) return;

            boolean oppIsP2 = opponentOnly && ctx.isP1();
            boolean oppIsP1 = opponentOnly && !ctx.isP1();

            if (!opponentOnly || oppIsP2) {
                List<Integer> p2Targets = new ArrayList<>();
                for (int i = 0; i < ctx.p2ForwardCount(); i++) {
                    if (!spared.test(ctx.p2Forward(i)) && meetsCondition(ctx.p2ForwardState(i), ctx.p2ForwardCurrentDamage(i),
                            ctx.isP2ForwardAttacking(i), ctx.isP2ForwardBlocking(i), condition))
                        p2Targets.add(i);
                }
                for (int i = p2Targets.size() - 1; i >= 0; i--) {
                    int idx = p2Targets.get(i);
                    if (idx < ctx.p2ForwardCount()) {
                        if (unreduced) ctx.damageP2ForwardUnreduced(idx, damage);
                        else           ctx.damageP2Forward(idx, damage);
                    }
                }
                damageActingForwards(ctx, false, damage, unreduced, meeting(condition).and(af -> !spared.test(af.card())));
            }
            if (!opponentOnly || oppIsP1) {
                List<Integer> p1Targets = new ArrayList<>();
                for (int i = 0; i < ctx.p1ForwardCount(); i++) {
                    if (!spared.test(ctx.p1Forward(i)) && meetsCondition(ctx.p1ForwardState(i), ctx.p1ForwardCurrentDamage(i),
                            ctx.isP1ForwardAttacking(i), ctx.isP1ForwardBlocking(i), condition))
                        p1Targets.add(i);
                }
                for (int i = p1Targets.size() - 1; i >= 0; i--) {
                    int idx = p1Targets.get(i);
                    if (idx < ctx.p1ForwardCount()) {
                        if (unreduced) ctx.damageP1ForwardUnreduced(idx, damage);
                        else           ctx.damageP1Forward(idx, damage);
                    }
                }
                damageActingForwards(ctx, true, damage, unreduced, meeting(condition).and(af -> !spared.test(af.card())));
            }
        });
    }
    static Consumer<GameContext> tryParseForEachJobAndNameDealDamageToForwards(String text) {
        Matcher m = FOR_EACH_JOB_AND_NAME_DEAL_DAMAGE_TO_FORWARDS.matcher(text);
        if (!m.matches()) return null;
        String job           = m.group("job").trim();
        String cardName      = m.group("cardname").trim();
        int    baseDmg       = Integer.parseInt(m.group("amount"));
        boolean opponentOnly = m.group("opponent") != null;
        return atOnce(ctx -> {
            int count = ctx.countSelfFieldCards(true, true, true, job, null)
                      + ctx.countSelfFieldCards(true, true, true, null, cardName);
            int damage = baseDmg * count;
            boolean oppIsP2 = opponentOnly && ctx.isP1();
            boolean oppIsP1 = opponentOnly && !ctx.isP1();
            String scopeLabel = opponentOnly ? "opponent's " : "all ";
            ctx.logEntry("Effect: For each Job " + job + " and Card name " + cardName
                    + " (" + count + "), deal " + damage + " damage to " + scopeLabel + "Forwards");
            if (damage <= 0) return;
            if (!opponentOnly || oppIsP2) {
                for (int i = ctx.p2ForwardCount() - 1; i >= 0; i--)
                    if (i < ctx.p2ForwardCount()) ctx.damageP2Forward(i, damage);
                damageActingForwards(ctx, false, damage, false, ANY_ACTING_FORWARD);
            }
            if (!opponentOnly || oppIsP1) {
                for (int i = ctx.p1ForwardCount() - 1; i >= 0; i--)
                    if (i < ctx.p1ForwardCount()) ctx.damageP1Forward(i, damage);
                damageActingForwards(ctx, true, damage, false, ANY_ACTING_FORWARD);
            }
        });
    }
    static Consumer<GameContext> tryParseDealBasePlusBzNameDamageToForwards(String text) {
        Matcher m = DEAL_BASE_PLUS_BZ_NAME_DAMAGE_TO_FORWARDS.matcher(text);
        if (!m.matches()) return null;
        int    base          = Integer.parseInt(m.group("base"));
        int    per           = Integer.parseInt(m.group("per"));
        String cardName      = m.group("cardname").trim();
        boolean opponentOnly = m.group("opponent") != null;
        return atOnce(ctx -> {
            int count  = ctx.countSelfBreakZoneCards(cardName, null);
            int damage = base + per * count;
            boolean oppIsP2 = opponentOnly && ctx.isP1();
            boolean oppIsP1 = opponentOnly && !ctx.isP1();
            String scopeLabel = opponentOnly ? "opponent's " : "all ";
            ctx.logEntry("Effect: Deal " + damage + " damage (" + base + " + " + per + "×" + count
                    + " [" + cardName + "] in BZ) to " + scopeLabel + "Forwards");
            if (damage <= 0) return;
            if (!opponentOnly || oppIsP2) {
                for (int i = ctx.p2ForwardCount() - 1; i >= 0; i--)
                    if (i < ctx.p2ForwardCount()) ctx.damageP2Forward(i, damage);
                damageActingForwards(ctx, false, damage, false, ANY_ACTING_FORWARD);
            }
            if (!opponentOnly || oppIsP1) {
                for (int i = ctx.p1ForwardCount() - 1; i >= 0; i--)
                    if (i < ctx.p1ForwardCount()) ctx.damageP1Forward(i, damage);
                damageActingForwards(ctx, true, damage, false, ANY_ACTING_FORWARD);
            }
        });
    }
    static Consumer<GameContext> tryParseDealHalfPowerDamageToForwards(String text) {
        Matcher m = DEAL_HALF_POWER_DAMAGE_TO_FORWARDS.matcher(text);
        if (!m.find()) return null;

        String  condition    = m.group("condition");
        boolean opponentOnly = m.group("opponent") != null;

        return atOnce(ctx -> {
            String  condLabel  = condition   != null ? (condition + " ")  : "";
            boolean oppIsP2    = opponentOnly && ctx.isP1();
            boolean oppIsP1    = opponentOnly && !ctx.isP1();
            String  scopeLabel = opponentOnly ? "opponent's " : "all ";
            ctx.logEntry("Effect: Deal each " + scopeLabel + condLabel
                    + "Forward damage equal to half power (round up to nearest 1000)");

            if (!opponentOnly || oppIsP2) {
                List<Integer> p2Targets = new ArrayList<>();
                for (int i = 0; i < ctx.p2ForwardCount(); i++) {
                    if (meetsCondition(ctx.p2ForwardState(i), ctx.p2ForwardCurrentDamage(i),
                            ctx.isP2ForwardAttacking(i), ctx.isP2ForwardBlocking(i), condition))
                        p2Targets.add(i);
                }
                for (int i = p2Targets.size() - 1; i >= 0; i--) {
                    int idx = p2Targets.get(i);
                    if (idx < ctx.p2ForwardCount())
                        ctx.damageP2Forward(idx, halfPowerDamage(ctx.p2Forward(idx).power()));
                }
                damageActingForwards(ctx, false, false, meeting(condition), af -> halfPowerDamage(af.power()));
            }

            if (!opponentOnly || oppIsP1) {
                List<Integer> p1Targets = new ArrayList<>();
                for (int i = 0; i < ctx.p1ForwardCount(); i++) {
                    if (meetsCondition(ctx.p1ForwardState(i), ctx.p1ForwardCurrentDamage(i),
                            ctx.isP1ForwardAttacking(i), ctx.isP1ForwardBlocking(i), condition))
                        p1Targets.add(i);
                }
                for (int i = p1Targets.size() - 1; i >= 0; i--) {
                    int idx = p1Targets.get(i);
                    if (idx < ctx.p1ForwardCount())
                        ctx.damageP1Forward(idx, halfPowerDamage(ctx.p1Forward(idx).power()));
                }
                damageActingForwards(ctx, true, false, meeting(condition), af -> halfPowerDamage(af.power()));
            }
        });
    }
    static Consumer<GameContext> tryParseDealPowerMinusNDamageToForwards(String text) {
        Matcher m = DEAL_POWER_MINUS_N_DAMAGE_TO_FORWARDS.matcher(text);
        if (!m.find()) return null;

        String  condition    = m.group("condition");
        boolean opponentOnly = m.group("opponent") != null;
        int     reduction    = Integer.parseInt(m.group("amount"));

        return atOnce(ctx -> {
            String  condLabel  = condition != null ? (condition + " ") : "";
            boolean oppIsP2    = opponentOnly && ctx.isP1();
            boolean oppIsP1    = opponentOnly && !ctx.isP1();
            String  scopeLabel = opponentOnly ? "opponent's " : "all ";
            ctx.logEntry("Effect: Deal each " + scopeLabel + condLabel
                    + "Forward damage equal to its power minus " + reduction);

            if (!opponentOnly || oppIsP2) {
                List<Integer> targets = new ArrayList<>();
                for (int i = 0; i < ctx.p2ForwardCount(); i++) {
                    if (meetsCondition(ctx.p2ForwardState(i), ctx.p2ForwardCurrentDamage(i),
                            ctx.isP2ForwardAttacking(i), ctx.isP2ForwardBlocking(i), condition))
                        targets.add(i);
                }
                for (int i = targets.size() - 1; i >= 0; i--) {
                    int idx = targets.get(i);
                    if (idx < ctx.p2ForwardCount())
                        ctx.damageP2Forward(idx, Math.max(0, ctx.p2Forward(idx).power() - reduction));
                }
                damageActingForwards(ctx, false, false, meeting(condition), af -> Math.max(0, af.power() - reduction));
            }

            if (!opponentOnly || oppIsP1) {
                List<Integer> targets = new ArrayList<>();
                for (int i = 0; i < ctx.p1ForwardCount(); i++) {
                    if (meetsCondition(ctx.p1ForwardState(i), ctx.p1ForwardCurrentDamage(i),
                            ctx.isP1ForwardAttacking(i), ctx.isP1ForwardBlocking(i), condition))
                        targets.add(i);
                }
                for (int i = targets.size() - 1; i >= 0; i--) {
                    int idx = targets.get(i);
                    if (idx < ctx.p1ForwardCount())
                        ctx.damageP1Forward(idx, Math.max(0, ctx.p1Forward(idx).power() - reduction));
                }
                damageActingForwards(ctx, true, false, meeting(condition), af -> Math.max(0, af.power() - reduction));
            }
        });
    }
    static Consumer<GameContext> tryParseDealHalfSourcePowerDamageToForwards(String text, CardData source) {
        Matcher m = DEAL_HALF_SOURCE_POWER_DAMAGE_TO_FORWARDS.matcher(text);
        if (!m.find()) return null;

        String  sourceName   = m.group("sourcename").trim();
        String  condition    = m.group("condition");
        boolean opponentOnly = m.group("opponent") != null;
        boolean roundUp      = "up".equalsIgnoreCase(m.group("rounding"));
        boolean self         = namesThisCard(sourceName, source);   // this very card: GameContext.powerOf

        return atOnce(ctx -> {
            int raw       = Math.max(0, self ? ctx.powerOf(source) : ctx.fieldForwardPowerByName(sourceName));
            int damage    = roundUp ? halfPowerDamage(raw) : (raw / 2 / 1000) * 1000;
            String condLabel  = condition   != null ? (condition + " ")   : "";
            boolean oppIsP2   = opponentOnly && ctx.isP1();
            boolean oppIsP1   = opponentOnly && !ctx.isP1();
            String  scopeLabel = opponentOnly ? "opponent's " : "all ";
            String  dir        = roundUp ? "up" : "down";
            ctx.logEntry("Effect: Deal " + damage + " damage (half of " + sourceName
                    + "'s power, round " + dir + ") to " + scopeLabel + condLabel + "Forwards");

            if (!opponentOnly || oppIsP2) {
                List<Integer> p2Targets = new ArrayList<>();
                for (int i = 0; i < ctx.p2ForwardCount(); i++) {
                    if (meetsCondition(ctx.p2ForwardState(i), ctx.p2ForwardCurrentDamage(i),
                            ctx.isP2ForwardAttacking(i), ctx.isP2ForwardBlocking(i), condition))
                        p2Targets.add(i);
                }
                for (int i = p2Targets.size() - 1; i >= 0; i--) {
                    int idx = p2Targets.get(i);
                    if (idx < ctx.p2ForwardCount())
                        ctx.damageP2Forward(idx, damage);
                }
                damageActingForwards(ctx, false, damage, false, meeting(condition));
            }

            if (!opponentOnly || oppIsP1) {
                List<Integer> p1Targets = new ArrayList<>();
                for (int i = 0; i < ctx.p1ForwardCount(); i++) {
                    if (meetsCondition(ctx.p1ForwardState(i), ctx.p1ForwardCurrentDamage(i),
                            ctx.isP1ForwardAttacking(i), ctx.isP1ForwardBlocking(i), condition))
                        p1Targets.add(i);
                }
                for (int i = p1Targets.size() - 1; i >= 0; i--) {
                    int idx = p1Targets.get(i);
                    if (idx < ctx.p1ForwardCount())
                        ctx.damageP1Forward(idx, damage);
                }
                damageActingForwards(ctx, true, damage, false, meeting(condition));
            }
        });
    }
    static Consumer<GameContext> tryParseDamageToCombatBlocker(String text) {
        Matcher m = DAMAGE_TO_COMBAT_BLOCKER.matcher(text);
        if (!m.find()) return null;
        int    damage = Integer.parseInt(m.group("amount"));
        String name   = m.group("name").trim();
        return damageCombatBlockerOf(name, damage);
    }
    /**
     * Parses 9-018R Bergan's "deal N damage to the Forward that blocks or is blocked by [Self]."
     * Against a party it blocks the damage is aimed at the party as one unit, so the ability's
     * controller splits it among the members, as they would the blocker's battle damage.
     */
    static Consumer<GameContext> tryParseDamageToBattlePartner(String text, CardData source) {
        if (source == null) return null;
        Matcher m = DAMAGE_TO_BATTLE_PARTNER.matcher(text.trim());
        if (!m.matches() || !m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        int damage = Integer.parseInt(m.group("amount"));
        return ctx -> {
            List<ForwardTarget> partners = ctx.combatBattlePartnersOf(source);
            if (partners.isEmpty()) {
                ctx.logEntry("Effect: " + source.name() + " is not in a Battle — no damage dealt");
                return;
            }
            ctx.logEntry("Effect: Deal " + damage + " damage to the " + (partners.size() == 1 ? "Forward" : "party")
                    + " in Battle with " + source.name());
            dealDivided(ctx, partners, new DamageDivision(c -> damage, false).settle(ctx, partners, ctx::targetCard), false);
        };
    }
    /**
     * Parses 2-013C Ninja's "deal the blocking Forward 2000 damage." — the damage twin of
     * "break the blocking Forward" (6-088L Estinien), fired by the same "is blocked" trigger.
     *
     * <p>The sentence names no attacker because the card <em>is</em> the attacker: "the blocking
     * Forward" is whoever blocked this source. That makes it the same question
     * {@link #tryParseDamageToCombatBlocker} answers for the printings that state the name
     * outright, so it resolves through the same lookup with the source standing in — the two
     * wordings cannot end up disagreeing about who the blocker is, and no new primitive is needed.
     *
     * <p>Distinct from "Choose 1 blocking Forward. Deal it N damage." (21-029R Squall), where there
     * may be several blockers and the player picks.
     */
    static Consumer<GameContext> tryParseDamageBlockingForward(String text, CardData source) {
        if (source == null) return null;
        Matcher m = DAMAGE_BLOCKING_FORWARD.matcher(text.trim());
        if (!m.matches()) return null;
        return damageCombatBlockerOf(source.name(), Integer.parseInt(m.group("amount")));
    }
    /**
     * Parses 25-049C Yuffie's "deal N damage for each [Name] Counter placed on Yuffie to the
     * blocking Forward. Then, remove all [Name] Counters from Yuffie." — the counter-scaled
     * relative of {@link #tryParseDamageBlockingForward}, resolved through the same blocker lookup.
     *
     * <p>The count is read at resolution rather than carried in as an {@code xValue}: that channel
     * belongs to action abilities, which name a {@code counterScaleName} when they are activated,
     * and this is an auto ability with no such step. Reading it here is also what makes the order
     * inside the effect right — the counters are counted, spent on damage, and only then cleared.
     *
     * <p>Both halves must agree about which counter on which card, or the sentence is declined:
     * see {@link ActionResolverPatterns#DAMAGE_BLOCKING_FORWARD_PER_COUNTER_THEN_CLEAR} for why it
     * is claimed whole or not at all.
     */
    static Consumer<GameContext> tryParseDamageBlockingForwardPerCounterThenClear(String text, CardData source) {
        if (source == null) return null;
        Matcher m = DAMAGE_BLOCKING_FORWARD_PER_COUNTER_THEN_CLEAR.matcher(text.trim());
        if (!m.matches()) return null;
        String counterName = m.group("counterName").trim();
        if (!counterName.equalsIgnoreCase(m.group("removeName").trim())) return null;
        if (!source.name().equalsIgnoreCase(m.group("counterTarget").trim())) return null;
        if (!source.name().equalsIgnoreCase(m.group("removeTarget").trim()))  return null;
        int perUnit = Integer.parseInt(m.group("perunit"));
        Consumer<GameContext> damage = damageCombatBlockerOf(source.name(),
                ctx -> perUnit * Math.max(0, ctx.getCounters(source, counterName)));
        return ctx -> {
            damage.accept(ctx);
            int held = ctx.getCounters(source, counterName);
            if (held > 0) ctx.removeCounters(source, counterName, held);
        };
    }
    /** Deals {@code damage} to whichever Forward is currently blocking {@code attackerName}. */
    private static Consumer<GameContext> damageCombatBlockerOf(String attackerName, int damage) {
        return damageCombatBlockerOf(attackerName, ctx -> damage);
    }
    /**
     * As above, with the amount worked out when the effect resolves rather than when it is parsed —
     * Yuffie's damage scales off a counter that is still being added to while the attack is
     * declared, so the number is not knowable at parse time.
     */
    private static Consumer<GameContext> damageCombatBlockerOf(String attackerName,
            ToIntFunction<GameContext> amount) {
        return ctx -> {
            int damage = amount.applyAsInt(ctx);
            ForwardTarget blocker = ctx.combatBlockerOf(attackerName);
            if (blocker == null) {
                ctx.logEntry("Effect: Deal " + damage + " damage to blocker of " + attackerName + " — no blocker");
                return;
            }
            if (damage <= 0) {
                ctx.logEntry("Effect: Deal 0 damage to Forward blocking " + attackerName + " — nothing to scale off");
                return;
            }
            ctx.logEntry("Effect: Deal " + damage + " damage to Forward blocking " + attackerName);
            ctx.damageTarget(blocker, damage);
        };
    }
    static Consumer<GameContext> tryParseDoubleOutgoingDamageThisTurn(String text, CardData source) {
        if (source == null) return null;
        Matcher m = DOUBLE_OUTGOING_DAMAGE_THIS_TURN.matcher(text);
        if (!m.find()) return null;
        if (!m.group("subject").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> ctx.doubleOutgoingDamage(source);
    }
    static Consumer<GameContext> tryParseDoubleOpponentIncomingDamageThisTurn(String text) {
        if (!DOUBLE_OPPONENT_INCOMING_DAMAGE_THIS_TURN.matcher(text).find()) return null;
        return ctx -> ctx.doubleOpponentForwardIncomingDamage();
    }
    static Consumer<GameContext> tryParseSelfOutgoingDmgBoostThisTurn(String text, CardData source) {
        if (source == null) return null;
        Matcher m = SELF_OUTGOING_DMG_BOOST_THIS_TURN.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("subject").trim().equalsIgnoreCase(source.name())) return null;
        int amount = Integer.parseInt(m.group("amount"));
        return ctx -> ctx.boostSelfOutgoingDamageThisTurn(source, amount);
    }
    static Consumer<GameContext> tryParseGainOutgoingDmgBoostUntilEot(String text, CardData source) {
        if (source == null) return null;
        Matcher m = GAINS_OUTGOING_DMG_BOOST_UNTIL_EOT.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("subject").trim().equalsIgnoreCase(source.name())) return null;
        if (!m.group("inner").trim().equalsIgnoreCase(source.name())) return null;
        int amount = Integer.parseInt(m.group("amount"));
        return ctx -> {
            ctx.logEntry(source.name() + " gains \"deals damage to a Forward — damage +" + amount
                    + "\" until end of turn");
            ctx.boostSelfOutgoingDamageThisTurn(source, amount);
        };
    }
    static Consumer<GameContext> tryParseAllForwardIncomingDmgIncreaseThisTurn(String text) {
        Matcher m = ALL_FORWARD_INCOMING_DMG_INCREASE_THIS_TURN.matcher(text);
        if (!m.find()) return null;
        int amount = Integer.parseInt(m.group("amount"));
        return ctx -> ctx.increaseAllForwardIncomingDamage(amount);
    }
    static Consumer<GameContext> tryParseDoubleOutgoingDamageThisTurnAlt(String text, CardData source) {
        if (source == null) return null;
        Matcher m = DOUBLE_OUTGOING_DAMAGE_THIS_TURN_ALT.matcher(text);
        if (!m.find()) return null;
        if (!m.group("subject").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> ctx.doubleOutgoingDamage(source);
    }
    static Consumer<GameContext> tryParseAllOwnForwardsNullifyAbilityDamage(String text) {
        Matcher m = ALL_OWN_FORWARDS_NULLIFY_ABILITY_DAMAGE_PATTERN.matcher(text.trim());
        if (!m.matches()) return null;
        // "or an ability" is printed on B-047 Leviathan and absent on 6-125R, and the difference is
        // the effect: the older card blanks Summon damage only.
        final boolean alsoAbilities = m.group("abilities") != null;
        return ctx -> {
            ctx.logEntry("Effect: All own Forwards — damage from Summon"
                    + (alsoAbilities ? "s/abilities" : "s") + " becomes 0 this turn");
            // "If a Forward you control is dealt damage" is asked as each damage is dealt, so a Forward
            // that arrives later in the turn is covered too.
            if (alsoAbilities) ctx.shieldOwnForwardsAbilityDamageFilter(c -> true);
            else               ctx.shieldOwnForwardsSummonDamage();
        };
    }
    /**
     * Parses "During this turn, if a Job [X] or Card Name [Y] you control is dealt damage by a
     * Summon or an ability, the damage becomes 0 instead." — a persistent turn-scoped filter, so
     * it also covers matching Forwards that enter the field after resolution.
     */
    static Consumer<GameContext> tryParseOwnJobOrNameNullifyAbilityDamage(String text) {
        Matcher m = OWN_JOB_OR_NAME_NULLIFY_ABILITY_DAMAGE_PATTERN.matcher(text.trim());
        if (!m.matches()) return null;
        String job = m.group("job").trim();
        String cardName = m.group("cardname").trim();
        return ctx -> {
            ctx.logEntry("Effect: Own Job " + job + " / Card Name " + cardName
                + " — damage from Summons/abilities becomes 0 this turn");
            // The Job is read at damage time rather than now: the shield outlives this resolution
            // and is asked about Forwards on the field, so a Job granted or stripped in between
            // has to count. Capturing ctx is what makes that possible — it stays live on the same
            // board for as long as the turn-scoped filter does.
            ctx.shieldOwnForwardsAbilityDamageFilter(
                c -> ctx.effectiveHasJob(c, job) || c.name().equalsIgnoreCase(cardName));
        };
    }
    /** Parses "[Self] breaks after the attack or the block and doesn't deal any damage." */
    static Consumer<GameContext> tryParseBreaksAfterCombatNoDamage(String text, CardData source) {
        if (source == null) return null;
        Matcher m = SOURCE_BREAKS_AFTER_COMBAT_NO_DAMAGE.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.logEntry("Effect: " + source.name() + " breaks after the battle and deals no damage");
            ctx.breakAfterCombatAndDealNoDamage(source);
        };
    }
    /**
     * Parses "&lt;name&gt; deals your opponent N point(s) of damage." — flips from opponent's deck to
     * their damage zone. A subject that is not a card name ({@link #namesTheDealer}) declines: it is
     * whatever came in front of the damage, not the card dealing it.
     */
    static Consumer<GameContext> tryParseDealPlayerDamageToOpponent(String text, CardData source) {
        Matcher m = DEAL_PLAYER_DAMAGE_TO_OPPONENT.matcher(text);
        if (!m.matches()) return null;
        String subject = m.group("subject");
        if (subject != null && !namesTheDealer(subject.trim(), source)) return null;
        // Whichever word order the printing used put the number in a different group.
        int amount = Integer.parseInt(m.group("amount") != null ? m.group("amount") : m.group("amountTo"));
        // The card the printing names deals the damage, and what watches it deal damage answers
        // (rule 15.1.1.9.10). A bare "Deal your opponent …" names no dealer, nor does a stand-in
        // subject that is not the source's own name.
        CardData dealer = subject != null && source != null && subject.trim().equalsIgnoreCase(source.name())
                ? source : null;
        return ctx -> {
            ctx.logEntry("Effect: Deal " + amount + " damage to opponent");
            if (ctx.dealDamageToOpponent(amount) > 0 && dealer != null) ctx.fireDealtDamageToOpponent(dealer);
        };
    }
    /** The lowercase words a card name carries: "Warrior of Light", "Adrammelech, the Wroth", "Man in Black", "Semblance of a Lion". */
    private static final Set<String> NAME_PARTICLES = Set.of("of", "the", "a", "in");

    /**
     * Whether {@code subject} can be the card dealing the damage: {@code source}'s own name, or —
     * for an ability copied onto another card, or a stand-in source — something shaped like a card
     * name: capitalised, free of clause punctuation, and with no lowercase word but a name's
     * particles or an apostrophe word ("l'Cie"). What stands in front of the damage when it is not
     * the dealer fails one of those: a condition ("if …, Jecht"), a second sentence ("Cloud. Cancel
     * its effect. Cloud"), a second effect ("draw 1 card and Sophie").
     */
    static boolean namesTheDealer(String subject, CardData source) {
        if (source != null && subject.equalsIgnoreCase(source.name())) return true;
        if (subject.isEmpty() || !Character.isUpperCase(subject.charAt(0))) return false;
        if (subject.chars().anyMatch(c -> c == ',' || c == '.' || c == ';' || c == ':')) return false;
        for (String word : subject.split("\\s+"))
            if (Character.isLowerCase(word.charAt(0)) && !NAME_PARTICLES.contains(word) && word.indexOf('\'') < 0)
                return false;
        return true;
    }

    /** Parses "&lt;name&gt; deals you N point(s) of damage." — flips from ability user's deck to their damage zone. */
    static Consumer<GameContext> tryParseDealPlayerDamageToSelf(String text) {
        Matcher m = DEAL_PLAYER_DAMAGE_TO_SELF.matcher(text);
        if (!m.matches()) return null;
        int amount = Integer.parseInt(m.group("amount"));
        return ctx -> {
            ctx.logEntry("Effect: Deal " + amount + " damage to self");
            ctx.dealDamageToSelf(amount);
        };
    }
    /** Parses "Each player selects 1 Forward they control. Deal them N damage." */
    static Consumer<GameContext> tryParseEachPlayerSelectForwardDamage(String text) {
        Matcher m = EACH_PLAYER_SELECT_FORWARD_DAMAGE.matcher(text);
        if (!m.find()) return null;
        int amount = Integer.parseInt(m.group("amount"));
        return ctx -> {
            ctx.logEntry("Effect: Each player selects 1 Forward they control. Deal them " + amount + " damage");
            ctx.eachPlayerSelectForwardAndDamage(amount);
        };
    }
    /** Parses "Choose 1 card with EX Burst in your Damage Zone. You may trigger its EX Burst effect." */
    static Consumer<GameContext> tryParseChooseExBurstFromDamageZone(String text) {
        if (!CHOOSE_EX_BURST_FROM_DAMAGE_ZONE.matcher(text.trim()).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Choose EX Burst from Damage Zone — trigger on stack");
            ctx.triggerExBurstFromDamageZone();
        };
    }
    /**
     * Parses the Leviathan/Larsa/Strago Damage-Zone-swap pattern. Pulls one card from the ability
     * user's Damage Zone to their hand, optionally draws 1 (Leviathan), then returns one card
     * from hand to the Damage Zone with its EX Burst suppressed.
     */
    static Consumer<GameContext> tryParseDamageZoneSwap(String text) {
        Matcher m = DAMAGE_ZONE_SWAP_PATTERN.matcher(text.trim());
        if (!m.matches()) return null;
        boolean drawBetween = m.group("draw") != null;
        return ctx -> {
            ctx.logEntry("Effect: Damage Zone swap" + (drawBetween ? " (+ draw 1)" : ""));
            ctx.swapDamageZoneCardWithHandCard(drawBetween);
        };
    }
    /**
     * Parses "if [CardName] has received N damage or more, draw M card(s)." —
     * the inner effect of "At the end of each player's turn, …" auto abilities. The damage is the
     * source's own ({@link #ownDamageReceived}).
     */
    static Consumer<GameContext> tryParseIfSelfFwdReceivedDamageDraw(String text, CardData source) {
        if (source == null) return null;
        Matcher m = IF_SELF_FWD_RECEIVED_DAMAGE_DRAW.matcher(text.trim());
        if (!m.matches()) return null;
        String targetName = m.group("cardname").trim();
        if (!targetName.equalsIgnoreCase(source.name())) return null;
        int minDamage = Integer.parseInt(m.group("damage"));
        int drawCount = Integer.parseInt(m.group("draw"));
        return ctx -> {
            int dmg = ownDamageReceived(source, ctx);
            if (dmg < minDamage) return;
            ctx.logEntry(source.name() + " — draw " + drawCount + " (" + dmg + " damage)");
            ctx.drawCards(drawCount);
        };
    }
    /** The damage {@code source}, this very card, has received as a Forward; 0 when it is not one now. */
    static int ownDamageReceived(CardData source, GameContext ctx) {
        ForwardTarget at = ctx.fieldSlotOf(source);
        return at == null ? 0 : damageOn(ctx, at);
    }

    /** The damage standing on the Forward at {@code t}, which it received this turn; 0 for a card that is not one now. */
    static int damageOn(GameContext ctx, ForwardTarget t) {
        if (t.zone() == ForwardTarget.CardZone.FORWARD)
            return t.isP1() ? ctx.p1ForwardCurrentDamage(t.idx()) : ctx.p2ForwardCurrentDamage(t.idx());
        GameContext.ActingForward af = actingForwardAt(ctx, t);
        return af == null ? 0 : af.damage();
    }
    /**
     * Parses "If you have received N points of damage, put [CardName] into the Break Zone."
     * The returned consumer checks {@link GameContext#selfDamageCount()} at fire time against the threshold;
     * callers should invoke it whenever the controlling player's damage zone grows, and as the card enters
     * the field.
     */
    static Consumer<GameContext> tryParseIfSelfDamagePointsPutToBreakZone(String text, CardData source) {
        if (source == null) return null;
        Matcher m = IF_SELF_DAMAGE_POINTS_PUT_TO_BREAK_ZONE.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        int threshold = Integer.parseInt(m.group("points"));
        return ctx -> {
            if (ctx.selfDamageCount() < threshold) return;
            ctx.logEntry("Effect: " + source.name() + " — Break Zone (received " + threshold + " damage)");
            ctx.putSourceIntoBreakZone(source);
        };
    }
    /** As above, or {@code null} too while {@code received} is short of the threshold. */
    static Consumer<GameContext> tryParseIfSelfDamagePointsPutToBreakZone(String text, CardData source, int received) {
        Matcher m = IF_SELF_DAMAGE_POINTS_PUT_TO_BREAK_ZONE.matcher(text.trim());
        return m.matches() && received >= Integer.parseInt(m.group("points"))
                ? tryParseIfSelfDamagePointsPutToBreakZone(text, source) : null;
    }
    /**
     * Parses "Choose 1 auto-ability. Cancel its effect. If the cancelled auto-ability triggered
     * from a Forward, deal that Forward N damage."
     */
    static Consumer<GameContext> tryParseCancelAutoAbilityAndDamageIfForward(String text) {
        Matcher m = CANCEL_AUTO_ABILITY_DAMAGE_IF_FORWARD.matcher(text);
        if (!m.find()) return null;
        int damage = Integer.parseInt(m.group("amount"));
        return ctx -> {
            ctx.logEntry("Effect: Choose 1 auto-ability — cancel it; if triggered from a Forward, deal " + damage + " damage");
            ctx.cancelAutoAbilityAndDamageSourceIfForward(damage);
        };
    }
    /**
     * Parses the EX Burst compound effect:
     * "Choose up to 1 Forward from your Break Zone of cost ≤ damage dealt → hand;
     *  opponent selects 1 Forward of cost ≤ damage dealt → Break Zone."
     */
    static Consumer<GameContext> tryParseBzFwdToHandOppFwdToBzByDamage(String text) {
        if (!BZ_FWD_TO_HAND_OPP_FWD_TO_BZ_BY_DAMAGE.matcher(text).find()) return null;
        return ctx -> {
            int dmg = ctx.selfDamageCount();
            ctx.logEntry("Effect: own BZ Forward cost ≤ " + dmg + " → hand; opponent Forward cost ≤ " + dmg + " → BZ");
            List<ForwardTarget> bzTs = ctx.selectCharactersFromBreakZone(
                    1, true, false, false, null, null, dmg, "less", -1, null,
                    true, false, false, null, null, null, null, false, null, false);
            sortedByIdxDesc(bzTs, true) .forEach(ctx::addTargetToHand);
            sortedByIdxDesc(bzTs, false).forEach(ctx::addTargetToHand);
            // "Your opponent selects": the opponent picks which of their own Forwards to lose.
            List<ForwardTarget> oppTs = ctx.opponentSelectsOwnCharacters(1, false, null, null, null,
                    dmg, "less", true, false, false, "1 Forward of cost " + dmg + " or less");
            eachAtOnce(ctx, oppTs, ctx::forceTargetToBreakZone);
        };
    }
    /**
     * Parses "Choose 1 Forward you control. Until the end of the turn, it gains +N power[,
     * keywords] and "&lt;protection&gt;"…. If your opponent has received M points of damage or
     * more, all the Forwards you control gain all previous effects instead." (Black Tortoise
     * EX Burst) — single-target buff that upgrades to all own Forwards at the damage threshold.
     */
    static Consumer<GameContext> tryParseChooseOwnFwdBoostProtectionsOrAllIfDmg(String text) {
        Matcher m = CHOOSE_OWN_FWD_BOOST_PROTECTIONS_OR_ALL_IF_DMG.matcher(text.trim());
        if (!m.matches()) return null;
        int amount    = Integer.parseInt(m.group("amount"));
        int dmgThresh = Integer.parseInt(m.group("dmg"));
        EnumSet<CardData.Trait> traits = m.group("traits") != null
                ? parseTraits(m.group("traits")) : EnumSet.noneOf(CardData.Trait.class);
        if (!addQuotedProtectionTraits(m.group("quotes"), traits)) return null;
        final EnumSet<CardData.Trait> grant = traits;
        return ctx -> {
            if (ctx.opponentDamageCount() >= dmgThresh) {
                ctx.logEntry("Effect: opponent has received " + dmgThresh + "+ damage — all own Forwards gain +"
                        + amount + " power and protections until end of turn");
                ctx.applyMassFieldPowerBoost(amount, true, false, false, true, null, -1, null, null, null);
                ctx.applyMassFieldKeywordGrant(grant, true, false, false, true, null, -1, null, null);
            } else {
                ctx.logEntry("Effect: Choose 1 own Forward — +" + amount + " power and protections until end of turn");
                List<ForwardTarget> ts = selectTargets(ctx, 1, false, false, true, null, null, null, false, false,
                        -1, null, -1, null, true, false, false, null, null, null, null, false, null, false);
                ts.forEach(t -> ctx.boostTarget(t, amount, grant));
            }
        };
    }
    /**
     * Parses standalone "negate all damage" effects:
     * <ul>
     *   <li>"Negate all damage dealt to all the Forwards you control."</li>
     *   <li>"Activate all the Forwards you control and negate all damage dealt to them."</li>
     * </ul>
     * Must be tried before {@link #tryParseAllFieldEffect} so the compound activate+negate form
     * is not swallowed by the simpler activate-all matcher.
     */
    static Consumer<GameContext> tryParseNegateAllDamage(String text) {
        if (STANDALONE_ACTIVATE_AND_NEGATE_DAMAGE_OWN.matcher(text).find()) {
            return ctx -> {
                ctx.logEntry("Effect: Activate all own Forwards and negate their damage");
                ctx.applyMassFieldEffect(GameContext.MassAction.ACTIVATE,
                        true, false, false, false, true, null, -1, null, -1, null, null);
                ctx.negateAllDamageOwnForwards();
            };
        }
        if (STANDALONE_NEGATE_DAMAGE_OWN.matcher(text).find()) {
            return ctx -> {
                ctx.logEntry("Effect: Negate all damage on own Forwards");
                ctx.negateAllDamageOwnForwards();
            };
        }
        return null;
    }
    static Consumer<GameContext> tryParsePlayerNextDamageZero(String text) {
        if (!PLAYER_NEXT_DAMAGE_ZERO.matcher(text).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: next damage to you becomes 0 this turn");
            ctx.shieldPlayerNextDamage();
        };
    }
    /**
     * Parses "During this turn, the next damage dealt to you becomes 0 and deal [Name] N damage
     * instead." (Auron) — player shield whose consumption redirects the damage to the named Forward.
     */
    static Consumer<GameContext> tryParsePlayerNextDamageZeroRedirect(String text) {
        Matcher m = PLAYER_NEXT_DAMAGE_ZERO_REDIRECT.matcher(text);
        if (!m.find()) return null;
        String name = m.group("name").trim();
        int    dmg  = Integer.parseInt(m.group("dmg"));
        return ctx -> {
            ctx.logEntry("Effect: next damage to you becomes 0 this turn — " + name
                + " takes " + dmg + " damage instead");
            ctx.shieldPlayerNextDamageRedirect(name, dmg);
        };
    }
    /**
     * The Forward a damage shield names: the ability's own card when {@code cardName} is its name —
     * that one card, wherever other copies stand — and otherwise the first Forward of that name, the
     * controller's own first. {@code null}, and logged, when it is not on the field.
     */
    private static ForwardTarget namedByShield(GameContext ctx, String cardName, CardData source) {
        ForwardTarget named = null;
        if (source != null && source.name().equalsIgnoreCase(cardName)) {
            named = ctx.fieldSlotOf(source);
        } else {
            for (boolean p1 : new boolean[] { ctx.isP1(), !ctx.isP1() }) {
                for (int i = 0; named == null && i < (p1 ? ctx.p1ForwardCount() : ctx.p2ForwardCount()); i++)
                    if ((p1 ? ctx.p1Forward(i) : ctx.p2Forward(i)).name().equalsIgnoreCase(cardName))
                        named = new ForwardTarget(p1, i, ForwardTarget.CardZone.FORWARD);
                for (GameContext.ActingForward af : ctx.actingForwards(p1))
                    if (named == null && af.card().name().equalsIgnoreCase(cardName)) named = af.slot();
            }
        }
        if (named == null) ctx.logEntry(cardName + " is not on the field — nothing to shield");
        return named;
    }

    /**
     * Parses the three standalone damage-shield effects that apply globally or to a named card:
     * <ul>
     *   <li>Non-lethal protection for all active-player Forwards.</li>
     *   <li>Global incoming-damage reduction for all active-player Forwards.</li>
     *   <li>Nullify ability/Summon damage for a specific named Forward.</li>
     * </ul>
     */
    static Consumer<GameContext> tryParseStandaloneDamageShields(String text, CardData source) {
        // "During this turn, if a Forward you control is dealt damage less than its power, the damage becomes 0 instead."
        if (STANDALONE_NONLETHAL_PROTECTION.matcher(text).find()) {
            return ctx -> {
                ctx.logEntry("Effect: Non-lethal protection for your Forwards this turn");
                ctx.shieldActivePlayerNonLethal();
            };
        }

        // "During this turn, if a Forward you control is dealt damage, reduce the damage by N instead."
        Matcher globalRedM = STANDALONE_GLOBAL_DMG_REDUCTION.matcher(text);
        if (globalRedM.find()) {
            int reduction = Integer.parseInt(globalRedM.group("reduction"));
            return ctx -> {
                ctx.logEntry("Effect: All your Forwards take " + reduction + " less damage this turn");
                ctx.shieldActivePlayerDamageReduction(reduction);
            };
        }

        // "During this turn, if <cardName> is dealt damage by your opponent's Summons or abilities, the damage becomes 0 instead."
        Matcher nullifyM = STANDALONE_NULLIFY_ABILITY_DAMAGE.matcher(text);
        if (nullifyM.find()) {
            String cardName = nullifyM.group("card").trim();
            return ctx -> {
                ctx.logEntry("Effect: " + cardName + " — damage from opposing Summons and abilities becomes 0 this turn");
                ForwardTarget named = namedByShield(ctx, cardName, source);
                if (named != null) ctx.shieldAbilityDamage(named);
            };
        }

        // "The damage dealt to Forwards opponent controls cannot be reduced this turn."
        if (STANDALONE_DISABLE_OPPONENT_DMG_REDUCTION.matcher(text).find()) {
            return ctx -> {
                ctx.logEntry("Effect: Opponent's Forwards cannot benefit from damage reduction this turn");
                ctx.disableOpponentDamageReduction();
            };
        }

        // "This damage cannot be reduced." — modifier on a preceding damage sentence.
        // The actual unreduced routing is handled at the damage call site; this entry
        // prevents the "not yet implemented" log when it appears as a secondary followup.
        if (CANNOT_BE_REDUCED_PATTERN.matcher(text).find()) {
            return ctx -> {};
        }

        // "During this turn, the next damage dealt to [name] becomes 0 instead."
        Matcher namedZeroM = STANDALONE_SHIELD_NEXT_DMG_ZERO_NAMED.matcher(text);
        if (namedZeroM.find()) {
            String cardName = namedZeroM.group("name").trim();
            String dealtBy = namedZeroM.group("source");
            boolean fromForwards = dealtBy != null && dealtBy.toLowerCase(Locale.ROOT).endsWith("forward");
            BiConsumer<GameContext, ForwardTarget> shield =
                    dealtBy == null ? GameContext::shieldNextIncomingDamage
                    : fromForwards ? GameContext::shieldNextDamageFromForward
                                   : GameContext::shieldNextEffectDamage;
            return ctx -> {
                ctx.logEntry("Effect: " + cardName + " — next damage"
                        + (dealtBy == null ? "" : fromForwards ? " from a Forward" : " from a Summon or ability")
                        + " becomes 0");
                ForwardTarget named = namedByShield(ctx, cardName, source);
                if (named != null) shield.accept(ctx, named);
            };
        }

        // "During this turn, the next damage dealt to [name] is reduced by N instead."
        Matcher namedRedM = STANDALONE_SHIELD_NEXT_DMG_REDUCTION_NAMED.matcher(text);
        if (namedRedM.find()) {
            String cardName = namedRedM.group("name").trim();
            int reduction   = Integer.parseInt(namedRedM.group("reduction"));
            return ctx -> {
                ctx.logEntry("Effect: " + cardName + " — next damage reduced by " + reduction);
                ForwardTarget named = namedByShield(ctx, cardName, source);
                if (named != null) ctx.shieldNextIncomingDamageReduction(named, reduction);
            };
        }

        return null;
    }
    /**
     * Parses "Choose 1 Forward opponent controls which has been dealt damage this turn.
     * If that Forward has a special ability or an action ability, break it."
     */
    static Consumer<GameContext> tryParseChooseOppDamagedFwdIfHasAbilityBreak(String text) {
        if (!CHOOSE_OPP_DAMAGED_FWD_IF_HAS_ABILITY_BREAK.matcher(text.trim()).matches()) return null;
        return ctx -> {
            ctx.logEntry("Choose 1 damaged opponent Forward — break if has special/action ability");
            List<ForwardTarget> ts = selectTargets(ctx, 1, false, true, false,
                    "damaged", null, null, false, false, -1, null, -1, null,
                    true, false, false, null, null, null, null, false, null, false);
            if (ts.isEmpty()) return;
            ForwardTarget t = ts.get(0);
            CardData chosen = fieldCardAt(ctx, t);
            if (chosen == null) return;
            if (chosen.actionAbilities().isEmpty()) {
                ctx.logEntry(chosen.name() + " has no special/action ability — not broken");
            } else {
                ctx.breakTarget(t);
            }
        };
    }
    /**
     * Parses "Choose 1 Forward. [CardName] deals you N point(s) of damage.
     * If the cost of the Forward is equal to or less than the damage you have received, break it."
     *
     * <p>Chooses any Forward, deals N self-damage, then breaks the chosen Forward if its cost
     * is ≤ the ability user's damage count (measured after the damage is dealt).
     */
    static Consumer<GameContext> tryParseChooseForwardDealSelfDamageBreakIfCostLeDamage(String text) {
        Matcher m = CHOOSE_FORWARD_DEAL_SELF_DAMAGE_BREAK_IF_COST_LE_DAMAGE.matcher(text.trim());
        if (!m.find()) return null;
        final String dealerName = m.group("name").trim();
        final int damageAmount  = Integer.parseInt(m.group("amount"));
        return ctx -> {
            ctx.logEntry("Effect: Choose 1 Forward — " + dealerName + " deals you " + damageAmount + " damage, then break it if cost ≤ damage");
            List<ForwardTarget> ts = selectTargets(ctx, 1, false,
                    false, false, null, null, null, false, false,
                    -1, null, -1, null,
                    true, false, false,
                    null, null, null, null, false, null, false);
            if (ts.isEmpty()) return;
            ForwardTarget target = ts.get(0);
            ctx.dealDamageToSelf(damageAmount);
            CardData chosen = fieldCardAt(ctx, target);
            int chosenCost = chosen != null ? chosen.cost() : -1;
            // The ability user's damage, not P1's — "the damage you have received" is the
            // controller's, and the log line below already called it "own damage zone".
            int dmgCount   = ctx.selfDamageCount();
            ctx.logEntry(dealerName + " damage dealt — own damage zone: " + dmgCount
                    + ", chosen Forward cost: " + chosenCost);
            if (chosenCost >= 0 && chosenCost <= dmgCount) {
                ctx.breakTarget(target);
            }
        };
    }
}
