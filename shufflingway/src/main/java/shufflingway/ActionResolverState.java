package shufflingway;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static shufflingway.ActionResolver.*;
import static shufflingway.ActionResolverPatterns.*;

/**
 * State parsers split out of {@link ActionResolver}.
 *
 * <p>Bodies only: {@code ActionResolver} keeps every dispatch chain and calls these
 * through a wildcard static import, so call order -- which is load-bearing, because
 * matchers use {@code find()} -- is unchanged.
 */
final class ActionResolverState {

	private ActionResolverState() {}

    /**
     * "Skip your opponent's &lt;phases&gt; in their next turn." — 16-037R Babus (both Main Phases)
     * and 6-127L Hraesvelgr (the Attack Phase), each printing it as the head of one selectable
     * option.
     *
     * <p>Both options carry a second sentence, and the tail has to parse before either half is
     * claimed. That is not caution for its own sake: Hraesvelgr's tail, "Remove the top 5 cards of
     * your deck from the game.", has a reader of its own that was claiming the whole option through
     * {@code find()} and resolving with the skip dropped in silence. Requiring both halves means an
     * option is claimed only when all of it is understood, and reported unread otherwise.
     *
     * <p>Returns {@code null} for a text naming just one Main Phase. No printing does, and the
     * primitive behind this is the pair, so the alternative to declining would be rounding a
     * narrower effect up to a wider one.
     */
    static Consumer<GameContext> tryParseSkipOpponentPhasesNextTurn(String text, CardData source) {
        if (text == null) return null;
        String trimmed = text.trim();
        Matcher m = SKIP_OPPONENT_PHASES_NEXT_TURN.matcher(trimmed);
        if (!m.find()) return null;

        String  phases     = m.group("phases").toLowerCase(Locale.ROOT);
        boolean skipMains  = phases.contains("main phase");
        boolean skipAttack = phases.contains("attack phase");
        if (skipMains && !(phases.contains("main phase 1") && phases.contains("main phase 2")))
            return null;

        String rest = trimmed.substring(m.end()).trim();
        final Consumer<GameContext> tail = rest.isEmpty() ? null : parse(rest, source);
        if (!rest.isEmpty() && tail == null) return null;

        final boolean mains  = skipMains;
        final boolean attack = skipAttack;
        return ctx -> {
            if (mains)  ctx.skipOpponentMainPhasesNextTurn();
            if (attack) ctx.skipOpponentAttackPhaseNextTurn();
            if (tail != null) tail.accept(ctx);
        };
    }

    /** The trailing sentence of a phase-skip option, or {@code null} when there is none. */
    static String skipOpponentPhasesTail(String text, CardData source) {
        if (text == null) return null;
        String trimmed = text.trim();
        Matcher m = SKIP_OPPONENT_PHASES_NEXT_TURN.matcher(trimmed);
        if (!m.find()) return null;
        String rest = trimmed.substring(m.end()).trim();
        return rest.isEmpty() ? null : matchedPatternName(rest, source);
    }

    /**
     * Parses Alhanalem 18-018R's "During this turn, if a Character enters the field by your
     * opponent's Summons or abilities, remove it from the game instead."
     *
     * <p>Nothing is chosen and nothing happens on resolution: the effect arms a replacement that
     * the field-entry paths consult for the rest of the turn.
     */
    static Consumer<GameContext> tryParseOppFieldEntryRfgInstead(String text) {
        if (!STANDALONE_OPP_FIELD_ENTRY_RFG_INSTEAD.matcher(text.trim()).find()) return null;
        return GameContext::setOppFieldEntryRemovedFromGameThisTurn;
    }
    /**
     * Parses the imperative "dull N active [filter] you control" — the self-dull price paid in
     * front of a "When you do so, …" payoff (29-050C Chocobo, 12-033R Snow, 24-072C Leo, …).
     *
     * <p>Resolves by delegating to the equivalent "choose N active [filter] you control. Dull it.",
     * which the choose chain already parses in full — target selection, the {@code active} state
     * gate, and every element/job/category filter shape these nine cards use. Restating that here
     * would be a second, divergent copy of the same targeting rules.
     *
     * <p>Until this parsed, {@link ActionResolver#tryParseWhenYouDoSoSequence} could not resolve
     * its primary half and gave up, and the whole text fell through to the choose chain — which
     * matched the <em>payoff</em> alone and dropped the price. Snow dulled nothing and still froze
     * a Forward.
     */
    static Consumer<GameContext> tryParseDullActiveYouControl(String text, CardData source, int xValue) {
        Matcher m = DULL_N_ACTIVE_YOU_CONTROL.matcher(text.trim());
        if (!m.matches()) return null;
        String count  = m.group("count");
        String filter = m.group("filter").trim();
        // "Dull it." reads as "dull each chosen card" downstream, so one clause covers any count.
        Consumer<GameContext> inner = parse(
                "choose " + count + " active " + filter + " you control. Dull it.", source, xValue);
        if (inner == null) return null;
        return ctx -> {
            inner.accept(ctx);
            // This clause is a price, so an empty selection has to stop the "When you do so"
            // payoff. The choose chain leaves the progress flag alone when nothing is picked —
            // correct for the "up to" effects that share it, where taking zero is a legal play —
            // so the fizzle is marked here rather than in that shared path.
            if (ctx.lastChosenTargets().isEmpty()) {
                ctx.logEntry("Nothing dulled — no eligible active card, or none chosen");
                ctx.markEffectFizzled();
            }
        };
    }
    /**
     * Parses "Dull [CardName]." — dulls the source card with no other effect — and "dull active
     * [CardName]." (27-014H Terra), a price: when the source is not an active Forward it cannot be
     * paid, and the effect is marked fizzled so a "When you do so" payoff behind it does not run.
     */
    static Consumer<GameContext> tryParseStandaloneSelfDull(String text, CardData source) {
        if (source == null) return null;
        Matcher m = STANDALONE_SELF_DULL.matcher(text.trim());
        if (!m.find()) return null;
        String subject = m.group("subject").trim();
        if (subject.regionMatches(true, 0, "active ", 0, 7)
                && subject.substring(7).trim().equalsIgnoreCase(source.name())) {
            return ctx -> {
                if (ctx.dullActiveSource(source)) {
                    ctx.logEntry(source.name() + " — dulled");
                } else {
                    ctx.logEntry(source.name() + " — not an active Forward, so it cannot be dulled");
                    ctx.markEffectFizzled();
                }
            };
        }
        if (!subject.equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.logEntry(source.name() + " — dulled");
            ctx.dullSourceForward(source);
        };
    }
    /**
     * Parses "Dull [CardName]. [CardName] gains '[...] cannot be broken.' until end of turn."
     * Dulls the source then shields it. Must be tried before {@link #tryParseStandaloneShieldCannotBeBroken}
     * so the dull step is not silently dropped.
     */
    static Consumer<GameContext> tryParseStandaloneSelfDullAndShield(String text, CardData source) {
        if (source == null) return null;
        Matcher m = STANDALONE_SELF_DULL_AND_SHIELD_CANNOT_BE_BROKEN.matcher(text);
        if (!m.find()) return null;
        String subject = m.group("subject").trim();
        if (!subject.equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.logEntry(source.name() + " — Dull self and cannot be broken until end of turn");
            ctx.dullSourceForward(source);
            ctx.shieldSourceForward(source);
        };
    }
    /**
     * Parses "If all the [Type] you control have [Element] Element, [effect]." —
     * resolves the inner effect only when every controlled card of that type has the element.
     */
    static Consumer<GameContext> tryParseIfAllHaveElement(String text, CardData source, int xValue) {
        Matcher m = IF_ALL_HAVE_ELEMENT_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        String typeRaw  = m.group("type").trim();
        String element  = m.group("element").trim();
        String normType = typeRaw.replaceAll("(?i)s$", "");
        normType = Character.toUpperCase(normType.charAt(0)) + normType.substring(1).toLowerCase();
        Consumer<GameContext> inner = parse(m.group("effect").trim(), source, xValue);
        if (inner == null) return null;
        ControlCondition cc = ControlCondition.forAllHave(normType, element, null);
        String logType = typeRaw;
        String logElem = element;
        return ctx -> {
            if (ctx.controlConditionMet(cc)) {
                ctx.logEntry("Effect: all " + logType + " have " + logElem + " Element — condition met");
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: not all " + logType + " have " + logElem + " Element — skipped");
            }
        };
    }
    /**
     * Parses "if there are [exactly] N [or more] different Elements among [type] you control,
     * [effect]."
     *
     * <p>The exact reading has an upper bound as well as a lower one: 19-037R Wol asks for three
     * Elements and a fourth takes the search away again, which is the whole point of the wording.
     */
    static Consumer<GameContext> tryParseIfNDiffElements(String text, CardData source, int xValue) {
        Matcher m = IF_N_DIFF_ELEMENTS_AMONG.matcher(text.trim());
        if (!m.matches()) return null;
        String typeRaw = m.group("type").trim();
        Consumer<GameContext> inner = parse(m.group("effect").trim(), source, xValue);
        if (inner == null) return null;
        String want = m.group("exactly") != null ? "exactly " + m.group("mine") : m.group("minm");
        String typePlural = typeRaw.endsWith("s") ? typeRaw : typeRaw + "s";
        return ctx -> {
            int distinct = diffElementsAmong(m, ctx);
            if (isDiffElementCountAsked(m, distinct)) {
                ctx.logEntry("Effect: " + distinct + " distinct element(s) among " + typePlural + " — condition met");
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: " + distinct + " distinct element(s) among " + typePlural + " (need " + want + ") — skipped");
            }
        };
    }

    /**
     * Whether the condition {@code effectText} opens on, asking for a number of different Elements
     * among the cards you control, holds right now, or {@code null} when it asks nothing of the kind.
     * The look a conditional auto-ability takes as it triggers
     * ({@link ActionResolverGate#triggerConditionHolds}); {@link #tryParseIfNDiffElements} takes the
     * second as it resolves, and both count alike.
     */
    static Boolean diffElementsConditionHolds(String effectText, GameContext ctx) {
        Matcher m = IF_N_DIFF_ELEMENTS_AMONG.matcher(effectText.trim());
        return m.matches() ? isDiffElementCountAsked(m, diffElementsAmong(m, ctx)) : null;
    }

    /** How many different Elements are among the cards {@code m}, a match of {@link ActionResolverPatterns#IF_N_DIFF_ELEMENTS_AMONG}, names. */
    private static int diffElementsAmong(Matcher m, GameContext ctx) {
        String  type       = m.group("type").toLowerCase(java.util.Locale.ROOT);
        boolean characters = type.startsWith("character");
        return ctx.selfDistinctElementCount(characters || type.startsWith("forward"),
                characters || type.startsWith("backup"), characters || type.startsWith("monster"));
    }

    /** Whether {@code distinct} Elements are what {@code m} asks for: "exactly 3" is not met by 4, "3 or more" is. */
    private static boolean isDiffElementCountAsked(Matcher m, int distinct) {
        return m.group("exactly") != null ? distinct == Integer.parseInt(m.group("mine"))
                                          : distinct >= Integer.parseInt(m.group("minm"));
    }

    /**
     * Parses "If the cost to use this ability was paid with CP of N or more different Elements,
     * [effect]." — 27-062L Krile (XIV). Read off the payment of the action ability resolving
     * ({@link GameContext#abilityPaymentElementCount}), not off the board.
     */
    /** Whether {@code effectText} asks how many Elements its own cost was paid in — see above. */
    static boolean asksAbilityPaymentElements(String effectText) {
        return effectText != null && IF_ABILITY_PAID_WITH_N_ELEMENTS.matcher(effectText.trim()).matches();
    }

    static Consumer<GameContext> tryParseIfAbilityPaidWithNElements(String text, CardData source, int xValue) {
        Matcher m = IF_ABILITY_PAID_WITH_N_ELEMENTS.matcher(text.trim());
        if (!m.matches()) return null;
        int min = Integer.parseInt(m.group("min"));
        Consumer<GameContext> inner = parse(m.group("effect").trim(), source, xValue);
        if (inner == null) return null;
        return ctx -> {
            int paid = ctx.abilityPaymentElementCount();
            if (paid >= min) {
                ctx.logEntry("Effect: cost paid with CP of " + paid + " Element(s) — condition met");
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: cost paid with CP of " + paid + " Element(s) (need " + min + ") — skipped");
            }
        };
    }
    static Consumer<GameContext> tryParseRemoveAllCountersFromSelf(String text, CardData source) {
        Matcher m = REMOVE_ALL_COUNTERS_FROM_SELF.matcher(text.trim());
        if (!m.matches() || source == null) return null;
        String counterName = m.group("name").trim();
        return ctx -> {
            int n = ctx.getCounters(source, counterName);
            if (n > 0) ctx.removeCounters(source, counterName, n);
        };
    }
    /**
     * Parses "select 1 Element. &lt;CardName&gt; becomes that Element[.]" — the named card's
     * element is permanently overridden via {@link GameContext#setCardElement}.  Returns
     * {@code null} unless {@code source} is non-null and its name equals the captured name,
     * preventing accidental matches when this parser appears in the general {@link #parse} chain.
     */
    static Consumer<GameContext> tryParseElementChange(String text, CardData source) {
        Matcher m = ELEMENT_CHANGE_PATTERN.matcher(text);
        if (!m.find()) return null;
        String cardName = m.group("name").trim();
        if (source == null || !cardName.equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.adviseElementOfOwnForwards(source);
            String elem = ctx.selectElement("Select 1 Element (" + cardName + " becomes that Element):");
            if (elem != null) ctx.setCardElement(cardName, elem);
        };
    }
    static Consumer<GameContext> tryParseGrantPartyAnyElementThisTurn(String text) {
        if (!GRANT_PARTY_ANY_ELEMENT_THIS_TURN.matcher(text).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Forwards you control can form a party with Forwards of any Element this turn");
            ctx.grantForwardsPartyAnyElementThisTurn();
        };
    }
    static Consumer<GameContext> tryParseNameElementOnlySelfBecomes(String text, CardData source) {
        if (source == null) return null;
        Matcher m = NAME_ELEMENT_ONLY_SELF_BECOMES.matcher(text);
        if (!m.find()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        java.util.Set<String> excluded = parseExcludeElements(m.group("exclude"));
        return ctx -> {
            ctx.logEntry("Effect: Name 1 Element — " + source.name() + " becomes named Element until end of turn");
            String elem = ctx.selectElement("Name 1 Element (" + source.name() + " becomes it):", excluded);
            if (elem == null) return;
            ctx.changeSourceCardElementUntilEOT(source, elem);
        };
    }
    static Consumer<GameContext> tryParseNameElementAndJobSelfBecomes(String text, CardData source) {
        if (source == null) return null;
        Matcher m = NAME_ELEMENT_AND_JOB_SELF_BECOMES.matcher(text);
        if (!m.find()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        java.util.Set<String> excluded = parseExcludeElements(m.group("exclude"));
        return ctx -> {
            ctx.logEntry("Effect: Name 1 Element and 1 Job — " + source.name() + " becomes both until end of turn");
            String[] choice = ctx.selectElementAndJob("Name 1 Element and 1 Job (" + source.name() + " becomes both):", excluded);
            if (choice == null || choice[0] == null || choice[1] == null) return;
            ctx.changeSourceCardElementAndJobUntilEOT(source, choice[0], choice[1]);
        };
    }
    /**
     * Parses an effect that refers back to a Job the source named earlier — Jack Garland 27-111L's
     * "At the end of each of your turns, choose 1 Forward with the named Job. Remove it from the
     * game." He is the only printing that separates the naming from the use: his entry trigger
     * names a Job and this fires every one of his controller's end phases afterwards.
     *
     * <p>The Job is a fact of the game state, not of the text, so it is substituted at resolution
     * and the rewritten sentence goes through the ordinary chain — the same treatment Gulool Ja
     * Ja's "that Forward" and "the same amount" get. Nothing here has to know what "choose 1
     * Forward … . Remove it from the game." means; the choose chain already does, and every
     * filter and followup it understands comes along for free.
     *
     * <p>The shape is still checked at parse time, with a placeholder Job standing in for the one
     * that will be named, so an effect the chain cannot read stays visibly unparsed rather than
     * becoming a consumer that resolves to nothing.
     *
     * <p>Declines when the text names a Job itself: those printings spend it in the same sentence
     * and have nothing recorded to read back.
     */
    /**
     * Parses "all Characters opponent controls lose their Jobs until the end of the turn." —
     * Exdeath 3-100L's attack trigger, and the corpus's only Job removal.
     */
    static Consumer<GameContext> tryParseOppLoseJobsUntilEot(String text) {
        Matcher m = ALL_OPP_LOSE_JOBS_UNTIL_EOT.matcher(text.trim());
        if (!m.matches()) return null;
        String t = m.group("targets").toLowerCase(java.util.Locale.ROOT);
        boolean inclForwards = t.startsWith("forward") || t.startsWith("character");
        boolean inclBackups  = t.startsWith("backup")  || t.startsWith("character");
        boolean inclMonsters = t.startsWith("monster") || t.startsWith("character");
        return ctx -> {
            ctx.logEntry("Effect: All " + m.group("targets")
                    + " opponent controls lose their Jobs until end of turn");
            ctx.opponentCharactersLoseJobsUntilEndOfTurn(inclForwards, inclBackups, inclMonsters);
        };
    }

    /**
     * Parses "[Self] loses all its abilities until the end of the turn." standing alone —
     * Airborne Trooper 9-024C.
     *
     * <p>Self-named and checked by equality: every other printing of this sentence is a choose
     * followup whose "it" is the card the choice named, and those must keep reaching the followup
     * chain rather than stripping the card that printed them.
     */
    static Consumer<GameContext> tryParseStandaloneSelfLosesAllAbilities(String text, CardData source) {
        if (source == null) return null;
        Matcher m = STANDALONE_SELF_LOSES_ALL_ABILITIES.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> ctx.selfLoseAllAbilitiesUntilEndOfTurn(source);
    }

    /**
     * Parses "if you [don't ]have a 《C》, [effect]" — Kain 15-048L.
     *
     * <p>A gate over an effect the chain already reads, like the cast-payment gates: the Crystal
     * count is settled at resolution and the guarded half goes through {@code parse()} as itself.
     * Returns {@code null} when that half does not parse, so an unimplemented payoff stays visible
     * rather than becoming a check that does nothing.
     */
    static Consumer<GameContext> tryParseCrystalHeldGate(String text, CardData source, int xValue) {
        Matcher m = CRYSTAL_HELD_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        boolean negated = m.group("negated") != null;
        Consumer<GameContext> inner = parse(m.group("inner").trim(), source, xValue);
        if (inner == null) return null;
        return ctx -> {
            if (!crystalHeldAsAsked(m, ctx)) {
                ctx.logEntry("Effect: " + (negated ? "you hold a 《C》" : "you hold no 《C》")
                        + " — skipped");
                return;
            }
            inner.accept(ctx);
        };
    }

    /** Whether the ability user holds a 《C》, or holds none, as {@code m}, a match of {@link ActionResolverPatterns#CRYSTAL_HELD_GATE}, asks. */
    static boolean crystalHeldAsAsked(Matcher m, GameContext ctx) {
        return ctx.crystalCount() > 0 != (m.group("negated") != null);
    }

    /**
     * Parses "if N or more [X] Counters are placed on [Self], [effect]" — Number 24 20-036H.
     *
     * <p>Self-named like the rest of this card's counter machinery, and a gate over an effect the
     * chain already reads — "dull Number 24" is the standalone self-dull. Counters are held per
     * copy, so the count is asked of the card that printed the sentence rather than of its name.
     */
    static Consumer<GameContext> tryParseCountersOnSelfGate(String text, CardData source, int xValue) {
        if (source == null) return null;
        Matcher m = COUNTERS_ON_SELF_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        // One sentence only. A text that goes on to say something further about the same counters
        // — Aerith 16-067L's "Then, if there are no Reraise Counters on Aerith, play Aerith onto
        // the field." — is a shape this gate cannot see the whole of, and has a parser of its own.
        if (ActionResolverChoose.sentenceBreakOutsideQuotes(m.group("inner").trim()) >= 0) return null;
        int    required = Integer.parseInt(m.group("count"));
        String counter  = m.group("counter").trim();
        Consumer<GameContext> inner = parse(m.group("inner").trim(), source, xValue);
        if (inner == null) return null;
        return ctx -> {
            int held = ctx.getCounters(source, counter);
            if (held < required) {
                ctx.logEntry("Effect: " + held + " " + counter + " Counter(s) on " + source.name()
                        + ", " + required + " needed — skipped");
                return;
            }
            ctx.logEntry("Effect: " + held + " " + counter + " Counter(s) on " + source.name());
            inner.accept(ctx);
        };
    }

    /**
     * Parses "if a [X] Counter is placed on [Self], [effect]" — Kain 13-073H, whose Brainwashing
     * Counter decides whether his death hands him to the other player.
     *
     * <p>The article form of {@link #tryParseCountersOnSelfGate}: "a" is a threshold of one, and
     * the two patterns cannot match each other's wording. What is different is which counter query
     * it asks. Kain's sentence is a put-into-the-Break-Zone trigger, so by the time it resolves the
     * counter it asks about has been swept along with the rest of his stay on the field — it has to
     * read {@link GameContext#lastKnownCounters}, which answers for the card as it left.
     *
     * <p>Requiring the inner clause to parse is what keeps this off the four cards that print the
     * same sentence as a standing field ability; see {@link ActionResolverPatterns#COUNTER_PRESENT_ON_SELF_GATE}.
     */
    static Consumer<GameContext> tryParseCounterPresentOnSelfGate(String text, CardData source, int xValue) {
        if (source == null) return null;
        Matcher m = COUNTER_PRESENT_ON_SELF_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        // One sentence only, as the counted gate requires for the same reason: a text that goes on
        // to say something further is a shape this gate cannot see the whole of.
        if (ActionResolverChoose.sentenceBreakOutsideQuotes(m.group("inner").trim()) >= 0) return null;
        String counter = m.group("counter").trim();
        Consumer<GameContext> inner = parse(m.group("inner").trim(), source, xValue);
        if (inner == null) return null;
        return ctx -> {
            int held = ctx.lastKnownCounters(source, counter);
            if (held <= 0) {
                ctx.logEntry("Effect: no " + counter + " Counter on " + source.name() + " — skipped");
                return;
            }
            ctx.logEntry("Effect: " + held + " " + counter + " Counter(s) on " + source.name());
            inner.accept(ctx);
        };
    }

    /**
     * Parses Omega 14-117L's "if there is no [X] Counter placed on [Self], [effect]. If N or more
     * [X] Counters are placed on [Self], [effect] instead." — the two-branch form of
     * {@link #tryParseCountersOnSelfGate}, and the corpus's only printing of it.
     *
     * <p>Each branch's effect goes back through {@code parse()}, so the gate adds no understanding
     * of what the branches do: Omega's are the ordinary place-counters, deal-player-damage and
     * remove-all-counters parsers. Both must resolve or neither is claimed — a gate that fired only
     * its reachable half is what this ability was already doing.
     */
    static Consumer<GameContext> tryParseCounterAbsentElsePresentGate(String text, CardData source, int xValue) {
        if (source == null) return null;
        Matcher m = COUNTER_ABSENT_ELSE_PRESENT_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        String counter = m.group("counter").trim();
        if (!counter.equalsIgnoreCase(m.group("counter2").trim()))       return null;
        if (!source.name().equalsIgnoreCase(m.group("name").trim()))     return null;
        if (!source.name().equalsIgnoreCase(m.group("name2").trim()))    return null;

        Consumer<GameContext> absent  = parse(m.group("absent").trim(), source, xValue);
        Consumer<GameContext> present = parseAndJoinedClauses(m.group("present").trim(), source, xValue);
        if (absent == null || present == null) return null;
        int required = Integer.parseInt(m.group("count"));
        return ctx -> {
            int held = ctx.getCounters(source, counter);
            if (held <= 0) {
                ctx.logEntry("Effect: no " + counter + " Counter on " + source.name());
                absent.accept(ctx);
            } else if (held >= required) {
                ctx.logEntry("Effect: " + held + " " + counter + " Counter(s) on " + source.name());
                present.accept(ctx);
            }
        };
    }
    /**
     * Parses an "&lt;effect&gt; and &lt;effect&gt;" run into one consumer that performs both in
     * order, or {@code null} when any clause is unreadable.
     *
     * <p>A clause run cannot be handed to {@code parse()} whole. Every parser below matches with
     * {@code find()}, so one of them locates its own clause inside the run and claims the sentence
     * while silently dropping the rest — "Omega deals your opponent 1 point of damage and remove
     * all Weapon Counters from Omega" parses, today, as nothing but the counter removal. A
     * whole-text answer is therefore not evidence the whole text was understood, which is why
     * there is no fall back to one when a split fails.
     *
     * <p>Text with no " and " in it is a single clause and goes straight to {@code parse()}. Where
     * there is one, the first split whose halves both resolve wins; a run that cannot be divided
     * that way is left unread.
     */
    private static final Pattern AND_JOINER = Pattern.compile("(?i)\\s+and\\s+");

    private static Consumer<GameContext> parseAndJoinedClauses(String text, CardData source, int xValue) {
        Matcher and = AND_JOINER.matcher(text);
        boolean joined = false;
        while (and.find()) {
            joined = true;
            Consumer<GameContext> head = parse(text.substring(0, and.start()).trim() + ".", source, xValue);
            if (head == null) continue;
            Consumer<GameContext> tail = parseAndJoinedClauses(text.substring(and.end()).trim(), source, xValue);
            if (tail == null) continue;
            return ctx -> { head.accept(ctx); tail.accept(ctx); };
        }
        // A run that says "and" but cannot be divided into clauses that both resolve is left
        // unread. Falling back to parse() on the whole run here would reinstate exactly the
        // partial-claim this method exists to avoid.
        if (joined) return null;
        return parse(text.endsWith(".") ? text : text + ".", source, xValue);
    }

    static Consumer<GameContext> tryParseNamedJobReference(String text, CardData source, int xValue) {
        if (source == null) return null;
        if (!NAMED_JOB_REFERENCE.matcher(text).find()) return null;
        if (NAMES_A_JOB_ITSELF.matcher(text).find()) return null;
        if (parse(namedJobText(text, PLACEHOLDER_JOB), source, xValue) == null) return null;
        return ctx -> {
            String job = ctx.namedJob(source);
            if (job == null || job.isBlank()) {
                ctx.logEntry("Effect: " + source.name() + " has named no Job — nothing to choose");
                return;
            }
            Consumer<GameContext> inner = parse(namedJobText(text, job), source, xValue);
            if (inner == null) {
                ctx.logEntry("[ActionResolver] Named Job effect not yet implemented: " + text);
                return;
            }
            ctx.logEntry("Effect: the named Job is " + job);
            inner.accept(ctx);
        };
    }

    static Consumer<GameContext> tryParseNameJobAndElementSelfGainsPermanent(String text, CardData source) {
        if (source == null) return null;
        Matcher m = NAME_JOB_AND_ELEMENT_SELF_GAINS_PERMANENT.matcher(text);
        if (!m.find()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        java.util.Set<String> excluded = parseExcludeElements(m.group("exclude"));
        return ctx -> {
            ctx.logEntry("Effect: Name 1 Job and 1 Element — " + source.name() + " gains both permanently");
            String[] choice = ctx.selectElementAndJob("Name 1 Job and 1 Element (" + source.name() + " gains both):", excluded);
            if (choice == null || choice[0] == null || choice[1] == null) return;
            ctx.gainElementPermanently(source, choice[0]);
            ctx.addCardJobPermanently(source, choice[1]);
        };
    }
    static Consumer<GameContext> tryParseChooseCounterScaleCharsActivate(String text, int xValue) {
        Matcher m = CHOOSE_COUNTER_SCALE_CHARS_ACTIVATE.matcher(text);
        if (!m.find()) return null;
        final int    count       = xValue;
        final String counterName = m.group("counterName").trim();
        return ctx -> {
            if (count <= 0) {
                ctx.logEntry("Effect: " + counterName + " Counter choose/activate — 0 counters, nothing to do");
                return;
            }
            ctx.logEntry("Effect: Choose up to " + count + " Characters (" + counterName + " Counters) — Activate");
            List<ForwardTarget> ts = selectTargets(ctx, count, true,
                    false, true, null, null, null, false, false,
                    -1, null, -1, null,
                    true, true, true, null, null, null, null, false, null, false);
            sortedByIdxDesc(ts, true) .forEach(t -> ctx.activateTarget(t));
            sortedByIdxDesc(ts, false).forEach(t -> ctx.activateTarget(t));
        };
    }
    static Consumer<GameContext> tryParseRemoveAllCounters(String text, CardData source) {
        Matcher m = REMOVE_ALL_COUNTERS.matcher(text);
        if (!m.find()) return null;
        String name   = m.group("name").trim();
        String target = m.group("target").trim();
        // Only handle self-removal (target matches the source card's name)
        if (source == null || !source.name().equalsIgnoreCase(target)) return null;
        return ctx -> {
            int current = ctx.getCounters(source, name);
            if (current <= 0) {
                ctx.logEntry("Effect: Remove all " + name + " Counters from " + source.name() + " — none present");
                return;
            }
            ctx.removeCounters(source, name, current);
        };
    }
    /**
     * Parses "[you may] remove any number of [Name] Counters from [Self]. When you do so, choose
     * up to the same number of [noun] as the [Name] Counters you removed. [effect]" — 20-008H
     * Kefka's end-of-turn burn, which spends the Magic Counters his enter-the-field ability banked.
     *
     * <p>Resolved by rewriting the payoff with the count the removal actually produced and handing
     * that to {@code parse()}: "choose up to 2 Forwards. Deal them 9000 damage." is a sentence the
     * choose chain already reads in full — target selection, the "up to" ceiling, and every noun
     * the payoff can name. Restating that here would be a second copy of it to keep in step.
     *
     * <p>Both halves are parsed together because the second cannot stand alone: "the same number"
     * is a quantity that exists only inside one resolution, so
     * {@code ActionResolver.tryParseWhenYouDoSoSequence}'s independent halves cannot express it.
     * <b>Must precede that parser in every dispatch chain</b> — today it declines this text for want
     * of a parseable followup, but a later wiring of the payoff sentence on its own would let it
     * claim Kefka and split the count away from the removal that sets it.
     *
     * <p>The template is proved at parse time against a plural and a singular count, so an ability
     * whose payoff this engine could not actually resolve is reported unparsed rather than wired
     * and silently doing nothing on the turn it fires.
     *
     * <p>Declines a text naming a card other than the one printing it: the counters come off the
     * printing card, and no corpus wording takes them off another.
     */
    static Consumer<GameContext> tryParseRemoveAnyCountersThenChooseSameNumber(String text, CardData source) {
        if (source == null) return null;
        Matcher m = REMOVE_ANY_COUNTERS_THEN_CHOOSE_SAME_NUMBER.matcher(text.trim());
        if (!m.matches()) return null;

        String counter = m.group("counter").trim();
        if (!m.group("counter2").trim().equalsIgnoreCase(counter)) return null;
        if (!m.group("card").trim().equalsIgnoreCase(source.name())
                && !isSelfReference(m.group("card").trim())) return null;

        String noun = m.group("noun").trim();
        String tail = m.group("tail").trim();
        boolean when = m.group("when") != null;
        // Proved for both a plural and a singular count: the payoff's verb agreement is printed for
        // the plural ("Deal them"), and a one-counter turn has to resolve too.
        if (parse(payoffText(2, noun, tail), source) == null) return null;
        if (parse(payoffText(1, noun, tail), source) == null) return null;

        return ctx -> {
            int held = ctx.getCounters(source, counter);
            if (held <= 0) {
                ctx.logEntry(source.name() + " has no " + counter + " Counter to remove");
                ctx.markEffectFizzled();
                return;
            }
            ctx.adviseNumber(ctx.aiOpposingWorthHarming(payoffText(1, noun, tail), source));
            int take = ctx.selectNumber(0, held,
                    "Remove how many " + counter + " Counters from " + source.name() + "?");
            if (take <= 0) {
                ctx.logEntry(source.name() + " — no " + counter + " Counter removed");
                ctx.markEffectFizzled();
                return;
            }
            ctx.removeCounters(source, counter, take);
            ctx.logEntry(source.name() + " — removed " + take + " " + counter + " Counter(s); "
                    + "choose up to " + take + " " + noun);
            String sized = payoffText(take, noun, tail);
            Consumer<GameContext> payoff = parse(sized, source);
            if (payoff != null) afterPaying(when, source, sized, 0, payoff).accept(ctx);
        };
    }

    /** The payoff sentence of {@link #tryParseRemoveAnyCountersThenChooseSameNumber} for a count. */
    private static String payoffText(int count, String noun, String tail) {
        return "choose up to " + count + " " + noun + ". " + tail;
    }

    /**
     * One Break Zone removal's filters, as {@link #tryParseRemoveFromBreakZoneFromGame} reads them
     * off the captured filter phrase. {@code null} for a phrase this engine cannot express.
     */
    private record BzRemovalFilters(String element, int costVal, String costCmp,
            boolean forwards, boolean backups, boolean monsters, boolean summons,
            String job, String cardName, String category, PickGate gate) {}

    /** The elements a card can print, as the filter phrases spell them. */
    private static final String BZ_ELEMENTS = "Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark";

    /**
     * Takes the filter phrase of a Break Zone removal apart — "Job Warring Triad with different
     * names", "Characters of cost 5 or more", "Category MBM Characters", "Fire cards".
     *
     * <p>Read from the outside in: the riders ("with different names", "of cost N or more") are
     * lifted off first because they can sit either side of the noun, then the trailing card type,
     * then a leading element, and whatever is left has to be a single {@code Job}/{@code Category}/
     * {@code Card Name} filter or nothing at all. Anything else is declined rather than dropped —
     * a removal that quietly ignores half its filter takes cards the card text protects.
     *
     * @return the filters, or {@code null} when the phrase is not one this engine can honour
     */
    private static BzRemovalFilters parseBzRemovalFilters(String raw) {
        String f = raw == null ? "" : raw.trim();
        // One half of an "and/or" phrase reaches here already split, so neither marker should
        // still be present. A phrase that carries one anyway is a shape the splitter did not
        // recognise, and is declined whole rather than half-honoured — a removal that quietly
        // ignores part of its filter takes cards the card text protects.
        if (f.toLowerCase(Locale.ROOT).contains("and/or")
                || f.toLowerCase(Locale.ROOT).contains("break zone")) return null;

        PickGate gate = PickGate.ANY;
        Matcher names = Pattern.compile("(?i),?\\s*with\\s+different\\s+names\\b").matcher(f);
        if (names.find()) { gate = PickGate.DISTINCT_NAMES; f = names.replaceFirst(" ").trim(); }
        Matcher elems = Pattern.compile("(?i),?\\s*each\\s+of\\s+a\\s+different\\s+Element\\b").matcher(f);
        if (elems.find()) {
            if (gate != PickGate.ANY) return null;   // no printing carries both riders
            gate = PickGate.DISTINCT_ELEMENTS;
            f = elems.replaceFirst(" ").trim();
        }
        Matcher costs = Pattern.compile("(?i),?\\s*each\\s+of\\s+a\\s+different\\s+cost\\b").matcher(f);
        if (costs.find()) {
            if (gate != PickGate.ANY) return null;
            gate = PickGate.DISTINCT_COSTS;
            f = costs.replaceFirst(" ").trim();
        }

        int costVal = -1; String costCmp = null;
        Matcher cost = Pattern.compile("(?i),?\\s*of\\s+cost\\s+(?<cost>\\d+)(?:\\s+or\\s+(?<cmp>more|less))?\\b")
                .matcher(f);
        if (cost.find()) {
            costVal = Integer.parseInt(cost.group("cost"));
            costCmp = cost.group("cmp") != null ? cost.group("cmp").toLowerCase(Locale.ROOT) : null;
            f = cost.replaceFirst(" ").trim();
        }
        f = f.replaceAll("\\s{2,}", " ").replaceAll("[,\\s]+$", "").trim();

        boolean forwards = false, backups = false, monsters = false, summons = false;
        Matcher type = Pattern.compile("(?i)\\s*(?<type>Forwards?|Backups?|Monsters?|Summons?|Characters?|cards?)$")
                .matcher(f);
        boolean sawType = type.find();
        if (sawType) {
            switch (type.group("type").toLowerCase(Locale.ROOT).replaceAll("s$", "")) {
                case "forward"   -> forwards = true;
                case "backup"    -> backups  = true;
                case "monster"   -> monsters = true;
                case "summon"    -> summons  = true;
                // A Character is a Forward, a Backup or a Monster; a card is any of those or a Summon.
                case "character" -> { forwards = true; backups = true; monsters = true; }
                case "card"      -> { forwards = true; backups = true; monsters = true; summons = true; }
                default          -> { return null; }
            }
            f = f.substring(0, type.start()).trim();
        }

        String element = null;
        Matcher el = Pattern.compile("(?i)^(?<el>" + BZ_ELEMENTS + ")\\b").matcher(f);
        if (el.find()) { element = el.group("el"); f = f.substring(el.end()).trim(); }

        String job = null, cardName = null, category = null;
        if (!f.isEmpty()) {
            Matcher jm = Pattern.compile("(?i)^Job\\s+(?<job>.+)$").matcher(f);
            Matcher cm = Pattern.compile("(?i)^Category\\s+(?<cat>.+)$").matcher(f);
            Matcher nm = Pattern.compile("(?i)^Card\\s+Name\\s+(?<name>.+)$").matcher(f);
            if (nm.matches())      cardName = nm.group("name").trim();
            else if (jm.matches()) job      = jm.group("job").trim();
            else if (cm.matches()) category = cm.group("cat").trim();
            else return null;   // an unrecognised filter, not an unfiltered removal
        }
        // No noun at all ("remove 3 Job Captain") means every card type the filter admits.
        if (!sawType) { forwards = true; backups = true; monsters = true; summons = true; }
        return new BzRemovalFilters(element, costVal, costCmp,
                forwards, backups, monsters, summons, job, cardName, category, gate);
    }

    /**
     * Parses "[you may] remove [N] [filters] in your Break Zone from the game" and the payoff that
     * can trail it — 20-008H Kefka's "Then, place 1 Magic Counter on Kefka for each card you
     * removed due to this ability."
     *
     * <p>Until this existed the whole family fell through to
     * {@code ActionResolver.tryParseRemoveNamedFromGame}, whose lazy name group happily read
     * "up to 3 Job Warring Triad with different names in your Break Zone" as a card name. That
     * parser searches the <em>field</em> for a literal name, so every one of these removed nothing
     * and logged a warning, and any "Then, …" or "When you do so, …" payoff hanging off the
     * sentence was paid out for free.
     *
     * <p><b>Must precede {@code tryParseRemoveNamedFromGame} in every dispatch chain</b>, for that
     * reason. It must also <b>follow {@code tryParseRemoveAllOppBzFromGame}</b>: "remove all the
     * cards in your opponent's Break Zone from the game" is that parser's, and this one would
     * otherwise claim it and route a whole-zone wipe through a selection dialog.
     *
     * <p>The counter payoff is read here rather than left to the generic "Then, …" chaining because
     * its multiplier is how many cards <em>this</em> removal put out of the game — see
     * {@link ActionResolverPatterns#THEN_PLACE_COUNTERS_PER_CARD_REMOVED}. Any other trailing
     * sentence still goes to {@code appendThenClause}, and a trailing sentence that cannot be
     * parsed declines the whole ability rather than silently dropping half of it.
     */
    /**
     * Splits the filter phrase of an "and/or" removal into its two descriptions — "Fire cards in
     * your Break Zone and/or Category VII cards" into "Fire cards" and "Category VII cards".
     *
     * <p>The zone words sit <em>inside</em> the captured phrase because
     * {@link ActionResolverPatterns#REMOVE_FROM_BREAK_ZONE_FROM_GAME} anchors on the last of them,
     * so the first half carries its own "in your Break Zone" and the second does not.
     */
    private static final Pattern BZ_REMOVAL_AND_OR = Pattern.compile(
        // The zone words after the first half are optional: 12-112L Selh'teus prints "Fire Forwards
        // and/or Ice Forwards in your Break Zone", naming the zone once, after both.
        "(?i)^(?<a>.+?)(?:\\s+in\\s+(?:your|the)\\s+Break\\s+Zone)?\\s+and/or\\s+(?<b>.+)$");

    /** One description of a removal (or one half of an "and/or" one), as the Break Zone eligibility builder wants it. */
    private static TargetSpec bzUnionSpec(BzRemovalFilters f, int maxCount, boolean upTo,
            boolean opponentZone, boolean bothZones) {
        return new TargetSpec(maxCount, upTo, false, false, null, f.element(),
                f.costVal(), f.costCmp(), -1, null,
                f.forwards(), f.backups(), f.monsters(),
                f.job(), f.cardName(), f.category(), null, f.summons(), null, false,
                "break", opponentZone, bothZones);
    }

    /**
     * "if you don't remove N [filters] from your Break Zone from the game, [consequence]" — 19-002L
     * Ace. The removal is the price that averts the consequence, so the player is asked only when
     * the Break Zone can pay it in full; otherwise, or on a refusal, the consequence applies.
     */
    static Consumer<GameContext> tryParseIfNotRemoveFromBzOrElse(String text, CardData source) {
        Matcher m = IF_NOT_REMOVE_FROM_BZ_OR_ELSE.matcher(text.trim());
        if (!m.matches()) return null;
        String removalText = m.group("removal").trim();
        Consumer<GameContext> removal     = tryParseBzRemovalPrice(removalText);
        Consumer<GameContext> consequence = parse(m.group("consequence").trim(), source);
        if (removal == null || consequence == null) return null;
        String price = removalText.substring(0, 1).toUpperCase(Locale.ROOT) + removalText.substring(1);
        return ctx -> {
            if (bzRemovalPriceUnpayable(removalText, ctx)) {
                ctx.logEntry("Effect: the Break Zone cannot pay — cannot " + removalText);
            } else if (ctx.promptPayToAvert(price + "? If you don't: " + m.group("consequence").trim())) {
                // The price form marks the effect fizzled when it takes nothing, and a payment
                // that did not happen has not averted anything.
                ctx.resetEffectProgress();
                removal.accept(ctx);
                if (ctx.effectMadeProgress()) return;
            } else {
                ctx.logEntry("Effect: declined to " + removalText);
            }
            consequence.accept(ctx);
        };
    }

    /**
     * One Break Zone removal as {@link #planBzRemoval} read it: the count, the removal (writing how
     * many went into the holder it is given), how many a legal selection could take right now, and
     * where the removal sentence ends in the text.
     */
    private record BzRemovalPlan(int maxCount, boolean upTo, int end,
            Function<int[], Consumer<GameContext>> removal, ToIntFunction<GameContext> capacity) {
        /** A fixed count — "remove 3 …" — rather than "up to", "all" or "any number of". */
        boolean exact() { return !upTo && maxCount != Integer.MAX_VALUE; }
    }

    /**
     * Reads the removal sentence at the start of {@code trimmed}; {@code null} when it is not one,
     * or names a filter this engine cannot honour.
     */
    private static BzRemovalPlan planBzRemoval(String trimmed) {
        Matcher m = REMOVE_FROM_BREAK_ZONE_FROM_GAME.matcher(trimmed);
        if (!m.lookingAt()) return null;

        // "remove N <A> in your Break Zone and/or <B> in your Break Zone from the game" — one
        // selection over two pools with a shared count (29-005L Cloud, 23-117L Chaos). Read first,
        // because the single-filter parser below declines the joined phrase outright: its element,
        // Job and Category filters are a conjunction, so honouring the phrase through it would ask
        // for cards answering *both* descriptions, a strictly smaller pool.
        BzRemovalFilters unionA = null, unionB = null;
        Matcher split = BZ_REMOVAL_AND_OR.matcher(m.group("filters").trim());
        if (split.matches()) {
            unionA = parseBzRemovalFilters(split.group("a"));
            unionB = parseBzRemovalFilters(split.group("b"));
            if (unionA == null || unionB == null) return null;   // half-read is not read
            // Neither half may carry a selection rider: the gate binds a selection, and this one
            // spans two pools. No printing states one here.
            if (unionA.gate() != PickGate.ANY || unionB.gate() != PickGate.ANY) return null;
        }

        // A rider printed after the zone joins the filter phrase, where the filter reader lifts it.
        String filters = m.group("filters") + (m.group("rider") != null ? ", " + m.group("rider") : "");
        if (unionA != null && m.group("rider") != null) return null;   // a gate cannot span two pools
        BzRemovalFilters f = unionA != null ? null : parseBzRemovalFilters(filters);
        if (f == null && unionA == null) return null;

        String qty = m.group("qty") == null ? "" : m.group("qty").toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        final int maxCount;
        final boolean upTo;
        if (qty.startsWith("all"))                { maxCount = Integer.MAX_VALUE; upTo = false; }
        else if (qty.startsWith("any number of")) { maxCount = Integer.MAX_VALUE; upTo = true;  }
        else if (qty.startsWith("up to"))         { maxCount = Integer.parseInt(qty.replaceAll("\\D+", "")); upTo = true; }
        else if (!qty.isEmpty())                  { maxCount = Integer.parseInt(qty); upTo = false; }
        else                                      { maxCount = 1; upTo = false; }

        String zone = m.group("zone").toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        boolean opponentZone = zone.startsWith("your opponent");
        boolean bothZones    = zone.startsWith("each player") || zone.startsWith("either player");

        if (unionA != null) {
            TargetSpec specA = bzUnionSpec(unionA, maxCount, upTo, opponentZone, bothZones);
            TargetSpec specB = bzUnionSpec(unionB, maxCount, upTo, opponentZone, bothZones);
            String label = "Choose " + (upTo ? "up to " : "") + maxCount + " card(s) in "
                    + (opponentZone ? "opponent's" : "your") + " Break Zone to remove from the game ("
                    + split.group("a").trim() + " and/or " + split.group("b").trim() + ")";
            return new BzRemovalPlan(maxCount, upTo, m.end(),
                    removed -> ctx -> removed[0] = ctx.removeCardsFromBreakZoneFromGameEitherSpec(
                            specA, specB, maxCount, upTo, label),
                    ctx -> ctx.breakZoneRemovalCapacity(specA, specB, maxCount, PickGate.ANY));
        }
        TargetSpec spec = bzUnionSpec(f, maxCount, upTo, opponentZone, bothZones);
        return new BzRemovalPlan(maxCount, upTo, m.end(),
                removed -> ctx -> removed[0] = ctx.removeCardsFromBreakZoneFromGame(
                        maxCount, upTo, opponentZone, bothZones, f.element(), f.costVal(), f.costCmp(),
                        f.forwards(), f.backups(), f.monsters(), f.summons(),
                        f.job(), f.cardName(), f.category(), f.gate()),
                ctx -> ctx.breakZoneRemovalCapacity(spec, null, maxCount, f.gate()));
    }

    /**
     * The price of "When/If you do so": "remove N [filters] in your Break Zone from the game" and
     * nothing after it — 28-097H Vaan, 27-101L Sin, 23-117L Chaos and the rest. All N or nothing:
     * when a legal selection cannot take N, nothing is removed and the effect is marked fizzled, so
     * the payoff does not run and no card is spent on it. {@code null} for any other text.
     */
    static Consumer<GameContext> tryParseBzRemovalPrice(String text) {
        String trimmed = text.trim();
        BzRemovalPlan p = planBzRemoval(trimmed);
        if (p == null || !p.exact() || p.end() != trimmed.length()) return null;
        int[] removed = new int[1];
        Consumer<GameContext> take = p.removal().apply(removed);
        return ctx -> {
            int can = p.capacity().applyAsInt(ctx);
            if (can < p.maxCount()) {
                ctx.logEntry("Effect: only " + can + " of " + p.maxCount() + " can be removed — cannot pay: " + trimmed);
                ctx.markEffectFizzled();
                return;
            }
            take.accept(ctx);
            if (removed[0] < p.maxCount()) ctx.markEffectFizzled();
        };
    }

    /**
     * Whether {@code text} is a {@link #tryParseBzRemovalPrice} price that {@code ctx}'s player
     * cannot pay now — asked before an optional trigger is offered, so a player is not asked about
     * a price the resolution would refuse.
     */
    static boolean bzRemovalPriceUnpayable(String text, GameContext ctx) {
        String trimmed = text.trim();
        BzRemovalPlan p = planBzRemoval(trimmed);
        return p != null && p.exact() && p.end() == trimmed.length()
                && p.capacity().applyAsInt(ctx) < p.maxCount();
    }

    static Consumer<GameContext> tryParseRemoveFromBreakZoneFromGame(String text, CardData source) {
        String trimmed = text.trim();
        BzRemovalPlan plan = planBzRemoval(trimmed);
        if (plan == null) return null;
        int maxCount = plan.maxCount();

        // Shared between the removal and the payoff that reads it. A single-element holder rather
        // than a field: the parsed Consumer is a long-lived singleton the engine reuses, so the
        // count has to be written and read inside one resolution.
        int[] removed = new int[1];
        Consumer<GameContext> remove = plan.removal().apply(removed);
        // A counted removal that comes up short has not been done: "remove 3 … When you do so"
        // pays out only for all 3. Only the "if/when you do so" gates read the flag, so a
        // standalone removal still takes what there is. (Those gates read the price form above,
        // which refuses a short removal outright; this covers every other reader.)
        final Consumer<GameContext> base = !plan.exact() ? remove : remove.andThen(ctx -> {
            if (removed[0] < maxCount) ctx.markEffectFizzled();
        });

        String tail = trimmed.substring(plan.end()).trim();
        if (tail.isEmpty()) return base;


        Matcher payoff = THEN_PLACE_COUNTERS_PER_CARD_REMOVED.matcher(tail);
        if (payoff.matches()) {
            if (source == null) return null;
            String onCard = payoff.group("oncard").trim();
            if (!onCard.equalsIgnoreCase(source.name()) && !isSelfReference(onCard)) return null;
            int    per     = Integer.parseInt(payoff.group("amount"));
            String counter = payoff.group("counter").trim();
            return base.andThen(ctx -> {
                int total = per * removed[0];
                if (total <= 0) {
                    ctx.logEntry("Effect: no cards removed — no " + counter + " Counter placed on "
                            + source.name());
                    return;
                }
                ctx.logEntry("Effect: Place " + total + " " + counter + " Counter(s) on "
                        + source.name() + " (" + per + " per card removed, " + removed[0] + " removed)");
                ctx.placeCounters(source, counter, total);
            });
        }
        // "If N [or more] cards are removed from the game by this effect, [effect]" — Ingrid
        // 18-088R. The number it asks about is the one `removed` is holding, which is the whole
        // reason this payoff belongs to this parser rather than to a sentence after it: split off,
        // the tail is a bare "draw 1 card" that the chain claims on its own and runs whatever the
        // removal took. Before this it fell to parse()'s compound-sentence fallback, which ran the
        // removal and dropped the condition and the draw together.
        Matcher counted = IF_N_REMOVED_BY_THIS_EFFECT.matcher(tail);
        if (counted.matches()) {
            // Only a threshold on cards can be answered. The primitive reports how many cards it
            // took and not what they were, so Irvine 21-081L's count of Characters is declined
            // rather than answered with a number that is not the one he asks for.
            if (!counted.group("noun").toLowerCase(Locale.ROOT).startsWith("card")) return null;
            int     required = Integer.parseInt(counted.group("count"));
            boolean orMore   = counted.group("ormore") != null;
            Consumer<GameContext> bonus = parse(counted.group("effect").trim(), source);
            if (bonus == null) return null;
            return base.andThen(ctx -> {
                if (orMore ? removed[0] < required : removed[0] != required) {
                    ctx.logEntry("Effect: " + removed[0] + " card(s) removed, " + required
                            + (orMore ? " or more" : "") + " needed — skipped");
                    return;
                }
                ctx.logEntry("Effect: " + removed[0] + " card(s) removed by this effect");
                bonus.accept(ctx);
            });
        }
        // "When you removed N or more cards, choose the same number of <type> as the cards you
        // removed this way. <action>. [further sentences]" — 21-023L Ultimecia. Here for the same
        // reason as the two payoffs above: the selection is sized by what this removal took, and
        // `removed` is the only thing holding that number.
        Matcher sameNumber = WHEN_REMOVED_CHOOSE_SAME_NUMBER.matcher(tail);
        if (sameNumber.matches()) {
            int    threshold  = Integer.parseInt(sameNumber.group("threshold"));
            String typeRaw    = sameNumber.group("type").trim();
            String actionText = sameNumber.group("action").trim();
            String restText   = sameNumber.group("rest").trim();

            BiConsumer<GameContext, List<ForwardTarget>> action = parseTargetAction(actionText, 0);
            // Every part understood before any is claimed. A readable selection over an
            // unreadable verb would choose targets and do nothing to them, which reports as
            // working and is not — and a trailing sentence nobody can read is exactly what the
            // guard below declines the ability for.
            Consumer<GameContext> rest = restText.isEmpty() ? null : parse(restText, source);
            if (action == null || (!restText.isEmpty() && rest == null)) return null;

            String tLc = typeRaw.toLowerCase(Locale.ROOT);
            final boolean inclFwd = tLc.startsWith("forward") || tLc.startsWith("character");
            final boolean inclBkp = tLc.startsWith("backup")  || tLc.startsWith("character");
            final boolean inclMon = tLc.startsWith("monster") || tLc.startsWith("character");
            final Consumer<GameContext> after = rest;
            Consumer<GameContext> advised = ctx -> ctx.setAiMostPicks(ctx.aiOpposingWorthHarming("choose 1 " + typeRaw.replaceFirst("(?i)s$", "")
                    + ". " + actionText.replaceAll("(?i)\\bthem\\b", "it"), source));
            return advised.andThen(base).andThen(ctx -> {
                if (removed[0] < threshold) {
                    ctx.logEntry("Effect: " + removed[0] + " card(s) removed, " + threshold
                            + " or more needed — selection skipped");
                    return;
                }
                // A delayed auto ability, as a "When you do so" is, with the count written in: it goes on
                // the Stack and chooses as it does.
                int count = removed[0];
                String payoffText = "choose " + count + " " + typeRaw + ". " + actionText
                        + (restText.isEmpty() ? "" : " " + restText);
                ctx.triggerWhenYouDoSo(source, payoffText, 0, c -> {
                    c.logEntry("Effect: Choose " + count + " " + typeRaw
                            + " (as many as were removed) — " + actionText);
                    List<ForwardTarget> ts = selectTargets(c, count, false,
                            false, false, null, null, null, false, false,
                            -1, null, -1, null, inclFwd, inclBkp, inclMon,
                            null, null, null, null, false, null, false);
                    action.accept(c, ts);
                    if (after != null) after.accept(c);
                });
            });
        }
        // "When you do so, choose 1 Forward of cost equal to or less than the number of Elements
        // among removed cards. Break it." — 18-074L Gilgamesh. Sized like Exdeath's below, but by
        // what was removed rather than how many: the removal reports only a count, so the
        // controller's removed-from-game zone is compared by identity before and after it.
        Matcher sizedByElements = REMOVED_COUNT_COST_TAIL.matcher(tail);
        if (sizedByElements.matches()
                && COST_UP_TO_NUMBER_OF_ELEMENTS_REMOVED.matcher(sizedByElements.group("effect")).find()) {
            String effect = sizedByElements.group("effect").trim();
            boolean whenDoSo = sizedByElements.group("when") != null;
            if (parse(COST_UP_TO_NUMBER_OF_ELEMENTS_REMOVED.matcher(effect).replaceAll("cost 1 or less"), source) == null)
                return null;
            final Consumer<GameContext> removal = base;
            return ctx -> {
                Set<CardData> before = Collections.newSetFromMap(new IdentityHashMap<>());
                before.addAll(ctx.ownRemovedFromGame());
                removal.accept(ctx);
                if (whenDoSo && removed[0] == 0) return;   // removing nothing is not doing so
                Set<String> elements = new LinkedHashSet<>();
                for (CardData c : ctx.ownRemovedFromGame())
                    if (!before.contains(c))
                        for (String e : c.elements())
                            if (!e.isBlank()) elements.add(e.trim());
                ctx.logEntry("Effect: " + elements.size() + " Element(s) among removed cards " + elements);
                String sizedText = COST_UP_TO_NUMBER_OF_ELEMENTS_REMOVED.matcher(effect)
                        .replaceAll("cost " + elements.size() + " or less");
                Consumer<GameContext> sizedPayoff = parse(sizedText, source);
                if (sizedPayoff != null)
                    afterPaying(whenDoSo, source, sizedText, 0, sizedPayoff).accept(ctx);
            };
        }
        // "When you do so, / Then, … of cost equal to or less than the number of cards you
        // removed …" — 12-076R Exdeath and 12-112L Selh'teus. The ceiling is written in as a plain
        // "cost N or less" once the removal has said what N is, and the sentence is then read like
        // any other. Checked at parse time with N = 1, so an unreadable payoff declines here.
        Matcher sized = REMOVED_COUNT_COST_TAIL.matcher(tail);
        if (sized.matches() && COST_UP_TO_NUMBER_REMOVED.matcher(sized.group("effect")).find()) {
            String effect = sized.group("effect").trim();
            boolean whenDoSo = sized.group("when") != null;
            if (parse(COST_UP_TO_NUMBER_REMOVED.matcher(effect).replaceAll("cost 1 or less"), source) == null)
                return null;
            return base.andThen(ctx -> {
                if (whenDoSo && removed[0] == 0) return;   // removing nothing is not doing so
                String sizedText = COST_UP_TO_NUMBER_REMOVED.matcher(effect)
                        .replaceAll("cost " + removed[0] + " or less");
                Consumer<GameContext> sizedPayoff = parse(sizedText, source);
                if (sizedPayoff != null)
                    afterPaying(whenDoSo, source, sizedText, 0, sizedPayoff).accept(ctx);
            });
        }
        // A trailing sentence this parser cannot account for declines the whole ability. Handing it
        // to appendThenClause is not safe here: that helper returns the base unchanged when the
        // tail is not a "Then, …" clause at all, which would drop Sephiroth 11-138S's "or put
        // Sephiroth into the Break Zone" and the "When you do so, …" payoffs that
        // tryParseWhenYouDoSoSequence had already declined for want of a parseable followup.
        if (!TRAILING_THEN_CLAUSE.matcher(tail).matches()) return null;
        return appendThenClause(base, tail, source);
    }

    static Consumer<GameContext> tryParsePlaceCounters(String text, CardData source) {
        Matcher m = PLACE_COUNTERS.matcher(text);
        if (!m.find()) return null;
        int    count      = Integer.parseInt(m.group("count"));
        String name       = m.group("name").trim();
        String target     = m.group("target").trim();
        // Only handle self-placement (target matches the source card's name)
        if (source == null || !source.name().equalsIgnoreCase(target)) return null;
        return ctx -> {
            ctx.logEntry("Effect: Place " + count + " " + name + " Counter(s) on " + source.name());
            ctx.placeCounters(source, name, count);
        };
    }
    /**
     * Parses "Place N [Name] Counter(s) on each Job [X] you control." — 15-011L Palom and 15-119L
     * Porom's end-of-turn tick, which grows every Apprentice Mage on their side and not just
     * themselves.
     *
     * <p>Takes no source: the sweep is defined by the Job filter, so the printing card is included
     * only if it carries the Job, which is exactly what the text says.
     */
    static Consumer<GameContext> tryParsePlaceCountersOnEachJob(String text) {
        Matcher m = PLACE_COUNTERS_ON_EACH_JOB.matcher(text.trim());
        if (!m.matches()) return null;
        int    count = Integer.parseInt(m.group("count"));
        String name  = m.group("name").trim();
        String job   = m.group("job").trim();
        return ctx -> {
            ctx.logEntry("Effect: Place " + count + " " + name + " Counter(s) on each Job " + job + " you control");
            ctx.placeCountersOnOwnJobCards(name, count, job);
        };
    }
    /**
     * Parses "Place N [Name] Counter(s) on [Self] for each [Element] [Category X] [Job Y] [Type]
     * you control." — 12-109L Lenna's Arise Counters per Backup, and 13-067L Leo's Kingdom
     * Counters per Category FFCC Character.
     *
     * <p>Counts through {@code countSelfFieldCards} rather than {@code ownFieldCount}, which is
     * what lets the filters mean anything: the latter takes a card type and nothing else. With
     * every filter absent the two ask the same question, so Lenna counts exactly what she did.
     *
     * <p>Requires the counters to land on the printing card, as the sibling counter parsers here
     * do — every printing names itself, and the pile the ability later spends is its own.
     */
    static Consumer<GameContext> tryParsePlaceCountersForEach(String text, CardData source) {
        Matcher m = PLACE_COUNTERS_FOR_EACH.matcher(text.trim());
        if (!m.matches()) return null;
        int    baseCount  = Integer.parseInt(m.group("count"));
        String name       = m.group("name").trim();
        String target     = m.group("target").trim();
        if (source == null || !source.name().equalsIgnoreCase(target)) return null;
        String typeRaw    = m.group("type");
        String element    = m.group("element");
        String category   = m.group("category");
        String job        = m.group("job") != null ? m.group("job").trim() : null;
        String tgtLower   = typeRaw.toLowerCase();
        boolean inclForwards = tgtLower.startsWith("forward") || tgtLower.startsWith("character");
        boolean inclBackups  = tgtLower.startsWith("backup")  || tgtLower.startsWith("character");
        boolean inclMonsters = tgtLower.startsWith("monster") || tgtLower.startsWith("character");
        String label = (element != null ? element + " " : "")
                + (category != null ? "Category " + category + " " : "")
                + (job != null ? "Job " + job + " " : "") + typeRaw;
        return ctx -> {
            int units = ctx.countSelfFieldCards(inclForwards, inclBackups, inclMonsters,
                    job, null, category, element);
            int total = baseCount * units;
            ctx.logEntry("Effect: Place " + baseCount + " " + name + " Counter(s) per " + label
                    + " you control (" + units + " → " + total + ") on " + source.name());
            if (total > 0) ctx.placeCounters(source, name, total);
        };
    }
    /**
     * Parses "Remove N Warp Counter(s) from [CardName][ for each [filter] you control]" —
     * 21-007L Shadow's end-of-turn thaw, which comes off faster the wider its Category VI board is.
     *
     * <p>The card is required to be the source, as the sibling counter parsers above require it:
     * the printed texts all name the card the ability is on, and a Warp Counter can only be
     * removed from a card in its own controller's Warp zone.
     *
     * <p>Must precede {@code tryParseRemoveNamedFromGame}, whose lazy {@code named} group and
     * {@code find()} otherwise read "Remove <b>1 Warp Counter from Shadow …</b> from the game" out
     * of this sentence and hand that whole string to {@code removeNamedCardFromGame}.
     */
    /**
     * Parses 29-086H Shadow's Main Phase 1 bargain; see
     * {@link ActionResolverPatterns#MAY_REMOVE_WARP_COUNTERS_THEN_NO_CAST_NO_ATTACK}.
     *
     * <p>Offered only when all N counters are there to take. Taking fewer is not what was offered,
     * and the price is for the full removal: "If you do so" does not happen on a partial one.
     */
    static Consumer<GameContext> tryParseMayRemoveWarpCountersThenNoCastNoAttack(String text, CardData source) {
        Matcher m = MAY_REMOVE_WARP_COUNTERS_THEN_NO_CAST_NO_ATTACK.matcher(text.trim());
        if (!m.matches()) return null;
        String name = m.group("name").trim();
        if (source == null || !source.name().equalsIgnoreCase(name)) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            if (ctx.warpCountersOnNamed(name) < count) {
                ctx.logEntry("Effect: fewer than " + count + " Warp Counters on " + name + " — nothing to remove");
                return;
            }
            if (!ctx.promptYouMay("Remove " + count + " Warp Counters from " + name
                    + "? You will not be able to cast cards or attack this turn.")) {
                ctx.logEntry("Effect: " + name + " — declined to remove Warp Counters");
                return;
            }
            ctx.logEntry("Effect: Remove " + count + " Warp Counters from " + name
                    + "; no casting and no Attack Phase this turn");
            ctx.removeWarpCountersFromNamed(name, count);
            ctx.setSelfCannotCastThisTurn();
            ctx.skipOwnAttackPhaseThisTurn();
        };
    }

    static Consumer<GameContext> tryParseRemoveWarpCountersFromNamed(String text, CardData source) {
        Matcher m = REMOVE_WARP_COUNTERS_FROM_NAMED.matcher(text.trim());
        if (!m.matches()) return null;
        String name = m.group("name").trim();
        if (source == null || !source.name().equalsIgnoreCase(name)) return null;

        int    perUnit  = Integer.parseInt(m.group("count"));
        String typeRaw  = m.group("type");
        String element  = m.group("element");
        String category = m.group("category");
        String job      = m.group("job") != null ? m.group("job").trim() : null;

        if (typeRaw == null) {
            // Flat removal, no multiplier.
            return ctx -> {
                ctx.logEntry("Effect: Remove " + perUnit + " Warp Counter(s) from " + name);
                ctx.removeWarpCountersFromNamed(name, perUnit);
            };
        }

        String tgtLower = typeRaw.toLowerCase();
        boolean inclForwards = tgtLower.startsWith("forward")  || tgtLower.startsWith("character");
        boolean inclBackups  = tgtLower.startsWith("backup")   || tgtLower.startsWith("character");
        boolean inclMonsters = tgtLower.startsWith("monster")  || tgtLower.startsWith("character");
        String label = (element != null ? element + " " : "")
                + (category != null ? "Category " + category + " " : "")
                + (job != null ? "Job " + job + " " : "") + typeRaw;

        return ctx -> {
            int units = ctx.countSelfFieldCards(inclForwards, inclBackups, inclMonsters,
                    job, null, category, element);
            int total = perUnit * units;
            ctx.logEntry("Effect: Remove " + perUnit + " Warp Counter(s) per " + label
                    + " you control (" + units + " → " + total + ") from " + name);
            if (total > 0) ctx.removeWarpCountersFromNamed(name, total);
        };
    }
    /**
     * Parses "Activate &lt;cardName&gt;[.]" — activates named card(s) the ability user controls.
     * Handles single plain names ("Activate <cardName>"), "Card Name X" notation, and
     * "Card Name X and Card Name Y [you control]" multi-target form. A plain name that is
     * {@code source}'s own means {@code source} itself.
     */
    static Consumer<GameContext> tryParseActivateNamedCard(String text, CardData source) {
        Matcher m = ACTIVATE_NAMED_CARD.matcher(text);
        if (!m.find()) return null;
        // "activate Johnny and draw 1 card" is two effects, read by tryParseActivateNamedCardAndEffect.
        if (ACTIVATE_NAMED_AND_EFFECT.matcher(m.group("card").trim()).matches()) return null;
        return activateNamedCard(m.group("card"), source);
    }

    /**
     * Parses "activate &lt;cardName&gt; and &lt;effect&gt;" — Johnny 26-109R: "activate Johnny and draw 1
     * card." Both halves must read: an effect that does not leaves the whole sentence unread.
     */
    static Consumer<GameContext> tryParseActivateNamedCardAndEffect(String text, CardData source) {
        Matcher m = ACTIVATE_NAMED_CARD.matcher(text);
        if (!m.lookingAt()) return null;
        Matcher and = ACTIVATE_NAMED_AND_EFFECT.matcher(m.group("card").trim());
        if (!and.matches()) return null;
        Consumer<GameContext> rest = ActionResolver.parse(and.group("rest").trim(), source);
        if (rest == null) return null;
        return activateNamedCard(and.group("card"), source).andThen(rest);
    }

    /**
     * Activates the card(s) {@code target} names: "Johnny", or "Card Name X [and Card Name Y] [you
     * control]". {@code source}'s own plain name is this very card, not another copy of it: each of
     * two Mooties (11-012C) activates herself. A {@code source} found in no slot of its own — the
     * top card of a primed Forward — is looked up by name.
     */
    private static Consumer<GameContext> activateNamedCard(String target, CardData source) {
        String raw = target.trim();
        // Strip optional trailing "you control"
        raw = raw.replaceAll("(?i)\\s+you\\s+control$", "").trim();

        // Build list of card names, handling "Card Name X [and Card Name Y]" form
        List<String> names = new ArrayList<>();
        if (raw.matches("(?i)Card\\s+Name.*")) {
            String[] parts = ACTIVATE_AND_CARD_NAME_SPLIT.split(raw);
            for (String part : parts)
                names.add(part.replaceAll("(?i)^Card\\s+Name\\s+", "").trim());
        } else {
            names.add(raw);
        }
        boolean itself = source != null && raw.equalsIgnoreCase(source.name());

        return ctx -> {
            ctx.logEntry("Effect: Activate " + String.join(", ", names));
            ForwardTarget own = itself ? ctx.fieldSlotOf(source) : null;
            if (own != null) {
                ctx.activateTarget(own);
                return;
            }
            for (String name : names) {
                List<ForwardTarget> ts = ctx.selectCharacters(
                        1, false, false, true, null, null, -1, null, -1, null,
                        true, true, true, null, name, null, null, false, null, false);
                ts.forEach(ctx::activateTarget);
            }
        };
    }

    /**
     * Parses "[Self] also becomes a Forward with N power. (This effect does not end at the end of
     * the turn.)" — the first of the two options the set-12 Monster cycle offers as it enters:
     * 12-006C Ogre, 12-036C Mimic, 12-042C Cactuar, 12-064C Objet d'Art, 12-086C Behemoth and
     * 12-094C Captain, each choosing between becoming a Forward for good and cashing itself in.
     *
     * <p>The permanent twin of {@code tryParseBecomeForwardUntilEot}, and self-named for the same
     * reason every option in that construct is: the sentence is printed inside a quotation with no
     * pronoun in it, so the only card it can mean is the one that printed it.
     *
     * <p>The reminder that makes it permanent is printed <em>outside</em> that quotation, and
     * reaches this parser only because {@link ActionResolver#selectFollowingOptions} appends it to
     * the option it follows. Without that the sentence is indistinguishable from the turn-scoped
     * form, and this parser declines it — which is the right answer to a text that no longer says
     * which of the two it is.
     */
    static Consumer<GameContext> tryParseSelfBecomeForwardPermanently(String text, CardData source) {
        if (source == null) return null;
        Matcher m = SELF_BECOME_FORWARD_PERMANENT.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        // The set-7 cycle names itself twice, once in the guard and once as the subject. Both have
        // to be this card: a guard reading some other card would be a condition this cannot answer.
        String guard = m.group("guard");
        if (guard != null && !guard.trim().equalsIgnoreCase(source.name())) return null;
        final int power = Integer.parseInt(m.group("power"));
        final EnumSet<CardData.Trait> traits = parseTraits(m.group("traits"));
        // Condor's second gate. An unreadable one declines the whole sentence.
        final ControlCondition ctrl;
        if (m.group("ctrl") != null) {
            ctrl = besidesBeingNoForward(m);
            if (ctrl == null) return null;
        } else {
            ctrl = null;
        }
        // The quoted grant must read as an auto ability, or the sentence is declined rather than
        // promoted with its payload dropped.
        final String grant = m.group("grant") != null ? m.group("grant").trim() : null;
        // Or a self damage modifier (7-111R Geosgaeno's "If Geosgaeno receives damage, the damage
        // is reduced by 1000 instead"), granted as a field ability in the wording the damage scan
        // reads.
        final String fieldGrant = grant != null && CardData.parseAutoAbilities(grant).isEmpty()
                ? CardData.canonicalSelfDamageModifier(grant, source.name()) : null;
        if (grant != null && fieldGrant == null && CardData.parseAutoAbilities(grant).isEmpty()) return null;
        return ctx -> {
            if (ctrl != null && !ctx.controlConditionMet(ctrl)) {
                ctx.logEntry("Effect: " + source.name() + " — control condition not met, stays as it is");
                return;
            }
            ctx.logEntry("Effect: " + source.name() + " also becomes a Forward with " + power
                    + " power" + (traits.isEmpty() ? "" : " and " + traitNamesOnly(traits))
                    + (grant != null ? " and \"" + grant + "\"" : "")
                    + " (does not end at end of turn)");
            // Granted only with the promotion: a card that is already a Forward gains nothing
            // twice ("This ability will not trigger if [Self] is a Forward").
            if (ctx.makeSourceForwardPermanently(source, power, traits) && grant != null) {
                if (fieldGrant != null) ctx.grantSelfFieldAbilityPermanently(source, fieldGrant);
                else                    ctx.grantSelfAutoAbilityPermanently(source, grant);
            }
        };
    }

    /**
     * Whether {@code t}, the text of an ability of {@code source}'s, is one that makes it a Forward for
     * good and may trigger now, or {@code null} when it is no such ability or prints no condition: not
     * while {@code source} is a Forward ("if [Self] is not a Forward", 7-070R Zaghnal; "This ability
     * will not trigger if [Self] is a Forward", 30-048R Malebranche), and 7-050R Condor's only with 5
     * or more Backups besides. {@link #tryParseSelfBecomeForwardPermanently} reads the same sentence
     * as it resolves.
     */
    static Boolean becomesForwardConditionHolds(String t, CardData source, GameContext ctx) {
        Matcher m = SELF_BECOME_FORWARD_PERMANENT.matcher(t);
        if (source == null || !m.matches() || !m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        String guard = m.group("guard");
        if (guard == null) {
            Matcher reminder = NO_TRIGGER_WHILE_A_FORWARD.matcher(t);
            if (reminder.find()) guard = reminder.group("name");
        }
        if (guard == null || !guard.trim().equalsIgnoreCase(source.name())) return null;
        if (ctx.isForwardNow(source)) return false;
        if (m.group("ctrl") == null) return true;
        ControlCondition ctrl = besidesBeingNoForward(m);
        return ctrl == null ? null : ctx.controlConditionMet(ctrl);
    }

    /** What {@code m}, a match of {@link ActionResolverPatterns#SELF_BECOME_FORWARD_PERMANENT} with a {@code ctrl}, asks you to control, or {@code null} unread. */
    private static ControlCondition besidesBeingNoForward(Matcher m) {
        return CardData.parseControlCondition(m.group("ctrl").trim().replaceFirst("(?i)^you\\s+control\\s+", ""));
    }

    /**
     * Parses "[Self] (will|does) not activate during your next Active Phase." — the self-imposed
     * cost nine printings attach to an oversized effect. See
     * {@link ActionResolverPatterns#SELF_SKIP_NEXT_ACTIVE_PHASE} for the roster.
     *
     * <p>Self-named and checked by equality against the printing card, which is what makes the
     * effect land on the right copy: two Kains on the board are two cards, and only the one whose
     * ability was used sits out the phase. No corpus wording puts this sentence on anything but the
     * card that prints it, so a text naming another card is declined rather than guessed at.
     */
    static Consumer<GameContext> tryParseSelfSkipNextActivePhase(String text, CardData source) {
        if (source == null) return null;
        Matcher m = SELF_SKIP_NEXT_ACTIVE_PHASE.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> ctx.sourceSkipsNextActivePhase(source);
    }

    /**
     * A bare followup action whose target is the card that fired the trigger, not one the player
     * chooses — 26-032L Charlotte, "When a Character enters your opponent's field, dull it and
     * Freeze it."
     *
     * <p>The action itself is resolved by {@link ActionResolver#parseTargetAction}, the same
     * builder the Choose family uses for its followups; only the target differs. The trigger side
     * supplies it via {@link GameContext#preloadTargets}, exactly as the Remedi-style
     * "enters opponent's field not from hand" watchers already do.
     */
    /**
     * Parses "each player selects up to N active Characters he/she controls (select as many as
     * possible). Dull them and Freeze them." — Cloud of Darkness 10-028L's attack trigger.
     *
     * <p>Symmetric, and it costs its own controller too: Cloud of Darkness attacks and both sides
     * lose the use of two Characters. The parenthetical is what makes the count mandatory, so
     * neither player can decline by selecting none.
     */
    static Consumer<GameContext> tryParseEachPlayerSelectUpToNActiveDullFreeze(String text) {
        Matcher m = EACH_PLAYER_SELECT_UP_TO_N_ACTIVE_DULL_FREEZE.matcher(text);
        if (!m.find()) return null;
        int    count    = Integer.parseInt(m.group("count"));
        String tgtLower = m.group("targets").toLowerCase(java.util.Locale.ROOT);
        boolean inclForwards = tgtLower.startsWith("forward") || tgtLower.startsWith("character");
        boolean inclBackups  = tgtLower.startsWith("backup")  || tgtLower.startsWith("character");
        boolean inclMonsters = tgtLower.startsWith("monster") || tgtLower.startsWith("character");
        return ctx -> {
            ctx.logEntry("Effect: Each player selects up to " + count
                    + " active Character(s) they control — dull and Freeze");
            ctx.eachPlayerSelectUpToNActiveAndDullFreeze(count, inclForwards, inclBackups, inclMonsters);
        };
    }

    /**
     * Parses "Deal it N damage. If the Forward entered play without paying for its CP cost, deal it
     * M damage instead." — Cid (FFBE) 10-052L.
     *
     * <p>Like {@link #tryParseTriggeredTargetAction} it acts on the card the trigger preloaded;
     * unlike it, the amount depends on how that card arrived rather than on the sentence alone.
     */
    static Consumer<GameContext> tryParseTriggeredDamageInsteadIfEnteredUnpaid(String text) {
        Matcher m = TRIGGERED_DAMAGE_INSTEAD_IF_ENTERED_UNPAID.matcher(text.trim());
        if (!m.matches()) return null;
        final int base = Integer.parseInt(m.group("base"));
        final int alt  = Integer.parseInt(m.group("alt"));
        return ctx -> {
            List<ForwardTarget> ts = ctx.consumePreloadedTargets();
            if (ts == null || ts.isEmpty()) {
                ctx.logEntry("Triggered damage: no preloaded target — skipped");
                return;
            }
            boolean unpaid = ctx.triggeringCardEnteredWithoutPayingCost();
            int damage = unpaid ? alt : base;
            ctx.logEntry("Effect: the arriving Forward " + (unpaid ? "paid no CP" : "was cast")
                    + " — dealing it " + damage + " damage");
            for (ForwardTarget t : ts) ctx.damageTarget(t, damage);
        };
    }

    static Consumer<GameContext> tryParseTriggeredTargetAction(String text, int xValue) {
        String t = text.trim();
        if (!TRIGGERED_TARGET_ACTION_BARE.matcher(t).matches()) return null;

        // "That Forward gains ..." and "It gains ..." are one sentence about one card; only the
        // trigger form has to name the type, having no earlier clause to point back at. Rewritten
        // so the followup vocabulary reads it without a demonstrative arm of its own.
        String action_t = TRIGGERED_TARGET_DEMONSTRATIVE_SUBJECT.matcher(t).replaceFirst("It ")
                .replaceFirst("(?i)^deal\\s+that\\s+(?:Forward|Character)\\s+", "Deal it ");
        BiConsumer<GameContext, List<ForwardTarget>> action = parseTargetAction(action_t, xValue);
        if (action == null) return null;

        return ctx -> {
            List<ForwardTarget> ts = ctx.consumePreloadedTargets();
            if (ts == null || ts.isEmpty()) {
                ctx.logEntry("Triggered action: no preloaded target — skipped");
                return;
            }
            ctx.logEntry("Effect: " + t + " (on the triggering card)");
            action.accept(ctx, ts);
        };
    }

    /**
     * "Until the end of the turn, it gains +N power and Haste." as the whole effect of an
     * enters-field watcher — 30-082H Barbara's "When a Job Dragoon Forward or a Card Name Dragoon
     * Forward other than Barbara enters your field, until the end of the turn, it gains +2000 power
     * and Haste." "It" is the Forward that arrived, which {@code AutoAbilityTriggers} puts on the
     * Stack as the entry's target.
     *
     * <p>The sentence is the Choose family's followup wording too, and three printings reach
     * {@link ActionResolver#parse} with it as a choose secondary (see
     * {@link ActionResolverPatterns#PAY_GATED_ENTERING_CARD_GRANT}), where "it" is the card they
     * chose. So it is claimed only when {@code source} prints it as the entire effect of one of its
     * own watchers of another card's arrival — the one position where "it" can mean nothing else.
     */
    static Consumer<GameContext> tryParseWatcherEnteringCardGrant(String text, CardData source) {
        String t = text.trim();
        return isOwnEntersWatcherEffect(t, source) ? tryParsePayGatedEnteringCardGrant(t) : null;
    }

    /**
     * "It gains [+N power][ and] [keywords] until the end of the turn." as the whole effect of
     * {@code source}'s own watcher of another card's arrival — 26-006C Zack, 29-093L Meia. "It" is
     * the Forward that arrived.
     *
     * <p>Reads the arrival back through {@link GameContext#triggeringEnteredForwardTarget} as
     * 14-038H Lugae does. Nothing is granted if the Forward has left.
     */
    static Consumer<GameContext> tryParseWatcherEnteredForwardGrant(String text, CardData source) {
        String t = text.trim();
        if (!isOwnEntersWatcherEffect(t, source)) return null;
        Matcher m = WATCHER_SUBJECT_GRANT_DURATION_LAST.matcher(t);
        if (!m.matches()) return null;
        int boost = m.group("amount") != null ? Integer.parseInt(m.group("amount")) : 0;
        EnumSet<CardData.Trait> traits = parseTraits(m.group("traits"));
        if (boost == 0 && traits.isEmpty()) return null;
        return ctx -> {
            ForwardTarget entered = ctx.triggeringEnteredForwardTarget();
            if (entered == null) {
                ctx.logEntry("Effect: the entering Forward is no longer on the field — no grant");
                return;
            }
            ctx.logEntry("Effect: " + t + " (on the Forward that entered)");
            ctx.boostTarget(entered, boost, traits);
        };
    }

    /**
     * "It gains [+N power][ and] [keywords] until the end of the turn." as the whole effect of
     * {@code source}'s own watcher of another Forward's attack — 1-187S Cloud, 14-120H Tifa, 26-020C
     * Lanista. "It" is the Forward that attacked, which {@code AutoAbilityTriggers} puts on the Stack
     * as the entry's target; nothing is granted if it has left the field by then.
     *
     * <p>Claimed only in that position, as its enters-field sibling
     * {@link #tryParseWatcherEnteredForwardGrant} is: anywhere else the sentence is the Choose
     * family's followup, or the self-grant {@code tryParseStandaloneItPowerBoostUntil} reads.
     */
    static Consumer<GameContext> tryParseWatcherAttackerGrant(String text, CardData source) {
        String t = text.trim();
        if (!isOwnAttackWatcherEffect(t, source)) return null;
        Matcher m = WATCHER_SUBJECT_GRANT_DURATION_LAST.matcher(t);
        if (!m.matches()) return null;
        int boost = m.group("amount") != null ? Integer.parseInt(m.group("amount")) : 0;
        EnumSet<CardData.Trait> traits = parseTraits(m.group("traits"));
        if (boost == 0 && traits.isEmpty()) return null;
        return ctx -> {
            List<ForwardTarget> ts = ctx.consumePreloadedTargets();
            if (ts == null || ts.isEmpty()) {
                ctx.logEntry("Effect: the attacking Forward is no longer on the field — no grant");
                return;
            }
            ctx.logEntry("Effect: " + t + " (on the attacking Forward)");
            for (ForwardTarget ft : ts) ctx.boostTarget(ft, boost, traits);
        };
    }

    /**
     * Whether {@code text} is the entire effect of one of {@code source}'s own watchers of another
     * Forward's attack or block ("When a Forward [other than X] you control attacks, …").
     */
    private static boolean isOwnAttackWatcherEffect(String text, CardData source) {
        if (source == null) return false;
        return source.autoAbilities().stream().anyMatch(aa ->
                (aa.trigger().equals("other forward attacks") || aa.trigger().equals("filtered forward attacks")
                        || aa.trigger().equals("filtered forward blocks"))
                        && aa.effectText().trim().equalsIgnoreCase(text));
    }

    /**
     * "Break that Forward." as the whole effect of an enters-field watcher — 30-108R Lightning's
     * "When a Forward enters your opponent's field other than from their hand, break that Forward."
     * "That Forward" is the one that arrived, which {@code AutoAbilityTriggers} puts on the Stack as
     * the entry's target.
     *
     * <p>Not an arm of {@link ActionResolverPatterns#TRIGGERED_TARGET_ACTION_BARE}: the sentence is
     * Breaktouch's printed wording too, and {@code DamageResolver} tells Breaktouch apart by asking
     * that pattern (see {@link ActionResolverPatterns#FOLLOWUP_BREAK_DEMONSTRATIVE}). Tied instead to
     * the printing watcher, which a Breaktouch — a damage trigger — never is.
     */
    static Consumer<GameContext> tryParseWatcherBreakEnteringForward(String text, CardData source) {
        String t = text.trim();
        if (!WATCHER_BREAK_ENTERING_FORWARD.matcher(t).matches() || !isOwnEntersWatcherEffect(t, source))
            return null;
        return ctx -> {
            List<ForwardTarget> ts = ctx.consumePreloadedTargets();
            if (ts == null || ts.isEmpty()) {
                ctx.logEntry("Triggered break: no preloaded target — skipped");
                return;
            }
            ctx.logEntry("Effect: break the Forward that entered");
            for (ForwardTarget ft : ts) ctx.breakTarget(ft);
        };
    }

    /**
     * Whether {@code text} is the entire effect of one of {@code source}'s own watchers of another
     * card's arrival ("When a … enters your / your opponent's field, …"), where "it" and "that
     * Forward" can mean nothing but the card that arrived.
     */
    private static boolean isOwnEntersWatcherEffect(String text, CardData source) {
        if (source == null) return false;
        return source.autoAbilities().stream().anyMatch(aa ->
                aa.trigger().startsWith("enters ") && !aa.trigger().startsWith("enters the field")
                        && aa.effectText().trim().equalsIgnoreCase(text));
    }

    /**
     * "Until the end of the turn, it gains +N power and Haste." as the followup of a "pay 《…》. When
     * you do so, …" trigger — 13-009H Selphie, where "it" is the Forward that entered the field.
     *
     * <p>Reached only through {@link ActionResolver#parsePayGatedFollowup}; see
     * {@link ActionResolverPatterns#PAY_GATED_ENTERING_CARD_GRANT} for why it is kept off the
     * general chain.
     */
    static Consumer<GameContext> tryParsePayGatedEnteringCardGrant(String text) {
        String t = text.trim();
        Matcher m = PAY_GATED_ENTERING_CARD_GRANT.matcher(t);
        if (!m.matches()) return null;
        int boost = Integer.parseInt(m.group("amount"));
        EnumSet<CardData.Trait> traits = parseTraits(m.group("traits"));
        return ctx -> {
            List<ForwardTarget> ts = ctx.consumePreloadedTargets();
            if (ts == null || ts.isEmpty()) {
                ctx.logEntry("Triggered grant: no preloaded target — skipped");
                return;
            }
            ctx.logEntry("Effect: " + t + " (on the card that entered)");
            sortedByIdxDesc(ts, true) .forEach(ft -> ctx.boostTarget(ft, boost, traits));
            sortedByIdxDesc(ts, false).forEach(ft -> ctx.boostTarget(ft, boost, traits));
        };
    }
}
