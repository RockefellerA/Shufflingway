package shufflingway;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntBiFunction;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static shufflingway.ActionResolverBreak.*;
import static shufflingway.ActionResolverChoose.*;
import static shufflingway.ActionResolverCost.*;
import static shufflingway.ActionResolverDamage.*;
import static shufflingway.ActionResolverFieldAbility.*;
import static shufflingway.ActionResolverGate.*;
import static shufflingway.ActionResolverHand.*;
import static shufflingway.ActionResolverPatterns.*;
import static shufflingway.ActionResolverPlay.*;
import static shufflingway.ActionResolverPower.*;
import static shufflingway.ActionResolverRestriction.*;
import static shufflingway.ActionResolverSearch.*;
import static shufflingway.ActionResolverState.*;

/**
 * Parses Action Ability effect text into executable game effects and resolves
 * them against the live game state via a {@link GameContext}.
 *
 * <h3>Adding new effect types</h3>
 * <ol>
 *   <li>Add a {@code static final Pattern} for the new text pattern.</li>
 *   <li>Add a {@code tryParse*} method that returns a {@code Consumer<GameContext>}
 *       (or {@code null} if the text does not match).</li>
 *   <li>Call it from {@link #parse(String)}.</li>
 * </ol>
 */
public class ActionResolver {

    // -------------------------------------------------------------------------
    // Patterns
    // -------------------------------------------------------------------------

    /**
     * Number of top-of-deck cards {@code effectText} removes from the game (1 for "the top card…",
     * N for "the top N cards…"), or {@code 0} if it has no such removal. Used to gate activation:
     * you cannot remove the top card(s) of an empty (or too-small) deck, so the ability is illegal then.
     */
    public static int topDeckRemovalCount(String effectText) {
        if (effectText == null) return 0;
        Matcher m = REMOVE_TOP_OF_DECK_FROM_GAME.matcher(effectText);
        if (!m.find()) return 0;
        String c = m.group("count");
        return c != null ? Integer.parseInt(c) : 1;
    }

    // ---- Standalone damage-shield patterns (apply globally or to a named card) --------

    /**
     * Returns {@code true} if the effect grants the source card itself immunity to ability/summon
     * damage for the turn ("if [cardName] is dealt damage by Summons or abilities, it becomes 0").
     * These are reactive defensive abilities: the CPU should use them in response to opponent
     * actions, not proactively during its own main phase.
     */
    public static boolean isReactiveDamageShield(String effectText, CardData source) {
        if (source == null || effectText == null) return false;
        Matcher m = STANDALONE_NULLIFY_ABILITY_DAMAGE.matcher(effectText);
        return m.find() && m.group("card").trim().equalsIgnoreCase(source.name());
    }

    /** Returns {@code true} if the effect is "During this turn, your opponent cannot search." */
    public static boolean isOpponentCannotSearchAbility(String effectText) {
        return effectText != null && OPPONENT_CANNOT_SEARCH_THIS_TURN.matcher(effectText).find();
    }

    // -------------------------------------------------------------------------
    // Public API
    // -------------------------------------------------------------------------

    /**
     * Matches the "If you paid the extra cost" conditional clause in effect text. {@code base}
     * may be empty when the condition is the entire ability (e.g. Summoner: "If you paid the
     * extra cost, your opponent selects …") rather than a suffix on an unconditional lead-in
     * (e.g. Samurai: "Choose 1 Forward … If you paid the extra cost, break it.").
     * Groups: {@code base}, {@code also}, {@code effect}, {@code instead}.
     */
    private static final Pattern IF_PAID_EXTRA_COST = Pattern.compile(
        "(?i)(?<base>.*?)\\s*\\b[Ii]f\\s+you\\s+paid\\s+the\\s+extra\\s+cost(?:\\s+and\\s+[^,]+)?,\\s+" +
        "(?<also>also\\s+)?" +
        "(?<effect>.+?)" +
        "(?<instead>\\s+instead)?" +
        "\\.?\\s*$",
        Pattern.DOTALL
    );

    /**
     * Transforms summon effect text to apply the paid branch of an extra-cost conditional.
     * <ul>
     *   <li><b>Additive</b> ("also …"): appends the paid effect to the base.</li>
     *   <li><b>Replacement without "it"</b>: replaces the entire base text.</li>
     *   <li><b>Replacement with "it"</b>: keeps earlier base sentences, replaces the last.</li>
     *   <li><b>No conditional</b> (Titan): text is returned unchanged.</li>
     * </ul>
     */
    public static String applyExtraCostPaid(String text) {
        Matcher opts = TRAILING_QUOTED_OPTIONS.matcher(text);
        if (opts.matches() && IF_PAID_EXTRA_COST.matcher(opts.group("head")).find())
            return applyExtraCostPaid(opts.group("head")) + " " + opts.group("opts").trim();
        java.util.regex.Matcher m = IF_PAID_EXTRA_COST.matcher(text);
        if (!m.find()) return text;

        String base      = m.group("base").trim();
        boolean isAlso   = m.group("also") != null;
        String effect    = m.group("effect").trim();
        boolean isInstead = m.group("instead") != null;
        // "instead" need not close the text. 24-106H Leviathan's replacement runs on past it —
        // "… they control instead (select as many as possible). Put them into the Break Zone." —
        // and read as additive, the paid cast resolved the base selection and dropped the upgrade.
        // The word is dropped from the replacement, which it would otherwise be read as part of.
        Matcher midInstead = Pattern.compile("(?i)\\s+instead\\b").matcher(effect);
        if (!isInstead && midInstead.find()) {
            isInstead = true;
            effect = midInstead.replaceFirst("").trim();
        }

        String cap = Character.toUpperCase(effect.charAt(0)) + effect.substring(1);
        if (!cap.endsWith(".")) cap += ".";

        if (isAlso) {
            return base.isEmpty() ? cap : base + " " + cap;
        }
        if (isInstead) {
            if (Pattern.compile("(?i)\\bit\\b").matcher(effect).find()) {
                String withoutLast = removeLastSentence(base);
                return withoutLast.isEmpty() ? cap : withoutLast + " " + cap;
            }
            return cap;
        }
        // Additive without "also" keyword (Leviathan-style): append
        return base.isEmpty() ? cap : base + " " + cap;
    }

    /** Strips the "If you paid the extra cost, … ." clause (single- or multi-sentence) from the end of {@code text}. */
    public static String stripExtraCostClause(String text) {
        Matcher opts = TRAILING_QUOTED_OPTIONS.matcher(text);
        if (opts.matches() && IF_PAID_EXTRA_COST.matcher(opts.group("head")).find()) {
            // Nothing left of the head means the whole ability was the condition; the options it
            // listed go with it.
            String head = stripExtraCostClause(opts.group("head"));
            return head.isEmpty() ? "" : head + " " + opts.group("opts").trim();
        }
        return text.replaceAll("(?i)\\s*If\\s+you\\s+paid\\s+the\\s+extra\\s+cost.*$", "").trim();
    }

    /**
     * A modal ability whose quoted options are printed after its extra-cost upgrade — Fina
     * 8-060L's "select 1 of the 2 following actions. If you paid the extra cost, select 2 of the 2
     * following actions instead. "…" "…"". The options belong to whichever count the branch
     * leaves, so both rewrites above work on {@code head} and put {@code opts} back after it.
     */
    private static final Pattern TRAILING_QUOTED_OPTIONS = Pattern.compile(
        "^(?<head>.*?[.!])(?<opts>(?:\\s*\"[^\"]+\")+)\\s*$",
        Pattern.DOTALL
    );

    private static String removeLastSentence(String text) {
        int last = text.lastIndexOf('.');
        if (last <= 0) return "";
        int prev = text.lastIndexOf('.', last - 1);
        return prev < 0 ? "" : text.substring(0, prev + 1).trim();
    }

    /**
     * Attempts to parse {@code effectText} into a ready-to-execute
     * {@link Consumer}{@code <GameContext>}.
     *
     * @return the effect consumer, or {@code null} if the text is not yet supported
     */
    public static Consumer<GameContext> parse(String effectText) {
        return parse(effectText, null, 0);
    }

    /**
     * Attempts to parse {@code effectText} into a ready-to-execute
     * {@link Consumer}{@code <GameContext>}.
     *
     * @param source the card that owns this ability; required for standalone self-buff effects
     * @return the effect consumer, or {@code null} if the text is not yet supported
     */
    public static Consumer<GameContext> parse(String effectText, CardData source) {
        return parse(effectText, source, 0);
    }

    /**
     * @param xValue the CP amount paid into {@code 《X》}; {@code 0} when the ability has no X cost
     */
    public static Consumer<GameContext> parse(String effectText, CardData source, int xValue) {
        Dispatch d = dispatch(effectText, source, xValue);
        return d != null ? d.effect() : null;
    }

    /**
     * The call site in {@link #dispatch}'s chain that claimed a text, and the effect it resolved
     * to. {@code site} is the claiming parser's method name without its {@code tryParse} prefix,
     * or {@code "SentenceFallback"} / {@code "HasAllElements"} for the two claims at the end of the
     * chain that are not a parser call. {@code parts} is empty except on the sentence fallback,
     * where it holds the sentences that fallback composed, in order.
     */
    record Dispatch(String site, Consumer<GameContext> effect, List<String> parts) {}

    private static Dispatch claim(String site, Consumer<GameContext> effect) {
        return new Dispatch(site, effect, List.of());
    }

    /**
     * parse()'s chain, reporting which call site claimed the text as well as what it resolved to.
     * This is the one place the resolver's precedence is written down: the name and description
     * of an ability are looked up from the site that won here, never decided by a second walk.
     */
    static Dispatch dispatch(String effectText, CardData source, int xValue) {
        effectText = stripExBurstPrefix(effectText);
        // Strip leading "Then, " connector that appears when this text is a secondary clause.
        effectText = effectText.replaceFirst("(?i)^Then,?\\s+", "").trim();
        // Strip a leading "also" the same way — purely additive phrasing carried over from the
        // clause this text follows ("…, also draw 1 card." — Odin 21-084H), never a verb of its own.
        effectText = effectText.replaceFirst("(?i)^also\\s+", "").trim();
        Consumer<GameContext> result;

        // Must precede every effect pattern, tryParseTrailingDraw included. The condition is the
        // last sentence of the text, so every parser ahead of it matched the base under find(),
        // claimed the whole ability and dropped the condition: Shiva 16-028C discarded from the
        // opponent's hand unconditionally, Ixion 16-086C lost its board-wide half entirely, and
        // Bahamut 16-016C dealt 9000 with the "12000 instead" never applied. Leviathan 16-125C is
        // the reason this sits ahead of the trailing-draw rule specifically: its conditional half
        // is "also draw 1 card, then discard 1 card", which that rule would otherwise split off
        // the end of the sentence carrying the condition.
        //
        // Anchored with matches() over the whole text, so it claims nothing else.
        result = tryParseCastPaymentElementsGate(effectText, source, xValue);
        if (result != null) return claim("CastPaymentElementsGate", result);

        // Here for the same reason: the condition leads a sentence whose payoff ("Lightning also
        // deals your opponent 1 point of damage") find()s on its own further down and ran with the
        // threshold dropped (19-138S Lightning). Anchored to one sentence.
        result = tryParseForwardsAttackingThisTurnGate(effectText, source, xValue);
        if (result != null) return claim("ForwardsAttackingThisTurnGate", result);
        if (forwardsAttackingGateUnreadable(effectText, source, xValue)) return null;

        // Here for the same reason, and anchored the same way: 16-042R Lasswell's payoff ("your
        // opponent discards 1 card") find()s on its own and ran with "if a Job Knight you
        // controlled attacked this turn" dropped. 30-040C Chocobo prints the same gate.
        result = tryParseYouControlledAttackedGate(effectText, source, xValue);
        if (result != null) return claim("YouControlledAttackedGate", result);
        if (youControlledAttackedGateUnreadable(effectText, source, xValue)) return null;

        // Anchored on the permanence reminder, so it claims nothing else. Here because every
        // find()-ing parser below sees the quoted grant some of the cycle prints (7-026R Gremlin's
        // "choose 1 Forward … Dull it and Freeze it") and ran it as the trigger's effect; and
        // ahead of BecomeForwardUntilEot, which is blind to the reminder and reverted the Monster
        // at end of turn.
        result = tryParseSelfBecomeForwardPermanently(effectText, source);
        if (result != null) return claim("SelfBecomeForwardPermanently", result);

        // Anchored; here because its payoff's own find()-ing parser ("activate Kytes") claimed
        // the whole text, dropped the reveal and ran the payoff ungated (18-038C Kytes).
        result = tryParseRevealAddThenIfAddedIsAlso(effectText, source, xValue);
        if (result != null) return claim("RevealAddThenIfAddedIsAlso", result);

        // Anchored whole-sentence reads of 29-095H Ramuh (XVI)'s halves; the discard's find()-ing
        // sibling reads only the first type of the alternation.
        result = tryParseRevealTopAddAllMatchingRestBz(effectText);
        if (result != null) return claim("RevealTopAddAllMatchingRestBz", result);
        result = tryParseDiscardTypeAlternation(effectText);
        if (result != null) return claim("DiscardTypeAlternation", result);
        result = tryParseLookOppTopRemoveOneCastable(effectText);
        if (result != null) return claim("LookOppTopRemoveOneCastable", result);

        // Ahead of the Choose chain, which otherwise claims the "choose 1 Character …" inside
        // 17-084C Lorenzo's quotation and runs it on attack. Anchored end to end.
        result = tryParseUntilEotDoublesPowerAndQuoted(effectText, source);
        if (result != null) return claim("UntilEotDoublesPowerAndQuoted", result);

        // Here for the same reason as the gate above, and it is the same failure: the thresholds
        // are the last three sentences, so every parser below matched a tier under find() and ran
        // it ungated — G'raha Tia 27-044L handed out a flat 4 CP discount on any reveal at all.
        // Anchored with matches() over the whole text, so it claims nothing else.
        result = ActionResolverSearch.tryParseRevealTopNTieredByDistinctElements(effectText, source, xValue);
        if (result != null) return claim("RevealTopNTieredByDistinctElements", result);

        // The same trailing shape with a different condition, and here for the same reason: the
        // gate is the last sentence, so every parser below matched the base under find(), claimed
        // the whole ability and dropped it. 12-039C Alexander drew one card on any turn.
        result = tryParseCastCountGate(effectText, source, xValue);
        if (result != null) return claim("CastCountGate", result);

        // The negated member of the same family, and a prefix like the two below rather than the
        // trailing sentence above: 9-099R Livia's payoff is "put Livia into the Break Zone", which
        // every parser below claims off the gate's tail and runs however she was paid for — the
        // one reading of the card under which she never stays on the field at all.
        result = tryParseCastPaymentElementsNotIncludedGate(effectText, source, xValue);
        if (result != null) return claim("CastPaymentElementsNotIncludedGate", result);

        // Beside its sibling and for the same reason: the gate is a prefix, so every parser
        // below would claim the effect off its tail and run it whatever the cast was paid with.
        result = tryParseCastPaymentElementCpGate(effectText, source, xValue);
        if (result != null) return claim("CastPaymentElementCpGate", result);

        // The strict sibling of the gate above — "only paid with Ice CP" rather than "included
        // Lightning CP" — and here for the same reason. Left to the general matchers, 7-029H
        // Kefka froze the opponent's board and 7-046R Vata activated its Wind Backups on every
        // cast, whatever the CP had actually been.
        result = tryParseCastPaymentOnlyElementCpGate(effectText, source, xValue);
        if (result != null) return claim("CastPaymentOnlyElementCpGate", result);

        // The "exactly N different Elements" member of the same family. CardData's
        // FA_CAST_PAYMENT_ELEMENTS strips only the "N or more" wording into
        // AutoAbility.castPaymentMinElements, so this one survives as a prefix and had its guarded
        // half claimed off its tail — 9-021R Varis searched unconditionally.
        result = tryParseCastPaymentExactElementsGate(effectText, source, xValue);
        if (result != null) return claim("CastPaymentExactElementsGate", result);

        // Beside the gate above and read for the same reason: both are prefixes, and every parser
        // below matches with find(), so a gate left for later has its guarded half claimed off its
        // tail and run whatever the condition says.
        result = tryParseCrystalHeldGate(effectText, source, xValue);
        if (result != null) return claim("CrystalHeldGate", result);

        // Both halves of the offer read together. The consequence sentence matches the mass-effect
        // matchers on its own, so leaving it to them applied the punishment whether or not the
        // opponent paid the discard to avoid it (7-029H Kefka).
        result = tryParseOpponentMayDiscardElseEffect(effectText, source, xValue);
        if (result != null) return claim("OpponentMayDiscardElseEffect", result);

        // Must precede every effect pattern: a trailing "Draw 1 card." rides along behind a
        // complete effect, and whichever pattern matches the leading sentences claims the whole
        // text with find() and returns, so the sentence-splitting fallback at the end of this
        // method is never reached and the draw is dropped. Recurses for the head, so the leading
        // effect still resolves through the normal chain below.
        result = tryParseTrailingDraw(effectText, source, xValue);
        if (result != null) return claim("TrailingDraw", result);

        // Must precede tryParseIndependentSentences: its two sentences carry no pronoun back to
        // each other, so that rule accepts them and resolves the replay through the Break Zone —
        // but the removal in front of it has just put the card in the RFG zone.
        result = tryParseRemoveSelfThenPlaySelfOntoField(effectText, source);
        if (result != null) return claim("RemoveSelfThenPlaySelfOntoField", result);

        // Must precede tryParseIndependentSentences for the same reason as the parser above, and
        // it is the same shape a turn later: both of 23-051L Hope's sentences name Hope outright,
        // so nothing refers back, the splitter accepts them and resolves them separately -- the
        // removal happened and the clause returning Hope at the next Main Phase 1 was discarded.
        result = tryParseRemoveSelfReturnNextMainPhase1(effectText, source);
        if (result != null) return claim("RemoveSelfReturnNextMainPhase1", result);

        // Must precede tryParseIndependentSentences for the same reason: its three sentences
        // refer back to each other only through "them" and "the other groups", neither of which
        // that rule reads as a backward reference, so it took the ability apart and resolved the
        // last sentence on its own -- every Forward on the board into the Break Zone.
        result = tryParseDivideOppForwardsIntoGroups(effectText);
        if (result != null) return claim("DivideOppForwardsIntoGroups", result);

        // Must precede tryParseIndependentSentences for the same reason again: "these removed
        // cards" and "them" are all that tie Aemo's three sentences together, and neither counts
        // as a backward reference, so the splitter resolved the last one alone -- a hand handed
        // back that had never been taken away.
        result = tryParseOppRfgWholeHandFaceDown(effectText);
        if (result != null) return claim("OppRfgWholeHandFaceDown", result);

        // Must precede tryParseIndependentSentences: the two sentences of a "Choose any number of
        // [types]. Cancel their effects." refer to each other only through "their", which that rule
        // does not read as a backward reference, so it split the ability and resolved the halves
        // apart -- a selection of field Characters, then a cancel with nothing chosen.
        result = tryParseCancelAnyNumberAbilitiesOnStack(effectText);
        if (result != null) return claim("CancelAnyNumberAbilitiesOnStack", result);

        // Must precede tryParseIndependentSentences for the same reason once more: the condition
        // in the third sentence asks about the removal in the first two, and nothing the splitter
        // reads as a backward reference ties them together -- so it resolved the payoff on its own
        // and 22-111L Raegen played a free Forward onto the field however many Elements he had
        // actually removed.
        result = tryParseChooseBzCardsRfgElementGate(effectText, source, xValue);
        if (result != null) return claim("ChooseBzCardsRfgElementGate", result);

        // Must precede tryParseIndependentSentences: its two sentences both parse alone —
        // "Name 1 Job." names a Job and nothing more, and "Deal N damage to all Forwards
        // with the named Job." loses its qualifier to DEAL_DAMAGE_TO_FORWARDS's find() and
        // sweeps both boards. The splitter accepts that pair and The Demon 20-007L burned
        // every Forward in play, which is why the Job option carried a name in the report
        // while being the worst-behaved of its three.
        result = tryParseNameJobOrElementThenDamageMatching(effectText);
        if (result != null) return claim("NameJobOrElementThenDamageMatching", result);

        // Same reason, generalised: whichever sentence a pattern happens to match claims the whole
        // ability and the rest is discarded. Where every sentence stands alone, resolve them all.
        // Must stay ahead of the effect patterns for the same reason tryParseTrailingDraw does.
        // Must precede the sentence split just below, which reads "When Ardyn enters the field, …" as
        // a sentence of the same effect and runs it inside this one.
        result = tryParsePlaySourceThenWhenItEnters(effectText, source, xValue);
        if (result != null) return claim("PlaySourceThenWhenItEnters", result);

        result = tryParseIndependentSentences(effectText, source, xValue);
        if (result != null) return claim("IndependentSentences", result);

        // "Cast it as though you owned it" family — matched early because the highly specific
        // borrowed-cast phrasing would otherwise be intercepted by generic Choose/Remove matchers.
        result = tryParseOppRfpTopDeckCastable(effectText);
        if (result != null) return claim("OppRfpTopDeckCastable", result);

        result = tryParseChooseFromOppBzCastable(effectText);
        if (result != null) return claim("ChooseFromOppBzCastable", result);

        result = tryParseChooseSummonsFromBzCastable(effectText);
        if (result != null) return claim("ChooseSummonsFromBzCastable", result);

        result = tryParseArmNextSummonRecast(effectText);
        if (result != null) return claim("ArmNextSummonRecast", result);

        result = tryParseChooseSummonInBzMaxCostFreeCastRfg(effectText);
        if (result != null) return claim("ChooseSummonInBzMaxCostFreeCastRfg", result);

        // Must precede the ChooseCharacter family, for the reason the whole cluster sits here: its
        // opening sentence is a plain Break Zone choose, and read on its own the opponent's half of
        // the decision is dropped and the tail becomes a bare "remove from the game".
        result = tryParseChooseSummonsDiffCostOppSelectsOther(effectText);
        if (result != null) return claim("ChooseSummonsDiffCostOppSelectsOther", result);

        result = tryParseSelectFollowingActions(effectText, source);
        if (result != null) return claim("SelectFollowingActions", result);

        // Ahead of the choose/search families for the same reason as the line above: its quoted
        // options match them.
        result = tryParseDiscardHandOppSelectsRepeatableActions(effectText, source);
        if (result != null) return claim("DiscardHandOppSelectsRepeatableActions", result);

        // Must precede tryParseWhenYouDoSoSequence: Zidane-style text contains "If you do so"
        // which that parser would split, causing it to match first via OPPONENT_DRAW on the tail.
        result = tryParseRevealHandOptPickDiscardOppDraw(effectText);
        if (result != null) return claim("RevealHandOptPickDiscardOppDraw", result);

        result = tryParseRevealHandOptPickRfpOppDraw(effectText);
        if (result != null) return claim("RevealHandOptPickRfpOppDraw", result);

        // Must precede tryParseWhenYouDoSoSequence: that parser resolves both halves independently,
        // and a bare "pay 《…》" is not an effect it can resolve, so the optional cost would be lost.
        result = tryParseMayPayCostThenEffect(effectText, source, xValue);
        if (result != null) return claim("MayPayCostThenEffect", result);
        // Beside it, for the same reason: the runs it declines.
        result = tryParseYouMayPayElementRunThenEffect(effectText, source, xValue);
        if (result != null) return claim("YouMayPayElementRunThenEffect", result);
        // And the runs that mix Elements, which neither takes: claimed here, ahead of the choose
        // chain that would otherwise claim the payoff alone (Rufus).
        result = tryParsePayMixedElementsWhenDoSo(effectText, source, xValue);
        if (result != null) return claim("PayMixedElementsWhenDoSo", result);

        // Must precede tryParseWhenYouDoSoSequence: that parser splits on "If you do so" and
        // resolves the halves independently, which turns 29-116H Madeen's "remove the chosen
        // Forward from the game" into a bare remove-by-name and loses the search that gates it.
        result = tryParseChooseMaySearchRfgThenElse(effectText, source, xValue);
        if (result != null) return claim("ChooseMaySearchRfgThenElse", result);

        // Must precede tryParseWhenYouDoSoSequence: that parser resolves both halves independently,
        // and this payoff's "the same number" is however many counters the first half took off — a
        // quantity that exists only inside the one resolution and cannot survive the split.
        result = tryParseRemoveAnyCountersThenChooseSameNumber(effectText, source);
        if (result != null) return claim("RemoveAnyCountersThenChooseSameNumber", result);

        // Beside the parser above and here for the same reason: 28-071H Yang's "the same number" is
        // however many cards the discard actually took, which the split cannot carry across.
        result = tryParseDiscardAnyNumberThenChooseSameNumber(effectText, source);
        if (result != null) return claim("DiscardAnyNumberThenChooseSameNumber", result);

        // And again: 26-064R Ignis's damage is the total power of the Forwards the first half
        // dulled, which the split cannot carry across either.
        result = tryParseDullForwardsDamageTotalPower(effectText, source);
        if (result != null) return claim("DullForwardsDamageTotalPower", result);

        result = tryParseWhenYouDoSoSequence(effectText, source, xValue);
        if (result != null) return claim("WhenYouDoSoSequence", result);

        // Anchored whole-text readings of "X. If you do so, Y" whose X parse() cannot read alone.
        // They sit ahead of the guard below, which declines such texts, and ahead of the find()
        // parsers each one must precede:
        //  - tryParseSearchDeck resolves 1-093H Vanille's search alone and leaves the payoff behind;
        //  - tryParsePlaySourceOntoField find()s "play … onto the field" out of 23-118H Ardyn's
        //    middle and returns the source from a Break Zone it is not in, dropping the LB deck;
        //  - tryParseRemoveNamedFromGame's lazy name group reads 29-086H Shadow's "Remove 2 Warp
        //    Counters from Shadow" as the thing to remove from the game.
        result = tryParseSearchNamedRfgThenIfDoSo(effectText, source);
        if (result != null) return claim("SearchNamedRfgThenIfDoSo", result);
        // Must precede SearchDeck and PlaceCounters, each of which find()s its own piece of the text.
        result = tryParseSearchNamedRfgThenDrawAndCounterPerCard(effectText, source);
        if (result != null) return claim("SearchNamedRfgThenDrawAndCounterPerCard", result);
        // Must precede SearchDeck for the same reason: it find()s the search and drops the
        // "Then, you may play …" sentence (25-007R Glenn, B-036 Shinra Soldier).
        result = tryParseSearchToHandThenMayPlayFromHand(effectText, source, xValue);
        if (result != null) return claim("SearchToHandThenMayPlayFromHand", result);
        // The same play on its own, anchored: what is left of Glenn or Rosa once the search is declined
        // (AutoAbilityTriggers.afterDeclinedSearch).
        result = tryParsePlayUpToNFromHand(effectText, source, xValue);
        if (result != null) return claim("PlayUpToNFromHand", result);
        // 2-134C Horne, anchored: DrawCards find()s "Draw 1 card" off the front and drops both
        // the per-Moogle count and the put-back.
        result = tryParseDrawPerJobThenBottomAsMany(effectText);
        if (result != null) return claim("DrawPerJobThenBottomAsMany", result);
        result = tryParsePlayFaceDownLbCardOntoFieldDull(effectText);
        if (result != null) return claim("PlayFaceDownLbCardOntoFieldDull", result);
        result = tryParseRevealElementCardFromHandIfSoDraw(effectText);
        if (result != null) return claim("RevealElementCardFromHandIfSoDraw", result);
        result = tryParseMayRemoveWarpCountersThenNoCastNoAttack(effectText, source);
        if (result != null) return claim("MayRemoveWarpCountersThenNoCastNoAttack", result);
        // Counted openers the guard below would decline, read whole with their scaled or tiered
        // payoff: 12-010C Warrior / 14-003R Illua (dull any number of Backups), 19-080R Vivi and
        // 12-089C Dragoon (reveal any number from hand). The Choose chain would otherwise take the
        // payoff alone and deal a fixed amount for nothing paid.
        result = tryParseDullAnyNumberBackupsPerDulled(effectText, source);
        if (result != null) return claim("DullAnyNumberBackupsPerDulled", result);
        result = tryParseRevealAnyFromHandPerRevealed(effectText, source);
        if (result != null) return claim("RevealAnyFromHandPerRevealed", result);
        result = tryParseRevealAnyFromHandThresholds(effectText, source);
        if (result != null) return claim("RevealAnyFromHandThresholds", result);
        // 24-033L Bhunivelze's "put any number of Forwards and/or Monsters you control into the
        // Break Zone. When you do so, …" — the count drives both payoffs. Anchored end to end. It
        // once passed the guard only because the trigger layer's self-break shape claimed the text
        // (and then refused it, so the card did nothing in play).
        result = tryParsePutAnyNumberToBzOppSelectsAndDiscards(effectText, source);
        if (result != null) return claim("PutAnyNumberToBzOppSelectsAndDiscards", result);

        // Fail closed on "X. When/If you do so, Y" when nothing above read it and X does not parse
        // on its own. Every find() parser below would otherwise take Y and run it without X — a free
        // payoff: 25-010H and 28-068R dealt their damage with the cost unpaid, 15-061H searched
        // without Lehko going to the Break Zone, 4-054L without Onion Knight leaving the field.
        if (whenYouDoSoPrimaryUnread(effectText, source, xValue)) return null;

        // Must precede every consequence pattern: those match with find(), so left alone they would
        // claim the text after the gate and resolve the consequence unconditionally.
        result = tryParseIfNotPayOrElse(effectText, source, xValue);
        if (result != null) return claim("IfNotPayOrElse", result);
        result = tryParseIfNotRemoveFromBzOrElse(effectText, source);
        if (result != null) return claim("IfNotRemoveFromBzOrElse", result);

        // Same reasoning: the mass-break matcher would find "break all the Forwards opponent
        // controls" in the tail and apply it with no regard for the pile threshold in front of it.
        result = tryParseRemoveTopThenPileThreshold(effectText, source);
        if (result != null) return claim("RemoveTopThenPileThreshold", result);

        result = tryParseAddRemovedBySourceAbilityToHand(effectText, source);
        if (result != null) return claim("AddRemovedBySourceAbilityToHand", result);

        // Beside the other resolution-time gates, and ahead of every parser that could match its
        // inner effect on its own: the gate is a prefix, so a find()-based reader of the payoff
        // would resolve it unconditionally.
        result = tryParseIfSourceUsedSpecialsThisTurn(effectText, source, xValue);
        if (result != null) return claim("IfSourceUsedSpecialsThisTurn", result);

        result = tryParseIfOwnForwardFormedParty(effectText, source, xValue);
        if (result != null) return claim("IfOwnForwardFormedParty", result);

        result = tryParseIfOppDiscardedThisTurn(effectText, source, xValue);
        if (result != null) return claim("IfOppDiscardedThisTurn", result);

        result = tryParseIfControlAtMost(effectText, source, xValue);
        if (result != null) return claim("IfControlAtMost", result);

        result = tryParseIfAllHaveElement(effectText, source, xValue);
        if (result != null) return claim("IfAllHaveElement", result);

        // Must precede the generic damage/draw matchers: their leading ".+?" would otherwise
        // swallow the "if each player has no cards…" clause and drop the condition entirely.
        result = tryParseIfEachPlayerEmptyHand(effectText, source, xValue);
        if (result != null) return claim("IfEachPlayerEmptyHand", result);

        // Must precede OpponentDiscard, which find()s 30-018C Blue Mage's discard past the condition.
        result = tryParseIfSelfEmptyHand(effectText, source, xValue);
        if (result != null) return claim("IfSelfEmptyHand", result);

        result = tryParseIfNDiffElements(effectText, source, xValue);
        if (result != null) return claim("IfNDiffElements", result);

        result = tryParseIfAbilityPaidWithNElements(effectText, source, xValue);
        if (result != null) return claim("IfAbilityPaidWithNElements", result);

        result = tryParseIfSelfIsStateGate(effectText, source, xValue);
        if (result != null) return claim("IfSelfIsStateGate", result);

        // Ahead of the damage and draw matchers for IfEachPlayerEmptyHand's reason: read alone, the
        // effect these guard runs whether or not the condition holds.
        result = tryParseIfSelfPowerAtLeastGate(effectText, source, xValue);
        if (result != null) return claim("IfSelfPowerAtLeastGate", result);

        result = tryParseIfDamageLeadGate(effectText, source, xValue);
        if (result != null) return claim("IfDamageLeadGate", result);

        result = tryParseIfPaidCrystalsGate(effectText, source, xValue);
        if (result != null) return claim("IfPaidCrystalsGate", result);

        // The opponent's hand size, both ways. Must precede OpponentDiscard and SearchDeck, which
        // would take the effect these guard with find() and drop the condition — 19-033C Lean's
        // search, 8-034R's discard. Must follow SelectFollowingActions, which reads 13-028L's modal
        // text opening on the same condition.
        result = tryParseConditionalOpponentHand(effectText, source, xValue);
        if (result != null) return claim("ConditionalOpponentHand", result);

        result = tryParseConditionalOpponentHandMin(effectText, source, xValue);
        if (result != null) return claim("ConditionalOpponentHandMin", result);

        result = tryParseIfControlCondOtherThan(effectText, source, xValue);
        if (result != null) return claim("IfControlCondOtherThan", result);

        // Must precede tryParseControlConditionGate: that one claims the opening gate and hands the
        // rest to a parser that reads the base sentence and drops the "If you control M or more,
        // … instead" behind it — 16-122R Marche never drew his second card.
        result = tryParseControlGatedElidedInstead(effectText, source, xValue);
        if (result != null) return claim("ControlGatedElidedInstead", result);

        result = tryParseControlConditionGate(effectText, source, xValue);
        if (result != null) return claim("ControlConditionGate", result);

        result = tryParseWarpCounterCountGate(effectText, source, xValue);
        if (result != null) return claim("WarpCounterCountGate", result);

        // Must precede tryParseControlGatedInsteadUpgrade: that parser resolves the base and the
        // alternative independently, and 4-090R Biggs' alternative is "it gains +2000 power" -- an
        // "it" belonging to the Forward the base half chose, so alone it has nothing to boost.
        result = tryParseChooseGatedBoostInstead(effectText, source, xValue);
        if (result != null) return claim("ChooseGatedBoostInstead", result);

        result = tryParseControlGatedInsteadUpgrade(effectText, source, xValue);
        if (result != null) return claim("ControlGatedInsteadUpgrade", result);

        result = tryParseOpponentControlsCardGate(effectText, source, xValue);
        if (result != null) return claim("OpponentControlsCardGate", result);

        result = tryParseIfOppControlsNOrMoreCondTypeGate(effectText, source, xValue);
        if (result != null) return claim("IfOppControlsNOrMoreCondTypeGate", result);

        result = tryParseDiscardConditionalElement(effectText, source, xValue);
        if (result != null) return claim("DiscardConditionalElement", result);

        result = tryParseDiscardConditionalElementSingle(effectText, source, xValue);
        if (result != null) return claim("DiscardConditionalElementSingle", result);

        result = tryParseDiscardConditionalTargetLoseAbilities(effectText);
        if (result != null) return claim("DiscardConditionalTargetLoseAbilities", result);

        result = tryParseDiscardConditionalSelfBoostInstead(effectText, source, xValue);
        if (result != null) return claim("DiscardConditionalSelfBoostInstead", result);

        result = tryParseDrawDiscardIfMultiElement(effectText);
        if (result != null) return claim("DrawDiscardIfMultiElement", result);

        result = tryParseIfCastAtLeast(effectText, source, xValue);
        if (result != null) return claim("IfCastAtLeast", result);

        result = tryParseSelectNumber(effectText, source);
        if (result != null) return claim("SelectNumber", result);

        result = tryParseAllMonstersTemporaryForward(effectText);
        if (result != null) return claim("AllMonstersTemporaryForward", result);

        result = tryParseBecomeForwardUntilEot(effectText, source);
        if (result != null) return claim("BecomeForwardUntilEot", result);

        // After tryParseBecomeForwardUntilEot, which reads this closing sentence as part of its own
        // promotions; ahead of the self-boost parsers, which find() 17-013C Berserker's boost and
        // drop the break.
        result = tryParseThenBreakSelfAtEndOfTurn(effectText, source);
        if (result != null) return claim("ThenBreakSelfAtEndOfTurn", result);

        result = tryParseForEachJobAndNameDealDamageToForwards(effectText);
        if (result != null) return claim("ForEachJobAndNameDealDamageToForwards", result);

        result = tryParseDealNForEachJobOrNameToOppForwards(effectText);
        if (result != null) return claim("DealNForEachJobOrNameToOppForwards", result);

        result = tryParseDealBasePlusBzNameDamageToForwards(effectText);
        if (result != null) return claim("DealBasePlusBzNameDamageToForwards", result);

        result = tryParseSelfGainsWhenAttacksEOT(effectText, source);
        if (result != null) return claim("SelfGainsWhenAttacksEOT", result);

        result = tryParseDealDamageToForwardsForEach(effectText);
        if (result != null) return claim("DealDamageToForwardsForEach", result);

        result = tryParseDealDamagePerGroupToAllOppForwards(effectText);
        if (result != null) return claim("DealDamagePerGroupToAllOppForwards", result);

        result = tryParseDealDamageToForwardsExceptElement(effectText);
        if (result != null) return claim("DealDamageToForwardsExceptElement", result);

        result = tryParseRfpAllFwdExceptElementsThenTwiceDeck(effectText);
        if (result != null) return claim("RfpAllFwdExceptElementsThenTwiceDeck", result);

        // Must precede tryParseDealDamageToForwards: that one reads a stated number and matches
        // with find(), so it never claimed this text — but it is the parser this belongs beside,
        // and the amount here comes from the trigger rather than from the words.
        result = tryParseDealSameAmountToAllForwardsExcept(effectText, source, xValue);
        if (result != null) return claim("DealSameAmountToAllForwardsExcept", result);

        result = tryParseDealDamageToForwards(effectText, source);
        if (result != null) return claim("DealDamageToForwards", result);

        result = tryParseDivideDamageEquallyAmongAll(effectText);
        if (result != null) return claim("DivideDamageEquallyAmongAll", result);

        result = tryParseNoForwardCostCannotAttack(effectText);
        if (result != null) return claim("NoForwardCostCannotAttack", result);

        result = tryParseAllForwardsCannotBeChosenByExBursts(effectText);
        if (result != null) return claim("AllForwardsCannotBeChosenByExBursts", result);

        result = tryParseOwnForwardsCannotBeChosenByExBurst(effectText);
        if (result != null) return claim("OwnForwardsCannotBeChosenByExBurst", result);

        result = tryParseExBurstSuppression(effectText);
        if (result != null) return claim("ExBurstSuppression", result);

        result = tryParseDealHalfPowerDamageToForwards(effectText);
        if (result != null) return claim("DealHalfPowerDamageToForwards", result);

        result = tryParseDealPowerMinusNDamageToForwards(effectText);
        if (result != null) return claim("DealPowerMinusNDamageToForwards", result);

        result = tryParseDealHalfSourcePowerDamageToForwards(effectText, source);
        if (result != null) return claim("DealHalfSourcePowerDamageToForwards", result);

        result = tryParseDamageToCombatBlocker(effectText);
        if (result != null) return claim("DamageToCombatBlocker", result);

        result = tryParseDamageToBattlePartner(effectText, source);
        if (result != null) return claim("DamageToBattlePartner", result);

        result = tryParseChooseOneEach(effectText, source);
        if (result != null) return claim("ChooseOneEach", needingBothSets(effectText, result));

        result = tryParseChooseForwardRedirectToNamed(effectText);
        if (result != null) return claim("ChooseForwardRedirectToNamed", result);

        result = tryParseChooseFormerLatter(effectText, source);
        if (result != null) return claim("ChooseFormerLatter", needingBothSets(effectText, result));

        result = tryParseChooseFwdPowerLeAndOptOppBzFwdRfp(effectText);
        if (result != null) return claim("ChooseFwdPowerLeAndOptOppBzFwdRfp", result);

        // Anchored end to end; ahead of the mixed-type pair, which applies one action to both
        // groups and so cannot read an action per type.
        result = tryParseChooseTypeAndTypeSplitActions(effectText, source);
        if (result != null) return claim("ChooseTypeAndTypeSplitActions", needingBothSets(effectText, result));

        result = tryParseChooseThreeMixedTypes(effectText, source);
        if (result != null) return claim("ChooseThreeMixedTypes", result);

        result = tryParseChooseTwoMixedTypes(effectText, source);
        if (result != null) return claim("ChooseTwoMixedTypes", needingBothSets(effectText, result));

        result = tryParseChooseForwardDealSelfDamageBreakIfCostLeDamage(effectText);
        if (result != null) return claim("ChooseForwardDealSelfDamageBreakIfCostLeDamage", result);

        result = tryParseChooseForwardSharedPowerLoss(effectText, source);
        if (result != null) return claim("ChooseForwardSharedPowerLoss", result);

        result = tryParseChooseOppFwdDynCostBreak(effectText);
        if (result != null) return claim("ChooseOppFwdDynCostBreak", result);

        result = tryParseChooseFwdPowerInferiorToSource(effectText, source);
        if (result != null) return claim("ChooseFwdPowerInferiorToSource", result);

        result = tryParseChooseFwdBzCostInferiorToRemovedPlay(effectText);
        if (result != null) return claim("ChooseFwdBzCostInferiorToRemovedPlay", result);

        result = tryParseChooseOppFwdGainsSpecialAbilityFreeOnce(effectText, source);
        if (result != null) return claim("ChooseOppFwdGainsSpecialAbilityFreeOnce", result);

        result = tryParseUseSpecialAbilityUsedThisTurn(effectText, source);
        if (result != null) return claim("UseSpecialAbilityUsedThisTurn", result);

        result = tryParseChooseOppDamagedFwdIfHasAbilityBreak(effectText);
        if (result != null) return claim("ChooseOppDamagedFwdIfHasAbilityBreak", result);

        result = tryParseChooseAsManyAsFieldCount(effectText, source);
        if (result != null) return claim("ChooseAsManyAsFieldCount", result);

        result = tryParseChooseAsManyAsBzRfgJobCount(effectText);
        if (result != null) return claim("ChooseAsManyAsBzRfgJobCount", result);

        result = tryParseChooseAsManyAsPutToBzThisTurn(effectText);
        if (result != null) return claim("ChooseAsManyAsPutToBzThisTurn", result);

        result = tryParseChooseCounterScaleCharsActivate(effectText, xValue);
        if (result != null) return claim("ChooseCounterScaleCharsActivate", result);

        result = tryParseChooseAnyNumberReturnToHand(effectText);
        if (result != null) return claim("ChooseAnyNumberReturnToHand", result);

        // Must precede tryParseChooseCharacter: a filtered Forward grant carries its granted
        // ability as a quotation, and that chain finds the effect inside it and runs it detached
        // from both its trigger and its grantee (Snow & Lightning PR-158).
        result = tryParseFilteredForwardsQuotedGrant(effectText);
        if (result != null) return claim("FilteredForwardsQuotedGrant", result);

        // Checked ahead of tryParseChooseCharacter: its "Summons?" target noun would otherwise
        // match bare "Choose 1 Summon. If your opponent doesn't pay..." text first, and its generic
        // followup dispatch's unanchored "Cancel its effect" substring match would misfire on the
        // conditional-pay clause as if it were a plain unconditional cancel.
        result = tryParseCancelStackEntryUnlessPay(effectText);
        if (result != null) return claim("CancelStackEntryUnlessPay", result);

        // Checked ahead of tryParseChooseCharacter: these "choose … Forward(s) …" compounds would
        // otherwise be claimed by ChooseCharacter's generic followup dispatch, which only partially
        // handles them (the reveal-cost-parity branch, and the ability-granting forms).
        result = tryParseChooseFwdRevealCostParity(effectText);
        if (result != null) return claim("ChooseFwdRevealCostParity", result);

        // Ahead of tryParseChooseCharacter, which reads "Choose 1 Forward" and leaves the grant
        // unimplemented. Anchored after stripping the trailing use restriction.
        result = tryParseChooseForwardCannotBeChosenByExBurstsEot(effectText);
        if (result != null) return claim("ChooseForwardCannotBeChosenByExBurstsEot", result);

        result = tryParseSelectUpToNBackupsActivate(effectText);
        if (result != null) return claim("SelectUpToNBackupsActivate", result);

        result = tryParseChooseForwardsGainAbilityEot(effectText);
        if (result != null) return claim("ChooseForwardsGainAbilityEot", result);

        result = tryParseChooseForwardPlacePetrification(effectText);
        if (result != null) return claim("ChooseForwardPlacePetrification", result);

        result = tryParseChooseOwnFwdBoostProtectionsOrAllIfDmg(effectText);
        if (result != null) return claim("ChooseOwnFwdBoostProtectionsOrAllIfDmg", result);

        result = tryParseActivateAllOwnFwdsGainProtections(effectText);
        if (result != null) return claim("ActivateAllOwnFwdsGainProtections", result);

        result = tryParseRemoveAllCountersFromSelf(effectText, source);
        if (result != null) return claim("RemoveAllCountersFromSelf", result);

        // Must precede tryParseChooseCharacter: that parser matches the choose half and treats the
        // control gate as a detached secondary, which leaves both the play and the sacrifice
        // unresolved (it described this card as "ChooseCharacter / ? + IfControl(…: ?)").
        result = tryParseChooseTwoBzFwdPlayIfControl(effectText, source);
        if (result != null) return claim("ChooseTwoBzFwdPlayIfControl", result);

        // Must precede tryParseChooseCharacter: that parser matches the choose half alone and
        // returns, silently discarding the "At the end of your opponent's turn, …" clause.
        result = tryParseChooseThenEndOfOppTurnAction(effectText, source, xValue);
        if (result != null) return claim("ChooseThenEndOfOppTurnAction", result);

        // Must precede tryParseChooseTwoJointAction, which reads one filter per descriptor and so
        // loses the "in your Break Zone" that Xande 10-008L states once for both — it would take
        // the first Fire Forward off the field. Both were out of its reach until parseTargetAction
        // learned "play them onto the field" and "add them to your hand", at which point the joint
        // parser's guard (it needs a readable action) stopped holding them back.
        result = tryParseSelectNamedFromBzPlay(effectText);
        if (result != null) return claim("SelectNamedFromBzPlay", result);

        result = tryParseChooseTwoCostsFromBzPlayBoth(effectText);
        if (result != null) return claim("ChooseTwoCostsFromBzPlayBoth", result);

        // Same, for 17-071R Dorando: the bespoke parser is the one that has been reading it, and
        // its two allowances over one zone are what it was written for.
        result = tryParseChooseUpTo1EachInOwnBzToHand(effectText);
        if (result != null) return claim("ChooseUpTo1EachInOwnBzToHand", result);

        // Must precede tryParseChooseCharacter: that parser matches the first of the two choose
        // clauses alone and applies the effect to it, silently dropping the second (19-114L Cloud
        // broke a Forward of cost 4 or less and never one of cost 5 or more). Placed here, after
        // every specific two-clause parser, because its descriptors are broad enough to claim
        // their texts.
        result = tryParseChooseTwoJointAction(effectText, source);
        if (result != null) return claim("ChooseTwoJointAction", needingBothSets(effectText, result));

        // Must precede tryParseChooseCharacter: that chain reads "as many … as you want" as an
        // unbounded choose and has nowhere to put the total-cost budget, so it would offer every
        // Forward on the board and break the lot.
        result = tryParseChooseForwardsTotalCostBreak(effectText);
        if (result != null) return claim("ChooseForwardsTotalCostBreak", result);

        // Must precede tryParseChooseCharacter: that chain reads one target description per choose,
        // so it takes the first half of Gnash 7-057R's "or" and breaks a cost-1 Forward while the
        // Monster the other half offered was never on the prompt.
        result = tryParseChooseEitherCostSpecBreak(effectText);
        if (result != null) return claim("ChooseEitherCostSpecBreak", result);

        // The general form of the line above, whose two halves may name different sides and any
        // filter the choose chain reads (30-026R Zenos). After it, so Gnash keeps his own parser,
        // and before tryParseChooseCharacter for the same reason. Declines unless both halves read.
        result = tryParseChooseOneFromEitherPool(effectText, source, xValue);
        if (result != null) return claim("ChooseOneFromEitherPool", result);

        // Must precede tryParseChooseCharacter for a related reason: that chain makes the whole
        // selection in one dialog and hands its followup an unordered set, with nothing to say
        // which pick takes which of the three amounts. It claimed this text and then found no
        // followup branch for the wording, so Palom's Meteor logged "followup not yet implemented"
        // and dealt nothing at all.
        result = tryParseChooseTieredDamage(effectText);
        if (result != null) return claim("ChooseTieredDamage", result);

        // Must precede tryParseChooseCharacter: that chain finds "choose 1 Forward" in the third
        // sentence and reads it on its own, dropping both the Forward given up and the cost that
        // pick is supposed to set — the user could take any Forward on the board.
        result = tryParseSelectOwnFwdToBzGainControlSameCost(effectText);
        if (result != null) return claim("SelectOwnFwdToBzGainControlSameCost", result);

        // The three "put from the field into the Break Zone this turn" gate forms. Each wraps an
        // arbitrary effect, and every parser below matches with find(), so any of them would claim
        // the gated effect and run it unconditionally — which is what all five cards carrying this
        // wording used to do. 24-024R Shiva (XVI) discarded at the end of every one of its
        // controller's turns, 15-035H Setzer and 15-100R Ragelise gained 《C》 unconditionally,
        // 22-060H Ghido lost its 3-counter branch to tryParsePlaceCounters claiming the base
        // sentence, and 16-021C Rain dealt its 9000 damage ungated.
        //
        // They sit this high — above tryParseChooseCharacter rather than beside the RFG gate far
        // below, which is otherwise their closest relative — because the gated effect may itself
        // be a choose, and that parser is dispatched at the top of this chain. Rain is exactly
        // that case; a leading-gate card whose effect is a choose would be the same bug again.
        //
        // Order within the three is load bearing. The "instead" and mid-sentence forms both open
        // with a plain effect that the leading form cannot see past, so the leading form must not
        // be given first refusal on them; and "instead" precedes the mid-sentence form because the
        // latter's lead-clause shape also matches Ghido's text.
        // The same shape as the three gates above and dispatched with them: a ceiling on the
        // opponent's damage wrapping an arbitrary effect (29-013H Bahamut), which the effect
        // parsers below would otherwise claim out of the middle of the sentence and run ungated.
        result = tryParseIfOpponentDamageAtMost(effectText, source);
        if (result != null) return claim("IfOpponentDamageAtMost", result);
        result = tryParseIfSelfDamageAtMost(effectText, source);
        if (result != null) return claim("IfSelfDamageAtMost", result);

        // Anchored "Shuffle your deck, then <effect>". Must precede tryParsePlaySourceOntoField,
        // which find()s "play it onto the field" out of 16-020L Luso's reveal and resolves "it" as
        // Luso returning from a Break Zone it is not in.
        // Anchored; ahead of the find()-ing shuffle readers, which took 15-109R Ultros's "shuffle
        // your deck. Then, reveal … Play 1 Card Name Ultros" and ran the shuffle alone.
        result = tryParseShuffleThenRevealPlayNamedRestBottom(effectText, source);
        if (result != null) return claim("ShuffleThenRevealPlayNamedRestBottom", result);
        result = tryParseShuffleDeckThen(effectText, source);
        if (result != null) return claim("ShuffleDeckThen", result);
        // Must precede tryParseShuffleDeck, which find()s the opening and drops the free cast.
        result = tryParseShuffleThenRevealTopCastSummonFreeRestBz(effectText);
        if (result != null) return claim("ShuffleThenRevealTopCastSummonFreeRestBz", result);

        // Anchored "<discard>. If the discarded card is Category X, <effect>." Must precede the
        // DrawCards parsers, which find() the draw/discard and drop the gated payoff (20-113R Porom),
        // and GAIN_CRYSTAL, which would find() the payoff and run it ungated.
        result = tryParseDiscardThenIfDiscardedCategory(effectText, source);
        if (result != null) return claim("DiscardThenIfDiscardedCategory", result);
        // The card-type sibling, for the same reason: DrawCards find()s "draw 1 card" off the
        // front and drops the discard with the payoff (28-113R Leonora).
        result = tryParseDiscardThenIfDiscardedType(effectText, source);
        if (result != null) return claim("DiscardThenIfDiscardedType", result);
        result = tryParseDiscardThenIfAnyDiscardedCategory(effectText, source);
        if (result != null) return claim("DiscardThenIfAnyDiscardedCategory", result);
        // The discard came before this text (30-008C Zidane's payoff). Must precede DrawCards for
        // the same reason as its siblings above.
        result = tryParseEffectThenIfDiscardedCategory(effectText, source);
        if (result != null) return claim("EffectThenIfDiscardedCategory", result);

        result = tryParseIfPutFromFieldToBzThisTurnInstead(effectText, source);
        if (result != null) return claim("IfPutFromFieldToBzThisTurnInstead", result);

        result = tryParseIfPutFromFieldToBzThisTurn(effectText, source);
        if (result != null) return claim("IfPutFromFieldToBzThisTurn", result);

        result = tryParseIfPutFromFieldToBzThisTurnMidGate(effectText, source);
        if (result != null) return claim("IfPutFromFieldToBzThisTurnMidGate", result);

        // Must precede tryParseChooseCharacter: its zone group switches a selection between the
        // field and a Break Zone rather than spanning both, so the one shared allowance this text
        // states cannot survive that route.
        result = tryParseChooseOppFwdsOrOwnBzFwdsRfg(effectText);
        if (result != null) return claim("ChooseOppFwdsOrOwnBzFwdsRfg", result);

        // Must precede tryParseChooseCharacter: Arciela 18-128H's Fire arm contains a whole
        // choose-and-damage sentence, which that parser finds in the middle of the ability and
        // runs with neither the reveal nor the count in front of it.
        result = tryParseRevealHandElementThresholds(effectText, source);
        if (result != null) return claim("RevealHandElementThresholds", result);

        // Must precede tryParseChooseCharacter, for the same reason as the parser above: 10-072L
        // Shantotto's cost-2-or-less tier is a whole choose sentence, found and run without a reveal.
        result = ActionResolverSearch.tryParseRevealTopDeckCostTiers(effectText, source);
        if (result != null) return claim("RevealTopDeckCostTiers", result);

        // Must precede tryParseChooseCharacter, which finds each one's opening "Choose … Summon in
        // your Break Zone" and runs it with the rest of the ability unread: 3-126H chose four
        // Summons and did nothing with them, and 22-066C chose one and neither made it castable
        // nor reduced its cost. Each is a multi-sentence pattern, so it claims nothing but its own
        // printing.
        result = tryParseChooseSummonFromBzToHandWithCostReduction(effectText);
        if (result != null) return claim("ChooseSummonFromBzToHandWithCostReduction", result);

        result = tryParseChooseNSummonsBzPickOneHandRestRfg(effectText);
        if (result != null) return claim("ChooseNSummonsBzPickOneHandRestRfg", result);

        result = tryParseChooseSummonInBzCastable(effectText);
        if (result != null) return claim("ChooseSummonInBzCastable", result);

        // Must precede ChooseCharacter, which claims the whole text and reads the last sentence as
        // the caster's own play (3-071H Chaos, Walker of the Wheel).
        result = tryParseBreakThenOpponentMayPlayIfBroken(effectText, source, xValue);
        if (result != null) return claim("BreakThenOpponentMayPlayIfBroken", result);

        // Must precede ChooseCharacter, which find()s 16-051L Cecil's "choose up to 2 Backups.
        // Activate them." out of the trigger behind his play and runs it with no play and no
        // Category IV check. Must precede PlayFromHand too, whose find() drops that trigger.
        result = tryParsePlayFromHandThenWhenItEntersIf(effectText, source, xValue);
        if (result != null) return claim("PlayFromHandThenWhenItEntersIf", result);

        // Must precede ChooseCharacter, which would look for the Summon on the field.
        result = tryParseChooseStackSummonDamageIncreases(effectText);
        if (result != null) return claim("ChooseStackSummonDamageIncreases", result);

        result = tryParseChooseCharacter(effectText, source, xValue);
        if (result != null) return claim("ChooseCharacter", withAiTargetPreference(effectText, source, result));

        result = tryParseIfSelfFwdReceivedDamageDraw(effectText, source);
        if (result != null) return claim("IfSelfFwdReceivedDamageDraw", result);

        result = tryParseElementChange(effectText, source);
        if (result != null) return claim("ElementChange", result);

        result = tryParseDelayedEffect(effectText);
        if (result != null) return claim("DelayedEffect", result);

        result = tryParsePlayerCannotCastSummons(effectText);
        if (result != null) return claim("PlayerCannotCastSummons", result);

        // Must precede tryParseCannotBeChosenStandalone: that parser matches with find() and would
        // claim this text off the protection clause quoted inside it, applying the grant and
        // silently dropping the "power becomes N" half (23-100L Young Excenmille).
        result = tryParseSelfGainsAndBasePowerBecomesPermanent(effectText, source);
        if (result != null) return claim("SelfGainsAndBasePowerBecomesPermanent", result);

        // Alongside the parser above for the same reason: the quoted permission it hands out is
        // what tryParseCannotBeChosenStandalone and the multi-attack readers would each claim a
        // piece of. Order between the two is free -- one ends in a power clause, the other in the
        // quote itself -- but they read as a pair.
        result = tryParseSelfGainsTraitsAndQuotedPermanent(effectText, source);
        if (result != null) return claim("SelfGainsTraitsAndQuotedPermanent", result);

        // Must precede tryParseCannotBeChosenStandalone: that parser matches with find() and would
        // claim this text off its opening clause, applying an opponent-scoped shield in place of the
        // symmetric one the sentence asks for and dropping the trait grant that follows.
        result = tryParseSelfCannotBeChosenByAnyAndGainsTraits(effectText, source);
        if (result != null) return claim("SelfCannotBeChosenByAnyAndGainsTraits", result);

        result = tryParseAllOwnGainCannotBeChosen(effectText);
        if (result != null) return claim("AllOwnGainCannotBeChosen", result);

        // Must precede tryParseCannotBeChosenStandalone: that parser matches with find() and would
        // stop at "abilities", reading Jack Garland 27-111L's Job-limited shield as a blanket one.
        result = tryParseCannotBeChosenByNamedJobAbilities(effectText, source);
        if (result != null) return claim("CannotBeChosenByNamedJobAbilities", result);

        // Must precede tryParseCannotBeChosenStandalone for the same reason: Capricious Thief
        // 2-059C's "… during your opponent's turn." would lose its window there.
        result = tryParseCannotBeChosenDuringTurn(effectText, source);
        if (result != null) return claim("CannotBeChosenDuringTurn", result);

        // Must precede tryParseCannotBeChosenStandalone too: it reads the quotation of Vrtra
        // 26-085L's grant as a this-turn shield and drops "until the end of your opponent's turn".
        result = tryParseSelfGainsCannotBeChosenUntilOppTurnEnd(effectText, source);
        if (result != null) return claim("SelfGainsCannotBeChosenUntilOppTurnEnd", result);

        // Must precede tryParseCannotBeChosenStandalone: its named arm finds 18-050L Yuffie's
        // quotation alone, a this-turn shield, and drops the +1000 power with the duration.
        result = tryParseSelfGainsPowerAndCannotBeChosenUntilOppTurnEnd(effectText, source);
        if (result != null) return claim("SelfGainsPowerAndCannotBeChosenUntilOppTurnEnd", result);

        // 25-102C Rosa and 21-121L Warrior of Light: the source and the Card Names, or the Forwards
        // of a cost, gain the quoted shield together. Beside its kin ahead of the standalone shields.
        result = tryParseSelfAndOthersGainCannotBeChosenUntilEot(effectText, source);
        if (result != null) return claim("SelfAndOthersGainCannotBeChosenUntilEot", result);

        // Must precede tryParseCannotBeChosenStandalone: its named arm finds the quotation of 14-065L
        // Cloud's "gains +1000 power and "Cloud cannot be chosen …"" alone and drops the power.
        result = tryParseSelfGainsPowerAndCannotBeChosenUntilEot(effectText, source);
        if (result != null) return claim("SelfGainsPowerAndCannotBeChosenUntilEot", result);

        // Must precede tryParseCannotBeChosenStandalone, which would take 3-051R Eight's shield and
        // drop "and the next damage dealt to him becomes 0".
        result = tryParseSelfCannotBeChosenAndNextDamageZero(effectText, source);
        if (result != null) return claim("SelfCannotBeChosenAndNextDamageZero", result);

        result = tryParseCannotBeChosenStandalone(effectText, source);
        if (result != null) return claim("CannotBeChosenStandalone", result);

        result = tryParseCannotBecomeDullOpp(effectText, source);
        if (result != null) return claim("CannotBecomeDullOpp", result);

        result = tryParseCannotBeReturnedToHandOpp(effectText, source);
        if (result != null) return claim("CannotBeReturnedToHandOpp", result);

        result = tryParseCharactersCannotBeReturnedToHandOpp(effectText);
        if (result != null) return claim("CharactersCannotBeReturnedToHandOpp", result);

        result = tryParseCannotBePutIntoBzOpp(effectText, source);
        if (result != null) return claim("CannotBePutIntoBzOpp", result);

        result = tryParseStandaloneCannotAttackOrBlock(effectText, source);
        if (result != null) return claim("StandaloneCannotAttackOrBlock", result);

        result = tryParseNegateAllDamage(effectText);
        if (result != null) return claim("NegateAllDamage", result);

        result = tryParsePlayerNextDamageZeroRedirect(effectText);
        if (result != null) return claim("PlayerNextDamageZeroRedirect", result);

        result = tryParsePlayerNextDamageZero(effectText);
        if (result != null) return claim("PlayerNextDamageZero", result);

        result = tryParseCancelAutoAbilityAndDamageIfForward(effectText);
        if (result != null) return claim("CancelAutoAbilityAndDamageIfForward", result);

        result = tryParseRedirectChosenTarget(effectText, source);
        if (result != null) return claim("RedirectChosenTarget", result);

        // Ahead of the cancel family it borrows its shape from: this text ends in "triggers the
        // same auto-ability" rather than "Cancel its effect", so neither claims the other, but the
        // two belong together.
        result = tryParseCopyChosenAutoAbilityOnStack(effectText, source);
        if (result != null) return claim("CopyChosenAutoAbilityOnStack", result);

        result = tryParseCancelAutoAbilityTriggeredFrom(effectText);
        if (result != null) return claim("CancelAutoAbilityTriggeredFrom", result);

        result = tryParseChosenAutoAbilitySourceToBreakZone(effectText, source);
        if (result != null) return claim("ChosenAutoAbilitySourceToBreakZone", result);

        result = tryParseDelayedReturnSelfFromBreakZone(effectText, source);
        if (result != null) return claim("DelayedReturnSelfFromBreakZone", result);

        // Must precede DealPlayerDamageToOpponent, whose subject would run across both of this
        // text's earlier sentences and deal Cloud's damage with nothing cancelled.
        result = tryParseCancelOpponentAbilityChoosingSelf(effectText, source);
        if (result != null) return claim("CancelOpponentAbilityChoosingSelf", result);

        result = tryParseCancelAbilityOnStack(effectText);
        if (result != null) return claim("CancelAbilityOnStack", result);

        result = tryParseCancelChosenTargetUnlessPay(effectText);
        if (result != null) return claim("CancelChosenTargetUnlessPay", result);

        result = tryParseCancelChosenTargetUnlessDiscard(effectText);
        if (result != null) return claim("CancelChosenTargetUnlessDiscard", result);

        // Anchored, so it only claims an ability that is nothing but the action; the target is
        // the triggering card, preloaded by AutoAbilityTriggers.
        result = tryParseTriggeredDamageInsteadIfEnteredUnpaid(effectText);
        if (result != null) return claim("TriggeredDamageInsteadIfEnteredUnpaid", result);

        result = tryParseTriggeredTargetAction(effectText, xValue);
        if (result != null) return claim("TriggeredTargetAction", result);

        // Claimed only as the whole effect of the source's own enters-field watcher; see the
        // parser for why it cannot stand on the chain unqualified.
        result = tryParseWatcherEnteringCardGrant(effectText, source);
        if (result != null) return claim("WatcherEnteringCardGrant", result);
        // Must precede tryParseStandaloneItPowerBoostUntil, which reads "it" as the source and
        // boosted 26-006C Zack himself rather than the Forward that arrived.
        result = tryParseWatcherEnteredForwardGrant(effectText, source);
        if (result != null) return claim("WatcherEnteredForwardGrant", result);
        // Must precede tryParseStandaloneItPowerBoostUntil for the same reason: "it" is the Forward
        // that attacked (1-187S Cloud), not the watcher.
        result = tryParseWatcherAttackerGrant(effectText, source);
        if (result != null) return claim("WatcherAttackerGrant", result);
        result = tryParseWatcherBreakEnteringForward(effectText, source);
        if (result != null) return claim("WatcherBreakEnteringForward", result);

        result = tryParseCancelChosenTargetBare(effectText);
        if (result != null) return claim("CancelChosenTargetBare", result);

        result = tryParseCancelTriggeringSummon(effectText);
        if (result != null) return claim("CancelTriggeringSummon", result);

        // Must precede tryParseIfOppNotPayAction, which matches the same opening with find():
        // this payoff lands on the printing card, not on a preloaded target.
        result = tryParseIfOppNotPaySourceCannotBeBroken(effectText, source);
        if (result != null) return claim("IfOppNotPaySourceCannotBeBroken", result);

        result = tryParseIfOppNotPayAction(effectText);
        if (result != null) return claim("IfOppNotPayAction", result);

        // Shares its opening two sentences with tryParseCancelChosenRevealTopIfType; both are
        // end-anchored on their own tail, so either order is safe, but they belong together.
        result = tryParseRevealTopToHandIfTypeElseTopOrBottom(effectText);
        if (result != null) return claim("RevealTopToHandIfTypeElseTopOrBottom", result);

        result = tryParseCancelChosenRevealTopIfType(effectText);
        if (result != null) return claim("CancelChosenRevealTopIfType", result);

        result = tryParseCancelChosenMillTopIfNotType(effectText);
        if (result != null) return claim("CancelChosenMillTopIfNotType", result);

        result = tryParseCancelChosenMillBothIfSameType(effectText);
        if (result != null) return claim("CancelChosenMillBothIfSameType", result);

        result = tryParseCancelSummonTargetingMyCharacter(effectText);
        if (result != null) return claim("CancelSummonTargetingMyCharacter", result);

        // Must precede tryParseCancelStackEntry: the two share their first sentence, and that
        // parser find()s on it, so it would cancel 29-012H Neon's chosen effect outright instead
        // of letting it resolve with its damage blanked.
        result = tryParseChooseStackEntryZeroItsDamage(effectText);
        if (result != null) return claim("ChooseStackEntryZeroItsDamage", result);

        result = tryParseCancelStackEntry(effectText);
        if (result != null) return claim("CancelStackEntry", result);

        result = tryParseDullAllOppFwdsPowerLeSource(effectText, source);
        if (result != null) return claim("DullAllOppFwdsPowerLeSource", result);

        result = tryParseRevealTopBreakSameCostAddToHand(effectText);
        if (result != null) return claim("RevealTopBreakSameCostAddToHand", result);

        // Must precede tryParseAllFieldEffect. Every parser below matches with find(), so the
        // "break all …" tail of a delayed clause would be claimed here and run immediately,
        // silently discarding the "at the end of your opponent's turn" that governs it.
        result = tryParseEndOfOppTurnDelayedEffect(effectText, source);
        if (result != null) return claim("EndOfOppTurnDelayedEffect", result);

        result = tryParsePlaceCounterOnAllForwards(effectText);
        if (result != null) return claim("PlaceCounterOnAllForwards", result);

        // Must precede tryParseAllFieldEffect: that one matches with find() and would claim the
        // sweep sentence on its own, silently dropping the draw that counts what the sweep woke up.
        result = tryParseAllFieldActivateThenDraw(effectText, source);
        if (result != null) return claim("AllFieldActivateThenDraw", result);

        // Must precede tryParseAllFieldEffect: that one refuses a power filter rather than
        // dropping it, so this is the only parser that reads 14-062L's sweep and the payoff
        // counting what it broke.
        // Ahead of the sentence-by-sentence fallback, which ran 17-079L's naming alone and dropped
        // the sweep it names for.
        result = tryParseNameJobBreakNamedOrJob(effectText, source);
        if (result != null) return claim("NameJobBreakNamedOrJob", result);

        result = tryParseBreakForwardsBelowSelfPower(effectText, source);
        if (result != null) return claim("BreakForwardsBelowSelfPower", result);

        // Must precede tryParseAllFieldEffect, and every other find() parser below it: those claim
        // the base sentence on its own and discard the "If …, … instead" that replaces it. 16-140S
        // Sin is the one that showed it — AllFieldEffect read her opening sweep and dropped the
        // clause sparing her controller's own Forwards at 6 damage. Safe this early because the
        // pattern is anchored end to end and the parser declines unless the condition and both
        // halves are separately understood.
        result = tryParseEffectThenConditionalInstead(effectText, source, xValue);
        if (result != null) return claim("EffectThenConditionalInstead", result);

        // Ahead of every mass-power parser: this text carries "all the Forwards opponent controls
        // lose 7000 power" inside a branch, and those matchers are unanchored — AllFieldPowerBoost
        // claimed it and applied the loss with the reveal and the condition never read.
        //
        // Must also precede tryParseRevealTopDeck just below, which reads the same
        // "Reveal the top card … If it is X, …" shape more generally and would claim this text
        // first, resolving its branches as bare effects and losing the Forward/otherwise split.
        result = tryParseRevealOpponentTopBranchOnType(effectText);
        if (result != null) return claim("RevealOpponentTopBranchOnType", result);

        // Must precede tryParseAllFieldEffect. "Reveal the top card of your deck. If it is X,
        // <sweep>." puts a sweep in the middle of a sentence, and a find() parser reaching in
        // takes it out from behind its condition and runs it unconditionally — 9-120L Rosa
        // activated every Forward her controller had with no reveal and no Water check, 19-069R
        // dulled and froze the opponent's whole board off its *second* branch. This parser was
        // 750 lines below the sweep and never got the chance. It reads the header and every
        // clause or declines, so hoisting it cannot claim a text it only half understands.
        result = tryParseRevealTopDeck(effectText, source);
        if (result != null) return claim("RevealTopDeck", result);

        // Must precede tryParseAllFieldEffect for the same reason, and 11-035R Setzer is the
        // printing that showed it: the sweep in his odd branch was being lifted out from behind
        // its condition and run every time the ability was used.
        result = tryParseRevealCostParityEffects(effectText, source);
        if (result != null) return claim("RevealCostParityEffects", result);

        // Must precede tryParseAllFieldEffect: that one claims the sweep on its own under find()
        // and drops the draw joined to it by "and".
        result = tryParseAllFieldEffectAndDraw(effectText);
        if (result != null) return claim("AllFieldEffectAndDraw", result);

        // Same reason, for any other clause joined by "and" (23-121L Cait Sith's discard). Must
        // also precede tryParseOpponentDiscard and its kind, which take the tail under find().
        result = tryParseAllFieldEffectAndThen(effectText, source);
        if (result != null) return claim("AllFieldEffectAndThen", result);

        // Must precede tryParseAllFieldEffect for the same reason: 3-147L Zodiark's per-Forward
        // self-damage follows the sweep sentence and was dropped.
        result = tryParseBreakAllThenSelfDamagePerBroken(effectText);
        if (result != null) return claim("BreakAllThenSelfDamagePerBroken", result);

        // Must precede tryParseAllFieldEffect for the same reason: the sweep sentence is read whole
        // and "They gain …" after it was dropped (17-017H Sabin, 5-099H Illua).
        result = tryParseAllFieldEffectThenTheyGain(effectText, source);
        if (result != null) return claim("AllFieldEffectThenTheyGain", result);

        result = tryParseAllFieldEffect(effectText);
        if (result != null) return claim("AllFieldEffect", result);

        result = tryParseFieldPowerGrantPassive(effectText, source);
        if (result != null) return claim("FieldPowerGrantPassive", result);

        // Must follow the grant guard above, which reads the same "If you have N or more … in your
        // Break Zone," opening: a grant behind that condition is applied out of fieldPowerGrants()
        // and keeps its no-op handling, so only the non-grant payoffs reach here. Must precede the
        // payoff parsers far below (OpponentDiscard at ~1400, CastSummonFromHandFree at ~1470),
        // each of which find()s its own verb and would run it with the condition dropped.
        result = tryParseBreakZoneCountGate(effectText, source, xValue);
        if (result != null) return claim("BreakZoneCountGate", result);
        if (breakZoneCountGateUnreadable(effectText, source, xValue)) return null;

        result = tryParseAllForwardsSameElementAsNamedPowerBoost(effectText);
        if (result != null) return claim("AllForwardsSameElementAsNamedPowerBoost", result);

        result = tryParsePartyForwardsPowerBoost(effectText);
        if (result != null) return claim("PartyForwardsPowerBoost", result);

        result = tryParsePartyForwardsGainCannotBeBroken(effectText);
        if (result != null) return claim("PartyForwardsGainCannotBeBroken", result);

        // Must precede tryParseAllFieldPowerBoost only for tidiness -- that pattern needs a power
        // figure and cannot claim a trait-only strip -- but the two describe the same board, so
        // they are kept together.
        result = tryParseAllOppForwardsLoseTraitsEot(effectText);
        if (result != null) return claim("AllOppForwardsLoseTraitsEot", result);

        // Must precede tryParseAllFieldPowerBoost: that pattern carries an element and a category
        // group of its own and reads them as a conjunction, which is the wrong reading of the two
        // sets Graff 13-057H joins with "and". It cannot in fact claim Graff's sentence today —
        // it wants the verb straight after the noun phrase — so this is precedence for the reader,
        // and insurance against that pattern ever being loosened.
        result = tryParseAllElementAndCategoryPowerBoost(effectText);
        if (result != null) return claim("AllElementAndCategoryPowerBoost", result);

        // Must precede tryParseAllFieldPowerBoost, which find()s the loss in 8-135H Ark's first
        // sentence and would read the draw that counts off it as a sentence of its own.
        result = tryParseAllForwardsLosePowerDrawPerZeroed(effectText);
        if (result != null) return claim("AllForwardsLosePowerDrawPerZeroed", result);

        result = tryParseAllFieldPowerBoost(effectText);
        if (result != null) return claim("AllFieldPowerBoost", result);

        // Must precede every power parser below it. Tenzen 24-115R states three payloads on one
        // filtered set, and each of those reads with find(): the job-or-name boost would claim
        // the "+3000 power" and drop the Brave and the attack permission, and the mass keyword
        // grant would then never see the sentence at all.
        result = tryParseUntilEotAllJobCardNameGainPowerTraitsAbility(effectText);
        if (result != null) return claim("UntilEotAllJobCardNameGainPowerTraitsAbility", result);

        result = tryParseAllFieldJobCardNamePowerBoost(effectText);
        if (result != null) return claim("AllFieldJobCardNamePowerBoost", result);

        result = tryParseTwoCardNamesPowerBoost(effectText);
        if (result != null) return claim("TwoCardNamesPowerBoost", result);

        result = tryParseAllFieldJobPowerBoost(effectText);
        if (result != null) return claim("AllFieldJobPowerBoost", result);

        // Beside its Job twin, and after it: the two name disjoint filters, so neither can take
        // the other's text and this position is for reading order rather than precedence.
        result = tryParseAllFieldCardNamePowerBoost(effectText);
        if (result != null) return claim("AllFieldCardNamePowerBoost", result);

        result = tryParseAllFieldJobKeywordGrant(effectText);
        if (result != null) return claim("AllFieldJobKeywordGrant", result);

        result = tryParseAllFieldKeywordGrant(effectText);
        if (result != null) return claim("AllFieldKeywordGrant", result);

        // The quoted-protection twin of the grant above. Ordered after it and not before: the
        // two share their whole opening and differ only in what follows "gain", so whichever
        // runs first has to be the one that cannot claim the other's text — this one is anchored
        // whole and requires a quote, the keyword one scans with find().
        // Must precede tryParseAllFieldQuotedProtectionGrant, which matches this sentence shape
        // but only resolves a quotation that is a protection. It declines this one, so the
        // ordering is belt-and-braces rather than load-bearing — but the two read the same text,
        // and whichever is first should be the one that can answer for it.
        result = tryParseAllOwnForwardsGainQuotedAbilityEot(effectText);
        if (result != null) return claim("AllOwnForwardsGainQuotedAbilityEot", result);

        result = tryParseAllFieldQuotedProtectionGrant(effectText);
        if (result != null) return claim("AllFieldQuotedProtectionGrant", result);

        result = tryParseUntilEotDualPowerShift(effectText);
        if (result != null) return claim("UntilEotDualPowerShift", result);

        // Must precede UntilEotAllFieldPowerBoost: that pattern stops at the power amount and
        // scans with find(), so it claims this sentence's "+N power" and drops the per-damage
        // multiplier behind it.
        result = tryParseUntilEotAllFieldPowerPerSelfDamage(effectText);
        if (result != null) return claim("UntilEotAllFieldPowerPerSelfDamage", result);

        // Must precede UntilEotAllFieldPowerBoost for the same reason: 2-087R Hashmal's "+1000
        // power" is found in the second sentence and the naming, and the named grant, are dropped.
        result = tryParseNameJobOrElementAllForwardsBoost(effectText);
        if (result != null) return claim("NameJobOrElementAllForwardsBoost", result);

        result = tryParseUntilEotAllFieldPowerForEvery(effectText);
        if (result != null) return claim("UntilEotAllFieldPowerForEvery", result);

        // Must precede UntilEotAllFieldPowerBoost, which stops at the first half's power amount.
        result = tryParseUntilEotAllFieldPowerAndSelfGains(effectText, source);
        if (result != null) return claim("UntilEotAllFieldPowerAndSelfGains", result);

        result = tryParseUntilEotAllFieldPowerBoost(effectText);
        if (result != null) return claim("UntilEotAllFieldPowerBoost", result);

        result = tryParseReturnAllToHand(effectText);
        if (result != null) return claim("ReturnAllToHand", result);

        result = tryParseStandalonePowerBoostAndAttackTrigger(effectText, source);
        if (result != null) return claim("StandalonePowerBoostAndAttackTrigger", result);

        result = tryParseStandalonePowerBoostAndCannotBeChosen(effectText, source);
        if (result != null) return claim("StandalonePowerBoostAndCannotBeChosen", result);

        result = tryParseStandaloneGainsTraitsAndCannotBeBlocked(effectText, source);
        if (result != null) return claim("StandaloneGainsTraitsAndCannotBeBlocked", result);

        result = tryParseStandaloneGainsTraitsAndCannotBeBlockedTrailing(effectText, source);
        if (result != null) return claim("StandaloneGainsTraitsAndCannotBeBlockedTrailing", result);

        result = tryParseStandaloneGainsCannotBeBlocked(effectText, source);
        if (result != null) return claim("StandaloneGainsCannotBeBlocked", result);

        result = tryParseSelfBasePowerBecomesUntil(effectText, source);
        if (result != null) return claim("SelfBasePowerBecomesUntil", result);

        result = tryParseStandalonePowerBoostUntil(effectText, source);
        if (result != null) return claim("StandalonePowerBoostUntil", result);

        result = tryParseStandaloneDoublePowerUntil(effectText, source);
        if (result != null) return claim("StandaloneDoublePowerUntil", result);

        result = tryParseStandaloneDoublesItsPowerUntil(effectText, source);
        if (result != null) return claim("StandaloneDoublesItsPowerUntil", result);

        result = tryParseStandaloneDoublePowerMainPhaseNextTurn(effectText, source);
        if (result != null) return claim("StandaloneDoublePowerMainPhaseNextTurn", result);

        result = tryParseStandalonePowerReduceUntil(effectText, source);
        if (result != null) return claim("StandalonePowerReduceUntil", result);

        result = tryParseFieldSelfPowerBoost(effectText, source);
        if (result != null) return claim("FieldSelfPowerBoost", result);

        result = tryParseDoubleOutgoingDamageThisTurn(effectText, source);
        if (result != null) return claim("DoubleOutgoingDamageThisTurn", result);

        result = tryParseDoubleOutgoingDamageThisTurnAlt(effectText, source);
        if (result != null) return claim("DoubleOutgoingDamageThisTurnAlt", result);

        result = tryParseSelfOutgoingDmgBoostThisTurn(effectText, source);
        if (result != null) return claim("SelfOutgoingDmgBoostThisTurn", result);

        result = tryParseGainOutgoingDmgBoostUntilEot(effectText, source);
        if (result != null) return claim("GainOutgoingDmgBoostUntilEot", result);

        result = tryParseActivateSelfAndSelfGains(effectText, source);
        if (result != null) return claim("ActivateSelfAndSelfGains", result);

        result = tryParseGainsQuotedFieldAbilityUntilEot(effectText, source);
        if (result != null) return claim("GainsQuotedFieldAbilityUntilEot", result);

        result = tryParseGainsQuotedTriggerUntilEndOfYourNextTurn(effectText, source);
        if (result != null) return claim("GainsQuotedTriggerUntilEndOfYourNextTurn", result);

        // Must precede the permanent grant parsers below: they anchor on "[Self] gains "…"" and
        // would claim 17-133S Scarmiglione's sentence off its second half, granting a clause still
        // reading "of the named Element" — which no reader matches, so the doubler would be inert
        // and the naming would never be asked for.
        result = tryParseNameElementThenGainsQuotedPermanent(effectText, source);
        if (result != null) return claim("NameElementThenGainsQuotedPermanent", result);

        // Beside its quoted-only sibling below, and ahead of it: that one is anchored on a double
        // quote straight after "gains", which this sentence does not have, so the order is for
        // the reader rather than load-bearing.
        result = tryParseGainsKeywordsAndQuotedAbilityPermanent(effectText, source);
        if (result != null) return claim("GainsKeywordsAndQuotedAbilityPermanent", result);

        result = tryParseGainsQuotedAbilitiesPermanent(effectText, source);
        if (result != null) return claim("GainsQuotedAbilitiesPermanent", result);

        result = tryParseSelfPowerBoostPermanent(effectText, source);
        if (result != null) return claim("SelfPowerBoostPermanent", result);

        result = tryParseUntilEotGainsPowerTraitsAndQuoted(effectText, source);
        if (result != null) return claim("UntilEotGainsPowerTraitsAndQuoted", result);

        result = tryParseDoubleOpponentIncomingDamageThisTurn(effectText);
        if (result != null) return claim("DoubleOpponentIncomingDamageThisTurn", result);

        result = tryParseAllForwardIncomingDmgIncreaseThisTurn(effectText);
        if (result != null) return claim("AllForwardIncomingDmgIncreaseThisTurn", result);

        result = tryParseChooseForwardDoubleIncomingThisTurn(effectText);
        if (result != null) return claim("ChooseForwardDoubleIncomingThisTurn", result);

        result = tryParseChooseForwardDoubleNextOutgoing(effectText);
        if (result != null) return claim("ChooseForwardDoubleNextOutgoing", result);

        result = tryParseDoublePlayerAbilityOutgoingThisTurn(effectText);
        if (result != null) return claim("DoublePlayerAbilityOutgoingThisTurn", result);

        result = tryParseStandaloneSelfBoostForEachCrystal(effectText, source);
        if (result != null) return claim("StandaloneSelfBoostForEachCrystal", result);

        // Must precede tryParseSelfBoostEotPrefix and tryParseStandaloneSelfBoost below: both read
        // the same "<Name> gains +N power … until end of turn" frame and would hand out a flat
        // boost, dropping the "for each …" multiplier that is the whole effect.
        result = tryParseStandaloneSelfBoostForEachControlled(effectText, source);
        if (result != null) return claim("StandaloneSelfBoostForEachControlled", result);

        // Same frame, distinct-Element multiplier. Mutually exclusive with the parser above, but
        // subject to the same "must precede the flat self-boost parsers" constraint.
        result = tryParseStandaloneSelfBoostForEachDistinctElement(effectText, source);
        if (result != null) return claim("StandaloneSelfBoostForEachDistinctElement", result);

        result = tryParseStandaloneItPowerBoostUntil(effectText, source);
        if (result != null) return claim("StandaloneItPowerBoostUntil", result);

        result = tryParseSelfPowerBoostAndActivate(effectText, source);
        if (result != null) return claim("SelfPowerBoostAndActivate", result);

        result = tryParseIfHandSizeSelfBoost(effectText, source);
        if (result != null) return claim("IfHandSizeSelfBoost", result);

        result = tryParseSelfBoostEotPrefix(effectText, source);
        if (result != null) return claim("SelfBoostEotPrefix", result);

        result = tryParseSelfAttacksPerOwnDamage(effectText, source);
        if (result != null) return claim("SelfAttacksPerOwnDamage", result);

        result = tryParseStandaloneSelfBoost(effectText, source);
        if (result != null) return claim("StandaloneSelfBoost", result);

        result = tryParseOppFieldEntryRfgInstead(effectText);
        if (result != null) return claim("OppFieldEntryRfgInstead", result);

        result = tryParseStandaloneSelfDullAndShield(effectText, source);
        if (result != null) return claim("StandaloneSelfDullAndShield", result);

        result = tryParseStandaloneSelfLosesAllAbilities(effectText, source);
        if (result != null) return claim("StandaloneSelfLosesAllAbilities", result);

        result = tryParseOppLoseJobsUntilEot(effectText);
        if (result != null) return claim("OppLoseJobsUntilEot", result);

        result = tryParseStandaloneSelfDull(effectText, source);
        if (result != null) return claim("StandaloneSelfDull", result);

        // The self-dull price in front of a "When you do so" payoff. Anchored over the whole
        // clause, so it claims nothing but that bare imperative; it exists so the sequence
        // parser above can resolve its primary half instead of dropping the cost.
        result = tryParseDullActiveYouControl(effectText, source, xValue);
        if (result != null) return claim("DullActiveYouControl", result);

        result = tryParseStandaloneShieldCannotBeBroken(effectText, source);
        if (result != null) return claim("StandaloneShieldCannotBeBroken", result);

        result = tryParseAllOwnForwardsNullifyAbilityDamage(effectText);
        if (result != null) return claim("AllOwnForwardsNullifyAbilityDamage", result);

        result = tryParseOwnJobOrNameNullifyAbilityDamage(effectText);
        if (result != null) return claim("OwnJobOrNameNullifyAbilityDamage", result);

        result = tryParseDoublecastFreeSummons(effectText);
        if (result != null) return claim("DoublecastFreeSummons", result);

        result = tryParseCastRfgCostCardThisTurn(effectText);
        if (result != null) return claim("CastRfgCostCardThisTurn", result);

        result = tryParseChooseCardRemovedBySourceToBz(effectText, source);
        if (result != null) return claim("ChooseCardRemovedBySourceToBz", result);

        result = tryParseAllForwardsCannotBlock(effectText);
        if (result != null) return claim("AllForwardsCannotBlock", result);

        result = tryParseForwardsOfCostCannotBlock(effectText);
        if (result != null) return claim("ForwardsOfCostCannotBlock", result);

        result = tryParseEndOfNextTurnIfCardOnFieldOppLoses(effectText);
        if (result != null) return claim("EndOfNextTurnIfCardOnFieldOppLoses", result);

        // Behind the scheduled form above, which prints this same clause as its tail.
        result = tryParseOpponentLosesTheGame(effectText);
        if (result != null) return claim("OpponentLosesTheGame", result);

        result = tryParseOppFwdsCannotBlockInferiorPower(effectText);
        if (result != null) return claim("OppFwdsCannotBlockInferiorPower", result);

        result = tryParseAllFwdsBlockedOnlyByLowerCostThisTurn(effectText);
        if (result != null) return claim("AllFwdsBlockedOnlyByLowerCostThisTurn", result);

        // Must precede tryParseOppFwdsLoseAllAbilitiesEot: that one anchors and so cannot claim
        // this longer text, but the two read the same opening and the specific one goes first.
        result = tryParseOppFwdsLoseAllAbilitiesAndPowerEot(effectText);
        if (result != null) return claim("OppFwdsLoseAllAbilitiesAndPowerEot", result);

        result = tryParseOppFwdsLoseAllAbilitiesEot(effectText);
        if (result != null) return claim("OppFwdsLoseAllAbilitiesEot", result);

        // The Character-wide sibling of the two above. Order against them is free rather than
        // load-bearing — all three anchor, and a sentence naming Forwards cannot match the one
        // naming Characters — but it belongs beside them so the family stays readable.
        result = tryParseOppCharactersLoseAllAbilitiesEot(effectText);
        if (result != null) return claim("OppCharactersLoseAllAbilitiesEot", result);

        result = tryParseOppFwdPowerBoostSuppressedThisTurn(effectText);
        if (result != null) return claim("OppFwdPowerBoostSuppressedThisTurn", result);

        result = tryParseOppFwdsLosePowerPerPlayCost(effectText);
        if (result != null) return claim("OppFwdsLosePowerPerPlayCost", result);

        result = tryParseStandaloneCannotBeBlocked(effectText, source);
        if (result != null) return claim("StandaloneCannotBeBlocked", result);

        // Must precede tryParseRevealSelectHandRfp: shares its three-sentence prefix and adds the
        // delayed return that makes the removal temporary.
        result = tryParseRevealSelectHandRfpUntilEndOfOppTurn(effectText);
        if (result != null) return claim("RevealSelectHandRfpUntilEndOfOppTurn", result);

        // Ahead of RevealSelectHandRfp, which shares the prefix and dropped the cast (14-127H).
        result = tryParseRevealSelectHandRfpCastableThisTurn(effectText);
        if (result != null) return claim("RevealSelectHandRfpCastableThisTurn", result);

        result = tryParseRevealSelectHandRfp(effectText);
        if (result != null) return claim("RevealSelectHandRfp", result);

        result = tryParseRevealSelectHandDiscard(effectText);
        if (result != null) return claim("RevealSelectHandDiscard", result);

        result = tryParseOpponentRandomHandRfp(effectText);
        if (result != null) return claim("OpponentRandomHandRfp", result);

        result = tryParseOpponentRandomHandToBottomDeck(effectText);
        if (result != null) return claim("OpponentRandomHandToBottomDeck", result);

        result = tryParseOpponentHandRfp(effectText);
        if (result != null) return claim("OpponentHandRfp", result);

        // Beside its per-type sibling, and both must precede the flat reveals below: those
        // read a count over one filter and would take "up to 1 Wind card and up to 1 Earth
        // card" for a single allowance, letting a player take two cards of one Element.
        result = tryParseRevealTopNAddPerElementQuota(effectText);
        if (result != null) return claim("RevealTopNAddPerElementQuota", result);

        result = tryParseRevealTopNAddOnePerTypeRestBz(effectText);
        if (result != null) return claim("RevealTopNAddOnePerTypeRestBz", result);

        result = tryParseRevealTopNAddUpToExcludingNameRestBz(effectText);
        if (result != null) return claim("RevealTopNAddUpToExcludingNameRestBz", result);

        // Ahead of the plain reveal-and-play parsers: they would match this text's first two
        // sentences and drop the Element/Job grant that the last one hangs on the played card.
        result = tryParseRevealPlayCategoryTypeRestShuffledBottomGrantElementJob(effectText);
        if (result != null) return claim("RevealPlayCategoryTypeRestShuffledBottomGrantElementJob", result);

        // Ahead of the remove-from-game parsers, whose lazy name group reads "1 card with Warp
        // among them" as a card name and claims the whole sentence.
        result = tryParseRevealTopNRemoveWarpCardPlaceCountersRestShuffledBottom(effectText);
        if (result != null) return claim("RevealTopNRemoveWarpCardPlaceCountersRestShuffledBottom", result);

        // Ahead of the plain bottom-of-deck reveals below, which would otherwise claim this text
        // and let the player order the leftovers that the card says to shuffle.
        result = tryParseRevealTopNAddUpToMatchingRestShuffledBottom(effectText);
        if (result != null) return claim("RevealTopNAddUpToMatchingRestShuffledBottom", result);

        // Ahead of every "rest to the bottom" reveal below: those end on "return the other cards
        // to the bottom of your deck", this one on "put the rest into the Break Zone", so the two
        // never compete — but it must stay ahead of parse()'s compound-sentence fallback, which
        // used to split this text and read the second sentence as a return-a-named-card.
        result = tryParseRevealTopNAddUpToMatchingRestBz(effectText);
        if (result != null) return claim("RevealTopNAddUpToMatchingRestBz", result);

        result = tryParseRevealTopNTypeToHand(effectText);
        if (result != null) return claim("RevealTopNTypeToHand", result);

        // Must precede PlayFromHand, whose find() claims the "Then, you may play …" tail.
        result = tryParseRevealAddThen(effectText, source, xValue);
        if (result != null) return claim("RevealAddThen", result);

        result = tryParseRevealTopNCategoryToHand(effectText);
        if (result != null) return claim("RevealTopNCategoryToHand", result);

        result = tryParseRevealTopNJobOrNameToHand(effectText);
        if (result != null) return claim("RevealTopNJobOrNameToHand", result);

        result = tryParseRevealTopNElementToHand(effectText);
        if (result != null) return claim("RevealTopNElementToHand", result);

        result = tryParseRevealAddToHandOrPlayOntoField(effectText);
        if (result != null) return claim("RevealAddToHandOrPlayOntoField", result);

        result = tryParseRevealPlayOntoFieldAndAddToHand(effectText);
        if (result != null) return claim("RevealPlayOntoFieldAndAddToHand", result);

        // Must precede tryParseReturnNamedToHand. 26-053L Bartz ends "and add the other cards to
        // your hand", which ADD_NAMED_TO_YOUR_HAND reads as a card literally named "the other
        // cards" — the whole reveal-and-play was discarded and Bartz did nothing. Safe this early
        // because this parser is fully anchored: it matches complete texts of one exact shape and
        // cannot claim a prefix of anything else.
        result = tryParseRevealPlayElementTypeCostOntoFieldRestBottom(effectText, xValue);
        if (result != null) return claim("RevealPlayElementTypeCostOntoFieldRestBottom", result);

        // Sits beside the parser above and is anchored the same way, so neither can take the
        // other's text: that one ends at "among them", this one is still reading a second
        // alternative there.
        result = tryParseRevealPlayTypeCostOrNamedCostRestBottom(effectText);
        if (result != null) return claim("RevealPlayTypeCostOrNamedCostRestBottom", result);

        // Must precede tryParseReturnNamedToHand: RETURN_NAMED_TO_OWNERS_HAND scans with find()
        // and takes the description in front of "to its owner's hand" for a card name, so
        // 13-081H Lightning's pile was looked for on the field under a name no card has.
        result = tryParseReturnRemovedBySourceToOwnersHand(effectText, source);
        if (result != null) return claim("ReturnRemovedBySourceToOwnersHand", result);

        // Must precede tryParseReturnNamedToHand: its "Add [name] to your hand" arm claimed
        // 17-137S Rydia off her last sentence, reading "the other" as a card name. That arm now
        // declines backward references, so this is belt and braces — but the three sentences are
        // one effect and the one that owns them should be the one asked first.
        result = tryParseSearchSummonsDiffCostOpponentSelects(effectText);
        if (result != null) return claim("SearchSummonsDiffCostOpponentSelects", result);

        // Ahead of ReturnNamedToHand, which read "1 Backup you control" as a card name.
        result = tryParseReturnOwnTypeToHand(effectText);
        if (result != null) return claim("ReturnOwnTypeToHand", result);

        // Must precede ReturnNamedToHand, which find()s the add and drops "at the end of the turn".
        result = tryParseAddSelfToHandAtEndOfTurn(effectText, source);
        if (result != null) return claim("AddSelfToHandAtEndOfTurn", result);

        // Must precede tryParseReturnNamedToHand, which find()s "add that Monster to your hand" in
        // 24-092R Gau's search. Anchored end to end, so it takes nothing else.
        result = tryParseDualSearchNameToFieldTypeToHand(effectText, xValue);
        if (result != null) return claim("DualSearchNameToFieldTypeToHand", result);

        result = tryParseReturnNamedToHand(effectText);
        if (result != null) return claim("ReturnNamedToHand", result);

        result = tryParseYouMayRemoveNamedFromGame(effectText, source);
        if (result != null) return claim("YouMayRemoveNamedFromGame", result);

        result = tryParseEndOfOppTurnPlayNamedOntoField(effectText, source);
        if (result != null) return claim("EndOfOppTurnPlayNamedOntoField", result);

        // Must precede tryParsePlaySourceOntoField: that parser matches with find() and its
        // expression ends at "onto the field", so it would claim this text as an immediate
        // Break-Zone play. Its pattern also carries a lookahead against the same wording.
        result = tryParseEndOfTurnPlayNamedOntoField(effectText, source);
        if (result != null) return claim("EndOfTurnPlayNamedOntoField", result);

        result = tryParseRemoveAllOppBzFromGame(effectText);
        if (result != null) return claim("RemoveAllOppBzFromGame", result);

        // Must precede tryParseRemoveNamedFromGame: that parser find()s a lazy name group and
        // claims this text off its middle clause, leaving the reveal and the cast permission behind.
        result = tryParseRevealTopNRfgOneCastableRestBottom(effectText);
        if (result != null) return claim("RevealTopNRfgOneCastableRestBottom", result);

        result = tryParseRemoveWarpCountersFromNamed(effectText, source);
        if (result != null) return claim("RemoveWarpCountersFromNamed", result);

        // Must precede tryParseRemoveNamedFromGame: that parser's lazy name group reads the whole
        // filter phrase ("up to 3 Job Warring Triad with different names in your Break Zone") as a
        // card name and then searches the field for it, so the family removed nothing. Must follow
        // tryParseRemoveAllOppBzFromGame, whose whole-zone wipe this would route through a dialog.
        // Must precede tryParseRemoveFromBreakZoneFromGame and tryParseRemoveNamedFromGame: this
        // is an either-or whose first branch is a Break Zone removal, and both of those match with
        // find(). tryParseRemoveNamedFromGame is the one that used to claim 11-138S Sephiroth,
        // reading "3 cards from your Break Zone" as a card name to look for on the field.
        result = tryParseEffectOrPutSelfToBreakZone(effectText, source);
        if (result != null) return claim("EffectOrPutSelfToBreakZone", result);

        result = tryParseRemoveFromBreakZoneFromGame(effectText, source);
        if (result != null) return claim("RemoveFromBreakZoneFromGame", result);

        // Both must precede tryParseRemoveNamedFromGame, which used to claim every one of these
        // sentences: its name group is lazy and matched with find(), so "all the Forwards" was read
        // as a card name, searched for on the field, and not found. Both of these are anchored, so
        // neither can take anything out of the middle of a longer text in turn.
        result = ActionResolverFieldAbility.tryParseRemoveAllFieldFromGame(effectText);
        if (result != null) return claim("RemoveAllFieldFromGame", result);

        result = ActionResolverFieldAbility.tryParseNameCardTypeRemoveOppBzFromGame(effectText);
        if (result != null) return claim("NameCardTypeRemoveOppBzFromGame", result);

        // Must precede RemoveNamedFromGame, which reads the removal and drops the grant (14-038H).
        result = ActionResolverPower.tryParseRemoveSelfThenEnteredForwardGainsPermanently(effectText, source);
        if (result != null) return claim("RemoveSelfThenEnteredForwardGainsPermanently", result);
        // Must precede RemoveNamedFromGame, which find()s the removal and drops "at the end of the
        // turn" — 20-130L Zenos was removed the moment he entered.
        result = tryParseRemoveSelfAtEndOfTurn(effectText, source);
        if (result != null) return claim("RemoveSelfAtEndOfTurn", result);
        result = tryParseNameElementSelfBecomesUntilEot(effectText, source);
        if (result != null) return claim("NameElementSelfBecomesUntilEot", result);
        result = tryParseRemoveNamedFromGame(effectText, source);
        if (result != null) return claim("RemoveNamedFromGame", result);

        // Must precede tryParseBreakSourceCard: "Break Ninja as well as ..." opens with exactly
        // the self-break that parser reads, so it would break Ninja and drop the partner.
        result = tryParseBreakSelfAndBattlePartner(effectText, source);
        if (result != null) return claim("BreakSelfAndBattlePartner", result);

        result = tryParseBreakSourceCard(effectText, source);
        if (result != null) return claim("BreakSourceCard", result);

        result = tryParsePutSourceIntoBreakZone(effectText, source);
        if (result != null) return claim("PutSourceIntoBreakZone", result);

        result = tryParseBreaksAfterCombatNoDamage(effectText, source);
        if (result != null) return claim("BreaksAfterCombatNoDamage", result);

        // Ahead of everything the base sentence could match on its own: the rider is the last
        // sentence, and a parser that claimed the text without it would drop the repeat silently.
        result = tryParsePerformThisActionTwiceAtDamage(effectText, source);
        if (result != null) return claim("PerformThisActionTwiceAtDamage", result);

        result = tryParsePutOwnTypeToBzIfDoSo(effectText, source);
        if (result != null) return claim("PutOwnTypeToBzIfDoSo", result);

        result = tryParseYouMayPutSelfToBZWhenDoSo(effectText, source);
        if (result != null) return claim("YouMayPutSelfToBZWhenDoSo", result);

        result = tryParseIfOppNoForwardsPutToBreakZone(effectText, source);
        if (result != null) return claim("IfOppNoForwardsPutToBreakZone", result);

        result = tryParseIfEitherPlayerNoForwardsPutSourceToBz(effectText, source);
        if (result != null) return claim("IfEitherPlayerNoForwardsPutSourceToBz", result);

        result = tryParseIfSelfDamagePointsPutToBreakZone(effectText, source);
        if (result != null) return claim("IfSelfDamagePointsPutToBreakZone", result);

        result = tryParsePutSourceToBottomOfDeck(effectText, source);
        if (result != null) return claim("PutSourceToBottomOfDeck", result);

        result = tryParsePutSourceOnTopOfDeckAndShuffle(effectText, source);
        if (result != null) return claim("PutSourceOnTopOfDeckAndShuffle", result);

        result = tryParsePutSourceOnTopOfDeck(effectText, source);
        if (result != null) return claim("PutSourceOnTopOfDeck", result);

        result = tryParseBreakBlockingForward(effectText);
        if (result != null) return claim("BreakBlockingForward", result);

        result = tryParseDamageBlockingForward(effectText, source);
        if (result != null) return claim("DamageBlockingForward", result);

        // Must precede tryParseRemoveAllCounters, whose pattern is unanchored and finds its clause
        // in this sentence's tail — which claimed Yuffie 25-049C and threw away the counters
        // without ever dealing the damage they were banked for.
        result = tryParseDamageBlockingForwardPerCounterThenClear(effectText, source);
        if (result != null) return claim("DamageBlockingForwardPerCounterThenClear", result);

        result = tryParseBreakForwardThatBlocksCard(effectText);
        if (result != null) return claim("BreakForwardThatBlocksCard", result);

        result = tryParseChooseExBurstFromDamageZone(effectText);
        if (result != null) return claim("ChooseExBurstFromDamageZone", result);

        result = tryParseDamageZoneSwap(effectText);
        if (result != null) return claim("DamageZoneSwap", result);

        result = tryParseEachPlayerRandomDiscardThenCategoryDraw(effectText);
        if (result != null) return claim("EachPlayerRandomDiscardThenCategoryDraw", result);

        result = tryParseOpponentDrawThenRandomDiscard(effectText);
        if (result != null) return claim("OpponentDrawThenRandomDiscard", result);

        result = tryParseOpponentDraw(effectText);
        if (result != null) return claim("OpponentDraw", result);

        result = tryParseOpponentRandomDiscard(effectText);
        if (result != null) return claim("OpponentRandomDiscard", result);

        result = tryParseEachPlayerSelectForwardDamage(effectText);
        if (result != null) return claim("EachPlayerSelectForwardDamage", result);

        result = tryParseBothPlayersSelectForwardToBreakZone(effectText);
        if (result != null) return claim("BothPlayersSelectForwardToBreakZone", result);

        result = tryParseSelectCharCostLeExclToBz(effectText, source);
        if (result != null) return claim("SelectCharCostLeExclToBz", result);

        result = tryParseSelectControlledCharacterToBz(effectText);
        if (result != null) return claim("SelectControlledCharacterToBz", result);

        result = tryParseSelectControlledCharacterBreak(effectText);
        if (result != null) return claim("SelectControlledCharacterBreak", result);

        result = tryParseEachPlayerSelectUpToNToBreakZone(effectText);
        if (result != null) return claim("EachPlayerSelectUpToNToBreakZone", result);

        result = tryParseEachPlayerSelectUpToNActiveDullFreeze(effectText);
        if (result != null) return claim("EachPlayerSelectUpToNActiveDullFreeze", result);

        // Must precede tryParseIndependentSentences: its second sentence reads on its own as an
        // unbounded "put all the Forwards opponent controls into the Break Zone", so the splitter
        // resolved it with no selection in front of it and took the whole row.
        result = tryParseOppSelectsUpToNForwardsBreakRest(effectText);
        if (result != null) return claim("OppSelectsUpToNForwardsBreakRest", result);

        // Its two-sided sibling, and here for the same reason — more so, because this one's sweep
        // names no side at all, so the splitter took every Forward in play and not just one row.
        result = tryParseEachPlayerSelectsForwardsBreakRest(effectText);
        if (result != null) return claim("EachPlayerSelectsForwardsBreakRest", result);

        result = tryParseEachPlayerDiscard(effectText);
        if (result != null) return claim("EachPlayerDiscard", result);

        result = tryParseEachPlayerSalvageFromBreakZone(effectText);
        if (result != null) return claim("EachPlayerSalvageFromBreakZone", result);

        result = tryParseSelectCharacterFromBzToHand(effectText);
        if (result != null) return claim("SelectCharacterFromBzToHand", result);

        result = tryParseChooseWarpCardFromBzToHand(effectText);
        if (result != null) return claim("ChooseWarpCardFromBzToHand", result);

        // Must precede EachPlayerDraw, which find()s the draw and would make it at once.
        result = tryParseEndOfTurnEachPlayerDraw(effectText);
        if (result != null) return claim("EndOfTurnEachPlayerDraw", result);

        result = tryParseEachPlayerDraw(effectText);
        if (result != null) return claim("EachPlayerDraw", result);

        result = tryParseNameCardTypeOpponentDiscardDrawIfMatch(effectText);
        if (result != null) return claim("NameCardTypeOpponentDiscardDrawIfMatch", result);

        // Must precede tryParseOpponentDiscard and the other inner-effect parsers below: this
        // is a gate wrapping an arbitrary effect, and those match with find(), so one of them
        // would claim the gated tail (28-022L's "your opponent discards 2 cards") and run it
        // unconditionally. Disjoint from tryParseIfRfpCount, which needs a literal "there are"
        // and counts both players' RFP zones rather than only the ability user's.
        result = tryParseIfSelfRfgCount(effectText, source);
        if (result != null) return claim("IfSelfRfgCount", result);

        // Directly ahead of tryParseOpponentDiscard, whose find() takes the whole text and drops
        // whatever comes before the discard (24-026H Zalera, 23-117L Chaos).
        result = tryParseEffectThenOpponentDiscard(effectText, source);
        if (result != null) return claim("EffectThenOpponentDiscard", result);

        // Must precede OpponentDiscard, which declines a rate and would leave these unread.
        result = tryParseOpponentDiscardForEach(effectText);
        if (result != null) return claim("OpponentDiscardForEach", result);

        result = tryParseOpponentDiscard(effectText);
        if (result != null) return claim("OpponentDiscard", result);

        result = tryParseDiscardHandThenDraw(effectText);
        if (result != null) return claim("DiscardHandThenDraw", result);

        result = tryParseDrawThenPutHandOnTopOrBottom(effectText);
        if (result != null) return claim("DrawThenPutHandOnTopOrBottom", result);

        result = tryParseDrawThenPlaceHandToBottom(effectText);
        if (result != null) return claim("DrawThenPlaceHandToBottom", result);

        result = tryParsePlaceUpToHandToBottomThenRedraw(effectText);
        if (result != null) return claim("PlaceUpToHandToBottomThenRedraw", result);

        result = tryParsePayCpWhenDoSo(effectText, source, xValue);
        if (result != null) return claim("PayCpWhenDoSo", result);

        result = tryParseDrawDiscardRetriggerIfCardName(effectText, source);
        if (result != null) return claim("DrawDiscardRetriggerIfCardName", result);

        result = tryParseDrawOnePerForwardCapped(effectText);
        if (result != null) return claim("DrawOnePerForwardCapped", result);

        result = tryParseDrawPerTypeDiscardedToCast(effectText, source);
        if (result != null) return claim("DrawPerTypeDiscardedToCast", result);

        result = tryParseDrawPerBreakZoneCards(effectText);
        if (result != null) return claim("DrawPerBreakZoneCards", result);

        result = tryParseLeadingDrawAnd(effectText, source, xValue);
        if (result != null) return claim("LeadingDrawAnd", result);

        result = tryParseDrawCards(effectText);
        if (result != null) return claim("DrawCards", result);

        result = tryParseDiscardCategoryType(effectText);
        if (result != null) return claim("DiscardCategoryType", result);

        result = tryParseYouMayDiscardType(effectText);
        if (result != null) return claim("YouMayDiscardType", result);

        result = tryParseDiscardElementFromHand(effectText);
        if (result != null) return claim("DiscardElementFromHand", result);

        result = tryParseMayRevealElementFromHand(effectText);
        if (result != null) return claim("MayRevealElementFromHand", result);

        result = tryParseDiscardHand(effectText);
        if (result != null) return claim("DiscardHand", result);

        // Must precede tryParseDiscardNCards, and the sentence-splitting fallback below it: this
        // text opens with a plain "discard 1 card from your hand." that resolves on its own, so
        // whichever of those saw it first claimed the ability and dropped both Category branches.
        result = tryParseDiscardConditionalCategoryBranches(effectText, source, xValue);
        if (result != null) return claim("DiscardConditionalCategoryBranches", result);

        // Must precede the sentence-splitting fallback, for the same reason as the Category
        // branches above: it ran "discard 1 card." alone and dropped the payoff.
        result = tryParseDiscardThenSameAsDiscarded(effectText, source);
        if (result != null) return claim("DiscardThenSameAsDiscarded", result);

        result = tryParseDiscardNCards(effectText);
        if (result != null) return claim("DiscardNCards", result);

        result = tryParseDiscardJobFromHand(effectText);
        if (result != null) return claim("DiscardJobFromHand", result);

        result = tryParseDiscardThenDraw(effectText);
        if (result != null) return claim("DiscardThenDraw", result);

        result = tryParseDealPlayerDamageToOpponent(effectText, source);
        if (result != null) return claim("DealPlayerDamageToOpponent", result);

        // Ahead of both halves' own parsers: DealPlayerDamageToSelf and PlayFromHand each read one
        // sentence of 16-089H Zack, and PlayFromHand's find() used to take the text and drop the
        // drawback. Anchored end to end, so it claims nothing else.
        result = tryParsePlayFromHandThenIfItsCost(effectText, source, xValue);
        if (result != null) return claim("PlayFromHandThenIfItsCost", result);

        // 26-098L Lightning's end-of-turn return, for the same reason as Zack's drawback above.
        result = tryParsePlayFromHandWithRiders(effectText, source, xValue);
        if (result != null) return claim("PlayFromHandWithRiders", result);

        result = tryParseDealPlayerDamageToSelf(effectText);
        if (result != null) return claim("DealPlayerDamageToSelf", result);

        result = tryParseRandomRevealHandCastIfSummonFree(effectText);
        if (result != null) return claim("RandomRevealHandCastIfSummonFree", result);

        result = tryParseCastSummonFromHandDiscounted(effectText);
        if (result != null) return claim("CastSummonFromHandDiscounted", result);

        result = tryParseCastSummonFromHandDiscountedAnyElement(effectText);
        if (result != null) return claim("CastSummonFromHandDiscountedAnyElement", result);

        result = tryParseCastSummonFromHandFree(effectText, xValue);
        if (result != null) return claim("CastSummonFromHandFree", result);

        result = tryParseSearchAndCastSummonFree(effectText, source);
        if (result != null) return claim("SearchAndCastSummonFree", result);

        result = tryParseSearchForwardKeyedToBzCostForward(effectText, source);
        if (result != null) return claim("SearchForwardKeyedToBzCostForward", result);

        // Must precede tryParseSearchDeck: that parser resolves the search alone and leaves the
        // "You can cast it … this turn" permission behind, which is the searched Summon removed
        // from the game with nothing to show for it.
        result = tryParseSearchSummonRfgFreeCastThisTurn(effectText);
        if (result != null) return claim("SearchSummonRfgFreeCastThisTurn", result);

        result = tryParseSearchSummonRfgThenCastFree(effectText);
        if (result != null) return claim("SearchSummonRfgThenCastFree", result);

        result = tryParsePlayAnyNumberFromHand(effectText, source);
        if (result != null) return claim("PlayAnyNumberFromHand", result);

        // Must precede tryParsePlayFromHand: that one declines the "each player may" wording by
        // guard, so this is the only reading of it, and the pair is clearer kept adjacent.
        result = tryParseEachPlayerMayPlayFromHand(effectText, source, xValue);
        if (result != null) return claim("EachPlayerMayPlayFromHand", result);

        // Must precede tryParsePlayFromHand, whose find() reads "Galuf of cost 6 or less or 1 Earth
        // Forward" as one card name (29-067C Krile).
        result = tryParsePlayFromHandEither(effectText, source, xValue);
        if (result != null) return claim("PlayFromHandEither", result);

        // Must precede tryParsePlayFromHand, whose find() reads the play and drops the search (6-124L Yuna).
        result = tryParsePlayFromHandOrSearch(effectText, source, xValue);
        if (result != null) return claim("PlayFromHandOrSearch", result);

        result = tryParsePlayFromHand(effectText, source, xValue);
        if (result != null) return claim("PlayFromHand", result);

        // Ardyn 28-002R's toll. Ahead of the opponent-selects family for the same reason the
        // line below it is: its own sentence names a seat those parsers would read as the
        // resolving player's opponent.
        result = tryParseTurnPlayerBreaksOrTakesDamage(effectText, source);
        if (result != null) return claim("TurnPlayerBreaksOrTakesDamage", result);

        // Must precede OpponentSelects, which claims the same text and drops both the option and the
        // block restriction — see OPP_SELECTS_MAY_BREAK_ELSE_SELF_CANNOT_BLOCK.
        result = tryParseOppSelectsMayBreakElseSelfCannotBlock(effectText, source);
        if (result != null) return claim("OppSelectsMayBreakElseSelfCannotBlock", result);

        // Ahead of the board-scoped OpponentSelects, which the Break Zone form shares a prefix
        // with. That one requires "they control" and so cannot claim this text today; the order
        // is what keeps a later widening of it from doing so.
        result = tryParseOpponentSelectsFromOwnBzToHand(effectText);
        if (result != null) return claim("OpponentSelectsFromOwnBzToHand", result);

        // Ahead of OpponentSelects, which reads the first of the two selections and lets the second
        // ride along in its followup — resolving 27-101L Sin's Forwards and forgetting its Backup.
        result = tryParseOpponentSelectsTwoTypes(effectText);
        if (result != null) return claim("OpponentSelectsTwoTypes", result);

        result = tryParseOpponentSelects(effectText);
        if (result != null) return claim("OpponentSelects", result);

        result = tryParseBzFwdToHandOppFwdToBzByDamage(effectText);
        if (result != null) return claim("BzFwdToHandOppFwdToBzByDamage", result);

        result = tryParseIfRfpCount(effectText, source);
        if (result != null) return claim("IfRfpCount", result);

        result = tryParseOpponentPutsForwardToBreakZone(effectText);
        if (result != null) return claim("OpponentPutsForwardToBreakZone", result);

        result = tryParseOpponentMillIfSameElementDraw(effectText);
        if (result != null) return claim("OpponentMillIfSameElementDraw", result);

        result = tryParseOpponentMill(effectText);
        if (result != null) return claim("OpponentMill", result);

        result = tryParseSelfMill(effectText);
        if (result != null) return claim("SelfMill", result);

        // Must precede tryParseOpponentRevealHand for the reason the line below does, and it is
        // the stronger case: Thief 8-052C's middle sentence is a reveal, so the whole-hand parser
        // takes it and drops the naming in front of it and the discard behind it.
        result = tryParseNameElementOppRandomRevealDiscard(effectText, source);
        if (result != null) return claim("NameElementOppRandomRevealDiscard", result);

        // Must precede tryParseOpponentRevealHand: both open with "Your opponent reveals ...",
        // and the whole-hand parser would claim this text's opening clause under find().
        result = tryParseOpponentRevealNSelectOneDiscard(effectText);
        if (result != null) return claim("OpponentRevealNSelectOneDiscard", result);

        // Must precede tryParseOpponentRevealHand for the same reason as the line above: this one
        // spells the whole effect as a single comma-joined sentence, whose opening clause is
        // exactly what the whole-hand parser find()s — resolving the reveal and dropping the
        // discard that is the point of the ability.
        result = tryParseRevealHandAndSelectDiscard(effectText);
        if (result != null) return claim("RevealHandAndSelectDiscard", result);

        result = tryParseOpponentRevealHand(effectText, source, xValue);
        if (result != null) return claim("OpponentRevealHand", result);

        result = tryParseEachPlayerRevealCharacterMayPlay(effectText);
        if (result != null) return claim("EachPlayerRevealCharacterMayPlay", result);

        result = tryParseEachPlayerMaySearchForwardMinPower(effectText);
        if (result != null) return claim("EachPlayerMaySearchForwardMinPower", result);

        result = tryParseStandaloneDamageShields(effectText, source);
        if (result != null) return claim("StandaloneDamageShields", result);

        result = tryParseDualSearchJobAndTypeDontShareElements(effectText);
        if (result != null) return claim("DualSearchJobAndTypeDontShareElements", result);

        result = tryParseSearchElementOrCategoryCharsDiffCost(effectText);
        if (result != null) return claim("SearchElementOrCategoryCharsDiffCost", result);

        result = tryParseSearchNElementSummonsDiffCost(effectText);
        if (result != null) return claim("SearchNElementSummonsDiffCost", result);

        // Must precede tryParseSearchDeck: that parser reads a single pool, so on a two-cost text
        // it claims the first half and the second search is lost.
        result = tryParseDualSearchPlayOntoField(effectText);
        if (result != null) return claim("DualSearchPlayOntoField", result);

        // Must precede SearchDeck, whose name exclusion runs on through "and up to 1 …" (Gawain 12-126R).
        result = tryParseDualSearchAddToHand(effectText, source, xValue);
        if (result != null) return claim("DualSearchAddToHand", result);

        // "Return [Self] to the field dull." on its own — Calbrena 5-079H's granted leaves-field
        // trigger, where the sentence arrives with no search in front of it. Anchored end to end
        // and self-named, so it cannot reach Vanille 1-093H's, which is the tail of a longer text
        // and is read by the parser above as part of it.
        result = ActionResolverSearch.tryParseReturnSourceOntoField(effectText, source);
        if (result != null) return claim("ReturnSourceOntoField", result);

        // Its far-side twin, beside it: both are anchored and self-named, so neither can reach the
        // other's wording and the order between them decides nothing.
        result = ActionResolverSearch.tryParsePlaySourceFromBzOntoOppField(effectText, source);
        if (result != null) return claim("PlaySourceFromBzOntoOppField", result);

        // Must precede tryParseSearchDeck. Its pattern find()s the filters it recognises and
        // ignores what it does not, so "search for a Monster with the same name and add it to
        // your hand" reads there as a plain search for any Monster -- the name, the one thing
        // the sentence is about, dropped. Mira 4-137L is the only printing.
        result = tryParseSearchMatchingBrokenCard(effectText);
        if (result != null) return claim("SearchMatchingBrokenCard", result);

        // The type sibling of the name search above, and beside it for that reason: both take
        // their filter from the trigger's event rather than from the sentence.
        result = tryParseSearchSameCardTypeAsBrokenCard(effectText);
        if (result != null) return claim("SearchSameCardTypeAsBrokenCard", result);

        // Reads its cost off the payment record at resolution, so it cannot be one of the
        // ordinary search patterns, whose cost filters are printed.
        result = tryParseSearchCostOfCardsDiscardedToCast(effectText, source);
        if (result != null) return claim("SearchCostOfCardsDiscardedToCast", result);

        // Must precede SearchDeck: its card-name group takes "Marche or" as the name.
        result = tryParseSearchNamedCardOrType(effectText);
        if (result != null) return claim("SearchNamedCardOrType", result);

        result = tryParseSearchDeck(effectText, source, xValue);
        if (result != null) return claim("SearchDeck", result);

        result = tryParsePlayAllByNameFromBreakZone(effectText);
        if (result != null) return claim("PlayAllByNameFromBreakZone", result);

        result = tryParsePlaySourceFromBreakZone(effectText, source);
        if (result != null) return claim("PlaySourceFromBreakZone", result);

        // Must precede tryParsePlaySourceOntoField: that parser find()s a name group that
        // happily spans "the Forward placed in the Break Zone", and only its name-equals-source
        // check keeps it off this text — a check a future widening could relax.
        result = tryParsePlayBrokenCardOntoFieldDull(effectText);
        if (result != null) return claim("PlayBrokenCardOntoFieldDull", result);

        result = tryParseAddBrokenCardToHand(effectText);
        if (result != null) return claim("AddBrokenCardToHand", result);

        // Must precede tryParsePlaySourceOntoField, which reads "play it onto the field" as the
        // source playing itself back: 15-055H Bartz played Bartz instead of the Warrior of Light.
        result = tryParsePlayWatchedBrokenCardOntoField(effectText, source);
        if (result != null) return claim("PlayWatchedBrokenCardOntoField", result);

        // Must precede tryParsePlaySourceOntoField, which matches with find(): it took the
        // "Play it onto the field" out of the middle of this sentence, resolved the "it" to the
        // ability's own source and tried to return that card from the Break Zone. 7-106L Agrias
        // did that instead of digging for a Character for as long as the parser has existed.
        result = tryParseFlipUntilCharactersPlayOntoFieldRestShuffleBottom(effectText);
        if (result != null) return claim("FlipUntilCharactersPlayOntoFieldRestShuffleBottom", result);

        // Must precede tryParsePlaySourceOntoField, which find()s the countdown's closing "play
        // Aerith onto the field" and runs it without the counter check.
        result = tryParseCounterCountdownThenPlaySource(effectText, source);
        if (result != null) return claim("CounterCountdownThenPlaySource", result);

        result = tryParsePlaySourceOntoField(effectText, source);
        if (result != null) return claim("PlaySourceOntoField", result);

        result = tryParseSelfSkipNextActivePhase(effectText, source);
        if (result != null) return claim("SelfSkipNextActivePhase", result);

        result = tryParseActivateNamedCardAndEffect(effectText, source);
        if (result != null) return claim("ActivateNamedCardAndEffect", result);

        result = tryParseActivateNamedCard(effectText, source);
        if (result != null) return claim("ActivateNamedCard", result);

        result = tryParseAttackOnceMore(effectText);
        if (result != null) return claim("AttackOnceMore", result);

        result = tryParseOpponentAttackOnceThisTurn(effectText);
        if (result != null) return claim("OpponentAttackOnceThisTurn", result);

        result = tryParseOpponentCannotSearchThisTurn(effectText);
        if (result != null) return claim("OpponentCannotSearchThisTurn", result);

        result = tryParseOpponentCannotCastAnyCardsThisTurn(effectText);
        if (result != null) return claim("OpponentCannotCastAnyCardsThisTurn", result);

        result = tryParseOpponentCannotCastSummonsThisTurn(effectText);
        if (result != null) return claim("OpponentCannotCastSummonsThisTurn", result);

        result = tryParseRemoveFromBattle(effectText);
        if (result != null) return claim("RemoveFromBattle", result);

        result = tryParseSelectNamedFromRfgToHand(effectText);
        if (result != null) return claim("SelectNamedFromRfgToHand", result);

        result = tryParseChooseWarpCardRemoveCounter(effectText);
        if (result != null) return claim("ChooseWarpCardRemoveCounter", result);

        result = tryParseChooseWarpCardMayRemoveCounter(effectText);
        if (result != null) return claim("ChooseWarpCardMayRemoveCounter", result);

        result = tryParseCostReductionThisTurn(effectText);
        if (result != null) return claim("CostReductionThisTurn", result);
        result = tryParseNextCastAnyElementThisTurn(effectText);
        if (result != null) return claim("NextCastAnyElementThisTurn", result);

        result = tryParsePlayCostReductionThisTurn(effectText);
        if (result != null) return claim("PlayCostReductionThisTurn", result);

        result = tryParseExtraTurnThenLose(effectText);
        if (result != null) return claim("ExtraTurnThenLose", result);

        // Must precede tryParseGainCrystal: a trailing "Gain 《C》." sentence rides along behind a
        // complete effect, and the bare parser matches it with find() and claims the whole ability,
        // dropping everything in front of it (28-102R Princess Sarah gained the crystal and neither
        // looked nor drew). Deliberately here rather than at the top of the chain next to
        // tryParseTrailingDraw: most of this family — the Choose-then-effect printings — already
        // composes the gain inside its own parser, and hoisting this above them would reroute a
        // dozen working abilities through a different code path to reach the same result.
        result = tryParseTrailingGainCrystal(effectText, source, xValue);
        if (result != null) return claim("TrailingGainCrystal", result);

        result = tryParseGainCrystal(effectText);
        if (result != null) return claim("GainCrystal", result);

        result = tryParseGainCrystalIfOpponentHas(effectText);
        if (result != null) return claim("GainCrystalIfOpponentHas", result);

        // Must precede every counter parser below. Omega 14-117L's two branches are each an
        // ordinary counter or damage effect, so tryParsePlaceCounters — read with find() — claimed
        // the whole alternation on the strength of the first branch and Omega never spent a
        // Weapon Counter. A gate goes above the parsers that read its inner effects, the way the
        // Break-Zone gates near the top of this chain do.
        result = tryParseCounterAbsentElsePresentGate(effectText, source, xValue);
        if (result != null) return claim("CounterAbsentElsePresentGate", result);

        // Must precede tryParsePlaceCounters: that parser is read with find() and reads
        // "each Job Apprentice Mage you control" as the card name being counted on, with only its
        // source-name check keeping it off this text.
        result = tryParsePlaceCountersOnEachJob(effectText);
        if (result != null) return claim("PlaceCountersOnEachJob", result);

        result = tryParsePlaceCountersForEach(effectText, source);
        if (result != null) return claim("PlaceCountersForEach", result);

        result = tryParsePlaceCounters(effectText, source);
        if (result != null) return claim("PlaceCounters", result);

        result = tryParseRemoveAllCounters(effectText, source);
        if (result != null) return claim("RemoveAllCounters", result);

        // Last of the counter parsers on purpose. This is the generic reading of "if N or more X
        // Counters are placed on [Self], …", and every counter with a parser of its own has to get
        // there first: Warp Counters do not live in the counter map at all, and Aerith 16-067L's
        // Reraise gate carries a "Then, if there are none left" tail this one cannot see. What is
        // left for it is the counters nothing else claims — Number 24 20-036H's Barrier.
        result = tryParseCountersOnSelfGate(effectText, source, xValue);
        if (result != null) return claim("CountersOnSelfGate", result);

        // Beside it, and last for the same reason: the article form of the same gate. The two
        // patterns are exclusive, so their order relative to each other decides nothing.
        result = tryParseCounterPresentOnSelfGate(effectText, source, xValue);
        if (result != null) return claim("CounterPresentOnSelfGate", result);

        result = tryParseLookTopDeckOptionallyBreak(effectText);
        if (result != null) return claim("LookTopDeckOptionallyBreak", result);

        result = tryParseLookTopDeckBottomOrKeep(effectText);
        if (result != null) return claim("LookTopDeckBottomOrKeep", result);

        result = tryParseCounterScaleLookAddToHand(effectText, xValue);
        if (result != null) return claim("CounterScaleLookAddToHand", result);

        result = tryParseLookSelfFieldScaleAddToHandRestBottom(effectText);
        if (result != null) return claim("LookSelfFieldScaleAddToHandRestBottom", result);

        result = tryParseLookTopDeckAddToHandRestBottom(effectText);
        if (result != null) return claim("LookTopDeckAddToHandRestBottom", result);

        result = tryParseLookTopDeckAddToHandOneToBreakRestBottom(effectText);
        if (result != null) return claim("LookTopDeckAddToHandOneToBreakRestBottom", result);

        // Anchored, with its Job rider read whole (30-074C Garland).
        result = tryParseLookTopDeckOneToBreakRestBottom(effectText, source);
        if (result != null) return claim("LookTopDeckOneToBreakRestBottom", result);

        // Beside its Break-Zone sibling: the same two picks over different destinations, and
        // anchored, so neither can claim the other's sentence.
        result = tryParseLookTopDeckAddToHandOneToBottomRestTop(effectText);
        if (result != null) return claim("LookTopDeckAddToHandOneToBottomRestTop", result);

        result = tryParseLookTopDeckAddToHandRestBreak(effectText);
        if (result != null) return claim("LookTopDeckAddToHandRestBreak", result);

        result = tryParseLookTopDeckTopOrBottom(effectText, source);
        if (result != null) return claim("LookTopDeckTopOrBottom", result);

        result = tryParseLookTopDeckReturnTopOrdered(effectText);
        if (result != null) return claim("LookTopDeckReturnTopOrdered", result);

        result = tryParseLookTopDeckPickOneTopRestBottom(effectText);
        if (result != null) return claim("LookTopDeckPickOneTopRestBottom", result);

        result = tryParseLookTopDeckCastSummonFreeRestBottom(effectText, xValue);
        if (result != null) return claim("LookTopDeckCastSummonFreeRestBottom", result);

        // Beside its Summon sibling, which it does not overlap: that one requires the word
        // "Summon" and a restriction on it, this one requires "Cast 1 card" and is anchored.
        result = tryParseLookTopDeckCastAnyFreeRestBottomOrdered(effectText);
        if (result != null) return claim("LookTopDeckCastAnyFreeRestBottomOrdered", result);

        // Must precede tryParseLookTopDeckPeek: Keiss opens "Look at the top card of your deck
        // and your opponent's deck", whose first half the peek reader would otherwise claim.
        result = tryParseLookTopBothDecksTopOrBottom(effectText);
        if (result != null) return claim("LookTopBothDecksTopOrBottom", result);

        result = tryParseLookTopDeckPeek(effectText);
        if (result != null) return claim("LookTopDeckPeek", result);

        // Must precede tryParseRemoveTopOfDeckFromGame: that one matches with find() and stops at
        // the first full stop, so it claimed these printings off their opening sentence and dropped
        // the "You can cast them this turn" permission the removal exists to grant.
        result = tryParseRemoveTopOfDeckRfgCastableThisTurn(effectText, source);
        if (result != null) return claim("RemoveTopOfDeckRfgCastableThisTurn", result);

        // Ahead of tryParseRemoveTopOfDeckFromGame for that same reason: 6-127L Hraesvelgr's option
        // opens with the phase skip and ends with a removal, and the removal's find() claimed the
        // option off the tail alone, resolving with the skip silently dropped.
        result = tryParseSkipOpponentPhasesNextTurn(effectText, source);
        if (result != null) return claim("SkipOpponentPhasesNextTurn", result);

        // Must precede RemoveTopOfDeckFromGame, which find()s the removal and drops "If it's a
        // Forward, …" (1-131R Cait Sith).
        result = tryParseRemoveTopOfDeckThenIfItsType(effectText, source);
        if (result != null) return claim("RemoveTopOfDeckThenIfItsType", result);
        // Same reason: the removal alone dropped 12-019R Amidatelion's cast permission.
        result = tryParseRemoveTopOfDeckThenIfCostMayCast(effectText);
        if (result != null) return claim("RemoveTopOfDeckThenIfCostMayCast", result);
        // And 27-015R Bakool Ja Ja's game-long permission.
        result = tryParseRemoveTopOfDeckCastableThisGame(effectText);
        if (result != null) return claim("RemoveTopOfDeckCastableThisGame", result);
        result = tryParseRemoveTopOfDeckFromGame(effectText, source);
        if (result != null) return claim("RemoveTopOfDeckFromGame", result);
        result = tryParseOpponentRemovesTopOfDeckFromGame(effectText);
        if (result != null) return claim("OpponentRemovesTopOfDeckFromGame", result);

        result = tryParseAddRemovedByPreviousEffectToHand(effectText, source);
        if (result != null) return claim("AddRemovedByPreviousEffectToHand", result);

        result = tryParseRevealPlayNamedWithMaxCostRestBottom(effectText);
        if (result != null) return claim("RevealPlayNamedWithMaxCostRestBottom", result);

        // Must precede tryParseRevealPlayJobTypeTotalCostRestBottom: that one reads a single filter
        // over the whole budget, and Mid Previa 26-115H names a quota per card type.
        result = tryParseRevealPlayPerTypeQuotaTotalCost(effectText);
        if (result != null) return claim("RevealPlayPerTypeQuotaTotalCost", result);

        // Its budget-free sibling (Jayden Rundall 30-104H), whose quotas overlap. Anchored, and
        // claims only a list of two or more, which no single-filter reveal-and-play reads.
        result = tryParseRevealPlayPerQuotaRestShuffledBottom(effectText);
        if (result != null) return claim("RevealPlayPerQuotaRestShuffledBottom", result);

        result = tryParseRevealPlayJobTypeTotalCostRestBottom(effectText);
        if (result != null) return claim("RevealPlayJobTypeTotalCostRestBottom", result);

        result = tryParseRevealPlayNamedOrJobMaxCostRestBottom(effectText);
        if (result != null) return claim("RevealPlayNamedOrJobMaxCostRestBottom", result);

        result = tryParseFlipUntilTypeToHandRestShuffleBottom(effectText);
        if (result != null) return claim("FlipUntilTypeToHandRestShuffleBottom", result);

        result = tryParseFlipUntilElementToHandRestShuffleBottom(effectText);
        if (result != null) return claim("FlipUntilElementToHandRestShuffleBottom", result);

        result = tryParseRevealPlayTypeOntoFieldRestBottom(effectText);
        if (result != null) return claim("RevealPlayTypeOntoFieldRestBottom", result);

        result = tryParseShuffleDeck(effectText);
        if (result != null) return claim("ShuffleDeck", result);

        result = tryParseBackupCpDraw(effectText);
        if (result != null) return claim("BackupCpDraw", result);

        // Must follow tryParseBackupCpDraw: that one reads the unqualified Summon wording ("If the
        // CP paid to cast Shiva was only produced by Backups, also draw 1 card") with find(), and
        // this gate would claim the same sentence when the fallback split hands it over alone.
        // The general form is what 7-092C Thancred needs — a Category qualifier on the paying
        // Backups, and an arbitrary effect behind the gate rather than a fixed draw.
        result = tryParseCastCpProducedByBackupsGate(effectText, source, xValue);
        if (result != null) return claim("CastCpProducedByBackupsGate", result);

        result = tryParseNameElementOnlySelfBecomes(effectText, source);
        if (result != null) return claim("NameElementOnlySelfBecomes", result);

        result = tryParseNameElementAndJobSelfBecomes(effectText, source);
        if (result != null) return claim("NameElementAndJobSelfBecomes", result);

        result = tryParseNameJobAndElementSelfGainsPermanent(effectText, source);
        if (result != null) return claim("NameJobAndElementSelfGainsPermanent", result);

        result = tryParseNameJobOrCategoryRevealAddToHand(effectText);
        if (result != null) return claim("NameJobOrCategoryRevealAddToHand", result);

        // Beside its sibling below rather than ahead of it: the two are the halves of Jack
        // Garland 27-111L, one naming a Job and the other reading it back, and neither text can
        // match the other's pattern.
        result = tryParseNamedJobReference(effectText, source, xValue);
        if (result != null) return claim("NamedJobReference", result);

        result = tryParseNameJob(effectText, source);
        if (result != null) return claim("NameJob", result);

        result = tryParseGrantPartyAnyElementThisTurn(effectText);
        if (result != null) return claim("GrantPartyAnyElementThisTurn", result);

        result = tryParseSourcePowerBecomesRemovedForwardPower(effectText, source);
        if (result != null) return claim("SourcePowerBecomesRemovedForwardPower", result);

        result = tryParseSourcePowerBecomesOpponentWeakestForward(effectText, source);
        if (result != null) return claim("SourcePowerBecomesOpponentWeakestForward", result);

        result = tryParseOpponentGainsControlOfSource(effectText, source);
        if (result != null) return claim("OpponentGainsControlOfSource", result);

        result = tryParseMayGiveSourceControlToOpponent(effectText, source);
        if (result != null) return claim("MayGiveSourceControlToOpponent", result);

        // Compound-sentence fallback: split on ". " between sentences and compose effects.
        // Handles "Activate <cardName>. <cardName> gains +2000 power until the end of the turn." etc.
        // Sentences that don't parse are silently skipped so that implemented parts still fire.
        String[] sentences = effectText.split("(?<=\\.)\\s+(?=[A-Z])");
        if (sentences.length > 1) {
            List<Consumer<GameContext>> consumers = new ArrayList<>();
            // The sentences behind each consumer, in step with it, so the claim is named for them.
            List<String> composed = new ArrayList<>();
            // Whether a sentence ahead of the current one was dropped. A back-reference is only
            // orphaned once that has happened; while every sentence so far has resolved, the
            // referent is present and composing is what this fallback is for.
            boolean droppedEarlier = false;
            // Whether the sentence just before the current one resolved — the cost a following
            // "When you do so, …" is paid for with.
            boolean previousResolved = false;
            for (String s : sentences) {
                // "Then" and "Then," are the same connective. The comma form was left in place and
                // then failed to parse, which would have kept 14-101R Ultros's second half unread
                // even once the mill stopped claiming it.
                String trimmed = s.trim().replaceAll("(?i)^Then\\b[,\\s]+", "");
                // A sentence that refers back to one already dropped has lost what it refers to.
                // The same argument as the "When you do so, …" break below, one step earlier: the
                // referent is gone rather than unresolved, so the payoff would run measured against
                // nothing. 17-079L Shadow Lord is the printing — "When 3 or more Forwards are put
                // from the field into the Break Zone by this effect, Shadow Lord deals you 1 point
                // of damage" composed on past the sweep it counts, which had just been declined for
                // carrying a filter the sweep pattern cannot read, and dealt its controller the
                // damage every time with nothing having been broken at all.
                if (droppedEarlier && DEPENDS_ON_PREVIOUS_SENTENCE.matcher(trimmed).find()) break;
                // A bare "Break it." reached here is the followup of a Choose in an earlier
                // sentence (7-057R Gnash, 2-099L Edea), not an action on a trigger's preloaded
                // target. Resolving it standalone would act on nothing while making the whole
                // ability report as handled — worse than leaving it unparsed.
                if (isTriggeredTargetAction(trimmed)) { droppedEarlier = true; previousResolved = false; continue; }
                // "Add it to your hand." is the same trap one card later: standing alone it is
                // Gogo 24-022H's whole effect and names the card the trigger watched break, but
                // reached *here* it is the followup of a Choose the chain above could not read
                // (14-073R Muraga Fennes), and salvaging the triggering card instead of the chosen
                // one is both wrong and invisible. Gogo's own text is a single sentence and never
                // arrives at this fallback.
                if (isTriggeringBrokenCardSalvage(trimmed)) { droppedEarlier = true; previousResolved = false; continue; }
                Consumer<GameContext> c = parse(trimmed, source, xValue);
                if (c != null) { consumers.add(c); composed.add(trimmed); previousResolved = true; continue; }
                droppedEarlier = true;
                // Dropping an unparsed sentence is safe while the sentences are independent, but
                // an unresolved "When you do so, …" gates everything after it. Composing past it
                // would grant that payoff for free — 20-078H Noctis would take +2000 power without
                // paying the cost in the sentence before. Stop here, and drop that cost sentence
                // too: it is the price of the payoff just lost, and running it alone paid for
                // nothing (28-097H Vaan removed 3 cards from his Break Zone to no effect).
                if (DO_SO_CONDITIONAL_SENTENCE.matcher(trimmed).find()) {
                    if (previousResolved) {
                        consumers.remove(consumers.size() - 1);
                        composed.remove(composed.size() - 1);
                    }
                    break;
                }
                previousResolved = false;
            }
            if (!consumers.isEmpty())
                return new Dispatch("SentenceFallback",
                        ctx -> consumers.forEach(c -> c.accept(ctx)), List.copyOf(composed));
        }

        if (CardData.HAS_ALL_ELEMENTS_PATTERN.matcher(effectText.trim()).matches()) return claim("HasAllElements", ctx -> {});

        result = tryParseMultiPlayGrant(effectText);
        if (result != null) return claim("MultiPlayGrant", result);

        result = tryParseLightDarkDiscardCpGrant(effectText);
        if (result != null) return claim("LightDarkDiscardCpGrant", result);

        // Last on purpose: a gate over any effect, so it takes only what nothing above reads.
        result = tryParseIfDamageAtLeast(effectText, source);
        if (result != null) return claim("IfDamageAtLeast", result);

        return null;
    }

    /**
     * Resolves an ability as the sum of its sentences, when every sentence resolves on its own and
     * none of them refers back to another.
     *
     * <p>Fixes the general form of a bug that otherwise needs a bespoke pattern per shape: matchers
     * run with {@code find()}, so a pattern anchored on one sentence claims the entire ability and
     * {@code parse()} returns, discarding every other sentence. 16-036C Devout — "gain 《C》. Your
     * opponent discards 1 card." — gained no crystal, because the discard pattern matched the back
     * half and the front was thrown away. {@code parse()} already composes sentences this way, but
     * only as a last resort once nothing at all has matched, which is exactly the case that does
     * not arise here.
     *
     * <p>Two conditions keep this off text that is genuinely one effect:
     * <ul>
     *   <li><b>Every sentence must parse alone.</b> A pattern that legitimately spans sentences
     *       leaves at least one of them unresolvable in isolation — the second half of
     *       CastSummonFromHandDiscounted is a cost clause, not an effect — so the rule declines.</li>
     *   <li><b>No sentence may refer to another.</b> "Choose 1 Forward. Deal it 3000 damage." would
     *       otherwise split into two unlinked effects and the damage would miss its target. See
     *       {@link ActionResolverPatterns#DEPENDS_ON_PREVIOUS_SENTENCE}.</li>
     * </ul>
     *
     * <p>Recursion terminates: each sentence is passed back through {@code parse()}, where a
     * single-sentence text fails the length check immediately.
     */
    /**
     * The sentences of {@code text} when it qualifies for independent composition, else
     * {@code null}. Shared so {@code parse()} and both reporting chains split identically —
     * the conditions are documented on {@link #tryParseIndependentSentences}.
     *
     * <p>Only the structural conditions are checked here: two or more sentences, none after the
     * first referring backwards. Whether each sentence actually resolves is left to the caller,
     * since the reporting chains ask for a name or a description rather than a {@code Consumer}.
     */
    private static List<String> independentSentencesOf(String text) {
        String core = stripRestrictionSentences(text);
        if (core.isEmpty()) core = text;

        String[] sentences = SENTENCE_BREAK.split(core.trim());
        if (sentences.length < 2) return null;

        // A leading condition governs the whole ability, not just the sentence it shares a comma
        // with. Composing sentences independently lifts every later one out of that gate: 27-068R
        // Prompto's "if you control <three Forwards>, your opponent selects … Put it into the Break
        // Zone. Draw 1 card." drew the card whether or not the condition held — and the draw is the
        // half that costs the opponent nothing to ignore, so it was the easy half to not notice.
        if (LEADING_CONDITION_SENTENCE.matcher(sentences[0].trim()).lookingAt()) return null;

        List<String> out = new ArrayList<>();
        for (int i = 0; i < sentences.length; i++) {
            String s = sentences[i].trim();
            if (s.isEmpty()) return null;
            // A break inside a quotation is no boundary at all. SENTENCE_BREAK cannot see one that
            // falls between two sentences of the same quote, and the pieces it then leaves each
            // carry an odd quote mark: 20-037H Mateus's two "Select 1" options, each a complete
            // sentence pair, both ran.
            if (s.chars().filter(c -> c == '"').count() % 2 != 0) return null;
            // The first sentence has nothing to refer back to; a later one carrying a reference
            // means the ability is a linked whole and must stay with the normal chain.
            if (i > 0 && DEPENDS_ON_PREVIOUS_SENTENCE.matcher(s).find()) return null;
            out.add(s);
        }
        return out;
    }

    /**
     * Applies {@code describe} to each sentence of an independently-composed ability and joins the
     * results with {@code " + "}, matching the composite form the description layer already uses.
     * A sentence the caller cannot label becomes {@code "?"}, as elsewhere.
     */
    private static String composeOverSentences(String text, UnaryOperator<String> describe) {
        List<String> sentences = independentSentencesOf(text);
        if (sentences == null) return null;

        List<String> parts = new ArrayList<>();
        for (String s : sentences) {
            String part = describe.apply(s);
            parts.add(part != null && !part.isBlank() ? part : "?");
        }
        return String.join(" + ", parts);
    }

    private static Consumer<GameContext> tryParseIndependentSentences(
            String text, CardData source, int xValue) {
        List<String> sentences = independentSentencesOf(text);
        if (sentences == null) return null;

        List<Consumer<GameContext>> parts = new ArrayList<>();
        for (String s : sentences) {
            Consumer<GameContext> part = parse(s, source, xValue);
            if (part == null) return null;
            parts.add(part);
        }
        return ctx -> parts.forEach(p -> p.accept(ctx));
    }

    /**
     * Returns the name of the call site in {@link #dispatch}'s chain that claims {@code effectText},
     * or {@code null} when nothing does.
     *
     * <p>The name is looked up from the site that won, never decided by a second walk over the
     * parsers, so it cannot name a parser {@code parse()} did not run. See {@link #siteName}.
     */
    public static String matchedPatternName(String effectText, CardData source) {
        // dispatch() normalises its input the same way; doing it here as well hands the composing
        // sites below the text they were matched against.
        effectText = stripExBurstPrefix(effectText);
        effectText = effectText.replaceFirst("(?i)^Then,?\\s+", "").trim();
        effectText = effectText.replaceFirst("(?i)^also\\s+", "").trim();

        Dispatch d = dispatch(effectText, source, 0);
        // Probed again at X = 1 for the reason AutoAbilityTriggers.dispatchedByTriggers is: 25-057R
        // Cutter's followup counts its targets in X and declines at zero, and naming it is a
        // question about the shape of the sentence, not about any particular payment.
        if (d == null) d = dispatch(effectText, source, 1);
        return d != null ? siteName(d, effectText, source) : null;
    }

    /**
     * Names historically reported for a site under something other than its label. Each is the
     * literal the old hand-kept name chain returned from that parser's own entry; they are kept so
     * the names the tests and the golden file pin did not move when that chain was retired. A site
     * missing here is named by its label, so a new parser needs no entry.
     */
    static final Map<String, String> SITE_ALIASES = Map.ofEntries(
            Map.entry("AllFwdsBlockedOnlyByLowerCostThisTurn", "AllFwdsBlockedOnlyByLowerCost"),
            Map.entry("CancelStackEntry",                      "CancelSummonOrAutoAbility"),
            Map.entry("CannotBeChosenStandalone",              "CannotBeChosen"),
            Map.entry("ChooseGatedBoostInstead",               "ChooseCharacter"),
            Map.entry("ChooseMaySearchRfgThenElse",            "ChooseCharacter"),
            Map.entry("DualSearchJobAndTypeDontShareElements", "DualSearchDontShareElements"),
            Map.entry("EachPlayerRevealCharacterMayPlay",      "EachPlayerRevealMayPlay"),
            Map.entry("EffectThenConditionalInstead",          "ConditionalInstead"),
            Map.entry("EndOfOppTurnDelayedEffect",             "EndOfOppTurnDelayed"),
            Map.entry("FilteredForwardsQuotedGrant",           "FilteredForwardsGrant"),
            Map.entry("IfOppControlsNOrMoreCondTypeGate",      "IfOppControlsNOrMoreCondType"),
            Map.entry("NegateAllDamage",                       "NegateDamage"),
            Map.entry("OpponentCannotCastAnyCardsThisTurn",    "OpponentCannotCastAnyCards"),
            Map.entry("OpponentCannotCastSummonsThisTurn",     "OpponentCannotCastSummons"),
            Map.entry("OpponentCannotSearchThisTurn",          "OpponentCannotSearch"),
            Map.entry("RevealPlayJobTypeTotalCostRestBottom",  "RevealPlayJobTypeTotalCost"),
            Map.entry("RevealTopDeckCostTiers",                "RevealTopDeck"),
            Map.entry("SelfBecomeForwardPermanently",          "SelfBecomeForwardPermanent"),
            Map.entry("SelfBoostEotPrefix",                    "SelfBoostUntilEot"),
            Map.entry("SourcePowerBecomesRemovedForwardPower", "SourcePowerBecomesRemovedPower"),
            Map.entry("StandaloneCannotAttackOrBlock",         "CannotAttackOrBlock"),
            Map.entry("WhenYouDoSoSequence",                   "WhenYouDoSo"));

    /**
     * The name reported for a claim. Most sites are named by their label (or its alias); the ones
     * below read more than one clause and are named for each, so a composed ability is not hidden
     * behind the name of whatever joined it together.
     */
    private static String siteName(Dispatch d, String text, CardData source) {
        switch (d.site()) {
            case "TrailingDraw" -> {
                String head = trailingDrawHead(text);
                if (head != null) return nameOrUnread(head, source) + " + DrawCards";
            }
            case "TrailingGainCrystal" -> {
                String head = trailingGainCrystalHead(text);
                if (head != null) return nameOrUnread(head, source) + " + GainCrystal";
            }
            case "IndependentSentences", "PlaySourceThenWhenItEnters" -> {
                String composed = composeOverSentences(text, s -> matchedPatternName(s, source));
                if (composed != null) return composed;
            }
            case "SentenceFallback" -> {
                List<String> names = new ArrayList<>();
                for (String part : d.parts()) names.add(nameOrUnread(part, source));
                return String.join(" + ", names);
            }
            case "RemoveFromBreakZoneFromGame" -> {
                return removeFromBreakZonePatternName(text);
            }
            case "LookTopDeckAddToHandRestBottom" -> {
                return lookAddToHandRestBottomPatternName(text);
            }
            case "LookTopDeckTopOrBottom" -> {
                String then = trailingThenText(text, LOOK_TOP_DECK_TOP_OR_BOTTOM);
                return then == null ? "LookTopDeckTopOrBottom"
                        : "LookTopDeckTopOrBottom + " + matchedPatternName(then, source);
            }
            case "SkipOpponentPhasesNextTurn" -> {
                String tail = skipOpponentPhasesTail(text, source);
                return tail == null ? "SkipOpponentPhasesNextTurn" : "SkipOpponentPhasesNextTurn + " + tail;
            }
            case "DamageZoneSwap" -> {
                Matcher m = DAMAGE_ZONE_SWAP_PATTERN.matcher(text.trim());
                return m.matches() && m.group("draw") != null ? "DamageZoneSwap + DrawCards" : "DamageZoneSwap";
            }
            case "FieldPowerGrantPassive" -> {
                return FIELD_OPPONENT_DEBUFF_PASSIVE.matcher(text.trim()).matches()
                        ? "FieldOpponentPowerDebuff" : "FieldPowerGrant";
            }
            default -> { }
        }
        return SITE_ALIASES.getOrDefault(d.site(), d.site());
    }

    private static String nameOrUnread(String clause, CardData source) {
        String name = matchedPatternName(clause, source);
        return name != null ? name : "?";
    }

    /**
     * The name of one sentence of a choose followup as the chain runs it: a clause
     * {@code targetActionAndEffect} splits ("Activate it, and deal 2000 damage to all …") is named
     * by both parts, since the chain reads it ahead of the single-action branches that
     * {@link #matchedFollowupName} would name it after; anything else is that name, or "?".
     */
    static String chosenFollowupName(String clause, CardData source) {
        ActionResolverChoose.AndJoin j = ActionResolverChoose.splitTargetActionAndEffect(clause, source, 0);
        if (j != null) {
            String left  = matchedFollowupName(j.left(), source);
            String right = j.rightOnChosen() ? matchedFollowupName(j.right(), source) : describeOrName(j.right(), source);
            return "ActionAnd(" + (left != null ? left : "?") + ", " + (right != null ? right : "?") + ")";
        }
        return matchedFollowupName(clause, source);
    }

    /**
     * Returns the name of the first followup pattern that matches {@code followupText}, or
     * {@code null} if no followup pattern recognises it.  The ordering mirrors the precedence
     * used inside {@link #tryParseChooseCharacter}.
     */
    public static String matchedFollowupName(String followupText, CardData source) {
        // Kept for the handful of checks below that must see the "You may": the strip that follows
        // is what lets an optional followup be identified by its effect, but it also erases the
        // difference between an offer and an order.
        final String rawFollowup = followupText.trim();
        // Strip leading "You may " so optional-followup effects are identified correctly
        if (followupText.toLowerCase(Locale.ROOT).startsWith("you may "))
            followupText = followupText.substring("You may ".length()).trim();
        // Mirrors the choose chain, where the modal menu is the first branch of all: its options
        // are quoted card text, and every find() check below would name this for whichever verb it
        // found inside one of them. 3-138H Ceodore read as "PowerBoost".
        if (FOLLOWUP_SELECT_FROM_FOLLOWING.matcher(followupText.trim()).matches())
            return "SelectFollowingActions";
        // Mirrors the choose chain, where the pay-or-else gate is read off the whole followup
        // ahead of every action branch. Named as a gate, the way IfControl and the rest are:
        // the toll is the ability, and naming it after the action alone describes something the
        // card does unconditionally — 20-064C Arkasodara read as plain "Break" while only
        // breaking when the opponent declined to pay 《3》.
        //
        // Gated on parseTargetAction exactly as the executor is, so the name cannot claim a text
        // the effect declines.
        {
            Matcher notPayM = FOLLOWUP_IF_OPP_NOT_PAY_ACTION.matcher(followupText.trim());
            if (notPayM.matches()) {
                String innerText = notPayM.group("effect").trim();
                if (parseTargetAction(innerText, 0) != null) {
                    String inner = matchedFollowupName(innerText, source);
                    return "IfOpponentNotPay(" + notPayM.group("cost").trim() + ": "
                            + (inner != null ? inner : "?") + ")";
                }
            }
        }
        // The same gate priced in cards — 17-041C Yotsuyu.
        {
            Matcher notDiscardM = FOLLOWUP_IF_OPP_NOT_DISCARD_ACTION.matcher(followupText.trim());
            if (notDiscardM.matches()) {
                String innerText = notDiscardM.group("effect").trim();
                if (parseTargetAction(innerText, 0) != null) {
                    String inner = matchedFollowupName(innerText, source);
                    return "IfOpponentNotDiscard(" + notDiscardM.group("count") + ": "
                            + (inner != null ? inner : "?") + ")";
                }
            }
        }
        // The plural-verb grant 21-092R Man in Black puts behind that gate. Anchored end to end,
        // so it can name nothing but this one clause — which is what keeps it clear of the
        // find()-based CannotAttackOrBlock arm further down, the one the pattern's own note warns
        // must never see this sentence whole.
        if (FOLLOWUP_GAINS_QUOTED_CANNOT_ATTACK_OR_BLOCK.matcher(followupText.trim()).matches())
            return "CannotAttackOrBlock";
        // Mirrors parseChooseFollowup: a quoted grant spanning a sentence is settled here, ahead
        // of every find() check below, so the name cannot come from a clause printed inside the
        // quotation. The permanent shape is the only one that resolves, and only when its clause
        // is a real ability — anything else falls through to the unimplemented-followup warning
        // there and so must go unnamed here too.
        {
            // Triggers too, less the two with handlers of their own — the chain's scope, exactly.
            Matcher anyGrantM = FOLLOWUP_GAINS_QUOTED_ABILITY.matcher(followupText.trim());
            if (anyGrantM.matches() && (anyGrantM.group("quoted").contains(". ")
                    || QUOTED_TRIGGER_OPENING.matcher(anyGrantM.group("quoted")).lookingAt()
                       && !FOLLOWUP_GAINS_BREAK_WHEN_DEALT_DAMAGE.matcher(followupText).find()
                       && !FOLLOWUP_GAINS_BREAKTOUCH_BATTLE.matcher(followupText).find())) {
                Matcher permM = FOLLOWUP_GAINS_QUOTED_ABILITY_PERMANENT.matcher(followupText.trim());
                if (permM.matches() && !CardData.parseAutoAbilities(
                        PERMANENCE_REMINDER.matcher(permM.group("quoted").trim())
                                .replaceFirst("").trim()).isEmpty())
                    return "GainsQuotedAbilityPermanent";
                Matcher eotM = FOLLOWUP_GAINS_QUOTED_ABILITY_UNTIL_EOT.matcher(followupText.trim());
                String eotGrant = eotM.find() ? quotedGrantUntilEot(eotM) : null;
                if (eotGrant != null && !CardData.parseAutoAbilities(eotGrant).isEmpty())
                    return "GainsQuotedAutoAbilityUntilEot";
                return null;
            }
        }
        // Mirrors the block parseChooseFollowup runs next, and for the same precedence reason: the
        // power clause and the clause quoted inside the grant are both things the find() checks
        // below would claim, which named Ellone 27-020R "PowerBoost" over a permanent double grant.
        {
            String grantCore = stripRestrictionSentences(followupText);
            if (grantCore.isEmpty()) grantCore = followupText;
            Matcher permBoostM =
                    FOLLOWUP_GAINS_POWER_AND_QUOTED_ABILITY_PERMANENT.matcher(grantCore.trim());
            if (permBoostM.matches()
                    && !CardData.parseAutoAbilities(permBoostM.group("quoted").trim()).isEmpty())
                return "GainsPowerAndQuotedAbilityPermanent";
        }
        // Mirrors the warden-held grant the choose chain reads immediately after that block, and
        // for the same precedence reason: the "+N power" and the keyword both sit in front of the
        // find() checks below, which would name this an ordinary PowerBoost. Carries the same
        // source check the branch does — it only fires when the card named is the ability's own
        // printing — so a text naming some other card is left unnamed rather than misreported.
        if (source != null) {
            Matcher wardenGrantM = FOLLOWUP_GAINS_WHILE_NAMED_ON_FIELD.matcher(followupText.trim());
            if (wardenGrantM.matches()
                    && wardenGrantM.group("name").trim().equalsIgnoreCase(source.name()))
                return "GainsWhileSourceOnField";
        }
        // Mirrors the choose chain, where this sits ahead of the Break Zone and return-to-hand
        // followups for the reason given there: both of them scan with find() for words this
        // sentence contains, and either would name it for one fate applied to both Forwards.
        if (FOLLOWUP_OPPONENT_SPLITS_CHOSEN_BREAK_AND_BOUNCE.matcher(followupText.trim()).matches())
            return "OpponentSplitsChosenBreakAndBounce";
        // Its mirror, where the chosen Forward sustains the grant and the source takes the power
        // (Chocobo 20-050C). Same position, same source check, and named apart from the one above
        // because the two put the boost on opposite cards.
        if (source != null) {
            Matcher selfGrantM = FOLLOWUP_SOURCE_GAINS_WHILE_CHOSEN_ON_FIELD.matcher(followupText.trim());
            if (selfGrantM.matches()
                    && selfGrantM.group("name").trim().equalsIgnoreCase(source.name()))
                return "SourceGainsWhileChosenOnField";
        }
        // Mirrors the choose chain, where the two-tier attacker gate is read before every plain
        // action branch: both of its arms end in ordinary followups, so a find() check below would
        // claim one arm and report it as though it were unconditional. Guarded on both arms having
        // a parser, exactly as the dispatch is, so text the executor declines goes unnamed here too.
        {
            Matcher tieredAtkM = FOLLOWUP_TIERED_ATTACKERS_THIS_TURN.matcher(followupText.trim());
            if (tieredAtkM.matches()) {
                String lowTxt  = tieredAtkM.group("base").trim().replaceAll("(?i)\\bthe\\s+chosen\\s+Forward\\b", "it");
                String highTxt = tieredAtkM.group("upgrade").trim().replaceAll("(?i)\\bthe\\s+chosen\\s+Forward\\b", "it");
                if (parseTargetAction(lowTxt, 0) != null && parseTargetAction(highTxt, 0) != null)
                    return "TieredAttackersThisTurn";
            }
        }
        if (FOLLOWUP_TARGET_CONTROLLER_DISCARDS.matcher(followupText).matches()) return "TargetControllerDiscards";
        if (source != null) {
            Matcher mutM = FOLLOWUP_MUTUAL_POWER_DAMAGE.matcher(followupText);
            if (mutM.find() && mutM.group("srcname").trim().equalsIgnoreCase(source.name()))
                // Named apart when the exchange is gated on a Backup count (Dyne 25-064C), because
                // the two behave differently on the same board and the reports are read to tell
                // which effect a card actually got.
                return mutM.group("bkpthresh") != null
                        ? "MutualPowerDamageIfBackups" : "MutualPowerDamage";
        }
        // The sibling wording, where neither Forward is named because both were just chosen
        // ("Each Forward deals damage equal to its power to the other" — 19-062R Nacht and family).
        // tryParseChooseOneEach has always executed this correctly; only the name was missing, which
        // left the description reading "ChooseCharacter / ? + ?" as though nothing resolved.
        // Must precede the plain FOLLOWUP_DAMAGE check below, which would claim it with find().
        // 7-084C Yojimbo's boost-then-fight reads ahead of it, as in tryParseChooseOneEach.
        if (FOLLOWUP_FORMER_BOOST_OR_EXBURST_THEN_MUTUAL_POWER_DAMAGE.matcher(followupText.trim()).matches())
            return "FormerBoostOrExBurstThenMutualPowerDamage";
        if (FOLLOWUP_EACH_FORWARD_MUTUAL_POWER_DAMAGE.matcher(followupText).find())
            return "EachForwardMutualPowerDamage";
        // Mirrors the choose chain: ahead of DamageForEach, which reads the flat N and reports
        // the multiplier as though it were not there (26-073C Dyne).
        if (FOLLOWUP_DAMAGE_FOR_EACH_DISCARDED_TO_CAST.matcher(followupText).find())
                                                                                      return "DamageForEachDiscardedToCast";
        // Mirrors the choose chain: ahead of the fixed-amount damage name, which this wording
        // does not satisfy — the amount is the damage instance that fired the trigger.
        // Mirrors the choose chain: ahead of the plain RemoveFromGame name, whose pattern is a
        // suffix of this one and reports the sweep as though it were not there.
        if (FOLLOWUP_REMOVE_FROM_GAME_AND_SWEEP.matcher(followupText.trim()).matches())
                                                                                      return "RemoveFromGameAndSweepOpponent";
        if (FOLLOWUP_DAMAGE_SAME_AMOUNT.matcher(followupText.trim()).matches())
                                                                                      return "DamageSameAmountDealt";
        if (FOLLOWUP_DAMAGE_FOR_EACH_COUNTER.matcher(followupText).find())             return "DamageForEachCounter";
        if (FOLLOWUP_DAMAGE_FOR_EACH.matcher(followupText).find())                    return "DamageForEach";
        if (FOLLOWUP_DULL_AND_DAMAGE.matcher(followupText).find())                   return "DullAndDamage";
        if (FOLLOWUP_DAMAGE_AND_DULL.matcher(followupText.trim()).matches())        return "DamageAndDull";
        if (FOLLOWUP_FIRST_AND_OTHER.matcher(followupText).find())                    return "FirstAndOther";
        if (FOLLOWUP_DAMAGE_AND_CONTROLLER_DAMAGE.matcher(followupText).find())       return "DamageAndControllerDamage";
        // Mirrors the choose chain: ahead of the plain damage name, which the first clause of this
        // sentence matches on its own.
        if (FOLLOWUP_DAMAGE_AND_SPLASH_OTHER_OPP_FORWARDS.matcher(followupText.trim()).matches())
                                                                                      return "DamageAndSplashOthers";
        // The opponent-selects twin of the line above, where the selected Forward is the one
        // spared rather than the one hit. Ahead of the plain damage name for the same reason: the
        // amount here belongs to the others, and "Damage" would read it as the target's.
        if (OPP_SELECTS_SPLASH_OTHER_OPP_FORWARDS.matcher(followupText.trim()).matches())
                                                                                      return "SplashOtherOppForwards";
        // 18-033R Yuna, the same complement with a different verb. Ahead of the plain dull/freeze
        // names, which would read the sweep as landing on the selected Forward rather than sparing it.
        if (OPP_SELECTS_DULL_FREEZE_OTHER_OPP_FORWARDS.matcher(followupText.trim()).matches())
                                                                                      return "DullFreezeOtherOppForwards";
        // Mirrors the choose chain, and ahead of the plain damage name for the same reason given
        // there: this sentence pair contains a "Deal it 3000 damage" that FOLLOWUP_DAMAGE finds,
        // which would report Ace 16-002H as dealing a flat 3000 and drop the per-Element multiplier
        // the reveal exists to produce.
        if (FOLLOWUP_REVEAL_HAND_DAMAGE_PER_ELEMENT.matcher(followupText).find())
                                                                                      return "RevealHandDamagePerElement";
        // Cactuar 12-042C, and ahead of the plain damage name for the same reason: the last of its
        // three sentences is a "deal it 10000 damage" that FOLLOWUP_DAMAGE finds on its own.
        if (FOLLOWUP_OPP_REVEAL_TOP_COST_BRANCH_DAMAGE.matcher(followupText).find())
                                                                                      return "OppRevealTopCostBranchDamage";
        // Noctis 18-139S, whose damage carries no number at all — its amount is the arriving
        // Forward's power. The choose chain has resolved this correctly since it was wired; only
        // the name was missing, which reported the card as "ChooseCharacter / ?" as though the
        // damage were being dropped.
        if (FOLLOWUP_ENTERED_FORWARD_POWER_DAMAGE_TO_CHOSEN.matcher(followupText).find())
                                                                                      return "EnteredForwardPowerDamageToChosen";
        // The "If you control N or more …, deal it X damage" gate, ahead of the plain damage name
        // for the reason its three neighbours above are: that one finds "deal it 8000 damage" in
        // the middle of this sentence and reports the card as dealing a flat 8000, with the
        // condition nowhere in the description. The choose chain has dispatched this correctly
        // since it was wired — 3-001C Red Mage and 6-083H Y'shtola read as unconditional here and
        // only here.
        Matcher selfCondDamageM = FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_DAMAGE.matcher(followupText);
        if (selfCondDamageM.matches() && selfControlsGate(selfCondDamageM) != null)
                                                                                      return "IfSelfControlsNElementTypeDamage";
        if (FOLLOWUP_END_OF_TURN_COND_DAMAGE.matcher(followupText).find())            return "EndOfTurnIfControlDamage";
        if (FOLLOWUP_DAMAGE_IF_DULL.matcher(followupText.trim()).matches())           return "DamageIfDull";
        if (FOLLOWUP_DAMAGE.matcher(followupText).find())                             return "Damage";
        if (FOLLOWUP_DAMAGE_EXPR.matcher(followupText).find())                        return "DamageExpr";
        if (FOLLOWUP_DIVIDE_DAMAGE_AMONG_CHOSEN.matcher(followupText).find())         return "DivideDamageAmongChosen";
        if (FOLLOWUP_ACTIVATE_AND_GAIN_CONTROL_EOT.matcher(followupText).find())        return "ActivateAndGainControlEOT";
        // The "If you control N or more …, <action>" gate comes before the plain action checks
        // below, which scan for their verb with find() and would otherwise claim the gated form as
        // unconditional. Guarded on parseTargetAction exactly as the dispatch is, so texts whose
        // action is not a recognised target action still fall through to their own handler.
        Matcher selfCondActionM = FOLLOWUP_IF_SELF_CONTROLS_N_ELEMENT_TYPE_ACTION.matcher(followupText);
        if (selfCondActionM.matches()
                && parseTargetAction(selfCondActionM.group("action").trim(), 0) != null
                && selfControlsGate(selfCondActionM) != null)
            return "IfSelfControlsNElementTypeAction";
        // Its distinct-Element sibling, here for the same reason and guarded the same way.
        Matcher distinctElemM = FOLLOWUP_IF_DISTINCT_ELEMENTS_ACTION.matcher(followupText);
        if (distinctElemM.matches()
                && parseTargetAction(distinctElemM.group("action").trim(), 0) != null)
            return "IfDistinctElementsAction";
        // The per-target cost gate, a third sibling of the two above and placed with them for the
        // identical reason: the plain Break, return and deck checks further down scan with find()
        // and were naming all eleven printings of this gate as unconditional. Guarded on
        // parseTargetAction as the dispatch is, so a payoff that vocabulary cannot read falls
        // through to its own handler rather than being reported as gated here.
        // A count the gate refuses over a readable payoff is unread there, so it is unnamed here.
        Matcher costLeActM = FOLLOWUP_COST_LE_FIELD_COUNT_ACTION.matcher(followupText.trim());
        if (costLeActM.matches() && parseTargetAction(costLeActM.group("payoff").trim(), 0) != null) {
            if (ActionResolverChoose.costGateUnreadable(costLeActM)) return null;
            // Named by what the payoff resolves to, not by echoing its printed words. 28-080C
            // Gurdy prints "break it and Gurdy" and the target-action vocabulary reads only the
            // first half of that, so quoting the text would advertise a second break that does not
            // happen — the description overstating the behaviour, which is its own hazard.
            String payoffName = matchedFollowupName(costLeActM.group("payoff").trim(), source);
            return (costLeActM.group("damage") != null ? "CostLeDamage(" : "CostLeFieldCount(") + (payoffName != null ? payoffName : "?") + ")";
        }
        if (FOLLOWUP_ACTIVATE_AND_NEGATE_DAMAGE.matcher(followupText).find())          return "ActivateAndNegateDamage";
        if (FOLLOWUP_NEGATE_DAMAGE.matcher(followupText).find())                      return "NegateDamage";
        if (FOLLOWUP_GAIN_CONTROL_WHILE_CARD.matcher(followupText).find())            return "GainControlWhileCard";
        if (FOLLOWUP_GAIN_CONTROL_EOT.matcher(followupText).find())                   return "GainControlEOT";
        if (FOLLOWUP_GAIN_CONTROL.matcher(followupText).find())                       return "GainControl";
        if (FOLLOWUP_SELF_AND_TARGET_GAIN_QUOTE_UNTIL_OPP_TURN.matcher(followupText).find()) return "SelfAndTargetGainUntilOppTurn";
        if (FOLLOWUP_TARGET_NEXT_SPECIAL_FREE.matcher(followupText).find())              return "TargetNextSpecialFree";
        if (FOLLOWUP_CAST_IT_FROM_BZ_ANYTIME_NO_HAND.matcher(followupText).find())      return "CastItFromBzAnytime";
        if (FOLLOWUP_GAINS_CANNOT_BE_CHOSEN.matcher(followupText).find())             return "GainsCannotBeChosen";
        if (FOLLOWUP_CANNOT_BE_BROKEN.matcher(followupText).find())                  return "CannotBeBroken";
        if (FOLLOWUP_CANNOT_BE_BROKEN_SIMPLE.matcher(followupText).find())           return "CannotBeBrokenSimple";
        if (FOLLOWUP_CANNOT_BE_BROKEN_BY_NON_DMG.matcher(followupText).find())      return "CannotBeBrokenByNonDmg";
        if (FOLLOWUP_IF_PUT_TO_BZ_THIS_TURN_RFG_INSTEAD.matcher(followupText).find()) return "IfPutToBzThisTurnRfgInstead";
        // The Choose chain resolves this secondary; without an entry here 7-055R Chocobo reported
        // "PowerBoost + ?" and read like a card handing out power for nothing.
        if (SECONDARY_WHEN_TARGET_LEAVES_PUT_SELF_TO_BZ.matcher(followupText).matches())
            return "WhenTargetLeavesPutSelfToBz";
        if (FOLLOWUP_SOURCE_GAINS_TARGET_ACTION_ABILITIES.matcher(followupText).matches())
                                                                                      return "GainsTargetActionAbilities";
        if (FOLLOWUP_GAINS_BREAK_WHEN_DEALT_DAMAGE.matcher(followupText).find())     return "BreakWhenDealtDamage";
        if (FOLLOWUP_GAINS_BREAKTOUCH_BATTLE.matcher(followupText).find())           return "BreaktouchBattle";
        if (FOLLOWUP_CANNOT_BE_CHOSEN_BOTH.matcher(followupText).find())              return "CannotBeChosenBoth";
        if (FOLLOWUP_CANNOT_BE_CHOSEN_SUMMONS.matcher(followupText).find())           return "CannotBeChosenSummons";
        if (FOLLOWUP_CANNOT_BE_CHOSEN_ABILITIES.matcher(followupText).find())         return "CannotBeChosenAbilities";
        if (FOLLOWUP_CANNOT_BE_RETURNED_TO_HAND.matcher(followupText).find()
                || FOLLOWUP_GAINS_QUOTED_CANNOT_BE_RETURNED.matcher(followupText.trim()).matches()) return "CannotBeReturnedToHand";
        if (FOLLOWUP_CANNOT_BECOME_DULL_BY_OPP.matcher(followupText).find())          return "CannotBecomeDullByOpp";
        if (FOLLOWUP_DULL_OR_ACTIVATE.matcher(followupText).find())                   return "DullOrActivate";
        if (FOLLOWUP_DULL_OR_FREEZE.matcher(followupText).find())                     return "DullOrFreeze";
        // Ahead of the plain Activate name below, whose unanchored pattern is this sentence's
        // prefix — the same order the choose chain dispatches these two in.
        if (FOLLOWUP_ACTIVATE_LOSE_ABILITIES_BECOME_FORWARD_PERMANENT.matcher(followupText).matches())
                                                                                      return "ActivateLoseAbilitiesBecomeForwardPermanent";
        if (FOLLOWUP_ACTIVATE_AND_GAINS_MUST_BLOCK.matcher(followupText.trim()).find())
                                                                                      return "ActivateAndMustBlock";
        if (FOLLOWUP_ACTIVATE.matcher(followupText).find())                           return "Activate";
        if (FOLLOWUP_ELEMENT_BECOMES.matcher(followupText).matches())                  return "ElementBecomes";
        if (FOLLOWUP_DULL_FREEZE_IF_DAMAGED.matcher(followupText.trim()).matches())    return "DullAndFreezeIfDamaged";
        if (FOLLOWUP_DULL.matcher(followupText).find()
                && !FOLLOWUP_DULL_AND_FREEZE.matcher(followupText).find()
                && !FOLLOWUP_DULL_OR_FREEZE.matcher(followupText).find())             return "Dull";
        if (FOLLOWUP_DULL_AND_FREEZE.matcher(followupText).find())                    return "DullAndFreeze";
        if (FOLLOWUP_FREEZE.matcher(followupText).find())                             return "Freeze";
        // Must precede Break, mirroring the Choose dispatch: "break it and draw 1 card" contains
        // "break it", so the plain Break name hid 24-065H Fenrir's cost comparison entirely.
        if (FOLLOWUP_IF_COST_EQUALS_DISCARD_BREAK_DRAW.matcher(followupText).find())
            return "IfCostEqualsExtraCostDiscardBreakDraw";
        if (FOLLOWUP_DAMAGE_EXTRA_COST_POWER.matcher(followupText).find())
            return "DamageEqualToExtraCostPower";
        if (FOLLOWUP_DAMAGE_REVEALED_FORWARD_POWER.matcher(followupText).find())
            return "DamageEqualToRevealedForwardPower";
        // Mirrors the choose chain: read ahead of the plain break, which find()s "break it" inside
        // this sentence and would report an unconditional one.
        if (FOLLOWUP_BREAK_IF_POWER_CHANGED.matcher(followupText.trim()).matches())
            return "BreakIfPowerChanged";
        PickCondition breakGate = breakConditionOf(followupText.trim(), source);
        if (breakGate != null)                                                         return "BreakIf(" + breakGate.label() + ")";
        if (FOLLOWUP_BREAK.matcher(followupText).find())                              return "Break";
        if (FOLLOWUP_LOSE_ABILITIES_AND_POWER_BECOMES.matcher(followupText).find())    return "LoseAllAbilitiesAndPowerBecomes";
        if (FOLLOWUP_LOSE_ABILITIES_AND_POWER_REDUCE.matcher(followupText.trim()).matches())
            return "LoseAllAbilitiesAndPowerReduce";
        // Mirrors the choose chain: the standing silence is checked ahead of the until-end-of-turn
        // one, and carries the same source check — the branch there only fires when the card named
        // is the ability's own printing, so naming it without that would report an effect parse
        // declines.
        // Mirrors the choose chain, and ahead of the activate branch for the reason stated there:
        // ACTIVATE_NAMED_CARD finds the "activate" inside this sentence and would name it
        // ActivateNamedCard, which is what it used to report for Unei 5-027R.
        if (source != null) {
            Matcher noActM = FOLLOWUP_DOES_NOT_ACTIVATE_WHILE_NAMED_ON_FIELD.matcher(followupText.trim());
            if (noActM.matches() && noActM.group("name").trim().equalsIgnoreCase(source.name()))
                return "DoesNotActivateWhileSourceOnField";
        }
        if (source != null) {
            Matcher wardenM = FOLLOWUP_LOSES_ABILITIES_WHILE_NAMED_ON_FIELD.matcher(followupText.trim());
            if (wardenM.matches() && wardenM.group("name").trim().equalsIgnoreCase(source.name()))
                return "LosesAbilitiesWhileSourceOnField";
        }
        if (FOLLOWUP_LOSE_CATEGORIES_AND_ABILITIES_EOT.matcher(followupText.trim()).matches())
            return "LoseCategoriesAndAbilitiesEot";
        if (FOLLOWUP_LOSE_ALL_ABILITIES_EOT.matcher(followupText).find())              return "LoseAllAbilitiesEot";
        if (FOLLOWUP_REMOVE_FROM_GAME_AND_NAMED.matcher(followupText).find())          return "RemoveFromGameAndNamed";
        if (FOLLOWUP_REMOVE_FROM_GAME.matcher(followupText).find())                   return "RemoveFromGame";
        if (SECONDARY_PLAY_REMOVED_ONTO_FIELD.matcher(followupText).find())           return "PlayRemovedOntoField";
        if (FOLLOWUP_PLAY_IF_COST_LE_JOB_COUNT.matcher(followupText).matches())       return "PlayIfCostLeJobCount";
        // Reached only by the "onto your field" wording: everything else this could match is
        // claimed by the general cost gate above, exactly as it is in the choose parser.
        if (FOLLOWUP_PLAY_IF_COST_LE_FIELD_COUNT.matcher(followupText.trim()).matches())
                                                                                      return "PlayIfCostLeFieldCount";
        // The plural spelling of the same gate (B-026 Exdeath), which the choose chain reads
        // through the same branch — named apart so the two printings stay tellable in a report.
        if (FOLLOWUP_PLAY_ALL_AMONG_THEM_COST_LE_FIELD_COUNT.matcher(followupText.trim()).matches())
                                                                                      return "PlayAllAmongThemCostLeFieldCount";
        // Mirrors the Choose chain, where the two-sentence form is read ahead of this one.
        if (FOLLOWUP_MAY_PAY_X_PLAY_IF_COST_IS_X.matcher(followupText.trim()).matches())
                                                                                      return "MayPayXPlayIfCostIsX";
        if (FOLLOWUP_PLAY_IF_COST_IS_X.matcher(followupText).matches())               return "PlayIfCostIsX";
        if (FOLLOWUP_RETURN_IF_COST_LE_HAND.matcher(followupText).matches())          return "ReturnIfCostLeHand";
        // Must precede PlayOntoField and AddToHand: this followup ends in the destination they
        // scan for, and both use find(), so either would claim it and report a search of the deck
        // as an action taken on the chosen target.
        if (FOLLOWUP_SEARCH_MATCHING_CHOSEN.matcher(followupText).matches())          return "SearchMatchingChosen";
        if (FOLLOWUP_SELECT_SAME_NAME_IN_BZ.matcher(followupText).matches())          return "SelectSameNameInBzToHand";
        // Mirrors the choose chain: ahead of PlayOntoField, which this wording does not satisfy.
        if (FOLLOWUP_PLAY_ONTO_OWN_FIELD.matcher(followupText.trim()).matches())      return "PlayOntoOwnField";
        // Mirrors the choose chain, which reads Faris's total-power gate ahead of the plain play.
        Matcher totalPowerM = FOLLOWUP_IF_TOTAL_POWER_PLAY_ONTO_FIELD.matcher(followupText.trim());
        if (totalPowerM.matches()) return "PlayOntoFieldIfTotalPower(" + totalPowerM.group("total") + ")";
        // Mirrors the choose chain for Gadgeteer 11-089C's cost gate, for the same reason.
        if (FOLLOWUP_PLAY_IF_COST_IS_TOTAL_REMOVED.matcher(followupText.trim()).matches())
            return "PlayIfCostIsTotalRemoved";
        if (FOLLOWUP_PLAY_ONTO_FIELD.matcher(followupText).find())                    return "PlayOntoField";
        // Mirrors the choose chain, where this is read off the whole followup: the removal
        // half alone is a standalone effect and the damage half has no count to scale by.
        if (FOLLOWUP_RFG_OPP_BZ_DAMAGE_PER_CARD_REMOVED.matcher(followupText.trim()).matches())
            return "RfgOppBzDamagePerCardRemoved";
        if (FOLLOWUP_ADD_TO_HAND.matcher(followupText).find())                        return "AddToHand";
        if (FOLLOWUP_RETURN_AND_NAMED_TO_OWNERS_HAND.matcher(followupText).find())    return "ReturnAndNamedToOwnersHand";
        if (FOLLOWUP_RETURN_TO_OWNERS_HAND.matcher(followupText).find())              return "ReturnToOwnersHand";
        if (FOLLOWUP_RETURN_TO_YOUR_HAND.matcher(followupText).find())                return "ReturnToYourHand";
        if (FOLLOWUP_PUT_TOP_OR_BOTTOM_OF_DECK.matcher(followupText).find())          return "PutTopOrBottomOfDeck";
        if (FOLLOWUP_PUT_BOTTOM_OF_DECK.matcher(followupText).find())                 return "PutBottomOfDeck";
        // The two Break-Zone-salvage forms, mirroring their adjacency in the choose chain. Both are
        // disjoint from the owner's-deck patterns around them ("your deck" vs "its owner's deck").
        if (FOLLOWUP_PUT_TOP_OF_YOUR_DECK.matcher(followupText).find())               return "PutTopOfYourDeck";
        // The compound form is guarded on its trailing effect having a parser, exactly as the
        // dispatch is, so a text the executor declines goes unnamed here too.
        {
            Matcher bottomThenM = FOLLOWUP_PUT_BOTTOM_OF_YOUR_DECK_AND_THEN.matcher(followupText);
            if (bottomThenM.find()) {
                String alsoTxt  = bottomThenM.group("also").trim();
                String alsoName = parse(alsoTxt, source) != null ? matchedPatternName(alsoTxt, source) : null;
                if (alsoName != null) return "PutBottomOfYourDeckThen[" + alsoName + "]";
            }
        }
        if (FOLLOWUP_PUT_BOTTOM_OF_YOUR_DECK.matcher(followupText).find())            return "PutBottomOfYourDeck";
        if (FOLLOWUP_PUT_TOP_OF_DECK.matcher(followupText).find())                    return "PutTopOfDeck";
        if (FOLLOWUP_PUT_UNDER_TOP_OF_DECK.matcher(followupText).find())              return "PutUnderTopOfDeck";
        if (FOLLOWUP_CANNOT_BLOCK.matcher(followupText).find())                       return "CannotBlock";
        if (FOLLOWUP_ONLY_BLOCKED_BY_COST_LE_OWN.matcher(followupText).find())        return "OnlyBlockedByCostLeOwn";
        if (FOLLOWUP_CANNOT_BE_BLOCKED.matcher(followupText).find())                  return "CannotBeBlocked";
        // Mirrors the choose chain, including its guard: the grant is only claimed when the quoted
        // ability is one the engine reads, so a quotation nothing implements still reports as "?".
        Matcher fuQuoted = FOLLOWUP_GAINS_QUOTED_ABILITY_UNTIL_EOT.matcher(followupText);
        if (fuQuoted.find()) {
            String fuGrant = quotedGrantUntilEot(fuQuoted);
            if (fuGrant != null) {
                if (AutoAbilityTriggers.FA_OUTGOING_DAMAGE_TO_OPPONENT_SETS_TO.matcher(fuGrant).matches())
                                                                                      return "GainsDamageToOpponentSetsTo";
                if (grantedThisForwardCannotBeBlockedByCost(fuGrant) != null)         return "GainsCannotBeBlockedByCost";
            }
        }
        // Mirrors the choose chain: the two counter-selection followups, then the two named
        // must-block forms ahead of the unqualified one.
        if (FOLLOWUP_SELECT_COUNTER_AND_ADD_SAME_TYPE.matcher(followupText.trim()).matches())
                                                                                      return "DuplicateCounter";
        if (FOLLOWUP_SELECT_COUNTER_AND_DOUBLE_SAME_TYPE.matcher(followupText.trim()).matches())
                                                                                      return "DoubleCounterType";
        if (FOLLOWUP_GAINS_MUST_BLOCK_NAMED_UNTIL_EOT.matcher(followupText).find())   return "MustBlockNamed";
        if (FOLLOWUP_MUST_BLOCK_NAMED_INLINE.matcher(followupText).find())            return "MustBlockNamed";
        if (FOLLOWUP_MUST_BLOCK.matcher(followupText).find())                         return "MustBlock";
        if (FOLLOWUP_CANNOT_ATTACK.matcher(followupText).find())                      return "CannotAttack";
        if (FOLLOWUP_CANNOT_ATTACK_PERSISTENT.matcher(followupText).find())            return "CannotAttackPersistent";
        // Mirrors the choose chain: the compound grant is read before the plain compulsion.
        if (FOLLOWUP_GAINS_QUOTED_EOT_AND_SELF_POWER_BOOST.matcher(followupText.trim()).matches())
            return "GainsQuotedEotAndSelfPowerBoost";
        if (isMustAttackAndMustBlockGrant(followupText))                              return "MustAttackAndMustBlock";
        if (FOLLOWUP_MUST_ATTACK.matcher(followupText).find())                        return "MustAttack";
        // Must precede the plain form, mirroring the choose chain: that pattern's find() would take
        // the first clause and lose the action-ability half.
        if (FOLLOWUP_CANNOT_ATTACK_OR_BLOCK_AND_NEGATE_DAMAGE.matcher(followupText.trim()).matches())
            return "CannotAttackOrBlockAndNegateDamage";
        if (FOLLOWUP_CANNOT_ATTACK_OR_BLOCK_AND_NO_ACTION_ABILITIES.matcher(followupText).find())
            return "CannotAttackOrBlockOrUseActionAbilities";
        if (FOLLOWUP_CANNOT_ATTACK_OR_BLOCK.matcher(followupText).find())             return "CannotAttackOrBlock";
        if (FOLLOWUP_CANNOT_ATTACK_OR_BLOCK_PERSISTENT.matcher(followupText).find())  return "CannotAttackOrBlockPersistent";
        // Mirrors the choose chain: the board-wide scope is read ahead of the single-target one.
        if (FOLLOWUP_ALL_FORWARDS_POWER_BECOMES.matcher(followupText.trim()).matches())
            return "AllForwardsPowerBecomes";
        if (FOLLOWUP_POWER_BECOMES.matcher(followupText).find())                      return "PowerBecomes";
        if (FOLLOWUP_POWER_BOOST.matcher(followupText).find())                        return "PowerBoost";
        if (FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH.matcher(followupText).find())              return "PowerBoostUntilForEach";
        if (FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH_JOB.matcher(followupText).find())         return "PowerBoostUntilForEachJob";
        if (FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH_COUNTER.matcher(followupText).find())      return "PowerBoostUntilForEachCounter";
        if (FOLLOWUP_POWER_BOOST_UNTIL_FOR_EACH_SELF_DMG.matcher(followupText).find())    return "PowerBoostUntilForEachSelfDmg";
        if (FOLLOWUP_POWER_BOOST_UNTIL.matcher(followupText).find())                      return "PowerBoostUntil";
        // Must precede the two plain keyword grants, mirroring the parse order in
        // ActionResolverChoose — "First Strike or Brave" is a choice, not a pair.
        if (FOLLOWUP_KEYWORD_GRANT_CHOICE.matcher(followupText).find())               return "KeywordGrantChoice";
        if (FOLLOWUP_KEYWORD_GRANT.matcher(followupText).find())                      return "KeywordGrant";
        if (FOLLOWUP_KEYWORDS_AND_ATTACK_TWICE_UNTIL.matcher(followupText.trim()).matches())
            return "KeywordGrantAndAttackTwice";
        if (FOLLOWUP_KEYWORD_GRANT_UNTIL.matcher(followupText).find())               return "KeywordGrant";
        if (FOLLOWUP_HALVE_POWER.matcher(followupText.trim()).matches())              return "HalvePower";
        {
            // Named by scope: 17-027R Shiva stops only what its target deals to a Forward outside
            // combat, where 23-024R Shiva and 24-056C Cu Sith stop everything it deals.
            Matcher outZeroM = FOLLOWUP_OUTGOING_DMG_ZERO_THIS_TURN.matcher(followupText.trim());
            if (outZeroM.matches())
                return outZeroM.group("nonbattle") != null
                        ? "ZeroOutgoingAbilityDamageToForwards" : "ZeroAllOutgoingDamage";
            // Its incoming twin, named the same way: 30-091C White Mage stops only ability damage,
            // where 30-057H Kimahri stops everything.
            Matcher inZeroM = FOLLOWUP_INCOMING_DMG_ZERO_THIS_TURN.matcher(followupText.trim());
            if (inZeroM.matches())
                return inZeroM.group("abilities") != null
                        ? "ZeroIncomingAbilityDamage" : "ZeroAllIncomingDamage";
        }
        if (FOLLOWUP_POWER_REDUCE.matcher(followupText).find())                       return "PowerReduce";
        if (FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH_HAND.matcher(followupText).find())  return "PowerReduceUntilForEachHand";
        // The payoff half of the clause above, which the ". " split reports separately even though
        // the parser resolves the two together.
        if (FOLLOWUP_IF_POWER_BECAME_ZERO_DRAW.matcher(followupText).matches())      return "IfPowerBecameZeroDraw";
        // Mirrors the choose chain, where both of these precede every other reduction branch: they
        // all find() a bare "it loses N power" inside these sentences and would drop the multiplier.
        if (FOLLOWUP_POWER_REDUCE_FOR_EACH_CAST_SUMMON_CP.matcher(followupText.trim()).matches())
            return "PowerReduceForEachCastSummonCp";
        if (FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH_ATTACKER.matcher(followupText.trim()).matches())
            return "PowerReduceForEachAttacker";
        Matcher reduceCountM = FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH_COUNT.matcher(followupText.trim());
        if (reduceCountM.matches() && reduceForEachCount(reduceCountM, source) != null)
            return "PowerReduceUntilForEachCount";
        // Mirrors the two handlers: a self-side state count is declined there, so naming it here
        // would report a branch that never ran.
        Matcher pruferM = FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH.matcher(followupText);
        if (pruferM.find() && !reduceForEachSelfState(pruferM))                       return "PowerReduceUntilForEach";
        // Mirrors the choose chain, which reads this ahead of the plain reduction.
        Matcher reduceAndGainM = FOLLOWUP_POWER_REDUCE_UNTIL_AND_SELF_GAINS.matcher(followupText.trim());
        if (reduceAndGainM.matches() && source != null
                && reduceAndGainM.group("self").trim().equalsIgnoreCase(source.name()))     return "PowerReduceUntilAndSelfGains";
        if (FOLLOWUP_POWER_REDUCE_UNTIL.matcher(followupText).find())                 return "PowerReduceUntil";
        if (OPPONENT_DISCARD.matcher(followupText).find())                            return "OpponentDiscard";
        if (source != null) {
            Matcher selfM = SELF_POWER_BOOST.matcher(followupText);
            if (selfM.find() && selfM.group("selfsubject").trim().equalsIgnoreCase(source.name()))
                return "SelfPowerBoost";
        }
        if (FOLLOWUP_PLACE_COUNTER_ON_IT.matcher(followupText).find())                 return "PlaceCounterOnIt";
        if (FOLLOWUP_REMOVE_ONE_COUNTER.matcher(followupText).find())                  return "RemoveOneCounter";
        if (BECOME_FORWARD_UNTIL_EOT_PATTERN.matcher(followupText).find())             return "BecomeForwardUntilEot";
        if (FOLLOWUP_CANCEL_EFFECT.matcher(followupText).find())                      return "CancelEffect";
        // Mirrors the choose chain: the source-scoped shield ahead of the unqualified one it
        // would otherwise be claimed by.
        if (FOLLOWUP_SHIELD_NEXT_OPP_EFFECT_DMG_ZERO.matcher(followupText).find())
                                                                                      return "ShieldNextOppEffectDmgZero";
        if (FOLLOWUP_SHIELD_NEXT_DMG_ZERO.matcher(followupText).find())               return "ShieldNextDmgZero";
        if (FOLLOWUP_SHIELD_NEXT_ABILITY_DMG_REDUCTION.matcher(followupText).find())   return "ShieldNextAbilityDmgReduction";
        // Mirrors the choose chain: the billed form is checked ahead of the plain reduction, and
        // carries the same source check — the branch there only fires when the card being billed is
        // the ability's own source, so naming it without that would report an effect parse declines.
        if (source != null) {
            Matcher kickM = FOLLOWUP_SHIELD_NEXT_DMG_REDUCTION_KICKBACK.matcher(followupText);
            if (kickM.find() && kickM.group("name").trim().equalsIgnoreCase(source.name()))
                return "ShieldNextDmgReductionKickback";
        }
        if (FOLLOWUP_SHIELD_NEXT_DMG_REDUCTION.matcher(followupText).find())          return "ShieldNextDmgReduction";
        if (FOLLOWUP_DEBUFF_INCOMING_DMG_INCREASE.matcher(followupText).find())       return "DebuffIncomingDmgIncrease";
        if (FOLLOWUP_DOUBLE_NEXT_OUTGOING.matcher(followupText).find())               return "DoubleNextOutgoingDamage";
        if (FOLLOWUP_DOUBLE_INCOMING_DAMAGE_THIS_TURN.matcher(followupText).find())    return "DoubleIncomingDamageThisTurn";
        if (FOLLOWUP_SHIELD_NEXT_OUTGOING_ZERO.matcher(followupText).find())          return "ShieldNextOutgoingZero";
        if (FOLLOWUP_OUTGOING_DMG_BOOST_THIS_TURN.matcher(followupText).find())       return "OutgoingDmgBoostThisTurn";
        if (FOLLOWUP_SHIELD_NONLETHAL.matcher(followupText).find())                   return "ShieldNonLethal";
        if (FOLLOWUP_GAINS_SHIELD_ABILITY_ONLY.matcher(followupText).find())          return "GainsShieldAbilityOnly";
        // Unanchored on purpose, unlike the choose chain's arm, which takes only a followup that is
        // this sentence and nothing else (see FOLLOWUP_PUT_TO_BREAK_ZONE_PRIMARY). This one is
        // asked to name followups that legitimately carry more — 24-106H's paid-extra-cost upgrade,
        // 15-122L Mog (VI) and 25-089R Cagnazzo's "…instead" branch, 17-121H Frimelda's quoted
        // grant — and anchoring it dropped all four to an unnamed "?" for no gain.
        if (FOLLOWUP_PUT_TO_BREAK_ZONE.matcher(followupText).find())                  return "PutToBreakZone";
        if (FOLLOWUP_SELECT_NUMBER_REVEAL_BREAK.matcher(followupText).find())         return "SelectNumberRevealBreak";
        if (FOLLOWUP_IF_OPPONENT_CONTROLS_FORWARDS_DAMAGE.matcher(followupText).matches()) return "IfOppControlsForwardsDamage";
        // The self-controls damage gate is named far above, ahead of the plain "Damage" arm that
        // would otherwise find its damage clause and drop the condition.
        if (FOLLOWUP_REVEAL_TOP_N_DAMAGE_PER_CP_ADD_ALL_TO_HAND.matcher(followupText).find()) return "RevealTopNDamagePerCpAddAllToHand";
        if (FOLLOWUP_REVEAL_TOP_N_JOB_DEAL_DMG_PLACE_BOTTOM.matcher(followupText).find())    return "RevealTopNJobDealDmgPlaceBottom";
        if (FOLLOWUP_REVEAL_TOP_N_SHUFFLE_BOTTOM_IF_JOB_DAMAGE.matcher(followupText).find()) return "RevealTopNShuffleBottomIfJobDamage";
        // Mirrors the choose chain's general quoted-auto-ability grant, including its position:
        // last, so the dedicated branches that represent a particular quotation as a rule rather
        // than as granted text — Vallaide 22-020R's, whose sentence parses here too — keep the
        // names they already report.
        {
            Matcher autoGrantM = FOLLOWUP_GAINS_QUOTED_ABILITY_UNTIL_EOT.matcher(followupText);
            String autoGrant = autoGrantM.find() ? quotedGrantUntilEot(autoGrantM) : null;
            if (autoGrant != null && !CardData.parseAutoAbilities(autoGrant).isEmpty())
                return "GainsQuotedAutoAbilityUntilEot";
        }
        return null;
    }

    /**
     * Returns a full description of which patterns cover {@code effectText}, including
     * primary, followup, and secondary layers.  A {@code "?"} in the result means that
     * layer has no matching pattern yet.  Returns {@code null} if no primary pattern matches.
     */
    /**
     * Describes one clause of a composite ability, degrading the way the gate descriptions do:
     * the full description when there is one, the pattern name when there is only that, and "?"
     * — this report's marker for an undescribed layer — when the clause is unrecognised.
     */
    private static String describeOrName(String clause, CardData source) {
        if (clause == null) return "?";
        String desc = fullDescription(clause, source);
        if (desc != null) return desc;
        String name = matchedPatternName(clause, source);
        return name != null ? name : "?";
    }

    /**
     * {@link #fullDescription} of {@code text}, or {@code "?"} when nothing describes it — the
     * same marker the choose block uses for a followup it could not read, so a gate whose inner
     * effect is unsupported reads as a gate over an unknown rather than as an unparsed card.
     */
    private static String descOrUnread(String text, CardData source) {
        String d = fullDescription(text.trim(), source);
        return d != null ? d : "?";
    }

    public static String fullDescription(String effectText, CardData source) {
        // Through the shared helper rather than a second copy of its regex: the two had already
        // drifted, and this one still ate the plural in a clause opening "EX Bursts of cards …".
        effectText = stripExBurstPrefix(effectText);
        effectText = effectText.replaceFirst("(?i)^Then,?\\s+", "").trim();
        effectText = effectText.replaceFirst("(?i)^also\\s+", "").trim();

        // Described from the site dispatch() picked, exactly as the name is, so a description
        // cannot describe a parser parse() did not run. Probed again at X = 1 for the reason
        // matchedPatternName() is. A site with no entry below is described by its name.
        Dispatch claimed = dispatch(effectText, source, 0);
        if (claimed == null) claimed = dispatch(effectText, source, 1);
        if (claimed == null) return null;
        final String site = claimed.site();
        final String asGiven = effectText;

        // Each tier is described inside the threshold it is gated on, the way the control gates
        // below describe what they guard.
        //
        // Read from the text as given, ahead of the restriction strip below: this pattern is
        // anchored over the whole text, and the strip rewrites G'raha Tia 27-044L's — "also during
        // this turn, …" answers one of the restriction patterns — so by the time the strip has run
        // there is nothing left for an end-to-end match to hold on to.
        if (site.equals("RevealTopNTieredByDistinctElements")) {
            Matcher rt = REVEAL_TOP_N_TIERED_BY_DISTINCT_ELEMENTS.matcher(effectText.trim());
            if (!rt.matches()) return "RevealTopNTieredByDistinctElements";
            StringBuilder sb = new StringBuilder("RevealTop" + rt.group("reveal") + "Elements(");
            String sep = "";
            for (String[] tier : new String[][] {
                    { rt.group("t1"), rt.group("e1") },
                    { rt.group("t2"), rt.group("e2") },
                    { rt.group("t3"), rt.group("e3") } }) {
                if (tier[0] == null) continue;
                sb.append(sep).append(tier[0]).append("+: ")
                  .append(describeOrName(tier[1].trim(), source));
                sep = " | ";
            }
            return sb.append(")").toString();
        }
        // Arciela 18-128H's thresholds, described the same way and read from the text as given for
        // the same reason: the pattern is anchored over the whole ability, and the strip below would
        // take the trailing "(If you reveal 3 or more cards of each Element, …)" reminder off the end
        // and leave nothing for an end-to-end match to hold.
        if (site.equals("RevealHandElementThresholds")) {
            String revealDesc = ActionResolverHand.revealHandElementThresholdsDescription(effectText, source);
            if (revealDesc != null) return revealDesc;
        }
        // Every entry below reads the text with its trailing use-restriction sentences stripped.
        String noRestriction = stripRestrictionSentences(effectText);
        if (!noRestriction.isEmpty()) effectText = noRestriction;
        if (site.equals("RevealTopDeckCostTiers"))
            return revealTopDeckDescription(effectText, source);
        // Described like the control gates below: the condition is named, the effect it guards
        // described inside it.
        if (site.equals("CastPaymentElementsGate")) {
            Matcher cpg = CAST_PAYMENT_ELEMENTS_GATE.matcher(effectText.trim());
            if (!cpg.matches()) return "CastPaymentElementsGate";
            String baseTxt = cpg.group("base").trim();
            String tailTxt = cpg.group("tail").trim();
            String gate    = "IfCastPaidElements(" + cpg.group("count")
                    + (cpg.group("cmp").equalsIgnoreCase("more") ? "+" : "-") + ": ";
            Matcher inst = CAST_PAYMENT_ELEMENTS_TAIL_INSTEAD.matcher(tailTxt);
            if (inst.matches()) {
                String altTxt = insteadVariant(baseTxt, inst.group("alt").trim(), source);
                if (altTxt != null) altTxt = gateTailText(altTxt, source, 0);
                return gate + describeOrName(altTxt, source) + " | else "
                        + describeOrName(baseTxt, source) + ")";
            }
            // A base that is not an effect on its own is described the way the parser runs it:
            // as one sentence inside the gate. Describing the halves separately here reported two
            // "?"s, because neither "choose 1 Forward" nor a bare "break it" names anything alone.
            if (parse(baseTxt, source, 0) == null)
                return gate + describeOrName(baseTxt + " " + tailTxt, source) + ")";
            // Same normalisation the parser applied, so the report names the clause that ran.
            return describeOrName(baseTxt, source) + " + " + gate
                    + describeOrName(gateTailText(tailTxt, source, 0), source) + ")";
        }
        // The condition named, the effect it guards described inside it.
        if (site.equals("IfSelfPowerAtLeastGate") || site.equals("IfDamageLeadGate")) {
            Matcher lcg = LEADING_CONDITION_GATE.matcher(effectText.trim());
            if (!lcg.matches()) return site;
            DamageInsteadCondition c = parseDamageInsteadCondition(lcg.group("cond").trim());
            String gate = c instanceof DamageInsteadCondition.NamedPowerAtLeast np ? "IfSelfPowerAtLeast(" + np.min()
                    : c instanceof DamageInsteadCondition.DamageLeadAtLeast lead ? "IfDamageLeadAtLeast(" + lead.min()
                    : null;
            if (gate == null) return site;
            return gate + "+: " + describeOrName(lcg.group("effect").trim(), source) + ")";
        }
        // The draw, and what is joined to it described.
        if (site.equals("LeadingDrawAnd")) {
            Matcher lda = LEADING_DRAW_AND.matcher(effectText.trim());
            if (!lda.matches()) return "LeadingDrawAnd";
            return "DrawCards + " + describeOrName(lda.group("rest").trim(), source);
        }
        // The cancel named, and what follows it described.
        if (site.equals("CancelOpponentAbilityChoosingSelf")) {
            Matcher coa = CANCEL_OPPONENT_ABILITY_CHOOSING_SELF.matcher(effectText.trim());
            if (!coa.matches() || coa.group("rest") == null) return "CancelOpponentAbilityChoosingSelf";
            return "CancelOpponentAbilityChoosingSelf + " + describeOrName(coa.group("rest").trim(), source);
        }
        // The condition named, the effect it guards described inside it.
        if (site.equals("ForwardsAttackingThisTurnGate")) {
            Matcher fag = IF_FORWARDS_ATTACKING_THIS_TURN_GATE.matcher(effectText.trim());
            if (!fag.matches()) return "ForwardsAttackingThisTurnGate";
            String cat = fag.group("cat");
            return "IfAttackedThisTurn(" + fag.group("count") + "+" + (cat != null ? " Category " + cat : "")
                    + ": " + describeOrName(fag.group("effect").trim() + ".", source) + ")";
        }
        // The trailing cast-count gate, described the same way as the sibling
        // above — the base named as itself, the condition named around what it guards.
        if (site.equals("CastCountGate")) {
            Matcher ccg = CAST_COUNT_GATE.matcher(effectText.trim());
            if (!ccg.matches()) return "CastCountGate";
            String baseTxt = ccg.group("base").trim();
            String tailTxt = ccg.group("tail").trim();
            String gate    = "IfCastAtLeast(" + ccg.group("count") + ": ";
            Matcher inst = CAST_PAYMENT_ELEMENTS_TAIL_INSTEAD.matcher(tailTxt);
            if (inst.matches()) {
                // Same substitution the parser made, whole-base case included, so the report names
                // the clause that will actually run.
                String altTxt = castCountInsteadVariant(baseTxt, inst.group("alt").trim(), source);
                if (altTxt != null) altTxt = gateTailText(altTxt, source, 0);
                return gate + describeOrName(altTxt, source) + " | else "
                        + describeOrName(baseTxt, source) + ")";
            }
            return describeOrName(baseTxt, source) + " + " + gate
                    + describeOrName(gateTailText(tailTxt, source, 0), source) + ")";
        }
        // The negated sibling of the gate above, described the same way.
        if (site.equals("CastPaymentElementsNotIncludedGate")) {
            Matcher ncpg = CAST_PAYMENT_ELEMENTS_NOT_INCLUDED_GATE.matcher(effectText.trim());
            if (!ncpg.matches()) return "CastPaymentElementsNotIncludedGate";
            return "IfCastNotPaidElements(" + ncpg.group("count") + "+: "
                    + describeOrName(ncpg.group("effect").trim(), source) + ")";
        }
        // Described like the gates above, with the guarded effect inside.
        if (site.equals("CrystalHeldGate")) {
            Matcher cg = CRYSTAL_HELD_GATE.matcher(effectText.trim());
            if (!cg.matches()) return "CrystalHeldGate";
            return (cg.group("negated") != null ? "IfNoCrystal(" : "IfCrystal(")
                    + describeOrName(cg.group("inner").trim(), source) + ")";
        }
        if (site.equals("CastPaymentElementCpGate")) {
            // One entry per gate, split the way the parser splits: 9-123L Chaos (MOBIUS) chains
            // three, and reading only the anchored pattern named the first and hid the rest
            // inside its greedy inner group.
            String gateText = effectText.trim();
            Matcher cpe = CAST_PAYMENT_ELEMENT_CP_GATE_CLAUSE.matcher(gateText);
            List<String> gates = new ArrayList<>();
            String element = null;
            int effectStart = -1;
            while (cpe.find()) {
                if (effectStart >= 0)
                    gates.add("IfCastPaid" + element + "Cp("
                            + describeOrName(gateText.substring(effectStart, cpe.start()).trim(), source) + ")");
                element = cap(cpe.group("element"));
                effectStart = cpe.end();
            }
            if (effectStart < 0) return "CastPaymentElementCpGate";
            gates.add("IfCastPaid" + element + "Cp("
                    + describeOrName(gateText.substring(effectStart).trim(), source) + ")");
            return String.join(" + ", gates);
        }
        // The strict sibling of the gate above — the whole payment had to be that Element, not merely
        // include it — described the same way, with the guarded effect inside.
        if (site.equals("CastPaymentOnlyElementCpGate")) {
            Matcher oe = CAST_PAYMENT_ONLY_ELEMENT_CP_GATE.matcher(effectText.trim());
            if (!oe.matches()) return "CastPaymentOnlyElementCpGate";
            return "IfCastPaidOnly" + cap(oe.group("element")) + "Cp("
                    + describeOrName(oe.group("effect").trim(), source) + ")";
        }
        // The "exactly N Elements" member of the same family.
        if (site.equals("CastPaymentExactElementsGate")) {
            Matcher ee = CAST_PAYMENT_EXACT_ELEMENTS_GATE.matcher(effectText.trim());
            if (!ee.matches()) return "CastPaymentExactElementsGate";
            return "IfCastPaidExactElements(" + ee.group("count") + ": "
                    + describeOrName(ee.group("effect").trim(), source) + ")";
        }
        // The offer and its consequence are one clause, so both are named.
        if (site.equals("OpponentMayDiscardElseEffect")) {
            Matcher od = OPPONENT_MAY_DISCARD_ELSE_EFFECT.matcher(effectText.trim());
            if (!od.matches()) return "OpponentMayDiscardElseEffect";
            return "OpponentMayDiscard(" + od.group("count") + ") | else "
                    + describeOrName(od.group("effect").trim(), source);
        }
        if (site.equals("TrailingDraw")) {
            String tdHead = trailingDrawHead(effectText);
            if (tdHead != null) {
                String headDesc = fullDescription(tdHead, source);
                return (headDesc != null ? headDesc : "?") + " + DrawCards";
            }
        }
        // The payoff is described in brackets, as SelectFollowingActions describes its options: the
        // gate is the ability, but which effect it guards is the thing a reader wants to see.
        if (site.equals("ChooseBzCardsRfgElementGate"))
            return chooseBzCardsRfgElementGateDescription(effectText, source);
        if (site.equals("IndependentSentences") || site.equals("PlaySourceThenWhenItEnters")) {
            String composed = composeOverSentences(effectText, s -> fullDescription(s, source));
            if (composed != null) return composed;
        }
        // Described as the choice it is, not as one of its quoted options.
        if (site.equals("SelectFollowingActions"))
            return selectFollowingActionsDescription(effectText, source);
        if (site.equals("ChooseMaySearchRfgThenElse"))
            return "ChooseCharacter / MaySearchRfgThenElse";
        if (site.equals("RemoveAnyCountersThenChooseSameNumber"))
            return removeAnyCountersDescription(effectText, source);
        if (site.equals("DiscardAnyNumberThenChooseSameNumber"))
            return discardAnyNumberDescription(effectText, source);
        // Described by the gate plus what it unlocks, so the report shows both halves.
        if (site.equals("IfSourceUsedSpecialsThisTurn"))
            return "IfSourceUsedSpecialsThisTurn(" + ifSourceUsedSpecialsInnerDescription(effectText, source) + ")";
        // Described by the gate plus what it unlocks, for the reason the gate above is: the inner
        // effect is an ordinary one this chain can already name, and a bare gate name would hide it.
        Matcher oppDiscM = IF_OPP_DISCARDED_FROM_HAND_THIS_TURN.matcher(effectText.trim());
        if (site.equals("IfOppDiscardedThisTurn") && oppDiscM.matches())
            return "IfOppDiscardedThisTurn(" + fullDescription(oppDiscM.group("effect").trim(), source) + ")";
        // Described the way IfWarpCounters(…) below is: the gate is named and the effect it guards
        // described inside.
        if (site.equals("IfSelfIsStateGate")) {
            Matcher selfState = IF_SELF_IS_STATE_GATE.matcher(effectText.trim());
            if (!selfState.matches()) return "IfSelfIsStateGate";
            String innerTxt  = selfState.group("effect").trim();
            String innerDesc = fullDescription(innerTxt, source);
            if (innerDesc == null) innerDesc = matchedPatternName(innerTxt, source);
            return "IfSelfIs" + cap(selfState.group("state")) + "("
                    + (innerDesc != null ? innerDesc : "?") + ")";
        }
        // Named as the choose followup it is.
        if (site.equals("ChooseGatedBoostInstead"))
            return "ChooseCharacter / PowerBoostControlGatedInstead";
        // Described like IfControl(…) below: the gate is named, the effect it guards described inside it.
        if (site.equals("WarpCounterCountGate")) {
            Matcher wcg = WARP_COUNTER_COUNT_GATE.matcher(effectText.trim());
            if (!wcg.matches()) return "WarpCounterCountGate";
            String innerTxt  = wcg.group("effect").trim();
            String innerDesc = fullDescription(innerTxt, source);
            if (innerDesc == null) innerDesc = matchedPatternName(innerTxt, source);
            return "IfWarpCounters(" + wcg.group("count") + "+ on " + wcg.group("card").trim()
                    + ": " + (innerDesc != null ? innerDesc : "?") + ")";
        }
        // The generic counter gate; the Warp one above owns the counters that do not live in the
        // counter map.
        if (site.equals("CountersOnSelfGate")) {
            Matcher cg = COUNTERS_ON_SELF_GATE.matcher(effectText.trim());
            if (!cg.matches()) return "CountersOnSelfGate";
            return "IfSelfCounters(" + cg.group("count") + "+ " + cg.group("counter").trim() + ": "
                    + describeOrName(cg.group("inner").trim(), source) + ")";
        }
        if (site.equals("CounterPresentOnSelfGate")) {
            Matcher cp = COUNTER_PRESENT_ON_SELF_GATE.matcher(effectText.trim());
            if (!cp.matches()) return "CounterPresentOnSelfGate";
            return "IfSelfCounters(1+ " + cp.group("counter").trim() + ": "
                    + describeOrName(cp.group("inner").trim(), source) + ")";
        }
        // Both halves described: the plain control gate's description would leave the replacement
        // clause out of the golden file entirely.
        if (site.equals("ControlGatedElidedInstead")) {
            Matcher em = CONTROL_GATED_ELIDED_INSTEAD.matcher(effectText.trim());
            if (em.matches()) {
                String noun = em.group("noun").trim();
                return "IfControl(" + em.group("basecount") + "+ " + noun + ": "
                        + describeOrName(em.group("base").trim(), source)
                        + " / " + em.group("upcount") + "+: "
                        + describeOrName(em.group("upgrade").trim(), source) + ")";
            }
        }
        if (site.equals("ControlConditionGate")) {
            Matcher ccg = CONTROL_CONDITION_GATE.matcher(effectText.trim());
            if (!ccg.matches()) return "ControlConditionGate";
            // Through the shared splitter, so the description names the same condition the parser
            // gated on rather than the first comma-delimited slice of it.
            String[] halves  = splitControlGate(effectText);
            String innerTxt  = halves[1];
            String innerDesc = fullDescription(innerTxt, source);
            if (innerDesc == null) innerDesc = matchedPatternName(innerTxt, source);
            // Plain ASCII separator: "?" is this report's marker for an undescribed layer, and a
            // "→" degrades to "?" on a cp1252 console, which would read as exactly that.
            return "IfControl(" + (ccg.group("neg") != null ? "not " : "")
                    + CardData.parseControlCondition(halves[0])
                    + ": " + (innerDesc != null ? innerDesc : "?") + ")";
        }
        // Both branches, the way CastPaymentElementsGate describes an "instead": the replacement
        // under the condition, the base behind "else". Read from the text as given, because the
        // restriction strip takes "If you control …, … instead." for a use condition.
        if (site.equals("ControlGatedInsteadUpgrade")) {
            Matcher cgi = CONTROL_GATED_INSTEAD_UPGRADE.matcher(asGiven.trim());
            if (cgi.matches()) {
                String rest    = cgi.group("rest").trim();
                String altText = cgi.group("alt").trim() + "." + (rest.isEmpty() ? "" : " " + rest);
                return "IfControl(" + CardData.parseControlCondition(cgi.group("cond").trim()) + ": "
                        + describeOrName(altText, source) + " | else "
                        + describeOrName(cgi.group("base").trim(), source) + ")";
            }
        }
        if (site.equals("IfOppControlsNOrMoreCondTypeGate")) {
            Matcher gate = IF_OPP_CONTROLS_N_OR_MORE_COND_TYPE_GATE.matcher(effectText.trim());
            if (gate.matches())
                return "IfOppControlsNOrMoreCondType(" + describeOrName(gate.group("effect").trim(), source) + ")";
        }

        String normalizedEffectText = ELEM_TYPE_OR_ELEM_TYPE.matcher(
                CHOOSE_ELEM_TYPE_ANDOR_ELEM_TYPE.matcher(effectText).replaceAll("$1$2 or $4 $3"))
                .replaceAll("$1 or $3 $2");
        String escapedEffectText = escapePeriodInName(normalizedEffectText, source);
        Matcher oneEachM = CHOOSE_ONE_EACH_PATTERN.matcher(normalizedEffectText);
        if (site.equals("ChooseOneEach") && oneEachM.find()) {
            String followupName = matchedFollowupName(oneEachM.group("followup").trim(), source);
            if (followupName != null) return "ChooseOneEach / " + followupName;
        }
        Matcher threeMixedM = CHOOSE_THREE_MIXED_TYPES_PATTERN.matcher(normalizedEffectText);
        if (site.equals("ChooseThreeMixedTypes") && threeMixedM.find()) {
            String followupName = matchedFollowupName(threeMixedM.group("followup").trim(), source);
            return "ChooseThreeMixedTypes / " + (followupName != null ? followupName : "?");
        }
        Matcher mixedM = CHOOSE_TWO_MIXED_TYPES_PATTERN.matcher(normalizedEffectText);
        if (site.equals("ChooseTwoMixedTypes") && mixedM.find()) {
            String followupName = matchedFollowupName(mixedM.group("followup").trim(), source);
            return "ChooseTwoMixedTypes / " + (followupName != null ? followupName : "?");
        }
        if (site.equals("ChooseUpTo1EachInOwnBzToHand"))
            return "ChooseUpTo1EachInOwnBz / AddToHand";
        if (site.equals("ChooseTwoJointAction")) {
            Matcher jointM = CHOOSE_FORMER_LATTER_PATTERN.matcher(effectText);
            String followupName = jointM.find()
                    ? matchedFollowupName(jointM.group("effects").trim(), source) : null;
            return "ChooseTwoJointAction / " + (followupName != null ? followupName : "?");
        }
        // The amounts go in the description: they are the whole of what this parser decides.
        if (site.equals("ChooseTieredDamage")) {
            Matcher tiered = CHOOSE_TIERED_DAMAGE.matcher(effectText.trim());
            if (!tiered.matches()) return "ChooseTieredDamage";
            Matcher tiers = TIERED_DAMAGE_ONE_OF_THEM.matcher(tiered.group("tiers"));
            StringBuilder amounts = new StringBuilder();
            while (tiers.find())
                amounts.append(amounts.length() == 0 ? "" : "/").append(tiers.group("amount"));
            return "ChooseTieredDamage(" + amounts + ")";
        }
        // Each carries its gated effect's own description rather than stopping at the gate name,
        // so the report still says what the card does when the condition holds; that inner text is
        // the whole payload, and a bare "IfPutFromFieldToBzThisTurn" would hide it.
        if (site.equals("IfSelfDamageAtMost")) {
            Matcher selfM = IF_DAMAGE_AT_MOST_INNER.matcher(effectText.trim());
            if (selfM.find())
                return "IfSelfDamageAtMost / " + descOrUnread(selfM.group("inner"), source);
        }
        if (site.equals("IfDamageAtLeast")) {
            Matcher atLeastM = IF_DAMAGE_AT_LEAST_INNER.matcher(effectText.trim());
            if (atLeastM.matches())
                return "IfDamageAtLeast(" + (atLeastM.group("who").toLowerCase(Locale.ROOT).startsWith("your")
                        ? "opponent " : "") + atLeastM.group("count") + "+) / "
                        + descOrUnread(atLeastM.group("inner"), source);
        }
        if (site.equals("ShuffleDeckThen")) {
            Matcher shuffleM = SHUFFLE_DECK_THEN.matcher(effectText.trim());
            if (shuffleM.matches())
                return "ShuffleDeck + " + descOrUnread(shuffleM.group("rest"), source);
        }
        if (site.equals("DiscardThenIfDiscardedCategory")) {
            Matcher discM = DISCARD_THEN_IF_DISCARDED_CATEGORY.matcher(effectText.trim());
            if (discM.matches())
                return descOrUnread(discM.group("head"), source) + " + IfDiscardedCategory("
                        + discM.group("cat").trim() + ": " + descOrUnread(discM.group("eff"), source) + ")";
        }
        if (site.equals("PlayFromHandThenWhenItEntersIf")) {
            Matcher pw = PLAY_FROM_HAND_THEN_WHEN_IT_ENTERS_IF.matcher(effectText.trim());
            if (pw.matches())
                return descOrUnread(pw.group("play"), source) + " + WhenItEntersIf(" + pw.group("cond").trim()
                        + ": " + descOrUnread(pw.group("inner"), source) + ")";
        }
        if (site.equals("DiscardThenIfDiscardedType")) {
            Matcher discM = DISCARD_THEN_IF_DISCARDED_TYPE.matcher(effectText.trim());
            if (discM.matches()) {
                boolean when = discM.group("when") != null;
                return descOrUnread(discM.group("head"), source) + (when ? " + WhenDiscardedType(" : " + IfDiscardedType(")
                        + (when ? discM.group("type2") : discM.group("type")) + ": "
                        + descOrUnread(discM.group("eff"), source) + ")";
            }
        }
        if (site.equals("DiscardThenIfAnyDiscardedCategory")) {
            Matcher discM = DISCARD_THEN_IF_ANY_DISCARDED_CATEGORY.matcher(effectText.trim());
            if (discM.matches())
                return descOrUnread(discM.group("head"), source) + " + IfAnyDiscardedCategory("
                        + discM.group("cat").trim() + ": " + descOrUnread(discM.group("eff"), source) + ")";
        }
        if (site.equals("IfPutFromFieldToBzThisTurnInstead")) {
            Matcher insteadM = PUT_FROM_FIELD_TO_BZ_THIS_TURN_INSTEAD.matcher(effectText.trim());
            if (insteadM.find())
                return "IfPutFromFieldToBzThisTurn(" + descOrUnread(insteadM.group("base"), source)
                        + " else " + descOrUnread(insteadM.group("alt"), source) + ")";
        }
        if (site.equals("IfPutFromFieldToBzThisTurn")) {
            Matcher gateM = IF_PUT_FROM_FIELD_TO_BZ_THIS_TURN_INNER.matcher(effectText.trim());
            if (gateM.find())
                return "IfPutFromFieldToBzThisTurn / " + descOrUnread(gateM.group("inner"), source);
        }
        if (site.equals("IfPutFromFieldToBzThisTurnMidGate")) {
            Matcher midM = PUT_FROM_FIELD_TO_BZ_THIS_TURN_MIDGATE.matcher(effectText.trim());
            if (midM.find())
                return "IfPutFromFieldToBzThisTurn / "
                        + descOrUnread(midM.group("lead").trim() + " " + midM.group("tail").trim(), source);
        }
        if (site.equals("SelectOwnFwdToBzGainControlSameCost"))
            return "SelectOwnFwdToBz + GainControlOfSameCost";
        if (site.equals("ChooseOppFwdsOrOwnBzFwdsRfg"))
            return "ChooseOppFwdsOrOwnBzFwds / RemoveFromGame";
        // Mirrors tryParseChooseCharacter, which strips this trailing delayed trigger and parses
        // the rest as an ordinary choose-and-act. Without the same strip here the clause fell past
        // the choose block's sentence split and was reported as an unread tail — 15-014H Brynhildr
        // read as "ChooseCharacter / Damage + ?" while its draw had been arming all along.
        Matcher bzEffectM = CHOOSE_THEN_WHEN_PUT_TO_BZ_EFFECT.matcher(effectText.trim());
        if (site.equals("ChooseCharacter") && bzEffectM.matches()) {
            String headDesc    = fullDescription(bzEffectM.group("head").trim(), source);
            String delayedDesc = fullDescription(bzEffectM.group("delayed").trim(), source);
            // The delayed half carries its own description, so the report says what the mark will
            // do rather than only that there is one. Both halves parse or the pair is not claimed,
            // so a null here means the description chain is behind the parse chain, not that the
            // clause was dropped.
            return (headDesc != null ? headDesc : "ChooseCharacter")
                    + " + OnFieldToBz(" + (delayedDesc != null ? delayedDesc : "?") + ")";
        }
        // Named for every printing of the family, as parse() resolves it. The clauses a printing
        // grants itself in quotation marks are not choices it makes: 25-048R The Mandragoras quotes
        // "choose 1 Forward opponent controls. Break it." inside one of its two granted clauses.
        //
        // The rider is named beside it when the promotion's own branch applied one, so a printing
        // whose quoted clause is honoured says so and one whose clause was dropped reads as the
        // bare promotion it resolves to. The two trigger-bearing branches name nothing extra —
        // their rider is the reason they exist and is already covered by the parser name.
        if (site.equals("BecomeForwardUntilEot")) {
            Consumer<GameContext> rider = becomeForwardRiderGrant(effectText, source);
            Matcher becomesM = BECOME_FORWARD_UNTIL_EOT_PATTERN.matcher(effectText);
            String keywords = becomesM.find() ? becomesM.group("traits") : null;
            return "BecomeForwardUntilEot" + (keywords != null ? "(" + keywords + ")" : "")
                    + (rider != null ? " + " + becomeForwardRiderName(effectText, source) : "");
        }
        if (site.equals("ThenBreakSelfAtEndOfTurn")) {
            Matcher eotM = THEN_BREAK_SELF_AT_END_OF_TURN.matcher(effectText.trim());
            if (eotM.matches())
                return descOrUnread(eotM.group("head"), source) + " + BreakSelfAtEndOfTurn";
        }
        Matcher chooseM = CHOOSE_CHARACTER_PATTERN.matcher(escapedEffectText);
        if (site.equals("ChooseCharacter") && chooseM.find()) {
            // Split as the choose chain splits it: "it gains +N power and "<grant>"" is two sentences.
            String followup      = ActionResolverChoose.splitTwoQuotedGrants(ActionResolverChoose.splitPowerAndQuotedGrant(
                    ActionResolverChoose.countLast(restorePeriodInName(chooseM.group("followup").trim(), source))));
            // Mirrors the choose chain's cast-payment gate, which is settled ahead of every
            // followup parser: the condition sits between the choose and its followup, so name
            // the followup with the gate around it rather than as an effect that always happens.
            // Gulool Ja Ja 27-007H's echo, whose amount is not in the text — it is however much
            // the trigger dealt. Named off the whole sentence rather than the followup, because
            // the exclusion is what makes it the echo AutoAbilityTriggers dispatches and
            // DamageResolver resolves: 23-077H Azul and 20-065H Antlion (IV) print the same
            // followup with no exclusion, nothing implements theirs, and they keep their "?".
            if (AutoAbilityTriggers.FA_DAMAGE_ECHO_TO_OTHER_FORWARD.matcher(effectText.trim()).matches())
                return "ChooseCharacter / DamageSameAmount";
            Matcher castPaidM = CAST_PAYMENT_ELEMENT_CP_GATE_CLAUSE.matcher(followup);
            if (source != null && castPaidM.lookingAt()
                    && castPaidM.group("name").trim().equalsIgnoreCase(source.name())) {
                String gatedName = matchedFollowupName(followup.substring(castPaidM.end()).trim(), source);
                return "ChooseCharacter / IfCastPaid" + cap(castPaidM.group("element")) + "Cp("
                        + (gatedName != null ? gatedName : "?") + ")";
            }
            // Mirrors the choose chain, where the strict sibling of the gate above is read
            // immediately after it and for the same reason.
            Matcher onlyPaidM = CAST_PAYMENT_ONLY_ELEMENT_CP_GATE_CLAUSE.matcher(followup);
            if (source != null && onlyPaidM.lookingAt()
                    && onlyPaidM.group("name").trim().equalsIgnoreCase(source.name())) {
                String gatedName = matchedFollowupName(followup.substring(onlyPaidM.end()).trim(), source);
                return "ChooseCharacter / IfCastPaidOnly" + cap(onlyPaidM.group("element")) + "Cp("
                        + (gatedName != null ? gatedName : "?") + ")";
            }
            // Mirrors the choose chain, where the third gate is read immediately after those two.
            Matcher castCountM = CAST_COUNT_GATE_CLAUSE.matcher(followup);
            if (castCountM.lookingAt()) {
                String gatedName = matchedFollowupName(followup.substring(castCountM.end()).trim(), source);
                return "ChooseCharacter / IfCastAtLeast(" + castCountM.group("count") + ": "
                        + (gatedName != null ? gatedName : "?") + ")";
            }
            // Mirrors the choose chain, where this is read off the full followup: the ". " split
            // puts the draw in one half and the reduction in the other, and describing them apart
            // reports a card that draws and a clause pointing at nothing.
            if (FOLLOWUP_DRAW_THEN_POWER_REDUCE_FOR_EACH_HAND.matcher(followup).matches())
                return "ChooseCharacter / DrawThenPowerReduceForEachHand";
            // Check damage-instead on the full followup before the ". " split eats the condition clause.
            // This mirrors what tryParseChooseAndFollowup does.
            Matcher insteadM = FOLLOWUP_DAMAGE_INSTEAD.matcher(followup);
            if (insteadM.find() && parseDamageInsteadCondition(insteadM.group("cond").trim()) != null
                    && damageInsteadSkipNamesSource(insteadM, source))
                return "ChooseCharacter / DamageInstead"
                        + (insteadM.group("skipbefore") != null || insteadM.group("skipafter") != null
                                ? " + SelfSkipNextActivePhase" : "");
            // The divide-damage sibling of the check above, read off the whole followup for the
            // same reason: the ". " split puts the alternate amount in the secondary, which
            // described 17-014R Bahamut's larger divide as an unread tail over a card whose
            // parser had been reading it all along.
            if (isDivideDamageInstead(followup))
                return "ChooseCharacter / DivideDamageInstead";
            // Read off the whole followup, mirroring the Choose chain: the amount is the power of
            // the card the reveal put into hand, so the reveal and the burn are one clause.
            if (FOLLOWUP_REVEAL_ADD_TO_HAND_IF_FORWARD_DAMAGE_ADDED_POWER.matcher(followup).matches())
                return "ChooseCharacter / RevealAddToHandIfForwardDamageAddedPower";
            // Also read off the whole followup, mirroring the Choose chain, and named by which way
            // the shield points: 9-068H Mist Dragon protects what it dulls, 23-024R Shiva disarms
            // what it freezes. Split, the shield sentence lands in the secondary and is reported
            // unread over a card that has both halves wired.
            // Read off the whole followup, mirroring the Choose chain: the second sentence lifts
            // the first's power gate rather than breaking a second time, and the ". " split
            // described 3-102R Odin as "Break + Break" — two unconditional breaks, which is also
            // what it was doing.
            {
                Matcher breakGateM = FOLLOWUP_BREAK_IF_POWER_CONTROL_GATED_INSTEAD.matcher(followup.trim());
                if (breakGateM.matches()) {
                    ControlCondition lift = CardData.parseControlCondition(breakGateM.group("cond").trim());
                    if (lift != null)
                        return "ChooseCharacter / BreakIfPower(" + breakGateM.group("power")
                                + "-) | IfControl(" + lift + ": Break)";
                }
            }
            // Read off the whole followup, mirroring the Choose chain: "it" in the ban names the
            // card the bounce has already put in hand, so the two sentences are one clause.
            // Mirrors the Choose chain: read off the whole followup, ahead of the plain reduce name
            // below, which finds the upgrade's figure and reports the ability as an unconditional
            // reduction of it.
            {
                Matcher reduceBzM = FOLLOWUP_POWER_REDUCE_BZ_COUNT_GATED_INSTEAD.matcher(followup.trim());
                if (reduceBzM.matches()
                        && ActionResolverGate.breakZoneCounterFor(reduceBzM.group("filter").trim()) != null)
                    return "ChooseCharacter / PowerReduceBzCountGatedInstead";
            }
            if (FOLLOWUP_RETURN_TO_HAND_THEN_BAN_COPIES.matcher(followup.trim()).matches())
                return "ChooseCharacter / ReturnToOwnersHandAndBanCopies";
            Matcher rfgBanM = FOLLOWUP_RFG_THEN_BAN_COPIES_WHILE_ON_FIELD.matcher(followup.trim());
            if (rfgBanM.matches() && CardFilters.namesSource(rfgBanM.group("card"), source))
                return "ChooseCharacter / RemoveFromGameAndBanCopiesWhileOnField";
            // Its sibling, read off the whole followup for the same reason: the play's cost is the
            // bounced card's, so the two sentences are one clause.
            if (FOLLOWUP_RETURN_TO_HAND_THEN_PLAY_RELATIVE_COST.matcher(followup.trim()).matches())
                return "ChooseCharacter / ReturnToOwnersHandAndPlayRelativeCost";
            {
                Matcher dullShieldM = FOLLOWUP_DULL_THEN_DAMAGE_SHIELD.matcher(followup.trim());
                if (dullShieldM.matches())
                    return "ChooseCharacter / " + (FOLLOWUP_FREEZE.matcher(dullShieldM.group()).find()
                                    ? "DullAndFreeze" : "Dull")
                            + (dullShieldM.group("incoming") != null
                                    ? "AndShieldAllIncoming" : "AndZeroAllOutgoing");
            }
            // Read off the whole followup, mirroring the Choose chain: split, the ". " puts the
            // offer in one half and the play in the other, and 17-115R Maquis the Phantasm was
            // described as "? + PlayIfCostIsX" — an unread price over a play with no X.
            if (FOLLOWUP_MAY_PAY_X_PLAY_IF_COST_IS_X.matcher(followup.trim()).matches())
                return "ChooseCharacter / MayPayXPlayIfCostIsX";
            if (FOLLOWUP_SELECT_JOB_GRANT.matcher(followup).find())
                return "ChooseCharacter / SelectJobGrant";
            // Both read off the whole followup, mirroring the Choose chain: the ". " split turns
            // 4-090R Biggs' upgrade into a control gate over a targetless "it", and 29-107C Seer
            // (FFTA2)'s doubling clause into an unrecognised tail.
            if (FOLLOWUP_POWER_BOOST_CONTROL_GATED_INSTEAD.matcher(followup).matches())
                return "ChooseCharacter / PowerBoostControlGatedInstead";
            // Behind both of those, mirroring the choose chain, where this general branch is placed
            // after them for the same reason. The ". " split described 23-101C Dancer as
            // "PowerReduce + IfControl(…)" — the base and the sweep reported as a card that does
            // both, which is what it was also doing.
            {
                Matcher sweepInsteadM = FOLLOWUP_CONTROL_GATED_SWEEP_INSTEAD.matcher(followup.trim());
                if (sweepInsteadM.matches()) {
                    ControlCondition scc =
                            CardData.parseControlCondition(sweepInsteadM.group("cond").trim());
                    String baseName = matchedFollowupName(sweepInsteadM.group("base").trim(), source);
                    String altName  = matchedPatternName(sweepInsteadM.group("alt").trim(), source);
                    if (scc != null && baseName != null && altName != null)
                        return "ChooseCharacter / SweepInsteadIfControl(" + scc + ": "
                                + baseName + " -> " + altName + ")";
                }
            }
            if (FOLLOWUP_DAMAGE_SELF_POWER_DOUBLED_IF_SUMMON_DISCARD.matcher(followup).matches())
                return "ChooseCharacter / DamageSelfPowerDoubledIfSummonDiscard";
            if (FOLLOWUP_MAY_DISCARD_TYPE_THEN.matcher(followup.trim()).matches())
                return "ChooseCharacter / MayDiscardTypeThen";
            if (FOLLOWUP_MAY_DISCARD_NAMED_DEAL_DAMAGE.matcher(followup).matches())
                return "ChooseCharacter / MayDiscardNamedDealDamage";
            // Beside it, and read off the whole followup for the same reason: after the ". " split
            // the discard reaches the generic chain alone and the payoff becomes a targetless
            // "deal it", which is how Zack described as "? + Damage" — half the sentence named and
            // the condition in front of it gone.
            if (FOLLOWUP_DISCARD_DEAL_DAMAGE.matcher(followup).matches())
                return "ChooseCharacter / DiscardDealDamage";
            // Read off the whole followup, mirroring the parser: split, its first sentence is
            // described as a plain RemoveFromGame over the chosen Forwards.
            if (FOLLOWUP_MAY_SEARCH_RFG_THEN_ELSE.matcher(followup).matches())
                return "ChooseCharacter / MaySearchRfgThenElse";
            // Naming gap only — the Choose parser has resolved this followup all along (1-129C
            // Gilgamesh breaks or burns correctly), but with no entry here the ". " split below
            // described it as "? + Damage", which reads like a card doing half its text.
            if (FOLLOWUP_RFP_TOP_DECK_IF_FORWARD_BREAK_ELSE_DAMAGE.matcher(followup).find())
                return "ChooseCharacter / RfpTopDeckIfForwardBreakElseDamage";
            if (FOLLOWUP_RFP_TOP_DECK_AND_DAMAGE_PER_CP.matcher(followup).find())
                return "ChooseCharacter / RfpTopDeckDamagePerCp";
            // Mirrors the choose chain: split, 24-074C Odin's removal read as a card name and
            // 27-078R Kylma's as a flat 2.
            {
                Matcher perCostM = FOLLOWUP_THEN_REMOVE_TOP_DECK_PER_CHOSEN_COST.matcher(followup.trim());
                if (perCostM.matches() && parseTargetAction(perCostM.group("primary").trim(), 0) != null) {
                    String primary = matchedFollowupName(perCostM.group("primary").trim(), source);
                    return "ChooseCharacter / " + (primary != null ? primary : "?") + " + RemoveTopOfDeckPerChosenCost";
                }
            }
            // Read off the whole followup beside them, and for the same reason: the ". " split
            // described 28-091R Vorpal Bunny as "? + ?", neither half standing on its own.
            Matcher millNotTypeM = FOLLOWUP_MILL_TOP_DECK_IF_NOT_TYPE_BREAK_CHOSEN.matcher(followup);
            if (millNotTypeM.find())
                return "ChooseCharacter / MillTopDeckIfNot" + cap(millNotTypeM.group("type")) + "Break";
            if (FOLLOWUP_REVEAL_TOP_N_DAMAGE_PER_CP_ADD_ALL_TO_HAND.matcher(followup).find())
                return "ChooseCharacter / RevealTopNDamagePerCpAddAllToHand";
            if (FOLLOWUP_RFP_IF_SAME_TYPE_DRAW.matcher(followup.trim()).matches())
                return "ChooseCharacter / RfpIfSameTypeDraw";
            Matcher rfpDiffElemM = FOLLOWUP_RFP_IF_N_DIFFERENT_ELEMENTS.matcher(followup.trim());
            if (rfpDiffElemM.matches())
                return "ChooseCharacter / RfpIfNDifferentElements(" + rfpDiffElemM.group("min") + "+: "
                        + describeOrName(cap(rfpDiffElemM.group("effect").trim()), source) + ")";
            // Mirrors the choose chain's cost-gated branches: split, 29-037C MAI read as a break and
            // a return, both unconditional.
            if (ActionResolverChoose.costGatedBranches(followup, 0) != null) {
                List<String> parts = new ArrayList<>();
                for (String s : ActionResolverChoose.costGatedSentences(followup)) {
                    Matcher g = CHOSEN_COST_GATED_SENTENCE.matcher(s.trim());
                    g.matches();
                    String name = matchedFollowupName(g.group("action").trim(), source);
                    parts.add("cost " + (g.group("n") == null ? "X"
                            : g.group("n") + (g.group("cmp").equalsIgnoreCase("less") ? "-" : "+"))
                            + ": " + (name != null ? name : "?"));
                }
                return "ChooseCharacter / ByCost(" + String.join(" | ", parts) + ")";
            }
            // Mirrors the choose chain: delayed, where the plain name read as an immediate put.
            if (FOLLOWUP_NEXT_MAIN_PHASE_1_PUT_TO_BZ.matcher(followup.trim()).matches())
                return "ChooseCharacter / AtNextMainPhase1(PutToBreakZone)";
            if (FOLLOWUP_YOUR_NEXT_MAIN_PHASE_1_COND_BREAK.matcher(followup.trim()).matches())
                return "ChooseCharacter / AtYourNextMainPhase1(IfNamedOnYourField: Break)";
            // Mirrors the choose chain's own-card price, read off the whole followup: split, the
            // price described as "?" over a payoff that looked unconditional.
            {
                // Behind the chain's plain may-return branch, which claims 6-119C Chime first.
                Matcher payOwnM = FOLLOWUP_MAY_PAY_OWN_CARD_IF_DO_SO.matcher(followup.trim());
                if (payOwnM.matches() && !FOLLOWUP_MAY_RETURN_OWN_IF_DO_SO.matcher(followup.trim()).matches()
                        && ActionResolverChoose.ownPayFilter(payOwnM.group("what")) != null) {
                    String payoff = payOwnM.group("effect").trim()
                            .replaceAll("(?i)\\bthe\\s+(?:chosen\\s+)?(?:Forward|Character|Backup|Monster)\\b", "it");
                    if (parseFormerLatterGroupAction(payoff) != null) {
                        String payoffName = matchedFollowupName(payoff, source);
                        return "ChooseCharacter / MayPayOwn"
                                + (payOwnM.group("verb").equalsIgnoreCase("return") ? "ReturnToHand" : "PutToBreakZone")
                                + "(" + (payoffName != null ? payoffName : "?") + ")";
                    }
                }
            }
            if (FOLLOWUP_REVEAL_TOP_N_JOB_DEAL_DMG_PLACE_BOTTOM.matcher(followup).find())
                return "ChooseCharacter / RevealTopNJobDealDmgPlaceBottom";
            // Mirrors the choose parser, where this is read off the whole followup beside the
            // branch above: the ". " split described 9-004C Ace as "? + Damage", naming a burn
            // that is owed only when the reveal turns one up.
            if (FOLLOWUP_REVEAL_TOP_N_SHUFFLE_BOTTOM_IF_JOB_DAMAGE.matcher(followup).find())
                return "ChooseCharacter / RevealTopNShuffleBottomIfJobDamage";
            // Read off the whole followup, as parse() does — the ". " split below would otherwise
            // separate the reveal from the cost test that consumes it, describing 7-065H Vanille
            // as "? + Break" and losing the condition on the break.
            if (FOLLOWUP_SELECT_NUMBER_REVEAL_BREAK.matcher(followup).find())
                return "ChooseCharacter / SelectNumberRevealBreak";
            // Also read off the whole followup, mirroring the Choose parser: the ". " split puts
            // 12-021R Necron's "(This effect does not end at the end of the turn.)" in the
            // secondary, which described the card as "ElementBecomes + ?" over a reminder.
            if (FOLLOWUP_ELEMENT_BECOMES.matcher(followup).matches())
                return "ChooseCharacter / ElementBecomes";
            // Same shape, same reason: 17-128L Maria's promotion is one effect written across two
            // sentences, and the split described it as "Activate + ?" over the half that matters.
            if (FOLLOWUP_ACTIVATE_LOSE_ABILITIES_BECOME_FORWARD_PERMANENT.matcher(followup).matches())
                return "ChooseCharacter / ActivateLoseAbilitiesBecomeForwardPermanent";
            {
                Matcher youMayPayM = FOLLOWUP_YOU_MAY_PAY_ELEMENT_IF_DO_SO.matcher(followup);
                if (youMayPayM.matches()) {
                    String innerEff  = youMayPayM.group("effect").trim();
                    String innerDesc = matchedFollowupName(innerEff, source);
                    return "ChooseCharacter / YouMayPayElement[" + (innerDesc != null ? innerDesc : "?") + "]";
                }
                Matcher youMayPayCpM = FOLLOWUP_YOU_MAY_PAY_GENERIC_IF_DO_SO.matcher(followup);
                if (youMayPayCpM.matches()) {
                    String innerEff  = youMayPayCpM.group("effect").trim();
                    String innerDesc = matchedFollowupName(innerEff, source);
                    return "ChooseCharacter / YouMayPayCp[" + (innerDesc != null ? innerDesc : "?") + "]";
                }
            }
            // Its play-from-hand sibling, described the same way and beside it for the same reason:
            // the ". " split named 2-097H Al-Cid "? + Damage", a burn owed only when a Forward was
            // actually played reported as one that always happens.
            {
                Matcher mayPlayM = FOLLOWUP_MAY_PLAY_FROM_HAND_IF_DO_SO.matcher(followup);
                if (mayPlayM.matches()) {
                    String innerEff  = mayPlayM.group("effect").trim();
                    String innerDesc = matchedFollowupName(innerEff, source);
                    return "ChooseCharacter / YouMayPlayFromHand[" + (innerDesc != null ? innerDesc : "?") + "]";
                }
            }
            // And its return-your-own sibling, 6-119C Chime.
            {
                Matcher mayReturnM = FOLLOWUP_MAY_RETURN_OWN_IF_DO_SO.matcher(followup.trim());
                if (mayReturnM.matches()) {
                    String innerEff  = mayReturnM.group("effect").trim()
                            .replaceAll("(?i)\\bthe\\s+chosen\\s+(?:Forward|Character|Backup|Monster)\\b", "it");
                    String innerDesc = matchedFollowupName(innerEff, source);
                    return "ChooseCharacter / YouMayReturnOwn[" + (innerDesc != null ? innerDesc : "?") + "]";
                }
            }
            // Followups that span sentences by design, named off the whole text before the split
            // below can cut them in half. Mirrors the choose chain, where the branches for these
            // two match the unsplit followup for the same reason: each is one effect written as two
            // sentences (Jecht 14-108H's two tiers, Naja Salaheem 14-050R's select-then-double), and
            // either half alone describes something the card does not do.
            {
                Matcher wholeM = FOLLOWUP_TIERED_ATTACKERS_THIS_TURN.matcher(followup.trim());
                if (wholeM.matches()) {
                    String wholeName = matchedFollowupName(followup, source);
                    if (wholeName != null) return "ChooseCharacter / " + wholeName;
                }
            }
            if (FOLLOWUP_SELECT_COUNTER_AND_DOUBLE_SAME_TYPE.matcher(followup.trim()).matches())
                return "ChooseCharacter / DoubleCounterType";
            // 5-142H Rosa: the named upgrade replaces the base reduction ("instead"), so split it
            // read as two shields where the card applies one.
            if (FOLLOWUP_SHIELD_NEXT_DMG_REDUCTION_NAMED_UPGRADE.matcher(followup.trim()).matches())
                return "ChooseCharacter / ShieldNextDmgReductionNamedUpgrade";
            // The Demon 20-007L, for the same reason: the damage sentence is scaled by what the
            // removal sentence took, so split it reads as an unimplemented followup plus a plain
            // damage clause — "? + Damage", which names a fixed hit the card never deals.
            if (FOLLOWUP_RFG_OPP_BZ_DAMAGE_PER_CARD_REMOVED.matcher(followup.trim()).matches())
                return "ChooseCharacter / RfgOppBzDamagePerCardRemoved";
            // 3-138H Ceodore's modal menu, named off the whole followup before the split below can
            // separate the "Select 1 from the following." header from the options it introduces.
            // Mirrors the choose chain, which suppresses that split for the same reason.
            //
            // Claimed only when every option is one parseTargetAction reads, because that is the
            // condition the parser itself applies — a menu with an unreadable entry falls through
            // there, so naming it here would report a modal the card never resolves as.
            {
                Matcher selFromM = FOLLOWUP_SELECT_FROM_FOLLOWING.matcher(followup.trim());
                if (selFromM.matches()) {
                    List<String> optionNames = new ArrayList<>();
                    boolean allRead = true;
                    for (String option : selectFollowingOptions(selFromM.group("actions"))) {
                        if (parseTargetAction(option, 0) == null) allRead = false;
                        String optName = matchedFollowupName(option, source);
                        optionNames.add(optName != null ? optName : "?");
                    }
                    if (allRead && !optionNames.isEmpty())
                        return "ChooseCharacter / SelectFollowingActions("
                                + (selFromM.group("upTo") != null ? "up to " : "")
                                + selFromM.group("select") + " of " + optionNames.size()
                                + ": " + String.join(" | ", optionNames) + ")";
                }
            }
            // Same quote-aware split parse() uses, so the two cannot disagree about where the
            // primary followup ends when a granted ability is quoted across two sentences.
            int    dotIdx        = sentenceBreakOutsideQuotes(followup);
            // And the same exception the choose chain makes to it: Ace 16-002H's reveal and the
            // damage it multiplies are one effect over two sentences, so splitting them describes
            // a reveal that does nothing followed by a flat damage that counts nothing.
            if (FOLLOWUP_REVEAL_HAND_DAMAGE_PER_ELEMENT.matcher(followup).find()) dotIdx = -1;
            // And Cactuar 12-042C's three-sentence twin, for the same reason.
            if (FOLLOWUP_OPP_REVEAL_TOP_COST_BRANCH_DAMAGE.matcher(followup).find()) dotIdx = -1;
            String primaryPart   = dotIdx >= 0 ? followup.substring(0, dotIdx).trim() : followup;
            String secondaryRaw  = dotIdx >= 0 ? followup.substring(dotIdx + 2).trim() : null;
            String secondaryTxt  = secondaryRaw != null ? stripRestrictionSentences(secondaryRaw) : null;
            if (secondaryTxt != null && secondaryTxt.isEmpty()) secondaryTxt = null;
            // Mirrors the choose chain's general upgrade, which reads every "If <cond>, <alt>
            // instead." secondary the dedicated readers above have not, and which runs one half or
            // the other: described as the split, it read "PowerBoost + PowerBoost", a card that
            // does both.
            if (secondaryTxt != null && SECONDARY_STATE_GATED_INSTEAD.matcher(secondaryTxt.trim()).matches()) {
                String header = escapedEffectText.substring(0, chooseM.start("followup"));
                if (ActionResolverChoose.stateGatedInsteadUpgrade(header, primaryPart, secondaryTxt, source, 0,
                        ctx -> { }) != null) {
                    Matcher upM = SECONDARY_STATE_GATED_INSTEAD.matcher(secondaryTxt.trim());
                    upM.matches();
                    String altTxt   = upM.group("alt").trim();
                    String baseName = chosenFollowupName(primaryPart, source);
                    // An alt that never mentions the chosen card is run on its own, so named so.
                    boolean onChosen = REFERS_TO_CHOSEN.matcher(altTxt).find()
                            || CHOSEN_AS_SUBJECT.matcher(altTxt).find();
                    String altName  = onChosen ? chosenFollowupName(altTxt, source) : describeOrName(altTxt, source);
                    return "ChooseCharacter / IfInstead(" + upM.group("cond").trim() + ": "
                            + (baseName != null ? baseName : "?") + " -> "
                            + (altName != null ? altName : "?") + ")";
                }
            }
            String followupName  = chosenFollowupName(primaryPart, source);
            String secondaryDesc = null;
            // For AddToHand primaries, prefer the conditional-on-added-card form
            // ("If (it|the added card) (is|has) X, Y") over the generic flat description,
            // because the inner effect would otherwise be reported as if it ran unconditionally.
            if ("AddToHand".equals(followupName) && secondaryTxt != null && !secondaryTxt.isEmpty()) {
                Matcher condM = FOLLOWUP_ADD_TO_HAND_CONDITIONAL_SECONDARY.matcher(secondaryTxt);
                if (condM.matches()
                        && parseRevealCondition(condM.group("cond").trim()) != null) {
                    String innerTxt  = condM.group("inner").trim();
                    // Read the way the choose chain runs it: "<action> instead" is a target action
                    // on the added card, and only anything else goes through parse() standalone.
                    Matcher addedInsteadM = FOLLOWUP_ADD_TO_HAND_INNER_INSTEAD.matcher(innerTxt);
                    boolean onTarget = addedInsteadM.matches()
                            && parseTargetAction(addedInsteadM.group("action").trim(), 0) != null;
                    String innerDesc = onTarget
                            ? matchedFollowupName(innerTxt, source) : fullDescription(innerTxt, source);
                    secondaryDesc = "IfAddedCard(" + (innerDesc != null ? innerDesc : "?") + ")";
                }
            }
            // Mirrors the choose chain: "Its auto-ability will not trigger." is part of how the
            // play resolves rather than an effect after it, so it is folded into the followup's
            // name instead of being described as a second clause.
            if ("PlayOntoField".equals(followupName) && secondaryTxt != null
                    && ITS_AUTO_ABILITY_WILL_NOT_TRIGGER.matcher(secondaryTxt).matches()) {
                followupName = "PlayOntoFieldNoAutoAbility";
                secondaryTxt = null;
            }
            // Reeve 16-104R. Also read by the play branch rather than run after it, but unlike the
            // auto-ability qualifier it is a lasting effect of its own, so it is named as the second
            // clause it is instead of being folded into the play's name. Guarded on the same primary
            // the choose chain guards on: behind anything else the sentence goes unread there, and
            // must report unread here.
            if ("PlayOntoField".equals(followupName) && secondaryDesc == null
                    && ActionResolverChoose.selfNotActivateWhilePlayedStandsNamesSource(secondaryTxt, source))
                secondaryDesc = "SelfDoesNotActivateWhilePlayedOnField";
            if ("PlayOntoField".equals(followupName) && secondaryTxt != null && !secondaryTxt.isEmpty()) {
                Matcher etfM = FOLLOWUP_PLAY_ONTO_FIELD_WHEN_ENTERS_CONDITIONAL.matcher(secondaryTxt);
                if (etfM.matches() && parseRevealCondition(etfM.group("cond").trim()) != null) {
                    String innerTxt  = etfM.group("inner").trim();
                    String innerDesc = fullDescription(innerTxt, source);
                    if (innerDesc == null) innerDesc = matchedPatternName(innerTxt, source);
                    if (innerDesc == null) innerDesc = matchedFollowupName(innerTxt, source);
                    secondaryDesc = "IfETF(" + (innerDesc != null ? innerDesc : "?") + ")";
                }
            }
            // Mirrors the choose chain, which reads a "You may pay … use this ability again"
            // replay offer ahead of every other secondary; split into sentences it read "? + ?"
            // (14-064R, 18-033R, 9-087H), though the offer runs.
            if (secondaryDesc == null && secondaryTxt != null
                    && MAY_COST_REPLAY_ABILITY.matcher(secondaryTxt).find())
                secondaryDesc = "MayReplayAbility";
            // Mirrors the choose chain's two delayed secondaries, read there ahead of the break arm:
            // described by the fallbacks below, 1-104H's delayed break read as a plain "Break".
            if (secondaryDesc == null && secondaryTxt != null) {
                Matcher eotM = SECONDARY_AT_END_OF_TURN_ACTION.matcher(secondaryTxt.trim());
                if (eotM.matches()) {
                    String act = eotM.group("action").toLowerCase(Locale.ROOT);
                    secondaryDesc = "AtEndOfTurn(" + (act.startsWith("return") ? "ReturnToOwnersHand"
                            : act.startsWith("remove") ? "RemoveFromGame" : "Break") + ")";
                } else if (SECONDARY_PLAY_REMOVED_AT_END_OF_TURN.matcher(secondaryTxt.trim()).matches()
                        && FOLLOWUP_REMOVE_FROM_GAME.matcher(primaryPart).find()) {
                    secondaryDesc = "AtEndOfTurn(PlayRemovedOntoField)";
                }
            }
            // Mirrors the choose chain's "If <cond>, also <action>." reader, which runs the payoff
            // only when the condition holds.
            if (secondaryDesc == null && secondaryTxt != null
                    && ActionResolverChoose.secondaryConditionGatedAlsoAction(secondaryTxt, source, 0) != null) {
                Matcher alsoM = SECONDARY_IF_ALSO_ACTION.matcher(secondaryTxt.trim());
                alsoM.matches();
                String act = alsoM.group("action").trim();
                boolean onChosen = REFERS_TO_CHOSEN.matcher(act).find() || CHOSEN_AS_SUBJECT.matcher(act).find();
                String actName = onChosen ? matchedFollowupName(act, source) : describeOrName(act, source);
                secondaryDesc = "IfAlso(" + alsoM.group("cond").trim() + ": " + (actName != null ? actName : "?") + ")";
            }
            // Mirrors the choose chain, where this is read first among the secondaries: the
            // sentence adds an action to the cards the primary chose, and the generic fallback
            // below described 1-059R Laguna's as unread and 1-043H Snow's as an unconditional
            // Freeze over a card that only freezes while it controls Shiva's caster.
            if (secondaryDesc == null && secondaryTxt != null && !secondaryTxt.isEmpty())
                secondaryDesc = secondaryConditionGatedActionAlsoName(secondaryTxt, source);
            // Mirrors the choose chain, where this is tried immediately after its board-state
            // sibling above and for the same reason: the find() fallbacks below would take the
            // grant out of this sentence and report it as unconditional.
            if (secondaryDesc == null && secondaryTxt != null && !secondaryTxt.isEmpty())
                secondaryDesc = secondaryChosenCardGatedGrantAlsoName(secondaryTxt, source);
            // Mirrors the choose chain, where this follows the branch above for the same reason:
            // the two share a gate, and this pattern matches the "it also gains" texts too.
            if (secondaryDesc == null && secondaryTxt != null && !secondaryTxt.isEmpty())
                secondaryDesc = secondaryChosenCardGatedSourceGrantName(secondaryTxt, source);
            // Mirrors the choose chain, where this is read with the two above and for the same
            // reason: left to the fallbacks below, Irvine 21-081L's payoff was described as an
            // unconditional power boost, which is exactly how it was running.
            if (secondaryDesc == null && secondaryTxt != null && !secondaryTxt.isEmpty())
                secondaryDesc = secondaryIfNRemovedFromGameName(secondaryTxt, source);
            // Mirrors the choose chain's reader for 12-093C Scholar's count of the Forwards it dulled.
            if (secondaryDesc == null && secondaryTxt != null && "Dull".equals(followupName)
                    && SECONDARY_DRAW_PER_CHOSEN_DULLED.matcher(secondaryTxt.trim()).matches())
                secondaryDesc = "DrawPerChosenDulled";
            // Mirrors the choose chain, where both power-boost orders read this gate off the
            // Forwards they chose. Described standalone, 5-077H Carbuncle's return would name no
            // condition at all.
            if (secondaryDesc == null && secondaryTxt != null
                    && ("PowerBoost".equals(followupName) || "PowerBoostUntil".equals(followupName))
                    && ActionResolverChoose.conditionalPowerReturn(secondaryTxt) != null) {
                Matcher crM = CONDITIONAL_POWER_RETURN.matcher(secondaryTxt.trim());
                if (crM.matches())
                    secondaryDesc = "IfPowerBecame(" + crM.group("threshold") + " or " + crM.group("cmp").toLowerCase()
                            + ": ReturnNamedToHand)";
            }
            // Mirrors the choose chain, where this is tried ahead of the general parse: the
            // sentence reads as a bare conditional on its own and no chain entry claims it.
            if (secondaryDesc == null && secondaryTxt != null && !secondaryTxt.isEmpty()
                    && secondaryCounterGatedPowerBecomes(secondaryTxt, source) != null)
                secondaryDesc = "IfSourceCounters(PowerBecomes)";
            // Mirrors the choose chain, which sends a sentence about the chosen card back through
            // itself on that card, ahead of the standalone parse: described standalone, 17-065H
            // Arciela's "It gains +4000 power" named the boost to Arciela it used to run.
            if (secondaryDesc == null && secondaryTxt != null && !secondaryTxt.isEmpty()) {
                String header = escapedEffectText.substring(0, chooseM.start("followup"));
                if (ActionResolverChoose.secondaryOnChosen(header, secondaryTxt, source, 0) != null) {
                    String s = secondaryTxt.trim();
                    String onChosen = fullDescription(header + Character.toUpperCase(s.charAt(0)) + s.substring(1)
                            + (s.matches("(?s).*[.!\"]") ? "" : "."), source);
                    secondaryDesc = onChosen != null && onChosen.startsWith("ChooseCharacter / ")
                            ? onChosen.substring("ChooseCharacter / ".length()) : "?";
                }
            }
            if (secondaryDesc == null && secondaryTxt != null && !secondaryTxt.isEmpty())
                secondaryDesc = fullDescription(secondaryTxt, source);
            if (secondaryDesc == null && secondaryTxt != null && !secondaryTxt.isEmpty())
                secondaryDesc = matchedFollowupName(secondaryTxt, source);
            // Compound-sentence fallback: split secondary on ". " and describe each sentence.
            if (secondaryDesc == null && secondaryTxt != null && !secondaryTxt.isEmpty()) {
                String[] secSentences = secondaryTxt.split("(?<=\\.)\\s+(?=[A-Z])");
                if (secSentences.length > 1) {
                    List<String> parts = new ArrayList<>();
                    for (String s : secSentences) {
                        String d = fullDescription(s.trim(), source);
                        if (d == null) d = matchedPatternName(s.trim(), source);
                        if (d == null) d = matchedFollowupName(s.trim(), source);
                        parts.add(d != null ? d : "?");
                    }
                    // " + ", as every other composite in this chain joins: the line below uses it
                    // for the primary, and composeOverSentences for an independently-composed
                    // ability. A bare "+" here read as a different kind of composition when it was
                    // only a different route to the same one.
                    secondaryDesc = String.join(" + ", parts);
                }
            }
            StringBuilder sb = new StringBuilder("ChooseCharacter / ")
                    .append(followupName != null ? followupName : "?");
            if (secondaryDesc != null) sb.append(" + ").append(secondaryDesc);
            else if (secondaryTxt != null && !secondaryTxt.isEmpty()) sb.append(" + ?");
            return sb.toString();
        }

        if (site.equals("EndOfOppTurnDelayedEffect")) {
            Matcher delayed = AT_END_OF_OPP_TURN_DELAY_PREFIX.matcher(effectText.trim());
            String inner = delayed.matches() ? delayed.group("inner").trim() : effectText;
            return "At the end of your opponent's turn: " + fullDescription(inner, source);
        }
        if (site.equals("AllFieldActivateThenDraw"))           return "AllFieldEffect + DrawCards";
        // The condition is named as well as the two halves, because 17-048C Thief and 17-111C
        // Chemist replace an effect with the same-named one at a different size — "OpponentMill
        // else OpponentMill" alone would not move if a threshold changed.
        if (site.equals("EffectThenConditionalInstead")) {
            Matcher im = EFFECT_THEN_CONDITIONAL_INSTEAD.matcher(effectText.trim());
            if (im.matches()) {
                String baseDesc = fullDescription(im.group("base").trim(), source);
                String upDesc   = fullDescription(im.group("upgrade").trim(), source);
                DamageInsteadCondition c = parseDamageInsteadCondition(im.group("cond").trim());
                return "ConditionalInstead(" + (baseDesc != null ? baseDesc : "?")
                        + " / if " + c.getClass().getSimpleName() + ": "
                        + (upDesc != null ? upDesc : "?") + ")";
            }
        }
        if (site.equals("RevealTopDeck"))
            return revealTopDeckDescription(effectText, source) + restrictionDesc(effectText);
        if (site.equals("RevealCostParityEffects")) {
            Matcher pm = REVEAL_COST_PARITY_EFFECTS.matcher(effectText.trim());
            if (!pm.matches()) return "RevealCostParityEffects";
            String firstDesc  = fullDescription(pm.group("firsteffect").trim(),  source);
            String secondDesc = fullDescription(pm.group("secondeffect").trim(), source);
            return "RevealCostParityEffects / " + pm.group("first").toLowerCase() + ": "
                    + (firstDesc != null ? firstDesc : "?") + ", "
                    + pm.group("second").toLowerCase() + ": "
                    + (secondDesc != null ? secondDesc : "?");
        }
        if (site.equals("FieldPowerGrantPassive")) {
            String trimmed = effectText.trim();
            return FIELD_OPPONENT_DEBUFF_PASSIVE.matcher(trimmed).matches()
                    ? "FieldOpponentPowerDebuff" : "FieldPowerGrant";
        }
        // Named for the gate and what it guards, so the description says the condition is there — a
        // bare payoff name reads exactly as it did while the condition was being dropped.
        if (site.equals("BreakZoneCountGate")) {
            Matcher bzGateM = BREAK_ZONE_COUNT_GATE.matcher(effectText.trim());
            String inner = bzGateM.matches() ? fullDescription(bzGateM.group("effect").trim(), source) : null;
            return "IfBreakZoneCount(" + (inner != null ? inner : "?") + ")";
        }
        if (site.equals("AllFieldPowerBoost")) {
            Matcher bm = ALL_FIELD_POWER_BOOST_PATTERN.matcher(effectText);
            if (bm.find()) {
                String trailing = effectText.substring(bm.end()).trim().replaceAll("^[.!,]+\\s*", "").trim();
                if (!trailing.isEmpty()) {
                    String secDesc = fullDescription(trailing, source);
                    return "AllFieldPowerBoost + " + (secDesc != null ? secDesc : "?");
                }
                return "AllFieldPowerBoost";
            }
        }
        if (site.equals("RevealAddThen")) {
            Matcher thenM = REVEAL_ADD_THEN.matcher(effectText.trim());
            thenM.matches();
            return "RevealAddThen(" + describeOrName(thenM.group("reveal").trim(), source) + " + "
                    + describeOrName(thenM.group("then").trim(), source) + ")";
        }
        if (site.equals("EffectOrPutSelfToBreakZone")) {
            Matcher upkeepM = EFFECT_OR_PUT_SELF_TO_BZ.matcher(effectText.trim());
            if (upkeepM.find())
                return "EffectOrPutSelfToBreakZone(" + descOrUnread(upkeepM.group("alt"), source)
                        + " else PutSourceIntoBreakZone)";
        }
        if (site.equals("RemoveFromBreakZoneFromGame"))
            return removeFromBreakZoneDescription(effectText, source);
        if (site.equals("DamageBlockingForwardPerCounterThenClear"))
                                                                            return "DamageBlockingForwardPerCounterThenClear";
        if (site.equals("DamageZoneSwap")) {
            Matcher m = DAMAGE_ZONE_SWAP_PATTERN.matcher(effectText.trim());
            return m.matches() && m.group("draw") != null ? "DamageZoneSwap + DrawCards" : "DamageZoneSwap";
        }
        if (site.equals("EachPlayerRandomDiscardThenCategoryDraw")) {
            Matcher m = EACH_PLAYER_RANDOM_DISCARD_THEN_CATEGORY_DRAW.matcher(effectText.trim());
            m.matches();
            return "Each player randomly discards " + m.group("count") + "; a Category "
                    + m.group("category") + " discard draws that player " + m.group("draw");
        }
        // The cost is a payment, not an effect, so what is worth reporting is what it buys —
        // Shantotto 22-118H's five Earth buy a board sweep, and this line is what says so.
        if (site.equals("PayCpWhenDoSo") || site.equals("PayMixedElementsWhenDoSo")) {
            Matcher pc = PAY_CP_WHEN_DO_SO.matcher(effectText);
            if (!pc.find()) return site;
            String followup = pc.group("followup").trim();
            // The one followup the general chain deliberately cannot name — see
            // PAY_GATED_ENTERING_CARD_GRANT — so describeOrName would report it as "?".
            if (tryParsePayGatedEnteringCardGrant(followup) != null)
                return "PayCp(EnteringCardBoost)";
            return "PayCp(" + describeOrName(followup, source) + ")";
        }
        // Described like the control gates: the condition is named, the effect it guards inside it.
        if (site.equals("IfAllHaveElement")) {
            Matcher ahe = IF_ALL_HAVE_ELEMENT_GATE.matcher(effectText.trim());
            if (!ahe.matches()) return "IfAllHaveElement";
            return "IfAllHaveElement(" + ahe.group("type").trim() + "=" + ahe.group("element").trim()
                    + ": " + describeOrName(ahe.group("effect").trim(), source) + ")";
        }
        // Described like the control gates above: the condition is named, the effect it guards
        // described inside it.
        if (site.equals("IfNDiffElements")) {
            Matcher nde = IF_N_DIFF_ELEMENTS_AMONG.matcher(effectText.trim());
            if (!nde.matches()) return "IfNDiffElements";
            boolean exact = nde.group("exactly") != null;
            return "IfNDiffElements(" + (exact ? "=" : "") + (exact ? nde.group("mine") : nde.group("minm"))
                    + (exact ? "" : "+") + " among " + nde.group("type").trim()
                    + ": " + describeOrName(nde.group("effect").trim(), source) + ")";
        }
        if (site.equals("IfAbilityPaidWithNElements")) {
            Matcher pe = IF_ABILITY_PAID_WITH_N_ELEMENTS.matcher(effectText.trim());
            if (!pe.matches()) return "IfAbilityPaidWithNElements";
            return "IfAbilityPaidWithNElements(" + pe.group("min") + "+: "
                    + describeOrName(pe.group("effect").trim(), source) + ")";
        }

        if (site.equals("OppSelectsMayBreakElseSelfCannotBlock"))
            return "Your opponent may put 1 Character they control into the Break Zone; if they do, "
                    + source.name() + " cannot block this turn";

        Matcher bzSelM = OPPONENT_SELECTS_FROM_OWN_BZ_TO_HAND.matcher(effectText.trim());
        if (site.equals("OpponentSelectsFromOwnBzToHand") && bzSelM.matches())
            return "Your opponent selects " + bzSelM.group("count") + " " + bzSelM.group("targets")
                    + " in their Break Zone and adds "
                    + ("1".equals(bzSelM.group("count")) ? "it" : "them") + " to their hand";

        Matcher opSelM = OPPONENT_SELECTS_PATTERN.matcher(effectText);
        if (site.equals("OpponentSelects") && opSelM.find()) {
            String followup     = opSelM.group("followup").trim();
            String followupName = matchedFollowupName(followup, source);
            return "OpponentSelects / " + (followupName != null ? followupName : "?");
        }

        if (site.equals("NameElementOppRandomRevealDiscard"))
            return "Name 1 Element; opponent randomly reveals cards and discards a named one";
        if (site.equals("OpponentRevealNSelectOneDiscard"))
            return "Opponent reveals cards from their hand; you select 1 for them to discard";
        if (site.equals("TrailingGainCrystal")) {
            String gcHead = trailingGainCrystalHead(effectText);
            if (gcHead != null) {
                String headDesc = fullDescription(gcHead, source);
                return (headDesc != null ? headDesc : "?") + " + GainCrystal";
            }
        }
        // Both branches are described, and the "instead" branch clause by clause — describing that
        // run as one would reproduce, in the report, the same partial reading the parser refuses to make.
        if (site.equals("CounterAbsentElsePresentGate")) {
            Matcher cg = COUNTER_ABSENT_ELSE_PRESENT_GATE.matcher(effectText.trim());
            if (!cg.matches()) return "CounterAbsentElsePresentGate";
            StringBuilder present = new StringBuilder();
            for (String clause : cg.group("present").trim().split("(?i)\\s+and\\s+")) {
                if (present.length() > 0) present.append(" + ");
                present.append(describeOrName(clause.trim() + ".", source));
            }
            return "IfNoCounter(" + cg.group("counter").trim() + ": "
                    + describeOrName(cg.group("absent").trim() + ".", source)
                    + " | " + cg.group("count") + "+: " + present + ")";
        }
        // Named with its gated second sentence when it has one — 22-022R Quistis's conditional
        // Freeze. A bare name here would read exactly as it did while that sentence was being
        // dropped, which is the state this description exists to make visible.
        if (site.equals("ChooseAsManyAsFieldCount"))
            return "ChooseAsManyAsFieldCount"
                    + ActionResolverChoose.asManyAsFieldCountGateSuffix(effectText);
        if (site.equals("LookTopDeckAddToHandRestBottom")) return lookAddToHandRestBottomPatternName(effectText);
        if (site.equals("LookTopDeckTopOrBottom")) {
            String then = trailingThenText(effectText, LOOK_TOP_DECK_TOP_OR_BOTTOM);
            return then == null ? "LookTopDeckTopOrBottom"
                    : "LookTopDeckTopOrBottom + " + fullDescription(then, source);
        }
        if (site.equals("SkipOpponentPhasesNextTurn")) {
            String tail = skipOpponentPhasesTail(effectText, source);
            return tail == null ? "SkipOpponentPhasesNextTurn"
                                : "SkipOpponentPhasesNextTurn + " + tail;
        }
        // Described like the other cast-payment gates, with the guarded effect named inside it —
        // and from the same text the parser resolves, duration prefix reattached.
        if (site.equals("CastCpProducedByBackupsGate")) {
            Matcher bg = CAST_CP_PRODUCED_BY_BACKUPS_GATE.matcher(effectText.trim());
            if (!bg.matches()) return "CastCpProducedByBackupsGate";
            String inner = (bg.group("until") != null ? bg.group("until") : "") + bg.group("effect").trim();
            return "IfCastCpFrom" + (bg.group("category") != null ? bg.group("category") : "")
                    + "Backups(" + describeOrName(inner, source) + ")";
        }
        if (site.equals("NamedJobReference"))
            return "NamedJob(" + describeOrName(namedJobText(effectText, PLACEHOLDER_JOB), source) + ")";
        return siteName(claimed, asGiven, source);
    }

    /**
     * The quoted options of a "select N of the M following actions" ability, each carrying any
     * permanence reminder printed after its closing quote.
     *
     * <p>Shared by all three readers of that construct — this class's description, the choose
     * chain's parse and {@code AutoAbilityTriggers}'s executor — because they must agree on what an
     * option <em>is</em>. They had three copies of the same two-line loop, and the reminder the
     * set-12 Monster cycle prints outside its first quotation had to reach all three or the option
     * would be described one way and resolved another.
     */
    static List<String> selectFollowingOptions(String actionsRaw) {
        List<String> out = new ArrayList<>();
        Matcher q = SELECT_FOLLOWING_QUOTED_ACTION.matcher(actionsRaw);
        while (q.find()) {
            String option = q.group(1).trim();
            // Appended inside the option rather than noted beside it, so every reader goes on
            // handling an option as one string and the ordinary chain sees the whole sentence.
            if (q.group(2) != null) option = option + " " + q.group(2).trim();
            out.add(option);
        }
        return out;
    }

    /**
     * Describes a modal "select N of the M following actions" ability by enumerating its options,
     * e.g. {@code SelectFollowingActions(1 of 3: ChooseCharacter / Dull | DrawCards | ?)}.
     *
     * <p>A bare "SelectFollowingActions" would say less than the pre-existing behaviour did: before
     * this pattern was reported at all, the chain fell through to whichever option matched first and
     * at least named that one. Recursing into each quoted option keeps that detail while making the
     * modal structure explicit. An option the resolver cannot describe shows as {@code ?}, the same
     * placeholder the compound descriptions use.
     */
    private static String selectFollowingActionsDescription(String text, CardData source) {
        Matcher m = SELECT_FOLLOWING_ACTIONS.matcher(text);
        if (!m.find()) return "SelectFollowingActions";

        List<String> options = new ArrayList<>();
        for (String option : selectFollowingOptions(m.group("actions"))) {
            String desc = fullDescription(option, source);
            options.add(desc != null && !desc.isBlank() ? desc : "?");
        }
        if (options.isEmpty()) return "SelectFollowingActions";

        String upTo = m.group("upTo") != null ? "up to " : "";
        // No printed number when the count is read at resolution — named for which count it is,
        // rather than left blank, so the shapes read differently in the golden file.
        String howMany = m.group("select") != null ? m.group("select")
                : m.group("selectFrom") != null ? m.group("selectFrom")
                : SELECT_ACTIONS_COUNT_SOURCE_COUNTERS.matcher(m.group("countSrc").trim()).matches()
                        ? "CounterCount" : "FieldCount";
        // "Select 1 from the following" prints no option count either, so the menu supplies it —
        // the same substitution tryParseSelectFollowingActions makes.
        String total = m.group("total") != null ? m.group("total") : String.valueOf(options.size());
        return "SelectFollowingActions(" + upTo + howMany + " of " + total
                + ": " + String.join(" | ", options) + ")";
    }

    /**
     * "ChooseBzCardsRfgElementGate(all one Element: &lt;payoff&gt;)" — the gate named alongside the
     * effect it guards, the way {@link #selectFollowingActionsDescription} names its options.
     *
     * <p>The payoff always has a description here: the parser refuses the ability outright when the
     * payoff does not parse, so this is only ever reached with one that does.
     */
    private static String chooseBzCardsRfgElementGateDescription(String text, CardData source) {
        Matcher m = CHOOSE_BZ_CARDS_RFG_ELEMENT_GATE.matcher(text.trim());
        if (!m.matches()) return "ChooseBzCardsRfgElementGate";
        String cond = m.group("same") != null
                ? "all one Element"
                : m.group("distinct") + "+ Elements";
        String payoff = fullDescription(m.group("payoff"), source);
        return "ChooseBzCardsRfgElementGate(" + m.group("count") + ", " + cond + ": "
                + (payoff != null && !payoff.isBlank() ? payoff : "?") + ")";
    }

    private static String revealTopDeckDescription(String text, CardData source) {
        Matcher m = REVEAL_CLAUSE_PATTERN.matcher(text);
        List<String> clauseDescs = new ArrayList<>();
        while (m.find()) {
            String action = m.group("action").trim();
            String op = normalizeRevealOp(action);
            if (op != null) {
                clauseDescs.add(op);
            } else {
                String effName = matchedPatternName(action, source);
                clauseDescs.add(effName != null ? effName : "?");
            }
        }
        return clauseDescs.isEmpty() ? "RevealTopDeck"
                : "RevealTopDeck / " + String.join(", ", clauseDescs);
    }

    private static String restrictionDesc(String effectText) {
        List<String> parts = new ArrayList<>();
        if (CardData.YOUR_TURN_ONLY_PATTERN.matcher(effectText).find())        parts.add("yourTurnOnly");
        if (CardData.ONCE_PER_TURN_PATTERN.matcher(effectText).find())         parts.add("oncePerTurn");
        if (CardData.MAIN_PHASE_ONLY_PATTERN.matcher(effectText).find())       parts.add("mainPhaseOnly");
        if (CardData.WHILE_PARTY_ATTACKING_PATTERN.matcher(effectText).find()) {
            parts.add("whilePartyAttacking");
        } else {
            Matcher wAtkM = CardData.WHILE_CARD_ATTACKING_PATTERN.matcher(effectText);
            if (wAtkM.find()) parts.add("whileCardAttacking:" + wAtkM.group("card"));
        }
        Matcher wBlkM = CardData.WHILE_CARD_BLOCKING_PATTERN.matcher(effectText);
        if (wBlkM.find()) parts.add("whileCardBlocking:" + wBlkM.group("card"));
        if (CardData.WHILE_CARD_IN_HAND_PATTERN.matcher(effectText).find()) parts.add("whileCardInHand");
        Matcher elemFwdM = CardData.ELEMENT_FORWARD_ENTERED_THIS_TURN_PATTERN.matcher(effectText);
        if (elemFwdM.find()) parts.add("elemFwdEntered:" + elemFwdM.group("element"));
        return parts.isEmpty() ? "" : " [" + String.join(", ", parts) + "]";
    }

    /**
     * Resolves an activated Action Ability:
     * <ol>
     *   <li>Logs the ability being pushed to the stack.</li>
     *   <li>AI (P2) automatically passes priority (no response implemented yet).</li>
     *   <li>Pops and executes the effect; logs an info message if unparsed.</li>
     * </ol>
     *
     * @param ability   the ability being activated
     * @param source    the card that used the ability
     * @param gameState current game state
     * @param ctx       live context for applying effects to the field
     */
    public static void resolve(ActionAbility ability, CardData source,
            GameState gameState, GameContext ctx) {
        resolve(ability, source, gameState, ctx, 0);
    }

    public static void resolve(ActionAbility ability, CardData source,
            GameState gameState, GameContext ctx, int xValue) {
        ctx.logEntry("[Stack] \"" + source.name() + "\" → " + ability.effectText());
        ctx.logEntry("[Stack] P2 passes — resolving");

        Consumer<GameContext> effect = parse(ability.effectText(), source, xValue);
        if (effect != null) {
            boolean exclude = costPutsSourceIntoBreakZone(ability, source);
            if (exclude) ctx.excludeFromBreakZoneChoices(source);
            try {
                effect.accept(ctx);
            } finally {
                if (exclude) ctx.excludeFromBreakZoneChoices(null);
            }
        } else {
            ctx.logEntry("[ActionResolver] Effect not yet implemented: " + ability.effectText());
        }
    }

    /**
     * Whether {@code ability}'s cost puts {@code source} itself into the Break Zone ("《Dull》, put
     * Edea into the Break Zone: …"). Such a card cannot be chosen from the Break Zone by that same
     * ability — 6-087R Edea's FAQ: an action ability chooses as it is used, before its cost is paid,
     * so the card the cost moves is not there yet to be chosen. The engine chooses after paying,
     * so the source is left out of the Break Zone choices instead.
     */
    static boolean costPutsSourceIntoBreakZone(ActionAbility ability, CardData source) {
        if (ability == null || source == null) return false;
        for (BreakZoneCost c : ability.breakZoneCosts())
            if (c.name() != null && c.name().trim().equalsIgnoreCase(source.name())) return true;
        return false;
    }

    // -------------------------------------------------------------------------
    // Effect parsers
    // -------------------------------------------------------------------------

    /**
     * Parses "Deal X damage to all [condition] Forwards [your opponent controls]".
     *
     * <ul>
     *   <li>No condition — all Forwards (P1 and P2, or opponent only if stated)</li>
     *   <li>condition=dull — only Dulled Forwards</li>
     *   <li>condition=damaged — only Forwards that have already taken damage</li>
     * </ul>
     *
     * Targets are collected before damage is applied.  Forwards are damaged in
     * reverse-index order so that breaks (which shift the list) do not corrupt
     * subsequent indices.
     */

    private static Consumer<GameContext> tryParseDealNForEachJobOrNameToOppForwards(String text) {
        Matcher m = DEAL_N_FOR_EACH_JOB_OR_NAME_TO_OPP_FORWARDS.matcher(text.trim());
        if (!m.matches()) return null;
        String job      = m.group("job").trim();
        String cardName = m.group("cardname").trim();
        int    baseDmg  = Integer.parseInt(m.group("amount"));
        return atOnce(ctx -> {
            int count = ctx.countSelfFieldCards(true, true, true, job, null)
                      + ctx.countSelfFieldCards(true, true, true, null, cardName);
            int damage = baseDmg * count;
            ctx.logEntry("Effect: Deal " + baseDmg + " × " + count
                    + " (Job " + job + "/Name " + cardName + ") = " + damage + " to all opponent Forwards");
            if (damage <= 0) return;
            if (ctx.isP1()) {
                for (int i = ctx.p2ForwardCount() - 1; i >= 0; i--)
                    if (i < ctx.p2ForwardCount()) ctx.damageP2Forward(i, damage);
            } else {
                for (int i = ctx.p1ForwardCount() - 1; i >= 0; i--)
                    if (i < ctx.p1ForwardCount()) ctx.damageP1Forward(i, damage);
            }
            damageActingForwards(ctx, !ctx.isP1(), damage, false, ANY_ACTING_FORWARD);
        });
    }

    /**
     * Parses "Until the end of the turn, [Self] gains [keywords and] "When [Self] attacks,
     * [effect]"." — Heretical Knight Garland 9-061R for the bare form, Lightning 1-141L's Army of
     * One for the one that hands over Haste and First Strike in the same breath.
     *
     * <p>The quoted clause is granted whole for the turn, so it fires as the card's own auto ability
     * and goes on the Stack, choosing as it goes there (see {@link #grantableSelfTrigger}).
     */
    private static Consumer<GameContext> tryParseSelfGainsWhenAttacksEOT(String text, CardData source) {
        if (source == null) return null;
        Matcher m = SELF_GAINS_WHEN_ATTACKS_EOT.matcher(text);
        if (!m.matches()) return null;
        if (!m.group("subject").trim().equalsIgnoreCase(source.name())) return null;
        String clause = grantableSelfTrigger(m.group("clause").trim(), source, ATTACK_GRANT_TRIGGERS);
        if (clause == null) return null;
        EnumSet<CardData.Trait> traits = parseTraits(m.group("traits"));
        return ctx -> {
            if (!traits.isEmpty()) {
                ctx.logEntry(source.name() + " gains " + traitNamesOnly(traits) + " until end of turn");
                ctx.boostSourceForward(source, 0, traits);
            }
            ctx.grantSelfAutoAbilityUntilEndOfTurn(source, clause);
        };
    }

    /** The triggers a granted "When [Self] attacks, …" clause may parse to. */
    static final Set<String> ATTACK_GRANT_TRIGGERS = Set.of("attacks");
    /** The triggers a granted "When [Self] blocks [or is blocked], …" clause may parse to. */
    static final Set<String> BLOCK_GRANT_TRIGGERS = Set.of("blocks", "blocks or is blocked");

    /**
     * {@code clause} when it can be granted to {@code source} for the turn and fire as its own auto
     * ability — one ability, on one of {@code triggers}, naming {@code source}, whose effect the
     * trigger layer reads — or {@code null}, in which case the text granting it declines whole.
     *
     * <p>The card's own trigger loops fire it, so it goes on the Stack like any auto ability and
     * chooses as it goes there: Lightning 1-141L's Army of One, Black Mage 21-005C, Heretical Knight
     * Garland 9-061R, 4-142R Malboro. The name has to be the card's because those loops match the
     * trigger's subject against the card's name.
     */
    static String grantableSelfTrigger(String clause, CardData source, Set<String> triggers) {
        return selfTrigger(clause, source, triggers) != null ? clause : null;
    }

    /**
     * {@code clause} read as one auto ability of {@code source}'s, on one of {@code triggers},
     * naming {@code source}, whose effect the trigger layer reads; {@code null} otherwise.
     */
    static AutoAbility selfTrigger(String clause, CardData source, Set<String> triggers) {
        List<AutoAbility> parsed = CardData.parseAutoAbilities(clause);
        if (parsed.size() != 1) return null;
        AutoAbility ability = parsed.get(0);
        if (!triggers.contains(ability.trigger())) return null;
        if (!ability.triggerCard().trim().equalsIgnoreCase(source.name())) return null;
        return parse(ability.effectText(), source) != null ? ability : null;
    }

    static int halfPowerDamage(int power) {
        return (int)(Math.ceil(power / 2.0 / 1000) * 1000);
    }

    /**
     * Half of {@code power}, rounded <em>down</em> to the nearest 1000 — the other way the corpus
     * halves, spelled out by 5-133H Bismarck's "(round down to the nearest 1000)" and by the
     * damage printings that say the same.
     */
    static int halfPowerRoundedDown(int power) {
        return power / 2 / 1000 * 1000;
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /** Returns {@code true} if {@code cardCost} satisfies the cost constraint, or if {@code costVal < 0} (no filter). */
    static boolean meetsCostFilter(int cardCost, int costVal, String costCmp) {
        if (costVal < 0) return true;
        if (costCmp == null) return cardCost == costVal;
        return costCmp.equalsIgnoreCase("less") ? cardCost <= costVal : cardCost >= costVal;
    }

    /**
     * Returns {@code true} if a forward satisfies {@code condition}.
     *
     * @param condition {@code "active"}, {@code "dull"}, {@code "damaged"},
     *                  {@code "attacking"}, {@code "blocking"}, or {@code null} (any)
     */
    static boolean meetsCondition(CardState state, int currentDamage,
            boolean isAttacking, boolean isBlocking, String condition) {
        if (condition == null) return true;
        return switch (condition.toLowerCase()) {
            case "active"         -> state == CardState.ACTIVE;
            case "dull"           -> state == CardState.DULL;
            case "damaged"        -> currentDamage > 0;
            case "attacking"      -> isAttacking;
            case "blocking"       -> isBlocking;
            case "attacking or blocking" -> isAttacking || isBlocking;
            default               -> true;
        };
    }

    /**
     * The power named by a {@link ActionResolverPatterns#FOLLOWUP_POWER_BECOMES} match, whichever
     * of its two word orders matched.
     */
    static int powerBecomesAmount(Matcher m) {
        String trailing = m.group("power");
        return Integer.parseInt(trailing != null ? trailing : m.group("powerFront"));
    }

    // -------------------------------------------------------------------------
    // Damage-instead condition helpers
    // -------------------------------------------------------------------------

    /**
     * True when {@code followup} is the "Divide N damage among them … . If &lt;cond&gt;, divide M
     * damage among those instead." pair that the Choose parser's divide block reads as one unit
     * (17-014R Bahamut). Mirrors that block exactly — the same ". " split, the same requirement
     * that the condition itself be understood — so the description cannot disagree with the effect
     * about whether the alternate amount was read.
     */
    static boolean isDivideDamageInstead(String followup) {
        if (!DIVIDE_DAMAGE_PATTERN.matcher(followup).find()) return false;
        int dotSpaceIdx = followup.indexOf(". ");
        if (dotSpaceIdx < 0) return false;
        Matcher condM = DIVIDE_DAMAGE_INSTEAD_COND.matcher(followup.substring(dotSpaceIdx + 2));
        return condM.find() && parseDamageInsteadCondition(condM.group("cond").trim()) != null;
    }

    /**
     * Whether the optional "[Self] will not activate during your next Active Phase" clauses a
     * {@link ActionResolverPatterns#FOLLOWUP_DAMAGE_INSTEAD} match absorbed name {@code source}.
     *
     * <p>Vacuously true when the match carried neither clause, which is every printing but Sazh
     * 1-013H — the check costs those nothing and the branch reads as it did.
     *
     * <p>Every clause present has to name the card, and a null {@code source} fails: the skip is
     * only ever charged to the printing that prints it, so with nothing to check the name against
     * there is no card to charge. Both the effect and the description ask this, so a text the
     * effect declines cannot be reported as one it read.
     */
    static boolean damageInsteadSkipNamesSource(Matcher m, CardData source) {
        String before = m.group("skipbefore");
        String after  = m.group("skipafter");
        if (before == null && after == null) return true;
        if (source == null || source.name() == null) return false;
        if (before != null && !before.trim().equalsIgnoreCase(source.name())) return false;
        return after == null || after.trim().equalsIgnoreCase(source.name());
    }

    /**
     * Ties a condition that names the card asking to {@code source}: returns it bound (the
     * identity-carrying variants get {@code source}), or {@code null} when the name is not the
     * source's — "If Sazh entered the field due to …" reads only for Sazh. Conditions that name
     * no card pass through unchanged, and so does a power condition, which is read by name.
     */
    static DamageInsteadCondition bindConditionToSource(DamageInsteadCondition c, CardData source) {
        if (c == null) return null;
        String own = source != null ? source.name() : null;
        return switch (c) {
            case DamageInsteadCondition.NamedEnteredViaWarp w ->
                own != null && w.name().equalsIgnoreCase(own) ? c : null;
            case DamageInsteadCondition.NamedWasCast w ->
                own != null && w.name().equalsIgnoreCase(own) ? c : null;
            case DamageInsteadCondition.NamedEnteredByAbilityOfCategory e ->
                own != null && e.name().equalsIgnoreCase(own)
                        ? new DamageInsteadCondition.NamedEnteredByAbilityOfCategory(e.name(), e.category(), source) : null;
            case DamageInsteadCondition.NamedEnteredByAbilityOfCardName e ->
                own != null && e.name().equalsIgnoreCase(own)
                        ? new DamageInsteadCondition.NamedEnteredByAbilityOfCardName(e.name(), e.cardName(), source) : null;
            case DamageInsteadCondition.BreakZoneNamesBeforePayingAtLeast b ->
                own != null && b.payerName().equalsIgnoreCase(own)
                        ? new DamageInsteadCondition.BreakZoneNamesBeforePayingAtLeast(b.min(), b.names(), b.payerName(), source) : null;
            case DamageInsteadCondition.SourceCountersAtLeast s ->
                own != null && s.name().equalsIgnoreCase(own)
                        ? new DamageInsteadCondition.SourceCountersAtLeast(s.min(), s.counter(), s.name(), source) : null;
            case DamageInsteadCondition.DiscardedNamedToCast d ->
                own != null && d.payerName().equalsIgnoreCase(own)
                        ? new DamageInsteadCondition.DiscardedNamedToCast(d.name(), d.payerName(), source) : null;
            // Another name is left unbound for the readers to refuse, as they always have.
            case DamageInsteadCondition.NamedPowerAtLeast p ->
                own != null && p.name().equalsIgnoreCase(own)
                        ? new DamageInsteadCondition.NamedPowerAtLeast(p.name(), p.min(), source) : c;
            default -> c;
        };
    }

    static DamageInsteadCondition parseDamageInsteadCondition(String cond) {
        String s = cond.trim();

        // Target-state conditions
        if (s.equalsIgnoreCase("it is active"))
            return new DamageInsteadCondition.TargetIsActive();
        if (s.matches("(?i)it is a Multi-Element (?:Forward|Monster|Character|Backup)?\\s*"))
            return new DamageInsteadCondition.TargetIsMultiElement();

        // Self-state conditions
        if (s.equalsIgnoreCase("you have received a point of damage this turn"))
            return new DamageInsteadCondition.YouReceivedDamageThisTurn();
        if (s.equalsIgnoreCase("you have a Summon in your Break Zone"))
            return new DamageInsteadCondition.YouHaveSummonInBreakZone();

        Matcher milledM = MILLED_ALL_OF_ELEMENT_CONDITION.matcher(s);
        if (milledM.matches())
            return new DamageInsteadCondition.MilledAllOfElement(milledM.group("element"));

        // Self damage count: "you have received N points of damage[ or more]". The tail is optional
        // because 16-140S Sin prints the bare form, and it means the same thing: damage is never
        // removed, and a seventh point ends the game, so "6 points" and "6 or more" name one state.
        // Nothing below this line reads the bare wording, so admitting it only turns a declined
        // condition into a read one. Anchored at both ends because of that optional tail: "N
        // points of damage or less" is the opposite condition, and an unanchored match read it as
        // this one. That ceiling is IfSelfDamageAtMost's (16-020L Luso, 18-078R Cindy).
        Matcher selfDmgM = Pattern
                .compile("(?i)^you have received (\\d+) points? of damage(?: or more)?$").matcher(s);
        if (selfDmgM.matches())
            return new DamageInsteadCondition.YouReceivedDamageAtLeast(Integer.parseInt(selfDmgM.group(1)));

        // Opponent damage count: "your opponent has received N points of damage or more"
        Matcher oppDmgM = Pattern
                .compile("(?i)your opponent has received (\\d+) points? of damage or more").matcher(s);
        if (oppDmgM.find())
            return new DamageInsteadCondition.OpponentDamageAtLeast(Integer.parseInt(oppDmgM.group(1)));

        // Opponent hand size: "your opponent has N cards or less in their hand", the "N or less
        // cards" order 29-022R Cray Claw prints, and the older "his/her hand".
        Matcher oppHandM = Pattern
                .compile("(?i)your opponent has (\\d+) (?:cards? or (?:less|fewer)|or (?:less|fewer) cards?) "
                        + "in (?:their|his/her) hand")
                .matcher(s);
        if (s.matches("(?i)your\\s+opponent\\s+has\\s+no\\s+cards\\s+in\\s+(?:their|his/her)\\s+hand"))
            return new DamageInsteadCondition.OpponentHandAtMost(0);
        if (oppHandM.find())
            return new DamageInsteadCondition.OpponentHandAtMost(Integer.parseInt(oppHandM.group(1)));

        // Cards cast this turn: "you have cast N or more cards this turn"
        Matcher castM = Pattern
                .compile("(?i)you have cast (\\d+) or more cards this turn").matcher(s);
        if (castM.find())
            return new DamageInsteadCondition.YouCastAtLeast(Integer.parseInt(castM.group(1)));
        Matcher castExclM = Pattern
                .compile("(?i)^you have cast (\\d+) or more cards other than (.+?) this turn$").matcher(s);
        if (castExclM.find())
            return new DamageInsteadCondition.YouCastAtLeastOtherThan(
                    Integer.parseInt(castExclM.group(1)), castExclM.group(2).trim());

        // Select-actions upgrades (8-060L, 20-027C, 15-128L). Anchored: each is the whole condition.
        if (s.matches("(?i)you paid the extra cost"))
            return new DamageInsteadCondition.PaidExtraCost();
        Matcher warpM = Pattern.compile("(?i)^(.+?) enters the field due to Warp$").matcher(s);
        if (warpM.find())
            return new DamageInsteadCondition.NamedEnteredViaWarp(warpM.group(1).trim());
        Matcher wasCastM = Pattern.compile("(?i)^(.+?) was cast$").matcher(s);
        if (wasCastM.find())
            return new DamageInsteadCondition.NamedWasCast(wasCastM.group(1).trim());
        Matcher partyM = Pattern.compile("(?i)^(\\d+) or more Forwards form the party$").matcher(s);
        if (partyM.find())
            return new DamageInsteadCondition.PartyAtLeast(Integer.parseInt(partyM.group(1)));
        Matcher enteredNamedM = Pattern.compile("(?i)^the Forward is Card Name (.+)$").matcher(s);
        if (enteredNamedM.find())
            return new DamageInsteadCondition.EnteredCardNamed(enteredNamedM.group(1).trim());
        Matcher byAbilityM = Pattern.compile(
                "(?i)^(.+?) entered the field due to an ability of a Category (\\S+) Character$").matcher(s);
        if (byAbilityM.find())
            return new DamageInsteadCondition.NamedEnteredByAbilityOfCategory(
                    byAbilityM.group(1).trim(), byAbilityM.group(2).trim(), null);
        Matcher byNamedAbilityM = Pattern.compile(
                "(?i)^(.+?) entered the field due to the ability of Card Name (.+)$").matcher(s);
        if (byNamedAbilityM.find())
            return new DamageInsteadCondition.NamedEnteredByAbilityOfCardName(
                    byNamedAbilityM.group(1).trim(), byNamedAbilityM.group(2).trim(), null);
        Matcher bzBeforePayM = Pattern.compile("(?i)^you have a total of (\\d+) or more Card Name (.+?) and/or "
                + "Card Name (.+?) in your Break Zone \\(before paying the cost for (.+?)\\)$").matcher(s);
        if (bzBeforePayM.find())
            return new DamageInsteadCondition.BreakZoneNamesBeforePayingAtLeast(
                    Integer.parseInt(bzBeforePayM.group(1)),
                    List.of(bzBeforePayM.group(2).trim(), bzBeforePayM.group(3).trim()),
                    bzBeforePayM.group(4).trim(), null);

        // A named card cast this turn: "you have cast Card Name X this turn" — Sazh 1-013H. Read
        // through the gate pattern 1-043H Snow's "Freeze it also" already uses, so the two spellings
        // of one question stay one reading, and anchored end to end by it: "cast Card Name X" is a
        // prefix of the counting wording above and of "other than X this turn", and a find() here
        // would take either for this.
        Matcher castNamedM = ALSO_GATE_CAST_NAMED_THIS_TURN.matcher(s);
        if (castNamedM.matches())
            return new DamageInsteadCondition.YouCastCardNamed(castNamedM.group("name").trim());

        if (s.matches("(?i)you\\s+have\\s+a\\s+《C》"))
            return new DamageInsteadCondition.YouHaveCrystal();
        Matcher drewM = Pattern.compile("(?i)^you\\s+have\\s+drawn\\s+(\\d+)\\s+or\\s+more\\s+cards(?:\\s+this\\s+turn)?$")
                .matcher(s);
        if (drewM.matches()) return new DamageInsteadCondition.YouDrewAtLeast(Integer.parseInt(drewM.group(1)));
        Matcher paidCrystalsM = Pattern.compile("(?i)^you\\s+have\\s+paid\\s+(\\d+)\\s+or\\s+more\\s+《C》\\s+this\\s+turn$")
                .matcher(s);
        if (paidCrystalsM.matches())
            return new DamageInsteadCondition.YouPaidCrystalsAtLeast(Integer.parseInt(paidCrystalsM.group(1)));
        Matcher discToCastM = Pattern.compile(
                "(?i)^you\\s+discarded\\s+a\\s+Card\\s+Name\\s+(.+?)\\s+to\\s+cast\\s+(.+)$").matcher(s);
        if (discToCastM.matches())
            return new DamageInsteadCondition.DiscardedNamedToCast(discToCastM.group(1).trim(),
                    discToCastM.group(2).trim(), null);
        Matcher costRfgM = Pattern.compile(
                "(?i)^an?\\s+(.+?)\\s+(?:card\\s+)?is\\s+removed\\s+by\\s+this\\s+ability's\\s+cost$").matcher(s);
        if (costRfgM.matches() && parseRevealCondition(costRfgM.group(1).trim()) != null)
            return new DamageInsteadCondition.CostRemovedCardMatches(costRfgM.group(1).trim());
        Matcher bzNamedM = Pattern.compile("(?i)^you\\s+have\\s+a\\s+Card\\s+Name\\s+(.+?)\\s+in\\s+your\\s+Break\\s+Zone$")
                .matcher(s);
        if (bzNamedM.matches())
            return new DamageInsteadCondition.BreakZoneHasCardNamed(bzNamedM.group(1).trim());
        Matcher discElemM = Pattern.compile("(?i)^the\\s+discarded\\s+card\\s+is\\s+of\\s+(\\w+)\\s+Element$").matcher(s);
        if (discElemM.matches())
            return new DamageInsteadCondition.DiscardedCostCardOfElement(discElemM.group(1));
        Matcher srcCtrM = Pattern.compile("(?i)^there\\s+are\\s+(\\d+)\\s+or\\s+more\\s+(.+?)\\s+Counters\\s+"
                + "placed\\s+on\\s+(.+)$").matcher(s);
        if (srcCtrM.matches())
            return new DamageInsteadCondition.SourceCountersAtLeast(Integer.parseInt(srcCtrM.group(1)),
                    srcCtrM.group(2).trim(), srcCtrM.group(3).trim(), null);

        // Forward count comparison
        if (s.equalsIgnoreCase("the number of Forwards your opponent controls is greater than the number of Forwards you control"))
            return new DamageInsteadCondition.OpponentHasMoreForwards();

        // EX Burst: "<name> results from an EX Burst"
        if (s.matches("(?i).+ results from an EX Burst"))
            return new DamageInsteadCondition.IsExBurst();

        // "If you control … [other than <name>]" — delegate to ControlCondition parser
        if (s.toLowerCase().startsWith("you control ")) {
            String rest = s.substring("you control ".length()).trim();
            String excludeName = null;
            Matcher otherThanM = Pattern
                    .compile("(?i)^(?<cond>.+?)\\s+other\\s+than\\s+(?<name>.+)$").matcher(rest);
            // "a Forward of an Element other than Earth" (16-084R) excludes an Element, which
            // parseControlCondition reads itself; split here it read as a card named "Earth".
            boolean elementExclusion = rest.matches("(?i).*\\bElement\\s+other\\s+than\\s+\\S+$");
            if (!elementExclusion && otherThanM.matches()) {
                excludeName = otherThanM.group("name").trim();
                rest = otherThanM.group("cond").trim();
            }
            ControlCondition cc = CardData.parseControlCondition(rest);
            if (cc != null) return new DamageInsteadCondition.YouControl(cc, excludeName);
        }

        // "you have [a total of] N or more Job X and/or Card Name Y in your Break Zone"
        Matcher bzJobNameM = Pattern.compile("(?i)^you\\s+have\\s+(?:a\\s+total\\s+of\\s+)?(\\d+)\\s+or\\s+more\\s+"
                + "Job\\s+(.+?)\\s+and/or\\s+Card\\s+Name\\s+(.+?)\\s+in\\s+your\\s+Break\\s+Zone$").matcher(s);
        if (bzJobNameM.matches())
            return new DamageInsteadCondition.BreakZoneJobOrNameAtLeast(Integer.parseInt(bzJobNameM.group(1)),
                    bzJobNameM.group(2).trim(), bzJobNameM.group(3).trim());

        // Break Zone size: "there are N or more cards in your Break Zone", "you have N or more
        // Summons in your Break Zone". A name or Job in the phrase is left unread (declined).
        Matcher bzM = Pattern.compile("(?i)^(?:there\\s+are|you\\s+have)\\s+(\\d+)\\s+or\\s+more\\s+"
                + "(cards|Forwards|Backups|Monsters|Summons|Characters)\\s+in\\s+your\\s+Break\\s+Zone$").matcher(s);
        if (bzM.matches()) {
            int n = Integer.parseInt(bzM.group(1));
            String t = bzM.group(2).toLowerCase(Locale.ROOT);
            boolean any = t.equals("cards"), chars = t.equals("characters");
            return new DamageInsteadCondition.BreakZoneAtLeast(n, any || chars || t.equals("forwards"),
                    any || chars || t.equals("backups"), any || chars || t.equals("monsters"),
                    any || t.equals("summons"));
        }

        // Opponent's field: "your opponent controls N or more [dull|active] Forwards"
        Matcher oppM = Pattern.compile("(?i)^your\\s+opponent\\s+controls\\s+(\\d+)\\s+or\\s+more\\s+"
                + "(?:(dull|active)\\s+)?(Forwards|Backups|Monsters|Characters)$").matcher(s);
        if (oppM.matches()) {
            String t = oppM.group(3).toLowerCase(Locale.ROOT);
            boolean chars = t.equals("characters");
            return new DamageInsteadCondition.OpponentControlsAtLeast(Integer.parseInt(oppM.group(1)),
                    chars || t.equals("forwards"), chars || t.equals("backups"), chars || t.equals("monsters"),
                    oppM.group(2) != null ? oppM.group(2).toLowerCase(Locale.ROOT) : null);
        }

        // Own hand size: "you have N or more cards in your hand"
        Matcher handM = Pattern.compile("(?i)^you\\s+have\\s+(\\d+)\\s+or\\s+more\\s+cards\\s+in\\s+your\\s+hand$")
                .matcher(s);
        if (handM.matches()) return new DamageInsteadCondition.YouHandAtLeast(Integer.parseInt(handM.group(1)));

        // "[Name] has N power or more" — the source's own power on every printing.
        Matcher powM = Pattern.compile("(?i)^(.+?)\\s+has\\s+(\\d+)\\s+power\\s+or\\s+more$").matcher(s);
        if (powM.matches())
            return new DamageInsteadCondition.NamedPowerAtLeast(powM.group(1).trim(), Integer.parseInt(powM.group(2)));

        if (s.matches("(?i)you\\s+have\\s+received\\s+more\\s+points\\s+of\\s+damage\\s+than\\s+your\\s+opponent"))
            return new DamageInsteadCondition.YouHaveMoreDamageThanOpponent();

        Matcher leadM = Pattern.compile("(?i)^you\\s+have\\s+at\\s+least\\s+(\\d+)\\s+points?\\s+of\\s+damage\\s+"
                + "more\\s+than\\s+your\\s+opponent$").matcher(s);
        if (leadM.matches()) return new DamageInsteadCondition.DamageLeadAtLeast(Integer.parseInt(leadM.group(1)));

        // Own field, a ceiling: "you control N or less Backups"
        Matcher atMostM = Pattern.compile("(?i)^you\\s+control\\s+(\\d+)\\s+or\\s+(?:less|fewer)\\s+"
                + "(Forwards|Backups|Monsters|Characters)$").matcher(s);
        if (atMostM.matches()) {
            String t = atMostM.group(2).toLowerCase(Locale.ROOT);
            boolean chars = t.equals("characters");
            return new DamageInsteadCondition.YouControlAtMost(Integer.parseInt(atMostM.group(1)),
                    chars || t.equals("forwards"), chars || t.equals("backups"), chars || t.equals("monsters"));
        }

        Matcher ownRfgM = SELF_RFG_CONDITION_WHOLE.matcher(s);
        if (ownRfgM.matches())
            return new DamageInsteadCondition.OwnRemovedFromGameAtLeast(
                    ownRfgM.group("count") != null ? Integer.parseInt(ownRfgM.group("count")) : 1,
                    selfRfgJobFilter(ownRfgM.group("job")));
        return null;
    }

    /**
     * The Job of a {@code SELF_RFG_CONDITION} match as a {@link CardFilters#meetsJobFilter} filter,
     * or {@code null} for any card. "Job Eikon or Job Dominant" (24-006C Clive) is a disjunction,
     * which that filter reads bar-separated.
     */
    static String selfRfgJobFilter(String rawJob) {
        return rawJob != null ? rawJob.trim().replaceAll("(?i)\\s+or\\s+(?:Job\\s+)?", "|") : null;
    }

    /**
     * Parses one branch of a "If you do so, X. If not, Y." pair whose clauses refer back to the
     * cards already chosen ("break the chosen Forwards", "remove the chosen Forward from the
     * game", "deal 8000 damage to the chosen Forwards") into an action over those targets.
     *
     * <p>Separate from {@link #parseTargetAction} because the vocabulary is different — these
     * clauses name their subject rather than saying "it"/"them" — and deliberately narrow:
     * anything but the three printed verbs returns {@code null}, which fails the enclosing match
     * and lets the text fall through rather than resolving as half the card.
     */
    /**
     * "Deal it damage equal to the power of the Forward removed by the extra cost." — 18-136S
     * Titan, whose whole effect is the payoff for an optional extra cost.
     *
     * <p>Deals nothing when the extra cost was not paid. The power reads back as 0 there, and
     * dealing 0 damage is not the same as dealing none: it would still count as having dealt
     * damage for everything watching for that.
     */
    static BiConsumer<GameContext, List<ForwardTarget>> extraCostPowerDamage() {
        return (ctx, ts) -> {
            int power = ctx.extraCostRemovedCardPower();
            if (power <= 0) {
                ctx.logEntry("Effect: no Forward removed by the extra cost — no damage dealt");
                return;
            }
            ctx.logEntry("Effect: Deal it " + power + " damage (Extra Cost removed Forward power)");
            eachAtOnce(ctx, ts, ft -> ctx.damageTarget(ft, power));
        };
    }

    /**
     * Damage equal to the power of the Forward revealed to pay the ability's cost — Rinoa 18-097R.
     *
     * <p>A revealed Forward of 0 power is a real card, unlike the extra-cost case above where 0
     * means "nothing was removed": the reveal cost must have been paid for the ability to have been
     * activated at all. It is still a no-op, so it is reported as one rather than dealing 0.
     */
    static BiConsumer<GameContext, List<ForwardTarget>> revealedForwardPowerDamage() {
        return (ctx, ts) -> {
            int power = ctx.revealedForwardPower();
            if (power <= 0) {
                ctx.logEntry("Effect: the revealed Forward has no power — no damage dealt");
                return;
            }
            ctx.logEntry("Effect: Deal it " + power + " damage (revealed Forward's power)");
            eachAtOnce(ctx, ts, ft -> ctx.damageTarget(ft, power));
        };
    }

    /**
     * "If its cost is equal to the cost of the card discarded by the extra cost, break it and draw
     * N card(s)." — 24-065H Fenrir. Nothing happens on an unpaid extra cost: the discarded cost
     * reads back as 0, and a Forward of cost 0 is not a card that exists.
     */
    static BiConsumer<GameContext, List<ForwardTarget>> extraCostCostMatchBreakDraw(int draw) {
        return (ctx, ts) -> {
            int discardCost = ctx.extraCostDiscardedCardCost();
            if (discardCost <= 0) {
                ctx.logEntry("Effect: no card discarded for the extra cost — nothing to match");
                return;
            }
            for (ForwardTarget ft : new ArrayList<>(ts)) {
                CardData fwd = fieldCardAt(ctx, ft);
                if (fwd == null) continue;
                if (fwd.cost() != discardCost) {
                    ctx.logEntry("Effect: " + fwd.name() + " costs " + fwd.cost()
                            + ", discarded card cost " + discardCost + " — no match");
                    continue;
                }
                ctx.breakTarget(ft);
                ctx.drawCards(draw);
            }
        };
    }

    static BiConsumer<GameContext, List<ForwardTarget>> parseChosenTargetsAction(String clause) {
        String t = clause.trim();

        if (CHOSEN_TARGETS_BREAK.matcher(t).matches())
            return (ctx, ts) -> {
                eachAtOnce(ctx, ts, ctx::breakTarget);
            };

        if (CHOSEN_TARGETS_REMOVE_FROM_GAME.matcher(t).matches())
            return (ctx, ts) -> {
                eachAtOnce(ctx, ts, ctx::removeTargetFromGame);
            };

        Matcher dmg = CHOSEN_TARGETS_DEAL_DAMAGE.matcher(t);
        if (dmg.matches()) {
            int amount = Integer.parseInt(dmg.group("amount"));
            return (ctx, ts) -> {
                eachAtOnce(ctx, ts, x -> ctx.damageTarget(x, amount));
            };
        }
        return null;
    }

    /**
     * Parses an action-text string (a followup without target-selection) into a
     * {@code BiConsumer} that applies the action to an already-selected target list.
     * Returns {@code null} if the text is not recognised.
     * Handles: Freeze, Dull+Freeze, Break, Return-to-hand (+draw), Reduce power,
     * and "Deal N damage for each [Category X] Type you control".
     */
    static BiConsumer<GameContext, List<ForwardTarget>>
            parseTargetAction(String text, int xValue) {
        String t = text.trim();

        // "It gains \"This Forward cannot be blocked[ by a Forward of cost N or more].\" until the
        // end of the turn" (24-043C Thief). First of all, and anchored end to end, so it cannot be
        // reached by any of the find() arms below -- and, being anchored, it can claim nothing but
        // this one sentence from them either.
        //
        // Narrow on purpose, the rule the choose chain's quoted-grant branch states: only a
        // quotation this engine actually enforces is claimed, so a grant of anything else stays
        // visibly unhandled rather than resolving as a no-op.
        Matcher nbGrantM = FOLLOWUP_GAINS_QUOTED_CANNOT_BE_BLOCKED.matcher(t);
        if (nbGrantM.matches()) {
            String  costStr = nbGrantM.group("cost");
            final int     nbCost = costStr != null ? Integer.parseInt(costStr) : -1;
            final boolean nbMore = "more".equalsIgnoreCase(nbGrantM.group("cmp"));
            return (ctx, ts) -> {
                for (ForwardTarget x : ts) {
                    if (x.zone() != ForwardTarget.CardZone.FORWARD) {
                        if (nbCost >= 0) ctx.limitActingForwardBlockedByCost(x, nbCost, nbMore);
                        else             ctx.limitActingForward(x, GameContext.CombatLimit.CANNOT_BE_BLOCKED);
                        continue;
                    }
                    if (nbCost >= 0) {
                        if (x.isP1()) ctx.setP1ForwardCannotBeBlockedByCost(x.idx(), nbCost, nbMore);
                        else          ctx.setP2ForwardCannotBeBlockedByCost(x.idx(), nbCost, nbMore);
                    } else {
                        if (x.isP1()) ctx.setP1ForwardCannotBeBlocked(x.idx());
                        else          ctx.setP2ForwardCannotBeBlocked(x.idx());
                    }
                }
            };
        }

        // "It/They gain(s) \"This Forward cannot attack or block.\" until the end of the turn"
        // — 21-092R Man in Black, whose grant sits behind "If your opponent doesn't pay 《3》".
        // Beside the arm above and anchored for the same reason: the gate branch hands this the
        // effect clause alone, so the whole sentence is this grant and nothing else.
        //
        // Deliberately not reached by widening FOLLOWUP_CANNOT_ATTACK_OR_BLOCK to take the plural
        // verb. Both of that pattern's readers scan the unsplit followup with find(), so the
        // widening would let them take this grant off the tail of the sentence and apply it
        // however the toll went — see the note on FOLLOWUP_CANNOT_ATTACK_OR_BLOCK_PERSISTENT.
        if (FOLLOWUP_GAINS_QUOTED_CANNOT_ATTACK_OR_BLOCK.matcher(t).matches())
            return (ctx, ts) -> {
                for (ForwardTarget x : ts) {
                    if (x.zone() != ForwardTarget.CardZone.FORWARD) { ctx.setTargetCannotAttackOrBlockThisTurn(x); continue; }
                    if (x.isP1()) { ctx.setP1ForwardCannotAttack(x.idx()); ctx.setP1ForwardCannotBlock(x.idx()); }
                    else          { ctx.setP2ForwardCannotAttack(x.idx()); ctx.setP2ForwardCannotBlock(x.idx()); }
                }
            };

        // "It cannot attack or block this turn." behind "If your opponent doesn't pay 《3》, …"
        // (8-071H Undead Princess, 5-088C Flandit, 7-081C Flan). Matched end to end for the reason above.
        if (TARGET_ACTION_CANNOT_ATTACK_OR_BLOCK.matcher(t).matches())
            return (ctx, ts) -> ts.forEach(ctx::setTargetCannotAttackOrBlockThisTurn);

        // "Deal it/them N damage." — the plainest action of all, and it was missing here, which
        // is what let Hugo 24-064R's damage escape its pay-or-else gate. Anchored, so it claims
        // only the bare clause; highest index first per side, because a Forward broken by the
        // damage compacts its row.
        Matcher dealM = TARGET_ACTION_DEAL_DAMAGE.matcher(t);
        if (dealM.matches()) {
            final int dealAmount = Integer.parseInt(dealM.group("amount"));
            return (ctx, ts) -> {
                eachAtOnce(ctx, ts, x -> ctx.damageTarget(x, dealAmount));
            };
        }

        // Dull+Freeze must precede plain Freeze (Freeze matches as a substring)
        if (FOLLOWUP_DULL_AND_FREEZE.matcher(t).find())
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ctx::dullAndFreezeTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::dullAndFreezeTarget);
            };

        if (FOLLOWUP_FREEZE.matcher(t).find())
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ctx::freezeTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::freezeTarget);
            };

        // Break + draw must precede plain break (the draw extends the break text), the same
        // ordering the return pair below needs and for the same reason.
        Matcher breakDrawM = FOLLOWUP_BREAK_AND_DRAW.matcher(t);
        if (breakDrawM.find()) {
            int draws = Integer.parseInt(breakDrawM.group("draw"));
            return (ctx, ts) -> {
                eachAtOnce(ctx, ts, ctx::breakTarget);
                ctx.drawCards(draws);
            };
        }

        // "break it and Leslie" — the chosen card(s) and the ability's own card, named (16-084R,
        // 19-082H Lightning, 28-080C Gurdy). Ahead of FOLLOWUP_BREAK, which find()s "break it" and
        // left the card that printed the ability standing.
        Matcher breakAndNamedM = FOLLOWUP_BREAK_AND_NAMED_CARD.matcher(t);
        if (breakAndNamedM.matches()) {
            String named = breakAndNamedM.group("name").trim();
            return (ctx, ts) -> {
                eachAtOnce(ctx, ts, ctx::breakTarget);
                ctx.breakOwnFieldCardNamed(named);
            };
        }

        if (FOLLOWUP_BREAK.matcher(t).find() || FOLLOWUP_BREAK_DEMONSTRATIVE.matcher(t).matches()
                || FOLLOWUP_BREAK_CHOSEN.matcher(t).matches())
            return (ctx, ts) -> {
                eachAtOnce(ctx, ts, ctx::breakTarget);
            };

        // "It must block [name] this turn if possible." — what 7-067L Galuf's optional
        // 《Earth》《Earth》 buys. Its own grant rather than a shared one: the compulsion names the
        // attacker, so it binds the chosen Forward against Galuf and not against every attacker.
        Matcher mustBlockNamedM = FOLLOWUP_MUST_BLOCK_NAMED_INLINE.matcher(t);
        if (mustBlockNamedM.matches()) {
            String granted = "This Forward must block " + mustBlockNamedM.group("cardname").trim()
                    + " if possible.";
            return (ctx, ts) -> {
                for (ForwardTarget x : ts) {
                    if (isForwardAt(ctx, x)) ctx.grantFieldAbilityUntilEndOfTurn(x, granted);
                }
            };
        }
        if (FOLLOWUP_ACTIVATE.matcher(t).find())
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ctx::activateTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::activateTarget);
            };

        Matcher elemBecomesM = FOLLOWUP_ELEMENT_BECOMES.matcher(t);
        if (elemBecomesM.matches()) {
            String newElement = elemBecomesM.group("element");
            return (ctx, ts) -> ts.forEach(ft -> ctx.setTargetElement(ft, newElement));
        }

        // Return + draw must precede plain return (draw extends the return text)
        Matcher retDrawM = FOLLOWUP_RETURN_AND_DRAW.matcher(t);
        if (retDrawM.find()) {
            int draws = Integer.parseInt(retDrawM.group("draw"));
            return (ctx, ts) -> {
                returnTargetsToOwnersHand(ctx, ts);
                ctx.drawCards(draws);
            };
        }

        // Dispatched by zone rather than skipping everything that is not a Forward. The selections
        // that reach here are not Forward-only: 14-102L Leviathan, Lord of the Whorl chooses a
        // Forward, a Backup and a Monster and returns all three, and the Forward-only reading
        // chose the Backup and the Monster and then left them on the board.
        if (FOLLOWUP_RETURN_TO_OWNERS_HAND.matcher(t).find())
            return ActionResolver::returnTargetsToOwnersHand;

        // Bury a chosen Break Zone card at the bottom of the ability user's deck. Reached through
        // the "If you control N or more …" gate (24-094C Corsair), which is why it lives here
        // rather than only as a followup branch in ActionResolverChoose.
        if (FOLLOWUP_PUT_BOTTOM_OF_YOUR_DECK.matcher(t).find())
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ctx::putBreakZoneTargetOnBottomOfDeck);
                sortedByIdxDesc(ts, false).forEach(ctx::putBreakZoneTargetOnBottomOfDeck);
            };

        // The two owner's-deck disposals, mirroring their own followup branches in
        // ActionResolverChoose. They live here as well so the cost gate below them —
        // "If its cost is equal to or less than the number of X you control, <payoff>" — can reach
        // them: 21-102L Gau's payoff is the bottom form and 19-118L Yuna's the top-or-bottom one,
        // and without these two the gate could read neither and both cards kept resolving ungated.
        //
        // Read ahead of the plain bottom form, which its text contains.
        if (FOLLOWUP_PUT_TOP_OR_BOTTOM_OF_DECK.matcher(t).find())
            return ActionResolver::putOnTopOrBottomOfOwnersDeck;

        if (FOLLOWUP_PUT_BOTTOM_OF_DECK.matcher(t).find())
            return (ctx, ts) -> putOnOwnersDeck(ctx, ts, true);

        // Power reduce — both word orders
        Matcher reduceM = FOLLOWUP_POWER_REDUCE.matcher(t);
        if (reduceM.find()) {
            int reduction = reduceM.group(1) != null ? Integer.parseInt(reduceM.group(1)) : 0;
            EnumSet<CardData.Trait> traits = parseTraits(reduceM.group(2));
            return (ctx, ts) -> {
                eachAtOnce(ctx, ts, ft -> ctx.reduceTarget(ft, reduction, traits));
            };
        }
        // Power reduce for each of a count with no controller of its own (no source here, so
        // Counters on a card are left unread).
        Matcher reduceCountM = FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH_COUNT.matcher(t);
        java.util.function.ToIntFunction<GameContext> reduceCount =
                reduceCountM.matches() ? reduceForEachCount(reduceCountM, null) : null;
        if (reduceCount != null) {
            int perUnit = Integer.parseInt(reduceCountM.group("amount"));
            return (ctx, ts) -> {
                int reduction = perUnit * reduceCount.applyAsInt(ctx);
                EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
                eachAtOnce(ctx, ts, ft -> ctx.reduceTarget(ft, reduction, noTraits));
            };
        }
        // Power reduce for each [state] [element] [type] you control / opponent controls
        // (must precede plain reduce-until). Self-side state adjectives fall through — see
        // reduceForEachSelfState.
        Matcher reduceForEachM = FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH.matcher(t);
        if (reduceForEachM.find() && !reduceForEachSelfState(reduceForEachM)) {
            boolean untilPrefix = reduceForEachM.group("amount") != null;
            int    perUnit = Integer.parseInt(untilPrefix ? reduceForEachM.group("amount") : reduceForEachM.group("amount2"));
            String srcElem = untilPrefix ? reduceForEachM.group("element") : reduceForEachM.group("element2");
            String srcState = untilPrefix ? reduceForEachM.group("state")  : reduceForEachM.group("state2");
            boolean srcOpp  = (untilPrefix ? reduceForEachM.group("opp")   : reduceForEachM.group("opp2")) != null;
            String srcType = (untilPrefix ? reduceForEachM.group("chartype") : reduceForEachM.group("chartype2")).toLowerCase();
            boolean cntFwd = srcType.startsWith("forward") || srcType.startsWith("character");
            boolean cntBkp = srcType.startsWith("backup")  || srcType.startsWith("character");
            boolean cntMon = srcType.startsWith("monster")  || srcType.startsWith("character");
            return (ctx, ts) -> {
                int n = countForEachPowerSource(ctx, srcOpp, srcState, srcElem, cntFwd, cntBkp, cntMon);
                int reduction = perUnit * n;
                EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
                eachAtOnce(ctx, ts, ft -> ctx.reduceTarget(ft, reduction, noTraits));
            };
        }
        Matcher reduceUntilM = FOLLOWUP_POWER_REDUCE_UNTIL.matcher(t);
        if (reduceUntilM.find()) {
            int reduction = reduceUntilM.group(1) != null ? Integer.parseInt(reduceUntilM.group(1)) : 0;
            EnumSet<CardData.Trait> traits = parseTraits(reduceUntilM.group(2));
            return (ctx, ts) -> {
                eachAtOnce(ctx, ts, ft -> ctx.reduceTarget(ft, reduction, traits));
            };
        }
        // Bare power reduce with no timing qualifier — used in former/latter splits (implied EOT)
        Matcher reduceBareM = FOLLOWUP_POWER_REDUCE_BARE.matcher(t);
        if (reduceBareM.find()) {
            int reduction = Integer.parseInt(reduceBareM.group(1));
            EnumSet<CardData.Trait> noTraits = EnumSet.noneOf(CardData.Trait.class);
            return (ctx, ts) -> {
                eachAtOnce(ctx, ts, ft -> ctx.reduceTarget(ft, reduction, noTraits));
            };
        }

        // Until EOT, it also becomes a Forward with N power
        Matcher becomeForwardM = BECOME_FORWARD_UNTIL_EOT_PATTERN.matcher(t);
        if (becomeForwardM.find()) {
            int power = Integer.parseInt(becomeForwardM.group("power"));
            return (ctx, ts) -> ts.forEach(ft -> ctx.makeTargetTemporaryForward(ft, power));
        }

        // Half of the damage the source was dealt, which the entry carries (4-111H Behemoth)
        if (FOLLOWUP_DAMAGE_HALF_RECEIVED.matcher(t).matches()) {
            int half = (xValue + 1999) / 2000 * 1000;
            return (ctx, ts) -> ts.forEach(ft -> ctx.damageTarget(ft, half));
        }

        // Place N [Name] Counter(s) on it
        Matcher placeCounterM = FOLLOWUP_PLACE_COUNTER_ON_IT.matcher(t);
        if (placeCounterM.find()) {
            int    count       = Integer.parseInt(placeCounterM.group("count"));
            String counterName = placeCounterM.group("name").trim();
            return (ctx, ts) -> {
                // By card, not slot: a counter that takes a Forward's last power empties its slot.
                List<CardData> cards = new ArrayList<>();
                for (ForwardTarget ft : ts) cards.add(ctx.targetCard(ft));
                for (CardData card : cards)
                    if (card != null) ctx.placeCounters(card, counterName, count);
            };
        }

        // Select and remove one counter from the chosen character (dialog if multiple types)
        if (FOLLOWUP_REMOVE_ONE_COUNTER.matcher(t).find()) {
            return (ctx, ts) -> ts.forEach(ctx::removeOneCounterFromTarget);
        }

        // Deal N damage [and/minus M [more] damage] for each/every M [Category X] [Element] Type [of cost N] you control
        Matcher forEachM = FOLLOWUP_DAMAGE_FOR_EACH.matcher(t);
        if (forEachM.find() && forEachM.group("chartype") != null) {
            int    baseDmg  = Integer.parseInt(forEachM.group("base"));
            String perStr   = forEachM.group("per");
            int    perDmg   = perStr != null ? Integer.parseInt(perStr) : 0;
            boolean subtract = "minus".equalsIgnoreCase(forEachM.group("op"));
            // "for every N" counts groups of N, rounding down; "for each" is group size 1.
            int    groupSize = forEachM.group("group") != null ? Integer.parseInt(forEachM.group("group")) : 1;
            String charType = forEachM.group("chartype");
            String category = forEachM.group("category") != null ? forEachM.group("category").trim() : null;
            String element  = forEachM.group("element") != null ? forEachM.group("element").toLowerCase(Locale.ROOT) : null;
            int    costFilter = forEachM.group("costfilter") != null ? Integer.parseInt(forEachM.group("costfilter")) : -1;
            boolean fwd = charType.matches("(?i)Forwards?|Characters?");
            boolean bkp = charType.matches("(?i)Backups?|Characters?");
            boolean mon = charType.matches("(?i)Monsters?|Characters?");
            return (ctx, ts) -> {
                int units = ctx.countSelfFieldCards(fwd, bkp, mon, null, null, category, element, costFilter) / groupSize;
                int damage = perDmg > 0
                        ? (subtract ? Math.max(0, baseDmg - perDmg * units) : baseDmg + perDmg * units)
                        : baseDmg * units;
                eachAtOnce(ctx, ts, ft -> ctx.damageTarget(ft, damage));
            };
        }

        // "It gains +N power [and Haste/First Strike/Brave] until the end of the turn" — the
        // triggered-target form of a grant this engine already applies everywhere else. Reached
        // by 8-097H Jake through TRIGGERED_TARGET_ACTION_BARE's demonstrative arm, which rewrites
        // "that Forward" to "It" so this one arm serves both spellings.
        //
        // Below the damage arms deliberately: several of those sentences end in a power grant of
        // their own ("deal it N damage. It gains ..."), and this pattern is unanchored, so reading
        // it earlier would claim the tail and drop the damage.
        Matcher gainM = FOLLOWUP_POWER_BOOST.matcher(t);
        if (gainM.find()) {
            final int boost = Integer.parseInt(gainM.group(1));
            final EnumSet<CardData.Trait> gained = parseTraits(gainM.group(2));
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ft -> ctx.boostTarget(ft, boost, gained));
                sortedByIdxDesc(ts, false).forEach(ft -> ctx.boostTarget(ft, boost, gained));
            };
        }

        // Keyword-only grant, after every power arm above. The choose chain has read this as a
        // primary followup for as long as it has existed, but the shared target-action vocabulary
        // never learned it, so any construct routing through here — a gated secondary, a tiered
        // arm — declined a sentence the chain one level up would have resolved.
        //
        // Below the power arms on purpose, mirroring that chain: "it gains +1000 power and Haste"
        // belongs to FOLLOWUP_POWER_BOOST, which carries the traits along with the amount. This
        // pattern cannot claim that text anyway — it wants the traits immediately after "gains" —
        // but the order is what keeps the two from ever being asked in the wrong sequence.
        Matcher keywordM = FOLLOWUP_KEYWORD_GRANT.matcher(t);
        if (keywordM.find()) {
            final EnumSet<CardData.Trait> granted = parseTraits(keywordM.group(1));
            // Zero power with traits, the idiom the choose chain's own keyword branch uses.
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ft -> ctx.boostTarget(ft, 0, granted));
                sortedByIdxDesc(ts, false).forEach(ft -> ctx.boostTarget(ft, 0, granted));
            };
        }

        // Plain dull, last of all. Everything above already answers for the sentences that pair
        // dulling with something else — "dull it and Freeze it" is read at the top of this method
        // — so this only ever sees the bare imperative, and putting it here rather than beside its
        // Freeze sibling is what keeps it from claiming a longer sentence off the "dull it" in its
        // middle. 4-035R Cid Randell prints the demonstrative form, which is matched whole.
        if (FOLLOWUP_DULL.matcher(t).find() || FOLLOWUP_DULL_DEMONSTRATIVE.matcher(t).matches())
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ctx::dullTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::dullTarget);
            };

        // Five verbs the choose chain reads for itself further down, added here so a gate can be
        // put in front of them: without them, "If you control 4 or more Job Warrior of Light
        // Forwards, remove it from the game" (10-128L Refia) has no readable action, and the
        // sentence falls through to the ungated handler — the defect the gate exists to fix.
        // Anchored end to end, so they claim a clause only when it is the whole clause.
        Matcher rfgM = TARGET_ACTION_REMOVE_FROM_GAME.matcher(t);
        if (rfgM.matches()) {
            String drawStr = rfgM.group("draw");
            final int draw = drawStr != null ? Integer.parseInt(drawStr) : 0;
            return (ctx, ts) -> {
                eachAtOnce(ctx, ts, ctx::removeTargetFromGame);
                if (draw > 0) ctx.drawCards(draw);
            };
        }

        if (TARGET_ACTION_ADD_TO_HAND.matcher(t).matches())
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ctx::addTargetToHand);
                sortedByIdxDesc(ts, false).forEach(ctx::addTargetToHand);
            };

        // Both deck placements are scoped to the field, as their choose-chain twins are: a card
        // already in a Break Zone has no field slot to be returned from.
        if (TARGET_ACTION_PUT_BOTTOM_OF_OWNERS_DECK.matcher(t).matches())
            return (ctx, ts) -> putOnOwnersDeck(ctx, ts, true);

        if (TARGET_ACTION_PUT_TOP_OF_OWNERS_DECK.matcher(t).matches())
            return (ctx, ts) -> putOnOwnersDeck(ctx, ts, false);

        if (TARGET_ACTION_PLAY_ONTO_FIELD.matcher(t).matches())
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ctx::playTargetOntoField);
                sortedByIdxDesc(ts, false).forEach(ctx::playTargetOntoField);
            };

        return null;
    }

    /**
     * Reads the {@linkplain ActionResolverPatterns#SELF_CONTROLS_QUALIFIER "N or more …"}
     * qualifier of an {@code IF_SELF_CONTROLS} gate into the condition it states, or returns
     * {@code null} when the qualifier names a pool the counting primitives cannot express.
     *
     * <p>Shared by both gate branches of the choose chain and by {@code followupName}, so all
     * three agree on which gates are readable: a name reported for a gate the dispatch declines
     * would describe a condition the card never applies.
     *
     * <p>An absent type word means Characters — "2 or more Job Knight" (22-092C Agrias) counts
     * Forwards, Backups and Monsters alike, Job being a Character attribute. "Summons" stays the
     * empty pool it has always been here: Summons are never on the field to be counted.
     *
     * <p>"Job X and/or Card Name Y" (8-106C Dragoon, 22-094C Bikke) is a union, and
     * {@code countSelfFieldCards} ANDs those two filters on purpose — so it is counted the way
     * that method's own javadoc prescribes, by asking three times and subtracting the overlap.
     * "… other than &lt;name&gt;" (6-083H Y'shtola) subtracts the named card from the pool the
     * same way. The one combination declined is both at once, which no printing spells and whose
     * overlap term is not one of these counts.
     */
    static Predicate<GameContext> selfControlsGate(Matcher m) {
        final String category = groupOrNull(m, "category");
        final String job      = groupOrNull(m, "job");
        final String cardName = groupOrNull(m, "cardname");
        final String exclude  = groupOrNull(m, "excl");
        final String typeRaw  = groupOrNull(m, "type");
        final String element2 = groupOrNull(m, "element2");
        String elementRaw     = groupOrNull(m, "element");
        // A second Element joins the first as one bar-separated filter, which every field count
        // here resolves through effectiveContainsElement — so a card carrying both is counted once.
        final String element  = element2 == null ? elementRaw
                              : elementRaw == null ? element2 : elementRaw + "|" + element2;

        // An Element with no type word names nothing countable ("2 or more Fire, …"), so it is
        // declined rather than guessed at. The three name filters carry their own pool.
        if (typeRaw == null && job == null && category == null && cardName == null) return null;
        if (exclude != null && cardName != null) return null;

        String type = typeRaw == null ? "character" : typeRaw.toLowerCase(Locale.ROOT);
        final boolean inclFwd = type.startsWith("forward") || type.startsWith("character");
        final boolean inclBkp = type.startsWith("backup")  || type.startsWith("character");
        final boolean inclMon = type.startsWith("monster") || type.startsWith("character");

        final int minCount = Integer.parseInt(m.group("count"));
        // The Element-or-type-only form keeps its original primitive. selfFieldCount and
        // countSelfFieldCards agree on the answer, but they are different methods to a Mockito
        // mock, and the tests that stub this gate name the one that was here first.
        if (job == null && category == null && cardName == null && exclude == null)
            return ctx -> ctx.selfFieldCount(element, inclFwd, inclBkp, inclMon) >= minCount;

        return ctx -> {
            int n;
            if (job != null && cardName != null)
                n = ctx.countSelfFieldCards(inclFwd, inclBkp, inclMon, job,  null,     category, element)
                  + ctx.countSelfFieldCards(inclFwd, inclBkp, inclMon, null, cardName, category, element)
                  - ctx.countSelfFieldCards(inclFwd, inclBkp, inclMon, job,  cardName, category, element);
            else
                n = ctx.countSelfFieldCards(inclFwd, inclBkp, inclMon, job, cardName, category, element);
            if (exclude != null)
                n -= ctx.countSelfFieldCards(inclFwd, inclBkp, inclMon, job, exclude, category, element);
            return n >= minCount;
        };
    }

    /**
     * The distinct-Element counterpart of {@link #selfControlsGate}: reads a
     * {@link ActionResolverPatterns#FOLLOWUP_IF_DISTINCT_ELEMENTS_ACTION} match into the condition
     * it states.
     *
     * <p>Never returns {@code null} — the pattern admits only the two pools that have a count
     * behind them, so anything it matches can be answered. The signature keeps the shape of its
     * sibling so both dispatch branches read alike.
     *
     * <p>"Exactly" is not "or more" and the difference is the point of the wording: 23-047H Tyro
     * asks for three Elements among its Backups and a fourth takes the effect away again.
     */
    static Predicate<GameContext> distinctElementsGate(Matcher m) {
        final boolean exact = m.group("exactly") != null;
        final int     want  = Integer.parseInt(exact ? m.group("mine") : m.group("minm"));
        if (m.group("bz") != null)
            return ctx -> compareDistinct(ctx.selfBreakZoneDistinctElementCount(), exact, want);

        String type = m.group("type").toLowerCase(Locale.ROOT);
        final boolean inclFwd = type.startsWith("forward") || type.startsWith("character");
        final boolean inclBkp = type.startsWith("backup")  || type.startsWith("character");
        final boolean inclMon = type.startsWith("monster") || type.startsWith("character");
        return ctx -> compareDistinct(ctx.selfDistinctElementCount(inclFwd, inclBkp, inclMon), exact, want);
    }

    private static boolean compareDistinct(int have, boolean exact, int want) {
        return exact ? have == want : have >= want;
    }

    /** Renders that condition for the log header and the characterization description. */
    static String distinctElementsGateLabel(Matcher m) {
        boolean exact = m.group("exactly") != null;
        String  want  = exact ? m.group("mine") : m.group("minm");
        String  pool  = m.group("bz") != null ? "cards in your Break Zone"
                                              : m.group("type") + " you control";
        return "If " + (exact ? "exactly " : "≥") + want + " different Elements among " + pool;
    }

    /** Renders the same qualifier for the log header and the characterization description. */
    static String selfControlsGateLabel(Matcher m) {
        StringBuilder sb = new StringBuilder("If you control ≥").append(m.group("count")).append(' ');
        String element  = groupOrNull(m, "element");
        String element2 = groupOrNull(m, "element2");
        if (element2 != null) element = element == null ? element2 : element + "/" + element2;
        String category = groupOrNull(m, "category");
        String job      = groupOrNull(m, "job");
        String cardName = groupOrNull(m, "cardname");
        String type     = groupOrNull(m, "type");
        String exclude  = groupOrNull(m, "excl");
        if (element  != null) sb.append(element).append(' ');
        if (category != null) sb.append("Category ").append(category).append(' ');
        if (job      != null) sb.append("Job ").append(job).append(cardName != null ? " and/or " : " ");
        if (cardName != null) sb.append("Card Name ").append(cardName).append(' ');
        sb.append(type != null ? type : "Characters");
        if (exclude != null) sb.append(" other than ").append(exclude);
        return sb.toString();
    }

    /** Trimmed group value, or {@code null} when the group did not participate or is blank. */
    private static String groupOrNull(Matcher m, String name) {
        String g = m.group(name);
        if (g == null) return null;
        g = g.trim();
        return g.isEmpty() ? null : g;
    }

    static int resolveInsteadDamage(GameContext ctx, ForwardTarget t,
            DamageInsteadCondition cond, int base, int alt) {
        boolean condMet = switch (cond) {
            case DamageInsteadCondition.TargetIsActive() -> {
                if (t.zone() == ForwardTarget.CardZone.FORWARD)
                    yield (t.isP1() ? ctx.p1ForwardState(t.idx()) : ctx.p2ForwardState(t.idx())) == CardState.ACTIVE;
                GameContext.ActingForward af = actingForwardAt(ctx, t);
                yield af != null && af.state() == CardState.ACTIVE;
            }
            case DamageInsteadCondition.TargetIsMultiElement() ->
                ctx.fieldCardHasElement(fieldCardAt(ctx, t), "Multi-Element");
            default -> insteadConditionMet(ctx, cond);
        };
        return condMet ? alt : base;
    }

    /**
     * Evaluates a {@link DamageInsteadCondition} that does not depend on a specific target
     * (i.e. every variant except {@code TargetIsActive}/{@code TargetIsMultiElement}, which
     * require a {@link ForwardTarget} and must go through {@link #resolveInsteadDamage}).
     */
    static boolean insteadConditionMet(GameContext ctx, DamageInsteadCondition cond) {
        return switch (cond) {
            case DamageInsteadCondition.TargetIsActive() ->
                throw new IllegalArgumentException("TargetIsActive requires resolveInsteadDamage(ctx, target, ...)");
            case DamageInsteadCondition.TargetIsMultiElement() ->
                throw new IllegalArgumentException("TargetIsMultiElement requires resolveInsteadDamage(ctx, target, ...)");
            case DamageInsteadCondition.YouControl(ControlCondition cc, String excludeName) ->
                excludeName != null ? ctx.controlConditionMetExcluding(cc, excludeName) : ctx.controlConditionMet(cc);
            case DamageInsteadCondition.YouReceivedDamageThisTurn() ->
                ctx.selfReceivedDamageThisTurn();
            case DamageInsteadCondition.YouReceivedDamageAtLeast(int min) ->
                ctx.selfDamageCount() >= min;
            case DamageInsteadCondition.YouHaveSummonInBreakZone() ->
                ctx.selfHasSummonInBreakZone();
            case DamageInsteadCondition.OpponentDamageAtLeast(int min) ->
                ctx.opponentDamageCount() >= min;
            case DamageInsteadCondition.OpponentHandAtMost(int max) ->
                ctx.opponentHandSize() <= max;
            case DamageInsteadCondition.YouCastAtLeast(int min) ->
                ctx.selfCardsCastThisTurn() >= min;
            case DamageInsteadCondition.YouCastCardNamed(String name) ->
                ctx.countCardsNamedCastThisTurn(name) > 0;
            case DamageInsteadCondition.OpponentHasMoreForwards() ->
                ctx.opponentForwardCount() > ctx.selfForwardCount();
            case DamageInsteadCondition.IsExBurst() ->
                ctx.isExBurst();
            case DamageInsteadCondition.BreakZoneAtLeast(int min, boolean f, boolean b, boolean mo, boolean su) ->
                ctx.countSelfBreakZoneCardsByType(f, b, mo, su) >= min;
            case DamageInsteadCondition.OpponentControlsAtLeast(int min, boolean f, boolean b, boolean mo, String state) ->
                ctx.countOppFieldCardsWithCondition(f, b, mo, state) >= min;
            case DamageInsteadCondition.YouHandAtLeast(int min) ->
                ctx.yourHandSize() >= min;
            case DamageInsteadCondition.YouControlAtMost(int max, boolean f, boolean b, boolean mo) ->
                ctx.countSelfFieldCards(f, b, mo, null, null) <= max;
            case DamageInsteadCondition.NamedPowerAtLeast(String name, int min, CardData src) ->
                (src != null ? ctx.powerOf(src) : ctx.fieldForwardPowerByName(name)) >= min;
            case DamageInsteadCondition.YouHaveMoreDamageThanOpponent() ->
                ctx.selfDamageCount() > ctx.opponentDamageCount();
            case DamageInsteadCondition.DamageLeadAtLeast(int min) ->
                ctx.selfDamageCount() - ctx.opponentDamageCount() >= min;
            // The Break Zone count ANDs its two filters, so "and/or" is read by inclusion-exclusion:
            // the name, plus the Job, less the cards that are both and were counted twice.
            case DamageInsteadCondition.BreakZoneJobOrNameAtLeast(int min, String job, String name) ->
                ctx.countSelfBreakZoneCards(name, null) + ctx.countSelfBreakZoneCards(null, job)
                        - ctx.countSelfBreakZoneCards(name, job) >= min;
            case DamageInsteadCondition.YouCastAtLeastOtherThan(int min, String name) ->
                ctx.selfCardsCastThisTurn() - ctx.countCardsNamedCastThisTurn(name) >= min;
            case DamageInsteadCondition.PaidExtraCost() ->
                ctx.wasExtraCostPaid();
            case DamageInsteadCondition.NamedEnteredViaWarp(String name) ->
                ctx.sourceEnteredViaWarp();
            case DamageInsteadCondition.NamedWasCast(String name) ->
                ctx.sourceEnteredByCast();
            case DamageInsteadCondition.PartyAtLeast(int min) ->
                ctx.currentPartyAttackerCount() >= min;
            case DamageInsteadCondition.EnteredCardNamed(String name) -> {
                CardData entered = ctx.triggeringEnteredCard();
                yield entered != null && entered.name().equalsIgnoreCase(name);
            }
            case DamageInsteadCondition.NamedEnteredByAbilityOfCategory(String name, String category, CardData src) ->
                src != null && ctx.enteredFieldByAbilityOfCategory(src, category);
            case DamageInsteadCondition.NamedEnteredByAbilityOfCardName(String name, String cardName, CardData src) ->
                src != null && ctx.enteredFieldByAbilityOfCardName(src, cardName);
            // "before paying the cost": what is there now, less the named cards discarded to pay.
            case DamageInsteadCondition.BreakZoneNamesBeforePayingAtLeast(int min, List<String> names,
                    String payerName, CardData payer) -> {
                int count = 0;
                for (String n : names) count += ctx.countSelfBreakZoneCards(n, null);
                for (CardData d : ctx.cardsDiscardedToCastList(payer))
                    if (names.stream().anyMatch(n -> n.equalsIgnoreCase(d.name()))) count--;
                yield payer != null && count >= min;
            }
            case DamageInsteadCondition.YouHaveCrystal() ->
                ctx.crystalCount() >= 1;
            case DamageInsteadCondition.DiscardedCostCardOfElement(String element) ->
                ctx.lastDiscardedCostCardElements().stream().anyMatch(element::equalsIgnoreCase);
            case DamageInsteadCondition.SourceCountersAtLeast(int min, String counter, String name, CardData src) ->
                src != null && ctx.getCounters(src, counter) >= min;
            case DamageInsteadCondition.BreakZoneHasCardNamed(String name) ->
                ctx.countSelfBreakZoneCards(name, null) >= 1;
            case DamageInsteadCondition.DiscardedNamedToCast(String name, String payerName, CardData payer) ->
                payer != null && ctx.cardsDiscardedToCastList(payer).stream()
                        .anyMatch(d -> d.name().equalsIgnoreCase(name));
            case DamageInsteadCondition.YouDrewAtLeast(int min) ->
                ctx.selfCardsDrawnThisTurn() >= min;
            case DamageInsteadCondition.OwnRemovedFromGameAtLeast(int min, String jobFilter) ->
                ctx.countSelfRfgCards(null, jobFilter) >= min;
            case DamageInsteadCondition.MilledAllOfElement(String element) ->
                ctx.lastMilledAllOfElement(element);
            case DamageInsteadCondition.YouPaidCrystalsAtLeast(int min) ->
                ctx.selfCrystalsPaidThisTurn() >= min;
            case DamageInsteadCondition.CostRemovedCardMatches(String filter) -> {
                Predicate<CardData> f = parseRevealCondition(filter);
                yield f != null && ctx.cardsRemovedByThisAbilitysCost().stream().anyMatch(f);
            }
        };
    }

    // -------------------------------------------------------------------------
    // Choose-character effect parser
    // -------------------------------------------------------------------------

    // -------------------------------------------------------------------------
    // Former/Latter dual-selection parser
    // -------------------------------------------------------------------------

    record TargetDesc(
            boolean fwd, boolean bkp, boolean mon,
            boolean opponentOnly, boolean selfOnly,
            String condition, String element,
            int costVal, String costCmp,
            String excludeName,
            boolean fromBreakZone, boolean opponentBz) {}

    static TargetDesc parseTargetDesc(String desc) {
        Matcher m = TARGET_DESC_PATTERN.matcher(desc.trim());
        if (!m.matches()) return null;

        String ct = m.group("cardtype").toLowerCase(Locale.ROOT);
        boolean fwd = ct.startsWith("forward") || ct.startsWith("character");
        boolean bkp = ct.startsWith("backup")  || ct.startsWith("character");
        boolean mon = ct.startsWith("monster") || ct.startsWith("character");

        String control      = m.group("control");
        boolean opponentOnly = control != null && control.toLowerCase(Locale.ROOT).contains("opponent");
        boolean selfOnly     = control != null && control.toLowerCase(Locale.ROOT).contains("you control");

        int    costVal = m.group("cost") != null ? Integer.parseInt(m.group("cost")) : -1;
        String costCmp = m.group("costcmp");

        String  zone       = m.group("zone");
        boolean fromBz     = zone != null;
        boolean opponentBz = fromBz && zone.toLowerCase(Locale.ROOT).contains("opponent");

        return new TargetDesc(fwd, bkp, mon, opponentOnly, selfOnly,
                m.group("condition"), m.group("element"),
                costVal, costCmp, m.group("excludename"),
                fromBz, opponentBz);
    }

    static BiConsumer<GameContext, List<ForwardTarget>>
            parseFormerLatterGroupAction(String text) {
        String t = text.trim();

        // "Play it onto the field dull" must precede plain "Play it onto the field"
        if (FOLLOWUP_PLAY_ONTO_FIELD_DULL.matcher(t).find())
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ctx::playTargetOntoFieldDull);
                sortedByIdxDesc(ts, false).forEach(ctx::playTargetOntoFieldDull);
            };

        if (FOLLOWUP_PLAY_ONTO_FIELD.matcher(t).find())
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ctx::playTargetOntoField);
                sortedByIdxDesc(ts, false).forEach(ctx::playTargetOntoField);
            };

        // "Dull or Freeze it" — compact form must precede plain FOLLOWUP_DULL
        if (FOLLOWUP_DULL_OR_FREEZE_COMPACT.matcher(t).find())
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ctx::dullOrFreezeTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::dullOrFreezeTarget);
            };

        if (FOLLOWUP_DULL.matcher(t).find())
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ctx::dullTarget);
                sortedByIdxDesc(ts, false).forEach(ctx::dullTarget);
            };

        // Power boost variants (UNTIL must precede plain BOOST since text may omit the trailing "until")
        Matcher boostUntilM = FOLLOWUP_POWER_BOOST_UNTIL.matcher(t);
        if (boostUntilM.find()) {
            int boost = Integer.parseInt(boostUntilM.group(1));
            EnumSet<CardData.Trait> traits = parseTraits(boostUntilM.group(2));
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ft -> ctx.boostTarget(ft, boost, traits));
                sortedByIdxDesc(ts, false).forEach(ft -> ctx.boostTarget(ft, boost, traits));
            };
        }

        Matcher boostM = FOLLOWUP_POWER_BOOST.matcher(t);
        if (boostM.find()) {
            int boost = Integer.parseInt(boostM.group(1));
            EnumSet<CardData.Trait> traits = parseTraits(boostM.group(2));
            return (ctx, ts) -> {
                sortedByIdxDesc(ts, true) .forEach(ft -> ctx.boostTarget(ft, boost, traits));
                sortedByIdxDesc(ts, false).forEach(ft -> ctx.boostTarget(ft, boost, traits));
            };
        }

        // "If its cost equals the cost of the card discarded by the extra cost, break it and draw N" (Fenrir)
        Matcher fenrirM = FOLLOWUP_IF_COST_EQUALS_DISCARD_BREAK_DRAW.matcher(t);
        if (fenrirM.find())
            return extraCostCostMatchBreakDraw(Integer.parseInt(fenrirM.group("draw")));

        // "Deal it damage equal to the power of the Forward removed by the extra cost" (Titan)
        if (FOLLOWUP_DAMAGE_EXTRA_COST_POWER.matcher(t).find())
            return extraCostPowerDamage();

        // "Deal it N damage" — check for a "If you have cast Card Name X other than X this turn" bonus
        Matcher dmgM = FOLLOWUP_DAMAGE.matcher(t);
        if (dmgM.find()) {
            int damage = Integer.parseInt(dmgM.group("amount"));
            Consumer<GameContext> bonus = parseCardNameCastOtherBonusEffect(t.substring(dmgM.end()));
            return (ctx, ts) -> {
                eachAtOnce(ctx, ts, ft -> ctx.damageTarget(ft, damage));
                if (bonus != null) bonus.accept(ctx);
            };
        }

        return parseTargetAction(t, 0);
    }

    private static Consumer<GameContext> parseCardNameCastOtherBonusEffect(String suffix) {
        if (suffix == null || suffix.isBlank()) return null;
        Matcher m = CAST_CARD_NAME_OTHER_BONUS.matcher(suffix.trim());
        if (!m.find()) return null;
        String cardName  = m.group("name").trim();
        String bonusText = m.group("effect").trim().replaceAll("\\.$", "");
        Consumer<GameContext> bonusEffect = parse(bonusText, null);
        if (bonusEffect == null) return null;
        return ctx -> {
            if (ctx.countCardsNamedCastThisTurn(cardName) > 1)
                bonusEffect.accept(ctx);
        };
    }

    /** The name of the card on the field at {@code t}, or {@code null} for one in a Break Zone. */
    static String getTargetCardName(GameContext ctx, ForwardTarget t) {
        CardData c = switch (t.zone()) {
            case FORWARD         -> t.isP1() ? ctx.p1Forward(t.idx()) : ctx.p2Forward(t.idx());
            case BACKUP, MONSTER -> ctx.targetCard(t);
            case BREAK_ZONE      -> null;
        };
        return c == null ? null : c.name();
    }

    /**
     * True when a "choose …" effect's followup only benefits the cards it picks, so an AI
     * controller should aim it at its own side.  A deliberately conservative heuristic: it must
     * match a known buff wording and contain no harmful verb, otherwise the existing
     * prefer-the-opponent behaviour stands.
     */
    static boolean chooseEffectBenefitsTarget(String effectText) {
        if (effectText == null) return false;
        if (chooseEffectHarmsTarget(effectText)) return false;
        return CHOOSE_FOLLOWUP_BENEFITS_TARGET.matcher(effectText).find();
    }

    /** Whether {@code effectText} plays a card whose cost is that of the cards its own cost removed (11-089C Gadgeteer). */
    static boolean playsForTotalCostRemoved(String effectText) {
        return effectText != null && PLAY_IF_COST_IS_TOTAL_REMOVED.matcher(effectText).find();
    }

    /** True when a "choose …" effect opens by dulling, freezing or breaking its pick ({@link #CHOOSE_FOLLOWUP_PLAINLY_HARMS}). */
    static boolean chooseEffectPlainlyHarmsTarget(String effectText) {
        return effectText != null && CHOOSE_FOLLOWUP_PLAINLY_HARMS.matcher(effectText.trim()).find();
    }

    /**
     * True when a "choose …" effect does anything to its pick its controller's opponent would rather
     * it did not — damage, a break, a dull or freeze, a power loss ({@link #CHOOSE_FOLLOWUP_HARMS_TARGET}).
     * Broad by design: it is what a mixed effect is kept from being read as a buff by. What an
     * ability granted to the pick goes on to do ("When this Forward attacks, … Deal it 5000 damage.")
     * is done to another card, and is not counted ({@link #CHOOSE_FOLLOWUP_GRANTS_ABILITY}); nor is
     * what its own fall sets off ({@link #CHOOSE_FOLLOWUP_ON_PICKS_FALL}).
     */
    static boolean chooseEffectHarmsTarget(String effectText) {
        return effectText != null && CHOOSE_FOLLOWUP_HARMS_TARGET.matcher(
                CHOOSE_FOLLOWUP_ON_PICKS_FALL.matcher(
                        CHOOSE_FOLLOWUP_GRANTS_ABILITY.matcher(effectText).replaceAll("")).replaceAll("")).find();
    }

    /**
     * True when a "choose …" effect spends what it picks for good: breaks it, puts it into the
     * Break Zone, or removes it from the game without bringing it back — Graff 25-116H, Delita
     * 1-112R, Sephiroth 29-087L. An AI controller choosing among its own cards then gives up the
     * one it values least ({@link MainWindow#aiCheapestOwnTargets}).
     *
     * <p>Two shapes that look like harm are deliberately out. A removal the same ability brings
     * back is a blink, which wants the AI's best card rather than its cheapest (Rinoa 6-041L,
     * Time Mage 3-043C, Kytes 15-047R). And "Dull it. It cannot be broken this turn." (Titan
     * 1-110C) is a shield: {@link #CHOOSE_FOLLOWUP_HARMS_TARGET} counts the dull as harm, which
     * is right for steering it away from the opponent's side and wrong for picking among one's own.
     */
    static boolean chooseEffectSpendsTarget(String effectText) {
        if (effectText == null) return false;
        return CHOOSE_FOLLOWUP_SPENDS_TARGET.matcher(effectText).find()
                && !REMOVED_CARD_RETURNS_TO_FIELD.matcher(effectText).find();
    }

    /**
     * Whether {@code effectText}, its one choice made and waiting on the Stack, is going to take that
     * pick off the field: it spends what it picks, and the condition in front of that, if there is one,
     * holds as the board stands in {@code ctx}. 8-082R Prompto's "If your opponent controls 4 or more
     * Forwards, remove it from the game." leaves its pick where it is against three. A condition that
     * cannot be read off the board counts as holding.
     */
    static boolean willSpendItsPick(String effectText, CardData source, GameContext ctx) {
        if (!chooseEffectSpendsTarget(effectText) || !choosesOnce(effectText)) return false;
        Matcher m = CHOOSE_FOLLOWUP_SPENDS_TARGET.matcher(effectText);
        String cond = m.find() ? m.group("cond") : null;
        DamageInsteadCondition read = cond == null ? null : ActionResolverChoose.boardStateCondition(cond, source);
        return read == null || insteadConditionMet(ctx, read);
    }

    /**
     * True when a "choose …" effect blinks what it picks: removes it from the game and plays it
     * straight back onto the field ({@link #CHOOSE_FOLLOWUP_BLINKS_TARGET}). The card's own
     * enters-the-field abilities trigger again on the way back, which is what an AI controller
     * picks for ({@link MainWindow#aiBestOwnBlinkTargets}).
     */
    static boolean chooseEffectBlinksTarget(String effectText) {
        return effectText != null && CHOOSE_FOLLOWUP_BLINKS_TARGET.matcher(effectText).find();
    }

    /**
     * What {@code effectText} does to a pick of its controller's own — see {@link GameContext#setAiOwnPick}.
     * Read in this order, so a text that spends or returns its pick is never also taken for the
     * shield or the buff that may follow ("Dull it. It cannot be broken." is a shield, not a harm).
     */
    static GameContext.AiOwnPick aiOwnPickOf(String effectText) {
        if (effectText == null) return GameContext.AiOwnPick.NONE;
        if (CHOOSE_FOLLOWUP_FREES_SPECIAL.matcher(effectText).find()) return GameContext.AiOwnPick.SPECIAL;
        if (chooseEffectSpendsTarget(effectText) || CHOSEN_IS_PETRIFIED.matcher(effectText).find()) return GameContext.AiOwnPick.SPEND;
        if (chooseEffectBlinksTarget(effectText)) return GameContext.AiOwnPick.BLINK;
        if (isDullOrActivateToggle(effectText)) return GameContext.AiOwnPick.ACTIVATE;
        if (CHOOSE_FOLLOWUP_DULLS_OWN.matcher(effectText.trim()).matches()) return GameContext.AiOwnPick.DULL;
        if (CHOOSE_FOLLOWUP_BOUNCES_TARGET.matcher(effectText).find()) return GameContext.AiOwnPick.BOUNCE;
        if (CHOOSE_FOLLOWUP_SHIELDS_TARGET.matcher(effectText).find()) return GameContext.AiOwnPick.SHIELD;
        if (CHOOSE_FOLLOWUP_ACTIVATES_TARGET.matcher(effectText).find()) return GameContext.AiOwnPick.ACTIVATE;
        if (chooseEffectBenefitsTarget(effectText))
            return CHOSEN_GAINS_HASTE.matcher(effectText).find() ? GameContext.AiOwnPick.HASTE : GameContext.AiOwnPick.BUFF;
        return GameContext.AiOwnPick.NONE;
    }

    /** Whether {@code effectText} does to {@code source} what it does to the card it chooses: "Rydia and it gain …", "Activate it and Firion." */
    static boolean actsOnSourceToo(String effectText, CardData source) {
        if (effectText == null || source == null) return false;
        String self = Pattern.quote(source.name());
        return Pattern.compile("(?i)\\.\\s[^.]*\\b(?:" + self + "\\s+and\\s+it|it\\s+and\\s+" + self + ")(?!\\w)").matcher(effectText).find();
    }

    /** Whether {@code effectText} chooses a card and bars it from blocking this turn ({@link #CHOSEN_CANNOT_BLOCK}). */
    static boolean barsItsPickFromBlocking(String effectText) {
        return effectText != null && CHOSEN_CANNOT_BLOCK.matcher(effectText).find();
    }

    /**
     * The state an opponent's card should be in for {@code effectText} to change it — see
     * {@link GameContext#setAiTargetStateHint}. A dull ("Dull it.", "Dull it and Freeze it.") does
     * nothing to a card already dull, so it wants an active one; a lone freeze only costs a dull card
     * its next activation, so it wants a dull one. {@code null} when the effect does neither.
     */
    static CardState aiTargetStateOf(String effectText) {
        if (effectText == null) return null;
        if (CHOOSE_FOLLOWUP_DULLS_TARGET.matcher(effectText).find()) return CardState.ACTIVE;
        if (CHOOSE_FOLLOWUP_FREEZES_TARGET.matcher(effectText).find()) return CardState.DULL;
        return null;
    }

    /**
     * True when an auto ability's whole effect is a price its controller pays with nothing gained
     * ({@link #EFFECT_IS_ONLY_A_PRICE}): Delita 1-112R's "choose 1 Character you control. Break
     * it.", Dadaluma 11-011R's "Dadaluma deals you 1 point of damage." Triggering one again is a
     * loss, so a blink passes over the card that carries it.
     */
    static boolean effectIsOnlyAPrice(String effectText) {
        return effectText != null && EFFECT_IS_ONLY_A_PRICE.matcher(effectText.trim()).matches();
    }

    /**
     * Wraps a "choose …" effect with the AI's reading of what it does to the cards it picks, for
     * a selection made as the effect resolves: a pure buff is aimed at the AI's own cards
     * ({@link #chooseEffectBenefitsTarget}), and an effect that spends or blinks a pick of the
     * AI's own picks for that ({@link #aiOwnPickOf}). Advisory, and read only by the AI's
     * auto-selection branch; a human player still picks freely. {@link #preSelectTargets} gives
     * the same reading to a selection made as an ability is used.
     *
     * <p>Every reading is set, the negative ones too: the context outlives one choose. 25-085L
     * Reno's two modes resolve in one context, and his Haste mode's "aim at my own" left standing
     * pointed his "Choose 1 Forward. Deal it 4000 damage." at Reno himself.
     */
    private static Consumer<GameContext> withAiTargetPreference(String effectText, CardData source,
            Consumer<GameContext> fn) {
        boolean benefits = chooseEffectBenefitsTarget(effectText);
        GameContext.AiOwnPick ownPick = aiOwnPickOf(effectText);
        CardData actsOnToo = actsOnSourceToo(effectText, source) ? source : null;
        CardState wantedState = aiTargetStateOf(effectText);
        ToIntBiFunction<GameContext, ForwardTarget> order = aiTargetOrderOf(effectText, source);
        PickCondition wanted = chosenConditionOf(effectText, source);
        BiPredicate<CardData, CardData> finds = ActionResolverChoose.searchByTheChosen(effectText);
        return ctx -> {
            ctx.setAiPrefersOwnTargets(benefits);
            ctx.setAiOwnPick(ownPick, source);
            ctx.setAiAlsoActsOnSource(actsOnToo);
            ctx.setAiTargetStateHint(wantedState);
            ctx.setAiTargetOrder(order);
            ctx.setAiPickCondition(wanted == null ? null : wanted.met());
            ctx.setAiSearchesByPick(finds);
            fn.accept(ctx);
        };
    }

    /**
     * Both sides of the field, each as "is it P1's", in the order an effect takes cards off them: its
     * controller's, then their opponent's. Never P1's then P2's: P1 is a different player on each client
     * of a networked game, and a Forward that changed hands is filed among its owner's other cards from
     * across the table, so that order would leave their Break Zone, hand or deck in a different order
     * on each client.
     */
    static boolean[] controllerFirst(GameContext ctx) {
        return new boolean[] { ctx.isP1(), !ctx.isP1() };
    }

    /**
     * Does {@code act} to each of {@code targets} as one event: a side at a time
     * ({@link #controllerFirst}), the highest slot first, so a card leaving does not shift one still
     * waiting.
     */
    static void eachAtOnce(GameContext ctx, List<ForwardTarget> targets, Consumer<ForwardTarget> act) {
        atOnce(ctx, () -> {
            for (boolean side : controllerFirst(ctx)) sortedByIdxDesc(targets, side).forEach(act);
        });
    }

    /** Runs {@code event} as one thing happening to every card it touches ({@link MainWindow#asOneDeparture}). */
    static void atOnce(GameContext ctx, Runnable event) {
        if (ctx instanceof GameContextImpl impl) impl.asOneDeparture(event);
        else                                     event.run();
    }

    /** {@link #atOnce(GameContext, Runnable)} over a whole effect. */
    static Consumer<GameContext> atOnce(Consumer<GameContext> effect) {
        return ctx -> atOnce(ctx, () -> effect.accept(ctx));
    }

    /** Returns targets belonging to {@code isP1} sorted by descending index (safe for list removal). */
    static java.util.stream.Stream<ForwardTarget> sortedByIdxDesc(
            List<ForwardTarget> targets, boolean isP1) {
        return targets.stream()
                .filter(t -> t.isP1() == isP1)
                .sorted((a, b) -> Integer.compare(b.idx(), a.idx()));
    }

    /**
     * Returns {@code t} to its owner's hand, dispatching by zone so a Monster or Backup that has
     * become a Forward this turn is returned from its actual zone rather than being silently skipped.
     */
    private static void returnTargetToOwnersHand(GameContext ctx, ForwardTarget t) {
        switch (t.zone()) {
            case FORWARD -> { if (t.isP1()) ctx.returnP1ForwardToHand(t.idx()); else ctx.returnP2ForwardToHand(t.idx()); }
            case MONSTER -> { if (t.isP1()) ctx.returnP1MonsterToHand(t.idx()); else ctx.returnP2MonsterToHand(t.idx()); }
            case BACKUP  -> { if (t.isP1()) ctx.returnP1BackupToHand(t.idx());  else ctx.returnP2BackupToHand(t.idx()); }
        }
    }

    /**
     * Returns every target in {@code ts} to its owner's hand. Cards are processed highest-index-first
     * within each side, because returning one card compacts its zone list and would otherwise
     * invalidate a later same-zone target's index (so a second same-controller card is missed).
     */
    static void returnTargetsToOwnersHand(GameContext ctx, List<ForwardTarget> ts) {
        eachAtOnce(ctx, ts, t -> returnTargetToOwnersHand(ctx, t));
    }

    /**
     * Puts every target in {@code ts} that is on the field on top, or with {@code toBottom} at the
     * bottom, of its owner's deck, each from the row it stands in.
     */
    static void putOnOwnersDeck(GameContext ctx, List<ForwardTarget> ts, boolean toBottom) {
        eachAtOnce(ctx, ts, t -> putOnOwnersDeck(ctx, t, toBottom));
    }

    private static void putOnOwnersDeck(GameContext ctx, ForwardTarget t, boolean toBottom) {
        switch (t.zone()) {
            case FORWARD -> {
                if (toBottom) { if (t.isP1()) ctx.returnP1ForwardToDeckBottom(t.idx()); else ctx.returnP2ForwardToDeckBottom(t.idx()); }
                else          { if (t.isP1()) ctx.returnP1ForwardToDeckTop(t.idx());    else ctx.returnP2ForwardToDeckTop(t.idx()); }
            }
            case BACKUP, MONSTER -> ctx.putSupportTargetOnDeck(t, toBottom);
            default -> { }
        }
    }

    /** {@link #putOnOwnersDeck(GameContext, List, boolean)}, the player choosing the top or the bottom for each. */
    static void putOnTopOrBottomOfOwnersDeck(GameContext ctx, List<ForwardTarget> ts) {
        for (boolean side : controllerFirst(ctx))
            sortedByIdxDesc(ts, side).forEach(t -> {
                CardData card = fieldCardAt(ctx, t);
                if (card != null) putOnOwnersDeck(ctx, t, !ctx.askTopOrBottom(card.name()));
            });
    }

    /** The card on the field at {@code t}, whichever row that is; {@code null} for a Break Zone slot. */
    static CardData fieldCardAt(GameContext ctx, ForwardTarget t) {
        return switch (t.zone()) {
            case FORWARD         -> t.isP1() ? ctx.p1Forward(t.idx()) : ctx.p2Forward(t.idx());
            case BACKUP, MONSTER -> ctx.targetCard(t);
            default              -> null;
        };
    }

    /** Whether {@code t} is a Forward now: a card in the Forward row, or a Monster or Backup acting as one. */
    static boolean isForwardAt(GameContext ctx, ForwardTarget t) {
        return t.zone() == ForwardTarget.CardZone.FORWARD || ctx.isForwardNow(fieldCardAt(ctx, t));
    }

    /** The Monster or Backup acting as a Forward at {@code t}, as it stands in combat; {@code null} when there is none. */
    static GameContext.ActingForward actingForwardAt(GameContext ctx, ForwardTarget t) {
        for (GameContext.ActingForward af : ctx.actingForwards(t.isP1()))
            if (af.slot().equals(t)) return af;
        return null;
    }

    /** Deals {@code amount} damage to {@code t}, bypassing reduction effects when {@code unreduced}. */
    static void damageTargetMaybeUnreduced(GameContext ctx, ForwardTarget t, int amount, boolean unreduced) {
        if (unreduced) ctx.damageTargetUnreduced(t, amount);
        else           ctx.damageTarget(t, amount);
    }

    /**
     * Splits {@code damage} evenly across {@code count} targets, rounding each target's share
     * up to the nearest 1000 (per official card rulings, e.g. "divide 12000 damage equally...
     * round up to the nearest 1000") — the total dealt may exceed {@code damage} when it doesn't
     * divide evenly.
     */
    static int roundUpToThousand(int damage, int count) {
        if (count <= 0) return 0;
        return ((damage + count * 1000 - 1) / (count * 1000)) * 1000;
    }

    /**
     * Joins {@code parts} the way the log writes a list of cards: {@code "X"}, {@code "X and Y"},
     * {@code "X, Y, and Z"} — serial comma from three items up, nothing at all for none.
     */
    static String joinOxford(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                if (parts.size() == 2)            sb.append(" and ");
                else if (i == parts.size() - 1)   sb.append(", and ");
                else                              sb.append(", ");
            }
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    /** Builds a log suffix like " — Gain +1000 power, Haste, and First Strike until end of turn". */
    static String boostLogSuffix(int amount, EnumSet<CardData.Trait> traits) {
        List<String> parts = new ArrayList<>();
        if (amount != 0)                                  parts.add("+" + amount + " power");
        if (traits.contains(CardData.Trait.HASTE))        parts.add("Haste");
        if (traits.contains(CardData.Trait.FIRST_STRIKE)) parts.add("First Strike");
        if (traits.contains(CardData.Trait.BRAVE))        parts.add("Brave");
        return " — Gain " + joinOxford(parts) + " until end of turn";
    }

    /**
     * Replaces literal periods in {@code source}'s name with the middle-dot character (·) so that
     * lazy regex quantifiers inside CHOOSE_CHARACTER_PATTERN do not mistake a mid-name period-space
     * sequence (e.g. "Dr. Mog") for the sentence delimiter ". ".  Restore with
     * {@link #restorePeriodInName}.
     */
    /**
     * True when a {@link ActionResolverPatterns#FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH} match asks
     * to count a card state on the ability user's own side.
     *
     * <p>{@link GameContext} exposes a state-filtered count for the opponent's field only
     * ({@code countOppFieldCardsWithCondition}), so reading such a match on the self side would
     * drop the adjective and count every card of the type instead. No printing needs it, so the
     * two handlers skip the branch rather than the surface growing a self-side twin.
     */
    static boolean reduceForEachSelfState(Matcher m) {
        boolean untilPrefix = m.group("amount") != null;
        String  state = untilPrefix ? m.group("state") : m.group("state2");
        boolean opp   = (untilPrefix ? m.group("opp") : m.group("opp2")) != null;
        return state != null && !opp;
    }

    /**
     * Counts the "for each …" source of a per-unit power followup on the requested side. The
     * element filter and the state filter never co-occur in print, which is why the opponent
     * branch picks one call or the other rather than combining them.
     */
    static int countForEachPowerSource(GameContext ctx, boolean opp, String state, String element,
            boolean inclFwd, boolean inclBkp, boolean inclMon) {
        if (!opp) return ctx.countSelfFieldCards(inclFwd, inclBkp, inclMon, null, null, null, element);
        return state != null
                ? ctx.countOppFieldCardsWithCondition(inclFwd, inclBkp, inclMon, state.toLowerCase(Locale.ROOT))
                : ctx.countOppFieldCards(inclFwd, inclBkp, inclMon, null, null, null, element);
    }

    /**
     * What a {@link ActionResolverPatterns#FOLLOWUP_POWER_REDUCE_UNTIL_FOR_EACH_COUNT} match counts,
     * read as it resolves; {@code null} for Counters on a card other than {@code source}, or with no
     * source to compare against, which this does not read. Counters are read as last known: the
     * holder may have paid for the ability by leaving the field (14-083C Fachan).
     */
    static java.util.function.ToIntFunction<GameContext> reduceForEachCount(Matcher m, CardData source) {
        String either = m.group("eitherType"), diff = m.group("diffType");
        if (either != null || diff != null) {
            String type = (either != null ? either : diff).toLowerCase(Locale.ROOT);
            boolean fwd = type.startsWith("forward") || type.startsWith("character");
            boolean bkp = type.startsWith("backup")  || type.startsWith("character");
            boolean mon = type.startsWith("monster") || type.startsWith("character");
            if (diff != null) return ctx -> ctx.selfDistinctElementCount(fwd, bkp, mon);
            return ctx -> ctx.countP1FieldCards(fwd, bkp, mon, null, null, null, null)
                    + ctx.countP2FieldCards(fwd, bkp, mon, null, null, null, null);
        }
        if (m.group("selfDmg") != null) return GameContext::selfDamageCount;
        if (m.group("crystal") != null) return GameContext::crystalCount;
        if (m.group("jobOr") != null) {
            String job = m.group("jobOr").trim(), name = m.group("nameOr").trim();
            // The field count ANDs Job and name, so the union is job + name - both.
            return ctx -> ctx.countSelfFieldCards(true, true, true, job, null)
                    + ctx.countSelfFieldCards(true, true, true, null, name)
                    - ctx.countSelfFieldCards(true, true, true, job, name);
        }
        if (m.group("job") != null || m.group("category") != null) {
            String job = m.group("job") != null ? m.group("job").trim() : null;
            // "Job X or Job Y" leaves the lazy Job holding "X or Job Y", a Job nobody has.
            if (job != null && job.matches("(?i).*\\b(?:or|Job|Card\\s+Name)\\b.*")) return null;
            String category = m.group("category");
            String typeGroup = job != null ? m.group("jobType") : m.group("catType");
            // No type noun leaves the Job carrying the filter alone, over every card type.
            String type = typeGroup != null ? typeGroup.toLowerCase(Locale.ROOT) : "character";
            boolean fwd = type.startsWith("forward") || type.startsWith("character");
            boolean bkp = type.startsWith("backup")  || type.startsWith("character");
            boolean mon = type.startsWith("monster") || type.startsWith("character");
            return ctx -> ctx.countSelfFieldCards(fwd, bkp, mon, job, null, category, null);
        }
        if (source == null || !m.group("holder").trim().equalsIgnoreCase(source.name())) return null;
        String counter = m.group("counter").trim();
        return ctx -> ctx.lastKnownCounters(source, counter);
    }

    static String escapePeriodInName(String text, CardData source) {
        if (source == null || !source.name().contains(".")) return text;
        return text.replace(source.name(), source.name().replace('.', '·'));
    }

    /** Inverse of {@link #escapePeriodInName}: restores middle-dots back to periods. */
    static String restorePeriodInName(String text, CardData source) {
        if (source == null || !source.name().contains(".")) return text;
        return text.replace(source.name().replace('.', '·'), source.name());
    }

    /** The card a {@link #CHOOSE_CHARACTER_PATTERN} match excludes by name, printed ahead of the zone or behind it. */
    static String chosenExcludeName(Matcher choose) {
        return choose.group("excludename") != null ? choose.group("excludename") : choose.group("excludename2");
    }

    /**
     * The Elements a {@link #CHOOSE_CHARACTER_PATTERN} match excludes through its name slot, or
     * {@code null} when that slot names a card. "Other than Light or Dark" (Refia 26-129R, Meia
     * 11-101H, Lenna 3-144L, Golbez 17-140S) reaches the {@code excludename} group, where read as a
     * name it matches no card and excludes nothing. The slot names a card when it is printed
     * "other than Card Name X", or when it is the source's own name: PR-110 Lightning's "other than
     * Lightning" is the card, not the Element.
     */
    static String excludedElementsOnly(Matcher choose, CardData source) {
        String named = choose.group("excludename");
        if (named == null) return null;
        named = named.trim();
        if (!ELEMENTS_ONLY_EXCLUSION.matcher(named).matches()) return null;
        if (source != null && source.name().equalsIgnoreCase(named)) return null;
        String before = choose.group().substring(0, choose.start("excludename") - choose.start());
        return CARD_NAME_ENDING.matcher(before).find() ? null : named;
    }

    /**
     * Removes any trailing/embedded restriction-only sentences already captured as boolean flags
     * (once-per-turn, main-phase-only, your-turn-only, while-attacking, etc.) from {@code text},
     * then strips leftover leading/trailing punctuation.  Returns an empty string if nothing
     * remains after stripping.
     */
    static String stripRestrictionSentences(String text) {
        if (text == null || text.isBlank()) return "";
        String s = text;
        s = CardData.ONCE_PER_TURN_PATTERN               .matcher(s).replaceAll("").trim();
        // Strip the combined "during your Main Phase and if X is in the Break Zone" form before
        // MAIN_PHASE_ONLY_PATTERN so the whole sentence is removed as a unit rather than leaving
        // "and if X is in the Break Zone." as an unparsed secondary fragment.
        s = CardData.OWN_BZ_NAME_REQUIRED_RESTRICTION  .matcher(s).replaceAll("").trim();
        // Same for the "during your turn and if X is in the Break Zone" combined form (Chaos),
        // which must go before YOUR_TURN_ONLY_PATTERN for the same reason.
        s = CardData.YOUR_TURN_AND_BZ_RESTRICTION      .matcher(s).replaceAll("").trim();
        s = CardData.MAIN_PHASE_ONLY_PATTERN              .matcher(s).replaceAll("").trim();
        // Captured as a ControlCondition on the ability, so it must not be left in the effect text
        // — 23-053R Meteion's trailing draw is stranded behind it otherwise.
        s = CardData.CONTROL_IF_NEITHER_PLAYER_PATTERN    .matcher(s).replaceAll("").trim();
        s = CardData.YOUR_TURN_AND_CONTROL_IF_PATTERN    .matcher(s).replaceAll("").trim();
        // Strip "during your turn and if X is in your hand" before YOUR_TURN_ONLY_PATTERN so the
        // whole sentence is removed as a unit rather than leaving "and if X is in your hand." as a fragment.
        s = CardData.WHILE_CARD_IN_HAND_PATTERN           .matcher(s).replaceAll("").trim();
        s = CardData.YOUR_TURN_ONLY_PATTERN               .matcher(s).replaceAll("").trim();
        s = CardData.OPP_TURN_ONLY_PATTERN                .matcher(s).replaceAll("").trim();
        s = CardData.OPP_NO_CARDS_IN_HAND_RESTRICTION     .matcher(s).replaceAll("").trim();
        s = CardData.WHILE_PARTY_ATTACKING_PATTERN.matcher(s).replaceAll("").trim();
        s = CardData.WHILE_CARD_ATTACKING_PATTERN .matcher(s).replaceAll("").trim();
        s = CardData.WHILE_CARD_BLOCKING_PATTERN  .matcher(s).replaceAll("").trim();
        s = CardData.WHILE_CARD_IN_HAND_PATTERN   .matcher(s).replaceAll("").trim();
        s = CardData.SOURCE_IN_BATTLE_PATTERN     .matcher(s).replaceAll("").trim();
        s = CardData.OPP_DISCARD_THIS_TURN_PATTERN .matcher(s).replaceAll("").trim();
        s = CardData.CAST_SUMMON_THIS_TURN_PATTERN .matcher(s).replaceAll("").trim();
        s = CardData.OWN_DAMAGE_THRESHOLD_RESTRICTION.matcher(s).replaceAll("").trim();
        s = CardData.SELF_POWER_AT_LEAST_RESTRICTION .matcher(s).replaceAll("").trim();
        s = CardData.NAMED_CARD_TOOK_DAMAGE_THIS_TURN_RESTRICTION.matcher(s).replaceAll("").trim();
        s = CardData.SELF_RECEIVED_DAMAGE_THIS_TURN_RESTRICTION   .matcher(s).replaceAll("").trim();
        s = CardData.FORWARD_PUT_TO_BZ_THIS_TURN_RESTRICTION      .matcher(s).replaceAll("").trim();
        s = CardData.JOB_PUT_TO_BZ_THIS_TURN_RESTRICTION          .matcher(s).replaceAll("").trim();
        s = CardData.ELEMENT_FORWARD_ENTERED_THIS_TURN_PATTERN.matcher(s).replaceAll("").trim();
        s = CardData.COUNTER_MINIMUM_RESTRICTION              .matcher(s).replaceAll("").trim();
        s = CardData.OPP_HAND_AT_MOST_RESTRICTION             .matcher(s).replaceAll("").trim();
        s = CardData.SELF_NO_CARDS_IN_HAND_RESTRICTION        .matcher(s).replaceAll("").trim();
        s = CardData.CP_BACKUP_ONLY_ABILITY                   .matcher(s).replaceAll("").trim();
        s = CardData.CP_ELEMENTS_ONLY_ABILITY                 .matcher(s).replaceAll("").trim();
        s = CardData.CONTROL_IF_PATTERN                    .matcher(s).replaceAll("").trim();
        s = CardData.CONTROL_IF_NOT_ANY_PATTERN            .matcher(s).replaceAll("").trim();
        s = CardData.OPPONENT_CONTROLS_N_OR_MORE_PATTERN   .matcher(s).replaceAll("").trim();
        s = CardData.COUNTER_ZERO_RESTRICTION              .matcher(s).replaceAll("").trim();
        s = CardData.EACH_PLAYER_CAN_USE_PATTERN           .matcher(s).replaceAll("").trim();
        // Boilerplate divide-damage rounding clarification — restates a fixed game rule
        // (damage is always allocated in increments of 1000), carries no extra info to describe.
        // The note sits inside the sentence, before its period; the period stays, or the sentence
        // after it merges into this one — 29-103H Setzer's Break Zone removal read as part of the
        // damage.
        s = DAMAGE_INCREMENT_CLARIFICATION_SPACED.matcher(s)
                .replaceAll(r -> r.group().endsWith(".") ? "." : "").trim();
        // Strip leftover leading/trailing ", and" / "," / "." artifacts
        s = s.replaceAll("^[,.;\\s]+|[,.;\\s]+$", "").trim();
        return s;
    }

    static String traitNamesOnly(EnumSet<CardData.Trait> traits) {
        List<String> names = new ArrayList<>();
        if (traits.contains(CardData.Trait.HASTE))        names.add("Haste");
        if (traits.contains(CardData.Trait.FIRST_STRIKE)) names.add("First Strike");
        if (traits.contains(CardData.Trait.BRAVE))        names.add("Brave");
        return switch (names.size()) {
            case 0  -> "";
            case 1  -> names.get(0);
            case 2  -> names.get(0) + " and " + names.get(1);
            default -> names.get(0) + ", " + names.get(1) + ", and " + names.get(2);
        };
    }

    /** Parses a traits string (e.g. {@code ", Haste, and First Strike"}) into a set of traits. */
    static EnumSet<CardData.Trait> parseTraits(String traitStr) {
        EnumSet<CardData.Trait> traits = EnumSet.noneOf(CardData.Trait.class);
        if (traitStr == null || traitStr.isEmpty()) return traits;
        String s = traitStr.toLowerCase();
        if (s.contains("haste"))         traits.add(CardData.Trait.HASTE);
        if (s.contains("first strike"))  traits.add(CardData.Trait.FIRST_STRIKE);
        if (s.contains("brave"))         traits.add(CardData.Trait.BRAVE);
        return traits;
    }

    /**
     * Builds a log suffix like " — Lose 1000 power, Haste, and First Strike until end of turn".
     * Power and traits are listed in order; either may be absent.
     */
    static String reduceLogSuffix(int amount, EnumSet<CardData.Trait> traits) {
        List<String> parts = new ArrayList<>();
        if (amount > 0) parts.add(amount + " power");
        if (traits.contains(CardData.Trait.HASTE))        parts.add("Haste");
        if (traits.contains(CardData.Trait.FIRST_STRIKE)) parts.add("First Strike");
        if (traits.contains(CardData.Trait.BRAVE))        parts.add("Brave");
        StringBuilder sb = new StringBuilder(" — Lose ");
        if (parts.size() == 1) {
            sb.append(parts.get(0));
        } else if (parts.size() == 2) {
            sb.append(parts.get(0)).append(" and ").append(parts.get(1));
        } else if (parts.size() >= 3) {
            for (int i = 0; i < parts.size() - 1; i++) sb.append(parts.get(i)).append(", ");
            sb.append("and ").append(parts.get(parts.size() - 1));
        }
        return sb.append(" until end of turn").toString();
    }

    // ---- Granted field abilities (self "gains \"…\" until the end of the turn") --------------------

    /**
     * Routes a quoted field-ability text (the contents of {@code "…"} in a "gains" grant) to the
     * primitive that applies it to {@code source} until end of turn. Returns {@code null} when the
     * quoted ability isn't a supported self-grant (letting other parsers try). The subject named
     * inside the quotes must be the source card.
     */
    /**
     * The ability quoted in an "it gains "…" until the end of the turn" followup, or {@code null}
     * when {@code m} is not one.
     *
     * <p>Answers null for a match carrying neither the leading nor the trailing "until the end of
     * the turn". That is a <em>permanent</em> grant, a different effect with parsers of its own;
     * the shared pattern admits it only so one regex can cover the two printed word orders, and
     * every reader has to rule it out here rather than resolve it as a turn-scoped grant.
     *
     * <p>Also picks whichever of the two quote marks the printing used — see
     * {@link ActionResolverPatterns#FOLLOWUP_GAINS_QUOTED_ABILITY_UNTIL_EOT} for why a card may
     * have had to nest the grant in apostrophes.
     */
    static String quotedGrantUntilEot(Matcher m) {
        if (m.group("pre") == null && m.group("post") == null) return null;
        String quoted = m.group("granted") != null ? m.group("granted") : m.group("gq");
        return quoted == null ? null : QUOTED_SAME_TURN_CHOSEN_DEALT_IT_DAMAGE.matcher(quoted.trim())
                .replaceFirst("When ${subject} damaged by this Forward is put from the field into the Break Zone on the same turn, ");
    }

    /**
     * The {@code {costVal, isMore}} of a quoted "This Forward cannot be blocked by a Forward of
     * cost N or more/less." being granted to a card some effect has just chosen, or {@code null}
     * for any other quotation.
     *
     * <p>The subject has to be the impersonal "this Forward": the grant lands on whatever was
     * chosen, so a quotation naming a particular card is about that card and not about this one.
     * A self-named printing of the same sentence is {@code grantedSelfFieldAbilityEffect}'s.
     */
    static int[] grantedThisForwardCannotBeBlockedByCost(String quoted) {
        Matcher m = GRANTED_CANNOT_BE_BLOCKED_BY_COST.matcher(quoted);
        if (!m.matches() || !m.group("subj").trim().equalsIgnoreCase("This Forward")) return null;
        // Tested for "less", not for "more": the comparator is optional and an absent one means
        // "or more", the same default the printed reader applies.
        return new int[]{Integer.parseInt(m.group("cost")),
                         "less".equalsIgnoreCase(m.group("cmp")) ? 0 : 1};
    }

    /**
     * Whether the back-reference in "…a power greater than {@code ref}" points at {@code name}
     * itself, the one reading that makes the restriction relative to its own carrier.
     *
     * <p>The same test {@code CardData.parseCannotBeBlockedByHigherPower} applies to the printed
     * sentence, widened only by the two impersonal pronouns a granted clause can carry. A sentence
     * measuring against some other card's power is a different restriction and is declined.
     */
    private static boolean higherPowerRefIsSelf(String ref, String name) {
        return ref.equalsIgnoreCase("his") || ref.equalsIgnoreCase("hers")
                || ref.equalsIgnoreCase("its") || ref.equalsIgnoreCase("theirs")
                || ref.equalsIgnoreCase(name + "'s");
    }

    /** The permitted attack count from a matched {@link ActionResolverPatterns#GRANTED_CAN_ATTACK_TWICE}. */
    private static int grantedAttackCount(Matcher m) {
        return m.group("count") != null ? Integer.parseInt(m.group("count")) : 2;
    }

    static Consumer<GameContext> grantedSelfFieldAbilityEffect(String quoted, CardData source) {
        if (source == null) return null;
        Matcher at = GRANTED_CAN_ATTACK_TWICE.matcher(quoted);
        if (at.matches() && at.group("subj").trim().equalsIgnoreCase(source.name())) {
            int max = grantedAttackCount(at);
            return ctx -> ctx.grantMaxAttacksUntilEndOfTurn(source, max);
        }
        Matcher once = ATTACK_ONCE_MORE.matcher(quoted);
        if (once.matches() && once.group("name").trim().equalsIgnoreCase(source.name()))
            return ctx -> ctx.grantAttackOnceMore(source.name());
        if (quoted.equalsIgnoreCase(source.name() + " cannot be blocked."))
            return ctx -> ctx.setSourceForwardCannotBeBlocked(source);
        Matcher nb = GRANTED_CANNOT_BE_BLOCKED_BY_COST.matcher(quoted);
        if (nb.matches() && nb.group("subj").trim().equalsIgnoreCase(source.name())) {
            int cost = Integer.parseInt(nb.group("cost"));
            boolean more = !"less".equalsIgnoreCase(nb.group("cmp"));   // absent = "or more"
            return ctx -> ctx.grantSelfCannotBeBlockedByCost(source, cost, more);
        }
        // Both are anchored on their own noun, so the order between them is free; kept adjacent
        // because the two sentences read alike and a reader looking for one will find the other.
        Matcher np = GRANTED_CANNOT_BE_BLOCKED_BY_POWER.matcher(quoted);
        if (np.matches() && np.group("subj").trim().equalsIgnoreCase(source.name())) {
            int power = Integer.parseInt(np.group("power"));
            boolean more = !"less".equalsIgnoreCase(np.group("cmp"));   // default "or more"
            return ctx -> ctx.grantSelfCannotBeBlockedByPower(source, power, more);
        }
        // The relative twin of the two above, whose threshold is the attacker's own power rather
        // than a number in the sentence. Read after both: those two are anchored on "of cost N" and
        // "of power N", which this wording carries neither of, so the order is for the reader.
        // The back-reference has to name the card, exactly as the printed reader requires — a
        // sentence measuring against some other card's power is a different restriction.
        Matcher hp = GRANTED_CANNOT_BE_BLOCKED_BY_HIGHER_POWER.matcher(quoted);
        if (hp.matches() && hp.group("subj").trim().equalsIgnoreCase(source.name())
                && higherPowerRefIsSelf(hp.group("ref").trim(), source.name()))
            return ctx -> ctx.grantSelfCannotBeBlockedByHigherPower(source);
        // Must follow GRANTED_CANNOT_BE_BLOCKED_BY_COST: both are anchored, but a "cannot be
        // blocked by …" text would only reach here on a wording that one does not cover, and
        // "cannot block" must not claim it.
        Matcher cb = GRANTED_CANNOT_BLOCK.matcher(quoted);
        if (cb.matches() && cb.group("subj").trim().equalsIgnoreCase(source.name()))
            return ctx -> ctx.grantSelfCannotBlockUntilEndOfTurn(source);
        // "[Self] cannot become dull by your opponent's Summons or abilities." — 11-075C Biran.
        Matcher undulled = STANDALONE_NAMED_CANNOT_BECOME_DULL_OPP.matcher(quoted);
        if (undulled.matches() && undulled.group("name").trim().equalsIgnoreCase(source.name()))
            return ctx -> ctx.boostSourceForward(source, 0, EnumSet.of(CardData.Trait.CANNOT_BE_DULLED_BY_OPP));
        if (exBurstSuppressionMaxCost(quoted, source.name()) != null)
            return ctx -> ctx.grantSelfExBurstSuppression(source);
        // "If [Self] deals damage to a Forward or your opponent, double the damage instead."
        // (Caius 18-108H). Granted verbatim — the damage paths already recognise this wording on a
        // printed field ability, and read granted ones through the same effective-abilities view.
        Matcher dd = AutoAbilityTriggers.FA_OUTGOING_DAMAGE_DOUBLER.matcher(quoted);
        if (dd.matches() && dd.group("card").trim().equalsIgnoreCase(source.name())) {
            final String granted = quoted;
            return ctx -> ctx.grantSelfFieldAbilityUntilEndOfTurn(source, granted);
        }
        // "If [Self] deals damage to your opponent, the damage becomes N instead."
        // (Ramada 17-125R, Cecil 15-073H, Fang 19-131S) — granted verbatim, same as the doubler.
        Matcher setTo = AutoAbilityTriggers.FA_OUTGOING_DAMAGE_TO_OPPONENT_SETS_TO.matcher(quoted);
        if (setTo.matches() && setTo.group("card").trim().equalsIgnoreCase(source.name())) {
            final String granted = quoted;
            return ctx -> ctx.grantSelfFieldAbilityUntilEndOfTurn(source, granted);
        }
        // The incoming-damage counterpart: "If [Self] is dealt damage <clause>, <modifier> instead."
        // Sarah (MOBIUS) 16-115H grants herself the "less than her power → 0" form, which several
        // other cards print outright (Y'shtola 12-119L, Barret 14-121L, Aymeric 6-106H). Granted
        // verbatim, and DamageResolver reads it off the effective view exactly as a printed one.
        // Checked last of the damage clauses: this pattern is the broad one of the family.
        Matcher inc = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(quoted);
        if (inc.matches() && inc.group("card").trim().equalsIgnoreCase(source.name())) {
            final String granted = quoted;
            return ctx -> ctx.grantSelfFieldAbilityUntilEndOfTurn(source, granted);
        }
        // The field-wide spelling of the same shield: "If a [Category X] Forward you control
        // [other than Self] is dealt damage, reduce the damage by N instead." — Kimahri 24-093R
        // hands himself the unfiltered version of his own printed Category X ability for the turn.
        //
        // No name check, unlike the two clauses above: this sentence's subject is the protected
        // Forwards rather than the carrier, and the side it covers is fixed by "you control" —
        // DamageResolver only reads a protector on the damaged card's own side. Granted verbatim,
        // so the printed and granted copies go through one reader.
        Matcher fieldInc = AutoAbilityTriggers.FA_FIELD_DAMAGE_MODIFIER.matcher(quoted.trim());
        if (fieldInc.matches()) {
            final String granted = quoted;
            return ctx -> ctx.grantSelfFieldAbilityUntilEndOfTurn(source, granted);
        }
        // "[Self] cannot be chosen by Summons or abilities." — Flowering Cactoid 28-068R, handed to
        // itself for the turn along with a Forward body. Not granted as field-ability text: the
        // targeting rules read dedicated sets rather than scanning abilities, which is the same
        // reason permanentGrantForSelfClause routes Young Excenmille 23-100L to a shield primitive.
        //
        // No player is named, so it is the symmetric shield rather than the opponent-scoped one —
        // the same one 2-065L Balthier's Fires of War seeds. Checked after the damage clauses and
        // anchored end to end, so neither the opponent-scoped sentence nor a qualified wording
        // ("…that share its Element") can reach it.
        Matcher cbcAny = FA_SELF_CANNOT_BE_CHOSEN_BY_ANY.matcher(quoted.trim());
        if (cbcAny.matches() && cbcAny.group("name").trim().equalsIgnoreCase(source.name())
                && cbcAny.group("scope").toLowerCase(Locale.ROOT).contains("summon")
                && cbcAny.group("scope").toLowerCase(Locale.ROOT).contains("abilit"))
            return ctx -> {
                ctx.logEntry(source.name() + " cannot be chosen by any Summon or ability this turn");
                ctx.shieldSelfCannotBeChosenByAnySummonOrAbility(source);
            };
        // A trigger-bearing clause, granted whole for the turn — Tonberry 19-097C's "When Tonberry
        // deals damage to a Forward, break it." and both of The Mandragoras 25-048R's. The
        // turn-scoped mirror of permanentGrantForClause's arm, and gated the same way:
        // parseAutoAbilities is the authority on whether the sentence is an auto ability at all.
        //
        // Read last of everything here, because it is the broad arm — every anchored clause above
        // is a specific sentence this one must not reach first. The grant declines if the text
        // yields no ability, so an unreadable clause falls through rather than resolving as a
        // no-op the description would then claim.
        if (!CardData.parseAutoAbilities(quoted).isEmpty()) {
            final String granted = quoted;
            return ctx -> ctx.grantSelfAutoAbilityUntilEndOfTurn(source, granted);
        }
        return null;
    }

    /**
     * Returns the highest card cost whose EX Burst {@code text} suppresses when the damage is
     * credited to {@code sourceName}, or {@code null} when {@code text} is not a source-scoped
     * EX Burst suppression naming that card.  {@link Integer#MAX_VALUE} means "any cost".
     */
    static Integer exBurstSuppressionMaxCost(String text, String sourceName) {
        if (text == null || sourceName == null) return null;
        Matcher m = EX_BURST_SUPPRESSION_BY_SOURCE.matcher(text.trim());
        if (!m.matches()) return null;
        String subj = m.group("subj1") != null ? m.group("subj1") : m.group("subj2");
        if (subj == null || !subj.trim().equalsIgnoreCase(sourceName)) return null;
        String cost = m.group("cost1") != null ? m.group("cost1") : m.group("cost2");
        return cost == null ? Integer.MAX_VALUE : Integer.valueOf(cost);
    }

    /**
     * Builds the permanent counterpart of {@link #grantedSelfFieldAbilityEffect} for one quoted
     * clause, or {@code null} when the clause is not a grant this engine can apply.
     *
     * <p>A clause is either a complete "When … , …" auto ability — granted by parsing it exactly as
     * the card's own text is parsed — or the "can attack twice in the same turn" permission.
     */
    static Consumer<GameContext> permanentGrantForClause(String quoted, CardData source) {
        Matcher at = GRANTED_CAN_ATTACK_TWICE.matcher(quoted);
        if (at.matches() && at.group("subj").trim().equalsIgnoreCase(source.name())) {
            int max = grantedAttackCount(at);
            return ctx -> ctx.grantMaxAttacksPermanently(source, max);
        }
        // A trigger-bearing clause is granted whole; parseAutoAbilities is the authority on whether
        // it is one, so an unrecognised sentence declines here rather than being silently dropped.
        if (CardData.parseAutoAbilities(quoted).isEmpty()) return null;
        final String granted = quoted;
        return ctx -> ctx.grantSelfAutoAbilityPermanently(source, granted);
    }

    /**
     * The permanent counterpart of {@link #grantedSelfFieldAbilityEffect}: a quoted clause a card
     * hands <em>itself</em> for good, rather than for the turn.
     *
     * <p>Delegates to {@link #permanentGrantForClause} first, so the trigger-bearing and
     * attack-permission clauses keep the one implementation, then adds the field-ability texts
     * whose enforcement reads {@link MainWindow#effectiveFieldAbilities} — those can be granted
     * verbatim and are recognised on a granted copy exactly as on a printed one.
     *
     * <p>Returns {@code null} for anything else <em>on purpose</em>. A clause like Roche 29-076H's
     * "must attack once per turn if possible" has no field-ability reader at all — the must-attack
     * rule is driven off an index set filled by the choose chain — so granting it verbatim would
     * be silently inert, and declining leaves the ability visibly unparsed instead.
     */
    static Consumer<GameContext> permanentGrantForSelfClause(String quoted, CardData source) {
        if (source == null) return null;
        Consumer<GameContext> shared = permanentGrantForClause(quoted, source);
        if (shared != null) return shared;

        // "If [Self] deals damage to your opponent, the damage becomes N instead." (Hyoh 16-097H)
        // — read back by DamageResolver.outgoingDamageToOpponentOverride off the effective view.
        Matcher setTo = AutoAbilityTriggers.FA_OUTGOING_DAMAGE_TO_OPPONENT_SETS_TO.matcher(quoted);
        if (setTo.matches() && setTo.group("card").trim().equalsIgnoreCase(source.name())) {
            final String granted = quoted;
            return ctx -> ctx.grantSelfFieldAbilityPermanently(source, granted);
        }
        // The doubler sibling, for the same reason — kept in step with the end-of-turn version.
        Matcher dd = AutoAbilityTriggers.FA_OUTGOING_DAMAGE_DOUBLER.matcher(quoted);
        if (dd.matches() && dd.group("card").trim().equalsIgnoreCase(source.name())) {
            final String granted = quoted;
            return ctx -> ctx.grantSelfFieldAbilityPermanently(source, granted);
        }
        // The incoming-damage counterpart: "If [Self] is dealt damage <clause>, <modifier> instead."
        // Ifrit (XVI) 29-001R / 26-003R is handed the "less than his own power → 0" form by his
        // priming payoff, the permanent twin of the grant Sarah (MOBIUS) 16-115H makes for the turn.
        // Granted verbatim, and DamageResolver reads it off the effective view exactly as a printed
        // one. Checked last of the damage clauses: this pattern is the broad one of the family.
        Matcher inc = AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(quoted);
        if (inc.matches() && inc.group("card").trim().equalsIgnoreCase(source.name())) {
            final String granted = quoted;
            return ctx -> ctx.grantSelfFieldAbilityPermanently(source, granted);
        }
        // "[Self] cannot be chosen by your opponent's Summons/abilities." (Young Excenmille
        // 23-100L). Not granted as field-ability text: the targeting rules read dedicated sets
        // rather than scanning abilities, so this routes to the permanent shield primitive.
        Matcher cbc = STANDALONE_NAMED_CANNOT_BE_CHOSEN.matcher(quoted);
        if (cbc.matches() && cbc.group("name").trim().equalsIgnoreCase(source.name())) {
            String scope = cbc.group("scope").toLowerCase(Locale.ROOT);
            boolean bySummons   = scope.contains("summon");
            boolean byAbilities = scope.contains("abilit");
            return ctx -> ctx.shieldSelfCannotBeChosenPermanently(source, bySummons, byAbilities);
        }
        // Its cost-capped form (Adel (VIII) 27-074H), on the same footing.
        Matcher cheap = NAMED_CANNOT_BE_CHOSEN_BY_CHEAP_CHARACTER_ABILITIES.matcher(quoted);
        if (cheap.matches() && cheap.group("name").trim().equalsIgnoreCase(source.name())) {
            int maxCost = Integer.parseInt(cheap.group("cost"));
            return ctx -> ctx.shieldSelfCannotBeChosenByCheapCharacterAbilitiesPermanently(source, maxCost);
        }
        // "[Self] must attack once per turn if possible." (Roche 29-076H) — likewise a rules
        // compulsion rather than a readable field ability.
        Matcher ma = GRANTED_MUST_ATTACK_ONCE_PER_TURN.matcher(quoted);
        if (ma.matches() && ma.group("subj").trim().equalsIgnoreCase(source.name()))
            return ctx -> ctx.grantSelfMustAttackOncePerTurnPermanently(source);
        return null;
    }

    /**
     * Parses "Your opponent gains control of [CardName]." — permanently transfers the source
     * card itself to its controller's opponent.
     */
    /**
     * Parses "You may give control of [Self] to your opponent." — Leslie 16-084R.
     *
     * <p>The optional form of {@link #tryParseOpponentGainsControlOfSource}, and self-named the
     * same way: the card offers itself, so a text naming another card is not this.
     */
    private static Consumer<GameContext> tryParseMayGiveSourceControlToOpponent(String text, CardData source) {
        if (source == null) return null;
        Matcher m = MAY_GIVE_SOURCE_CONTROL_TO_OPPONENT.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            if (!ctx.promptYouMay("Give control of " + source.name() + " to your opponent?")) {
                ctx.logEntry(source.name() + " — control not given");
                return;
            }
            ctx.giveSourceControlToOpponent(source);
        };
    }

    private static Consumer<GameContext> tryParseOpponentGainsControlOfSource(String text, CardData source) {
        if (source == null) return null;
        Matcher m = STANDALONE_OPPONENT_GAINS_CONTROL.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            ctx.logEntry(source.name() + " — control given to opponent");
            ctx.giveSourceControlToOpponent(source);
        };
    }

    /**
     * Returns {@code true} if {@code text} is the Doublecast free-Summons field effect.
     * Used by the AI to gate activation on actually having a Summon chain to exploit.
     */
    static boolean isDoublecastFreeSummonsEffect(String text) {
        return DOUBLECAST_FREE_SUMMONS_PATTERN.matcher(text.trim()).matches();
    }

    /**
     * What a modal Summon charges for taking every one of its options: {@code actions} — how many
     * the surcharge buys — and {@code crystals} — what it costs. Bahamut SIN 28-087H is the only
     * printing.
     */
    record SelectActionsSurcharge(int actions, int crystals) {}

    /**
     * The surcharge {@code text} rides on, or {@code null} when it carries none.
     *
     * <p>{@code cardName} is checked against the name the sentence prints: the clause names the
     * card whose cost goes up, and a text quoting some <em>other</em> card's rider is not this
     * card's price to pay.
     *
     * <p>A rider whose cost is not Crystals is turned down rather than read as free. Nothing else
     * prints one yet, and a silent zero would put a "pay nothing extra" item on the play menu.
     */
    static SelectActionsSurcharge selectActionsSurcharge(String text, String cardName) {
        if (text == null || cardName == null) return null;
        Matcher m = SELECT_FOLLOWING_ACTIONS_COST_INCREASE.matcher(text);
        if (!m.find()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(cardName.trim())) return null;
        String cost = m.group("cost");
        int crystals = (cost.length() - cost.replace("《C》", "").length()) / "《C》".length();
        if (crystals == 0) return null;
        return new SelectActionsSurcharge(Integer.parseInt(m.group("actions")), crystals);
    }

    private static Consumer<GameContext> tryParseEndOfNextTurnIfCardOnFieldOppLoses(String text) {
        Matcher m = END_OF_NEXT_TURN_IF_CARD_ON_FIELD_OPP_LOSES.matcher(text);
        if (!m.matches()) return null;
        String cardName = m.group("name").trim();
        return ctx -> {
            ctx.logEntry("Effect: Scheduled — at end of next turn, if " + cardName + " is on field, opponent loses");
            ctx.scheduleAtEndOfControllerNextTurn(innerCtx -> {
                if (innerCtx.isNamedCardOnField(cardName)) {
                    innerCtx.logEntry(cardName + " is on the field — opponent loses the game");
                    innerCtx.causeOpponentToLose();
                } else {
                    innerCtx.logEntry(cardName + " is NOT on the field — Sin condition not met");
                }
            });
        };
    }

    /**
     * "Your opponent loses the game." standing on its own — PR-150 The Scions of the Seventh Dawn,
     * whose Main Phase 1 trigger reaches this through the control gate counting its Job. The gate
     * and the trigger were both already here; this clause was the only unread part of the ability.
     *
     * <p>Anchored with {@code matches()}, and called after
     * {@link #tryParseEndOfNextTurnIfCardOnFieldOppLoses} — see
     * {@link ActionResolverPatterns#OPPONENT_LOSES_THE_GAME} for why reading this clause out of
     * the middle of Sin's scheduled, conditional version would be worse than not reading it.
     */
    private static Consumer<GameContext> tryParseOpponentLosesTheGame(String text) {
        if (text == null || !OPPONENT_LOSES_THE_GAME.matcher(text.trim()).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: opponent loses the game");
            ctx.causeOpponentToLose();
        };
    }

    /**
     * Tallies a run of 《…》 cost tokens into the {cp, crystals} pair plus a single element, the
     * shape {@link GameContext#mayPayCostToEffect} takes. Returns {@code null} for a run this
     * engine cannot price — an 《X》 variable, or more than one distinct element, neither of which
     * the payment primitive can express.
     */
    static Object[] tallyCostRun(String costs) {
        int cp = 0, crystals = 0;
        String element = null;
        Matcher t = COST_TOKEN.matcher(costs);
        while (t.find()) {
            String tok = t.group(1).trim();
            if (tok.equalsIgnoreCase("C"))      crystals++;
            else if (tok.matches("\\d+"))       cp += Integer.parseInt(tok);
            else if (tok.equalsIgnoreCase("X")) return null;
            else if (element == null)           element = tok;
            // 《Wind》《Wind》 — two of one element. Declined here on purpose: this tally feeds the
            // top-level "you may pay …" parser, which is dispatched ahead of the choose chain, and
            // admitting the run let it claim ten cards whose own followups read them better. The
            // repeated-element run 7-067L Galuf prints is read where it belongs, by
            // FOLLOWUP_YOU_MAY_PAY_ELEMENT_IF_DO_SO inside the choose followup chain.
            else if (element.equalsIgnoreCase(tok)) return null;
            else                                return null;      // mixed elements
        }
        // Elements and generic CP together (《Fire》《1》) would need a compound payment the
        // primitive does not model, so decline rather than under-charge.
        if (element != null && (cp > 0 || crystals > 0)) return null;
        if (crystals > 0 && cp > 0) return null;
        if (cp == 0 && crystals == 0 && element == null) return null;
        return new Object[]{ cp, element, crystals };
    }

    /**
     * Parses "X. When/If you do so, Y." into a sequence: resolve X, then Y only if X made progress
     * (see {@link GameContext#effectMadeProgress()}). After "When" Y goes on the Stack as its own
     * delayed auto ability ({@link GameContext#triggerWhenYouDoSo}); after "If" it is part of the
     * same effect and resolves straight away. Returns {@code null} if either half cannot be parsed,
     * so non-sequence text falls through to the regular matchers.
     */
    private static Consumer<GameContext> tryParseWhenYouDoSoSequence(String text, CardData source, int xValue) {
        Matcher m = WHEN_YOU_DO_SO_SEQUENCE.matcher(text);
        if (!m.find()) return null;
        // The granted clause's own sequence, not this text's: split there, 20-047H Jenova
        // Dreamweaver's promotion was read as the price and the quoted payoff ("deal 7000 damage to
        // all the Forwards opponent controls") ran as she was promoted, before she ever attacked.
        if (insideGrantedClause(m.group("primary"))) return null;
        // A bare "Freeze it." payoff is the Choose family's wording, pointing back at the Forward
        // the primary clause chose — 3-030L Kuja's "choose 1 Forward. You may pay 《Ice》. If you do
        // so, Freeze it.". Claiming the sequence here would split that sentence and resolve the
        // primary half alone, losing the pay gate that gives the freeze its price; declining leaves
        // the whole text to the Choose chain, which reads the full followup in one piece.
        //
        // Scoped to this one wording rather than to every bare target action. The trigger form of
        // these words (13-109R Hope, whose whole ability is "Freeze it.") is a single sentence and
        // never reaches this parser, while "break that Character" is resolved here and does mean the
        // preloaded card — 5-130R Tonberry breaks if this declines for it.
        if (FOLLOWUP_FREEZE_BARE.matcher(m.group("followup").trim()).matches()) return null;
        // "choose 1 Forward. You may discard 1 Summon from your hand. If you do so, dull it and
        // Freeze it." (7-040C Yunalesca) — the same reference past an offer of its own.
        if (CHOOSE_THEN_MAY_DISCARD.matcher(text.trim()).matches()) return null;
        // Declined for the same reason when the payoff names "the chosen" card: the choice is in
        // the primary, and resolving the halves apart loses it — 6-119C Chime's "return the chosen
        // Forward" was read as a card named "the chosen Forward". The Choose chain reads it whole.
        // "the Forward" with no "chosen" is the same reference: 2-051L Vaan's "activate the Forward"
        // was resolved alone as a card of that name, after a price the split had left unread.
        if (m.group("primary").trim().toLowerCase(Locale.ROOT).startsWith("choose ")
                && (CHOSEN_REFERENCE.matcher(m.group("followup")).find()
                    || CHOSEN_DEFINITE_REFERENCE.matcher(m.group("followup")).find())) return null;
        // A counted Break Zone removal here is the payoff's price, which is all N or nothing — read
        // in that form rather than as the removal parse() would give, which takes what there is.
        Consumer<GameContext> price    = tryParseBzRemovalPrice(m.group("primary"));
        // "Remove 1 Card Name [Self] in your Break Zone" takes another copy than this one: 9-056H
        // The Magus Sisters, put there by the trigger she pays it from, may not remove herself.
        if (price != null && source != null && namesOwnCardName(m.group("primary"), source)) {
            Consumer<GameContext> anyCopy = price;
            price = ctx -> {
                ctx.excludeFromBreakZoneChoices(source);
                try {
                    anyCopy.accept(ctx);
                } finally {
                    ctx.excludeFromBreakZoneChoices(null);
                }
            };
        }
        Consumer<GameContext> primary  = price != null ? price : parse(m.group("primary").trim(), source, xValue);
        String followupText = m.group("followup").trim();
        Consumer<GameContext> followup = parse(followupText, source, xValue);
        if (primary == null || followup == null) return null;
        boolean delayed = m.group("when") != null;
        // A discard whose payoff reads the discarded card (18-057C Kolka's "damage equal to the
        // discarded Forward's power") — the AI discards the card that makes it land.
        boolean keyedDiscard = m.group("primary").trim().toLowerCase(Locale.ROOT).startsWith("discard ")
                && followupText.toLowerCase(Locale.ROOT).contains("the discarded");
        return ctx -> {
            ctx.resetEffectProgress();
            if (keyedDiscard) ctx.planAiDiscard(text, source);
            ctx.adviseDoSoPayoff(followupText);
            try {
                primary.accept(ctx);
            } finally {
                ctx.adviseDoSoPayoff(null);
            }
            if (!ctx.effectMadeProgress()) return;
            if (delayed) ctx.triggerWhenYouDoSo(source, followupText, xValue, followup);
            else followup.accept(ctx);
        };
    }

    /**
     * Whether what follows {@code before} sits inside a clause the text grants in quotation marks:
     * {@code before} leaves one open. A "When you do so" there belongs to the granted ability.
     */
    private static boolean insideGrantedClause(String before) {
        return before.chars().filter(ch -> ch == '"').count() % 2 == 1;
    }

    /** Whether {@code text} names "Card Name [the source's own name]". */
    private static boolean namesOwnCardName(String text, CardData source) {
        return Pattern.compile("(?i)\\bCard\\s+Name\\s+" + Pattern.quote(source.name()) + "(?![A-Za-z])")
                .matcher(text).find();
    }

    /**
     * True when {@code text} is "X. When/If you do so, Y" with X a counted Break Zone removal that
     * {@code ctx}'s player cannot pay in full now — see {@link ActionResolverState#tryParseBzRemovalPrice}.
     */
    static boolean whenYouDoSoPriceUnpayable(String text, GameContext ctx) {
        Matcher m = WHEN_YOU_DO_SO_SEQUENCE.matcher(text);
        return m.find() && bzRemovalPriceUnpayable(m.group("primary"), ctx);
    }

    /**
     * True when {@code text} is "X. When/If you do so, Y" and X does not parse on its own — the
     * shape whose Y the find() parsers would otherwise run without paying X — or a leading
     * "reveal any number … from your hand. When you reveal …" count gate.
     *
     * <p>Texts {@link AutoAbilityTriggers#inlineShapeOf} claims are exempt: that layer charges X
     * itself and parses only Y, so at runtime the whole text never reaches {@link #parse}, and
     * whatever reads it here is not what runs.
     */
    static boolean whenYouDoSoPrimaryUnread(String text, CardData source, int xValue) {
        if (AutoAbilityTriggers.inlineShapeOf(text) != null) return false;
        // "reveal any number of X from your hand. When you reveal N or more, Y" — the same shape
        // with the gate counted: 12-089C Dragoon broke a Forward having revealed nothing.
        if (LEADING_REVEAL_ANY_FROM_HAND_GATED.matcher(text.trim()).find()) return true;
        Matcher m = WHEN_YOU_DO_SO_SEQUENCE.matcher(text.trim());
        if (!m.matches()) return false;
        // A sequence inside a granted clause is that ability's, read when it resolves.
        if (insideGrantedClause(m.group("primary"))) return false;
        if (parse(m.group("primary").trim(), source, xValue) != null) return false;
        // "If you control C, you may pay X. When you do so, Y" (27-035R's option): the condition
        // governs the payment and its payoff together, so X read alone is "If you control C, you
        // may pay X" and never parses. The control gate reads the whole, and it reads its inner
        // text through parse(), where this same check applies — so it only claims the text when
        // the payment and the payoff both read.
        return ActionResolverGate.tryParseControlConditionGate(text, source, xValue) == null;
    }

    /**
     * Returns {@code true} when a card whose elements are {@code discarded} counts as a card "of
     * {@code elem} Element". Every element of a multi-element card qualifies it independently.
     */
    static boolean discardedIsOfElement(List<String> discarded, String elem) {
        for (String e : discarded)
            if (e.trim().equalsIgnoreCase(elem)) return true;
        return false;
    }

    /**
     * One branch of a "discard conditional element" ability, e.g. {@code element="Fire"},
     * {@code effectText="until the end of the turn, Firion gains +2000 power and First Strike."}.
     */
    record DiscardElementBranch(String element, String effectText) {}

    /**
     * Exposes the two branches of a "Discard 1 card: If the discarded card is of Elem1 Element,
     * eff1. If the discarded card is of Elem2 Element, eff2." ability for AI evaluation —
     * lets a caller check which element a discard needs to actually produce a benefit before
     * committing to the cost. Returns {@code null} if {@code effectText} isn't this shape.
     */
    static List<DiscardElementBranch> discardConditionalElementBranches(String effectText) {
        Matcher m = DISCARD_CONDITIONAL_ELEMENT.matcher(effectText.trim());
        if (!m.find()) return null;
        return List.of(
            new DiscardElementBranch(m.group("elem1").trim(), m.group("eff1").trim()),
            new DiscardElementBranch(m.group("elem2").trim(), m.group("eff2").trim())
        );
    }

    /**
     * Parses "If [Self] used [SpecialA] and [SpecialB] this turn, [effect]" — 7-059L Bartz's Rapid
     * Fire, whose payoff is unlocked by his two other Special abilities.
     *
     * <p>A resolution-time gate, not an activation restriction: the printing lets the ability be
     * used at any time and simply does nothing when the condition is unmet, which is what the
     * sentence says and how the rest of this family behaves.
     *
     * <p>Declines when the sentence names a card other than the source, and when the inner effect
     * cannot be parsed — a gate over an unimplemented payoff would report the ability as wired.
     */
    /**
     * The description of what {@link #tryParseIfSourceUsedSpecialsThisTurn} unlocks, or {@code "?"}
     * when that inner effect has no description of its own.
     */
    private static String ifSourceUsedSpecialsInnerDescription(String text, CardData source) {
        Matcher m = IF_SOURCE_USED_SPECIALS_THIS_TURN.matcher(text.trim());
        if (!m.matches()) return "?";
        String inner = fullDescription(m.group("effect").trim(), source);
        if (inner == null) inner = matchedPatternName(m.group("effect").trim(), source);
        return inner != null ? inner : "?";
    }

    private static Consumer<GameContext> tryParseIfSourceUsedSpecialsThisTurn(
            String text, CardData source, int xValue) {
        if (source == null) return null;
        Matcher m = IF_SOURCE_USED_SPECIALS_THIS_TURN.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        final String first  = m.group("first").trim();
        final String second = m.group("second").trim();
        Consumer<GameContext> inner = parse(m.group("effect").trim(), source, xValue);
        if (inner == null) return null;
        return ctx -> {
            if (!ctx.sourceUsedSpecialThisTurn(source, first)
                    || !ctx.sourceUsedSpecialThisTurn(source, second)) {
                ctx.logEntry(source.name() + " has not used both " + first + " and " + second
                        + " this turn — no effect");
                return;
            }
            ctx.logEntry(source.name() + " used " + first + " and " + second + " this turn");
            inner.accept(ctx);
        };
    }

    private static Consumer<GameContext> tryParseIfOwnForwardFormedParty(String text, CardData source, int xValue) {
        Matcher m = IF_OWN_FORWARD_FORMED_PARTY.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> inner = parse(m.group("effect").trim(), source, xValue);
        if (inner == null) return null;
        return ctx -> {
            if (ctx.ownForwardFormedPartyThisTurn()) {
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: no party formed this turn — skipped");
            }
        };
    }

    /**
     * "If your opponent has discarded a card from their hand due to your Summons or abilities this
     * turn, [effect]" — Werei 15-023R, read off the end-of-turn trigger its printing carries.
     *
     * <p>Shaped exactly like {@link #tryParseIfOwnForwardFormedParty}: one turn fact the engine
     * already records, asked of the context rather than reconstructed here. The action-ability half
     * of the same condition (Kazusa 15-026C) is a usability restriction rather than an effect, and
     * stays where {@code CardData} reads it into {@code requiresOppDiscardedThisTurn}.
     */
    private static Consumer<GameContext> tryParseIfOppDiscardedThisTurn(String text, CardData source, int xValue) {
        Matcher m = IF_OPP_DISCARDED_FROM_HAND_THIS_TURN.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> inner = parse(m.group("effect").trim(), source, xValue);
        if (inner == null) return null;
        return ctx -> {
            if (ctx.opponentDiscardedFromHandDueToYourEffectsThisTurn()) {
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: opponent discarded nothing to your Summons or abilities this turn — skipped");
            }
        };
    }

    /**
     * A field ability that continuously grants a quoted ability to Forwards while its own card is
     * on the field (Vayne 9-022L).
     *
     * @param affectsOpponent {@code true} for "Forwards opponent controls", {@code false} for
     *                        "Forwards you control" — relative to the granting card's controller
     * @param abilityText     the granted ability, exactly as quoted on the card
     */
    record ForwardAbilityGrant(boolean affectsOpponent, String abilityText) {}

    /**
     * True when {@code effectText} is an "if you don't pay 《…》" gate. Such text carries its own
     * pay-or-decline choice, so callers must not also treat a printed "you may" as an offer to skip
     * the ability outright.
     */
    public static boolean isPayOrElseGate(String effectText) {
        return effectText != null && IF_NOT_PAY_OR_ELSE.matcher(effectText.trim()).matches();
    }

    /**
     * True when {@code effectText} is 28-071H Yang's "discard any number of cards. When you do so,
     * …". The discard's own picker takes any number, none among them, and none is the decline — so,
     * as with {@link #isPayOrElseGate}, a printed "you may" in front is no second choice, and callers
     * must not put one.
     */
    public static boolean isDiscardAnyNumberOffer(String effectText) {
        return effectText != null && DISCARD_ANY_NUMBER_THEN_CHOOSE_SAME_NUMBER.matcher(effectText.trim()).matches();
    }

    /**
     * Returns the card type (e.g. "Summon") when the effect text begins with a
     * "discard 1 &lt;Type&gt;" clause, or {@code null} if no such clause is present.
     * Used by {@code executeAutoAbility} to skip offering the "you may?" dialog
     * when the player has no eligible cards in hand.
     */
    public static String youMayDiscardType(String effectText) {
        Matcher whole = LEADING_DISCARD_SPEC.matcher(effectText.trim());
        if (whole.find()) return whole.group("type");
        Matcher m = DISCARD_TYPE.matcher(effectText);
        return m.find() ? m.group("type") : null;
    }

    /**
     * Returns the discard count when the effect text begins with "discard N cards",
     * or -1 if it doesn't match.
     * Used by {@code executeAutoAbility} to skip offering the "you may?" dialog
     * when the player has fewer cards in hand than required.
     */
    public static int youMayDiscardCount(String effectText) {
        Matcher m = DISCARD_N_CARDS_PREFIX.matcher(effectText.trim());
        if (!m.find()) return -1;
        return Integer.parseInt(m.group("count"));
    }

    /** Parses "Remove all the cards in your opponent's Break Zone from the game." */
    private static Consumer<GameContext> tryParseRemoveAllOppBzFromGame(String text) {
        if (!REMOVE_ALL_OPP_BZ_FROM_GAME.matcher(text.trim()).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Remove all cards in opponent's Break Zone from the game");
            ctx.removeAllOpponentBzFromGame();
        };
    }

    /**
     * Parses "Remove [CardName] from the game." — removes a named card from the field, or from
     * wherever it now stands when the card it names is the one whose ability is resolving.
     *
     * <p>That second case is the whole of the difference and it is not a rare one: a card removing
     * <em>itself</em> is most often doing so from a "when this is put from the field into the Break
     * Zone" trigger, which resolves after the move. The field-only lookup found nothing there and
     * logged a warning, and because effect progress defaults to true the "When you do so, …" payoff
     * hanging off it ran anyway — 13-138S The Oracle of Light revived a Scion while the Oracle
     * itself sat in the Break Zone, un-removed.
     */
    private static Consumer<GameContext> tryParseRemoveNamedFromGame(String text, CardData source) {
        Matcher m = REMOVE_NAMED_FROM_GAME.matcher(text);
        if (!m.find()) return null;
        String named = m.group("named").trim();
        final boolean isSelf = source != null && named.equalsIgnoreCase(source.name());
        return ctx -> {
            ctx.logEntry("Effect: Remove " + named + " from the game");
            if (isSelf) ctx.removeSourceCardFromGame(source);
            else        ctx.removeNamedCardFromGame(named);
        };
    }

    /**
     * Parses "You may remove [CardName] from the game." — shows a yes/no prompt; if accepted,
     * calls {@link GameContext#removeNamedCardFromGame}; if declined, calls
     * {@link GameContext#markEffectFizzled()} so any "If you do so" followup is suppressed.
     */
    private static Consumer<GameContext> tryParseYouMayRemoveNamedFromGame(String text, CardData source) {
        if (source == null) return null;
        Matcher m = YOU_MAY_REMOVE_NAMED_FROM_GAME.matcher(text.trim());
        if (!m.matches()) return null;
        String name = m.group("name").trim();
        if (!name.equalsIgnoreCase(source.name())) return null;
        return ctx -> {
            if (!ctx.promptYouMay("Remove " + name + " from the game?")) {
                ctx.markEffectFizzled();
                return;
            }
            ctx.logEntry("Effect: Remove " + name + " from the game");
            // Always the source: this parser declines unless the printed name is the carrier's,
            // so the Break-Zone-aware removal is the only correct one here.
            ctx.removeSourceCardFromGame(source);
        };
    }

    /**
     * True for wording that points back at the card carrying the ability rather than naming it —
     * "this Forward", "this Character". Granted abilities are written this way, since the text is
     * printed on the granting card but resolves for whichever card received it.
     */
    static boolean isSelfReference(String name) {
        return name.matches("(?i)this\\s+(?:Forward|Backup|Monster|Character|card)");
    }

    /**
     * Parses "you may put N [type] you control into the Break Zone. If you do so, [effect]" —
     * Ardyn 20-001R.
     *
     * <p>Returns {@code null} when the bought effect does not itself parse, so a card whose price
     * is understood but whose payoff is not stays unclaimed rather than silently charging the
     * player for nothing.
     */
    /**
     * Parses "&lt;effect&gt; If you have received N points of damage or more, perform this action
     * twice instead." — Vaan 10-133S.
     *
     * <p>Past the threshold the base effect runs twice, and below it once. "Instead" replaces the
     * single performance with a double one, so the base is never skipped either way.
     */
    private static Consumer<GameContext> tryParsePerformThisActionTwiceAtDamage(String text, CardData source) {
        Matcher m = PERFORM_THIS_ACTION_TWICE_AT_DAMAGE.matcher(text.trim());
        if (!m.matches()) return null;
        int threshold = Integer.parseInt(m.group("dmg"));
        String baseText = m.group("base").trim();
        Consumer<GameContext> base = parse(baseText, source);
        if (base == null) return null;
        return ctx -> {
            int times = ctx.ownDamageCount() >= threshold ? 2 : 1;
            if (times == 2) ctx.logEntry("Effect: " + threshold
                    + "+ damage received — performing this action twice");
            for (int i = 0; i < times; i++) base.accept(ctx);
        };
    }

    private static Consumer<GameContext> tryParsePutOwnTypeToBzIfDoSo(String text, CardData source) {
        Matcher m = PUT_OWN_TYPE_TO_BZ_IF_DO_SO.matcher(text.trim());
        if (!m.matches()) return null;
        int count   = Integer.parseInt(m.group("count"));
        String type = cap(m.group("type").replaceAll("(?i)s$", ""));
        Consumer<GameContext> followup = parse(m.group("effect").trim(), source);
        if (followup == null) return null;
        return ctx -> ctx.putOwnTypeToBzThenDoSo(count, type, followup);
    }

    /**
     * Parses "put any number of Forwards and/or Monsters you control into the Break Zone. When you
     * do so, your opponent selects 1 Forward they control for each Character you put into the Break
     * Zone by this effect (select as many as possible). Put them into the Break Zone. Your opponent
     * discards 1 card for each Character you put into the Break Zone by this effect." —
     * Bhunivelze 24-033L.
     *
     * <p>One count drives all three clauses: what the player spends is what the opponent loses and
     * what the opponent discards. "When you do so" gates both halves on the sacrifice actually
     * happening, so a player who puts nothing in gets no effect at all — which is also how a
     * controller declines once the trigger's "you may" has already been accepted.
     *
     * <p>The opponent's half is a <em>select</em>, not a choose: the card names them as the one who
     * decides, so "cannot be chosen" does not shield their Forwards and no "when chosen by your
     * opponent's ability" watcher fires. "(select as many as possible)" leaves them no say in how
     * many: they select min(count, Forwards they control), so a board holding fewer Forwards than
     * the count hands over all of them rather than nothing.
     */
    private static Consumer<GameContext> tryParsePutAnyNumberToBzOppSelectsAndDiscards(String text, CardData source) {
        Matcher m = PUT_ANY_NUMBER_TO_BZ_OPP_SELECTS_AND_DISCARDS.matcher(text.trim());
        if (!m.matches()) return null;
        String types = m.group("types").toLowerCase();
        boolean characters   = types.startsWith("character");
        boolean inclForwards = characters || types.startsWith("forward");
        boolean inclMonsters = characters || types.contains("monster");
        boolean inclBackups  = characters;
        String what = cap(m.group("types"));
        String payoffText = afterWhenYouDoSo(text);
        return ctx -> {
            int n = ctx.putAnyNumberOfOwnCharactersToBz(inclForwards, inclBackups, inclMonsters, what);
            // "When you do so" — no sacrifice, no effect. Also keeps an empty picker off the
            // opponent's screen, which is what asking them to select 0 Forwards would do.
            if (n <= 0) return;
            // The count is held here, so the payoff carries it onto the Stack.
            ctx.triggerWhenYouDoSo(source, payoffText, 0, c -> {
                String pick = n + " Forward" + (n == 1 ? "" : "s");
                c.logEntry("Effect: Opponent selects " + pick + " they control → Break Zone");
                List<ForwardTarget> ts = c.opponentSelectsOwnCharacters(n, false, null, null, null,
                        -1, null, true, false, false, pick);
                eachAtOnce(c, ts, c::forceTargetToBreakZone);
                c.logEntry("Effect: Opponent discards " + n + " card(s)");
                c.forceOpponentDiscard(n);
            });
        };
    }

    private static Consumer<GameContext> tryParseYouMayPutSelfToBZWhenDoSo(String text, CardData source) {
        if (source == null) return null;
        Matcher m = YOU_MAY_PUT_SELF_TO_BZ_WHEN_DO_SO.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        String followupText = m.group("effect").trim();
        Consumer<GameContext> followup = parse(followupText, source);
        if (followup == null) return null;
        return ctx -> ctx.mayBreakSourceWhenDoSo(source, followup);
    }

    // -------------------------------------------------------------------------
    // Delayed ("at the end of this turn") and recurring end-of-turn field parsers
    // -------------------------------------------------------------------------

    /**
     * Parses "At the end of this turn, &lt;effect&gt;" — wraps any supported mass-field
     * effect so it fires at the beginning of the end phase instead of immediately.
     */
    private static Consumer<GameContext> tryParseDelayedEffect(String text) {
        Matcher m = AT_END_OF_TURN_PATTERN.matcher(text);
        if (!m.find()) return null;
        String rest = m.group("rest");
        Consumer<GameContext> inner = tryParseAllFieldEffect(rest);
        if (inner == null) return null;
        return ctx -> {
            ctx.logEntry("End-of-turn effect queued: " + rest);
            ctx.addEndOfTurnEffect(inner);
        };
    }

    // -------------------------------------------------------------------------
    // All-field-cards effect parser
    // -------------------------------------------------------------------------

    /**
     * Parses "Choose 1 Summon or auto-ability. Cancel its effect." (Y'shtola).
     * The player selects a stack entry; its effect is suppressed when it resolves.
     */
    /**
     * Parses 29-012H Neon's Runic: "Choose 1 Summon or auto-ability. During this turn, if it deals
     * damage to a Forward or a player, the damage becomes 0 instead."
     *
     * <p>Must precede {@link #tryParseCancelStackEntry}: that parser find()s on the shared first
     * sentence, so it would claim this text and cancel the effect outright — strictly better than
     * what Neon prints, which lets the effect resolve and only blanks its damage.
     */
    private static Consumer<GameContext> tryParseChooseStackEntryZeroItsDamage(String text) {
        if (!CHOOSE_STACK_ENTRY_ZERO_ITS_DAMAGE.matcher(text.trim()).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Choose 1 Summon or auto-ability - its damage becomes 0 this turn");
            ctx.chooseStackEntryZeroItsDamageThisTurn();
        };
    }

    /** Parses {@link ActionResolverPatterns#CHOOSE_STACK_SUMMON_DAMAGE_INCREASES} — 13-065R Rydia. */
    private static Consumer<GameContext> tryParseChooseStackSummonDamageIncreases(String text) {
        Matcher m = CHOOSE_STACK_SUMMON_DAMAGE_INCREASES.matcher(text.trim());
        if (!m.matches()) return null;
        int amount = Integer.parseInt(m.group("amount"));
        return ctx -> {
            ctx.logEntry("Effect: Choose 1 Summon - its damage to Forwards increases by " + amount + " this turn");
            ctx.chooseStackSummonDamageToForwardsIncreasesThisTurn(amount);
        };
    }

    /** What {@link ActionResolverPatterns#CHOOSE_STACK_SUMMON_DAMAGE_INCREASES} adds to a Summon's damage, or {@code 0} for any other text. */
    static int stackSummonDamageIncrease(String effectText) {
        Matcher m = CHOOSE_STACK_SUMMON_DAMAGE_INCREASES.matcher(effectText == null ? "" : effectText.trim());
        return m.matches() ? Integer.parseInt(m.group("amount")) : 0;
    }

    /**
     * The Stack entries an ability that chooses one to mark rather than cancel may choose — 29-012H
     * Neon's Runic, 13-065R Rydia — or {@code null} for any other text.
     */
    static Predicate<StackEntry> stackMarkFilter(String effectText) {
        if (effectText == null) return null;
        String text = effectText.trim();
        if (CHOOSE_STACK_ENTRY_ZERO_ITS_DAMAGE.matcher(text).matches()) return e -> e.isSummon() || e.isAutoAbility();
        return CHOOSE_STACK_SUMMON_DAMAGE_INCREASES.matcher(text).matches() ? StackEntry::isSummon : null;
    }

    /** Whether {@code effectText} has a chosen Stack entry's damage become 0 this turn (29-012H Neon). */
    static boolean zeroesAStackEntrysDamage(String effectText) {
        return effectText != null && CHOOSE_STACK_ENTRY_ZERO_ITS_DAMAGE.matcher(effectText.trim()).matches();
    }

    private static Consumer<GameContext> tryParseCancelStackEntry(String text) {
        if (!STANDALONE_CANCEL_STACK_ENTRY_PATTERN.matcher(text).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Choose 1 Summon or auto-ability — cancel its effect");
            ctx.cancelStackEntry();
        };
    }

    /**
     * The entry filter of a "Choose any number of [types]. Cancel their effects." text, or
     * {@code null} when {@code effectText} is not one.
     *
     * <p>Every term in the list has to be a kind of Stack entry: the pattern's type group is
     * deliberately loose, so this is where a list naming Forwards or anything else the Stack does
     * not hold is turned down. Shared by the parser, the two reporting chains and
     * {@link #stackCancelFilter}, so the gate that decides the ability may be activated and the
     * resolution that acts on it can never disagree about what is eligible.
     */
    static Predicate<StackEntry> cancelAnyNumberFilter(String effectText) {
        if (effectText == null) return null;
        Matcher m = CANCEL_ANY_NUMBER_ABILITIES_ON_STACK.matcher(effectText.trim());
        if (!m.matches()) return null;
        String types = m.group("types").trim();
        for (String term : types.split("(?i)\\s*,\\s*|\\s+or\\s+")) {
            if (term.isBlank()) continue;
            if (!CANCELLABLE_ENTRY_TYPE.matcher(term.trim()).matches()) return null;
        }
        return parseAbilityTypeFilter(types);
    }

    /**
     * Parses "Choose any number of [types]. Cancel their effects." — Jecht 14-108H and Shelke
     * 16-029R. The player picks as many matching entries off the Stack as they like and every one
     * of them is cancelled.
     *
     * <p>Must precede {@code tryParseIndependentSentences}: neither sentence refers back to the
     * other, so that rule accepted the pair and resolved them apart — the choose was read as a
     * selection of field Characters and the cancel as an answer to a selection in progress, which
     * between them cancelled something nobody had chosen. Shelke's shorter list did not even
     * survive that far: its first sentence parses as nothing, so the whole ability fell through to
     * the compound-sentence fallback and resolved as the bare cancel alone.
     */
    private static Consumer<GameContext> tryParseCancelAnyNumberAbilitiesOnStack(String text) {
        Predicate<StackEntry> filter = cancelAnyNumberFilter(text);
        if (filter == null) return null;
        Matcher m = CANCEL_ANY_NUMBER_ABILITIES_ON_STACK.matcher(text.trim());
        m.matches();
        String types  = m.group("types").trim();
        String prompt = "Choose any number of " + types + " to cancel:";
        return ctx -> {
            ctx.logEntry("Effect: Cancel any number of " + types + " on stack");
            ctx.cancelAnyNumberOfAbilitiesOnStack(filter, prompt);
        };
    }

    /**
     * Parses the general "Choose 1 [ability type(s)] [optional filter]. Cancel its effect." family.
     * Builds a {@link java.util.function.Predicate} over {@link StackEntry} from the parsed type string.
     */
    /**
     * Parses Gogo 27-099H's "choose 1 auto-ability triggered from your opponent's Forward of cost
     * 4 or less. Gogo triggers the same auto-ability."
     *
     * <p>Self-named, like the rest of the effects that act on their own card: the copy is
     * triggered from the card printing the sentence.
     *
     * <p>The filter is built here and enforced, where the cancel family captures the same
     * qualifier and lets it go. The two are not the same risk: a cancel offered too widely still
     * only removes something, while a copy offered too widely hands its controller an ability the
     * card never reached. "Your opponent's" is read against the entry's controller, and the cost
     * against the printed cost of the card the trigger came from — which is deliberately not a
     * check that the card is still on the field, since a Forward that has since left it triggered
     * from one all the same.
     */
    private static Consumer<GameContext> tryParseCopyChosenAutoAbilityOnStack(String text, CardData source) {
        if (source == null) return null;
        Matcher m = COPY_CHOSEN_AUTO_ABILITY_ON_STACK.matcher(text.trim());
        if (!m.find()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        boolean opponentsOnly = m.group("opponents") != null;
        String  typeLower     = m.group("type").toLowerCase(Locale.ROOT);
        int     costVal       = m.group("cost") != null ? Integer.parseInt(m.group("cost")) : -1;
        boolean costIsMore    = "more".equalsIgnoreCase(m.group("cmp"));
        String  described     = (opponentsOnly ? "your opponent's " : "a ") + m.group("type")
                + (costVal >= 0 ? " of cost " + costVal + " or " + (costIsMore ? "more" : "less") : "");
        return ctx -> {
            boolean mine = ctx.isP1();
            java.util.function.Predicate<StackEntry> filter = e -> {
                CardData from = e.source();
                if (from == null) return false;
                if (opponentsOnly && e.isP1() == mine) return false;
                if (!matchesCardKind(ctx, from, typeLower)) return false;
                if (costVal < 0) return true;
                return costIsMore ? from.cost() >= costVal : from.cost() <= costVal;
            };
            ctx.logEntry("Effect: " + source.name() + " triggers an auto-ability of " + described);
            ctx.copyChosenAutoAbilityOnStack(filter,
                    "Choose an auto-ability for " + source.name() + " to trigger:", source);
        };
    }

    /** Whether {@code card} is the card kind {@code typeLower} names ("forward", "character", …), as it stands now. */
    private static boolean matchesCardKind(GameContext ctx, CardData card, String typeLower) {
        return switch (typeLower) {
            case "forward"   -> card.isForward() || ctx.isForwardNow(card);
            case "backup"    -> card.isBackup();
            case "monster"   -> card.isMonster();
            case "character" -> card.isForward() || card.isBackup() || card.isMonster();
            default          -> false;
        };
    }

    /**
     * Parses Seven 27-048R's "choose 1 auto-ability triggered from a Forward of cost 5 or less.
     * Cancel its effect." and Fina 16-058R's unqualified twin.
     *
     * <p>Filtered the way {@link #tryParseCopyChosenAutoAbilityOnStack} filters, against the card
     * the trigger came from: its kind, its printed cost, and — when the text says "your
     * opponent's" — its controller. Only auto-abilities qualify.
     */
    /**
     * Parses 3-082R Scarmiglione's "When Scarmiglione is put from the field into the Break Zone
     * during this turn, return Scarmiglione to the field. It gains +2000 power until the end of
     * the turn."
     *
     * <p>Resolving it does nothing to the board: it leaves a delayed auto ability on the card for
     * the rest of the turn, which the Break Zone dispatcher puts on the Stack once if the card is
     * put there. The trigger's effect is read as a printed one would be: the return is by identity
     * ({@link ActionResolverSearch#tryParseReturnSourceOntoField}), so a second copy already in
     * the Break Zone stays put, and "It" boosts the card that came back.
     */
    private static Consumer<GameContext> tryParseDelayedReturnSelfFromBreakZone(String text, CardData source) {
        if (source == null) return null;
        Matcher m = DELAYED_RETURN_SELF_FROM_BREAK_ZONE.matcher(text.trim());
        if (!m.matches()) return null;
        if (!m.group("name").trim().equalsIgnoreCase(source.name())
                || !m.group("name2").trim().equalsIgnoreCase(source.name())) return null;
        AutoAbility delayed = selfTrigger(m.group("event") + ", " + m.group("effect"), source,
                Set.of("put into break zone"));
        if (delayed == null) return null;
        boolean dull  = m.group("dull") != null;
        int     boost = m.group("amount") != null ? Integer.parseInt(m.group("amount")) : 0;
        return ctx -> {
            ctx.logEntry("Effect: If " + source.name() + " is put into the Break Zone this turn, return it"
                    + " to the field" + (dull ? " dull" : "") + (boost > 0 ? " with +" + boost + " power" : ""));
            ctx.addTempBreakZoneTrigger(source, delayed);
        };
    }

    /**
     * The Stack filter for "auto-ability triggered from [your opponent's] [a] [type] [of cost N or
     * less/more]", read off a matcher carrying the {@code opponents}, {@code type}, {@code cost}
     * and {@code cmp} groups. Shared by the cancel and the choose readings so both hold the same
     * source to the same qualifiers. The groups are read now; the returned function takes the
     * context the effect resolves in, for the resolving player's side and the board.
     */
    private static Function<GameContext, Predicate<StackEntry>> autoAbilityTriggeredFromFilter(Matcher m) {
        boolean opponentsOnly = m.group("opponents") != null;
        String  typeLower     = m.group("type").toLowerCase(Locale.ROOT);
        int     costVal       = m.group("cost") != null ? Integer.parseInt(m.group("cost")) : -1;
        boolean costIsMore    = "more".equalsIgnoreCase(m.group("cmp"));
        Predicate<StackEntry> isAuto = parseAbilityTypeFilter("auto-ability");
        return ctx -> e -> {
            if (!isAuto.test(e)) return false;
            CardData from = e.source();
            if (from == null) return false;
            if (opponentsOnly && e.isP1() == ctx.isP1()) return false;
            if (!matchesCardKind(ctx, from, typeLower)) return false;
            if (costVal < 0) return true;
            return costIsMore ? from.cost() >= costVal : from.cost() <= costVal;
        };
    }

    /** "your opponent's Forward of cost 5 or less" — the log wording for the filter above. */
    private static String describeAutoAbilityTriggeredFrom(Matcher m) {
        return (m.group("opponents") != null ? "your opponent's " : "a ") + m.group("type")
                + (m.group("cost") != null ? " of cost " + m.group("cost") + " or " + m.group("cmp").toLowerCase(Locale.ROOT) : "");
    }

    private static Consumer<GameContext> tryParseCancelAutoAbilityTriggeredFrom(String text) {
        Matcher m = CANCEL_AUTO_ABILITY_TRIGGERED_FROM.matcher(text.trim());
        if (!m.matches()) return null;
        boolean returnSource  = m.group("returnit") != null;
        String  described     = describeAutoAbilityTriggeredFrom(m);
        Function<GameContext, Predicate<StackEntry>> filterFor = autoAbilityTriggeredFromFilter(m);
        return ctx -> {
            Predicate<StackEntry> filter = filterFor.apply(ctx);
            ctx.logEntry("Effect: Cancel an auto-ability triggered from " + described);
            StackEntry cancelled = ctx.cancelFilteredAbilityOnStack(filter,
                    "Choose an auto-ability triggered from " + described + " to cancel:", false);
            // "That Forward" is the one the cancelled ability came from. Nothing cancelled means
            // nothing to point at, and a card that has left the field is not returned.
            if (returnSource && cancelled != null)
                ctx.returnCardToOwnersHandIfOnField(cancelled.source());
        };
    }

    /**
     * "Choose 1 auto-ability triggered from a Forward. Put that Forward into the Break Zone.
     * [effect]" — 25-088H Famfrit, the Darkening Cloud. The ability is chosen and left to resolve;
     * what it was triggered from goes to the Break Zone, by identity and past "cannot be broken",
     * if it is still on the field. The trailing effect (Famfrit's "Draw 1 card.") runs either way,
     * and must parse for any of this to be claimed.
     */
    private static Consumer<GameContext> tryParseChosenAutoAbilitySourceToBreakZone(String text, CardData source) {
        Matcher m = CHOSEN_AUTO_ABILITY_SOURCE_TO_BREAK_ZONE.matcher(text.trim());
        if (!m.matches()) return null;
        String rest = m.group("rest").trim();
        Consumer<GameContext> then = rest.isEmpty() ? null : parse(rest, source);
        if (!rest.isEmpty() && then == null) return null;
        String described = describeAutoAbilityTriggeredFrom(m);
        String type      = m.group("type");
        Function<GameContext, Predicate<StackEntry>> filterFor = autoAbilityTriggeredFromFilter(m);
        return ctx -> {
            ctx.logEntry("Effect: Choose an auto-ability triggered from " + described
                    + "; put that " + type + " into the Break Zone");
            StackEntry chosen = ctx.chooseAbilityOnStack(filterFor.apply(ctx),
                    "Choose an auto-ability triggered from " + described + ":");
            ForwardTarget slot = chosen != null ? ctx.fieldSlotOf(chosen.source()) : null;
            if (slot != null) ctx.forceTargetToBreakZone(slot);
            else if (chosen != null) ctx.logEntry(chosen.source().name() + " is no longer on the field");
            if (then != null) then.accept(ctx);
        };
    }

    private static Consumer<GameContext> tryParseCancelAbilityOnStack(String text) {
        Matcher m = CANCEL_ABILITY_ON_STACK.matcher(text.trim());
        if (!m.find()) return null;
        String types = m.group("types").trim();
        String tgtFilterText = m.group("tgtFilter");
        boolean requiresControllerTarget = tgtFilterText != null
                && tgtFilterText.toLowerCase(Locale.ROOT).contains("you control");
        java.util.function.Predicate<StackEntry> filter = parseAbilityTypeFilter(types);
        ChoosingOnlyOwnForward onlyOwn = choosingOnlyOwnForward(tgtFilterText);
        Predicate<CardData> ownMatching = choosingOwnMatching(tgtFilterText);
        // A card filter that does not read would leave only "something you control" behind it.
        if (ownMatching == null && tgtFilterText != null
                && CHOOSING_OWN_MATCHING.matcher(tgtFilterText.trim()).matches()) return null;
        String ownType = choosingOwnType(tgtFilterText);
        String prompt = "Choose 1 " + types + " to cancel:";
        return ctx -> {
            ctx.logEntry("Effect: Cancel " + types + " on stack");
            Predicate<StackEntry> narrowed = onlyOwn != null ? ctx.choosingOnlyOwnForward(onlyOwn)
                    : ownMatching != null ? ctx.stackEntryChoosingOwn(ownMatching)
                    : ownType != null ? ctx.stackEntryChoosingOwnType(ownType) : null;
            ctx.cancelFilteredAbilityOnStack(narrowed == null ? filter : filter.and(narrowed),
                    prompt, requiresControllerTarget);
        };
    }

    /**
     * "Choose 1 of your opponent's abilities that is choosing [Self]. Cancel its effect. [rest]" —
     * 30-076L Cloud's Punisher Mode. The entry cancelled is an ability of the opponent's, never a
     * Summon, one of whose targets is the source card itself; the rest (Cloud's 1 point of
     * damage) follows the cancel, and has to parse for any of it to be claimed.
     *
     * <p>Which entries qualify is asked the same way here and by the activation gate in
     * {@link MainWindow#canActivateAbility}: {@link #opponentAbilityChoosingSelf} for the kind and
     * side, {@link GameContext#stackEntryChoosing} for whether it is choosing the source.
     */
    private static Consumer<GameContext> tryParseCancelOpponentAbilityChoosingSelf(String text, CardData source) {
        if (source == null || opponentAbilityChoosingSelf(text, source, true) == null) return null;
        Matcher m = CANCEL_OPPONENT_ABILITY_CHOOSING_SELF.matcher(text.trim());
        if (!m.matches()) return null;
        String rest = m.group("rest");
        Consumer<GameContext> then = rest == null ? null : parse(rest, source);
        if (rest != null && then == null) return null;
        String prompt = "Choose 1 of your opponent's abilities choosing " + source.name() + " to cancel:";
        return ctx -> {
            ctx.logEntry("Effect: Cancel an opponent's ability choosing " + source.name());
            Predicate<StackEntry> filter = opponentAbilityChoosingSelf(text, source, ctx.isP1());
            Predicate<StackEntry> choosing = ctx.stackEntryChoosing(source);
            ctx.cancelFilteredAbilityOnStack(choosing == null ? filter : filter.and(choosing), prompt, false);
            if (then != null) then.accept(ctx);
        };
    }

    /**
     * The Stack entries {@link #tryParseCancelOpponentAbilityChoosingSelf} may cancel, as far as the
     * entry alone can say — abilities, not Summons, of {@code cancellerIsP1}'s opponent — or
     * {@code null} when {@code effectText} is not that cancel naming {@code source}. Whether an
     * entry is choosing the source is a question for the board ({@link MainWindow#stackEntryChoosing}).
     */
    static Predicate<StackEntry> opponentAbilityChoosingSelf(String effectText, CardData source, boolean cancellerIsP1) {
        if (effectText == null || source == null) return null;
        Matcher m = CANCEL_OPPONENT_ABILITY_CHOOSING_SELF.matcher(effectText.trim());
        if (!m.matches() || !namesSource(m.group("self"), source)) return null;
        return parseAbilityTypeFilter("ability").and(e -> e.isP1() != cancellerIsP1);
    }

    /**
     * What a cancel's "that is choosing only 1 [Category N] Forward you control" asks of the entry
     * it cancels — Cyan 24-003H, Aerith 25-110R, Sylvestre 26-110R: that it is choosing exactly one
     * card, a Forward the canceller controls, of {@code category} when one is named.
     *
     * <p>Only the clause is decoded here. Which card a stored target names is a question for the
     * board, so {@link MainWindow#choosingOnlyOwnForward} builds the predicate, and the activation
     * gate and the resolution both apply that one.
     *
     * @param category the Category the Forward must be, or {@code null} for any Forward
     */
    record ChoosingOnlyOwnForward(String category) {}

    /** {@code effectText}'s {@link ChoosingOnlyOwnForward}, or {@code null} when it prints no such clause. */
    static ChoosingOnlyOwnForward cancelChoosingOnlyOwnForward(String effectText) {
        if (effectText == null) return null;
        Matcher m = CANCEL_ABILITY_ON_STACK.matcher(effectText.trim());
        return m.find() ? choosingOnlyOwnForward(m.group("tgtFilter")) : null;
    }

    private static ChoosingOnlyOwnForward choosingOnlyOwnForward(String tgtFilter) {
        if (tgtFilter == null) return null;
        Matcher m = CHOOSING_ONLY_ONE_OWN_FORWARD.matcher(tgtFilter.trim());
        return m.matches() ? new ChoosingOnlyOwnForward(m.group("category")) : null;
    }

    /**
     * What a cancel's "that is choosing a [filter] you control" asks of the cards the entry is
     * choosing, when the filter names cards — 27-055R Ignis's "a Card Name Noctis or Job Retainer
     * you control". {@code null} for any other clause. Which card a target names is a question for
     * the board, so {@link MainWindow#stackEntryChoosingOwn} builds the Stack predicate, and the
     * activation gate and the resolution both apply that one.
     */
    static Predicate<CardData> cancelChoosingOwnMatching(String effectText) {
        if (effectText == null) return null;
        Matcher m = CANCEL_ABILITY_ON_STACK.matcher(effectText.trim());
        return m.find() ? choosingOwnMatching(m.group("tgtFilter")) : null;
    }

    private static Predicate<CardData> choosingOwnMatching(String tgtFilter) {
        if (tgtFilter == null) return null;
        Matcher m = CHOOSING_OWN_MATCHING.matcher(tgtFilter.trim());
        return m.matches() ? ownForwardUnionFilter(m.group("filter")) : null;
    }

    /**
     * The card type a cancel's "[that is] choosing a [type] you control" asks one of the entry's
     * targets to be — "Backup" for 10-063C Y'shtola, "Forward" for 17-123L Minwu, "Character" for
     * 2-080C Carbuncle — or {@code null} for any other text. {@link MainWindow#stackEntryChoosingOwnType}
     * builds the Stack predicate from it.
     */
    static String cancelChoosingOwnType(String effectText) {
        if (effectText == null) return null;
        Matcher summon = CANCEL_SUMMON_TARGETING_MY_CHARACTER.matcher(effectText.trim());
        if (summon.find()) return summon.group("type");
        Matcher m = CANCEL_ABILITY_ON_STACK.matcher(effectText.trim());
        return m.find() ? choosingOwnType(m.group("tgtFilter")) : null;
    }

    private static String choosingOwnType(String tgtFilter) {
        if (tgtFilter == null) return null;
        Matcher m = CHOOSING_OWN_TYPE.matcher(tgtFilter.trim());
        return m.matches() ? m.group("type") : null;
    }

    /**
     * True if {@code text} is a standalone "If your opponent doesn't pay 《N》, [target action]."
     * whose action is a recognised target action — the reactive "enters opponent's field not from
     * hand" watcher effects (e.g. Remedi), which {@code AutoAbilityTriggers} puts on the Stack with
     * the entering card as their target.
     */
    static boolean isIfOppNotPayAction(String text) {
        return tryParseIfOppNotPayAction(text) != null;
    }

    /**
     * True if {@code text} is a bare target action applied to the card that fired the trigger —
     * the form {@code AutoAbilityTriggers} puts on the Stack with that card as its target, since the
     * effect names no target of its own.
     */
    static boolean isTriggeredTargetAction(String text) {
        return tryParseTriggeredTargetAction(text, 0) != null;
    }

    /**
     * Reads the followup of a "pay 《…》. When you do so, [followup]." ability — the ordinary chain
     * first, then the one wording that only this position can mean.
     *
     * <p>The single door to {@link ActionResolverState#tryParsePayGatedEnteringCardGrant}, and the
     * reason that parser is not a chain entry: its sentence is the Choose family's followup wording
     * everywhere else it appears.
     *
     * <p>Called from both ends of the payment, which resolve it separately: {@code AutoAbilityTriggers}
     * charges the cost and then reads the followup on its own, while
     * {@link ActionResolverCost#tryParsePayCpWhenDoSo} reads the whole sentence for the name and
     * description. They must agree on what the followup means, so they agree by calling this.
     */
    static Consumer<GameContext> parsePayGatedFollowup(String text, CardData source, int xValue) {
        Consumer<GameContext> effect = parse(text, source, xValue);
        return effect != null ? effect : tryParsePayGatedEnteringCardGrant(text);
    }

    /**
     * True for Cid (FFBE) 10-052L's "deal it N damage. If the Forward entered play without paying
     * for its CP cost, deal it M damage instead." — another whole effect about the card that fired
     * the trigger, and so another that needs it preloaded.
     */
    static boolean isEnteredUnpaidDamage(String text) {
        return tryParseTriggeredDamageInsteadIfEnteredUnpaid(text) != null;
    }

    /**
     * Cid (FFBE) 10-052L's damage with its "instead" decided: "deal that Forward N damage." in the
     * branch {@code enteredUnpaid} takes, which {@link #tryParseTriggeredTargetAction} reads against
     * the same preloaded card. {@code null} for any other text. How the Forward arrived is a fact of
     * the arrival, so it is settled as the ability triggers rather than read when it resolves.
     */
    static String settleEnteredUnpaidDamage(String text, boolean enteredUnpaid) {
        Matcher m = TRIGGERED_DAMAGE_INSTEAD_IF_ENTERED_UNPAID.matcher(text.trim());
        if (!m.matches()) return null;
        return "deal that Forward " + m.group(enteredUnpaid ? "alt" : "base") + " damage.";
    }

    /**
     * True for 1-187S Cloud's "it gains +1000 power until the end of the turn." as the whole effect
     * of {@code source}'s attack watcher — a grant to the Forward that attacked, which goes on the
     * Stack as the entry's target.
     */
    static boolean isWatcherAttackerGrant(String text, CardData source) {
        return tryParseWatcherAttackerGrant(text, source) != null;
    }

    /**
     * True for 30-082H Barbara's "until the end of the turn, it gains +2000 power and Haste." as the
     * whole effect of {@code source}'s enters-field watcher — a grant to the card that arrived, and so
     * one more effect that has to run with that card preloaded.
     */
    static boolean isWatcherEnteringCardGrant(String text, CardData source) {
        return tryParseWatcherEnteringCardGrant(text, source) != null;
    }

    /** True for 30-108R Lightning's "break that Forward." as the whole effect of {@code source}'s watcher. */
    static boolean isWatcherBreakEnteringForward(String text, CardData source) {
        return tryParseWatcherBreakEnteringForward(text, source) != null;
    }

    /**
     * True if {@code text} is the bare "Add it to your hand." that Gogo 24-022H prints as a whole
     * effect, where "it" is the card whose arrival in the Break Zone fired the trigger.
     *
     * <p>Read by the compound-sentence fallback, which must never resolve this sentence out of a
     * longer ability: there the pronoun points at a card an earlier sentence chose, not at the
     * trigger's own.
     */
    static boolean isTriggeringBrokenCardSalvage(String text) {
        return tryParseAddBrokenCardToHand(text) != null;
    }

    /**
     * Converts an ability-type string captured by {@link #CANCEL_ABILITY_ON_STACK} or
     * {@link #REDIRECT_ABILITY_TARGET} into a predicate over stack entries.
     * <ul>
     *   <li>"auto-ability" / "auto ability" → auto-abilities only</li>
     *   <li>"action ability" → action abilities (regular and special)</li>
     *   <li>"special ability" → special (named) action abilities only</li>
     *   <li>"ability" → any non-summon, non-EX-burst entry</li>
     *   <li>"summon" → Summons only</li>
     *   <li>Two types joined by " or " → union of the two individual predicates</li>
     * </ul>
     */
    static java.util.function.Predicate<StackEntry> parseAbilityTypeFilter(String types) {
        String t = types.trim().toLowerCase(Locale.ROOT);
        if (t.equals("ability")) return e -> !e.isSummon() && !e.isExBurstEntry();
        boolean wantsSummon  = t.contains("summon");
        boolean wantsAuto    = t.contains("auto");
        boolean wantsSpecial = t.contains("special");
        boolean wantsAction  = t.contains("action");
        return e -> (wantsSummon  && e.isSummon())
                 || (wantsAuto    && e.isAutoAbility())
                 || (wantsSpecial && e.isSpecialAbility())
                 || (wantsAction  && e.isActionAbility());
    }

    /**
     * Restricts {@code filter} to entries whose recorded targets include a card the canceller
     * controls — the "choosing a Character you control" qualifier.
     *
     * <p>An entry that recorded no choice at all stays eligible: what it chooses is not known until
     * it resolves, so excluding it would make the qualifier stricter than the engine can actually
     * verify. One that recorded its choice and holds no card slot — it chose nothing, or an entry on
     * the Stack — is not choosing a Character.
     */
    static Predicate<StackEntry> withControllerTargetRequirement(Predicate<StackEntry> filter,
            boolean cancellerIsP1) {
        return filter.and(e -> {
            List<ForwardTarget> stored = e.preSelectedTargets();
            if (stored == null) return true;
            return stored.stream().anyMatch(t -> t.isP1() == cancellerIsP1);
        });
    }

    /**
     * The stack entries {@code effectText} could legally cancel, or {@code null} when it is not a
     * "choose an entry on the stack and cancel it" effect.
     *
     * <p>Used to gate activation: an ability whose only effect is a cancel has nothing to do with
     * an empty or type-mismatched stack, and activating it anyway pays its cost — often putting
     * the card itself into the Break Zone — for no effect at all.
     *
     * <p>Each branch returns the filter its own resolution path applies, so the gate and the
     * resolution can never disagree about what is eligible. Branch order mirrors {@code parse()}'s
     * among these parsers; the last two are the choose-chain's "Cancel its effect." followup, which
     * resolves through {@link GameContext#cancelChosenSummonOnStack} for "Choose 1 Summon [of cost
     * N or less]" and through {@link GameContext#cancelStackEntry()} — Summons and auto-abilities —
     * for the rest.
     *
     * <p>What a "that is choosing …" clause asks is read off the board as well:
     * {@link MainWindow#cancelChoiceClause}.
     */
    /**
     * The redirect criteria of {@code effectText}, or {@code null} when it is not one of the
     * "the Summon or ability is now choosing X instead" abilities — see {@link TargetRedirect}.
     *
     * <p>Both members of this family name their own card as the fixed end of the redirect:
     * Faris in its eligibility ("choosing only Faris"), Edge in its destination ("now choosing
     * Edge instead"). Checking that name against {@code source} rather than taking the text at
     * face value is what stops a future card that names a <em>different</em> card from being
     * read as one of these and silently redirecting to the wrong permanent.
     *
     * <p>Used both to gate activation (an ability with no eligible Stack entry has nothing to do
     * and would pay its cost for nothing) and to drive resolution.
     */
    static TargetRedirect targetRedirect(String effectText, CardData source) {
        if (effectText == null || effectText.isBlank() || source == null) return null;
        String text = effectText.trim();

        Matcher self = REDIRECT_CHOOSING_ONLY_SELF.matcher(text);
        if (self.find() && namesSource(self.group("self"), source))
            return TargetRedirect.toChosenForward(self.group("newelem").trim());

        Matcher toSelf = REDIRECT_MY_FORWARD_TO_SELF.matcher(text);
        if (toSelf.find() && namesSource(toSelf.group("newtarget"), source))
            return TargetRedirect.toSource(toSelf.group("elem").trim());

        Matcher onField = REDIRECT_ON_FIELD_TO_SELF.matcher(text);
        if (onField.find() && namesSource(onField.group("newtarget"), source))
            return TargetRedirect.onFieldToSource();

        Matcher freePick = REDIRECT_SINGLE_TARGET_TO_CHOSEN.matcher(text);
        if (freePick.find())
            return TargetRedirect.toAnyChosenCharacter(
                    freePick.group("types").toLowerCase(Locale.ROOT).startsWith("summon")
                            ? TargetRedirect.EntryKind.SUMMON
                            : TargetRedirect.EntryKind.ABILITY);

        return null;
    }

    /** True when {@code printedName} is the source card's own name. */
    private static boolean namesSource(String printedName, CardData source) {
        return printedName != null && printedName.trim().equalsIgnoreCase(source.name());
    }

    /**
     * True when {@code source} is known and {@code printedName} is its name, so the text means this
     * very card ({@link GameContext#powerOf}, {@link GameContext#fieldSlotOf}) rather than the first
     * card of that name on the field. With no source, a caller can only go by the name.
     */
    static boolean namesThisCard(String printedName, CardData source) {
        return source != null && namesSource(printedName, source);
    }

    static Predicate<StackEntry> stackCancelFilter(String effectText, boolean cancellerIsP1) {
        if (effectText == null || effectText.isBlank()) return null;
        String text = effectText.trim();

        Matcher unlessPay = CANCEL_STACK_ENTRY_UNLESS_PAY.matcher(text);
        if (unlessPay.find()) {
            Predicate<StackEntry> filter = parseAbilityTypeFilter(unlessPay.group("types").trim());
            return unlessPay.group("opponents") != null
                    ? filter.and(e -> e.isP1() != cancellerIsP1)
                    : filter;
        }
        Predicate<StackEntry> anyNumber = cancelAnyNumberFilter(text);
        if (anyNumber != null) return anyNumber;
        Matcher onStack = CANCEL_ABILITY_ON_STACK.matcher(text);
        if (onStack.find()) {
            Predicate<StackEntry> filter = parseAbilityTypeFilter(onStack.group("types").trim());
            String tgtFilter = onStack.group("tgtFilter");
            return tgtFilter != null && tgtFilter.toLowerCase(Locale.ROOT).contains("you control")
                    ? withControllerTargetRequirement(filter, cancellerIsP1)
                    : filter;
        }
        Matcher targeting = CANCEL_SUMMON_TARGETING_MY_CHARACTER.matcher(text);
        if (targeting.find()) {
            Predicate<StackEntry> filter = targeting.group("orability") != null
                    ? e -> !e.isExBurstEntry()
                    : StackEntry::isSummon;
            return withControllerTargetRequirement(filter, cancellerIsP1);
        }
        boolean cancelsIt = FOLLOWUP_CANCEL_EFFECT.matcher(text).find();
        Matcher summon = CHOOSE_STACK_SUMMON.matcher(text);
        if (cancelsIt && summon.find()) {
            if (summon.group("cost") == null) return StackEntry::isSummon;
            int     bound  = Integer.parseInt(summon.group("cost"));
            boolean atMost = summon.group("cmp").equalsIgnoreCase("less");
            return e -> e.isSummon() && (atMost ? e.source().cost() <= bound : e.source().cost() >= bound);
        }
        if (cancelsIt || STANDALONE_CANCEL_STACK_ENTRY_PATTERN.matcher(text).find())
            return e -> e.isSummon() || e.isAutoAbility();
        return null;
    }

    /**
     * Parses "Your opponent puts the top N card(s) of his/her deck into the Break Zone
     * [. Draw M card(s)]".
     */
    private static Consumer<GameContext> tryParseOpponentMill(String text) {
        Matcher m = OPPONENT_MILL_PATTERN.matcher(text);
        if (!m.find()) return null;

        String countStr = m.group("count");
        if (countStr == null) countStr = m.group("count2");
        int    mill     = countStr != null ? Integer.parseInt(countStr) : 1;
        String drawStr  = m.group("draw");
        int    draw     = drawStr  != null ? Integer.parseInt(drawStr)  : 0;

        return ctx -> {
            ctx.logEntry("Effect: Opponent mills " + mill + " card(s)"
                    + (draw > 0 ? ", draw " + draw : ""));
            ctx.opponentMillCards(mill);
            if (draw > 0) ctx.drawCards(draw);
        };
    }

    /** Parses "Put the top N card(s) of your deck into the Break Zone." */
    private static Consumer<GameContext> tryParseSelfMill(String text) {
        Matcher m = SELF_MILL_PATTERN.matcher(text);
        if (!m.find()) return null;
        // The mill is only the first half of a "…. Then, <effect>." pair — see the pattern's note.
        // Declining sends the text on to the compound-sentence fallback, which composes both.
        if (SELF_MILL_THEN_CONTINUATION.matcher(text).find()) return null;

        String countStr = m.group("count");
        int    mill     = countStr != null ? Integer.parseInt(countStr) : 1;

        return ctx -> {
            ctx.logEntry("Effect: Mill " + mill + " card(s) into own Break Zone");
            ctx.millCards(mill);
        };
    }

    /**
     * Builds a single {@link RevealClause} from a parsed condition string and
     * action string.  Returns {@code null} if either the condition or the action
     * is not recognised.
     */
    static RevealClause buildRevealClause(Predicate<CardData> condition, String actionText, CardData source) {
        if (condition == null) return null;
        String cardOp = normalizeRevealOp(actionText);
        if (cardOp != null) return new RevealClause(condition, cardOp, null);
        Consumer<GameContext> effect = parse(actionText, source);
        if (effect != null) return new RevealClause(condition, null, effect);
        return null;
    }

    /**
     * Converts a raw condition string (captured from "If it is/has [cond],") into a
     * {@link Predicate} that tests a {@link CardData} against that condition.
     * Supported forms (article and negation handled first):
     * <ul>
     *   <li>"[not] a/an Forward|Backup|Character|Summon|Monster"</li>
     *   <li>"[not] a/an [Element] [type|card]" — element alone, element+type, element+card</li>
     *   <li>"[not] a/an Job X [or Card Name Y]"</li>
     *   <li>"[not] a/an Card Name X"</li>
     *   <li>"[not] a/an Category X [type]"</li>
     * </ul>
     * Returns {@code null} for unrecognised patterns.
     *
     * <p>The Job and Element branches read the printed {@link CardData}, not
     * {@link GameContext#effectiveHasJob} / {@link GameContext#effectiveHasElement}, and that is
     * correct for every caller rather than a gap left open. The predicate is built once at parse
     * time and handed to five sentence shapes, and none of them can present a card whose Job or
     * Element an effect has had the chance to change: the reveal and add-to-hand forms test a card
     * in the deck or the hand, Alba 12-075R's tests one in a Break Zone, Kiros 6-004C's gates on a
     * Category — which nothing mutates — and the play-onto-field form tests a card in the instant
     * it arrives, before anything could stand on it.
     *
     * <p>So this stays zone-agnostic on purpose. Converting it would be a regression, not a
     * completion: the effective accessors are safe only for cards on the field, and handing them a
     * card in hand or deck can return an override belonging to a different copy of the same
     * printing — see the zone note on {@code GameContext.effectiveHasElement}.
     */
    static Predicate<CardData> parseRevealCondition(String cond) {
        cond = cond.trim();
        // "cost 2 or less", "cost 4 or 5", "cost 6 or more" — built by tryParseRevealTopDeck from
        // "When the revealed card's cost is …" (10-072L Shantotto).
        Matcher costM = Pattern.compile("(?i)^cost\\s+(\\d+)(?:\\s+or\\s+(less|more|\\d+))?$").matcher(cond);
        if (costM.matches()) {
            int n = Integer.parseInt(costM.group(1));
            String tail = costM.group(2);
            if (tail == null) return card -> card.cost() == n;
            if (tail.equalsIgnoreCase("less")) return card -> card.cost() <= n;
            if (tail.equalsIgnoreCase("more")) return card -> card.cost() >= n;
            int m = Integer.parseInt(tail);
            return card -> card.cost() == n || card.cost() == m;
        }
        // "an Element other than Ice" (28-029C Shantotto): any Element of the card's that is not X.
        Matcher otherElemM = Pattern.compile(
            "(?i)^an?\\s+Element\\s+other\\s+than\\s+(Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)$").matcher(cond);
        if (otherElemM.matches()) {
            String excluded = otherElemM.group(1);
            return card -> Arrays.stream(card.elements()).anyMatch(e -> !e.equalsIgnoreCase(excluded));
        }
        boolean negated = false;

        // "also a Forward" (12-096H): the card already met the choice's own filter, and "also" adds
        // nothing to the test beyond the type that follows it.
        cond = cond.replaceFirst("(?i)^also\\s+", "");

        Matcher negM = Pattern.compile("(?i)^not\\s+an?\\s+(.+)$").matcher(cond);
        if (negM.matches()) {
            negated = true;
            cond = negM.group(1).trim();
        } else {
            Matcher artM = Pattern.compile("(?i)^an?\\s+(.+)$").matcher(cond);
            if (artM.matches()) cond = artM.group(1).trim();
        }

        Predicate<CardData> pred;

        // 1. "Job X [or [a/an] Card Name Y]"
        Matcher jobM = Pattern.compile(
            "(?i)^Job\\s+(.+?)(?:\\s+or\\s+(?:an?\\s+)?Card\\s+Name\\s+(.+))?$"
        ).matcher(cond);
        if (jobM.matches()) {
            String job  = jobM.group(1).trim();
            String name = jobM.group(2) != null ? jobM.group(2).trim() : null;
            pred = card -> card.hasJob(job)
                    || (name != null && card.name().equalsIgnoreCase(name));
            return negated ? pred.negate() : pred;
        }

        // 2. "Card Name X"
        Matcher nameM = Pattern.compile("(?i)^Card\\s+Name\\s+(.+)$").matcher(cond);
        if (nameM.matches()) {
            String name = nameM.group(1).trim();
            pred = card -> card.name().equalsIgnoreCase(name);
            return negated ? pred.negate() : pred;
        }

        // 3. "Category X [type|card]"
        Matcher catM = Pattern.compile(
            "(?i)^Category\\s+(\\S+)(?:\\s+(Forward|Character|Backup|Summon|Monster|card))?$"
        ).matcher(cond);
        if (catM.matches()) {
            String cat     = catM.group(1).trim();
            String catType = catM.group(2);
            pred = card -> {
                // Through the shared filter, which matches a Category exactly: most of them are
                // Roman numerals, so a substring test answers "Category VII" for a VIII card, and
                // "Category X" for everything from IX to XVI.
                if (!CardFilters.meetsCategoryFilter(card, cat)) return false;
                return catType == null || catType.equalsIgnoreCase("card")
                        || meetsTypeCheck(card, catType);
            };
            return negated ? pred.negate() : pred;
        }

        // 4. "[Element] [type|card] [of cost N [or less|more]]" — element alone, element+type, or
        // element+"card"; the cost bound is the Samurai cycle's ("a Fire Forward of cost 3 or less",
        // 17-009C and its five Element siblings), read the way the type branch below reads it.
        Matcher elemM = Pattern.compile(
            "(?i)^(Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)" +
            "(?:\\s+(Forward|Character|Backup|Summon|Monster|card))?" +
            "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)(?:\\s+or\\s+(?<cmp>less|more))?)?$"
        ).matcher(cond);
        if (elemM.matches()) {
            String elem     = elemM.group(1);
            String elemType = elemM.group(2);
            int cost        = elemM.group("cost") != null ? Integer.parseInt(elemM.group("cost")) : -1;
            String cmp      = elemM.group("cmp");
            pred = card -> {
                if (!card.containsElement(elem)) return false;
                if (cost >= 0 && !(cmp == null ? card.cost() == cost
                        : cmp.equalsIgnoreCase("less") ? card.cost() <= cost : card.cost() >= cost))
                    return false;
                return elemType == null || elemType.equalsIgnoreCase("card")
                        || meetsTypeCheck(card, elemType);
            };
            return negated ? pred.negate() : pred;
        }

        // 5. Simple type, or a union of two — "If it is a Summon or Monster, draw 4 cards"
        // (19-069R Emperor (FFL), the corpus's only type disjunction). Without the second arm the
        // whole ability was declined by tryParseRevealTopDeck, which requires every clause to
        // build, and tryParseAllFieldEffect took it instead: the opponent's board was dulled and
        // frozen unconditionally, off a branch that had not been chosen.
        // An optional cost bound — "a Forward of cost 3 or less" (14-106H Golbez) — applies to the
        // whole union. Unread, it declined the reveal and tryParsePlaySourceOntoField took "play it
        // onto the field" as Golbez returning from the Break Zone.
        Matcher typeM = Pattern.compile(
            "(?i)^(Forward|Character|Backup|Summon|Monster)" +
            "(?:\\s+or\\s+(?:an?\\s+)?(?<or>Forward|Character|Backup|Summon|Monster))?" +
            "(?:\\s+of\\s+cost\\s+(?<cost>\\d+)(?:\\s+or\\s+(?<cmp>less|more))?)?$"
        ).matcher(cond);
        if (typeM.matches()) {
            String type   = typeM.group(1);
            String orType = typeM.group("or");
            int cost      = typeM.group("cost") != null ? Integer.parseInt(typeM.group("cost")) : -1;
            String cmp    = typeM.group("cmp");
            Predicate<CardData> costOk = card -> cost < 0
                    || (cmp == null ? card.cost() == cost
                        : cmp.equalsIgnoreCase("less") ? card.cost() <= cost : card.cost() >= cost);
            pred = card -> (meetsTypeCheck(card, type)
                    || (orType != null && meetsTypeCheck(card, orType))) && costOk.test(card);
            return negated ? pred.negate() : pred;
        }

        return null;
    }

    static boolean meetsTypeCheck(CardData card, String type) {
        return switch (type.toLowerCase(Locale.ROOT)) {
            case "forward"   -> card.isForward();
            case "backup"    -> card.isBackup();
            case "character" -> card.isForward() || card.isBackup() || card.isMonster();
            case "summon"    -> card.isSummon();
            case "monster"   -> card.isMonster();
            default          -> false;
        };
    }

    /**
     * Returns a card-op code if {@code raw} is an action that directly places the
     * revealed card ("play it onto the field [dull]", "add it to your hand",
     * "put it into the Break Zone").  Returns {@code null} for all other actions
     * (standalone effects like "draw N cards", "deal X damage …"), which are then
     * parsed by the main {@link #parse} chain.
     */
    private static String normalizeRevealOp(String raw) {
        if (raw == null) return null;
        String lo = raw.trim().toLowerCase(Locale.ROOT);
        // Compound actions that involve selecting another card first are handled by parse(),
        // not treated as simple "place revealed card" ops.
        if (lo.contains("select") || lo.contains("choose") || lo.startsWith("your opponent")) return null;
        if (lo.contains("field") && lo.contains("dull")) return "playOntoFieldDull";
        // "you may play it onto the field" — 14-106H Golbez, 14-057H Rosa, 15-035H Setzer, 16-020L Luso
        if (lo.contains("field") && lo.startsWith("you may")) return "mayPlayOntoField";
        if (lo.contains("field"))  return "playOntoField";
        if (lo.contains("hand"))   return "addToHand";
        if (lo.contains("break"))  return "putToBreakZone";
        // "you may pay the cost and cast it" (7-127L Yuna) — not free, unlike "without paying the cost".
        if (lo.contains("cast") && lo.contains("pay the cost")) return "castSummonPaid";
        if (lo.contains("cast") && lo.contains("cost")) return "castSummonFree";
        return null;
    }

    /**
     * Whether a field ability is live for a controller who has received {@code controllerDamage}
     * points of damage — the "Damage N --" prefix that {@code CardData.parseFieldAbilities} strips
     * into {@link FieldAbility#damageThreshold()}.
     *
     * <p>Every protection scan below runs through this. They used to read {@code effectText()}
     * alone, which made a gated protection permanent: 11-011R Dadaluma's "Damage 3 -- Dadaluma
     * gains … 'Dadaluma cannot become dull by your opponent's Summons or abilities.'" turned away
     * a dull from turn one. Seven printings in the corpus gate a protection this way (Dadaluma,
     * 17-066C Cardian, 18-019R Weiss, 18-079R Fujin, 18-083R Raijin, 22-104R Folka), and every one
     * of them was always on.
     *
     * <p>{@code controllerDamage} is the damage received by the player controlling {@code card},
     * not by whoever is pointing an effect at it — the prefix is about its own controller.
     */
    static boolean fieldAbilityGateMet(FieldAbility fa, int controllerDamage) {
        return fa.damageThreshold() <= 0 || controllerDamage >= fa.damageThreshold();
    }

    /**
     * Returns {@code true} if the card has a permanent field ability of the form
     * "[CardName] cannot become dull by your opponent's Summons or abilities."
     *
     * @param controllerDamage damage received by the player controlling {@code card}, so a
     *                         "Damage N --" gate on the ability is honoured (see
     *                         {@link #fieldAbilityGateMet})
     */
    static boolean hasCannotBeDulledByOppFieldAbility(CardData card, int controllerDamage) {
        for (FieldAbility fa : card.fieldAbilities()) {
            if (!fieldAbilityGateMet(fa, controllerDamage)) continue;
            Matcher m = STANDALONE_NAMED_CANNOT_BECOME_DULL_OPP.matcher(fa.effectText());
            if (m.find() && m.group("name").trim().equalsIgnoreCase(card.name())) return true;
        }
        return false;
    }

    /**
     * Returns {@code true} if the card has a permanent field ability of the form
     * "[CardName] cannot be returned to its owner's hand by [your] opponent's Summons or abilities."
     *
     * @param controllerDamage damage received by the player controlling {@code card}
     */
    static boolean hasCannotBeReturnedToHandByOppFieldAbility(CardData card, int controllerDamage) {
        for (FieldAbility fa : card.fieldAbilities()) {
            if (!fieldAbilityGateMet(fa, controllerDamage)) continue;
            Matcher m = STANDALONE_NAMED_CANNOT_BE_RETURNED_TO_HAND_OPP.matcher(fa.effectText());
            if (m.find() && m.group("name").trim().equalsIgnoreCase(card.name())) return true;
        }
        return false;
    }

    /**
     * Returns {@code true} if the card has the blanket field ability
     * "Characters you control cannot be returned to their owner's hand by your opponent's
     * Summons or abilities." (protects every character its controller controls).
     */
    static boolean hasCharactersCannotBeReturnedFieldAbility(CardData card) {
        for (FieldAbility fa : card.fieldAbilities()) {
            if (STANDALONE_CHARACTERS_CANNOT_BE_RETURNED_TO_HAND_OPP.matcher(fa.effectText()).find()) return true;
        }
        return false;
    }

    /**
     * Returns {@code true} if the card has a permanent field ability of the form
     * "[CardName] cannot be put into the Break Zone by [your] opponent's Summons or abilities."
     *
     * @param controllerDamage damage received by the player controlling {@code card}
     */
    static boolean hasCannotBePutIntoBzByOppFieldAbility(CardData card, int controllerDamage) {
        for (FieldAbility fa : card.fieldAbilities()) {
            if (!fieldAbilityGateMet(fa, controllerDamage)) continue;
            Matcher m = STANDALONE_NAMED_CANNOT_BE_PUT_INTO_BZ_OPP.matcher(fa.effectText());
            if (m.find() && m.group("name").trim().equalsIgnoreCase(card.name())) return true;
        }
        return false;
    }

    /**
     * Maps a quoted granted-ability string to the trait that enforces it, or {@code null}
     * when the quote is not a recognized protection grant.
     */
    private static CardData.Trait quotedProtectionTrait(String quote) {
        String q = quote.toLowerCase(Locale.ROOT);
        if (q.contains("cannot become dull"))                 return CardData.Trait.CANNOT_BE_DULLED_BY_OPP;
        if (q.contains("cannot be returned to its owner"))    return CardData.Trait.CANNOT_BE_RETURNED_TO_HAND_BY_OPP;
        if (q.contains("cannot be decreased"))                return CardData.Trait.POWER_CANNOT_BE_DECREASED_BY_OPP;
        return null;
    }

    /**
     * Parses each quote in {@code quotesRaw} into a protection trait and adds it to
     * {@code traits}. Returns {@code false} (leaving the text unparsed) when any quote
     * is not a recognized protection grant.
     */
    /**
     * The traits enforcing every granted ability in {@code grants} — the quoted blob of an
     * "… gain &lt;grants&gt; until the end of the turn" clause, delimiters included — or
     * {@code null} when any of them is not a recognized protection.
     *
     * <p>Two quoting styles are in the corpus and they cannot be read the same way. Double quotes
     * delimit reliably, so a blob containing one is split with {@link ActionResolverPatterns#QUOTED_GRANT}
     * (23-039R Asura grants two that way). 10-076H Titan quotes with {@code '}, which is also the
     * apostrophe in "your opponent's" — there is no delimiter to split on, so that blob is taken
     * whole with its outer quotes trimmed. No printing mixes the two.
     *
     * <p>Declining beats granting part of the clause: "cannot be broken" and "cannot be chosen"
     * are printed in the same shape and have no trait here, and a card that silently granted
     * nothing would look like it had resolved.
     */
    static EnumSet<CardData.Trait> grantedProtectionTraits(String grants) {
        String blob = grants.trim();
        EnumSet<CardData.Trait> traits = EnumSet.noneOf(CardData.Trait.class);
        if (blob.indexOf('"') >= 0) {
            if (!addQuotedProtectionTraits(blob, traits)) return null;
        } else {
            CardData.Trait tr = quotedProtectionTrait(blob.replaceAll("^'|'$", "").trim());
            if (tr == null) return null;
            traits.add(tr);
        }
        return traits.isEmpty() ? null : traits;
    }

    static boolean addQuotedProtectionTraits(String quotesRaw, EnumSet<CardData.Trait> traits) {
        Matcher qm = QUOTED_GRANT.matcher(quotesRaw);
        while (qm.find()) {
            CardData.Trait tr = quotedProtectionTrait(qm.group(1));
            if (tr == null) return false;
            traits.add(tr);
        }
        return true;
    }

    /**
     * Drops a leading EX Burst marker from {@code effectText}, in either form card text carries it:
     * the tagged {@code [[ex]]EX BURST[[/]]} and the bare {@code EX BURST} that survives when
     * {@link CardData#summonEffect()} strips only the opening tag.
     *
     * <p>The marker says how a Summon <em>may</em> resolve, not what it does, so it is never part of
     * the effect. {@code parse()} drops it before matching; the game log drops it before printing,
     * but only when the card did not in fact resolve off an EX Burst — there it is the whole story.
     */
    /**
     * {@code effectText} with its "If [name] results from an EX Burst, &lt;alt&gt; instead."
     * sentence resolved for the resolution actually happening: dropped when {@code isExBurst} is
     * false, and folded in over the clause it replaces when it is true.
     *
     * <p>For display only — the log line and the stack window's summary. Resolution goes through
     * {@link ActionResolverPatterns#FOLLOWUP_INSTEAD_EXBURST} and picks its branch at run time;
     * this says the same thing in the one place the player reads. Printing the card as-written
     * named both readings at once, so 14-108C Leviathan announced "Return it to its owner's hand"
     * and "return it to its owner's hand and draw 1 card instead" on a cast that was only ever
     * going to do the first.
     *
     * <p>Returns {@code effectText} unchanged when there is no such sentence, which is all but
     * seven cards in the corpus, and also when the sentence is not the last thing in the text.
     * 7-084C Yojimbo is the one printing of that shape — "…the former gains +3000 power until the
     * end of the turn instead. Then, each Forward deals damage equal to its power to the other." —
     * and which earlier clause the alternative replaces is not recoverable from the wording: the
     * trailing "Then, …" restates a sentence the base already has. Rewriting it either duplicated
     * that sentence or dropped the wrong one, so it is shown as printed and the player reads the
     * card. The other six all end on the alternative and rewrite cleanly.
     *
     * @param source the card, for the name-with-a-period escaping the sentence split needs
     */
    public static String resolveExBurstInstead(String effectText, CardData source, boolean isExBurst) {
        if (effectText == null) return null;
        Matcher m = EX_BURST_INSTEAD_SENTENCE.matcher(effectText);
        if (!m.find()) return effectText;
        if (!effectText.substring(m.end()).isBlank()) return effectText;

        String head = effectText.substring(0, m.start()).trim();
        if (!isExBurst) return head;

        String alt = m.group("alt").trim();
        String swapped = insteadVariant(head, alt, source);
        // A single-sentence head has no earlier clause to keep, so the alternative stands alone.
        return swapped != null ? swapped
                : Character.toUpperCase(alt.charAt(0)) + alt.substring(1) + ".";
    }

    public static String stripExBurstPrefix(String effectText) {
        if (effectText == null) return null;
        // \b after BURST is what keeps this a marker strip. Without it the plural in a clause that
        // opens "EX Bursts of cards put into the Damage Zone …" (6-017C Bahamut's second half)
        // reads as the marker plus a stray "s", and nothing matches what is left.
        return effectText
                .replaceFirst("(?i)^(?:\\[\\[ex\\]\\])?\\s*EX\\s+BURST\\b\\s*(?:\\[\\[/\\]\\])?\\s*", "")
                .trim();
    }

    /**
     * What a Summon must be able to choose on the field for casting it to accomplish anything —
     * or {@code null} when casting it is worth something no matter what is out there.
     *
     * <p>Answered for the AI, which otherwise spends CP on a Summon that resolves into an empty
     * board and does nothing at all. It is deliberately conservative in one direction: a Summon it
     * cannot read is reported as {@code null} and stays castable, because declining to cast a card
     * that would have worked is a worse mistake than the one being fixed.
     *
     * <p>That is also why the follow-up sentences are examined. Of the Summons opening with a
     * mandatory choice, roughly a third carry a clause that stands on its own — "Draw 1 card", "All
     * the Fire Forwards you control gain +2000 power" — and those are still worth casting into an
     * empty board. Only a Summon whose every remaining sentence points back at the chosen card is
     * reported here.
     */
    public static SummonTargetNeed summonTargetRequirement(String effectText) {
        if (effectText == null) return null;
        String text = stripExBurstPrefix(effectText);
        Matcher m = OPENING_MANDATORY_CHOICE.matcher(text);
        if (!m.find()) return null;

        String what = m.group("what");
        // A choice naming a zone other than the field ("in your Break Zone", "from your hand") is
        // not answered by what is on the board, so this cannot speak to it.
        if (what.matches("(?i).*\\b(?:Break\\s+Zone|hand|deck|removed\\s+from\\s+the\\s+game)\\b.*"))
            return null;

        Matcher kind = CHOSEN_CARD_KIND.matcher(what);
        boolean forwards = false, backups = false, monsters = false;
        while (kind.find()) {
            String k = kind.group(1).toLowerCase();
            if (k.startsWith("character")) { forwards = backups = monsters = true; }
            else if (k.startsWith("forward")) forwards = true;
            else if (k.startsWith("backup"))  backups  = true;
            else if (k.startsWith("monster")) monsters = true;
        }
        if (!forwards && !backups && !monsters) return null;

        // Every sentence after the choice has to be about what was chosen. One that is not happens
        // regardless, and the Summon is worth casting for it alone.
        for (String sentence : text.substring(m.end()).split("(?<=[.!])\\s+")) {
            if (sentence.isBlank()) continue;
            if (!REFERS_TO_CHOSEN.matcher(sentence).find()) return null;
        }

        boolean ownOnly = what.matches("(?i).*\\byou\\s+control\\b.*");
        boolean oppOnly = what.matches("(?i).*\\bopponent\\s+controls?\\b.*");
        return new SummonTargetNeed(forwards, backups, monsters,
                ownOnly && !oppOnly, oppOnly && !ownOnly);
    }

    /**
     * The field cards that would satisfy a Summon's mandatory choice.
     *
     * @param forwards  a Forward would answer the choice
     * @param backups   a Backup would
     * @param monsters  a Monster would
     * @param ownOnly   the choice is restricted to the caster's own field
     * @param oppOnly   the choice is restricted to their opponent's field
     */
    public record SummonTargetNeed(boolean forwards, boolean backups, boolean monsters,
            boolean ownOnly, boolean oppOnly) {}

    /** Returns {@code true} if the effect text matches a "cancel 1 auto-ability" summon effect. */
    public static boolean cancelsAutoAbility(String effectText) {
        return CANCEL_AUTO_ABILITY_DAMAGE_IF_FORWARD.matcher(effectText.trim()).find();
    }

    public static boolean hasPlayerCannotCastSummonsFieldAbility(CardData card) {
        for (FieldAbility fa : card.fieldAbilities()) {
            if (PLAYERS_CANNOT_CAST_SUMMONS.matcher(fa.effectText().trim()).matches()) return true;
        }
        return false;
    }

    /** Returns {@code true} if the card has the "BZ Summons cannot be removed by opponent" field ability. */
    public static boolean hasBzSummonRfgProtection(CardData card) {
        for (FieldAbility fa : card.fieldAbilities())
            if (FA_BZ_SUMMONS_PROTECTED_FROM_OPP_RFG.matcher(fa.effectText()).find()) return true;
        return false;
    }

    /**
     * Returns {@code true} if the card has the "all cards in your Break Zone cannot be removed from
     * the game by your opponent's Summons or abilities" field ability (Lenna 18-100L,
     * Ultimecia 22-073L) — the every-card widening of {@link #hasBzSummonRfgProtection}.
     */
    public static boolean hasBzCardRfgProtection(CardData card) {
        for (FieldAbility fa : card.fieldAbilities())
            if (FA_BZ_CARDS_PROTECTED_FROM_OPP_RFG.matcher(fa.effectText()).find()) return true;
        return false;
    }

    /**
     * Returns {@code true} if the card has the "all cards in your Break Zone cannot be chosen by
     * your opponent's Summons or abilities" field ability (Kalmia 18-090R).
     */
    public static boolean hasBzCardChoiceProtection(CardData card) {
        for (FieldAbility fa : card.fieldAbilities())
            if (FA_BZ_CARDS_PROTECTED_FROM_OPP_CHOICE.matcher(fa.effectText()).find()) return true;
        return false;
    }

    /**
     * Returns {@code true} if the card has a field ability of the form
     * "[CardName] cannot be chosen by Summons." — i.e., a permanent self-targeting
     * immunity to any Summon while the card is on the field.
     */
    static boolean hasCannotBeChosenByAnySummonFieldAbility(CardData card, int controllerDamage) {
        for (FieldAbility fa : card.fieldAbilities()) {
            if (!fieldAbilityGateMet(fa, controllerDamage)) continue;
            Matcher m = STANDALONE_NAMED_CANNOT_BE_CHOSEN_ANY_SUMMON.matcher(fa.effectText());
            if (m.find() && m.group("name").trim().equalsIgnoreCase(card.name())) return true;
        }
        return false;
    }

    /**
     * Whether {@code card} prints "[Self] cannot be chosen by [your] opponent's Summons/abilities."
     * as a standing field ability covering {@code bySummon} — Terra 1-046H, Seiryu 16-049R and the
     * 23 other printings of the same sentence.
     *
     * <p>The opponent-scoped sibling of {@link #hasCannotBeChosenByAnySummonFieldAbility}. Both are
     * read per choice rather than applied once, because the immunity lasts exactly as long as the
     * card is on the field. The scope word decides which half of the question it answers: a
     * printing naming only Summons does not stop an ability, and the other way round.
     *
     * <p>Self-named, checked by equality: a card's own name in its own text means that card, so a
     * second printing sharing the name is not covered by this one.
     */
    static boolean hasCannotBeChosenByOppFieldAbility(CardData card, boolean bySummon, int controllerDamage) {
        if (card == null) return false;
        for (FieldAbility fa : card.fieldAbilities()) {
            if (!fieldAbilityGateMet(fa, controllerDamage)) continue;
            Matcher m = FA_SELF_CANNOT_BE_CHOSEN_BY_OPP.matcher(fa.effectText().trim());
            if (!m.matches() || !m.group("name").trim().equalsIgnoreCase(card.name())) continue;
            String scope = m.group("scope").toLowerCase(Locale.ROOT);
            if (bySummon ? scope.contains("summon") : scope.contains("abilit")) return true;
        }
        return false;
    }

    /**
     * Whether {@code card} prints "[Self] cannot be chosen by Summons/abilities." with no player
     * named, as a standing field ability covering {@code bySummon} — The Scions of the Seventh Dawn
     * PR-150.
     *
     * <p>The unqualified twin of {@link #hasCannotBeChosenByOppFieldAbility}, and read the same way
     * per choice rather than applied once. The scope word answers the same half-question; what
     * differs is who is bound, so this seeds the symmetric shields and that one the opponent-scoped
     * ones. Naming no player, it stops the card's own controller choosing it too.
     *
     * <p>Self-named and checked by equality, like the rest of the family.
     */
    static boolean hasCannotBeChosenByAnyFieldAbility(CardData card, boolean bySummon, int controllerDamage) {
        if (card == null) return false;
        for (FieldAbility fa : card.fieldAbilities()) {
            if (!fieldAbilityGateMet(fa, controllerDamage)) continue;
            Matcher m = FA_SELF_CANNOT_BE_CHOSEN_BY_ANY.matcher(fa.effectText().trim());
            if (!m.matches() || !m.group("name").trim().equalsIgnoreCase(card.name())) continue;
            String scope = m.group("scope").toLowerCase(Locale.ROOT);
            if (bySummon ? scope.contains("summon") : scope.contains("abilit")) return true;
        }
        return false;
    }

    /**
     * Whether {@code card} prints "[its own name] cannot be chosen by EX Bursts." — 30-083H Ravana,
     * Savior of the Gnath. Read while an EX Burst resolves, beside 21-061H Ursula's turn-scoped form.
     */
    static boolean hasCannotBeChosenByExBurstsFieldAbility(CardData card) {
        for (FieldAbility fa : card.fieldAbilities()) {
            Matcher m = STANDALONE_NAMED_CANNOT_BE_CHOSEN_BY_EX_BURSTS.matcher(fa.effectText().trim());
            if (m.matches() && m.group("name").trim().equalsIgnoreCase(card.name())) return true;
        }
        return false;
    }

    /**
     * Whether {@code card} prints "[its own name] cannot be chosen by your opponent's abilities of
     * Characters with the named Job." — Jack Garland 27-111L. Which Job that is lives on the board,
     * so {@link MainWindow#shieldedFromNamedJobAbility} is the reader that decides.
     */
    static boolean hasCannotBeChosenByNamedJobAbilitiesFieldAbility(CardData card) {
        for (FieldAbility fa : card.fieldAbilities()) {
            Matcher m = FA_SELF_CANNOT_BE_CHOSEN_BY_NAMED_JOB_ABILITIES.matcher(fa.effectText().trim());
            if (m.matches() && m.group("name").trim().equalsIgnoreCase(card.name())) return true;
        }
        return false;
    }

    /**
     * Returns {@code true} if the card has a field ability of the form
     * "[CardName] cannot be chosen by Summons or abilities that share its Element."
     * Immunity is evaluated dynamically against the resolving card's element.
     */
    static boolean hasCannotBeChosenByOwnElementFieldAbility(CardData card) {
        return hasCannotBeChosenByOwnElementFieldAbility(card, false);
    }

    /** As above; with {@code byOpponent}, the "your opponent's Summons or abilities" printing (18-047H Bartz). */
    static boolean hasCannotBeChosenByOwnElementFieldAbility(CardData card, boolean byOpponent) {
        for (FieldAbility fa : card.fieldAbilities()) {
            Matcher m = STANDALONE_NAMED_CANNOT_BE_CHOSEN_BY_OWN_ELEMENT.matcher(fa.effectText());
            if (m.find() && (m.group("opp") != null) == byOpponent && m.group("name").trim().equalsIgnoreCase(card.name())) return true;
        }
        return false;
    }

    /**
     * The Element whose Summons and abilities may not choose {@code card}, read off a field
     * ability of the form "[CardName] cannot be chosen by [Element] Summons or [Element]
     * abilities" (Royal Ripeness 5-007H); {@code null} when the card prints no such shield.
     *
     * <p>Self-named like the rest of this family: the text has to name its own carrier, so a
     * granted copy naming someone else does not shield the card holding it.
     */
    static String cannotBeChosenByElementFieldAbility(CardData card) {
        for (FieldAbility fa : card.fieldAbilities()) {
            Matcher m = STANDALONE_NAMED_CANNOT_BE_CHOSEN_BY_ELEMENT.matcher(fa.effectText());
            if (m.find() && m.group("name").trim().equalsIgnoreCase(card.name()))
                return cap(m.group("element"));
        }
        return null;
    }

    /**
     * Returns {@code true} if the card has a field ability of the form
     * "[CardName] cannot be chosen by a Multi-Element Forward's ability."
     * Whether the immunity applies is decided per resolution, against the resolving card.
     */
    static boolean hasCannotBeChosenByMultiElementForwardAbility(CardData card) {
        for (FieldAbility fa : card.fieldAbilities()) {
            Matcher m = STANDALONE_NAMED_CANNOT_BE_CHOSEN_BY_MULTI_ELEMENT_FORWARD.matcher(fa.effectText());
            if (m.find() && m.group("name").trim().equalsIgnoreCase(card.name())) return true;
        }
        return false;
    }

    /**
     * Strips a leading "You can only cast [Name] during your turn / Main Phase." sentence.
     *
     * <p>The restriction is read off the card into a {@link CastRestriction} and enforced when the
     * card is cast, so by the time the effect resolves it is a sentence the effect parsers have to
     * step over rather than anything they act on. Leaving it in front is what made Syldra 29-101H
     * unparseable while the identical effect on a card without the restriction parsed fine.
     */
    static String stripCastTimingPrefix(String text) {
        if (text == null) return null;
        return text.trim().replaceFirst(
                "(?i)^You\\s+can\\s+only\\s+cast\\s+[^.]+?\\s+during\\s+your\\s+(?:turn|Main\\s+Phase)[.!]?\\s*",
                "").trim();
    }

    static String cap(String s) {
        if (s == null || s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase();
    }

    /**
     * Normalises an element clause -- one name, or a list such as "Fire, Earth or Water" -- into
     * the bar-separated form {@link CardFilters#meetsElementFilter} reads.
     *
     * <p>Each term goes through {@link #cap} for the reason a single element always has: the card
     * text's capitalisation is not guaranteed and the filter compares against canonical names.
     */
    static String elementListFilter(String clause) {
        if (clause == null) return null;
        StringBuilder sb = new StringBuilder();
        for (String e : clause.split("(?i)\\s*,\\s*|\\s+or\\s+")) {
            if (e.isBlank()) continue;
            if (sb.length() > 0) sb.append('|');
            sb.append(cap(e.trim()));
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    /** Appends {@code term} ("Job X" or "Card Name X") to the appropriate pipe-separated list. */
    static void appendFilterTerm(StringBuilder jobs, StringBuilder names, String term) {
        if (term == null || term.isBlank()) return;
        String trimmed = term.trim();
        Matcher jm = Pattern.compile("(?i)^Job\\s+(?<val>.+)$").matcher(trimmed);
        Matcher nm = Pattern.compile("(?i)^Card\\s+Name\\s+(?<val>.+)$").matcher(trimmed);
        if (jm.matches()) {
            if (jobs.length() > 0)  jobs.append('|');
            jobs.append(jm.group("val").trim());
        } else if (nm.matches()) {
            if (names.length() > 0) names.append('|');
            names.append(nm.group("val").trim());
        }
    }

    /**
     * Parses the standalone "Name 1 Job" — Jack Garland 27-111L's entry trigger.
     *
     * <p>The named Job is recorded against {@code source}, which is the whole point of this
     * printing: Jack Garland names a Job here and reads it back in two later abilities, where
     * every other printing of "name 1 Job" spends it in the sentence that names it.
     * {@link ActionResolverState#tryParseNamedJobReference} is the reader.
     */
    /**
     * A Job token used only to check, at parse time, that the text would read once a Job is
     * substituted into it. Never reaches a log or the board: the consumer built with it is
     * discarded, and the one that runs is built from the Job actually named.
     */
    static final String PLACEHOLDER_JOB = "Knight";

    /**
     * {@code text} with "&lt;noun&gt; with the named Job" rewritten to "Job &lt;job&gt;
     * &lt;noun&gt;" — the spelling the choose grammar already reads.
     */
    static String namedJobText(String text, String job) {
        return NAMED_JOB_REFERENCE.matcher(text)
                .replaceAll("Job " + Matcher.quoteReplacement(job) + " ${noun}");
    }

    private static Consumer<GameContext> tryParseNameJob(String text, CardData source) {
        if (!NAME_JOB_STANDALONE.matcher(text.trim()).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Name 1 Job");
            // The naming card is the one that punishes the named Job, so an AI shortlists the
            // Jobs across the table rather than its own — see selectJobNamedAgainstOpponent.
            String job = ctx.selectJobNamedAgainstOpponent();
            if (job == null || job.isBlank()) return;
            ctx.logEntry("Named Job: " + job);
            if (source != null) ctx.recordNamedJob(source, job);
        };
    }

    static java.util.Set<String> parseExcludeElements(String excludeStr) {
        if (excludeStr == null || excludeStr.isBlank()) return java.util.Collections.emptySet();
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (String part : excludeStr.split("(?i)\\s+(?:or|and)\\s+|,\\s*"))
            out.add(part.trim());
        return out;
    }

    /**
     * Parses Gogo's "Mimic" — delegates to {@link GameContext#useSpecialAbilityUsedThisTurn}, which
     * lets the acting player replay a special ability used this turn (name-substituted to the mimic).
     */
    private static Consumer<GameContext> tryParseUseSpecialAbilityUsedThisTurn(String text, CardData source) {
        Matcher m = USE_SPECIAL_ABILITY_USED_THIS_TURN.matcher(text.trim());
        if (!m.matches()) return null;
        String excluded = m.group("excluded");
        String excludedName = excluded == null ? null : excluded.trim();
        return ctx -> ctx.useSpecialAbilityUsedThisTurn(source, excludedName);
    }

    /**
     * {@code effectText} re-pointed from the card that printed it at the card now using it: every
     * mention of {@code printedName} becomes {@code userName}.
     *
     * <p>An ability lent across cards keeps naming its original owner — Odin (XVI) 24-112L's Iron
     * Flash reads "Activate Odin (XVI). Odin (XVI) can attack once more this turn.", and a card
     * that borrowed it would activate an Odin that is not on the field. Both borrowers do the same
     * rewrite: Gogo's Mimic, replaying a special used this turn, and Clive 26-005H, holding the
     * specials of the Eikons removed from the game.
     *
     * <p>Literal replacement, not word-bounded: the printed names this sees are full card names
     * (parentheses and all), and the resolver matches them the same way.
     *
     * <p>Returns the text unchanged when the two names are equal, so a card borrowing from a copy
     * of itself is a no-op rather than a self-substitution.
     */
    static String substituteSourceName(String effectText, String printedName, String userName) {
        if (effectText == null || printedName == null || userName == null) return effectText;
        if (printedName.equals(userName)) return effectText;
        return effectText.replace(printedName, userName);
    }

    /** True when {@code text} is Gogo's "Mimic" effect (see {@link #USE_SPECIAL_ABILITY_USED_THIS_TURN}). */
    static boolean isUseSpecialAbilityUsedThisTurnEffect(String text) {
        return text != null && USE_SPECIAL_ABILITY_USED_THIS_TURN.matcher(text.trim()).matches();
    }

    /**
     * True when a captured {@code verb} group is the "Reveal" wording rather than "Look at".
     * Reveal shows the cards to both players; look at keeps them private to the controller.
     */
    static boolean isRevealWording(String verb) {
        return verb != null && verb.trim().toLowerCase(Locale.ROOT).startsWith("reveal");
    }

    /**
     * Names the add-1-to-hand look for the pattern-reporting helpers.  Callers check the parser
     * first, so any text left after the clause is the EX Burst rider it accepted.
     */
    private static String lookAddToHandRestBottomPatternName(String text) {
        Matcher m = LOOK_TOP_DECK_ADD_TO_HAND_REST_BOTTOM.matcher(text);
        return m.find() && !text.substring(m.end()).trim().isEmpty()
                ? "LookTopDeckAddToHandRestBottom + AddedCardExBurst"
                : "LookTopDeckAddToHandRestBottom";
    }

    /**
     * Chains a trailing "Then, [effect]" sentence onto an already-parsed primary effect.
     * The ordering dialogs this follows are modal, so the follow-on effect runs only once the
     * player has finished with the primary one.
     *
     * @param base   the parsed primary effect
     * @param tail   the text following the primary clause's match
     * @param source the card that owns the ability
     * @return {@code base} when {@code tail} holds no "Then," sentence; {@code base} followed by
     *         the parsed sentence when it is understood; {@code null} when it is not — a
     *         half-understood ability is reported as unparsed rather than silently dropping half
     *         of what the card does
     */
    static Consumer<GameContext> appendThenClause(
            Consumer<GameContext> base, String tail, CardData source) {
        Matcher m = TRAILING_THEN_CLAUSE.matcher(tail);
        if (!m.matches()) return base;
        Consumer<GameContext> then = parse(m.group("rest").trim(), source);
        return then == null ? null : base.andThen(then);
    }

    /**
     * Describes Kefka's counter burn with the payoff's own description, which is what says what the
     * chosen Forwards are actually dealt. Read at a representative count — the sentence the payoff
     * chain sees differs from turn to turn only in that number.
     */
    private static String removeAnyCountersDescription(String effectText, CardData source) {
        Matcher m = REMOVE_ANY_COUNTERS_THEN_CHOOSE_SAME_NUMBER.matcher(effectText.trim());
        if (!m.matches()) return "RemoveAnyCountersThenChooseSameNumber";
        String inner = fullDescription(
                "choose up to 2 " + m.group("noun").trim() + ". " + m.group("tail").trim(), source);
        return "RemoveAnyCountersThenChooseSameNumber"
                + (inner != null ? " / " + inner : "");
    }

    /** The discard sibling of {@link #removeAnyCountersDescription}, described the same way. */
    private static String discardAnyNumberDescription(String effectText, CardData source) {
        Matcher m = DISCARD_ANY_NUMBER_THEN_CHOOSE_SAME_NUMBER.matcher(effectText.trim());
        if (!m.matches()) return "DiscardAnyNumberThenChooseSameNumber";
        String inner = fullDescription(
                "choose up to 2 " + m.group("noun").trim() + ". " + m.group("tail").trim(), source);
        return "DiscardAnyNumberThenChooseSameNumber"
                + (inner != null ? " / " + inner : "");
    }

    /**
     * Names the Break Zone removal, telling the bare removal apart from the two payoffs that can
     * trail it — Kefka's counter rider, and any other "Then, …" sentence the chain understands.
     */
    private static String removeFromBreakZonePatternName(String effectText) {
        Matcher m = REMOVE_FROM_BREAK_ZONE_FROM_GAME.matcher(effectText.trim());
        if (!m.lookingAt()) return "RemoveFromBreakZoneFromGame";
        String tail = effectText.trim().substring(m.end()).trim();
        if (tail.isEmpty()) return "RemoveFromBreakZoneFromGame";
        if (THEN_PLACE_COUNTERS_PER_CARD_REMOVED.matcher(tail).matches())
            return "RemoveFromBreakZoneFromGame + PlaceCountersPerCardRemoved";
        if (IF_N_REMOVED_BY_THIS_EFFECT.matcher(tail).matches())
            return "RemoveFromBreakZoneFromGame + IfNRemoved";
        // Mirrors the branch parse() reads at this position — 21-023L Ultimecia. Without it the
        // ability was named for the tail it does not have, "+ Then".
        if (WHEN_REMOVED_CHOOSE_SAME_NUMBER.matcher(tail).matches())
            return "RemoveFromBreakZoneFromGame + ChooseSameNumberRemoved";
        return "RemoveFromBreakZoneFromGame + Then";
    }

    /** {@link #removeFromBreakZonePatternName} with the trailing sentence's own description. */
    private static String removeFromBreakZoneDescription(String effectText, CardData source) {
        Matcher m = REMOVE_FROM_BREAK_ZONE_FROM_GAME.matcher(effectText.trim());
        if (!m.lookingAt()) return "RemoveFromBreakZoneFromGame";
        String tail = effectText.trim().substring(m.end()).trim();
        if (tail.isEmpty() || THEN_PLACE_COUNTERS_PER_CARD_REMOVED.matcher(tail).matches())
            return removeFromBreakZonePatternName(effectText);
        Matcher counted = IF_N_REMOVED_BY_THIS_EFFECT.matcher(tail);
        if (counted.matches())
            return "RemoveFromBreakZoneFromGame + IfRemoved(" + counted.group("count")
                    + (counted.group("ormore") != null ? "+" : "") + ": "
                    + describeOrName(counted.group("effect").trim(), source) + ")";
        Matcher sameNumber = WHEN_REMOVED_CHOOSE_SAME_NUMBER.matcher(tail);
        if (sameNumber.matches()) {
            String trailing = sameNumber.group("rest").trim();
            return "RemoveFromBreakZoneFromGame + ChooseSameNumberRemoved("
                    + sameNumber.group("action").trim().replaceAll("[.!]$", "")
                    + (trailing.isEmpty() ? "" : " + " + describeOrName(trailing, source)) + ")";
        }
        Matcher then = TRAILING_THEN_CLAUSE.matcher(tail);
        String inner = then.matches() ? fullDescription(then.group("rest").trim(), source) : null;
        return "RemoveFromBreakZoneFromGame + " + (inner != null ? inner : "Then");
    }

    /**
     * Returns the effect text of a "Then, [effect]" sentence trailing {@code primary}'s match
     * within {@code text}, or {@code null} when {@code primary} does not match or nothing follows
     * it.  Used by the pattern-reporting helpers to name both halves of a chained ability.
     */
    private static String trailingThenText(String text, Pattern primary) {
        Matcher m = primary.matcher(text);
        if (!m.find()) return null;
        Matcher then = TRAILING_THEN_CLAUSE.matcher(text.substring(m.end()));
        return then.matches() ? then.group("rest").trim() : null;
    }

    /** Parses Anima 19-123H's "remove the top card… Then, if there are N or more removed…" compound. */
    private static Consumer<GameContext> tryParseRemoveTopThenPileThreshold(String text, CardData source) {
        if (source == null) return null;
        Matcher m = REMOVE_TOP_THEN_IF_PILE_AT_LEAST.matcher(text.trim());
        if (!m.matches()) return null;
        String named = m.group("name").trim();
        if (!named.equalsIgnoreCase(source.name()) && !isSelfReference(named)) return null;
        String removedStr = m.group("removed");
        int removeCount = removedStr != null ? Integer.parseInt(removedStr) : 1;
        int threshold   = Integer.parseInt(m.group("threshold"));
        return ctx -> {
            ctx.logEntry("Effect: Remove top " + removeCount + " card(s) of deck from game, then check for "
                    + threshold + "+ removed by " + source.name());
            ctx.removeTopCardsOfDeckFromGame(removeCount, source);
            int pile = ctx.cardsRemovedBySourceCount(source);
            if (pile < threshold) {
                ctx.logEntry("Effect: only " + pile + " card(s) removed by " + source.name()
                        + " (need " + threshold + ") — no payoff");
                return;
            }
            ctx.logEntry("Effect: " + pile + " cards removed by " + source.name()
                    + " — adding them to hand and breaking all opposing Forwards");
            ctx.addCardsRemovedBySourceToHand(source, Integer.MAX_VALUE);
            ctx.applyMassFieldEffect(GameContext.MassAction.BREAK, true, false, false,
                    true, false, null, -1, null, -1, null, null);
        };
    }

    private static Consumer<GameContext> tryParseAllMonstersTemporaryForward(String text) {
        Matcher m = ALL_MONSTERS_BECOME_FORWARDS_UNTIL_EOT_PATTERN.matcher(text.trim());
        if (!m.find()) return null;
        int power = Integer.parseInt(m.group("power"));
        return ctx -> {
            ctx.logEntry("Effect: All Monsters you control become Forwards with " + power + " power until end of turn");
            ctx.makeAllMonstersTemporaryForwards(power);
        };
    }

    private static Consumer<GameContext> tryParseBecomeForwardUntilEot(String text, CardData source) {
        if (source == null) return null;

        // A "When [name] attacks, …" clause is not read here: the rider below grants it whole, so it
        // fires as the card's own auto ability and goes on the Stack, choosing as it goes there
        // (6-030C Militesi Coeurl, 6-008C Goblin, 16-098H Spectral Keeper).
        // The block clause (4-142R Malboro) is granted whole for the turn as well, so the block and
        // is-blocked loops fire it as the card's own and it goes on the Stack.
        Matcher mBlk = BECOME_FORWARD_AND_BLOCK_TRIGGER.matcher(text);
        if (mBlk.find()) {
            int power = Integer.parseInt(mBlk.group("power"));
            String clause = grantableSelfTrigger(mBlk.group("clause").trim(), source, BLOCK_GRANT_TRIGGERS);
            if (clause != null) {
                return ctx -> {
                    ctx.logEntry(source.name() + " becomes a Forward with " + power + " power until end of turn");
                    ctx.makeMonsterTemporaryForward(source, power);
                    ctx.grantSelfAutoAbilityUntilEndOfTurn(source, clause);
                };
            }
        }

        Matcher mBz = BECOME_FORWARD_AND_BZ_ACTION.matcher(text);
        if (mBz.find()) {
            int power = Integer.parseInt(mBz.group("power"));
            String bzName = mBz.group("bzName").trim();
            String bzEffectText = mBz.group("bzEffect").trim();
            if (parse(bzEffectText, source) != null) {
                return ctx -> {
                    ctx.logEntry(source.name() + " becomes a Forward with " + power + " power until end of turn");
                    ctx.makeMonsterTemporaryForward(source, power);
                    ctx.grantTempBzActionAbility(source, bzName, bzEffectText);
                };
            }
        }

        Matcher m = BECOME_FORWARD_UNTIL_EOT_PATTERN.matcher(text);
        if (!m.find()) return null;
        int power = Integer.parseInt(m.group("power"));
        EnumSet<CardData.Trait> traits = parseTraits(m.group("traits"));
        boolean breakAtEot = AT_END_OF_TURN_BREAK_SOURCE.matcher(text).find();
        // The quoted clause several of these hand over along with the body. Read last, so the two
        // trigger-bearing branches above keep the riders they already own; null when the printing
        // carries none, or carries one this engine cannot apply.
        Consumer<GameContext> rider = becomeForwardRiderGrant(text, source);
        return ctx -> {
            ctx.logEntry(source.name() + " becomes a Forward with " + power + " power until end of turn");
            if (traits.isEmpty()) ctx.makeMonsterTemporaryForward(source, power);
            else                  ctx.makeMonsterTemporaryForwardWithTraits(source, power, traits);
            if (rider != null) rider.accept(ctx);
            if (breakAtEot) ctx.breakSourceAtEndOfTurn(source);
        };
    }

    /**
     * The grant a "becomes a Forward with N power and "&lt;clause&gt;"" text hands its own source,
     * or {@code null} when it carries no quoted clause or one no reader covers.
     *
     * <p>Applied after the promotion, because the clause describes the Forward the promotion just
     * made: 28-068R Flowering Cactoid's shield and 4-057R Koboldroid Yin's block restriction are
     * both about a body that does not exist until then.
     */
    static Consumer<GameContext> becomeForwardRiderGrant(String text, CardData source) {
        if (source == null || becomeForwardRiderOwnedByTriggerBranch(text)) return null;
        List<String> clauses = becomeForwardRiderClauses(text);
        if (clauses.isEmpty()) return null;
        List<Consumer<GameContext>> grants = new ArrayList<>();
        for (String clause : clauses) {
            Consumer<GameContext> grant = grantedSelfFieldAbilityEffect(clause, source);
            // All or nothing. A printing that hands over two clauses means both, and applying the
            // half this engine happens to read is a card it never printed.
            if (grant == null) return null;
            grants.add(grant);
        }
        return ctx -> grants.forEach(g -> g.accept(ctx));
    }

    /**
     * Whether one of {@code tryParseBecomeForwardUntilEot}'s two trigger-bearing branches already
     * owns this text's quoted clause — the block trigger or the Break Zone action.
     *
     * <p>Asked by the rider path so the two cannot both claim it. Those branches return before the
     * fallback is reached, so a rider grant here would be a second route to an effect one of them
     * already applies; and the description, which asks the same question through the same method,
     * would name it twice. 4-142R Malboro quotes a power sweep inside a block trigger and was
     * described as performing the sweep itself.
     *
     * <p>A text one of them matches but declines (its inner effect unreadable) keeps the bare
     * promotion it resolves to today, rather than falling through to a route that reads the clause
     * differently.
     */
    private static boolean becomeForwardRiderOwnedByTriggerBranch(String text) {
        return BECOME_FORWARD_AND_BLOCK_TRIGGER.matcher(text).find()
            || BECOME_FORWARD_AND_BZ_ACTION.matcher(text).find();
    }

    /**
     * The quoted clauses a become-a-Forward text hands its own source, in printed order, each as it
     * would print on its own: a clause quoted inside one is lifted into double quotation marks
     * ({@link #unnestQuotes}).
     */
    static List<String> becomeForwardRiderClauses(String text) {
        Matcher q = BECOME_FORWARD_AND_QUOTED_CLAUSE.matcher(text);
        if (!q.find()) return List.of();
        List<String> out = new ArrayList<>();
        Matcher c = QUOTED_CLAUSE.matcher(q.group("tail"));
        while (c.find()) out.add(unnestQuotes(c.group(1).trim()));
        return out;
    }

    /**
     * {@code clause}, taken out of its quotation marks, with the clauses quoted inside it moved up
     * from single to double quotation marks — how the clause prints when it is a card's own text.
     *
     * <p>The auto-ability reader keeps a double-quoted grant whole and splits at a "When" in single
     * quotation marks: 16-079H Hades's granted "When Hades attacks, choose 1 Forward opponent
     * controls. It gains 'When this Forward is dealt damage, break this Forward.' …" came apart into
     * an attack trigger cut off at "It gains '" and a self-break granted to Hades himself.
     */
    static String unnestQuotes(String clause) {
        return NESTED_QUOTED_CLAUSE.matcher(clause).replaceAll(r -> Matcher.quoteReplacement("\"" + r.group(1) + "\""));
    }

    /**
     * A name for the rider {@link #becomeForwardRiderGrant} applied, for the description chain.
     *
     * <p>Asked only after that method has returned a grant, so every arm here has a counterpart
     * there and the two cannot disagree about whether a clause was read — the fallback name is for
     * a clause the dispatcher understood and this list has not been told about, which reads as a
     * gap in the description rather than a claim about the effect.
     */
    private static String becomeForwardRiderName(String text, CardData source) {
        List<String> clauses = becomeForwardRiderClauses(text);
        if (clauses.isEmpty()) return "?";
        return clauses.stream().map(c -> becomeForwardOneRiderName(c, source))
                .collect(java.util.stream.Collectors.joining(" + "));
    }

    /** The name for one clause of a rider run. */
    private static String becomeForwardOneRiderName(String quoted, CardData source) {
        if (FA_SELF_CANNOT_BE_CHOSEN_BY_ANY.matcher(quoted).matches())
            return "SelfCannotBeChosenByAnyone";
        if (GRANTED_CANNOT_BE_BLOCKED_BY_COST.matcher(quoted).matches())
            return "SelfCannotBeBlockedByCost";
        if (GRANTED_CANNOT_BE_BLOCKED_BY_POWER.matcher(quoted).matches())
            return "SelfCannotBeBlockedByPower";
        if (GRANTED_CANNOT_BE_BLOCKED_BY_HIGHER_POWER.matcher(quoted).matches())
            return "SelfCannotBeBlockedByHigherPower";
        if (GRANTED_CANNOT_BLOCK.matcher(quoted).matches())          return "SelfCannotBlock";
        if (GRANTED_CAN_ATTACK_TWICE.matcher(quoted).matches())      return "SelfCanAttackTwice";
        if (exBurstSuppressionMaxCost(quoted, source.name()) != null) return "SelfExBurstSuppression";
        if (AutoAbilityTriggers.FA_OUTGOING_DAMAGE_DOUBLER.matcher(quoted).matches())
            return "SelfOutgoingDamageDoubler";
        if (AutoAbilityTriggers.FA_OUTGOING_DAMAGE_TO_OPPONENT_SETS_TO.matcher(quoted).matches())
            return "SelfOutgoingDamageToOpponentSetsTo";
        if (AutoAbilityTriggers.FA_DAMAGE_MODIFIER.matcher(quoted).matches())
            return "SelfDamageModifier";
        if (AutoAbilityTriggers.FA_FIELD_DAMAGE_MODIFIER.matcher(quoted.trim()).matches())
            return "FieldDamageModifier";
        // The broad arm, named after what the granted sentence does rather than after the grant:
        // an auto ability handed over whole is only as good as the effect inside it, so the
        // description carries that name and reports "?" when the effect has no reader.
        if (!CardData.parseAutoAbilities(quoted).isEmpty()) {
            AutoAbility granted = CardData.parseAutoAbilities(quoted).get(0);
            // Breaktouch's "break it." is the one granted effect parse() is meant to decline —
            // "it" is the card the damage event just hit, and DamageResolver resolves it off that
            // event. Named here so the two printings that grant it do not read as a gap.
            if ("deals damage to forward".equals(granted.trigger())
                    && AutoAbilityTriggers.FA_BREAKTOUCH_BREAK_IT
                            .matcher(granted.effectText().trim()).matches())
                return "SelfAutoAbility(Breaktouch)";
            String inner = fullDescription(granted.effectText(), source);
            if (inner == null) inner = matchedPatternName(granted.effectText(), source);
            return "SelfAutoAbility(" + (inner != null ? inner : "?") + ")";
        }
        return "?";
    }

    /** Returns {@code true} when {@code text} is an "until EOT, becomes a Forward" action-ability effect. */
    static boolean isBecomeForwardUntilEotEffect(String text, CardData source) {
        return tryParseBecomeForwardUntilEot(text, source) != null;
    }

    /**
     * Returns {@code true} when {@code text} is a standalone "source gains +N power until end of
     * turn" self-boost (named subject, not a pronoun like "it"/"they").  Used by the CPU to avoid
     * wasting hand cards on a power boost that provides no combat benefit.
     */
    static boolean isTempSelfPowerBoostEffect(String text, CardData source) {
        if (source == null) return false;
        Matcher m = SELF_POWER_BOOST.matcher(text);
        if (!m.find()) return false;
        String subject = m.group("selfsubject").trim();
        if (subject.equalsIgnoreCase("it") || subject.equalsIgnoreCase("they")) return false;
        return subject.equalsIgnoreCase(source.name());
    }

    /**
     * What a self-boost action ability would hand its own source: the power it adds and the
     * keywords it grants. Both word orders are read — "[self] gains … until the end of the turn"
     * and the "Until the end of the turn, [self] gains …" inversion.
     *
     * @param power  the power added, {@code 0} when the text grants keywords only
     * @param traits the keywords granted; empty when the text is a plain power boost
     */
    record SelfBoost(int power, EnumSet<CardData.Trait> traits) {}

    /** "You can only use this ability if you control 2 or more Job Class Zero Cadet." (21-089R), which says when and not what. */
    private static final Pattern ABILITY_USE_NOTE = Pattern.compile("(?i)\\s*You\\s+can\\s+only\\s+use\\s+this\\s+ability\\b[^.]*\\.");

    /**
     * Reads {@code text} as a self-boost and reports what it would grant, or {@code null} when it
     * is not one. Wider than {@link #isTempSelfPowerBoostEffect}, which answers only whether the
     * text <em>is</em> such a boost: the CPU has to weigh the grant against the board before
     * paying for it, and cannot do that without knowing its size.
     *
     * <p>The match must span the whole sentence. Both patterns scan with {@code find()}, and a
     * boost that is one clause of a longer effect is not something the caller may judge on the
     * boost alone.
     */
    static SelfBoost selfBoostGrant(String text, CardData source) {
        if (text == null || source == null) return null;
        String trimmed = ABILITY_USE_NOTE.matcher(text.trim()).replaceAll("").trim();
        Matcher pre = SELF_BOOST_EOT_PREFIX.matcher(trimmed);
        if (pre.matches() && pre.group("subject").trim().equalsIgnoreCase(source.name()))
            return new SelfBoost(boostAmount(pre.group("amount")), parseTraits(pre.group("traits")));
        Matcher m = SELF_POWER_BOOST.matcher(trimmed);
        if (!m.find() || m.start() != 0 || m.end() != trimmed.length()) return null;
        if (!m.group("selfsubject").trim().equalsIgnoreCase(source.name())) return null;
        return new SelfBoost(boostAmount(m.group("selfamount")), parseTraits(m.group("selftraits")));
    }

    /** The optional numeric group of a self-boost pattern, or {@code 0} when it granted no power. */
    private static int boostAmount(String group) {
        return group == null ? 0 : Integer.parseInt(group);
    }

    /** Returns true when {@code text} is a "gain 《C》 for each CP paid as X" effect. */
    static boolean isGainCrystalPerX(String text) {
        return GAIN_CRYSTAL_PER_X.matcher(text).find();
    }

    /**
     * Returns {@code true} when {@code text} returns Forward(s) to their owner's hand — a bounce
     * such as "Choose 1 Forward. Return it to its owner's hand." — regardless of whether the target
     * is the controller's own or any Forward. Used by the CPU to gate self-sacrifice bounce abilities.
     */
    static boolean isReturnForwardToHandEffect(String text) {
        if (text == null) return false;
        String t = text.toLowerCase(Locale.ROOT);
        return t.contains("forward") && t.contains("return") && t.contains("hand");
    }

    /**
     * Returns {@code true} when {@code text} bounces only Forward(s) the controller controls — a
     * self-bounce such as "Choose 1 Forward you control. Return it to its owner's hand." Implies
     * {@link #isReturnForwardToHandEffect}. Such a play is never proactively useful (it costs a card
     * for no board gain), so the CPU only performs it reactively to save a Forward from removal.
     */
    static boolean isReturnOwnForwardToHandEffect(String text) {
        if (!isReturnForwardToHandEffect(text)) return false;
        String t = text.toLowerCase(Locale.ROOT);
        return t.contains("forward you control") || t.contains("forwards you control");
    }

    /**
     * Returns {@code true} when every character {@code text} can choose is a Forward its controller
     * controls, so the whole effect no-ops while that player has none on the field.  Lets the CPU
     * avoid paying an activation cost for nothing.
     */
    static boolean targetsOnlyOwnForwards(String text) {
        if (text == null) return false;
        String t = text.toLowerCase(Locale.ROOT);
        if (!t.contains("forward you control") && !t.contains("forwards you control")) return false;
        if (t.contains("opponent controls") || t.contains("opponent's field")) return false;
        // Must act on the Forwards standing right now.  A turn-long conditional ("During this turn,
        // if a Forward you control is dealt damage…") can still pay off for a Forward played later
        // in the same turn, so an empty board is not proof it will do nothing.
        return t.contains("choose") || t.contains("all the forwards you control")
                || t.contains("all forwards you control");
    }

    /**
     * Returns {@code true} when {@code text}'s effect on an opponent's Forward is to dull it and
     * nothing more — "Choose 1 Forward. Dull it." and the dull-or-activate toggle 1-113R Lightning
     * prints ("Choose 1 Forward. Dull it or activate it.").
     *
     * <p>Dulling an opponent's Forward buys exactly one thing: it cannot block. So the play is
     * worth its cost only when its controller is about to attack, which is what
     * {@code ComputerPlayer} checks before spending one. The CPU was dulling a blocker with no
     * attacker of its own on the board — a cost paid for nothing, and on a card whose own text
     * ("Damage 3 -- … cannot become dull …") meant the dull was refused outright.
     *
     * <p>Says nothing about whether the toggle's <em>activate</em> half is worth using; that side
     * lands on the controller's own board and the caller weighs it separately.
     */
    static boolean isOffensiveDullEffect(String text) {
        if (text == null) return false;
        Matcher m = CHOOSE_CHARACTER_PATTERN.matcher(text.trim());
        if (!m.find()) return false;
        String followup = stripRestrictionSentences(m.group("followup"));
        // Anchored end to end. A dull that comes with anything else attached is a different
        // bargain, and "no attacker, so no point" does not reason about the rest of it — so an
        // unrecognised compound stays usable rather than being skipped on a guess. Power for its own
        // card this turn (21-083H Ace) is worth no more than the dull without an attack.
        return followup.matches("(?i)Dulls?\\s+(?:it|them)\\s+or\\s+activates?\\s+(?:it|them)[.!]?")
            || followup.matches("(?i)Dulls?\\s+(?:it|them)[.!]?(?:\\s+[^.]+?\\s+gains\\s+\\+\\d+\\s+power\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn[.!]?)?");
    }

    /** Whether {@code text} is the dull-or-activate toggle, whose other half helps its own side. */
    static boolean isDullOrActivateToggle(String text) {
        return text != null && FOLLOWUP_DULL_OR_ACTIVATE.matcher(text).find();
    }

    /**
     * Returns {@code true} when {@code text}'s only benefit is shielding a Forward its controller
     * controls from the opponent's interaction (Krile (XIV) 6-071H: "Choose 1 Forward you control.
     * During this turn, it cannot be returned to its owner's hand by your opponent's Summons or
     * abilities.").
     *
     * <p>Such a shield gains nothing at the moment it resolves — it only pays off while an
     * opponent's effect is already on the stack, so activating one proactively is a wasted cost.
     * Same reasoning as {@link #isReturnOwnForwardToHandEffect}.
     */

    static boolean isOwnForwardProtectionEffect(String text) {
        if (!targetsOnlyOwnForwards(text)) return false;
        // A shield bundled with an immediate benefit (20-109H's "+1000 power and …") is still
        // worth using proactively — only a pure shield is reactive-only.
        if (IMMEDIATE_OWN_BENEFIT.matcher(text).find()) return false;
        return OWN_FORWARD_PROTECTION.matcher(text).find();
    }

    /**
     * The fixed damage a "…Deal it/them N damage" effect deals to each Character it chooses, or
     * {@code 0} when {@code text} carries no such clause — including the amounts computed at
     * resolution time from board state ("damage equal to its power"), which nothing here can
     * predict.
     *
     * <p>Read two ways, both advisory: {@link #preSelectTargets} passes it to the context so the
     * AI aims its selection at a Character the damage would break, and {@link ComputerPlayer}
     * weighs it against the board to decide whether an ability is worth its cost at all. Where
     * the text raises the amount conditionally ("…deal it 9000 damage instead"), the base is what
     * gets reported: it is the amount every branch is sure to deal.
     */
    static int chooseTargetDamageAmount(String text) {
        if (text == null) return 0;
        Matcher m = FOLLOWUP_DAMAGE.matcher(text);
        return m.find() ? Integer.parseInt(m.group("amount")) : 0;
    }

    /** "It loses 4000 power" of the chosen card, or a group's bare "loses 5000 power" ({@link #setAiGroupHints}). */
    private static final Pattern CHOSEN_LOSES_POWER = Pattern.compile(
            "(?i)(?:\\b(?:it|they)|^Choose 1 Character\\.)\\s+loses?\\s+(?<amount>\\d+)\\s+power\\b(?!\\s+for\\s+each)");

    /** The fixed power each chosen Character loses, or {@code 0} when {@code text} takes none or counts it. */
    static int chooseTargetPowerLoss(String text) {
        if (text == null) return 0;
        Matcher m = CHOSEN_LOSES_POWER.matcher(text);
        return m.find() ? Integer.parseInt(m.group("amount")) : 0;
    }

    private static Consumer<GameContext> tryParseExtraTurnThenLose(String text) {
        if (!EXTRA_TURN_THEN_LOSE.matcher(text).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Take 1 more turn — you lose at the end of that turn");
            ctx.takeExtraTurnThenLose();
        };
    }

    /** Parses "[name] can attack once more this turn." */
    private static Consumer<GameContext> tryParseAttackOnceMore(String text) {
        Matcher m = ATTACK_ONCE_MORE.matcher(text);
        if (!m.find()) return null;
        String name = m.group("name").trim();
        return ctx -> {
            ctx.logEntry("Effect: " + name + " can attack once more this turn");
            ctx.grantAttackOnceMore(name);
        };
    }

    /** Parses "During this turn, your opponent may only declare attack once." */
    private static Consumer<GameContext> tryParseOpponentAttackOnceThisTurn(String text) {
        if (!OPPONENT_ATTACK_ONCE_THIS_TURN.matcher(text).find()) return null;
        return ctx -> ctx.limitOpponentAttackDeclarationsThisTurn(1);
    }

    /**
     * Parses "Remove &lt;cardName&gt; from [the] Battle." — removes the named card from the current
     * combat before damage resolves (Escape-type ability).
     */
    private static Consumer<GameContext> tryParseRemoveFromBattle(String text) {
        Matcher m = REMOVE_FROM_BATTLE.matcher(text);
        if (!m.find()) return null;
        String cardName = m.group("card").trim();
        return ctx -> {
            ctx.logEntry("Effect: " + cardName + " escapes from the Battle");
            ctx.removeFromBattle(cardName);
        };
    }

    /**
     * Turns a printed card-name list into the pipe-separated form the filters use downstream:
     * "Alisaie or Card Name Alphinaud" → {@code "Alisaie|Alphinaud"}. One separator covers every
     * printed joiner — ", ", ", or ", " or ", " and/or " — and a single name passes through unchanged.
     */
    static String splitCardNameList(String printedNames) {
        return String.join("|",
                printedNames.trim().split("(?i)\\s*,?\\s*(?:(?:and/)?or\\s+)?(?:1\\s+)?Card\\s+Name\\s+"));
    }

    /**
     * Splits a comma/or-separated identity list that mixes the two kinds of term — "Chloe, Job
     * Chocobo or Card Name Chocobo" (Billy 29-048C) — into its card names and its jobs.
     *
     * <p>{@link #splitCardNameList} reads every term as a name, so the job in the middle became
     * part of one: Billy searched for a card called "Chloe, Job Chocobo" and for one called
     * "Chocobo", and never for the Job. The two halves come back separately because the search
     * takes them as separate filters and reads two filled filters as alternatives.
     *
     * <p>Splits only where a separator is followed by a "Card Name"/"Job" marker, so a comma
     * inside a printed name ("Cid, Lord of Levin") does not split the list. The leading term is
     * unmarked — the pattern consumed the "Card Name" that introduced it — so one is put back
     * before splitting.
     *
     * @return {@code {cardNames, jobs}}, each bar-joined, either {@code null} when that kind of
     *         term did not appear
     */
    static String[] splitCardNameAndJobList(String printedList) {
        List<String> names = new ArrayList<>();
        List<String> jobs  = new ArrayList<>();
        // The joiner is a comma, an "or", or the two together (Refia 10-128L prints "Arc,Card Name
        // Ingus, or Card Name Luneth" — no space after the first, an Oxford comma before the last).
        // Both alternatives consume a real character, so neither can split at a zero-width point.
        String[] terms = ("Card Name " + printedList.trim()).split(
                "(?i)\\s*,\\s*(?:(?:and/)?or\\s+)?(?:1\\s+)?(?=(?:Card\\s+Name|Job)\\s)"
                + "|\\s+(?:and/)?or\\s+(?:1\\s+)?(?=(?:Card\\s+Name|Job)\\s)");
        for (String raw : terms) {
            String term = raw.trim();
            if (term.regionMatches(true, 0, "Card Name ", 0, 10)) names.add(term.substring(10).trim());
            else if (term.regionMatches(true, 0, "Job ", 0, 4))   jobs.add(term.substring(4).trim());
        }
        return new String[] {
                names.isEmpty() ? null : String.join("|", names),
                jobs.isEmpty()  ? null : String.join("|", jobs) };
    }

    /**
     * Whether the targets {@link #preSelectTargets} picks from {@code targetText} are every target
     * that text chooses — one "choose", naming one set of cards.
     *
     * <p>Rule 11.11.2 cancels an ability whose targets have all become invalid, and only the whole
     * set can say that. Where the selection made on the Stack holds part of it, the rest is still to
     * be chosen as the ability resolves and may well be there, so such a text is answered
     * {@code false} and resolves. One whose sets were all chosen by rehearsal is asked
     * {@link #choosesOnce} instead: it holds every target it has.
     */
    static boolean stackPickIsWholeChoice(String targetText) {
        return choosesOnce(targetText) && !CHOOSE_COMPOUND_SET.matcher(targetText).find();
    }

    /** Whether {@code text} has one "choose" in it, however many sets of cards that one names. */
    static boolean choosesOnce(String text) {
        if (text == null) return false;
        Matcher m = CHOOSE_WORD.matcher(text);
        int chooses = 0;
        while (m.find()) chooses++;
        return chooses == 1;
    }

    /**
     * Prompts the activating player to choose targets for a "Choose N [targets]…" effect
     * <em>before</em> the ability is placed on the stack, so the selections can be stored in
     * {@link StackEntry#preSelectedTargets()} and later inspected (e.g. to enforce "that is
     * choosing a Forward you control" cancel filters).
     *
     * <p>A choice from a Break Zone is made now as well (rule 11.8.9: an ability chooses as it goes
     * on the Stack), and the Stack follows each card it picked, so one that leaves the Break Zone
     * before the ability resolves is no longer a target ({@code MainWindow.liveTargets}). Only
     * where the choose chain is what reads the text ({@link #breakZonePickIsMadeOnStack}).
     *
     * <p>Returns {@code null} when {@code effectText} does not match
     * {@link #CHOOSE_CHARACTER_PATTERN}, or names a Break Zone choice that is still left to
     * resolution.
     */
    public static List<ForwardTarget> preSelectTargets(String effectText, CardData source, int xValue, GameContext ctx) {
        TargetSpec spec = targetSpec(effectText, source);
        // "Choose up to as many … as the … you control" has no number for the spec to read; it is
        // counted now and chosen now, and that choice stands however the count moves before it
        // resolves (23-094C Y'shtola, 20-031R Celes, 11-094C Zangetsu, 7-035L Serah).
        ActionResolverChoose.AsManyAsFieldCount asMany =
                spec == null ? ActionResolverChoose.asManyAsFieldCount(effectText) : null;
        if (spec == null && asMany == null) return null;
        // Effects that make their choice whole, by rehearsal: read here, the first part of it would be asked
        // for twice.
        if (CHOOSE_TIERED_DAMAGE.matcher(effectText.trim()).matches()
                || CHOOSE_ANY_NUMBER_RETURN_TO_HAND.matcher(effectText).matches()) return null;
        // The Summon it chooses is on the Stack, not in a zone the spec speaks of.
        if (stackMarkFilter(effectText) != null) return null;
        if (spec != null && spec.zone() != null && !breakZonePickIsMadeOnStack(effectText, source)) return null;
        setAiChoiceHints(effectText, source, xValue, ctx);
        if (asMany != null) {
            int count = asMany.count(ctx);
            return count > 0 ? asMany.choose(ctx, count) : null;
        }
        if (spec.zone() != null) {
            // "Choose 2 cards in your opponent's Break Zone" with one there is no legal choice
            // (rule 11.8.9): Yuffie 28-054L gains no crystals. Settled before any dialog opens.
            if (!spec.upTo() && ctx instanceof GameContextImpl impl
                    && impl.eligibleCharactersFromBreakZone(spec).size() < spec.maxCount())
                return new ArrayList<>();
            return ctx.selectCharactersFromBreakZone(spec.maxCount(), spec.upTo(), spec.opponentZone(),
                    spec.bothZones(), spec.condition(), spec.element(), spec.costVal(), spec.costCmp(),
                    spec.powerVal(), spec.powerCmp(), spec.inclForwards(), spec.inclBackups(),
                    spec.inclMonsters(), spec.jobFilter(), spec.cardNameFilter(), spec.categoryFilter(),
                    spec.excludeName(), spec.inclSummons(), spec.excludeElement(), spec.withoutMulticard());
        }
        // "Of the highest cost" (3-005C) is read off the board now, as selectTargets reads it.
        int     costVal = spec.costVal();
        String  costCmp = spec.costCmp();
        if (COST_SUPERLATIVE_HIGHEST.equals(costCmp)) {
            costVal = ctx.highestFieldCost(spec.opponentOnly(), spec.selfOnly(), spec.inclForwards(),
                    spec.inclBackups(), spec.inclMonsters());
            costCmp = null;
            if (costVal < 0) return new ArrayList<>();
        }
        return ctx.selectCharacters(spec.maxCount(), spec.upTo(), spec.opponentOnly(), spec.selfOnly(),
                spec.condition(), spec.element(), costVal, costCmp, spec.powerVal(),
                spec.powerCmp(), spec.inclForwards(), spec.inclBackups(), spec.inclMonsters(),
                spec.jobFilter(), spec.cardNameFilter(), spec.categoryFilter(), spec.excludeName(),
                spec.inclSummons(), spec.excludeElement(), spec.withoutMulticard());
    }

    /**
     * {@link #setAiChoiceHints} for one group of a "the former … and the latter …" choice: {@code
     * groupEffect} is what happens to that group alone, written of "it". The two groups often want
     * opposite sides — 18-123L Sonon raises the former and lowers the latter.
     */
    static void setAiGroupHints(String groupEffect, CardData source, GameContext ctx) {
        setAiChoiceHints("Choose 1 Character. " + groupEffect, source, 0, ctx);
    }

    /**
     * The fight {@code effectText} chooses a foe for: "[X] and the chosen Forward deal damage equal to their respective
     * power to the other.", or the arriving Forward's "deals damage equal to its power to the chosen Forward."
     * (18-139S Noctis). {@code null} for any other text, or when the one that would strike is not on the field.
     */
    static GameContext.Fight aiFightOf(String effectText, CardData source, GameContext ctx) {
        if (source == null) return null;
        boolean arrivalStrikes = FOLLOWUP_ENTERED_FORWARD_POWER_DAMAGE_TO_CHOSEN.matcher(effectText).find();
        Matcher mutual = FOLLOWUP_MUTUAL_POWER_DAMAGE.matcher(effectText);
        if (!arrivalStrikes && !(mutual.find() && mutual.group("srcname").trim().toLowerCase(Locale.ROOT).endsWith(source.name().toLowerCase(Locale.ROOT)))) return null;
        ForwardTarget striker = arrivalStrikes ? ctx.triggeringEnteredForwardTarget() : ctx.fieldSlotOf(source);
        return striker == null ? null : new GameContext.Fight(striker, !arrivalStrikes, 0);
    }

    /** "Choose 1 Forward. … it loses 2000 power for each …", "… Deal it 1000 damage for each …" — an amount told only by the board. */
    private static final Pattern COUNTED_HARM = Pattern.compile(
            "(?i)^choose\\s+(?:up\\s+to\\s+)?1\\s[^.]*\\.\\s[^.]*\\b(?:loses\\s+\\d+\\s+power|\\d+\\s+damage)\\s+for\\s+each\\b");

    /** Tells {@code ctx} what the cards {@code effectText} is about to choose are in for; read only by the AI's picker. */
    private static void setAiChoiceHints(String effectText, CardData source, int xValue, GameContext ctx) {
        // Every activation-time selection funnels through here — action abilities, Summons and auto
        // abilities alike — so it is the one place that can tell the context what the cards it is
        // about to pick are in for. Ignored unless the picker is the AI.
        // Power lost is aimed the way damage is: at the Forward it takes to 0.
        int damage = chooseTargetDamageAmount(effectText);
        ctx.setAiDamageTargetHint(damage);
        int loss = damage > 0 ? 0 : chooseTargetPowerLoss(effectText);
        ctx.setAiPowerLossTargetHint(loss);
        if (damage == 0 && loss == 0 && COUNTED_HARM.matcher(effectText).find()) ctx.setAiCountedHarm(effectText, source);
        ctx.setAiFight(aiFightOf(effectText, source, ctx));
        // The other half of what the cards are in for, and it has to be said here rather than left
        // to {@link #withAiTargetPreference}: that wrapper sets the flag as the effect *resolves*,
        // which for an ability is long after this selection has already been made — an ability
        // chooses as it is activated. Undead Princess 19-052C is what the gap looks like from the
        // other seat: the AI paid a Forward to hand her "+4000 power" to the player she was aimed at.
        ctx.setAiPrefersOwnTargets(chooseEffectBenefitsTarget(effectText));
        // And what happens to a pick of the AI's own, so the choice among its own cards is made
        // for that rather than at random — Graff 25-116H removing himself beside an ally.
        ctx.setAiOwnPick(aiOwnPickOf(effectText), source);
        ctx.setAiAlsoActsOnSource(actsOnSourceToo(effectText, source) ? source : null);
        // And the state an opposing pick should be in for the effect to change it: Yazoo 11-040C's
        // "Dull it." dulled an already-dull Forward beside an active one.
        ctx.setAiTargetStateHint(aiTargetStateOf(effectText));
        // And the order opposing picks are worth taking in.
        ctx.setAiTargetOrder(aiTargetOrderOf(effectText, source));
        // And what the pick has to be for the effect to reach it (10-033L Squall's "If it is dull, …").
        PickCondition wanted = chosenConditionOf(effectText, source);
        ctx.setAiPickCondition(wanted == null ? null : wanted.met());
        // And what a search that goes by the pick would find (12-106R Relm).
        ctx.setAiSearchesByPick(ActionResolverChoose.searchByTheChosen(effectText));
        // And whether a choice of nothing would lose what follows it.
        ctx.setAiPickForTheRest(ActionResolverChoose.harmlessPickForTheRest(effectText));
        // And whether it acts on Counters the pick has to be carrying.
        ctx.setAiPicksCounters(SELECTS_COUNTER_ON_CHOSEN.matcher(effectText).find());
        // And the Element it is given, which a card of that Element already gains nothing by.
        Matcher elementM = CHOSEN_ELEMENT_BECOMES.matcher(effectText);
        ctx.setAiGivesElement(elementM.find() ? elementM.group("element") : null);
        // And whether the payoff reaches only a pick within a cost ceiling: 11-107C Izayoi's bounce
        // skips a Forward dearer than his Ninja count, so a pick over it wastes the ability.
        // Or one exact cost: the X already paid (20-067R Ifalna), or an X still to be paid, which the
        // chosen card's cost then has to be within reach of (17-115R Maquis the Phantasm).
        boolean costIsX    = CHOSEN_COST_IS_X.matcher(effectText).find();
        boolean xPaidLater = costIsX && effectText.contains("《X》");
        ctx.setAiCostCeiling(xPaidLater ? ctx.aiMostCp()
                : ActionResolverChoose.chosenCostCeiling(effectText, source, ctx));
        // Or the total cost of the cards its cost removed (11-089C Gadgeteer).
        ctx.setAiCostExactly(costIsX && !xPaidLater ? xValue
                : playsForTotalCostRemoved(effectText)
                        ? ctx.cardsRemovedByThisAbilitysCost().stream().mapToInt(CardData::cost).sum() : -1);
        // Or by its power, against the source's own (13-133S The Crystal Exarch, 12-055C Dark Knight).
        ctx.setAiPowerCeiling(ActionResolverChoose.chosenPowerCeiling(effectText, source, ctx));
        // Or the picks together, by the total of their power (15-012H Faris).
        Matcher totalPowerM = CHOSEN_TOTAL_POWER_IS.matcher(effectText);
        ctx.setAiTotalPower(totalPowerM.find() ? Integer.parseInt(totalPowerM.group("total")) : -1);
        // Or by the Elements among them.
        ctx.setAiElementsWanted(elementsWantedOf(effectText));
        // Or by their being of one kind.
        ctx.setAiPicksOneKind(PICKS_OF_ONE_TYPE.matcher(effectText).find() ? CardData::type
                : PICKS_ALL_CHARACTERS.matcher(effectText).find() ? c -> c.isSummon() ? null : "Character" : null);
    }

    /** "Choose 4 cards in your opponent's Break Zone. … If these cards are of the same card type, also draw 1 card." (21-085H Emperor Gestahl) */
    private static final Pattern PICKS_OF_ONE_TYPE = Pattern.compile("(?i)\\bIf\\s+these\\s+cards\\s+are\\s+of\\s+the\\s+same\\s+card\\s+type\\b");
    /** "… Remove them from the game. If 2 Characters are removed from the game by this effect, …" (21-081L Irvine) */
    private static final Pattern PICKS_ALL_CHARACTERS = Pattern.compile("(?i)\\bIf\\s+\\d+\\s+Characters\\s+are\\s+removed\\s+from\\s+the\\s+game\\s+by\\s+this\\s+effect\\b");

    /** Whether {@code effectText} chooses a Summon in a Break Zone and has its player cast it there and then for nothing (9-103R Iedolas). */
    static boolean castsBreakZoneSummonFree(String effectText) {
        return CHOOSE_SUMMON_IN_BZ_MAX_COST_FREE_CAST_RFG.matcher(effectText).find();
    }

    /** How many different Elements the cards {@code effectText} chooses need among them for it to pay off, 0 when it asks for none. */
    static int elementsWantedOf(String effectText) {
        Matcher m = PICKS_NEED_N_ELEMENTS.matcher(effectText);
        return m.find() ? Integer.parseInt(m.group("min")) : 0;
    }

    /**
     * Whether the Break Zone choice {@code effectText} opens with is made as the ability goes on the
     * Stack ({@link #preSelectTargets}) rather than left to resolution.
     *
     * <p>Only where the choose chain claims the text: it reads its targets through
     * {@link #selectTargets}, which takes a choice already made, so the pick is asked for once. A
     * parser of its own that chooses from a Break Zone itself — 24-044H Zidane's "choose 1
     * Character in your opponent's Break Zone … you can cast it" — would ask a second time. A
     * "with different names" rider (15-140S Rufus) constrains the picks in a way a spec cannot
     * carry, so it too is left to the chain.
     */
    static boolean breakZonePickIsMadeOnStack(String effectText, CardData source) {
        if (ActionResolverChoose.liftChooseDifferentNames(effectText) != null) return false;
        String site = matchedPatternName(effectText, source);
        return site != null && site.startsWith("ChooseCharacter");
    }

    /**
     * What an ability or a Summon settles as it goes on the Stack: for a select menu, the options
     * it declares and then that option's targets; for anything else, its targets alone.
     *
     * @param declared   the declared options, or {@code null} when the effect is not a select menu
     * @param targets    as {@link #preSelectTargets} answers
     * @param targetText the text the targets were read off — the declared option, or the effect
     * @param division   the damage each target is dealt, settled with them
     *                   ({@link #settleDivisionForStack}), or {@code null} when the effect divides none
     * @param selections the selections {@code targets} was made in, when {@link ChoiceRehearsal} made
     *                   them, or {@code null}
     */
    record StackChoices(List<String> declared, List<ForwardTarget> targets, String targetText,
            List<Integer> division, List<StackChoice> selections) {

        StackChoices(List<String> declared, List<ForwardTarget> targets, String targetText) {
            this(declared, targets, targetText, null, null);
        }

        /** The choices of an effect that made them by rehearsal: {@code targets} is all of them, in order. */
        static StackChoices rehearsed(List<String> declared, String targetText, List<StackChoice> selections) {
            return new StackChoices(declared,
                    selections.stream().flatMap(c -> c.targets().stream()).toList(), targetText, null, selections);
        }
    }

    /**
     * {@link #declareForStack}, then {@link #chooseTargetsAfterDeclaring}, then the division of
     * damage among what it chose ({@link #settleDivisionForStack}) — what every route onto the Stack
     * asks, save a Summon's cast, which sends its choices over the wire differently.
     */
    static StackChoices chooseForStack(String effectText, CardData source, int xValue, GameContext ctx) {
        return chooseForStack(effectText, declareForStack(effectText, source, ctx), source, xValue, ctx);
    }

    /** {@link #chooseForStack(String, CardData, int, GameContext)}, for a menu whose options are {@code declared} already. */
    static StackChoices chooseForStack(String effectText, List<String> declared, CardData source, int xValue,
            GameContext ctx) {
        StackChoices chosen = chooseTargetsAfterDeclaring(effectText, declared, source, xValue, ctx);
        List<Integer> division = settleDivisionForStack(chosen.targetText(), source, chosen.targets(), ctx);
        return division == null ? chosen
                : new StackChoices(chosen.declared(), chosen.targets(), chosen.targetText(), division, chosen.selections());
    }

    /**
     * How the damage {@code targetText} divides is split among {@code targets}, settled now, as the
     * ability goes on the Stack: the amount — "If you control …, divide 10000 … instead" is read now —
     * and each target's share, which the player decides now. {@code null} when the text divides no
     * damage, or chose nothing to divide it among.
     *
     * <p>Only where the choose chain claims the text, which is what reads the settled division back
     * as it resolves ({@link GameContext#consumeSettledDivision}).
     */
    static List<Integer> settleDivisionForStack(String targetText, CardData source, List<ForwardTarget> targets,
            GameContext ctx) {
        if (targets == null || targets.isEmpty() || targetText == null) return null;
        if (!DIVISION_WORDING.matcher(targetText).find()) return null;
        String site = matchedPatternName(targetText, source);
        if (site == null || !site.startsWith("ChooseCharacter")) return null;
        ActionResolverChoose.DamageDivision division = ActionResolverChoose.damageDivisionOf(targetText, source);
        return division == null ? null : division.settle(ctx, targets, ctx::targetCard);
    }

    /**
     * The options a select menu declares as it goes on the Stack, or {@code null} when
     * {@code effectText} is not one. The rules have the player declare the option then, not when
     * it resolves: a Summon as it is cast (11.3.4), an action ability as it is used (11.6.6), an
     * auto ability as it is put on the Stack (11.8.10). The count it may take is settled at the same
     * moment. The resolution is answered from the declaration
     * ({@link GameContext#preloadSelectedActions}).
     */
    static List<String> declareForStack(String effectText, CardData source, GameContext ctx) {
        if (!ActionResolverChoose.isSelectMenu(effectText, source)) return null;
        List<String> picked = ActionResolverChoose.declareSelectFollowingActions(effectText, source, ctx);
        List<String> declared = picked == null ? List.of() : List.copyOf(picked);
        ctx.logEntry("\"" + source.name() + "\" declares "
                + (declared.isEmpty() ? "no action" : String.join(" / ", declared)));
        return declared;
    }

    /**
     * The targets chosen as an effect goes on the Stack, once any select menu in it has declared
     * {@code declared}: the declared options that choose anything are read, not the whole menu. Read
     * off the menu, the first "choose" in any option was answered, whichever option was taken, and
     * the declared option then consumed those targets as its own. Two or more options that choose
     * each make their choice, in order ({@link #rehearseOptions}).
     *
     * <p>Only the text ahead of a delayed auto ability chooses now ({@link #beforeDelayedChoice}).
     * That ability chooses its own targets as it goes on the Stack in turn.
     */
    static StackChoices chooseTargetsAfterDeclaring(String effectText, List<String> declared, CardData source,
            int xValue, GameContext ctx) {
        if (severalOptionsChoose(declared, source))
            return StackChoices.rehearsed(declared, String.join(" ", declared),
                    rehearseOptions(declared, source, xValue, ctx));
        String own = targetTextAfterDeclaring(effectText, declared, source);
        if (own == null) return new StackChoices(declared, null, effectText);
        // The AI took the option for what it would remove, and aims it there.
        if (declared != null) {
            ctx.focusOnMenuOption(source, own);
            aiMenuAims(declared, source, ctx).stream().filter(Objects::nonNull).findFirst().ifPresent(ctx::setAiMenuAim);
        }
        try {
            if (choosesByRehearsal(own, source)) {
                List<StackChoice> selections = rehearseChoices(own, source, xValue, ctx);
                if (!selections.isEmpty()) return StackChoices.rehearsed(declared, own, selections);
            }
            return new StackChoices(declared, preSelectTargets(own, source, xValue, ctx), own);
        } finally {
            if (declared != null) ctx.setAiMenuAim(null);
        }
    }

    /** Where the AI aims each of the {@code declared} options ({@link GameContext#planAiMenuAims}). */
    private static List<ForwardTarget> aiMenuAims(List<String> declared, CardData source, GameContext ctx) {
        return ctx.planAiMenuAims(declared.stream().map(o -> aiMenuHit(o, source)).toList());
    }

    /**
     * Whether {@code text}'s opening choice is one a single {@link TargetSpec} does not state, so it
     * is made by {@link ChoiceRehearsal} instead of {@link #preSelectTargets}: two sets of cards
     * ("choose 1 Forward you control and 1 Forward opponent controls"), a pool or a ceiling the
     * choose header cannot spell (2-077L Exodus, 7-057R, 6-112H Shuyin), a count or a cost of X, a
     * "with different names" rider, or a Break Zone choice whose parser is not the choose chain.
     *
     * <p>Only an opening "choose": one behind a condition or after another act is made when the
     * effect reaches it.
     */
    static boolean choosesByRehearsal(String text, CardData source) {
        if (text == null) return false;
        String own = stripExBurstPrefix(text).trim();
        if (!own.regionMatches(true, 0, "choose ", 0, 7)) return false;
        if (CHOOSE_COMPOUND_SET.matcher(own).find() || CHOOSE_TIERED_DAMAGE.matcher(own).matches()
                || CHOOSE_ANY_NUMBER_RETURN_TO_HAND.matcher(own).matches()) return true;
        // Entries on the Stack. A list that opens on "Summons" (14-108H Jecht) also spells a
        // TargetSpec, one that reaches no card.
        if (cancelAnyNumberFilter(own) != null) return true;
        TargetSpec spec = targetSpec(own, source);
        if (spec == null) return ActionResolverChoose.asManyAsFieldCount(own) == null;
        return spec.zone() != null && !breakZonePickIsMadeOnStack(own, source);
    }

    /** Whether two or more of the {@code declared} options choose something, so one set of targets cannot hold it all. */
    static boolean severalOptionsChoose(List<String> declared, CardData source) {
        return declared != null && declared.stream().filter(o -> choosesNow(beforeDelayedChoice(o), source)).count() > 1;
    }

    /** Whether {@code text} makes a choice as it goes on the Stack. */
    private static boolean choosesNow(String text, CardData source) {
        return targetSpec(text, source) != null || choosesByRehearsal(text, source);
    }

    /**
     * The choices of every {@code declared} option, made now in printed order, each option's behind a
     * {@link StackChoice#optionStart}. The AI aims them together ({@link GameContext#planAiMenuAims}),
     * and does not take one card off the field with two options.
     */
    private static List<StackChoice> rehearseOptions(List<String> declared, CardData source, int xValue, GameContext ctx) {
        List<StackChoice>   made     = new ArrayList<>();
        List<ForwardTarget> removing = new ArrayList<>();
        List<ForwardTarget> aims     = aiMenuAims(declared, source, ctx);
        for (int i = 0; i < declared.size(); i++) {
            made.add(StackChoice.optionStart());
            String own = beforeDelayedChoice(declared.get(i));
            if (!choosesNow(own, source)) continue;
            ctx.focusOnMenuOption(source, own);
            ctx.setAiAlreadyRemoving(removing);
            ctx.setAiMenuAim(i < aims.size() ? aims.get(i) : null);
            List<StackChoice> selections = rehearseChoices(own, source, xValue, ctx);
            made.addAll(selections);
            if (TAKES_CHOSEN_OFF_FIELD.matcher(own).find())
                selections.forEach(s -> removing.addAll(s.targets()));
        }
        ctx.setAiAlreadyRemoving(List.of());
        ctx.setAiMenuAim(null);
        return made;
    }

    /**
     * What a menu option does to the opponent's cards, for the AI to weigh and aim it, or {@code null}
     * when it is not a plain harm to one card — "Choose 1 Forward. Deal it 7000 damage.", "Choose 1
     * Forward of cost 3 or less. Break it." (13-122H Aldore Emperor) — or damage to all their Forwards
     * (27-011C Jecht). A harm with a condition or a count in it is left to the choice's own hints.
     */
    static GameContext.AiMenuHit aiMenuHit(String printed, CardData source) {
        String  option = beforeDelayedChoice(printed).trim();
        Matcher all    = AI_MENU_HITS_ALL.matcher(option);
        if (all.matches())
            return new GameContext.AiMenuHit(null, Integer.parseInt(all.group("amount")), 0, GameContext.AiMenuRemoval.NONE);
        TargetSpec spec = targetSpec(option, source);
        if (spec == null || spec.zone() != null || spec.selfOnly() || spec.maxCount() != 1
                || choosesByRehearsal(option, source) || AI_MENU_HIT_VARIES.matcher(option).find()) return null;
        int     damage  = chooseTargetDamageAmount(option);
        int     loss    = chooseTargetPowerLoss(option);
        GameContext.AiMenuRemoval removal = !TAKES_CHOSEN_OFF_FIELD.matcher(option).find() ? GameContext.AiMenuRemoval.NONE
                : AI_MENU_BREAKS.matcher(option).find()  ? GameContext.AiMenuRemoval.BREAKS
                : AI_MENU_TO_HAND.matcher(option).find() ? GameContext.AiMenuRemoval.TO_HAND
                : GameContext.AiMenuRemoval.OTHER;
        return damage > 0 || loss > 0 || removal != GameContext.AiMenuRemoval.NONE
                ? new GameContext.AiMenuHit(spec, damage, loss, removal) : null;
    }

    /** Whether a menu option does one thing to what it hits and nothing else, so it is idle where that comes to nothing. */
    static boolean aiMenuHitIsAllItDoes(String option) {
        return AI_MENU_HITS_ALL.matcher(option.trim()).matches() || AI_MENU_ONE_ACT.matcher(option.trim()).matches();
    }

    /** "Deal 5000 damage to all the Forwards opponent controls." and nothing more. */
    private static final Pattern AI_MENU_HITS_ALL = Pattern.compile(
            "(?i)^Deal\\s+(?<amount>\\d+)\\s+damage\\s+to\\s+all\\s+the\\s+Forwards\\s+(?:your\\s+)?opponent\\s+controls[.!]?$");
    /** A choice and one sentence about what it chose. */
    private static final Pattern AI_MENU_ONE_ACT = Pattern.compile("(?i)^Choose\\b[^.]*\\.[^.]*\\.?$");
    private static final Pattern AI_MENU_BREAKS  = Pattern.compile("(?i)\\bbreak\\s+it\\b");
    private static final Pattern AI_MENU_TO_HAND = Pattern.compile("(?i)\\breturn\\s+it\\s+to\\s+[^.]*\\bhand\\b");

    /**
     * What a menu option is worth less than a card off the opponent's field: a card drawn for a card
     * discarded, a dull, a freeze or an activation, or anything that ends with the turn.
     */
    private static final Pattern AI_MENU_SLIGHT = Pattern.compile(
            "(?i)^Draw\\s+(?<n>\\d+)\\s+cards?,?\\s+then\\s+discard\\s+\\k<n>\\s+cards?\\b[^.]*\\.?$"
            + "|^Choose\\b[^.]*\\.\\s*(?:Dull|Freeze|Activate)\\s+(?:it|them)(?:\\s+(?:and|or)\\s+(?:Dull|Freeze|Activate)\\s+(?:it|them))?[.!]?$"
            + "|^During\\s+this\\s+turn,"
            + "|\\buntil\\s+the\\s+end\\s+of\\s+the\\s+turn\\b");

    /** Whether a menu option gives way to one that takes a card off the opponent's field ({@link #AI_MENU_SLIGHT}). */
    static boolean aiMenuOptionIsSlight(String option) { return AI_MENU_SLIGHT.matcher(option.trim()).find(); }

    /** A condition or a count, on which what an option does to its pick depends. */
    private static final Pattern AI_MENU_HIT_VARIES = Pattern.compile("(?i)\\b(?:if|for\\s+each|equal\\s+to|instead)\\b");

    /**
     * Whether {@code selections} hold every choice {@code declared} makes: each option chooses at most
     * once, and one that does has its choice there.
     */
    static boolean optionChoicesAreWhole(List<String> declared, List<StackChoice> selections) {
        int option = -1;
        boolean[] made = new boolean[declared.size()];
        for (StackChoice s : selections) {
            if (s.isOptionStart()) option++;
            else if (option >= 0)  made[option] = true;
        }
        for (int i = 0; i < made.length; i++)
            if (CHOOSE_WORD.matcher(declared.get(i)).find() && !(made[i] && choosesOnce(declared.get(i)))) return false;
        return true;
    }

    /** The selections {@code text} makes before it does anything, made now; see {@link ChoiceRehearsal}. */
    private static List<StackChoice> rehearseChoices(String text, CardData source, int xValue, GameContext ctx) {
        Consumer<GameContext> effect = parse(text, source, xValue);
        if (effect == null) return List.of();
        setAiChoiceHints(text, source, xValue, ctx);
        return ChoiceRehearsal.of(effect, ctx);
    }

    /**
     * The text {@link #chooseTargetsAfterDeclaring} reads its targets off, without choosing them:
     * the effect before any delayed ability of its own, or the first declared option that chooses anything.
     * {@code null} when no declared option does. What a client replaying a cast, which receives
     * the targets rather than choosing them, reads to settle anything else chosen with them.
     *
     * <p>Also {@code null} when every "choose" in the effect is inside a clause it grants
     * ({@link #choosesOnlyInGrantedClauses}): that choice is the granted ability's, made when it
     * fires. Read as this one's, it was asked for as the ability was used, and with nothing to
     * choose the whole ability was cancelled (rule 11.11.2) — 6-030C Militesi Coeurl never became a
     * Forward on a board with no Forward on it.
     */
    static String targetTextAfterDeclaring(String effectText, List<String> declared, CardData source) {
        if (declared == null)
            return choosesOnlyInGrantedClauses(effectText) ? null : beforeDelayedChoice(effectText);
        for (String option : declared) {
            String own = beforeDelayedChoice(option);
            if (choosesNow(own, source)) return own;
        }
        return null;
    }

    /**
     * {@code text} with every clause it grants in quotation marks emptied to {@code ""}: this
     * ability's own words, without those of the abilities it hands a card. 6-030C Militesi Coeurl's
     * "…becomes a Forward with 5000 power and "When Militesi Coeurl attacks, choose 1 Forward. Dull
     * it."" chooses and dulls nothing itself; the granted trigger does, later.
     *
     * <p>A select menu is returned whole ({@link ActionResolverPatterns#SELECT_MENU_ANYWHERE}): its
     * options are quoted too, and they are its own. No printing quotes a "choose" ahead of a
     * "choose" of its own, so a text that has one outside the quotation marks reads the same either
     * way to the {@code find()}-ing readers.
     */
    static String withoutGrantedClauses(String text) {
        if (text == null || text.indexOf('"') < 0) return text;
        if (SELECT_MENU_ANYWHERE.matcher(text).find()) return text;
        return QUOTED_CLAUSE.matcher(text).replaceAll("\"\"");
    }

    /** Whether {@code text} chooses, but only inside a clause it grants ({@link #withoutGrantedClauses}). */
    static boolean choosesOnlyInGrantedClauses(String text) {
        return text != null && CHOOSE_WORD.matcher(text).find()
                && !CHOOSE_WORD.matcher(withoutGrantedClauses(text)).find();
    }

    /**
     * {@code text} up to its first "When you do so": what an ability chooses for as it goes on the
     * Stack. What follows is a delayed auto ability of its own (rule 11.8.17), which chooses its
     * targets as it goes on the Stack in turn ({@link GameContext#triggerWhenYouDoSo}).
     */
    static String beforeWhenYouDoSo(String text) {
        if (text == null) return null;
        Matcher m = WHEN_YOU_DO_SO_CLAUSE.matcher(text);
        return m.find() ? text.substring(0, m.start()).trim() : text;
    }

    /**
     * {@link #beforeWhenYouDoSo}, stopping as well at any other delayed auto ability with a choice of
     * its own: "draw 1 card, then discard 1 card. When you discard a Forward by this effect, choose 1
     * Forward." chooses nothing until the Forward has been discarded.
     */
    static String beforeDelayedChoice(String text) {
        String own = beforeWhenYouDoSo(text);
        if (own == null) return null;
        Matcher m = DELAYED_ABILITY_THAT_CHOOSES.matcher(own);
        return m.find() ? own.substring(0, m.start()).trim() : own;
    }

    /** {@code text} after its first "When you do so,": the payoff, as the Stack shows it. */
    static String afterWhenYouDoSo(String text) {
        Matcher m = WHEN_YOU_DO_SO_CLAUSE.matcher(text);
        return m.find() ? text.substring(m.end()).replaceFirst("^[,.]?\\s*", "").trim() : text.trim();
    }

    /**
     * {@code payoff} in the form a price-paying primitive runs once the price is paid
     * ({@link GameContext#mayPayCostToEffect} and its siblings). After "When you do so" it puts the
     * payoff on the Stack as its own delayed auto ability ({@link GameContext#triggerWhenYouDoSo}).
     * After "If you do so" it is the payoff itself.
     */
    static Consumer<GameContext> afterPaying(boolean whenYouDoSo, CardData source, String payoffText,
            int xValue, Consumer<GameContext> payoff) {
        if (!whenYouDoSo) return payoff;
        return ctx -> ctx.triggerWhenYouDoSo(source, payoffText, xValue, payoff);
    }

    /**
     * Decodes the target constraints of a "Choose N [targets]…" effect into a {@link TargetSpec},
     * or {@code null} when {@code effectText} does not match {@link #CHOOSE_CHARACTER_PATTERN}.
     *
     * <p>A choice naming a Break Zone is decoded like any other and reported through the spec's
     * {@code zone}. Refusing it here is what this used to do, which left the two callers that must
     * defer such a choice unable to tell "names the Break Zone" from "cannot be read at all" — and
     * the cast-legality check, which needs to tell them apart, unable to ask.
     *
     * <p>Split out of {@link #preSelectTargets} so the redirect path can replay the same
     * constraints against a replacement target instead of re-deriving them: two decodings of one
     * card text that could disagree is exactly the drift that makes "must be a valid choice"
     * enforceable in one place and not the other.
     */
    static TargetSpec targetSpec(String effectText, CardData source) {
        if (effectText == null || effectText.isBlank()) return null;
        String text = CHOOSE_ELEM_TYPE_ANDOR_ELEM_TYPE.matcher(effectText).replaceAll("$1$2 or $4 $3");
        text = ELEM_TYPE_OR_ELEM_TYPE.matcher(text).replaceAll("$1 or $3 $2");
        text = FORWARD_DEALT_DAMAGE_THIS_TURN.matcher(text).replaceFirst("damaged Forward ${who}");
        text = escapePeriodInName(text, source);
        // Lifted as the choose chain lifts it, so the two decoders read one header alike. The rider
        // constrains the picks, not the pool, so the pool it leaves is the right answer to "is there
        // anything to choose".
        String  liftedRider = liftChooseDifferentNames(text);
        if (liftedRider != null) text = liftedRider;
        Matcher m = CHOOSE_CHARACTER_PATTERN.matcher(text);
        if (!m.find()) return null;

        // A count or a cost of X is what the ability was paid with, which this spec, derived from the
        // text alone, does not know: it declines rather than guess a number the selection would enforce.
        if ("X".equalsIgnoreCase(m.group("count")) || "X".equalsIgnoreCase(m.group("cost"))) return null;
        TargetSpec spec = readChoiceHeader(m, source, 0);
        if (spec == null) return null;
        // "Choose 1 Summon." (1-053C Summoner) with no zone is one on the Stack, where no spec reaches:
        // read as a card on the field, where no Summon ever is, it could never be chosen.
        if (spec.zone() == null && spec.inclSummons()
                && !spec.inclForwards() && !spec.inclBackups() && !spec.inclMonsters()) return null;
        // "Choose 1 Forward and 1 Backup opponent controls." (1-052R) and "up to 1 Fire Forward of cost
        // 1 and up to 1 Fire Forward of cost 3 in your Break Zone" (10-008L): the words after the second
        // set speak of both, and the header above stops at the first.
        Matcher both = CHOOSE_TYPE_AND_TYPE_SPLIT_ACTIONS.matcher(effectText.trim());
        if (both.matches() && both.group("control") != null) {
            boolean own = both.group("control").toLowerCase(Locale.ROOT).contains("you control");
            return withSide(spec, !own, own, spec.zone());
        }
        if (CHOOSE_TWO_COSTS_FROM_BZ_PLAY_BOTH.matcher(effectText).find())
            return withSide(spec, false, false, "in your Break Zone");
        // The spec has no slot for the rider, and the callers that act on a spec — preselection
        // and the redirect check — are field-only. A field choice carrying one is declined rather
        // than stated without it, as the choose chain declines it.
        return liftedRider != null && (spec.zone() == null || spec.bothZones()) ? null : spec;
    }

    /** {@code s} with its side and Break Zone replaced, everything else as read. */
    private static TargetSpec withSide(TargetSpec s, boolean opponentOnly, boolean selfOnly, String zone) {
        return new TargetSpec(s.maxCount(), s.upTo(), opponentOnly, selfOnly, s.condition(), s.element(), s.costVal(),
                s.costCmp(), s.powerVal(), s.powerCmp(), s.inclForwards(), s.inclBackups(), s.inclMonsters(),
                s.jobFilter(), s.cardNameFilter(), s.categoryFilter(), s.excludeName(), s.inclSummons(),
                s.excludeElement(), s.withoutMulticard(), zone, s.opponentZone(), s.bothZones());
    }

    /**
     * The targets an effect has to be able to choose for the player to be allowed to use it, or
     * {@code null} when its text demands none.
     *
     * <p>One method for two card kinds because the rules state it twice in the same words: a
     * Summon "needs a legal target to choose, or the player cannot play it" (11.3.3), and an
     * action or special ability "needs a legal target to choose, or the player cannot use it"
     * (11.6.5, 11.7.5). So a Summon opening "Choose 1 Forward." cannot be cast while no Forward
     * can be chosen, and an ability opening the same way cannot be activated. An auto-ability is
     * not held to it here — it triggers on an event rather than being used, and rule 11.8.19
     * cancels it at resolution instead.
     *
     * <p>Only a mandatory opening choice counts, which is what {@link #OPENING_MANDATORY_CHOICE}
     * says and why this leans on it rather than on {@link #targetSpec} alone:
     *
     * <ul>
     *   <li>"Choose up to 2 Forwards" demands nothing — choosing none is a legal choice.
     *   <li>"Select 1 of the 2 following actions" picks a mode, not a target; its quoted actions
     *       do their own choosing when the effect resolves, so the use stands either way.
     *   <li>A "Choose" buried inside a granted ability ("gains \"When this Forward attacks, choose
     *       1 Forward…\"") belongs to that ability, not to this one. The pattern is anchored, so
     *       neither of the last two reaches {@code targetSpec} here.
     * </ul>
     *
     * <p>A choice naming a Break Zone comes back like any other, reported through the spec's
     * {@code zone}: whether one is there is as answerable now as at resolution, even though
     * <em>which</em> one is picked has to wait. {@code null} is kept for a choice
     * {@code targetSpec} cannot decode, so an effect this cannot read imposes no restriction
     * rather than a wrongly empty one — the same choice {@link TargetSpec} documents for its
     * own {@code null}. Choices answered by the Stack or the Damage Zone are read by
     * {@link #mandatoryCastStackChoice} and {@link #mandatoryCastNeedsOwnDamageZoneCard}.
     */
    public static TargetSpec mandatoryChoiceTargetSpec(String effectText, CardData source) {
        if (effectText == null) return null;
        String text = stripExBurstPrefix(effectText).trim();
        if (!OPENING_MANDATORY_CHOICE.matcher(text).find()) return null;
        TargetSpec spec = targetSpec(text, source);
        return spec == null || spec.upTo() ? null : spec;
    }

    /**
     * The Stack entries a Summon has to be able to choose for its cast to be legal, or
     * {@code null} when its opening choice does not name one.
     *
     * <p>The Stack half of {@link #mandatoryChoiceTargetSpec}: "Choose 1 auto-ability. Cancel its
     * effect." is as unanswerable with an empty Stack as "Choose 1 Forward." is with an empty
     * board. {@link ActionResolverPatterns#CHOOSE_CHARACTER_PATTERN} cannot read these at all —
     * its list of things a choice can name is card kinds, and an ability waiting to resolve is
     * not a card in any zone that pattern scans.
     *
     * <p>{@link #stackCancelFilter} decodes the cancels among them and is preferred where it
     * does, since it also reads the "choosing a Character you control" qualifier. It is consulted
     * only once the opening choice is known to name a Stack entry: it is unanchored, and a text
     * that chooses a Forward and cancels something later would otherwise be read as choosing off
     * the Stack. What is left is the choice that does something other than cancel (Famfrit 25-088H
     * puts the triggering Forward into the Break Zone), which the entry kind alone answers.
     *
     * <p>A qualifier past the kind ("triggered from a Forward") is not enforced, matching what
     * {@code CANCEL_ABILITY_ON_STACK} does with the same phrase: this decides whether a cast may
     * happen, and being narrower than the engine can actually verify would refuse legal ones.
     */
    static Predicate<StackEntry> mandatoryCastStackChoice(String summonEffect, boolean casterIsP1) {
        if (summonEffect == null) return null;
        String text = stripExBurstPrefix(summonEffect).trim();
        Matcher opening = OPENING_MANDATORY_CHOICE.matcher(text);
        if (!opening.find()) return null;
        Matcher kind = OPENING_CHOICE_ON_STACK.matcher(opening.group("what").trim());
        if (!kind.find()) return null;
        Predicate<StackEntry> cancel = stackCancelFilter(text, casterIsP1);
        if (cancel != null) return cancel;
        String types = kind.group("types");
        return types != null ? parseAbilityTypeFilter(types) : null;
    }

    /**
     * Whether the Summon's opening choice is answered by a card in the caster's own Damage Zone
     * — Ark 23-113R, which cannot be cast before its caster has taken any damage.
     */
    static boolean mandatoryCastNeedsOwnDamageZoneCard(String summonEffect) {
        return summonEffect != null
                && OPENING_CHOICE_FROM_DAMAGE_ZONE.matcher(stripExBurstPrefix(summonEffect).trim()).find();
    }

    /**
     * The {@code costCmp} sentinel meaning "whatever the dearest card on the board costs", left
     * for {@link #selectTargets} to resolve — the shape {@code "or_…"} already uses in this slot
     * for a multi-value cost, and for the same reason: the selection layer takes one cost value
     * and one comparison, so anything it cannot compute itself has to arrive spelled in them.
     */
    static final String COST_SUPERLATIVE_HIGHEST = "highest";

    /**
     * Chooses the targets a followup will act on, from the field or — when {@code zone} is
     * non-null — from a Break Zone.
     *
     * <p>{@code opponentZone} and {@code bothZones} name the Break Zone scope and are mutually
     * exclusive: "either player's Break Zone" sets {@code bothZones} and leaves
     * {@code opponentZone} false, so the two have to travel together. There is deliberately no
     * overload that omits {@code bothZones} — one existed, defaulted it to false, and silently
     * narrowed every card that reaches across the table to the resolving player's own Break Zone
     * while the log still said "in either player's Break Zone". Every caller states the scope.
     */
    static List<ForwardTarget> selectTargets(GameContext ctx,
            int maxCount, boolean upTo, boolean opponentOnly, boolean selfOnly,
            String condition, String element, String zone, boolean opponentZone, boolean bothZones,
            int costVal, String costCmp, int powerVal, String powerCmp,
            boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter, String categoryFilter, String excludeName, boolean inclSummons,
            String excludeElement, boolean withoutMulticard) {
        return selectTargets(ctx, maxCount, upTo, opponentOnly, selfOnly, condition, element, zone,
                opponentZone, bothZones, costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups,
                inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons,
                excludeElement, withoutMulticard, PickGate.ANY);
    }

    /**
     * As above, with {@code gate} binding which eligible cards may be taken together — "with
     * different names" (15-140S Rufus).
     *
     * <p>Only a single Break Zone selection can carry one. The field pickers and the either-player
     * Break Zone picker take no gate, so a gate aimed at them is refused rather than dropped; the
     * choose chain declines such a text before it gets this far.
     */
    static List<ForwardTarget> selectTargets(GameContext ctx,
            int maxCount, boolean upTo, boolean opponentOnly, boolean selfOnly,
            String condition, String element, String zone, boolean opponentZone, boolean bothZones,
            int costVal, String costCmp, int powerVal, String powerCmp,
            boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            String jobFilter, String cardNameFilter, String categoryFilter, String excludeName, boolean inclSummons,
            String excludeElement, boolean withoutMulticard, PickGate gate) {
        if (gate != PickGate.ANY && (zone == null || bothZones))
            throw new IllegalArgumentException("a pick gate needs a single Break Zone selection");
        List<ForwardTarget> preloaded = ctx.consumePreloadedTargets();
        if (preloaded != null) return chose(ctx, preloaded);
        // "of the highest cost" arrives as a sentinel because the ceiling is not printed — it is
        // whatever is dearest on the board as this resolves. Read it now and hand the selection
        // layer an ordinary exact-cost filter, so every caller below stays unaware of it.
        //
        // Resolving here rather than at parse time is what makes it correct, and resolving it at
        // all is what makes it safe: meetsCostConstraint short-circuits to true on a negative cost
        // value, so a sentinel that reached the filter unresolved would offer every Forward on the
        // board instead of the dearest one. An empty board leaves -1, and returning nothing then
        // is right — there is no highest cost among no cards.
        if (COST_SUPERLATIVE_HIGHEST.equals(costCmp)) {
            costVal = ctx.highestFieldCost(opponentOnly, selfOnly, inclForwards, inclBackups, inclMonsters);
            costCmp = null;
            if (costVal < 0) return chose(ctx, List.of());
        }
        List<ForwardTarget> result = zone != null && gate != PickGate.ANY
                ? ctx.selectCharactersFromBreakZone(new TargetSpec(maxCount, upTo, opponentOnly, selfOnly,
                        condition, element, costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups,
                        inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons,
                        excludeElement, withoutMulticard, zone, opponentZone, bothZones), gate)
                : zone != null
                ? ctx.selectCharactersFromBreakZone(maxCount, upTo, opponentZone, bothZones, condition, element,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, excludeElement, withoutMulticard)
                : ctx.selectCharacters(maxCount, upTo, opponentOnly, selfOnly, condition, element,
                        costVal, costCmp, powerVal, powerCmp, inclForwards, inclBackups, inclMonsters, jobFilter, cardNameFilter, categoryFilter, excludeName, inclSummons, excludeElement, withoutMulticard);
        return chose(ctx, result);
    }

    /**
     * What every exit from {@link #selectTargets} does with the cards it settled on: records them
     * for the followups that read them back, and applies any armed mark. A choice that came back
     * empty also marks the effect fizzled, as a primitive that could not do what it was told does —
     * "choose 1 Forward … in your Break Zone. You may play it onto the field. If you do so, …"
     * (28-074C Rikku) chose nothing once the Forward had left, played nothing, and so has not done
     * it: the "if you do so" stays shut.
     */
    private static List<ForwardTarget> chose(GameContext ctx, List<ForwardTarget> targets) {
        ctx.recordChosenTargets(targets);
        if (targets.isEmpty()) ctx.markEffectFizzled();
        return applyArmedMarks(ctx, targets);
    }

    /**
     * Applies any delayed-trigger mark armed for this selection to {@code targets}, then returns
     * them unchanged. Applying it here — between choosing the targets and the ability acting on
     * them — is what lets "When it is put from the field into the Break Zone this turn, …" survive
     * a primary that breaks the target outright.
     */
    private static List<ForwardTarget> applyArmedMarks(GameContext ctx, List<ForwardTarget> targets) {
        GameContext.DelayedBzEffect armed = ctx.consumeEffectOnFieldToBzMark();
        if (armed != null) targets.forEach(t -> ctx.markTargetEffectOnFieldToBzThisTurn(t, armed));
        if (ctx.consumeRfgInsteadOfBzMark()) targets.forEach(ctx::markTargetRfgInsteadOfBzThisTurn);
        return targets;
    }
}
