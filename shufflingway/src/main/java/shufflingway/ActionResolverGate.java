package shufflingway;

import static shufflingway.ActionResolverPatterns.*;

import static shufflingway.ActionResolver.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;

/**
 * Gate parsers split out of {@link ActionResolver}.
 *
 * <p>Bodies only: {@code ActionResolver} keeps every dispatch chain and calls these
 * through a wildcard static import, so call order -- which is load-bearing, because
 * matchers use {@code find()} -- is unchanged.
 */
final class ActionResolverGate {

	private ActionResolverGate() {}

    /**
     * Parses "If &lt;Self&gt; is [dull|active|attacking], &lt;effect&gt;" — an ability that only
     * resolves while the card printing it stands in that state. 15-046C Dancer, whose end-of-turn
     * sweep is free on a turn it attacked and nothing on a turn it did not.
     *
     * <p>Gated on the source's <em>name</em>, and the name has to be the source's own: the same
     * words appear as a followup about a card the sentence just chose ("choose 1 Forward. If it is
     * dull, deal it 8000 damage" — 10-033L Sephiroth), and testing the ability's own carrier there
     * would answer about the wrong card. Anything that is not the source falls through with
     * {@code null}, exactly as an unreadable condition does.
     *
     * <p>The state is this very card's ({@link GameContext#isInState}), not that of another Dancer
     * beside it, and a Dancer that has left the field before the trigger resolves is in none.
     */
    static Consumer<GameContext> tryParseIfSelfIsStateGate(String text, CardData source, int xValue) {
        if (source == null) return null;
        Matcher m = IF_SELF_IS_STATE_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        String name = m.group("name").trim();
        if (!CardFilters.meetsCardNameFilter(source, name)) return null;
        String innerText = m.group("effect").trim();
        Consumer<GameContext> inner = parse(innerText, source, xValue);
        if (inner == null) return null;
        final String stateLabel = m.group("state").toLowerCase(Locale.ROOT);
        return ctx -> {
            if (!ctx.isInState(source, stateLabel)) {
                ctx.logEntry("Effect: " + name + " is not " + stateLabel + " — skipped");
                return;
            }
            ctx.logEntry("Effect: " + name + " is " + stateLabel + " — " + innerText);
            inner.accept(ctx);
        };
    }

    /**
     * "if [Self] has N power or more, [effect]" — 13-119L Sophie's end-of-turn payoff. The power is
     * the source's own, read off its slot by identity; a Sophie that has left the field has none,
     * and an opposing Sophie in a mirror match is not this one.
     */
    static Consumer<GameContext> tryParseIfSelfPowerAtLeastGate(String text, CardData source, int xValue) {
        return source == null ? null : leadingConditionGate(text, source, xValue, cond -> ownPowerAtLeast(cond, source));
    }

    /** {@code cond} as a question about {@code source}'s own power, or {@code null} when it asks another. */
    private static Predicate<GameContext> ownPowerAtLeast(DamageInsteadCondition cond, CardData source) {
        return cond instanceof DamageInsteadCondition.NamedPowerAtLeast np && np.name().equalsIgnoreCase(source.name())
                ? ctx -> {
                    ForwardTarget slot = ctx.fieldSlotOf(source);
                    return slot != null && ctx.effectiveTargetPower(slot) >= np.min();
                }
                : null;
    }

    /** "if you have at least N points of damage more than your opponent, [effect]" — 7-010L Jecht. */
    static Consumer<GameContext> tryParseIfDamageLeadGate(String text, CardData source, int xValue) {
        return leadingConditionGate(text, source, xValue, cond ->
                cond instanceof DamageInsteadCondition.DamageLeadAtLeast lead
                        ? ctx -> insteadConditionMet(ctx, lead) : null);
    }

    /** "if you have paid N or more 《C》 this turn, [effect]" — 20-129H Spiritus's end-of-turn gain. */
    static Consumer<GameContext> tryParseIfPaidCrystalsGate(String text, CardData source, int xValue) {
        return leadingConditionGate(text, source, xValue, cond ->
                cond instanceof DamageInsteadCondition.YouPaidCrystalsAtLeast paid
                        ? ctx -> insteadConditionMet(ctx, paid) : null);
    }

    /**
     * The body both leading-condition gates share: {@link ActionResolverPatterns#LEADING_CONDITION_GATE},
     * its condition read by {@code parseDamageInsteadCondition} — the reading the "instead" upgrades
     * use, so the wording means one thing everywhere — and its effect parsed whole. {@code test}
     * turns a condition this gate owns into the check made at resolution, or {@code null} for one
     * it does not, which declines the text.
     */
    private static Consumer<GameContext> leadingConditionGate(String text, CardData source, int xValue,
            Function<DamageInsteadCondition, Predicate<GameContext>> test) {
        Matcher m = LEADING_CONDITION_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        String condText = m.group("cond").trim();
        DamageInsteadCondition cond = bindConditionToSource(parseDamageInsteadCondition(condText), source);
        Predicate<GameContext> met = cond == null ? null : test.apply(cond);
        if (met == null) return null;
        String effectText = m.group("effect").trim();
        Consumer<GameContext> effect = parse(effectText, source, xValue);
        if (effect == null) return null;
        return ctx -> {
            if (!met.test(ctx)) {
                ctx.logEntry("Effect: " + condText + " — not met, skipped");
                return;
            }
            ctx.logEntry("Effect: " + condText + " — " + effectText);
            effect.accept(ctx);
        };
    }

    /**
     * Parses "If you [do not] control X, Y" — resolves Y only when the control condition is
     * (un)met at resolution time. Returns {@code null} when the condition or inner effect cannot
     * be parsed so the text falls through to the regular matchers (preserving prior behaviour).
     */
    static Consumer<GameContext> tryParseIfControlCondOtherThan(String text, CardData source, int xValue) {
        Matcher m = IF_CONTROL_COND_OTHER_THAN.matcher(text.trim());
        if (!m.matches()) return null;
        ControlCondition cc = CardData.parseControlCondition(m.group("cond").trim());
        if (cc == null) return null;
        boolean negated    = m.group("neg") != null;
        String excludeName = m.group("exclude").trim();
        Consumer<GameContext> inner = parse(m.group("effect").trim(), source, xValue);
        if (inner == null) return null;
        return ctx -> {
            boolean met = ctx.controlConditionMetExcluding(cc, excludeName);
            if (met != negated) {
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: control condition (excl. " + excludeName + ") not met — skipped");
            }
        };
    }
    /**
     * Parses "If N or more Warp Counters are placed on [CardName], [effect]" — resolves the inner
     * effect only when the named card is still waiting in the ability user's Warp zone with at
     * least N counters on it. 21-007L Shadow, whose end-of-turn ability is a no-op on the turn its
     * last counter comes off.
     *
     * <p>Returns {@code null} when the inner effect does not parse, so the text falls through to
     * the regular matchers exactly as the other gates here do.
     */
    static Consumer<GameContext> tryParseWarpCounterCountGate(String text, CardData source, int xValue) {
        Matcher m = WARP_COUNTER_COUNT_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        String cardName = m.group("card").trim();
        int    required = Integer.parseInt(m.group("count"));
        Consumer<GameContext> inner = parse(m.group("effect").trim(), source, xValue);
        if (inner == null) return null;
        return ctx -> {
            int have = ctx.warpCountersOnNamed(cardName);
            if (have >= required) {
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: " + cardName + " has " + have + " Warp Counter(s), needs "
                        + required + " — skipped");
            }
        };
    }
    /**
     * Parses "if you control N or more &lt;noun&gt;, &lt;base&gt;. If you control M or more,
     * &lt;upgrade&gt; instead." — 16-122R Marche, where the second threshold counts the same noun
     * the first one named and does not repeat it.
     *
     * <p>Exactly one branch runs, and the high threshold is tested first: at five or more FFTA
     * Characters Marche draws two, at three or four he draws one, and below three he draws nothing.
     * Neither clause is a gate on the other — they are two readings of one board.
     *
     * <p>Must precede both {@link #tryParseControlConditionGate} and
     * {@link #tryParseControlGatedInsteadUpgrade}. The first claims the opening gate and hands the
     * rest to a parser that reads the base sentence and drops the replacement; the second refuses
     * the elided count by design, having no way to recover the noun from where it sits.
     */
    static Consumer<GameContext> tryParseControlGatedElidedInstead(String text, CardData source, int xValue) {
        Matcher m = CONTROL_GATED_ELIDED_INSTEAD.matcher(text.trim());
        if (!m.matches()) return null;
        String noun = m.group("noun").trim();
        ControlCondition low  = CardData.parseControlCondition(m.group("basecount") + " or more " + noun);
        ControlCondition high = CardData.parseControlCondition(m.group("upcount")   + " or more " + noun);
        if (low == null || high == null) return null;
        Consumer<GameContext> baseFn = parse(m.group("base").trim(),    source, xValue);
        Consumer<GameContext> upFn   = parse(m.group("upgrade").trim(), source, xValue);
        if (baseFn == null || upFn == null) return null;
        return ctx -> {
            if (ctx.controlConditionMet(high)) {
                ctx.logEntry("Effect: you control " + high + " — replacement effect applies instead");
                upFn.accept(ctx);
            } else if (ctx.controlConditionMet(low)) {
                baseFn.accept(ctx);
            } else {
                ctx.logEntry("Effect: control condition not met — skipped");
            }
        };
    }

    /**
     * Splits "if you control &lt;condition&gt;, &lt;effect&gt;" into its two halves, or {@code null}
     * when the text is not one.
     *
     * <p>Shared by the parser and the description so the two cannot disagree about where the
     * condition ends. The split is not simply the pattern's own groups: a condition that is a
     * comma-separated Card Name list contains the very character the pattern splits on, so any
     * such items left stranded at the head of the effect are walked back onto the condition. See
     * {@link ActionResolverPatterns#CONTROL_GATE_NAMED_LIST_ITEM} for why this is done by absorbing
     * named items rather than by making the group greedy.
     *
     * @return {@code {condition, effect}}, or {@code null}
     */
    static String[] splitControlGate(String text) {
        Matcher m = CONTROL_CONDITION_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        StringBuilder cond = new StringBuilder(m.group("cond").trim());
        String effect = m.group("effect").trim();
        for (Matcher item = CONTROL_GATE_NAMED_LIST_ITEM.matcher(effect);
                item.lookingAt();
                item = CONTROL_GATE_NAMED_LIST_ITEM.matcher(effect)) {
            cond.append(", ").append(item.group("item").trim());
            effect = effect.substring(item.end()).trim();
        }
        // A second condition joined by "and if" gates the effect too, inside the first: Leon's
        // "and if you don't pay 《2》" is asked only when the control condition holds.
        Matcher andIf = CONTROL_GATE_AND_IF.matcher(cond);
        if (andIf.find()) {
            effect = "if " + cond.substring(andIf.end()).trim() + ", " + effect;
            cond.setLength(andIf.start());
        }
        return new String[] { cond.toString(), effect };
    }

    /**
     * Parses "If you have N or more &lt;filter&gt; in your Break Zone, &lt;effect&gt;" — see
     * {@link ActionResolverPatterns#BREAK_ZONE_COUNT_GATE} for why this exists and where it sits.
     *
     * <p>The filter vocabulary is deliberately closed: a Card Name, a Job, or a card type with an
     * optional Element. Anything else declines the whole ability, because a filter read wrongly is
     * a count answered wrongly, and this gate's whole job is to stop a payoff running unconditioned.
     */
    /**
     * A count over the ability user's own Break Zone for one printed filter phrase — "Card Name
     * The Emperor", "Job Weapon", "Summons", "Fire Forwards", "Category FFBE cards", "cards" — or
     * {@code null} when the phrase is not one of those.
     *
     * <p>Shared by {@link #tryParseBreakZoneCountGate} and by the Choose chain's Break-Zone-gated
     * "instead" arm, so the two cannot drift on what a filter counts. A null answer is the signal
     * to decline: see {@link #breakZoneCountGateUnreadable}.
     */
    static ToIntFunction<GameContext> breakZoneCounterFor(String filter) {
        Matcher nameM = BZ_GATE_FILTER_CARD_NAME.matcher(filter);
        if (nameM.matches()) {
            final String name = nameM.group("name").trim();
            return ctx -> ctx.countSelfBreakZoneCards(name, null);
        }
        Matcher jobM = BZ_GATE_FILTER_JOB.matcher(filter);
        if (jobM.matches()) {
            final String job = jobM.group("job").trim();
            return ctx -> ctx.countSelfBreakZoneCards(null, job);
        }
        Matcher typeM = BZ_GATE_FILTER_TYPE.matcher(filter);
        if (typeM.matches()) {
            final String elem = typeM.group("elem");
            String t = typeM.group("type").toLowerCase(Locale.ROOT);
            final boolean fwds = t.startsWith("forward") || t.startsWith("character") || t.startsWith("card");
            final boolean bkps = t.startsWith("backup")  || t.startsWith("character") || t.startsWith("card");
            final boolean mons = t.startsWith("monster") || t.startsWith("character") || t.startsWith("card");
            // A Summon is in no sense a Character, but it is a card — so it joins the unfiltered
            // count and stays out of the Character one.
            final boolean summons = t.startsWith("summon") || t.startsWith("card");
            return ctx -> ctx.countSelfBreakZoneMatching(fwds, bkps, mons, summons, elem, -1);
        }
        Matcher catM = BZ_GATE_FILTER_CATEGORY.matcher(filter);
        if (catM.matches()) {
            final String category = catM.group("category");
            String t = catM.group("type").toLowerCase(Locale.ROOT);
            final boolean fwds = t.startsWith("forward") || t.startsWith("character") || t.startsWith("card");
            final boolean bkps = t.startsWith("backup")  || t.startsWith("character") || t.startsWith("card");
            final boolean mons = t.startsWith("monster") || t.startsWith("character") || t.startsWith("card");
            final boolean summons = t.startsWith("summon") || t.startsWith("card");
            return ctx -> ctx.countSelfBreakZoneCardsOfCategory(category, fwds, bkps, mons, summons);
        }
        return null;
    }

    static Consumer<GameContext> tryParseBreakZoneCountGate(String text, CardData source, int xValue) {
        Matcher m = BREAK_ZONE_COUNT_GATE.matcher(text.trim());
        if (!m.matches()) return null;

        final int threshold = Integer.parseInt(m.group("count"));
        String filter = m.group("filter").trim();
        ToIntFunction<GameContext> counter = breakZoneCounterFor(filter);
        if (counter == null) return null;

        Consumer<GameContext> inner = parse(m.group("effect").trim(), source, xValue);
        if (inner == null) return null;

        final String label = threshold + "+ " + filter + " in your Break Zone";
        return ctx -> {
            int have = counter.applyAsInt(ctx);
            if (have >= threshold) {
                ctx.logEntry("Effect: " + label + " (" + have + ") — condition met");
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: " + label + " (" + have + ") — not met, skipped");
            }
        };
    }

    /**
     * True when {@code text} opens with a Break Zone count gate that
     * {@link #tryParseBreakZoneCountGate} could not read — an unknown filter, or a payoff no
     * parser claims.
     *
     * <p>Declining is not enough on its own, which is what the test for it turned up: let the text
     * fall through and the payoff's own parser finds its verb further down the chain and runs it
     * with no condition in front of it. So the dispatch treats this as a hard stop and leaves the
     * whole ability unparsed. Being unable to read a condition is not permission to ignore it, and
     * an ability reporting "?" is a known gap where a silently unconditional one is not.
     */
    static boolean breakZoneCountGateUnreadable(String text, CardData source, int xValue) {
        return BREAK_ZONE_COUNT_GATE.matcher(text.trim()).matches()
                && tryParseBreakZoneCountGate(text, source, xValue) == null;
    }

    /**
     * "If N or more [Category X] Forwards were attacking this turn, [also] &lt;effect&gt;." — one
     * gated sentence, 19-138S Lightning. Declines unless the payoff parses; the dispatch then
     * stops on {@link #forwardsAttackingGateUnreadable} rather than letting the payoff's own
     * parser run it ungated.
     */
    static Consumer<GameContext> tryParseForwardsAttackingThisTurnGate(String text, CardData source, int xValue) {
        Matcher m = IF_FORWARDS_ATTACKING_THIS_TURN_GATE.matcher(text.trim());
        if (!m.matches()) return null;

        final int threshold = Integer.parseInt(m.group("count"));
        final String category = m.group("cat");
        Consumer<GameContext> inner = parse(m.group("effect").trim() + ".", source, xValue);
        if (inner == null) return null;

        final String label = threshold + "+ " + (category != null ? "Category " + category + " " : "")
                + "Forwards attacking this turn";
        return ctx -> {
            int have = ctx.forwardsAttackingThisTurnCount(category);
            if (have >= threshold) {
                ctx.logEntry("Effect: " + label + " (" + have + ") — condition met");
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: " + label + " (" + have + ") — not met, skipped");
            }
        };
    }

    /** True when {@code text} is an attackers-this-turn gate whose payoff no parser reads. */
    static boolean forwardsAttackingGateUnreadable(String text, CardData source, int xValue) {
        return IF_FORWARDS_ATTACKING_THIS_TURN_GATE.matcher(text.trim()).matches()
                && tryParseForwardsAttackingThisTurnGate(text, source, xValue) == null;
    }

    /**
     * "If a &lt;subject&gt; you controlled attacked this turn, &lt;effect&gt;." — 30-040C Chocobo,
     * 16-042R Lasswell. Declines unless both the subject and the payoff read; the dispatch then
     * stops on {@link #youControlledAttackedGateUnreadable} rather than running the payoff ungated.
     */
    static Consumer<GameContext> tryParseYouControlledAttackedGate(String text, CardData source, int xValue) {
        Matcher m = IF_CHARACTER_YOU_CONTROLLED_ATTACKED_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        String subject = m.group("subject").trim();
        Predicate<CardData> test = attackerSubject(subject);
        if (test == null) return null;
        Consumer<GameContext> inner = parse(m.group("effect").trim() + ".", source, xValue);
        if (inner == null) return null;
        String label = "a " + subject + " you controlled attacked this turn";
        return ctx -> {
            if (ctx.characterYouControlledAttackedThisTurn(test)) {
                ctx.logEntry("Effect: " + label + " — condition met");
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: " + label + " — not met, skipped");
            }
        };
    }

    /**
     * "Choose 1 &lt;filter&gt; you control or 1 &lt;filter&gt; opponent controls. &lt;action&gt;." —
     * 30-026R Zenos. Each half is decoded as the standalone choose it would be, so its side and
     * filter come from the same reader every other choose uses; the choice is then made among both
     * pools at once ({@link GameContext#selectCharactersEitherSpec}, Gnash 7-057R's primitive).
     * Gnash's own text, two cost-bounded halves on one side, stays with
     * {@link ActionResolverBreak#tryParseChooseEitherCostSpecBreak}, which is tried first.
     *
     * <p>Declines unless both halves and the action read: a half this cannot decode would otherwise
     * leave the choice wider or narrower than printed.
     */
    static Consumer<GameContext> tryParseChooseOneFromEitherPool(String text, CardData source, int xValue) {
        Matcher m = CHOOSE_ONE_FROM_EITHER_POOL.matcher(text.trim());
        if (!m.matches()) return null;
        // Each half re-read as the standalone sentence it would be; the decoder wants the followup
        // after the choose, so the printed one goes with each.
        String actionText = m.group("action").trim();
        TargetSpec first  = targetSpec("Choose 1 " + m.group("first").trim() + ". " + actionText, source);
        TargetSpec second = targetSpec("Choose 1 " + m.group("second").trim() + ". " + actionText, source);
        if (first == null || second == null || first.zone() != null || second.zone() != null) return null;
        BiConsumer<GameContext, List<ForwardTarget>> action = parseTargetAction(actionText, xValue);
        if (action == null) return null;
        String title = "Choose 1 " + m.group("first").trim() + " or 1 " + m.group("second").trim();
        return ctx -> {
            ctx.logEntry("Effect: " + title + " — " + actionText);
            List<ForwardTarget> ts = ctx.selectCharactersEitherSpec(first, second, title);
            if (ts.isEmpty()) {
                ctx.markEffectFizzled();
                return;
            }
            ctx.recordChosenTargets(ts);
            action.accept(ctx, ts);
        };
    }

    /** True when {@code text} is that gate with a subject or payoff no parser reads. */
    static boolean youControlledAttackedGateUnreadable(String text, CardData source, int xValue) {
        return IF_CHARACTER_YOU_CONTROLLED_ATTACKED_GATE.matcher(text.trim()).matches()
                && tryParseYouControlledAttackedGate(text, source, xValue) == null;
    }

    /**
     * The attacker test for {@link #tryParseYouControlledAttackedGate}'s subject: "Job Knight",
     * "Job Chocobo or a Card Name Chocobo", "Forward". {@code null} when any alternative is a shape
     * this does not read, so the whole gate declines.
     */
    private static Predicate<CardData> attackerSubject(String subject) {
        Predicate<CardData> any = null;
        for (String part : subject.split("(?i)\\s+or\\s+an?\\s+")) {
            String p = part.trim();
            Predicate<CardData> one;
            if (p.regionMatches(true, 0, "Job ", 0, 4)) {
                String job = p.substring(4).trim();
                one = c -> CardFilters.meetsJobFilter(c, job);
            } else if (p.regionMatches(true, 0, "Card Name ", 0, 10)) {
                String name = p.substring(10).trim();
                one = c -> CardFilters.meetsCardNameFilter(c, name);
            } else if (p.equalsIgnoreCase("Forward") || p.equalsIgnoreCase("Character")) {
                one = c -> true;   // only Characters attack
            } else {
                return null;
            }
            any = any == null ? one : any.or(one);
        }
        return any;
    }

    static Consumer<GameContext> tryParseControlConditionGate(String text, CardData source, int xValue) {
        Matcher m = CONTROL_CONDITION_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        String[] halves = splitControlGate(text);
        ControlCondition cc = CardData.parseControlCondition(halves[0]);
        if (cc == null) return null;
        boolean negated = m.group("neg") != null;
        Consumer<GameContext> inner = parse(halves[1], source, xValue);
        if (inner == null) return null;
        return ctx -> {
            if (ctx.controlConditionMet(cc) != negated) {
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: control condition not met — skipped");
            }
        };
    }
    /**
     * Parses "&lt;base&gt;. If you control X, &lt;alternative&gt; instead." — resolves exactly one of the
     * two branches, never both. Returns {@code null} when the condition or either branch cannot be
     * parsed, so the text falls through to the regular matchers.
     */
    static Consumer<GameContext> tryParseControlGatedInsteadUpgrade(String text, CardData source, int xValue) {
        Matcher m = CONTROL_GATED_INSTEAD_UPGRADE.matcher(text.trim());
        if (!m.matches()) return null;
        ControlCondition cc = CardData.parseControlCondition(m.group("cond").trim());
        if (cc == null) return null;
        // A bare count carries no filters and would be tested against every field card. It means the
        // wording elided the noun from the preceding clause ("… if you control 3 or more Category
        // FFTA Characters, draw 1 card. If you control 5 or more, draw 2 cards instead." — Marche
        // 16-122R), which this parser cannot recover, so leave such text to the other matchers.
        if (!cc.isNamedMode() && !cc.requiresCrystal() && cc.orAlternatives().isEmpty()
                && cc.cardType() == null && cc.element() == null
                && cc.job() == null && cc.category() == null && cc.orCardNames().isEmpty())
            return null;

        String rest    = m.group("rest").trim();
        String altText = m.group("alt").trim() + "." + (rest.isEmpty() ? "" : " " + rest);
        String base    = m.group("base").trim();
        // "choose 1 … in your Break Zone. Add it to your hand. If you control …, play it onto the field
        // instead." (26-099C Dragoon): "it" is the card chosen, which only the choose chain holds. Read
        // alone here, "play it onto the field" is the source playing itself.
        if (base.regionMatches(true, 0, "choose ", 0, 7) && altText.matches("(?is)play\\s+(?:it|them)\\b.*")) return null;
        Consumer<GameContext> baseFn = parse(base, source, xValue);
        Consumer<GameContext> altFn  = parse(altText, source, xValue);
        if (baseFn == null || altFn == null) return null;

        return ctx -> {
            if (ctx.controlConditionMet(cc)) {
                ctx.logEntry("Effect: you control " + cc + " — replacement effect applies instead");
                altFn.accept(ctx);
            } else {
                baseFn.accept(ctx);
            }
        };
    }
    /**
     * Parses "&lt;base&gt;. If the cost to cast &lt;name&gt; was paid with CP of &lt;n&gt; or
     * more/less different Elements, &lt;tail&gt;." — the base always resolves, and the tail is
     * added (or substituted, when it ends in "instead") when the payment met the threshold.
     *
     * <p>The condition is settled before the effect ever runs — the CP was spent to cast this
     * card — so it is read straight off {@link GameContext#castPaymentDistinctElements()}, the
     * same counter the auto-ability form of this condition tests.
     *
     * <p>Returns {@code null} when either half fails to parse, so unsupported wordings fall
     * through to the regular matchers rather than losing the base effect.
     */
    /**
     * Parses "If the cost paid to cast [Self] included [Element] CP, [effect]" — Selkie 13-044C,
     * and its older "cost paid to play" wording — 7-003C Red Mage.
     *
     * <p>Self-named and checked by equality, like the rest of this family: the gate asks about the
     * cast of the card printing it, so a text naming some other card is not this.
     *
     * <p>Reads a <em>chain</em> of gates, not only one. 9-123L Chaos (MOBIUS) prints three in a
     * row, one per Element, each guarding its own effect; the anchored pattern's greedy inner
     * group swallows the second and third as part of the first one's effect, and the whole text
     * then fell through to a matcher that found the middle clause's discard and ran it
     * unconditionally. Splitting on {@link ActionResolverPatterns#CAST_PAYMENT_ELEMENT_CP_GATE_CLAUSE}
     * gives one (Element, effect) pair per gate, each tested independently at resolution — which
     * is what the card says: paying Fire and Lightning fires the first and third and not the
     * second. A single gate is the one-element case of the same loop.
     *
     * <p>Returns {@code null} when any gated effect does not parse, rather than a consumer that
     * checks the payment and then does nothing — an unimplemented payoff has to stay visible.
     */
    static Consumer<GameContext> tryParseCastPaymentElementCpGate(String text, CardData source, int xValue) {
        if (source == null) return null;
        String trimmed = text.trim();
        // The whole text has to be gates: the anchored pattern settles that the first clause
        // starts at the head, and the split below settles that nothing sits between two of them.
        if (!CAST_PAYMENT_ELEMENT_CP_GATE.matcher(trimmed).matches()) return null;

        List<String> elements = new ArrayList<>();
        List<Consumer<GameContext>> effects = new ArrayList<>();
        Matcher clause = CAST_PAYMENT_ELEMENT_CP_GATE_CLAUSE.matcher(trimmed);
        int effectStart = -1;
        while (clause.find()) {
            if (!clause.group("name").trim().equalsIgnoreCase(source.name())) return null;
            if (effectStart >= 0) {
                Consumer<GameContext> prev = parse(trimmed.substring(effectStart, clause.start()).trim(), source, xValue);
                if (prev == null) return null;
                effects.add(prev);
            }
            elements.add(cap(clause.group("element")));
            effectStart = clause.end();
        }
        Consumer<GameContext> last = parse(trimmed.substring(effectStart).trim(), source, xValue);
        if (last == null) return null;
        effects.add(last);

        List<String> fElements = List.copyOf(elements);
        List<Consumer<GameContext>> fEffects = List.copyOf(effects);
        return ctx -> {
            for (int i = 0; i < fElements.size(); i++) {
                String element = fElements.get(i);
                if (!ctx.wasElementCpPaid(element)) {
                    ctx.logEntry("Effect: " + element + " CP was not paid to cast "
                            + source.name() + " — skipped");
                    continue;
                }
                ctx.logEntry("Effect: " + element + " CP was paid to cast " + source.name());
                fEffects.get(i).accept(ctx);
            }
        };
    }

    static Consumer<GameContext> tryParseCastPaymentElementsGate(String text, CardData source, int xValue) {
        Matcher m = CAST_PAYMENT_ELEMENTS_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        int     required = Integer.parseInt(m.group("count"));
        boolean atLeast  = m.group("cmp").equalsIgnoreCase("more");
        String  baseText = m.group("base").trim();
        String  tailText = m.group("tail").trim();

        Consumer<GameContext> baseFn = parse(baseText, source, xValue);
        if (baseFn == null) {
            // A base that is not an effect on its own is not half of two effects — it is one
            // sentence the condition sits inside. "Choose 1 Forward." parses as nothing, because
            // choosing with no payoff does nothing; the payoff is the tail.
            //
            // Reattaching the tail and gating the pair is what stops that payoff firing whatever
            // was paid. Ten abilities print this shape (14-055C Lezaford, 19-013C Lilty, 19-067C
            // Monk and their siblings) and every one fell through to the Choose family, whose
            // followup matchers are unanchored: they found "break it" and "deal it 8000 damage"
            // *inside* the conditional clause and ran them with the condition never read.
            //
            // The choose is gated along with its payoff, where the printed sentence chooses first
            // and checks after. That difference is visible only to a "when chosen" trigger on a
            // Forward that was going to be spared anyway — far smaller than breaking a Forward
            // whose condition was never met.
            Consumer<GameContext> wholeFn = parse(baseText + " " + tailText, source, xValue);
            if (wholeFn == null) return null;
            String gateLabel = "cast paid with CP of " + required + " or "
                    + (atLeast ? "more" : "less") + " different Element(s)";
            return ctx -> {
                int paid = ctx.castPaymentDistinctElements();
                if (atLeast ? paid >= required : paid <= required) {
                    ctx.logEntry("Effect: " + gateLabel + " (paid " + paid + ") — condition met");
                    wholeFn.accept(ctx);
                } else {
                    ctx.logEntry("Effect: " + gateLabel + " — paid " + paid
                            + ", condition not met — skipped");
                }
            };
        }

        String label = "cast paid with CP of " + required + " or "
                + (atLeast ? "more" : "less") + " different Element(s)";

        Matcher inst = CAST_PAYMENT_ELEMENTS_TAIL_INSTEAD.matcher(tailText);
        if (inst.matches()) {
            String altText = insteadVariant(baseText, inst.group("alt").trim(), source);
            Consumer<GameContext> altFn = altText == null
                    ? null : parse(gateTailText(altText, source, xValue), source, xValue);
            if (altFn == null) return null;
            return ctx -> {
                int paid = ctx.castPaymentDistinctElements();
                if (atLeast ? paid >= required : paid <= required) {
                    ctx.logEntry("Effect: " + label + " (paid " + paid + ") — replacement effect applies instead");
                    altFn.accept(ctx);
                } else {
                    baseFn.accept(ctx);
                }
            };
        }

        Consumer<GameContext> tailFn = parse(gateTailText(tailText, source, xValue), source, xValue);
        if (tailFn == null) return null;
        return ctx -> {
            baseFn.accept(ctx);
            int paid = ctx.castPaymentDistinctElements();
            if (atLeast ? paid >= required : paid <= required) {
                ctx.logEntry("Effect: " + label + " (paid " + paid + ") — condition met");
                tailFn.accept(ctx);
            } else {
                ctx.logEntry("Effect: " + label + " — paid " + paid + ", condition not met — skipped");
            }
        };
    }

    /**
     * Parses "If the cost to play &lt;Self&gt; didn't include CP of &lt;n&gt; or more different
     * Elements, &lt;effect&gt;." — 9-099R Livia, the one negated printing of the cast-payment
     * family, whose effect is putting herself straight back into the Break Zone.
     *
     * <p>Self-named and checked by equality, like the rest of the family: the gate asks about the
     * payment that put <em>this</em> card on the field, so a text naming another card is not this.
     * That is also why the count is read through
     * {@link GameContext#castPaymentDistinctElementsFor(CardData)} rather than the seat-wide
     * {@link GameContext#castPaymentDistinctElements()} — a Livia put onto the field by some other
     * card's effect was paid for by nothing at all, and the plain counter would still be holding
     * whatever the last cast happened to spend. Failing that test is the whole point of the card:
     * she goes to the Break Zone unless her own arrival was bought with enough Elements.
     *
     * <p>Returns {@code null} when the guarded effect does not parse, so an unimplemented payoff
     * stays visible rather than becoming a gate that checks the payment and then does nothing.
     */
    static Consumer<GameContext> tryParseCastPaymentElementsNotIncludedGate(
            String text, CardData source, int xValue) {
        if (source == null) return null;
        Matcher m = CAST_PAYMENT_ELEMENTS_NOT_INCLUDED_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("card").trim().equalsIgnoreCase(source.name())) return null;

        int required = Integer.parseInt(m.group("count"));
        Consumer<GameContext> effect = parse(m.group("effect").trim(), source, xValue);
        if (effect == null) return null;

        String label = "cost to play " + source.name() + " did not include CP of "
                + required + " or more different Element(s)";
        return ctx -> {
            int paid = ctx.castPaymentDistinctElementsFor(source);
            if (paid >= required) {
                ctx.logEntry("Effect: " + source.name() + " was paid for with " + paid
                        + " different Element(s) — condition not met, skipped");
                return;
            }
            ctx.logEntry("Effect: " + label + " (paid " + paid + ") — condition met");
            effect.accept(ctx);
        };
    }

    /**
     * Parses "&lt;base&gt;. If you have cast &lt;n&gt; or more cards this turn, &lt;tail&gt;." —
     * the trailing form of the cast-count condition, where the base always resolves and the tail is
     * added, or substituted for the base's last clause when it ends in "instead".
     *
     * <p>Built like {@link #tryParseCastPaymentElementsGate}, whose shape this is, and settled in
     * the same place for the same reason: the condition is the last sentence of the text, so every
     * parser below matched the base under {@code find()}, claimed the whole ability and dropped the
     * condition. 12-039C Alexander drew one card however many had been cast.
     *
     * <p>Read after {@link ActionResolverPatterns#FOLLOWUP_DAMAGE_INSTEAD}'s cards, which state the
     * same condition inside a choose followup and already resolve it per target — this declines a
     * text that one claims rather than taking it onto a second route to the same answer.
     *
     * <p>Returns {@code null} when either half fails to parse, so an unsupported wording falls
     * through to the regular matchers rather than losing the base effect.
     */
    static Consumer<GameContext> tryParseCastCountGate(String text, CardData source, int xValue) {
        String trimmed = text.trim();
        Matcher m = CAST_COUNT_GATE.matcher(trimmed);
        if (!m.matches()) return null;
        // The damage-instead family reads this condition where it is printed, inside the followup,
        // and picks the amount as it damages. Leaving those cards on it keeps one route per shape.
        Matcher dmgInstead = FOLLOWUP_DAMAGE_INSTEAD.matcher(trimmed);
        if (dmgInstead.find() && parseDamageInsteadCondition(dmgInstead.group("cond").trim()) != null
                && damageInsteadSkipNamesSource(dmgInstead, source))
            return null;

        int    required = Integer.parseInt(m.group("count"));
        String baseText = m.group("base").trim();
        String tailText = m.group("tail").trim();

        Consumer<GameContext> baseFn = parse(baseText, source, xValue);
        if (baseFn == null) return null;

        String label = "cast " + required + " or more cards this turn";

        Matcher inst = CAST_PAYMENT_ELEMENTS_TAIL_INSTEAD.matcher(tailText);
        if (inst.matches()) {
            String altText = castCountInsteadVariant(baseText, inst.group("alt").trim(), source);
            Consumer<GameContext> altFn = altText == null
                    ? null : parse(gateTailText(altText, source, xValue), source, xValue);
            if (altFn == null) return null;
            return ctx -> {
                int cast = ctx.selfCardsCastThisTurn();
                if (cast >= required) {
                    ctx.logEntry("Effect: " + label + " (cast " + cast
                            + ") — replacement effect applies instead");
                    altFn.accept(ctx);
                } else {
                    baseFn.accept(ctx);
                }
            };
        }

        Consumer<GameContext> tailFn = parse(gateTailText(tailText, source, xValue), source, xValue);
        if (tailFn == null) return null;
        return ctx -> {
            baseFn.accept(ctx);
            int cast = ctx.selfCardsCastThisTurn();
            if (cast >= required) {
                ctx.logEntry("Effect: " + label + " (cast " + cast + ") — condition met");
                tailFn.accept(ctx);
            } else {
                ctx.logEntry("Effect: " + label + " — cast " + cast + ", condition not met — skipped");
            }
        };
    }

    /**
     * The replacement text for a cast-count gate's "… instead" tail: the alternative takes the
     * place of the base's final sentence, or of the whole base when that is the only sentence
     * there is.
     *
     * <p>{@link #insteadVariant} answers {@code null} for a single-sentence base, because for its
     * own family that means there is an earlier clause the caller must keep and cannot find. This
     * family has printings where there genuinely is nothing to keep — 12-039C Alexander's whole
     * effect is "Draw 1 card", and "draw 2 cards instead" replaces it outright — so a null there
     * is the substitution rather than a reason to give up.
     */
    static String castCountInsteadVariant(String baseText, String alt, CardData source) {
        String swapped = insteadVariant(baseText, alt, source);
        if (swapped != null) return swapped;
        return Character.toUpperCase(alt.charAt(0)) + alt.substring(1) + ".";
    }

    /**
     * What a "If the cost to play &lt;Self&gt; was paid with CP of exactly &lt;n&gt; different
     * Elements, …" ability puts on the Stack: the effect behind the condition, so that a "you may"
     * there (9-021R Varis) is read as one. {@code text} itself when it opens with no such condition.
     * The condition was checked as the ability triggered ({@link #castPaymentConditionHolds}). How a
     * card was paid for does not change afterwards, so the second look rule 11.8.13 takes at
     * resolution would find the same.
     */
    static String pastExactElementsGate(String text, CardData source) {
        Matcher m = CAST_PAYMENT_EXACT_ELEMENTS_GATE.matcher(text.trim());
        return m.matches() && isNameOf(m.group("card"), source) ? m.group("effect").trim() : text;
    }

    /**
     * Whether the condition {@code t}, the text of an ability of {@code source}'s, opens on, asking
     * how {@code source} was paid for, holds, or {@code null} when it asks nothing of the kind: the
     * Elements of the CP — one among them (13-030C Yuke), only one (7-046R Vata), exactly 3 (9-021R
     * Varis), not 3 or more (9-099R Livia) — or the Backups that produced it (7-092C Thancred). The
     * look a conditional auto-ability takes as it triggers ({@link #triggerConditionHolds}); the
     * parsers of the same patterns take the second as it resolves.
     *
     * <p>9-123L Chaos (MOBIUS) is one ability with three such conditions, each in front of its own
     * effect. It triggers when any of them holds.
     */
    private static Boolean castPaymentConditionHolds(String t, CardData source, GameContext ctx) {
        if (source == null) return null;
        if (CAST_PAYMENT_ELEMENT_CP_GATE.matcher(t).matches()) {
            boolean any = false;
            Matcher clause = CAST_PAYMENT_ELEMENT_CP_GATE_CLAUSE.matcher(t);
            while (clause.find()) {
                if (!isNameOf(clause.group("name"), source)) return null;
                any |= ctx.wasElementCpPaid(cap(clause.group("element")));
            }
            return any;
        }
        Matcher only = CAST_PAYMENT_ONLY_ELEMENT_CP_GATE.matcher(t);
        if (only.matches()) return isNameOf(only.group("card"), source)
                ? ctx.castPaymentWasOnlyElement(source, cap(only.group("element"))) : null;
        Matcher exactly = CAST_PAYMENT_EXACT_ELEMENTS_GATE.matcher(t);
        if (exactly.matches()) return isNameOf(exactly.group("card"), source)
                ? ctx.castPaymentDistinctElementsFor(source) == Integer.parseInt(exactly.group("count")) : null;
        Matcher fewer = CAST_PAYMENT_ELEMENTS_NOT_INCLUDED_GATE.matcher(t);
        if (fewer.matches()) return isNameOf(fewer.group("card"), source)
                ? ctx.castPaymentDistinctElementsFor(source) < Integer.parseInt(fewer.group("count")) : null;
        Matcher backups = CAST_CP_PRODUCED_BY_BACKUPS_GATE.matcher(t);
        if (backups.matches()) return isNameOf(backups.group("card"), source)
                ? ctx.castCpOnlyFromBackups(source, backups.group("category")) : null;
        return null;
    }

    /**
     * Whether the condition {@code t}, the text of an ability of {@code source}'s, opens on, counting
     * the Counters on {@code source}, holds, or {@code null} when it counts none: 3 or more Barrier
     * Counters (20-036H Number 24), a Reraise Counter while {@code source} is removed from the game
     * (16-067L Aerith), a Warp Counter (21-007L Shadow), and a Brainwashing Counter as {@code source}
     * left the field (13-073H Kain). 14-117L Omega's holds with no Weapon Counter or with one, for one
     * effect or the other. The look a conditional auto-ability takes as it triggers
     * ({@link #triggerConditionHolds}); the parsers of the same patterns take the second as it resolves.
     */
    private static Boolean counterConditionHolds(String t, CardData source, GameContext ctx) {
        if (source == null) return null;
        // Must precede the counted gate, which matches it too: Warp Counters are kept apart from the rest.
        Matcher warp = WARP_COUNTER_COUNT_GATE.matcher(t);
        if (warp.matches())
            return ctx.warpCountersOnNamed(warp.group("card").trim()) >= Integer.parseInt(warp.group("count"));
        Matcher counted = COUNTERS_ON_SELF_GATE.matcher(t);
        if (counted.matches()) return isNameOf(counted.group("name"), source)
                ? ctx.getCounters(source, counted.group("counter").trim()) >= Integer.parseInt(counted.group("count")) : null;
        Matcher one = COUNTER_PRESENT_ON_SELF_GATE.matcher(t);
        if (one.matches()) return isNameOf(one.group("name"), source)
                ? ctx.lastKnownCounters(source, one.group("counter").trim()) > 0 : null;
        Matcher either = COUNTER_ABSENT_ELSE_PRESENT_GATE.matcher(t);
        if (!either.matches() || !isNameOf(either.group("name"), source)) return null;
        int held = ctx.getCounters(source, either.group("counter").trim());
        return held <= 0 || held >= Integer.parseInt(either.group("count"));
    }

    /**
     * Whether the condition {@code t}, the text of an ability of {@code source}'s, opens on, asking how
     * {@code source} itself stands, holds, or {@code null} when it asks nothing of the kind: dull
     * (15-046C Dancer), N power or more (13-119L Sophie), N damage or more received (20-002H Auron) and
     * not yet a Forward (7-070R Zaghnal; {@link ActionResolverState#becomesForwardConditionHolds}). The
     * look a conditional auto-ability takes as it triggers ({@link #triggerConditionHolds}); the parsers
     * of the same patterns take the second as it resolves.
     */
    private static Boolean ownStateConditionHolds(String t, CardData source, GameContext ctx) {
        if (source == null) return null;
        Matcher state = IF_SELF_IS_STATE_GATE.matcher(t);
        if (state.matches() && CardFilters.meetsCardNameFilter(source, state.group("name").trim()))
            return ctx.isInState(source, state.group("state").toLowerCase(Locale.ROOT));
        Matcher hurt = IF_SELF_FWD_RECEIVED_DAMAGE_DRAW.matcher(t);
        if (hurt.matches() && isNameOf(hurt.group("cardname"), source))
            return ActionResolverDamage.ownDamageReceived(source, ctx) >= Integer.parseInt(hurt.group("damage"));
        Boolean becomesForward = ActionResolverState.becomesForwardConditionHolds(t, source, ctx);
        if (becomesForward != null) return becomesForward;
        Matcher leading = LEADING_CONDITION_GATE.matcher(t);
        Predicate<GameContext> power = !leading.matches() ? null
                : ownPowerAtLeast(bindConditionToSource(parseDamageInsteadCondition(leading.group("cond").trim()), source), source);
        return power == null ? null : power.test(ctx);
    }

    /**
     * Whether the condition {@code t}, the text of an ability of {@code source}'s, opens on, asking how
     * the players stand, holds, or {@code null} when it asks nothing of the kind: a 《C》 held (20-104R
     * Ramza) or none (15-048L Kain), a lead in points of damage (7-010L Jecht), and a player with no
     * Forwards (8-102R Death Machine). The look a conditional auto-ability takes as it triggers ({@link
     * #triggerConditionHolds}); the parsers of the same patterns take the second as it resolves.
     */
    private static Boolean playersConditionHolds(String t, CardData source, GameContext ctx) {
        Matcher crystal = CRYSTAL_HELD_GATE.matcher(t);
        if (crystal.matches()) return ActionResolverState.crystalHeldAsAsked(crystal, ctx);
        Matcher noForwards = IF_EITHER_PLAYER_NO_FORWARDS_PUT_SOURCE_TO_BZ.matcher(t);
        if (noForwards.matches()) return source != null && isNameOf(noForwards.group("name"), source)
                ? ActionResolverPlay.aPlayerControlsNoForwards(ctx) : null;
        Matcher leading = LEADING_CONDITION_GATE.matcher(t);
        return leading.matches() && parseDamageInsteadCondition(leading.group("cond").trim())
                        instanceof DamageInsteadCondition.DamageLeadAtLeast lead
                ? insteadConditionMet(ctx, lead) : null;
    }

    /** Whether {@code printed}, a name in the text of an ability of {@code source}'s, is its own. */
    private static boolean isNameOf(String printed, CardData source) {
        return printed.trim().equalsIgnoreCase(source.name());
    }

    /**
     * Parses "If the cost to play/cast &lt;Self&gt; was paid with CP of exactly &lt;n&gt; different
     * Elements, &lt;effect&gt;." — 7-029H Kefka and 9-021R Varis.
     *
     * <p>Self-named and read through {@link GameContext#castPaymentDistinctElementsFor(CardData)},
     * like the rest of the family: the gate asks what put <em>this</em> copy on the field, and a
     * Character that arrived by some other card's effect was paid for by nothing at all. The
     * seat-wide counter would still be holding whatever the last cast spent.
     *
     * <p>Returns {@code null} when the guarded effect does not parse, so an unimplemented payoff
     * stays visible rather than becoming a gate that checks the payment and then does nothing.
     */
    static Consumer<GameContext> tryParseCastPaymentExactElementsGate(
            String text, CardData source, int xValue) {
        if (source == null) return null;
        Matcher m = CAST_PAYMENT_EXACT_ELEMENTS_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("card").trim().equalsIgnoreCase(source.name())) return null;

        int required = Integer.parseInt(m.group("count"));
        Consumer<GameContext> effect = parse(m.group("effect").trim(), source, xValue);
        if (effect == null) return null;

        return ctx -> {
            int paid = ctx.castPaymentDistinctElementsFor(source);
            if (paid != required) {
                ctx.logEntry("Effect: " + source.name() + " was paid for with " + paid
                        + " different Element(s), not exactly " + required + " — skipped");
                return;
            }
            ctx.logEntry("Effect: cost to play " + source.name() + " was paid with CP of exactly "
                    + required + " different Elements — condition met");
            effect.accept(ctx);
        };
    }

    /**
     * Parses "If the cost to play/cast &lt;Self&gt; was only paid with &lt;Element&gt; CP,
     * &lt;effect&gt;." — 7-029H Kefka, 7-046R Vata.
     *
     * <p>The strict sibling of {@link #tryParseCastPaymentElementCpGate}, which reads the
     * "included [Element] CP" wording: this one fails on a payment that mixed in any other
     * Element, so it goes through {@link GameContext#castPaymentWasOnlyElement} rather than
     * {@code wasElementCpPaid}. Self-named and identity-checked for the same reason the rest of
     * the family is.
     *
     * <p>Returns {@code null} when the guarded effect does not parse, so an unimplemented payoff
     * stays visible rather than resolving unconditionally with its condition dropped — which is
     * what the general matchers did with these texts before this gate existed.
     */
    static Consumer<GameContext> tryParseCastPaymentOnlyElementCpGate(
            String text, CardData source, int xValue) {
        if (source == null) return null;
        Matcher m = CAST_PAYMENT_ONLY_ELEMENT_CP_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("card").trim().equalsIgnoreCase(source.name())) return null;

        String element = cap(m.group("element"));
        Consumer<GameContext> effect = parse(m.group("effect").trim(), source, xValue);
        if (effect == null) return null;

        return ctx -> {
            if (!ctx.castPaymentWasOnlyElement(source, element)) {
                ctx.logEntry("Effect: " + source.name() + " was not paid for with " + element
                        + " CP alone — skipped");
                return;
            }
            ctx.logEntry("Effect: cost to play " + source.name() + " was only paid with "
                    + element + " CP — condition met");
            effect.accept(ctx);
        };
    }

    /**
     * Parses "[Until the end of the turn, ]if the CP paid to play/cast &lt;Self&gt; was only
     * produced by [Category &lt;X&gt; ]Backups, &lt;effect&gt;." — 7-092C Thancred.
     *
     * <p>Thancred prints the duration ahead of the condition, so the captured "Until the end of
     * the turn," is put back on the front of the effect before it is parsed: the guarded clause
     * ("Thancred gains +2000 power, Haste and First Strike") is a boost that only reads as
     * temporary with the duration attached, and dropping it would make the grant permanent.
     *
     * <p>Ordered after {@code tryParseBackupCpDraw}, which claims the unqualified Summon wording
     * ("If the CP paid to cast Shiva was only produced by Backups, also draw 1 card") — that one
     * hangs off a Summon's whole effect block rather than naming a Character on the field, and
     * keeping it ahead of this leaves the six printings that use it on the parser they already
     * resolved through.
     *
     * <p>Returns {@code null} when the guarded effect does not parse.
     */
    static Consumer<GameContext> tryParseCastCpProducedByBackupsGate(
            String text, CardData source, int xValue) {
        if (source == null) return null;
        Matcher m = CAST_CP_PRODUCED_BY_BACKUPS_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("card").trim().equalsIgnoreCase(source.name())) return null;

        String category = m.group("category") != null ? m.group("category").trim() : null;
        String until    = m.group("until");
        String effectTxt = (until != null ? until : "") + m.group("effect").trim();
        Consumer<GameContext> effect = parse(effectTxt, source, xValue);
        if (effect == null) return null;

        String label = "CP paid to play " + source.name() + " was only produced by "
                + (category != null ? "Category " + category + " " : "") + "Backups";
        return ctx -> {
            if (!ctx.castCpOnlyFromBackups(source, category)) {
                ctx.logEntry("Effect: " + label + " — condition not met, skipped");
                return;
            }
            ctx.logEntry("Effect: " + label + " — condition met");
            effect.accept(ctx);
        };
    }

    /**
     * Parses "Your opponent may discard &lt;n&gt; cards. If he/she doesn't, &lt;effect&gt;."
     * — 7-029H Kefka.
     *
     * <p>Both halves are read together on purpose. The consequence sentence matches the ordinary
     * mass-effect matchers on its own, and letting it resolve that way applies the punishment
     * whether or not the opponent bought their way out of it — which is what happened to this text
     * before the pattern existed.
     *
     * <p>Returns {@code null} when the consequence does not parse, so an unimplemented payoff
     * stays visible rather than becoming an offer with nothing behind it.
     */
    static Consumer<GameContext> tryParseOpponentMayDiscardElseEffect(
            String text, CardData source, int xValue) {
        Matcher m = OPPONENT_MAY_DISCARD_ELSE_EFFECT.matcher(text.trim());
        if (!m.matches()) return null;
        int count = Integer.parseInt(m.group("count"));
        Consumer<GameContext> effect = parse(m.group("effect").trim(), source, xValue);
        if (effect == null) return null;

        String sourceName = source != null ? source.name() : "Ability";
        return ctx -> {
            ctx.logEntry("Effect: opponent may discard " + count + " card(s) to avoid the effect");
            if (ctx.opponentMayDiscardCards(count, sourceName)) return;
            effect.accept(ctx);
        };
    }

    /**
     * The text a gate's conditional tail is actually resolved from: as printed, or with the
     * additive "also" removed when that is the only reading that parses.
     *
     * <p>"…, all the Forwards you control <em>also</em> gain +2000 power…" (16-046C Chocobo Chick
     * (VII), 16-086C Ixion) puts the connector between subject and verb, where {@link #parse}'s
     * leading-"also" strip cannot reach it, and the clause parses as nothing at all. The word
     * carries no effect of its own — it marks the clause as additional to the base, which is what
     * the gate already encodes.
     *
     * <p>Returned as text rather than as a parsed effect so the description chain can report the
     * same clause the parser resolved. Tried second, so a tail that reads correctly as printed is
     * never rewritten.
     */
    static String gateTailText(String tail, CardData source, int xValue) {
        if (parse(tail, source, xValue) != null) return tail;
        String withoutAlso = tail.replaceFirst("(?i)\\s+also\\b", "");
        return !withoutAlso.equals(tail) && parse(withoutAlso, source, xValue) != null
                ? withoutAlso : tail;
    }

    /**
     * Builds the replacement text for an "… instead" tail: the alternative replaces the base's
     * final sentence, so that sentence is dropped and the alternative put in its place.
     *
     * <p>Everything before it has to stay. Bahamut 16-016C's "deal it 12000 damage instead" reads
     * "it" as the Forward the base's "Choose 1 Forward." picked, so parsing the alternative on its
     * own leaves it with nothing to attach to — the trap {@code tryParseChooseGatedBoostInstead}
     * exists to work around for {@code tryParseControlGatedInsteadUpgrade}.
     *
     * <p>Returns {@code null} for a single-sentence base, where there is no earlier clause to keep
     * and the caller should fall through instead.
     */
    static String insteadVariant(String baseText, String alt, CardData source) {
        String escaped = escapePeriodInName(baseText, source);
        String body    = escaped.replaceAll("[.!]\\s*$", "");
        int cut = Math.max(body.lastIndexOf('.'), body.lastIndexOf('!'));
        if (cut < 0) return null;
        String head = restorePeriodInName(escaped.substring(0, cut + 1).trim(), source);
        return head + " " + Character.toUpperCase(alt.charAt(0)) + alt.substring(1) + ".";
    }

    static Consumer<GameContext> tryParseOpponentControlsCardGate(String text, CardData source, int xValue) {
        Matcher m = OPP_CONTROL_CARD_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> inner = parse(m.group("effect").trim(), source, xValue);
        if (inner == null) return null;
        return ctx -> {
            if (opponentControlsOneInState(m, ctx)) {
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: opponent has no " + m.group("cond").toLowerCase() + " " + gatedType(m) + " — skipped");
            }
        };
    }
    static Consumer<GameContext> tryParseIfOppControlsNOrMoreCondTypeGate(String text, CardData source, int xValue) {
        Matcher m = IF_OPP_CONTROLS_N_OR_MORE_COND_TYPE_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> inner = parse(m.group("effect").trim(), source, xValue);
        if (inner == null) return null;
        return ctx -> {
            int cnt = opponentsInState(m, ctx);
            if (cnt >= opponentsInStateAsked(m)) {
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: " + opponentsInStateAsked(m) + "+ " + m.group("cond").toLowerCase() + " " + gatedType(m)
                        + "(s) required, opponent has " + cnt + " — skipped");
            }
        };
    }

    /**
     * Whether the condition {@code t} opens on, asking for dull or damaged cards on the opponent's
     * field, holds right now, or {@code null} when it asks nothing of the kind: "a damaged Forward"
     * (10-092C Sakura), "any dull Forwards" (8-035H Squall), "4 or more dull Characters" (24-021H
     * Kurasame). The look a conditional auto-ability takes as it triggers ({@link #triggerConditionHolds});
     * the two parsers above take the second as it resolves.
     */
    private static Boolean opponentStateConditionHolds(String t, GameContext ctx) {
        Matcher one = OPP_CONTROL_CARD_GATE.matcher(t);
        if (one.matches()) return opponentControlsOneInState(one, ctx);
        Matcher several = IF_OPP_CONTROLS_N_OR_MORE_COND_TYPE_GATE.matcher(t);
        return several.matches() ? opponentsInState(several, ctx) >= opponentsInStateAsked(several) : null;
    }

    /** Whether the opponent controls a card such as {@code m}, a match of {@link ActionResolverPatterns#OPP_CONTROL_CARD_GATE}, names. */
    private static boolean opponentControlsOneInState(Matcher m, GameContext ctx) {
        return ctx.opponentControlsCard(gatedType(m), m.group("cond").toLowerCase());
    }

    /** How many cards such as {@code m}, a match of {@link ActionResolverPatterns#IF_OPP_CONTROLS_N_OR_MORE_COND_TYPE_GATE}, names the opponent controls. */
    private static int opponentsInState(Matcher m, GameContext ctx) {
        String  type       = gatedType(m);
        boolean characters = type.equals("Character");
        return ctx.countOppFieldCardsWithCondition(characters || type.equals("Forward"), characters || type.equals("Backup"),
                characters || type.equals("Monster"), m.group("cond").toLowerCase());
    }

    /** How many of them {@code m} asks for; "any dull Forwards" (8-035H Squall) is one or more. */
    private static int opponentsInStateAsked(Matcher m) {
        return m.group("count") != null ? Integer.parseInt(m.group("count")) : 1;
    }

    /** The card type {@code m} names, as "Forward", "Backup", "Monster" or "Character". */
    private static String gatedType(Matcher m) {
        String type = m.group("type");
        return Character.toUpperCase(type.charAt(0)) + type.substring(1).toLowerCase().replaceAll("s$", "");
    }

    /**
     * Whether the condition a conditional auto-ability opens on ("(trigger), if (condition),
     * (effect)") holds right now — rule 11.8.13: it is checked as the ability triggers, and if it
     * fails the ability does not trigger at all. 17-022H Umaro's FAQ: with 5 or more Category VI
     * Characters his discard "does not go onto the stack". The effect's own gate checks it again at
     * resolution, which is the rule's second check.
     *
     * <p>Read for the gate shapes that can be decided as the ability triggers — "if you control N or
     * less …", "if you control [condition] [other than X]", "if [you have | your opponent has] received N
     * points of damage or [less | more]" (16-020L Luso, 25-005H Ace, 29-013H Bahamut's delayed
     * ping), the size of a hand ({@link ActionResolverHand#handConditionHolds}), what has happened
     * this turn ({@link #thisTurnConditionHolds}), the cards in the Break Zone or removed from the
     * game ({@link #zoneCountConditionHolds}), the different Elements among the cards you control
     * ({@link ActionResolverState#diffElementsConditionHolds}), the opponent's dull or damaged cards
     * ({@link #opponentStateConditionHolds}), how {@code source}, the card with the ability, was paid
     * for ({@link #castPaymentConditionHolds}), the Counters on it ({@link #counterConditionHolds}), how it
     * stands itself ({@link #ownStateConditionHolds}) and how the players stand ({@link #playersConditionHolds})
     * — and {@code null} for anything else, which triggers as it always has and is decided when it resolves.
     */
    static Boolean triggerConditionHolds(String effectText, CardData source, GameContext ctx) {
        String t = effectText.trim();
        Matcher damageAtMost = IF_DAMAGE_AT_MOST_INNER.matcher(t);
        if (damageAtMost.matches())
            return damageReceived(damageAtMost, ctx) <= Integer.parseInt(damageAtMost.group("count"));
        Matcher damageAtLeast = IF_DAMAGE_AT_LEAST_INNER.matcher(t);
        if (damageAtLeast.matches() && !damageAtLeast.group("inner").trim().matches("(?is).*\\binstead[.!]?"))
            return damageReceived(damageAtLeast, ctx) >= Integer.parseInt(damageAtLeast.group("count"));
        Boolean hand = ActionResolverHand.handConditionHolds(t, ctx);
        if (hand != null) return hand;
        Boolean thisTurn = thisTurnConditionHolds(t, ctx);
        if (thisTurn != null) return thisTurn;
        Boolean zoneCount = zoneCountConditionHolds(t, ctx);
        if (zoneCount != null) return zoneCount;
        Boolean elements = ActionResolverState.diffElementsConditionHolds(t, ctx);
        if (elements != null) return elements;
        Boolean opponentState = opponentStateConditionHolds(t, ctx);
        if (opponentState != null) return opponentState;
        Boolean payment = castPaymentConditionHolds(t, source, ctx);
        if (payment != null) return payment;
        Boolean counters = counterConditionHolds(t, source, ctx);
        if (counters != null) return counters;
        // Must precede the control gate, which would read 7-050R Condor's "5 or more Backups and if
        // Condor is not a Forward" as one thing to control.
        Boolean ownState = ownStateConditionHolds(t, source, ctx);
        if (ownState != null) return ownState;
        Boolean players = playersConditionHolds(t, source, ctx);
        if (players != null) return players;
        Matcher atMost = IF_CONTROL_AT_MOST.matcher(t);
        if (atMost.matches()) {
            Predicate<GameContext> holds = atMostHolds(atMost);
            return holds == null ? null : holds.test(ctx);
        }
        // Must precede the plain gate, as it does in the chain: read there, "a Job Sky Pirate Forward
        // other than Elza" (10-109C) is one Job name that nobody has.
        Matcher otherThan = IF_CONTROL_COND_OTHER_THAN.matcher(t);
        if (otherThan.matches()) {
            ControlCondition cc = CardData.parseControlCondition(otherThan.group("cond").trim());
            if (cc != null)
                return ctx.controlConditionMetExcluding(cc, otherThan.group("exclude").trim())
                        != (otherThan.group("neg") != null);
        }
        Matcher gate = CONTROL_CONDITION_GATE.matcher(t);
        if (gate.matches()) {
            ControlCondition cc = CardData.parseControlCondition(splitControlGate(t)[0]);
            if (cc == null) return null;
            return ctx.controlConditionMet(cc) != (gate.group("neg") != null);
        }
        return null;
    }

    /**
     * Whether the condition {@code t} opens on, asking what has happened this turn, holds right now,
     * or {@code null} when it asks nothing of the kind: cards cast (14-052C Fran), a party formed
     * (12-105L Yuna), the opponent made to discard (15-023R Werei), an attack (30-040C Chocobo),
     * cards put from the field into the Break Zone (15-035H Setzer) and 《C》 paid (20-129H Spiritus).
     * Each is read by the pattern that gates its resolution, and asked of the same record.
     */
    private static Boolean thisTurnConditionHolds(String t, GameContext ctx) {
        Matcher cast = IF_CAST_AT_LEAST.matcher(t);
        if (cast.matches()) return ctx.selfCardsCastThisTurn() >= Integer.parseInt(cast.group("min"));
        if (IF_OWN_FORWARD_FORMED_PARTY.matcher(t).matches()) return ctx.ownForwardFormedPartyThisTurn();
        if (IF_OPP_DISCARDED_FROM_HAND_THIS_TURN.matcher(t).matches())
            return ctx.opponentDiscardedFromHandDueToYourEffectsThisTurn();
        Matcher attacked = IF_CHARACTER_YOU_CONTROLLED_ATTACKED_GATE.matcher(t);
        if (attacked.matches()) {
            Predicate<CardData> subject = attackerSubject(attacked.group("subject").trim());
            return subject == null ? null : ctx.characterYouControlledAttackedThisTurn(subject);
        }
        Boolean putToBz = ActionResolverBreak.putFromFieldToBzConditionHolds(t, ctx);
        if (putToBz != null) return putToBz;
        Matcher leading = LEADING_CONDITION_GATE.matcher(t);
        return leading.matches() && parseDamageInsteadCondition(leading.group("cond").trim())
                        instanceof DamageInsteadCondition.YouPaidCrystalsAtLeast paid
                ? insteadConditionMet(ctx, paid) : null;
    }

    /**
     * Whether the condition {@code t} opens on, counting cards that have left play, holds right now, or
     * {@code null} when it counts none this reads: "if you have N or more [filter] in your Break Zone"
     * (20-100R Fusoya), "if there are N or more cards removed from the game", either player's (17-091L
     * Exdeath), and the ability user's own removed cards (20-107H Urianger, 28-022L Kadaj).
     */
    private static Boolean zoneCountConditionHolds(String t, GameContext ctx) {
        Matcher breakZone = BREAK_ZONE_COUNT_GATE.matcher(t);
        if (breakZone.matches()) {
            ToIntFunction<GameContext> counter = breakZoneCounterFor(breakZone.group("filter").trim());
            return counter == null ? null
                    : counter.applyAsInt(ctx) >= Integer.parseInt(breakZone.group("count"));
        }
        Matcher removed = IF_RFP_COUNT_INNER.matcher(t);
        if (removed.matches()) return ctx.countRemovedFromGame() >= Integer.parseInt(removed.group("count"));
        Matcher ownRemoved = IF_SELF_RFG_COUNT_INNER.matcher(t);
        if (ownRemoved.matches()) {
            // "any …" is a threshold of 1.
            int min = ownRemoved.group("count") != null ? Integer.parseInt(ownRemoved.group("count")) : 1;
            return ctx.countSelfRfgCards(null, selfRfgJobFilter(ownRemoved.group("job"))) >= min;
        }
        return null;
    }

    /** The damage the player an {@code IF_DAMAGE_AT_*_INNER} match names in {@code who} has received. */
    private static int damageReceived(Matcher damageGate, GameContext ctx) {
        return damageGate.group("who").toLowerCase(Locale.ROOT).startsWith("your")
                ? ctx.opponentDamageCount() : ctx.ownDamageCount();
    }

    static Consumer<GameContext> tryParseIfControlAtMost(String text, CardData source, int xValue) {
        Matcher m = IF_CONTROL_AT_MOST.matcher(text.trim());
        if (!m.matches()) return null;
        Predicate<GameContext> holds = atMostHolds(m);
        if (holds == null) return null;
        Consumer<GameContext> inner = parse(m.group("effect").trim(), source, xValue);
        if (inner == null) return null;
        String category = m.group("category");
        String label = (category != null ? "Category " + category + " " : "")
                + (m.group("job") != null ? "Job " + m.group("job").trim() : m.group("type").trim());
        String max = m.group("max");
        return ctx -> {
            if (holds.test(ctx)) {
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: control more than " + max + " " + label + " — skipped");
            }
        };
    }

    /**
     * Whether an {@code IF_CONTROL_AT_MOST} match holds, or {@code null} when its subject can't be
     * counted. A Job is counted as "not N+1 or more" through {@link ControlCondition}, which already
     * reads a Job with no type noun as Characters of that Job.
     */
    private static Predicate<GameContext> atMostHolds(Matcher m) {
        int max = Integer.parseInt(m.group("max"));
        String category = m.group("category");
        String job = m.group("job");
        if (job != null) {
            if (category != null) return null;
            ControlCondition overMax = CardData.parseControlCondition((max + 1) + " or more Job " + job.trim());
            if (overMax == null) return null;
            return ctx -> !ctx.controlConditionMet(overMax);
        }
        String type = m.group("type").trim();
        return category != null
                ? ctx -> ctx.ownFieldCountByCategory(category, type) <= max
                : ctx -> ctx.ownFieldCount(type) <= max;
    }
    /**
     * Parses Siren (V)'s "Put the top card of your deck into the Break Zone. If the card put into
     * the Break Zone is not a [Type], cancel its/their effect(s)." — mills the top deck card and
     * cancels the in-progress selection when it is not of the given type.
     */
    static Consumer<GameContext> tryParseCancelChosenMillTopIfNotType(String text) {
        Matcher m = CANCEL_CHOSEN_MILL_TOP_IF_NOT_TYPE.matcher(text.trim());
        if (!m.find()) return null;
        String type = m.group("type");
        return ctx -> {
            ctx.logEntry("Effect: mill top of deck; if not a " + type + ", cancel the effect choosing your Character(s)");
            ctx.millTopDeckCancelChosenIfNotType(type);
        };
    }

    /**
     * Parses Colkhab 18-041C's "Each player puts the top card of their deck into the Break Zone. If
     * both cards are of the same card type, cancel its effect." — both players mill one card and the
     * in-progress selection is cancelled when the two match on card type.
     */
    static Consumer<GameContext> tryParseCancelChosenMillBothIfSameType(String text) {
        if (!CANCEL_CHOSEN_MILL_BOTH_IF_SAME_TYPE.matcher(text.trim()).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: each player mills top of deck; if the two share a card type, "
                    + "cancel the effect choosing your Character(s)");
            ctx.millTopDeckBothCancelChosenIfSameType();
        };
    }
}
