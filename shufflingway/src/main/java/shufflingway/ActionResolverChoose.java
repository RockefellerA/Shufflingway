package shufflingway;

import static shufflingway.ActionResolverPatterns.*;

import static shufflingway.ActionResolver.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntBiFunction;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Choose parsers split out of {@link ActionResolver}.
 *
 * <p>Bodies only: {@code ActionResolver} keeps every dispatch chain and calls these
 * through a wildcard static import, so call order -- which is load-bearing, because
 * matchers use {@code find()} -- is unchanged.
 */
final class ActionResolverChoose {

	private ActionResolverChoose() {}


    // =========================================================================================
    // Two Break-Zone Forwards; select following actions
    // =========================================================================================
    /**
     * Parses Mont Leonis 22-113L's Break Zone recursion — see
     * {@link ActionResolverPatterns#CHOOSE_TWO_BZ_FWD_PLAY_IF_CONTROL}.
     *
     * <p>Two rulings shape this, both from the official FAQ:
     * <ul>
     *   <li>Unless <em>both</em> Forwards can be chosen the auto-ability is never placed on the
     *       stack, so the effect checks the Break Zone up front and does nothing at all rather
     *       than opening a dialog for a single target.</li>
     *   <li>The control condition governs the whole tail: too few Backups means no play, no trait
     *       grant, and no sacrifice either.</li>
     * </ul>
     *
     * <p>Targets are still chosen before the condition is tested, which is the printed order —
     * the condition sits in a later sentence than the choose.
     */
    static Consumer<GameContext> tryParseChooseTwoBzFwdPlayIfControl(String text, CardData source) {
        Matcher m = CHOOSE_TWO_BZ_FWD_PLAY_IF_CONTROL.matcher(text.trim());
        if (!m.find()) return null;

        ControlCondition cc = CardData.parseControlCondition(m.group("cond").trim());
        if (cc == null) return null;

        CardData.Trait trait = switch (m.group("trait").toLowerCase(java.util.Locale.ROOT).replace(" ", "_")) {
            case "haste"        -> CardData.Trait.HASTE;
            case "brave"        -> CardData.Trait.BRAVE;
            case "first_strike" -> CardData.Trait.FIRST_STRIKE;
            default             -> null;
        };
        if (trait == null) return null;

        String elem1 = m.group("elem1").toLowerCase(java.util.Locale.ROOT);
        String elem2 = m.group("elem2").toLowerCase(java.util.Locale.ROOT);
        int    cost1 = Integer.parseInt(m.group("cost1"));
        int    cost2 = Integer.parseInt(m.group("cost2"));

        int     sacCount = m.group("sacn") != null ? Integer.parseInt(m.group("sacn")) : 0;
        String  sacType  = m.group("sactype") != null ? m.group("sactype") : null;
        boolean sacFwd = sacType != null && sacType.matches("(?i)Forwards?|Characters?");
        boolean sacBkp = sacType != null && sacType.matches("(?i)Backups?|Characters?");
        boolean sacMon = sacType != null && sacType.matches("(?i)Monsters?|Characters?");

        String label = "Choose 1 " + m.group("elem1") + " Forward of cost " + cost1 + " or less and 1 "
                + m.group("elem2") + " Forward of cost " + cost2 + " or less in your Break Zone";

        return ctx -> {
            // The ability only goes on the stack when both Forwards are available, so a Break Zone
            // that cannot supply both produces no dialog at all.
            int narrowPool = ctx.countSelfBreakZoneMatching(true, false, false, false, elem1, cost1);
            int widePool   = ctx.countSelfBreakZoneMatching(true, false, false, false, elem2, cost2);
            // With cost1 <= cost2 on the same element the narrow pool is a subset of the wide one,
            // so two distinct cards need the wide pool to hold at least two.
            // Asked of the choice, not of a pair already chosen: one that has lost a card still plays the other.
            if (!ctx.hasStackChoices() && (narrowPool == 0 || widePool < 2)) {
                ctx.logEntry(label + " — cannot choose both, ability does not trigger");
                return;
            }

            ctx.logChooseHeader(label);
            List<ForwardTarget> chosen = ctx.selectTwoOwnBreakZoneForwards(elem1, cost1, cost2);
            if (chosen.isEmpty()) return;

            if (!ctx.controlConditionMet(cc)) {
                ctx.logEntry("Effect: control condition not met — no play, no "
                        + trait.displayName() + ", and no Break Zone cost");
                return;
            }

            // Play the higher Break Zone index first: playing removes the card, which would shift
            // any lower index that had not been played yet.
            List<ForwardTarget> order = new ArrayList<>(chosen);
            order.sort((a, b) -> Integer.compare(b.idx(), a.idx()));
            EnumSet<CardData.Trait> granted = EnumSet.of(trait);
            for (ForwardTarget t : order) {
                ForwardTarget landed = ctx.playTargetOntoField(t);
                if (landed != null) ctx.boostTarget(landed, 0, granted);
            }

            if (sacCount > 0) {
                List<ForwardTarget> sacrifice = selectTargets(ctx, sacCount, false, false, true,
                        null, null, null, false, false, -1, null, -1, null,
                        sacFwd, sacBkp, sacMon, null, null, null, null, false, null, false);
                eachAtOnce(ctx, sacrifice, ctx::forceTargetToBreakZone);
            }
        };
    }

    /**
     * Whether an "As long as [X] is on the field, it does not activate ..." sentence names the
     * ability's own source. Shared by the primary-followup branch and the secondary one, which
     * carry the same guard for the same reason its two warden siblings do: a sentence naming some
     * other card is left unclaimed rather than silently locking down the wrong thing.
     */
    private static boolean doesNotActivateNamesSource(String text, CardData source) {
        Matcher m = FOLLOWUP_DOES_NOT_ACTIVATE_WHILE_NAMED_ON_FIELD.matcher(text.trim());
        return m.matches() && m.group("name").trim().equalsIgnoreCase(source.name());
    }

    /**
     * "If your opponent has [no | N cards or less] in their hand, &lt;action&gt; it [instead]." as a
     * choose <em>secondary</em> — the action lands on the cards the primary chose, and only when the
     * hand condition holds.
     *
     * <p>The same sentence {@code ActionResolverHand.tryParseConditionalOpponentHand} reads as a
     * whole ability, with the one difference that decides where each belongs: there the inner
     * effect names its own target, here "it" is what the earlier clause picked. Routing a secondary
     * through that one would hand the action a target list nobody filled.
     *
     * <p>"Instead" is dropped rather than honoured. It replaces what the primary already did, and
     * by the time a secondary runs that has happened — but every printing of this shape ends in a
     * break, and a Forward dulled and then broken is in the same place as one only broken.
     *
     * <p>Returns {@code null} unless the action is one the followup vocabulary reads, so an
     * unsupported wording falls through to the arms below rather than resolving as a bare
     * condition that does nothing.
     */
    static Consumer<GameContext> secondaryConditionalOpponentHandAction(String secondaryText) {
        if (secondaryText == null) return null;
        Matcher m = OPPONENT_HAND_CONDITION_PATTERN.matcher(secondaryText.trim());
        if (!m.matches()) return null;
        String nStr      = m.group("n");
        int    threshold = nStr != null ? Integer.parseInt(nStr) : 0;
        String innerText = m.group("effect").trim();
        BiConsumer<GameContext, List<ForwardTarget>> action = parseTargetAction(innerText, 0);
        if (action == null) return null;
        return ctx -> {
            int hs = ctx.opponentHandSize();
            boolean met = nStr != null ? hs <= threshold : hs == 0;
            if (!met) {
                ctx.logEntry("[Hand condition] opponent has " + hs + " card(s) — not met");
                return;
            }
            ctx.logEntry("[Hand condition] opponent has " + hs + " card(s) — " + innerText);
            action.accept(ctx, ctx.lastChosenTargets());
        };
    }

    /**
     * Whether "As long as it is on the field, [X] does not activate during your Active Phase."
     * names the ability's own source -- Reeve 16-104R's inverted lock, where the printing is what
     * gets held and the warden is whatever the primary played.
     *
     * <p>The same guard the two warden siblings carry, and asked by the effect side and the
     * description side alike, so a sentence the effect declines cannot be reported as one it read.
     */
    static boolean selfNotActivateWhilePlayedStandsNamesSource(String text, CardData source) {
        if (text == null || source == null || source.name() == null) return false;
        Matcher m = SECONDARY_SELF_NOT_ACTIVATE_WHILE_PLAYED_ON_FIELD.matcher(text.trim());
        return m.matches() && m.group("name").trim().equalsIgnoreCase(source.name());
    }

    /**
     * Plays one Break Zone pick onto the field, appending the card to {@code landed} when it got
     * there and {@code trackLanded} asked for it.
     *
     * <p>The card is read out of the Break Zone before the play and the play's own return value
     * says whether it happened, which together are the only way to name what is now on the field:
     * the returned {@code ForwardTarget} is an index into a row the play just changed, and the
     * pick's index points at a Break Zone slot the play emptied.
     *
     * <p>{@code zone} being null means the pick was never a Break Zone row, so there is nothing to
     * read and nothing is tracked.
     */
    private static void playOneFromBreakZone(GameContext ctx, ForwardTarget t, String zone,
            boolean noAutoAbility, boolean dull, boolean trackLanded, List<CardData> landed) {
        CardData moving = trackLanded && zone != null
                ? (t.isP1() ? ctx.p1BreakZoneCard(t.idx()) : ctx.p2BreakZoneCard(t.idx()))
                : null;
        ForwardTarget placed = noAutoAbility ? ctx.playTargetOntoFieldNoAutoAbility(t)
                             : dull          ? ctx.playTargetOntoFieldDull(t)
                                             : ctx.playTargetOntoField(t);
        if (moving != null && placed != null) landed.add(moving);
    }

    /**
     * Parses "[if cond,] Select N of the M following actions. "a" "b" ...".
     * Returns an effect that asks the player to choose {@code select} of the quoted
     * sub-actions (via {@link GameContext#chooseActions}), then re-parses and applies
     * each chosen sub-action. Returns {@code null} if the text is not this shape.
     */
    /**
     * Reads the count source of a "select up to the same number of the N following actions as …"
     * into the board count it names, or {@code null} when it names something this cannot count.
     *
     * <p>Two shapes: a board count (19-045H Sophie) and a counter pile (16-031R Scarlet). The
     * counter form is read first — it names a card too, and the board form's "you control" tail is
     * what tells them apart, so trying the board form first only wastes a match.
     *
     * <p>"Other than Sophie" excludes the card resolving the ability, by identity — the name in the
     * text is checked against the source and then discarded. Declines when it names anything else,
     * since there is no other card for the exclusion to mean.
     */
    static ToIntFunction<GameContext> selectActionsCountSource(String countSrc, CardData source) {
        Matcher counters = SELECT_ACTIONS_COUNT_SOURCE_COUNTERS.matcher(countSrc);
        if (counters.matches()) {
            if (source == null || !counters.group("card").trim().equalsIgnoreCase(source.name())) return null;
            final String counterName = counters.group("counter").trim();
            return ctx -> ctx.getCounters(source, counterName);
        }
        Matcher m = SELECT_ACTIONS_COUNT_SOURCE_FIELD.matcher(countSrc);
        if (!m.matches()) return null;
        String type = m.group("type").toLowerCase(Locale.ROOT);
        final boolean fwd = type.startsWith("forward") || type.startsWith("character");
        final boolean bkp = type.startsWith("backup")  || type.startsWith("character");
        final boolean mon = type.startsWith("monster") || type.startsWith("character");
        final String exclude = m.group("exclude") != null ? m.group("exclude").trim() : null;
        if (exclude != null && (source == null || !exclude.equalsIgnoreCase(source.name()))) return null;
        final CardData excluded = exclude != null ? source : null;
        return ctx -> ctx.countSelfFieldCardsExcluding(fwd, bkp, mon, excluded);
    }

    /**
     * How many options the header of a {@link ActionResolverPatterns#SELECT_FOLLOWING_ACTIONS}
     * match tells the player to take.
     *
     * <p>The number sits in a different slot depending on which spelling the card printed —
     * "select 1 of the 3 following actions" fills {@code select}, "select 1 from the following"
     * fills {@code selectFrom} — because one regex cannot name two groups the same. Callers that
     * read the count at resolution instead ("the same number of …") never reach this.
     */
    static int selectActionsPrintedCount(Matcher m) {
        String n = m.group("select") != null ? m.group("select") : m.group("selectFrom");
        return Integer.parseInt(n);
    }

    static Consumer<GameContext> tryParseSelectFollowingActions(String text, CardData source) {
        SelectMenu menu = selectMenu(text, source);
        if (menu == null) return null;
        return ctx -> {
            List<String> chosen = menu.choose().apply(ctx);
            if (chosen == null) return;
            if (chosen.isEmpty()) {
                ctx.logEntry("Select actions — none chosen");
                return;
            }
            resolveOptions(chosen, source, ctx.isP1() != menu.oppSelects(), ctx);
        };
    }

    /** Resolves the {@code chosen} options of a menu in order; {@code byP1} is who selected them, for the log. */
    static void resolveOptions(List<String> chosen, CardData source, boolean byP1, GameContext ctx) {
        for (String actionText : chosen) {
            ctx.beginMenuOption();
            Consumer<GameContext> effect = parse(actionText, source);
            if (effect == null) {
                ctx.logEntry("Select actions — unrecognized: " + actionText);
            } else {
                ctx.logEntry((byP1 ? "Selected: " : "[AI] Selected: ") + actionText);
                effect.accept(ctx);
            }
        }
    }

    /**
     * The options a "select N of the M following actions" auto ability declares as it goes on the
     * Stack (rule 11.8.10), asked of the seat that chooses, under exactly the count rules its
     * resolution would apply. {@code null} when {@code text} is not such a menu or there is nothing
     * to choose; the caller preloads the answer for the resolution ({@link GameContext#preloadSelectedActions}).
     */
    static List<String> declareSelectFollowingActions(String text, CardData source, GameContext ctx) {
        SelectMenu menu = selectMenu(text, source);
        return menu == null ? null : menu.choose().apply(ctx);
    }

    /**
     * Whether {@code text} is a select menu that {@link ActionResolver#parse} reads as one, so its
     * options are declared before it resolves: as an auto ability goes on the Stack (rule
     * 11.8.10) and as a Summon is cast (rule 11.3.4).
     */
    static boolean isSelectMenu(String text, CardData source) {
        return text != null && SELECT_FOLLOWING_ACTIONS.matcher(text).find()
                && "SelectFollowingActions".equals(matchedPatternName(text, source));
    }

    /**
     * The options of the select menu {@code text} when any one of them may be declared alone: every
     * count it prints is 1 or "up to" — "select 1 of the 2 following actions. If you control a Card
     * Name Cecil, select up to 2 of the 2 following actions instead." (17-138S Rosa). The AI declares
     * the one it wants this way ({@code MainWindow.aiDeclaredActions}). Empty for anything else: no
     * menu, a menu behind a condition ("If …, select …"), one the opponent selects, one whose count
     * is a board count, or one that demands two or more.
     */
    static List<String> singleOptionMenuOptions(String text, CardData source) {
        if (text == null || !isSelectMenu(text, source)) return List.of();
        String trimmed = text.trim();
        Matcher m = SELECT_FOLLOWING_ACTIONS.matcher(trimmed);
        if (!m.find() || m.group("opp") != null || m.group("countSrc") != null
                || trimmed.regionMatches(true, 0, "if ", 0, 3)) return List.of();
        Matcher count = SELECT_COUNT_CLAUSE.matcher(trimmed);
        while (count.find())
            if (count.group(1) == null && !count.group(2).equals("1")) return List.of();
        return selectFollowingOptions(m.group("actions"));
    }

    /**
     * A select menu read off its text: {@code choose} works out how many options may be taken —
     * the printed count or the upgrade that applies — and asks the chooser, answering {@code null}
     * when the count comes to nothing; {@code oppSelects} for "your opponent selects".
     */
    private record SelectMenu(Function<GameContext, List<String>> choose, boolean oppSelects) {}

    private static SelectMenu selectMenu(String text, CardData source) {
        Matcher m = SELECT_FOLLOWING_ACTIONS.matcher(text);
        if (!m.find()) return null;

        final boolean baseUpTo      = m.group("upTo") != null;
        // "up to the same number of the N following actions as <countSrc>" — the count is a board
        // count read at resolution, so there is no printed number to start from. Capped at the
        // option count: the options are a menu and each can be taken once, so counting past the
        // end of it buys nothing and would only ask the dialog for picks that do not exist.
        final ToIntFunction<GameContext> countSource = m.group("countSrc") != null
                ? selectActionsCountSource(m.group("countSrc").trim(), source) : null;
        if (m.group("countSrc") != null && countSource == null) return null;
        final int     baseSelect    = countSource != null ? 0 : selectActionsPrintedCount(m);
        // "Your opponent selects N of the M following actions" — 16-037R Babus, 29-080C Chaos. Only
        // the chooser changes; the options stay in the resolving player's context, because they are
        // written from that seat ("your opponent discards 2 cards" is the same hand either way).
        final boolean oppSelects    = m.group("opp") != null;
        final boolean notYetThisTurn = m.group("notYet") != null;
        String actionsRaw = m.group("actions");

        // "If you selected N actions, the cost required to cast [Self] is increased by 《C》《C》."
        // -- Bahamut SIN 28-087H. The text reads as though the actions were picked first and
        // billed afterwards, but a cast pays before it resolves: the surcharge is offered on the
        // play menu as an ordinary extra cost, and what arrives here is whether it was paid.
        // Paid buys exactly N actions, since that is what the payment was for; unpaid leaves the
        // player free to take up to N-1 of them.
        final SelectActionsSurcharge surcharge = source != null
                ? selectActionsSurcharge(actionsRaw, source.name()) : null;

        // Detect inline conditional upgrade:
        // "If you control N or more [E] [T], select [up to] M of the K following actions instead."
        final boolean hasCondUpgrade;
        final int     condMinCount;
        final String  condElem;
        final boolean condInclFwd, condInclBkp, condInclMon;
        final boolean condUpTo;
        final int     condSelect;

        Matcher upgradeM = SELECT_FOLLOWING_ACTIONS_CONDITIONAL_UPGRADE.matcher(actionsRaw);
        if (upgradeM.find()) {
            hasCondUpgrade = true;
            condMinCount   = Integer.parseInt(upgradeM.group("condCount"));
            condElem       = upgradeM.group("condElement");
            String ct      = upgradeM.group("condType").toLowerCase();
            condInclFwd    = ct.startsWith("forward") || ct.startsWith("character");
            condInclBkp    = ct.startsWith("backup")  || ct.startsWith("character");
            condInclMon    = ct.startsWith("monster")  || ct.startsWith("character");
            condUpTo       = upgradeM.group("condUpTo") != null;
            condSelect     = Integer.parseInt(upgradeM.group("condSelect"));
            actionsRaw     = actionsRaw.substring(upgradeM.end());
        } else {
            hasCondUpgrade = false;
            condMinCount   = 0; condElem = null;
            condInclFwd    = false; condInclBkp = false; condInclMon = false;
            condUpTo       = false; condSelect   = 0;
        }

        // Detect an opponent-hand-size upgrade:
        // "If your opponent has [no|N cards or less] cards in their hand, select [up to] M ... instead."
        final boolean hasHandUpgrade;
        final int     handUpgThreshold;
        final boolean handUpgUpTo;
        final int     handUpgSelect;

        Matcher handUpM = SELECT_FOLLOWING_ACTIONS_HAND_UPGRADE.matcher(actionsRaw);
        if (handUpM.find()) {
            hasHandUpgrade   = true;
            handUpgThreshold = handUpM.group("handCount") != null ? Integer.parseInt(handUpM.group("handCount")) : 0;
            handUpgUpTo      = handUpM.group("handUpTo") != null;
            handUpgSelect    = Integer.parseInt(handUpM.group("handSelect"));
            actionsRaw       = actionsRaw.substring(handUpM.end());
        } else {
            hasHandUpgrade   = false;
            handUpgThreshold = 0; handUpgUpTo = false; handUpgSelect = 0;
        }

        // Detect a damage-received upgrade:
        // "If you have received N points of damage or more, select [up to] M ... instead."
        final boolean hasDmgUpgrade;
        final int     dmgUpgThreshold;
        final boolean dmgUpgUpTo;
        final int     dmgUpgSelect;

        Matcher dmgUpM = SELECT_FOLLOWING_ACTIONS_DAMAGE_UPGRADE.matcher(actionsRaw);
        if (dmgUpM.find()) {
            hasDmgUpgrade   = true;
            dmgUpgThreshold = Integer.parseInt(dmgUpM.group("dmgCount"));
            dmgUpgUpTo      = dmgUpM.group("dmgUpTo") != null;
            dmgUpgSelect    = Integer.parseInt(dmgUpM.group("dmgSelect"));
            actionsRaw      = actionsRaw.substring(dmgUpM.end());
        } else {
            hasDmgUpgrade   = false;
            dmgUpgThreshold = 0; dmgUpgUpTo = false; dmgUpgSelect = 0;
        }

        // Any other game-state upgrade (17-138S Rosa). An unreadable condition leaves the sentence
        // where it was and offers the base count: the upgrade only ever adds choices, so ignoring
        // it is weaker than printed, never stronger — and declining would hand the whole ability
        // to parsers that read one option as the entire effect.
        DamageInsteadCondition parsedStateUpgrade = null;
        Matcher stateUpM = SELECT_FOLLOWING_ACTIONS_STATE_UPGRADE.matcher(actionsRaw);
        if (stateUpM.lookingAt()) {
            parsedStateUpgrade = parseDamageInsteadCondition(stateUpM.group("cond").trim());
            if (parsedStateUpgrade instanceof DamageInsteadCondition.TargetIsActive
                    || parsedStateUpgrade instanceof DamageInsteadCondition.TargetIsMultiElement) parsedStateUpgrade = null;
            // A condition about the card asking must name it (20-027C Genesis, 26-035R Snow,
            // 9-002H Ifrita); a name that is not the source's leaves the upgrade unread.
            parsedStateUpgrade = bindConditionToSource(parsedStateUpgrade, source);
        }
        final DamageInsteadCondition stateUpgrade = parsedStateUpgrade;
        final boolean stateUpgUpTo;
        final int     stateUpgSelect;
        if (stateUpgrade != null) {
            stateUpgUpTo   = stateUpM.group("stUpTo") != null;
            stateUpgSelect = Integer.parseInt(stateUpM.group("stSelect"));
            actionsRaw     = actionsRaw.substring(stateUpM.end());
        } else {
            stateUpgUpTo = false; stateUpgSelect = 0;
        }

        List<String> actions = selectFollowingOptions(actionsRaw);
        if (actions.isEmpty()) return null;
        // "Select 1 from the following" prints no option count, so the menu is the total. Read
        // after the upgrade clauses have been stripped off, which is where the options end up.
        final int total = m.group("total") != null ? Integer.parseInt(m.group("total")) : actions.size();

        return new SelectMenu(ctx -> {
            int     effSelect = baseSelect;
            boolean effUpTo   = baseUpTo;
            if (countSource != null) {
                int counted = countSource.applyAsInt(ctx);
                effSelect = Math.min(counted, total);
                effUpTo   = true;
                ctx.logEntry("Select actions — counted " + counted + ", may select up to " + effSelect
                        + " of " + total);
                if (effSelect <= 0) return null;
            }
            if (surcharge != null) {
                boolean paid = ctx.wasExtraCostPaid();
                effSelect = paid ? surcharge.actions() : surcharge.actions() - 1;
                effUpTo   = !paid;
                ctx.logEntry("Select actions — extra cost " + (paid ? "paid" : "not paid")
                        + ", may select " + (paid ? "" : "up to ") + effSelect);
                if (effSelect <= 0) return null;
            }
            if (hasCondUpgrade
                    && ctx.selfFieldCount(condElem, condInclFwd, condInclBkp, condInclMon) >= condMinCount) {
                effSelect = condSelect;
                effUpTo   = condUpTo;
            }
            if (hasHandUpgrade && ctx.opponentHandSize() <= handUpgThreshold) {
                effSelect = handUpgSelect;
                effUpTo   = handUpgUpTo;
            }
            // The damage a card prints is always its own controller's, so it is the resolving
            // player's count that is read -- not the opponent's, whose damage these upgrades never
            // mention.
            if (hasDmgUpgrade && ctx.selfDamageCount() >= dmgUpgThreshold) {
                effSelect = dmgUpgSelect;
                effUpTo   = dmgUpgUpTo;
            }
            if (stateUpgrade != null && insteadConditionMet(ctx, stateUpgrade)) {
                effSelect = stateUpgSelect;
                effUpTo   = stateUpgUpTo;
            }
            // "That you have not selected this turn" (30-032L Roca): the options this card took
            // earlier this turn are off the menu. They are taken as the choice is made, which is
            // as the ability goes on the Stack when it declares there; its resolution then returns
            // that declaration, so it neither filters nor records a second time.
            List<String> offered = actions;
            boolean recordChoice = notYetThisTurn && !ctx.hasPreloadedSelectedActions();
            if (recordChoice) {
                Set<String> recorded = ctx.menuActionsSelectedThisTurn(source);
                Set<String> taken = recorded == null ? Set.of() : recorded;
                offered = actions.stream().filter(a -> !taken.contains(a)).toList();
                if (offered.isEmpty()) {
                    ctx.logEntry("Select actions — every option was already selected this turn");
                    return null;
                }
                effSelect = Math.min(effSelect, offered.size());
            }
            List<String> chosen = oppSelects
                    ? ctx.chooseActionsByOpponent(source, offered, effSelect, effUpTo)
                    : ctx.chooseActions(source, offered, effSelect, effUpTo);
            if (recordChoice && chosen != null) ctx.noteMenuActionsSelectedThisTurn(source, chosen);
            return chosen == null ? List.of() : chosen;
        }, oppSelects);
    }

    /**
     * 15-129L Ardyn — see {@link ActionResolverPatterns#DISCARD_HAND_OPP_SELECTS_REPEATABLE_ACTIONS}.
     * Discarding an empty hand is not having done so, so nothing follows it. The opponent makes
     * every pick before any resolves, one single-option choice per pick so the same option can be
     * taken again; the picks then resolve in printed order, as a menu does.
     */
    static Consumer<GameContext> tryParseDiscardHandOppSelectsRepeatableActions(String text, CardData source) {
        Matcher m = DISCARD_HAND_OPP_SELECTS_REPEATABLE_ACTIONS.matcher(text.trim());
        if (!m.matches()) return null;
        final int plus = Integer.parseInt(m.group("plus"));
        List<String> actions = selectFollowingOptions(m.group("actions"));
        if (actions.size() != Integer.parseInt(m.group("total"))) return null;
        List<Consumer<GameContext>> effects = new ArrayList<>();
        for (String a : actions) {
            Consumer<GameContext> e = parse(a, source);
            if (e == null) return null;
            effects.add(e);
        }
        String payoffText = afterWhenYouDoSo(text);
        return ctx -> {
            int discarded = ctx.yourHandSize();
            ctx.logEntry("Effect: Discard hand (" + discarded + " card(s))");
            ctx.selfDiscardEntireHand();
            if (discarded == 0) return;
            // The selection is the payoff's, so the opponent makes it as that ability resolves.
            int picks = discarded + plus;
            ctx.triggerWhenYouDoSo(source, payoffText, 0, c -> {
                int[] times = new int[actions.size()];
                for (int i = 0; i < picks; i++) {
                    List<String> chosen = c.chooseActionsByOpponent(source, actions, 1, false);
                    if (chosen == null || chosen.isEmpty()) continue;
                    int idx = actions.indexOf(chosen.get(0));
                    if (idx >= 0) times[idx]++;
                }
                for (int i = 0; i < actions.size(); i++) {
                    for (int n = 0; n < times[i]; n++) {
                        c.logEntry("Opponent selected: " + actions.get(i));
                        effects.get(i).accept(c);
                    }
                }
            });
        };
    }

    // =========================================================================================
    // Choose one each; "the former / the latter"
    // =========================================================================================
    /**
     * Parses "Choose [up to] N [condition] [element] [targets] [of cost X] [control] [zone]
     * [sep] followup".
     *
     * <p>Supported target types: Forward(s), Forward(s) or Monster(s), Backup(s), Character(s).
     * <p>Supported followup actions:
     * <ul>
     *   <li>"Deal [it|them] N damage"                        — fixed damage to each chosen target</li>
     *   <li>"Deal it damage equal to the highest power Forward you control" — damage = highest P1 forward power</li>
     *   <li>"Deal it damage equal to &lt;name&gt;'s power"          — damage = named field card's power</li>
     *   <li>"Deal it damage equal to half of &lt;name&gt;'s power"  — damage = floor(named power / 2) to nearest 1000</li>
     *   <li>"Deal it damage equal to its power [minus N]"    — damage = target's own power (minus N)</li>
     *   <li>"Dull it/them"                 — dulls each chosen target</li>
     *   <li>"Freeze it/them"               — freezes each chosen target</li>
     *   <li>"Dull it/them and freeze…"     — dulls and freezes each chosen target</li>
     *   <li>"Break it/them"                — breaks each chosen target</li>
     *   <li>"Remove it/them from the game" — removes each chosen target from the game</li>
     *   <li>"Play it/them onto the field"  — moves chosen targets from their zone onto the field</li>
     *   <li>"Add it/them to your hand"     — moves chosen targets to P1's hand</li>
     *   <li>"Return it to its owner's hand" — returns chosen forward to its owner's hand</li>
     *   <li>"Return it to your hand"        — returns chosen forward to P1's hand</li>
     *   <li>"it cannot block this turn"    — marks chosen forward as ineligible to block this turn</li>
     *   <li>"If possible, it must block this turn" — marks chosen forward as required to block if eligible</li>
     *   <li>"Put it at the top or bottom of its owner's deck" — player chooses placement</li>
     * </ul>
     */
    static Consumer<GameContext> tryParseChooseOneEach(String text, CardData source) {
        Matcher m = CHOOSE_ONE_EACH_PATTERN.matcher(text);
        if (!m.find()) return null;

        int    count1     = Integer.parseInt(m.group("count1"));
        String targets1   = m.group("targets1");
        String tgt1Lower  = targets1.toLowerCase();
        boolean fwd1 = tgt1Lower.contains("forward") || tgt1Lower.contains("character");
        boolean bak1 = tgt1Lower.contains("backup")  || tgt1Lower.contains("character");
        boolean mon1 = tgt1Lower.contains("monster") || tgt1Lower.contains("character");

        int    count2     = Integer.parseInt(m.group("count2"));
        String targets2   = m.group("targets2");
        String tgt2Lower  = targets2.toLowerCase();
        boolean fwd2 = tgt2Lower.contains("forward") || tgt2Lower.contains("character");
        boolean bak2 = tgt2Lower.contains("backup")  || tgt2Lower.contains("character");
        boolean mon2 = tgt2Lower.contains("monster") || tgt2Lower.contains("character");

        // "Job Monk Forward or Card Name Monk Forward" — supplied together, the selection layer
        // reads these as an either/or rather than an and, which is the wording's meaning.
        String job1  = m.group("job1")  != null ? m.group("job1").trim()  : null;
        String name1 = m.group("name1") != null ? m.group("name1").trim() : null;

        String followup  = m.group("followup").trim();
        String qualifier = job1 != null ? "Job " + job1 + " or Card Name " + name1 + " " : "";
        String logPrefix = "Choose " + count1 + " " + qualifier + targets1 + " (yours) and "
                + count2 + " " + targets2 + " (opponent)";

        if (FOLLOWUP_RETURN_TO_OWNERS_HAND.matcher(followup).find()) {
            return ctx -> {
                ctx.logEntry(logPrefix + " — Return to owner's hand");
                List<ForwardTarget> selfTs = selectTargets(ctx, count1, false,
                        false, true, null, null, null, false, false, -1, null, -1, null,
                        fwd1, bak1, mon1, job1, name1, null, null, false, null, false);
                List<ForwardTarget> oppTs = selectTargets(ctx, count2, false,
                        true, false, null, null, null, false, false, -1, null, -1, null,
                        fwd2, bak2, mon2, null, null, null, null, false, null, false);
                List<ForwardTarget> all = new ArrayList<>(selfTs);
                all.addAll(oppTs);
                returnTargetsToOwnersHand(ctx, all);
            };
        }

        // Ahead of the plain mutual-damage branch, which find()s the last sentence of this one.
        Matcher fbxM = FOLLOWUP_FORMER_BOOST_OR_EXBURST_THEN_MUTUAL_POWER_DAMAGE.matcher(followup);
        if (fbxM.matches()) {
            int boost   = Integer.parseInt(fbxM.group("boost"));
            int exBoost = Integer.parseInt(fbxM.group("exboost"));
            EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
            return ctx -> {
                int amount = ctx.isExBurst() ? exBoost : boost;
                picksAStriker(ctx, source, true, amount);
                List<ForwardTarget> selfTs = selectTargets(ctx, count1, false,
                        false, true, null, null, null, false, false, -1, null, -1, null,
                        fwd1, bak1, mon1, job1, name1, null, null, false, null, false);
                picksItsFoe(ctx, source, selfTs, true, amount);
                List<ForwardTarget> oppTs = selectTargets(ctx, count2, false,
                        true, false, null, null, null, false, false, -1, null, -1, null,
                        fwd2, bak2, mon2, null, null, null, null, false, null, false);
                if (selfTs.isEmpty() || oppTs.isEmpty()) return;
                ForwardTarget selfT = selfTs.get(0);
                ForwardTarget oppT  = oppTs.get(0);
                ctx.logEntry(logPrefix + " — former +" + amount + (ctx.isExBurst() ? " (EX Burst)" : "")
                        + ", then each deals damage equal to its power to the other");
                ctx.boostTarget(selfT, amount, noTraits);
                // Snapshot both powers, the boost included, before either damage is applied.
                int selfPower = Math.max(0, ctx.effectiveTargetPower(selfT));
                int oppPower  = Math.max(0, ctx.effectiveTargetPower(oppT));
                ctx.nextDamageDealtBy(oppT, selfT);
                ctx.damageTarget(selfT, oppPower);
                ctx.damageTarget(oppT,  selfPower);
            };
        }

        if (FOLLOWUP_EACH_FORWARD_MUTUAL_POWER_DAMAGE.matcher(followup).find()) {
            return ctx -> {
                ctx.logEntry(logPrefix + " — Each deals damage equal to its power to the other");
                picksAStriker(ctx, source, true, 0);
                List<ForwardTarget> selfTs = selectTargets(ctx, count1, false,
                        false, true, null, null, null, false, false, -1, null, -1, null,
                        fwd1, bak1, mon1, job1, name1, null, null, false, null, false);
                picksItsFoe(ctx, source, selfTs, true, 0);
                List<ForwardTarget> oppTs = selectTargets(ctx, count2, false,
                        true, false, null, null, null, false, false, -1, null, -1, null,
                        fwd2, bak2, mon2, null, null, null, null, false, null, false);
                if (selfTs.isEmpty() || oppTs.isEmpty()) return;
                ForwardTarget selfT = selfTs.get(0);
                ForwardTarget oppT  = oppTs.get(0);
                // Snapshot both powers before either damage is applied
                int selfPower = Math.max(0, ctx.effectiveTargetPower(selfT));
                int oppPower  = Math.max(0, ctx.effectiveTargetPower(oppT));
                ctx.logEntry("Mutual damage: self Forward (" + selfPower + ") ↔ opp Forward (" + oppPower + ")");
                ctx.nextDamageDealtBy(oppT, selfT);
                ctx.damageTarget(selfT, oppPower);
                ctx.damageTarget(oppT,  selfPower);
            };
        }

        Matcher btpM = FORMER_BOOST_THEN_POWER_DAMAGE_TO_LATTER.matcher(followup);
        if (btpM.find()) {
            int boost = Integer.parseInt(btpM.group("boost"));
            EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
            return ctx -> {
                ctx.logEntry(logPrefix + " — boost former +" + boost + ", deal its power to latter");
                picksAStriker(ctx, source, false, boost);
                List<ForwardTarget> selfTs = selectTargets(ctx, count1, false,
                        false, true, null, null, null, false, false, -1, null, -1, null,
                        fwd1, bak1, mon1, job1, name1, null, null, false, null, false);
                picksItsFoe(ctx, source, selfTs, false, boost);
                List<ForwardTarget> oppTs = selectTargets(ctx, count2, false,
                        true, false, null, null, null, false, false, -1, null, -1, null,
                        fwd2, bak2, mon2, null, null, null, null, false, null, false);
                if (selfTs.isEmpty() || oppTs.isEmpty()) return;
                ctx.boostTarget(selfTs.get(0), boost, noTraits);
                int power = Math.max(0, ctx.effectiveTargetPower(selfTs.get(0)));
                ctx.logEntry("Former power after boost: " + power + " → dealing to latter");
                ctx.nextDamageDealtBy(selfTs.get(0));
                ctx.damageTarget(oppTs.get(0), power);
            };
        }

        return null;
    }
    /** How the AI reads the one of its own that is to deal damage equal to its power: its strongest. */
    private static final String AI_FORMER_STRIKES_HINT = "It gains +1000 power until the end of the turn.";

    /** Has the AI choose the one of its own that is to deal damage equal to its power, {@code boost} more of it, by what that wins it. */
    private static void picksAStriker(GameContext ctx, CardData source, boolean struckBack, int boost) {
        setAiGroupHints(AI_FORMER_STRIKES_HINT, source, ctx);
        ctx.setAiFight(new GameContext.Fight(null, struckBack, boost));
    }

    /** Has the AI choose the Forward the one it chose out of {@code striker} ({@link #picksAStriker}) then deals that damage to. */
    private static void picksItsFoe(GameContext ctx, CardData source, List<ForwardTarget> striker, boolean struckBack, int boost) {
        setAiGroupHints("Break it.", source, ctx);
        if (!striker.isEmpty()) ctx.setAiFight(new GameContext.Fight(striker.get(0), struckBack, boost));
    }

    static Consumer<GameContext> tryParseChooseFormerLatter(String text, CardData source) {
        Matcher m = CHOOSE_FORMER_LATTER_PATTERN.matcher(text);
        if (!m.find()) return null;

        String effects      = m.group("effects").trim();
        String effectsLower = effects.toLowerCase(java.util.Locale.ROOT);
        // The two chosen groups are referred to by pronoun. Almost every card says "the former" /
        // "the latter"; 2-093H Raubahn says "the first one" / "the second" for the same two groups.
        // Accepting the alias here only gives the anchored special cases below their turn — the
        // generic split at the end of this method still recognises former/latter alone and returns
        // null for anything else, so no text reaches it that it cannot read.
        boolean formerLatter = effectsLower.contains("the former") && effectsLower.contains("the latter");
        boolean firstSecond  = effectsLower.contains("the first")  && effectsLower.contains("the second");
        if (!formerLatter && !firstSecond) return null;

        // Parse target descriptors (shared for all effect paths below)
        boolean upTo1  = m.group("upTo1") != null;
        int     count1 = Integer.parseInt(m.group("count1"));
        String  desc1  = m.group("desc1").trim();

        boolean upTo2    = m.group("upTo2") != null;
        int     count2   = Integer.parseInt(m.group("count2"));
        String  desc2Raw = m.group("desc2").trim();

        boolean excludeFirstChosen = false;
        String  desc2 = desc2Raw;
        if (desc2Raw.toLowerCase(java.util.Locale.ROOT).startsWith("other ")) {
            excludeFirstChosen = true;
            desc2 = desc2Raw.substring(6).trim();
        }

        TargetDesc td1 = parseTargetDesc(desc1);
        TargetDesc td2 = parseTargetDesc(desc2);

        // Special case: desc2 has a dynamic cost constraint on a BZ Backup that TARGET_DESC_PATTERN
        // cannot represent (e.g. "Backup with a cost equal to or less than that Forward in your BZ").
        // Parse effects normally and supply the cost filter at execution time.
        if (td2 == null && td1 != null && DESC_BZ_BACKUP_COST_RELATIVE.matcher(desc2).matches()) {
            String kLabel = "Choose " + (upTo1 ? "up to " : "") + count1 + " " + desc1
                          + " and " + (upTo2 ? "up to " : "") + count2 + " " + desc2Raw;
            int kLatterIdx = effectsLower.indexOf("the latter");
            int kAndIdx    = effects.lastIndexOf(" and ", kLatterIdx);
            if (kAndIdx >= 0) {
                String kFmrEff = effects.substring(0, kAndIdx).trim()
                        .replaceAll("(?i)\\bthe\\s+former\\b", "it").replaceAll("\\.$", "").trim();
                String kLtrEff = effects.substring(kAndIdx + 5).trim()
                        .replaceAll("(?i)\\bthe\\s+latter\\b", "it").replaceAll("\\.$", "").trim();
                BiConsumer<GameContext, List<ForwardTarget>> kFmrAct =
                        parseFormerLatterGroupAction(kFmrEff);
                BiConsumer<GameContext, List<ForwardTarget>> kLtrAct =
                        parseFormerLatterGroupAction(kLtrEff);
                if (kFmrAct != null && kLtrAct != null) {
                    final TargetDesc kTd1 = td1;
                    final BiConsumer<GameContext, List<ForwardTarget>>
                            fkFmr = kFmrAct, fkLtr = kLtrAct;
                    return ctx -> {
                        ctx.logEntry(kLabel);
                        List<ForwardTarget> ts1 = selectTargets(ctx, count1, upTo1,
                                kTd1.opponentOnly(), kTd1.selfOnly(),
                                kTd1.condition(), kTd1.element(), null, false, false,
                                kTd1.costVal(), kTd1.costCmp(), -1, null,
                                kTd1.fwd(), kTd1.bkp(), kTd1.mon(),
                                null, null, null, kTd1.excludeName(), false, null, false);
                        // Read as the choice is made. With no Forward there is no cost to be under, so
                        // nothing can be chosen; a Backup already chosen still enters after the Forward
                        // has gone (Kefka's FAQ).
                        int formerCost = 0;
                        if (!ts1.isEmpty()) {
                            ForwardTarget fwdTgt = ts1.get(0);
                            formerCost = (fwdTgt.isP1()
                                    ? ctx.p1Forward(fwdTgt.idx()) : ctx.p2Forward(fwdTgt.idx())).cost();
                        }
                        List<ForwardTarget> ts2 = selectTargets(ctx, count2, upTo2,
                                false, true, null, null, "in your Break Zone", false, false,
                                formerCost, "less", -1, null,
                                false, true, false,
                                null, null, null, null, false, null, false);
                        fkFmr.accept(ctx, ts1);
                        fkLtr.accept(ctx, ts2);
                    };
                }
            }
            return null;
        }

        if (td1 == null || td2 == null) return null;

        boolean fExcludeFirst = excludeFirstChosen;
        String  fDesc2Static  = td2.excludeName();
        String label = "Choose " + (upTo1 ? "up to " : "") + count1 + " " + desc1
                     + " and " + (upTo2 ? "up to " : "") + count2 + " " + desc2Raw;

        // Special case: "The former gains +N power until end of turn. Then, the former deals
        // damage equal to its power to the latter." — boost, then deal boosted power as damage.
        Matcher btpM = FORMER_BOOST_THEN_POWER_DAMAGE_TO_LATTER.matcher(effects);
        if (btpM.find()) {
            int boost = Integer.parseInt(btpM.group("boost"));
            EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
            return ctx -> {
                ctx.logChooseHeader(label);
                picksAStriker(ctx, source, false, boost);
                String zone1 = td1.fromBreakZone()
                        ? "in " + (td1.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                List<ForwardTarget> ts1 = selectTargets(ctx, count1, upTo1,
                        td1.opponentOnly(), td1.selfOnly(),
                        td1.condition(), td1.element(), zone1, td1.opponentBz(), false,
                        td1.costVal(), td1.costCmp(), -1, null,
                        td1.fwd(), td1.bkp(), td1.mon(),
                        null, null, null, td1.excludeName(), false, null, false);

                picksItsFoe(ctx, source, ts1, false, boost);
                String excludeForTs2a = fExcludeFirst && !ts1.isEmpty()
                        ? getTargetCardName(ctx, ts1.get(0)) : fDesc2Static;
                String zone2 = td2.fromBreakZone()
                        ? "in " + (td2.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                List<ForwardTarget> ts2 = selectTargets(ctx, count2, upTo2,
                        td2.opponentOnly(), td2.selfOnly(),
                        td2.condition(), td2.element(), zone2, td2.opponentBz(), false,
                        td2.costVal(), td2.costCmp(), -1, null,
                        td2.fwd(), td2.bkp(), td2.mon(),
                        null, null, null, excludeForTs2a, false, null, false);

                ts1.forEach(t -> ctx.boostTarget(t, boost, noTraits));
                if (!ts1.isEmpty() && !ts2.isEmpty()) {
                    int formerPower = ctx.effectiveTargetPower(ts1.get(0));
                    ts2.forEach(t -> {
                        ctx.nextDamageDealtBy(ts1.get(0));
                        ctx.damageTarget(t, formerPower);
                    });
                }
            };
        }

        // Special case: "During this turn, the next damage dealt to the former is [received by|dealt to] the latter instead."
        Matcher redirectM = FORMER_LATTER_DAMAGE_REDIRECT.matcher(effects);
        if (redirectM.find()) {
            String redirectSuffix = redirectM.group("suffix").trim();
            Consumer<GameContext> redirectBonus = redirectSuffix.isEmpty() ? null : parse(redirectSuffix, source);
            return ctx -> {
                ctx.logChooseHeader(label);
                String zone1 = td1.fromBreakZone()
                        ? "in " + (td1.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                // To the AI the former is shielded, and the latter lost to the damage.
                setAiGroupHints("The next damage dealt to it becomes 0 instead.", source, ctx);
                List<ForwardTarget> ts1 = selectTargets(ctx, count1, upTo1,
                        td1.opponentOnly(), td1.selfOnly(),
                        td1.condition(), td1.element(), zone1, td1.opponentBz(), false,
                        td1.costVal(), td1.costCmp(), -1, null,
                        td1.fwd(), td1.bkp(), td1.mon(),
                        null, null, null, td1.excludeName(), false, null, false);
                setAiGroupHints("Break it.", source, ctx);

                String excludeForTs2r = fExcludeFirst && !ts1.isEmpty()
                        ? getTargetCardName(ctx, ts1.get(0)) : fDesc2Static;
                String zone2 = td2.fromBreakZone()
                        ? "in " + (td2.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                List<ForwardTarget> ts2 = selectTargets(ctx, count2, upTo2,
                        td2.opponentOnly(), td2.selfOnly(),
                        td2.condition(), td2.element(), zone2, td2.opponentBz(), false,
                        td2.costVal(), td2.costCmp(), -1, null,
                        td2.fwd(), td2.bkp(), td2.mon(),
                        null, null, null, excludeForTs2r, false, null, false);

                if (!ts1.isEmpty() && !ts2.isEmpty())
                    ctx.redirectNextIncomingDamage(ts1.get(0), ts2.get(0));
                if (redirectBonus != null) redirectBonus.accept(ctx);
            };
        }

        // Special case: "Until the end of the turn, the former gains +N power [and Traits]. Deal the latter N damage."
        Matcher fbtldM = FORMER_BOOST_TRAITS_LATTER_DIRECT_DAMAGE.matcher(effects);
        if (fbtldM.matches()) {
            int boost = Integer.parseInt(fbtldM.group("boost"));
            EnumSet<CardData.Trait> boostTraits = parseTraits(fbtldM.group("traits"));
            int damage = Integer.parseInt(fbtldM.group("damage"));
            String fbtldSuffix = fbtldM.group("suffix").trim();
            Consumer<GameContext> fbtldBonus = fbtldSuffix.isEmpty() ? null : parse(fbtldSuffix, source);
            return ctx -> {
                ctx.logChooseHeader(label);
                String zone1 = td1.fromBreakZone()
                        ? "in " + (td1.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                List<ForwardTarget> ts1 = selectTargets(ctx, count1, upTo1,
                        td1.opponentOnly(), td1.selfOnly(),
                        td1.condition(), td1.element(), zone1, td1.opponentBz(), false,
                        td1.costVal(), td1.costCmp(), -1, null,
                        td1.fwd(), td1.bkp(), td1.mon(),
                        null, null, null, td1.excludeName(), false, null, false);

                String excl2fbtld = fExcludeFirst && !ts1.isEmpty()
                        ? getTargetCardName(ctx, ts1.get(0)) : fDesc2Static;
                String zone2 = td2.fromBreakZone()
                        ? "in " + (td2.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                List<ForwardTarget> ts2 = selectTargets(ctx, count2, upTo2,
                        td2.opponentOnly(), td2.selfOnly(),
                        td2.condition(), td2.element(), zone2, td2.opponentBz(), false,
                        td2.costVal(), td2.costCmp(), -1, null,
                        td2.fwd(), td2.bkp(), td2.mon(),
                        null, null, null, excl2fbtld, false, null, false);

                ts1.forEach(t -> ctx.boostTarget(t, boost, boostTraits));
                ts2.forEach(t -> ctx.damageTarget(t, damage));
                if (fbtldBonus != null) fbtldBonus.accept(ctx);
            };
        }

        // Special case: "Until the end of the turn, the former loses [traits]. Then, the latter
        // gains all the abilities lost by the previous effect until the end of the turn."
        Matcher fltgM = FORMER_LOSES_TRAITS_LATTER_GAINS.matcher(effects);
        if (fltgM.matches()) {
            EnumSet<CardData.Trait> traitsToLose = parseTraits(fltgM.group("traits"));
            if (!traitsToLose.isEmpty()) {
                return ctx -> {
                    ctx.logChooseHeader(label);
                    String zone1 = td1.fromBreakZone()
                            ? "in " + (td1.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                    List<ForwardTarget> ts1 = selectTargets(ctx, count1, upTo1,
                            td1.opponentOnly(), td1.selfOnly(),
                            td1.condition(), td1.element(), zone1, td1.opponentBz(), false,
                            td1.costVal(), td1.costCmp(), -1, null,
                            td1.fwd(), td1.bkp(), td1.mon(),
                            null, null, null, td1.excludeName(), false, null, false);

                    String excl2flt = fExcludeFirst && !ts1.isEmpty()
                            ? getTargetCardName(ctx, ts1.get(0)) : fDesc2Static;
                    String zone2 = td2.fromBreakZone()
                            ? "in " + (td2.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                    List<ForwardTarget> ts2 = selectTargets(ctx, count2, upTo2,
                            td2.opponentOnly(), td2.selfOnly(),
                            td2.condition(), td2.element(), zone2, td2.opponentBz(), false,
                            td2.costVal(), td2.costCmp(), -1, null,
                            td2.fwd(), td2.bkp(), td2.mon(),
                            null, null, null, excl2flt, false, null, false);

                    if (!ts1.isEmpty()) {
                        ForwardTarget former = ts1.get(0);
                        EnumSet<CardData.Trait> actuallyLost = EnumSet.noneOf(CardData.Trait.class);
                        for (CardData.Trait tr : traitsToLose)
                            if (ctx.effectiveTargetHasTrait(former, tr)) actuallyLost.add(tr);
                        ctx.removeTraitsUntilEotFromTarget(former, traitsToLose);
                        if (!ts2.isEmpty() && !actuallyLost.isEmpty())
                            ctx.boostTarget(ts2.get(0), 0, actuallyLost);
                    }
                };
            }
        }

        // Special case: escalating BZ-count conditionals (dull former; ≥N1 dull latter; ≥N2 freeze; ≥N3 discard).
        Matcher bzEscM = FORMER_DULL_LATTER_BZ_NAME_ESCALATE.matcher(effects);
        if (bzEscM.matches()) {
            int n1 = Integer.parseInt(bzEscM.group("n1"));
            String bzCardName = bzEscM.group("cardname").trim();
            int n2 = Integer.parseInt(bzEscM.group("n2"));
            int n3 = Integer.parseInt(bzEscM.group("n3"));
            int discardN = Integer.parseInt(bzEscM.group("discardN"));
            return ctx -> {
                ctx.logChooseHeader(label);
                String zone1 = td1.fromBreakZone()
                        ? "in " + (td1.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                List<ForwardTarget> ts1 = selectTargets(ctx, count1, upTo1,
                        td1.opponentOnly(), td1.selfOnly(),
                        td1.condition(), td1.element(), zone1, td1.opponentBz(), false,
                        td1.costVal(), td1.costCmp(), -1, null,
                        td1.fwd(), td1.bkp(), td1.mon(),
                        null, null, null, td1.excludeName(), false, null, false);

                String excl2bz = fExcludeFirst && !ts1.isEmpty()
                        ? getTargetCardName(ctx, ts1.get(0)) : fDesc2Static;
                String zone2 = td2.fromBreakZone()
                        ? "in " + (td2.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                List<ForwardTarget> ts2 = selectTargets(ctx, count2, upTo2,
                        td2.opponentOnly(), td2.selfOnly(),
                        td2.condition(), td2.element(), zone2, td2.opponentBz(), false,
                        td2.costVal(), td2.costCmp(), -1, null,
                        td2.fwd(), td2.bkp(), td2.mon(),
                        null, null, null, excl2bz, false, null, false);

                ts1.forEach(ctx::dullTarget);
                int bzCount = ctx.countSelfBreakZoneCards(bzCardName, null);
                if (bzCount >= n1) ts2.forEach(ctx::dullTarget);
                if (bzCount >= n2) {
                    ts1.forEach(ctx::freezeTarget);
                    ts2.forEach(ctx::freezeTarget);
                }
                if (bzCount >= n3) ctx.forceOpponentDiscard(discardN);
            };
        }

        // Special case: "+N power and cannot-dull-by-opp; conditional damage to latter = highest own Forward power."
        Matcher bdicM = FORMER_BOOST_DULL_IMMUNITY_COND_DAMAGE_LATTER.matcher(effects);
        if (bdicM.matches()) {
            int boost = Integer.parseInt(bdicM.group("boost"));
            int dmgThresh = Integer.parseInt(bdicM.group("dmgthresh"));
            EnumSet<CardData.Trait> dullImmunity = EnumSet.of(CardData.Trait.CANNOT_BE_DULLED_BY_OPP);
            return ctx -> {
                ctx.logChooseHeader(label);
                String zone1 = td1.fromBreakZone()
                        ? "in " + (td1.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                List<ForwardTarget> ts1 = selectTargets(ctx, count1, upTo1,
                        td1.opponentOnly(), td1.selfOnly(),
                        td1.condition(), td1.element(), zone1, td1.opponentBz(), false,
                        td1.costVal(), td1.costCmp(), -1, null,
                        td1.fwd(), td1.bkp(), td1.mon(),
                        null, null, null, td1.excludeName(), false, null, false);

                String excl2di = fExcludeFirst && !ts1.isEmpty()
                        ? getTargetCardName(ctx, ts1.get(0)) : fDesc2Static;
                String zone2 = td2.fromBreakZone()
                        ? "in " + (td2.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                List<ForwardTarget> ts2 = selectTargets(ctx, count2, upTo2,
                        td2.opponentOnly(), td2.selfOnly(),
                        td2.condition(), td2.element(), zone2, td2.opponentBz(), false,
                        td2.costVal(), td2.costCmp(), -1, null,
                        td2.fwd(), td2.bkp(), td2.mon(),
                        null, null, null, excl2di, false, null, false);

                ts1.forEach(t -> ctx.boostTarget(t, boost, dullImmunity));
                if (ctx.selfDamageCount() >= dmgThresh && !ts2.isEmpty()) {
                    int highestPower = ctx.selfHighestForwardPower();
                    ctx.damageTarget(ts2.get(0), highestPower);
                }
            };
        }

        // Special case: "Break the former. If [card] enters the field due to Warp, also break the latter."
        if (FORMER_BREAK_COND_WARP_LATTER_BREAK.matcher(effects).matches()) {
            return ctx -> {
                ctx.logChooseHeader(label);
                String zone1 = td1.fromBreakZone()
                        ? "in " + (td1.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                List<ForwardTarget> ts1 = selectTargets(ctx, count1, upTo1,
                        td1.opponentOnly(), td1.selfOnly(),
                        td1.condition(), td1.element(), zone1, td1.opponentBz(), false,
                        td1.costVal(), td1.costCmp(), -1, null,
                        td1.fwd(), td1.bkp(), td1.mon(),
                        null, null, null, td1.excludeName(), false, null, false);

                String excl2bw = fExcludeFirst && !ts1.isEmpty()
                        ? getTargetCardName(ctx, ts1.get(0)) : fDesc2Static;
                String zone2 = td2.fromBreakZone()
                        ? "in " + (td2.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                List<ForwardTarget> ts2 = selectTargets(ctx, count2, upTo2,
                        td2.opponentOnly(), td2.selfOnly(),
                        td2.condition(), td2.element(), zone2, td2.opponentBz(), false,
                        td2.costVal(), td2.costCmp(), -1, null,
                        td2.fwd(), td2.bkp(), td2.mon(),
                        null, null, null, excl2bw, false, null, false);

                eachAtOnce(ctx, ts1, ctx::breakTarget);
                if (ctx.sourceEnteredViaWarp()) {
                    eachAtOnce(ctx, ts2, ctx::breakTarget);
                }
            };
        }

        // Special case: "Deal the former N damage. If you control M or more Backups, also deal the latter N damage."
        Matcher bkpDmgM = FORMER_DAMAGE_COND_BACKUP_COUNT_LATTER_DAMAGE.matcher(effects);
        if (bkpDmgM.matches()) {
            int dmg1 = Integer.parseInt(bkpDmgM.group("dmg1"));
            int bkpThresh = Integer.parseInt(bkpDmgM.group("n"));
            int dmg2 = Integer.parseInt(bkpDmgM.group("dmg2"));
            return ctx -> {
                ctx.logChooseHeader(label);
                String zone1 = td1.fromBreakZone()
                        ? "in " + (td1.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                List<ForwardTarget> ts1 = selectTargets(ctx, count1, upTo1,
                        td1.opponentOnly(), td1.selfOnly(),
                        td1.condition(), td1.element(), zone1, td1.opponentBz(), false,
                        td1.costVal(), td1.costCmp(), -1, null,
                        td1.fwd(), td1.bkp(), td1.mon(),
                        null, null, null, td1.excludeName(), false, null, false);

                String excl2bd = fExcludeFirst && !ts1.isEmpty()
                        ? getTargetCardName(ctx, ts1.get(0)) : fDesc2Static;
                String zone2 = td2.fromBreakZone()
                        ? "in " + (td2.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                List<ForwardTarget> ts2 = selectTargets(ctx, count2, upTo2,
                        td2.opponentOnly(), td2.selfOnly(),
                        td2.condition(), td2.element(), zone2, td2.opponentBz(), false,
                        td2.costVal(), td2.costCmp(), -1, null,
                        td2.fwd(), td2.bkp(), td2.mon(),
                        null, null, null, excl2bd, false, null, false);

                ts1.forEach(t -> ctx.damageTarget(t, dmg1));
                if (ctx.countSelfFieldCards(false, true, false, null, null) >= bkpThresh)
                    ts2.forEach(t -> ctx.damageTarget(t, dmg2));
            };
        }

        // Special case: "The former deals damage equal to its power to the latter."
        if (FORMER_DEALS_POWER_DAMAGE_TO_LATTER.matcher(effects).matches()) {
            return ctx -> {
                ctx.logChooseHeader(label);
                String zone1 = td1.fromBreakZone()
                        ? "in " + (td1.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                picksAStriker(ctx, source, false, 0);
                List<ForwardTarget> ts1 = selectTargets(ctx, count1, upTo1,
                        td1.opponentOnly(), td1.selfOnly(),
                        td1.condition(), td1.element(), zone1, td1.opponentBz(), false,
                        td1.costVal(), td1.costCmp(), -1, null,
                        td1.fwd(), td1.bkp(), td1.mon(),
                        null, null, null, td1.excludeName(), false, null, false);

                picksItsFoe(ctx, source, ts1, false, 0);
                String excl2fp = fExcludeFirst && !ts1.isEmpty()
                        ? getTargetCardName(ctx, ts1.get(0)) : fDesc2Static;
                String zone2 = td2.fromBreakZone()
                        ? "in " + (td2.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                List<ForwardTarget> ts2 = selectTargets(ctx, count2, upTo2,
                        td2.opponentOnly(), td2.selfOnly(),
                        td2.condition(), td2.element(), zone2, td2.opponentBz(), false,
                        td2.costVal(), td2.costCmp(), -1, null,
                        td2.fwd(), td2.bkp(), td2.mon(),
                        null, null, null, excl2fp, false, null, false);

                if (!ts1.isEmpty() && !ts2.isEmpty()) {
                    int formerPower = ctx.effectiveTargetPower(ts1.get(0));
                    ctx.nextDamageDealtBy(ts1.get(0));
                    ctx.damageTarget(ts2.get(0), formerPower);
                }
            };
        }

        // Special case: "Add the former to your hand. If the card added to your hand is a Job X
        // or Card Name Y, also deal the latter N damage." — Samurai 29-006C.
        //
        // The recursion always happens; only the damage is conditional, and the condition is a
        // property of the card just taken. Read off the former before the move, because adding it
        // to hand empties the Break Zone slot the target names.
        //
        // The two prongs are alternatives, as they are everywhere else this pair of words is
        // printed — see MainWindow.meetsJobOrCardNameFilter, which spells out why the cards named
        // "Samurai" and the cards with Job Samurai are not the same set.
        //
        // The printed Job, deliberately, and not GameContext.effectiveHasJob: the card is chosen
        // in the Break Zone and tested once it is in hand, never on the field, so no Job grant or
        // Job loss stands on it. See the zone note on those accessors for why asking anyway would
        // be a bug rather than a no-op.
        {
            Matcher toHandM = FORMER_TO_HAND_IF_JOB_OR_NAME_DAMAGE_LATTER.matcher(effects);
            if (toHandM.matches()) {
                final String  condJob  = toHandM.group("job").trim();
                final String  condName = toHandM.group("name").trim();
                final int     dmg      = Integer.parseInt(toHandM.group("damage"));
                return ctx -> {
                    ctx.logChooseHeader(label);
                    String zone1 = td1.fromBreakZone()
                            ? "in " + (td1.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                    List<ForwardTarget> ts1 = selectTargets(ctx, count1, upTo1,
                            td1.opponentOnly(), td1.selfOnly(),
                            td1.condition(), td1.element(), zone1, td1.opponentBz(), false,
                            td1.costVal(), td1.costCmp(), -1, null,
                            td1.fwd(), td1.bkp(), td1.mon(),
                            null, null, null, td1.excludeName(), false, null, false);
                    if (ts1.isEmpty()) return;

                    String excl2th = fExcludeFirst && !ts1.isEmpty()
                            ? getTargetCardName(ctx, ts1.get(0)) : fDesc2Static;
                    String zone2 = td2.fromBreakZone()
                            ? "in " + (td2.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
                    List<ForwardTarget> ts2 = selectTargets(ctx, count2, upTo2,
                            td2.opponentOnly(), td2.selfOnly(),
                            td2.condition(), td2.element(), zone2, td2.opponentBz(), false,
                            td2.costVal(), td2.costCmp(), -1, null,
                            td2.fwd(), td2.bkp(), td2.mon(),
                            null, null, null, excl2th, false, null, false);

                    ForwardTarget former = ts1.get(0);
                    CardData added = chosenTargetCard(ctx, former);
                    ctx.addTargetToHand(former);
                    if (added == null) return;
                    boolean qualifies = added.hasJob(condJob)
                            || CardFilters.meetsCardNameFilter(added, condName);
                    if (!qualifies) {
                        ctx.logEntry(added.name() + " is neither Job " + condJob
                                + " nor Card Name " + condName + " — no damage");
                        return;
                    }
                    // "up to 1" on the latter, so there may be nothing to damage even when the
                    // condition holds.
                    ts2.forEach(t -> ctx.damageTarget(t, dmg));
                };
            }
        }

        // Generic split: prefer comma-after-former when it precedes the " and " split point,
        // since some cards use ", Action the latter" instead of "and Action the latter".
        // (e.g. "Break the former, dull and Freeze the latter.")
        int latterIdx = effectsLower.indexOf("the latter");
        int andIdx    = effects.lastIndexOf(" and ", latterIdx);
        int formerIdx = effectsLower.indexOf("the former");

        int splitIdx = andIdx, splitLen = 5;
        if (formerIdx >= 0) {
            // Look for ", " after the end of the "the former" phrase
            int commaAfterFormer = effects.indexOf(", ", formerIdx + 10);
            if (commaAfterFormer >= 0 && commaAfterFormer < latterIdx
                    && (andIdx < 0 || commaAfterFormer < andIdx)) {
                // Guard: don't use comma split if the latter portion starts with "and "
                // (that's an Oxford comma before the real "and", not a true split point)
                String afterComma = effects.substring(commaAfterFormer + 2).trim().toLowerCase(java.util.Locale.ROOT);
                if (!afterComma.startsWith("and ")) {
                    splitIdx = commaAfterFormer;
                    splitLen = 2;
                }
            }
        }
        if (splitIdx < 0) return null;

        String formerRaw = effects.substring(0, splitIdx).trim();
        String latterRaw = effects.substring(splitIdx + splitLen).trim();

        // Substitute pronouns and strip any trailing period
        String formerEff = formerRaw.replaceAll("(?i)\\bthe\\s+former\\b", "it").replaceAll("\\.$", "").trim();
        String latterEff = latterRaw.replaceAll("(?i)\\bthe\\s+latter\\b", "it").replaceAll("\\.$", "").trim();

        BiConsumer<GameContext, List<ForwardTarget>> formerAction =
                parseFormerLatterGroupAction(formerEff);
        BiConsumer<GameContext, List<ForwardTarget>> latterAction =
                parseFormerLatterGroupAction(latterEff);
        if (formerAction == null || latterAction == null) return null;

        BiConsumer<GameContext, List<ForwardTarget>> fFormerAction = formerAction;
        BiConsumer<GameContext, List<ForwardTarget>> fLatterAction = latterAction;

        return ctx -> {
            ctx.logChooseHeader(label);
            String zone1 = td1.fromBreakZone()
                    ? "in " + (td1.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
            setAiGroupHints(formerEff, source, ctx);
            List<ForwardTarget> ts1 = selectTargets(ctx, count1, upTo1,
                    td1.opponentOnly(), td1.selfOnly(),
                    td1.condition(), td1.element(), zone1, td1.opponentBz(), false,
                    td1.costVal(), td1.costCmp(), -1, null,
                    td1.fwd(), td1.bkp(), td1.mon(),
                    null, null, null, td1.excludeName(), false, null, false);

            // "other" means a different card, not a different name, so the first group's picks are
            // barred by slot identity. Name exclusion both under- and over-shoots once either group
            // can hold more than one card: it would let "up to 2 other Backups" (Melvien 18-115L)
            // take the first group's second member, and it bars a same-named copy that was never
            // chosen. The name filter stays for the printed "other than [CardName]" wording, which
            // really is about the name.
            String excludeForTs2 = fExcludeFirst ? null : fDesc2Static;
            boolean excludeByIdentity = fExcludeFirst && !ts1.isEmpty();
            if (excludeByIdentity) ctx.setSelectionExclusions(ts1);

            String zone2 = td2.fromBreakZone()
                    ? "in " + (td2.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
            setAiGroupHints(latterEff, source, ctx);
            List<ForwardTarget> ts2;
            try {
                ts2 = selectTargets(ctx, count2, upTo2,
                        td2.opponentOnly(), td2.selfOnly(),
                        td2.condition(), td2.element(), zone2, td2.opponentBz(), false,
                        td2.costVal(), td2.costCmp(), -1, null,
                        td2.fwd(), td2.bkp(), td2.mon(),
                        null, null, null, excludeForTs2, false, null, false);
            } finally {
                if (excludeByIdentity) ctx.clearSelectionExclusions();
            }

            // The latter is held by identity: breaking or removing the former shifts the slots
            // behind it on the same side, leaving the latter's index pointing at the wrong card
            // (25-030H Mateus, the Corrupt: "Break the former, dull and Freeze the latter.").
            List<CardData> latterCards = new ArrayList<>();
            for (ForwardTarget t : ts2)
                latterCards.add(t.zone() == ForwardTarget.CardZone.BREAK_ZONE ? null : ctx.targetCard(t));

            fFormerAction.accept(ctx, ts1);

            List<ForwardTarget> latterNow = new ArrayList<>();
            for (int i = 0; i < ts2.size(); i++) {
                CardData card = latterCards.get(i);
                if (card == null) { latterNow.add(ts2.get(i)); continue; }
                ForwardTarget at = ctx.fieldSlotOf(card);
                if (at != null) latterNow.add(at);
            }
            fLatterAction.accept(ctx, latterNow);
        };
    }

    // =========================================================================================
    // Redirects, mixed types and joint actions
    // =========================================================================================
    /**
     * Parses "Choose 1 Forward you control other than [CardName]. During this turn, the next
     * damage dealt to it is dealt to [CardName] instead." — one-shot damage redirect where the
     * player picks a Forward to shield and a named card on the field absorbs the damage.
     */
    static Consumer<GameContext> tryParseChooseForwardRedirectToNamed(String text) {
        Matcher m = CHOOSE_FORWARD_REDIRECT_TO_NAMED.matcher(text);
        if (!m.find()) return null;

        String shieldName   = m.group("shield").trim();
        String redirectName = m.group("redirect").trim();
        if (!shieldName.equalsIgnoreCase(redirectName)) return null;

        String logMsg = "Choose 1 Forward you control other than " + shieldName
                + " → redirect next incoming damage to " + shieldName;

        return ctx -> {
            ctx.logEntry("Effect: " + logMsg);
            List<ForwardTarget> targets = selectTargets(ctx, 1, false,
                    false, true,
                    null, null, null, false, false,
                    -1, null, -1, null,
                    true, false, false,
                    null, null, null, shieldName,
                    false, null, false);
            if (targets.isEmpty()) return;

            List<ForwardTarget> redirectTargets = selectTargets(ctx, 1, false,
                    false, true,
                    null, null, null, false, false,
                    -1, null, -1, null,
                    true, false, false,
                    null, redirectName, null, null,
                    false, null, false);
            if (redirectTargets.isEmpty()) return;

            ctx.redirectNextIncomingDamage(targets.get(0), redirectTargets.get(0));
        };
    }
    /**
     * 1-052R: two single-type choices, each with its own action — see
     * {@link ActionResolverPatterns#CHOOSE_TYPE_AND_TYPE_SPLIT_ACTIONS}. Every piece has to read,
     * trailing sentence included, or the ability is left unclaimed: ChooseCharacter took it before,
     * chose only the Forward, and returned a card named "the Backup".
     */
    static Consumer<GameContext> tryParseChooseTypeAndTypeSplitActions(String text, CardData source) {
        Matcher m = CHOOSE_TYPE_AND_TYPE_SPLIT_ACTIONS.matcher(text.trim());
        if (!m.matches()) return null;
        BiConsumer<GameContext, List<ForwardTarget>> act1 =
                parseTargetAction(m.group("a1").trim() + " it.", 0);
        BiConsumer<GameContext, List<ForwardTarget>> act2 =
                parseTargetAction(m.group("a2").trim() + " it" + m.group("a2tail") + ".", 0);
        if (act1 == null || act2 == null) return null;
        String restText = m.group("rest");
        Consumer<GameContext> rest = restText != null ? parse(restText.trim(), source) : null;
        if (restText != null && rest == null) return null;

        String control = m.group("control");
        boolean opponentOnly = control != null && !control.toLowerCase().contains("you control");
        boolean selfOnly     = control != null &&  control.toLowerCase().contains("you control");
        String t1 = m.group("t1").toLowerCase(), t2 = m.group("t2").toLowerCase();
        String label = "Choose 1 " + m.group("t1") + " and 1 " + m.group("t2");
        return ctx -> {
            ctx.logChooseHeader(label);
            List<ForwardTarget> ts1 = selectTargets(ctx, 1, false, opponentOnly, selfOnly,
                    null, null, null, false, false, -1, null, -1, null,
                    t1.equals("forward"), t1.equals("backup"), t1.equals("monster"),
                    null, null, null, null, false, null, false);
            List<ForwardTarget> ts2 = selectTargets(ctx, 1, false, opponentOnly, selfOnly,
                    null, null, null, false, false, -1, null, -1, null,
                    t2.equals("forward"), t2.equals("backup"), t2.equals("monster"),
                    null, null, null, null, false, null, false);
            act1.accept(ctx, ts1);
            act2.accept(ctx, ts2);
            if (rest != null) rest.accept(ctx);
        };
    }
    static Consumer<GameContext> tryParseChooseTwoMixedTypes(String text, CardData source) {
        Matcher m = CHOOSE_TWO_MIXED_TYPES_PATTERN.matcher(text);
        if (!m.find()) return null;

        int count1 = Integer.parseInt(m.group("count1"));
        String tgt1 = m.group("type1").toLowerCase();
        boolean fwd1 = tgt1.contains("forward") || tgt1.contains("character");
        boolean bak1 = tgt1.contains("backup")  || tgt1.contains("character");
        boolean mon1 = tgt1.contains("monster") || tgt1.contains("character");

        int count2 = Integer.parseInt(m.group("count2"));
        String tgt2 = m.group("type2").toLowerCase();
        boolean fwd2 = tgt2.contains("forward") || tgt2.contains("character");
        boolean bak2 = tgt2.contains("backup")  || tgt2.contains("character");
        boolean mon2 = tgt2.contains("monster") || tgt2.contains("character");

        String control = m.group("control");
        boolean opponentOnly = control != null && !control.toLowerCase().contains("you control");
        boolean selfOnly     = control != null &&  control.toLowerCase().contains("you control");

        String followup = m.group("followup").trim();
        BiConsumer<GameContext, List<ForwardTarget>> action = parseTargetAction(followup, 0);
        if (action == null) return null;

        String label = "Choose " + count1 + " " + m.group("type1") + " and " + count2 + " " + m.group("type2");
        return ctx -> {
            ctx.logChooseHeader(label);
            List<ForwardTarget> ts1 = selectTargets(ctx, count1, false, opponentOnly, selfOnly,
                    null, null, null, false, false, -1, null, -1, null,
                    fwd1, bak1, mon1, null, null, null, null, false, null, false);
            List<ForwardTarget> ts2 = selectTargets(ctx, count2, false, opponentOnly, selfOnly,
                    null, null, null, false, false, -1, null, -1, null,
                    fwd2, bak2, mon2, null, null, null, null, false, null, false);
            List<ForwardTarget> all = new ArrayList<>(ts1);
            all.addAll(ts2);
            action.accept(ctx, all);
        };
    }
    /**
     * Matches "Choose [up to] N [desc1] and [up to] M [desc2]. [effect]" where the effect acts on
     * both chosen groups at once — "Break them.", "Dull them and Freeze them.", "Return them to
     * their owners' hands." Each descriptor carries its own qualifiers (cost band, control side,
     * Break Zone), which is what separates this from {@link #tryParseChooseTwoMixedTypes}: that
     * parser reads a bare card type on each side and nothing else, so it cannot see the cost bands
     * in 19-114L Cloud's "up to 1 Forward of cost 4 or less and up to 1 Forward of cost 5 or more".
     *
     * <p>Shares {@link ActionResolverPatterns#CHOOSE_FORMER_LATTER_PATTERN} with
     * {@link #tryParseChooseFormerLatter} — the same two-clause selection, a different effect half.
     * That parser runs far earlier in {@code parse()} and returns null unless the effect names the
     * two groups separately ("the former" / "the latter"), so the two never compete for a text.
     *
     * <p>Deliberately placed last, immediately ahead of {@link #tryParseChooseCharacter}, rather
     * than beside the other two-clause parsers: the pattern is broad enough to claim texts that
     * {@code tryParseChooseTwoBzFwdPlayIfControl} and the other specific two-clause parsers own
     * (22-113L Mont Leonis reads as two descriptors plus a "play them onto the field" effect), so
     * every one of them gets first refusal. It must still precede {@code tryParseChooseCharacter},
     * which matches the first clause alone and applies the effect to it — that is what left Cloud
     * breaking a Forward of cost 4 or less and never one of cost 5 or more.
     */
    static Consumer<GameContext> tryParseChooseTwoJointAction(String text, CardData source) {
        Matcher m = CHOOSE_FORMER_LATTER_PATTERN.matcher(text);
        if (!m.find()) return null;

        boolean upTo1  = m.group("upTo1") != null;
        int     count1 = Integer.parseInt(m.group("count1"));
        String  desc1  = m.group("desc1").trim();

        boolean upTo2  = m.group("upTo2") != null;
        int     count2 = Integer.parseInt(m.group("count2"));
        String  desc2  = m.group("desc2").trim();

        TargetDesc td1 = parseTargetDesc(desc1);
        TargetDesc td2 = parseTargetDesc(desc2);
        if (td1 == null || td2 == null) return null;

        // The joint action is the first sentence; any after it must parse too. parseTargetAction
        // reads a prefix, so handed the whole of 30-116H Yiazmat's "Break them. Yiazmat deals your
        // opponent 1 point of damage." it broke them and dropped the damage.
        String[] effects = m.group("effects").trim().split("(?<=[.!])\\s+(?=[A-Z])", 2);
        BiConsumer<GameContext, List<ForwardTarget>> action = parseTargetAction(effects[0].trim(), 0);
        if (action == null) return null;
        Consumer<GameContext> rest = null;
        if (effects.length > 1) {
            rest = parse(effects[1].trim(), source, 0);
            if (rest == null) return null;
        }
        Consumer<GameContext> then = rest;

        String label = "Choose " + (upTo1 ? "up to " : "") + count1 + " " + desc1
                     + " and " + (upTo2 ? "up to " : "") + count2 + " " + desc2;
        return ctx -> {
            ctx.logChooseHeader(label);
            List<ForwardTarget> all = new ArrayList<>(selectByTargetDesc(ctx, td1, count1, upTo1));
            all.addAll(selectByTargetDesc(ctx, td2, count2, upTo2));
            // Rule 11.11.2: an "up to" choice that took nothing cancels the whole effect, the
            // sentences after the action included — Yiazmat deals no damage having chosen neither.
            if (all.isEmpty()) {
                ctx.logEntry("Nothing chosen — the effect does nothing");
                return;
            }
            action.accept(ctx, all);
            if (then != null) then.accept(ctx);
        };
    }
    /**
     * {@code effect}, the reading of {@code text}, held to {@link #twoSetChoice}: with either set short
     * (11-118L Celes's "1 Backup you control and 1 Forward opponent controls" with no Backup) nothing is
     * chosen and nothing happens. Asked of the choice, not of one already made: a pair that has lost a
     * card since it was chosen still acts on the other.
     */
    static Consumer<GameContext> needingBothSets(String text, Consumer<GameContext> effect) {
        TwoSetChoice choice = twoSetChoice(text);
        if (choice == null) return effect;
        return ctx -> {
            if (!ctx.hasStackChoices() && ctx.lacksChoice(choice)) {
                ctx.logEntry("Not everything it chooses is there to choose — the effect does nothing");
                return;
            }
            effect.accept(ctx);
        };
    }

    /**
     * The two sets {@code text} opens by choosing, or {@code null} when it does not open with two, when
     * either is an "up to" one, or when either is not read — a set this cannot read imposes nothing.
     * "1 Forward and 1 Backup opponent controls" (1-052R Hades) states one side for both.
     */
    static TwoSetChoice twoSetChoice(String text) {
        if (text == null) return null;
        String t = stripExBurstPrefix(text);
        Matcher each = CHOOSE_ONE_EACH_PATTERN.matcher(t);
        if (each.lookingAt()) {
            String job = each.group("job1"), name = each.group("name1");
            return new TwoSetChoice(
                    setSpec(parseTargetDesc(each.group("targets1") + " you control"), each.group("count1"),
                            job != null ? job.trim() : null, name != null ? name.trim() : null),
                    setSpec(parseTargetDesc(each.group("targets2") + " opponent controls"), each.group("count2"), null, null));
        }
        Matcher mixed = CHOOSE_TWO_MIXED_TYPES_PATTERN.matcher(t);
        if (mixed.lookingAt()) {
            String side = mixed.group("control") != null ? " " + mixed.group("control") : "";
            return new TwoSetChoice(setSpec(parseTargetDesc(mixed.group("type1") + side), mixed.group("count1"), null, null),
                    setSpec(parseTargetDesc(mixed.group("type2") + side), mixed.group("count2"), null, null));
        }
        Matcher m = CHOOSE_FORMER_LATTER_PATTERN.matcher(t);
        if (!m.find() || m.group("upTo1") != null || m.group("upTo2") != null) return null;
        TargetDesc first  = parseTargetDesc(m.group("desc1"));
        TargetDesc second = parseTargetDesc(m.group("desc2").trim().replaceFirst("(?i)^other\\s+", ""));
        if (first == null || second == null) return null;
        return new TwoSetChoice(setSpec(first, m.group("count1"), null, null), setSpec(second, m.group("count2"), null, null));
    }

    /** One set of a {@link TwoSetChoice}: {@code count} of what {@code td} describes. */
    private static TargetSpec setSpec(TargetDesc td, String count, String job, String cardName) {
        String zone = td.fromBreakZone() ? "in " + (td.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
        return new TargetSpec(Integer.parseInt(count), false, td.opponentOnly(), td.selfOnly(), td.condition(), td.element(),
                td.costVal(), td.costCmp(), -1, null, td.fwd(), td.bkp(), td.mon(),
                job, cardName, null, td.excludeName(), false, null, false, zone, td.opponentBz(), false);
    }

    /** Runs one {@link TargetDesc} through {@link #selectTargets}, rebuilding its zone string. */
    private static List<ForwardTarget> selectByTargetDesc(
            GameContext ctx, TargetDesc td, int count, boolean upTo) {
        String zone = td.fromBreakZone()
                ? "in " + (td.opponentBz() ? "your opponent's" : "your") + " Break Zone" : null;
        return selectTargets(ctx, count, upTo, td.opponentOnly(), td.selfOnly(),
                td.condition(), td.element(), zone, td.opponentBz(), false,
                td.costVal(), td.costCmp(), -1, null,
                td.fwd(), td.bkp(), td.mon(),
                null, null, null, td.excludeName(), false, null, false);
    }
    static Consumer<GameContext> tryParseChooseThreeMixedTypes(String text, CardData source) {
        Matcher m = CHOOSE_THREE_MIXED_TYPES_PATTERN.matcher(text);
        if (!m.find()) return null;

        int count1 = Integer.parseInt(m.group("count1"));
        String tgt1 = m.group("type1").toLowerCase();
        boolean fwd1 = tgt1.contains("forward") || tgt1.contains("character");
        boolean bak1 = tgt1.contains("backup")  || tgt1.contains("character");
        boolean mon1 = tgt1.contains("monster") || tgt1.contains("character");
        boolean opp1 = m.group("opp1") != null;

        int count2 = Integer.parseInt(m.group("count2"));
        String tgt2 = m.group("type2").toLowerCase();
        boolean fwd2 = tgt2.contains("forward") || tgt2.contains("character");
        boolean bak2 = tgt2.contains("backup")  || tgt2.contains("character");
        boolean mon2 = tgt2.contains("monster") || tgt2.contains("character");
        boolean opp2 = m.group("opp2") != null;

        int count3 = Integer.parseInt(m.group("count3"));
        String tgt3 = m.group("type3").toLowerCase();
        boolean fwd3 = tgt3.contains("forward") || tgt3.contains("character");
        boolean bak3 = tgt3.contains("backup")  || tgt3.contains("character");
        boolean mon3 = tgt3.contains("monster") || tgt3.contains("character");
        boolean opp3 = m.group("opp3") != null;

        String followup = m.group("followup").trim();
        String label = "Choose up to " + count1 + " " + m.group("type1") + (opp1 ? " (opponent)" : "")
                + ", up to " + count2 + " " + m.group("type2") + (opp2 ? " (opponent)" : "")
                + ", and up to " + count3 + " " + m.group("type3") + (opp3 ? " (opponent)" : "");

        if (FOLLOWUP_REMOVE_FROM_GAME.matcher(followup).find()) {
            return ctx -> {
                ctx.logChooseHeader(label + " — Remove From Game");
                List<ForwardTarget> ts1 = selectTargets(ctx, count1, true, opp1, false,
                        null, null, null, false, false, -1, null, -1, null,
                        fwd1, bak1, mon1, null, null, null, null, false, null, false);
                List<ForwardTarget> ts2 = selectTargets(ctx, count2, true, opp2, false,
                        null, null, null, false, false, -1, null, -1, null,
                        fwd2, bak2, mon2, null, null, null, null, false, null, false);
                List<ForwardTarget> ts3 = selectTargets(ctx, count3, true, opp3, false,
                        null, null, null, false, false, -1, null, -1, null,
                        fwd3, bak3, mon3, null, null, null, null, false, null, false);
                List<ForwardTarget> all = new ArrayList<>(ts1);
                all.addAll(ts2);
                all.addAll(ts3);
                eachAtOnce(ctx, all, t -> ctx.removeTargetFromGame(t));
            };
        }

        BiConsumer<GameContext, List<ForwardTarget>> action = parseTargetAction(followup, 0);
        if (action == null) return null;

        return ctx -> {
            ctx.logChooseHeader(label);
            List<ForwardTarget> ts1 = selectTargets(ctx, count1, true, opp1, false,
                    null, null, null, false, false, -1, null, -1, null,
                    fwd1, bak1, mon1, null, null, null, null, false, null, false);
            List<ForwardTarget> ts2 = selectTargets(ctx, count2, true, opp2, false,
                    null, null, null, false, false, -1, null, -1, null,
                    fwd2, bak2, mon2, null, null, null, null, false, null, false);
            List<ForwardTarget> ts3 = selectTargets(ctx, count3, true, opp3, false,
                    null, null, null, false, false, -1, null, -1, null,
                    fwd3, bak3, mon3, null, null, null, null, false, null, false);
            List<ForwardTarget> all = new ArrayList<>(ts1);
            all.addAll(ts2);
            all.addAll(ts3);
            action.accept(ctx, all);
        };
    }

    // =========================================================================================
    // Gated boosts and Break-Zone / RFG searches
    // =========================================================================================
    /**
     * Strips a trailing "When it is put from the field into the Break Zone this turn, draw N"
     * delayed trigger, parses the rest as an ordinary choose-and-act effect, and arms the mark so
     * {@link #selectTargets} applies it to the chosen targets. Arming before the inner effect runs
     * is what makes the trigger survive a lethal primary: the mark is on the Forward before the
     * damage that breaks it.
     */
    /**
     * Routes the "Choose … . You may search for 1 X and remove it from the game. If you do so, … .
     * If not, … ." shape to {@link #tryParseChooseCharacter} early, without duplicating any of it.
     *
     * <p>Exists purely for call order. The followup branch that handles this family lives inside
     * the choose parser, which {@code parse()} reaches long after
     * {@code tryParseWhenYouDoSoSequence} — and that parser splits on "If you do so" and resolves
     * the halves independently, so 29-116H Madeen's "remove the chosen Forward from the game" was
     * read as a bare remove-by-name and the optional search was never offered. 29-117H Ark escaped
     * only because neither of its branches parses standalone.
     */
    /**
     * Routes "Choose … . It gains +N power … . If you control X, it gains +M power … instead."
     * to {@link #tryParseChooseCharacter} early, without duplicating any of it — 4-090R Biggs.
     *
     * <p>Exists purely for call order, like {@link #tryParseChooseMaySearchRfgThenElse}.
     * {@code tryParseControlGatedInsteadUpgrade} sits far earlier in {@code parse()} and splits
     * the text into a base and an alternative it resolves independently; the alternative here is
     * "it gains +2000 power", whose "it" is the Forward the base half chose, so on its own it has
     * nothing to attach to and the upgrade quietly did nothing.
     */
    static Consumer<GameContext> tryParseChooseGatedBoostInstead(String text, CardData source, int xValue) {
        Matcher m = CHOOSE_CHARACTER_PATTERN.matcher(escapePeriodInName(text, source));
        if (!m.find()) return null;
        String followup = restorePeriodInName(m.group("followup").trim(), source);
        if (!FOLLOWUP_POWER_BOOST_CONTROL_GATED_INSTEAD.matcher(followup).matches()) return null;
        return tryParseChooseCharacter(text, source, xValue);
    }
    static Consumer<GameContext> tryParseChooseMaySearchRfgThenElse(String text, CardData source, int xValue) {
        Matcher m = CHOOSE_CHARACTER_PATTERN.matcher(escapePeriodInName(text, source));
        if (!m.find()) return null;
        String followup = restorePeriodInName(m.group("followup").trim(), source);
        if (!FOLLOWUP_MAY_SEARCH_RFG_THEN_ELSE.matcher(followup).matches()) return null;
        return tryParseChooseCharacter(text, source, xValue);
    }

    // =========================================================================================
    // Choose Character: entry point and shared helpers
    // =========================================================================================
    static Consumer<GameContext> tryParseChooseCharacter(String text, CardData source, int xValue) {
        // "Dull it and it gains "…"" (21-009C Warrior) is read as two sentences, so the grant is the
        // secondary on the chosen card. The dull followup scans with find() and would take the front alone.
        text = DULL_IT_AND_IT_GAINS_QUOTED.matcher(text).replaceFirst("$1. It gains \"");
        Matcher bzEffectM = CHOOSE_THEN_WHEN_PUT_TO_BZ_EFFECT.matcher(text.trim());
        if (bzEffectM.matches() && source != null) {
            String delayedText = bzEffectM.group("delayed").trim();
            // Both halves have to be readable for the pair to be claimed. A delayed clause this
            // engine cannot express falls through to the ordinary parser, which reads the head and
            // reports the tail as unread — visibly wrong, rather than silently running the
            // consequence the moment the ability resolves. The clause is a delayed auto ability of
            // the source's (rule 11.8.17), read again by its text when it resolves off the Stack.
            Consumer<GameContext> delayed = parse(delayedText, source);
            Consumer<GameContext> inner   = delayed == null ? null
                    : tryParseChooseCharacterInner(bzEffectM.group("head").trim(), source, xValue);
            if (inner != null) {
                GameContext.DelayedBzEffect armed = new GameContext.DelayedBzEffect(
                        describeDelayed(delayedText, source), source,
                        AutoAbility.delayed("it", "put into break zone", delayedText));
                return ctx -> {
                    ctx.armEffectOnFieldToBzMark(armed);
                    inner.accept(ctx);
                    ctx.consumeEffectOnFieldToBzMark();   // clear if the effect never chose a target
                };
            }
        }
        // The remove-instead rider, armed the same way and for the same reason: read as a trailing
        // secondary it marked the Forward after the damage, which had usually broken it already.
        Matcher rfgM = CHOOSE_THEN_RFG_INSTEAD_RIDER.matcher(text.trim());
        if (rfgM.matches()) {
            String head = rfgM.group("head").trim();
            Consumer<GameContext> inner = CHOOSE_CHARACTER_PATTERN.matcher(escapePeriodInName(head, source)).find()
                    ? tryParseChooseCharacterInner(head, source, xValue) : null;
            if (inner != null) {
                return ctx -> {
                    ctx.armRfgInsteadOfBzMark();
                    inner.accept(ctx);
                    ctx.consumeRfgInsteadOfBzMark();   // clear if the effect never chose a target
                };
            }
        }
        return tryParseChooseCharacterInner(text, source, xValue);
    }

    /**
     * Whether a {@link ActionResolverPatterns#FOLLOWUP_COST_LE_FIELD_COUNT_ACTION} match names a
     * pool this engine can actually count. Shared by the choose parser and both naming chains so
     * the three cannot drift on which printings they claim.
     *
     * <p>Three ways a match is refused, each because answering it would be a wrong number rather
     * than a missing one:
     * <ul>
     *   <li>no filter at all — "the number of you control" says nothing about what is counted;</li>
     *   <li>an "and/or" union across two different Elements — one
     *       {@code countSelfFieldCards} call carries one Element filter, so either half would be
     *       the wrong answer;</li>
     *   <li>a Job or card name that is still a union once the one union the pattern splits off —
     *       "Job X or Card Name Y", 11-107C Izayoi's, into {@code job} and {@code jobname} — is
     *       taken out. "Job X or Job Y" leaves the lazy Job group holding "X or Job Y", a Job that
     *       matches nobody and would silently gate the payoff to never.</li>
     * </ul>
     */
    static boolean costGateUnreadable(Matcher m) {
        if (m.group("damage") != null) return false;
        String element  = m.group("element");
        String element2 = m.group("element2");
        String category = m.group("category");
        String job      = m.group("job");
        String jobName  = m.group("jobname");
        String type     = m.group("type");
        if (element == null && category == null && job == null && type == null) return true;
        if (m.group("type2") != null && element2 != null
                && !element2.equalsIgnoreCase(String.valueOf(element))) return true;
        if (job != null && job.matches("(?i).*(\\bor\\b|Card\\s+Name).*")) return true;
        if (jobName != null && jobName.matches("(?i).*(\\bor\\b|Card\\s+Name|\\bJob\\b).*")) return true;
        return false;
    }

    /**
     * What a readable {@link ActionResolverPatterns#FOLLOWUP_COST_LE_FIELD_COUNT_ACTION} match
     * counts, as the board stands when it is asked. Shared by the gate itself and by
     * {@link #chosenCostCeiling}, so the AI is steered by the number the payoff will be tested on.
     */
    static ToIntFunction<GameContext> costGateCount(Matcher m) {
        if (m.group("damage") != null) return GameContext::selfDamageCount;
        String element  = m.group("element");
        String category = m.group("category");
        String job      = m.group("job")     != null ? m.group("job").trim()     : null;
        String name     = m.group("jobname") != null ? m.group("jobname").trim() : null;
        String type     = m.group("type");
        String type2    = m.group("type2");
        // No type noun means the Job or Category is carrying the filter on its own, and the widest
        // pool is what those phrases mean — 22-078C Sice counts every Job Class Zero Cadet she
        // controls, whatever card type each is printed as.
        String tLc  = type  != null ? type.toLowerCase(Locale.ROOT)  : "character";
        String t2Lc = type2 != null ? type2.toLowerCase(Locale.ROOT) : "";
        boolean fwd = tLc.startsWith("forward") || tLc.startsWith("character")
                || t2Lc.startsWith("forward") || t2Lc.startsWith("character");
        boolean bkp = tLc.startsWith("backup")  || tLc.startsWith("character")
                || t2Lc.startsWith("backup")  || t2Lc.startsWith("character");
        boolean mon = tLc.startsWith("monster") || tLc.startsWith("character")
                || t2Lc.startsWith("monster") || t2Lc.startsWith("character");
        return ctx -> {
            int n = ctx.countSelfFieldCards(fwd, bkp, mon, job, null, category, element);
            // The field count ANDs Job and name, so the union is job + name - both.
            if (name != null)
                n += ctx.countSelfFieldCards(fwd, bkp, mon, null, name, category, element)
                   - ctx.countSelfFieldCards(fwd, bkp, mon, job,  name, category, element);
            return n;
        };
    }

    /**
     * The count the payoff of {@code effectText}'s choose gates the chosen card's cost on, or
     * {@code null} when the choose has no such gate. Read off the first sentence of the followup,
     * which is where the choose chain reads the gate from, and claimed only where that chain claims
     * it: a readable count over a readable payoff. Anything else resolves as unread or ungated, so
     * a caller weighing what the payoff reaches must not read a gate into it.
     *
     * <p>Only the field form is read. A choose from a Break Zone picks as it resolves rather than as
     * it goes on the Stack, and each of those gate branches tells the AI itself
     * ({@link #selectWithinCostCeiling}).
     */
    static ToIntFunction<GameContext> chosenCostGate(String effectText, CardData source) {
        if (effectText == null) return null;
        // 5-086L Cecil's Dark is a parser of its own: the damage it deals first counts.
        Matcher darkM = CHOOSE_FORWARD_DEAL_SELF_DAMAGE_BREAK_IF_COST_LE_DAMAGE.matcher(effectText.trim());
        if (darkM.find()) {
            int first = Integer.parseInt(darkM.group("amount"));
            return ctx -> ctx.selfDamageCount() + first;
        }
        Matcher m = CHOOSE_CHARACTER_PATTERN.matcher(escapePeriodInName(effectText, source));
        if (!m.find()) return null;
        String followup = restorePeriodInName(m.group("followup").trim(), source);
        int dot = sentenceBreakOutsideQuotes(followup);
        String primary = dot >= 0 ? followup.substring(0, dot).trim() : followup.trim();
        Matcher gateM = FOLLOWUP_COST_LE_FIELD_COUNT_ACTION.matcher(primary);
        if (!gateM.matches() || costGateUnreadable(gateM)
                || parseTargetAction(gateM.group("payoff").trim(), 0) == null) return null;
        return costGateCount(gateM);
    }

    /**
     * Whether {@code text} harms the first card it chooses and helps the other: "Dull the first Forward and
     * activate the other." (6-107R Ultimecia).
     */
    static boolean helpsTheOther(String text) {
        Matcher m = FOLLOWUP_FIRST_AND_OTHER.matcher(text);
        return m.find() && m.group("othereffect").equalsIgnoreCase("activate")
                && !m.group("firstpfx").trim().toLowerCase().endsWith("activate");
    }

    /**
     * {@link #chosenCostGate}, counted on {@code ctx}'s side now, or {@code -1} when there is no
     * gate — what {@link ActionResolver#preSelectTargets} tells the AI before it picks
     * ({@link GameContext#setAiCostCeiling}).
     */
    static int chosenCostCeiling(String effectText, CardData source, GameContext ctx) {
        ToIntFunction<GameContext> gate = chosenCostGate(effectText, source);
        return gate == null ? -1 : gate.applyAsInt(ctx);
    }

    /** "choose up to 2 Characters. If you control 6 or more Job The Twelve, dull them and Freeze them. Your opponent discards 1 card." (26-037H Halone) */
    private static final Pattern UP_TO_THEN_THE_REST = Pattern.compile("(?i)^choose\\s+up\\s+to\\s+\\d+\\s+[^.]*\\.\\s+"
            + "(?:If\\s+you\\s+control\\s+(?<n>\\d+)\\s+or\\s+more\\s+Job\\s+(?<job>[^,.]+),\\s+dull\\s+them(?:\\s+and\\s+Freeze\\s+them)?|(?<wakes>Activate)\\s+them)\\.\\s+"
            + "(?:Your\\s+opponent\\s+discards\\s+\\d+\\s+cards?\\b|[^.]+?\\s+gains\\s+\\+\\d+\\s+power\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\b)");

    /**
     * The picks {@code effectText} does nothing to, where it goes on to something for its player that a choice of nothing
     * would lose ({@link GameContext#setAiPickForTheRest}): any while its "If you control …" is not met, and an active one
     * for a pick it would only activate (26-044C Sky Samurai). {@code null} for any other text.
     */
    static BiPredicate<GameContext, CardState> harmlessPickForTheRest(String effectText) {
        Matcher m = UP_TO_THEN_THE_REST.matcher(effectText.trim());
        if (!m.find()) return null;
        if (m.group("wakes") != null) return (ctx, state) -> state == CardState.ACTIVE;
        int n = Integer.parseInt(m.group("n"));
        String job = m.group("job").trim();
        return (ctx, state) -> ctx.countSelfFieldCards(true, true, true, job, null, null) < n;
    }

    /**
     * The most power a chosen card may have for "If its power is [equal to or] less than [source]'s
     * power, break it." to reach it, or {@code -1} when {@code effectText} has no such gate
     * ({@link GameContext#setAiPowerCeiling}).
     */
    static int chosenPowerCeiling(String effectText, CardData source, GameContext ctx) {
        if (source == null) return -1;
        Matcher m = FOLLOWUP_BREAK_IF_POWER_BELOW_SOURCE.matcher(effectText.trim());
        if (!m.find() || !m.group("name").trim().equalsIgnoreCase(source.name())) return -1;
        int own = ctx.powerOf(source);
        return Math.max(0, m.group("orequal") != null ? own : own - 1);
    }

    /** The damage standing on the Forward at {@code t}, which it received this turn; 0 for a card in another row. */
    private static int damageOn(GameContext ctx, ForwardTarget t) {
        if (t.zone() != ForwardTarget.CardZone.FORWARD) return 0;
        return t.isP1() ? ctx.p1ForwardCurrentDamage(t.idx()) : ctx.p2ForwardCurrentDamage(t.idx());
    }

    /**
     * The order the AI takes the opponent's cards in for {@code effectText}
     * ({@link GameContext#setAiTargetOrder}), or {@code null} when it has none of its own.
     *
     * <p>Damage equal to the pick's power less N goes to the strongest of those it breaks, then to the
     * strongest: 11-037L Barthandelus breaks only a Forward that has already taken the 2000 his damage
     * is short by. A Counter goes on the card that holds the most of its kind (11-025H Orphan), then on
     * the strongest. "It cannot block this turn." (5-020R Volker) goes to the strongest that still could, and
     * of two picks the dearer comes first where the first is the one to leave the field (13-127H Chime). One that has to
     * block (23-009H Zorn & Thorn) is one {@code source} or another attacker beats ({@link GameContext#worthOfMakingBlock}).
     */
    static ToIntBiFunction<GameContext, ForwardTarget> aiTargetOrderOf(String effectText, CardData source) {
        if (effectText == null) return null;
        if (FOLLOWUP_MUST_BLOCK.matcher(effectText).find() || GIVES_MUST_BLOCK.matcher(effectText).find()) {
            boolean wakes = effectText.toLowerCase(Locale.ROOT).contains("activate it");
            return (c, t) -> c.worthOfMakingBlock(t, source, wakes);
        }
        Matcher exprM = FOLLOWUP_DAMAGE_EXPR.matcher(effectText);
        if (exprM.find() && exprM.group("itspower") != null) {
            int subtract = exprM.group("minus") != null ? Integer.parseInt(exprM.group("minus")) : 0;
            return (c, t) -> {
                int power = c.effectiveTargetPower(t);
                return power + (power > subtract && damageOn(c, t) >= subtract ? 1_000_000 : 0);
            };
        }
        if (CHOSEN_CANNOT_BLOCK.matcher(effectText).find())
            return (c, t) -> (c.mayStillBlock(t) ? 1_000_000 : 0) + c.effectiveTargetPower(t);
        if (CHOSEN_FIRST_LEAVES.matcher(effectText).find())
            return (c, t) -> c.targetCard(t).cost() * 1_000_000 + c.effectiveTargetPower(t);
        Matcher setM = CHOSEN_POWER_BECOMES.matcher(effectText);
        if (setM.find()) {
            int left = Integer.parseInt(setM.group("n"));
            return (c, t) -> (damageOn(c, t) >= left ? 1_000_000 : 0) + c.effectiveTargetPower(t);
        }
        Matcher placeM = CHOSEN_PLACE_COUNTERS.matcher(effectText);
        if (placeM.find()) {
            String counter = placeM.group("name").trim();
            return (c, t) -> c.getCounters(c.targetCard(t), counter) * 1_000_000
                    + (t.zone() == ForwardTarget.CardZone.FORWARD ? c.effectiveTargetPower(t) : 0);
        }
        return null;
    }

    /** What a chosen card has to be, or to have done, for the followup to reach it; {@code label} puts it in words. */
    record PickCondition(String label, BiPredicate<GameContext, ForwardTarget> met) {}

    /**
     * The condition {@code followup} — everything after the "Choose …" — sets on the chosen card
     * itself: "If it is dull or has received damage, break it." (27-031H Moomba). {@code null} when it
     * sets none this reads. The choice happens whether or not the pick meets it.
     */
    static PickCondition pickConditionOf(String followup, CardData source) {
        String text = followup.trim();
        if (FOLLOWUP_DAMAGE_IF_DULL.matcher(text).matches())
            return new PickCondition("it is dull", ActionResolverChoose::isDullForward);
        if (FOLLOWUP_DULL_FREEZE_IF_DAMAGED.matcher(text).matches())
            return new PickCondition("it has received damage this turn", (ctx, t) -> damageOn(ctx, t) > 0);
        if (FOLLOWUP_BREAK_IF_POWER_CHANGED.matcher(text).matches())
            return new PickCondition("its power has been changed", GameContext::targetPowerHasChanged);
        return breakConditionOf(text, source);
    }

    /** The part of {@link #pickConditionOf} whose followup is "…, break it." */
    static PickCondition breakConditionOf(String text, CardData source) {
        if (FOLLOWUP_BREAK_IF_DULL_OR_DAMAGED.matcher(text).matches())
            return new PickCondition("it is dull or has received damage",
                    (ctx, t) -> isDullForward(ctx, t) || damageOn(ctx, t) > 0);
        if (FOLLOWUP_BREAK_IF_DEALT_DAMAGE_TO_FORWARD.matcher(text).matches())
            return new PickCondition("it has dealt damage to a Forward this turn",
                    GameContext::targetHasDealtDamageToForwardThisTurn);
        if (FOLLOWUP_BREAK_IF_BLOCKED_FORWARD.matcher(text).matches())
            return new PickCondition("it blocked a Forward this turn", GameContext::targetBlockedForwardThisTurn);
        if (FOLLOWUP_BREAK_IF_ENTERED_NOT_FROM_HAND.matcher(text).matches())
            return new PickCondition("it has entered the field other than from any player's hand this turn",
                    GameContext::targetEnteredOtherThanFromHandThisTurn);
        if (source == null) return null;
        Matcher below = FOLLOWUP_BREAK_IF_POWER_BELOW_SOURCE.matcher(text);
        if (!below.matches() || !below.group("name").trim().equalsIgnoreCase(source.name())) return null;
        boolean orEqual = below.group("orequal") != null;
        return new PickCondition("its power is " + (orEqual ? "equal to or " : "") + "less than " + source.name() + "'s power",
                (ctx, t) -> {
                    int own = ctx.powerOf(source), its = ctx.effectiveTargetPower(t);
                    return orEqual ? its <= own : its < own;
                });
    }

    private static boolean isDullForward(GameContext ctx, ForwardTarget t) {
        return t.zone() == ForwardTarget.CardZone.FORWARD
                && (t.isP1() ? ctx.p1ForwardState(t.idx()) : ctx.p2ForwardState(t.idx())) == CardState.DULL;
    }

    /**
     * For a "choose …" whose effect then searches the deck by the name or an Element of the card chosen
     * ({@link ActionResolverPatterns#FOLLOWUP_SEARCH_MATCHING_CHOSEN}), whether with the first card chosen the search could
     * take the second; {@code null} for any other effect.
     */
    static BiPredicate<CardData, CardData> searchByTheChosen(String effectText) {
        if (effectText == null) return null;
        for (String sentence : effectText.split("(?<=\\.)\\s+")) {
            Matcher m = FOLLOWUP_SEARCH_MATCHING_CHOSEN.matcher(sentence.trim().replaceFirst("(?i)^you\\s+may\\s+", ""));
            if (!m.matches()) continue;
            String job = m.group("job") == null ? null : m.group("job").trim(), category = m.group("category");
            String type = m.group("searchtype") == null ? "card" : m.group("searchtype").toLowerCase(Locale.ROOT).replaceFirst("s$", "");
            boolean byName = m.group("samename") != null;
            return (chosen, card) -> (switch (type) {
                        case "forward"   -> card.isForward();
                        case "backup"    -> card.isBackup();
                        case "monster"   -> card.isMonster();
                        case "summon"    -> card.isSummon();
                        case "character" -> !card.isSummon();
                        default          -> true;
                    })
                    && CardFilters.meetsJobFilter(card, job) && CardFilters.meetsCategoryFilter(card, category)
                    && (byName ? CardFilters.meetsCardNameFilter(card, chosen.name())
                            : !Collections.disjoint(List.of(chosen.elements()), List.of(card.elements())));
        }
        return null;
    }

    /**
     * {@link #pickConditionOf} the followup of the "choose …" in {@code effectText}, or for 5-076C Botanist's,
     * which prints none, that there is a card of the pick's name to take back; {@code null} when it asks nothing.
     */
    static PickCondition chosenConditionOf(String effectText, CardData source) {
        if (effectText == null) return null;
        Matcher m = CHOOSE_FOLLOWUP_IF_IT.matcher(effectText);
        if (m.find()) return pickConditionOf(m.group("followup"), source);
        if (CHOOSE_OPP_DAMAGED_FWD_IF_HAS_ABILITY_BREAK.matcher(effectText.trim()).matches())
            return new PickCondition("it has a special ability or an action ability", (ctx, t) -> {
                CardData chosen = ctx.targetCard(t);
                return chosen != null && !chosen.actionAbilities().isEmpty();
            });
        if (borrowsChosenSpecial(effectText))
            return new PickCondition("it has a special ability", (ctx, t) -> {
                CardData chosen = ctx.targetCard(t);
                return chosen != null && chosen.actionAbilities().stream().anyMatch(ActionAbility::isSpecial);
            });
        Matcher both = CHOSEN_AND_ANOTHER_GET_COUNTERS.matcher(effectText);
        if (source != null && both.find() && both.group("also").trim().equalsIgnoreCase(source.name()))
            return new PickCondition("it is not " + source.name() + ", which gets a Counter anyway",
                    (ctx, t) -> ctx.targetCard(t) != source);
        Matcher wakes = CHOSEN_AND_ANOTHER_ACTIVATE.matcher(effectText);
        if (source != null && wakes.find() && wakes.group("also").trim().equalsIgnoreCase(source.name()))
            return new PickCondition("it is not " + source.name() + ", which is activated anyway",
                    (ctx, t) -> ctx.targetCard(t) != source);
        if (AbilityTiming.onlySilences(effectText) || SILENCES_WHILE_ON_THE_FIELD.matcher(effectText.trim()).matches())
            return new PickCondition("it has abilities to lose", (ctx, t) -> hasAbilitiesToLose(ctx.targetCard(t)));
        if (AbilityTiming.GIVES_BRAVE.matcher(effectText.trim()).matches())
            return new PickCondition("it has no Brave of its own", (ctx, t) -> !ctx.effectiveTargetHasTrait(t, CardData.Trait.BRAVE));
        Matcher sameName = CHOSEN_NAME_IN_BZ_TO_HAND.matcher(effectText);
        return !sameName.find() ? null : new PickCondition("a card of its name is in your Break Zone",
                (ctx, t) -> ctx.ownBreakZoneHoldsCharacterNamed(ctx.targetCard(t).name()));
    }

    /** "Choose 1 Forward opponent controls. As long as Meliadoul is on the field, it loses all its abilities." (20-116R) */
    private static final Pattern SILENCES_WHILE_ON_THE_FIELD = Pattern.compile(
            "(?i)^choose\\s+1\\s+[^.]+\\.\\s+As\\s+long\\s+as\\s+[^.]+?\\s+is\\s+on\\s+the\\s+field,\\s+it\\s+loses\\s+all\\s+(?:its\\s+)?abilities\\.?$");

    /** Whether {@code card}, on the field, would lose anything by losing its abilities: more than what it did as it entered. */
    private static boolean hasAbilitiesToLose(CardData card) {
        return card != null && (!card.traits().isEmpty() || !card.fieldAbilities().isEmpty() || !card.actionAbilities().isEmpty()
                || card.autoAbilities().stream().anyMatch(a -> !a.trigger().equals("enters the field")));
    }

    /**
     * {@code select}, with the AI told for its length that the payoff is gated on {@code ceiling}
     * ({@link GameContext#setAiCostCeiling}) — how a gate that chooses as it resolves, which is
     * every choose from a Break Zone, steers the pick. Cleared after, as the hint is only ever true
     * of this one selection.
     */
    static List<ForwardTarget> selectWithinCostCeiling(GameContext ctx, int ceiling,
            Supplier<List<ForwardTarget>> select) {
        ctx.setAiCostCeiling(ceiling);
        try {
            return select.get();
        } finally {
            ctx.setAiCostCeiling(-1);
        }
    }

    /**
     * The card a chosen {@link ForwardTarget} names, across every zone a choose can reach.
     *
     * <p>{@code GameContext.targetCard} answers for the three field rows and returns {@code null}
     * for a Break Zone row, which is the one that matters here: the cost gates that use this
     * choose from a Break Zone as often as from the field, and a null read there would have let
     * every one of those cards through the gate untested.
     */
    private static CardData chosenTargetCard(GameContext ctx, ForwardTarget t) {
        if (t == null) return null;
        if (t.zone() == ForwardTarget.CardZone.BREAK_ZONE)
            return t.isP1() ? ctx.p1BreakZoneCard(t.idx()) : ctx.p2BreakZoneCard(t.idx());
        return ctx.targetCard(t);
    }

    /** The log label for a delayed clause: its description when there is one, else the text. */
    private static String describeDelayed(String delayedText, CardData source) {
        String d = fullDescription(delayedText, source);
        return d != null ? d : delayedText;
    }
    /**
     * What the Choose chain returns for a header it recognised and a followup it did not: a log
     * line. A type of its own so a caller that re-enters the chain on part of a text can tell an
     * unread part from a read one — both come back non-null.
     */
    record UnreadFollowup(String followup) implements Consumer<GameContext> {
        @Override public void accept(GameContext ctx) {
            ctx.logEntry("[ActionResolver] Choose effect — followup not yet implemented: " + followup);
        }
    }

    /**
     * "Choose … . &lt;base&gt;. If &lt;game-state condition&gt;, &lt;alt&gt; instead." — the
     * upgrade sentence, read with the base it replaces. 17-069C Warrior, 18-099C Leo, 25-036R King.
     *
     * <p>Called only with a secondary the split could not read, so it claims nothing another reader
     * has: unread, the primary branch ran the base and the upgrade logged "not yet implemented".
     * "Instead" makes it one or the other, so each half goes back through the chain whole, under
     * the same header, and the condition picks which runs. Both halves and the condition must be
     * understood, or this declines and the text stays a logged gap rather than half a card.
     *
     * <p>Conditions on the chosen card ("If it is blocking") are declined: the condition is tested
     * before the choice, when there is no card to ask.
     */
    static Consumer<GameContext> stateGatedInsteadUpgrade(String header, String baseText, String upgradeText,
                                                          CardData source, int xValue,
                                                          Consumer<GameContext> chooseOnly) {
        Matcher u = SECONDARY_STATE_GATED_INSTEAD.matcher(upgradeText.trim());
        if (!u.matches()) return null;
        String condText = u.group("cond").trim();
        DamageInsteadCondition gate = bindConditionToSource(parseDamageInsteadCondition(condText), source);
        // A condition on the chosen card is settled per card, after the choice — for a choice on
        // the field. One from a Break Zone ("Add it to your hand. If it is …, play it onto the field
        // instead.", 17-009C) is the added-card reader's, which follows the card out of the zone.
        BiPredicate<GameContext, ForwardTarget> perTarget = chosenCardCondition(condText, gate);
        if (perTarget != null && BREAK_ZONE_WORDS.matcher(header).find()) return null;
        if (perTarget != null)
            return perTargetInsteadUpgrade(baseText, u.group("alt").trim(), condText, perTarget, source, xValue, chooseOnly);
        // "the Forward is Card Name X" is the triggering card's name in an enters-the-field text,
        // but after a choose it is the chosen one — 5-142H Rosa's, read per target further down.
        if (gate == null || gate instanceof DamageInsteadCondition.TargetIsActive
                || gate instanceof DamageInsteadCondition.TargetIsMultiElement
                || gate instanceof DamageInsteadCondition.EnteredCardNamed) return null;
        if (gate instanceof DamageInsteadCondition.NamedPowerAtLeast np
                && (source == null || !np.name().equalsIgnoreCase(source.name()))) return null;
        String altText = u.group("alt").trim();
        // A half that joins a second action is declined unless targetActionAndEffect reads both
        // parts. The other branches it could reach match with find(), and non-null says only that
        // one of them took something: 16-137S Rikku's "put it on top of its owner's deck and draw
        // 1 card" came back from the put branch as the put alone.
        if (joinsUnreadSecondAction(baseText, source, xValue) || joinsUnreadSecondAction(altText, source, xValue))
            return null;
        if (!leadingGateReadAsBoardState(baseText, source) || !leadingGateReadAsBoardState(altText, source))
            return null;
        Consumer<GameContext> base = tryParseChooseCharacterInner(header + baseText.trim() + ".", source, xValue);
        Consumer<GameContext> alt;
        if (REFERS_TO_CHOSEN.matcher(altText).find() || CHOSEN_AS_SUBJECT.matcher(altText).find()) {
            alt = tryParseChooseCharacterInner(
                    header + Character.toUpperCase(altText.charAt(0)) + altText.substring(1) + ".", source, xValue);
        } else {
            // An alt that never mentions the chosen card — "activate all the Backups you control"
            // (1-082R, 8-050C) — stands on its own, and is read on its own: put back under the
            // header, the chain's find() branches read it as an action on the choice. The choice
            // still happens, as printed, before it.
            Consumer<GameContext> standalone = parse(altText, source, xValue);
            alt = standalone == null ? null : ctx -> {
                chooseOnly.accept(ctx);
                standalone.accept(ctx);
            };
        }
        if (base == null || alt == null || base instanceof UnreadFollowup || alt instanceof UnreadFollowup) return null;
        return ctx -> {
            boolean met = insteadConditionMet(ctx, gate);
            ctx.logEntry("Effect: " + condText + (met ? " — " + altText + " instead" : " — not met"));
            (met ? alt : base).accept(ctx);
        };
    }

    /**
     * A secondary sentence about the chosen card that nothing else reads — 24-073H Valigarmanda's
     * "Deal it 9000 damage.", 14-070C Ba'Gamnan's "It gains "If possible, this Forward must block."
     * …" — sent back through the chain under the same header, with the cards already chosen
     * preloaded. On its own "it" means nothing; as a followup it is the choice, and every branch
     * the chain has for a single sentence can read it.
     *
     * <p>Only a sentence that opens on the chosen card ({@link ActionResolverPatterns#SECONDARY_OPENS_ON_CHOSEN})
     * and finds no card of its own outside a quotation: "Search for 1 Summon and add it to your hand"
     * would otherwise add the chosen Forward.
     *
     * <p>Null unless the chain reads the sentence: an {@link UnreadFollowup} is declined, so the
     * secondary stays a logged gap rather than becoming a second, silent one.
     */
    static Consumer<GameContext> secondaryOnChosen(String header, String secondaryText, CardData source, int xValue) {
        String s = secondaryText.trim();
        // An odd quote count is a split through a quotation — 22-122L Tidus's option menu, whose
        // "Put it on top of its owner's deck." belongs to a Backup chosen by another option.
        if (s.isEmpty() || !SECONDARY_OPENS_ON_CHOSEN.matcher(s).lookingAt()
                || s.chars().filter(ch -> ch == '"').count() % 2 != 0
                || SENTENCE_FINDS_A_CARD.matcher(s.replaceAll("\"[^\"]*\"", "")).find()) return null;
        String sentence = Character.toUpperCase(s.charAt(0)) + s.substring(1) + (s.matches("(?s).*[.!\"]") ? "" : ".");
        Consumer<GameContext> onChosen = tryParseChooseCharacterInner(header + sentence, source, xValue);
        if (onChosen == null || onChosen instanceof UnreadFollowup) return null;
        return ctx -> {
            ctx.preloadTargets(ctx.lastChosenTargets());
            onChosen.accept(ctx);
        };
    }

    /**
     * "Search for N &lt;type&gt; with the same name and add it to your hand | put it onto the
     * field." after a remove-from-game primary — the name of the card the removal took
     * ({@code removed}, filled by that branch as it resolves). Null for any other secondary,
     * including the "of the same Element" form, which nothing here needs.
     */
    static Consumer<GameContext> searchSameNameAsRemoved(String secondaryText, List<CardData> removed) {
        Matcher m = FOLLOWUP_SEARCH_MATCHING_CHOSEN.matcher(secondaryText.trim().replaceAll("[.!]$", ""));
        if (!m.matches() || m.group("samename") == null
                || m.group("job") != null || m.group("category") != null) return null;
        int count = Integer.parseInt(m.group("count"));
        String type = m.group("searchtype") != null ? m.group("searchtype").toLowerCase(Locale.ROOT) : "";
        boolean anyType = type.isEmpty() || type.startsWith("card");
        boolean fwd = anyType || type.startsWith("forward") || type.startsWith("character");
        boolean bkp = anyType || type.startsWith("backup")  || type.startsWith("character");
        boolean mon = anyType || type.startsWith("monster") || type.startsWith("character");
        boolean sum = anyType || type.startsWith("summon");
        String destination = m.group("destination").toLowerCase(Locale.ROOT).contains("hand") ? "hand" : "field";
        return ctx -> {
            if (removed.isEmpty()) {
                ctx.logEntry("Nothing was removed — no search takes place");
                return;
            }
            String name = removed.get(0).name();
            ctx.logEntry("Effect: search for " + count + " named " + name + " → " + destination);
            ctx.searchDeckForCard(fwd, bkp, mon, sum, -1, null, name, null, null, null, null, null,
                    destination, count, false, null);
        };
    }

    /**
     * The count behind "N multiplied by each &lt;what&gt;" — "Forward of cost 3 or less you control"
     * (15-012H Faris), "card in your Break Zone" (29-103H Setzer) — or null for any other wording.
     */
    static ToIntFunction<GameContext> multipliedDamageCount(String what) {
        Matcher m = MULTIPLIED_BY_EACH_OWN_FORWARD_COST.matcher(what.trim());
        if (m.matches()) {
            int n = Integer.parseInt(m.group("cost"));
            boolean less = m.group("cmp").equalsIgnoreCase("less");
            return ctx -> {
                int count = 0;
                // The field count takes an exact cost; "or less | or more" is the sum over the range.
                for (int c = less ? 0 : n; c <= (less ? n : 20); c++)
                    count += ctx.countSelfFieldCards(true, false, false, null, null, null, null, c);
                return count;
            };
        }
        if (what.trim().matches("(?i)card\\s+in\\s+your\\s+Break\\s+Zone"))
            return ctx -> ctx.countSelfBreakZoneCards(null, null);
        return null;
    }

    /** {@code followup} with the count of {@link #COUNT_FIRST_POWER_BOOST} moved behind the power it counts for. */
    static String countLast(String followup) {
        return COUNT_FIRST_POWER_BOOST.matcher(followup).replaceFirst("${gain} for each ${count}");
    }

    /**
     * "[Until the end of the turn, ]it gains "&lt;A&gt;" and "&lt;B&gt;"[ until the end of the turn]."
     * anywhere in a choose followup, as one sentence per grant — so each reaches the branch that
     * reads it. 22-057R Carbuncle and 27-124S Cloud: the cannot-be-broken arm find()'d the first
     * quotation and the second was dropped. 21-072H Tulien's pair is left whole for
     * {@link #isMustAttackAndMustBlockGrant}, which reads it that way; a pair with no turn scope
     * (22-034H Medusa's permanent one) is left alone.
     */
    static String splitTwoQuotedGrants(String followup) {
        if (isMustAttackAndMustBlockGrant(followup)) return followup;
        Matcher g = TWO_QUOTED_GRANTS_SENTENCE.matcher(followup);
        StringBuilder out = new StringBuilder();
        boolean changed = false;
        while (g.find()) {
            if ((g.group("lead") == null) == (g.group("trail") == null)) continue;
            // Both clauses must be about the card receiving them. One naming a third party
            // ("Tulien must attack …") is a different effect, declined whole rather than half-read.
            if (!GRANT_ABOUT_ITS_CARRIER.matcher(g.group("a")).find()
                    || !GRANT_ABOUT_ITS_CARRIER.matcher(g.group("b")).find()) continue;
            String subject = g.group("subject");
            subject = Character.toUpperCase(subject.charAt(0)) + subject.substring(1);
            g.appendReplacement(out, Matcher.quoteReplacement(
                    subject + " \"" + g.group("a") + "\" until the end of the turn. "
                    + subject + " \"" + g.group("b") + "\" until the end of the turn."));
            changed = true;
        }
        if (!changed) return followup;
        g.appendTail(out);
        return out.toString();
    }

    /**
     * "[Until the end of the turn, ]it gains +N power and "&lt;grant&gt;"." as the two sentences it
     * is — "It gains +N power until the end of the turn. It gains "&lt;grant&gt;" until the end of
     * the turn." — so the boost reads as the primary and the grant as a secondary on the same card.
     * Read whole, the power branches find() the front and the grant was dropped: 13-050R Mid,
     * 20-109H Cecil, 14-029R Shivalry, 18-020C Quistis, 23-041C Jornee, 23-083H Queen. Any other
     * followup comes back unchanged.
     */
    static String splitPowerAndQuotedGrant(String followup) {
        Matcher g = FOLLOWUP_GAINS_POWER_AND_QUOTED_UNTIL_EOT.matcher(followup.trim());
        if (!g.matches() || (g.group("lead") == null) == (g.group("trail") == null)) return followup;
        String subject = g.group("subject");
        subject = Character.toUpperCase(subject.charAt(0)) + subject.substring(1);
        String boost = g.group("only") != null ? g.group("only") : "+" + g.group("amount") + " power" + g.group("traits");
        return subject + " " + boost + " until the end of the turn. "
                + subject + " " + g.group("quoted") + " until the end of the turn." + g.group("rest");
    }

    /**
     * A followup made only of "If its cost is N or less|more, &lt;action&gt;." sentences, as one
     * (test, action) pair per sentence in printed order, or null when any sentence is not that
     * shape or its action is not one {@code parseTargetAction} reads whole. 29-037C MAI, and 8-078L
     * Nacht's "If its cost is X, break it.", tested against {@code xValue}. Playing the chosen card
     * from a Break Zone is not an action on a target, and "If its cost is X, play it onto the
     * field." has a branch of its own ({@link ActionResolverPatterns#FOLLOWUP_PLAY_IF_COST_IS_X}).
     */
    static List<Map.Entry<Predicate<CardData>, BiConsumer<GameContext, List<ForwardTarget>>>>
            costGatedBranches(String followup, int xValue) {
        List<String> sentences = costGatedSentences(followup);
        if (sentences.isEmpty()) return null;
        List<Map.Entry<Predicate<CardData>, BiConsumer<GameContext, List<ForwardTarget>>>> out = new ArrayList<>();
        for (String s : sentences) {
            Matcher m = CHOSEN_COST_GATED_SENTENCE.matcher(s.trim());
            if (!m.matches()) return null;
            String action = m.group("action").trim();
            if (JOINS_SECOND_ACTION.matcher(action).find()) return null;
            BiConsumer<GameContext, List<ForwardTarget>> act = parseTargetAction(action, xValue);
            if (act == null) return null;
            if (m.group("n") == null) {
                if (action.toLowerCase(Locale.ROOT).startsWith("play ")) return null;
                out.add(Map.entry(c -> c.cost() == xValue, act));
                continue;
            }
            int n = Integer.parseInt(m.group("n"));
            boolean less = m.group("cmp").equalsIgnoreCase("less");
            out.add(Map.entry(c -> less ? c.cost() <= n : c.cost() >= n, act));
        }
        return out;
    }

    /** {@code followup}'s sentences, less any that only says when the ability may be used. */
    static List<String> costGatedSentences(String followup) {
        return Arrays.stream(followup.trim().split("(?<=[.!])\\s+"))
                .filter(s -> !s.toLowerCase(Locale.ROOT).startsWith("you can only use this ability"))
                .toList();
    }

    /**
     * The card a "you may put 1 &lt;what&gt; …" price names, as a test of the controller's own field
     * cards built at resolution (Delita's "of the same cost" reads the card just chosen), or null
     * when any of the wording is not read. See {@link ActionResolverPatterns#OWN_PAY_FILTER}.
     */
    static BiFunction<GameContext, List<ForwardTarget>, Predicate<CardData>> ownPayFilter(String what) {
        String w = what.trim().replaceFirst("(?i)\\s+you\\s+control$", "").replaceFirst("(?i)^of\\s+your\\s+", "");
        Matcher f = OWN_PAY_FILTER.matcher(w);
        if (!f.matches()) return null;
        String type = f.group("type").toLowerCase(Locale.ROOT).replaceAll("s$", "");
        Predicate<CardData> ofType = switch (type) {
            case "forward" -> CardData::isForward;
            case "backup"  -> CardData::isBackup;
            case "monster" -> CardData::isMonster;
            default        -> c -> true;
        };
        Predicate<CardData> base = ofType;
        if (f.group("cost") != null) {
            int n = Integer.parseInt(f.group("cost"));
            boolean less = f.group("cmp").equalsIgnoreCase("less");
            base = base.and(c -> less ? c.cost() <= n : c.cost() >= n);
        }
        if (f.group("other") != null) {
            String other = f.group("other").trim();
            base = base.and(c -> !c.name().equalsIgnoreCase(other));
        }
        final Predicate<CardData> fixed = base;
        if (f.group("same") == null) return (ctx, chosen) -> fixed;
        // "of the same cost" — as the Forward just chosen; nothing is eligible without one.
        return (ctx, chosen) -> {
            CardData first = chosen.isEmpty() ? null : ctx.targetCard(chosen.get(0));
            if (first == null) return c -> false;
            int cost = first.cost();
            return fixed.and(c -> c.cost() == cost);
        };
    }

    /**
     * The condition of an "If it is …, … instead." upgrade as a test of one chosen card, or null when
     * it is not about the chosen card: its combat state ("it is blocking", 1-106C Golem), what it is
     * ("it is a Job Chocobo or a Card Name Chocobo", 16-055C Chocobo Sam, read by
     * {@code parseRevealCondition}), or the two target states {@code parseDamageInsteadCondition}
     * already reads (active, Multi-Element).
     */
    private static BiPredicate<GameContext, ForwardTarget> chosenCardCondition(String condText,
                                                                           DamageInsteadCondition gate) {
        if (gate instanceof DamageInsteadCondition.TargetIsActive
                || gate instanceof DamageInsteadCondition.TargetIsMultiElement)
            return (ctx, t) -> resolveInsteadDamage(ctx, t, gate, 0, 1) == 1;
        Matcher it = CHOSEN_CARD_IS.matcher(condText);
        if (!it.matches()) return null;
        String what = it.group("what").trim();
        if (what.equalsIgnoreCase("blocking"))
            return (ctx, t) -> t.zone() == ForwardTarget.CardZone.FORWARD
                    && (t.isP1() ? ctx.isP1ForwardBlocking(t.idx()) : ctx.isP2ForwardBlocking(t.idx()));
        if (what.equalsIgnoreCase("attacking"))
            return (ctx, t) -> t.zone() == ForwardTarget.CardZone.FORWARD
                    && (t.isP1() ? ctx.isP1ForwardAttacking(t.idx()) : ctx.isP2ForwardAttacking(t.idx()));
        Predicate<CardData> filter = parseRevealCondition(what);
        if (filter == null) return null;
        return (ctx, t) -> {
            CardData card = ctx.targetCard(t);
            return card != null && filter.test(card);
        };
    }

    /**
     * The per-card form of {@link #stateGatedInsteadUpgrade}: choose, then each chosen card gets the
     * alt when the condition holds for it and the base when it does not. Both halves must be one
     * action on the chosen cards that {@code parseTargetAction} reads, or this declines.
     */
    private static Consumer<GameContext> perTargetInsteadUpgrade(String baseText, String altText, String condText,
                                                                 BiPredicate<GameContext, ForwardTarget> holds,
                                                                 CardData source, int xValue,
                                                                 Consumer<GameContext> chooseOnly) {
        if (joinsUnreadSecondAction(baseText, source, xValue) || joinsUnreadSecondAction(altText, source, xValue)
                || LEADING_IF_GATE.matcher(baseText.trim()).lookingAt()) return null;
        BiConsumer<GameContext, List<ForwardTarget>> base = parseTargetAction(baseText, xValue);
        BiConsumer<GameContext, List<ForwardTarget>> alt  = parseTargetAction(altText, xValue);
        if (base == null || alt == null) return null;
        return ctx -> {
            chooseOnly.accept(ctx);
            List<ForwardTarget> met = new ArrayList<>(), unmet = new ArrayList<>();
            for (ForwardTarget t : ctx.lastChosenTargets()) (holds.test(ctx, t) ? met : unmet).add(t);
            if (!met.isEmpty()) {
                ctx.logEntry("Effect: " + condText + " — " + altText + " instead");
                alt.accept(ctx, met);
            }
            if (!unmet.isEmpty()) base.accept(ctx, unmet);
        };
    }

    /**
     * False when {@code clause} opens with an "If &lt;cond&gt;, " whose condition is not a board
     * state {@code parseDamageInsteadCondition} reads. Those are the gates the chain's state-gate
     * branch settles first when the clause goes back through it; any other — 3-102R Odin's "If it
     * has 7000 power or less" — reaches a find() branch that takes the action and drops the gate.
     */
    private static boolean leadingGateReadAsBoardState(String clause, CardData source) {
        Matcher gate = LEADING_IF_GATE.matcher(clause.trim());
        if (!gate.lookingAt()) return true;
        String cond = clause.trim().substring(0, gate.end()).replaceFirst("(?i)^If\\s+", "").replaceFirst(",\\s*$", "");
        return boardStateCondition(cond, source) != null;
    }

    /**
     * {@code cond} as a board state {@code parseDamageInsteadCondition} reads and binds to the
     * source, or null — and null too for the variants that ask about a chosen or entering card,
     * or about a named card's power, which a test of the board alone cannot answer.
     */
    static DamageInsteadCondition boardStateCondition(String cond, CardData source) {
        DamageInsteadCondition c = bindConditionToSource(parseDamageInsteadCondition(cond), source);
        return c == null || c instanceof DamageInsteadCondition.TargetIsActive
                || c instanceof DamageInsteadCondition.TargetIsMultiElement
                || c instanceof DamageInsteadCondition.EnteredCardNamed
                || c instanceof DamageInsteadCondition.NamedPowerAtLeast ? null : c;
    }

    /**
     * "If &lt;condition&gt;, also &lt;action&gt;." after a choose followup — 17-098R Cissnei, 20-122R
     * Leslie, 25-026C SOLDIER Candidate, 27-025C Klara, 28-093H Lightning. The condition is a board
     * state or "the discarded card is &lt;filter&gt;" (the card the effect discarded); an action on
     * "it"/"them" goes to the chosen cards, anything else runs on its own. Both must read, or null.
     */
    static Consumer<GameContext> secondaryConditionGatedAlsoAction(String secondaryText, CardData source, int xValue) {
        Matcher m = SECONDARY_IF_ALSO_ACTION.matcher(secondaryText.trim());
        if (!m.matches()) return null;
        String condText = m.group("cond").trim();
        String action   = m.group("action").trim();
        Predicate<GameContext> gate;
        Matcher disc = DISCARDED_CARD_IS.matcher(condText);
        if (disc.matches()) {
            Predicate<CardData> filter = parseRevealCondition(disc.group("filter").trim());
            if (filter == null) return null;
            // The card the effect discarded — "discard 1 card. When you do so, choose …", where the
            // "When you do so" has already stopped the chain if the discard found nothing.
            gate = ctx -> {
                CardData d = ctx.lastDiscardedCard();
                return d != null && filter.test(d);
            };
        } else {
            DamageInsteadCondition c = boardStateCondition(condText, source);
            // "If you paid the extra cost" is settled by rewriting the text before it is parsed
            // (applyExtraCostPaid / stripExtraCostClause); the printed wording stays unread so the
            // rewrite is the only thing that can pay it out (18-045C Dryad).
            if (c == null || c instanceof DamageInsteadCondition.PaidExtraCost) return null;
            gate = ctx -> insteadConditionMet(ctx, c);
        }
        if (JOINS_SECOND_ACTION.matcher(action).find()) return null;
        Consumer<GameContext> run;
        if (REFERS_TO_CHOSEN.matcher(action).find() || CHOSEN_AS_SUBJECT.matcher(action).find()) {
            BiConsumer<GameContext, List<ForwardTarget>> onChosen = parseTargetAction(action, xValue);
            if (onChosen == null) return null;
            run = ctx -> onChosen.accept(ctx, ctx.lastChosenTargets());
        } else {
            run = parse(Character.toUpperCase(action.charAt(0)) + action.substring(1) + ".", source, xValue);
            if (run == null) return null;
        }
        final Consumer<GameContext> payoff = run;
        return ctx -> {
            if (!gate.test(ctx)) {
                ctx.logEntry("Effect: " + condText + " — not met");
                return;
            }
            ctx.logEntry("Effect: " + condText + " — also " + action);
            payoff.accept(ctx);
        };
    }

    /**
     * True when {@code clause} goes on to a second action that nothing here is sure to read with the
     * first. A leading "If &lt;cond&gt;, " is set aside — its comma joins a gate, not an action — and
     * "Dull it and Freeze it" is read whole everywhere. Otherwise, with no gate in front, the clause
     * passes when {@link #targetActionAndEffect} reads both parts.
     */
    private static boolean joinsUnreadSecondAction(String clause, CardData source, int xValue) {
        String t = clause.trim().replaceAll("[.!]$", "");
        Matcher gate = LEADING_IF_GATE.matcher(t);
        boolean gated = gate.lookingAt();
        String core = gated ? t.substring(gate.end()) : t;
        if (!JOINS_SECOND_ACTION.matcher(core).find()) return false;
        if (FOLLOWUP_DULL_AND_FREEZE.matcher(core).matches()) return false;
        return gated || targetActionAndEffect(core, source, xValue) == null;
    }

    /**
     * "&lt;action on the chosen card&gt;[,] and &lt;effect of its own&gt;" — 11-055R Pandemonium's
     * "Activate it, and deal 2000 damage to all the Forwards opponent controls", 16-137S Rikku's
     * "put it on top of its owner's deck and draw 1 card".
     *
     * <p>Each "and" is tried as the join, left to right. The left part must be one action on the
     * chosen card that {@code parseTargetAction} reads and that joins nothing further; the right
     * part must parse on its own and must not point back at the chosen card ("it", "its", "them"),
     * which a standalone parse cannot see. Both or nothing: unread, the Activate branch took
     * Pandemonium's activation out of the front of the clause and dropped the damage.
     */
    static BiConsumer<GameContext, List<ForwardTarget>> targetActionAndEffect(String clause, CardData source,
                                                                              int xValue) {
        AndJoin j = splitTargetActionAndEffect(clause, source, xValue);
        return j != null ? j.action() : null;
    }

    /**
     * Where {@link #targetActionAndEffect} splits a clause, and how it reads each side: {@code left}
     * is an action on the chosen cards, and so is {@code right} when {@code rightOnChosen}; otherwise
     * {@code right} stands on its own. The describer names the two parts from this, so it reports
     * the split the chain runs.
     */
    record AndJoin(String left, String right, boolean rightOnChosen,
                   BiConsumer<GameContext, List<ForwardTarget>> action) {}

    static AndJoin splitTargetActionAndEffect(String clause, CardData source, int xValue) {
        String t = clause.trim().replaceAll("[.!]$", "");
        Matcher and = CLAUSE_AND_JOIN.matcher(t);
        while (and.find()) {
            String left  = t.substring(0, and.start()).trim();
            String right = t.substring(and.end()).trim();
            // No comma in the left part: "If its cost is …, break it" (24-065H Fenrir) is a gate
            // around the action, and parseTargetAction would find the break and drop the gate.
            if (left.isEmpty() || right.isEmpty() || left.contains(",")
                    || JOINS_SECOND_ACTION.matcher(left).find()) continue;
            BiConsumer<GameContext, List<ForwardTarget>> act = parseTargetAction(left, xValue);
            if (act == null) continue;
            // A right part whose subject is the chosen cards (21-107R Mihli's "Activate them and they
            // gain +1000 power …") is a second action on them: parsed standalone, its "they" had no
            // one to mean and the boost went to the source. Any other back-reference ("Dull it and
            // Freeze it") declines — those pairs have readers of their own.
            if (CHOSEN_AS_SUBJECT.matcher(right).lookingAt()) {
                if (JOINS_SECOND_ACTION.matcher(right).find()) continue;
                BiConsumer<GameContext, List<ForwardTarget>> then = parseTargetAction(right, xValue);
                if (then == null) continue;
                return new AndJoin(left, right, true, (ctx, ts) -> {
                    act.accept(ctx, ts);
                    then.accept(ctx, ts);
                });
            }
            if (REFERS_TO_CHOSEN.matcher(right).find() || CHOSEN_AS_SUBJECT.matcher(right).find()) continue;
            Consumer<GameContext> effect = parse(right, source, xValue);
            if (effect == null) continue;
            return new AndJoin(left, right, false, (ctx, ts) -> {
                act.accept(ctx, ts);
                effect.accept(ctx);
            });
        }
        return null;
    }

    /**
     * "If &lt;condition&gt;, &lt;action&gt; it/them/this Forward also." — a choose followup's
     * second sentence, adding one more action to the cards the first sentence already chose and
     * gating it on a condition. 1-059R Laguna, 1-043H Snow and 5-029L Orphan.
     *
     * <p>Built here rather than parsed standalone for the reason every secondary in this block is:
     * the sentence's "it" is the card the primary chose, which only {@code lastChosenTargets()}
     * knows. Left to the general chain, Laguna's sentence matched nothing and Snow's matched a
     * bare Freeze that had no target to act on.
     *
     * <p>Returns {@code null} unless <em>both</em> halves are understood, so a condition or a verb
     * this does not read falls through to the chain below rather than silently applying half the
     * sentence.
     */
    static Consumer<GameContext> secondaryConditionGatedActionAlso(String secondaryText) {
        Matcher m = SECONDARY_CONDITION_GATED_ACTION_ALSO.matcher(secondaryText.trim());
        if (!m.matches()) return null;
        Predicate<GameContext> gate = alsoGateCondition(m.group("cond").trim());
        if (gate == null) return null;
        final String actionText = m.group("action").trim();
        // Rebuilt as "<verb> it" so the shared target-action vocabulary answers for it; the
        // pronoun the card actually printed ("this forward") is not one of that vocabulary's.
        BiConsumer<GameContext, List<ForwardTarget>> action = parseTargetAction(actionText + " it", 0);
        if (action == null) return null;
        final String condLabel = m.group("cond").trim();
        return ctx -> {
            if (!gate.test(ctx)) {
                ctx.logEntry("Effect: " + condLabel + " — not met, " + actionText + " skipped");
                return;
            }
            List<ForwardTarget> chosen = ctx.lastChosenTargets();
            if (chosen.isEmpty()) {
                ctx.logEntry("Effect: nothing was chosen — " + actionText + " skipped");
                return;
            }
            ctx.logEntry("Effect: " + condLabel + " — " + actionText + " the chosen card(s) also");
            action.accept(ctx, chosen);
        };
    }

    /**
     * "If it is &lt;filter&gt;, it also gains &lt;payload&gt;." — the second sentence of a choose
     * followup, gated on what the chosen card <em>is</em>. 6-004C Kiros, and see
     * {@link ActionResolverPatterns#SECONDARY_CHOSEN_CARD_GATED_GRANT_ALSO} for the other four
     * printings and why they decline.
     *
     * <p>Tested per target rather than once for the selection, which is what makes the gate mean
     * what it says: "it" is each chosen card, so on a text choosing several only the ones matching
     * the filter are granted. Every printing chooses one, so nothing in the corpus can tell the
     * difference today — but resolving it once for the whole list would be reading the sentence as
     * the board-state gate beside it, which it is not.
     *
     * <p>The card is read through {@code targetCard} at resolution, not captured at selection: the
     * primary sentence resolves in between, and on this family it is a power boost that can move
     * nothing — but a target's slot is only guaranteed current when it is read.
     */
    static Consumer<GameContext> secondaryChosenCardGatedGrantAlso(String secondaryText) {
        Matcher m = SECONDARY_CHOSEN_CARD_GATED_GRANT_ALSO.matcher(secondaryText.trim());
        if (!m.matches()) return null;
        Predicate<CardData> gate = parseRevealCondition(m.group("cond").trim());
        if (gate == null) return null;
        final String payload = m.group("payload").trim();
        BiConsumer<GameContext, List<ForwardTarget>> action = parseTargetAction("it gains " + payload, 0);
        // The quoted shield, with its own duration — 25-061R Scarmiglione's Golbez. Declined here, the
        // sentence fell to the standalone parse, which found the quotation and shielded Scarmiglione
        // whatever had been chosen.
        Matcher shieldM = FOLLOWUP_GAINS_CANNOT_BE_CHOSEN.matcher("it gains " + payload);
        if (action == null && shieldM.matches()) {
            String scope = shieldM.group("scope").toLowerCase(Locale.ROOT);
            boolean bs = scope.contains("summon"), ba = scope.contains("abilit");
            boolean nextTurn = shieldM.group("nextTurn") != null;
            action = (ctx, ts) -> ts.forEach(t -> {
                if (nextTurn) ctx.shieldCannotBeChosenUntilYourNextTurn(t, bs, ba);
                else          ctx.shieldCannotBeChosen(t, bs, ba);
            });
        }
        // A quoted trigger, turn-scoped by a leading or trailing "until the end of the turn" —
        // 15-004C Edgar, 9-075R Yang. Granted as an auto ability, and only one parseAutoAbilities
        // reads: the chain had run the choose inside the quotation on the spot.
        Matcher quotedM = QUOTED_GRANT_PAYLOAD.matcher(payload);
        if (action == null && quotedM.matches()
                && secondaryText.replaceAll("\"[^\"]*\"", "").matches("(?is).*\\buntil\\s+the\\s+end\\s+of\\s+the\\s+turn\\b.*")
                && grantableTrigger(quotedM.group("quoted").trim())) {
            final String granted = quotedM.group("quoted").trim();
            action = (ctx, ts) -> ts.forEach(t -> ctx.grantAutoAbilityUntilEndOfTurn(t, granted));
        }
        if (action == null) return null;
        final BiConsumer<GameContext, List<ForwardTarget>> grant = action;
        final String condLabel = m.group("cond").trim();
        return ctx -> {
            List<ForwardTarget> chosen = ctx.lastChosenTargets();
            if (chosen.isEmpty()) {
                ctx.logEntry("Effect: nothing was chosen — the " + condLabel + " grant is skipped");
                return;
            }
            List<ForwardTarget> matching = new ArrayList<>();
            for (ForwardTarget t : chosen) {
                CardData card = ctx.targetCard(t);
                if (card != null && gate.test(card)) matching.add(t);
            }
            if (matching.isEmpty()) {
                ctx.logEntry("Effect: the chosen card is not " + (condLabel.matches("(?i)an?\\s.*") ? "" : "a ") + condLabel
                        + " — it gains no " + payload);
                return;
            }
            ctx.logEntry("Effect: the chosen card is " + (condLabel.matches("(?i)an?\\s.*") ? "" : "a ") + condLabel
                    + " — it also gains " + payload);
            grant.accept(ctx, matching);
        };
    }

    /**
     * "If it is &lt;filter&gt;, [Self] gains &lt;grant&gt;." — one or more branch sentences trailing a
     * choose, each gated on what the chosen card is and each granting to the source. 12-075R Alba:
     * "choose 1 card in your opponent's Break Zone. Remove it from the game. If it is a Summon, Alba
     * gains Haste until the end of the turn. If it is a Character, Alba gains +3000 power until the
     * end of the turn."
     *
     * <p>Every branch must read or the whole secondary declines, so a text whose second sentence
     * nothing understands cannot have its first one paid out alone.
     *
     * <p>{@code chosenCards} is the snapshot the remove-from-game branch takes before it removes,
     * and the gate has to come from there: the primary has emptied the Break Zone rows by the time a
     * secondary runs, so reading {@code lastChosenTargets()} live answers for whichever card slid
     * into the index. An empty snapshot means nothing was chosen, and no branch pays out.
     *
     * <p>The branches are independent rather than exclusive — each is tested against the same card,
     * and a card satisfying two would collect both. Alba's cannot: a Break Zone card is a Summon or
     * a Character, never both.
     */
    static Consumer<GameContext> secondaryChosenCardGatedSourceGrant(
            String secondaryText, CardData source, List<CardData> chosenCards) {
        if (source == null) return null;
        List<String>              condLabels = new ArrayList<>();
        List<Predicate<CardData>> gates      = new ArrayList<>();
        List<Consumer<GameContext>> grants   = new ArrayList<>();
        for (String sentence : secondaryText.trim().split("(?<=\\.)\\s+(?=[A-Z])")) {
            Matcher m = SECONDARY_CHOSEN_CARD_GATED_SOURCE_GRANT.matcher(sentence.trim());
            if (!m.matches()) return null;
            if (!m.group("subject").trim().equalsIgnoreCase(source.name())) return null;
            Predicate<CardData> gate = parseRevealCondition(m.group("cond").trim());
            if (gate == null) return null;
            Consumer<GameContext> grant = parse(m.group("grant").trim(), source);
            if (grant == null) return null;
            condLabels.add(m.group("cond").trim());
            gates.add(gate);
            grants.add(grant);
        }
        if (grants.isEmpty()) return null;
        return ctx -> {
            if (chosenCards.isEmpty()) {
                ctx.logEntry("Effect: nothing was chosen — " + source.name() + " gains nothing");
                return;
            }
            for (int i = 0; i < gates.size(); i++) {
                boolean met = chosenCards.stream().anyMatch(gates.get(i));
                ctx.logEntry("Effect: the chosen card is " + (met ? "" : "not ") + condLabels.get(i));
                if (met) grants.get(i).accept(ctx);
            }
        };
    }

    /**
     * "If N [or more] &lt;nouns&gt; are removed from the game by this effect, &lt;effect&gt;." as the
     * secondary of a choose whose primary removes what it picked — Irvine 21-081L, "choose up to 2
     * cards in your opponent's Break Zone. Remove them from the game. If 2 Characters are removed
     * from the game by this effect, until the end of the turn, Irvine gains +2000 power, Haste and
     * First Strike."
     *
     * <p>{@code removedByEffect} is the two-slot tally the removal branch fills in before this
     * runs: cards at 0, Characters at 1. It has to come from there rather than from
     * {@code lastChosenTargets()}, which by the time a secondary runs names Break Zone rows the
     * removal has already emptied — and rather than from the selection, which is what was
     * <em>picked</em> and not what went.
     *
     * <p>Declines without a source: the tally is a before-and-after of what the engine credited to
     * one card, so with nothing to credit against there is no count to gate on, and a gate that
     * cannot read its own condition must not run the payoff anyway.
     */
    static Consumer<GameContext> secondaryIfNRemovedFromGame(
            String secondaryText, CardData source, int[] removedByEffect) {
        if (source == null) return null;
        Matcher m = IF_N_REMOVED_BY_THIS_EFFECT.matcher(secondaryText.trim());
        if (!m.matches()) return null;
        boolean characters = m.group("noun").toLowerCase(Locale.ROOT).startsWith("character");
        int     required   = Integer.parseInt(m.group("count"));
        boolean orMore     = m.group("ormore") != null;
        Consumer<GameContext> payoff = parse(m.group("effect").trim(), source);
        if (payoff == null) return null;
        return ctx -> {
            int took = removedByEffect[characters ? 1 : 0];
            String noun = characters ? " Character(s)" : " card(s)";
            if (orMore ? took < required : took != required) {
                ctx.logEntry("Effect: " + took + noun + " removed, " + required
                        + (orMore ? " or more" : "") + " needed — skipped");
                return;
            }
            ctx.logEntry("Effect: " + took + noun + " removed from the game by this effect");
            payoff.accept(ctx);
        };
    }

    /** The name {@link #secondaryIfNRemovedFromGame} reports, or {@code null} if it declines. */
    static String secondaryIfNRemovedFromGameName(String secondaryText, CardData source) {
        Matcher m = IF_N_REMOVED_BY_THIS_EFFECT.matcher(secondaryText.trim());
        if (!m.matches() || secondaryIfNRemovedFromGame(secondaryText, source, new int[2]) == null)
            return null;
        String payoffText = m.group("effect").trim();
        String payoffName = fullDescription(payoffText, source);
        if (payoffName == null) payoffName = matchedPatternName(payoffText, source);
        return "IfRemoved(" + m.group("count") + (m.group("ormore") != null ? "+" : "")
                + (m.group("noun").toLowerCase(Locale.ROOT).startsWith("character") ? " Characters" : " cards")
                + ": " + (payoffName != null ? payoffName : "?") + ")";
    }

    /** The name {@link #secondaryChosenCardGatedGrantAlso} reports, or {@code null} if it declines. */
    static String secondaryChosenCardGatedGrantAlsoName(String secondaryText, CardData source) {
        Matcher m = SECONDARY_CHOSEN_CARD_GATED_GRANT_ALSO.matcher(secondaryText.trim());
        if (!m.matches() || secondaryChosenCardGatedGrantAlso(secondaryText) == null) return null;
        String payloadName = matchedFollowupName("it gains " + m.group("payload").trim(), source);
        // The quoted trigger the reader grants when parseTargetAction declines — named here too
        // when the turn scope leads the sentence (9-075R Yang), which the name lookup cannot see.
        if (payloadName == null && QUOTED_GRANT_PAYLOAD.matcher(m.group("payload").trim()).matches())
            payloadName = "GainsQuotedAutoAbilityUntilEot";
        return "IfChosenCard(" + m.group("cond").trim() + ": "
                + (payloadName != null ? payloadName : "?") + ")";
    }

    /**
     * True when {@code quoted} is a triggered ability the engine would enforce once granted: its
     * trigger is one {@code parseAutoAbilities} classifies, and the effect behind it parses. The
     * trigger alone is not enough — "When this Forward attacks, &lt;anything&gt;" classifies, and
     * granting it would hand out an ability that does nothing when it fires.
     */
    static boolean grantableTrigger(String quoted) {
        List<AutoAbility> autos = CardData.parseAutoAbilities(quoted);
        if (autos.isEmpty()) return false;
        for (AutoAbility a : autos) if (parse(a.effectText(), null) == null) return false;
        return true;
    }

    /** The name {@link #secondaryChosenCardGatedSourceGrant} reports, or {@code null} if it declines. */
    static String secondaryChosenCardGatedSourceGrantName(String secondaryText, CardData source) {
        if (secondaryChosenCardGatedSourceGrant(secondaryText, source, List.of()) == null) return null;
        List<String> parts = new ArrayList<>();
        for (String sentence : secondaryText.trim().split("(?<=\\.)\\s+(?=[A-Z])")) {
            Matcher m = SECONDARY_CHOSEN_CARD_GATED_SOURCE_GRANT.matcher(sentence.trim());
            m.matches();
            String grantName = fullDescription(m.group("grant").trim(), source);
            if (grantName == null) grantName = matchedPatternName(m.group("grant").trim(), source);
            parts.add("IfChosenCardSelf(" + m.group("cond").trim() + ": "
                    + (grantName != null ? grantName : "?") + ")");
        }
        return String.join("+", parts);
    }

    /** The name {@link #secondaryConditionGatedActionAlso} reports, or {@code null} if it declines. */
    static String secondaryConditionGatedActionAlsoName(String secondaryText, CardData source) {
        Matcher m = SECONDARY_CONDITION_GATED_ACTION_ALSO.matcher(secondaryText.trim());
        if (!m.matches() || secondaryConditionGatedActionAlso(secondaryText) == null) return null;
        String actionName = matchedFollowupName(m.group("action").trim() + " it", source);
        Matcher cast = ALSO_GATE_CAST_NAMED_THIS_TURN.matcher(m.group("cond").trim());
        String gateLabel = cast.matches()
                ? "IfCast(" + cast.group("name").trim() + ")"
                : "IfControl(" + CardData.parseControlCondition(alsoGateControlText(m.group("cond").trim())) + ")";
        return gateLabel + "[" + (actionName != null ? actionName : "?") + "]";
    }

    /**
     * The two condition wordings this family prints, as a test against the board: "you control
     * &lt;X&gt;" (Laguna, Orphan) and "you have cast Card Name &lt;X&gt; this turn" (Snow).
     *
     * <p>The control form is handed to {@code CardData.parseControlCondition}, which is the whole
     * of the condition vocabulary the rest of the engine reads, so anything it understands works
     * here without being listed twice.
     */
    private static Predicate<GameContext> alsoGateCondition(String cond) {
        Matcher cast = ALSO_GATE_CAST_NAMED_THIS_TURN.matcher(cond);
        if (cast.matches()) {
            final String name = cast.group("name").trim();
            return ctx -> ctx.countCardsNamedCastThisTurn(name) > 0;
        }
        String controlText = alsoGateControlText(cond);
        if (controlText == null) return null;
        ControlCondition cc = CardData.parseControlCondition(controlText);
        if (cc == null) return null;
        return ctx -> ctx.controlConditionMet(cc);
    }

    /** The noun phrase after "you control", which is what {@code parseControlCondition} reads. */
    private static String alsoGateControlText(String cond) {
        Matcher control = ALSO_GATE_YOU_CONTROL.matcher(cond);
        return control.matches() ? control.group("cond").trim() : null;
    }

    /**
     * Reads a power boost's second sentence "If its power has become N or less/more, return [name]
     * to your/its owner's hand." (5-077H Carbuncle) as a gate on the Forwards the boost just
     * chose, or returns null when the sentence is anything else.
     *
     * <p>Anchored end to end: a sentence carrying more than the return is left to the general
     * chain rather than read with its tail dropped. Both boost orders ("gains +N power until …"
     * and "Until …, it gains +N power") call this, so neither can run the return ungated.
     */
    static BiConsumer<GameContext, List<ForwardTarget>> conditionalPowerReturn(String secondaryText) {
        if (secondaryText == null) return null;
        Matcher m = CONDITIONAL_POWER_RETURN.matcher(secondaryText.trim());
        if (!m.matches()) return null;
        String  card      = m.group("name").trim();
        int     threshold = Integer.parseInt(m.group("threshold"));
        boolean orLess    = "less".equalsIgnoreCase(m.group("cmp"));
        boolean toOwner   = m.group("toowner") != null;
        return (ctx, ts) -> {
            boolean met = ts.stream().anyMatch(t -> {
                int p = ctx.effectiveTargetPower(t);
                return orLess ? p <= threshold : p >= threshold;
            });
            if (!met) {
                ctx.logEntry("Condition not met: " + card + " stays (power " + (orLess ? "> " : "< ") + threshold + ")");
                return;
            }
            ctx.logEntry("Condition met (power " + (orLess ? "≤ " : "≥ ") + threshold + "): return " + card
                    + " to " + (toOwner ? "owner's" : "your") + " hand");
            if (toOwner) ctx.returnNamedCardToOwnersHand(card);
            else         ctx.returnNamedCardToYourHand(card);
        };
    }

    /**
     * Builds Porom 15-119L's second sentence: "If N or more [X] Counters are placed on [Self], its
     * power also becomes P until the end of the turn."
     *
     * <p>Lives here rather than in the general chain because "its" is the Forward the first
     * sentence chose — read back through {@code lastChosenTargets()} — while the counters counted
     * are the ability source's own. Returns null when the counters are named on any card but the
     * source, so such a text falls through to the general chain instead of being read as if it
     * said "Self".
     *
     * <p>The gate is evaluated at resolution, not at parse: the counters accumulate over turns.
     */
    static Consumer<GameContext> secondaryCounterGatedPowerBecomes(String secondaryText, CardData source) {
        if (source == null) return null;
        Matcher m = SECONDARY_IF_SOURCE_COUNTERS_POWER_BECOMES.matcher(secondaryText.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        final int    required    = Integer.parseInt(m.group("count"));
        final String counterName = m.group("countername").trim();
        final int    power       = Integer.parseInt(m.group("power"));
        return ctx -> {
            int held = ctx.getCounters(source, counterName);
            if (held < required) {
                ctx.logEntry(source.name() + " has " + held + " " + counterName + " Counter(s), needs "
                        + required + " — power unchanged");
                return;
            }
            ctx.logEntry(source.name() + " has " + held + " " + counterName
                    + " Counter(s) — the chosen Forward's power becomes " + power + " until end of turn");
            List<ForwardTarget> chosen = ctx.lastChosenTargets();
            // Descending order, as everywhere else that sets a power: dropping to the new value can
            // break a Forward, which shifts the indices of every target above it in the same zone.
            eachAtOnce(ctx, chosen, t -> ctx.setTargetBasePower(t, power));
        };
    }

    /**
     * True when {@code followupText} is Tulien 21-072H's grant of both compulsions — the outer
     * two-quotation shape, and each quotation a clause this engine can enforce on whoever receives
     * it.
     *
     * <p>Shared by the choose chain and the followup-naming chain so the two cannot disagree: the
     * outer pattern alone matches any pair of quotations, and reporting a name for a pair the
     * parser then declines would hide the gap rather than show it.
     *
     * <p>Restrictions are stripped first. Tulien prints "You can only use this ability once per
     * turn." right after the closing quotation, with no sentence break outside the quotes for the
     * choose chain's split to find — so the restriction arrives as part of the primary followup,
     * where an anchored pattern would trip over it.
     */
    static boolean isMustAttackAndMustBlockGrant(String followupText) {
        String core = stripRestrictionSentences(followupText);
        if (core.isEmpty()) core = followupText;
        Matcher m = FOLLOWUP_GAINS_TWO_QUOTED_EOT.matcher(core.trim());
        if (!m.matches()) return false;
        Matcher mustAtk = GRANTED_MUST_ATTACK_ONCE_PER_TURN.matcher(m.group("first").trim());
        Matcher mustBlk = GRANTED_MUST_BLOCK_IF_POSSIBLE.matcher(m.group("second").trim());
        if (!mustAtk.matches() || !mustBlk.matches()) return false;
        return grantedClauseNamesItsCarrier(mustAtk.group("subj"))
                && grantedClauseNamesItsCarrier(
                        mustBlk.group("subj") != null ? mustBlk.group("subj") : mustBlk.group("subj2"));
    }

    /**
     * Where {@code card} currently sits on {@code isP1}'s Forward row, or -1 when it is no longer
     * there.
     *
     * <p>By identity, never by {@code equals}: {@link CardData} is a record, so two copies of one
     * card compare equal and a sweep would keep finding the first of them.
     */
    private static int forwardIndexByIdentity(GameContext ctx, boolean isP1, CardData card) {
        int n = isP1 ? ctx.p1ForwardCount() : ctx.p2ForwardCount();
        for (int i = 0; i < n; i++)
            if ((isP1 ? ctx.p1Forward(i) : ctx.p2Forward(i)) == card) return i;
        return -1;
    }

    /**
     * True when a granted clause's subject is the card receiving it ("This Forward", "It", …)
     * rather than some other card named outright. A quoted grant that names a third party is a
     * different effect, and applying it to the grantee would act on the wrong card.
     */
    private static boolean grantedClauseNamesItsCarrier(String subject) {
        return subject != null && GRANTED_CLAUSE_SELF_SUBJECT.matcher(subject.trim()).matches();
    }

    /**
     * Plays the Break Zone card at {@code t} onto the field when its cost is exactly {@code cost}
     * — the payoff of "If its cost is X, play it onto the field." A card that misses says so in
     * the log rather than vanishing quietly, since the player has already spent the X.
     */
    private static void playFromBzIfCostIs(GameContext ctx, ForwardTarget t, int cost) {
        CardData card = t.isP1() ? ctx.p1BreakZoneCard(t.idx()) : ctx.p2BreakZoneCard(t.idx());
        if (card == null) return;
        if (card.cost() == cost) ctx.playTargetOntoField(t);
        else ctx.logEntry(card.name() + " costs " + card.cost() + ", not " + cost + " — not played");
    }

    /**
     * {@code text} with "with different names" lifted off its choose header — 15-140S Rufus's
     * "choose any number of Job Member of the Turks with different names in your Break Zone" —
     * or {@code null} when no choose header in it carries the rider.
     *
     * <p>The rider says which cards may be taken <em>together</em> ({@link PickGate#DISTINCT_NAMES}),
     * not which are eligible, so it is not one of the header's filters; left in, it is read as the
     * tail of the Job name (see {@link ActionResolverPatterns#CHOOSE_WITH_DIFFERENT_NAMES}). One in
     * the followup belongs to the followup and is left where it is.
     *
     * <p>Shared by the choose chain and {@link ActionResolver#targetSpec}, which must read the same
     * header the same way.
     */
    static String liftChooseDifferentNames(String text) {
        Matcher dn = CHOOSE_WITH_DIFFERENT_NAMES.matcher(text);
        if (!dn.find()) return null;
        String  lifted = text.substring(0, dn.start()) + text.substring(dn.end());
        Matcher m      = CHOOSE_CHARACTER_PATTERN.matcher(lifted);
        return m.find() && m.start() < dn.start() && dn.start() <= m.start("followup") ? lifted : null;
    }


    // =========================================================================================
    // tryParseChooseCharacterInner: the followup chain
    // =========================================================================================
    /**
     * What a {@link ActionResolverPatterns#CHOOSE_CHARACTER_PATTERN} match asks for: how many cards,
     * of what kind, from whose side or which Break Zone. {@code null} when the header names something
     * a {@link TargetSpec} cannot state, so the choice is declined rather than widened.
     *
     * <p>The one reader of the header. The choose chain selects with it as the effect resolves, and
     * {@link ActionResolver#targetSpec} with it as the ability goes on the Stack; the two have to ask
     * for the same cards.
     *
     * @param xValue what the ability's 《X》 was paid with, for a count or a cost of X
     */
    static TargetSpec readChoiceHeader(Matcher m, CardData source, int xValue) {
        boolean any          = m.group("anycount") != null;
        // "any number of" is an "up to" with no ceiling: every count is an answer, none included.
        // Read as a fixed count it is one the selection layer satisfies by taking every eligible
        // card without asking — 11-126R Rosa's return would empty her controller's field.
        boolean upTo         = any || m.group("upto") != null;
        // "choose X dull Forwards" (25-057R Cutter) — X is what the ability's 《X》 cost was paid
        // for, threaded in as xValue by whoever resolved the payment. A count of X with no value
        // behind it is not a choice anyone can make, so the text stays unparsed rather than
        // silently choosing nothing.
        String  countStr     = m.group("count");
        if ("X".equalsIgnoreCase(countStr) && xValue <= 0) return null;
        int     maxCount     = any ? Integer.MAX_VALUE
                : "X".equalsIgnoreCase(countStr) ? xValue : Integer.parseInt(countStr);
        String  rawElement   = m.group("element");
        String  element      = rawElement != null && rawElement.contains(" or ")
                ? rawElement.replaceAll("(?i)\\s+or\\s+", "|") : rawElement;
        // Resolve condition: "blocking [Name]"/"blocking a Job [Job]" overrides the standard condition.
        // Post-target qualifiers ("that entered the field this turn") are normalized to the same string.
        String  rawCondition  = m.group("condition");
        String  postCondition = m.group("postcondition");
        String  blockingName  = m.group("blockingname");
        String  blockingJob   = m.group("blockingjob");
        String  traitGroup    = m.group("trait");
        // "put in your Break Zone from the field during this turn" states the zone and a condition
        // in one phrase, so it fills both slots — the zone below, and the condition here.
        String  bzFieldZone   = m.group("bzfieldzone");
        // "that is also a Forward" rides the condition slot, like the Break-Zone-from-field
        // filter below: both are pools the card kind alone cannot name.
        if (m.group("alsoforward") != null && rawCondition == null)
            rawCondition = CardFilters.MONSTER_ALSO_FORWARD;
        // "forming a party" rides it too. Declined rather than dropped when anything else already
        // holds the slot: an unread party filter would widen the choice to every Forward.
        if (m.group("formingparty") != null) {
            if (rawCondition != null || postCondition != null || traitGroup != null
                    || blockingName != null || blockingJob != null || bzFieldZone != null) return null;
            rawCondition = CardFilters.FORMING_PARTY_CONDITION;
        }
        // "with 《LB》" (26-087R Odin) rides it for the same reason — a Limit Break card is a
        // printing, not a card kind or a state. Any other keyword in that slot is declined rather
        // than ignored: an unread filter would widen the choice to every Forward on the table,
        // which is the failure the without-《…》 arm beside it was written to avoid.
        String rawWithKw = m.group("withkw");
        if (rawWithKw != null) {
            if (!"LB".equalsIgnoreCase(rawWithKw.trim()) || rawCondition != null) return null;
            rawCondition = CardFilters.LIMIT_BREAK_CONDITION;
        }
        String  condition     = bzFieldZone   != null ? CardFilters.PUT_TO_BZ_FROM_FIELD_THIS_TURN
                              : blockingName  != null ? "blocking:"     + blockingName.trim()
                              : blockingJob   != null ? "blocking-job:" + blockingJob.trim()
                              : postCondition != null ? "entered the field this turn"
                              : traitGroup    != null ? "trait:"        + traitGroup.trim().replace(" ", "_").toUpperCase(Locale.ROOT)
                              : rawCondition;
        String  targets      = m.group("targets");
        String  tgtLower = targets.toLowerCase();
        String  jobFilter;
        String  cardNameFilter;
        boolean inclForwards;
        boolean inclBackups;
        boolean inclMonsters;
        boolean namesAnyCard = false;

        if (tgtLower.startsWith("[job ")) {
            Matcher jm = JOB_BRACKET_PATTERN.matcher(targets);
            jobFilter      = jm.find() ? jm.group(1).trim() : null;
            cardNameFilter = null;
            inclForwards   = true;
            inclBackups    = false;
            inclMonsters   = false;
        } else if (tgtLower.startsWith("[card name ")) {
            Matcher nm = CARD_NAME_BRACKET_PATTERN.matcher(targets);
            cardNameFilter = nm.find() ? nm.group(1).trim() : null;
            jobFilter      = null;
            inclForwards   = true;
            inclBackups    = true;
            inclMonsters   = true;
        } else if (tgtLower.startsWith("card name ") && tgtLower.contains(" or job ")) {
            // "Card Name X Forward or Job Y Forward" — mixed card-name + job filter, both typed
            int orJobIdx = tgtLower.indexOf(" or job ");
            String cardNamePart = targets.substring("Card Name ".length(), orJobIdx).trim();
            cardNameFilter = cardNamePart.replaceAll("(?i)\\s+(?:Forwards?|Backups?|Monsters?|Characters?)$", "").trim();
            String jobPart = targets.substring(orJobIdx + " or job ".length()).trim();
            jobFilter    = jobPart.replaceAll("(?i)\\s+(?:Forwards?|Backups?|Monsters?|Characters?)$", "").trim();
            // With no type noun ("Card Name Rufus or Job Member of the Turks", 8-108R Rude) every row is eligible.
            Matcher typeM = UNION_TYPE_NOUN.matcher(targets);
            boolean anyRow = !typeM.find() || tgtLower.contains("character");
            inclForwards = anyRow || tgtLower.contains("forward");
            inclBackups  = anyRow || tgtLower.contains("backup");
            inclMonsters = anyRow || tgtLower.contains("monster");
        } else if (tgtLower.startsWith("card name ")) {
            // Support "Card Name X" and "Card Name X or Card Name Y [or …]"
            String rest = targets.substring("Card Name ".length());
            String[] nameParts = rest.split("(?i)\\s+or\\s+Card\\s+Name\\s+");
            // "Card Name Cloud Forward" (23-066R Jessie): the noun names the row, not the card.
            Matcher typeM  = TYPE_NOUN_AT_END.matcher(targets);
            String  rowType = typeM.find() ? typeM.group(1).toLowerCase(Locale.ROOT) : null;
            for (int i = 0; i < nameParts.length; i++)
                nameParts[i] = nameParts[i].trim().replaceAll(TYPE_NOUN_SUFFIX, "").trim();
            cardNameFilter = String.join("|", nameParts);
            jobFilter      = null;
            inclForwards   = rowType == null || rowType.startsWith("forward") || rowType.startsWith("character");
            inclBackups    = rowType == null || rowType.startsWith("backup")  || rowType.startsWith("character");
            inclMonsters   = rowType == null || rowType.startsWith("monster") || rowType.startsWith("character");
            namesAnyCard   = rowType == null;
        } else if (tgtLower.startsWith("job ") && tgtLower.contains("or card name ")) {
            int orCnIdx    = tgtLower.indexOf("or card name ");
            String rawJob  = targets.substring("Job ".length(), orCnIdx)
                                    .trim().replaceAll("(?i)\\s*and\\s*/\\s*$", "").trim();
            // Either branch of the union may carry the type noun — "Job Warrior Forward or Card
            // Name Warrior Forward" (21-009C) puts it on both, "Job Chocobo and/or Card Name
            // Chocobo Characters" (Bartz 29-052H) on the last only. It names the rows to search,
            // not part of the job or the name: left on, the filters looked for a job called
            // "Warrior Forward" and a card called "Chocobo Characters", and matched nothing.
            List<String> jobParts = new ArrayList<>();
            for (String p : rawJob.split("(?i)\\s+or\\s+Job\\s+"))
                jobParts.add(p.trim().replaceAll(TYPE_NOUN_SUFFIX, "").trim());
            jobFilter      = String.join("|", jobParts);
            String rawName = targets.substring(orCnIdx + "or card name ".length()).trim();
            cardNameFilter = rawName.replaceAll(TYPE_NOUN_SUFFIX, "").trim();
            // Whichever branch stated it decides the rows; with none stated every row is eligible,
            // which is what this branch did unconditionally before.
            Matcher typeM  = UNION_TYPE_NOUN.matcher(targets);
            String  rowType = typeM.find() ? typeM.group(1).toLowerCase(Locale.ROOT) : null;
            inclForwards   = rowType == null || rowType.startsWith("forward") || rowType.startsWith("character");
            inclBackups    = rowType == null || rowType.startsWith("backup")  || rowType.startsWith("character");
            inclMonsters   = rowType == null || rowType.startsWith("monster") || rowType.startsWith("character");
        } else if (tgtLower.startsWith("job ")) {
            List<String> jobs = new ArrayList<>();
            Matcher wm = JOB_WRITTEN_SEGMENT.matcher(targets);
            while (wm.find()) jobs.add(wm.group(1).trim());
            boolean bareJob = jobs.isEmpty();
            if (bareJob)
                for (String p : targets.substring("Job ".length()).trim().split("(?i)\\s+or\\s+Job\\s+"))
                    jobs.add(p.trim());
            // A job phrase can name the card type it filters, and JOB_WRITTEN_SEGMENT reads only the
            // Forward spelling of that — so for "Job Class Zero Cadet Backups" (Queen 25-037H) the
            // phrase falls through to the bare split with the type word still stuck on the end of
            // the Job name, matching nothing. The word comes off the name here and decides the rows
            // instead: a Backup phrase searches the Backup row rather than the Forward row it
            // silently searched before. A bare "Job X" still means every row, as it did.
            Matcher typeM = JOB_PHRASE_TRAILING_TYPE.matcher(targets);
            String typedRow = bareJob && typeM.find() ? typeM.group(1).toLowerCase() : null;
            if (typedRow != null)
                jobs.replaceAll(j -> JOB_PHRASE_TRAILING_TYPE.matcher(j).replaceAll("").trim());
            jobFilter      = String.join("|", jobs);
            cardNameFilter = null;
            boolean anyRow = bareJob && typedRow == null;
            inclForwards   = anyRow || typedRow == null
                    || typedRow.startsWith("forward") || typedRow.startsWith("character");
            inclBackups    = anyRow
                    || (typedRow != null && (typedRow.startsWith("backup") || typedRow.startsWith("character")));
            inclMonsters   = anyRow
                    || (typedRow != null && (typedRow.startsWith("monster") || typedRow.startsWith("character")));
        } else {
            jobFilter      = null;
            cardNameFilter = null;
            boolean isGenericCard = tgtLower.equals("card") || tgtLower.equals("cards");
            inclForwards   = isGenericCard || tgtLower.contains("forward") || tgtLower.contains("character");
            inclBackups    = isGenericCard || tgtLower.contains("backup")  || tgtLower.contains("character");
            inclMonsters   = isGenericCard || tgtLower.contains("monster") || tgtLower.contains("character");
        }
        boolean inclSummons  = tgtLower.contains("summon")
                           || tgtLower.equals("card") || tgtLower.equals("cards")
                           // A name alone says nothing of the type, and off the field it may be a
                           // Summon's: 3-118H Lightning's "1 Card Name Odin in your Break Zone".
                           || namesAnyCard && m.group("zone") != null;
        String  categoryFilter = m.group("category");
        String  elementsOnly     = excludedElementsOnly(m, source);
        String  excludeName      = elementsOnly != null ? null
                : restorePeriodInName(chosenExcludeName(m) != null ? chosenExcludeName(m).trim() : null, source);
        // "Character other than Forward" (11-122H Mira) leaves out a card type, not a card.
        if (excludeName != null && excludeName.matches("(?i)(?:an?\\s+)?(?:Forward|Backup|Monster)s?")) {
            String type = excludeName.toLowerCase(Locale.ROOT);
            inclForwards &= !type.contains("forward");
            inclBackups  &= !type.contains("backup");
            inclMonsters &= !type.contains("monster");
            excludeName   = null;
        }
        String  rawExcludeKw     = m.group("excludekw");
        boolean withoutMulticard = "Multicard".equalsIgnoreCase(rawExcludeKw != null ? rawExcludeKw.trim() : null);
        // Three spellings of the same constraint: "of any Element except X and Y" stands alone,
        // "other than Card Name Z, X or Y" hangs off the name exclusion, and "other than X or Y"
        // fills the name slot by itself. Any of them fills the one exclusion string the selection
        // layer reads.
        String  rawExcludeElem = m.group("excludeelem") != null ? m.group("excludeelem")
                : m.group("excludeelemlist") != null ? m.group("excludeelemlist") : elementsOnly;
        String  fExcludeElem = rawExcludeElem != null ? rawExcludeElem.trim() : null;
        String  costStr      = m.group("cost");
        String  costListStr  = m.group("costlist");
        String  rawCostCmp   = m.group("costcmp");
        // "of the highest cost" (3-005C Imaginary Brawler) carries no number of its own: the
        // ceiling is read off the board by selectTargets, which is the only route this sentinel
        // travels — every direct selectCharacters call in the family hardcodes its cost filter.
        boolean costSuper    = m.group("costsuper") != null;
        // "of cost X or less" (18-097R Rinoa) — X is whatever the ability's 《X》 was paid with,
        // threaded in by whoever resolved that payment. Unlike a count of X, a cost of 0 is a real
        // filter (there are cost 0 cards), so this does not decline the way the count does.
        int     costVal      = costSuper || costStr == null ? -1
                : "X".equalsIgnoreCase(costStr) ? xValue : Integer.parseInt(costStr);
        // Convert digit-valued costcmp into the "or_…" sentinel understood by meetsCostConstraint.
        // Supports single ("cost N or M") and list ("cost A, B, … or Z") forms.
        // Assigned exactly once on every path, here and above: both are captured by the lambdas
        // below and so have to stay effectively final.
        String  costCmp;
        if (costSuper) {
            costCmp = COST_SUPERLATIVE_HIGHEST;
        } else if (rawCostCmp != null && rawCostCmp.matches("\\d+")) {
            String tail = costListStr != null
                    ? costListStr.replaceAll("\\s+", "") + "," + rawCostCmp
                    : rawCostCmp;
            costCmp = "or_" + tail;
        } else {
            costCmp = rawCostCmp;
        }
        String  powerStr     = m.group("power");
        String  powerCmp     = m.group("powercmp");
        int     powerVal     = powerStr != null ? Integer.parseInt(powerStr) : -1;
        // Either slot may hold it — see the control2 comment on CHOOSE_CHARACTER_PATTERN.
        String  control      = m.group("control") != null ? m.group("control") : m.group("control2");
        boolean opponentOnly = control != null && !control.equalsIgnoreCase("you control");
        boolean selfOnly     = "you control".equalsIgnoreCase(control);
        String  zone         = m.group("zone") != null ? m.group("zone") : bzFieldZone;
        // "among all Break Zones" (B-026 Exdeath) is the third spelling of the same scope, and
        // the only one that says it with a plural noun rather than by naming both players. "The
        // Break Zone", nobody's in particular (3-101R Enuo), is either player's as well.
        boolean bothZones    = zone != null && (zone.toLowerCase(Locale.ROOT).contains("either player")
                                             || m.group("zone") != null && zone.matches("(?i)(?:in|from)\\s+the\\s+Break\\s+Zone")
                                             || zone.toLowerCase(Locale.ROOT).contains("any player")
                                             || zone.toLowerCase(Locale.ROOT).contains("all break zones"));
        boolean opponentZone = zone != null && !bothZones && zone.toLowerCase(Locale.ROOT).contains("opponent");
        return new TargetSpec(maxCount, upTo, opponentOnly, selfOnly, condition, element,
                costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard,
                zone, opponentZone, bothZones);
    }

    static Consumer<GameContext> tryParseChooseCharacterInner(String text, CardData source, int xValue) {
        text = CHOOSE_ELEM_TYPE_ANDOR_ELEM_TYPE.matcher(text).replaceAll("$1$2 or $4 $3");
        text = ELEM_TYPE_OR_ELEM_TYPE.matcher(text).replaceAll("$1 or $3 $2");
        text = escapePeriodInName(text, source);
        String  liftedRider = liftChooseDifferentNames(text);
        if (liftedRider != null) text = liftedRider;
        // Honoured by exactly one followup arm — see the guard after the sentence split.
        final PickGate pickGate = liftedRider != null ? PickGate.DISTINCT_NAMES : PickGate.ANY;
        Matcher m = CHOOSE_CHARACTER_PATTERN.matcher(text);
        if (!m.find()) return null;
        // A choose inside a quotation belongs to a granted ability or an option of a menu, never
        // to this ability: 22-122L Tidus's first option "Choose 1 Forward. Put it at the bottom …"
        // claimed his whole text, gate, payment and menu, as that choose and its followup.
        if (text.substring(0, m.start()).chars().filter(ch -> ch == '"').count() % 2 != 0) return null;

        // The header is read once, for this chain and for what goes on the Stack (targetSpec).
        TargetSpec header = readChoiceHeader(m, source, xValue);
        if (header == null) return null;
        boolean any              = m.group("anycount") != null;
        String  targets          = m.group("targets");
        int     maxCount         = header.maxCount();
        boolean upTo             = header.upTo();
        String  element          = header.element();
        String  condition        = header.condition();
        String  jobFilter        = header.jobFilter();
        String  cardNameFilter   = header.cardNameFilter();
        String  categoryFilter   = header.categoryFilter();
        String  excludeName      = header.excludeName();
        String  fExcludeElem     = header.excludeElement();
        boolean withoutMulticard = header.withoutMulticard();
        boolean inclForwards     = header.inclForwards();
        boolean inclBackups      = header.inclBackups();
        boolean inclMonsters     = header.inclMonsters();
        boolean inclSummons      = header.inclSummons();
        int     costVal          = header.costVal();
        String  costCmp          = header.costCmp();
        int     powerVal         = header.powerVal();
        String  powerCmp         = header.powerCmp();
        boolean opponentOnly     = header.opponentOnly();
        boolean selfOnly         = header.selfOnly();
        String  zone             = header.zone();
        boolean bothZones        = header.bothZones();
        boolean opponentZone     = header.opponentZone();

        // Use restrictions ("You can only use this ability once per turn.") are carried on the
        // ability, not read here. A trailing run of them is dropped before any branch sees the
        // followup: the readers that take the whole followup are anchored, and one made 22-075H
        // Edea's "… instead." miss and fall through to the split, which ran only the base −4000.
        // Only a trailing run — the strip also takes mid-text boilerplate (the divided-damage
        // increment note), and cut from the middle it merges the sentences either side of it.
        String  printed      = restorePeriodInName(m.group("followup").trim(), source);
        String  sansUse      = stripRestrictionSentences(printed);
        boolean trailingUse  = !sansUse.isEmpty() && printed.startsWith(sansUse)
                && printed.substring(sansUse.length()).matches("(?s).*[A-Za-z].*");
        // "During this turn, if <cond>, …" asks the condition now, so the lead-in says nothing the
        // gate readers need; left on, they missed the "If" and 15-122L Mog (VI)'s return ran with
        // its "drawn 4 or more cards" dropped.
        String  followup     = splitTwoQuotedGrants(splitPowerAndQuotedGrant(countLast(LEADING_DURING_THIS_TURN_IF.matcher(!trailingUse ? printed
                             : sansUse.matches("(?s).*[.!]") ? sansUse : sansUse + ".").replaceFirst(""))));
        boolean unreduced    = CANNOT_BE_REDUCED_PATTERN.matcher(followup).find();

        // If the followup contains ". " (sentence boundary), split into a primary effect
        // (applied to selected targets) and a secondary standalone effect that follows.
        // E.g. "Break it. <name> deals you 1 damage." → primary="Break it", secondary parsed separately.
        final String primaryFollowup;
        final String secondaryText;
        final Consumer<GameContext> secondary;
        // What a remove-from-game primary actually took, filled in by that branch before the
        // secondary runs and read by the one secondary that asks: cards at 0, Characters at 1.
        // A single-element holder for the same reason tryParseRemoveFromBreakZoneFromGame uses one
        // — the parsed Consumer is a long-lived singleton the engine reuses, so the count has to be
        // written and read inside one resolution.
        final int[] removedByEffect = new int[2];
        // What a remove-from-game primary picked, read before the removal empties the Break Zone
        // rows and left for the one secondary that asks what the chosen card was. Same single-holder
        // reasoning as removedByEffect above.
        final List<CardData> removedCards = new ArrayList<>();
        // Set when the split below finds a secondary that nothing reads, which the primary branch
        // would then run as a logged gap after the base; stateGatedInsteadUpgrade gets first look.
        final boolean[] secondaryUnread = {false};
        {
            int dotSpaceIdx = sentenceBreakOutsideQuotes(followup);
            // A few followups are one effect spread over two sentences, and splitting them leaves
            // both halves meaningless: Ace 16-002H's reveal exists only to produce the multiplier
            // the next sentence spends, so on its own it does nothing and the damage has nothing
            // to count. Kept whole for the branch that reads the pair.
            if (FOLLOWUP_REVEAL_HAND_DAMAGE_PER_ELEMENT.matcher(followup).find()) dotSpaceIdx = -1;
            // Cactuar 12-042C's is the same shape over three sentences: a reveal that produces only
            // a number, and two arms that spend it. Split, the first arm is lost and the second
            // reads as an unconditional 10000.
            if (FOLLOWUP_OPP_REVEAL_TOP_COST_BRANCH_DAMAGE.matcher(followup).find()) dotSpaceIdx = -1;
            // "Select 1 from the following." and the quoted options after it are one modal choice,
            // and the break between the header and the first option is outside every quotation —
            // so the split would hand the chain a header with no menu and a menu with no header.
            if (FOLLOWUP_SELECT_FROM_FOLLOWING.matcher(followup.trim()).matches()) dotSpaceIdx = -1;
            if (dotSpaceIdx >= 0) {
                primaryFollowup = followup.substring(0, dotSpaceIdx).trim();
                String stripped = stripRestrictionSentences(followup.substring(dotSpaceIdx + 2).trim());
                secondaryText = stripped.isEmpty() ? null : stripped;
                if (secondaryText == null) {
                    secondary = null;
                } else {
                    // Special case: "You may [cost]. When/If you do so, use this ability again."
                    // Captured here so the replay Consumer closes over the full original effect text.
                    Matcher replayM = MAY_COST_REPLAY_ABILITY.matcher(secondaryText);
                    if (replayM.find()) {
                        String payCost     = replayM.group("payCost");
                        String dullName    = replayM.group("dullName");
                        String discardName = replayM.group("discardName");
                        final String capturedText = text;
                        Consumer<GameContext> replay =
                                ctx2 -> { Consumer<GameContext> inner = parse(capturedText, source, 0); if (inner != null) inner.accept(ctx2); };
                        Consumer<GameContext> replayEffect = afterPaying(replayM.group("when") != null, source,
                                "use this special ability again without paying the cost", 0, replay);
                        // What another use would deal, for the CPU's answer (CPUOptional decision 15).
                        final int replayDamage = chooseTargetDamageAmount(capturedText);
                        if (payCost != null) {
                            final String elem = payCost.trim();
                            secondary = ctx -> {
                                if (replayDamage > 0) ctx.adviseOptionalDamage(null, capturedText, replayDamage, 0);
                                ctx.mayPayToReplayAbility(elem, replayEffect);
                            };
                        } else if (dullName != null) {
                            final String name = dullName.trim();
                            secondary = ctx -> {
                                if (replayDamage > 0) ctx.adviseOptionalDamage(null, capturedText, replayDamage, 0);
                                ctx.mayDullActiveCardToReplayAbility(name, replayEffect);
                            };
                        } else {
                            final String name = discardName.trim();
                            secondary = ctx -> {
                                if (replayDamage > 0) ctx.adviseOptionalDamage(null, capturedText, replayDamage, 0);
                                ctx.mayDiscardCardNameToReplayAbility(name, replayEffect);
                            };
                        }
                    } else {
                        // "If <condition>, <action> it also." — read first, because every
                        // secondary below scans with find() and would take its verb out of this
                        // sentence and apply it with the condition dropped.
                        Consumer<GameContext> alsoGated = secondaryConditionGatedActionAlso(secondaryText);
                        // "If it is <filter>, it also gains <payload>." — the same hazard and the
                        // same remedy, with the gate on the chosen card rather than the board.
                        if (alsoGated == null) alsoGated = secondaryChosenCardGatedGrantAlso(secondaryText);
                        // "If it is <filter>, [Self] gains <grant>." — the same gate paying off on
                        // the source. Must follow the branch above, whose "it also gains" texts this
                        // pattern also matches and would then decline on the subject.
                        if (alsoGated == null)
                            alsoGated = secondaryChosenCardGatedSourceGrant(secondaryText, source, removedCards);
                        // "If N <nouns> are removed from the game by this effect, <effect>." —
                        // Irvine 21-081L, read here with the two above and for the same reason. The
                        // arms below scan with find(), and one was taking "+2000 power, Haste and
                        // First Strike" out of the middle of this sentence and handing it over with
                        // the count dropped — so he got it whatever his removal had taken.
                        if (alsoGated == null)
                            alsoGated = secondaryIfNRemovedFromGame(secondaryText, source, removedByEffect);
                        // A count this cannot answer declines the whole ability rather than letting
                        // an arm below claim the payoff: being unable to read a condition is not
                        // permission to ignore it.
                        if (alsoGated == null
                                && IF_N_REMOVED_BY_THIS_EFFECT.matcher(secondaryText.trim()).matches())
                            return null;
                        // Special case: "That Forward's controller discards N card(s) from their hand."
                        // The discarder depends on the chosen target's controller, which is read back
                        // from GameContext.lastChosenTargets() (populated by selectTargets).
                        Matcher ctrlDiscM = FOLLOWUP_TARGET_CONTROLLER_DISCARDS.matcher(secondaryText);
                        if (alsoGated != null) {
                            secondary = alsoGated;
                        } else if (SECONDARY_STATE_GATED_INSTEAD.matcher(secondaryText.trim()).matches()) {
                            // "If <cond>, <alt> instead." replaces the base; it is never a second
                            // effect after it. Left to the arms below, which scan with find(),
                            // 25-075C's "break it instead" broke after the dull and 8-081R's
                            // "remove it from the game instead" removed after the break, each with
                            // the condition dropped. Read with the base by stateGatedInsteadUpgrade
                            // or a dedicated reader; otherwise the base runs and this logs.
                            secondaryUnread[0] = true;
                            secondary = ctx -> ctx.logEntry("[ActionResolver] Secondary followup not yet implemented: " + secondaryText);
                        } else if (SECONDARY_AT_END_OF_TURN_ACTION.matcher(secondaryText.trim()).matches()) {
                            // Delayed, and by identity: at the end of the turn the chosen card's slot
                            // may hold another. Ahead of the break arm below, which found 1-104H's
                            // "break it" and broke the Forward at once, +5000 and all.
                            Matcher eotM = SECONDARY_AT_END_OF_TURN_ACTION.matcher(secondaryText.trim());
                            eotM.matches();
                            String act = eotM.group("action").toLowerCase(Locale.ROOT);
                            secondary = ctx -> {
                                for (ForwardTarget t : ctx.lastChosenTargets()) {
                                    CardData card = ctx.targetCard(t);
                                    if (card == null) continue;
                                    if (act.startsWith("return"))      ctx.returnToOwnersHandAtEndOfTurn(card);
                                    else if (act.startsWith("remove")) ctx.removeFromGameAtEndOfTurn(card);
                                    else ctx.breakAtEndOfTurn(card);
                                }
                            };
                        } else if (secondaryConditionGatedAlsoAction(secondaryText, source, xValue) != null) {
                            // "If <cond>, also <action>." Ahead of the arms below, which scan with
                            // find() and would take "Freeze it" or "draw 1 card" out of the sentence
                            // with the condition dropped.
                            secondary = secondaryConditionGatedAlsoAction(secondaryText, source, xValue);
                        } else if (SECONDARY_PLAY_REMOVED_AT_END_OF_TURN.matcher(secondaryText.trim()).matches()
                                && FOLLOWUP_REMOVE_FROM_GAME.matcher(primaryFollowup).find()) {
                            // The cards the removal took, returned by identity at the end of the turn:
                            // unread, 15-047R Kytes removed the Forward and it never came back. Only
                            // behind a removal, which is what fills removedCards; behind anything
                            // else "it" means nothing here and the sentence stays unread.
                            secondary = ctx -> ctx.playRemovedOntoFieldAtEndOfTurn(List.copyOf(removedCards));
                        } else if (FOLLOWUP_REMOVE_FROM_GAME.matcher(primaryFollowup).find()
                                && searchSameNameAsRemoved(secondaryText, removedCards) != null) {
                            // 27-052H Chaos, Walker of the Wheel. "the same name" is the removed
                            // card's, read from removedCards: the same-name search branch reads the
                            // chosen slot, which the removal has emptied by then.
                            secondary = searchSameNameAsRemoved(secondaryText, removedCards);
                        } else if (ctrlDiscM.matches()) {
                            final int discardCount = Integer.parseInt(ctrlDiscM.group("count"));
                            secondary = ctx -> {
                                List<ForwardTarget> chosen = ctx.lastChosenTargets();
                                for (ForwardTarget t : chosen) {
                                    if (t.isP1() == ctx.isP1()) ctx.selfDiscard(discardCount);
                                    else                        ctx.forceOpponentDiscard(discardCount);
                                }
                            };
                        } else if (secondaryConditionalOpponentHandAction(secondaryText) != null) {
                            // Must precede the break arm below, which scans with find(): it was
                            // taking "break it" out of the middle of this sentence and breaking the
                            // chosen Forward whatever the opponent held. 16-035C YKT-63 and 9-026C
                            // Cid Aulstyne both print the condition, and both were ignoring it.
                            secondary = secondaryConditionalOpponentHandAction(secondaryText);
                        } else if (sentenceBreakOutsideQuotes(secondaryText) >= 0
                                && secondaryOnChosen(text.substring(0, m.start("followup")),
                                        secondaryText, source, xValue) != null) {
                            // More than one sentence, opening on the chosen card: back through the
                            // chain, which splits it again and reads each sentence on its own. The
                            // find() arms below take the first verb they meet and drop the rest —
                            // 22-057R Carbuncle's cannot-be-broken arm swallowed the second grant
                            // and the Backup-CP draw after it.
                            secondary = secondaryOnChosen(text.substring(0, m.start("followup")),
                                    secondaryText, source, xValue);
                        } else if (SECONDARY_DRAW_PER_CHOSEN_DULLED.matcher(secondaryText.trim()).matches()
                                && FOLLOWUP_DULL.matcher(primaryFollowup).find()
                                && text.substring(0, m.start("followup")).toLowerCase(Locale.ROOT).contains(" active ")) {
                            // 12-093C Scholar: "choose up to 2 active Forwards you control. Dull them.
                            // Then, draw 1 card for each Forward you have dulled due to this
                            // ability." Only an active Forward may be chosen, so every one chosen is
                            // one dulled, and the count is the choice. The generic parse read the
                            // front of the sentence as a flat "Draw 1 card".
                            secondary = ctx -> {
                                int n = ctx.lastChosenTargets().size();
                                if (n > 0) ctx.drawCards(n);
                            };
                        } else if (FOLLOWUP_BREAK.matcher(secondaryText).find()) {
                            // "Break it." as a secondary applies to the same targets chosen for the primary.
                            secondary = ctx -> {
                                List<ForwardTarget> chosen = ctx.lastChosenTargets();
                                eachAtOnce(ctx, chosen, ctx::breakTarget);
                            };
                        } else if (FOLLOWUP_CANNOT_BE_BROKEN.matcher(secondaryText).find()
                                || FOLLOWUP_CANNOT_BE_BROKEN_SIMPLE.matcher(secondaryText).find()) {
                            secondary = ctx -> ctx.lastChosenTargets().forEach(ctx::shieldCannotBeBroken);
                        } else if (FOLLOWUP_CANNOT_BE_BROKEN_BY_NON_DMG.matcher(secondaryText).find()) {
                            secondary = ctx -> ctx.lastChosenTargets().forEach(ctx::shieldCannotBeBrokenByNonDmg);
                        } else if (ITS_AUTO_ABILITY_WILL_NOT_TRIGGER.matcher(secondaryText).matches()) {
                            // Not an effect of its own: it says how the primary's "Play it onto the
                            // field" resolves, and the PlayOntoField branch below reads it there.
                            // Left to the generic parse it becomes an unimplemented-followup log
                            // line and the played card's ETF trigger fires anyway — which for
                            // 22-058H Qator Bashtar is the whole of what the sentence forbids.
                            secondary = null;
                        } else if (selfNotActivateWhilePlayedStandsNamesSource(secondaryText, source)
                                && FOLLOWUP_PLAY_ONTO_FIELD.matcher(primaryFollowup).find()) {
                            // Reeve 16-104R. Also not an effect of its own from here: "it" is the
                            // card the primary played, and the secondary slot is handed
                            // lastChosenTargets(), which by now names Break Zone rows that play has
                            // emptied. The PlayOntoField branch below arms it off the card it moved.
                            //
                            // Nulled only when the primary is that play. Behind any other primary
                            // there is no card for "it" to mean, so the sentence falls through to
                            // the generic parse and reports unread rather than vanishing.
                            secondary = null;
                        } else if (source != null
                                && FOLLOWUP_DOES_NOT_ACTIVATE_WHILE_NAMED_ON_FIELD.matcher(secondaryText.trim()).matches()
                                && doesNotActivateNamesSource(secondaryText, source)) {
                            // Unei 5-027R prints the same standing lock Vincent 16-024H does, but
                            // behind a "Dull it." -- so it arrives here rather than as the primary
                            // followup, and "it" is the Forward the primary just chose.
                            secondary = ctx -> ctx.lastChosenTargets()
                                    .forEach(t -> ctx.targetDoesNotActivateWhileWardenOnField(t, source));
                        } else if (FOLLOWUP_IF_PUT_TO_BZ_THIS_TURN_RFG_INSTEAD.matcher(secondaryText).find()) {
                            secondary = ctx -> ctx.lastChosenTargets().forEach(ctx::markTargetRfgInsteadOfBzThisTurn);
                        } else if (source != null
                                && SECONDARY_WHEN_TARGET_LEAVES_PUT_SELF_TO_BZ.matcher(secondaryText).matches()) {
                            // "When that Forward leaves the field this turn, put [Self] into the
                            // Break Zone." — 7-055R Chocobo's drawback, armed on the Forward the
                            // primary just lent power to. Without it Chocobo handed out a free
                            // +3000 and kept its side of the bargain to itself. A delayed auto
                            // ability (rule 11.8.17), read by its text when it resolves.
                            Matcher leaveM = SECONDARY_WHEN_TARGET_LEAVES_PUT_SELF_TO_BZ.matcher(secondaryText);
                            leaveM.matches();
                            String lender = leaveM.group("name").trim();
                            // The sentence split takes the period; the Stack shows the printed sentence.
                            String debtText = leaveM.group("effect").trim().replaceFirst("(?<![.!])$", ".");
                            AutoAbility debt = AutoAbility.delayed(leaveM.group("subject").trim(),
                                    "leaves the field", debtText);
                            secondary = lender.equalsIgnoreCase(source.name()) && parse(debtText, source) != null
                                    ? ctx -> ctx.lastChosenTargets()
                                            .forEach(t -> ctx.markTargetLeavesFieldTriggerThisTurn(t, source, debt))
                                    : null;
                        } else {
                            Matcher rfpM = SECONDARY_PLAY_REMOVED_ONTO_FIELD.matcher(secondaryText);
                            if (rfpM.find()) {
                                boolean dullIt = rfpM.group("dull") != null;
                                // The cards the removal took, by identity: a blinked LB card went to
                                // the LB deck instead, and nothing comes back for it.
                                secondary = ctx -> List.copyOf(removedCards)
                                        .forEach(c -> ctx.playSourceFromRfpOntoField(c, dullIt));
                            } else {
                                // Tried ahead of the general chain: this sentence's "its" is the
                                // Forward the primary chose, which a standalone parse cannot see.
                                Consumer<GameContext> parsed =
                                        secondaryCounterGatedPowerBecomes(secondaryText, source);
                                // Ahead of the standalone parse, which reads "it" as the card
                                // that printed the ability: 13-050R Mid's grant shielded Mid.
                                if (parsed == null)
                                    parsed = secondaryOnChosen(text.substring(0, m.start("followup")),
                                            secondaryText, source, xValue);
                                if (parsed == null) parsed = parse(secondaryText, source);
                                secondaryUnread[0] = parsed == null;
                                secondary = (parsed != null) ? parsed
                                        : ctx -> ctx.logEntry("[ActionResolver] Secondary followup not yet implemented: " + secondaryText);
                            }
                        }
                    }
                }
            } else {
                primaryFollowup = followup;
                secondaryText   = null;
                secondary = null;
            }
        }

        // A "with different names" rider is threaded through one arm only: the plain play out of a
        // single Break Zone below (15-140S Rufus, the one printing). Behind any other followup it
        // would be dropped and the cards chosen unconstrained — stronger than printed — so the text
        // stays unread instead.
        if (pickGate != PickGate.ANY && (zone == null || bothZones || secondaryText != null
                || !FOLLOWUP_PLAY_ONTO_FIELD_ALONE.matcher(primaryFollowup.trim()).matches()))
            return null;

        // Detect "You may [followup]" — followup is optional; player may decline the action after choosing the target
        final boolean followupIsOptional = primaryFollowup.toLowerCase(java.util.Locale.ROOT).startsWith("you may ");
        final String strippedPrimaryFollowup = followupIsOptional
                ? primaryFollowup.substring("You may ".length()).trim() : primaryFollowup;

        // Shared log prefix helper (captured once, reused in all lambdas)
        String costLabel     = CardFilters.formatCostFilterLabel(costVal, costCmp);
        String powerLabel    = powerVal >= 0
                ? " of power " + powerVal + (powerCmp != null ? " or " + powerCmp : "") : "";
        String controlLabel  = opponentOnly ? " (opponent)" : selfOnly ? " (yours)" : "";
        String categoryLabel = categoryFilter != null ? " Category " + categoryFilter : "";
        String excludeLabel  = excludeName != null ? " (excl. " + excludeName + ")" : "";
        String zoneLabel     = zone != null
                ? " in " + (bothZones ? "either player's" : opponentZone ? "opponent's" : "your") + " Break Zone" : "";
        String choosePrefix = "Choose " + (any ? "any number of " : upTo ? "up to " : "") + (maxCount < Integer.MAX_VALUE ? maxCount : "")
                + (condition != null ? " " + condition : "")
                + (element   != null ? " " + element   : "")
                + categoryLabel + " " + targets + costLabel + powerLabel + controlLabel + excludeLabel + zoneLabel;


        // =====================================================================================
        // Modal followup: "Select N from the following"
        // =====================================================================================
        // --- "Select 1 from the following. "<option>" "<option>" …" (3-138H Ceodore) ---------
        // First of all the followup branches, because the options are quoted card text: every
        // branch below scans with find() and would take a verb out of one of them and run it
        // whatever the player picked. Ceodore granted +1000 power unconditionally that way.
        //
        // Every option has to go through parseTargetAction or the whole ability is declined —
        // the menu is only as readable as its least readable entry, and a modal with a dead
        // option offers a choice that silently does nothing.
        Matcher selectFromM = FOLLOWUP_SELECT_FROM_FOLLOWING.matcher(primaryFollowup.trim());
        if (selectFromM.matches()) {
            final List<String> optionTexts = selectFollowingOptions(selectFromM.group("actions"));
            final List<BiConsumer<GameContext, List<ForwardTarget>>> optionActions = new ArrayList<>();
            for (String option : optionTexts) {
                BiConsumer<GameContext, List<ForwardTarget>> action = parseTargetAction(option, xValue);
                if (action == null) return null;
                optionActions.add(action);
            }
            if (optionActions.isEmpty()) return null;
            final int     selectCount = Integer.parseInt(selectFromM.group("select"));
            final boolean selectUpTo  = selectFromM.group("upTo") != null;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // The options all act on what was chosen, so an empty selection leaves nothing for
                // the menu to do — and asking anyway would spend the choice on no one.
                if (ts.isEmpty()) return;
                List<String> chosen = ctx.chooseActions(source, optionTexts, selectCount, selectUpTo);
                if (chosen == null || chosen.isEmpty()) {
                    ctx.logEntry("Select actions — none chosen");
                    return;
                }
                for (String pick : chosen) {
                    int i = optionTexts.indexOf(pick);
                    if (i < 0) {
                        ctx.logEntry("Select actions — unrecognized: " + pick);
                        continue;
                    }
                    ctx.logEntry("Selected: " + pick);
                    optionActions.get(i).accept(ctx, ts);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }


        // =====================================================================================
        // Cast-payment gate over the followup
        // =====================================================================================
        // --- "Choose … . If the cost paid to cast [Self] included [E] CP, <followup>" ---------
        // Two whole cycles print the gate here rather than ahead of the choose — Opus 7's
        // "cost paid to play" (7-011C Summoner, 7-058C Ninja, …) and Opus 13's "cost paid to
        // cast" (13-004C Clavat, 13-099C Yuke, …), sixteen abilities between them. Every followup
        // parser below matches with find(), so each of them found its own verb inside the gate
        // clause and ran it unconditionally: Clavat froze two Forwards whatever the cost was paid
        // with. Settled here, ahead of all of them, for that reason.
        //
        // The gate is stripped and the rest re-parsed from the top, so every followup the chain
        // already understands is gated without being taught the gate. That subsumed the one branch
        // that had read a gate for itself — 7-105C Dragoon's "cannot be blocked" — so that branch
        // and its pattern are gone; the plain FOLLOWUP_CANNOT_BE_BLOCKED it now lands on carries
        // the same cost qualifier and sets the same flags.
        //
        // The choose itself is NOT gated: only the effect is conditional. Targets are chosen
        // whatever the cost was paid with, and being chosen is an event of its own — 1-037H Kuja
        // and 12-024H Emet-Selch trigger on it, and selectTargets fires those. Skipping the
        // selection would silently swallow their triggers.
        //
        // A gate this cannot honour — one naming another card's cast, or guarding a followup the
        // chain does not read — gives up the whole text rather than falling through, which would
        // hand the followup straight back to the find() matchers below and run it unconditionally.
        // That is the bug being fixed here, so it is not an acceptable fallback.
        Matcher castPaidM = CAST_PAYMENT_ELEMENT_CP_GATE_CLAUSE.matcher(followup);
        if (castPaidM.lookingAt()) {
            if (source == null || !castPaidM.group("name").trim().equalsIgnoreCase(source.name()))
                return null;
            final String gateElement = cap(castPaidM.group("element"));
            String ungated = text.substring(0, m.start("followup")) + followup.substring(castPaidM.end());
            Consumer<GameContext> gatedEffect = tryParseChooseCharacterInner(ungated, source, xValue);
            if (gatedEffect == null) return null;
            return ctx -> {
                if (ctx.wasElementCpPaid(gateElement)) {
                    gatedEffect.accept(ctx);
                    return;
                }
                ctx.logChooseHeader(choosePrefix + " — " + gateElement + " CP was not paid to cast "
                        + source.name() + "; choosing anyway, no effect");
                selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Choose … . If the cost to play [Self] was only paid with [E] CP, <followup>" -----
        // The strict sibling of the gate above, and the other half of the Opus 7 cycle: 7-014R
        // Baugauven, 7-064R Asmodai and 7-113R Styx print it here, 19-056C Graff prints the Opus
        // 19 reprint of the same wording. "Only paid with Fire CP" is a stronger claim than
        // "included Fire CP" — a payment that mixed in a second Element fails it — so it goes
        // through castPaymentWasOnlyElement rather than wasElementCpPaid.
        //
        // Everything the note above says about why this is settled here applies unchanged: each
        // of these four had its verb found inside the gate clause by a followup matcher below and
        // run on every cast, so Baugauven dealt 7000 damage whatever the CP had been. The choose
        // still happens either way, and a gate this cannot honour gives up the whole text.
        //
        // Read after the "included" clause because the two wordings are disjoint and this one is
        // the narrower: neither can claim the other's text, and keeping the older, larger cycle
        // first leaves its sixteen abilities on the matcher they already resolved through.
        Matcher onlyPaidM = CAST_PAYMENT_ONLY_ELEMENT_CP_GATE_CLAUSE.matcher(followup);
        if (onlyPaidM.lookingAt()) {
            if (source == null || !onlyPaidM.group("name").trim().equalsIgnoreCase(source.name()))
                return null;
            final String gateElement = cap(onlyPaidM.group("element"));
            String ungated = text.substring(0, m.start("followup")) + followup.substring(onlyPaidM.end());
            Consumer<GameContext> gatedEffect = tryParseChooseCharacterInner(ungated, source, xValue);
            if (gatedEffect == null) return null;
            return ctx -> {
                if (ctx.castPaymentWasOnlyElement(source, gateElement)) {
                    gatedEffect.accept(ctx);
                    return;
                }
                ctx.logChooseHeader(choosePrefix + " — " + source.name() + " was not paid for with "
                        + gateElement + " CP alone; choosing anyway, no effect");
                selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Choose … . If you have cast N or more cards this turn, <followup>" ----------------
        // The third gate settled here, and settled here for the reason the two above are: it sits
        // between the choose and its followup, and every followup matcher below scans with find(),
        // so each of 12-043C White Mage, 18-113H Cid Haze and 20-052C Gnash found its own verb
        // inside the gate clause and ran it unconditionally — Gnash broke a Backup of cost 5 or
        // more whatever had been cast that turn.
        //
        // Stripped and re-parsed from the top like its siblings, so every followup the chain
        // already reads is gated without being taught the gate. The choose still happens when the
        // condition fails: being chosen is an event of its own, and only the effect is conditional.
        //
        // Not the same shape as CAST_COUNT_GATE, which reads this condition as a trailing sentence
        // over an effect that has already resolved. That one cannot reach these three, because
        // here the condition arrives before the followup rather than after a complete effect.
        Matcher castCountM = CAST_COUNT_GATE_CLAUSE.matcher(followup);
        if (castCountM.lookingAt()) {
            final int required = Integer.parseInt(castCountM.group("count"));
            String ungated = text.substring(0, m.start("followup")) + followup.substring(castCountM.end());
            Consumer<GameContext> gatedEffect = tryParseChooseCharacterInner(ungated, source, xValue);
            if (gatedEffect == null) return null;
            return ctx -> {
                int cast = ctx.selfCardsCastThisTurn();
                if (cast >= required) {
                    gatedEffect.accept(ctx);
                    return;
                }
                ctx.logChooseHeader(choosePrefix + " — only " + cast + " card(s) cast this turn (need "
                        + required + "); choosing anyway, no effect");
                selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Choose … . If <game-state condition>, <followup>" ---------------------------------
        // The general form of the gate above, for every condition parseDamageInsteadCondition reads
        // that does not depend on the chosen card: "If you control a Dark Forward" (25-108R),
        // "a Job Sky Pirate Forward other than Raz" (10-124C), "Card Name Rikku" (1-199S), "you
        // have received a point of damage this turn" (15-090H), "4 points of damage or more"
        // (7-134S, 8-075C), "your opponent controls more Forwards than you" (9-100R, 16-124H).
        // Unread, the followup handlers below found their verb inside the sentence and ran it
        // unconditionally — about forty cards, every one stronger than printed.
        //
        // Left alone: the "N or more" control forms FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_* read
        // already, and any "… instead" sentence, which is an upgrade over a base rather than a
        // gate. Settled like the cast-count gate: the choose happens either way, and a trailing
        // sentence (the secondary) runs whether or not the condition held.
        Matcher stateGateM = FOLLOWUP_IF_STATE_CONDITION_CLAUSE.matcher(followup);
        if (stateGateM.lookingAt()
                && !followup.matches("(?is).*\\binstead\\b.*")
                && !FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_ACTION.matcher(primaryFollowup).matches()
                && !FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_DAMAGE.matcher(primaryFollowup).matches()) {
            DamageInsteadCondition gate = bindConditionToSource(parseDamageInsteadCondition(stateGateM.group("cond")), source);
            // A power condition must name the card asking: "If Zell has 10000 power or more".
            if (gate instanceof DamageInsteadCondition.NamedPowerAtLeast np
                    && (source == null || !np.name().equalsIgnoreCase(source.name()))) gate = null;
            if (gate != null && !(gate instanceof DamageInsteadCondition.TargetIsActive)
                    && !(gate instanceof DamageInsteadCondition.TargetIsMultiElement)) {
                final DamageInsteadCondition finalGate = gate;
                String ungated = text.substring(0, m.start("followup")) + followup.substring(stateGateM.end());
                Consumer<GameContext> gatedEffect = tryParseChooseCharacterInner(ungated, source, xValue);
                if (gatedEffect == null) return null;
                String condText = stateGateM.group("cond").trim();
                return ctx -> {
                    if (insteadConditionMet(ctx, finalGate)) {
                        gatedEffect.accept(ctx);
                        return;
                    }
                    ctx.logChooseHeader(choosePrefix + " — not met: " + condText + "; choosing anyway, no effect");
                    selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- "If its cost is N or less|more, <action>. [If its cost is …, <action>.]" ---
        // 29-037C MAI. Every sentence a gate on the chosen card's cost, each tested on its own (the
        // branches are independent conditions, not if/else). Ahead of the plain action branches,
        // one of which found "break it" and broke any Monster, cost unread. All sentences must
        // read, or this declines.
        {
            List<Map.Entry<Predicate<CardData>, BiConsumer<GameContext, List<ForwardTarget>>>> branches =
                    costGatedBranches(followup, xValue);
            if (branches != null) {
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — by its cost: " + followup);
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    // Read every card's cost before any branch acts, since an action can move it.
                    Map<ForwardTarget, CardData> cards = new LinkedHashMap<>();
                    for (ForwardTarget t : ts) cards.put(t, chosenTargetCard(ctx, t));
                    for (var b : branches) {
                        List<ForwardTarget> hit = new ArrayList<>();
                        cards.forEach((t, c) -> { if (c != null && b.getKey().test(c)) hit.add(t); });
                        if (!hit.isEmpty()) b.getValue().accept(ctx, hit);
                    }
                };
            }
        }

        // --- "Choose … . <head>. If <game-state condition>, it also <action>." ---
        // 9-017C Belias. The same gate as above in trailing position, past an unrelated sentence
        // (the draw), so the split handed it to a secondary that dropped it. Only conditions that
        // do not depend on the chosen card; those ("If it is a Category VI Forward") read elsewhere.
        {
            Matcher tailGateM = FOLLOWUP_TRAILING_STATE_GATED_ALSO.matcher(followup.trim());
            if (tailGateM.matches()) {
                DamageInsteadCondition gate = bindConditionToSource(parseDamageInsteadCondition(tailGateM.group("cond").trim()), source);
                if (gate != null && !(gate instanceof DamageInsteadCondition.TargetIsActive)
                        && !(gate instanceof DamageInsteadCondition.TargetIsMultiElement)
                        && !(gate instanceof DamageInsteadCondition.NamedPowerAtLeast)) {
                    String headText = text.substring(0, m.start("followup")) + tailGateM.group("head").trim();
                    Consumer<GameContext> base = tryParseChooseCharacterInner(headText, source, xValue);
                    BiConsumer<GameContext, List<ForwardTarget>> also =
                            parseTargetAction("it " + tailGateM.group("action").trim(), xValue);
                    if (base != null && also != null) {
                        final DamageInsteadCondition finalGate = gate;
                        final String condText = tailGateM.group("cond").trim();
                        final String actionText = tailGateM.group("action").trim();
                        return ctx -> {
                            base.accept(ctx);
                            if (!insteadConditionMet(ctx, finalGate)) {
                                ctx.logEntry("Effect: not met — " + condText);
                                return;
                            }
                            ctx.logEntry("Effect: " + condText + " — it also " + actionText);
                            also.accept(ctx, ctx.lastChosenTargets());
                        };
                    }
                }
            }
        }

        // =====================================================================================
        // Quoted grants, optional payments and search payoffs
        // =====================================================================================
        // --- Multi-sentence quoted-ability grants ---------------------------------------
        // Settled here, ahead of every followup parser below, because those all match with
        // find(): the effects printed inside a quotation belong to the ability being granted, not
        // to this choose, and a quotation long enough to hold a sentence break is long enough for
        // one of them to reach in and claim a clause. 12-013C Ninja grants "When this Forward
        // attacks, choose 1 Forward. Deal it 5000 damage." and was resolving as the choose itself
        // dealing 5000 damage.
        //
        // Scoped to quotations that span a sentence, or that are a triggered ability, on purpose.
        // The single-sentence grants (breaktouch, cannot-be-chosen, must-block, ability-damage
        // shield) have handlers further down that nothing in between has ever claimed, and are left
        // on that path untouched. A trigger is not one of them: 14-029R Shivalry's one-sentence
        // "When a Forward … is put … into the Break Zone …, your opponent discards 1 card" reached
        // the discard arm, which ran the discard on the spot.
        {
            // Two triggers keep dedicated handlers below — 22-020R Vallaide's break-when-dealt-damage
            // and 15-089C's breaktouch — and are left to them.
            Matcher anyGrantM = FOLLOWUP_GAINS_QUOTED_ABILITY.matcher(primaryFollowup.trim());
            if (anyGrantM.matches() && (anyGrantM.group("quoted").contains(". ")
                    || QUOTED_TRIGGER_OPENING.matcher(anyGrantM.group("quoted")).lookingAt()
                       && !FOLLOWUP_GAINS_BREAK_WHEN_DEALT_DAMAGE.matcher(primaryFollowup).find()
                       && !FOLLOWUP_GAINS_BREAKTOUCH_BATTLE.matcher(primaryFollowup).find())) {
                // Permanent grant ("(This effect does not end at the end of the turn.)"), the one
                // shape this engine can apply: it goes into the permanent granted-ability map and
                // is dropped only when the grantee leaves the field (21-079R Lich).
                Matcher permM = FOLLOWUP_GAINS_QUOTED_ABILITY_PERMANENT.matcher(primaryFollowup.trim());
                if (permM.matches()) {
                    String granted = PERMANENCE_REMINDER.matcher(permM.group("quoted").trim())
                            .replaceFirst("").trim();
                    // A clause parseAutoAbilities does not recognise would be granted inert, so it
                    // declines to the warning below instead — permanentGrantForClause's reasoning.
                    if (!CardData.parseAutoAbilities(granted).isEmpty()) {
                        return ctx -> {
                            ctx.logChooseHeader(choosePrefix + " — gains \"" + granted
                                    + "\" (does not end at end of turn)");
                            List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                                    opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                                    costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                            ts.forEach(t -> ctx.grantAutoAbilityPermanently(t, granted));
                            if (secondary != null) secondary.accept(ctx);
                        };
                    }
                }
                // Turn-scoped grant of an auto ability — 12-013C Ninja's "When this Forward attacks,
                // choose 1 Forward. Deal it 5000 damage.", the wording this block was written to
                // stop the damage followup claiming a clause out of. It has to be settled here
                // rather than at the general branch near the end of the chain, because reaching
                // that branch means passing every find() check in between, and the sentence inside
                // the quotation is exactly what they would take.
                Matcher eotM = FOLLOWUP_GAINS_QUOTED_ABILITY_UNTIL_EOT.matcher(primaryFollowup.trim());
                String eotGrant = eotM.find() ? quotedGrantUntilEot(eotM) : null;
                // Same guard the permanent branch applies: a quotation parseAutoAbilities does not
                // recognise would be granted inert, so it declines to the warning below instead.
                if (eotGrant != null && !CardData.parseAutoAbilities(eotGrant).isEmpty()) {
                    final String granted = eotGrant;
                    return grantAutoAbilityUntilEotEffect(choosePrefix, granted, secondary,
                            ctx -> selectTargets(ctx, maxCount, upTo,
                                    opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                                    costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard));
                }
                final String unhandled = primaryFollowup;
                Consumer<GameContext> warn = ctx -> ctx.logEntry(
                        "[ActionResolver] Choose effect — granted ability not yet implemented: " + unhandled);
                return secondary == null ? warn : warn.andThen(secondary);
            }
        }

        // --- "It gains +N power and "<clause>" (This effect does not end at the end of the turn.)" ---
        // Ellone 27-020R. Settled beside the quoted-grant block above and ahead of every find()
        // parser below for the same reason that one is: "gains +2000 power" is exactly what
        // FOLLOWUP_POWER_BOOST scans for, and the "draw 1 card" printed inside the quotation is what
        // the draw parsers scan for. Left to the chain, the sentence resolved as neither half of what
        // the card does — a boost that expires at end of turn, plus an immediate draw for the caster.
        //
        // Read off the whole followup rather than the primary half: the reminder sits outside the
        // quotation here, and the followup still carries the trailing "You can only use this ability
        // during your turn." because it holds no ". " anywhere to split on. Stripping the restriction
        // sentences first is what isMustAttackAndMustBlockGrant does with the same problem.
        {
            String grantCore = stripRestrictionSentences(followup);
            if (grantCore.isEmpty()) grantCore = followup;
            Matcher permBoostM =
                    FOLLOWUP_GAINS_POWER_AND_QUOTED_ABILITY_PERMANENT.matcher(grantCore.trim());
            if (permBoostM.matches()) {
                int    boost   = Integer.parseInt(permBoostM.group("amount"));
                String granted = permBoostM.group("quoted").trim();
                // Both halves or neither, the rule the quoted-grant block above follows: a clause
                // parseAutoAbilities cannot read would be granted inert, and handing out the power
                // while quietly dropping the ability reports the card as handled when it is not.
                if (!CardData.parseAutoAbilities(granted).isEmpty()) {
                    return ctx -> {
                        ctx.logChooseHeader(choosePrefix + " — gains +" + boost + " power and \"" + granted
                                + "\" (does not end at end of turn)");
                        List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                                opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                                costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                                jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                        // Both stores are additive, so a Forward handed this twice ends up with twice
                        // the power and two copies of the trigger — see boostTargetPermanently.
                        ts.forEach(t -> {
                            ctx.boostTargetPermanently(t, boost, EnumSet.noneOf(CardData.Trait.class));
                            ctx.grantAutoAbilityPermanently(t, granted);
                        });
                    };
                }
            }
        }

        // --- "It gains +N power[, keywords]. (This effect does not end at the end of the turn.)" ---
        // 28-060R Angeal. Beside Ellone's block and for the same reason: split, the boost read as
        // an ordinary until-end-of-turn one and the reminder as a second effect nobody runs.
        {
            String powerCore = stripRestrictionSentences(followup);
            if (powerCore.isEmpty()) powerCore = followup;
            Matcher permPowerM = FOLLOWUP_GAINS_POWER_PERMANENT.matcher(powerCore.trim());
            if (permPowerM.matches()) {
                final int boost = Integer.parseInt(permPowerM.group("amount"));
                final EnumSet<CardData.Trait> traits = parseTraits(permPowerM.group("traits"));
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — gains +" + boost + " power"
                            + (traits.isEmpty() ? "" : " and " + traitNamesOnly(traits)) + " (does not end at end of turn)");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    ts.forEach(t -> ctx.boostTargetPermanently(t, boost, traits));
                };
            }
        }

        // --- "As long as [Self] is on the field, it gains +N power and <keyword | "clause">" ---
        // 16-066R Heretical Knight Garland, 15-125R Lunafreya. Settled here with the two permanent
        // grants above, and for the same reason: "+4000 power" is exactly what FOLLOWUP_POWER_BOOST
        // scans for and "Brave" what the keyword grants scan for, so left to the chain this resolved
        // as an ordinary until-end-of-turn buff — the one duration the sentence does not have.
        //
        // The name is required to be the printing card's own. Every printing states it that way,
        // and the primitive keys the grant to that instance, so a text naming some other card would
        // be silently rewired to this one.
        {
            Matcher wardenGrantM = FOLLOWUP_GAINS_WHILE_NAMED_ON_FIELD.matcher(primaryFollowup.trim());
            if (source != null && wardenGrantM.matches()
                    && wardenGrantM.group("name").trim().equalsIgnoreCase(source.name())) {
                final int boost = Integer.parseInt(wardenGrantM.group("amount"));
                final EnumSet<CardData.Trait> traits = parseTraits(wardenGrantM.group("traits"));
                final String scope = wardenGrantM.group("scope");
                final boolean shieldSummons   = scope != null && scope.toLowerCase(Locale.ROOT).contains("summon");
                final boolean shieldAbilities = scope != null && scope.toLowerCase(Locale.ROOT).contains("abilit");
                String label = "+" + boost + " power"
                        + (traits.isEmpty() ? "" : " and " + traitNamesOnly(traits))
                        + (scope == null ? "" : " and cannot be chosen by opponent's " + scope);
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — " + label + " while "
                            + source.name() + " is on the field");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    ts.forEach(t -> ctx.boostTargetWhileWardenOnField(
                            t, source, boost, traits, shieldSummons, shieldAbilities));
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- "As long as it is on the field, [Self] gains +N power." ---
        // The mirror of the warden grant directly above, and read beside it because the two
        // sentences differ only in which end holds the power. Chocobo 20-050C is the printing:
        // the Forward it chooses is the warden, and the boost lands on Chocobo itself.
        //
        // Same reason as its sibling for sitting ahead of the ordinary power grants — "+4000
        // power" is exactly what FOLLOWUP_POWER_BOOST scans for, and left to the chain this
        // resolved as an until-end-of-turn buff on the chosen Forward rather than a standing one
        // on the source.
        //
        // The name is required to be the source's own, as it is there: the primitive keys the
        // grant to this instance, so a text naming another card would be rewired to this one.
        {
            Matcher selfGrantM = FOLLOWUP_SOURCE_GAINS_WHILE_CHOSEN_ON_FIELD.matcher(primaryFollowup.trim());
            if (source != null && selfGrantM.matches()
                    && selfGrantM.group("name").trim().equalsIgnoreCase(source.name())) {
                final int boost = Integer.parseInt(selfGrantM.group("amount"));
                final EnumSet<CardData.Trait> traits = parseTraits(selfGrantM.group("traits"));
                String label = "+" + boost + " power"
                        + (traits.isEmpty() ? "" : " and " + traitNamesOnly(traits));
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — " + source.name() + " gains " + label
                            + " while it is on the field");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    ts.forEach(t -> ctx.boostSourceWhileWardenOnField(source, t, boost, traits));
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- "Your opponent puts one of the chosen Forwards into the Break Zone and returns
        //      the other to its owner's hand." (Ramza 13-121R) ---
        // Both fates are named in one sentence and the opponent says which lands on which, so the
        // selection has to reach the engine whole. Read here, well ahead of the Break Zone and
        // return-to-hand followups: those scan with find() for the words this sentence is made
        // of, and either would have applied its own fate to both chosen Forwards and dropped the
        // opponent's decision entirely.
        {
            if (FOLLOWUP_OPPONENT_SPLITS_CHOSEN_BREAK_AND_BOUNCE.matcher(primaryFollowup.trim()).matches()) {
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix
                            + " — your opponent breaks one and returns the other to hand");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    ctx.opponentSplitsChosenBreakAndReturnToHand(ts);
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- "Remove all the cards in your opponent's Break Zone from the game. Deal it N damage
        //      for each card removed by this effect." (The Demon 20-007L) ---
        // Read off the whole followup, because the damage is scaled by what the removal took and
        // the ". " split leaves each half useless: the removal is a standalone effect the chain
        // already knows and the damage has no count. Before this the option chose a Forward and
        // then logged both halves as unimplemented.
        {
            Matcher rfgDmgM = FOLLOWUP_RFG_OPP_BZ_DAMAGE_PER_CARD_REMOVED.matcher(followup.trim());
            if (rfgDmgM.matches()) {
                final int per = Integer.parseInt(rfgDmgM.group("amount"));
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — empty opponent's Break Zone, then "
                            + per + " damage per card removed");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    // The removal happens whether or not a Forward was chosen — it is its own
                    // sentence, and an empty board does not stop the Break Zone being emptied.
                    int removed = ctx.removeAllOpponentBzFromGame();
                    int total = per * removed;
                    ctx.logEntry("Effect: " + removed + " card(s) removed — " + total + " damage");
                    if (total > 0) ts.forEach(t -> ctx.damageTarget(t, total));
                    // No secondary: this branch has read both sentences, and the split's second
                    // half is the damage clause it already applied.
                };
            }
        }

        // --- "You may pay 《Element》. If you do so, [target action]." ---
        // Checked against the full followup before the primary/secondary split so the conditional is not lost.
        {
            Matcher youMayPayM = FOLLOWUP_YOU_MAY_PAY_ELEMENT_IF_DO_SO.matcher(followup);
            if (youMayPayM.matches()) {
                String cpElem    = youMayPayM.group("element").trim();
                // One for the first token plus one per repeat — 7-067L Galuf's 《Earth》《Earth》.
                String repeatRaw = youMayPayM.group("repeat");
                int    cpCount   = 1 + (int) (repeatRaw == null ? 0
                        : repeatRaw.chars().filter(ch -> ch == '《').count());
                int    cpGeneric = youMayPayM.group("generic") == null ? 0
                        : Integer.parseInt(youMayPayM.group("generic"));
                String cpEffText = youMayPayM.group("effect").trim();
                BiConsumer<GameContext, List<ForwardTarget>> cpAction =
                        parseTargetAction(cpEffText, xValue);
                // 7-018L Lann's "deal it damage equal to Lann's power" — a named card's power,
                // read when the payment is made, the same way the plain DamageExpr followup reads it.
                Matcher namedPowerM = FOLLOWUP_DAMAGE_EQUAL_TO_NAMED_POWER.matcher(cpEffText);
                if (cpAction == null && namedPowerM.matches()) {
                    String powerCard = namedPowerM.group("card").trim();
                    boolean self = namesThisCard(powerCard, source);
                    cpAction = (ctx, ts) -> {
                        int damage = Math.max(0, self ? ctx.powerOf(source) : ctx.fieldForwardPowerByName(powerCard));
                        ctx.logEntry("Effect: deal " + damage + " damage (" + powerCard + "'s power)");
                        ts.forEach(t -> ctx.damageTarget(t, damage));
                    };
                }
                if (cpAction != null) {
                    BiConsumer<GameContext, List<ForwardTarget>> cpActionF = cpAction;
                    return ctx -> {
                        ctx.logChooseHeader(choosePrefix + " — You may pay 《" + cpElem + "》"
                                + (cpCount > 1 ? " ×" + cpCount : "")
                                + (cpGeneric > 0 ? " 《" + cpGeneric + "》" : "") + "; if so: " + cpEffText);
                        List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                                opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                                costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                                jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                        if (cpGeneric > 0)
                            ctx.mayPayElementAndGenericCpToEffect(cpElem, cpCount, cpGeneric,
                                    ctx2 -> cpActionF.accept(ctx2, ts));
                        else
                            ctx.mayPayElementCpToEffect(cpElem, cpCount, ctx2 -> cpActionF.accept(ctx2, ts));
                    };
                }
            }
        }

        // --- "You may pay 《N》. If you do so, [target action]." (generic CP) ---
        {
            Matcher youMayPayM = FOLLOWUP_YOU_MAY_PAY_GENERIC_IF_DO_SO.matcher(followup);
            if (youMayPayM.matches()) {
                int    cp        = Integer.parseInt(youMayPayM.group("generic"));
                String cpEffText = youMayPayM.group("effect").trim();
                BiConsumer<GameContext, List<ForwardTarget>> cpAction = parseTargetAction(cpEffText, xValue);
                if (cpAction != null) {
                    return ctx -> {
                        ctx.logChooseHeader(choosePrefix + " — You may pay 《" + cp + "》; if so: " + cpEffText);
                        List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                                opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                                costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                                jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                        ctx.mayPayCostToEffect(cp, null, 0, ctx2 -> cpAction.accept(ctx2, ts));
                    };
                }
            }
        }

        // --- "You may play 1 [Elem] [Type] of cost N or less from your hand onto the field.
        //      If you do so, [target action]." ---
        // 2-097H Al-Cid. Beside the branch above and for the same reason: checked against the full
        // followup before the primary/secondary split, which otherwise leaves the play clause
        // unread and hands the payoff to the generic secondary — dealing the 6000 damage whether or
        // not a Forward was ever played, which is the optional half of the sentence going missing.
        //
        // The play clause goes back through parse() rather than being re-specified, so
        // PLAY_FROM_HAND_PATTERN reads its filters; the payoff goes through parseTargetAction, so
        // its "it" resolves against the chosen Forward and not the card just played. Both halves
        // must parse before the branch claims either.
        {
            Matcher mayPlayM = FOLLOWUP_MAY_PLAY_FROM_HAND_IF_DO_SO.matcher(followup);
            if (mayPlayM.matches()) {
                String playText   = mayPlayM.group("play").trim();
                String payoffText = mayPlayM.group("effect").trim();
                Consumer<GameContext> playEffect = parse(playText, source, xValue);
                // The broader of the two target-action readers — it ends by delegating to
                // parseTargetAction, which the sibling branch above uses, and adds the plain
                // "deal it N damage" arm that Al-Cid's payoff needs.
                BiConsumer<GameContext, List<ForwardTarget>> payoff =
                        parseFormerLatterGroupAction(payoffText);
                if (playEffect != null && payoff != null) {
                    return ctx -> {
                        ctx.logChooseHeader(choosePrefix + " — You may " + playText
                                + "; if so: " + payoffText);
                        List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                                opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                                costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                                jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                        // Declining, and having nothing eligible to play, both fizzle the play —
                        // which is what gates the payoff. playCharacterFromHand marks that itself.
                        ctx.resetEffectProgress();
                        playEffect.accept(ctx);
                        if (ctx.effectMadeProgress()) payoff.accept(ctx, ts);
                    };
                }
            }
        }

        // --- "You may return N <type> you control to its owner's hand. If you do so, [action]." ---
        // 6-119C Chime. The branch above with a bounce of your own for the price: the return goes
        // through parse(), which fizzles it when declined or short, and the payoff acts on the
        // chosen card ("the chosen Forward" read as "it").
        {
            Matcher mayReturnM = FOLLOWUP_MAY_RETURN_OWN_IF_DO_SO.matcher(followup.trim());
            if (mayReturnM.matches()) {
                String retText    = mayReturnM.group("ret").trim();
                String payoffText = mayReturnM.group("effect").trim()
                        .replaceAll("(?i)\\bthe\\s+chosen\\s+(?:Forward|Character|Backup|Monster)\\b", "it");
                Consumer<GameContext> retEffect = parse(retText + ".", source, xValue);
                BiConsumer<GameContext, List<ForwardTarget>> payoff = parseFormerLatterGroupAction(payoffText);
                if (retEffect != null && payoff != null) {
                    return ctx -> {
                        ctx.logChooseHeader(choosePrefix + " — " + retText + "; if so: " + payoffText);
                        List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                                opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                                costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                                jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                        ctx.resetEffectProgress();
                        retEffect.accept(ctx);
                        if (ctx.effectMadeProgress()) payoff.accept(ctx, ts);
                    };
                }
            }
        }

        // --- "You may put 1 <what> into the Break Zone | return 1 <what> to its owner's hand. If you
        //      do so, <action on the chosen card>." ---
        // 7-020C Lulu, 4-087R Delita, 2-051L Vaan. The branch above with a price its return pattern
        // cannot say — a cost ceiling, an exclusion, or Delita's "of the same cost", read off the
        // Forward just chosen. The price is selected from the player's own field, not chosen.
        {
            Matcher mayPayM = FOLLOWUP_MAY_PAY_OWN_CARD_IF_DO_SO.matcher(followup.trim());
            if (mayPayM.matches()) {
                boolean toHand = mayPayM.group("verb").equalsIgnoreCase("return");
                String  what   = mayPayM.group("what").trim();
                BiFunction<GameContext, List<ForwardTarget>, Predicate<CardData>> price = ownPayFilter(what);
                String payoffText = mayPayM.group("effect").trim()
                        .replaceAll("(?i)\\bthe\\s+(?:chosen\\s+)?(?:Forward|Character|Backup|Monster)\\b", "it");
                BiConsumer<GameContext, List<ForwardTarget>> payoff = parseFormerLatterGroupAction(payoffText);
                if (price != null && payoff != null) {
                    String label = what.replaceFirst("(?i)\\s+you\\s+control$", "").replaceFirst("(?i)^of\\s+your\\s+", "");
                    return ctx -> {
                        ctx.logChooseHeader(choosePrefix + " — you may " + (toHand ? "return " : "put ") + label
                                + (toHand ? " to its owner's hand" : " into the Break Zone") + "; if so: " + payoffText);
                        List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                                opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                                costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                                jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                        // Nothing chosen, nothing for the price to buy: it is not offered.
                        if (ts.isEmpty()) return;
                        ctx.mayPayWithOwnFieldCardThenDoSo(price.apply(ctx, ts), toHand, label,
                                () -> payoff.accept(ctx, ts));
                    };
                }
            }
        }

        // --- "[You may] search for N … (with the same name | of the same Element as the chosen
        //      Character) and add it to your hand." ---
        // 12-106R Relm, 23-078C Alisaie, 23-130H Luso. The search's filter is not written in the
        // text: it is a property of whatever the player just chose, so it can only be built while
        // resolving. Placed ahead of every other followup branch because those all act on the
        // chosen target, and this one does not — the destination clause it ends with is where the
        // *searched* card goes. Left to the generic dispatch, FOLLOWUP_ADD_TO_HAND finds the
        // trailing "add it to your hand" and returns the chosen Character from the field to hand,
        // searching nothing.
        {
            Matcher searchMatchM = FOLLOWUP_SEARCH_MATCHING_CHOSEN.matcher(strippedPrimaryFollowup);
            if (searchMatchM.matches()) {
                int    count       = Integer.parseInt(searchMatchM.group("count"));
                String searchJob   = searchMatchM.group("job")      != null ? searchMatchM.group("job").trim()      : null;
                String searchCat   = searchMatchM.group("category") != null ? searchMatchM.group("category").trim() : null;
                boolean bySameName = searchMatchM.group("samename") != null;

                String  searchType = searchMatchM.group("searchtype") != null
                        ? searchMatchM.group("searchtype").toLowerCase(java.util.Locale.ROOT) : "";
                boolean anyType = searchType.isEmpty() || searchType.startsWith("card");
                boolean srchFwd = anyType || searchType.startsWith("forward") || searchType.startsWith("character");
                boolean srchBk  = anyType || searchType.startsWith("backup")  || searchType.startsWith("character");
                boolean srchMn  = anyType || searchType.startsWith("monster") || searchType.startsWith("character");
                boolean srchSm  = anyType || searchType.startsWith("summon");

                String destination = searchMatchM.group("destination")
                        .toLowerCase(java.util.Locale.ROOT).contains("hand") ? "hand" : "field";

                String filterLabel = (searchJob != null ? " [Job " + searchJob + "]" : "")
                        + (searchCat != null ? " [Cat " + searchCat + "]" : "");
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — then search deck for " + count + filterLabel
                            + " of the same " + (bySameName ? "name" : "Element") + " → " + destination);
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    if (ts.isEmpty()) {
                        ctx.logEntry("Nothing chosen — no search takes place");
                        ctx.markEffectFizzled();
                        return;
                    }
                    ForwardTarget t = ts.get(0);
                    // Break-zone targets are not on the field, so targetCard cannot resolve them.
                    CardData picked = zone != null
                            ? (t.isP1() ? ctx.p1BreakZoneCard(t.idx()) : ctx.p2BreakZoneCard(t.idx()))
                            : ctx.targetCard(t);
                    if (picked == null) { ctx.markEffectFizzled(); return; }

                    // "of the same Element as" — a multi-element card is each of its Elements, so
                    // sharing any one of them qualifies.
                    String nameFilter = bySameName ? picked.name() : null;
                    String elemFilter = bySameName ? null : picked.element().replace("/", "|");

                    // The prompt comes before the search, not after: searching is a public event
                    // opponents' abilities react to, so a player who declines must not have searched.
                    if (followupIsOptional && !ctx.promptYouMay("Search your deck for a "
                            + (bySameName ? "card named " + picked.name()
                                          : picked.element() + " card")
                            + "? Declining means you did not search.")) {
                        ctx.logEntry("Declined to search — no search takes place");
                        ctx.markEffectFizzled();
                        return;
                    }
                    ctx.logEntry("Chosen: " + picked.name() + " (" + picked.element() + ")");
                    ctx.searchDeckForCard(srchFwd, srchBk, srchMn, srchSm, -1, null,
                            nameFilter, searchJob, searchCat, elemFilter, null, null,
                            destination, count, false, null);
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- "Select N <type> with the same name in your Break Zone and add it to your hand."
        //      (5-076C Botanist) ---
        // Beside the search above for the same reasons: the name is the chosen card's, and it is the
        // selected card, not the chosen one, that goes to hand.
        {
            Matcher sameNameM = FOLLOWUP_SELECT_SAME_NAME_IN_BZ.matcher(strippedPrimaryFollowup);
            if (sameNameM.matches()) {
                int count = Integer.parseInt(sameNameM.group("count"));
                String wanted = sameNameM.group("type").toLowerCase(Locale.ROOT);
                boolean anyType = wanted.startsWith("character");
                boolean fwds = anyType || wanted.startsWith("forward");
                boolean bkps = anyType || wanted.startsWith("backup");
                boolean mons = anyType || wanted.startsWith("monster");
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — then add " + count
                            + " of the same name from own Break Zone to hand");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    CardData picked = ts.isEmpty() ? null : chosenTargetCard(ctx, ts.get(0));
                    if (picked == null) { ctx.markEffectFizzled(); return; }
                    ctx.salvageCharacterFromOwnBreakZone(count, fwds, bkps, mons, picked.name());
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- "If your opponent doesn't pay 《N》, [target action]." (Arkasodara) ---
        // The opponent may pay to prevent the action against the chosen target(s).
        {
            Matcher notPayM = FOLLOWUP_IF_OPP_NOT_PAY_ACTION.matcher(followup);
            if (notPayM.matches()) {
                int notPayCost = Integer.parseInt(notPayM.group("cost").trim());
                String notPayEffText = notPayM.group("effect").trim();
                BiConsumer<GameContext, List<ForwardTarget>> notPayAction =
                        parseTargetAction(notPayEffText, xValue);
                if (notPayAction != null) {
                    return ctx -> {
                        ctx.logChooseHeader(choosePrefix + " — unless opponent pays 《" + notPayCost + "》: " + notPayEffText);
                        List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                                opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                                costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                                jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                        if (ts.isEmpty()) return;
                        ctx.opponentMayPayToPreventAction(notPayCost, () -> notPayAction.accept(ctx, ts));
                    };
                }
            }
        }

        // --- "If your opponent doesn't discard N card(s), [target action]." (17-041C Yotsuyu) ---
        {
            Matcher notDiscardM = FOLLOWUP_IF_OPP_NOT_DISCARD_ACTION.matcher(followup.trim());
            if (notDiscardM.matches()) {
                int notDiscardCount = Integer.parseInt(notDiscardM.group("count"));
                String notDiscardEffText = notDiscardM.group("effect").trim();
                BiConsumer<GameContext, List<ForwardTarget>> notDiscardAction =
                        parseTargetAction(notDiscardEffText, xValue);
                if (notDiscardAction != null) {
                    String sourceName = source != null ? source.name() : "Ability";
                    return ctx -> {
                        ctx.logChooseHeader(choosePrefix + " — unless opponent discards " + notDiscardCount
                                + " card(s): " + notDiscardEffText);
                        List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                                opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                                costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                                jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                        if (ts.isEmpty()) return;
                        ctx.opponentMayDiscardToPreventAction(notDiscardCount, sourceName, ts,
                                () -> notDiscardAction.accept(ctx, ts));
                    };
                }
            }
        }

        // --- "[action]. Then, if you don't pay 《1》 per CP of the chosen card's cost, break it." ---
        // Checked against the full followup before the primary/secondary split, since the split
        // would drop the trailing clause and leave the primary action unconditional.
        {
            Matcher perCpM = FOLLOWUP_THEN_PAY_PER_TARGET_COST_OR_BREAK.matcher(followup);
            if (perCpM.matches()) {
                String primaryText = perCpM.group("primary").trim();
                BiConsumer<GameContext, List<ForwardTarget>> primaryAction =
                        parseTargetAction(primaryText, xValue);
                // "You gain control of it" is not one of parseTargetAction's verbs, and it is the
                // primary the only printed card (Ultimecia 27-092H) uses.
                if (primaryAction == null && FOLLOWUP_GAIN_CONTROL.matcher(primaryText).find())
                    primaryAction = (c2, ts2) -> ts2.forEach(t -> c2.gainControlOfForward(t, "permanent", false));
                if (primaryAction != null) {
                    final BiConsumer<GameContext, List<ForwardTarget>> fPrimary = primaryAction;
                    return ctx -> {
                        ctx.logChooseHeader(choosePrefix + " — " + primaryText
                                + ", then pay 《1》 per CP of its cost or put it into the Break Zone");
                        List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                                opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                                costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                                jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                        if (ts.isEmpty()) return;
                        // Resolve the cards up front: the primary action may change control of them,
                        // which invalidates the side/index a ForwardTarget carries.
                        List<CardData> chosen = new ArrayList<>();
                        for (ForwardTarget t : ts) {
                            CardData c = ctx.targetCard(t);
                            if (c != null) chosen.add(c);
                        }
                        fPrimary.accept(ctx, ts);
                        for (CardData c : chosen) {
                            // Only charge for a card the primary actually handed over — a steal that
                            // did not go through leaves nothing to pay for or break.
                            if (!ctx.selfControlsCard(c)) continue;
                            ctx.mayPayCostOrElse(c.cost(), null, 0, () -> ctx.breakSourceCard(c));
                        }
                    };
                }
            }
        }

        // --- "[action]. Remove [as many cards | the top N cards] from the top of your deck ... the CP
        // required to cast the chosen Forward." (24-074C Odin, 27-078R Kylma) ---
        // Read off the whole followup: the chosen card's cost has to be taken before the primary
        // breaks it, and split, the second sentence has no chosen card left to ask.
        {
            Matcher perCostM = FOLLOWUP_THEN_REMOVE_TOP_DECK_PER_CHOSEN_COST.matcher(followup.trim());
            if (perCostM.matches()) {
                String primaryText = perCostM.group("primary").trim();
                BiConsumer<GameContext, List<ForwardTarget>> primaryAction = parseTargetAction(primaryText, xValue);
                int perCp = perCostM.group("per") != null ? Integer.parseInt(perCostM.group("per")) : 1;
                if (primaryAction != null) {
                    return ctx -> {
                        ctx.logChooseHeader(choosePrefix + " — " + primaryText + ", then remove "
                                + (perCp == 1 ? "" : perCp + " ") + "card(s) from the top of your deck per CP of its cost");
                        List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                                opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                                costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                                jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                        if (ts.isEmpty()) return;
                        int cost = 0;
                        for (ForwardTarget t : ts) {
                            CardData c = ctx.targetCard(t);
                            if (c != null) cost += c.cost();
                        }
                        primaryAction.accept(ctx, ts);
                        ctx.removeTopCardsOfDeckFromGame(cost * perCp, source);
                    };
                }
            }
        }

        // --- "It gains +N power ... If you control X, it gains +M power ... instead." (4-090R Biggs) ---
        // Read off the whole followup: split, the primary is a plain PowerBoost and the upgrade
        // lands in the secondary as a control gate whose inner "it" has no target to attach to.
        // "Instead" means one figure or the other, never both, so the condition picks the amount.
        Matcher gatedBoostM = FOLLOWUP_POWER_BOOST_CONTROL_GATED_INSTEAD.matcher(followup);
        if (gatedBoostM.matches()) {
            ControlCondition cc = CardData.parseControlCondition(gatedBoostM.group("cond").trim());
            if (cc != null) {
                int baseBoost = Integer.parseInt(gatedBoostM.group("base"));
                int altBoost  = Integer.parseInt(gatedBoostM.group("alt"));
                EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
                return ctx -> {
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    boolean upgraded = ctx.controlConditionMet(cc);
                    int boost = upgraded ? altBoost : baseBoost;
                    ctx.logChooseHeader(choosePrefix + " +" + boost + " power until EOT"
                            + (upgraded ? " (you control " + cc + ")" : ""));
                    sortedByIdxDesc(ts, true) .forEach(t -> ctx.boostTarget(t, boost, noTraits));
                    sortedByIdxDesc(ts, false).forEach(t -> ctx.boostTarget(t, boost, noTraits));
                };
            }
        }

        // --- "It loses N power ... If there are M or more <filter> in your Break Zone, it loses
        //      K power ... instead." (22-075H Edea) ---
        // The Break-Zone sibling of the branch above, here for the same reason and read the same
        // way. Must precede the plain power-reduce arm below, which scans with find(): it was
        // taking "it loses 8000 power" out of the middle of the upgrade sentence and applying it
        // on top of the base with the count nowhere.
        Matcher reduceBzM = FOLLOWUP_POWER_REDUCE_BZ_COUNT_GATED_INSTEAD.matcher(followup.trim());
        if (reduceBzM.matches()) {
            ToIntFunction<GameContext> bzCount =
                    ActionResolverGate.breakZoneCounterFor(reduceBzM.group("filter").trim());
            if (bzCount != null) {
                final int threshold   = Integer.parseInt(reduceBzM.group("count"));
                final int baseReduce  = Integer.parseInt(reduceBzM.group("base"));
                final int altReduce   = Integer.parseInt(reduceBzM.group("alt"));
                final String bzLabel  = reduceBzM.group("filter").trim();
                EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
                return ctx -> {
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    int have = bzCount.applyAsInt(ctx);
                    boolean upgraded = have >= threshold;
                    int reduction = upgraded ? altReduce : baseReduce;
                    ctx.logChooseHeader(choosePrefix + " -" + reduction + " power until EOT"
                            + (upgraded ? " (" + have + " " + bzLabel + " in your Break Zone)" : ""));
                    eachAtOnce(ctx, ts, t -> ctx.reduceTarget(t, reduction, noTraits));
                };
            }
        }

        // --- "<action on it>. If you control <cond>, <field-wide sweep> instead." ---
        // The Opus 23 common cycle — 23-101C Dancer, 23-081C Puppetmaster — where the upgrade
        // changes the target set rather than a figure. Read off the whole followup like the two
        // branches above, and for a sharper version of their reason: split, the base runs AND the
        // secondary control gate runs the sweep on top of it, so a card printed as "one or the
        // other" did both whenever its condition held.
        //
        // Must follow those two. Its halves are unspecified, so ahead of them it would claim their
        // wordings; the "all the" requirement in the pattern is what keeps the two families apart.
        // Must precede the plain dull and power-reduce arms below, which scan with find() and would
        // otherwise take the sweep's verb out of the middle of the upgrade sentence.
        Matcher sweepInsteadM = FOLLOWUP_CONTROL_GATED_SWEEP_INSTEAD.matcher(followup.trim());
        if (sweepInsteadM.matches()) {
            ControlCondition scc = CardData.parseControlCondition(sweepInsteadM.group("cond").trim());
            String baseText = sweepInsteadM.group("base").trim();
            String altText  = sweepInsteadM.group("alt").trim();
            // The base acts on what the header chose; the sweep names its own row and so goes back
            // through parse() whole. Both must be understood before either is claimed — a branch
            // that resolved one half would be a card doing half its text, with no sign of it.
            BiConsumer<GameContext, List<ForwardTarget>> baseAction =
                    parseFormerLatterGroupAction(baseText);
            Consumer<GameContext> altAction = parse(altText, source, xValue);
            if (scc != null && baseAction != null && altAction != null) {
                return ctx -> {
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    // The choice still happens either way: being chosen is an event of its own, and
                    // the printed order chooses before the condition is read.
                    if (ctx.controlConditionMet(scc)) {
                        ctx.logChooseHeader(choosePrefix + " — you control " + scc + ": " + altText);
                        altAction.accept(ctx);
                    } else {
                        ctx.logChooseHeader(choosePrefix + " — " + baseText);
                        baseAction.accept(ctx, ts);
                    }
                };
            }
        }

        // --- "Deal it damage equal to [Self]'s power. If you discarded a Summon to pay this
        //      ability's cost, deal it double ... instead." (29-107C Seer (FFTA2)) ---
        Matcher seerM = FOLLOWUP_DAMAGE_SELF_POWER_DOUBLED_IF_SUMMON_DISCARD.matcher(followup);
        if (source != null && seerM.matches()
                && seerM.group("name").trim().equalsIgnoreCase(source.name())
                && seerM.group("name2").trim().equalsIgnoreCase(source.name())) {
            return ctx -> {
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // The source's power now, not its printed power: a boosted Seer hits harder.
                int power = ctx.powerOf(source);
                boolean doubled = ctx.lastDiscardedCostCardIsSummon();
                int damage = doubled ? power * 2 : power;
                ctx.logChooseHeader(choosePrefix + " — deal " + damage + " ("
                        + source.name() + "'s power" + (doubled ? ", doubled: Summon discarded" : "") + ")");
                if (damage <= 0) return;
                eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
            };
        }

        // --- "You may discard 1 Card Name X from your hand. If you do so, deal it N damage." ---
        // Checked against the full followup before the primary/secondary split.
        Matcher mayDiscardNamedM = FOLLOWUP_MAY_DISCARD_NAMED_DEAL_DAMAGE.matcher(followup);
        if (mayDiscardNamedM.matches()) {
            // Exactly one of the two is present — the pattern's alternation guarantees it.
            String discardName = mayDiscardNamedM.group("cardname") != null
                    ? mayDiscardNamedM.group("cardname").trim() : null;
            String discardType = mayDiscardNamedM.group("cardtype") != null
                    ? mayDiscardNamedM.group("cardtype").toLowerCase(java.util.Locale.ROOT)
                            .replaceAll("s$", "") : null;
            int    damage      = Integer.parseInt(mayDiscardNamedM.group("amount"));
            // 0 when the card prints no "If not" sentence, in which case declining does nothing.
            int    elseDamage  = mayDiscardNamedM.group("elseamount") != null
                    ? Integer.parseInt(mayDiscardNamedM.group("elseamount")) : 0;
            String discardLabel = discardName != null ? "Card Name " + discardName : "1 " + discardType;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — May discard " + discardLabel
                        + ", if so deal " + damage + " damage"
                        + (elseDamage > 0 ? ", if not deal " + elseDamage : ""));
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                Consumer<GameContext> ifDiscarded = ctx2 -> {
                    eachAtOnce(ctx2, ts, t -> ctx2.damageTarget(t, damage));
                };
                Consumer<GameContext> ifNot = ctx2 -> {
                    if (elseDamage <= 0) return;
                    eachAtOnce(ctx2, ts, t -> ctx2.damageTarget(t, elseDamage));
                };
                ctx.adviseOptionalDamage(ts, null, damage, elseDamage);
                if (discardName != null) ctx.mayDiscardCardNameFromHandOrElse(discardName, ifDiscarded, ifNot);
                else                     ctx.mayDiscardCardOfTypeFromHandOrElse(discardType, ifDiscarded, ifNot);
            };
        }

        // --- "Discard 1 card from your hand. If you do so, deal it N damage." (11-007R Zack) ---
        // Read off the full followup like the branch above, and beside it because they are the
        // same sentence with and without "you may". Neither can claim the other's text — that one
        // is anchored at "you may", this one at "discard" — so the order between them is free.
        Matcher discardDealM = FOLLOWUP_DISCARD_DEAL_DAMAGE.matcher(followup);
        if (discardDealM.matches()) {
            String discardType = discardDealM.group("cardtype")
                    .toLowerCase(Locale.ROOT).replaceAll("s$", "");
            int    damage      = Integer.parseInt(discardDealM.group("amount"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — discard 1 " + discardType
                        + ", if so deal " + damage + " damage");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // No target, no discard. The choose comes first in the printed order, so a board
                // with nothing to choose ends the ability there — and unlike the "you may"
                // spelling this discard cannot be declined, so demanding it here would cost a
                // card for an effect that has already fizzled.
                if (ts.isEmpty()) return;
                ctx.discardCardOfTypeFromHandThenIfDidSo(discardType, ctx2 -> {
                    eachAtOnce(ctx2, ts, t -> ctx2.damageTarget(t, damage));
                });
            };
        }

        // --- "You may discard 1 [type]. If you do so, dull it and Freeze it." (7-040C Yunalesca) ---
        // The card's own optionality, printed mid-ability: CardData's youMay flag is set only from
        // a leading "you may", so nothing above this honours it.
        Matcher mayDiscardTypeM = FOLLOWUP_MAY_DISCARD_TYPE_THEN.matcher(followup.trim());
        BiConsumer<GameContext, List<ForwardTarget>> discardBuys =
                mayDiscardTypeM.matches() ? parseTargetAction(mayDiscardTypeM.group("payoff"), 0) : null;
        if (discardBuys != null) {
            final String discardType = mayDiscardTypeM.group("cardtype")
                    .toLowerCase(java.util.Locale.ROOT).replaceAll("s$", "");
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — may discard 1 " + discardType
                        + ", if so " + mayDiscardTypeM.group("payoff"));
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (ts.isEmpty()) return;
                ctx.adviseOptionalHarm(ts);
                ctx.mayDiscardCardOfTypeFromHandOrElse(discardType, ctx2 -> discardBuys.accept(ctx2, ts), ctx2 -> {});
            };
        }


        // --- "You may search for 1 [Elem] [Type] and remove it from the game. If you do so, break
        //      the chosen Forwards. If not, deal N damage to the chosen Forwards." (29-117H Ark) ---
        // Also read off the full followup: after the split its first sentence reaches the generic
        // chain, where "remove it from the game" is taken as removing the chosen Forwards.
        Matcher maySearchRfgM = FOLLOWUP_MAY_SEARCH_RFG_THEN_ELSE.matcher(followup);
        if (maySearchRfgM.matches()) {
            BiConsumer<GameContext, List<ForwardTarget>> thenAction =
                    parseChosenTargetsAction(maySearchRfgM.group("thenact"));
            BiConsumer<GameContext, List<ForwardTarget>> elseAction =
                    parseChosenTargetsAction(maySearchRfgM.group("elseact"));
            // Both branches or nothing — resolving one and dropping the other is worse than
            // letting the text fall through to the generic chain.
            if (thenAction != null && elseAction != null) {
                String  searchElem  = maySearchRfgM.group("element");
                String  typeRaw     = maySearchRfgM.group("type");
                String  typeLower   = typeRaw.toLowerCase(java.util.Locale.ROOT);
                boolean wantFwd     = typeLower.startsWith("forward") || typeLower.startsWith("character");
                boolean wantBkp     = typeLower.startsWith("backup")  || typeLower.startsWith("character");
                boolean wantMon     = typeLower.startsWith("monster") || typeLower.startsWith("character");
                String  searchLabel = (searchElem != null ? searchElem + " " : "") + typeRaw;
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — May search/RFG 1 " + searchLabel
                            + ": if so \"" + maySearchRfgM.group("thenact")
                            + "\", if not \"" + maySearchRfgM.group("elseact") + "\"");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    // Declining and searching in vain are both "if not": the "if you do so" branch
                    // is taken only when a card was really found and removed.
                    ctx.adviseSearchUpgrade(ts, maySearchRfgM.group("thenact"), maySearchRfgM.group("elseact"),
                            c -> ((wantFwd && c.isForward()) || (wantBkp && c.isBackup()) || (wantMon && c.isMonster()))
                                    && (searchElem == null || c.containsElement(searchElem)));
                    boolean removed = ctx.promptYouMay(
                                    "Search for 1 " + searchLabel + " and remove it from the game?")
                            && ctx.searchDeckForCard(wantFwd, wantBkp, wantMon, false,
                                    -1, null, null, null, null, searchElem, null, null,
                                    "removedFromGame", 1, false, null);
                    if (removed) thenAction.accept(ctx, ts);
                    else         elseAction.accept(ctx, ts);
                };
            }
        }


        // =====================================================================================
        // Damage followups
        // =====================================================================================
        // --- "Deal them a total amount of damage equal to N multiplied by each <what>, split as you
        //      wish among the chosen Forwards." --- 15-012H Faris, 29-103H Setzer. The total is
        //      counted as the ability resolves and divided as "Divide N damage" is. Ahead of that
        //      branch, which does not run a secondary: Setzer's Break Zone removal is one, and it
        //      comes after the count.
        {
            Matcher totalM = FOLLOWUP_TOTAL_DAMAGE_MULTIPLIED_SPLIT.matcher(primaryFollowup.trim());
            DamageDivision split = totalM.matches() ? multipliedSplit(primaryFollowup) : null;
            if (split != null) {
                final String per = totalM.group("per");
                final String what = totalM.group("what").trim();
                final boolean fUnreduced = unreduced;
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — " + per + "×[" + what + "] damage, divided");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    dealDivided(ctx, ts, settledOrSettle(ctx, ts, split, ctx::targetCard), fUnreduced);
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- "Divide N damage" ---
        DamageDivision division = divideClause(followup, source);
        if (division != null)
        {
            final boolean fUnreduced = unreduced;
            return ctx -> {
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, null, null, null, false, false,
                        -1, null, -1, null,
                        true, false, false,
                        null, null, null, null, false, null, false);
                if (ts.isEmpty()) return;
                dealDivided(ctx, ts, settledOrSettle(ctx, ts, division,
                        t -> t.isP1() ? ctx.p1Forward(t.idx()) : ctx.p2Forward(t.idx())), fUnreduced);
            };
        }

        // --- "Draw N card(s). Then, until EOT, it loses M power for each card in your hand." ---
        // Read off the full followup, like the branches below it: the sentence split puts the draw
        // in the primary and the reduction in the secondary, and neither half means anything alone
        // — "it" in the second names the card the first sentence never chose. Order is the point,
        // so the two are resolved together rather than as a followup and a tail.
        Matcher drawThenHandM = FOLLOWUP_DRAW_THEN_POWER_REDUCE_FOR_EACH_HAND.matcher(followup);
        if (drawThenHandM.matches()) {
            int draws   = Integer.parseInt(drawThenHandM.group("draw"));
            int perCard = Integer.parseInt(drawThenHandM.group("amount"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Draw " + draws + ", then -" + perCard
                        + "x[your hand] until EOT");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // Drawn before the hand is counted, which is what "Draw 1 card. Then, … for each
                // card in your hand" says and what makes the draw worth another perCard of it.
                ctx.drawCards(draws);
                int n = ctx.yourHandSize();
                int reduction = perCard * n;
                ctx.logEntry("Effect: hand is " + n + " card(s) — reduce by " + reduction);
                EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
                eachAtOnce(ctx, ts, t -> ctx.reduceTarget(t, reduction, noTraits));
            };
        }

        // --- "Deal it N damage. If <cond>, deal it M damage instead." ---
        // Matched against the full followup before the primary/secondary split to avoid losing the condition.
        Matcher insteadM = FOLLOWUP_DAMAGE_INSTEAD.matcher(followup);
        if (insteadM.find()) {
            int    baseDmg   = Integer.parseInt(insteadM.group("base"));
            int    altDmg    = Integer.parseInt(insteadM.group("alt"));
            String condText  = insteadM.group("cond").trim();
            DamageInsteadCondition insteadCond = bindConditionToSource(parseDamageInsteadCondition(condText), source);
            // Sazh 1-013H's price, printed on each arm and charged once. Absorbed here rather than
            // left to the split -- this branch claims the whole followup, so a skip it swallowed
            // and did not charge would be silently dropped. It has to name the printing card:
            // matched but unnamed, the branch is declined and the text falls through unread.
            boolean skipNamesSource = damageInsteadSkipNamesSource(insteadM, source);
            boolean chargesSkip = skipNamesSource
                    && (insteadM.group("skipbefore") != null || insteadM.group("skipafter") != null);
            // The optional higher tier is checked first; an unreadable one declines the branch
            // rather than dropping it.
            String cond2Text = insteadM.group("cond2");
            DamageInsteadCondition cond2 = cond2Text != null ? bindConditionToSource(parseDamageInsteadCondition(cond2Text.trim()), source) : null;
            int alt2Dmg = cond2Text != null ? Integer.parseInt(insteadM.group("alt2")) : 0;
            boolean tier2Ok = cond2Text == null || cond2 != null;
            if (insteadCond != null && skipNamesSource && tier2Ok) {
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — Deal " + baseDmg + "/" + altDmg
                            + (cond2 != null ? "/" + alt2Dmg : "") + " damage (if " + condText
                            + (cond2 != null ? "; if " + cond2Text.trim() : "") + ")");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    ToIntFunction<ForwardTarget> amount = t -> {
                        if (cond2 != null && resolveInsteadDamage(ctx, t, cond2, 0, 1) == 1) return alt2Dmg;
                        return resolveInsteadDamage(ctx, t, insteadCond, baseDmg, altDmg);
                    };
                    eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, amount.applyAsInt(t)));
                    if (chargesSkip) ctx.sourceSkipsNextActivePhase(source);
                };
            }
        }

        // --- Two-tier attacker gate ("If N or more Forwards were attacking this turn, A. If M …, B instead.") ---
        // Jecht 14-108H. Read before every plain action branch below: both arms end in ordinary
        // followups ("return the chosen Forward to its owner's hand", "break the chosen Forward and
        // draw 1 card"), and an unanchored return or break matcher would claim one of them and drop
        // the thresholds along with the other arm.
        //
        // "instead" makes the higher tier a replacement, so the tiers are tested highest-first and
        // exactly one arm runs — or neither, when even the lower threshold is unmet.
        //
        // Matched against the whole followup, like the other branches whose text spans sentences:
        // the primary/secondary split would cut between the two tiers and hand each one to a chain
        // that reads it as an unconditional effect. It does not run {@code secondary} for the same
        // reason — the sentence that would have become the secondary is the upgrade arm.
        Matcher attackersM = FOLLOWUP_TIERED_ATTACKERS_THIS_TURN.matcher(followup.trim());
        if (attackersM.matches()) {
            int lowN  = Integer.parseInt(attackersM.group("n1"));
            int highN = Integer.parseInt(attackersM.group("n2"));
            // Both arms spell the target "the chosen Forward"; the action chain reads "it".
            String lowText  = attackersM.group("base").trim().replaceAll("(?i)\\bthe\\s+chosen\\s+Forward\\b", "it");
            String highText = attackersM.group("upgrade").trim().replaceAll("(?i)\\bthe\\s+chosen\\s+Forward\\b", "it");
            BiConsumer<GameContext, List<ForwardTarget>> lowAction  = parseTargetAction(lowText, xValue);
            BiConsumer<GameContext, List<ForwardTarget>> highAction = parseTargetAction(highText, xValue);
            if (lowAction != null && highAction != null) {
                return ctx -> {
                    // The choice is made before the header for the reason the EX Burst branch below
                    // gives: naming both readings up front describes the card doing something it is
                    // not about to do. The count is read before the selection so that a Forward the
                    // selection itself removes cannot change which arm was earned.
                    int attackers = ctx.forwardsAttackingThisTurnCount();
                    String arm = attackers >= highN ? highText : attackers >= lowN ? lowText : null;
                    ctx.logChooseHeader(choosePrefix + " — " + attackers + " Forward(s) attacked this turn: "
                            + (arm == null ? "below " + lowN + ", no effect" : arm));
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    // The Forward is chosen either way. The card says "choose 1 Forward" outright,
                    // ahead of both conditions, so an unmet threshold spends the choice and does
                    // nothing with it rather than skipping it.
                    if (attackers >= highN)     highAction.accept(ctx, ts);
                    else if (attackers >= lowN) lowAction.accept(ctx, ts);
                };
            }
        }

        // --- General EX Burst instead ("P. If [name] results from an EX Burst, A instead.") ---
        // Checked before the for-each and fixed-damage handlers so the condition isn't lost.
        // FOLLOWUP_DAMAGE_INSTEAD already covers fixed-damage EX burst cases above; this handles
        // the for-each damage and non-damage EX burst instead variants.
        Matcher exBurstM = FOLLOWUP_INSTEAD_EXBURST.matcher(followup);
        if (exBurstM.find()) {
            String primaryText = exBurstM.group("primary").trim();
            String altText     = exBurstM.group("alt").trim();
            BiConsumer<GameContext, List<ForwardTarget>> primaryAction =
                    parseTargetAction(primaryText, xValue);
            BiConsumer<GameContext, List<ForwardTarget>> altAction =
                    parseTargetAction(altText, xValue);
            if (primaryAction != null && altAction != null) {
                return ctx -> {
                    // Named after the branch is settled, not before it. Announcing both readings
                    // up front described the card doing something it was not about to do, and
                    // repeated what the "Resolving" line had already said a moment earlier.
                    boolean burst = ctx.isExBurst();
                    ctx.logChooseHeader(choosePrefix + " — " + (burst ? altText : primaryText));
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    (burst ? altAction : primaryAction).accept(ctx, ts);
                };
            }
        }

        // --- "If opponent has N cards or less…, [action1]. If no cards…, [action2] instead." ---
        // Two-tier hand condition — checked against the full followup before the dot-split.
        Matcher dblHandM = OPPONENT_HAND_DOUBLE_CONDITION_PATTERN.matcher(followup);
        if (dblHandM.matches()) {
            int    threshold  = Integer.parseInt(dblHandM.group("n"));
            String eff1Text   = dblHandM.group("effect1").trim();
            String eff2Text   = dblHandM.group("effect2").trim();
            BiConsumer<GameContext, List<ForwardTarget>> action1 = parseTargetAction(eff1Text, xValue);
            BiConsumer<GameContext, List<ForwardTarget>> action2 = parseTargetAction(eff2Text, xValue);
            if (action1 != null && action2 != null) {
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — hand condition (≤" + threshold + "/0)");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    int hs = ctx.opponentHandSize();
                    if (hs == 0)           action2.accept(ctx, ts);
                    else if (hs <= threshold) action1.accept(ctx, ts);
                };
            }
        }

        // --- "<base>. If <game-state condition>, <alt> instead." — the general upgrade ---
        // Behind every dedicated "instead" reader above, which keep their texts, and ahead of the
        // plain action branches below, which would claim the base and run the upgrade sentence as
        // a logged gap. Only for a secondary the split could not read. Ahead of the single hand
        // gate just below too, which reads only its own sentence and ran 9-026C's "If your
        // opponent has no cards …, break it instead" as that gap.
        if (secondaryUnread[0]) {
            Consumer<GameContext> upgrade = stateGatedInsteadUpgrade(
                    text.substring(0, m.start("followup")), primaryFollowup, secondaryText, source, xValue,
                    ctx -> {
                        ctx.logChooseHeader(choosePrefix);
                        selectTargets(ctx, maxCount, upTo,
                                opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                                costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    });
            if (upgrade != null) return upgrade;
        }

        // --- "If opponent has [no|N cards or less] cards in hand, [action]" as single followup ---
        Matcher handM = OPPONENT_HAND_CONDITION_PATTERN.matcher(primaryFollowup);
        if (handM.matches()) {
            String nStr      = handM.group("n");
            int    threshold = nStr != null ? Integer.parseInt(nStr) : 0;
            String effText   = handM.group("effect").trim();
            BiConsumer<GameContext, List<ForwardTarget>> action = parseTargetAction(effText, xValue);
            if (action != null) {
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — hand condition");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    int hs = ctx.opponentHandSize();
                    boolean condMet = (nStr != null) ? hs <= threshold : hs == 0;
                    if (condMet) action.accept(ctx, ts);
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- "<action on it>[,] and <effect of its own>." (11-055R Pandemonium) ---
        // Ahead of the plain action branches below for the same reason: they match with find() and
        // would read the first action alone. Both parts must read, or this declines.
        BiConsumer<GameContext, List<ForwardTarget>> andEffect =
                targetActionAndEffect(primaryFollowup, source, xValue);
        if (andEffect != null) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — " + primaryFollowup);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                andEffect.accept(ctx, ts);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Select 1 number and reveal the top card of your deck.
        //      If the revealed card is of the same cost as the selected number, break it." ---
        // "it" = the chosen Forward selected in the choose step, not the revealed card.
        // Checked against the full followup (not primaryFollowup) so the compound text isn't split.
        if (FOLLOWUP_SELECT_NUMBER_REVEAL_BREAK.matcher(followup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Select number + reveal, break if cost matches");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (ts.isEmpty()) return;
                ForwardTarget target = ts.get(0);
                ctx.adviseNumberUse(GameContext.NumberUse.COST_OF_OWN_DECK_TOP);
                int n = ctx.selectNumber(0, 11, "Select a number:");
                ctx.logEntry("Selected number: " + n);
                ctx.revealTopDeckCard(java.util.List.of(
                        new RevealClause(card -> card.cost() == n, null,
                                rCtx -> rCtx.breakTarget(target))), false);
            };
        }

        // --- "Remove the top card of your deck from the game. Deal it N damage for each CP required to play the removed card." ---
        Matcher rfpTopDeckPerCpM = FOLLOWUP_RFP_TOP_DECK_AND_DAMAGE_PER_CP.matcher(followup);
        if (rfpTopDeckPerCpM.find()) {
            int baseDmg = Integer.parseInt(rfpTopDeckPerCpM.group("base"));
            return ctx -> {
                int cpCost = ctx.removeTopCardOfDeckFromGameAndGetCost();
                int damage = baseDmg * cpCost;
                ctx.logChooseHeader(choosePrefix + " — Deal " + damage + " damage (RFP top of deck, " + baseDmg + "×CP=" + cpCost + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
            };
        }

        // --- "Remove the top card of your deck from the game. If the removed card is a Forward, break it. If not, deal it N damage." ---
        Matcher rfpTopDeckIfFwdM = FOLLOWUP_RFP_TOP_DECK_IF_FORWARD_BREAK_ELSE_DAMAGE.matcher(followup);
        if (rfpTopDeckIfFwdM.find()) {
            int dmg = Integer.parseInt(rfpTopDeckIfFwdM.group("dmg"));
            return ctx -> {
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (ctx.removeTopCardOfDeckFromGameIsForward()) {
                    ctx.logChooseHeader(choosePrefix + " — removed card is a Forward: break the chosen Forward");
                    eachAtOnce(ctx, ts, ctx::breakTarget);
                } else {
                    ctx.logChooseHeader(choosePrefix + " — removed card is not a Forward: deal the chosen Forward " + dmg + " damage");
                    eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, dmg));
                }
            };
        }

        // --- "Put the top card of your deck into the Break Zone. If the card put into the Break Zone is not a Forward, break the chosen Forward." ---
        // 28-091R Vorpal Bunny. Read off the whole followup, like the two branches above: after the
        // ". " split the mill loses the break it gates, and the break loses the condition in front
        // of it — which would break the chosen Forward every time.
        Matcher millIfNotTypeM = FOLLOWUP_MILL_TOP_DECK_IF_NOT_TYPE_BREAK_CHOSEN.matcher(followup);
        if (millIfNotTypeM.find()) {
            String milledType = cap(millIfNotTypeM.group("type"));
            return ctx -> {
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (!ctx.millTopDeckIsNotType(milledType)) return;
                ctx.logChooseHeader(choosePrefix + " — the milled card is not a " + milledType + ": break the chosen target");
                eachAtOnce(ctx, ts, ctx::breakTarget);
            };
        }

        // --- "Reveal the top N cards of your deck. Deal it M damage for each CP required to play the revealed cards. Add all the revealed cards to your hand." ---
        Matcher revealDmgPerCpM = FOLLOWUP_REVEAL_TOP_N_DAMAGE_PER_CP_ADD_ALL_TO_HAND.matcher(followup);
        if (revealDmgPerCpM.find()) {
            int revealCount = Integer.parseInt(revealDmgPerCpM.group("n"));
            int baseDmg     = Integer.parseInt(revealDmgPerCpM.group("base"));
            return ctx -> {
                int totalCp = ctx.revealTopNAndAddAllToHandGetTotalCP(revealCount);
                int damage  = baseDmg * totalCp;
                ctx.logChooseHeader(choosePrefix + " — Deal " + damage + " damage (reveal top " + revealCount + ", " + baseDmg + "×totalCP=" + totalCp + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
            };
        }

        // --- "Reveal the top N cards of your deck. For each Job [Job] revealed this way, deal it M damage. Then, place the revealed cards at the bottom of your deck in any order." ---
        Matcher revealJobDmgM = FOLLOWUP_REVEAL_TOP_N_JOB_DEAL_DMG_PLACE_BOTTOM.matcher(followup);
        if (revealJobDmgM.find()) {
            int    revealCount  = Integer.parseInt(revealJobDmgM.group("n"));
            String revealJob    = revealJobDmgM.group("job").trim();
            int    dmgPerMatch  = Integer.parseInt(revealJobDmgM.group("dmg"));
            return ctx -> {
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                int matchCount = ctx.revealTopNCountJobPlaceAllAtBottom(revealCount, revealJob);
                if (ts.isEmpty() || matchCount == 0) {
                    ctx.logChooseHeader(choosePrefix + " — 0 Job " + revealJob + " revealed, no damage");
                    return;
                }
                int totalDmg = matchCount * dmgPerMatch;
                ctx.logChooseHeader(choosePrefix + " — Deal " + totalDmg + " damage (" + matchCount + "×" + dmgPerMatch + " for Job " + revealJob + ")");
                eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, totalDmg));
            };
        }

        // --- "Reveal the top N cards of your deck. Shuffle the revealed cards and return them to the bottom of your deck. If you have a Job [Job] among them, deal it M damage." ---
        // 9-004C Ace. The flat twin of the branch above, and read off the whole followup for the
        // same reason: split at ". ", his reveal becomes an unreadable primary and his condition
        // lands in a secondary whose damage arms scan with find(), which reported a burn he only
        // owes when the reveal earns it.
        Matcher revealJobFlatM = FOLLOWUP_REVEAL_TOP_N_SHUFFLE_BOTTOM_IF_JOB_DAMAGE.matcher(followup);
        if (revealJobFlatM.find()) {
            int    revealCount = Integer.parseInt(revealJobFlatM.group("n"));
            String revealJob   = revealJobFlatM.group("job").trim();
            int    damage      = Integer.parseInt(revealJobFlatM.group("dmg"));
            return ctx -> {
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // The reveal happens whether or not a target was picked: it is an instruction of
                // its own, and the deck is disturbed either way. Only the damage is conditional.
                int matchCount = ctx.revealTopNCountJobPlaceAllAtBottom(revealCount, revealJob);
                if (ts.isEmpty() || matchCount == 0) {
                    ctx.logChooseHeader(choosePrefix + " — no Job " + revealJob + " revealed, no damage");
                    return;
                }
                // Flat, not scaled: "if you have a Job X among them" is satisfied once however
                // many turned up, which is what separates this from the per-match branch above.
                ctx.logChooseHeader(choosePrefix + " — Job " + revealJob + " revealed, deal "
                        + damage + " damage");
                eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
            };
        }

        // --- "Reveal the top N cards of your deck. Add 1 card among them to your hand and return the other cards to the bottom of your deck in any order. If you added a Forward to your hand, deal the chosen Forward damage equal to the power of the added Forward." ---
        // Read off the whole followup: the amount is the added card's power, so the reveal and the
        // burn are one clause and the ". " split would leave the burn pointing at nothing. This is
        // the only parser that reads it — LOOK_TOP_DECK_ADD_TO_HAND_REST_BOTTOM claims the middle
        // sentence over in parse()'s own chain, but it declines any rider it does not recognise
        // rather than reveal and drop the burn, and 23-064R Golem reaches here first anyway
        // because its text opens with the choose.
        Matcher revealAddBurnM = FOLLOWUP_REVEAL_ADD_TO_HAND_IF_FORWARD_DAMAGE_ADDED_POWER.matcher(followup);
        if (revealAddBurnM.matches()) {
            int     revealCount = Integer.parseInt(revealAddBurnM.group("n"));
            boolean reveal      = isRevealWording(revealAddBurnM.group("verb"));
            return ctx -> {
                // Chosen first, as the text reads: the Forward is picked before anything is
                // revealed, so a card that leaves the field in between is still the one burnt.
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ctx.lookAtTopDeck(new LookConfig(revealCount,
                        LookConfig.LookAction.ADD_TO_HAND_REST_BOTTOM, null, null, reveal));
                CardData added = ctx.cardAddedToHandByLook();
                if (added == null || !added.isForward()) {
                    ctx.logChooseHeader(choosePrefix + " — no Forward added to hand, no damage");
                    return;
                }
                // The printed power of the card in hand. It is not on the field, so there is no
                // board state to read it from and nothing can be buffing it.
                int dmg = added.power();
                ctx.logChooseHeader(choosePrefix + " — Deal " + dmg + " damage (power of the added "
                        + added.name() + ")");
                eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, dmg));
            };
        }

        // --- "Deal it N damage for each card you discarded to cast [Self]." (26-073C Dyne) ---
        // Must be checked before FOLLOWUP_DAMAGE_FOR_EACH, which matches the flat N and drops the
        // multiplier. Needs the source card: the count is owner-checked, so an effect that puts
        // Dyne onto the field without paying for it deals nothing rather than billing the
        // opponent for whatever the previous cast discarded.
        Matcher dmgPerDiscardM = FOLLOWUP_DAMAGE_FOR_EACH_DISCARDED_TO_CAST.matcher(primaryFollowup);
        if (dmgPerDiscardM.find() && source != null) {
            int perUnit = Integer.parseInt(dmgPerDiscardM.group("perunit"));
            return ctx -> {
                int discards = ctx.cardsDiscardedToCast(source);
                int damage   = perUnit * discards;
                ctx.logChooseHeader(choosePrefix + " - " + perUnit + " damage x" + discards
                        + " card(s) discarded to cast " + source.name() + " = " + damage + " damage");
                if (damage <= 0) {
                    ctx.logEntry("No cards were discarded to cast " + source.name()
                            + " - no damage to deal");
                    ctx.markEffectFizzled();
                    return;
                }
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Deal it N damage for each CP required to cast the discarded card." (17-098R Cissnei) ---
        // Beside the branch above and ahead of FOLLOWUP_DAMAGE_FOR_EACH for the same reason: the flat
        // damage branch took "Deal it 1000 damage" and dropped the multiplier. The discard is the
        // effect's own ("discard 1 card. When you do so, choose …"), so lastDiscardedCard(). The
        // choice happens whatever the product, since the text chooses first.
        if (FOLLOWUP_DAMAGE_PER_CP_OF_DISCARDED.matcher(primaryFollowup.trim()).matches()) {
            Matcher perCpM = FOLLOWUP_DAMAGE_PER_CP_OF_DISCARDED.matcher(primaryFollowup.trim());
            perCpM.matches();
            int perCp = Integer.parseInt(perCpM.group("perunit"));
            return ctx -> {
                CardData discarded = ctx.lastDiscardedCard();
                int damage = discarded != null ? perCp * discarded.cost() : 0;
                ctx.logChooseHeader(choosePrefix + " — " + perCp + " damage x "
                        + (discarded != null ? discarded.cost() + " CP (" + discarded.name() + ")" : "no discarded card")
                        + " = " + damage + " damage");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (damage > 0) {
                    eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Deal it N damage for each CP required to cast it." (12-059C Kujata) ---
        // The same shape scaled by the chosen card's own cost, and ahead of the flat damage branch
        // for the same reason: that one took "Deal it 2000 damage" and dropped the multiplier.
        Matcher perCpOfChosenM = FOLLOWUP_DAMAGE_PER_CP_OF_CHOSEN.matcher(primaryFollowup.trim());
        if (perCpOfChosenM.matches()) {
            int perCp = Integer.parseInt(perCpOfChosenM.group("perunit"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — " + perCp + " damage for each CP required to cast it");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                Consumer<ForwardTarget> hit = t -> {
                    CardData card = ctx.targetCard(t);
                    if (card != null) ctx.damageTarget(t, perCp * card.cost());
                };
                eachAtOnce(ctx, ts, hit);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Deal it N damage for each [Name] Counter placed on [card]." (counter-scaled xValue) ---
        // Must be checked before FOLLOWUP_DAMAGE_FOR_EACH, which would match on the flat N and drop the for-each.
        Matcher dmgForEachCounterM = FOLLOWUP_DAMAGE_FOR_EACH_COUNTER.matcher(primaryFollowup);
        if (dmgForEachCounterM.find()) {
            int perUnit = Integer.parseInt(dmgForEachCounterM.group("perunit"));
            String counterName = dmgForEachCounterM.group("counterName").trim();
            return ctx -> {
                int damage = perUnit * xValue;
                ctx.logChooseHeader(choosePrefix + " — " + perUnit + " damage ×" + xValue + " " + counterName + " Counter(s) = " + damage + " damage");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Deal it N damage for each [source]" followup ---
        Matcher forEachM = FOLLOWUP_DAMAGE_FOR_EACH.matcher(primaryFollowup);
        if (forEachM.find()) {
            int    baseDmg        = Integer.parseInt(forEachM.group("base"));
            String perStr         = forEachM.group("per");
            int    perDmg         = perStr != null ? Integer.parseInt(perStr) : 0;
            boolean subtract      = "minus".equalsIgnoreCase(forEachM.group("op"));
            // "for every N" counts groups of N, rounding down; "for each" is group size 1.
            int    groupSize      = forEachM.group("group") != null ? Integer.parseInt(forEachM.group("group")) : 1;
            boolean srcSelfDmg    = forEachM.group("selfdmg")  != null;
            String  srcJobBracket = forEachM.group("jobbname") != null ? forEachM.group("jobbname").trim() : null;
            String  srcJobWritten = forEachM.group("jobwname") != null ? forEachM.group("jobwname").trim() : null;
            String  srcJobWType   = forEachM.group("jobwtype") != null ? forEachM.group("jobwtype").trim() : null;
            String  srcJobUnion   = forEachM.group("jobuname")    != null ? forEachM.group("jobuname").trim() : null;
            String  srcJobUElem   = forEachM.group("jobuelement") != null ? forEachM.group("jobuelement").toLowerCase(java.util.Locale.ROOT) : null;
            String  srcJobUType   = forEachM.group("jobutype")    != null ? forEachM.group("jobutype")    : null;
            String  srcJobCJob    = forEachM.group("jobcname") != null ? forEachM.group("jobcname").trim() : null;
            String  srcJobCCard   = forEachM.group("jobccard") != null ? forEachM.group("jobccard").trim() : null;
            String  srcJobZJob    = forEachM.group("jobzname") != null ? forEachM.group("jobzname").trim() : null;
            String  srcJobZCard   = forEachM.group("jobzcard") != null ? forEachM.group("jobzcard").trim() : null;
            String  srcJobXJob    = forEachM.group("jobxname") != null ? forEachM.group("jobxname").trim() : null;
            String  srcJobXExcl   = forEachM.group("jobxexcl") != null ? forEachM.group("jobxexcl").trim() : null;
            String  srcJobRJob    = forEachM.group("jobrname") != null ? forEachM.group("jobrname").trim() : null;
            String  srcCharType   = forEachM.group("chartype");
            String  srcCategory   = srcCharType != null && forEachM.group("category") != null ? forEachM.group("category").trim() : null;
            String  srcElement    = srcCharType != null && forEachM.group("element")  != null ? forEachM.group("element").toLowerCase(java.util.Locale.ROOT) : null;
            int     srcCostFilter = srcCharType != null && forEachM.group("costfilter") != null ? Integer.parseInt(forEachM.group("costfilter")) : -1;
            String  srcBzName     = forEachM.group("bzname")   != null ? forEachM.group("bzname").trim()   : null;
            String  srcBzType     = forEachM.group("bztype")   != null ? forEachM.group("bztype").trim()   : null;
            boolean srcOppHand    = forEachM.group("opphand")   != null;
            boolean srcOwnHand    = forEachM.group("ownhand")   != null;
            boolean srcCrystal    = forEachM.group("crystal")   != null;
            String  srcCostRfg    = forEachM.group("costrfgtype");
            String  srcCostCp     = forEachM.group("costcp");
            boolean srcCpDiffElem = forEachM.group("cpDiffElem") != null;
            String  srcDiffElemType = forEachM.group("diffelemtype");
            boolean diffFwd = srcDiffElemType != null && srcDiffElemType.matches("(?i)Forwards?|Characters?");
            boolean diffBkp = srcDiffElemType != null && srcDiffElemType.matches("(?i)Backups?|Characters?");
            boolean diffMon = srcDiffElemType != null && srcDiffElemType.matches("(?i)Monsters?|Characters?");
            String  srcEntType    = forEachM.group("enttype");
            String  srcEntCat     = srcEntType != null && forEachM.group("entcategory") != null ? forEachM.group("entcategory").trim() : null;
            boolean entFwd = srcEntType != null && srcEntType.matches("(?i)Forwards?|Characters?");
            boolean entBkp = srcEntType != null && srcEntType.matches("(?i)Backups?|Characters?");
            boolean entMon = srcEntType != null && srcEntType.matches("(?i)Monsters?|Characters?");
            int     countCap  = forEachM.group("cap") != null ? Integer.parseInt(forEachM.group("cap")) : Integer.MAX_VALUE;
            // if none of the above → xpaid
            boolean charFwd = srcCharType != null && (srcCharType.equalsIgnoreCase("forward")   || srcCharType.equalsIgnoreCase("forwards")   || srcCharType.equalsIgnoreCase("character") || srcCharType.equalsIgnoreCase("characters"));
            boolean charBkp = srcCharType != null && (srcCharType.equalsIgnoreCase("backup")    || srcCharType.equalsIgnoreCase("backups")    || srcCharType.equalsIgnoreCase("character") || srcCharType.equalsIgnoreCase("characters"));
            boolean charMon = srcCharType != null && (srcCharType.equalsIgnoreCase("monster")   || srcCharType.equalsIgnoreCase("monsters")   || srcCharType.equalsIgnoreCase("character") || srcCharType.equalsIgnoreCase("characters"));
            // Break Zone type counts use the printed type; "Characters" spans Forward/Backup/Monster.
            // "card" is not a type at all — it counts the whole zone, so it takes the unfiltered
            // count rather than asking for every type by name.
            boolean bzAll   = srcBzType != null && srcBzType.matches("(?i)Cards?");
            boolean bzChar  = srcBzType != null && srcBzType.matches("(?i)Characters?");
            boolean bzFwd   = srcBzType != null && (bzChar || srcBzType.matches("(?i)Forwards?"));
            boolean bzBkp   = srcBzType != null && (bzChar || srcBzType.matches("(?i)Backups?"));
            boolean bzMon   = srcBzType != null && (bzChar || srcBzType.matches("(?i)Monsters?"));
            boolean bzSmn   = srcBzType != null && srcBzType.matches("(?i)Summons?");
            // Element half of the union source: which card types its type noun spans.
            boolean unionFwd = srcJobUType != null && srcJobUType.matches("(?i)Forwards?|Characters?");
            boolean unionBkp = srcJobUType != null && srcJobUType.matches("(?i)Backups?|Characters?");
            boolean unionMon = srcJobUType != null && srcJobUType.matches("(?i)Monsters?|Characters?");
            String sourceLabel;
            // Seat-neutral: "damage you have received" is the controller's, and the AI plays
            // these cards too. The old "P1 damage" label was honest about the bug beside it.
            if      (srcSelfDmg)           sourceLabel = "damage you have received";
            else if (srcJobBracket != null) sourceLabel = "[Job (" + srcJobBracket + ")] you control";
            else if (srcJobUnion   != null) sourceLabel = "Job " + srcJobUnion + " or " + forEachM.group("jobuelement") + " " + srcJobUType + " you control";
            else if (srcJobCJob    != null) sourceLabel = "Job " + srcJobCJob + " or Card Name " + srcJobCCard + " you control";
            else if (srcJobZJob    != null) sourceLabel = "Job " + srcJobZJob + " or Card Name " + srcJobZCard + " in BZ";
            else if (srcJobXJob    != null) sourceLabel = "Job " + srcJobXJob + " (excl. " + srcJobXExcl + ") you control";
            else if (srcJobRJob    != null) sourceLabel = "Job " + srcJobRJob + " in BZ or RFP";
            else if (srcJobWritten != null) sourceLabel = "Job " + srcJobWritten + (srcJobWType != null ? " " + srcJobWType : "") + " you control";
            else if (srcCharType   != null) sourceLabel = (srcCategory != null ? "Category " + srcCategory + " " : "") + (srcElement != null ? srcElement + " " : "") + srcCharType + (srcCostFilter != -1 ? " of cost " + srcCostFilter : "") + " you control";
            else if (srcBzName     != null) sourceLabel = "Card Name " + srcBzName + " in BZ";
            else if (srcBzType     != null) sourceLabel = srcBzType + " in BZ";
            else if (srcOppHand)           sourceLabel = "opponent hand";
            else if (srcOwnHand)           sourceLabel = "your hand";
            else if (srcCrystal)           sourceLabel = "《C》 you have";
            else if (srcCostRfg    != null) sourceLabel = srcCostRfg + " removed by this ability's cost";
            else if (srcCostCp     != null) sourceLabel = "CP required to cast the " + srcCostCp + " card";
            else if (srcCpDiffElem)        sourceLabel = "CP of a different Element paid to cast";
            else if (srcDiffElemType != null) sourceLabel = "different Element among " + srcDiffElemType + " you control";
            else if (srcEntType    != null) sourceLabel = (srcEntCat != null ? "Category " + srcEntCat + " " : "") + srcEntType + " entered your field this turn";
            else                            sourceLabel = "X CP paid";
            if (countCap != Integer.MAX_VALUE) sourceLabel += ", up to " + countCap;
            String op = subtract ? " - " : " + ";
            String unitLabel = groupSize > 1 ? "every " + groupSize + " " + sourceLabel : sourceLabel;
            String logLabel = perDmg > 0
                    ? baseDmg + op + perDmg + "×[" + unitLabel + "]"
                    : baseDmg + "×[" + unitLabel + "]";
            return ctx -> {
                int n;
                if      (srcSelfDmg)           n = ctx.selfDamageCount();
                else if (srcJobBracket != null) n = ctx.countSelfFieldCards(true, true, true, srcJobBracket, null);
                // The three union sources all count distinct cards, not matches: one card can
                // satisfy both halves (a Fire Warrior of Light; a card named Dragoon that was
                // granted the Job Dragoon), so each asks for the overlap and subtracts it rather
                // than summing the two counts. Every term goes through the same filter chain,
                // which is what makes the subtraction exact.
                else if (srcJobUnion   != null) {
                    int jobN  = ctx.countSelfFieldCards(true, true, true, srcJobUnion, null);
                    int elemN = ctx.countSelfFieldCards(unionFwd, unionBkp, unionMon, null, null, null, srcJobUElem, -1);
                    int bothN = ctx.countSelfFieldCards(unionFwd, unionBkp, unionMon, srcJobUnion, null, null, srcJobUElem, -1);
                    n = jobN + elemN - bothN;
                }
                else if (srcJobCJob    != null) {
                    int jobN  = ctx.countSelfFieldCards(true, true, true, srcJobCJob, null);
                    int nameN = ctx.countSelfFieldCards(true, true, true, null, srcJobCCard);
                    int bothN = ctx.countSelfFieldCards(true, true, true, srcJobCJob, srcJobCCard);
                    n = jobN + nameN - bothN;
                }
                else if (srcJobZJob    != null) {
                    int jobN  = ctx.countSelfBreakZoneCards(null, srcJobZJob);
                    int nameN = ctx.countSelfBreakZoneCards(srcJobZCard, null);
                    int bothN = ctx.countSelfBreakZoneCards(srcJobZCard, srcJobZJob);
                    n = jobN + nameN - bothN;
                }
                // "other than <name>" is a subtraction of the same shape: drop the cards that
                // carry both the job and the excluded name. It excludes every copy of that name,
                // not just the ability's source, which is what the printed text says.
                else if (srcJobXJob    != null)
                    n = ctx.countSelfFieldCards(true, true, true, srcJobXJob, null)
                      - ctx.countSelfFieldCards(true, true, true, srcJobXJob, srcJobXExcl);
                // The Break Zone and the removed-from-game zone are disjoint — a card is in one or
                // the other — so this union needs no overlap term, unlike the three above.
                else if (srcJobRJob    != null) n = ctx.countSelfBreakZoneAndRfgCards(null, srcJobRJob);
                else if (srcJobWritten != null) {
                    boolean jwFwd = srcJobWType == null || srcJobWType.matches("(?i)Forwards?");
                    boolean jwBkp = srcJobWType == null || srcJobWType.matches("(?i)Backups?");
                    boolean jwMon = srcJobWType == null || srcJobWType.matches("(?i)Monsters?");
                    n = ctx.countSelfFieldCards(jwFwd, jwBkp, jwMon, srcJobWritten, null);
                }
                else if (srcCharType   != null) n = ctx.countSelfFieldCards(charFwd, charBkp, charMon, null, null, srcCategory, srcElement, srcCostFilter);
                else if (srcBzName     != null) n = ctx.countSelfBreakZoneCards(srcBzName, null);
                else if (srcBzType     != null) n = bzAll ? ctx.countSelfBreakZoneCards(null, null)
                                                          : ctx.countSelfBreakZoneCardsByType(bzFwd, bzBkp, bzMon, bzSmn);
                else if (srcOppHand)           n = ctx.opponentHandSize();
                else if (srcOwnHand)           n = ctx.yourHandSize();
                else if (srcCrystal)           n = ctx.crystalCount();
                else if (srcCostRfg    != null) n = (int) ctx.cardsRemovedByThisAbilitysCost().stream()
                        .filter(c -> srcCostRfg.equalsIgnoreCase("card") || srcCostRfg.equalsIgnoreCase(c.type())
                                || srcCostRfg.equalsIgnoreCase("Character") && !c.isSummon()).count();
                else if ("removed".equalsIgnoreCase(srcCostCp))
                    n = ctx.cardsRemovedByThisAbilitysCost().stream().mapToInt(CardData::cost).sum();
                else if (srcCostCp     != null) {
                    CardData discarded = ctx.lastDiscardedCostCard();
                    n = discarded == null ? 0 : discarded.cost();
                }
                else if (srcCpDiffElem)        n = ctx.castPaymentDistinctElements();
                else if (srcDiffElemType != null) n = ctx.selfDistinctElementCount(diffFwd, diffBkp, diffMon);
                else if (srcEntType    != null) n = ctx.countSelfCharactersEnteredThisTurn(entFwd, entBkp, entMon, srcEntCat);
                else                            n = xValue;
                n = Math.min(n, countCap);
                int units = n / groupSize;
                int damage = perDmg > 0
                        ? (subtract ? Math.max(0, baseDmg - perDmg * units) : baseDmg + perDmg * units)
                        : baseDmg * units;
                String countNote = groupSize > 1 ? ", n=" + n + "→" + units : ", n=" + n;
                ctx.logChooseHeader(choosePrefix + " — Deal " + damage + " damage (" + logLabel + countNote + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Damage + Dull followup: the damage first, then the dull for whatever it left ---
        Matcher dmgDullM = FOLLOWUP_DAMAGE_AND_DULL.matcher(primaryFollowup.trim());
        if (dmgDullM.matches()) {
            int damage = Integer.parseInt(dmgDullM.group("amount"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Deal " + damage + " damage & Dull");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // By card, not slot: a Forward the damage broke leaves its slot to a neighbour.
                List<CardData> hit = new ArrayList<>();
                for (ForwardTarget t : ts) hit.add(ctx.targetCard(t));
                eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
                for (CardData c : hit) {
                    ForwardTarget now = c == null ? null : ctx.fieldSlotOf(c);
                    if (now != null) ctx.dullTarget(now);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Dull + Damage followup ---
        Matcher dullDmgM = FOLLOWUP_DULL_AND_DAMAGE.matcher(primaryFollowup);
        if (dullDmgM.find()) {
            int damage = Integer.parseInt(dullDmgM.group("amount"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Dull & Deal " + damage + " damage");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, t -> { ctx.dullTarget(t); ctx.damageTarget(t, damage); });
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "If your opponent controls N or more Forwards, deal it X damage" followup ---
        Matcher oppFwdCondM = FOLLOWUP_IF_OPPONENT_CONTROLS_FORWARDS_DAMAGE.matcher(primaryFollowup);
        if (oppFwdCondM.matches()) {
            int minCount = Integer.parseInt(oppFwdCondM.group("count"));
            int damage   = Integer.parseInt(oppFwdCondM.group("amount"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — If opponent controls ≥" + minCount + " Forwards, deal " + damage + " damage");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (ctx.opponentForwardCount() >= minCount) {
                    eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "If you control N or more [Element] [Type], deal it X damage" followup ---
        Matcher selfFieldCondM = FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_DAMAGE.matcher(primaryFollowup);
        if (selfFieldCondM.matches()) {
            Predicate<GameContext> dmgGate = selfControlsGate(selfFieldCondM);
            if (dmgGate != null) {
                final int    damage = Integer.parseInt(selfFieldCondM.group("amount"));
                final String label  = selfControlsGateLabel(selfFieldCondM) + ", deal " + damage + " damage";
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — " + label);
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    if (dmgGate.test(ctx)) {
                        eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
                    }
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- "If you control N or more [Element] [Type], <action> it/them" followup ---
        // Must precede the plain action handlers below: those scan for their verb with find(), so
        // they would match straight through this condition and apply the action unconditionally.
        Matcher selfFieldActionM = FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_ACTION.matcher(primaryFollowup);
        if (selfFieldActionM.matches()) {
            String actionText = selfFieldActionM.group("action").trim();
            BiConsumer<GameContext, List<ForwardTarget>> condAction =
                    parseTargetAction(actionText, xValue);
            // Both halves have to be understood before either is claimed: the gate's pool and the
            // action it gates. A readable gate over an unreadable action, or the reverse, leaves
            // the sentence to the guard below rather than applying the half that did parse.
            Predicate<GameContext> gate = selfControlsGate(selfFieldActionM);
            if (condAction != null && gate != null) {
                final String label = selfControlsGateLabel(selfFieldActionM) + ", " + actionText;
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — " + label);
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    if (gate.test(ctx))
                        condAction.accept(ctx, ts);
                    else
                        ctx.logEntry("Condition not met — " + actionText + " skipped");
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- "If its cost ≤ the number of <count phrase> you control, <action> it" followup ---
        // Here for the same reason as its two neighbours, and it was costing more than either: the
        // plain action handlers below scan with find(), so every one of the eleven abilities
        // printing this gate was taking its verb out of the middle of the sentence and running it
        // with the cost condition dropped. 21-090R Cloud, 22-078C Sice, 25-078H Seven, 28-095L
        // Lumina, 29-077C Aranea and 12-124L Thancred each broke a Forward of any cost at all.
        //
        // Unlike those two, this gate asks about the card that was chosen rather than about the
        // board, so it is tested per target: choose several and only the ones inside the budget
        // are acted on. No printing chooses more than one today, so nothing in the corpus can tell
        // the difference — but resolving it once for the whole list would be reading it as the
        // board-state gate above, which it is not.
        Matcher costLeActionM = FOLLOWUP_COST_LE_FIELD_COUNT_ACTION.matcher(primaryFollowup.trim());
        if (costLeActionM.matches()) {
            String gateElement  = costLeActionM.group("element");
            String gateCategory = costLeActionM.group("category");
            String gateJob      = costLeActionM.group("job") != null
                    ? costLeActionM.group("job").trim() : null;
            String gateName     = costLeActionM.group("jobname") != null
                    ? costLeActionM.group("jobname").trim() : null;
            String gateType     = costLeActionM.group("type");
            String gateType2    = costLeActionM.group("type2");
            String payoffText   = costLeActionM.group("payoff").trim();
            BiConsumer<GameContext, List<ForwardTarget>> payoff = parseTargetAction(payoffText, xValue);
            // Both halves understood before either is claimed, as the branch above requires.
            //
            // An unreadable payoff falls through: that is what lets "play it onto your field"
            // (7-087R Exdeath) reach its own branch further down, and what keeps a payoff nobody
            // has taught this vocabulary from resolving as a silent no-op.
            //
            // An unreadable count over a readable payoff must not fall through. Every payoff
            // branch below scans with find() and would take the verb out of this sentence with
            // the cost condition dropped — 11-107C Izayoi bounced a Forward of any cost exactly
            // that way while his union was refused here. It is answered as unread instead.
            if (payoff != null && costGateUnreadable(costLeActionM)) {
                Consumer<GameContext> unread = new UnreadFollowup(followup);
                return secondary == null ? unread : unread.andThen(secondary);
            }
            if (payoff != null) {
                ToIntFunction<GameContext> gateCount = costGateCount(costLeActionM);
                final String countLabel = costLeActionM.group("damage") != null ? "damage received"
                        : (gateElement != null ? gateElement + " " : "")
                        + (gateCategory != null ? "Category " + gateCategory + " " : "")
                        + (gateJob != null ? "Job " + gateJob + " " : "")
                        + (gateName != null ? "or Card Name " + gateName + " " : "")
                        + (gateType != null ? gateType : "Characters")
                        + (gateType2 != null ? " and/or " + gateType2 : "") + " controlled";
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — " + payoffText + " if cost ≤ " + countLabel);
                    // Counted ahead of the choice so the AI can be told what the payoff will reach.
                    // Choosing moves nothing, so it is the number the payoff is tested on below.
                    int allowed = gateCount.applyAsInt(ctx);
                    List<ForwardTarget> ts = selectWithinCostCeiling(ctx, allowed, () -> selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard));
                    List<ForwardTarget> within = new ArrayList<>();
                    for (ForwardTarget t : ts) {
                        CardData card = chosenTargetCard(ctx, t);
                        if (card == null) {
                            // Skipped, not admitted. A gate that cannot read the cost it is testing
                            // has no business letting the payoff through — that is the fail-open
                            // this whole branch exists to close.
                            ctx.logEntry("Effect: cannot read the chosen card's cost — "
                                    + payoffText + " skipped");
                            continue;
                        }
                        if (card.cost() <= allowed) within.add(t);
                        else ctx.logEntry("Effect: " + card.name() + " costs " + card.cost()
                                + ", only " + allowed + " " + countLabel + " — " + payoffText + " skipped");
                    }
                    if (!within.isEmpty()) payoff.accept(ctx, within);
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- "If there are/you have N different Elements among <pool>, <action> it/them" followup ---
        // The same gate counted by Element spread rather than by card, and here for the same
        // reason its sibling is: the plain action handlers below scan with find() and would take
        // the verb out of the middle of this sentence. 23-047H Tyro was adding the chosen card to
        // hand and 14-023L Gilgamesh dulling and freezing, both regardless of the spread.
        Matcher distinctElemM = FOLLOWUP_IF_DISTINCT_ELEMENTS_ACTION.matcher(primaryFollowup);
        if (distinctElemM.matches()) {
            String distinctActionText = distinctElemM.group("action").trim();
            BiConsumer<GameContext, List<ForwardTarget>> distinctAction =
                    parseTargetAction(distinctActionText, xValue);
            if (distinctAction != null) {
                Predicate<GameContext> distinctGate = distinctElementsGate(distinctElemM);
                final String label = distinctElementsGateLabel(distinctElemM) + ", " + distinctActionText;
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — " + label);
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    if (distinctGate.test(ctx))
                        distinctAction.accept(ctx, ts);
                    else
                        ctx.logEntry("Condition not met — " + distinctActionText + " skipped");
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // Fail closed on any "If you control N or more …" or "If there are N different Elements …"
        // followup none of the branches above could read. Everything below scans primaryFollowup
        // with find(), so letting one through does not leave it unhandled — it hands the gated
        // verb to a handler that applies it with no condition in front of it, which is strictly
        // stronger than the printed card. That is the defect those branches exist to fix, and it
        // is not an acceptable fallback; the three cast-payment gates above give up the whole text
        // for the same reason.
        //
        // No printing reaches here today: every gate in the corpus is readable and every action
        // they guard is in parseTargetAction's vocabulary. The stop is for the next wording, which
        // will otherwise arrive as an ability that quietly does more than it says.
        //
        // 25-064C Dyne is the one shape allowed past: its mutual-power exchange reads this gate
        // for itself further down the chain, because the source-name check that identifies it has
        // to sit inside the same pattern as the gate.
        if (FOLLOWUP_IF_SELF_CONTROLS_GATE.matcher(primaryFollowup).find()
                && !FOLLOWUP_MUTUAL_POWER_DAMAGE.matcher(primaryFollowup).find())
            return null;

        // --- Split effect: [action A] the first [type] … and [action B] the other ---
        Matcher foM = FOLLOWUP_FIRST_AND_OTHER.matcher(primaryFollowup);
        if (foM.find()) {
            final String firstpfx    = foM.group("firstpfx").trim();
            final String firstsfx    = foM.group("firstsfx").trim().toLowerCase();
            final String othereffect = foM.group("othereffect").trim().toLowerCase();
            Matcher dmgAmt = Pattern.compile("(?i)deal\\s+(?<n>\\d+)\\s+damage").matcher(firstpfx);
            final int firstDamage = dmgAmt.find() ? Integer.parseInt(dmgAmt.group("n")) : 0;
            final boolean helpsOther = helpsTheOther(primaryFollowup);
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — " + firstpfx + " first; " + othereffect + " other");
                if (helpsOther) ctx.setAiHelpsSecondPick(true);
                List<ForwardTarget> ts;
                try {
                    ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                } finally {
                    if (helpsOther) ctx.setAiHelpsSecondPick(false);
                }
                // The other is held by identity: acting on the first can take it off the field and
                // shift the slots behind it, leaving the other's index pointing elsewhere.
                CardData otherCard = ts.size() > 1 ? ctx.targetCard(ts.get(1)) : null;
                if (!ts.isEmpty()) {
                    ForwardTarget first = ts.get(0);
                    if      (firstsfx.contains("from the game"))  ctx.removeTargetFromGame(first);
                    else if (firstsfx.contains("to its owner")) {
                        if (first.zone() == ForwardTarget.CardZone.FORWARD) {
                            if (first.isP1()) ctx.returnP1ForwardToHand(first.idx());
                            else              ctx.returnP2ForwardToHand(first.idx());
                        }
                    }
                    else if (firstDamage > 0)                          ctx.damageTarget(first, firstDamage);
                    else if (firstpfx.equalsIgnoreCase("dull"))        ctx.dullTarget(first);
                    else if (firstpfx.equalsIgnoreCase("break"))       ctx.breakTarget(first);
                    else if (firstpfx.equalsIgnoreCase("freeze"))      ctx.freezeTarget(first);
                    else if (firstpfx.equalsIgnoreCase("activate"))    ctx.activateTarget(first);
                }
                ForwardTarget other = otherCard != null ? ctx.locateOnField(otherCard) : null;
                if (other != null) {
                    if      (othereffect.contains("freeze") && othereffect.contains("dull")) ctx.dullAndFreezeTarget(other);
                    else if (othereffect.equals("activate"))                                  ctx.activateTarget(other);
                    else if (othereffect.equals("break"))                                     ctx.breakTarget(other);
                    else if (othereffect.equals("dull"))                                      ctx.dullTarget(other);
                    else if (othereffect.equals("freeze"))                                    ctx.freezeTarget(other);
                    else if (othereffect.contains("from the game"))                           ctx.removeTargetFromGame(other);
                    else if (othereffect.contains("to its owner")) {
                        if (other.zone() == ForwardTarget.CardZone.FORWARD) {
                            if (other.isP1()) ctx.returnP1ForwardToHand(other.idx());
                            else              ctx.returnP2ForwardToHand(other.idx());
                        }
                    }
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Damage to the chosen Forward plus a splash over the opponent's other Forwards ---
        // Must precede the plain damage branch below, which find()s the first clause and drops the
        // splash; see the note on the pattern.
        Matcher splashM = FOLLOWUP_DAMAGE_AND_SPLASH_OTHER_OPP_FORWARDS.matcher(strippedPrimaryFollowup.trim());
        if (splashM.matches()) {
            int damage = Integer.parseInt(splashM.group("amount"));
            int splash = Integer.parseInt(splashM.group("splash"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Deal " + damage + " damage, and " + splash
                        + " damage to the opponent's other Forwards");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (ts.isEmpty()) { if (secondary != null) secondary.accept(ctx); return; }

                // "The other Forwards" is settled before any damage is dealt, and held as cards
                // rather than indices: the blow below can break the chosen Forward, which renumbers
                // the row every later index would be read against.
                boolean oppIsP1 = !ctx.isP1();
                List<CardData> chosen = new ArrayList<>();
                for (ForwardTarget t : ts)
                    if (t.zone() == ForwardTarget.CardZone.FORWARD)
                        chosen.add(t.isP1() ? ctx.p1Forward(t.idx()) : ctx.p2Forward(t.idx()));
                List<CardData> others = new ArrayList<>();
                int oppCount = oppIsP1 ? ctx.p1ForwardCount() : ctx.p2ForwardCount();
                for (int i = 0; i < oppCount; i++) {
                    CardData c = oppIsP1 ? ctx.p1Forward(i) : ctx.p2Forward(i);
                    boolean isChosen = false;
                    for (CardData ch : chosen) if (ch == c) { isChosen = true; break; }
                    if (!isChosen) others.add(c);
                }

                eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));

                for (CardData other : others) {
                    int idx = forwardIndexByIdentity(ctx, oppIsP1, other);
                    if (idx < 0) continue;   // broken by the blow above, or gone some other way
                    if (oppIsP1) ctx.damageP1Forward(idx, splash);
                    else         ctx.damageP2Forward(idx, splash);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Damage + controller damage followup ("Deal it N damage and M point(s) of damage to that Forward's controller") ---
        Matcher ctrlDmgM = FOLLOWUP_DAMAGE_AND_CONTROLLER_DAMAGE.matcher(strippedPrimaryFollowup);
        if (ctrlDmgM.find()) {
            int damage        = Integer.parseInt(ctrlDmgM.group("amount"));
            int controllerDmg = Integer.parseInt(ctrlDmgM.group("controllerdmg"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Deal " + damage + " damage + " + controllerDmg + " to controller");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
                for (ForwardTarget t : ts) {
                    if (t.isP1() == ctx.isP1()) ctx.dealDamageToSelf(controllerDmg);
                    else                        ctx.dealDamageToOpponent(controllerDmg);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Opponent reveals their top card; the chosen Forward takes an amount its cost picks ---
        // Ahead of the plain damage followup below for the reason its neighbour is: that matcher is
        // unanchored and finds the last "deal it 10000 damage" in this sentence run, dealing the
        // high arm unconditionally with no reveal in front of it.
        Matcher oppRevealM = FOLLOWUP_OPP_REVEAL_TOP_COST_BRANCH_DAMAGE.matcher(primaryFollowup);
        if (oppRevealM.find()) {
            final int lowCost    = Integer.parseInt(oppRevealM.group("lowCost"));
            final int lowDamage  = Integer.parseInt(oppRevealM.group("lowDamage"));
            final int highCost   = Integer.parseInt(oppRevealM.group("highCost"));
            final int highDamage = Integer.parseInt(oppRevealM.group("highDamage"));
            return ctx -> {
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons,
                        fExcludeElem, withoutMulticard);
                // The reveal follows the choice, as the sentences are printed, and is skipped
                // entirely when nothing was chosen: there is nothing for the number to be spent on.
                if (ts.isEmpty()) { if (secondary != null) secondary.accept(ctx); return; }
                int cost = ctx.revealOpponentTopCardCost();
                int damage = cost < 0 ? 0
                        : cost <= lowCost  ? lowDamage
                        : cost >= highCost ? highDamage
                        : 0;   // a cost in the gap between the two arms is named by neither
                if (damage <= 0) {
                    ctx.logChooseHeader(choosePrefix + " — the revealed cost matches neither arm, no damage");
                    if (secondary != null) secondary.accept(ctx);
                    return;
                }
                ctx.logChooseHeader(choosePrefix + " — revealed cost " + cost + ", dealing " + damage + " damage");
                for (ForwardTarget t : ts) ctx.damageTarget(t, damage);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Reveal any number from hand; the chosen Forward takes N per Element revealed ---
        // Ahead of the plain damage followup below: that matcher is unanchored and finds the
        // "Deal it 3000 damage" inside this sentence, dealing a flat 3000 and dropping the
        // per-Element multiplier the reveal exists to produce.
        Matcher revElemM = FOLLOWUP_REVEAL_HAND_DAMAGE_PER_ELEMENT.matcher(primaryFollowup);
        if (revElemM.find()) {
            final int per = Integer.parseInt(revElemM.group("amount"));
            return ctx -> {
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons,
                        fExcludeElem, withoutMulticard);
                // The reveal follows the choice, as the sentences are printed: the player picks a
                // Forward and only then decides how much of their hand to show for it.
                if (ts.isEmpty()) { if (secondary != null) secondary.accept(ctx); return; }
                int elements = ctx.revealAnyNumberFromHandDistinctElements();
                int damage   = per * elements;
                ctx.logChooseHeader(choosePrefix + " — " + elements + " Element(s) revealed, dealing "
                        + damage + " damage");
                for (ForwardTarget t : ts) ctx.damageTarget(t, damage);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Remove them, and all the <types> opponent controls from the game." (21-074L) ---
        // Ahead of the plain remove-from-game followup, which matches the bracketing "Remove them
        // … from the game" with find() and silently drops the sweep.
        Matcher rfgSweepM = FOLLOWUP_REMOVE_FROM_GAME_AND_SWEEP.matcher(strippedPrimaryFollowup);
        if (rfgSweepM.matches()) {
            String sweep = rfgSweepM.group("sweep").toLowerCase();
            boolean sweepFwd = sweep.contains("forward") || sweep.contains("character");
            boolean sweepBkp = sweep.contains("backup")  || sweep.contains("character");
            boolean sweepMon = sweep.contains("monster") || sweep.contains("character");
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Remove from the game, and all "
                        + rfgSweepM.group("sweep") + " opponent controls");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // The chosen cards first: the sweep is scoped to the opponent's side, so it cannot
                // reach them, and taking them first keeps their indices valid.
                eachAtOnce(ctx, ts, ctx::removeTargetFromGame);
                ctx.applyMassFieldEffect(GameContext.MassAction.REMOVE_FROM_GAME,
                        sweepFwd, sweepBkp, sweepMon, true, false,
                        null, -1, null, -1, null, null, EnumSet.noneOf(CardData.Trait.class), null);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Deal it the same amount of damage" (23-077H Azul) ---
        // --- "Deal it the same amount of damage" (23-077H Azul) ---
        // Ahead of the fixed-amount branch below, which cannot read a number out of this wording
        // and so left the followup unclaimed.
        if (FOLLOWUP_DAMAGE_SAME_AMOUNT.matcher(strippedPrimaryFollowup).matches()) {
            final int sameAmount = xValue;
            return ctx -> {
                if (sameAmount <= 0) {
                    ctx.logEntry(choosePrefix + " — no damage instance to mirror, nothing dealt");
                    ctx.markEffectFizzled();
                    return;
                }
                ctx.logChooseHeader(choosePrefix + " — Deal the same amount of damage ("
                        + sameAmount + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, sameAmount));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- End-of-turn conditional damage followup ---
        // "At the end of this turn, if you control Rhitahtyn, deal it 10000 damage." (9-020R)
        // Must precede the plain damage followup, which finds "deal it 10000 damage" inside this one.
        Matcher eotDmgM = FOLLOWUP_END_OF_TURN_COND_DAMAGE.matcher(primaryFollowup);
        if (eotDmgM.find()) {
            String condCard = eotDmgM.group("cardName").trim();
            int damage      = Integer.parseInt(eotDmgM.group("damage"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — End of turn: if you control " + condCard + ", deal " + damage + " damage");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (!ts.isEmpty()) {
                    // By the card, not the slot: by the end of the turn the row may have closed up.
                    List<CardRef> held = ctx.holdForLater(ts);
                    ctx.addEndOfTurnEffect(endCtx -> {
                        if (endCtx.abilityUserControlsCard(condCard)) {
                            List<ForwardTarget> now = endCtx.slotsNowOf(held);
                            eachAtOnce(endCtx, now, t -> endCtx.damageTarget(t, damage));
                        } else {
                            endCtx.logEntry("End-of-turn damage skipped: " + condCard + " not on field");
                        }
                    });
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "If it is dull, deal it 8000 damage." (10-033L Squall, PR-155 Laguna) ---
        // Must precede the plain damage followup, which finds its words inside this sentence and
        // would damage whatever was chosen. The choose happens either way.
        Matcher ifDullM = FOLLOWUP_DAMAGE_IF_DULL.matcher(primaryFollowup.trim());
        if (ifDullM.matches()) {
            final int damage = Integer.parseInt(ifDullM.group("amount"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Deal " + damage + " damage if it is dull");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                List<ForwardTarget> hit = new ArrayList<>();
                for (ForwardTarget t : ts) {
                    if (isDullForward(ctx, t)) hit.add(t);
                    else ctx.logEntry("Effect: it is not dull — not damaged");
                }
                eachAtOnce(ctx, hit, t -> ctx.damageTarget(t, damage));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Damage followup (fixed amount) ---
        Matcher dmgM = FOLLOWUP_DAMAGE.matcher(strippedPrimaryFollowup);
        if (dmgM.find()) {
            int damage = Integer.parseInt(dmgM.group("amount"));
            String alsoCard = dmgM.group("also") != null ? dmgM.group("also").trim() : null;
            return ctx -> {
                String unredSuffix = unreduced ? " (cannot be reduced)" : "";
                ctx.logEntry(alsoCard != null
                        ? choosePrefix + " — Deal " + damage + " damage (and to " + alsoCard + ")" + unredSuffix
                        : choosePrefix + " — Deal " + damage + " damage" + unredSuffix);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                Consumer<GameContext> doDamage = ctx2 -> {
                    if (unreduced) {
                        eachAtOnce(ctx2, ts, t -> ctx2.damageTargetUnreduced(t, damage));
                    } else {
                        eachAtOnce(ctx2, ts, t -> ctx2.damageTarget(t, damage));
                    }
                    // "Deal it and <Self> N damage" is one effect: the named source only burns
                    // alongside a Forward that was actually chosen. With an empty selection —
                    // no eligible target, or an "up to" text taken at zero — nothing is dealt.
                    // The named source is this very card when the parser knows it, not the first
                    // Forward of its name: see GameContext.powerOf.
                    if (alsoCard != null && !ts.isEmpty()) {
                        if (namesThisCard(alsoCard, source)) {
                            ForwardTarget self = ctx2.fieldSlotOf(source);
                            if (self != null) ctx2.damageTarget(self, damage);
                        } else {
                            ctx2.damageFieldForwardByName(alsoCard, damage);
                        }
                    }
                    if (secondary != null) secondary.accept(ctx2);
                };
                if (followupIsOptional && !ts.isEmpty()) ctx.playerMayDoEffectOn("Deal it " + damage + " damage?", ts, null, doDamage);
                else if (!followupIsOptional) doDamage.accept(ctx);
            };
        }

        // --- The Forward that fired the trigger damages the chosen one, for its own power ---
        if (FOLLOWUP_ENTERED_FORWARD_POWER_DAMAGE_TO_CHOSEN.matcher(primaryFollowup).find()) {
            return ctx -> {
                // Read before the selection: choosing cannot change the arriving Forward's power,
                // and reading it first keeps the logged number the one that is dealt.
                int power = ctx.triggeringEnteredCardPower();
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons,
                        fExcludeElem, withoutMulticard);
                if (ts.isEmpty()) { if (secondary != null) secondary.accept(ctx); return; }
                ctx.logChooseHeader(choosePrefix + " — the arriving Forward deals " + power
                        + " damage (its power)");
                for (ForwardTarget t : ts) {
                    ctx.nextDamageDealtBy(ctx.triggeringEnteredForwardTarget());
                    ctx.damageTarget(t, power);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Mutual power-as-damage between source and chosen Forward ---
        if (source != null) {
            Matcher mutM = FOLLOWUP_MUTUAL_POWER_DAMAGE.matcher(primaryFollowup);
            if (mutM.find() && mutM.group("srcname").trim().equalsIgnoreCase(source.name())) {
                String srcName = source.name();
                // "If you control 5 or more Backups, ..." (Dyne 25-064C). The choice is not gated
                // -- a legal target must still be chosen -- so the count is read after selection
                // and only the exchange is withheld, which is where the printed wording puts it.
                int bkpThresh = mutM.group("bkpthresh") != null
                        ? Integer.parseInt(mutM.group("bkpthresh")) : 0;
                return ctx -> {
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    if (ts.isEmpty()) { if (secondary != null) secondary.accept(ctx); return; }
                    if (bkpThresh > 0
                            && ctx.countSelfFieldCards(false, true, false, null, null) < bkpThresh) {
                        ctx.logChooseHeader(choosePrefix + " — fewer than " + bkpThresh
                                + " Backups; no damage is dealt");
                        if (secondary != null) secondary.accept(ctx);
                        return;
                    }
                    // "[X] and the chosen Forward deal damage … to the other" has X deal it, and a card
                    // that has left the field deals none: the chosen Forward takes no damage (the FAQ
                    // for Prishe 28-069L, SOLDIER Candidate 23-068C, Ursula 25-052R). X's power as it
                    // last stood is information an effect may read, not a card on the field to deal.
                    // X is the card resolving this, by identity: a second copy of a multicard (23-068C
                    // SOLDIER Candidate, 19-067C Monk) or the opponent's copy in a mirror match is
                    // another card, and neither deals nor takes X's share.
                    if (ctx.fieldSlotOf(source) == null) {
                        ctx.logChooseHeader(choosePrefix + " — " + srcName + " is no longer on the field; no damage is exchanged");
                        if (secondary != null) secondary.accept(ctx);
                        return;
                    }
                    int srcPower = Math.max(0, ctx.powerOf(source));
                    for (ForwardTarget t : ts) {
                        int tgtPower = Math.max(0, ctx.effectiveTargetPower(t));
                        ctx.logChooseHeader(choosePrefix + " — Mutual power damage: " + srcName + " (" + srcPower
                                + ") ↔ chosen Forward (" + tgtPower + ")");
                        ctx.nextDamageDealtBy(ctx.fieldSlotOf(source), t);
                        ctx.damageTarget(t, srcPower);
                        // Looked up again: damage to a chosen Forward on X's own side can break it
                        // and move X along the row.
                        ForwardTarget self = ctx.fieldSlotOf(source);
                        if (self != null) ctx.damageTarget(self, tgtPower);
                        else ctx.nextDamageDealtBy();
                    }
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- Damage followup (computed amount) ---
        Matcher exprM = FOLLOWUP_DAMAGE_EXPR.matcher(primaryFollowup);
        if (exprM.find()) {
            if (exprM.group("highest") != null) {
                // "the highest power Forward you control" — the resolving player's side, which is
                // P2 when the CPU or a remote player resolves it (3-074R Atomos, 13-053R Alexander).
                return ctx -> {
                    int damage = ctx.isP1() ? ctx.highestP1ForwardPower() : ctx.highestP2ForwardPower();
                    ctx.logChooseHeader(choosePrefix + " — Deal " + damage + " damage (highest Forward power)");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
                    if (secondary != null) secondary.accept(ctx);
                };
            } else if (exprM.group("halfcard") != null) {
                String  cardName = exprM.group("halfcard").trim();
                boolean roundUp  = "up".equalsIgnoreCase(exprM.group("halfrounding"));
                boolean self     = namesThisCard(cardName, source);
                return ctx -> {
                    int raw    = Math.max(0, self ? ctx.powerOf(source) : ctx.fieldForwardPowerByName(cardName));
                    int damage = roundUp ? halfPowerDamage(raw) : (raw / 2 / 1000) * 1000;
                    String dir = roundUp ? "up" : "down";
                    ctx.logChooseHeader(choosePrefix + " — Deal " + damage + " damage (half of " + cardName + "'s power, round " + dir + ")");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
                    if (secondary != null) secondary.accept(ctx);
                };
            } else if (exprM.group("halfitspower") != null) {
                boolean roundUp = "up".equalsIgnoreCase(exprM.group("halfitsrounding"));
                String dir = roundUp ? "up" : "down";
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — Deal damage equal to half of its power (round " + dir + ")");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    sortedByIdxDesc(ts, true) .forEach(t -> {
                        int raw = Math.max(0, ctx.effectiveTargetPower(t));
                        ctx.damageTarget(t, roundUp ? halfPowerDamage(raw) : (raw / 2 / 1000) * 1000);
                    });
                    sortedByIdxDesc(ts, false).forEach(t -> {
                        int raw = Math.max(0, ctx.effectiveTargetPower(t));
                        ctx.damageTarget(t, roundUp ? halfPowerDamage(raw) : (raw / 2 / 1000) * 1000);
                    });
                    if (secondary != null) secondary.accept(ctx);
                };
            } else if (exprM.group("itspower") != null) {
                int subtract = exprM.group("minus") != null ? Integer.parseInt(exprM.group("minus")) : 0;
                String logSuffix = subtract > 0 ? " — Deal damage equal to its power minus " + subtract
                                                 : " — Deal damage equal to its power";
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + logSuffix);
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, Math.max(0, ctx.effectiveTargetPower(t) - subtract)));
                    if (secondary != null) secondary.accept(ctx);
                };
            } else if (exprM.group("dullforward") != null) {
                return ctx -> {
                    int damage = Math.max(0, ctx.dullForwardCostPower());
                    ctx.logChooseHeader(choosePrefix + " — Deal " + damage + " damage (dull Forward cost power)");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
                    if (secondary != null) secondary.accept(ctx);
                };
            } else if (exprM.group("discardedfwd") != null) {
                return ctx -> {
                    int damage = Math.max(0, ctx.lastDiscardedForwardPower());
                    ctx.logChooseHeader(choosePrefix + " — Deal " + damage + " damage (discarded Forward's power)");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
                    if (secondary != null) secondary.accept(ctx);
                };
            } else if (exprM.group("bzcostfwd") != null) {
                return ctx -> {
                    int damage = Math.max(0, ctx.bzCostForwardPower());
                    ctx.logChooseHeader(choosePrefix + " — Deal " + damage + " damage (BZ-cost Forward's power)");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
                    if (secondary != null) secondary.accept(ctx);
                };
            } else if (exprM.group("card") != null) {
                String cardName = exprM.group("card").trim();
                // "this Forward's power" is the card resolving the ability — the grantee, when this
                // runs as a granted trigger (9-075R Yang's). By name it looked for a card called
                // "this Forward" and dealt 0.
                final CardData self = cardName.matches("(?i)this\\s+(?:Forward|Character)") ? source : null;
                // Named by its own name, the source is this very card too, and read as it last
                // stood once it has left (GameContext.powerOf).
                final boolean named = namesThisCard(cardName, source);
                return ctx -> {
                    ForwardTarget selfSlot = self != null ? ctx.fieldSlotOf(self) : null;
                    int damage = self != null
                            ? (selfSlot != null ? Math.max(0, ctx.effectiveTargetPower(selfSlot)) : 0)
                            : Math.max(0, named ? ctx.powerOf(source) : ctx.fieldForwardPowerByName(cardName));
                    ctx.logChooseHeader(choosePrefix + " — Deal " + damage + " damage (" + cardName + "'s power)");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }


        // =====================================================================================
        // Control changes and cannot-be-chosen protections
        // =====================================================================================
        // --- Activate + Gain control (EOT) followup (must precede plain Activate) ---
        if (FOLLOWUP_ACTIVATE_AND_GAIN_CONTROL_EOT.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Activate & Gain control until EOT");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.activateTarget(t));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.activateTarget(t));
                ts.forEach(t -> ctx.gainControlOfForward(t, "endOfTurn", true));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Gain control while named card on field ---
        Matcher gcWhileM = FOLLOWUP_GAIN_CONTROL_WHILE_CARD.matcher(primaryFollowup);
        if (gcWhileM.find()) {
            String condCard = gcWhileM.group("condCard").trim();
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Gain control while " + condCard + " is on field");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> ctx.gainControlOfForward(t, "whileCardOnField:" + condCard, false));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Gain control until EOT ---
        if (FOLLOWUP_GAIN_CONTROL_EOT.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Gain control until EOT");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> ctx.gainControlOfForward(t, "endOfTurn", false));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Gain control (permanent) ---
        if (FOLLOWUP_GAIN_CONTROL.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Gain control");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> ctx.gainControlOfForward(t, "permanent", false));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "[Self] and it gain "This Forward cannot be chosen by …" until the end of your opponent's turn." ---
        // 28-072L Rydia: the source and the chosen Forward both. Usable only during her own turn, so
        // "the end of your opponent's turn" and "the beginning of your next turn" bound the same
        // window, which is the lifetime shieldCannotBeChosenUntilYourNextTurn keeps. Ahead of the
        // block below, whose gains form find()s the quotation and would shield the chosen one only.
        {
            Matcher bothM = FOLLOWUP_SELF_AND_IT_GAIN_CANNOT_BE_CHOSEN.matcher(primaryFollowup.trim());
            if (source != null && bothM.matches() && bothM.group("name").trim().equalsIgnoreCase(source.name())) {
                String scope = bothM.group("scope").toLowerCase(Locale.ROOT);
                final boolean bs = scope.contains("summon"), ba = scope.contains("abilit");
                final CardData self = source;
                final String label = " — it and " + self.name() + " cannot be chosen by opponent's "
                        + bothM.group("scope") + " until your next turn";
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + label);
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    ts.forEach(t -> ctx.shieldCannotBeChosenUntilYourNextTurn(t, bs, ba));
                    ForwardTarget own = ctx.fieldSlotOf(self);
                    if (own != null && !ts.contains(own)) ctx.shieldCannotBeChosenUntilYourNextTurn(own, bs, ba);
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- Cannot-be-chosen followups (gains form, then both, Summons, abilities) ---
        {   // scoped block so scope-parsing locals don't leak
            String fp = primaryFollowup;
            Matcher gcM = FOLLOWUP_GAINS_CANNOT_BE_CHOSEN.matcher(fp);
            if (!gcM.find()) gcM = null;
            // The quoted form says its own scope: 13-050R Mid's and 20-109H Cecil's are "abilities"
            // alone, and were shielding against Summons too.
            String gcScope = gcM == null ? "" : gcM.group("scope").toLowerCase(Locale.ROOT);
            boolean chosenBoth      = gcM == null && FOLLOWUP_CANNOT_BE_CHOSEN_BOTH.matcher(fp).find();
            boolean chosenSummons   = chosenBoth || gcScope.contains("summon")
                                   || (gcM == null && FOLLOWUP_CANNOT_BE_CHOSEN_SUMMONS.matcher(fp).find());
            boolean chosenAbilities = chosenBoth || gcScope.contains("abilit")
                                   || (gcM == null && FOLLOWUP_CANNOT_BE_CHOSEN_ABILITIES.matcher(fp).find());
            if (chosenSummons || chosenAbilities) {
                final boolean bs = chosenSummons, ba = chosenAbilities;
                // Aerith 14-126C's longer duration, which only the quoted form prints. An
                // end-of-turn shield laid on your own turn expires before the opponent gets a turn
                // to choose in, so the two are not interchangeable.
                final boolean untilNextTurn = gcM != null && gcM.group("nextTurn") != null;
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — Cannot be chosen by opponent's"
                            + (bs && ba ? " Summons or abilities" : bs ? " Summons" : " abilities")
                            + (untilNextTurn ? " until the beginning of your next turn" : ""));
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    ts.forEach(t -> { if (untilNextTurn) ctx.shieldCannotBeChosenUntilYourNextTurn(t, bs, ba);
                                      else               ctx.shieldCannotBeChosen(t, bs, ba); });
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- Cannot-be-returned-to-hand followup ("During this turn, it cannot be returned…") ---
        // The quoted grant form too — 27-124S Cloud's second quotation, once split from the first.
        if (FOLLOWUP_CANNOT_BE_RETURNED_TO_HAND.matcher(primaryFollowup).find()
                || FOLLOWUP_GAINS_QUOTED_CANNOT_BE_RETURNED.matcher(primaryFollowup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Cannot be returned to owner's hand by opponent this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> ctx.boostTarget(t, 0,
                        EnumSet.of(CardData.Trait.CANNOT_BE_RETURNED_TO_HAND_BY_OPP)));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Cannot-become-dull followup ("It cannot become dull by your opponent's … this turn") ---
        if (FOLLOWUP_CANNOT_BECOME_DULL_BY_OPP.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Cannot become dull by opponent's Summons or abilities this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> ctx.boostTarget(t, 0,
                        EnumSet.of(CardData.Trait.CANNOT_BE_DULLED_BY_OPP)));
                if (secondary != null) secondary.accept(ctx);
            };
        }


        // =====================================================================================
        // Activate, dull, freeze and element change
        // =====================================================================================
        // --- Activate + Negate damage followup (must precede plain Activate to avoid partial match) ---
        if (FOLLOWUP_ACTIVATE_AND_NEGATE_DAMAGE.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Activate & Negate damage");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.activateTarget(t));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.activateTarget(t));
                ts.forEach(ctx::negateAllDamage);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Negate all damage followup ---
        if (FOLLOWUP_NEGATE_DAMAGE.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Negate damage");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::negateAllDamage);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Dull-or-Activate toggle followup (must precede FOLLOWUP_ACTIVATE/DULL since it contains both) ---
        if (FOLLOWUP_DULL_OR_ACTIVATE.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Dull or Activate (toggle)");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.toggleTargetDullActivate(t));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.toggleTargetDullActivate(t));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Activate it. It loses all its abilities and also becomes a Forward with N power." ---
        // 17-128L Maria. Read off the whole followup rather than the primary half, so the ". "
        // split does not strand the sentence that does the work; the pattern is anchored and lets
        // only the permanence reminder trail, so a match means there is no secondary to run. Must
        // precede the plain Activate branch below, whose pattern is this sentence's prefix.
        // Both halves outlast the turn, so nothing is registered for the end-of-turn sweep.
        Matcher activatePromoteM = FOLLOWUP_ACTIVATE_LOSE_ABILITIES_BECOME_FORWARD_PERMANENT.matcher(followup);
        if (activatePromoteM.matches()) {
            final int promotedPower = Integer.parseInt(activatePromoteM.group("power"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Activate, lose all abilities, become a Forward with "
                        + promotedPower + " power (does not end at end of turn)");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    ctx.activateTarget(t);
                    ctx.targetLoseAllAbilitiesPermanently(t);
                    ctx.makeTargetForwardPermanently(t, promotedPower);
                }
            };
        }

        // --- "Activate it and [Self]" followup (30-046C Firion) ---
        // Must precede the plain Activate followup, which find()s "Activate it" and left the
        // ability's own card dull. The name has to be the source's: a card it does not name is
        // left unread rather than activated in its place.
        Matcher activateAndNamedM = FOLLOWUP_ACTIVATE_AND_NAMED_CARD.matcher(primaryFollowup.trim());
        if (activateAndNamedM.matches()) {
            String named = activateAndNamedM.group("name").trim();
            if (source == null || !named.equalsIgnoreCase(source.name())) return null;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Activate (and " + named + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.activateTarget(t));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.activateTarget(t));
                ForwardTarget self = ctx.fieldSlotOf(source);
                if (self != null) ctx.activateTarget(self);
                else ctx.logEntry(named + " is no longer on the field — not activated");
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Activate it and it gains "If possible, this Forward must block."" (15-010R Vargas) ---
        if (FOLLOWUP_ACTIVATE_AND_GAINS_MUST_BLOCK.matcher(primaryFollowup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Activate, and must block if possible this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    ctx.activateTarget(t);
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) continue;
                    if (t.isP1()) ctx.setP1ForwardMustBlock(t.idx());
                    else          ctx.setP2ForwardMustBlock(t.idx());
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Activate followup ---
        if (FOLLOWUP_ACTIVATE.matcher(primaryFollowup).find()) {
            // Detect "It gains +N power [traits] until end of turn" secondary and apply inline.
            final int activateBoost;
            final EnumSet<CardData.Trait> activateTraits;
            final Consumer<GameContext> activateSecondary;
            {
                Matcher bm = secondaryText != null ? FOLLOWUP_POWER_BOOST.matcher(secondaryText) : null;
                if (bm == null) { bm = secondaryText != null ? FOLLOWUP_POWER_BOOST_UNTIL.matcher(secondaryText) : null; }
                if (bm != null && bm.find()) {
                    activateBoost      = Integer.parseInt(bm.group(1));
                    activateTraits     = parseTraits(bm.group(2));
                    activateSecondary  = null;
                } else {
                    activateBoost      = 0;
                    activateTraits     = EnumSet.noneOf(CardData.Trait.class);
                    activateSecondary  = secondary;
                }
            }
            String activateLogSuffix = activateBoost > 0 ? boostLogSuffix(activateBoost, activateTraits) : "";
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Activate" + activateLogSuffix);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.activateTarget(t));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.activateTarget(t));
                if (activateBoost > 0) {
                    sortedByIdxDesc(ts, true) .forEach(t -> ctx.boostTarget(t, activateBoost, activateTraits));
                    sortedByIdxDesc(ts, false).forEach(t -> ctx.boostTarget(t, activateBoost, activateTraits));
                } else if (activateSecondary != null) {
                    activateSecondary.accept(ctx);
                }
            };
        }

        // --- "Its Element becomes X." followup (12-021R Necron) ---
        // The change is permanent, so nothing is registered for the end-of-turn sweep.
        //
        // Read off the whole followup rather than the primary half, as the reveal/cost followups
        // above are: the ". " split puts Necron's "(This effect does not end at the end of the
        // turn.)" in the secondary, where it parses as nothing and shows up as a dangling "+ ?".
        // The pattern is anchored and admits only that reminder after the sentence, so a match
        // here proves there is no real secondary to run. Anything else still falls to the split.
        Matcher elemBecomesM = FOLLOWUP_ELEMENT_BECOMES.matcher(followup);
        // Read whole, the reminder is the only thing after the sentence, and the split's secondary
        // is that reminder — not an effect to run after it.
        final boolean elemReadWhole = elemBecomesM.matches();
        if (!elemReadWhole) elemBecomesM = FOLLOWUP_ELEMENT_BECOMES.matcher(primaryFollowup);
        if (elemBecomesM.matches()) {
            String newElement = elemBecomesM.group("element");
            final Consumer<GameContext> after = elemReadWhole ? null : secondary;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Element becomes " + newElement);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> ctx.setTargetElement(t, newElement));
                if (after != null) after.accept(ctx);
            };
        }

        // --- Turn-long outgoing-damage replacement, standalone (17-027R Shiva, 24-056C Cu Sith) ---
        // The same act the dull branch below carries as its second sentence, printed on its own.
        Matcher outZeroM = FOLLOWUP_OUTGOING_DMG_ZERO_THIS_TURN.matcher(primaryFollowup.trim());
        if (outZeroM.matches()) {
            final boolean nonBattleOnly = outZeroM.group("nonbattle") != null;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — "
                        + (nonBattleOnly ? "non-battle damage it deals to a Forward"
                                         : "damage it deals")
                        + " becomes 0 for the rest of the turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (nonBattleOnly) ctx.zeroOutgoingAbilityDamageToForwardsThisTurn(t);
                    else               ctx.zeroAllOutgoingDamageThisTurn(t);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Turn-long incoming-damage replacement, standalone (30-057H Kimahri, 30-091C White Mage) ---
        // The incoming twin of the branch above, and the sentence 9-068H Mist Dragon prints after its
        // dull. "By abilities" leaves Summons and battle damage alone.
        Matcher inZeroM = FOLLOWUP_INCOMING_DMG_ZERO_THIS_TURN.matcher(primaryFollowup.trim());
        if (inZeroM.matches()) {
            final boolean abilitiesOnly = inZeroM.group("abilities") != null;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — damage dealt to it"
                        + (abilitiesOnly ? " by abilities" : "") + " becomes 0 for the rest of the turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (abilitiesOnly) ctx.shieldAbilityOnlyDamage(t);
                    else               ctx.shieldAllIncomingDamageThisTurn(t);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Return to hand, then bar every copy of it until the end of the next turn (19-101R Leviathan) ---
        // Read off the whole followup: "it" in the second sentence names the card the first has
        // already put in hand, so split, the ban reaches the secondary parser with no referent and
        // the bounce runs alone. The name is read before the return for the same reason it is read
        // at all — after it, the card is in a hand and no longer at the target's coordinates.
        if (FOLLOWUP_RETURN_TO_HAND_THEN_BAN_COPIES.matcher(followup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix
                        + " — Return to owner's hand; no copies castable until the end of the next turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                List<String> banned = new ArrayList<>();
                for (ForwardTarget t : ts) banned.add(getTargetCardName(ctx, t));
                returnTargetsToOwnersHand(ctx, ts);
                banned.forEach(ctx::barOpponentFromCastingName);
            };
        }

        // --- Remove from the game, then bar every copy of it while the source stands (16-026L Cloud of Darkness) ---
        // Read off the whole followup, as the ban above is. Nothing is barred when the removal was
        // refused: there is then no removed card to have copies.
        Matcher rfgBanM = FOLLOWUP_RFG_THEN_BAN_COPIES_WHILE_ON_FIELD.matcher(followup.trim());
        if (rfgBanM.matches() && CardFilters.namesSource(rfgBanM.group("card"), source)) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Remove From Game; no copies playable while "
                        + source.name() + " is on the field");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    String name = getTargetCardName(ctx, t);
                    int before = ctx.cardsRemovedBySourceCount(source);
                    ctx.removeTargetFromGame(t);
                    if (ctx.cardsRemovedBySourceCount(source) > before)
                        ctx.barOpponentFromPlayingNameWhileOnField(name, source);
                }
            };
        }

        // --- Return to hand, then play from hand at a cost read off the returned card ---
        // 12-083C Ninja ("1 CP more than it") and 12-098H Strago ("of the same cost as it"). Read
        // off the whole followup, like the ban branch above and for a sharper version of its
        // reason: the second sentence's "it" is not just a referent, it is the price. Split, the
        // play reaches the secondary parser with no cost to ask for and the sentence was dropped
        // whole — both cards read as a bare bounce.
        Matcher bouncePlayM = FOLLOWUP_RETURN_TO_HAND_THEN_PLAY_RELATIVE_COST.matcher(followup.trim());
        if (bouncePlayM.matches()) {
            String  playType = bouncePlayM.group("type");
            String  typeLow  = playType.toLowerCase(Locale.ROOT);
            final boolean playFwds = typeLow.startsWith("forward") || typeLow.startsWith("character");
            final boolean playBkps = typeLow.startsWith("backup")  || typeLow.startsWith("character");
            final boolean playMons = typeLow.startsWith("monster") || typeLow.startsWith("character");
            // "of the same cost as it" prints no offset, which is the offset zero.
            final int offset = bouncePlayM.group("delta") == null ? 0
                    : Integer.parseInt(bouncePlayM.group("delta"))
                        * ("less".equalsIgnoreCase(bouncePlayM.group("dir")) ? -1 : 1);
            // Ninja's "If you do so," gates the play on the bounce having happened; Strago's
            // "Then," only sequences. The bounce can fail for want of a target either way, and
            // with nothing returned there is no cost to derive — so both readings need a card,
            // and only the conditional one is documented as caring.
            final boolean conditional = bouncePlayM.group("ifdoso") != null;
            final String  relCostLabel = offset == 0 ? "the same cost as it"
                    : Math.abs(offset) + " CP " + (offset > 0 ? "more" : "less") + " than it";
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Return to owner's hand, then may play 1 "
                        + playType + " of " + relCostLabel + " from hand");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // Read before the return, which is the only moment the card is still at the
                // target's coordinates — afterwards the row has compacted and the index points at
                // whatever slid into its place.
                CardData returned = ts.isEmpty() ? null : chosenTargetCard(ctx, ts.get(0));
                returnTargetsToOwnersHand(ctx, ts);
                if (returned == null) {
                    ctx.logEntry("Effect: nothing was returned — no play offered");
                    ctx.markEffectFizzled();
                    return;
                }
                int playCost = returned.cost() + offset;
                if (playCost < 0) {
                    // Only reachable through the "less than it" wording, which no printing uses
                    // today; a negative price matches nothing and is not the same as "any cost".
                    ctx.logEntry("Effect: " + relCostLabel + " is below 0 — no play offered");
                    return;
                }
                ctx.logEntry("Effect: may play 1 " + playType + " of cost " + playCost
                        + " from hand" + (conditional ? " (returned " + returned.name() + ")" : ""));
                // Exact cost, so costCmp stays null: "the same cost as it" and "1 CP more than it"
                // both name one number, not a ceiling.
                ctx.playCharacterFromHand(playFwds, playBkps, playMons, playCost, null, -1,
                        null, null, null, null, null, false, null, false, null);
            };
        }

        // --- Dull [and Freeze], then a turn-long damage shield (9-068H Mist Dragon, 23-024R Shiva) ---
        // Read off the whole followup and ahead of every dull branch below, for the reason the
        // Cockatrice branch gives: those scan primaryFollowup with find(), so each would claim the
        // dull and leave the shield to the secondary parser, where "it" names nothing.
        Matcher dullShieldM = FOLLOWUP_DULL_THEN_DAMAGE_SHIELD.matcher(followup.trim());
        if (dullShieldM.matches()) {
            final boolean freeze   = FOLLOWUP_FREEZE.matcher(dullShieldM.group()).find();
            final boolean incoming = dullShieldM.group("incoming") != null;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Dull" + (freeze ? " & Freeze" : "")
                        + ", and " + (incoming ? "damage dealt to it" : "damage it deals")
                        + " becomes 0 for the rest of the turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (freeze) ctx.dullAndFreezeTarget(t); else ctx.dullTarget(t);
                    // Both shields are keyed by card, so they hold wherever the chosen Character
                    // sits — the same route the Cockatrice branch takes for the same reason.
                    if (incoming) ctx.shieldAllIncomingDamageThisTurn(t);
                    else          ctx.zeroAllOutgoingDamageThisTurn(t);
                }
            };
        }

        // --- Dull-or-Freeze followup (must precede FOLLOWUP_DULL since it contains "Dull it") ---
        if (FOLLOWUP_DULL_OR_FREEZE.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Dull or Freeze");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.dullOrFreezeTarget(t));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.dullOrFreezeTarget(t));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "If it has received damage this turn, dull it and Freeze it." (8-043H Lasswell) ---
        // Must precede the dull followups below, which find their words inside this sentence and
        // would act on whatever was chosen. The choose happens either way.
        if (FOLLOWUP_DULL_FREEZE_IF_DAMAGED.matcher(primaryFollowup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Dull & Freeze if it has received damage this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (damageOn(ctx, t) > 0) ctx.dullAndFreezeTarget(t);
                    else ctx.logEntry("Effect: it has received no damage this turn — not dulled");
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Dull followup ---
        if (FOLLOWUP_DULL.matcher(primaryFollowup).find()
                && !FOLLOWUP_DULL_AND_FREEZE.matcher(primaryFollowup).find()
                && !FOLLOWUP_DULL_OR_FREEZE.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Dull");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.dullTarget(t));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.dullTarget(t));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Dull + Freeze followup ---
        if (FOLLOWUP_DULL_AND_FREEZE.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Dull & Freeze");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.dullAndFreezeTarget(t));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.dullAndFreezeTarget(t));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Freeze followup ---
        if (FOLLOWUP_FREEZE.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Freeze");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.freezeTarget(t));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.freezeTarget(t));
                if (secondary != null) secondary.accept(ctx);
            };
        }


        // =====================================================================================
        // Extra-cost payoffs; break and ability loss
        // =====================================================================================
        // --- Extra-cost payoffs: 24-065H Fenrir and 18-136S Titan ---
        // These two Summons put their whole effect behind an optional extra cost and then refer
        // back to the card that paid it, rather than saying "If you paid the extra cost" like the
        // other sixteen. That wording is what applyExtraCostPaid/stripExtraCostClause rewrite, so
        // neither of these reaches the resolver pre-decided: the payoff has to read the payment at
        // resolution time, through extraCostDiscardedCardCost()/extraCostRemovedCardPower().
        //
        // Fenrir must precede the Break followup below: "break it and draw 1 card" contains
        // "break it", so FOLLOWUP_BREAK claimed it and broke the Forward outright, skipping the
        // cost comparison that is the entire card.
        Matcher extraCostMatchM = FOLLOWUP_IF_COST_EQUALS_DISCARD_BREAK_DRAW.matcher(primaryFollowup);
        if (extraCostMatchM.find()) {
            int draw = Integer.parseInt(extraCostMatchM.group("draw"));
            BiConsumer<GameContext, List<ForwardTarget>> action = extraCostCostMatchBreakDraw(draw);
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — break and draw " + draw + " if cost matches the extra-cost discard");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                action.accept(ctx, ts);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        if (FOLLOWUP_DAMAGE_EXTRA_COST_POWER.matcher(primaryFollowup).find()) {
            BiConsumer<GameContext, List<ForwardTarget>> action = extraCostPowerDamage();
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — damage equal to the power of the extra-cost Forward");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                action.accept(ctx, ts);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        if (FOLLOWUP_DAMAGE_REVEALED_FORWARD_POWER.matcher(primaryFollowup).find()) {
            BiConsumer<GameContext, List<ForwardTarget>> action = revealedForwardPowerDamage();
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — damage equal to the power of the revealed Forward");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                action.accept(ctx, ts);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "If its power has been increased or decreased, break it." (12-049H Diabolos) ---
        // Must precede the plain break below: that one scans with find() and matched "break it"
        // inside this sentence, dropping the condition and breaking whatever was chosen.
        //
        // The choose happens either way — being chosen is an event of its own, and only the break
        // is conditional — so a Forward at its printed power is picked and left standing.
        if (FOLLOWUP_BREAK_IF_POWER_CHANGED.matcher(primaryFollowup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Break if its power has been changed");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // Tested before any of them is broken: breaking one can end a field grant that was
                // holding another's power away from its printed value, which would answer the
                // question differently for a target chosen at the same moment.
                List<ForwardTarget> changed = new ArrayList<>();
                for (ForwardTarget t : ts) {
                    if (ctx.targetPowerHasChanged(t)) changed.add(t);
                    else ctx.logEntry("Effect: its power is unchanged — not broken");
                }
                eachAtOnce(ctx, changed, ctx::breakTarget);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "If it <is in some state / has done something this turn>, break it." ---
        // 27-031H Moomba, 28-028H Shiva, 28-064H Cactuar, 30-058C Gladiator. Ahead of the plain break
        // below for the reason the Diabolos branch above is. As there, the choose happens either way
        // and only the break is conditional; every condition is tested before anything is broken,
        // since a break shifts the slots behind it.
        PickCondition breakGate = breakConditionOf(primaryFollowup.trim(), source);
        if (breakGate != null) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Break if " + breakGate.label());
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                List<ForwardTarget> hit = new ArrayList<>();
                for (ForwardTarget t : ts) {
                    if (breakGate.met().test(ctx, t)) hit.add(t);
                    else ctx.logEntry("Effect: condition not met (" + breakGate.label() + ") — not broken");
                }
                eachAtOnce(ctx, hit, ctx::breakTarget);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Break gated on power, with a control condition that lifts the gate (3-102R Odin) ---
        // Read off the whole followup and ahead of the plain break below, which finds "break it"
        // in the first sentence and breaks whatever was chosen — dropping both conditions.
        Matcher breakGateM = FOLLOWUP_BREAK_IF_POWER_CONTROL_GATED_INSTEAD.matcher(followup.trim());
        if (breakGateM.matches()) {
            final int maxPower = Integer.parseInt(breakGateM.group("power"));
            final ControlCondition lift = CardData.parseControlCondition(breakGateM.group("cond").trim());
            // An unreadable condition leaves the whole ability unparsed rather than falling to the
            // plain break below, which is the reading this branch exists to prevent.
            if (lift == null) return null;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Break (" + maxPower
                        + " power or less; any power while you control " + lift + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // Asked once, before anything breaks: "instead" replaces the power test outright,
                // and a Cadet that leaves the field to the first break must not change the answer
                // for the second target.
                boolean lifted = ctx.controlConditionMet(lift);
                Consumer<ForwardTarget> maybeBreak = t -> {
                    if (lifted || ctx.effectiveTargetPower(t) <= maxPower) ctx.breakTarget(t);
                };
                eachAtOnce(ctx, ts, maybeBreak);
                // No secondary: this branch has already read both sentences. Running it would
                // resolve the second one again as a plain break — which reinstated exactly the
                // unconditional break this branch exists to prevent.
            };
        }

        // --- "Break it and [Self]" followup (19-082H Lightning, 16-084R Leslie) ---
        // Must precede the plain Break followup, which find()s "break it" and left the ability's
        // own card standing.
        Matcher breakAndNamedM = FOLLOWUP_BREAK_AND_NAMED_CARD.matcher(primaryFollowup.trim());
        if (breakAndNamedM.matches()) {
            String named = breakAndNamedM.group("name").trim();
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Break (and " + named + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, t -> ctx.breakTarget(t));
                ctx.breakOwnFieldCardNamed(named);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "At the beginning of your next Main Phase 1, if [X] is on your field, break it." (4-007H) ---
        // The ability user's own Main Phase 1, and by name as "if you control [X]" is (9-020R Rhitahtyn).
        // Must precede FOLLOWUP_BREAK, which find()s "break it" and would break the Forward now.
        Matcher nextBreakM = FOLLOWUP_YOUR_NEXT_MAIN_PHASE_1_COND_BREAK.matcher(primaryFollowup.trim());
        if (nextBreakM.matches()) {
            String condCard = nextBreakM.group("cardName").trim();
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — break at your next Main Phase 1, if " + condCard + " is on your field");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                List<CardRef> held = ctx.holdForLater(ts);
                if (!held.isEmpty()) ctx.addPendingMainPhase1Effect(later -> {
                    if (!later.abilityUserControlsCard(condCard)) {
                        later.logEntry("Break skipped: " + condCard + " is not on the field");
                        return;
                    }
                    // One at a time: each break closes up the row the next one is found in.
                    for (CardRef card : held)
                        for (ForwardTarget at : later.slotsNowOf(List.of(card))) later.breakTarget(at);
                });
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Break followup ---
        if (FOLLOWUP_BREAK.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Break");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, t -> ctx.breakTarget(t));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Put it into the Break Zone" followup ---
        // The forced sibling of the Break arm above: "put into the Break Zone" moves the card
        // regardless of what it says about not being broken, which is why it goes through
        // forceTargetToBreakZone rather than breakTarget. 12-107R Lunafreya, 24-100C Cecil,
        // 3-142H Famed Mimic Gogo, 18-127C Lilisette, 18-097R Rinoa and 17-121H Frimelda's quoted
        // grant all print it, and until this arm existed the chain had no reading for it at all:
        // every one of them named a target in the log and then fell through to the
        // followup-not-implemented line without so much as offering a selection.
        if (FOLLOWUP_PUT_TO_BREAK_ZONE_PRIMARY.matcher(primaryFollowup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Put into the Break Zone");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, ctx::forceTargetToBreakZone);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Loses all its abilities and its power becomes N until end of turn" (Wakka 1-216S) ---
        Matcher loseAndBecomeM = FOLLOWUP_LOSE_ABILITIES_AND_POWER_BECOMES.matcher(primaryFollowup);
        if (loseAndBecomeM.find()) {
            int targetPower = Integer.parseInt(loseAndBecomeM.group("power"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Lose all abilities, base power becomes "
                        + targetPower + " until end of turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(ctx::targetLoseAllAbilitiesUntilEndOfTurn);
                sortedByIdxDesc(ts, false).forEach(ctx::targetLoseAllAbilitiesUntilEndOfTurn);
                // Descending order: dropping to the new power can break a Forward, which shifts
                // the indices of every target above it in the same zone.
                eachAtOnce(ctx, ts, t -> ctx.setTargetBasePower(t, targetPower));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Until the end of the turn, it loses all its abilities and N power." (The Emperor
        //      27-098L, Jed 29-099H) ---
        Matcher loseAndReduceM = FOLLOWUP_LOSE_ABILITIES_AND_POWER_REDUCE.matcher(primaryFollowup.trim());
        if (loseAndReduceM.matches()) {
            int loss = Integer.parseInt(loseAndReduceM.group("amount"));
            EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Lose all abilities and " + loss
                        + " power until end of turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(ctx::targetLoseAllAbilitiesUntilEndOfTurn);
                sortedByIdxDesc(ts, false).forEach(ctx::targetLoseAllAbilitiesUntilEndOfTurn);
                // Descending order: the power loss can break a Forward, which shifts the indices
                // of every target above it in the same zone.
                eachAtOnce(ctx, ts, t -> ctx.reduceTarget(t, loss, noTraits));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Lose all abilities for as long as the source stays on the field ---
        // Ahead of the until-end-of-turn branch below, which reads the same "loses all its
        // abilities" phrase; see the note on the pattern.
        // --- "As long as [Self] is on the field, it does not activate during its controller's
        //      Active Phase." (Vincent 16-024H, Unei 5-027R) ---
        // Ahead of every activate branch: ACTIVATE_NAMED_CARD reads with find() and takes the
        // "activate" out of the middle of this sentence, which is how Unei's tail was reported as
        // ActivateNamedCard. Carries the source check its two warden siblings carry, so a sentence
        // naming some other card is left unclaimed rather than silently locking the wrong thing.
        if (source != null && doesNotActivateNamesSource(primaryFollowup, source)) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — does not activate while " + source.name()
                        + " is on the field");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> ctx.targetDoesNotActivateWhileWardenOnField(t, source));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        Matcher silenceM = FOLLOWUP_LOSES_ABILITIES_WHILE_NAMED_ON_FIELD.matcher(primaryFollowup.trim());
        if (source != null && silenceM.matches()
                && silenceM.group("name").trim().equalsIgnoreCase(source.name())) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — loses all abilities while " + source.name() + " is on the field");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> ctx.targetLoseAllAbilitiesWhileWardenOnField(t, source));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Until the end of the turn, it loses all its Categories and all its abilities." (15-108C Dancer) ---
        if (FOLLOWUP_LOSE_CATEGORIES_AND_ABILITIES_EOT.matcher(primaryFollowup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Lose all Categories and all abilities until end of turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> {
                    ctx.targetLoseCategoriesUntilEndOfTurn(t);
                    ctx.targetLoseAllAbilitiesUntilEndOfTurn(t);
                });
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Lose all abilities until end of turn followup ---
        if (FOLLOWUP_LOSE_ALL_ABILITIES_EOT.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Lose all abilities until end of turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(ctx::targetLoseAllAbilitiesUntilEndOfTurn);
                sortedByIdxDesc(ts, false).forEach(ctx::targetLoseAllAbilitiesUntilEndOfTurn);
                if (secondary != null) secondary.accept(ctx);
            };
        }


        // =====================================================================================
        // Remove from game
        // =====================================================================================
        // --- "Remove them from the game. If these cards are of the same card type, also draw N card(s)." ---
        // The whole followup, and no secondary after it: the split's secondary is this branch's own
        // second sentence, and running it too logged 21-085H Emperor Gestahl's draw as unread.
        Matcher rfpSameTypeDrawM = FOLLOWUP_RFP_IF_SAME_TYPE_DRAW.matcher(followup.trim());
        if (rfpSameTypeDrawM.matches()) {
            int drawCount = Integer.parseInt(rfpSameTypeDrawM.group("count"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Remove From Game (if same type, draw " + drawCount + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                java.util.Set<String> typesSeen = new java.util.HashSet<>();
                for (ForwardTarget t : ts) {
                    CardData card = t.isP1() ? ctx.p1BreakZoneCard(t.idx()) : ctx.p2BreakZoneCard(t.idx());
                    if (card != null) typesSeen.add(card.type().toLowerCase(java.util.Locale.ROOT));
                }
                eachAtOnce(ctx, ts, ctx::removeTargetFromGame);
                if (!ts.isEmpty() && typesSeen.size() == 1) ctx.drawCards(drawCount);
            };
        }

        // --- "Remove them from the game. If there are N or more different Elements among them, …" ---
        // 30-021H Gestahlian Empire Cid. Read whole, like the same-type sibling above: the generic
        // removal took the first sentence and ran the discard whatever the Elements were.
        Matcher rfpDiffElemM = FOLLOWUP_RFP_IF_N_DIFFERENT_ELEMENTS.matcher(followup.trim());
        if (rfpDiffElemM.matches()) {
            int minElements = Integer.parseInt(rfpDiffElemM.group("min"));
            String effText = rfpDiffElemM.group("effect").trim();
            Consumer<GameContext> payoff = parse(Character.toUpperCase(effText.charAt(0)) + effText.substring(1), source, xValue);
            if (payoff != null) {
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — Remove From Game (if " + minElements + "+ Elements, " + effText + ")");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    // Read before the removal moves them. Each Element of a Multi-Element card counts.
                    java.util.Set<String> elements = new java.util.HashSet<>();
                    for (ForwardTarget t : ts) {
                        CardData card = t.isP1() ? ctx.p1BreakZoneCard(t.idx()) : ctx.p2BreakZoneCard(t.idx());
                        if (card != null) for (String e : card.element().split("/")) elements.add(e.trim());
                    }
                    eachAtOnce(ctx, ts, ctx::removeTargetFromGame);
                    if (!ts.isEmpty() && elements.size() >= minElements) payoff.accept(ctx);
                    else ctx.logEntry("Effect: " + elements.size() + " different Element(s) among them — no " + effText);
                };
            }
        }

        // --- Remove from game + named card followup (e.g. "Remove it and Shuyin from the game") ---
        Matcher rfgNamedM = FOLLOWUP_REMOVE_FROM_GAME_AND_NAMED.matcher(primaryFollowup);
        if (rfgNamedM.find()) {
            String alsoNamed = rfgNamedM.group("named").trim();
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Remove From Game (+ " + alsoNamed + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, t -> ctx.removeTargetFromGame(t));
                ctx.removeNamedCardFromGame(alsoNamed);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Remove it from the game for as long as [Name] is on the field." (Necron) ---
        // Must precede the plain remove-from-game followup, whose pattern is a prefix of this one.
        Matcher rfgWhileM = FOLLOWUP_REMOVE_FROM_GAME_WHILE_ON_FIELD.matcher(primaryFollowup);
        if (rfgWhileM.find()) {
            String watcherName = rfgWhileM.group("name").trim();
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Remove from game while " + watcherName + " is on the field");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, t -> ctx.removeTargetFromGameWhileNamedCardOnField(t, watcherName));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Optional remove from game followup ---
        // Must precede the plain remove-from-game followup, whose pattern is a suffix of this one
        // and would remove the card without asking. Declining fizzles the effect so that an
        // enclosing "If you do so, …" sequence correctly skips its payoff (8-147S Fordola).
        if (FOLLOWUP_MAY_REMOVE_FROM_GAME.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — You may Remove From Game");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // Said of a Break Zone card in so many words: that price is next to nothing, and the
                // CPU's answer is read off the prompt (CPUOptional.costOfPrompt).
                boolean fromBz = !ts.isEmpty() && ts.stream().allMatch(t -> t.zone() == ForwardTarget.CardZone.BREAK_ZONE);
                String prompt = fromBz ? "Remove the chosen card in the Break Zone from the game?"
                        : "Remove the chosen card from the game?";
                if (ts.isEmpty() || !ctx.promptYouMay(prompt)) {
                    ctx.logEntry("  declined — nothing removed");
                    ctx.markEffectFizzled();
                    return;
                }
                eachAtOnce(ctx, ts, t -> ctx.removeTargetFromGame(t));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Remove from game followup ---
        // "Remove it from the game and <effect>" runs the joined effect after the removal. A tail
        // that does not parse on its own, or that points back at the chosen card, declines the
        // whole followup rather than removing and dropping it.
        Consumer<GameContext> rfgTail = null;
        Matcher rfgAndM = FOLLOWUP_REMOVE_FROM_GAME_AND_EFFECT.matcher(primaryFollowup);
        if (rfgAndM.matches()) {
            String rest = rfgAndM.group("rest").trim();
            if (PRONOUN_IT_THEM.matcher(rest).find()) return null;
            rfgTail = parse(Character.toUpperCase(rest.charAt(0)) + rest.substring(1) + ".", source);
            if (rfgTail == null) return null;
        }
        final Consumer<GameContext> rfgThen = rfgTail;
        // The remove-instead rider as the whole followup (21-008R Vermilion Bird l'Cie Caetuna): the
        // chosen card is only marked. Must precede the removal below, whose find() reads "remove it
        // from the game" inside this sentence.
        if (FOLLOWUP_IF_PUT_TO_BZ_THIS_TURN_RFG_INSTEAD.matcher(primaryFollowup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Remove From Game instead of Break Zone this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::markTargetRfgInsteadOfBzThisTurn);
                if (secondary != null) secondary.accept(ctx);
            };
        }
        if (FOLLOWUP_REMOVE_FROM_GAME.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Remove From Game");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // Read while the rows still hold what was picked, for the secondary that gates on
                // what the chosen card is.
                removedCards.clear();
                for (ForwardTarget t : ts) {
                    CardData card = chosenTargetCard(ctx, t);
                    if (card != null) removedCards.add(card);
                }
                // Before and after, so what a "removed from the game by this effect" secondary
                // reads is what actually went and not what was picked: a Break Zone shield can
                // refuse one of these removals, and the tally behind the counts is cumulative over
                // the source's whole game rather than per resolution.
                int beforeCards = ctx.cardsRemovedBySourceCount(source);
                int beforeChars = ctx.charactersRemovedBySourceCount(source);
                eachAtOnce(ctx, ts, t -> ctx.removeTargetFromGame(t));
                removedByEffect[0] = ctx.cardsRemovedBySourceCount(source)      - beforeCards;
                removedByEffect[1] = ctx.charactersRemovedBySourceCount(source) - beforeChars;
                if (rfgThen != null) rfgThen.accept(ctx);
                if (secondary != null) secondary.accept(ctx);
            };
        }


        // =====================================================================================
        // Play onto the field; add to hand; return to hand
        // =====================================================================================
        // --- Play onto field followup ---
        // --- "If its cost is equal to or less than the number of Job X you control, play it onto the field." ---
        // Must be checked before the generic PlayOntoField handler so the condition is enforced.
        Matcher costLeJobM = FOLLOWUP_PLAY_IF_COST_LE_JOB_COUNT.matcher(primaryFollowup);
        if (costLeJobM.matches()) {
            String condJob = costLeJobM.group("job").trim();
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Play onto Field if cost ≤ count of Job " + condJob + " you control");
                int jobCount = ctx.countSelfFieldCards(true, true, true, condJob, null);
                List<ForwardTarget> ts = selectWithinCostCeiling(ctx, jobCount, () -> selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard));
                for (ForwardTarget t : sortedByIdxDesc(ts, true) .collect(java.util.stream.Collectors.toList())) {
                    CardData card = t.isP1() ? ctx.p1BreakZoneCard(t.idx()) : ctx.p2BreakZoneCard(t.idx());
                    if (card != null && card.cost() <= jobCount) ctx.playTargetOntoField(t);
                }
                for (ForwardTarget t : sortedByIdxDesc(ts, false).collect(java.util.stream.Collectors.toList())) {
                    CardData card = t.isP1() ? ctx.p1BreakZoneCard(t.idx()) : ctx.p2BreakZoneCard(t.idx());
                    if (card != null && card.cost() <= jobCount) ctx.playTargetOntoField(t);
                }
            };
        }

        // --- "If its cost ≤ the number of [Element] [Category X] <Type> you control, play it onto [the|your] field." ---
        // 24-053H Minwu and 7-087R Exdeath. Must follow the Job branch above: a "Job X Forwards you
        // control" phrase satisfies both, and reading it here would drop the Job and count the
        // whole board. Both cards needed this for opposite reasons — Exdeath reported "?" and did
        // nothing, while Minwu's condition was being taken off the end of his sentence by a find()
        // PlayOntoField arm below, so he played a Forward of any cost at all.
        //
        // B-026 Exdeath, the plural reprint of 7-087R, says the same thing in one sentence
        // instead of two and is read through the same branch. Nothing below needed changing for
        // it: the body already walked the whole selection and gated each card on its own cost,
        // because that was the honest way to write it even when no printing chose more than one.
        Matcher costLeFieldM = FOLLOWUP_PLAY_IF_COST_LE_FIELD_COUNT.matcher(primaryFollowup.trim());
        if (!costLeFieldM.matches())
            costLeFieldM = FOLLOWUP_PLAY_ALL_AMONG_THEM_COST_LE_FIELD_COUNT.matcher(primaryFollowup.trim());
        if (costLeFieldM.matches()) {
            String  condElement  = costLeFieldM.group("element");
            String  condCategory = costLeFieldM.group("category");
            String  condTypeRaw  = costLeFieldM.group("type");
            String  condTypeLc   = condTypeRaw.toLowerCase(Locale.ROOT);
            boolean condFwd = condTypeLc.startsWith("forward")  || condTypeLc.startsWith("character");
            boolean condBkp = condTypeLc.startsWith("backup")   || condTypeLc.startsWith("character");
            boolean condMon = condTypeLc.startsWith("monster")  || condTypeLc.startsWith("character");
            // "your field" is not decoration: Exdeath chooses from either player's Break Zone, so a
            // card taken from across the table has to arrive on the resolving player's side rather
            // than back on its owner's. Minwu says "the field" and only ever reaches his own Break
            // Zone, where the two are the same placement.
            boolean ontoOwnField = "your".equalsIgnoreCase(String.valueOf(costLeFieldM.group("own")));
            String  countLabel   = (condElement != null ? condElement + " " : "")
                    + (condCategory != null ? "Category " + condCategory + " " : "") + condTypeRaw;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Play onto " + (ontoOwnField ? "your" : "the")
                        + " field if cost ≤ count of " + countLabel + " you control");
                // bothZones is what distinguishes these two cards from Minwu: both Exdeath
                // printings reach across the table for the card — 7-087R says "from either
                // player's Break Zone" and B-026 "among all Break Zones" — while Minwu says "the
                // field" and only ever reaches his own.
                int allowed = ctx.countSelfFieldCards(condFwd, condBkp, condMon,
                        null, null, condCategory, condElement);
                List<ForwardTarget> ts = selectWithinCostCeiling(ctx, allowed, () -> selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard));
                for (boolean side : new boolean[] { true, false }) {
                    for (ForwardTarget t : sortedByIdxDesc(ts, side).collect(java.util.stream.Collectors.toList())) {
                        CardData card = t.isP1() ? ctx.p1BreakZoneCard(t.idx()) : ctx.p2BreakZoneCard(t.idx());
                        if (card == null) continue;
                        if (card.cost() > allowed) {
                            ctx.logEntry("Effect: " + card.name() + " costs " + card.cost()
                                    + ", only " + allowed + " " + countLabel + " controlled — not played");
                            continue;
                        }
                        if (ontoOwnField) ctx.playTargetOntoOwnField(t);
                        else              ctx.playTargetOntoField(t);
                    }
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "You may pay 《X》. If its cost is X, play it onto the field." (Maquis 17-115R) ---
        // Read off the whole followup, ahead of the two branches below that would each see half
        // of it: the ". " split leaves "You may pay 《X》" — an offer that buys nothing — as the
        // primary, and the play as a secondary with no X to test against.
        //
        // X is the player's to name, and the only X that does anything is the chosen card's own
        // cost: any other amount pays CP and plays nothing. So the offer is made at that price,
        // through the same optional-cost primitive every other printed "you may pay" uses.
        Matcher mayPayXPlayM = FOLLOWUP_MAY_PAY_X_PLAY_IF_COST_IS_X.matcher(followup.trim());
        if (mayPayXPlayM.matches()) {
            // "onto your field" (Chaos 11-129H) names the ability user's side; "onto the field"
            // (Maquis 17-115R) leaves the card on the side its Break Zone belonged to. Both print
            // a choose from their own Break Zone, so the two land in the same place today — read
            // apart anyway, because only one of them would still be right if a printing ever
            // reached across the table for the card.
            final boolean ontoOwnField = mayPayXPlayM.group("own") != null;
            final boolean whenYouDoSo  = mayPayXPlayM.group("when") != null;
            final String  payoffText   = "if its cost is X, play it onto " + (ontoOwnField ? "your" : "the") + " field.";
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — may pay 《X》 to play it"
                        + (ontoOwnField ? " onto your field" : "") + " when X is its cost");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    CardData chosen = t.isP1() ? ctx.p1BreakZoneCard(t.idx()) : ctx.p2BreakZoneCard(t.idx());
                    if (chosen == null) continue;
                    // After "When you do so" the play is its own ability on the Stack, so the card is
                    // looked for again as it resolves, and a card that has moved is not played.
                    ctx.mayPayCostToEffect(chosen.cost(), null, 0, afterPaying(whenYouDoSo, source, payoffText,
                            chosen.cost(), paid -> {
                        CardData still = t.isP1() ? paid.p1BreakZoneCard(t.idx()) : paid.p2BreakZoneCard(t.idx());
                        if (still != chosen) {
                            paid.logEntry(chosen.name() + " is no longer where it was chosen — not played");
                            return;
                        }
                        if (ontoOwnField) paid.playTargetOntoOwnField(t); else paid.playTargetOntoField(t);
                    }));
                }
                // No secondary: this branch has consumed the whole followup, and the split's
                // second half is the same sentence it already read.
            };
        }

        // --- "If its cost is X, play it onto the field." (Leo 13-067L) ---
        // Ahead of the generic PlayOntoField handler for the reason the job-count form above is:
        // that one matches with find() and would play the chosen card whatever it cost. X is what
        // the ability's variable counter cost removed, carried here as xValue.
        if (FOLLOWUP_PLAY_IF_COST_IS_X.matcher(primaryFollowup).matches()) {
            final int requiredCost = xValue;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Play onto Field if cost is " + requiredCost);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> playFromBzIfCostIs(ctx, t, requiredCost));
                sortedByIdxDesc(ts, false).forEach(t -> playFromBzIfCostIs(ctx, t, requiredCost));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Play it onto your field." (19-127L Relm, 22-048H Nanaa Mihgo) ---
        // Ahead of the plain play-onto-field branch below, which cannot read this wording. The
        // card comes out of the opponent's Break Zone and lands on ours, so it goes through the
        // own-field primitive rather than the one that returns a card to the side it came from.
        if (FOLLOWUP_PLAY_ONTO_OWN_FIELD.matcher(primaryFollowup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Play it onto your field");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // Highest index first: each play removes a card from the Break Zone and compacts
                // it, which would otherwise shift every later pick's index.
                sortedByIdxDesc(ts, true) .forEach(ctx::playTargetOntoOwnField);
                sortedByIdxDesc(ts, false).forEach(ctx::playTargetOntoOwnField);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "If its cost is equal to the total cost of the 2 cards removed from the game, play it onto
        // the field." (11-089C Gadgeteer) --- Ahead of the plain play for the reason Faris's is.
        if (FOLLOWUP_PLAY_IF_COST_IS_TOTAL_REMOVED.matcher(primaryFollowup.trim()).matches() && zone != null) {
            return ctx -> {
                int total = ctx.cardsRemovedByThisAbilitysCost().stream().mapToInt(CardData::cost).sum();
                ctx.logChooseHeader(choosePrefix + " — play it if its cost is " + total);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    CardData c = t.isP1() ? ctx.p1BreakZoneCard(t.idx()) : ctx.p2BreakZoneCard(t.idx());
                    if (c == null || c.cost() != total) {
                        ctx.logEntry("Effect: its cost is not " + total + " — it is not played");
                        continue;
                    }
                    playOneFromBreakZone(ctx, t, zone, false, false, false, new ArrayList<>());
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "If the total of their power is N, play them onto the field." (15-012H Faris) ---
        // Ahead of the plain play below, whose find() takes the play and drops the condition. The
        // total is of the cards still chosen as it resolves: one removed in response is no longer
        // a target, so a 1000 + 2000 pair that loses its 1000 totals 2000 and plays nothing (her FAQ).
        Matcher totalPowerM = FOLLOWUP_IF_TOTAL_POWER_PLAY_ONTO_FIELD.matcher(primaryFollowup.trim());
        if (totalPowerM.matches() && zone != null) {
            int total = Integer.parseInt(totalPowerM.group("total"));
            boolean dull = totalPowerM.group("dull") != null;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — play them if their power totals " + total);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                int sum = 0;
                for (ForwardTarget t : ts) {
                    CardData c = t.isP1() ? ctx.p1BreakZoneCard(t.idx()) : ctx.p2BreakZoneCard(t.idx());
                    if (c != null) sum += c.power();
                }
                if (ts.isEmpty() || sum != total) {
                    ctx.logEntry("Effect: their power totals " + sum + ", not " + total + " — nothing is played");
                    return;
                }
                List<CardData> landed = new ArrayList<>();
                sortedByIdxDesc(ts, true) .forEach(t -> playOneFromBreakZone(ctx, t, zone, false, dull, false, landed));
                sortedByIdxDesc(ts, false).forEach(t -> playOneFromBreakZone(ctx, t, zone, false, dull, false, landed));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        if (FOLLOWUP_PLAY_ONTO_FIELD.matcher(primaryFollowup).find()) {
            // "Its auto-ability will not trigger." qualifies the play rather than following it, so
            // it is read here and not run as a secondary — see the guard that nulls it out above.
            final boolean noAutoAbility = secondaryText != null
                    && ITS_AUTO_ABILITY_WILL_NOT_TRIGGER.matcher(secondaryText).matches();
            // "Play it onto the field dull" — the find() above matches the play and would drop
            // the state it enters in.
            final boolean dull = FOLLOWUP_PLAY_ONTO_FIELD_DULL.matcher(primaryFollowup).find();
            // Reeve 16-104R's "As long as it is on the field, Reeve does not activate during your
            // Active Phase." — read here for the same reason, and nulled out of the secondary slot
            // by the same guard: "it" is the card this play is about to move, and only this branch
            // still has it.
            final boolean lockSelfWhilePlayedStands =
                    selfNotActivateWhilePlayedStandsNamesSource(secondaryText, source);
            // Check for "When it enters the field, if it is [cond], [inner]" conditional secondary.
            // A delayed auto ability (rule 11.8.17): it triggers off the card that reached the field and
            // goes on the Stack by itself.
            final Predicate<CardData> etfCond;
            final Consumer<GameContext> etfInner;
            final String etfInnerText;
            if (secondaryText != null) {
                Matcher etfM = FOLLOWUP_PLAY_ONTO_FIELD_WHEN_ENTERS_CONDITIONAL.matcher(secondaryText);
                if (etfM.matches()) {
                    Predicate<CardData> parsedCond = parseRevealCondition(etfM.group("cond").trim());
                    String innerTxt = etfM.group("inner").trim();
                    Consumer<GameContext> inner = parsedCond != null ? parse(innerTxt, source) : null;
                    etfCond      = (parsedCond != null && inner != null) ? parsedCond : null;
                    etfInner     = (parsedCond != null && inner != null) ? inner      : null;
                    etfInnerText = (parsedCond != null && inner != null) ? innerTxt   : null;
                } else {
                    etfCond = null; etfInner = null; etfInnerText = null;
                }
            } else {
                etfCond = null; etfInner = null; etfInnerText = null;
            }
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + pickGate.hint() + " — Play onto Field" + (dull ? " dull" : "")
                        + (noAutoAbility ? " (its auto-ability will not trigger)" : ""));
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard,
                        pickGate);
                // What actually reached the field, in play order. Collected only for the two riders
                // that need it, so the ordinary play costs one empty list.
                List<CardData> landedCards = new ArrayList<>();
                boolean trackLanded = lockSelfWhilePlayedStands || etfCond != null;
                sortedByIdxDesc(ts, true) .forEach(t ->
                        playOneFromBreakZone(ctx, t, zone, noAutoAbility, dull, trackLanded, landedCards));
                sortedByIdxDesc(ts, false).forEach(t ->
                        playOneFromBreakZone(ctx, t, zone, noAutoAbility, dull, trackLanded, landedCards));
                // Armed off the card that landed, not the one that was picked: a play the board
                // refused leaves it in the Break Zone, and "as long as it is on the field" is false
                // of a card that never got there. The sentence says "it", singular, and its one
                // printing picks one -- so the first is the warden.
                if (lockSelfWhilePlayedStands && !landedCards.isEmpty())
                    ctx.sourceDoesNotActivateWhileWardenOnField(source, landedCards.get(0));
                if (etfCond != null && etfInner != null) {
                    boolean anyMatched = landedCards.stream().anyMatch(etfCond);
                    if (anyMatched) {
                        ctx.logEntry("ETF Condition met — " + etfInnerText);
                        ctx.triggerWhenYouDoSo(source, etfInnerText, 0, etfInner);
                    }
                } else if (secondary != null) {
                    secondary.accept(ctx);
                }
            };
        }

        // --- Add to hand followup ---
        Matcher addToHandM = FOLLOWUP_ADD_TO_HAND.matcher(primaryFollowup);
        if (addToHandM.find()) {
            // "…, then discard 1 card" (27-067C Pictomancer (XIV)) and "… and draw 1 card" (23-113R
            // Leviathan) put a second effect inside the add's own sentence, so it falls under the
            // same "If" and runs after the add, ahead of the next sentence. A tail that does not
            // read leaves the ability unread rather than adding the card without its price.
            String addTail = primaryFollowup.substring(addToHandM.end()).trim();
            final Consumer<GameContext> afterAdd;
            if (addTail.isEmpty() || addTail.matches("[.!]")) {
                afterAdd = null;
            } else {
                Matcher thenM = FOLLOWUP_ADD_TO_HAND_THEN.matcher(addTail);
                if (!thenM.matches()) return null;
                afterAdd = parse(cap(thenM.group("eff").trim()) + ".", source);
                if (afterAdd == null) return null;
            }
            // Detect a conditional secondary that depends on the added card, e.g.
            // "If it is a Card Name Tifa, …" or "If the added card is not a Category II card, …".
            // When matched, the inner effect runs only if the chosen card satisfies the condition,
            // and the generic secondary parse is suppressed.
            final Predicate<CardData> addedCardCond;
            final Consumer<GameContext> conditionalInner;
            final String conditionalInnerText;
            // "…, play it onto the field instead" acts on the card this ability just chose, so it
            // is applied to that target rather than parsed as a standalone sentence. A standalone
            // parse resolves the bare "it" against the source card instead: 24-085C Mid was playing
            // Mid (XVI) out of the Break Zone rather than the Cidolfus it had chosen, and adding
            // that Cidolfus to hand as well, because "instead" replaced nothing.
            final BiConsumer<GameContext, List<ForwardTarget>> conditionalOnTarget;
            if (secondaryText != null) {
                Matcher condM = FOLLOWUP_ADD_TO_HAND_CONDITIONAL_SECONDARY.matcher(secondaryText);
                if (condM.matches()) {
                    Predicate<CardData> cond = parseRevealCondition(condM.group("cond").trim());
                    String innerTxt = condM.group("inner").trim();
                    Matcher addedInsteadM = FOLLOWUP_ADD_TO_HAND_INNER_INSTEAD.matcher(innerTxt);
                    BiConsumer<GameContext, List<ForwardTarget>> onTarget =
                            cond != null && addedInsteadM.matches()
                                    ? parseTargetAction(addedInsteadM.group("action").trim(), xValue)
                                    : null;
                    // Only one of the two runs. The standalone parse is consulted just when the
                    // inner effect is not a replacement acting on the chosen card — 26-071C
                    // Sheiran's cost reduction names its own card and needs no target.
                    Consumer<GameContext> inner =
                            (cond != null && onTarget == null) ? parse(innerTxt, source) : null;
                    boolean readable = cond != null && (onTarget != null || inner != null);
                    addedCardCond        = readable ? cond     : null;
                    conditionalInner     = readable ? inner    : null;
                    conditionalOnTarget  = readable ? onTarget : null;
                    conditionalInnerText = readable ? innerTxt : null;
                } else {
                    addedCardCond        = null;
                    conditionalInner     = null;
                    conditionalOnTarget  = null;
                    conditionalInnerText = null;
                }
            } else {
                addedCardCond        = null;
                conditionalInner     = null;
                conditionalOnTarget  = null;
                conditionalInnerText = null;
            }
            // No printing pairs the two, and which runs first would be a guess.
            if (afterAdd != null && addedCardCond != null) return null;

            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Add to Hand");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // Peek at chosen cards before they leave the Break Zone so the conditional
                // secondary can inspect them.
                List<CardData> chosenCards = new ArrayList<>();
                List<ForwardTarget> matched = new ArrayList<>();
                if (addedCardCond != null) {
                    for (ForwardTarget t : ts) {
                        CardData c = t.isP1() ? ctx.p1BreakZoneCard(t.idx()) : ctx.p2BreakZoneCard(t.idx());
                        if (c == null) continue;
                        chosenCards.add(c);
                        if (addedCardCond.test(c)) matched.add(t);
                    }
                }

                if (conditionalOnTarget != null) {
                    if (!matched.isEmpty())
                        ctx.logEntry("Condition met (added card) — " + conditionalInnerText);
                    // One descending pass covering both outcomes, target by target. Adding a card
                    // to hand and playing one both take it out of the Break Zone, so every index
                    // below it shifts; running the two groups as separate passes would leave the
                    // second acting on rows that had moved.
                    sortedByIdxDesc(ts, true) .forEach(t -> addToHandOrReplace(ctx, t, matched, conditionalOnTarget));
                    sortedByIdxDesc(ts, false).forEach(t -> addToHandOrReplace(ctx, t, matched, conditionalOnTarget));
                    return;
                }

                sortedByIdxDesc(ts, true) .forEach(t -> ctx.addTargetToHand(t));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.addTargetToHand(t));
                if (afterAdd != null) afterAdd.accept(ctx);

                if (addedCardCond != null && conditionalInner != null) {
                    boolean anyMatched = chosenCards.stream().anyMatch(addedCardCond);
                    if (anyMatched) {
                        ctx.logEntry("Condition met (added card) — " + conditionalInnerText);
                        conditionalInner.accept(ctx);
                    }
                } else if (secondary != null) {
                    secondary.accept(ctx);
                }
            };
        }

        // --- Return it and [NamedCard] to their owners' hands ---
        Matcher retNamedM = FOLLOWUP_RETURN_AND_NAMED_TO_OWNERS_HAND.matcher(primaryFollowup);
        if (retNamedM.find()) {
            String alsoNamed = retNamedM.group("named").trim();
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Return to owner's hand (+ " + alsoNamed + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                returnTargetsToOwnersHand(ctx, ts);
                ctx.returnNamedCardToOwnersHand(alsoNamed);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "If its cost ≤ number of cards in your hand, return to owner's hand" (Leviathan EX Burst) ---
        if (FOLLOWUP_RETURN_IF_COST_LE_HAND.matcher(strippedPrimaryFollowup).matches()) {
            return ctx -> {
                int handSize = ctx.yourHandSize();
                ctx.logChooseHeader(choosePrefix + " — Return to owner's hand if cost ≤ hand size (" + handSize + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // Filter to eligible-by-cost targets first (indices are still valid here, before any
                // removal), then return them highest-index-first per side to avoid index shifting.
                List<ForwardTarget> toReturn = new ArrayList<>();
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) continue;
                    CardData card = t.isP1() ? ctx.p1Forward(t.idx()) : ctx.p2Forward(t.idx());
                    if (card == null || card.cost() > handSize) {
                        if (card != null) ctx.logEntry("Cost " + card.cost() + " > hand size " + handSize + " — condition not met");
                        continue;
                    }
                    ctx.logEntry("Cost " + card.cost() + " ≤ hand size " + handSize + " — returning to hand");
                    toReturn.add(t);
                }
                returnTargetsToOwnersHand(ctx, toReturn);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Return to owner's hand followup ---
        if (FOLLOWUP_RETURN_TO_OWNERS_HAND.matcher(strippedPrimaryFollowup).find()) {
            // What the return buys, if anything — 5-067R Miounne's "If you do so, draw 1 card." —
            // which the CPU weighs when the card it chose is its own.
            final String returnBuys = secondaryText;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Return to owner's hand");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                Consumer<GameContext> doReturn = ctx2 -> {
                    returnTargetsToOwnersHand(ctx2, ts);
                    if (secondary != null) secondary.accept(ctx2);
                };
                if (followupIsOptional && !ts.isEmpty())
                    ctx.playerMayDoEffectOn("Return it to its owner's hand?", ts, returnBuys, doReturn);
                else if (!followupIsOptional) doReturn.accept(ctx);
            };
        }

        // --- Return to your hand followup ---
        if (FOLLOWUP_RETURN_TO_YOUR_HAND.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Return to your hand");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true)
                        .filter(t -> t.zone() == ForwardTarget.CardZone.FORWARD)
                        .forEach(t -> ctx.returnP1ForwardToHand(t.idx()));
                if (secondary != null) secondary.accept(ctx);
            };
        }


        // =====================================================================================
        // Put on the top or bottom of a deck
        // =====================================================================================
        // --- Put at top or bottom of owner's deck followup (player chooses) ---
        if (FOLLOWUP_PUT_TOP_OR_BOTTOM_OF_DECK.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Put at top or bottom of owner's deck (player chooses)");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) continue;
                    if (t.isP1()) {
                        String cardName = ctx.p1Forward(t.idx()).name();
                        boolean toTop = ctx.askTopOrBottom(cardName);
                        if (toTop) ctx.returnP1ForwardToDeckTop(t.idx());
                        else       ctx.returnP1ForwardToDeckBottom(t.idx());
                    } else {
                        String cardName = ctx.p2Forward(t.idx()).name();
                        boolean toTop = ctx.askTopOrBottom(cardName);
                        if (toTop) ctx.returnP2ForwardToDeckTop(t.idx());
                        else       ctx.returnP2ForwardToDeckBottom(t.idx());
                    }
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Put at bottom of owner's deck followup ---
        if (FOLLOWUP_PUT_BOTTOM_OF_DECK.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Put at bottom of owner's deck");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // Highest index first, per side. A ForwardTarget is a slot, and the zone list closes
                // up behind each removal — walking in selection order sent the second and third
                // picks of Belgemine 24-052L's "up to 3 Forwards" to whichever cards had slid into
                // their indices. Every other multi-target branch uses this helper for the reason.
                sortedByIdxDesc(ts, true)
                        .filter(t -> t.zone() == ForwardTarget.CardZone.FORWARD)
                        .forEach(t -> ctx.returnP1ForwardToDeckBottom(t.idx()));
                sortedByIdxDesc(ts, false)
                        .filter(t -> t.zone() == ForwardTarget.CardZone.FORWARD)
                        .forEach(t -> ctx.returnP2ForwardToDeckBottom(t.idx()));
                for (ForwardTarget t : ts)
                    if (t.zone() == ForwardTarget.CardZone.BACKUP) ctx.putBackupTargetOnDeck(t, true);
                // 30-087C Eiko, 24-009R Joshua: a card chosen in the Break Zone.
                for (boolean side : new boolean[] { true, false })
                    sortedByIdxDesc(ts, side).filter(t -> t.zone() == ForwardTarget.CardZone.BREAK_ZONE)
                            .forEach(ctx::putBreakZoneTargetOnBottomOfDeck);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Conditional power-vs-source "put on top of deck" followup (e.g. Wakka) ---
        Matcher ifPowerCmpSourceM = FOLLOWUP_IF_POWER_CMP_SOURCE_PUT_ON_DECK_TOP.matcher(primaryFollowup);
        if (ifPowerCmpSourceM.find()) {
            boolean wantLessOrEqual = "less".equalsIgnoreCase(ifPowerCmpSourceM.group("cmp"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Conditional power check vs source, put on top of owner's deck");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // Find source card's current effective power on the field
                int sourcePower = source.power();
                outer:
                for (int pi = 0; pi <= 1; pi++) {
                    boolean p1 = pi == 0;
                    int cnt = p1 ? ctx.p1ForwardCount() : ctx.p2ForwardCount();
                    for (int i = 0; i < cnt; i++) {
                        if ((p1 ? ctx.p1Forward(i) : ctx.p2Forward(i)) == source) {
                            sourcePower = ctx.effectiveTargetPower(
                                    new ForwardTarget(p1, i, ForwardTarget.CardZone.FORWARD));
                            break outer;
                        }
                    }
                }
                final int sp = sourcePower;
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) continue;
                    int targetPower = ctx.effectiveTargetPower(t);
                    boolean condMet = wantLessOrEqual ? targetPower <= sp : targetPower >= sp;
                    if (condMet) {
                        ctx.logEntry("  power " + targetPower + (wantLessOrEqual ? " ≤ " : " ≥ ") + sp + " — bounced to deck top");
                        if (t.isP1()) ctx.returnP1ForwardToDeckTop(t.idx());
                        else          ctx.returnP2ForwardToDeckTop(t.idx());
                    } else {
                        ctx.logEntry("  power " + targetPower + (wantLessOrEqual ? " > " : " < ") + sp + " — condition not met, no effect");
                    }
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Put on top of your own deck followup (Break Zone salvage) ---
        // Must precede the owner's-deck followup below only in spirit — the two phrasings are
        // disjoint ("your deck" vs "its owner's deck") — but they are kept adjacent so the pair
        // stays visible as one decision.
        Matcher topOwnDeckM = FOLLOWUP_PUT_TOP_OF_YOUR_DECK.matcher(primaryFollowup);
        if (topOwnDeckM.find()) {
            boolean optional = topOwnDeckM.group("may") != null;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Put on top of your deck");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (!ts.isEmpty() && optional
                        && !ctx.promptYouMay("Put the chosen card on top of your deck?")) {
                    ctx.logEntry("  declined — card stays in the Break Zone");
                } else {
                    // Descending index order: each removal shifts the Break Zone entries after it.
                    sortedByIdxDesc(ts, true).forEach(ctx::putBreakZoneTargetOnTopOfDeck);
                    sortedByIdxDesc(ts, false).forEach(ctx::putBreakZoneTargetOnTopOfDeck);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Put at bottom of your own deck, with a second effect in the same clause (Scholar) ---
        // Kept ahead of the plain form below for readability; the two cannot both match, since that
        // pattern's lookahead declines any text continuing with "and".
        Matcher bottomThenM = FOLLOWUP_PUT_BOTTOM_OF_YOUR_DECK_AND_THEN.matcher(primaryFollowup);
        if (bottomThenM.find()) {
            String alsoText = bottomThenM.group("also").trim();
            Consumer<GameContext> alsoFn = parse(alsoText, source);
            // Falling through when the trailing effect has no parser is deliberate: burying the
            // chosen card and dropping the rest is a half-applied effect, and the unimplemented
            // followup warning at the end of this method is the honest outcome.
            if (alsoFn != null) {
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — Put at bottom of your deck, then: " + alsoText);
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    // Descending index order: each removal shifts the Break Zone entries after it.
                    sortedByIdxDesc(ts, true).forEach(ctx::putBreakZoneTargetOnBottomOfDeck);
                    sortedByIdxDesc(ts, false).forEach(ctx::putBreakZoneTargetOnBottomOfDeck);
                    // Runs even when nothing was chosen: Scholar's "choose up to 1" permits zero,
                    // and the trailing clause is a second instruction of the same effect, not a
                    // consequence of the first ("when you do so" would be the conditional wording).
                    alsoFn.accept(ctx);
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- Put at bottom of your own deck followup (Break Zone burial) ---
        // The twin of the block above, kept adjacent for the same reason: "your deck" and "its
        // owner's deck" are disjoint phrasings that read as one decision.
        Matcher bottomOwnDeckM = FOLLOWUP_PUT_BOTTOM_OF_YOUR_DECK.matcher(primaryFollowup);
        if (bottomOwnDeckM.find()) {
            boolean optional = bottomOwnDeckM.group("may") != null;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Put at bottom of your deck");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (!ts.isEmpty() && optional
                        && !ctx.promptYouMay("Put the chosen card at the bottom of your deck?")) {
                    ctx.logEntry("  declined — card stays in the Break Zone");
                } else {
                    // Descending index order: each removal shifts the Break Zone entries after it.
                    sortedByIdxDesc(ts, true).forEach(ctx::putBreakZoneTargetOnBottomOfDeck);
                    sortedByIdxDesc(ts, false).forEach(ctx::putBreakZoneTargetOnBottomOfDeck);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Put on top of owner's deck followup ---
        if (FOLLOWUP_PUT_TOP_OF_DECK.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Put on top of owner's deck");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() == ForwardTarget.CardZone.BACKUP) { ctx.putBackupTargetOnDeck(t, false); continue; }
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) continue;
                    if (t.isP1()) ctx.returnP1ForwardToDeckTop(t.idx());
                    else          ctx.returnP2ForwardToDeckTop(t.idx());
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Put under top N cards of owner's deck followup ---
        Matcher underTopM = FOLLOWUP_PUT_UNDER_TOP_OF_DECK.matcher(primaryFollowup);
        if (underTopM.find()) {
            int underPos = underTopM.group("numword") != null ? 4 : 1;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Put under top " + underPos + " card(s) of owner's deck");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) continue;
                    if (t.isP1()) ctx.returnP1ForwardUnderDeckTop(t.idx(), underPos);
                    else          ctx.returnP2ForwardUnderDeckTop(t.idx(), underPos);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }


        // =====================================================================================
        // Block restrictions
        // =====================================================================================
        // --- Cannot block followup ---
        if (FOLLOWUP_CANNOT_BLOCK.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Cannot block this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) { ctx.limitActingForward(t, GameContext.CombatLimit.CANNOT_BLOCK); continue; }
                    if (t.isP1()) ctx.setP1ForwardCannotBlock(t.idx());
                    else          ctx.setP2ForwardCannotBlock(t.idx());
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Cannot be blocked followup ---
        if (FOLLOWUP_CANNOT_BE_BLOCKED.matcher(primaryFollowup).find()) {
            Matcher bm = FOLLOWUP_CANNOT_BE_BLOCKED.matcher(primaryFollowup);
            bm.find();
            String bCostStr  = bm.group("costval");
            String bCostCmp  = bm.group("costcmp");
            final int   bCostVal = bCostStr != null ? Integer.parseInt(bCostStr) : -1;
            final boolean bIsMore = "more".equalsIgnoreCase(bCostCmp);
            String bCostLabel = bCostVal >= 0 ? " by cost " + bCostVal + " or " + bCostCmp : "";
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Cannot be blocked" + bCostLabel + " this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) {
                        if (bCostVal >= 0) ctx.limitActingForwardBlockedByCost(t, bCostVal, bIsMore);
                        else               ctx.limitActingForward(t, GameContext.CombatLimit.CANNOT_BE_BLOCKED);
                        continue;
                    }
                    if (bCostVal >= 0) {
                        if (t.isP1()) ctx.setP1ForwardCannotBeBlockedByCost(t.idx(), bCostVal, bIsMore);
                        else          ctx.setP2ForwardCannotBeBlockedByCost(t.idx(), bCostVal, bIsMore);
                    } else {
                        if (t.isP1()) ctx.setP1ForwardCannotBeBlocked(t.idx());
                        else          ctx.setP2ForwardCannotBeBlocked(t.idx());
                    }
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Only blocked by Forward of cost ≤ own cost followup ---
        if (FOLLOWUP_ONLY_BLOCKED_BY_COST_LE_OWN.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Can only be blocked by a Forward of cost ≤ its own this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) {
                        ctx.limitActingForwardBlockedByCost(t, ctx.targetCard(t).cost() + 1, true);
                        continue;
                    }
                    int ownCost = (t.isP1() ? ctx.p1Forward(t.idx()) : ctx.p2Forward(t.idx())).cost();
                    if (t.isP1()) ctx.setP1ForwardCannotBeBlockedByCost(t.idx(), ownCost + 1, true);
                    else          ctx.setP2ForwardCannotBeBlockedByCost(t.idx(), ownCost + 1, true);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Until the end of the turn, it gains "[quoted ability]"" (Behemoth 24-084R) ---
        // Granted verbatim, the way the must-block branches below store their sentence, so the
        // reader sees exactly what a printing of the same ability would say — including the
        // "this Forward" self-reference, which DamageResolver resolves against the holder.
        //
        // Deliberately narrow: only a quotation the engine actually reads is claimed here. A grant
        // of anything else falls through the chain and stays visibly unhandled, rather than being
        // accepted and resolving as a no-op.
        Matcher grantQuoted = FOLLOWUP_GAINS_QUOTED_ABILITY_UNTIL_EOT.matcher(primaryFollowup);
        String grantedQuotation = grantQuoted.find() ? quotedGrantUntilEot(grantQuoted) : null;
        if (grantedQuotation != null) {
            final String granted = grantedQuotation;
            if (AutoAbilityTriggers.FA_OUTGOING_DAMAGE_TO_OPPONENT_SETS_TO.matcher(granted).matches()) {
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — gains \"" + granted + "\" this turn");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    for (ForwardTarget t : ts) {
                        if (t.zone() != ForwardTarget.CardZone.FORWARD) continue;
                        ctx.grantFieldAbilityUntilEndOfTurn(t, granted);
                    }
                    if (secondary != null) secondary.accept(ctx);
                };
            }
            // "This Forward cannot be blocked by a Forward of cost N or more." — 23-049C Ninja and
            // 25-041C Thief. Written into the per-Forward this-turn block store rather than granted
            // verbatim, because that is where the printed wording and Arc 5-052H's unquoted one
            // already live, and p1AttackerCostFiltersExclude reads exactly that store. One
            // representation per rule keeps a granted restriction from being honoured differently
            // from a printed one.
            int[] nbGrant = grantedThisForwardCannotBeBlockedByCost(granted);
            if (nbGrant != null) {
                final int     gCost = nbGrant[0];
                final boolean gMore = nbGrant[1] == 1;
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — cannot be blocked by a Forward of cost "
                            + gCost + " or " + (gMore ? "more" : "less") + " this turn");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    for (ForwardTarget t : ts) {
                        if (t.zone() != ForwardTarget.CardZone.FORWARD) { ctx.limitActingForwardBlockedByCost(t, gCost, gMore); continue; }
                        if (t.isP1()) ctx.setP1ForwardCannotBeBlockedByCost(t.idx(), gCost, gMore);
                        else          ctx.setP2ForwardCannotBeBlockedByCost(t.idx(), gCost, gMore);
                    }
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- Must block a named attacker followup (Dio 26-075C) ---
        // Kept ahead of the plain must-block branch below: that one compels the chosen Forward
        // against every attacker, which is a strictly harsher reading of this text. The two
        // quoted wordings do not currently overlap, but the ordering makes the intent explicit.
        Matcher mbNamed = FOLLOWUP_GAINS_MUST_BLOCK_NAMED_UNTIL_EOT.matcher(primaryFollowup);
        if (mbNamed.find()) {
            String attackerName = mbNamed.group("cardname").trim();
            // Stored verbatim so MainWindow's block rules read it exactly as they read a printed
            // "This Forward must block [name] if possible." — see FA_THIS_FORWARD_MUST_BLOCK_NAMED.
            String granted = "This Forward must block " + attackerName + " if possible.";
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Must block " + attackerName + " if possible this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) continue;
                    ctx.grantFieldAbilityUntilEndOfTurn(t, granted);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Select 1 Counter placed on it, and place 1 additional Counter of the same type." ---
        // Gestahlian Empire Cid 11-026H. Which counter is copied is the player's call, so the
        // primitive asks whenever the Monster carries more than one kind.
        if (FOLLOWUP_SELECT_COUNTER_AND_ADD_SAME_TYPE.matcher(primaryFollowup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — duplicate 1 Counter already on it");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::duplicateOneCounterOnTarget);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Select 1 Counter placed on it. Double all Counters of the same type." ---
        // Naja Salaheem 14-050R, the sibling of the branch above and asking the same question. Only
        // the payoff differs: that one adds a counter, this one adds the whole pile of the chosen
        // type again.
        //
        // Matched against the whole followup rather than {@code primaryFollowup}, because Naja
        // prints the selection and the payoff as two sentences where 11-026H joins them with a
        // comma. The primary/secondary split cuts between them, leaving a primary that names a
        // Counter and a secondary that acts on one, neither of which means anything alone. That is
        // why this branch also does not run {@code secondary} — the text it was carved from is
        // already being handled here in full.
        if (FOLLOWUP_SELECT_COUNTER_AND_DOUBLE_SAME_TYPE.matcher(followup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — double 1 type of Counter already on it");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::doubleOneCounterTypeOnTarget);
            };
        }

        // --- Must block a named attacker, stated inline (Lightning 1-141L, Galuf 7-067L) ---
        // Same compulsion the branch above grants through a quotation, so it stores the same
        // sentence and lands in the same place; only the printed wording differs. Kept ahead of
        // the plain must-block branch for the reason that one is: this reading is the narrower.
        Matcher mbInline = FOLLOWUP_MUST_BLOCK_NAMED_INLINE.matcher(primaryFollowup);
        if (mbInline.find()) {
            String attackerName = mbInline.group("cardname").trim();
            String granted = "This Forward must block " + attackerName + " if possible.";
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Must block " + attackerName + " if possible this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) continue;
                    ctx.grantFieldAbilityUntilEndOfTurn(t, granted);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Must block followup ---
        if (FOLLOWUP_MUST_BLOCK.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Must block if possible this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) continue;
                    if (t.isP1()) ctx.setP1ForwardMustBlock(t.idx());
                    else          ctx.setP2ForwardMustBlock(t.idx());
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }


        // =====================================================================================
        // Attack restrictions and quoted attack locks
        // =====================================================================================
        // --- Cannot attack (this turn) followup ---
        if (FOLLOWUP_CANNOT_ATTACK.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Cannot attack this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) { ctx.limitActingForward(t, GameContext.CombatLimit.CANNOT_ATTACK); continue; }
                    if (t.isP1()) ctx.setP1ForwardCannotAttack(t.idx());
                    else          ctx.setP2ForwardCannotAttack(t.idx());
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Cannot attack until end of opponent's/next turn (persistent) followup ---
        // 7-061H Wind Drake. Order against the branch above does not matter: each pattern pins its
        // own duration, so neither finds inside the other's text.
        if (FOLLOWUP_CANNOT_ATTACK_PERSISTENT.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Cannot attack until end of next turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) { ctx.limitActingForward(t, GameContext.CombatLimit.CANNOT_ATTACK_LASTING); continue; }
                    if (t.isP1()) ctx.setP1ForwardCannotAttackPersistent(t.idx());
                    else          ctx.setP2ForwardCannotAttackPersistent(t.idx());
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Until the end of the turn, it gains "<clause>" and <Self> gains +N power." ---
        // Azul 23-077H. Must precede the must-attack branch below: the compulsion it hands out is
        // spelled "must attack once per turn", which that branch's pattern does not read, so left
        // to the chain the whole followup fell through to the unimplemented warning and the choose
        // resolved as a bare target selection.
        //
        // Declines rather than half-applying when either half does not check out — a quoted clause
        // this engine cannot enforce, or a power clause naming a card other than the source — for
        // the reason permanentGrantForClause gives: an inert grant reports as handled, while an
        // unparsed one stays visible.
        Matcher grantAndPayM = FOLLOWUP_GAINS_QUOTED_EOT_AND_SELF_POWER_BOOST.matcher(primaryFollowup.trim());
        if (source != null && grantAndPayM.matches()
                && grantAndPayM.group("self").trim().equalsIgnoreCase(source.name())) {
            String  quoted    = grantAndPayM.group("quoted").trim();
            int     selfBoost = Integer.parseInt(grantAndPayM.group("amount"));
            Matcher mustAtkM  = GRANTED_MUST_ATTACK_ONCE_PER_TURN.matcher(quoted);
            if (mustAtkM.matches()
                    && GRANTED_CLAUSE_SELF_SUBJECT.matcher(mustAtkM.group("subj").trim()).matches()) {
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — must attack once per turn this turn; "
                            + source.name() + " gains +" + selfBoost + " power");
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                            jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    ts.forEach(ctx::grantMustAttackOncePerTurnUntilEndOfTurn);
                    // Paid whether or not a Forward was there to be compelled: the sentence promises
                    // the boost outright, and Azul is the one card printing it.
                    ctx.boostSourceForward(source, selfBoost, EnumSet.noneOf(CardData.Trait.class));
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- "Until the end of the turn, it gains "<clause>" and "<clause>"." ---
        // Tulien 21-072H, handing the chosen Forward both compulsions at once. Beside the Azul
        // branch above and ahead of the plain must-attack branch below for the same reason: the
        // compulsions are spelled the way a printed field ability spells them ("This Forward must
        // attack once per turn if possible."), which neither of the plain branches reads, so the
        // whole followup fell through to the unimplemented warning and the choose resolved as a
        // bare target selection.
        //
        // Declines rather than half-applying when either clause fails to check out, as the Azul
        // branch does: a grant this engine cannot enforce reports as handled while an unparsed one
        // stays visible.
        if (isMustAttackAndMustBlockGrant(primaryFollowup)) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — must attack once per turn and must block, until end of turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) continue;
                    ctx.grantMustAttackOncePerTurnUntilEndOfTurn(t);
                    if (t.isP1()) ctx.setP1ForwardMustBlock(t.idx());
                    else          ctx.setP2ForwardMustBlock(t.idx());
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Must attack (this turn) followup ---
        if (FOLLOWUP_MUST_ATTACK.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Must attack if possible this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) continue;
                    if (t.isP1()) ctx.setP1ForwardMustAttack(t.idx());
                    else          ctx.setP2ForwardMustAttack(t.idx());
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Cannot attack or block, and damage becomes 0, this turn (5-081C Cockatrice) ---
        // Ahead of both halves' own branches, for the reason the Kitone note below gives: each of
        // them finds its own clause inside this sentence and would silently drop the other.
        if (FOLLOWUP_CANNOT_ATTACK_OR_BLOCK_AND_NEGATE_DAMAGE.matcher(primaryFollowup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Cannot attack or block, and damage becomes 0, this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    // Keyed by card so the lock holds wherever the chosen Character sits — the
                    // same reason the Kitone branch below uses this route rather than the row
                    // indices the plain cannot-attack-or-block branch sets.
                    ctx.setTargetCannotAttackOrBlockThisTurn(t);
                    ctx.shieldAllIncomingDamageThisTurn(t);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Cannot attack or block (this turn) followup ---
        // --- Cannot attack or block, and cannot use action abilities, this turn (Kitone) ---
        // Must precede the plain cannot-attack-or-block branch below: both scan with find(), and
        // that one would claim the first clause and drop the action-ability lock.
        if (FOLLOWUP_CANNOT_ATTACK_OR_BLOCK_AND_NO_ACTION_ABILITIES.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Cannot attack, block or use action abilities this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    // Both halves are keyed by card, so they hold wherever the chosen Character
                    // sits — including a Backup or Monster that only becomes a Forward later.
                    ctx.setTargetCannotAttackOrBlockThisTurn(t);
                    ctx.setTargetCannotUseActionAbilitiesThisTurn(t);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        if (FOLLOWUP_CANNOT_ATTACK_OR_BLOCK.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Cannot attack or block this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) { ctx.setTargetCannotAttackOrBlockThisTurn(t); continue; }
                    if (t.isP1()) { ctx.setP1ForwardCannotAttack(t.idx()); ctx.setP1ForwardCannotBlock(t.idx()); }
                    else          { ctx.setP2ForwardCannotAttack(t.idx()); ctx.setP2ForwardCannotBlock(t.idx()); }
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Cannot attack or block until end of opponent's/next turn (persistent) followup ---
        if (FOLLOWUP_CANNOT_ATTACK_OR_BLOCK_PERSISTENT.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Cannot attack or block until end of next turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    if (t.zone() != ForwardTarget.CardZone.FORWARD) {
                        ctx.limitActingForward(t, GameContext.CombatLimit.CANNOT_ATTACK_LASTING,
                                GameContext.CombatLimit.CANNOT_BLOCK_LASTING);
                        continue;
                    }
                    if (t.isP1()) ctx.setP1ForwardCannotAttackOrBlockPersistent(t.idx());
                    else          ctx.setP2ForwardCannotAttackOrBlockPersistent(t.idx());
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }


        // =====================================================================================
        // Power boosts
        // =====================================================================================
        // --- Board-wide power-becomes: "All the Forwards' power become N until end of turn" ---
        // Must precede the single-target branch below, which scans with find(). 15-053H Diabolos
        // reaches this as the upgraded half of its cast-count gate, where the choose still happens
        // — the card names a target and then overrides every Forward's power, so the selection is
        // kept for the "when chosen" triggers that watch it.
        Matcher allBecomesM = FOLLOWUP_ALL_FORWARDS_POWER_BECOMES.matcher(primaryFollowup.trim());
        if (allBecomesM.matches()) {
            int allPower = Integer.parseInt(allBecomesM.group("power"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " → all Forwards' base power becomes " + allPower);
                selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ctx.setAllForwardsBasePower(allPower);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Power-becomes followup: "Its power becomes N until end of turn", either word order ---
        Matcher becomesM = FOLLOWUP_POWER_BECOMES.matcher(primaryFollowup);
        if (becomesM.find()) {
            int targetPower = powerBecomesAmount(becomesM);
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " → base power becomes " + targetPower);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // Descending order: dropping to the new power can break a Forward, which shifts
                // the indices of every target above it in the same zone.
                eachAtOnce(ctx, ts, t -> ctx.setTargetBasePower(t, targetPower));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Power boost followup (standard order: "it/they gains +N power [, traits] until…") ---
        Matcher boostM = FOLLOWUP_POWER_BOOST.matcher(primaryFollowup);
        if (boostM.find()) {
            int boost = Integer.parseInt(boostM.group(1));
            EnumSet<CardData.Trait> traits = parseTraits(boostM.group(2));
            String logSuffix = boostLogSuffix(boost, traits);
            // 5-077H Carbuncle prints its duration in this order. The gate needs the targets the
            // boost chose, so it is read here; the generic secondary would return the card ungated.
            BiConsumer<GameContext, List<ForwardTarget>> powerReturn = conditionalPowerReturn(secondaryText);
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + logSuffix);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.boostTarget(t, boost, traits));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.boostTarget(t, boost, traits));
                if (powerReturn != null) powerReturn.accept(ctx, ts);
                else if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Power boost for each [element | Category X] [type] you control (must precede plain UNTIL boost) ---
        Matcher boostForEachM = FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH.matcher(primaryFollowup);
        if (boostForEachM.find()) {
            boolean untilPrefix = boostForEachM.group("amount") != null;
            int    perUnit    = Integer.parseInt(untilPrefix ? boostForEachM.group("amount") : boostForEachM.group("amount2"));
            String srcElem    = untilPrefix ? boostForEachM.group("element")  : boostForEachM.group("element2");
            String srcCat     = untilPrefix ? boostForEachM.group("category") : boostForEachM.group("category2");
            String srcTypeRaw = untilPrefix ? boostForEachM.group("chartype") : boostForEachM.group("chartype2");
            String srcType    = srcTypeRaw.toLowerCase();
            boolean cntFwd    = srcType.startsWith("forward") || srcType.startsWith("character");
            boolean cntBkp    = srcType.startsWith("backup")  || srcType.startsWith("character");
            boolean cntMon    = srcType.startsWith("monster")  || srcType.startsWith("character");
            String logSuffix  = " +" + perUnit + "×[" + (srcElem != null ? srcElem + " " : "")
                              + (srcCat != null ? "Category " + srcCat + " " : "") + srcTypeRaw + " you control] until EOT";
            return ctx -> {
                int n      = ctx.countSelfFieldCards(cntFwd, cntBkp, cntMon, null, null, srcCat, srcElem);
                int boost  = perUnit * n;
                ctx.logChooseHeader(choosePrefix + logSuffix + " (n=" + n + ", boost=" + boost + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.boostTarget(t, boost, noTraits));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.boostTarget(t, boost, noTraits));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Power boost for each Job [name] you control (must precede plain UNTIL boost) ---
        Matcher boostForEachJobM = FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH_JOB.matcher(primaryFollowup);
        if (boostForEachJobM.find()) {
            boolean untilPrefixJ = boostForEachJobM.group("amount") != null;
            int    perUnitJ  = Integer.parseInt(untilPrefixJ ? boostForEachJobM.group("amount") : boostForEachJobM.group("amount2"));
            String jobBracket = untilPrefixJ ? boostForEachJobM.group("jobb") : boostForEachJobM.group("jobb2");
            String jobWritten = untilPrefixJ ? boostForEachJobM.group("jobw") : boostForEachJobM.group("jobw2");
            String jobTypeStr = untilPrefixJ ? boostForEachJobM.group("jobt") : boostForEachJobM.group("jobt2");
            String jobNameJ   = (jobBracket != null ? jobBracket : jobWritten).trim();
            boolean jwFwd = jobTypeStr == null || jobTypeStr.matches("(?i)Forwards?");
            boolean jwBkp = jobTypeStr == null || jobTypeStr.matches("(?i)Backups?");
            boolean jwMon = jobTypeStr == null || jobTypeStr.matches("(?i)Monsters?");
            String logSuffixJ = " +" + perUnitJ + "×[Job " + jobNameJ + " you control] until EOT";
            return ctx -> {
                int n     = ctx.countSelfFieldCards(jwFwd, jwBkp, jwMon, jobNameJ, null);
                int boost = perUnitJ * n;
                ctx.logChooseHeader(choosePrefix + logSuffixJ + " (n=" + n + ", boost=" + boost + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.boostTarget(t, boost, noTraits));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.boostTarget(t, boost, noTraits));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Until…, it gains +N power for each [Name] Counter placed on [card]." (counter-scaled xValue) ---
        // Must be checked before FOLLOWUP_POWER_BOOST_UNTIL, which would match only the +N and drop the for-each.
        Matcher boostForEachCounterM = FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH_COUNTER.matcher(primaryFollowup);
        if (boostForEachCounterM.find()) {
            int perUnit = Integer.parseInt(boostForEachCounterM.group("perunit"));
            String counterName = boostForEachCounterM.group("counterName").trim();
            return ctx -> {
                int boost = perUnit * xValue;
                ctx.logChooseHeader(choosePrefix + " — +" + perUnit + " power ×" + xValue + " " + counterName + " Counter(s) = +" + boost + " until EOT");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.boostTarget(t, boost, noTraits));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.boostTarget(t, boost, noTraits));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "it gains +N power for each point of damage you have received", either word order ---
        // Must be checked before FOLLOWUP_POWER_BOOST_UNTIL, which matches on the +N and drops the for-each.
        Matcher boostUntilSelfDmgM = FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH_SELF_DMG.matcher(primaryFollowup);
        if (boostUntilSelfDmgM.find()) {
            // The trailing-duration arm carries no keywords, so its traits group is absent and
            // parseTraits answers the empty set for it.
            String selfDmgPerUnit = boostUntilSelfDmgM.group("perunit") != null
                    ? boostUntilSelfDmgM.group("perunit") : boostUntilSelfDmgM.group("perunit2");
            int perUnit = Integer.parseInt(selfDmgPerUnit);
            EnumSet<CardData.Trait> dmgTraits = parseTraits(boostUntilSelfDmgM.group("traits"));
            String dmgTraitStr = dmgTraits.isEmpty() ? "" : " and " + traitNamesOnly(dmgTraits);
            return ctx -> {
                // The ability user's own damage, not P1's — the AI plays these cards too, and
                // reading the seat rather than the side had it scaling off the wrong damage zone.
                int dmgCount = ctx.selfDamageCount();
                int boost    = perUnit * dmgCount;
                ctx.logChooseHeader(choosePrefix + " — +"+perUnit+" power ×" + dmgCount + " damage = +" + boost + " power" + dmgTraitStr + " until EOT");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.boostTarget(t, boost, dmgTraits));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.boostTarget(t, boost, dmgTraits));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Power boost followup (until-prefix order: "Until…, it/they gains +N power [and traits]") ---
        Matcher boostUntilM = FOLLOWUP_POWER_BOOST_UNTIL.matcher(primaryFollowup);
        if (boostUntilM.find()) {
            int boost = Integer.parseInt(boostUntilM.group(1));
            EnumSet<CardData.Trait> traits = parseTraits(boostUntilM.group(2));
            String logSuffix = boostLogSuffix(boost, traits);

            BiConsumer<GameContext, List<ForwardTarget>> powerReturn = conditionalPowerReturn(secondaryText);

            return ctx -> {
                ctx.logChooseHeader(choosePrefix + logSuffix);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.boostTarget(t, boost, traits));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.boostTarget(t, boost, traits));
                if (powerReturn != null) powerReturn.accept(ctx, ts);
                else if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Trait-choice grant followup: "it gains [T1] or [T2] until end of turn" ---
        Matcher choiceM = FOLLOWUP_KEYWORD_GRANT_CHOICE.matcher(primaryFollowup);
        if (choiceM.find()) {
            String t1Name = choiceM.group("t1").trim();
            String t2Name = choiceM.group("t2").trim();
            EnumSet<CardData.Trait> t1Traits = parseTraits(t1Name);
            EnumSet<CardData.Trait> t2Traits = parseTraits(t2Name);
            return ctx -> {
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (ts.isEmpty()) return;
                String chosen = ctx.selectOption("Grant " + t1Name + " or " + t2Name + "?",
                        new String[]{t1Name, t2Name});
                EnumSet<CardData.Trait> traits = (chosen != null && chosen.equalsIgnoreCase(t2Name)) ? t2Traits : t1Traits;
                String logLabel = chosen != null ? chosen : t1Name;
                ctx.logChooseHeader(choosePrefix + " — grants " + logLabel);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.boostTarget(t, 0, traits));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.boostTarget(t, 0, traits));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Keyword-only grant followup: "it/they gains Haste [and …] until end of turn" ---
        Matcher keywordM = FOLLOWUP_KEYWORD_GRANT.matcher(primaryFollowup);
        if (keywordM.find()) {
            EnumSet<CardData.Trait> traits = parseTraits(keywordM.group(1));
            String logSuffix = boostLogSuffix(0, traits);
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + logSuffix);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.boostTarget(t, 0, traits));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.boostTarget(t, 0, traits));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Keywords and "This Forward can attack twice in the same turn." (15-056R Filo) ---
        Matcher keywordsTwiceM = FOLLOWUP_KEYWORDS_AND_ATTACK_TWICE_UNTIL.matcher(primaryFollowup.trim());
        if (keywordsTwiceM.matches()) {
            EnumSet<CardData.Trait> traits = parseTraits(keywordsTwiceM.group("traits"));
            String logSuffix = boostLogSuffix(0, traits);
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + logSuffix + ", and can attack twice this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    ctx.boostTarget(t, 0, traits);
                    CardData chosen = ctx.targetCard(t);
                    if (chosen != null) ctx.grantMaxAttacksUntilEndOfTurn(chosen, 2);
                }
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Keyword-only grant followup (EOT prefix: "Until end of turn, it gains Haste [and …]") ---
        Matcher keywordUntilM = FOLLOWUP_KEYWORD_GRANT_UNTIL.matcher(primaryFollowup);
        if (keywordUntilM.find()) {
            EnumSet<CardData.Trait> traits = parseTraits(keywordUntilM.group(1));
            String logSuffix = boostLogSuffix(0, traits);
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + logSuffix);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.boostTarget(t, 0, traits));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.boostTarget(t, 0, traits));
                if (secondary != null) secondary.accept(ctx);
            };
        }


        // =====================================================================================
        // Power reduction
        // =====================================================================================
        // --- Halve power followup ("Halve its power until EOT (round down to the nearest 1000)") ---
        // Expressed as a reduction rather than a new base power, because that is what it is: a
        // Forward halved while carrying a +3000 lend keeps the lend, and the lend is part of what
        // gets halved. So the amount is read per target, off the power it has when this resolves.
        if (FOLLOWUP_HALVE_POWER.matcher(primaryFollowup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Halve power until EOT (round down to nearest 1000)");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // Descending order, as the plain reduce branch below does: losing power can break
                // a Forward, which shifts the indices of every target above it in the same zone.
                EnumSet<CardData.Trait> none = EnumSet.noneOf(CardData.Trait.class);
                Consumer<ForwardTarget> halve = t -> {
                    int power = ctx.effectiveTargetPower(t);
                    if (power > 0) ctx.reduceTarget(t, power - halfPowerRoundedDown(power), none);
                };
                eachAtOnce(ctx, ts, halve);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Power / trait reduce followup (standard order: "it/they loses N power [, traits] until…") ---
        Matcher reduceM = FOLLOWUP_POWER_REDUCE.matcher(primaryFollowup);
        if (reduceM.find()) {
            int reduction = reduceM.group(1) != null ? Integer.parseInt(reduceM.group(1)) : 0;
            EnumSet<CardData.Trait> traits = parseTraits(reduceM.group(2));
            String logSuffix = reduceLogSuffix(reduction, traits);
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + logSuffix);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, t -> ctx.reduceTarget(t, reduction, traits));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Power reduce for each card in your hand ("Until…, it/they loses N power for each card in your hand") ---
        Matcher reduceForEachHandM = FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH_HAND.matcher(primaryFollowup);
        if (reduceForEachHandM.find()) {
            int perCard = Integer.parseInt(reduceForEachHandM.group(1));
            // "If its power has become 0 or less by the previous effect, draw N card." (10-110C
            // Cúchulainn). Handled here rather than as a detached secondary because reduceTarget
            // runs the 0-power rule process on the spot: by the time a separate clause could look
            // at the Forward it is already in the Break Zone. The test is therefore made against
            // the power the reduction is about to produce, before applying it.
            final int drawIfZeroed;
            {
                Matcher zeroDrawM = secondaryText != null
                        ? FOLLOWUP_IF_POWER_BECAME_ZERO_DRAW.matcher(secondaryText) : null;
                drawIfZeroed = zeroDrawM != null && zeroDrawM.matches()
                        ? Integer.parseInt(zeroDrawM.group("draw")) : 0;
            }
            return ctx -> {
                int n = ctx.yourHandSize();
                int reduction = perCard * n;
                ctx.logChooseHeader(choosePrefix + " -" + perCard + "×[your hand] until EOT (n=" + n + ", reduction=" + reduction + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
                boolean anyZeroed = false;
                if (drawIfZeroed > 0)
                    for (ForwardTarget t : ts)
                        if (ctx.effectiveTargetPower(t) - reduction <= 0) { anyZeroed = true; break; }
                eachAtOnce(ctx, ts, t -> ctx.reduceTarget(t, reduction, noTraits));
                if (anyZeroed) {
                    ctx.logEntry("Effect: power reduced to 0 or less — draw " + drawIfZeroed);
                    ctx.drawCards(drawIfZeroed);
                }
                // The draw clause is consumed above; anything else still runs as the secondary.
                if (drawIfZeroed == 0 && secondary != null) secondary.accept(ctx);
            };
        }

        // --- Power reduce for each [state] [element] [type] you control / opponent controls
        //     (must precede plain UNTIL reduce) ---
        // --- Power reduction scaled by the cast Summon's CP cost (17-137S Rydia) ---
        // Ahead of every other reduction branch, for the same reason its attacker sibling below is:
        // they all find() a bare "it loses N power" inside this sentence and would drop the
        // multiplier, reducing by 1000 whatever was cast.
        Matcher reduceForEachCpM = FOLLOWUP_POWER_REDUCE_FOR_EACH_CAST_SUMMON_CP.matcher(primaryFollowup.trim());
        if (reduceForEachCpM.matches()) {
            int perCp = Integer.parseInt(reduceForEachCpM.group("amount"));
            return ctx -> {
                int cost      = ctx.lastCastSummonCost();
                int reduction = perCp * cost;
                ctx.logChooseHeader(choosePrefix + " -" + perCp + "×[CP of the cast Summon] until EOT (cost="
                        + cost + ", reduction=" + reduction + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
                // Descending order: the reduction can break a Forward, which shifts the indices of
                // every target above it in the same zone.
                eachAtOnce(ctx, ts, t -> ctx.reduceTarget(t, reduction, noTraits));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Power reduction scaled by the attacking party (12-105L Yuna) ---
        // Ahead of every other reduction branch: they all find() a bare "it loses N power" inside
        // this sentence and would drop the multiplier.
        Matcher reduceForEachAtkM = FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH_ATTACKER.matcher(primaryFollowup.trim());
        if (reduceForEachAtkM.matches()) {
            int perAttacker = Integer.parseInt(reduceForEachAtkM.group("amount"));
            return ctx -> {
                int attackers = ctx.currentPartyAttackerCount();
                int reduction = perAttacker * attackers;
                ctx.logChooseHeader(choosePrefix + " -" + perAttacker + "×[attacking Forwards] until EOT (n="
                        + attackers + ", reduction=" + reduction + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
                // Descending order: the reduction can break a Forward, which shifts the indices of
                // every target above it in the same zone.
                eachAtOnce(ctx, ts, t -> ctx.reduceTarget(t, reduction, noTraits));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Power reduction scaled by a count the reduction itself does not filter: a type either
        // player controls, the Elements among your Characters, your damage, your 《C》, a Job or
        // Category you control, Counters on the card itself ---
        Matcher reduceForEachCountM = FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH_COUNT.matcher(primaryFollowup.trim());
        java.util.function.ToIntFunction<GameContext> reduceCount =
                reduceForEachCountM.matches() ? reduceForEachCount(reduceForEachCountM, source) : null;
        if (reduceCount != null) {
            int perUnit = Integer.parseInt(reduceForEachCountM.group("amount"));
            return ctx -> {
                int n = reduceCount.applyAsInt(ctx);
                int reduction = perUnit * n;
                ctx.logChooseHeader(choosePrefix + " -" + perUnit + " per count until EOT (n=" + n
                        + ", reduction=" + reduction + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
                eachAtOnce(ctx, ts, t -> ctx.reduceTarget(t, reduction, noTraits));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        Matcher reduceForEachM = FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH.matcher(primaryFollowup);
        // A state adjective is only countable on the opponent's side: the counting surface has an
        // opponent call taking one but no self-side equivalent, so a self-side "for each dull …"
        // would silently count every card of the type. Fall through instead — no printing has it.
        if (reduceForEachM.find() && !(reduceForEachSelfState(reduceForEachM))) {
            boolean untilPrefix = reduceForEachM.group("amount") != null;
            int    perUnit    = Integer.parseInt(untilPrefix ? reduceForEachM.group("amount") : reduceForEachM.group("amount2"));
            String srcElem    = untilPrefix ? reduceForEachM.group("element") : reduceForEachM.group("element2");
            String srcState   = untilPrefix ? reduceForEachM.group("state")   : reduceForEachM.group("state2");
            boolean srcOpp    = (untilPrefix ? reduceForEachM.group("opp")    : reduceForEachM.group("opp2")) != null;
            String srcType    = (untilPrefix ? reduceForEachM.group("chartype") : reduceForEachM.group("chartype2")).toLowerCase();
            boolean cntFwd    = srcType.startsWith("forward") || srcType.startsWith("character");
            boolean cntBkp    = srcType.startsWith("backup")  || srcType.startsWith("character");
            boolean cntMon    = srcType.startsWith("monster")  || srcType.startsWith("character");
            String typeLabel  = untilPrefix ? reduceForEachM.group("chartype") : reduceForEachM.group("chartype2");
            String logSuffix  = " -" + perUnit + "×[" + (srcState != null ? srcState + " " : "")
                    + (srcElem != null ? srcElem + " " : "") + typeLabel
                    + (srcOpp ? " opponent controls" : " you control") + "] until EOT";
            return ctx -> {
                int n         = countForEachPowerSource(ctx, srcOpp, srcState, srcElem, cntFwd, cntBkp, cntMon);
                int reduction = perUnit * n;
                ctx.logChooseHeader(choosePrefix + logSuffix + " (n=" + n + ", reduction=" + reduction + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
                eachAtOnce(ctx, ts, t -> ctx.reduceTarget(t, reduction, noTraits));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Reduce, and the source gains: "Until…, it loses N power and [Self] gains +M power" ---
        // Ahead of the plain reduction below, which find()s the loss and drops the gain.
        Matcher reduceAndGainM = FOLLOWUP_POWER_REDUCE_UNTIL_AND_SELF_GAINS.matcher(primaryFollowup.trim());
        if (reduceAndGainM.matches() && source != null
                && reduceAndGainM.group("self").trim().equalsIgnoreCase(source.name())) {
            int loss = Integer.parseInt(reduceAndGainM.group("loss"));
            int gain = Integer.parseInt(reduceAndGainM.group("gain"));
            EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — loses " + loss + " power, " + source.name()
                        + " gains +" + gain + " until EOT");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                // Rule 11.11.2: with nothing chosen the whole effect is cancelled, the gain included.
                if (ts.isEmpty()) return;
                eachAtOnce(ctx, ts, t -> ctx.reduceTarget(t, loss, noTraits));
                ctx.boostSourceForward(source, gain, noTraits);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Power / trait reduce followup (until-prefix order: "Until…, it/they loses N power [and traits]") ---
        Matcher reduceUntilM = FOLLOWUP_POWER_REDUCE_UNTIL.matcher(primaryFollowup);
        if (reduceUntilM.find()) {
            int reduction = reduceUntilM.group(1) != null ? Integer.parseInt(reduceUntilM.group(1)) : 0;
            EnumSet<CardData.Trait> traits = parseTraits(reduceUntilM.group(2));
            String logSuffix = reduceLogSuffix(reduction, traits);
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + logSuffix);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                eachAtOnce(ctx, ts, t -> ctx.reduceTarget(t, reduction, traits));
                if (secondary != null) secondary.accept(ctx);
            };
        }


        // =====================================================================================
        // Opponent discard, self boost and cancel
        // =====================================================================================
        // --- Opponent discard followup ---
        Matcher discardM = OPPONENT_DISCARD.matcher(primaryFollowup);
        if (discardM.find()) {
            int count = Integer.parseInt(discardM.group(1));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Opponent discards " + count);
                ctx.forceOpponentDiscard(count);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Self-referential boost followup: "<cardName> gains [+N power] [traits] until end of turn" ---
        if (source != null) {
            Matcher selfM = SELF_POWER_BOOST.matcher(primaryFollowup);
            if (selfM.find() && selfM.group("selfsubject").trim().equalsIgnoreCase(source.name())) {
                int boost = selfM.group("selfamount") != null ? Integer.parseInt(selfM.group("selfamount")) : 0;
                EnumSet<CardData.Trait> traits = parseTraits(selfM.group("selftraits"));
                String logSuffix = boostLogSuffix(boost, traits);
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — " + source.name() + logSuffix);
                    ctx.boostSourceForward(source, boost, traits);
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- Cancel effect followup (counters a Summon on the stack) ---
        if (FOLLOWUP_CANCEL_EFFECT.matcher(primaryFollowup).find()) {
            // "Choose 1 Summon [of cost N or less]" names a Summon and a bound, and both are the
            // printing's: the general cancel offers auto-abilities too, at any cost, so 9-068H Mist
            // Dragon cancelled a cost-6 Summon it cannot reach.
            boolean summonsOnly = inclSummons && !inclForwards && !inclBackups && !inclMonsters;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Cancel its effect");
                if (summonsOnly) ctx.cancelChosenSummonOnStack(costVal, costCmp);
                else             ctx.cancelStackEntry();
                if (secondary != null) secondary.accept(ctx);
            };
        }


        // =====================================================================================
        // Damage shields and cannot-be-broken
        // =====================================================================================
        // --- Next damage from the opponent's Summons or abilities = 0 followup (Auron 22-001R) ---
        // Must precede the unqualified shield below: that pattern ends at "dealt to it" and would
        // claim this sentence under find(), shielding combat damage the printing does not mention.
        if (FOLLOWUP_SHIELD_NEXT_OPP_EFFECT_DMG_ZERO.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Shield: next damage from opponent's Summons or abilities becomes 0");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::shieldNextOpponentEffectDamage);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Next incoming damage = 0 followup ---
        if (FOLLOWUP_SHIELD_NEXT_DMG_ZERO.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Shield: next damage becomes 0");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::shieldNextIncomingDamage);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Next ability/summon damage reduced by N followup ---
        Matcher shieldAbilRedM = FOLLOWUP_SHIELD_NEXT_ABILITY_DMG_REDUCTION.matcher(primaryFollowup);
        if (shieldAbilRedM.find()) {
            int reduction = Integer.parseInt(shieldAbilRedM.group("reduction"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Shield: next ability/summon damage reduced by " + reduction);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> ctx.shieldNextAbilityIncomingDamageReduction(t, reduction));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Next incoming damage reduced by N, and the grantor takes M for it ---
        // Ahead of the plain reduction below: see the note on the pattern.
        Matcher shieldKickM = FOLLOWUP_SHIELD_NEXT_DMG_REDUCTION_KICKBACK.matcher(primaryFollowup);
        if (source != null && shieldKickM.find()
                && shieldKickM.group("name").trim().equalsIgnoreCase(source.name())) {
            int reduction = Integer.parseInt(shieldKickM.group("reduction"));
            int kickback  = Integer.parseInt(shieldKickM.group("dmg"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Shield: next damage reduced by " + reduction
                        + ", " + source.name() + " takes " + kickback + " for it");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> ctx.shieldNextIncomingDamageReductionKickback(
                        t, reduction, source, kickback));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Next incoming damage reduced by N, or by M if the chosen Forward is Card Name X ---
        // 5-142H Rosa. Ahead of the plain reduction, which reads the first sentence and left the
        // named upgrade to a secondary nothing implements. Read off the whole followup.
        Matcher shieldNamedM = FOLLOWUP_SHIELD_NEXT_DMG_REDUCTION_NAMED_UPGRADE.matcher(followup.trim());
        if (shieldNamedM.matches()) {
            int    base = Integer.parseInt(shieldNamedM.group("base"));
            int    alt  = Integer.parseInt(shieldNamedM.group("alt"));
            String name = shieldNamedM.group("name").trim();
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Shield: next damage reduced by " + base
                        + " (" + alt + " if it is " + name + ")");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts) {
                    CardData c = t.zone() != ForwardTarget.CardZone.FORWARD ? null
                            : t.isP1() ? ctx.p1Forward(t.idx()) : ctx.p2Forward(t.idx());
                    boolean named = c != null && CardFilters.meetsCardNameFilter(c, name);
                    ctx.shieldNextIncomingDamageReduction(t, named ? alt : base);
                }
            };
        }

        // --- Next incoming damage reduced by N followup ---
        Matcher shieldRedM = FOLLOWUP_SHIELD_NEXT_DMG_REDUCTION.matcher(primaryFollowup);
        if (shieldRedM.find()) {
            int reduction = Integer.parseInt(shieldRedM.group("reduction"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Shield: next damage reduced by " + reduction);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> ctx.shieldNextIncomingDamageReduction(t, reduction));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Incoming damage increased by N followup ---
        Matcher dmgIncM = FOLLOWUP_DEBUFF_INCOMING_DMG_INCREASE.matcher(primaryFollowup);
        if (dmgIncM.find()) {
            int amount = Integer.parseInt(dmgIncM.group("amount"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Debuff: incoming damage increased by " + amount);
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> ctx.debuffIncomingDamageIncrease(t, amount));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Incoming damage doubled this turn followup (13-059H Scarmiglione) ---
        // The mirror of the branch below. Order against it is free rather than load-bearing: one
        // reads "if it is dealt damage" and the other "the next damage it deals", so neither can
        // take the other's sentence under find().
        if (FOLLOWUP_DOUBLE_INCOMING_DAMAGE_THIS_TURN.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — incoming damage doubled this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::doubleForwardIncomingDamageThisTurn);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Next outgoing damage doubled followup ---
        if (FOLLOWUP_DOUBLE_NEXT_OUTGOING.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — next outgoing damage doubled this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::doubleForwardNextOutgoingDamage);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Next outgoing damage = 0 followup ---
        if (FOLLOWUP_SHIELD_NEXT_OUTGOING_ZERO.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Shield: next outgoing damage becomes 0");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::shieldNextOutgoingDamage);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Per-card non-lethal protection followup ---
        if (FOLLOWUP_SHIELD_NONLETHAL.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Shield: damage less than power becomes 0 this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::shieldNonLethal);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "It gains ability-damage shield" followup ---
        if (FOLLOWUP_GAINS_SHIELD_ABILITY_ONLY.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Shield: damage from opposing abilities becomes 0 until end of turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::shieldOpponentAbilityOnlyDamage);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Cannot be broken" until end of turn ---
        if (FOLLOWUP_CANNOT_BE_BROKEN.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Shield: cannot be broken until end of turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::shieldCannotBeBroken);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "It cannot be broken this turn." (simple form) ---
        if (FOLLOWUP_CANNOT_BE_BROKEN_SIMPLE.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Shield: cannot be broken this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::shieldCannotBeBroken);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Cannot be broken by opposing Summons or abilities that don't deal damage" ---
        if (FOLLOWUP_CANNOT_BE_BROKEN_BY_NON_DMG.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Shield: cannot be broken by opposing non-damage effects this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::shieldCannotBeBrokenByNonDmg);
                if (secondary != null) secondary.accept(ctx);
            };
        }


        // =====================================================================================
        // Granted abilities and end-of-turn riders
        // =====================================================================================
        // --- "[Self] gains his/her action abilities until EOT." (Gogo 9-107C) ---
        // The one followup here that acts on the source rather than on what was chosen: the
        // chosen Forward is the donor, and its abilities are re-pointed at the borrower on the
        // way across, exactly as Gogo's Mimic re-points a copied special.
        Matcher gainActionsM = FOLLOWUP_SOURCE_GAINS_TARGET_ACTION_ABILITIES.matcher(primaryFollowup);
        if (source != null && gainActionsM.matches()
                && restorePeriodInName(gainActionsM.group("name").trim(), source)
                        .equalsIgnoreCase(source.name())) {
            final CardData borrower = source;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — " + borrower.name()
                        + " gains its action abilities until end of turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> ctx.gainTargetActionAbilitiesUntilEndOfTurn(borrower, t));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "The next time you use its special ability this turn, you can do so without paying 《S》." ---
        // 17-002L Edgar. The 《S》 only; the special's CP is still paid.
        if (FOLLOWUP_TARGET_NEXT_SPECIAL_FREE.matcher(primaryFollowup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — its next special ability this turn needs no 《S》");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::waiveNextSpecialSCostThisTurn);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "During this turn, you can cast it at any time you could normally cast it as long as you
        //      have no cards in hand." --- 22-016H Minwu (FFBE), a card chosen in the Break Zone.
        if (zone != null && !opponentZone && !bothZones
                && FOLLOWUP_CAST_IT_FROM_BZ_ANYTIME_NO_HAND.matcher(primaryFollowup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — castable this turn while your hand is empty");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                for (ForwardTarget t : ts)
                    ctx.makeBreakZoneCardCastableThisTurnWhileHandEmpty(
                            t.isP1() ? ctx.p1BreakZoneCard(t.idx()) : ctx.p2BreakZoneCard(t.idx()));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "When this Forward is dealt damage, break this Forward." until EOT (Vallaide 22-020R) ---
        if (FOLLOWUP_GAINS_BREAK_WHEN_DEALT_DAMAGE.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — breaks when dealt damage, until end of turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::grantBreakWhenDealtDamage);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- Breaktouch battle: "When this Forward deals battle damage to a Forward, break that Forward" until EOT ---
        if (FOLLOWUP_GAINS_BREAKTOUCH_BATTLE.matcher(primaryFollowup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Breaktouch (battle damage) until end of turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::shieldBreaktouchBattle);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Select a Job. It gains that Job until the end of the turn." ---
        // Checked against the full followup (before dot-split) so both sentences are seen together.
        if (FOLLOWUP_SELECT_JOB_GRANT.matcher(followup).find()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Select a Job, grant until end of turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters,
                        jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                if (ts.isEmpty()) return;
                String job = ctx.selectJobFromDatabase();
                if (job == null || job.isBlank()) return;
                ts.forEach(t -> ctx.grantJobUntilEndOfTurn(t, job));
            };
        }

        // --- "If it deals damage to a Forward this turn, the damage increases by N instead." ---
        Matcher outBoostM = FOLLOWUP_OUTGOING_DMG_BOOST_THIS_TURN.matcher(primaryFollowup);
        if (outBoostM.find()) {
            int amount = Integer.parseInt(outBoostM.group("amount"));
            boolean oppOnly = outBoostM.group("opp") != null;
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — Outgoing damage +" + amount + " to "
                        + (oppOnly ? "the opponent's " : "") + "Forwards this turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> {
                    if (oppOnly) ctx.boostOutgoingDamageToOpposingForwardsThisTurn(t, amount);
                    else         ctx.boostForwardOutgoingDamageThisTurn(t, amount);
                });
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Until the end of the turn, it also becomes a Forward with N power." (Gau) ---
        Matcher becomeFwdM = BECOME_FORWARD_UNTIL_EOT_PATTERN.matcher(primaryFollowup);
        if (becomeFwdM.find()) {
            int power = Integer.parseInt(becomeFwdM.group("power"));
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — becomes a Forward with " + power + " power until end of turn");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(t -> ctx.makeTargetTemporaryForward(t, power));
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "It gains "<auto ability>" until the end of the turn." — the general case ---------
        // 27-104C Ninja ("When this Forward deals damage to your opponent, draw 1 card."). Handed
        // to the trigger dispatcher parsed, so a granted trigger fires on exactly the events a
        // printed one would; the "this Forward" self-reference is resolved against the holder by
        // the dispatch sites.
        //
        // Deliberately last. Several quotations that do parse as auto abilities have dedicated
        // branches above that represent them as a rule rather than as granted text — 22-020R
        // Vallaide's "When this Forward is dealt damage, break this Forward." is one, and it
        // parses here too, so anywhere earlier this branch would quietly take it off
        // grantBreakWhenDealtDamage. Sitting behind every one of them, it can only claim what
        // would otherwise have reached the warning below.
        //
        // The multi-sentence twin of this branch is up in the quoted-grants section, which has to
        // settle those before the find() checks in between reach inside the quotation.
        Matcher autoGrantM = FOLLOWUP_GAINS_QUOTED_ABILITY_UNTIL_EOT.matcher(primaryFollowup);
        String autoGrant = autoGrantM.find() ? quotedGrantUntilEot(autoGrantM) : null;
        if (autoGrant != null && !CardData.parseAutoAbilities(autoGrant).isEmpty()) {
            final String granted = autoGrant;
            return grantAutoAbilityUntilEotEffect(choosePrefix, granted, secondary,
                    ctx -> selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard));
        }

        // --- "Place N [Name] Counter(s) on it/them[ and [Self]]." ---
        // Anchored, so it claims only a followup that is the placement and nothing else. A second
        // sentence (Orphan 11-025H's "Then, break all Characters with 3 or more Doom Counters…")
        // has already been split off into the secondary, which runs after the placement.
        Matcher placeCtrM = CHOSEN_PLACE_COUNTERS.matcher(primaryFollowup);
        if (placeCtrM.matches()) {
            int     count   = Integer.parseInt(placeCtrM.group("count"));
            String  counter = placeCtrM.group("name").trim();
            String  also    = placeCtrM.group("also");
            // The source too, when "and <Name>" names it; any other name declines the branch.
            CardData self   = also != null && source != null && also.trim().equalsIgnoreCase(source.name())
                    ? source : null;
            if (also == null || self != null) {
                return ctx -> {
                    ctx.logChooseHeader(choosePrefix + " — place " + count + " " + counter + " Counter(s)"
                            + (self != null ? " on it and " + self.name() : ""));
                    List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                            opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                            costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                    // By card, not slot: a counter that takes a Forward's last power empties its slot.
                    List<CardData> cards = new ArrayList<>();
                    for (ForwardTarget t : ts) cards.add(ctx.targetCard(t));
                    for (CardData card : cards)
                        if (card != null) ctx.placeCounters(card, counter, count);
                    if (self != null) ctx.placeCounters(self, counter, count);
                    if (secondary != null) secondary.accept(ctx);
                };
            }
        }

        // --- "At the beginning of the next Main Phase 1, put it into the Break Zone." (17-109R) ---
        // Whichever player's Main Phase 1 comes first, and by identity: by then the chosen card's
        // slot may hold another, and one that has left the field is left alone.
        if (FOLLOWUP_NEXT_MAIN_PHASE_1_PUT_TO_BZ.matcher(primaryFollowup.trim()).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — put into the Break Zone at the next Main Phase 1");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                List<CardRef> marked = ctx.holdForLater(ts);
                // One at a time: each put closes up the row the next one is found in.
                if (!marked.isEmpty()) ctx.addPendingNextMainPhase1Effect(later -> {
                    for (CardRef card : marked)
                        for (ForwardTarget at : later.slotsNowOf(List.of(card))) later.forceTargetToBreakZone(at);
                });
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // --- "Select 1 Counter placed on it, and remove the selected Counter." (Cid 12-079C) ---
        if (FOLLOWUP_REMOVE_ONE_COUNTER.matcher(primaryFollowup).matches()) {
            return ctx -> {
                ctx.logChooseHeader(choosePrefix + " — remove 1 Counter");
                List<ForwardTarget> ts = selectTargets(ctx, maxCount, upTo,
                        opponentOnly, selfOnly, condition, element, zone, opponentZone, bothZones,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, fExcludeElem, withoutMulticard);
                ts.forEach(ctx::removeOneCounterFromTarget);
                if (secondary != null) secondary.accept(ctx);
            };
        }

        // Recognised "Choose" header but followup not yet implemented
        Consumer<GameContext> warnEffect = new UnreadFollowup(followup);
        return secondary == null ? warnEffect : warnEffect.andThen(secondary);
    }

    /**
     * Applies one target of an "Add it to your hand. If it is …, &lt;action&gt; it instead." — the
     * replacement when the chosen card met the condition, the add to hand when it did not.
     *
     * <p>Called per target rather than handed the two groups as lists because {@code instead}
     * splits one descending pass in two, and both outcomes remove the card from the Break Zone.
     * {@code onTarget} sorts whatever list it is given, so a singleton is already in order.
     */
    private static void addToHandOrReplace(GameContext ctx, ForwardTarget t,
            List<ForwardTarget> matched,
            BiConsumer<GameContext, List<ForwardTarget>> onTarget) {
        if (matched.contains(t)) onTarget.accept(ctx, List.of(t));
        else ctx.addTargetToHand(t);
    }

    /**
     * The effect behind "Choose 1 Forward. It gains "&lt;auto ability&gt;" until the end of the turn."
     *
     * <p>Shared by the two branches that claim that wording — the multi-sentence one in the
     * quoted-grants section and the general one at the end of the followup chain. They sit far
     * apart because their precedence arguments differ, but what they then do is the same effect,
     * and it is written once here so the two cannot drift.
     *
     * <p>{@code select} supplies the branch's own target selection; the row check is here rather
     * than in the primitive because "it gains" on these printings always means a Forward, and a
     * Backup that slipped through a widened filter should be skipped rather than handed a trigger
     * nothing on its row would fire.
     */
    private static Consumer<GameContext> grantAutoAbilityUntilEotEffect(
            String choosePrefix, String granted, Consumer<GameContext> secondary,
            Function<GameContext, List<ForwardTarget>> select) {
        return ctx -> {
            ctx.logChooseHeader(choosePrefix + " — gains \"" + granted + "\" until end of turn");
            for (ForwardTarget t : select.apply(ctx)) {
                if (t.zone() != ForwardTarget.CardZone.FORWARD) continue;
                ctx.grantAutoAbilityUntilEndOfTurn(t, granted);
            }
            if (secondary != null) secondary.accept(ctx);
        };
    }

    // =========================================================================================
    // Standalone choose parsers
    // =========================================================================================
    /**
     * Index of the first ". " sentence boundary of {@code text} that lies outside every quoted
     * span, or -1 when there is none.
     *
     * <p>Quote-awareness is what makes a two-sentence <em>quotation</em> survive the primary /
     * secondary split. Lich 21-079R's followup is
     * {@code It gains "At the end of each of your turns, break this Forward. (This effect does not
     * end at the end of the turn.)"} — a plain {@code indexOf(". ")} cut it at the period inside
     * the quotes, leaving a primary with an unbalanced quote that no followup pattern could claim
     * and the reminder text stranded as the secondary.
     */
    static int sentenceBreakOutsideQuotes(String text) {
        boolean inQuotes = false;
        for (int i = 0; i < text.length() - 1; i++) {
            char c = text.charAt(i);
            if (c == '"') { inQuotes = !inQuotes; continue; }
            if (!inQuotes && c == '.' && text.charAt(i + 1) == ' ') return i;
        }
        return -1;
    }
    static Consumer<GameContext> tryParseChooseForwardDoubleIncomingThisTurn(String text) {
        if (!CHOOSE_FORWARD_DOUBLE_INCOMING_THIS_TURN.matcher(text).find()) return null;
        return ctx -> {
            ctx.logEntry("Choose 1 Forward — incoming damage doubled this turn");
            List<ForwardTarget> ts = ctx.selectCharacters(1, false, false, false,
                    null, null, -1, null, -1, null, true, false, false,
                    null, null, null, null, false, null, false);
            if (!ts.isEmpty()) ctx.doubleForwardIncomingDamageThisTurn(ts.get(0));
        };
    }
    static Consumer<GameContext> tryParseChooseForwardDoubleNextOutgoing(String text) {
        Matcher m = CHOOSE_FORWARD_DOUBLE_NEXT_OUTGOING.matcher(text);
        if (!m.find()) return null;
        String rawJob = m.group("job");
        final String jobFilter = rawJob != null ? rawJob.trim() : null;
        return ctx -> {
            String label = jobFilter != null ? "Job " + jobFilter + " " : "";
            ctx.logEntry("Choose 1 " + label + "Forward — next outgoing damage doubled this turn");
            List<ForwardTarget> ts = ctx.selectCharacters(1, false, false, false,
                    null, null, -1, null, -1, null, true, false, false,
                    jobFilter, null, null, null, false, null, false);
            if (!ts.isEmpty()) ctx.doubleForwardNextOutgoingDamage(ts.get(0));
        };
    }
    /**
     * Parses "Choose 1 card removed by [SourceName]'s ability. Put it into the Break Zone." —
     * requires the named card to be the ability source so the exile tracking can be looked up
     * by instance identity.
     */
    static Consumer<GameContext> tryParseChooseCardRemovedBySourceToBz(String text, CardData source) {
        return choosesCardRemovedBy(text, source) ? ctx -> ctx.putCardRemovedBySourceIntoBreakZone(source) : null;
    }

    /** Whether {@code text} chooses among the cards {@code source}'s own ability removed (25-019C Necron). */
    static boolean choosesCardRemovedBy(String text, CardData source) {
        Matcher m = CHOOSE_CARD_REMOVED_BY_SOURCE_TO_BZ.matcher(text.trim());
        return m.matches() && source != null && m.group("name").trim().equalsIgnoreCase(source.name());
    }
    /** Parses "select 1 [Forward|Backup|Monster|Character] you control. Put it into the Break Zone." */
    /**
     * Parses 13-081H Lightning's arrival — see
     * {@link ActionResolverPatterns#CHOOSE_OPP_FWDS_OR_OWN_BZ_FWDS_RFG} for why the two pools are
     * offered as one choice rather than assembled from two.
     *
     * <p>The removals are credited to the resolving ability by {@code removeTargetFromGame}, which
     * is what lets Lightning's leaves-the-field half find them again.
     */
    static Consumer<GameContext> tryParseChooseOppFwdsOrOwnBzFwdsRfg(String text) {
        Matcher m = CHOOSE_OPP_FWDS_OR_OWN_BZ_FWDS_RFG.matcher(text.trim());
        if (!m.matches()) return null;
        int     count = Integer.parseInt(m.group("count"));
        boolean upTo  = m.group("upto") != null;
        return ctx -> {
            ctx.logEntry("Effect: Choose " + (upTo ? "up to " : "") + count + " Forward(s) "
                    + "opponent controls or in your Break Zone → Removed From Game");
            List<ForwardTarget> ts = ctx.selectForwardsOppFieldOrOwnBreakZone(count, upTo);
            ctx.recordChosenTargets(ts);
            // Highest index first, so removing one does not shift the next out from under its
            // target. Per side is enough to separate the two zones here: the field half is always
            // the opponent's and the Break Zone half always the user's own, so no side holds both.
            eachAtOnce(ctx, ts, ctx::removeTargetFromGame);
        };
    }
    /**
     * Parses 14-098R Ultimecia's give-a-Forward-take-a-Forward exchange — see
     * {@link ActionResolverPatterns#SELECT_OWN_FWD_TO_BZ_GAIN_CONTROL_SAME_COST} for why the three
     * sentences are read together rather than one at a time.
     */
    static Consumer<GameContext> tryParseSelectOwnFwdToBzGainControlSameCost(String text) {
        if (!SELECT_OWN_FWD_TO_BZ_GAIN_CONTROL_SAME_COST.matcher(text.trim()).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: select 1 Forward you control → Break Zone, "
                    + "then gain control of 1 Forward of the same cost");
            ctx.selectOwnForwardToBzThenGainControlOfSameCost();
        };
    }
    static Consumer<GameContext> tryParseSelectControlledCharacterToBz(String text) {
        Matcher m = SELECT_1_CHARACTER_YOU_CONTROL_TO_BZ.matcher(text.trim());
        if (!m.matches()) return null;
        String type    = m.group("type");
        boolean inclFwd = type.matches("(?i)Forward|Character");
        boolean inclBkp = type.matches("(?i)Backup|Character");
        boolean inclMon = type.matches("(?i)Monster|Character");
        return ctx -> {
            ctx.logEntry("Effect: select 1 " + type + " you control → Break Zone");
            ctx.selectControlledTypeAndBreak(inclFwd, inclBkp, inclMon);
        };
    }
    /**
     * Parses "Select 1 [type] you control. Break it." — 13-111C Delita.
     *
     * <p>The break-verb sibling of {@link #tryParseSelectControlledCharacterToBz}, routed to the
     * primitive that respects break protection. See
     * {@link ActionResolverPatterns#SELECT_1_CHARACTER_YOU_CONTROL_BREAK} for why the two verbs
     * are not interchangeable.
     */
    static Consumer<GameContext> tryParseSelectControlledCharacterBreak(String text) {
        Matcher m = SELECT_1_CHARACTER_YOU_CONTROL_BREAK.matcher(text.trim());
        if (!m.matches()) return null;
        String type    = m.group("type");
        boolean inclFwd = type.matches("(?i)Forward|Character");
        boolean inclBkp = type.matches("(?i)Backup|Character");
        boolean inclMon = type.matches("(?i)Monster|Character");
        return ctx -> {
            ctx.logEntry("Effect: select 1 " + type + " you control → break it");
            ctx.selectControlledTypeAndBreakRespectingProtection(inclFwd, inclBkp, inclMon);
        };
    }
    /**
     * Parses a bare "Cancel its/their effect(s)." — the consequent of a reactive "chosen by opponent's
     * Summons or abilities" auto-ability whose optional cost was already paid upstream (Phantasmal
     * Girl, Regis, Tama, Yuna). Unconditionally cancels the in-progress selection.
     */
    static Consumer<GameContext> tryParseCancelChosenTargetBare(String text) {
        if (!CANCEL_CHOSEN_TARGET_BARE.matcher(text.trim()).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: cancel the effect choosing your Character(s)");
            ctx.cancelChosenSelection();
        };
    }
    /**
     * Parses a bare "Cancel the Summon's effect." — the sub-effect of Clione 4-125C, split off its
     * "put Clione into the Break Zone. If you do so, …" wrapper by
     * {@code AutoAbilityTriggers.executePutSelfIntoBzIfDoSoAutoAbility} before it reaches here.
     *
     * <p>The named sibling of {@link #tryParseCancelChosenTargetBare}: that one answers a selection
     * still in progress, this one cancels the Summon on the Stack that the ability triggered off.
     */
    static Consumer<GameContext> tryParseCancelTriggeringSummon(String text) {
        if (!CANCEL_TRIGGERING_SUMMON.matcher(text.trim()).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: cancel the Summon's effect");
            ctx.cancelTriggeringSummon();
        };
    }
    /**
     * Parses the two abilities that move a Stack entry's chosen target onto a different
     * permanent — Faris 21-114L and Edge 15-045H. See {@link TargetRedirect} for the two shapes.
     *
     * <p>All the deciding happens in {@link GameContext#redirectChosenTarget}: which entries
     * qualify and which replacements are legal both depend on resolving stored targets back to
     * cards, which only the board can do.
     */
    static Consumer<GameContext> tryParseRedirectChosenTarget(String text, CardData source) {
        TargetRedirect spec = targetRedirect(text, source);
        if (spec == null) return null;
        return ctx -> ctx.redirectChosenTarget(spec, source);
    }
    /**
     * Parses "Select 1 number." abilities where the selected number is used as a cost filter
     * for a follow-on mass-field effect, damage sweep, or attack restriction.
     *
     * <p>Supported inner effects (appearing after "Select 1 number."):
     * <ul>
     *   <li>Any mass field action (Break/Dull/Freeze/Dull and Freeze) "of that cost" or
     *       "of the same cost as the selected number" — delegates to
     *       {@link GameContext#applyMassFieldEffect} with the chosen number as {@code costVal}.</li>
     *   <li>"All Forwards of that cost cannot attack this turn."</li>
     *   <li>"Deal N damage to all the Forwards of the same cost as the selected number [opponent controls]."</li>
     * </ul>
     * <p>Dual-selection variant: when "Your opponent selects 1 number." follows immediately,
     * both P1's and P2's numbers are obtained and the inner "Break all Forwards of cost equal
     * to either number." is applied for each.
     */
    static Consumer<GameContext> tryParseSelectNumber(String text, CardData source) {
        Matcher hm = SELECT_NUMBER_HEADER.matcher(text);
        if (!hm.find()) return null;

        String rest = text.substring(hm.end()).trim();

        // Dual-selection variant: "Your opponent selects 1 number."
        Matcher om = SELECT_NUMBER_OPPONENT_ALSO.matcher(rest);
        boolean dualSelect = om.find();
        if (dualSelect) rest = rest.substring(om.end()).trim();

        final String innerText = rest;

        // --- Dual variant: "Break all Forwards of cost equal to either number." ---
        // Each player picks from their own seat: the resolving player, then their opponent.
        if (dualSelect && SELECT_NUMBER_INNER_EITHER_BREAK.matcher(innerText).find()) {
            return ctx -> {
                ctx.adviseNumberUse(GameContext.NumberUse.COST_OF_ALL_FORWARDS);
                int n1 = ctx.selectNumber(0, 11, "Select a number:");
                ctx.logEntry("Effect: Player selects number " + n1);
                int n2 = ctx.opponentSelectsNumber(0, 11,
                        "Your opponent selected " + n1 + ". Select a number:");
                ctx.logEntry("Effect: Opponent selects number " + n2);
                ctx.logEntry("Effect: Break all Forwards of cost " + n1
                        + (n1 != n2 ? " or " + n2 : ""));
                ctx.applyMassFieldEffect(GameContext.MassAction.BREAK,
                        true, false, false, false, false, null, n1, null, -1, null, null);
                if (n1 != n2)
                    ctx.applyMassFieldEffect(GameContext.MassAction.BREAK,
                            true, false, false, false, false, null, n2, null, -1, null, null);
            };
        }

        // --- "All Forwards of that cost cannot attack this turn." ---
        if (SELECT_NUMBER_INNER_CANNOT_ATTACK.matcher(innerText).find()) {
            return ctx -> {
                ctx.adviseNumberUse(GameContext.NumberUse.COST_OF_ALL_FORWARDS);
                int n = ctx.selectNumber(0, 11, "Select a number:");
                ctx.logEntry("Effect: Select number " + n
                        + " — all Forwards of cost " + n + " cannot attack this turn");
                ctx.barForwardsThisTurn(true, n, null);
            };
        }

        // --- General case: substitute the selected number into the inner text and re-parse. ---
        // Supported placeholders:
        //   "of that cost"                         → "of cost N"
        //   "the same cost as the selected number" → "cost N"  (e.g. inside DEAL_DAMAGE_TO_FORWARDS)
        String probeText = innerText
                .replaceAll("(?i)of\\s+that\\s+cost\\b", "of cost 3")
                .replaceAll("(?i)the\\s+same\\s+cost\\s+as\\s+the\\s+selected\\s+number", "cost 3");
        if (parse(probeText, source) == null) return null;  // inner effect not yet supported

        GameContext.NumberUse use = innerText.toLowerCase(Locale.ROOT).contains("opponent controls")
                ? GameContext.NumberUse.COST_OF_OPPONENT_FORWARDS
                : GameContext.NumberUse.COST_OF_ALL_FORWARDS;
        return ctx -> {
            ctx.adviseNumberUse(use);
            int n = ctx.selectNumber(0, 11, "Select a number:");
            ctx.logEntry("Effect: Select number " + n);
            String resolved = innerText
                    .replaceAll("(?i)of\\s+that\\s+cost\\b", "of cost " + n)
                    .replaceAll("(?i)the\\s+same\\s+cost\\s+as\\s+the\\s+selected\\s+number",
                            "cost " + n);
            Consumer<GameContext> effect = parse(resolved, source);
            if (effect != null) {
                effect.accept(ctx);
            } else {
                ctx.logEntry("[ActionResolver] SelectNumber: inner effect not parseable: " + resolved);
            }
        };
    }
    /**
     * Parses Ardyn 28-002R's toll: "If that player doesn't put 1 Character they control into the
     * Break Zone, [Self] deals that player 1 point of damage."
     *
     * <p>Both halves fall to the context, because both name the turn player — the seat the trigger
     * this effect hangs off is firing for, which is not always the resolving player's opponent.
     */
    static Consumer<GameContext> tryParseTurnPlayerBreaksOrTakesDamage(String text, CardData source) {
        if (source == null) return null;
        Matcher m = TURN_PLAYER_BREAKS_OR_TAKES_DAMAGE.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("card").trim().equalsIgnoreCase(source.name())) return null;

        String  targets  = m.group("targets");
        String  tgtLower = targets.toLowerCase();
        boolean inclForwards = tgtLower.contains("forward") || tgtLower.contains("character");
        boolean inclBackups  = tgtLower.contains("backup")  || tgtLower.contains("character");
        boolean inclMonsters = tgtLower.contains("monster") || tgtLower.contains("character");
        int     damage   = Integer.parseInt(m.group("amount"));
        String  name     = source.name();
        return ctx -> {
            ctx.logEntry("Effect: the turn player puts 1 " + targets + " they control into the Break "
                    + "Zone, or takes " + damage + " point(s) of damage from " + name);
            ctx.turnPlayerBreaksOwnCharacterOrTakesDamage(inclForwards, inclBackups, inclMonsters, damage, name);
        };
    }

    /**
     * Parses Ardyn 8-068L's "Your opponent selects 1 Character he/she controls. He/she may put it
     * into the Break Zone. If he/she does so, [Self] cannot block this turn."
     *
     * <p>Self-named: the block restriction lands on the card printing the ability, so a text naming
     * anything else is declined rather than silently applied to the carrier. Ordered ahead of
     * {@link #tryParseOpponentSelects} — see the note on
     * {@link ActionResolverPatterns#OPP_SELECTS_MAY_BREAK_ELSE_SELF_CANNOT_BLOCK}.
     */
    static Consumer<GameContext> tryParseOppSelectsMayBreakElseSelfCannotBlock(String text, CardData source) {
        if (source == null) return null;
        Matcher m = OPP_SELECTS_MAY_BREAK_ELSE_SELF_CANNOT_BLOCK.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("card").trim().equalsIgnoreCase(source.name())) return null;

        String  targets  = m.group("targets");
        String  tgtLower = targets.toLowerCase();
        boolean inclForwards = tgtLower.contains("forward") || tgtLower.contains("character");
        boolean inclBackups  = tgtLower.contains("backup")  || tgtLower.contains("character");
        boolean inclMonsters = tgtLower.contains("monster") || tgtLower.contains("character");
        String  name     = source.name();
        return ctx -> {
            ctx.logEntry("Effect: opponent may put 1 " + targets + " they control into the Break Zone — "
                    + "if they do, " + name + " cannot block this turn");
            if (ctx.opponentMayBreakOwnCharacter(inclForwards, inclBackups, inclMonsters, name))
                ctx.grantSelfCannotBlockUntilEndOfTurn(source);
        };
    }

    /**
     * Parses "Your opponent selects N [type] in their Break Zone. Your opponent adds it to their
     * hand." — 12-069H Borghen, whose own trip to the Break Zone hands the other player a card
     * back out of theirs.
     *
     * <p>The pool is the opponent's Break Zone rather than their board, and the card ends up in
     * their hand, so nothing about this passes through
     * {@link #tryParseOpponentSelects}: only the "your opponent selects" wording is shared.
     */
    static Consumer<GameContext> tryParseOpponentSelectsFromOwnBzToHand(String text) {
        Matcher m = OPPONENT_SELECTS_FROM_OWN_BZ_TO_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        int    count    = Integer.parseInt(m.group("count"));
        String targets  = m.group("targets");
        String tgtLower = targets.toLowerCase(java.util.Locale.ROOT);
        // "cards" names no type at all, which the search side spells as every box ticked.
        boolean anyType = tgtLower.startsWith("card");
        boolean inclForwards = anyType || tgtLower.contains("forward") || tgtLower.contains("character");
        boolean inclBackups  = anyType || tgtLower.contains("backup")  || tgtLower.contains("character");
        boolean inclMonsters = anyType || tgtLower.contains("monster") || tgtLower.contains("character");
        boolean inclSummons  = anyType || tgtLower.contains("summon");
        String what = count + " " + targets;
        return ctx -> {
            ctx.logEntry("Effect: Opponent selects " + what + " in their Break Zone → their hand");
            ctx.opponentSelectsOwnBreakZoneCardsToHand(count, inclForwards, inclBackups,
                    inclMonsters, inclSummons, what);
        };
    }

    /**
     * Parses "Your opponent selects [up to] N &lt;type&gt; they control and [up to] M &lt;type&gt;
     * they control [(select as many as possible)]. &lt;followup&gt;" — 27-101L Sin.
     *
     * <p>Two selections, resolved as one. Both are made before either is acted on, because the card
     * is a single selection and a Forward already in the Break Zone would change the board the
     * Backup is picked from.
     *
     * <p>Only the Break Zone followup is claimed, that being the only one printed. Any other
     * followup leaves the text unread rather than selecting and then doing nothing with the picks —
     * and unread is what {@link #tryParseOpponentSelects} would otherwise make of it by reading the
     * first half and letting the second ride along in its followup, which is the state this parser
     * was added to replace.
     */
    static Consumer<GameContext> tryParseOpponentSelectsTwoTypes(String text) {
        if (text == null) return null;
        Matcher m = OPPONENT_SELECTS_TWO_TYPES.matcher(text.trim());
        if (!m.find()) return null;
        if (!FOLLOWUP_PUT_TO_BREAK_ZONE.matcher(m.group("followup").trim()).find()) return null;

        final int     c1     = Integer.parseInt(m.group("count1"));
        final int     c2     = Integer.parseInt(m.group("count2"));
        // "(select as many as possible)" takes the "how many" out of "up to": the opponent selects
        // min(N, eligible) of each type and chooses only which. Sin prints the parenthetical once
        // for the sentence, so it governs both halves; without it, "up to" lets them stop short.
        final boolean asMany = m.group("asmany") != null;
        final boolean upTo1  = m.group("upto1") != null && !asMany;
        final boolean upTo2  = m.group("upto2") != null && !asMany;
        final String  t1     = m.group("type1"), t2 = m.group("type2");
        final String  what1  = (m.group("upto1") != null ? "up to " : "") + c1 + " " + t1;
        final String  what2  = (m.group("upto2") != null ? "up to " : "") + c2 + " " + t2;

        return ctx -> {
            ctx.logEntry("Effect: Opponent selects " + what1 + " and " + what2
                    + " (opponent) — Force to Break Zone");
            List<ForwardTarget> picks = new ArrayList<>(
                    opponentSelectsOfType(ctx, c1, upTo1, t1, what1));
            picks.addAll(opponentSelectsOfType(ctx, c2, upTo2, t2, what2));
            eachAtOnce(ctx, picks, ctx::forceTargetToBreakZone);
        };
    }

    /** One half of {@link #tryParseOpponentSelectsTwoTypes}'s selection, filtered to {@code type}. */
    private static List<ForwardTarget> opponentSelectsOfType(GameContext ctx, int count,
            boolean upTo, String type, String what) {
        String lower = type.toLowerCase(Locale.ROOT);
        boolean anyType = lower.startsWith("character");
        return ctx.opponentSelectsOwnCharacters(count, upTo, null, null, null, -1, null,
                anyType || lower.startsWith("forward"),
                anyType || lower.startsWith("backup"),
                anyType || lower.startsWith("monster"), what);
    }

    /**
     * Parses "Your opponent selects N [condition] [type] [of cost C or less/more] they control
     * [sep] followup". Supported followups: "Put it into the Break Zone" and "dull/dulls it".
     */
    static Consumer<GameContext> tryParseOpponentSelects(String text) {
        Matcher m = OPPONENT_SELECTS_PATTERN.matcher(text);
        if (!m.find()) return null;

        int     count     = Integer.parseInt(m.group("count"));
        String  condition = m.group("condition");
        String  element   = m.group("element");
        String  targets   = m.group("targets");
        String  tgtLower  = targets.toLowerCase();
        boolean inclForwards = tgtLower.contains("forward") || tgtLower.contains("character");
        boolean inclBackups  = tgtLower.contains("backup")  || tgtLower.contains("character");
        boolean inclMonsters = tgtLower.contains("monster") || tgtLower.contains("character");
        String  followup  = m.group("followup").trim();
        int     costVal   = m.group("cost") != null ? Integer.parseInt(m.group("cost")) : -1;
        String  costCmp   = m.group("costcmp") != null ? m.group("costcmp").toLowerCase() : null;
        // The superlative is resolved per-arm at execution time rather than here, because unlike
        // selectTargets — which knows the sentinel and resolves it itself — the select path below
        // goes through eligibleCharacters, where meetsCostConstraint short-circuits to true on a
        // negative cost. An unresolved sentinel reaching that filter would offer the opponent every
        // Forward they control instead of only their dearest.
        final boolean highestCost = m.group("highest") != null;
        // Only the put-to-Break-Zone arm below resolves it. Declining anywhere else is what keeps a
        // future printing from reaching an arm that would hand the sentinel straight to the filter
        // and let the opponent give up whichever Forward they liked.
        if (highestCost && !FOLLOWUP_PUT_TO_BREAK_ZONE.matcher(m.group("followup").trim()).find())
            return null;
        // "other than Light or Dark" (16-129L Chaos) — carried into the selection, not applied to
        // its result: the opponent must not be offered a Forward the card puts out of reach.
        String  excludeElem = m.group("excludeelem") != null ? m.group("excludeelem").trim() : null;
        // "1 Forward or Backup they control for every 2 points of damage you have received"
        // (19-106H Sin) — the count is a rate, and the board it is measured against only exists at
        // resolution time, so it is read then rather than baked into the parse.
        final int perDamage = m.group("perdamage") != null ? Integer.parseInt(m.group("perdamage")) : 0;
        // "Up to N" lets the opponent confirm short of N. "(select as many as possible)" takes that
        // choice away again: they select min(N, eligible) and choose only which, as Famfrit 9-113H
        // does. 29-080C Chaos prints both at once, and the parenthetical wins.
        final boolean upToCount = m.group("upto") != null;
        // A compound selection — two types, two counts — is not something the groups above can
        // carry, and claiming it would resolve the first half and drop the second (27-101L Sin).
        // Tested only on the "up to" form, so every printing this parser already read is untouched.
        if (upToCount && OPPONENT_SELECTS_TRAILING_SELECTION.matcher(followup).find()) return null;
        final boolean upTo = upToCount && m.group("asmany") == null;
        final int baseCount = count;

        // Names the selection in both players' prompts, and the effect in the log.
        String what = (upToCount ? "up to " : "") + count
                + (condition != null ? " " + condition : "")
                + (element   != null ? " " + element   : "")
                + " " + targets
                + (costVal >= 0 ? " of cost " + costVal + " or " + costCmp : "")
                + (excludeElem != null ? " other than " + excludeElem : "");
        String prefix = "Opponent selects " + what
                + (perDamage > 0 ? " for every " + perDamage + " damage you have received" : "")
                + " (opponent)";

        // Every arm below hands the pick to the opponent and then acts on both physical sides.
        //
        // Both matter. The card names the opponent as the one who selects (comprehensive rule
        // 11.11.5.1), and which of their own Characters they can spare is theirs to weigh; going
        // through selectCharacters had the ability's *controller* picking from their opponent's
        // board, which is a different and strictly better effect. And the single-sided sweep this
        // replaces filtered to P2's side alone, so whenever the AI controlled one of these — its
        // opponent being P1 — the selection was made and then dropped, and the ability did nothing
        // at all.
        Matcher putM = FOLLOWUP_PUT_TO_BREAK_ZONE.matcher(followup);
        if (putM.find()) {
            // "Put it into the Break Zone. Draw 1 card." — the put matches with find(), so anything
            // after it was discarded. 27-068R Prompto's draw is the only such tail in the corpus.
            // Left to run after the put rather than gating on it: if the tail cannot be read the
            // ability still does the removal, which is weaker than printed rather than stronger.
            String tailText = followup.substring(putM.end()).replaceFirst("^[.!\\s]+", "").trim();
            final Consumer<GameContext> tail = tailText.isEmpty() ? null : parse(tailText, null);
            return ctx -> {
                int n = perDamage > 0 ? baseCount * (ctx.selfDamageCount() / perDamage) : baseCount;
                ctx.logEntry(prefix + " — Force to Break Zone"
                        + (perDamage > 0 ? " (" + n + " at " + ctx.selfDamageCount() + " damage)" : ""));
                // Below the first whole unit of the rate there is nothing to select, and asking for
                // none would put an empty picker in front of the player.
                if (n <= 0) return;
                int    cv = costVal;
                String cc = costCmp;
                if (highestCost) {
                    cv = ctx.highestFieldCost(true, false, inclForwards, inclBackups, inclMonsters);
                    cc = null;
                    // No cards on their side means no highest cost among them, and a negative value
                    // would wave every filter through.
                    if (cv < 0) return;
                }
                List<ForwardTarget> ts = ctx.opponentSelectsOwnCharacters(n, upTo,
                        condition, element, excludeElem, cv, cc,
                        inclForwards, inclBackups, inclMonsters, what);
                eachAtOnce(ctx, ts, ctx::forceTargetToBreakZone);
                if (tail != null) tail.accept(ctx);
            };
        }

        // Must precede the plain Dull, which finds its own text at the front of this one (7-025H Cu Chaspel).
        if (OPP_SELECTS_DULL_AND_FREEZE.matcher(followup).matches()) {
            return ctx -> {
                ctx.logEntry(prefix + " — Dull and Freeze");
                List<ForwardTarget> ts = ctx.opponentSelectsOwnCharacters(count, upTo,
                        condition, element, excludeElem, costVal, costCmp,
                        inclForwards, inclBackups, inclMonsters, what);
                sortedByIdxDesc(ts, true) .forEach(ctx::dullAndFreezeTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::dullAndFreezeTarget);
            };
        }

        if (FOLLOWUP_DULL.matcher(followup).find()) {
            return ctx -> {
                ctx.logEntry(prefix + " — Dull");
                List<ForwardTarget> ts = ctx.opponentSelectsOwnCharacters(count, upTo,
                        condition, element, excludeElem, costVal, costCmp,
                        inclForwards, inclBackups, inclMonsters, what);
                sortedByIdxDesc(ts, true) .forEach(ctx::dullTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::dullTarget);
            };
        }

        if (FOLLOWUP_RETURN_TO_OWNERS_HAND.matcher(followup).find()) {
            return ctx -> {
                ctx.logEntry(prefix + " — Return to owner's hand");
                List<ForwardTarget> ts = ctx.opponentSelectsOwnCharacters(count, upTo,
                        condition, element, excludeElem, costVal, costCmp,
                        inclForwards, inclBackups, inclMonsters, what);
                eachAtOnce(ctx, ts, t -> returnSelectedToOwnersHand(ctx, t));
            };
        }

        // "You gain control of it." — 16-129L Chaos, the only printing that has the opponent hand
        // over a Forward rather than lose it. Checked ahead of the end-of-turn form for the reason
        // the choose chain checks them in that order: "gain control of it" is a prefix of "gain
        // control of it until the end of the turn", so the unqualified pattern would claim both and
        // keep a card the card says is only borrowed.
        if (!FOLLOWUP_GAIN_CONTROL_EOT.matcher(followup).find()
                && FOLLOWUP_GAIN_CONTROL.matcher(followup).find()) {
            return ctx -> {
                ctx.logEntry(prefix + " — You gain control");
                List<ForwardTarget> ts = ctx.opponentSelectsOwnCharacters(count, upTo,
                        condition, element, excludeElem, costVal, costCmp,
                        inclForwards, inclBackups, inclMonsters, what);
                // Highest index first: taking a Forward off its owner's row compacts that row, and
                // a second pick's index was recorded against the row as it stood before the first.
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.gainControlOfForward(t, "permanent", false));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.gainControlOfForward(t, "permanent", false));
            };
        }

        if (FOLLOWUP_GAIN_CONTROL_EOT.matcher(followup).find()) {
            return ctx -> {
                ctx.logEntry(prefix + " — You gain control until end of turn");
                List<ForwardTarget> ts = ctx.opponentSelectsOwnCharacters(count, upTo,
                        condition, element, excludeElem, costVal, costCmp,
                        inclForwards, inclBackups, inclMonsters, what);
                sortedByIdxDesc(ts, true) .forEach(t -> ctx.gainControlOfForward(t, "endOfTurn", false));
                sortedByIdxDesc(ts, false).forEach(t -> ctx.gainControlOfForward(t, "endOfTurn", false));
            };
        }

        // "Deal N damage to all the other Forwards opponent controls." — 13-080C Marach, where the
        // opponent's selection names the one Forward that is spared rather than the one that is
        // hit. Resolved over the complement of the selection, on the selecting player's side.
        Matcher splashM = OPP_SELECTS_SPLASH_OTHER_OPP_FORWARDS.matcher(followup);
        if (splashM.matches()) {
            int splash = Integer.parseInt(splashM.group("splash"));
            return ctx -> {
                ctx.logEntry(prefix + " — deal " + splash + " damage to every other Forward they control");
                List<ForwardTarget> ts = ctx.opponentSelectsOwnCharacters(count, upTo,
                        condition, element, excludeElem, costVal, costCmp,
                        inclForwards, inclBackups, inclMonsters, what);
                boolean oppIsP1 = !ctx.isP1();
                for (CardData other : otherOpponentForwards(ctx, ts)) {
                    int idx = forwardIndexByIdentity(ctx, oppIsP1, other);
                    if (idx < 0) continue;   // already broken by an earlier blow in this sweep
                    if (oppIsP1) ctx.damageP1Forward(idx, splash);
                    else         ctx.damageP2Forward(idx, splash);
                }
            };
        }

        // "Dull and Freeze all the other Forwards opponent controls." — 18-033R Yuna, the same
        // complement as the splash above with a different verb. Before this she was claimed by
        // tryParseAllFieldEffect, six hundred lines earlier in the chain, off her second sentence:
        // no selection was made, nothing was spared, and the sweep reached both sides of the board.
        if (OPP_SELECTS_DULL_FREEZE_OTHER_OPP_FORWARDS.matcher(followup).matches()) {
            return ctx -> {
                ctx.logEntry(prefix + " — Dull and Freeze every other Forward they control");
                List<ForwardTarget> ts = ctx.opponentSelectsOwnCharacters(count, upTo,
                        condition, element, excludeElem, costVal, costCmp,
                        inclForwards, inclBackups, inclMonsters, what);
                boolean oppIsP1 = !ctx.isP1();
                for (CardData other : otherOpponentForwards(ctx, ts)) {
                    int idx = forwardIndexByIdentity(ctx, oppIsP1, other);
                    if (idx < 0) continue;
                    ctx.dullAndFreezeTarget(
                            new ForwardTarget(oppIsP1, idx, ForwardTarget.CardZone.FORWARD));
                }
            };
        }

        // No corpus text reaches this today. It stays a claiming no-op rather than a null return on
        // purpose: returning null would hand the text back to the chain, and the parsers below this
        // one match with find() over a sentence that has already had its selection made. That is
        // precisely how 18-033R Yuna came to be swept by tryParseAllFieldEffect — an unhandled
        // followup doing nothing is a smaller wrong than a later parser doing something stronger
        // than the card. The gap is not silent either way: the description chain has no name for a
        // followup with no arm, so such an ability reads "OpponentSelects / ?" in the golden file.
        return ctx -> ctx.logEntry(
                "[ActionResolver] Opponent selects — followup not yet implemented: " + followup);
    }

    /**
     * The Forwards on the opponent's row that {@code spared} does not name — "all the other
     * Forwards opponent controls", where the opponent's own selection says which one is left alone.
     *
     * <p>Held as cards rather than indices, and settled before the effect touches anything: an
     * effect that breaks one Forward renumbers every index behind it, so indices resolved up front
     * would slide onto the wrong cards — or onto the spared one. Callers look each card's index up
     * again as they reach it, and skip one that has since gone.
     */
    private static List<CardData> otherOpponentForwards(GameContext ctx, List<ForwardTarget> spared) {
        boolean oppIsP1 = !ctx.isP1();
        List<CardData> kept = new ArrayList<>();
        for (ForwardTarget t : spared)
            if (t.zone() == ForwardTarget.CardZone.FORWARD)
                kept.add(t.isP1() ? ctx.p1Forward(t.idx()) : ctx.p2Forward(t.idx()));
        List<CardData> others = new ArrayList<>();
        int oppCount = oppIsP1 ? ctx.p1ForwardCount() : ctx.p2ForwardCount();
        for (int i = 0; i < oppCount; i++) {
            CardData c = oppIsP1 ? ctx.p1Forward(i) : ctx.p2Forward(i);
            boolean isSpared = false;
            for (CardData s : kept) if (s == c) { isSpared = true; break; }
            if (!isSpared) others.add(c);
        }
        return others;
    }

    /** Returns one selected Character to its owner's hand, dispatching by the zone it sits in. */
    private static void returnSelectedToOwnersHand(GameContext ctx, ForwardTarget t) {
        switch (t.zone()) {
            case FORWARD -> { if (t.isP1()) ctx.returnP1ForwardToHand(t.idx());
                              else          ctx.returnP2ForwardToHand(t.idx()); }
            case BACKUP  -> { if (t.isP1()) ctx.returnP1BackupToHand(t.idx());
                              else          ctx.returnP2BackupToHand(t.idx()); }
            case MONSTER -> { if (t.isP1()) ctx.returnP1MonsterToHand(t.idx());
                              else          ctx.returnP2MonsterToHand(t.idx()); }
            default      -> { }
        }
    }
    static Consumer<GameContext> tryParseChooseForwardsGainAbilityEot(String text) {
        Matcher m = CHOOSE_FORWARDS_GAIN_ABILITY_EOT.matcher(text.trim());
        if (!m.matches()) return null;
        boolean upTo  = m.group("upto") != null;
        int     count = Integer.parseInt(m.group("count"));
        String  ability = m.group("ability").trim();
        return ctx -> {
            ctx.logEntry("Effect: choose " + (upTo ? "up to " : "") + count
                    + " Forward(s) — grant until end of turn: " + ability);
            List<ForwardTarget> ts = selectTargets(ctx, count, upTo, false, false, null, null, null, false, false,
                    -1, null, -1, null, true, false, false, null, null, null, null, false, null, false);
            for (ForwardTarget t : ts) ctx.grantEotActionAbility(t, ability);
        };
    }
    /**
     * Parses "select up to N Backups [you control]. Activate them."; see the pattern. Selected the
     * way {@code tryParseSelectCharCostLeExclToBz} selects, through the ordinary picker with the
     * side the text prints: "you control" is the controller's own, and a bare "Backups" is either.
     */
    static Consumer<GameContext> tryParseSelectUpToNBackupsActivate(String text) {
        Matcher m = SELECT_UP_TO_N_BACKUPS_ACTIVATE.matcher(text.trim());
        if (!m.matches()) return null;
        boolean upTo  = m.group("upto") != null;
        int     count = Integer.parseInt(m.group("count"));
        boolean own   = m.group("own") != null;
        return ctx -> {
            ctx.logEntry("Effect: select " + (upTo ? "up to " : "") + count + " Backup(s)"
                    + (own ? " you control" : "") + " — activate them");
            List<ForwardTarget> ts = selectTargets(ctx, count, upTo, false, own, null, null, null, false, false,
                    -1, null, -1, null, false, true, false, null, null, null, null, false, null, false);
            for (ForwardTarget t : ts) ctx.activateTarget(t);
        };
    }
    /** Parses 21-048L Princess Sarah's EX Burst shield; see the pattern. */
    static Consumer<GameContext> tryParseChooseForwardCannotBeChosenByExBurstsEot(String text) {
        String core = stripRestrictionSentences(text);
        if (core.isEmpty()) core = text;
        if (!CHOOSE_FORWARD_GAINS_CANNOT_BE_CHOSEN_BY_EX_BURSTS_EOT.matcher(core.trim()).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: choose 1 Forward — it cannot be chosen by EX Bursts this turn");
            List<ForwardTarget> ts = selectTargets(ctx, 1, false, false, false, null, null, null, false, false,
                    -1, null, -1, null, true, false, false, null, null, null, null, false, null, false);
            for (ForwardTarget t : ts) ctx.shieldCannotBeChosenByExBurst(t);
        };
    }
    static Consumer<GameContext> tryParseChooseForwardPlacePetrification(String text) {
        if (!CHOOSE_FORWARD_PLACE_PETRIFICATION.matcher(text.trim()).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: choose 1 Forward — place 1 Petrification Counter (cannot attack/block; 《5》 to remove)");
            List<ForwardTarget> ts = selectTargets(ctx, 1, false, false, false, null, null, null, false, false,
                    -1, null, -1, null, true, false, false, null, null, null, null, false, null, false);
            if (ts.isEmpty()) return;
            ForwardTarget t = ts.get(0);
            CardData fwd = t.isP1() ? ctx.p1Forward(t.idx()) : ctx.p2Forward(t.idx());
            if (fwd != null) ctx.placeCounters(fwd, "Petrification", 1);
        };
    }
    /**
     * Parses "Choose 1 Forward opponent controls. [Name] gains its Special Ability until the end of the turn.
     * You can use this ability without paying any cost but only once."
     * Copies every isSpecial() ability from the chosen Forward to {@code source} as a free, once-per-turn
     * temp ability (all costs removed) that expires at end of turn.
     */
    static Consumer<GameContext> tryParseChooseOppFwdGainsSpecialAbilityFreeOnce(
            String text, CardData source) {
        Matcher m = CHOOSE_OPP_FWD_GAINS_SPECIAL_ABILITY_FREE_ONCE.matcher(text.trim());
        if (!m.matches()) return null;
        String logName = m.group("sourceName");
        return ctx -> {
            ctx.logEntry(logName + " — Choose 1 Forward opponent controls to copy its Special Ability");
            List<ForwardTarget> ts = selectTargets(ctx, 1, false, true, false,
                    null, null, null, false, false, -1, null, -1, null,
                    true, false, false, null, null, null, null, false, null, false);
            if (ts.isEmpty()) return;
            ForwardTarget t = ts.get(0);
            CardData chosen = t.isP1() ? ctx.p1Forward(t.idx()) : ctx.p2Forward(t.idx());
            if (chosen == null) return;
            List<ActionAbility> specials = specialsRepointed(chosen, source);
            if (specials.isEmpty()) {
                ctx.logEntry(chosen.name() + " has no Special Ability to copy");
                return;
            }
            for (ActionAbility special : specials) ctx.grantCopiedSpecialAbilityFreeOnce(source, special);
        };
    }

    /** Whether {@code effectText} is Kimahri's: it lends its own card the special ability of the Forward it chooses. */
    static boolean borrowsChosenSpecial(String effectText) {
        return effectText != null && CHOOSE_OPP_FWD_GAINS_SPECIAL_ABILITY_FREE_ONCE.matcher(effectText.trim()).matches();
    }

    /**
     * {@code donor}'s special abilities as {@code borrower} has them, through the rewrite Gogo's Mimic and
     * Clive's borrowed Eikon specials both use: a special that names its own card — Tidus's "Activate
     * Tidus", Odin (XVI)'s Iron Flash — would otherwise act on the donor. Costs are left as printed.
     */
    static List<ActionAbility> specialsRepointed(CardData donor, CardData borrower) {
        return donor.actionAbilities().stream().filter(ActionAbility::isSpecial)
                .map(a -> a.withEffectText(substituteSourceName(a.effectText(), donor.name(), borrower.name()))).toList();
    }
    /**
     * The two halves of "Choose up to as many [targets] as the [count source] you control": who may
     * be chosen, and what is counted to say how many. Read once off the text, for the parser and for
     * the choice made as the ability goes on the Stack ({@code ActionResolver.preSelectTargets}), so
     * the two cannot disagree on either.
     */
    record AsManyAsFieldCount(boolean opponentOnly, boolean selfOnly,
            boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String countJob, String countName, String countCategory, String countElement,
            boolean countForwards, boolean countBackups, boolean countMonsters) {

        /**
         * How many may be chosen now: the matching Characters the resolving player controls. "Job X
         * or Card Name Y" is the union of the two, which the count — ANDing a Job and a name it is
         * given together — is asked for in three parts.
         */
        int count(GameContext ctx) {
            if (countJob != null && countName != null)
                return countOf(ctx, countJob, null) + countOf(ctx, null, countName) - countOf(ctx, countJob, countName);
            return countOf(ctx, countJob, countName);
        }

        private int countOf(GameContext ctx, String job, String name) {
            return ctx.countSelfFieldCards(countForwards, countBackups, countMonsters,
                    job, name, countCategory, countElement);
        }

        /** The choice itself, of up to {@code count}. */
        List<ForwardTarget> choose(GameContext ctx, int count) {
            return ctx.selectCharacters(count, true, opponentOnly, selfOnly, null, null, -1, null, -1, null,
                    inclForwards, inclBackups, inclMonsters, null, null, null, null, false, null, false);
        }
    }

    /**
     * Damage divided among the chosen, as the text states it: how much there is to divide — read off
     * the board, since "If you control …, divide 10000 damage among them instead" and "5000
     * multiplied by each …" both count — and whether it goes equally.
     *
     * <p>The division is settled as the ability goes on the Stack, the amount and the split both
     * ({@code ActionResolver.settleDivisionForStack}): the FAQ for 28-016L Vivi, 27-012H Zell,
     * 28-015H Barret, 18-050L Yuri and 15-012H Faris. A target that has left before it resolves takes
     * its share with it; nothing is handed on. The parsers read it here again only for a division
     * nothing settled.
     */
    record DamageDivision(ToIntFunction<GameContext> total, boolean equally) {

        /**
         * The amount each of {@code targets} is dealt, in their order: all of it to a lone target,
         * an equal share each when the text says so, otherwise as the player divides it.
         * {@code null} when there is nothing to divide.
         */
        List<Integer> settle(GameContext ctx, List<ForwardTarget> targets, Function<ForwardTarget, CardData> cardOf) {
            int amount = total.applyAsInt(ctx);
            if (targets.isEmpty() || amount <= 0) return null;
            if (equally) return new ArrayList<>(Collections.nCopies(targets.size(),
                    roundUpToThousand(amount, targets.size())));
            if (targets.size() == 1) return new ArrayList<>(List.of(amount));
            List<CardData> cards = new ArrayList<>();
            for (ForwardTarget t : targets) cards.add(cardOf.apply(t));
            return ctx.divideDamageAmount(amount, "Divide Damage: ", cards);
        }
    }

    /**
     * The amounts {@code ts} are dealt: the division settled as the ability went on the Stack, handed
     * over for the targets it still has ({@link GameContext#consumeSettledDivision}), or — when
     * nothing was settled — {@code division} divided now.
     */
    private static List<Integer> settledOrSettle(GameContext ctx, List<ForwardTarget> ts, DamageDivision division,
            Function<ForwardTarget, CardData> cardOf) {
        List<Integer> settled = ctx.consumeSettledDivision();
        if (settled != null && !ts.isEmpty() && settled.size() == ts.size()) {
            ctx.logEntry("Divided as it went on the Stack: " + settled);
            return settled;
        }
        return division.settle(ctx, ts, cardOf);
    }

    /** Deals each of {@code ts} its share of {@code amounts}, P1's side first; a share of 0 deals nothing. */
    static void dealDivided(GameContext ctx, List<ForwardTarget> ts, List<Integer> amounts, boolean unreduced) {
        if (amounts == null || amounts.size() != ts.size()) return;
        Map<ForwardTarget, Integer> amountByTarget = new HashMap<>();
        for (int i = 0; i < ts.size(); i++) amountByTarget.put(ts.get(i), amounts.get(i));
        for (boolean side : new boolean[]{true, false})
            sortedByIdxDesc(ts, side).forEach(t -> {
                int amt = amountByTarget.get(t);
                if (amt > 0) damageTargetMaybeUnreduced(ctx, t, amt, unreduced);
            });
    }

    /**
     * "Divide N damage [equally] among them. [If &lt;cond&gt;, divide M damage among them instead.]",
     * read from wherever the divide sentence stands in {@code text} — a followup that opens with it,
     * or a whole effect text with the choice ahead of it. {@code null} when there is none.
     */
    static DamageDivision divideClause(String text, CardData source) {
        Matcher divideM = DIVIDE_DAMAGE_PATTERN.matcher(text);
        if (!divideM.find()) return null;
        int baseDamage = Integer.parseInt(divideM.group("amount"));
        boolean equally = divideM.group("mode") != null;
        int sentenceEnd = text.indexOf(". ", divideM.start());
        String cond = sentenceEnd >= 0 ? text.substring(sentenceEnd + 2) : "";
        Matcher condM = DIVIDE_DAMAGE_INSTEAD_COND.matcher(cond);
        if (condM.find()) {
            DamageInsteadCondition parsed = bindConditionToSource(parseDamageInsteadCondition(condM.group("cond").trim()), source);
            // Anchored to "divide N damage" specifically — a bare \d+ search would wrongly grab a
            // digit embedded in the condition text itself (e.g. "Category FFTA2").
            Matcher altM = DIVIDE_DAMAGE_PATTERN.matcher(cond);
            if (parsed != null && altM.find()) {
                int altDamage = Integer.parseInt(altM.group("amount"));
                return new DamageDivision(ctx -> insteadConditionMet(ctx, parsed) ? altDamage : baseDamage, equally);
            }
        }
        return new DamageDivision(ctx -> baseDamage, equally);
    }

    /**
     * "Deal them a total amount of damage equal to N multiplied by each &lt;what&gt;, split as you wish
     * among the chosen Forwards." (15-012H Faris, 29-103H Setzer), when {@code sentence} is that
     * sentence; {@code null} otherwise.
     */
    static DamageDivision multipliedSplit(String sentence) {
        Matcher totalM = FOLLOWUP_TOTAL_DAMAGE_MULTIPLIED_SPLIT.matcher(sentence.trim());
        if (!totalM.matches()) return null;
        ToIntFunction<GameContext> perWhat = multipliedDamageCount(totalM.group("what"));
        if (perWhat == null) return null;
        int per = Integer.parseInt(totalM.group("per"));
        return new DamageDivision(ctx -> per * perWhat.applyAsInt(ctx), false);
    }

    /**
     * The division a whole effect text makes, if any — its divide sentence, or a sentence of the
     * multiplied-total wording, tried with and without its closing period as the followup chain
     * hands it either way.
     */
    static DamageDivision damageDivisionOf(String text, CardData source) {
        if (text == null) return null;
        DamageDivision divide = divideClause(text, source);
        if (divide != null) return divide;
        for (String sentence : text.split("(?<=[.])\\s+")) {
            String s = sentence.trim();
            DamageDivision split = multipliedSplit(s);
            if (split == null && s.endsWith(".")) split = multipliedSplit(s.substring(0, s.length() - 1));
            if (split != null) return split;
        }
        return null;
    }

    /** {@link AsManyAsFieldCount} for {@code text}, or {@code null} when it is not this wording or its count source is unread. */
    static AsManyAsFieldCount asManyAsFieldCount(String text) {
        if (text == null) return null;
        Matcher m = CHOOSE_AS_MANY_AS_FIELD_COUNT.matcher(text.trim());
        return m.matches() ? asManyAsFieldCount(m) : null;
    }

    private static AsManyAsFieldCount asManyAsFieldCount(Matcher m) {
        String targetTypeRaw = m.group("targetType").trim();
        String targetSide    = m.group("targetSide");
        String countElem     = m.group("countElement");
        String countSrc      = m.group("countSrc").trim();

        String tgtLow = targetTypeRaw.toLowerCase();
        boolean inclForwards = tgtLow.startsWith("forward") || tgtLow.startsWith("character");
        boolean inclBackups  = tgtLow.startsWith("backup")  || tgtLow.startsWith("character");
        boolean inclMonsters = tgtLow.startsWith("monster") || tgtLow.startsWith("character");

        // An unqualified "Choose ... Characters" is both fields — the printing says "opponent
        // controls" when it means one side, and 22-024L / 24-021H Kurasame are the same character
        // printed both ways, so the omission on 22-024L is deliberate. Defaulting the absent side
        // to self used to make a Dull-and-Freeze option land only on the player's own board, which
        // is strictly worse than the printed card rather than merely narrower.
        boolean opponentOnly = targetSide != null && targetSide.toLowerCase().contains("opponent");
        boolean selfOnly     = targetSide != null && !opponentOnly;

        String  countJobFilter  = null;
        String  countNameFilter = null;
        String  countCatFilter  = null;
        boolean countFwds = true, countBkps = true, countMons = true;

        Matcher jbm = JOB_BRACKET_PATTERN.matcher(countSrc);
        if (jbm.find()) {
            countJobFilter = jbm.group(1).trim();
        } else if (countSrc.toLowerCase().startsWith("category ")) {
            String rest = countSrc.substring("category ".length()).trim();
            int sp = rest.indexOf(' ');
            if (sp >= 0) {
                countCatFilter = rest.substring(0, sp);
                String csType = rest.substring(sp + 1).trim().toLowerCase();
                countFwds = csType.startsWith("forward") || csType.startsWith("character");
                countBkps = csType.startsWith("backup")  || csType.startsWith("character");
                countMons = csType.startsWith("monster") || csType.startsWith("character");
            } else {
                countCatFilter = rest;
            }
        } else if (countSrc.toLowerCase().startsWith("job ")) {
            String rest = countSrc.substring("job ".length()).trim();
            // "Job Ninja or Card Name Ninja" (11-094C Zangetsu) is a Job and a name, not one Job of
            // that whole spelling, which no card carries.
            Matcher orName = JOB_OR_CARD_NAME_REST.matcher(rest);
            if (orName.matches()) {
                rest            = orName.group("job").trim();
                countNameFilter = orName.group("name")
                        .replaceAll("(?i)\\s+(Forwards?|Backups?|Monsters?|Characters?)\\s*$", "").trim();
            }
            countJobFilter = rest.replaceAll("(?i)\\s+(Forwards?|Backups?|Monsters?|Characters?)\\s*$", "").trim();
        } else {
            String csTypeLow = countSrc.toLowerCase().replaceAll("s$", "");
            if (csTypeLow.equals("forward") || csTypeLow.equals("backup")
                    || csTypeLow.equals("monster") || csTypeLow.equals("character")) {
                countFwds = csTypeLow.equals("forward") || csTypeLow.equals("character");
                countBkps = csTypeLow.equals("backup")  || csTypeLow.equals("character");
                countMons = csTypeLow.equals("monster") || csTypeLow.equals("character");
            } else {
                return null;
            }
        }
        return new AsManyAsFieldCount(opponentOnly, selfOnly, inclForwards, inclBackups, inclMonsters,
                countJobFilter, countNameFilter, countCatFilter, countElem, countFwds, countBkps, countMons);
    }

    /**
     * Parses "Choose as many [Type] [opponent controls] as [the] [Element] [CountSource] you control.
     * [Dull/Activate/Freeze/Dull-and-Freeze] them."
     *
     * <p>The choice is made as the ability goes on the Stack, counted then
     * ({@code ActionResolver.preSelectTargets}), and stands as it resolves however the count has
     * moved since: 23-094C Y'shtola still dulls both Forwards she chose once one of her Scions has
     * left. Only a choice still to be made counts at resolution.
     */
    static Consumer<GameContext> tryParseChooseAsManyAsFieldCount(String text, CardData source) {
        Matcher m = CHOOSE_AS_MANY_AS_FIELD_COUNT.matcher(text.trim());
        if (!m.matches()) return null;
        AsManyAsFieldCount spec = asManyAsFieldCount(m);
        if (spec == null) return null;

        String targetTypeRaw = m.group("targetType").trim();
        String targetSide    = m.group("targetSide");
        String countElem     = m.group("countElement");
        String countSrc      = m.group("countSrc").trim();
        String followupText  = m.group("followup").trim();

        // The followup can carry a second sentence gating one more action on the board — 22-022R
        // Quistis's "Dull them. If you control 3 or more Category VIII Forwards, also Freeze them."
        // The verb reads below scan with find(), so left whole that gated "Freeze" is taken as part
        // of the primary and applied unconditionally; split first, and read them out of the first
        // sentence only.
        String secondaryText = null;
        int secondaryAt = sentenceBreakOutsideQuotes(followupText);
        if (secondaryAt >= 0) {
            secondaryText = followupText.substring(secondaryAt + 2).trim();
            followupText  = followupText.substring(0, secondaryAt).trim();
        }
        // A second sentence this cannot read declines the whole ability rather than resolving the
        // first half alone. Fail closed: an ability that reports "?" is a known gap, while one that
        // quietly drops a printed sentence is a bug nobody is looking for.
        final BiConsumer<GameContext, List<ForwardTarget>> gatedAction;
        final Predicate<GameContext> gate;
        final String gateLabel;
        if (secondaryText == null || secondaryText.isEmpty()) {
            gatedAction = null; gate = null; gateLabel = null;
        } else {
            Matcher gateM = FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_ACTION.matcher(secondaryText);
            if (!gateM.matches()) return null;
            String gatedText = gateM.group("action").trim();
            // Both halves have to be understood before either is claimed, exactly as the choose
            // chain's copy of this gate requires: the pool being counted and the action it gates.
            gatedAction = parseTargetAction(gatedText, 0);
            gate        = selfControlsGate(gateM);
            if (gatedAction == null || gate == null) return null;
            gateLabel   = selfControlsGateLabel(gateM) + ", " + gatedText;
        }

        // "Dull them and Freeze them." is one action, not a Dull that happens to mention freezing —
        // checked ahead of the plain Dull and Freeze reads, both of which find() inside it.
        boolean doActivate    = FOLLOWUP_ACTIVATE.matcher(followupText).find();
        boolean doDullFreeze  = !doActivate && FOLLOWUP_DULL_AND_FREEZE.matcher(followupText).find();
        boolean doDull        = !doActivate && !doDullFreeze && FOLLOWUP_DULL.matcher(followupText).find();
        boolean doFreeze      = !doActivate && !doDullFreeze && !doDull
                                && FOLLOWUP_FREEZE.matcher(followupText).find();
        if (!doActivate && !doDullFreeze && !doDull && !doFreeze) return null;

        final boolean fDullFreeze = doDullFreeze;
        final String  action = doActivate ? "Activate" : doDullFreeze ? "Dull and Freeze"
                             : doDull ? "Dull" : "Freeze";
        final String  logPfx = "Choose up to as many " + targetTypeRaw
                + (targetSide != null ? " " + targetSide : "")
                + " as " + (countElem != null ? countElem + " " : "") + countSrc + " you control";

        return ctx -> {
            // A choice made as the ability went on the Stack stands whatever the count is now. Taken
            // and put straight back, so the selectTargets below is the one that consumes it.
            List<ForwardTarget> chosenOnStack = ctx.consumePreloadedTargets();
            if (chosenOnStack != null) ctx.preloadTargets(chosenOnStack);
            int count = spec.count(ctx);
            if (chosenOnStack == null && count <= 0) {
                ctx.logEntry(logPfx + " — count=0, nothing to choose");
                ctx.markEffectFizzled();
                return;
            }
            ctx.logEntry(logPfx + (chosenOnStack != null ? " (chosen as it went on the Stack)"
                    : " (count=" + count + ")") + " — " + action);
            List<ForwardTarget> ts = selectTargets(ctx, Math.max(count, 1), true,
                    spec.opponentOnly(), spec.selfOnly(), null, null, null, false, false,
                    -1, null, -1, null,
                    spec.inclForwards(), spec.inclBackups(), spec.inclMonsters(),
                    null, null, null, null, false, null, false);
            if (doActivate) {
                sortedByIdxDesc(ts, true) .forEach(ctx::activateTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::activateTarget);
            } else if (fDullFreeze) {
                sortedByIdxDesc(ts, true) .forEach(ctx::dullAndFreezeTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::dullAndFreezeTarget);
            } else if (doDull) {
                sortedByIdxDesc(ts, true) .forEach(ctx::dullTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::dullTarget);
            } else {
                sortedByIdxDesc(ts, true) .forEach(ctx::freezeTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::freezeTarget);
            }
            // The gated second sentence acts on the same cards the first one chose.
            if (gate != null) {
                if (gate.test(ctx)) {
                    ctx.logEntry("Effect: " + gateLabel);
                    gatedAction.accept(ctx, ts);
                } else {
                    ctx.logEntry("Condition not met — " + gateLabel + " skipped");
                }
            }
        };
    }
    /**
     * The {@code " + <name>"} that a {@link #tryParseChooseAsManyAsFieldCount} description appends
     * when the followup carries a gated second sentence, and {@code ""} when it does not.
     *
     * <p>Split off the parser rather than re-derived in the naming chain so the two cannot drift on
     * which sentence was claimed. Reaching a gate match here means the parser read it too — it
     * returns null otherwise — so no second validation is needed.
     */
    static String asManyAsFieldCountGateSuffix(String text) {
        Matcher m = CHOOSE_AS_MANY_AS_FIELD_COUNT.matcher(text.trim());
        if (!m.matches()) return "";
        String followup = m.group("followup").trim();
        int at = sentenceBreakOutsideQuotes(followup);
        if (at < 0) return "";
        return FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_ACTION
                .matcher(followup.substring(at + 2).trim()).matches()
                        ? " + IfSelfControlsNElementTypeAction" : "";
    }
    /**
     * Parses "Choose up to the same number of Characters as the Job X in your Break Zone and/or
     * Job X you own removed from the game. [Dull/Activate/Freeze] them." (Jill 26-034L). The count
     * is computed at resolution time from the acting player's Break Zone and removed-from-game zone.
     */
    /**
     * Parses "Choose up to the same number of &lt;Type&gt; [opponent controls] as the [Category X]
     * &lt;Type&gt; put in the Break Zone from your field during this turn. Deal them N damage." —
     * 18-110H Xande, and 19-010H Sabin narrowed to Category VI.
     *
     * <p>The count is read when the ability resolves, from the turn tally rather than from a zone:
     * a Break Zone count would include cards that were discarded, milled or put there on an earlier
     * turn, none of which the sentence asks about.
     *
     * <p>Damage is the only followup read. Both printings of this count source deal it, and a verb
     * this cannot read declines the whole ability rather than choosing targets and doing nothing to
     * them.
     */
    static Consumer<GameContext> tryParseChooseAsManyAsPutToBzThisTurn(String text) {
        Matcher m = CHOOSE_AS_MANY_AS_PUT_TO_BZ_THIS_TURN.matcher(text.trim());
        if (!m.matches()) return null;

        String targetTypeRaw = m.group("targetType").trim();
        String targetSide    = m.group("targetSide");
        String countTypeRaw  = m.group("countType").trim().toLowerCase(Locale.ROOT);
        String followupText  = m.group("followup").trim();
        final String countCategory = m.group("countCategory") != null
                ? m.group("countCategory").trim() : null;

        Matcher dmgM = FOLLOWUP_DAMAGE.matcher(followupText);
        if (!dmgM.find()) return null;
        final int damage = Integer.parseInt(dmgM.group("amount"));

        String tgtLow = targetTypeRaw.toLowerCase(Locale.ROOT);
        final boolean inclForwards = tgtLow.startsWith("forward") || tgtLow.startsWith("character");
        final boolean inclBackups  = tgtLow.startsWith("backup")  || tgtLow.startsWith("character");
        final boolean inclMonsters = tgtLow.startsWith("monster") || tgtLow.startsWith("character");

        final boolean opponentOnly = targetSide != null && targetSide.toLowerCase(Locale.ROOT).contains("opponent");
        final boolean selfOnly     = targetSide != null && !opponentOnly;

        // null is the primitive's "any Character", which is what the unqualified wording means.
        final String countType = countTypeRaw.startsWith("character") ? null
                : countTypeRaw.startsWith("forward") ? "Forward"
                : countTypeRaw.startsWith("backup")  ? "Backup" : "Monster";

        final String logPfx = "Choose up to as many " + targetTypeRaw
                + (targetSide != null ? " " + targetSide : "")
                + " as the " + (countCategory != null ? "Category " + countCategory + " " : "")
                + m.group("countType").trim()
                + " put into the Break Zone from your field this turn";
        return ctx -> {
            int count = ctx.countSelfPutFromFieldToBzThisTurn(countType, countCategory);
            if (count <= 0) {
                ctx.logEntry(logPfx + " — count=0, nothing to choose");
                ctx.markEffectFizzled();
                return;
            }
            ctx.logEntry(logPfx + " (count=" + count + ") — Deal " + damage + " damage");
            List<ForwardTarget> ts = selectTargets(ctx, count, true,
                    opponentOnly, selfOnly, null, null, null, false, false,
                    -1, null, -1, null,
                    inclForwards, inclBackups, inclMonsters, null, null, null, null, false, null, false);
            eachAtOnce(ctx, ts, t -> ctx.damageTarget(t, damage));
        };
    }
    static Consumer<GameContext> tryParseChooseAsManyAsBzRfgJobCount(String text) {
        Matcher m = CHOOSE_AS_MANY_AS_BZ_RFG_JOB.matcher(text.trim());
        if (!m.matches()) return null;

        String targetTypeRaw = m.group("targetType").trim();
        String job           = m.group("job").trim();
        String followupText  = m.group("followup").trim();

        String tgtLow = targetTypeRaw.toLowerCase();
        final boolean inclForwards = tgtLow.startsWith("forward") || tgtLow.startsWith("character");
        final boolean inclBackups  = tgtLow.startsWith("backup")  || tgtLow.startsWith("character");
        final boolean inclMonsters = tgtLow.startsWith("monster") || tgtLow.startsWith("character");

        boolean doActivate = FOLLOWUP_ACTIVATE.matcher(followupText).find();
        boolean doDull     = FOLLOWUP_DULL.matcher(followupText).find();
        boolean doFreeze   = !doActivate && !doDull && FOLLOWUP_FREEZE.matcher(followupText).find();
        if (!doActivate && !doDull && !doFreeze) return null;

        final String  action = doActivate ? "Activate" : doDull ? "Dull" : "Freeze";
        final boolean fActivate = doActivate, fDull = doDull;
        final String  logPfx = "Choose up to as many " + targetTypeRaw
                + " as Job " + job + " in your Break Zone and/or removed from the game";
        return ctx -> {
            int count = ctx.countSelfBreakZoneAndRfgCards(null, job);
            if (count <= 0) {
                ctx.logEntry(logPfx + " — count=0, nothing to choose");
                ctx.markEffectFizzled();
                return;
            }
            ctx.logEntry(logPfx + " (count=" + count + ") — " + action);
            List<ForwardTarget> ts = selectTargets(ctx, count, true,
                    false, false, null, null, null, false, false,
                    -1, null, -1, null,
                    inclForwards, inclBackups, inclMonsters, null, null, null, null, false, null, false);
            if (fActivate) {
                sortedByIdxDesc(ts, true) .forEach(ctx::activateTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::activateTarget);
            } else if (fDull) {
                sortedByIdxDesc(ts, true) .forEach(ctx::dullTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::dullTarget);
            } else {
                sortedByIdxDesc(ts, true) .forEach(ctx::freezeTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::freezeTarget);
            }
        };
    }

    /**
     * Parses "Choose &lt;target&gt;. At the end of your opponent's turn, &lt;action&gt; it."
     * (28-043R Gi Nattak) — the target is picked when the ability resolves, the action lands at
     * the end of the opponent's next turn.
     *
     * <p>Neither half stands alone: the choose clause on its own silently drops the delayed
     * action, which is how this card used to resolve, and the delayed clause on its own has no
     * target. The chosen targets are captured from {@link GameContext#lastChosenTargets} and
     * closed over, so the queued effect acts on the cards picked now rather than re-selecting
     * later.
     */
    static Consumer<GameContext> tryParseChooseThenEndOfOppTurnAction(
            String text, CardData source, int xValue) {
        Matcher m = CHOOSE_THEN_END_OF_OPP_TURN_ACTION.matcher(text.trim());
        if (!m.find()) return null;

        final boolean upTo = m.group("upto") != null;
        final boolean nextTurn = m.group("next") != null;
        final int count = Integer.parseInt(m.group("count"));
        final String cond = m.group("cond") != null ? m.group("cond").toLowerCase(Locale.ROOT) : null;
        final String actionText = m.group("action").trim();

        BiConsumer<GameContext, List<ForwardTarget>> action = parseTargetAction(actionText, xValue);
        if (action == null) return null;

        return ctx -> {
            ctx.logEntry("Choose " + (upTo ? "up to " : "") + count + (cond != null ? " " + cond : "")
                    + " Forward(s) opponent controls — " + actionText
                    + " at the end of your opponent's " + (nextTurn ? "next " : "") + "turn");
            List<ForwardTarget> chosen = List.copyOf(selectTargets(ctx, count, upTo, true, false,
                    cond, null, null, false, false, -1, null, -1, null,
                    true, false, false, null, null, null, null, false, null, false));
            if (chosen.isEmpty()) {
                ctx.logEntry("End-of-opponent-turn effect: nothing chosen — not queued");
                return;
            }
            // By the card, not the slot: a whole turn passes, and the opponent's row moves in it.
            List<CardRef> held = ctx.holdForLater(chosen);
            Consumer<GameContext> delayed = later -> {
                List<ForwardTarget> now = later.slotsNowOf(held);
                if (!now.isEmpty()) action.accept(later, now);
            };
            if (nextTurn) ctx.addEndOfOpponentNextTurnEffect(delayed);
            else          ctx.addEndOfOpponentTurnEffect(delayed);
        };
    }
}
