package shufflingway;

import static shufflingway.ActionResolverPatterns.*;

import static shufflingway.ActionResolver.*;

import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cost parsers split out of {@link ActionResolver}.
 *
 * <p>Bodies only: {@code ActionResolver} keeps every dispatch chain and calls these
 * through a wildcard static import, so call order -- which is load-bearing, because
 * matchers use {@code find()} -- is unchanged.
 */
final class ActionResolverCost {

	private ActionResolverCost() {}

    static Consumer<GameContext> tryParseNoForwardCostCannotAttack(String text) {
        Matcher m = NO_FORWARD_COST_CANNOT_ATTACK.matcher(text.trim());
        if (!m.matches()) return null;
        String costStr = m.group("cost");
        int    costVal = costStr != null ? Integer.parseInt(costStr) : -1;
        String costCmp = m.group("costcmp");
        return ctx -> {
            String label = costVal >= 0
                    ? "cost " + costVal + (costCmp != null ? " or " + costCmp : "")
                    : "any cost";
            ctx.logEntry("Effect: No Forward of " + label + " can attack this turn");
            for (int i = 0; i < ctx.p1ForwardCount(); i++)
                if (meetsCostFilter(ctx.p1Forward(i).cost(), costVal, costCmp)) ctx.setP1ForwardCannotAttack(i);
            for (int i = 0; i < ctx.p2ForwardCount(); i++)
                if (meetsCostFilter(ctx.p2Forward(i).cost(), costVal, costCmp)) ctx.setP2ForwardCannotAttack(i);
        };
    }
    /**
     * Hojo followup: "Choose 1 Forward in your Break Zone with a cost inferior to that of the
     * removed Forward. Play it onto the field."
     * Reads {@link GameContext#lastRemovedFromGameCardCost()} to determine the cost ceiling.
     */
    static Consumer<GameContext> tryParseChooseFwdBzCostInferiorToRemovedPlay(String text) {
        if (!CHOOSE_FWD_BZ_COST_INFERIOR_TO_REMOVED_PLAY.matcher(text).find()) return null;
        return ctx -> {
            int removedCost = ctx.lastRemovedFromGameCardCost();
            if (removedCost <= 0) { ctx.logEntry("No removed Forward cost tracked — cannot play from BZ"); return; }
            int costCeiling = removedCost - 1; // "inferior to N" = cost ≤ N-1
            ctx.logEntry("Choose 1 Forward from own Break Zone with cost < " + removedCost);
            List<ForwardTarget> ts = ctx.selectCharactersFromBreakZone(1, false, false, false,
                    null, null, costCeiling, "less", -1, null,
                    true, false, false, null, null, null, null, false, null, false);
            ts.forEach(ctx::playTargetOntoField);
        };
    }
    /**
     * Parses "Until the end of your turn, you can cast [CardName] removed by this ability's
     * cost." — reachable both standalone and as a choose-effect secondary (the secondary
     * fallback re-enters {@link #parse}).
     */
    static Consumer<GameContext> tryParseCastRfgCostCardThisTurn(String text) {
        Matcher m = CAST_RFG_COST_CARD_THIS_TURN.matcher(text.trim());
        if (!m.matches()) return null;
        String name = m.group("name").trim();
        return ctx -> ctx.makeRfgCostCardCastableThisTurn(name);
    }
    static Consumer<GameContext> tryParseForwardsOfCostCannotBlock(String text) {
        Matcher m = STANDALONE_FORWARDS_OF_COST_CANNOT_BLOCK.matcher(text);
        if (!m.matches()) return null;
        int costVal = Integer.parseInt(m.group("costval"));
        boolean orLess = m.group("cmp").equalsIgnoreCase("less");
        return ctx -> {
            ctx.logEntry("Effect: All Forwards of cost " + costVal + " or " + (orLess ? "less" : "more") + " cannot block this turn");
            for (int i = 0; i < ctx.p1ForwardCount(); i++)
                if (orLess ? ctx.p1Forward(i).cost() <= costVal : ctx.p1Forward(i).cost() >= costVal)
                    ctx.setP1ForwardCannotBlock(i);
            for (int i = 0; i < ctx.p2ForwardCount(); i++)
                if (orLess ? ctx.p2Forward(i).cost() <= costVal : ctx.p2Forward(i).cost() >= costVal)
                    ctx.setP2ForwardCannotBlock(i);
        };
    }
    static Consumer<GameContext> tryParseAllFwdsBlockedOnlyByLowerCostThisTurn(String text) {
        if (!ALL_FWDS_BLOCKED_ONLY_BY_LOWER_COST_THIS_TURN.matcher(text).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Each Forward can only be blocked by a Forward with cost ≤ its own this turn");
            ctx.setAllForwardsCannotBeBlockedByHigherCostThisTurn();
        };
    }
    static Consumer<GameContext> tryParseMayPayCostThenEffect(String text, CardData source, int xValue) {
        Matcher m = MAY_PAY_COST_THEN_EFFECT.matcher(text.trim());
        if (!m.matches()) return null;
        Object[] tally = tallyCostRun(m.group("costs"));
        if (tally == null) return null;
        final int    cp       = (Integer) tally[0];
        final String element  = (String)  tally[1];
        final int    crystals = (Integer) tally[2];
        final String effectText = m.group("effect").trim();
        Consumer<GameContext> payoff = parse(effectText, source, xValue);
        if (payoff == null) return null;
        Consumer<GameContext> effect = afterPaying(m.group("when") != null, source, effectText, xValue, payoff);
        // A payoff that plays from hand needs a card there (14-019R Red XIII): the payer must not
        // discard it for the CP. Asked at resolution, against the hand as it is then.
        Function<GameContext, CardData> needed =
                ActionResolverHand.bestPlayableFromHand(effectText, xValue);
        if (needed != null)
            return ctx -> ctx.mayPayCostToEffect(cp, element, crystals, effect, needed.apply(ctx));
        return ctx -> ctx.mayPayCostToEffect(cp, element, crystals, effect);
    }
    /**
     * "You may pay 《Fire》《Fire》《Fire》. When you do so, [effect]." — an Element repeated, with or
     * without generic CP on top. {@link #tryParseMayPayCostThenEffect} declines these runs because
     * it is also handed auto abilities whose payment the trigger layer charges; this sibling takes
     * only the sentences that literally say "You may", and only the runs the other one declines, so
     * it claims nothing that parser reads. Written for the SelectFollowingActions options that went
     * "unrecognized" when picked: 10-131S, 17-076H, 17-097H, 9-053R.
     */
    static Consumer<GameContext> tryParseYouMayPayElementRunThenEffect(String text, CardData source, int xValue) {
        Matcher m = YOU_MAY_PAY_CP_RUN_THEN_EFFECT.matcher(text.trim());
        if (!m.matches()) return null;
        String element = null;
        int count = 0, generic = 0;
        Matcher t = COST_TOKEN.matcher(m.group("costs"));
        while (t.find()) {
            String tok = t.group(1).trim();
            if (tok.matches("\\d+")) generic += Integer.parseInt(tok);
            else if (tok.equalsIgnoreCase("C") || tok.equalsIgnoreCase("X")) return null;
            else if (element == null) { element = tok; count = 1; }
            else if (element.equalsIgnoreCase(tok)) count++;
            else return null;                               // two Elements: not a run of one
        }
        if (element == null || (count < 2 && generic == 0)) return null;   // the other parser's
        String effectText = m.group("effect").trim();
        Consumer<GameContext> payoff = parse(effectText, source, xValue);
        if (payoff == null) return null;
        Consumer<GameContext> effect = afterPaying(m.group("when") != null, source, effectText, xValue, payoff);
        final String elem = element;
        final int n = count, g = generic;
        return g == 0
                ? ctx -> ctx.mayPayElementCpToEffect(elem, n, effect)
                : ctx -> ctx.mayPayElementAndGenericCpToEffect(elem, n, g, effect);
    }

    /**
     * Parses "[you may pay 《X》.] if you don't pay 《X》, [consequence]", and Opus 30's "you pay 《X》
     * or [consequence]" (30-077R Zack). The consequence must itself be a supported effect —
     * otherwise the whole ability stays unparsed rather than silently resolving as an unconditional
     * consequence, which is what the bare consequence patterns would do if this gate let the text
     * through.
     */
    static Consumer<GameContext> tryParseIfNotPayOrElse(String text, CardData source, int xValue) {
        Matcher m = IF_NOT_PAY_OR_ELSE.matcher(text.trim());
        if (!m.matches()) return null;
        boolean newWording     = m.group("paycost") != null;
        String cost            = (newWording ? m.group("paycost") : m.group("cost")).trim();
        String consequenceText = (newWording ? m.group("payconsequence") : m.group("consequence")).trim();
        Consumer<GameContext> consequence = parse(consequenceText, source, xValue);
        if (consequence == null) return null;

        int    cp       = 0;
        int    crystals = 0;
        String element  = null;
        if (cost.equalsIgnoreCase("C"))        crystals = 1;
        else if (cost.matches("\\d+"))         cp = Integer.parseInt(cost);
        else                                   element = cost;

        final int    fCp = cp, fCrystals = crystals;
        final String fElement = element;
        return ctx -> {
            ctx.logEntry("Effect: Pay 《" + cost + "》, or else: " + consequenceText);
            ctx.mayPayCostOrElse(fCp, fElement, fCrystals, () -> consequence.accept(ctx));
        };
    }
    /**
     * {@link #tryParsePayCpWhenDoSo} for a run of two or more Elements — 28-122R Rufus's
     * 《Earth》《Lightning》, 15-140S Rufus's 《Ice》《Ice》《Lightning》《Lightning》《2》. Neither
     * {@link #tryParseMayPayCostThenEffect} nor {@link #tryParseYouMayPayElementRunThenEffect}
     * takes one, and the choose chain then claimed the payoff by itself under a name that hid the
     * payment. The trigger layer charges the run, as it does every "pay … When you do so".
     */
    static Consumer<GameContext> tryParsePayMixedElementsWhenDoSo(String text, CardData source, int xValue) {
        Matcher m = PAY_CP_WHEN_DO_SO.matcher(text);
        if (!m.find() || AutoAbilityTriggers.payRunElementNeeds(m.group("cost")).size() < 2) return null;
        return tryParsePayCpWhenDoSo(text, source, xValue);
    }
    /**
     * Parses "pay 《…》. When you do so, [followup]." — the payment sentence an auto-ability's
     * effect text can begin with.
     *
     * <p>{@code xValue} reaches the followup, which is where the 《X》 in these texts is spent:
     * "of cost X" on the eight search printings, and "choose X dull Forwards" on 25-057R Cutter.
     * The payment itself is not charged here — {@code AutoAbilityTriggers} intercepts these ahead
     * of {@code parse()} and runs the dialog — so this arm is what names and describes them.
     */
    static Consumer<GameContext> tryParsePayCpWhenDoSo(String text, CardData source, int xValue) {
        Matcher m = PAY_CP_WHEN_DO_SO.matcher(text);
        if (!m.find()) return null;
        String costDesc    = m.group("cost").trim();
        String followupText = m.group("followup").trim();
        Consumer<GameContext> followup = parsePayGatedFollowup(followupText, source, xValue);
        if (followup == null) return null;
        return ctx -> {
            ctx.logEntry("Effect: Pay " + costDesc + " CP, then: " + followupText);
            followup.accept(ctx);
        };
    }
    /** Parses "select 1 [type] of cost N or less other than [name] you control. Put it into the Break Zone." */
    static Consumer<GameContext> tryParseSelectCharCostLeExclToBz(String text, CardData source) {
        Matcher m = SELECT_1_CHAR_COST_LE_EXCL_TO_BZ.matcher(text.trim());
        if (!m.matches()) return null;
        String type        = m.group("type");
        int    costVal     = Integer.parseInt(m.group("costval"));
        String excludeName = m.group("excludename").trim();
        boolean inclFwd = type.matches("(?i)Forward|Character");
        boolean inclBkp = type.matches("(?i)Backup|Character");
        boolean inclMon = type.matches("(?i)Monster|Character");
        return ctx -> {
            ctx.logEntry("Effect: select 1 " + type + " of cost ≤ " + costVal + " other than " + excludeName + " you control → Break Zone");
            ctx.setAiOwnPick(GameContext.AiOwnPick.SPEND, source);
            List<ForwardTarget> targets = ctx.selectCharacters(1, false, false, true,
                    null, null, costVal, "less", -1, null,
                    inclFwd, inclBkp, inclMon,
                    null, null, null, excludeName, false, null, false);
            for (ForwardTarget t : targets) ctx.forceTargetToBreakZone(t);
        };
    }
    /**
     * Parses the "Choose 1 [Summon/ability type(s)] [optional 'opponent's']. If your opponent
     * doesn't pay 《N》, cancel its effect." family (Dull's active/action-ability cost form), and
     * its Opus 30 wording "Your opponent pays 《N》 or cancel its effect." (30-027C Celes). Builds
     * the target filter the same way as {@link #tryParseCancelAbilityOnStack}, additionally
     * restricting to the opponent's entries when "opponent's" qualifies the type — composed at
     * resolution time since the canceller's side is only known once the effect actually runs.
     */
    static Consumer<GameContext> tryParseCancelStackEntryUnlessPay(String text) {
        Matcher m = CANCEL_STACK_ENTRY_UNLESS_PAY.matcher(text.trim());
        if (!m.find()) return null;
        String types = m.group("types").trim();
        boolean opponentsOnly = m.group("opponents") != null;
        int cost = cancelUnlessPayCost(m);
        java.util.function.Predicate<StackEntry> baseFilter = parseAbilityTypeFilter(types);
        String prompt = "Choose 1 " + (opponentsOnly ? "opponent's " : "") + types + " to threaten:";
        return ctx -> {
            java.util.function.Predicate<StackEntry> filter = opponentsOnly
                    ? baseFilter.and(e -> e.isP1() != ctx.isP1())
                    : baseFilter;
            ctx.logEntry("Effect: Choose 1 " + types + " — cancel unless opponent pays 《" + cost + "》");
            ctx.cancelFilteredAbilityOnStackUnlessOpponentPays(filter, prompt, cost);
        };
    }
    /** The CP a {@link ActionResolverPatterns#CANCEL_STACK_ENTRY_UNLESS_PAY} match asks for, in either wording. */
    static int cancelUnlessPayCost(Matcher m) {
        String cost = m.group("cost");
        return Integer.parseInt(cost != null ? cost : m.group("paycost"));
    }
    /**
     * Parses the standalone "If your opponent doesn't pay 《N》[ or 《C》…], cancel its/their effect(s)."
     * body of a "chosen by opponent's Summons or abilities" auto-ability. The target is implicit —
     * whatever Summon/ability just triggered this reaction — so it just cancels that in-progress
     * selection. When a Crystal alternative is present (Zeromus), the opponent may pay CP or Crystals.
     */
    static Consumer<GameContext> tryParseCancelChosenTargetUnlessPay(String text) {
        String trimmed = text.trim();
        Matcher m = CANCEL_CHOSEN_TARGET_UNLESS_PAY.matcher(trimmed);
        boolean forward = m.find();
        if (!forward) {
            m = CANCEL_CHOSEN_TARGET_UNLESS_PAY_REVERSED.matcher(trimmed);
            if (!m.find()) return null;
        }
        int cost = Integer.parseInt(m.group("cost"));
        // Only the forward pattern captures the optional Crystal alternative.
        String crystalGroup = forward ? m.group("crystal") : null;
        int crystalCost = crystalGroup == null ? 0 : (int) crystalGroup.chars().filter(c -> c == 'C' || c == 'c').count();
        if (crystalCost > 0) {
            return ctx -> {
                ctx.logEntry("Effect: cancel unless opponent pays 《" + cost + "》 or 《C》×" + crystalCost);
                ctx.cancelChosenSelectionUnlessOpponentPaysOrCrystal(cost, crystalCost);
            };
        }
        return ctx -> {
            ctx.logEntry("Effect: cancel unless opponent pays 《" + cost + "》");
            ctx.cancelChosenSelectionUnlessOpponentPays(cost);
        };
    }
    /**
     * Parses a standalone "If your opponent doesn't pay 《N》, [target action]." (e.g. Remedi's
     * "break it") into an effect that applies the action to the preloaded target(s) — the entering
     * card — unless the opponent pays {@code cost} in full. The inner action is resolved via
     * {@link #parseTargetAction}, so any standard action ("break it", "dull it", "Freeze it", …) works.
     */
    /**
     * Parses "If your opponent doesn't pay 《N》, [Self] cannot be broken this turn." — 4-024R
     * Llednar, whose two triggers ("blocks or is blocked", "is chosen by a Summon or an ability of
     * your opponent") share this one payoff.
     *
     * <p>Read ahead of {@link #tryParseIfOppNotPayAction}, which matches the same opening with
     * {@code find()}. It declines this text today, because "Llednar cannot be broken this turn" is
     * not a target action — but it declines by accident rather than by rule, and an unread payoff
     * is exactly the shape that family's targets would otherwise be handed.
     *
     * <p>Declines when the sentence names a card other than the printing, so an unread name leaves
     * the ability visibly unparsed rather than shielding whatever Forward the source happens to be.
     */
    static Consumer<GameContext> tryParseIfOppNotPaySourceCannotBeBroken(String text, CardData source) {
        Matcher m = IF_OPP_NOT_PAY_SOURCE_CANNOT_BE_BROKEN.matcher(text.trim());
        if (!m.matches()) return null;
        if (source == null || source.name() == null
                || !m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        int cost = Integer.parseInt(m.group("cost"));
        return ctx -> {
            ctx.logEntry("Effect: unless opponent pays 《" + cost + "》: " + source.name()
                    + " cannot be broken this turn");
            ctx.opponentMayPayToPreventAction(cost, () -> ctx.shieldSourceForward(source));
        };
    }

    static Consumer<GameContext> tryParseIfOppNotPayAction(String text) {
        Matcher m = IF_OPP_NOT_PAY_ACTION.matcher(text.trim());
        if (!m.find()) return null;
        int cost = Integer.parseInt(m.group("cost"));
        String effText = m.group("effect").trim();
        BiConsumer<GameContext, List<ForwardTarget>> action = parseTargetAction(effText, 0);
        if (action == null) return null;
        return ctx -> {
            List<ForwardTarget> ts = ctx.consumePreloadedTargets();
            if (ts == null || ts.isEmpty()) { ctx.logEntry("If-opp-not-pay: no preloaded target — skipped"); return; }
            ctx.logEntry("Effect: unless opponent pays 《" + cost + "》: " + effText);
            ctx.opponentMayPayToPreventAction(cost, () -> action.accept(ctx, ts));
        };
    }
    static Consumer<GameContext> tryParseGainCrystal(String text) {
        // A sentence that opens on a condition is a gate this parser cannot read, and find() would
        // gain the crystal with the condition dropped: 20-129H Spiritus's "if you have paid 2 or
        // more 《C》 this turn, gain 《C》." (tryParseIfPaidCrystalsGate's) and 24-077H The Emperor's
        // "If your opponent has a 《C》, also gain 《C》." (tryParseGainCrystalIfOpponentHas's).
        if (text.trim().matches("(?is)^if\\b.*")) return null;
        Matcher m = GAIN_CRYSTAL.matcher(text);
        if (!m.find()) return null;
        String crystalRun = m.group("crystals");
        int count = (crystalRun.length()) / "《C》".length();
        return ctx -> {
            ctx.logEntry("Effect: Gain " + count + " Crystal(s)");
            ctx.gainCrystal(count);
        };
    }
    /**
     * The leading effect of "&lt;effect&gt;. Gain 《C》[《C》…].", or {@code null} if the text is not
     * that shape. Shared so parse() and both reporting chains split it identically.
     *
     * <p>Restrictions are stripped first, for the reason {@link #trailingGainCrystalHead}'s
     * counterpart {@code trailingDrawHead} strips them: a use-restriction sentence sitting after
     * the gain would defeat the end-anchor, and restrictions are carried as flags on the ability
     * rather than executed here.
     */
    static String trailingGainCrystalHead(String text) {
        String matchOn = stripRestrictionSentences(text);
        if (matchOn.isEmpty()) matchOn = text;

        Matcher m = TRAILING_GAIN_CRYSTAL_SUFFIX.matcher(matchOn.trim());
        if (!m.find()) return null;

        String head = m.group("head").trim();
        return head.isEmpty() ? null : head;
    }

    /**
     * Composes "&lt;effect&gt;. Gain 《C》[《C》…]." from the leading effect plus the crystal gain.
     *
     * <p>Recurses through {@code parse()} for the head, so the leading effect resolves exactly as
     * it does on its own and this only ever adds the crystals. Returns {@code null} when the head
     * does not parse, leaving such texts to the existing chain rather than half-resolving them.
     */
    static Consumer<GameContext> tryParseTrailingGainCrystal(String text, CardData source, int xValue) {
        String head = trailingGainCrystalHead(text);
        if (head == null) return null;

        String matchOn = stripRestrictionSentences(text);
        if (matchOn.isEmpty()) matchOn = text;
        Matcher m = TRAILING_GAIN_CRYSTAL_SUFFIX.matcher(matchOn.trim());
        if (!m.find()) return null;

        Consumer<GameContext> headEffect = parse(head, source, xValue);
        if (headEffect == null) return null;

        int count = m.group("crystals").length() / "《C》".length();
        return ctx -> {
            headEffect.accept(ctx);
            ctx.logEntry("Effect: Gain " + count + " Crystal(s)");
            ctx.gainCrystal(count);
        };
    }

    static Consumer<GameContext> tryParseGainCrystalIfOpponentHas(String text) {
        if (!GAIN_CRYSTAL_IF_OPPONENT_HAS.matcher(text.trim()).matches()) return null;
        return ctx -> {
            int opp = ctx.opponentCrystalCount();
            if (opp <= 0) return;
            ctx.logEntry("Effect: Opponent has " + opp + " 《C》 — gain 1 Crystal");
            ctx.gainCrystal(1);
        };
    }
    /**
     * Parses 19-127L Relm's "During this turn, if your next Summon of cost N or less cast from
     * your hand is put into the Break Zone, remove it from the game instead. Then, cast it again
     * without paying the cost."
     */
    static Consumer<GameContext> tryParseArmNextSummonRecast(String text) {
        Matcher m = ARM_NEXT_SUMMON_RECAST.matcher(text);
        if (!m.matches()) return null;
        final int maxCost = Integer.parseInt(m.group("cost"));
        return ctx -> {
            ctx.logEntry("Effect: Arm next Summon (cost ≤ " + maxCost
                    + ") cast from hand — RFG instead of Break Zone, then free recast");
            ctx.armNextOwnSummonRecast(maxCost);
        };
    }
    static Consumer<GameContext> tryParseChooseSummonInBzMaxCostFreeCastRfg(String text) {
        Matcher m = CHOOSE_SUMMON_IN_BZ_MAX_COST_FREE_CAST_RFG.matcher(text);
        if (!m.find()) return null;
        final int maxCost = Integer.parseInt(m.group("cost"));
        final java.util.Set<String> excluded = m.group("exclude") != null
                ? parseExcludeElements(m.group("exclude")) : java.util.Set.of();
        // 22-048H Nanaa Mihgo borrows out of the opponent's Break Zone; the rest read their own.
        final boolean opponentZone = m.group("zone") != null
                && m.group("zone").toLowerCase(Locale.ROOT).contains("opponent");
        // 11-093H Man in Black names an Element up front; every other printing takes any Summon.
        final String elementFilter = m.group("element");
        String excludeLabel = excluded.isEmpty() ? "" : " other than " + excluded;
        String elementLabel = elementFilter != null ? " " + elementFilter : "";
        return ctx -> {
            ctx.logEntry("Effect: Choose" + elementLabel + " Summon (cost ≤ " + maxCost
                    + excludeLabel + ") from "
                    + (opponentZone ? "opponent's BZ" : "BZ") + " — cast free, RFG after use");
            ctx.chooseSummonInBzByMaxCostFreeCastRfgAfterUse(maxCost, excluded, opponentZone,
                    elementFilter);
        };
    }
    /**
     * Parses 13-110H Unei's "Choose N Summons, each with a different cost, in your Break Zone. Your
     * opponent selects 1 Summon among them. You may cast the other Summon without paying the cost.
     * If you cast it, remove that Summon from the game after use instead of putting it in the Break
     * Zone."
     *
     * <p>{@code matches()}, not {@code find()}: the sibling above is a fragment matcher because its
     * printings differ only in optional clauses, but every clause here reads as something else on
     * its own, so a partial match would resolve the ability user's half of a two-player decision
     * and drop the opponent's.
     */
    static Consumer<GameContext> tryParseChooseSummonsDiffCostOppSelectsOther(String text) {
        Matcher m = CHOOSE_SUMMONS_DIFF_COST_OPP_SELECTS_OTHER_FREE_CAST.matcher(text.trim());
        if (!m.matches()) return null;
        final int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Choose " + count + " Summons of different costs in your BZ —"
                    + " opponent selects 1, cast the other free (RFG after use)");
            ctx.chooseSummonsDiffCostOpponentSelectsOtherFreeCastRfg(count);
        };
    }
    static Consumer<GameContext> tryParseCostReductionThisTurn(String text) {
        Matcher m = COST_REDUCTION_THIS_TURN.matcher(text);
        if (!m.find()) return null;

        String elementRaw  = m.group("element");
        String categoryRaw = m.group("category");
        // Combined "Job X or Card Name Y" case
        String jobOrRaw    = m.group("joborg");
        String cnameOrRaw  = m.group("cnameborg");
        boolean jobOrName  = jobOrRaw != null;
        // "your next Job SOLDIER" prints no type word. Job is a Character attribute, so absent
        // means Characters — and Summons in particular are excluded rather than swept in by the
        // "card" default, which is what an unqualified reading would have done.
        String jobOnlyRaw  = m.group("jobonly");
        String jobRaw      = jobOrName ? jobOrRaw
                           : jobOnlyRaw != null ? jobOnlyRaw : m.group("job");
        String cardnameRaw = jobOrName ? cnameOrRaw  : m.group("cardname");
        String typeRaw     = m.group("type");
        int    amount      = Integer.parseInt(m.group("amount"));
        boolean floorAtOne = m.group("floorone") != null;

        boolean inclForwards, inclBackups, inclMonsters, inclSummons;
        if (cardnameRaw != null) {
            inclForwards = inclBackups = inclMonsters = inclSummons = true;
        } else if (jobOnlyRaw != null) {
            inclForwards = inclBackups = inclMonsters = true;
            inclSummons  = false;
        } else {
            String t = typeRaw != null ? typeRaw.toLowerCase(java.util.Locale.ROOT) : "card";
            inclForwards = t.matches("forwards?|characters?|card");
            inclBackups  = t.matches("backups?|characters?|card");
            inclMonsters = t.matches("monsters?|characters?|card");
            inclSummons  = t.matches("summons?|card");
        }

        final String element  = elementRaw  != null ? elementRaw.trim()  : null;
        final String category = categoryRaw != null ? categoryRaw.trim() : null;
        final String job      = jobRaw      != null ? jobRaw.trim()      : null;
        final String cardname = cardnameRaw != null ? cardnameRaw.trim() : null;
        final String typeDesc = jobOrName   ? "or Card Name " + cardname
                              : cardname    != null ? "Card Name " + cardname
                              : typeRaw     != null ? typeRaw
                              : jobOnlyRaw  != null ? "Character" : "card";

        CostReductionModifier modifier = new CostReductionModifier(
                amount, floorAtOne, true,
                inclForwards, inclBackups, inclMonsters, inclSummons,
                element, job, cardname, category, jobOrName);

        String logDesc = "During this turn, next "
                + (element  != null ? element + " " : "")
                + (category != null ? "Category " + category + " " : "")
                + (job      != null ? "Job " + job + " " : "")
                + typeDesc + " costs " + amount + " less" + (floorAtOne ? " (min 1)" : "");

        return ctx -> {
            ctx.logEntry("Effect: " + logDesc);
            ctx.applyNextCastCostReduction(modifier);
        };
    }
    /**
     * Parses "During this turn, the cost required to cast your next [filter] can be paid with CP of
     * any Element." — 30-037H Aerith. The filter is read into the same {@link CostReductionModifier}
     * the next-cast reductions use, with nothing taken off, so the next cast it matches is the one
     * that spends it.
     */
    static Consumer<GameContext> tryParseNextCastAnyElementThisTurn(String text) {
        Matcher m = NEXT_CAST_ANY_ELEMENT_THIS_TURN.matcher(text.trim());
        if (!m.matches()) return null;
        String cardname = m.group("cardname") != null ? m.group("cardname").trim() : null;
        String typeRaw  = m.group("type");
        boolean inclForwards, inclBackups, inclMonsters, inclSummons;
        if (cardname != null) {
            inclForwards = inclBackups = inclMonsters = inclSummons = true;
        } else {
            String t = typeRaw.toLowerCase(java.util.Locale.ROOT);
            inclForwards = t.matches("forwards?|characters?|card");
            inclBackups  = t.matches("backups?|characters?|card");
            inclMonsters = t.matches("monsters?|characters?|card");
            inclSummons  = t.matches("summons?|card");
        }
        String element  = m.group("element")  != null ? m.group("element").trim()  : null;
        String category = m.group("category") != null ? m.group("category").trim() : null;
        String job      = m.group("job")      != null ? m.group("job").trim()      : null;
        CostReductionModifier filter = new CostReductionModifier(0, false, true,
                inclForwards, inclBackups, inclMonsters, inclSummons, element, job, cardname, category, false);
        String desc = "During this turn, your next "
                + (element  != null ? element + " " : "")
                + (category != null ? "Category " + category + " " : "")
                + (job      != null ? "Job " + job + " " : "")
                + (cardname != null ? "Card Name " + cardname : typeRaw)
                + " can be paid with CP of any Element";
        return ctx -> {
            ctx.logEntry("Effect: " + desc);
            ctx.allowNextCastAnyElement(filter);
        };
    }
    static Consumer<GameContext> tryParsePlayCostReductionThisTurn(String text) {
        Matcher m = PLAY_COST_REDUCTION_THIS_TURN.matcher(text);
        if (!m.find()) return null;

        String elementRaw  = m.group("element");
        String categoryRaw = m.group("category");
        String jobRaw      = m.group("job");
        String cardnameRaw = m.group("cardname");
        String typeRaw     = m.group("type");
        int    amount      = Integer.parseInt(m.group("amount"));
        boolean floorAtOne = m.group("floorone") != null;

        boolean inclForwards, inclBackups, inclMonsters;
        if (cardnameRaw != null) {
            inclForwards = inclBackups = inclMonsters = true;
        } else {
            String t = typeRaw != null ? typeRaw.toLowerCase(java.util.Locale.ROOT) : "characters";
            inclForwards = t.matches("forwards?|characters?");
            inclBackups  = t.matches("backups?|characters?");
            inclMonsters = t.matches("monsters?|characters?");
        }

        final String element  = elementRaw  != null ? elementRaw.trim()  : null;
        final String category = categoryRaw != null ? categoryRaw.trim() : null;
        final String job      = jobRaw      != null ? jobRaw.trim()      : null;
        final String cardname = cardnameRaw != null ? cardnameRaw.trim() : null;
        final String typeDesc = cardname != null ? "Card Name " + cardname
                              : typeRaw  != null ? typeRaw : "Characters";

        CostReductionModifier modifier = new CostReductionModifier(
                amount, floorAtOne, false,
                inclForwards, inclBackups, inclMonsters, false,
                element, job, cardname, category, false);

        String logDesc = "This turn, your "
                + (element  != null ? element + " " : "")
                + (category != null ? "Category " + category + " " : "")
                + (job      != null ? "Job " + job + " " : "")
                + typeDesc + " cost " + amount + " less to play onto the field"
                + (floorAtOne ? " (min 1)" : "");

        return ctx -> {
            ctx.logEntry("Effect: " + logDesc);
            ctx.applyNextCastCostReduction(modifier);
        };
    }

    // =========================================================================================
    // Counted costs: "any number of …", with a payoff scaled by or gated on the count
    // =========================================================================================

    /**
     * {@code sub} with each "N [damage|power] for each …" phrase {@code per} matches rewritten to
     * the total for {@code count} — "3000 damage for each Backup you dulled" at 2 becomes "6000
     * damage", and the sentence then reads as any fixed-amount effect does.
     */
    private static String scaleByCount(String sub, Pattern per, int count) {
        Matcher m = per.matcher(sub);
        StringBuilder out = new StringBuilder();
        while (m.find())
            m.appendReplacement(out, (Integer.parseInt(m.group("amt")) * count) + " " + m.group("unit"));
        m.appendTail(out);
        return out.toString();
    }

    /**
     * "…Deal it N damage and [Self] gains +N power until the end of the turn." as two sentences.
     * Read as one, the Choose chain resolves the damage and silently drops the self-boost joined to
     * it by "and" (14-003R Illua), so the source's clause is given a sentence of its own.
     */
    private static String splitSelfGainClause(String sub, CardData source) {
        if (source == null) return sub;
        // The damage may still carry its "for each …" scaling phrase, which is read after this.
        return sub.replaceFirst("(?i)(Deal\\s+it\\s+\\d+\\s+damage(?:\\s+for\\s+each\\s+[^.]+?)?)\\s+and\\s+("
                + Pattern.quote(source.name()) + "\\s+gains\\s)", "$1. $2");
    }

    /**
     * A payoff scaled by a count is readable only if its scaled form is: checked at parse time with
     * a count of 1, so a sentence the resolver cannot read is declined here rather than after its
     * cost has been paid.
     */
    private static boolean scaledPayoffReads(String sub, Pattern per, CardData source) {
        return per.matcher(sub).find() && parse(scaleByCount(sub, per, 1), source) != null;
    }

    /**
     * 12-010C Warrior and 14-003R Illua — see {@link ActionResolverPatterns#DULL_ANY_NUMBER_BACKUPS_WHEN_DO_SO}.
     * The dull is the cost: dulling none is not doing so, and the payoff does not run.
     */
    static Consumer<GameContext> tryParseDullAnyNumberBackupsPerDulled(String text, CardData source) {
        Matcher m = DULL_ANY_NUMBER_BACKUPS_WHEN_DO_SO.matcher(text.trim());
        if (!m.matches()) return null;
        String elem = m.group("elem");
        String sub  = splitSelfGainClause(m.group("sub").trim(), source);
        if (!scaledPayoffReads(sub, PER_BACKUP_DULLED, source)) return null;
        String label = "active " + (elem != null ? elem + " " : "") + "Backups";
        // Damage and nothing else is worth only what it breaks; Illua's own power scales with every one.
        Matcher perM = PER_BACKUP_DULLED_DAMAGE_ALONE.matcher(sub);
        final int damageEach = perM.matches() ? Integer.parseInt(perM.group("amt")) : 0;
        return ctx -> {
            ctx.logEntry("Effect: Dull any number of " + label + " you control");
            if (damageEach > 0) ctx.setAiMostPicks(ctx.aiLeastBackupsToBreak(damageEach, elem));
            // Five is the Backup zone's size, so it is "any number" with room for every one.
            List<ForwardTarget> dulled = ctx.selectCharacters(5, true, false, true, "active", elem,
                    -1, null, -1, null, false, true, false, null, null, null, null, false, null, false);
            if (dulled.isEmpty()) {
                ctx.logEntry("No Backup dulled — no effect");
                ctx.markEffectFizzled();
                return;
            }
            dulled.forEach(ctx::dullTarget);
            // The count is written into the payoff, which goes on the Stack with it settled.
            String scaled = scaleByCount(sub, PER_BACKUP_DULLED, dulled.size());
            Consumer<GameContext> payoff = parse(scaled, source);
            if (payoff != null) ctx.triggerWhenYouDoSo(source, scaled, 0, payoff);
        };
    }

    /**
     * 26-064R Ignis — see {@link ActionResolverPatterns#DULL_N_FORWARDS_DAMAGE_TOTAL_POWER}. The
     * Warrior shape with a sum for a count: each dulled Forward's power is read as it is dulled, and
     * the payoff is the chosen Forward dealt that total. The dull is the cost, so fewer than N
     * active Forwards is not doing so and nothing is chosen.
     */
    static Consumer<GameContext> tryParseDullForwardsDamageTotalPower(String text, CardData source) {
        Matcher m = DULL_N_FORWARDS_DAMAGE_TOTAL_POWER.matcher(text.trim());
        if (!m.matches()) return null;
        int n = Integer.parseInt(m.group("n"));
        String header = m.group("choose").trim();
        if (parse(header + " Deal it 1000 damage.", source) == null) return null;
        return ctx -> {
            ctx.logEntry("Effect: Dull " + n + " active Forwards you control");
            List<ForwardTarget> dulled = ctx.selectCharacters(n, false, false, true, "active", null,
                    -1, null, -1, null, true, false, false, null, null, null, null, false, null, false);
            if (dulled.size() < n) {
                ctx.logEntry("Fewer than " + n + " active Forwards dulled — no effect");
                ctx.markEffectFizzled();
                return;
            }
            int total = 0;
            for (ForwardTarget t : dulled) total += ctx.effectiveTargetPower(t);
            dulled.forEach(ctx::dullTarget);
            ctx.logEntry("Effect: total power dulled — " + total);
            String totalled = header + " Deal it " + total + " damage.";
            Consumer<GameContext> payoff = parse(totalled, source);
            if (payoff != null) ctx.triggerWhenYouDoSo(source, totalled, 0, payoff);
        };
    }

    /**
     * The filter a reveal-any-number names ("Lightning cards", "Job Dragoon or Card Name Dragoon"),
     * or {@code null} when it is a kind this cannot read.
     */
    private static Predicate<CardData> revealKindFilter(String spec) {
        Matcher k = REVEAL_KIND.matcher(spec.trim());
        if (!k.matches()) return null;
        if (k.group("elem") != null) {
            String elem = k.group("elem");
            return c -> CardFilters.meetsElementFilter(c, elem);
        }
        String job = k.group("job").trim(), name = k.group("name").trim();
        return c -> CardFilters.meetsJobFilter(c, job) || CardFilters.meetsCardNameFilter(c, name);
    }

    /** 19-080R Vivi — see {@link ActionResolverPatterns#REVEAL_ANY_FROM_HAND_WHEN_DO_SO}. */
    static Consumer<GameContext> tryParseRevealAnyFromHandPerRevealed(String text, CardData source) {
        Matcher m = REVEAL_ANY_FROM_HAND_WHEN_DO_SO.matcher(text.trim());
        if (!m.matches()) return null;
        String spec = m.group("spec").trim();
        Predicate<CardData> kind = revealKindFilter(spec);
        String sub = m.group("sub").trim();
        if (kind == null || !scaledPayoffReads(sub, PER_CARD_REVEALED, source)) return null;
        return ctx -> {
            int n = ctx.revealAnyNumberFromHandMatching(kind, spec);
            if (n == 0) { ctx.markEffectFizzled(); return; }
            String scaled = scaleByCount(sub, PER_CARD_REVEALED, n);
            Consumer<GameContext> payoff = parse(scaled, source);
            if (payoff != null) ctx.triggerWhenYouDoSo(source, scaled, 0, payoff);
        };
    }

    /** 12-089C Dragoon — see {@link ActionResolverPatterns#REVEAL_ANY_FROM_HAND_THRESHOLDS}. */
    static Consumer<GameContext> tryParseRevealAnyFromHandThresholds(String text, CardData source) {
        Matcher m = REVEAL_ANY_FROM_HAND_THRESHOLDS.matcher(text.trim());
        if (!m.matches()) return null;
        String spec = m.group("spec").trim();
        Predicate<CardData> kind = revealKindFilter(spec);
        int n1 = Integer.parseInt(m.group("n1")), n2 = Integer.parseInt(m.group("n2"));
        String sub1 = m.group("sub1").trim(), sub2 = m.group("sub2").trim();
        Consumer<GameContext> first  = parse(sub1, source);
        Consumer<GameContext> second = parse(sub2, source);
        // Both tiers or neither: running one while dropping the other misreads the card.
        if (kind == null || first == null || second == null) return null;
        return ctx -> {
            int n = ctx.revealAnyNumberFromHandMatching(kind, spec);
            // "When you reveal N or more" is a delayed auto ability: each goes on the Stack by itself.
            if (n >= n1) ctx.triggerWhenYouDoSo(source, sub1, 0, first);
            if (n >= n2) ctx.triggerWhenYouDoSo(source, sub2, 0, second);
        };
    }
}
