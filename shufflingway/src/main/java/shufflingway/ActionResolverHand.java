package shufflingway;

import static shufflingway.ActionResolverPatterns.*;

import static shufflingway.ActionResolver.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hand parsers split out of {@link ActionResolver}.
 *
 * <p>Bodies only: {@code ActionResolver} keeps every dispatch chain and calls these
 * through a wildcard static import, so call order -- which is load-bearing, because
 * matchers use {@code find()} -- is unchanged.
 */
final class ActionResolverHand {

	private ActionResolverHand() {}

    /**
     * 2-134C Horne — see {@link ActionResolverPatterns#DRAW_PER_JOB_THEN_BOTTOM_AS_MANY}. Draws one
     * per Job Moogle you control, then puts back as many as were actually drawn: a short deck draws
     * fewer, and the put-back follows the draw rather than the count.
     */
    static Consumer<GameContext> tryParseDrawPerJobThenBottomAsMany(String text) {
        Matcher m = DRAW_PER_JOB_THEN_BOTTOM_AS_MANY.matcher(text.trim());
        if (!m.matches()) return null;
        String job = m.group("job").trim();
        return ctx -> {
            int n = ctx.countSelfFieldCards(true, true, true, job, null);
            ctx.logEntry("Effect: Draw 1 card for each Job " + job + " you control (" + n + ")");
            if (n <= 0) return;
            int before = ctx.yourHandSize();
            ctx.drawCards(n);
            int drawn = Math.max(0, ctx.yourHandSize() - before);
            if (drawn > 0) ctx.placeFromHandToBottomOfDeck(drawn);
        };
    }

    /**
     * Parses "If your opponent has [no | N cards or less] cards in his/her hand, [effect]."
     * The inner effect is parsed recursively; returns {@code null} if the inner effect is
     * not yet supported.
     */
    static Consumer<GameContext> tryParseConditionalOpponentHand(
            String text, CardData source, int xValue) {
        Matcher m = OPPONENT_HAND_CONDITION_PATTERN.matcher(text.trim());
        if (!m.matches()) return null;
        String nStr      = m.group("n");
        int    threshold = nStr != null ? Integer.parseInt(nStr) : 0;
        String innerText = m.group("effect").trim();
        Consumer<GameContext> inner = parse(innerText, source, xValue);
        if (inner == null) return null;
        return ctx -> {
            int hs = ctx.opponentHandSize();
            boolean condMet = (nStr != null) ? hs <= threshold : hs == 0;
            if (!condMet) return;
            ctx.logEntry("[Hand condition] opponent has " + hs
                    + " card(s) — " + innerText);
            inner.accept(ctx);
        };
    }
    static Consumer<GameContext> tryParseConditionalOpponentHandMin(
            String text, CardData source, int xValue) {
        Matcher m = OPPONENT_HAND_MIN_CONDITION_PATTERN.matcher(text.trim());
        if (!m.matches()) return null;
        int minThreshold = Integer.parseInt(m.group("n"));
        String innerText = m.group("effect").trim();
        Consumer<GameContext> inner = parse(innerText, source, xValue);
        if (inner == null) return null;
        return ctx -> {
            int hs = ctx.opponentHandSize();
            if (hs < minThreshold) return;
            ctx.logEntry("[Hand condition] opponent has " + hs + " card(s) — " + innerText);
            inner.accept(ctx);
        };
    }
    static Consumer<GameContext> tryParseDiscardConditionalElement(String text, CardData source, int xValue) {
        Matcher m = DISCARD_CONDITIONAL_ELEMENT.matcher(text.trim());
        if (!m.find()) return null;
        String elem1 = m.group("elem1").trim();
        String eff1  = m.group("eff1").trim();
        String elem2 = m.group("elem2").trim();
        String eff2  = m.group("eff2").trim();
        Consumer<GameContext> effect1 = parse(eff1, source, xValue);
        Consumer<GameContext> effect2 = parse(eff2, source, xValue);
        if (effect1 == null && effect2 == null) return null;
        final Consumer<GameContext> e1 = effect1;
        final Consumer<GameContext> e2 = effect2;
        return ctx -> {
            List<String> discarded = ctx.lastDiscardedCostCardElements();
            if (discarded.isEmpty()) {
                ctx.logEntry("Discard conditional: no cost card recorded");
                return;
            }
            // The two branches are independent conditions, not an if/else: a multi-element discard
            // (e.g. Water/Fire) is a card of both elements, so it satisfies — and triggers — both.
            boolean matched = false;
            if (discardedIsOfElement(discarded, elem1)) {
                matched = true;
                if (e1 != null) e1.accept(ctx);
                else ctx.logEntry("Discard conditional: " + elem1 + " branch not implemented");
            }
            if (discardedIsOfElement(discarded, elem2)) {
                matched = true;
                if (e2 != null) e2.accept(ctx);
                else ctx.logEntry("Discard conditional: " + elem2 + " branch not implemented");
            }
            if (!matched)
                ctx.logEntry("Discard conditional: element " + String.join("/", discarded) + " matches neither branch");
        };
    }
    static Consumer<GameContext> tryParseDiscardConditionalElementSingle(String text, CardData source, int xValue) {
        Matcher m = DISCARD_CONDITIONAL_ELEMENT_SINGLE.matcher(text.trim());
        if (!m.matches()) return null;
        String elem   = m.group("elem").trim();
        String effTxt = m.group("effect").trim();
        Consumer<GameContext> effect = parse(effTxt, source, xValue);
        if (effect == null) return null;
        // "also Freeze it" (26-096C Mini Fighter): "it" is what the sentence before this one chose.
        BiConsumer<GameContext, List<ForwardTarget>> onChosen =
                TRIGGERED_TARGET_ACTION_BARE.matcher(effTxt).matches() ? parseTargetAction(effTxt, xValue) : null;
        return ctx -> {
            List<String> discarded = ctx.lastDiscardedCostCardElements();
            if (discarded.isEmpty()) {
                ctx.logEntry("Discard conditional: no cost card recorded");
                return;
            }
            String discardedElem = String.join("/", discarded);
            if (discardedIsOfElement(discarded, elem)) {
                ctx.logEntry("Discard conditional: discarded " + discardedElem + " card — bonus applies");
                List<ForwardTarget> chosen = onChosen == null ? List.of() : ctx.lastChosenTargets();
                if (chosen.isEmpty()) effect.accept(ctx);
                else onChosen.accept(ctx, chosen);
            } else {
                ctx.logEntry("Discard conditional: discarded card is " + discardedElem + ", not " + elem + " — no bonus");
            }
        };
    }
    static Consumer<GameContext> tryParseDiscardConditionalTargetLoseAbilities(String text) {
        Matcher m = DISCARD_CONDITIONAL_TARGET_LOSE_ABILITIES.matcher(text.trim());
        if (!m.matches()) return null;
        final String needElem = m.group("elem").trim();
        return ctx -> {
            List<String> discarded = ctx.lastDiscardedCostCardElements();
            if (discarded.isEmpty()) { ctx.logEntry("Discard conditional: no cost card recorded"); return; }
            String de = String.join("/", discarded);
            if (discardedIsOfElement(discarded, needElem)) {
                ctx.logEntry("Discard conditional: discarded " + de
                        + " card — chosen Forward loses all abilities until end of turn");
                for (ForwardTarget t : ctx.lastChosenTargets()) ctx.targetLoseAllAbilitiesUntilEndOfTurn(t);
            } else {
                ctx.logEntry("Discard conditional: discarded card is " + de + ", not " + needElem + " — no ability loss");
            }
        };
    }
    static Consumer<GameContext> tryParseDrawDiscardIfMultiElement(String text) {
        Matcher m = DRAW_DISCARD_IF_MULTI_ELEMENT.matcher(text.trim());
        if (!m.matches()) return null;
        int d1 = Integer.parseInt(m.group("d1"));
        int x1 = Integer.parseInt(m.group("x1"));
        int d2 = Integer.parseInt(m.group("d2"));
        int x2 = Integer.parseInt(m.group("x2"));
        return ctx -> {
            ctx.logEntry("Effect: Draw " + d1 + ", then discard " + x1);
            ctx.drawCards(d1);
            ctx.selfDiscard(x1);
            if (ctx.lastDiscardedCardIsMultiElement()) {
                ctx.logEntry("Effect: discarded a Multi-Element card — Draw " + d2 + ", then discard " + x2 + " again");
                ctx.drawCards(d2);
                ctx.selfDiscard(x2);
            } else {
                ctx.logEntry("Effect: discarded card is not Multi-Element — no repeat");
            }
        };
    }
    /**
     * Parses "if each player has no cards in their hand(s), [effect]." — the inner effect resolves
     * only when both the controller's and the opponent's hands are empty at resolution time.
     */
    static Consumer<GameContext> tryParseIfEachPlayerEmptyHand(String text, CardData source, int xValue) {
        Matcher m = IF_EACH_PLAYER_EMPTY_HAND_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> inner = parse(m.group("effect").trim(), source, xValue);
        if (inner == null) return null;
        return ctx -> {
            int yours = ctx.yourHandSize();
            int theirs = ctx.opponentHandSize();
            if (yours == 0 && theirs == 0) {
                ctx.logEntry("Effect: both players have empty hands — condition met");
                inner.accept(ctx);
            } else {
                ctx.logEntry("Effect: hands not empty (you " + yours + ", opponent " + theirs + ") — skipped");
            }
        };
    }
    /**
     * Parses "if you have no cards in your hand, [effect]" — 30-018C Blue Mage. The hand is the
     * controller's, read at resolution.
     */
    static Consumer<GameContext> tryParseIfSelfEmptyHand(String text, CardData source, int xValue) {
        Matcher m = IF_SELF_EMPTY_HAND_GATE.matcher(text.trim());
        if (!m.matches()) return null;
        String innerText = m.group("effect").trim();
        Consumer<GameContext> inner = parse(innerText, source, xValue);
        if (inner == null) return null;
        return ctx -> {
            int yours = ctx.yourHandSize();
            if (yours != 0) {
                ctx.logEntry("Effect: you have " + yours + " card(s) in hand — skipped");
                return;
            }
            ctx.logEntry("Effect: your hand is empty — " + innerText);
            inner.accept(ctx);
        };
    }
    /**
     * Whether the condition on the size of a hand that {@code text} opens on holds now, or
     * {@code null} when it opens on none: "if your opponent has no cards in his/her hand, …"
     * (10-026C Bard), "N cards or less" (22-025C Cloud of Darkness), "N cards or more" (25-022C
     * Edward), "if you have no cards in your hand, …" (30-018C Blue Mage), "if you have N or more
     * cards in your hand, …" (10-080H Basch) and both hands empty (15-041L Lightning).
     *
     * <p>Read off the patterns the parsers above gate the resolution with, so the two looks a
     * conditional auto-ability takes ({@link ActionResolverGate#triggerConditionHolds}) ask the
     * same question. An "… instead" upgrade is no gate: what it upgrades happens either way.
     */
    static Boolean handConditionHolds(String text, GameContext ctx) {
        String t = text.trim();
        Matcher atMost = OPPONENT_HAND_CONDITION_PATTERN.matcher(t);
        if (atMost.matches())
            return atMost.group("instead") != null ? null
                    : ctx.opponentHandSize() <= (atMost.group("n") == null ? 0 : Integer.parseInt(atMost.group("n")));
        Matcher atLeast = OPPONENT_HAND_MIN_CONDITION_PATTERN.matcher(t);
        if (atLeast.matches()) return ctx.opponentHandSize() >= Integer.parseInt(atLeast.group("n"));
        if (IF_SELF_EMPTY_HAND_GATE.matcher(t).matches()) return ctx.yourHandSize() == 0;
        if (IF_EACH_PLAYER_EMPTY_HAND_GATE.matcher(t).matches())
            return ctx.yourHandSize() == 0 && ctx.opponentHandSize() == 0;
        // The first threshold is the condition; Basch's second only adds to what it lets through.
        Matcher ownAtLeast = IF_HAND_SIZE_SELF_BOOST.matcher(t);
        if (ownAtLeast.matches()) return ctx.yourHandSize() >= Integer.parseInt(ownAtLeast.group("min1"));
        return null;
    }
    /**
     * Parses "place [up to N | any number of] cards from your hand at the bottom of your deck in
     * any order. Then, draw the same number of cards [as were returned to your deck]." — 8-047C
     * Waltrill and 3-122C Artemicion. Returning nothing is a legal choice on both, in which case
     * no cards are drawn.
     *
     * <p>"Any number" is passed as {@link Integer#MAX_VALUE} rather than as the hand size read at
     * parse time: the parsed Consumer is a long-lived singleton the engine reuses, so a count
     * captured now would be a different hand's by the time it resolves. Both sides of
     * {@code placeUpToFromHandToBottomOfDeck} clamp with {@code Math.min(max, hand.size())}, so
     * the sentinel resolves to "all of it" at the only moment that can be answered correctly.
     */
    static Consumer<GameContext> tryParsePlaceUpToHandToBottomThenRedraw(String text) {
        Matcher m = PLACE_UP_TO_HAND_TO_BOTTOM_THEN_REDRAW.matcher(text);
        if (!m.find()) return null;
        final int max = m.group("max") != null ? Integer.parseInt(m.group("max")) : Integer.MAX_VALUE;
        final String cap = max == Integer.MAX_VALUE ? "any number of" : "up to " + max;
        return ctx -> {
            ctx.logEntry("Effect: Place " + cap + " card(s) at bottom of deck, then draw that many");
            int placed = ctx.placeUpToFromHandToBottomOfDeck(max);
            if (placed > 0) ctx.drawCards(placed);
            else            ctx.logEntry("Effect: No cards returned — no cards drawn");
        };
    }
    /** {@link ActionResolverPatterns#DRAW_THEN_PUT_HAND_ON_TOP_OR_BOTTOM} — 10-125H Leviathan. */
    static Consumer<GameContext> tryParseDrawThenPutHandOnTopOrBottom(String text) {
        Matcher m = DRAW_THEN_PUT_HAND_ON_TOP_OR_BOTTOM.matcher(text.trim());
        if (!m.matches()) return null;
        int drawCount = Integer.parseInt(m.group("draw"));
        int putCount  = Integer.parseInt(m.group("put"));
        return ctx -> {
            ctx.logEntry("Effect: Draw " + drawCount + " card(s), then put " + putCount
                    + " card(s) on the top or bottom of deck");
            ctx.drawCards(drawCount);
            ctx.placeFromHandOnTopOrBottomOfDeck(putCount);
        };
    }
    static Consumer<GameContext> tryParseDrawThenPlaceHandToBottom(String text) {
        Matcher m = DRAW_THEN_PLACE_HAND_TO_BOTTOM.matcher(text);
        if (!m.find()) return null;
        int drawCount  = Integer.parseInt(m.group(1));
        int placeCount = Integer.parseInt(m.group(2));
        return ctx -> {
            ctx.logEntry("Effect: Draw " + drawCount + " card(s), then place " + placeCount + " card(s) at bottom of deck");
            ctx.drawCards(drawCount);
            ctx.placeFromHandToBottomOfDeck(placeCount);
        };
    }
    static Consumer<GameContext> tryParseDrawDiscardRetriggerIfCardName(String text, CardData source) {
        Matcher m = DRAW_DISCARD_RETRIGGER_IF_CARD_NAME.matcher(text);
        if (!m.find()) return null;
        int drawCount    = Integer.parseInt(m.group("draw"));
        int discardCount = Integer.parseInt(m.group("discard"));
        String cardName  = m.group("name").trim();
        return ctx -> {
            ctx.logEntry("Effect: Draw " + drawCount + ", then discard " + discardCount);
            ctx.drawCards(drawCount);
            ctx.selfDiscard(discardCount);
            if (cardName.equalsIgnoreCase(ctx.lastDiscardedCardName())) {
                ctx.logEntry("Effect: Discarded Card Name " + cardName + " — triggering auto-ability again");
                ctx.retriggerAutoAbility(source, "beginning of attack phase");
            }
        };
    }
    static Consumer<GameContext> tryParseDrawOnePerForwardCapped(String text) {
        Matcher m = DRAW_ONE_PER_FORWARD_CAPPED.matcher(text.trim());
        if (!m.matches()) return null;
        int cap = Integer.parseInt(m.group("cap"));
        return ctx -> {
            int forwards = ctx.selfForwardCount();
            int draws = Math.min(forwards, cap);
            ctx.logEntry("Effect: Draw 1 per Forward you control (" + forwards + "), up to " + cap
                    + " → draw " + draws);
            if (draws > 0) ctx.drawCards(draws);
        };
    }
    /**
     * Composes "&lt;effect&gt;. [Then,] draw N card(s)." from the leading effect plus the draw.
     *
     * <p>Without this the trailing draw is lost: some pattern matches the leading sentences, and
     * because it matched, {@code parse()} returns before reaching the sentence-splitting fallback
     * that would have picked the draw up. Recursing through {@code parse()} for the head keeps the
     * leading effect resolving exactly as it does on its own, so this only ever adds the draw.
     *
     * <p>Returns {@code null} when the head does not parse, leaving such texts to the existing
     * chain rather than half-resolving them.
     */
    /**
     * The leading effect of "&lt;effect&gt;. [Then,] draw N card(s).", or {@code null} if the text
     * is not that shape. Shared so parse() and both reporting chains split it identically.
     *
     * <p>A use-restriction sentence often sits after the draw ("… Draw 1 card. You can only use
     * this ability once per turn." — 26-123L Zodiark), which would defeat the end-anchor.
     * Restrictions are captured as flags on the ability rather than executed here, so matching
     * against the stripped text loses nothing.
     */
    static String trailingDrawHead(String text) {
        String matchOn = stripRestrictionSentences(text);
        if (matchOn.isEmpty()) matchOn = text;

        Matcher m = TRAILING_DRAW_SUFFIX.matcher(matchOn.trim());
        if (!m.find()) return null;

        String head = m.group("head").trim();
        return head.isEmpty() ? null : head;
    }

    static Consumer<GameContext> tryParseTrailingDraw(String text, CardData source, int xValue) {
        String matchOn = stripRestrictionSentences(text);
        if (matchOn.isEmpty()) matchOn = text;

        Matcher m = TRAILING_DRAW_SUFFIX.matcher(matchOn.trim());
        if (!m.find()) return null;

        String head = m.group("head").trim();
        if (head.isEmpty()) return null;
        // A head that opens with a condition governs the draw too, so splitting the draw off the
        // end takes it out of the gate: 27-068R Prompto drew a card at the beginning of every
        // Attack Phase whether or not he controlled the three Forwards his ability names. The
        // whole text is left to the gate parsers, which read the draw as part of what they gate.
        if (LEADING_CONDITION_SENTENCE.matcher(head).lookingAt()) return null;
        // The same for a head ending in an "If/When you do so" payoff: the draw is part of that
        // payoff. 5-071R Leyak's FAQ — if Leyak has left the field before it resolves, it can't be
        // put into the Break Zone, so it neither activates the Characters nor draws. The whole text
        // is left to tryParseWhenYouDoSoSequence, whose followup reads the draw with the rest.
        if (WHEN_YOU_DO_SO_SEQUENCE.matcher(head).find()) return null;

        Consumer<GameContext> headEffect = parse(head, source, xValue);
        if (headEffect == null) return null;

        Consumer<GameContext> draw = tryParseDrawCards(m.group("draw"));
        if (draw == null) return null;

        return ctx -> {
            headEffect.accept(ctx);
            draw.accept(ctx);
        };
    }

    /**
     * {@link ActionResolverPatterns#DRAW_PER_TYPE_DISCARDED_TO_CAST} — 13-120H Doga. Counts the
     * cards of the named type among those discarded to pay for the source's own cast, so a copy
     * that arrived without being paid for draws nothing. Only when the card named is the source.
     */
    static Consumer<GameContext> tryParseDrawPerTypeDiscardedToCast(String text, CardData source) {
        Matcher m = DRAW_PER_TYPE_DISCARDED_TO_CAST.matcher(text.trim());
        if (!m.matches() || source == null || !m.group("name").trim().equalsIgnoreCase(source.name())) return null;
        String  type    = m.group("type");
        boolean anyCard = type.equalsIgnoreCase("card");
        return ctx -> {
            int n = 0;
            for (CardData d : ctx.cardsDiscardedToCastList(source))
                if (anyCard || d.type().equalsIgnoreCase(type)) n++;
            ctx.logEntry("Effect: Draw 1 card for each " + type + " discarded to cast " + source.name() + " (" + n + ")");
            if (n > 0) ctx.drawCards(n);
        };
    }

    /**
     * {@link ActionResolverPatterns#DRAW_PER_BREAK_ZONE_CARDS} — 20-120C Fisher, who is in the Break
     * Zone himself by then, put there as the cost.
     */
    static Consumer<GameContext> tryParseDrawPerBreakZoneCards(String text) {
        Matcher m = DRAW_PER_BREAK_ZONE_CARDS.matcher(text.trim());
        if (!m.matches()) return null;
        int    draw    = Integer.parseInt(m.group("draw"));
        int    per     = Integer.parseInt(m.group("per"));
        String element = m.group("element");
        return ctx -> {
            int held = ctx.countSelfBreakZoneMatching(true, true, true, true, element, -1);
            int n    = draw * (held / per);
            ctx.logEntry("Effect: Draw " + draw + " card(s) for every " + per + (element == null ? "" : " " + element)
                    + " cards in the Break Zone (" + held + " → " + n + ")");
            if (n > 0) ctx.drawCards(n);
        };
    }
    /**
     * "Draw N card(s) and [effect]." — 13-119L Sophie's "draw 1 card and Sophie deals your opponent
     * 1 point of damage", 21-133S's "draw 1 card and gain 《C》". The draw, then the rest, which has
     * to parse whole for either to be claimed; {@link ActionResolverPatterns#DRAW_CARDS} refuses
     * the " and " tail, so this is the one reading of it.
     */
    static Consumer<GameContext> tryParseLeadingDrawAnd(String text, CardData source, int xValue) {
        Matcher m = LEADING_DRAW_AND.matcher(text.trim());
        if (!m.matches()) return null;
        int drawCount = Integer.parseInt(m.group("count"));
        Consumer<GameContext> then = parse(m.group("rest").trim(), source, xValue);
        if (then == null) return null;
        return ctx -> {
            ctx.logEntry("Effect: Draw " + drawCount + " card(s)");
            ctx.drawCards(drawCount);
            then.accept(ctx);
        };
    }

    static Consumer<GameContext> tryParseDrawCards(String text) {
        Matcher m = DRAW_CARDS.matcher(text);
        if (!m.find()) return null;
        int drawCount = Integer.parseInt(m.group(1));
        String discardStr = m.group(2);
        if (discardStr == null) {
            return ctx -> {
                ctx.logEntry("Effect: Draw " + drawCount + " card(s)");
                ctx.drawCards(drawCount);
            };
        }
        int discardCount = Integer.parseInt(discardStr);
        return ctx -> {
            ctx.logEntry("Effect: Draw " + drawCount + ", then discard " + discardCount);
            ctx.drawCards(drawCount);
            ctx.selfDiscard(discardCount);
        };
    }
    /** Parses "Discard N card(s), then draw M card(s)" as a standalone effect. */
    static Consumer<GameContext> tryParseDiscardThenDraw(String text) {
        Matcher m = DISCARD_THEN_DRAW.matcher(text);
        if (!m.find()) return null;
        int discardCount = Integer.parseInt(m.group(1));
        int drawCount    = Integer.parseInt(m.group(2));
        return ctx -> {
            ctx.logEntry("Effect: Discard " + discardCount + ", then draw " + drawCount);
            ctx.selfDiscard(discardCount);
            ctx.drawCards(drawCount);
        };
    }
    /** Parses "Discard your hand. Then, draw N card(s)" as a standalone effect. */
    static Consumer<GameContext> tryParseDiscardHandThenDraw(String text) {
        Matcher m = DISCARD_HAND_THEN_DRAW.matcher(text);
        if (!m.find()) return null;
        int drawCount = Integer.parseInt(m.group(1));
        return ctx -> {
            ctx.logEntry("Effect: Discard hand, then draw " + drawCount);
            ctx.selfDiscardEntireHand();
            ctx.drawCards(drawCount);
        };
    }
    /** Parses "Discard your hand." (or "Discard all your hand.") as a standalone effect. */
    static Consumer<GameContext> tryParseDiscardHand(String text) {
        if (!DISCARD_HAND.matcher(text).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Discard hand");
            ctx.selfDiscardEntireHand();
        };
    }
    /**
     * Parses "discard 1 &lt;Type&gt;." — player must discard one card of that type from hand.
     * Fizzles (marks no progress) when no eligible card is available.
     * The "you may" qualifier is handled at the AutoAbility layer before this is reached.
     */
    /**
     * "discard 1 Category X [type]." — 25-003C AVALANCHE Member. Mandatory once reached: the
     * ability's "you may" was lifted to the trigger, which has already asked. Nothing to discard
     * marks the effect fizzled, so a following "When you do so" does not run.
     */
    static Consumer<GameContext> tryParseDiscardCategoryType(String text) {
        Matcher m = DISCARD_CATEGORY_TYPE_STANDALONE.matcher(text.trim());
        if (!m.matches()) return null;
        String spec = m.group("spec");
        return ctx -> {
            ctx.logEntry("Effect: Discard 1 " + spec);
            ctx.discardCardOfTypeFromHandThenIfDidSo(spec, c -> {});
        };
    }
    /**
     * "discard 1 Summon or Job Eikon." — 29-095H Ramuh (XVI). The alternation goes to
     * {@code selfDiscardByType} whole; {@code CardFilters.matchesDiscardType} reads the "or" and the
     * Job, so the dialog, the eligibility check and the AI agree. Fizzles when nothing qualifies,
     * which gates a "When you do so" behind it.
     */
    static Consumer<GameContext> tryParseDiscardTypeAlternation(String text) {
        Matcher m = DISCARD_TYPE_ALTERNATION.matcher(text.trim());
        if (!m.matches()) return null;
        String type = m.group("type").trim();
        return ctx -> {
            ctx.logEntry("Effect: Discard 1 " + type);
            ctx.selfDiscardByType(type);
        };
    }

    static Consumer<GameContext> tryParseYouMayDiscardType(String text) {
        Matcher m = DISCARD_TYPE.matcher(text);
        if (!m.find()) return null;
        // Nothing may follow the discard: a "When you do so, …" behind it (20-102L Mira, 29-095H
        // Ramuh) is the reason for the discard, and claiming the text here paid it and dropped that.
        if (!text.substring(m.end()).isBlank()) return null;
        // Nor may anything but "you may" precede it: "pay 《1》 and discard 1 Monster" is a price of
        // two parts, and reading the discard alone skipped the CP.
        if (!text.substring(0, m.start()).matches("(?i)\\s*(?:you\\s+may\\s+)?")) return null;
        String type = m.group("type");
        return ctx -> {
            ctx.logEntry("Effect: Discard 1 " + type);
            ctx.selfDiscardByType(type);
        };
    }
    /**
     * Parses "[You may] discard 1 Job [X] [from your hand]." — one card carrying that Job leaves
     * the hand.
     *
     * <p>The "you may" spelling routes to the offered discard, which is what the six printings
     * using it need: each pairs the clause with a "When you do so, …" payoff, and a discard the
     * player cannot decline would make the offer a cost rather than a choice.
     */
    static Consumer<GameContext> tryParseDiscardJobFromHand(String text) {
        Matcher m = DISCARD_JOB_FROM_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        String job = m.group("job").trim();
        boolean optional = m.group("optional") != null;
        return ctx -> {
            ctx.logEntry("Effect: " + (optional ? "May discard" : "Discard") + " 1 Job " + job + " from hand");
            if (optional) ctx.mayDiscardCardOfJobFromHand(job);
            else          ctx.selfDiscardByJob(job);
        };
    }
    /** Parses "You may discard 1 &lt;element&gt; card" — player may optionally discard a card matching the element. */
    static Consumer<GameContext> tryParseDiscardElementFromHand(String text) {
        Matcher m = DISCARD_ELEMENT_FROM_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        String element = m.group("element");
        return ctx -> {
            ctx.logEntry("Effect: May discard 1 " + element + " card from hand");
            ctx.selfDiscardByElement(element);
        };
    }
    /** Parses "Discard N cards." as a standalone effect. */
    static Consumer<GameContext> tryParseDiscardNCards(String text) {
        Matcher m = DISCARD_N_CARDS.matcher(text.trim());
        if (!m.matches()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Discard " + count + " card(s)");
            ctx.selfDiscard(count);
        };
    }
    /**
     * Parses the two-branch Category conditional on an effect discard (11-121C Porom):
     * "discard N card(s) from your hand. If the discarded card is [not] a Category X card, [effA].
     * If the discarded card is [not] a Category X card, [effB]."
     *
     * <p>Both branches must name the same Category and exactly one of them must be the negated
     * form, and both effects must themselves resolve. Anything else returns {@code null} and the
     * ability stays unread: a half-understood version of this text would discard and then pick a
     * branch on a condition nobody checked.
     */
    static Consumer<GameContext> tryParseDiscardConditionalCategoryBranches(
            String text, CardData source, int xValue) {
        Matcher m = DISCARD_CONDITIONAL_CATEGORY_BRANCHES.matcher(text.trim());
        if (!m.matches()) return null;

        String cat = m.group("cat1").trim();
        if (!cat.equalsIgnoreCase(m.group("cat2").trim())) return null;
        boolean neg1 = m.group("neg1") != null;
        boolean neg2 = m.group("neg2") != null;
        if (neg1 == neg2) return null;

        // Normalise to (matching branch, non-matching branch) so the runtime reads one way round.
        Consumer<GameContext> onMatch    = parse((neg1 ? m.group("eff2") : m.group("eff1")).trim(), source, xValue);
        Consumer<GameContext> onNoMatch  = parse((neg1 ? m.group("eff1") : m.group("eff2")).trim(), source, xValue);
        if (onMatch == null || onNoMatch == null) return null;

        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Discard " + count + " card(s), then branch on Category " + cat);
            ctx.resetEffectProgress();
            ctx.selfDiscard(count);
            // With no card discarded there is no "discarded card", so neither branch applies.
            if (!ctx.effectMadeProgress() || ctx.lastDiscardedCard() == null) {
                ctx.logEntry("Discard conditional: nothing discarded — neither branch applies");
            } else if (ctx.lastDiscardedCardIsCategory(cat)) {
                ctx.logEntry("Discard conditional: discarded a Category " + cat + " card");
                onMatch.accept(ctx);
            } else {
                ctx.logEntry("Discard conditional: discarded card is not Category " + cat);
                onNoMatch.accept(ctx);
            }
        };
    }
    /**
     * Parses "discard 1 card. If/When you do so, &lt;payoff&gt;" where the payoff names "the same
     * cost as the discarded card" or "the same card type as the discarded card" — 7-017H Meeth,
     * 8-039C Time Mage, 11-125C Alchemist, 27-067C Pictomancer (XIV).
     *
     * <p>The phrase is filled in with the discarded card's cost or type once it is known, and the
     * payoff parsed then. So that this cannot claim an ability whose payoff would not parse, every
     * card type, and a sample cost, is tried here first; with any unread, the ability stays unread.
     */
    static Consumer<GameContext> tryParseDiscardThenSameAsDiscarded(String text, CardData source) {
        Matcher m = DISCARD_THEN_SAME_AS_DISCARDED.matcher(text.trim());
        if (!m.matches()) return null;
        String payoff = m.group("payoff").trim();
        boolean when = m.group("when") != null;
        boolean byCost = SAME_COST_AS_DISCARDED.matcher(payoff).find();
        boolean byType = SAME_TYPE_AS_DISCARDED.matcher(payoff).find();
        if (byCost == byType) return null;
        List<String> samples = byCost ? List.of("1") : List.of("Forward", "Backup", "Summon", "Monster");
        for (String sample : samples) {
            String filled = fillSameAsDiscarded(payoff, byCost, sample);
            if (filled.toLowerCase(Locale.ROOT).contains("discarded card")) return null;
            if (parse(filled, source) == null) return null;
        }
        return ctx -> {
            ctx.logEntry("Effect: Discard 1 card");
            ctx.resetEffectProgress();
            ctx.planAiDiscard(text, source);
            ctx.selfDiscard(1);
            CardData discarded = ctx.lastDiscardedCard();
            if (!ctx.effectMadeProgress() || discarded == null) {
                ctx.logEntry("Effect: nothing discarded — no payoff");
                return;
            }
            String value = byCost ? String.valueOf(discarded.cost()) : discarded.type();
            String filled = fillSameAsDiscarded(payoff, byCost, value);
            Consumer<GameContext> eff = parse(filled, source);
            if (eff == null) {
                ctx.logEntry("Effect: no payoff for a discarded " + value);
                return;
            }
            ctx.logEntry("Effect: discarded " + discarded.name() + " — "
                    + (byCost ? "cost " : "type ") + value);
            afterPaying(when, source, filled, 0, eff).accept(ctx);
        };
    }

    /**
     * Parses "&lt;effect that discards 1 card&gt;. If the discarded card is a Summon, &lt;effect&gt;."
     * — 28-113R Leonora. Both halves must parse; the payoff runs only when a card was discarded
     * and it is of the named type.
     *
     * <p>"When you discard a Forward by this effect, &lt;effect&gt;" (20-112C Frimelda) is the same
     * test with the payoff as a delayed ability: it goes on the Stack once the discard has been
     * made, rather than resolving inside this one (her FAQ).
     */
    static Consumer<GameContext> tryParseDiscardThenIfDiscardedType(String text, CardData source) {
        Matcher m = DISCARD_THEN_IF_DISCARDED_TYPE.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> head = parse(m.group("head").trim(), source);
        String effText = m.group("eff").trim();
        effText = Character.toUpperCase(effText.charAt(0)) + effText.substring(1) + ".";
        Consumer<GameContext> payoff = parse(effText, source);
        if (head == null || payoff == null) return null;
        boolean when = m.group("when") != null;
        String type = when ? m.group("type2") : m.group("type");
        Consumer<GameContext> payoffRun = afterPaying(when, source, effText, 0, payoff);
        String bought = effText;
        return ctx -> {
            ctx.resetEffectProgress();
            ctx.planAiDiscardOfType(type, bought, source);
            head.accept(ctx);
            CardData discarded = ctx.lastDiscardedCard();
            if (ctx.effectMadeProgress() && discarded != null && type.equalsIgnoreCase(discarded.type())) {
                ctx.logEntry("Discard conditional: discarded a " + type);
                payoffRun.accept(ctx);
            } else {
                ctx.logEntry("Discard conditional: discarded card is not a " + type);
            }
        };
    }

    /**
     * Parses "&lt;effect that discards N cards&gt;. If 1 or more discarded cards were Category X,
     * &lt;effect&gt;" — 13-088H Elle. Both halves must parse. Only the cards this head discarded
     * count: the running list is read past the size it had before the head ran.
     */
    static Consumer<GameContext> tryParseDiscardThenIfAnyDiscardedCategory(String text, CardData source) {
        Matcher m = DISCARD_THEN_IF_ANY_DISCARDED_CATEGORY.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> head = parse(m.group("head").trim(), source);
        String effText = m.group("eff").trim();
        effText = Character.toUpperCase(effText.charAt(0)) + effText.substring(1);
        if (!effText.matches("(?s).*[.!\"]$")) effText += ".";
        Consumer<GameContext> payoff = parse(effText, source);
        if (head == null || payoff == null) return null;
        String cat = m.group("cat").trim();
        return ctx -> {
            int before = ctx.cardsDiscardedByEffect().size();
            head.accept(ctx);
            List<CardData> all = ctx.cardsDiscardedByEffect();
            boolean any = all.subList(Math.min(before, all.size()), all.size()).stream()
                    .anyMatch(c -> CardFilters.meetsCategoryFilter(c, cat));
            if (any) {
                ctx.logEntry("Discard conditional: a discarded card is Category " + cat);
                payoff.accept(ctx);
            } else {
                ctx.logEntry("Discard conditional: no discarded card is Category " + cat);
            }
        };
    }

    static String fillSameAsDiscarded(String payoff, boolean byCost, String value) {
        return byCost
                ? SAME_COST_AS_DISCARDED.matcher(payoff).replaceAll("of cost " + value)
                : SAME_TYPE_AS_DISCARDED.matcher(payoff).replaceAll(value);
    }

    /**
     * Parses "&lt;effect that discards 1 card&gt;. If the discarded card is Category X, [also]
     * &lt;effect&gt;." — 20-113R Porom. Both halves must parse; the payoff runs only when the card
     * just discarded carries the Category.
     */
    static Consumer<GameContext> tryParseDiscardThenIfDiscardedCategory(String text, CardData source) {
        Matcher m = DISCARD_THEN_IF_DISCARDED_CATEGORY.matcher(text.trim());
        if (!m.matches()) return null;
        String headText = m.group("head").trim();
        // Two-branch texts belong to tryParseDiscardConditionalCategoryBranches.
        if (headText.toLowerCase(Locale.ROOT).contains("discarded card")) return null;
        String effText = m.group("eff").trim();
        effText = Character.toUpperCase(effText.charAt(0)) + effText.substring(1) + ".";
        Consumer<GameContext> head = parse(headText, source);
        Consumer<GameContext> payoff = parse(effText, source);
        if (head == null || payoff == null) return null;
        String cat = m.group("cat").trim();
        return ctx -> {
            ctx.resetEffectProgress();
            head.accept(ctx);
            if (ctx.effectMadeProgress() && ctx.lastDiscardedCardIsCategory(cat)) {
                ctx.logEntry("Discard conditional: discarded a Category " + cat + " card");
                payoff.accept(ctx);
            } else {
                ctx.logEntry("Discard conditional: discarded card is not Category " + cat);
            }
        };
    }
    /**
     * {@link ActionResolverPatterns#EFFECT_THEN_IF_DISCARDED_CATEGORY}: the head runs, then the payoff
     * if the card discarded before it — the "When you do so" price, stood back up for the payoff —
     * is of the Category. A head that discards is {@link #tryParseDiscardThenIfDiscardedCategory}'s.
     * The payoff's "also" ("Zidane also gains") is the condition's, not part of the boost.
     */
    static Consumer<GameContext> tryParseEffectThenIfDiscardedCategory(String text, CardData source) {
        Matcher m = EFFECT_THEN_IF_DISCARDED_CATEGORY.matcher(text.trim());
        if (!m.matches()) return null;
        String headText = m.group("head").trim();
        if (headText.toLowerCase(Locale.ROOT).contains("discard")) return null;
        String effText = m.group("eff").trim().replaceFirst("(?i)\\balso\\s+(?=gains?\\b)", "");
        effText = Character.toUpperCase(effText.charAt(0)) + effText.substring(1) + ".";
        Consumer<GameContext> head = parse(headText, source);
        Consumer<GameContext> payoff = parse(effText, source);
        if (head == null || payoff == null) return null;
        String cat = m.group("cat").trim();
        return ctx -> {
            head.accept(ctx);
            if (ctx.lastDiscardedCardIsCategory(cat)) {
                ctx.logEntry("Discard conditional: discarded a Category " + cat + " card");
                payoff.accept(ctx);
            } else {
                ctx.logEntry("Discard conditional: discarded card is not Category " + cat);
            }
        };
    }
    /** Parses "Your opponent discards N card(s) [from his/her/their hand]" as a standalone effect. */
    static Consumer<GameContext> tryParseNameCardTypeOpponentDiscardDrawIfMatch(String text) {
        if (!NAME_CARD_TYPE_OPP_DISCARD_DRAW_IF_MATCH.matcher(text).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Name 1 card type, opponent discards 1, draw 1 if type matches");
            ctx.nameCardTypeOpponentDiscardDrawIfMatch();
        };
    }
    /**
     * "[effect]. Your opponent discards N card(s)." — the effect first, then the discard, both run.
     * {@link #tryParseOpponentDiscard} matches with {@code find()} and took such a text whole,
     * dropping the effect in front: 24-026H Zalera's options and 23-117L Chaos's payoff ran the
     * discard and never put the selected Forward into the Break Zone.
     *
     * <p>Claims only when the head parses on its own. Dispatched directly ahead of
     * {@link #tryParseOpponentDiscard}, so it sees only texts that one would otherwise take.
     */
    static Consumer<GameContext> tryParseEffectThenOpponentDiscard(String text, CardData source) {
        Matcher m = EFFECT_THEN_OPPONENT_DISCARD.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> head = ActionResolver.parse(m.group("head").trim(), source);
        if (head == null) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            head.accept(ctx);
            ctx.logEntry("Effect: Opponent discards " + count + " card(s)");
            ctx.forceOpponentDiscard(count);
        };
    }

    /**
     * "For each Job PSICOM you control, your opponent discards 1 card" (7-032R Jihl Nabaat) and the
     * same rate printed behind the discard (22-024L Kurasame): N cards times the count at resolution.
     */
    static Consumer<GameContext> tryParseOpponentDiscardForEach(String text) {
        Matcher m = OPPONENT_DISCARD_FOR_EACH.matcher(text.trim());
        if (!m.matches()) return null;
        boolean ahead  = m.group("job")  != null || m.group("type")  != null;
        boolean behind = m.group("job2") != null || m.group("type2") != null;
        if (ahead == behind) return null;
        String job     = ahead ? m.group("job") : m.group("job2");
        String element = ahead ? m.group("element") : m.group("element2");
        String type    = job != null ? "character" : (ahead ? m.group("type") : m.group("type2")).toLowerCase(Locale.ROOT);
        // "Job X or Card Name Y" is a union this one filter cannot hold.
        if (job != null && job.matches("(?i).*\\b(?:or|Job|Card\\s+Name)\\b.*")) return null;
        boolean all = type.equals("character");
        int per = Integer.parseInt(m.group("count"));
        return ctx -> {
            int n = ctx.countSelfFieldCards(all || type.equals("forward"), all || type.equals("backup"),
                    all || type.equals("monster"), job, null, null, element);
            ctx.logEntry("Effect: Opponent discards " + per + " card(s) for each of " + n);
            if (n > 0) ctx.forceOpponentDiscard(per * n);
        };
    }

    /**
     * "Your opponent discards N card(s)", wherever in {@code text} it stands. Declines a sentence
     * opening on "If …" or carrying a "for each …": no parser ahead of this has read the condition or
     * the rate, and the discard must not go on without it.
     */
    static Consumer<GameContext> tryParseOpponentDiscard(String text) {
        if (text.trim().regionMatches(true, 0, "if ", 0, 3)) return null;
        Matcher m = OPPONENT_DISCARD.matcher(text);
        if (!m.find()) return null;
        if (text.trim().regionMatches(true, 0, "for each ", 0, 9)
                || text.substring(m.end()).trim().regionMatches(true, 0, "for each ", 0, 9)) return null;
        int count = Integer.parseInt(m.group(1));
        return ctx -> {
            ctx.logEntry("Effect: Opponent discards " + count + " card(s)");
            ctx.forceOpponentDiscard(count);
        };
    }
    /** Parses "Each player discards N card(s) [from his/her/their hand]" — both players discard. */
    static Consumer<GameContext> tryParseEachPlayerDiscard(String text) {
        String stripped = stripRestrictionSentences(text);
        if (stripped.isEmpty()) return null;

        // Conditional per-player form: "each player who doesn't control N or more Forwards discards M card(s)"
        Matcher condFwdM = EACH_PLAYER_WHO_DOESNT_CONTROL_FORWARDS_DISCARD.matcher(stripped);
        if (condFwdM.matches()) {
            int min   = Integer.parseInt(condFwdM.group("min"));
            int count = Integer.parseInt(condFwdM.group("count"));
            return ctx -> {
                if (ctx.selfForwardCount() < min) {
                    ctx.logEntry("Effect: Self discards " + count + " (controls fewer than " + min + " Forwards)");
                    ctx.selfDiscard(count);
                }
                if (ctx.opponentForwardCount() < min) {
                    ctx.logEntry("Effect: Opponent discards " + count + " (controls fewer than " + min + " Forwards)");
                    ctx.forceOpponentDiscard(count);
                }
            };
        }

        // Compound form: "each player discards N. If you control [Card Name (X)], opponent discards M more."
        Matcher compM = EACH_PLAYER_DISCARD_WITH_CONDITIONAL.matcher(stripped);
        if (compM.matches()) {
            int count        = Integer.parseInt(compM.group("count"));
            String cardName  = compM.group("bracketname") != null
                               ? compM.group("bracketname") : compM.group("plainname");
            ControlCondition cc = new ControlCondition(
                    List.of(cardName), 0, false, null, null, null, null, 0, List.of());
            int extra = Integer.parseInt(compM.group("extra"));
            return ctx -> {
                ctx.logEntry("Effect: Each player discards " + count + " card(s)");
                ctx.selfDiscard(count);
                ctx.forceOpponentDiscard(count);
                if (ctx.controlConditionMet(cc)) {
                    ctx.logEntry("Effect: Opponent discards " + extra + " more (controlling " + cardName + ")");
                    ctx.forceOpponentDiscard(extra);
                }
            };
        }

        // Simple form: "each player discards N card(s) [from his/her/their hand]"
        Matcher m = EACH_PLAYER_DISCARD.matcher(stripped);
        if (!m.matches()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Each player discards " + count + " card(s)");
            ctx.selfDiscard(count);
            ctx.forceOpponentDiscard(count);
        };
    }
    /** Parses "Each player draws N card(s)." — both players draw. */
    static Consumer<GameContext> tryParseEachPlayerDraw(String text) {
        Matcher m = EACH_PLAYER_DRAW.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: Each player draws " + count + " card(s)");
            ctx.drawCards(count);
            ctx.drawCardsForOpponent(count);
        };
    }
    /**
     * Parses "At the end of the/this turn, each player draws N card(s)." — 17-037C Harley. The draw
     * waits for the end of the turn, in the frame of the player whose effect this is.
     */
    static Consumer<GameContext> tryParseEndOfTurnEachPlayerDraw(String text) {
        Matcher m = END_OF_TURN_EACH_PLAYER_DRAW.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> draw = tryParseEachPlayerDraw(m.group("draw"));
        if (draw == null) return null;
        return ctx -> {
            ctx.logEntry("End-of-turn effect queued: " + m.group("draw"));
            ctx.addEndOfTurnEffect(draw);
        };
    }
    /** Parses "select N [type] in/from your Break Zone and add it to your hand." */
    static Consumer<GameContext> tryParseSelectCharacterFromBzToHand(String text) {
        Matcher m = SELECT_CHARACTER_FROM_BZ_TO_HAND.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group("count"));
        String tl = m.group("type").toLowerCase(java.util.Locale.ROOT);
        boolean fwds = tl.contains("forward")   || tl.contains("character");
        boolean bkps = tl.contains("backup")    || tl.contains("character");
        boolean mons = tl.contains("monster")   || tl.contains("character");
        return ctx -> {
            ctx.logEntry("Effect: Select " + count + " " + m.group("type") + "(s) from own Break Zone → hand");
            ctx.salvageCharacterFromOwnBreakZone(count, fwds, bkps, mons);
        };
    }
    /** Ceodore: "Choose 1 Card with Warp in your Break Zone. Add it to your hand." */
    static Consumer<GameContext> tryParseChooseWarpCardFromBzToHand(String text) {
        if (!CHOOSE_WARP_CARD_FROM_BZ_TO_HAND.matcher(text.trim()).find()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Choose 1 Card with Warp from own Break Zone → hand");
            ctx.chooseWarpCardFromBreakZoneToHand();
        };
    }
    /** Parses "Return [name] to its owner's hand." or "Return [name] to your hand." */
    /**
     * "[You may] return N &lt;type&gt; you control to its owner's hand." The controller picks from
     * their own field; returning fewer than N marks the effect fizzled, so a following "When/If you
     * do so" payoff does not run.
     */
    static Consumer<GameContext> tryParseReturnOwnTypeToHand(String text) {
        Matcher m = RETURN_OWN_TYPE_TO_OWNERS_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        final boolean may   = m.group("may") != null;
        final int     count = Integer.parseInt(m.group("count"));
        final String  typeWord = m.group("type");
        final String  type  = typeWord.toLowerCase(Locale.ROOT);
        final boolean fwds  = type.startsWith("forward") || type.startsWith("character");
        final boolean bkps  = type.startsWith("backup")  || type.startsWith("character");
        final boolean mons  = type.startsWith("monster") || type.startsWith("character");
        final String  except = m.group("except") != null ? m.group("except").trim() : null;
        return ctx -> {
            ctx.logEntry("Effect: " + (may ? "You may return " : "Return ") + count + " " + typeWord
                    + (except != null ? " other than " + except : "") + " you control to its owner's hand");
            List<ForwardTarget> ts = selectTargets(ctx, count, may, false, true, null, null, null, false, false,
                    -1, null, -1, null, fwds, bkps, mons, null, null, null, except, false, null, false);
            if (ts.size() < count) {
                ctx.markEffectFizzled();
                return;
            }
            returnTargetsToOwnersHand(ctx, ts);
        };
    }

    static Consumer<GameContext> tryParseReturnNamedToHand(String text) {
        Matcher m = RETURN_NAMED_TO_OWNERS_HAND.matcher(text);
        if (m.find()) {
            String named = m.group("named").trim();
            return ctx -> {
                ctx.logEntry("Effect: Return " + named + " to its owner's hand");
                ctx.returnNamedCardToOwnersHand(named);
            };
        }
        m = RETURN_NAMED_TO_YOUR_HAND_STANDALONE.matcher(text);
        if (m.find()) {
            String named = m.group("named").trim();
            return ctx -> {
                ctx.logEntry("Effect: Return " + named + " to your hand");
                ctx.returnNamedCardToYourHand(named);
            };
        }
        // Also handle "Add [name] to your hand" — used by break-zone-origin abilities.
        m = ADD_NAMED_TO_YOUR_HAND.matcher(text);
        if (m.find()) {
            String named = m.group("named").trim();
            return ctx -> {
                ctx.logEntry("Effect: Add " + named + " to your hand");
                ctx.returnNamedCardToYourHand(named);
            };
        }
        return null;
    }
    /**
     * Aemo 23-022R: "Your opponent removes all their hand from the game face down. Your opponent
     * can look at these removed cards at any time. At the end of the turn, your opponent adds them
     * back to their hand."
     *
     * <p>All three sentences resolve through one primitive. The removal and the return are the two
     * halves of a single loan and have to be scheduled together -- see
     * {@link GameContext#opponentRemovesHandFaceDownUntilEndOfTurn} -- and the middle sentence is
     * a permission rather than an effect, carried by removing the cards face down in the first
     * place.
     *
     * <p>Must precede {@code tryParseIndependentSentences}: nothing after the first sentence names
     * what it is talking about, so the splitter takes the three apart and the last one, read alone,
     * is a return of cards that were never removed.
     *
     * <p>The trailing "You can only use this ability during your turn." is stripped before
     * matching, as the other whole-text parsers do -- it is a flag on the ability, gated at
     * activation, and the pattern is anchored at both ends.
     */
    static Consumer<GameContext> tryParseOppRfgWholeHandFaceDown(String text) {
        String matchOn = stripRestrictionSentences(text);
        if (matchOn.isEmpty()) matchOn = text;
        if (!OPP_RFG_WHOLE_HAND_FACE_DOWN_RETURN_EOT.matcher(matchOn.trim()).matches()) return null;
        return ctx -> {
            ctx.logEntry("Effect: Opponent removes their whole hand from the game face down "
                    + "until the end of the turn");
            ctx.opponentRemovesHandFaceDownUntilEndOfTurn();
        };
    }
    /** Parses "Your opponent randomly discards N card(s)" as a standalone effect. */
    static Consumer<GameContext> tryParseOpponentRandomDiscard(String text) {
        Matcher m = OPPONENT_RANDOM_DISCARD.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group(1));
        return ctx -> {
            ctx.logEntry("Effect: Opponent randomly discards " + count + " card(s)");
            ctx.forceOpponentRandomDiscard(count);
        };
    }
    /**
     * Parses "Each player randomly discards N cards from their hand. Then, any player who
     * discards a Category X card, draws M cards." — 11-035R Setzer.
     *
     * <p>Symmetric, and the payoff is settled per player against that player's own discard, so it
     * cannot be composed out of the self- and opponent-discard parsers either side of it: the two
     * rolls are independent and either, both or neither may earn its draw.
     */
    static Consumer<GameContext> tryParseEachPlayerRandomDiscardThenCategoryDraw(String text) {
        Matcher m = EACH_PLAYER_RANDOM_DISCARD_THEN_CATEGORY_DRAW.matcher(text.trim());
        if (!m.matches()) return null;
        int    count    = Integer.parseInt(m.group("count"));
        String category = m.group("category").trim();
        int    draw     = Integer.parseInt(m.group("draw"));
        return ctx -> {
            ctx.logEntry("Effect: Each player randomly discards " + count + " card(s) — a Category "
                    + category + " discard draws that player " + draw + " card(s)");
            ctx.eachPlayerRandomDiscardThenCategoryDraw(count, category, draw);
        };
    }
    /** Parses "Your opponent draws N card(s), then randomly discards M card(s)" as a standalone effect. */
    static Consumer<GameContext> tryParseOpponentDrawThenRandomDiscard(String text) {
        Matcher m = OPPONENT_DRAW_THEN_RANDOM_DISCARD.matcher(text);
        if (!m.find()) return null;
        int drawCount    = Integer.parseInt(m.group(1));
        int discardCount = Integer.parseInt(m.group(2));
        return ctx -> {
            ctx.logEntry("Effect: Opponent draws " + drawCount + ", then randomly discards " + discardCount);
            ctx.drawCardsForOpponent(drawCount);
            ctx.forceOpponentRandomDiscard(discardCount);
        };
    }
    /** Parses "Your opponent draws N card(s)." as a standalone effect. */
    static Consumer<GameContext> tryParseOpponentDraw(String text) {
        Matcher m = OPPONENT_DRAW.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group(1));
        return ctx -> {
            ctx.logEntry("Effect: Opponent draws " + count);
            ctx.drawCardsForOpponent(count);
        };
    }
    /** No-op recogniser for the Light/Dark hand-discard CP grant handled as a static card property. */
    static Consumer<GameContext> tryParseLightDarkDiscardCpGrant(String text) {
        if (CardData.LIGHT_DARK_DISCARD_CP_PATTERN.matcher(text).matches()) return ctx -> {};
        return null;
    }
    /**
     * Parses "Return all [the] [element] [targets] [control] to their owners' hands."
     */
    static Consumer<GameContext> tryParseReturnAllToHand(String text) {
        Matcher m = ALL_RETURN_TO_HAND_PATTERN.matcher(text);
        if (!m.find()) return null;

        String element  = m.group("element");
        String targets  = m.group("targets");
        boolean inclForwards, inclBackups, inclMonsters;
        if (targets == null) {
            inclForwards = true; inclBackups = true; inclMonsters = true;
        } else {
            String tgtLower = targets.toLowerCase();
            inclForwards = tgtLower.contains("forward") || tgtLower.contains("character");
            inclBackups  = tgtLower.contains("backup")  || tgtLower.contains("character");
            inclMonsters = tgtLower.contains("monster") || tgtLower.contains("character");
        }

        String control       = m.group("control");
        boolean opponentOnly = control != null && !control.toLowerCase().contains("you control");
        boolean selfOnly     = control != null && control.toLowerCase().contains("you control");

        String elemLabel    = element != null ? element + " " : "";
        String tgtLabel     = targets != null ? targets : "all";
        String controlLabel = opponentOnly ? " (opponent)" : selfOnly ? " (yours)" : "";
        String logMsg       = "Return all " + elemLabel + tgtLabel + controlLabel + " to hand";

        return ctx -> {
            ctx.logEntry("Effect: " + logMsg);
            ctx.applyMassFieldEffect(GameContext.MassAction.RETURN_TO_HAND,
                    inclForwards, inclBackups, inclMonsters,
                    opponentOnly, selfOnly, element, -1, null, -1, null, null);
        };
    }
    static Consumer<GameContext> tryParseChooseAnyNumberReturnToHand(String text) {
        Matcher m = CHOOSE_ANY_NUMBER_RETURN_TO_HAND.matcher(text);
        if (!m.matches()) return null;
        String typesRaw = m.group("types").toLowerCase(java.util.Locale.ROOT);
        boolean inclForwards = typesRaw.contains("forward") || typesRaw.contains("character");
        boolean inclBackups  = typesRaw.contains("backup")  || typesRaw.contains("character");
        boolean inclMonsters = typesRaw.contains("monster") || typesRaw.contains("character");
        String controlRaw    = m.group("control");
        boolean opponentOnly = controlRaw != null && !controlRaw.toLowerCase(java.util.Locale.ROOT).contains("you control");
        boolean selfOnly     = controlRaw != null &&  controlRaw.toLowerCase(java.util.Locale.ROOT).contains("you control");
        String typeLabel     = m.group("types");
        String controlLabel  = opponentOnly ? " (opponent's)" : selfOnly ? " (yours)" : "";
        return ctx -> {
            ctx.logEntry("Effect: Choose any number of " + typeLabel + controlLabel + " — return to hand");
            ctx.chooseAnyNumberReturnToHand(inclForwards, inclBackups, inclMonsters, opponentOnly, selfOnly);
        };
    }
    /**
     * Discard-cost sibling of {@link #tryParseCancelChosenTargetUnlessPay}: parses "If your opponent
     * doesn't discard N card(s), cancel its/their effect(s)." and cancels the in-progress selection
     * unless the opponent discards the full number of cards from hand.
     */
    static Consumer<GameContext> tryParseCancelChosenTargetUnlessDiscard(String text) {
        Matcher m = CANCEL_CHOSEN_TARGET_UNLESS_DISCARD.matcher(text.trim());
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            ctx.logEntry("Effect: cancel unless opponent discards " + count + " card(s)");
            ctx.cancelChosenSelectionUnlessOpponentDiscards(count);
        };
    }
    static Consumer<GameContext> tryParseCastSummonFromHandDiscounted(String text) {
        Matcher m = CAST_SUMMON_FROM_HAND_DISCOUNTED.matcher(text.trim());
        if (!m.find()) return null;
        final int amount = Integer.parseInt(m.group("amount"));
        return ctx -> {
            ctx.logEntry("Effect: Cast a Summon from hand (cost reduced by " + amount + ", floor 1)");
            ctx.castSummonFromHandDiscounted(amount);
        };
    }
    static Consumer<GameContext> tryParseCastSummonFromHandDiscountedAnyElement(String text) {
        Matcher m = CAST_SUMMON_FROM_HAND_DISCOUNTED_ANY_ELEMENT.matcher(text.trim());
        if (!m.matches()) return null;
        final int amount = Integer.parseInt(m.group("amount"));
        final boolean rfgAfterUse = m.group("rfg") != null;
        return ctx -> {
            ctx.logEntry("Effect: Cast a Summon from hand (cost reduced by " + amount
                    + ", floor 1, payable with CP of any Element"
                    + (rfgAfterUse ? ", removed from the game after use" : "") + ")");
            ctx.castSummonFromHandDiscountedAnyElement(amount, rfgAfterUse);
        };
    }
    static Consumer<GameContext> tryParseCastSummonFromHandFree(String text, int xValue) {
        Matcher m = CAST_SUMMON_FROM_HAND_FREE.matcher(text.trim());
        if (!m.find()) return null;
        String costStr    = m.group("cost");
        String counterRaw = m.group("counterName");
        boolean returnToHand = m.group("returnToHand") != null;
        // A counter-scaled ceiling arrives the same way a literal "X" does: the activation path
        // reads the counter count off the source card into xValue before the effect resolves.
        final int maxCost;
        if (counterRaw != null) {
            maxCost = xValue;
        } else if (costStr == null) {
            maxCost = -1;
        } else if (costStr.equalsIgnoreCase("X")) {
            maxCost = xValue;
        } else {
            maxCost = Integer.parseInt(costStr);
        }
        final String counterName = counterRaw != null ? counterRaw.trim() : null;
        String excludeRaw = m.group("excludeelems");
        String excludeElements = excludeRaw != null
                ? excludeRaw.trim().replaceAll("(?i)\\s+or\\s+", "|") : null;
        return ctx -> {
            String costDesc = maxCost < 0 ? "any cost" : "cost " + maxCost + " or less";
            ctx.logEntry("Effect: Cast 1 Summon (" + costDesc
                    + (counterName != null ? ", from " + counterName + " Counters" : "")
                    + ") from hand for free"
                    + (excludeElements != null ? " (not " + excludeElements + ")" : "")
                    + (returnToHand ? " (return to hand after use)" : ""));
            ctx.castSummonFromHandFree(maxCost, returnToHand, excludeElements);
        };
    }
    /**
     * Parses "play any number of Job X from your hand onto the field".
     */
    static Consumer<GameContext> tryParsePlayAnyNumberFromHand(String text, CardData source) {
        Matcher m = PLAY_ANY_NUMBER_FROM_HAND_PATTERN.matcher(text.trim());
        if (!m.find()) return null;

        String jobFilter = m.group("jobnm") != null ? m.group("jobnm").trim() : null;
        String cardName  = m.group("cardname") != null ? m.group("cardname").trim() : null;
        String targets   = m.group("targets");
        boolean anyType  = targets == null;
        String tgtLower  = anyType ? "" : targets.toLowerCase();
        boolean inclForwards = anyType || tgtLower.contains("forward") || tgtLower.contains("character");
        boolean inclBackups  = anyType || tgtLower.contains("backup")  || tgtLower.contains("character");
        boolean inclMonsters = anyType || tgtLower.contains("monster") || tgtLower.contains("character");

        final String fJob = jobFilter;
        return ctx -> {
            ctx.logEntry("Effect: Play any number of" + (fJob != null ? " Job " + fJob : "")
                    + (cardName != null ? " Card Name " + cardName : "") + " from hand → field");
            ctx.playAnyNumberFromHand(inclForwards, inclBackups, inclMonsters, fJob, cardName, null, null);
        };
    }

    /**
     * Parses "[Then,] you may play up to N &lt;filter&gt; from your hand onto the field" — 25-007R
     * Glenn. Read as the single-card wording, offered up to N times; declining one (or running
     * out of eligible cards) ends the offer.
     *
     * <p>"with a total cost of B or less" (28-114L Rosa) is an allowance spent across the plays:
     * each offer is the single-card wording "of cost R or less", R what is left of B. A filter
     * that already carries a per-card cost as well is declined, as the two would have to merge.
     */
    static Consumer<GameContext> tryParsePlayUpToNFromHand(String text, CardData source, int xValue) {
        Matcher m = PLAY_UP_TO_N_FROM_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        int n = Integer.parseInt(m.group("n"));
        String rest = m.group("rest").replaceAll("(?i)\\b(Forward|Backup|Monster|Character)s\\b", "$1");
        CardData[] played = new CardData[1];
        BiConsumer<GameContext, CardData> onPlayed = (ctx, card) -> played[0] = card;
        Matcher total = PLAY_WITH_TOTAL_COST.matcher(rest);
        if (!total.find()) {
            Consumer<GameContext> once = parsePlayFromHand("you may play 1 " + rest, source, xValue, false, onPlayed);
            if (once == null) return null;
            return ctx -> {
                for (int i = 0; i < n; i++) {
                    played[0] = null;
                    once.accept(ctx);
                    if (played[0] == null) break;
                }
            };
        }
        int budget = Integer.parseInt(total.group("totalcost"));
        String unbudgeted = rest.substring(0, total.start()) + rest.substring(total.end());
        if (OF_COST_CLAUSE.matcher(unbudgeted).find()) return null;
        Matcher hand = FROM_YOUR_HAND.matcher(unbudgeted);
        if (!hand.find()) return null;
        // One reading per allowance the plays can leave, so nothing is parsed at resolution.
        List<Consumer<GameContext>> offerWithin = new ArrayList<>();
        for (int left = 0; left <= budget; left++) {
            String single = "you may play 1 " + unbudgeted.substring(0, hand.start())
                    + " of cost " + left + " or less" + unbudgeted.substring(hand.start());
            Consumer<GameContext> once = parsePlayFromHand(single, source, xValue, false, onPlayed);
            if (once == null) return null;
            offerWithin.add(once);
        }
        return ctx -> {
            int left = budget;
            for (int i = 0; i < n && left >= 0; i++) {
                played[0] = null;
                offerWithin.get(left).accept(ctx);
                if (played[0] == null) break;
                left -= played[0].cost();
            }
        };
    }

    /**
     * Parses "search for … and add (it|them) to your hand. Then, you may play … from your hand
     * onto the field." — 25-007R Glenn, B-036 Shinra Soldier. Both halves must parse; the play
     * is offered whether or not the search found anything, as "Then" does not gate on it.
     */
    static Consumer<GameContext> tryParseSearchToHandThenMayPlayFromHand(String text, CardData source, int xValue) {
        Matcher m = SEARCH_TO_HAND_THEN_MAY_PLAY_FROM_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        Consumer<GameContext> search = ActionResolver.parse(m.group("search").trim() + ".", source, xValue);
        if (search == null) return null;
        String playText = m.group("play").trim() + ".";
        Consumer<GameContext> play = tryParsePlayUpToNFromHand(playText, source, xValue);
        if (play == null) play = ActionResolver.parse(playText, source, xValue);
        if (play == null) return null;
        Consumer<GameContext> fPlay = play;
        return ctx -> {
            search.accept(ctx);
            fPlay.accept(ctx);
        };
    }
    /**
     * Parses "Play 1 [type] of cost N [or less|more] from [your|his/her|their] hand onto the field".
     *
     * <p>Resolves for whichever player the context belongs to, so the possessive carries no meaning
     * here: on "your opponent may play 1 … from his/her hand" (1-060H Leon, 12-071R Shadow Lord)
     * {@code AutoAbility.opponentMay} has already flipped the context to the opponent.
     */
    static Consumer<GameContext> tryParsePlayFromHand(String text, CardData source, int xValue) {
        // "each player may play …" is two plays, one per player; this reading resolves a single
        // play. tryParseEachPlayerMayPlayFromHand takes that wording instead.
        if (EACH_PLAYER_MAY_PLAY_FROM_HAND.matcher(text).find()) return null;
        return parsePlayFromHand(text, source, xValue, false, null);
    }

    /**
     * {@link ActionResolverPatterns#PLAY_FROM_HAND_EITHER} — 29-067C Krile. Each half is read as
     * its own "Play 1 … from your hand onto the field" and must match that wording in full, or
     * neither is claimed; one card is then chosen from the union, since "1 A or 1 B" is one card.
     * {@link #tryParsePlayFromHand} used to take the sentence under {@code find()} and read the
     * whole disjunction as one card name, so nothing in any hand qualified.
     */
    static Consumer<GameContext> tryParsePlayFromHandEither(String text, CardData source, int xValue) {
        Matcher m = PLAY_FROM_HAND_EITHER.matcher(text.trim());
        if (!m.matches()) return null;
        PlaySpec first  = playBranch(m.group("first"), xValue);
        PlaySpec second = playBranch(m.group("second"), xValue);
        if (first == null || second == null) return null;
        return ctx -> {
            ctx.logEntry("Effect: Play 1" + first.label().replaceFirst(" from hand$", "") + " or 1" + second.label());
            ctx.playCharacterFromHandEither(first.filter(), second.filter());
        };
    }

    /**
     * {@link ActionResolverPatterns#PLAY_FROM_HAND_OR_SEARCH} — 6-124L Yuna. The player picks which of
     * the two to do as the ability resolves. Both halves must parse or neither is claimed:
     * {@link #tryParsePlayFromHand} alone would read the play and drop the search.
     */
    static Consumer<GameContext> tryParsePlayFromHandOrSearch(String text, CardData source, int xValue) {
        Matcher m = PLAY_FROM_HAND_OR_SEARCH.matcher(text.trim());
        if (!m.matches()) return null;
        String play   = asSentence(m.group("play"));
        String search = asSentence(m.group("search"));
        Consumer<GameContext> plays    = ActionResolver.parse(play, source, xValue);
        Consumer<GameContext> searches = ActionResolver.parse(search, source, xValue);
        if (plays == null || searches == null) return null;
        return ctx -> {
            List<String> chosen = ctx.chooseActions(source, List.of(play, search), 1, false);
            if (chosen == null || chosen.isEmpty()) return;
            (chosen.get(0).equals(play) ? plays : searches).accept(ctx);
        };
    }

    /** "search for 1 …" lifted out of a sentence, as one of its own: "Search for 1 …." */
    private static String asSentence(String clause) {
        return Character.toUpperCase(clause.charAt(0)) + clause.substring(1) + ".";
    }

    /**
     * One half of {@link #tryParsePlayFromHandEither}, as the single-card play it would be printed
     * alone, or {@code null} when that sentence does not read in full. A count-dependent cost is
     * declined: the union is filtered once, with no context to count in.
     */
    private static PlaySpec playBranch(String filter, int xValue) {
        String alone = "Play 1 " + filter.trim() + " from your hand onto the field.";
        if (!PLAY_FROM_HAND_PATTERN.matcher(alone).matches()) return null;
        PlaySpec s = playSpec(alone, xValue);
        return s == null || s.dynamic() ? null : s;
    }

    /**
     * {@link ActionResolverPatterns#BREAK_THEN_OPPONENT_MAY_PLAY_IF_BROKEN} — 3-071H Chaos, Walker
     * of the Wheel. The opponent's play is offered only when the break put the chosen Forward into
     * the Break Zone: a Forward that cannot be broken, or one removed from the game instead, earns
     * the opponent nothing. The card is held by identity across the break, since its slot does not
     * survive it.
     */
    static Consumer<GameContext> tryParseBreakThenOpponentMayPlayIfBroken(String text, CardData source,
            int xValue) {
        Matcher m = BREAK_THEN_OPPONENT_MAY_PLAY_IF_BROKEN.matcher(text.trim());
        if (!m.matches()) return null;
        PlaySpec s = playSpec(m.group("play"), xValue);
        if (s == null) return null;
        return ctx -> {
            ctx.logEntry("Effect: Choose 1 Forward opponent controls — break it; if it reaches the"
                    + " Break Zone, your opponent may play 1" + s.label());
            List<ForwardTarget> ts = selectTargets(ctx, 1, false, true, false, null, null, null,
                    false, false, -1, null, -1, null, true, false, false, null, null, null, null,
                    false, null, false);
            if (ts.isEmpty()) return;
            ForwardTarget t      = ts.get(0);
            CardData      chosen = ctx.targetCard(t);
            ctx.breakTarget(t);
            if (!ctx.isInBreakZone(chosen)) return;
            ctx.opponentMayPlayCharacterFromHand(s.inclForwards(), s.inclBackups(), s.inclMonsters(),
                    s.resolvedCost(ctx), s.resolvedCmp(), s.costVal2(), s.job(), s.name(), s.category(),
                    s.element(), s.excludeName(), s.entersDull(), s.excludeElement(), s.suppressAuto(),
                    s.withTrait());
        };
    }

    /**
     * Parses "[play 1 … from your hand onto the field.] If its cost is N or more/less, [effect]"
     * — 16-089H Zack, whose drawback lands only when the card he played is dear enough.
     *
     * <p>"Its" is the card just played, so the condition is read off what
     * {@link GameContext#playCharacterFromHand} reports back; nothing played means nothing to
     * measure, and the effect does not run. Both halves must parse or neither is claimed —
     * {@link #tryParsePlayFromHand} used to take the text alone under {@code find()} and drop the
     * drawback, which left Zack stronger than his printing.
     */
    static Consumer<GameContext> tryParsePlayFromHandThenIfItsCost(String text, CardData source, int xValue) {
        Matcher m = PLAY_FROM_HAND_THEN_IF_ITS_COST.matcher(text.trim());
        if (!m.matches()) return null;
        String play = m.group("play").trim();
        if (EACH_PLAYER_MAY_PLAY_FROM_HAND.matcher(play).find()) return null;
        String rest = m.group("rest").trim();
        Consumer<GameContext> payoff = ActionResolver.parse(
                Character.toUpperCase(rest.charAt(0)) + rest.substring(1), source, xValue);
        if (payoff == null) return null;
        int     threshold = Integer.parseInt(m.group("cost"));
        boolean orMore    = "more".equalsIgnoreCase(m.group("cmp"));
        return parsePlayFromHand(play, source, xValue, false, (ctx, played) -> {
            if (played == null) return;
            boolean met = orMore ? played.cost() >= threshold : played.cost() <= threshold;
            ctx.logEntry("Effect: " + played.name() + " costs " + played.cost()
                    + (met ? "" : " — not") + " " + threshold + " or " + (orMore ? "more" : "less"));
            if (met) payoff.accept(ctx);
        });
    }

    /**
     * Parses "[play 1 … from your hand onto the field.] When it enters the field, if it is [cond],
     * [inner]." — 16-051L Cecil, whose Backups activate only behind a Category IV Character.
     *
     * <p>"When it enters the field" is a delayed auto ability of the source, triggered by the card
     * just played, so the payoff goes on the Stack as its own entry once that card is on the field
     * and meets the condition (Cecil's FAQ). Nothing played, or a card that fails it, triggers
     * nothing. All three parts must read or none is claimed.
     */
    static Consumer<GameContext> tryParsePlayFromHandThenWhenItEntersIf(String text, CardData source, int xValue) {
        Matcher m = PLAY_FROM_HAND_THEN_WHEN_IT_ENTERS_IF.matcher(text.trim());
        if (!m.matches()) return null;
        String play = m.group("play").trim();
        if (EACH_PLAYER_MAY_PLAY_FROM_HAND.matcher(play).find()) return null;
        Predicate<CardData> cond = ActionResolver.parseRevealCondition(m.group("cond").trim());
        if (cond == null) return null;
        String inner = m.group("inner").trim();
        String innerText = Character.toUpperCase(inner.charAt(0)) + inner.substring(1) + ".";
        Consumer<GameContext> payoff = ActionResolver.parse(innerText, source, xValue);
        if (payoff == null) return null;
        return parsePlayFromHand(play, source, xValue, false, (ctx, played) -> {
            if (played == null) return;
            if (!cond.test(played)) {
                ctx.logEntry("Effect: " + played.name() + " is not " + m.group("cond").trim() + " — no trigger");
                return;
            }
            ctx.triggerWhenYouDoSo(source, innerText, xValue, payoff);
        });
    }

    /**
     * {@link ActionResolverPatterns#PLAY_FROM_HAND_WITH_RIDERS} — 26-098L Lightning, 14-019R Red XIII.
     * Each rider is applied to the card played, by identity. Lightning's "forming a party with
     * Lightning and attacking" joins it to her attack ({@link GameContext#joinAttackAsParty}); a
     * partner other than the source is not read, and the whole text is left unparsed.
     */
    static Consumer<GameContext> tryParsePlayFromHandWithRiders(String text, CardData source, int xValue) {
        Matcher m = PLAY_FROM_HAND_WITH_RIDERS.matcher(text.trim());
        if (!m.matches()) return null;
        String play = m.group("play").trim();
        if (EACH_PLAYER_MAY_PLAY_FROM_HAND.matcher(play).find()) return null;
        Matcher joinM = FORMING_PARTY_AND_ATTACKING.matcher(play);
        boolean joins = joinM.find();
        if (joins && (source == null || !joinM.group("partner").trim().equalsIgnoreCase(source.name()))) return null;
        String riders = m.group("riders").toLowerCase(Locale.ROOT);
        boolean rfgOnLeaving = riders.contains("for any reason");
        boolean returnAtEot  = riders.contains("return it to its owner's hand");
        boolean rfgAtEot     = riders.contains("end of the turn, remove it from the game");
        return parsePlayFromHand(play, source, xValue, false, (ctx, played) -> {
            if (played == null) return;
            if (joins)        ctx.joinAttackAsParty(played, source);
            if (rfgOnLeaving) ctx.removeFromGameWhenItLeavesField(played);
            if (returnAtEot)  ctx.returnToOwnersHandAtEndOfTurn(played);
            if (rfgAtEot)     ctx.removeFromGameAtEndOfTurn(played);
        });
    }

    /**
     * Parses "each player may play 1 [type] [of cost N or less] from their hand onto the field"
     * — 28-051R Black Cat.
     *
     * <p>Both players get the offer, on their own hand and their own field, so this cannot go
     * through {@link #tryParsePlayFromHand}: that one resolves for whichever player the context
     * belongs to, which would silently drop the other player's half of the effect.
     *
     * <p>Everything after "each player may" is the ordinary single-player wording, so the filters
     * are read by the same pattern rather than a second copy of it.
     */
    static Consumer<GameContext> tryParseEachPlayerMayPlayFromHand(String text, CardData source, int xValue) {
        Matcher g = EACH_PLAYER_MAY_PLAY_FROM_HAND.matcher(text);
        if (!g.find()) return null;
        return parsePlayFromHand(text.substring(g.end()), source, xValue, true, null);
    }

    /**
     * Shared body of the readings above.
     *
     * @param eachPlayer {@code true} to dispatch to the both-players primitive rather than the
     *                   single-player one; the filters are parsed identically either way.
     * @param afterPlay  run with the card the single-player play put down ({@code null} if none);
     *                   {@code null} for no follow-on. Not supported with {@code eachPlayer}.
     */
    private static Consumer<GameContext> parsePlayFromHand(String text, CardData source, int xValue,
            boolean eachPlayer, BiConsumer<GameContext, CardData> afterPlay) {
        PlaySpec s = playSpec(text, xValue);
        if (s == null) return null;
        return ctx -> {
            int cost = s.resolvedCost(ctx);
            ctx.logEntry("Effect: " + (eachPlayer ? "Each player may play 1" : "Play 1") + s.label());
            if (eachPlayer) {
                ctx.eachPlayerMayPlayCharacterFromHand(s.inclForwards(), s.inclBackups(), s.inclMonsters(),
                        cost, s.resolvedCmp(), s.costVal2(), s.job(), s.name(), s.category(), s.element(),
                        s.excludeName(), s.entersDull(), s.excludeElement(), s.suppressAuto(), s.withTrait());
            } else {
                CardData played = ctx.playCharacterFromHand(s.inclForwards(), s.inclBackups(), s.inclMonsters(),
                        cost, s.resolvedCmp(), s.costVal2(), s.job(), s.name(), s.category(), s.element(),
                        s.excludeName(), s.entersDull(), s.excludeElement(), s.suppressAuto(), s.withTrait());
                if (afterPlay != null) afterPlay.accept(ctx, played);
            }
        };
    }

    /**
     * The card a "play 1 … from your hand onto the field" payoff would take from the resolving
     * player's hand now, or {@code null} — the card the AI plays, see
     * {@link GameContext#bestPlayableFromHand}. Read by the optional-cost payers so the CP is not
     * paid by discarding that very card (14-019R Red XIII), and by the AI to weigh a self-bounce
     * swap before paying for it (Onion Knight 1-181H). {@code null} when {@code text} does not open
     * with such a play.
     */
    static Function<GameContext, CardData> bestPlayableFromHand(String text, int xValue) {
        if (!text.trim().regionMatches(true, 0, "play ", 0, 5)) return null;
        PlaySpec s = playSpec(text, xValue);
        if (s == null) return null;
        return ctx -> ctx.bestPlayableFromHand(s.inclForwards(), s.inclBackups(), s.inclMonsters(),
                s.resolvedCost(ctx), s.resolvedCmp(), s.costVal2(), s.job(), s.name(), s.category(),
                s.element(), s.excludeName(), s.excludeElement(), s.withTrait());
    }

    /** How many different Elements the CP paid for an ability reading {@code text} has to come in for it to play a card; 0 where that does not matter. */
    static int elementsPaidToPlay(String text) {
        Matcher m = IF_ABILITY_PAID_WITH_N_ELEMENTS.matcher(text.trim());
        return m.matches() ? Integer.parseInt(m.group("min")) : 0;
    }

    /**
     * {@link #bestPlayableFromHand(String, int)} for an ability that does nothing but play a card, passing over
     * those {@code leaveOut} names: "you may play", either half of a union (29-067C Krile), and a play that
     * waits on how the cost was paid are read as well.
     */
    static Function<GameContext, CardData> bestPlayableFromHand(String text, Predicate<CardData> leaveOut) {
        Matcher paid = IF_ABILITY_PAID_WITH_N_ELEMENTS.matcher(text.trim());
        String play = (paid.matches() ? paid.group("effect") : text.trim()).replaceFirst("(?i)^you\\s+may\\s+", "");
        if (!play.regionMatches(true, 0, "play ", 0, 5)) return null;
        Matcher either = PLAY_FROM_HAND_EITHER.matcher(play);
        List<PlaySpec> specs = either.matches()
                ? Arrays.asList(playBranch(either.group("first"), 0), playBranch(either.group("second"), 0))
                : Arrays.asList(playSpec(play, 0));
        if (specs.contains(null)) return null;
        return ctx -> specs.stream().map(s -> ctx.bestPlayableFromHand(s.filter(ctx), leaveOut)).filter(Objects::nonNull)
                .max(Comparator.comparingInt(CardData::cost)).orElse(null);
    }

    /**
     * What a "play 1 … from your hand onto the field" sentence asks for, read once at parse time.
     * A dynamic cost ("of cost equal to or less than the number of …") is counted at resolution by
     * {@link #resolvedCost}.
     */
    private record PlaySpec(boolean inclForwards, boolean inclBackups, boolean inclMonsters,
            int costVal, String costCmp, int costVal2, String job, String name, String category,
            String element, String excludeName, boolean entersDull, String excludeElement,
            boolean suppressAuto, String withTrait, boolean dynamic, String dynJob, String dynName,
            String dynElement, String dynType, String label) {

        int resolvedCost(GameContext ctx) {
            if (!dynamic) return costVal;
            if (dynType != null) {
                boolean all = dynType.equals("character");
                return ctx.countSelfFieldCards(all || dynType.equals("forward"), all || dynType.equals("backup"),
                        all || dynType.equals("monster"), null, null, null, dynElement);
            }
            if (dynJob != null && dynName != null)
                return ctx.countSelfFieldCards(true, true, true, dynJob, null)
                     + ctx.countSelfFieldCards(true, true, true, null, dynName)
                     - ctx.countSelfFieldCards(true, true, true, dynJob, dynName);
            return ctx.countSelfFieldCards(true, true, true, dynJob, dynName);
        }

        String resolvedCmp() { return dynamic ? "less" : costCmp; }

        /** The filters alone, for {@link GameContext#playCharacterFromHandEither}; a fixed cost only. */
        GameContext.HandPlayFilter filter() {
            return new GameContext.HandPlayFilter(inclForwards, inclBackups, inclMonsters, costVal, costCmp,
                    costVal2, job, name, category, element, excludeName, excludeElement, withTrait);
        }

        /** {@link #filter()}, a cost the board counts read off {@code ctx}. */
        GameContext.HandPlayFilter filter(GameContext ctx) {
            return new GameContext.HandPlayFilter(inclForwards, inclBackups, inclMonsters, resolvedCost(ctx), resolvedCmp(),
                    costVal2, job, name, category, element, excludeName, excludeElement, withTrait);
        }
    }

    /** "[Element] Backups", the counted cards of "the number of [Element] Backups you control". */
    private static final Pattern COUNTED_ELEMENT_TYPE = Pattern.compile(
            "(?i)(?:(?<element>Fire|Ice|Wind|Earth|Lightning|Water|Light|Dark)\\s+)?(?<type>Forward|Backup|Monster|Character)s?");

    private static PlaySpec playSpec(String text, int xValue) {
        Matcher m = PLAY_FROM_HAND_PATTERN.matcher(text);
        if (!m.find()) return null;

        // --- Resolve filter groups ---
        String jobFilter      = null;
        String cardNameFilter = null;
        String categoryFilter = m.group("category") != null ? m.group("category").trim() : null;

        String writtenCardName = m.group("cardname");
        String writtenJob      = m.group("jobnm");
        String writtenJobOnly  = m.group("jobnmonly");
        String writtenJobOr    = m.group("jobnmor");
        String writtenCnameOr  = m.group("cnameor");
        if (writtenCardName != null) {
            // "Card Name Clive or Card Name Joshua" (26-013C Byron) is either name.
            cardNameFilter = splitCardNameList(writtenCardName);
        } else if (writtenJobOr != null) {
            jobFilter      = writtenJobOr.trim();
            cardNameFilter = writtenCnameOr != null ? writtenCnameOr.trim() : null;
        } else if (writtenJob != null) {
            jobFilter = writtenJob.trim();
        } else if (writtenJobOnly != null) {
            jobFilter = writtenJobOnly.trim();
        } else {
            String f1 = m.group("f1");
            String f2 = m.group("f2");
            if (f1 != null) {
                Matcher jm = JOB_BRACKET_PATTERN.matcher(f1);
                Matcher nm = CARD_NAME_BRACKET_PATTERN.matcher(f1);
                if      (jm.find()) jobFilter      = jm.group(1).trim();
                else if (nm.find()) cardNameFilter = nm.group(1).trim();
            }
            if (f2 != null) {
                Matcher jm = JOB_BRACKET_PATTERN.matcher(f2);
                Matcher nm = CARD_NAME_BRACKET_PATTERN.matcher(f2);
                if (jm.find()) {
                    String j2 = jm.group(1).trim();
                    jobFilter = jobFilter != null ? jobFilter + "|" + j2 : j2;
                } else if (nm.find()) {
                    cardNameFilter = nm.group(1).trim();
                }
            }
        }

        // --- Resolve type ---
        String  targets      = m.group("targets");
        boolean hasFilter    = jobFilter != null || cardNameFilter != null || categoryFilter != null;
        if (targets == null && !hasFilter) return null;
        String  tgtLower     = targets != null ? targets.toLowerCase() : "";
        boolean inclForwards = tgtLower.isEmpty() || tgtLower.contains("forward") || tgtLower.contains("character");
        boolean inclBackups  = tgtLower.isEmpty() || tgtLower.contains("backup")  || tgtLower.contains("character");
        boolean inclMonsters = tgtLower.isEmpty() || tgtLower.contains("monster") || tgtLower.contains("character");

        // --- Resolve cost ---
        String dynFilterRaw = m.group("dynfilter");
        boolean isDynamic   = dynFilterRaw != null;
        String dynJob = null, dynName = null, dynElement = null, dynType = null;
        if (isDynamic) {
            Matcher djm = java.util.regex.Pattern.compile(
                "(?i)Job\\s+(.+?)(?:\\s+and/or\\s+|$)").matcher(dynFilterRaw);
            Matcher dnm = java.util.regex.Pattern.compile(
                "(?i)Card\\s+Name\\s+(\\S+(?:\\s+\\([^)]+\\))?)").matcher(dynFilterRaw);
            if (djm.find()) dynJob  = djm.group(1).trim();
            if (dnm.find()) dynName = dnm.group(1).trim();
            if (dynJob == null && dynName == null) {
                // "Ice Backups" (12-032R The Crystal Exarch), "Backups" (26-014L Faris). A count
                // that is none of these is left unread rather than counting every card.
                Matcher typed = COUNTED_ELEMENT_TYPE.matcher(dynFilterRaw.trim());
                if (!typed.matches()) return null;
                dynElement = typed.group("element");
                dynType    = typed.group("type").toLowerCase(Locale.ROOT);
            }
        }

        String costStr  = m.group("cost");
        String costAlt  = m.group("costalt");
        int    costVal  = -1;
        String costCmp  = null;
        int    costVal2 = -1;
        if (!isDynamic && costStr != null) {
            costVal = costStr.equalsIgnoreCase("X") ? xValue : Integer.parseInt(costStr);
            if (costAlt != null) {
                if (costAlt.equalsIgnoreCase("less") || costAlt.equalsIgnoreCase("more"))
                    costCmp = costAlt.toLowerCase();
                else
                    costVal2 = Integer.parseInt(costAlt);  // "cost 3 or 4"
            }
        }

        String  excludeName = m.group("excludename") != null ? m.group("excludename").trim() : null;
        boolean entersDull  = m.group("dull") != null;

        // --- Element filter ---
        String elemsRaw     = m.group("preelems");
        String elementFilter = elemsRaw != null
                ? elemsRaw.trim().replaceAll("(?i)\\s+or\\s+", "|") : null;

        // Build log label
        StringBuilder filterDesc = new StringBuilder();
        if (elementFilter  != null) filterDesc.append(" [").append(elemsRaw).append("]");
        if (jobFilter      != null) filterDesc.append(" [Job ").append(jobFilter).append("]");
        if (cardNameFilter != null) filterDesc.append(" [Name ").append(cardNameFilter).append("]");
        if (categoryFilter != null) filterDesc.append(" [Cat ").append(categoryFilter).append("]");
        String tgtLabel  = targets != null ? " " + targets : "";
        String costLabel = isDynamic ? " of cost ≤count[" + dynFilterRaw + "]"
                         : costVal2 >= 0 ? " of cost " + costVal + " or " + costVal2
                         : costVal >= 0  ? " of cost " + costVal + (costCmp != null ? " or " + costCmp : "") : "";
        String exclLabel = excludeName != null ? " excl." + excludeName : "";
        String dullLabel = entersDull ? " dull" : "";

        final String fJob = jobFilter, fName = cardNameFilter, fCat = categoryFilter;
        final String fElem = elementFilter;
        final String fExclude = excludeName, fDynJob = dynJob, fDynName = dynName;
        final int fCostVal = costVal, fCostVal2 = costVal2;
        final String fCostCmp = costCmp;
        final boolean fEntersDull = entersDull;
        String rawExcludeElem = m.group("excludeelem");
        final String fExcludeElem = rawExcludeElem != null ? rawExcludeElem.trim() : null;
        final boolean fSuppressAuto = ITS_AUTO_ABILITY_WILL_NOT_TRIGGER.matcher(text).find();
        final String fWithTrait = m.group("trait");

        String label = filterDesc + tgtLabel + costLabel + exclLabel + dullLabel + " from hand"
                + (fSuppressAuto ? " (no ETF auto-ability)" : "");
        return new PlaySpec(inclForwards, inclBackups, inclMonsters, fCostVal, fCostCmp, fCostVal2,
                fJob, fName, fCat, fElem, fExclude, fEntersDull, fExcludeElem, fSuppressAuto, fWithTrait,
                isDynamic, fDynJob, fDynName, dynElement, dynType, label);
    }
    static Consumer<GameContext> tryParseOpponentMillIfSameElementDraw(String text) {
        Matcher m = OPPONENT_MILL_IF_SAME_ELEMENT_DRAW.matcher(text);
        if (!m.find()) return null;
        String countStr = m.group("count");
        if (countStr == null) countStr = m.group("count2");
        int mill = countStr != null ? Integer.parseInt(countStr) : 2;
        int draw = Integer.parseInt(m.group("draw"));
        if (m.group("attr").equalsIgnoreCase("type")) {
            return ctx -> {
                ctx.logEntry("Effect: Opponent mills " + mill + " — draw " + draw + " if all same type");
                ctx.opponentMillIfSameTypeDraw(mill, draw);
            };
        }
        return ctx -> {
            ctx.logEntry("Effect: Opponent mills " + mill + " — draw " + draw + " if all same element");
            ctx.opponentMillIfSameElementDraw(mill, draw);
        };
    }
    /**
     * Parses "[CardName] cannot be returned to its owner's hand by [your] opponent's Summons or
     * abilities." Enforcement is handled in the {@link GameContextImpl} return-to-hand wrappers
     * via {@link #hasCannotBeReturnedToHandByOppFieldAbility}.
     */
    static Consumer<GameContext> tryParseCannotBeReturnedToHandOpp(String text, CardData source) {
        Matcher m = STANDALONE_NAMED_CANNOT_BE_RETURNED_TO_HAND_OPP.matcher(text);
        if (!m.find() || source == null) return null;
        String nm = m.group("name").trim();
        if (!nm.equalsIgnoreCase(source.name())) return null;
        return ctx -> ctx.logEntry("Field ability: " + nm + " cannot be returned to its owner's hand by opponent's Summons or abilities");
    }
    /**
     * Parses "Characters you control cannot be returned to their owner's hand by your opponent's
     * Summons or abilities." Enforcement is handled in the {@link GameContextImpl} return-to-hand
     * wrappers via {@link #hasCharactersCannotBeReturnedFieldAbility}.
     */
    static Consumer<GameContext> tryParseCharactersCannotBeReturnedToHandOpp(String text) {
        if (!STANDALONE_CHARACTERS_CANNOT_BE_RETURNED_TO_HAND_OPP.matcher(text).find()) return null;
        return ctx -> ctx.logEntry("Field ability: Characters you control cannot be returned to their owner's hand by opponent's Summons or abilities");
    }
    static Consumer<GameContext> tryParseCounterScaleLookAddToHand(String text, int xValue) {
        Matcher m = LOOK_COUNTER_SCALE_ADD_TO_HAND_REST_BOTTOM.matcher(text);
        if (!m.find()) return null;
        final int    count       = xValue;
        final String counterName = m.group("counterName").trim();
        return ctx -> {
            if (count <= 0) {
                ctx.logEntry("Effect: " + counterName + " Counter look — 0 counters, nothing to do");
                return;
            }
            ctx.logEntry("Effect: Look at top " + count + " card(s) (" + counterName + " Counters) — add 1 to hand, shuffle rest to bottom");
            ctx.lookAtTopDeck(new LookConfig(count, LookConfig.LookAction.ADD_TO_HAND_REST_BOTTOM));
        };
    }
    /**
     * Parses "Return each card removed by [Self]'s ability to its owner's hand." — 13-081H
     * Lightning. Each card goes to whoever owns it, which is what makes this a different effect
     * from {@link #tryParseAddRemovedBySourceAbilityToHand}: Lightning's pile holds the opponent's
     * Forwards alongside the user's own Break Zone cards.
     *
     * <p>Declines a text naming any card but the ability's own source, so a printing that gives
     * back another card's pile is left to be read as whatever it actually is.
     */
    static Consumer<GameContext> tryParseReturnRemovedBySourceToOwnersHand(String text, CardData source) {
        if (source == null) return null;
        Matcher m = RETURN_REMOVED_BY_SOURCE_TO_OWNERS_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        String named = m.group("name").trim();
        if (!named.equalsIgnoreCase(source.name()) && !isSelfReference(named)) return null;
        return ctx -> {
            ctx.logEntry("Effect: Return every card removed by " + source.name()
                    + "'s ability to its owner's hand");
            ctx.returnCardsRemovedBySourceToOwnersHands(source);
        };
    }
    /** Parses the "cards removed by [CardName]'s ability" retrieval wordings. */
    static Consumer<GameContext> tryParseAddRemovedBySourceAbilityToHand(String text, CardData source) {
        if (source == null) return null;
        Matcher m = ADD_REMOVED_BY_SOURCE_ABILITY_TO_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        String named = m.group("name").trim();
        if (!named.equalsIgnoreCase(source.name()) && !isSelfReference(named)) return null;
        boolean all      = m.group("all")  != null;
        boolean restToBz = m.group("rest") != null;
        return ctx -> {
            ctx.logEntry("Effect: Add " + (all ? "all cards" : "1 card") + " removed by "
                    + source.name() + "'s ability to hand" + (restToBz ? ", rest to Break Zone" : ""));
            ctx.addCardsRemovedBySourceToHand(source, all ? Integer.MAX_VALUE : 1);
            if (restToBz) ctx.putCardsRemovedBySourceIntoBreakZone(source);
        };
    }
    /** Parses "add N card(s) removed by the previous effect to your hand. [Then, …]" (Libroarian 8-084R). */
    static Consumer<GameContext> tryParseAddRemovedByPreviousEffectToHand(String text, CardData source) {
        if (source == null) return null;   // "the previous effect" is this card's own earlier ability
        Matcher m = ADD_REMOVED_BY_PREVIOUS_EFFECT_TO_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        int count = Integer.parseInt(m.group("count"));
        String breakName = m.group("name");
        if (breakName != null) {
            String n = breakName.trim();
            if (!n.equalsIgnoreCase(source.name()) && !isSelfReference(n)) return null;
        }
        boolean breakWhenEmpty = breakName != null;
        return ctx -> {
            ctx.logEntry("Effect: Add " + count + " card(s) removed by " + source.name() + " to hand");
            int remaining = ctx.addCardsRemovedBySourceToHand(source, count);
            if (breakWhenEmpty && remaining == 0) {
                ctx.logEntry("Effect: no removed cards left — put " + source.name() + " into the Break Zone");
                ctx.putSourceIntoBreakZone(source);
            }
        };
    }
    static Consumer<GameContext> tryParseBackupCpDraw(String text) {
        Matcher m = BACKUP_CP_DRAW.matcher(text);
        if (!m.find()) return null;
        int count = Integer.parseInt(m.group("count"));
        return ctx -> {
            if (ctx.castWasPaidByBackupsOnly()) {
                ctx.logEntry("BackupCpDraw — CP was only from Backups, draw " + count);
                ctx.drawCards(count);
            }
        };
    }
    /**
     * Parses "Choose 1 Summon in your Break Zone. Add it to your hand. During this turn,
     * the cost required to cast your next Summon is reduced by N [(it cannot become 0)]."
     */
    static Consumer<GameContext> tryParseChooseSummonFromBzToHandWithCostReduction(String text) {
        Matcher m = CHOOSE_SUMMON_FROM_BZ_TO_HAND_WITH_COST_REDUCTION.matcher(text);
        if (!m.find()) return null;
        int amount = Integer.parseInt(m.group("amount"));
        boolean floorAtOne = m.group("floorone") != null;
        CostReductionModifier modifier = new CostReductionModifier(
                amount, floorAtOne, true,
                false, false, false, true,
                null, null, null, null, false);
        String logDesc = "Choose 1 Summon from own Break Zone → hand; next Summon costs "
                + amount + " less" + (floorAtOne ? " (min 1)" : "");
        return ctx -> {
            ctx.logEntry("Effect: " + logDesc);
            ctx.chooseSummonFromOwnBzToHand();
            ctx.applyNextCastCostReduction(modifier);
        };
    }
    /** Parses "Choose N Summons in your Break Zone. Add 1 of them to your hand, and remove the rest from the game." */
    static Consumer<GameContext> tryParseChooseNSummonsBzPickOneHandRestRfg(String text) {
        Matcher m = CHOOSE_N_SUMMONS_BZ_PICK_ONE_HAND_REST_RFG.matcher(text);
        if (!m.find()) return null;
        int total = Integer.parseInt(m.group("total"));
        return ctx -> {
            ctx.logEntry("Effect: Choose " + total + " Summons from own BZ — add 1 to hand, remove rest");
            ctx.chooseSummonsFromBzPickOneToHandRestRfg(total);
        };
    }
    /**
     * Parses "Select 1 of your Card Name X removed from the game. Add it to your hand."
     * (Feral Chaos B-010).
     *
     * <p>The name is matched through {@code CardFilters.meetsCardNameFilter} at resolution, so a
     * card that is "also Card Name X in all situations" qualifies — which is the whole point here:
     * Feral Chaos is itself a Chaos, and is normally the card it retrieves.
     */
    static Consumer<GameContext> tryParseSelectNamedFromRfgToHand(String text) {
        Matcher m = SELECT_NAMED_FROM_RFG_TO_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        String cardName = m.group("name").trim();
        return ctx -> {
            ctx.logEntry("Effect: Select 1 Card Name " + cardName + " removed from the game → hand");
            ctx.chooseNamedFromOwnRfgToHand(cardName);
        };
    }

    /**
     * Parses "Choose up to 1 [type] in your Break Zone and up to 1 [type] in your Break Zone. Add
     * them to your hand." — 17-071R Dorando.
     *
     * <p>Two selections, one per allowance, in the order the card prints them, and then one action
     * over both — the shape {@code tryParseChooseFwdPowerLeAndOptOppBzFwdRfp} already uses for the
     * other two-pool printing. <b>Must precede {@code tryParseChooseCharacter}</b>: that chain
     * takes the first allowance and leaves the second as an unread followup, so Dorando handed back
     * the Forward and never offered the Backup.
     *
     * <p>Both picks index the same Break Zone, so they are applied highest index first: taking the
     * first card out compacts the zone and would otherwise shift the index the second was recorded
     * at.
     */
    static Consumer<GameContext> tryParseChooseUpTo1EachInOwnBzToHand(String text) {
        Matcher m = CHOOSE_UP_TO_1_EACH_IN_OWN_BZ_TO_HAND.matcher(text.trim());
        if (!m.matches()) return null;
        String type1 = m.group("type1");
        String type2 = m.group("type2");
        return ctx -> {
            ctx.logEntry("Effect: Choose up to 1 " + type1 + " and up to 1 " + type2
                    + " in your Break Zone — add them to your hand");
            List<ForwardTarget> picks = new ArrayList<>();
            picks.addAll(selectBreakZoneCardOfType(ctx, type1));
            picks.addAll(selectBreakZoneCardOfType(ctx, type2));
            sortedByIdxDesc(picks, true) .forEach(ctx::addTargetToHand);
            sortedByIdxDesc(picks, false).forEach(ctx::addTargetToHand);
        };
    }

    /** One "up to 1 &lt;type&gt; in your Break Zone" allowance of the selection above. */
    private static List<ForwardTarget> selectBreakZoneCardOfType(GameContext ctx, String type) {
        String t = type.toLowerCase(Locale.ROOT);
        return selectTargets(ctx, 1, true, false, false, null, null, "in your Break Zone", false, false,
                -1, null, -1, null,
                t.startsWith("forward"), t.startsWith("backup"), t.startsWith("monster"),
                null, null, null, null, false, null, false);
    }

    /**
     * Parses "[you may] discard any number of cards. When you do so, choose up to the same number
     * of [noun] as the discarded cards. [effect]" — 28-071H Yang.
     *
     * <p>The discard sibling of {@code tryParseRemoveAnyCountersThenChooseSameNumber} and resolved
     * the same way: the payoff is rewritten with the count the discard actually produced and handed
     * to {@code parse()}, because "choose up to 2 Forwards opponent controls. Deal them 9000
     * damage." is a sentence the choose chain already reads in full. Restating target selection and
     * the "up to" ceiling here would be a second copy of that to keep in step.
     *
     * <p>Both halves are parsed together because the second cannot stand alone: "the same number"
     * exists only inside one resolution. <b>Must precede {@code tryParseWhenYouDoSoSequence} in
     * every dispatch chain</b> — that parser splits on "When you do so" and would separate the
     * count from the discard that sets it.
     *
     * <p>The template is proved at parse time against a plural and a singular count, so an ability
     * whose payoff this engine could not resolve is reported unparsed rather than wired and
     * silently doing nothing on the turn it fires.
     */
    static Consumer<GameContext> tryParseDiscardAnyNumberThenChooseSameNumber(String text,
            CardData source) {
        Matcher m = DISCARD_ANY_NUMBER_THEN_CHOOSE_SAME_NUMBER.matcher(text.trim());
        if (!m.matches()) return null;
        String noun = m.group("noun").trim();
        String tail = m.group("tail").trim();
        boolean when = m.group("when") != null;
        // Proved for both a plural and a singular count: the payoff's verb agreement is printed for
        // the plural ("Deal them"), and a one-card discard has to resolve too.
        if (parse(discardPayoffText(2, noun, tail), source) == null) return null;
        if (parse(discardPayoffText(1, noun, tail), source) == null) return null;

        int damage = chooseTargetDamageAmount(discardPayoffText(1, noun, tail));
        return ctx -> {
            // What the payoff can actually use is the ceiling the AI spends to: every discard past
            // the opponent's last Forward buys it nothing, nor does damage that breaks none. A human
            // is offered their whole hand.
            int useful = damage > 0 && ctx instanceof GameContextImpl impl ? impl.opposingForwardsBrokenBy(damage)
                    : ctx.opponentForwardCount();
            int discarded = ctx.mayDiscardAnyNumberFromHand(useful);
            if (discarded <= 0) {
                ctx.logEntry("Effect: no cards discarded — no further effect");
                ctx.markEffectFizzled();
                return;
            }
            ctx.logEntry("Effect: discarded " + discarded + " card(s); choose up to "
                    + discarded + " " + noun);
            String sized = discardPayoffText(discarded, noun, tail);
            Consumer<GameContext> payoff = parse(sized, source);
            if (payoff != null) afterPaying(when, source, sized, 0, payoff).accept(ctx);
        };
    }

    /** The payoff sentence of {@link #tryParseDiscardAnyNumberThenChooseSameNumber} for a count. */
    private static String discardPayoffText(int count, String noun, String tail) {
        return "choose up to " + count + " " + noun + ". " + tail;
    }

    /**
     * Thief 8-052C: "Name 1 Element. Your opponent randomly reveals N cards from his/her hand.
     * Select 1 card of the same Element as named among them. Your opponent discards this card."
     *
     * <p>The Element is named first and the reveal follows, which is the printed order and the
     * point of the card: the guess is made before anything is seen. Naming happens in the parser,
     * where every other "name 1 Element" printing does it, so the engine primitive is handed a
     * decided Element and owns only the reveal-and-discard.
     *
     * <p>Cancelling the naming abandons the ability rather than defaulting to an Element — a
     * default would be a guess this code made on the player's behalf, and the reveal it triggers
     * cannot be taken back.
     */
    static Consumer<GameContext> tryParseNameElementOppRandomRevealDiscard(String text, CardData source) {
        Matcher m = NAME_ELEMENT_OPP_RANDOM_REVEAL_SELECT_DISCARD.matcher(text.trim());
        if (!m.matches()) return null;
        final int revealCount = Integer.parseInt(m.group("count"));
        final String who = source != null ? source.name() : "Effect";
        return ctx -> {
            ctx.adviseElementOfOpposingForwards();
            String elem = ctx.selectElement("Name 1 Element (" + who + " — your opponent then "
                    + "randomly reveals " + revealCount + "):");
            if (elem == null || elem.isBlank()) {
                ctx.logEntry("Effect: no Element named — nothing is revealed");
                return;
            }
            ctx.logEntry("Effect: named " + elem + "; opponent randomly reveals "
                    + revealCount + " card(s)");
            ctx.opponentRandomRevealsSelectElementDiscard(revealCount, elem);
        };
    }

    /** One "When you reveal N or more [Element] cards, [effect]." arm of Arciela's ability. */
    private record RevealThreshold(String element, int count, Consumer<GameContext> effect,
            String describe) {}

    /**
     * Arciela 18-128H: "[you may] reveal any number of cards from your hand. When you reveal N or
     * more [Element] cards, [effect]. …"
     *
     * <p>One reveal answers every threshold. The reveal happens first and unconditionally — it is
     * what the thresholds are measured against — and each arm then fires on its own count, in
     * printed order, with both able to fire off the same reveal. "When you reveal 3 or more" is a
     * delayed auto ability, so an arm goes on the Stack by itself and chooses then.
     *
     * <p>Every arm must parse or the whole ability is declined. Half of this read is worse than
     * none of it: the arms share a reveal, so an unread arm is not a missing sentence somewhere
     * else but a payoff silently dropped from a cost the player has already paid. It is also how
     * the card got into trouble in the first place — the choose parser took the Fire arm's middle
     * with {@code find()} and ran the damage with no reveal and no count behind it.
     */
    static Consumer<GameContext> tryParseRevealHandElementThresholds(String text, CardData source) {
        Matcher m = REVEAL_ANY_NUMBER_ELEMENT_THRESHOLDS.matcher(text.trim());
        if (!m.matches()) return null;

        List<RevealThreshold> arms = new ArrayList<>();
        Matcher c = REVEAL_ELEMENT_THRESHOLD_CLAUSE.matcher(m.group("clauses"));
        while (c.find()) {
            String effectText = c.group("effect").trim();
            Consumer<GameContext> effect = parse(effectText, source);
            if (effect == null) return null;
            String desc = fullDescription(effectText, source);
            arms.add(new RevealThreshold(
                    c.group("element").trim().toLowerCase(Locale.ROOT),
                    Integer.parseInt(c.group("count")),
                    afterPaying(true, source, effectText, 0, effect),
                    desc != null ? desc : effectText));
        }
        if (arms.isEmpty()) return null;

        return ctx -> {
            ctx.logEntry("Effect: reveal any number of cards from your hand");
            Map<String, Integer> counts = ctx.revealAnyNumberFromHandElementCounts();
            for (RevealThreshold arm : arms) {
                int have = counts.getOrDefault(arm.element(), 0);
                if (have < arm.count()) {
                    ctx.logEntry("Revealed " + have + " " + arm.element() + " card(s) — "
                            + arm.count() + " needed, so " + arm.describe() + " does not happen");
                    continue;
                }
                ctx.logEntry("Revealed " + have + " " + arm.element() + " card(s) — "
                        + arm.describe());
                arm.effect().accept(ctx);
            }
        };
    }

    /** The description of a {@link #tryParseRevealHandElementThresholds} run, arm by arm. */
    static String revealHandElementThresholdsDescription(String text, CardData source) {
        Matcher m = REVEAL_ANY_NUMBER_ELEMENT_THRESHOLDS.matcher(text.trim());
        if (!m.matches()) return null;
        List<String> parts = new ArrayList<>();
        Matcher c = REVEAL_ELEMENT_THRESHOLD_CLAUSE.matcher(m.group("clauses"));
        while (c.find()) {
            String effectText = c.group("effect").trim();
            String desc = fullDescription(effectText, source);
            parts.add(c.group("count") + "+ " + c.group("element").trim() + ": "
                    + (desc != null ? desc : "?"));
        }
        if (parts.isEmpty()) return null;
        return "RevealHandElementThresholds(" + String.join(" | ", parts) + ")";
    }
}
